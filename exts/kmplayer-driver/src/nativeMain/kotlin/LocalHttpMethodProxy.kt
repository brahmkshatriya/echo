@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.extensions.kmplayer.driver

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readLine
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.seconds

private const val PROXY_CHUNK_BYTES = 32 * 1024
private const val PROXY_MAX_HEADER_LINES = 64
private val PROXY_HEADER_READ_TIMEOUT = 15.seconds
private val PROXY_STREAM_IO_TIMEOUT = 60.seconds

/**
 * Lightweight localhost HTTP method-bridging proxy for native KMPlayer drivers.
 *
 * GStreamer, Media Foundation, and AVFoundation issue standard `GET` requests for media URLs.
 * When an extension supplies a [DriverSourceDto] with a non-GET [DriverSourceDto.method]
 * (`POST`, `PUT`, `HEAD`, etc.), this proxy binds an ephemeral `127.0.0.1` port lazily and
 * forwards the initial stream URI using the requested HTTP method and custom headers while
 * forwarding any relative media segments with standard `GET`.
 */
internal class LocalHttpMethodProxy : DriverHttpMethodProxy {
    private data class RouteEntry(
        val deckId: String,
        val upstreamUrl: String,
        val initialLeaf: String,
        val method: HttpMethod,
        val headers: Map<String, String>,
    )

    private val lock = Mutex()
    private val clientLock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val routes = linkedMapOf<String, RouteEntry>()
    private val nextTokenId = AtomicLong(1L)
    private var selectorManager: SelectorManager? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var boundPort: Int = 0
    private var httpClient: HttpClient? = null

    @Volatile
    private var closed = false

    private suspend fun getOrCreateHttpClient(): HttpClient = clientLock.withLock {
        check(!closed) { "LocalHttpMethodProxy is closed" }
        httpClient?.let { return@withLock it }
        HttpClient {
            followRedirects = true
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000L
                socketTimeoutMillis = PROXY_STREAM_IO_TIMEOUT.inWholeMilliseconds
            }
        }.also { httpClient = it }
    }

    override suspend fun register(
        deckId: String,
        upstreamUrl: String,
        method: String,
        headers: Map<String, String>,
    ): String = lock.withLock {
        check(!closed) { "LocalHttpMethodProxy is closed" }
        val port = ensureServerBoundLocked()
        val token = "stream-${nextTokenId.fetchAndAdd(1L)}"
        val leaf = extractInitialLeaf(upstreamUrl)
        routes[token] = RouteEntry(
            deckId = deckId,
            upstreamUrl = upstreamUrl,
            initialLeaf = leaf,
            method = HttpMethod.parse(method.trim().uppercase()),
            headers = headers,
        )
        "http://127.0.0.1:$port/$token/$leaf"
    }

    override suspend fun clearDeck(deckId: String) {
        lock.withLock {
            val iterator = routes.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value.deckId == deckId) {
                    iterator.remove()
                }
            }
        }
    }

    override suspend fun close() {
        val [sock, sel, job] = lock.withLock {
            closed = true
            routes.clear()
            val s = serverSocket.also { serverSocket = null }
            val m = selectorManager.also { selectorManager = null }
            val j = acceptJob.also { acceptJob = null }
            Triple(s, m, j)
        }
        job?.cancel()
        runCatching { sock?.close() }.let { }
        runCatching { sel?.close() }.let { }
        scope.cancel()
        val clientToClose = clientLock.withLock {
            httpClient.also { httpClient = null }
        }
        runCatching { clientToClose?.close() }.let { }
    }

    private suspend fun ensureServerBoundLocked(): Int {
        if (boundPort > 0 && serverSocket != null) return boundPort
        val sel = SelectorManager(Dispatchers.IO)
        val server = aSocket(sel).tcp().bind("127.0.0.1", 0)
        val port = (server.localAddress as InetSocketAddress).port
        selectorManager = sel
        serverSocket = server
        boundPort = port
        acceptJob = scope.launch {
            acceptLoop(server)
        }
        return port
    }

    private suspend fun acceptLoop(server: ServerSocket) {
        while (scope.isActive) {
            val client = try {
                server.accept()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                break
            }
            scope.launch {
                handleClient(client)
            }
        }
    }

    private suspend fun handleClient(client: Socket) {
        try {
            val input = client.openReadChannel()
            val output = client.openWriteChannel(autoFlush = false)
            val parsed = withTimeout(PROXY_HEADER_READ_TIMEOUT) {
                val requestLine = input.readLine() ?: return@withTimeout null
                val incomingHeaders = readRequestHeaders(input)
                requestLine to incomingHeaders
            } ?: return
            val [requestLine, incomingHeaders] = parsed
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeSimpleError(output, 400, "Bad Request")
                return
            }
            val incomingMethod = parts[0].uppercase()
            val rawTarget = parts[1]
            val rawPath = rawTarget.substringBefore('?')
            val rawQuery = if ('?' in rawTarget) rawTarget.substringAfter('?') else null
            val trimmedPath = rawPath.trimStart('/')
            val token = trimmedPath.substringBefore('/')
            val restPath = if ('/' in trimmedPath) trimmedPath.substringAfter('/') else ""
            val route = lock.withLock { routes[token] }
            if (route == null) {
                writeSimpleError(output, 404, "Not Found")
                return
            }
            val isInitialStream = (restPath.isEmpty() || restPath == route.initialLeaf) && rawQuery == null
            val targetUrl = if (isInitialStream) {
                route.upstreamUrl
            } else {
                resolveRelativeUpstreamUrl(route.upstreamUrl, restPath, rawQuery)
            }
            val upstreamMethod = when {
                incomingMethod == "HEAD" -> HttpMethod.Head
                isInitialStream -> route.method
                else -> HttpMethod.Get
            }
            proxyToUpstream(route, targetUrl, upstreamMethod, incomingMethod == "HEAD", incomingHeaders, output)
        } catch (_: TimeoutCancellationException) {
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        } finally {
            runCatching { client.close() }.let { }
        }
    }

    private suspend fun readRequestHeaders(input: ByteReadChannel): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for (i in 0 until PROXY_MAX_HEADER_LINES) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            result[name] = value
        }
        return result
    }

    private suspend fun proxyToUpstream(
        route: RouteEntry,
        targetUrl: String,
        upstreamMethod: HttpMethod,
        headOnly: Boolean,
        incomingHeaders: Map<String, String>,
        output: ByteWriteChannel,
    ) {
        val rangeHeader = incomingHeaders["range"]
        val client = getOrCreateHttpClient()
        client.prepareRequest(targetUrl) {
            method = upstreamMethod
            route.headers.forEach { [k, v] ->
                if (!k.equals(HttpHeaders.Host, ignoreCase = true) &&
                    !k.equals(HttpHeaders.Range, ignoreCase = true)
                ) {
                    header(k, v)
                }
            }
            if (rangeHeader != null) {
                header(HttpHeaders.Range, rangeHeader)
            }
        }.execute { response ->
            writeProxiedResponse(response, headOnly, output)
        }
    }

    private suspend fun writeProxiedResponse(
        response: HttpResponse,
        headOnly: Boolean,
        output: ByteWriteChannel,
    ) {
        val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        val headerBlock = buildString {
            append("HTTP/1.1 ")
            append(response.status.value)
            append(' ')
            append(response.status.description)
            append("\r\n")
            response.headers[HttpHeaders.ContentType]?.let { append("Content-Type: $it\r\n") }
            response.headers[HttpHeaders.ContentRange]?.let { append("Content-Range: $it\r\n") }
            response.headers[HttpHeaders.AcceptRanges]?.let { append("Accept-Ranges: $it\r\n") }
            if (contentLength != null && contentLength >= 0L) {
                append("Content-Length: $contentLength\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        withTimeout(PROXY_STREAM_IO_TIMEOUT) {
            output.writeStringUtf8(headerBlock)
            output.flush()
        }
        if (headOnly) return
        val bodyChannel = response.bodyAsChannel()
        val buffer = ByteArray(PROXY_CHUNK_BYTES)
        while (true) {
            val n = withTimeout(PROXY_STREAM_IO_TIMEOUT) {
                bodyChannel.readAvailable(buffer, 0, buffer.size)
            }
            if (n < 0) break
            if (n == 0) continue
            withTimeout(PROXY_STREAM_IO_TIMEOUT) {
                output.writeFully(buffer, 0, n)
                output.flush()
            }
        }
    }

    private suspend fun writeSimpleError(output: ByteWriteChannel, code: Int, reason: String) {
        withTimeout(PROXY_HEADER_READ_TIMEOUT) {
            output.writeStringUtf8("HTTP/1.1 $code $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            output.flush()
        }
    }
}

private fun extractInitialLeaf(upstreamUrl: String): String {
    val noFragment = upstreamUrl.substringBefore('#').substringBefore('?')
    val afterScheme = noFragment.substringAfter("://", noFragment)
    val pathPart = if ('/' in afterScheme) afterScheme.substringAfter('/') else ""
    val rawLeaf = pathPart.substringAfterLast('/', "")
    val safe = rawLeaf.filter { ch ->
        ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-'
    }
    return if (safe.isEmpty() || safe == "." || safe == "..") "stream" else safe
}

private fun resolveRelativeUpstreamUrl(
    baseUrl: String,
    relPath: String,
    rawQuery: String?,
): String {
    val baseNoFrag = baseUrl.substringBefore('#')
    val baseNoQuery = baseNoFrag.substringBefore('?')
    if (relPath.isEmpty()) {
        return if (rawQuery != null) "$baseNoQuery?$rawQuery" else baseNoQuery
    }
    val schemeEnd = baseNoQuery.indexOf("://")
    if (schemeEnd < 0) {
        val prefix = baseNoQuery.substringBeforeLast('/', "")
        val joined = if (prefix.isEmpty()) relPath else "$prefix/$relPath"
        return if (rawQuery != null) "$joined?$rawQuery" else joined
    }
    val pathStart = baseNoQuery.indexOf('/', startIndex = schemeEnd + 3)
    val origin = if (pathStart < 0) baseNoQuery else baseNoQuery.substring(0, pathStart)
    val basePath = if (pathStart < 0) "/" else baseNoQuery.substring(pathStart)
    val baseDir = basePath.substringBeforeLast('/', "") + "/"
    val normalizedPath = normalizeUrlPath("$baseDir$relPath")
    return if (rawQuery != null) "$origin$normalizedPath?$rawQuery" else "$origin$normalizedPath"
}

private fun normalizeUrlPath(rawPath: String): String {
    val segments = mutableListOf<String>()
    val parts = rawPath.split('/')
    for (part in parts) {
        when (part) {
            "", "." -> continue
            ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
            else -> segments += part
        }
    }
    val trailingSlash = rawPath.endsWith('/') && segments.isNotEmpty()
    val joined = "/" + segments.joinToString("/")
    return if (trailingSlash) "$joined/" else joined
}

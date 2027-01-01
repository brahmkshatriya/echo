@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.sandbox.readBoundedBodyBytes
import dev.brahmkshatriya.echo.sandbox.resolveHttpRelativeUrl
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.prepareRequest
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.seconds

private const val PROXY_CHUNK_BYTES = 32 * 1024
private const val PROXY_MAX_HEADER_LINES = 64
private const val MAX_HLS_MANIFEST_BYTES = 2L * 1024L * 1024L
private const val MAX_SUB_ROUTES_PER_DECK = 4096
private const val CACHE_CHUNK_BYTES = 64 * 1024
private const val MAX_CACHE_WALK_DEPTH = 8
private const val MIN_CACHE_SIZE_MB = 100
private const val MAX_CACHE_SIZE_MB = 50 * 1024
private val PROXY_HEADER_READ_TIMEOUT = 15.seconds
private val PROXY_STREAM_IO_TIMEOUT = 60.seconds
private val HLS_URI_ATTR_REGEX = Regex("""URI="([^"]+)"""")
private val ALLOWED_CACHE_EXTENSIONS = setOf(
    "mp3", "m4a", "aac", "mp4", "ogg", "opus", "flac", "wav", "webm", "mkv", "mov", "avi", "m4v",
)

@Serializable
internal data class HostCacheStatsArg(
    val cacheName: String = "echo-media",
)

@Serializable
internal data class HostCacheStatsReply(
    val supported: Boolean,
    val fileCount: Int = 0,
    val totalBytes: Long = 0L,
)

@Serializable
internal data class HostClearCacheReply(
    val supported: Boolean,
    val deletedFiles: Int = 0,
    val freedBytes: Long = 0L,
)

@Serializable
internal data class HostCreateDeckCacheArg(
    val enableCache: Boolean = true,
    val cacheName: String = "echo-media",
    val cacheMaxSizeMb: Int = 256,
    val cacheMaxTrackMb: Int = 48,
)

@Serializable
internal data class HostCreateDeckIdReply(
    val deckId: String,
)

internal data class HostDeckCacheConfig(
    val cacheName: String,
    val maxSizeBytes: Long,
    val maxTrackBytes: Long,
)

internal fun HostCreateDeckCacheArg.toDeckCacheConfigOrNull(): HostDeckCacheConfig? {
    if (!enableCache) return null
    val safeName = sanitizeCacheName(cacheName)
    val maxSizeBytes = cacheMaxSizeMb.coerceIn(MIN_CACHE_SIZE_MB, MAX_CACHE_SIZE_MB).toLong() * 1024L * 1024L
    val maxTrackBytes = (cacheMaxTrackMb.coerceIn(4, 1024).toLong() * 1024L * 1024L)
        .coerceAtMost(maxSizeBytes)
    return HostDeckCacheConfig(
        cacheName = safeName,
        maxSizeBytes = maxSizeBytes,
        maxTrackBytes = maxTrackBytes,
    )
}

/**
 * Host-side loopback HTTP proxy shared by native playback drivers for non-GET HTTP media sources
 * and extension-configured `StreamMedia.Http.proxyUrl` streams (including HLS playlists).
 */
internal class HostHttpMethodProxy {
    private data class RouteEntry(
        val deckId: String,
        val upstreamUrl: String,
        val initialLeaf: String,
        val method: HttpMethod,
        val headers: Map<String, String>,
        val proxyUrl: String? = null,
    )

    private data class SubRouteKey(
        val deckId: String,
        val upstreamUrl: String,
        val proxyUrl: String?,
    )

    private val lock = Mutex()
    private val clientLock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val routes = linkedMapOf<String, RouteEntry>()
    private val subRouteTokens = linkedMapOf<SubRouteKey, String>()
    private val proxyClientPool = EchoProxyHttpClientPool()
    private val nextTokenId = AtomicLong(1L)
    private var selectorManager: SelectorManager? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var boundPort: Int = 0
    private var httpClient: HttpClient? = null

    @Volatile
    private var closed = false

    private suspend fun getOrCreateHttpClient(): HttpClient = clientLock.withLock {
        check(!closed) { "HostHttpMethodProxy is closed" }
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

    suspend fun register(
        deckId: String,
        upstreamUrl: String,
        method: String,
        headers: Map<String, String>,
        proxyUrl: String? = null,
    ): String {
        val cleanProxy = proxyUrl?.trim()?.takeIf(String::isNotEmpty)
        if (cleanProxy != null) {
            parseEchoProxySpec(cleanProxy)
        }
        return lock.withLock {
            check(!closed) { "HostHttpMethodProxy is closed" }
            val port = ensureServerBoundLocked()
            val token = "stream-${nextTokenId.fetchAndAdd(1L)}"
            val leaf = extractInitialLeaf(upstreamUrl)
            routes[token] = RouteEntry(
                deckId = deckId,
                upstreamUrl = upstreamUrl,
                initialLeaf = leaf,
                method = HttpMethod.parse(method.trim().uppercase()),
                headers = headers,
                proxyUrl = cleanProxy,
            )
            "http://127.0.0.1:$port/$token/$leaf"
        }
    }

    private suspend fun registerSubRoute(parent: RouteEntry, upstreamUrl: String): String = lock.withLock {
        check(!closed) { "HostHttpMethodProxy is closed" }
        val port = ensureServerBoundLocked()
        val leaf = extractInitialLeaf(upstreamUrl)
        val key = SubRouteKey(parent.deckId, upstreamUrl, parent.proxyUrl)
        subRouteTokens[key]?.let { existingToken ->
            return@withLock "http://127.0.0.1:$port/$existingToken/$leaf"
        }
        evictOldestSubRouteIfNeededLocked(parent.deckId)
        val token = "stream-${nextTokenId.fetchAndAdd(1L)}"
        routes[token] = RouteEntry(
            deckId = parent.deckId,
            upstreamUrl = upstreamUrl,
            initialLeaf = leaf,
            method = HttpMethod.Get,
            headers = parent.headers,
            proxyUrl = parent.proxyUrl,
        )
        subRouteTokens[key] = token
        "http://127.0.0.1:$port/$token/$leaf"
    }

    private fun evictOldestSubRouteIfNeededLocked(deckId: String) {
        var deckCount = 0
        var oldestKey: SubRouteKey? = null
        for (key in subRouteTokens.keys) {
            if (key.deckId != deckId) continue
            if (oldestKey == null) oldestKey = key
            deckCount++
        }
        if (deckCount >= MAX_SUB_ROUTES_PER_DECK && oldestKey != null) {
            val evictedToken = subRouteTokens.remove(oldestKey)
            if (evictedToken != null) {
                routes.remove(evictedToken)
            }
        }
    }

    suspend fun clearDeck(deckId: String) {
        lock.withLock {
            val iterator = routes.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value.deckId == deckId) {
                    iterator.remove()
                }
            }
            val subIter = subRouteTokens.entries.iterator()
            while (subIter.hasNext()) {
                if (subIter.next().key.deckId == deckId) {
                    subIter.remove()
                }
            }
        }
    }

    suspend fun close() {
        val [sock, sel, job] = lock.withLock {
            closed = true
            routes.clear()
            subRouteTokens.clear()
            val s = serverSocket.also { serverSocket = null }
            val m = selectorManager.also { selectorManager = null }
            val j = acceptJob.also { acceptJob = null }
            Triple(s, m, j)
        }
        job?.cancel(null)
        ignoreErrors { sock?.close() }
        ignoreErrors { sel?.close() }
        scope.cancel()
        val clientToClose = clientLock.withLock {
            httpClient.also { httpClient = null }
        }
        ignoreErrors { clientToClose?.close() }
        ignoreErrors { proxyClientPool.closeAsync() }
    }

    private suspend fun ensureServerBoundLocked(): Int {
        if (boundPort > 0 && serverSocket != null) return boundPort
        val sel = SelectorManager(Dispatchers.Default)
        val server = aSocket(sel).tcp().bind("127.0.0.1", 0)
        val port = (server.localAddress as InetSocketAddress).port
        selectorManager = sel
        serverSocket = server
        boundPort = port
        acceptJob = scope.launch { acceptLoop(server) }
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
            scope.launch { handleClient(client) }
        }
    }

    private suspend fun handleClient(client: Socket) {
        try {
            val input = client.openReadChannel()
            val output = client.openWriteChannel(autoFlush = false)
            val parsed = withTimeout(PROXY_HEADER_READ_TIMEOUT) {
                val requestLine = input.readLine() ?: return@withTimeout null
                requestLine to readRequestHeaders(input)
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
            ignoreErrors { client.close() }
        }
    }

    private suspend fun readRequestHeaders(input: ByteReadChannel): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for (i in 0 until PROXY_MAX_HEADER_LINES) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            result[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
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
        val client = if (route.proxyUrl != null) {
            proxyClientPool.getOrCreate(
                proxyUrl = route.proxyUrl,
                installWebSockets = false,
                followRedirects = true,
                connectTimeoutMs = 15_000L,
                socketTimeoutMs = PROXY_STREAM_IO_TIMEOUT.inWholeMilliseconds,
                requestTimeoutMs = null,
            )
        } else {
            getOrCreateHttpClient()
        }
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
            writeProxiedResponse(route, targetUrl, response, headOnly, output)
        }
    }

    private suspend fun writeProxiedResponse(
        route: RouteEntry,
        targetUrl: String,
        response: HttpResponse,
        headOnly: Boolean,
        output: ByteWriteChannel,
    ) {
        val declaredLen = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        val shouldRewriteHls = !headOnly &&
            route.proxyUrl != null &&
            response.status.isSuccess() &&
            isHlsPlaylistResponse(targetUrl, response) &&
            (declaredLen == null || declaredLen <= MAX_HLS_MANIFEST_BYTES)
        if (shouldRewriteHls) {
            writeRewrittenHlsPlaylist(route, targetUrl, response, output)
            return
        }
        writeStreamedProxiedResponse(response, headOnly, output)
    }

    private suspend fun writeRewrittenHlsPlaylist(
        route: RouteEntry,
        targetUrl: String,
        response: HttpResponse,
        output: ByteWriteChannel,
    ) {
        val rawBytes = response.readBoundedBodyBytes(MAX_HLS_MANIFEST_BYTES)
        val rawText = rawBytes.decodeToString()
        val trimmedStart = rawText.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val outBytes = if (trimmedStart.startsWith("#EXTM3U")) {
            val baseUrl = response.request.url.toString().ifBlank { targetUrl }
            rewriteHlsManifestText(route, baseUrl, rawText).encodeToByteArray()
        } else {
            rawBytes
        }
        val headerBlock = buildString {
            append("HTTP/1.1 ")
            append(response.status.value)
            append(' ')
            append(response.status.description)
            append("\r\n")
            response.headers[HttpHeaders.ContentType]?.let { append("Content-Type: $it\r\n") }
            append("Cache-Control: no-store\r\n")
            append("Content-Length: ")
            append(outBytes.size)
            append("\r\nConnection: close\r\n\r\n")
        }
        withTimeout(PROXY_STREAM_IO_TIMEOUT) {
            output.writeStringUtf8(headerBlock)
            if (outBytes.isNotEmpty()) {
                output.writeFully(outBytes, 0, outBytes.size)
            }
            output.flush()
        }
    }

    private suspend fun rewriteHlsManifestText(
        route: RouteEntry,
        baseUrl: String,
        manifest: String,
    ): String {
        val lines = manifest.split('\n')
        val rewritten = ArrayList<String>(lines.size)
        for (rawLine in lines) {
            val hasCr = rawLine.endsWith('\r')
            val line = if (hasCr) rawLine.dropLast(1) else rawLine
            val trimmed = line.trim()
            val updated = when {
                trimmed.isEmpty() -> line
                trimmed.startsWith('#') -> rewriteHlsTagUriAttributes(route, baseUrl, line)
                else -> rewriteHlsUriReference(route, baseUrl, trimmed) ?: line
            }
            rewritten += if (hasCr) "$updated\r" else updated
        }
        return rewritten.joinToString("\n")
    }

    private suspend fun rewriteHlsTagUriAttributes(
        route: RouteEntry,
        baseUrl: String,
        line: String,
    ): String {
        val matches = HLS_URI_ATTR_REGEX.findAll(line).toList()
        if (matches.isEmpty()) return line
        val sb = StringBuilder(line.length + 32)
        var cursor = 0
        for (match in matches) {
            sb.append(line, cursor, match.range.first)
            val originalUri = match.groupValues[1]
            val replacement = rewriteHlsUriReference(route, baseUrl, originalUri)
            if (replacement != null) {
                sb.append("URI=\"").append(replacement).append('"')
            } else {
                sb.append(match.value)
            }
            cursor = match.range.last + 1
        }
        sb.append(line, cursor, line.length)
        return sb.toString()
    }

    private suspend fun rewriteHlsUriReference(
        route: RouteEntry,
        baseUrl: String,
        rawRef: String,
    ): String? {
        val resolved = resolveHttpRelativeUrl(baseUrl, rawRef) ?: return null
        if (!isHttpUrl(resolved)) return null
        return registerSubRoute(route, resolved)
    }

    private suspend fun writeStreamedProxiedResponse(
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
            append("Cache-Control: no-store\r\n")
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

/**
 * Host-side bounded LRU disk media cache shared by thin desktop drivers opting into
 * `hostManagedCache = true`. Uses Echo's existing Ktor client and `SystemFileSystem`.
 */
internal class HostDiskMediaCache(
    private val cacheRootBaseDir: String,
) {
    private val lock = Mutex()
    private val clientLock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val downloading = mutableSetOf<String>()
    private var httpClient: HttpClient? = null

    @Volatile
    private var closed = false

    fun cacheDirFor(cacheName: String): Path {
        val safeName = sanitizeCacheName(cacheName)
        return Path("${cacheRootBaseDir.trimEnd('/', '\\')}/media-cache/$safeName")
    }

    suspend fun cachedFilePath(
        config: HostDeckCacheConfig,
        sourceUrl: String,
        headers: Map<String, String>,
    ): String? {
        if (!isHttpUrl(sourceUrl) || isLoopbackHttpUrl(sourceUrl)) return null
        val path = entryPath(config.cacheName, sourceUrl, headers)
        return lock.withLock {
            val meta = runCatching { SystemFileSystem.metadataOrNull(path) }.getOrNull()
            if (meta?.isRegularFile != true || meta.size <= 0L) return@withLock null
            touchUsed(path)
            path.toString()
        }
    }

    suspend fun invalidate(
        config: HostDeckCacheConfig,
        sourceUrl: String,
        headers: Map<String, String>,
    ) {
        if (!isHttpUrl(sourceUrl)) return
        val path = entryPath(config.cacheName, sourceUrl, headers)
        lock.withLock {
            deleteQuietly(path)
            deleteQuietly(Path("$path.used"))
        }
    }

    fun storeAsync(
        config: HostDeckCacheConfig,
        sourceUrl: String,
        headers: Map<String, String>,
    ) {
        if (closed || !isHttpUrl(sourceUrl) || isLoopbackHttpUrl(sourceUrl)) return
        val headersCopy = headers.toMap()
        scope.launch {
            store(config, sourceUrl, headersCopy)
        }
    }

    fun stats(cacheName: String): HostCacheStatsReply {
        val dir = cacheDirFor(cacheName)
        val meta = runCatching { SystemFileSystem.metadataOrNull(dir) }.getOrNull()
        if (meta?.isDirectory != true) {
            return HostCacheStatsReply(supported = true, fileCount = 0, totalBytes = 0L)
        }
        val walked = walkCacheEntries(dir)
        var fileCount = 0
        var totalBytes = 0L
        for (file in walked.files) {
            val fmeta = runCatching { SystemFileSystem.metadataOrNull(file) }.getOrNull() ?: continue
            if (!fmeta.isRegularFile) continue
            totalBytes += fmeta.size.coerceAtLeast(0L)
            if (!isAuxiliaryCacheFile(file.name)) fileCount++
        }
        return HostCacheStatsReply(supported = true, fileCount = fileCount, totalBytes = totalBytes)
    }

    suspend fun clear(
        cacheName: String,
        hasOpenDecks: Boolean,
        activeFileNames: Set<String>,
    ): HostClearCacheReply {
        val dir = cacheDirFor(cacheName)
        val meta = runCatching { SystemFileSystem.metadataOrNull(dir) }.getOrNull()
        if (meta?.isDirectory != true) {
            return HostClearCacheReply(supported = true)
        }
        return lock.withLock {
            val walked = walkCacheEntries(dir)
            var deletedFiles = 0
            var freedBytes = 0L
            for (entry in walked.files) {
                val name = entry.name
                if (shouldSkipCacheDelete(name, hasOpenDecks, activeFileNames)) continue
                val fmeta = runCatching { SystemFileSystem.metadataOrNull(entry) }.getOrNull() ?: continue
                if (!fmeta.isRegularFile) continue
                val size = fmeta.size.coerceAtLeast(0L)
                val deleted = runCatching {
                    SystemFileSystem.delete(entry, mustExist = false)
                    !SystemFileSystem.exists(entry)
                }.getOrDefault(false)
                if (deleted) {
                    if (!isAuxiliaryCacheFile(name)) deletedFiles++
                    freedBytes += size
                }
            }
            for (subdir in walked.subdirs.asReversed()) {
                val empty = runCatching { SystemFileSystem.list(subdir).isEmpty() }.getOrDefault(false)
                if (empty) deleteQuietly(subdir)
            }
            HostClearCacheReply(supported = true, deletedFiles = deletedFiles, freedBytes = freedBytes)
        }
    }

    suspend fun close() {
        closed = true
        scope.cancel()
        val client = clientLock.withLock { httpClient.also { httpClient = null } }
        ignoreErrors { client?.close() }
    }

    private suspend fun getOrCreateHttpClient(): HttpClient = clientLock.withLock {
        check(!closed) { "HostDiskMediaCache is closed" }
        httpClient?.let { return@withLock it }
        HttpClient {
            followRedirects = true
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000L
                socketTimeoutMillis = 30_000L
            }
        }.also { httpClient = it }
    }

    private suspend fun store(
        config: HostDeckCacheConfig,
        sourceUrl: String,
        headers: Map<String, String>,
    ) {
        val dir = cacheDirFor(config.cacheName)
        val dest = entryPath(config.cacheName, sourceUrl, headers)
        val key = dest.toString()
        val claimed = lock.withLock {
            if (closed || key in downloading) return@withLock false
            val existing = runCatching { SystemFileSystem.metadataOrNull(dest) }.getOrNull()
            if (existing?.isRegularFile == true && existing.size > 0L) return@withLock false
            downloading += key
            true
        }
        if (!claimed) return
        try {
            downloadToDisk(config, dir, sourceUrl, headers, dest)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        } finally {
            withContext(NonCancellable) {
                lock.withLock { downloading.remove(key) }
            }
        }
    }

    private suspend fun downloadToDisk(
        config: HostDeckCacheConfig,
        dir: Path,
        sourceUrl: String,
        headers: Map<String, String>,
        dest: Path,
    ) {
        SystemFileSystem.createDirectories(dir)
        val part = Path("$dest.part")
        try {
            getOrCreateHttpClient().prepareGet(sourceUrl) {
                headers.forEach { [k, v] -> header(k, v) }
            }.execute { response ->
                writeResponseToPart(config, dir, response, part, dest)
            }
        } finally {
            deleteQuietly(part)
        }
    }

    private suspend fun writeResponseToPart(
        config: HostDeckCacheConfig,
        dir: Path,
        response: HttpResponse,
        part: Path,
        dest: Path,
    ) {
        if (!response.status.isSuccess()) return
        val cacheControl = response.headers[HttpHeaders.CacheControl].orEmpty().lowercase()
        if ("no-store" in cacheControl) return
        val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (contentLength != null && contentLength > config.maxTrackBytes) return
        val contentType = response.headers[HttpHeaders.ContentType].orEmpty().lowercase()
        if (isNonCacheableContentType(contentType)) return

        val total = copyChannelToPart(response, part, config.maxTrackBytes) ?: return
        if (total <= 0L || (contentLength != null && total != contentLength)) return

        lock.withLock {
            if (closed) return@withLock
            SystemFileSystem.atomicMove(part, dest)
            touchUsed(dest)
            evictLocked(dir, except = dest, maxSizeBytes = config.maxSizeBytes)
        }
    }

    private suspend fun copyChannelToPart(
        response: HttpResponse,
        part: Path,
        maxTrackBytes: Long,
    ): Long? {
        var total = 0L
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(CACHE_CHUNK_BYTES)
        SystemFileSystem.sink(part).buffered().use { sink ->
            while (true) {
                val count = channel.readAvailable(buffer, 0, buffer.size)
                if (count < 0) break
                if (count == 0) continue
                total += count
                if (total > maxTrackBytes) return null
                sink.write(buffer, 0, count)
            }
        }
        return total
    }

    private fun evictLocked(dir: Path, except: Path, maxSizeBytes: Long) {
        val entries = runCatching { SystemFileSystem.list(dir) }.getOrElse { emptyList() }
            .filter { path ->
                path != except &&
                    !path.name.endsWith(".used") &&
                    !path.name.endsWith(".part") &&
                    runCatching { SystemFileSystem.metadataOrNull(path)?.isRegularFile == true }.getOrDefault(false)
            }
        var total = fileSizeOrZero(except) + entries.sumOf(::fileSizeOrZero)
        if (total <= maxSizeBytes) return
        val sorted = entries.sortedBy { readUsedTimestamp(it) }
        for (path in sorted) {
            if (total <= maxSizeBytes) break
            total -= fileSizeOrZero(path)
            deleteQuietly(path)
            deleteQuietly(Path("$path.used"))
        }
    }

    private fun entryPath(cacheName: String, url: String, headers: Map<String, String>): Path {
        val ext = url.substringBefore('?').substringBefore('#')
            .substringAfterLast('.', "")
            .lowercase()
            .takeIf { it in ALLOWED_CACHE_EXTENSIONS }
            ?: "mp3"
        val cacheKey = if (headers.isEmpty()) {
            url
        } else {
            val normalized = headers.entries
                .map { [k, v] -> k.lowercase() to v }
                .sortedWith(compareBy({ it.first }, { it.second }))
                .joinToString("\u0000") { "${it.first}=${it.second}" }
            "$url\n$normalized"
        }
        val digest = sha256Hex(cacheKey.encodeToByteArray())
        return Path("${cacheDirFor(cacheName)}/$digest.$ext")
    }

    private fun touchUsed(path: Path) {
        ignoreErrors {
            SystemFileSystem.sink(Path("$path.used")).buffered().use { sink ->
                sink.writeString(hostFilesNowMs().toString())
            }
        }
    }

    private fun readUsedTimestamp(path: Path): Long = runCatching {
        SystemFileSystem.source(Path("$path.used")).buffered().use { src ->
            src.readString().trim().toLongOrNull()
        }
    }.getOrNull() ?: 0L
}

internal fun isHttpUrl(url: String?): Boolean =
    url != null && (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true))

internal fun isLoopbackHttpUrl(url: String?): Boolean {
    if (url == null) return false
    val schemeEnd = url.indexOf("://")
    if (schemeEnd < 0) return false
    val scheme = url.substring(0, schemeEnd).lowercase()
    if (scheme != "http" && scheme != "https") return false
    val rest = url.substring(schemeEnd + 3)
    val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
    val authority = (if (authorityEnd >= 0) rest.substring(0, authorityEnd) else rest)
        .substringAfterLast('@')
    if (authority.isEmpty()) return false
    val host = if (authority.startsWith('[')) {
        val close = authority.indexOf(']')
        if (close <= 1) return false
        authority.substring(1, close)
    } else {
        authority.substringBefore(':')
    }.lowercase().trimEnd('.')
    if (host == "localhost" ||
        host.endsWith(".localhost") ||
        host == "::1" ||
        host == "0:0:0:0:0:0:0:1" ||
        host == "0.0.0.0" ||
        host == "::"
    ) {
        return true
    }
    val ipv4Part = if (host.startsWith("::ffff:")) host.removePrefix("::ffff:") else host
    val parts = ipv4Part.split('.')
    if (parts.size != 4) return false
    return parts[0].toIntOrNull() == 127 && parts.drop(1).all { part ->
        val octet = part.toIntOrNull()
        octet != null && octet in 0..255
    }
}

internal fun isHlsOrManifestSource(source: DirectDriverSourceDto): Boolean {
    if (source.format.equals("hls", ignoreCase = true)) return true
    val mime = source.mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    return mime == "application/x-mpegurl" ||
        mime == "application/vnd.apple.mpegurl" ||
        mime == "audio/mpegurl" ||
        mime == "audio/x-mpegurl" ||
        mime == "application/dash+xml" ||
        source.uri?.contains(".m3u8", ignoreCase = true) == true
}

internal fun DirectDriverSourceDto.hasNonGetMethod(): Boolean {
    val own = method?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "GET" }
    return own != null || audio?.hasNonGetMethod() == true || video?.hasNonGetMethod() == true
}

internal fun DirectDriverSourceDto.hasProxyUrl(): Boolean {
    val own = proxyUrl?.trim()?.takeIf(String::isNotEmpty)
    return own != null || audio?.hasProxyUrl() == true || video?.hasProxyUrl() == true
}

internal suspend fun rewriteSourceForHostProxy(
    deckId: String,
    source: DirectDriverSourceDto,
    proxy: HostHttpMethodProxy,
    rewriteNonGet: Boolean,
    uriOverride: String? = null,
): DirectDriverSourceDto = when (source.kind) {
    "http" -> rewriteHttpLeafForHostProxy(deckId, source, proxy, rewriteNonGet, uriOverride)
    "merged" -> source.copy(
        audio = source.audio?.let { rewriteSourceForHostProxy(deckId, it, proxy, rewriteNonGet) },
        video = source.video?.let { rewriteSourceForHostProxy(deckId, it, proxy, rewriteNonGet) },
    )
    else -> source
}

private suspend fun rewriteHttpLeafForHostProxy(
    deckId: String,
    source: DirectDriverSourceDto,
    proxy: HostHttpMethodProxy,
    rewriteNonGet: Boolean,
    uriOverride: String?,
): DirectDriverSourceDto {
    val cleanProxy = source.proxyUrl?.trim()?.takeIf(String::isNotEmpty)
    val cleanMethod = source.method?.trim()?.uppercase()?.takeIf(String::isNotEmpty) ?: "GET"
    val needsProxy = cleanProxy != null || (rewriteNonGet && cleanMethod != "GET")
    if (!needsProxy) {
        val base = if (uriOverride != null) source.copy(uri = uriOverride) else source
        return if (base.proxyUrl != null) base.copy(proxyUrl = null) else base
    }
    val targetUrl = source.uri ?: requireNotNull(uriOverride) { "HTTP source missing uri" }
    val proxiedUrl = proxy.register(
        deckId = deckId,
        upstreamUrl = targetUrl,
        method = cleanMethod,
        headers = source.headers,
        proxyUrl = cleanProxy,
    )
    return source.copy(
        uri = proxiedUrl,
        method = null,
        headers = emptyMap(),
        proxyUrl = null,
    )
}

internal fun isHlsPlaylistResponse(targetUrl: String, response: HttpResponse): Boolean {
    val contentType = response.headers[HttpHeaders.ContentType]
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase()
        .orEmpty()
    if (contentType == "application/vnd.apple.mpegurl" ||
        contentType == "application/x-mpegurl" ||
        contentType == "audio/mpegurl" ||
        contentType == "audio/x-mpegurl"
    ) {
        return true
    }
    val path = targetUrl.substringBefore('#').substringBefore('?').lowercase()
    return path.endsWith(".m3u8")
}

internal fun sanitizeCacheName(name: String): String {
    val clean = name.trim().filter { ch ->
        ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_'
    }
    return clean.ifEmpty { "echo-media" }
}

internal fun isNonCacheableContentType(type: String): Boolean =
    type.startsWith("text/") ||
        "json" in type ||
        "mpegurl" in type ||
        "dash+xml" in type

internal fun fileSizeOrZero(path: Path): Long =
    runCatching { SystemFileSystem.metadataOrNull(path)?.size?.coerceAtLeast(0L) }.getOrNull() ?: 0L

internal fun deleteQuietly(path: Path) {
    ignoreErrors { SystemFileSystem.delete(path, mustExist = false) }
}

internal inline fun ignoreErrors(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
    }
}

internal data class HostWalkedCacheEntries(
    val files: List<Path>,
    val subdirs: List<Path>,
)

internal fun walkCacheEntries(root: Path): HostWalkedCacheEntries {
    val files = mutableListOf<Path>()
    val subdirs = mutableListOf<Path>()
    val queue = ArrayDeque<Pair<Path, Int>>()
    queue.addLast(root to 0)
    while (queue.isNotEmpty()) {
        val [current, depth] = queue.removeFirst()
        val entries = runCatching { SystemFileSystem.list(current) }.getOrElse { emptyList() }
        for (entry in entries) {
            val meta = runCatching { SystemFileSystem.metadataOrNull(entry) }.getOrNull() ?: continue
            if (meta.isRegularFile) {
                files += entry
            } else if (meta.isDirectory && depth < MAX_CACHE_WALK_DEPTH) {
                subdirs += entry
                queue.addLast(entry to (depth + 1))
            }
        }
    }
    return HostWalkedCacheEntries(files = files, subdirs = subdirs)
}

internal fun isAuxiliaryCacheFile(name: String): Boolean =
    name.endsWith(".used") ||
        name.endsWith(".part") ||
        name.endsWith(".lock") ||
        name.endsWith(".tmp") ||
        name.endsWith(".exi") ||
        name.endsWith(".uid")

internal fun shouldSkipCacheDelete(
    name: String,
    hasOpenDecks: Boolean,
    activeFileNames: Set<String>,
): Boolean = name in activeFileNames ||
    (name.endsWith(".used") && name.removeSuffix(".used") in activeFileNames) ||
    (
        hasOpenDecks && (
            name.endsWith(".part") ||
                name.endsWith(".lock") ||
                name.endsWith(".tmp") ||
                name.endsWith(".exi") ||
                name.endsWith(".uid")
            )
        )

internal fun extractInitialLeaf(upstreamUrl: String): String {
    val noFragment = upstreamUrl.substringBefore('#').substringBefore('?')
    val afterScheme = noFragment.substringAfter("://", noFragment)
    val pathPart = if ('/' in afterScheme) afterScheme.substringAfter('/') else ""
    val rawLeaf = pathPart.substringAfterLast('/', "")
    val safe = rawLeaf.filter { ch ->
        ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-'
    }
    return if (safe.isEmpty() || safe == "." || safe == "..") "stream" else safe
}

internal fun resolveRelativeUpstreamUrl(
    baseUrl: String,
    relPath: String,
    rawQuery: String?,
): String {
    val baseNoQuery = baseUrl.substringBefore('#').substringBefore('?')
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
    for (part in rawPath.split('/')) {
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

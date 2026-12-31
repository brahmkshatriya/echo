@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.ByteChunkReader
import dev.brahmkshatriya.echo.models.SeekableByteStream
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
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
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.seconds

private const val RAW_PROXY_CHUNK_BYTES = 64 * 1024
private const val RAW_PROXY_MAX_HEADER_LINES = 64
private val RAW_PROXY_HEADER_TIMEOUT = 15.seconds
private val RAW_PROXY_IO_TIMEOUT = 60.seconds

public actual fun createHostRawStreamProxy(): HostRawStreamProxy? = SocketHostRawStreamProxy()

internal data class RawByteRange(
    val offset: Long,
    val length: Long?,
    val partial: Boolean,
    val invalid: Boolean = false,
)

internal class SocketHostRawStreamProxy : HostRawStreamProxy {
    private data class RouteEntry(
        val deckId: String,
        val stream: SeekableByteStream,
        val mimeType: String,
    )

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val routes = linkedMapOf<String, RouteEntry>()
    private val nextTokenId = AtomicLong(1L)
    private var selectorManager: SelectorManager? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var boundPort: Int = 0

    @Volatile
    private var closed = false

    override suspend fun register(
        deckId: String,
        stream: SeekableByteStream,
        mimeType: String,
    ): String = lock.withLock {
        check(!closed) { "HostRawStreamProxy is closed" }
        val port = ensureServerBoundLocked()
        val token = "raw-${nextTokenId.fetchAndAdd(1L)}"
        val ext = rawStreamExtensionForMime(mimeType)
        routes[token] = RouteEntry(
            deckId = deckId,
            stream = stream,
            mimeType = mimeType.trim().ifEmpty { "application/octet-stream" },
        )
        "http://127.0.0.1:$port/$token/media.$ext"
    }

    override suspend fun clearDeck(deckId: String) {
        val toClose = lock.withLock {
            val removed = mutableListOf<SeekableByteStream>()
            val iterator = routes.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next().value
                if (entry.deckId == deckId) {
                    removed += entry.stream
                    iterator.remove()
                }
            }
            val stillReferenced = routes.values.map { it.stream }
            removed.filter { candidate -> stillReferenced.none { it === candidate } }
        }
        closeStreamsQuietly(toClose)
    }

    override suspend fun closeAsync() {
        val [sock, sel, job, remainingStreams] = lock.withLock {
            closed = true
            val streams = routes.values.map { it.stream }.distinct()
            routes.clear()
            val s = serverSocket.also { serverSocket = null }
            val m = selectorManager.also { selectorManager = null }
            val j = acceptJob.also { acceptJob = null }
            CloseSnapshot(s, m, j, streams)
        }
        job?.cancel(null)
        ignoreErrors { sock?.close() }
        ignoreErrors { sel?.close() }
        scope.cancel()
        closeStreamsQuietly(remainingStreams)
    }

    override fun close() {
        runBlockingOrImmediate(
            suspendBlock = { closeAsync() },
            immediateFallback = {
                closed = true
                scope.cancel()
            },
        )
    }

    private data class CloseSnapshot(
        val socket: ServerSocket?,
        val selector: SelectorManager?,
        val job: Job?,
        val streams: List<SeekableByteStream>,
    )

    private suspend fun closeStreamsQuietly(streams: List<SeekableByteStream>) {
        if (streams.isEmpty()) return
        withContext(NonCancellable) {
            for (stream in streams) {
                try {
                    stream.close()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
            }
        }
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
            val parsed = withTimeout(RAW_PROXY_HEADER_TIMEOUT) {
                val requestLine = input.readLine() ?: return@withTimeout null
                requestLine to readHeaders(input)
            } ?: return
            val [requestLine, headers] = parsed
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeStatusOnly(output, 400, "Bad Request")
                return
            }
            val method = parts[0].uppercase()
            if (method != "GET" && method != "HEAD") {
                writeStatusOnly(output, 405, "Method Not Allowed")
                return
            }
            val rawPath = parts[1].substringBefore('?').trimStart('/')
            val token = rawPath.substringBefore('/')
            val route = lock.withLock { routes[token] }
            if (route == null) {
                writeStatusOnly(output, 404, "Not Found")
                return
            }
            serveRoute(route, method == "HEAD", headers["range"], output)
        } catch (_: TimeoutCancellationException) {
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        } finally {
            ignoreErrors { client.close() }
        }
    }

    private suspend fun serveRoute(
        route: RouteEntry,
        headOnly: Boolean,
        rangeHeader: String?,
        output: ByteWriteChannel,
    ) {
        val totalLength = route.stream.contentLength?.takeIf { it >= 0L }
        val seekable = route.stream.seekable
        val range = resolveRawByteRange(rangeHeader, totalLength, seekable)
        if (range.invalid) {
            val extra = if (totalLength != null) "Content-Range: bytes */$totalLength\r\n" else ""
            writeStatusOnly(output, 416, "Range Not Satisfiable", extra)
            return
        }
        if (headOnly) {
            writeResponseHeaders(output, route.mimeType, totalLength, seekable, range)
            return
        }
        val reader = try {
            route.stream.open(range.offset, range.length)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            writeStatusOnly(output, 502, "Bad Gateway")
            return
        }
        try {
            writeResponseHeaders(output, route.mimeType, totalLength, seekable, range)
            streamReaderChunks(reader, range.length, output)
        } finally {
            withContext(NonCancellable) {
                try {
                    reader.close()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
            }
        }
    }

    private suspend fun streamReaderChunks(
        reader: ByteChunkReader,
        expectedLength: Long?,
        output: ByteWriteChannel,
    ) {
        var remaining = expectedLength
        while (true) {
            val maxRead = if (remaining != null) {
                if (remaining <= 0L) break
                minOf(RAW_PROXY_CHUNK_BYTES.toLong(), remaining).toInt()
            } else {
                RAW_PROXY_CHUNK_BYTES
            }
            val chunk = reader.read(maxRead) ?: break
            if (chunk.isEmpty()) break
            val writeLen = if (remaining != null) {
                minOf(chunk.size.toLong(), remaining).toInt()
            } else {
                chunk.size
            }
            withTimeout(RAW_PROXY_IO_TIMEOUT) {
                output.writeFully(chunk, 0, writeLen)
                output.flush()
            }
            if (remaining != null) {
                remaining -= writeLen.toLong()
            }
        }
    }

    private suspend fun writeResponseHeaders(
        output: ByteWriteChannel,
        mimeType: String,
        totalLength: Long?,
        seekable: Boolean,
        range: RawByteRange,
    ) {
        val headerBlock = buildString {
            if (range.partial) {
                append("HTTP/1.1 206 Partial Content\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: ").append(mimeType).append("\r\n")
            append("Accept-Ranges: ").append(if (seekable) "bytes" else "none").append("\r\n")
            if (range.partial && range.length != null && range.length > 0L) {
                val endByte = range.offset + range.length - 1L
                val totalStr = totalLength?.toString() ?: "*"
                append("Content-Range: bytes ")
                    .append(range.offset)
                    .append('-')
                    .append(endByte)
                    .append('/')
                    .append(totalStr)
                    .append("\r\n")
            }
            val contentLen = range.length ?: if (!range.partial) totalLength else null
            if (contentLen != null && contentLen >= 0L) {
                append("Content-Length: ").append(contentLen).append("\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        withTimeout(RAW_PROXY_IO_TIMEOUT) {
            output.writeStringUtf8(headerBlock)
            output.flush()
        }
    }

    private suspend fun writeStatusOnly(
        output: ByteWriteChannel,
        code: Int,
        reason: String,
        extraHeaders: String = "",
    ) {
        withTimeout(RAW_PROXY_HEADER_TIMEOUT) {
            output.writeStringUtf8(
                "HTTP/1.1 $code $reason\r\n${extraHeaders}Content-Length: 0\r\nConnection: close\r\n\r\n",
            )
            output.flush()
        }
    }

    private suspend fun readHeaders(input: ByteReadChannel): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for (i in 0 until RAW_PROXY_MAX_HEADER_LINES) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            result[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        return result
    }
}

internal fun resolveRawByteRange(
    rangeHeader: String?,
    totalLength: Long?,
    seekable: Boolean,
): RawByteRange {
    val clean = rangeHeader?.trim()?.takeIf(String::isNotEmpty)
    if (clean == null || !seekable || !clean.startsWith("bytes=", ignoreCase = true)) {
        return RawByteRange(offset = 0L, length = totalLength, partial = false)
    }
    val spec = clean.substring(6).substringBefore(',').trim()
    val dash = spec.indexOf('-')
    if (dash < 0) {
        return RawByteRange(offset = 0L, length = totalLength, partial = false)
    }
    val startStr = spec.substring(0, dash).trim()
    val endStr = spec.substring(dash + 1).trim()
    if (startStr.isEmpty()) {
        return resolveSuffixByteRange(endStr, totalLength)
    }
    val start = startStr.toLongOrNull()?.takeIf { it >= 0L }
        ?: return RawByteRange(offset = 0L, length = 0L, partial = false, invalid = true)
    if (totalLength != null && start >= totalLength) {
        return RawByteRange(offset = 0L, length = 0L, partial = false, invalid = true)
    }
    if (endStr.isEmpty()) {
        val len = totalLength?.let { it - start }
            ?: return RawByteRange(offset = 0L, length = null, partial = false)
        return RawByteRange(offset = start, length = len, partial = true)
    }
    val parsedEnd = endStr.toLongOrNull()?.takeIf { it >= start }
        ?: return RawByteRange(offset = 0L, length = 0L, partial = false, invalid = true)
    val clampedEnd = totalLength?.let { minOf(parsedEnd, it - 1L) } ?: parsedEnd
    return RawByteRange(offset = start, length = clampedEnd - start + 1L, partial = true)
}

private fun resolveSuffixByteRange(
    suffixStr: String,
    totalLength: Long?,
): RawByteRange {
    val suffix = suffixStr.toLongOrNull()?.takeIf { it > 0L }
        ?: return RawByteRange(offset = 0L, length = 0L, partial = false, invalid = true)
    if (totalLength == null) {
        return RawByteRange(offset = 0L, length = null, partial = false)
    }
    if (totalLength <= 0L) {
        return RawByteRange(offset = 0L, length = 0L, partial = false, invalid = true)
    }
    val start = (totalLength - suffix).coerceAtLeast(0L)
    return RawByteRange(offset = start, length = totalLength - start, partial = true)
}

internal fun rawStreamExtensionForMime(mimeType: String): String =
    when (mimeType.substringBefore(';').trim().lowercase()) {
        "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/mp4", "audio/m4a", "audio/aac", "audio/x-m4a" -> "m4a"
        "audio/ogg", "application/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/webm" -> "webm"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "video/x-matroska" -> "mkv"
        else -> "bin"
    }

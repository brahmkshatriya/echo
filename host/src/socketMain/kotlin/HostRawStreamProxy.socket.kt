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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val RAW_PROXY_CHUNK_BYTES = 256 * 1024
private const val RAW_PROXY_MAX_HEADER_LINES = 64
private const val RAW_PROXY_MAX_CACHE_BYTES = 2L * 1024L * 1024L
private const val RAW_PROXY_MAX_CACHE_SEGMENTS = 16
private const val RAW_PROXY_MAX_CACHEABLE_SEGMENT_BYTES = 512 * 1024
private val RAW_PROXY_HEADER_TIMEOUT = 15.seconds
private val RAW_PROXY_KEEP_ALIVE_TIMEOUT = 5.seconds
private val RAW_PROXY_OPEN_TIMEOUT = 20.seconds
private val RAW_PROXY_READ_TIMEOUT = 30.seconds
private val RAW_PROXY_IO_TIMEOUT = 60.seconds
private val RAW_PROXY_PARKED_READER_TTL = 2.seconds

public actual fun createHostRawStreamProxy(): HostRawStreamProxy? = SocketHostRawStreamProxy()

internal data class RawByteRange(
    val offset: Long,
    val length: Long?,
    val partial: Boolean,
    val invalid: Boolean = false,
)

private class CachedStreamSegment(
    val start: Long,
    val bytes: ByteArray,
) {
    val end: Long
        get() = start + bytes.size.toLong()
}

private class ParkedStreamReader(
    val reader: ByteChunkReader,
    val nextOffset: Long,
    val maxEndOffset: Long?,
    val idleTimer: Job,
)

/**
 * Per-route bounded host-side byte cache and short-TTL parked sequential reader.
 *
 * Native players (notably ExoPlayer's Ogg/FLAC/MP4 extractors) routinely open 2–4 short loopback
 * range requests per track to sniff headers, probe the tail for duration, and then reconnect to
 * start playback. Keeping up to [RAW_PROXY_MAX_CACHE_BYTES] of recently read chunks (pinning offset
 * 0) plus briefly parking the live sequential [ByteChunkReader] avoids repeated cross-VM
 * `streamOpen`/`streamRead` RPCs and duplicate decryption without blocking Wasm idle hibernation.
 */
internal class RawStreamRouteCache(
    private val scope: CoroutineScope,
    private val parkedReaderTtl: Duration = RAW_PROXY_PARKED_READER_TTL,
) {
    private val lock = Mutex()
    private val segments = linkedMapOf<Long, CachedStreamSegment>()
    private var cachedBytes: Long = 0L
    private var parked: ParkedStreamReader? = null

    @Volatile
    var removed: Boolean = false
        private set

    suspend fun findCovering(offset: Long): Pair<Long, ByteArray>? = lock.withLock {
        if (removed) return@withLock null
        val exact = segments[offset]
        if (exact != null && exact.bytes.isNotEmpty()) {
            touchLocked(exact)
            return@withLock exact.start to exact.bytes
        }
        var best: CachedStreamSegment? = null
        for (segment in segments.values) {
            if (offset >= segment.start && offset < segment.end) {
                if (best == null || segment.end > best.end) {
                    best = segment
                }
            }
        }
        if (best != null) {
            touchLocked(best)
            best.start to best.bytes
        } else {
            null
        }
    }

    suspend fun put(start: Long, bytes: ByteArray) {
        if (bytes.isEmpty() || bytes.size > RAW_PROXY_MAX_CACHEABLE_SEGMENT_BYTES) return
        val newEnd = start + bytes.size.toLong()
        lock.withLock {
            if (removed) return@withLock
            for (existing in segments.values) {
                if (existing.start <= start && existing.end >= newEnd) {
                    touchLocked(existing)
                    return@withLock
                }
            }
            val replaced = segments.remove(start)
            if (replaced != null) {
                cachedBytes -= replaced.bytes.size.toLong()
            }
            val seg = CachedStreamSegment(start, bytes)
            segments[start] = seg
            cachedBytes += bytes.size.toLong()
            evictIfOverBudgetLocked(protectedStart = start)
        }
    }

    suspend fun takeParkedReader(offset: Long, neededEnd: Long?): Pair<ByteChunkReader, Long?>? = lock.withLock {
        val current = parked ?: return@withLock null
        if (removed || current.nextOffset != offset) return@withLock null
        val coversRequest = current.maxEndOffset == null ||
            (neededEnd != null && current.maxEndOffset >= neededEnd)
        if (!coversRequest) return@withLock null
        parked = null
        current.idleTimer.cancel()
        current.reader to current.maxEndOffset
    }

    suspend fun parkReader(
        reader: ByteChunkReader,
        nextOffset: Long,
        maxEndOffset: Long?,
    ) {
        val displaced: ByteChunkReader? = lock.withLock {
            if (removed || !scope.isActive) {
                return@withLock reader
            }
            val previous = parked
            previous?.idleTimer?.cancel()
            val timer = scope.launch {
                delay(parkedReaderTtl)
                closeParkedIfMatches(reader)
            }
            parked = ParkedStreamReader(
                reader = reader,
                nextOffset = nextOffset,
                maxEndOffset = maxEndOffset,
                idleTimer = timer,
            )
            previous?.reader
        }
        if (displaced != null) {
            closeReaderQuietly(displaced)
        }
    }

    suspend fun closeAll() {
        val readerToClose = lock.withLock {
            removed = true
            segments.clear()
            cachedBytes = 0L
            val current = parked.also { parked = null }
            current?.idleTimer?.cancel()
            current?.reader
        }
        if (readerToClose != null) {
            closeReaderQuietly(readerToClose)
        }
    }

    private suspend fun closeParkedIfMatches(target: ByteChunkReader) {
        val toClose = lock.withLock {
            val current = parked
            if (current != null && current.reader === target) {
                parked = null
                current.reader
            } else {
                null
            }
        }
        if (toClose != null) {
            closeReaderQuietly(toClose)
        }
    }

    private fun touchLocked(segment: CachedStreamSegment) {
        segments.remove(segment.start)
        segments[segment.start] = segment
    }

    private fun evictIfOverBudgetLocked(protectedStart: Long) {
        while (cachedBytes > RAW_PROXY_MAX_CACHE_BYTES || segments.size > RAW_PROXY_MAX_CACHE_SEGMENTS) {
            val victimKey = segments.keys.firstOrNull { it != 0L && it != protectedStart }
                ?: segments.keys.firstOrNull { it != protectedStart }
                ?: break
            val evicted = segments.remove(victimKey) ?: break
            cachedBytes = (cachedBytes - evicted.bytes.size.toLong()).coerceAtLeast(0L)
        }
    }
}

private suspend fun closeReaderQuietly(reader: ByteChunkReader) {
    withContext(NonCancellable) {
        try {
            reader.close()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }
}

internal class SocketHostRawStreamProxy : HostRawStreamProxy {
    private class RouteEntry(
        val deckId: String,
        val stream: SeekableByteStream,
        val mimeType: String,
        val cache: RawStreamRouteCache,
    )

    private class ActiveReaderState(
        var reader: ByteChunkReader? = null,
        var readerPos: Long = 0L,
        var readerMaxEnd: Long? = null,
        var hitEof: Boolean = false,
        var readErrored: Boolean = false,
    )

    private class FirstChunkOutcome(
        val bytes: ByteArray?,
        val sliceOffset: Int,
        val sliceLength: Int,
        val fromCache: Boolean,
        val failed: Boolean = false,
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
            cache = RawStreamRouteCache(scope),
        )
        "http://127.0.0.1:$port/$token/media.$ext"
    }

    override suspend fun clearDeck(deckId: String) {
        val [removedEntries, streamsToClose] = lock.withLock {
            val removed = mutableListOf<RouteEntry>()
            val iterator = routes.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next().value
                if (entry.deckId == deckId) {
                    removed += entry
                    iterator.remove()
                }
            }
            val stillReferenced = routes.values.map { it.stream }
            val uniqueStreams = removed
                .map { it.stream }
                .distinct()
                .filter { candidate -> stillReferenced.none { it === candidate } }
            removed to uniqueStreams
        }
        closeRouteCachesQuietly(removedEntries)
        closeStreamsQuietly(streamsToClose)
    }

    override suspend fun closeAsync() {
        val [sock, sel, job, remainingEntries] = lock.withLock {
            closed = true
            val entries = routes.values.toList()
            routes.clear()
            val s = serverSocket.also { serverSocket = null }
            val m = selectorManager.also { selectorManager = null }
            val j = acceptJob.also { acceptJob = null }
            CloseSnapshot(s, m, j, entries)
        }
        job?.cancel(null)
        ignoreErrors { sock?.close() }
        ignoreErrors { sel?.close() }
        closeRouteCachesQuietly(remainingEntries)
        scope.cancel()
        closeStreamsQuietly(remainingEntries.map { it.stream }.distinct())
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
        val entries: List<RouteEntry>,
    )

    private suspend fun closeRouteCachesQuietly(entries: List<RouteEntry>) {
        if (entries.isEmpty()) return
        withContext(NonCancellable) {
            for (entry in entries) {
                try {
                    entry.cache.closeAll()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
            }
        }
    }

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
            var requestCount = 0
            while (scope.isActive && !closed) {
                val timeout = if (requestCount == 0) RAW_PROXY_HEADER_TIMEOUT else RAW_PROXY_KEEP_ALIVE_TIMEOUT
                val parsed = withTimeout(timeout) {
                    val requestLine = input.readLine() ?: return@withTimeout null
                    requestLine to readHeaders(input)
                } ?: break
                requestCount++
                val [requestLine, headers] = parsed
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    writeStatusOnly(output, 400, "Bad Request", keepAlive = false)
                    break
                }
                val method = parts[0].uppercase()
                val version = parts.getOrNull(2)?.uppercase().orEmpty()
                val connectionHeader = headers["connection"]?.lowercase().orEmpty()
                val clientWantsKeepAlive = when {
                    "close" in connectionHeader -> false
                    "keep-alive" in connectionHeader -> true
                    else -> version == "HTTP/1.1"
                }
                if (method != "GET" && method != "HEAD") {
                    writeStatusOnly(output, 405, "Method Not Allowed", keepAlive = clientWantsKeepAlive)
                    if (!clientWantsKeepAlive) break
                    continue
                }
                val rawPath = parts[1].substringBefore('?').trimStart('/')
                val token = rawPath.substringBefore('/')
                val route = lock.withLock { routes[token] }
                if (route == null) {
                    writeStatusOnly(output, 404, "Not Found", keepAlive = clientWantsKeepAlive)
                    if (!clientWantsKeepAlive) break
                    continue
                }
                val keepOpen = serveRoute(
                    route = route,
                    headOnly = method == "HEAD",
                    rangeHeader = headers["range"],
                    clientWantsKeepAlive = clientWantsKeepAlive,
                    output = output,
                )
                if (!keepOpen) break
            }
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
        clientWantsKeepAlive: Boolean,
        output: ByteWriteChannel,
    ): Boolean {
        val initialTotalLength = route.stream.contentLength?.takeIf { it >= 0L }
        val seekable = route.stream.seekable
        val range = resolveRawByteRange(rangeHeader, initialTotalLength, seekable)
        if (range.invalid) {
            val extra = if (initialTotalLength != null) "Content-Range: bytes */$initialTotalLength\r\n" else ""
            writeStatusOnly(output, 416, "Range Not Satisfiable", extra, keepAlive = clientWantsKeepAlive)
            return clientWantsKeepAlive
        }
        if (headOnly || range.length == 0L) {
            writeResponseHeaders(
                output = output,
                mimeType = route.mimeType,
                totalLength = initialTotalLength,
                seekable = seekable,
                range = range,
                keepAlive = clientWantsKeepAlive,
            )
            return clientWantsKeepAlive
        }

        val readerState = ActiveReaderState()
        try {
            val first = resolveFirstChunk(route, range, seekable, readerState)
            if (first.failed) {
                writeStatusOnly(output, 502, "Bad Gateway", keepAlive = false)
                return false
            }
            val effectiveTotalLength = initialTotalLength ?: route.stream.contentLength?.takeIf { it >= 0L }
            val effectiveRange = refineRangeAfterFirstChunk(
                range = range,
                first = first,
                initialTotalLength = initialTotalLength,
                effectiveTotalLength = effectiveTotalLength,
            )
            val declaredContentLen = effectiveRange.length ?: if (!effectiveRange.partial) effectiveTotalLength else null
            val keepAlive = clientWantsKeepAlive && declaredContentLen != null
            writeResponseHeaders(
                output = output,
                mimeType = route.mimeType,
                totalLength = effectiveTotalLength,
                seekable = seekable,
                range = effectiveRange,
                keepAlive = keepAlive,
            )
            val completed = streamFromFirstChunk(
                route = route,
                range = effectiveRange,
                first = first,
                seekable = seekable,
                readerState = readerState,
                output = output,
            )
            return completed && keepAlive
        } finally {
            finalizeReaderState(route, seekable, readerState)
        }
    }

    private suspend fun resolveFirstChunk(
        route: RouteEntry,
        range: RawByteRange,
        seekable: Boolean,
        readerState: ActiveReaderState,
    ): FirstChunkOutcome {
        if (seekable) {
            val cached = route.cache.findCovering(range.offset)
            if (cached != null) {
                val [segStart, segBytes] = cached
                val sliceOff = (range.offset - segStart).toInt()
                val avail = segBytes.size - sliceOff
                val sliceLen = range.length?.let { minOf(avail.toLong(), it).toInt() } ?: avail
                return FirstChunkOutcome(
                    bytes = segBytes,
                    sliceOffset = sliceOff,
                    sliceLength = sliceLen,
                    fromCache = true,
                )
            }
        }
        val opened = acquireReaderAt(
            route = route,
            offset = range.offset,
            remaining = range.length,
            seekable = seekable,
            readerState = readerState,
        )
        if (!opened) {
            return FirstChunkOutcome(bytes = null, sliceOffset = 0, sliceLength = 0, fromCache = false, failed = true)
        }
        val chunk = readNextChunk(route, range.length, seekable, readerState)
        if (readerState.readErrored) {
            return FirstChunkOutcome(bytes = null, sliceOffset = 0, sliceLength = 0, fromCache = false, failed = true)
        }
        if (chunk == null) {
            return FirstChunkOutcome(bytes = null, sliceOffset = 0, sliceLength = 0, fromCache = false)
        }
        val sliceLen = range.length?.let { minOf(chunk.size.toLong(), it).toInt() } ?: chunk.size
        return FirstChunkOutcome(
            bytes = chunk,
            sliceOffset = 0,
            sliceLength = sliceLen,
            fromCache = false,
        )
    }

    private fun refineRangeAfterFirstChunk(
        range: RawByteRange,
        first: FirstChunkOutcome,
        initialTotalLength: Long?,
        effectiveTotalLength: Long?,
    ): RawByteRange {
        if (first.bytes == null && range.length == null) {
            return range.copy(length = 0L)
        }
        if (initialTotalLength == null && effectiveTotalLength != null && !range.partial && range.offset == 0L) {
            return range.copy(length = effectiveTotalLength)
        }
        return range
    }

    private suspend fun streamFromFirstChunk(
        route: RouteEntry,
        range: RawByteRange,
        first: FirstChunkOutcome,
        seekable: Boolean,
        readerState: ActiveReaderState,
        output: ByteWriteChannel,
    ): Boolean {
        var pos = range.offset
        var remaining = range.length
        if (first.bytes != null && first.sliceLength > 0) {
            writeChunkToSocket(output, first.bytes, first.sliceOffset, first.sliceLength)
            pos += first.sliceLength.toLong()
            remaining = remaining?.let { it - first.sliceLength.toLong() }
        } else if (first.bytes == null) {
            return remaining == null || remaining == 0L
        }

        // Serve any contiguous cached prefix directly from RAM before opening a guest reader.
        if (seekable && readerState.reader == null) {
            while (remaining == null || remaining > 0L) {
                val cached = route.cache.findCovering(pos) ?: break
                val [segStart, segBytes] = cached
                val sliceOff = (pos - segStart).toInt()
                val avail = segBytes.size - sliceOff
                val writeLen = remaining?.let { minOf(avail.toLong(), it).toInt() } ?: avail
                if (writeLen <= 0) break
                writeChunkToSocket(output, segBytes, sliceOff, writeLen)
                pos += writeLen.toLong()
                remaining = remaining?.let { it - writeLen.toLong() }
            }
        }

        if (remaining != null && remaining <= 0L) return true

        if (readerState.reader == null) {
            val opened = acquireReaderAt(
                route = route,
                offset = pos,
                remaining = remaining,
                seekable = seekable,
                readerState = readerState,
            )
            if (!opened) return false
        }

        while (remaining == null || remaining > 0L) {
            val chunk = readNextChunk(route, remaining, seekable, readerState) ?: break
            val writeLen = remaining?.let { minOf(chunk.size.toLong(), it).toInt() } ?: chunk.size
            if (writeLen <= 0) break
            writeChunkToSocket(output, chunk, 0, writeLen)
            pos += writeLen.toLong()
            remaining = remaining?.let { it - writeLen.toLong() }
        }
        return !readerState.readErrored && (remaining == null || remaining <= 0L)
    }

    private suspend fun acquireReaderAt(
        route: RouteEntry,
        offset: Long,
        remaining: Long?,
        seekable: Boolean,
        readerState: ActiveReaderState,
    ): Boolean {
        val neededEnd = remaining?.let { offset + it }
        if (seekable) {
            val parked = route.cache.takeParkedReader(offset, neededEnd)
            if (parked != null) {
                readerState.reader = parked.first
                readerState.readerPos = offset
                readerState.readerMaxEnd = parked.second
                return true
            }
        }
        val opened = try {
            withTimeout(RAW_PROXY_OPEN_TIMEOUT) {
                route.stream.open(offset, remaining)
            }
        } catch (_: TimeoutCancellationException) {
            readerState.readErrored = true
            return false
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            readerState.readErrored = true
            return false
        }
        readerState.reader = opened
        readerState.readerPos = offset
        readerState.readerMaxEnd = remaining?.let { offset + it }
        return true
    }

    private suspend fun readNextChunk(
        route: RouteEntry,
        remaining: Long?,
        seekable: Boolean,
        readerState: ActiveReaderState,
    ): ByteArray? {
        val reader = readerState.reader ?: return null
        val maxRead = if (remaining != null) {
            if (remaining <= 0L) return null
            minOf(RAW_PROXY_CHUNK_BYTES.toLong(), remaining).toInt()
        } else {
            RAW_PROXY_CHUNK_BYTES
        }
        val chunk = try {
            withTimeout(RAW_PROXY_READ_TIMEOUT) {
                reader.read(maxRead)
            }
        } catch (_: TimeoutCancellationException) {
            readerState.readErrored = true
            return null
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            readerState.readErrored = true
            return null
        }
        if (chunk == null || chunk.isEmpty()) {
            readerState.hitEof = true
            return null
        }
        val chunkStart = readerState.readerPos
        readerState.readerPos += chunk.size.toLong()
        if (seekable) {
            route.cache.put(chunkStart, chunk)
        }
        return chunk
    }

    private suspend fun writeChunkToSocket(
        output: ByteWriteChannel,
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ) {
        withTimeout(RAW_PROXY_IO_TIMEOUT) {
            output.writeFully(bytes, offset, offset + length)
            output.flush()
        }
    }

    private suspend fun finalizeReaderState(
        route: RouteEntry,
        seekable: Boolean,
        readerState: ActiveReaderState,
    ) {
        val reader = readerState.reader ?: return
        readerState.reader = null
        val canPark = seekable &&
            !closed &&
            !route.cache.removed &&
            !readerState.hitEof &&
            !readerState.readErrored &&
            (readerState.readerMaxEnd == null || readerState.readerPos < readerState.readerMaxEnd!!)
        if (canPark) {
            withContext(NonCancellable) {
                route.cache.parkReader(
                    reader = reader,
                    nextOffset = readerState.readerPos,
                    maxEndOffset = readerState.readerMaxEnd,
                )
            }
        } else {
            closeReaderQuietly(reader)
        }
    }

    private suspend fun writeResponseHeaders(
        output: ByteWriteChannel,
        mimeType: String,
        totalLength: Long?,
        seekable: Boolean,
        range: RawByteRange,
        keepAlive: Boolean,
    ) {
        val headerBlock = buildString {
            if (range.partial) {
                append("HTTP/1.1 206 Partial Content\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: ").append(mimeType).append("\r\n")
            append("Cache-Control: no-store\r\n")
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
            append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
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
        keepAlive: Boolean = false,
    ) {
        val conn = if (keepAlive) "keep-alive" else "close"
        withTimeout(RAW_PROXY_HEADER_TIMEOUT) {
            output.writeStringUtf8(
                "HTTP/1.1 $code $reason\r\n${extraHeaders}Content-Length: 0\r\nConnection: $conn\r\n\r\n",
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
            ?: return RawByteRange(offset = start, length = null, partial = false)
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

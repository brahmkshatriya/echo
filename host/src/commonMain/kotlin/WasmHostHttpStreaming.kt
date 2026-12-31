@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_STREAM_HANDLE
import dev.brahmkshatriya.echo.sandbox.readBoundedBodyBytes
import dev.brahmkshatriya.nanowasm.NanoWasmHostResourceHandler
import dev.brahmkshatriya.nanowasm.NanoWasmHostResourceRegistry
import dev.brahmkshatriya.nanowasm.NanoWasmHttpHeader
import dev.brahmkshatriya.nanowasm.NanoWasmHttpResponse
import dev.brahmkshatriya.nanowasm.NanoWasmRemoteResourceOperation
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.HttpStatement
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.ChannelWriterContent
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal const val STREAM_INLINE_THRESHOLD_BYTES: Long = 1024L * 1024L
internal const val STREAM_READ_CHUNK_BYTES: Int = 256 * 1024
private const val MAX_OPEN_HTTP_STREAMS: Int = 16
private const val HTTP_STREAM_IDLE_TIMEOUT_MS: Long = 60_000L
private const val MAX_STAGED_UPLOADS: Int = 16
private const val MAX_STAGED_UPLOAD_BYTES: Long = 128L * 1024L * 1024L

internal data class StagedHttpUpload(
    val chunks: List<ByteArray>,
    val totalBytes: Long,
) {
    fun toOutgoingContent(contentType: ContentType?): OutgoingContent = ChannelWriterContent(
        body = {
            for (chunk in chunks) {
                if (chunk.isNotEmpty()) {
                    writeFully(chunk)
                }
            }
        },
        contentType = contentType,
        contentLength = totalBytes,
    )
}

/**
 * Per-extension registry staging chunked HTTP upload payloads exceeding the inline bridge threshold
 * so extensions can upload large request bodies without hitting the 16 MiB single host-call cap.
 */
internal class ExtensionHttpUploadRegistry {
    private class PendingUpload {
        val chunks = mutableListOf<ByteArray>()
        var totalBytes: Long = 0L
    }

    private val lock = Mutex()
    private val uploads = linkedMapOf<Long, PendingUpload>()
    private var nextHandle: Long = 1L

    @Volatile
    private var closed: Boolean = false

    suspend fun open(contentLength: Long?): Long {
        if (contentLength != null && contentLength > MAX_STAGED_UPLOAD_BYTES) {
            throw EchoError.Custom(
                code = "request-too-large",
                message = "HTTP upload Content-Length ($contentLength bytes) exceeds max allowed size ($MAX_STAGED_UPLOAD_BYTES bytes)",
            ).asException()
        }
        return lock.withLock {
            if (closed) {
                throw EchoError.Custom("extension-closed", "Extension is closed").asException()
            }
            if (uploads.size >= MAX_STAGED_UPLOADS) {
                throw EchoError.Custom(
                    code = "too-many-uploads",
                    message = "Too many concurrent staged HTTP uploads (max $MAX_STAGED_UPLOADS)",
                ).asException()
            }
            val handle = nextHandle++
            uploads[handle] = PendingUpload()
            handle
        }
    }

    suspend fun append(handle: Long, chunk: ByteArray) {
        lock.withLock {
            if (closed) {
                throw EchoError.Custom("extension-closed", "Extension is closed").asException()
            }
            val entry = uploads[handle]
                ?: throw EchoError.Custom("upload-not-found", "Unknown HTTP upload handle $handle").asException()
            val nextTotal = entry.totalBytes + chunk.size.toLong()
            if (nextTotal > MAX_STAGED_UPLOAD_BYTES) {
                uploads.remove(handle)
                throw EchoError.Custom(
                    code = "request-too-large",
                    message = "HTTP upload exceeded max allowed size ($MAX_STAGED_UPLOAD_BYTES bytes)",
                ).asException()
            }
            if (chunk.isNotEmpty()) {
                entry.chunks += chunk.copyOf()
                entry.totalBytes = nextTotal
            }
        }
    }

    suspend fun take(handle: Long): StagedHttpUpload {
        return lock.withLock {
            val entry = uploads.remove(handle)
                ?: throw EchoError.Custom("upload-not-found", "Unknown HTTP upload handle $handle").asException()
            StagedHttpUpload(
                chunks = entry.chunks.toList(),
                totalBytes = entry.totalBytes,
            )
        }
    }

    suspend fun abort(handle: Long) {
        lock.withLock {
            uploads.remove(handle)
        }
    }

    suspend fun closeAll() {
        lock.withLock {
            closed = true
            uploads.clear()
        }
    }
}

internal sealed interface HttpHopOutcome {
    data class Redirect(val statusCode: Int, val location: String) : HttpHopOutcome
    data class Complete(val response: NanoWasmHttpResponse) : HttpHopOutcome
}

/**
 * Per-extension coordinator for streaming HTTP responses (>1 MiB) over [NanoWasmHostResourceRegistry]
 * using the standard `ExtensionHostStream` `NEXT` / `RELEASE` protocol.
 */
internal class ExtensionHttpStreamRegistry(
    private val remoteResources: NanoWasmHostResourceRegistry,
) {
    private class ActiveStreamSession(
        val handle: Long,
        val producerJob: Job,
        val channel: Channel<ByteArray>,
        val idleJob: Job,
        val released: AtomicBoolean = AtomicBoolean(false),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val activeStreams = linkedMapOf<Long, ActiveStreamSession>()

    @Volatile
    private var closed: Boolean = false

    suspend fun executeHop(
        statement: HttpStatement,
        redirectCodes: Set<Int>,
        followRedirects: Boolean,
        allowStreaming: Boolean,
        maxNonStreamBytes: Long,
        pauseDeadline: () -> AutoCloseable? = { null },
    ): HttpHopOutcome {
        if (!allowStreaming) {
            return statement.execute { response ->
                val statusCode = response.status.value
                val location = response.headers[HttpHeaders.Location]
                if (followRedirects && statusCode in redirectCodes && location != null) {
                    cancelQuietly(response.bodyAsChannel())
                    HttpHopOutcome.Redirect(statusCode, location)
                } else {
                    val bodyBytes = response.readBoundedBodyBytes(maxNonStreamBytes)
                    HttpHopOutcome.Complete(
                        NanoWasmHttpResponse(
                            statusCode = statusCode,
                            headers = response.toNanoWasmHeaders(),
                            body = bodyBytes,
                        ),
                    )
                }
            }
        }

        val started = CompletableDeferred<HttpHopOutcome>()
        val producerJob = scope.launch {
            var streamChannel: Channel<ByteArray>? = null
            try {
                statement.execute { response ->
                    val statusCode = response.status.value
                    val location = response.headers[HttpHeaders.Location]
                    if (followRedirects && statusCode in redirectCodes && location != null) {
                        cancelQuietly(response.bodyAsChannel())
                        started.complete(HttpHopOutcome.Redirect(statusCode, location))
                        return@execute
                    }
                    val headers = response.toNanoWasmHeaders()
                    val bodyChannel = response.bodyAsChannel()
                    val contentType = response.headers[HttpHeaders.ContentType]
                    val declaredLength = response.headers[HttpHeaders.ContentLength]?.trim()?.toLongOrNull()
                    val [prefixBytes, reachedEof] = when {
                        isIncrementalStreamContentType(contentType) -> ByteArray(0) to false
                        declaredLength != null && declaredLength > STREAM_INLINE_THRESHOLD_BYTES ->
                            ByteArray(0) to false
                        declaredLength != null -> readPrefix(bodyChannel, STREAM_INLINE_THRESHOLD_BYTES.toInt())
                        else -> readChunkedPrefixNonStalling(bodyChannel, STREAM_INLINE_THRESHOLD_BYTES.toInt())
                    }
                    if (reachedEof) {
                        started.complete(
                            HttpHopOutcome.Complete(
                                NanoWasmHttpResponse(
                                    statusCode = statusCode,
                                    headers = headers,
                                    body = prefixBytes,
                                ),
                            ),
                        )
                        return@execute
                    }
                    val channel = Channel<ByteArray>(capacity = 2)
                    streamChannel = channel
                    val currentJob = coroutineContext[Job]!!
                    val handle = registerActiveStream(currentJob, channel, pauseDeadline)
                    started.complete(
                        HttpHopOutcome.Complete(
                            NanoWasmHttpResponse(
                                statusCode = statusCode,
                                headers = headers + NanoWasmHttpHeader(ECHO_HTTP_HEADER_STREAM_HANDLE, handle.toString()),
                                body = prefixBytes,
                            ),
                        ),
                    )
                    val readBuf = ByteArray(STREAM_READ_CHUNK_BYTES)
                    while (true) {
                        val read = bodyChannel.readAvailable(readBuf, 0, readBuf.size)
                        if (read < 0) break
                        if (read == 0) continue
                        channel.send(readBuf.copyOf(read))
                    }
                    channel.close()
                }
            } catch (c: CancellationException) {
                if (!started.isCompleted) {
                    started.completeExceptionally(c)
                } else {
                    streamChannel?.close(c)
                }
                throw c
            } catch (t: Throwable) {
                if (!started.isCompleted) {
                    started.completeExceptionally(t)
                } else {
                    streamChannel?.close(t)
                }
            }
        }
        return try {
            started.await()
        } catch (c: CancellationException) {
            producerJob.cancel(c)
            throw c
        }
    }

    private suspend fun registerActiveStream(
        producerJob: Job,
        channel: Channel<ByteArray>,
        pauseDeadline: () -> AutoCloseable?,
    ): Long {
        if (closed) {
            throw EchoError.Custom("extension-closed", "Extension is closed").asException()
        }
        lock.withLock {
            if (closed) {
                throw EchoError.Custom("extension-closed", "Extension is closed").asException()
            }
            if (activeStreams.size >= MAX_OPEN_HTTP_STREAMS) {
                throw EchoError.Custom(
                    code = "too-many-http-streams",
                    message = "Too many concurrent streaming HTTP responses (max $MAX_OPEN_HTTP_STREAMS)",
                ).asException()
            }
        }

        val lastReadMark = AtomicReference(TimeSource.Monotonic.markNow())
        var sessionRef: ActiveStreamSession? = null

        val handler = NanoWasmHostResourceHandler { operation, _ ->
            if (operation != NanoWasmRemoteResourceOperation.NEXT) {
                throw EchoError.NotSupported.asException("Unsupported HTTP stream operation: $operation")
            }
            lastReadMark.store(TimeSource.Monotonic.markNow())
            val pauseHandle = pauseDeadline()
            val received = try {
                channel.receiveCatching()
            } finally {
                try {
                    pauseHandle?.close()
                } catch (_: Throwable) {
                }
            }
            val chunk = received.getOrNull()
            if (chunk != null) {
                lastReadMark.store(TimeSource.Monotonic.markNow())
                ByteArray(chunk.size + 1).also { out ->
                    out[0] = 1
                    chunk.copyInto(out, 1)
                }
            } else {
                val failure = received.exceptionOrNull()
                sessionRef?.let { cleanupSession(it, releaseRemote = false) }
                if (failure != null && failure !is CancellationException) {
                    throw failure
                }
                byteArrayOf(0)
            }
        }

        val handle = remoteResources.register(
            handler = handler,
            close = {
                sessionRef?.let { cleanupSession(it, releaseRemote = false) }
            },
        )
        val idleJob = scope.launch {
            while (true) {
                val remainingMs = HTTP_STREAM_IDLE_TIMEOUT_MS - lastReadMark.load().elapsedNow().inWholeMilliseconds
                if (remainingMs <= 0L) {
                    sessionRef?.let { cleanupSession(it, releaseRemote = true) }
                    return@launch
                }
                delay(remainingMs.milliseconds)
            }
        }
        val session = ActiveStreamSession(
            handle = handle,
            producerJob = producerJob,
            channel = channel,
            idleJob = idleJob,
        )
        sessionRef = session
        val accepted = lock.withLock {
            if (closed || activeStreams.size >= MAX_OPEN_HTTP_STREAMS) {
                false
            } else {
                activeStreams[handle] = session
                true
            }
        }
        if (!accepted) {
            cleanupSession(session, releaseRemote = true)
            throw EchoError.Custom("too-many-http-streams", "Unable to register streaming HTTP response").asException()
        }
        return handle
    }

    private suspend fun cleanupSession(session: ActiveStreamSession, releaseRemote: Boolean) {
        if (!session.released.compareAndSet(expectedValue = false, newValue = true)) return
        withContext(NonCancellable) {
            lock.withLock { activeStreams.remove(session.handle) }
            session.idleJob.cancel()
            session.channel.close()
            session.producerJob.cancel()
            if (releaseRemote) {
                try {
                    remoteResources.release(session.handle)
                } catch (_: Throwable) {
                }
            }
        }
    }

    suspend fun closeAll() {
        val snapshot = lock.withLock {
            closed = true
            activeStreams.values.toList().also { activeStreams.clear() }
        }
        withContext(NonCancellable) {
            for (session in snapshot) {
                session.released.store(true)
                session.idleJob.cancel()
                session.channel.close()
                session.producerJob.cancel()
                try {
                    remoteResources.release(session.handle)
                } catch (_: Throwable) {
                }
            }
            scope.cancel()
        }
    }
}

private fun isIncrementalStreamContentType(contentType: String?): Boolean {
    val mime = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return mime == "text/event-stream" ||
        mime == "application/x-ndjson" ||
        mime == "application/ndjson" ||
        mime == "application/stream+json"
}

private suspend fun readChunkedPrefixNonStalling(
    channel: ByteReadChannel,
    maxBytes: Int,
): Pair<ByteArray, Boolean> {
    val buf = ByteArray(minOf(64 * 1024, maxBytes.coerceAtLeast(1)))
    val firstRead = channel.readAvailable(buf, 0, buf.size)
    if (firstRead < 0) return ByteArray(0) to true
    val prefix = if (firstRead > 0) buf.copyOf(firstRead) else ByteArray(0)
    return prefix to channel.isClosedForRead
}

private suspend fun readPrefix(channel: ByteReadChannel, maxBytes: Int): Pair<ByteArray, Boolean> {
    val chunks = mutableListOf<ByteArray>()
    val buf = ByteArray(minOf(64 * 1024, maxBytes.coerceAtLeast(1)))
    var total = 0
    while (total < maxBytes) {
        val toRead = minOf(buf.size, maxBytes - total)
        val n = channel.readAvailable(buf, 0, toRead)
        if (n < 0) return mergeChunks(chunks, total) to true
        if (n == 0) continue
        chunks += buf.copyOf(n)
        total += n
    }
    // Peek 1 byte (or small chunk) to see if stream ended right at maxBytes.
    val probe = ByteArray(1)
    while (true) {
        val n = channel.readAvailable(probe, 0, 1)
        if (n < 0) return mergeChunks(chunks, total) to true
        if (n > 0) {
            chunks += probe.copyOf(n)
            total += n
            return mergeChunks(chunks, total) to false
        }
    }
}

private fun mergeChunks(chunks: List<ByteArray>, total: Int): ByteArray {
    if (chunks.isEmpty()) return ByteArray(0)
    if (chunks.size == 1) return chunks[0]
    val out = ByteArray(total)
    var offset = 0
    for (chunk in chunks) {
        chunk.copyInto(out, offset)
        offset += chunk.size
    }
    return out
}

private fun HttpResponse.toNanoWasmHeaders(): List<NanoWasmHttpHeader> =
    headers.entries().flatMap { [name, values] ->
        values.map { value -> NanoWasmHttpHeader(name, value) }
    }

private fun cancelQuietly(channel: ByteReadChannel) {
    try {
        channel.cancel()
    } catch (_: Throwable) {
    }
}

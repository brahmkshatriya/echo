package dev.brahmkshatriya.echo.wasm

import dev.brahmkshatriya.echo.protocol.EchoHostCallbackRequest
import dev.brahmkshatriya.echo.protocol.decodeEnvelope
import dev.brahmkshatriya.echo.protocol.decodeUnitEnvelope
import dev.brahmkshatriya.echo.protocol.encodeHostCallbackRequest
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_CONNECT_TIMEOUT_MS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_FOLLOW_REDIRECTS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_REQUEST_TIMEOUT_MS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_SOCKET_TIMEOUT_MS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_STREAM_HANDLE
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_STREAM_RESPONSE
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_UPLOAD_HANDLE
import dev.brahmkshatriya.nanowasm.extension.ExtensionHostCallback
import dev.brahmkshatriya.nanowasm.extension.ExtensionHostStream
import dev.brahmkshatriya.nanowasm.extension.ExtensionHttp
import dev.brahmkshatriya.nanowasm.extension.ExtensionHttpHeader
import dev.brahmkshatriya.nanowasm.extension.ExtensionHttpRequest
import dev.brahmkshatriya.nanowasm.extension.ExtensionHttpResponse
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineCapability
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.ProxyConfig
import io.ktor.client.engine.callContext
import io.ktor.client.engine.engines
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.plugins.websocket.WEBSOCKETS_KEY
import io.ktor.client.plugins.websocket.WebSocketCapability
import io.ktor.client.plugins.websocket.WebSocketException
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.HttpSendPipeline
import io.ktor.client.request.isUpgradeRequest
import io.ktor.http.HeadersBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodeURLParameter
import io.ktor.http.hostWithPort
import io.ktor.util.AttributeKey
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readBuffer
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.FrameType
import io.ktor.websocket.WebSocketChannelsConfig
import io.ktor.websocket.WebSocketExtension
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.from
import io.ktor.websocket.readReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.io.readByteArray
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.seconds

private const val KTOR_WASI_WEBSOCKET_URL: String = "ktor-wasi://websocket"
private const val KTOR_WASI_HEADER_URL: String = "X-Ktor-Wasi-Url"
private const val KTOR_WASI_HEADER_PROXY: String = "X-Ktor-Wasi-Proxy"
private const val KTOR_WASI_HEADER_HANDLE: String = "X-Ktor-Wasi-Handle"
private const val KTOR_WASI_HEADER_FRAME_TYPE: String = "X-Ktor-Wasi-Frame-Type"
private const val KTOR_WASI_HEADER_FIN: String = "X-Ktor-Wasi-Fin"
private const val KTOR_WASI_HEADER_TIMEOUT_MS: String = "X-Ktor-Wasi-Timeout-Ms"
private const val KTOR_WASI_HEADER_CLOSE_CODE: String = "X-Ktor-Wasi-Close-Code"
private const val WS_RECEIVE_SLICE_MS: Long = 15_000L
private const val INLINE_UPLOAD_LIMIT_BYTES: Int = 1024 * 1024
private const val STREAM_UPLOAD_CHUNK_BYTES: Int = 512 * 1024

private val DISABLE_HOST_REDIRECTS_KEY: AttributeKey<Boolean> =
    AttributeKey("EchoNanoWasmDisableHostRedirects")

internal object ActiveWasmHttpUploadBridge {
    var hostCallback: ExtensionHostCallback? = null
}

internal object ActiveNanoWasmExtensionDispatcher {
    var dispatcher: CoroutineDispatcher? = null
}

/**
 * Ktor [HttpClientEngineFactory] that routes both regular HTTP requests and WebSocket sessions
 * through NanoWasm's non-blocking `ExtensionHttp.request` (`ktor_wasi.request_start` +
 * `request_poll_any`) on the guest's cooperative `ExtensionDispatcher`, so:
 * - concurrent `async` HTTP requests and WebSocket sessions run in true parallel on the host,
 * - Ktor plugins (`HttpTimeout`, `WebSockets` pinger, receive/close loops) never touch Kotlin/Wasm's
 *   blocking `Dispatchers.Default` (`DefaultExecutor.runEventLoop`),
 * - `engine { proxy = ... }`, `followRedirects = false`, and `install(HttpTimeout)` forward cleanly,
 * - large responses stream over [ExtensionHostStream] without hitting the 16 MiB inline cap, and
 * - large uploads (>1 MiB) stream in chunks through the Echo host callback.
 */
internal object NanoWasmParallelWasi : HttpClientEngineFactory<HttpClientEngineConfig> {
    override fun create(block: HttpClientEngineConfig.() -> Unit): HttpClientEngine =
        NanoWasmParallelHttpEngine(HttpClientEngineConfig().apply(block))
}

private var parallelEngineRegistered: Boolean = false

internal fun ensureNanoWasmParallelEngineRegistered() {
    if (parallelEngineRegistered) return
    parallelEngineRegistered = true
    @OptIn(InternalAPI::class)
    engines.append(NanoWasmParallelWasi, 2.0)
}

private class PreparedOutgoingBody(
    val inlineBytes: ByteArray,
    val uploadHandle: Long? = null,
)

private class NanoWasmParallelHttpEngine(
    override val config: HttpClientEngineConfig,
) : HttpClientEngineBase("nanowasm-wasi") {
    private val proxyUrl: String? = config.proxy?.formatProxyUrl()

    override val dispatcher: CoroutineDispatcher =
        config.dispatcher ?: ActiveNanoWasmExtensionDispatcher.dispatcher ?: Dispatchers.Unconfined

    override val supportedCapabilities: Set<HttpClientEngineCapability<*>> =
        setOf(WebSocketCapability, HttpTimeoutCapability)

    @InternalAPI
    override fun install(client: HttpClient) {
        super.install(client)
        client.sendPipeline.intercept(HttpSendPipeline.State) {
            if (client.pluginOrNull(HttpRedirect) == null) {
                context.attributes[DISABLE_HOST_REDIRECTS_KEY] = true
            }
        }
    }

    @InternalAPI
    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        if (data.isUpgradeRequest()) {
            return executeWebSocket(data)
        }
        val callContext = callContext()
        val requestTime = GMTDate()
        val prepared = prepareOutgoingBody(data.body)
        val headers = collectRequestHeaders(data, proxyUrl, prepared.uploadHandle)
        val response = try {
            ExtensionHttp.request(
                ExtensionHttpRequest(
                    method = data.method.value,
                    url = data.url.toString(),
                    headers = headers,
                    body = prepared.inlineBytes,
                ),
            )
        } catch (t: Throwable) {
            prepared.uploadHandle?.let { abortUploadBestEffort(it) }
            throw t
        }

        var streamHandle: Long? = null
        val responseHeaders = HeadersBuilder().apply {
            for ([name, value] in response.headers) {
                if (name.equals(ECHO_HTTP_HEADER_STREAM_HANDLE, ignoreCase = true)) {
                    streamHandle = value.trim().toLongOrNull()
                } else {
                    append(name, value)
                }
            }
        }.build()

        val responseBody: ByteReadChannel = streamHandle?.let { handle ->
            openStreamingResponseBody(callContext, handle, response.body)
        } ?: ByteReadChannel(response.body)

        return HttpResponseData(
            statusCode = HttpStatusCode.fromValue(response.statusCode),
            requestTime = requestTime,
            headers = responseHeaders,
            version = HttpProtocolVersion.HTTP_1_1,
            body = responseBody,
            callContext = callContext,
        )
    }

    @InternalAPI
    private suspend fun executeWebSocket(data: HttpRequestData): HttpResponseData {
        val callContext = callContext()
        val requestTime = GMTDate()
        val response = ExtensionHttp.request(
            ExtensionHttpRequest(
                method = "WS_CONNECT",
                url = KTOR_WASI_WEBSOCKET_URL,
                headers = collectWebSocketHeaders(data, proxyUrl),
            ),
        )
        if (response.statusCode != HttpStatusCode.SwitchingProtocols.value) {
            val detail = response.bodyAsText().trim()
            if (response.statusCode == HttpStatusCode.NotImplemented.value) {
                throw UnsupportedOperationException(
                    detail.ifEmpty { "WebSockets are not supported by this host" },
                )
            }
            throw WebSocketException(
                detail.ifEmpty {
                    "Handshake exception, expected status code ${HttpStatusCode.SwitchingProtocols.value} " +
                        "but was ${response.statusCode}"
                },
            )
        }
        val handle = response.headers.headerValue(KTOR_WASI_HEADER_HANDLE)?.toLongOrNull()
            ?: throw WebSocketException("Host did not return a valid WebSocket handle")
        val cleanHeaders = HeadersBuilder().apply {
            for ([name, value] in response.headers) {
                if (!isReservedControlHeader(name)) {
                    append(name, value)
                }
            }
        }.build()
        val wsConfig = data.attributes[WEBSOCKETS_KEY]
        val session = NanoWasmWebSocketSession(
            handle = handle,
            callContext = callContext,
            channelsConfig = wsConfig.channelsConfig,
            sessionDispatcher = dispatcher,
        )
        return HttpResponseData(
            statusCode = HttpStatusCode.SwitchingProtocols,
            requestTime = requestTime,
            headers = cleanHeaders,
            version = HttpProtocolVersion.HTTP_1_1,
            body = session,
            callContext = callContext,
        )
    }
}

@OptIn(InternalAPI::class)
private class NanoWasmWebSocketSession(
    private val handle: Long,
    callContext: CoroutineContext,
    channelsConfig: WebSocketChannelsConfig,
    sessionDispatcher: CoroutineDispatcher,
) : WebSocketSession {
    private var closed: Boolean = false
    private var hostClosed: Boolean = false
    private val socketJob = Job(callContext[Job])
    private val closeJob = SupervisorJob()
    private val closeScope = CoroutineScope(closeJob + sessionDispatcher)
    private val _incoming: Channel<Frame> = Channel.from(channelsConfig.incoming)
    private val _outgoing: Channel<Frame> = Channel.from(channelsConfig.outgoing)

    override val coroutineContext: CoroutineContext =
        callContext + socketJob + CoroutineName("nanowasm-ws")

    override var masking: Boolean = true
    override var maxFrameSize: Long = Long.MAX_VALUE

    override val incoming: ReceiveChannel<Frame> get() = _incoming
    override val outgoing: SendChannel<Frame> get() = _outgoing
    override val extensions: List<WebSocketExtension<*>> get() = emptyList()

    init {
        socketJob.invokeOnCompletion {
            closeSession(CloseReason.Codes.NORMAL.code, "")
        }
        launch(CoroutineName("nanowasm-ws-outgoing"), start = CoroutineStart.UNDISPATCHED) {
            runOutgoingLoop()
        }
        launch(sessionDispatcher + CoroutineName("nanowasm-ws-incoming")) {
            runIncomingLoop()
        }
    }

    private suspend fun runOutgoingLoop() {
        try {
            for (frame in _outgoing) {
                if (closed) break
                if (frame.frameType == FrameType.CLOSE) {
                    val reason = (frame as? Frame.Close)?.readReason()
                    closeSession(
                        code = reason?.code ?: CloseReason.Codes.NORMAL.code,
                        reason = reason?.message.orEmpty(),
                    )
                    socketJob.complete()
                    break
                }
                sendFrameToHost(frame)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            _incoming.close(t)
            _outgoing.close(t)
            closeHostHandle(CloseReason.Codes.INTERNAL_ERROR.code, "")
            socketJob.completeExceptionally(t)
        } finally {
            closeHostHandle(CloseReason.Codes.NORMAL.code, "")
        }
    }

    private suspend fun runIncomingLoop() {
        try {
            while (!closed && !socketJob.isCompleted) {
                val response = ExtensionHttp.request(
                    ExtensionHttpRequest(
                        method = "WS_RECEIVE",
                        url = KTOR_WASI_WEBSOCKET_URL,
                        headers = listOf(
                            ExtensionHttpHeader(KTOR_WASI_HEADER_HANDLE, handle.toString()),
                            ExtensionHttpHeader(KTOR_WASI_HEADER_TIMEOUT_MS, WS_RECEIVE_SLICE_MS.toString()),
                        ),
                    ),
                )
                if (!handleIncomingResponse(response)) break
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            _incoming.close(t)
        } finally {
            _incoming.close()
            closeHostHandle(CloseReason.Codes.NORMAL.code, "")
        }
    }

    private suspend fun handleIncomingResponse(
        response: ExtensionHttpResponse,
    ): Boolean = when (response.statusCode) {
        200 -> deliverIncomingFrame(decodeIncomingFrame(response))
        204, 404 -> false
        408 -> true
        501 -> {
            val detail = response.bodyAsText().trim()
                .ifEmpty { "WebSockets are not supported by this host" }
            _incoming.close(UnsupportedOperationException(detail))
            false
        }
        else -> {
            val detail = response.bodyAsText().trim()
                .ifEmpty { "WebSocket receive failed (HTTP ${response.statusCode})" }
            _incoming.close(WebSocketException(detail))
            false
        }
    }

    private suspend fun deliverIncomingFrame(frame: Frame): Boolean {
        if (frame.data.size.toLong() > maxFrameSize) {
            val err = WebSocketException(
                "WebSocket frame size ${frame.data.size} exceeds maxFrameSize $maxFrameSize",
            )
            _incoming.close(err)
            closeHostHandle(CloseReason.Codes.TOO_BIG.code, "Frame too big")
            return false
        }
        _incoming.send(frame)
        return frame.frameType != FrameType.CLOSE
    }

    private suspend fun sendFrameToHost(frame: Frame) {
        val typeName = when (frame.frameType) {
            FrameType.TEXT -> "TEXT"
            FrameType.BINARY -> "BINARY"
            FrameType.CLOSE -> "CLOSE"
            FrameType.PING -> "PING"
            FrameType.PONG -> "PONG"
        }
        val response = ExtensionHttp.request(
            ExtensionHttpRequest(
                method = "WS_SEND",
                url = KTOR_WASI_WEBSOCKET_URL,
                headers = listOf(
                    ExtensionHttpHeader(KTOR_WASI_HEADER_HANDLE, handle.toString()),
                    ExtensionHttpHeader(KTOR_WASI_HEADER_FRAME_TYPE, typeName),
                    ExtensionHttpHeader(KTOR_WASI_HEADER_FIN, if (frame.fin) "1" else "0"),
                ),
                body = frame.data,
            ),
        )
        if (response.statusCode !in 200..299) {
            val detail = response.bodyAsText().trim()
                .ifEmpty { "WebSocket send failed (HTTP ${response.statusCode})" }
            throw WebSocketException(detail)
        }
    }

    private fun decodeIncomingFrame(
        response: ExtensionHttpResponse,
    ): Frame {
        val fin = response.headers.headerValue(KTOR_WASI_HEADER_FIN) != "0"
        val rawType = response.headers.headerValue(KTOR_WASI_HEADER_FRAME_TYPE)
        val frameType = when (rawType?.uppercase()) {
            "TEXT" -> FrameType.TEXT
            "BINARY" -> FrameType.BINARY
            "CLOSE" -> FrameType.CLOSE
            "PING" -> FrameType.PING
            "PONG" -> FrameType.PONG
            else -> throw WebSocketException("Host returned unknown WebSocket frame type: $rawType")
        }
        return Frame.byType(
            fin = fin,
            frameType = frameType,
            data = response.body,
            rsv1 = false,
            rsv2 = false,
            rsv3 = false,
        )
    }

    override suspend fun flush() {
        yield()
    }

    @Deprecated(
        "Use cancel() instead.",
        ReplaceWith("cancel()", "kotlinx.coroutines.cancel"),
        level = DeprecationLevel.ERROR,
    )
    override fun terminate() {
        closeSession(CloseReason.Codes.NORMAL.code, "")
        socketJob.cancel()
    }

    private fun closeSession(code: Short, reason: String) {
        if (closed) return
        closed = true
        _incoming.close()
        _outgoing.cancel()
        closeHostHandle(code, reason)
    }

    private fun closeHostHandle(code: Short, reason: String) {
        if (hostClosed) return
        hostClosed = true
        val closeHandle = handle
        closeScope.launch {
            try {
                withTimeoutOrNull(3.seconds) {
                    ExtensionHttp.request(
                        ExtensionHttpRequest(
                            method = "WS_CLOSE",
                            url = KTOR_WASI_WEBSOCKET_URL,
                            headers = listOf(
                                ExtensionHttpHeader(KTOR_WASI_HEADER_HANDLE, closeHandle.toString()),
                                ExtensionHttpHeader(KTOR_WASI_HEADER_CLOSE_CODE, code.toString()),
                            ),
                            body = reason.encodeToByteArray(),
                        ),
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // Best-effort close notification.
            } finally {
                closeJob.cancel()
            }
        }
    }
}

private fun NanoWasmParallelHttpEngine.openStreamingResponseBody(
    callContext: CoroutineContext,
    handle: Long,
    prefix: ByteArray,
): ByteReadChannel {
    val hostStream = ExtensionHostStream(handle)
    return writer(callContext, autoFlush = true) {
        try {
            if (prefix.isNotEmpty()) {
                channel.writeFully(prefix)
            }
            while (true) {
                val chunk = hostStream.next() ?: break
                if (chunk.isNotEmpty()) {
                    channel.writeFully(chunk)
                }
            }
        } finally {
            withContext(NonCancellable) {
                try {
                    hostStream.release()
                } catch (_: Throwable) {
                }
            }
        }
    }.channel
}

private suspend fun abortUploadBestEffort(handle: Long) {
    val cb = ActiveWasmHttpUploadBridge.hostCallback ?: return
    withContext(NonCancellable) {
        try {
            cb.invoke(encodeHostCallbackRequest(EchoHostCallbackRequest.HttpUploadAbort(handle)))
                .decodeUnitEnvelope()
        } catch (_: Throwable) {
        }
    }
}

private suspend fun prepareOutgoingBody(body: OutgoingContent): PreparedOutgoingBody {
    if (body is OutgoingContent.NoContent) return PreparedOutgoingBody(ByteArray(0))
    if (body is OutgoingContent.ContentWrapper) return prepareOutgoingBody(body.delegate())
    val cb = ActiveWasmHttpUploadBridge.hostCallback
    if (body is OutgoingContent.ByteArrayContent) {
        val bytes = body.bytes()
        if (bytes.size <= INLINE_UPLOAD_LIMIT_BYTES || cb == null) {
            return PreparedOutgoingBody(bytes)
        }
        return streamBytesUpload(cb, bytes)
    }
    if (cb == null) {
        return PreparedOutgoingBody(readOutgoingBodyInline(body))
    }
    return when (body) {
        is OutgoingContent.ReadChannelContent -> streamChannelUpload(cb, body.readFrom(), body.contentLength)
        is OutgoingContent.WriteChannelContent -> coroutineScope {
            val channel = ByteChannel(autoFlush = true)
            val writerJob = launch {
                try {
                    body.writeTo(channel)
                } finally {
                    channel.flushAndClose()
                }
            }
            try {
                streamChannelUpload(cb, channel, body.contentLength)
            } finally {
                writerJob.join()
            }
        }
        else -> PreparedOutgoingBody(ByteArray(0))
    }
}

private suspend fun streamBytesUpload(
    cb: ExtensionHostCallback,
    bytes: ByteArray,
): PreparedOutgoingBody {
    val handle = cb.invoke(
        encodeHostCallbackRequest(EchoHostCallbackRequest.HttpUploadOpen(bytes.size.toLong())),
    ).decodeEnvelope<Long>()
    try {
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + STREAM_UPLOAD_CHUNK_BYTES, bytes.size)
            val chunk = bytes.copyOfRange(offset, end)
            cb.invoke(
                encodeHostCallbackRequest(EchoHostCallbackRequest.HttpUploadChunk(handle, chunk)),
            ).decodeUnitEnvelope()
            offset = end
        }
        return PreparedOutgoingBody(ByteArray(0), uploadHandle = handle)
    } catch (t: Throwable) {
        abortUploadBestEffort(handle)
        throw t
    }
}

private suspend fun streamChannelUpload(
    cb: ExtensionHostCallback,
    channel: ByteReadChannel,
    contentLength: Long?,
): PreparedOutgoingBody {
    val initialChunks = mutableListOf<ByteArray>()
    var initialTotal = 0
    val buffer = ByteArray(STREAM_UPLOAD_CHUNK_BYTES)
    var uploadHandle: Long? = null
    try {
        while (true) {
            val read = channel.readAvailable(buffer, 0, buffer.size)
            if (read < 0) break
            if (read == 0) continue
            val chunk = buffer.copyOf(read)
            val existingHandle = uploadHandle
            if (existingHandle != null) {
                cb.invoke(
                    encodeHostCallbackRequest(EchoHostCallbackRequest.HttpUploadChunk(existingHandle, chunk)),
                ).decodeUnitEnvelope()
            } else if (initialTotal + read <= INLINE_UPLOAD_LIMIT_BYTES) {
                initialChunks += chunk
                initialTotal += read
            } else {
                val opened = cb.invoke(
                    encodeHostCallbackRequest(EchoHostCallbackRequest.HttpUploadOpen(contentLength)),
                ).decodeEnvelope<Long>()
                uploadHandle = opened
                for (buffered in initialChunks) {
                    cb.invoke(
                        encodeHostCallbackRequest(EchoHostCallbackRequest.HttpUploadChunk(opened, buffered)),
                    ).decodeUnitEnvelope()
                }
                initialChunks.clear()
                cb.invoke(
                    encodeHostCallbackRequest(EchoHostCallbackRequest.HttpUploadChunk(opened, chunk)),
                ).decodeUnitEnvelope()
            }
        }
        val finalHandle = uploadHandle
        if (finalHandle != null) {
            return PreparedOutgoingBody(ByteArray(0), uploadHandle = finalHandle)
        }
        if (initialChunks.isEmpty()) return PreparedOutgoingBody(ByteArray(0))
        if (initialChunks.size == 1) return PreparedOutgoingBody(initialChunks[0])
        val merged = ByteArray(initialTotal)
        var offset = 0
        for (chunk in initialChunks) {
            chunk.copyInto(merged, offset)
            offset += chunk.size
        }
        return PreparedOutgoingBody(merged)
    } catch (t: Throwable) {
        uploadHandle?.let { abortUploadBestEffort(it) }
        throw t
    }
}

private fun ProxyConfig.formatProxyUrl(): String = buildString {
    val u = url
    append(u.protocol.name)
    append("://")
    val user = u.user
    if (user != null) {
        append(user.encodeURLParameter(spaceToPlus = false))
        val password = u.password
        if (password != null) {
            append(':')
            append(password.encodeURLParameter(spaceToPlus = false))
        }
        append('@')
    }
    append(u.hostWithPort)
}

private fun List<ExtensionHttpHeader>.headerValue(name: String): String? =
    firstOrNull { it.name.equals(name, ignoreCase = true) }?.value

private fun collectWebSocketHeaders(
    data: HttpRequestData,
    proxyUrl: String?,
): List<ExtensionHttpHeader> {
    val result = mutableListOf(ExtensionHttpHeader(KTOR_WASI_HEADER_URL, data.url.toString()))
    var manualProxy: String? = null
    data.headers.forEach { name, values ->
        if (name.equals(KTOR_WASI_HEADER_PROXY, ignoreCase = true)) {
            manualProxy = values.lastOrNull()
            return@forEach
        }
        if (isReservedControlHeader(name)) return@forEach
        for (value in values) {
            result += ExtensionHttpHeader(name, value)
        }
    }
    data.body.headers.forEach { name, values ->
        if (isReservedControlHeader(name)) return@forEach
        for (value in values) {
            result += ExtensionHttpHeader(name, value)
        }
    }
    val effectiveProxy = proxyUrl ?: manualProxy
    if (effectiveProxy != null) {
        result += ExtensionHttpHeader(KTOR_WASI_HEADER_PROXY, effectiveProxy)
    }
    return result
}

private fun isReservedControlHeader(name: String): Boolean =
    name.startsWith("X-Ktor-Wasi-", ignoreCase = true)

private fun collectRequestHeaders(
    data: HttpRequestData,
    proxyUrl: String?,
    uploadHandle: Long?,
): List<ExtensionHttpHeader> {
    val result = mutableListOf<ExtensionHttpHeader>()
    var hasContentType = false
    data.headers.forEach { name, values ->
        if (isReservedControlHeader(name)) return@forEach
        if (name.equals(HttpHeaders.ContentType, ignoreCase = true)) {
            hasContentType = true
        }
        for (value in values) {
            result += ExtensionHttpHeader(name, value)
        }
    }
    data.body.headers.forEach { name, values ->
        if (isReservedControlHeader(name)) return@forEach
        if (name.equals(HttpHeaders.ContentType, ignoreCase = true)) {
            hasContentType = true
        }
        for (value in values) {
            result += ExtensionHttpHeader(name, value)
        }
    }
    if (!hasContentType) {
        data.body.contentType?.let { ct ->
            result += ExtensionHttpHeader(HttpHeaders.ContentType, ct.toString())
        }
    }
    if (proxyUrl != null) {
        result += ExtensionHttpHeader(KTOR_WASI_HEADER_PROXY, proxyUrl)
    }
    if (data.attributes.getOrNull(DISABLE_HOST_REDIRECTS_KEY) == true) {
        result += ExtensionHttpHeader(ECHO_HTTP_HEADER_FOLLOW_REDIRECTS, "false")
    }
    data.getCapabilityOrNull(HttpTimeoutCapability)?.let { timeout ->
        timeout.connectTimeoutMillis?.let {
            result += ExtensionHttpHeader(ECHO_HTTP_HEADER_CONNECT_TIMEOUT_MS, it.toString())
        }
        timeout.socketTimeoutMillis?.let {
            result += ExtensionHttpHeader(ECHO_HTTP_HEADER_SOCKET_TIMEOUT_MS, it.toString())
        }
        timeout.requestTimeoutMillis?.let {
            result += ExtensionHttpHeader(ECHO_HTTP_HEADER_REQUEST_TIMEOUT_MS, it.toString())
        }
    }
    result += ExtensionHttpHeader(ECHO_HTTP_HEADER_STREAM_RESPONSE, "true")
    if (uploadHandle != null) {
        result += ExtensionHttpHeader(ECHO_HTTP_HEADER_UPLOAD_HANDLE, uploadHandle.toString())
    }
    return result
}

private suspend fun readOutgoingBodyInline(body: OutgoingContent): ByteArray = when (body) {
    is OutgoingContent.NoContent -> ByteArray(0)
    is OutgoingContent.ByteArrayContent -> body.bytes()
    is OutgoingContent.ReadChannelContent -> body.readFrom().readBuffer().readByteArray()
    is OutgoingContent.WriteChannelContent -> coroutineScope {
        val channel = ByteChannel(autoFlush = true)
        launch {
            try {
                body.writeTo(channel)
            } finally {
                channel.flushAndClose()
            }
        }
        channel.readBuffer().readByteArray()
    }
    is OutgoingContent.ContentWrapper -> readOutgoingBodyInline(body.delegate())
    else -> ByteArray(0)
}

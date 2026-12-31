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
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineCapability
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.ProxyConfig
import io.ktor.client.engine.callContext
import io.ktor.client.engine.engines
import io.ktor.client.engine.wasi.Wasi
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.plugins.pluginOrNull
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlin.coroutines.CoroutineContext

private const val KTOR_WASI_HEADER_PROXY: String = "X-Ktor-Wasi-Proxy"
private const val INLINE_UPLOAD_LIMIT_BYTES: Int = 1024 * 1024
private const val STREAM_UPLOAD_CHUNK_BYTES: Int = 512 * 1024

private val DISABLE_HOST_REDIRECTS_KEY: AttributeKey<Boolean> =
    AttributeKey("EchoNanoWasmDisableHostRedirects")

internal object ActiveWasmHttpUploadBridge {
    var hostCallback: ExtensionHostCallback? = null
}

/**
 * Ktor [HttpClientEngineFactory] that routes regular HTTP requests through NanoWasm's non-blocking
 * `ExtensionHttp.request` (`ktor_wasi.request_start` + `request_poll_any`) so concurrent `async`
 * requests execute in true parallel on the host, while:
 * - delegating WebSocket upgrades to [Wasi],
 * - forwarding `engine { proxy = ... }` settings to the host,
 * - forwarding `followRedirects = false` and `install(HttpTimeout)` timeouts to the host,
 * - streaming large responses over [ExtensionHostStream] without hitting the 16 MiB inline cap, and
 * - streaming large uploads (>1 MiB) in chunks through the Echo host callback.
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
    private val wasiDelegate: HttpClientEngine = Wasi.create()
    private val proxyUrl: String? = config.proxy?.formatProxyUrl()

    override val dispatcher: CoroutineDispatcher = Dispatchers.Unconfined

    override val supportedCapabilities: Set<HttpClientEngineCapability<*>> =
        wasiDelegate.supportedCapabilities + HttpTimeoutCapability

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
            return wasiDelegate.execute(withProxyHeader(data, proxyUrl))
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

    override fun close() {
        try {
            wasiDelegate.close()
        } finally {
            super.close()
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

@InternalAPI
private fun withProxyHeader(data: HttpRequestData, proxyUrl: String?): HttpRequestData {
    val hasManualProxy = data.headers.names().any { it.equals(KTOR_WASI_HEADER_PROXY, ignoreCase = true) }
    if (proxyUrl == null && !hasManualProxy) return data
    val rebuilt = HeadersBuilder().apply {
        data.headers.forEach { name, values ->
            if (!name.equals(KTOR_WASI_HEADER_PROXY, ignoreCase = true)) {
                appendAll(name, values)
            }
        }
        if (proxyUrl != null) {
            append(KTOR_WASI_HEADER_PROXY, proxyUrl)
        }
    }.build()
    return HttpRequestData(
        url = data.url,
        method = data.method,
        headers = rebuilt,
        body = data.body,
        executionContext = data.executionContext,
        attributes = data.attributes,
    )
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

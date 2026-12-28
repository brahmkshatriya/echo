@file:OptIn(InternalAPI::class)

package dev.brahmkshatriya.echo.testing

import dev.brahmkshatriya.echo.dsl.ECHO_CREDENTIAL_HEADER
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.sandbox.executeForwardedHttpRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.UnsupportedContentTypeException
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineCapability
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.plugins.websocket.WebSocketCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.isUpgradeRequest
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.toByteArray
import io.ktor.utils.io.writer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

internal class EchoTestHttpTransport(
    private val extensionId: String,
    private val permissions: EchoExtensionPermissions?,
    private val credentials: EchoTestCredentials,
    private val packageCredentials: EchoTestCredentials,
    private val recordRequest: suspend (EchoTestHttpRequest) -> Unit,
    private val customHttpHandler: (suspend (EchoTestHttpRequest) -> EchoTestHttpResponse)?,
    private val httpInterceptor: (
        suspend (
            request: EchoTestHttpRequest,
            proceed: suspend (EchoTestHttpRequest) -> EchoTestHttpResponse,
        ) -> EchoTestHttpResponse
    )?,
) : AutoCloseable {
    private val initLock = Mutex()

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var liveClient: HttpClient? = null

    val client: HttpClient = HttpClient(EchoTestHttpEngine()) {
        expectSuccess = false
        followRedirects = true
    }

    internal suspend fun ensureLiveClient(): HttpClient {
        check(!closed) { "EchoTestRuntime has already been closed" }
        liveClient?.let { return it }
        return initLock.withLock {
            check(!closed) { "EchoTestRuntime has already been closed" }
            liveClient ?: HttpClient {
                expectSuccess = false
                followRedirects = false
            }.also { created ->
                liveClient = created
                if (closed) {
                    liveClient = null
                    created.close()
                    error("EchoTestRuntime has already been closed")
                }
            }
        }
    }

    private suspend fun executeLiveHttp(request: EchoTestHttpRequest): EchoTestHttpResponse {
        val activeClient = ensureLiveClient()
        val response = executeForwardedHttpRequest(
            client = activeClient,
            url = request.url,
            method = request.method,
            headers = request.headers.entries.map { it.key to it.value },
            body = request.body,
            explicitContentType = request.contentType,
        )
        val responseHeaders = linkedMapOf<String, List<String>>()
        response.headers.entries().forEach { [name, values] ->
            responseHeaders[name] = values
        }
        return EchoTestHttpResponse(
            statusCode = response.status.value,
            headers = responseHeaders,
            body = response.bodyAsBytes(),
        )
    }

    internal suspend fun resolveCredentialBinding(bindingName: String, url: String): Pair<String, String> =
        if (bindingName.startsWith("package:")) {
            packageCredentials.resolveHttpHeader(bindingName.removePrefix("package:"), url)
        } else {
            credentials.resolveHttpHeader(bindingName, url)
        }

    private inner class EchoTestHttpEngine : HttpClientEngineBase("echo-test") {
        override val config: HttpClientEngineConfig = HttpClientEngineConfig()

        override val supportedCapabilities: Set<HttpClientEngineCapability<*>> =
            setOf(WebSocketCapability, HttpTimeoutCapability)

        override suspend fun execute(data: HttpRequestData): HttpResponseData {
            val urlString = data.url.toString()
            if (data.isUpgradeRequest()) {
                return executeUpgradeRequest(data, urlString)
            }
            return executeStandardRequest(data, urlString)
        }

        private suspend fun executeUpgradeRequest(data: HttpRequestData, urlString: String): HttpResponseData {
            permissions?.let { EchoTestPermissions.checkWebSocketUrl(extensionId, it, urlString) }
            val credentialName = data.headers[ECHO_CREDENTIAL_HEADER]
                ?: data.body.headers[ECHO_CREDENTIAL_HEADER]
            val injectedHeader = credentialName?.let { resolveCredentialBinding(it, urlString) }
            val effectiveHeaders = Headers.build {
                data.headers.entries().forEach { [name, values] ->
                    if (!name.equals(ECHO_CREDENTIAL_HEADER, ignoreCase = true)) {
                        appendAll(name, values)
                    }
                }
                if (injectedHeader != null) {
                    remove(injectedHeader.first)
                    append(injectedHeader.first, injectedHeader.second)
                }
            }
            val recordedHeaders = linkedMapOf<String, String>()
            effectiveHeaders.entries().forEach { [name, values] ->
                recordedHeaders[name] = values.joinToString(", ")
            }
            recordRequest(
                EchoTestHttpRequest(
                    method = data.method.value,
                    url = urlString,
                    headers = recordedHeaders,
                ),
            )
            val liveEngine = ensureLiveClient().engine
            if (WebSocketCapability !in liveEngine.supportedCapabilities) {
                throw UnsupportedOperationException(
                    "Underlying live Ktor client engine does not support WebSocket upgrade requests",
                )
            }
            val effectiveData = HttpRequestData(
                url = data.url,
                method = data.method,
                headers = effectiveHeaders,
                body = data.body,
                executionContext = data.executionContext,
                attributes = data.attributes,
            )
            return liveEngine.execute(effectiveData)
        }

        private suspend fun executeStandardRequest(data: HttpRequestData, urlString: String): HttpResponseData {
            permissions?.let { EchoTestPermissions.checkHttpUrl(extensionId, it, urlString) }

            val credentialName = data.headers[ECHO_CREDENTIAL_HEADER]
                ?: data.body.headers[ECHO_CREDENTIAL_HEADER]
            val injectedHeader = credentialName?.let { resolveCredentialBinding(it, urlString) }

            val effectiveHeaders = linkedMapOf<String, String>()
            data.headers.entries().forEach { [name, values] ->
                if (!name.equals(ECHO_CREDENTIAL_HEADER, ignoreCase = true)) {
                    effectiveHeaders[name] = values.joinToString(", ")
                }
            }
            data.body.headers.entries().forEach { [name, values] ->
                val alreadyPresent = effectiveHeaders.keys.any { it.equals(name, ignoreCase = true) }
                if (!name.equals(ECHO_CREDENTIAL_HEADER, ignoreCase = true) && !alreadyPresent) {
                    effectiveHeaders[name] = values.joinToString(", ")
                }
            }
            val contentType = data.body.contentType?.toString()
                ?: effectiveHeaders.entries
                    .firstOrNull { it.key.equals(HttpHeaders.ContentType, ignoreCase = true) }
                    ?.value
            if (injectedHeader != null) {
                effectiveHeaders.keys.firstOrNull { it.equals(injectedHeader.first, ignoreCase = true) }
                    ?.let(effectiveHeaders::remove)
                effectiveHeaders[injectedHeader.first] = injectedHeader.second
            }

            val bodyBytes = readOutgoingContent(data.body)
            val testRequest = EchoTestHttpRequest(
                method = data.method.value,
                url = urlString,
                headers = effectiveHeaders.toMap(),
                body = bodyBytes,
                contentType = contentType,
            )
            recordRequest(testRequest)

            val baseExecutor: suspend (EchoTestHttpRequest) -> EchoTestHttpResponse =
                customHttpHandler ?: ::executeLiveHttp
            val requestTime = GMTDate()
            val response = httpInterceptor?.invoke(testRequest, baseExecutor)
                ?: baseExecutor(testRequest)

            val ktorHeaders = Headers.build {
                response.headers.forEach { [name, values] ->
                    appendAll(name, values)
                }
            }
            return HttpResponseData(
                statusCode = HttpStatusCode.fromValue(response.statusCode),
                requestTime = requestTime,
                headers = ktorHeaders,
                version = HttpProtocolVersion.HTTP_1_1,
                body = ByteReadChannel(response.body),
                callContext = callContext(),
            )
        }
    }

    override fun close() {
        closed = true
        try {
            client.close()
        } catch (_: Throwable) {
        }
        val active = liveClient
        liveClient = null
        try {
            active?.close()
        } catch (_: Throwable) {
        }
    }
}

internal suspend fun readOutgoingContent(content: OutgoingContent): ByteArray = when (content) {
    is OutgoingContent.ByteArrayContent -> content.bytes()
    is OutgoingContent.ReadChannelContent -> content.readFrom().toByteArray()
    is OutgoingContent.WriteChannelContent -> coroutineScope {
        writer { content.writeTo(channel) }.channel.toByteArray()
    }
    is OutgoingContent.ContentWrapper -> readOutgoingContent(content.delegate())
    is OutgoingContent.NoContent -> ByteArray(0)
    is OutgoingContent.ProtocolUpgrade -> throw UnsupportedContentTypeException(content)
}

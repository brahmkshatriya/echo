package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException
import io.ktor.client.HttpClient

internal actual fun createPlatformProxyHttpClient(
    proxy: EchoProxySpec,
    installWebSockets: Boolean,
    followRedirects: Boolean,
    connectTimeoutMs: Long,
    socketTimeoutMs: Long,
    requestTimeoutMs: Long?,
): HttpClient = throw EchoError.NotSupported.asException(
    "Custom HTTP/SOCKS proxies are not supported in browser WasmJS environments",
)

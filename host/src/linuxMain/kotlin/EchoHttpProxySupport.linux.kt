package dev.brahmkshatriya.echo.host

import io.ktor.client.HttpClient
import io.ktor.client.engine.ProxyConfig
import io.ktor.client.engine.curl.Curl

internal actual fun createPlatformProxyHttpClient(
    proxy: EchoProxySpec,
    installWebSockets: Boolean,
    followRedirects: Boolean,
    connectTimeoutMs: Long,
    socketTimeoutMs: Long,
    requestTimeoutMs: Long?,
): HttpClient = HttpClient(Curl) {
    configureEchoProxyClientDefaults(
        installWebSockets = installWebSockets,
        followRedirects = followRedirects,
        connectTimeoutMs = connectTimeoutMs,
        socketTimeoutMs = socketTimeoutMs,
        requestTimeoutMs = requestTimeoutMs,
    )
    engine {
        this.proxy = ProxyConfig(proxy.toKtorProxyUrl())
    }
}

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException
import io.ktor.client.HttpClient
import io.ktor.client.engine.ProxyConfig
import io.ktor.client.engine.winhttp.WinHttp

internal actual fun createPlatformProxyHttpClient(
    proxy: EchoProxySpec,
    installWebSockets: Boolean,
    followRedirects: Boolean,
    connectTimeoutMs: Long,
    socketTimeoutMs: Long,
    requestTimeoutMs: Long?,
): HttpClient {
    if (proxy.kind == EchoProxyKind.Socks5) {
        throw EchoError.NotSupported.asException(
            "SOCKS5 proxies are not supported by WinHTTP on Windows; use an HTTP proxy",
        )
    }
    if (proxy.username != null) {
        throw EchoError.NotSupported.asException(
            "Authenticated HTTP proxies are not supported by WinHTTP on Windows",
        )
    }
    return HttpClient(WinHttp) {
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
}

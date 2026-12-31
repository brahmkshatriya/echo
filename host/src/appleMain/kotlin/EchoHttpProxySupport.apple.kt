package dev.brahmkshatriya.echo.host

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin

internal actual fun createPlatformProxyHttpClient(
    proxy: EchoProxySpec,
    installWebSockets: Boolean,
    followRedirects: Boolean,
    connectTimeoutMs: Long,
    socketTimeoutMs: Long,
    requestTimeoutMs: Long?,
): HttpClient = HttpClient(Darwin) {
    configureEchoProxyClientDefaults(
        installWebSockets = installWebSockets,
        followRedirects = followRedirects,
        connectTimeoutMs = connectTimeoutMs,
        socketTimeoutMs = socketTimeoutMs,
        requestTimeoutMs = requestTimeoutMs,
    )
    engine {
        configureSession {
            connectionProxyDictionary = buildDarwinProxyDictionary(proxy)
        }
    }
}

private fun buildDarwinProxyDictionary(proxy: EchoProxySpec): Map<Any?, Any?> = when (proxy.kind) {
    EchoProxyKind.Http, EchoProxyKind.Https -> buildMap {
        put("HTTPEnable", 1)
        put("HTTPProxy", proxy.host)
        put("HTTPPort", proxy.port)
        put("HTTPSEnable", 1)
        put("HTTPSProxy", proxy.host)
        put("HTTPSPort", proxy.port)
        proxy.username?.let { put("HTTPUser", it) }
        proxy.password?.let { put("HTTPPassword", it) }
    }
    EchoProxyKind.Socks5 -> buildMap {
        put("SOCKSEnable", 1)
        put("SOCKSProxy", proxy.host)
        put("SOCKSPort", proxy.port)
        proxy.username?.let { put("SOCKSUser", it) }
        proxy.password?.let { put("SOCKSPassword", it) }
    }
}

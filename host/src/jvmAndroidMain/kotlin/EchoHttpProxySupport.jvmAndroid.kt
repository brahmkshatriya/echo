package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.Authenticator
import okhttp3.Credentials
import java.net.InetSocketAddress
import java.net.Proxy

internal actual fun createPlatformProxyHttpClient(
    proxy: EchoProxySpec,
    installWebSockets: Boolean,
    followRedirects: Boolean,
    connectTimeoutMs: Long,
    socketTimeoutMs: Long,
    requestTimeoutMs: Long?,
): HttpClient {
    val javaProxy = resolveJavaProxy(proxy)
    val proxyAuth = createHttpProxyAuthenticatorOrNull(proxy)

    return HttpClient(OkHttp) {
        configureEchoProxyClientDefaults(
            installWebSockets = installWebSockets,
            followRedirects = followRedirects,
            connectTimeoutMs = connectTimeoutMs,
            socketTimeoutMs = socketTimeoutMs,
            requestTimeoutMs = requestTimeoutMs,
        )
        engine {
            this.proxy = javaProxy
            if (proxyAuth != null) {
                config { proxyAuthenticator(proxyAuth) }
            }
        }
    }
}

private fun resolveJavaProxy(proxy: EchoProxySpec): Proxy = when (proxy.kind) {
    EchoProxyKind.Http -> Proxy(
        Proxy.Type.HTTP,
        InetSocketAddress.createUnresolved(proxy.host, proxy.port),
    )
    EchoProxyKind.Socks5 -> {
        if (proxy.username != null) {
            throw EchoError.NotSupported.asException(
                "Authenticated SOCKS5 proxies are not supported on JVM/Android; use an HTTP proxy or unauthenticated SOCKS5",
            )
        }
        Proxy(
            Proxy.Type.SOCKS,
            InetSocketAddress.createUnresolved(proxy.host, proxy.port),
        )
    }
    EchoProxyKind.Https -> throw EchoError.NotSupported.asException(
        "HTTPS forward proxies are not supported on JVM/Android; use an http:// or socks5:// proxy",
    )
}

private fun createHttpProxyAuthenticatorOrNull(proxy: EchoProxySpec): Authenticator? {
    val user = proxy.username ?: return null
    if (proxy.kind != EchoProxyKind.Http) return null
    val credential = Credentials.basic(user, proxy.password.orEmpty())
    return Authenticator { _, response ->
        if (response.request.header("Proxy-Authorization") != null) {
            null
        } else {
            response.request.newBuilder()
                .header("Proxy-Authorization", credential)
                .build()
        }
    }
}

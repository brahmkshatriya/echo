package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

internal enum class EchoProxyKind(
    val canonicalScheme: String,
    val defaultPort: Int,
) {
    Http("http", 80),
    Https("https", 443),
    Socks5("socks5", 1080),
}

internal data class EchoProxySpec(
    val kind: EchoProxyKind,
    val host: String,
    val port: Int,
    val username: String? = null,
    val password: String? = null,
    val canonicalUrl: String,
) {
    fun toKtorProxyUrl(): Url = URLBuilder().apply {
        protocol = when (kind) {
            EchoProxyKind.Http -> URLProtocol.HTTP
            EchoProxyKind.Https -> URLProtocol.HTTPS
            EchoProxyKind.Socks5 -> URLProtocol.SOCKS
        }
        host = formatProxyHost(this@EchoProxySpec.host)
        port = this@EchoProxySpec.port
        user = username
        password = this@EchoProxySpec.password
    }.build()
}

internal fun parseEchoProxySpec(raw: String): EchoProxySpec {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any { it.code < 0x20 || it.isWhitespace() }) {
        throw invalidProxy("Proxy URL must not be blank or contain whitespace")
    }
    val schemeSep = trimmed.indexOf("://")
    if (schemeSep <= 0) {
        throw invalidProxy("Proxy URL is missing a scheme (expected http://, https://, or socks5://)")
    }
    val scheme = trimmed.substring(0, schemeSep).lowercase()
    val kind = when (scheme) {
        "http" -> EchoProxyKind.Http
        "https" -> EchoProxyKind.Https
        "socks", "socks5", "socks5h" -> EchoProxyKind.Socks5
        else -> throw invalidProxy("Unsupported proxy scheme '$scheme'")
    }
    val remainder = trimmed.substring(schemeSep + 3)
    val authorityEnd = remainder.indexOfAny(charArrayOf('/', '?', '#'))
    val authority = if (authorityEnd < 0) {
        remainder
    } else {
        val trailing = remainder.substring(authorityEnd)
        if (trailing != "/") {
            throw invalidProxy("Proxy URL must not include a path, query, or fragment")
        }
        remainder.substring(0, authorityEnd)
    }
    if (authority.isEmpty()) {
        throw invalidProxy("Proxy URL is missing a host")
    }
    val atIndex = authority.lastIndexOf('@')
    val userInfo = if (atIndex >= 0) authority.substring(0, atIndex) else null
    val hostPort = if (atIndex >= 0) authority.substring(atIndex + 1) else authority
    val [username, password] = parseProxyUserInfo(userInfo)
    val [host, port] = parseProxyHostPort(hostPort, kind.defaultPort)
    val canonical = formatCanonicalProxyUrl(kind, host, port, username, password)
    return EchoProxySpec(
        kind = kind,
        host = host,
        port = port,
        username = username,
        password = password,
        canonicalUrl = canonical,
    )
}

internal expect fun createPlatformProxyHttpClient(
    proxy: EchoProxySpec,
    installWebSockets: Boolean,
    followRedirects: Boolean,
    connectTimeoutMs: Long,
    socketTimeoutMs: Long,
    requestTimeoutMs: Long?,
): HttpClient

internal fun HttpClientConfig<*>.configureEchoProxyClientDefaults(
    installWebSockets: Boolean,
    followRedirects: Boolean,
    connectTimeoutMs: Long,
    socketTimeoutMs: Long,
    requestTimeoutMs: Long?,
) {
    expectSuccess = false
    this.followRedirects = followRedirects
    if (installWebSockets) {
        install(WebSockets)
    } else {
        install(HttpTimeout) {
            connectTimeoutMillis = connectTimeoutMs
            socketTimeoutMillis = socketTimeoutMs
            if (requestTimeoutMs != null) {
                requestTimeoutMillis = requestTimeoutMs
            }
        }
    }
}

/**
 * Bounded LRU pool of proxied Ktor [HttpClient] instances keyed by canonical proxy endpoint and
 * client behavior flags, so extensions reusing a proxy reuse connections without leaking clients.
 */
internal class EchoProxyHttpClientPool(
    private val maxEntries: Int = 16,
) : AutoCloseable {
    private data class PoolKey(
        val canonicalUrl: String,
        val installWebSockets: Boolean,
        val followRedirects: Boolean,
        val connectTimeoutMs: Long,
        val socketTimeoutMs: Long,
        val requestTimeoutMs: Long?,
    )

    private val lock = Mutex()
    private val entries = linkedMapOf<PoolKey, HttpClient>()
    private val retired = ArrayDeque<HttpClient>()

    @Volatile
    private var closed = false

    suspend fun getOrCreate(
        proxyUrl: String,
        installWebSockets: Boolean = false,
        followRedirects: Boolean = false,
        connectTimeoutMs: Long = 15_000L,
        socketTimeoutMs: Long = 20_000L,
        requestTimeoutMs: Long? = 30_000L,
    ): HttpClient {
        check(!closed) { "EchoProxyHttpClientPool is closed" }
        val spec = parseEchoProxySpec(proxyUrl)
        val key = PoolKey(
            canonicalUrl = spec.canonicalUrl,
            installWebSockets = installWebSockets,
            followRedirects = followRedirects,
            connectTimeoutMs = connectTimeoutMs,
            socketTimeoutMs = socketTimeoutMs,
            requestTimeoutMs = requestTimeoutMs,
        )
        var overflowRetired: HttpClient? = null
        val resolved = lock.withLock {
            check(!closed) { "EchoProxyHttpClientPool is closed" }
            val existing = entries.remove(key)
            if (existing != null) {
                entries[key] = existing
                return@withLock existing
            }
            val created = createPlatformProxyHttpClient(
                proxy = spec,
                installWebSockets = installWebSockets,
                followRedirects = followRedirects,
                connectTimeoutMs = connectTimeoutMs,
                socketTimeoutMs = socketTimeoutMs,
                requestTimeoutMs = requestTimeoutMs,
            )
            entries[key] = created
            overflowRetired = evictOldestLocked(keepKey = key)
            created
        }
        closeQuietly(overflowRetired)
        return resolved
    }

    private fun evictOldestLocked(keepKey: PoolKey): HttpClient? {
        if (entries.size <= maxEntries) return null
        val oldestKey = entries.keys.firstOrNull()?.takeIf { it != keepKey } ?: return null
        val evictedClient = entries.remove(oldestKey) ?: return null
        // Defer closing evicted clients so in-flight requests are not aborted mid-flight.
        retired.addLast(evictedClient)
        return if (retired.size > maxEntries * 2) retired.removeFirst() else null
    }

    suspend fun closeAsync() {
        val snapshot = lock.withLock {
            closed = true
            val all = entries.values.toList() + retired.toList()
            entries.clear()
            retired.clear()
            all
        }
        snapshot.forEach(::closeQuietly)
    }

    override fun close() {
        closed = true
        val snapshot = runBlockingOrImmediate(
            suspendBlock = {
                lock.withLock {
                    val all = entries.values.toList() + retired.toList()
                    entries.clear()
                    retired.clear()
                    all
                }
            },
            immediateFallback = {
                val all = entries.values.toList() + retired.toList()
                entries.clear()
                retired.clear()
                all
            },
        )
        snapshot.forEach(::closeQuietly)
    }

    private fun closeQuietly(client: HttpClient?) {
        if (client == null) return
        try {
            client.close()
        } catch (_: Throwable) {
        }
    }
}

private fun parseProxyUserInfo(userInfo: String?): Pair<String?, String?> {
    if (userInfo == null) return null to null
    val colon = userInfo.indexOf(':')
    return if (colon < 0) {
        decodeProxyPercent(userInfo) to null
    } else {
        decodeProxyPercent(userInfo.substring(0, colon)) to decodeProxyPercent(userInfo.substring(colon + 1))
    }
}

private fun parseProxyHostPort(hostPort: String, defaultPort: Int): Pair<String, Int> {
    if (hostPort.isEmpty()) {
        throw invalidProxy("Proxy URL is missing a host")
    }
    if (hostPort.startsWith('[')) {
        val close = hostPort.indexOf(']')
        if (close <= 1) {
            throw invalidProxy("Proxy URL has a malformed IPv6 host")
        }
        val host = hostPort.substring(1, close).lowercase()
        val tail = hostPort.substring(close + 1)
        val port = when {
            tail.isEmpty() -> defaultPort
            tail.startsWith(':') -> parseProxyPort(tail.substring(1))
            else -> throw invalidProxy("Proxy URL has unexpected characters after IPv6 host")
        }
        return host to port
    }
    val firstColon = hostPort.indexOf(':')
    val lastColon = hostPort.lastIndexOf(':')
    if (firstColon != lastColon) {
        throw invalidProxy("IPv6 proxy hosts must be enclosed in brackets")
    }
    val rawHost = if (firstColon < 0) hostPort else hostPort.substring(0, firstColon)
    val port = if (firstColon < 0) defaultPort else parseProxyPort(hostPort.substring(firstColon + 1))
    val normalizedHost = rawHost.lowercase()
    if (normalizedHost.isEmpty() || normalizedHost.any { it == '[' || it == ']' || it == '@' }) {
        throw invalidProxy("Proxy URL has an invalid host")
    }
    return normalizedHost to port
}

private fun parseProxyPort(rawPort: String): Int {
    val port = rawPort.toIntOrNull()
    if (port == null || port !in 1..65_535) {
        throw invalidProxy("Proxy port must be between 1 and 65535")
    }
    return port
}

internal fun formatProxyHost(host: String): String =
    if (':' in host && !host.startsWith('[')) "[$host]" else host

private fun formatCanonicalProxyUrl(
    kind: EchoProxyKind,
    host: String,
    port: Int,
    username: String?,
    password: String?,
): String = buildString {
    append(kind.canonicalScheme)
    append("://")
    if (username != null) {
        append(username.encodeURLParameter(spaceToPlus = false))
        if (password != null) {
            append(':')
            append(password.encodeURLParameter(spaceToPlus = false))
        }
        append('@')
    }
    append(formatProxyHost(host))
    append(':')
    append(port)
}

private fun decodeProxyPercent(value: String): String {
    if ('%' !in value) return value
    val bytes = ByteArray(value.encodeToByteArray().size)
    var outLen = 0
    var i = 0
    while (i < value.length) {
        val ch = value[i]
        if (ch == '%' && i + 2 < value.length) {
            val hi = hexDigit(value[i + 1])
            val lo = hexDigit(value[i + 2])
            if (hi >= 0 && lo >= 0) {
                bytes[outLen++] = ((hi shl 4) or lo).toByte()
                i += 3
                continue
            }
        }
        val encoded = ch.toString().encodeToByteArray()
        for (b in encoded) {
            bytes[outLen++] = b
        }
        i++
    }
    return bytes.decodeToString(0, outLen)
}

private fun hexDigit(ch: Char): Int = when (ch) {
    in '0'..'9' -> ch - '0'
    in 'a'..'f' -> ch - 'a' + 10
    in 'A'..'F' -> ch - 'A' + 10
    else -> -1
}

private fun invalidProxy(message: String) =
    EchoError.Custom("invalid-proxy", message).asException(message)

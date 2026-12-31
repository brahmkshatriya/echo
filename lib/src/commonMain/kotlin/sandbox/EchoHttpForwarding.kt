package dev.brahmkshatriya.echo.sandbox

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.headers
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.HttpStatement
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException

private val EXPLICIT_SCHEME_REGEX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

/** Internal control header instructing the host whether to follow HTTP 3xx redirects (`"false"` returns raw 3xx). */
public const val ECHO_HTTP_HEADER_FOLLOW_REDIRECTS: String = "X-Ktor-Wasi-Follow-Redirects"

/** Internal control header forwarding per-request Ktor `connectTimeoutMillis` to the host. */
public const val ECHO_HTTP_HEADER_CONNECT_TIMEOUT_MS: String = "X-Ktor-Wasi-Connect-Timeout-Ms"

/** Internal control header forwarding per-request Ktor `socketTimeoutMillis` to the host. */
public const val ECHO_HTTP_HEADER_SOCKET_TIMEOUT_MS: String = "X-Ktor-Wasi-Socket-Timeout-Ms"

/** Internal control header forwarding per-request Ktor `requestTimeoutMillis` to the host. */
public const val ECHO_HTTP_HEADER_REQUEST_TIMEOUT_MS: String = "X-Ktor-Wasi-Request-Timeout-Ms"

/** Internal control header indicating the guest engine supports streaming HTTP responses via [ECHO_HTTP_HEADER_STREAM_HANDLE]. */
public const val ECHO_HTTP_HEADER_STREAM_RESPONSE: String = "X-Ktor-Wasi-Stream-Response"

/** Internal response header carrying the host resource handle for streaming remaining response bytes. */
public const val ECHO_HTTP_HEADER_STREAM_HANDLE: String = "X-Ktor-Wasi-Stream-Handle"

/** Internal request header referencing a chunk-uploaded request body staged on the host. */
public const val ECHO_HTTP_HEADER_UPLOAD_HANDLE: String = "X-Ktor-Wasi-Upload-Handle"

/** Minimum clamped per-request HTTP timeout accepted from guest requests (100 ms). */
public const val ECHO_HTTP_MIN_TIMEOUT_MS: Long = 100L

/** Maximum clamped per-request HTTP timeout accepted from guest requests (120 s). */
public const val ECHO_HTTP_MAX_TIMEOUT_MS: Long = 120_000L

/**
 * Clamps a guest-requested timeout value into `[ECHO_HTTP_MIN_TIMEOUT_MS, ECHO_HTTP_MAX_TIMEOUT_MS]`,
 * optionally preserving `Long.MAX_VALUE` (`HttpTimeoutConfig.INFINITE_TIMEOUT_MS`) when [allowInfinite] is `true`.
 */
public fun clampGuestHttpTimeoutMs(rawMs: Long?, allowInfinite: Boolean = false): Long? {
    if (rawMs == null || rawMs <= 0L) return null
    if (allowInfinite && rawMs == Long.MAX_VALUE) return Long.MAX_VALUE
    return rawMs.coerceIn(ECHO_HTTP_MIN_TIMEOUT_MS, ECHO_HTTP_MAX_TIMEOUT_MS)
}

/** Returns `true` for HTTP headers managed directly by Ktor's HTTP client engine. */
public fun isManagedHttpHeader(name: String): Boolean =
    name.equals(HttpHeaders.ContentLength, ignoreCase = true) ||
        name.equals(HttpHeaders.TransferEncoding, ignoreCase = true) ||
        name.equals(HttpHeaders.Host, ignoreCase = true) ||
        name.equals(HttpHeaders.ContentType, ignoreCase = true)

/** Safely parses a `Content-Type` header string, returning `null` for blank or malformed values. */
public fun parseContentTypeOrNull(raw: String?): ContentType? {
    val trimmed = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return runCatching { ContentType.parse(trimmed) }.getOrNull()
}

private fun HttpRequestBuilder.configureForwardedHttpRequest(
    method: String,
    headers: List<Pair<String, String>>,
    body: ByteArray,
    explicitContentType: String? = null,
    bodyContent: OutgoingContent? = null,
    connectTimeoutMs: Long? = null,
    socketTimeoutMs: Long? = null,
    requestTimeoutMs: Long? = null,
) {
    val contentTypeHeader = explicitContentType
        ?: headers.firstOrNull { it.first.equals(HttpHeaders.ContentType, ignoreCase = true) }?.second
    val parsedContentType = parseContentTypeOrNull(contentTypeHeader)
    this.method = HttpMethod.parse(method)
    headers {
        for ([name, value] in headers) {
            if (!isManagedHttpHeader(name)) {
                append(name, value)
            }
        }
    }
    if (connectTimeoutMs != null || socketTimeoutMs != null || requestTimeoutMs != null) {
        timeout {
            connectTimeoutMs?.let { connectTimeoutMillis = it }
            socketTimeoutMs?.let { socketTimeoutMillis = it }
            requestTimeoutMs?.let { requestTimeoutMillis = it }
        }
    }
    when {
        bodyContent != null -> setBody(bodyContent)
        body.isNotEmpty() -> setBody(ByteArrayContent(body, contentType = parsedContentType))
        parsedContentType != null -> contentType(parsedContentType)
    }
}

/**
 * Prepares a streaming Ktor [HttpStatement] with filtered engine-managed headers, safe
 * `Content-Type` parsing, optional custom [OutgoingContent], and optional per-request timeouts.
 */
public suspend fun prepareForwardedHttpRequest(
    client: HttpClient,
    url: String,
    method: String,
    headers: List<Pair<String, String>>,
    body: ByteArray = ByteArray(0),
    explicitContentType: String? = null,
    bodyContent: OutgoingContent? = null,
    connectTimeoutMs: Long? = null,
    socketTimeoutMs: Long? = null,
    requestTimeoutMs: Long? = null,
): HttpStatement = client.prepareRequest(url) {
    configureForwardedHttpRequest(
        method = method,
        headers = headers,
        body = body,
        explicitContentType = explicitContentType,
        bodyContent = bodyContent,
        connectTimeoutMs = connectTimeoutMs,
        socketTimeoutMs = socketTimeoutMs,
        requestTimeoutMs = requestTimeoutMs,
    )
}

/**
 * Shared Ktor HTTP request forwarding helper filtering engine-managed headers and safely parsing
 * `Content-Type` without throwing on malformed header strings.
 */
public suspend fun executeForwardedHttpRequest(
    client: HttpClient,
    url: String,
    method: String,
    headers: List<Pair<String, String>>,
    body: ByteArray,
    explicitContentType: String? = null,
    connectTimeoutMs: Long? = null,
    socketTimeoutMs: Long? = null,
    requestTimeoutMs: Long? = null,
): HttpResponse = client.request(url) {
    configureForwardedHttpRequest(
        method = method,
        headers = headers,
        body = body,
        explicitContentType = explicitContentType,
        connectTimeoutMs = connectTimeoutMs,
        socketTimeoutMs = socketTimeoutMs,
        requestTimeoutMs = requestTimeoutMs,
    )
}

/**
 * Reads an HTTP response body bounded by [maxBytes] (when `maxBytes > 0`), checking
 * `Content-Length` upfront and streaming chunks so oversized bodies cannot cause OOM.
 */
public suspend fun HttpResponse.readBoundedBodyBytes(maxBytes: Long): ByteArray {
    if (maxBytes <= 0L) return bodyAsBytes()
    val limit = maxBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val declaredLength = headers[HttpHeaders.ContentLength]?.trim()?.toLongOrNull()
    if (declaredLength != null && declaredLength > limit.toLong()) {
        try {
            bodyAsChannel().cancel()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        throw EchoError.Custom(
            code = "response-too-large",
            message = "HTTP response Content-Length ($declaredLength bytes) exceeds max allowed size ($limit bytes)",
        ).asException()
    }
    val channel = bodyAsChannel()
    val chunks = mutableListOf<ByteArray>()
    val chunkCap = minOf(64 * 1024, limit + 1)
    val buffer = ByteArray(chunkCap)
    var total = 0
    while (true) {
        val remaining = limit - total
        val toRead = minOf(buffer.size, remaining + 1)
        val read = channel.readAvailable(buffer, 0, toRead)
        if (read < 0) break
        if (read == 0) continue
        if (total + read > limit) {
            try {
                channel.cancel()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
            throw EchoError.Custom(
                code = "response-too-large",
                message = "HTTP response body exceeded max allowed size ($limit bytes)",
            ).asException()
        }
        chunks += buffer.copyOf(read)
        total += read
    }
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

/**
 * Resolves an HTTP/HTTPS redirect `Location` or relative link against [baseUrl], handling
 * host-only base URLs (`https://example.com` + `next` -> `https://example.com/next`) and
 * rejecting non-HTTP(S) schemes.
 */
public fun resolveHttpRelativeUrl(baseUrl: String, location: String): String? {
    val clean = location.trim()
    if (clean.isEmpty() || '\u0000' in clean || '\r' in clean || '\n' in clean) return null
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
        return clean
    }
    val schemeEnd = baseUrl.indexOf("://")
    if (schemeEnd <= 0) return null
    val scheme = baseUrl.substring(0, schemeEnd).lowercase()
    if (scheme != "http" && scheme != "https") return null
    if (clean.startsWith("//")) return "$scheme:$clean"
    if (EXPLICIT_SCHEME_REGEX.containsMatchIn(clean)) return null

    if (clean.startsWith("#")) {
        return "${baseUrl.substringBefore('#')}$clean"
    }
    if (clean.startsWith("?")) {
        return "${baseUrl.substringBefore('#').substringBefore('?')}$clean"
    }

    val afterScheme = baseUrl.substring(schemeEnd + 3)
    val pathStart = afterScheme.indexOfAny(charArrayOf('/', '?', '#'))
    val origin = if (pathStart >= 0) baseUrl.substring(0, schemeEnd + 3 + pathStart) else baseUrl
    if (clean.startsWith("/")) {
        return "$origin$clean"
    }

    val rawPath = if (pathStart >= 0 && afterScheme[pathStart] == '/') {
        afterScheme.substring(pathStart).substringBefore('?').substringBefore('#')
    } else {
        "/"
    }
    val baseDir = rawPath.substringBeforeLast('/', "")
    val queryAndFragIdx = clean.indexOfAny(charArrayOf('?', '#'))
    val relPath = if (queryAndFragIdx >= 0) clean.substring(0, queryAndFragIdx) else clean
    val suffix = if (queryAndFragIdx >= 0) clean.substring(queryAndFragIdx) else ""
    val combinedPath = normalizeDotSegments(if (baseDir.isEmpty()) "/$relPath" else "$baseDir/$relPath")
    return "$origin$combinedPath$suffix"
}

/**
 * Returns `true` when [nextUrl] has the same host, effective port, and does not downgrade from
 * HTTPS to HTTP relative to [currentUrl], so standard `Authorization`/`Cookie` headers may remain.
 */
public fun sameOriginForCredentials(currentUrl: String, nextUrl: String): Boolean {
    val currentScheme = currentUrl.substringBefore("://", "").lowercase()
    val nextScheme = nextUrl.substringBefore("://", "").lowercase()
    if (currentScheme == "https" && nextScheme != "https") return false
    val currentHost = EchoSandboxPermissions.extractHttpHost(currentUrl) ?: return false
    val nextHost = EchoSandboxPermissions.extractHttpHost(nextUrl) ?: return false
    return currentHost == nextHost &&
        extractEffectiveHttpPort(currentUrl, currentScheme) == extractEffectiveHttpPort(nextUrl, nextScheme)
}

private fun extractEffectiveHttpPort(url: String, scheme: String): Int {
    val afterScheme = url.substringAfter("://", "")
    val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '\\', '?', '#')).let {
        if (it < 0) afterScheme.length else it
    }
    val hostPort = afterScheme.substring(0, authorityEnd).substringAfterLast('@')
    val portStr = if (hostPort.startsWith('[')) {
        val close = hostPort.indexOf(']')
        if (close >= 0 && close + 1 < hostPort.length && hostPort[close + 1] == ':') {
            hostPort.substring(close + 2)
        } else {
            ""
        }
    } else {
        hostPort.substringAfter(':', "")
    }
    return portStr.toIntOrNull() ?: if (scheme == "https") 443 else 80
}

private fun normalizeDotSegments(path: String): String {
    val trailingSlash = path.endsWith('/') || path.endsWith("/.") || path.endsWith("/..")
    val stack = mutableListOf<String>()
    for (segment in path.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
            else -> stack += segment
        }
    }
    val joined = "/" + stack.joinToString("/")
    return if (trailingSlash && joined != "/") "$joined/" else joined
}

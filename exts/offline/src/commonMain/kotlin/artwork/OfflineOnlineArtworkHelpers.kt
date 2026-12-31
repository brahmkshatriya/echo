package dev.brahmkshatriya.echo.offline.artwork

import dev.brahmkshatriya.echo.offline.audio.ExtractedArtwork
import dev.brahmkshatriya.echo.offline.audio.detectImageMimeTypeOrNull
import dev.brahmkshatriya.echo.offline.audio.fnv1a64Hex
import dev.brahmkshatriya.echo.offline.storage.OfflineCoverCache
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable

private val TRAILING_BRACKET_EDITION_REGEX = Regex("""(?:\s*[\(\[][^)\]]*[\)\]])+\s*$""")
private val TRAILING_DASH_EDITION_REGEX = Regex(
    """\s+[-–—]\s+(?:single|ep|deluxe.*|remaster.*|expanded.*|anniversary.*|bonus.*|explicit|clean)\s*$""",
    RegexOption.IGNORE_CASE,
)

internal suspend fun downloadAndCacheOnlineImage(
    client: HttpClient,
    imageUrl: String,
    coverPrefix: String,
    maxBytes: Int,
    coverCache: OfflineCoverCache,
    onReserveKey: suspend (String) -> Unit,
    onReleaseUnusedKey: suspend (String) -> Unit,
): String? = runCatchingNonCancellation {
    val bytes = client.prepareGet(imageUrl).execute { response ->
        if (!response.status.isSuccess()) return@execute null
        val declaredLen = response.contentLength()
        if (declaredLen != null && (declaredLen <= 0L || declaredLen > maxBytes.toLong())) {
            return@execute null
        }
        readBoundedHttpBytes(response.bodyAsChannel(), maxBytes)
    } ?: return@runCatchingNonCancellation null
    if (bytes.isEmpty()) return@runCatchingNonCancellation null
    val mime = detectImageMimeTypeOrNull(bytes) ?: return@runCatchingNonCancellation null
    val hash = "$coverPrefix${fnv1a64Hex(bytes)}"
    val ext = when (mime.lowercase()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        else -> "jpg"
    }
    val expectedKey = "$hash.$ext"
    onReserveKey(expectedKey)
    val storedKey = coverCache.putIfAbsent(ExtractedArtwork(bytes = bytes, mimeType = mime, contentHash = hash))
    if (storedKey == null) {
        onReleaseUnusedKey(expectedKey)
    }
    storedKey
}.getOrNull()

internal suspend fun readBoundedHttpBytes(
    channel: ByteReadChannel,
    maxBytes: Int,
): ByteArray? {
    val chunks = mutableListOf<ByteArray>()
    val scratch = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val n = channel.readAvailable(scratch, 0, scratch.size)
        if (n < 0) break
        if (n == 0) continue
        if (total + n > maxBytes) return null
        chunks += scratch.copyOf(n)
        total += n
    }
    if (total == 0) return null
    val out = ByteArray(total)
    var offset = 0
    for (chunk in chunks) {
        chunk.copyInto(out, offset)
        offset += chunk.size
    }
    return out
}

internal fun normalizeArtworkMatchKey(raw: String): String {
    val sb = StringBuilder(raw.length)
    var lastWasSpace = true
    for (ch in raw.lowercase().replace("&", " and ")) {
        if (ch.isLetterOrDigit()) {
            sb.append(ch)
            lastWasSpace = false
        } else if (!lastWasSpace && isArtworkMatchSeparator(ch)) {
            sb.append(' ')
            lastWasSpace = true
        }
    }
    return sb.toString().trim()
}

internal fun stripArtworkEditionSuffixes(raw: String): String {
    val trimmed = raw.trim()
    val withoutDash = TRAILING_DASH_EDITION_REGEX.replace(trimmed, "").trim()
    val withoutBrackets = TRAILING_BRACKET_EDITION_REGEX.replace(withoutDash, "").trim()
    return withoutBrackets.ifEmpty { withoutDash.ifEmpty { trimmed } }
}

internal fun containsNormalizedPhrase(haystack: String, needle: String): Boolean {
    if (needle.isEmpty() || haystack.isEmpty()) return false
    return haystack == needle || " $haystack ".contains(" $needle ")
}

private fun isArtworkMatchSeparator(ch: Char): Boolean =
    ch.isWhitespace() || ch == '-' || ch == '_' || ch == '.' || ch == '/' || ch == ',' || ch == ':'

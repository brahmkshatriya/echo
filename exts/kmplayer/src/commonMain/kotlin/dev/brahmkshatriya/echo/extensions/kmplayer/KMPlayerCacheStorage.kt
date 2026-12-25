package dev.brahmkshatriya.echo.extensions.kmplayer

internal const val ECHO_KMPLAYER_CACHE_NAME = "echo-media"

internal data class KmCacheClearResult(
    val deletedFiles: Int,
    val freedBytes: Long,
    val supported: Boolean = true,
)

internal expect suspend fun clearKmPlayerMediaCache(cacheName: String): KmCacheClearResult

internal fun formatCacheBytes(bytes: Long): String {
    val safeBytes = bytes.coerceAtLeast(0L)
    val kb = 1024L
    val mb = kb * 1024L
    val gb = mb * 1024L
    return when {
        safeBytes < kb -> "$safeBytes B"
        safeBytes < mb -> "${(safeBytes / kb).coerceAtLeast(1L)} KB"
        safeBytes < gb -> {
            val whole = safeBytes / mb
            val tenths = ((safeBytes % mb) * 10L) / mb
            "$whole.$tenths MB"
        }
        else -> {
            val whole = safeBytes / gb
            val tenths = ((safeBytes % gb) * 10L) / gb
            "$whole.$tenths GB"
        }
    }
}

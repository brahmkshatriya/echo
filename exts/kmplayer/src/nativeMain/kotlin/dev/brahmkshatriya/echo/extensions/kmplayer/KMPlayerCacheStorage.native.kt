package dev.brahmkshatriya.echo.extensions.kmplayer

import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

internal expect fun kmPlayerDefaultCacheDirectory(cacheName: String): String?

internal actual suspend fun clearKmPlayerMediaCache(cacheName: String): KmCacheClearResult =
    withContext(Dispatchers.IO) {
        val dirPath = kmPlayerDefaultCacheDirectory(cacheName)
            ?: return@withContext KmCacheClearResult(0, 0L, supported = false)
        val dir = Path(dirPath)
        val dirMeta = runCatchingNonCancellation { SystemFileSystem.metadataOrNull(dir) }.getOrNull()
        if (dirMeta?.isDirectory != true) return@withContext KmCacheClearResult(0, 0L)
        val entries = runCatchingNonCancellation { SystemFileSystem.list(dir) }.getOrElse { emptyList() }
        var deletedFiles = 0
        var freedBytes = 0L
        for (entry in entries) {
            val meta = runCatchingNonCancellation { SystemFileSystem.metadataOrNull(entry) }.getOrNull() ?: continue
            if (!meta.isRegularFile) continue
            val size = meta.size.coerceAtLeast(0L)
            val deleted = runCatchingNonCancellation {
                SystemFileSystem.delete(entry, mustExist = false)
                !SystemFileSystem.exists(entry)
            }.getOrDefault(false)
            if (deleted) {
                val name = entry.name
                if (!name.endsWith(".used") && !name.endsWith(".part")) {
                    deletedFiles += 1
                }
                freedBytes += size
            }
        }
        KmCacheClearResult(deletedFiles = deletedFiles, freedBytes = freedBytes)
    }

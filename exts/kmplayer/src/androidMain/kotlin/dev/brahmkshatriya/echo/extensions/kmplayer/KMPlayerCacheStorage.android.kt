package dev.brahmkshatriya.echo.extensions.kmplayer

import dev.brahmkshatriya.echo.app.extensions.EchoAndroidExtensions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal actual suspend fun clearKmPlayerMediaCache(cacheName: String): KmCacheClearResult =
    withContext(Dispatchers.IO) {
        val context = EchoAndroidExtensions.contextOrNull()
            ?: return@withContext KmCacheClearResult(0, 0L, supported = false)
        val dir = File(File(context.cacheDir, "kmplayer"), cacheName)
        if (!dir.isDirectory) return@withContext KmCacheClearResult(0, 0L)
        val files = dir.listFiles().orEmpty()
        var deletedFiles = 0
        var freedBytes = 0L
        for (file in files) {
            if (!file.isFile) continue
            val size = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                val name = file.name
                if (!name.endsWith(".used") && !name.endsWith(".part")) {
                    deletedFiles += 1
                }
                freedBytes += size
            }
        }
        KmCacheClearResult(deletedFiles = deletedFiles, freedBytes = freedBytes)
    }

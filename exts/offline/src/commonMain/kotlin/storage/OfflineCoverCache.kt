package dev.brahmkshatriya.echo.offline.storage

import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.offline.audio.ExtractedArtwork
import dev.brahmkshatriya.echo.offline.source.pathToFileUri
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Hash-deduplicated artwork cache backed by [KmpStorage].
 *
 * On native/Android/JVM/iOS targets, cached covers resolve to direct `file://` URIs inside
 * `KmpStorage.dirs.cacheDir` so Echo's image loader, palette extractor, and media notifications
 * load them zero-copy without storing image blobs in SQLite.
 * On Web (where `cacheDir` is an OPFS prefix rather than a filesystem path), cached artwork
 * is loaded as [ImageSource.Bytes] with a small in-memory LRU cache.
 */
class OfflineCoverCache(
    private val storage: KmpStorage,
    private val useFileUri: Boolean = !isVirtualCacheDir(storage.dirs.cacheDir),
) {
    private val files = storage.scopedFiles(CACHE_SCOPE)
    private val writeLock = Mutex()
    private val knownKeys = hashSetOf<String>()
    private val webMemoryCache = LinkedHashMap<String, ImageSource.Bytes>()
    private val webCacheLock = Mutex()

    suspend fun putIfAbsent(artwork: ExtractedArtwork): String {
        val ext = extensionForMime(artwork.mimeType)
        val key = "${artwork.contentHash}.$ext"
        writeLock.withLock {
            if (key in knownKeys && files.exists(KmpStorageArea.Cache, key)) return key
            if (!files.exists(KmpStorageArea.Cache, key)) {
                files.writeBytes(KmpStorageArea.Cache, key, artwork.bytes)
            }
            knownKeys += key
        }
        return key
    }

    suspend fun exists(coverKey: String?): Boolean {
        val key = coverKey?.takeIf { it.isNotBlank() } ?: return false
        val known = writeLock.withLock { key in knownKeys }
        if (known) return true
        val present = files.exists(KmpStorageArea.Cache, key)
        if (present) {
            writeLock.withLock { knownKeys += key }
        }
        return present
    }

    /**
     * Lists all currently cached cover keys in a single directory listing and refreshes
     * the in-memory [knownKeys] cache so incremental scans avoid per-track `exists()` syscalls.
     */
    suspend fun listExistingKeys(): Set<String> = writeLock.withLock {
        val onDisk = runCatchingNonCancellation {
            files.list(KmpStorageArea.Cache).toHashSet()
        }.getOrDefault(hashSetOf())
        knownKeys.clear()
        knownKeys.addAll(onDisk)
        onDisk
    }

    /** Deletes cached cover files whose keys are no longer referenced by [activeKeys]. */
    suspend fun pruneOrphans(activeKeys: Set<String>) {
        val removed = writeLock.withLock {
            val onDisk = runCatchingNonCancellation {
                files.list(KmpStorageArea.Cache)
            }.getOrDefault(emptyList())
            val deleted = mutableListOf<String>()
            for (key in onDisk) {
                if (key !in activeKeys) {
                    runCatchingNonCancellation { files.delete(KmpStorageArea.Cache, key) }
                    knownKeys.remove(key)
                    deleted += key
                }
            }
            deleted
        }
        if (removed.isNotEmpty()) {
            webCacheLock.withLock {
                for (key in removed) {
                    webMemoryCache.remove(key)
                }
            }
        }
    }

    /** Deletes all cached files whose key starts with [prefix] (e.g. `"artist_"`). */
    suspend fun deleteKeysWithPrefix(prefix: String) {
        val removed = writeLock.withLock {
            val onDisk = runCatchingNonCancellation {
                files.list(KmpStorageArea.Cache)
            }.getOrDefault(emptyList())
            val deleted = mutableListOf<String>()
            for (key in onDisk) {
                if (key.startsWith(prefix)) {
                    runCatchingNonCancellation { files.delete(KmpStorageArea.Cache, key) }
                    knownKeys.remove(key)
                    deleted += key
                }
            }
            deleted
        }
        if (removed.isNotEmpty()) {
            webCacheLock.withLock {
                for (key in removed) {
                    webMemoryCache.remove(key)
                }
            }
        }
    }

    suspend fun resolveImageSource(coverKey: String?): ImageSource? {
        val key = coverKey?.takeIf { it.isNotBlank() } ?: return null
        if (useFileUri) {
            val baseDir = storage.dirs.cacheDir.trimEnd('/', '\\')
            val fullPath = "$baseDir/files/$CACHE_SCOPE/$key".replace('\\', '/')
            return ImageSource.Uri(pathToFileUri(fullPath))
        }
        return webCacheLock.withLock {
            webMemoryCache.remove(key)?.also { webMemoryCache[key] = it }
        } ?: run {
            val bytes = files.readBytes(KmpStorageArea.Cache, key) ?: return null
            val source = ImageSource.Bytes(bytes, mimeType = mimeForExtension(key))
            webCacheLock.withLock {
                webMemoryCache[key] = source
                while (webMemoryCache.size > MAX_WEB_MEMORY_COVERS) {
                    val oldest = webMemoryCache.keys.firstOrNull() ?: break
                    webMemoryCache.remove(oldest)
                }
            }
            source
        }
    }

    suspend fun clear() {
        writeLock.withLock {
            knownKeys.clear()
            files.clear(KmpStorageArea.Cache)
        }
        webCacheLock.withLock {
            webMemoryCache.clear()
        }
    }

    private fun extensionForMime(mime: String): String = when (mime.lowercase()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        else -> "jpg"
    }

    private fun mimeForExtension(key: String): String = when (key.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }

    private companion object {
        const val CACHE_SCOPE: String = "offline_covers"
        const val MAX_WEB_MEMORY_COVERS: Int = 64

        fun isVirtualCacheDir(dir: String): Boolean =
            dir.isBlank() || (!dir.startsWith("/") && !(dir.length >= 2 && dir[1] == ':'))
    }
}

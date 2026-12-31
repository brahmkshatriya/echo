package dev.brahmkshatriya.echo.offline.storage

import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.offline.audio.ExtractedArtwork
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Hash-deduplicated artwork cache backed by Echo's [EchoStorage] (`StorageArea.Cache`) and
 * [EchoFiles] so cached covers resolve to zero-copy `file://` URIs on Desktop/Android/iOS and
 * in-memory bytes on Web without passing file-extracted cover payloads through Wasm memory.
 */
class OfflineCoverCache(
    private val files: EchoFiles,
    storage: EchoStorage,
) {
    /**
     * Snapshot of cover resolutions validated against the current on-disk cache directory listing
     * for one page or section render.
     */
    class PreparedCovers internal constructor(
        internal val resolved: Map<String, ImageSource>,
        internal val checkedMissing: Set<String>,
    )

    private val cache = storage.cache
    private val writeLock = Mutex()
    private val resolvedUriCache = LinkedHashMap<String, ImageSource.Uri>()
    private val resolvedBytesCache = LinkedHashMap<String, ImageSource.Bytes>()
    private var resolvedCacheBytes: Long = 0L

    suspend fun extractFromFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
        mimeTypeHint: String? = null,
    ): String? {
        if (offset < 0L || length < 16) return null
        val key = runCatchingNonCancellation {
            files.extractToCache(
                rootId = rootId,
                relativePath = relativePath,
                playUri = playUri,
                offset = offset,
                length = length,
                cacheSubdir = COVERS_DIR,
                mimeTypeHint = mimeTypeHint,
            )
        }.getOrNull()?.takeIf(String::isNotBlank) ?: return null
        writeLock.withLock { removeFromResolvedLocked(key) }
        return key
    }

    suspend fun putIfAbsent(artwork: ExtractedArtwork): String? {
        val ext = extensionForMime(artwork.mimeType)
        val key = "${artwork.contentHash}.$ext"
        val alreadyCachedBytes = writeLock.withLock { key in resolvedBytesCache }
        if (alreadyCachedBytes) return key
        val alreadyOnDisk = resolveFromHostOrStorage(key)
        if (alreadyOnDisk != null) {
            writeLock.withLock { putInResolvedLocked(key, alreadyOnDisk) }
            return key
        }
        return writeLock.withLock {
            val written = runCatchingNonCancellation {
                cache.writeBytes("$COVERS_DIR/$key", artwork.bytes)
            }.isSuccess
            if (!written) return@withLock null
            removeFromResolvedLocked(key)
            key
        }
    }

    suspend fun exists(coverKey: String?): Boolean {
        val key = coverKey?.takeIf(String::isNotBlank) ?: return false
        return resolveImageSource(key) != null
    }

    suspend fun listExistingKeys(): Set<String> = writeLock.withLock {
        val onDisk = runCatchingNonCancellation {
            cache.list(COVERS_DIR)
        }.getOrDefault(emptyList()).toHashSet()
        pruneMissingFromResolvedLocked(onDisk)
        onDisk
    }

    /**
     * Verifies cached cover entries against the on-disk cache directory in a single listing call
     * and resolves any remaining on-disk keys in bounded parallel batches.
     */
    suspend fun prepareBatch(keys: Collection<String>): PreparedCovers {
        val uniqueKeys = linkedSetOf<String>()
        for (raw in keys) {
            if (raw.isNotBlank()) uniqueKeys += raw
        }
        if (uniqueKeys.isEmpty()) {
            return PreparedCovers(emptyMap(), emptySet())
        }

        val onDisk = listExistingKeys()
        val resolved = LinkedHashMap<String, ImageSource>(uniqueKeys.size)
        val checkedMissing = hashSetOf<String>()
        val toResolve = mutableListOf<String>()

        writeLock.withLock {
            for (key in uniqueKeys) {
                if (key !in onDisk) {
                    checkedMissing += key
                    continue
                }
                val cached = getFromResolvedLocked(key)
                if (cached != null) {
                    resolved[key] = cached
                } else {
                    toResolve += key
                }
            }
        }

        if (toResolve.isNotEmpty()) {
            val fetched = resolveKeysInParallel(toResolve)
            writeLock.withLock {
                for ([key, source] in fetched) {
                    if (source != null) {
                        putInResolvedLocked(key, source)
                        resolved[key] = source
                    } else {
                        removeFromResolvedLocked(key)
                        checkedMissing += key
                    }
                }
            }
        }

        return PreparedCovers(resolved = resolved, checkedMissing = checkedMissing)
    }

    suspend fun pruneOrphans(activeKeys: Set<String>) {
        writeLock.withLock {
            val existing = runCatchingNonCancellation {
                cache.list(COVERS_DIR)
            }.getOrDefault(emptyList())
            for (key in existing) {
                if (key !in activeKeys) {
                    runCatchingNonCancellation {
                        cache.delete("$COVERS_DIR/$key")
                    }
                }
            }
            pruneMissingFromResolvedLocked(activeKeys)
        }
    }

    suspend fun deleteKeysWithPrefix(prefix: String) {
        writeLock.withLock {
            val existing = runCatchingNonCancellation {
                cache.list(COVERS_DIR)
            }.getOrDefault(emptyList())
            for (key in existing) {
                if (key.startsWith(prefix)) {
                    runCatchingNonCancellation {
                        cache.delete("$COVERS_DIR/$key")
                    }
                }
            }
            val toRemove = buildList {
                for (k in resolvedUriCache.keys) {
                    if (k.startsWith(prefix)) add(k)
                }
                for (k in resolvedBytesCache.keys) {
                    if (k.startsWith(prefix)) add(k)
                }
            }
            for (k in toRemove) removeFromResolvedLocked(k)
        }
    }

    suspend fun resolveImageSource(
        coverKey: String?,
        prepared: PreparedCovers? = null,
    ): ImageSource? {
        val key = coverKey?.takeIf(String::isNotBlank) ?: return null
        if (prepared != null) {
            prepared.resolved[key]?.let { return it }
            if (key in prepared.checkedMissing) return null
        }
        writeLock.withLock {
            resolvedBytesCache.remove(key)?.let { cached ->
                resolvedBytesCache[key] = cached
                return cached
            }
        }
        val source = resolveFromHostOrStorage(key)
        if (source == null) {
            writeLock.withLock { removeFromResolvedLocked(key) }
            return null
        }
        writeLock.withLock { putInResolvedLocked(key, source) }
        return source
    }

    suspend fun clear() {
        writeLock.withLock {
            val existing = runCatchingNonCancellation {
                cache.list(COVERS_DIR)
            }.getOrDefault(emptyList())
            for (key in existing) {
                runCatchingNonCancellation {
                    cache.delete("$COVERS_DIR/$key")
                }
            }
            resolvedUriCache.clear()
            resolvedBytesCache.clear()
            resolvedCacheBytes = 0L
        }
    }

    private suspend fun resolveKeysInParallel(keys: List<String>): List<Pair<String, ImageSource?>> {
        if (keys.size == 1) {
            val key = keys[0]
            return listOf(key to resolveFromHostOrStorage(key))
        }
        val results = ArrayList<Pair<String, ImageSource?>>(keys.size)
        for (chunk in keys.chunked(BATCH_RESOLVE_CONCURRENCY)) {
            val batch = coroutineScope {
                chunk.map { key ->
                    async { key to resolveFromHostOrStorage(key) }
                }.awaitAll()
            }
            results.addAll(batch)
        }
        return results
    }

    private suspend fun resolveFromHostOrStorage(key: String): ImageSource? {
        val hostResult = runCatchingNonCancellation {
            files.resolveCachedImage(COVERS_DIR, key)
        }
        if (hostResult.isSuccess) return hostResult.getOrNull()
        val bytes = runCatchingNonCancellation {
            cache.readBytes("$COVERS_DIR/$key")
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        return ImageSource.Bytes(
            data = bytes,
            mimeType = mimeForExtension(key),
        )
    }

    private fun getFromResolvedLocked(key: String): ImageSource? {
        resolvedUriCache.remove(key)?.let { cached ->
            resolvedUriCache[key] = cached
            return cached
        }
        resolvedBytesCache.remove(key)?.let { cached ->
            resolvedBytesCache[key] = cached
            return cached
        }
        return null
    }

    private fun putInResolvedLocked(key: String, source: ImageSource) {
        when (source) {
            is ImageSource.Uri -> putUriInResolvedLocked(key, source)
            is ImageSource.Bytes -> putBytesInResolvedLocked(key, source)
            else -> Unit
        }
    }

    private fun putUriInResolvedLocked(key: String, source: ImageSource.Uri) {
        removeFromResolvedLocked(key)
        resolvedUriCache[key] = source
        while (resolvedUriCache.size > MAX_RESOLVED_URI_CACHE) {
            val oldest = resolvedUriCache.keys.firstOrNull() ?: break
            resolvedUriCache.remove(oldest)
        }
    }

    private fun putBytesInResolvedLocked(key: String, source: ImageSource.Bytes) {
        val byteCost = source.data.size.toLong()
        if (byteCost > MAX_SINGLE_CACHED_BYTES) return
        removeFromResolvedLocked(key)
        resolvedBytesCache[key] = source
        resolvedCacheBytes += byteCost
        while (resolvedBytesCache.size > MAX_RESOLVED_CACHE || resolvedCacheBytes > MAX_RESOLVED_CACHE_BYTES) {
            val oldest = resolvedBytesCache.keys.firstOrNull() ?: break
            removeFromResolvedLocked(oldest)
        }
    }

    private fun pruneMissingFromResolvedLocked(existingKeys: Set<String>) {
        val staleUris = resolvedUriCache.keys.filter { it !in existingKeys }
        for (k in staleUris) resolvedUriCache.remove(k)
        val staleBytes = resolvedBytesCache.keys.filter { it !in existingKeys }
        for (k in staleBytes) removeFromResolvedLocked(k)
    }

    private fun removeFromResolvedLocked(key: String) {
        resolvedUriCache.remove(key)
        val removed = resolvedBytesCache.remove(key) ?: return
        resolvedCacheBytes = (resolvedCacheBytes - removed.data.size.toLong()).coerceAtLeast(0L)
    }

    private fun extensionForMime(mime: String): String = when (mime.lowercase()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/bmp" -> "bmp"
        else -> "jpg"
    }

    private fun mimeForExtension(key: String): String = when (key.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }

    private companion object {
        const val COVERS_DIR = "covers"
        const val BATCH_RESOLVE_CONCURRENCY = 16
        const val MAX_RESOLVED_URI_CACHE = 4_096
        const val MAX_RESOLVED_CACHE = 128
        const val MAX_RESOLVED_CACHE_BYTES = 4L * 1024L * 1024L
        const val MAX_SINGLE_CACHED_BYTES = 2L * 1024L * 1024L
    }
}

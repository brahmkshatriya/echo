package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.storage.PersistedTrackBackgroundChoice
import dev.brahmkshatriya.echo.app.storage.PersistedTrackBackgroundPreference
import dev.brahmkshatriya.echo.models.BackgroundMedia
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.PlayerBackground
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Candidate track-specific canvas streamable exposed via `Streamable.Kind.BackgroundVideo`.
 */
data class TrackCanvasBackgroundCandidate(
    val extensionId: String,
    val extensionName: String,
    val trackId: String,
    val streamable: Streamable,
    val title: String,
    val preview: ImageSource? = null,
    val resolvedMedia: BackgroundMedia.Video? = null,
    val showAbstractShapes: Boolean = false,
    val showKineticLyrics: Boolean = true,
)

/**
 * Candidate custom background supplied by an extension implementing [Capability.Background].
 */
data class ExtensionBackgroundCandidate(
    val providerExtensionId: String,
    val providerPackageId: String,
    val providerExtensionName: String,
    val scope: BackgroundScope,
    val background: PlayerBackground,
) {
    val isTrackSpecific: Boolean
        get() = scope == BackgroundScope.OwnExtension
}

/**
 * Resolved snapshot of all track-specific canvases and extension-supplied backgrounds for a track,
 * plus any persisted per-track selection and overlay visibility overrides.
 */
data class TrackBackgroundsQueryResult(
    val trackCanvases: List<TrackCanvasBackgroundCandidate> = emptyList(),
    val extensionBackgrounds: List<ExtensionBackgroundCandidate> = emptyList(),
    val savedPreference: PersistedTrackBackgroundPreference? = null,
    val errors: List<Pair<String, Throwable>> = emptyList(),
)

/**
 * Discovers, resolves, caches, and persists custom player backgrounds (track canvases and
 * [Capability.Background] providers) for playing tracks.
 */
class ExtensionBackgroundCoordinator(
    private val extensions: ExtensionComponent,
) {
    private data class TrackKey(val extensionId: String, val trackId: String)
    private data class CanvasKey(val extensionId: String, val trackId: String, val streamableId: String)
    private data class ExtBgKey(val providerExtensionId: String, val backgroundId: String)
    private data class ProviderTrackKey(
        val providerExtensionId: String,
        val trackExtensionId: String,
        val trackId: String,
    )

    private val cacheLock = Mutex()
    private val resolvedCanvasCache = linkedMapOf<CanvasKey, StreamMedia.BackgroundVideo>()
    private val resolvedExtensionBackgroundCache = linkedMapOf<ExtBgKey, PlayerBackground>()
    private val knownTrackCanvasesCache = linkedMapOf<TrackKey, List<TrackCanvasBackgroundCandidate>>()
    private val knownProviderBackgroundsCache = linkedMapOf<ProviderTrackKey, List<ExtensionBackgroundCandidate>>()

    suspend fun clearExtensionCache(extensionId: String) {
        cacheLock.withLock {
            resolvedCanvasCache.keys.removeAll { it.extensionId == extensionId }
            resolvedExtensionBackgroundCache.keys.removeAll { it.providerExtensionId == extensionId }
            knownTrackCanvasesCache.keys.removeAll { it.extensionId == extensionId }
            knownProviderBackgroundsCache.keys.removeAll {
                it.providerExtensionId == extensionId || it.trackExtensionId == extensionId
            }
        }
    }

    suspend fun loadBackgroundsForTrack(
        track: Track,
        trackExtensionId: String,
    ): TrackBackgroundsQueryResult = withContext(extensions.dispatcher) {
        val trackExtName = (extensions.getExtensionSnapshot(trackExtensionId) ?: extensions.get(trackExtensionId))
            ?.name
            ?: trackExtensionId
        val canvases = resolveTrackCanvasCandidates(track, trackExtensionId, trackExtName)

        val enabledBackgroundExts = extensions.extensions.filter { ext ->
            ext.enabled && Capability.Background in ext.capabilities
        }
        val activeProviders = enabledBackgroundExts.filter { ext ->
            val handle = ext.handle ?: return@filter false
            val scope = handle.backgroundScope ?: BackgroundScope.OwnExtension
            scope == BackgroundScope.AllExtensions ||
                (scope == BackgroundScope.OwnExtension && ext.id == trackExtensionId)
        }
        val reloadingProviders = enabledBackgroundExts.filter { it.handle == null }

        val providerOutcomes = coroutineScope {
            activeProviders.map { ext ->
                async {
                    queryProvider(ext, track, trackExtensionId)
                }
            }.awaitAll()
        }

        val extensionCandidates = mutableListOf<ExtensionBackgroundCandidate>()
        val errors = mutableListOf<Pair<String, Throwable>>()
        for ([items, err] in providerOutcomes) {
            extensionCandidates += items
            if (err != null) errors += err
        }
        if (reloadingProviders.isNotEmpty()) {
            cacheLock.withLock {
                for (ext in reloadingProviders) {
                    val key = ProviderTrackKey(ext.id, trackExtensionId, track.id)
                    knownProviderBackgroundsCache[key]?.let { extensionCandidates += it }
                }
            }
        }

        val savedPreference = runCatchingNonCancellation {
            extensions.database.trackPreferences.readBackground(trackExtensionId, track.id)
        }.getOrNull()

        TrackBackgroundsQueryResult(
            trackCanvases = canvases,
            extensionBackgrounds = extensionCandidates,
            savedPreference = savedPreference,
            errors = errors,
        )
    }

    private suspend fun resolveTrackCanvasCandidates(
        track: Track,
        trackExtensionId: String,
        trackExtName: String,
    ): List<TrackCanvasBackgroundCandidate> {
        val trackKey = TrackKey(trackExtensionId, track.id)
        val rawCanvases = track.streamables.filter { it.kind == Streamable.Kind.BackgroundVideo }
        if (rawCanvases.isNotEmpty()) {
            val fresh = rawCanvases.mapIndexed { index, streamable ->
                val cacheKey = CanvasKey(trackExtensionId, track.id, streamable.id)
                val cached = cacheLock.withLock { resolvedCanvasCache[cacheKey] }
                TrackCanvasBackgroundCandidate(
                    extensionId = trackExtensionId,
                    extensionName = trackExtName,
                    trackId = track.id,
                    streamable = streamable,
                    title = streamable.label?.takeIf { it.isNotBlank() }
                        ?: if (index == 0) "Canvas" else "Canvas ${index + 1}",
                    preview = track.cover,
                    resolvedMedia = cached?.let { BackgroundMedia.Video(it.url, it.headers) },
                    showAbstractShapes = cached?.showAbstractShapes ?: false,
                    showKineticLyrics = cached?.showKineticLyrics ?: true,
                )
            }
            cacheLock.withLock {
                putBoundedLru(knownTrackCanvasesCache, trackKey, fresh)
            }
            return fresh
        }
        val cachedCanvases = cacheLock.withLock { knownTrackCanvasesCache[trackKey] }.orEmpty()
        if (cachedCanvases.isEmpty()) return emptyList()
        return cachedCanvases.map { candidate ->
            val cacheKey = CanvasKey(trackExtensionId, track.id, candidate.streamable.id)
            val resolved = cacheLock.withLock { resolvedCanvasCache[cacheKey] }
            candidate.copy(
                extensionName = trackExtName,
                preview = track.cover ?: candidate.preview,
                resolvedMedia = resolved?.let { BackgroundMedia.Video(it.url, it.headers) } ?: candidate.resolvedMedia,
                showAbstractShapes = resolved?.showAbstractShapes ?: candidate.showAbstractShapes,
                showKineticLyrics = resolved?.showKineticLyrics ?: candidate.showKineticLyrics,
            )
        }
    }

    private suspend fun queryProvider(
        ext: ManagedExtension,
        track: Track,
        trackExtensionId: String,
    ): Pair<List<ExtensionBackgroundCandidate>, Pair<String, Throwable>?> {
        val handle = ext.handle ?: return emptyList<ExtensionBackgroundCandidate>() to null
        val scope = handle.backgroundScope ?: BackgroundScope.OwnExtension
        val cacheKey = ProviderTrackKey(ext.id, trackExtensionId, track.id)
        return try {
            val raw = handle.backgroundsForTrack(track, trackExtensionId)
            val mapped = raw.map { bg ->
                val resolved = if (bg.media != null) {
                    bg
                } else {
                    cacheLock.withLock { resolvedExtensionBackgroundCache[ExtBgKey(ext.id, bg.id)] } ?: bg
                }
                ExtensionBackgroundCandidate(
                    providerExtensionId = ext.id,
                    providerPackageId = ext.packageId,
                    providerExtensionName = ext.name,
                    scope = scope,
                    background = resolved,
                )
            }
            cacheLock.withLock {
                putBoundedLru(knownProviderBackgroundsCache, cacheKey, mapped)
            }
            mapped to null
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val cached = cacheLock.withLock { knownProviderBackgroundsCache[cacheKey] }.orEmpty()
            cached to (ext.name to t)
        }
    }

    suspend fun resolveTrackCanvas(
        track: Track,
        extensionId: String,
        streamable: Streamable,
    ): StreamMedia.BackgroundVideo? = withContext(extensions.dispatcher) {
        val key = CanvasKey(extensionId, track.id, streamable.id)
        cacheLock.withLock { resolvedCanvasCache[key] }?.let { return@withContext it }
        val handle = (extensions.getExtensionSnapshot(extensionId) ?: extensions.get(extensionId))
            ?.handle ?: return@withContext null
        val resolved = runCatchingNonCancellation {
            handle.resolveStream(track, streamable) as? StreamMedia.BackgroundVideo
        }.getOrNull() ?: return@withContext null
        cacheLock.withLock {
            putBoundedLru(resolvedCanvasCache, key, resolved)
        }
        resolved
    }

    suspend fun resolveExtensionBackground(
        providerExtensionId: String,
        background: PlayerBackground,
    ): PlayerBackground? = withContext(extensions.dispatcher) {
        if (background.media != null) return@withContext background
        val key = ExtBgKey(providerExtensionId, background.id)
        cacheLock.withLock { resolvedExtensionBackgroundCache[key] }?.let { return@withContext it }
        val handle = (extensions.getExtensionSnapshot(providerExtensionId) ?: extensions.get(providerExtensionId))
            ?.handle ?: return@withContext null
        val loaded = runCatchingNonCancellation {
            handle.loadBackground(background)
        }.getOrNull() ?: return@withContext null
        if (loaded.media != null) {
            cacheLock.withLock {
                putBoundedLru(resolvedExtensionBackgroundCache, key, loaded)
            }
        }
        loaded
    }

    suspend fun saveBackgroundPreference(
        trackExtensionId: String,
        trackId: String,
        preference: PersistedTrackBackgroundPreference,
    ) {
        runCatchingNonCancellation {
            extensions.database.trackPreferences.saveBackground(trackExtensionId, trackId, preference)
        }
    }

    suspend fun saveBackdropChoice(
        trackExtensionId: String,
        trackId: String,
        backdropChoice: PersistedTrackBackgroundChoice,
    ) {
        val current = runCatchingNonCancellation {
            extensions.database.trackPreferences.readBackground(trackExtensionId, trackId)
        }.getOrNull() ?: PersistedTrackBackgroundPreference()
        saveBackgroundPreference(
            trackExtensionId = trackExtensionId,
            trackId = trackId,
            preference = current.copy(
                choice = null,
                backdropChoice = backdropChoice,
            ),
        )
    }

    suspend fun saveCanvasChoice(
        trackExtensionId: String,
        trackId: String,
        canvasChoice: PersistedTrackBackgroundChoice?,
        canvasDisabled: Boolean,
        resetOverlayOverrides: Boolean = true,
    ) {
        val current = runCatchingNonCancellation {
            extensions.database.trackPreferences.readBackground(trackExtensionId, trackId)
        }.getOrNull() ?: PersistedTrackBackgroundPreference()
        val updated = current.copy(
            choice = null,
            canvasChoice = canvasChoice,
            canvasDisabled = canvasDisabled,
            showAbstractShapes = if (resetOverlayOverrides) null else current.showAbstractShapes,
            showKineticLyrics = if (resetOverlayOverrides) null else current.showKineticLyrics,
        )
        saveBackgroundPreference(trackExtensionId, trackId, updated)
    }

    suspend fun saveOverlayOverrides(
        trackExtensionId: String,
        trackId: String,
        showAbstractShapes: Boolean?,
        showKineticLyrics: Boolean?,
    ) {
        val current = runCatchingNonCancellation {
            extensions.database.trackPreferences.readBackground(trackExtensionId, trackId)
        }.getOrNull() ?: PersistedTrackBackgroundPreference()
        saveBackgroundPreference(
            trackExtensionId = trackExtensionId,
            trackId = trackId,
            preference = current.copy(
                showAbstractShapes = showAbstractShapes,
                showKineticLyrics = showKineticLyrics,
            ),
        )
    }

    private fun <K, V> putBoundedLru(cache: LinkedHashMap<K, V>, key: K, value: V) {
        cache.remove(key)
        cache[key] = value
        while (cache.size > MAX_RESOLVED_CACHE_ENTRIES) {
            val oldest = cache.keys.firstOrNull() ?: break
            cache.remove(oldest)
        }
    }

    private companion object {
        const val MAX_RESOLVED_CACHE_ENTRIES: Int = 64
    }
}

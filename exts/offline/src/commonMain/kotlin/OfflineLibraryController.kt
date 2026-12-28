package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.PartialDate
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.offline.artwork.OfflineArtistImageService
import dev.brahmkshatriya.echo.offline.audio.AudioMetadataParser
import dev.brahmkshatriya.echo.offline.audio.LrcParser
import dev.brahmkshatriya.echo.offline.scanner.OfflineLibraryScanner
import dev.brahmkshatriya.echo.offline.scanner.OfflineMetadataNormalizer
import dev.brahmkshatriya.echo.offline.source.LocalMusicSource
import dev.brahmkshatriya.echo.offline.source.MAX_SCAN_DIRECTORY_DEPTH
import dev.brahmkshatriya.echo.offline.storage.OfflineCoverCache
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorage
import io.ktor.client.HttpClient
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/**
 * High-level controller owning Echo's offline library database, cover cache, settings,
 * incremental scanner, and Echo model mapping. Shared between the built-in OfflineExtension
 * handlers and its native Compose folder/settings UI.
 */
class OfflineLibraryController(
    storage: KmpStorage,
    val source: LocalMusicSource,
    private val onLibraryChanged: suspend () -> Unit = {},
    onArtistImagesUpdated: suspend () -> Unit = onLibraryChanged,
    private val watchDebounceMs: Long = DEFAULT_WATCH_DEBOUNCE_MS,
    httpClient: HttpClient? = null,
    isOnline: () -> Boolean = { true },
) {
    val database: OfflineDatabase = OfflineDatabase(storage)
    val coverCache: OfflineCoverCache = OfflineCoverCache(storage)
    val scanner: OfflineLibraryScanner = OfflineLibraryScanner(database, coverCache, source)

    private val settingsKv = storage.keyValue(SETTINGS_NAMESPACE)
    private val settingsJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val workJob = SupervisorJob()
    private val workScope = CoroutineScope(workJob + Dispatchers.Default)
    private val settingsLock = Mutex()
    private val watcherLock = Mutex()
    private val watcherSyncLock = Mutex()
    private var isActive = false
    private var watcherGeneration = 0L
    private var activationJob: Job? = null
    private val settingsRescanLock = Mutex()
    private var settingsRescanJob: Job? = null
    private var pendingSettingsRescan = false
    private var pendingSettingsForceReparse = false
    private var watcherJob: Job? = null
    private var watchedRootIds: List<String> = emptyList()

    private val _settings = MutableStateFlow(OfflineSettings())
    val settings: StateFlow<OfflineSettings> = _settings.asStateFlow()

    val artistImageService: OfflineArtistImageService = OfflineArtistImageService(
        database = database,
        coverCache = coverCache,
        httpClient = httpClient,
        isOnline = isOnline,
        isEnabled = { _settings.value.fetchArtistImages },
        onImagesUpdated = onArtistImagesUpdated,
    )

    private val _roots = MutableStateFlow<List<MusicRoot>>(emptyList())
    val roots: StateFlow<List<MusicRoot>> = _roots.asStateFlow()

    val scanState: StateFlow<OfflineScanState> = scanner.state

    private var settingsLoaded = false

    private suspend fun <T> runDetached(block: suspend () -> T): T =
        workScope.async { block() }.await()

    suspend fun loadState() {
        settingsLock.withLock {
            if (!settingsLoaded) {
                val raw = settingsKv.getString(KEY_SETTINGS_JSON)
                decodePersistedSettings(raw)?.let { _settings.value = it }
                settingsLoaded = true
            }
        }
        refreshRootsState()
    }

    private fun decodePersistedSettings(raw: String?): OfflineSettings? {
        if (raw.isNullOrBlank()) return null
        val loaded = runCatchingNonCancellation {
            settingsJson.decodeFromString(OfflineSettings.serializer(), raw)
        }.getOrNull() ?: return null
        return if (OfflineMetadataNormalizer.isLegacyDefaultDelimiters(loaded.artistDelimiters)) {
            loaded.copy(artistDelimiters = OfflineMetadataNormalizer.DEFAULT_ARTIST_DELIMITERS)
        } else {
            loaded
        }
    }

    suspend fun refreshRootsState(): List<MusicRoot> {
        val stored = database.listRoots()
        val checked = stored.map { root ->
            val accessible = runCatchingNonCancellation { source.hasReadAccess(root) }.getOrDefault(false)
            root.copy(needsPermission = !accessible)
        }
        _roots.value = checked
        return checked
    }

    suspend fun updateSettings(
        rescanAfter: Boolean = false,
        forceReparse: Boolean = false,
        transform: (OfflineSettings) -> OfflineSettings,
    ) = runDetached {
        val (prev, next) = settingsLock.withLock {
            if (!settingsLoaded) {
                val raw = settingsKv.getString(KEY_SETTINGS_JSON)
                decodePersistedSettings(raw)?.let { _settings.value = it }
                settingsLoaded = true
            }
            val current = _settings.value
            val updated = transform(current)
            if (updated == current) return@withLock current to current
            _settings.value = updated
            settingsKv.putString(
                KEY_SETTINGS_JSON,
                settingsJson.encodeToString(OfflineSettings.serializer(), updated),
            )
            current to updated
        }
        if (next == prev) return@runDetached
        if (rescanAfter) {
            scheduleSettingsRescan(forceReparse = forceReparse)
        } else {
            onLibraryChanged()
            if (!prev.fetchArtistImages && next.fetchArtistImages) {
                scheduleArtistImagePrefetch()
            }
        }
    }

    private suspend fun scheduleSettingsRescan(forceReparse: Boolean) {
        settingsRescanLock.withLock {
            pendingSettingsRescan = true
            pendingSettingsForceReparse = pendingSettingsForceReparse || forceReparse
            if (settingsRescanJob?.isActive == true) return@withLock
            settingsRescanJob = workScope.launch {
                runPendingSettingsRescans()
            }
        }
    }

    private suspend fun runPendingSettingsRescans() {
        while (true) {
            val force = settingsRescanLock.withLock {
                if (!pendingSettingsRescan) {
                    settingsRescanJob = null
                    return
                }
                val nextForce = pendingSettingsForceReparse
                pendingSettingsRescan = false
                pendingSettingsForceReparse = false
                nextForce
            }
            rescanInternal(forceReparse = force, notifyEvenIfUnchanged = true)
        }
    }

    suspend fun clearArtistImageCache() = runDetached {
        artistImageService.clearCache()
        onLibraryChanged()
        scheduleArtistImagePrefetch()
    }

    fun launchAddRoot(
        root: MusicRoot,
        onComplete: (Result<MusicRoot>) -> Unit = {},
    ) {
        workScope.launch {
            val result = runCatchingNonCancellation { addRootInternal(root) }
            onComplete(result)
        }
    }

    suspend fun addRoot(root: MusicRoot): MusicRoot = runDetached {
        addRootInternal(root)
    }

    private suspend fun addRootInternal(root: MusicRoot): MusicRoot {
        val now = offlineNowMs()
        val normalized = root.copy(addedAtMs = root.addedAtMs.takeIf { it > 0L } ?: now, needsPermission = false)
        database.upsertRoot(normalized)
        refreshRootsState()
        syncWatchers()
        onLibraryChanged()
        rescanInternal(forceReparse = false, notifyEvenIfUnchanged = true)
        return normalized
    }

    suspend fun removeRoot(rootId: String) = runDetached {
        scanner.withExclusiveLock {
            val existing = _roots.value.firstOrNull { it.id == rootId }
            if (existing != null) {
                runCatchingNonCancellation { source.releaseRoot(existing) }
            }
            database.deleteRoot(rootId)
            val remaining = database.loadAllTracks()
            val (albums, artists) = OfflineLibraryScanner.materializeAggregates(remaining)
            database.rebuildAggregatesOnly(albums, artists)
            val activeCoverKeys = hashSetOf<String>()
            for (track in remaining) {
                track.coverKey?.let { activeCoverKeys += it }
            }
            for (artistImg in database.loadAllArtistImages().values) {
                artistImg.coverKey?.let { activeCoverKeys += it }
            }
            coverCache.pruneOrphans(activeCoverKeys)
            refreshRootsState()
            syncWatchers()
            onLibraryChanged()
        }
    }

    suspend fun reconnectInaccessibleRoots(): Boolean {
        // Keep permission prompts on the caller's coroutine/gesture context (required by Web FSAA).
        var anyGranted = false
        for (root in _roots.value.filter { it.needsPermission }) {
            if (runCatchingNonCancellation { source.requestReadAccess(root) }.getOrDefault(false)) {
                anyGranted = true
            }
        }
        runDetached {
            refreshRootsState()
            syncWatchers()
            if (anyGranted) {
                rescanInternal(forceReparse = false, notifyEvenIfUnchanged = true)
            }
        }
        return anyGranted
    }

    /**
     * Activates or deactivates real-time folder watchers for the Offline extension.
     *
     * When [active] is `true`, starts OS folder watchers for all accessible music roots and runs
     * an incremental catch-up sync for changes that occurred while Offline was inactive.
     * When [active] is `false`, immediately tears down all watchers, startup jobs, and OS handles.
     */
    suspend fun setActive(active: Boolean) {
        val (prevActivation, prevWatcher, generation) = watcherLock.withLock {
            if (isActive == active) return
            isActive = active
            watcherGeneration++
            val oldActivation = activationJob.also { activationJob = null }
            val oldWatcher = if (active) null else watcherJob.also {
                watcherJob = null
                watchedRootIds = emptyList()
            }
            Triple(oldActivation, oldWatcher, watcherGeneration)
        }
        if (!active) {
            artistImageService.setActive(false)
            prevActivation?.cancelAndJoin()
            prevWatcher?.cancelAndJoin()
            return
        }
        prevActivation?.cancelAndJoin()
        artistImageService.setActive(true)
        val started = workScope.launch {
            runActivationSync(generation)
        }
        val cancelledImmediately = watcherLock.withLock {
            if (!isActive || watcherGeneration != generation) {
                true
            } else {
                activationJob = started
                false
            }
        }
        if (cancelledImmediately) {
            started.cancelAndJoin()
        }
    }

    private suspend fun runActivationSync(generation: Long) {
        loadState()
        val stillValid = watcherLock.withLock { isActive && watcherGeneration == generation }
        if (!stillValid) return
        syncWatchers()
        val hasAccessibleRoots = watcherLock.withLock {
            isActive && watcherGeneration == generation && _roots.value.any { it.enabled && !it.needsPermission }
        }
        if (hasAccessibleRoots) {
            val storedVersion = settingsKv.getString(KEY_PARSER_VERSION)?.toIntOrNull() ?: 1
            val needsUpgradeReparse = storedVersion < OfflineMetadataNormalizer.METADATA_PARSER_VERSION
            rescanInternal(
                forceReparse = needsUpgradeReparse,
                notifyEvenIfUnchanged = false,
            )
        } else {
            scheduleArtistImagePrefetch()
        }
    }

    private suspend fun syncWatchers() {
        watcherSyncLock.withLock {
            val (alreadySynced, staleJob) = watcherLock.withLock {
                val accessibleRoots = _roots.value.filter { it.enabled && !it.needsPermission }
                val desiredIds = accessibleRoots.map { it.id }
                if (!isActive || accessibleRoots.isEmpty()) {
                    watchedRootIds = emptyList()
                    return@withLock false to watcherJob.also { watcherJob = null }
                }
                if (watcherJob?.isActive == true && watchedRootIds == desiredIds) {
                    return@withLock true to null
                }
                watchedRootIds = emptyList()
                false to watcherJob.also { watcherJob = null }
            }
            if (alreadySynced) return@withLock
            // Fully stop and release old OS watcher handles before starting the replacement watcher.
            staleJob?.cancelAndJoin()
            watcherLock.withLock {
                val accessibleRoots = _roots.value.filter { it.enabled && !it.needsPermission }
                if (!isActive || accessibleRoots.isEmpty()) return@withLock
                if (watcherJob?.isActive == true) return@withLock
                watchedRootIds = accessibleRoots.map { it.id }
                watcherJob = launchWatcherJob(accessibleRoots)
            }
        }
    }

    private fun launchWatcherJob(roots: List<MusicRoot>): Job = workScope.launch {
        val pendingSignals = Channel<Unit>(Channel.CONFLATED)
        val collectorJob = launch {
            try {
                source.observeRoots(roots).collect {
                    pendingSignals.trySend(Unit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Watcher unavailable on this platform or root became inaccessible.
            } finally {
                pendingSignals.close()
            }
        }
        try {
            for (ignored in pendingSignals) {
                delay(watchDebounceMs.milliseconds)
                while (pendingSignals.tryReceive().isSuccess) {
                    // Coalesce burst file writes (e.g. copying an album) into one incremental scan.
                }
                rescanInternal(forceReparse = false, notifyEvenIfUnchanged = false)
            }
        } finally {
            pendingSignals.close()
            collectorJob.cancel()
        }
    }

    private suspend fun rescanInternal(
        forceReparse: Boolean,
        notifyEvenIfUnchanged: Boolean = true,
    ): Boolean {
        loadState()
        val rootsBefore = _roots.value
        val changed = scanner.scanAll(
            settings = _settings.value,
            forceReparse = forceReparse,
            onScanStarted = {
                if (notifyEvenIfUnchanged) onLibraryChanged()
            },
        )
        if (scanner.state.value.lastError == null) {
            settingsKv.putString(
                KEY_PARSER_VERSION,
                OfflineMetadataNormalizer.METADATA_PARSER_VERSION.toString(),
            )
        }
        val rootsAfter = refreshRootsState()
        if (changed || notifyEvenIfUnchanged || rootsAfter != rootsBefore) {
            onLibraryChanged()
        }
        scheduleArtistImagePrefetch()
        return changed
    }

    private suspend fun scheduleArtistImagePrefetch() {
        if (!_settings.value.fetchArtistImages) return
        val topArtists = database.loadAllArtists().sortedByDescending { it.trackCount }
        artistImageService.enqueueArtists(topArtists)
    }

    // ---- Model mapping ----

    suspend fun resolveCover(coverKey: String?, folderCoverUri: String?, rootId: String? = null): ImageSource? {
        val effectiveRootId = rootId ?: extractWebFsaaRootId(folderCoverUri)
        val preferEmbedded = _settings.value.preferEmbeddedCover
        if (preferEmbedded) {
            coverCache.resolveImageSource(coverKey)?.let { return it }
            if (folderCoverUri != null && effectiveRootId != null) {
                source.resolveFolderCoverSource(effectiveRootId, folderCoverUri)?.let { return it }
            }
            return folderCoverUri?.let { ImageSource.Uri(it) }
        }
        if (folderCoverUri != null && effectiveRootId != null) {
            source.resolveFolderCoverSource(effectiveRootId, folderCoverUri)?.let { return it }
        }
        folderCoverUri?.let { return ImageSource.Uri(it) }
        return coverCache.resolveImageSource(coverKey)
    }

    suspend fun toEchoTrack(
        track: IndexedTrack,
        fetchArtistImagesNow: Boolean = false,
    ): Track {
        val cover = resolveCover(track.coverKey, track.folderCoverUri, track.rootId)
        val artistsById = database.loadArtistsById()
        val albumsById = database.loadAlbumsById()
        val indexedAlbum = track.albumId?.let { albumsById[it] }
        val allArtistRefs = buildList {
            addAll(track.artists)
            addAll(indexedAlbum?.artists ?: track.albumArtists)
        }
        val resolvedArtists = resolveEchoArtistMap(
            refs = allArtistRefs,
            artistsById = artistsById,
            fetchNow = fetchArtistImagesNow,
        )
        val trackArtists = track.artists.mapNotNull { resolvedArtists[it.id] }
        val album = when {
            indexedAlbum != null -> toEchoAlbum(
                album = indexedAlbum,
                fetchArtistImagesNow = false,
                preResolvedArtists = resolvedArtists,
            )
            track.albumId != null -> Album(
                id = track.albumId,
                title = track.albumTitle ?: "Unknown Album",
                cover = cover,
                artists = track.albumArtists.mapNotNull { resolvedArtists[it.id] },
                actions = setOf(ItemAction.Play, ItemAction.Radio),
            )
            else -> null
        }
        val subtitleParts = buildList {
            if (track.artistNames.isNotBlank()) add(track.artistNames)
            track.origin?.extensionName?.takeIf { it.isNotBlank() }?.let { add("From $it") }
        }
        val streamLabel = buildStreamLabel(track)
        val extras = buildMap {
            put(EXTRA_TRACK_ID, track.id)
            put(EXTRA_ROOT_ID, track.rootId)
            put(EXTRA_RELATIVE_PATH, track.relativePath)
            put(EXTRA_FOLDER_PATH, track.folderPath)
            track.origin?.let { origin ->
                put(EXTRA_ORIGIN_JSON, origin.encode())
                put(EXTRA_ORIGIN_EXT_ID, origin.extensionId)
                origin.extensionName?.let { put(EXTRA_ORIGIN_EXT_NAME, it) }
            }
        }
        return Track(
            id = track.id,
            title = track.title,
            subtitle = subtitleParts.joinToString(" • ").takeIf { it.isNotEmpty() },
            cover = cover,
            artists = trackArtists,
            album = album,
            durationMs = track.durationMs,
            releaseDate = track.releaseDate,
            genres = track.genres,
            albumDiscNumber = track.discNumber,
            albumOrderNumber = track.trackNumber,
            streamables = listOf(
                Streamable(
                    id = "local",
                    kind = Streamable.Kind.Audio,
                    quality = track.bitrateKbps ?: 0,
                    label = streamLabel,
                    mimeType = streamableMimeType(track),
                    bitrate = track.bitrateKbps,
                    sampleRate = track.sampleRateHz?.takeIf { it >= 1_000 },
                    extras = track.bitDepth?.let { mapOf("bitDepth" to it.toString()) }.orEmpty(),
                ),
            ),
            actions = setOf(ItemAction.Play, ItemAction.Like, ItemAction.Radio),
            extras = extras,
        )
    }

    suspend fun toEchoAlbum(
        album: IndexedAlbum,
        fetchArtistImagesNow: Boolean = false,
        preResolvedArtists: Map<String, Artist> = emptyMap(),
    ): Album {
        val cover = resolveCover(album.coverKey, album.folderCoverUri, album.coverRootId)
        val missingRefs = album.artists.filter { it.id !in preResolvedArtists }
        val newlyResolved = if (missingRefs.isEmpty()) {
            emptyMap()
        } else {
            resolveEchoArtistMap(
                refs = missingRefs,
                artistsById = database.loadArtistsById(),
                fetchNow = fetchArtistImagesNow,
            )
        }
        val albumArtists = album.artists.mapNotNull { preResolvedArtists[it.id] ?: newlyResolved[it.id] }
        return Album(
            id = album.id,
            title = album.title,
            subtitle = listOfNotNull(
                album.artistNames.takeIf { it.isNotBlank() },
                album.year?.toString(),
            ).joinToString(" • ").takeIf { it.isNotEmpty() },
            cover = cover,
            artists = albumArtists,
            trackCount = album.trackCount.toLong(),
            durationMs = album.durationMs.takeIf { it > 0L },
            releaseDate = album.year?.let { PartialDate(it) },
            actions = setOf(ItemAction.Play, ItemAction.Radio),
        )
    }

    private suspend fun resolveEchoArtistMap(
        refs: List<IndexedArtistRef>,
        artistsById: Map<String, IndexedArtist>,
        fetchNow: Boolean,
    ): Map<String, Artist> {
        if (refs.isEmpty()) return emptyMap()
        val uniqueRefs = refs.distinctBy { it.id }
        if (fetchNow && uniqueRefs.size > 1) {
            return coroutineScope {
                uniqueRefs.map { ref ->
                    async { ref.id to resolveEchoArtistRef(ref, artistsById, fetchNow = true) }
                }.awaitAll().toMap()
            }
        }
        val resolved = LinkedHashMap<String, Artist>(uniqueRefs.size)
        for (ref in uniqueRefs) {
            resolved[ref.id] = resolveEchoArtistRef(ref, artistsById, fetchNow = fetchNow)
        }
        return resolved
    }

    private suspend fun resolveEchoArtistRef(
        ref: IndexedArtistRef,
        artistsById: Map<String, IndexedArtist>,
        fetchNow: Boolean,
    ): Artist {
        val indexed = artistsById[ref.id]
        if (indexed != null) {
            return toEchoArtist(indexed, fetchNow = fetchNow)
        }
        val portrait = if (fetchNow) {
            artistImageService.resolveOrFetchNow(ref.id, ref.name)
        } else {
            artistImageService.resolveCachedOrEnqueue(ref.id, ref.name)
        }
        return Artist(
            id = ref.id,
            name = ref.name,
            cover = portrait,
            actions = setOf(ItemAction.Play, ItemAction.Radio),
        )
    }

    suspend fun toEchoArtist(artist: IndexedArtist, fetchNow: Boolean = false): Artist {
        val onlinePortrait = if (fetchNow) {
            artistImageService.resolveOrFetchNow(artist.id, artist.name)
        } else {
            artistImageService.resolveCachedOrEnqueue(artist.id, artist.name)
        }
        val cover = onlinePortrait ?: resolveCover(artist.coverKey, artist.folderCoverUri, artist.coverRootId)
        val counts = buildList {
            if (artist.albumCount > 0) add("${artist.albumCount} ${if (artist.albumCount == 1) "album" else "albums"}")
            add("${artist.trackCount} ${if (artist.trackCount == 1) "song" else "songs"}")
        }.joinToString(" • ")
        return Artist(
            id = artist.id,
            name = artist.name,
            subtitle = counts,
            cover = cover,
            actions = setOf(ItemAction.Play, ItemAction.Radio),
        )
    }

    suspend fun toEchoPlaylist(playlist: IndexedPlaylist, tracksById: Map<String, IndexedTrack>): Playlist {
        val resolvedTracks = playlist.trackIds.mapNotNull { tracksById[it] }
        val coverTrack = resolvedTracks.firstOrNull { it.coverKey != null }
            ?: resolvedTracks.firstOrNull { it.folderCoverUri != null }
        val cover = coverTrack?.let { resolveCover(it.coverKey, it.folderCoverUri, it.rootId) }
        return Playlist(
            id = playlist.id,
            title = playlist.title,
            subtitle = "${resolvedTracks.size} ${if (resolvedTracks.size == 1) "song" else "songs"}",
            description = playlist.description,
            cover = cover,
            trackCount = resolvedTracks.size.toLong(),
            durationMs = resolvedTracks.sumOf { it.durationMs ?: 0L }.takeIf { it > 0L },
            isEditable = playlist.id != LIKED_PLAYLIST_ID,
            isPrivate = true,
            actions = setOf(ItemAction.Play, ItemAction.Radio),
        )
    }

    suspend fun resolveStream(trackId: String): StreamMedia {
        val track = database.getTrack(trackId) ?: error("Local track not found: $trackId")
        val resolvedUri = source.resolvePlaybackUri(track.rootId, track.relativePath, track.playUri)
        return StreamMedia.LocalFile(
            uri = resolvedUri,
            mimeType = track.mimeType,
            replayGain = track.replayGain,
        )
    }

    suspend fun loadTrackLyrics(trackId: String): List<Lyrics> {
        val track = database.getTrack(trackId) ?: return emptyList()
        val results = mutableListOf<Lyrics>()

        if (_settings.value.readSidecarLyrics && track.sidecarLrcPath != null && track.sidecarLrcUri != null) {
            val lrcText = source.readTextFile(track.rootId, track.sidecarLrcPath, track.sidecarLrcUri)
            LrcParser.parse(lrcText)?.let { content ->
                results += Lyrics(
                    id = "lrc:$trackId",
                    title = track.title,
                    subtitle = "Local .lrc file",
                    content = content,
                )
            }
        }
        if (track.hasEmbeddedLyrics) {
            val randomAccess = source.openRandomAccessByPath(track.rootId, track.relativePath, track.playUri)
            if (randomAccess != null) {
                val parsed = try {
                    AudioMetadataParser.parse(randomAccess, track.relativePath.substringAfterLast('/'), track.mimeType)
                } finally {
                    try {
                        randomAccess.close()
                    } catch (_: Throwable) {
                    }
                }
                parsed.embeddedLyrics?.let { content ->
                    results += Lyrics(
                        id = "embedded:$trackId",
                        title = track.title,
                        subtitle = "Embedded tag lyrics",
                        content = content,
                    )
                }
            }
        }
        return results
    }

    // ---- Filtering, Sorting, & Folder Browsing ----

    fun queryTracks(
        allTracks: List<IndexedTrack>,
        query: FeedQuery?,
        playCounts: Map<String, Long> = emptyMap(),
    ): List<IndexedTrack> {
        var list = allTracks
        val search = query?.search?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (search != null) {
            val tokens = search.split(Regex("\\s+")).filter { it.isNotEmpty() }
            list = list.filter { track -> tokens.all { token -> track.searchText.contains(token) } }
        }
        val includeGenres = query?.filters("genre").orEmpty().map { it.lowercase() }.toSet()
        val excludeGenres = query?.excludedFilters("genre").orEmpty().map { it.lowercase() }.toSet()
        if (includeGenres.isNotEmpty()) {
            list = list.filter { track -> track.genres.any { it.lowercase() in includeGenres } }
        }
        if (excludeGenres.isNotEmpty()) {
            list = list.filter { track -> track.genres.none { it.lowercase() in excludeGenres } }
        }
        if (query?.isToggled("lossless") == true) {
            list = list.filter { isLosslessCodec(it.codec) }
        }
        val originFilter = query?.filters("origin").orEmpty().toSet()
        if (originFilter.isNotEmpty()) {
            list = list.filter { track ->
                val key = track.origin?.extensionId ?: ORIGIN_LOCAL_ONLY
                key in originFilter
            }
        }
        val sorted = when (query?.sortId) {
            "added" -> list.sortedByDescending { it.addedAtMs }
            "artist" -> list.sortedWith(compareBy<IndexedTrack> { it.artistNames.lowercase() }.thenBy { it.sortTitle })
            "album" -> list.sortedWith(
                compareBy<IndexedTrack> { it.albumTitle?.lowercase() ?: "\uFFFF" }
                    .thenBy { it.discNumber ?: 0 }
                    .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                    .thenBy { it.sortTitle },
            )
            "year" -> list.sortedWith(compareByDescending<IndexedTrack> { it.year ?: Int.MIN_VALUE }.thenBy { it.sortTitle })
            "duration" -> list.sortedByDescending { it.durationMs ?: 0L }
            "plays" -> list.sortedByDescending { playCounts[it.id] ?: 0L }
            else -> list.sortedBy { it.sortTitle }
        }
        return if (query?.isReversed == true) sorted.asReversed() else sorted
    }

    fun queryAlbums(allAlbums: List<IndexedAlbum>, query: FeedQuery?): List<IndexedAlbum> {
        var list = allAlbums
        val search = query?.search?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (search != null) {
            val tokens = search.split(Regex("\\s+")).filter { it.isNotEmpty() }
            list = list.filter { album -> tokens.all { token -> album.searchText.contains(token) } }
        }
        val sorted = when (query?.sortId) {
            "added" -> list.sortedByDescending { it.addedAtMs }
            "artist" -> list.sortedWith(compareBy<IndexedAlbum> { it.artistNames.lowercase() }.thenBy { it.sortTitle })
            "year" -> list.sortedWith(compareByDescending<IndexedAlbum> { it.year ?: Int.MIN_VALUE }.thenBy { it.sortTitle })
            "tracks" -> list.sortedByDescending { it.trackCount }
            else -> list.sortedBy { it.sortTitle }
        }
        return if (query?.isReversed == true) sorted.asReversed() else sorted
    }

    fun queryArtists(allArtists: List<IndexedArtist>, query: FeedQuery?): List<IndexedArtist> {
        var list = allArtists
        val search = query?.search?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (search != null) {
            val tokens = search.split(Regex("\\s+")).filter { it.isNotEmpty() }
            list = list.filter { artist -> tokens.all { token -> artist.searchText.contains(token) } }
        }
        val sorted = when (query?.sortId) {
            "tracks" -> list.sortedByDescending { it.trackCount }
            "albums" -> list.sortedByDescending { it.albumCount }
            else -> list.sortedBy { it.sortName }
        }
        return if (query?.isReversed == true) sorted.asReversed() else sorted
    }

    data class FolderListing(
        val subfolders: List<OfflineFolderEntry>,
        val directTracks: List<IndexedTrack>,
    )

    fun listFoldersAt(
        allTracks: List<IndexedTrack>,
        parentPath: String?,
        flat: Boolean,
    ): FolderListing {
        if (flat && parentPath == null) {
            val grouped = allTracks.groupBy { it.folderPath }
            val entries = grouped.entries.map { [folder, tracks] ->
                val sample = tracks.firstOrNull { it.coverKey != null } ?: tracks.firstOrNull { it.folderCoverUri != null }
                OfflineFolderEntry(
                    folderPath = folder,
                    displayName = folder.substringAfterLast('/').ifBlank { folder },
                    subfolderCount = 0,
                    trackCount = tracks.size,
                    sampleCoverKey = sample?.coverKey,
                    sampleFolderCoverUri = sample?.folderCoverUri,
                    sampleRootId = sample?.rootId,
                )
            }.sortedBy { it.displayName.lowercase() }
            return FolderListing(subfolders = entries, directTracks = emptyList())
        }

        // Collapse multi-level single-child empty wrapper directories so users don't tap through empty folders.
        var currentPrefix = parentPath?.trimEnd('/')
        val directTracks = mutableListOf<IndexedTrack>()
        val childGroups = linkedMapOf<String, MutableList<IndexedTrack>>()
        var collapseSteps = 0
        while (true) {
            directTracks.clear()
            childGroups.clear()
            collectFolderLevel(allTracks, currentPrefix, directTracks, childGroups)
            if (directTracks.isNotEmpty() || childGroups.size != 1 || collapseSteps >= MAX_SCAN_DIRECTORY_DEPTH) {
                break
            }
            val onlyPath = childGroups.keys.first()
            if (onlyPath == currentPrefix) break
            currentPrefix = onlyPath
            collapseSteps++
        }

        val childFolders = childGroups.entries.map { [path, tracks] ->
            val subCount = tracks.mapNotNull { t ->
                val f = t.folderPath.trimEnd('/')
                if (f.startsWith("$path/")) f.removePrefix("$path/").substringBefore('/') else null
            }.distinct().size
            val sample = tracks.firstOrNull { it.coverKey != null } ?: tracks.firstOrNull { it.folderCoverUri != null }
            OfflineFolderEntry(
                folderPath = path,
                displayName = path.substringAfterLast('/'),
                subfolderCount = subCount,
                trackCount = tracks.size,
                sampleCoverKey = sample?.coverKey,
                sampleFolderCoverUri = sample?.folderCoverUri,
                sampleRootId = sample?.rootId,
            )
        }.sortedBy { it.displayName.lowercase() }

        val sortedDirect = directTracks.sortedWith(
            compareBy<IndexedTrack> { it.discNumber ?: 0 }
                .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                .thenBy { it.sortTitle },
        )
        return FolderListing(subfolders = childFolders, directTracks = sortedDirect)
    }

    private fun collectFolderLevel(
        allTracks: List<IndexedTrack>,
        prefix: String?,
        directTracks: MutableList<IndexedTrack>,
        childGroups: MutableMap<String, MutableList<IndexedTrack>>,
    ) {
        for (track in allTracks) {
            val folder = track.folderPath.trimEnd('/')
            if (prefix == null) {
                val rootSegment = folder.substringBefore('/')
                childGroups.getOrPut(rootSegment) { mutableListOf() } += track
            } else if (folder == prefix) {
                directTracks += track
            } else if (folder.startsWith("$prefix/")) {
                val rest = folder.removePrefix("$prefix/")
                val nextChild = "$prefix/${rest.substringBefore('/')}"
                childGroups.getOrPut(nextChild) { mutableListOf() } += track
            }
        }
    }

    fun tracksUnderFolder(allTracks: List<IndexedTrack>, folderPath: String): List<IndexedTrack> {
        val norm = folderPath.trimEnd('/')
        return allTracks.filter { track ->
            val f = track.folderPath.trimEnd('/')
            f == norm || f.startsWith("$norm/")
        }.sortedWith(
            compareBy<IndexedTrack> { it.folderPath.lowercase() }
                .thenBy { it.discNumber ?: 0 }
                .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                .thenBy { it.sortTitle },
        )
    }

    private fun streamableMimeType(track: IndexedTrack): String? = when (track.codec?.uppercase()) {
        "ALAC" -> "audio/alac"
        "FLAC" -> "audio/flac"
        "OPUS" -> "audio/opus"
        "VORBIS" -> "audio/vorbis"
        "AIFF" -> "audio/aiff"
        "AAC" -> if (track.mimeType == "audio/mp4" || track.mimeType == null) "audio/aac" else track.mimeType
        else -> track.mimeType
    }

    private fun buildStreamLabel(track: IndexedTrack): String {
        val parts = mutableListOf<String>()
        track.codec?.let { parts += it }
        if (track.bitDepth != null && track.sampleRateHz != null && track.sampleRateHz >= 1_000) {
            val khz = if (track.sampleRateHz % 1000 == 0) {
                "${track.sampleRateHz / 1000} kHz"
            } else {
                "${track.sampleRateHz / 1000.0} kHz"
            }
            parts += "${track.bitDepth}-bit / $khz"
        } else if (track.bitrateKbps != null && track.bitrateKbps > 0) {
            parts += "${track.bitrateKbps} kbps"
        }
        return parts.joinToString(" • ").ifBlank { "Local Audio" }
    }

    internal fun isLosslessCodec(codec: String?): Boolean =
        codec.equals("FLAC", ignoreCase = true) ||
            codec.equals("ALAC", ignoreCase = true) ||
            codec.equals("WAV", ignoreCase = true) ||
            codec.equals("AIFF", ignoreCase = true)

    suspend fun close() {
        setActive(false)
        artistImageService.close()
        workJob.cancelAndJoin()
        database.close()
    }

    companion object {
        const val SETTINGS_NAMESPACE: String = "echo-offline-settings"
        const val KEY_SETTINGS_JSON: String = "offline_settings_v1"
        const val KEY_PARSER_VERSION: String = "offline_parser_version"
        const val ORIGIN_LOCAL_ONLY: String = "__local_only__"
        const val EXTRA_TRACK_ID: String = "offline_track_id"
        const val EXTRA_ROOT_ID: String = "offline_root_id"
        const val EXTRA_RELATIVE_PATH: String = "offline_relative_path"
        const val EXTRA_FOLDER_PATH: String = "offline_folder_path"
        const val EXTRA_ORIGIN_JSON: String = "offline_origin_json"
        const val EXTRA_ORIGIN_EXT_ID: String = "offline_origin_ext_id"
        const val EXTRA_ORIGIN_EXT_NAME: String = "offline_origin_ext_name"
        private const val DEFAULT_WATCH_DEBOUNCE_MS: Long = 350L
    }
}

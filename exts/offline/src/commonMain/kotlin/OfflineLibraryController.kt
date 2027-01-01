package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.PartialDate
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.offline.artwork.OfflineArtistImageService
import dev.brahmkshatriya.echo.offline.artwork.OfflineOnlineCoverService
import dev.brahmkshatriya.echo.offline.audio.AudioMetadataParser
import dev.brahmkshatriya.echo.offline.audio.LrcParser
import dev.brahmkshatriya.echo.offline.audio.fnv1a64Hex
import dev.brahmkshatriya.echo.offline.scanner.OfflineLibraryScanner
import dev.brahmkshatriya.echo.offline.scanner.OfflineMetadataNormalizer
import dev.brahmkshatriya.echo.offline.source.LocalMusicSource
import dev.brahmkshatriya.echo.offline.source.MAX_SCAN_DIRECTORY_DEPTH
import dev.brahmkshatriya.echo.offline.source.SUPPORTED_AUDIO_EXTENSIONS
import dev.brahmkshatriya.echo.offline.storage.OfflineCoverCache
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * High-level controller owning Echo's offline library catalog, cover cache, settings,
 * incremental scanner, and Echo model mapping for portable `echo-offline.ewasm`.
 */
class OfflineLibraryController(
    storage: EchoStorage,
    files: EchoFiles,
    private val onLibraryChanged: suspend () -> Unit = {},
    private val onUiStateChanged: suspend () -> Unit = {},
    private val onScanProgress: suspend (OfflineScanState) -> Unit = {},
    httpClient: HttpClient? = null,
    isOnline: () -> Boolean = { true },
) {
    val database: OfflineDatabase = OfflineDatabase(storage)
    val coverCache: OfflineCoverCache = OfflineCoverCache(files, storage)
    val source: LocalMusicSource = LocalMusicSource(files)

    private val settingsJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val settingsLock = Mutex()
    private val watchSyncLock = Mutex()
    private val coverRecoveryLock = Mutex()
    private val adHocLock = Mutex()
    private val adHocTracks = LinkedHashMap<String, IndexedTrack>()
    private var settingsLoaded = false
    private var rootsLoaded = false
    private var lastWatchSyncMs = 0L
    private var coverRecoveryWindowStartMs = 0L
    private var coverRecoveriesInWindow = 0
    private val failedCoverRecoveries = hashMapOf<String, Long>()

    private val _settings = MutableStateFlow(OfflineSettings())
    val settings: StateFlow<OfflineSettings> = _settings.asStateFlow()

    val artistImageService: OfflineArtistImageService = OfflineArtistImageService(
        database = database,
        coverCache = coverCache,
        httpClient = httpClient,
        isOnline = isOnline,
        isEnabled = { _settings.value.fetchArtistImages },
    )

    val onlineCoverService: OfflineOnlineCoverService = OfflineOnlineCoverService(
        database = database,
        coverCache = coverCache,
        httpClient = httpClient,
        isOnline = isOnline,
        isEnabled = { _settings.value.fetchAlbumTrackCovers },
    )

    val scanner: OfflineLibraryScanner = OfflineLibraryScanner(
        database = database,
        coverCache = coverCache,
        source = source,
        extraActiveCoverKeys = {
            artistImageService.snapshotActiveCoverKeys() +
                onlineCoverService.snapshotActiveCoverKeys() +
                snapshotAdHocCoverKeys()
        },
    )

    private val _roots = MutableStateFlow<List<MusicRoot>>(emptyList())
    val roots: StateFlow<List<MusicRoot>> = _roots.asStateFlow()

    val scanState: StateFlow<OfflineScanState> = scanner.state

    suspend fun ensureReadStateLoaded() {
        source.ensureCapabilitiesLoaded()
        ensureSettingsLoaded()
    }

    private suspend fun ensureSettingsLoaded() {
        settingsLock.withLock {
            if (!settingsLoaded) {
                val raw = database.getMeta(KEY_SETTINGS_JSON)
                decodePersistedSettings(raw)?.let { _settings.value = it }
                settingsLoaded = true
            }
        }
    }

    suspend fun loadState(forceRefreshRoots: Boolean = false) {
        ensureReadStateLoaded()
        if (forceRefreshRoots || !rootsLoaded) {
            refreshRootsState()
        }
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
        rootsLoaded = true
        return checked
    }

    suspend fun updateSettings(
        rescanAfter: Boolean = false,
        forceReparse: Boolean = false,
        transform: (OfflineSettings) -> OfflineSettings,
    ) {
        val [prev, next] = settingsLock.withLock {
            if (!settingsLoaded) {
                val raw = database.getMeta(KEY_SETTINGS_JSON)
                decodePersistedSettings(raw)?.let { _settings.value = it }
                settingsLoaded = true
            }
            val current = _settings.value
            val updated = transform(current)
            if (updated == current) return@withLock current to current
            _settings.value = updated
            database.putMeta(
                KEY_SETTINGS_JSON,
                settingsJson.encodeToString(OfflineSettings.serializer(), updated),
            )
            current to updated
        }
        if (next == prev) return
        if (rescanAfter) {
            startRescanAsync(forceReparse = forceReparse, notifyEvenIfUnchanged = true)
        } else {
            onLibraryChanged()
        }
    }

    suspend fun clearArtistImageCache() {
        artistImageService.clearCache()
        onLibraryChanged()
    }

    suspend fun clearOnlineCoverCache() {
        onlineCoverService.clearCache()
        onLibraryChanged()
    }

    suspend fun pickAndAddFolder(): MusicRoot? {
        loadState()
        val picked = source.pickFolder() ?: return null
        return addRoot(picked, waitForScan = false)
    }

    suspend fun addRootPath(
        path: String,
        waitForScan: Boolean = false,
        triggerScan: Boolean = true,
    ): MusicRoot? {
        loadState()
        val resolved = source.addRootPath(path) ?: return null
        return addRoot(resolved, waitForScan = waitForScan, triggerScan = triggerScan)
    }

    suspend fun addRoot(
        root: MusicRoot,
        waitForScan: Boolean = false,
        triggerScan: Boolean = true,
    ): MusicRoot {
        val now = offlineNowMs()
        val normalized = root.copy(
            addedAtMs = root.addedAtMs.takeIf { it > 0L } ?: now,
            needsPermission = false,
        )
        database.upsertRoot(normalized)
        refreshRootsState()
        syncWatchedRoots()
        onUiStateChanged()
        if (triggerScan) {
            if (waitForScan) {
                rescanInternal(forceReparse = false)
            } else {
                startRescanAsync(forceReparse = false, notifyEvenIfUnchanged = true)
            }
        }
        return normalized
    }

    suspend fun removeRoot(rootId: String) {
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
            for (track in remaining) track.coverKey?.let { activeCoverKeys += it }
            activeCoverKeys.addAll(artistImageService.snapshotActiveCoverKeys())
            activeCoverKeys.addAll(onlineCoverService.snapshotActiveCoverKeys())
            activeCoverKeys.addAll(snapshotAdHocCoverKeys())
            coverCache.pruneOrphans(activeCoverKeys)
            refreshRootsState()
            syncWatchedRoots()
            onLibraryChanged()
            onUiStateChanged()
        }
    }

    suspend fun reconnectInaccessibleRoots(): Boolean {
        loadState()
        var anyGranted = false
        val inaccessible = _roots.value.filter { it.needsPermission }
        for (root in inaccessible) {
            if (runCatchingNonCancellation { source.hasReadAccess(root) }.getOrDefault(false)) {
                anyGranted = true
            }
        }
        if (!anyGranted && inaccessible.isNotEmpty() && source.supportsFolderPicker) {
            val picked = runCatchingNonCancellation {
                source.pickFolder(title = "Reconnect ${inaccessible.first().label}")
            }.getOrNull()
            if (picked != null) {
                val now = offlineNowMs()
                val normalized = picked.copy(
                    addedAtMs = picked.addedAtMs.takeIf { it > 0L } ?: now,
                    needsPermission = false,
                )
                database.upsertRoot(normalized)
                anyGranted = true
            }
        }
        refreshRootsState()
        syncWatchedRoots()
        onUiStateChanged()
        if (anyGranted) {
            startRescanAsync(forceReparse = false, notifyEvenIfUnchanged = true)
        }
        return anyGranted
    }

    suspend fun startRescanAsync(
        forceReparse: Boolean = false,
        notifyEvenIfUnchanged: Boolean = true,
    ): Boolean {
        loadState()
        val started = try {
            scanner.startScanAsync(
                settings = _settings.value,
                forceReparse = forceReparse,
                notifyEvenIfUnchanged = notifyEvenIfUnchanged,
                onScanStarted = { onUiStateChanged() },
                onProgress = ::emitActiveScanProgress,
            )
        } catch (cancelled: CancellationException) {
            emitTerminalScanProgressNonCancellable()
            throw cancelled
        }
        if (!started) {
            completeScanBookkeeping(changed = true, notifyEvenIfUnchanged = notifyEvenIfUnchanged)
            onScanProgress(scanner.state.value)
        }
        return started
    }

    suspend fun advanceBackgroundScanIfActive(maxFilesPerStep: Int = 8): Boolean =
        advanceBackgroundScanStep(maxFilesPerStep).completed

    internal suspend fun advanceBackgroundScanStep(
        maxFilesPerStep: Int = 8,
    ): OfflineLibraryScanner.ScanStepResult {
        if (!scanner.hasActiveScan) {
            return OfflineLibraryScanner.ScanStepResult(
                completed = false,
                catalogChanged = false,
                notifyEvenIfUnchanged = false,
            )
        }
        val step = try {
            scanner.stepScanAsync(
                maxFilesPerStep = maxFilesPerStep,
                onProgress = ::emitActiveScanProgress,
            )
        } catch (cancelled: CancellationException) {
            emitTerminalScanProgressNonCancellable()
            throw cancelled
        }
        if (step.completed) {
            completeScanBookkeeping(
                changed = step.catalogChanged,
                notifyEvenIfUnchanged = step.notifyEvenIfUnchanged,
            )
            onScanProgress(scanner.state.value)
        }
        return step
    }

    suspend fun rescanNow(
        forceReparse: Boolean = false,
        onProgressUpdate: suspend (OfflineScanState) -> Unit = {},
    ): Boolean = rescanInternal(
        forceReparse = forceReparse,
        onProgressUpdate = onProgressUpdate,
    )

    suspend fun onSelectedSync() {
        loadState(forceRefreshRoots = true)
        syncWatchedRoots()
        if (scanner.hasActiveScan) {
            return
        }
        val accessibleRoots = _roots.value.filter { it.enabled && !it.needsPermission }
        if (accessibleRoots.isEmpty()) return

        val scanCheckpoint = database.getMeta(OfflineLibraryScanner.KEY_SCAN_IN_PROGRESS)
        val scanWasInterrupted = scanCheckpoint == "1"
        val trackCount = database.trackCount()
        val legacyMissingAggregates = scanCheckpoint == null &&
            trackCount > 0L &&
            database.albumCount() == 0L &&
            database.artistCount() == 0L
        val storedVersion = database.getMeta(KEY_PARSER_VERSION)?.toIntOrNull()
        val hasOlderSchemaTracks = trackCount > 0L &&
            (storedVersion == null || storedVersion < OfflineMetadataNormalizer.METADATA_PARSER_VERSION)
        val storedPlaylistVersion = database.getMeta(KEY_EXTERNAL_PLAYLIST_SCAN_VERSION)?.toIntOrNull()
        val needsExternalPlaylistScan = trackCount > 0L &&
            _settings.value.importM3uPlaylists &&
            (storedPlaylistVersion == null || storedPlaylistVersion < EXTERNAL_PLAYLIST_SCAN_VERSION)
        val changedOnDisk = source.pollWatchChanges()
        val hasMissingCovers = trackCount > 0L && hasMissingCachedCovers()
        if (
            scanWasInterrupted ||
            legacyMissingAggregates ||
            hasOlderSchemaTracks ||
            needsExternalPlaylistScan ||
            changedOnDisk ||
            trackCount == 0L ||
            hasMissingCovers
        ) {
            // Incremental scan reuses already-migrated tracks via per-track parserVersion,
            // re-extracts any missing cached covers, discovers .m3u playlists, and rebuilds aggregates if interrupted (E2).
            startRescanAsync(forceReparse = false, notifyEvenIfUnchanged = hasMissingCovers)
        }
    }

    private suspend fun hasMissingCachedCovers(): Boolean {
        val existingCoverKeys = coverCache.listExistingKeys()
        return database.hasMissingTrackCoverKeys(existingCoverKeys)
    }

    suspend fun syncWatchChangesIfAny() {
        if (scanner.hasActiveScan) {
            return
        }
        val shouldPoll = watchSyncLock.withLock {
            val now = offlineNowMs()
            if (now - lastWatchSyncMs < WATCH_POLL_MIN_INTERVAL_MS) return@withLock false
            lastWatchSyncMs = now
            true
        }
        if (!shouldPoll) return
        if (source.pollWatchChanges()) {
            startRescanAsync(forceReparse = false, notifyEvenIfUnchanged = false)
        }
    }

    private suspend fun syncWatchedRoots() {
        val accessibleRoots = _roots.value.filter { it.enabled && !it.needsPermission }
        source.setWatchedRoots(accessibleRoots)
    }

    private suspend fun completeScanBookkeeping(
        changed: Boolean,
        notifyEvenIfUnchanged: Boolean,
    ) {
        val rootsBefore = _roots.value
        if (scanner.state.value.lastError == null) {
            database.putMeta(
                KEY_PARSER_VERSION,
                OfflineMetadataNormalizer.METADATA_PARSER_VERSION.toString(),
            )
            database.putMeta(
                KEY_EXTERNAL_PLAYLIST_SCAN_VERSION,
                EXTERNAL_PLAYLIST_SCAN_VERSION.toString(),
            )
        }
        val rootsAfter = refreshRootsState()
        syncWatchedRoots()
        if (changed || notifyEvenIfUnchanged || rootsAfter != rootsBefore) {
            onLibraryChanged()
        }
        onUiStateChanged()
    }

    private suspend fun rescanInternal(
        forceReparse: Boolean,
        onProgressUpdate: suspend (OfflineScanState) -> Unit = {},
    ): Boolean {
        loadState()
        val changed = try {
            scanner.scanAll(
                settings = _settings.value,
                forceReparse = forceReparse,
                onScanStarted = {
                    onUiStateChanged()
                },
                onProgress = { progressState ->
                    if (progressState.isScanning) {
                        onScanProgress(progressState)
                        onProgressUpdate(progressState)
                    }
                },
            )
        } catch (cancelled: CancellationException) {
            emitTerminalScanProgressNonCancellable()
            throw cancelled
        }
        completeScanBookkeeping(changed = changed, notifyEvenIfUnchanged = true)
        val finalState = scanner.state.value
        onScanProgress(finalState)
        onProgressUpdate(finalState)
        return changed
    }

    private suspend fun emitActiveScanProgress(progressState: OfflineScanState) {
        if (progressState.isScanning) {
            onScanProgress(progressState)
        }
    }

    private suspend fun emitTerminalScanProgressNonCancellable() {
        withContext(NonCancellable) {
            runCatchingNonCancellation { onScanProgress(scanner.state.value) }
        }
    }

    // ---- Model mapping ----

    suspend fun resolveCover(
        coverKey: String?,
        folderCoverUri: String?,
        rootId: String? = null,
        sourceTrack: IndexedTrack? = null,
        sourceAlbumId: String? = null,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): ImageSource? {
        val preferEmbedded = _settings.value.preferEmbeddedCover
        if (preferEmbedded) {
            resolveOrRecoverEmbeddedCover(coverKey, sourceTrack, sourceAlbumId, preparedCovers)?.let { return it }
            return resolveFolderCover(folderCoverUri, rootId)
        }
        resolveFolderCover(folderCoverUri, rootId)?.let { return it }
        return resolveOrRecoverEmbeddedCover(coverKey, sourceTrack, sourceAlbumId, preparedCovers)
    }

    private suspend fun resolveOrRecoverEmbeddedCover(
        coverKey: String?,
        sourceTrack: IndexedTrack?,
        sourceAlbumId: String?,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): ImageSource? {
        val key = coverKey?.takeIf(String::isNotBlank) ?: return null
        coverCache.resolveImageSource(key, preparedCovers)?.let { return it }
        if (key.startsWith("ar_")) return null
        return recoverMissingCover(key, sourceTrack, sourceAlbumId)
    }

    private suspend fun recoverMissingCover(
        coverKey: String,
        sourceTrack: IndexedTrack?,
        sourceAlbumId: String?,
    ): ImageSource? {
        if (_roots.value.isEmpty()) {
            loadState()
        }
        var needsBackgroundScan = false
        val recovered = coverRecoveryLock.withLock {
            coverCache.resolveImageSource(coverKey)?.let { return@withLock it }
            val now = offlineNowMs()
            val lastFailure = failedCoverRecoveries[coverKey]
            if (lastFailure != null && (now - lastFailure) < FAILED_COVER_RECOVERY_COOLDOWN_MS) {
                return@withLock null
            }
            if (!consumeCoverRecoveryBudgetLocked(now)) {
                needsBackgroundScan = true
                return@withLock null
            }
            val candidate = resolveCoverRecoveryCandidate(coverKey, sourceTrack, sourceAlbumId)
            if (candidate == null) {
                recordFailedCoverRecoveryLocked(coverKey, now)
                return@withLock null
            }
            val extractedKey = OfflineLibraryScanner.extractEmbeddedCoverForTrack(source, coverCache, candidate)
            if (extractedKey == null) {
                recordFailedCoverRecoveryLocked(coverKey, now)
                return@withLock null
            }
            failedCoverRecoveries.remove(coverKey)
            coverCache.resolveImageSource(extractedKey)
        }
        if (needsBackgroundScan) {
            triggerBackgroundCoverRecoveryIfIdle()
        }
        return recovered
    }

    private fun consumeCoverRecoveryBudgetLocked(nowMs: Long): Boolean {
        if ((nowMs - coverRecoveryWindowStartMs) >= COVER_RECOVERY_WINDOW_MS) {
            coverRecoveryWindowStartMs = nowMs
            coverRecoveriesInWindow = 0
        }
        if (coverRecoveriesInWindow >= MAX_SYNC_COVER_RECOVERIES_PER_WINDOW) {
            return false
        }
        coverRecoveriesInWindow++
        return true
    }

    private fun recordFailedCoverRecoveryLocked(coverKey: String, nowMs: Long) {
        if (failedCoverRecoveries.size >= MAX_FAILED_COVER_RECOVERY_ENTRIES) {
            failedCoverRecoveries.entries.removeAll { entry ->
                (nowMs - entry.value) >= FAILED_COVER_RECOVERY_COOLDOWN_MS
            }
            if (failedCoverRecoveries.size >= MAX_FAILED_COVER_RECOVERY_ENTRIES) {
                failedCoverRecoveries.clear()
            }
        }
        failedCoverRecoveries[coverKey] = nowMs
    }

    private suspend fun resolveCoverRecoveryCandidate(
        coverKey: String,
        sourceTrack: IndexedTrack?,
        sourceAlbumId: String?,
    ): IndexedTrack? {
        sourceTrack?.takeIf { it.coverKey == coverKey }?.let { return it }
        if (sourceAlbumId != null) {
            database.loadAlbumTracks(sourceAlbumId)
                .firstOrNull { it.coverKey == coverKey }
                ?.let { return it }
        }
        return database.findTrackByCoverKey(coverKey)
    }

    private suspend fun triggerBackgroundCoverRecoveryIfIdle() {
        if (scanner.hasActiveScan) return
        val hasAccessibleRoot = _roots.value.any { it.enabled && !it.needsPermission }
        if (!hasAccessibleRoot) return
        runCatchingNonCancellation {
            startRescanAsync(forceReparse = false, notifyEvenIfUnchanged = true)
        }
    }

    private suspend fun resolveFolderCover(folderCoverUri: String?, rootId: String?): ImageSource? {
        if (folderCoverUri == null) return null
        val effectiveRootId = rootId ?: extractWebFsaaRootId(folderCoverUri)
        if (effectiveRootId != null && source.isFilesAvailable) {
            return source.resolveFolderCoverSource(effectiveRootId, folderCoverUri)
        }
        if (folderCoverUri.startsWith("web-fsaa://")) return null
        return ImageSource.Uri(folderCoverUri)
    }

    suspend fun toEchoTracks(tracks: List<IndexedTrack>): List<Track> {
        if (tracks.isEmpty()) return emptyList()
        if (tracks.size == 1) return listOf(toEchoTrack(tracks[0]))

        val albumIds = tracks.mapNotNullTo(linkedSetOf()) { it.albumId }
        val albumsById = database.getAlbumsByIds(albumIds)

        val uniqueArtistRefs = linkedMapOf<String, IndexedArtistRef>()
        for (track in tracks) {
            for (ref in track.artists) {
                if (ref.id !in uniqueArtistRefs) uniqueArtistRefs[ref.id] = ref
            }
            for (ref in track.albumArtists) {
                if (ref.id !in uniqueArtistRefs) uniqueArtistRefs[ref.id] = ref
            }
        }
        for (album in albumsById.values) {
            for (ref in album.artists) {
                if (ref.id !in uniqueArtistRefs) uniqueArtistRefs[ref.id] = ref
            }
        }
        val artistsById = database.getArtistsByIds(uniqueArtistRefs.keys)

        val candidateCoverKeys = collectCoverKeysForBatch(
            tracks = tracks,
            albums = albumsById.values,
            artists = artistsById.values,
            artistIds = uniqueArtistRefs.keys,
            albumIds = albumIds,
        )
        val prepared = coverCache.prepareBatch(candidateCoverKeys)

        val resolvedArtists = resolveEchoArtistMap(
            refs = uniqueArtistRefs.values.toList(),
            fetchNow = false,
            preloadedArtists = artistsById,
            preparedCovers = prepared,
        )
        val resolvedAlbums = LinkedHashMap<String, Album>(albumsById.size)
        for ([albumId, indexedAlbum] in albumsById) {
            resolvedAlbums[albumId] = toEchoAlbum(
                album = indexedAlbum,
                fetchArtistImagesNow = false,
                preResolvedArtists = resolvedArtists,
                preparedCovers = prepared,
            )
        }

        return tracks.map { track ->
            val indexedAlbum = track.albumId?.let { albumsById[it] }
            buildEchoTrack(
                track = track,
                indexedAlbum = indexedAlbum,
                preResolvedAlbum = track.albumId?.let { resolvedAlbums[it] },
                resolvedArtists = resolvedArtists,
                preparedCovers = prepared,
            )
        }
    }

    suspend fun toEchoAlbums(albums: List<IndexedAlbum>): List<Album> {
        if (albums.isEmpty()) return emptyList()
        val uniqueArtistRefs = linkedMapOf<String, IndexedArtistRef>()
        for (album in albums) {
            for (ref in album.artists) {
                if (ref.id !in uniqueArtistRefs) uniqueArtistRefs[ref.id] = ref
            }
        }
        val artistsById = database.getArtistsByIds(uniqueArtistRefs.keys)
        val albumIds = albums.map { it.id }
        val candidateCoverKeys = collectCoverKeysForBatch(
            tracks = emptyList(),
            albums = albums,
            artists = artistsById.values,
            artistIds = uniqueArtistRefs.keys,
            albumIds = albumIds,
        )
        val prepared = coverCache.prepareBatch(candidateCoverKeys)
        val resolvedArtists = resolveEchoArtistMap(
            refs = uniqueArtistRefs.values.toList(),
            fetchNow = false,
            preloadedArtists = artistsById,
            preparedCovers = prepared,
        )
        return albums.map { album ->
            toEchoAlbum(
                album = album,
                fetchArtistImagesNow = false,
                preResolvedArtists = resolvedArtists,
                preparedCovers = prepared,
            )
        }
    }

    suspend fun toEchoArtists(artists: List<IndexedArtist>): List<Artist> {
        if (artists.isEmpty()) return emptyList()
        val artistIds = artists.map { it.id }
        val candidateCoverKeys = buildSet {
            for (artist in artists) {
                artist.coverKey?.takeIf(String::isNotBlank)?.let(::add)
            }
            addAll(artistImageService.cachedCoverKeysFor(artistIds))
        }
        val prepared = coverCache.prepareBatch(candidateCoverKeys)
        return artists.map { artist ->
            toEchoArtist(artist, fetchNow = false, preparedCovers = prepared)
        }
    }

    private suspend fun collectCoverKeysForBatch(
        tracks: Collection<IndexedTrack>,
        albums: Collection<IndexedAlbum>,
        artists: Collection<IndexedArtist>,
        artistIds: Collection<String>,
        albumIds: Collection<String>,
    ): Set<String> {
        val portraitKeys = artistImageService.cachedCoverKeysFor(artistIds)
        val onlineKeys = onlineCoverService.cachedCoverKeysFor(
            albumIds = albumIds,
            trackIds = tracks.map { it.id },
        )
        return buildSet(tracks.size + albums.size + artists.size + portraitKeys.size + onlineKeys.size) {
            for (track in tracks) track.coverKey?.takeIf(String::isNotBlank)?.let(::add)
            for (album in albums) album.coverKey?.takeIf(String::isNotBlank)?.let(::add)
            for (artist in artists) artist.coverKey?.takeIf(String::isNotBlank)?.let(::add)
            addAll(portraitKeys)
            addAll(onlineKeys)
        }
    }

    suspend fun toEchoTrack(
        track: IndexedTrack,
        fetchArtistImagesNow: Boolean = false,
    ): Track {
        val indexedAlbum = track.albumId?.let { database.getAlbum(it) }
        val allArtistRefs = buildList {
            addAll(track.artists)
            addAll(indexedAlbum?.artists ?: track.albumArtists)
        }
        val resolvedArtists = resolveEchoArtistMap(
            refs = allArtistRefs,
            fetchNow = fetchArtistImagesNow,
        )
        return buildEchoTrack(
            track = track,
            indexedAlbum = indexedAlbum,
            preResolvedAlbum = null,
            resolvedArtists = resolvedArtists,
            preparedCovers = null,
        )
    }

    private suspend fun buildEchoTrack(
        track: IndexedTrack,
        indexedAlbum: IndexedAlbum?,
        preResolvedAlbum: Album?,
        resolvedArtists: Map<String, Artist>,
        preparedCovers: OfflineCoverCache.PreparedCovers?,
    ): Track {
        val cover = resolveTrackCoverSource(
            track = track,
            indexedAlbum = indexedAlbum,
            preResolvedAlbumCover = preResolvedAlbum?.cover,
            preparedCovers = preparedCovers,
        )
        val trackArtists = track.artists.mapNotNull { resolvedArtists[it.id] }
        val album = when {
            preResolvedAlbum != null -> preResolvedAlbum
            indexedAlbum != null -> toEchoAlbum(
                album = indexedAlbum,
                fetchArtistImagesNow = false,
                preResolvedArtists = resolvedArtists,
                preparedCovers = preparedCovers,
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
        val isAdHoc = track.id.startsWith(AD_HOC_TRACK_ID_PREFIX)
        val streamLabel = buildStreamLabel(track)
        val extras = buildMap {
            put(EXTRA_TRACK_ID, track.id)
            put(EXTRA_ROOT_ID, track.rootId)
            put(EXTRA_RELATIVE_PATH, track.relativePath)
            put(EXTRA_FOLDER_PATH, track.folderPath)
            put(EXTRA_PLAY_URI, track.playUri)
            track.mimeType?.takeIf(String::isNotBlank)?.let { put(EXTRA_MIME_TYPE, it) }
            track.replayGain?.let { rg ->
                put(EXTRA_REPLAY_GAIN_JSON, settingsJson.encodeToString(ReplayGain.serializer(), rg))
            }
            track.origin?.let { origin ->
                put(EXTRA_ORIGIN_JSON, origin.encode())
                put(EXTRA_ORIGIN_EXT_ID, origin.extensionId)
                origin.extensionName?.let { put(EXTRA_ORIGIN_EXT_NAME, it) }
            }
        }
        val actions = if (isAdHoc) {
            setOf(ItemAction.Play, ItemAction.Radio)
        } else {
            setOf(ItemAction.Play, ItemAction.Like, ItemAction.Radio)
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
            actions = actions,
            extras = extras,
        )
    }

    suspend fun toEchoAlbum(
        album: IndexedAlbum,
        fetchArtistImagesNow: Boolean = false,
        preResolvedArtists: Map<String, Artist> = emptyMap(),
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): Album {
        val cover = resolveAlbumCoverSource(album, preparedCovers)
        val missingRefs = album.artists.filter { it.id !in preResolvedArtists }
        val newlyResolved = if (missingRefs.isEmpty()) {
            emptyMap()
        } else {
            resolveEchoArtistMap(
                refs = missingRefs,
                fetchNow = fetchArtistImagesNow,
                preparedCovers = preparedCovers,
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
        fetchNow: Boolean,
        preloadedArtists: Map<String, IndexedArtist>? = null,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): Map<String, Artist> {
        if (refs.isEmpty()) return emptyMap()
        val uniqueRefs = refs.distinctBy { it.id }
        val artistsById = preloadedArtists ?: if (uniqueRefs.size > 1) {
            database.getArtistsByIds(uniqueRefs.map { it.id })
        } else {
            null
        }
        if (fetchNow && uniqueRefs.size > 1) {
            return coroutineScope {
                uniqueRefs.map { ref ->
                    async { ref.id to resolveEchoArtistRef(ref, fetchNow = true, preloadedArtists = artistsById, preparedCovers = preparedCovers) }
                }.awaitAll().toMap()
            }
        }
        val resolved = LinkedHashMap<String, Artist>(uniqueRefs.size)
        for (ref in uniqueRefs) {
            resolved[ref.id] = resolveEchoArtistRef(
                ref = ref,
                fetchNow = fetchNow,
                preloadedArtists = artistsById,
                preparedCovers = preparedCovers,
            )
        }
        return resolved
    }

    private suspend fun resolveEchoArtistRef(
        ref: IndexedArtistRef,
        fetchNow: Boolean,
        preloadedArtists: Map<String, IndexedArtist>? = null,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): Artist {
        val indexed = if (preloadedArtists != null) {
            preloadedArtists[ref.id]
        } else {
            database.getArtist(ref.id)
        }
        if (indexed != null) {
            return toEchoArtist(indexed, fetchNow = fetchNow, preparedCovers = preparedCovers)
        }
        val cover = resolveArtistPortraitSource(
            artistId = ref.id,
            artistName = ref.name,
            fetchNow = fetchNow,
            preparedCovers = preparedCovers,
            localFallback = { null },
        )
        return Artist(
            id = ref.id,
            name = ref.name,
            cover = cover,
            actions = setOf(ItemAction.Play, ItemAction.Radio),
        )
    }

    suspend fun toEchoArtist(
        artist: IndexedArtist,
        fetchNow: Boolean = false,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): Artist {
        val cover = resolveArtistPortraitSource(
            artistId = artist.id,
            artistName = artist.name,
            fetchNow = fetchNow,
            preparedCovers = preparedCovers,
            localFallback = { resolveCover(artist.coverKey, artist.folderCoverUri, artist.coverRootId, preparedCovers = preparedCovers) },
        )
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

    private suspend fun resolveArtistPortraitSource(
        artistId: String,
        artistName: String,
        fetchNow: Boolean,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
        localFallback: suspend () -> ImageSource?,
    ): ImageSource? {
        if (fetchNow) {
            return artistImageService.resolveOrFetchNow(artistId, artistName) ?: localFallback()
        }
        return when (val state = artistImageService.inspectPortrait(artistId, artistName, preparedCovers)) {
            is OfflineArtistImageService.ArtistPortraitLookupState.Cached -> state.source
            OfflineArtistImageService.ArtistPortraitLookupState.Fetchable ->
                ImageSource.Custom(id = "$CUSTOM_ARTIST_IMAGE_PREFIX$artistId\t$artistName", crop = true)
            OfflineArtistImageService.ArtistPortraitLookupState.Unavailable -> localFallback()
        }
    }

    private suspend fun resolveAlbumCoverSource(
        album: IndexedAlbum,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): ImageSource? {
        resolveCover(
            coverKey = album.coverKey,
            folderCoverUri = album.folderCoverUri,
            rootId = album.coverRootId,
            sourceAlbumId = album.id,
            preparedCovers = preparedCovers,
        )?.let { return it }
        return when (
            val state = onlineCoverService.inspectAlbumCover(
                albumId = album.id,
                albumTitle = album.title,
                artistNames = album.artists.map { it.name },
                preparedCovers = preparedCovers,
            )
        ) {
            is OfflineOnlineCoverService.OnlineCoverLookupState.Cached -> state.source
            OfflineOnlineCoverService.OnlineCoverLookupState.Fetchable ->
                ImageSource.Custom(id = "$CUSTOM_ALBUM_IMAGE_PREFIX${album.id}", crop = false)
            OfflineOnlineCoverService.OnlineCoverLookupState.Unavailable -> null
        }
    }

    private suspend fun resolveTrackCoverSource(
        track: IndexedTrack,
        indexedAlbum: IndexedAlbum?,
        preResolvedAlbumCover: ImageSource? = null,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): ImageSource? {
        resolveCover(
            coverKey = track.coverKey,
            folderCoverUri = track.folderCoverUri,
            rootId = track.rootId,
            sourceTrack = track,
            preparedCovers = preparedCovers,
        )?.let { return it }
        if (indexedAlbum != null) {
            if (preResolvedAlbumCover != null &&
                (indexedAlbum.coverKey != null || indexedAlbum.folderCoverUri != null || shouldUseAlbumOnlineCoverForTrack(track, indexedAlbum))
            ) {
                return preResolvedAlbumCover
            }
            resolveCover(
                coverKey = indexedAlbum.coverKey,
                folderCoverUri = indexedAlbum.folderCoverUri,
                rootId = indexedAlbum.coverRootId,
                sourceAlbumId = indexedAlbum.id,
                preparedCovers = preparedCovers,
            )?.let { return it }
            if (shouldUseAlbumOnlineCoverForTrack(track, indexedAlbum)) {
                when (
                    val albumState = onlineCoverService.inspectAlbumCover(
                        albumId = indexedAlbum.id,
                        albumTitle = indexedAlbum.title,
                        artistNames = indexedAlbum.artists.map { it.name },
                        preparedCovers = preparedCovers,
                    )
                ) {
                    is OfflineOnlineCoverService.OnlineCoverLookupState.Cached -> return albumState.source
                    OfflineOnlineCoverService.OnlineCoverLookupState.Fetchable ->
                        return ImageSource.Custom(id = "$CUSTOM_ALBUM_IMAGE_PREFIX${indexedAlbum.id}", crop = false)
                    OfflineOnlineCoverService.OnlineCoverLookupState.Unavailable -> Unit
                }
            }
        }
        return when (
            val trackState = onlineCoverService.inspectTrackCover(
                trackId = track.id,
                trackTitle = track.title,
                artistNames = track.artists.map { it.name },
                albumTitle = track.albumTitle,
                preparedCovers = preparedCovers,
            )
        ) {
            is OfflineOnlineCoverService.OnlineCoverLookupState.Cached -> trackState.source
            OfflineOnlineCoverService.OnlineCoverLookupState.Fetchable ->
                ImageSource.Custom(id = "$CUSTOM_TRACK_IMAGE_PREFIX${track.id}", crop = false)
            OfflineOnlineCoverService.OnlineCoverLookupState.Unavailable -> null
        }
    }

    private fun shouldUseAlbumOnlineCoverForTrack(
        track: IndexedTrack,
        album: IndexedAlbum,
    ): Boolean = track.albumArtists.isNotEmpty() || album.artists.size <= MAX_ALBUM_ARTISTS_FOR_TRACK_SHARE

    /**
     * Lazily resolves [ImageSource.Custom] references emitted for uncached artist portraits,
     * album covers, and track covers.
     */
    suspend fun resolveCustomImage(id: String): ImageSource? = when {
        id.startsWith(CUSTOM_ARTIST_IMAGE_PREFIX) -> resolveCustomArtistImage(id.removePrefix(CUSTOM_ARTIST_IMAGE_PREFIX))
        id.startsWith(CUSTOM_ALBUM_IMAGE_PREFIX) -> resolveCustomAlbumImage(id.removePrefix(CUSTOM_ALBUM_IMAGE_PREFIX))
        id.startsWith(CUSTOM_TRACK_IMAGE_PREFIX) -> resolveCustomTrackImage(id.removePrefix(CUSTOM_TRACK_IMAGE_PREFIX))
        else -> null
    }

    private suspend fun resolveCustomArtistImage(rest: String): ImageSource? {
        val sep = rest.indexOf('\t')
        val artistId = if (sep >= 0) rest.substring(0, sep) else rest
        val indexed = database.getArtist(artistId)
        val artistName = indexed?.name
            ?: (if (sep >= 0) rest.substring(sep + 1) else null)?.takeIf(String::isNotBlank)
            ?: return null
        val portrait = artistImageService.resolveOrFetchNow(artistId, artistName)
        if (portrait != null) return portrait
        return indexed?.let { resolveCover(it.coverKey, it.folderCoverUri, it.coverRootId) }
    }

    private suspend fun resolveCustomAlbumImage(albumId: String): ImageSource? {
        val indexed = database.getAlbum(albumId) ?: return null
        resolveCover(indexed.coverKey, indexed.folderCoverUri, indexed.coverRootId, sourceAlbumId = indexed.id)
            ?.let { return it }
        val singleTrackFallback = if (indexed.trackCount == 1) {
            database.loadAlbumTracks(albumId).firstOrNull()?.let { track ->
                track.title to track.artists.map { it.name }
            }
        } else {
            null
        }
        return onlineCoverService.resolveOrFetchAlbumNow(
            albumId = indexed.id,
            albumTitle = indexed.title,
            artistNames = indexed.artists.map { it.name },
            singleTrackFallback = singleTrackFallback,
        )
    }

    private suspend fun resolveCustomTrackImage(trackId: String): ImageSource? {
        val indexed = database.getTrack(trackId) ?: getAdHocTrack(trackId) ?: return null
        resolveCover(indexed.coverKey, indexed.folderCoverUri, indexed.rootId, sourceTrack = indexed)
            ?.let { return it }
        val indexedAlbum = indexed.albumId?.let { database.getAlbum(it) }
        if (indexedAlbum != null) {
            resolveCover(
                indexedAlbum.coverKey,
                indexedAlbum.folderCoverUri,
                indexedAlbum.coverRootId,
                sourceAlbumId = indexedAlbum.id,
            )?.let { return it }
        }
        return onlineCoverService.resolveOrFetchTrackNow(
            trackId = indexed.id,
            trackTitle = indexed.title,
            artistNames = indexed.artists.map { it.name },
            albumTitle = indexed.albumTitle,
        )
    }

    suspend fun toEchoPlaylist(playlist: IndexedPlaylist, tracksById: Map<String, IndexedTrack>): Playlist {
        val resolvedTracks = playlist.trackIds.mapNotNull { tracksById[it] }
        val coverTrack = resolvedTracks.firstOrNull { it.coverKey != null }
            ?: resolvedTracks.firstOrNull { it.folderCoverUri != null }
        val cover = coverTrack?.let { resolveCover(it.coverKey, it.folderCoverUri, it.rootId, sourceTrack = it) }
            ?: resolvedTracks.firstOrNull()?.let { first ->
                resolveTrackCoverSource(first, first.albumId?.let { database.getAlbum(it) })
            }
        val externalSource = playlist.externalSource
        val rootLabelOverride = if (externalSource != null && _roots.value.isEmpty()) {
            database.listRoots().firstOrNull { it.id == externalSource.rootId }?.label
        } else {
            null
        }
        val extras = if (externalSource != null) {
            mapOf(
                EXTRA_PLAYLIST_EXTERNAL to "true",
                EXTRA_PLAYLIST_FORMAT to externalSource.format,
                EXTRA_PLAYLIST_PATH to externalSource.relativePath,
                EXTRA_PLAYLIST_ROOT_ID to externalSource.rootId,
            )
        } else {
            emptyMap()
        }
        return Playlist(
            id = playlist.id,
            title = playlist.title,
            subtitle = "${resolvedTracks.size} ${if (resolvedTracks.size == 1) "song" else "songs"}",
            description = formatPlaylistDescription(playlist, rootLabelOverride),
            cover = cover,
            trackCount = resolvedTracks.size.toLong(),
            durationMs = resolvedTracks.sumOf { it.durationMs ?: 0L }.takeIf { it > 0L },
            isEditable = playlist.id != LIKED_PLAYLIST_ID && !playlist.isExternal,
            isPrivate = true,
            actions = setOf(ItemAction.Play, ItemAction.Radio),
            extras = extras,
        )
    }

    internal fun formatPlaylistDescription(
        playlist: IndexedPlaylist,
        rootLabelOverride: String? = null,
    ): String? {
        val base = playlist.description?.trim()?.takeIf(String::isNotEmpty)
        val src = playlist.externalSource ?: return base
        val rootLabel = (rootLabelOverride ?: _roots.value.firstOrNull { it.id == src.rootId }?.label)
            ?.takeIf(String::isNotBlank)
        val displayPath = if (rootLabel != null) "$rootLabel/${src.relativePath}" else src.relativePath
        val externalDetail = "External .${src.format} playlist • $displayPath"
        return if (base != null) "$base\n\n$externalDetail" else externalDetail
    }

    internal suspend fun getAdHocTrack(trackId: String): IndexedTrack? = adHocLock.withLock {
        adHocTracks.remove(trackId)?.also { adHocTracks[trackId] = it }
    }

    private suspend fun putAdHocTrack(track: IndexedTrack) {
        adHocLock.withLock {
            adHocTracks.remove(track.id)
            adHocTracks[track.id] = track
            while (adHocTracks.size > MAX_AD_HOC_TRACKS) {
                val oldest = adHocTracks.keys.firstOrNull() ?: break
                adHocTracks.remove(oldest)
            }
        }
    }

    internal suspend fun snapshotAdHocCoverKeys(): Set<String> = adHocLock.withLock {
        adHocTracks.values.mapNotNullTo(hashSetOf()) { it.coverKey?.takeIf(String::isNotBlank) }
    }

    internal suspend fun resolveTrackOrAdHoc(track: Track): IndexedTrack? {
        database.getTrack(track.id)?.let { return it }
        getAdHocTrack(track.id)?.let { return it }
        if (!track.id.startsWith(AD_HOC_TRACK_ID_PREFIX)) return null
        val playUri = track.extras[EXTRA_PLAY_URI]?.takeIf(String::isNotBlank) ?: return null
        val decodedPath = decodeLocalFileUriPath(playUri) ?: return null
        return parseAndCacheAdHocFile(playUri = playUri, decodedPath = decodedPath)
    }

    /**
     * Resolves a local `file://` audio URI into a full Offline [Track], matching an already-indexed
     * library track first or parsing tags and artwork ad-hoc without adding the folder to Music Folders.
     */
    suspend fun resolveLocalFileLink(url: String): DeepLinkTarget? {
        val trimmed = url.trim()
        val decodedPath = decodeLocalFileUriPath(trimmed) ?: return null
        val fileName = decodedPath.substringAfterLast('/')
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext !in SUPPORTED_AUDIO_EXTENSIONS) return null

        ensureReadStateLoaded()

        if (database.trackCount() > 0L) {
            val matched = database.loadAllTracks().firstOrNull { candidate ->
                candidate.playUri == trimmed || decodeLocalFileUriPath(candidate.playUri) == decodedPath
            }
            if (matched != null) {
                return DeepLinkTarget.Media(toEchoTrack(matched))
            }
        }

        val parsed = parseAndCacheAdHocFile(playUri = trimmed, decodedPath = decodedPath) ?: return null
        return DeepLinkTarget.Media(toEchoTrack(parsed))
    }

    private suspend fun parseAndCacheAdHocFile(
        playUri: String,
        decodedPath: String,
    ): IndexedTrack? {
        val [parentDir, fileName] = splitLocalParentAndName(decodedPath) ?: return null
        val tempRoot = source.addRootPath(parentDir) ?: return null
        val trackId = "$AD_HOC_TRACK_ID_PREFIX${fnv1a64Hex(decodedPath)}"
        val parsed = OfflineLibraryScanner.parseAdHocAudioFile(
            source = source,
            coverCache = coverCache,
            root = tempRoot,
            fileName = fileName,
            playUri = playUri,
            trackId = trackId,
            settings = _settings.value,
        ) ?: return null
        putAdHocTrack(parsed)
        return parsed
    }

    suspend fun resolveStream(track: Track): StreamMedia {
        val indexed = database.getTrack(track.id) ?: getAdHocTrack(track.id)
        if (indexed != null) {
            return StreamMedia.LocalFile(
                uri = indexed.playUri,
                mimeType = indexed.mimeType,
                replayGain = indexed.replayGain,
            )
        }
        val fallbackUri = track.extras[EXTRA_PLAY_URI]?.takeIf(String::isNotBlank)
            ?: error("Local track not found: ${track.id}")
        val fallbackMime = track.extras[EXTRA_MIME_TYPE]?.takeIf(String::isNotBlank)
            ?: track.streamables.firstOrNull()?.mimeType
        val fallbackReplayGain = track.extras[EXTRA_REPLAY_GAIN_JSON]?.let { raw ->
            runCatchingNonCancellation {
                settingsJson.decodeFromString(ReplayGain.serializer(), raw)
            }.getOrNull()
        }
        return StreamMedia.LocalFile(
            uri = fallbackUri,
            mimeType = fallbackMime,
            replayGain = fallbackReplayGain,
        )
    }

    suspend fun loadTrackLyrics(track: Track): List<Lyrics> {
        val indexed = resolveTrackOrAdHoc(track) ?: return emptyList()
        return loadTrackLyricsForIndexed(indexed)
    }

    suspend fun loadTrackLyrics(trackId: String): List<Lyrics> {
        val track = database.getTrack(trackId) ?: getAdHocTrack(trackId) ?: return emptyList()
        return loadTrackLyricsForIndexed(track)
    }

    private suspend fun loadTrackLyricsForIndexed(track: IndexedTrack): List<Lyrics> {
        val results = mutableListOf<Lyrics>()

        if (_settings.value.readSidecarLyrics && track.sidecarLrcPath != null && track.sidecarLrcUri != null) {
            val lrcText = source.readTextFile(track.rootId, track.sidecarLrcPath, track.sidecarLrcUri)
            LrcParser.parse(lrcText)?.let { content ->
                results += Lyrics(
                    id = "lrc:${track.id}",
                    title = track.title,
                    subtitle = "Local .lrc file",
                    content = content,
                    source = "Local .lrc",
                )
            }
        }
        if (track.hasEmbeddedLyrics) {
            loadEmbeddedLyricsForTrack(track)?.let { content ->
                results += Lyrics(
                    id = "embedded:${track.id}",
                    title = track.title,
                    subtitle = "Embedded tag lyrics",
                    content = content,
                    source = "Embedded",
                )
            }
        }
        return results
    }

    private suspend fun loadEmbeddedLyricsForTrack(track: IndexedTrack): Lyrics.Content? {
        val randomAccess = source.openRandomAccessByPath(track.rootId, track.relativePath, track.playUri)
            ?: return null
        val parsed = try {
            AudioMetadataParser.parse(randomAccess, track.relativePath.substringAfterLast('/'), track.mimeType)
        } finally {
            try {
                randomAccess.close()
            } catch (_: Throwable) {
            }
        }
        return parsed.embeddedLyrics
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
        source.setWatchedRoots(emptyList())
        database.close()
    }

    companion object {
        const val KEY_SETTINGS_JSON: String = "offline_settings_v1"
        const val KEY_PARSER_VERSION: String = "offline_parser_version"
        const val KEY_EXTERNAL_PLAYLIST_SCAN_VERSION: String = "offline_external_playlist_scan_version"
        const val EXTERNAL_PLAYLIST_SCAN_VERSION: Int = 1
        const val ORIGIN_LOCAL_ONLY: String = "__local_only__"
        const val EXTRA_PLAYLIST_EXTERNAL: String = "offline_external_playlist"
        const val EXTRA_PLAYLIST_FORMAT: String = "offline_external_playlist_format"
        const val EXTRA_PLAYLIST_PATH: String = "offline_external_playlist_path"
        const val EXTRA_PLAYLIST_ROOT_ID: String = "offline_external_playlist_root_id"
        const val EXTRA_TRACK_ID: String = "offline_track_id"
        const val EXTRA_ROOT_ID: String = "offline_root_id"
        const val EXTRA_RELATIVE_PATH: String = "offline_relative_path"
        const val EXTRA_FOLDER_PATH: String = "offline_folder_path"
        const val EXTRA_PLAY_URI: String = "offline_play_uri"
        const val EXTRA_MIME_TYPE: String = "offline_mime_type"
        const val EXTRA_REPLAY_GAIN_JSON: String = "offline_replay_gain_json"
        const val EXTRA_ORIGIN_JSON: String = "offline_origin_json"
        const val EXTRA_ORIGIN_EXT_ID: String = "offline_origin_ext_id"
        const val EXTRA_ORIGIN_EXT_NAME: String = "offline_origin_ext_name"
        internal const val AD_HOC_TRACK_ID_PREFIX: String = "ext_file_"
        internal const val CUSTOM_ARTIST_IMAGE_PREFIX: String = "artist:"
        internal const val CUSTOM_ALBUM_IMAGE_PREFIX: String = "album:"
        internal const val CUSTOM_TRACK_IMAGE_PREFIX: String = "track:"
        private const val MAX_AD_HOC_TRACKS: Int = 64
        private const val MAX_ALBUM_ARTISTS_FOR_TRACK_SHARE: Int = 3
        private const val WATCH_POLL_MIN_INTERVAL_MS: Long = 1_500L
        private const val COVER_RECOVERY_WINDOW_MS: Long = 2_000L
        private const val MAX_SYNC_COVER_RECOVERIES_PER_WINDOW: Int = 10
        private const val FAILED_COVER_RECOVERY_COOLDOWN_MS: Long = 30_000L
        private const val MAX_FAILED_COVER_RECOVERY_ENTRIES: Int = 256

        internal fun decodeLocalFileUriPath(rawUri: String): String? {
            if (!rawUri.startsWith("file://", ignoreCase = true)) return null
            val raw = rawUri.substring("file://".length)
            val decoded = percentDecodeUtf8Strict(raw).replace('\\', '/')
            if (decoded.isEmpty() || '\u0000' in decoded) return null
            val path = when {
                decoded.length >= 3 && decoded[0] == '/' && isAsciiLetter(decoded[1]) && decoded[2] == ':' ->
                    decoded.substring(1)
                decoded[0] == '/' -> decoded
                decoded.startsWith("localhost/", ignoreCase = true) -> {
                    val afterHost = decoded.substring("localhost".length)
                    if (afterHost.length >= 3 && isAsciiLetter(afterHost[1]) && afterHost[2] == ':') {
                        afterHost.substring(1)
                    } else {
                        afterHost
                    }
                }
                else -> return null
            }
            return path.trimEnd('/').takeIf { it.isNotEmpty() }
        }

        private fun splitLocalParentAndName(decodedPath: String): Pair<String, String>? {
            val slash = decodedPath.lastIndexOf('/')
            if (slash < 0) return null
            val fileName = decodedPath.substring(slash + 1)
            if (fileName.isEmpty() || fileName == "." || fileName == "..") return null
            val parent = when {
                slash == 0 -> "/"
                slash == 2 && isAsciiLetter(decodedPath[0]) && decodedPath[1] == ':' ->
                    decodedPath.substring(0, 3)
                else -> decodedPath.substring(0, slash)
            }
            return parent to fileName
        }

        private fun isAsciiLetter(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z'

        private fun percentDecodeUtf8Strict(input: String): String {
            if ('%' !in input) return input
            val out = ArrayList<Byte>(input.length)
            var i = 0
            while (i < input.length) {
                if (input[i] == '%' && i + 2 < input.length) {
                    val hi = hexDigit(input[i + 1])
                    val lo = hexDigit(input[i + 2])
                    if (hi >= 0 && lo >= 0) {
                        out += ((hi shl 4) or lo).toByte()
                        i += 3
                        continue
                    }
                }
                val start = i
                i++
                while (i < input.length && input[i] != '%') i++
                for (b in input.encodeToByteArray(startIndex = start, endIndex = i)) {
                    out += b
                }
            }
            return ByteArray(out.size) { out[it] }.decodeToString()
        }

        private fun hexDigit(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }
    }
}

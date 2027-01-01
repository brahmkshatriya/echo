package dev.brahmkshatriya.echo.offline.scanner

import dev.brahmkshatriya.echo.models.EchoFileScanChunk
import dev.brahmkshatriya.echo.offline.ExternalPlaylistSource
import dev.brahmkshatriya.echo.offline.IndexedAlbum
import dev.brahmkshatriya.echo.offline.IndexedArtist
import dev.brahmkshatriya.echo.offline.IndexedPlaylist
import dev.brahmkshatriya.echo.offline.IndexedTrack
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.OfflineLibraryController
import dev.brahmkshatriya.echo.offline.OfflineScanState
import dev.brahmkshatriya.echo.offline.OfflineSettings
import dev.brahmkshatriya.echo.offline.audio.AudioMetadata
import dev.brahmkshatriya.echo.offline.audio.AudioMetadataParser
import dev.brahmkshatriya.echo.offline.audio.M3uPlaylistParser
import dev.brahmkshatriya.echo.offline.audio.M3uTrackResolver
import dev.brahmkshatriya.echo.offline.audio.RandomAccessSource
import dev.brahmkshatriya.echo.offline.audio.fnv1a64Hex
import dev.brahmkshatriya.echo.offline.normalizeSortKey
import dev.brahmkshatriya.echo.offline.source.LocalMusicSource
import dev.brahmkshatriya.echo.offline.source.ScannedFileEntry
import dev.brahmkshatriya.echo.offline.source.isPlaylistFileName
import dev.brahmkshatriya.echo.offline.source.pathWithoutExtension
import dev.brahmkshatriya.echo.offline.source.scoreCoverFile
import dev.brahmkshatriya.echo.offline.source.toScannedFileEntry
import dev.brahmkshatriya.echo.offline.storage.OfflineCoverCache
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Incremental local library scanner backed by [LocalMusicSource] (`EchoFiles`).
 *
 * Supports both non-blocking stepped scans (`startScanAsync` + `stepScanAsync` with bounded
 * discovery/parse batches so NanoWasm RPCs stay fast and responsive) and full scans (`scanAll`).
 */
class OfflineLibraryScanner(
    private val database: OfflineDatabase,
    private val coverCache: OfflineCoverCache,
    private val source: LocalMusicSource,
    private val extraActiveCoverKeys: suspend () -> Set<String> = { emptySet() },
) {
    private class PendingScanItem(
        val root: MusicRoot,
        val entry: ScannedFileEntry,
        val sidecarLrc: ScannedFileEntry?,
        val folderCover: ScannedFileEntry?,
    )

    private class RootDiscoveryAccumulator {
        val audioFiles: MutableList<ScannedFileEntry> = mutableListOf()
        val sidecarLyrics: LinkedHashMap<String, ScannedFileEntry> = linkedMapOf()
        val playlistFiles: MutableList<ScannedFileEntry> = mutableListOf()
        val folderCovers: LinkedHashMap<String, Pair<Int, ScannedFileEntry>> = linkedMapOf()

        fun addChunk(chunk: EchoFileScanChunk) {
            for (raw in chunk.files) {
                audioFiles += raw.toScannedFileEntry()
            }
            for (raw in chunk.lyricFiles) {
                val entry = raw.toScannedFileEntry()
                if (isPlaylistFileName(entry.fileName)) {
                    playlistFiles += entry
                } else {
                    sidecarLyrics[pathWithoutExtension(entry.relativePath).lowercase()] = entry
                }
            }
            for (raw in chunk.coverFiles) {
                val entry = raw.toScannedFileEntry()
                val score = scoreCoverFile(entry.fileName)
                val dirKey = entry.parentRelativeDir.lowercase()
                val existing = folderCovers[dirKey]
                if (existing == null || score > existing.first) {
                    folderCovers[dirKey] = score to entry
                }
            }
        }
    }

    private class ActiveScanSession(
        val settings: OfflineSettings,
        val forceReparse: Boolean,
        val startedAt: Long,
        val roots: List<MusicRoot>,
        val rootsById: Map<String, MusicRoot>,
        val existingById: Map<String, IndexedTrack>,
        val existingCoverKeys: MutableSet<String>,
        val folderKeywords: List<String>,
        val normalizerConfig: CompiledNormalizerConfig,
        val notifyEvenIfUnchanged: Boolean,
        val wasResumedFromIncompleteScan: Boolean,
        val dbParserVersion: Int,
    ) {
        val remainingRoots: ArrayDeque<MusicRoot> = ArrayDeque(roots)
        var currentRoot: MusicRoot? = null
        var currentSessionId: String? = null
        val discoveredByRoot: LinkedHashMap<String, RootDiscoveryAccumulator> = linkedMapOf()
        val discoveredPlaylists: MutableList<Pair<MusicRoot, ScannedFileEntry>> = mutableListOf()
        val keptTracks: LinkedHashMap<String, IndexedTrack> = linkedMapOf()
        val upsertedTracks: MutableList<IndexedTrack> = mutableListOf()
        val completedRootIds: HashSet<String> = hashSetOf()
        val partialRootIds: HashSet<String> = hashSetOf()
        val failedRootIds: HashSet<String> = hashSetOf()
        val pendingQueue: ArrayDeque<PendingScanItem> = ArrayDeque()
        var flushedAnyTracks: Boolean = false
        var discoveryCompleted: Boolean = false
        var totalDiscovered: Int = 0
        var processed: Int = 0
    }

    data class ScanStepResult(
        val completed: Boolean,
        val catalogChanged: Boolean,
        val notifyEvenIfUnchanged: Boolean,
    )

    private val scanLock = Mutex()
    private val _state = MutableStateFlow(OfflineScanState())
    val state: StateFlow<OfflineScanState> = _state.asStateFlow()

    private var activeSession: ActiveScanSession? = null

    val hasActiveScan: Boolean
        get() = activeSession != null

    /** Serializes root mutations with active scans so deletions cannot race with catalog writes. */
    suspend fun <T> withExclusiveLock(block: suspend () -> T): T = scanLock.withLock {
        activeSession?.let { old ->
            closeCurrentRootSessionLocked(old)
            activeSession = null
        }
        if (_state.value.isScanning) {
            _state.value = _state.value.copy(isScanning = false)
        }
        block()
    }

    /** Flushes any buffered newly-parsed tracks to persistent storage without ending the scan. */
    suspend fun flushPendingUpserts() = scanLock.withLock {
        val session = activeSession ?: return@withLock
        if (session.upsertedTracks.isNotEmpty()) {
            database.upsertScannedTracks(session.upsertedTracks.toList())
            session.upsertedTracks.clear()
            session.flushedAnyTracks = true
        }
    }

    /**
     * Initiates an incremental scan session across all enabled roots.
     * Returns `true` if a scan session is active and needs stepping via [stepScanAsync],
     * or `false` if the scan completed immediately (e.g. zero enabled roots).
     */
    suspend fun startScanAsync(
        settings: OfflineSettings,
        forceReparse: Boolean = false,
        notifyEvenIfUnchanged: Boolean = true,
        onScanStarted: suspend () -> Unit = {},
        onProgress: suspend (OfflineScanState) -> Unit = {},
    ): Boolean = scanLock.withLock {
        startScanLocked(settings, forceReparse, notifyEvenIfUnchanged, onScanStarted, onProgress)
    }

    /**
     * Advances an active scan by polling host file chunks or parsing at most [maxFilesPerStep]
     * new/modified files so each host→guest RPC completes quickly.
     */
    suspend fun stepScanAsync(
        maxFilesPerStep: Int = DEFAULT_STEP_PARSE_LIMIT,
        onProgress: suspend (OfflineScanState) -> Unit = {},
    ): ScanStepResult = scanLock.withLock {
        stepScanLocked(maxFilesPerStep, onProgress)
    }

    /**
     * Scans all accessible enabled roots incrementally until complete.
     * Returns `true` if the catalog changed.
     */
    suspend fun scanAll(
        settings: OfflineSettings,
        forceReparse: Boolean = false,
        onScanStarted: suspend () -> Unit = {},
        onProgress: suspend (OfflineScanState) -> Unit = {},
    ): Boolean {
        val started = startScanAsync(
            settings = settings,
            forceReparse = forceReparse,
            notifyEvenIfUnchanged = true,
            onScanStarted = onScanStarted,
            onProgress = onProgress,
        )
        if (!started) return false

        while (true) {
            currentCoroutineContext().ensureActive()
            val step = stepScanAsync(maxFilesPerStep = DEFAULT_STEP_PARSE_LIMIT, onProgress = onProgress)
            if (step.completed) return step.catalogChanged
        }
    }

    private suspend fun startScanLocked(
        settings: OfflineSettings,
        forceReparse: Boolean,
        notifyEvenIfUnchanged: Boolean,
        onScanStarted: suspend () -> Unit,
        onProgress: suspend (OfflineScanState) -> Unit,
    ): Boolean {
        activeSession?.let { previous ->
            closeCurrentRootSessionLocked(previous)
            activeSession = null
        }
        val startedAt = offlineNowMs()
        val roots = database.listRoots().filter { it.enabled }
        if (roots.isEmpty()) {
            handleEmptyRootsLocked(onProgress)
            return false
        }

        val wasResumed = database.getMeta(KEY_SCAN_IN_PROGRESS) == "1"
        val dbParserVersion = database.getMeta(OfflineLibraryController.KEY_PARSER_VERSION)?.toIntOrNull() ?: 0
        database.putMeta(KEY_SCAN_IN_PROGRESS, "1")

        val existingById = database.loadTracksById()
        val existingCoverKeys = coverCache.listExistingKeys().toHashSet()
        activeSession = ActiveScanSession(
            settings = settings,
            forceReparse = forceReparse,
            startedAt = startedAt,
            roots = roots,
            rootsById = roots.associateBy { it.id },
            existingById = existingById,
            existingCoverKeys = existingCoverKeys,
            folderKeywords = parseFolderKeywords(settings),
            normalizerConfig = OfflineMetadataNormalizer.compileConfig(settings),
            notifyEvenIfUnchanged = notifyEvenIfUnchanged,
            wasResumedFromIncompleteScan = wasResumed,
            dbParserVersion = dbParserVersion,
        )
        _state.value = OfflineScanState(
            isScanning = true,
            discoveredFiles = 0,
            currentRootLabel = roots.first().label,
            totalFiles = 0,
        )
        onScanStarted()
        onProgress(_state.value)
        return true
    }

    private suspend fun handleEmptyRootsLocked(
        onProgress: suspend (OfflineScanState) -> Unit,
    ): Boolean {
        activeSession = null
        val existing = database.loadAllTracks()
        val externalPlaylistIds = database.listPlaylists()
            .filter { it.isExternal }
            .map { it.id }
        if (existing.isNotEmpty()) {
            database.replaceIndexedCatalog(
                upsertedTracks = emptyList(),
                removedTrackIds = existing.map { it.id },
                albums = emptyList(),
                artists = emptyList(),
            )
            val activeCoverKeys = extraActiveCoverKeys()
            runCatchingNonCancellation { coverCache.pruneOrphans(activeCoverKeys) }
        }
        if (externalPlaylistIds.isNotEmpty()) {
            database.syncExternalPlaylists(emptyList(), externalPlaylistIds)
        }
        database.putMeta(KEY_SCAN_IN_PROGRESS, "0")
        _state.value = OfflineScanState(lastCompletedAtMs = offlineNowMs())
        onProgress(_state.value)
        return existing.isNotEmpty() || externalPlaylistIds.isNotEmpty()
    }

    private suspend fun stepScanLocked(
        maxFilesPerStep: Int,
        onProgress: suspend (OfflineScanState) -> Unit,
    ): ScanStepResult {
        val session = activeSession ?: return ScanStepResult(
            completed = false,
            catalogChanged = false,
            notifyEvenIfUnchanged = false,
        )
        return try {
            if (!session.discoveryCompleted) {
                val ready = advanceDiscoveryStepLocked(session, onProgress)
                if (!ready || session.totalDiscovered > 0) {
                    return ScanStepResult(
                        completed = false,
                        catalogChanged = false,
                        notifyEvenIfUnchanged = session.notifyEvenIfUnchanged,
                    )
                }
            }
            processSessionBatchLocked(session, maxFilesPerStep, onProgress)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                flushBufferedUpsertsBestEffort(session)
                closeCurrentRootSessionLocked(session)
            }
            activeSession = null
            _state.value = _state.value.copy(isScanning = false)
            onProgress(_state.value)
            throw cancelled
        } catch (error: Throwable) {
            flushBufferedUpsertsBestEffort(session)
            closeCurrentRootSessionLocked(session)
            activeSession = null
            _state.value = _state.value.copy(
                isScanning = false,
                lastError = error.message ?: "Scan failed",
            )
            onProgress(_state.value)
            ScanStepResult(
                completed = true,
                catalogChanged = false,
                notifyEvenIfUnchanged = session.notifyEvenIfUnchanged,
            )
        }
    }

    private suspend fun advanceDiscoveryStepLocked(
        session: ActiveScanSession,
        onProgress: suspend (OfflineScanState) -> Unit,
    ): Boolean {
        val stepStartMs = offlineNowMs()
        var chunksPolled = 0
        while (chunksPolled < MAX_DISCOVERY_CHUNKS_PER_STEP) {
            currentCoroutineContext().ensureActive()
            if (chunksPolled > 0 && offlineNowMs() - stepStartMs >= MAX_DISCOVERY_STEP_MS) break
            if (session.currentSessionId == null && !openNextRootSessionLocked(session)) {
                finishDiscoveryLocked(session, onProgress)
                return true
            }
            val root = session.currentRoot ?: continue
            val sid = session.currentSessionId ?: continue
            pollSingleDiscoveryChunkLocked(session, root, sid)
            chunksPolled++
            val nextState = _state.value.copy(
                isScanning = true,
                discoveredFiles = session.totalDiscovered,
                currentRootLabel = root.label,
                totalFiles = 0,
            )
            _state.value = nextState
            onProgress(nextState)
        }
        return false
    }

    private suspend fun openNextRootSessionLocked(session: ActiveScanSession): Boolean {
        while (session.remainingRoots.isNotEmpty()) {
            val nextRoot = session.remainingRoots.removeFirst()
            val sid = try {
                source.startScan(
                    root = nextRoot,
                    ignoreNomedia = session.settings.ignoreNomedia,
                    includePlaylists = session.settings.importM3uPlaylists,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                session.failedRootIds += nextRoot.id
                continue
            }
            session.currentRoot = nextRoot
            session.currentSessionId = sid
            return true
        }
        return false
    }

    private suspend fun pollSingleDiscoveryChunkLocked(
        session: ActiveScanSession,
        root: MusicRoot,
        sid: String,
    ) {
        val chunk = try {
            source.pollScanChunk(sid, maxEntries = SCAN_CHUNK_LIMIT)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            markRootIncompleteOrFailed(session, root.id)
            closeCurrentRootSessionLocked(session)
            return
        }
        val acc = session.discoveredByRoot.getOrPut(root.id) { RootDiscoveryAccumulator() }
        acc.addChunk(chunk)
        session.totalDiscovered += chunk.files.size
        when {
            !chunk.rootError.isNullOrBlank() -> {
                markRootIncompleteOrFailed(session, root.id)
                closeCurrentRootSessionLocked(session)
            }
            chunk.done -> {
                session.completedRootIds += root.id
                closeCurrentRootSessionLocked(session)
            }
        }
    }

    private fun markRootIncompleteOrFailed(session: ActiveScanSession, rootId: String) {
        val acc = session.discoveredByRoot[rootId]
        if (acc != null && acc.audioFiles.isNotEmpty()) {
            session.partialRootIds += rootId
        } else {
            session.failedRootIds += rootId
        }
    }

    private suspend fun closeCurrentRootSessionLocked(session: ActiveScanSession) {
        val sid = session.currentSessionId
        session.currentSessionId = null
        session.currentRoot = null
        if (sid != null) {
            source.finishScan(sid)
        }
    }

    private suspend fun finishDiscoveryLocked(
        session: ActiveScanSession,
        onProgress: suspend (OfflineScanState) -> Unit,
    ) {
        for ([rootId, acc] in session.discoveredByRoot) {
            val root = session.rootsById[rootId] ?: continue
            for (entry in acc.audioFiles) {
                val lrc = acc.sidecarLyrics[pathWithoutExtension(entry.relativePath).lowercase()]
                val cover = acc.folderCovers[entry.parentRelativeDir.lowercase()]?.second
                session.pendingQueue.addLast(PendingScanItem(root, entry, lrc, cover))
            }
            for (playlistEntry in acc.playlistFiles) {
                val folderPath = buildFolderPath(root, playlistEntry.parentRelativeDir)
                if (!isExcludedFolder(folderPath, session.settings, session.folderKeywords)) {
                    session.discoveredPlaylists += root to playlistEntry
                }
            }
        }
        session.discoveredByRoot.clear()
        session.totalDiscovered = session.pendingQueue.size
        session.discoveryCompleted = true
        val discoveredState = _state.value.copy(
            isScanning = true,
            discoveredFiles = session.totalDiscovered,
            totalFiles = session.totalDiscovered,
            currentFileName = session.pendingQueue.firstOrNull()?.entry?.fileName,
        )
        _state.value = discoveredState
        onProgress(discoveredState)
    }

    private suspend fun flushBufferedUpsertsBestEffort(session: ActiveScanSession) {
        if (session.upsertedTracks.isEmpty()) return
        runCatchingNonCancellation {
            database.upsertScannedTracks(session.upsertedTracks.toList())
            session.upsertedTracks.clear()
            session.flushedAnyTracks = true
        }
    }

    private suspend fun processSessionBatchLocked(
        session: ActiveScanSession,
        maxFilesPerStep: Int,
        onProgress: suspend (OfflineScanState) -> Unit,
    ): ScanStepResult {
        val parseBudget = maxFilesPerStep.coerceAtLeast(1)
        val checkBudget = parseBudget * 8
        val stepStartMs = offlineNowMs()
        var parsedInStep = 0
        var checkedInStep = 0
        var lastRootLabel = _state.value.currentRootLabel
        var lastFileName = _state.value.currentFileName

        while (parsedInStep < parseBudget && checkedInStep < checkBudget) {
            if (session.pendingQueue.isEmpty()) break
            if (checkedInStep > 0 && offlineNowMs() - stepStartMs >= MAX_STEP_DURATION_MS) break
            if (checkedInStep % 8 == 0) currentCoroutineContext().ensureActive()
            val item = session.pendingQueue.removeFirst()
            lastRootLabel = item.root.label
            lastFileName = item.entry.fileName
            val didParse = processScannedEntry(
                root = item.root,
                entry = item.entry,
                lrcEntry = item.sidecarLrc,
                folderCover = item.folderCover,
                existingById = session.existingById,
                existingCoverKeys = session.existingCoverKeys,
                folderKeywords = session.folderKeywords,
                settings = session.settings,
                forceReparse = session.forceReparse,
                dbParserVersion = session.dbParserVersion,
                normalizerConfig = session.normalizerConfig,
                startedAt = session.startedAt,
                keptTracks = session.keptTracks,
                upsertedTracks = session.upsertedTracks,
            )
            if (didParse) parsedInStep++
            checkedInStep++
            session.processed++
        }

        if (session.pendingQueue.isNotEmpty()) {
            if (session.upsertedTracks.size >= FLUSH_TRACK_BATCH_SIZE) {
                database.upsertScannedTracks(session.upsertedTracks.toList())
                session.upsertedTracks.clear()
                session.flushedAnyTracks = true
            }
            val next = _state.value.copy(
                isScanning = true,
                discoveredFiles = session.totalDiscovered,
                scannedFiles = session.processed,
                totalFiles = session.totalDiscovered,
                indexedTracks = session.keptTracks.size,
                currentRootLabel = lastRootLabel,
                currentFileName = lastFileName,
            )
            _state.value = next
            onProgress(next)
            return ScanStepResult(
                completed = false,
                catalogChanged = false,
                notifyEvenIfUnchanged = session.notifyEvenIfUnchanged,
            )
        }

        val catalogChanged = finalizeScanLocked(session, onProgress)
        return ScanStepResult(
            completed = true,
            catalogChanged = catalogChanged,
            notifyEvenIfUnchanged = session.notifyEvenIfUnchanged,
        )
    }

    private suspend fun finalizeScanLocked(
        session: ActiveScanSession,
        onProgress: suspend (OfflineScanState) -> Unit,
    ): Boolean {
        val enabledRootIds = session.roots.mapTo(hashSetOf()) { it.id }
        // Only prune missing files for enabled roots that walked completely with zero errors (E3).
        val prunableRootIds = session.completedRootIds - session.partialRootIds - session.failedRootIds

        for ([id, track] in session.existingById) {
            val isUnprunableEnabledRoot = track.rootId in enabledRootIds && track.rootId !in prunableRootIds
            if (isUnprunableEnabledRoot && id !in session.keptTracks) {
                session.keptTracks[id] = track
            }
        }
        val removedIds = session.existingById.keys.filter { it !in session.keptTracks.keys }
        val validUpserts = session.upsertedTracks.filter { it.id in session.keptTracks }
        val hasAnyAlbum = session.keptTracks.values.any { it.albumId != null }
        val hasAnyArtist = session.keptTracks.values.any { it.artists.isNotEmpty() || it.albumArtists.isNotEmpty() }
        val missingAggregates = (hasAnyAlbum && database.albumCount() == 0L) ||
            (hasAnyArtist && database.artistCount() == 0L)
        val tracksChanged = validUpserts.isNotEmpty() ||
            session.flushedAnyTracks ||
            removedIds.isNotEmpty() ||
            session.forceReparse ||
            session.wasResumedFromIncompleteScan ||
            missingAggregates

        if (tracksChanged) {
            val (albums, artists) = materializeAggregates(session.keptTracks.values.toList())
            database.replaceIndexedCatalog(
                upsertedTracks = validUpserts,
                removedTrackIds = removedIds,
                albums = albums,
                artists = artists,
            )
        }
        val playlistsChanged = syncExternalPlaylistsLocked(
            session = session,
            enabledRootIds = enabledRootIds,
            prunableRootIds = prunableRootIds,
            tracksChanged = tracksChanged,
        )
        val catalogChanged = tracksChanged || playlistsChanged
        val completedAt = offlineNowMs()
        for (rootId in prunableRootIds) {
            database.updateRootScanTimestamp(rootId, completedAt)
        }
        val allRootsClean = session.failedRootIds.isEmpty() &&
            session.partialRootIds.isEmpty() &&
            prunableRootIds.containsAll(enabledRootIds)
        if (allRootsClean) {
            pruneOrphanCoversLocked(session.keptTracks.values)
        }
        database.putMeta(KEY_SCAN_IN_PROGRESS, "0")
        closeCurrentRootSessionLocked(session)
        activeSession = null
        val scanError = if (session.failedRootIds.isNotEmpty()) {
            val count = session.failedRootIds.size
            if (count == 1) "Could not read 1 music folder" else "Could not read $count music folders"
        } else {
            null
        }
        _state.value = OfflineScanState(
            isScanning = false,
            discoveredFiles = session.totalDiscovered,
            scannedFiles = session.processed,
            totalFiles = session.totalDiscovered,
            indexedTracks = session.keptTracks.size,
            lastCompletedAtMs = completedAt,
            lastError = scanError,
        )
        onProgress(_state.value)
        return catalogChanged
    }

    private suspend fun syncExternalPlaylistsLocked(
        session: ActiveScanSession,
        enabledRootIds: Set<String>,
        prunableRootIds: Set<String>,
        tracksChanged: Boolean,
    ): Boolean {
        val existingExternal = database.listPlaylists()
            .filter { it.isExternal }
            .associateBy { it.id }

        if (!session.settings.importM3uPlaylists) {
            if (existingExternal.isEmpty()) return false
            database.syncExternalPlaylists(emptyList(), existingExternal.keys.toList())
            return true
        }

        val seenIds = hashSetOf<String>()
        val upserted = mutableListOf<IndexedPlaylist>()
        var resolver: M3uTrackResolver? = null

        for ([root, entry] in session.discoveredPlaylists) {
            currentCoroutineContext().ensureActive()
            val playlistId = stableExternalPlaylistId(root.id, entry.relativePath)
            val existing = existingExternal[playlistId]
            val prevSource = existing?.externalSource
            val canReuseUnchanged = existing != null &&
                prevSource != null &&
                !session.forceReparse &&
                !tracksChanged &&
                entry.mtimeMs > 0L &&
                prevSource.mtimeMs == entry.mtimeMs &&
                prevSource.fileSize == entry.sizeBytes

            if (canReuseUnchanged) {
                seenIds += playlistId
                if (prevSource.uri != entry.playUri) {
                    upserted += existing.copy(externalSource = prevSource.copy(uri = entry.playUri))
                }
                continue
            }

            val rawText = source.readTextFile(entry.rootId, entry.relativePath, entry.playUri)
            if (rawText == null) {
                if (existing != null) seenIds += playlistId
                continue
            }
            val parsed = M3uPlaylistParser.parse(rawText)
            val activeResolver = resolver ?: M3uTrackResolver(
                tracks = session.keptTracks.values,
                rootsById = session.rootsById,
            ).also { resolver = it }
            val resolvedTrackIds = activeResolver.resolveTrackIds(
                parsed = parsed,
                playlistRootId = root.id,
                playlistParentDir = entry.parentRelativeDir,
            )
            if (resolvedTrackIds.isEmpty()) continue

            val candidate = buildExternalPlaylist(
                playlistId = playlistId,
                root = root,
                entry = entry,
                parsedTitle = parsed.title,
                trackIds = resolvedTrackIds,
                existing = existing,
                nowMs = session.startedAt,
            )
            seenIds += playlistId
            if (candidate != existing) {
                upserted += candidate
            }
        }

        val removedIds = existingExternal.values
            .filter { pl ->
                pl.id !in seenIds &&
                    (pl.externalSource?.rootId in prunableRootIds || pl.externalSource?.rootId !in enabledRootIds)
            }
            .map { it.id }

        if (upserted.isEmpty() && removedIds.isEmpty()) return false
        database.syncExternalPlaylists(upserted = upserted, removedIds = removedIds)
        return true
    }

    private fun buildExternalPlaylist(
        playlistId: String,
        root: MusicRoot,
        entry: ScannedFileEntry,
        parsedTitle: String?,
        trackIds: List<String>,
        existing: IndexedPlaylist?,
        nowMs: Long,
    ): IndexedPlaylist {
        val fallbackTitle = entry.fileName.substringBeforeLast('.', entry.fileName).trim()
        val title = parsedTitle?.takeIf(String::isNotBlank)
            ?: fallbackTitle.ifEmpty { "Untitled Playlist" }
        val format = entry.fileName.substringAfterLast('.', "m3u").lowercase()
        val timestamp = entry.mtimeMs.takeIf { it > 0L } ?: nowMs
        return IndexedPlaylist(
            id = playlistId,
            title = title,
            description = null,
            createdAtMs = existing?.createdAtMs ?: timestamp,
            updatedAtMs = timestamp,
            trackIds = trackIds,
            externalSource = ExternalPlaylistSource(
                rootId = root.id,
                relativePath = entry.relativePath,
                uri = entry.playUri,
                format = format,
                mtimeMs = entry.mtimeMs,
                fileSize = entry.sizeBytes,
            ),
        )
    }

    private fun stableExternalPlaylistId(rootId: String, relativePath: String): String =
        "m3u_${fnv1a64Hex("$rootId\u0000${relativePath.lowercase()}")}"

    private suspend fun pruneOrphanCoversLocked(keptTracks: Collection<IndexedTrack>) {
        val activeCoverKeys = hashSetOf<String>()
        for (track in keptTracks) {
            track.coverKey?.let { activeCoverKeys += it }
        }
        activeCoverKeys.addAll(extraActiveCoverKeys())
        runCatchingNonCancellation { coverCache.pruneOrphans(activeCoverKeys) }
    }

    /** Returns `true` when the file was opened and parsed (versus fast-path reused). */
    private suspend fun processScannedEntry(
        root: MusicRoot,
        entry: ScannedFileEntry,
        lrcEntry: ScannedFileEntry?,
        folderCover: ScannedFileEntry?,
        existingById: Map<String, IndexedTrack>,
        existingCoverKeys: MutableSet<String>,
        folderKeywords: List<String>,
        settings: OfflineSettings,
        forceReparse: Boolean,
        dbParserVersion: Int,
        normalizerConfig: CompiledNormalizerConfig,
        startedAt: Long,
        keptTracks: MutableMap<String, IndexedTrack>,
        upsertedTracks: MutableList<IndexedTrack>,
    ): Boolean {
        val folderPath = buildFolderPath(root, entry.parentRelativeDir)
        if (isExcludedFolder(folderPath, settings, folderKeywords)) return false

        val trackId = stableTrackId(root.id, entry.relativePath)
        val existing = existingById[trackId]

        val reusableExisting = existing?.takeIf {
            val effectiveVersion = if (it.parserVersion > 0) it.parserVersion else dbParserVersion
            !forceReparse &&
                effectiveVersion >= OfflineMetadataNormalizer.METADATA_PARSER_VERSION &&
                it.fileSize == entry.sizeBytes &&
                it.mtimeMs == entry.mtimeMs &&
                (it.coverKey == null || it.coverKey in existingCoverKeys)
        }

        val didParse: Boolean
        val track = if (reusableExisting != null) {
            didParse = false
            val updated = reusableExisting.copy(
                playUri = entry.playUri,
                folderPath = folderPath,
                folderCoverUri = folderCover?.playUri,
                sidecarLrcPath = lrcEntry?.relativePath,
                sidecarLrcUri = lrcEntry?.playUri,
            )
            if (updated != reusableExisting && passesDurationFilter(updated, settings.minDurationSeconds)) {
                upsertedTracks += updated
            }
            updated
        } else {
            didParse = true
            val parsed = parseAudioEntry(
                entry = entry,
                folderPath = folderPath,
                trackId = trackId,
                lrcEntry = lrcEntry,
                folderCoverUri = folderCover?.playUri,
                existingAddedAt = existing?.addedAtMs,
                settings = settings,
                normalizerConfig = normalizerConfig,
                nowMs = startedAt,
            )
            if (parsed != null) {
                parsed.coverKey?.let { existingCoverKeys += it }
                if (passesDurationFilter(parsed, settings.minDurationSeconds)) {
                    upsertedTracks += parsed
                }
            }
            parsed
        }

        if (track != null && passesDurationFilter(track, settings.minDurationSeconds)) {
            keptTracks[track.id] = track
        }
        return didParse
    }

    private suspend fun parseAudioEntry(
        entry: ScannedFileEntry,
        folderPath: String,
        trackId: String,
        lrcEntry: ScannedFileEntry?,
        folderCoverUri: String?,
        existingAddedAt: Long?,
        settings: OfflineSettings,
        normalizerConfig: CompiledNormalizerConfig,
        nowMs: Long,
    ): IndexedTrack? {
        val [metadata, coverKey] = parseMetadataAndCover(entry) ?: return null
        return buildIndexedTrack(
            trackId = trackId,
            rootId = entry.rootId,
            relativePath = entry.relativePath,
            fileName = entry.fileName,
            folderPath = folderPath,
            playUri = entry.playUri,
            fileSize = entry.sizeBytes,
            mtimeMs = entry.mtimeMs,
            metadata = metadata,
            coverKey = coverKey,
            folderCoverUri = folderCoverUri,
            sidecarLrcPath = lrcEntry?.relativePath,
            sidecarLrcUri = lrcEntry?.playUri,
            existingAddedAt = existingAddedAt,
            settings = settings,
            normalizerConfig = normalizerConfig,
            nowMs = nowMs,
        )
    }

    private suspend fun parseMetadataAndCover(entry: ScannedFileEntry): Pair<AudioMetadata, String?>? {
        val randomAccess = try {
            source.openRandomAccess(entry)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            println("[OfflineScanner] Failed to open '${entry.relativePath}': ${error.message ?: error::class.simpleName}")
            return null
        }
        return try {
            val metadata = AudioMetadataParser.parse(
                source = randomAccess,
                fileName = entry.fileName,
                mimeTypeHint = entry.mimeType,
            )
            val coverKey = extractTrackCoverKey(entry, randomAccess, metadata)
            metadata to coverKey
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            println("[OfflineScanner] Skipping corrupt file '${entry.relativePath}': ${error.message ?: error::class.simpleName}")
            null
        } finally {
            try {
                randomAccess.close()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun extractTrackCoverKey(
        entry: ScannedFileEntry,
        randomAccess: RandomAccessSource,
        metadata: AudioMetadata,
    ): String? = extractArtworkToCache(
        source = source,
        coverCache = coverCache,
        rootId = entry.rootId,
        relativePath = entry.relativePath,
        playUri = entry.playUri,
        randomAccess = randomAccess,
        metadata = metadata,
    )

    private fun passesDurationFilter(track: IndexedTrack, minSeconds: Int): Boolean {
        if (minSeconds <= 0) return true
        val dur = track.durationMs ?: return true
        return dur >= minSeconds * 1000L
    }

    private fun buildFolderPath(root: MusicRoot, parentRelativeDir: String): String =
        if (parentRelativeDir.isBlank()) root.label else "${root.label}/$parentRelativeDir"

    private fun isExcludedFolder(
        folderPath: String,
        settings: OfflineSettings,
        keywords: List<String>,
    ): Boolean {
        val lower = folderPath.lowercase()
        return settings.excludedFolders.any { lower == it.lowercase() || lower.startsWith("${it.lowercase()}/") } ||
            keywords.any { kw -> lower.contains(kw) }
    }

    private fun parseFolderKeywords(settings: OfflineSettings): List<String> = settings.excludedKeywords
        .split(',')
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }

    companion object {
        const val KEY_SCAN_IN_PROGRESS: String = "offline_scan_in_progress"
        private const val DEFAULT_STEP_PARSE_LIMIT = 8
        private const val MAX_STEP_DURATION_MS = 350L
        private const val MAX_DISCOVERY_STEP_MS = 250L
        private const val MAX_DISCOVERY_CHUNKS_PER_STEP = 6
        private const val FLUSH_TRACK_BATCH_SIZE = 40
        private const val SCAN_CHUNK_LIMIT = 64
        private val AD_HOC_FOLDER_COVER_CANDIDATES = listOf(
            "cover.jpg",
            "cover.png",
            "folder.jpg",
            "folder.png",
            "front.jpg",
            "front.png",
        )

        internal suspend fun parseAdHocAudioFile(
            source: LocalMusicSource,
            coverCache: OfflineCoverCache,
            root: MusicRoot,
            fileName: String,
            playUri: String,
            trackId: String,
            settings: OfflineSettings,
            nowMs: Long = offlineNowMs(),
        ): IndexedTrack? {
            val randomAccess = source.openRandomAccessByPath(
                rootId = root.id,
                relativePath = fileName,
                storedPlayUri = playUri,
            ) ?: return null
            val [metadata, coverKey, fileSize] = try {
                val parsed = AudioMetadataParser.parse(
                    source = randomAccess,
                    fileName = fileName,
                    mimeTypeHint = null,
                )
                val extractedCover = extractArtworkToCache(
                    source = source,
                    coverCache = coverCache,
                    rootId = root.id,
                    relativePath = fileName,
                    playUri = playUri,
                    randomAccess = randomAccess,
                    metadata = parsed,
                )
                Triple(parsed, extractedCover, randomAccess.size.coerceAtLeast(0L))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                return null
            } finally {
                try {
                    randomAccess.close()
                } catch (_: Throwable) {
                }
            }

            val folderCoverUri = if (coverKey == null || !settings.preferEmbeddedCover) {
                findSiblingFolderCoverUri(source, root, playUri)
            } else {
                null
            }
            val sidecarLrcPath = fileName.substringBeforeLast('.', missingDelimiterValue = "")
                .takeIf(String::isNotBlank)
                ?.let { "$it.lrc" }
            val sidecarLrcUri = sidecarLrcPath?.let { replaceFileUriLastSegment(playUri, it) }

            return buildIndexedTrack(
                trackId = trackId,
                rootId = root.id,
                relativePath = fileName,
                fileName = fileName,
                folderPath = root.label,
                playUri = playUri,
                fileSize = fileSize,
                mtimeMs = nowMs,
                metadata = metadata,
                coverKey = coverKey,
                folderCoverUri = folderCoverUri,
                sidecarLrcPath = sidecarLrcPath,
                sidecarLrcUri = sidecarLrcUri,
                existingAddedAt = nowMs,
                settings = settings,
                normalizerConfig = OfflineMetadataNormalizer.compileConfig(settings),
                nowMs = nowMs,
            )
        }

        private suspend fun findSiblingFolderCoverUri(
            source: LocalMusicSource,
            root: MusicRoot,
            playUri: String,
        ): String? {
            if (!source.isFilesAvailable) return null
            for (candidate in AD_HOC_FOLDER_COVER_CANDIDATES) {
                val candidateUri = replaceFileUriLastSegment(playUri, candidate) ?: continue
                if (source.resolveFolderCoverSource(root.id, candidateUri) != null) {
                    return candidateUri
                }
            }
            return null
        }

        private fun replaceFileUriLastSegment(playUri: String, siblingFileName: String): String? {
            val slash = playUri.lastIndexOf('/')
            if (slash < 0) return null
            return playUri.substring(0, slash + 1) + percentEncodeFileUriSegment(siblingFileName)
        }

        private fun percentEncodeFileUriSegment(segment: String): String {
            val bytes = segment.encodeToByteArray()
            val hex = "0123456789ABCDEF"
            return buildString(bytes.size + 8) {
                for (rawByte in bytes) {
                    val b = rawByte.toInt() and 0xFF
                    val safe = (b in 'A'.code..'Z'.code) ||
                        (b in 'a'.code..'z'.code) ||
                        (b in '0'.code..'9'.code) ||
                        b == '-'.code || b == '.'.code || b == '_'.code || b == '~'.code
                    if (safe) {
                        append(b.toChar())
                    } else {
                        append('%')
                        append(hex[(b ushr 4) and 0x0F])
                        append(hex[b and 0x0F])
                    }
                }
            }
        }

        private fun buildIndexedTrack(
            trackId: String,
            rootId: String,
            relativePath: String,
            fileName: String,
            folderPath: String,
            playUri: String,
            fileSize: Long,
            mtimeMs: Long,
            metadata: AudioMetadata,
            coverKey: String?,
            folderCoverUri: String?,
            sidecarLrcPath: String?,
            sidecarLrcUri: String?,
            existingAddedAt: Long?,
            settings: OfflineSettings,
            normalizerConfig: CompiledNormalizerConfig,
            nowMs: Long,
        ): IndexedTrack {
            val normalized = OfflineMetadataNormalizer.normalizeTrack(
                rawTitle = metadata.title,
                fileName = fileName,
                rawArtists = metadata.artists,
                rawAlbumArtists = metadata.albumArtists,
                originArtistNames = metadata.origin?.artists?.map { it.name }.orEmpty(),
                settings = settings,
                config = normalizerConfig,
                titleFromFilename = metadata.titleFromFilename,
            )
            val trackArtists = normalized.artists
            val albumArtists = normalized.albumArtists
            val effectiveAlbumArtists = albumArtists.ifEmpty { trackArtists }
            val albumTitle = metadata.album?.trim()?.takeIf { it.isNotEmpty() }
            val albumId = albumTitle?.let { title ->
                val groupArtist = if (settings.preferAlbumArtist && effectiveAlbumArtists.isNotEmpty()) {
                    effectiveAlbumArtists.joinToString(",") { it.id }
                } else {
                    folderPath.lowercase()
                }
                "alb_${fnv1a64Hex("${title.lowercase()}|$groupArtist")}"
            }
            val title = normalized.title
            val artistNames = trackArtists.joinToString(", ") { it.name }
            val searchText = buildString {
                append(title)
                if (artistNames.isNotEmpty()) {
                    append(' ')
                    append(artistNames)
                }
                if (albumTitle != null) {
                    append(' ')
                    append(albumTitle)
                }
                if (metadata.genres.isNotEmpty()) {
                    append(' ')
                    append(metadata.genres.joinToString(" "))
                }
                append(' ')
                append(fileName)
            }.lowercase()

            return IndexedTrack(
                id = trackId,
                rootId = rootId,
                relativePath = relativePath,
                folderPath = folderPath,
                playUri = playUri,
                fileSize = fileSize,
                mtimeMs = mtimeMs,
                title = title,
                sortTitle = normalizeSortKey(title),
                albumId = albumId,
                albumTitle = albumTitle,
                artistNames = artistNames,
                artists = trackArtists,
                albumArtists = effectiveAlbumArtists,
                genres = metadata.genres,
                trackNumber = metadata.trackNumber,
                discNumber = metadata.discNumber,
                year = metadata.year,
                releaseDate = metadata.releaseDate,
                durationMs = metadata.durationMs,
                bitrateKbps = metadata.bitrateKbps,
                sampleRateHz = metadata.sampleRateHz,
                bitDepth = metadata.bitDepth,
                codec = metadata.codec,
                mimeType = metadata.mimeType,
                coverKey = coverKey,
                folderCoverUri = folderCoverUri,
                hasEmbeddedLyrics = metadata.embeddedLyrics != null,
                sidecarLrcPath = sidecarLrcPath,
                sidecarLrcUri = sidecarLrcUri,
                replayGain = metadata.replayGain,
                chapters = metadata.chapters,
                origin = metadata.origin,
                addedAtMs = existingAddedAt ?: mtimeMs.takeIf { it > 0L } ?: nowMs,
                searchText = searchText,
                parserVersion = OfflineMetadataNormalizer.METADATA_PARSER_VERSION,
            )
        }

        internal suspend fun extractEmbeddedCoverForTrack(
            source: LocalMusicSource,
            coverCache: OfflineCoverCache,
            track: IndexedTrack,
        ): String? {
            val randomAccess = source.openRandomAccessByPath(
                rootId = track.rootId,
                relativePath = track.relativePath,
                storedPlayUri = track.playUri,
                parseOggGranule = false,
            ) ?: return null
            return try {
                val metadata = AudioMetadataParser.parse(
                    source = randomAccess,
                    fileName = track.relativePath.substringAfterLast('/'),
                    mimeTypeHint = track.mimeType,
                )
                extractArtworkToCache(
                    source = source,
                    coverCache = coverCache,
                    rootId = track.rootId,
                    relativePath = track.relativePath,
                    playUri = track.playUri,
                    randomAccess = randomAccess,
                    metadata = metadata,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            } finally {
                try {
                    randomAccess.close()
                } catch (_: Throwable) {
                }
            }
        }

        private suspend fun extractArtworkToCache(
            source: LocalMusicSource,
            coverCache: OfflineCoverCache,
            rootId: String,
            relativePath: String,
            playUri: String,
            randomAccess: RandomAccessSource,
            metadata: AudioMetadata,
        ): String? {
            val ref = metadata.artwork ?: return null
            val extracted = if (ref.inlineBytes == null && source.isFilesAvailable) {
                coverCache.extractFromFile(
                    rootId = rootId,
                    relativePath = relativePath,
                    playUri = playUri,
                    offset = ref.offset,
                    length = ref.length,
                    mimeTypeHint = ref.mimeType,
                )
            } else {
                null
            }
            return extracted ?: AudioMetadataParser.extractArtwork(randomAccess, ref)?.let { coverCache.putIfAbsent(it) }
        }

        fun stableTrackId(rootId: String, relativePath: String): String =
            "tr_${fnv1a64Hex("$rootId/$relativePath")}"

        fun stableArtistId(name: String): String =
            "ar_${fnv1a64Hex(name.trim().lowercase())}"

        internal data class MaterializedAggregates(
            val albums: List<IndexedAlbum>,
            val artists: List<IndexedArtist>,
        )

        internal fun materializeAggregates(
            tracks: List<IndexedTrack>,
        ): MaterializedAggregates {
            val albumGroups = linkedMapOf<String, MutableList<IndexedTrack>>()
            val artistTracks = linkedMapOf<String, MutableList<IndexedTrack>>()
            val artistNames = linkedMapOf<String, String>()
            val artistAlbums = linkedMapOf<String, MutableSet<String>>()

            for (track in tracks) {
                track.albumId?.let { albId ->
                    albumGroups.getOrPut(albId) { mutableListOf() } += track
                }
                val combined = (track.artists + track.albumArtists).distinctBy { it.id }
                for (artist in combined) {
                    val existingName = artistNames[artist.id]
                    if (existingName == null || preferDisplayName(existingName, artist.name)) {
                        artistNames[artist.id] = artist.name
                    }
                    artistTracks.getOrPut(artist.id) { mutableListOf() } += track
                    track.albumId?.let { albId ->
                        artistAlbums.getOrPut(artist.id) { linkedSetOf() } += albId
                    }
                }
            }

            val albums = albumGroups.map { [albumId, group] ->
                val title = group.firstNotNullOfOrNull { it.albumTitle } ?: "Unknown Album"
                val artists = group.firstOrNull { it.albumArtists.isNotEmpty() }?.albumArtists
                    ?: group.flatMap { it.artists }.distinctBy { it.id }
                val artistText = artists.joinToString(", ") { it.name }
                val coverTrack = group.firstOrNull { it.coverKey != null } ?: group.firstOrNull { it.folderCoverUri != null }
                IndexedAlbum(
                    id = albumId,
                    title = title,
                    sortTitle = normalizeSortKey(title),
                    artistNames = artistText,
                    artists = artists,
                    year = group.mapNotNull { it.year }.maxOrNull(),
                    trackCount = group.size,
                    durationMs = group.sumOf { it.durationMs ?: 0L },
                    coverKey = coverTrack?.coverKey,
                    folderCoverUri = coverTrack?.folderCoverUri,
                    addedAtMs = group.maxOfOrNull { it.addedAtMs } ?: 0L,
                    searchText = "$title $artistText".lowercase(),
                    coverRootId = coverTrack?.rootId,
                )
            }.sortedBy { it.sortTitle }

            val artists = artistNames.map { [artistId, name] ->
                val group = artistTracks[artistId].orEmpty()
                val coverTrack = group.firstOrNull { it.coverKey != null } ?: group.firstOrNull { it.folderCoverUri != null }
                IndexedArtist(
                    id = artistId,
                    name = name,
                    sortName = normalizeSortKey(name),
                    trackCount = group.size,
                    albumCount = artistAlbums[artistId]?.size ?: 0,
                    coverKey = coverTrack?.coverKey,
                    folderCoverUri = coverTrack?.folderCoverUri,
                    searchText = name.lowercase(),
                    coverRootId = coverTrack?.rootId,
                )
            }.sortedBy { it.sortName }

            return MaterializedAggregates(albums = albums, artists = artists)
        }

        private fun preferDisplayName(existing: String, candidate: String): Boolean {
            val existingHasUpper = existing.any { it.isUpperCase() }
            val candidateHasUpper = candidate.any { it.isUpperCase() }
            val existingIsAllUpper = existingHasUpper && existing.none { it.isLowerCase() }
            val candidateIsMixed = candidateHasUpper && candidate.any { it.isLowerCase() }
            return (!existingHasUpper && candidateHasUpper) || (existingIsAllUpper && candidateIsMixed)
        }
    }
}

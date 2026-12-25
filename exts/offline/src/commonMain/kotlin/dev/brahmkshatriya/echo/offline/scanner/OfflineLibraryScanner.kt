package dev.brahmkshatriya.echo.offline.scanner

import dev.brahmkshatriya.echo.offline.IndexedAlbum
import dev.brahmkshatriya.echo.offline.IndexedArtist
import dev.brahmkshatriya.echo.offline.IndexedTrack
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.OfflineScanState
import dev.brahmkshatriya.echo.offline.OfflineSettings
import dev.brahmkshatriya.echo.offline.audio.AudioMetadata
import dev.brahmkshatriya.echo.offline.audio.AudioMetadataParser
import dev.brahmkshatriya.echo.offline.audio.fnv1a64Hex
import dev.brahmkshatriya.echo.offline.normalizeSortKey
import dev.brahmkshatriya.echo.offline.source.LocalMusicSource
import dev.brahmkshatriya.echo.offline.source.ScannedFileEntry
import dev.brahmkshatriya.echo.offline.source.ScannedFolderListing
import dev.brahmkshatriya.echo.offline.source.pathWithoutExtension
import dev.brahmkshatriya.echo.offline.storage.OfflineCoverCache
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Incremental local library scanner.
 *
 * Compares `(rootId, relativePath)` against cached `(fileSize, mtimeMs)` so unchanged audio
 * files are never reopened, parses new/modified files using [AudioMetadataParser], caches
 * deduplicated embedded artwork in [OfflineCoverCache], and materializes albums & artists.
 */
class OfflineLibraryScanner(
    private val database: OfflineDatabase,
    private val coverCache: OfflineCoverCache,
    private val source: LocalMusicSource,
) {
    private val scanLock = Mutex()
    private val _state = MutableStateFlow(OfflineScanState())
    val state: StateFlow<OfflineScanState> = _state.asStateFlow()

    /** Serializes root mutations with active scans so deletions cannot race with catalog writes. */
    suspend fun <T> withExclusiveLock(block: suspend () -> T): T = scanLock.withLock { block() }

    /**
     * Scans all accessible enabled roots incrementally.
     * Returns `true` if the catalog changed.
     */
    suspend fun scanAll(
        settings: OfflineSettings,
        forceReparse: Boolean = false,
        onScanStarted: suspend () -> Unit = {},
    ): Boolean = withContext(Dispatchers.Default) {
        scanLock.withLock {
            runScanLocked(settings, forceReparse, onScanStarted)
        }
    }

    private suspend fun runScanLocked(
        settings: OfflineSettings,
        forceReparse: Boolean,
        onScanStarted: suspend () -> Unit,
    ): Boolean {
        val startedAt = offlineNowMs()
        val roots = database.listRoots().filter { it.enabled }
        if (roots.isEmpty()) {
            val existing = database.loadAllTracks()
            if (existing.isNotEmpty()) {
                database.replaceIndexedCatalog(
                    upsertedTracks = emptyList(),
                    removedTrackIds = existing.map { it.id },
                    albums = emptyList(),
                    artists = emptyList(),
                )
            }
            _state.value = OfflineScanState(lastCompletedAtMs = offlineNowMs())
            return existing.isNotEmpty()
        }

        _state.value = OfflineScanState(isScanning = true, currentRootLabel = roots.first().label)
        try {
            onScanStarted()
            val existingById = database.loadAllTracks().associateBy { it.id }
            val existingCoverKeys = coverCache.listExistingKeys()
            val folderKeywords = parseFolderKeywords(settings)
            val normalizerConfig = OfflineMetadataNormalizer.compileConfig(settings)
            val keptTracks = linkedMapOf<String, IndexedTrack>()
            val upsertedTracks = mutableListOf<IndexedTrack>()
            val scannedRootIds = hashSetOf<String>()
            var totalDiscovered = 0
            var processed = 0

            for (root in roots) {
                currentCoroutineContext().ensureActive()
                if (!source.hasReadAccess(root)) continue
                scannedRootIds += root.id
                _state.value = _state.value.copy(currentRootLabel = root.label)
                val listing = source.scanRoot(
                    root = root,
                    ignoreNomedia = settings.ignoreNomedia,
                    onDiscovered = { count ->
                        _state.value = _state.value.copy(totalFiles = totalDiscovered + count)
                    },
                )
                totalDiscovered += listing.audioFiles.size
                _state.value = _state.value.copy(totalFiles = totalDiscovered)

                for (entry in listing.audioFiles) {
                    if (processed % 32 == 0) currentCoroutineContext().ensureActive()
                    processScannedEntry(
                        root = root,
                        entry = entry,
                        listing = listing,
                        existingById = existingById,
                        existingCoverKeys = existingCoverKeys,
                        folderKeywords = folderKeywords,
                        settings = settings,
                        forceReparse = forceReparse,
                        normalizerConfig = normalizerConfig,
                        startedAt = startedAt,
                        keptTracks = keptTracks,
                        upsertedTracks = upsertedTracks,
                    )
                    processed++
                    if (processed % 12 == 0 || processed == totalDiscovered) {
                        _state.value = _state.value.copy(scannedFiles = processed)
                    }
                }
            }

            // Preserve tracks belonging to temporarily inaccessible roots (e.g. Web FSAA awaiting reconnect)
            for ((id, track) in existingById) {
                if (track.rootId !in scannedRootIds && roots.any { it.id == track.rootId }) {
                    if (id !in keptTracks) keptTracks[id] = track
                }
            }

            val removedIds = existingById.keys.filter { it !in keptTracks.keys }
            val validUpserts = upsertedTracks.filter { it.id in keptTracks }
            val catalogChanged = validUpserts.isNotEmpty() || removedIds.isNotEmpty() || forceReparse
            if (catalogChanged) {
                val (albums, artists) = materializeAggregates(keptTracks.values.toList())
                database.replaceIndexedCatalog(
                    upsertedTracks = validUpserts,
                    removedTrackIds = removedIds,
                    albums = albums,
                    artists = artists,
                )
            }
            val completedAt = offlineNowMs()
            for (rootId in scannedRootIds) {
                database.updateRootScanTimestamp(rootId, completedAt)
            }
            _state.value = OfflineScanState(
                isScanning = false,
                scannedFiles = processed,
                totalFiles = totalDiscovered,
                lastCompletedAtMs = completedAt,
            )
            return catalogChanged
        } catch (cancelled: CancellationException) {
            _state.value = _state.value.copy(isScanning = false)
            throw cancelled
        } catch (error: Throwable) {
            _state.value = _state.value.copy(
                isScanning = false,
                lastError = error.message ?: "Scan failed",
            )
            return false
        }
    }

    private suspend fun processScannedEntry(
        root: MusicRoot,
        entry: ScannedFileEntry,
        listing: ScannedFolderListing,
        existingById: Map<String, IndexedTrack>,
        existingCoverKeys: Set<String>,
        folderKeywords: List<String>,
        settings: OfflineSettings,
        forceReparse: Boolean,
        normalizerConfig: CompiledNormalizerConfig,
        startedAt: Long,
        keptTracks: MutableMap<String, IndexedTrack>,
        upsertedTracks: MutableList<IndexedTrack>,
    ) {
        val folderPath = buildFolderPath(root, entry.parentRelativeDir)
        if (isExcludedFolder(folderPath, settings, folderKeywords)) return

        val trackId = stableTrackId(root.id, entry.relativePath)
        val lrcEntry = listing.sidecarLyrics[pathWithoutExtension(entry.relativePath).lowercase()]
        val folderCover = listing.folderCovers[entry.parentRelativeDir.lowercase()]
        val existing = existingById[trackId]

        val reusableExisting = existing?.takeIf {
            !forceReparse &&
                it.fileSize == entry.sizeBytes &&
                it.mtimeMs == entry.mtimeMs &&
                (it.coverKey == null || it.coverKey in existingCoverKeys)
        }

        val track = if (reusableExisting != null) {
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
            if (parsed != null && passesDurationFilter(parsed, settings.minDurationSeconds)) {
                upsertedTracks += parsed
            }
            parsed
        }

        if (track != null && passesDurationFilter(track, settings.minDurationSeconds)) {
            keptTracks[track.id] = track
        }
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
        val randomAccess = try {
            source.openRandomAccess(entry)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            println("[OfflineScanner] Failed to open '${entry.relativePath}': ${error.message ?: error::class.simpleName}")
            return null
        } ?: return null

        val metadata: AudioMetadata
        val coverKey: String?
        try {
            metadata = AudioMetadataParser.parse(
                source = randomAccess,
                fileName = entry.fileName,
                mimeTypeHint = entry.mimeType,
            )
            coverKey = metadata.artwork?.let { ref ->
                AudioMetadataParser.extractArtwork(randomAccess, ref)?.let { coverCache.putIfAbsent(it) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            println("[OfflineScanner] Skipping corrupt file '${entry.relativePath}': ${error.message ?: error::class.simpleName}")
            return null
        } finally {
            try {
                randomAccess.close()
            } catch (_: Throwable) {
            }
        }

        val normalized = OfflineMetadataNormalizer.normalizeTrack(
            rawTitle = metadata.title,
            fileName = entry.fileName,
            rawArtists = metadata.artists,
            rawAlbumArtists = metadata.albumArtists,
            originArtistNames = metadata.origin?.artists?.map { it.name }.orEmpty(),
            settings = settings,
            config = normalizerConfig,
            titleFromFilename = metadata.titleFromFilename,
        )
        val trackArtists = normalized.artists
        val albumArtists = normalized.albumArtists
        val effectiveAlbumArtists = if (albumArtists.isNotEmpty()) albumArtists else trackArtists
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
            append(entry.fileName)
        }.lowercase()

        return IndexedTrack(
            id = trackId,
            rootId = entry.rootId,
            relativePath = entry.relativePath,
            folderPath = folderPath,
            playUri = entry.playUri,
            fileSize = entry.sizeBytes,
            mtimeMs = entry.mtimeMs,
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
            sidecarLrcPath = lrcEntry?.relativePath,
            sidecarLrcUri = lrcEntry?.playUri,
            replayGain = metadata.replayGain,
            chapters = metadata.chapters,
            origin = metadata.origin,
            addedAtMs = existingAddedAt ?: entry.mtimeMs.takeIf { it > 0L } ?: nowMs,
            searchText = searchText,
        )
    }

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
        if (settings.excludedFolders.any { lower == it.lowercase() || lower.startsWith("${it.lowercase()}/") }) {
            return true
        }
        return keywords.any { kw -> lower.contains(kw) }
    }

    private fun parseFolderKeywords(settings: OfflineSettings): List<String> = settings.excludedKeywords
        .split(',')
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }

    companion object {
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

            val albums = albumGroups.map { (albumId, group) ->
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

            val artists = artistNames.map { (artistId, name) ->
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

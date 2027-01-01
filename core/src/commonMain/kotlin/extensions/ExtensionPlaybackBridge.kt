package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.playback.MediaQuality
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlaybackResumptionSnapshot
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.QueueEntry
import dev.brahmkshatriya.echo.app.playback.QueueSeed
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.playback.SubtitleCue
import dev.brahmkshatriya.echo.app.playback.extractDisplayUri
import dev.brahmkshatriya.echo.app.playback.isPlayableStreamable
import dev.brahmkshatriya.echo.app.playback.sanitizeMediaQualityId
import dev.brahmkshatriya.echo.app.playback.withUpdatedTrackMetadata
import dev.brahmkshatriya.echo.app.settings.StreamQualityPreference
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectionItem
import dev.brahmkshatriya.echo.app.storage.PersistedTrackQualityPreference
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.models.extractTracks
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val SHUFFLE_MIN_TRACK_COUNT = 1_000
private const val AUTO_RADIO_TRACK_LOAD_WAIT_MS = 10_000L
private const val SHUFFLE_LOADING_SNACKBAR_DELAY_MS = 2_000L
private const val MAX_SHUFFLE_PAGES = 200
private const val MAX_CONSECUTIVE_EMPTY_SHUFFLE_PAGES = 4
private const val RADIO_SAME_TRACK_DURATION_TOLERANCE_MS = 5_000L

data class SeededTrackPage(
    val initialTracks: List<Track>,
    val nextCursor: String?,
    val loadPage: (suspend (cursor: String) -> FeedPage<Track>)?,
)

internal data class AutoRadioSeed(
    val primaryItem: Actionable,
    val fallbackContext: Actionable?,
    val radioName: String,
    val seedTrack: Track,
    val seedIsContainer: Boolean,
)

internal fun formatRadioQueueTitle(seedTitle: String): String {
    val trimmed = seedTitle.trim()
    if (trimmed.isEmpty()) return "Radio"
    return "$trimmed's Radio"
}

internal data class RadioTrackSignature(
    val normalizedTitle: String,
    val normalizedArtists: Set<String>,
    val durationMs: Long?,
)

internal fun Track.toRadioTrackSignatureOrNull(): RadioTrackSignature? {
    val normalizedTitle = title.trim().lowercase()
    if (normalizedTitle.isEmpty()) return null
    val normalizedArtists = artists
        .mapNotNull { it.name.trim().lowercase().takeIf(String::isNotEmpty) }
        .toSet()
    if (normalizedArtists.isEmpty()) return null
    return RadioTrackSignature(
        normalizedTitle = normalizedTitle,
        normalizedArtists = normalizedArtists,
        durationMs = durationMs?.takeIf { it > 0L },
    )
}

internal fun RadioTrackSignature.matches(candidate: Track): Boolean {
    val candidateSignature = candidate.toRadioTrackSignatureOrNull() ?: return false
    if (normalizedTitle != candidateSignature.normalizedTitle) return false
    if (normalizedArtists != candidateSignature.normalizedArtists) return false
    val expectedDuration = durationMs
    val candidateDuration = candidateSignature.durationMs
    return expectedDuration == null ||
        candidateDuration == null ||
        abs(expectedDuration - candidateDuration) <= RADIO_SAME_TRACK_DURATION_TOLERANCE_MS
}

internal class RadioTrackFilter(
    initialTracks: Collection<Track> = emptyList(),
    matchBySignatureTracks: Collection<Track> = emptyList(),
) {
    private val seenIds = HashSet<String>()
    private val seenIsrcs = HashSet<String>()
    private val blockedSignatures = mutableListOf<RadioTrackSignature>()

    init {
        initialTracks.forEach(::markSeen)
        matchBySignatureTracks.forEach(::blockTrack)
    }

    private fun Track.normalizedIsrc(): String? =
        isrc?.trim()?.lowercase()?.takeIf(String::isNotEmpty)

    fun markSeen(track: Track) {
        seenIds += track.id
        track.normalizedIsrc()?.let(seenIsrcs::add)
    }

    fun blockTrack(track: Track) {
        markSeen(track)
        track.toRadioTrackSignatureOrNull()?.let { signature ->
            if (signature !in blockedSignatures) blockedSignatures += signature
        }
    }

    fun isBlocked(track: Track): Boolean {
        if (track.id in seenIds) return true
        val isrc = track.normalizedIsrc()
        return (isrc != null && isrc in seenIsrcs) || blockedSignatures.any { it.matches(track) }
    }

    fun accept(track: Track): Boolean {
        if (isBlocked(track)) return false
        markSeen(track)
        return true
    }

    fun filterFresh(tracks: List<Track>): List<Track> = tracks.filter(::accept)

    fun copy(): RadioTrackFilter {
        val clone = RadioTrackFilter()
        clone.seenIds.addAll(seenIds)
        clone.seenIsrcs.addAll(seenIsrcs)
        clone.blockedSignatures.addAll(blockedSignatures)
        return clone
    }
}

internal fun resolveAutoRadioSeed(
    lastEntry: QueueEntry,
    effectiveSource: QueueSource?,
): AutoRadioSeed? {
    val track = lastEntry.media.sourceTrack ?: return null
    val sourceItem = (effectiveSource as? QueueSource.Media)?.item
    return when (sourceItem) {
        is Album -> AutoRadioSeed(
            primaryItem = sourceItem,
            fallbackContext = sourceItem,
            radioName = formatRadioQueueTitle(sourceItem.title.ifBlank { track.title }),
            seedTrack = track,
            seedIsContainer = true,
        )
        is Playlist -> AutoRadioSeed(
            primaryItem = sourceItem,
            fallbackContext = sourceItem,
            radioName = formatRadioQueueTitle(sourceItem.title.ifBlank { track.title }),
            seedTrack = track,
            seedIsContainer = true,
        )
        else -> AutoRadioSeed(
            primaryItem = track,
            fallbackContext = effectiveSource?.mediaContext?.takeUnless { it is Radio },
            radioName = formatRadioQueueTitle(track.title.ifBlank { lastEntry.media.title }),
            seedTrack = track,
            seedIsContainer = false,
        )
    }
}

val LocalExtensionPlaybackBridge = staticCompositionLocalOf<ExtensionPlaybackBridge> {
    error("The app entry point must provide an extension playback bridge")
}

/**
 * Coordinates playback queues, lazy stream resolution, quality switching, like sync, lyrics
 * loading, and listen tracking between Echo extensions and [PlayerSession].
 */
@Suppress("unused")
class ExtensionPlaybackBridge(
    private val extensions: ExtensionComponent,
    val session: PlayerSession,
    private val scope: CoroutineScope,
    private val remoteBridge: RemotePlaybackBridgeDelegate? = null,
) {
    private data class ResolvedFeedQueueRequest(
        val handle: EchoExtensionHandle,
        val effectiveRef: FeedRef,
        val resolvedTitle: String,
        val resolvedSource: QueueSource,
    )

    private data class AutoRadioTrigger(
        val queueGeneration: Int,
        val queueId: String,
        val lastEntryId: Int,
        val extensionId: String,
        val handle: EchoExtensionHandle,
    )

    private data class AutoRadioContextSnapshot(
        val seed: AutoRadioSeed,
        val existingTracks: List<Track>,
    )

    private data class FilteredRadioBatch(
        val page: FeedPage<Track>,
        val seenFilter: RadioTrackFilter,
    )

    private data class LoadedAutoRadio(
        val radio: Radio,
        val queueTitle: String,
        val page: FeedPage<Track>,
        val seenFilter: RadioTrackFilter,
        val radioedTracks: List<Track>,
    )

    private var attached = false
    private var queueSeedSequence = 0L
    private var autoRadioObserverJob: Job? = null
    private var autoRadioJob: Job? = null
    private var lastAutoRadioQueueGeneration = -1
    private val attemptedAutoRadioEntryIds = mutableSetOf<Pair<Int, Int>>()
    private var liveMetadataJob: Job? = null
    private var customArtworkJob: Job? = null

    private val adaptiveQuality = ExtensionAdaptiveQualityCoordinator(
        session = session,
        scope = scope,
        sharedNetworkMonitorProvider = { extensions.getOrCreateNetworkMonitor() },
    )

    private val persistence = ExtensionPlaybackPersistence(
        extensions = extensions,
        session = session,
        scope = scope,
        applyInitialSettings = { settings ->
            preferredStreamQuality = settings.streamQuality
            preferredPlayerExtensionId = settings.preferredPlayerExtensionId
            autoStartRadio = settings.autoStartRadio
        },
        readPreferredPlayerExtensionId = { preferredPlayerExtensionId },
        trackToPlayableMedia = ::trackToPlayableMedia,
    )

    private val lyrics = ExtensionLyricsCoordinator(
        extensions = extensions,
        runDetached = { block -> runDetached(block) },
    )

    private val tracker = ExtensionTrackerCoordinator(
        extensions = extensions,
        session = session,
        scope = scope,
    )

    private val trackExtras = ExtensionTrackExtrasCoordinator(
        extensions = extensions,
        session = session,
        scope = scope,
    )

    var preferredStreamQuality: StreamQualityPreference = StreamQualityPreference.Highest
        set(value) {
            if (field == value) return
            field = value
            remoteBridge?.let {
                it.setPreferredStreamQuality(value)
                return
            }
            adaptiveQuality.onPreferredQualityChanged(value, attached)
        }

    private val preferredPlayerExtensionIdState = mutableStateOf<String?>(null)
    var preferredPlayerExtensionId: String?
        get() = preferredPlayerExtensionIdState.value
        set(value) {
            if (preferredPlayerExtensionIdState.value == value) return
            preferredPlayerExtensionIdState.value = value
            remoteBridge?.setPreferredPlayerExtensionId(value)
        }

    private val autoStartRadioState = mutableStateOf(true)
    var autoStartRadio: Boolean
        get() = autoStartRadioState.value
        set(value) {
            if (autoStartRadioState.value == value) return
            autoStartRadioState.value = value
            if (!value) {
                autoRadioJob?.cancel()
                autoRadioJob = null
            }
            attemptedAutoRadioEntryIds.clear()
            remoteBridge?.setAutoStartRadio(value)
        }

    private var remoteKeepPlayerQueue: Boolean = true

    val keepPlayerQueue: Boolean
        get() = if (remoteBridge != null) remoteKeepPlayerQueue else persistence.keepPlayerQueue

    var onResumableStateChanged: ((Boolean) -> Unit)?
        get() = persistence.onResumableStateChanged
        set(value) {
            persistence.onResumableStateChanged = value
        }

    fun setKeepPlayerQueue(enabled: Boolean) {
        if (remoteBridge != null) {
            if (remoteKeepPlayerQueue == enabled) return
            remoteKeepPlayerQueue = enabled
            session.keepPlayerQueue = enabled
            remoteBridge.setKeepPlayerQueue(enabled)
            return
        }
        persistence.updateKeepPlayerQueue(enabled)
    }

    fun attach() {
        if (attached) return
        attached = true
        session.canFavouriteProvider = ::supportsTrackLike
        if (remoteBridge != null) return

        session.mediaResolver = ::resolvePlayableMedia
        session.onQualityPreferenceChanged = ::persistTrackQualityPreference
        session.onRadioRequest = ::handleRadioRequest
        extensions.pinnedExtensionIdsProvider = ::collectPinnedPlaybackExtensionIds

        adaptiveQuality.attach(preferredStreamQuality)
        persistence.attach()
        tracker.attach()
        trackExtras.attach()
        startLiveMetadataObserver()
        startCustomArtworkObserver()
        startAutoRadioObserver()
    }

    private fun supportsTrackLike(media: PlayableMedia): Boolean {
        val extId = media.extensionId ?: return false
        val track = media.sourceTrack ?: return false
        if (ItemAction.Like !in track.actions) return false
        val ext = extensions.get(extId) ?: return false
        return Capability.Like in ext.capabilities
    }

    private fun startCustomArtworkObserver() {
        customArtworkJob?.cancel()
        customArtworkJob = scope.launch {
            snapshotFlow { collectPendingCustomArtworkTargets() }
                .distinctUntilChanged()
                .collectLatest { targets ->
                    for (target in targets) {
                        resolveAndApplyCustomArtworkTarget(target)
                    }
                }
        }
    }

    private data class CustomArtworkTarget(
        val entryId: Int,
        val mediaId: String,
        val extensionId: String,
        val imageId: String,
        val prioritize: Boolean,
    )

    private fun collectPendingCustomArtworkTargets(): List<CustomArtworkTarget> {
        val currentId = session.currentEntryId
        if (currentId < 0) return emptyList()
        val currentMedia = session.mediaFor(currentId) ?: return emptyList()
        // Wait until the current stream is resolved so artwork lookups never contend with playback start.
        if (!currentMedia.isStreamResolved) return emptyList()
        val targets = mutableListOf<CustomArtworkTarget>()
        pendingCustomArtworkTargetFor(currentId, currentMedia, prioritize = true)?.let { targets += it }
        val nextId = session.nextEntryId()
        if (nextId != null && nextId != currentId) {
            session.mediaFor(nextId)?.let { nextMedia ->
                pendingCustomArtworkTargetFor(nextId, nextMedia, prioritize = false)?.let { targets += it }
            }
        }
        return targets
    }

    private fun pendingCustomArtworkTargetFor(
        entryId: Int,
        media: PlayableMedia,
        prioritize: Boolean,
    ): CustomArtworkTarget? {
        if (!media.artworkUri.isNullOrBlank()) return null
        val extId = media.extensionId ?: return null
        val custom = media.sourceTrack?.cover as? ImageSource.Custom ?: return null
        return CustomArtworkTarget(
            entryId = entryId,
            mediaId = media.id,
            extensionId = extId,
            imageId = custom.id,
            prioritize = prioritize,
        )
    }

    private suspend fun resolveAndApplyCustomArtworkTarget(target: CustomArtworkTarget) {
        val resolved = runCatchingNonCancellation {
            extensions.resolveCustomImage(
                extensionIdOrPackageId = target.extensionId,
                imageId = target.imageId,
                prioritize = target.prioritize,
            )
        }.getOrNull() ?: return
        if (resolved.extractDisplayUri().isNullOrBlank()) return
        withContext(extensions.uiDispatcher) {
            val current = session.mediaFor(target.entryId) ?: return@withContext
            if (current.id != target.mediaId || !current.artworkUri.isNullOrBlank()) return@withContext
            val track = current.sourceTrack ?: return@withContext
            val updatedAlbum = track.album?.let { album ->
                val albumCustom = album.cover as? ImageSource.Custom
                if (albumCustom?.id == target.imageId) album.copy(cover = resolved) else album
            }
            val updatedTrack = track.copy(cover = resolved, album = updatedAlbum)
            session.updateEntryMedia(
                entryId = target.entryId,
                updated = current.withUpdatedTrackMetadata(
                    track = updatedTrack,
                    fallbackCover = resolved,
                    updateUnresolvedHeaders = false,
                ),
                notifyDisplayMetadataChanged = true,
            )
        }
    }

    private fun resolveCachedCustomCoverOrSelf(
        extensionId: String,
        cover: ImageSource?,
    ): ImageSource? {
        val custom = cover as? ImageSource.Custom ?: return cover
        return extensions.peekCachedCustomImage(extensionId, custom.id)?.source ?: cover
    }

    private fun startLiveMetadataObserver() {
        liveMetadataJob?.cancel()
        liveMetadataJob = scope.launch {
            extensions.events.collect { emitted ->
                val meta = emitted.event as? ExtensionEvent.LiveMetadata ?: return@collect
                applyLiveMetadataEvent(emitted.extensionId, meta)
            }
        }
    }

    private suspend fun applyLiveMetadataEvent(
        extensionId: String,
        meta: ExtensionEvent.LiveMetadata,
    ) = withContext(extensions.uiDispatcher) {
        val entryId = session.currentEntryId
        if (entryId < 0) return@withContext
        val current = session.mediaFor(entryId) ?: return@withContext
        if (current.extensionId != extensionId) return@withContext
        val targetTrackId = meta.trackId?.takeIf(String::isNotBlank)
        if (targetTrackId != null && current.sourceTrack?.id != targetTrackId) return@withContext

        val nextTitle = meta.title?.takeIf(String::isNotBlank) ?: current.title
        val nextArtist = meta.subtitle?.takeIf(String::isNotBlank) ?: current.artist
        val nextArtwork = meta.artworkUrl?.takeIf(String::isNotBlank) ?: current.artworkUri
        if (nextTitle == current.title && nextArtist == current.artist && nextArtwork == current.artworkUri) {
            return@withContext
        }
        session.updateEntryMedia(
            entryId = entryId,
            updated = current.copy(
                title = nextTitle,
                artist = nextArtist,
                artworkUri = nextArtwork,
            ),
            notifyDisplayMetadataChanged = true,
        )
    }

    private fun collectPinnedPlaybackExtensionIds(): Set<String> {
        if (!session.isPlaying && !session.isLoading) return emptySet()
        val pinned = hashSetOf<String>()
        val currentExtId = session.currentMedia?.extensionId
        if (currentExtId != null) pinned.add(currentExtId)
        val nextExtId = session.nextEntryId()?.let { session.mediaFor(it)?.extensionId }
        if (nextExtId != null) pinned.add(nextExtId)
        for (ext in extensions.trackerExtensions) {
            val scope = ext.handle?.trackerScope ?: continue
            if (scope == TrackerScope.AllExtensions || (scope == TrackerScope.OwnExtension && ext.id == currentExtId)) {
                pinned.add(ext.id)
            }
        }
        return pinned
    }

    suspend fun flushPlaybackPosition() {
        if (remoteBridge != null) return
        persistence.flushCurrentPosition()
    }

    fun close() {
        autoRadioObserverJob?.cancel()
        autoRadioObserverJob = null
        autoRadioJob?.cancel()
        autoRadioJob = null
        attemptedAutoRadioEntryIds.clear()
        liveMetadataJob?.cancel()
        liveMetadataJob = null
        customArtworkJob?.cancel()
        customArtworkJob = null
        trackExtras.close()
        adaptiveQuality.close()
    }

    suspend fun handlePlaybackResumption(forPlayback: Boolean): PlaybackResumptionSnapshot? =
        if (remoteBridge != null) null else persistence.handlePlaybackResumption(forPlayback)

    suspend fun ensureReadyForPlayback() {
        if (remoteBridge != null) return
        persistence.ensureReadyForPlayback()
    }

    /**
     * Converts a domain [Track] into a lazy [PlayableMedia] whose actual stream URI is resolved
     * by [dev.brahmkshatriya.echo.app.playback.PlaybackEngine] only when playback prepares it.
     */
    fun trackToPlayableMedia(extensionId: String, track: Track): PlayableMedia {
        val resolvedCover = resolveCachedCustomCoverOrSelf(extensionId, track.cover)
        val artworkUri = resolvedCover.extractDisplayUri()
        val artworkHeaders = (resolvedCover as? ImageSource.Url)?.headers.orEmpty()
        val effectiveTrack = if (resolvedCover !== track.cover) {
            track.copy(cover = resolvedCover)
        } else {
            track
        }
        val playableStreamables = adaptiveQuality.orderStreamablesForPreference(
            streamables = effectiveTrack.streamables.filter(::isPlayableStreamable),
            preference = preferredStreamQuality,
        )
        val qualities = adaptiveQuality.buildUnresolvedMediaQualities(playableStreamables)
        val kind = when {
            playableStreamables.firstOrNull()?.kind == Streamable.Kind.Video -> MediaKind.Video
            effectiveTrack.type == Track.Type.Video ||
                effectiveTrack.type == Track.Type.VideoSong ||
                effectiveTrack.type == Track.Type.HorizontalVideo ||
                effectiveTrack.type == Track.Type.Movie ||
                effectiveTrack.type == Track.Type.Episode -> MediaKind.Video
            else -> MediaKind.Audio
        }
        return PlayableMedia(
            id = "$extensionId:${effectiveTrack.id}",
            uri = "",
            title = effectiveTrack.title,
            artist = effectiveTrack.artists.joinToString(", ") { it.name },
            album = effectiveTrack.album?.title.orEmpty(),
            artworkUri = artworkUri,
            durationMs = effectiveTrack.durationMs,
            kind = kind,
            mimeType = null,
            qualities = qualities,
            headers = artworkHeaders,
            extensionId = extensionId,
            sourceTrack = effectiveTrack,
            isStreamResolved = false,
        )
    }

    private fun persistTrackQualityPreference(
        media: PlayableMedia,
        preference: PersistedTrackQualityPreference,
    ) {
        val extId = media.extensionId ?: return
        val trackId = media.sourceTrack?.id ?: return
        scope.launch(extensions.dispatcher) {
            runCatchingNonCancellation {
                extensions.database.trackPreferences.saveQuality(extId, trackId, preference)
            }
        }
    }

    private suspend fun restoreSavedTrackQuality(
        extId: String,
        trackId: String,
        mediaId: String,
        candidates: List<Streamable>,
        sanitizedIds: List<String>,
    ): Int? {
        val savedQuality = runCatchingNonCancellation {
            extensions.database.trackPreferences.readQuality(extId, trackId)
        }.getOrNull() ?: return null
        if (savedQuality.isManual) {
            val savedIdx = savedQuality.streamableId?.let { sId ->
                candidates.indexOfFirst { it.id == sId }.takeIf { it >= 0 }
            } ?: savedQuality.qualityId?.let { qId ->
                sanitizedIds.indexOf(qId).takeIf { it >= 0 }
            } ?: return null
            val restoredQualityId = sanitizedIds[savedIdx]
            withContext(extensions.uiDispatcher) {
                session.restorePersistedManualQuality(mediaId, restoredQualityId)
            }
            return savedIdx
        }
        if (savedQuality.isAuto) {
            withContext(extensions.uiDispatcher) {
                session.restorePersistedAutoQuality(mediaId)
            }
        }
        return null
    }

    private fun isNonFallbackResolveError(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            val echoError = (current as? EchoException)?.error
            if (
                echoError == EchoError.LoginRequired ||
                echoError == EchoError.Unauthorized ||
                echoError == EchoError.RegionLocked
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private fun isHlsStreamable(streamable: Streamable): Boolean =
        streamable.mimeType?.contains("mpegurl", ignoreCase = true) == true ||
            streamable.id.contains("hls", ignoreCase = true) ||
            streamable.label?.contains("hls", ignoreCase = true) == true

    private fun buildCandidateAttemptOrder(
        candidates: List<Streamable>,
        sanitizedIds: List<String>,
        initialIndex: Int,
        excludedQualityIds: Set<String>,
    ): List<Int> {
        val remaining = candidates.indices.filter { sanitizedIds[it] !in excludedQualityIds }
        if (remaining.isEmpty()) return listOf(initialIndex)
        val start = if (initialIndex in remaining) initialIndex else remaining.first()
        val others = remaining.filter { it != start }
        val orderedOthers = if (isHlsStreamable(candidates[start])) {
            others.filterNot { isHlsStreamable(candidates[it]) } + others.filter { isHlsStreamable(candidates[it]) }
        } else {
            others
        }
        return listOf(start) + orderedOthers
    }

    /**
     * Resolves an extension-backed [PlayableMedia] by checking [Track.playability], calling
     * `loadTrack` when needed (skipping redundant calls on quality switches unless [forceRefresh]
     * is requested), restoring any saved per-track quality preference on initial load, and
     * exhaustively trying available streamables if the preferred quality fails to resolve.
     */
    suspend fun resolvePlayableMedia(
        media: PlayableMedia,
        requestedQuality: MediaQuality? = null,
        forceRefresh: Boolean = false,
        excludedQualityIds: Set<String> = emptySet(),
    ): PlayableMedia = withContext(extensions.dispatcher) {
        val extId = media.extensionId
            ?: error("Cannot resolve stream for '${media.title}': missing extensionId")
        val sourceTrack = media.sourceTrack
            ?: error("Cannot resolve stream for '${media.title}': missing track metadata")
        val handle = extensions.getExtensionSnapshot(extId)?.handle ?: run {
            extensions.initialize()
            extensions.getExtensionSnapshot(extId)?.handle
        } ?: error("Extension '$extId' is not loaded")

        val shouldLoadTrack = Capability.TrackLoad in handle.capabilities &&
            (!media.isStreamResolved || forceRefresh || sourceTrack.streamables.none(::isPlayableStreamable))
        val fullTrack = if (shouldLoadTrack) {
            val resolveGen = withContext(extensions.uiDispatcher) { persistence.currentAccountGeneration(extId) }
            handle.loadTrack(sourceTrack).also {
                withContext(extensions.uiDispatcher) { persistence.recordSyncedMediaGeneration(media.id, resolveGen) }
            }
        } else {
            sourceTrack
        }

        adaptiveQuality.ensurePlayable(fullTrack)

        val candidates = adaptiveQuality.orderStreamablesForPreference(
            streamables = fullTrack.streamables.filter(::isPlayableStreamable),
            preference = preferredStreamQuality,
        )
        if (candidates.isEmpty()) {
            error("No playable streams returned for '${fullTrack.title}'")
        }

        val usedIds = HashSet<String>(candidates.size * 2)
        val sanitizedIds = candidates.mapIndexed { index, candidate ->
            sanitizeMediaQualityId(candidate.id, index, usedIds)
        }
        var initialIndex = requestedQuality?.id?.let { reqId ->
            sanitizedIds.indexOf(reqId).takeIf { it >= 0 }
        } ?: requestedQuality?.streamableId?.let { targetId ->
            candidates.indexOfFirst { it.id == targetId }.takeIf { it >= 0 }
        }

        if (initialIndex == null && requestedQuality == null && excludedQualityIds.isEmpty()) {
            initialIndex = restoreSavedTrackQuality(
                extId = extId,
                trackId = fullTrack.id,
                mediaId = media.id,
                candidates = candidates,
                sanitizedIds = sanitizedIds,
            )
        }

        val attemptOrder = buildCandidateAttemptOrder(
            candidates = candidates,
            sanitizedIds = sanitizedIds,
            initialIndex = initialIndex ?: 0,
            excludedQualityIds = excludedQualityIds,
        )

        var chosenIndex = attemptOrder.first()
        var resolved: ResolvedStreamDescriptor? = null
        var firstError: Throwable? = null
        for (candidateIdx in attemptOrder) {
            val candidateStreamable = candidates[candidateIdx]
            try {
                val resolvedStream = handle.resolveStream(fullTrack, candidateStreamable)
                resolved = adaptiveQuality.resolveStreamDescriptor(
                    stream = resolvedStream,
                    extId = extId,
                    trackId = fullTrack.id,
                    streamableId = candidateStreamable.id,
                    fallbackMimeType = candidateStreamable.mimeType,
                )
                chosenIndex = candidateIdx
                break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Throwable) {
                if (isNonFallbackResolveError(err)) throw err
                if (firstError == null) firstError = err
            }
        }
        val winningResolved = resolved
            ?: throw (firstError ?: IllegalStateException("Unable to resolve any stream for '${fullTrack.title}'"))
        val chosenStreamable = candidates[chosenIndex]

        val kind = if (winningResolved.isVideo || chosenStreamable.kind == Streamable.Kind.Video) {
            MediaKind.Video
        } else {
            MediaKind.Audio
        }

        val updatedQualities = adaptiveQuality.buildResolvedMediaQualities(
            candidates = candidates,
            chosenIndex = chosenIndex,
            resolved = winningResolved,
            existingQualities = media.qualities,
            forceRefresh = forceRefresh,
        )

        val resolvedTrackCover = resolveCachedCustomCoverOrSelf(extId, fullTrack.cover ?: sourceTrack.cover)
        val effectiveFullTrack = if (resolvedTrackCover !== fullTrack.cover && resolvedTrackCover != null) {
            fullTrack.copy(cover = resolvedTrackCover)
        } else {
            fullTrack
        }

        media.withUpdatedTrackMetadata(
            track = effectiveFullTrack,
            fallbackCover = resolvedTrackCover,
            updateUnresolvedHeaders = false,
        ).copy(
            uri = winningResolved.uri,
            kind = kind,
            mimeType = winningResolved.audioMimeType ?: winningResolved.mimeType,
            qualities = updatedQualities,
            headers = winningResolved.headers,
            isStreamResolved = true,
            source = winningResolved.playableSource,
        )
    }

    /**
     * Replaces the player queue with [tracks] from [extensionId], starting at [startIndex].
     * Returns the created queue ID, or `null` if [tracks] is empty.
     */
    fun playTracks(
        extensionId: String,
        tracks: List<Track>,
        startIndex: Int = 0,
        queueTitle: String = "",
        shuffle: Boolean = false,
        source: QueueSource? = null,
        hasMorePages: Boolean = false,
    ): String? {
        if (tracks.isEmpty()) return null
        remoteBridge?.let {
            return it.playTracks(extensionId, tracks, startIndex, queueTitle, shuffle, source, null)
        }
        val clampedStart = startIndex.coerceIn(0, tracks.lastIndex)
        val playable = tracks.map { trackToPlayableMedia(extensionId, it) }
        val resolvedTitle = source?.title?.takeIf { it.isNotBlank() }
            ?: queueTitle.ifBlank { extensions.get(extensionId)?.name ?: "Queue" }
        val resolvedSource = source ?: QueueSource.ManualQueue(title = resolvedTitle)
        val queueId = "$extensionId:${resolvedTitle.ifBlank { "queue" }}:${tracks.first().id}:${++queueSeedSequence}"
        val seed = QueueSeed(
            id = queueId,
            title = resolvedTitle,
            items = playable,
            source = resolvedSource,
            hasMorePages = hasMorePages,
        )
        persistence.clearAllQueuePagers()
        session.replaceQueue(
            seeds = listOf(seed),
            startPlaying = true,
            startIndex = clampedStart,
            shuffle = shuffle,
        )
        return queueId
    }

    /**
     * Loads the first non-empty page from [loadPage], starts playback immediately, and registers
     * a lazy queue pager to append subsequent pages automatically as the queue nears its end.
     *
     * When [shuffle] is `true`, collects up to at least [SHUFFLE_MIN_TRACK_COUNT] tracks before
     * shuffling so the shuffled queue spans more than just the first page.
     */
    suspend fun playPagedTracks(
        extensionId: String,
        queueTitle: String,
        shuffle: Boolean = false,
        startIndex: Int = 0,
        source: QueueSource? = null,
        loadPage: suspend (cursor: String?) -> FeedPage<Track>,
    ): Result<Unit> = runDetached {
        runCatchingNonCancellation {
            val firstPage = if (shuffle) {
                loadTrackPagesForShuffle(
                    initialTracks = emptyList(),
                    initialNextCursor = null,
                    loadFirst = true,
                    loadPage = loadPage,
                )
            } else {
                loadFirstNonEmptyTrackPage(loadPage)
            }
            require(firstPage.items.isNotEmpty()) { "'$queueTitle' returned no playable tracks" }
            withContext(extensions.uiDispatcher) {
                applyFirstPagedTracksOnUi(
                    extensionId = extensionId,
                    queueTitle = queueTitle,
                    shuffle = shuffle,
                    startIndex = startIndex,
                    source = source,
                    firstPage = firstPage,
                    loadPage = loadPage,
                )
            }
        }
    }

    /**
     * Starts playback from an already-loaded feed seed, paginating further up to at least
     * [SHUFFLE_MIN_TRACK_COUNT] tracks when [shuffle] is enabled and [seed] has more pages.
     */
    suspend fun playSeededTracks(
        extensionId: String,
        seed: SeededTrackPage,
        queueTitle: String,
        shuffle: Boolean = false,
        startIndex: Int = 0,
        source: QueueSource? = null,
    ): Result<Unit> = runDetached {
        runCatchingNonCancellation {
            val loader = seed.loadPage
            val resolvedPage = if (
                shuffle &&
                loader != null &&
                seed.nextCursor != null &&
                seed.initialTracks.size < SHUFFLE_MIN_TRACK_COUNT
            ) {
                loadTrackPagesForShuffle(
                    initialTracks = seed.initialTracks,
                    initialNextCursor = seed.nextCursor,
                    loadFirst = false,
                    loadPage = { cursor ->
                        if (cursor == null) FeedPage(emptyList(), null) else loader(cursor)
                    },
                )
            } else {
                FeedPage(items = seed.initialTracks, nextCursor = seed.nextCursor)
            }
            require(resolvedPage.items.isNotEmpty()) { "'$queueTitle' returned no playable tracks" }
            withContext(extensions.uiDispatcher) {
                applyFirstPagedTracksOnUi(
                    extensionId = extensionId,
                    queueTitle = queueTitle,
                    shuffle = shuffle,
                    startIndex = startIndex,
                    source = source,
                    firstPage = resolvedPage,
                    loadPage = { cursor ->
                        if (cursor == null || loader == null) FeedPage(emptyList(), null) else loader(cursor)
                    },
                )
            }
        }
    }

    /**
     * Registers a Core-side lazy queue pager for a seeded queue initiated by an ephemeral UI window
     * so pagination continues automatically even after the UI closes to tray.
     */
    fun registerCoreQueuePagerIfSupported(
        queueId: String,
        extensionId: String,
        source: QueueSource?,
        nextCursor: String?,
    ) {
        if (remoteBridge != null) return
        if (nextCursor.isNullOrBlank() || source == null) {
            session.setQueueHasMorePages(queueId, hasMore = false)
            return
        }
        val handle = extensions.getExtensionSnapshot(extensionId)?.handle
        if (handle == null) {
            session.setQueueHasMorePages(queueId, hasMore = false)
            return
        }
        val loader: (suspend (String) -> FeedPage<Track>)? = when (source) {
            is QueueSource.Feed -> { cursor ->
                val page = handle.loadFeed(ref = source.ref, tab = null, cursor = cursor)
                FeedPage(items = page.items.extractTracks(), nextCursor = page.nextCursor)
            }
            is QueueSource.Media -> when (val item = source.item) {
                is Album -> { cursor -> handle.loadAlbumTracks(item, cursor = cursor) }
                is Playlist -> { cursor -> handle.loadPlaylistTracks(item, cursor = cursor) }
                is Radio -> { cursor -> handle.loadRadioTracks(item, cursor = cursor) }
                else -> null
            }
            else -> null
        }
        if (loader == null) {
            session.setQueueHasMorePages(queueId, hasMore = false)
            return
        }
        persistence.registerQueuePager(
            queueId = queueId,
            state = QueuePagerState(
                extensionId = extensionId,
                nextCursor = nextCursor,
                loadNextPage = loader,
            ),
        )
    }

    private fun applyFirstPagedTracksOnUi(
        extensionId: String,
        queueTitle: String,
        shuffle: Boolean,
        startIndex: Int,
        source: QueueSource?,
        firstPage: FeedPage<Track>,
        loadPage: suspend (cursor: String?) -> FeedPage<Track>,
    ) {
        remoteBridge?.let { bridge ->
            bridge.playTracks(
                extensionId = extensionId,
                tracks = firstPage.items,
                startIndex = startIndex,
                queueTitle = queueTitle,
                shuffle = shuffle,
                source = source,
                nextCursor = firstPage.nextCursor,
            )
            return
        }
        val nextCursor = firstPage.nextCursor
        val queueId = playTracks(
            extensionId = extensionId,
            tracks = firstPage.items,
            startIndex = startIndex,
            queueTitle = queueTitle,
            shuffle = shuffle,
            source = source,
            hasMorePages = nextCursor != null,
        ) ?: return
        if (nextCursor == null) return
        persistence.registerQueuePager(
            queueId = queueId,
            state = QueuePagerState(
                extensionId = extensionId,
                nextCursor = nextCursor,
                loadNextPage = { next -> loadPage(next) },
            ),
        )
        if (firstPage.items.size <= QUEUE_PREFETCH_THRESHOLD) {
            persistence.loadNextQueuePage(queueId)
        }
    }

    /**
     * Plays a paged [FeedRef] resolved via `feeds { ... }`, forwarding [activeQuery] when [feed]
     * does not already declare its own query.
     */
    suspend fun playFeedTracks(
        extensionId: String,
        feed: FeedRef,
        queueTitle: String,
        shuffle: Boolean = false,
        activeQuery: FeedQuery? = null,
        source: QueueSource? = null,
    ): Result<Unit> {
        remoteBridge?.let {
            return it.playFeedTracks(extensionId, feed, queueTitle, shuffle, activeQuery, source)
        }
        return runDetached {
            runCatchingNonCancellation {
                val request = resolveFeedQueueRequest(extensionId, feed, queueTitle, activeQuery, source)
                playPagedTracks(
                    extensionId = extensionId,
                    queueTitle = request.resolvedTitle,
                    shuffle = shuffle,
                    source = request.resolvedSource,
                ) { cursor ->
                    val page = request.handle.loadFeed(ref = request.effectiveRef, tab = null, cursor = cursor)
                    FeedPage(items = page.items.extractTracks(), nextCursor = page.nextCursor)
                }.getOrThrow()
            }
        }
    }

    fun playTrack(
        extensionId: String,
        track: Track,
        queueTitle: String = "",
        source: QueueSource? = null,
    ) {
        remoteBridge?.let {
            it.playTrack(extensionId, track, queueTitle, source)
            return
        }
        val resolvedSource = source ?: singleTrackSource(extensionId, track)
        playTracks(
            extensionId = extensionId,
            tracks = listOf(track),
            startIndex = 0,
            queueTitle = queueTitle.ifBlank { resolvedSource.title },
            source = resolvedSource,
        )
    }

    fun playNext(extensionId: String, track: Track) {
        remoteBridge?.let {
            it.playNext(extensionId, track)
            return
        }
        session.enqueueNext(
            media = trackToPlayableMedia(extensionId, track),
            source = singleTrackSource(extensionId, track),
        )
    }

    fun addToQueue(extensionId: String, track: Track) {
        remoteBridge?.let {
            it.addToQueue(extensionId, track)
            return
        }
        session.addToQueue(
            media = trackToPlayableMedia(extensionId, track),
            source = singleTrackSource(extensionId, track),
        )
    }

    /**
     * Resolves playable tracks for any [MediaItem] and inserts them either next up ([next] = `true`)
     * or at the bottom of the queue ([next] = `false`). Returns the number of queued tracks.
     */
    suspend fun enqueueMediaItem(
        extensionId: String,
        item: MediaItem,
        next: Boolean,
    ): Result<Int> {
        remoteBridge?.let { return it.enqueueMediaItem(extensionId, item, next) }
        return runDetached {
            runCatchingNonCancellation {
                val handle = extensions.requireLoadedHandle(extensionId)
                val source: QueueSource = if (item is Track) {
                    singleTrackSource(extensionId, item, extensionName = handle.info.name)
                } else {
                    QueueSource.Media(extensionId = extensionId, item = item)
                }
                val tracks = resolveTracksForMediaItem(handle, item)
                require(tracks.isNotEmpty()) { "'${item.title}' returned no playable tracks" }
                withContext(extensions.uiDispatcher) {
                    enqueuePlayableTracks(extensionId, tracks, source, next)
                }
            }
        }
    }

    /**
     * Loads the first playable track page from [feed] and inserts the tracks next up ([next] = `true`)
     * or at the bottom of the queue ([next] = `false`). Returns the number of queued tracks.
     */
    suspend fun enqueueFeedTracks(
        extensionId: String,
        feed: FeedRef,
        queueTitle: String,
        next: Boolean,
        activeQuery: FeedQuery? = null,
        source: QueueSource? = null,
    ): Result<Int> {
        remoteBridge?.let {
            return it.enqueueFeedTracks(extensionId, feed, queueTitle, next, activeQuery, source)
        }
        return runDetached {
            runCatchingNonCancellation {
                val request = resolveFeedQueueRequest(extensionId, feed, queueTitle, activeQuery, source)
                val tracks = loadFirstNonEmptyTrackBatch { cursor ->
                    val page = request.handle.loadFeed(ref = request.effectiveRef, tab = null, cursor = cursor)
                    FeedPage(items = page.items.extractTracks(), nextCursor = page.nextCursor)
                }
                require(tracks.isNotEmpty()) { "'${request.resolvedTitle}' returned no playable tracks" }
                withContext(extensions.uiDispatcher) {
                    enqueuePlayableTracks(extensionId, tracks, request.resolvedSource, next)
                }
            }
        }
    }

    suspend fun startRadio(
        extensionId: String,
        item: Actionable,
        context: Actionable? = null,
        shuffle: Boolean = false,
    ): Result<Unit> {
        remoteBridge?.let { return it.startRadio(extensionId, item, context, shuffle) }
        return runDetached {
            runCatchingNonCancellation {
                val handle = extensions.requireLoadedHandle(extensionId)
                if (Capability.Radio !in handle.capabilities) {
                    throw EchoError.NotSupported.asException("Radio is not supported by ${handle.info.name}")
                }
                val radio = handle.radioFrom(item, context)
                val seenFilter = RadioTrackFilter()
                playPagedTracks(
                    extensionId = extensionId,
                    queueTitle = radio.title,
                    shuffle = shuffle,
                    source = QueueSource.Media(extensionId = extensionId, item = radio),
                ) { cursor ->
                    val page = handle.loadRadioTracks(radio, cursor = cursor)
                    FeedPage(
                        items = seenFilter.filterFresh(page.items),
                        nextCursor = page.nextCursor,
                    )
                }.getOrThrow()
            }
        }
    }

    /**
     * Resolves and starts playback for any [MediaItem] (single [Track] or container [Album],
     * [Playlist], [Radio], [Artist]).
     */
    suspend fun playMediaItem(
        extensionId: String,
        item: MediaItem,
        shuffle: Boolean = false,
    ): Result<Unit> {
        remoteBridge?.let { return it.playMediaItem(extensionId, item, shuffle) }
        return runDetached {
            runCatchingNonCancellation {
                val handle = extensions.requireLoadedHandle(extensionId)
                playResolvedMediaItem(extensionId, handle, item, shuffle)
            }
        }
    }

    /**
     * Queries active lyrics-capable extensions (or only [extensionIdFilter] when specified)
     * for lyrics matching [track], backed by Echo's persistent
     * [dev.brahmkshatriya.echo.app.storage.EchoLyricsCacheRepository].
     */
    suspend fun loadLyricsForTrack(
        track: Track,
        trackExtensionId: String = "",
        mediaUri: String = track.id,
        forceRefresh: Boolean = false,
        extensionIdFilter: String? = null,
    ): LyricsQueryResult = lyrics.loadLyricsForTrack(
        track = track,
        trackExtensionId = trackExtensionId,
        mediaUri = mediaUri,
        forceRefresh = forceRefresh,
        extensionIdFilter = extensionIdFilter,
    )

    /**
     * Persists the user's chosen lyrics item (or explicit deselection when [item] is `null`)
     * along with its visual sync [offsetMs] for a track.
     */
    suspend fun saveLyricsSelection(
        trackExtensionId: String?,
        trackId: String,
        item: LyricsSelectionItem?,
        offsetMs: Long = 0L,
        recordInHistory: Boolean = false,
    ) = lyrics.saveLyricsSelection(trackExtensionId, trackId, item, offsetMs, recordInHistory)

    /**
     * Records [item] in the per-track past selected lyrics history.
     */
    suspend fun recordLyricsSelectionHistory(
        trackExtensionId: String?,
        trackId: String,
        item: LyricsSelectionItem,
        offsetMs: Long = 0L,
    ) = lyrics.recordLyricsSelectionHistory(trackExtensionId, trackId, item, offsetMs)

    /**
     * Fire-and-forget variant of [recordLyricsSelectionHistory] safe to call from disposal hooks
     * after a UI coroutine scope has been cancelled.
     */
    fun enqueueLyricsSelectionHistory(
        trackExtensionId: String?,
        trackId: String,
        item: LyricsSelectionItem,
        offsetMs: Long = 0L,
    ) {
        scope.launch(extensions.dispatcher) {
            lyrics.recordLyricsSelectionHistory(trackExtensionId, trackId, item, offsetMs)
        }
    }

    /**
     * Removes [item] from the per-track past selected lyrics history.
     */
    suspend fun deleteLyricsSelectionHistory(
        trackExtensionId: String?,
        trackId: String,
        item: LyricsSelectionItem,
    ) = lyrics.deleteLyricsSelectionHistory(trackExtensionId, trackId, item)

    /**
     * Records a manual lyrics search [query] for a track.
     */
    suspend fun recordLyricsSearchHistory(
        trackExtensionId: String?,
        trackId: String,
        query: String,
        extensionId: String? = null,
        extensionName: String? = null,
    ) = lyrics.recordLyricsSearchHistory(trackExtensionId, trackId, query, extensionId, extensionName)

    /**
     * Removes a manual lyrics search [query] from a track's history.
     */
    suspend fun deleteLyricsSearchHistory(
        trackExtensionId: String?,
        trackId: String,
        query: String,
    ) = lyrics.deleteLyricsSearchHistory(trackExtensionId, trackId, query)

    /**
     * Searches active lyrics-capable extensions (or only [extensionIdFilter] when specified)
     * by free-text [query] in parallel.
     */
    suspend fun searchLyrics(
        query: String,
        mediaUri: String = "",
        extensionIdFilter: String? = null,
    ): LyricsQueryResult = lyrics.searchLyrics(query, mediaUri, extensionIdFilter)

    suspend fun loadTrackChapters(
        extensionId: String,
        track: Track,
    ): List<Chapter> = trackExtras.loadChapters(extensionId, track)

    suspend fun loadTrackSubtitleCues(
        extensionId: String,
        track: Track,
        streamable: Streamable,
    ): List<SubtitleCue> = trackExtras.loadSubtitleCues(extensionId, track, streamable)

    private suspend fun <T> runDetached(block: suspend CoroutineScope.() -> T): T =
        scope.async(extensions.dispatcher, block = block).await()

    private fun singleTrackSource(
        extensionId: String,
        track: Track,
        extensionName: String? = (extensions.getExtensionSnapshot(extensionId) ?: extensions.get(extensionId))?.name,
    ): QueueSource.SingleTrack = QueueSource.SingleTrack(
        extensionId = extensionId,
        track = track,
        extensionName = extensionName,
    )

    private fun enqueuePlayableTracks(
        extensionId: String,
        tracks: List<Track>,
        source: QueueSource,
        next: Boolean,
    ): Int {
        val playable = tracks.map { trackToPlayableMedia(extensionId, it) }
        if (next) {
            session.enqueueNext(playable, source = source)
        } else {
            session.addToQueue(playable, source = source)
        }
        return playable.size
    }

    private fun resolveFeedQueueRequest(
        extensionId: String,
        feed: FeedRef,
        queueTitle: String,
        activeQuery: FeedQuery?,
        source: QueueSource?,
    ): ResolvedFeedQueueRequest {
        val handle = extensions.requireLoadedHandle(extensionId)
        val effectiveRef = if (feed.query == null && activeQuery != null && !activeQuery.isEmpty) {
            feed.copy(query = activeQuery)
        } else {
            feed
        }
        val resolvedTitle = queueTitle.ifBlank { effectiveRef.title.orEmpty().ifBlank { handle.info.name } }
        val resolvedSource = source ?: QueueSource.Feed(
            extensionId = extensionId,
            ref = effectiveRef,
            title = resolvedTitle,
        )
        return ResolvedFeedQueueRequest(
            handle = handle,
            effectiveRef = effectiveRef,
            resolvedTitle = resolvedTitle,
            resolvedSource = resolvedSource,
        )
    }

    private fun handleRadioRequest(media: PlayableMedia) {
        val extId = media.extensionId ?: return
        val track = media.sourceTrack ?: return
        val context = session.sourceFor(session.currentEntryId)?.mediaContext
        scope.launch {
            startRadio(extId, track, context = context).onFailure { err ->
                session.reportError(
                    title = "Could not start radio for '${track.title}'",
                    error = err,
                    entryId = session.currentEntryId,
                    extensionId = extId,
                    header = "Extension Error",
                    onRetry = { handleRadioRequest(media) },
                )
            }
        }
    }

    private fun startAutoRadioObserver() {
        autoRadioObserverJob?.cancel()
        autoRadioObserverJob = scope.launch {
            snapshotFlow { session.queueGeneration to resolveAutoRadioTrigger() }
                .distinctUntilChanged()
                .collect { [generation, trigger] ->
                    if (lastAutoRadioQueueGeneration != generation) {
                        lastAutoRadioQueueGeneration = generation
                        attemptedAutoRadioEntryIds.clear()
                        autoRadioJob?.cancel()
                        autoRadioJob = null
                    }
                    if (trigger == null) return@collect
                    if (!attemptedAutoRadioEntryIds.add(trigger.queueGeneration to trigger.lastEntryId)) {
                        return@collect
                    }
                    autoRadioJob?.cancel()
                    autoRadioJob = scope.launch {
                        loadAndAppendAutoRadio(trigger)
                    }
                }
        }
    }

    private fun resolveAutoRadioTrigger(): AutoRadioTrigger? {
        if (!autoStartRadioState.value) return null
        if (!session.hasActivatedPlayback && !session.isPlaying) return null
        val lastQueue = session.queues.lastOrNull() ?: return null
        if (lastQueue.hasMorePages || lastQueue.repeatMode != RepeatMode.Off) return null
        val lastEntry = lastQueue.entries.lastOrNull() ?: return null
        if (session.currentEntryId != lastEntry.id) return null
        val extensionId = lastEntry.media.extensionId ?: return null
        if (lastEntry.media.sourceTrack == null) return null
        val handle = extensions.get(extensionId)?.handle ?: return null
        if (Capability.Radio !in handle.capabilities) return null
        return AutoRadioTrigger(
            queueGeneration = session.queueGeneration,
            queueId = lastQueue.id,
            lastEntryId = lastEntry.id,
            extensionId = extensionId,
            handle = handle,
        )
    }

    private fun captureAutoRadioContext(trigger: AutoRadioTrigger): AutoRadioContextSnapshot? {
        if (!autoStartRadio || session.queueGeneration != trigger.queueGeneration) return null
        val lastQueue = session.queues.lastOrNull()?.takeIf { it.id == trigger.queueId } ?: return null
        val lastEntry = lastQueue.entries.lastOrNull()?.takeIf { it.id == trigger.lastEntryId } ?: return null
        val seed = resolveAutoRadioSeed(lastEntry, session.sourceFor(lastEntry.id)) ?: return null
        val existingTracks = session.entries.mapNotNull { it.media.sourceTrack }
        return AutoRadioContextSnapshot(seed = seed, existingTracks = existingTracks)
    }

    private suspend fun loadAndAppendAutoRadio(trigger: AutoRadioTrigger) {
        runCatchingNonCancellation {
            val snapshot = withContext(extensions.uiDispatcher) {
                captureAutoRadioContext(trigger)
            } ?: return@runCatchingNonCancellation
            val loaded = fetchAutoRadioTracks(
                handle = trigger.handle,
                queueId = trigger.queueId,
                entryId = trigger.lastEntryId,
                seed = snapshot.seed,
                existingTracks = snapshot.existingTracks,
            ) ?: return@runCatchingNonCancellation
            if (loaded.page.items.isEmpty()) return@runCatchingNonCancellation
            withContext(extensions.uiDispatcher) {
                appendAutoRadioQueueOnUi(trigger, loaded)
            }
        }
        // Auto-radio is best-effort; never interrupt playback.
    }

    private suspend fun fetchAutoRadioTracks(
        handle: EchoExtensionHandle,
        queueId: String,
        entryId: Int,
        seed: AutoRadioSeed,
        existingTracks: List<Track>,
    ): LoadedAutoRadio? {
        if (seed.seedIsContainer) {
            val containerResult = runCatchingNonCancellation {
                val radioedTracks = listOf(seed.seedTrack)
                val primaryFilter = RadioTrackFilter(
                    initialTracks = existingTracks,
                    matchBySignatureTracks = radioedTracks,
                )
                val radioedOnlyFilter = RadioTrackFilter(matchBySignatureTracks = radioedTracks)
                withContext(extensions.dispatcher) {
                    val radio = handle.radioFrom(seed.primaryItem, null)
                    val batch = loadAutoRadioBatch(handle, radio, primaryFilter, radioedOnlyFilter)
                    LoadedAutoRadio(
                        radio = radio,
                        queueTitle = seed.radioName,
                        page = batch.page,
                        seenFilter = batch.seenFilter,
                        radioedTracks = radioedTracks,
                    )
                }
            }.getOrNull()
            if (containerResult != null && containerResult.page.items.isNotEmpty()) {
                return containerResult
            }
        }
        val loadedTrack = resolveLoadedTrackForAutoRadio(
            handle = handle,
            track = seed.seedTrack,
            queueId = queueId,
            entryId = entryId,
        ) ?: return null
        val queueTitle = if (seed.seedIsContainer) {
            seed.radioName
        } else {
            formatRadioQueueTitle(loadedTrack.title.ifBlank { seed.seedTrack.title })
        }
        val radioedTracks = listOf(seed.seedTrack, loadedTrack)
        val primaryFilter = RadioTrackFilter(
            initialTracks = existingTracks,
            matchBySignatureTracks = radioedTracks,
        )
        val radioedOnlyFilter = RadioTrackFilter(matchBySignatureTracks = radioedTracks)
        return withContext(extensions.dispatcher) {
            val radio = handle.radioFrom(loadedTrack, seed.fallbackContext)
            val batch = loadAutoRadioBatch(handle, radio, primaryFilter, radioedOnlyFilter)
            LoadedAutoRadio(
                radio = radio,
                queueTitle = queueTitle,
                page = batch.page,
                seenFilter = batch.seenFilter,
                radioedTracks = radioedTracks,
            )
        }
    }

    private suspend fun loadAutoRadioBatch(
        handle: EchoExtensionHandle,
        radio: Radio,
        primaryFilter: RadioTrackFilter,
        radioedOnlyFilter: RadioTrackFilter,
    ): FilteredRadioBatch {
        var cursor: String? = null
        var attempts = 0
        var fallbackBatch: FilteredRadioBatch? = null
        while (attempts < MAX_EMPTY_QUEUE_PAGES) {
            val page = handle.loadRadioTracks(radio, cursor = cursor)
            val nextCursor = page.nextCursor?.takeIf { it.isNotBlank() && it != cursor }
            attempts++
            val freshTracks = primaryFilter.filterFresh(page.items)
            if (freshTracks.isNotEmpty()) {
                return FilteredRadioBatch(
                    page = FeedPage(items = freshTracks, nextCursor = nextCursor),
                    seenFilter = primaryFilter,
                )
            }
            if (fallbackBatch == null) {
                val fallbackFilter = radioedOnlyFilter.copy()
                val nonRadioedTracks = fallbackFilter.filterFresh(page.items)
                if (nonRadioedTracks.isNotEmpty()) {
                    fallbackBatch = FilteredRadioBatch(
                        page = FeedPage(items = nonRadioedTracks, nextCursor = nextCursor),
                        seenFilter = fallbackFilter,
                    )
                }
            }
            if (nextCursor == null) break
            cursor = nextCursor
        }
        return fallbackBatch ?: FilteredRadioBatch(
            page = FeedPage(items = emptyList(), nextCursor = null),
            seenFilter = primaryFilter,
        )
    }

    private fun appendAutoRadioQueueOnUi(
        trigger: AutoRadioTrigger,
        loaded: LoadedAutoRadio,
    ) {
        if (!autoStartRadio || session.queueGeneration != trigger.queueGeneration) return
        val latestLastQueue = session.queues.lastOrNull() ?: return
        if (latestLastQueue.id != trigger.queueId) return
        val latestLastEntry = latestLastQueue.entries.lastOrNull() ?: return
        if (latestLastEntry.id != trigger.lastEntryId) return
        if (latestLastQueue.hasMorePages || latestLastQueue.repeatMode != RepeatMode.Off) return

        val liveRadioedTracks = buildList {
            addAll(loaded.radioedTracks)
            latestLastEntry.media.sourceTrack?.let(::add)
        }
        val liveRadioedFilter = RadioTrackFilter(matchBySignatureTracks = liveRadioedTracks)
        liveRadioedTracks.forEach(loaded.seenFilter::blockTrack)
        val filteredItems = loaded.page.items.filterNot(liveRadioedFilter::isBlocked)
        if (filteredItems.isEmpty()) return

        val radioQueueId = "${trigger.extensionId}:radio:${loaded.radio.id}:${++queueSeedSequence}"
        val radioSource = QueueSource.Media(
            extensionId = trigger.extensionId,
            item = loaded.radio,
            title = loaded.queueTitle,
        )
        val playableItems = filteredItems.map { trackToPlayableMedia(trigger.extensionId, it) }
        val nextCursor = loaded.page.nextCursor
        val appended = session.appendQueueGroup(
            QueueSeed(
                id = radioQueueId,
                title = loaded.queueTitle,
                items = playableItems,
                source = radioSource,
                hasMorePages = nextCursor != null,
            ),
        )
        if (!appended || nextCursor == null) return
        val pagerFilter = loaded.seenFilter
        persistence.registerQueuePager(
            queueId = radioQueueId,
            state = QueuePagerState(
                extensionId = trigger.extensionId,
                nextCursor = nextCursor,
                loadNextPage = { cursor ->
                    val page = trigger.handle.loadRadioTracks(loaded.radio, cursor = cursor)
                    FeedPage(
                        items = pagerFilter.filterFresh(page.items),
                        nextCursor = page.nextCursor,
                    )
                },
            ),
        )
    }

    private suspend fun resolveLoadedTrackForAutoRadio(
        handle: EchoExtensionHandle,
        track: Track,
        queueId: String,
        entryId: Int,
    ): Track? {
        if (Capability.TrackLoad !in handle.capabilities) return track
        val observed = withTimeoutOrNull(AUTO_RADIO_TRACK_LOAD_WAIT_MS.milliseconds) {
            snapshotFlow {
                val queue = session.queues.firstOrNull { it.id == queueId }
                    ?: return@snapshotFlow Pair(false, null as Track?)
                val entry = queue.entries.firstOrNull { it.id == entryId }
                    ?: return@snapshotFlow Pair(false, null as Track?)
                if (entry.media.isStreamResolved) {
                    Pair(true, entry.media.sourceTrack)
                } else {
                    null
                }
            }.first { it != null }
        }
        if (observed != null) {
            return if (observed.first) observed.second ?: track else null
        }
        if (session.entry(entryId) == null) return null
        return withContext(extensions.dispatcher) { handle.loadTrack(track) }
    }

    private suspend fun resolveTracksForMediaItem(
        handle: EchoExtensionHandle,
        item: MediaItem,
    ): List<Track> = when (item) {
        is Track -> listOf(item)
        is Radio -> loadFirstNonEmptyTrackBatch { cursor -> handle.loadRadioTracks(item, cursor = cursor) }
        is Album -> loadFirstNonEmptyTrackBatch { cursor -> handle.loadAlbumTracks(item, cursor = cursor) }
        is Playlist -> loadFirstNonEmptyTrackBatch { cursor -> handle.loadPlaylistTracks(item, cursor = cursor) }
        is Artist -> resolveArtistTracks(handle, item)
    }

    private suspend fun resolveArtistTracks(
        handle: EchoExtensionHandle,
        artist: Artist,
    ): List<Track> {
        val feedTracks = loadArtistFeedTracks(handle, artist)
        if (feedTracks.isNotEmpty()) return feedTracks
        if (Capability.Radio !in handle.capabilities) return emptyList()
        val radio = handle.radioFrom(artist, null)
        return loadFirstNonEmptyTrackBatch { cursor -> handle.loadRadioTracks(radio, cursor = cursor) }
    }

    private suspend fun loadArtistFeedTracks(
        handle: EchoExtensionHandle,
        artist: Artist,
    ): List<Track> {
        if (Capability.ArtistFeed !in handle.capabilities) return emptyList()
        val page = try {
            handle.loadArtistFeed(artist, null, null)
        } catch (e: EchoException) {
            if (e.error == EchoError.NotSupported) null else throw e
        }
        return page?.items.orEmpty().extractTracks()
    }

    private suspend fun loadTrackPagesForShuffle(
        initialTracks: List<Track>,
        initialNextCursor: String?,
        loadFirst: Boolean,
        loadPage: suspend (cursor: String?) -> FeedPage<Track>,
    ): FeedPage<Track> = coroutineScope {
        val loadingNoticeJob = launch {
            delay(SHUFFLE_LOADING_SNACKBAR_DELAY_MS.milliseconds)
            extensions.postMessage("echo", "Loading tracks to shuffle…")
        }
        try {
            val collected = ArrayList<Track>(initialTracks.size.coerceAtLeast(64))
            collected.addAll(initialTracks)
            val seenCursors = HashSet<String>()
            var cursor: String? = initialNextCursor
            var shouldFetchFirst = loadFirst
            var pagesLoaded = 0
            var consecutiveEmpty = 0

            while (collected.size < SHUFFLE_MIN_TRACK_COUNT && pagesLoaded < MAX_SHUFFLE_PAGES) {
                if (!shouldFetchFirst && cursor == null) break
                val requestCursor = if (shouldFetchFirst) null else cursor
                shouldFetchFirst = false
                if (requestCursor != null && !seenCursors.add(requestCursor)) {
                    cursor = null
                    break
                }
                val page = loadPage(requestCursor)
                pagesLoaded++
                if (page.items.isEmpty()) {
                    consecutiveEmpty++
                } else {
                    consecutiveEmpty = 0
                    collected.addAll(page.items)
                }
                val next = page.nextCursor?.takeIf { it.isNotBlank() && it != requestCursor }
                cursor = next
                if (next == null || consecutiveEmpty >= MAX_CONSECUTIVE_EMPTY_SHUFFLE_PAGES) break
            }
            FeedPage(items = collected, nextCursor = cursor)
        } finally {
            loadingNoticeJob.cancel()
        }
    }

    private suspend fun loadFirstNonEmptyTrackPage(
        loadPage: suspend (cursor: String?) -> FeedPage<Track>,
    ): FeedPage<Track> {
        var cursor: String? = null
        var nextCursor: String? = null
        var attempts = 0
        while (attempts < MAX_EMPTY_QUEUE_PAGES) {
            val page = loadPage(cursor)
            nextCursor = page.nextCursor
            attempts++
            if (page.items.isNotEmpty()) {
                return FeedPage(items = page.items, nextCursor = nextCursor)
            }
            if (nextCursor == null) break
            cursor = nextCursor
        }
        return FeedPage(items = emptyList(), nextCursor = nextCursor)
    }

    private suspend fun loadFirstNonEmptyTrackBatch(
        loadPage: suspend (cursor: String?) -> FeedPage<Track>,
    ): List<Track> = loadFirstNonEmptyTrackPage(loadPage).items

    private suspend fun playResolvedMediaItem(
        extensionId: String,
        handle: EchoExtensionHandle,
        item: MediaItem,
        shuffle: Boolean,
    ) {
        when (item) {
            is Track -> withContext(extensions.uiDispatcher) {
                playTrack(
                    extensionId = extensionId,
                    track = item,
                    source = singleTrackSource(extensionId, item, extensionName = handle.info.name),
                )
            }
            is Radio -> playPagedTracks(
                extensionId = extensionId,
                queueTitle = item.title,
                shuffle = shuffle,
                source = QueueSource.Media(extensionId = extensionId, item = item),
            ) { cursor -> handle.loadRadioTracks(item, cursor = cursor) }.getOrThrow()
            is Album -> playPagedTracks(
                extensionId = extensionId,
                queueTitle = item.title,
                shuffle = shuffle,
                source = QueueSource.Media(extensionId = extensionId, item = item),
            ) { cursor -> handle.loadAlbumTracks(item, cursor = cursor) }.getOrThrow()
            is Playlist -> playPagedTracks(
                extensionId = extensionId,
                queueTitle = item.title,
                shuffle = shuffle,
                source = QueueSource.Media(extensionId = extensionId, item = item),
            ) { cursor -> handle.loadPlaylistTracks(item, cursor = cursor) }.getOrThrow()
            is Artist -> playArtistTracks(extensionId, handle, item, shuffle)
        }
    }

    private suspend fun playArtistTracks(
        extensionId: String,
        handle: EchoExtensionHandle,
        artist: Artist,
        shuffle: Boolean,
    ) {
        val feedTracks = loadArtistFeedTracks(handle, artist)
        if (feedTracks.isNotEmpty()) {
            withContext(extensions.uiDispatcher) {
                playTracks(
                    extensionId = extensionId,
                    tracks = feedTracks,
                    startIndex = 0,
                    queueTitle = artist.name,
                    shuffle = shuffle,
                    source = QueueSource.Media(extensionId = extensionId, item = artist),
                )
            }
        } else {
            startRadio(extensionId, artist, shuffle = shuffle).getOrThrow()
        }
    }
}

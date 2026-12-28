package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.playback.MediaQuality
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlaybackResumptionSnapshot
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.QueueSeed
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.playback.extractDisplayUri
import dev.brahmkshatriya.echo.app.playback.isPlayableStreamable
import dev.brahmkshatriya.echo.app.playback.sanitizeMediaQualityId
import dev.brahmkshatriya.echo.app.playback.withUpdatedTrackMetadata
import dev.brahmkshatriya.echo.app.settings.StreamQualityPreference
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectionItem
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.models.extractTracks
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val SHUFFLE_MIN_TRACK_COUNT = 1_000
private const val SHUFFLE_LOADING_SNACKBAR_DELAY_MS = 2_000L
private const val MAX_SHUFFLE_PAGES = 200
private const val MAX_CONSECUTIVE_EMPTY_SHUFFLE_PAGES = 4

data class SeededTrackPage(
    val initialTracks: List<Track>,
    val nextCursor: String?,
    val loadPage: (suspend (cursor: String) -> FeedPage<Track>)?,
)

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
) {
    private data class ResolvedFeedQueueRequest(
        val handle: EchoExtensionHandle,
        val effectiveRef: FeedRef,
        val resolvedTitle: String,
        val resolvedSource: QueueSource,
    )

    private var attached = false
    private var queueSeedSequence = 0L
    private var autoRadioJob: Job? = null

    private val adaptiveQuality = ExtensionAdaptiveQualityCoordinator(
        session = session,
        scope = scope,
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

    var preferredStreamQuality: StreamQualityPreference = StreamQualityPreference.Highest
        set(value) {
            if (field == value) return
            field = value
            adaptiveQuality.onPreferredQualityChanged(value, attached)
        }

    var preferredPlayerExtensionId by mutableStateOf<String?>(null)
    var autoStartRadio: Boolean = true

    val keepPlayerQueue: Boolean
        get() = persistence.keepPlayerQueue

    var onResumableStateChanged: ((Boolean) -> Unit)?
        get() = persistence.onResumableStateChanged
        set(value) {
            persistence.onResumableStateChanged = value
        }

    fun setKeepPlayerQueue(enabled: Boolean) = persistence.updateKeepPlayerQueue(enabled)

    fun attach() {
        if (attached) return
        attached = true

        session.mediaResolver = ::resolvePlayableMedia
        session.onRadioRequest = ::handleRadioRequest

        adaptiveQuality.attach(preferredStreamQuality)
        persistence.attach()
        tracker.attach()
    }

    suspend fun flushPlaybackPosition() {
        persistence.flushCurrentPosition()
    }

    fun close() {
        autoRadioJob?.cancel()
        autoRadioJob = null
        adaptiveQuality.close()
    }

    suspend fun handlePlaybackResumption(forPlayback: Boolean): PlaybackResumptionSnapshot? =
        persistence.handlePlaybackResumption(forPlayback)

    suspend fun ensureReadyForPlayback() {
        persistence.ensureReadyForPlayback()
    }

    /**
     * Converts a domain [Track] into a lazy [PlayableMedia] whose actual stream URI is resolved
     * by [dev.brahmkshatriya.echo.app.playback.PlaybackEngine] only when playback prepares it.
     */
    fun trackToPlayableMedia(extensionId: String, track: Track): PlayableMedia {
        val artworkUri = track.cover.extractDisplayUri()
        val artworkHeaders = (track.cover as? ImageSource.Url)?.headers.orEmpty()
        val playableStreamables = adaptiveQuality.orderStreamablesForPreference(
            streamables = track.streamables.filter(::isPlayableStreamable),
            preference = preferredStreamQuality,
        )
        val qualities = adaptiveQuality.buildUnresolvedMediaQualities(playableStreamables)
        val kind = when {
            playableStreamables.firstOrNull()?.kind == Streamable.Kind.Video -> MediaKind.Video
            track.type == Track.Type.Video ||
                track.type == Track.Type.VideoSong ||
                track.type == Track.Type.HorizontalVideo -> MediaKind.Video
            else -> MediaKind.Audio
        }
        return PlayableMedia(
            id = "$extensionId:${track.id}",
            uri = "",
            title = track.title,
            artist = track.artists.joinToString(", ") { it.name },
            album = track.album?.title.orEmpty(),
            artworkUri = artworkUri,
            durationMs = track.durationMs,
            kind = kind,
            mimeType = null,
            qualities = qualities,
            headers = artworkHeaders,
            extensionId = extensionId,
            sourceTrack = track,
            isStreamResolved = false,
        )
    }

    /**
     * Resolves an extension-backed [PlayableMedia] by checking [Track.playability], calling
     * `loadTrack` when needed (skipping redundant calls on quality switches unless [forceRefresh]
     * is requested), re-checking [Track.playability], and calling `resolveStream` for
     * [requestedQuality].
     */
    suspend fun resolvePlayableMedia(
        media: PlayableMedia,
        requestedQuality: MediaQuality? = null,
        forceRefresh: Boolean = false,
    ): PlayableMedia = withContext(extensions.dispatcher) {
        val extId = media.extensionId
            ?: error("Cannot resolve stream for '${media.title}': missing extensionId")
        val sourceTrack = media.sourceTrack
            ?: error("Cannot resolve stream for '${media.title}': missing track metadata")
        val handle = extensions.getExtensionSnapshot(extId)?.handle ?: run {
            extensions.initialize()
            extensions.getExtensionSnapshot(extId)?.handle
        } ?: error("Extension '$extId' is not loaded")

        adaptiveQuality.ensurePlayable(sourceTrack)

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
        val chosenIndex = requestedQuality?.id?.let { reqId ->
            sanitizedIds.indexOf(reqId).takeIf { it >= 0 }
        } ?: requestedQuality?.streamableId?.let { targetId ->
            candidates.indexOfFirst { it.id == targetId }.takeIf { it >= 0 }
        } ?: 0
        val chosenStreamable = candidates[chosenIndex]

        val resolvedStream = handle.resolveStream(fullTrack, chosenStreamable)
        val resolved = adaptiveQuality.resolveStreamDescriptor(
            stream = resolvedStream,
            extId = extId,
            trackId = fullTrack.id,
            streamableId = chosenStreamable.id,
            fallbackMimeType = chosenStreamable.mimeType,
        )
        val kind = if (resolved.isVideo || chosenStreamable.kind == Streamable.Kind.Video) {
            MediaKind.Video
        } else {
            MediaKind.Audio
        }

        val updatedQualities = adaptiveQuality.buildResolvedMediaQualities(
            candidates = candidates,
            chosenIndex = chosenIndex,
            resolved = resolved,
            existingQualities = media.qualities,
            forceRefresh = forceRefresh,
        )

        media.withUpdatedTrackMetadata(
            track = fullTrack,
            fallbackCover = sourceTrack.cover,
            updateUnresolvedHeaders = false,
        ).copy(
            uri = resolved.uri,
            kind = kind,
            mimeType = resolved.audioMimeType ?: resolved.mimeType,
            qualities = updatedQualities,
            headers = resolved.headers,
            isStreamResolved = true,
            source = resolved.playableSource,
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
    ): String? {
        if (tracks.isEmpty()) return null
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

    private fun applyFirstPagedTracksOnUi(
        extensionId: String,
        queueTitle: String,
        shuffle: Boolean,
        startIndex: Int,
        source: QueueSource?,
        firstPage: FeedPage<Track>,
        loadPage: suspend (cursor: String?) -> FeedPage<Track>,
    ) {
        val queueId = playTracks(
            extensionId = extensionId,
            tracks = firstPage.items,
            startIndex = startIndex,
            queueTitle = queueTitle,
            shuffle = shuffle,
            source = source,
        ) ?: return
        val nextCursor = firstPage.nextCursor ?: return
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
    ): Result<Unit> = runDetached {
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

    fun playTrack(
        extensionId: String,
        track: Track,
        queueTitle: String = "",
        source: QueueSource? = null,
    ) {
        val resolvedSource = source ?: singleTrackSource(extensionId, track)
        val queueId = playTracks(
            extensionId = extensionId,
            tracks = listOf(track),
            startIndex = 0,
            queueTitle = queueTitle.ifBlank { resolvedSource.title },
            source = resolvedSource,
        )
        if (queueId != null && autoStartRadio) {
            scheduleAutoRadioForTrack(
                extensionId = extensionId,
                track = track,
                context = resolvedSource.mediaContext,
                queueId = queueId,
            )
        }
    }

    fun playNext(extensionId: String, track: Track) {
        session.enqueueNext(
            media = trackToPlayableMedia(extensionId, track),
            source = singleTrackSource(extensionId, track),
        )
    }

    fun addToQueue(extensionId: String, track: Track) {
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
    ): Result<Int> = runDetached {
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
    ): Result<Int> = runDetached {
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

    suspend fun startRadio(
        extensionId: String,
        item: Actionable,
        context: Actionable? = null,
        shuffle: Boolean = false,
    ): Result<Unit> = runDetached {
        runCatchingNonCancellation {
            val handle = extensions.requireLoadedHandle(extensionId)
            if (Capability.Radio !in handle.capabilities) {
                throw EchoError.NotSupported.asException("Radio is not supported by ${handle.info.name}")
            }
            val radio = handle.radioFrom(item, context)
            playPagedTracks(
                extensionId = extensionId,
                queueTitle = radio.title,
                shuffle = shuffle,
                source = QueueSource.Media(extensionId = extensionId, item = radio),
            ) { cursor ->
                handle.loadRadioTracks(radio, cursor = cursor)
            }.getOrThrow()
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
    ): Result<Unit> = runDetached {
        runCatchingNonCancellation {
            val handle = extensions.requireLoadedHandle(extensionId)
            playResolvedMediaItem(extensionId, handle, item, shuffle)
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
    ) = lyrics.saveLyricsSelection(trackExtensionId, trackId, item, offsetMs)

    /**
     * Searches active lyrics-capable extensions (or only [extensionIdFilter] when specified)
     * by free-text [query] in parallel.
     */
    suspend fun searchLyrics(
        query: String,
        mediaUri: String = "",
        extensionIdFilter: String? = null,
    ): LyricsQueryResult = lyrics.searchLyrics(query, mediaUri, extensionIdFilter)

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

    private fun scheduleAutoRadioForTrack(
        extensionId: String,
        track: Track,
        context: Actionable?,
        queueId: String,
    ) {
        autoRadioJob?.cancel()
        val handle = extensions.get(extensionId)?.handle ?: return
        if (Capability.Radio !in handle.capabilities) return
        autoRadioJob = scope.launch {
            loadAutoRadioForTrack(extensionId, handle, track, context, queueId)
        }
    }

    private suspend fun loadAutoRadioForTrack(
        extensionId: String,
        handle: EchoExtensionHandle,
        track: Track,
        context: Actionable?,
        queueId: String,
    ) {
        runCatchingNonCancellation {
            val [radio, firstPage] = withContext(extensions.dispatcher) {
                val seededRadio = handle.radioFrom(track, context)
                seededRadio to handle.loadRadioTracks(seededRadio, cursor = null)
            }
            val followUpTracks = firstPage.items.filterNot { it.id == track.id }
            if (session.queues.none { it.id == queueId }) return@runCatchingNonCancellation
            if (followUpTracks.isNotEmpty()) {
                session.appendToQueueGroup(
                    queueId = queueId,
                    items = followUpTracks.map { trackToPlayableMedia(extensionId, it) },
                )
            }
            val nextCursor = firstPage.nextCursor ?: return@runCatchingNonCancellation
            persistence.registerQueuePager(
                queueId = queueId,
                state = QueuePagerState(
                    extensionId = extensionId,
                    nextCursor = nextCursor,
                    loadNextPage = { cursor -> handle.loadRadioTracks(radio, cursor = cursor) },
                ),
            )
        }
        // Auto-radio is best-effort; never interrupt single-track playback.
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

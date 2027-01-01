package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.snapshotFlow
import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.app.platform.readLocalImageSourceBytes
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Coordinates playback tracking notifications across tracker extensions (including Wasm cover
 * materialization on track changes and tracker marks/scrobbling) alongside local listening-history
 * recording.
 */
internal class ExtensionTrackerCoordinator(
    private val extensions: ExtensionComponent,
    private val session: PlayerSession,
    private val scope: CoroutineScope,
) {
    private data class CachedMarkThreshold(
        val thresholdMs: Long,
        val durationKnown: Boolean,
    )

    private class ActiveListenSession(
        val entryId: Int,
        val extensionId: String,
        val accountId: String?,
        var track: Track,
        val source: QueueSource?,
        var durationMs: Long?,
        var accumulatedPlayMs: Long = 0L,
        var playSegmentStart: TimeMark? = null,
        var lastPersistedListenedMs: Long = 0L,
        var historyRowId: Long = -1L,
    ) {
        fun startSegment() {
            if (playSegmentStart == null) {
                playSegmentStart = TimeSource.Monotonic.markNow()
            }
        }

        fun checkpointSegment() {
            val start = playSegmentStart ?: return
            accumulatedPlayMs += start.elapsedNow().inWholeMilliseconds.coerceAtLeast(0L)
            playSegmentStart = TimeSource.Monotonic.markNow()
        }

        fun stopSegment() {
            val start = playSegmentStart ?: return
            accumulatedPlayMs += start.elapsedNow().inWholeMilliseconds.coerceAtLeast(0L)
            playSegmentStart = null
        }

        fun recordThresholdMs(): Long {
            val dur = durationMs?.takeIf { it > 0L } ?: 30_000L
            return minOf(10_000L, (dur / 2L).coerceAtLeast(3_000L))
        }

        fun isCompleted(): Boolean {
            val dur = durationMs?.takeIf { it > 0L } ?: return false
            return accumulatedPlayMs >= (dur * 4L) / 5L
        }
    }

    private data class HistoryFlushSnapshot(
        val listen: ActiveListenSession,
        val accumulatedPlayMs: Long,
        val durationMs: Long?,
        val completed: Boolean,
        val forceFlush: Boolean,
    )

    private sealed interface TrackerAction {
        data class TrackChanged(
            val details: TrackPlaybackDetails?,
            val trackExtensionId: String?,
            val wakeSleeping: Boolean,
        ) : TrackerAction

        data class PlayingChanged(
            val details: TrackPlaybackDetails?,
            val isPlaying: Boolean,
            val trackExtensionId: String?,
        ) : TrackerAction

        data class Seeked(val details: TrackPlaybackDetails) : TrackerAction

        data class FlushHistory(val snapshot: HistoryFlushSnapshot) : TrackerAction
    }

    private data class MarkCheckCandidate(
        val trackerExt: ManagedExtension,
        val handle: EchoExtensionHandle,
        val markKey: Pair<String, Int>,
        val cachedThreshold: CachedMarkThreshold?,
    )

    private class TrackerObserverState {
        val lock = Mutex()
        var lastEntryId: Int = -1
        var notifiedEntryId: Int = -1
        var notifiedPlayingEntryId: Int = -1
        var lastLoaded: Boolean = false
        var lastPlaying: Boolean = false
        var lastDetails: TrackPlaybackDetails? = null
        var lastPositionMs: Long = 0L
        var lastDurationMs: Long? = null
        var activeListen: ActiveListenSession? = null
        val cachedThresholds = hashMapOf<Pair<String, Int>, CachedMarkThreshold>()
        val markedEntries = linkedSetOf<Pair<String, Int>>()
        val inFlightMarkChecks = hashSetOf<Pair<String, Int>>()
        val inFlightProgressTrackers = hashSetOf<String>()
        val lastProgressAt = hashMapOf<String, TimeMark>()
    }

    private data class PlaybackTickSnapshot(
        val entryId: Int,
        val playing: Boolean,
        val loading: Boolean,
        val media: PlayableMedia?,
        val source: QueueSource?,
        val positionMs: Long,
        val durationMs: Long?,
    )

    private val historyWriteLock = Mutex()
    private val coverCacheLock = Mutex()
    private val localCoverBytesCache = linkedMapOf<String, ImageSource.Bytes?>()
    private val trackerDispatchLock = Mutex()
    private val trackerChannels = hashMapOf<String, Channel<suspend () -> Unit>>()

    fun attach() {
        launchTrackerObserver()
    }

    private fun launchTrackerObserver() {
        scope.launch(extensions.dispatcher) {
            val state = TrackerObserverState()

            launch {
                session.seekEvents.collect { [seekEntryId, seekPosMs] ->
                    handleSeekEvent(state, seekEntryId, seekPosMs)
                }
            }

            // 1 Hz tracker progress/mark loop gated strictly on active playback AND installed trackers.
            launch { runTrackerProgressLoop(state) }

            // Lightweight local history checkpoint while playing (10s interval, zero work when paused).
            launch { runHistoryCheckpointLoop(state) }

            snapshotFlow {
                val media = session.currentMedia
                Triple(session.currentEntryId, session.isPlaying, media)
            }.distinctUntilChanged().collect { [entryId, playing, media] ->
                handlePlaybackSnapshot(state, entryId, playing, media)
            }
        }
    }

    private suspend fun runTrackerProgressLoop(state: TrackerObserverState) {
        snapshotFlow {
            session.isPlaying && extensions.trackerExtensions.isNotEmpty()
        }.distinctUntilChanged().collectLatest { shouldPoll ->
            if (!shouldPoll) return@collectLatest
            while (currentCoroutineContext().isActive) {
                delay(1.seconds)
                handleTrackerProgressTick(state)
            }
        }
    }

    private suspend fun runHistoryCheckpointLoop(state: TrackerObserverState) {
        snapshotFlow { session.isPlaying && session.currentMedia?.sourceTrack != null }
            .distinctUntilChanged()
            .collectLatest { recording ->
                if (!recording) return@collectLatest
                while (currentCoroutineContext().isActive) {
                    delay(HISTORY_CHECKPOINT_INTERVAL_MS.milliseconds)
                    flushActiveListenCheckpoint(state)
                }
            }
    }

    private suspend fun readTickSnapshot(
        entryIdOverride: Int? = null,
        mediaOverride: PlayableMedia? = null,
    ): PlaybackTickSnapshot = withContext(extensions.uiDispatcher) {
        val entryId = entryIdOverride ?: session.currentEntryId
        val media = mediaOverride ?: session.currentMedia
        val timeline = session.activeTimeline?.second
        val posMs = timeline?.livePositionMs()?.toLong() ?: 0L
        val durMs = timeline?.durationMs?.toLong()?.takeIf { it > 0L } ?: media?.durationMs
        PlaybackTickSnapshot(
            entryId = entryId,
            playing = session.isPlaying,
            loading = session.isLoading,
            media = media,
            source = if (entryId >= 0) session.sourceFor(entryId) else null,
            positionMs = posMs,
            durationMs = durMs,
        )
    }

    private suspend fun handleSeekEvent(
        state: TrackerObserverState,
        seekEntryId: Int,
        seekPosMs: Long,
    ) {
        val snap = readTickSnapshot()
        if (seekEntryId != snap.entryId) return
        val media = snap.media ?: return
        val details = buildPlaybackDetails(
            media = media,
            positionMs = seekPosMs,
            durationMs = snap.durationMs,
            source = snap.source,
        ) ?: return
        state.lock.withLock {
            if (seekEntryId == state.lastEntryId) {
                state.lastPositionMs = details.positionMs
                state.lastDurationMs = details.durationMs
            }
            resetTrackerProgressTimers(state.lastProgressAt)
        }
        notifySeeked(details)
        checkTrackerMarks(state, seekEntryId, details)
    }

    private suspend fun handleTrackerProgressTick(state: TrackerObserverState) {
        val snap = readTickSnapshot()
        val entryId = snap.entryId
        val media = snap.media ?: return
        if (entryId < 0 || !snap.playing || snap.loading) return
        val details = buildPlaybackDetails(
            media = media,
            positionMs = snap.positionMs,
            durationMs = snap.durationMs,
            source = snap.source,
        ) ?: return
        val dueTrackers = state.lock.withLock {
            if (entryId == state.lastEntryId) {
                state.lastPositionMs = details.positionMs
                state.lastDurationMs = details.durationMs
            }
            collectDueProgressTrackersLocked(state, details.extensionId)
        }
        checkTrackerMarks(state, entryId, details)
        if (dueTrackers.isNotEmpty()) {
            dispatchProgressToTrackers(state, details, dueTrackers)
        }
    }

    private suspend fun flushActiveListenCheckpoint(state: TrackerObserverState) {
        val snap = readTickSnapshot()
        if (snap.entryId < 0 || !snap.playing || snap.loading) return
        val flush = state.lock.withLock {
            val listen = state.activeListen?.takeIf { it.entryId == snap.entryId } ?: return@withLock null
            listen.durationMs = snap.durationMs ?: listen.durationMs
            listen.checkpointSegment()
            snapshotHistoryFlush(listen, forceFlush = false)
        } ?: return
        persistHistoryFlush(flush)
    }

    private suspend fun handlePlaybackSnapshot(
        state: TrackerObserverState,
        entryId: Int,
        playing: Boolean,
        media: PlayableMedia?,
    ) {
        val track = media?.sourceTrack
        val extId = media?.extensionId
        if (track == null || extId == null) {
            val actions = state.lock.withLock { handleEmptyPlaybackLocked(state, entryId) }
            dispatchActions(actions)
            return
        }

        val snap = readTickSnapshot(entryIdOverride = entryId, mediaOverride = media)
        val details = buildPlaybackDetails(
            media = media,
            positionMs = snap.positionMs,
            durationMs = snap.durationMs,
            source = snap.source,
        ) ?: return

        val actions = state.lock.withLock {
            val out = mutableListOf<TrackerAction>()
            val entryChanged = entryId != state.lastEntryId
            val loadedUpgraded = !entryChanged && !state.lastLoaded && details.isLoaded
            if (entryChanged) {
                handleEntryChangedLocked(state, entryId, extId, track, snap.source, details, playing, out)
            } else {
                handleSameEntryUpdateLocked(state, entryId, track, details, playing, loadedUpgraded, out)
            }
            if (playing != state.lastPlaying) {
                handlePlayingStateChangedLocked(state, entryId, details, playing, out)
            } else if (loadedUpgraded && (playing || state.notifiedPlayingEntryId == entryId)) {
                state.notifiedPlayingEntryId = entryId
                out += TrackerAction.PlayingChanged(details, playing, details.extensionId)
            }
            out
        }
        dispatchActions(actions)
    }

    private fun handleSameEntryUpdateLocked(
        state: TrackerObserverState,
        entryId: Int,
        track: Track,
        details: TrackPlaybackDetails,
        playing: Boolean,
        loadedUpgraded: Boolean,
        actions: MutableList<TrackerAction>,
    ) {
        state.lastDetails = details
        state.lastPositionMs = details.positionMs
        state.lastDurationMs = details.durationMs
        state.activeListen?.takeIf { it.entryId == entryId }?.let { listen ->
            listen.track = track
            listen.durationMs = details.durationMs ?: listen.durationMs
        }
        if (loadedUpgraded) {
            state.lastLoaded = true
            if (playing) {
                state.notifiedEntryId = entryId
            }
            actions += TrackerAction.TrackChanged(details, details.extensionId, wakeSleeping = playing)
        }
    }

    private fun handlePlayingStateChangedLocked(
        state: TrackerObserverState,
        entryId: Int,
        details: TrackPlaybackDetails,
        playing: Boolean,
        actions: MutableList<TrackerAction>,
    ) {
        state.lastPlaying = playing
        if (!playing) {
            state.activeListen?.let { listen ->
                listen.stopSegment()
                snapshotHistoryFlush(listen, forceFlush = true)?.let { actions += TrackerAction.FlushHistory(it) }
            }
        } else {
            state.activeListen?.startSegment()
            resetTrackerProgressTimers(state.lastProgressAt)
            if (state.notifiedEntryId != entryId) {
                state.notifiedEntryId = entryId
                actions += TrackerAction.TrackChanged(details, details.extensionId, wakeSleeping = true)
            }
        }
        state.notifiedPlayingEntryId = entryId
        actions += TrackerAction.PlayingChanged(details, playing, details.extensionId)
    }

    private suspend fun enqueueForTracker(
        trackerId: String,
        task: suspend () -> Unit,
    ) {
        val channel = trackerDispatchLock.withLock {
            trackerChannels.getOrPut(trackerId) { createTrackerChannel() }
        }
        channel.trySend(task)
    }

    private fun createTrackerChannel(): Channel<suspend () -> Unit> {
        val channel = Channel<suspend () -> Unit>(Channel.UNLIMITED)
        scope.launch(extensions.dispatcher) {
            for (op in channel) {
                op()
            }
        }
        return channel
    }

    private fun lazyMaterializedCover(details: TrackPlaybackDetails?): Deferred<TrackPlaybackDetails>? {
        if (details == null || !details.hasLocalCoverUri()) return null
        return scope.async(extensions.dispatcher, start = CoroutineStart.LAZY) {
            materializeTrackerCoverForWasm(details)
        }
    }

    private suspend fun dispatchActions(actions: List<TrackerAction>) {
        if (actions.isEmpty()) return
        val trackersSnapshot = extensions.trackerExtensions
        for (action in actions) {
            when (action) {
                is TrackerAction.FlushHistory -> {
                    scope.launch(extensions.dispatcher) {
                        persistHistoryFlush(action.snapshot)
                    }
                }
                is TrackerAction.TrackChanged -> notifyTrackChanged(
                    details = action.details,
                    trackExtensionId = action.trackExtensionId,
                    wakeSleeping = action.wakeSleeping,
                    trackersSnapshot = trackersSnapshot,
                )
                is TrackerAction.PlayingChanged -> notifyPlayingChanged(
                    details = action.details,
                    isPlaying = action.isPlaying,
                    trackExtensionId = action.trackExtensionId,
                    trackersSnapshot = trackersSnapshot,
                )
                is TrackerAction.Seeked -> notifySeeked(action.details, trackersSnapshot)
            }
        }
    }

    private fun handleEmptyPlaybackLocked(
        state: TrackerObserverState,
        entryId: Int,
    ): List<TrackerAction> {
        val actions = mutableListOf<TrackerAction>()
        state.activeListen?.let { listen ->
            listen.stopSegment()
            snapshotHistoryFlush(listen, forceFlush = true)?.let { actions += TrackerAction.FlushHistory(it) }
        }
        state.activeListen = null
        state.cachedThresholds.clear()
        state.markedEntries.clear()
        state.lastProgressAt.clear()
        val prev = state.lastDetails
        state.lastEntryId = entryId
        state.notifiedEntryId = -1
        state.notifiedPlayingEntryId = -1
        state.lastLoaded = false
        state.lastPlaying = false
        state.lastDetails = null
        state.lastPositionMs = 0L
        state.lastDurationMs = null
        if (prev != null) {
            actions += TrackerAction.TrackChanged(null, prev.extensionId, wakeSleeping = true)
            actions += TrackerAction.PlayingChanged(null, isPlaying = false, trackExtensionId = prev.extensionId)
        }
        return actions
    }

    private fun handleEntryChangedLocked(
        state: TrackerObserverState,
        entryId: Int,
        extId: String,
        track: Track,
        source: QueueSource?,
        details: TrackPlaybackDetails,
        playing: Boolean,
        actions: MutableList<TrackerAction>,
    ) {
        state.activeListen?.let { listen ->
            listen.stopSegment()
            snapshotHistoryFlush(listen, forceFlush = true)?.let { actions += TrackerAction.FlushHistory(it) }
        }
        state.cachedThresholds.keys.removeAll { it.second != entryId }
        trimMarkedEntriesLocked(state.markedEntries)
        state.activeListen = ActiveListenSession(
            entryId = entryId,
            extensionId = extId,
            accountId = extensions.getExtensionSnapshot(extId)?.activeAccountId,
            track = track,
            source = source,
            durationMs = details.durationMs,
        )
        val prev = state.lastDetails
        if (state.lastPlaying && prev != null) {
            val prevDetails = prev.copy(
                positionMs = state.lastPositionMs,
                durationMs = state.lastDurationMs ?: prev.durationMs,
            )
            actions += TrackerAction.PlayingChanged(prevDetails, isPlaying = false, trackExtensionId = prev.extensionId)
        }
        state.lastEntryId = entryId
        state.notifiedPlayingEntryId = -1
        state.lastLoaded = details.isLoaded
        state.lastPlaying = false
        state.lastDetails = details
        state.lastPositionMs = details.positionMs
        state.lastDurationMs = details.durationMs
        resetTrackerProgressTimers(state.lastProgressAt)
        if (playing) {
            state.notifiedEntryId = entryId
            actions += TrackerAction.TrackChanged(details, details.extensionId, wakeSleeping = true)
        } else {
            state.notifiedEntryId = -1
            actions += TrackerAction.TrackChanged(details, details.extensionId, wakeSleeping = false)
        }
    }

    private fun trimMarkedEntriesLocked(markedEntries: MutableSet<Pair<String, Int>>) {
        while (markedEntries.size > MAX_MARKED_TRACKER_ENTRIES) {
            val oldest = markedEntries.firstOrNull() ?: break
            markedEntries.remove(oldest)
        }
    }

    private fun buildPlaybackDetails(
        media: PlayableMedia,
        positionMs: Long,
        durationMs: Long?,
        source: QueueSource?,
    ): TrackPlaybackDetails? {
        val track = media.sourceTrack ?: return null
        val extId = media.extensionId ?: return null
        return TrackPlaybackDetails(
            extensionId = extId,
            track = track,
            context = source?.toPlaybackContext(),
            positionMs = positionMs,
            durationMs = durationMs,
            isLoaded = media.isStreamResolved,
        )
    }

    private fun ManagedExtension.shouldTrack(trackExtensionId: String): Boolean =
        when (handle?.trackerScope ?: TrackerScope.OwnExtension) {
            TrackerScope.AllExtensions -> true
            TrackerScope.OwnExtension -> id == trackExtensionId
        }

    private suspend fun enqueueForEligibleTrackers(
        details: TrackPlaybackDetails?,
        trackExtensionId: String? = details?.extensionId,
        materializeCover: Boolean = false,
        trackersSnapshot: List<ManagedExtension> = extensions.trackerExtensions,
        operationLabel: (extensionId: String) -> String,
        shouldNotify: (ManagedExtension, EchoExtensionHandle) -> Boolean = { _, _ -> true },
        notify: suspend (EchoExtensionHandle, TrackPlaybackDetails?) -> Unit,
    ) {
        val targets = trackersSnapshot.filter { trackerExt ->
            if (Capability.Tracker !in trackerExt.capabilities) return@filter false
            if (trackExtensionId != null && !trackerExt.shouldTrack(trackExtensionId)) return@filter false
            val handle = trackerExt.handle ?: return@filter false
            shouldNotify(trackerExt, handle)
        }
        if (targets.isEmpty()) return
        val needsMaterialization = materializeCover &&
            details != null &&
            details.hasLocalCoverUri() &&
            targets.any { it.handle?.needsMaterializedLocalCovers == true }
        val materializedDeferred = if (needsMaterialization) lazyMaterializedCover(details) else null

        for (trackerExt in targets) {
            val handle = trackerExt.handle ?: continue
            val label = operationLabel(trackerExt.id)
            enqueueForTracker(trackerExt.id) {
                val payload = if (materializedDeferred != null && handle.needsMaterializedLocalCovers) {
                    materializedDeferred.await()
                } else {
                    details
                }
                invokeTrackerSafely(trackerExt, label) {
                    notify(handle, payload)
                }
            }
        }
    }

    private suspend fun invokeTrackerSafely(
        trackerExt: ManagedExtension,
        op: String,
        block: suspend () -> Unit,
    ) {
        runCatchingNonCancellation { block() }.onFailure { t ->
            echoPlatformLog(EchoLogLevel.Warn, "EchoTracker", "$op failed: ${t.message}", t)
            extensions.recordReportedError(
                error = t,
                fallbackTitle = "$op failed",
                header = "Tracker Error",
                kind = CrashLogKind.RuntimeError,
                extensionId = trackerExt.id,
                extensionOverride = trackerExt,
                skipPassiveNetworkAndAuth = true,
            )
        }
    }

    private suspend fun notifyTrackChanged(
        details: TrackPlaybackDetails?,
        trackExtensionId: String? = details?.extensionId,
        wakeSleeping: Boolean = true,
        trackersSnapshot: List<ManagedExtension> = extensions.trackerExtensions,
    ) = enqueueForEligibleTrackers(
        details = details,
        trackExtensionId = trackExtensionId,
        materializeCover = true,
        trackersSnapshot = trackersSnapshot,
        operationLabel = { "trackChanged($it)" },
        shouldNotify = { _, handle ->
            wakeSleeping || (handle as? LazyWasmEchoExtensionHandle)?.isAwake != false
        },
    ) { handle, payload -> handle.trackChanged(payload) }

    private suspend fun notifyPlayingChanged(
        details: TrackPlaybackDetails?,
        isPlaying: Boolean,
        trackExtensionId: String? = details?.extensionId,
        trackersSnapshot: List<ManagedExtension> = extensions.trackerExtensions,
    ) {
        val wakeCoverDeferred = if (isPlaying) lazyMaterializedCover(details) else null
        enqueueForEligibleTrackers(
            details = details,
            trackExtensionId = trackExtensionId,
            materializeCover = false,
            trackersSnapshot = trackersSnapshot,
            operationLabel = { "playingChanged($it, $isPlaying)" },
            shouldNotify = { _, handle ->
                isPlaying || (handle as? LazyWasmEchoExtensionHandle)?.isAwake != false
            },
        ) { handle, payload ->
            if (isPlaying && payload != null && handle is LazyWasmEchoExtensionHandle && !handle.isAwake) {
                val trackPayload = if (wakeCoverDeferred != null && handle.needsMaterializedLocalCovers) {
                    wakeCoverDeferred.await()
                } else {
                    payload
                }
                handle.trackChanged(trackPayload)
            }
            handle.playingChanged(payload, isPlaying)
        }
    }

    private suspend fun notifySeeked(
        details: TrackPlaybackDetails,
        trackersSnapshot: List<ManagedExtension> = extensions.trackerExtensions,
    ) = enqueueForEligibleTrackers(
        details = details,
        materializeCover = false,
        trackersSnapshot = trackersSnapshot,
        operationLabel = { "seeked($it)" },
    ) { handle, payload -> if (payload != null) handle.seeked(payload) }

    private fun collectDueProgressTrackersLocked(
        state: TrackerObserverState,
        trackExtensionId: String,
    ): List<Pair<ManagedExtension, EchoExtensionHandle>> {
        val now = TimeSource.Monotonic.markNow()
        val due = mutableListOf<Pair<ManagedExtension, EchoExtensionHandle>>()
        for (trackerExt in extensions.trackerExtensions) {
            if (Capability.Tracker !in trackerExt.capabilities) continue
            if (!trackerExt.shouldTrack(trackExtensionId)) continue
            if (trackerExt.id in state.inFlightProgressTrackers) continue
            val handle = trackerExt.handle ?: continue
            val intervalMs = handle.trackerProgressIntervalMs ?: continue
            val lastMark = state.lastProgressAt[trackerExt.id]
            if (lastMark != null && lastMark.elapsedNow() < intervalMs.milliseconds) continue
            state.lastProgressAt[trackerExt.id] = now
            state.inFlightProgressTrackers += trackerExt.id
            due += trackerExt to handle
        }
        return due
    }

    private suspend fun dispatchProgressToTrackers(
        state: TrackerObserverState,
        details: TrackPlaybackDetails,
        trackers: List<Pair<ManagedExtension, EchoExtensionHandle>>,
    ) {
        for ([trackerExt, handle] in trackers) {
            enqueueForTracker(trackerExt.id) {
                try {
                    invokeTrackerSafely(trackerExt, "trackerProgress(${trackerExt.id})") {
                        handle.trackerProgress(details)
                    }
                } finally {
                    state.lock.withLock {
                        state.inFlightProgressTrackers.remove(trackerExt.id)
                    }
                }
            }
        }
    }

    private fun resetTrackerProgressTimers(lastProgressAt: MutableMap<String, TimeMark>) {
        val now = TimeSource.Monotonic.markNow()
        for (trackerExt in extensions.trackerExtensions) {
            if (trackerExt.handle?.trackerProgressIntervalMs != null) {
                lastProgressAt[trackerExt.id] = now
            }
        }
    }

    private suspend fun checkTrackerMarks(
        state: TrackerObserverState,
        entryId: Int,
        details: TrackPlaybackDetails,
    ) {
        val hasKnownDuration = (details.durationMs ?: 0L) > 0L
        val candidates = state.lock.withLock {
            buildMarkCheckCandidatesLocked(state, entryId, details.extensionId)
        }
        for (candidate in candidates) {
            enqueueForTracker(candidate.trackerExt.id) {
                try {
                    runMarkCheckForCandidate(state, candidate, details, hasKnownDuration)
                } finally {
                    state.lock.withLock {
                        state.inFlightMarkChecks.remove(candidate.markKey)
                    }
                }
            }
        }
    }

    private fun buildMarkCheckCandidatesLocked(
        state: TrackerObserverState,
        entryId: Int,
        trackExtensionId: String,
    ): List<MarkCheckCandidate> = buildList {
        for (trackerExt in extensions.trackerExtensions) {
            if (Capability.TrackerMark !in trackerExt.capabilities) continue
            if (!trackerExt.shouldTrack(trackExtensionId)) continue
            val handle = trackerExt.handle ?: continue
            val markKey = trackerExt.id to entryId
            if (markKey in state.markedEntries || markKey in state.inFlightMarkChecks) continue
            state.inFlightMarkChecks += markKey
            add(
                MarkCheckCandidate(
                    trackerExt = trackerExt,
                    handle = handle,
                    markKey = markKey,
                    cachedThreshold = state.cachedThresholds[markKey],
                ),
            )
        }
    }

    private suspend fun runMarkCheckForCandidate(
        state: TrackerObserverState,
        candidate: MarkCheckCandidate,
        details: TrackPlaybackDetails,
        hasKnownDuration: Boolean,
    ) {
        invokeTrackerSafely(candidate.trackerExt, "trackerMark(${candidate.trackerExt.id})") {
            val existing = candidate.cachedThreshold
            val resolved = if (existing == null || (!existing.durationKnown && hasKnownDuration)) {
                val threshold = candidate.handle.trackerMarkThresholdMs(details)
                CachedMarkThreshold(threshold, hasKnownDuration).also { fresh ->
                    state.lock.withLock { state.cachedThresholds[candidate.markKey] = fresh }
                }
            } else {
                existing
            }
            if (details.positionMs < resolved.thresholdMs) return@invokeTrackerSafely
            val shouldMark = state.lock.withLock { candidate.markKey !in state.markedEntries }
            if (!shouldMark) return@invokeTrackerSafely
            candidate.handle.trackerMark(details)
            state.lock.withLock {
                state.markedEntries += candidate.markKey
                trimMarkedEntriesLocked(state.markedEntries)
            }
        }
    }

    private fun snapshotHistoryFlush(
        active: ActiveListenSession,
        forceFlush: Boolean,
    ): HistoryFlushSnapshot? {
        if (active.accumulatedPlayMs < active.recordThresholdMs()) return null
        val completed = active.isCompleted()
        if (active.historyRowId > 0L) {
            val delta = active.accumulatedPlayMs - active.lastPersistedListenedMs
            if (delta < 10_000L && !(forceFlush && delta > 0L) && !(completed && forceFlush)) {
                return null
            }
        }
        return HistoryFlushSnapshot(
            listen = active,
            accumulatedPlayMs = active.accumulatedPlayMs,
            durationMs = active.durationMs,
            completed = completed,
            forceFlush = forceFlush,
        )
    }

    private suspend fun persistHistoryFlush(flush: HistoryFlushSnapshot) {
        historyWriteLock.withLock {
            val active = flush.listen
            runCatchingNonCancellation {
                if (active.historyRowId <= 0L) {
                    active.historyRowId = extensions.database.history.recordPlay(
                        extensionId = active.extensionId,
                        accountId = active.accountId,
                        track = active.track,
                        listenedMs = flush.accumulatedPlayMs,
                        durationMs = flush.durationMs,
                        completed = flush.completed,
                        source = active.source,
                    )
                    active.lastPersistedListenedMs = flush.accumulatedPlayMs
                    return@runCatchingNonCancellation
                }
                val delta = flush.accumulatedPlayMs - active.lastPersistedListenedMs
                if (delta >= 10_000L || (flush.forceFlush && delta > 0L) || (flush.completed && flush.forceFlush)) {
                    extensions.database.history.updatePlayProgress(
                        historyId = active.historyRowId,
                        extensionId = active.extensionId,
                        accountId = active.accountId,
                        trackId = active.track.id,
                        sessionListenedMs = flush.accumulatedPlayMs,
                        deltaListenedMs = delta.coerceAtLeast(0L),
                        completed = flush.completed,
                    )
                    active.lastPersistedListenedMs = flush.accumulatedPlayMs
                }
            }.logWarnOnFailure("EchoHistory") { t ->
                "Failed to record listening history: ${t.message}"
            }
        }
    }

    private fun TrackPlaybackDetails.hasLocalCoverUri(): Boolean {
        val trackCover = track.cover
        return trackCover is ImageSource.Uri || (trackCover == null && track.album?.cover is ImageSource.Uri)
    }

    private suspend fun materializeTrackerCoverForWasm(details: TrackPlaybackDetails): TrackPlaybackDetails {
        val track = details.track
        val trackCover = track.cover
        val album = track.album
        val albumCover = album?.cover
        if (trackCover !is ImageSource.Uri && (trackCover != null || albumCover !is ImageSource.Uri)) {
            return details
        }
        val materializedTrackCover = if (trackCover is ImageSource.Uri) {
            resolveCachedLocalCoverBytes(trackCover.uri) ?: trackCover
        } else {
            trackCover
        }
        val materializedAlbum = if (materializedTrackCover == null && album != null && albumCover is ImageSource.Uri) {
            val bytes = resolveCachedLocalCoverBytes(albumCover.uri)
            if (bytes != null) album.copy(cover = bytes) else album
        } else {
            album
        }
        if (materializedTrackCover === trackCover && materializedAlbum === album) return details
        return details.copy(track = track.copy(cover = materializedTrackCover, album = materializedAlbum))
    }

    private suspend fun resolveCachedLocalCoverBytes(uri: String): ImageSource.Bytes? {
        val hit = coverCacheLock.withLock {
            if (uri in localCoverBytesCache) true to localCoverBytesCache[uri] else false to null
        }
        if (hit.first) return hit.second
        val loaded = readLocalImageSourceBytes(uri)
        coverCacheLock.withLock {
            localCoverBytesCache.remove(uri)
            localCoverBytesCache[uri] = loaded
            while (localCoverBytesCache.size > MAX_LOCAL_COVER_CACHE_ENTRIES) {
                val oldest = localCoverBytesCache.entries.firstOrNull()?.key ?: break
                localCoverBytesCache.remove(oldest)
            }
        }
        return loaded
    }

    private companion object {
        const val MAX_LOCAL_COVER_CACHE_ENTRIES = 4
        const val MAX_MARKED_TRACKER_ENTRIES = 256
        const val HISTORY_CHECKPOINT_INTERVAL_MS = 10_000L
    }
}

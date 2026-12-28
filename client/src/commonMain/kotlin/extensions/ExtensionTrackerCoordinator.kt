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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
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
 * materialization and tracker marks/scrobbling) alongside local listening-history recording.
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
        val track: Track,
        val source: QueueSource?,
        var durationMs: Long?,
        var accumulatedPlayMs: Long = 0L,
        var lastPersistedListenedMs: Long = 0L,
        var historyRowId: Long = -1L,
    ) {
        fun recordThresholdMs(): Long {
            val dur = durationMs?.takeIf { it > 0L } ?: 30_000L
            return minOf(10_000L, (dur / 2L).coerceAtLeast(3_000L))
        }

        fun isCompleted(): Boolean {
            val dur = durationMs?.takeIf { it > 0L } ?: return false
            return accumulatedPlayMs >= (dur * 4L) / 5L
        }
    }

    private class TrackerObserverState {
        val lock = Mutex()
        var lastEntryId: Int = -1
        var lastPlaying: Boolean = false
        var lastDetails: TrackPlaybackDetails? = null
        var lastPositionMs: Long = 0L
        var lastDurationMs: Long? = null
        var activeListen: ActiveListenSession? = null
        val cachedThresholds = hashMapOf<Pair<String, Int>, CachedMarkThreshold>()
        val markedEntries = linkedSetOf<Pair<String, Int>>()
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

    private val localCoverBytesCache = linkedMapOf<String, ImageSource.Bytes?>()

    fun attach() {
        launchTrackerObserver()
    }

    private fun launchTrackerObserver() {
        scope.launch(extensions.dispatcher) {
            val state = TrackerObserverState()

            launch {
                session.seekEvents.collect { [seekEntryId, seekPosMs] ->
                    state.lock.withLock {
                        handleSeekEventLocked(state, seekEntryId, seekPosMs)
                    }
                }
            }

            launch {
                while (true) {
                    delay(1.seconds)
                    state.lock.withLock {
                        handlePlaybackTickLocked(state)
                    }
                }
            }

            snapshotFlow {
                val media = session.currentMedia
                Triple(session.currentEntryId, session.isPlaying, media)
            }.distinctUntilChanged().collect { [entryId, playing, media] ->
                state.lock.withLock {
                    handlePlaybackSnapshotLocked(state, entryId, playing, media)
                }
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
        val posMs = timeline?.positionMs?.toLong() ?: 0L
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

    private suspend fun handleSeekEventLocked(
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
        if (seekEntryId == state.lastEntryId) {
            state.lastPositionMs = details.positionMs
            state.lastDurationMs = details.durationMs
        }
        resetTrackerProgressTimers(state.lastProgressAt)
        notifySeeked(details)
        checkTrackerMarks(seekEntryId, details, state.cachedThresholds, state.markedEntries)
    }

    private suspend fun handlePlaybackTickLocked(state: TrackerObserverState) {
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
        if (entryId == state.lastEntryId) {
            state.lastPositionMs = details.positionMs
            state.lastDurationMs = details.durationMs
        }
        val listen = state.activeListen?.takeIf { it.entryId == entryId }
        if (listen != null) {
            listen.durationMs = details.durationMs ?: listen.durationMs
            listen.accumulatedPlayMs += 1_000L
            syncListenSessionProgress(listen, forceFlush = false)
        }
        checkTrackerMarks(entryId, details, state.cachedThresholds, state.markedEntries)
        notifyProgressIfDue(details, state.lastProgressAt)
    }

    private suspend fun handlePlaybackSnapshotLocked(
        state: TrackerObserverState,
        entryId: Int,
        playing: Boolean,
        media: PlayableMedia?,
    ) {
        val track = media?.sourceTrack
        val extId = media?.extensionId
        if (track == null || extId == null) {
            handleEmptyPlaybackLocked(state, entryId)
            return
        }

        val snap = readTickSnapshot(entryIdOverride = entryId, mediaOverride = media)
        val details = buildPlaybackDetails(
            media = media,
            positionMs = snap.positionMs,
            durationMs = snap.durationMs,
            source = snap.source,
        ) ?: return

        if (entryId != state.lastEntryId) {
            handleEntryChangedLocked(state, entryId, extId, track, snap.source, details)
        } else {
            state.lastDetails = details
            state.lastPositionMs = details.positionMs
            state.lastDurationMs = details.durationMs
        }

        if (playing != state.lastPlaying) {
            state.lastPlaying = playing
            if (!playing) {
                state.activeListen?.let { syncListenSessionProgress(it, forceFlush = true) }
            } else {
                resetTrackerProgressTimers(state.lastProgressAt)
            }
            notifyPlayingChanged(details, playing)
        }
    }

    private suspend fun handleEmptyPlaybackLocked(
        state: TrackerObserverState,
        entryId: Int,
    ) {
        state.activeListen?.let { syncListenSessionProgress(it, forceFlush = true) }
        state.activeListen = null
        state.cachedThresholds.clear()
        state.markedEntries.clear()
        state.lastProgressAt.clear()
        val prev = state.lastDetails
        state.lastEntryId = entryId
        state.lastPlaying = false
        state.lastDetails = null
        state.lastPositionMs = 0L
        state.lastDurationMs = null
        if (prev != null) {
            notifyTrackChanged(null, trackExtensionId = prev.extensionId)
            notifyPlayingChanged(null, isPlaying = false, trackExtensionId = prev.extensionId)
        }
    }

    private suspend fun handleEntryChangedLocked(
        state: TrackerObserverState,
        entryId: Int,
        extId: String,
        track: Track,
        source: QueueSource?,
        details: TrackPlaybackDetails,
    ) {
        state.activeListen?.let { syncListenSessionProgress(it, forceFlush = true) }
        state.cachedThresholds.keys.removeAll { it.second != entryId }
        pruneMarkedEntriesIfNeeded(state.markedEntries)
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
            notifyPlayingChanged(
                prev.copy(
                    positionMs = state.lastPositionMs,
                    durationMs = state.lastDurationMs ?: prev.durationMs,
                ),
                isPlaying = false,
            )
        }
        state.lastEntryId = entryId
        state.lastPlaying = false
        state.lastDetails = details
        state.lastPositionMs = details.positionMs
        state.lastDurationMs = details.durationMs
        resetTrackerProgressTimers(state.lastProgressAt)
        notifyTrackChanged(details)
    }

    private suspend fun pruneMarkedEntriesIfNeeded(markedEntries: MutableSet<Pair<String, Int>>) {
        if (markedEntries.size <= MAX_MARKED_TRACKER_ENTRIES) return
        val activeEntryIds = withContext(extensions.uiDispatcher) {
            session.entries.mapTo(HashSet()) { it.id }
        }
        markedEntries.retainAll { it.second in activeEntryIds }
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
        )
    }

    private fun ManagedExtension.shouldTrack(trackExtensionId: String): Boolean =
        when (handle?.trackerScope ?: TrackerScope.OwnExtension) {
            TrackerScope.AllExtensions -> true
            TrackerScope.OwnExtension -> id == trackExtensionId
        }

    private suspend fun forEachEligibleTracker(
        details: TrackPlaybackDetails?,
        trackExtensionId: String? = details?.extensionId,
        operationLabel: (extensionId: String) -> String,
        shouldNotify: (ManagedExtension, EchoExtensionHandle) -> Boolean = { _, _ -> true },
        notify: suspend (EchoExtensionHandle, TrackPlaybackDetails?) -> Unit,
    ) {
        var materializedDetails: TrackPlaybackDetails? = null
        for (trackerExt in extensions.trackerExtensions) {
            if (Capability.Tracker !in trackerExt.capabilities) continue
            if (trackExtensionId != null && !trackerExt.shouldTrack(trackExtensionId)) continue
            val handle = trackerExt.handle ?: continue
            if (!shouldNotify(trackerExt, handle)) continue
            val payload = if (details != null && handle.needsMaterializedLocalCovers) {
                materializedDetails ?: materializeTrackerCoverForWasm(details).also { materializedDetails = it }
            } else {
                details
            }
            runCatchingNonCancellation {
                notify(handle, payload)
            }.onFailure { t ->
                val op = operationLabel(trackerExt.id)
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
    }

    private suspend fun notifyTrackChanged(
        details: TrackPlaybackDetails?,
        trackExtensionId: String? = details?.extensionId,
    ) = forEachEligibleTracker(
        details = details,
        trackExtensionId = trackExtensionId,
        operationLabel = { "trackChanged($it)" },
    ) { handle, payload -> handle.trackChanged(payload) }

    private suspend fun notifyPlayingChanged(
        details: TrackPlaybackDetails?,
        isPlaying: Boolean,
        trackExtensionId: String? = details?.extensionId,
    ) = forEachEligibleTracker(
        details = details,
        trackExtensionId = trackExtensionId,
        operationLabel = { "playingChanged($it, $isPlaying)" },
    ) { handle, payload -> handle.playingChanged(payload, isPlaying) }

    private suspend fun notifySeeked(details: TrackPlaybackDetails) =
        forEachEligibleTracker(
            details = details,
            operationLabel = { "seeked($it)" },
        ) { handle, payload -> if (payload != null) handle.seeked(payload) }

    private suspend fun notifyProgressIfDue(
        details: TrackPlaybackDetails,
        lastProgressAt: MutableMap<String, TimeMark>,
    ) = forEachEligibleTracker(
        details = details,
        operationLabel = { "trackerProgress($it)" },
        shouldNotify = { trackerExt, handle ->
            val intervalMs = handle.trackerProgressIntervalMs ?: return@forEachEligibleTracker false
            val lastMark = lastProgressAt[trackerExt.id]
            if (lastMark != null && lastMark.elapsedNow() < intervalMs.milliseconds) {
                return@forEachEligibleTracker false
            }
            lastProgressAt[trackerExt.id] = TimeSource.Monotonic.markNow()
            true
        },
    ) { handle, payload -> if (payload != null) handle.trackerProgress(payload) }

    private fun resetTrackerProgressTimers(lastProgressAt: MutableMap<String, TimeMark>) {
        val now = TimeSource.Monotonic.markNow()
        for (trackerExt in extensions.trackerExtensions) {
            if (trackerExt.handle?.trackerProgressIntervalMs != null) {
                lastProgressAt[trackerExt.id] = now
            }
        }
    }

    private suspend fun checkTrackerMarks(
        entryId: Int,
        details: TrackPlaybackDetails,
        cachedThresholds: MutableMap<Pair<String, Int>, CachedMarkThreshold>,
        markedEntries: MutableSet<Pair<String, Int>>,
    ) {
        val hasKnownDuration = (details.durationMs ?: 0L) > 0L
        for (trackerExt in extensions.trackerExtensions) {
            if (Capability.TrackerMark !in trackerExt.capabilities) continue
            if (!trackerExt.shouldTrack(details.extensionId)) continue
            val handle = trackerExt.handle ?: continue
            val markKey = trackerExt.id to entryId
            if (markKey in markedEntries) continue
            runCatchingNonCancellation {
                val existing = cachedThresholds[markKey]
                val resolved = if (existing == null || (!existing.durationKnown && hasKnownDuration)) {
                    val threshold = handle.trackerMarkThresholdMs(details)
                    CachedMarkThreshold(threshold, hasKnownDuration).also { cachedThresholds[markKey] = it }
                } else {
                    existing
                }
                if (details.positionMs >= resolved.thresholdMs) {
                    handle.trackerMark(details)
                    markedEntries += markKey
                    pruneMarkedEntriesIfNeeded(markedEntries)
                }
            }.onFailure { t ->
                echoPlatformLog(EchoLogLevel.Warn, "EchoTracker", "trackerMark(${trackerExt.id}) failed: ${t.message}", t)
                extensions.recordReportedError(
                    error = t,
                    fallbackTitle = "Tracker mark failed",
                    header = "Tracker Error",
                    kind = CrashLogKind.RuntimeError,
                    extensionId = trackerExt.id,
                    extensionOverride = trackerExt,
                    skipPassiveNetworkAndAuth = true,
                )
            }
        }
    }

    private suspend fun syncListenSessionProgress(active: ActiveListenSession, forceFlush: Boolean) {
        if (active.accumulatedPlayMs < active.recordThresholdMs()) return
        val completed = active.isCompleted()
        runCatchingNonCancellation {
            if (active.historyRowId <= 0L) {
                active.historyRowId = extensions.database.history.recordPlay(
                    extensionId = active.extensionId,
                    accountId = active.accountId,
                    track = active.track,
                    listenedMs = active.accumulatedPlayMs,
                    durationMs = active.durationMs,
                    completed = completed,
                    source = active.source,
                )
                active.lastPersistedListenedMs = active.accumulatedPlayMs
                return@runCatchingNonCancellation
            }
            val delta = active.accumulatedPlayMs - active.lastPersistedListenedMs
            if (delta >= 10_000L || (forceFlush && delta > 0L) || (completed && forceFlush)) {
                extensions.database.history.updatePlayProgress(
                    historyId = active.historyRowId,
                    extensionId = active.extensionId,
                    accountId = active.accountId,
                    trackId = active.track.id,
                    sessionListenedMs = active.accumulatedPlayMs,
                    deltaListenedMs = delta,
                    completed = completed,
                )
                active.lastPersistedListenedMs = active.accumulatedPlayMs
            }
        }.logWarnOnFailure("EchoHistory") { t ->
            "Failed to record listening history: ${t.message}"
        }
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
        if (uri in localCoverBytesCache) {
            return localCoverBytesCache[uri]
        }
        val loaded = readLocalImageSourceBytes(uri)
        localCoverBytesCache.remove(uri)
        localCoverBytesCache[uri] = loaded
        while (localCoverBytesCache.size > MAX_LOCAL_COVER_CACHE_ENTRIES) {
            val oldest = localCoverBytesCache.entries.firstOrNull()?.key ?: break
            localCoverBytesCache.remove(oldest)
        }
        return loaded
    }

    private companion object {
        const val MAX_LOCAL_COVER_CACHE_ENTRIES = 8
        const val MAX_MARKED_TRACKER_ENTRIES = 256
    }
}

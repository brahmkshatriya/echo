package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val SEEK_SUPPRESS_MIN_DURATION = 350.milliseconds
private val SEEK_SUPPRESS_TIMEOUT = 3.seconds
private const val DRIFT_RESYNC_THRESHOLD_MS = 150f
private const val LARGE_JUMP_THRESHOLD_MS = 500f
private const val BUFFER_PUBLISH_DELTA_MS = 2_000f

@Stable
class PlayerTimelineState(
    durationMs: Float,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    initialPositionMs: Float = 0f,
) {
    private val knownDurationMs = durationMs.coerceAtLeast(0f)
    var durationMs by mutableFloatStateOf(knownDurationMs)
        private set
    private val initialClampedPositionMs = clamp(initialPositionMs)
    var reportedPositionMs by mutableFloatStateOf(initialClampedPositionMs)
        private set
    var playbackSpeed by mutableDoubleStateOf(1.0)
        private set
    var backendPlaying by mutableStateOf(false)
        private set
    private var isLive by mutableStateOf(false)
    val showLiveIndicator: Boolean
        // Fragmented audio can report the length indexed so far as its duration.
        get() = isLive || knownDurationMs - durationMs > 1_000f
    private val displayClock = PlayerPositionClock()
    private var anchorMark: TimeMark = timeSource.markNow()
    private var firstSample = true
    private var hasExplicitPosition = initialClampedPositionMs > 0f
    var positionMs by mutableFloatStateOf(initialClampedPositionMs)
        private set
    var bufferedMs by mutableStateOf<Float?>(null)
        private set
    var isSeeking by mutableStateOf(false)
        private set

    /** Freeze the displayed thumb at a newly requested seek until it is acknowledged. */
    private var pendingSeek: Pair<Float, TimeMark>? = null
    private var seekObservedNotPlaying = false
    private var acceptNextPlayerPosition = true

    /** A seek made before the current media is ready to accept it. */
    var deferredSeekMs by mutableStateOf<Float?>(null)
        private set

    /** Monotonic counter bumped on every meaningful anchor change (play/pause/speed/seek/drift/buffer). */
    var anchorRevision by mutableLongStateOf(0L)
        private set

    /** Monotonic counter bumped on every seek, explicit reset, or large backend jump for remote mirrors. */
    var discontinuityEpoch by mutableLongStateOf(0L)
        private set
    private var lastRemoteDiscontinuityEpoch = Long.MIN_VALUE

    val isAwaitingSeek: Boolean
        get() = isSeeking || deferredSeekMs != null || pendingSeek != null

    /**
     * Exact monotonic playback position at the current instant, extrapolating from the last
     * backend clock anchor while playing. Safe to call in headless `echo-core` where
     * [renderFrame] never runs.
     */
    fun livePositionMs(): Float {
        resolvePendingSeekIfReady()
        if (isAwaitingSeek) return positionMs
        if (!backendPlaying) return clamp(reportedPositionMs)
        val elapsedMs = anchorMark.elapsedNow().inWholeNanoseconds / 1_000_000.0
        return clamp((reportedPositionMs.toDouble() + elapsedMs * playbackSpeed).toFloat())
    }

    internal val exportedPositionMs: Long
        get() = livePositionMs().toLong().coerceAtLeast(0L)

    /** Snapshots the current anchor-extrapolated position into [positionMs]/[reportedPositionMs]. */
    fun freezeAtLivePosition() {
        val current = livePositionMs()
        positionMs = current
        reportedPositionMs = current
        anchorMark = timeSource.markNow()
        displayClock.reset()
    }

    fun previewSeek(position: Float) {
        hasExplicitPosition = true
        isSeeking = true
        positionMs = clamp(position)
    }

    fun finishScrub() {
        isSeeking = false
    }

    fun cancelScrub() {
        if (!isSeeking) return
        isSeeking = false
        displayClock.reset()
        positionMs = livePositionMs()
    }

    fun markComplete() {
        if (durationMs > 0f) {
            positionMs = durationMs
            reportedPositionMs = durationMs
            anchorMark = timeSource.markNow()
            anchorRevision++
        }
    }

    fun resetPosition(targetMs: Float = 0f) {
        hasExplicitPosition = true
        isSeeking = false
        displayClock.reset()
        cancelPendingSeek()
        positionMs = clamp(targetMs)
        reportedPositionMs = positionMs
        anchorMark = timeSource.markNow()
        anchorRevision++
        discontinuityEpoch++
    }

    fun beginSeek(targetMs: Float) {
        hasExplicitPosition = true
        displayClock.reset()
        positionMs = clamp(targetMs)
        deferredSeekMs = null
        acceptNextPlayerPosition = false
        seekObservedNotPlaying = false
        pendingSeek = positionMs to timeSource.markNow()
        anchorRevision++
        discontinuityEpoch++
    }

    fun deferSeek(targetMs: Float) {
        hasExplicitPosition = true
        positionMs = clamp(targetMs)
        pendingSeek = null
        seekObservedNotPlaying = false
        acceptNextPlayerPosition = false
        deferredSeekMs = positionMs
        anchorRevision++
        discontinuityEpoch++
    }

    fun cancelPendingSeek() {
        pendingSeek = null
        seekObservedNotPlaying = false
        deferredSeekMs = null
        acceptNextPlayerPosition = true
    }

    private fun resolvePendingSeekIfReady(justResumedAfterBuffering: Boolean = false) {
        val pending = pendingSeek ?: return
        val [target, started] = pending
        val elapsed = started.elapsedNow()
        val advanceMs = if (backendPlaying) elapsed.inWholeMilliseconds * playbackSpeed else 0.0
        val reached =
            reportedPositionMs >= target - 250f && reportedPositionMs <= target + advanceMs + 250f
        val settledFast = justResumedAfterBuffering && reached
        val settledByTimer =
            (reached && elapsed >= SEEK_SUPPRESS_MIN_DURATION) || elapsed >= SEEK_SUPPRESS_TIMEOUT
        if (!settledFast && !settledByTimer) return

        pendingSeek = null
        seekObservedNotPlaying = false
        acceptNextPlayerPosition = false
        displayClock.reset()
        val landed = if (backendPlaying) {
            val ageMs = anchorMark.elapsedNow().inWholeNanoseconds / 1_000_000.0
            clamp((reportedPositionMs.toDouble() + ageMs * playbackSpeed).toFloat())
        } else {
            clamp(reportedPositionMs)
        }
        positionMs = landed
    }

    fun applyPlayerPosition(reportedMs: Float, discontinuity: Boolean = false) {
        // The media can take arbitrarily long to open; don't time out a seek
        // before it has even been submitted to the backend.
        if (isSeeking || deferredSeekMs != null) return
        var resetPosition = discontinuity || acceptNextPlayerPosition
        pendingSeek?.let { [target, started] ->
            val elapsed = started.elapsedNow()
            val advanceMs = if (backendPlaying) elapsed.inWholeMilliseconds * playbackSpeed else 0.0
            val reached = reportedMs >= target - 250f && reportedMs <= target + advanceMs + 250f
            // The backend may first echo the requested position, then briefly
            // report an old one while its decoder finishes seeking. Suppress
            // both until either buffering finishes at the target or the window expires.
            if (elapsed < SEEK_SUPPRESS_MIN_DURATION ||
                (!reached && elapsed < SEEK_SUPPRESS_TIMEOUT)
            ) return
            pendingSeek = null
            seekObservedNotPlaying = false
            // A rejected/timed-out seek must be able to restore the real position.
            resetPosition = !reached
        }
        acceptNextPlayerPosition = false
        val nextPositionMs = clamp(reportedMs)
        if (nextPositionMs > 0f) hasExplicitPosition = true
        positionMs = if (resetPosition) nextPositionMs else maxOf(positionMs, nextPositionMs)
    }

    private fun clamp(value: Float): Float = value.coerceIn(
        0f,
        if (durationMs > 0f) durationMs else Float.MAX_VALUE
    )

    fun beginSelection() {
        firstSample = true
        displayClock.reset()
    }

    fun resetDisplayClock() {
        displayClock.reset()
    }

    fun setMetadataDuration(duration: Long?) {
        if (duration != null && duration > 0L && durationMs <= 0f) {
            durationMs = duration.toFloat()
            anchorRevision++
        }
    }

    fun applyInitialStartPosition(startMs: Float) {
        if (hasExplicitPosition || startMs <= 0f || positionMs > 0f) return
        val clamped = clamp(startMs)
        positionMs = clamped
        reportedPositionMs = clamped
        anchorMark = timeSource.markNow()
        hasExplicitPosition = true
        anchorRevision++
    }

    fun updateBackend(state: PlayerDeckState, discontinuity: Boolean = false) {
        val nextDurationMs = state.durationMs?.takeIf { it > 0L }?.toFloat() ?: durationMs
        val nextBufferedMs = state.bufferedPositionMs?.toFloat()
        val nextSpeed = state.speed.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val nextPlaying = state.isPlaying
        val nextLive = state.isLive
        val nextReportedMs = state.positionMs.coerceAtLeast(0L).toFloat()

        if (pendingSeek != null && !nextPlaying) {
            seekObservedNotPlaying = true
        }
        val resumedAfterSeekBuffer = pendingSeek != null && seekObservedNotPlaying && nextPlaying

        val previousLiveMs = livePositionMs()
        val clockStateChanged =
            firstSample ||
                discontinuity ||
                nextPlaying != backendPlaying ||
                nextSpeed != playbackSpeed ||
                nextLive != isLive
        val durationChanged = nextDurationMs != durationMs
        val bufferedChanged = hasMeaningfulBufferDelta(bufferedMs, nextBufferedMs, nextDurationMs)
        val driftMs = abs(nextReportedMs - previousLiveMs)
        val positionDrifted = driftMs > DRIFT_RESYNC_THRESHOLD_MS
        val largeJump =
            !firstSample && !discontinuity && !isAwaitingSeek && driftMs > LARGE_JUMP_THRESHOLD_MS

        if (
            !clockStateChanged &&
            !durationChanged &&
            !bufferedChanged &&
            !positionDrifted &&
            pendingSeek == null
        ) {
            return
        }

        durationMs = nextDurationMs
        bufferedMs = nextBufferedMs
        playbackSpeed = nextSpeed
        backendPlaying = nextPlaying
        isLive = nextLive

        val effectiveDiscontinuity = discontinuity || largeJump
        if (effectiveDiscontinuity && !isSeeking) {
            displayClock.reset()
            if (discontinuity) cancelPendingSeek()
        }

        val shouldReanchor =
            clockStateChanged || positionDrifted || effectiveDiscontinuity || !nextPlaying || resumedAfterSeekBuffer
        if (shouldReanchor) {
            reportedPositionMs = clamp(nextReportedMs)
            anchorMark = timeSource.markNow()
            anchorRevision++
            if (largeJump) discontinuityEpoch++
        } else if (durationChanged || bufferedChanged) {
            anchorRevision++
        }

        if (resumedAfterSeekBuffer) {
            resolvePendingSeekIfReady(justResumedAfterBuffering = true)
        }
        if (state.status == PlayerMediaStatus.Ended) {
            settlePendingSeekOnEnded(nextReportedMs, nextDurationMs)
        }

        if (firstSample || effectiveDiscontinuity || !nextPlaying || pendingSeek != null) {
            applyPlayerPosition(reportedPositionMs, discontinuity = firstSample || effectiveDiscontinuity)
        }
        firstSample = false
    }

    private fun settlePendingSeekOnEnded(nextReportedMs: Float, nextDurationMs: Float) {
        val pending = pendingSeek ?: return
        if (isSeeking || deferredSeekMs != null) return
        val target = pending.first
        val nearEndTarget = nextDurationMs > 0f && target >= nextDurationMs - 2_000f
        val reachedTarget = nextReportedMs >= target - 250f && nextReportedMs <= target + 2_000f
        if (!nearEndTarget && !reachedTarget) return
        pendingSeek = null
        seekObservedNotPlaying = false
        acceptNextPlayerPosition = false
        displayClock.reset()
        positionMs = if (nextDurationMs > 0f) nextDurationMs else clamp(nextReportedMs)
    }

    internal fun updateRemoteBackend(state: PlayerDeckState, remoteDiscontinuityEpoch: Long) {
        val epochChanged =
            lastRemoteDiscontinuityEpoch != Long.MIN_VALUE &&
                remoteDiscontinuityEpoch != lastRemoteDiscontinuityEpoch
        lastRemoteDiscontinuityEpoch = remoteDiscontinuityEpoch
        updateBackend(state, discontinuity = epochChanged)
    }

    /** Advances display values smoothly from the current monotonic clock anchor. */
    fun renderFrame(frameTimeNanos: Long) {
        resolvePendingSeekIfReady()
        if (!backendPlaying) {
            displayClock.reset()
            return
        }
        if (isAwaitingSeek) return
        val anchorAgeNanos = anchorMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)
        val next = displayClock.positionAtAnchor(
            anchorPositionMs = reportedPositionMs.toLong(),
            anchorAgeNanos = anchorAgeNanos,
            anchorVersion = anchorRevision,
            frameTimeNanos = frameTimeNanos,
            playing = backendPlaying,
            speed = playbackSpeed,
        ).toFloat()
        if (next > 0f) hasExplicitPosition = true
        positionMs = clamp(next)
    }

    private fun hasMeaningfulBufferDelta(
        previous: Float?,
        next: Float?,
        duration: Float,
    ): Boolean {
        if (previous == next) return false
        if (previous == null || next == null) return true
        return abs(next - previous) >= BUFFER_PUBLISH_DELTA_MS ||
            (duration > 0f && next >= duration && previous < duration)
    }
}

package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val SEEK_SUPPRESS_MIN_DURATION = 350.milliseconds
private val SEEK_SUPPRESS_TIMEOUT = 3.seconds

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
    private var acceptNextPlayerPosition = true

    /** A seek made before the current media is ready to accept it. */
    var deferredSeekMs by mutableStateOf<Float?>(null)
        private set

    val isAwaitingSeek: Boolean
        get() = isSeeking || deferredSeekMs != null || pendingSeek != null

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
        positionMs = clamp(reportedPositionMs)
    }

    fun markComplete() {
        if (durationMs > 0f) positionMs = durationMs
    }

    fun resetPosition(targetMs: Float = 0f) {
        hasExplicitPosition = true
        isSeeking = false
        displayClock.reset()
        cancelPendingSeek()
        positionMs = clamp(targetMs)
        reportedPositionMs = positionMs
    }

    fun beginSeek(targetMs: Float) {
        hasExplicitPosition = true
        displayClock.reset()
        positionMs = clamp(targetMs)
        deferredSeekMs = null
        acceptNextPlayerPosition = false
        pendingSeek = positionMs to timeSource.markNow()
    }

    fun deferSeek(targetMs: Float) {
        hasExplicitPosition = true
        positionMs = clamp(targetMs)
        pendingSeek = null
        acceptNextPlayerPosition = false
        deferredSeekMs = positionMs
    }

    fun cancelPendingSeek() {
        pendingSeek = null
        deferredSeekMs = null
        acceptNextPlayerPosition = true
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
            // both for the first few playback frames.
            if (elapsed < SEEK_SUPPRESS_MIN_DURATION ||
                (!reached && elapsed < SEEK_SUPPRESS_TIMEOUT)
            ) return
            pendingSeek = null
            // A rejected/timed-out seek must be able to restore the real position.
            resetPosition = !reached
        }
        acceptNextPlayerPosition = false
        val nextPositionMs = clamp(reportedMs)
        if (nextPositionMs > 0f) hasExplicitPosition = true
        // New samples can trail the frame-interpolated position. Hold until
        // playback catches up instead of pulling the lyrics and seekbar back.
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

    fun setMetadataDuration(duration: Long?) {
        if (duration != null && duration > 0L && durationMs <= 0f) {
            durationMs = duration.toFloat()
        }
    }

    fun applyInitialStartPosition(startMs: Float) {
        if (hasExplicitPosition || startMs <= 0f || positionMs > 0f) return
        val clamped = clamp(startMs)
        positionMs = clamped
        reportedPositionMs = clamped
        hasExplicitPosition = true
    }

    fun updateBackend(state: PlayerDeckState) {
        state.durationMs?.takeIf { it > 0L }?.let { durationMs = it.toFloat() }
        bufferedMs = state.bufferedPositionMs?.toFloat()
        playbackSpeed = state.speed
        backendPlaying = state.isPlaying
        isLive = state.isLive
        reportedPositionMs = state.positionMs.coerceAtLeast(0L).toFloat()
        applyPlayerPosition(reportedPositionMs, discontinuity = firstSample)
        firstSample = false
    }

    /** Only interpolates display values. Native samples and seeks are owned by the session. */
    fun renderFrame(frameTimeNanos: Long) {
        if (!backendPlaying) {
            displayClock.reset()
            return
        }
        if (isAwaitingSeek) return
        applyPlayerPosition(
            displayClock.positionAt(
                reportedPositionMs.toLong(), frameTimeNanos, backendPlaying, playbackSpeed,
            ).toFloat()
        )
    }
}

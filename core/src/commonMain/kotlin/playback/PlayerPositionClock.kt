package dev.brahmkshatriya.echo.app.playback

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

private const val LARGE_JUMP_SNAP_MS = 500.0
private const val STEADY_LOCK_TOLERANCE_MS = 1.0
private const val SLEW_TIME_CONSTANT_MS = 250.0
private const val MAX_SLEW_RATE_FRACTION = 0.10

/**
 * A monotonic display-frame clock reconciled with backend position samples or event-driven clock
 * anchors.
 *
 * When [maxSampleAgeNanos] is `null` (event-driven anchor mode), playback advances smoothly from
 * the current anchor at `speed` without freezing between silent backend intervals. Small drift
 * resyncs slew gently (<= 10% rate adjustment); large jumps (> 500 ms) snap cleanly.
 */
class PlayerPositionClock(private val maxSampleAgeNanos: Long? = null) {
    private var initialized = false
    private var samplePositionMs = 0L
    private var sampleTimeNanos = 0L
    private var anchorVersion = Long.MIN_VALUE
    private var previousFrameNanos = 0L
    private var positionMs = 0.0
    private var wasPlaying = false
    private var previousSpeed = 1.0

    fun reset() {
        initialized = false
        anchorVersion = Long.MIN_VALUE
    }

    /** Event-driven anchor mode used by [PlayerTimelineState]. */
    fun positionAtAnchor(
        anchorPositionMs: Long,
        anchorAgeNanos: Long,
        anchorVersion: Long,
        frameTimeNanos: Long,
        playing: Boolean,
        speed: Double,
    ): Double {
        val playbackSpeed = speed.takeIf { it.isFinite() && it >= 0.0 } ?: 1.0
        val clampedAnchor = anchorPositionMs.coerceAtLeast(0L)
        val effectiveAnchorTimeNanos = frameTimeNanos - anchorAgeNanos.coerceAtLeast(0L)

        if (!initialized) {
            initialized = true
            samplePositionMs = clampedAnchor
            sampleTimeNanos = effectiveAnchorTimeNanos
            this.anchorVersion = anchorVersion
            previousFrameNanos = frameTimeNanos
            val initialElapsedMs = if (playing) {
                (frameTimeNanos - effectiveAnchorTimeNanos).coerceAtLeast(0L) / 1_000_000.0 * playbackSpeed
            } else {
                0.0
            }
            positionMs = clampedAnchor + initialElapsedMs
            wasPlaying = playing
            previousSpeed = playbackSpeed
            return positionMs
        }

        val anchorChanged =
            anchorVersion != this.anchorVersion ||
                playing != wasPlaying ||
                playbackSpeed != previousSpeed

        if (anchorChanged) {
            samplePositionMs = clampedAnchor
            sampleTimeNanos = effectiveAnchorTimeNanos
            this.anchorVersion = anchorVersion
        }

        val wasAdvancing = wasPlaying
        wasPlaying = playing
        previousSpeed = playbackSpeed

        val frameDeltaNanos = (frameTimeNanos - previousFrameNanos).coerceAtLeast(0L)
        previousFrameNanos = frameTimeNanos

        if (!playing) {
            positionMs = clampedAnchor.toDouble()
            return positionMs
        }

        val elapsedSinceAnchorMs =
            (frameTimeNanos - sampleTimeNanos).coerceAtLeast(0L) / 1_000_000.0
        val targetMs = samplePositionMs + elapsedSinceAnchorMs * playbackSpeed

        if (!wasAdvancing) {
            positionMs = targetMs
            return positionMs
        }

        val advanceMs = frameDeltaNanos / 1_000_000.0 * playbackSpeed
        val predictedMs = positionMs + advanceMs
        val errorMs = targetMs - predictedMs

        positionMs = when {
            abs(errorMs) > LARGE_JUMP_SNAP_MS -> targetMs
            !anchorChanged && abs(errorMs) <= STEADY_LOCK_TOLERANCE_MS -> targetMs
            advanceMs > 0.0 -> {
                val frameMs = frameDeltaNanos / 1_000_000.0
                val correction = (errorMs * (1.0 - exp(-frameMs / SLEW_TIME_CONSTANT_MS)))
                    .coerceIn(-advanceMs * MAX_SLEW_RATE_FRACTION, advanceMs * MAX_SLEW_RATE_FRACTION)
                (predictedMs + correction).coerceAtLeast(positionMs)
            }
            else -> predictedMs
        }
        return positionMs
    }

    /** Pull-sample mode used by beat playhead interpolation. */
    fun positionAt(
        reportedMs: Long,
        frameTimeNanos: Long,
        playing: Boolean,
        speed: Double,
    ): Double {
        val playbackSpeed = speed.takeIf { it.isFinite() && it >= 0.0 } ?: 1.0
        val maxAge = maxSampleAgeNanos ?: 750_000_000L
        if (!initialized) {
            initialized = true
            samplePositionMs = reportedMs
            sampleTimeNanos = frameTimeNanos
            previousFrameNanos = frameTimeNanos
            positionMs = reportedMs.coerceAtLeast(0L).toDouble()
            wasPlaying = playing
            previousSpeed = playbackSpeed
            return positionMs
        }

        val wasAdvancing = wasPlaying
        val changed = reportedMs != samplePositionMs
        if (changed || playing != wasPlaying || playbackSpeed != previousSpeed) {
            samplePositionMs = reportedMs
            sampleTimeNanos = frameTimeNanos
        }
        wasPlaying = playing
        previousSpeed = playbackSpeed

        val deadlineNanos = sampleTimeNanos + maxAge
        val advancingNanos =
            (min(frameTimeNanos, deadlineNanos) - min(previousFrameNanos, deadlineNanos))
                .coerceAtLeast(0L)
        previousFrameNanos = frameTimeNanos
        val advanceMs =
            if (playing && wasAdvancing) advancingNanos / 1_000_000.0 * playbackSpeed else 0.0
        val predictedMs = positionMs + advanceMs

        if (changed && abs(reportedMs - predictedMs) > 1_000.0) {
            positionMs = reportedMs.coerceAtLeast(0L).toDouble()
        } else if (!playing) {
            positionMs = maxOf(positionMs, reportedMs.toDouble())
        } else if (advanceMs > 0.0) {
            val sampleAgeMs =
                (frameTimeNanos - sampleTimeNanos).coerceIn(0L, maxAge) / 1_000_000.0
            val targetMs = reportedMs + sampleAgeMs * playbackSpeed
            val frameMs = advancingNanos / 1_000_000.0
            val correction =
                ((targetMs - predictedMs) * (1.0 - exp(-frameMs / 150.0))).coerceIn(
                    -advanceMs * 0.25,
                    advanceMs * 0.25,
                )
            positionMs = predictedMs + correction
        }
        return positionMs
    }
}

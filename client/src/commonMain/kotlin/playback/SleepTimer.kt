package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.Immutable

/**
 * Active Sleep Timer state owned by [PlayerSession].
 */
@Immutable
sealed interface SleepTimerState {
    /** No sleep timer is active. */
    data object Off : SleepTimerState

    /**
     * Countdown sleep timer pausing playback after [totalMs] milliseconds (targeting [endEpochMs]).
     * Live remaining time is exposed on [PlayerSession.sleepTimerRemainingMs] at 1 Hz while active.
     */
    data class Countdown(
        val totalMs: Long,
        val endEpochMs: Long,
    ) : SleepTimerState

    /**
     * Pauses playback cleanly when the current track ([entryId]) naturally finishes instead of
     * advancing or repeating.
     */
    data class EndOfTrack(val entryId: Int) : SleepTimerState
}

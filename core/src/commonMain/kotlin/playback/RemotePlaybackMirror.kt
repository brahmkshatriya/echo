package dev.brahmkshatriya.echo.app.playback

import dev.brahmkshatriya.echo.models.EchoError

/**
 * Serializable-friendly snapshot of a [PlaybackError] mirrored from headless `echo --core` into
 * an attached UI client.
 */
data class RemotePlaybackErrorInfo(
    val id: Long,
    val title: String,
    val details: String,
    val header: String = "Playback Error",
    val subtitle: String? = null,
    val extensionId: String? = null,
    val echoError: EchoError? = null,
    val rawMessage: String? = null,
)

/**
 * Complete playback state snapshot mirrored from headless `echo --core` into an attached UI
 * [PlayerSession].
 */
data class RemotePlaybackSnapshot(
    val queues: List<PlayerQueue>,
    val currentEntryId: Int,
    val selectionReason: SelectionReason,
    val isPlaying: Boolean,
    val isLoading: Boolean,
    val hasActivatedPlayback: Boolean,
    val radioEnabled: Boolean,
    val volume: Float,
    val lastAudibleVolume: Float,
    val favourites: Set<String>,
    val selectedQualities: Map<String, String>,
    val manualQualities: Map<String, String>,
    val autoManagedMediaIds: Set<String>,
    val autoQualityModeEnabled: Boolean,
    val autoQualityStatusLabel: String?,
    val sleepTimer: SleepTimerState,
    val sleepTimerRemainingMs: Long,
    val activeAudioInfo: PlayerAudioStreamInfo?,
    val positionMs: Long,
    val bufferedPositionMs: Long?,
    val durationMs: Long,
    val speed: Double,
    val backendPlaying: Boolean,
    val isLive: Boolean,
    val hasVideoDeck: Boolean,
    val pendingErrors: List<RemotePlaybackErrorInfo> = emptyList(),
    val discontinuityEpoch: Long = 0L,
)

/** High-frequency playback position/buffer update streamed while a UI window is open. */
data class RemoteTimelineSample(
    val entryId: Int,
    val positionMs: Long,
    val bufferedPositionMs: Long?,
    val durationMs: Long?,
    val speed: Double,
    val backendPlaying: Boolean,
    val isLive: Boolean,
    val isLoading: Boolean,
    val activeAudioInfo: PlayerAudioStreamInfo?,
    val discontinuityEpoch: Long = 0L,
    val sleepTimerRemainingMs: Long = 0L,
)

/**
 * Command forwarder installed on a mirrored UI [PlayerSession] so every user playback action is
 * executed authoritatively inside headless `echo --core`.
 */
interface RemotePlayerSessionDelegate {
    fun play()
    fun pause()
    fun togglePlayPause()
    fun next()
    fun previous()
    fun selectEntry(entryId: Int)
    fun seekTo(entryId: Int, positionMs: Float)
    fun setVolume(volume: Float)
    fun setShuffle(enabled: Boolean, currentEntryId: Int)
    fun setRepeatMode(mode: RepeatMode)
    fun setFavourite(entryId: Int, favourite: Boolean)
    fun enqueueNext(items: List<PlayableMedia>, source: QueueSource)
    fun addToQueue(items: List<PlayableMedia>, source: QueueSource)
    fun replaceQueue(
        seeds: List<QueueSeed>,
        startPlaying: Boolean,
        startIndex: Int,
        shuffle: Boolean,
        keepStartIndexOnShuffle: Boolean,
    )
    fun clearQueue()
    fun removeQueueGroup(queueId: String)
    fun moveQueueEntry(fromEntryId: Int, toIndex: Int)
    fun selectQuality(entryId: Int, qualityId: String)
    fun selectAutoQuality(entryId: Int)
    fun selectAudioOutput(id: String?)
    fun setSleepTimerDuration(durationMs: Long)
    fun setSleepTimerEndOfTrack()
    fun cancelSleepTimer()
    fun dismissError(id: Long)
    fun requestQueueLoadMore(queueId: String)
    fun setAudioAnalyzerActive(active: Boolean)
}

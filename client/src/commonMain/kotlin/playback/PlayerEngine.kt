package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import dev.brahmkshatriya.echo.models.DrmConfig
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.models.SeekableByteStream
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

enum class VideoScale {
    Fit,
    Crop,
    Fill,
}

enum class PlayerMediaStatus {
    Idle,
    Opening,
    Ready,
    Ended,
    Error,
    Released,
}

data class PlayerAudioAnalyzerConfig(
    val fftSize: Int = 1024,
    val updateRateHz: Int = BEAT_UPDATES_PER_SECOND,
    val smoothing: Float = 0f,
)

class PlayerAudioFrame(
    val sampleRateHz: Int,
    val fftSize: Int,
    val frequencyResolutionHz: Float,
    val magnitudesDb: FloatArray,
    val peak: Float? = null,
)

interface PlayerAudioAnalyzer : AutoCloseable {
    val frames: Flow<PlayerAudioFrame?>
}

data class BassPlayhead(
    val uri: String,
    val positionUs: Long,
    val playing: Boolean,
    val speed: Double,
)

/**
 * Optional lookahead beat analysis probe provided by a [PlayerDeck] (for example, Android
 * ExoPlayer/MediaExtractor pre-decoding) when live FFT frames are unavailable or laggy.
 */
interface PlayerBeatProbe {
    fun playhead(): BassPlayhead?
    fun observeSeeks(onSeek: (Long) -> Unit): AutoCloseable?
    fun analyze(uri: String, positionUs: Long): Flow<BassSamples>
}

data class PlayerEngineCapabilities(
    val audio: Boolean = true,
    val video: Boolean = true,
    val hls: Boolean = true,
    val dash: Boolean = false,
    val rawByteStream: Boolean = false,
    val customHeaders: Boolean = true,
    val maxVolume: Double = 1000.0,
    val prefersLargeAnalyzerFft: Boolean = false,
)

data class PlayerDeckConfig(
    val requireHls: Boolean = false,
    val audioOnly: Boolean? = null,
    val enableCache: Boolean = true,
)

@Immutable
data class PlayerAudioStreamInfo(
    val bitrateBps: Int? = null,
    val bitrateEstimated: Boolean = false,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val channelCount: Int? = null,
    val codec: String? = null,
    val mimeType: String? = null,
)

data class PlayerDeckState(
    val status: PlayerMediaStatus = PlayerMediaStatus.Idle,
    val playWhenReady: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long? = null,
    val durationMs: Long? = null,
    val volume: Double = 100.0,
    val muted: Boolean = false,
    val speed: Double = 1.0,
    val seekable: Boolean = false,
    val uri: String? = null,
    val isLive: Boolean = false,
    val errorMessage: String? = null,
    val errorCause: Throwable? = null,
    val seekBlockedByBuffering: Boolean = false,
    val audioInfo: PlayerAudioStreamInfo? = null,
    val estimatedBandwidthBps: Long? = null,
) {
    val isPlaying: Boolean
        get() = status == PlayerMediaStatus.Ready && playWhenReady && !isBuffering
}

sealed interface PlayerDeckEvent {
    data object MediaLoaded : PlayerDeckEvent

    data object MediaEnded : PlayerDeckEvent

    data class Error(
        val code: String,
        val message: String,
    ) : PlayerDeckEvent
}

sealed interface PlayableSource {
    val replayGain: ReplayGain?
        get() = null

    data class Http(
        val uri: String,
        val headers: Map<String, String> = emptyMap(),
        val mimeType: String? = null,
        val format: StreamMedia.Http.Format = StreamMedia.Http.Format.Auto,
        val isLive: Boolean = false,
        val drm: DrmConfig? = null,
        override val replayGain: ReplayGain? = null,
    ) : PlayableSource

    data class LocalFile(
        val path: String,
        val mimeType: String? = null,
        override val replayGain: ReplayGain? = null,
    ) : PlayableSource

    data class Raw(
        val stream: SeekableByteStream,
        val mimeType: String,
        override val replayGain: ReplayGain? = null,
    ) : PlayableSource

    data class Merged(
        val audio: PlayableSource,
        val video: PlayableSource,
    ) : PlayableSource {
        override val replayGain: ReplayGain?
            get() = audio.replayGain
    }
}

internal fun isLocalMediaUri(uri: String): Boolean =
    uri.startsWith("file://", ignoreCase = true) ||
        uri.startsWith("content://", ignoreCase = true) ||
        uri.startsWith("blob:", ignoreCase = true)

@Suppress("unused")
fun StreamMedia.toPlayableSource(
    fallbackMimeType: String? = null,
    includeBackgroundVideo: Boolean = false,
): PlayableSource? = when (this) {
    is StreamMedia.Http -> {
        val playbackMime = mimeType ?: when (format) {
            StreamMedia.Http.Format.Hls -> "application/x-mpegURL"
            StreamMedia.Http.Format.Dash -> "application/dash+xml"
            else -> fallbackMimeType
        }
        val audioMime = mimeType?.takeUnless(::isManifestMime)
            ?: fallbackMimeType?.takeUnless(::isManifestMime)
        if (isLocalMediaUri(url)) {
            PlayableSource.LocalFile(
                path = url,
                mimeType = audioMime ?: playbackMime,
                replayGain = replayGain,
            )
        } else {
            PlayableSource.Http(
                uri = url,
                headers = headers,
                mimeType = playbackMime,
                format = format,
                isLive = isLive,
                drm = drm,
                replayGain = replayGain,
            )
        }
    }
    is StreamMedia.LocalFile -> PlayableSource.LocalFile(
        path = uri,
        mimeType = mimeType ?: fallbackMimeType,
        replayGain = replayGain,
    )
    is StreamMedia.Raw -> PlayableSource.Raw(
        stream = stream,
        mimeType = mimeType,
        replayGain = replayGain,
    )
    is StreamMedia.Merged -> {
        val audioSrc = audio.toPlayableSource(
            fallbackMimeType = fallbackMimeType,
            includeBackgroundVideo = includeBackgroundVideo,
        )
        val videoSrc = video.toPlayableSource(
            fallbackMimeType = null,
            includeBackgroundVideo = includeBackgroundVideo,
        )
        if (audioSrc != null && videoSrc != null) PlayableSource.Merged(audioSrc, videoSrc) else null
    }
    is StreamMedia.BackgroundVideo -> if (includeBackgroundVideo) {
        PlayableSource.Http(
            uri = url,
            headers = headers,
            mimeType = fallbackMimeType,
        )
    } else {
        null
    }
    is StreamMedia.Subtitle -> null
}

/**
 * Pluggable playback deck interface provided by any [PlayerEngine] extension.
 */
interface PlayerDeck : AutoCloseable {
    val capabilities: PlayerEngineCapabilities
    val state: StateFlow<PlayerDeckState>
    val events: SharedFlow<PlayerDeckEvent>

    suspend fun load(
        source: PlayableSource,
        playWhenReady: Boolean = false,
        uriOverride: String? = null,
    ): Result<Unit>

    fun play(): Result<Unit>

    fun pause(): Result<Unit>

    fun stop(): Result<Unit>

    fun seekTo(positionMs: Long): Result<Unit>

    fun setVolume(volume: Double): Result<Unit>

    var volume: Double
    var muted: Boolean
    var speed: Double

    fun setAudioOutput(deviceId: String?): Result<Unit> = Result.success(Unit)

    fun bindAudioOutputs(outputs: AudioOutputs): AutoCloseable = AutoCloseable {}

    fun createAudioAnalyzer(config: PlayerAudioAnalyzerConfig = PlayerAudioAnalyzerConfig()): PlayerAudioAnalyzer? = null

    val beatProbe: PlayerBeatProbe?
        get() = null
}

/**
 * Pluggable playback engine contract supplied by player extensions (`Capability.PlayerEngine`).
 */
interface PlayerEngine {
    val id: String
    val name: String
    val capabilities: PlayerEngineCapabilities

    fun createDeck(config: PlayerDeckConfig = PlayerDeckConfig()): PlayerDeck

    @Composable
    fun VideoSurface(deck: PlayerDeck, scale: VideoScale, modifier: Modifier)
}

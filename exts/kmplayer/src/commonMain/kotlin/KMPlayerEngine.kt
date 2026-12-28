package dev.brahmkshatriya.echo.extensions.kmplayer

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.brahmkshatriya.echo.app.playback.PlayableSource
import dev.brahmkshatriya.echo.app.playback.PlayerAudioAnalyzer
import dev.brahmkshatriya.echo.app.playback.PlayerAudioAnalyzerConfig
import dev.brahmkshatriya.echo.app.playback.PlayerAudioFrame
import dev.brahmkshatriya.echo.app.playback.PlayerAudioStreamInfo
import dev.brahmkshatriya.echo.app.playback.PlayerDeck
import dev.brahmkshatriya.echo.app.playback.PlayerDeckConfig
import dev.brahmkshatriya.echo.app.playback.PlayerDeckEvent
import dev.brahmkshatriya.echo.app.playback.PlayerDeckState
import dev.brahmkshatriya.echo.app.playback.PlayerEngine
import dev.brahmkshatriya.echo.app.playback.PlayerEngineCapabilities
import dev.brahmkshatriya.echo.app.playback.PlayerMediaStatus
import dev.brahmkshatriya.echo.app.playback.VideoScale
import dev.brahmkshatriya.echo.models.SeekableByteStream
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kmplayer.KMAudioAnalyzer
import dev.brahmkshatriya.kmplayer.KMAudioAnalyzerConfig
import dev.brahmkshatriya.kmplayer.KMBackendKind
import dev.brahmkshatriya.kmplayer.KMByteReader
import dev.brahmkshatriya.kmplayer.KMByteStream
import dev.brahmkshatriya.kmplayer.KMCacheConfig
import dev.brahmkshatriya.kmplayer.KMMediaSource
import dev.brahmkshatriya.kmplayer.KMMediaSourceType
import dev.brahmkshatriya.kmplayer.KMMediaStatus
import dev.brahmkshatriya.kmplayer.KMPlayer
import dev.brahmkshatriya.kmplayer.KMPlayerConfig
import dev.brahmkshatriya.kmplayer.KMPlayerEvent
import dev.brahmkshatriya.kmplayer.KMPlayerState
import dev.brahmkshatriya.kmplayer.KMResult
import dev.brahmkshatriya.kmplayer.KMVideoScale
import dev.brahmkshatriya.kmplayer.compose.KMVideoSurface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.milliseconds

private const val MIN_CACHE_SIZE_MB = 100
private const val MAX_CACHE_SIZE_MB = 50 * 1024

internal data class KMPlayerDeckOptions(
    val enableCache: Boolean = true,
    val cacheMaxSizeMb: Int = 256,
    val cacheMaxTrackMb: Int = 48,
    val audioOffload: Boolean = false,
)

/**
 * [PlayerEngine] implementation backed by KMPlayer.
 */
object KMPlayerEngine : PlayerEngine {
    override val id: String = "kmplayer"
    override val name: String = "KMPlayer"
    override val capabilities: PlayerEngineCapabilities = PlayerEngineCapabilities(
        audio = true,
        video = true,
        hls = true,
        dash = false,
        rawByteStream = true,
        customHeaders = true,
        maxVolume = KMPlayer.MaxVolume,
    )

    override fun createDeck(config: PlayerDeckConfig): PlayerDeck =
        createDeck(config, KMPlayerDeckOptions())

    internal fun createDeck(
        config: PlayerDeckConfig,
        options: KMPlayerDeckOptions,
    ): PlayerDeck {
        val cacheConfig = if (config.enableCache && options.enableCache) {
            val maxSizeBytes = options.cacheMaxSizeMb.coerceIn(MIN_CACHE_SIZE_MB, MAX_CACHE_SIZE_MB).toLong() * 1024L * 1024L
            val maxTrackBytes = (options.cacheMaxTrackMb.coerceIn(4, 1024).toLong() * 1024L * 1024L)
                .coerceAtMost(maxSizeBytes)
            KMCacheConfig(
                maxSizeBytes = maxSizeBytes,
                maxTrackBytes = maxTrackBytes,
                cacheName = ECHO_KMPLAYER_CACHE_NAME,
            )
        } else {
            null
        }
        val kmConfig = KMPlayerConfig(
            requireHls = config.requireHls,
            audioOnly = config.audioOnly,
            cache = cacheConfig,
        )
        val player = when (val result = KMPlayer.create(kmConfig)) {
            is KMResult.Success -> result.value
            is KMResult.Failure -> throw IllegalStateException(result.error.message, result.error.cause)
        }
        // KMPlayerConfig does not expose an explicit audio-offload toggle: on Android Media3,
        // hardware offload is managed automatically and stays active whenever video, volume
        // boost (>100%), and the PCM analyzer tap are inactive. Enabling audioOffload keeps
        // hardware offload eligible by disabling the PCM analyzer tap.
        val disableAnalyzerForOffload = kmPlayerSupportsAudioOffload && options.audioOffload
        return KMPlayerDeck(
            kmPlayer = player,
            enableAudioAnalyzer = !disableAnalyzerForOffload,
        )
    }

    @Composable
    override fun VideoSurface(deck: PlayerDeck, scale: VideoScale, modifier: Modifier) {
        val kmDeck = deck as? KMPlayerDeck ?: return
        KMVideoSurface(
            player = kmDeck.kmPlayer,
            modifier = modifier,
            scale = scale.toKmScale(),
        )
    }
}

@OptIn(ExperimentalAtomicApi::class)
class KMPlayerDeck internal constructor(
    internal val kmPlayer: KMPlayer,
    private val enableAudioAnalyzer: Boolean = true,
) : PlayerDeck {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val kmCapabilities = kmPlayer.capabilities
    private val backendKind = kmCapabilities.backend
    private val _state = MutableStateFlow(kmPlayer.state.value.toDeckState(backendKind))
    private val _events = MutableSharedFlow<PlayerDeckEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val closed = AtomicBoolean(false)

    override val capabilities: PlayerEngineCapabilities = PlayerEngineCapabilities(
        audio = kmCapabilities.audio,
        video = kmCapabilities.video,
        hls = kmCapabilities.hls,
        dash = kmCapabilities.dash,
        rawByteStream = kmCapabilities.rawByteStream,
        customHeaders = kmCapabilities.customHeaders,
        maxVolume = kmCapabilities.maxVolume,
        prefersLargeAnalyzerFft = backendKind == KMBackendKind.HtmlMedia,
    )
    override val state: StateFlow<PlayerDeckState> = _state.asStateFlow()
    override val events: SharedFlow<PlayerDeckEvent> = _events.asSharedFlow()

    init {
        scope.launch {
            kmPlayer.state.collect { kmState ->
                _state.value = kmState.toDeckState(backendKind)
            }
        }
        scope.launch {
            kmPlayer.events.collect { kmEvent ->
                val mapped = when (kmEvent) {
                    KMPlayerEvent.MediaLoaded -> PlayerDeckEvent.MediaLoaded
                    KMPlayerEvent.MediaEnded -> PlayerDeckEvent.MediaEnded
                    is KMPlayerEvent.PlaybackError -> PlayerDeckEvent.Error(
                        code = kmEvent.error.code,
                        message = kmEvent.error.message,
                    )
                }
                _events.emit(mapped)
            }
        }
    }

    override suspend fun load(
        source: PlayableSource,
        playWhenReady: Boolean,
        uriOverride: String?,
    ): Result<Unit> {
        val mediaSource = runCatchingNonCancellation { source.toKmMediaSource(uriOverride) }
            .getOrElse { return Result.failure(it) }
        return kmPlayer.load(mediaSource, playWhenReady = playWhenReady).toKotlinResult()
    }

    override fun play(): Result<Unit> = kmPlayer.play().toKotlinResult()

    override fun pause(): Result<Unit> = kmPlayer.pause().toKotlinResult()

    override fun stop(): Result<Unit> = kmPlayer.stop().toKotlinResult()

    override fun seekTo(positionMs: Long): Result<Unit> =
        kmPlayer.seekTo(positionMs.milliseconds).toKotlinResult()

    override fun setVolume(volume: Double): Result<Unit> =
        kmPlayer.setVolume(volume).toKotlinResult()

    override var volume: Double
        get() = kmPlayer.volume
        set(value) {
            kmPlayer.volume = value
        }

    override var muted: Boolean
        get() = kmPlayer.muted
        set(value) {
            kmPlayer.muted = value
        }

    override var speed: Double
        get() = kmPlayer.speed
        set(value) {
            kmPlayer.speed = value
        }

    override fun setAudioOutput(deviceId: String?): Result<Unit> =
        kmPlayer.setAudioOutputDevice(deviceId).toKotlinResult()

    override fun bindAudioOutputs(outputs: AudioOutputs): AutoCloseable =
        bindKmPlayerAudioOutputs(outputs, kmPlayer)

    override fun createAudioAnalyzer(config: PlayerAudioAnalyzerConfig): PlayerAudioAnalyzer? {
        if (!enableAudioAnalyzer) return null
        val kmAnalyzer = (
            kmPlayer.createAudioAnalyzer(
                KMAudioAnalyzerConfig(
                    fftSize = config.fftSize,
                    updateRateHz = config.updateRateHz,
                    smoothing = config.smoothing,
                ),
            ) as? KMResult.Success
            )?.value ?: return null
        return KMPlayerAudioAnalyzerAdapter(kmAnalyzer)
    }

    override fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        scope.cancel()
        kmPlayer.close()
    }
}

private class KMPlayerAudioAnalyzerAdapter(
    private val delegate: KMAudioAnalyzer,
) : PlayerAudioAnalyzer {
    override val frames: Flow<PlayerAudioFrame?> = delegate.frames.map { frame ->
        frame?.let {
            PlayerAudioFrame(
                sampleRateHz = it.sampleRateHz,
                fftSize = it.fftSize,
                frequencyResolutionHz = it.frequencyResolutionHz,
                magnitudesDb = it.magnitudesDb,
                peak = it.peak,
            )
        }
    }

    override fun close() = delegate.close()
}

internal expect val kmPlayerSupportsAudioOffload: Boolean

internal expect fun bindKmPlayerAudioOutputs(outputs: AudioOutputs, player: KMPlayer): AutoCloseable

internal fun <T> KMResult<T>.toKotlinResult(): Result<T> = when (this) {
    is KMResult.Success -> Result.success(value)
    is KMResult.Failure -> Result.failure(IllegalStateException(error.message, error.cause))
}

internal fun KMPlayerState.toDeckState(backendKind: KMBackendKind): PlayerDeckState = PlayerDeckState(
    status = when (mediaStatus) {
        KMMediaStatus.Idle -> PlayerMediaStatus.Idle
        KMMediaStatus.Opening -> PlayerMediaStatus.Opening
        KMMediaStatus.Ready -> PlayerMediaStatus.Ready
        KMMediaStatus.Ended -> PlayerMediaStatus.Ended
        KMMediaStatus.Error -> PlayerMediaStatus.Error
        KMMediaStatus.Released -> PlayerMediaStatus.Released
    },
    playWhenReady = playWhenReady,
    isBuffering = isBuffering,
    positionMs = position.inWholeMilliseconds,
    bufferedPositionMs = bufferedPosition?.inWholeMilliseconds,
    durationMs = duration?.inWholeMilliseconds,
    volume = volume,
    muted = muted,
    speed = speed,
    seekable = seekable,
    uri = uri,
    isLive = isLive,
    errorMessage = error?.message,
    errorCause = error?.cause,
    seekBlockedByBuffering = backendKind == KMBackendKind.GStreamer && isBuffering,
    audioInfo = audioInfo?.let { info ->
        PlayerAudioStreamInfo(
            bitrateBps = info.bitrateBps,
            bitrateEstimated = info.bitrateEstimated,
            sampleRateHz = info.sampleRateHz,
            bitDepth = info.bitDepth,
            channelCount = info.channelCount,
            codec = info.codec,
            mimeType = info.mimeType,
        )
    },
    estimatedBandwidthBps = estimatedBandwidthBps,
)

internal fun VideoScale.toKmScale(): KMVideoScale = when (this) {
    VideoScale.Fit -> KMVideoScale.Fit
    VideoScale.Crop -> KMVideoScale.Crop
    VideoScale.Fill -> KMVideoScale.Fill
}

internal fun SeekableByteStream.toKmByteStream(): KMByteStream {
    val delegate = this
    return object : KMByteStream {
        override val contentLength: Long? get() = delegate.contentLength
        override val seekable: Boolean get() = delegate.seekable

        override suspend fun open(offset: Long, length: Long?): KMByteReader {
            val reader = delegate.open(offset = offset, length = length)
            return object : KMByteReader {
                override suspend fun read(maxBytes: Int): ByteArray? = reader.read(maxBytes)
                override suspend fun close() = reader.close()
            }
        }
    }
}

internal fun PlayableSource.toKmMediaSource(uriOverride: String? = null): KMMediaSource = when (this) {
    is PlayableSource.Http -> {
        val type = when (format) {
            StreamMedia.Http.Format.Hls -> KMMediaSourceType.Hls
            StreamMedia.Http.Format.Dash -> KMMediaSourceType.Dash
            StreamMedia.Http.Format.Auto,
            StreamMedia.Http.Format.Progressive,
            -> KMMediaSourceType.Auto
        }
        KMMediaSource(
            uri = uriOverride ?: uri,
            mimeType = mimeType,
            type = type,
            headers = headers,
        )
    }
    is PlayableSource.LocalFile -> {
        val resolvedUri = uriOverride ?: localPathToFileUri(path)
        KMMediaSource(
            uri = resolvedUri,
            mimeType = mimeType,
            type = KMMediaSourceType.Auto,
        )
    }
    is PlayableSource.Raw -> KMMediaSource.raw(
        stream = stream.toKmByteStream(),
        mimeType = mimeType,
        uri = uriOverride ?: "kmplayer-raw://stream",
    )
    is PlayableSource.Merged -> KMMediaSource.merged(
        audio = audio.toKmMediaSource(),
        video = video.toKmMediaSource(),
        uri = uriOverride ?: "kmplayer-merged://stream",
    )
}

private const val URI_HEX_CHARS = "0123456789ABCDEF"

internal fun localPathToFileUri(path: String): String {
    if (
        path.startsWith("file://", ignoreCase = true) ||
        path.startsWith("content://", ignoreCase = true) ||
        path.startsWith("blob:", ignoreCase = true)
    ) {
        return path
    }
    val normalized = path.replace('\\', '/')
    val isUnc = normalized.startsWith("//")
    val isWindowsDrive = normalized.length >= 2 &&
        (normalized[0] in 'A'..'Z' || normalized[0] in 'a'..'z') &&
        normalized[1] == ':'
    val uriPath = when {
        isUnc -> normalized.removePrefix("//")
        isWindowsDrive -> "/$normalized"
        normalized.startsWith('/') -> normalized
        else -> "/$normalized"
    }
    return buildString("file://".length + uriPath.length + 16) {
        append("file://")
        val bytes = uriPath.encodeToByteArray()
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 0xFF
            val isDriveColon = isWindowsDrive && i == 2 && b == ':'.code
            if (isUnreservedOrPathSlash(b) || isDriveColon) {
                append(b.toChar())
            } else {
                append('%')
                append(URI_HEX_CHARS[(b ushr 4) and 0x0F])
                append(URI_HEX_CHARS[b and 0x0F])
            }
        }
    }
}

private fun isUnreservedOrPathSlash(byte: Int): Boolean =
    (byte in 'A'.code..'Z'.code) ||
        (byte in 'a'.code..'z'.code) ||
        (byte in '0'.code..'9'.code) ||
        byte == '-'.code ||
        byte == '.'.code ||
        byte == '_'.code ||
        byte == '~'.code ||
        byte == '/'.code

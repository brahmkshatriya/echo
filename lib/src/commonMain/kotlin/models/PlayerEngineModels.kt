package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Capability flags advertised by a Wasm or universal-driver playback engine (`player(...)`).
 * See [EchoPlayerEngineScope][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope] for an example.
 *
 * @see dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope
 */
@Serializable
public data class EchoPlayerCapabilities(
    public val audio: Boolean = true,
    public val video: Boolean = true,
    public val hls: Boolean = true,
    public val dash: Boolean = false,
    public val rawByteStream: Boolean = false,
    public val customHeaders: Boolean = true,
    public val maxVolume: Double = 1000.0,
    public val prefersLargeAnalyzerFft: Boolean = false,
)

/**
 * Metadata describing a playback engine registered via [dev.brahmkshatriya.echo.dsl.EchoScope.player].
 */
@Serializable
public data class EchoPlayerEngineDescriptor(
    public val id: String,
    public val name: String,
    public val capabilities: EchoPlayerCapabilities = EchoPlayerCapabilities(),
)

/** Playback lifecycle state reported by an extension-backed player deck. */
@Serializable
public enum class EchoPlayerMediaStatus {
    Idle,
    Opening,
    Ready,
    Ended,
    Error,
    Released,
}

/** Configuration passed by Echo when creating a playback deck. */
@Serializable
public data class EchoPlayerDeckConfig(
    public val requireHls: Boolean = false,
    public val audioOnly: Boolean? = null,
    public val enableCache: Boolean = true,
)

/**
 * Handle returned by `createDeck` inside [dev.brahmkshatriya.echo.dsl.EchoScope.player].
 *
 * @property deckId Extension-scoped deck identifier used for subsequent control calls.
 * @property capabilities Resolved deck capabilities (may refine the engine-level defaults).
 * @property nativeDriverDeckId Optional deck ID inside the extension's bundled native driver.
 * When present, Echo binds direct high-rate state polling, hardware video surfaces / SHM video
 * frames, and audio FFT analysis straight to the native driver without routing media data through Wasm.
 * @property directControl When `true` and [nativeDriverDeckId] is set, steady-state playback commands
 * (`load`, `play`, `pause`, `stop`, `seekTo`, `setVolume`, `setMuted`, `setSpeed`, `setAudioOutput`,
 * `closeDeck`) are sent directly to the native driver so the Wasm control-plane worker can hibernate
 * to zero RAM during playback.
 */
@Serializable
public data class EchoPlayerDeckCreated(
    public val deckId: String,
    public val capabilities: EchoPlayerCapabilities = EchoPlayerCapabilities(),
    public val nativeDriverDeckId: String? = null,
    public val directControl: Boolean = false,
)

/** Decoded audio stream technical metadata reported by a player deck. */
@Serializable
public data class EchoPlayerAudioStreamInfo(
    public val bitrateBps: Int? = null,
    public val bitrateEstimated: Boolean = false,
    public val sampleRateHz: Int? = null,
    public val bitDepth: Int? = null,
    public val channelCount: Int? = null,
    public val codec: String? = null,
    public val mimeType: String? = null,
)

/** Point-in-time playback state snapshot reported by an extension player deck. */
@Serializable
public data class EchoPlayerDeckState(
    public val status: EchoPlayerMediaStatus = EchoPlayerMediaStatus.Idle,
    public val playWhenReady: Boolean = false,
    public val isBuffering: Boolean = false,
    public val positionMs: Long = 0L,
    public val bufferedPositionMs: Long? = null,
    public val durationMs: Long? = null,
    public val volume: Double = 100.0,
    public val muted: Boolean = false,
    public val speed: Double = 1.0,
    public val seekable: Boolean = false,
    public val uri: String? = null,
    public val isLive: Boolean = false,
    public val errorMessage: String? = null,
    public val seekBlockedByBuffering: Boolean = false,
    public val audioInfo: EchoPlayerAudioStreamInfo? = null,
    public val estimatedBandwidthBps: Long? = null,
)

/** Discrete playback events emitted by an extension player deck. */
@Serializable
public sealed interface EchoPlayerDeckEvent {
    @Serializable
    public data object MediaLoaded : EchoPlayerDeckEvent

    @Serializable
    public data object MediaEnded : EchoPlayerDeckEvent

    @Serializable
    public data class Error(
        public val code: String,
        public val message: String,
    ) : EchoPlayerDeckEvent
}

/** Combined state snapshot and pending events returned by deck polling. */
@Serializable
public data class EchoPlayerDeckPollResult(
    public val state: EchoPlayerDeckState = EchoPlayerDeckState(),
    public val events: List<EchoPlayerDeckEvent> = emptyList(),
)

/** Serializable media source passed into [dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.load]. */
@Serializable
public sealed interface EchoPlayerSource {
    public val replayGain: ReplayGain?
        get() = null

    /**
     * HTTP/HTTPS playback source.
     *
     * @property proxyUrl Optional forward proxy URL (`http://`, `https://`, or `socks5://`).
     * Echo's native driver hosts rewrite proxied sources onto a local loopback proxy before
     * forwarding to the player driver, so drivers do not need custom proxy support.
     */
    @Serializable
    public data class Http(
        public val uri: String,
        public val headers: Map<String, String> = emptyMap(),
        public val method: HttpMethod = HttpMethod.Get,
        public val mimeType: String? = null,
        public val format: StreamMedia.Http.Format = StreamMedia.Http.Format.Auto,
        public val isLive: Boolean = false,
        public val drm: DrmConfig? = null,
        override val replayGain: ReplayGain? = null,
        public val proxyUrl: String? = null,
    ) : EchoPlayerSource

    @Serializable
    public data class LocalFile(
        public val path: String,
        public val mimeType: String? = null,
        override val replayGain: ReplayGain? = null,
    ) : EchoPlayerSource

    @Serializable
    public data class Merged(
        public val audio: EchoPlayerSource,
        public val video: EchoPlayerSource,
    ) : EchoPlayerSource {
        override val replayGain: ReplayGain?
            get() = audio.replayGain
    }

    @Serializable
    public data class Raw(
        public val proxyUrl: String? = null,
        public val mimeType: String,
        public val contentLength: Long? = null,
        public val seekable: Boolean = false,
        override val replayGain: ReplayGain? = null,
    ) : EchoPlayerSource
}

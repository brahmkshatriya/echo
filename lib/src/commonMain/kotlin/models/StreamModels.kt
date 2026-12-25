package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * HTTP methods supported by [StreamMedia.Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] playback sources.
 */
@Serializable
public enum class HttpMethod {
    Get,
    Post,
    Put,
    Delete,
    Patch,
    Head,
}

/**
 * Digital Rights Management configuration attached to a protected [StreamMedia.Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] source.
 *
 * ```kotlin
 * StreamMedia.Http(
 *     url = "https://cdn.example.com/manifest.mpd",
 *     format = StreamMedia.Http.Format.Dash,
 *     drm = DrmConfig(
 *         scheme = "widevine",
 *         licenseUrl = "https://license.example.com/widevine",
 *         headers = mapOf("Authorization" to "Bearer $token"),
 *     ),
 * )
 * ```
 *
 * @property scheme Protection scheme identifier (for example `"widevine"` or `"clearkey"`).
 * @property licenseUrl Optional license server URL used by the platform media pipeline.
 * @property headers HTTP headers sent with license acquisition requests.
 * @property keySystem Optional platform key-system UUID or identifier when required.
 */
@Serializable
public data class DrmConfig(
    public val scheme: String,
    public val licenseUrl: String? = null,
    public val headers: Map<String, String> = emptyMap(),
    public val keySystem: String? = null,
)

/**
 * Loudness normalization (ReplayGain / R128) metadata attached to a specific playable
 * [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] encoding.
 *
 * Values follow the ReplayGain 2.0 (-18 LUFS) reference level. Gain values are in decibels
 * (typically negative for loudly mastered tracks and positive for quiet masters), and peak
 * values are linear sample amplitudes where `1.0` equals full scale (`0 dBFS`).
 *
 * @property trackGainDb Relative gain adjustment in dB for standalone / shuffled playback.
 * @property trackPeak Optional linear peak amplitude for the track (`> 0.0`, `1.0` = full scale).
 * @property albumGainDb Relative gain adjustment in dB when playing an album sequentially.
 * @property albumPeak Optional linear peak amplitude across the album (`> 0.0`, `1.0` = full scale).
 */
@Serializable
public data class ReplayGain(
    public val trackGainDb: Double? = null,
    public val trackPeak: Double? = null,
    public val albumGainDb: Double? = null,
    public val albumPeak: Double? = null,
) {
    /** Whether neither track gain nor album gain is present. */
    public val isEmpty: Boolean
        get() = trackGainDb == null && albumGainDb == null
}

/**
 * Unloaded stream descriptor attached to [Track.streamables][dev.brahmkshatriya.echo.models.Track.streamables] (typically inside `tracks { load { ... } }`
 * when `tracks { stream { ... } }` is configured).
 *
 * When playback starts (or the user selects a quality/server/subtitle track), Echo passes the
 * chosen [Streamable][dev.brahmkshatriya.echo.models.Streamable] to `tracks { stream { track, streamable -> ... } }` to resolve a concrete
 * [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia].
 *
 * Higher [quality][dev.brahmkshatriya.echo.models.Streamable.quality] values sort ahead of lower values (for example `320` beats `128`).
 * Store transcoding or endpoint metadata in [extras][dev.brahmkshatriya.echo.models.Streamable.extras] so `stream` does not need an extra lookup if
 * the server info is already known at `load` time.
 *
 * ```kotlin
 * // 1. Attach descriptors in `tracks { load { ... } }`:
 * track(partial.id, partial.title) {
 *     streamable(
 *         id = "hls-aac",
 *         quality = 256,
 *         label = "AAC 256k",
 *         bitrate = 256,
 *         extras = mapOf("endpoint" to streamEndpoint),
 *     )
 * }
 *
 * // 2. Resolve in `tracks { stream { ... } }`:
 * stream { _, streamable ->
 *     val endpoint = streamable.extras.getValue("endpoint")
 *     val url = api.resolveSignedUrl(endpoint)
 *     url.toStreamMedia(format = StreamMedia.Http.Format.Hls)
 * }
 * ```
 *
 * @property id Non-blank unique identifier distinguishing this streamable within the parent [Track][dev.brahmkshatriya.echo.models.Track]. Must not be `"original"` (reserved by Echo's player) and must not collide with another streamable on the same track.
 * @property kind Media role of this descriptor (defaults to [Kind.Audio][dev.brahmkshatriya.echo.models.Streamable.Kind.Audio]; also [Kind.Video][dev.brahmkshatriya.echo.models.Streamable.Kind.Video], [Kind.BackgroundVideo][dev.brahmkshatriya.echo.models.Streamable.Kind.BackgroundVideo], or [Kind.Subtitle][dev.brahmkshatriya.echo.models.Streamable.Kind.Subtitle]).
 * @property quality Relative quality score used for sorting and automatic quality selection (higher is better; defaults to `0`).
 * @property label Optional non-blank user-visible label shown in the stream/quality selector (e.g., `"FLAC 24-bit"` or `"AAC 128k"`). When `null`, Echo generates a fallback label from bitrate/MIME type.
 * @property mimeType Optional MIME type hint (e.g., `"audio/mp4"`, `"application/x-mpegURL"`).
 * @property bitrate Optional bitrate in kbps (e.g., `320`) or bps (e.g., `320000`); values above `2000` are displayed as `bps / 1000 kbps`.
 * @property sampleRate Optional sample rate in Hz (for example `44100` or `48000`).
 * @property extras Arbitrary provider key-value metadata carried to `tracks { stream { ... } }`.
 * @see StreamMedia
 * @see dev.brahmkshatriya.echo.dsl.TrackFeatureScope
 */
@Serializable
public data class Streamable(
    public val id: String,
    public val kind: Kind = Kind.Audio,
    public val quality: Int = 0,
    public val label: String? = null,
    public val mimeType: String? = null,
    public val bitrate: Int? = null,
    public val sampleRate: Int? = null,
    public val extras: Map<String, String> = emptyMap(),
) {
    /** Role of a [Streamable][dev.brahmkshatriya.echo.models.Streamable] entry attached to a [Track][dev.brahmkshatriya.echo.models.Track]. */
    @Serializable
    public enum class Kind {
        /** Primary audio stream. */
        Audio,
        /** Primary video stream. */
        Video,
        /** Looping muted canvas/background video displayed behind player artwork. */
        BackgroundVideo,
        /** Timed subtitle/caption track. */
        Subtitle,
    }
}

/**
 * Resolved playable media returned by `tracks { stream { track, streamable -> ... } }`.
 *
 * ### Available stream media variants
 * - [Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] (or [String.toStreamMedia][dev.brahmkshatriya.echo.models.toStreamMedia]): progressive HTTP/HTTPS, HLS (`.m3u8`), or DASH (`.mpd`), with optional headers & [DrmConfig][dev.brahmkshatriya.echo.models.DrmConfig]
 * - [Raw][dev.brahmkshatriya.echo.models.StreamMedia.Raw]: pull-based [SeekableByteStream][dev.brahmkshatriya.echo.models.SeekableByteStream] for decrypted or custom-transport media
 * - [Merged][dev.brahmkshatriya.echo.models.StreamMedia.Merged]: separate [audio][dev.brahmkshatriya.echo.models.StreamMedia.Merged.audio] and [video][dev.brahmkshatriya.echo.models.StreamMedia.Merged.video] sources played together
 * - [Subtitle][dev.brahmkshatriya.echo.models.StreamMedia.Subtitle]: timed VTT/SRT/ASS captions for [Streamable.Kind.Subtitle][dev.brahmkshatriya.echo.models.Streamable.Kind.Subtitle]
 * - [BackgroundVideo][dev.brahmkshatriya.echo.models.StreamMedia.BackgroundVideo]: looping muted canvas video for [Streamable.Kind.BackgroundVideo][dev.brahmkshatriya.echo.models.Streamable.Kind.BackgroundVideo]
 *
 * ```kotlin
 * stream { track, s ->
 *     when (s.kind) {
 *         Streamable.Kind.Audio -> {
 *             val url = api.audioUrl(track.id, s.id)
 *             url.toStreamMedia(headers = mapOf("Referer" to host))
 *         }
 *         Streamable.Kind.Subtitle -> StreamMedia.Subtitle(
 *             url = api.subtitleUrl(track.id, s.id),
 *             format = StreamMedia.Subtitle.SubtitleFormat.Vtt,
 *             language = "en",
 *         )
 *         else -> throw EchoError.NotSupported.asException()
 *     }
 * }
 * ```
 *
 * Not directly `@Serializable` (because [Raw][dev.brahmkshatriya.echo.models.StreamMedia.Raw] and [Merged][dev.brahmkshatriya.echo.models.StreamMedia.Merged] can hold live [SeekableByteStream][dev.brahmkshatriya.echo.models.SeekableByteStream] handles); Echo bridges it over the Wasm wire protocol automatically.
 *
 * @see toStreamMedia
 * @see Streamable
 */
public sealed interface StreamMedia {
    /**
     * HTTP/HTTPS stream (progressive audio/video, HLS playlist, or DASH manifest) with optional
     * custom request [headers][dev.brahmkshatriya.echo.models.StreamMedia.Http.headers] and [drm][dev.brahmkshatriya.echo.models.StreamMedia.Http.drm] protection.
     *
     * For common URLs without custom [method][dev.brahmkshatriya.echo.models.StreamMedia.Http.method] or [drm][dev.brahmkshatriya.echo.models.StreamMedia.Http.drm], prefer [String.toStreamMedia][dev.brahmkshatriya.echo.models.toStreamMedia].
     *
     * @property url Media stream or manifest URL.
     * @property headers Optional HTTP headers forwarded directly to Echo's native player.
     * @property method HTTP request method (defaults to [HttpMethod.Get][dev.brahmkshatriya.echo.models.HttpMethod.Get]).
     * @property format Explicit container/manifest format, or [Format.Auto][dev.brahmkshatriya.echo.models.StreamMedia.Http.Format.Auto] to detect from headers/URL.
     * @property mimeType Optional MIME type override.
     * @property isVideo Set to `true` when the stream carries a video track.
     * @property isLive Set to `true` for live streams so the player disables local caching/seeking past live edge.
     * @property drm Optional DRM configuration for encrypted streams.
     */
    @Serializable
    public data class Http(
        public val url: String,
        public val headers: Map<String, String> = emptyMap(),
        public val method: HttpMethod = HttpMethod.Get,
        public val format: Format = Format.Auto,
        public val mimeType: String? = null,
        public val isVideo: Boolean = false,
        public val isLive: Boolean = false,
        public val drm: DrmConfig? = null,
        public val replayGain: ReplayGain? = null,
    ) : StreamMedia {
        /** Container or adaptive streaming protocol hint for [Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] sources. */
        @Serializable
        public enum class Format {
            /** Detect format automatically from response headers or URL extension. */
            Auto,
            /** Direct progressive file stream (MP3, M4A, Opus, FLAC, MP4, etc.). */
            Progressive,
            /** HTTP Live Streaming (`.m3u8`). */
            Hls,
            /** Dynamic Adaptive Streaming over HTTP (`.mpd`). */
            Dash,
        }
    }

    /**
     * Local device media source identified by a platform `file://`, Android SAF `content://`,
     * or Web `blob:` URI, played directly without HTTP caching.
     *
     * @property uri Platform-resolvable local URI or file path.
     * @property mimeType Optional MIME type hint (e.g., `"audio/flac"` or `"audio/mpeg"`).
     * @property isVideo Whether the local media carries a video track.
     * @property replayGain Optional loudness normalization metadata parsed from this stream.
     */
    @Serializable
    public data class LocalFile(
        public val uri: String,
        public val mimeType: String? = null,
        public val isVideo: Boolean = false,
        public val replayGain: ReplayGain? = null,
    ) : StreamMedia

    /**
     * Pull-based byte stream source consumed directly by player engines that support raw byte
     * streams without a local HTTP server (transported across the Wasm bridge via
     * [SeekableByteStream][dev.brahmkshatriya.echo.models.SeekableByteStream]).
     *
     * Use when bytes are decrypted, synthesized, or fetched via non-standard protocols inside the
     * extension process.
     *
     * ```kotlin
     * StreamMedia.Raw(
     *     stream = decryptedByteStream,
     *     mimeType = "audio/flac",
     * )
     * ```
     *
     * @property stream Pull-based [SeekableByteStream][dev.brahmkshatriya.echo.models.SeekableByteStream] backing the media.
     * @property mimeType MIME type of the byte stream (required for container probing).
     * @property isVideo Whether the stream contains video frames.
     * @property isLive Whether the stream is an unbounded live feed.
     * @property replayGain Optional loudness normalization metadata parsed from this stream.
     */
    public data class Raw(
        public val stream: SeekableByteStream,
        public val mimeType: String,
        public val isVideo: Boolean = false,
        public val isLive: Boolean = false,
        public val replayGain: ReplayGain? = null,
    ) : StreamMedia

    /**
     * Separate audio and video sources muxed or synchronized by the player.
     *
     * Useful for providers that serve adaptive video-only and audio-only streams separately.
     *
     * ```kotlin
     * StreamMedia.Merged(
     *     audio = audioUrl.toStreamMedia(mimeType = "audio/mp4"),
     *     video = videoUrl.toStreamMedia(
     *         mimeType = "video/mp4",
     *         isVideo = true,
     *     ),
     * )
     * ```
     *
     * @property audio Primary [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] supplying the audio track.
     * @property video Companion [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] supplying the video track.
     */
    public data class Merged(
        public val audio: StreamMedia,
        public val video: StreamMedia,
    ) : StreamMedia

    /**
     * Timed subtitle or closed-caption resource associated with a [Streamable.Kind.Subtitle][dev.brahmkshatriya.echo.models.Streamable.Kind.Subtitle] entry.
     *
     * ```kotlin
     * StreamMedia.Subtitle(
     *     url = "https://cdn.example.com/captions/en.vtt",
     *     format = StreamMedia.Subtitle.SubtitleFormat.Vtt,
     *     language = "en",
     * )
     * ```
     *
     * @property url Subtitle file URL.
     * @property format Subtitle file syntax ([SubtitleFormat][dev.brahmkshatriya.echo.models.StreamMedia.Subtitle.SubtitleFormat]).
     * @property headers Optional HTTP headers needed to fetch the subtitle file.
     * @property language Optional BCP-47 language code (e.g., `"en"`).
     */
    @Serializable
    public data class Subtitle(
        public val url: String,
        public val format: SubtitleFormat,
        public val headers: Map<String, String> = emptyMap(),
        public val language: String? = null,
    ) : StreamMedia {
        /** Supported subtitle file formats. */
        @Serializable
        public enum class SubtitleFormat {
            Vtt,
            Srt,
            Ass,
        }
    }

    /**
     * Looping canvas/background video associated with [Streamable.Kind.BackgroundVideo][dev.brahmkshatriya.echo.models.Streamable.Kind.BackgroundVideo] for
     * display behind the now-playing UI.
     *
     * ```kotlin
     * StreamMedia.BackgroundVideo("https://cdn.example.com/canvas.mp4")
     * ```
     *
     * @property url Background video URL.
     * @property headers Optional HTTP headers sent when loading the video.
     */
    @Serializable
    public data class BackgroundVideo(
        public val url: String,
        public val headers: Map<String, String> = emptyMap(),
    ) : StreamMedia
}

/**
 * Pull-based random-access or sequential byte stream consumed directly by [StreamMedia.Raw][dev.brahmkshatriya.echo.models.StreamMedia.Raw].
 *
 * ```kotlin
 * class ByteArrayStream(val data: ByteArray) : SeekableByteStream {
 *     override val contentLength = data.size.toLong()
 *     override val seekable = true
 *
 *     override suspend fun open(offset: Long, length: Long?) =
 *         ByteArrayReader(data, offset, length)
 * }
 *
 * class ByteArrayReader(
 *     private val data: ByteArray,
 *     offset: Long,
 *     length: Long?,
 * ) : ByteChunkReader {
 *     private var pos = offset.toInt().coerceIn(0, data.size)
 *     private val end = length?.let {
 *         (pos + it.toInt()).coerceAtMost(data.size)
 *     } ?: data.size
 *
 *     override suspend fun read(maxBytes: Int): ByteArray? {
 *         if (pos >= end) return null
 *         val next = (pos + maxBytes).coerceAtMost(end)
 *         return data.copyOfRange(pos, next).also { pos = next }
 *     }
 *
 *     override suspend fun close() {}
 * }
 * ```
 */
public interface SeekableByteStream {
    /** Total size in bytes if known up front, or `null` for unknown-length streams. */
    public val contentLength: Long?

    /** Whether arbitrary byte offsets passed to [open][dev.brahmkshatriya.echo.models.SeekableByteStream.open] are supported. */
    public val seekable: Boolean

    /**
     * Opens a reader starting at byte [offset], optionally bounded to [length] bytes.
     *
     * May be called multiple times on the same [SeekableByteStream][dev.brahmkshatriya.echo.models.SeekableByteStream] (for example on seeks or retries).
     *
     * @param offset Non-negative byte offset from the start of the stream.
     * @param length Optional maximum number of bytes to read, or `null` to read until EOF.
     * @return An open [ByteChunkReader][dev.brahmkshatriya.echo.models.ByteChunkReader]; the host calls [ByteChunkReader.close][dev.brahmkshatriya.echo.models.ByteChunkReader.close] when finished.
     */
    public suspend fun open(offset: Long, length: Long? = null): ByteChunkReader

    /**
     * Releases any underlying resources associated with this stream handle when the consumer
     * is finished opening readers from it. Defaults to a no-op for in-memory or stateless streams.
     */
    public suspend fun close() {}
}

/**
 * Chunked reader opened from [SeekableByteStream.open][dev.brahmkshatriya.echo.models.SeekableByteStream.open].
 */
public interface ByteChunkReader {
    /**
     * Reads up to [maxBytes] bytes from the current position.
     *
     * Return a non-empty [ByteArray], or `null` at end-of-stream (returning an empty `ByteArray(0)`
     * is also treated as EOF across the Wasm bridge and closes the stream).
     *
     * @param maxBytes Suggested maximum chunk size (defaults to 64 KiB).
     * @return Next non-empty chunk, or `null` when end-of-stream is reached.
     */
    public suspend fun read(maxBytes: Int = 64 * 1024): ByteArray?

    /** Releases underlying native/network resources held by this reader. */
    public suspend fun close()
}

/**
 * Wraps this URL string into a [StreamMedia.Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] playback source.
 *
 * Uses `GET` with no DRM; construct [StreamMedia.Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] directly if you need a custom
 * [StreamMedia.Http.method][dev.brahmkshatriya.echo.models.StreamMedia.Http.method] or [StreamMedia.Http.drm][dev.brahmkshatriya.echo.models.StreamMedia.Http.drm].
 *
 * ```kotlin
 * tracks {
 *     stream { track, streamable ->
 *         api.streamUrl(track.id, streamable.id).toStreamMedia(
 *             headers = mapOf("Referer" to "https://example.com"),
 *             format = StreamMedia.Http.Format.Hls,
 *         )
 *     }
 * }
 * ```
 *
 * @param headers Optional HTTP request headers forwarded to the player engine (defaults to `emptyMap()`).
 * @param format Stream protocol/container format hint (defaults to [StreamMedia.Http.Format.Auto][dev.brahmkshatriya.echo.models.StreamMedia.Http.Format.Auto]).
 * @param mimeType Optional MIME type hint (defaults to `null`).
 * @param isVideo Whether the URL streams video content (defaults to `false`).
 * @param isLive Whether the URL points to a live stream (defaults to `false`).
 * @return A configured [StreamMedia.Http][dev.brahmkshatriya.echo.models.StreamMedia.Http].
 */
public fun String.toStreamMedia(
    headers: Map<String, String> = emptyMap(),
    format: StreamMedia.Http.Format = StreamMedia.Http.Format.Auto,
    mimeType: String? = null,
    isVideo: Boolean = false,
    isLive: Boolean = false,
    replayGain: ReplayGain? = null,
): StreamMedia.Http = StreamMedia.Http(
    url = this,
    headers = headers,
    format = format,
    mimeType = mimeType,
    isVideo = isVideo,
    isLive = isLive,
    replayGain = replayGain,
)

/** Returns the stream-level [ReplayGain] metadata for playable [StreamMedia] variants, if any. */
public val StreamMedia.replayGain: ReplayGain?
    get() = when (this) {
        is StreamMedia.Http -> replayGain
        is StreamMedia.LocalFile -> replayGain
        is StreamMedia.Raw -> replayGain
        is StreamMedia.Merged -> audio.replayGain
        is StreamMedia.Subtitle,
        is StreamMedia.BackgroundVideo,
        -> null
    }

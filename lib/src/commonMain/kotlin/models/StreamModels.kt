package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * HTTP methods supported by [StreamMedia.Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] playback sources.
 *
 * **Platform support:** Android Media3 supports [Get], [Post], and [Head] (rejects [Put]/[Delete]/[Patch]);
 * browser Web players support [Get] only.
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
 * Digital Rights Management configuration attached to a protected [StreamMedia.Http] source.
 *
 * **Platform support:** Supported on Android (Media3/ExoPlayer Widevine & ClearKey) only. Desktop,
 * iOS, and Web players reject all DRM schemes.
 *
 * ```kotlin
 * val token = "license-token"
 * val media = StreamMedia.Http(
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
 * @property scheme Protection scheme identifier (e.g., `"widevine"` or `"clearkey"`).
 * @property licenseUrl Optional license server URL.
 * @property headers HTTP headers sent with license acquisition requests.
 * @property keySystem Optional platform key-system UUID or identifier.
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
 * Unloaded stream descriptor attached to [Track.streamables] inside `tracks { load { ... } }` and
 * resolved to [StreamMedia] inside `tracks { stream { ... } }`.
 *
 * Higher [quality] values sort ahead of lower values (`320` beats `128`). Store endpoint or
 * transcoding hints in [extras] to avoid redundant lookups in `stream`.
 * See [TrackFeatureScope][dev.brahmkshatriya.echo.dsl.TrackFeatureScope] and [track] for examples.
 *
 * @property id Non-blank unique ID within the parent [Track] (must not be `"original"`).
 * @property kind Media role ([Kind.Audio] by default; also [Kind.Video], [Kind.BackgroundVideo], [Kind.Subtitle]).
 * @property quality Relative quality score for sorting/selection (higher is better; defaults to `0`).
 * @property label Optional user-visible label (e.g., `"FLAC 24-bit"` or `"AAC 128k"`).
 * @property mimeType Optional MIME type hint (e.g., `"audio/mp4"`, `"application/x-mpegURL"`).
 * @property bitrate Optional bitrate in kbps (e.g., `320`) or bps (values `> 2000` display as `bps / 1000 kbps`).
 * @property sampleRate Optional sample rate in Hz (e.g., `44100` or `48000`).
 * @property extras Arbitrary key-value metadata forwarded to `tracks { stream { ... } }`.
 * @see StreamMedia
 * @see TrackBuilder.streamable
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
 * - [Http] (or [toStreamMedia]): progressive HTTP/HTTPS, HLS (`.m3u8`), or DASH (`.mpd`), with optional headers, [DrmConfig], [ReplayGain], and `proxyUrl`
 * - [LocalFile]: platform `file://`, Android SAF `content://`, or Web `blob:` URI
 * - [Raw]: pull-based [SeekableByteStream] for decrypted or custom-transport media
 * - [Merged]: separate [Merged.audio] and [Merged.video] sources played together
 * - [Subtitle]: timed VTT/SRT/ASS captions for [Streamable.Kind.Subtitle]
 * - [BackgroundVideo]: looping muted canvas video for [Streamable.Kind.BackgroundVideo]
 *
 * ```kotlin
 * stream { track, s ->
 *     when (s.kind) {
 *         Streamable.Kind.Audio -> "https://cdn.example.com/${track.id}/${s.id}.m3u8".toStreamMedia(
 *             headers = mapOf("Referer" to "https://example.com"),
 *             format = StreamMedia.Http.Format.Hls,
 *         )
 *         Streamable.Kind.Subtitle -> StreamMedia.Subtitle(
 *             url = "https://cdn.example.com/${track.id}/en.vtt",
 *             format = StreamMedia.Subtitle.SubtitleFormat.Vtt,
 *             language = "en",
 *         )
 *         Streamable.Kind.BackgroundVideo ->
 *             StreamMedia.BackgroundVideo("https://cdn.example.com/${track.id}/canvas.mp4")
 *         Streamable.Kind.Video -> "https://cdn.example.com/${track.id}/video.mp4".toStreamMedia(isVideo = true)
 *     }
 * }
 * ```
 *
 * @see toStreamMedia
 * @see Streamable
 * @see SeekableByteStream
 * @see dev.brahmkshatriya.echo.dsl.TrackFeatureScope.stream
 */
public sealed interface StreamMedia {
    /** Stream-level [ReplayGain] metadata for playable [StreamMedia] variants, if any. */
    public val replayGain: ReplayGain?
        get() = null

    /**
     * HTTP/HTTPS stream (progressive audio/video, HLS playlist, or DASH manifest) with optional
     * custom request [headers][dev.brahmkshatriya.echo.models.StreamMedia.Http.headers],
     * [drm][dev.brahmkshatriya.echo.models.StreamMedia.Http.drm] protection, and host-managed
     * [proxyUrl][dev.brahmkshatriya.echo.models.StreamMedia.Http.proxyUrl].
     *
     * For common URLs without custom [method][dev.brahmkshatriya.echo.models.StreamMedia.Http.method] or [drm][dev.brahmkshatriya.echo.models.StreamMedia.Http.drm], prefer [String.toStreamMedia][dev.brahmkshatriya.echo.models.toStreamMedia].
     *
     * When [proxyUrl] is set, Echo routes progressive media fetches (`Range` seeks and custom
     * headers included) and HLS `.m3u8` playlists (up to 2 MiB and 4,096 rewritten segment /
     * `#EXT-X-KEY` sub-routes per deck) through its host loopback proxy on Desktop and Android.
     * DASH `.mpd` manifests are not rewritten, Windows supports unauthenticated `http://`/`https://`
     * proxies only (no `socks5://` or proxy auth), and iOS and browser WasmJS do not support
     * [proxyUrl]:
     *
     * ```kotlin
     * stream { track, s ->
     *     "https://cdn.example.com/${track.id}/${s.id}.m3u8".toStreamMedia(
     *         headers = mapOf("Referer" to "https://example.com"),
     *         format = StreamMedia.Http.Format.Hls,
     *         proxyUrl = proxySetting.value.ifBlank { null }, // e.g. "http://user:pass@127.0.0.1:8080" or "socks5://127.0.0.1:1080"
     *     )
     * }
     * ```
     *
     * @property url Media stream or manifest URL.
     * @property headers Optional HTTP headers forwarded directly to Echo's native player.
     * @property method HTTP request method (defaults to [HttpMethod.Get][dev.brahmkshatriya.echo.models.HttpMethod.Get]).
     * @property format Explicit container/manifest format, or [Format.Auto][dev.brahmkshatriya.echo.models.StreamMedia.Http.Format.Auto] to detect from headers/URL.
     * @property mimeType Optional MIME type override.
     * @property isVideo Set to `true` when the stream carries a video track.
     * @property isLive Set to `true` for live streams so the player disables local caching/seeking past live edge.
     * @property drm Optional DRM configuration for encrypted streams.
     * @property replayGain Optional loudness normalization metadata.
     * @property proxyUrl Optional `http://`, `https://`, or `socks5://` proxy URL (with optional `user:pass@`) routed through Echo's host proxy; `null` plays directly.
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
        override val replayGain: ReplayGain? = null,
        public val proxyUrl: String? = null,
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
        override val replayGain: ReplayGain? = null,
    ) : StreamMedia

    /**
     * Pull-based byte stream source backed by [SeekableByteStream] (for decrypted, synthesized, or
     * custom-transport media). Works on Desktop and Android via chunked pull reads across the
     * bridge (up to 256 concurrent stream handles per worker; unsupported on browser WasmJS). See
     * [SeekableByteStream] for a complete implementation example.
     *
     * @property stream Pull-based [SeekableByteStream] backing the media.
     * @property mimeType MIME type of the byte stream (required for container probing).
     * @property isVideo Whether the stream contains video frames.
     * @property isLive Whether the stream is an unbounded live feed.
     * @property replayGain Optional loudness normalization metadata.
     * @see SeekableByteStream
     */
    public data class Raw(
        public val stream: SeekableByteStream,
        public val mimeType: String,
        public val isVideo: Boolean = false,
        public val isLive: Boolean = false,
        override val replayGain: ReplayGain? = null,
    ) : StreamMedia

    /**
     * Separate audio and video sources muxed or synchronized by the player.
     *
     * ```kotlin
     * val media = StreamMedia.Merged(
     *     audio = "https://cdn.example.com/audio.m4a".toStreamMedia(mimeType = "audio/mp4"),
     *     video = "https://cdn.example.com/video.mp4".toStreamMedia(mimeType = "video/mp4", isVideo = true),
     * )
     * ```
     *
     * @property audio Primary [StreamMedia] supplying the audio track.
     * @property video Companion [StreamMedia] supplying the video track.
     */
    public data class Merged(
        public val audio: StreamMedia,
        public val video: StreamMedia,
    ) : StreamMedia {
        override val replayGain: ReplayGain?
            get() = audio.replayGain
    }

    /**
     * Timed subtitle or closed-caption resource for [Streamable.Kind.Subtitle]. See [StreamMedia] for an example.
     *
     * Fetched host-side enforcing `permissions { http(...) }` (up to 8 MiB, 5 redirects, 20 s timeout).
     *
     * @property url Subtitle file URL.
     * @property format Subtitle syntax ([SubtitleFormat]).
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
     * Looping muted canvas/background video for [Streamable.Kind.BackgroundVideo]. See [StreamMedia] for an example.
     *
     * @property url Background video URL.
     * @property headers Optional HTTP headers sent when loading the video.
     * @property showAbstractShapes Default visibility for floating abstract shapes over this canvas (`false` by default).
     * @property showKineticLyrics Default visibility for kinetic lyrics over this canvas (`true` by default).
     */
    @Serializable
    public data class BackgroundVideo(
        public val url: String,
        public val headers: Map<String, String> = emptyMap(),
        public val showAbstractShapes: Boolean = false,
        public val showKineticLyrics: Boolean = true,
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
 *     private var pos = offset.coerceIn(0L, data.size.toLong()).toInt()
 *     private val end = length?.let {
 *         (pos.toLong() + it.coerceAtLeast(0L)).coerceAtMost(data.size.toLong()).toInt()
 *     } ?: data.size
 *
 *     override suspend fun read(maxBytes: Int): ByteArray? {
 *         if (pos >= end) return null
 *         val count = maxBytes.coerceAtLeast(1)
 *         val next = (pos.toLong() + count.toLong()).coerceAtMost(end.toLong()).toInt()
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
 * Wraps this URL string into a [StreamMedia.Http] playback source (`GET`, no DRM; construct
 * [StreamMedia.Http] directly for custom [HttpMethod] or [DrmConfig]).
 * See [StreamMedia] for an example.
 *
 * @param headers Optional HTTP request headers forwarded to the player engine.
 * @param format Stream protocol/container format hint ([StreamMedia.Http.Format.Auto] by default).
 * @param mimeType Optional MIME type hint.
 * @param isVideo Whether the URL streams video content.
 * @param isLive Whether the URL points to a live stream.
 * @param replayGain Optional loudness normalization metadata.
 * @param proxyUrl Optional `http://`, `https://`, or `socks5://` proxy URL (with optional `user:pass@`) routed through Echo's host proxy for progressive and HLS streams.
 * @see StreamMedia
 */
public fun String.toStreamMedia(
    headers: Map<String, String> = emptyMap(),
    format: StreamMedia.Http.Format = StreamMedia.Http.Format.Auto,
    mimeType: String? = null,
    isVideo: Boolean = false,
    isLive: Boolean = false,
    replayGain: ReplayGain? = null,
    proxyUrl: String? = null,
): StreamMedia.Http = StreamMedia.Http(
    url = this,
    headers = headers,
    format = format,
    mimeType = mimeType,
    isVideo = isVideo,
    isLive = isLive,
    replayGain = replayGain,
    proxyUrl = proxyUrl,
)

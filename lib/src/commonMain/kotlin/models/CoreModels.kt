package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Calendar date with optional month and day precision, used for release dates and playlist timestamps.
 *
 * @property year Full calendar year (e.g., `2026`).
 * @property month Optional month in `1..12`.
 * @property day Optional day of month in `1..31` (requires [month][dev.brahmkshatriya.echo.models.PartialDate.month] to be non-null).
 */
@Serializable
public data class PartialDate(
    public val year: Int,
    public val month: Int? = null,
    public val day: Int? = null,
) {
    init {
        if (month != null) require(month in 1..12) { "month must be in 1..12: $month" }
        if (day != null) {
            require(month != null) { "day requires month to be specified" }
            require(day in 1..31) { "day must be in 1..31: $day" }
        }
    }
}

/**
 * Image reference rendered as artwork, banners, avatars, or category thumbnails in Echo.
 *
 * ### Available image sources
 * - [Url][dev.brahmkshatriya.echo.models.ImageSource.Url] (or [String.toImageSource][dev.brahmkshatriya.echo.models.toImageSource]): remote HTTP/HTTPS image with optional request headers
 * - [Uri][dev.brahmkshatriya.echo.models.ImageSource.Uri]: platform `file://` or Android `content://` URI
 * - [Asset][dev.brahmkshatriya.echo.models.ImageSource.Asset]: image bundled in the extension package's `assets/` directory
 * - [Bytes][dev.brahmkshatriya.echo.models.ImageSource.Bytes]: in-memory PNG/JPEG/WebP bytes
 * - [HexColor][dev.brahmkshatriya.echo.models.ImageSource.HexColor]: solid `#RRGGBB` / `#AARRGGBB` swatch
 *
 * ```kotlin
 * val cover = "https://cdn.example.com/art.jpg".toImageSource()
 * val bundled = ImageSource.Asset("assets/placeholder.png")
 * ```
 *
 * @see toImageSource
 */
@Serializable
public sealed interface ImageSource {
    /**
     * Remote HTTP/HTTPS image URL, optionally carrying custom request [headers][dev.brahmkshatriya.echo.models.ImageSource.Url.headers].
     *
     * @property url Remote image URL.
     * @property headers Optional HTTP headers sent by Echo's image loader when fetching [url][dev.brahmkshatriya.echo.models.ImageSource.Url.url].
     * @property crop Whether the image should be center-cropped rather than letterboxed/fit.
     */
    @Serializable
    public data class Url(
        public val url: String,
        public val headers: Map<String, String> = emptyMap(),
        public val crop: Boolean = false,
    ) : ImageSource

    /**
     * Platform content/file URI understood by the host image loader.
     *
     * @property uri URI string (for example a local `file://` or Android `content://` URI).
     * @property crop Whether the image should be center-cropped rather than fit.
     */
    @Serializable
    public data class Uri(
        public val uri: String,
        public val crop: Boolean = false,
    ) : ImageSource

    /**
     * Image asset bundled inside the extension package archive.
     *
     * @property path Archive-relative asset path (typically placed under the extension project's
     * `assets/` directory, e.g., `"assets/cover.png"`).
     * @property crop Whether the image should be center-cropped rather than fit.
     */
    @Serializable
    public data class Asset(
        public val path: String,
        public val crop: Boolean = false,
    ) : ImageSource

    /**
     * In-memory encoded image bytes (such as PNG, JPEG, or WebP data).
     *
     * @property data Raw encoded image payload.
     * @property mimeType Optional MIME type (e.g., `"image/png"`).
     * @property crop Whether the image should be center-cropped rather than fit.
     */
    @Serializable
    public data class Bytes(
        public val data: ByteArray,
        public val mimeType: String? = null,
        public val crop: Boolean = false,
    ) : ImageSource {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Bytes && data.contentEquals(other.data) && mimeType == other.mimeType && crop == other.crop)

        override fun hashCode(): Int {
            var result = data.contentHashCode()
            result = 31 * result + mimeType.hashCode()
            result = 31 * result + crop.hashCode()
            return result
        }
    }

    /**
     * Solid color swatch rendered when artwork is a flat color block.
     *
     * @property hex Color string in `#RRGGBB` or `#AARRGGBB` format.
     */
    @Serializable
    public data class HexColor(
        public val hex: String,
    ) : ImageSource
}

/**
 * Convenience helper converting an image URL string into an [ImageSource.Url][dev.brahmkshatriya.echo.models.ImageSource.Url].
 *
 * ```kotlin
 * val artwork = "https://cdn.example.com/cover.jpg".toImageSource(
 *     headers = mapOf("Referer" to "https://example.com"),
 *     crop = true,
 * )
 * ```
 *
 * @param headers Optional HTTP headers required to fetch the image.
 * @param crop Whether the host UI should center-crop the artwork.
 * @return An [ImageSource.Url][dev.brahmkshatriya.echo.models.ImageSource.Url] pointing to this string URL.
 */
public fun String.toImageSource(
    headers: Map<String, String> = emptyMap(),
    crop: Boolean = false,
): ImageSource.Url = ImageSource.Url(url = this, headers = headers, crop = crop)

/**
 * Common contract for Echo entities that can advertise [ItemAction][dev.brahmkshatriya.echo.models.ItemAction]s
 * and be targeted by `actions { like / save / follow / hide / share }` and `radio { from }` handlers:
 * - [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] ([Track][dev.brahmkshatriya.echo.models.Track], [Album][dev.brahmkshatriya.echo.models.Album], [Artist][dev.brahmkshatriya.echo.models.Artist], [Playlist][dev.brahmkshatriya.echo.models.Playlist], [Radio][dev.brahmkshatriya.echo.models.Radio])
 * - [StandardFeedItem.Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category]
 * - [FeedRef][dev.brahmkshatriya.echo.models.FeedRef]
 */
@Serializable
public sealed interface Actionable {
    /** Unique identifier within the extension. */
    public val id: String

    /** Optional display title for the entity. */
    public val title: String?

    /** Optional short secondary text displayed beneath [title]. */
    public val subtitle: String?

    /**
     * Explicit UI action affordances enabled for this entity (in addition to global capabilities;
     * defaults to `emptySet()`).
     *
     * @see ItemAction
     */
    public val actions: Set<ItemAction>

    /** Arbitrary opaque key-value metadata preserved across extension handler calls. */
    public val extras: Map<String, String>
}

/**
 * UI action affordances advertised by an [Actionable][dev.brahmkshatriya.echo.models.Actionable] entity
 * ([MediaItem][dev.brahmkshatriya.echo.models.MediaItem], [StandardFeedItem.Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category],
 * or [FeedRef][dev.brahmkshatriya.echo.models.FeedRef]) when the extension also registers the matching
 * capability handler.
 *
 * Adding a flag to [Actionable.actions][dev.brahmkshatriya.echo.models.Actionable.actions] lets Echo
 * show the corresponding button/menu entry on that specific item, category, or feed, provided the
 * extension supports the capability globally (for example `radio { ... }` or `actions { like { ... } }`).
 */
@Serializable
public enum class ItemAction {
    /** Entity (media item, category feed, or dynamic feed) can be played/queued directly. */
    Play,
    /** Entity can seed a generated station via [dev.brahmkshatriya.echo.dsl.EchoScope.radio]. */
    Radio,
    /** Entity can be liked/unliked via [dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.like]. */
    Like,
    /** Entity can be saved/removed from library via [dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.save]. */
    Save,
    /** Entity (artist, creator, category, or feed) can be followed via [dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.follow]. */
    Follow,
    /** Entity can be hidden/unhidden via [dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.hide]. */
    Hide,
    /** Shareable link can be resolved via [dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.share]. */
    Share,
    /** Entity (such as an editable playlist) can be modified in Echo's editor UI. */
    Edit,
}

/**
 * Indicates whether a [Track][dev.brahmkshatriya.echo.models.Track] can currently be streamed and why playback might be restricted.
 *
 * ```kotlin
 * track("tr-1", "Preview Only") {
 *     playability = Playability.Unavailable("Requires premium")
 * }
 * ```
 */
@Serializable
public sealed interface Playability {
    /** Track is available for playback. */
    @Serializable
    public data object Playable : Playability

    /** Track is blocked in the user's current region or IP location. */
    @Serializable
    public data object RegionLocked : Playability

    /** Track has not been released yet (e.g., an upcoming pre-save/premiere). */
    @Serializable
    public data object Unreleased : Playability

    /**
     * Track cannot be played for another provider-specific reason.
     *
     * @property reason Optional user-visible explanation shown in Echo's UI.
     */
    @Serializable
    public data class Unavailable(public val reason: String? = null) : Playability
}

/**
 * Automatic playback behavior applied when entering a [Chapter][dev.brahmkshatriya.echo.models.Chapter] segment.
 */
@Serializable
public enum class SkipBehavior {
    /** Play normally without skipping or prompting. */
    None,
    /** Automatically seek past [Chapter.endMs][dev.brahmkshatriya.echo.models.Chapter.endMs] if known. */
    Skip,
    /** Prompt the user before skipping past [Chapter.endMs][dev.brahmkshatriya.echo.models.Chapter.endMs]. */
    Ask,
}

/**
 * Time-bounded section within a [Track][dev.brahmkshatriya.echo.models.Track] (for podcast chapters, timestamps, or sponsor/intro segments).
 *
 * ```kotlin
 * chapters { track ->
 *     listOf(
 *         Chapter("Intro", 0L, 15_000L, SkipBehavior.Skip),
 *         Chapter("Main Topic", 15_000L, 600_000L),
 *     )
 * }
 * ```
 *
 * @property name Display title of the chapter or segment.
 * @property startMs Segment start timestamp in milliseconds from the start of the track.
 * @property endMs Optional segment end timestamp in milliseconds.
 * @property skip Optional skip hint applied during playback (useful for intros or sponsor segments).
 */
@Serializable
public data class Chapter(
    public val name: String,
    public val startMs: Long,
    public val endMs: Long? = null,
    public val skip: SkipBehavior = SkipBehavior.None,
)

/**
 * Host operating system / platform runtime where the extension is executing.
 */
@Serializable
public enum class PlatformKind {
    Android,
    Linux,
    Windows,
    MacOS,
    IOS,
    Web,
}

/**
 * Execution isolation tier hosting an Echo extension.
 */
@Serializable
public enum class RuntimeTier {
    /** Sandboxed Kotlin/Wasm-WASI module executed by Wasmtime. */
    Wasm,
    /** Trusted native extension compiled alongside Echo with optional Compose/player hooks. */
    Native,
}

/**
 * Host network connectivity state reported to extensions via
 * [dev.brahmkshatriya.echo.dsl.EchoNetwork] (hydrated before `onStart` and updated when host
 * connectivity changes).
 */
@Serializable
public enum class NetworkState {
    /** No active network connection. */
    Offline,
    /** Active metered connection (e.g., cellular data); extensions may choose lower bitrates. */
    Metered,
    /** Active unmetered connection (e.g., Wi-Fi or wired Ethernet). */
    Unmetered,
}

/**
 * Runtime metadata describing the current extension instance, available via
 * [dev.brahmkshatriya.echo.dsl.EchoScope.info].
 *
 * @property id Extension ID matching `echoExtensionRepo { extension("<id>") }` and `@Extension`.
 * @property packageId Parent package identifier (reverse-DNS).
 * @property name User-facing display name declared in Gradle/manifest.
 * @property version Extension semantic version string.
 * @property echoVersion Echo host version string reported to this extension instance.
 * @property platform Host platform running this extension.
 * @property runtime Execution tier (`Wasm` or `Native`).
 */
@Serializable
public data class ExtensionInfo(
    public val id: String,
    public val packageId: String,
    public val name: String,
    public val version: String,
    public val echoVersion: String,
    public val platform: PlatformKind,
    public val runtime: RuntimeTier,
)

/**
 * Discrete capabilities an extension registers on [dev.brahmkshatriya.echo.dsl.EchoScope] (or
 * `NativeEchoScope`).
 *
 * Capabilities are inferred automatically from the handlers configured inside `extension { ... }`
 * (or `nativeExtension { ... }` for Compose/player capabilities) and advertised to both the Echo
 * host UI and authorized sibling extensions via [dev.brahmkshatriya.echo.dsl.EchoExtensions].
 */
@Serializable
public enum class Capability {
    /** Advertised by `home { feed { ... } }`; enables the Home tab and qualifies the extension as a selectable content source. */
    HomeFeed,
    /** Advertised by `library { feed { ... } }`; enables the Library tab and qualifies the extension as a selectable content source. */
    LibraryFeed,
    /** Advertised by `search { feed { ... } }`; enables catalog search and qualifies the extension as a selectable content source. */
    SearchFeed,
    /** Advertised by `search { suggestions { suggest { ... } } }`; enables search-as-you-type suggestions. */
    QuickSearch,
    /** Advertised by `feeds { feed { ... } }`; enables paginated "See more" / dynamic [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] feeds. */
    DynamicFeeds,
    /** Advertised by `tracks { load { ... } }` (or `TrackHandler`); resolves full [Track][dev.brahmkshatriya.echo.models.Track] metadata and qualifies as a content source. */
    TrackLoad,
    /** Advertised by `tracks { stream { ... } }` (or `TrackStreamHandler`); resolves [Streamable][dev.brahmkshatriya.echo.models.Streamable] entries into playable [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] and qualifies as a content source. */
    TrackStream,
    /** Advertised by `tracks { chapters { ... } }` (or `TrackChaptersHandler`); supplies track chapters/markers. */
    TrackChapters,
    /** Advertised by `tracks { feed { ... } }` (or `TrackFeedHandler`); supplies related-content feeds on a track screen. */
    TrackFeed,
    /** Advertised by `albums { load { ... } }` (or `AlbumHandler`); resolves full [Album][dev.brahmkshatriya.echo.models.Album] details. */
    AlbumLoad,
    /** Advertised by `albums { tracks { ... } }` (or `AlbumHandler`); loads paginated album tracks. */
    AlbumTracks,
    /** Advertised by `albums { feed { ... } }` (or `AlbumFeedHandler`); supplies related feeds on an album screen. */
    AlbumFeed,
    /** Advertised by `artists { load { ... } }` (or `ArtistHandler`); resolves full [Artist][dev.brahmkshatriya.echo.models.Artist] profiles. */
    ArtistLoad,
    /** Advertised by `artists { feed { ... } }` (or `ArtistFeedHandler`); supplies sections/discography on an artist screen. */
    ArtistFeed,
    /** Advertised by `playlists { load { ... } }` (or `PlaylistHandler`); resolves full [Playlist][dev.brahmkshatriya.echo.models.Playlist] details. */
    PlaylistLoad,
    /** Advertised by `playlists { tracks { ... } }` (or `PlaylistHandler`); loads paginated playlist tracks. */
    PlaylistTracks,
    /** Advertised by `playlists { feed { ... } }` (or `PlaylistFeedHandler`); supplies related feeds on a playlist screen. */
    PlaylistFeed,
    /** Advertised when `playlists { editing { ... } }` registers at least one of `editablePlaylists`, `create`, `delete`, `editMetadata`, `addTracks`, `removeTracks`, or `moveTrack`. */
    PlaylistEdit,
    /** Advertised by `playlists { editing { editCover { ... } } }`; enables uploading custom playlist artwork. */
    PlaylistEditCover,
    /** Advertised by `playlists { editing { editPrivacy { ... } } }`; enables toggling playlist visibility. */
    PlaylistEditPrivacy,
    /** Advertised by `radio { from { ... }; tracks { ... } }`; enables radio station generation. */
    Radio,
    /** Advertised by `actions { like(...) }`; enables liking/unliking items. */
    Like,
    /** Advertised by `actions { save(...) }`; enables saving/removing items in the user's library. */
    Save,
    /** Advertised by `actions { follow(...) }`; enables following/unfollowing artists or creators. */
    Follow,
    /** Advertised by `actions { hide(...) }`; enables hiding/unhiding unwanted items. */
    Hide,
    /** Advertised by `actions { share { ... } }`; enables canonical share links. */
    Share,
    /** Advertised by `actions { custom(...) }`; adds custom overflow-menu actions. */
    CustomActions,
    /** Advertised when `auth { ... }` registers at least one `webLogin`, `formLogin`, or `oauthLogin` method. */
    Auth,
    /** Advertised by `lyrics { forTrack { ... } }` (or `LyricsForTrackHandler`); matches lyrics for a playing track. */
    LyricsForTrack,
    /** Advertised by `lyrics { search { ... } }` (or `LyricsSearchHandler`); supports free-text lyrics search. */
    LyricsSearch,
    /** Advertised by `tracker { onTrackChanged/onPlayingChanged }` (or `TrackerPlaybackHandler`); receives playback state callbacks. */
    Tracker,
    /** Advertised by `tracker { mark { ... } }` (or `TrackerMarkHandler`); receives scrobble/play-mark callbacks. */
    TrackerMark,
    /** Advertised by `eventStream { ... }`; exposes a pull-based stream of [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent]s. */
    EventStream,
    /** Advertised by `links { resolve { ... } }` (or `LinkHandler`); resolves external HTTP/HTTPS/custom-scheme URLs to a [DeepLinkTarget][dev.brahmkshatriya.echo.models.DeepLinkTarget]. */
    DeepLink,
    /** Native-only: advertises Compose-backed feed rendering (`nativeExtension { ... }`). */
    ComposeFeed,
    /** Native-only: advertises custom Compose screens (`nativeExtension { screen(...) }`). */
    CustomScreens,
    /** Native-only: advertises custom Compose settings UI (`nativeExtension { settingsUi { ... } }`). */
    CustomSettingsUi,
    /** Native-only: advertises custom Compose authentication UI (`nativeExtension { authUi(...) }`). */
    CustomAuthUi,
    /** Native-only: advertises a custom playback engine (`nativeExtension { playerEngine(...) }`). */
    PlayerEngine,
    /** Native-only: advertises a custom Compose player overlay (`nativeExtension { playerOverlay(...) }`). */
    PlayerUiOverlay,
}

/**
 * Summary metadata about another loaded extension visible through
 * [dev.brahmkshatriya.echo.dsl.EchoExtensions].
 *
 * @property id Target extension ID.
 * @property packageId Package identifier containing the target extension.
 * @property name User-facing extension name.
 * @property version Extension version string.
 * @property capabilities Set of [Capability][dev.brahmkshatriya.echo.models.Capability] flags currently exposed by the target extension.
 */
@Serializable
public data class RemoteExtensionInfo(
    public val id: String,
    public val packageId: String,
    public val name: String,
    public val version: String,
    public val capabilities: Set<Capability> = emptySet(),
)

/**
 * Structured error taxonomy transmitted safely across the Wasm CBOR bridge and mapped to host UI
 * flows via [EchoException][dev.brahmkshatriya.echo.models.EchoException].
 *
 * ### Available error variants (throw via [asException][dev.brahmkshatriya.echo.models.asException])
 * - [LoginRequired][dev.brahmkshatriya.echo.models.EchoError.LoginRequired]: session missing/expired; prompts user sign-in
 * - [Unauthorized][dev.brahmkshatriya.echo.models.EchoError.Unauthorized]: denied by remote provider or host permission policy
 * - [NotSupported][dev.brahmkshatriya.echo.models.EchoError.NotSupported]: unsupported operation or parameter
 * - [RegionLocked][dev.brahmkshatriya.echo.models.EchoError.RegionLocked]: geo-blocked content
 * - [RateLimited][dev.brahmkshatriya.echo.models.EchoError.RateLimited]: throttled upstream (optional `retryAfterMs`)
 * - [Network][dev.brahmkshatriya.echo.models.EchoError.Network]: HTTP/transport error (optional `statusCode` & `message`)
 * - [Custom][dev.brahmkshatriya.echo.models.EchoError.Custom]: provider-specific error (`code` & optional `message`)
 *
 * ```kotlin
 * if (response.status.value == 401) {
 *     throw EchoError.LoginRequired.asException("Session expired")
 * }
 * ```
 */
@Serializable
public sealed class EchoError {
    /** The requested action requires an authenticated account; prompts the user to log in. */
    @Serializable
    public data object LoginRequired : EchoError()

    /** Access was denied either by the remote provider or by Echo's host permission enforcer. */
    @Serializable
    public data object Unauthorized : EchoError()

    /** The extension does not support this operation or parameter combination. */
    @Serializable
    public data object NotSupported : EchoError()

    /** Content is unavailable in the user's region. */
    @Serializable
    public data object RegionLocked : EchoError()

    /**
     * Upstream service rejected the request due to rate limiting.
     *
     * @property retryAfterMs Optional cooldown hint in milliseconds (for example parsed from an HTTP `Retry-After` header).
     */
    @Serializable
    public data class RateLimited(public val retryAfterMs: Long? = null) : EchoError()

    /**
     * Transport or HTTP failure communicating with an upstream server.
     *
     * @property statusCode Optional HTTP status code (for example `404` or `503`).
     * @property message Optional diagnostic description.
     */
    @Serializable
    public data class Network(
        public val statusCode: Int? = null,
        public val message: String? = null,
    ) : EchoError()

    /**
     * Provider-specific error code when none of the standard [EchoError][dev.brahmkshatriya.echo.models.EchoError] variants apply.
     *
     * @property code Stable machine-readable error code.
     * @property message Optional human-readable error message.
     */
    @Serializable
    public data class Custom(
        public val code: String,
        public val message: String? = null,
    ) : EchoError()
}

/**
 * Exception carrying an [EchoError][dev.brahmkshatriya.echo.models.EchoError] across native or Wasm extension boundaries.
 *
 * Construct instances with [EchoError.asException][dev.brahmkshatriya.echo.models.asException].
 *
 * @property error Structured [EchoError][dev.brahmkshatriya.echo.models.EchoError] payload preserved across the host/guest wire boundary.
 */
public class EchoException(
    public val error: EchoError,
    message: String = error.defaultMessage(),
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Returns a concise human-readable default message describing this [EchoError][dev.brahmkshatriya.echo.models.EchoError].
 */
public fun EchoError.defaultMessage(): String = when (this) {
    EchoError.LoginRequired -> "Login required"
    EchoError.Unauthorized -> "Unauthorized"
    EchoError.NotSupported -> "Not supported"
    EchoError.RegionLocked -> "Region locked"
    is EchoError.RateLimited -> retryAfterMs?.let { "Rate limited; retry after ${it}ms" } ?: "Rate limited"
    is EchoError.Network -> message ?: statusCode?.let { "HTTP network error $it" } ?: "Network error"
    is EchoError.Custom -> message ?: "Error ($code)"
}

/**
 * Wraps this [EchoError][dev.brahmkshatriya.echo.models.EchoError] in an [EchoException][dev.brahmkshatriya.echo.models.EchoException] ready to be thrown from any extension handler.
 *
 * ```kotlin
 * when (val code = resp.status.value) {
 *     401 -> throw EchoError.LoginRequired.asException("Session expired")
 *     429 -> throw EchoError.RateLimited(retryAfterMs = 5_000L).asException()
 *     !in 200..299 -> throw EchoError.Network(code).asException()
 * }
 * ```
 *
 * @param message Optional custom diagnostic message (defaults to [defaultMessage][dev.brahmkshatriya.echo.models.defaultMessage]).
 * @param cause Optional underlying exception (preserved locally; stripped if serialized across Wasm).
 * @return An [EchoException][dev.brahmkshatriya.echo.models.EchoException] wrapping `this`.
 */
public fun EchoError.asException(message: String = defaultMessage(), cause: Throwable? = null): EchoException =
    EchoException(this, message, cause)

/**
 * Target destination returned by an extension's `links { resolve { url -> ... } }` handler
 * ([Capability.DeepLink][dev.brahmkshatriya.echo.models.Capability.DeepLink]).
 */
@Serializable
public sealed interface DeepLinkTarget {
    /** Opens/plays a resolved [Track][dev.brahmkshatriya.echo.models.Track], [Album][dev.brahmkshatriya.echo.models.Album], [Artist][dev.brahmkshatriya.echo.models.Artist], [Playlist][dev.brahmkshatriya.echo.models.Playlist], or [Radio][dev.brahmkshatriya.echo.models.Radio]. */
    @Serializable
    public data class Media(
        public val item: MediaItem,
    ) : DeepLinkTarget

    /** Opens a dynamic feed described by [FeedRef][dev.brahmkshatriya.echo.models.FeedRef]. */
    @Serializable
    public data class Feed(
        public val ref: FeedRef,
    ) : DeepLinkTarget

    /** Opens an extension search pre-filled with [query]. */
    @Serializable
    public data class Search(
        public val query: String,
    ) : DeepLinkTarget
}

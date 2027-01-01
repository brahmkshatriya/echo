package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEventReader
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import io.ktor.client.HttpClient

/**
 * Exception thrown when an Echo extension DSL block is missing required declarations or contains
 * invalid configuration (such as missing `feed`, `page`, `load`, `tracks`, or `onComplete`).
 *
 * Collects all configuration errors found during extension instantiation into [errors] so authors
 * see every missing declaration at once. May also be thrown at runtime if a parameterized
 * `feed { arg -> ... }` block fails to call [FeedScope.page] for a specific argument.
 *
 * @property extensionId Identifier of the extension that failed DSL validation.
 * @property errors All DSL validation errors detected.
 */
public class EchoDslException(
    public val extensionId: String,
    public val errors: List<String>,
) : IllegalArgumentException(formatDslErrors(extensionId, errors))

internal fun formatDslErrors(extensionId: String, errors: List<String>): String = buildString {
    append("Invalid Echo DSL configuration in extension '")
    append(extensionId)
    append("':")
    for (error in errors) {
        append("\n  - ")
        append(error)
    }
}

/**
 * Host services exposed on [EchoScope] and every nested capability DSL scope (`home`, `tracks`,
 * `auth`, `actions`, `ui`, `player`, `cli`, `settings`, etc.).
 *
 * Inherited by all extension DSL scopes so host services (`http`, `storage`, `packageStorage`,
 * `accounts`, `messages`, `webView`, `extensions`, `network`, `log`, `events`, `driver`, `files`,
 * `imageProcessor`, `info`, and `renderCustomFeedItem`) can be called directly inside nested handlers while [EchoDsl]
 * prevents calling outer registration blocks by mistake.
 *
 * @see EchoScope
 * @see EchoStorage
 * @see EchoAccounts
 * @see EchoMessages
 * @see EchoWebView
 * @see EchoExtensions
 * @see EchoEventEmitter
 * @see EchoNativeDriver
 * @see EchoFiles
 * @see EchoImageProcessor
 */
public interface EchoServices {
    /** Runtime metadata (extension ID, package ID, version, platform, and runtime tier). */
    public val info: ExtensionInfo

    /**
     * Host-managed Ktor [HttpClient] restricted by Gradle `permissions { http(...) }`.
     *
     * Uses `expectSuccess = false` (non-2xx responses do not throw; check `response.status.value`)
     * with host-side redirect enforcement (`Authorization`/`Cookie` stripped across origins).
     *
     * - **Disabling redirects & cookies:** Derive a client with `http.config { followRedirects = false }`
     *   (or `HttpClient { followRedirects = false }`) to receive raw 3xx responses and inspect
     *   `Location` or intermediate `Set-Cookie` headers. When `followRedirects = true` (default),
     *   the host follows up to 10 redirects without a cookie jar (`response.request.url` remains the
     *   initial URL and intermediate 3xx `Set-Cookie` headers are not forwarded to guest `HttpCookies`).
     * - **Per-request timeouts:** Install Ktor `HttpTimeout` (`connectTimeoutMillis` and
     *   `socketTimeoutMillis` clamped `100 ms..120 s`; `requestTimeoutMillis` clamped `100 ms..120 s`
     *   or `HttpTimeoutConfig.INFINITE_TIMEOUT_MS` for streaming). The Wasm CPU deadline pauses while
     *   waiting on host HTTP I/O (including streaming chunks), WebSockets, and TCP/UDP sockets.
     * - **Large transfers & streaming:** Responses up to 1 MiB transfer inline; larger responses,
     *   SSE (`text/event-stream`), NDJSON, and multi-chunk streams stream transparently (up to 16
     *   concurrent open streams, 60 s idle timeout per stream). Request bodies over 1 MiB stream in
     *   512 KiB chunks up to 128 MiB (up to 16 concurrent uploads, staged host-side before send).
     *   Headers starting with `X-Ktor-Wasi-` are reserved and stripped; HTTP permission failures in
     *   `.ewasm` surface as `IllegalStateException("Host HTTP request failed")`.
     * - **WebSockets & raw sockets:** Derive unproxied WebSocket clients via
     *   `http.config { install(WebSockets) }` and close them in [EchoScope.onStop]
     *   (`permissions { webSocket(...) }`; `WebSockets` is already provided by the Echo host
     *   runtime, no extra dependency needed). Raw sockets via Ktor `aSocket` require
     *   `permissions { tcp(...); udp(...) }` (max 64 open sockets per VM; unsupported on Web/WasmJS).
     * - **Platform engines:** Uses OkHttp (Android/JVM), Curl (Linux), WinHTTP (Windows), Darwin
     *   (macOS/iOS), and browser `fetch` (Web, subject to CORS and browser-forbidden headers such as
     *   `User-Agent`, `Cookie`, `Referer`, and hidden `Set-Cookie`).
     *
     * ### Using a custom proxy
     * To route HTTP or WebSocket requests through an extension-configured proxy (for example from
     * a user setting), create a dedicated Ktor `HttpClient` with `engine { proxy = ... }` instead
     * of `http.config { ... }` (which shares the default unproxied engine), and close it in
     * [EchoScope.onStop]:
     *
     * ```kotlin
     * val proxyClient = HttpClient {
     *     expectSuccess = false
     *     install(WebSockets) // optional, for proxied WebSockets
     *     engine {
     *         proxy = ProxyBuilder.http(Url("http://user:pass@127.0.0.1:8080"))
     *         // or: proxy = ProxyBuilder.socks("127.0.0.1", 1080)
     *     }
     * }
     * onStop { proxyClient.close() }
     * ```
     *
     * - **Permissions:** No extra manifest permission is needed for the proxy endpoint itself;
     *   target hosts (including HTTP redirect hops and WebSockets) are still checked against
     *   `permissions { http(...) }` / `permissions { webSocket(...) }`.
     * - **Platform support:** Linux (Curl) and Apple (Darwin) support `http://`, `https://`, and
     *   `socks5://` (with or without auth); Android/JVM (OkHttp) supports `http://` (with or
     *   without auth) and unauthenticated `socks5://`; Windows (WinHTTP) supports unauthenticated
     *   `http://`/`https://` only (no `socks5://` or proxy auth); browser WasmJS throws
     *   `EchoError.NotSupported`.
     * - **Media playback:** To also route audio/video playback through a proxy, pass `proxyUrl` on
     *   [StreamMedia.Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] or
     *   [String.toStreamMedia][dev.brahmkshatriya.echo.models.toStreamMedia].
     */
    public val http: HttpClient

    /** Extension-isolated persistent/cache/temporary storage and SQLite databases (always available). */
    public val storage: EchoStorage

    /** Account manager and OS-encrypted per-account secret store. */
    public val accounts: EchoAccounts

    /** Snackbar/banner notification surface in the host UI. */
    public val messages: EchoMessages

    /** Interactive/hidden WebView runner (requires `permissions { webView(...) }`). */
    public val webView: EchoWebView

    /** Cross-extension discovery and invocation bridge (requires `permissions { extensions(...) }`). */
    public val extensions: EchoExtensions

    /** Observable host connectivity snapshot ([NetworkState][dev.brahmkshatriya.echo.models.NetworkState]). */
    public val network: EchoNetwork

    /** Structured host logger tagged with [ExtensionInfo.id]. */
    public val log: EchoLogger

    /**
     * Real-time push channel for emitting [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent]s
     * during any handler call (see [EchoEventEmitter] for examples).
     *
     * For unsolicited background streams outside handler calls, register [EchoScope.backgroundEvents].
     *
     * @see EchoEventEmitter
     * @see EchoScope.backgroundEvents
     */
    public val events: EchoEventEmitter

    /** Shared storage namespace accessible to all extensions bundled in the same package. */
    public val packageStorage: EchoStorage

    /**
     * Bridge to this package's bundled platform native driver (`permissions { nativeDriver() }`).
     * Check [EchoNativeDriver.isAvailable] before calling [EchoNativeDriver.call].
     */
    public val driver: EchoNativeDriver

    /**
     * Permission-gated host local file and folder service (`permissions { files() }`).
     * Check [EchoFiles.capabilities] before invoking platform-specific operations.
     */
    public val files: EchoFiles

    /**
     * Host-backed image resizing and re-encoding service (always available, no extra permission required).
     */
    public val imageProcessor: EchoImageProcessor
        get() = UnsupportedEchoImageProcessor

    /**
     * Renders a named UI block registered via `ui { block(blockId) { ... } }` into a
     * [FeedItem.Custom] for any feed page loader (`home`, `library`, `search`, `feeds`, or media feeds).
     *
     * Returns `null` if [blockId] is unregistered or renders no nodes.
     *
     * @see EchoUiScope.block
     * @see echoUi
     */
    public suspend fun renderCustomFeedItem(
        blockId: String,
        itemId: String = blockId,
        payload: String? = null,
    ): FeedItem.Custom? = null
}

/**
 * Root configuration DSL receiver passed to [extension].
 *
 * ### Available inside `extension { ... }`
 * - **Services:** [settings], [http][EchoServices.http], [storage][EchoServices.storage], [packageStorage][EchoServices.packageStorage], [accounts][EchoServices.accounts], [messages][EchoServices.messages],
 *   [webView][EchoServices.webView], [extensions][EchoServices.extensions], [network][EchoServices.network], [log][EchoServices.log], [events][EchoServices.events], [driver][EchoServices.driver], [files][EchoServices.files], [info][EchoServices.info], [renderCustomFeedItem][EchoServices.renderCustomFeedItem]
 * - **Lifecycle:** [onStart], [onSelected], [onStop]
 * - **Feeds & Search:** [home], [library], [search], [feeds]
 * - **Media:** [tracks], [albums], [artists], [playlists], [radio]
 * - **Features:** [auth], [actions], [lyrics], [tracker], [links], [images], [backgroundEvents]
 * - **UI, Player & CLI:** [ui], [player], [cli]
 *
 * ### Repeated-registration rules
 * - **Accumulate (run in order):** [onStart], [onStop], [onSelected], `auth { onAccountChanged }`,
 *   `settings.onChange`, `SettingProperty.onChange`.
 * - **Merge:** [actions], [auth], [lyrics], [tracker], [links], [images], [ui], [cli],
 *   `playlists { editing }` (duplicate IDs overwrite; validation runs after all blocks apply).
 * - **Overwrite entire feature:** [home], [library], [feeds], [tracks], [albums], [artists],
 *   [playlists], [radio], [backgroundEvents], [player] ([search] replaces its feed while keeping prior `suggestions`).
 *
 * ### Runtime limits & lifecycle
 * - **Memory & CPU:** 128 MiB linear memory and 128 MiB WasmGC heap per worker VM (semi-space GC,
 *   so effective live object headroom before collection is ~64 MiB), 45 s per-invocation CPU timeout
 *   (automatically paused while awaiting host HTTP including streaming chunks, WebSocket, TCP/UDP,
 *   WebView, native driver, `EchoFiles`, or interactive UI; `backgroundEvents` skips the wall-clock
 *   timeout while keeping per-step CPU limits), and 3.5 s [onStop] shutdown budget.
 * - **Bridge & I/O limits:** 16 MiB CBOR frame cap for non-streaming RPC payloads (`storage`, `db`,
 *   `FeedPage`, `driver.call`, `loadImage`); HTTP responses and uploads over 1 MiB stream
 *   automatically (up to 128 MiB upload); up to 256 concurrent `SeekableByteStream` handles per
 *   worker, 64 open sockets, and 56 concurrent async host-call slots per VM (excess calls queue;
 *   on browser WasmJS each worker serializes RPCs one at a time).
 * - **Idle hibernation:** Echo hibernates idle `.ewasm` workers after 45 s when the app is in the
 *   foreground (the currently selected content extension stays awake in foreground), 8 s for
 *   player-only extensions, and 5 s when the app is backgrounded, unless pinned by active playback,
 *   WebView, active progress, or [backgroundEvents]. Bundled native drivers hibernate 5 s
 *   (foreground) / 2 s (background) after their Wasm worker sleeps. Persist state in
 *   [storage][EchoServices.storage] or [settings] rather than RAM. Extensions with
 *   `settings.onChange` listeners wake on setting edits, and [onSelected] replays when a selected
 *   extension wakes from hibernation.
 * - **Parallelism:** Set [workers] to `2..4` to run independent read handlers across multiple
 *   isolated VMs in parallel.
 *
 * See [extension] for a minimal end-to-end example.
 *
 * @see extension
 * @see dev.brahmkshatriya.echo.Extension
 * @see EchoServices
 */
@EchoDsl
public interface EchoScope : EchoServices {
    /** Declarative settings builder rendered natively on all platforms. */
    public val settings: SettingsScope

    /**
     * Number of parallel Wasm worker VMs Echo may spin up for this extension (`1..4`, default `1`).
     *
     * By default a Wasm extension runs cooperatively inside a single Wasm instance (I/O suspends in
     * parallel on the host, while CPU work shares one guest VM). Setting `workers = 2..4` lets the
     * host run independent read, feed, search, metadata, stream, and custom-image calls across
     * multiple isolated Wasm VMs in true multi-core parallel.
     *
     * Only opt in when handlers persist shared state through [storage][EchoServices.storage],
     * [accounts][EchoServices.accounts], or [settings] rather than mutable in-memory singletons;
     * [onStart] and [onStop] run on each worker VM as it lazily spawns/stops, while singleton or
     * mutating hooks ([onSelected], `player`, `backgroundEvents`, `cli`, `auth`, `ui`, `tracker`,
     * playlist/action mutations, `invokeSettingAction`, `deleteQuickSearch`) stay pinned to worker
     * 0 and setting/account/network updates broadcast to every active worker.
     */
    public var workers: Int

    /**
     * Runs whenever the extension starts up after settings are hydrated, including after waking
     * from idle hibernation (and lazily on each secondary worker VM when `workers > 1`). Cold app
     * launches with cached handshake metadata defer `onStart` until the extension's first RPC
     * unless `backgroundEvents` is registered. Keep this handler fast and idempotent (avoid
     * re-running one-time migrations without checking persisted state in [storage][EchoServices.storage]).
     *
     * For active-account credentials, prefer `auth { onAccountChanged { account, secrets -> ... } }` or [accounts][EchoServices.accounts].
     *
     * ```kotlin
     * onStart {
     *     log.info("Started ${info.name} v${info.version}")
     * }
     * ```
     *
     * @see onSelected
     * @see onStop
     */
    public fun onStart(block: suspend () -> Unit)

    /**
     * Runs before the extension is unloaded/disposed (close derived clients or handles here).
     *
     * @see onStart
     * @see onSelected
     */
    public fun onStop(block: suspend () -> Unit)

    /**
     * Runs whenever the user selects (or re-selects) this extension as the active content source,
     * whenever the app returns from background to foreground while selected, and on hibernation
     * wake while selected (requires at least one of [Capability.HomeFeed], [Capability.LibraryFeed],
     * [Capability.SearchFeed], [Capability.TrackLoad], or [Capability.TrackStream]).
     *
     * @see onStart
     * @see onStop
     */
    public fun onSelected(block: suspend () -> Unit)

    /**
     * Configures the Home feed ([Capability.HomeFeed]).
     *
     * - **Required inside:** [FeedFeatureScope.feed] (`page` required, `tabs` optional)
     * - **Other feed/page surfaces:** [library], [search], [feeds], plus detail feeds on [tracks], [albums], [artists], and [playlists]
     *
     * See [FeedFeatureScope] and [FeedScope] for examples.
     *
     * @see FeedFeatureScope
     * @see FeedScope
     * @see library
     * @see search
     * @see feeds
     * @see dev.brahmkshatriya.echo.models.FeedItem
     * @see dev.brahmkshatriya.echo.models.FeedPage
     * @see dev.brahmkshatriya.echo.models.FeedButtons
     */
    public fun home(block: FeedFeatureScope.() -> Unit)

    /**
     * Configures the Library feed ([Capability.LibraryFeed]).
     *
     * - **Required inside:** [FeedFeatureScope.feed] (`page` required, `tabs` optional)
     * - **Other feed/page surfaces:** [home], [search], [feeds], plus detail feeds on [tracks], [albums], [artists], and [playlists]
     *
     * See [FeedFeatureScope] and [FeedScope] for examples.
     *
     * @see FeedFeatureScope
     * @see FeedScope
     * @see home
     * @see search
     * @see feeds
     * @see dev.brahmkshatriya.echo.models.FeedItem
     * @see dev.brahmkshatriya.echo.models.FeedButtons
     */
    public fun library(block: FeedFeatureScope.() -> Unit)

    /**
     * Configures catalog search ([Capability.SearchFeed]) and optional autocomplete
     * ([Capability.QuickSearch]).
     *
     * - **Required inside:** [SearchFeatureScope.feed]
     * - **Optional inside:** [SearchFeatureScope.suggestions]
     * - **Other feed/page surfaces:** [home], [library], [feeds]
     *
     * See [SearchFeatureScope] and [SearchSuggestionsScope] for examples.
     *
     * @see SearchFeatureScope
     * @see SearchSuggestionsScope
     * @see dev.brahmkshatriya.echo.models.QuickSearchItem
     * @see home
     * @see library
     * @see feeds
     */
    public fun search(block: SearchFeatureScope.() -> Unit)

    /**
     * Resolves dynamic child feeds, "More" shelves, categories, and custom search/sort/filter/play
     * queries identified by [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] ([Capability.DynamicFeeds]).
     *
     * - **Required inside:** [DynamicFeedsScope.feed]
     * - **Other feed/page surfaces:** [home], [library], [search]
     *
     * See [DynamicFeedsScope] for an example.
     *
     * @see DynamicFeedsScope
     * @see dev.brahmkshatriya.echo.models.FeedRef
     * @see dev.brahmkshatriya.echo.models.FeedQuery
     * @see dev.brahmkshatriya.echo.models.FeedButtons
     * @see home
     * @see library
     * @see search
     */
    public fun feeds(block: DynamicFeedsScope.() -> Unit)

    /**
     * Configures track metadata loading, streaming, chapters, and related track feeds.
     *
     * - **Required inside:** [TrackFeatureScope.load] ([Capability.TrackLoad])
     * - **Optional inside:** [TrackFeatureScope.stream] ([Capability.TrackStream]),
     *   [TrackFeatureScope.chapters] ([Capability.TrackChapters]),
     *   [TrackFeatureScope.feed] ([Capability.TrackFeed])
     *
     * See [TrackFeatureScope] for an example.
     *
     * @see TrackFeatureScope
     * @see dev.brahmkshatriya.echo.models.Track
     * @see dev.brahmkshatriya.echo.models.Streamable
     * @see dev.brahmkshatriya.echo.models.StreamMedia
     * @see albums
     * @see artists
     * @see playlists
     * @see radio
     */
    public fun tracks(block: TrackFeatureScope.() -> Unit)

    /**
     * Configures album detail loading, paginated track lists, and optional related feeds.
     *
     * - **Required inside:** [AlbumFeatureScope.load] ([Capability.AlbumLoad]),
     *   [AlbumFeatureScope.tracks] ([Capability.AlbumTracks])
     * - **Optional inside:** [AlbumFeatureScope.feed] ([Capability.AlbumFeed])
     *
     * See [AlbumFeatureScope] for an example.
     *
     * @see AlbumFeatureScope
     * @see dev.brahmkshatriya.echo.models.Album
     * @see tracks
     * @see artists
     * @see playlists
     * @see radio
     */
    public fun albums(block: AlbumFeatureScope.() -> Unit)

    /**
     * Configures artist profiles and artist discography/feed shelves.
     *
     * - **Required inside:** [ArtistFeatureScope.load] ([Capability.ArtistLoad]),
     *   [ArtistFeatureScope.feed] ([Capability.ArtistFeed])
     *
     * See [ArtistFeatureScope] for an example.
     *
     * @see ArtistFeatureScope
     * @see dev.brahmkshatriya.echo.models.Artist
     * @see tracks
     * @see albums
     * @see playlists
     * @see radio
     */
    public fun artists(block: ArtistFeatureScope.() -> Unit)

    /**
     * Configures playlist loading, track lists, optional related feeds, and playlist editing.
     *
     * - **Required inside:** [PlaylistFeatureScope.load] ([Capability.PlaylistLoad]),
     *   [PlaylistFeatureScope.tracks] ([Capability.PlaylistTracks])
     * - **Optional inside:** [PlaylistFeatureScope.feed] ([Capability.PlaylistFeed]),
     *   [PlaylistFeatureScope.editing] ([PlaylistEditScope])
     *
     * See [PlaylistFeatureScope] and [PlaylistEditScope] for examples.
     *
     * @see PlaylistFeatureScope
     * @see PlaylistEditScope
     * @see dev.brahmkshatriya.echo.models.Playlist
     * @see tracks
     * @see albums
     * @see artists
     * @see radio
     */
    public fun playlists(block: PlaylistFeatureScope.() -> Unit)

    /**
     * Configures dynamic radio generation and radio track pagination ([Capability.Radio]).
     *
     * - **Required inside:** [RadioFeatureScope.from], [RadioFeatureScope.tracks]
     *
     * See [RadioFeatureScope] for an example.
     *
     * @see RadioFeatureScope
     * @see dev.brahmkshatriya.echo.models.Radio
     * @see dev.brahmkshatriya.echo.models.Actionable
     * @see tracks
     * @see albums
     * @see artists
     * @see playlists
     */
    public fun radio(block: RadioFeatureScope.() -> Unit)

    /**
     * Configures user library, social, share, and custom overflow-menu actions.
     *
     * - **Optional inside:** [ActionsFeatureScope.like], [ActionsFeatureScope.save],
     *   [ActionsFeatureScope.follow], [ActionsFeatureScope.hide], [ActionsFeatureScope.share],
     *   [ActionsFeatureScope.custom]
     *
     * See [ActionsFeatureScope] and [FollowActionScope] for examples.
     *
     * @see ActionsFeatureScope
     * @see ToggleActionScope
     * @see FollowActionScope
     * @see dev.brahmkshatriya.echo.models.ItemAction
     * @see dev.brahmkshatriya.echo.models.ActionTarget
     */
    public fun actions(block: ActionsFeatureScope.() -> Unit)

    /**
     * Configures user sign-in methods ([Capability.Auth]) and active-account lifecycle hooks.
     *
     * - **Sign-in methods:** [AuthFeatureScope.webLogin], [AuthFeatureScope.formLogin],
     *   [AuthFeatureScope.customLogin]
     * - **Lifecycle:** [AuthFeatureScope.onAccountChanged]
     *
     * See [AuthFeatureScope], [WebLoginScope], [FormLoginScope], and [CustomLoginScope] for examples.
     *
     * @see AuthFeatureScope
     * @see WebLoginScope
     * @see FormLoginScope
     * @see CustomLoginScope
     * @see EchoAccounts
     */
    public fun auth(block: AuthFeatureScope.() -> Unit)

    /**
     * Configures track-matched lyrics, manual lyrics search, and optional content loading.
     *
     * - **Lookup (at least one required):** [LyricsFeatureScope.forTrack] ([Capability.LyricsForTrack]),
     *   [LyricsFeatureScope.search] ([Capability.LyricsSearch])
     * - **Optional:** [LyricsFeatureScope.load]
     *
     * See [LyricsFeatureScope] and [Lyrics][dev.brahmkshatriya.echo.models.Lyrics] for examples.
     *
     * @see LyricsFeatureScope
     * @see dev.brahmkshatriya.echo.models.Lyrics
     */
    public fun lyrics(block: LyricsFeatureScope.() -> Unit)

    /**
     * Configures playback state tracking ([Capability.Tracker]) and listen scrobbling
     * ([Capability.TrackerMark]).
     *
     * - **Handlers (at least one required):** [TrackerFeatureScope.onTrackChanged],
     *   [TrackerFeatureScope.onPlayingChanged], [TrackerFeatureScope.onSeek],
     *   [TrackerFeatureScope.onProgress], [TrackerFeatureScope.mark]
     * - **Optional:** [TrackerFeatureScope.scope]
     *
     * See [TrackerFeatureScope] for an example.
     *
     * @see TrackerFeatureScope
     * @see TrackerMarkScope
     * @see dev.brahmkshatriya.echo.models.TrackerScope
     * @see dev.brahmkshatriya.echo.models.TrackPlaybackDetails
     */
    public fun tracker(block: TrackerFeatureScope.() -> Unit)

    /**
     * Configures custom song-player backgrounds ([Capability.Background]) supporting looping
     * muted videos, images, and SkSL/AGSL runtime shaders.
     *
     * - **Required inside:** [BackgroundFeatureScope.forTrack]
     * - **Optional inside:** [BackgroundFeatureScope.scope] ([BackgroundScope.OwnExtension][dev.brahmkshatriya.echo.models.BackgroundScope.OwnExtension]
     *   by default, or [BackgroundScope.AllExtensions][dev.brahmkshatriya.echo.models.BackgroundScope.AllExtensions]),
     *   [BackgroundFeatureScope.load]
     *
     * See [BackgroundFeatureScope] and [PlayerBackground][dev.brahmkshatriya.echo.models.PlayerBackground] for examples.
     *
     * @see BackgroundFeatureScope
     * @see dev.brahmkshatriya.echo.models.BackgroundScope
     * @see dev.brahmkshatriya.echo.models.PlayerBackground
     * @see dev.brahmkshatriya.echo.models.BackgroundMedia
     */
    public fun background(block: BackgroundFeatureScope.() -> Unit)

    /**
     * Registers a persistent pull-driven [ExtensionEventReader] factory ([Capability.BackgroundEvents])
     * consumed by Echo as a live `Flow<ExtensionEvent>`.
     *
     * Disables idle hibernation once started; use [events][EchoServices.events] instead for events triggered inside
     * normal handler calls. See [ExtensionEventReader] for an example.
     *
     * @param open Suspending factory opening an [ExtensionEventReader] whenever the host subscribes.
     * @see ExtensionEventReader
     * @see EchoServices.events
     * @see dev.brahmkshatriya.echo.models.ExtensionEvent
     */
    public fun backgroundEvents(open: suspend () -> ExtensionEventReader)

    /**
     * Configures external URL / custom-scheme deep-link resolution ([Capability.DeepLink]).
     *
     * Pair with `links { https(...); custom(...) }` in `build.gradle.kts`. See [LinksFeatureScope]
     * for an example.
     *
     * @see LinksFeatureScope
     * @see dev.brahmkshatriya.echo.models.DeepLinkTarget
     */
    public fun links(block: LinksFeatureScope.() -> Unit)

    /**
     * Configures lazy custom image resolution ([Capability.CustomImage]) for
     * [ImageSource.Custom][dev.brahmkshatriya.echo.models.ImageSource.Custom] references.
     *
     * See [ImagesFeatureScope] for an example.
     *
     * @see ImagesFeatureScope
     * @see dev.brahmkshatriya.echo.models.ImageSource.Custom
     */
    public fun images(block: ImagesFeatureScope.() -> Unit)

    /**
     * Registers reusable Material3 declarative UI feed blocks and standalone screens.
     *
     * For inline settings UI use [SettingsScope.custom]; for custom login UI use
     * [AuthFeatureScope.customLogin]. See [EchoUiScope] for an example.
     *
     * @see EchoUiScope
     * @see echoUi
     * @see EchoServices.renderCustomFeedItem
     * @see SettingsScope.custom
     * @see AuthFeatureScope.customLogin
     */
    public fun ui(block: EchoUiScope.() -> Unit)

    /**
     * Registers a cross-platform playback engine ([Capability.PlayerEngine]), optionally backed by
     * a bundled platform native driver via [driver][EchoServices.driver].
     *
     * See [EchoPlayerEngineScope] for an example.
     *
     * @see EchoPlayerEngineScope
     * @see EchoServices.driver
     * @see dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
     */
    public fun player(id: String, name: String, block: EchoPlayerEngineScope.() -> Unit)

    /**
     * Registers interactive CLI subcommands ([Capability.Cli]) invoked via
     * `echoapp --cli ext <extension-id> <command>`.
     *
     * See [CliFeatureScope] for an example.
     *
     * @see CliFeatureScope
     * @see CliCommandBuilderScope
     * @see CliExecutionScope
     */
    public fun cli(block: CliFeatureScope.() -> Unit)
}

/**
 * Reusable blueprint describing an Echo extension built with [extension].
 *
 * Host runtimes and Wasm entrypoints call [instantiate] with [EchoHostServices] to create a live
 * [EchoRuntimeInstance]. In tests, use `myExtension.test(start = true) { ... }` from
 * `dev.brahmkshatriya.echo:test`.
 *
 * @see extension
 * @see dev.brahmkshatriya.echo.Extension
 */
public class ExtensionDefinition internal constructor(
    internal val configure: EchoScope.() -> Unit,
) {
    /**
     * Binds this extension definition to [services], evaluates settings/capabilities, and returns
     * an isolated [EchoRuntimeInstance].
     */
    public fun instantiate(services: EchoHostServices): EchoRuntimeInstance =
        EchoRuntimeInstance.create(
            services = services,
            configure = configure,
        )
}

/**
 * Entry-point builder creating an [ExtensionDefinition] for a cross-platform Echo extension.
 *
 * Annotate a top-level `val`/`var` or zero-arg `fun` with [Extension][dev.brahmkshatriya.echo.Extension]
 * so `dev.brahmkshatriya.echo.wasm` bundles it into the `.ewasm` package.
 *
 * ```kotlin
 * @Extension("demo")
 * val demoExtension = extension {
 *     val limit by settings.slider("limit", "Page Size", 10..50)
 *     onStart { log.info("Started ${info.name} v${info.version} (limit=${limit.value})") }
 *
 *     home {
 *         feed {
 *             tabs("discover" to "Discover", "charts" to "Charts")
 *             page { tab, _ ->
 *                 val song = track("t-1", "Hello Echo") { artist("a-1", "Nova") }
 *                 val shelf = listOf(song).toSection(
 *                     id = tab?.id ?: "discover",
 *                     title = tab?.title ?: "Discover",
 *                 )
 *                 listOf(shelf).toFeedPage()
 *             }
 *         }
 *     }
 *     tracks {
 *         load { partial ->
 *             partial.copy(streamables = listOf(Streamable("mp3", quality = 320, label = "MP3")))
 *         }
 *         stream { track, s ->
 *             "https://cdn.example.com/${track.id}/${s.id}.mp3".toStreamMedia()
 *         }
 *     }
 * }
 * ```
 *
 * @param block Configuration lambda executed on [EchoScope] whenever the extension is instantiated.
 * @return A reusable [ExtensionDefinition].
 * @see EchoScope
 * @see dev.brahmkshatriya.echo.Extension
 */
public fun extension(block: EchoScope.() -> Unit): ExtensionDefinition =
    ExtensionDefinition(block)

/**
 * Registry of all [ExtensionDefinition]s compiled into a Wasm extension module.
 *
 * Echo's Gradle plugin generates a `GeneratedEchoBundle` implementation from every `@Extension`
 * declaration at build time; tests or custom harnesses may also construct an [EchoBundle] directly.
 */
public interface EchoBundle {
    /** Returns the set of declared extension IDs contained in this bundle. */
    public fun registeredIds(): Set<String>

    /** Returns the [ExtensionDefinition] for extension [id], or `null` if unknown. */
    public fun create(id: String): ExtensionDefinition? = null
}

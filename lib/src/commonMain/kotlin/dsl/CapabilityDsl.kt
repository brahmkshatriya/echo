package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEventReader
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.StandardFeedItem
import io.ktor.client.HttpClient

/**
 * Exception thrown when an Echo extension DSL block is missing required declarations or contains
 * invalid configuration (such as missing `feed`, `page`, `load`, `tracks`, or `onComplete`).
 *
 * Collects all configuration errors found during extension instantiation into [errors][dev.brahmkshatriya.echo.dsl.EchoDslException.errors] so authors
 * see every missing declaration at once instead of one per run. May also be thrown at runtime if a
 * parameterized `feed { arg -> ... }` block fails to call [FeedScope.page][dev.brahmkshatriya.echo.dsl.FeedScope.page] for a specific argument.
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
 * Root configuration DSL receiver passed to [extension][dev.brahmkshatriya.echo.dsl.extension] (with `F = StandardFeedItem`) and extended
 * by native Compose extensions (`F = FeedItem`).
 *
 * ### Available inside `extension { ... }`
 * - **Host services:** [http][dev.brahmkshatriya.echo.dsl.EchoScope.http], [settings][dev.brahmkshatriya.echo.dsl.EchoScope.settings], [storage][dev.brahmkshatriya.echo.dsl.EchoScope.storage], [credentials][dev.brahmkshatriya.echo.dsl.EchoScope.credentials], [webView][dev.brahmkshatriya.echo.dsl.EchoScope.webView], [messages][dev.brahmkshatriya.echo.dsl.EchoScope.messages],
 *   [extensions][dev.brahmkshatriya.echo.dsl.EchoScope.extensions], [network][dev.brahmkshatriya.echo.dsl.EchoScope.network], [log][dev.brahmkshatriya.echo.dsl.EchoScope.log], [events][dev.brahmkshatriya.echo.dsl.EchoScope.events], [info][dev.brahmkshatriya.echo.dsl.EchoScope.info], plus optional [packageStorage][dev.brahmkshatriya.echo.dsl.EchoScope.packageStorage] / [packageCredentials][dev.brahmkshatriya.echo.dsl.EchoScope.packageCredentials]
 * - **Lifecycle (optional):** [onStart][dev.brahmkshatriya.echo.dsl.EchoScope.onStart], [onSelected][dev.brahmkshatriya.echo.dsl.EchoScope.onSelected], [onStop][dev.brahmkshatriya.echo.dsl.EchoScope.onStop]
 * - **Feeds (optional):** [home][dev.brahmkshatriya.echo.dsl.EchoScope.home], [library][dev.brahmkshatriya.echo.dsl.EchoScope.library], [search][dev.brahmkshatriya.echo.dsl.EchoScope.search], [feeds][dev.brahmkshatriya.echo.dsl.EchoScope.feeds]
 * - **Media (optional):** [tracks][dev.brahmkshatriya.echo.dsl.EchoScope.tracks], [albums][dev.brahmkshatriya.echo.dsl.EchoScope.albums], [artists][dev.brahmkshatriya.echo.dsl.EchoScope.artists], [playlists][dev.brahmkshatriya.echo.dsl.EchoScope.playlists], [radio][dev.brahmkshatriya.echo.dsl.EchoScope.radio]
 * - **Features (optional):** [auth][dev.brahmkshatriya.echo.dsl.EchoScope.auth], [actions][dev.brahmkshatriya.echo.dsl.EchoScope.actions], [lyrics][dev.brahmkshatriya.echo.dsl.EchoScope.lyrics], [tracker][dev.brahmkshatriya.echo.dsl.EchoScope.tracker], [eventStream][dev.brahmkshatriya.echo.dsl.EchoScope.eventStream]
 *
 * ### Repeated-registration rules
 * - **Accumulate (all run in order):** [onStart][dev.brahmkshatriya.echo.dsl.EchoScope.onStart], [onStop][dev.brahmkshatriya.echo.dsl.EchoScope.onStop], [onSelected][dev.brahmkshatriya.echo.dsl.EchoScope.onSelected], `auth { onAccountChanged }`, `SettingProperty.onChange`.
 * - **Merge:** [actions][dev.brahmkshatriya.echo.dsl.EchoScope.actions], [auth][dev.brahmkshatriya.echo.dsl.EchoScope.auth], [lyrics][dev.brahmkshatriya.echo.dsl.EchoScope.lyrics], [tracker][dev.brahmkshatriya.echo.dsl.EchoScope.tracker], [links][dev.brahmkshatriya.echo.dsl.EchoScope.links], `playlists { editing }` (duplicate custom action / login IDs overwrite; final validation runs after all blocks are applied).
 * - **Overwrite entire feature:** [home][dev.brahmkshatriya.echo.dsl.EchoScope.home], [library][dev.brahmkshatriya.echo.dsl.EchoScope.library], [feeds][dev.brahmkshatriya.echo.dsl.EchoScope.feeds], [tracks][dev.brahmkshatriya.echo.dsl.EchoScope.tracks], [albums][dev.brahmkshatriya.echo.dsl.EchoScope.albums], [artists][dev.brahmkshatriya.echo.dsl.EchoScope.artists], [playlists][dev.brahmkshatriya.echo.dsl.EchoScope.playlists], [radio][dev.brahmkshatriya.echo.dsl.EchoScope.radio], [eventStream][dev.brahmkshatriya.echo.dsl.EchoScope.eventStream] (and [search][dev.brahmkshatriya.echo.dsl.EchoScope.search] replaces its feed while preserving prior `suggestions`).
 *
 * ```kotlin
 * suspend fun loadHome(
 *     tab: Tab?,
 *     cursor: String?,
 * ): FeedPage<StandardFeedItem> {
 *     val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
 *     val shelf = StandardFeedItem.Section(
 *         id = "featured",
 *         title = "Featured",
 *         items = listOf(song),
 *     )
 *     return listOf(shelf).toFeedPage()
 * }
 *
 * @Extension("example")
 * val example = extension {
 *     val limit by settings.slider("limit", "Page Size", 10..50)
 *
 *     onStart { log.info("Started ${info.name} v${info.version}") }
 *
 *     home {
 *         feed {
 *             tabs("discover" to "Discover", "charts" to "Charts")
 *             page(::loadHome)
 *         }
 *     }
 *     tracks {
 *         load { partial ->
 *             val s = Streamable("mp3", quality = 320, label = "MP3")
 *             partial.copy(streamables = listOf(s))
 *         }
 *         stream { track, s ->
 *             val url = "https://cdn.example.com/${track.id}/${s.id}.mp3"
 *             url.toStreamMedia()
 *         }
 *     }
 * }
 * ```
 *
 * @param F Feed item element type ([StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem] in Wasm extensions, [FeedItem][dev.brahmkshatriya.echo.models.FeedItem] in native Compose extensions).
 * @see extension
 * @see dev.brahmkshatriya.echo.Extension
 */
@EchoDsl
public interface EchoScope<F : FeedItem> {
    /** Runtime metadata (extension ID, package ID, version, platform, and runtime tier). */
    public val info: ExtensionInfo

    /**
     * Host-managed Ktor `HttpClient` (in Wasm extensions, restricted by
     * Gradle `permissions { http(...) }`; native extensions are unrestricted).
     *
     * Configured with `expectSuccess = false` (non-2xx responses do not throw; inspect
     * `response.status.value`) and bounded host-side redirect handling (every redirect hop is
     * re-checked against `permissions.http` and host-bound/auth headers are stripped across hosts).
     *
     * Use [credential][dev.brahmkshatriya.echo.dsl.credential] inside request builders to attach
     * host-bound secret headers registered via [EchoCredentials.bindHttpHeader][dev.brahmkshatriya.echo.dsl.EchoCredentials.bindHttpHeader].
     *
     * To use WebSockets, derive a client with `http.config { install(WebSockets) }` and close that
     * derived client inside [onStop][dev.brahmkshatriya.echo.dsl.EchoScope.onStop] (in Wasm extensions, declare `permissions { webSocket(...) }`).
     * For raw TCP/UDP sockets on supported platforms, use Ktor `io.ktor.network.sockets.aSocket`
     * (in Wasm extensions, declare `permissions { tcp(...); udp(...) }`).
     */
    public val http: HttpClient

    /** Declarative preference builder emitting UI schemas automatically on all platforms. */
    public val settings: SettingsScope

    /** Extension-isolated persistent/cache/temporary storage (Wasm extensions require `permissions { storage() }`). */
    public val storage: EchoStorage

    /** Extension-isolated encrypted credential store (Wasm extensions require `permissions { credentials() }`). */
    public val credentials: EchoCredentials

    /** Snackbar/banner message dispatcher shown inside Echo's host UI. */
    public val messages: EchoMessages

    /** Host WebView task runner (Wasm extensions require `permissions { webView(...) }`). */
    public val webView: EchoWebView

    /** Cross-extension lookup and invocation bridge (Wasm extensions require `permissions { extensions(...) }`). */
    public val extensions: EchoExtensions

    /** Observable host connectivity snapshot ([NetworkState][dev.brahmkshatriya.echo.models.NetworkState]). */
    public val network: EchoNetwork

    /** Structured host logger tagged with [ExtensionInfo.id][dev.brahmkshatriya.echo.models.ExtensionInfo.id]. */
    public val log: EchoLogger

    /**
     * Real-time push-event channel for emitting [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent]s to the host.
     *
     * Use [ExtensionEvent.FeedInvalidated][dev.brahmkshatriya.echo.models.ExtensionEvent.FeedInvalidated] to purge cached feed rows and trigger
     * live reloads on open screens matching `scope` (`All`, `Home`, `Library`, `Playlist`, `Dynamic`)
     * and optional `feedId`. For continuous pull-driven streams (for example Wasm extensions pushing
     * live metadata or remote updates outside a handler call), register [eventStream][dev.brahmkshatriya.echo.dsl.EchoScope.eventStream].
     *
     * ```kotlin
     * events.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All))
     * events.emit(
     *     ExtensionEvent.FeedInvalidated(
     *         scope = ExtensionEvent.FeedInvalidated.Scope.Playlist,
     *         feedId = playlist.id,
     *     ),
     * )
     * ```
     */
    public val events: EchoEventEmitter

    /** Optional storage shared across extensions in the same package (in Wasm extensions, requires Gradle `sharedPermissions { storage() }`; always provided for native extensions). */
    public val packageStorage: EchoStorage?

    /**
     * Optional encrypted credentials shared across extensions in the same package (in Wasm
     * extensions, requires Gradle `sharedPermissions { credentials() }`; always provided for
     * native extensions).
     *
     * HTTP headers bound via `packageCredentials.bindHttpHeader(name, ...)` are referenced on
     * [http][dev.brahmkshatriya.echo.dsl.EchoScope.http] requests using `credential("package:$name")`.
     */
    public val packageCredentials: EchoCredentials?

    /**
     * Registers a hook invoked once when the extension loads (after settings snapshot hydration).
     *
     * Use for restoring tokens from [credentials][dev.brahmkshatriya.echo.dsl.EchoScope.credentials], binding HTTP credentials with
     * [EchoCredentials.bindHttpHeader][dev.brahmkshatriya.echo.dsl.EchoCredentials.bindHttpHeader], or preloading lightweight state.
     *
     * ```kotlin
     * onStart {
     *     val token = credentials.get("token") ?: return@onStart
     *     credentials.bindHttpHeader(
     *         name = "auth",
     *         headerName = "Authorization",
     *         headerValue = "Bearer $token",
     *         allowedHosts = listOf("api.example.com"),
     *     )
     * }
     * ```
     *
     * @param block Suspending startup callback.
     */
    public fun onStart(block: suspend () -> Unit)

    /**
     * Registers a cleanup hook invoked before the extension is unloaded/disposed.
     *
     * @param block Suspending shutdown callback.
     */
    public fun onStop(block: suspend () -> Unit)

    /**
     * Registers a hook invoked each time the user actively selects (or re-selects) this extension in Echo.
     *
     * Only extensions advertising at least one content capability ([Capability.HomeFeed][dev.brahmkshatriya.echo.models.Capability.HomeFeed],
     * [Capability.LibraryFeed][dev.brahmkshatriya.echo.models.Capability.LibraryFeed], [Capability.SearchFeed][dev.brahmkshatriya.echo.models.Capability.SearchFeed],
     * [Capability.TrackLoad][dev.brahmkshatriya.echo.models.Capability.TrackLoad], or [Capability.TrackStream][dev.brahmkshatriya.echo.models.Capability.TrackStream])
     * can be selected as the active content source.
     *
     * @param block Suspending selection callback.
     */
    public fun onSelected(block: suspend () -> Unit)

    /**
     * Configures the Home feed capability ([Capability.HomeFeed][dev.brahmkshatriya.echo.models.Capability.HomeFeed]).
     *
     * ### Available inside `home { ... }`
     * - **Required:** [feed][dev.brahmkshatriya.echo.dsl.FeedFeatureScope.feed] (with required [page][dev.brahmkshatriya.echo.dsl.FeedScope.page] and optional [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs])
     * - **Feed items you can return:** [Section][dev.brahmkshatriya.echo.models.StandardFeedItem.Section], [TrackList][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList],
     *   [Categories][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories], [Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category],
     *   [Media][dev.brahmkshatriya.echo.models.StandardFeedItem.Media], [Header][dev.brahmkshatriya.echo.models.StandardFeedItem.Header]
     *
     * ```kotlin
     * suspend fun homePage(
     *     tab: Tab?,
     *     cursor: String?,
     * ): FeedPage<StandardFeedItem> {
     *     val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
     *     val shelf = StandardFeedItem.Section(
     *         id = "top",
     *         title = "Featured",
     *         items = listOf(song),
     *     )
     *     return listOf(shelf).toFeedPage()
     * }
     *
     * home {
     *     feed {
     *         tabs("discover" to "Discover", "charts" to "Charts")
     *         page(::homePage)
     *     }
     * }
     * ```
     */
    public fun home(block: FeedFeatureScope<F>.() -> Unit)

    /**
     * Configures the Library feed capability ([Capability.LibraryFeed][dev.brahmkshatriya.echo.models.Capability.LibraryFeed]).
     *
     * ### Available inside `library { ... }`
     * - **Required:** [feed][dev.brahmkshatriya.echo.dsl.FeedFeatureScope.feed] (with required [page][dev.brahmkshatriya.echo.dsl.FeedScope.page] and optional [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs])
     * - **Feed items you can return:** [Section][dev.brahmkshatriya.echo.models.StandardFeedItem.Section], [TrackList][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList],
     *   [Categories][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories], [Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category],
     *   [Media][dev.brahmkshatriya.echo.models.StandardFeedItem.Media], [Header][dev.brahmkshatriya.echo.models.StandardFeedItem.Header]
     *
     * ```kotlin
     * suspend fun libraryPage(
     *     tab: Tab?,
     *     cursor: String?,
     * ): FeedPage<StandardFeedItem> {
     *     val pl = playlist("pl-1", "Favorites") { trackCount = 24L }
     *     return listOf(StandardFeedItem.Media(pl)).toFeedPage()
     * }
     *
     * library {
     *     feed {
     *         tabs("likes" to "Likes", "playlists" to "Playlists")
     *         page(::libraryPage)
     *     }
     * }
     * ```
     */
    public fun library(block: FeedFeatureScope<F>.() -> Unit)

    /**
     * Configures search results ([Capability.SearchFeed][dev.brahmkshatriya.echo.models.Capability.SearchFeed]) and optional autocomplete suggestions
     * ([Capability.QuickSearch][dev.brahmkshatriya.echo.models.Capability.QuickSearch]).
     *
     * ### Available inside `search { ... }`
     * - **Required:** [feed][dev.brahmkshatriya.echo.dsl.SearchFeatureScope.feed] (receives `query`; [page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional)
     * - **Optional:** [suggestions][dev.brahmkshatriya.echo.dsl.SearchFeatureScope.suggestions] ([load][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.load] required, [delete][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.delete] optional; returns [QuickSearchItem.Query][dev.brahmkshatriya.echo.models.QuickSearchItem.Query] / [QuickSearchItem.Media][dev.brahmkshatriya.echo.models.QuickSearchItem.Media])
     *
     * ```kotlin
     * suspend fun searchPage(q: String, tab: Tab?): FeedPage<StandardFeedItem> {
     *     val hit = track("t-1", "Match for $q") { artist("a-1", "Nova") }
     *     return listOf(StandardFeedItem.Media(hit)).toFeedPage()
     * }
     *
     * search {
     *     suggestions {
     *         load { q -> listOf(QuickSearchItem.Query("$q remix")) }
     *         delete { }
     *     }
     *     feed { query ->
     *         tabs("all" to "All", "tracks" to "Tracks")
     *         page { tab, _ -> searchPage(query, tab) }
     *     }
     * }
     * ```
     */
    public fun search(block: SearchFeatureScope<F>.() -> Unit)

    /**
     * Registers dynamic child feeds opened via [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] links on shelves or categories
     * ([Capability.DynamicFeeds][dev.brahmkshatriya.echo.models.Capability.DynamicFeeds]).
     *
     * ### Available inside `feeds { ... }`
     * - **Required:** [feed][dev.brahmkshatriya.echo.dsl.DynamicFeedsScope.feed] (receives clicked [FeedRef][dev.brahmkshatriya.echo.models.FeedRef]; [page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional)
     * - **Triggered by:** [Section.more][dev.brahmkshatriya.echo.models.StandardFeedItem.Section.more], [TrackList.more][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList.more],
     *   [Categories.more][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories.more], [Category.feed][dev.brahmkshatriya.echo.models.StandardFeedItem.Category.feed]
     *
     * ```kotlin
     * suspend fun sectionPage(
     *     ref: FeedRef,
     *     cursor: String?,
     * ): FeedPage<StandardFeedItem> {
     *     val song = track("t-1", "Trending Song")
     *     return listOf(StandardFeedItem.Media(song)).toFeedPage()
     * }
     *
     * feeds {
     *     feed { ref ->
     *         page { _, cursor -> sectionPage(ref, cursor) }
     *     }
     * }
     * ```
     */
    public fun feeds(block: DynamicFeedsScope<F>.() -> Unit)

    /**
     * Configures track loading, streaming, chapters, and related track feeds.
     *
     * ### Available inside `tracks { ... }`
     * - **Required:** [load][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.load] ([Capability.TrackLoad][dev.brahmkshatriya.echo.models.Capability.TrackLoad]): full [Track][dev.brahmkshatriya.echo.models.Track] metadata + [Streamable][dev.brahmkshatriya.echo.models.Streamable]s
     * - **Optional:**
     *   - [stream][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.stream] ([Capability.TrackStream][dev.brahmkshatriya.echo.models.Capability.TrackStream]): resolves [Streamable][dev.brahmkshatriya.echo.models.Streamable] to [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] ([toStreamMedia][dev.brahmkshatriya.echo.models.toStreamMedia], [Raw][dev.brahmkshatriya.echo.models.StreamMedia.Raw], [Merged][dev.brahmkshatriya.echo.models.StreamMedia.Merged], [Subtitle][dev.brahmkshatriya.echo.models.StreamMedia.Subtitle], [BackgroundVideo][dev.brahmkshatriya.echo.models.StreamMedia.BackgroundVideo])
     *   - [chapters][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.chapters] ([Capability.TrackChapters][dev.brahmkshatriya.echo.models.Capability.TrackChapters]): timestamped [Chapter][dev.brahmkshatriya.echo.models.Chapter] segments
     *   - [feed][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.feed] ([Capability.TrackFeed][dev.brahmkshatriya.echo.models.Capability.TrackFeed]): related/up-next feed
     *
     * ```kotlin
     * tracks {
     *     load { partial ->
     *         track(partial.id, partial.title) {
     *             durationMs = 215_000L
     *             artist("a-1", "Nova")
     *             streamable("mp3", quality = 320, label = "MP3 320k")
     *         }
     *     }
     *     stream { track, s ->
     *         "https://cdn.example.com/${track.id}/${s.id}.mp3".toStreamMedia()
     *     }
     * }
     * ```
     */
    public fun tracks(block: TrackFeatureScope<F>.() -> Unit)

    /**
     * Registers track capabilities using a class-based [TrackHandler][dev.brahmkshatriya.echo.dsl.TrackHandler].
     *
     * Only capabilities whose corresponding interfaces ([TrackStreamHandler][dev.brahmkshatriya.echo.dsl.TrackStreamHandler],
     * [TrackChaptersHandler][dev.brahmkshatriya.echo.dsl.TrackChaptersHandler], [TrackFeedHandler][dev.brahmkshatriya.echo.dsl.TrackFeedHandler]) are implemented by [handler] are advertised.
     */
    public fun tracks(handler: TrackHandler)

    /**
     * Configures album detail loading, album track lists, and optional related shelves.
     *
     * ### Available inside `albums { ... }`
     * - **Required:**
     *   - [load][dev.brahmkshatriya.echo.dsl.AlbumFeatureScope.load] ([Capability.AlbumLoad][dev.brahmkshatriya.echo.models.Capability.AlbumLoad]): full [Album][dev.brahmkshatriya.echo.models.Album] metadata
     *   - [tracks][dev.brahmkshatriya.echo.dsl.AlbumFeatureScope.tracks] ([Capability.AlbumTracks][dev.brahmkshatriya.echo.models.Capability.AlbumTracks]): cursor-paginated [Track][dev.brahmkshatriya.echo.models.Track] list
     * - **Optional:**
     *   - [feed][dev.brahmkshatriya.echo.dsl.AlbumFeatureScope.feed] ([Capability.AlbumFeed][dev.brahmkshatriya.echo.models.Capability.AlbumFeed]): related shelves beneath the album page
     *
     * ```kotlin
     * albums {
     *     load { partial ->
     *         album(partial.id, partial.title) {
     *             artist("a-1", "Nova")
     *             coverUrl("https://cdn.example.com/album.jpg")
     *             trackCount = 10L
     *         }
     *     }
     *     tracks { album, cursor ->
     *         val song = track("t-1", "Intro") { albumOrderNumber = 1 }
     *         listOf(song).toFeedPage()
     *     }
     * }
     * ```
     */
    public fun albums(block: AlbumFeatureScope<F>.() -> Unit)

    /**
     * Registers album capabilities using a class-based [AlbumHandler][dev.brahmkshatriya.echo.dsl.AlbumHandler].
     *
     * Advertises [Capability.AlbumFeed][dev.brahmkshatriya.echo.models.Capability.AlbumFeed] only if [handler] also implements [AlbumFeedHandler][dev.brahmkshatriya.echo.dsl.AlbumFeedHandler].
     */
    public fun albums(handler: AlbumHandler)

    /**
     * Configures artist profiles and artist discography/feed shelves.
     *
     * ### Available inside `artists { ... }`
     * - **Required:**
     *   - [load][dev.brahmkshatriya.echo.dsl.ArtistFeatureScope.load] ([Capability.ArtistLoad][dev.brahmkshatriya.echo.models.Capability.ArtistLoad]): full [Artist][dev.brahmkshatriya.echo.models.Artist] profile
     *   - [feed][dev.brahmkshatriya.echo.dsl.ArtistFeatureScope.feed] ([Capability.ArtistFeed][dev.brahmkshatriya.echo.models.Capability.ArtistFeed]): discography/feed shelves ([page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional)
     *
     * ```kotlin
     * suspend fun artistPage(
     *     artist: Artist,
     *     tab: Tab?,
     * ): FeedPage<StandardFeedItem> {
     *     val release = album("al-1", "Night Drive")
     *     val shelf = StandardFeedItem.Section(
     *         id = "albums",
     *         title = "Albums",
     *         items = listOf(release),
     *     )
     *     return listOf(shelf).toFeedPage()
     * }
     *
     * artists {
     *     load { partial ->
     *         artist(partial.id, partial.name) {
     *             bio = "Electronic producer."
     *             coverUrl("https://cdn.example.com/avatar.jpg")
     *             actions(ItemAction.Follow, ItemAction.Share)
     *         }
     *     }
     *     feed { artist ->
     *         tabs("tracks" to "Tracks", "albums" to "Albums")
     *         page { tab, _ -> artistPage(artist, tab) }
     *     }
     * }
     * ```
     */
    public fun artists(block: ArtistFeatureScope<F>.() -> Unit)

    /** Registers artist capabilities using a class-based [ArtistHandler][dev.brahmkshatriya.echo.dsl.ArtistHandler]. */
    public fun artists(handler: ArtistHandler<F>)

    /**
     * Configures playlist loading, track lists, optional related shelves, and playlist editing.
     *
     * ### Available inside `playlists { ... }`
     * - **Required:**
     *   - [load][dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope.load] ([Capability.PlaylistLoad][dev.brahmkshatriya.echo.models.Capability.PlaylistLoad]): full [Playlist][dev.brahmkshatriya.echo.models.Playlist] metadata
     *   - [tracks][dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope.tracks] ([Capability.PlaylistTracks][dev.brahmkshatriya.echo.models.Capability.PlaylistTracks]): cursor-paginated [Track][dev.brahmkshatriya.echo.models.Track] list
     * - **Optional:**
     *   - [feed][dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope.feed] ([Capability.PlaylistFeed][dev.brahmkshatriya.echo.models.Capability.PlaylistFeed]): related/recommended shelves
     *   - [editing][dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope.editing] ([PlaylistEditScope][dev.brahmkshatriya.echo.dsl.PlaylistEditScope]): [create][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.create], [delete][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.delete], [editMetadata][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editMetadata], [addTracks][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.addTracks], [removeTracks][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.removeTracks], [moveTrack][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.moveTrack], [editCover][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editCover], [editPrivacy][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editPrivacy]
     *
     * ```kotlin
     * playlists {
     *     load { partial ->
     *         playlist(partial.id, partial.title) {
     *             description = "Chill beats"
     *             author("u-1", "Curator")
     *             isEditable = true
     *         }
     *     }
     *     tracks { playlist, cursor ->
     *         val song = track("t-1", "Midnight")
     *         listOf(song).toFeedPage()
     *     }
     * }
     * ```
     */
    public fun playlists(block: PlaylistFeatureScope<F>.() -> Unit)

    /**
     * Registers playlist capabilities using a class-based [PlaylistHandler][dev.brahmkshatriya.echo.dsl.PlaylistHandler].
     *
     * Advertises [Capability.PlaylistFeed][dev.brahmkshatriya.echo.models.Capability.PlaylistFeed] only if [handler] also implements [PlaylistFeedHandler][dev.brahmkshatriya.echo.dsl.PlaylistFeedHandler].
     */
    public fun playlists(handler: PlaylistHandler)

    /**
     * Configures dynamic radio generation and radio track pagination ([Capability.Radio][dev.brahmkshatriya.echo.models.Capability.Radio]).
     *
     * ### Available inside `radio { ... }`
     * - **Required:**
     *   - [from][dev.brahmkshatriya.echo.dsl.RadioFeatureScope.from]: builds a [Radio][dev.brahmkshatriya.echo.models.Radio] seeded from a [MediaItem][dev.brahmkshatriya.echo.models.MediaItem]
     *   - [tracks][dev.brahmkshatriya.echo.dsl.RadioFeatureScope.tracks]: cursor-paginated [Track][dev.brahmkshatriya.echo.models.Track] list for the station
     *
     * ```kotlin
     * radio {
     *     from { item, _ ->
     *         radio("radio:${item.id}", "${item.title} Radio") {
     *             extra("seed", item.id)
     *         }
     *     }
     *     tracks { station, cursor ->
     *         val song = track("t-2", "Up Next")
     *         listOf(song).toFeedPage()
     *     }
     * }
     * ```
     */
    public fun radio(block: RadioFeatureScope.() -> Unit)

    /** Registers radio capabilities using a class-based [RadioHandler][dev.brahmkshatriya.echo.dsl.RadioHandler]. */
    public fun radio(handler: RadioHandler)

    /**
     * Configures user library, social, share, and custom item actions.
     *
     * ### Available inside `actions { ... }` (all optional)
     * - [like][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.like]: favorite toggle ([Capability.Like][dev.brahmkshatriya.echo.models.Capability.Like])
     * - [save][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.save]: library save toggle ([Capability.Save][dev.brahmkshatriya.echo.models.Capability.Save])
     * - [follow][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.follow]: follow/subscribe + optional [count][dev.brahmkshatriya.echo.dsl.FollowActionScope.count] ([Capability.Follow][dev.brahmkshatriya.echo.models.Capability.Follow])
     * - [hide][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.hide]: hide/dislike toggle ([Capability.Hide][dev.brahmkshatriya.echo.models.Capability.Hide])
     * - [share][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.share]: shareable web URL ([Capability.Share][dev.brahmkshatriya.echo.models.Capability.Share])
     * - [custom][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.custom]: custom menu actions on [ActionTarget][dev.brahmkshatriya.echo.models.ActionTarget] surfaces ([Capability.CustomActions][dev.brahmkshatriya.echo.models.Capability.CustomActions])
     *
     * ```kotlin
     * actions {
     *     like {
     *         check { item -> item.id in likedIds }
     *         set { item, liked -> setRemoteLike(item.id, liked) }
     *     }
     *     share { item -> "https://example.com/${item.id}" }
     * }
     * ```
     */
    public fun actions(block: ActionsFeatureScope.() -> Unit)

    /**
     * Configures user authentication and active-account lifecycle ([Capability.Auth][dev.brahmkshatriya.echo.models.Capability.Auth]).
     *
     * ### Available inside `auth { ... }`
     * - **Sign-in methods** (register one or more):
     *   - [webLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.webLogin]: interactive browser/WebView login (`onComplete` required)
     *   - [formLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.formLogin]: native input form login (`onSubmit` required)
     *   - [oauthLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.oauthLogin]: OAuth 2.0 / PKCE redirect login (`onCallback` required)
     * - **Optional lifecycle:**
     *   - [onAccountChanged][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.onAccountChanged]: called on startup, sign-in, switch, and sign-out (`null`)
     *
     * ```kotlin
     * auth {
     *     onAccountChanged { account ->
     *         if (account == null) credentials.remove("token")
     *     }
     *     formLogin("token", "API Token") {
     *         field("token", "Token", FormField.FieldType.Password)
     *         onSubmit { values ->
     *             val token = values.getValue("token")
     *             credentials.put("token", token)
     *             AuthResult(Account("u-1", "User"))
     *         }
     *     }
     * }
     * ```
     */
    public fun auth(block: AuthFeatureScope.() -> Unit)

    /**
     * Configures track-matched lyrics, manual lyrics search, and optional content loading.
     *
     * ### Available inside `lyrics { ... }`
     * - **Lookup (register at least one):**
     *   - [forTrack][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.forTrack]: match lyrics for a playing [Track][dev.brahmkshatriya.echo.models.Track] ([Capability.LyricsForTrack][dev.brahmkshatriya.echo.models.Capability.LyricsForTrack])
     *   - [search][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.search]: manual free-text lyrics search ([Capability.LyricsSearch][dev.brahmkshatriya.echo.models.Capability.LyricsSearch])
     * - **Optional:**
     *   - [load][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.load]: resolves [Lyrics.Simple][dev.brahmkshatriya.echo.models.Lyrics.Simple], [Lyrics.Line][dev.brahmkshatriya.echo.models.Lyrics.Line], or [Lyrics.Word][dev.brahmkshatriya.echo.models.Lyrics.Word] content when candidates return `content = null`
     *
     * ```kotlin
     * lyrics {
     *     forTrack { track, _ ->
     *         val hit = Lyrics(id = "l-1", title = track.title)
     *         listOf(hit).toFeedPage()
     *     }
     *     load { lyrics ->
     *         val line = Lyrics.LineLyric(0L, 4_000L, "First line")
     *         lyrics.copy(content = Lyrics.Line(listOf(line)))
     *     }
     * }
     * ```
     */
    public fun lyrics(block: LyricsFeatureScope.() -> Unit)

    /**
     * Registers lyrics capabilities using a class-based [LyricsHandler][dev.brahmkshatriya.echo.dsl.LyricsHandler].
     *
     * [handler] must implement at least one of [LyricsForTrackHandler][dev.brahmkshatriya.echo.dsl.LyricsForTrackHandler] or
     * [LyricsSearchHandler][dev.brahmkshatriya.echo.dsl.LyricsSearchHandler] (passing a bare [LyricsHandler][dev.brahmkshatriya.echo.dsl.LyricsHandler] or
     * [LyricsLoadHandler][dev.brahmkshatriya.echo.dsl.LyricsLoadHandler]-only class throws [EchoDslException][dev.brahmkshatriya.echo.dsl.EchoDslException]).
     */
    public fun lyrics(handler: LyricsHandler)

    /**
     * Configures playback state tracking and scrobble mark hooks.
     *
     * ### Available inside `tracker { ... }`
     * - **Handlers (register at least one):**
     *   - [onTrackChanged][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onTrackChanged]: active track changed ([Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker])
     *   - [onPlayingChanged][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onPlayingChanged]: paused/resumed ([Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker])
     *   - [mark][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.mark]: scrobble once playback position reaches [thresholdMs][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.thresholdMs] ([Capability.TrackerMark][dev.brahmkshatriya.echo.models.Capability.TrackerMark])
     * - **Optional:**
     *   - [scope][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.scope]: [OwnExtension][dev.brahmkshatriya.echo.models.TrackerScope.OwnExtension] (default) or [AllExtensions][dev.brahmkshatriya.echo.models.TrackerScope.AllExtensions]
     *
     * ```kotlin
     * tracker {
     *     scope = TrackerScope.AllExtensions
     *     mark {
     *         thresholdMs { d ->
     *             ((d.durationMs ?: 0L) / 2L).coerceAtLeast(30_000L)
     *         }
     *         handle { d -> api.scrobble(d.track) }
     *     }
     * }
     * ```
     */
    public fun tracker(block: TrackerFeatureScope.() -> Unit)

    /**
     * Registers playback tracking capabilities using a class-based [TrackerHandler][dev.brahmkshatriya.echo.dsl.TrackerHandler].
     *
     * [handler] must implement at least one of [TrackerPlaybackHandler][dev.brahmkshatriya.echo.dsl.TrackerPlaybackHandler] or
     * [TrackerMarkHandler][dev.brahmkshatriya.echo.dsl.TrackerMarkHandler] (passing a bare [TrackerHandler][dev.brahmkshatriya.echo.dsl.TrackerHandler] throws [EchoDslException][dev.brahmkshatriya.echo.dsl.EchoDslException]).
     */
    public fun tracker(handler: TrackerHandler)

    /**
     * Registers a streaming [ExtensionEventReader][dev.brahmkshatriya.echo.models.ExtensionEventReader] factory ([Capability.EventStream][dev.brahmkshatriya.echo.models.Capability.EventStream]) consumed by
     * Echo hosts as a live `Flow<ExtensionEvent>`.
     *
     * - **Events you can yield:** [FeedInvalidated][dev.brahmkshatriya.echo.models.ExtensionEvent.FeedInvalidated],
     *   [AuthStateChanged][dev.brahmkshatriya.echo.models.ExtensionEvent.AuthStateChanged], [Progress][dev.brahmkshatriya.echo.models.ExtensionEvent.Progress],
     *   [LiveMetadata][dev.brahmkshatriya.echo.models.ExtensionEvent.LiveMetadata], [Custom][dev.brahmkshatriya.echo.models.ExtensionEvent.Custom]
     *
     * ```kotlin
     * eventStream {
     *     object : ExtensionEventReader {
     *         override suspend fun next(): ExtensionEvent? {
     *             val now = api.awaitNextUpdate() ?: return null
     *             return ExtensionEvent.LiveMetadata(title = now.title)
     *         }
     *         override suspend fun close() = api.disconnect()
     *     }
     * }
     * ```
     *
     * @param open Suspending factory opening an [ExtensionEventReader][dev.brahmkshatriya.echo.models.ExtensionEventReader] whenever the host subscribes.
     */
    public fun eventStream(open: suspend () -> ExtensionEventReader)

    /**
     * Configures external link / deep-link resolution ([Capability.DeepLink][dev.brahmkshatriya.echo.models.Capability.DeepLink]).
     *
     * Pair with `links { https(...); custom(...) }` in `build.gradle.kts` so the host knows which
     * protocols and domains should route to this extension.
     */
    public fun links(block: LinksFeatureScope.() -> Unit)

    /**
     * Registers deep-link resolution ([Capability.DeepLink][dev.brahmkshatriya.echo.models.Capability.DeepLink]) using a class-based [LinkHandler].
     */
    public fun links(handler: LinkHandler)
}

/** Common marker interface implemented by [ExtensionDefinition] and [ComposeExtensionDefinition]. */
public sealed interface EchoExtensionBlueprint

/**
 * Reusable blueprint describing a standard (Wasm-compatible) Echo extension built with [extension][dev.brahmkshatriya.echo.dsl.extension].
 *
 * Host runtimes and Wasm guest entrypoints call [instantiate][dev.brahmkshatriya.echo.dsl.ExtensionDefinition.instantiate] with injected [EchoHostServices][dev.brahmkshatriya.echo.dsl.EchoHostServices]
 * to produce a live [EchoRuntimeInstance][dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance]`<StandardFeedItem>`. In unit/integration tests, use
 * `myExtension.test(start = true) { ... }` from `dev.brahmkshatriya.echo:test`.
 *
 * @see extension
 * @see dev.brahmkshatriya.echo.Extension
 */
public class ExtensionDefinition internal constructor(
    internal val configure: EchoScope<StandardFeedItem>.() -> Unit,
) : EchoExtensionBlueprint {
    /**
     * Binds this extension definition to [services], evaluates settings/capabilities, and returns
     * an isolated [EchoRuntimeInstance][dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance]`<StandardFeedItem>`.
     *
     * @param services Host service implementations providing HTTP, storage, credentials, UI, and logs.
     * @return Instantiated [EchoRuntimeInstance][dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance] ready for `start()`.
     */
    public fun instantiate(services: EchoHostServices): EchoRuntimeInstance<StandardFeedItem> =
        EchoRuntimeInstance.create(
            services = services,
            configure = configure,
            validateFeedItem = { item ->
                item as? StandardFeedItem
                    ?: error("Standard extension feed returned non-StandardFeedItem: ${item::class.simpleName}")
            },
        )
}

/**
 * Entry-point builder creating an [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition] for a cross-platform Echo extension.
 *
 * Annotate the resulting top-level property or zero-argument function with
 * [dev.brahmkshatriya.echo.Extension] so Echo's Gradle plugins include it automatically in the
 * packaged `.ewasm` or native extension bundle.
 *
 * ### Available inside `extension { ... }` ([EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope])
 * - **Feeds:** [home][dev.brahmkshatriya.echo.dsl.EchoScope.home], [library][dev.brahmkshatriya.echo.dsl.EchoScope.library], [search][dev.brahmkshatriya.echo.dsl.EchoScope.search], [feeds][dev.brahmkshatriya.echo.dsl.EchoScope.feeds]
 * - **Media:** [tracks][dev.brahmkshatriya.echo.dsl.EchoScope.tracks], [albums][dev.brahmkshatriya.echo.dsl.EchoScope.albums], [artists][dev.brahmkshatriya.echo.dsl.EchoScope.artists], [playlists][dev.brahmkshatriya.echo.dsl.EchoScope.playlists], [radio][dev.brahmkshatriya.echo.dsl.EchoScope.radio]
 * - **Features:** [auth][dev.brahmkshatriya.echo.dsl.EchoScope.auth], [actions][dev.brahmkshatriya.echo.dsl.EchoScope.actions], [lyrics][dev.brahmkshatriya.echo.dsl.EchoScope.lyrics], [tracker][dev.brahmkshatriya.echo.dsl.EchoScope.tracker], [eventStream][dev.brahmkshatriya.echo.dsl.EchoScope.eventStream]
 * - **Lifecycle:** [onStart][dev.brahmkshatriya.echo.dsl.EchoScope.onStart], [onSelected][dev.brahmkshatriya.echo.dsl.EchoScope.onSelected], [onStop][dev.brahmkshatriya.echo.dsl.EchoScope.onStop]
 * - **Services:** [http][dev.brahmkshatriya.echo.dsl.EchoScope.http], [settings][dev.brahmkshatriya.echo.dsl.EchoScope.settings], [storage][dev.brahmkshatriya.echo.dsl.EchoScope.storage], [credentials][dev.brahmkshatriya.echo.dsl.EchoScope.credentials], [webView][dev.brahmkshatriya.echo.dsl.EchoScope.webView], [messages][dev.brahmkshatriya.echo.dsl.EchoScope.messages], [extensions][dev.brahmkshatriya.echo.dsl.EchoScope.extensions], [network][dev.brahmkshatriya.echo.dsl.EchoScope.network], [log][dev.brahmkshatriya.echo.dsl.EchoScope.log], [events][dev.brahmkshatriya.echo.dsl.EchoScope.events]
 *
 * ```kotlin
 * suspend fun loadHome(
 *     tab: Tab?,
 *     cursor: String?,
 * ): FeedPage<StandardFeedItem> {
 *     val item = track("t-1", "Hello Echo") {
 *         artist("a-1", "Nova")
 *         coverUrl("https://cdn.example.com/cover.jpg")
 *     }
 *     val shelf = StandardFeedItem.Section(
 *         id = "featured",
 *         title = "Featured",
 *         items = listOf(item),
 *     )
 *     return listOf(shelf).toFeedPage()
 * }
 *
 * @Extension("demo")
 * val demoExtension = extension {
 *     home {
 *         feed {
 *             tabs("discover" to "Discover", "charts" to "Charts")
 *             page(::loadHome)
 *         }
 *     }
 *     tracks {
 *         load { partial ->
 *             val s = Streamable("mp3", quality = 320, label = "MP3")
 *             partial.copy(streamables = listOf(s))
 *         }
 *         stream { track, s ->
 *             val url = "https://cdn.example.com/${track.id}/${s.id}.mp3"
 *             url.toStreamMedia()
 *         }
 *     }
 * }
 * ```
 *
 * @param block Configuration lambda executed on [EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope]`<StandardFeedItem>` whenever the extension is instantiated.
 * @return A reusable [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition].
 */
public fun extension(block: EchoScope<StandardFeedItem>.() -> Unit): ExtensionDefinition =
    ExtensionDefinition(block)

/**
 * Reusable blueprint describing a native Compose-capable Echo extension built with
 * [composeExtension][dev.brahmkshatriya.echo.dsl.composeExtension].
 */
public class ComposeExtensionDefinition internal constructor(
    internal val configure: EchoScope<FeedItem>.() -> Unit,
) : EchoExtensionBlueprint {
    /**
     * Binds this native Compose extension definition to [services], evaluates settings/capabilities,
     * and returns an isolated [EchoRuntimeInstance][dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance]`<FeedItem>`.
     */
    public fun instantiate(services: EchoHostServices): EchoRuntimeInstance<FeedItem> =
        EchoRuntimeInstance.create(
            services = services,
            configure = configure,
            extraCapabilities = setOf(Capability.ComposeFeed),
        )
}

/**
 * Entry-point builder creating a [ComposeExtensionDefinition][dev.brahmkshatriya.echo.dsl.ComposeExtensionDefinition]
 * for a native Echo extension whose feeds may emit inline Compose items alongside
 * [StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem].
 */
public fun composeExtension(block: EchoScope<FeedItem>.() -> Unit): ComposeExtensionDefinition =
    ComposeExtensionDefinition(block)

/**
 * Instantiates an [EchoRuntimeInstance][dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance] parameterized on any [FeedItem][dev.brahmkshatriya.echo.models.FeedItem] subtype [F].
 *
 * Primarily used by Echo's native Compose extension DSL (`nativeExtension { ... }`) to bind
 * [EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope]`<FeedItem>` directly without duplicating feed capabilities.
 */
public fun <F : FeedItem> instantiateEchoRuntime(
    services: EchoHostServices,
    extraCapabilities: Set<Capability> = emptySet(),
    configure: EchoScope<F>.() -> Unit,
): EchoRuntimeInstance<F> = EchoRuntimeInstance.create(services, configure, extraCapabilities)

/**
 * Registry of all [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition]s compiled into a native library or Wasm module.
 *
 * Echo's Gradle plugins generate a `GeneratedEchoBundle` implementation from every `@Extension`
 * declaration at build time; tests or custom harnesses may also construct an [EchoBundle][dev.brahmkshatriya.echo.dsl.EchoBundle] directly.
 */
public interface EchoBundle {
    /** Returns the set of declared extension IDs contained in this bundle. */
    public fun registeredIds(): Set<String>

    /** Returns the [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition] for extension [id], or `null` if unknown or native-only. */
    public fun create(id: String): ExtensionDefinition? = null

    /**
     * Instantiates the runtime for extension [id] against [services], supporting both standard
     * [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition] and native
     * [ComposeExtensionDefinition][dev.brahmkshatriya.echo.dsl.ComposeExtensionDefinition] entries.
     */
    public fun createRuntime(id: String, services: EchoHostServices): EchoRuntimeInstance<FeedItem>? =
        create(id)?.instantiate(services)
}

/** Internal bridge used by generated [EchoBundle][dev.brahmkshatriya.echo.dsl.EchoBundle] implementations. */
public fun echoBundleDefinition(definition: EchoExtensionBlueprint): ExtensionDefinition? =
    definition as? ExtensionDefinition

/** Internal overload bridge used by generated [EchoBundle][dev.brahmkshatriya.echo.dsl.EchoBundle] implementations. */
public fun echoBundleInstantiate(
    definition: ExtensionDefinition,
    services: EchoHostServices,
): EchoRuntimeInstance<FeedItem> = definition.instantiate(services)

/** Internal overload bridge used by generated [EchoBundle][dev.brahmkshatriya.echo.dsl.EchoBundle] implementations. */
public fun echoBundleInstantiate(
    definition: ComposeExtensionDefinition,
    services: EchoHostServices,
): EchoRuntimeInstance<FeedItem> = definition.instantiate(services)

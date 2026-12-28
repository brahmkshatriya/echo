package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.app.platform.PlaybackComponent
import dev.brahmkshatriya.echo.app.playback.PlayerDeck
import dev.brahmkshatriya.echo.app.playback.PlayerDeckConfig
import dev.brahmkshatriya.echo.app.playback.PlayerEngine
import dev.brahmkshatriya.echo.app.playback.PlayerEngineCapabilities
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.VideoScale
import dev.brahmkshatriya.echo.app.storage.PlayHistoryEntry
import dev.brahmkshatriya.echo.app.storage.TrackPlayStats
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.dsl.EchoScope
import dev.brahmkshatriya.echo.dsl.instantiateEchoRuntime
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AccountSecrets
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.ActionTarget
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.kmpstorage.KmpStorage
import kotlinx.serialization.Serializable

/**
 * Deep navigation route targeting a custom screen registered with [NativeEchoScope.screen][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.screen].
 *
 * @property extensionId Extension owning [route][dev.brahmkshatriya.echo.app.extensions.ExtensionRoute.route].
 * @property route Screen route string matching the key registered via `screen(route) { ... }`.
 * @property args String arguments passed to the target screen composable.
 */
@Serializable
data class ExtensionRoute(
    val extensionId: String,
    val route: String,
    val args: Map<String, String> = emptyMap(),
)

/**
 * In-app navigation handle passed to native Compose screens via [ScreenScope.navigator][dev.brahmkshatriya.echo.app.extensions.ScreenScope.navigator] and
 * [NativeEchoScope.navigator][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.navigator].
 */
@Suppress("unused")
interface EchoNavigator {
    /** Navigates to a custom extension screen described by [route]. */
    fun navigate(route: ExtensionRoute)

    /** Opens Echo's detail/playback screen for [item]. */
    fun openMedia(item: MediaItem)

    /** Opens [item] inside another installed extension identified by [extensionId], returning `true` if handled. */
    fun openMedia(extensionId: String, item: MediaItem, sourceUrl: String = ""): Boolean = false

    /** Opens a dynamic child feed identified by [ref]. */
    fun openFeed(ref: FeedRef)

    /** Pops the current navigation back-stack entry, returning `true` if handled. */
    fun popBackStack(): Boolean
}

/**
 * Receiver scope supplied to custom Compose screens registered with [NativeEchoScope.screen][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.screen].
 */
interface ScreenScope {
    /** App navigation controller for moving to media items, feeds, or sibling custom screens. */
    val navigator: EchoNavigator

    /** Active playback controller/component shared with Echo's player. */
    val playback: PlaybackComponent
}

/**
 * Receiver scope inside [ComposableFeedItem.content][dev.brahmkshatriya.echo.app.extensions.ComposableFeedItem.content] providing direct playback and navigation hooks.
 */
interface FeedItemScope {
    /** Live [PlayerSession][dev.brahmkshatriya.echo.app.playback.PlayerSession] reflecting queue and playback state. */
    val player: PlayerSession

    /** Starts playback of [track] in Echo's active player. */
    fun play(track: Track)

    /** Opens Echo's detail screen for [item]. */
    fun open(item: MediaItem)

    /** Opens a dynamic child feed identified by [ref]. */
    fun openFeed(ref: FeedRef)

    /** Navigates to another custom route inside the current extension. */
    fun navigate(route: String, args: Map<String, String> = emptyMap())
}

/**
 * Custom Compose element mixed inline into Echo feed `LazyColumn`s alongside standard
 * [dev.brahmkshatriya.echo.models.StandardFeedItem] entries inside native extensions.
 *
 * Because [NativeEchoScope][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope] extends [EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope]`<FeedItem>`, any feed (`home`, `library`,
 * `search`, `feeds`, `tracks`, `albums`, `artists`, or `playlists`) can return
 * [ComposableFeedItem][dev.brahmkshatriya.echo.app.extensions.ComposableFeedItem] entries directly alongside `StandardFeedItem`.
 *
 * ```kotlin
 * val banner = ComposableFeedItem(id = "hero-banner") {
 *     Button(onClick = { navigate("details", mapOf("id" to "top")) }) {
 *         Text("Open Featured")
 *     }
 * }
 * val tracks = StandardFeedItem.TrackList("top", "Top", tracks = top)
 * listOf(banner, tracks).toFeedPage()
 * ```
 *
 * @property id Stable unique feed key within the page.
 * @property contentType LazyList contentType optimization key.
 * @property stickyHeader Whether this item pins as a sticky header while scrolling when supported.
 * @property content Composable body rendered with [FeedItemScope][dev.brahmkshatriya.echo.app.extensions.FeedItemScope] helpers.
 */
data class ComposableFeedItem(
    override val id: String,
    val contentType: Any = "echo-custom",
    val stickyHeader: Boolean = false,
    val content: @Composable FeedItemScope.() -> Unit,
) : FeedItem

/**
 * Configuration DSL for registering a custom playback backend inside [NativeEchoScope.playerEngine][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.playerEngine].
 *
 * ### Available inside `playerEngine(...) { ... }`
 * - **Required:** [createDeck][dev.brahmkshatriya.echo.app.extensions.PlayerEngineScope.createDeck]: factory creating a [PlayerDeck][dev.brahmkshatriya.echo.app.playback.PlayerDeck] for a playback session config
 * - **Optional:** [capabilities][dev.brahmkshatriya.echo.app.extensions.PlayerEngineScope.capabilities] ([PlayerEngineCapabilities][dev.brahmkshatriya.echo.app.playback.PlayerEngineCapabilities]), [videoSurface][dev.brahmkshatriya.echo.app.extensions.PlayerEngineScope.videoSurface] (Compose video renderer)
 */
@EchoDsl
interface PlayerEngineScope {
    /** Supported codecs, hardware offload, or format flags advertised by this engine. */
    var capabilities: PlayerEngineCapabilities

    /** **Required.** Registers the factory creating a [PlayerDeck][dev.brahmkshatriya.echo.app.playback.PlayerDeck] instance for a playback session config. */
    fun createDeck(factory: (PlayerDeckConfig) -> PlayerDeck)

    /** Registers an optional Compose video surface renderer used when playing video items on this engine. */
    fun videoSurface(content: @Composable (deck: PlayerDeck, scale: VideoScale, modifier: Modifier) -> Unit)
}

/**
 * Read-only playback history handle exposed to native extensions on [NativeEchoScope],
 * scoped to the calling extension's own history entries.
 */
interface EchoHistoryReader {
    suspend fun recentHistory(limit: Int = 50): List<PlayHistoryEntry> = emptyList()
    suspend fun topTracks(limit: Int = 30): List<TrackPlayStats> = emptyList()
}

/** Semantic icon hint for [NativeItemAction] entries surfaced in item overflow menus. */
enum class NativeActionIcon {
    Extension,
    OpenExternal,
    Refresh,
}

/**
 * Dynamic per-item overflow action returned by [NativeEchoScope.itemActions].
 */
data class NativeItemAction(
    val id: String,
    val label: String,
    val icon: NativeActionIcon = NativeActionIcon.Extension,
    val pillShape: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * Host context supplied when instantiating a [NativeExtensionDefinition].
 */
class NativeHostContext(
    val storage: KmpStorage,
    val history: EchoHistoryReader,
    val navigator: EchoNavigator,
    val openExternalUrl: (String) -> Unit = {},
    val resolveExtensionName: (String) -> String? = { null },
    val launchBackground: (suspend () -> Unit) -> Unit = {},
    val playbackProvider: () -> PlaybackComponent? = { null },
)

/**
 * Extended capability DSL for trusted **native** Echo extensions requiring custom Compose UI
 * surfaces, inline [ComposableFeedItem][dev.brahmkshatriya.echo.app.extensions.ComposableFeedItem] elements, or custom [PlayerEngine][dev.brahmkshatriya.echo.app.playback.PlayerEngine] backends.
 *
 * ### Available inside `nativeExtension { ... }`
 * - **All standard [EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope] capabilities:** `home`, `library`, `search`, `feeds`, `tracks`,
 *   `albums`, `artists`, `playlists`, `radio`, `actions`, `auth`, `lyrics`, `tracker`, `eventStream`,
 *   plus pushing live feed refreshes via `events.emit(ExtensionEvent.FeedInvalidated(...))`
 * - **Native lifecycle & host helpers:**
 *   - [onDeselected][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.onDeselected]: invoked whenever the user switches away, disables/unloads the extension, or backgrounds the app (use to tear down watchers or other live resources)
 *   - [launchBackground][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.launchBackground]: schedules work on the host's application-scoped background dispatcher
 *   - [hostStorage][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.hostStorage], [history][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.history],
 *     [playback][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.playback], [navigator][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.navigator],
 *     [resolveExtensionName][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.resolveExtensionName],
 *     [openExternalUrl][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.openExternalUrl]
 * - **Native UI & playback extras (all optional):**
 *   - [screen][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.screen]: custom full-screen Compose destination ([Capability.CustomScreens][dev.brahmkshatriya.echo.models.Capability.CustomScreens])
 *   - [settingsUi][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.settingsUi]: custom Compose settings section ([Capability.CustomSettingsUi][dev.brahmkshatriya.echo.models.Capability.CustomSettingsUi])
 *   - [authUi][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.authUi]: custom Compose sign-in screen ([Capability.CustomAuthUi][dev.brahmkshatriya.echo.models.Capability.CustomAuthUi])
 *   - [actionSheet][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.actionSheet] & [itemActions][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.itemActions]: custom Compose bottom sheets and overflow menu actions ([Capability.CustomActions][dev.brahmkshatriya.echo.models.Capability.CustomActions])
 *   - [playerOverlay][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.playerOverlay]: custom Compose overlay inside the player UI ([Capability.PlayerUiOverlay][dev.brahmkshatriya.echo.models.Capability.PlayerUiOverlay])
 *   - [playerEngine][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.playerEngine]: custom [PlayerEngine][dev.brahmkshatriya.echo.app.playback.PlayerEngine] playback backend ([Capability.PlayerEngine][dev.brahmkshatriya.echo.models.Capability.PlayerEngine])
 *
 * Choose standard [dev.brahmkshatriya.echo.dsl.extension] (Wasm-compatible) unless you specifically
 * need Compose UI hooks or low-level player integration, because `nativeExtension` packages are
 * tied to Echo's exact binary ABI and cannot run in the cross-platform Wasmtime sandbox.
 *
 * @see nativeExtension
 * @see dev.brahmkshatriya.echo.dsl.EchoScope
 */
@EchoDsl
interface NativeEchoScope : EchoScope<FeedItem> {
    /** Host [PlaybackComponent][dev.brahmkshatriya.echo.app.platform.PlaybackComponent] available to native extension UI and handlers. */
    val playback: PlaybackComponent

    /** In-app navigator available inside native extension handlers and UI callbacks. */
    val navigator: EchoNavigator

    /** Persistent KmpStorage root available to native extensions requiring databases or key-value stores. */
    val hostStorage: KmpStorage

    /** Read-only play history reader scoped to this extension's listening stats. */
    val history: EchoHistoryReader

    /** Looks up the display name of another installed extension by [extensionId], or `null`. */
    fun resolveExtensionName(extensionId: String): String?

    /** Delegates an external URL to the host platform link opener. */
    fun openExternalUrl(url: String)

    /** Schedules fire-and-forget work on the host's application-scoped background dispatcher. */
    fun launchBackground(block: suspend () -> Unit)

    /**
     * Registers a hook invoked whenever this extension stops being the active content extension
     * (user switched to another extension, disabled/unloaded it, or the app moved to background).
     */
    fun onDeselected(block: suspend () -> Unit)

    /**
     * Registers a dynamic per-item overflow action provider evaluated when Echo opens an
     * item/category/feed action sheet for this extension ([Capability.CustomActions]).
     */
    fun itemActions(provider: (ActionContext) -> List<NativeItemAction>)

    /**
     * Registers a custom full-screen Compose destination navigated to via [ExtensionRoute][dev.brahmkshatriya.echo.app.extensions.ExtensionRoute]
     * ([Capability.CustomScreens][dev.brahmkshatriya.echo.models.Capability.CustomScreens]).
     *
     * ```kotlin
     * screen("details") { args ->
     *     val id = args["id"].orEmpty()
     *     Button(onClick = { navigator.popBackStack() }) {
     *         Text("Details for $id")
     *     }
     * }
     * ```
     *
     * @param route Unique route name within this extension.
     * @param content Composable screen rendered with [ScreenScope][dev.brahmkshatriya.echo.app.extensions.ScreenScope] and route `args`.
     */
    fun screen(route: String, content: @Composable ScreenScope.(args: Map<String, String>) -> Unit)

    /** Registers a custom Compose settings screen overriding Echo's schema-driven settings UI ([Capability.CustomSettingsUi][dev.brahmkshatriya.echo.models.Capability.CustomSettingsUi]). */
    fun settingsUi(content: @Composable () -> Unit)

    /**
     * Registers a custom Compose sign-in screen ([Capability.CustomAuthUi][dev.brahmkshatriya.echo.models.Capability.CustomAuthUi] and [Capability.Auth][dev.brahmkshatriya.echo.models.Capability.Auth]).
     *
     * Invoke `onComplete(accounts, secrets)` once authentication succeeds.
     *
     * ```kotlin
     * authUi("qr", "Sign in with QR Code") { onComplete ->
     *     QrLoginScreen { account, token ->
     *         val secrets = AccountSecrets(mapOf("token" to token))
     *         onComplete(listOf(account), secrets)
     *     }
     * }
     * ```
     *
     * @param id Unique authentication method ID.
     * @param label Button label shown on Echo's login chooser.
     * @param content Composable login UI.
     */
    fun authUi(
        id: String,
        label: String,
        content: @Composable (onComplete: (List<Account>, AccountSecrets) -> Unit) -> Unit,
    )

    /**
     * Registers a custom Compose modal bottom sheet triggered from item/feed/player action menus
     * ([Capability.CustomActions][dev.brahmkshatriya.echo.models.Capability.CustomActions]).
     *
     * ```kotlin
     * actionSheet(
     *     id = "eq",
     *     label = "Audio Info",
     *     targets = setOf(ActionTarget.Player, ActionTarget.Track),
     * ) { ctx, onDismiss ->
     *     Column {
     *         Text(ctx.item?.title ?: "No item")
     *         Button(onClick = onDismiss) { Text("Close") }
     *     }
     * }
     * ```
     *
     * @param id Unique action sheet ID.
     * @param label Action menu label.
     * @param targets UI surfaces ([ActionTarget][dev.brahmkshatriya.echo.models.ActionTarget]) where this action appears.
     * @param content Composable sheet content receiving [ActionContext][dev.brahmkshatriya.echo.models.ActionContext] and `onDismiss`.
     */
    fun actionSheet(
        id: String,
        label: String,
        targets: Set<ActionTarget>,
        subtitle: String? = null,
        content: @Composable (context: ActionContext, onDismiss: () -> Unit) -> Unit,
    )

    /**
     * Registers a custom Compose overlay rendered inside Echo's player UI ([Capability.PlayerUiOverlay][dev.brahmkshatriya.echo.models.Capability.PlayerUiOverlay]).
     *
     * ```kotlin
     * playerOverlay("visualizer", "Visualizer") { session ->
     *     VisualizerOverlay(session)
     * }
     * ```
     *
     * @param id Unique overlay ID.
     * @param label Toggle label shown in player overlay controls.
     * @param content Composable overlay receiving the active [PlayerSession][dev.brahmkshatriya.echo.app.playback.PlayerSession].
     */
    fun playerOverlay(id: String, label: String, content: @Composable (PlayerSession) -> Unit)

    /**
     * Registers a custom [PlayerEngine][dev.brahmkshatriya.echo.app.playback.PlayerEngine] backend for Echo's media pipeline ([Capability.PlayerEngine][dev.brahmkshatriya.echo.models.Capability.PlayerEngine]).
     *
     * - **Required inside:** [createDeck][dev.brahmkshatriya.echo.app.extensions.PlayerEngineScope.createDeck]
     * - **Optional inside:** [capabilities][dev.brahmkshatriya.echo.app.extensions.PlayerEngineScope.capabilities], [videoSurface][dev.brahmkshatriya.echo.app.extensions.PlayerEngineScope.videoSurface]
     *
     * ```kotlin
     * playerEngine("custom", "Custom Audio Engine") {
     *     capabilities = PlayerEngineCapabilities(rawByteStream = true)
     *     createDeck { config -> CustomPlayerDeck(config) }
     * }
     * ```
     *
     * @param id Unique engine identifier.
     * @param name Human-readable engine name shown in settings.
     * @param block Configuration lambda executed on [PlayerEngineScope][dev.brahmkshatriya.echo.app.extensions.PlayerEngineScope].
     */
    fun playerEngine(id: String, name: String, block: PlayerEngineScope.() -> Unit)
}

/** Registered custom Compose authentication screen descriptor extracted from [NativeEchoScope.authUi][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.authUi]. */
data class NativeAuthUiSpec(
    val id: String,
    val label: String,
    val content: @Composable (onComplete: (List<Account>, AccountSecrets) -> Unit) -> Unit,
)

/** Registered custom Compose action sheet descriptor extracted from [NativeEchoScope.actionSheet][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.actionSheet]. */
data class NativeActionSheetSpec(
    val id: String,
    val label: String,
    val targets: Set<ActionTarget>,
    val subtitle: String? = null,
    val content: @Composable (context: ActionContext, onDismiss: () -> Unit) -> Unit,
)

/** Registered custom player overlay descriptor extracted from [NativeEchoScope.playerOverlay][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.playerOverlay]. */
data class NativePlayerOverlaySpec(
    val id: String,
    val label: String,
    val content: @Composable (PlayerSession) -> Unit,
)

/**
 * Native UI and player extensions recorded alongside the [EchoRuntimeInstance][dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance]`<FeedItem>` when
 * instantiating a [NativeExtensionDefinition][dev.brahmkshatriya.echo.app.extensions.NativeExtensionDefinition].
 */
@Suppress("unused")
class NativeExtensionArtifacts internal constructor(
    val screens: Map<String, @Composable ScreenScope.(Map<String, String>) -> Unit>,
    val settingsUi: (@Composable () -> Unit)?,
    val authUis: List<NativeAuthUiSpec>,
    val actionSheets: List<NativeActionSheetSpec>,
    val itemActionProviders: List<(ActionContext) -> List<NativeItemAction>>,
    val playerOverlays: List<NativePlayerOverlaySpec>,
    val playerEngines: List<PlayerEngine>,
    val nativeCapabilities: Set<Capability>,
    val onDeselectedHooks: List<suspend () -> Unit> = emptyList(),
)

/**
 * Blueprint for a native Echo extension configured with [nativeExtension][dev.brahmkshatriya.echo.app.extensions.nativeExtension].
 */
@Suppress("unused")
class NativeExtensionDefinition internal constructor(
    private val configure: NativeEchoScope.() -> Unit,
) {
    /**
     * Instantiates both the [EchoRuntimeInstance][dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance]`<FeedItem>` and its [NativeExtensionArtifacts][dev.brahmkshatriya.echo.app.extensions.NativeExtensionArtifacts]
     * against host [services] and [host].
     */
    fun instantiate(
        services: EchoHostServices,
        host: NativeHostContext,
    ): Pair<EchoRuntimeInstance<FeedItem>, NativeExtensionArtifacts> {
        val recorder = NativeArtifactRecorder()
        val runtime = instantiateEchoRuntime(services) {
            NativeEchoScopeImpl(this, host, recorder).apply(configure)
        }
        return runtime to recorder.snapshot(runtime.capabilities)
    }

    /**
     * Backwards-compatible overload instantiating against explicit [playback], [navigator], and [storage].
     */
    fun instantiate(
        services: EchoHostServices,
        playback: PlaybackComponent,
        navigator: EchoNavigator,
        storage: KmpStorage,
        history: EchoHistoryReader = object : EchoHistoryReader {},
    ): Pair<EchoRuntimeInstance<FeedItem>, NativeExtensionArtifacts> = instantiate(
        services = services,
        host = NativeHostContext(
            storage = storage,
            history = history,
            navigator = navigator,
            playbackProvider = { playback },
        ),
    )
}

/**
 * Entry-point builder for native Echo extensions with direct Compose UI, custom screens, inline
 * [ComposableFeedItem][dev.brahmkshatriya.echo.app.extensions.ComposableFeedItem] entries in any feed, and custom [PlayerEngine][dev.brahmkshatriya.echo.app.playback.PlayerEngine] integration.
 *
 * ### Available inside `nativeExtension { ... }` ([NativeEchoScope][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope])
 * - **Standard [EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope] capabilities:** [home][dev.brahmkshatriya.echo.dsl.EchoScope.home], [library][dev.brahmkshatriya.echo.dsl.EchoScope.library],
 *   [search][dev.brahmkshatriya.echo.dsl.EchoScope.search], [feeds][dev.brahmkshatriya.echo.dsl.EchoScope.feeds], [tracks][dev.brahmkshatriya.echo.dsl.EchoScope.tracks],
 *   [albums][dev.brahmkshatriya.echo.dsl.EchoScope.albums], [artists][dev.brahmkshatriya.echo.dsl.EchoScope.artists], [playlists][dev.brahmkshatriya.echo.dsl.EchoScope.playlists],
 *   [radio][dev.brahmkshatriya.echo.dsl.EchoScope.radio], [auth][dev.brahmkshatriya.echo.dsl.EchoScope.auth], [actions][dev.brahmkshatriya.echo.dsl.EchoScope.actions],
 *   [lyrics][dev.brahmkshatriya.echo.dsl.EchoScope.lyrics], [tracker][dev.brahmkshatriya.echo.dsl.EchoScope.tracker], [eventStream][dev.brahmkshatriya.echo.dsl.EchoScope.eventStream]
 * - **Native Compose & player extras (all optional):**
 *   - [screen][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.screen], [settingsUi][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.settingsUi],
 *     [authUi][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.authUi], [actionSheet][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.actionSheet],
 *     [playerOverlay][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.playerOverlay], [playerEngine][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.playerEngine]
 * - **Native handles:** [playback][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.playback], [navigator][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope.navigator]
 *
 * ```kotlin
 * val nativeDemo = nativeExtension {
 *     val banner = ComposableFeedItem(id = "banner") {
 *         Text("Welcome")
 *     }
 *     home {
 *         feed {
 *             page { _, _ -> listOf(banner).toFeedPage() }
 *         }
 *     }
 *     screen("details") { args ->
 *         DetailsScreen(args, navigator, playback)
 *     }
 * }
 * ```
 *
 * Prefer [dev.brahmkshatriya.echo.dsl.extension] (used by Wasm extensions) unless you need native
 * Compose or player APIs.
 *
 * @param block Configuration block executed on [NativeEchoScope][dev.brahmkshatriya.echo.app.extensions.NativeEchoScope].
 * @return A [NativeExtensionDefinition][dev.brahmkshatriya.echo.app.extensions.NativeExtensionDefinition] ready for native registration/instantiation.
 */
fun nativeExtension(block: NativeEchoScope.() -> Unit): NativeExtensionDefinition =
    NativeExtensionDefinition(block)

private class PlayerEngineRegistrar(
    private val id: String,
    private val name: String,
) : PlayerEngineScope {
    override var capabilities: PlayerEngineCapabilities = PlayerEngineCapabilities()
    private var deckFactory: ((PlayerDeckConfig) -> PlayerDeck)? = null
    private var surfaceRenderer: (@Composable (PlayerDeck, VideoScale, Modifier) -> Unit)? = null

    override fun createDeck(factory: (PlayerDeckConfig) -> PlayerDeck) {
        deckFactory = factory
    }

    override fun videoSurface(content: @Composable (deck: PlayerDeck, scale: VideoScale, modifier: Modifier) -> Unit) {
        surfaceRenderer = content
    }

    fun build(): PlayerEngine {
        val factory = requireNotNull(deckFactory) {
            "playerEngine(\"$id\") { ... } requires `createDeck { config -> ... }`"
        }
        val renderer = surfaceRenderer
        val caps = capabilities
        return object : PlayerEngine {
            override val id: String = this@PlayerEngineRegistrar.id
            override val name: String = this@PlayerEngineRegistrar.name
            override val capabilities: PlayerEngineCapabilities = caps

            override fun createDeck(config: PlayerDeckConfig): PlayerDeck = factory(config)

            @Composable
            override fun VideoSurface(deck: PlayerDeck, scale: VideoScale, modifier: Modifier) {
                renderer?.invoke(deck, scale, modifier)
            }
        }
    }
}

private val FEED_CAPABILITIES = setOf(
    Capability.HomeFeed,
    Capability.LibraryFeed,
    Capability.SearchFeed,
    Capability.DynamicFeeds,
    Capability.TrackFeed,
    Capability.AlbumFeed,
    Capability.ArtistFeed,
    Capability.PlaylistFeed,
)

private class NativeArtifactRecorder {
    val screens = linkedMapOf<String, @Composable ScreenScope.(Map<String, String>) -> Unit>()
    var settingsUi: (@Composable () -> Unit)? = null
    val authUis = mutableListOf<NativeAuthUiSpec>()
    val actionSheets = mutableListOf<NativeActionSheetSpec>()
    val itemActionProviders = mutableListOf<(ActionContext) -> List<NativeItemAction>>()
    val playerOverlays = mutableListOf<NativePlayerOverlaySpec>()
    val playerEngines = mutableListOf<PlayerEngine>()
    val onDeselectedHooks = mutableListOf<suspend () -> Unit>()

    fun snapshot(baseCapabilities: Set<Capability>): NativeExtensionArtifacts {
        val caps = linkedSetOf<Capability>()
        if (baseCapabilities.any { it in FEED_CAPABILITIES }) {
            caps += Capability.ComposeFeed
        }
        if (screens.isNotEmpty()) caps += Capability.CustomScreens
        if (settingsUi != null) caps += Capability.CustomSettingsUi
        if (authUis.isNotEmpty()) {
            caps += Capability.CustomAuthUi
            caps += Capability.Auth
        }
        if (actionSheets.isNotEmpty() || itemActionProviders.isNotEmpty()) {
            caps += Capability.CustomActions
        }
        if (playerEngines.isNotEmpty()) caps += Capability.PlayerEngine
        if (playerOverlays.isNotEmpty()) caps += Capability.PlayerUiOverlay
        return NativeExtensionArtifacts(
            screens = screens.toMap(),
            settingsUi = settingsUi,
            authUis = authUis.toList(),
            actionSheets = actionSheets.toList(),
            itemActionProviders = itemActionProviders.toList(),
            playerOverlays = playerOverlays.toList(),
            playerEngines = playerEngines.toList(),
            nativeCapabilities = caps.toSet(),
            onDeselectedHooks = onDeselectedHooks.toList(),
        )
    }
}

private class NativeEchoScopeImpl(
    private val base: EchoScope<FeedItem>,
    private val host: NativeHostContext,
    private val recorder: NativeArtifactRecorder,
) : NativeEchoScope, EchoScope<FeedItem> by base {
    override val playback: PlaybackComponent
        get() = host.playbackProvider()
            ?: error("PlaybackComponent is not attached to this native extension host yet")

    override val navigator: EchoNavigator
        get() = host.navigator

    override val hostStorage: KmpStorage
        get() = host.storage

    override val history: EchoHistoryReader
        get() = host.history

    override fun resolveExtensionName(extensionId: String): String? =
        host.resolveExtensionName(extensionId)

    override fun openExternalUrl(url: String) = host.openExternalUrl(url)

    override fun launchBackground(block: suspend () -> Unit) = host.launchBackground(block)

    override fun onDeselected(block: suspend () -> Unit) {
        recorder.onDeselectedHooks += block
    }

    override fun itemActions(provider: (ActionContext) -> List<NativeItemAction>) {
        recorder.itemActionProviders += provider
    }
    override fun screen(route: String, content: @Composable ScreenScope.(args: Map<String, String>) -> Unit) {
        recorder.screens[route] = content
    }

    override fun settingsUi(content: @Composable () -> Unit) {
        recorder.settingsUi = content
    }

    override fun authUi(
        id: String,
        label: String,
        content: @Composable (onComplete: (List<Account>, AccountSecrets) -> Unit) -> Unit,
    ) {
        recorder.authUis += NativeAuthUiSpec(id, label, content)
    }

    override fun actionSheet(
        id: String,
        label: String,
        targets: Set<ActionTarget>,
        subtitle: String?,
        content: @Composable (context: ActionContext, onDismiss: () -> Unit) -> Unit,
    ) {
        recorder.actionSheets += NativeActionSheetSpec(id, label, targets, subtitle, content)
    }

    override fun playerOverlay(id: String, label: String, content: @Composable (PlayerSession) -> Unit) {
        recorder.playerOverlays += NativePlayerOverlaySpec(id, label, content)
    }

    override fun playerEngine(id: String, name: String, block: PlayerEngineScope.() -> Unit) {
        val reg = PlayerEngineRegistrar(id, name).apply(block)
        recorder.playerEngines += reg.build()
    }
}

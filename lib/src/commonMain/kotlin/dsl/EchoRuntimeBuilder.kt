package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.ExtensionEventReader
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.TrackerScope
import io.ktor.client.HttpClient
import kotlin.concurrent.Volatile

internal class MutableEchoNetwork(@Volatile override var state: NetworkState) : EchoNetwork

internal class BoundEchoServices(
    private val host: EchoHostServices,
    override val network: EchoNetwork,
) : EchoServices {
    internal var uiRegistrarProvider: (() -> DeclarativeUiRegistrar?)? = null

    override val info: ExtensionInfo get() = host.info
    override val http: HttpClient get() = host.http
    override val storage: EchoStorage get() = host.storage
    override val accounts: EchoAccounts get() = host.accounts
    override val messages: EchoMessages get() = host.messages
    override val webView: EchoWebView get() = host.webView
    override val extensions: EchoExtensions get() = host.extensions
    override val log: EchoLogger get() = host.log
    override val events: EchoEventEmitter get() = host.events
    override val packageStorage: EchoStorage get() = host.packageStorage
    override val driver: EchoNativeDriver get() = host.driver
    override val files: EchoFiles get() = host.files
    override val imageProcessor: EchoImageProcessor get() = host.imageProcessor

    override suspend fun renderCustomFeedItem(
        blockId: String,
        itemId: String,
        payload: String?,
    ): FeedItem.Custom? {
        val reg = uiRegistrarProvider?.invoke() ?: return null
        val cleanBlockId = blockId.trim()
        if (cleanBlockId.isEmpty()) return null
        val surfaceId = EchoUiSurfaceId.block(cleanBlockId)
        val surface = reg.renderSurface(surfaceId, payload) ?: return null
        return FeedItem.Custom(
            id = itemId,
            root = surface.root,
            surfaceId = surfaceId,
        )
    }
}

internal class BuiltEchoRuntime(
    val info: ExtensionInfo,
    val capabilities: Set<Capability>,
    val settingsSchema: List<SettingSchemaItem>,
    val authMethods: List<AuthMethodSpec>,
    val customActions: List<CustomActionSpec>,
    val trackerScope: TrackerScope?,
    val trackerProgressIntervalMs: Long?,
    val backgroundScope: BackgroundScope?,
    val settingsSnapshot: SettingsSnapshotStore,
    val settingEntries: Map<String, RegisteredSettingEntry<*>>,
    val settingActions: Map<String, suspend () -> Unit>,
    val settingChangeListeners: List<suspend (String, String?) -> Unit>,
    val networkImpl: MutableEchoNetwork,
    val onStartHooks: List<suspend () -> Unit>,
    val onStopHooks: List<suspend () -> Unit>,
    val onSelectedHooks: List<suspend () -> Unit>,
    val homeReg: BoundFeed<Unit>?,
    val libraryReg: BoundFeed<Unit>?,
    val searchReg: SearchBinding?,
    val feedsReg: BoundFeed<FeedRef>?,
    val trackReg: TrackBinding?,
    val albumReg: AlbumBinding?,
    val artistReg: ArtistBinding?,
    val playlistReg: PlaylistBinding?,
    val radioReg: RadioBinding?,
    val actionsReg: ActionsRegistrar?,
    val authReg: AuthRegistrar?,
    val lyricsReg: LyricsRegistrar?,
    val trackerReg: TrackerRegistrar?,
    val backgroundReg: BackgroundRegistrar?,
    val backgroundEventsOpener: (suspend () -> ExtensionEventReader)?,
    val linkResolver: (suspend (String) -> DeepLinkTarget?)?,
    val imageLoader: (suspend (String) -> ImageSource?)?,
    val uiReg: DeclarativeUiRegistrar?,
    val playerReg: EchoPlayerEngineBinding?,
    val cliReg: CliRegistrar?,
    val cliCommands: List<CliCommandSpec>,
    val maxWorkers: Int,
)

internal class EchoRuntimeBuilder private constructor(
    private val services: EchoHostServices,
    private val networkImpl: MutableEchoNetwork,
    private val boundServices: BoundEchoServices,
    private val extraCapabilities: Set<Capability>,
) : EchoScope, EchoServices by boundServices {
    constructor(
        services: EchoHostServices,
        extraCapabilities: Set<Capability>,
    ) : this(
        services = services,
        networkImpl = MutableEchoNetwork(services.initialNetworkState),
        extraCapabilities = extraCapabilities,
    )

    private constructor(
        services: EchoHostServices,
        networkImpl: MutableEchoNetwork,
        extraCapabilities: Set<Capability>,
    ) : this(
        services = services,
        networkImpl = networkImpl,
        boundServices = BoundEchoServices(services, networkImpl),
        extraCapabilities = extraCapabilities,
    )

    private val snapshot = SettingsSnapshotStore(services.initialSettings)
    private val settingEntries = linkedMapOf<String, RegisteredSettingEntry<*>>()
    private val settingActions = linkedMapOf<String, suspend () -> Unit>()
    private val settingValueKeys = linkedSetOf<String>()
    private val settingContainerKeys = linkedSetOf<String>()
    private val settingChangeListeners = mutableListOf<suspend (String, String?) -> Unit>()
    private val schemaItems = mutableListOf<SettingSchemaItem>()
    private val dslErrors = mutableListOf<String>()
    private val extensionId = services.info.id
    private val uiRegistrar = DeclarativeUiRegistrar(boundServices, dslErrors)
    private val settingsRegistrar = SettingsRegistrar(
        services = boundServices,
        snapshot = snapshot,
        entries = settingEntries,
        actions = settingActions,
        valueKeys = settingValueKeys,
        containerKeys = settingContainerKeys,
        onAnyChange = settingChangeListeners,
        writeSetting = services.writeSetting,
        schemaTarget = schemaItems,
        uiRegistrar = uiRegistrar,
        dslErrors = dslErrors,
    )

    init {
        boundServices.uiRegistrarProvider = { uiRegistrar }
    }

    private val onStartHooks = mutableListOf<suspend () -> Unit>()
    private val onStopHooks = mutableListOf<suspend () -> Unit>()
    private val onSelectedHooks = mutableListOf<suspend () -> Unit>()

    private var homeReg: BoundFeed<Unit>? = null
    private var libraryReg: BoundFeed<Unit>? = null
    private var searchReg: SearchBinding? = null
    private var feedsReg: BoundFeed<FeedRef>? = null
    private var trackReg: TrackBinding? = null
    private var albumReg: AlbumBinding? = null
    private var artistReg: ArtistBinding? = null
    private var playlistReg: PlaylistBinding? = null
    private var radioReg: RadioBinding? = null
    private var actionsReg: ActionsRegistrar? = null
    private var authReg: AuthRegistrar? = null
    private var lyricsReg: LyricsRegistrar? = null
    private var trackerReg: TrackerRegistrar? = null
    private var backgroundReg: BackgroundRegistrar? = null
    private var backgroundEventsOpener: (suspend () -> ExtensionEventReader)? = null
    private var linkReg: LinksRegistrar? = null
    private var imagesReg: ImagesRegistrar? = null
    private var playerReg: EchoPlayerEngineBinding? = null
    private var cliReg: CliRegistrar? = null

    override val settings: SettingsScope = settingsRegistrar
    override var workers: Int = 1

    override fun onStart(block: suspend () -> Unit) {
        onStartHooks += block
    }

    override fun onStop(block: suspend () -> Unit) {
        onStopHooks += block
    }

    override fun onSelected(block: suspend () -> Unit) {
        onSelectedHooks += block
    }

    override fun home(block: FeedFeatureScope.() -> Unit) {
        val reg = FeedFeatureRegistrar(boundServices, "home").apply(block)
        homeReg = reg.build(dslErrors)
    }

    override fun library(block: FeedFeatureScope.() -> Unit) {
        val reg = FeedFeatureRegistrar(boundServices, "library").apply(block)
        libraryReg = reg.build(dslErrors)
    }

    override fun search(block: SearchFeatureScope.() -> Unit) {
        val reg = SearchRegistrar(
            services = boundServices,
            extensionId = extensionId,
            dslErrors = dslErrors,
            suggestionsLoader = searchReg?.suggestionsLoader,
            deleteSuggestionHandler = searchReg?.deleteSuggestionHandler,
        ).apply(block)
        searchReg = reg.build()
    }

    override fun feeds(block: DynamicFeedsScope.() -> Unit) {
        val reg = DynamicFeedsRegistrar(boundServices, extensionId).apply(block)
        feedsReg = reg.build(dslErrors)
    }

    override fun tracks(block: TrackFeatureScope.() -> Unit) {
        val reg = TrackRegistrar(boundServices, extensionId).apply(block)
        trackReg = reg.build(dslErrors)
    }

    override fun albums(block: AlbumFeatureScope.() -> Unit) {
        val reg = AlbumRegistrar(boundServices, extensionId).apply(block)
        albumReg = reg.build(dslErrors)
    }

    override fun artists(block: ArtistFeatureScope.() -> Unit) {
        val reg = ArtistRegistrar(boundServices, extensionId).apply(block)
        artistReg = reg.build(dslErrors)
    }

    override fun playlists(block: PlaylistFeatureScope.() -> Unit) {
        val reg = PlaylistRegistrar(boundServices, extensionId).apply(block)
        playlistReg = reg.build(dslErrors)
    }

    override fun radio(block: RadioFeatureScope.() -> Unit) {
        val reg = RadioRegistrar(boundServices).apply(block)
        radioReg = reg.build(dslErrors)
    }

    override fun actions(block: ActionsFeatureScope.() -> Unit) {
        val reg = actionsReg ?: ActionsRegistrar(boundServices, dslErrors).also { actionsReg = it }
        reg.apply(block)
    }

    override fun auth(block: AuthFeatureScope.() -> Unit) {
        val reg = authReg ?: AuthRegistrar(boundServices, dslErrors).also { authReg = it }
        reg.apply(block)
    }

    override fun lyrics(block: LyricsFeatureScope.() -> Unit) {
        val reg = lyricsReg ?: LyricsRegistrar(boundServices, dslErrors).also { lyricsReg = it }
        reg.apply(block)
    }

    override fun tracker(block: TrackerFeatureScope.() -> Unit) {
        val reg = trackerReg ?: TrackerRegistrar(boundServices, dslErrors).also { trackerReg = it }
        reg.apply(block)
    }

    override fun background(block: BackgroundFeatureScope.() -> Unit) {
        val reg = backgroundReg ?: BackgroundRegistrar(boundServices, dslErrors).also { backgroundReg = it }
        reg.apply(block)
    }

    override fun backgroundEvents(open: suspend () -> ExtensionEventReader) {
        backgroundEventsOpener = open
    }

    override fun links(block: LinksFeatureScope.() -> Unit) {
        val reg = linkReg ?: LinksRegistrar(boundServices, dslErrors).also { linkReg = it }
        reg.apply(block)
    }

    override fun images(block: ImagesFeatureScope.() -> Unit) {
        val reg = imagesReg ?: ImagesRegistrar(boundServices, dslErrors).also { imagesReg = it }
        reg.apply(block)
    }

    override fun ui(block: EchoUiScope.() -> Unit) {
        uiRegistrar.apply(block)
    }

    override fun player(id: String, name: String, block: EchoPlayerEngineScope.() -> Unit) {
        val reg = EchoPlayerEngineRegistrar(boundServices, id, name).apply(block)
        playerReg = reg.build(dslErrors)
    }

    override fun cli(block: CliFeatureScope.() -> Unit) {
        val reg = cliReg ?: CliRegistrar(boundServices, services.cliSession, dslErrors).also { cliReg = it }
        reg.apply(block)
    }

    fun build(configure: EchoScope.() -> Unit): BuiltEchoRuntime {
        this.configure()
        if (workers !in 1..4) {
            dslErrors += "workers must be in 1..4 (got $workers)"
        }
        lyricsReg?.validate()
        trackerReg?.validate()
        backgroundReg?.validate()
        linkReg?.validate()
        imagesReg?.validate()
        if (dslErrors.isNotEmpty()) {
            throw EchoDslException(extensionId, dslErrors.toList())
        }
        return BuiltEchoRuntime(
            info = services.info,
            capabilities = inferCapabilities(),
            settingsSchema = schemaItems.toList(),
            authMethods = authReg?.methods?.values?.map { it.spec }.orEmpty(),
            customActions = actionsReg?.customHandlers?.values?.map { it.first }.orEmpty(),
            trackerScope = trackerReg?.scope,
            trackerProgressIntervalMs = trackerReg?.progressIntervalMs,
            backgroundScope = backgroundReg?.scope,
            settingsSnapshot = snapshot,
            settingEntries = settingEntries.toMap(),
            settingActions = settingActions.toMap(),
            settingChangeListeners = settingChangeListeners.toList(),
            networkImpl = networkImpl,
            onStartHooks = onStartHooks.toList(),
            onStopHooks = onStopHooks.toList(),
            onSelectedHooks = onSelectedHooks.toList(),
            homeReg = homeReg,
            libraryReg = libraryReg,
            searchReg = searchReg,
            feedsReg = feedsReg,
            trackReg = trackReg,
            albumReg = albumReg,
            artistReg = artistReg,
            playlistReg = playlistReg,
            radioReg = radioReg,
            actionsReg = actionsReg,
            authReg = authReg,
            lyricsReg = lyricsReg,
            trackerReg = trackerReg,
            backgroundReg = backgroundReg,
            backgroundEventsOpener = backgroundEventsOpener,
            linkResolver = linkReg?.resolver,
            imageLoader = imagesReg?.loader,
            uiReg = uiRegistrar.takeIf { it.hasAnySurface },
            playerReg = playerReg,
            cliReg = cliReg,
            cliCommands = cliReg?.specs.orEmpty(),
            maxWorkers = workers,
        )
    }

    private fun inferCapabilities(): Set<Capability> {
        val inferred = linkedSetOf<Capability>()
        inferred += extraCapabilities
        addFeedCapabilities(inferred)
        addMediaCapabilities(inferred)
        addServiceCapabilities(inferred)
        return inferred.toSet()
    }

    private fun addFeedCapabilities(inferred: MutableSet<Capability>) {
        if (homeReg != null) inferred += Capability.HomeFeed
        if (libraryReg != null) inferred += Capability.LibraryFeed
        searchReg?.let {
            inferred += Capability.SearchFeed
            if (it.suggestionsLoader != null) inferred += Capability.QuickSearch
        }
        if (feedsReg != null) inferred += Capability.DynamicFeeds
    }

    private fun addMediaCapabilities(inferred: MutableSet<Capability>) {
        trackReg?.let {
            inferred += Capability.TrackLoad
            if (it.streamHandler != null) inferred += Capability.TrackStream
            if (it.chaptersHandler != null) inferred += Capability.TrackChapters
            if (it.feed != null) inferred += Capability.TrackFeed
        }
        albumReg?.let {
            inferred += Capability.AlbumLoad
            inferred += Capability.AlbumTracks
            if (it.feed != null) inferred += Capability.AlbumFeed
        }
        if (artistReg != null) {
            inferred += Capability.ArtistLoad
            inferred += Capability.ArtistFeed
        }
        playlistReg?.let { addPlaylistCapabilities(it, inferred) }
        if (radioReg != null) inferred += Capability.Radio
    }

    private fun addPlaylistCapabilities(
        playlist: PlaylistBinding,
        inferred: MutableSet<Capability>,
    ) {
        inferred += Capability.PlaylistLoad
        inferred += Capability.PlaylistTracks
        if (playlist.feed != null) inferred += Capability.PlaylistFeed
        val edit = playlist.editRegistrar ?: return
        if (edit.hasAnyEditHandler()) inferred += Capability.PlaylistEdit
        if (edit.editCoverHandler != null) inferred += Capability.PlaylistEditCover
        if (edit.editPrivacyHandler != null) inferred += Capability.PlaylistEditPrivacy
    }

    private fun addServiceCapabilities(inferred: MutableSet<Capability>) {
        actionsReg?.let {
            if (it.like?.setHandler != null) inferred += Capability.Like
            if (it.save?.setHandler != null) inferred += Capability.Save
            if (it.follow?.setHandler != null) inferred += Capability.Follow
            if (it.hide?.setHandler != null) inferred += Capability.Hide
            if (it.shareResolver != null) inferred += Capability.Share
            if (it.customHandlers.isNotEmpty()) inferred += Capability.CustomActions
        }
        if (authReg?.methods?.isNotEmpty() == true) inferred += Capability.Auth
        lyricsReg?.let {
            if (it.forTrackHandler != null) inferred += Capability.LyricsForTrack
            if (it.searchHandler != null) inferred += Capability.LyricsSearch
        }
        trackerReg?.let {
            if (it.hasPlaybackHandler) inferred += Capability.Tracker
            if (it.hasMarkHandler) inferred += Capability.TrackerMark
        }
        if (backgroundReg?.forTrackHandler != null) inferred += Capability.Background
        if (backgroundEventsOpener != null) inferred += Capability.BackgroundEvents
        if (linkReg?.resolver != null) inferred += Capability.DeepLink
        if (imagesReg?.loader != null) inferred += Capability.CustomImage
        if (playerReg != null) inferred += Capability.PlayerEngine
        if (cliReg?.hasCommands == true) inferred += Capability.Cli
    }
}

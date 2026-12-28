package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.ExtensionEventReader
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.TrackerScope
import io.ktor.client.HttpClient

import kotlin.concurrent.Volatile

internal class MutableEchoNetwork(@Volatile override var state: NetworkState) : EchoNetwork

internal class BuiltEchoRuntime<out F : FeedItem>(
    val info: ExtensionInfo,
    val capabilities: Set<Capability>,
    val settingsSchema: List<SettingSchemaItem>,
    val authMethods: List<AuthMethodSpec>,
    val customActions: List<CustomActionSpec>,
    val trackerScope: TrackerScope?,
    val trackerProgressIntervalMs: Long?,
    val settingsSnapshot: SettingsSnapshotStore,
    val settingEntries: Map<String, RegisteredSettingEntry<*>>,
    val settingActions: Map<String, suspend () -> Unit>,
    val settingChangeListeners: List<suspend (String, String?) -> Unit>,
    val networkImpl: MutableEchoNetwork,
    val onStartHooks: List<suspend () -> Unit>,
    val onStopHooks: List<suspend () -> Unit>,
    val onSelectedHooks: List<suspend () -> Unit>,
    val homeReg: BoundFeed<Unit, F>?,
    val libraryReg: BoundFeed<Unit, F>?,
    val searchReg: SearchBinding<F>?,
    val feedsReg: BoundFeed<FeedRef, F>?,
    val trackReg: TrackBinding<F>?,
    val albumReg: AlbumBinding<F>?,
    val artistReg: ArtistBinding<F>?,
    val playlistReg: PlaylistBinding<F>?,
    val radioReg: RadioBinding?,
    val actionsReg: ActionsRegistrar?,
    val authReg: AuthRegistrar?,
    val lyricsReg: LyricsRegistrar?,
    val trackerReg: TrackerRegistrar?,
    val eventStreamOpener: (suspend () -> ExtensionEventReader)?,
    val linkResolver: (suspend (String) -> DeepLinkTarget?)?,
)

internal fun <A, F : FeedItem> FeedScope<F>.bindFeed(
    arg: A,
    tabsLoader: suspend (A) -> List<Tab>,
    pageLoader: suspend (A, Tab?, String?) -> FeedPage<F>,
) {
    tabs { tabsLoader(arg) }
    page { tab, cursor -> pageLoader(arg, tab, cursor) }
}

internal fun <A, F : FeedItem> FeedScope<F>.bindValidatedFeed(
    arg: A,
    tabsLoader: suspend (A) -> List<Tab>,
    pageLoader: suspend (A, Tab?, String?) -> FeedPage<FeedItem>,
    validateFeedItem: (FeedItem) -> F,
) {
    tabs { tabsLoader(arg) }
    page { tab, cursor ->
        val page = pageLoader(arg, tab, cursor)
        FeedPage(
            items = page.items.map(validateFeedItem),
            nextCursor = page.nextCursor,
            tabs = page.tabs,
            buttons = page.buttons,
            background = page.background,
        )
    }
}

internal class EchoRuntimeBuilder<F : FeedItem>(
    private val services: EchoHostServices,
    private val extraCapabilities: Set<Capability>,
    private val validateFeedItem: (FeedItem) -> F,
) : EchoScope<F> {
    private val snapshot = SettingsSnapshotStore(services.initialSettings)
    private val settingEntries = linkedMapOf<String, RegisteredSettingEntry<*>>()
    private val settingActions = linkedMapOf<String, suspend () -> Unit>()
    private val settingKeys = linkedSetOf<String>()
    private val settingChangeListeners = mutableListOf<suspend (String, String?) -> Unit>()
    private val schemaItems = mutableListOf<SettingSchemaItem>()
    private val dslErrors = mutableListOf<String>()
    private val extensionId = services.info.id
    private val settingsRegistrar = SettingsRegistrar(
        snapshot = snapshot,
        entries = settingEntries,
        actions = settingActions,
        allKeys = settingKeys,
        onAnyChange = settingChangeListeners,
        writeSetting = services.writeSetting,
        schemaTarget = schemaItems,
        dslErrors = dslErrors,
    )
    private val networkImpl = MutableEchoNetwork(services.initialNetworkState)

    private val onStartHooks = mutableListOf<suspend () -> Unit>()
    private val onStopHooks = mutableListOf<suspend () -> Unit>()
    private val onSelectedHooks = mutableListOf<suspend () -> Unit>()

    private var homeReg: BoundFeed<Unit, F>? = null
    private var libraryReg: BoundFeed<Unit, F>? = null
    private var searchReg: SearchBinding<F>? = null
    private var feedsReg: BoundFeed<FeedRef, F>? = null
    private var trackReg: TrackBinding<F>? = null
    private var albumReg: AlbumBinding<F>? = null
    private var artistReg: ArtistBinding<F>? = null
    private var playlistReg: PlaylistBinding<F>? = null
    private var radioReg: RadioBinding? = null
    private var actionsReg: ActionsRegistrar? = null
    private var authReg: AuthRegistrar? = null
    private var lyricsReg: LyricsRegistrar? = null
    private var trackerReg: TrackerRegistrar? = null
    private var eventStreamOpener: (suspend () -> ExtensionEventReader)? = null
    private var linkReg: LinksRegistrar? = null

    override val info: ExtensionInfo = services.info
    override val http: HttpClient = services.http
    override val settings: SettingsScope = settingsRegistrar
    override val storage: EchoStorage = services.storage
    override val credentials: EchoCredentials = services.credentials
    override val messages: EchoMessages = services.messages
    override val webView: EchoWebView = services.webView
    override val extensions: EchoExtensions = services.extensions
    override val network: EchoNetwork = networkImpl
    override val log: EchoLogger = services.log
    override val events: EchoEventEmitter = services.events
    override val packageStorage: EchoStorage? = services.packageStorage
    override val packageCredentials: EchoCredentials? = services.packageCredentials

    override fun onStart(block: suspend () -> Unit) {
        onStartHooks += block
    }

    override fun onStop(block: suspend () -> Unit) {
        onStopHooks += block
    }

    override fun onSelected(block: suspend () -> Unit) {
        onSelectedHooks += block
    }

    override fun home(block: FeedFeatureScope<F>.() -> Unit) {
        val reg = FeedFeatureRegistrar<F>("home").apply(block)
        homeReg = reg.build(dslErrors)
    }

    override fun library(block: FeedFeatureScope<F>.() -> Unit) {
        val reg = FeedFeatureRegistrar<F>("library").apply(block)
        libraryReg = reg.build(dslErrors)
    }

    override fun search(block: SearchFeatureScope<F>.() -> Unit) {
        val reg = SearchRegistrar<F>(
            extensionId = extensionId,
            dslErrors = dslErrors,
            suggestionsLoader = searchReg?.suggestionsLoader,
            deleteSuggestionHandler = searchReg?.deleteSuggestionHandler,
        ).apply(block)
        searchReg = reg.build()
    }

    override fun feeds(block: DynamicFeedsScope<F>.() -> Unit) {
        val reg = DynamicFeedsRegistrar<F>(extensionId).apply(block)
        feedsReg = reg.build(dslErrors)
    }

    override fun tracks(block: TrackFeatureScope<F>.() -> Unit) {
        val reg = TrackRegistrar<F>(extensionId).apply(block)
        trackReg = reg.build(dslErrors)
    }

    override fun tracks(handler: TrackHandler) {
        val validator = validateFeedItem
        tracks {
            load(handler::load)
            if (handler is TrackStreamHandler) {
                stream(handler::stream)
            }
            if (handler is TrackChaptersHandler) {
                chapters(handler::chapters)
            }
            if (handler is TrackFeedHandler<*>) {
                feed { track -> bindValidatedFeed(track, handler::feedTabs, handler::feed, validator) }
            }
        }
    }

    override fun albums(block: AlbumFeatureScope<F>.() -> Unit) {
        val reg = AlbumRegistrar<F>(extensionId).apply(block)
        albumReg = reg.build(dslErrors)
    }

    override fun albums(handler: AlbumHandler) {
        val validator = validateFeedItem
        albums {
            load(handler::load)
            tracks(handler::tracks)
            if (handler is AlbumFeedHandler<*>) {
                feed { album -> bindValidatedFeed(album, handler::feedTabs, handler::feed, validator) }
            }
        }
    }

    override fun artists(block: ArtistFeatureScope<F>.() -> Unit) {
        val reg = ArtistRegistrar<F>(extensionId).apply(block)
        artistReg = reg.build(dslErrors)
    }

    override fun artists(handler: ArtistHandler<F>) {
        artists {
            load(handler::load)
            feed { artist -> bindFeed(artist, handler::feedTabs, handler::feed) }
        }
    }

    override fun playlists(block: PlaylistFeatureScope<F>.() -> Unit) {
        val reg = PlaylistRegistrar<F>(extensionId).apply(block)
        playlistReg = reg.build(dslErrors)
    }

    override fun playlists(handler: PlaylistHandler) {
        val validator = validateFeedItem
        playlists {
            load(handler::load)
            tracks(handler::tracks)
            if (handler is PlaylistFeedHandler<*>) {
                feed { playlist -> bindValidatedFeed(playlist, handler::feedTabs, handler::feed, validator) }
            }
        }
    }

    override fun radio(block: RadioFeatureScope.() -> Unit) {
        val reg = RadioRegistrar().apply(block)
        radioReg = reg.build(dslErrors)
    }

    override fun radio(handler: RadioHandler) {
        radio {
            from(handler::from)
            tracks(handler::tracks)
        }
    }

    override fun actions(block: ActionsFeatureScope.() -> Unit) {
        val reg = actionsReg ?: ActionsRegistrar(dslErrors).also { actionsReg = it }
        reg.apply(block)
    }

    override fun auth(block: AuthFeatureScope.() -> Unit) {
        val reg = authReg ?: AuthRegistrar(dslErrors).also { authReg = it }
        reg.apply(block)
    }

    override fun lyrics(block: LyricsFeatureScope.() -> Unit) {
        val reg = lyricsReg ?: LyricsRegistrar(dslErrors).also { lyricsReg = it }
        reg.apply(block)
    }

    override fun lyrics(handler: LyricsHandler) {
        lyrics {
            if (handler is LyricsForTrackHandler) {
                forTrack(handler::forTrack)
            }
            if (handler is LyricsSearchHandler) {
                search(handler::search)
            }
            if (handler is LyricsLoadHandler) {
                load(handler::load)
            }
        }
    }

    override fun tracker(block: TrackerFeatureScope.() -> Unit) {
        val reg = trackerReg ?: TrackerRegistrar(dslErrors).also { trackerReg = it }
        reg.apply(block)
    }

    override fun tracker(handler: TrackerHandler) {
        tracker {
            scope = handler.scope
            if (handler is TrackerPlaybackHandler) {
                onTrackChanged(handler::onTrackChanged)
                onPlayingChanged(handler::onPlayingChanged)
                onSeek(handler::onSeek)
                handler.progressIntervalMs?.let { interval ->
                    onProgress(interval, handler::onProgress)
                }
            }
            if (handler is TrackerMarkHandler) {
                mark {
                    thresholdMs(handler::markThresholdMs)
                    handle(handler::mark)
                }
            }
        }
    }

    override fun eventStream(open: suspend () -> ExtensionEventReader) {
        eventStreamOpener = open
    }

    override fun links(block: LinksFeatureScope.() -> Unit) {
        val reg = linkReg ?: LinksRegistrar(dslErrors).also { linkReg = it }
        reg.apply(block)
    }

    override fun links(handler: LinkHandler) {
        links {
            resolve(handler::resolve)
        }
    }

    fun build(configure: EchoScope<F>.() -> Unit): BuiltEchoRuntime<F> {
        this.configure()
        lyricsReg?.validate()
        trackerReg?.validate()
        linkReg?.validate()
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
            eventStreamOpener = eventStreamOpener,
            linkResolver = linkReg?.resolver,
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
        playlist: PlaylistBinding<F>,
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
        if (eventStreamOpener != null) inferred += Capability.EventStream
        if (linkReg?.resolver != null) inferred += Capability.DeepLink
    }
}

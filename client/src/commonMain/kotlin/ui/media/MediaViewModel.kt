package dev.brahmkshatriya.echo.app.ui.media

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.extensions.EchoExtensionHandle
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.storage.FeedCacheKey
import dev.brahmkshatriya.echo.app.storage.FeedCacheScope
import dev.brahmkshatriya.echo.app.storage.storageKind
import dev.brahmkshatriya.echo.app.ui.SavedFeedControls
import dev.brahmkshatriya.echo.app.ui.UiSessionStore
import dev.brahmkshatriya.echo.app.ui.feed.FeedCacheBinding
import dev.brahmkshatriya.echo.app.ui.feed.FeedController
import dev.brahmkshatriya.echo.app.ui.feed.FeedDataSource
import dev.brahmkshatriya.echo.app.ui.feed.FeedErrorState
import dev.brahmkshatriya.echo.app.ui.feed.FeedFilterSortSelection
import dev.brahmkshatriya.echo.app.ui.feed.FeedUiState
import dev.brahmkshatriya.echo.app.ui.feed.HandleFeedDataSource
import dev.brahmkshatriya.echo.app.ui.feed.MediaActionsController
import dev.brahmkshatriya.echo.app.ui.feed.classifyFeedError
import dev.brahmkshatriya.echo.app.ui.feed.hydrateMediaItemFromHandle
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilter
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedSearch
import dev.brahmkshatriya.echo.models.FeedSort
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.SectionLayout
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.extractTracks
import dev.brahmkshatriya.echo.models.toSection
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val MediaTracksDefaultButtons = FeedButtons(
    search = FeedSearch.Local,
    sort = FeedSort.Local,
    filter = FeedFilter.Local,
    showPlayAndShuffle = true,
)

internal val MediaRelatedDefaultButtons = FeedButtons(
    search = FeedSearch.Local,
    sort = FeedSort.Local,
    filter = FeedFilter.Local,
    showPlayAndShuffle = false,
)

internal val TrackContextStaticButtons = FeedButtons.None

@Immutable
internal data class MediaUiState(
    val item: MediaItem,
    val isLoadingDetails: Boolean = false,
    val isRefreshing: Boolean = false,
    val detailsError: FeedErrorState? = null,
    val isLiked: Boolean? = null,
    val isSaved: Boolean? = null,
    val isFollowing: Boolean? = null,
    val followerCount: Long? = null,
    val isHidden: Boolean? = null,
    val pendingActions: Set<ItemAction> = emptySet(),
    val supportsLike: Boolean = false,
    val supportsSave: Boolean = false,
    val supportsFollow: Boolean = false,
    val supportsHide: Boolean = false,
    val supportsRadio: Boolean = false,
    val supportsShare: Boolean = false,
    val hasTracksSection: Boolean = false,
    val hasRelatedSection: Boolean = false,
    val isStartingPlay: Boolean = false,
    val isStartingShuffle: Boolean = false,
) {
    val isStartingPlayback: Boolean
        get() = isStartingPlay || isStartingShuffle
}

internal class MediaViewModel(
    private val extensionComponent: ExtensionComponent,
    private val extensionId: String,
    initialItem: MediaItem,
    private val initiallyLoaded: Boolean,
    private val uiSessionStore: UiSessionStore? = null,
) : ViewModel() {
    private val tracksControlsKey = "media-tracks:$extensionId:${initialItem.storageKind()}:${initialItem.id}"
    private val relatedControlsKey = "media-related:$extensionId:${initialItem.storageKind()}:${initialItem.id}"
    private var pageState by mutableStateOf(MediaUiState(item = initialItem))
    private var playbackJob: Job? = null
    private var playbackGeneration: Long = 0L
    private val actionsController = MediaActionsController(
        extensionComponent = extensionComponent,
        extensionId = extensionId,
        launchAction = { block -> viewModelScope.launch(block = block) },
    )

    val uiState: MediaUiState by derivedStateOf {
        val actions = actionsController.state
        pageState.copy(
            isLiked = actions.isLiked,
            isSaved = actions.isSaved,
            isFollowing = actions.isFollowing,
            followerCount = actions.followerCount,
            isHidden = actions.isHidden,
            pendingActions = actions.pendingActions,
        )
    }

    private val recordFeedCrash: (Throwable, FeedErrorState) -> Unit = { err, classified ->
        extensionComponent.recordReportedError(
            error = err,
            fallbackTitle = classified.title,
            header = "Media Error",
            kind = CrashLogKind.FeedError,
            extensionId = extensionId,
            details = classified.details,
            skipPassiveNetworkAndAuth = true,
        )
    }

    val tracksController = FeedController(
        viewModelScope,
        initialButtons = MediaTracksDefaultButtons,
        onLoadError = recordFeedCrash,
    )
    val relatedController = FeedController(
        viewModelScope,
        initialButtons = MediaRelatedDefaultButtons,
        onLoadError = recordFeedCrash,
    )

    val tracksState: FeedUiState get() = tracksController.state
    val relatedState: FeedUiState get() = relatedController.state

    private var boundHandle: EchoExtensionHandle? = null
    private var loadJob: Job? = null

    init {
        load(forceReloadItem = !initiallyLoaded, isRefresh = false)
        observeExtensionReadiness()
        observeAccountInvalidations()
        observeChildControlsPersistence()
    }

    private fun observeChildControlsPersistence() {
        val store = uiSessionStore ?: return
        viewModelScope.launch {
            snapshotFlow {
                val tracks = if (tracksController.state.isInitialLoading && tracksController.state.rawItems.isEmpty()) {
                    null
                } else {
                    tracksController.exportControls()
                }
                val related = if (relatedController.state.isInitialLoading && relatedController.state.rawItems.isEmpty()) {
                    null
                } else {
                    relatedController.exportControls()
                }
                tracks to related
            }
                .distinctUntilChanged()
                .collect { pair ->
                    pair.first?.let { store.updateFeedControls(tracksControlsKey, it) }
                    pair.second?.let { store.updateFeedControls(relatedControlsKey, it) }
                }
        }
    }

    private fun observeExtensionReadiness() {
        viewModelScope.launch {
            snapshotFlow { extensionComponent.get(extensionId)?.handle to extensionComponent.isDiscovering }
                .collect { [handle, isDiscovering] ->
                    handleExtensionReadinessChange(handle, isDiscovering)
                }
        }
    }

    private fun handleExtensionReadinessChange(
        handle: EchoExtensionHandle?,
        isDiscovering: Boolean,
    ) {
        if (handle != null && handle !== boundHandle) {
            load(
                forceReloadItem = !initiallyLoaded || pageState.detailsError != null,
                isRefresh = false,
            )
            return
        }
        if (handle == null && !isDiscovering && boundHandle == null && pageState.detailsError == null) {
            pageState = pageState.copy(
                isLoadingDetails = false,
                isRefreshing = false,
                detailsError = FeedErrorState(
                    title = "Extension unavailable",
                    details = "Extension '$extensionId' is not loaded.",
                ),
            )
        }
    }

    private fun observeAccountInvalidations() {
        viewModelScope.launch {
            extensionComponent.feedSignals.collect(::handleFeedSignal)
        }
    }

    private fun handleFeedSignal(signal: ExtensionComponent.AccountFeedSignal) {
        if (signal.extensionId != extensionId) return
        when (signal) {
            is ExtensionComponent.AccountFeedSignal.Switching -> {
                loadJob?.cancel()
                actionsController.invalidateForAccountSwitch()
                tracksController.suspendForReload()
                relatedController.suspendForReload()
                pageState = pageState.copy(detailsError = null)
            }
            is ExtensionComponent.AccountFeedSignal.Invalidated -> {
                val current = pageState.item
                val isFullInvalidation = signal.scope == ExtensionEvent.FeedInvalidated.Scope.All
                val affectsMedia = isFullInvalidation ||
                    (signal.scope == ExtensionEvent.FeedInvalidated.Scope.MediaItem &&
                        (signal.feedId == null || signal.feedId == current.id))
                if (!affectsMedia) return
                load(
                    forceReloadItem = true,
                    isRefresh = false,
                    bypassDetailsCache = true,
                    resetActionStates = isFullInvalidation,
                )
            }
        }
    }

    fun refresh() {
        load(forceReloadItem = true, isRefresh = true)
    }

    private fun load(
        forceReloadItem: Boolean,
        isRefresh: Boolean,
        bypassDetailsCache: Boolean = isRefresh,
        resetActionStates: Boolean = false,
    ) {
        loadJob?.cancel()
        val gen = actionsController.nextGeneration()
        val handle = extensionComponent.get(extensionId)?.handle
        if (handle == null) {
            boundHandle = null
            if (extensionComponent.isDiscovering) {
                preloadMediaFromCache(pageState.item, gen)
            } else {
                pageState = pageState.copy(
                    isLoadingDetails = false,
                    isRefreshing = false,
                    detailsError = FeedErrorState(
                        title = "Extension unavailable",
                        details = "Extension '$extensionId' is not loaded.",
                    ),
                )
            }
            return
        }
        boundHandle = handle
        if (resetActionStates) {
            actionsController.clearStates()
        }

        val currentItem = pageState.item
        pageState = applyCapabilityFlags(pageState, currentItem, handle.capabilities).copy(
            isLoadingDetails = forceReloadItem && !isRefresh,
            isRefreshing = isRefresh,
            detailsError = null,
        )

        loadJob = viewModelScope.launch {
            val resolvedItem = hydrateItem(handle, currentItem, forceReloadItem, bypassDetailsCache, gen)
            if (gen != actionsController.generation) return@launch
            pageState = applyCapabilityFlags(pageState, resolvedItem, handle.capabilities).copy(
                item = resolvedItem,
                isLoadingDetails = false,
            )
            bindChildFeeds(handle, resolvedItem, isRefresh)
            val snap = pageState
            actionsController.loadActionStates(
                handle = handle,
                supportsLike = snap.supportsLike,
                supportsSave = snap.supportsSave,
                supportsFollow = snap.supportsFollow,
                supportsHide = snap.supportsHide,
                actionableFor = { resolvedItem },
                followCountTarget = when {
                    snap.supportsFollow -> resolvedItem
                    resolvedItem is Artist && Capability.Follow in handle.capabilities -> resolvedItem
                    else -> null
                },
                gen = gen,
                overwriteWithNull = resetActionStates,
            )
            if (gen == actionsController.generation) {
                pageState = pageState.copy(isRefreshing = false)
            }
        }
    }

    private suspend fun hydrateItem(
        handle: EchoExtensionHandle,
        item: MediaItem,
        forceReload: Boolean,
        bypassDetailsCache: Boolean,
        gen: Long,
    ): MediaItem {
        if (!forceReload) return item
        val accountId = extensionComponent.get(extensionId)?.activeAccountId
        val cacheRepo = extensionComponent.database.feedCache
        val cached = if (!bypassDetailsCache) {
            runCatchingNonCancellation {
                cacheRepo.readMediaDetails(extensionId, accountId, item.storageKind(), item.id)
            }.getOrNull()
        } else {
            null
        }
        if (cached != null && gen == actionsController.generation) {
            val cachedItem = applyRequestedPlayedDurationMs(cached.item, item)
            pageState = applyCapabilityFlags(pageState, cachedItem, handle.capabilities).copy(
                item = cachedItem,
                isLoadingDetails = false,
            )
            if (cached.isFresh()) {
                return cachedItem
            }
        }

        val targetForLoad = cached?.item ?: item
        return try {
            val fresh = hydrateMediaItemFromHandle(handle, targetForLoad)
            val resolved = applyRequestedPlayedDurationMs(fresh, item)
            viewModelScope.launch {
                runCatchingNonCancellation { cacheRepo.saveMediaDetails(extensionId, accountId, fresh) }
                runCatchingNonCancellation { extensionComponent.database.history.upsertMediaItem(extensionId, fresh) }
            }
            resolved
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val classified = classifyFeedError(t)
            recordFeedCrash(t, classified)
            if (gen == actionsController.generation && cached == null) {
                pageState = pageState.copy(detailsError = classified)
            }
            applyRequestedPlayedDurationMs(targetForLoad, item)
        }
    }

    private fun applyRequestedPlayedDurationMs(resolved: MediaItem, requested: MediaItem): MediaItem {
        val requestedPlayedMs = (requested as? Track)?.playedDurationMs ?: return resolved
        return if (resolved is Track && resolved.playedDurationMs == null) {
            resolved.copy(playedDurationMs = requestedPlayedMs)
        } else {
            resolved
        }
    }

    private fun bindChildFeeds(
        handle: EchoExtensionHandle,
        item: MediaItem,
        isRefresh: Boolean,
    ) {
        val caps = handle.capabilities
        val mediaFeedId = "${item.storageKind()}:${item.id}"
        val tracksCache = mediaCacheBinding(FeedCacheScope.MediaTracks, mediaFeedId)
        val relatedCache = mediaCacheBinding(FeedCacheScope.MediaRelated, mediaFeedId)
        val savedTracksControls = uiSessionStore?.feedControls(tracksControlsKey)
        val savedRelatedControls = uiSessionStore?.feedControls(relatedControlsKey)
        when (item) {
            is Track -> {
                val contextItems = buildTrackContextFeedItems(item)
                if (contextItems.isNotEmpty()) {
                    tracksController.setStaticItems(contextItems, TrackContextStaticButtons)
                } else {
                    tracksController.clear()
                }
                if (Capability.TrackFeed in caps) {
                    bindOrRefresh(relatedController, TrackFeedDataSource(handle, item), relatedCache, isRefresh, savedRelatedControls)
                } else {
                    relatedController.clear()
                }
            }
            is Album -> {
                if (Capability.AlbumTracks in caps) {
                    val tracksSource = HandleFeedDataSource(
                        handle = handle,
                        defaultButtons = MediaTracksDefaultButtons,
                        pageLoader = { _, cursor -> loadAlbumTracks(item, cursor).mapItems { FeedItem.Media(it) } },
                    )
                    bindOrRefresh(tracksController, tracksSource, tracksCache, isRefresh, savedTracksControls)
                } else {
                    tracksController.clear()
                }
                if (Capability.AlbumFeed in caps) {
                    val relatedSource = HandleFeedDataSource(
                        handle = handle,
                        defaultButtons = MediaRelatedDefaultButtons,
                        tabsLoader = { loadAlbumFeedTabs(item) },
                        pageLoader = { tab, cursor -> loadAlbumFeed(item, tab, cursor) },
                    )
                    bindOrRefresh(relatedController, relatedSource, relatedCache, isRefresh, savedRelatedControls)
                } else {
                    relatedController.clear()
                }
            }
            is Playlist -> {
                if (Capability.PlaylistTracks in caps) {
                    val tracksSource = HandleFeedDataSource(
                        handle = handle,
                        defaultButtons = MediaTracksDefaultButtons,
                        pageLoader = { _, cursor -> loadPlaylistTracks(item, cursor).mapItems { FeedItem.Media(it) } },
                    )
                    bindOrRefresh(tracksController, tracksSource, tracksCache, isRefresh, savedTracksControls)
                } else {
                    tracksController.clear()
                }
                if (Capability.PlaylistFeed in caps) {
                    val relatedSource = HandleFeedDataSource(
                        handle = handle,
                        defaultButtons = MediaRelatedDefaultButtons,
                        tabsLoader = { loadPlaylistFeedTabs(item) },
                        pageLoader = { tab, cursor -> loadPlaylistFeed(item, tab, cursor) },
                    )
                    bindOrRefresh(relatedController, relatedSource, relatedCache, isRefresh, savedRelatedControls)
                } else {
                    relatedController.clear()
                }
            }
            is Artist -> {
                tracksController.clear()
                if (Capability.ArtistFeed in caps) {
                    val relatedSource = HandleFeedDataSource(
                        handle = handle,
                        defaultButtons = MediaRelatedDefaultButtons,
                        tabsLoader = { loadArtistFeedTabs(item) },
                        pageLoader = { tab, cursor -> loadArtistFeed(item, tab, cursor) },
                    )
                    bindOrRefresh(relatedController, relatedSource, relatedCache, isRefresh, savedRelatedControls)
                } else {
                    relatedController.clear()
                }
            }
            is Radio -> {
                if (Capability.Radio in caps) {
                    val tracksSource = HandleFeedDataSource(
                        handle = handle,
                        defaultButtons = MediaTracksDefaultButtons,
                        pageLoader = { _, cursor -> loadRadioTracks(item, cursor).mapItems { FeedItem.Media(it) } },
                    )
                    bindOrRefresh(tracksController, tracksSource, tracksCache, isRefresh, savedTracksControls)
                } else {
                    tracksController.clear()
                }
                relatedController.clear()
            }
        }
    }

    private fun preloadMediaFromCache(item: MediaItem, gen: Long) {
        val mediaFeedId = "${item.storageKind()}:${item.id}"
        val tracksCache = mediaCacheBinding(FeedCacheScope.MediaTracks, mediaFeedId)
        val relatedCache = mediaCacheBinding(FeedCacheScope.MediaRelated, mediaFeedId)
        val savedTracksControls = uiSessionStore?.feedControls(tracksControlsKey)
        val savedRelatedControls = uiSessionStore?.feedControls(relatedControlsKey)
        if (item is Album || item is Playlist || item is Radio) {
            tracksController.preloadFromCache(MediaTracksDefaultButtons, tracksCache, initialControls = savedTracksControls)
        }
        if (item !is Radio) {
            relatedController.preloadFromCache(MediaRelatedDefaultButtons, relatedCache, initialControls = savedRelatedControls)
        }
        loadJob = viewModelScope.launch {
            val accountId = extensionComponent.get(extensionId)?.activeAccountId
            val cached = runCatchingNonCancellation {
                extensionComponent.database.feedCache.readMediaDetails(extensionId, accountId, item.storageKind(), item.id)
            }.getOrNull()
            if (cached != null && gen == actionsController.generation) {
                pageState = pageState.copy(
                    item = applyRequestedPlayedDurationMs(cached.item, item),
                    isLoadingDetails = false,
                    isRefreshing = false,
                    detailsError = null,
                    hasTracksSection = item is Album || item is Playlist || item is Radio,
                    hasRelatedSection = item !is Radio,
                )
            }
        }
    }

    private fun mediaCacheBinding(scope: FeedCacheScope, feedId: String): FeedCacheBinding = FeedCacheBinding(
        repository = extensionComponent.database.feedCache,
        preferences = extensionComponent.database.feedPreferences,
        key = FeedCacheKey.of(
            extensionId = extensionId,
            accountId = extensionComponent.get(extensionId)?.activeAccountId,
            scope = scope,
            feedId = feedId,
        ),
    )

    private fun bindOrRefresh(
        controller: FeedController,
        dataSource: FeedDataSource,
        cache: FeedCacheBinding,
        isRefresh: Boolean,
        initialControls: SavedFeedControls? = null,
    ) {
        if (isRefresh) {
            controller.refreshWithSource(dataSource, cache)
        } else {
            controller.bind(
                dataSource = dataSource,
                preferredTabId = initialControls?.selectedTabId,
                cache = cache,
                initialControls = initialControls,
            )
        }
    }

    fun toggleLike(
        session: PlayerSession,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val item = pageState.item
        actionsController.toggleLike(
            target = item,
            displayTitle = item.title,
            session = session,
            onError = onError,
        )
    }

    fun toggleSave(onError: (Throwable, String, (() -> Unit)?) -> Unit) {
        val item = pageState.item
        actionsController.toggleSave(
            target = item,
            displayTitle = item.title,
            onError = onError,
        )
    }

    fun toggleFollow(onError: (Throwable, String, (() -> Unit)?) -> Unit) {
        val item = pageState.item
        actionsController.toggleFollow(
            target = item,
            displayTitle = item.title,
            onError = onError,
        )
    }

    fun toggleHide(onError: (Throwable, String, (() -> Unit)?) -> Unit) {
        val item = pageState.item
        actionsController.toggleHide(
            target = item,
            displayTitle = item.title,
            onError = onError,
        )
    }

    fun startRadio(
        playbackBridge: ExtensionPlaybackBridge,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val item = pageState.item
        actionsController.startRadio(
            playbackBridge = playbackBridge,
            target = item,
            errorMessage = "Could not start radio for '${item.title}'",
            onError = onError,
        )
    }

    fun fetchShareUrl(
        onUrl: (String) -> Unit,
        onMessage: (String) -> Unit,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val item = pageState.item
        actionsController.fetchShareUrl(
            target = item,
            displayTitle = item.title,
            onUrl = onUrl,
            onMessage = onMessage,
            onError = onError,
        )
    }

    fun playPrimary(
        playbackBridge: ExtensionPlaybackBridge,
        shuffle: Boolean,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val item = pageState.item
        if (item is Track) {
            playbackBridge.playTrack(extensionId, item)
            return
        }
        val mediaSource = QueueSource.Media(extensionId = extensionId, item = item)
        val customTracks = tracksController.state.buttons.customTracks
        if (customTracks != null) {
            launchPrimaryPlaybackJob(
                shuffle = shuffle,
                item = item,
                onError = onError,
                retry = { playPrimary(playbackBridge, shuffle, onError) },
            ) {
                playbackBridge.playFeedTracks(
                    extensionId = extensionId,
                    feed = customTracks,
                    queueTitle = item.title,
                    shuffle = shuffle,
                    activeQuery = tracksController.state.activeCustomQuery,
                    source = mediaSource,
                )
            }
            return
        }
        val loadedTracks = tracksController.state.displayItems.extractTracks()
        if (loadedTracks.isNotEmpty()) {
            if (tracksController.state.nextCursor != null) {
                launchSeededPrimaryPlayback(playbackBridge, item, shuffle, mediaSource, onError)
                return
            }
            playbackBridge.playTracks(
                extensionId = extensionId,
                tracks = loadedTracks,
                startIndex = 0,
                queueTitle = item.title,
                shuffle = shuffle,
                source = mediaSource,
            )
            return
        }
        launchPrimaryPlaybackJob(
            shuffle = shuffle,
            item = item,
            onError = onError,
            retry = { playPrimary(playbackBridge, shuffle, onError) },
        ) {
            playbackBridge.playMediaItem(extensionId, item, shuffle = shuffle)
        }
    }

    private fun launchSeededPrimaryPlayback(
        playbackBridge: ExtensionPlaybackBridge,
        item: MediaItem,
        shuffle: Boolean,
        mediaSource: QueueSource,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val seed = tracksController.createTrackPaginationSeed()
        launchPrimaryPlaybackJob(
            shuffle = shuffle,
            item = item,
            onError = onError,
            retry = { playPrimary(playbackBridge, shuffle, onError) },
        ) {
            playbackBridge.playSeededTracks(
                extensionId = extensionId,
                seed = seed,
                queueTitle = item.title,
                shuffle = shuffle,
                source = mediaSource,
            )
        }
    }

    private fun launchPrimaryPlaybackJob(
        shuffle: Boolean,
        item: MediaItem,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
        retry: () -> Unit,
        action: suspend () -> Result<Unit>,
    ) {
        playbackJob?.cancel()
        val gen = ++playbackGeneration
        pageState = pageState.copy(
            isStartingPlay = !shuffle,
            isStartingShuffle = shuffle,
        )
        playbackJob = viewModelScope.launch {
            val err = try {
                action().exceptionOrNull()
            } finally {
                if (playbackGeneration == gen) {
                    playbackJob = null
                    pageState = pageState.copy(
                        isStartingPlay = false,
                        isStartingShuffle = false,
                    )
                }
            }
            if (err != null && playbackGeneration == gen) {
                onError(err, "Could not play '${item.title}'", retry)
            }
        }
    }

    fun applyTracksFilterSort(selection: FeedFilterSortSelection) = tracksController.applyFilterSort(selection)
    fun applyRelatedFilterSort(selection: FeedFilterSortSelection) = relatedController.applyFilterSort(selection)
    fun selectRelatedTab(tab: Tab) = relatedController.selectTab(tab)
}

internal fun applyCapabilityFlags(
    state: MediaUiState,
    item: MediaItem,
    caps: Set<Capability>,
): MediaUiState {
    val actions = item.actions
    val hasTracks = when (item) {
        is Track -> item.album != null || item.artists.isNotEmpty()
        is Album -> Capability.AlbumTracks in caps
        is Playlist -> Capability.PlaylistTracks in caps
        is Radio -> Capability.Radio in caps
        is Artist -> false
    }
    val hasRelated = when (item) {
        is Track -> Capability.TrackFeed in caps
        is Album -> Capability.AlbumFeed in caps
        is Artist -> Capability.ArtistFeed in caps
        is Playlist -> Capability.PlaylistFeed in caps
        is Radio -> false
    }
    return state.copy(
        supportsLike = Capability.Like in caps && ItemAction.Like in actions,
        supportsSave = Capability.Save in caps && ItemAction.Save in actions,
        supportsFollow = Capability.Follow in caps && ItemAction.Follow in actions,
        supportsHide = Capability.Hide in caps && ItemAction.Hide in actions,
        supportsRadio = Capability.Radio in caps && ItemAction.Radio in actions,
        supportsShare = Capability.Share in caps && ItemAction.Share in actions,
        hasTracksSection = hasTracks,
        hasRelatedSection = hasRelated,
    )
}

internal fun buildTrackContextFeedItems(track: Track): List<FeedItem> = buildList {
    track.album?.let { album ->
        add(FeedItem.Header(id = "track-album-hdr", title = "Album"))
        add(FeedItem.Media(album))
    }
    if (track.artists.isNotEmpty()) {
        add(
            track.artists.toSection(
                id = "track-artists",
                title = if (track.artists.size == 1) "Artist" else "Artists",
                layout = SectionLayout.Horizontal(),
            ),
        )
    }
}

internal class TrackFeedDataSource(
    handle: EchoExtensionHandle,
    track: Track,
) : HandleFeedDataSource(
    handle = handle,
    defaultButtons = MediaRelatedDefaultButtons,
    tabsLoader = { loadTrackFeedTabs(track) },
    pageLoader = { tab, cursor -> loadTrackFeed(track, tab, cursor) },
)

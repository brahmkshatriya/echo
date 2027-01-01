package dev.brahmkshatriya.echo.app.ui.media

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.platform.rememberLinkSharer
import dev.brahmkshatriya.echo.app.ui.BlockDesktopUnmountEffect
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.PageMaskedContainer
import dev.brahmkshatriya.echo.app.ui.components.effectiveCollapsedFraction
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.popFrom
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.rememberInAppLinkOpener
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.reportErrorOrFallback
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.errors.LocalAppErrorReporter
import dev.brahmkshatriya.echo.app.ui.feed.EchoFeedListHost
import dev.brahmkshatriya.echo.app.ui.feed.FeedActions
import dev.brahmkshatriya.echo.app.ui.feed.FeedAutoLoadMoreEffect
import dev.brahmkshatriya.echo.app.ui.feed.FeedErrorCard
import dev.brahmkshatriya.echo.app.ui.feed.FeedFilterSortSheet
import dev.brahmkshatriya.echo.app.ui.feed.FeedListLayoutContext
import dev.brahmkshatriya.echo.app.ui.feed.FeedUiState
import dev.brahmkshatriya.echo.app.ui.feed.ItemMoreBottomSheet
import dev.brahmkshatriya.echo.app.ui.feed.LocalWideCreatorAvatarScope
import dev.brahmkshatriya.echo.app.ui.feed.MoreSheetTarget
import dev.brahmkshatriya.echo.app.ui.feed.WideCreatorAvatarScope
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import dev.brahmkshatriya.echo.app.ui.feed.feedSectionItems
import dev.brahmkshatriya.echo.app.ui.feed.isItemCurrentlyPlaying
import dev.brahmkshatriya.echo.app.ui.feed.playFeedSectionTracks
import dev.brahmkshatriya.echo.app.ui.feed.rememberExtractedCoverPalette
import dev.brahmkshatriya.echo.app.ui.feed.rememberFeedActions
import dev.brahmkshatriya.echo.app.ui.shortcuts.RegisterPageRefreshShortcut
import dev.brahmkshatriya.echo.app.ui.theme.DynamicPageTheme
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.launch

private enum class MediaSortTarget { Tracks, Related }

@Composable
internal fun MediaPage(
    extensionId: String,
    initialItem: MediaItem,
    loaded: Boolean = false,
) {
    val extensionComponent = LocalExtensionComponent.current
    val playback = LocalPlaybackComponent.current
    val playbackBridge = LocalExtensionPlaybackBridge.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val snackbarHostState = LocalSnackbarHostState.current
    val errorReporter = LocalAppErrorReporter.current
    val paneInfo = LocalPaneInfo.current
    val uiScope = rememberCoroutineScope()

    val uiSessionStore = LocalUiSessionStore.current
    val vmKey = "media:$extensionId:${initialItem::class.simpleName}:${initialItem.id}"
    val viewModel = viewModel(key = vmKey) {
        MediaViewModel(extensionComponent, extensionId, initialItem, loaded, uiSessionStore)
    }

    val extension = extensionComponent.get(extensionId)
    val state = viewModel.uiState
    BlockDesktopUnmountEffect(
        blocked = state.isStartingPlayback || state.pendingActions.isNotEmpty(),
    )
    RegisterPageRefreshShortcut(viewModel::refresh)
    val tracksState = viewModel.tracksState
    val relatedState = viewModel.relatedState
    val listState = rememberRestorableLazyListState(
        key = vmKey,
        readyToRestore = !state.isLoadingDetails && (
            !tracksState.isInitialLoading ||
                tracksState.displayItems.isNotEmpty() ||
                relatedState.displayItems.isNotEmpty()
            ),
    )
    val pullToRefreshState = rememberEchoPullToRefreshState()
    val compactWindow = isCompactListWindow()
    val topAppBarState = rememberTopAppBarState()
    val canScrollTopBar = remember(pullToRefreshState) { { !pullToRefreshState.isDragging } }
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        state = topAppBarState,
        hideWhenCompact = compactWindow,
        canScrollExtra = canScrollTopBar,
        persistKey = vmKey,
    )

    var moreTarget by remember { mutableStateOf<MoreSheetTarget?>(null) }
    var sortTarget by remember { mutableStateOf<MediaSortTarget?>(null) }

    val showMessage: (String) -> Unit = { msg ->
        uiScope.launch {
            snackbarHostState?.currentSnackbarData?.dismiss()
            snackbarHostState?.showSnackbar(msg)
        }
    }
    val reportError: (Throwable, String, (() -> Unit)?) -> Unit = { err, fallback, retry ->
        reportErrorOrFallback(
            errorReporter = errorReporter,
            onFallbackMessage = showMessage,
            error = err,
            fallbackMessage = fallback,
            header = "Extension Error",
            extensionId = extensionId,
            subtitle = state.item.title,
            onRetry = retry,
        )
    }

    val mediaSource = remember(extensionId, state.item, extension?.name) {
        val current = state.item
        if (current is Track) {
            QueueSource.SingleTrack(
                extensionId = extensionId,
                track = current,
                extensionName = extension?.name,
            )
        } else {
            QueueSource.Media(extensionId = extensionId, item = current)
        }
    }
    val actions = rememberFeedActions(
        extensionId = extensionId,
        queueTitleFallback = state.item.title,
        baseSource = mediaSource,
        onOpenMoreSheet = { moreTarget = it },
    )

    val canLoadMoreTracks = tracksState.nextCursor != null &&
        !tracksState.isAppending &&
        !tracksState.isInitialLoading &&
        tracksState.appendError == null
    val canLoadMoreRelated = relatedState.nextCursor != null &&
        !relatedState.isAppending &&
        !relatedState.isInitialLoading &&
        relatedState.appendError == null

    FeedAutoLoadMoreEffect(
        listState = listState,
        canLoadMore = canLoadMoreTracks || canLoadMoreRelated,
        onLoadMore = {
            if (canLoadMoreTracks) viewModel.tracksController.loadMore()
            else if (canLoadMoreRelated) viewModel.relatedController.loadMore()
        },
    )

    val onLinkClick = rememberInAppLinkOpener(preferredExtensionId = extensionId)

    val shareLink = rememberLinkSharer(
        onCopied = { showMessage("Copied share link") },
        onError = showMessage,
    )
    val onShareClick: () -> Unit = {
        viewModel.fetchShareUrl(
            onUrl = { url -> shareLink(state.item.title, url) },
            onMessage = showMessage,
            onError = reportError,
        )
    }

    val mediaSeed = remember(state.item.id, state.item::class) {
        "${state.item::class.simpleName}:${state.item.id}".hashCode()
    }
    val [coverColorKey, extractedCoverPalette] = rememberExtractedCoverPalette(
        source = state.item.cover,
        extensionPackageId = extension?.packageId,
    )

    DynamicPageTheme(
        palette = extractedCoverPalette,
        source = state.item.cover,
        seededFallbackKey = if (state.item.cover == null) mediaSeed else null,
        mediaSeed = mediaSeed,
    ) { pageContainerColor ->
        val openMoreSheet: () -> Unit = {
            moreTarget = MoreSheetTarget.Media(
                item = state.item,
                isAlreadyOnItemPage = true,
                loaded = !state.isLoadingDetails && state.detailsError == null,
            )
        }
        PageMaskedContainer(backgroundColor = pageContainerColor) {
            Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .topBarWheelScroll(scrollBehavior, expandOnly = true),
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0.dp),
                topBar = {
                    MediaCollapsingTopBar(
                        item = state.item,
                        followerCount = state.followerCount,
                        extensionPackageId = extension?.packageId,
                        isLoadingDetails = state.isLoadingDetails,
                        coverColorKey = coverColorKey,
                        extractedPalette = extractedCoverPalette,
                        isPlaying = isItemCurrentlyPlaying(playback.session, extensionId, state.item),
                        scrollBehavior = scrollBehavior,
                        hideOnScroll = compactWindow,
                        onBack = { backStack?.popFrom(currentNavKey) },
                        onMore = openMoreSheet,
                        onArtistClick = actions.onOpenMedia,
                        isContentScrolling = { listState.isScrollInProgress },
                    )
                },
            ) { innerPadding ->
                MediaPageBody(
                    viewModel = viewModel,
                    state = state,
                    extensionId = extensionId,
                    extensionName = extension?.name,
                    extensionPackageId = extension?.packageId,
                    listState = listState,
                    scrollBehavior = scrollBehavior,
                    pullToRefreshState = pullToRefreshState,
                    actions = actions,
                    onPlayPrimary = { shuffle -> viewModel.playPrimary(playbackBridge, shuffle, reportError) },
                    onToggleFollow = { viewModel.toggleFollow(reportError) },
                    onToggleSave = { viewModel.toggleSave(reportError) },
                    onToggleLike = { viewModel.toggleLike(playback.session, reportError) },
                    onToggleHide = { viewModel.toggleHide(reportError) },
                    onStartRadio = { viewModel.startRadio(playbackBridge, reportError) },
                    onShare = onShareClick,
                    onLinkClick = onLinkClick,
                    onOpenSort = { sortTarget = it },
                    modifier = Modifier
                        .fillMaxSize()
                        .feedScaffoldBodyPadding(
                            innerPadding = innerPadding,
                            bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true),
                            extraTop = { 8.dp * scrollBehavior.hiddenFraction },
                            extraBottom = 8.dp,
                        )
                        .windowInsetsPadding(WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true)),
                )
            }
        }

        sortTarget?.let { target ->
            val targetState = if (target == MediaSortTarget.Tracks) tracksState else relatedState
            FeedFilterSortSheet(
                state = targetState,
                onApply = { selection ->
                    if (target == MediaSortTarget.Tracks) viewModel.applyTracksFilterSort(selection)
                    else viewModel.applyRelatedFilterSort(selection)
                },
                onDismiss = { sortTarget = null },
            )
        }

        moreTarget?.let { target ->
            ItemMoreBottomSheet(
                extensionId = extensionId,
                target = target,
                onOpenMedia = { item ->
                    if (item.id != state.item.id || item::class != state.item::class) {
                        actions.onOpenMedia(item)
                    }
                },
                onOpenFeed = actions.onOpenFeed,
                onLinkClick = onLinkClick,
                onDismiss = { moreTarget = null },
            )
        }
    }
}

@Composable
private fun MediaPageBody(
    viewModel: MediaViewModel,
    state: MediaUiState,
    extensionId: String,
    extensionName: String?,
    extensionPackageId: String?,
    listState: LazyListState,
    scrollBehavior: TopAppBarScrollBehavior,
    pullToRefreshState: EchoPullToRefreshState,
    actions: FeedActions,
    onPlayPrimary: (Boolean) -> Unit,
    onToggleFollow: () -> Unit,
    onToggleSave: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleHide: () -> Unit,
    onStartRadio: () -> Unit,
    onShare: () -> Unit,
    onLinkClick: (String) -> Unit,
    onOpenSort: (MediaSortTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val playback = LocalPlaybackComponent.current
    val tracksState = viewModel.tracksState
    val relatedState = viewModel.relatedState
    val isListTracks = state.item is MediaList
    val isPageRefreshing = state.isRefreshing || tracksState.isRefreshing || relatedState.isRefreshing
    val showVisibleRelated = state.hasRelatedSection &&
        relatedState.hasVisibleSectionContent(showEmptyState = !state.hasTracksSection)
    val tracksFillsViewport = state.hasTracksSection && !showVisibleRelated
    val wideAvatarScope = remember(state.item) {
        when (val item = state.item) {
            is Artist -> WideCreatorAvatarScope(
                suppressedIds = setOf(item.id),
                suppressedNames = setOf(item.name.trim().lowercase()),
            )
            is Album -> WideCreatorAvatarScope(
                suppressAll = item.type == Album.Type.Show,
                suppressedIds = buildSet {
                    add(item.id)
                    item.artists.forEach { if (it.id.isNotBlank()) add(it.id) }
                },
                suppressedNames = buildSet {
                    add(item.title.trim().lowercase())
                    item.artists.forEach { artist ->
                        artist.name.trim().lowercase().takeIf(String::isNotBlank)?.let(::add)
                    }
                },
            )
            else -> WideCreatorAvatarScope()
        }
    }

    CompositionLocalProvider(LocalWideCreatorAvatarScope provides wideAvatarScope) {
        EchoFeedListHost(
            listState = listState,
            pullToRefreshState = pullToRefreshState,
            isRefreshing = isPageRefreshing,
            onRefresh = viewModel::refresh,
            canPullToRefresh = { scrollBehavior.effectiveCollapsedFraction == 0f },
            scrollbarResetKey = state.item.id to relatedState.selectedTabId,
            modifier = modifier,
        ) { layout ->
            emitMediaInfoSection(
                viewModel = viewModel,
                state = state,
                layout = layout,
                extensionId = extensionId,
                extensionName = extensionName,
                session = playback.session,
                actions = actions,
                onPlayPrimary = onPlayPrimary,
                onToggleFollow = onToggleFollow,
                onToggleSave = onToggleSave,
                onToggleLike = onToggleLike,
                onToggleHide = onToggleHide,
                onStartRadio = onStartRadio,
                onShare = onShare,
                onLinkClick = onLinkClick,
            )

            if (state.hasTracksSection) {
                emitMediaTracksSection(
                    viewModel = viewModel,
                    state = state,
                    tracksState = tracksState,
                    layout = layout,
                    extensionId = extensionId,
                    extensionName = extensionName,
                    extensionPackageId = extensionPackageId,
                    session = playback.session,
                    actions = actions,
                    isListTracks = isListTracks,
                    suppressInitialLoading = isPageRefreshing,
                    fillViewport = tracksFillsViewport,
                    onPlayPrimary = onPlayPrimary,
                    onOpenSort = { onOpenSort(MediaSortTarget.Tracks) },
                )
            }

            if (showVisibleRelated) {
                emitMediaRelatedSection(
                    viewModel = viewModel,
                    state = state,
                    relatedState = relatedState,
                    layout = layout,
                    extensionId = extensionId,
                    extensionName = extensionName,
                    extensionPackageId = extensionPackageId,
                    session = playback.session,
                    actions = actions,
                    suppressInitialLoading = isPageRefreshing,
                    fillViewport = showVisibleRelated,
                    onOpenSort = { onOpenSort(MediaSortTarget.Related) },
                )
            }
        }
    }
}

private fun LazyListScope.emitMediaInfoSection(
    viewModel: MediaViewModel,
    state: MediaUiState,
    layout: FeedListLayoutContext,
    extensionId: String,
    extensionName: String?,
    session: PlayerSession,
    actions: FeedActions,
    onPlayPrimary: (Boolean) -> Unit,
    onToggleFollow: () -> Unit,
    onToggleSave: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleHide: () -> Unit,
    onStartRadio: () -> Unit,
    onShare: () -> Unit,
    onLinkClick: (String) -> Unit,
) {
    item(key = "media-info", contentType = "media-info") {
        MediaInfoSection(
            state = state,
            isPlaying = isItemCurrentlyPlaying(session, extensionId, state.item),
            onPlayPrimary = { onPlayPrimary(false) },
            onToggleFollow = onToggleFollow,
            onToggleSave = onToggleSave,
            onToggleLike = onToggleLike,
            onToggleHide = onToggleHide,
            onStartRadio = onStartRadio,
            onShare = onShare,
            onLinkClick = onLinkClick,
            modifier = Modifier.stickyHeaderEdgeMask(
                state = layout.listState,
                key = "media-info",
            ),
        )
    }
    state.detailsError?.let { err ->
        item(key = "media-details-error", contentType = "media-details-error") {
            val ext = LocalExtensionComponent.current.get(extensionId)
            FeedErrorCard(
                error = err,
                extensionName = extensionName,
                activeAccount = ext?.activeAccount,
                onRetry = viewModel::refresh,
                onOpenLogin = if (ext != null && ext.authMethods.isNotEmpty()) actions.onOpenLogin else null,
                onOpenPermissions = actions.onOpenPermissions,
                onViewDetails = { actions.onViewError(err.title, err.details) },
                modifier = Modifier.stickyHeaderEdgeMask(
                    state = layout.listState,
                    key = "media-details-error",
                ),
            )
        }
    }
}

private fun LazyListScope.emitMediaTracksSection(
    viewModel: MediaViewModel,
    state: MediaUiState,
    tracksState: FeedUiState,
    layout: FeedListLayoutContext,
    extensionId: String,
    extensionName: String?,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    isListTracks: Boolean,
    suppressInitialLoading: Boolean,
    fillViewport: Boolean,
    onPlayPrimary: (Boolean) -> Unit,
    onOpenSort: () -> Unit,
) {
    val isEpisodeList = isListTracks && (
        (state.item as? Album)?.type == Album.Type.Show ||
            (tracksState.displayItems.isNotEmpty() &&
                tracksState.displayItems.all { ((it as? FeedItem.Media)?.item as? Track)?.type == Track.Type.Episode })
        )
    feedSectionItems(
        keyPrefix = "media-tracks:${state.item.id}",
        state = tracksState,
        layout = layout,
        extensionId = extensionId,
        extensionName = extensionName,
        extensionPackageId = extensionPackageId,
        session = session,
        actions = actions,
        onSelectTab = viewModel.tracksController::selectTab,
        onRetry = viewModel.tracksController::retry,
        onLoadMore = viewModel.tracksController::loadMore,
        onToggleSearch = viewModel.tracksController::setSearchExpanded,
        onSearchQueryChange = viewModel.tracksController::setSearchQuery,
        onSubmitSearch = viewModel.tracksController::submitSearch,
        onOpenFilterSort = onOpenSort,
        onClearSortOption = viewModel.tracksController::clearSortOption,
        onClearReversed = viewModel.tracksController::clearReversed,
        onRemoveFilterChip = viewModel.tracksController::removeFilterChip,
        onToggleInlineSingleFilter = viewModel.tracksController::toggleInlineSingleFilter,
        onToggleInlineMultiFilter = viewModel.tracksController::toggleInlineMultiFilter,
        onToggleInlineToggleFilter = viewModel.tracksController::toggleInlineToggleFilter,
        onResetFilterAndSort = viewModel.tracksController::resetFilterAndSort,
        onPlayAll = { onPlayPrimary(false) },
        onShuffleAll = { onPlayPrimary(true) },
        isStartingPlay = state.isStartingPlay,
        isStartingShuffle = state.isStartingShuffle,
        sectionHeaderTitle = null,
        numberedMediaRows = isListTracks && !isEpisodeList,
        suppressVideoCards = isListTracks && !isEpisodeList,
        showEmptyState = isListTracks,
        suppressInitialLoading = suppressInitialLoading,
        fillViewport = fillViewport,
        tabsAreFirstItem = false,
        emptyTitle = "No tracks found",
        onRefreshFeed = viewModel::refresh,
    )
}

private fun LazyListScope.emitMediaRelatedSection(
    viewModel: MediaViewModel,
    state: MediaUiState,
    relatedState: FeedUiState,
    layout: FeedListLayoutContext,
    extensionId: String,
    extensionName: String?,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    suppressInitialLoading: Boolean,
    fillViewport: Boolean,
    onOpenSort: () -> Unit,
) {
    if (relatedState.tabs.isEmpty()) {
        item(key = "media-related-gap", contentType = "media-section-gap") {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
    feedSectionItems(
        keyPrefix = "media-related:${state.item.id}",
        state = relatedState,
        layout = layout,
        extensionId = extensionId,
        extensionName = extensionName,
        extensionPackageId = extensionPackageId,
        session = session,
        actions = actions,
        onSelectTab = viewModel::selectRelatedTab,
        onRetry = viewModel.relatedController::retry,
        onLoadMore = viewModel.relatedController::loadMore,
        onToggleSearch = viewModel.relatedController::setSearchExpanded,
        onSearchQueryChange = viewModel.relatedController::setSearchQuery,
        onSubmitSearch = viewModel.relatedController::submitSearch,
        onOpenFilterSort = onOpenSort,
        onClearSortOption = viewModel.relatedController::clearSortOption,
        onClearReversed = viewModel.relatedController::clearReversed,
        onRemoveFilterChip = viewModel.relatedController::removeFilterChip,
        onToggleInlineSingleFilter = viewModel.relatedController::toggleInlineSingleFilter,
        onToggleInlineMultiFilter = viewModel.relatedController::toggleInlineMultiFilter,
        onToggleInlineToggleFilter = viewModel.relatedController::toggleInlineToggleFilter,
        onResetFilterAndSort = viewModel.relatedController::resetFilterAndSort,
        onPlayAll = {
            playFeedSectionTracks(relatedState, state.item.title, shuffle = false, actions = actions, controller = viewModel.relatedController)
        },
        onShuffleAll = {
            playFeedSectionTracks(relatedState, state.item.title, shuffle = true, actions = actions, controller = viewModel.relatedController)
        },
        showEmptyState = !state.hasTracksSection,
        suppressInitialLoading = suppressInitialLoading,
        fillViewport = fillViewport,
        tabsAreFirstItem = false,
        emptyTitle = "Nothing here yet",
        onRefreshFeed = viewModel::refresh,
    )
}

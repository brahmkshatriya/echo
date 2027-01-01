package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.extensions.EchoExtensionHandle
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.storage.FeedCacheKey
import dev.brahmkshatriya.echo.app.storage.FeedCacheScope
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.UiSessionStore
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshDefaults
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarBackButton
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.PageMaskedContainer
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.effectiveCollapsedFraction
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.popFrom
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.echoTopAppBarColors
import dev.brahmkshatriya.echo.app.ui.shortcuts.RegisterPageRefreshShortcut
import dev.brahmkshatriya.echo.app.ui.theme.DynamicPageTheme
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilter
import dev.brahmkshatriya.echo.models.FeedFilterGroup
import dev.brahmkshatriya.echo.models.FeedFilterOption
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.FeedSearch
import dev.brahmkshatriya.echo.models.FeedSort
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Tab
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_more_horiz
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

private val FeedPageDefaultButtons = FeedButtons(
    search = FeedSearch.Local,
    sort = FeedSort.Local,
    filter = FeedFilter.Local,
    showPlayAndShuffle = false,
)

internal fun FeedRef.isSameTarget(other: FeedRef): Boolean =
    id == other.id && extras == other.extras && query == other.query

internal fun FeedRef.identityKey(): String {
    if (extras.isEmpty() && query == null) return id
    val parts = buildList {
        add(id)
        if (extras.isNotEmpty()) {
            add(
                extras.entries
                    .sortedBy { it.key }
                    .joinToString("&") { [k, v] -> "${k.length}:$k=${v.length}:$v" },
            )
        }
        query?.let { q -> add("q=${q.canonicalKey()}") }
    }
    return parts.joinToString("|")
}

private fun FeedQuery.canonicalKey(): String {
    val includedPart = filters.entries
        .sortedBy { it.key }
        .joinToString("&") { [k, vals] -> "$k=${vals.joinToString(",")}" }
    val excludedPart = excludedFilters.entries
        .sortedBy { it.key }
        .joinToString("&") { [k, vals] -> "$k=${vals.joinToString(",")}" }
    return "s=${search.orEmpty()}|o=${sortId.orEmpty()}|r=$isReversed|i=$includedPart|e=$excludedPart"
}

internal class FeedPageViewModel(
    private val extensionComponent: ExtensionComponent,
    private val extensionId: String,
    private val ref: FeedRef,
    private val uiSessionStore: UiSessionStore? = null,
) : ViewModel() {
    private val refKey: String = ref.identityKey()
    private val controlsKey: String = "feed:$extensionId:$refKey"
    val controller = FeedController(
        scope = viewModelScope,
        initialButtons = FeedPageDefaultButtons,
        onLoadError = { err, classified ->
            extensionComponent.recordReportedError(
                error = err,
                fallbackTitle = classified.title,
                header = "Feed Error",
                kind = CrashLogKind.FeedError,
                extensionId = extensionId,
                details = classified.details,
                skipPassiveNetworkAndAuth = true,
            )
        },
    )

    val feedState: FeedUiState get() = controller.state
    private var boundHandle: EchoExtensionHandle? = null

    init {
        bind(extensionComponent.get(extensionId)?.handle)
        observeExtensionReadiness()
        observeAccountInvalidations()
        observeControlsPersistence()
    }

    private fun observeControlsPersistence() {
        val store = uiSessionStore ?: return
        viewModelScope.launch {
            snapshotFlow {
                if (controller.state.isInitialLoading && controller.state.rawItems.isEmpty()) null
                else controller.exportControls()
            }
                .distinctUntilChanged()
                .collect { controls ->
                    if (controls != null) store.updateFeedControls(controlsKey, controls)
                }
        }
    }

    private fun observeExtensionReadiness() {
        viewModelScope.launch {
            snapshotFlow { extensionComponent.get(extensionId)?.handle }
                .collect { handle ->
                    if (handle !== boundHandle) {
                        bind(handle)
                    }
                }
        }
    }

    private fun observeAccountInvalidations() {
        viewModelScope.launch {
            extensionComponent.feedSignals.collect { signal ->
                if (signal.extensionId != extensionId) return@collect
                handleFeedSignal(signal)
            }
        }
    }

    private fun handleFeedSignal(signal: ExtensionComponent.AccountFeedSignal) {
        when (signal) {
            is ExtensionComponent.AccountFeedSignal.Switching -> controller.suspendForReload()
            is ExtensionComponent.AccountFeedSignal.Invalidated -> {
                val targetId = signal.feedId
                val affectsFeed = signal.scope == ExtensionEvent.FeedInvalidated.Scope.All ||
                    (signal.scope == ExtensionEvent.FeedInvalidated.Scope.Dynamic &&
                        (targetId == null || targetId == ref.id || targetId == refKey)) ||
                    (signal.scope == ExtensionEvent.FeedInvalidated.Scope.MediaItem &&
                        (targetId == null || controller.containsMediaItem(targetId)))
                if (affectsFeed) {
                    controller.invalidate(cache = dynamicCacheBinding())
                }
            }
        }
    }

    private fun bind(handle: EchoExtensionHandle?) {
        boundHandle = handle
        val savedControls = uiSessionStore?.feedControls(controlsKey)
        if (handle == null) {
            controller.preloadFromCache(
                defaultButtons = FeedPageDefaultButtons,
                cache = dynamicCacheBinding(),
                preferredTabId = savedControls?.selectedTabId,
                initialControls = savedControls,
            )
            return
        }
        controller.bind(
            dataSource = HandleFeedDataSource(
                handle = handle,
                defaultButtons = FeedPageDefaultButtons,
                tabsLoader = { loadFeedTabs(ref) },
                pageLoader = { tab, cursor -> loadFeed(ref = ref, tab = tab, cursor = cursor) },
            ),
            preferredTabId = savedControls?.selectedTabId,
            cache = dynamicCacheBinding(),
            initialControls = savedControls,
        )
    }

    private fun dynamicCacheBinding(): FeedCacheBinding = FeedCacheBinding(
        repository = extensionComponent.database.feedCache,
        preferences = extensionComponent.database.feedPreferences,
        key = FeedCacheKey.of(
            extensionId = extensionId,
            accountId = extensionComponent.get(extensionId)?.activeAccountId,
            scope = FeedCacheScope.Dynamic,
            feedId = refKey,
        ),
    )

    fun selectTab(tab: Tab) = controller.selectTab(tab)
    fun refresh() = controller.refresh()
    fun retry() = controller.retry()
    fun loadMore() = controller.loadMore()
    fun setSearchExpanded(expanded: Boolean) = controller.setSearchExpanded(expanded)
    fun setSearchQuery(query: String) = controller.setSearchQuery(query)
    fun submitSearch() = controller.submitSearch()
    fun applyFilterSort(selection: FeedFilterSortSelection) = controller.applyFilterSort(selection)
    fun clearSortOption() = controller.clearSortOption()
    fun clearReversed() = controller.clearReversed()
    fun removeFilterChip(groupId: String, optionId: String, excluded: Boolean) =
        controller.removeFilterChip(groupId, optionId, excluded)
    fun toggleInlineSingleFilter(group: FeedFilterGroup.Single, option: FeedFilterOption) =
        controller.toggleInlineSingleFilter(group, option)
    fun toggleInlineMultiFilter(group: FeedFilterGroup.Multi, option: FeedFilterOption, exclude: Boolean) =
        controller.toggleInlineMultiFilter(group, option, exclude)
    fun toggleInlineToggleFilter(group: FeedFilterGroup.Toggle) =
        controller.toggleInlineToggleFilter(group)
    fun resetFilterAndSort() = controller.resetFilterAndSort()
}

@Composable
internal fun FeedPage(
    extensionId: String,
    ref: FeedRef,
    title: String,
    subtitle: String? = null,
    accentImage: ImageSource? = null,
    accentHexColor: String? = null,
    accentSeedKey: String? = null,
) {
    val extensionComponent = LocalExtensionComponent.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val paneInfo = LocalPaneInfo.current

    val uiSessionStore = LocalUiSessionStore.current
    val refKey = remember(ref) { ref.identityKey() }
    val viewModel = viewModel(key = "feed:$extensionId:$refKey") {
        FeedPageViewModel(extensionComponent, extensionId, ref, uiSessionStore)
    }
    val extension = extensionComponent.get(extensionId)
    val feedState = viewModel.feedState
    RegisterPageRefreshShortcut(viewModel::refresh)
    val listState = rememberRestorableLazyListState(
        key = "feed:$extensionId:$refKey",
        readyToRestore = !feedState.isInitialLoading && feedState.displayItems.isNotEmpty(),
    )
    val pullToRefreshState = rememberEchoPullToRefreshState()
    val compactWindow = isCompactListWindow()
    val topAppBarState = rememberTopAppBarState()
    val canScrollTopBar = remember(pullToRefreshState) { { !pullToRefreshState.isInlineSlotActive } }
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        state = topAppBarState,
        hideWhenCompact = compactWindow,
        canScrollExtra = canScrollTopBar,
        persistKey = "feed:$extensionId:$refKey",
    )

    var moreTarget by remember { mutableStateOf<MoreSheetTarget?>(null) }
    var showSortSheet by remember { mutableStateOf(false) }

    val resolvedTitle = title.ifBlank { ref.title.orEmpty().ifBlank { "Feed" } }
    val resolvedSubtitle = subtitle?.takeIf { it.isNotBlank() } ?: ref.subtitle?.takeIf { it.isNotBlank() }
    val feedShapeSeed = remember(extensionId, refKey, resolvedTitle, accentSeedKey) {
        (accentSeedKey ?: "feed:$extensionId:$refKey:$resolvedTitle").hashCode()
    }
    val effectiveAccentImage = accentImage ?: ref.cover
    val [_, extractedCategoryPalette] = rememberExtractedCoverPalette(
        source = effectiveAccentImage,
        extensionPackageId = extension?.packageId,
    )
    val feedSource = remember(extensionId, ref, resolvedTitle, resolvedSubtitle, accentImage, accentHexColor, accentSeedKey) {
        QueueSource.Feed(
            extensionId = extensionId,
            ref = ref,
            title = resolvedTitle,
            subtitle = resolvedSubtitle,
            accentImage = accentImage,
            accentHexColor = accentHexColor,
            accentSeedKey = accentSeedKey,
        )
    }
    val actions = rememberFeedActions(
        extensionId = extensionId,
        queueTitleFallback = resolvedTitle,
        baseSource = feedSource,
        onOpenMoreSheet = { moreTarget = it },
    )

    FeedAutoLoadMoreEffect(
        listState = listState,
        canLoadMore = feedState.nextCursor != null &&
            !feedState.isAppending &&
            !feedState.isInitialLoading &&
            feedState.appendError == null,
        onLoadMore = viewModel::loadMore,
    )

    DynamicPageTheme(
        palette = extractedCategoryPalette,
        source = effectiveAccentImage,
        hexColor = accentHexColor,
        seededFallbackKey = accentSeedKey?.hashCode(),
        mediaSeed = feedShapeSeed,
    ) { pageContainerColor ->
        val headerShapeColors = rememberHeaderShapeColors(
            source = effectiveAccentImage,
            palette = extractedCategoryPalette,
            hexColor = accentHexColor,
            seededFallbackKey = accentSeedKey?.hashCode(),
            mediaSeed = feedShapeSeed,
        )
        val openMoreSheet: () -> Unit = {
            moreTarget = MoreSheetTarget.Feed(
                ref = ref,
                title = resolvedTitle,
                subtitle = resolvedSubtitle,
                accentImage = effectiveAccentImage,
                accentHexColor = accentHexColor,
                accentSeedKey = accentSeedKey,
                isAlreadyOnFeedPage = true,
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
                    FeedPageTopBar(
                        title = resolvedTitle,
                        subtitle = resolvedSubtitle,
                        hasTabs = feedState.hasVisibleTabs,
                        hideOnScroll = compactWindow,
                        shapeSeed = feedShapeSeed,
                        shapeColors = headerShapeColors,
                        scrollBehavior = scrollBehavior,
                        isContentScrolling = { listState.isScrollInProgress },
                        onBack = { backStack?.popFrom(currentNavKey) },
                        onMore = openMoreSheet,
                    )
                },
            ) { innerPadding ->
                val hasTabs = feedState.hasVisibleTabs
                val bodyModifier = Modifier
                    .fillMaxSize()
                    .feedScaffoldBodyPadding(
                        innerPadding = innerPadding,
                        bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true),
                        extraTop = { if (!hasTabs) 8.dp * scrollBehavior.hiddenFraction else 0.dp },
                        extraBottom = 8.dp,
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true))

                if (extension?.handle == null) {
                    FeedUnavailableContent(
                        isDiscovering = extensionComponent.isDiscovering,
                        extensionLabel = extension?.name ?: extensionId,
                        onBack = { backStack?.popFrom(currentNavKey) },
                        modifier = bodyModifier,
                    )
                } else {
                    FeedPageBody(
                        extensionId = extensionId,
                        extensionName = extension.name,
                        extensionPackageId = extension.packageId,
                        ref = ref,
                        resolvedTitle = resolvedTitle,
                        viewModel = viewModel,
                        feedState = feedState,
                        listState = listState,
                        scrollBehavior = scrollBehavior,
                        pullToRefreshState = pullToRefreshState,
                        actions = actions,
                        onOpenSort = { showSortSheet = true },
                        modifier = bodyModifier,
                    )
                }
            }
        }

        if (showSortSheet) {
            FeedFilterSortSheet(
                state = feedState,
                onApply = viewModel::applyFilterSort,
                onDismiss = { showSortSheet = false },
            )
        }

        moreTarget?.let { target ->
            ItemMoreBottomSheet(
                extensionId = extensionId,
                target = target,
                onOpenMedia = actions.onOpenMedia,
                onOpenFeed = actions.onOpenFeed,
                onDismiss = { moreTarget = null },
            )
        }
    }
}

@Composable
private fun FeedUnavailableContent(
    isDiscovering: Boolean,
    extensionLabel: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (isDiscovering) {
            LoadingIndicator(modifier = Modifier.size(EchoPullToRefreshDefaults.IndicatorSize))
        } else {
            FeedEmptyState(
                title = "Extension unavailable",
                subtitle = "Enable $extensionLabel to view this feed.",
                actionLabel = "Back",
                onAction = onBack,
            )
        }
    }
}

@Composable
private fun FeedPageTopBar(
    title: String,
    subtitle: String?,
    hasTabs: Boolean,
    hideOnScroll: Boolean,
    shapeSeed: Int,
    shapeColors: List<Color>,
    scrollBehavior: TopAppBarScrollBehavior,
    isContentScrolling: () -> Boolean,
    onBack: () -> Unit,
    onMore: () -> Unit,
) {
    val paneInfo = LocalPaneInfo.current
    val density = LocalDensity.current
    val topInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, top = true, start = true, end = true)
    val extraBottom by animateDpAsState(
        targetValue = if (hasTabs) 0.dp else 8.dp,
        animationSpec = motionScheme.defaultSpatialSpec(),
        label = "FeedPageTopBarExtraBottom",
    )
    val topBarCollapsedHeight = if (subtitle != null) 56.dp else 48.dp
    val topBarExpandedHeight = (if (subtitle != null) 112.dp else 96.dp) + extraBottom
    val expandedHeaderHeightPx = with(density) {
        topInsets.getTop(density) + topBarExpandedHeight.toPx()
    }
    val textBounds = remember { HeaderTextBounds() }
    Box(modifier = Modifier.fillMaxWidth().clipToBounds()) {
        HeaderShapesBackdrop(
            seed = shapeSeed,
            colors = shapeColors,
            expandedHeightPx = expandedHeaderHeightPx,
            collapseFraction = { scrollBehavior.effectiveCollapsedFraction },
            layout = HeaderBackdropLayout.TopBarBanner,
            textBoundsPx = { textBounds.rects },
            modifier = Modifier.matchParentSize(),
        )
        ScaledTopAppBar(
            title = title,
            subtitle = subtitle,
            icon = null,
            navigationIcon = {
                EchoTopBarBackButton(
                    visible = true,
                    iconRes = Res.drawable.ic_back,
                    contentDescription = "Back",
                    onClick = onBack,
                )
            },
            actions = {
                IconButton(onClick = onMore, shapes = IconButtonDefaults.shapes()) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_more_horiz),
                        contentDescription = "More options",
                    )
                }
            },
            collapsedHeight = topBarCollapsedHeight,
            expandedHeight = topBarExpandedHeight,
            titleBottomPadding = 12.dp + extraBottom,
            hideOnScroll = hideOnScroll,
            windowInsets = topInsets,
            colors = echoTopAppBarColors(),
            scrollBehavior = scrollBehavior,
            isContentScrolling = isContentScrolling,
            onExpandedTextBoundsMeasured = textBounds::update,
        )
    }
}

@Composable
private fun FeedPageBody(
    extensionId: String,
    extensionName: String,
    extensionPackageId: String,
    ref: FeedRef,
    resolvedTitle: String,
    viewModel: FeedPageViewModel,
    feedState: FeedUiState,
    listState: LazyListState,
    scrollBehavior: TopAppBarScrollBehavior,
    pullToRefreshState: EchoPullToRefreshState,
    actions: FeedActions,
    onOpenSort: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playback = LocalPlaybackComponent.current
    val refKey = remember(ref) { ref.identityKey() }

    EchoFeedListHost(
        listState = listState,
        pullToRefreshState = pullToRefreshState,
        isRefreshing = feedState.isRefreshing,
        onRefresh = viewModel::refresh,
        canPullToRefresh = { scrollBehavior.effectiveCollapsedFraction == 0f },
        scrollbarResetKey = refKey to feedState.selectedTabId,
        modifier = modifier,
    ) { layout ->
        feedSectionItems(
            keyPrefix = "feed:$extensionId:$refKey",
            state = feedState,
            layout = layout,
            extensionId = extensionId,
            extensionName = extensionName,
            extensionPackageId = extensionPackageId,
            session = playback.session,
            actions = actions,
            onSelectTab = viewModel::selectTab,
            onRetry = viewModel::retry,
            onLoadMore = viewModel::loadMore,
            onToggleSearch = viewModel::setSearchExpanded,
            onSearchQueryChange = viewModel::setSearchQuery,
            onSubmitSearch = viewModel::submitSearch,
            onOpenFilterSort = onOpenSort,
            onClearSortOption = viewModel::clearSortOption,
            onClearReversed = viewModel::clearReversed,
            onRemoveFilterChip = viewModel::removeFilterChip,
            onToggleInlineSingleFilter = viewModel::toggleInlineSingleFilter,
            onToggleInlineMultiFilter = viewModel::toggleInlineMultiFilter,
            onToggleInlineToggleFilter = viewModel::toggleInlineToggleFilter,
            onResetFilterAndSort = viewModel::resetFilterAndSort,
            onPlayAll = {
                playFeedSectionTracks(feedState, resolvedTitle, shuffle = false, actions = actions, controller = viewModel.controller)
            },
            onShuffleAll = {
                playFeedSectionTracks(feedState, resolvedTitle, shuffle = true, actions = actions, controller = viewModel.controller)
            },
            fillViewport = true,
            onRefreshFeed = viewModel::refresh,
        )
    }
}

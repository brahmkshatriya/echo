package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarColors
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarScrollBehavior
import androidx.compose.material3.SearchBarScrollState
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberSearchBarScrollState
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.ui.Extensions
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.Settings
import dev.brahmkshatriya.echo.app.ui.appShellViewModel
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import dev.brahmkshatriya.echo.app.ui.components.CompactSearchBarSlot
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.EchoTextFieldLineHeightStyle
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarCollapsedHeight
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarCollapsedHeightWithSubtitle
import dev.brahmkshatriya.echo.app.ui.components.LargeScreenBreakpoint
import dev.brahmkshatriya.echo.app.ui.components.LargeScreenSearchBarSlot
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.PaneInfo
import dev.brahmkshatriya.echo.app.ui.components.ResponsiveSearchBarOverlay
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.SearchBarLeadingIcon
import dev.brahmkshatriya.echo.app.ui.components.effectiveCollapsedFraction
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.PersistSearchBarScrollStateEffect
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.rememberTopBarAndSearchBarNestedScrollConnection
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.echoTopAppBarColors
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionsSearchScrollEffects
import dev.brahmkshatriya.echo.app.ui.shortcuts.RegisterPageRefreshShortcut
import dev.brahmkshatriya.echo.app.ui.feed.EchoFeedListHost
import dev.brahmkshatriya.echo.app.ui.feed.FeedActions
import dev.brahmkshatriya.echo.app.ui.feed.FeedAutoLoadMoreEffect
import dev.brahmkshatriya.echo.app.ui.feed.FeedCardHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.feed.FeedFilterSortSheet
import dev.brahmkshatriya.echo.app.ui.feed.FeedKeyDeduplicator
import dev.brahmkshatriya.echo.app.ui.feed.FeedUiState
import dev.brahmkshatriya.echo.app.ui.feed.ItemMoreBottomSheet
import dev.brahmkshatriya.echo.app.ui.feed.MediaCover
import dev.brahmkshatriya.echo.app.ui.feed.MediaItemTitleText
import dev.brahmkshatriya.echo.app.ui.feed.SmallMediaCoverCornerRadius
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import dev.brahmkshatriya.echo.app.ui.feed.feedSectionItems
import dev.brahmkshatriya.echo.app.ui.feed.formatMediaSubtitle
import dev.brahmkshatriya.echo.app.ui.feed.isItemCurrentlyPlaying
import dev.brahmkshatriya.echo.app.ui.feed.playFeedSectionTracks
import dev.brahmkshatriya.echo.app.ui.feed.rememberFeedActions
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.app.ui.settings.EchoMonoTopBarLogoButton
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.QuickSearchItem
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_history
import echo.client.generated.resources.ic_search_filled
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

private class SearchPaneCoordinates {
    var value: LayoutCoordinates? = null
}

@Composable
fun Search() {
    val extensionComponent = LocalExtensionComponent.current
    val playback = LocalPlaybackComponent.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val paneInfo = LocalPaneInfo.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val uiSessionStore = LocalUiSessionStore.current
    val viewModel = appShellViewModel(key = "search") { SearchViewModel(extensionComponent, uiSessionStore) }

    val selectedExtension = extensionComponent.selectedContentExtension
    val activeSearchExtension = selectedExtension?.takeIf { Capability.SearchFeed in it.capabilities }
    val supportsSearch = activeSearchExtension != null
    val feedState = viewModel.feedState
    RegisterPageRefreshShortcut(viewModel::refresh)
    var activeListState by remember { mutableStateOf<LazyListState?>(null) }
    var activePullToRefreshState by remember { mutableStateOf<EchoPullToRefreshState?>(null) }
    val compactWindow = isCompactListWindow()
    val searchBarState = rememberSearchBarState()
    val searchBarScrollState = rememberSearchBarScrollState()
    val expandedSearchFocusRequester = remember { FocusRequester() }
    val searchExpandRequests = LocalMainSearchExpandRequests.current
    val showAccountInTopBar = useBottomNavigationBar()
    val hasNavRail = !showAccountInTopBar

    val overlayHost = LocalContentOverlayHost.current
    val paneRootCoords = remember { SearchPaneCoordinates() }
    var collapsedSearchBarRect by remember { mutableStateOf<Rect?>(null) }
    var paneBoundsInOverlay by remember { mutableStateOf<Rect?>(null) }
    var containerWidthPx by remember { mutableIntStateOf(0) }
    val isLargeScreen by remember(density) {
        derivedStateOf { with(density) { containerWidthPx.toDp() >= LargeScreenBreakpoint } }
    }

    val canScrollTopBar = remember { { activePullToRefreshState?.isInlineSlotActive != true } }
    val hideTopBarOnScroll = !(isLargeScreen && supportsSearch) || compactWindow
    val activeListStateProvider = remember { { activeListState } }
    val searchHeaderPersistKey = "search:${selectedExtension?.id.orEmpty()}"
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listStateProvider = activeListStateProvider,
        hideWhenCompact = hideTopBarOnScroll,
        canScrollExtra = canScrollTopBar,
        persistKey = searchHeaderPersistKey,
    )
    val canScrollSearchBar = remember(searchBarScrollState) {
        {
            val list = activeListState
            activePullToRefreshState?.isInlineSlotActive != true && (
                searchBarScrollState.scrollOffset < 0f ||
                    (list != null && (list.canScrollForward || list.canScrollBackward))
                )
        }
    }
    val searchBarScrollBehavior = SearchBarDefaults.enterAlwaysSearchBarScrollBehavior(
        scrollState = searchBarScrollState,
        canScroll = canScrollSearchBar,
    )
    PersistSearchBarScrollStateEffect(
        key = searchHeaderPersistKey,
        scrollState = searchBarScrollState,
    )

    var activeMoreSheet by remember { mutableStateOf<MainMoreSheetState?>(null) }
    var showSortSheet by remember { mutableStateOf(false) }

    LaunchedEffect(overlayHost, overlayHost?.rootCoords) {
        val overlayRoot = overlayHost?.rootCoords
        val root = paneRootCoords.value
        if (overlayRoot != null && overlayRoot.isAttached && root != null && root.isAttached) {
            val next = overlayRoot.localBoundingBoxOf(root, clipBounds = false)
            if (paneBoundsInOverlay != next) paneBoundsInOverlay = next
        }
    }

    LaunchedEffect(searchBarState.targetValue) {
        if (searchBarState.targetValue == SearchBarValue.Expanded) {
            searchBarScrollState.scrollOffset = 0f
            viewModel.openSuggestions()
        } else {
            viewModel.closeSuggestions()
        }
    }

    val searchExpandVersion = searchExpandRequests?.version ?: 0L
    LaunchedEffect(
        searchExpandRequests,
        searchExpandVersion,
        supportsSearch,
        searchBarState,
        scrollBehavior,
        searchBarScrollState,
    ) {
        if (searchExpandRequests == null || !supportsSearch) return@LaunchedEffect
        if (!searchExpandRequests.consume()) return@LaunchedEffect
        scrollBehavior.state.heightOffset = 0f
        searchBarScrollState.scrollOffset = 0f
        if (searchBarState.targetValue == SearchBarValue.Collapsed) {
            searchBarState.animateToExpanded()
        }
        try {
            expandedSearchFocusRequester.requestFocus()
        } catch (_: IllegalStateException) {
        }
    }

    LaunchedEffect(isLargeScreen, supportsSearch) {
        if (isLargeScreen || !supportsSearch) {
            searchBarScrollState.scrollOffset = 0f
            searchBarScrollState.contentOffset = 0f
        }
    }

    ResetMainTopBarOffsetsEffect(
        key = selectedExtension?.id,
        scrollBehavior = scrollBehavior,
        searchBarScrollState = searchBarScrollState,
    ) {
        showSortSheet = false
        activeMoreSheet = null
        if (searchBarState.targetValue != SearchBarValue.Collapsed ||
            searchBarState.currentValue != SearchBarValue.Collapsed
        ) {
            scope.launch { searchBarState.animateToCollapsed() }
        }
    }

    val collapsedTextFieldState = remember { TextFieldState() }
    LaunchedEffect(viewModel.submittedQuery) {
        val current = collapsedTextFieldState.text.toString()
        if (current != viewModel.submittedQuery) {
            if (viewModel.submittedQuery.isEmpty()) {
                collapsedTextFieldState.clearText()
            } else {
                collapsedTextFieldState.setTextAndPlaceCursorAtEnd(viewModel.submittedQuery)
            }
        }
    }
    val collapsedInputTransformation = remember(viewModel, searchBarState, scope) {
        InputTransformation {
            val typed = toString()
            if (typed != viewModel.submittedQuery) {
                val appended = typed.removePrefix(viewModel.submittedQuery)
                val targetText = if (appended.isNotEmpty() && typed.startsWith(viewModel.submittedQuery)) {
                    viewModel.searchTextFieldState.text.toString() + appended
                } else {
                    typed
                }
                viewModel.searchTextFieldState.setTextAndPlaceCursorAtEnd(targetText)
                revertAllChanges()
                scope.launch { searchBarState.animateToExpanded() }
            }
        }
    }

    if (LocalNavigationEventDispatcherOwner.current != null) {
        val playerSheet = LocalPlayerSheet.current
        val navEventState = rememberNavigationEventState(NavigationEventInfo.None)
        NavigationBackHandler(
            state = navEventState,
            isBackEnabled = playerSheet?.isExpandedState?.value != true &&
                searchBarState.targetValue == SearchBarValue.Collapsed &&
                viewModel.submittedQuery.isNotEmpty(),
            onBackCompleted = viewModel::clearSearch,
        )
    }

    val cardColor = LocalSurfaceColor.current.takeIf { it != Color.Unspecified } ?: colorScheme.surface
    val searchOutlineColor = colorScheme.outlineVariant.copy(alpha = 0.55f)
    val searchInputFieldColors = SearchBarDefaults.inputFieldColors(
        focusedContainerColor = cardColor,
        unfocusedContainerColor = cardColor,
        disabledContainerColor = cardColor,
    )
    val searchBarColors = remember(cardColor, searchOutlineColor, searchInputFieldColors) {
        SearchBarColors(
            containerColor = cardColor,
            dividerColor = searchOutlineColor,
            inputFieldColors = searchInputFieldColors,
        )
    }

    val openSettings: () -> Unit = {
        backStack?.navigateFrom(
            sourceKey = currentNavKey,
            target = Settings,
            isSameDestination = ::isSameAppDestination,
        )
    }
    val openExtensions: () -> Unit = {
        backStack?.navigateFrom(
            sourceKey = currentNavKey,
            target = Extensions,
            isSameDestination = ::isSameAppDestination,
        )
    }
    val collapseSearch: () -> Unit = {
        scope.launch { searchBarState.animateToCollapsed() }
    }
    val submitAndCollapse: (String) -> Unit = { query ->
        viewModel.submitQuery(query)
        scope.launch { searchBarState.animateToCollapsed() }
    }
    val activeTab = feedState.selectedTab
    val activeTabTitle = activeTab?.title?.takeIf { it.isNotBlank() }
    val selectedExtensionId = selectedExtension?.id
    val queueFallback = viewModel.submittedQuery.takeIf { it.isNotBlank() }
        ?: activeTabTitle
        ?: selectedExtension?.name
        ?: "Search"
    val searchSource = remember(selectedExtensionId, viewModel.submittedQuery, activeTab) {
        selectedExtensionId?.let { extId ->
            QueueSource.Search(
                extensionId = extId,
                query = viewModel.submittedQuery,
                activeTab = activeTab,
            )
        }
    }
    val overlayActionsHolder = remember(selectedExtensionId) { arrayOfNulls<FeedActions>(1) }
    val actions = rememberFeedActions(
        extensionId = selectedExtensionId.orEmpty(),
        queueTitleFallback = queueFallback,
        baseSource = searchSource,
        onOpenMoreSheet = { target ->
            val extId = selectedExtensionId ?: return@rememberFeedActions
            overlayActionsHolder[0]?.let { activeMoreSheet = MainMoreSheetState(extId, target, it) }
        },
    )
    SideEffect { overlayActionsHolder[0] = actions }

    val rootPositionModifier = Modifier
        .fillMaxSize()
        .onGloballyPositioned { coords ->
            if (containerWidthPx != coords.size.width) containerWidthPx = coords.size.width
            paneRootCoords.value = coords
            val overlayRoot = overlayHost?.rootCoords
            if (overlayRoot != null && overlayRoot.isAttached && coords.isAttached) {
                val next = overlayRoot.localBoundingBoxOf(coords, clipBounds = false)
                if (paneBoundsInOverlay != next) paneBoundsInOverlay = next
            }
        }

    val hideCompactSearchBar = !isLargeScreen && supportsSearch
    activeListState?.let { list ->
        ExtensionsSearchScrollEffects(
            isLargeScreen = !hideCompactSearchBar,
            searchBarScrollState = searchBarScrollState,
            listState = list,
        )
    }
    val currentFeedHasTabs = activeSearchExtension != null &&
        viewModel.boundExtensionId == activeSearchExtension.id &&
        feedState.tabs.isNotEmpty()
    val paneTarget = when {
        selectedExtension == null -> MainExtensionPaneTarget.NoExtension
        !supportsSearch -> MainExtensionPaneTarget.Unsupported(selectedExtension.id, selectedExtension.name)
        else -> MainExtensionPaneTarget.Feed(selectedExtension.id)
    }

    Box(modifier = rootPositionModifier) {
        SearchMainScaffold(
            supportsSearch = supportsSearch,
            isLargeScreen = isLargeScreen,
            compactWindow = compactWindow,
            hideCompactSearchBar = hideCompactSearchBar,
            currentFeedHasTabs = currentFeedHasTabs,
            showAccountInTopBar = showAccountInTopBar,
            selectedExtension = selectedExtension,
            paneTarget = paneTarget,
            isDiscovering = extensionComponent.isDiscovering,
            viewModel = viewModel,
            scrollBehavior = scrollBehavior,
            searchBarScrollBehavior = if (hideCompactSearchBar) searchBarScrollBehavior else null,
            searchBarScrollState = searchBarScrollState,
            searchBarState = searchBarState,
            searchBarColors = searchBarColors,
            searchInputFieldColors = searchInputFieldColors,
            searchOutlineColor = searchOutlineColor,
            collapsedTextFieldState = collapsedTextFieldState,
            collapsedInputTransformation = collapsedInputTransformation,
            paneInfo = paneInfo,
            paneRootCoordinates = { paneRootCoords.value },
            onCollapsedBoundsChanged = { next ->
                if (collapsedSearchBarRect != next) collapsedSearchBarRect = next
            },
            isContentScrolling = { activeListState?.isScrollInProgress == true },
            onRefresh = {
                searchBarScrollState.scrollOffset = 0f
                activePullToRefreshState?.restart()
                viewModel.refresh()
            },
            onAccountClick = openSettings,
            onBrowseExtensions = openExtensions,
            onClearActiveState = {
                activeListState = null
                activePullToRefreshState = null
            },
            onBindActiveState = { extensionId, list, ptr ->
                if (extensionId != selectedExtensionId) return@SearchMainScaffold
                if (activeListState !== list) activeListState = list
                if (activePullToRefreshState !== ptr) activePullToRefreshState = ptr
            },
            onOpenSort = { extensionId ->
                if (extensionId == selectedExtensionId) showSortSheet = true
            },
            onOpenMore = { extensionId, request ->
                if (extensionId == selectedExtensionId) activeMoreSheet = request
            },
            onSubmitAndCollapse = submitAndCollapse,
            onCollapseSearch = collapseSearch,
        )

        if (activeSearchExtension != null) {
            SearchExpandedOverlay(
                isLargeScreen = isLargeScreen,
                hasNavRail = hasNavRail,
                searchBarState = searchBarState,
                collapsedSearchBarRect = collapsedSearchBarRect,
                paneBounds = if (overlayHost != null) paneBoundsInOverlay else null,
                paneInfo = paneInfo,
                searchOutlineColor = searchOutlineColor,
                searchBarColors = searchBarColors,
                viewModel = viewModel,
                extension = activeSearchExtension,
                session = playback.session,
                actions = actions,
                onSubmitQuery = submitAndCollapse,
                onCollapseSearch = collapseSearch,
            ) {
                SearchBarInputField(
                    expanded = true,
                    enabled = true,
                    isLargeScreen = isLargeScreen,
                    extensionName = activeSearchExtension.name,
                    submittedQuery = viewModel.submittedQuery,
                    expandedTextFieldState = viewModel.searchTextFieldState,
                    collapsedTextFieldState = collapsedTextFieldState,
                    collapsedInputTransformation = collapsedInputTransformation,
                    searchBarState = searchBarState,
                    colors = searchInputFieldColors,
                    shape = RectangleShape,
                    focusRequester = expandedSearchFocusRequester,
                    onSubmit = submitAndCollapse,
                    onCollapse = collapseSearch,
                    onClearDraft = viewModel::clearDraft,
                    onClearSearch = viewModel::clearSearch,
                )
            }
        }

        if (showSortSheet && paneTarget is MainExtensionPaneTarget.Feed) {
            FeedFilterSortSheet(
                state = feedState,
                onApply = viewModel::applyFilterSort,
                onDismiss = { showSortSheet = false },
            )
        }

        activeMoreSheet?.let { request ->
            ItemMoreBottomSheet(
                extensionId = request.extensionId,
                target = request.target,
                onOpenMedia = request.actions.onOpenMedia,
                onOpenFeed = request.actions.onOpenFeed,
                onDismiss = { activeMoreSheet = null },
            )
        }
    }
}

@Composable
private fun SearchMainScaffold(
    supportsSearch: Boolean,
    isLargeScreen: Boolean,
    compactWindow: Boolean,
    hideCompactSearchBar: Boolean,
    currentFeedHasTabs: Boolean,
    showAccountInTopBar: Boolean,
    selectedExtension: ManagedExtension?,
    paneTarget: MainExtensionPaneTarget,
    isDiscovering: Boolean,
    viewModel: SearchViewModel,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollBehavior: SearchBarScrollBehavior?,
    searchBarScrollState: SearchBarScrollState,
    searchBarState: SearchBarState,
    searchBarColors: SearchBarColors,
    searchInputFieldColors: TextFieldColors,
    searchOutlineColor: Color,
    collapsedTextFieldState: TextFieldState,
    collapsedInputTransformation: InputTransformation,
    paneInfo: PaneInfo,
    paneRootCoordinates: () -> LayoutCoordinates?,
    onCollapsedBoundsChanged: (Rect) -> Unit,
    isContentScrolling: () -> Boolean,
    onRefresh: () -> Unit,
    onAccountClick: () -> Unit,
    onBrowseExtensions: () -> Unit,
    onClearActiveState: () -> Unit,
    onBindActiveState: (String, LazyListState, EchoPullToRefreshState) -> Unit,
    onOpenSort: (String) -> Unit,
    onOpenMore: (String, MainMoreSheetState) -> Unit,
    onSubmitAndCollapse: (String) -> Unit,
    onCollapseSearch: () -> Unit,
) {
    val showFixedCompactBar = !isLargeScreen && supportsSearch
    val selectedExtensionId = selectedExtension?.id
    val headerNestedScrollConnection = rememberTopBarAndSearchBarNestedScrollConnection(
        topBarBehavior = scrollBehavior,
        searchBarBehavior = if (hideCompactSearchBar) searchBarScrollBehavior else null,
    )
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(headerNestedScrollConnection)
            .topBarWheelScroll(scrollBehavior, expandOnly = true),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            SearchTopBarArea(
                supportsSearch = supportsSearch,
                isLargeScreen = isLargeScreen,
                compactWindow = compactWindow,
                addExpandedBottomGap = !currentFeedHasTabs && !showFixedCompactBar,
                showAccountInTopBar = showAccountInTopBar,
                scrollBehavior = scrollBehavior,
                searchBarScrollState = if (hideCompactSearchBar) searchBarScrollState else null,
                searchBarScrollBehavior = searchBarScrollBehavior,
                searchBarState = searchBarState,
                collapsedSearchBarColors = searchBarColors,
                searchOutlineColor = searchOutlineColor,
                isContentScrolling = isContentScrolling,
                paneRootCoordinates = paneRootCoordinates,
                onCollapsedBoundsChanged = onCollapsedBoundsChanged,
                onRefresh = onRefresh,
                onAccountClick = onAccountClick,
            ) {
                SearchBarInputField(
                    expanded = false,
                    enabled = supportsSearch,
                    isLargeScreen = isLargeScreen,
                    extensionName = selectedExtension?.name,
                    submittedQuery = viewModel.submittedQuery,
                    expandedTextFieldState = viewModel.searchTextFieldState,
                    collapsedTextFieldState = collapsedTextFieldState,
                    collapsedInputTransformation = collapsedInputTransformation,
                    searchBarState = searchBarState,
                    colors = searchInputFieldColors,
                    onSubmit = onSubmitAndCollapse,
                    onCollapse = onCollapseSearch,
                    onClearDraft = viewModel::clearDraft,
                    onClearSearch = viewModel::clearSearch,
                )
            }
        },
    ) { innerPadding ->
        val extraTopProvider: () -> Dp = {
            when {
                hideCompactSearchBar ->
                    8.dp * scrollBehavior.hiddenFraction * searchBarScrollState.hiddenFraction
                !showFixedCompactBar && (!isLargeScreen || !supportsSearch || compactWindow) ->
                    8.dp * scrollBehavior.hiddenFraction
                else -> 0.dp
            }
        }
        val bodyModifier = Modifier
            .fillMaxSize()
            .feedScaffoldBodyPadding(
                innerPadding = innerPadding,
                bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true),
                extraTop = extraTopProvider,
                extraBottom = 8.dp,
            )
            .windowInsetsPadding(WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true))

        MainExtensionPaneHost(
            paneTarget = paneTarget,
            isDiscovering = isDiscovering,
            noExtensionSubtitle = "Install or enable a music extension to search.",
            unsupportedTitle = { name -> "$name does not support search" },
            unsupportedSubtitle = "Switch extensions or browse Home and Library.",
            onBrowseExtensions = onBrowseExtensions,
            onClearActiveState = onClearActiveState,
            label = "SearchExtensionSwitch",
            modifier = bodyModifier,
        ) { extensionId, isCurrentPane ->
            SearchExtensionFeedSlot(
                extensionId = extensionId,
                isCurrentPane = isCurrentPane,
                currentSelectedExtensionId = selectedExtensionId,
                viewModel = viewModel,
                scrollBehavior = scrollBehavior,
                searchBarScrollState = searchBarScrollState,
                onBindActiveState = { list, ptr -> onBindActiveState(extensionId, list, ptr) },
                onOpenSort = { if (isCurrentPane) onOpenSort(extensionId) },
                onOpenMore = { request -> if (isCurrentPane) onOpenMore(extensionId, request) },
            )
        }
    }
}

@Composable
private fun SearchTopBarArea(
    supportsSearch: Boolean,
    isLargeScreen: Boolean,
    compactWindow: Boolean,
    addExpandedBottomGap: Boolean,
    showAccountInTopBar: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollState: SearchBarScrollState?,
    searchBarScrollBehavior: SearchBarScrollBehavior?,
    searchBarState: SearchBarState,
    collapsedSearchBarColors: SearchBarColors,
    searchOutlineColor: Color,
    isContentScrolling: () -> Boolean,
    paneRootCoordinates: () -> LayoutCoordinates?,
    onCollapsedBoundsChanged: (Rect) -> Unit,
    onRefresh: () -> Unit,
    onAccountClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val paneInfo = LocalPaneInfo.current
    val topAndHorizontalInsets =
        WindowInsets.safeDrawing.paneOnly(paneInfo, top = true, start = true, end = true)
    val horizontalInsets =
        WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true)

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            val extraBottom by animateDpAsState(
                targetValue = if (addExpandedBottomGap) 8.dp else 0.dp,
                animationSpec = motionScheme.defaultSpatialSpec(),
                label = "SearchTopBarExtraBottom",
            )
            val useLargeTopSearchBar = isLargeScreen && supportsSearch
            val collapsedHeight = if (useLargeTopSearchBar) {
                EchoTopBarCollapsedHeightWithSubtitle
            } else {
                EchoTopBarCollapsedHeight
            }
            ScaledTopAppBar(
                modifier = Modifier.windowInsetsPadding(topAndHorizontalInsets),
                title = "Search",
                subtitle = null,
                icon = null,
                navigationIcon = { EchoMonoTopBarLogoButton(onRefresh = onRefresh) },
                actions = {
                    if (showAccountInTopBar) {
                        AccountSwitcher(onClick = onAccountClick)
                    }
                },
                collapsedHeight = collapsedHeight,
                expandedHeight = 84.dp + extraBottom,
                titleBottomPadding = 12.dp + extraBottom,
                collapsedTitleStartOffset = (-8).dp,
                hideOnScroll = !useLargeTopSearchBar || compactWindow,
                windowInsets = WindowInsets(0.dp),
                colors = echoTopAppBarColors(),
                scrollBehavior = scrollBehavior,
                isContentScrolling = isContentScrolling,
            )

            if (isLargeScreen && supportsSearch) {
                LargeScreenSearchBarSlot(
                    searchBarState = searchBarState,
                    collapsedSearchBarColors = collapsedSearchBarColors,
                    searchOutlineColor = searchOutlineColor,
                    topAndHorizontalInsets = topAndHorizontalInsets,
                    scrollBehavior = scrollBehavior,
                    hideOnScroll = compactWindow,
                    inputField = content,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }

        if (!isLargeScreen && supportsSearch) {
            CompactSearchBarSlot(
                searchBarState = searchBarState,
                collapsedSearchBarColors = collapsedSearchBarColors,
                searchOutlineColor = searchOutlineColor,
                horizontalInsets = horizontalInsets,
                scrollBehavior = scrollBehavior,
                searchBarScrollState = searchBarScrollState,
                searchBarScrollBehavior = searchBarScrollBehavior,
                paneRootCoordinates = paneRootCoordinates,
                onCollapsedBoundsChanged = onCollapsedBoundsChanged,
                inputField = content,
                horizontalPadding = FeedCardHorizontalPadding,
            )
        }
    }
}

@Composable
private fun SearchBarInputField(
    expanded: Boolean,
    enabled: Boolean,
    isLargeScreen: Boolean,
    extensionName: String?,
    submittedQuery: String,
    expandedTextFieldState: TextFieldState,
    collapsedTextFieldState: TextFieldState,
    collapsedInputTransformation: InputTransformation,
    searchBarState: SearchBarState,
    colors: TextFieldColors,
    onSubmit: (String) -> Unit,
    onCollapse: () -> Unit,
    onClearDraft: () -> Unit,
    onClearSearch: () -> Unit,
    shape: Shape = SearchBarDefaults.inputFieldShape,
    focusRequester: FocusRequester? = null,
) {
    val placeholderText = extensionName?.takeIf { it.isNotBlank() } ?: "Search"
    val searchDescription = if (extensionName != null) "Search $extensionName" else "Search"
    val hasExpandedText by remember(expandedTextFieldState) {
        derivedStateOf { expandedTextFieldState.text.isNotEmpty() }
    }
    val showClear = if (expanded) hasExpandedText else submittedQuery.isNotEmpty()
    val keyModifier = Modifier
        .fillMaxWidth()
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onPreviewKeyEvent { event ->
            if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                onCollapse()
                true
            } else {
                false
            }
        }

    SearchBarDefaults.InputField(
        textFieldState = if (expanded) expandedTextFieldState else collapsedTextFieldState,
        searchBarState = searchBarState,
        enabled = enabled,
        onSearch = { submitted ->
            if (expanded) onSubmit(submitted)
        },
        inputTransformation = if (expanded) null else collapsedInputTransformation,
        shape = shape,
        modifier = keyModifier,
        colors = colors,
        textStyle = typography.bodyLarge.copy(
            lineHeightStyle = EchoTextFieldLineHeightStyle,
        ),
        placeholder = {
            Text(
                text = placeholderText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            val hasSubmittedBack = submittedQuery.isNotEmpty()
            SearchBarLeadingIcon(
                showBackWhenCollapsed = hasSubmittedBack && (!expanded || !isLargeScreen),
                crossfadeToBack = !isLargeScreen && expanded && !hasSubmittedBack,
                searchBarState = searchBarState,
                searchContentDescription = searchDescription,
                backContentDescription = if (expanded) "Close search" else "Clear search",
                onBackClick = if (expanded) onCollapse else onClearSearch,
            )
        },
        trailingIcon = if (showClear) {
            {
                IconButton(
                    onClick = if (expanded) onClearDraft else onClearSearch,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_close),
                        contentDescription = "Clear search",
                    )
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun SearchExpandedOverlay(
    isLargeScreen: Boolean,
    hasNavRail: Boolean,
    searchBarState: SearchBarState,
    collapsedSearchBarRect: Rect?,
    paneBounds: Rect?,
    paneInfo: PaneInfo,
    searchOutlineColor: Color,
    searchBarColors: SearchBarColors,
    viewModel: SearchViewModel,
    extension: ManagedExtension,
    session: PlayerSession,
    actions: FeedActions,
    onSubmitQuery: (String) -> Unit,
    onCollapseSearch: () -> Unit,
    content: @Composable () -> Unit,
) {
    ResponsiveSearchBarOverlay(
        isLargeScreen = isLargeScreen,
        searchBarState = searchBarState,
        collapsedBounds = collapsedSearchBarRect,
        paneBounds = paneBounds,
        paneInfo = paneInfo,
        collapsedSearchBarColors = searchBarColors,
        dockedExpandedSearchBarColors = searchBarColors,
        searchOutlineColor = searchOutlineColor,
        overlayKey = "main-pane-search",
        inputField = content,
        onDismiss = onCollapseSearch,
        compactBackgroundColor = searchBarColors.containerColor,
        startPadding = if (hasNavRail) 8.dp else 0.dp,
        extendToBottom = true,
    ) { fillHeight ->
        SearchSuggestionsContent(
            draftTextFieldState = viewModel.searchTextFieldState,
            suggestions = viewModel.suggestions,
            isLoading = viewModel.isLoadingSuggestions,
            extension = extension,
            session = session,
            actions = actions,
            fillHeight = fillHeight,
            onSubmitQuery = onSubmitQuery,
            onInsertQuery = viewModel::insertDraftQuery,
            onDeleteSuggestion = viewModel::deleteSuggestion,
            onCollapseSearch = onCollapseSearch,
        )
    }
}

@Composable
private fun SearchExtensionFeedSlot(
    extensionId: String,
    isCurrentPane: Boolean,
    currentSelectedExtensionId: String?,
    viewModel: SearchViewModel,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollState: SearchBarScrollState,
    onBindActiveState: (LazyListState, EchoPullToRefreshState) -> Unit,
    onOpenSort: () -> Unit,
    onOpenMore: (MainMoreSheetState) -> Unit,
) {
    val extensionComponent = LocalExtensionComponent.current
    val slotExtension = rememberRetainedExtension(
        extensionId = extensionId,
        liveExtension = extensionComponent.get(extensionId),
    ) ?: return

    val isLive = isCurrentPane &&
        extensionId == currentSelectedExtensionId &&
        viewModel.boundExtensionId == extensionId
    val slotFeedState = rememberFrozenExtensionFeedState(
        extensionId = extensionId,
        boundExtensionId = viewModel.boundExtensionId,
        liveFeedState = viewModel.feedState,
    )
    val slotListState = rememberRestorableLazyListState(
        key = "search:$extensionId",
        readyToRestore = !slotFeedState.isInitialLoading && slotFeedState.displayItems.isNotEmpty(),
    )
    val slotPullToRefreshState = rememberEchoPullToRefreshState()
    SideEffect {
        if (isCurrentPane && extensionId == currentSelectedExtensionId) {
            onBindActiveState(slotListState, slotPullToRefreshState)
        }
    }
    val liveSubmittedQuery = viewModel.submittedQuery
    val submittedQueryRef = remember(extensionId) {
        FrozenValueRef(if (isLive) liveSubmittedQuery else "")
    }
    val slotSubmittedQuery = if (isLive) liveSubmittedQuery else submittedQueryRef.value
    SideEffect {
        if (isLive) submittedQueryRef.value = liveSubmittedQuery
    }

    val activeTab = slotFeedState.selectedTab
    val activeTabTitle = activeTab?.title?.takeIf { it.isNotBlank() }
    val queueFallback = slotSubmittedQuery.takeIf { it.isNotBlank() }
        ?: activeTabTitle
        ?: slotExtension.name
    val searchSource = remember(slotExtension.id, slotSubmittedQuery, activeTab) {
        QueueSource.Search(
            extensionId = slotExtension.id,
            query = slotSubmittedQuery,
            activeTab = activeTab,
        )
    }
    val slotActionsHolder = remember(slotExtension.id) { arrayOfNulls<FeedActions>(1) }
    val slotActions = rememberFeedActions(
        extensionId = slotExtension.id,
        queueTitleFallback = queueFallback,
        baseSource = searchSource,
        onOpenMoreSheet = { target ->
            if (viewModel.boundExtensionId == extensionId) {
                slotActionsHolder[0]?.let { onOpenMore(MainMoreSheetState(slotExtension.id, target, it)) }
            }
        },
    )
    SideEffect { slotActionsHolder[0] = slotActions }

    SearchFeedBody(
        extension = slotExtension,
        submittedQuery = slotSubmittedQuery,
        viewModel = viewModel,
        feedState = slotFeedState,
        isLive = isLive,
        listState = slotListState,
        scrollBehavior = scrollBehavior,
        searchBarScrollState = searchBarScrollState,
        pullToRefreshState = slotPullToRefreshState,
        actions = slotActions,
        onOpenSort = onOpenSort,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun SearchFeedBody(
    extension: ManagedExtension,
    submittedQuery: String,
    viewModel: SearchViewModel,
    feedState: FeedUiState,
    isLive: Boolean,
    listState: LazyListState,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollState: SearchBarScrollState,
    pullToRefreshState: EchoPullToRefreshState,
    actions: FeedActions,
    onOpenSort: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playback = LocalPlaybackComponent.current
    val endSpacerMinHeight = mainFeedEndSpacerMinHeight()
    val extensionId = extension.id
    val guardLive: (() -> Unit) -> Unit = { action ->
        if (viewModel.boundExtensionId == extensionId) action()
    }

    LaunchedEffect(submittedQuery) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0)
        }
    }

    FeedAutoLoadMoreEffect(
        listState = listState,
        canLoadMore = isLive &&
            feedState.nextCursor != null &&
            !feedState.isAppending &&
            !feedState.isInitialLoading &&
            feedState.appendError == null,
        onLoadMore = { guardLive(viewModel::loadMore) },
    )

    val emptyTitle = if (submittedQuery.isBlank()) {
        "Search ${extension.name}"
    } else {
        "No results for \"$submittedQuery\""
    }
    val emptySubtitle = if (submittedQuery.isBlank()) {
        "Find tracks, artists, albums, and playlists."
    } else {
        "Try a different keyword or switch tabs."
    }
    val canPullToRefresh = remember(scrollBehavior, searchBarScrollState) {
        { scrollBehavior.effectiveCollapsedFraction == 0f && searchBarScrollState.scrollOffset >= -0.5f }
    }

    EchoFeedListHost(
        listState = listState,
        pullToRefreshState = pullToRefreshState,
        isRefreshing = feedState.isRefreshing,
        onRefresh = { guardLive(viewModel::refresh) },
        canPullToRefresh = canPullToRefresh,
        scrollbarResetKey = Triple(extensionId, submittedQuery, feedState.selectedTabId),
        modifier = modifier,
    ) { layout ->
        feedSectionItems(
            keyPrefix = "search:$extensionId:$submittedQuery",
            state = feedState,
            layout = layout,
            extensionId = extensionId,
            extensionName = extension.name,
            extensionPackageId = extension.packageId,
            session = playback.session,
            actions = actions,
            onSelectTab = { tab -> guardLive { viewModel.selectTab(tab) } },
            onRetry = { guardLive(viewModel::retry) },
            onLoadMore = { guardLive(viewModel::loadMore) },
            onToggleSearch = { expanded -> guardLive { viewModel.setSearchExpanded(expanded) } },
            onSearchQueryChange = { query -> guardLive { viewModel.setSearchQuery(query) } },
            onSubmitSearch = { guardLive(viewModel::submitFeedSearch) },
            onOpenFilterSort = onOpenSort,
            onClearSortOption = { guardLive(viewModel::clearSortOption) },
            onClearReversed = { guardLive(viewModel::clearReversed) },
            onRemoveFilterChip = { groupId, optionId, excluded ->
                guardLive { viewModel.removeFilterChip(groupId, optionId, excluded) }
            },
            onToggleInlineSingleFilter = { group, option ->
                guardLive { viewModel.toggleInlineSingleFilter(group, option) }
            },
            onToggleInlineMultiFilter = { group, option, exclude ->
                guardLive { viewModel.toggleInlineMultiFilter(group, option, exclude) }
            },
            onToggleInlineToggleFilter = { group ->
                guardLive { viewModel.toggleInlineToggleFilter(group) }
            },
            onResetFilterAndSort = { guardLive(viewModel::resetFilterAndSort) },
            onPlayAll = {
                playFeedSectionTracks(
                    state = feedState,
                    title = submittedQuery.ifBlank { extension.name },
                    shuffle = false,
                    actions = actions,
                    controller = viewModel.controller,
                )
            },
            onShuffleAll = {
                playFeedSectionTracks(
                    state = feedState,
                    title = submittedQuery.ifBlank { extension.name },
                    shuffle = true,
                    actions = actions,
                    controller = viewModel.controller,
                )
            },
            fillViewport = true,
            endSpacerMinHeight = endSpacerMinHeight,
            tabsSlotKey = "search:$extensionId:tabs",
            emptyTitle = emptyTitle,
            emptySubtitle = emptySubtitle,
        )
    }
}

@Composable
private fun SearchSuggestionsContent(
    draftTextFieldState: TextFieldState,
    suggestions: List<QuickSearchItem>,
    isLoading: Boolean,
    extension: ManagedExtension,
    session: PlayerSession,
    actions: FeedActions,
    fillHeight: Boolean,
    onSubmitQuery: (String) -> Unit,
    onInsertQuery: (String) -> Unit,
    onDeleteSuggestion: (QuickSearchItem) -> Unit,
    onCollapseSearch: () -> Unit,
) {
    val suggestionsListState = rememberLazyListState()
    val trimmedDraft by remember(draftTextFieldState) {
        derivedStateOf { draftTextFieldState.text.toString().trim() }
    }
    val hasExactQueryMatch = remember(trimmedDraft, suggestions) {
        trimmedDraft.isNotEmpty() && suggestions.any { item ->
            item is QuickSearchItem.Query && item.query.equals(trimmedDraft, ignoreCase = true)
        }
    }
    val hasItems = suggestions.isNotEmpty() || trimmedDraft.isNotEmpty()
    val containerModifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()

    Box(modifier = containerModifier) {
        if (!hasItems) {
            QuickSearchEmptyState(
                extensionName = extension.name,
                fillHeight = fillHeight,
                modifier = containerModifier,
            )
        } else {
            LazyColumn(
                state = suggestionsListState,
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = containerModifier,
            ) {
                searchSuggestionItems(
                    trimmedDraft = trimmedDraft,
                    hasExactQueryMatch = hasExactQueryMatch,
                    suggestions = suggestions,
                    extension = extension,
                    session = session,
                    actions = actions,
                    onSubmitQuery = onSubmitQuery,
                    onInsertQuery = onInsertQuery,
                    onDeleteSuggestion = onDeleteSuggestion,
                    onMediaOpened = onCollapseSearch,
                )
            }
            if (fillHeight) {
                LazyListFastScrollbar(
                    listState = suggestionsListState,
                    resetKey = trimmedDraft,
                    gutterWidth = FeedCardHorizontalPadding,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .fillMaxHeight()
                        .padding(vertical = 4.dp),
                )
            }
        }
        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(),
            )
        }
    }
}

private fun LazyListScope.searchSuggestionItems(
    trimmedDraft: String,
    hasExactQueryMatch: Boolean,
    suggestions: List<QuickSearchItem>,
    extension: ManagedExtension,
    session: PlayerSession,
    actions: FeedActions,
    onSubmitQuery: (String) -> Unit,
    onInsertQuery: (String) -> Unit,
    onDeleteSuggestion: (QuickSearchItem) -> Unit,
    onMediaOpened: () -> Unit,
) {
    val keys = FeedKeyDeduplicator()
    if (trimmedDraft.isNotEmpty() && !hasExactQueryMatch) {
        item(key = keys.next("search-direct:$trimmedDraft"), contentType = "search-direct") {
            SearchQuerySuggestionRow(
                label = "Search \"$trimmedDraft\"",
                isHistory = false,
                onClick = { onSubmitQuery(trimmedDraft) },
                onInsert = { onInsertQuery(trimmedDraft) },
                onDelete = null,
            )
        }
    }
    suggestions.forEach { suggestion ->
        when (suggestion) {
            is QuickSearchItem.Query -> item(
                key = keys.next("search-q:${suggestion.isHistory}:${suggestion.query.lowercase()}"),
                contentType = "search-query",
            ) {
                SearchQuerySuggestionRow(
                    label = suggestion.query,
                    isHistory = suggestion.isHistory,
                    onClick = { onSubmitQuery(suggestion.query) },
                    onInsert = { onInsertQuery(suggestion.query) },
                    onDelete = if (suggestion.isHistory) ({ onDeleteSuggestion(suggestion) }) else null,
                )
            }

            is QuickSearchItem.Media -> item(
                key = keys.next("search-m:${suggestion.item::class.simpleName}:${suggestion.item.id}"),
                contentType = "search-media",
            ) {
                val item = suggestion.item
                val suggestionSource = if (trimmedDraft.isNotEmpty()) {
                    QueueSource.Search(extensionId = extension.id, query = trimmedDraft)
                } else {
                    null
                }
                SearchMediaSuggestionRow(
                    item = item,
                    extensionPackageId = extension.packageId,
                    isPlaying = isItemCurrentlyPlaying(session, extension.id, item),
                    onClick = {
                        onMediaOpened()
                        actions.clickItem(item = item, sourceOverride = suggestionSource)
                    },
                    onMoreClick = { actions.onItemMore(item) },
                    onInsert = { onInsertQuery(item.title) },
                )
            }
        }
    }
}

@Composable
private fun SearchQuerySuggestionRow(
    label: String,
    isHistory: Boolean,
    onClick: () -> Unit,
    onInsert: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isHistory) {
            Box(
                modifier = Modifier.width(52.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Surface(
                    shape = CircleShape,
                    color = colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .padding(start = 10.dp)
                        .size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_history),
                            contentDescription = null,
                            tint = colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        } else {
            Spacer(Modifier.width(52.dp))
        }
        Text(
            text = label,
            style = typography.bodyLarge,
            color = colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onInsert,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_back),
                contentDescription = "Insert \"$label\" into search",
                tint = colorScheme.onSurface,
                modifier = Modifier
                    .size(24.dp)
                    .rotate(45f),
            )
        }
        if (onDelete != null) {
            IconButton(
                onClick = onDelete,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close),
                    contentDescription = "Delete search \"$label\"",
                    tint = colorScheme.onSurface,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchMediaSuggestionRow(
    item: MediaItem,
    extensionPackageId: String?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    onInsert: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val subtitle = remember(item) { formatMediaSubtitle(item) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMoreClick()
                },
            )
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MediaCover(
            item = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            showListStack = item is MediaList,
            compact = true,
            cornerRadius = SmallMediaCoverCornerRadius,
            modifier = Modifier.width(56.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            MediaItemTitleText(
                item = item,
                style = typography.bodyLarge,
                color = if (isPlaying) colorScheme.primary else colorScheme.onSurface,
                maxLines = 2,
                iconAtStart = true,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodyMedium,
                    color = colorScheme.onSurface.copy(alpha = 0.66f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        IconButton(
            onClick = onInsert,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_back),
                contentDescription = "Insert \"${item.title}\" into search",
                tint = colorScheme.onSurface,
                modifier = Modifier
                    .size(24.dp)
                    .rotate(45f),
            )
        }
    }
}

@Composable
private fun QuickSearchEmptyState(
    extensionName: String,
    fillHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    val contentModifier = if (fillHeight) {
        modifier
    } else {
        modifier.padding(vertical = 36.dp)
    }
    Box(
        modifier = contentModifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            QuickSearchEmptyEmblem(size = if (fillHeight) 104.dp else 88.dp)
            Spacer(Modifier.height(if (fillHeight) 24.dp else 18.dp))
            Text(
                text = "Search $extensionName",
                style = typography.titleLarge,
                color = colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Find tracks, artists, albums, and playlists",
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 280.dp),
            )
        }
    }
}

@Composable
private fun QuickSearchEmptyEmblem(size: Dp) {
    val gap = size * 0.03f
    val tileSize = (size - gap) / 2f
    val secondaryTileColor = colorScheme.secondary.copy(alpha = 0.33f)
    val accentTileColor = colorScheme.primaryContainer

    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                Box(
                    modifier = Modifier
                        .size(tileSize)
                        .clip(MaterialShapes.Square.toShape())
                        .background(secondaryTileColor),
                )
                Box(
                    modifier = Modifier
                        .size(tileSize)
                        .clip(MaterialShapes.Circle.toShape())
                        .background(secondaryTileColor),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                Box(
                    modifier = Modifier
                        .size(tileSize)
                        .clip(MaterialShapes.Arch.toShape())
                        .background(secondaryTileColor),
                )
                Box(
                    modifier = Modifier
                        .size(tileSize)
                        .clip(MaterialShapes.Cookie7Sided.toShape())
                        .background(accentTileColor),
                )
            }
        }
        Icon(
            painter = painterResource(Res.drawable.ic_search_filled),
            contentDescription = null,
            tint = colorScheme.primary,
            modifier = Modifier
                .offset(y = size * 0.02f)
                .size(size * 0.78f),
        )
    }
}

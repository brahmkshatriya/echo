package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarScrollState
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.playback.QueueMainTab
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.platform.currentLocalHour
import dev.brahmkshatriya.echo.app.ui.Extensions
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.Settings
import dev.brahmkshatriya.echo.app.ui.appShellViewModel
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshDefaults
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.rememberHideOnScrollTopAppBarBehavior
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.echoTopAppBarColors
import dev.brahmkshatriya.echo.app.ui.feed.EchoFeedListHost
import dev.brahmkshatriya.echo.app.ui.feed.FeedActions
import dev.brahmkshatriya.echo.app.ui.feed.FeedAutoLoadMoreEffect
import dev.brahmkshatriya.echo.app.ui.feed.FeedCardCornerRadius
import dev.brahmkshatriya.echo.app.ui.feed.FeedCardHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.feed.FeedEmptyState
import dev.brahmkshatriya.echo.app.ui.feed.FeedFilterSortSheet
import dev.brahmkshatriya.echo.app.ui.feed.FeedUiState
import dev.brahmkshatriya.echo.app.ui.feed.ItemMoreBottomSheet
import dev.brahmkshatriya.echo.app.ui.feed.MoreSheetTarget
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import dev.brahmkshatriya.echo.app.ui.feed.feedSectionItems
import dev.brahmkshatriya.echo.app.ui.feed.playFeedSectionTracks
import dev.brahmkshatriya.echo.app.ui.feed.rememberFeedActions
import dev.brahmkshatriya.echo.app.ui.feed.rememberFeedSwitchTransitionSpec
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.settings.EchoMonoTopBarLogoButton
import dev.brahmkshatriya.echo.app.ui.shortcuts.RegisterPageRefreshShortcut
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.FeedButtons
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

@Composable
fun Home() {
    val extensionComponent = LocalExtensionComponent.current
    val uiSessionStore = LocalUiSessionStore.current
    val viewModel = appShellViewModel(key = "home") { HomeViewModel(extensionComponent, uiSessionStore) }
    val selectedExtension = extensionComponent.selectedContentExtension
    val hour by rememberLocalHour()
    val greeting = greetingPrefix(hour)
    val accountName = selectedExtension?.activeAccount?.name?.takeIf { it.isNotBlank() }
    val title = if (accountName != null) "$greeting, $accountName" else greeting
    val highlightStart = if (accountName != null) greeting.length + 2 else -1

    MainExtensionFeedScreen(
        viewModel = viewModel,
        requiredCapability = Capability.HomeFeed,
        queueTab = QueueMainTab.Home,
        keyPrefix = "home",
        switchLabel = "HomeExtensionSwitch",
        topBarTitle = title,
        topBarHighlightStart = highlightStart,
        topBarHighlightColor = colorScheme.primary,
        noExtensionSubtitle = "Install or enable a music extension to browse your home feed.",
        unsupportedTitle = { name -> "$name has no home feed" },
        unsupportedSubtitle = "Switch extensions or use Search and Library.",
        queueFallbackTitle = { ext -> ext.name },
        emptyTitle = { ext -> "Nothing on ${ext.name} yet" },
        emptySubtitle = "Pull down to refresh or try another extension.",
    )
}

@Composable
internal fun MainExtensionFeedScreen(
    viewModel: ExtensionFeedScreenViewModel,
    requiredCapability: Capability,
    queueTab: QueueMainTab,
    keyPrefix: String,
    switchLabel: String,
    topBarTitle: String,
    noExtensionSubtitle: String,
    unsupportedTitle: (extensionName: String) -> String,
    unsupportedSubtitle: String,
    queueFallbackTitle: (ManagedExtension) -> String,
    emptyTitle: (ManagedExtension) -> String,
    emptySubtitle: String,
    topBarHighlightStart: Int = -1,
    topBarHighlightColor: Color = Color.Unspecified,
) {
    val extensionComponent = LocalExtensionComponent.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val paneInfo = LocalPaneInfo.current

    val selectedExtension = extensionComponent.selectedContentExtension
    val selectedExtensionId = selectedExtension?.id
    val feedState = viewModel.feedState
    RegisterPageRefreshShortcut(viewModel::refresh)
    var activeListState by remember { mutableStateOf<LazyListState?>(null) }
    var activePullToRefreshState by remember { mutableStateOf<EchoPullToRefreshState?>(null) }
    val canScrollTopBar = remember { { activePullToRefreshState?.isInlineSlotActive != true } }
    val canCollapseTopBar = remember {
        {
            val list = activeListState
            activePullToRefreshState?.isInlineSlotActive != true &&
                list != null &&
                (list.canScrollForward || list.canScrollBackward)
        }
    }
    val canExpandTopBar = remember {
        {
            val list = activeListState
            list == null || !list.canScrollBackward
        }
    }
    val scrollBehavior = rememberHideOnScrollTopAppBarBehavior(
        canScroll = canScrollTopBar,
        canCollapse = canCollapseTopBar,
        canExpand = canExpandTopBar,
        persistKey = "$keyPrefix:${selectedExtensionId.orEmpty()}",
    )
    val showAccountInTopBar = useBottomNavigationBar()

    var activeMoreSheet by remember { mutableStateOf<MainMoreSheetState?>(null) }
    var showSortSheet by remember { mutableStateOf(false) }

    ResetMainTopBarOffsetsEffect(
        key = selectedExtensionId,
        scrollBehavior = scrollBehavior,
    ) {
        showSortSheet = false
        activeMoreSheet = null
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

    val currentFeedHasTabs = selectedExtension != null &&
        viewModel.boundExtensionId == selectedExtension.id &&
        feedState.tabs.isNotEmpty()
    val paneTarget = when {
        selectedExtension == null -> MainExtensionPaneTarget.NoExtension
        requiredCapability !in selectedExtension.capabilities ->
            MainExtensionPaneTarget.Unsupported(selectedExtension.id, selectedExtension.name)
        else -> MainExtensionPaneTarget.Feed(selectedExtension.id)
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .topBarWheelScroll(scrollBehavior, expandOnly = true),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            MainFeedTopBar(
                title = topBarTitle,
                highlightStart = topBarHighlightStart,
                highlightColor = topBarHighlightColor,
                hasTabs = currentFeedHasTabs,
                showAccountInTopBar = showAccountInTopBar,
                scrollBehavior = scrollBehavior,
                isContentScrolling = { activeListState?.isScrollInProgress == true },
                onRefresh = {
                    activePullToRefreshState?.restart()
                    viewModel.refresh()
                },
                onAccountClick = openSettings,
            )
        },
    ) { innerPadding ->
        val bodyModifier = Modifier
            .fillMaxSize()
            .feedScaffoldBodyPadding(
                innerPadding = innerPadding,
                bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true),
                extraTop = { 8.dp * scrollBehavior.hiddenFraction },
                extraBottom = 8.dp,
            )
            .windowInsetsPadding(WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true))

        MainExtensionPaneHost(
            paneTarget = paneTarget,
            isDiscovering = extensionComponent.isDiscovering,
            noExtensionSubtitle = noExtensionSubtitle,
            unsupportedTitle = unsupportedTitle,
            unsupportedSubtitle = unsupportedSubtitle,
            onBrowseExtensions = openExtensions,
            onClearActiveState = {
                activeListState = null
                activePullToRefreshState = null
            },
            label = switchLabel,
            modifier = bodyModifier,
        ) { extensionId, isCurrentPane ->
            MainExtensionFeedSlot(
                extensionId = extensionId,
                isCurrentPane = isCurrentPane,
                currentSelectedExtensionId = selectedExtensionId,
                viewModel = viewModel,
                queueTab = queueTab,
                keyPrefix = keyPrefix,
                queueFallbackTitle = queueFallbackTitle,
                emptyTitle = emptyTitle,
                emptySubtitle = emptySubtitle,
                scrollBehavior = scrollBehavior,
                onBindActiveState = { list, ptr ->
                    if (extensionId != selectedExtensionId) return@MainExtensionFeedSlot
                    if (activeListState !== list) activeListState = list
                    if (activePullToRefreshState !== ptr) activePullToRefreshState = ptr
                },
                onOpenSort = {
                    if (isCurrentPane && extensionId == selectedExtensionId) {
                        showSortSheet = true
                    }
                },
                onOpenMore = { request ->
                    if (isCurrentPane && extensionId == selectedExtensionId) {
                        activeMoreSheet = request
                    }
                },
            )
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
private fun MainExtensionFeedSlot(
    extensionId: String,
    isCurrentPane: Boolean,
    currentSelectedExtensionId: String?,
    viewModel: ExtensionFeedScreenViewModel,
    queueTab: QueueMainTab,
    keyPrefix: String,
    queueFallbackTitle: (ManagedExtension) -> String,
    emptyTitle: (ManagedExtension) -> String,
    emptySubtitle: String,
    scrollBehavior: TopAppBarScrollBehavior,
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
        key = "$keyPrefix:$extensionId",
        readyToRestore = !slotFeedState.isInitialLoading && slotFeedState.displayItems.isNotEmpty(),
    )
    val slotPullToRefreshState = rememberEchoPullToRefreshState()
    SideEffect {
        if (isCurrentPane && extensionId == currentSelectedExtensionId) {
            onBindActiveState(slotListState, slotPullToRefreshState)
        }
    }
    val activeTab = slotFeedState.selectedTab
    val activeTabTitle = activeTab?.title?.takeIf { it.isNotBlank() }
    val fallbackTitle = queueFallbackTitle(slotExtension)
    val queueSource = remember(queueTab, slotExtension.id, fallbackTitle, activeTab) {
        QueueSource.MainTab(
            tab = queueTab,
            extensionId = slotExtension.id,
            activeTab = activeTab,
            fallbackTitle = fallbackTitle,
        )
    }
    val actionsHolder = remember(slotExtension.id) { arrayOfNulls<FeedActions>(1) }
    val actions = rememberFeedActions(
        extensionId = slotExtension.id,
        queueTitleFallback = activeTabTitle ?: fallbackTitle,
        baseSource = queueSource,
        onOpenMoreSheet = { target ->
            if (viewModel.boundExtensionId == extensionId) {
                actionsHolder[0]?.let { onOpenMore(MainMoreSheetState(slotExtension.id, target, it)) }
            }
        },
    )
    SideEffect { actionsHolder[0] = actions }

    MainExtensionFeedBody(
        extension = slotExtension,
        keyPrefix = keyPrefix,
        viewModel = viewModel,
        feedState = slotFeedState,
        isLive = isLive,
        listState = slotListState,
        scrollBehavior = scrollBehavior,
        pullToRefreshState = slotPullToRefreshState,
        actions = actions,
        onOpenSort = onOpenSort,
        emptyTitle = emptyTitle(slotExtension),
        emptySubtitle = emptySubtitle,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun MainFeedTopBar(
    title: String,
    highlightStart: Int,
    highlightColor: Color,
    hasTabs: Boolean,
    showAccountInTopBar: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    isContentScrolling: () -> Boolean,
    onRefresh: () -> Unit,
    onAccountClick: () -> Unit,
) {
    val paneInfo = LocalPaneInfo.current
    val extraBottom by animateDpAsState(
        targetValue = if (hasTabs) 0.dp else 8.dp,
        animationSpec = motionScheme.defaultSpatialSpec(),
        label = "MainTopBarExtraBottom",
    )

    ScaledTopAppBar(
        modifier = Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.paneOnly(paneInfo, top = true, start = true, end = true),
        ),
        title = title,
        subtitle = null,
        titleHighlightStart = highlightStart,
        titleHighlightColor = highlightColor,
        icon = null,
        navigationIcon = { EchoMonoTopBarLogoButton(onRefresh = onRefresh) },
        actions = {
            if (showAccountInTopBar) {
                AccountSwitcher(onClick = onAccountClick)
            }
        },
        collapsedHeight = 48.dp,
        expandedHeight = 84.dp + extraBottom,
        titleBottomPadding = 12.dp + extraBottom,
        collapsedTitleStartOffset = (-8).dp,
        hideOnScroll = true,
        windowInsets = WindowInsets(0.dp),
        colors = echoTopAppBarColors(),
        scrollBehavior = scrollBehavior,
        isContentScrolling = isContentScrolling,
    )
}

@Composable
private fun MainExtensionFeedBody(
    extension: ManagedExtension,
    keyPrefix: String,
    viewModel: ExtensionFeedScreenViewModel,
    feedState: FeedUiState,
    isLive: Boolean,
    listState: LazyListState,
    scrollBehavior: TopAppBarScrollBehavior,
    pullToRefreshState: EchoPullToRefreshState,
    actions: FeedActions,
    onOpenSort: () -> Unit,
    emptyTitle: String,
    emptySubtitle: String,
    modifier: Modifier = Modifier,
) {
    val playback = LocalPlaybackComponent.current
    val endSpacerMinHeight = mainFeedEndSpacerMinHeight()
    val extensionId = extension.id
    val guardLive: (() -> Unit) -> Unit = { action ->
        if (viewModel.boundExtensionId == extensionId) action()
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

    EchoFeedListHost(
        listState = listState,
        pullToRefreshState = pullToRefreshState,
        isRefreshing = feedState.isRefreshing,
        onRefresh = { guardLive(viewModel::refresh) },
        canPullToRefresh = { scrollBehavior.state.collapsedFraction == 0f },
        scrollbarResetKey = extensionId to feedState.selectedTabId,
        modifier = modifier,
    ) { layout ->
        feedSectionItems(
            keyPrefix = "$keyPrefix:$extensionId",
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
            onSubmitSearch = { guardLive(viewModel::submitSearch) },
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
                playFeedSectionTracks(feedState, extension.name, shuffle = false, actions = actions, controller = viewModel.controller)
            },
            onShuffleAll = {
                playFeedSectionTracks(feedState, extension.name, shuffle = true, actions = actions, controller = viewModel.controller)
            },
            fillViewport = true,
            endSpacerMinHeight = endSpacerMinHeight,
            emptyTitle = emptyTitle,
            emptySubtitle = emptySubtitle,
            onRefreshFeed = { guardLive(viewModel::refresh) },
        )
    }
}

@Composable
private fun rememberLocalHour(): State<Int> {
    val hourState = remember { mutableIntStateOf(currentLocalHour()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60.seconds)
            hourState.intValue = currentLocalHour()
        }
    }
    return hourState
}

private fun greetingPrefix(hour: Int): String = when (hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    else -> "Good evening"
}

@Composable
internal fun MainNoExtensionContent(
    isDiscovering: Boolean,
    subtitle: String,
    onBrowseExtensions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MainStatusSurface(modifier = modifier) {
        if (isDiscovering) {
            LoadingIndicator(modifier = Modifier.size(EchoPullToRefreshDefaults.IndicatorSize))
        } else {
            FeedEmptyState(
                title = "No extensions active",
                subtitle = subtitle,
                actionLabel = "Extensions",
                onAction = onBrowseExtensions,
            )
        }
    }
}

@Composable
internal fun MainStatusSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.padding(horizontal = FeedCardHorizontalPadding),
        shape = RoundedCornerShape(FeedCardCornerRadius),
        color = LocalSurfaceColor.current,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

internal sealed interface MainExtensionPaneTarget {
    data object NoExtension : MainExtensionPaneTarget
    data class Unsupported(val extensionId: String, val extensionName: String) : MainExtensionPaneTarget
    data class Feed(val extensionId: String) : MainExtensionPaneTarget
}

internal data class MainMoreSheetState(
    val extensionId: String,
    val target: MoreSheetTarget,
    val actions: FeedActions,
)

@Composable
internal fun ResetMainTopBarOffsetsEffect(
    key: String?,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollState: SearchBarScrollState? = null,
    onReset: () -> Unit,
) {
    var lastKey by rememberSaveable { mutableStateOf(key) }
    val latestOnReset by rememberUpdatedState(onReset)
    val resetSpec = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        )
    }
    LaunchedEffect(key) {
        if (key == lastKey) return@LaunchedEffect
        lastKey = key
        latestOnReset()
        val startTopOffset = scrollBehavior.state.heightOffset
        val startSearchOffset = searchBarScrollState?.scrollOffset ?: 0f
        if (startTopOffset == 0f && startSearchOffset == 0f) return@LaunchedEffect
        coroutineScope {
            if (startTopOffset != 0f) {
                launch {
                    animateFloatToZero(
                        initialValue = startTopOffset,
                        animationSpec = resetSpec,
                        readCurrent = { scrollBehavior.state.heightOffset },
                    ) {
                        scrollBehavior.state.heightOffset = it
                    }
                }
            }
            if (searchBarScrollState != null && startSearchOffset != 0f) {
                launch {
                    animateFloatToZero(
                        initialValue = startSearchOffset,
                        animationSpec = resetSpec,
                        readCurrent = { searchBarScrollState.scrollOffset },
                    ) {
                        searchBarScrollState.scrollOffset = it
                    }
                }
            }
        }
    }
}

private suspend fun animateFloatToZero(
    initialValue: Float,
    animationSpec: AnimationSpec<Float>,
    readCurrent: () -> Float,
    onUpdate: (Float) -> Unit,
) {
    var expected = initialValue
    AnimationState(initialValue = initialValue).animateTo(
        targetValue = 0f,
        animationSpec = animationSpec,
    ) {
        if (abs(readCurrent() - expected) > 1.5f) {
            cancelAnimation()
            return@animateTo
        }
        val clamped = if (initialValue < 0f) value.coerceAtMost(0f) else value.coerceAtLeast(0f)
        onUpdate(clamped)
        expected = readCurrent()
        if (abs(clamped) < 0.25f) {
            onUpdate(0f)
            cancelAnimation()
        }
    }
}

@Composable
internal fun MainExtensionPaneHost(
    paneTarget: MainExtensionPaneTarget,
    isDiscovering: Boolean,
    noExtensionSubtitle: String,
    unsupportedTitle: (extensionName: String) -> String,
    unsupportedSubtitle: String,
    onBrowseExtensions: () -> Unit,
    onClearActiveState: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    feedContent: @Composable (extensionId: String, isCurrentPane: Boolean) -> Unit,
) {
    AnimatedContent(
        targetState = paneTarget,
        transitionSpec = rememberFeedSwitchTransitionSpec(),
        modifier = modifier.clipToBounds(),
        label = label,
    ) { target ->
        val isCurrentPane = target == paneTarget
        when (target) {
            MainExtensionPaneTarget.NoExtension -> {
                if (isCurrentPane) SideEffect(onClearActiveState)
                MainNoExtensionContent(
                    isDiscovering = isDiscovering,
                    subtitle = noExtensionSubtitle,
                    onBrowseExtensions = onBrowseExtensions,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            is MainExtensionPaneTarget.Unsupported -> {
                if (isCurrentPane) SideEffect(onClearActiveState)
                MainStatusSurface(modifier = Modifier.fillMaxSize()) {
                    FeedEmptyState(
                        title = unsupportedTitle(target.extensionName),
                        subtitle = unsupportedSubtitle,
                        actionLabel = "Extensions",
                        onAction = onBrowseExtensions,
                    )
                }
            }
            is MainExtensionPaneTarget.Feed -> feedContent(target.extensionId, isCurrentPane)
        }
    }
}

internal class FrozenValueRef<T>(var value: T)

@Composable
internal fun rememberRetainedExtension(
    extensionId: String,
    liveExtension: ManagedExtension?,
): ManagedExtension? {
    val ref = remember(extensionId) { FrozenValueRef(liveExtension) }
    val current = liveExtension ?: ref.value
    SideEffect {
        if (liveExtension != null) {
            ref.value = liveExtension
        }
    }
    return current
}

@Composable
internal fun rememberFrozenExtensionFeedState(
    extensionId: String,
    boundExtensionId: String?,
    liveFeedState: FeedUiState,
    defaultButtons: FeedButtons = FeedButtons.None,
): FeedUiState {
    val isLive = boundExtensionId == extensionId
    val lastLiveRef = remember(extensionId) {
        FrozenValueRef(
            if (isLive) liveFeedState else FeedUiState(buttons = defaultButtons, isInitialLoading = true),
        )
    }
    val current = if (isLive) liveFeedState else lastLiveRef.value
    SideEffect {
        if (isLive) {
            lastLiveRef.value = liveFeedState
        }
    }
    return current
}

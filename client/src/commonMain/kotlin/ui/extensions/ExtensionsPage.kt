package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.extensions.matchesExtensionsMode
import dev.brahmkshatriya.echo.app.ui.AppActivityStatusController
import dev.brahmkshatriya.echo.app.ui.BlockDesktopUnmountEffect
import dev.brahmkshatriya.echo.app.ui.ExtensionCustomScreen
import dev.brahmkshatriya.echo.app.ui.ExtensionDetail
import dev.brahmkshatriya.echo.app.ui.ExtensionSettingsPage
import dev.brahmkshatriya.echo.app.ui.LocalAppActivityStatus
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import dev.brahmkshatriya.echo.app.ui.components.LocalContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.ResponsiveSearchBarOverlay
import dev.brahmkshatriya.echo.app.ui.components.defaultMainRoute
import dev.brahmkshatriya.echo.app.ui.components.effectiveCollapsedFraction
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.popFrom
import dev.brahmkshatriya.echo.app.ui.components.popToMain
import dev.brahmkshatriya.echo.app.ui.components.rememberCompactListHeaders
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.rememberExtensionHeaderShapeColors
import dev.brahmkshatriya.echo.app.ui.components.PersistSearchBarScrollStateEffect
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.rememberTopBarAndSearchBarNestedScrollConnection
import dev.brahmkshatriya.echo.app.ui.components.snackbarFabAnchor
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_add
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

private val EmptyExtensionInstallsFlow =
    MutableStateFlow<List<AppActivityStatusController.ExtensionInstallProgress>>(emptyList()).asStateFlow()
private val EmptyExtensionsFocusNonceFlow = MutableStateFlow(0L).asStateFlow()

@Composable
fun ExtensionsPage(
    modifier: Modifier = Modifier,
    onAddExtension: () -> Unit = {},
) {
    val extensionComponent = LocalExtensionComponent.current
    val activityStatus = LocalAppActivityStatus.current
    val activeExtensionInstalls by (activityStatus?.activeExtensionInstalls ?: EmptyExtensionInstallsFlow)
        .collectAsState()
    val extensionsFocusNonce by (activityStatus?.extensionsFocusNonce ?: EmptyExtensionsFocusNonceFlow)
        .collectAsState()
    val uiSessionStore = LocalUiSessionStore.current
    val viewModel = viewModel { ExtensionsViewModel(extensionComponent, uiSessionStore) }
    BlockDesktopUnmountEffect(
        blocked = viewModel.addController.isBusy ||
            viewModel.addController.isFlowVisible ||
            viewModel.filterSheetVisible ||
            viewModel.storesDialogVisible,
    )
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val paneInfo = LocalPaneInfo.current
    val showBack by remember(backStack) {
        derivedStateOf { (backStack?.size ?: 0) > 1 }
    }
    val activeDetailExtensionId by remember(backStack, paneInfo.isMultiPane) {
        derivedStateOf {
            if (!paneInfo.isMultiPane) return@derivedStateOf null
            when (val top = backStack?.lastOrNull()) {
                is ExtensionDetail -> top.extensionId
                is ExtensionSettingsPage -> top.extensionId
                is ExtensionCustomScreen -> top.extensionId
                else -> null
            }
        }
    }
    val openExtensionDetail: (ManagedExtension) -> Unit = remember(backStack, currentNavKey) {
        { ext ->
            backStack?.navigateFrom(
                sourceKey = currentNavKey,
                target = ExtensionDetail(ext.id),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }
    val scope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current
    val showMessage: (String) -> Unit = remember(scope, snackbarHostState) {
        { message ->
            snackbarHostState?.let { host ->
                scope.launch {
                    host.currentSnackbarData?.dismiss()
                    host.showSnackbar(message)
                }
            }
        }
    }
    val openContentExtension: (ManagedExtension) -> Unit = remember(viewModel, backStack, showMessage) {
        { ext ->
            viewModel.openExtension(
                extension = ext,
                onOpened = { backStack?.popToMain(ext.defaultMainRoute()) },
                onError = showMessage,
            )
        }
    }
    val triggerUpdateCheck: () -> Unit = remember(viewModel, showMessage) {
        {
            showMessage("Checking for updates")
            viewModel.refresh()
        }
    }

    val listState = rememberRestorableLazyListState(key = "extensions")
    val compactWindow = isCompactListWindow()
    val headerPinning = rememberCompactListHeaders(listState, compactWindow)
    val headerOffset = if (headerPinning != null) headerPinning::offset else null
    val pinHeaders = headerPinning?.pinned ?: true
    val pullToRefreshState = rememberEchoPullToRefreshState()

    val showAdultExtensions = extensionComponent.showAdultExtensions
    val installedExtensions = remember(extensionComponent.extensions, showAdultExtensions) {
        extensionComponent.extensions.filter {
            it.adultContent.matchesExtensionsMode(showAdultExtensions)
        }
    }
    val selectedCategory = viewModel.selectedCategory
    val allExtensions = remember(installedExtensions, selectedCategory) {
        if (selectedCategory == null) installedExtensions else installedExtensions.filter { selectedCategory.matches(it) }
    }
    val categoryCounts = remember(installedExtensions) {
        ExtensionListCategory.entries.associateWith { category ->
            installedExtensions.count { category.matches(it) }
        }
    }
    val updatableExtensions = remember(extensionComponent.updatableExtensions, showAdultExtensions) {
        extensionComponent.updatableExtensions.filter { pair ->
            pair.first.adultContent.matchesExtensionsMode(showAdultExtensions)
        }
    }
    val allNotInstalled = remember(extensionComponent.notInstalledExtensions, showAdultExtensions) {
        extensionComponent.notInstalledExtensions.filter {
            it.adultContent.matchesExtensionsMode(showAdultExtensions)
        }
    }
    val selectedNotInstalledCategory = viewModel.selectedNotInstalledCategory
    val notInstalledExtensions = remember(allNotInstalled, selectedNotInstalledCategory) {
        if (selectedNotInstalledCategory == null) {
            allNotInstalled
        } else {
            allNotInstalled.filter { selectedNotInstalledCategory.matches(it) }
        }
    }
    val notInstalledCategoryCounts = remember(allNotInstalled) {
        ExtensionListCategory.entries.associateWith { category ->
            allNotInstalled.count { category.matches(it) }
        }
    }
    val linkOpenerStatus by PlatformLinkOpener.status.collectAsState()
    val linkOpenerInstaller = rememberLinkOpenerInstaller(onError = showMessage)
    val showLinkOpenerBanner = linkOpenerStatus.requiresUserInstall && linkOpenerStatus.needsUpdate

    val density = LocalDensity.current
    val rowMinHeight = with(density) {
        maxOf(
            ExtensionRowMinHeight,
            typography.titleSmall.lineHeight.toDp() + typography.bodySmall.lineHeight.toDp() + 26.dp,
        )
    }
    var measuredRowHeightPx by remember(density, rowMinHeight) {
        mutableIntStateOf(with(density) { rowMinHeight.roundToPx() })
    }
    val stridePx = measuredRowHeightPx + with(density) { MaterialGroupDefaults.CardGap.toPx() }
    val edgeZonePx = with(density) { 72.dp.toPx() }
    val maxAutoScrollPxPerSecond = with(density) { 620.dp.toPx() }

    val extensionIds = remember(allExtensions) { allExtensions.map { it.id } }
    val hasInstallingGroup = activeExtensionInstalls.isNotEmpty()
    val hasUpdatesGroup = updatableExtensions.isNotEmpty()
    val allExtensionsStartIndex =
        (if (pullToRefreshState.isInlineSlotActive) 1 else 0) +
            (if (showLinkOpenerBanner) 1 else 0) +
            (if (hasInstallingGroup) activeExtensionInstalls.size + 2 else 0) +
            (if (hasUpdatesGroup) updatableExtensions.size + 2 else 0) +
            1

    val listCoordinates = remember { ExtensionListCoordinates() }
    val currentListCoordinates = remember { { listCoordinates.value } }
    val dragController = rememberExtensionDragController(
        extensionComponent = extensionComponent,
        listState = listState,
        extensionIds = extensionIds,
        groupStartIndex = allExtensionsStartIndex,
        stridePx = stridePx,
        edgeZonePx = edgeZonePx,
        maxAutoScrollPxPerSecond = maxAutoScrollPxPerSecond,
    )

    val cardColor = LocalSurfaceColor.current.takeIf { it != Color.Unspecified } ?: colorScheme.surface
    val cardColors = MaterialGroupDefaults.surfaceCardColors()
    val detailSelectedCardColor = colorScheme.secondaryContainer.copy(alpha = 0.55f)
    val detailSelectedCardColors = CardDefaults.cardColors(containerColor = detailSelectedCardColor)
    val searchPalette = rememberPaneSearchBarPalette(cardColor = cardColor)

    val topAndHorizontalInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, top = true, start = true, end = true)
    val horizontalInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true)
    val bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true)
    val headerShapeColors = rememberExtensionHeaderShapeColors(
        extension = extensionComponent.selectedContentExtension,
        fallbackSeed = ExtensionsHeaderShapeSeed,
    )
    val currentDragActive by rememberUpdatedState(dragController.isDragging)
    val canScrollHeader = remember(pullToRefreshState) {
        { !currentDragActive && !pullToRefreshState.isDragging }
    }
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        hideWhenCompact = compactWindow,
        canScrollExtra = canScrollHeader,
        persistKey = "extensions",
    )
    val searchScaffold = rememberPaneSearchScaffoldState(
        searchTextFieldState = viewModel.searchTextFieldState,
        canScroll = canScrollHeader,
    )
    PersistSearchBarScrollStateEffect(
        key = "extensions",
        scrollState = searchScaffold.searchBarScrollState,
    )
    LaunchedEffect(activityStatus, extensionsFocusNonce) {
        if (activityStatus?.consumeExtensionsFocusRequest(extensionsFocusNonce) == true) {
            scrollBehavior.state.heightOffset = 0f
            searchScaffold.searchBarScrollState.scrollOffset = 0f
            listState.animateScrollToItem(0)
        }
    }
    val fabExpanded by remember(listState, scrollBehavior, searchScaffold.searchBarScrollState, pullToRefreshState) {
        derivedStateOf {
            val topIndex = if (pullToRefreshState.isInlineSlotActive) 1 else 0
            scrollBehavior.effectiveCollapsedFraction < 0.05f &&
                searchScaffold.searchBarScrollState.scrollOffset >= -1f &&
                listState.firstVisibleItemIndex <= topIndex &&
                listState.firstVisibleItemScrollOffset == 0
        }
    }

    val overlayHost = LocalContentOverlayHost.current
    ExtensionsSearchScrollEffects(
        isLargeScreen = searchScaffold.isLargeScreen,
        searchBarScrollState = searchScaffold.searchBarScrollState,
        listState = listState,
    )

    val headerNestedScrollConnection = rememberTopBarAndSearchBarNestedScrollConnection(
        topBarBehavior = scrollBehavior,
        searchBarBehavior = if (!searchScaffold.isLargeScreen) searchScaffold.searchBarScrollBehavior else null,
    )
    val onCheckUpdates: () -> Unit = {
        searchScaffold.searchBarScrollState.scrollOffset = 0f
        pullToRefreshState.restart()
        triggerUpdateCheck()
    }
    val onToggleAdultExtensions: (Boolean) -> Unit = { enabled ->
        dragController.cancelDrag()
        viewModel.setShowAdultExtensions(enabled)
    }
    val onOpenAddDialog: () -> Unit = {
        viewModel.addController.open()
        onAddExtension()
    }
    val onSelectInstalledCategory: (ExtensionListCategory?) -> Unit = { next ->
        dragController.commitSettlingDrag()
        viewModel.selectedCategory = next
    }
    val bodyExtraTop: () -> Dp = {
        val topHidden = if (searchScaffold.isLargeScreen) {
            scrollBehavior.hiddenFraction
        } else {
            scrollBehavior.hiddenFraction * searchScaffold.searchBarScrollState.hiddenFraction
        }
        8.dp * topHidden
    }
    val collapsedInputField: @Composable () -> Unit = {
        ExtensionsSearchInputField(
            expanded = false,
            searchScaffold = searchScaffold,
            searchInputFieldColors = searchPalette.inputFieldColors,
            viewModel = viewModel,
        )
    }
    val expandedInputField: @Composable () -> Unit = {
        ExtensionsSearchInputField(
            expanded = true,
            searchScaffold = searchScaffold,
            searchInputFieldColors = searchPalette.inputFieldColors,
            viewModel = viewModel,
            shape = RectangleShape,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                searchScaffold.updatePaneCoordinates(coords, overlayHost)
            },
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colorScheme.surfaceContainer,
        ) {
            Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(headerNestedScrollConnection)
                    .topBarWheelScroll(scrollBehavior, expandOnly = true),
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0.dp),
                topBar = {
                    ExtensionsTopBar(
                        showBack = showBack,
                        showAdultExtensions = showAdultExtensions,
                        isLargeScreen = searchScaffold.isLargeScreen,
                        compactWindow = compactWindow,
                        headerShapeColors = headerShapeColors,
                        topAndHorizontalInsets = topAndHorizontalInsets,
                        horizontalInsets = horizontalInsets,
                        scrollBehavior = scrollBehavior,
                        searchBarState = searchScaffold.searchBarState,
                        searchBarScrollState = searchScaffold.searchBarScrollState,
                        searchBarScrollBehavior = searchScaffold.searchBarScrollBehavior,
                        collapsedSearchBarColors = searchPalette.collapsedColors,
                        searchOutlineColor = searchPalette.outlineColor,
                        isContentScrolling = { listState.isScrollInProgress },
                        paneRootCoordinates = { searchScaffold.paneRootCoords },
                        onCollapsedBoundsChanged = searchScaffold::updateCollapsedBounds,
                        onBackClick = { backStack?.popFrom(currentNavKey) },
                        overflowMenuExpanded = viewModel.overflowMenuExpanded,
                        onOverflowMenuExpandedChange = { viewModel.overflowMenuExpanded = it },
                        storeCount = extensionComponent.savedStores.size,
                        onOpenStores = { viewModel.storesDialogVisible = true },
                        onCheckUpdates = onCheckUpdates,
                        onToggleAdultExtensions = onToggleAdultExtensions,
                        collapsedSearchInputField = collapsedInputField,
                    )
                },
                floatingActionButton = {
                    ExtensionsAddFab(
                        expanded = fabExpanded,
                        insets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true, end = true),
                        onClick = onOpenAddDialog,
                    )
                },
            ) { padding ->
                val canPull = {
                    scrollBehavior.effectiveCollapsedFraction == 0f &&
                        searchScaffold.searchBarScrollState.scrollOffset >= -0.5f
                }
                val listModifier = Modifier
                    .fillMaxSize()
                    .feedScaffoldBodyPadding(
                        innerPadding = padding,
                        bottomInsets = bottomInsets,
                        extraTop = bodyExtraTop,
                        extraBottom = MaterialGroupDefaults.HorizontalPadding,
                    )
                    .windowInsetsPadding(horizontalInsets)
                    .clipToBounds()
                ExtensionsPageList(
                    isRefreshing = viewModel.isRefreshing,
                    onRefresh = triggerUpdateCheck,
                    pullToRefreshState = pullToRefreshState,
                    listState = listState,
                    canPull = canPull,
                    dragController = dragController,
                    headerPinning = headerPinning,
                    headerOffset = headerOffset,
                    pinHeaders = pinHeaders,
                    listCoordinates = listCoordinates,
                    currentListCoordinates = currentListCoordinates,
                    showLinkOpenerBanner = showLinkOpenerBanner,
                    linkOpenerStatus = linkOpenerStatus,
                    isBuildingLinkOpener = linkOpenerInstaller.isBuilding,
                    onInstallOrUpdateLinkOpener = linkOpenerInstaller::installOrUpdate,
                    activeExtensionInstalls = activeExtensionInstalls,
                    wasmCompileStatus = extensionComponent.wasmRuntimeCompileStatus,
                    wasmCompilingExtensionName = extensionComponent.wasmCompilingExtensionName,
                    updatableExtensions = updatableExtensions,
                    updatingPackageIds = extensionComponent.updatingPackageIds,
                    installedTotalCount = installedExtensions.size,
                    allExtensions = allExtensions,
                    extensionIds = extensionIds,
                    selectedCategory = selectedCategory,
                    categoryCounts = categoryCounts,
                    allExtensionsStartIndex = allExtensionsStartIndex,
                    allNotInstalledCount = allNotInstalled.size,
                    notInstalledExtensions = notInstalledExtensions,
                    selectedNotInstalledCategory = selectedNotInstalledCategory,
                    notInstalledCategoryCounts = notInstalledCategoryCounts,
                    installingPackageIds = extensionComponent.installingPackageIds,
                    showAdultExtensions = showAdultExtensions,
                    rowMinHeight = rowMinHeight,
                    onRowHeightMeasured = { height ->
                        if (height > measuredRowHeightPx) measuredRowHeightPx = height
                    },
                    activeDetailExtensionId = activeDetailExtensionId,
                    cardColor = cardColor,
                    cardColors = cardColors,
                    detailSelectedCardColor = detailSelectedCardColor,
                    detailSelectedCardColors = detailSelectedCardColors,
                    onUpdateAll = { viewModel.updateAll(onError = showMessage) },
                    onUpdatePackage = { packageId -> viewModel.updatePackage(packageId, onError = showMessage) },
                    onSelectInstalledCategory = onSelectInstalledCategory,
                    onSelectNotInstalledCategory = { viewModel.selectedNotInstalledCategory = it },
                    onOpenExtension = openExtensionDetail,
                    onOpenContentExtension = openContentExtension,
                    onInstallAvailable = { available -> viewModel.installAvailable(available, onError = showMessage) },
                    modifier = listModifier,
                )
            }
        }

        ResponsiveSearchBarOverlay(
            isLargeScreen = searchScaffold.isLargeScreen,
            searchBarState = searchScaffold.searchBarState,
            collapsedBounds = searchScaffold.collapsedSearchBarRect,
            paneBounds = if (overlayHost != null) searchScaffold.paneBoundsInOverlay else null,
            paneInfo = paneInfo,
            collapsedSearchBarColors = searchPalette.collapsedColors,
            dockedExpandedSearchBarColors = searchPalette.dockedExpandedColors,
            searchOutlineColor = searchPalette.outlineColor,
            overlayKey = "extensions-pane-search",
            inputField = expandedInputField,
            onDismiss = searchScaffold::collapse,
        ) { fillHeight ->
            ExtensionsSearchResults(
                viewModel = viewModel,
                cardColors = cardColors,
                selectedDetailCardColors = detailSelectedCardColors,
                activeDetailExtensionId = activeDetailExtensionId,
                fillHeight = fillHeight,
                bottomSpacerHeight = 0.dp,
                onOpenExtension = openExtensionDetail,
                onOpenContentExtension = openContentExtension,
                onCollapseSearch = searchScaffold::collapse,
                onMessage = showMessage,
            )
        }

        ExtensionsPageSheets(viewModel = viewModel)
    }
}

@Composable
private fun ExtensionsPageSheets(viewModel: ExtensionsViewModel) {
    if (viewModel.addController.isFlowVisible) {
        AddExtensionsBottomSheet(controller = viewModel.addController)
    }
    if (viewModel.storesDialogVisible) {
        SavedExtensionStoresSheet(viewModel = viewModel)
    }
    if (viewModel.filterSheetVisible) {
        ExtensionFilterSortSheet(
            viewModel = viewModel,
            onDismiss = { viewModel.filterSheetVisible = false },
        )
    }
}

@Composable
private fun ExtensionsAddFab(
    expanded: Boolean,
    insets: WindowInsets,
    onClick: () -> Unit,
) {
    Box(modifier = Modifier.windowInsetsPadding(insets)) {
        SmallExtendedFloatingActionButton(
            onClick = onClick,
            expanded = expanded,
            modifier = Modifier.snackbarFabAnchor("extensions-add-fab"),
            icon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_add),
                    contentDescription = "Add extension",
                )
            },
            text = {
                Text(
                    text = "Add",
                    maxLines = 1,
                    softWrap = false,
                )
            },
        )
    }
}

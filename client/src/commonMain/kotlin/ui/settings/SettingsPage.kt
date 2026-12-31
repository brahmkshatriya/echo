package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarScrollState
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_NAME
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_VERSION
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.echo.app.platform.setPlainText
import dev.brahmkshatriya.echo.app.settings.LocalAppSettings
import dev.brahmkshatriya.echo.app.settings.LocalNativeTitleBarSupported
import dev.brahmkshatriya.echo.app.settings.LocalTrayIconSupported
import dev.brahmkshatriya.echo.app.settings.ReplayGainMode
import dev.brahmkshatriya.echo.app.ui.CrashLogs
import dev.brahmkshatriya.echo.app.ui.ExtensionDetail
import dev.brahmkshatriya.echo.app.ui.ExtensionSettingsPage
import dev.brahmkshatriya.echo.app.ui.Extensions
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.SavedSettingsUiState
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import dev.brahmkshatriya.echo.app.ui.restoreTextAndSelection
import dev.brahmkshatriya.echo.app.ui.SettingsSection
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.PaneInfo
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.popFrom
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.rememberTopBarAndSearchBarNestedScrollConnection
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.extensions.AddExtensionController
import dev.brahmkshatriya.echo.app.ui.extensions.AddExtensionsBottomSheet
import dev.brahmkshatriya.echo.app.ui.extensions.EchoSettingJumpBus
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionAccountSwitcherSheet
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionsSearchScrollEffects
import dev.brahmkshatriya.echo.app.ui.extensions.LocalExtensionAuthController
import dev.brahmkshatriya.echo.app.ui.extensions.extensionSettingsPageDestinationId
import dev.brahmkshatriya.echo.app.ui.extensions.rememberPaneSearchBarPalette
import dev.brahmkshatriya.echo.app.ui.extensions.rememberPaneSearchScaffoldState
import dev.brahmkshatriya.echo.app.ui.extensions.sanitizeHttpUrl
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.player.LocalMotionEffects
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.kaudiooutput.AudioOutputSelection
import dev.brahmkshatriya.webview.platformWebViewBackends
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_close
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
enum class AppSettingsSection(
    val title: String,
) {
    Player("Player"),
    LookAndFeel("Look and Feel"),
    Other("Other"),
}

@Composable
internal fun SettingsPage(modifier: Modifier = Modifier) {
    val extensionComponent = LocalExtensionComponent.current
    val playback = LocalPlaybackComponent.current
    val settingsStore = LocalAppSettings.current
    val motionEffects = LocalMotionEffects.current
    val authController = LocalExtensionAuthController.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val paneInfo = LocalPaneInfo.current
    val overlayHost = LocalContentOverlayHost.current
    val snackbarHostState = LocalSnackbarHostState.current
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    val selectedExtension = extensionComponent.selectedContentExtension
    val outputState by playback.session.audioOutputs.state.collectAsState()
    val linkOpenerStatus by PlatformLinkOpener.status.collectAsState()
    val webViewBackends = remember { platformWebViewBackends() }
    val replayGainEnabled by remember(settingsStore) {
        derivedStateOf {
            (settingsStore?.snapshot?.replayGainMode ?: ReplayGainMode.Auto) != ReplayGainMode.Off
        }
    }
    var accountSwitcherVisible by remember { mutableStateOf(false) }
    var accountActionInFlight by remember { mutableStateOf(false) }
    var addExtensionSheetRequested by remember { mutableStateOf(false) }

    val uiSessionStore = LocalUiSessionStore.current
    val initialSettingsSearch = remember(uiSessionStore) { uiSessionStore?.settingsUiState }
    val searchTextFieldState = rememberTextFieldState(
        initialText = initialSettingsSearch?.searchQuery.orEmpty(),
    )
    LaunchedEffect(searchTextFieldState, initialSettingsSearch) {
        if (initialSettingsSearch != null && initialSettingsSearch.searchQuery.isNotEmpty() &&
            searchTextFieldState.text.toString() == initialSettingsSearch.searchQuery
        ) {
            searchTextFieldState.restoreTextAndSelection(
                value = initialSettingsSearch.searchQuery,
                selectionStart = initialSettingsSearch.searchSelectionStart,
                selectionEnd = initialSettingsSearch.searchSelectionEnd,
            )
        }
    }
    LaunchedEffect(searchTextFieldState, uiSessionStore) {
        val store = uiSessionStore ?: return@LaunchedEffect
        snapshotFlow {
            val sel = searchTextFieldState.selection
            SavedSettingsUiState(
                searchQuery = searchTextFieldState.text.toString(),
                searchSelectionStart = sel.start,
                searchSelectionEnd = sel.end,
            )
        }.collect(store::updateSettingsUiState)
    }
    val searchScaffold = rememberPaneSearchScaffoldState(searchTextFieldState = searchTextFieldState)

    val showMessage: (String) -> Unit = remember(scope, snackbarHostState) {
        { message ->
            scope.launch {
                snackbarHostState?.currentSnackbarData?.dismiss()
                snackbarHostState?.showSnackbar(message)
            }
        }
    }
    val openExternalUrl: (String) -> Unit = remember(uriHandler, showMessage) {
        { url ->
            val safeUrl = sanitizeHttpUrl(url)
            if (safeUrl == null) {
                showMessage("Unsupported link")
            } else {
                runCatching { uriHandler.openUri(safeUrl) }
                    .onFailure { showMessage("Unable to open link") }
            }
        }
    }
    val navigateBack: () -> Unit = remember(backStack, currentNavKey) {
        { backStack?.popFrom(currentNavKey) }
    }
    val openSection: (AppSettingsSection, String?) -> Unit = remember(backStack, currentNavKey) {
        { section, targetKey ->
            backStack?.navigateFrom(
                sourceKey = currentNavKey ?: backStack.lastOrNull(),
                target = SettingsSection(section, targetKey),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }
    val openExtensions: () -> Unit = remember(backStack, currentNavKey) {
        {
            backStack?.navigateFrom(
                sourceKey = currentNavKey ?: backStack.lastOrNull(),
                target = Extensions,
                isSameDestination = ::isSameAppDestination,
            )
        }
    }
    val openExtensionDetail: (String, String?) -> Unit = remember(backStack, currentNavKey) {
        { extensionId, targetKey ->
            backStack?.navigateFrom(
                sourceKey = currentNavKey ?: backStack.lastOrNull(),
                target = ExtensionDetail(extensionId, targetKey),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }
    val openExtensionSettingsPage: (String, List<String>, String, String?) -> Unit =
        remember(backStack, currentNavKey) {
            { extensionId, pageKeyPath, title, targetKey ->
                backStack?.navigateFrom(
                    sourceKey = currentNavKey ?: backStack.lastOrNull(),
                    target = ExtensionSettingsPage(
                        extensionId = extensionId,
                        pageKeyPath = pageKeyPath,
                        title = title,
                        targetSettingKey = targetKey,
                    ),
                    isSameDestination = ::isSameAppDestination,
                )
            }
        }
    val openCrashLogs: (String?) -> Unit = remember(backStack, currentNavKey) {
        { extensionId ->
            backStack?.navigateFrom(
                sourceKey = currentNavKey ?: backStack.lastOrNull(),
                target = CrashLogs(initialExtensionId = extensionId),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }

    val listState = rememberRestorableLazyListState(key = "settings")
    val compactWindow = isCompactListWindow()
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        hideWhenCompact = compactWindow,
        persistKey = "settings",
    )
    val showBack = backStack != null && backStack.size > 1
    val isSecondaryPane = paneInfo.isMultiPane && !paneInfo.isFirst
    val navIconRes = if (isSecondaryPane) Res.drawable.ic_close else Res.drawable.ic_back
    val navDescription = if (isSecondaryPane) "Close" else "Back"
    val topAndHorizontalInsets = WindowInsets.safeDrawing.paneOnly(
        paneInfo = paneInfo,
        top = true,
        start = true,
        end = true,
    )
    val horizontalInsets = WindowInsets.safeDrawing.paneOnly(
        paneInfo = paneInfo,
        start = true,
        end = true,
    )
    val cardColors = MaterialGroupDefaults.surfaceCardColors()
    val cardColor = cardColors.containerColor
    val donateColors = CardDefaults.cardColors(
        containerColor = colorScheme.secondaryContainer,
        contentColor = colorScheme.onSecondaryContainer,
    )
    val transparentCardColors = CardDefaults.cardColors(
        containerColor = Color.Transparent,
        contentColor = colorScheme.onSurface,
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val searchPalette = rememberPaneSearchBarPalette(cardColor = cardColor)
    val platformName = remember { getPlatform().name }
    val isAndroid = remember(platformName) { platformName.startsWith("Android") }
    val showAdultExtensions = extensionComponent.showAdultExtensions
    val searchableExtensions = remember(extensionComponent.extensions, showAdultExtensions) {
        if (showAdultExtensions) {
            extensionComponent.extensions
        } else {
            extensionComponent.extensions.filter { it.adultContent != EchoAdultContent.Yes }
        }
    }
    val nativeTitleBarSupported = LocalNativeTitleBarSupported.current
    val trayIconSupported = LocalTrayIconSupported.current
    val allSearchEntries = remember(
        searchableExtensions,
        isAndroid,
        outputState.selection,
        linkOpenerStatus.supported,
        webViewBackends.size,
        replayGainEnabled,
        motionEffects.supported,
        nativeTitleBarSupported,
        trayIconSupported,
    ) {
        buildSettingsSearchIndex(
            extensions = searchableExtensions,
            isAndroid = isAndroid,
            supportsDirectAudioOutput = outputState.selection == AudioOutputSelection.Direct,
            supportsLinkOpener = linkOpenerStatus.supported,
            hasMultipleWebViewBackends = webViewBackends.size > 1,
            replayGainEnabled = replayGainEnabled,
            supportsMotionEffects = motionEffects.supported,
            supportsNativeTitleBar = nativeTitleBarSupported,
            supportsTrayIcon = trayIconSupported,
        )
    }

    val openSearchTarget: (SettingsSearchTarget) -> Unit = remember(
        searchScaffold,
        openSection,
        openExtensionDetail,
        openExtensionSettingsPage,
        openExtensions,
        openCrashLogs,
    ) {
        { target ->
            searchScaffold.collapse()
            when (target) {
                is SettingsSearchTarget.Section -> {
                    EchoSettingJumpBus.requestJump(target.section, target.targetKey)
                    openSection(target.section, target.targetKey)
                }
                is SettingsSearchTarget.Extension -> {
                    if (target.pageKeyPath.isEmpty()) {
                        EchoSettingJumpBus.requestJump(target.extensionId, target.targetKey)
                        openExtensionDetail(target.extensionId, target.targetKey)
                    } else {
                        val destId = extensionSettingsPageDestinationId(target.extensionId, target.pageKeyPath)
                        EchoSettingJumpBus.requestJump(destId, target.targetKey)
                        openExtensionSettingsPage(
                            target.extensionId,
                            target.pageKeyPath,
                            target.pageTitle ?: target.pageKeyPath.last(),
                            target.targetKey,
                        )
                    }
                }
                is SettingsSearchTarget.CrashLogs -> openCrashLogs(target.extensionId)
                SettingsSearchTarget.ExtensionsList -> openExtensions()
            }
        }
    }
    val submitSearchQuery: (String) -> Unit = remember(allSearchEntries, openSearchTarget) {
        { submitted ->
            val firstMatch = filterSettingsSearchEntries(allSearchEntries, submitted).firstOrNull()
            if (firstMatch != null) {
                openSearchTarget(firstMatch.target)
            }
        }
    }

    val handleAccountAction: () -> Unit = remember(selectedExtension, openExtensions, authController, openExtensionDetail) {
        {
            when {
                selectedExtension == null -> openExtensions()
                selectedExtension.accounts.isNotEmpty() -> accountSwitcherVisible = true
                selectedExtension.authMethods.isNotEmpty() -> authController?.openLogin(selectedExtension.id)
                else -> openExtensionDetail(selectedExtension.id, null)
            }
        }
    }
    val handleManageExtension: () -> Unit = remember(selectedExtension, openExtensionDetail, openExtensions) {
        {
            if (selectedExtension != null) openExtensionDetail(selectedExtension.id, null) else openExtensions()
        }
    }
    val handleAddExtension: () -> Unit = remember {
        { addExtensionSheetRequested = true }
    }
    val handleCopyVersion: () -> Unit = remember(scope, platformName, clipboard, showMessage) {
        {
            scope.launch {
                val info = "$ECHO_APP_NAME Version: $ECHO_APP_VERSION\nPlatform: $platformName"
                try {
                    clipboard.setPlainText(info)
                    showMessage("Copied version info")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    showMessage("Unable to copy version info")
                }
            }
        }
    }

    ExtensionsSearchScrollEffects(
        isLargeScreen = searchScaffold.isLargeScreen,
        searchBarScrollState = searchScaffold.searchBarScrollState,
        listState = listState,
    )
    val headerNestedScrollConnection = rememberTopBarAndSearchBarNestedScrollConnection(
        topBarBehavior = scrollBehavior,
        searchBarBehavior = if (!searchScaffold.isLargeScreen) searchScaffold.searchBarScrollBehavior else null,
    )
    val collapsedInputField: @Composable () -> Unit = {
        SettingsSearchInputField(
            expanded = false,
            searchScaffold = searchScaffold,
            colors = searchPalette.inputFieldColors,
            onSearch = submitSearchQuery,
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
                    SettingsSearchTopBar(
                        isLargeScreen = searchScaffold.isLargeScreen,
                        compactWindow = compactWindow,
                        showBack = showBack,
                        navIconRes = navIconRes,
                        navDescription = navDescription,
                        topAndHorizontalInsets = topAndHorizontalInsets,
                        horizontalInsets = horizontalInsets,
                        scrollBehavior = scrollBehavior,
                        searchBarState = searchScaffold.searchBarState,
                        searchBarScrollState = searchScaffold.searchBarScrollState,
                        searchBarScrollBehavior = searchScaffold.searchBarScrollBehavior,
                        collapsedSearchBarColors = searchPalette.collapsedColors,
                        searchOutlineColor = searchPalette.outlineColor,
                        paneRootCoordinates = { searchScaffold.paneRootCoords },
                        onCollapsedRectChanged = searchScaffold::updateCollapsedBounds,
                        isContentScrolling = { listState.isScrollInProgress },
                        onNavigateBack = navigateBack,
                        onEasterEgg = showMessage,
                        searchInputField = collapsedInputField,
                    )
                },
            ) { innerPadding ->
                SettingsMainListBody(
                    listState = listState,
                    innerPadding = innerPadding,
                    paneInfo = paneInfo,
                    horizontalInsets = horizontalInsets,
                    isLargeScreen = searchScaffold.isLargeScreen,
                    scrollBehavior = scrollBehavior,
                    searchBarScrollState = searchScaffold.searchBarScrollState,
                    selectedExtension = selectedExtension,
                    platformName = platformName,
                    cardColors = cardColors,
                    donateColors = donateColors,
                    transparentCardColors = transparentCardColors,
                    cardElevation = cardElevation,
                    socialContainerColor = cardColor,
                    onAccountAction = handleAccountAction,
                    onManageExtension = handleManageExtension,
                    onOpenSection = { section -> openSection(section, null) },
                    onOpenExtensions = openExtensions,
                    onAddExtension = handleAddExtension,
                    onOpenExternalUrl = openExternalUrl,
                    onCopyVersion = handleCopyVersion,
                )
            }
        }

        SettingsSearchOverlayHost(
            searchScaffold = searchScaffold,
            searchPalette = searchPalette,
            allEntries = allSearchEntries,
            installedExtensions = searchableExtensions,
            paneBounds = if (overlayHost != null) searchScaffold.paneBoundsInOverlay else null,
            paneInfo = paneInfo,
            cardColors = cardColors,
            onSearchSubmit = submitSearchQuery,
            onSelectTarget = openSearchTarget,
        )
    }

    if (addExtensionSheetRequested) {
        SettingsAddExtensionSheetHost(
            onDismissed = { addExtensionSheetRequested = false },
        )
    }

    if (accountSwitcherVisible && selectedExtension != null) {
        val runAccountAction: (suspend () -> Unit) -> Unit = { block ->
            if (!accountActionInFlight) {
                accountActionInFlight = true
                scope.launch {
                    try {
                        block()
                    } finally {
                        accountActionInFlight = false
                    }
                }
            }
        }
        ExtensionAccountSwitcherSheet(
            extension = selectedExtension,
            isBusy = accountActionInFlight,
            onDismiss = { if (!accountActionInFlight) accountSwitcherVisible = false },
            onSelectAccount = { accountId ->
                runAccountAction {
                    extensionComponent.selectAccount(selectedExtension.id, accountId).onSuccess {
                        accountSwitcherVisible = false
                        if (accountId == null) showMessage("Switched to incognito")
                    }.onFailure { err ->
                        showMessage(err.message ?: "Failed to switch account")
                    }
                }
            },
            onSignOut = { account ->
                runAccountAction {
                    extensionComponent.signOutAccount(selectedExtension.id, account.id).onSuccess {
                        accountSwitcherVisible = false
                        showMessage("Signed out of ${account.name}")
                    }.onFailure { err ->
                        showMessage(err.message ?: "Failed to sign out")
                    }
                }
            },
            onAddAccount = {
                if (accountActionInFlight) return@ExtensionAccountSwitcherSheet
                accountSwitcherVisible = false
                authController?.openLogin(selectedExtension.id)
            },
        )
    }
}

@Composable
private fun SettingsAddExtensionSheetHost(
    onDismissed: () -> Unit,
) {
    val extensionComponent = LocalExtensionComponent.current
    val scope = rememberCoroutineScope()
    val controller = remember(extensionComponent, scope) {
        AddExtensionController(extensionComponent, scope).also { it.open() }
    }
    LaunchedEffect(controller) {
        snapshotFlow { controller.isFlowVisible }.first { !it }
        onDismissed()
    }
    if (controller.isFlowVisible) {
        AddExtensionsBottomSheet(controller = controller)
    }
}

@Composable
private fun SettingsMainListBody(
    listState: LazyListState,
    innerPadding: PaddingValues,
    paneInfo: PaneInfo,
    horizontalInsets: WindowInsets,
    isLargeScreen: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollState: SearchBarScrollState,
    selectedExtension: ManagedExtension?,
    platformName: String,
    cardColors: CardColors,
    donateColors: CardColors,
    transparentCardColors: CardColors,
    cardElevation: CardElevation,
    socialContainerColor: Color,
    onAccountAction: () -> Unit,
    onManageExtension: () -> Unit,
    onOpenSection: (AppSettingsSection) -> Unit,
    onOpenExtensions: () -> Unit,
    onAddExtension: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onCopyVersion: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .feedScaffoldBodyPadding(
                innerPadding = innerPadding,
                bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true),
                extraTop = {
                    val topHidden = if (isLargeScreen) {
                        scrollBehavior.hiddenFraction
                    } else {
                        scrollBehavior.hiddenFraction * searchBarScrollState.hiddenFraction
                    }
                    8.dp * topHidden
                },
                extraBottom = MaterialGroupDefaults.HorizontalPadding,
            )
            .windowInsetsPadding(horizontalInsets),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
        ) {
            settingsPageListContent(
                listState = listState,
                selectedExtension = selectedExtension,
                platformName = platformName,
                cardColors = cardColors,
                donateColors = donateColors,
                transparentCardColors = transparentCardColors,
                cardElevation = cardElevation,
                socialContainerColor = socialContainerColor,
                onAccountAction = onAccountAction,
                onManageExtension = onManageExtension,
                onOpenSection = onOpenSection,
                onOpenExtensions = onOpenExtensions,
                onAddExtension = onAddExtension,
                onOpenExternalUrl = onOpenExternalUrl,
                onCopyVersion = onCopyVersion,
            )
        }

        LazyListFastScrollbar(
            listState = listState,
            resetKey = "echo-settings",
            gutterWidth = MaterialGroupDefaults.HorizontalPadding,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .padding(vertical = 4.dp),
        )
    }
}

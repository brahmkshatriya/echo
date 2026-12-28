package dev.brahmkshatriya.echo.app.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.scene.SceneStrategy
import androidx.navigationevent.NavigationEventTransitionState
import androidx.savedstate.serialization.SavedStateConfiguration
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent.ResolvedDeepLink
import dev.brahmkshatriya.echo.app.extensions.WasmRuntimeCompileStatus
import dev.brahmkshatriya.echo.app.platform.AppDropTargetContainer
import dev.brahmkshatriya.echo.app.platform.LocalWindowAttentionRequester
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.PlaybackComponent
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.ReplayGainConfig
import dev.brahmkshatriya.echo.app.settings.LocalAppSettings
import dev.brahmkshatriya.echo.app.settings.rememberAppSettingsStore
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import dev.brahmkshatriya.echo.app.ui.components.BetterNavDisplay
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.ContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.components.LocalAppContentPadding
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalMultiPaneAnimationTracker
import dev.brahmkshatriya.echo.app.ui.components.LocalMultiPaneSettledWidthDeltaPx
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarFabAnchors
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MultiPaneAnimationTracker
import dev.brahmkshatriya.echo.app.ui.components.MultiPaneScene
import dev.brahmkshatriya.echo.app.ui.components.PageMaskedContainer
import dev.brahmkshatriya.echo.app.ui.components.SnackbarFabAnchors
import dev.brahmkshatriya.echo.app.ui.components.defaultMainRoute
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.popToMain
import dev.brahmkshatriya.echo.app.ui.components.rememberBetterSheet
import dev.brahmkshatriya.echo.app.ui.components.rememberMaxPaneCount
import dev.brahmkshatriya.echo.app.ui.components.rememberMultiPaneResizeState
import dev.brahmkshatriya.echo.app.ui.components.rememberMultiPaneSceneStrategy
import dev.brahmkshatriya.echo.app.ui.components.routeResolvedDeepLinkTarget
import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.ui.errors.AppErrorReport
import dev.brahmkshatriya.echo.app.ui.errors.AppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.CrashLogsPage
import dev.brahmkshatriya.echo.app.ui.errors.ErrorDetailsPage
import dev.brahmkshatriya.echo.app.ui.errors.ErrorDetailsRequest
import dev.brahmkshatriya.echo.app.ui.errors.LocalAppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.LocalOpenErrorDetails
import dev.brahmkshatriya.echo.app.ui.errors.dispatchErrorSnackbarAction
import dev.brahmkshatriya.echo.app.ui.errors.formatExtensionSubtitle
import dev.brahmkshatriya.echo.app.ui.errors.report
import dev.brahmkshatriya.echo.app.ui.errors.resolveErrorSnackbar
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionAccountSwitcherSheet
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionAuthController
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionAuthModalHost
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionDetailPage
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionWebViewOverlay
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionsPage
import dev.brahmkshatriya.echo.app.ui.extensions.HiddenExtensionWebViewHost
import dev.brahmkshatriya.echo.app.ui.extensions.LocalExtensionAuthController
import dev.brahmkshatriya.echo.app.ui.feed.FeedPage
import dev.brahmkshatriya.echo.app.ui.feed.isSameTarget
import dev.brahmkshatriya.echo.app.ui.main.LocalMainSearchExpandRequests
import dev.brahmkshatriya.echo.app.ui.main.MainRoute
import dev.brahmkshatriya.echo.app.ui.main.MainSideNavigation
import dev.brahmkshatriya.echo.app.ui.main.rememberMainNavigationHiddenProgress
import dev.brahmkshatriya.echo.app.ui.main.useBottomNavigationBar
import dev.brahmkshatriya.echo.app.ui.media.MediaPage
import dev.brahmkshatriya.echo.app.ui.player.MiniPlayerBottomGap
import dev.brahmkshatriya.echo.app.ui.player.MiniPlayerHeight
import dev.brahmkshatriya.echo.app.ui.player.PlayerBottomSheet
import dev.brahmkshatriya.echo.app.ui.player.applyPlayerTranslation
import dev.brahmkshatriya.echo.app.ui.player.rememberPlayerPresentationState
import dev.brahmkshatriya.echo.app.ui.settings.AppSettingsSection
import dev.brahmkshatriya.echo.app.ui.settings.SettingsPage
import dev.brahmkshatriya.echo.app.ui.settings.SettingsSectionPage
import dev.brahmkshatriya.echo.app.ui.shortcuts.BindAppContentShortcuts
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.LocalEchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.MainSearchExpandSignal
import dev.brahmkshatriya.echo.app.ui.shortcuts.NavForwardHistory
import dev.brahmkshatriya.echo.app.ui.shortcuts.ShortcutTextInputTracker
import dev.brahmkshatriya.echo.app.ui.theme.EchoTheme
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlin.time.Clock

private var lastAppNavId = 0L

internal fun nextAppNavId(): Long {
    val candidate = Clock.System.now().toEpochMilliseconds() shl 16
    val next = if (candidate > lastAppNavId) candidate else lastAppNavId + 1L
    lastAppNavId = next
    return next
}


@Serializable
sealed interface AppNavKey : NavKey
@Serializable
data class Main(val route: MainRoute) : AppNavKey
@Serializable
data class Media(
    val extensionId: String,
    val item: MediaItem,
    val loaded: Boolean = false,
    val navId: Long = nextAppNavId(),
) : AppNavKey
@Serializable
data class Feed(
    val extensionId: String,
    val ref: FeedRef,
    val title: String,
    val subtitle: String? = null,
    val accentImage: ImageSource? = null,
    val accentHexColor: String? = null,
    val accentSeedKey: String? = null,
    val navId: Long = nextAppNavId(),
) : AppNavKey
@Serializable
data object Extensions : AppNavKey
@Serializable
data class ExtensionDetail(
    val extensionId: String,
    val targetSettingKey: String? = null,
    val navId: Long = nextAppNavId(),
) : AppNavKey
@Serializable
data object Settings : AppNavKey
@Serializable
data class SettingsSection(
    val section: AppSettingsSection,
    val targetSettingKey: String? = null,
) : AppNavKey
@Serializable
data class CrashLogs(
    val initialExtensionId: String? = null,
    val initialAppOnly: Boolean = false,
    val navId: Long = nextAppNavId(),
) : AppNavKey
@Serializable
private data object AppShell : AppNavKey
@Serializable
private data class ErrorDetails(
    val header: String,
    val title: String,
    val details: String,
    val subtitle: String? = null,
) : AppNavKey
@Serializable
private data class ExtensionWebView(val requestId: Long) : AppNavKey

internal fun isSameAppDestination(existing: NavKey, next: NavKey): Boolean = when (existing) {
    is Media if next is Media ->
        existing.extensionId == next.extensionId &&
            existing.item.id == next.item.id &&
            existing.item::class == next.item::class
    is Feed if next is Feed ->
        existing.extensionId == next.extensionId && existing.ref.isSameTarget(next.ref)
    is ExtensionDetail if next is ExtensionDetail ->
        existing.extensionId == next.extensionId && existing.targetSettingKey == next.targetSettingKey
    is SettingsSection if next is SettingsSection ->
        existing.section == next.section && existing.targetSettingKey == next.targetSettingKey
    is CrashLogs if next is CrashLogs ->
        existing.initialExtensionId == next.initialExtensionId && existing.initialAppOnly == next.initialAppOnly
    else -> existing == next
}

private fun resolveMainRouteForExtension(
    currentRoute: MainRoute?,
    extension: ManagedExtension?,
): MainRoute = when {
    extension == null -> currentRoute ?: MainRoute.Home
    currentRoute == MainRoute.Home && Capability.HomeFeed in extension.capabilities -> MainRoute.Home
    currentRoute == MainRoute.Library && Capability.LibraryFeed in extension.capabilities -> MainRoute.Library
    currentRoute == MainRoute.Search && Capability.SearchFeed in extension.capabilities -> MainRoute.Search
    else -> extension.defaultMainRoute()
}

@OptIn(ExperimentalSerializationApi::class)
private val module = SerializersModule {
    polymorphic(NavKey::class) { subclassesOfSealed<AppNavKey>() }
}
private val config = SavedStateConfiguration { serializersModule = module }

val LocalPlaybackComponent = staticCompositionLocalOf<PlaybackComponent> {
    error("The app entry point must provide a playback component")
}

@Composable
fun App() {
    val playback = LocalPlaybackComponent.current
    val extensionComponent = LocalExtensionComponent.current
    val settingsStore = LocalAppSettings.current
        ?: rememberAppSettingsStore(storage = extensionComponent.storage)
    val existingOwner = LocalViewModelStoreOwner.current
    val fallbackOwner = if (existingOwner == null) rememberViewModelStoreOwner(parent = null) else null
    val rootViewModelStoreOwner = existingOwner ?: requireNotNull(fallbackOwner)
    val externalShortcutController = LocalEchoShortcutController.current
    val shortcutController = externalShortcutController ?: remember {
        EchoShortcutController(allowFullscreenShortcut = true)
    }
    CompositionLocalProvider(
        LocalViewModelStoreOwner provides rootViewModelStoreOwner,
        LocalAppSettings provides settingsStore,
        LocalEchoShortcutController provides shortcutController,
    ) {
        EchoTheme {
            ShortcutTextInputTracker(
                controller = shortcutController,
                attachComposeKeyListeners = externalShortcutController == null,
            ) {
                AppRoot(playback.session, shortcutController)
            }
        }
    }
}

@Composable
private fun AppRoot(
    session: PlayerSession,
    shortcutController: EchoShortcutController,
) {
    val pages = rememberNavBackStack(config, AppShell)
    val extensionComponent = LocalExtensionComponent.current
    val rootScope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val showAuthMessage: (String) -> Unit = remember(rootScope, extensionComponent) {
        { message ->
            rootScope.launch {
                extensionComponent.postMessage("echo", message)
            }
        }
    }
    val openAuthUrl: (String) -> Unit = remember(uriHandler, showAuthMessage) {
        { url ->
            runCatching { uriHandler.openUri(url) }
                .onFailure { showAuthMessage("Unable to open link") }
        }
    }
    val extensionAuthController = remember(extensionComponent, rootScope, showAuthMessage) {
        ExtensionAuthController(
            extensionComponent = extensionComponent,
            scope = rootScope,
            showMessage = showAuthMessage,
        )
    }
    val activeWebView = extensionComponent.activeWebViewRequest
    val windowInfo = LocalWindowInfo.current
    val attentionRequester = LocalWindowAttentionRequester.current
    val isWindowFocused = windowInfo.isWindowFocused
    val topRootPage = pages.lastOrNull()
    val hasAuthModal = extensionAuthController.authChooserExtensionId != null ||
        extensionAuthController.activeFormLogin != null ||
        extensionAuthController.activeOAuthLogin != null
    SideEffect {
        val onAppShell = topRootPage is AppShell
        shortcutController.allowAppShortcuts = onAppShell && !hasAuthModal
        shortcutController.allowBackShortcut = topRootPage !is ExtensionWebView
        shortcutController.allowFallbackShortcuts = onAppShell && !hasAuthModal
    }
    LaunchedEffect(activeWebView?.id) {
        if (activeWebView != null) {
            val target = ExtensionWebView(activeWebView.id)
            if (pages.lastOrNull() != target) {
                pages.removeAll { it is ExtensionWebView }
                pages.add(target)
            }
        } else {
            pages.removeAll { it is ExtensionWebView }
        }
    }
    LaunchedEffect(activeWebView?.id, attentionRequester) {
        if (activeWebView == null) {
            attentionRequester?.clearAttention()
        } else if (!windowInfo.isWindowFocused) {
            val extName = extensionComponent.get(activeWebView.extensionId)?.name ?: activeWebView.extensionId
            attentionRequester?.requestAttention(extName)
        }
    }
    LaunchedEffect(isWindowFocused, attentionRequester) {
        if (isWindowFocused) {
            attentionRequester?.clearAttention()
        }
    }
    DisposableEffect(attentionRequester) {
        onDispose { attentionRequester?.clearAttention() }
    }
    val openErrorDetails: (ErrorDetailsRequest) -> Unit = remember(pages) {
        { request ->
            pages.add(
                ErrorDetails(
                    header = request.header,
                    title = request.title,
                    details = request.details,
                    subtitle = request.subtitle,
                ),
            )
        }
    }
    CompositionLocalProvider(
        LocalExtensionAuthController provides extensionAuthController,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            HiddenExtensionWebViewHost(
                requests = extensionComponent.backgroundWebViewRequests,
                preferredBackendId = extensionComponent.preferredWebViewBackendId,
                onComplete = extensionComponent::completeWebView,
                onFail = extensionComponent::failWebView,
            )
            BetterNavDisplay(pages, rememberUpdatedState(true), Modifier.fillMaxSize()) {
                entry<AppShell> {
                    val shellOwner = LocalViewModelStoreOwner.current
                    CompositionLocalProvider(
                        LocalMainBackStack provides null,
                        LocalAppShellViewModelStoreOwner provides shellOwner,
                        LocalOpenErrorDetails provides openErrorDetails,
                    ) {
                        AppContent(session, shortcutController, openErrorDetails)
                    }
                }
                entry<ErrorDetails> { error ->
                    ErrorDetailsPage(
                        title = error.title,
                        details = error.details,
                        header = error.header,
                        subtitle = error.subtitle,
                    )
                }
                entry<ExtensionWebView> { key ->
                    ExtensionWebViewRoute(
                        key = key,
                        pages = pages,
                    )
                }
            }
            ExtensionAuthModalHost(
                controller = extensionAuthController,
                extensionComponent = extensionComponent,
                onOpenUrl = openAuthUrl,
            )
        }
    }
}

@Composable
private fun ExtensionWebViewRoute(
    key: ExtensionWebView,
    pages: NavBackStack<NavKey>,
) {
    val extensionComponent = LocalExtensionComponent.current
    val rememberedRequest = remember(key.requestId) {
        extensionComponent.activeWebViewRequest?.takeIf { it.id == key.requestId }
    }
    val rememberedExtensionName = remember(key.requestId) {
        rememberedRequest?.let { req ->
            extensionComponent.get(req.extensionId)?.name ?: req.extensionId
        }.orEmpty()
    }
    val isOnBackStack = pages.contains(key)
    LaunchedEffect(key.requestId, isOnBackStack) {
        if (!isOnBackStack && extensionComponent.activeWebViewRequest?.id == key.requestId) {
            extensionComponent.cancelWebView(key.requestId)
        }
    }
    DisposableEffect(key.requestId) {
        onDispose {
            if (!pages.contains(key) && extensionComponent.activeWebViewRequest?.id == key.requestId) {
                extensionComponent.cancelWebView(key.requestId)
            }
        }
    }
    if (rememberedRequest != null) {
        ExtensionWebViewOverlay(
            request = rememberedRequest,
            extensionName = rememberedExtensionName,
            preferredBackendId = extensionComponent.preferredWebViewBackendId,
            onComplete = { result -> extensionComponent.completeWebView(rememberedRequest.id, result) },
            onCancel = { extensionComponent.cancelWebView(rememberedRequest.id) },
            onFail = { error -> extensionComponent.failWebView(rememberedRequest.id, error) },
        )
    } else {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colorScheme.surfaceContainer,
        ) {}
    }
}

@Composable
private fun AppContent(
    session: PlayerSession,
    shortcutController: EchoShortcutController,
    onViewError: (ErrorDetailsRequest) -> Unit,
) {
    val initialSheetValue = when {
        !session.hasQueue -> SheetValue.Hidden
        session.pendingExpandPlayer -> SheetValue.Expanded
        else -> SheetValue.PartiallyExpanded
    }
    val betterSheet = rememberBetterSheet(MiniPlayerHeight, initialSheetValue)
    val playerPresentation = rememberPlayerPresentationState()
    val backStack = rememberNavBackStack(config, Main(MainRoute.Home))
    val forwardHistory = remember(backStack) { NavForwardHistory(backStack.toList()) }
    LaunchedEffect(backStack, forwardHistory) {
        snapshotFlow { backStack.toList() }.collect { entries ->
            forwardHistory.sync(entries)
        }
    }
    val maxPanes = rememberMaxPaneCount()
    val resizeState = rememberMultiPaneResizeState()
    val multiPaneStrategy = rememberMultiPaneSceneStrategy<NavKey>(maxPanes, resizeState)
    val sceneStrategies = remember(multiPaneStrategy) { listOf(multiPaneStrategy) }
    val isNavigationVisible = backStack.firstOrNull() is Main && backStack.size <= maxPanes
    val wasNavigationVisible = backStack.firstOrNull() is Main && backStack.size == maxPanes + 1
    val showNavigationBar = useBottomNavigationBar()
    val navBackTransitionState = remember {
        mutableStateOf<NavigationEventTransitionState>(NavigationEventTransitionState.Idle)
    }
    val navigationHiddenProgress = rememberMainNavigationHiddenProgress(
        isNavigationVisible,
        wasNavigationVisible,
        { !betterSheet.isExpandedState.value },
        navBackTransitionState,
    )
    val railWidthState = animateDpAsState(if (showNavigationBar) 0.dp else 72.dp, tween())
    val barHeightState = animateDpAsState(if (showNavigationBar) 64.dp else 0.dp, tween())
    val animatedStartPaddingState = remember(railWidthState, navigationHiddenProgress) {
        derivedStateOf(structuralEqualityPolicy()) {
            val visibility = 1f - navigationHiddenProgress.value
            (railWidthState.value * visibility).coerceAtLeast(0.dp)
        }
    }
    val density = LocalDensity.current
    val displayInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val safeDrawingInsets = WindowInsets.safeDrawing
    val playerBottomPaddingState = remember(barHeightState, navigationHiddenProgress) {
        derivedStateOf(structuralEqualityPolicy()) {
            val visibility = 1f - navigationHiddenProgress.value
            (barHeightState.value * visibility).coerceAtLeast(0.dp)
        }
    }
    val bottomContentPadding = remember(
        betterSheet,
        playerBottomPaddingState,
        density,
        displayInsets,
        safeDrawingInsets,
    ) {
        val miniPlayerPadding = betterSheet.peekHeight + MiniPlayerBottomGap
        derivedStateOf(structuralEqualityPolicy()) {
            val visibleFraction = (1f + betterSheet.progressState.value).coerceIn(0f, 1f)
            val sheetPadding = miniPlayerPadding * visibleFraction
            val chromeBottomPx = with(density) { (playerBottomPaddingState.value + sheetPadding).roundToPx() }
            val displayBottom = displayInsets.getBottom(density)
            val safeBottom = safeDrawingInsets.getBottom(density)
            with(density) {
                (displayBottom + chromeBottomPx - safeBottom).coerceAtLeast(0).toDp()
            }
        }
    }
    val contentPadding = remember(animatedStartPaddingState, bottomContentPadding) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) =
                if (layoutDirection == LayoutDirection.Ltr) animatedStartPaddingState.value else 0.dp

            override fun calculateTopPadding() = 0.dp

            override fun calculateRightPadding(layoutDirection: LayoutDirection) =
                if (layoutDirection == LayoutDirection.Rtl) animatedStartPaddingState.value else 0.dp

            override fun calculateBottomPadding() = bottomContentPadding.value
        }
    }

    val extensionComponent = LocalExtensionComponent.current
    val playbackBridge = LocalExtensionPlaybackBridge.current
    val appSettings = LocalAppSettings.current
    val appScope = rememberCoroutineScope()

    LaunchedEffect(
        playbackBridge,
        appSettings?.loaded,
        appSettings?.snapshot?.streamQuality,
        appSettings?.snapshot?.autoStartRadio,
        appSettings?.snapshot?.keepPlayerQueue,
        appSettings?.snapshot?.stopPlayerOnTaskRemoved,
        appSettings?.snapshot?.audioFadeSeconds,
        appSettings?.snapshot?.replayGainMode,
        appSettings?.snapshot?.replayGainPreampDb,
        appSettings?.snapshot?.replayGainFallbackPreampDb,
        appSettings?.snapshot?.replayGainPreventClipping,
        appSettings?.snapshot?.preferredPlayerExtensionId,
    ) {
        if (appSettings == null || !appSettings.loaded) return@LaunchedEffect
        val snapshot = appSettings.snapshot
        playbackBridge.preferredStreamQuality = snapshot.streamQuality
        playbackBridge.preferredPlayerExtensionId = snapshot.preferredPlayerExtensionId
        playbackBridge.autoStartRadio = snapshot.autoStartRadio
        playbackBridge.setKeepPlayerQueue(snapshot.keepPlayerQueue)
        playbackBridge.session.stopPlayerOnTaskRemoved = snapshot.stopPlayerOnTaskRemoved
        playbackBridge.session.engine.setAudioFadeDurationMs(snapshot.audioFadeSeconds * 1_000L)
        playbackBridge.session.engine.setReplayGainConfig(
            ReplayGainConfig(
                mode = snapshot.replayGainMode,
                preampDb = snapshot.replayGainPreampDb,
                fallbackPreampDb = snapshot.replayGainFallbackPreampDb,
                preventClipping = snapshot.replayGainPreventClipping,
            ),
        )
    }
    val linkOpenerStatus by PlatformLinkOpener.status.collectAsState()
    var lastPromptedLinkRuleKey by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    val onExtensionsScreen by remember(backStack, maxPanes) {
        derivedStateOf {
            backStack.takeLast(maxPanes).any { it is Extensions || it is ExtensionDetail }
        }
    }

    val selectedExtensionId = extensionComponent.selectedContentExtensionId
    var lastSelectedExtensionId by remember { mutableStateOf(selectedExtensionId) }
    var suppressExtensionResetForId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedExtensionId) {
        val previous = lastSelectedExtensionId
        lastSelectedExtensionId = selectedExtensionId
        if (selectedExtensionId != null && selectedExtensionId == suppressExtensionResetForId) {
            suppressExtensionResetForId = null
            return@LaunchedEffect
        }
        if (previous != null && selectedExtensionId != previous && !onExtensionsScreen) {
            val currentRoute = (backStack.firstOrNull() as? Main)?.route
            val targetRoute = resolveMainRouteForExtension(
                currentRoute = currentRoute,
                extension = extensionComponent.selectedContentExtension,
            )
            backStack.popToMain(targetRoute)
            forwardHistory.clear(backStack.toList())
        }
    }

    val authController = LocalExtensionAuthController.current
    val appErrorReporter = rememberAppErrorReporter(
        scope = appScope,
        betterSheet = betterSheet,
        extensionComponent = extensionComponent,
        authController = authController,
        backStack = backStack,
        onViewError = onViewError,
    )

    LaunchedEffect(extensionComponent, playbackBridge, betterSheet.snackBarHostState, appErrorReporter) {
        extensionComponent.resolvedDeepLinks.collect { resolved ->
            handleResolvedDeepLink(
                resolved = resolved,
                extensionComponent = extensionComponent,
                playbackBridge = playbackBridge,
                betterSheet = betterSheet,
                backStack = backStack,
                errorReporter = appErrorReporter,
                onSuppressExtensionReset = { suppressExtensionResetForId = it },
            )
        }
    }

    LaunchedEffect(extensionComponent.wasmRuntimeCompileStatus, extensionComponent.wasmCompilingExtensionName) {
        when (extensionComponent.wasmRuntimeCompileStatus) {
            WasmRuntimeCompileStatus.Idle -> Unit
            WasmRuntimeCompileStatus.CompilingRuntime -> {
                betterSheet.snackBarHostState.currentSnackbarData?.dismiss()
                betterSheet.snackBarHostState.showSnackbar(
                    message = "Cold-compiling Wasm runtime…",
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            WasmRuntimeCompileStatus.CompilingExtension -> {
                val targetName = extensionComponent.wasmCompilingExtensionName
                val message = if (targetName != null) {
                    "Cold-compiling $targetName (Wasm)…"
                } else {
                    "Cold-compiling Wasm extension…"
                }
                betterSheet.snackBarHostState.currentSnackbarData?.dismiss()
                betterSheet.snackBarHostState.showSnackbar(
                    message = message,
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            WasmRuntimeCompileStatus.Completed -> {
                betterSheet.snackBarHostState.currentSnackbarData?.dismiss()
                try {
                    betterSheet.snackBarHostState.showSnackbar(
                        message = "Wasm compilation complete",
                        withDismissAction = true,
                        duration = SnackbarDuration.Short,
                    )
                } finally {
                    extensionComponent.acknowledgeWasmRuntimeCompileCompleted()
                }
            }
        }
    }

    LaunchedEffect(extensionComponent, betterSheet.snackBarHostState) {
        snapshotFlow { extensionComponent.pendingMessages.firstOrNull() }
            .collect { pending ->
                if (pending != null) {
                    val actionClicked = try {
                        betterSheet.snackBarHostState.currentSnackbarData?.dismiss()
                        val result = betterSheet.snackBarHostState.showSnackbar(
                            message = pending.text,
                            actionLabel = pending.actionLabel,
                            withDismissAction = true,
                            duration = SnackbarDuration.Short,
                        )
                        result == SnackbarResult.ActionPerformed
                    } catch (e: CancellationException) {
                        extensionComponent.resolveMessage(pending.id, actionClicked = false)
                        throw e
                    }
                    extensionComponent.resolveMessage(
                        pending.id,
                        actionClicked = actionClicked,
                    )
                }
            }
    }

    LaunchedEffect(
        linkOpenerStatus.needsUpdate,
        linkOpenerStatus.ruleCount,
        linkOpenerStatus.installed,
        onExtensionsScreen,
    ) {
        if (!linkOpenerStatus.requiresUserInstall || !linkOpenerStatus.needsUpdate) return@LaunchedEffect
        if (onExtensionsScreen) return@LaunchedEffect
        val key = linkOpenerStatus.ruleCount to linkOpenerStatus.installed
        if (lastPromptedLinkRuleKey == key) return@LaunchedEffect
        lastPromptedLinkRuleKey = key
        val label = if (linkOpenerStatus.installed) "Update" else "Install"
        val message = if (linkOpenerStatus.installed) {
            "Update Echo Link Opener for extension links"
        } else {
            "Install Echo Link Opener to open extension links"
        }
        val result = betterSheet.snackBarHostState.showSnackbar(
            message = message,
            actionLabel = label,
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) {
            appScope.launch {
                PlatformLinkOpener.installOrUpdate()
                    .onFailure { err ->
                        appErrorReporter.report(
                            error = err,
                            fallbackMessage = "Could not build Echo Link Opener",
                            header = "Error",
                        )
                    }
            }
        }
    }

    LaunchedEffect(linkOpenerStatus.clipboardUrlDetected) {
        if (!linkOpenerStatus.clipboardUrlDetected) return@LaunchedEffect
        val result = betterSheet.snackBarHostState.showSnackbar(
            message = "Link detected in clipboard",
            actionLabel = "Open",
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            val url = PlatformLinkOpener.readClipboardUrlIfSupported()
            if (url != null) {
                appScope.launch {
                    extensionComponent.handleIncomingUrl(url)
                }
            }
        }
    }

    val snackbarFabAnchors = remember { SnackbarFabAnchors() }
    val targetStartPadding by rememberUpdatedState(
        if (!showNavigationBar && isNavigationVisible) 72.dp else 0.dp,
    )
    val multiPaneSettledWidthDeltaPx = remember(animatedStartPaddingState, density) {
        {
            Snapshot.withoutReadObservation {
                with(density) {
                    animatedStartPaddingState.value.roundToPx() - targetStartPadding.roundToPx()
                }
            }
        }
    }

    val windowOverlayHost = remember { ContentOverlayHost() }
    val multiPaneAnimationTracker = remember { MultiPaneAnimationTracker() }
    val searchExpandRequests = remember { MainSearchExpandSignal() }
    var accountSwitcherVisible by remember { mutableStateOf(false) }

    BindAppContentShortcuts(
        controller = shortcutController,
        session = session,
        betterSheet = betterSheet,
        presentation = playerPresentation,
        windowOverlayHost = windowOverlayHost,
        backStack = backStack,
        forwardHistory = forwardHistory,
        searchExpandSignal = searchExpandRequests,
        fullscreenControl = LocalWindowFullscreenControl.current,
    )

    CompositionLocalProvider(
        LocalMainBackStack provides backStack,
        LocalSnackbarHostState provides betterSheet.snackBarHostState,
        LocalAppErrorReporter provides appErrorReporter,
        LocalSnackbarFabAnchors provides snackbarFabAnchors,
        LocalMultiPaneSettledWidthDeltaPx provides multiPaneSettledWidthDeltaPx,
        LocalMultiPaneAnimationTracker provides multiPaneAnimationTracker,
        LocalMainSearchExpandRequests provides searchExpandRequests,
    ) {
        PlayerBottomSheet(
            controls = session,
            betterSheet = betterSheet,
            presentation = playerPresentation,
            startPaddingState = animatedStartPaddingState,
            bottomPaddingState = playerBottomPaddingState,
            overlayHost = windowOverlayHost,
            onViewError = onViewError,
        ) {
            val navStartPadding = remember(animatedStartPaddingState) {
                object : PaddingValues {
                    override fun calculateLeftPadding(layoutDirection: LayoutDirection) =
                        if (layoutDirection == LayoutDirection.Ltr) animatedStartPaddingState.value else 0.dp

                    override fun calculateTopPadding() = 0.dp

                    override fun calculateRightPadding(layoutDirection: LayoutDirection) =
                        if (layoutDirection == LayoutDirection.Rtl) animatedStartPaddingState.value else 0.dp

                    override fun calculateBottomPadding() = 0.dp
                }
            }
            val modifier = Modifier
                .fillMaxSize()
                .padding(navStartPadding)
            val navBackEnabled = remember(betterSheet) {
                derivedStateOf { !betterSheet.isExpandedState.value }
            }
            CompositionLocalProvider(LocalAppContentPadding provides contentPadding) {
                AppMainNavDisplay(
                    backStack = backStack,
                    isBackEnabled = navBackEnabled,
                    sceneStrategies = sceneStrategies,
                    backTransitionState = navBackTransitionState,
                    modifier = modifier,
                )
            }
        }

        MainSideNavigation(
            hiddenProgress = navigationHiddenProgress,
            showNavigationBar = showNavigationBar,
            sheetProgress = betterSheet.progressState,
            selected = (backStack.firstOrNull() as? Main)?.route,
            modifier = Modifier
                .drawWithContent {
                    if (
                        betterSheet.progressState.value < 1f ||
                        betterSheet.backProgressState.floatValue > 0f
                    ) {
                        drawContent()
                    }
                }
                .applyPlayerTranslation(betterSheet)
                .padding(contentPadding),
            onExtensionSelected = { extension ->
                val targetRoute = resolveMainRouteForExtension(
                    currentRoute = (backStack.firstOrNull() as? Main)?.route,
                    extension = extension,
                )
                backStack.popToMain(targetRoute)
                forwardHistory.clear(backStack.toList())
            },
            onExtensionSettings = { extension ->
                backStack.navigateFrom(
                    sourceKey = backStack.firstOrNull(),
                    target = ExtensionDetail(extension.id),
                    isSameDestination = ::isSameAppDestination,
                )
            },
            onMoreExtensions = {
                backStack.navigateFrom(
                    sourceKey = backStack.firstOrNull(),
                    target = Extensions,
                    isSameDestination = ::isSameAppDestination,
                )
            },
            onAccountClick = {
                backStack.navigateFrom(
                    sourceKey = backStack.firstOrNull(),
                    target = Settings,
                    isSameDestination = ::isSameAppDestination,
                )
            },
            onReselected = { route, fromBottomBar ->
                handleMainRouteReselected(
                    route = route,
                    fromBottomBar = fromBottomBar,
                    extensionComponent = extensionComponent,
                    authController = authController,
                    searchExpandRequests = searchExpandRequests,
                    onOpenAccountSwitcher = { accountSwitcherVisible = true },
                )
            },
        ) {
            if (isNavigationVisible && backStack.isNotEmpty()) backStack[0] = Main(it)
        }

        val switcherExtension = extensionComponent.selectedContentExtension
        if (accountSwitcherVisible && switcherExtension != null) {
            ExtensionAccountSwitcherSheet(
                extension = switcherExtension,
                onDismiss = { accountSwitcherVisible = false },
                onSelectAccount = { accountId ->
                    accountSwitcherVisible = false
                    appScope.launch {
                        extensionComponent.selectAccount(switcherExtension.id, accountId)
                    }
                },
                onSignOut = { account ->
                    accountSwitcherVisible = false
                    appScope.launch {
                        extensionComponent.signOutAccount(switcherExtension.id, account.id)
                        betterSheet.snackBarHostState.showSnackbar("Signed out of ${account.name}")
                    }
                },
                onAddAccount = {
                    accountSwitcherVisible = false
                    authController?.openLogin(switcherExtension.id)
                },
            )
        }

        val overlayVisible by remember(betterSheet) {
            derivedStateOf { betterSheet.progressState.value < 1f }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    val sheetFade = 1f - betterSheet.currentProgress().coerceAtLeast(0f) * 2f
                    if (sheetFade > 0.001f) drawContent()
                }
                .applyPlayerTranslation(betterSheet)
                .graphicsLayer {
                    val sheetFade = 1f - betterSheet.currentProgress().coerceAtLeast(0f) * 2f
                    alpha = sheetFade.coerceIn(0f, 1f)
                }
                .then(if (overlayVisible) Modifier else Modifier.clearAndSetSemantics {})
                .onGloballyPositioned { windowOverlayHost.rootCoords = it },
        ) {
            windowOverlayHost.Content()
        }

        AppDropTargetContainer(
            extensionComponent = extensionComponent,
            session = session,
            errorReporter = appErrorReporter,
        )
    }
}

private fun handleMainRouteReselected(
    route: MainRoute,
    fromBottomBar: Boolean,
    extensionComponent: ExtensionComponent,
    authController: ExtensionAuthController?,
    searchExpandRequests: MainSearchExpandSignal,
    onOpenAccountSwitcher: () -> Unit,
) {
    if (route == MainRoute.Search) {
        searchExpandRequests.request()
        return
    }
    if (!fromBottomBar || (route != MainRoute.Home && route != MainRoute.Library)) return
    val ext = extensionComponent.selectedContentExtension ?: return
    when {
        ext.accounts.isNotEmpty() -> onOpenAccountSwitcher()
        ext.authMethods.isNotEmpty() -> authController?.openLogin(ext.id)
    }
}

private suspend fun handleResolvedDeepLink(
    resolved: ResolvedDeepLink,
    extensionComponent: ExtensionComponent,
    playbackBridge: ExtensionPlaybackBridge,
    betterSheet: BetterSheet,
    backStack: NavBackStack<NavKey>,
    errorReporter: AppErrorReporter,
    onSuppressExtensionReset: (String) -> Unit,
) {
    val switchingExtension = resolved.extensionId != extensionComponent.selectedContentExtensionId
    if (switchingExtension) {
        onSuppressExtensionReset(resolved.extensionId)
    }
    extensionComponent.selectContentExtension(resolved.extensionId)
    if (switchingExtension) {
        val targetRoute = resolveMainRouteForExtension(
            currentRoute = (backStack.firstOrNull() as? Main)?.route,
            extension = extensionComponent.selectedContentExtension,
        )
        backStack.popToMain(targetRoute)
    }
    routeResolvedDeepLinkTarget(
        extensionId = resolved.extensionId,
        extensionName = resolved.extensionName,
        target = resolved.target,
        preferDetailPage = resolved.preferDetailPage,
        extensionComponent = extensionComponent,
        playbackBridge = playbackBridge,
        backStack = backStack,
        sourceKey = backStack.firstOrNull(),
        snackbarHostState = betterSheet.snackBarHostState,
        errorReporter = errorReporter,
        onBeforeNavigate = betterSheet::collapse,
    )
}

@Composable
private fun rememberAppErrorReporter(
    scope: CoroutineScope,
    betterSheet: BetterSheet,
    extensionComponent: ExtensionComponent,
    authController: ExtensionAuthController?,
    backStack: NavBackStack<NavKey>,
    onViewError: (ErrorDetailsRequest) -> Unit,
): AppErrorReporter {
    val viewError by rememberUpdatedState(onViewError)
    val activeJob = remember { mutableStateOf<Job?>(null) }
    return remember(scope, betterSheet, extensionComponent, authController, backStack) {
        AppErrorReporter { request ->
            activeJob.value?.cancel()
            activeJob.value = scope.launch {
                presentAppError(
                    request = request,
                    betterSheet = betterSheet,
                    extensionComponent = extensionComponent,
                    authController = authController,
                    backStack = backStack,
                    onViewError = viewError,
                )
            }
        }
    }
}

private suspend fun presentAppError(
    request: AppErrorReport,
    betterSheet: BetterSheet,
    extensionComponent: ExtensionComponent,
    authController: ExtensionAuthController?,
    backStack: NavBackStack<NavKey>,
    onViewError: (ErrorDetailsRequest) -> Unit,
) {
    val extension = request.extensionId?.let(extensionComponent::get)
    extensionComponent.recordReportedError(
        error = request.error,
        fallbackTitle = request.fallbackMessage,
        header = request.header,
        kind = CrashLogKind.RuntimeError,
        extensionId = request.extensionId,
        extensionOverride = extension,
        subtitle = request.subtitle ?: formatExtensionSubtitle(extension),
    )
    val resolved = resolveErrorSnackbar(
        error = request.error,
        fallbackTitle = request.fallbackMessage,
        header = request.header,
        subtitle = request.subtitle ?: formatExtensionSubtitle(extension),
        extensionId = request.extensionId,
        extensionName = extension?.name,
        extensionVersion = extension?.version,
        extensionSdkVersion = extension?.sdkVersion,
        canSignIn = extension != null && extension.authMethods.isNotEmpty(),
        activeAccountId = extension?.activeAccount?.id,
        onRetry = request.onRetry,
    )
    betterSheet.snackBarHostState.currentSnackbarData?.dismiss()
    val result = betterSheet.snackBarHostState.showSnackbar(
        message = resolved.message,
        actionLabel = resolved.action?.label,
        withDismissAction = resolved.withDismissAction,
        duration = resolved.duration,
    )
    val action = resolved.action ?: return
    if (result != SnackbarResult.ActionPerformed) return
    dispatchErrorSnackbarAction(
        action = action,
        authController = authController,
        onOpenPermissions = { extId ->
            betterSheet.collapse()
            backStack.navigateFrom(
                sourceKey = backStack.lastOrNull(),
                target = ExtensionDetail(extId),
                isSameDestination = ::isSameAppDestination,
            )
        },
        onOpenErrorDetails = onViewError,
    )
}

@Composable
private fun AppMainNavDisplay(
    backStack: NavBackStack<NavKey>,
    isBackEnabled: State<Boolean>,
    sceneStrategies: List<SceneStrategy<NavKey>>,
    backTransitionState: MutableState<NavigationEventTransitionState>,
    modifier: Modifier = Modifier,
) {
    BetterNavDisplay(
        backStack = backStack,
        isBackEnabled = isBackEnabled,
        modifier = modifier,
        sceneStrategies = sceneStrategies,
        backTransitionState = backTransitionState,
    ) {
        entry<Main>(metadata = MultiPaneScene.multiPane(weight = 0.9f)) { key ->
            CompositionLocalProvider(LocalCurrentNavKey provides key) {
                PageMaskedContainer { key.route.content() }
            }
        }
        entry<Feed>(metadata = MultiPaneScene.multiPane(weight = 1f)) { feed ->
            CompositionLocalProvider(LocalCurrentNavKey provides feed) {
                FeedPage(
                    extensionId = feed.extensionId,
                    ref = feed.ref,
                    title = feed.title,
                    subtitle = feed.subtitle,
                    accentImage = feed.accentImage,
                    accentHexColor = feed.accentHexColor,
                    accentSeedKey = feed.accentSeedKey,
                )
            }
        }
        entry<Media>(metadata = MultiPaneScene.multiPane(weight = 1f)) { media ->
            CompositionLocalProvider(LocalCurrentNavKey provides media) {
                MediaPage(
                    extensionId = media.extensionId,
                    initialItem = media.item,
                    loaded = media.loaded,
                )
            }
        }
        entry<Extensions>(metadata = MultiPaneScene.multiPane(weight = 1f)) { key ->
            CompositionLocalProvider(LocalCurrentNavKey provides key) {
                PageMaskedContainer { ExtensionsPage() }
            }
        }
        entry<ExtensionDetail>(metadata = MultiPaneScene.multiPane(weight = 1.15f)) { detail ->
            CompositionLocalProvider(LocalCurrentNavKey provides detail) {
                PageMaskedContainer {
                    ExtensionDetailPage(
                        extensionId = detail.extensionId,
                        targetSettingKey = detail.targetSettingKey,
                    )
                }
            }
        }
        entry<Settings>(metadata = MultiPaneScene.multiPane(weight = 1f)) { key ->
            CompositionLocalProvider(LocalCurrentNavKey provides key) {
                PageMaskedContainer { SettingsPage() }
            }
        }
        entry<SettingsSection>(metadata = MultiPaneScene.multiPane(weight = 1f)) { key ->
            CompositionLocalProvider(LocalCurrentNavKey provides key) {
                PageMaskedContainer {
                    SettingsSectionPage(
                        section = key.section,
                        targetKey = key.targetSettingKey,
                    )
                }
            }
        }
        entry<CrashLogs>(metadata = MultiPaneScene.multiPane(weight = 1.1f)) { key ->
            CompositionLocalProvider(LocalCurrentNavKey provides key) {
                PageMaskedContainer {
                    CrashLogsPage(
                        initialExtensionId = key.initialExtensionId,
                        initialAppOnly = key.initialAppOnly,
                    )
                }
            }
        }
    }
}

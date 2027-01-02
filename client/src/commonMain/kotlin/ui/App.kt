package dev.brahmkshatriya.echo.app.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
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
import dev.brahmkshatriya.echo.app.extensions.LinkOpenerUninstallPrompt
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
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import dev.brahmkshatriya.echo.app.ui.components.BetterNavDisplay
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.ContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.components.EchoAlertDialog
import dev.brahmkshatriya.echo.app.ui.components.LocalAppContentPadding
import dev.brahmkshatriya.echo.app.ui.components.LocalArtworkRevisionProvider
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalMultiPaneSettledWidthDeltaPx
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarFabAnchors
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MultiPaneScene
import dev.brahmkshatriya.echo.app.ui.components.PageMaskedContainer
import dev.brahmkshatriya.echo.app.ui.components.SnackbarFabAnchors
import dev.brahmkshatriya.echo.app.ui.components.defaultMainRoute
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.popFrom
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
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionCustomAuthPage
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionCustomScreenPage
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionDetailPage
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionSettingsSubPage
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionWebViewOverlay
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionsPage
import dev.brahmkshatriya.echo.app.ui.extensions.HiddenExtensionWebViewHost
import dev.brahmkshatriya.echo.app.ui.extensions.LocalExtensionAuthController
import dev.brahmkshatriya.echo.app.ui.extensions.LocalOpenExtensionCustomScreen
import dev.brahmkshatriya.echo.app.ui.extensions.LocalOpenExtensionSettingsPage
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
import kotlinx.serialization.PolymorphicSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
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
data class ExtensionSettingsPage(
    val extensionId: String,
    val pageKeyPath: List<String>,
    val title: String,
    val targetSettingKey: String? = null,
    val navId: Long = nextAppNavId(),
) : AppNavKey
@Serializable
data class ExtensionCustomScreen(
    val extensionId: String,
    val screenId: String,
    val payload: String? = null,
    val title: String? = null,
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
@Serializable
private data class ExtensionCustomAuth(
    val extensionId: String,
    val methodId: String,
    val methodLabel: String,
    val step: String? = null,
    val payload: String? = null,
    val flowId: Long = nextAppNavId(),
    val navId: Long = nextAppNavId(),
) : AppNavKey

internal fun isSameAppDestination(existing: NavKey, next: NavKey): Boolean = when (existing) {
    is Media if next is Media ->
        existing.extensionId == next.extensionId &&
            existing.item.id == next.item.id &&
            existing.item::class == next.item::class
    is Feed if next is Feed ->
        existing.extensionId == next.extensionId && existing.ref.isSameTarget(next.ref)
    is ExtensionDetail if next is ExtensionDetail ->
        existing.extensionId == next.extensionId && existing.targetSettingKey == next.targetSettingKey
    is ExtensionSettingsPage if next is ExtensionSettingsPage ->
        existing.extensionId == next.extensionId &&
            existing.pageKeyPath == next.pageKeyPath &&
            existing.targetSettingKey == next.targetSettingKey
    is ExtensionCustomScreen if next is ExtensionCustomScreen ->
        existing.extensionId == next.extensionId &&
            existing.screenId == next.screenId &&
            existing.payload == next.payload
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
private val appBackStackJson = Json {
    serializersModule = module
    ignoreUnknownKeys = true
    classDiscriminator = "#class"
}
private val appBackStackSerializer = ListSerializer(PolymorphicSerializer(NavKey::class))

fun encodeAppBackStackJson(entries: List<AppNavKey>): String? {
    val persistable = entries.filter { it !is AppShell && it !is ExtensionWebView }
    if (persistable.isEmpty()) return null
    return runCatching {
        appBackStackJson.encodeToString(appBackStackSerializer, persistable)
    }.getOrNull()
}

fun decodeAppBackStackJson(raw: String): List<AppNavKey>? =
    runCatching {
        appBackStackJson.decodeFromString(appBackStackSerializer, raw)
            .filterIsInstance<AppNavKey>()
            .filter { it !is AppShell && it !is ExtensionWebView }
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

val LocalPlaybackComponent = staticCompositionLocalOf<PlaybackComponent> {
    error("The app entry point must provide a playback component")
}

/** Optional host-retained navigation back stack preserved across desktop background UI teardown. */
val LocalPersistedAppBackStack = staticCompositionLocalOf<MutableList<AppNavKey>?> { null }

/** Optional host-retained player sheet expansion state preserved across desktop background UI teardown. */
val LocalPersistedPlayerExpanded = staticCompositionLocalOf<MutableState<Boolean>?> { null }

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
    val unmountGuard = LocalDesktopUnmountGuard.current
    val externalActivityStatus = LocalAppActivityStatus.current
    val activityStatus = externalActivityStatus ?: remember(unmountGuard) {
        AppActivityStatusController(unmountGuard = unmountGuard)
    }
    val artworkRevisionProvider = remember(extensionComponent) {
        { extensionComponent.localArtworkRevision }
    }
    CompositionLocalProvider(
        LocalViewModelStoreOwner provides rootViewModelStoreOwner,
        LocalAppSettings provides settingsStore,
        LocalEchoShortcutController provides shortcutController,
        LocalAppActivityStatus provides activityStatus,
        LocalArtworkRevisionProvider provides artworkRevisionProvider,
    ) {
        EchoTheme {
            ShortcutTextInputTracker(
                controller = shortcutController,
                attachComposeKeyListeners = externalShortcutController == null,
            ) {
                AppRoot(playback.session, shortcutController, activityStatus)
            }
        }
    }
}

@Composable
private fun AppRoot(
    session: PlayerSession,
    shortcutController: EchoShortcutController,
    activityStatus: AppActivityStatusController,
) {
    val pages = rememberNavBackStack(config, AppShell)
    val extensionComponent = LocalExtensionComponent.current
    val rootScope = rememberCoroutineScope()
    val showAuthMessage: (String) -> Unit = remember(rootScope, extensionComponent) {
        { message ->
            rootScope.launch {
                extensionComponent.postMessage("echo", message)
            }
        }
    }
    val openCustomAuth: (String, AuthMethodSpec.Custom) -> Unit = remember(pages) {
        { extensionId, method ->
            pages.removeAll { it is ExtensionCustomAuth }
            pages.add(
                ExtensionCustomAuth(
                    extensionId = extensionId,
                    methodId = method.id,
                    methodLabel = method.label,
                ),
            )
        }
    }
    // Keep extension workers alive while custom sign-in flows are open: OTP / email-code flows require
    // leaving Echo to read a code, and background idle sweeps otherwise hibernate Wasm after 5 seconds.
    LaunchedEffect(extensionComponent, pages) {
        val pins = mutableMapOf<Long, AutoCloseable>()
        try {
            snapshotFlow {
                pages.filterIsInstance<ExtensionCustomAuth>()
                    .map { it.flowId to it.extensionId }
                    .toSet()
            }.collect { openFlows ->
                val openFlowIds = openFlows.map { it.first }.toSet()
                val iterator = pins.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.key !in openFlowIds) {
                        val _ = runCatching { entry.value.close() }
                        iterator.remove()
                    }
                }
                for (flow in openFlows) {
                    val flowId = flow.first
                    val extensionId = flow.second
                    if (flowId !in pins) {
                        val handle = extensionComponent.get(extensionId)?.handle ?: continue
                        val pin = runCatching { handle.pinActive() }.getOrNull() ?: continue
                        pins[flowId] = pin
                    }
                }
            }
        } finally {
            pins.values.forEach { pin ->
                val _ = runCatching { pin.close() }
            }
            pins.clear()
        }
    }

    // Cold start only: non-root custom auth steps restored from saved navigation have no backing
    // extension in-memory flow state. Return them to the root of their auth flow.
    LaunchedEffect(Unit) {
        val restoredAuth = pages.filterIsInstance<ExtensionCustomAuth>()
        val staleFlowIds = restoredAuth.filter { it.step != null }.map { it.flowId }.toSet()
        if (staleFlowIds.isNotEmpty()) {
            val rootByFlow = restoredAuth
                .filter { it.flowId in staleFlowIds && it.step == null }
                .associateBy { it.flowId }
            pages.removeAll { it is ExtensionCustomAuth && it.flowId in staleFlowIds }
            staleFlowIds.forEach { flowId ->
                val root = rootByFlow[flowId] ?: restoredAuth.first { it.flowId == flowId }
                pages.add(root.copy(step = null, payload = null, navId = nextAppNavId()))
            }
        }
    }

    val extensionAuthController = remember(extensionComponent, rootScope, showAuthMessage, pages, openCustomAuth) {
        ExtensionAuthController(
            extensionComponent = extensionComponent,
            scope = rootScope,
            showMessage = showAuthMessage,
            hasActiveCustomAuth = { pages.any { it is ExtensionCustomAuth } },
            onOpenCustomAuth = openCustomAuth,
        )
    }
    val activeWebView = extensionComponent.activeWebViewRequest
    val windowInfo = LocalWindowInfo.current
    val attentionRequester = LocalWindowAttentionRequester.current
    val isWindowFocused = windowInfo.isWindowFocused
    val topRootPage = pages.lastOrNull()
    val hasAuthModal = extensionAuthController.authChooserExtensionId != null ||
        extensionAuthController.activeFormLogin != null
    val isCustomAuthBusy = topRootPage is ExtensionCustomAuth &&
        extensionAuthController.isAuthenticating(topRootPage.extensionId)
    val hasAuthActivity = hasAuthModal ||
        extensionAuthController.authenticatingExtensionId != null ||
        extensionAuthController.isSigningOut
    val hasExtensionWork = extensionComponent.activeExtensionProgress.isNotEmpty() ||
        extensionComponent.updatingPackageIds.isNotEmpty()
    BlockDesktopUnmountEffect(
        blocked = hasAuthActivity || topRootPage !is AppShell || hasExtensionWork,
    )
    SideEffect {
        val onAppShell = topRootPage is AppShell
        shortcutController.allowAppShortcuts = onAppShell && !hasAuthModal
        shortcutController.allowBackShortcut = topRootPage !is ExtensionWebView && !isCustomAuthBusy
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
    val openExtensionsFromShell = remember { mutableStateOf<(() -> Unit)?>(null) }
    val openExtensionsFromActivityPill: () -> Unit = remember(pages, activityStatus) {
        {
            if (pages.lastOrNull() is ErrorDetails) {
                pages.removeAll { it is ErrorDetails }
            }
            if (pages.lastOrNull() is AppShell) {
                activityStatus.requestFocusExtensions()
                openExtensionsFromShell.value?.invoke()
            }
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
            BetterNavDisplay(pages, rememberUpdatedState(!isCustomAuthBusy), Modifier.fillMaxSize()) {
                entry<AppShell> {
                    val shellOwner = LocalViewModelStoreOwner.current
                    CompositionLocalProvider(
                        LocalMainBackStack provides null,
                        LocalAppShellViewModelStoreOwner provides shellOwner,
                        LocalOpenErrorDetails provides openErrorDetails,
                    ) {
                        AppContent(
                            session = session,
                            shortcutController = shortcutController,
                            onViewError = openErrorDetails,
                            onRegisterOpenExtensions = { handler -> openExtensionsFromShell.value = handler },
                        )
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
                entry<ExtensionCustomAuth> { auth ->
                    ExtensionCustomAuthRoute(
                        auth = auth,
                        pages = pages,
                        authController = extensionAuthController,
                    )
                }
            }
            ExtensionAuthModalHost(
                controller = extensionAuthController,
                extensionComponent = extensionComponent,
            )
            AppActivityStatusPill(
                controller = activityStatus,
                onOpenExtensions = openExtensionsFromActivityPill,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp),
            )
        }
    }
}

@Composable
private fun ExtensionCustomAuthRoute(
    auth: ExtensionCustomAuth,
    pages: NavBackStack<NavKey>,
    authController: ExtensionAuthController,
) {
    val extensionComponent = LocalExtensionComponent.current
    val generationFlow = remember(auth.extensionId) {
        extensionComponent.instanceGenerationFlow(auth.extensionId)
    }
    LaunchedEffect(generationFlow, auth.flowId) {
        val flow = generationFlow ?: return@LaunchedEffect
        val startGen = flow.value
        flow.collect { gen ->
            if (gen != startGen) {
                val matching = pages.filterIsInstance<ExtensionCustomAuth>().filter { it.flowId == auth.flowId }
                val root = matching.firstOrNull { it.step == null } ?: matching.firstOrNull()
                if (root != null) {
                    pages.removeAll { it is ExtensionCustomAuth && it.flowId == auth.flowId }
                    pages.add(root.copy(step = null, payload = null, navId = nextAppNavId()))
                    extensionComponent.postMessage("echo", "Sign-in session restarted. Please try again.")
                }
            }
        }
    }
    ExtensionCustomAuthPage(
        extensionId = auth.extensionId,
        methodId = auth.methodId,
        methodLabel = auth.methodLabel,
        step = auth.step,
        payload = auth.payload,
        navId = auth.navId,
        isBusy = authController.isAuthenticating(auth.extensionId),
        onBusyChange = { busy -> authController.setCustomAuthBusy(auth.extensionId, busy) },
        onNavigateStep = { nextStep, nextPayload ->
            pages.add(
                auth.copy(
                    step = nextStep,
                    payload = nextPayload,
                    navId = nextAppNavId(),
                ),
            )
        },
        onBack = { pages.remove(auth) },
        onClose = { pages.removeAll { it is ExtensionCustomAuth && it.flowId == auth.flowId } },
        onCloseMessage = authController::showAuthMessage,
    )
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
    onRegisterOpenExtensions: ((() -> Unit)?) -> Unit = {},
) {
    val persistedPlayerExpanded = LocalPersistedPlayerExpanded.current
    val initialSheetValue = when {
        !session.hasQueue -> SheetValue.Hidden
        session.pendingExpandPlayer || persistedPlayerExpanded?.value == true -> SheetValue.Expanded
        else -> SheetValue.PartiallyExpanded
    }
    val betterSheet = rememberBetterSheet(MiniPlayerHeight, initialSheetValue)
    LaunchedEffect(betterSheet, persistedPlayerExpanded) {
        if (persistedPlayerExpanded == null) return@LaunchedEffect
        snapshotFlow { betterSheet.isExpandedState.value }.collect { expanded ->
            persistedPlayerExpanded.value = expanded
        }
    }
    val playerPresentation = rememberPlayerPresentationState()
    val persistedBackStack = LocalPersistedAppBackStack.current
    val initialBackStackEntries: Array<NavKey> = remember(persistedBackStack) {
        persistedBackStack?.takeIf { it.isNotEmpty() }?.toTypedArray()
            ?: arrayOf(Main(MainRoute.Home))
    }
    val backStack = rememberNavBackStack(config, *initialBackStackEntries)
    val forwardHistory = remember(backStack) { NavForwardHistory(backStack.toList()) }
    LaunchedEffect(backStack, forwardHistory, persistedBackStack) {
        snapshotFlow { backStack.toList() }.collect { entries ->
            forwardHistory.sync(entries)
            if (persistedBackStack != null) {
                persistedBackStack.clear()
                entries.filterIsInstance<AppNavKey>().forEach(persistedBackStack::add)
            }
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
    // Direct snapshot-state reader instead of derivedStateOf because PlayerBackground reads
    // LocalPlayerPadding inside graphicsLayer, where derivedStateOf can trigger re-entrant
    // NodeCoordinator.updateLayerParameters on Android.
    val animatedStartPaddingState = remember(railWidthState, navigationHiddenProgress) {
        object : State<Dp> {
            override val value: Dp
                get() {
                    val railWidth = railWidthState.value
                    if (railWidth <= 0.dp) return 0.dp
                    val visibility = 1f - navigationHiddenProgress.value
                    return (railWidth * visibility).coerceAtLeast(0.dp)
                }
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
    val activityStatus = LocalAppActivityStatus.current
    val unmountGuard = LocalDesktopUnmountGuard.current
    val appScope = rememberCoroutineScope()

    DisposableEffect(backStack, betterSheet, onRegisterOpenExtensions) {
        onRegisterOpenExtensions {
            betterSheet.collapse()
            if (backStack.lastOrNull() !is Extensions) {
                backStack.navigateFrom(
                    sourceKey = backStack.lastOrNull(),
                    target = Extensions,
                    isSameDestination = ::isSameAppDestination,
                )
            }
        }
        onDispose { onRegisterOpenExtensions(null) }
    }

    LaunchedEffect(
        playbackBridge,
        appSettings?.loaded,
        appSettings?.snapshot?.streamQuality,
        appSettings?.snapshot?.autoStartRadio,
        appSettings?.snapshot?.autoSkipUnplayableTracks,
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
        playbackBridge.session.autoSkipUnplayableTracks = snapshot.autoSkipUnplayableTracks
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
    val linkOpenerUninstallPrompt by PlatformLinkOpener.uninstallPrompt.collectAsState()
    val linkOpenerInstallError by PlatformLinkOpener.installError.collectAsState()
    var lastPromptedLinkRuleKey by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    val onExtensionsScreen by remember(backStack, maxPanes) {
        derivedStateOf {
            backStack.takeLast(maxPanes).any {
                it is Extensions ||
                    it is ExtensionDetail ||
                    it is ExtensionSettingsPage ||
                    it is ExtensionCustomScreen
            }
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

    val wasmActivityToken = remember { mutableStateOf<AppActivityStatusController.Token?>(null) }
    DisposableEffect(activityStatus) {
        onDispose {
            wasmActivityToken.value?.finish()
            wasmActivityToken.value = null
        }
    }
    LaunchedEffect(
        extensionComponent.wasmRuntimeCompileStatus,
        extensionComponent.wasmCompilingExtensionName,
        activityStatus,
    ) {
        val compileStatus = extensionComponent.wasmRuntimeCompileStatus
        val statusMessage = formatWasmRuntimeCompileStatusMessage(
            status = compileStatus,
            extensionName = extensionComponent.wasmCompilingExtensionName,
        )
        if (statusMessage != null) {
            wasmActivityToken.value =
                wasmActivityToken.value?.also { it.update(statusMessage) }
                    ?: activityStatus?.begin(statusMessage, kind = AppActivityKind.WasmCompile)
        } else {
            wasmActivityToken.value?.finish()
            wasmActivityToken.value = null
            if (compileStatus == WasmRuntimeCompileStatus.Completed) {
                extensionComponent.acknowledgeWasmRuntimeCompileCompleted()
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
                val action: suspend () -> Result<Unit> = { PlatformLinkOpener.installOrUpdate() }
                val outcome = if (activityStatus != null) {
                    activityStatus.runActivity(
                        initialMessage = "Building Echo Link Opener…",
                        kind = AppActivityKind.LinkOpenerBuild,
                    ) { action() }
                } else {
                    unmountGuard.withUnmountBlockedOrRun { action() }
                }
                outcome.onFailure { err ->
                    appErrorReporter.report(
                        error = err,
                        fallbackMessage = "Could not build Echo Link Opener",
                        header = "Error",
                    )
                }
            }
        }
    }

    LaunchedEffect(linkOpenerInstallError) {
        val message = linkOpenerInstallError ?: return@LaunchedEffect
        PlatformLinkOpener.dismissInstallError()
        betterSheet.snackBarHostState.currentSnackbarData?.dismiss()
        betterSheet.snackBarHostState.showSnackbar(message)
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
                    openClipboardUrl(
                        url = url,
                        extensionComponent = extensionComponent,
                        betterSheet = betterSheet,
                        errorReporter = appErrorReporter,
                        activityStatus = activityStatus,
                        unmountGuard = unmountGuard,
                    )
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

    val openExtensionSettingsPage = rememberOpenExtensionSettingsPage(backStack, sourceKey = null)
    val openExtensionCustomScreen = rememberOpenExtensionCustomScreen(backStack, sourceKey = null)

    CompositionLocalProvider(
        LocalMainBackStack provides backStack,
        LocalSnackbarHostState provides betterSheet.snackBarHostState,
        LocalAppErrorReporter provides appErrorReporter,
        LocalSnackbarFabAnchors provides snackbarFabAnchors,
        LocalMultiPaneSettledWidthDeltaPx provides multiPaneSettledWidthDeltaPx,
        LocalMainSearchExpandRequests provides searchExpandRequests,
        LocalOpenExtensionSettingsPage provides openExtensionSettingsPage,
        LocalOpenExtensionCustomScreen provides openExtensionCustomScreen,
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

        linkOpenerUninstallPrompt?.let { prompt ->
            LinkOpenerUninstallPromptDialog(
                prompt = prompt,
                onDismiss = PlatformLinkOpener::dismissUninstallPrompt,
                onConfirmUninstall = {
                    confirmUninstallLinkOpener(appScope, appErrorReporter)
                },
            )
        }

        AppDropTargetContainer(
            extensionComponent = extensionComponent,
            session = session,
            errorReporter = appErrorReporter,
        )
    }
}

private fun confirmUninstallLinkOpener(
    scope: CoroutineScope,
    errorReporter: AppErrorReporter,
) {
    scope.launch {
        PlatformLinkOpener.uninstallAndReinstall().onFailure { err ->
            errorReporter.report(
                error = err,
                fallbackMessage = "Could not uninstall Echo Link Opener",
                header = "Error",
            )
        }
    }
}

@Composable
private fun LinkOpenerUninstallPromptDialog(
    prompt: LinkOpenerUninstallPrompt,
    onDismiss: () -> Unit,
    onConfirmUninstall: () -> Unit,
) {
    EchoAlertDialog(
        title = "Uninstall existing Link Opener?",
        onDismiss = onDismiss,
    ) {
        val bodyText = if (!prompt.reason.isNullOrBlank()) {
            "${prompt.reason}\n\nUninstall the existing Echo Link Opener so Echo can install the updated one?"
        } else {
            "Echo could not install the updated Link Opener over the version already on this device. Uninstall the existing Echo Link Opener so Echo can install the new one?"
        }
        Text(
            text = bodyText,
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton(
                onClick = onDismiss,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text("Cancel")
            }
            Button(
                onClick = onConfirmUninstall,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text("Uninstall")
            }
        }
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

private fun formatWasmRuntimeCompileStatusMessage(
    status: WasmRuntimeCompileStatus,
    extensionName: String?,
): String? = when (status) {
    WasmRuntimeCompileStatus.DownloadingRuntime -> {
        if (!extensionName.isNullOrBlank()) {
            "Downloading Wasm runtime for $extensionName…"
        } else {
            "Downloading Wasm runtime…"
        }
    }
    WasmRuntimeCompileStatus.CompilingRuntime -> "Cold-compiling Wasm runtime…"
    WasmRuntimeCompileStatus.CompilingExtension -> {
        if (!extensionName.isNullOrBlank()) {
            "Cold-compiling $extensionName (Wasm)…"
        } else {
            "Cold-compiling Wasm extension…"
        }
    }
    WasmRuntimeCompileStatus.Idle,
    WasmRuntimeCompileStatus.Completed,
    -> null
}

private suspend fun openClipboardUrl(
    url: String,
    extensionComponent: ExtensionComponent,
    betterSheet: BetterSheet,
    errorReporter: AppErrorReporter,
    activityStatus: AppActivityStatusController?,
    unmountGuard: DesktopUnmountGuard?,
) {
    val outcome = if (activityStatus != null) {
        activityStatus.runActivity("Opening link…") {
            extensionComponent.handleIncomingUrl(url)
        }
    } else {
        unmountGuard.withUnmountBlockedOrRun {
            extensionComponent.handleIncomingUrl(url)
        }
    }
    outcome.onSuccess { resolved ->
        if (resolved == null) {
            betterSheet.snackBarHostState.currentSnackbarData?.dismiss()
            betterSheet.snackBarHostState.showSnackbar("No extension could open this link")
        }
    }.onFailure { err ->
        errorReporter.report(
            error = err,
            fallbackMessage = "Could not open link",
            header = "Link Error",
        )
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
    val disabledPlayer = extensionComponent.extensions.firstOrNull {
        Capability.PlayerEngine in it.capabilities && !it.enabled
    }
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
        canOpenExtensions = true,
        disabledPlayerExtensionId = disabledPlayer?.id,
        disabledPlayerExtensionName = disabledPlayer?.name,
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
        onOpenExtensions = {
            betterSheet.collapse()
            backStack.navigateFrom(
                sourceKey = backStack.lastOrNull(),
                target = Extensions,
                isSameDestination = ::isSameAppDestination,
            )
        },
        onEnableExtension = { extId, extName ->
            extensionComponent.launchOnUiScope {
                extensionComponent.setExtensionEnabled(extId, enabled = true)
                    .onSuccess {
                        betterSheet.snackBarHostState.currentSnackbarData?.dismiss()
                        betterSheet.snackBarHostState.showSnackbar("Enabled $extName")
                    }
                    .onFailure { err ->
                        betterSheet.snackBarHostState.currentSnackbarData?.dismiss()
                        betterSheet.snackBarHostState.showSnackbar(err.message ?: "Could not enable $extName")
                    }
            }
        },
    )
}

@Composable
private fun rememberOpenExtensionSettingsPage(
    backStack: NavBackStack<NavKey>,
    sourceKey: NavKey?,
): (extensionId: String, pageKeyPath: List<String>, title: String) -> Unit =
    remember(backStack, sourceKey) {
        { extensionId, pageKeyPath, title ->
            backStack.navigateFrom(
                sourceKey = sourceKey ?: backStack.lastOrNull(),
                target = ExtensionSettingsPage(
                    extensionId = extensionId,
                    pageKeyPath = pageKeyPath,
                    title = title,
                ),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }

@Composable
private fun rememberOpenExtensionCustomScreen(
    backStack: NavBackStack<NavKey>,
    sourceKey: NavKey?,
): (extensionId: String, screenId: String, payload: String?, title: String?) -> Unit =
    remember(backStack, sourceKey) {
        { extensionId, screenId, payload, title ->
            backStack.navigateFrom(
                sourceKey = sourceKey ?: backStack.lastOrNull(),
                target = ExtensionCustomScreen(
                    extensionId = extensionId,
                    screenId = screenId,
                    payload = payload,
                    title = title,
                ),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }

@Composable
private fun AppNavEntryScope(
    navKey: NavKey,
    backStack: NavBackStack<NavKey>,
    content: @Composable () -> Unit,
) {
    val openSettingsPage = rememberOpenExtensionSettingsPage(backStack, navKey)
    val openCustomScreen = rememberOpenExtensionCustomScreen(backStack, navKey)
    CompositionLocalProvider(
        LocalCurrentNavKey provides navKey,
        LocalOpenExtensionSettingsPage provides openSettingsPage,
        LocalOpenExtensionCustomScreen provides openCustomScreen,
        content = content,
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
            AppNavEntryScope(navKey = key, backStack = backStack) {
                PageMaskedContainer { key.route.content() }
            }
        }
        entry<Feed>(metadata = MultiPaneScene.multiPane(weight = 1f)) { feed ->
            AppNavEntryScope(navKey = feed, backStack = backStack) {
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
            AppNavEntryScope(navKey = media, backStack = backStack) {
                MediaPage(
                    extensionId = media.extensionId,
                    initialItem = media.item,
                    loaded = media.loaded,
                )
            }
        }
        entry<Extensions>(metadata = MultiPaneScene.multiPane(weight = 1f)) { key ->
            AppNavEntryScope(navKey = key, backStack = backStack) {
                PageMaskedContainer { ExtensionsPage() }
            }
        }
        entry<ExtensionDetail>(metadata = MultiPaneScene.multiPane(weight = 1.15f)) { detail ->
            AppNavEntryScope(navKey = detail, backStack = backStack) {
                PageMaskedContainer {
                    ExtensionDetailPage(
                        extensionId = detail.extensionId,
                        targetSettingKey = detail.targetSettingKey,
                    )
                }
            }
        }
        entry<ExtensionSettingsPage>(metadata = MultiPaneScene.multiPane(weight = 1.1f)) { page ->
            AppNavEntryScope(navKey = page, backStack = backStack) {
                PageMaskedContainer {
                    ExtensionSettingsSubPage(
                        extensionId = page.extensionId,
                        pageKeyPath = page.pageKeyPath,
                        fallbackTitle = page.title,
                        targetSettingKey = page.targetSettingKey,
                        onBack = { backStack.popFrom(page) },
                    )
                }
            }
        }
        entry<ExtensionCustomScreen>(metadata = MultiPaneScene.multiPane(weight = 1.1f)) { screen ->
            AppNavEntryScope(navKey = screen, backStack = backStack) {
                PageMaskedContainer {
                    ExtensionCustomScreenPage(
                        extensionId = screen.extensionId,
                        screenId = screen.screenId,
                        payload = screen.payload,
                        fallbackTitle = screen.title,
                        onBack = { backStack.popFrom(screen) },
                    )
                }
            }
        }
        entry<Settings>(metadata = MultiPaneScene.multiPane(weight = 1f)) { key ->
            AppNavEntryScope(navKey = key, backStack = backStack) {
                PageMaskedContainer { SettingsPage() }
            }
        }
        entry<SettingsSection>(metadata = MultiPaneScene.multiPane(weight = 1f)) { key ->
            AppNavEntryScope(navKey = key, backStack = backStack) {
                PageMaskedContainer {
                    SettingsSectionPage(
                        section = key.section,
                        targetKey = key.targetSettingKey,
                    )
                }
            }
        }
        entry<CrashLogs>(metadata = MultiPaneScene.multiPane(weight = 1.1f)) { key ->
            AppNavEntryScope(navKey = key, backStack = backStack) {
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

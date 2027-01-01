@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ComposableOpenTarget
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalPlatformAccentColor
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.NativeDesktopProcess
import androidx.compose.ui.window.TitleBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.material3.dynamicColorScheme
import dev.brahmkshatriya.echo.app.cli.CliComposeBridge
import dev.brahmkshatriya.echo.app.cli.EchoCliEntry
import dev.brahmkshatriya.echo.app.extensions.DesktopCliOutcome
import dev.brahmkshatriya.echo.app.extensions.DesktopExtensionCli
import dev.brahmkshatriya.echo.app.extensions.ECHO_APP_BINARY_NAME
import dev.brahmkshatriya.echo.app.extensions.EchoAppRuntime
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.awaitDesktopFolderDialog
import dev.brahmkshatriya.echo.app.extensions.formatInstalledExtensionsSummary
import dev.brahmkshatriya.echo.app.extensions.installDesktopExtensionTarget
import dev.brahmkshatriya.echo.app.extensions.isLikelyLocalFilePath
import dev.brahmkshatriya.echo.app.extensions.resolveDesktopLocalFilePath
import dev.brahmkshatriya.echo.app.platform.LocalWindowAttentionRequester
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.PlaybackComponent
import dev.brahmkshatriya.echo.app.platform.WindowAttentionRequester
import dev.brahmkshatriya.echo.app.platform.WindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.clearDesktopWindowAttention
import dev.brahmkshatriya.echo.app.platform.configureDesktopUiMemoryLimits
import dev.brahmkshatriya.echo.app.platform.createPlaybackComponent
import dev.brahmkshatriya.echo.app.platform.installFatalCrashHandler
import dev.brahmkshatriya.echo.app.platform.isDesktopWindowMinimizedInOs
import dev.brahmkshatriya.echo.app.platform.requestDesktopWindowAttention
import dev.brahmkshatriya.echo.app.platform.resolveClampedDesktopWindowPosition
import dev.brahmkshatriya.echo.app.platform.trimDesktopBackgroundMemory
import dev.brahmkshatriya.echo.app.platform.trimDesktopForegroundNativeHeap
import dev.brahmkshatriya.echo.app.playback.SystemMediaSession
import dev.brahmkshatriya.echo.app.playback.SystemMediaState
import dev.brahmkshatriya.echo.app.settings.AppSettingsStore
import dev.brahmkshatriya.echo.app.settings.DEFAULT_UI_ZOOM_PERCENT
import dev.brahmkshatriya.echo.app.settings.LocalAppSettings
import dev.brahmkshatriya.echo.app.settings.LocalNativeTitleBarSupported
import dev.brahmkshatriya.echo.app.settings.LocalTrayIconSupported
import dev.brahmkshatriya.echo.app.settings.MAX_UI_ZOOM_PERCENT
import dev.brahmkshatriya.echo.app.settings.MIN_UI_ZOOM_PERCENT
import dev.brahmkshatriya.echo.app.settings.TrayIconColor
import dev.brahmkshatriya.echo.app.settings.UI_ZOOM_PERCENT_STEP
import dev.brahmkshatriya.echo.app.settings.createAppSettingsStore
import dev.brahmkshatriya.echo.app.ui.App
import dev.brahmkshatriya.echo.app.ui.AppActivityKind
import dev.brahmkshatriya.echo.app.ui.AppActivityStatusController
import dev.brahmkshatriya.echo.app.ui.AppNavKey
import dev.brahmkshatriya.echo.app.ui.DesktopUnmountGuard
import dev.brahmkshatriya.echo.app.ui.LocalAppActivityStatus
import dev.brahmkshatriya.echo.app.ui.LocalDesktopUnmountGuard
import dev.brahmkshatriya.echo.app.ui.LocalPersistedAppBackStack
import dev.brahmkshatriya.echo.app.ui.LocalPersistedPlayerExpanded
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.Main
import dev.brahmkshatriya.echo.app.ui.UiSessionStore
import dev.brahmkshatriya.echo.app.ui.decodeAppBackStackJson
import dev.brahmkshatriya.echo.app.ui.encodeAppBackStackJson
import dev.brahmkshatriya.echo.app.ui.main.MainRoute
import dev.brahmkshatriya.echo.app.ui.shortcuts.DesktopWindowShortcutAction
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.LocalEchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.resolveDesktopWindowFallbackShortcut
import dev.brahmkshatriya.echo.app.ui.shortcuts.resolveDesktopWindowPreviewShortcut
import dev.brahmkshatriya.echo.app.ui.shortcuts.toEchoKeyStroke
import dev.brahmkshatriya.echo.app.ui.theme.LocalOnDarkThemeChanged
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlatformSystemTheme
import dev.brahmkshatriya.echo.app.ui.theme.PlatformSystemTheme
import dev.brahmkshatriya.echo.core.CoreEvent
import dev.brahmkshatriya.echo.core.CoreUiWindowState
import dev.brahmkshatriya.echo.core.ECHO_UI_CHILD_ARG
import dev.brahmkshatriya.echo.core.EchoCoreClient
import dev.brahmkshatriya.echo.core.EchoCoreConnection
import dev.brahmkshatriya.echo.core.RemoteShmVideoEngine
import dev.brahmkshatriya.echo.core.coreConfigureProcessEnvironment
import dev.brahmkshatriya.echo.core.isCoreSplitSupported
import dev.brahmkshatriya.echo.core.rasterizePainterToTrayBgra
import dev.brahmkshatriya.echo.core.toModel
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmedianotification.MediaSession
import echo.client.generated.resources.Res
import echo.client.generated.resources.app_name
import echo.client.generated.resources.ic_app_icon
import echo.client.generated.resources.ic_app_logo
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.roundToInt
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val ZOOM_KEY_STEP_PERCENT = 10
private const val MIN_WINDOW_SIZE_DP = 256
private const val DESKTOP_SHUTDOWN_TIMEOUT_MS = 1_500L
private const val MINIMIZED_UNMOUNT_DELAY_MS = 1_000L
private const val POST_UNMOUNT_MEMORY_TRIM_DELAY_MS = 250L
private const val FOREGROUND_HEAP_TRIM_INTERVAL_MS = 15_000L
private const val CORE_TRAY_ICON_SIZE = 32

private enum class DesktopExitMode {
    QuitAll,
    DetachToCore,
    CoreRequestedQuit,
}

private class CoreUiSessionHolder {
    var exitMode: DesktopExitMode = DesktopExitMode.QuitAll
    var requestWindowFocus: (() -> Unit)? = null
    val exiting = AtomicBoolean(false)
    val quitHandled = AtomicBoolean(false)
}

private object NoOpSystemMediaSession : SystemMediaSession {
    override val notification: MediaSession
        get() = error("MPRIS MediaSession is owned by headless echo-core")

    override fun activate() = Unit
    override fun update(state: SystemMediaState) = Unit
    override fun close() = Unit
}

fun main(args: Array<String>) {
    installFatalCrashHandler()
    coreConfigureProcessEnvironment(isCore = false)
    NativeDesktopProcess.setCurrentProcessName(ECHO_APP_BINARY_NAME)
    configureDesktopUiMemoryLimits()
    val spawnedByCore = ECHO_UI_CHILD_ARG in args
    val cliArgs = if (spawnedByCore) {
        args.filterNot { it == ECHO_UI_CHILD_ARG }.toTypedArray()
    } else {
        args
    }
    if (!spawnedByCore && CliComposeBridge.isCliWindowMode(cliArgs)) {
        exitProcess(CliComposeBridge.runCliWindowMain(cliArgs))
    }
    if (!spawnedByCore && EchoCliEntry.isCliMode(cliArgs)) {
        exitProcess(EchoCliEntry.run(cliArgs))
    }
    val launch = when (val outcome = DesktopExtensionCli.runWithRemoteCore(cliArgs)) {
        is DesktopCliOutcome.Exit -> exitProcess(outcome.code)
        is DesktopCliOutcome.LaunchGui -> outcome
    }
    val coreConn = bootstrapCore(launch, spawnedByCore)

    application {
        EchoDesktopApplication(
            launch = launch,
            coreConn = coreConn,
        )
    }
}

private fun bootstrapCore(
    launch: DesktopCliOutcome.LaunchGui,
    spawnedByCore: Boolean,
): EchoCoreConnection {
    check(isCoreSplitSupported) { "Desktop core split is required on this platform" }
    val hasCliInstallOrUninstall =
        launch.initialInstallTargets.isNotEmpty() || launch.initialUninstallTargets.isNotEmpty()
    if (!spawnedByCore && hasCliInstallOrUninstall) {
        val forwardedExitCode = runBlocking { tryForwardCliActionsToExistingUi(launch) }
        if (forwardedExitCode != null) {
            exitProcess(forwardedExitCode)
        }
    }
    if (!spawnedByCore && !hasCliInstallOrUninstall) {
        val wokeExistingUi = runBlocking {
            EchoCoreClient.tryWakeAttachedUi(
                openUrl = launch.initialUrl,
                playFiles = launch.initialPlayFiles,
            )
        }
        if (wokeExistingUi) {
            exitProcess(0)
        }
    }
    return runBlocking { EchoCoreClient.ensureCoreAndAttach(enableTray = true) }
        ?: error("Echo UI could not connect to headless echo-core daemon")
}

private suspend fun tryForwardCliActionsToExistingUi(launch: DesktopCliOutcome.LaunchGui): Int? {
    val client = EchoCoreClient.connectExisting() ?: return null
    val uiAttached = runCatchingNonCancellation { client.getRuntimeStatus().uiAttached }.getOrDefault(false)
    if (!uiAttached) {
        client.close()
        return null
    }
    var anyError = false
    try {
        for (target in launch.initialInstallTargets) {
            val localPath = resolveDesktopLocalFilePath(target)
            val result = when {
                localPath != null -> client.installLocalFilePath(localPath)
                isLikelyLocalFilePath(target) ->
                    Result.failure(IllegalArgumentException("Extension file not found: $target"))
                else -> client.installFromSource(target)
            }
            result.fold(
                onSuccess = { ids -> println("Installed ${ids.joinToString(", ")}") },
                onFailure = { err ->
                    println("Install failed: ${err.message ?: target}")
                    anyError = true
                },
            )
        }
        for (idOrPkg in launch.initialUninstallTargets) {
            client.uninstallByIdOrPackage(idOrPkg).fold(
                onSuccess = { pkgId -> println("Uninstalled $pkgId") },
                onFailure = { err ->
                    println("Uninstall failed: ${err.message ?: idOrPkg}")
                    anyError = true
                },
            )
        }
    } finally {
        client.close()
    }
    EchoCoreClient.tryWakeAttachedUi(
        openUrl = launch.initialUrl,
        playFiles = launch.initialPlayFiles,
    )
    return if (anyError) 1 else 0
}

private fun createDesktopRuntime(
    coreConn: EchoCoreConnection,
    remoteVideoEngine: RemoteShmVideoEngine,
): EchoAppRuntime {
    val coreClient = coreConn.client
    val playback = createPlaybackComponent(
        createSystemMediaSession = { _, _ -> NoOpSystemMediaSession },
    )
    playback.session.remoteDelegate = coreClient
    remoteVideoEngine.playbackActiveProvider = {
        playback.session.isPlaying || playback.session.isLoading
    }
    remoteVideoEngine.frameWakeKeyProvider = {
        val entryId = playback.session.currentEntryId
        val epoch = playback.session.timelineForOrNull(entryId)?.discontinuityEpoch ?: 0L
        entryId.toLong() * 31L + epoch
    }
    playback.session.engine.enableRemoteMirror(
        videoEngine = remoteVideoEngine,
        videoDeck = remoteVideoEngine.dummyDeck,
        onAnalyzerActiveChanged = coreClient::setAudioAnalyzerActive,
    )
    playback.session.applyRemoteSnapshot(coreConn.initialState.playback.toModel())

    val runtime = EchoAppRuntime.createRemoteClient(
        playback = playback,
        remoteExtensionHost = coreClient,
        remotePlaybackBridge = coreClient,
    )
    runtime.extensions.applyRemoteSnapshot(coreConn.initialState.extensions)
    return runtime
}

private fun buildUiWindowState(
    uiSessionStore: UiSessionStore,
    persistedBackStack: List<AppNavKey>,
    persistedPlayerExpanded: Boolean,
    windowState: WindowState,
): CoreUiWindowState {
    val pos = windowState.position
    return CoreUiWindowState(
        uiSessionStateJson = uiSessionStore.encodeSnapshotJson(persistedBackStack, persistedPlayerExpanded),
        persistedBackStackJson = encodeAppBackStackJson(persistedBackStack),
        persistedPlayerExpanded = persistedPlayerExpanded,
        windowWidthDp = windowState.size.width.value,
        windowHeightDp = windowState.size.height.value,
        windowPosXDp = if (pos.isSpecified) pos.x.value else null,
        windowPosYDp = if (pos.isSpecified) pos.y.value else null,
        windowPlacement = windowState.placement.name,
    )
}

@Composable
@ComposableOpenTarget(-1)
private fun ApplicationScope.EchoDesktopApplication(
    launch: DesktopCliOutcome.LaunchGui,
    coreConn: EchoCoreConnection,
) {
    val coreClient = coreConn.client
    val initialState = coreConn.initialState
    val savedUiState = initialState.uiState
    val sessionHolder = remember { CoreUiSessionHolder() }
    val unmountGuard = remember { DesktopUnmountGuard() }
    val activityStatus = remember(unmountGuard) { AppActivityStatusController(unmountGuard = unmountGuard) }
    val remoteVideoEngine = remember(coreClient) { RemoteShmVideoEngine(coreClient) }
    val runtime = remember { createDesktopRuntime(coreConn, remoteVideoEngine) }
    val playback = runtime.playback
    val extensions = runtime.extensions
    val playbackBridge = runtime.playbackBridge
    val settingsStore = remember(extensions, coreClient) {
        createAppSettingsStore(extensions).also { store ->
            store.persistLocally = false
            runBlocking { store.load() }
            store.applyRemoteSnapshot(initialState.settings)
            store.onLocalSnapshotChanged = coreClient::updateAppSettings
        }
    }
    val appScope = rememberCoroutineScope()
    val uiSessionStore = remember {
        UiSessionStore.fromJson(savedUiState.uiSessionStateJson)
    }
    val persistedBackStack: MutableList<AppNavKey> = remember {
        val restored = savedUiState.persistedBackStackJson?.let(::decodeAppBackStackJson)
        restored?.toMutableList() ?: mutableListOf(Main(MainRoute.Home))
    }
    val persistedPlayerExpanded = remember {
        mutableStateOf(savedUiState.persistedPlayerExpanded)
    }

    DisposableEffect(runtime, coreClient) {
        onDispose {
            shutdownDesktopRuntime(
                runtime = runtime,
                coreClient = coreClient,
                sessionHolder = sessionHolder,
            )
        }
    }

    val escapeNavigationInput = remember { EscapeNavigationInput() }
    val shortcutController = remember(escapeNavigationInput) {
        EchoShortcutController(allowFullscreenShortcut = false).apply {
            onNavigateBack = escapeNavigationInput::back
        }
    }
    val systemDarkTheme = isSystemInDarkTheme()
    var resolvedDarkTheme by remember { mutableStateOf(systemDarkTheme) }
    val initialWindowWidth = (savedUiState.windowWidthDp ?: 960f).coerceAtLeast(MIN_WINDOW_SIZE_DP.toFloat()).dp
    val initialWindowHeight = (savedUiState.windowHeightDp ?: 640f).coerceAtLeast(MIN_WINDOW_SIZE_DP.toFloat()).dp
    val savedPosX = savedUiState.windowPosXDp
    val savedPosY = savedUiState.windowPosYDp
    val initialWindowPosition = if (savedPosX != null && savedPosY != null) {
        resolveClampedDesktopWindowPosition(
            savedPosX = savedPosX,
            savedPosY = savedPosY,
            widthDp = initialWindowWidth.value,
            heightDp = initialWindowHeight.value,
        )
    } else {
        WindowPosition.Aligned(Alignment.Center)
    }
    val initialWindowPlacement = savedUiState.windowPlacement?.let { name ->
        WindowPlacement.entries.firstOrNull { it.name == name }
    } ?: WindowPlacement.Floating
    val windowState = rememberWindowState(
        placement = initialWindowPlacement,
        position = initialWindowPosition,
        size = DpSize(initialWindowWidth, initialWindowHeight),
    )
    val fullscreenControl = remember(windowState) {
        var placementBeforeFullscreen = WindowPlacement.Floating
        WindowFullscreenControl(
            isFullscreen = derivedStateOf { windowState.placement == WindowPlacement.Fullscreen },
            toggle = {
                val placement = windowState.placement
                if (placement == WindowPlacement.Fullscreen) {
                    windowState.placement = placementBeforeFullscreen
                } else {
                    placementBeforeFullscreen = placement
                    windowState.placement = WindowPlacement.Fullscreen
                }
            },
        )
    }
    val appName = stringResource(Res.string.app_name)
    val windowIcon = painterResource(Res.drawable.ic_app_icon)
    val baseTrayIcon = painterResource(Res.drawable.ic_app_logo)
    val trayIconColor = settingsStore.snapshot.trayIconColor
    val trayIcon = remember(baseTrayIcon, trayIconColor) {
        when (trayIconColor) {
            TrayIconColor.Colored -> baseTrayIcon
            TrayIconColor.White -> TintedPainter(baseTrayIcon, Color.White)
            TrayIconColor.Black -> TintedPainter(baseTrayIcon, Color.Black)
        }
    }
    val traySupported = remember(initialState) { initialState.traySupported }
    val trayEnabled = traySupported && settingsStore.snapshot.systemTrayEnabled

    var windowVisible by remember { mutableStateOf(true) }
    var windowMounted by remember { mutableStateOf(true) }
    var minimizedContentUnmounted by remember { mutableStateOf(false) }
    val hasInteractiveWebView = extensions.activeWebViewRequest != null
    val hasBackgroundWebView = extensions.backgroundWebViewRequests.isNotEmpty()
    val isUnmountBlocked by unmountGuard.isBlockedFlow.collectAsState()
    val windowForeground = windowMounted && windowVisible && !windowState.isMinimized
    val canSafelyUnmountWhenMinimized =
        windowState.isMinimized && !hasInteractiveWebView && !hasBackgroundWebView && !isUnmountBlocked
    val effectiveMinimizedUnmounted = canSafelyUnmountWhenMinimized && minimizedContentUnmounted
    val showAppContent =
        windowMounted && !effectiveMinimizedUnmounted &&
            (windowVisible || hasInteractiveWebView || hasBackgroundWebView)

    val showWindow = {
        windowMounted = true
        windowVisible = true
        windowState.isMinimized = false
        sessionHolder.requestWindowFocus?.invoke()
        Unit
    }
    val detachUiToCore = {
        if (sessionHolder.exiting.compareAndSet(expectedValue = false, newValue = true)) {
            sessionHolder.exitMode = DesktopExitMode.DetachToCore
            appScope.launch {
                val uiState = buildUiWindowState(
                    uiSessionStore = uiSessionStore,
                    persistedBackStack = persistedBackStack.toList(),
                    persistedPlayerExpanded = persistedPlayerExpanded.value,
                    windowState = windowState,
                )
                coreClient.detachAndClose(uiState)
                exitApplication()
            }
        }
    }
    val quitAll = {
        if (sessionHolder.exiting.compareAndSet(expectedValue = false, newValue = true)) {
            sessionHolder.exitMode = DesktopExitMode.QuitAll
            appScope.launch {
                if (sessionHolder.quitHandled.compareAndSet(expectedValue = false, newValue = true)) {
                    coreClient.shutdownCoreAndClose()
                }
                exitApplication()
            }
        }
    }
    val hideWindow = {
        if (!hasInteractiveWebView && !hasBackgroundWebView) {
            detachUiToCore()
        } else {
            windowVisible = false
        }
    }
    val onCoreHideWindow = {
        if (!windowVisible && (hasInteractiveWebView || hasBackgroundWebView)) {
            showWindow()
        } else {
            hideWindow()
        }
    }

    LaunchedEffect(extensions, windowForeground) {
        extensions.setAppInForeground(windowForeground)
    }
    LaunchedEffect(windowVisible, hasInteractiveWebView, hasBackgroundWebView) {
        if (!windowVisible && !hasInteractiveWebView && !hasBackgroundWebView) {
            detachUiToCore()
        }
    }
    LaunchedEffect(windowState.isMinimized, hasInteractiveWebView, hasBackgroundWebView, isUnmountBlocked) {
        // Minimizing stays in the taskbar (never hides to tray), and only unmounts App() when
        // genuinely minimized (not merely occluded on Wayland by a virtual desktop switch or
        // covering window) and DesktopUnmountGuard reports no open modals, login forms, text focus,
        // or in-flight work.
        if (!windowState.isMinimized || hasInteractiveWebView || hasBackgroundWebView || isUnmountBlocked) {
            minimizedContentUnmounted = false
            return@LaunchedEffect
        }
        delay(MINIMIZED_UNMOUNT_DELAY_MS.milliseconds)
        if (
            windowState.isMinimized &&
            isDesktopWindowMinimizedInOs() &&
            !hasInteractiveWebView &&
            !hasBackgroundWebView &&
            !unmountGuard.isUnsafeToUnmount
        ) {
            minimizedContentUnmounted = true
        }
    }
    LaunchedEffect(showAppContent, playback) {
        if (!showAppContent) {
            delay(POST_UNMOUNT_MEMORY_TRIM_DELAY_MS.milliseconds)
            if (!showAppContent) {
                trimDesktopBackgroundMemory(playback)
            }
        } else {
            while (true) {
                delay(FOREGROUND_HEAP_TRIM_INTERVAL_MS.milliseconds)
                trimDesktopForegroundNativeHeap()
            }
        }
    }
    LaunchedEffect(hasInteractiveWebView) {
        if (hasInteractiveWebView && (!windowVisible || !windowMounted)) {
            showWindow()
        }
    }
    LaunchedEffect(hasBackgroundWebView) {
        if (hasBackgroundWebView && !windowMounted) {
            windowMounted = true
        }
    }

    CoreModeEffects(
        coreClient = coreClient,
        appScope = appScope,
        trayIcon = trayIcon,
        playback = playback,
        extensions = extensions,
        settingsStore = settingsStore,
        unmountGuard = unmountGuard,
        activityStatus = activityStatus,
        onShowWindow = showWindow,
        onHideWindow = onCoreHideWindow,
        onCoreQuit = {
            sessionHolder.exitMode = DesktopExitMode.CoreRequestedQuit
            exitApplication()
        },
    )

    LaunchedEffect(extensions, coreConn) {
        runDesktopStartupTasks(
            launch = launch,
            coreConn = coreConn,
            extensions = extensions,
            activityStatus = activityStatus,
        )
    }

    val windowTitleBar = if (settingsStore.snapshot.nativeTitleBar) {
        TitleBar.Native
    } else {
        TitleBar.Auto(foreground = if (resolvedDarkTheme) Color.White else Color.Black)
    }
    val onDarkThemeChanged: (Boolean) -> Unit = remember {
        { dark -> resolvedDarkTheme = dark }
    }
    if (windowMounted) {
        EchoDesktopWindow(
            windowState = windowState,
            windowVisible = windowVisible,
            showAppContent = showAppContent,
            appName = appName,
            windowIcon = windowIcon,
            windowTitleBar = windowTitleBar,
            traySupported = traySupported,
            trayEnabled = trayEnabled,
            appScope = appScope,
            settingsStore = settingsStore,
            playback = playback,
            extensions = extensions,
            playbackBridge = playbackBridge,
            fullscreenControl = fullscreenControl,
            shortcutController = shortcutController,
            escapeNavigationInput = escapeNavigationInput,
            persistedBackStack = persistedBackStack,
            persistedPlayerExpanded = persistedPlayerExpanded,
            uiSessionStore = uiSessionStore,
            unmountGuard = unmountGuard,
            activityStatus = activityStatus,
            sessionHolder = sessionHolder,
            onDarkThemeChanged = onDarkThemeChanged,
            onShowWindow = showWindow,
            onHideWindow = hideWindow,
            onQuit = quitAll,
        )
    }
}

@Composable
private fun CoreModeEffects(
    coreClient: EchoCoreClient,
    appScope: CoroutineScope,
    trayIcon: Painter,
    playback: PlaybackComponent,
    extensions: ExtensionComponent,
    settingsStore: AppSettingsStore,
    unmountGuard: DesktopUnmountGuard,
    activityStatus: AppActivityStatusController,
    onShowWindow: () -> Unit,
    onHideWindow: () -> Unit,
    onCoreQuit: () -> Unit,
) {
    LaunchedEffect(coreClient, trayIcon) {
        repeat(20) { attempt ->
            if (attempt > 0) delay(50.milliseconds)
            val bgra = runCatching { rasterizePainterToTrayBgra(trayIcon, CORE_TRAY_ICON_SIZE) }.getOrNull()
            if (bgra != null) {
                coreClient.updateTrayIcon(bgra, CORE_TRAY_ICON_SIZE, CORE_TRAY_ICON_SIZE)
                return@LaunchedEffect
            }
        }
    }
    LaunchedEffect(coreClient, playback, extensions, settingsStore) {
        coreClient.events.collect { event ->
            handleCoreEvent(
                event = event,
                coreClient = coreClient,
                appScope = appScope,
                playback = playback,
                extensions = extensions,
                settingsStore = settingsStore,
                unmountGuard = unmountGuard,
                activityStatus = activityStatus,
                onShowWindow = onShowWindow,
                onHideWindow = onHideWindow,
                onCoreQuit = onCoreQuit,
            )
        }
    }
}

private suspend fun handleCoreEvent(
    event: CoreEvent,
    coreClient: EchoCoreClient,
    appScope: CoroutineScope,
    playback: PlaybackComponent,
    extensions: ExtensionComponent,
    settingsStore: AppSettingsStore,
    unmountGuard: DesktopUnmountGuard,
    activityStatus: AppActivityStatusController,
    onShowWindow: () -> Unit,
    onHideWindow: () -> Unit,
    onCoreQuit: () -> Unit,
) {
    when (event) {
        is CoreEvent.PlaybackSnapshot ->
            playback.session.applyRemoteSnapshot(event.snapshot.toModel())
        is CoreEvent.TimelineSample ->
            playback.session.applyRemoteTimeline(event.sample.toModel())
        is CoreEvent.BeatSample ->
            playback.session.engine.applyRemoteBeatLevel(event.level)
        is CoreEvent.ExtensionsSnapshot ->
            extensions.applyRemoteSnapshot(event.snapshot)
        is CoreEvent.ExtensionEmittedEvent ->
            extensions.emitRemoteEvent(event.extensionId, event.event)
        is CoreEvent.AppSettingsUpdated ->
            settingsStore.applyRemoteSnapshot(event.snapshot)
        is CoreEvent.DeepLinkResolved ->
            extensions.dispatchResolvedDeepLink(event.resolved.toModel())
        is CoreEvent.WebViewRequested ->
            handleRemoteWebViewEvent(event, coreClient, extensions, onShowWindow)
        is CoreEvent.PickFolderRequested ->
            handleRemotePickFolderEvent(event, coreClient, appScope, unmountGuard, onShowWindow)
        is CoreEvent.SnackbarRequested -> {
            extensions.enqueueRemoteSnackbar(
                messageId = event.messageId,
                extensionId = event.extensionId,
                text = event.text,
                actionLabel = event.actionLabel,
                onResolved = { clicked -> coreClient.sendSnackbarReply(event.messageId, clicked) },
            )
        }
        is CoreEvent.LoginRequested -> {
            onShowWindow()
            extensions.requestOpenLogin(event.extensionId)
        }
        is CoreEvent.ShowWindow -> {
            onShowWindow()
            if (event.playFiles.isNotEmpty()) coreClient.playLocalFiles(event.playFiles)
            event.openUrl?.let { url ->
                launchDesktopIncomingUrl(
                    appScope = appScope,
                    extensions = extensions,
                    activityStatus = activityStatus,
                    url = url,
                )
            }
        }
        CoreEvent.HideWindow -> onHideWindow()
        CoreEvent.QuitRequested -> onCoreQuit()
        is CoreEvent.DeleteWebViewProfile,
        is CoreEvent.VideoReattached,
        is CoreEvent.CliSessionOutput,
        is CoreEvent.CliSessionPrompt,
        is CoreEvent.CliSessionConfirm,
        is CoreEvent.CliSessionChoose -> Unit
    }
}

private fun launchDesktopIncomingUrl(
    appScope: CoroutineScope,
    extensions: ExtensionComponent,
    activityStatus: AppActivityStatusController,
    url: String,
) {
    appScope.launch {
        handleDesktopIncomingUrl(extensions, activityStatus, url)
    }
}

private suspend fun handleDesktopIncomingUrl(
    extensions: ExtensionComponent,
    activityStatus: AppActivityStatusController,
    url: String,
) {
    val result = activityStatus.runActivity("Opening link…") {
        extensions.handleIncomingUrl(url)
    }
    result.onSuccess { resolved ->
        if (resolved == null) {
            extensions.postMessage("echo", "No extension could open this link")
        }
    }.onFailure { err ->
        extensions.postMessage("echo", err.message ?: "Could not open link")
    }
}

private fun handleRemotePickFolderEvent(
    event: CoreEvent.PickFolderRequested,
    coreClient: EchoCoreClient,
    appScope: CoroutineScope,
    unmountGuard: DesktopUnmountGuard,
    onShowWindow: () -> Unit,
) {
    onShowWindow()
    appScope.launch {
        val result = unmountGuard.withUnmountBlocked {
            runCatchingNonCancellation {
                awaitDesktopFolderDialog(defaultLocation = event.initialPath)
            }
        }
        result.fold(
            onSuccess = { paths ->
                val picked = paths.firstOrNull()
                coreClient.sendPickFolderReply(
                    requestId = event.requestId,
                    path = picked,
                    cancelled = picked == null,
                )
            },
            onFailure = { err ->
                coreClient.sendPickFolderReply(
                    requestId = event.requestId,
                    errorMessage = err.message ?: "Folder picker failed",
                )
            },
        )
    }
}

private fun handleRemoteWebViewEvent(
    event: CoreEvent.WebViewRequested,
    coreClient: EchoCoreClient,
    extensions: ExtensionComponent,
    onShowWindow: () -> Unit,
) {
    if (event.task.interactive) onShowWindow()
    extensions.enqueueRemoteWebView(
        requestId = event.requestId,
        extensionId = event.extensionId,
        task = event.task,
        onComplete = { result ->
            coreClient.sendWebViewReply(event.requestId, ok = true, result = result)
        },
        onCancel = {
            coreClient.sendWebViewReply(event.requestId, ok = false, cancelled = true)
        },
        onFail = { err ->
            coreClient.sendWebViewReply(
                requestId = event.requestId,
                ok = false,
                errorMessage = err.message ?: "Embedded WebView failed",
            )
        },
    )
}

private suspend fun runDesktopStartupTasks(
    launch: DesktopCliOutcome.LaunchGui,
    coreConn: EchoCoreConnection,
    extensions: ExtensionComponent,
    activityStatus: AppActivityStatusController,
) {
    val coreClient = coreConn.client
    val allPlayFiles = buildList {
        addAll(coreConn.initialState.pendingPlayFiles)
        addAll(launch.initialPlayFiles)
    }
    if (allPlayFiles.isNotEmpty()) {
        coreClient.playLocalFiles(allPlayFiles)
    }
    val queuedInstalls = launch.initialInstallTargets.map { target ->
        val label = target.substringAfterLast('/').substringAfterLast('\\').ifBlank { target }
        target to activityStatus.beginExtensionInstall(label = label, stage = "Queued", isActive = false)
    }
    try {
        for ([target, token] in queuedInstalls) {
            token.update(stage = "Installing…", isActive = true)
            val result = try {
                installDesktopExtensionTarget(extensions, target)
            } finally {
                token.finish()
            }
            result.fold(
                onSuccess = { loaded ->
                    println(formatInstalledExtensionsSummary(loaded))
                },
                onFailure = { err ->
                    extensions.postMessage("echo", "Install failed: ${err.message ?: target}")
                    Unit
                },
            )
        }
    } finally {
        queuedInstalls.forEach { it.second.finish() }
    }
    for (idOrPkg in launch.initialUninstallTargets) {
        val result = activityStatus.runActivity(
            initialMessage = "Uninstalling extension…",
            kind = AppActivityKind.ExtensionUninstall,
        ) {
            extensions.uninstallByIdOrPackage(idOrPkg)
        }
        result.fold(
            onSuccess = { pkgId ->
                println("Uninstalled $pkgId")
            },
            onFailure = { err ->
                extensions.postMessage("echo", "Uninstall failed: ${err.message ?: idOrPkg}")
                Unit
            },
        )
    }
    val pendingUrl = launch.initialUrl ?: coreConn.initialState.pendingOpenUrl
    pendingUrl?.let { url ->
        handleDesktopIncomingUrl(extensions, activityStatus, url)
    }
}

private fun shutdownDesktopRuntime(
    runtime: EchoAppRuntime,
    coreClient: EchoCoreClient,
    sessionHolder: CoreUiSessionHolder,
) {
    runBlocking {
        when (sessionHolder.exitMode) {
            DesktopExitMode.DetachToCore -> coreClient.close()
            DesktopExitMode.QuitAll -> {
                if (sessionHolder.quitHandled.compareAndSet(expectedValue = false, newValue = true)) {
                    coreClient.shutdownCoreAndClose()
                } else {
                    coreClient.close()
                }
            }
            DesktopExitMode.CoreRequestedQuit -> coreClient.close()
        }
        val finished = withTimeoutOrNull(DESKTOP_SHUTDOWN_TIMEOUT_MS.milliseconds) {
            runtime.closeAndJoin()
            true
        }
        if (finished != true) {
            runtime.close()
        }
    }
}

@Composable
@ComposableOpenTarget(-1)
private fun ApplicationScope.EchoDesktopWindow(
    windowState: WindowState,
    windowVisible: Boolean,
    showAppContent: Boolean,
    appName: String,
    windowIcon: Painter,
    windowTitleBar: TitleBar,
    traySupported: Boolean,
    trayEnabled: Boolean,
    appScope: CoroutineScope,
    settingsStore: AppSettingsStore,
    playback: PlaybackComponent,
    extensions: ExtensionComponent,
    playbackBridge: ExtensionPlaybackBridge,
    fullscreenControl: WindowFullscreenControl,
    shortcutController: EchoShortcutController,
    escapeNavigationInput: EscapeNavigationInput,
    persistedBackStack: MutableList<AppNavKey>,
    persistedPlayerExpanded: MutableState<Boolean>,
    uiSessionStore: UiSessionStore,
    unmountGuard: DesktopUnmountGuard,
    activityStatus: AppActivityStatusController,
    sessionHolder: CoreUiSessionHolder,
    onDarkThemeChanged: (Boolean) -> Unit,
    onShowWindow: () -> Unit,
    onHideWindow: () -> Unit,
    onQuit: () -> Unit,
) {
    Window(
        onCloseRequest = {
            if (trayEnabled) onHideWindow() else onQuit()
        },
        state = windowState,
        visible = windowVisible,
        title = appName,
        icon = windowIcon,
        titleBar = windowTitleBar,
        onPreviewKeyEvent = { event ->
            handleDesktopPreviewKey(
                event = event,
                shortcutController = shortcutController,
                onQuit = onQuit,
                onCloseOrHide = { if (trayEnabled) onHideWindow() else onQuit() },
                onAdjustZoom = { deltaPercent -> adjustDesktopZoom(settingsStore, deltaPercent) },
                onResetZoom = {
                    settingsStore.update { it.copy(uiZoomPercent = DEFAULT_UI_ZOOM_PERCENT) }
                },
            )
        },
        onKeyEvent = { event ->
            handleDesktopFallbackKey(
                event = event,
                shortcutController = shortcutController,
                onNavigateBack = escapeNavigationInput::back,
                onToggleFullscreen = fullscreenControl.toggle,
            )
        },
    ) {
        LaunchedEffect(window) {
            window.minimumSize = DpSize(MIN_WINDOW_SIZE_DP.dp, MIN_WINDOW_SIZE_DP.dp)
        }
        DisposableEffect(window, sessionHolder) {
            sessionHolder.requestWindowFocus = window::requestFocus
            onDispose {
                if (sessionHolder.requestWindowFocus == window::requestFocus) {
                    sessionHolder.requestWindowFocus = null
                }
            }
        }
        val navigationEventDispatcherOwner = LocalNavigationEventDispatcherOwner.current
        DisposableEffect(navigationEventDispatcherOwner, escapeNavigationInput) {
            val dispatcher = navigationEventDispatcherOwner?.navigationEventDispatcher
            dispatcher?.addInput(escapeNavigationInput)
            onDispose { dispatcher?.removeInput(escapeNavigationInput) }
        }
        val accentColor = LocalPlatformAccentColor.current
        val systemTheme = remember(accentColor) {
            accentColor?.let { seed ->
                PlatformSystemTheme(
                    primaryColor = seed,
                    colorScheme = { dark ->
                        dynamicColorScheme(
                            seedColor = seed,
                            primary = seed,
                            isDark = dark,
                            style = PaletteStyle.Rainbow,
                            specVersion = ColorSpec.SpecVersion.SPEC_2021,
                        )
                    },
                )
            }
        }
        val attentionRequester = rememberDesktopWindowAttentionRequester(
            windowKey = window,
            appScope = appScope,
            isHiddenOrMinimized = { !windowVisible || windowState.isMinimized },
            showWindow = onShowWindow,
            requestWindowFocus = window::requestFocus,
        )
        val saveableStateHolder = rememberSaveableStateHolder()
        CompositionLocalProvider(
            LocalPlatformSystemTheme provides systemTheme,
            LocalOnDarkThemeChanged provides onDarkThemeChanged,
            LocalAppSettings provides settingsStore,
            LocalNativeTitleBarSupported provides true,
            LocalTrayIconSupported provides traySupported,
            LocalPlaybackComponent provides playback,
            LocalExtensionComponent provides extensions,
            LocalExtensionPlaybackBridge provides playbackBridge,
            LocalWindowFullscreenControl provides fullscreenControl,
            LocalWindowAttentionRequester provides attentionRequester,
            LocalEchoShortcutController provides shortcutController,
            LocalPersistedAppBackStack provides persistedBackStack,
            LocalPersistedPlayerExpanded provides persistedPlayerExpanded,
            LocalUiSessionStore provides uiSessionStore,
            LocalDesktopUnmountGuard provides unmountGuard,
            LocalAppActivityStatus provides activityStatus,
        ) {
            DesktopWindowAppHost(
                showAppContent = showAppContent,
                saveableStateHolder = saveableStateHolder,
                settingsStore = settingsStore,
            )
        }
    }
}

@Composable
private fun DesktopWindowAppHost(
    showAppContent: Boolean,
    saveableStateHolder: SaveableStateHolder,
    settingsStore: AppSettingsStore,
) {
    if (!showAppContent) return
    saveableStateHolder.SaveableStateProvider("echo-desktop-app") {
        Box(
            Modifier.fillMaxSize().onCtrlScrollDensityChange { scrollY ->
                val stepDelta = (-scrollY * UI_ZOOM_PERCENT_STEP).roundToInt()
                if (stepDelta != 0) adjustDesktopZoom(settingsStore, stepDelta)
            },
        ) {
            App()
        }
    }
}

@Composable
private fun rememberDesktopWindowAttentionRequester(
    windowKey: Any,
    appScope: CoroutineScope,
    isHiddenOrMinimized: () -> Boolean,
    showWindow: () -> Unit,
    requestWindowFocus: () -> Unit,
): WindowAttentionRequester = remember(windowKey, appScope) {
    object : WindowAttentionRequester {
        override fun requestAttention(reason: String?) {
            val needsUnhide = isHiddenOrMinimized()
            if (needsUnhide) {
                showWindow()
            }
            appScope.launch {
                if (needsUnhide) {
                    withFrameNanos {}
                }
                requestWindowFocus()
                requestDesktopWindowAttention()
            }
        }

        override fun clearAttention() {
            clearDesktopWindowAttention()
        }
    }
}

private fun adjustDesktopZoom(
    settingsStore: AppSettingsStore,
    deltaPercent: Int,
) {
    settingsStore.update { current ->
        val next = (current.uiZoomPercent + deltaPercent)
            .coerceIn(MIN_UI_ZOOM_PERCENT, MAX_UI_ZOOM_PERCENT)
        current.copy(uiZoomPercent = next)
    }
}

private fun handleDesktopPreviewKey(
    event: KeyEvent,
    shortcutController: EchoShortcutController,
    onQuit: () -> Unit,
    onCloseOrHide: () -> Unit,
    onAdjustZoom: (Int) -> Unit,
    onResetZoom: () -> Unit,
): Boolean {
    val stroke = event.toEchoKeyStroke()
    when (resolveDesktopWindowPreviewShortcut(stroke, shortcutController.usesMeta)) {
        DesktopWindowShortcutAction.QuitApplication -> {
            onQuit()
            return true
        }
        DesktopWindowShortcutAction.CloseOrHideWindow -> {
            onCloseOrHide()
            return true
        }
        DesktopWindowShortcutAction.ZoomIn -> {
            onAdjustZoom(ZOOM_KEY_STEP_PERCENT)
            return true
        }
        DesktopWindowShortcutAction.ZoomOut -> {
            onAdjustZoom(-ZOOM_KEY_STEP_PERCENT)
            return true
        }
        DesktopWindowShortcutAction.ResetZoom -> {
            onResetZoom()
            return true
        }
        DesktopWindowShortcutAction.ToggleFullscreen,
        DesktopWindowShortcutAction.NavigateBack,
        null -> Unit
    }
    return shortcutController.handlePreviewKeyStroke(stroke)
}

private fun handleDesktopFallbackKey(
    event: KeyEvent,
    shortcutController: EchoShortcutController,
    onNavigateBack: () -> Boolean,
    onToggleFullscreen: () -> Unit,
): Boolean {
    val stroke = event.toEchoKeyStroke()
    when (resolveDesktopWindowFallbackShortcut(stroke)) {
        DesktopWindowShortcutAction.NavigateBack -> return onNavigateBack()
        DesktopWindowShortcutAction.ToggleFullscreen -> {
            onToggleFullscreen()
            return true
        }
        DesktopWindowShortcutAction.QuitApplication,
        DesktopWindowShortcutAction.CloseOrHideWindow,
        DesktopWindowShortcutAction.ZoomIn,
        DesktopWindowShortcutAction.ZoomOut,
        DesktopWindowShortcutAction.ResetZoom,
        null -> Unit
    }
    return shortcutController.handleFallbackKeyStroke(stroke)
}

private class EscapeNavigationInput : NavigationEventInput() {
    private var canHandleBack = false

    fun back(): Boolean {
        if (!canHandleBack) return false
        dispatchOnBackCompleted()
        return true
    }

    override fun onRemoved() {
        canHandleBack = false
    }

    override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
        canHandleBack = hasEnabledHandlers
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Suppress("UnnecessaryOptInAnnotation")
private fun Modifier.onCtrlScrollDensityChange(onScroll: (Float) -> Unit): Modifier {
    return onPointerEvent(PointerEventType.Scroll, PointerEventPass.Initial) { event ->
        if (!event.keyboardModifiers.isCtrlPressed) return@onPointerEvent

        val scrollDelta = event.changes.firstOrNull()?.scrollDelta?.y ?: return@onPointerEvent
        if (scrollDelta == 0f) return@onPointerEvent

        event.changes.forEach { it.consume() }
        onScroll(scrollDelta)
    }
}

private class TintedPainter(
    private val delegate: Painter,
    private val tint: Color,
) : Painter() {
    private val colorFilter = ColorFilter.tint(tint)

    override val intrinsicSize: Size get() = delegate.intrinsicSize

    override fun DrawScope.onDraw() {
        with(delegate) {
            draw(size = size, colorFilter = colorFilter)
        }
    }

    override fun equals(other: Any?): Boolean =
        other is TintedPainter && delegate == other.delegate && tint == other.tint

    override fun hashCode(): Int = 31 * delegate.hashCode() + tint.hashCode()
}

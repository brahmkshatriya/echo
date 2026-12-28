package dev.brahmkshatriya.echo

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ComposableOpenTarget
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.material3.dynamicColorScheme
import dev.brahmkshatriya.echo.app.extensions.DesktopCliOutcome
import dev.brahmkshatriya.echo.app.extensions.DesktopExtensionCli
import dev.brahmkshatriya.echo.app.extensions.DesktopLinkIpc
import dev.brahmkshatriya.echo.app.extensions.EchoAppRuntime
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.formatInstalledExtensionsSummary
import dev.brahmkshatriya.echo.app.extensions.installDesktopExtensionTarget
import dev.brahmkshatriya.echo.app.extensions.playDesktopLocalAudioFiles
import dev.brahmkshatriya.echo.app.platform.LocalWindowAttentionRequester
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.WindowAttentionRequester
import dev.brahmkshatriya.echo.app.platform.WindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.clearDesktopWindowAttention
import dev.brahmkshatriya.echo.app.platform.createPlaybackComponent
import dev.brahmkshatriya.echo.app.platform.installFatalCrashHandler
import dev.brahmkshatriya.echo.app.platform.requestDesktopWindowAttention
import dev.brahmkshatriya.echo.app.playback.PlayerSession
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
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.shortcuts.DesktopWindowShortcutAction
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.LocalEchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.resolveDesktopWindowFallbackShortcut
import dev.brahmkshatriya.echo.app.ui.shortcuts.resolveDesktopWindowPreviewShortcut
import dev.brahmkshatriya.echo.app.ui.shortcuts.toEchoKeyStroke
import dev.brahmkshatriya.echo.app.ui.theme.LocalOnDarkThemeChanged
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlatformSystemTheme
import dev.brahmkshatriya.echo.app.ui.theme.PlatformSystemTheme
import dev.brahmkshatriya.echo.extensions.kmplayer.kmplayerBuiltInExtension
import dev.brahmkshatriya.echo.offline.offlineBuiltInExtension
import echo.client.generated.resources.Res
import echo.client.generated.resources.app_name
import echo.client.generated.resources.ic_app_icon
import echo.client.generated.resources.ic_app_logo
import kotlin.math.roundToInt
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val ZOOM_KEY_STEP_PERCENT = 10
private const val MIN_WINDOW_SIZE_DP = 256
private const val DESKTOP_SHUTDOWN_TIMEOUT_MS = 1_500L

fun main(args: Array<String>) {
    NativeDesktopProcess.setCurrentProcessName("echo")
    installFatalCrashHandler()
    val launch = when (val outcome = DesktopExtensionCli.run(args)) {
        is DesktopCliOutcome.Exit -> exitProcess(outcome.code)
        is DesktopCliOutcome.LaunchGui -> outcome
    }
    application {
    val runtime = remember {
        EchoAppRuntime.create(
            playback = createPlaybackComponent(),
            builtInExtensions = listOf(
                kmplayerBuiltInExtension(),
                offlineBuiltInExtension(),
            ),
        )
    }
    val playback = runtime.playback
    val extensions = runtime.extensions
    val playbackBridge = runtime.playbackBridge
    val settingsStore = remember(extensions) {
        createAppSettingsStore(extensions).also { store ->
            runBlocking { store.load() }
        }
    }
    val appScope = rememberCoroutineScope()
    DisposableEffect(runtime) {
        onDispose {
            DesktopLinkIpc.stopServer()
            runBlocking {
                val finished = withTimeoutOrNull(DESKTOP_SHUTDOWN_TIMEOUT_MS.milliseconds) {
                    runtime.closeAndJoin()
                    true
                }
                if (finished != true) {
                    runtime.close()
                }
            }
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
    val windowState =
        rememberWindowState(
            position = WindowPosition.Aligned(Alignment.Center),
            size = DpSize(960.dp, 640.dp),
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
    val traySupported = remember { isTraySupported }
    var windowVisible by remember { mutableStateOf(true) }
    val windowForeground = windowVisible && !windowState.isMinimized
    LaunchedEffect(extensions, windowForeground) {
        extensions.setAppInForeground(windowForeground)
    }
    val showWindow = {
        windowVisible = true
        windowState.isMinimized = false
    }
    LaunchedEffect(extensions, playback, appScope) {
        DesktopLinkIpc.startServer(appScope) { command ->
            DesktopExtensionCli.handleIpcCommand(
                extensions = extensions,
                session = playback.session,
                showWindow = { appScope.launch { showWindow() } },
                command = command,
            )
        }
        if (launch.initialPlayFiles.isNotEmpty()) {
            playbackBridge.ensureReadyForPlayback()
            playDesktopLocalAudioFiles(playback.session, launch.initialPlayFiles)
        }
        for (target in launch.initialInstallTargets) {
            installDesktopExtensionTarget(extensions, target).fold(
                onSuccess = { loaded ->
                    println(formatInstalledExtensionsSummary(loaded))
                    extensions.postMessage("echo", "Installed ${loaded.joinToString { it.name }}")
                    Unit
                },
                onFailure = { err ->
                    extensions.postMessage("echo", "Install failed: ${err.message ?: target}")
                    Unit
                },
            )
        }
        for (idOrPkg in launch.initialUninstallTargets) {
            extensions.uninstallByIdOrPackage(idOrPkg).fold(
                onSuccess = { pkgId ->
                    println("Uninstalled $pkgId")
                    extensions.postMessage("echo", "Uninstalled $pkgId")
                    Unit
                },
                onFailure = { err ->
                    extensions.postMessage("echo", "Uninstall failed: ${err.message ?: idOrPkg}")
                    Unit
                },
            )
        }
        launch.initialUrl?.let { url ->
            extensions.handleIncomingUrl(url)
        }
    }
    val hideWindow = {
        windowVisible = false
    }
    val toggleWindow = {
        if (windowVisible && !windowState.isMinimized) hideWindow() else showWindow()
    }
    if (traySupported) {
        EchoTray(
            appName = appName,
            icon = trayIcon,
            session = playback.session,
            windowOpen = windowVisible && !windowState.isMinimized,
            onToggleWindow = toggleWindow,
            onQuit = ::exitApplication,
        )
    }
    val windowTitleBar = if (settingsStore.snapshot.nativeTitleBar) {
        TitleBar.Native
    } else {
        TitleBar.Auto(foreground = if (resolvedDarkTheme) Color.White else Color.Black)
    }
    Window(
        onCloseRequest = {
            if (traySupported) hideWindow() else exitApplication()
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
                onQuit = ::exitApplication,
                onCloseOrHide = { if (traySupported) hideWindow() else exitApplication() },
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
        val onDarkThemeChanged: (Boolean) -> Unit = remember {
            { dark -> resolvedDarkTheme = dark }
        }
        val attentionRequester = rememberDesktopWindowAttentionRequester(
            windowKey = window,
            appScope = appScope,
            isHiddenOrMinimized = { !windowVisible || windowState.isMinimized },
            showWindow = showWindow,
            requestWindowFocus = window::requestFocus,
        )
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
        ) {
            Box(
                Modifier.fillMaxSize().onCtrlScrollDensityChange { scrollY ->
                    val stepDelta = (-scrollY * UI_ZOOM_PERCENT_STEP).roundToInt()
                    if (stepDelta != 0) adjustDesktopZoom(settingsStore, stepDelta)
                }
            ) {
                App()
            }
        }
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

@Composable
@ComposableOpenTarget(-1)
private fun ApplicationScope.EchoTray(
    appName: String,
    icon: Painter,
    session: PlayerSession,
    windowOpen: Boolean,
    onToggleWindow: () -> Unit,
    onQuit: () -> Unit,
) {
    val currentMedia = session.currentMedia
    val trayTooltip = currentMedia?.let { media ->
        if (media.artist.isNotBlank()) "$appName - ${media.title} · ${media.artist}"
        else "$appName - ${media.title}"
    } ?: appName
    Tray(
        icon = icon,
        tooltip = trayTooltip,
        onAction = onToggleWindow,
    ) {
        Item(if (windowOpen) "Hide $appName" else "Show $appName") {
            onToggleWindow()
        }
        if (session.hasQueue) {
            Separator()
            Item(if (session.isPlaying) "Pause" else "Play") {
                session.togglePlayPause()
            }
            Item("Previous", enabled = currentMedia != null) {
                session.previous()
            }
            Item("Next", enabled = session.nextEntryId() != null) {
                session.next()
            }
        }
        Separator()
        Item("Quit", onClick = onQuit)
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

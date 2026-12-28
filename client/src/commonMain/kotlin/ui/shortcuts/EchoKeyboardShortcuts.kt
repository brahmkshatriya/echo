package dev.brahmkshatriya.echo.app.ui.shortcuts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.navigation3.runtime.NavKey
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.main.MainRoute

const val SHORTCUT_SEEK_SHORT_MS = 5_000L
const val SHORTCUT_SEEK_LONG_MS = 10_000L

data class EchoKeyStroke(
    val key: Key,
    val type: KeyEventType,
    val isCtrlPressed: Boolean = false,
    val isMetaPressed: Boolean = false,
    val isAltPressed: Boolean = false,
    val isShiftPressed: Boolean = false,
)

fun KeyEvent.toEchoKeyStroke(): EchoKeyStroke = EchoKeyStroke(
    key = key,
    type = type,
    isCtrlPressed = isCtrlPressed,
    isMetaPressed = isMetaPressed,
    isAltPressed = isAltPressed,
    isShiftPressed = isShiftPressed,
)

enum class DesktopWindowShortcutAction {
    ToggleFullscreen,
    QuitApplication,
    CloseOrHideWindow,
    ZoomIn,
    ZoomOut,
    ResetZoom,
    NavigateBack,
}

sealed interface EchoShortcutAction {
    data object TogglePlayPause : EchoShortcutAction
    data object Play : EchoShortcutAction
    data object Pause : EchoShortcutAction
    data object NextTrack : EchoShortcutAction
    data object PreviousTrack : EchoShortcutAction
    data class SeekRelative(val deltaMs: Long) : EchoShortcutAction
    data class SeekToPercent(val percent: Int) : EchoShortcutAction
    data class VolumeStep(val deltaSteps: Int) : EchoShortcutAction
    data object ToggleMute : EchoShortcutAction
    data object ToggleShuffle : EchoShortcutAction
    data object CycleRepeat : EchoShortcutAction
    data object ToggleLike : EchoShortcutAction
    data object ToggleQueuePanel : EchoShortcutAction
    data object ToggleLyricsPanel : EchoShortcutAction
    data object ToggleInfoPanel : EchoShortcutAction
    data object TogglePlayerExpanded : EchoShortcutAction
    data object ToggleFullscreen : EchoShortcutAction
    data object OpenGlobalSearch : EchoShortcutAction
    data object OpenLocalOrGlobalSearch : EchoShortcutAction
    data object OpenSettings : EchoShortcutAction
    data class OpenMainTab(val route: MainRoute) : EchoShortcutAction
    data object NavigateBack : EchoShortcutAction
    data object NavigateForward : EchoShortcutAction
    data object RefreshActivePage : EchoShortcutAction
}

fun usesMetaShortcutModifier(platformName: String = getPlatform().name): Boolean =
    platformName.contains("MACOSX", ignoreCase = true) ||
        platformName.contains("macOS", ignoreCase = true) ||
        platformName.startsWith("iOS", ignoreCase = true) ||
        platformName.startsWith("iPadOS", ignoreCase = true)

private fun EchoKeyStroke.isPrimaryOnly(usesMeta: Boolean): Boolean =
    if (usesMeta) isMetaPressed && !isCtrlPressed && !isAltPressed && !isShiftPressed
    else isCtrlPressed && !isMetaPressed && !isAltPressed && !isShiftPressed

private fun EchoKeyStroke.isPrimaryAllowingShift(usesMeta: Boolean): Boolean =
    if (usesMeta) isMetaPressed && !isCtrlPressed && !isAltPressed
    else isCtrlPressed && !isMetaPressed && !isAltPressed

private fun EchoKeyStroke.isPrimaryAndShift(usesMeta: Boolean): Boolean =
    if (usesMeta) isMetaPressed && !isCtrlPressed && !isAltPressed && isShiftPressed
    else isCtrlPressed && !isMetaPressed && !isAltPressed && isShiftPressed

private fun EchoKeyStroke.hasNoModifiers(): Boolean =
    !isCtrlPressed && !isMetaPressed && !isAltPressed && !isShiftPressed

private fun EchoKeyStroke.isShiftOnly(): Boolean =
    isShiftPressed && !isCtrlPressed && !isMetaPressed && !isAltPressed

private fun EchoKeyStroke.isAltOnly(): Boolean =
    isAltPressed && !isCtrlPressed && !isMetaPressed && !isShiftPressed

fun resolveDesktopWindowPreviewShortcut(
    stroke: EchoKeyStroke,
    usesMeta: Boolean,
): DesktopWindowShortcutAction? {
    if (stroke.type != KeyEventType.KeyDown) return null
    return when {
        stroke.isPrimaryOnly(usesMeta) && stroke.key == Key.Q ->
            DesktopWindowShortcutAction.QuitApplication
        stroke.isPrimaryOnly(usesMeta) && stroke.key == Key.W ->
            DesktopWindowShortcutAction.CloseOrHideWindow
        stroke.isPrimaryAllowingShift(usesMeta) &&
            (stroke.key == Key.Equals || stroke.key == Key.Plus || stroke.key == Key.NumPadAdd) ->
            DesktopWindowShortcutAction.ZoomIn
        stroke.isPrimaryOnly(usesMeta) &&
            (stroke.key == Key.Minus || stroke.key == Key.NumPadSubtract) ->
            DesktopWindowShortcutAction.ZoomOut
        stroke.isPrimaryOnly(usesMeta) &&
            (stroke.key == Key.Zero || stroke.key == Key.NumPad0) ->
            DesktopWindowShortcutAction.ResetZoom
        else -> null
    }
}

fun resolveDesktopWindowFallbackShortcut(stroke: EchoKeyStroke): DesktopWindowShortcutAction? {
    if (!stroke.hasNoModifiers()) return null
    return when (stroke.key) {
        Key.Escape -> DesktopWindowShortcutAction.NavigateBack.takeIf { stroke.type == KeyEventType.KeyDown }
        Key.F11 -> DesktopWindowShortcutAction.ToggleFullscreen.takeIf { stroke.type == KeyEventType.KeyUp }
        else -> null
    }
}

fun resolvePreviewShortcut(
    stroke: EchoKeyStroke,
    usesMeta: Boolean,
    isTextInputActive: Boolean,
    allowAppShortcuts: Boolean = true,
    allowBackShortcut: Boolean = true,
    allowFullscreenShortcut: Boolean = false,
): EchoShortcutAction? {
    if (stroke.type == KeyEventType.KeyUp) {
        if (allowFullscreenShortcut && stroke.hasNoModifiers() && stroke.key == Key.F11) {
            return EchoShortcutAction.ToggleFullscreen
        }
        return null
    }
    if (stroke.type != KeyEventType.KeyDown) return null

    resolveHardwareMediaShortcut(stroke)?.let { return it }

    if (allowBackShortcut && stroke.isAltOnly() && isLeftArrow(stroke.key)) {
        return EchoShortcutAction.NavigateBack
    }
    if (!allowAppShortcuts) return null
    if (stroke.isAltOnly() && isRightArrow(stroke.key)) {
        return EchoShortcutAction.NavigateForward
    }
    if (stroke.hasNoModifiers() && stroke.key == Key.Forward) {
        return EchoShortcutAction.NavigateForward
    }

    resolveGlobalNavigationShortcut(stroke, usesMeta)?.let { return it }

    if (isTextInputActive) return null
    if (stroke.hasNoModifiers() && stroke.key == Key.Spacebar) {
        return EchoShortcutAction.TogglePlayPause
    }
    return resolveModifiedPlaybackShortcut(stroke, usesMeta)
}

fun resolveFallbackShortcut(
    stroke: EchoKeyStroke,
    isTextInputActive: Boolean,
    allowFallbackShortcuts: Boolean = true,
): EchoShortcutAction? {
    if (stroke.type != KeyEventType.KeyDown) return null
    if (isTextInputActive || !allowFallbackShortcuts) return null

    if (stroke.isShiftOnly()) {
        return when (stroke.key) {
            Key.N -> EchoShortcutAction.NextTrack
            Key.P -> EchoShortcutAction.PreviousTrack
            Key.L -> EchoShortcutAction.ToggleLyricsPanel
            else -> null
        }
    }
    if (!stroke.hasNoModifiers()) return null

    seekPercentForDigitKey(stroke.key)?.let { return EchoShortcutAction.SeekToPercent(it) }

    return when (stroke.key) {
        Key.K -> EchoShortcutAction.TogglePlayPause
        Key.DirectionLeft, Key.NumPadDirectionLeft ->
            EchoShortcutAction.SeekRelative(-SHORTCUT_SEEK_SHORT_MS)
        Key.DirectionRight, Key.NumPadDirectionRight ->
            EchoShortcutAction.SeekRelative(SHORTCUT_SEEK_SHORT_MS)
        Key.J -> EchoShortcutAction.SeekRelative(-SHORTCUT_SEEK_LONG_MS)
        Key.L -> EchoShortcutAction.SeekRelative(SHORTCUT_SEEK_LONG_MS)
        Key.MoveHome -> EchoShortcutAction.SeekToPercent(0)
        Key.M -> EchoShortcutAction.ToggleMute
        Key.S -> EchoShortcutAction.ToggleShuffle
        Key.R -> EchoShortcutAction.CycleRepeat
        Key.Q -> EchoShortcutAction.ToggleQueuePanel
        Key.Y -> EchoShortcutAction.ToggleLyricsPanel
        Key.I -> EchoShortcutAction.ToggleInfoPanel
        Key.F -> EchoShortcutAction.TogglePlayerExpanded
        Key.Slash -> EchoShortcutAction.OpenLocalOrGlobalSearch
        else -> null
    }
}

private fun resolveHardwareMediaShortcut(stroke: EchoKeyStroke): EchoShortcutAction? =
    when (stroke.key) {
        Key.MediaPlayPause -> EchoShortcutAction.TogglePlayPause
        Key.MediaPlay -> EchoShortcutAction.Play
        Key.MediaPause, Key.MediaStop -> EchoShortcutAction.Pause
        Key.MediaNext -> EchoShortcutAction.NextTrack
        Key.MediaPrevious -> EchoShortcutAction.PreviousTrack
        else -> null
    }

private fun resolveGlobalNavigationShortcut(
    stroke: EchoKeyStroke,
    usesMeta: Boolean,
): EchoShortcutAction? = when {
    stroke.isPrimaryOnly(usesMeta) && stroke.key == Key.K -> EchoShortcutAction.OpenGlobalSearch
    stroke.isPrimaryOnly(usesMeta) && stroke.key == Key.F -> EchoShortcutAction.OpenLocalOrGlobalSearch
    stroke.isPrimaryOnly(usesMeta) && stroke.key == Key.Comma -> EchoShortcutAction.OpenSettings
    stroke.isAltOnly() && (stroke.key == Key.One || stroke.key == Key.NumPad1) ->
        EchoShortcutAction.OpenMainTab(MainRoute.Home)
    stroke.isAltOnly() && (stroke.key == Key.Two || stroke.key == Key.NumPad2) ->
        EchoShortcutAction.OpenMainTab(MainRoute.Search)
    stroke.isAltOnly() && (stroke.key == Key.Three || stroke.key == Key.NumPad3) ->
        EchoShortcutAction.OpenMainTab(MainRoute.Library)
    stroke.hasNoModifiers() && stroke.key == Key.F5 -> EchoShortcutAction.RefreshActivePage
    else -> null
}

private fun resolveModifiedPlaybackShortcut(
    stroke: EchoKeyStroke,
    usesMeta: Boolean,
): EchoShortcutAction? = when {
    stroke.isPrimaryAndShift(usesMeta) && isDownArrow(stroke.key) ->
        EchoShortcutAction.ToggleMute
    stroke.isPrimaryOnly(usesMeta) && isRightArrow(stroke.key) ->
        EchoShortcutAction.NextTrack
    stroke.isPrimaryOnly(usesMeta) && isLeftArrow(stroke.key) ->
        EchoShortcutAction.PreviousTrack
    stroke.isPrimaryOnly(usesMeta) && isUpArrow(stroke.key) ->
        EchoShortcutAction.VolumeStep(deltaSteps = 1)
    stroke.isPrimaryOnly(usesMeta) && isDownArrow(stroke.key) ->
        EchoShortcutAction.VolumeStep(deltaSteps = -1)
    stroke.isPrimaryOnly(usesMeta) && stroke.key == Key.S ->
        EchoShortcutAction.ToggleShuffle
    stroke.isPrimaryOnly(usesMeta) && stroke.key == Key.R ->
        EchoShortcutAction.CycleRepeat
    stroke.isPrimaryOnly(usesMeta) && stroke.key == Key.L ->
        EchoShortcutAction.ToggleLike
    else -> null
}

private fun isLeftArrow(key: Key): Boolean =
    key == Key.DirectionLeft || key == Key.NumPadDirectionLeft

private fun isRightArrow(key: Key): Boolean =
    key == Key.DirectionRight || key == Key.NumPadDirectionRight

private fun isUpArrow(key: Key): Boolean =
    key == Key.DirectionUp || key == Key.NumPadDirectionUp

private fun isDownArrow(key: Key): Boolean =
    key == Key.DirectionDown || key == Key.NumPadDirectionDown

private fun seekPercentForDigitKey(key: Key): Int? = when (key) {
    Key.Zero, Key.NumPad0 -> 0
    Key.One, Key.NumPad1 -> 10
    Key.Two, Key.NumPad2 -> 20
    Key.Three, Key.NumPad3 -> 30
    Key.Four, Key.NumPad4 -> 40
    Key.Five, Key.NumPad5 -> 50
    Key.Six, Key.NumPad6 -> 60
    Key.Seven, Key.NumPad7 -> 70
    Key.Eight, Key.NumPad8 -> 80
    Key.Nine, Key.NumPad9 -> 90
    else -> null
}

@Stable
class MainSearchExpandSignal {
    var version by mutableLongStateOf(0L)
        private set
    private var pending = false

    fun request() {
        pending = true
        version++
    }

    fun consume(): Boolean {
        if (!pending) return false
        pending = false
        return true
    }
}

@Stable
class EchoShortcutController(
    val usesMeta: Boolean = usesMetaShortcutModifier(),
    val allowFullscreenShortcut: Boolean = false,
    val observeComposeConsumption: Boolean = false,
    val handlePointerHistoryNavigation: Boolean = true,
) {
    private var activeTextInputCount: Int = 0
    val isTextInputActive: Boolean
        get() = activeTextInputCount > 0

    private var activeModalCount: Int = 0
    val hasActiveModal: Boolean
        get() = activeModalCount > 0

    var allowAppShortcuts: Boolean = true
    var allowBackShortcut: Boolean = true
    var allowFallbackShortcuts: Boolean = true
    var activeNavKey: NavKey? = null

    var onAction: ((EchoShortcutAction) -> Boolean)? = null
    var onNavigateBack: (() -> Boolean)? = null

    private val paneSearchHandlers = LinkedHashMap<Any, () -> Unit>()
    private val pageRefreshHandlers = LinkedHashMap<Any, () -> Unit>()

    private var lastComposeSeenStroke: EchoKeyStroke? = null
    private var lastComposeUnconsumedStroke: EchoKeyStroke? = null
    private var consumedPreviewSpacebar: Boolean = false

    internal fun onTextInputStarted() {
        activeTextInputCount++
    }

    internal fun onTextInputEnded() {
        activeTextInputCount = (activeTextInputCount - 1).coerceAtLeast(0)
    }

    internal fun onModalOpened() {
        activeModalCount++
    }

    internal fun onModalClosed() {
        activeModalCount = (activeModalCount - 1).coerceAtLeast(0)
    }

    internal fun registerPaneSearch(key: Any, handler: () -> Unit) {
        paneSearchHandlers[key] = handler
    }

    internal fun unregisterPaneSearch(key: Any) {
        paneSearchHandlers.remove(key)
    }

    internal fun registerPageRefresh(key: Any, handler: () -> Unit) {
        pageRefreshHandlers[key] = handler
    }

    internal fun unregisterPageRefresh(key: Any) {
        pageRefreshHandlers.remove(key)
    }

    internal fun triggerActivePaneSearch(): Boolean {
        val currentKey = activeNavKey
        val handler = (if (currentKey != null) paneSearchHandlers[currentKey] else null)
            ?: return false
        handler()
        return true
    }

    internal fun triggerActivePageRefresh(): Boolean {
        val currentKey = activeNavKey
        val handler = (if (currentKey != null) pageRefreshHandlers[currentKey] else null)
            ?: pageRefreshHandlers.values.lastOrNull()
            ?: return false
        handler()
        return true
    }

    internal fun markComposeSaw(stroke: EchoKeyStroke) {
        lastComposeSeenStroke = stroke
        if (lastComposeUnconsumedStroke == stroke) {
            lastComposeUnconsumedStroke = null
        }
    }

    internal fun markComposeUnconsumed(stroke: EchoKeyStroke) {
        lastComposeUnconsumedStroke = stroke
    }

    fun consumeWasHandledByFocusedChild(stroke: EchoKeyStroke): Boolean {
        val seen = lastComposeSeenStroke
        val unconsumed = lastComposeUnconsumedStroke
        lastComposeSeenStroke = null
        lastComposeUnconsumedStroke = null
        return seen == stroke && unconsumed != stroke
    }

    fun handlePreviewKeyEvent(event: KeyEvent): Boolean =
        handlePreviewKeyStroke(event.toEchoKeyStroke())

    fun handleFallbackKeyEvent(event: KeyEvent): Boolean =
        handleFallbackKeyStroke(event.toEchoKeyStroke())

    fun handlePreviewKeyStroke(stroke: EchoKeyStroke): Boolean {
        if (stroke.key == Key.Spacebar && stroke.type == KeyEventType.KeyUp && consumedPreviewSpacebar) {
            consumedPreviewSpacebar = false
            return true
        }
        val action = resolvePreviewShortcut(
            stroke = stroke,
            usesMeta = usesMeta,
            isTextInputActive = isTextInputActive,
            allowAppShortcuts = allowAppShortcuts,
            allowBackShortcut = allowBackShortcut,
            allowFullscreenShortcut = allowFullscreenShortcut,
        ) ?: return false
        val handled = dispatch(action)
        if (handled && stroke.key == Key.Spacebar && stroke.type == KeyEventType.KeyDown) {
            consumedPreviewSpacebar = true
        }
        return handled
    }

    fun handleFallbackKeyStroke(stroke: EchoKeyStroke): Boolean {
        val action = resolveFallbackShortcut(
            stroke = stroke,
            isTextInputActive = isTextInputActive,
            allowFallbackShortcuts = allowFallbackShortcuts,
        ) ?: return false
        return dispatch(action)
    }

    fun dispatch(action: EchoShortcutAction): Boolean {
        if (action == EchoShortcutAction.NavigateBack) {
            if (onNavigateBack?.invoke() == true) return true
        }
        return onAction?.invoke(action) == true
    }
}

val LocalEchoShortcutController = staticCompositionLocalOf<EchoShortcutController?> { null }

@Composable
internal fun RegisterPageRefreshShortcut(onRefresh: () -> Unit) {
    val controller = LocalEchoShortcutController.current ?: return
    val key: Any = LocalCurrentNavKey.current ?: return
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    DisposableEffect(controller, key) {
        controller.registerPageRefresh(key) { currentOnRefresh() }
        onDispose { controller.unregisterPageRefresh(key) }
    }
}

@Composable
internal fun RegisterPaneSearchShortcut(onFocusSearch: () -> Unit) {
    val controller = LocalEchoShortcutController.current ?: return
    val key: Any = LocalCurrentNavKey.current ?: return
    val currentOnFocusSearch by rememberUpdatedState(onFocusSearch)
    DisposableEffect(controller, key) {
        controller.registerPaneSearch(key) { currentOnFocusSearch() }
        onDispose { controller.unregisterPaneSearch(key) }
    }
}

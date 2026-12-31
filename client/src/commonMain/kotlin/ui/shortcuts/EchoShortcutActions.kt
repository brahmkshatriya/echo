package dev.brahmkshatriya.echo.app.ui.shortcuts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import dev.brahmkshatriya.echo.app.platform.WindowFullscreenControl
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.LocalDesktopUnmountGuard
import dev.brahmkshatriya.echo.app.ui.Settings
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.ContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.popToMain
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.main.MainRoute
import dev.brahmkshatriya.echo.app.ui.player.DesktopPlayerTab
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationMode
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationState
import dev.brahmkshatriya.echo.app.ui.player.components.stepPlaybackVolume
import dev.brahmkshatriya.echo.app.ui.player.components.toggledMuteVolume

@Composable
internal fun ShortcutTextInputTracker(
    controller: EchoShortcutController,
    attachComposeKeyListeners: Boolean,
    content: @Composable () -> Unit,
) {
    val unmountGuard = LocalDesktopUnmountGuard.current
    val interceptor = remember(controller, unmountGuard) {
        PlatformTextInputInterceptor { request, nextHandler ->
            controller.onTextInputStarted()
            val pin = unmountGuard?.pinUnsafeToUnmount()
            try {
                nextHandler.startInputMethod(request)
            } finally {
                pin?.release()
                controller.onTextInputEnded()
            }
        }
    }
    val keyModifier = when {
        attachComposeKeyListeners -> Modifier
            .onPreviewKeyEvent(controller::handlePreviewKeyEvent)
            .onKeyEvent(controller::handleFallbackKeyEvent)
        controller.observeComposeConsumption -> Modifier
            .onPreviewKeyEvent { event ->
                controller.markComposeSaw(event.toEchoKeyStroke())
                false
            }
            .onKeyEvent { event ->
                controller.markComposeUnconsumed(event.toEchoKeyStroke())
                false
            }
        else -> Modifier
    }
    BindFallbackNavigationBackInput(controller)
    InterceptPlatformTextInput(interceptor) {
        Box(
            Modifier
                .fillMaxSize()
                .then(keyModifier)
                .mouseHistoryNavigation(
                    enabled = controller.handlePointerHistoryNavigation,
                    onBack = { controller.dispatch(EchoShortcutAction.NavigateBack) },
                    onForward = { controller.dispatch(EchoShortcutAction.NavigateForward) },
                ),
        ) {
            content()
        }
    }
}

@Composable
private fun BindFallbackNavigationBackInput(controller: EchoShortcutController) {
    val owner = LocalNavigationEventDispatcherOwner.current ?: return
    val input = remember { ProgrammaticNavigationInput() }
    DisposableEffect(controller, owner, input) {
        if (controller.onNavigateBack != null) return@DisposableEffect onDispose {}
        val dispatcher = owner.navigationEventDispatcher
        val callback: () -> Boolean = input::back
        dispatcher.addInput(input)
        controller.onNavigateBack = callback
        onDispose {
            if (controller.onNavigateBack === callback) {
                controller.onNavigateBack = null
            }
            dispatcher.removeInput(input)
        }
    }
}

@Composable
internal fun BindAppContentShortcuts(
    controller: EchoShortcutController,
    session: PlayerSession,
    betterSheet: BetterSheet,
    presentation: PlayerPresentationState,
    windowOverlayHost: ContentOverlayHost,
    backStack: NavBackStack<NavKey>,
    forwardHistory: NavForwardHistory,
    searchExpandSignal: MainSearchExpandSignal,
    fullscreenControl: WindowFullscreenControl?,
) {
    SideEffect {
        controller.activeNavKey = backStack.lastOrNull()
    }
    DisposableEffect(
        controller,
        session,
        betterSheet,
        presentation,
        windowOverlayHost,
        backStack,
        forwardHistory,
        searchExpandSignal,
        fullscreenControl,
    ) {
        controller.onAction = { action ->
            executeEchoShortcutAction(
                action = action,
                controller = controller,
                session = session,
                betterSheet = betterSheet,
                presentation = presentation,
                windowOverlayHost = windowOverlayHost,
                backStack = backStack,
                forwardHistory = forwardHistory,
                searchExpandSignal = searchExpandSignal,
                fullscreenControl = fullscreenControl,
            )
        }
        onDispose {
            controller.onAction = null
            controller.activeNavKey = null
        }
    }
}

internal fun executeEchoShortcutAction(
    action: EchoShortcutAction,
    controller: EchoShortcutController,
    session: PlayerSession,
    betterSheet: BetterSheet,
    presentation: PlayerPresentationState,
    windowOverlayHost: ContentOverlayHost,
    backStack: NavBackStack<NavKey>,
    forwardHistory: NavForwardHistory,
    searchExpandSignal: MainSearchExpandSignal,
    fullscreenControl: WindowFullscreenControl?,
): Boolean = when (action) {
    EchoShortcutAction.TogglePlayPause -> executeWithQueue(session) { session.togglePlayPause() }
    EchoShortcutAction.Play -> executeWithQueue(session) { session.play() }
    EchoShortcutAction.Pause -> executeWithQueue(session) { session.pause() }
    EchoShortcutAction.NextTrack -> executeWithQueue(session) { session.next() }
    EchoShortcutAction.PreviousTrack -> executeWithQueue(session) { session.previous() }
    is EchoShortcutAction.SeekRelative -> executeRelativeSeek(session, action.deltaMs)
    is EchoShortcutAction.SeekToPercent -> executePercentSeek(session, action.percent)
    is EchoShortcutAction.VolumeStep -> {
        val next = stepPlaybackVolume(session.volume.floatValue, action.deltaSteps)
        session.setVolume(next)
        true
    }
    EchoShortcutAction.ToggleMute -> {
        val next = toggledMuteVolume(
            currentVolume = session.volume.floatValue,
            lastAudibleVolume = session.lastAudibleVolume.floatValue,
        )
        session.setVolume(next)
        true
    }
    EchoShortcutAction.ToggleShuffle -> executeWithQueue(session) {
        session.setShuffle(!session.shuffleEnabled)
    }
    EchoShortcutAction.CycleRepeat -> executeWithQueue(session) {
        session.repeatMode = session.repeatMode.next()
    }
    EchoShortcutAction.ToggleLike -> executeToggleLike(session)
    EchoShortcutAction.ToggleQueuePanel ->
        togglePlayerPanel(session, betterSheet, presentation, DesktopPlayerTab.Queue)
    EchoShortcutAction.ToggleLyricsPanel ->
        togglePlayerPanel(session, betterSheet, presentation, DesktopPlayerTab.Lyrics)
    EchoShortcutAction.ToggleInfoPanel ->
        togglePlayerPanel(session, betterSheet, presentation, DesktopPlayerTab.Info)
    EchoShortcutAction.TogglePlayerExpanded -> executeWithQueue(session) {
        if (betterSheet.isExpandedState.value) betterSheet.collapse() else betterSheet.expand()
    }
    EchoShortcutAction.ToggleFullscreen -> {
        val control = fullscreenControl ?: return false
        control.toggle()
        true
    }
    EchoShortcutAction.OpenGlobalSearch -> {
        openGlobalSearch(betterSheet, backStack, searchExpandSignal)
        true
    }
    EchoShortcutAction.OpenLocalOrGlobalSearch -> {
        if (!betterSheet.isExpandedState.value && controller.triggerActivePaneSearch()) {
            true
        } else {
            openGlobalSearch(betterSheet, backStack, searchExpandSignal)
            true
        }
    }
    EchoShortcutAction.OpenSettings -> {
        if (betterSheet.isExpandedState.value) betterSheet.collapse()
        if (backStack.lastOrNull() != Settings) {
            backStack.navigateFrom(
                sourceKey = backStack.firstOrNull(),
                target = Settings,
                isSameDestination = ::isSameAppDestination,
            )
        }
        true
    }
    is EchoShortcutAction.OpenMainTab -> {
        if (betterSheet.isExpandedState.value) betterSheet.collapse()
        backStack.popToMain(action.route)
        true
    }
    EchoShortcutAction.NavigateBack -> executeFallbackBack(betterSheet, presentation, backStack)
    EchoShortcutAction.NavigateForward -> executeNavigateForward(
        controller = controller,
        betterSheet = betterSheet,
        windowOverlayHost = windowOverlayHost,
        backStack = backStack,
        forwardHistory = forwardHistory,
    )
    EchoShortcutAction.RefreshActivePage -> controller.triggerActivePageRefresh()
}

private inline fun executeWithQueue(session: PlayerSession, block: () -> Unit): Boolean {
    if (!session.hasQueue) return false
    block()
    return true
}

private fun executeRelativeSeek(session: PlayerSession, deltaMs: Long): Boolean {
    if (!session.hasQueue) return false
    val timeline = session.activeTimeline?.second ?: return false
    val duration = timeline.durationMs
    if (duration <= 0f) return false
    val target = (timeline.positionMs + deltaMs.toFloat()).coerceIn(0f, duration)
    session.seekTo(target)
    return true
}

private fun executePercentSeek(session: PlayerSession, percent: Int): Boolean {
    if (!session.hasQueue) return false
    val timeline = session.activeTimeline?.second ?: return false
    val duration = timeline.durationMs
    if (duration <= 0f) return false
    val fraction = (percent.coerceIn(0, 100) / 100f)
    session.seekTo((duration * fraction).coerceIn(0f, duration))
    return true
}

private fun executeToggleLike(session: PlayerSession): Boolean {
    if (!session.hasQueue || session.currentMedia == null) return false
    val entryId = session.currentEntryId
    if (!session.canFavourite(entryId)) return false
    session.setFavourite(entryId, !session.isFavourite(entryId))
    return true
}

private fun togglePlayerPanel(
    session: PlayerSession,
    betterSheet: BetterSheet,
    presentation: PlayerPresentationState,
    tab: DesktopPlayerTab,
): Boolean {
    if (!session.hasQueue) return false
    val expanded = betterSheet.isExpandedState.value
    if (presentation.isDesktopLayout) {
        toggleDesktopPlayerTab(betterSheet, presentation, tab, expanded)
    } else {
        toggleCompactPlayerPanel(betterSheet, presentation, tab, expanded)
    }
    return true
}

private fun toggleDesktopPlayerTab(
    betterSheet: BetterSheet,
    presentation: PlayerPresentationState,
    tab: DesktopPlayerTab,
    expanded: Boolean,
) {
    if (expanded && presentation.mode != PlayerPresentationMode.Kinetic && presentation.desktopTab == tab) {
        betterSheet.collapse()
        return
    }
    presentation.closeKinetic()
    presentation.desktopTab = tab
    if (!expanded) betterSheet.expand()
}

private fun toggleCompactPlayerPanel(
    betterSheet: BetterSheet,
    presentation: PlayerPresentationState,
    tab: DesktopPlayerTab,
    expanded: Boolean,
) {
    when (tab) {
        DesktopPlayerTab.Queue -> {
            if (expanded) {
                presentation.toggleQueue()
            } else {
                presentation.showQueue()
                betterSheet.expand()
            }
        }
        DesktopPlayerTab.Lyrics -> {
            if (expanded && presentation.mode == PlayerPresentationMode.Lyrics) {
                presentation.showCover()
            } else {
                presentation.showLyrics()
                if (!expanded) betterSheet.expand()
            }
        }
        DesktopPlayerTab.Info -> {
            if (!expanded) {
                presentation.showCover()
                betterSheet.expand()
            } else if (presentation.mode != PlayerPresentationMode.Cover) {
                presentation.showCover()
            } else {
                betterSheet.collapse()
            }
        }
    }
}

private fun openGlobalSearch(
    betterSheet: BetterSheet,
    backStack: NavBackStack<NavKey>,
    searchExpandSignal: MainSearchExpandSignal,
) {
    if (betterSheet.isExpandedState.value) betterSheet.collapse()
    backStack.popToMain(MainRoute.Search)
    searchExpandSignal.request()
}

private fun executeFallbackBack(
    betterSheet: BetterSheet,
    presentation: PlayerPresentationState,
    backStack: NavBackStack<NavKey>,
): Boolean {
    if (presentation.sleepTimerOpen) {
        presentation.sleepTimerOpen = false
        return true
    }
    if (betterSheet.isExpandedState.value) {
        if (presentation.handleBack()) return true
        betterSheet.collapse()
        return true
    }
    if (backStack.size > 1) {
        backStack.removeLastOrNull()
        return true
    }
    return false
}

private fun executeNavigateForward(
    controller: EchoShortcutController,
    betterSheet: BetterSheet,
    windowOverlayHost: ContentOverlayHost,
    backStack: NavBackStack<NavKey>,
    forwardHistory: NavForwardHistory,
): Boolean =
    controller.allowAppShortcuts &&
        !controller.hasActiveModal &&
        !betterSheet.isExpandedState.value &&
        !windowOverlayHost.hasEntries &&
        forwardHistory.navigateForward(backStack, ::isSameAppDestination)

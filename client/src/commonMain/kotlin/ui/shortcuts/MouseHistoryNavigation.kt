package dev.brahmkshatriya.echo.app.ui.shortcuts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigationevent.NavigationEventInput

private const val MAX_FORWARD_HISTORY = 32

internal enum class MouseHistoryAction {
    Back,
    Forward,
}

internal class MouseHistoryButtonTracker {
    private var wasBackPressed = false
    private var wasForwardPressed = false
    private var consumeNextBackRelease = false
    private var consumeNextForwardRelease = false

    fun onPointerEvent(
        type: PointerEventType,
        isBackPressed: Boolean,
        isForwardPressed: Boolean,
    ): MouseHistoryAction? {
        if (type == PointerEventType.Exit) {
            reset()
            return null
        }
        val action = if (type == PointerEventType.Press) {
            when {
                !wasBackPressed && isBackPressed -> {
                    consumeNextBackRelease = true
                    MouseHistoryAction.Back
                }
                !wasForwardPressed && isForwardPressed -> {
                    consumeNextForwardRelease = true
                    MouseHistoryAction.Forward
                }
                else -> null
            }
        } else {
            null
        }
        wasBackPressed = isBackPressed
        wasForwardPressed = isForwardPressed
        return action
    }

    fun consumeMatchingRelease(
        type: PointerEventType,
        isBackPressed: Boolean,
        isForwardPressed: Boolean,
    ): Boolean {
        if (type != PointerEventType.Release) return false
        var consumed = false
        if (consumeNextBackRelease && !isBackPressed) {
            consumeNextBackRelease = false
            consumed = true
        }
        if (consumeNextForwardRelease && !isForwardPressed) {
            consumeNextForwardRelease = false
            consumed = true
        }
        return consumed
    }

    private fun reset() {
        wasBackPressed = false
        wasForwardPressed = false
        consumeNextBackRelease = false
        consumeNextForwardRelease = false
    }
}

@Composable
internal fun Modifier.mouseHistoryNavigation(
    enabled: Boolean,
    onBack: (() -> Unit)?,
    onForward: (() -> Unit)?,
): Modifier {
    if (!enabled) return this
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnForward by rememberUpdatedState(onForward)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            val tracker = MouseHistoryButtonTracker()
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                handleMouseHistoryPointerEvent(
                    event = event,
                    tracker = tracker,
                    onBack = currentOnBack,
                    onForward = currentOnForward,
                )
            }
        }
    }
}

private fun handleMouseHistoryPointerEvent(
    event: PointerEvent,
    tracker: MouseHistoryButtonTracker,
    onBack: (() -> Unit)?,
    onForward: (() -> Unit)?,
) {
    val backPressed = event.buttons.isBackPressed
    val forwardPressed = event.buttons.isForwardPressed
    val action = tracker.onPointerEvent(event.type, backPressed, forwardPressed)
    if (action != null) {
        event.changes.forEach { it.consume() }
        when (action) {
            MouseHistoryAction.Back -> onBack?.invoke()
            MouseHistoryAction.Forward -> onForward?.invoke()
        }
        return
    }
    if (tracker.consumeMatchingRelease(event.type, backPressed, forwardPressed)) {
        event.changes.forEach { it.consume() }
    }
}

@Composable
internal fun Modifier.mouseModalBackNavigation(dismissEnabled: Boolean = true): Modifier {
    val controller = LocalEchoShortcutController.current
    DisposableEffect(controller) {
        controller?.onModalOpened()
        onDispose { controller?.onModalClosed() }
    }
    if (controller == null || !controller.handlePointerHistoryNavigation) return this
    val onBack: (() -> Unit)? = if (dismissEnabled) {
        { controller.dispatch(EchoShortcutAction.NavigateBack) }
    } else {
        null
    }
    return mouseHistoryNavigation(
        enabled = true,
        onBack = onBack,
        onForward = null,
    )
}

internal class ProgrammaticNavigationInput : NavigationEventInput() {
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

@Stable
internal class NavForwardHistory(
    initialEntries: List<NavKey>,
    private val maxSize: Int = MAX_FORWARD_HISTORY,
) {
    private var lastObservedStack: List<NavKey> = initialEntries
    private val forwardStack = ArrayDeque<NavKey>()

    fun sync(currentEntries: List<NavKey>) {
        if (currentEntries == lastObservedStack) return
        if (isStrictPrefix(prefix = currentEntries, full = lastObservedStack)) {
            for (index in lastObservedStack.lastIndex downTo currentEntries.size) {
                forwardStack.addLast(lastObservedStack[index])
            }
            while (forwardStack.size > maxSize) {
                forwardStack.removeFirst()
            }
        } else {
            forwardStack.clear()
        }
        lastObservedStack = currentEntries
    }

    fun navigateForward(
        backStack: NavBackStack<NavKey>,
        isSameDestination: (existing: NavKey, next: NavKey) -> Boolean,
    ): Boolean {
        sync(backStack.toList())
        while (forwardStack.isNotEmpty()) {
            val candidate = forwardStack.removeLast()
            if (backStack.any { it == candidate }) continue
            val top = backStack.lastOrNull()
            if (top != null && isSameDestination(top, candidate)) continue
            backStack.add(candidate)
            lastObservedStack = backStack.toList()
            return true
        }
        return false
    }

    fun clear(currentEntries: List<NavKey>) {
        forwardStack.clear()
        lastObservedStack = currentEntries
    }
}

internal fun isStrictPrefix(prefix: List<NavKey>, full: List<NavKey>): Boolean {
    if (prefix.isEmpty() || prefix.size >= full.size) return false
    for (index in prefix.indices) {
        if (prefix[index] != full[index]) return false
    }
    return true
}

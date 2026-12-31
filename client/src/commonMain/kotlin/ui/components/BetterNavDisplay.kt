package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneDecoratorStrategy
import androidx.navigation3.scene.SceneDecoratorStrategyScope
import androidx.navigation3.scene.SceneInfo
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

val LocalMainBackStack = compositionLocalOf<NavBackStack<NavKey>?> { null }
internal val LocalBackButtonBurstTracker = compositionLocalOf<BackButtonBurstTracker?> { null }

private val BackButtonSpamWindow = 650.milliseconds
private const val BACK_BUTTON_SPAM_TAP_THRESHOLD = 3

internal class BackButtonBurstTracker {
    private var lastTapMark: TimeMark? = null
    private var rapidTapCount: Int = 0

    fun shouldPopToRootOnTap(stackSize: Int): Boolean {
        val now = TimeSource.Monotonic.markNow()
        val prev = lastTapMark
        rapidTapCount = if (prev != null && prev.elapsedNow() <= BackButtonSpamWindow) {
            rapidTapCount + 1
        } else {
            1
        }
        lastTapMark = now
        if (rapidTapCount >= BACK_BUTTON_SPAM_TAP_THRESHOLD && stackSize > 2) {
            reset()
            return true
        }
        return false
    }

    fun reset() {
        lastTapMark = null
        rapidTapCount = 0
    }
}

/** The [NavKey] of the back-stack entry currently rendered in this composition subtree. */
val LocalCurrentNavKey = compositionLocalOf<NavKey?> { null }

/**
 * Navigates from [sourceKey] to [target] in this back stack.
 *
 * When [sourceKey] is present in the stack, replaces the entry immediately following it
 * (`sourceIndex + 1`) with [target] and removes any entries above that slot so clicking an item
 * from an earlier visible pane updates the next pane in the chain. When [sourceKey] is the top
 * entry or `null`, appends [target] unless it is already the top destination.
 */
fun NavBackStack<NavKey>.navigateFrom(
    sourceKey: NavKey?,
    target: NavKey,
    isSameDestination: (existing: NavKey, next: NavKey) -> Boolean = { a, b -> a == b },
) {
    val sourceIndex = if (sourceKey != null) indexOfLast { it == sourceKey } else lastIndex
    val nextIndex = if (sourceIndex >= 0) sourceIndex + 1 else size
    if (nextIndex < size) {
        while (lastIndex > nextIndex) {
            removeLastOrNull()
        }
        if (!isSameDestination(this[nextIndex], target)) {
            this[nextIndex] = target
        }
        return
    }
    val top = lastOrNull()
    if (top == null || !isSameDestination(top, target)) {
        add(target)
    }
}

/**
 * Pops [sourceKey] and any deeper entries opened from it, preserving at least the root entry.
 */
fun NavBackStack<NavKey>.popFrom(sourceKey: NavKey?) {
    if (size <= 1) return
    val idx = if (sourceKey != null) indexOfLast { it == sourceKey } else lastIndex
    if (idx <= 0) {
        removeLastOrNull()
        return
    }
    while (lastIndex >= idx && size > 1) {
        removeLastOrNull()
    }
}

/**
 * Pops all entries above the root entry, returning directly to the root tab the user started from.
 */
fun NavBackStack<NavKey>.popToRoot() {
    while (size > 1) {
        removeLastOrNull()
    }
}
const val TIME_MS = 300
const val SCALE = 0.98f
const val TWEEN_RATIO = 0.35f
val tweenIn =
    tween<Float>(TIME_MS) { if (it < TWEEN_RATIO) 0f else (it - TWEEN_RATIO) / (1f - TWEEN_RATIO) }

val tweenOut = tween<Float>(TIME_MS) { if (it < TWEEN_RATIO) it / TWEEN_RATIO else 1f }

val springCubicBezierEasing = CubicBezierEasing(0.6f, 0f, 0.6f, 1.8f)
val navigationEnterScaleSpec =
    tween<Float>(TIME_MS) { springCubicBezierEasing.transform(tweenIn.easing.transform(it)) }
val navigationExitScaleSpec =
    tween<Float>(TIME_MS) { springCubicBezierEasing.transform(tweenOut.easing.transform(it)) }
val transitionSpec = run {
    val enter = fadeIn(tweenIn) + scaleIn(navigationEnterScaleSpec, SCALE)
    val exit = fadeOut(tweenOut) + scaleOut(navigationExitScaleSpec, SCALE)
    enter togetherWith exit
}
val multiPaneSceneTransitionSpec = fadeIn(tween(180)) togetherWith fadeOut(tween(130))
private val multiPaneInPlaceTransitionSpec = EnterTransition.None togetherWith ExitTransition.None

internal val LocalExternalSceneEntryKeys = compositionLocalOf<Map<Any, Int>> { emptyMap() }
internal val LocalIsCurrentSceneMultiPane = compositionLocalOf { true }

private fun AnimatedContentTransitionScope<Scene<NavKey>>.navTransitionSpec(): ContentTransform {
    if (initialState is MultiPaneScene<*> || targetState is MultiPaneScene<*>) {
        return multiPaneInPlaceTransitionSpec
    }
    val sharesEntries = initialState.entries.any { initial ->
        targetState.entries.any { target -> target.contentKey == initial.contentKey }
    }
    return if (sharesEntries) multiPaneSceneTransitionSpec else transitionSpec
}

private class ExternalSceneTrackingDecoratorStrategy<T : Any>(
    private val activeKeys: MutableMap<Any, Int>,
) : SceneDecoratorStrategy<T> {
    override fun SceneDecoratorStrategyScope<T>.decorateScene(scene: Scene<T>): Scene<T> {
        if (scene is MultiPaneScene<*>) return scene
        return TrackedExternalScene(delegate = scene, activeKeys = activeKeys)
    }
}

private class TrackedExternalScene<T : Any>(
    private val delegate: Scene<T>,
    activeKeys: MutableMap<Any, Int>,
) : Scene<T> by delegate {
    override val key: Any = delegate::class to delegate.key
    override val metadata: Map<String, Any> get() = delegate.metadata
    override val content: @Composable () -> Unit = {
        val entryKeys = remember(delegate.entries) { delegate.entries.map { it.contentKey } }
        DisposableEffect(entryKeys) {
            entryKeys.forEach { key ->
                activeKeys[key] = (activeKeys[key] ?: 0) + 1
            }
            onDispose {
                entryKeys.forEach { key ->
                    val remaining = (activeKeys[key] ?: 0) - 1
                    if (remaining <= 0) activeKeys.remove(key) else activeKeys[key] = remaining
                }
            }
        }
        delegate.content()
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is TrackedExternalScene<*> && delegate == other.delegate)

    override fun hashCode(): Int = delegate.hashCode()
}

@Composable
fun BetterNavDisplay(
    backStack: NavBackStack<NavKey>,
    isBackEnabled: State<Boolean>,
    modifier: Modifier = Modifier,
    sceneStrategies: List<SceneStrategy<NavKey>> = emptyList(),
    backTransitionState: MutableState<NavigationEventTransitionState>? = null,
    entryProviderBuilder: EntryProviderScope<NavKey>.() -> Unit,
) {
    require(backStack.isNotEmpty()) { "NavDisplay entries cannot be empty" }
    val saveableDecorator = rememberSaveableStateHolderNavEntryDecorator<NavKey>()
    val viewModelDecorator = rememberViewModelStoreNavEntryDecorator<NavKey>()
    val decorators = remember(saveableDecorator, viewModelDecorator) {
        listOf(saveableDecorator, viewModelDecorator)
    }
    val entries =
        rememberDecoratedNavEntries(
            backStack = backStack,
            entryDecorators = decorators,
            entryProvider = entryProvider(builder = entryProviderBuilder),
        )
    val activeExternalSceneKeys = remember { mutableStateMapOf<Any, Int>() }
    val sceneDecoratorStrategies = remember(activeExternalSceneKeys) {
        listOf(ExternalSceneTrackingDecoratorStrategy<NavKey>(activeExternalSceneKeys))
    }
    val sceneState =
        rememberSceneState(
            entries = entries,
            sceneStrategies = sceneStrategies,
            sceneDecoratorStrategies = sceneDecoratorStrategies,
        ) {
            if (backStack.size > 1) backStack.removeLastOrNull()
        }
    val scene = sceneState.currentScene
    val currentSceneInfo = remember(scene) { SceneInfo(scene) }
    val previousSceneInfos = remember(sceneState.previousScenes) {
        sceneState.previousScenes.map { SceneInfo(it) }
    }
    val navigationEventState =
        rememberNavigationEventState(
            currentSceneInfo,
            previousSceneInfos,
        )

    if (backTransitionState != null) {
        LaunchedEffect(navigationEventState, backTransitionState) {
            snapshotFlow { navigationEventState.transitionState }.collect {
                backTransitionState.value = it
            }
        }
    }

    if (LocalNavigationEventDispatcherOwner.current != null)
        BackEnabledGate(isBackEnabled) { enabled ->
            NavigationBackHandler(
                state = navigationEventState,
                isBackEnabled = enabled && scene.previousEntries.isNotEmpty(),
                onBackCompleted = {
                    var remaining = (entries.size - scene.previousEntries.size).coerceAtLeast(0)
                    while (remaining > 0 && backStack.size > 1) {
                        backStack.removeLastOrNull()
                        remaining -= 1
                    }
                },
            )
        }
    val backButtonBurstTracker = remember(backStack) { BackButtonBurstTracker() }
    CompositionLocalProvider(
        LocalMainBackStack provides backStack,
        LocalBackButtonBurstTracker provides backButtonBurstTracker,
        LocalExternalSceneEntryKeys provides activeExternalSceneKeys,
        LocalIsCurrentSceneMultiPane provides (scene is MultiPaneScene<*>),
    ) {
        NavDisplay(
            sceneState,
            navigationEventState,
            modifier,
            transitionSpec = { navTransitionSpec() },
            popTransitionSpec = { navTransitionSpec() },
            predictivePopTransitionSpec = {
                if (initialState is MultiPaneScene<*> || targetState is MultiPaneScene<*>) {
                    multiPaneInPlaceTransitionSpec
                } else {
                    transitionSpec
                }
            },
        )
    }
}

@Composable
private fun BackEnabledGate(isBackEnabled: State<Boolean>, content: @Composable (Boolean) -> Unit) {
    content(isBackEnabled.value)
}

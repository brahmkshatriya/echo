package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.echoLazyItemAnimation
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.Tab
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal val FeedMotionItemSlideDistance: Dp = 12.dp
internal val FeedMotionSwitchSlideDistance: Dp = 16.dp
internal val FeedMotionSwitchExitSlideDistance: Dp = 12.dp
private const val FEED_ENTRANCE_STAGGER_STEP_MS = 18L
private const val FEED_ENTRANCE_MAX_STAGGER_ITEMS = 6
private const val FEED_ENTRANCE_WINDOW_MS = 180L

/**
 * Shared `AnimatedContent` transition spec for switching extensions (feeds + tabs)
 * and swapping feed tab groups, built directly on `MaterialTheme.motionScheme`.
 */
@Composable
internal fun <S> rememberFeedSwitchTransitionSpec():
    AnimatedContentTransitionScope<S>.() -> ContentTransform {
    val motion = motionScheme
    val density = LocalDensity.current
    val enterSlidePx = with(density) { FeedMotionSwitchSlideDistance.roundToPx() }
    val exitSlidePx = with(density) { FeedMotionSwitchExitSlideDistance.roundToPx() }
    return remember(motion, enterSlidePx, exitSlidePx) {
        {
            val enter = fadeIn(motion.defaultEffectsSpec()) +
                slideInVertically(motion.defaultSpatialSpec()) { enterSlidePx }
            val exit = fadeOut(motion.fastEffectsSpec()) +
                slideOutVertically(motion.defaultSpatialSpec()) { -exitSlidePx }
            (enter togetherWith exit).using(SizeTransform(clip = false))
        }
    }
}

@Composable
internal fun feedTabsEnterTransition(): EnterTransition =
    fadeIn(motionScheme.defaultEffectsSpec())

@Composable
internal fun feedTabsExitTransition(): ExitTransition =
    fadeOut(motionScheme.fastEffectsSpec())

/**
 * Shared item animation modifier for horizontal carousels and chip rows inside feeds.
 */
@Composable
internal fun Modifier.feedLazyItemAnimation(scope: LazyItemScope): Modifier =
    echoLazyItemAnimation(scope)

/**
 * Tracks newly loaded feed card keys so genuine loads (initial load, pagination, tab switches,
 * filter restores) animate in smoothly while regular scrolling or viewport-width reflows never
 * replay entrance animations.
 */
internal class FeedItemEntranceTracker {
    private var initialized = false
    private var lastScopeKey: Any? = null
    private var lastLayoutConfig: Any? = null
    private var lastItemsRef: List<FeedItem>? = null
    private var knownKeys = HashSet<Any>()
    private val pendingOrderByKey = HashMap<Any, Int>()
    private var waveStartMark: TimeSource.Monotonic.ValueTimeMark? = null

    fun syncWave(
        scopeKey: Any,
        layoutConfig: Any,
        itemsRef: List<FeedItem>,
        currentKeys: List<Any>,
    ) {
        val scopeChanged = initialized && lastScopeKey != scopeKey
        val onlyLayoutChanged = initialized &&
            !scopeChanged &&
            lastLayoutConfig != layoutConfig &&
            lastItemsRef === itemsRef

        lastScopeKey = scopeKey
        lastLayoutConfig = layoutConfig
        lastItemsRef = itemsRef

        if (!initialized) {
            initialized = true
            knownKeys = HashSet(currentKeys)
            pendingOrderByKey.clear()
            waveStartMark = null
            return
        }
        if (onlyLayoutChanged) {
            knownKeys = HashSet(currentKeys)
            pendingOrderByKey.clear()
            return
        }
        if (scopeChanged) {
            knownKeys.clear()
        }
        val newlyAdded = ArrayList<Any>()
        for (key in currentKeys) {
            if (key !in knownKeys) {
                newlyAdded.add(key)
            }
        }
        knownKeys = HashSet(currentKeys)
        if (newlyAdded.isNotEmpty()) {
            val freshWindow = waveStartMark?.let {
                it.elapsedNow() <= FEED_ENTRANCE_WINDOW_MS.milliseconds
            } == true
            if (!freshWindow) {
                pendingOrderByKey.clear()
            }
            var order = if (freshWindow) pendingOrderByKey.size else 0
            for (key in newlyAdded) {
                if (key !in pendingOrderByKey) {
                    pendingOrderByKey[key] = order++
                }
            }
            waveStartMark = TimeSource.Monotonic.markNow()
        }
    }

    fun consumeEntranceOrder(key: Any): Int? {
        val order = pendingOrderByKey.remove(key) ?: return null
        val mark = waveStartMark ?: return null
        return if (mark.elapsedNow() <= FEED_ENTRANCE_WINDOW_MS.milliseconds) order else null
    }
}

/**
 * Applies fade + subtle upward glide using `MaterialTheme.motionScheme` for items that just
 * loaded into the feed. Returns `this` with zero layer/coroutine overhead for items revealed by
 * scrolling or already mounted.
 */
@Composable
internal fun Modifier.feedItemEntrance(
    key: Any,
    tracker: FeedItemEntranceTracker,
): Modifier {
    val entranceOrder = remember(key) { tracker.consumeEntranceOrder(key) } ?: return this
    val alpha = remember(key) { Animatable(0f) }
    val slideProgress = remember(key) { Animatable(1f) }
    val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
    val spatialSpec = motionScheme.defaultSpatialSpec<Float>()
    val slideDistancePx = with(LocalDensity.current) { FeedMotionItemSlideDistance.toPx() }

    LaunchedEffect(key) {
        val staggerMs = entranceOrder.coerceAtMost(FEED_ENTRANCE_MAX_STAGGER_ITEMS) *
            FEED_ENTRANCE_STAGGER_STEP_MS
        if (staggerMs > 0L) delay(staggerMs.milliseconds)
        coroutineScope {
            launch { alpha.animateTo(1f, effectsSpec) }
            launch { slideProgress.animateTo(0f, spatialSpec) }
        }
    }

    return this.graphicsLayer {
        val currentAlpha = alpha.value
        val currentSlide = slideProgress.value
        if (currentAlpha < 0.999f || currentSlide > 0.001f) {
            this.alpha = currentAlpha.coerceIn(0f, 1f)
            this.translationY = currentSlide * slideDistancePx
        }
    }
}

/**
 * Keeps a sticky tabs slot mounted only while visible or playing its exit transition, avoiding
 * an idle 0px leading sticky header that would break pull-to-refresh and top-bar expansion.
 */
internal class FeedTabsTransitionState {
    var hasSeenFirstEmission: Boolean = false
    var startedEmpty: Boolean = false
    var activeTransition by mutableStateOf<MutableTransitionState<Boolean>?>(null)

    val keepMountedForExit: Boolean
        get() {
            val state = activeTransition ?: return false
            return state.currentState || state.targetState
        }

    fun recordEmission(hasTabs: Boolean) {
        if (!hasSeenFirstEmission) {
            hasSeenFirstEmission = true
            startedEmpty = !hasTabs
        }
    }

    fun markExited() {
        startedEmpty = true
        activeTransition = null
    }
}

private class RetainedTabsRef(
    var tabs: List<Tab>,
    var selectedTabId: String?,
)

private class RetainedSelectedIdRef(var value: String?)

@Composable
internal fun AnimatedFeedTabsBar(
    tabsState: FeedTabsTransitionState,
    tabs: List<Tab>,
    selectedTabId: String?,
    topPadding: Dp,
    onSelectTab: (Tab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visible = tabs.size > 1
    val visibleState = remember(tabsState) {
        MutableTransitionState(!tabsState.startedEmpty).apply {
            targetState = visible
        }
    }
    val retainedRef = remember(tabsState) { RetainedTabsRef(tabs, selectedTabId) }
    val displayTabs = if (visible) tabs else retainedRef.tabs
    val displaySelectedTabId = if (visible) selectedTabId else retainedRef.selectedTabId

    SideEffect {
        visibleState.targetState = visible
        if (visible) {
            retainedRef.tabs = tabs
            retainedRef.selectedTabId = selectedTabId
        }
        if (tabsState.activeTransition !== visibleState) {
            tabsState.activeTransition = visibleState
        }
    }

    LaunchedEffect(visibleState.isIdle, visibleState.currentState) {
        if (visibleState.isIdle && !visibleState.currentState) {
            tabsState.markExited()
        }
    }

    val motion = motionScheme
    AnimatedVisibility(
        visibleState = visibleState,
        enter = feedTabsEnterTransition(),
        exit = feedTabsExitTransition(),
        modifier = modifier,
    ) {
        if (displayTabs.size <= 1) return@AnimatedVisibility
        val displayTabsKey = remember(displayTabs) { displayTabs.map { it.id to it.title } }
        AnimatedContent(
            targetState = displayTabs,
            contentKey = { list -> list.map { it.id to it.title } },
            transitionSpec = {
                val enter = fadeIn(motion.defaultEffectsSpec())
                val exit = fadeOut(motion.fastEffectsSpec())
                (enter togetherWith exit).using(SizeTransform(clip = false))
            },
            label = "FeedTabsContent",
        ) { animatedTabs ->
            val animatedTabsKey = remember(animatedTabs) { animatedTabs.map { it.id to it.title } }
            val isCurrent = animatedTabsKey == displayTabsKey
            val slotSelectedRef = remember(animatedTabsKey) { RetainedSelectedIdRef(displaySelectedTabId) }
            val effectiveSelectedId = if (isCurrent) displaySelectedTabId else slotSelectedRef.value
            SideEffect {
                if (isCurrent) {
                    slotSelectedRef.value = displaySelectedTabId
                }
            }
            FeedTabsRow(
                tabs = animatedTabs,
                selectedTabId = effectiveSelectedId,
                topPadding = topPadding,
                onSelectTab = onSelectTab,
            )
        }
    }
}

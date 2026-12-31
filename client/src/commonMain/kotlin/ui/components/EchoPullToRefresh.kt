package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/**
 * Display phase of [EchoPullToRefreshBox].
 */
enum class EchoPullToRefreshPhase {
    /** Hidden and not actively refreshing. */
    Idle,

    /** Actively refreshing as an inline item at the top of the `LazyColumn`. */
    Inline,

    /** Still refreshing after the inline hold duration; elevated and hovering over the list. */
    Hovering,
}

/**
 * Default configuration values for [EchoPullToRefreshBox].
 */
object EchoPullToRefreshDefaults {
    const val INLINE_DURATION_MILLIS: Long = 3_000L
    const val INLINE_ITEM_KEY: String = "echo-pull-to-refresh-inline"
    const val INLINE_ITEM_CONTENT_TYPE: String = "echo-pull-to-refresh-inline"

    val Threshold: Dp = 72.dp
    val InlineHeight: Dp = 72.dp
    val MaxPullDistance: Dp = 120.dp
    val HoverTopPadding: Dp = 12.dp
    val IndicatorSize: Dp = 56.dp
}

private const val DRAG_MULTIPLIER = 0.75f
private const val INLINE_RETRIGGER_THRESHOLD_FACTOR = 0.75f
private const val INDICATOR_FULL_ALPHA_SCALE = 0.35f
private const val REFRESH_START_GRACE_MILLIS = 150L
private const val AT_TOP_TOLERANCE_PX = 4

/**
 * State holder for [EchoPullToRefreshBox].
 *
 * Create and remember one per pull-to-refresh container via [rememberEchoPullToRefreshState].
 */
@Stable
class EchoPullToRefreshState internal constructor() {
    /** Current display phase of the refresh indicator. */
    var phase: EchoPullToRefreshPhase by mutableStateOf(EchoPullToRefreshPhase.Idle)
        internal set

    /** Whether the user is currently pulling the refresh indicator down. */
    var isDragging: Boolean by mutableStateOf(false)
        internal set

    /**
     * Normalized pull distance toward the refresh threshold (`0f` = unpulled, `1f` = threshold
     * reached, `> 1f` = overshoot past threshold).
     */
    var pullFraction: Float by mutableFloatStateOf(0f)
        internal set

    internal var rawDragPx: Float by mutableFloatStateOf(0f)
    internal var dragBaseHeightPx: Float by mutableFloatStateOf(0f)
    internal var activeDragHeightPx: Float by mutableFloatStateOf(0f)
    internal var dragStartedPhase: EchoPullToRefreshPhase by mutableStateOf(EchoPullToRefreshPhase.Idle)
    internal var refreshGeneration: Int by mutableIntStateOf(0)
    internal var restartSignal: Int by mutableIntStateOf(0)
    internal var targetInlineHeightPx: Float by mutableFloatStateOf(1f)
    internal var inlineItemKey: Any = EchoPullToRefreshDefaults.INLINE_ITEM_KEY
    internal var inlineStartedMark: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow()

    // Fallback layout coordinates used when no LazyListState is supplied.
    internal var boxCoordinates: LayoutCoordinates? = null
    internal var fallbackSlotPlaced: Boolean by mutableStateOf(false)
    internal var fallbackSlotTopPx: Float by mutableFloatStateOf(0f)

    internal val settledHeightPx = Animatable(0f)

    internal val currentInlineHeightPx: Float
        get() = if (isDragging) activeDragHeightPx else settledHeightPx.value

    /**
     * Whether the inline spacer item should be mounted at index `0` of the host `LazyColumn`.
     * Keeping it unmounted while idle prevents a 0px leading item from advancing
     * `firstVisibleItemIndex` to `1` and making `canScrollBackward` permanently `true` at the top.
     */
    val isInlineSlotActive: Boolean by derivedStateOf {
        isDragging || phase == EchoPullToRefreshPhase.Inline || settledHeightPx.value > 0.5f
    }

    /**
     * Restarts the indicator in its [EchoPullToRefreshPhase.Inline] phase and resets the
     * inline-to-hovering timer, useful when an external control (such as a toolbar refresh button)
     * triggers or restarts a refresh.
     */
    fun restart() {
        restartSignal++
    }
}

/**
 * Creates and remembers an [EchoPullToRefreshState].
 */
@Composable
fun rememberEchoPullToRefreshState(): EchoPullToRefreshState = remember { EchoPullToRefreshState() }

/**
 * Receiver scope passed to [EchoPullToRefreshBox]'s content, exposing [pullToRefreshIndicatorItem]
 * so a `LazyColumn` can host the inline pull-to-refresh slot as its first item.
 */
@Stable
interface EchoPullToRefreshScope {
    val state: EchoPullToRefreshState

    /**
     * Emits the inline pull-to-refresh slot at the top of a `LazyColumn`.
     *
     * Expanding this item shifts subsequent lazy list items downward while dragging and during
     * [EchoPullToRefreshPhase.Inline], then collapses smoothly once the indicator converts to
     * [EchoPullToRefreshPhase.Hovering] or finishes refreshing.
     */
    fun LazyListScope.pullToRefreshIndicatorItem(
        key: Any = EchoPullToRefreshDefaults.INLINE_ITEM_KEY,
        contentType: Any = EchoPullToRefreshDefaults.INLINE_ITEM_CONTENT_TYPE,
    )
}

/**
 * Reusable Material 3 Expressive pull-to-refresh container for a `LazyColumn`.
 *
 * Behavior:
 * - Pulling down scales a single Material 3 `ContainedLoadingIndicator` up from `0f -> 1f` while
 *   expanding the inline [EchoPullToRefreshScope.pullToRefreshIndicatorItem] so lazy list items
 *   move down smoothly with the gesture.
 * - While refreshing, the indicator tracks the inline lazy list slot for [inlineDurationMillis]
 *   (default 3 seconds), then smoothly lifts elevation into a hovering loading indicator without
 *   unmounting or resetting its morph animation as the inline slot collapses behind it.
 * - Pulling down past [threshold] again while already refreshing (in either inline or hovering
 *   phase) restarts the refresh by invoking [onRefresh] and resetting the inline timer.
 *
 * @param isRefreshing Whether a refresh operation is currently running.
 * @param onRefresh Invoked when the user pulls past [threshold] and releases (including restarts
 *   while [isRefreshing] is already `true`).
 * @param modifier Modifier applied to the outer container.
 * @param state State holder created via [rememberEchoPullToRefreshState].
 * @param listState Optional [LazyListState] of the inner `LazyColumn`; providing it ensures the
 *   inline item stays anchored at index `0` when expanding from `0.dp` and keeps the indicator
 *   pixel-locked to item `0` during scrolling and inline-to-hovering handoff.
 * @param enabled Whether pull-to-refresh gestures are accepted.
 * @param canPull Optional predicate checked before starting a pull (for example,
 *   `{ scrollBehavior.state.collapsedFraction == 0f }` so a collapsed top app bar expands first).
 * @param inlineDurationMillis How long the indicator remains an inline lazy list item before
 *   converting into a hovering loading indicator.
 * @param threshold Pull distance required to trigger or restart a refresh.
 * @param inlineHeight Height of the inline lazy list slot during [EchoPullToRefreshPhase.Inline].
 * @param maxPullDistance Maximum downward pull displacement from idle.
 * @param containerColor Background circle color of the Material 3 `ContainedLoadingIndicator`.
 * @param indicatorColor Morphing shape color of the Material 3 `ContainedLoadingIndicator`.
 * @param hoverTopPadding Top offset of the hovering indicator inside this container.
 * @param hoverElevation Shadow elevation applied when converted to [EchoPullToRefreshPhase.Hovering].
 * @param refreshHapticFeedback Haptic feedback performed when a refresh starts (or restarts), or
 *   `null` to disable haptics.
 * @param content Content containing a `LazyColumn` that calls
 *   [EchoPullToRefreshScope.pullToRefreshIndicatorItem] as its first item.
 */
@Composable
fun EchoPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: EchoPullToRefreshState = rememberEchoPullToRefreshState(),
    listState: LazyListState? = null,
    enabled: Boolean = true,
    canPull: () -> Boolean = { true },
    inlineDurationMillis: Long = EchoPullToRefreshDefaults.INLINE_DURATION_MILLIS,
    threshold: Dp = EchoPullToRefreshDefaults.Threshold,
    inlineHeight: Dp = EchoPullToRefreshDefaults.InlineHeight,
    maxPullDistance: Dp = EchoPullToRefreshDefaults.MaxPullDistance,
    containerColor: Color = PullToRefreshDefaults.loadingIndicatorContainerColor,
    indicatorColor: Color = PullToRefreshDefaults.loadingIndicatorColor,
    hoverTopPadding: Dp = EchoPullToRefreshDefaults.HoverTopPadding,
    hoverElevation: Dp = PullToRefreshDefaults.LoadingIndicatorElevation,
    refreshHapticFeedback: HapticFeedbackType? = HapticFeedbackType.LongPress,
    content: @Composable EchoPullToRefreshScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    val spatialSpec = motionScheme.defaultSpatialSpec<Float>()
    val effectsSpec = motionScheme.defaultEffectsSpec<Float>()

    val thresholdPx = with(density) { threshold.toPx() }.coerceAtLeast(1f)
    val inlineHeightPx = with(density) { inlineHeight.toPx() }.coerceAtLeast(1f)
    val maxPullPx = with(density) { maxPullDistance.toPx() }.coerceAtLeast(thresholdPx)
    val indicatorSizePx = with(density) { EchoPullToRefreshDefaults.IndicatorSize.toPx() }
    val hoverTopPaddingPx = with(density) { hoverTopPadding.toPx() }
    val hoverElevationPx = with(density) { hoverElevation.toPx() }
    SideEffect {
        if (state.targetInlineHeightPx != inlineHeightPx) {
            state.targetInlineHeightPx = inlineHeightPx
        }
    }

    val latestIsRefreshing by rememberUpdatedState(isRefreshing)
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestCanPull by rememberUpdatedState(canPull)
    val latestListState by rememberUpdatedState(listState)
    val latestThresholdPx by rememberUpdatedState(thresholdPx)
    val latestInlineHeightPx by rememberUpdatedState(inlineHeightPx)
    val latestMaxPullPx by rememberUpdatedState(maxPullPx)
    val latestSpatialSpec by rememberUpdatedState(spatialSpec)
    val latestEffectsSpec by rememberUpdatedState(effectsSpec)
    val latestHapticFeedback by rememberUpdatedState(hapticFeedback)
    val latestRefreshHaptic by rememberUpdatedState(refreshHapticFeedback)

    val jobs = remember { PullToRefreshAnimationJobs() }
    val hoverRevealAnim = remember { Animatable(0f) }
    val hoverElevationAnim = remember { Animatable(0f) }
    val allowTouchPull = remember(state) { booleanArrayOf(false) }

    fun animateInlineHeightTo(targetPx: Float) {
        jobs.heightJob?.cancel()
        jobs.heightJob = scope.launch {
            state.settledHeightPx.animateTo(targetPx, latestSpatialSpec)
        }
    }

    // Respond to external/programmatic isRefreshing transitions.
    LaunchedEffect(isRefreshing) {
        handleExternalRefreshingChange(
            isRefreshing = isRefreshing,
            state = state,
            listState = latestListState,
            inlineHeightPx = latestInlineHeightPx,
            hoverRevealAnim = hoverRevealAnim,
            hoverElevationAnim = hoverElevationAnim,
            jobs = jobs,
            scope = scope,
            spatialSpec = latestSpatialSpec,
            effectsSpec = latestEffectsSpec,
            animateInlineHeightTo = ::animateInlineHeightTo,
        )
    }

    // Handle explicit state.restart() (e.g., toolbar refresh icon tapped while already loading).
    LaunchedEffect(state.restartSignal) {
        if (state.restartSignal == 0) return@LaunchedEffect
        handlePullToRefreshRestart(
            state = state,
            listState = latestListState,
            inlineHeightPx = latestInlineHeightPx,
            hoverRevealAnim = hoverRevealAnim,
            hoverElevationAnim = hoverElevationAnim,
            jobs = jobs,
            scope = scope,
            effectsSpec = latestEffectsSpec,
            hapticFeedback = latestHapticFeedback,
            refreshHaptic = latestRefreshHaptic,
            animateInlineHeightTo = ::animateInlineHeightTo,
        )
    }

    // Safety net: if a pull triggered Inline but the caller never flipped isRefreshing to true,
    // gracefully settle back to Idle after a short grace period.
    LaunchedEffect(isRefreshing, state.phase, state.refreshGeneration, state.isDragging) {
        if (isRefreshing || state.phase != EchoPullToRefreshPhase.Inline || state.isDragging) {
            return@LaunchedEffect
        }
        delay(REFRESH_START_GRACE_MILLIS.milliseconds)
        if (!latestIsRefreshing && state.phase == EchoPullToRefreshPhase.Inline && !state.isDragging) {
            state.phase = EchoPullToRefreshPhase.Idle
            hoverRevealAnim.snapTo(0f)
            hoverElevationAnim.snapTo(0f)
            animateInlineHeightTo(0f)
        }
    }

    // Inline -> Hovering conversion timer (paused while dragging, reset on every restart).
    LaunchedEffect(isRefreshing, state.phase, state.refreshGeneration, state.isDragging, inlineDurationMillis) {
        if (!isRefreshing || state.phase != EchoPullToRefreshPhase.Inline || state.isDragging) {
            return@LaunchedEffect
        }
        val elapsed = state.inlineStartedMark.elapsedNow().inWholeMilliseconds
        val remaining = (inlineDurationMillis - elapsed).coerceAtLeast(0L)
        if (remaining > 0L) delay(remaining.milliseconds)
        if (!latestIsRefreshing || state.phase != EchoPullToRefreshPhase.Inline || state.isDragging) {
            return@LaunchedEffect
        }
        transitionInlineToHovering(
            state = state,
            listState = latestListState,
            hoverRevealAnim = hoverRevealAnim,
            hoverElevationAnim = hoverElevationAnim,
            jobs = jobs,
            scope = scope,
            spatialSpec = latestSpatialSpec,
            effectsSpec = latestEffectsSpec,
            animateInlineHeightTo = ::animateInlineHeightTo,
        )
    }

    // If gestures become disabled mid-pull (e.g., drag-to-reorder starts), settle cleanly.
    LaunchedEffect(enabled) {
        if (enabled || !state.isDragging) return@LaunchedEffect
        val currentHeight = state.activeDragHeightPx
        state.settledHeightPx.snapTo(currentHeight)
        state.isDragging = false
        state.rawDragPx = 0f
        state.pullFraction = 0f
        val target = if (latestIsRefreshing && state.phase == EchoPullToRefreshPhase.Inline) {
            latestInlineHeightPx
        } else {
            0f
        }
        animateInlineHeightTo(target)
    }

    val nestedScrollConnection = remember(state) {
        EchoPullToRefreshNestedScrollConnection(
            state = state,
            jobs = jobs,
            scope = scope,
            hoverRevealAnim = hoverRevealAnim,
            hoverElevationAnim = hoverElevationAnim,
            allowTouchPull = allowTouchPull,
            isEnabled = { latestEnabled },
            isRefreshing = { latestIsRefreshing },
            canPull = { latestCanPull() },
            listState = { latestListState },
            thresholdPx = { latestThresholdPx },
            inlineHeightPx = { latestInlineHeightPx },
            maxPullPx = { latestMaxPullPx },
            spatialSpec = { latestSpatialSpec },
            hapticFeedback = { latestHapticFeedback },
            refreshHaptic = { latestRefreshHaptic },
            onRefresh = { latestOnRefresh() },
            animateInlineHeightTo = ::animateInlineHeightTo,
        )
    }

    val pullScope = remember(state) {
        object : EchoPullToRefreshScope {
            override val state: EchoPullToRefreshState = state

            override fun LazyListScope.pullToRefreshIndicatorItem(
                key: Any,
                contentType: Any,
            ) {
                state.inlineItemKey = key
                if (state.isInlineSlotActive) {
                    item(key = key, contentType = contentType) {
                        EchoPullToRefreshInlineSpacer(state = state)
                    }
                }
            }
        }
    }

    // Keep indeterminate morphing active across Inline, Hovering, re-pulls while loading,
    // and while the floating indicator scales out on completion.
    val showIndeterminate by remember(state, hoverRevealAnim) {
        derivedStateOf {
            state.phase == EchoPullToRefreshPhase.Inline ||
                state.phase == EchoPullToRefreshPhase.Hovering ||
                (state.phase == EchoPullToRefreshPhase.Idle && hoverRevealAnim.value > 0.001f)
        }
    }
    val indicatorMounted by remember(state, hoverRevealAnim) {
        derivedStateOf {
            state.phase == EchoPullToRefreshPhase.Hovering ||
                (state.phase == EchoPullToRefreshPhase.Idle && hoverRevealAnim.value > 0.001f) ||
                state.currentInlineHeightPx > 0.5f
        }
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .trackPullToRefreshInputType(allowTouchPull)
            .onGloballyPositioned { state.boxCoordinates = it }
            .nestedScroll(nestedScrollConnection),
    ) {
        pullScope.content()

        if (indicatorMounted) {
            EchoPullToRefreshFloatingIndicator(
                state = state,
                listStateProvider = { latestListState },
                inlineHeightPx = inlineHeightPx,
                indicatorSizePx = indicatorSizePx,
                hoverTopPaddingPx = hoverTopPaddingPx,
                hoverElevationPx = hoverElevationPx,
                hoverRevealAnim = hoverRevealAnim,
                hoverElevationAnim = hoverElevationAnim,
                showIndeterminate = showIndeterminate,
                containerColor = containerColor,
                indicatorColor = indicatorColor,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

private class PullToRefreshAnimationJobs {
    var heightJob: Job? = null
    var hoverJob: Job? = null
}

internal fun anchorListTopIfNeeded(state: EchoPullToRefreshState, list: LazyListState?) {
    if (list == null) return
    val topIndex = if (state.isInlineSlotActive) 1 else 0
    if (list.firstVisibleItemIndex <= topIndex && list.firstVisibleItemScrollOffset <= AT_TOP_TOLERANCE_PX) {
        list.requestScrollToItem(0, 0)
    }
}

internal fun updateDragMeasurements(
    state: EchoPullToRefreshState,
    thresholdPx: Float,
    inlineHeightPx: Float,
    maxPullPx: Float,
) {
    val raw = state.rawDragPx.coerceAtLeast(0f)
    if (state.dragStartedPhase == EchoPullToRefreshPhase.Inline) {
        val retriggerThresholdPx = thresholdPx * INLINE_RETRIGGER_THRESHOLD_FACTOR
        val extraMaxPx = (maxPullPx - inlineHeightPx).coerceAtLeast(thresholdPx)
        val extraPull = dampedPullDistance(raw, retriggerThresholdPx, extraMaxPx)
        state.activeDragHeightPx = state.dragBaseHeightPx + extraPull
        state.pullFraction = (raw * DRAG_MULTIPLIER) / retriggerThresholdPx
    } else {
        val damped = dampedPullDistance(raw, thresholdPx, maxPullPx)
        state.activeDragHeightPx = (state.dragBaseHeightPx + damped).coerceAtMost(maxPullPx)
        state.pullFraction = (raw * DRAG_MULTIPLIER) / thresholdPx
    }
}

private suspend fun handleExternalRefreshingChange(
    isRefreshing: Boolean,
    state: EchoPullToRefreshState,
    listState: LazyListState?,
    inlineHeightPx: Float,
    hoverRevealAnim: Animatable<Float, AnimationVector1D>,
    hoverElevationAnim: Animatable<Float, AnimationVector1D>,
    jobs: PullToRefreshAnimationJobs,
    scope: CoroutineScope,
    spatialSpec: FiniteAnimationSpec<Float>,
    effectsSpec: FiniteAnimationSpec<Float>,
    animateInlineHeightTo: (Float) -> Unit,
) {
    if (isRefreshing) {
        if (state.phase != EchoPullToRefreshPhase.Idle || state.isDragging) return
        val topIndex = if (state.isInlineSlotActive) 1 else 0
        val atTop = listState == null ||
            (listState.firstVisibleItemIndex <= topIndex && listState.firstVisibleItemScrollOffset == 0)
        jobs.hoverJob?.cancel()
        if (atTop) {
            hoverRevealAnim.snapTo(0f)
            hoverElevationAnim.snapTo(0f)
            anchorListTopIfNeeded(state, listState)
            state.phase = EchoPullToRefreshPhase.Inline
            state.inlineStartedMark = TimeSource.Monotonic.markNow()
            state.refreshGeneration++
            animateInlineHeightTo(inlineHeightPx)
        } else {
            hoverRevealAnim.snapTo(0f)
            hoverElevationAnim.snapTo(1f)
            state.phase = EchoPullToRefreshPhase.Hovering
            animateInlineHeightTo(0f)
            jobs.hoverJob = scope.launch { hoverRevealAnim.animateTo(1f, spatialSpec) }
        }
        return
    }

    val wasHovering = state.phase == EchoPullToRefreshPhase.Hovering
    state.phase = EchoPullToRefreshPhase.Idle
    jobs.hoverJob?.cancel()
    if (wasHovering) {
        jobs.hoverJob = scope.launch {
            coroutineScope {
                launch { hoverRevealAnim.animateTo(0f, spatialSpec) }
                launch { hoverElevationAnim.animateTo(0f, effectsSpec) }
            }
        }
    } else {
        hoverRevealAnim.snapTo(0f)
        hoverElevationAnim.snapTo(0f)
    }
    if (!state.isDragging) {
        animateInlineHeightTo(0f)
    }
}

private suspend fun handlePullToRefreshRestart(
    state: EchoPullToRefreshState,
    listState: LazyListState?,
    inlineHeightPx: Float,
    hoverRevealAnim: Animatable<Float, AnimationVector1D>,
    hoverElevationAnim: Animatable<Float, AnimationVector1D>,
    jobs: PullToRefreshAnimationJobs,
    scope: CoroutineScope,
    effectsSpec: FiniteAnimationSpec<Float>,
    hapticFeedback: HapticFeedback,
    refreshHaptic: HapticFeedbackType?,
    animateInlineHeightTo: (Float) -> Unit,
) {
    jobs.heightJob?.cancel()
    jobs.hoverJob?.cancel()
    if (state.isDragging) {
        state.settledHeightPx.snapTo(state.activeDragHeightPx)
        state.isDragging = false
        state.rawDragPx = 0f
        state.pullFraction = 0f
    }
    val wasHovering = state.phase == EchoPullToRefreshPhase.Hovering
    val wasInlineSlotActive = state.isInlineSlotActive
    state.phase = EchoPullToRefreshPhase.Inline
    state.inlineStartedMark = TimeSource.Monotonic.markNow()
    state.refreshGeneration++
    refreshHaptic?.let { hapticFeedback.performHapticFeedback(it) }
    if (listState != null) {
        val topIndex = if (wasInlineSlotActive) 1 else 0
        if (listState.firstVisibleItemIndex > topIndex || listState.firstVisibleItemScrollOffset > 0) {
            listState.animateScrollToItem(0)
        } else {
            listState.requestScrollToItem(0, 0)
        }
    }
    if (wasHovering) {
        // Keep reveal steady while elevation dissolves and the inline slot opens beneath it.
        jobs.hoverJob = scope.launch {
            coroutineScope {
                launch { hoverElevationAnim.animateTo(0f, effectsSpec) }
                launch { hoverRevealAnim.animateTo(0f, effectsSpec) }
            }
        }
    } else {
        hoverRevealAnim.snapTo(0f)
        hoverElevationAnim.snapTo(0f)
    }
    animateInlineHeightTo(inlineHeightPx)
}

private suspend fun transitionInlineToHovering(
    state: EchoPullToRefreshState,
    listState: LazyListState?,
    hoverRevealAnim: Animatable<Float, AnimationVector1D>,
    hoverElevationAnim: Animatable<Float, AnimationVector1D>,
    jobs: PullToRefreshAnimationJobs,
    scope: CoroutineScope,
    spatialSpec: FiniteAnimationSpec<Float>,
    effectsSpec: FiniteAnimationSpec<Float>,
    animateInlineHeightTo: (Float) -> Unit,
) {
    val inlineAtTop = listState == null ||
        (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset <= AT_TOP_TOLERANCE_PX)
    jobs.hoverJob?.cancel()
    if (inlineAtTop) {
        // Prepare hovering values BEFORE switching phase so the exact same
        // indicator stays continuously visible with zero blank frames.
        hoverRevealAnim.snapTo(1f)
        hoverElevationAnim.snapTo(0f)
        Snapshot.withMutableSnapshot { state.phase = EchoPullToRefreshPhase.Hovering }
        animateInlineHeightTo(0f)
        jobs.hoverJob = scope.launch { hoverElevationAnim.animateTo(1f, effectsSpec) }
    } else {
        hoverRevealAnim.snapTo(0f)
        hoverElevationAnim.snapTo(1f)
        Snapshot.withMutableSnapshot { state.phase = EchoPullToRefreshPhase.Hovering }
        animateInlineHeightTo(0f)
        jobs.hoverJob = scope.launch { hoverRevealAnim.animateTo(1f, spatialSpec) }
    }
}

private class EchoPullToRefreshNestedScrollConnection(
    private val state: EchoPullToRefreshState,
    private val jobs: PullToRefreshAnimationJobs,
    private val scope: CoroutineScope,
    private val hoverRevealAnim: Animatable<Float, AnimationVector1D>,
    private val hoverElevationAnim: Animatable<Float, AnimationVector1D>,
    private val allowTouchPull: BooleanArray,
    private val isEnabled: () -> Boolean,
    private val isRefreshing: () -> Boolean,
    private val canPull: () -> Boolean,
    private val listState: () -> LazyListState?,
    private val thresholdPx: () -> Float,
    private val inlineHeightPx: () -> Float,
    private val maxPullPx: () -> Float,
    private val spatialSpec: () -> FiniteAnimationSpec<Float>,
    private val hapticFeedback: () -> HapticFeedback,
    private val refreshHaptic: () -> HapticFeedbackType?,
    private val onRefresh: () -> Unit,
    private val animateInlineHeightTo: (Float) -> Unit,
) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!isEnabled() || source != NestedScrollSource.UserInput) return Offset.Zero
        if (!state.isDragging || state.rawDragPx <= 0f || available.y >= 0f) return Offset.Zero

        val nextRaw = (state.rawDragPx + available.y).coerceAtLeast(0f)
        val consumedY = nextRaw - state.rawDragPx
        state.rawDragPx = nextRaw
        updateDragMeasurements(state, thresholdPx(), inlineHeightPx(), maxPullPx())

        if (nextRaw == 0f) {
            val baseHeight = state.dragBaseHeightPx
            val settleTarget = if (isRefreshing() && state.phase == EchoPullToRefreshPhase.Inline) {
                inlineHeightPx()
            } else {
                0f
            }
            state.pullFraction = 0f
            jobs.heightJob?.cancel()
            if (state.settledHeightPx.value == baseHeight && baseHeight == settleTarget) {
                state.isDragging = false
            } else {
                jobs.heightJob = scope.launch {
                    state.settledHeightPx.snapTo(baseHeight)
                    state.isDragging = false
                    if (baseHeight != settleTarget) {
                        state.settledHeightPx.animateTo(settleTarget, spatialSpec())
                    }
                }
            }
            // Consume the zero-crossing upward delta so the LazyColumn doesn't scroll
            // past the retiring 1px inline spacer above a pinned stickyHeader.
            return Offset(0f, available.y)
        }
        return Offset(0f, consumedY)
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        if (!isEnabled() || source != NestedScrollSource.UserInput) return Offset.Zero
        if (!allowTouchPull[0] || available.y <= 0f) return Offset.Zero
        if (!state.isDragging && !canPull()) return Offset.Zero

        val inlinePx = inlineHeightPx()
        val threshPx = thresholdPx()
        if (!state.isDragging) {
            jobs.heightJob?.cancel()
            val list = listState()
            anchorListTopIfNeeded(state, list)
            Snapshot.withMutableSnapshot {
                state.dragStartedPhase = state.phase
                val currentSettled = state.settledHeightPx.value.coerceAtLeast(0f)
                if (state.phase == EchoPullToRefreshPhase.Inline) {
                    state.dragBaseHeightPx = inlinePx
                    val existingExtra = (currentSettled - inlinePx).coerceAtLeast(0f)
                    state.rawDragPx = existingExtra / DRAG_MULTIPLIER
                } else {
                    state.dragBaseHeightPx = 0f
                    state.rawDragPx = currentSettled.coerceAtMost(threshPx) / DRAG_MULTIPLIER
                }
                state.activeDragHeightPx = currentSettled
                state.isDragging = true
                state.rawDragPx += available.y
                updateDragMeasurements(state, threshPx, inlinePx, maxPullPx())
            }
            return Offset(0f, available.y)
        } else if (state.rawDragPx == 0f) {
            jobs.heightJob?.cancel()
        }

        state.rawDragPx += available.y
        updateDragMeasurements(state, threshPx, inlinePx, maxPullPx())
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!state.isDragging) return Velocity.Zero

        val currentHeight = state.activeDragHeightPx
        val triggered = state.pullFraction >= 1f
        val startedPhase = state.dragStartedPhase

        jobs.heightJob?.cancel()
        state.settledHeightPx.snapTo(currentHeight)
        state.isDragging = false
        state.rawDragPx = 0f
        state.pullFraction = 0f

        if (triggered) {
            jobs.hoverJob?.cancel()
            Snapshot.withMutableSnapshot {
                state.phase = EchoPullToRefreshPhase.Inline
                state.inlineStartedMark = TimeSource.Monotonic.markNow()
                state.refreshGeneration++
            }
            hoverRevealAnim.snapTo(0f)
            hoverElevationAnim.snapTo(0f)
            refreshHaptic()?.let { hapticFeedback().performHapticFeedback(it) }
            animateInlineHeightTo(inlineHeightPx())
            onRefresh()
        } else {
            val keepInline = isRefreshing() && startedPhase == EchoPullToRefreshPhase.Inline
            animateInlineHeightTo(if (keepInline) inlineHeightPx() else 0f)
        }

        return if (available.y > 0f) Velocity(0f, available.y) else Velocity.Zero
    }
}

@Composable
private fun EchoPullToRefreshFloatingIndicator(
    state: EchoPullToRefreshState,
    listStateProvider: () -> LazyListState?,
    inlineHeightPx: Float,
    indicatorSizePx: Float,
    hoverTopPaddingPx: Float,
    hoverElevationPx: Float,
    hoverRevealAnim: Animatable<Float, AnimationVector1D>,
    hoverElevationAnim: Animatable<Float, AnimationVector1D>,
    showIndeterminate: Boolean,
    containerColor: Color,
    indicatorColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .size(EchoPullToRefreshDefaults.IndicatorSize)
            .graphicsLayer {
                applyPullToRefreshIndicatorTransform(
                    state = state,
                    list = listStateProvider(),
                    inlineHeightPx = inlineHeightPx,
                    indicatorSizePx = indicatorSizePx,
                    hoverTopPaddingPx = hoverTopPaddingPx,
                    hoverElevationPx = hoverElevationPx,
                    hoverReveal = hoverRevealAnim.value,
                    hoverElevationFraction = hoverElevationAnim.value,
                )
            },
        shape = CircleShape,
        color = containerColor,
        shadowElevation = 0.dp,
    ) {
        EchoRefreshIndicatorGlyph(
            isIndeterminate = showIndeterminate,
            pullProgress = { state.pullFraction },
            containerColor = containerColor,
            indicatorColor = indicatorColor,
        )
    }
}

private fun GraphicsLayerScope.applyPullToRefreshIndicatorTransform(
    state: EchoPullToRefreshState,
    list: LazyListState?,
    inlineHeightPx: Float,
    indicatorSizePx: Float,
    hoverTopPaddingPx: Float,
    hoverElevationPx: Float,
    hoverReveal: Float,
    hoverElevationFraction: Float,
) {
    val beforePaddingPx = list?.layoutInfo?.beforeContentPadding?.toFloat() ?: 0f
    val effectiveHoverTopPx = hoverTopPaddingPx + beforePaddingPx
    val heightNow = state.currentInlineHeightPx
    val ratioNow = heightNow / inlineHeightPx
    val overshootNow = (ratioNow - 1f).coerceAtLeast(0f)

    // Compute inline slot top in box coordinates (0-lag from LazyListLayoutInfo).
    val item0 = list?.layoutInfo?.visibleItemsInfo?.firstOrNull { it.key == state.inlineItemKey }
    val slotOnScreen: Boolean
    val slotTopPx: Float
    if (list != null) {
        when {
            item0 != null -> {
                slotOnScreen = true
                slotTopPx = item0.offset.toFloat() + beforePaddingPx
            }
            list.firstVisibleItemIndex == 0 -> {
                slotOnScreen = true
                slotTopPx = beforePaddingPx - list.firstVisibleItemScrollOffset.toFloat()
            }
            else -> {
                slotOnScreen = false
                slotTopPx = -indicatorSizePx * 2f
            }
        }
    } else {
        slotOnScreen = state.fallbackSlotPlaced
        slotTopPx = state.fallbackSlotTopPx
    }
    val slotCenterTopPx = slotTopPx + (heightNow - indicatorSizePx) / 2f

    val phaseNow = state.phase
    val floatingNow = phaseNow == EchoPullToRefreshPhase.Hovering ||
        (phaseNow == EchoPullToRefreshPhase.Idle && hoverReveal > 0.001f)

    val computedScale: Float
    val computedAlpha: Float
    val computedTranslationY: Float
    val computedRotationZ: Float

    when {
        floatingNow -> {
            val isHoveringWithOvershoot = phaseNow == EchoPullToRefreshPhase.Hovering && overshootNow > 0f
            val pullBoost = if (isHoveringWithOvershoot) (overshootNow * 0.14f).coerceAtMost(0.14f) else 0f
            computedScale = (hoverReveal + pullBoost).coerceAtLeast(0f)
            computedAlpha = (hoverReveal / INDICATOR_FULL_ALPHA_SCALE).coerceIn(0f, 1f)
            computedTranslationY = if (phaseNow == EchoPullToRefreshPhase.Hovering && heightNow > 0.5f) {
                max(effectiveHoverTopPx, slotCenterTopPx)
            } else {
                effectiveHoverTopPx
            }
            computedRotationZ = if (isHoveringWithOvershoot) -overshootNow * 120f else 0f
        }
        phaseNow == EchoPullToRefreshPhase.Inline -> {
            val inlineScale = if (ratioNow < 1f) {
                max(hoverReveal, ratioNow.coerceAtLeast(0f))
            } else {
                1f + (overshootNow * 0.14f).coerceAtMost(0.14f)
            }
            computedScale = inlineScale
            computedAlpha = if (slotOnScreen || hoverReveal > 0.001f) {
                (inlineScale / INDICATOR_FULL_ALPHA_SCALE).coerceIn(0f, 1f)
            } else {
                0f
            }
            computedTranslationY = when {
                !slotOnScreen -> effectiveHoverTopPx
                hoverReveal > 0.001f -> max(effectiveHoverTopPx, slotCenterTopPx)
                else -> slotCenterTopPx
            }
            computedRotationZ = if (overshootNow > 0f) -overshootNow * 120f else 0f
        }
        else -> {
            // Idle pull-down or collapsing back to Idle.
            computedScale = ratioNow.coerceIn(0f, 1f)
            computedAlpha = if (slotOnScreen) {
                (computedScale / INDICATOR_FULL_ALPHA_SCALE).coerceIn(0f, 1f)
            } else {
                0f
            }
            computedTranslationY = slotCenterTopPx
            computedRotationZ = 0f
        }
    }

    val pullElevationSuppression = if (phaseNow == EchoPullToRefreshPhase.Hovering && heightNow > 0.5f) {
        1f - ratioNow.coerceIn(0f, 1f)
    } else {
        1f
    }

    shape = CircleShape
    clip = false
    shadowElevation = hoverElevationPx * hoverElevationFraction * pullElevationSuppression
    scaleX = computedScale
    scaleY = computedScale
    alpha = computedAlpha
    translationY = computedTranslationY
    rotationZ = computedRotationZ
}

@Composable
internal fun EchoPullToRefreshInlineSpacer(
    state: EchoPullToRefreshState,
) {
    DisposableEffect(state) {
        onDispose { state.fallbackSlotPlaced = false }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                val parent = state.boxCoordinates
                if (parent?.isAttached == true && coords.isAttached) {
                    state.fallbackSlotTopPx = parent.localPositionOf(coords, Offset.Zero).y
                    state.fallbackSlotPlaced = true
                }
            }
            .layout { _, constraints ->
                val heightIntPx = state.currentInlineHeightPx.roundToInt().coerceAtLeast(1)
                layout(constraints.maxWidth, heightIntPx) {}
            },
    )
}

@Composable
private fun EchoRefreshIndicatorGlyph(
    isIndeterminate: Boolean,
    pullProgress: () -> Float,
    containerColor: Color,
    indicatorColor: Color,
    modifier: Modifier = Modifier,
) {
    val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
    Crossfade(
        targetState = isIndeterminate,
        animationSpec = effectsSpec,
        modifier = modifier.size(EchoPullToRefreshDefaults.IndicatorSize),
        label = "Echo pull to refresh indicator",
    ) { indeterminate ->
        if (indeterminate) {
            ContainedLoadingIndicator(
                modifier = Modifier.requiredSize(EchoPullToRefreshDefaults.IndicatorSize),
                containerColor = containerColor,
                indicatorColor = indicatorColor,
            )
        } else {
            ContainedLoadingIndicator(
                progress = pullProgress,
                modifier = Modifier
                    .requiredSize(EchoPullToRefreshDefaults.IndicatorSize)
                    .rotatePullIndicatorOverflow(pullProgress),
                containerColor = containerColor,
                indicatorColor = indicatorColor,
            )
        }
    }
}

private fun Modifier.rotatePullIndicatorOverflow(pullProgress: () -> Float): Modifier =
    drawWithContent {
        val progress = pullProgress()
        if (progress > 1f) {
            rotate(-(progress - 1f) * 180f) {
                this@drawWithContent.drawContent()
            }
        } else {
            drawContent()
        }
    }

private fun Modifier.trackPullToRefreshInputType(allowTouchPull: BooleanArray): Modifier =
    pointerInput(allowTouchPull) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val isScrollOrPan = event.type == PointerEventType.Scroll ||
                    event.type == PointerEventType.PanStart ||
                    event.type == PointerEventType.PanMove ||
                    event.type == PointerEventType.PanEnd
                if (isScrollOrPan) {
                    allowTouchPull[0] = false
                } else {
                    event.changes.firstOrNull { it.pressed }?.let { pressed ->
                        allowTouchPull[0] = pressed.type != PointerType.Mouse
                    }
                }
            }
        }
    }

private fun dampedPullDistance(rawDrag: Float, thresholdPx: Float, maxPullPx: Float): Float {
    val adjusted = (rawDrag * DRAG_MULTIPLIER).coerceAtLeast(0f)
    if (adjusted <= thresholdPx) return adjusted
    val overshoot = (adjusted / thresholdPx) - 1f
    val linearTension = overshoot.coerceIn(0f, 2f)
    val tensionPercent = linearTension - (linearTension * linearTension) / 4f
    return thresholdPx + (maxPullPx - thresholdPx) * tensionPercent
}

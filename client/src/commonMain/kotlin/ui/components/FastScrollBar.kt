// TAKEN FROM https://github.com/tunjid/composables/
package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.packFloats
import androidx.compose.ui.util.unpackFloat1
import androidx.compose.ui.util.unpackFloat2
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val ScrollbarHitTargetThickness = 20.dp
private val ScrollbarVisualThickness = 8.dp
private val ScrollbarMinimumThumbSize = 48.dp
private val ScrollbarThumbShape = RoundedCornerShape(4.dp)
private const val DEFAULT_SCROLLBAR_THUMB_SIZE_PERCENT = 0.16f
private const val SCROLLBAR_HIDE_DEBOUNCE_MS = 150L
private const val SCROLLBAR_INTERPOLATION_EPSILON = 0.0005f

@Composable
fun FastScrollbar(
    modifier: Modifier = Modifier,
    state: ScrollbarState,
    scrollInProgress: Boolean,
    visible: Boolean = true,
    transitionKey: Any? = Unit,
    gutterWidth: Dp = ScrollbarVisualThickness,
    onThumbMoved: (Float) -> Unit,
) {
    val currentState by rememberUpdatedState(state)
    val currentScrollInProgress by rememberUpdatedState(scrollInProgress)
    val currentOnThumbMoved by rememberUpdatedState(onThumbMoved)
    val visualTrackWidth = gutterWidth.coerceAtLeast(ScrollbarVisualThickness)
    val hitTargetWidth = ScrollbarHitTargetThickness.coerceAtLeast(visualTrackWidth)
    val interactionSource = remember { MutableInteractionSource() }
    var pressedOffset by remember { mutableStateOf(Offset.Unspecified) }
    var dragInProgress by remember { mutableStateOf(false) }
    // Keep pointer feedback immediate while the list catches up.
    var interactionTravel by remember { mutableFloatStateOf(Float.NaN) }
    var trackSizePx by remember { mutableFloatStateOf(0f) }

    val initialSize = state.thumbSizePercent.takeIf { it > 0f && it.isFinite() }
        ?: DEFAULT_SCROLLBAR_THUMB_SIZE_PERCENT
    val initialMoved = state.thumbMovedPercent.takeIf { it.isFinite() } ?: 0f
    val animatedThumbSize = remember { Animatable(initialSize) }
    val animatedThumbMoved = remember { Animatable(initialMoved) }
    val transitionSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()

    FastScrollbarStateInterpolationEffect(
        stateProvider = { currentState },
        scrollInProgressProvider = { currentScrollInProgress },
        isPointerActiveProvider = { dragInProgress || pressedOffset != Offset.Unspecified },
        transitionKey = transitionKey,
        animatedThumbSize = animatedThumbSize,
        animatedThumbMoved = animatedThumbMoved,
        animationSpec = transitionSpec,
    )

    LaunchedEffect(visible) {
        if (!visible) {
            pressedOffset = Offset.Unspecified
            dragInProgress = false
            interactionTravel = Float.NaN
        }
    }

    fun Density.thumbSizePx() =
        max(animatedThumbSize.value * trackSizePx, ScrollbarMinimumThumbSize.toPx())

    fun displayedTrackPercent(): Float = (1f - animatedThumbSize.value).coerceAtLeast(0f)

    fun trackTravelScale(thumbSize: Float): Float {
        val trackPercent = displayedTrackPercent()
        return if (trackPercent == 0f) trackSizePx else (trackSizePx - thumbSize) / trackPercent
    }

    fun currentTravel(): Float =
        if (interactionTravel.isNaN()) animatedThumbMoved.value else interactionTravel

    val pressModifier = Modifier.pointerInput(Unit) {
        detectTapGestures(onPress = { offset ->
            try {
                withTimeout(viewConfiguration.longPressTimeoutMillis.milliseconds) {
                    tryAwaitRelease()
                }
            } catch (_: TimeoutCancellationException) {
                val press = PressInteraction.Press(offset)
                interactionSource.tryEmit(press)
                pressedOffset = offset
                interactionSource.tryEmit(
                    if (tryAwaitRelease()) PressInteraction.Release(press)
                    else PressInteraction.Cancel(press),
                )
                pressedOffset = Offset.Unspecified
            }
        })
    }

    val dragModifier = Modifier.pointerInput(Unit) {
        var dragInteraction: DragInteraction.Start? = null
        var startTravel = Float.NaN
        var startPointerY = Float.NaN

        fun finishDrag(cancelled: Boolean) {
            dragInteraction?.let { start ->
                interactionSource.tryEmit(
                    if (cancelled) DragInteraction.Cancel(start) else DragInteraction.Stop(start),
                )
            }
            dragInteraction = null
            startTravel = Float.NaN
            startPointerY = Float.NaN
            dragInProgress = false
            interactionTravel = Float.NaN
        }

        detectDragGestures(
            orientationLock = Orientation.Vertical,
            onDragStart = start@{ down, _, _ ->
                if (trackSizePx <= 0f) return@start
                val thumbSize = thumbSizePx()
                val maxTrackTravel = displayedTrackPercent()
                val travel = currentTravel().coerceIn(0f, maxTrackTravel)
                val thumbStart = trackTravelScale(thumbSize) * travel
                if (down.position.y !in thumbStart..thumbStart + thumbSize) return@start

                val start = DragInteraction.Start()
                dragInteraction = start
                interactionSource.tryEmit(start)
                startTravel = travel
                dragInProgress = true
                interactionTravel = startTravel
                pressedOffset = Offset.Unspecified
                startPointerY = down.position.y
            },
            onDragEnd = { finishDrag(false) },
            onDragCancel = { finishDrag(true) },
            onDrag = drag@{ change, _ ->
                if (startTravel.isNaN() || startPointerY.isNaN()) return@drag
                val displacement = change.position.y - startPointerY
                val maxTravel = (trackSizePx - thumbSizePx()).coerceAtLeast(0f)
                val maxTrackTravel = currentState.thumbTrackSizePercent.coerceAtLeast(0f)
                val delta = if (maxTravel <= 0f) 0f
                else displacement / maxTravel * maxTrackTravel
                val travel = (startTravel + delta).coerceIn(0f, maxTrackTravel)
                interactionTravel = travel
                currentOnThumbMoved(travel)
            },
        )
    }

    val pointerModifiers = if (visible) pressModifier.then(dragModifier) else Modifier

    Box(
        modifier.width(hitTargetWidth).fillMaxHeight()
            // Pointer coordinates are local. Measuring here avoids querying a detached pager item.
            .onSizeChanged { trackSizePx = it.height.toFloat() }
            .then(pointerModifiers),
    ) {
        Layout(
            modifier = Modifier.align(Alignment.TopEnd),
            content = {
                FastScrollbarThumb(
                    visible = visible,
                    scrollInProgress = scrollInProgress,
                    interactionSource = interactionSource,
                    trackWidth = visualTrackWidth,
                )
            },
        ) { measurables, constraints ->
            val thumbSize = thumbSizePx()
            val maxTrackTravel = displayedTrackPercent()
            val travel = max(min(currentTravel(), maxTrackTravel), 0f)
            val rawY = trackTravelScale(thumbSize) * travel
            val y = if (rawY.isFinite()) rawY.roundToInt() else 0
            val thumbHeight = thumbSize.roundToInt().coerceIn(0, constraints.maxHeight)
            val thumb = measurables.first().measure(
                constraints.copy(minHeight = thumbHeight, maxHeight = thumbHeight),
            )
            layout(thumb.width, thumb.height) { thumb.place(0, y) }
        }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { pressedOffset }.collectLatest { pressed ->
            if (pressed == Offset.Unspecified) {
                if (!dragInProgress) interactionTravel = Float.NaN
                return@collectLatest
            }
            val trackPx = trackSizePx
            if (trackPx <= 0f || !trackPx.isFinite()) return@collectLatest

            val maxTrackTravel = currentState.thumbTrackSizePercent.coerceIn(0f, 1f)
            var travel = currentTravel().coerceIn(0f, maxTrackTravel)
            val destination = (pressed.y / trackPx).coerceIn(0f, maxTrackTravel)
            if (!travel.isFinite() || !destination.isFinite()) return@collectLatest
            val forward = travel < destination
            val delta = if (forward) 0.02f else -0.02f
            while (travel != destination) {
                travel = if (forward) min(travel + delta, destination) else max(travel + delta, destination)
                currentOnThumbMoved(travel)
                interactionTravel = travel
                delay(10.milliseconds)
            }
        }
    }
}

@Composable
private fun FastScrollbarStateInterpolationEffect(
    stateProvider: () -> ScrollbarState,
    scrollInProgressProvider: () -> Boolean,
    isPointerActiveProvider: () -> Boolean,
    transitionKey: Any?,
    animatedThumbSize: Animatable<Float, AnimationVector1D>,
    animatedThumbMoved: Animatable<Float, AnimationVector1D>,
    animationSpec: AnimationSpec<Float>,
) {
    var hasSettledInitial by remember { mutableStateOf(false) }
    var forceNextTransition by remember { mutableStateOf(false) }

    LaunchedEffect(transitionKey) {
        if (hasSettledInitial) {
            forceNextTransition = true
        }
    }

    LaunchedEffect(animatedThumbSize, animatedThumbMoved, animationSpec) {
        snapshotFlow {
            val state = stateProvider()
            Triple(state.thumbSizePercent, state.thumbMovedPercent, isPointerActiveProvider())
        }
            .distinctUntilChanged()
            .collectLatest { [targetSize, targetMoved, isPointerActive] ->
                if (!targetSize.isFinite() || !targetMoved.isFinite() || targetSize <= 0f) {
                    return@collectLatest
                }
                val sizeDelta = abs(animatedThumbSize.value - targetSize)
                val movedDelta = abs(animatedThumbMoved.value - targetMoved)
                val hasMeaningfulChange = sizeDelta > SCROLLBAR_INTERPOLATION_EPSILON ||
                    movedDelta > SCROLLBAR_INTERPOLATION_EPSILON
                val animateForTransition = forceNextTransition && hasMeaningfulChange
                if (animateForTransition) {
                    forceNextTransition = false
                }
                val shouldSnap = isPointerActive ||
                    !hasSettledInitial ||
                    (scrollInProgressProvider() && !animateForTransition)
                hasSettledInitial = true
                if (shouldSnap || !hasMeaningfulChange) {
                    if (animatedThumbSize.value != targetSize) animatedThumbSize.snapTo(targetSize)
                    if (animatedThumbMoved.value != targetMoved) animatedThumbMoved.snapTo(targetMoved)
                    return@collectLatest
                }
                animateThumbToTarget(
                    animatedThumbSize = animatedThumbSize,
                    animatedThumbMoved = animatedThumbMoved,
                    targetSize = targetSize,
                    targetMoved = targetMoved,
                    animationSpec = animationSpec,
                )
            }
    }
}

private suspend fun animateThumbToTarget(
    animatedThumbSize: Animatable<Float, AnimationVector1D>,
    animatedThumbMoved: Animatable<Float, AnimationVector1D>,
    targetSize: Float,
    targetMoved: Float,
    animationSpec: AnimationSpec<Float>,
) = coroutineScope {
    launch {
        if (abs(animatedThumbSize.value - targetSize) > SCROLLBAR_INTERPOLATION_EPSILON) {
            animatedThumbSize.animateTo(targetSize, animationSpec)
        } else {
            animatedThumbSize.snapTo(targetSize)
        }
    }
    launch {
        if (abs(animatedThumbMoved.value - targetMoved) > SCROLLBAR_INTERPOLATION_EPSILON) {
            animatedThumbMoved.animateTo(targetMoved, animationSpec)
        } else {
            animatedThumbMoved.snapTo(targetMoved)
        }
    }
}

/** A scrollbar thumb that is intended to also be a touch target for fast scrolling. */
@Composable
private fun FastScrollbarThumb(
    visible: Boolean,
    scrollInProgress: Boolean,
    interactionSource: InteractionSource,
    trackWidth: Dp,
) {
    val hoverInteractionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by hoverInteractionSource.collectIsHoveredAsState()
    val dragged by interactionSource.collectIsDraggedAsState()
    val active = visible && (pressed || hovered || dragged)
    val thumbPadding by
    animateDpAsState(
        targetValue = if (active) 0.dp else 1.dp,
        animationSpec = tween(durationMillis = 60),
        label = "Scrollbar thumb padding",
    )
    Box(
        modifier = Modifier.width(trackWidth).fillMaxHeight(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier.width(ScrollbarVisualThickness).fillMaxHeight()
                    .padding(thumbPadding)
                    .then(if (visible) Modifier.hoverable(hoverInteractionSource) else Modifier)
                    .background(
                        color =
                            scrollbarThumbColor(
                                visible = visible,
                                scrollInProgress = scrollInProgress,
                                active = active,
                                dragged = visible && dragged,
                            ),
                        shape = ScrollbarThumbShape,
                    ),
        )
    }
}

@Composable
private fun scrollbarThumbColor(
    visible: Boolean,
    scrollInProgress: Boolean,
    active: Boolean,
    dragged: Boolean,
): Color {
    var dormant by remember { mutableStateOf(true) }
    LaunchedEffect(visible, active, scrollInProgress) {
        if (!visible) {
            dormant = true
            return@LaunchedEffect
        }
        if (active || scrollInProgress) {
            dormant = false
        } else if (!dormant) {
            delay(2.seconds)
            dormant = true
        }
    }

    val targetColor =
        when {
            !visible -> Color.Transparent
            dragged -> MaterialTheme.colorScheme.primary
            dormant -> Color.Transparent
            else -> MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.33f)
        }
    return animateColorAsState(
        targetValue = targetColor,
        animationSpec = SpringSpec(stiffness = Spring.StiffnessLow),
        label = "Scrollbar thumb color",
    )
        .value
}

private fun firstVisibleItemPosition(
    items: List<LazyListItemInfo>,
    itemIndex: (LazyListItemInfo) -> Int,
): Float {
    val first = items.first()
    val index = itemIndex(first)
    if (index < 0 || first.size <= 0) return Float.NaN
    val offset = first.offset.toFloat()
    val fraction = if (offset > 0f) 0f else abs(offset) / first.size
    val next = items.getOrNull(1) ?: return index + fraction
    return index + (itemIndex(next) - index) * fraction
}

private fun itemVisibilityPercentage(
    itemSize: Int,
    itemStartOffset: Int,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
): Float {
    if (itemSize == 0) return 0f
    val itemEnd = itemStartOffset + itemSize
    val startOffset =
        when {
            itemStartOffset > viewportStartOffset -> 0
            else -> abs(abs(viewportStartOffset) - abs(itemStartOffset))
        }
    val endOffset =
        when {
            itemEnd < viewportEndOffset -> 0
            else -> abs(abs(itemEnd) - abs(viewportEndOffset))
        }
    val size = itemSize.toFloat()
    return (size - startOffset - endOffset) / size
}

@Composable
fun rememberScrollbarThumbMover(
    itemsAvailable: Int,
    itemSize: () -> Int,
    scroll: suspend (index: Int, scrollOffset: Int) -> Unit,
): (Float) -> Unit {
    var percentage by remember { mutableFloatStateOf(Float.NaN) }
    val itemCount by rememberUpdatedState(itemsAvailable)
    val currentItemSize by rememberUpdatedState(itemSize)
    val currentScroll by rememberUpdatedState(scroll)

    LaunchedEffect(percentage) {
        if (percentage.isNaN()) return@LaunchedEffect
        val itemPosition = scrollbarTargetPosition(itemCount, percentage)
        val itemSizePx = currentItemSize().coerceAtLeast(0)
        val scrollOffset = (itemPosition.offsetFraction * itemSizePx).roundToInt()
        currentScroll(itemPosition.index, scrollOffset)
    }
    return remember { { newPercentage -> percentage = newPercentage } }
}

private data class ScrollbarTargetPosition(val index: Int, val offsetFraction: Float)

private fun scrollbarTargetPosition(
    itemsAvailable: Int,
    percentage: Float,
): ScrollbarTargetPosition {
    if (itemsAvailable <= 0) return ScrollbarTargetPosition(index = 0, offsetFraction = 0f)

    val maxPosition = (itemsAvailable - 1).toFloat()
    val targetPosition = (itemsAvailable * percentage).coerceIn(0f, maxPosition)
    val index = targetPosition.toInt()
    return ScrollbarTargetPosition(index = index, offsetFraction = targetPosition - index)
}

@Composable
fun LazyListState.scrollbarState(
    itemsAvailable: Int,
    itemIndex: (LazyListItemInfo) -> Int = LazyListItemInfo::index,
    isScrollbarItem: (LazyListItemInfo) -> Boolean = { true },
): ScrollbarState {
    val state = remember { ScrollbarState() }
    val currentItemIndex by rememberUpdatedState(itemIndex)
    val currentIsScrollbarItem by rememberUpdatedState(isScrollbarItem)
    LaunchedEffect(this, itemsAvailable) {
        snapshotFlow {
            if (itemsAvailable == 0) return@snapshotFlow null

            val visibleItemsInfo = layoutInfo.visibleItemsInfo.filter(currentIsScrollbarItem)
            if (visibleItemsInfo.isEmpty()) return@snapshotFlow null
            val estimatedItemSize = visibleItemsInfo.firstNotNullOfOrNull { item -> item.size.takeIf { it > 0 } }
            val firstIndex = min(
                firstVisibleItemPosition(visibleItemsInfo, currentItemIndex),
                itemsAvailable.toFloat(),
            )
            if (firstIndex.isNaN()) return@snapshotFlow null

            val itemsVisible =
                visibleItemsInfo.fold(0f) { total, itemInfo ->
                    total + itemVisibilityPercentage(
                        itemSize = itemInfo.size,
                        itemStartOffset = itemInfo.offset,
                        viewportStartOffset = layoutInfo.viewportStartOffset,
                        viewportEndOffset = layoutInfo.viewportEndOffset,
                    )
                }
            val viewportSize = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset

            val thumbTravelPercent = min(a = firstIndex / itemsAvailable, b = 1f)
            val thumbSizePercent =
                min(
                    a =
                        if (estimatedItemSize != null)
                            viewportSize.toFloat() / (estimatedItemSize * itemsAvailable)
                        else itemsVisible / itemsAvailable,
                    b = 1f,
                )
            scrollbarStateValue(
                thumbSizePercent = thumbSizePercent,
                thumbMovedPercent =
                    when {
                        layoutInfo.reverseLayout -> 1f - thumbTravelPercent
                        else -> thumbTravelPercent
                    },
            )
        }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { state.onScroll(it) }
    }
    return state
}

@Stable
class ScrollbarState {
    private var packedValue by mutableLongStateOf(0L)

    fun onScroll(stateValue: ScrollbarStateValue) {
        if (packedValue != stateValue.packedValue) {
            packedValue = stateValue.packedValue
        }
    }

    /** Returns the thumb size of the scrollbar as a percentage of the total track size */
    val thumbSizePercent
        get() = unpackFloat1(packedValue)

    /** Returns the distance the thumb has traveled as a percentage of total track size */
    val thumbMovedPercent
        get() = unpackFloat2(packedValue)

    /** Returns the max distance the thumb can travel as a percentage of total track size */
    val thumbTrackSizePercent
        get() = 1f - thumbSizePercent
}

/** Class definition for the core properties of a scroll bar */
@Immutable
data class ScrollbarStateValue(val packedValue: Long)

/**
 * Creates a [ScrollbarStateValue] with the listed properties
 *
 * @param thumbSizePercent the thumb size of the scrollbar as a percentage of the total track size.
 *   Refers to either the thumb width (for horizontal scrollbars) or height (for vertical
 *   scrollbars).
 * @param thumbMovedPercent the distance the thumb has traveled as a percentage of total track size.
 */
fun scrollbarStateValue(thumbSizePercent: Float, thumbMovedPercent: Float) =
    ScrollbarStateValue(packFloats(val1 = thumbSizePercent, val2 = thumbMovedPercent))

private class MeasuredListItemSizes {
    private var sizes = IntArray(16) { -1 }
    private var knownCount = 0
    private var knownTotal = 0L

    private fun ensureCapacity(index: Int) {
        if (index < sizes.size) return
        val oldSize = sizes.size
        var newSize = oldSize
        while (newSize <= index) newSize *= 2
        val expanded = sizes.copyOf(newSize)
        expanded.fill(-1, oldSize, newSize)
        sizes = expanded
    }

    fun update(index: Int, size: Int) {
        if (index < 0 || size < 0) return
        ensureCapacity(index)
        val previous = sizes[index]
        if (previous == size) return
        if (previous > 0) {
            knownTotal -= previous.toLong()
            if (size == 0) knownCount--
        } else if (size > 0) {
            knownCount++
        }
        sizes[index] = size
        if (size > 0) knownTotal += size.toLong()
    }

    fun itemSize(index: Int, fallbackSize: Int): Int {
        val measured = sizes.getOrNull(index) ?: -1
        return if (measured >= 0) measured else fallbackSize
    }

    fun fallbackSize(viewportSize: Int): Int =
        if (knownCount > 0) (knownTotal.toDouble() / knownCount).roundToInt().coerceAtLeast(1)
        else viewportSize.coerceAtLeast(1)

    fun estimatedContentHeight(totalItems: Int, fallbackSize: Int): Int {
        var total = 0L
        for (index in 0 until totalItems) total += itemSize(index, fallbackSize).toLong()
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun estimatedScrollOffset(
        firstVisibleIndex: Int,
        firstVisibleItemScrollOffset: Int,
        fallbackSize: Int,
    ): Int {
        var beforeFirstItem = 0L
        for (index in 0 until firstVisibleIndex) {
            beforeFirstItem += itemSize(index, fallbackSize).toLong()
        }
        val firstItemSize = itemSize(firstVisibleIndex, fallbackSize)
        val offset = firstVisibleItemScrollOffset.coerceIn(0, firstItemSize)
        return (beforeFirstItem + offset).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun itemAtOffset(targetScrollOffset: Int, totalItems: Int, fallbackSize: Int): Pair<Int, Int> {
        if (totalItems <= 0) return 0 to 0
        var remainingOffset = targetScrollOffset.coerceAtLeast(0)
        var targetIndex = 0
        while (targetIndex < totalItems - 1) {
            val itemSize = itemSize(targetIndex, fallbackSize)
            if (remainingOffset < itemSize) break
            remainingOffset -= itemSize
            targetIndex++
        }
        return targetIndex to remainingOffset.coerceAtLeast(0)
    }
}

private data class MeasuredScrollbarSnapshot(
    val firstVisibleIndex: Int,
    val firstVisibleItemScrollOffset: Int,
    val canScrollBackward: Boolean,
    val canScrollForward: Boolean,
    val totalItems: Int,
    val viewportSize: Int,
    val contentPadding: Int,
    val visibleItemsSignature: Int,
)

@Composable
fun LazyListFastScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    resetKey: Any? = Unit,
    gutterWidth: Dp = ScrollbarVisualThickness,
) {
    val itemSizes = remember(listState, resetKey) { MeasuredListItemSizes() }
    val scrollbarState = remember(listState) { ScrollbarState() }
    var requestedTravel by remember(listState, resetKey) { mutableFloatStateOf(Float.NaN) }
    var lastTotalItems by remember(listState) { mutableIntStateOf(0) }
    val scrollable by remember(listState) {
        derivedStateOf {
            if (listState.canScrollBackward) return@derivedStateOf true
            if (!listState.canScrollForward) return@derivedStateOf false
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val visible = layoutInfo.visibleItemsInfo
            if (totalItems <= 0 || visible.isEmpty()) return@derivedStateOf false
            val lastVisible = visible.last()
            if (lastVisible.index < totalItems - 1) return@derivedStateOf true
            val pullToRefreshSize = visible.firstOrNull {
                it.key == EchoPullToRefreshDefaults.INLINE_ITEM_KEY
            }?.size ?: 0
            val contentEnd = lastVisible.offset + lastVisible.size - pullToRefreshSize
            contentEnd > layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
        }
    }
    var debouncedScrollable by remember(listState) { mutableStateOf(scrollable) }
    LaunchedEffect(scrollable) {
        if (scrollable) {
            debouncedScrollable = true
        } else {
            delay(SCROLLBAR_HIDE_DEBOUNCE_MS.milliseconds)
            debouncedScrollable = false
        }
    }

    LaunchedEffect(listState, itemSizes) {
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            var visibleItemsSignature = 1
            for (i in visible.indices) {
                val item = visible[i]
                visibleItemsSignature = 31 * visibleItemsSignature + item.index
                visibleItemsSignature = 31 * visibleItemsSignature + item.size
            }
            MeasuredScrollbarSnapshot(
                firstVisibleIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                canScrollBackward = listState.canScrollBackward,
                canScrollForward = listState.canScrollForward,
                totalItems = layoutInfo.totalItemsCount,
                viewportSize = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset,
                contentPadding = layoutInfo.beforeContentPadding + layoutInfo.afterContentPadding,
                visibleItemsSignature = visibleItemsSignature,
            )
        }
            .distinctUntilChanged()
            .collect { snapshot ->
                if (snapshot.totalItems <= 0) return@collect
                if (!snapshot.canScrollBackward && !snapshot.canScrollForward) return@collect
                lastTotalItems = snapshot.totalItems
                val visible = listState.layoutInfo.visibleItemsInfo
                for (i in visible.indices) {
                    val item = visible[i]
                    itemSizes.update(item.index, item.size)
                }
                val viewportSize = snapshot.viewportSize.coerceAtLeast(1)
                val fallbackSize = itemSizes.fallbackSize(viewportSize)
                val totalHeight =
                    (itemSizes.estimatedContentHeight(snapshot.totalItems, fallbackSize) + snapshot.contentPadding)
                        .coerceAtLeast(1)
                val maxScrollOffset = (totalHeight - viewportSize).coerceAtLeast(1)
                val scrollOffset = itemSizes.estimatedScrollOffset(
                    firstVisibleIndex = snapshot.firstVisibleIndex,
                    firstVisibleItemScrollOffset = snapshot.firstVisibleItemScrollOffset,
                    fallbackSize = fallbackSize,
                )
                val thumbSizePercent = DEFAULT_SCROLLBAR_THUMB_SIZE_PERCENT
                val maxThumbTravel = 1f - thumbSizePercent
                val thumbMovedPercent = when {
                    !snapshot.canScrollBackward -> 0f
                    !snapshot.canScrollForward -> maxThumbTravel
                    else -> (scrollOffset.toFloat() / maxScrollOffset * maxThumbTravel).coerceIn(0f, maxThumbTravel)
                }
                scrollbarState.onScroll(
                    scrollbarStateValue(
                        thumbSizePercent = thumbSizePercent,
                        thumbMovedPercent = thumbMovedPercent,
                    ),
                )
            }
    }

    LaunchedEffect(listState, itemSizes, requestedTravel) {
        if (!requestedTravel.isFinite()) return@LaunchedEffect
        val layoutInfo = listState.layoutInfo
        val totalItems = layoutInfo.totalItemsCount
        if (totalItems <= 0) return@LaunchedEffect
        val viewportSize = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(1)
        val contentPadding = layoutInfo.beforeContentPadding + layoutInfo.afterContentPadding
        val fallbackSize = itemSizes.fallbackSize(viewportSize)
        val totalHeight =
            (itemSizes.estimatedContentHeight(totalItems, fallbackSize) + contentPadding)
                .coerceAtLeast(1)
        val maxScrollOffset = (totalHeight - viewportSize).coerceAtLeast(0)
        val track = scrollbarState.thumbTrackSizePercent
        val fraction = if (track > 0f) (requestedTravel / track).coerceIn(0f, 1f) else 0f
        if (fraction <= 0f) {
            listState.requestScrollToItem(0, 0)
        } else {
            val target = itemSizes.itemAtOffset(
                targetScrollOffset = (maxScrollOffset * fraction).roundToInt(),
                totalItems = totalItems,
                fallbackSize = fallbackSize,
            )
            listState.requestScrollToItem(target.first, target.second)
        }
    }

    FastScrollbar(
        modifier = modifier,
        state = scrollbarState,
        scrollInProgress = listState.isScrollInProgress,
        visible = enabled && debouncedScrollable,
        transitionKey = resetKey to lastTotalItems,
        gutterWidth = gutterWidth,
        onThumbMoved = { requestedTravel = it },
    )
}

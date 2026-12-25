package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.platform.wheelScrollDeltaYPx
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

internal val HeaderSmallSwipeDistance = 10.dp
internal val HeaderSmallSwipeVelocity = 120.dp
internal val HeaderFastThreeStateVelocity = 640.dp
private val HeaderWheelImmediateThreshold = 6.dp
private val HeaderWheelSpeedPerMs = 1.15.dp
private const val HEADER_WHEEL_MIN_DURATION_MS = 32
private const val HEADER_WHEEL_MAX_DURATION_MS = 96
private const val HEADER_WHEEL_IDLE_TIMEOUT_MS = 50L
private const val HEADER_IDLE_SNAP_DELAY_MS = 160L

private class HeaderSettleJobHolder {
    var job: Job? = null
}

/**
 * Shared vertical drag, mouse-wheel/trackpad scroll, and idle-snap gesture wiring for collapsing
 * headers ([ScaledTopAppBar] and `MediaCollapsingTopBar`).
 */
@Composable
internal fun Modifier.collapsingHeaderGestures(
    scrollBehavior: TopAppBarScrollBehavior?,
    isContentScrolling: () -> Boolean = { false },
): Modifier {
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val settleJob = remember { HeaderSettleJobHolder() }
    val motionTracker = remember(scrollBehavior) { TopBarMotionTracker() }
    var isDraggingAppBar by remember { mutableStateOf(false) }
    var isWheelScrollingAppBar by remember { mutableStateOf(false) }
    val smallSwipeDistancePx = with(density) { HeaderSmallSwipeDistance.toPx() }
    val smallSwipeVelocityPx = with(density) { HeaderSmallSwipeVelocity.toPx() }
    val fastSwipeVelocityPx = with(density) { HeaderFastThreeStateVelocity.toPx() }

    val dragState = rememberDraggableState { delta ->
        if (scrollBehavior is HideOnScrollTopAppBarBehavior) {
            scrollBehavior.state.heightOffset =
                scrollBehavior.clampOffsetForDrag(scrollBehavior.state.heightOffset + delta)
        } else {
            scrollBehavior?.state?.let { state -> state.heightOffset += delta }
        }
        if (abs(delta) >= 0.5f) {
            motionTracker.lastMotionDirection = if (delta > 0f) 1 else -1
        }
    }
    val dragModifier = if (scrollBehavior != null && !scrollBehavior.isPinned) {
        Modifier.draggable(
            orientation = Orientation.Vertical,
            state = dragState,
            onDragStarted = {
                settleJob.job?.cancel()
                settleJob.job = null
                isDraggingAppBar = true
                motionTracker.dragStartOffset = scrollBehavior.state.heightOffset
                motionTracker.lastMotionDirection = 0
            },
            onDragStopped = { velocity ->
                isDraggingAppBar = false
                settleJob.job?.cancel()
                settleJob.job = coroutineScope.launch {
                    settleTopAppBarAfterHeaderDrag(
                        scrollBehavior = scrollBehavior,
                        startOffset = motionTracker.dragStartOffset,
                        velocity = velocity,
                        directionHint = motionTracker.lastMotionDirection,
                        smallSwipeDistancePx = smallSwipeDistancePx,
                        smallSwipeVelocityPx = smallSwipeVelocityPx,
                        fastSwipeVelocityPx = fastSwipeVelocityPx,
                    )
                    motionTracker.markSettled(scrollBehavior.state.heightOffset)
                }
            },
        )
    } else {
        Modifier
    }
    val wheelModifier = Modifier.topBarWheelScroll(
        scrollBehavior = scrollBehavior,
        expandOnly = false,
        onActiveChanged = { active ->
            if (active) {
                settleJob.job?.cancel()
                settleJob.job = null
            }
            isWheelScrollingAppBar = active
        },
        onDirectionChanged = { dir -> motionTracker.lastMotionDirection = dir },
    )
    if (scrollBehavior != null && !scrollBehavior.isPinned) {
        TopBarIdleSnapEffect(
            scrollBehavior = scrollBehavior,
            motionTracker = motionTracker,
            isDragging = { isDraggingAppBar },
            isWheelScrolling = { isWheelScrollingAppBar },
            isContentScrolling = isContentScrolling,
            smallSwipeDistancePx = smallSwipeDistancePx,
        )
    }
    return this.then(dragModifier).then(wheelModifier)
}

internal class TopBarMotionTracker {
    var dragStartOffset: Float = 0f
    var lastObservedOffset: Float = Float.NaN
    var anchorOffset: Float = 0f
    var lastMotionDirection: Int = 0

    fun markSettled(offset: Float) {
        anchorOffset = offset
        lastObservedOffset = offset
        lastMotionDirection = 0
    }
}

private data class TopBarIdleSnapshot(
    val offset: Float,
    val limit: Float,
    val collapseLimit: Float,
    val busy: Boolean,
)

@Composable
internal fun TopBarIdleSnapEffect(
    scrollBehavior: TopAppBarScrollBehavior,
    motionTracker: TopBarMotionTracker,
    isDragging: () -> Boolean,
    isWheelScrolling: () -> Boolean,
    isContentScrolling: () -> Boolean,
    smallSwipeDistancePx: Float,
) {
    LaunchedEffect(scrollBehavior, motionTracker, smallSwipeDistancePx) {
        val state = scrollBehavior.state
        var settlingOffset = Float.NaN
        snapshotFlow {
            TopBarIdleSnapshot(
                offset = state.heightOffset,
                limit = state.heightOffsetLimit,
                collapseLimit = (scrollBehavior as? HideOnScrollTopAppBarBehavior)?.collapseOffsetLimit
                    ?: state.heightOffsetLimit,
                busy = isDragging() || isWheelScrolling() || isContentScrolling(),
            )
        }
            .filter { snap ->
                snap.busy || settlingOffset.isNaN() || abs(snap.offset - settlingOffset) >= 0.5f
            }
            .collectLatest { snap ->
                settlingOffset = Float.NaN
                val prev = motionTracker.lastObservedOffset
                if (!prev.isNaN() && abs(snap.offset - prev) >= 0.5f) {
                    motionTracker.lastMotionDirection = if (snap.offset > prev) 1 else -1
                }
                motionTracker.lastObservedOffset = snap.offset
                if (snap.limit >= 0f) return@collectLatest
                if (isAtTopBarAnchor(scrollBehavior, snap.offset, snap.limit)) {
                    motionTracker.markSettled(snap.offset)
                    return@collectLatest
                }
                if (snap.busy) return@collectLatest

                delay(HEADER_IDLE_SNAP_DELAY_MS.milliseconds)
                if (isDragging() || isWheelScrolling() || isContentScrolling()) return@collectLatest
                val spec = scrollBehavior.snapAnimationSpec ?: return@collectLatest
                val target = resolveIdleSnapTarget(
                    behavior = scrollBehavior,
                    offset = state.heightOffset,
                    limit = state.heightOffsetLimit,
                    anchorOffset = motionTracker.anchorOffset,
                    directionHint = motionTracker.lastMotionDirection,
                    smallSwipeDistancePx = smallSwipeDistancePx,
                ) ?: return@collectLatest
                try {
                    AnimationState(initialValue = state.heightOffset).animateTo(
                        targetValue = target,
                        animationSpec = spec,
                    ) {
                        settlingOffset = value
                        state.heightOffset = value
                    }
                    motionTracker.markSettled(state.heightOffset)
                } finally {
                    settlingOffset = Float.NaN
                }
            }
    }
}

/**
 * Handles vertical mouse wheel (`PointerEventType.Scroll`) and trackpad pan (`PointerEventType.PanMove`)
 * events in `PointerEventPass.Main` to smoothly collapse/expand a [TopAppBarScrollBehavior].
 *
 * When [expandOnly] is `true`, only unconsumed upward/expanding deltas are handled; attach this
 * to a parent `Scaffold` so scrolling up at the top of a `LazyColumn` smoothly expands a collapsed
 * header without interfering with normal list scrolling.
 */
@Composable
internal fun Modifier.topBarWheelScroll(
    scrollBehavior: TopAppBarScrollBehavior?,
    expandOnly: Boolean = false,
    onActiveChanged: ((Boolean) -> Unit)? = null,
    onDirectionChanged: ((Int) -> Unit)? = null,
): Modifier {
    if (scrollBehavior == null || scrollBehavior.isPinned) return this
    val density = LocalDensity.current
    val channel = remember(scrollBehavior, expandOnly) { Channel<Float>(Channel.UNLIMITED) }
    val latestOnActive by rememberUpdatedState(onActiveChanged)
    val latestOnDirection by rememberUpdatedState(onDirectionChanged)

    LaunchedEffect(scrollBehavior, expandOnly, density) {
        val immediateThresholdPx = with(density) { HeaderWheelImmediateThreshold.toPx() }
        val speedPxPerMs = with(density) { HeaderWheelSpeedPerMs.toPx() }.coerceAtLeast(0.5f)
        while (true) {
            val firstDelta = channel.receive()
            val pending = firstDelta + drainWheelChannelSum(channel)
            if (abs(pending) < 0.5f) continue
            latestOnActive?.invoke(true)
            try {
                runTopBarWheelBatch(
                    scrollBehavior = scrollBehavior,
                    initialDelta = pending,
                    channel = channel,
                    immediateThresholdPx = immediateThresholdPx,
                    speedPxPerMs = speedPxPerMs,
                    onDirection = { dir -> latestOnDirection?.invoke(dir) },
                )
            } finally {
                latestOnActive?.invoke(false)
            }
        }
    }

    return this.pointerInput(scrollBehavior, expandOnly, density) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.type != PointerEventType.Scroll && event.type != PointerEventType.PanMove) {
                    continue
                }
                if (event.changes.any { it.isConsumed }) continue
                val deltaY = extractTopBarWheelDeltaPx(event, density)
                if (!canAcceptTopBarWheelDelta(scrollBehavior, deltaY, expandOnly)) continue
                event.changes.forEach { it.consume() }
                latestOnDirection?.invoke(if (deltaY > 0f) 1 else -1)
                channel.trySend(deltaY)
            }
        }
    }
}

private fun drainWheelChannelSum(channel: Channel<Float>): Float {
    var sum = 0f
    while (true) {
        val next = channel.tryReceive().getOrNull() ?: break
        sum += next
    }
    return sum
}

private suspend fun runTopBarWheelBatch(
    scrollBehavior: TopAppBarScrollBehavior,
    initialDelta: Float,
    channel: Channel<Float>,
    immediateThresholdPx: Float,
    speedPxPerMs: Float,
    onDirection: (Int) -> Unit,
) {
    var remaining = initialDelta
    while (abs(remaining) >= 0.5f) {
        onDirection(if (remaining > 0f) 1 else -1)
        var extraPending = 0f
        if (abs(remaining) < immediateThresholdPx) {
            applyTopBarWheelStep(scrollBehavior, remaining)
        } else {
            extraPending = animateTopBarWheelDelta(
                scrollBehavior = scrollBehavior,
                delta = remaining,
                channel = channel,
                speedPxPerMs = speedPxPerMs,
            )
        }
        val queued = extraPending + drainWheelChannelSum(channel)
        remaining = if (abs(queued) >= 0.5f) {
            queued
        } else {
            val next = withTimeoutOrNull(HEADER_WHEEL_IDLE_TIMEOUT_MS.milliseconds) { channel.receive() } ?: 0f
            next + drainWheelChannelSum(channel)
        }
    }
}

private suspend fun animateTopBarWheelDelta(
    scrollBehavior: TopAppBarScrollBehavior,
    delta: Float,
    channel: Channel<Float>,
    speedPxPerMs: Float,
): Float {
    val state = scrollBehavior.state
    val durationMs = (abs(delta) / speedPxPerMs)
        .roundToInt()
        .coerceIn(HEADER_WHEEL_MIN_DURATION_MS, HEADER_WHEEL_MAX_DURATION_MS)
    var lastApplied = 0f
    var expectedOffset = state.heightOffset
    var carryover = 0f
    AnimationState(initialValue = 0f).animateTo(
        targetValue = delta,
        animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
    ) {
        if (abs(state.heightOffset - expectedOffset) > 1.5f) {
            cancelAnimation()
            return@animateTo
        }
        val step = value - lastApplied
        if (abs(step) >= 0.25f) {
            val consumed = applyTopBarWheelStep(scrollBehavior, step)
            expectedOffset = state.heightOffset
            lastApplied = value
            if (abs(consumed) < 0.25f) {
                cancelAnimation()
                return@animateTo
            }
        }
        val incoming = drainWheelChannelSum(channel)
        if (abs(incoming) >= 0.5f) {
            carryover = (delta - lastApplied) + incoming
            cancelAnimation()
        }
    }
    return carryover
}

private fun extractTopBarWheelDeltaPx(
    event: PointerEvent,
    density: Density,
): Float {
    if (event.type == PointerEventType.PanMove) {
        var sumPanY = 0f
        event.changes.forEach { sumPanY -= it.panOffset.y }
        return sumPanY
    }
    var sumScrollY = 0f
    event.changes.forEach { sumScrollY += it.scrollDelta.y }
    return with(density) { wheelScrollDeltaYPx(sumScrollY) }
}

private fun canAcceptTopBarWheelDelta(
    scrollBehavior: TopAppBarScrollBehavior,
    deltaY: Float,
    expandOnly: Boolean,
): Boolean {
    if (abs(deltaY) < 0.1f) return false
    if (expandOnly && deltaY <= 0f) return false
    val state = scrollBehavior.state
    if (state.heightOffsetLimit >= -0.5f) return false
    if (scrollBehavior is HideOnScrollTopAppBarBehavior) {
        return scrollBehavior.canScrollNow() && if (deltaY > 0f) {
            val maxOffset = if (scrollBehavior.canExpandNow()) 0f else scrollBehavior.collapseOffsetLimit
            state.heightOffset < maxOffset - 0.5f
        } else {
            state.heightOffset > state.heightOffsetLimit + 0.5f &&
                (state.heightOffset < -0.5f || scrollBehavior.canCollapseNow())
        }
    }
    return if (deltaY > 0f) {
        state.heightOffset < -0.5f
    } else {
        state.heightOffset > state.heightOffsetLimit + 0.5f
    }
}

private fun applyTopBarWheelStep(
    scrollBehavior: TopAppBarScrollBehavior,
    deltaY: Float,
): Float {
    if (scrollBehavior is HideOnScrollTopAppBarBehavior) {
        if (!scrollBehavior.canScrollNow()) return 0f
        val prev = scrollBehavior.state.heightOffset
        if (deltaY < 0f) {
            if (prev >= -0.5f && !scrollBehavior.canCollapseNow()) return 0f
            scrollBehavior.state.heightOffset = prev + deltaY
            return scrollBehavior.state.heightOffset - prev
        }
        val next = scrollBehavior.clampOffsetForDrag(prev + deltaY)
        scrollBehavior.state.heightOffset = next
        return next - prev
    }
    return if (deltaY < 0f) {
        scrollBehavior.nestedScrollConnection
            .onPreScroll(Offset(0f, deltaY), NestedScrollSource.UserInput)
            .y
    } else {
        scrollBehavior.nestedScrollConnection
            .onPostScroll(Offset.Zero, Offset(0f, deltaY), NestedScrollSource.UserInput)
            .y
    }
}

internal suspend fun settleTopAppBarAfterHeaderDrag(
    scrollBehavior: TopAppBarScrollBehavior,
    startOffset: Float,
    velocity: Float,
    directionHint: Int,
    smallSwipeDistancePx: Float,
    smallSwipeVelocityPx: Float,
    fastSwipeVelocityPx: Float,
) {
    val state = scrollBehavior.state
    val spec = scrollBehavior.snapAnimationSpec
    val target = if (scrollBehavior is HideOnScrollTopAppBarBehavior) {
        resolveDirectionalThreeStateTarget(
            offset = state.heightOffset,
            collapseLimit = scrollBehavior.collapseOffsetLimit,
            totalLimit = state.heightOffsetLimit,
            startOffset = startOffset,
            velocity = velocity,
            directionHint = directionHint,
            allowExpand = scrollBehavior.canExpandNow(),
            smallSwipeDistancePx = smallSwipeDistancePx,
            smallSwipeVelocityPx = smallSwipeVelocityPx,
            fastSwipeVelocityPx = fastSwipeVelocityPx,
        )
    } else {
        resolveDirectionalTwoStateTarget(
            offset = state.heightOffset,
            limit = state.heightOffsetLimit,
            startOffset = startOffset,
            velocity = velocity,
            directionHint = directionHint,
            smallSwipeDistancePx = smallSwipeDistancePx,
            smallSwipeVelocityPx = smallSwipeVelocityPx,
        )
    } ?: return

    if (spec == null) {
        state.heightOffset = target
        return
    }
    val alignedVelocity = if ((target - state.heightOffset) * velocity > 0f) velocity else 0f
    AnimationState(
        initialValue = state.heightOffset,
        initialVelocity = alignedVelocity,
    ).animateTo(
        targetValue = target,
        animationSpec = spec,
    ) {
        state.heightOffset = value
    }
}

internal fun resolveDirectionalTwoStateTarget(
    offset: Float,
    limit: Float,
    startOffset: Float,
    velocity: Float,
    directionHint: Int,
    smallSwipeDistancePx: Float,
    smallSwipeVelocityPx: Float,
): Float? {
    if (limit >= 0f) return null
    if (offset >= -0.5f || offset <= limit + 0.5f) return null
    val netDelta = offset - startOffset
    val direction = when {
        abs(velocity) >= smallSwipeVelocityPx -> if (velocity > 0f) 1 else -1
        abs(netDelta) >= smallSwipeDistancePx -> if (netDelta > 0f) 1 else -1
        directionHint != 0 && abs(netDelta) >= smallSwipeDistancePx * 0.6f -> directionHint
        else -> 0
    }
    return when {
        direction > 0 -> 0f
        direction < 0 -> limit
        else -> if ((offset / limit) < 0.5f) 0f else limit
    }
}

private fun resolveDirectionalThreeStateTarget(
    offset: Float,
    collapseLimit: Float,
    totalLimit: Float,
    startOffset: Float,
    velocity: Float,
    directionHint: Int,
    allowExpand: Boolean,
    smallSwipeDistancePx: Float,
    smallSwipeVelocityPx: Float,
    fastSwipeVelocityPx: Float,
): Float? {
    if (totalLimit >= 0f) return null
    val upperLimit = if (allowExpand) 0f else collapseLimit.coerceAtLeast(totalLimit)
    val atExpanded = allowExpand && abs(offset) < 0.5f
    val atCollapsed = abs(offset - collapseLimit) < 0.5f
    val atHidden = abs(offset - totalLimit) < 0.5f
    if (atExpanded || atCollapsed || atHidden) return null

    val netDelta = offset - startOffset
    val direction = when {
        abs(velocity) >= smallSwipeVelocityPx -> if (velocity > 0f) 1 else -1
        abs(netDelta) >= smallSwipeDistancePx -> if (netDelta > 0f) 1 else -1
        directionHint != 0 && abs(netDelta) >= smallSwipeDistancePx * 0.6f -> directionHint
        else -> 0
    }
    if (direction == 0) {
        return threeStateSnapTarget(offset, collapseLimit, totalLimit, allowExpand)
    }
    return if (direction < 0) {
        val hideRange = (collapseLimit - totalLimit).coerceAtLeast(1f)
        val crossedIntoHide = offset < collapseLimit - hideRange * 0.2f
        val startedCollapsed = startOffset <= collapseLimit + 1f
        val fastUp = velocity <= -fastSwipeVelocityPx
        if (startedCollapsed || crossedIntoHide || fastUp) totalLimit else collapseLimit
    } else if (!allowExpand) {
        collapseLimit
    } else {
        val startedExpandedOrCollapsed = startOffset >= collapseLimit - 1f
        val crossedIntoExpand = offset > collapseLimit + 1f
        val fastDown = velocity >= fastSwipeVelocityPx
        if (startedExpandedOrCollapsed || crossedIntoExpand || fastDown) upperLimit else collapseLimit
    }
}

private fun isAtTopBarAnchor(
    behavior: TopAppBarScrollBehavior,
    offset: Float,
    limit: Float,
): Boolean {
    if (limit >= 0f) return true
    if (behavior is HideOnScrollTopAppBarBehavior) {
        val allowExpand = behavior.canExpandNow()
        val atExpanded = allowExpand && abs(offset) < 0.5f
        val atCollapsed = abs(offset - behavior.collapseOffsetLimit) < 0.5f
        val atHidden = abs(offset - limit) < 0.5f
        return atExpanded || atCollapsed || atHidden
    }
    return offset >= -0.5f || offset <= limit + 0.5f
}

private fun resolveIdleSnapTarget(
    behavior: TopAppBarScrollBehavior,
    offset: Float,
    limit: Float,
    anchorOffset: Float,
    directionHint: Int,
    smallSwipeDistancePx: Float,
): Float? {
    if (behavior is HideOnScrollTopAppBarBehavior) {
        return resolveDirectionalThreeStateTarget(
            offset = offset,
            collapseLimit = behavior.collapseOffsetLimit,
            totalLimit = limit,
            startOffset = anchorOffset,
            velocity = 0f,
            directionHint = directionHint,
            allowExpand = behavior.canExpandNow(),
            smallSwipeDistancePx = smallSwipeDistancePx,
            smallSwipeVelocityPx = Float.MAX_VALUE,
            fastSwipeVelocityPx = Float.MAX_VALUE,
        )
    }
    return resolveDirectionalTwoStateTarget(
        offset = offset,
        limit = limit,
        startOffset = anchorOffset,
        velocity = 0f,
        directionHint = directionHint,
        smallSwipeDistancePx = smallSwipeDistancePx,
        smallSwipeVelocityPx = Float.MAX_VALUE,
    )
}

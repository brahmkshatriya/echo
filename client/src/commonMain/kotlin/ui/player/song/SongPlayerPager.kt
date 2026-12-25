package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.pageDown
import androidx.compose.ui.semantics.pageUp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarHeight
import dev.brahmkshatriya.echo.app.ui.player.playerScrollFade
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Keep scrolling toward the list that reveals chrome, including its wheel tail, out of pager movement. */
private class PagerChromeRevealScroll {
    private var lastInput: TimeMark? = null
    val active: Boolean get() = lastInput?.elapsedNow()?.let { it < 180.milliseconds } == true

    fun consume(delta: Float, collapsed: Boolean, expand: () -> Unit): Boolean {
        // Positive pager deltas move from the hero toward the LazyList.
        // Scrolling back toward the hero must not reveal the chrome.
        if (delta <= 0f || (!collapsed && !active)) return false
        lastInput = TimeSource.Monotonic.markNow()
        if (collapsed) expand()
        return true
    }
}

/** Scroll only the hero's height, keeping the middle item visible at both snap positions. */
@Stable
internal class SongPlayerPagerState(initialProgress: Float = 0f) : ScrollableState {
    var heroHeightPx by mutableFloatStateOf(1f)
        private set
    var offset by mutableFloatStateOf(initialProgress.coerceIn(0f, 1f))
        private set
    private var animatedVisualOffset by mutableFloatStateOf(Float.NaN)
    private var backVisualOffset by mutableFloatStateOf(Float.NaN)
    private var scrollAnimation: Job? = null
    private var animationToken = 0L
    var isSnapping by mutableStateOf(false)
        private set
    var isCaptureAnimating by mutableStateOf(false)
        private set
    val visualOffset: Float
        get() = when {
            !backVisualOffset.isNaN() -> backVisualOffset
            !animatedVisualOffset.isNaN() -> animatedVisualOffset
            else -> offset
        }
    val visualProgress: Float get() = (visualOffset / heroHeightPx).coerceIn(0f, 1f)
    var queueOriginProgress by mutableFloatStateOf(0f)
        private set

    fun resetForQueue() {
        queueOriginProgress = visualProgress
        requestProgress(0f)
    }

    fun previewBackScroll(offset: Float) {
        backVisualOffset = offset
    }

    fun clearBackScroll() {
        backVisualOffset = Float.NaN
    }

    val progress: Float get() = (offset / heroHeightPx).coerceIn(0f, 1f)
    private val scrollState = ScrollableState { delta ->
        val previous = offset
        offset = (offset + delta).coerceIn(0f, heroHeightPx)
        offset - previous
    }

    fun updateHeroHeight(height: Float) {
        val newHeight = height.coerceAtLeast(1f)
        if (newHeight == heroHeightPx) return
        val previousProgress = progress
        heroHeightPx = newHeight
        offset = previousProgress * newHeight
    }

    override val isScrollInProgress: Boolean get() = scrollState.isScrollInProgress
    override val canScrollForward: Boolean get() = visualOffset < heroHeightPx
    override val canScrollBackward: Boolean get() = visualOffset > 0f
    override suspend fun scroll(
        scrollPriority: MutatePriority,
        block: suspend ScrollScope.() -> Unit,
    ) = scrollState.scroll(scrollPriority, block)

    private fun interruptAnimation() {
        val animation = scrollAnimation ?: return
        animationToken++
        // Nested scrolling and wheel deltas bypass scroll's mutation lock.
        // Transfer the visible spring position before applying their delta.
        offset = visualOffset.coerceIn(0f, heroHeightPx)
        animatedVisualOffset = Float.NaN
        scrollAnimation = null
        isSnapping = false
        isCaptureAnimating = false
        animation.cancel()
    }

    override fun dispatchRawDelta(delta: Float): Float {
        interruptAnimation()
        return scrollState.dispatchRawDelta(delta)
    }

    suspend fun animateTo(progress: Float, animationSpec: AnimationSpec<Float>) {
        scroll { animateWithinScroll(this, progress, animationSpec) }
    }

    suspend fun animateWithinScroll(
        scrollScope: ScrollScope,
        progress: Float,
        animationSpec: AnimationSpec<Float>,
        initialVelocity: Float = 0f,
    ) {
        val token = ++animationToken
        val visualStart = visualOffset
        val target = progress.coerceIn(0f, 1f) * heroHeightPx
        animatedVisualOffset = visualStart
        isSnapping = true
        isCaptureAnimating = true
        try {
            coroutineScope {
                scrollAnimation = coroutineContext[Job]
                launch {
                    try {
                        // Child-input capture ends with this non-spring animation.
                        animate(
                            initialValue = offset,
                            targetValue = target,
                            animationSpec = tween(250, easing = FastOutSlowInEasing),
                        ) { value, _ -> scrollScope.scrollBy(value - offset) }
                    } finally {
                        if (animationToken == token) {
                            isCaptureAnimating = false
                        }
                    }
                }
                animate(
                    initialValue = visualStart,
                    targetValue = target,
                    initialVelocity = initialVelocity,
                    animationSpec = animationSpec,
                ) { value, _ -> animatedVisualOffset = value }
            }
        } catch (cancelled: CancellationException) {
            if (animationToken == token) {
                offset = visualOffset.coerceIn(0f, heroHeightPx)
            }
            throw cancelled
        } finally {
            if (animationToken == token) {
                scrollAnimation = null
                animatedVisualOffset = Float.NaN
                isSnapping = false
                isCaptureAnimating = false
            }
        }
    }

    suspend fun scrollTo(progress: Float) {
        scroll { scrollBy(progress.coerceIn(0f, 1f) * heroHeightPx - offset) }
    }

    fun requestProgress(progress: Float) {
        interruptAnimation()
        scrollState.dispatchRawDelta(progress.coerceIn(0f, 1f) * heroHeightPx - offset)
    }

    fun snapProgress(velocity: Float): Float = when {
        velocity > 0f -> 1f
        velocity < 0f -> 0f
        visualProgress >= 0.125f -> 1f
        else -> 0f
    }

    companion object {
        val Saver = Saver<SongPlayerPagerState, Float>(
            save = { it.progress },
            restore = { SongPlayerPagerState(it) },
        )
    }
}

@Composable
internal fun rememberSongPlayerPagerState(): SongPlayerPagerState =
    rememberSaveable(saver = SongPlayerPagerState.Saver) { SongPlayerPagerState() }

/** Scrolls between the hero and the list. The bar can stick above the list or scroll off. */
@Composable
internal fun SongPlayerPager(
    state: SongPlayerPagerState,
    listState: LazyListState,
    topPadding: Dp,
    bottomPadding: Dp,
    enabled: Boolean,
    chromeCollapsed: Boolean,
    onExpandChrome: () -> Unit,
    modifier: Modifier = Modifier,
    hero: @Composable () -> Unit,
    bar: @Composable () -> Unit,
    barScrollsWithHero: Boolean,
    list: @Composable () -> Unit,
) {
    val bottomInsetPx = with(LocalDensity.current) { bottomPadding.roundToPx() }
    val sheet = LocalPlayerSheet.current
    val listInViewport = remember(sheet, state, bottomInsetPx) {
        derivedStateOf {
            sheet == null || sheet.offsetState.value < state.visualOffset.roundToInt() + bottomInsetPx
        }
    }
    // At rest the list starts at height - bottomInset, so even an unscrolled
    // song exposes part of it when the bottom window inset is nonzero.
    val listVisible by remember(state, bottomInsetPx, chromeCollapsed) {
        derivedStateOf {
            !chromeCollapsed && state.visualOffset.roundToInt() + bottomInsetPx > 0
        }
    }
    val listAlpha = animateFloatAsState(
        if (listVisible) 1f else 0f,
        motionScheme.defaultEffectsSpec(),
        label = "Player list visibility",
    )
    var listMounted by remember { mutableStateOf(false) }
    LaunchedEffect(listVisible) { if (listVisible) listMounted = true }
    val scope = rememberCoroutineScope()
    val currentChromeCollapsed by rememberUpdatedState(chromeCollapsed)
    val currentOnExpandChrome by rememberUpdatedState(onExpandChrome)
    val animationSpec = motionScheme.defaultSpatialSpec<Float>()
    val chromeRevealScroll = remember(state) { PagerChromeRevealScroll() }
    val pagerInputState = remember(state) {
        object : ScrollableState by state {
            // Capture touch-down only for the non-spring animation's duration,
            // then let child controls receive taps while the visual spring settles.
            override val isScrollInProgress: Boolean
                get() = state.isScrollInProgress && (!state.isSnapping || state.isCaptureAnimating)

            override val canScrollForward: Boolean
                get() = currentChromeCollapsed || chromeRevealScroll.active || state.canScrollForward
            override val canScrollBackward: Boolean
                get() = state.canScrollBackward

            override fun dispatchRawDelta(delta: Float): Float =
                if (chromeRevealScroll.consume(
                        delta,
                        currentChromeCollapsed,
                        currentOnExpandChrome
                    )
                ) delta
                else state.dispatchRawDelta(delta)

            override suspend fun scroll(
                scrollPriority: MutatePriority,
                block: suspend ScrollScope.() -> Unit,
            ) = state.scroll(scrollPriority) {
                val pagerScope = this
                var revealingChrome = false
                block(object : ScrollScope {
                    override fun scrollBy(pixels: Float): Float {
                        if (chromeRevealScroll.consume(
                                pixels,
                                currentChromeCollapsed,
                                currentOnExpandChrome
                            )
                        ) {
                            revealingChrome = true
                        }
                        if (revealingChrome && pixels > 0f) return pixels
                        return pagerScope.scrollBy(pixels)
                    }
                })
            }
        }
    }
    val flingBehavior = remember(state, animationSpec) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                if (chromeRevealScroll.active && initialVelocity > 0f) return 0f
                val target = state.snapProgress(initialVelocity) * state.heroHeightPx
                if (target == state.offset) return initialVelocity
                state.animateWithinScroll(
                    scrollScope = this,
                    progress = state.snapProgress(initialVelocity),
                    animationSpec = animationSpec,
                    initialVelocity = initialVelocity,
                )
                return 0f
            }
        }
    }
    val listConnection = remember(state, listState, enabled, animationSpec) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!enabled || source != NestedScrollSource.UserInput ||
                    state.visualProgress <= 0f || state.visualProgress >= 1f
                ) return Offset.Zero
                // Finish moving the three items before allowing the inner list to scroll.
                return Offset(0f, -pagerInputState.dispatchRawDelta(-available.y))
            }

            override fun onPostScroll(
                @Suppress("unused", "RedundantSuppression") consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!enabled) return Offset.Zero
                // Keep a list fling from carrying over into a page change at its boundary.
                if (source != NestedScrollSource.UserInput) return Offset(0f, available.y)
                return Offset(0f, -pagerInputState.dispatchRawDelta(-available.y))
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!enabled) return Velocity.Zero
                if (chromeRevealScroll.active && available.y < 0f)
                    return Velocity(0f, available.y)
                if ((state.visualProgress > 0f && state.visualProgress < 1f) ||
                    (state.visualProgress == 1f && available.y > 0f && !listState.canScrollBackward)
                ) {
                    state.animateTo(state.snapProgress(-available.y), animationSpec)
                    return Velocity(0f, available.y)
                }
                return Velocity.Zero
            }
        }
    }
    var wheelGeneration by remember { mutableIntStateOf(0) }
    var wheelDirection by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(wheelGeneration, enabled) {
        if (wheelGeneration == 0 || !enabled) return@LaunchedEffect
        delay(180.milliseconds)
        snapshotFlow { state.isScrollInProgress || listState.isScrollInProgress }.first { !it }
        if (state.visualProgress > 0f && state.visualProgress < 1f) {
            state.animateTo(state.snapProgress(wheelDirection), animationSpec)
        }
    }
    Layout(
        modifier = modifier
            .scrollable(
                state = pagerInputState,
                orientation = Orientation.Vertical,
                reverseDirection = true,
                enabled = enabled,
                flingBehavior = flingBehavior,
            )
            .nestedScroll(listConnection)
            .semantics {
                verticalScrollAxisRange = ScrollAxisRange(
                    value = { state.offset },
                    maxValue = { state.heroHeightPx },
                )
                if (enabled) {
                    pageUp {
                        scope.launch { state.animateTo(0f, animationSpec) }
                        true
                    }
                    pageDown {
                        scope.launch { state.animateTo(1f, animationSpec) }
                        true
                    }
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Scroll ||
                            event.changes.any { it.isConsumed }
                        ) continue
                        val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                        if (delta != 0f) {
                            wheelDirection = delta
                            wheelGeneration++
                        }
                    }
                }
            },
        content = {
            Box { hero() }
            Box { bar() }
            Box(
                Modifier.playerScrollFade { listAlpha.value }
                    .then(if (listVisible) Modifier else Modifier.clearAndSetSemantics {}
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                                }
                            }
                        })
            ) {
                if (listVisible || listMounted) list()
            }
        },
    ) { items, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val topPaddingPx = topPadding.roundToPx().coerceIn(0, height)
        val bottomPaddingPx = bottomPadding.roundToPx().coerceIn(0, height - topPaddingPx)
        val barHeight =
            playerBottomBarHeight.roundToPx().coerceAtMost(height - topPaddingPx - bottomPaddingPx)
        val heroHeight = (height - topPaddingPx - bottomPaddingPx - barHeight).coerceAtLeast(0)
        val stickyBarHeight = if (barScrollsWithHero) 0 else barHeight
        val listHeight = (height - topPaddingPx - stickyBarHeight).coerceAtLeast(0)

        val heroItem = items[0].measure(Constraints.fixed(width, heroHeight))
        val barItem = items[1].measure(Constraints.fixed(width, barHeight))
        val listItem = items[2].measure(Constraints.fixed(width, listHeight))
        layout(width, height) {
            val scroll = state.visualOffset.roundToInt()
            heroItem.placeRelative(0, topPaddingPx - scroll)
            barItem.placeRelative(0, topPaddingPx + heroHeight - scroll)
            // Retain the list while the entire viewport is below the screen. This avoids
            // placing the sticky header and all its rows for every frame of sheet movement.
            if (listInViewport.value) {
                listItem.placeRelative(0, topPaddingPx + heroHeight + barHeight - scroll)
            }
        }
    }
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.SearchBarScrollBehavior
import androidx.compose.material3.SearchBarScrollState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Velocity
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.SavedHeaderState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt

private const val COLLAPSED_OFFSET_TOLERANCE_PX = 0.75f
private const val VALID_OFFSET_LIMIT_FLOOR = -1_000_000f

internal fun isTopBarOffsetCollapsed(heightOffset: Float, collapseRangePx: Float): Boolean =
    collapseRangePx <= 0f || -heightOffset >= collapseRangePx - COLLAPSED_OFFSET_TOLERANCE_PX

internal fun syncScaledTopAppBarScrollLimits(
    scrollBehavior: TopAppBarScrollBehavior?,
    isHideOnScroll: Boolean,
    collapseRange: Float,
    totalRange: Float,
) {
    val behavior = scrollBehavior ?: return
    val state = behavior.state
    val prevLimit = state.heightOffsetLimit
    val prevCollapseLimit = if (behavior is HideOnScrollTopAppBarBehavior) {
        behavior.collapseOffsetLimit
    } else {
        prevLimit
    }
    val prevOffset = state.heightOffset
    val wasAtCollapsed = prevCollapseLimit < 0f && abs(prevOffset - prevCollapseLimit) < COLLAPSED_OFFSET_TOLERANCE_PX
    val wasAtHidden = isHideOnScroll && prevLimit < 0f && abs(prevOffset - prevLimit) < COLLAPSED_OFFSET_TOLERANCE_PX

    val nextCollapseLimit = -collapseRange
    val nextLimit = -totalRange
    if (behavior is HideOnScrollTopAppBarBehavior && behavior.collapseOffsetLimit != nextCollapseLimit) {
        behavior.collapseOffsetLimit = nextCollapseLimit
    }
    if (state.heightOffsetLimit != nextLimit) {
        state.heightOffsetLimit = nextLimit
    }
    val targetOffset = when {
        wasAtHidden -> nextLimit
        wasAtCollapsed -> nextCollapseLimit
        else -> prevOffset.coerceIn(nextLimit, 0f)
    }
    if (state.heightOffset != targetOffset) {
        state.heightOffset = targetOffset
    }
}

val TopAppBarScrollBehavior.hiddenFraction: Float
    get() = (this as? HideOnScrollTopAppBarBehavior)?.computeHiddenFraction() ?: 0f

internal val SearchBarScrollState.hiddenFraction: Float
    get() = if (scrollOffsetLimit < 0f) (scrollOffset / scrollOffsetLimit).coerceIn(0f, 1f) else 0f

val TopAppBarScrollBehavior.effectiveCollapsedFraction: Float
    get() = if (this is HideOnScrollTopAppBarBehavior) {
        if (collapseOffsetLimit >= 0f) 0f
        else (state.heightOffset / collapseOffsetLimit).coerceIn(0f, 1f)
    } else {
        state.collapsedFraction
    }

@Composable
internal fun rememberResponsiveTopAppBarScrollBehavior(
    listState: LazyListState,
    state: TopAppBarState = rememberTopAppBarState(),
    hideWhenCompact: Boolean = isCompactListWindow(),
    reverseLayout: Boolean = false,
    canScrollExtra: () -> Boolean = { true },
    persistKey: String? = null,
): TopAppBarScrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
    listStateProvider = remember(listState) { { listState } },
    state = state,
    hideWhenCompact = hideWhenCompact,
    reverseLayout = reverseLayout,
    canScrollExtra = canScrollExtra,
    persistKey = persistKey,
)

@Composable
internal fun rememberResponsiveTopAppBarScrollBehavior(
    listStateProvider: () -> LazyListState?,
    state: TopAppBarState = rememberTopAppBarState(),
    hideWhenCompact: Boolean = isCompactListWindow(),
    reverseLayout: Boolean = false,
    canScrollExtra: () -> Boolean = { true },
    persistKey: String? = null,
): TopAppBarScrollBehavior {
    val canScroll = remember(listStateProvider, state, canScrollExtra) {
        {
            val listState = listStateProvider()
            canScrollExtra() &&
                (listState?.canScrollForward == true ||
                    listState?.canScrollBackward == true ||
                    state.heightOffset < 0f)
        }
    }
    val canCollapse = remember(listStateProvider) {
        {
            val listState = listStateProvider()
            listState?.canScrollForward == true || listState?.canScrollBackward == true
        }
    }
    val canExpand = remember(listStateProvider, reverseLayout) {
        {
            val listState = listStateProvider()
            listState == null ||
                if (reverseLayout) !listState.canScrollForward else !listState.canScrollBackward
        }
    }
    val behavior = if (hideWhenCompact) {
        rememberHideOnScrollTopAppBarBehavior(
            state = state,
            canScroll = canScroll,
            canCollapse = canCollapse,
            canExpand = canExpand,
        )
    } else {
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior(
            state = state,
            canScroll = canScroll,
        )
    }
    PersistTopAppBarStateEffect(key = persistKey, scrollBehavior = behavior)
    return behavior
}

@Composable
internal fun PersistTopAppBarStateEffect(
    key: String?,
    scrollBehavior: TopAppBarScrollBehavior,
) {
    val store = LocalUiSessionStore.current
    if (store == null || key.isNullOrBlank()) return
    val saved = remember(store, key) { store.headerState(key) }
    var restored by remember(store, key, saved) {
        mutableStateOf(saved == null || !saved.hasCollapseOrHide())
    }

    LaunchedEffect(key, scrollBehavior, saved) {
        if (restored || saved == null) return@LaunchedEffect
        snapshotFlow {
            val limit = scrollBehavior.state.heightOffsetLimit
            val collapseLimit = (scrollBehavior as? HideOnScrollTopAppBarBehavior)?.collapseOffsetLimit ?: limit
            limit to collapseLimit
        }.first { [limit, collapseLimit] ->
            limit < 0f && limit > VALID_OFFSET_LIMIT_FLOOR &&
                collapseLimit < 0f && collapseLimit > VALID_OFFSET_LIMIT_FLOOR
        }
        applySavedHeaderState(scrollBehavior, saved)
        restored = true
    }

    LaunchedEffect(key, scrollBehavior, store, restored) {
        if (!restored) return@LaunchedEffect
        snapshotFlow { captureHeaderState(scrollBehavior) }
            .distinctUntilChanged()
            .collect { headerState ->
                if (headerState != null) {
                    store.updateHeaderState(key, headerState)
                }
            }
    }
}

@Composable
internal fun PersistSearchBarScrollStateEffect(
    key: String?,
    scrollState: SearchBarScrollState,
) {
    val store = LocalUiSessionStore.current
    if (store == null || key.isNullOrBlank()) return
    val storageKey = "searchbar:$key"
    val saved = remember(store, storageKey) { store.headerState(storageKey) }
    var restored by remember(store, storageKey, saved) {
        mutableStateOf(saved == null || saved.collapseFraction <= 0.005f)
    }

    LaunchedEffect(storageKey, scrollState, saved) {
        if (restored || saved == null) return@LaunchedEffect
        val limit = snapshotFlow { scrollState.scrollOffsetLimit }
            .first { it < 0f && it > VALID_OFFSET_LIMIT_FLOOR }
        scrollState.scrollOffset = (limit * saved.collapseFraction.coerceIn(0f, 1f)).coerceIn(limit, 0f)
        restored = true
    }

    LaunchedEffect(storageKey, scrollState, store, restored) {
        if (!restored) return@LaunchedEffect
        snapshotFlow {
            val limit = scrollState.scrollOffsetLimit
            if (limit >= 0f || limit <= VALID_OFFSET_LIMIT_FLOOR) null
            else SavedHeaderState(collapseFraction = scrollState.hiddenFraction)
        }
            .distinctUntilChanged()
            .collect { headerState ->
                if (headerState != null) {
                    store.updateHeaderState(storageKey, headerState)
                }
            }
    }
}

private fun applySavedHeaderState(
    scrollBehavior: TopAppBarScrollBehavior,
    saved: SavedHeaderState,
) {
    val state = scrollBehavior.state
    val totalLimit = state.heightOffsetLimit
    val targetOffset = if (scrollBehavior is HideOnScrollTopAppBarBehavior) {
        val collapseLimit = scrollBehavior.collapseOffsetLimit
        if (saved.hideFraction > 0.005f && totalLimit < collapseLimit) {
            collapseLimit - (collapseLimit - totalLimit) * saved.hideFraction.coerceIn(0f, 1f)
        } else {
            collapseLimit * saved.collapseFraction.coerceIn(0f, 1f)
        }
    } else {
        totalLimit * saved.collapseFraction.coerceIn(0f, 1f)
    }
    state.heightOffset = targetOffset.coerceIn(totalLimit, 0f)
    state.contentOffset = saved.contentOffset
}

private fun captureHeaderState(scrollBehavior: TopAppBarScrollBehavior): SavedHeaderState? {
    val limit = scrollBehavior.state.heightOffsetLimit
    if (limit >= 0f || limit <= VALID_OFFSET_LIMIT_FLOOR) return null
    val collapse = scrollBehavior.effectiveCollapsedFraction.coerceIn(0f, 1f)
    val hide = scrollBehavior.hiddenFraction.coerceIn(0f, 1f)
    val contentOffset = scrollBehavior.state.contentOffset
    return SavedHeaderState(
        collapseFraction = collapse,
        hideFraction = hide,
        contentOffset = contentOffset,
    )
}

internal fun Modifier.hideWithTopBar(
    scrollBehavior: TopAppBarScrollBehavior,
    enabled: Boolean = true,
): Modifier = if (!enabled) {
    this
} else {
    clipToBounds().layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val hidden = scrollBehavior.hiddenFraction
        val visibleHeight = (placeable.height * (1f - hidden)).roundToInt().coerceAtLeast(0)
        layout(placeable.width, visibleHeight) {
            placeable.placeRelative(0, visibleHeight - placeable.height)
        }
    }
}

/**
 * Scroll behavior for [ScaledTopAppBar] with `hideOnScroll = true`:
 * - Swiping up collapses the expanded header to compact height and then hides it completely.
 * - Swiping down mid-list reveals only the compact collapsed bar without expanding it.
 * - Expanding back to full height happens only once scrolling reaches the top of the list.
 */
@Composable
fun rememberHideOnScrollTopAppBarBehavior(
    state: TopAppBarState = rememberTopAppBarState(),
    canScroll: () -> Boolean = { true },
    canCollapse: () -> Boolean = { true },
    canExpand: () -> Boolean = { true },
    snapAnimationSpec: AnimationSpec<Float>? = TopAppBarDefaults.snapAnimationSpec,
    flingAnimationSpec: DecayAnimationSpec<Float>? = TopAppBarDefaults.flingAnimationSpec,
    persistKey: String? = null,
): HideOnScrollTopAppBarBehavior {
    val behavior = remember(state, canScroll, canCollapse, canExpand, snapAnimationSpec, flingAnimationSpec) {
        HideOnScrollTopAppBarBehavior(
            state = state,
            snapAnimationSpec = snapAnimationSpec,
            flingAnimationSpec = flingAnimationSpec,
            canScroll = canScroll,
            canCollapse = canCollapse,
            canExpand = canExpand,
        )
    }
    PersistTopAppBarStateEffect(key = persistKey, scrollBehavior = behavior)
    return behavior
}

@Stable
class HideOnScrollTopAppBarBehavior(
    override val state: TopAppBarState,
    override val snapAnimationSpec: AnimationSpec<Float>?,
    override val flingAnimationSpec: DecayAnimationSpec<Float>?,
    private val canScroll: () -> Boolean = { true },
    private val canCollapse: () -> Boolean = { true },
    private val canExpand: () -> Boolean = { true },
) : TopAppBarScrollBehavior {
    override val isPinned: Boolean = false
    internal var collapseOffsetLimit by mutableFloatStateOf(0f)

    /** Progress from `0f` (expanded or collapsed compact row) to `1f` (completely hidden). */
    internal fun computeHiddenFraction(): Float {
        val hideRange = collapseOffsetLimit - state.heightOffsetLimit
        if (hideRange <= 0f) return 0f
        return ((collapseOffsetLimit - state.heightOffset) / hideRange).coerceIn(0f, 1f)
    }

    internal fun canScrollNow(): Boolean = canScroll()

    internal fun canCollapseNow(): Boolean = canCollapse()

    internal fun canExpandNow(): Boolean = canExpand()

    internal fun clampOffsetForDrag(target: Float): Float {
        val maxOffset = if (canExpand()) 0f else collapseOffsetLimit
        val current = state.heightOffset
        val minOffset =
            if (current < -0.5f || canCollapse()) state.heightOffsetLimit else current.coerceAtMost(0f)
        return target.coerceIn(minOffset, maxOffset)
    }

    override var nestedScrollConnection: NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!canScroll()) return Offset.Zero
                val prev = state.heightOffset
                if (available.y < 0f) {
                    if (prev >= -0.5f && !canCollapse()) return Offset.Zero
                    state.heightOffset = prev + available.y
                    val consumed = state.heightOffset - prev
                    return if (consumed != 0f) Offset(0f, consumed) else Offset.Zero
                }
                if (available.y > 0f && prev < collapseOffsetLimit) {
                    val next = (prev + available.y).coerceAtMost(collapseOffsetLimit)
                    state.heightOffset = next
                    val consumed = state.heightOffset - prev
                    return if (consumed != 0f) Offset(0f, consumed) else Offset.Zero
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!canScroll()) return Offset.Zero
                state.contentOffset += consumed.y
                if (available.y > 0f) {
                    val prev = state.heightOffset
                    state.heightOffset = (prev + available.y).coerceAtMost(0f)
                    val used = state.heightOffset - prev
                    return if (used != 0f) Offset(0f, used) else Offset.Zero
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (available.y > 0f) {
                    state.contentOffset = 0f
                }
                val superConsumed = super.onPostFling(consumed, available)
                val allowExpand = available.y > 0f || canExpand()
                return superConsumed +
                    settleThreeStateTopAppBar(
                        state = state,
                        collapseOffsetLimit = collapseOffsetLimit,
                        velocity = available.y,
                        flingAnimationSpec = flingAnimationSpec,
                        snapAnimationSpec = snapAnimationSpec,
                        allowExpand = allowExpand,
                    )
            }
        }
}

internal fun threeStateSnapTarget(
    offset: Float,
    collapseLimit: Float,
    totalLimit: Float,
    allowExpand: Boolean,
): Float? {
    if (totalLimit >= 0f) return null
    val atExpanded = abs(offset) < 0.5f
    val atCollapsed = abs(offset - collapseLimit) < 0.5f
    val atHidden = abs(offset - totalLimit) < 0.5f
    if (atExpanded || atCollapsed || atHidden) return null
    return if (offset > collapseLimit) {
        if (!allowExpand) collapseLimit
        else if (offset > collapseLimit / 2f) 0f else collapseLimit
    } else {
        val hideMidpoint = (collapseLimit + totalLimit) / 2f
        if (offset > hideMidpoint) collapseLimit else totalLimit
    }
}

internal suspend fun settleThreeStateTopAppBar(
    state: TopAppBarState,
    collapseOffsetLimit: Float,
    velocity: Float,
    flingAnimationSpec: DecayAnimationSpec<Float>?,
    snapAnimationSpec: AnimationSpec<Float>?,
    allowExpand: Boolean,
): Velocity {
    val totalLimit = state.heightOffsetLimit
    if (totalLimit >= 0f) return Velocity.Zero
    val upperLimit = if (allowExpand) 0f else collapseOffsetLimit.coerceAtLeast(totalLimit)
    val initialTarget = threeStateSnapTarget(state.heightOffset, collapseOffsetLimit, totalLimit, allowExpand)
    if (initialTarget == null && abs(velocity) <= 1f) return Velocity.Zero
    if (velocity > 0f && state.heightOffset >= upperLimit - 0.5f) return Velocity.Zero
    if (velocity < 0f && state.heightOffset <= totalLimit + 0.5f) return Velocity.Zero

    var remainingVelocity = velocity
    if (flingAnimationSpec != null && abs(velocity) > 1f) {
        var lastValue = 0f
        AnimationState(initialValue = 0f, initialVelocity = velocity).animateDecay(
            flingAnimationSpec,
        ) {
            val delta = value - lastValue
            val initialHeightOffset = state.heightOffset
            state.heightOffset = (initialHeightOffset + delta).coerceIn(totalLimit, upperLimit)
            val consumed = state.heightOffset - initialHeightOffset
            lastValue = value
            remainingVelocity = this.velocity
            if (abs(delta - consumed) > 0.5f) cancelAnimation()
        }
    }

    val snapTarget = threeStateSnapTarget(state.heightOffset, collapseOffsetLimit, totalLimit, allowExpand)
    if (snapAnimationSpec != null && snapTarget != null) {
        AnimationState(initialValue = state.heightOffset).animateTo(
            targetValue = snapTarget,
            animationSpec = snapAnimationSpec,
        ) {
            state.heightOffset = value
        }
    }

    return Velocity(0f, remainingVelocity)
}

/**
 * Coordinates a collapsing/hiding [topBarBehavior] stacked above a [searchBarBehavior]:
 * - Swiping up collapses and hides the top bar first, then hides the search bar.
 * - Swiping down reveals the search bar first, then reveals the collapsed top bar,
 *   and expands the top bar once the list reaches the top.
 */
@Composable
internal fun rememberTopBarAndSearchBarNestedScrollConnection(
    topBarBehavior: TopAppBarScrollBehavior,
    searchBarBehavior: SearchBarScrollBehavior?,
): NestedScrollConnection = remember(topBarBehavior, searchBarBehavior) {
    if (searchBarBehavior == null) {
        topBarBehavior.nestedScrollConnection
    } else {
        TopBarAndSearchBarNestedScrollConnection(
            topBarBehavior = topBarBehavior,
            searchBarBehavior = searchBarBehavior,
        )
    }
}

private class TopBarAndSearchBarNestedScrollConnection(
    private val topBarBehavior: TopAppBarScrollBehavior,
    private val searchBarBehavior: SearchBarScrollBehavior,
) : NestedScrollConnection {

    private fun consumeSearchBarPreScroll(
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        val searchState = searchBarBehavior.scrollState
        val prev = searchState.scrollOffset
        searchBarBehavior.nestedScrollConnection.onPreScroll(available, source)
        val consumedY = searchState.scrollOffset - prev
        return if (consumedY != 0f) Offset(0f, consumedY) else Offset.Zero
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y < 0f) {
            val topConsumed = topBarBehavior.nestedScrollConnection.onPreScroll(available, source)
            val remaining = available - topConsumed
            if (remaining.y >= 0f) return topConsumed
            val searchConsumed = consumeSearchBarPreScroll(remaining, source)
            return topConsumed + searchConsumed
        }
        if (available.y > 0f) {
            val searchConsumed = consumeSearchBarPreScroll(available, source)
            val remaining = available - searchConsumed
            if (remaining.y <= 0f) return searchConsumed
            val topConsumed = topBarBehavior.nestedScrollConnection.onPreScroll(remaining, source)
            return searchConsumed + topConsumed
        }
        return Offset.Zero
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        val searchConsumed = searchBarBehavior.nestedScrollConnection.onPostScroll(
            consumed = consumed,
            available = available,
            source = source,
        )
        val topConsumed = topBarBehavior.nestedScrollConnection.onPostScroll(
            consumed = consumed + searchConsumed,
            available = available - searchConsumed,
            source = source,
        )
        return searchConsumed + topConsumed
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        val searchState = searchBarBehavior.scrollState
        if (available.y >= 0f) {
            val searchWasPartial = searchState.scrollOffsetLimit < 0f &&
                searchState.scrollOffset < -COLLAPSED_OFFSET_TOLERANCE_PX
            val searchResult = searchBarBehavior.nestedScrollConnection.onPostFling(consumed, available)
            val searchVisible = searchState.scrollOffsetLimit >= 0f ||
                searchState.scrollOffset >= -COLLAPSED_OFFSET_TOLERANCE_PX
            if (!searchVisible) return searchResult
            val topAvailable = if (searchWasPartial) searchResult else available
            return topBarBehavior.nestedScrollConnection.onPostFling(consumed, topAvailable)
        }
        val topLimit = topBarBehavior.state.heightOffsetLimit
        val topWasPartial = topLimit < 0f &&
            topBarBehavior.state.heightOffset > topLimit + COLLAPSED_OFFSET_TOLERANCE_PX
        val topResult = topBarBehavior.nestedScrollConnection.onPostFling(consumed, available)
        val topHidden = topLimit >= 0f ||
            topBarBehavior.state.heightOffset <= topLimit + COLLAPSED_OFFSET_TOLERANCE_PX
        if (!topHidden) return topResult
        val searchAvailable = if (topWasPartial) topResult else available
        return searchBarBehavior.nestedScrollConnection.onPostFling(consumed, searchAvailable)
    }
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import kotlin.math.roundToInt

private val MinimumStickyHeaderWindowHeight = 480.dp
private val DefaultListHeaderHeight = 56.dp

@Composable
internal fun isCompactListWindow(): Boolean {
    val height = LocalWindowInfo.current.containerDpSize.height
    return !height.isUnspecified && height < MinimumStickyHeaderWindowHeight
}

/** Keep the sticky slot alive while the header slides out. */
internal class CompactListHeaders(
    private val state: LazyListState,
    behavior: TopAppBarScrollBehavior,
) {
    private val bar = behavior.state
    val pinned by derivedStateOf { bar.collapsedFraction < 1f }
    val scrollModifier = Modifier.nestedScroll(behavior.nestedScrollConnection)
    val measureModifier = Modifier.onSizeChanged {
        if (it.height > 0 && bar.heightOffsetLimit != -it.height.toFloat()) {
            val collapsedFraction = bar.collapsedFraction
            bar.heightOffsetLimit = -it.height.toFloat()
            bar.heightOffset = bar.heightOffsetLimit * collapsedFraction
        }
    }

    fun offset(item: LazyListItemInfo): Int {
        val hiddenFraction = bar.collapsedFraction.coerceIn(0f, 1f)
        if (hiddenFraction == 0f || item.index > state.firstVisibleItemIndex) return 0

        // Stop at the natural position if the header is still partially in view.
        val scrolledAway = if (item.index == state.firstVisibleItemIndex)
            (item.offset + state.firstVisibleItemScrollOffset).coerceAtLeast(0)
        else item.size
        return -minOf(scrolledAway, (hiddenFraction * item.size).roundToInt())
    }
}

@Composable
internal fun rememberCompactListHeaders(
    state: LazyListState,
    compact: Boolean
): CompactListHeaders? {
    if (!compact) return null
    // The list may already be scrolled when its window becomes compact.
    val collapsedOffset = with(LocalDensity.current) { -DefaultListHeaderHeight.toPx() }
    val bar = rememberTopAppBarState(
        initialHeightOffsetLimit = collapsedOffset,
        initialHeightOffset = collapsedOffset,
    )
    val canScroll = remember(state) { { state.canScrollBackward } }
    val behavior = TopAppBarDefaults.enterAlwaysScrollBehavior(bar, canScroll)
    return remember(state, behavior) { CompactListHeaders(state, behavior) }
}

internal fun LazyListScope.listHeader(
    key: Any,
    contentType: Any,
    pinned: Boolean,
    content: @Composable LazyItemScope.() -> Unit,
) {
    if (pinned) stickyHeader(key, contentType) { content() }
    else item(key, contentType, content)
}

/** Fade only the header crossing a viewport edge, on the same clock as its placement. */
fun Modifier.stickyHeaderEdgeMask(
    state: LazyListState,
    key: Any,
    fadeHeight: Dp = 16.dp,
    headerOffset: ((LazyListItemInfo) -> Int)? = null,
): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
    translationY = headerOffset?.let { offset ->
        state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.let(offset)?.toFloat()
    } ?: 0f
}.drawWithCache {
    val fade = fadeHeight.toPx().coerceAtLeast(1f)
    val topMask = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = fade)
    val bottomMask = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = fade)
    onDrawWithContent {
        val layout = state.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.key == key }
        if (item == null) {
            drawContent()
            return@onDrawWithContent
        }
        val layoutTop = if (layout.reverseLayout)
            layout.viewportSize.height - layout.beforeContentPadding - item.offset - item.size
        else layout.beforeContentPadding + item.offset
        val itemTop = layoutTop + (headerOffset?.invoke(item) ?: 0)
        val viewportTop = if (layout.reverseLayout) 0 else layout.beforeContentPadding
        val viewportBottom = layout.viewportSize.height -
                if (layout.reverseLayout) layout.beforeContentPadding else 0
        val top = (viewportTop - itemTop).toFloat().coerceIn(0f, size.height)
        val bottom = (viewportBottom - itemTop).toFloat().coerceIn(top, size.height)
        clipRect(top = top, bottom = bottom) { this@onDrawWithContent.drawContent() }

        // Grow the fade with the clipped portion, avoiding a sudden fade on a pinned header.
        val topFade = minOf(fade, top, bottom - top)
        val bottomFade = minOf(fade, size.height - bottom, bottom - top)
        if (topFade > 0f) withTransform({
            translate(top = top)
            scale(1f, topFade / fade, pivot = Offset.Zero)
        }) {
            drawRect(topMask, size = Size(size.width, fade), blendMode = BlendMode.DstOut)
        }
        if (bottomFade > 0f) withTransform({
            translate(top = bottom - bottomFade)
            scale(1f, bottomFade / fade, pivot = Offset.Zero)
        }) {
            drawRect(bottomMask, size = Size(size.width, fade), blendMode = BlendMode.DstOut)
        }
    }
}

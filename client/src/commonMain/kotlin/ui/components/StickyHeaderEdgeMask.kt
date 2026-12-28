package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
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
    val windowInfo = LocalWindowInfo.current
    return remember(windowInfo) {
        derivedStateOf {
            val height = windowInfo.containerDpSize.height
            !height.isUnspecified && height < MinimumStickyHeaderWindowHeight
        }
    }.value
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

/** Fade only the item crossing a viewport edge, on the same clock as its placement. */
fun Modifier.stickyHeaderEdgeMask(
    state: LazyListState,
    key: Any,
    fadeHeight: Dp = 16.dp,
    headerOffset: ((LazyListItemInfo) -> Int)? = null,
    clipAfterContentPadding: Boolean = false,
): Modifier = graphicsLayer {
    val layout = state.layoutInfo
    val item = findVisibleItemByKey(layout.visibleItemsInfo, key)
    val offsetPx = if (item != null && headerOffset != null) headerOffset(item) else 0
    translationY = offsetPx.toFloat()
    val needsEdgeMask = item != null && isStickyHeaderClippedAtEdge(
        layout = layout,
        item = item,
        itemHeight = size.height,
        offsetPx = offsetPx,
        clipAfterContentPadding = clipAfterContentPadding,
    )
    compositingStrategy = if (needsEdgeMask) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.then(
    StickyHeaderEdgeMaskElement(
        state = state,
        key = key,
        fadeHeight = fadeHeight,
        headerOffset = headerOffset,
        clipAfterContentPadding = clipAfterContentPadding,
    )
)

private data class StickyHeaderEdgeMaskElement(
    val state: LazyListState,
    val key: Any,
    val fadeHeight: Dp,
    val headerOffset: ((LazyListItemInfo) -> Int)?,
    val clipAfterContentPadding: Boolean,
) : ModifierNodeElement<StickyHeaderEdgeMaskNode>() {
    override fun create(): StickyHeaderEdgeMaskNode = StickyHeaderEdgeMaskNode(
        state = state,
        key = key,
        fadeHeight = fadeHeight,
        headerOffset = headerOffset,
        clipAfterContentPadding = clipAfterContentPadding,
    )

    override fun update(node: StickyHeaderEdgeMaskNode) {
        node.state = state
        node.key = key
        node.fadeHeight = fadeHeight
        node.headerOffset = headerOffset
        node.clipAfterContentPadding = clipAfterContentPadding
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "stickyHeaderEdgeMask"
        properties["key"] = key
    }
}

private class StickyHeaderEdgeMaskNode(
    var state: LazyListState,
    var key: Any,
    var fadeHeight: Dp,
    var headerOffset: ((LazyListItemInfo) -> Int)?,
    var clipAfterContentPadding: Boolean,
) : Modifier.Node(), DrawModifierNode {
    private var cachedFadePx: Float = -1f
    private var topMask: Brush? = null
    private var bottomMask: Brush? = null

    override fun ContentDrawScope.draw() {
        val layout = state.layoutInfo
        val item = findVisibleItemByKey(layout.visibleItemsInfo, key)
        if (item == null) {
            drawContent()
            return
        }
        val layoutTop = if (layout.reverseLayout) {
            layout.viewportSize.height - layout.beforeContentPadding - item.offset - item.size
        } else {
            layout.beforeContentPadding + item.offset
        }
        val itemTop = layoutTop + (headerOffset?.invoke(item) ?: 0)
        val viewportTop = when {
            !layout.reverseLayout -> layout.beforeContentPadding
            clipAfterContentPadding -> layout.afterContentPadding
            else -> 0
        }
        val viewportBottom = layout.viewportSize.height - when {
            layout.reverseLayout -> layout.beforeContentPadding
            clipAfterContentPadding -> layout.afterContentPadding
            else -> 0
        }
        val top = (viewportTop - itemTop).toFloat().coerceIn(0f, size.height)
        val bottom = (viewportBottom - itemTop).toFloat().coerceIn(top, size.height)
        if (bottom <= top) return
        if (top <= 0f && bottom >= size.height) {
            drawContent()
            return
        }
        clipRect(top = top, bottom = bottom) { this@draw.drawContent() }

        val fade = fadeHeight.toPx().coerceAtLeast(1f)
        if (cachedFadePx != fade || topMask == null || bottomMask == null) {
            cachedFadePx = fade
            topMask = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = fade)
            bottomMask = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = fade)
        }
        val topFade = minOf(fade, top, bottom - top)
        val bottomFade = minOf(fade, size.height - bottom, bottom - top)
        if (topFade > 0f) {
            withTransform({
                translate(top = top)
                scale(1f, topFade / fade, pivot = Offset.Zero)
            }) {
                drawRect(topMask!!, size = Size(size.width, fade), blendMode = BlendMode.DstOut)
            }
        }
        if (bottomFade > 0f) {
            withTransform({
                translate(top = bottom - bottomFade)
                scale(1f, bottomFade / fade, pivot = Offset.Zero)
            }) {
                drawRect(bottomMask!!, size = Size(size.width, fade), blendMode = BlendMode.DstOut)
            }
        }
    }
}

internal fun findVisibleItemByKey(
    visibleItems: List<LazyListItemInfo>,
    key: Any,
): LazyListItemInfo? {
    for (i in visibleItems.indices) {
        val item = visibleItems[i]
        if (item.key == key) return item
    }
    return null
}

private fun isStickyHeaderClippedAtEdge(
    layout: LazyListLayoutInfo,
    item: LazyListItemInfo,
    itemHeight: Float,
    offsetPx: Int,
    clipAfterContentPadding: Boolean,
): Boolean {
    val layoutTop = if (layout.reverseLayout) {
        layout.viewportSize.height - layout.beforeContentPadding - item.offset - item.size
    } else {
        layout.beforeContentPadding + item.offset
    }
    val itemTop = layoutTop + offsetPx
    val viewportTop = when {
        !layout.reverseLayout -> layout.beforeContentPadding
        clipAfterContentPadding -> layout.afterContentPadding
        else -> 0
    }
    val viewportBottom = layout.viewportSize.height - when {
        layout.reverseLayout -> layout.beforeContentPadding
        clipAfterContentPadding -> layout.afterContentPadding
        else -> 0
    }
    val top = (viewportTop - itemTop).toFloat().coerceIn(0f, itemHeight)
    val bottom = (viewportBottom - itemTop).toFloat().coerceIn(top, itemHeight)
    return top > 0f || bottom < itemHeight
}

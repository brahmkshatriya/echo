package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor

data class CardParams(
    val modifier: Modifier,
    val key: Any,
    val contentType: Any,
    val colors: CardColors?,
    val elevation: CardElevation?,
    val border: BorderStroke?,
    val animate: Boolean = false,
    val content: @Composable ColumnScope.() -> Unit,
)

fun LazyListScope.materialGroup(
    lazyListState: LazyListState,
    roundedCornerRadius: Dp = 22.dp,
    gap: Dp = 0.dp,
    clipPadding: PaddingValues = PaddingValues(0.dp),
    reverseLayout: Boolean = false,
    ignoredStickyHeaderKeys: Set<Any> = emptySet(),
    stickyHeaderOffset: ((LazyListItemInfo) -> Int)? = null,
    minimumViewportTopPadding: Dp? = null,
    animateItems: Boolean = false,
    animateItemFadeIn: Boolean = animateItems,
    defaultCardColors: (@Composable () -> CardColors)? = null,
    content: MaterialGroupScope.() -> Unit,
) {
    require(gap >= 0.dp) { "Material group gap must be non-negative" }
    val scope =
        MaterialGroupScope(
            radius = roundedCornerRadius,
            gap = gap,
            clipPadding = clipPadding,
            lazyListState = lazyListState,
            lazyListScope = this,
            reverseLayout = reverseLayout,
            ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
            stickyHeaderOffset = stickyHeaderOffset,
            minimumViewportTopPadding = minimumViewportTopPadding,
            animateItems = animateItems,
            animateItemFadeIn = animateItemFadeIn,
            defaultCardColors = defaultCardColors,
        )

    content(scope)
    scope.emit()
}

class MaterialGroupScope(
    private val radius: Dp,
    private val gap: Dp,
    private val clipPadding: PaddingValues,
    private val lazyListState: LazyListState,
    private val lazyListScope: LazyListScope,
    private val reverseLayout: Boolean,
    private val ignoredStickyHeaderKeys: Set<Any>,
    private val stickyHeaderOffset: ((LazyListItemInfo) -> Int)? = null,
    private val minimumViewportTopPadding: Dp? = null,
    private val animateItems: Boolean = false,
    private val animateItemFadeIn: Boolean = animateItems,
    private val defaultCardColors: (@Composable () -> CardColors)? = null,
) {
    private val items = mutableListOf<CardParams>()

    fun card(
        modifier: Modifier = Modifier,
        key: Any,
        contentType: Any,
        colors: CardColors? = null,
        elevation: CardElevation? = null,
        border: BorderStroke? = null,
        animate: Boolean = animateItems,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        items += CardParams(modifier, key, contentType, colors, elevation, border, animate, content)
    }

    fun emit() {
        if (items.isEmpty()) return
        val lastIndex = items.size - 1
        val gapCornerRadius = minOf(radius, gap * 2f)
        val itemKeys = HashSet<Any>(items.size * 2)
        for (i in items.indices) {
            itemKeys.add(items[i].key)
        }
        val firstKey = items.first().key
        val lastKey = items.last().key
        val topRoundedShape = if (gap > 0.dp) {
            RoundedCornerShape(topStart = gapCornerRadius, topEnd = gapCornerRadius)
        } else {
            RectangleShape
        }
        val bottomRoundedShape = if (gap > 0.dp) {
            RoundedCornerShape(bottomStart = gapCornerRadius, bottomEnd = gapCornerRadius)
        } else {
            RectangleShape
        }
        val bothRoundedShape = if (gap > 0.dp) RoundedCornerShape(gapCornerRadius) else RectangleShape

        items.forEachIndexed { index, params ->
            val hasTopGapCorner = if (reverseLayout) index < lastIndex else index > 0
            val hasBottomGapCorner = if (reverseLayout) index > 0 else index < lastIndex
            val cardShape = when {
                gap <= 0.dp -> RectangleShape
                hasTopGapCorner && hasBottomGapCorner -> bothRoundedShape
                hasTopGapCorner -> topRoundedShape
                hasBottomGapCorner -> bottomRoundedShape
                else -> RectangleShape
            }
            lazyListScope.item(params.key, params.contentType) {
                val layoutDirection = LocalLayoutDirection.current
                val density = LocalDensity.current
                val clipPaddingPx = remember(
                    clipPadding,
                    layoutDirection,
                    density,
                    minimumViewportTopPadding,
                ) {
                    with(density) {
                        MaterialGroupClipPadding(
                            left = clipPadding.calculateLeftPadding(layoutDirection).roundToPx(),
                            top = clipPadding.calculateTopPadding().roundToPx(),
                            right = clipPadding.calculateRightPadding(layoutDirection).roundToPx(),
                            bottom = clipPadding.calculateBottomPadding().roundToPx(),
                            minimumViewportTopPadding = minimumViewportTopPadding?.roundToPx(),
                        )
                    }
                }
                val itemAnimationModifier = if (params.animate) {
                    Modifier.animateItem(
                        fadeInSpec = if (animateItemFadeIn) MaterialTheme.motionScheme.defaultEffectsSpec() else null,
                        placementSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                        fadeOutSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                    )
                } else {
                    Modifier
                }
                val topPad = when {
                    reverseLayout && index == lastIndex -> clipPadding.calculateTopPadding()
                    reverseLayout -> 0.dp
                    index == 0 -> clipPadding.calculateTopPadding()
                    else -> 0.dp
                }
                val bottomPad = when {
                    reverseLayout && index == 0 -> clipPadding.calculateBottomPadding()
                    reverseLayout -> gap
                    index != lastIndex -> gap
                    else -> clipPadding.calculateBottomPadding()
                }
                val paddingModifier = if (topPad != 0.dp || bottomPad != 0.dp) {
                    Modifier.padding(top = topPad, bottom = bottomPad)
                } else {
                    Modifier
                }
                Card(
                    modifier = itemAnimationModifier
                        .then(params.modifier)
                        .then(paddingModifier)
                        .clipToRoundedViewport(
                            lazyListState = lazyListState,
                            itemKey = params.key,
                            clipPadding = clipPaddingPx,
                            radius = radius,
                            itemKeys = itemKeys,
                            firstKey = firstKey,
                            lastKey = lastKey,
                            reverseLayout = reverseLayout,
                            ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
                            stickyHeaderOffset = stickyHeaderOffset,
                        ),
                    colors = params.colors ?: defaultCardColors?.invoke() ?: CardDefaults.cardColors(),
                    elevation = params.elevation ?: CardDefaults.cardElevation(),
                    border = params.border,
                    shape = cardShape,
                ) {
                    params.content(this)
                }
            }
        }
    }
}

internal data class MaterialGroupClipPadding(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val minimumViewportTopPadding: Int? = null,
)

/** Reused mutable output buffer to avoid boxing Floats or allocating Pairs on every draw frame. */
internal class MaterialGroupClipBounds {
    var valid: Boolean = false
    var top: Float = 0f
    var bottom: Float = 0f

    fun clear() {
        valid = false
    }

    fun set(top: Float, bottom: Float) {
        this.valid = true
        this.top = top
        this.bottom = bottom
    }
}

internal fun fillMaterialGroupClipBounds(
    lazyListState: LazyListState,
    itemKey: Any,
    clipPadding: MaterialGroupClipPadding,
    itemKeys: Set<Any>,
    firstKey: Any,
    lastKey: Any,
    reverseLayout: Boolean,
    ignoredStickyHeaderKeys: Set<Any>,
    out: MaterialGroupClipBounds,
    clipToGroupBounds: Boolean = true,
    groupItemIndices: IntRange? = null,
    itemOffsetY: (() -> Float)? = null,
    stickyHeaderOffset: ((LazyListItemInfo) -> Int)? = null,
) {
    out.clear()
    val layoutInfo = lazyListState.layoutInfo
    val visibleItems = layoutInfo.visibleItemsInfo
    val visibleCount = visibleItems.size
    if (visibleCount == 0) return

    val topGroupKey = if (reverseLayout) lastKey else firstKey
    val bottomGroupKey = if (reverseLayout) firstKey else lastKey
    val topGroupIndex = groupItemIndices?.let { if (reverseLayout) it.last else it.first }
    val bottomGroupIndex = groupItemIndices?.let { if (reverseLayout) it.first else it.last }

    var currentItem: LazyListItemInfo? = null
    var topGroupItem: LazyListItemInfo? = null
    var bottomGroupItem: LazyListItemInfo? = null

    for (i in 0 until visibleCount) {
        val item = visibleItems[i]
        if (currentItem == null && item.key == itemKey) currentItem = item
        if (topGroupItem == null) {
            val matchesTop = if (topGroupIndex != null) item.index == topGroupIndex else item.key == topGroupKey
            if (matchesTop) topGroupItem = item
        }
        if (bottomGroupItem == null) {
            val matchesBottom = if (bottomGroupIndex != null) item.index == bottomGroupIndex else item.key == bottomGroupKey
            if (matchesBottom) bottomGroupItem = item
        }
    }

    val currentIndex = currentItem?.index ?: groupItemIndices?.first ?: return

    var stickyHeaderItem: LazyListItemInfo? = null
    if (clipToGroupBounds) {
        var bestStickyIndex = -1
        for (i in 0 until visibleCount) {
            val item = visibleItems[i]
            val idx = item.index
            if (idx in (bestStickyIndex + 1) until currentIndex &&
                item.key !in itemKeys &&
                item.key !in ignoredStickyHeaderKeys
            ) {
                bestStickyIndex = idx
                stickyHeaderItem = item
            }
        }
    }

    val viewportHeight = layoutInfo.viewportSize.height
    val beforePad = layoutInfo.beforeContentPadding
    val afterPad = layoutInfo.afterContentPadding
    fun physicalOffset(itemOffset: Int, itemSize: Int): Int =
        if (reverseLayout) viewportHeight - beforePad - itemOffset - itemSize
        else itemOffset + beforePad

    val viewportStart = if (reverseLayout) afterPad else beforePad
    val viewportEnd = viewportHeight - if (reverseLayout) beforePad else afterPad
    val stickyHeaderStart = stickyHeaderItem?.let {
        physicalOffset(it.offset, it.size) + (stickyHeaderOffset?.invoke(it) ?: 0)
    }
    val stickyHeaderEnd = stickyHeaderStart?.plus(stickyHeaderItem.size)
    val groupTop = topGroupItem?.let { physicalOffset(it.offset, it.size) }
    val groupBottom = bottomGroupItem?.let { physicalOffset(it.offset, it.size) + it.size }

    val visibleGroupTop = if (clipToGroupBounds) {
        maxOf(
            if (reverseLayout) viewportStart else stickyHeaderEnd ?: viewportStart,
            groupTop ?: viewportStart,
            clipPadding.minimumViewportTopPadding?.plus(viewportStart) ?: Int.MIN_VALUE,
        )
    } else {
        viewportStart
    }
    val visibleGroupBottom = if (clipToGroupBounds) {
        minOf(
            if (reverseLayout) stickyHeaderStart ?: viewportEnd else viewportEnd,
            groupBottom ?: viewportEnd,
        )
    } else {
        viewportEnd
    }

    val baseItemOffset = itemOffsetY?.invoke()
        ?: currentItem?.let { physicalOffset(it.offset, it.size).toFloat() }
        ?: return
    val currentItemOffset = baseItemOffset + if (itemKey == topGroupKey) clipPadding.top else 0
    out.set(
        top = visibleGroupTop - currentItemOffset + clipPadding.top,
        bottom = visibleGroupBottom - currentItemOffset - clipPadding.bottom,
    )
}

fun Modifier.clipToMaterialGroupViewport(
    lazyListState: LazyListState,
    itemKey: Any,
    itemKeys: Set<Any>,
    firstKey: Any,
    lastKey: Any,
    radius: Dp,
    clipToGroupBounds: Boolean = true,
    groupItemIndices: IntRange? = null,
    itemOffsetY: (() -> Float)? = null,
    stickyHeaderOffset: ((LazyListItemInfo) -> Int)? = null,
): Modifier =
    clipToRoundedViewport(
        lazyListState = lazyListState,
        itemKey = itemKey,
        clipPadding = MaterialGroupClipPadding(0, 0, 0, 0),
        radius = radius,
        itemKeys = itemKeys,
        firstKey = firstKey,
        lastKey = lastKey,
        reverseLayout = false,
        ignoredStickyHeaderKeys = emptySet(),
        clipToGroupBounds = clipToGroupBounds,
        groupItemIndices = groupItemIndices,
        itemOffsetY = itemOffsetY,
        consumeClippedPointers = false,
        stickyHeaderOffset = stickyHeaderOffset,
    )

private fun Modifier.clipToRoundedViewport(
    lazyListState: LazyListState,
    itemKey: Any,
    clipPadding: MaterialGroupClipPadding,
    radius: Dp,
    itemKeys: Set<Any>,
    firstKey: Any,
    lastKey: Any,
    reverseLayout: Boolean,
    ignoredStickyHeaderKeys: Set<Any>,
    clipToGroupBounds: Boolean = true,
    groupItemIndices: IntRange? = null,
    itemOffsetY: (() -> Float)? = null,
    consumeClippedPointers: Boolean = true,
    stickyHeaderOffset: ((LazyListItemInfo) -> Int)? = null,
): Modifier =
    this.then(
        MaterialGroupClipElement(
            lazyListState = lazyListState,
            itemKey = itemKey,
            clipPadding = clipPadding,
            radius = radius,
            itemKeys = itemKeys,
            firstKey = firstKey,
            lastKey = lastKey,
            reverseLayout = reverseLayout,
            ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
            clipToGroupBounds = clipToGroupBounds,
            groupItemIndices = groupItemIndices,
            itemOffsetY = itemOffsetY,
            stickyHeaderOffset = stickyHeaderOffset,
        )
    )
        .then(
            if (consumeClippedPointers) {
                Modifier.consumeClippedMaterialGroupPointers(
                    lazyListState = lazyListState,
                    itemKey = itemKey,
                    clipPadding = clipPadding,
                    itemKeys = itemKeys,
                    firstKey = firstKey,
                    lastKey = lastKey,
                    reverseLayout = reverseLayout,
                    ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
                    clipToGroupBounds = clipToGroupBounds,
                    groupItemIndices = groupItemIndices,
                    itemOffsetY = itemOffsetY,
                    stickyHeaderOffset = stickyHeaderOffset,
                )
            } else {
                Modifier
            }
        )

private data class MaterialGroupClipElement(
    val lazyListState: LazyListState,
    val itemKey: Any,
    val clipPadding: MaterialGroupClipPadding,
    val radius: Dp,
    val itemKeys: Set<Any>,
    val firstKey: Any,
    val lastKey: Any,
    val reverseLayout: Boolean,
    val ignoredStickyHeaderKeys: Set<Any>,
    val clipToGroupBounds: Boolean,
    val groupItemIndices: IntRange?,
    val itemOffsetY: (() -> Float)?,
    val stickyHeaderOffset: ((LazyListItemInfo) -> Int)?,
) : ModifierNodeElement<MaterialGroupClipNode>() {
    override fun create(): MaterialGroupClipNode = MaterialGroupClipNode(
        lazyListState = lazyListState,
        itemKey = itemKey,
        clipPadding = clipPadding,
        radius = radius,
        itemKeys = itemKeys,
        firstKey = firstKey,
        lastKey = lastKey,
        reverseLayout = reverseLayout,
        ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
        clipToGroupBounds = clipToGroupBounds,
        groupItemIndices = groupItemIndices,
        itemOffsetY = itemOffsetY,
        stickyHeaderOffset = stickyHeaderOffset,
    )

    override fun update(node: MaterialGroupClipNode) {
        node.lazyListState = lazyListState
        node.itemKey = itemKey
        node.clipPadding = clipPadding
        node.radius = radius
        node.itemKeys = itemKeys
        node.firstKey = firstKey
        node.lastKey = lastKey
        node.reverseLayout = reverseLayout
        node.ignoredStickyHeaderKeys = ignoredStickyHeaderKeys
        node.clipToGroupBounds = clipToGroupBounds
        node.groupItemIndices = groupItemIndices
        node.itemOffsetY = itemOffsetY
        node.stickyHeaderOffset = stickyHeaderOffset
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "clipToRoundedViewport"
        properties["itemKey"] = itemKey
        properties["radius"] = radius
    }
}

/**
 * DrawModifierNode that reuses a single [Path] and [MaterialGroupClipBounds] across size changes
 * so resizing panes never allocates new Skia paths per card per frame.
 */
private class MaterialGroupClipNode(
    var lazyListState: LazyListState,
    var itemKey: Any,
    var clipPadding: MaterialGroupClipPadding,
    var radius: Dp,
    var itemKeys: Set<Any>,
    var firstKey: Any,
    var lastKey: Any,
    var reverseLayout: Boolean,
    var ignoredStickyHeaderKeys: Set<Any>,
    var clipToGroupBounds: Boolean,
    var groupItemIndices: IntRange?,
    var itemOffsetY: (() -> Float)?,
    var stickyHeaderOffset: ((LazyListItemInfo) -> Int)?,
) : Modifier.Node(), DrawModifierNode {
    private val path = Path()
    private val bounds = MaterialGroupClipBounds()

    override fun ContentDrawScope.draw() {
        fillMaterialGroupClipBounds(
            lazyListState = lazyListState,
            itemKey = itemKey,
            clipPadding = clipPadding,
            itemKeys = itemKeys,
            firstKey = firstKey,
            lastKey = lastKey,
            reverseLayout = reverseLayout,
            ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
            out = bounds,
            clipToGroupBounds = clipToGroupBounds,
            groupItemIndices = groupItemIndices,
            itemOffsetY = itemOffsetY,
            stickyHeaderOffset = stickyHeaderOffset,
        )
        if (!bounds.valid) {
            drawContent()
            return
        }

        val radiusPx = radius.toPx()
        val top = bounds.top
        val bottom = bounds.bottom
        if (top >= bottom) return

        if (top <= -radiusPx && bottom >= size.height + radiusPx) {
            drawContent()
            return
        }
        val roundedViewportHeight = bottom - top
        val visibleTop = top.coerceIn(0f, size.height)
        val visibleBottom = bottom.coerceIn(0f, size.height)
        if (visibleBottom - visibleTop <= 0f) return

        val cornerRadius =
            if (roundedViewportHeight > radiusPx) radiusPx
            else minOf(radiusPx, roundedViewportHeight / 2f, size.width / 2f)

        path.rewind()
        path.addRoundRect(
            RoundRect(
                left = clipPadding.left.toFloat(),
                top = top,
                right = size.width - clipPadding.right,
                bottom = bottom,
                topLeftCornerRadius = CornerRadius(cornerRadius),
                topRightCornerRadius = CornerRadius(cornerRadius),
                bottomLeftCornerRadius = CornerRadius(cornerRadius),
                bottomRightCornerRadius = CornerRadius(cornerRadius),
            )
        )
        clipPath(path) { this@draw.drawContent() }
    }
}

private fun Modifier.consumeClippedMaterialGroupPointers(
    lazyListState: LazyListState,
    itemKey: Any,
    clipPadding: MaterialGroupClipPadding,
    itemKeys: Set<Any>,
    firstKey: Any,
    lastKey: Any,
    reverseLayout: Boolean,
    ignoredStickyHeaderKeys: Set<Any>,
    clipToGroupBounds: Boolean,
    groupItemIndices: IntRange?,
    itemOffsetY: (() -> Float)?,
    stickyHeaderOffset: ((LazyListItemInfo) -> Int)?,
): Modifier = this.then(
    MaterialGroupClipPointerElement(
        lazyListState = lazyListState,
        itemKey = itemKey,
        clipPadding = clipPadding,
        itemKeys = itemKeys,
        firstKey = firstKey,
        lastKey = lastKey,
        reverseLayout = reverseLayout,
        ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
        clipToGroupBounds = clipToGroupBounds,
        groupItemIndices = groupItemIndices,
        itemOffsetY = itemOffsetY,
        stickyHeaderOffset = stickyHeaderOffset,
    ),
)

private data class MaterialGroupClipPointerElement(
    val lazyListState: LazyListState,
    val itemKey: Any,
    val clipPadding: MaterialGroupClipPadding,
    val itemKeys: Set<Any>,
    val firstKey: Any,
    val lastKey: Any,
    val reverseLayout: Boolean,
    val ignoredStickyHeaderKeys: Set<Any>,
    val clipToGroupBounds: Boolean,
    val groupItemIndices: IntRange?,
    val itemOffsetY: (() -> Float)?,
    val stickyHeaderOffset: ((LazyListItemInfo) -> Int)?,
) : ModifierNodeElement<MaterialGroupClipPointerNode>() {
    override fun create(): MaterialGroupClipPointerNode = MaterialGroupClipPointerNode(
        lazyListState = lazyListState,
        itemKey = itemKey,
        clipPadding = clipPadding,
        itemKeys = itemKeys,
        firstKey = firstKey,
        lastKey = lastKey,
        reverseLayout = reverseLayout,
        ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
        clipToGroupBounds = clipToGroupBounds,
        groupItemIndices = groupItemIndices,
        itemOffsetY = itemOffsetY,
        stickyHeaderOffset = stickyHeaderOffset,
    )

    override fun update(node: MaterialGroupClipPointerNode) {
        node.lazyListState = lazyListState
        node.itemKey = itemKey
        node.clipPadding = clipPadding
        node.itemKeys = itemKeys
        node.firstKey = firstKey
        node.lastKey = lastKey
        node.reverseLayout = reverseLayout
        node.ignoredStickyHeaderKeys = ignoredStickyHeaderKeys
        node.clipToGroupBounds = clipToGroupBounds
        node.groupItemIndices = groupItemIndices
        node.itemOffsetY = itemOffsetY
        node.stickyHeaderOffset = stickyHeaderOffset
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "consumeClippedMaterialGroupPointers"
        properties["itemKey"] = itemKey
    }
}

private class MaterialGroupClipPointerNode(
    var lazyListState: LazyListState,
    var itemKey: Any,
    var clipPadding: MaterialGroupClipPadding,
    var itemKeys: Set<Any>,
    var firstKey: Any,
    var lastKey: Any,
    var reverseLayout: Boolean,
    var ignoredStickyHeaderKeys: Set<Any>,
    var clipToGroupBounds: Boolean,
    var groupItemIndices: IntRange?,
    var itemOffsetY: (() -> Float)?,
    var stickyHeaderOffset: ((LazyListItemInfo) -> Int)?,
) : Modifier.Node(), PointerInputModifierNode {
    private val clipBounds = MaterialGroupClipBounds()

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        // Only block initial presses that land on clipped-off portions of the card so child
        // clickables ignore invisible regions without consuming Move/Release/Scroll events
        // that belong to an active LazyColumn scroll or pull-to-refresh drag.
        if (pass != PointerEventPass.Initial || pointerEvent.type != PointerEventType.Press) return
        fillMaterialGroupClipBounds(
            lazyListState = lazyListState,
            itemKey = itemKey,
            clipPadding = clipPadding,
            itemKeys = itemKeys,
            firstKey = firstKey,
            lastKey = lastKey,
            reverseLayout = reverseLayout,
            ignoredStickyHeaderKeys = ignoredStickyHeaderKeys,
            out = clipBounds,
            clipToGroupBounds = clipToGroupBounds,
            groupItemIndices = groupItemIndices,
            itemOffsetY = itemOffsetY,
            stickyHeaderOffset = stickyHeaderOffset,
        )
        if (!clipBounds.valid) return
        consumeClippedMaterialGroupPresses(
            pointerEvent = pointerEvent,
            top = clipBounds.top,
            bottom = clipBounds.bottom,
        )
    }

    override fun onCancelPointerInput() = Unit
}

internal fun consumeClippedMaterialGroupPresses(
    pointerEvent: PointerEvent,
    top: Float,
    bottom: Float,
) {
    val changes = pointerEvent.changes
    for (i in changes.indices) {
        val change = changes[i]
        if (change.changedToDown() && change.position.y !in top..bottom) {
            change.consume()
        }
    }
}

object MaterialGroupDefaults {
    val OuterRadius: Dp = 22.dp
    val CardGap: Dp = 3.dp
    val HorizontalPadding: Dp = 8.dp

    @Composable
    fun surfaceCardColors(): CardColors {
        val container = LocalSurfaceColor.current.takeIf { it != Color.Unspecified }
            ?: MaterialTheme.colorScheme.surface
        return CardDefaults.cardColors(
            containerColor = container,
            contentColor = MaterialTheme.colorScheme.onSurface,
        )
    }
}

fun outlinedGroupItemShape(
    index: Int,
    count: Int,
    outerRadius: Dp = MaterialGroupDefaults.OuterRadius,
    gap: Dp = MaterialGroupDefaults.CardGap,
): RoundedCornerShape {
    val innerRadius = minOf(outerRadius, gap * 2f)
    val topRadius = if (index == 0) outerRadius else innerRadius
    val bottomRadius = if (index == count - 1) outerRadius else innerRadius
    return RoundedCornerShape(
        topStart = topRadius,
        topEnd = topRadius,
        bottomStart = bottomRadius,
        bottomEnd = bottomRadius,
    )
}

@Composable
fun Modifier.echoLazyItemAnimation(scope: LazyItemScope): Modifier = with(scope) {
    val motion = MaterialTheme.motionScheme
    animateItem(
        fadeInSpec = motion.defaultEffectsSpec(),
        placementSpec = motion.defaultSpatialSpec(),
        fadeOutSpec = motion.fastEffectsSpec(),
    )
}

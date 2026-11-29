package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class CardParams(
    val modifier: Modifier,
    val key: Any,
    val contentType: Any,
    val colors: CardColors?,
    val elevation: CardElevation?,
    val border: BorderStroke?,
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
) {
    private val items = mutableListOf<CardParams>()

    fun card(
        modifier: Modifier = Modifier,
        key: Any,
        contentType: Any,
        colors: CardColors? = null,
        elevation: CardElevation? = null,
        border: BorderStroke? = null,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        items += CardParams(modifier, key, contentType, colors, elevation, border, content)
    }

    fun emit() {
        if (items.isEmpty()) return
        val lastIndex = items.size - 1
        val gapCornerRadius = minOf(radius, gap * 2f)
        val itemKeys = items.mapTo(mutableSetOf()) { it.key }
        val firstKey = items.first().key
        val lastKey = items.last().key
        items.forEachIndexed { index, params ->
            lazyListScope.item(params.key, params.contentType) {
                val layoutDirection = LocalLayoutDirection.current
                val density = LocalDensity.current
                val clipPaddingPx =
                    with(density) {
                        MaterialGroupClipPadding(
                            left = clipPadding.calculateLeftPadding(layoutDirection).roundToPx(),
                            top = clipPadding.calculateTopPadding().roundToPx(),
                            right = clipPadding.calculateRightPadding(layoutDirection).roundToPx(),
                            bottom = clipPadding.calculateBottomPadding().roundToPx(),
                            minimumViewportTopPadding = minimumViewportTopPadding?.roundToPx(),
                        )
                    }
                Card(
                    modifier =
                        params.modifier
                            .padding(
                                top =
                                    when {
                                        reverseLayout && index == lastIndex ->
                                            clipPadding.calculateTopPadding()

                                        reverseLayout -> 0.dp
                                        index == 0 -> clipPadding.calculateTopPadding()
                                        else -> 0.dp
                                    },
                                bottom =
                                    when {
                                        reverseLayout && index == 0 ->
                                            clipPadding.calculateBottomPadding()

                                        reverseLayout -> gap
                                        index != lastIndex -> gap
                                        else -> clipPadding.calculateBottomPadding()
                                    },
                            )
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
                    colors = params.colors ?: CardDefaults.cardColors(),
                    elevation = params.elevation ?: CardDefaults.cardElevation(),
                    border = params.border,
                    shape =
                        if (gap > 0.dp)
                            RoundedCornerShape(
                                topStart =
                                    if (if (reverseLayout) index < lastIndex else index > 0)
                                        gapCornerRadius
                                    else 0.dp,
                                topEnd =
                                    if (if (reverseLayout) index < lastIndex else index > 0)
                                        gapCornerRadius
                                    else 0.dp,
                                bottomStart =
                                    if (if (reverseLayout) index > 0 else index < lastIndex)
                                        gapCornerRadius
                                    else 0.dp,
                                bottomEnd =
                                    if (if (reverseLayout) index > 0 else index < lastIndex)
                                        gapCornerRadius
                                    else 0.dp,
                            )
                        else RectangleShape,
                ) {
                    params.content(this)
                }
            }
        }
    }
}

private data class MaterialGroupClipPadding(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val minimumViewportTopPadding: Int? = null,
)

private fun materialGroupClipInfo(
    lazyListState: LazyListState,
    itemKey: Any,
    clipPadding: MaterialGroupClipPadding,
    itemKeys: Set<Any>,
    firstKey: Any,
    lastKey: Any,
    reverseLayout: Boolean,
    ignoredStickyHeaderKeys: Set<Any>,
    clipToGroupBounds: Boolean = true,
    groupItemIndices: IntRange? = null,
    itemOffsetY: (() -> Float)? = null,
    stickyHeaderOffset: ((LazyListItemInfo) -> Int)? = null,
): Pair<Float?, Float?> {
    val layoutInfo = lazyListState.layoutInfo
    val visibleItems = layoutInfo.visibleItemsInfo
    val currentItem = visibleItems.firstOrNull { it.key == itemKey }
    val currentIndex = currentItem?.index ?: groupItemIndices?.first ?: return null to null

    fun physicalOffset(itemOffset: Int, itemSize: Int): Int =
        if (reverseLayout)
            layoutInfo.viewportSize.height - layoutInfo.beforeContentPadding - itemOffset - itemSize
        else itemOffset + layoutInfo.beforeContentPadding

    val stickyHeaderItem =
        visibleItems
            .asSequence()
            .filter { item ->
                item.index < currentIndex &&
                        item.key !in itemKeys &&
                        item.key !in ignoredStickyHeaderKeys
            }
            .maxByOrNull { item -> item.index }
    val viewportStart =
        if (reverseLayout) layoutInfo.afterContentPadding else layoutInfo.beforeContentPadding
    val viewportEnd =
        layoutInfo.viewportSize.height -
                if (reverseLayout) layoutInfo.beforeContentPadding else layoutInfo.afterContentPadding
    val stickyHeaderStart = stickyHeaderItem?.let {
        physicalOffset(it.offset, it.size) + (stickyHeaderOffset?.invoke(it) ?: 0)
    }
    val stickyHeaderEnd = stickyHeaderStart?.plus(stickyHeaderItem.size)
    val topGroupKey = if (reverseLayout) lastKey else firstKey
    val bottomGroupKey = if (reverseLayout) firstKey else lastKey
    // Reordering changes edge keys while their slots stay fixed. A caller that owns
    // those slots can keep the clip stable through the data/layout handoff.
    val topGroupIndex = groupItemIndices?.let { if (reverseLayout) it.last else it.first }
    val bottomGroupIndex = groupItemIndices?.let { if (reverseLayout) it.first else it.last }
    val topGroupItem = visibleItems.firstOrNull {
        if (topGroupIndex != null) it.index == topGroupIndex else it.key == topGroupKey
    }
    val bottomGroupItem = visibleItems.firstOrNull {
        if (bottomGroupIndex != null) it.index == bottomGroupIndex else it.key == bottomGroupKey
    }
    val groupTop = topGroupItem?.let { physicalOffset(it.offset, it.size) }
    val groupBottom = bottomGroupItem?.let { physicalOffset(it.offset, it.size) + it.size }
    val visibleGroupTop =
        if (clipToGroupBounds)
            maxOf(
                if (reverseLayout) viewportStart else stickyHeaderEnd ?: viewportStart,
                groupTop ?: viewportStart,
                clipPadding.minimumViewportTopPadding?.plus(viewportStart) ?: Int.MIN_VALUE,
            )
        else viewportStart
    val visibleGroupBottom =
        if (clipToGroupBounds)
            minOf(
                if (reverseLayout) stickyHeaderStart ?: viewportEnd else viewportEnd,
                groupBottom ?: viewportEnd,
            )
        else viewportEnd
    // The clipping modifier is inside the first card's top padding.
    val currentItemOffset =
        (itemOffsetY?.invoke() ?: currentItem?.let {
            physicalOffset(it.offset, it.size).toFloat()
        } ?: return null to null) + if (itemKey == topGroupKey) clipPadding.top else 0
    val top = visibleGroupTop - currentItemOffset + clipPadding.top
    val bottom = visibleGroupBottom - currentItemOffset - clipPadding.bottom
    return top to bottom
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
    drawWithCache {
        val path = Path()
        onDrawWithContent {
            val (topBoundary, bottomBoundary) =
                materialGroupClipInfo(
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
            val hasNoBoundaries = topBoundary == null && bottomBoundary == null
            if (hasNoBoundaries) return@onDrawWithContent drawContent()

            val radiusPx = radius.toPx()
            val top = topBoundary ?: (-radiusPx)
            val bottom = bottomBoundary ?: (size.height + radiusPx)
            if (top >= bottom) return@onDrawWithContent

            val doesNotAffectItem = top <= -radiusPx && bottom >= size.height + radiusPx
            if (doesNotAffectItem) return@onDrawWithContent drawContent()
            val roundedViewportHeight = bottom - top
            val visibleTop = top.coerceIn(0f, size.height)
            val visibleBottom = bottom.coerceIn(0f, size.height)
            if (visibleBottom - visibleTop <= 0f) return@onDrawWithContent

            val cornerRadius =
                if (roundedViewportHeight > radiusPx) radiusPx
                else minOf(radiusPx, roundedViewportHeight / 2f, size.width / 2f)

            path.reset()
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
            clipPath(path) { this@onDrawWithContent.drawContent() }
        }
    }
        .then(
            if (consumeClippedPointers)
                Modifier.pointerInput(stickyHeaderOffset) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val (topBoundary, bottomBoundary) =
                                materialGroupClipInfo(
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
                            val isOutOfBounds =
                                event.changes.any {
                                    val isAbove =
                                        topBoundary?.let { top -> it.position.y < top } == true
                                    val isBelow =
                                        bottomBoundary?.let { bottom -> it.position.y > bottom } ==
                                                true
                                    isAbove || isBelow
                                }
                            if (isOutOfBounds) event.changes.forEach { it.consume() }
                        }
                    }
                }
            else Modifier
        )

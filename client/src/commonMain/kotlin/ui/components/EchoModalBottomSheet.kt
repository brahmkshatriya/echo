package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.BlockDesktopUnmountEffect
import dev.brahmkshatriya.echo.app.ui.shortcuts.mouseModalBackNavigation
import kotlin.math.roundToInt

/**
 * Styled modal bottom sheet using [MaterialTheme.colorScheme]'s surface with a 1px muted outline
 * (top only when touching horizontal viewport edges, top and sides when inset, and flat with no
 * top outline when touching the viewport top) and no bottom border or drag handle.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EchoModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    ),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    sheetGesturesEnabled: Boolean = true,
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = contentColorFor(containerColor),
    outlineColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.275f),
    tonalElevation: Dp = 0.dp,
    scrimColor: Color = BottomSheetDefaults.ScrimColor,
    properties: ModalBottomSheetProperties = ModalBottomSheetProperties(),
    content: @Composable ColumnScope.() -> Unit,
) {
    BlockDesktopUnmountEffect()
    val viewportSize = LocalWindowInfo.current.containerSize
    val viewportWidthPx = viewportSize.width
    val viewportHeightPx = viewportSize.height
    val touchesViewportTop by remember(sheetState, viewportHeightPx) {
        derivedStateOf {
            val isActive = sheetState.currentValue != SheetValue.Hidden ||
                sheetState.targetValue != SheetValue.Hidden
            if (viewportHeightPx <= 0 || !isActive) {
                false
            } else {
                val offset = runCatching { sheetState.requireOffset() }.getOrNull()
                offset != null && !offset.isNaN() && offset <= 1f
            }
        }
    }
    val topEdgeFactorState = animateFloatAsState(
        targetValue = if (touchesViewportTop) 0f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "SheetTopEdgeFactor",
    )
    val effectiveShape = remember(shape, topEdgeFactorState) {
        if (shape is CornerBasedShape) {
            AnimatedTopCornerShape(base = shape, topCornerScale = { topEdgeFactorState.value })
        } else {
            shape
        }
    }

    val resolvedContainerColor =
        if (containerColor == Color.Unspecified) containerColor else containerColor.copy(alpha = 1f)
    val settleClampState = remember(sheetState) { SheetSettleBottomClampState() }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier
            .mouseModalBackNavigation(dismissEnabled = properties.shouldDismissOnBackPress)
            .clampSheetBottomWhileSettling(sheetState, settleClampState),
        sheetState = sheetState,
        sheetMaxWidth = sheetMaxWidth,
        sheetGesturesEnabled = sheetGesturesEnabled,
        shape = effectiveShape,
        containerColor = resolvedContainerColor,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        scrimColor = scrimColor,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
        properties = properties,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(effectiveShape)
                .sheetOutline(
                    shape = shape,
                    color = outlineColor,
                    viewportWidthPx = viewportWidthPx,
                    topOutlineAlpha = { topEdgeFactorState.value },
                )
                .windowInsetsPadding(BottomSheetDefaults.modalWindowInsets),
            content = content,
        )
    }
}

private class SheetSettleBottomClampState {
    var ceilingBottomPx: Float = Float.POSITIVE_INFINITY
    var lastViewportHeightPx: Int = 0
    var lastSheetHeightPx: Int = 0
    var lastAdjustmentPx: Float = 0f
    var hideFadeStartOffsetPx: Float = Float.NaN
    var hideFadeStartAdjustmentPx: Float = 0f

    fun reset() {
        ceilingBottomPx = Float.POSITIVE_INFINITY
        lastSheetHeightPx = 0
        lastAdjustmentPx = 0f
        hideFadeStartOffsetPx = Float.NaN
        hideFadeStartAdjustmentPx = 0f
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun Modifier.clampSheetBottomWhileSettling(
    sheetState: SheetState,
    clampState: SheetSettleBottomClampState,
): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val viewportHeightPx = constraints.maxHeight
    val sheetHeightPx = placeable.height
    layout(placeable.width, sheetHeightPx) {
        val yAdjustPx = computeSettleBottomClampAdjustmentPx(
            sheetState = sheetState,
            clampState = clampState,
            viewportHeightPx = viewportHeightPx,
            sheetHeightPx = sheetHeightPx,
        )
        placeable.place(0, yAdjustPx)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun computeSettleBottomClampAdjustmentPx(
    sheetState: SheetState,
    clampState: SheetSettleBottomClampState,
    viewportHeightPx: Int,
    sheetHeightPx: Int,
): Int {
    if (viewportHeightPx != clampState.lastViewportHeightPx) {
        clampState.lastViewportHeightPx = viewportHeightPx
        clampState.reset()
    }
    val offset = runCatching { sheetState.requireOffset() }.getOrNull()
    if (offset == null || offset.isNaN() || !sheetState.isAnimationRunning) {
        clampState.reset()
        return 0
    }
    return when (sheetState.targetValue) {
        SheetValue.Expanded -> {
            clampState.hideFadeStartOffsetPx = Float.NaN
            clampState.hideFadeStartAdjustmentPx = 0f
            if (clampState.lastSheetHeightPx in 1 until sheetHeightPx) {
                // Hydrating sheets can grow mid-expand; release the old ceiling so content isn't clipped off-top.
                clampState.ceilingBottomPx = Float.POSITIVE_INFINITY
            }
            clampState.lastSheetHeightPx = sheetHeightPx
            val rawBottomPx = offset + sheetHeightPx
            val floorPx = viewportHeightPx.toFloat()
            val updatedCeiling = minOf(clampState.ceilingBottomPx, maxOf(rawBottomPx, floorPx))
            clampState.ceilingBottomPx = updatedCeiling
            val minAdjust = -offset.coerceAtLeast(0f)
            val adjust = (updatedCeiling - rawBottomPx).coerceIn(minAdjust, 0f)
            clampState.lastAdjustmentPx = adjust
            adjust.roundToInt()
        }

        SheetValue.Hidden -> {
            if (clampState.hideFadeStartOffsetPx.isNaN()) {
                if (clampState.lastAdjustmentPx == 0f) {
                    clampState.reset()
                    return 0
                }
                clampState.hideFadeStartOffsetPx = offset
                clampState.hideFadeStartAdjustmentPx = clampState.lastAdjustmentPx
            }
            val span = viewportHeightPx.toFloat() - clampState.hideFadeStartOffsetPx
            if (span <= 1f) {
                clampState.reset()
                return 0
            }
            val remaining = ((viewportHeightPx.toFloat() - offset) / span).coerceIn(0f, 1f)
            val adjust = clampState.hideFadeStartAdjustmentPx * remaining
            clampState.lastAdjustmentPx = adjust
            adjust.roundToInt()
        }

        else -> {
            clampState.reset()
            0
        }
    }
}

private class AnimatedTopCornerShape(
    private val base: CornerBasedShape,
    private val topCornerScale: () -> Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val scale = topCornerScale().coerceIn(0f, 1f)
        if (scale >= 0.999f) {
            return base.createOutline(size, layoutDirection, density)
        }
        var topStart = if (scale <= 0.001f) 0f else base.topStart.toPx(size, density) * scale
        var topEnd = if (scale <= 0.001f) 0f else base.topEnd.toPx(size, density) * scale
        var bottomEnd = base.bottomEnd.toPx(size, density)
        var bottomStart = base.bottomStart.toPx(size, density)
        val minDimension = size.minDimension
        if (topStart + bottomStart > minDimension && topStart + bottomStart > 0f) {
            val ratio = minDimension / (topStart + bottomStart)
            topStart *= ratio
            bottomStart *= ratio
        }
        if (topEnd + bottomEnd > minDimension && topEnd + bottomEnd > 0f) {
            val ratio = minDimension / (topEnd + bottomEnd)
            topEnd *= ratio
            bottomEnd *= ratio
        }
        return base.createOutline(
            size = size,
            topStart = topStart.coerceAtLeast(0f),
            topEnd = topEnd.coerceAtLeast(0f),
            bottomEnd = bottomEnd.coerceAtLeast(0f),
            bottomStart = bottomStart.coerceAtLeast(0f),
            layoutDirection = layoutDirection,
        )
    }
}

private fun Modifier.sheetOutline(
    shape: Shape,
    color: Color,
    viewportWidthPx: Int,
    topOutlineAlpha: () -> Float,
): Modifier = drawWithCache {
    val strokeWidth = 1f
    val halfStroke = strokeWidth / 2f
    val touchesViewportEdges = viewportWidthPx > 0 && size.width >= viewportWidthPx - 1f
    val drawSides = !touchesViewportEdges
    val maxRadius = minOf(size.width / 2f, size.height)
    val [baseTopLeft, baseTopRight] = if (shape is CornerBasedShape) {
        val topStart = shape.topStart.toPx(size, this)
        val topEnd = shape.topEnd.toPx(size, this)
        if (layoutDirection == LayoutDirection.Ltr) {
            topStart.coerceAtMost(maxRadius) to topEnd.coerceAtMost(maxRadius)
        } else {
            topEnd.coerceAtMost(maxRadius) to topStart.coerceAtMost(maxRadius)
        }
    } else {
        0f to 0f
    }
    val stroke = Stroke(width = strokeWidth)
    val primaryPath = Path()
    val secondaryPath = Path()

    onDrawWithContent {
        drawContent()
        val topScale = topOutlineAlpha().coerceIn(0f, 1f)
        val drawTop = topScale > 0.001f
        val leftArc = if (drawTop) (baseTopLeft * topScale - halfStroke).coerceAtLeast(0f) else 0f
        val rightArc = if (drawTop) (baseTopRight * topScale - halfStroke).coerceAtLeast(0f) else 0f

        if (drawTop && topScale >= 0.999f) {
            primaryPath.rewind()
            primaryPath.populateFullSheetOutline(
                width = size.width,
                height = size.height,
                halfStroke = halfStroke,
                leftArc = leftArc,
                rightArc = rightArc,
                touchesViewportEdges = touchesViewportEdges,
            )
            drawPath(path = primaryPath, color = color, style = stroke)
            return@onDrawWithContent
        }
        if (drawSides) {
            primaryPath.rewind()
            primaryPath.populateSideSheetOutline(
                width = size.width,
                height = size.height,
                halfStroke = halfStroke,
                leftTopY = if (drawTop) halfStroke + leftArc else 0f,
                rightTopY = if (drawTop) halfStroke + rightArc else 0f,
            )
            drawPath(path = primaryPath, color = color, style = stroke)
        }
        if (drawTop) {
            secondaryPath.rewind()
            secondaryPath.populateTopSheetOutline(
                width = size.width,
                halfStroke = halfStroke,
                leftArc = leftArc,
                rightArc = rightArc,
                touchesViewportEdges = touchesViewportEdges,
            )
            drawPath(
                path = secondaryPath,
                color = color.copy(alpha = color.alpha * topScale),
                style = stroke,
            )
        }
    }
}

private fun Path.populateFullSheetOutline(
    width: Float,
    height: Float,
    halfStroke: Float,
    leftArc: Float,
    rightArc: Float,
    touchesViewportEdges: Boolean,
) {
    if (!touchesViewportEdges) {
        moveTo(halfStroke, height)
        lineTo(halfStroke, halfStroke + leftArc)
    } else if (leftArc > 0f) {
        moveTo(halfStroke, halfStroke + leftArc)
    } else {
        moveTo(0f, halfStroke)
    }
    appendTopSheetOutlineSegments(width, halfStroke, leftArc, rightArc, touchesViewportEdges)
    if (!touchesViewportEdges) {
        lineTo(width - halfStroke, height)
    }
}

private fun Path.populateTopSheetOutline(
    width: Float,
    halfStroke: Float,
    leftArc: Float,
    rightArc: Float,
    touchesViewportEdges: Boolean,
) {
    if (leftArc > 0f) {
        moveTo(halfStroke, halfStroke + leftArc)
    } else {
        moveTo(if (touchesViewportEdges) 0f else halfStroke, halfStroke)
    }
    appendTopSheetOutlineSegments(width, halfStroke, leftArc, rightArc, touchesViewportEdges)
}

private fun Path.populateSideSheetOutline(
    width: Float,
    height: Float,
    halfStroke: Float,
    leftTopY: Float,
    rightTopY: Float,
) {
    moveTo(halfStroke, height)
    lineTo(halfStroke, leftTopY)
    moveTo(width - halfStroke, rightTopY)
    lineTo(width - halfStroke, height)
}

private fun Path.appendTopSheetOutlineSegments(
    width: Float,
    halfStroke: Float,
    leftArc: Float,
    rightArc: Float,
    touchesViewportEdges: Boolean,
) {
    if (leftArc > 0f) {
        arcTo(
            rect = Rect(
                left = halfStroke,
                top = halfStroke,
                right = halfStroke + leftArc * 2f,
                bottom = halfStroke + leftArc * 2f,
            ),
            startAngleDegrees = 180f,
            sweepAngleDegrees = 90f,
            forceMoveTo = false,
        )
    }
    val topEndX = if (touchesViewportEdges && rightArc == 0f) {
        width
    } else {
        width - halfStroke - rightArc
    }
    lineTo(topEndX, halfStroke)
    if (rightArc > 0f) {
        arcTo(
            rect = Rect(
                left = width - halfStroke - rightArc * 2f,
                top = halfStroke,
                right = width - halfStroke,
                bottom = halfStroke + rightArc * 2f,
            ),
            startAngleDegrees = 270f,
            sweepAngleDegrees = 90f,
            forceMoveTo = false,
        )
    }
}

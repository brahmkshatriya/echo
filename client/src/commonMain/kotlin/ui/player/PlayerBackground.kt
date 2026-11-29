package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt

private data class HorizontalPlayerClip(
    val startInset: Float,
    val endInset: Float,
    val cornerRadius: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        @Suppress("unused", "RedundantSuppression") density: Density,
    ): Outline {
        val left = if (layoutDirection == LayoutDirection.Ltr) startInset else endInset
        val right = if (layoutDirection == LayoutDirection.Ltr) endInset else startInset

        return Outline.Rounded(
            RoundRect(
                Rect(left, 0f, (size.width - right).coerceAtLeast(left), size.height),
                CornerRadius(cornerRadius),
            )
        )
    }
}

private class PlayerViewportConstraints(var content: Constraints = Constraints())

@Composable
fun Modifier.playerBackground(
    backgroundColor: Color? = null,
    outlineColor: Color? = null,
): Modifier {
    val playerSheet = LocalPlayerSheet.current
    val playerPadding = LocalPlayerPadding.current
    val peekHeight = playerSheet?.peekHeight ?: MiniPlayerHeight
    val layoutDirection = LocalLayoutDirection.current
    // Navigation already animates this padding; use the same geometry as the
    // content instead of animating its intermediate values a second time.
    val startPadding =
        playerPadding.calculateStartPadding(layoutDirection) + collapsedHorizontalPadding.dp
    val endPadding =
        playerPadding.calculateEndPadding(layoutDirection) + collapsedHorizontalPadding.dp

    val viewportConstraints = remember { PlayerViewportConstraints() }
    // Resize the viewport while the contents keep their full-height layout.
    val viewport = fillMaxSize().layout { measurable, constraints ->
        viewportConstraints.content = constraints
        val progress = playerSheet?.expansionProgress?.value ?: 0f
        val height = if (constraints.hasBoundedHeight) {
            val peek = peekHeight.toPx().coerceAtMost(constraints.maxHeight.toFloat())
            (peek + (constraints.maxHeight - peek) * progress).roundToInt()
        } else null
        val visible = measurable.measure(
            if (height == null) constraints else constraints.copy(minHeight = height, maxHeight = height),
        )
        layout(visible.width, if (height == null) visible.height else constraints.maxHeight) {
            visible.placeRelative(0, 0)
        }
    }.graphicsLayer {
        val collapsed = 1f - (playerSheet?.expansionProgress?.value ?: 0f)
        val backProgress = playerSheet?.backProgressState?.floatValue ?: 0f
        val radius = 16.dp.toPx()
        clip = true
        shape = HorizontalPlayerClip(
            startPadding.toPx() * collapsed,
            endPadding.toPx() * collapsed,
            max(radius * collapsed, radius * 2f * backProgress),
        )
    }
    val background = if (backgroundColor == null) viewport else viewport.background(backgroundColor)
    val frame = if (backgroundColor == null || outlineColor == null) background else background.drawWithCache {
        val cornerRadiusPx = 16.dp.toPx()
        val maxStrokePx = 0.5.dp.toPx()
        onDrawWithContent {
            drawContent()
            val progress = playerSheet?.expansionProgress?.value ?: 0f
            val collapsed = 1f - progress
            val strokeWidth = maxStrokePx * collapsed
            if (strokeWidth <= 0f) return@onDrawWithContent

            val startInset = startPadding.toPx() * collapsed
            val endInset = endPadding.toPx() * collapsed
            val leftInset = if (layoutDirection == LayoutDirection.Ltr) startInset else endInset
            val rightInset = if (layoutDirection == LayoutDirection.Ltr) endInset else startInset
            val width = size.width - leftInset - rightInset - strokeWidth
            val outlineHeight = size.height - strokeWidth
            if (width <= 0f || outlineHeight <= 0f) return@onDrawWithContent

            val backProgress = playerSheet?.backProgressState?.floatValue ?: 0f
            val radius = max(cornerRadiusPx * collapsed, cornerRadiusPx * 2f * backProgress)
            val halfStroke = strokeWidth / 2f
            drawRoundRect(
                color = outlineColor,
                topLeft = Offset(leftInset + halfStroke, halfStroke),
                size = Size(width, outlineHeight),
                cornerRadius = CornerRadius((radius - halfStroke).coerceAtLeast(0f)),
                style = Stroke(width = strokeWidth),
            )
        }
    }
    return frame.layout { measurable, constraints ->
        val content = measurable.measure(viewportConstraints.content)
        layout(content.width, constraints.constrainHeight(content.height)) {
            content.placeRelative(0, 0)
        }
    }
}

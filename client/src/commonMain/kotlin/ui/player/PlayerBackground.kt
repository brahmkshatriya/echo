package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max

private data class HorizontalPlayerClip(
    val startInset: Float,
    val endInset: Float,
    val clipHeight: Float,
    val cornerRadius: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        @Suppress("unused", "RedundantSuppression") density: Density,
    ): Outline {
        val left = if (layoutDirection == LayoutDirection.Ltr) startInset else endInset
        val right = if (layoutDirection == LayoutDirection.Ltr) endInset else startInset
        val bottom = clipHeight.coerceIn(0f, size.height)

        return Outline.Rounded(
            RoundRect(
                Rect(left, 0f, (size.width - right).coerceAtLeast(left), bottom),
                CornerRadius(cornerRadius),
            )
        )
    }
}

@Composable
fun Modifier.playerBackground(
    backgroundColor: Color? = null,
    outlineColor: Color? = null,
): Modifier {
    val playerSheet = LocalPlayerSheet.current
    val playerPadding = LocalPlayerPadding.current
    val peekHeight = playerSheet?.peekHeight ?: MiniPlayerHeight
    val layoutDirection = LocalLayoutDirection.current
    val horizontalCollapsedPadding = COLLAPSED_HORIZONTAL_PADDING.dp

    // Clip purely in the draw/layer phase so expanding or collapsing the sheet
    // never triggers per-frame measurement passes across the player subtree,
    // and animating navigation rail padding never recomposes PlayerItemHost.
    val viewport = fillMaxSize().graphicsLayer {
        val progress = playerSheet?.currentExpansionProgress() ?: 0f
        val collapsed = 1f - progress
        val backProgress = playerSheet?.backProgressState?.floatValue ?: 0f
        val peekPx = peekHeight.toPx().coerceAtMost(size.height)
        val clipHeight = peekPx + (size.height - peekPx) * progress
        val radius = 16.dp.toPx()
        val startInsetPx = if (collapsed > 0f) {
            (playerPadding.calculateStartPadding(layoutDirection) + horizontalCollapsedPadding).toPx() * collapsed
        } else 0f
        val endInsetPx = if (collapsed > 0f) {
            (playerPadding.calculateEndPadding(layoutDirection) + horizontalCollapsedPadding).toPx() * collapsed
        } else 0f
        clip = true
        shape = HorizontalPlayerClip(
            startInset = startInsetPx,
            endInset = endInsetPx,
            clipHeight = clipHeight,
            cornerRadius = max(radius * collapsed, radius * 2f * backProgress),
        )
    }
    val background = if (backgroundColor == null) viewport else viewport.background(backgroundColor)
    if (backgroundColor == null || outlineColor == null) return background
    return background.drawWithCache {
        val cornerRadiusPx = 16.dp.toPx()
        val maxStrokePx = 0.5.dp.toPx()
        onDrawWithContent {
            drawContent()
            val progress = playerSheet?.currentExpansionProgress() ?: 0f
            val collapsed = 1f - progress
            val strokeWidth = maxStrokePx * collapsed
            if (strokeWidth <= 0f) return@onDrawWithContent

            val startPadding =
                playerPadding.calculateStartPadding(layoutDirection) + horizontalCollapsedPadding
            val endPadding =
                playerPadding.calculateEndPadding(layoutDirection) + horizontalCollapsedPadding
            val startInset = startPadding.toPx() * collapsed
            val endInset = endPadding.toPx() * collapsed
            val leftInset = if (layoutDirection == LayoutDirection.Ltr) startInset else endInset
            val rightInset = if (layoutDirection == LayoutDirection.Ltr) endInset else startInset
            val peekPx = peekHeight.toPx().coerceAtMost(size.height)
            val clipHeight = peekPx + (size.height - peekPx) * progress
            val width = size.width - leftInset - rightInset - strokeWidth
            val outlineHeight = clipHeight - strokeWidth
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
}

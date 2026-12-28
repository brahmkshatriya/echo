package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Outer chrome padding already applied around the navigation host (rail, bottom bar, mini player). */
val LocalAppContentPadding = compositionLocalOf<PaddingValues> { PaddingValues(0.dp) }

val WindowInsets.Companion.forDisplayPadding: PaddingValues
    @Composable get() = systemBars.union(displayCutout).asPaddingValues()

@Composable
fun rememberPaneDisplayMaskPadding(
    paneInfo: PaneInfo = LocalPaneInfo.current,
    outerContentPadding: PaddingValues = LocalAppContentPadding.current,
): PaddingValues {
    val displayPadding = WindowInsets.forDisplayPadding
    return remember(displayPadding, paneInfo, outerContentPadding) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp {
                val exposed = if (layoutDirection == LayoutDirection.Ltr) paneInfo.isFirst else paneInfo.isLast
                if (!exposed) return 0.dp
                return (displayPadding.calculateLeftPadding(layoutDirection) -
                    outerContentPadding.calculateLeftPadding(layoutDirection)).coerceAtLeast(0.dp)
            }

            override fun calculateTopPadding(): Dp =
                (displayPadding.calculateTopPadding() - outerContentPadding.calculateTopPadding()).coerceAtLeast(0.dp)

            override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp {
                val exposed = if (layoutDirection == LayoutDirection.Ltr) paneInfo.isLast else paneInfo.isFirst
                if (!exposed) return 0.dp
                return (displayPadding.calculateRightPadding(layoutDirection) -
                    outerContentPadding.calculateRightPadding(layoutDirection)).coerceAtLeast(0.dp)
            }

            override fun calculateBottomPadding(): Dp =
                (displayPadding.calculateBottomPadding() - outerContentPadding.calculateBottomPadding()).coerceAtLeast(0.dp)
        }
    }
}

/**
 * Renders a page's solid [backgroundColor] full-bleed across display insets while applying
 * [paddingMask] only to its foreground [content], preventing edge fades from discoloring
 * dynamically themed page backgrounds.
 */
@Composable
fun PageMaskedContainer(
    backgroundColor: Color = Color.Transparent,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val outerContentPadding = LocalAppContentPadding.current
    val bottomOnlyPadding = remember(outerContentPadding) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateTopPadding() = 0.dp
            override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateBottomPadding() = outerContentPadding.calculateBottomPadding()
        }
    }
    val maskPadding = rememberPaneDisplayMaskPadding()
    val maskColor = if (backgroundColor.alpha >= 1f) {
        backgroundColor
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .then(if (backgroundColor.alpha > 0f) Modifier.background(backgroundColor) else Modifier),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottomOnlyPadding)
                .paddingMask(padding = maskPadding, backgroundColor = maskColor),
            content = content,
        )
    }
}

@Composable
fun Modifier.paddingMask(
    padding: PaddingValues = WindowInsets.forDisplayPadding,
    backgroundColor: Color = Color.Unspecified,
    gradient: Boolean = true,
    progress: () -> Float = { 1f },
): Modifier {
    val layoutDirection = LocalLayoutDirection.current
    if (
        padding.calculateTopPadding() <= 0.dp &&
        padding.calculateBottomPadding() <= 0.dp &&
        padding.calculateLeftPadding(layoutDirection) <= 0.dp &&
        padding.calculateRightPadding(layoutDirection) <= 0.dp
    ) return this

    // An opaque, uniform backdrop can reproduce the fade with SrcOver.
    // Only transparent/unknown backdrops require a full offscreen mask.
    val masked = backgroundColor == Color.Unspecified || backgroundColor.alpha < 1f
    if (masked && !gradient) return drawWithCache {
        // Keep the visible page on its real backdrop. A full-page mask would make
        // descendant blend modes operate against transparency instead of the shader.
        val top = padding.calculateTopPadding().toPx().coerceIn(0f, size.height)
        val bottomStart =
            (size.height - padding.calculateBottomPadding().toPx()).coerceIn(top, size.height)
        val left = padding.calculateLeftPadding(layoutDirection).toPx().coerceIn(0f, size.width)
        val rightStart =
            (size.width - padding.calculateRightPadding(layoutDirection).toPx()).coerceIn(
                left,
                size.width
            )
        val interior = Rect(left, top, rightStart, bottomStart)
        // Disjoint strips preserve the original union mask's opacity at corners.
        val insets = listOf(
            Rect(0f, 0f, size.width, top),
            Rect(0f, bottomStart, size.width, size.height),
            Rect(0f, top, left, bottomStart),
            Rect(rightStart, top, size.width, bottomStart),
        ).filter { it.width > 0f && it.height > 0f }
        val paint = Paint()
        onDrawWithContent {
            val maskProgress = progress().coerceIn(0f, 1f)
            if (maskProgress <= 0f) {
                drawContent()
                return@onDrawWithContent
            }
            if (interior.width > 0f && interior.height > 0f) {
                clipRect(interior.left, interior.top, interior.right, interior.bottom) {
                    this@onDrawWithContent.drawContent()
                }
            }
            paint.alpha = 1f - maskProgress * 0.66f
            for (bounds in insets) {
                drawMaskedInset(bounds, paint)
            }
        }
    }
    val layer =
        if (masked) graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } else this
    return layer.drawWithCache {
        val top = padding.calculateTopPadding().toPx().coerceIn(0f, size.height)
        val bottom = padding.calculateBottomPadding().toPx().coerceIn(0f, size.height)
        val left = padding.calculateLeftPadding(layoutDirection).toPx().coerceIn(0f, size.width)
        val right = padding.calculateRightPadding(layoutDirection).toPx().coerceIn(0f, size.width)

        val topSize = Size(size.width, top)
        val bottomSize = Size(size.width, bottom)
        val leftSize = Size(left, size.height)
        val rightSize = Size(right, size.height)
        val bottomOffset = Offset(0f, size.height - bottom)
        val rightOffset = Offset(size.width - right, 0f)
        // DstOut with a fixed gradient and animated opacity is equivalent to
        // DstIn with animated gradient stops. Keep the shader cached while the
        // sheet moves instead of rebuilding it on every frame.
        val fadeStartFraction = 0.25f
        val edgeColor = if (masked) Color.Black else backgroundColor
        val transparentEdge = edgeColor.copy(alpha = 0f)
        val blendMode = if (masked) BlendMode.DstOut else BlendMode.SrcOver
        // Draw the union once so corners retain the same 50% opacity as the edges.
        val solidMask = if (!gradient) Path().apply {
            if (top > 0f) addRect(Rect(0f, 0f, size.width, top))
            if (bottom > 0f) addRect(Rect(0f, size.height - bottom, size.width, size.height))
            if (left > 0f) addRect(Rect(0f, 0f, left, size.height))
            if (right > 0f) addRect(Rect(size.width - right, 0f, size.width, size.height))
        } else null
        val topMask =
            if (gradient && top > 0f)
                Brush.verticalGradient(
                    0f to edgeColor,
                    fadeStartFraction to edgeColor,
                    1f to transparentEdge,
                    startY = 0f,
                    endY = top,
                )
            else null
        val bottomMask =
            if (gradient && bottom > 0f)
                Brush.verticalGradient(
                    0f to transparentEdge,
                    (1f - fadeStartFraction) to edgeColor,
                    1f to edgeColor,
                    startY = size.height - bottom,
                    endY = size.height,
                )
            else null
        val leftMask =
            if (gradient && left > 0f)
                Brush.horizontalGradient(
                    0f to edgeColor,
                    fadeStartFraction to edgeColor,
                    1f to transparentEdge,
                    startX = 0f,
                    endX = left,
                )
            else null
        val rightMask =
            if (gradient && right > 0f)
                Brush.horizontalGradient(
                    0f to transparentEdge,
                    (1f - fadeStartFraction) to edgeColor,
                    1f to edgeColor,
                    startX = size.width - right,
                    endX = size.width,
                )
            else null

        onDrawWithContent {
            drawContent()

            val maskProgress = progress().coerceIn(0f, 1f)
            if (maskProgress <= 0f) return@onDrawWithContent

            if (solidMask != null) {
                drawPath(solidMask, edgeColor, alpha = maskProgress * 0.66f, blendMode = blendMode)
                return@onDrawWithContent
            }

            if (topMask != null)
                drawRect(
                    brush = topMask,
                    size = topSize,
                    alpha = maskProgress,
                    blendMode = blendMode,
                )
            if (bottomMask != null)
                drawRect(
                    brush = bottomMask,
                    topLeft = bottomOffset,
                    size = bottomSize,
                    alpha = maskProgress,
                    blendMode = blendMode,
                )
            if (leftMask != null)
                drawRect(
                    brush = leftMask,
                    size = leftSize,
                    alpha = maskProgress,
                    blendMode = blendMode,
                )
            if (rightMask != null)
                drawRect(
                    brush = rightMask,
                    topLeft = rightOffset,
                    size = rightSize,
                    alpha = maskProgress,
                    blendMode = blendMode,
                )
        }
    }
}

private fun ContentDrawScope.drawMaskedInset(bounds: Rect, paint: Paint) {
    clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
        drawContext.canvas.saveLayer(bounds, paint)
        try {
            this@drawMaskedInset.drawContent()
        } finally {
            drawContext.canvas.restore()
        }
    }
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

private val CoverOverlayBarWidth: Dp = 4.dp
private val CoverOverlayBarSpacing: Dp = 3.dp
private val CoverOverlayMinHeight: Dp = 12.dp
private val CoverOverlayMaxHeight: Dp = 20.dp

/**
 * Full-cover 50% black scrim with 3 animating white pill bars for small covers and the player queue.
 */
@Composable
internal fun PlayingBarsCoverOverlay(
    animating: Boolean,
    modifier: Modifier = Modifier,
) {
    PlayingBarsCanvas(
        animating = animating,
        barWidth = CoverOverlayBarWidth,
        barSpacing = CoverOverlayBarSpacing,
        minHeight = CoverOverlayMinHeight,
        maxHeight = CoverOverlayMaxHeight,
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .semantics { contentDescription = "Now playing" },
    )
}

/**
 * Circular 50% black badge with 3 animating white pill bars for the bottom-right of big covers.
 */
@Composable
internal fun PlayingBarsBadge(
    animating: Boolean,
    modifier: Modifier = Modifier,
    badgeSize: Dp = 28.dp,
    barWidth: Dp = 3.dp,
    barSpacing: Dp = 2.dp,
    minHeight: Dp = 7.dp,
    maxHeight: Dp = 14.dp,
) {
    PlayingBarsCanvas(
        animating = animating,
        barWidth = barWidth,
        barSpacing = barSpacing,
        minHeight = minHeight,
        maxHeight = maxHeight,
        modifier = modifier
            .size(badgeSize)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.5f))
            .semantics { contentDescription = "Now playing" },
    )
}

@Composable
private fun PlayingBarsCanvas(
    animating: Boolean,
    barWidth: Dp,
    barSpacing: Dp,
    minHeight: Dp,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val transition = if (animating) rememberInfiniteTransition(label = "Playing cover bars") else null
    val bar0 = transition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
            initialStartOffset = StartOffset(0),
        ),
        label = "Playing cover bar 0",
    )
    val bar1 = transition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 535, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
            initialStartOffset = StartOffset(120),
        ),
        label = "Playing cover bar 1",
    )
    val bar2 = transition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 670, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
            initialStartOffset = StartOffset(240),
        ),
        label = "Playing cover bar 2",
    )

    Spacer(
        modifier = modifier.drawBehind {
            val widthPx = barWidth.toPx()
            val spacingPx = barSpacing.toPx()
            val minPx = minHeight.toPx()
            val maxPx = maxHeight.toPx()
            val totalWidth = widthPx * 3f + spacingPx * 2f
            val startX = (size.width - totalWidth) / 2f
            val corner = CornerRadius(widthPx / 2f, widthPx / 2f)
            for (index in 0 until 3) {
                val fraction = when (index) {
                    0 -> bar0?.value ?: 0f
                    1 -> bar1?.value ?: 1f
                    else -> bar2?.value ?: 0f
                }
                val heightPx = lerp(minPx, maxPx, fraction)
                val left = startX + index * (widthPx + spacingPx)
                val top = (size.height - heightPx) / 2f
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(left, top),
                    size = Size(widthPx, heightPx),
                    cornerRadius = corner,
                )
            }
        },
    )
}

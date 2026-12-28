package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
internal fun PlayingBarsCanvas(
    animating: Boolean,
    barWidth: Dp,
    barSpacing: Dp,
    minHeight: Dp,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    reveal: Float = 1f,
) {
    val motionStrength = animateFloatAsState(
        targetValue = if (animating) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "Playing bars motion strength",
    )
    val runTransition by remember(animating) {
        derivedStateOf { animating || motionStrength.value > 0.001f }
    }
    val transition = if (runTransition) rememberInfiniteTransition(label = "Playing cover bars") else null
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
            val strength = motionStrength.value
            val slideOffsetPx = 6.dp.toPx()
            for (index in 0 until 3) {
                val appearance = if (reveal >= 1f) {
                    1f
                } else {
                    val start = 0.2f + index * 0.08f
                    val f = ((reveal - start) / 0.6f).coerceIn(0f, 1f)
                    f * f * (3f - 2f * f)
                }
                if (appearance <= 0.001f) continue
                val animated = when (index) {
                    0 -> bar0?.value ?: 0f
                    1 -> bar1?.value ?: 1f
                    else -> bar2?.value ?: 0f
                }
                val scale = 0.6f + 0.4f * appearance
                val drawWidth = widthPx * scale
                val activeHeightPx = lerp(minPx, maxPx, animated)
                val heightPx = lerp(widthPx, activeHeightPx, strength) * scale
                val left = startX + index * (widthPx + spacingPx) + (widthPx - drawWidth) / 2f
                val top = (size.height - heightPx) / 2f + slideOffsetPx * (1f - appearance)
                val drawCorner = if (scale == 1f) corner else CornerRadius(drawWidth / 2f, drawWidth / 2f)
                drawRoundRect(
                    color = color.copy(alpha = color.alpha * appearance),
                    topLeft = Offset(left, top),
                    size = Size(drawWidth, heightPx),
                    cornerRadius = drawCorner,
                )
            }
        },
    )
}

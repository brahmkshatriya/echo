package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal val LocalBackgroundContentVisible = compositionLocalOf { true }

private const val PLAYING_BARS_FRAME_INTERVAL_NANOS = 33_000_000L
private const val PLAYING_BARS_FRAME_SLEEP_MS = 28L
private const val BAR_0_DURATION_MS = 400L
private const val BAR_1_DURATION_MS = 535L
private const val BAR_2_DURATION_MS = 670L
private const val BAR_1_OFFSET_MS = 120L
private const val BAR_2_OFFSET_MS = 240L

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
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val windowVisible = lifecycleState.isAtLeast(Lifecycle.State.STARTED) && LocalBackgroundContentVisible.current
    val activeAnimating = animating && windowVisible
    val motionStrength = animateFloatAsState(
        targetValue = if (activeAnimating) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "Playing bars motion strength",
    )
    val runTransition by remember(activeAnimating, windowVisible) {
        derivedStateOf { windowVisible && (activeAnimating || motionStrength.value > 0.001f) }
    }
    val elapsedMsState = remember { mutableLongStateOf(0L) }
    LaunchedEffect(runTransition) {
        if (!runTransition) return@LaunchedEffect
        var startNanos = Long.MIN_VALUE
        var lastDrawNanos = 0L
        while (coroutineContext.isActive) {
            var sleepMs = 0L
            withFrameNanos { now ->
                if (startNanos == Long.MIN_VALUE) startNanos = now
                val sinceLast = if (lastDrawNanos == 0L) Long.MAX_VALUE else now - lastDrawNanos
                if (sinceLast < PLAYING_BARS_FRAME_INTERVAL_NANOS) {
                    sleepMs = ((PLAYING_BARS_FRAME_INTERVAL_NANOS - sinceLast) / 1_000_000L - 2L)
                        .coerceAtLeast(1L)
                    return@withFrameNanos
                }
                lastDrawNanos = now
                elapsedMsState.longValue = (now - startNanos) / 1_000_000L
                sleepMs = PLAYING_BARS_FRAME_SLEEP_MS
            }
            if (sleepMs > 0L) delay(sleepMs.milliseconds)
        }
    }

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
            val elapsedMs = if (runTransition) elapsedMsState.longValue else -1L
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
                val animated = if (elapsedMs >= 0L) {
                    playingBarWave(index, elapsedMs)
                } else if (index == 1) {
                    1f
                } else {
                    0f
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

private fun playingBarWave(index: Int, elapsedMs: Long): Float {
    val durationMs: Long
    val offsetMs: Long
    when (index) {
        0 -> {
            durationMs = BAR_0_DURATION_MS
            offsetMs = 0L
        }
        1 -> {
            durationMs = BAR_1_DURATION_MS
            offsetMs = BAR_1_OFFSET_MS
        }
        else -> {
            durationMs = BAR_2_DURATION_MS
            offsetMs = BAR_2_OFFSET_MS
        }
    }
    val cycle = (elapsedMs + offsetMs) % (durationMs * 2L)
    val linear = if (cycle <= durationMs) {
        cycle.toFloat() / durationMs
    } else {
        (durationMs * 2L - cycle).toFloat() / durationMs
    }
    return FastOutSlowInEasing.transform(linear.coerceIn(0f, 1f))
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.AnimationConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private val DefaultMarqueeStartFade: Dp = 6.dp
private val DefaultMarqueeEndFade: Dp = 10.dp
private val DefaultMarqueeVelocity: Dp = 30.dp
private val MinMarqueeSpacing: Dp = 24.dp
private const val DEFAULT_MARQUEE_DELAY_MILLIS: Long = 1_200L
private const val MAX_MARQUEE_FRAME_DELTA_NANOS: Long = 100_000_000L
private const val MARQUEE_FRAME_INTERVAL_NANOS: Long = 16_000_000L
private const val MARQUEE_FRAME_SLEEP_MS: Long = 12L
private const val NANOS_PER_SECOND: Double = 1_000_000_000.0
private val MarqueeEraseStartColors: List<Color> = listOf(Color.Black, Color.Transparent)
private val MarqueeEraseEndColors: List<Color> = listOf(Color.Transparent, Color.Black)

private class MarqueeMeasuredWidths {
    var availableWidthPx: Int = 0
    var contentWidthPx: Int = 0
    var isOffscreenLayer: Boolean = false

    val isOverflowing: Boolean
        get() = availableWidthPx in 1..<contentWidthPx
}

/**
 * Single-line marquee container with soft fading edges that activate only when [content] overflows
 * the available width. Uses a frame-driven offset that always resets synchronously to zero when
 * inactive or cancelled, avoiding stuck mid-scroll offsets.
 */
@Composable
internal fun FadedMarqueeBox(
    modifier: Modifier = Modifier,
    active: Boolean = true,
    resetKey: Any? = null,
    startFade: Dp = DefaultMarqueeStartFade,
    endFade: Dp = DefaultMarqueeEndFade,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val measured = remember { MarqueeMeasuredWidths() }
    val availableWidthState = remember { mutableIntStateOf(0) }
    val contentWidthState = remember { mutableIntStateOf(0) }
    val overflowingLayerState = remember { mutableStateOf(false) }
    val offsetPxState = remember { mutableFloatStateOf(0f) }

    val availableWidthPx = availableWidthState.intValue
    val contentWidthPx = contentWidthState.intValue
    val overflowing = availableWidthPx in 1..<contentWidthPx
    val spacingPx = remember(availableWidthPx, density) {
        with(density) { maxOf(availableWidthPx / 3f, MinMarqueeSpacing.toPx()) }
    }
    val cyclePx = contentWidthPx + spacingPx

    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val effectiveActive = active && lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    LaunchedEffect(effectiveActive, overflowing, resetKey, contentWidthPx, availableWidthPx, density) {
        offsetPxState.floatValue = 0f
        if (!effectiveActive || !overflowing) return@LaunchedEffect
        val velocityPxPerSec = with(density) { DefaultMarqueeVelocity.toPx() }.coerceAtLeast(1f)
        runMarqueeScrollLoop(
            cyclePx = cyclePx,
            velocityPxPerSec = velocityPxPerSec,
            onOffsetChanged = { offsetPxState.floatValue = it },
        )
    }

    Layout(
        modifier = modifier
            .onGloballyPositioned {
                // Commit measured widths after the measure/placement pass finishes so writing
                // snapshot state observed by fadedMarqueeScrollDraw never leaves a pending
                // graphicsLayer invalidation mid-placement.
                if (availableWidthState.intValue != measured.availableWidthPx) {
                    availableWidthState.intValue = measured.availableWidthPx
                }
                if (contentWidthState.intValue != measured.contentWidthPx) {
                    contentWidthState.intValue = measured.contentWidthPx
                }
                val isOverflowing = measured.isOverflowing
                if (overflowingLayerState.value != isOverflowing) {
                    overflowingLayerState.value = isOverflowing
                }
            }
            .fadedMarqueeScrollDraw(
                measured = measured,
                overflowingLayerState = overflowingLayerState,
                offsetPx = { offsetPxState.floatValue },
                startFade = startFade,
                endFade = endFade,
            ),
        content = content,
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity)
        val placeable = measurables.single().measure(childConstraints)
        val availWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
        measured.availableWidthPx = availWidth
        measured.contentWidthPx = placeable.width
        val layoutWidth = if (constraints.hasBoundedWidth && placeable.width > availWidth) {
            availWidth
        } else {
            placeable.width.coerceIn(constraints.minWidth, constraints.maxWidth)
        }
        layout(layoutWidth, placeable.height) {
            placeable.place(0, 0)
        }
    }
}

private suspend fun runMarqueeScrollLoop(
    cyclePx: Float,
    velocityPxPerSec: Float,
    onOffsetChanged: (Float) -> Unit,
) {
    val scrollDurationNanos = ((cyclePx / velocityPxPerSec) * NANOS_PER_SECOND)
        .toLong()
        .coerceAtLeast(1L)
    try {
        while (coroutineContext.isActive) {
            onOffsetChanged(0f)
            delay(DEFAULT_MARQUEE_DELAY_MILLIS.milliseconds)
            var scrollElapsed = 0L
            var lastFrameNanos = AnimationConstants.UnspecifiedTime
            while (coroutineContext.isActive && scrollElapsed < scrollDurationNanos) {
                var sleepMs = 0L
                withFrameNanos { frameNanos ->
                    if (lastFrameNanos == AnimationConstants.UnspecifiedTime) {
                        lastFrameNanos = frameNanos
                        return@withFrameNanos
                    }
                    val rawDelta = frameNanos - lastFrameNanos
                    if (rawDelta < MARQUEE_FRAME_INTERVAL_NANOS) {
                        sleepMs = ((MARQUEE_FRAME_INTERVAL_NANOS - rawDelta) / 1_000_000L - 2L)
                            .coerceAtLeast(1L)
                        return@withFrameNanos
                    }
                    val deltaNanos = rawDelta.coerceIn(0L, MAX_MARQUEE_FRAME_DELTA_NANOS)
                    lastFrameNanos = frameNanos
                    scrollElapsed += deltaNanos
                    if (scrollElapsed >= scrollDurationNanos) {
                        onOffsetChanged(0f)
                        return@withFrameNanos
                    }
                    val progress = (scrollElapsed.toDouble() / scrollDurationNanos.toDouble())
                        .coerceIn(0.0, 1.0)
                    onOffsetChanged(progress.toFloat() * cyclePx)
                    sleepMs = MARQUEE_FRAME_SLEEP_MS
                }
                if (sleepMs > 0L) delay(sleepMs.milliseconds)
            }
        }
    } finally {
        onOffsetChanged(0f)
    }
}

private fun Modifier.fadedMarqueeScrollDraw(
    measured: MarqueeMeasuredWidths,
    overflowingLayerState: State<Boolean>,
    offsetPx: () -> Float,
    startFade: Dp,
    endFade: Dp,
): Modifier = graphicsLayer {
    // Subscribe to post-layout overflow transitions (when text changes while outer bounds stay
    // fixed) while using the synchronously measured flag so offscreen compositing is enabled on
    // the very first overflowing frame without stale state reads.
    val subscribedOverflowing = overflowingLayerState.value
    val overflowing = measured.isOverflowing || (measured.availableWidthPx <= 0 && subscribedOverflowing)
    compositingStrategy = if (overflowing) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    measured.isOffscreenLayer = overflowing
}.drawWithCache {
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val leftFade = if (isRtl) endFade else startFade
    val rightFade = if (isRtl) startFade else endFade
    val leftPx = leftFade.toPx().coerceIn(0f, size.width / 4f)
    val rightPx = rightFade.toPx().coerceIn(0f, size.width / 4f)
    val minSpacingPx = MinMarqueeSpacing.toPx()
    val leftBrush = if (leftPx > 0f) {
        Brush.horizontalGradient(
            colors = MarqueeEraseStartColors,
            startX = 0f,
            endX = leftPx,
        )
    } else {
        null
    }
    val rightBrush = if (rightPx > 0f) {
        Brush.horizontalGradient(
            colors = MarqueeEraseEndColors,
            startX = size.width - rightPx,
            endX = size.width,
        )
    } else {
        null
    }
    val leftSize = Size(leftPx, size.height)
    val rightTopLeft = Offset(size.width - rightPx, 0f)
    val rightSize = Size(rightPx, size.height)

    onDrawWithContent {
        // Read live widths measured in the current frame's layout pass so newly overflowing text
        // never flashes unclipped over neighboring controls before composition state catches up.
        val currentContentWidth = measured.contentWidthPx
        val isOverflowing = measured.isOverflowing
        if (!isOverflowing) {
            clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height) {
                this@onDrawWithContent.drawContent()
            }
            return@onDrawWithContent
        }
        val spacingPx = maxOf(size.width / 3f, minSpacingPx)
        val cyclePx = currentContentWidth + spacingPx
        val offset = offsetPx().coerceIn(0f, cyclePx)
        drawMarqueeCopies(
            isRtl = isRtl,
            contentWidthPx = currentContentWidth,
            cyclePx = cyclePx,
            offset = offset,
        )
        if (measured.isOffscreenLayer) {
            drawMarqueeEdgeFades(
                isRtl = isRtl,
                offset = offset,
                contentWidthPx = currentContentWidth,
                cyclePx = cyclePx,
                leftPx = leftPx,
                rightPx = rightPx,
                leftBrush = leftBrush,
                rightBrush = rightBrush,
                leftSize = leftSize,
                rightTopLeft = rightTopLeft,
                rightSize = rightSize,
            )
        }
    }
}

private fun ContentDrawScope.drawMarqueeCopies(
    isRtl: Boolean,
    contentWidthPx: Int,
    cyclePx: Float,
    offset: Float,
) {
    clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height) {
        if (!isRtl) {
            if (offset < contentWidthPx) {
                translate(left = -offset) { this@drawMarqueeCopies.drawContent() }
            }
            val secondX = cyclePx - offset
            if (secondX < size.width) {
                translate(left = secondX) { this@drawMarqueeCopies.drawContent() }
            }
        } else {
            val firstX = size.width - contentWidthPx + offset
            if (firstX < size.width) {
                translate(left = firstX) { this@drawMarqueeCopies.drawContent() }
            }
            val secondX = firstX - cyclePx
            if (secondX + contentWidthPx > 0f) {
                translate(left = secondX) { this@drawMarqueeCopies.drawContent() }
            }
        }
    }
}

private fun marqueeLeadingFadeAlpha(
    offset: Float,
    contentWidthPx: Int,
    cyclePx: Float,
    leadingPx: Float,
): Float {
    if (leadingPx <= 0f || offset <= 0f || contentWidthPx <= 0) return 0f
    val contentEnd = contentWidthPx.toFloat()
    if (offset <= contentEnd) {
        return smoothStep((offset / leadingPx).coerceIn(0f, 1f))
    }
    // Copy 1 has exited the leading edge; smoothly fade the leading mask out across the
    // blank spacing gap before Copy 2 reaches the leading fade zone so Copy 2 settles crisply
    // at offset = 0 without dimming or flickering on cycle wrap.
    val spacingPx = (cyclePx - contentEnd).coerceAtLeast(0f)
    val exitSpan = minOf(leadingPx, (spacingPx - leadingPx).coerceAtLeast(0f))
    if (exitSpan <= 0f) return 0f
    return smoothStep(((contentEnd + exitSpan - offset) / exitSpan).coerceIn(0f, 1f))
}

private fun smoothStep(t: Float): Float {
    val clamped = t.coerceIn(0f, 1f)
    return clamped * clamped * (3f - 2f * clamped)
}

private fun ContentDrawScope.drawMarqueeEdgeFades(
    isRtl: Boolean,
    offset: Float,
    contentWidthPx: Int,
    cyclePx: Float,
    leftPx: Float,
    rightPx: Float,
    leftBrush: Brush?,
    rightBrush: Brush?,
    leftSize: Size,
    rightTopLeft: Offset,
    rightSize: Size,
) {
    val leadingPx = if (isRtl) rightPx else leftPx
    val leadingAlpha = marqueeLeadingFadeAlpha(
        offset = offset,
        contentWidthPx = contentWidthPx,
        cyclePx = cyclePx,
        leadingPx = leadingPx,
    )
    if (!isRtl) {
        if (leftBrush != null && leadingAlpha > 0.001f) {
            drawRect(
                brush = leftBrush,
                size = leftSize,
                alpha = leadingAlpha,
                blendMode = BlendMode.DstOut,
            )
        }
        if (rightBrush != null) {
            drawRect(
                brush = rightBrush,
                topLeft = rightTopLeft,
                size = rightSize,
                blendMode = BlendMode.DstOut,
            )
        }
    } else {
        if (leftBrush != null) {
            drawRect(
                brush = leftBrush,
                size = leftSize,
                blendMode = BlendMode.DstOut,
            )
        }
        if (rightBrush != null && leadingAlpha > 0.001f) {
            drawRect(
                brush = rightBrush,
                topLeft = rightTopLeft,
                size = rightSize,
                alpha = leadingAlpha,
                blendMode = BlendMode.DstOut,
            )
        }
    }
}

internal fun Modifier.fadedMarqueeEdge(
    isEnabled: () -> Boolean,
    startFade: Dp,
    endFade: Dp,
): Modifier = graphicsLayer {
    compositingStrategy = if (isEnabled()) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithCache {
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val leftFade = if (isRtl) endFade else startFade
    val rightFade = if (isRtl) startFade else endFade
    val leftPx = leftFade.toPx().coerceIn(0f, size.width / 4f)
    val rightPx = rightFade.toPx().coerceIn(0f, size.width / 4f)
    val leftBrush = if (leftPx > 0f) {
        Brush.horizontalGradient(
            colors = MarqueeEraseStartColors,
            startX = 0f,
            endX = leftPx,
        )
    } else {
        null
    }
    val rightBrush = if (rightPx > 0f) {
        Brush.horizontalGradient(
            colors = MarqueeEraseEndColors,
            startX = size.width - rightPx,
            endX = size.width,
        )
    } else {
        null
    }
    val leftSize = Size(leftPx, size.height)
    val rightTopLeft = Offset(size.width - rightPx, 0f)
    val rightSize = Size(rightPx, size.height)

    onDrawWithContent {
        drawContent()
        if (!isEnabled()) return@onDrawWithContent
        if (leftBrush != null) {
            drawRect(
                brush = leftBrush,
                size = leftSize,
                blendMode = BlendMode.DstOut,
            )
        }
        if (rightBrush != null) {
            drawRect(
                brush = rightBrush,
                topLeft = rightTopLeft,
                size = rightSize,
                blendMode = BlendMode.DstOut,
            )
        }
    }
}

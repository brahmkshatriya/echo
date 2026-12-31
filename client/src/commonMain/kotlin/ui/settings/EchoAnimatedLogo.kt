package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

private const val LOGO_TOTAL_DURATION_MS = 1750
private const val LOGO_VIEWPORT_MIN = 20f
private const val LOGO_VIEWPORT_SPAN = 64f
private const val MONO_LOGO_VIEWPORT_MIN = 28f
private const val MONO_LOGO_VIEWPORT_SPAN = 48f
private const val LOGO_PIVOT = 52f

private val AccelerateEasing = CubicBezierEasing(0.4f, 0f, 1f, 1f)
private val DecelerateEasing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

private val EchoLogoContainerColor = Color(0xFF111111)

private const val LOGO_MOUNT_DELAY_MS = 220L
private val LogoGradientColors = arrayOf(
    0.33f to Color(0xFF8DE1FA),
    0.50f to Color(0xFF22BBFF),
    0.66f to Color(0xFF5C9EF9),
)
private val LogoGradientBrush = Brush.linearGradient(
    colorStops = LogoGradientColors,
    start = Offset.Zero,
    end = Offset(104f, 104f),
)

private const val FLOWER_OUTER_PATH =
    "M 70 41.607 C 70 32.37 60 26.596 52 31.215 C 44 26.596 34 32.37 34 41.607 " +
        "L 33.631 41.829 C 26.002 46.585 26.125 57.845 34 62.392 L 34.007 62.822 " +
        "C 34.307 71.665 43.816 77.155 51.624 72.993 L 52 72.784 " +
        "C 59.875 77.331 69.689 71.807 69.993 62.822 L 70 62.392 " +
        "C 77.875 57.845 77.998 46.585 70.369 41.829 L 70 41.607 Z"

private const val FLOWER_RING_GAP_PATH =
    "M 41.012 62.749 C 41.252 66.27 45.017 68.443 48.186 66.89 L 48.5 66.723 " +
        "L 52 64.702 L 55.5 66.723 C 58.729 68.587 62.741 66.388 62.988 62.749 " +
        "L 63 62.393 L 63 58.351 L 66.5 56.33 C 69.729 54.466 69.83 49.892 66.803 47.859 " +
        "L 66.5 47.67 L 63 45.649 L 63 41.607 C 62.999 37.759 58.833 35.353 55.5 37.277 " +
        "L 52 39.297 L 48.5 37.277 C 45.167 35.353 41.001 37.758 41 41.607 L 41 45.649 " +
        "L 37.5 47.67 L 37.197 47.859 C 34.17 49.892 34.271 54.466 37.5 56.33 " +
        "L 41 58.351 L 41 62.393 L 41.012 62.749 Z " +
        "M 67 43.339 L 68.499 44.205 C 74.405 47.616 74.499 56.061 68.778 59.628 " +
        "L 68.5 59.794 L 67 60.66 L 67 62.393 C 67 69.321 59.5 73.651 53.5 70.187 " +
        "L 53.499 70.186 L 52 69.32 L 50.501 70.186 L 50.5 70.187 " +
        "C 44.5 73.651 37.001 69.321 37 62.393 L 37 60.66 L 35.5 59.794 " +
        "C 29.5 56.33 29.5 47.669 35.5 44.205 L 37 43.339 L 37 41.607 " +
        "C 37.001 34.68 44.5 30.349 50.5 33.813 L 52 34.679 L 53.5 33.813 " +
        "C 59.5 30.349 66.999 34.679 67 41.607 L 67 43.339 Z"

private const val PLAY_TRIANGLE_PATH =
    "M 60 50.268 C 61.333 51.038 61.333 52.962 60 53.732 L 54.75 56.763 " +
        "C 53 57.773 51.25 58.784 49.5 59.794 C 48.167 60.564 46.5 59.602 46.5 58.062 " +
        "C 46.5 54.021 46.5 49.979 46.5 45.938 C 46.5 44.398 48.167 43.436 49.5 44.206 " +
        "C 50.667 44.88 51.833 45.553 53 46.227 C 54.167 46.9 55.333 47.574 56.5 48.247 " +
        "L 60 50.268 Z"

private const val NOTE_HEAD_PATH =
    "M 58.951 51.194 C 59.288 51.632 59.289 52.342 58.953 52.781 L 56.912 55.449 " +
        "C 56.571 55.933 56.153 56.375 55.659 56.755 C 53.033 58.776 49.266 58.285 47.245 55.659 " +
        "C 45.224 53.033 45.715 49.266 48.341 47.245 C 50.967 45.224 54.734 45.715 56.755 48.341 " +
        "C 56.768 48.358 56.781 48.376 56.794 48.393 C 56.801 48.402 56.809 48.411 56.816 48.42 " +
        "L 58.951 51.194 Z"

private const val NOTE_STEM_FROM_PATH =
    "M 55.6 46 L 54.601 46 C 54.048 46 53.639 46.144 53.687 46.322 " +
        "L 54.586 49.678 C 54.634 49.856 55.12 50 55.672 50 L 56.672 50 " +
        "C 57.224 50 57.633 49.856 57.585 49.678 L 56.686 46.322 " +
        "C 56.639 46.144 56.152 46 55.6 46 Z"

private const val NOTE_STEM_TO_PATH =
    "M 53.456 38 L 52.457 38 C 51.905 38 51.573 38.433 51.716 38.966 " +
        "L 54.414 49.034 C 54.556 49.567 55.12 50 55.672 50 L 56.672 50 " +
        "C 57.224 50 57.556 49.567 57.413 49.034 L 54.715 38.966 " +
        "C 54.572 38.433 54.009 38 53.456 38 Z"

private const val NOTE_FLAG_FROM_PATH =
    "M 53.323 38 L 51.69 38 C 51.561 38 51.573 38.433 51.716 38.966 " +
        "L 52.806 43.034 C 52.949 43.567 53.169 44 53.298 44 L 54.931 44 " +
        "C 55.06 44 55.048 43.567 54.905 43.034 L 53.815 38.966 " +
        "C 53.672 38.433 53.452 38 53.323 38 Z"

private const val NOTE_FLAG_TO_PATH =
    "M 59.457 38 L 52.457 38 C 51.905 38 51.573 38.433 51.716 38.966 " +
        "L 52.806 43.034 C 52.949 43.567 53.512 44 54.065 44 L 61.065 44 " +
        "C 61.617 44 61.949 43.567 61.806 43.034 L 60.716 38.966 " +
        "C 60.573 38.433 60.009 38 59.457 38 Z"

private class EchoLogoGeometry {
    val flowerOuterPath = PathParser().parsePathString(FLOWER_OUTER_PATH).toPath()
    val flowerRingGapPath = PathParser().parsePathString(FLOWER_RING_GAP_PATH).toPath().apply {
        fillType = PathFillType.EvenOdd
    }
    val playPath = PathParser().parsePathString(PLAY_TRIANGLE_PATH).toPath()
    val playNodes = PathParser().parsePathString(PLAY_TRIANGLE_PATH).toNodes()
    val noteHeadNodes = PathParser().parsePathString(NOTE_HEAD_PATH).toNodes()
    val stemFromNodes = PathParser().parsePathString(NOTE_STEM_FROM_PATH).toNodes()
    val stemToNodes = PathParser().parsePathString(NOTE_STEM_TO_PATH).toNodes()
    val flagFromNodes = PathParser().parsePathString(NOTE_FLAG_FROM_PATH).toNodes()
    val flagToNodes = PathParser().parsePathString(NOTE_FLAG_TO_PATH).toNodes()

    val scratchPlayPath = Path()
    val scratchStemPath = Path()
    val scratchFlagPath = Path()
}

/**
 * Cross-platform recreation of Echo's animated splash logo (`art_splash_anim.xml`):
 * a 6-lobed cyan-blue gradient flower whose center play icon morphs into an eighth note and back.
 * Plays once on mount and replays on tap with the classic Echo easter-egg callback.
 */
@Composable
internal fun EchoAnimatedLogo(
    size: Dp = 80.dp,
    onEasterEggMessage: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val geometry = remember { EchoLogoGeometry() }
    val timelineMs = remember { Animatable(0f) }
    var replayTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(replayTrigger) {
        timelineMs.snapTo(0f)
        if (replayTrigger == 0) {
            delay(LOGO_MOUNT_DELAY_MS.milliseconds)
        }
        timelineMs.animateTo(
            targetValue = LOGO_TOTAL_DURATION_MS.toFloat(),
            animationSpec = tween(
                durationMillis = LOGO_TOTAL_DURATION_MS,
                easing = LinearEasing,
            ),
        )
    }

    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(EchoLogoContainerColor)
            .semantics {
                contentDescription = "Echo logo"
                role = Role.Button
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) {
                replayTrigger++
                pickEasterEggMessage()?.let { msg -> onEasterEggMessage?.invoke(msg) }
            },
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                },
        ) {
            drawEchoLogoFrame(
                timeMs = timelineMs.value,
                geometry = geometry,
            )
        }
    }
}

/**
 * Monochrome 24.dp primary-tinted Echo app icon for main route top bars.
 * Tapping refreshes the active page; holding animates the logo continuously until released.
 */
@Composable
internal fun EchoMonoTopBarLogoButton(
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp,
) {
    val geometry = remember { EchoLogoGeometry() }
    val timelineMs = remember { Animatable(0f) }
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val latestIsPressed by rememberUpdatedState(isPressed)
    var isHolding by remember { mutableStateOf(false) }
    var animateRequests by remember { mutableIntStateOf(0) }

    LaunchedEffect(isPressed) {
        if (!isPressed) {
            isHolding = false
        }
    }

    LaunchedEffect(timelineMs) {
        var handledRequests = 0
        while (true) {
            snapshotFlow { isHolding || animateRequests > handledRequests }.first { it }
            do {
                handledRequests = animateRequests
                timelineMs.snapTo(0f)
                timelineMs.animateTo(
                    targetValue = LOGO_TOTAL_DURATION_MS.toFloat(),
                    animationSpec = tween(
                        durationMillis = LOGO_TOTAL_DURATION_MS,
                        easing = LinearEasing,
                    ),
                )
            } while (isHolding || animateRequests > handledRequests)
            timelineMs.snapTo(0f)
        }
    }

    val tint = colorScheme.primary
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(CircleShape)
            .semantics { contentDescription = "Echo" }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, radius = 20.dp),
                role = Role.Button,
                onClickLabel = "Refresh page",
                onLongClickLabel = "Animate Echo logo",
                onClick = onRefresh,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (latestIsPressed) {
                        isHolding = true
                    }
                    animateRequests++
                },
            ),
    ) {
        Canvas(
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                },
        ) {
            drawEchoLogoFrame(
                timeMs = timelineMs.value,
                geometry = geometry,
                viewportMin = MONO_LOGO_VIEWPORT_MIN,
                viewportSpan = MONO_LOGO_VIEWPORT_SPAN,
                monoTint = tint,
            )
        }
    }
}

private fun pickEasterEggMessage(): String? = when (Random.nextInt(10)) {
    0 -> "Ooo what do we have here?"
    2 -> "Nothing to see here."
    4 -> "https://files.catbox.moe/erdviv.mp4"
    6 -> "Ye 👍"
    8 -> "habedabedida ye👍"
    else -> null
}

private fun DrawScope.drawEchoLogoFrame(
    timeMs: Float,
    geometry: EchoLogoGeometry,
    viewportMin: Float = LOGO_VIEWPORT_MIN,
    viewportSpan: Float = LOGO_VIEWPORT_SPAN,
    monoTint: Color? = null,
) {
    val scaleFactor = minOf(size.width, size.height) / viewportSpan
    val offsetX = (size.width - viewportSpan * scaleFactor) / 2f - viewportMin * scaleFactor
    val offsetY = (size.height - viewportSpan * scaleFactor) / 2f - viewportMin * scaleFactor
    val pivot = Offset(LOGO_PIVOT, LOGO_PIVOT)

    val flowerRotation = 120f * (
        segmentProgress(timeMs, 0f, 750f, FastOutSlowInEasing) +
            segmentProgress(timeMs, 1000f, 1750f, FastOutSlowInEasing)
        )

    val playMorph = pingPongProgress(timeMs, 0f, 300f, 1350f, 1650f, LinearEasing)
    val playRotation = -52.42f * pingPongProgress(timeMs, 0f, 300f, 1350f, 1650f, FastOutSlowInEasing)

    val groupTx = -2f * pingPongProgress(timeMs, 0f, 600f, 1150f, 1750f, FastOutSlowInEasing)
    val groupTy = 4f * pingPongProgress(timeMs, 0f, 600f, 1150f, 1750f, FastOutSlowInEasing)
    val groupScale = 1f +
        0.05f * pulseProgress(timeMs, 100f, 600f, 750f) +
        0.05f * pulseProgress(timeMs, 1300f, 1600f, 1750f)

    val showStem = timeMs in 300f..1350f
    val stemMorph = pingPongProgress(timeMs, 300f, 450f, 1200f, 1350f, FastOutSlowInEasing)

    val showFlag = timeMs in 450f..1200f
    val flagMorph = pingPongProgress(timeMs, 450f, 750f, 1000f, 1200f, FastOutSlowInEasing)
    val centerPlayPath = if (playMorph <= 0.0001f) {
        geometry.playPath
    } else {
        lerpPathNodes(
            from = geometry.playNodes,
            to = geometry.noteHeadNodes,
            fraction = playMorph,
            outPath = geometry.scratchPlayPath,
        )
        geometry.scratchPlayPath
    }

    val flowerBaseColor = monoTint ?: Color.White
    translate(left = offsetX, top = offsetY) {
        scale(scale = scaleFactor, pivot = Offset.Zero) {
            rotate(degrees = flowerRotation, pivot = pivot) {
                drawPath(path = geometry.flowerOuterPath, color = flowerBaseColor)
                drawPath(
                    path = geometry.flowerRingGapPath,
                    color = Color.Black,
                    blendMode = BlendMode.DstOut,
                )
            }

            translate(left = groupTx, top = groupTy) {
                scale(scale = groupScale, pivot = pivot) {
                    if (showFlag) {
                        lerpPathNodes(
                            from = geometry.flagFromNodes,
                            to = geometry.flagToNodes,
                            fraction = flagMorph,
                            outPath = geometry.scratchFlagPath,
                        )
                        drawPath(
                            path = geometry.scratchFlagPath,
                            color = Color.Black,
                            blendMode = BlendMode.DstOut,
                        )
                    }
                    if (showStem) {
                        lerpPathNodes(
                            from = geometry.stemFromNodes,
                            to = geometry.stemToNodes,
                            fraction = stemMorph,
                            outPath = geometry.scratchStemPath,
                        )
                        drawPath(
                            path = geometry.scratchStemPath,
                            color = Color.Black,
                            blendMode = BlendMode.DstOut,
                        )
                    }
                    rotate(degrees = playRotation, pivot = pivot) {
                        drawPath(
                            path = centerPlayPath,
                            color = Color.Black,
                            blendMode = BlendMode.DstOut,
                        )
                    }
                }
            }

            if (monoTint == null) {
                drawRect(
                    brush = LogoGradientBrush,
                    topLeft = Offset.Zero,
                    size = Size(104f, 104f),
                    blendMode = BlendMode.SrcIn,
                )
            }
        }
    }
}

private fun segmentProgress(
    timeMs: Float,
    startMs: Float,
    endMs: Float,
    easing: Easing,
): Float {
    if (timeMs <= startMs) return 0f
    if (timeMs >= endMs) return 1f
    val fraction = ((timeMs - startMs) / (endMs - startMs)).coerceIn(0f, 1f)
    return easing.transform(fraction)
}

private fun pingPongProgress(
    timeMs: Float,
    inStartMs: Float,
    inEndMs: Float,
    outStartMs: Float,
    outEndMs: Float,
    easing: Easing,
): Float = when {
    timeMs <= inStartMs -> 0f
    timeMs < inEndMs -> easing.transform(((timeMs - inStartMs) / (inEndMs - inStartMs)).coerceIn(0f, 1f))
    timeMs <= outStartMs -> 1f
    timeMs < outEndMs -> 1f - easing.transform(((timeMs - outStartMs) / (outEndMs - outStartMs)).coerceIn(0f, 1f))
    else -> 0f
}

private fun pulseProgress(
    timeMs: Float,
    riseStartMs: Float,
    peakMs: Float,
    fallEndMs: Float,
): Float = when {
    timeMs <= riseStartMs || timeMs >= fallEndMs -> 0f
    timeMs < peakMs -> AccelerateEasing.transform(((timeMs - riseStartMs) / (peakMs - riseStartMs)).coerceIn(0f, 1f))
    else -> 1f - DecelerateEasing.transform(((timeMs - peakMs) / (fallEndMs - peakMs)).coerceIn(0f, 1f))
}

private fun lerpPathNodes(
    from: List<PathNode>,
    to: List<PathNode>,
    fraction: Float,
    outPath: Path,
) {
    outPath.rewind()
    val count = minOf(from.size, to.size)
    for (i in 0 until count) {
        val a = from[i]
        val b = to[i]
        when (a) {
            is PathNode.MoveTo if b is PathNode.MoveTo -> outPath.moveTo(
                lerp(a.x, b.x, fraction),
                lerp(a.y, b.y, fraction),
            )
            is PathNode.LineTo if b is PathNode.LineTo -> outPath.lineTo(
                lerp(a.x, b.x, fraction),
                lerp(a.y, b.y, fraction),
            )
            is PathNode.CurveTo if b is PathNode.CurveTo -> outPath.cubicTo(
                lerp(a.x1, b.x1, fraction),
                lerp(a.y1, b.y1, fraction),
                lerp(a.x2, b.x2, fraction),
                lerp(a.y2, b.y2, fraction),
                lerp(a.x3, b.x3, fraction),
                lerp(a.y3, b.y3, fraction),
            )
            is PathNode.Close if b is PathNode.Close -> outPath.close()
            else -> Unit
        }
    }
}

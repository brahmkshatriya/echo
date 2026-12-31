package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathIterator
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val OUTLINE_LOADING_DURATION_MILLIS = 5_400
private const val MORPHING_BUTTON_ICON_RATIO = 30f / 52f

private class VisibleOutlineArc {
    var start = 0f
    var sweep = 0f
    var hasDrawn = false
}

internal fun forwardOutlineStart(
    sourceStart: Float,
    sourceSweep: Float,
    targetStart: Float,
    targetSweep: Float,
) = targetStart + ceil(
    maxOf(
        sourceStart - targetStart,
        sourceStart + sourceSweep - targetStart - targetSweep,
    )
)

private class OutlineArcTransition(
    visibleArc: VisibleOutlineArc,
    initialTargetStart: Float,
    initialTargetSweep: Float,
) {
    val start = visibleArc.start
    val sweep = visibleArc.sweep
    val fraction = Animatable(if (visibleArc.hasDrawn) 0f else 1f)
    private val forwardTargetStart =
        forwardOutlineStart(start, sweep, initialTargetStart, initialTargetSweep)
    val travel = maxOf(
        forwardTargetStart - start,
        forwardTargetStart + initialTargetSweep - start - sweep,
    ).coerceAtLeast(0f)
    var targetStart: Float? = null
    var loadingTurns: Float? = null
    var previousLoadingStart = Float.NEGATIVE_INFINITY
    var blend = 0f
}

/** A continuous two-lap outline anchored at twelve o'clock through every polygon morph. */
internal fun progressButtonOutline(path: Path, center: Offset): Path {
    val measure = PathMeasure().apply { setPath(path, forceClosed = true) }
    val perimeter = measure.length
    val outline = Path()
    if (perimeter <= 0f) return outline
    var previousDistance = 0f
    var previous = measure.getPosition(0f)
    var seam = 0f
    var top = Float.POSITIVE_INFINITY
    // Each Morph may choose a different first cubic. Find the same upward ray instead
    // of allowing that internal seam to jump when the button passes its pressed shape.
    repeat(128) { index ->
        val distance = perimeter * (index + 1) / 128f
        val point = measure.getPosition(distance)
        if ((previous.x <= center.x) != (point.x <= center.x) &&
            minOf(previous.y, point.y) < center.y
        ) {
            var low = previousDistance
            var high = distance
            val startsLeft = previous.x <= center.x
            repeat(12) {
                val middle = (low + high) / 2f
                if ((measure.getPosition(middle).x <= center.x) == startsLeft) low = middle
                else high = middle
            }
            val crossing = (low + high) / 2f
            val y = measure.getPosition(crossing).y
            if (y < top) {
                seam = crossing; top = y
            }
        }
        previousDistance = distance
        previous = point
    }
    // Extract into separate destinations: Android cannot reliably append getSegment calls.
    // Repeat the already-split lap so both laps have identical curve subdivisions and length.
    // Splitting a repeated path instead introduces different length approximations at its seam.
    val tail = Path()
    val head = Path()
    measure.getSegment(seam, perimeter, tail, startWithMoveTo = true)
    measure.getSegment(0f, seam, head, startWithMoveTo = true)
    val points = FloatArray(8)
    fun append(section: Path) {
        val iterator =
            section.iterator(PathIterator.ConicEvaluation.AsQuadratics, tolerance = 0.001f)
        var first = Offset.Zero
        while (iterator.hasNext()) {
            when (iterator.next(points)) {
                PathSegment.Type.Move -> {
                    first = Offset(points[0], points[1])
                    if (outline.isEmpty) outline.moveTo(first.x, first.y)
                    else outline.lineTo(first.x, first.y)
                }

                PathSegment.Type.Line -> outline.lineTo(points[2], points[3])
                PathSegment.Type.Quadratic -> outline.quadraticTo(
                    points[2],
                    points[3],
                    points[4],
                    points[5]
                )

                PathSegment.Type.Cubic -> outline.cubicTo(
                    points[2], points[3], points[4], points[5], points[6], points[7],
                )

                PathSegment.Type.Close -> outline.lineTo(first.x, first.y)
                PathSegment.Type.Done -> Unit
                PathSegment.Type.Conic -> error("Conics must be converted to quadratics")
            }
        }
    }
    repeat(2) {
        append(tail)
        append(head)
    }
    return outline
}

/** A stateful polygon button with a progress ring that stays continuous while morphing. */
@Composable
fun MorphingProgressIconButton(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    isPlaying: Boolean,
    onClick: (() -> Unit)? = null,
    backgroundColor: Color,
    progressColor: Color,
    buttonColor: Color,
    indeterminate: Boolean = false,
    strokeWidth: Dp = 2.5.dp,
    gapWidth: Dp = strokeWidth,
    trackPolygon: RoundedPolygon? = null,
    referenceSize: Dp? = null,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val showClover = !isPlaying
    val hasPlaybackProgress = progress != null
    val showRing = showClover || indeterminate || hasPlaybackProgress
    val ringSize = animateFloatAsState(
        if (showRing) 1f else 0f,
        motionScheme.defaultSpatialSpec(),
        label = "Play/pause ring thickness",
    )
    var buttonDiameterPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val fullRoundingReduction = remember(buttonDiameterPx, strokeWidth, gapWidth, referenceSize, density) {
        with(density) {
            val scale = referenceSize?.let { buttonDiameterPx / it.toPx() } ?: 1f
            val fillDiameter = buttonDiameterPx - 2f * (strokeWidth + gapWidth).toPx() * scale
            if (fillDiameter > 0f) 2.dp.toPx() / fillDiameter else 0f
        }
    }
    val fillShape = rememberRingAwarePlaybackFillShape(
        fullRoundingReduction = fullRoundingReduction,
        interactionSource = interactionSource,
        showClover = showClover,
        ringSizeProvider = { ringSize.value },
    )
    val trackShape = trackPolygon?.let {
        animatedPolygonIconShape(
            shape = playbackPauseSquare(),
            pressedShape = MaterialShapes.Circle,
            interactionSource = interactionSource,
            checked = showClover,
            checkedShape = it,
            pressedContourOffsetDegrees = 30f,
            checkedContourOffsetDegrees = 60f,
        )
    }
    var finishBufferingWhilePaused by remember { mutableStateOf(indeterminate) }
    SideEffect {
        // Keep the completed ring until playback resumes, even if the seekbar is hidden.
        if (indeterminate || isPlaying) finishBufferingWhilePaused = indeterminate
    }
    // A status-only ring shrinks as a complete outline when playback resumes.
    val fillRing =
        !indeterminate && (!hasPlaybackProgress || showClover && finishBufferingWhilePaused)
    val clipShape =
        remember(fillShape, trackShape, strokeWidth, gapWidth, referenceSize, ringSize) {
            ProgressButtonClipShape(fillShape, strokeWidth, gapWidth, trackShape, referenceSize) {
                ringSize.value
            }
        }
    // Capture the last rendered arc on either mode change, including an interrupted
    // transition. Keep the destination live as playback or the loading clock advances.
    val visibleArc = remember { VisibleOutlineArc() }
    fun playbackSweep(): Float =
        if (fillRing) 1f else progress?.invoke()?.coerceIn(0f, 1f) ?: 0f

    val arcTransition = remember(indeterminate, hasPlaybackProgress, fillRing) {
        val initialLoadingSweep = 20f / 360f
        OutlineArcTransition(
            visibleArc,
            initialTargetStart = when {
                indeterminate -> -initialLoadingSweep
                fillRing -> visibleArc.start
                else -> 0f
            },
            initialTargetSweep = if (indeterminate) initialLoadingSweep else playbackSweep(),
        )
    }
    val defaultArcSpec = motionScheme.defaultSpatialSpec<Float>()
    val arcSpec = remember(defaultArcSpec, arcTransition) {
        if (defaultArcSpec is SpringSpec<Float>) {
            // Stretch the default spring's clock with distance, preserving its damping.
            // Spring time scales with the inverse square root of stiffness.
            val timeScale = 0.75f + arcTransition.travel
            spring(
                dampingRatio = defaultArcSpec.dampingRatio,
                stiffness = defaultArcSpec.stiffness / (timeScale * timeScale),
                visibilityThreshold = defaultArcSpec.visibilityThreshold,
            )
        } else defaultArcSpec
    }
    LaunchedEffect(arcTransition, arcSpec) {
        arcTransition.fraction.animateTo(1f, arcSpec)
    }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val windowVisible = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val loadingPlayhead = if (indeterminate && windowVisible) {
        val transition = rememberInfiniteTransition(label = "Progress outline loading")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = OUTLINE_LOADING_DURATION_MILLIS.toFloat(),
            animationSpec = infiniteRepeatable(
                tween(OUTLINE_LOADING_DURATION_MILLIS, easing = LinearEasing)
            ),
            label = "Progress outline rotation",
        )
    } else null
    val pressRipple = if (onClick != null) ripple() else null
    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClick = onClick,
        )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .size(46.dp)
            .onSizeChanged { buttonDiameterPx = minOf(it.width, it.height) }
            .then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        Spacer(Modifier.matchParentSize().drawWithCache {
            val scale = progressButtonGeometryScale(size, this, referenceSize) *
                    ringSize.value.coerceIn(0f, 1f)
            val stroke = strokeWidth.toPx() * scale
            if (stroke <= 0f) return@drawWithCache onDrawBehind {
                visibleArc.start = 0f
                visibleArc.sweep = 0f
                visibleArc.hasDrawn = false
            }
            val gap = gapWidth.toPx() * scale
            val centerX = size.width / 2f
            val centerY = size.height / 2f
            val button = progressButtonFillPath(fillShape, size, layoutDirection, this, stroke, gap)
            val track = progressButtonTrackPath(
                button,
                trackShape,
                size,
                layoutDirection,
                this,
                stroke,
                gap
            )
            val outline = progressButtonOutline(
                track,
                Offset(centerX, centerY),
            )
            val measure = PathMeasure().apply { setPath(outline, forceClosed = false) }
            val perimeter = measure.length / 2f
            val segment = Path()
            val progressStroke =
                Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)

            onDrawBehind {
                val targetStart: Float
                val targetSweep: Float
                if (indeterminate) {
                    // Match circularAdvanceArc in the Material 3 dependency's
                    // ProgressIndicator.kt, including its timing, rotation, and easing.
                    // Our outline starts at 12 o'clock, so no -90 degree adjustment is needed.
                    val time = (loadingPlayhead?.value ?: 0f)
                        .coerceIn(0f, OUTLINE_LOADING_DURATION_MILLIS.toFloat())
                    var startAngle = 1520f * time / OUTLINE_LOADING_DURATION_MILLIS - 20f
                    var endAngle = 1520f * time / OUTLINE_LOADING_DURATION_MILLIS
                    repeat(4) { cycle ->
                        val offset = 1350f * cycle
                        endAngle += 250f * FastOutSlowInEasing.transform(
                            ((time - offset) / 667f).coerceIn(0f, 1f)
                        )
                        startAngle += 250f * FastOutSlowInEasing.transform(
                            ((time - offset - 667f) / 667f).coerceIn(0f, 1f)
                        )
                    }
                    val loadingStart = startAngle / 360f
                    targetSweep = (endAngle - startAngle) / 360f
                    // Place both ends ahead of the visible arc on entry. Then unwrap the
                    // loading clock continuously, including its seven-turn loop boundary.
                    val previousTurns = arcTransition.loadingTurns
                    val turns = if (previousTurns == null) {
                        forwardOutlineStart(
                            arcTransition.start,
                            arcTransition.sweep,
                            loadingStart,
                            targetSweep
                        ) - loadingStart
                    } else if (loadingStart < arcTransition.previousLoadingStart) {
                        previousTurns + 7f
                    } else previousTurns
                    arcTransition.loadingTurns = turns
                    arcTransition.previousLoadingStart = loadingStart
                    targetStart = loadingStart + turns
                } else if (fillRing) {
                    // Extend the leading edge clockwise to complete the lap from where it stopped.
                    targetSweep = 1f
                    targetStart = arcTransition.start
                } else {
                    targetSweep = playbackSweep()
                    targetStart = arcTransition.targetStart ?: forwardOutlineStart(
                        arcTransition.start, arcTransition.sweep, 0f, targetSweep,
                    )
                }
                arcTransition.targetStart = targetStart
                // Keep both endpoints moving forward through the spring's settling tail.
                val blend =
                    maxOf(arcTransition.blend, arcTransition.fraction.value.coerceIn(0f, 1f))
                arcTransition.blend = blend
                val startFraction =
                    arcTransition.start + (targetStart - arcTransition.start) * blend
                val sweep = (arcTransition.sweep + (targetSweep - arcTransition.sweep) * blend)
                    .coerceIn(0f, 1f)
                visibleArc.start = startFraction
                visibleArc.sweep = sweep
                visibleArc.hasDrawn = true

                // Draw the original closed contour at 100% to avoid a seam between arc ends.
                drawPath(
                    track,
                    if (sweep == 1f) progressColor else backgroundColor,
                    style = progressStroke
                )
                if (sweep > 0f && sweep < 1f) {
                    segment.reset()
                    val start = perimeter * ((startFraction % 1f + 1f) % 1f)
                    measure.getSegment(
                        start,
                        start + perimeter * sweep,
                        segment,
                        startWithMoveTo = true
                    )
                    drawPath(segment, progressColor, style = progressStroke)
                }
            }
        })
        // Isolate only the shape fill. The parent ripple draws over the completed
        // cutout normally, and the separate progress ring is never part of the mask.
        Box(
            modifier = Modifier.matchParentSize().graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
            },
            contentAlignment = Alignment.Center,
        ) {
            Spacer(Modifier.matchParentSize().drawWithCache {
                val scale = progressButtonGeometryScale(size, this, referenceSize) *
                        ringSize.value.coerceIn(0f, 1f)
                val button = progressButtonFillPath(
                    fillShape,
                    size,
                    layoutDirection,
                    this,
                    strokeWidth.toPx() * scale,
                    gapWidth.toPx() * scale,
                )
                onDrawBehind { drawPath(button, buttonColor) }
            })
            // Content supplies the inverse mask (including its crossfade), not a painted icon.
            Box(
                modifier = Modifier
                    .graphicsLayer { blendMode = BlendMode.DstOut }
                    .morphingButtonIconSize(),
                contentAlignment = Alignment.Center,
            ) {
                content()
            }
        }
        if (pressRipple != null) {
            Spacer(
                Modifier.matchParentSize().clip(clipShape).indication(interactionSource, pressRipple)
            )
        }
    }
}

@Composable
private fun rememberRingAwarePlaybackFillShape(
    fullRoundingReduction: Float,
    interactionSource: MutableInteractionSource,
    showClover: Boolean,
    ringSizeProvider: () -> Float,
): Shape {
    val pressed by interactionSource.collectIsPressedAsState()
    val target = when {
        pressed -> 1f
        showClover -> 2f
        else -> 0f
    }
    val morphProgressState = animateFloatAsState(
        targetValue = target,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "Playback fill polygon shape",
    )
    val morphs = remember(fullRoundingReduction) {
        val restNoRing = playbackPauseSquare(0f)
        val restWithRing = playbackPauseSquare(fullRoundingReduction)
        RingAwarePlaybackMorphs(
            restRingBlend = ContourMappedMorph(restNoRing, restWithRing),
            noRingToPressed = ContourMappedMorph(restNoRing, MaterialShapes.Circle, endOffsetDegrees = 30f),
            withRingToPressed = ContourMappedMorph(restWithRing, MaterialShapes.Circle, endOffsetDegrees = 30f),
            pressedToChecked = ContourMappedMorph(
                MaterialShapes.Circle,
                playbackClover6Sided(),
                startOffsetDegrees = 30f,
                endOffsetDegrees = 60f,
            ),
        )
    }
    return remember(morphs, morphProgressState, ringSizeProvider) {
        RingAwarePlaybackFillShape(
            morphs = morphs,
            morphProgressProvider = { morphProgressState.value },
            ringSizeProvider = ringSizeProvider,
        )
    }
}

private class RingAwarePlaybackMorphs(
    val restRingBlend: ContourMappedMorph,
    val noRingToPressed: ContourMappedMorph,
    val withRingToPressed: ContourMappedMorph,
    val pressedToChecked: ContourMappedMorph,
)

private class RingAwarePlaybackFillShape(
    private val morphs: RingAwarePlaybackMorphs,
    private val morphProgressProvider: () -> Float,
    private val ringSizeProvider: () -> Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val progress = morphProgressProvider()
        val ringFraction = ringSizeProvider().coerceIn(0f, 1f)
        val normalized = when {
            progress > 1f -> morphs.pressedToChecked.pathAt((progress - 1f).coerceIn(0f, 1f))
            progress <= 0.001f -> morphs.restRingBlend.pathAt(ringFraction)
            ringFraction >= 0.5f -> morphs.withRingToPressed.pathAt(progress.coerceIn(0f, 1f))
            else -> morphs.noRingToPressed.pathAt(progress.coerceIn(0f, 1f))
        }
        return normalizedPathOutline(normalized, size)
    }
}

private fun Modifier.morphingButtonIconSize(): Modifier = layout { measurable, constraints ->
    val iconConstraints = if (constraints.hasBoundedWidth && constraints.hasBoundedHeight) {
        val diameter = minOf(constraints.maxWidth, constraints.maxHeight)
        val iconPx = (diameter * MORPHING_BUTTON_ICON_RATIO).roundToInt().coerceAtLeast(1)
        Constraints.fixed(iconPx, iconPx)
    } else {
        constraints
    }
    val placeable = measurable.measure(iconConstraints)
    layout(placeable.width, placeable.height) {
        placeable.place(0, 0)
    }
}

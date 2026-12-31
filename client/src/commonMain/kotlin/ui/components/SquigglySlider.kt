package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val SQUIGGLE_FRAME_INTERVAL_NANOS = 16_000_000L
private const val SQUIGGLE_FRAME_SLEEP_MS = 12L
private const val MAX_SQUIGGLE_DELTA_SECONDS = 0.1f

/**
 * A slider whose active track can be rendered as a configurable squiggle.
 *
 * [segmentGaps] contains values in [valueRange] where the visual track should be split. Seeking
 * remains continuous across a gap; the gaps are purely visual. This makes them suitable for things
 * such as chapter or media-segment boundaries. [waveSpeed] follows Material's wavy progress
 * indicator convention: by default the wave travels one [squiggleWavelength] per second.
 * With [wrapAt], dragging past the end starts another pass across [wrappedTrackColor].
 * [wrapDragThreshold] is the extra drag distance required before that pass starts.
 * [steps] counts the selectable positions between the endpoints. Zero allows continuous input.
 */
@Composable
fun SquigglySlider(
    value: () -> Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    bufferedValue: (() -> Float?)? = null,
    onValueChangeFinished: (() -> Unit)? = null,
    enabled: Boolean = true,
    segmentGaps: List<Float> = emptyList(),
    segmentGapWidth: Dp = 2.dp,
    squiggleAmplitude: Float = 0.66f,
    squiggleWavelength: Dp = 40.dp,
    waveSpeed: Dp = squiggleWavelength,
    squigglePhase: Float = 0f,
    trackHeight: Dp = 16.dp,
    trackStrokeWidth: Dp = 4.dp,
    draggedTrackStrokeWidth: Dp = 8.dp,
    trackCornerSize: Dp = Dp.Unspecified,
    trackInsideCornerSize: Dp = 2.dp,
    stopIndicatorSize: Dp = 4.dp,
    thumbSize: DpSize = DpSize(4.dp, 32.dp),
    thumbTrackGap: Dp = 3.dp,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    inactiveColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
    bufferedColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
    stopIndicatorColor: Color = activeColor,
    thumbColor: Color = activeColor,
    interactionSource: MutableInteractionSource? = null,
    wrapAt: Float? = null,
    wrappedTrackColor: Color = Color.Unspecified,
    wrapDragThreshold: Dp = 0.dp,
    steps: Int = 0,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val currentOnValueChange = rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished = rememberUpdatedState(onValueChangeFinished)
    val currentValueRange = rememberUpdatedState(valueRange)
    val currentValue = rememberUpdatedState(value)
    val currentSteps = rememberUpdatedState(steps)
    val layoutDirection = LocalLayoutDirection.current
    val waveOffset = remember { mutableFloatStateOf(0f) }
    val isDragged by source.collectIsDraggedAsState()
    val isHovered by source.collectIsHoveredAsState()
    val isFocused by source.collectIsFocusedAsState()
    var keyboardSeeking by remember { mutableStateOf(false) }

    fun finishKeyboardSeek() {
        if (!keyboardSeeking) return
        keyboardSeeking = false
        currentOnValueChangeFinished.value?.invoke()
    }

    val animatedThumbWidthState = animateDpAsState(
        targetValue = if (isDragged) thumbSize.width / 2f else thumbSize.width,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Squiggly slider thumb width",
    )
    val animatedTrackStrokeWidthState = animateDpAsState(
        targetValue =
            if (isDragged || ((isHovered || isFocused) && enabled)) draggedTrackStrokeWidth
            else trackStrokeWidth,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Squiggly slider track width",
    )
    val animatedSquiggleAmplitudeState = animateFloatAsState(
        targetValue = squiggleAmplitude.coerceIn(0f, 1f),
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "Squiggly slider amplitude",
    )
    val pathPool = remember { SquigglySliderPathPool() }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val windowVisible = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    LaunchedEffect(squiggleAmplitude, squiggleWavelength, waveSpeed, windowVisible) {
        if (!windowVisible) return@LaunchedEffect
        if (squiggleWavelength <= 0.dp || waveSpeed <= 0.dp) {
            waveOffset.floatValue = 0f
            return@LaunchedEffect
        }

        if (squiggleAmplitude <= 0f) return@LaunchedEffect

        val cyclesPerSecond = waveSpeed / squiggleWavelength
        var previousNanos = 0L
        while (coroutineContext.isActive) {
            var sleepMs = 0L
            withFrameNanos { now ->
                val elapsed = if (previousNanos == 0L) Long.MAX_VALUE else now - previousNanos
                if (elapsed < SQUIGGLE_FRAME_INTERVAL_NANOS) {
                    sleepMs = ((SQUIGGLE_FRAME_INTERVAL_NANOS - elapsed) / 1_000_000L - 2L)
                        .coerceAtLeast(1L)
                    return@withFrameNanos
                }
                val dt = if (previousNanos == 0L) {
                    0f
                } else {
                    (elapsed / 1_000_000_000f).coerceIn(0f, MAX_SQUIGGLE_DELTA_SECONDS)
                }
                previousNanos = now
                if (dt > 0f) {
                    waveOffset.floatValue = (waveOffset.floatValue + dt * cyclesPerSecond) % 1f
                }
                sleepMs = SQUIGGLE_FRAME_SLEEP_MS
            }
            if (sleepMs > 0L) delay(sleepMs.milliseconds)
        }
    }

    val trackRange = valueRange.start..(wrapAt ?: valueRange.endInclusive)
    val segmentGapFractions =
        remember(segmentGaps, trackRange) { segmentGaps.map { valueFraction(it, trackRange) } }

    fun passOffset(current: Float): Float =
        if (wrapAt != null && current > wrapAt) wrapAt - currentValueRange.value.start else 0f

    fun valueAt(
        x: Float,
        width: Float,
        thumbWidth: Float,
        offset: Float,
        dragThresholdPx: Float? = null,
    ): Float {
        val range = currentValueRange.value
        val trackStart = thumbWidth / 2f
        val trackLength = width - thumbWidth
        if (trackLength <= 0f) return range.start
        var fraction = (x - trackStart) / trackLength
        if (layoutDirection == LayoutDirection.Rtl) fraction = 1f - fraction
        fraction = when {
            wrapAt == null || dragThresholdPx == null -> fraction.coerceIn(0f, 1f)
            offset == 0f && fraction > 1f -> (fraction - dragThresholdPx / trackLength).coerceAtLeast(1f)
            else -> fraction
        }
        val trackSpan = (wrapAt ?: range.endInclusive) - range.start
        return snapSliderValue(range.start + offset + fraction * trackSpan, range, currentSteps.value)
    }

    val inputModifier = if (!enabled) {
        Modifier
    } else {
        Modifier.squigglySliderPointerInput(
            source = source,
            layoutDirection = layoutDirection,
            wrapAt = wrapAt,
            wrapDragThreshold = wrapDragThreshold,
            thumbWidth = thumbSize.width,
            currentValue = { currentValue.value() },
            passOffset = ::passOffset,
            valueAt = ::valueAt,
            onValueChange = { currentOnValueChange.value(it) },
            onValueChangeFinished = { currentOnValueChangeFinished.value?.invoke() },
        )
    }

    val keyboardModifier = Modifier.squigglySliderKeyInput(
        source = source,
        enabled = enabled,
        layoutDirection = layoutDirection,
        wrapAt = wrapAt,
        steps = steps,
        valueRangeProvider = { currentValueRange.value },
        currentValue = { currentValue.value() },
        onValueChange = {
            keyboardSeeking = true
            currentOnValueChange.value(it)
        },
        onFinishSeek = ::finishKeyboardSeek,
    )

    Canvas(
        modifier = modifier
            .defaultMinSize(minHeight = thumbSize.height)
            .hoverable(source, enabled = enabled)
            .squigglySliderSemantics(
                enabled = enabled,
                value = value,
                valueRange = valueRange,
                steps = steps,
                onValueChange = { currentOnValueChange.value(it) },
                onValueChangeFinished = { currentOnValueChangeFinished.value?.invoke() },
            )
            .then(inputModifier)
            .then(keyboardModifier),
    ) {
        val current = value().coerceIn(valueRange.start, valueRange.endInclusive)
        val offset = passOffset(current)
        val progress = valueFraction(current - offset, trackRange)
        val bufferedProgress =
            bufferedValue?.invoke()?.takeIf(Float::isFinite)?.let {
                valueFraction(it.coerceIn(valueRange.start, valueRange.endInclusive), valueRange)
            }
        val halfThumbTravelInset = thumbSize.width.toPx() / 2f
        val trackEnd = max(halfThumbTravelInset, size.width - halfThumbTravelInset)
        val trackLength = trackEnd - halfThumbTravelInset
        val strokeWidth = animatedTrackStrokeWidthState.value.toPx().coerceAtLeast(0f)
        val thumbWidthPx = animatedThumbWidthState.value.toPx()
        val maxCornerRadius = strokeWidth / 2f
        val outerCornerRadius =
            if (trackCornerSize == Dp.Unspecified) maxCornerRadius
            else trackCornerSize.toPx().coerceIn(0f, maxCornerRadius)
        val stopIndicatorRadius = stopIndicatorSize.toPx().coerceAtLeast(0f) / 2f
        val stopIndicatorCenter = (trackEnd - outerCornerRadius).coerceAtLeast(halfThumbTravelInset)
        val thumbCenter = halfThumbTravelInset + trackLength * progress
        val showStopIndicator = thumbCenter +
            thumbWidthPx.coerceAtLeast(0f) / 2f +
            thumbTrackGap.toPx() < stopIndicatorCenter - stopIndicatorRadius
        val stopIndicatorVisibility = if (showStopIndicator) 1f else 0f

        drawSlider(
            progress = progress,
            bufferedProgress = bufferedProgress,
            segmentGaps = segmentGapFractions,
            segmentGapWidthPx = segmentGapWidth.toPx(),
            squiggleAmplitude = animatedSquiggleAmplitudeState.value,
            squiggleWavelengthPx = squiggleWavelength.toPx(),
            squigglePhase = squigglePhase + waveOffset.floatValue,
            trackHeightPx = trackHeight.toPx(),
            trackStrokeWidthPx = strokeWidth,
            trackCornerSize = trackCornerSize,
            trackInsideCornerSize = trackInsideCornerSize,
            stopIndicatorSizePx = stopIndicatorSize.toPx(),
            thumbTravelInsetWidthPx = thumbSize.width.toPx(),
            thumbWidthPx = thumbWidthPx,
            thumbHeightPx = thumbSize.height.toPx(),
            thumbTrackGapPx = thumbTrackGap.toPx(),
            activeColor = activeColor,
            inactiveColor = inactiveColor,
            bufferedColor = bufferedColor,
            underlayColor = if (offset > 0f) wrappedTrackColor else Color.Unspecified,
            stopIndicatorColor = stopIndicatorColor,
            thumbColor = thumbColor,
            layoutDirection = layoutDirection,
            stopIndicatorVisibility = stopIndicatorVisibility,
            paths = pathPool,
        )
    }
}

private class SquigglySliderPathPool {
    val primary: Path = Path()
    val secondary: Path = Path()
    val squiggle: Path = Path()
}

private fun Modifier.squigglySliderPointerInput(
    source: MutableInteractionSource,
    layoutDirection: LayoutDirection,
    wrapAt: Float?,
    wrapDragThreshold: Dp,
    thumbWidth: Dp,
    currentValue: () -> Float,
    passOffset: (Float) -> Float,
    valueAt: (x: Float, width: Float, thumbWidth: Float, offset: Float, dragThresholdPx: Float?) -> Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
): Modifier = pointerInput(source, layoutDirection, wrapAt) {
    detectTapGestures(
        onTap = { offset ->
            onValueChange(
                valueAt(
                    offset.x,
                    size.width.toFloat(),
                    thumbWidth.toPx(),
                    passOffset(currentValue()),
                    null,
                ),
            )
            onValueChangeFinished()
        },
    )
}.pointerInput(source, layoutDirection, wrapAt, wrapDragThreshold) {
    var dragInteraction: DragInteraction.Start? = null
    var dragPassOffset = 0f

    fun finishDrag(cancelled: Boolean) {
        dragInteraction?.let { start ->
            source.tryEmit(
                if (cancelled) DragInteraction.Cancel(start) else DragInteraction.Stop(start),
            )
        }
        dragInteraction = null
        if (!cancelled) onValueChangeFinished()
    }

    detectHorizontalDragGestures(
        onDragStart = {
            val start = DragInteraction.Start()
            // Keep the pass from the start of the gesture as the thumb wraps.
            dragPassOffset = passOffset(currentValue())
            dragInteraction = start
            source.tryEmit(start)
        },
        onDragEnd = { finishDrag(cancelled = false) },
        onDragCancel = { finishDrag(cancelled = true) },
        onHorizontalDrag = { change, _ ->
            change.consume()
            onValueChange(
                valueAt(
                    change.position.x,
                    size.width.toFloat(),
                    thumbWidth.toPx(),
                    dragPassOffset,
                    wrapDragThreshold.toPx(),
                ),
            )
        },
    )
}

private fun Modifier.squigglySliderKeyInput(
    source: MutableInteractionSource,
    enabled: Boolean,
    layoutDirection: LayoutDirection,
    wrapAt: Float?,
    steps: Int,
    valueRangeProvider: () -> ClosedFloatingPointRange<Float>,
    currentValue: () -> Float,
    onValueChange: (Float) -> Unit,
    onFinishSeek: () -> Unit,
): Modifier = onFocusChanged { if (!it.isFocused) onFinishSeek() }
    .onKeyEvent { event ->
        if (!enabled) return@onKeyEvent false
        if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) return@onKeyEvent false
        val range = valueRangeProvider()
        val trackSpan = (wrapAt ?: range.endInclusive) - range.start
        val step = if (steps > 0) (range.endInclusive - range.start) / (steps + 1) else trackSpan / 100f
        val current = currentValue()
        val direction = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
        val target = resolveSliderKeyTarget(
            key = event.key,
            current = current,
            step = step,
            direction = direction,
            trackSpan = trackSpan,
            range = range,
            wrapAt = wrapAt,
        ) ?: return@onKeyEvent false

        when (event.type) {
            KeyEventType.KeyDown -> {
                val limitedTarget =
                    if (wrapAt != null && current < wrapAt && target > wrapAt) wrapAt else target
                onValueChange(snapSliderValue(limitedTarget, range, steps))
            }
            KeyEventType.KeyUp -> onFinishSeek()
            else -> return@onKeyEvent false
        }
        true
    }
    .focusable(enabled = enabled, interactionSource = source)

private fun resolveSliderKeyTarget(
    key: Key,
    current: Float,
    step: Float,
    direction: Float,
    trackSpan: Float,
    range: ClosedFloatingPointRange<Float>,
    wrapAt: Float?,
): Float? = when (key) {
    Key.DirectionRight, Key.NumPadDirectionRight -> current + step * direction
    Key.DirectionLeft, Key.NumPadDirectionLeft -> current - step * direction
    Key.DirectionUp, Key.NumPadDirectionUp -> current + step
    Key.DirectionDown, Key.NumPadDirectionDown -> current - step
    Key.PageUp, Key.NumPadPageUp -> current + trackSpan / 10f
    Key.PageDown, Key.NumPadPageDown -> current - trackSpan / 10f
    Key.MoveHome, Key.NumPadMoveHome -> range.start
    Key.MoveEnd, Key.NumPadMoveEnd -> if (wrapAt != null && current <= wrapAt) wrapAt else range.endInclusive
    else -> null
}

private fun Modifier.squigglySliderSemantics(
    enabled: Boolean,
    value: () -> Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
): Modifier = semantics {
    progressBarRangeInfo = ProgressBarRangeInfo(
        current = value().coerceIn(valueRange.start, valueRange.endInclusive),
        range = valueRange,
        steps = steps,
    )
    if (enabled) {
        setProgress { targetValue ->
            onValueChange(snapSliderValue(targetValue, valueRange, steps))
            onValueChangeFinished()
            true
        }
    } else {
        disabled()
    }
}

private fun DrawScope.drawSlider(
    progress: Float,
    bufferedProgress: Float?,
    segmentGaps: List<Float>,
    segmentGapWidthPx: Float,
    squiggleAmplitude: Float,
    squiggleWavelengthPx: Float,
    squigglePhase: Float,
    trackHeightPx: Float,
    trackStrokeWidthPx: Float,
    trackCornerSize: Dp,
    trackInsideCornerSize: Dp,
    stopIndicatorSizePx: Float,
    thumbTravelInsetWidthPx: Float,
    thumbWidthPx: Float,
    thumbHeightPx: Float,
    thumbTrackGapPx: Float,
    activeColor: Color,
    inactiveColor: Color,
    bufferedColor: Color,
    underlayColor: Color,
    stopIndicatorColor: Color,
    thumbColor: Color,
    layoutDirection: LayoutDirection,
    stopIndicatorVisibility: Float,
    paths: SquigglySliderPathPool,
) {
    if (size.width <= 0f || size.height <= 0f) return

    val centerY = size.height / 2f
    val halfThumbTravelInset = thumbTravelInsetWidthPx / 2f
    val trackEnd = max(halfThumbTravelInset, size.width - halfThumbTravelInset)
    val trackLength = trackEnd - halfThumbTravelInset
    val strokeWidth = trackStrokeWidthPx.coerceAtLeast(0f)
    val gapWidth = segmentGapWidthPx.coerceAtLeast(0f)
    val physicalProgress = progress.coerceIn(0f, 1f)
    val maxCornerRadius = strokeWidth / 2f
    val outerCornerRadius =
        if (trackCornerSize == Dp.Unspecified) maxCornerRadius
        else trackCornerSize.toPx().coerceIn(0f, maxCornerRadius)
    val insideCornerRadius = trackInsideCornerSize.toPx().coerceIn(0f, maxCornerRadius)
    val thumbCenterLogicalX = halfThumbTravelInset + trackLength * physicalProgress
    val thumbHalfWidth = thumbWidthPx.coerceAtLeast(0f) / 2f
    val resolvedThumbTrackGap = thumbTrackGapPx.coerceAtLeast(0f)

    if (trackLength > 0f && strokeWidth > 0f) {
        val ranges = visibleTrackRanges(
            trackStart = halfThumbTravelInset,
            trackEnd = trackEnd,
            segmentGaps = segmentGaps,
            gapWidthPx = gapWidth,
        )
        val activeEnd = (thumbCenterLogicalX - thumbHalfWidth - resolvedThumbTrackGap)
            .coerceIn(halfThumbTravelInset, trackEnd)
        val inactiveStart = (thumbCenterLogicalX + thumbHalfWidth + resolvedThumbTrackGap)
            .coerceIn(halfThumbTravelInset, trackEnd)
        val bufferedEnd = bufferedProgress?.let {
            halfThumbTravelInset + trackLength * it.coerceIn(0f, 1f)
        } ?: inactiveStart

        drawInactiveAndBufferedTracks(
            ranges = ranges,
            trackStart = halfThumbTravelInset,
            trackEnd = trackEnd,
            centerY = centerY,
            strokeWidth = strokeWidth,
            outerCornerRadius = outerCornerRadius,
            insideCornerRadius = insideCornerRadius,
            inactiveStart = inactiveStart,
            bufferedEnd = bufferedEnd,
            underlayColor = underlayColor,
            inactiveColor = inactiveColor,
            bufferedColor = bufferedColor,
            layoutDirection = layoutDirection,
            paths = paths,
        )

        val amplitudePx =
            ((trackHeightPx.coerceAtLeast(strokeWidth) - strokeWidth) / 2f *
                squiggleAmplitude.coerceIn(0f, 1f))
                .coerceAtLeast(0f)
        val wavelengthPx = squiggleWavelengthPx.coerceAtLeast(1f)

        ranges.forEach { range ->
            val start = range.start
            val end = min(range.endInclusive, activeEnd)
            if (end <= start) return@forEach

            drawSquiggleTrackSegment(
                startX = start,
                endX = end,
                trackStart = halfThumbTravelInset,
                trackEnd = trackEnd,
                centerY = centerY,
                amplitudePx = amplitudePx,
                wavelengthPx = wavelengthPx,
                phase = squigglePhase,
                strokeWidthPx = strokeWidth,
                startCornerRadiusPx =
                    if (start <= halfThumbTravelInset) outerCornerRadius else insideCornerRadius,
                endCornerRadiusPx = if (end >= trackEnd) outerCornerRadius else insideCornerRadius,
                color = activeColor,
                layoutDirection = layoutDirection,
                outPath = paths.squiggle,
            )
        }
    }

    val stopIndicatorRadius = stopIndicatorSizePx.coerceAtLeast(0f) / 2f
    val stopIndicatorCenterLogicalX =
        (trackEnd - outerCornerRadius).coerceAtLeast(halfThumbTravelInset)
    val stopIndicatorScale = stopIndicatorVisibility.coerceIn(0f, 1f)
    if (stopIndicatorRadius > 0f && stopIndicatorScale > 0f) {
        drawCircle(
            color = stopIndicatorColor.copy(alpha = stopIndicatorColor.alpha * stopIndicatorScale),
            radius = stopIndicatorRadius * stopIndicatorScale,
            center = Offset(
                x = logicalToPhysicalX(
                    stopIndicatorCenterLogicalX,
                    halfThumbTravelInset,
                    trackEnd,
                    layoutDirection,
                ),
                y = centerY,
            ),
        )
    }

    val thumbCenterX =
        logicalToPhysicalX(thumbCenterLogicalX, halfThumbTravelInset, trackEnd, layoutDirection)
    val resolvedThumbWidth = thumbWidthPx.coerceAtLeast(0f)
    val resolvedThumbHeight = min(thumbHeightPx.coerceAtLeast(0f), size.height)
    drawRoundRect(
        color = thumbColor,
        topLeft = Offset(
            x = thumbCenterX - resolvedThumbWidth / 2f,
            y = centerY - resolvedThumbHeight / 2f,
        ),
        size = Size(resolvedThumbWidth, resolvedThumbHeight),
        cornerRadius = CornerRadius(resolvedThumbWidth / 2f),
    )
}

private fun DrawScope.drawInactiveAndBufferedTracks(
    ranges: List<ClosedFloatingPointRange<Float>>,
    trackStart: Float,
    trackEnd: Float,
    centerY: Float,
    strokeWidth: Float,
    outerCornerRadius: Float,
    insideCornerRadius: Float,
    inactiveStart: Float,
    bufferedEnd: Float,
    underlayColor: Color,
    inactiveColor: Color,
    bufferedColor: Color,
    layoutDirection: LayoutDirection,
    paths: SquigglySliderPathPool,
) {
    fun buildTrack(out: Path, start: Float, end: Float): Path = populateStraightTrackSegmentPath(
        out = out,
        startX = start,
        endX = end,
        trackStart = trackStart,
        trackEnd = trackEnd,
        centerY = centerY,
        strokeWidthPx = strokeWidth,
        startCornerRadiusPx = if (start <= trackStart) outerCornerRadius else insideCornerRadius,
        endCornerRadiusPx = if (end >= trackEnd) outerCornerRadius else insideCornerRadius,
        layoutDirection = layoutDirection,
    )

    if (underlayColor != Color.Unspecified) {
        ranges.forEach { range ->
            drawPath(buildTrack(paths.primary, range.start, range.endInclusive), underlayColor)
        }
    }
    ranges.forEach { range ->
        val start = max(range.start, inactiveStart)
        val end = range.endInclusive
        if (end <= start) return@forEach
        val track = buildTrack(paths.primary, start, end)
        when {
            bufferedEnd <= start -> drawPath(track, inactiveColor)
            bufferedEnd >= end -> drawPath(track, bufferedColor)
            else -> {
                // Paint the buffered and inactive portions separately so their alpha
                // values don't stack, while keeping the rounded buffer edge.
                val buffer = buildTrack(paths.secondary, start, bufferedEnd)
                clipPath(buffer, ClipOp.Difference) { drawPath(track, inactiveColor) }
                drawPath(buffer, bufferedColor)
            }
        }
    }
}

private fun DrawScope.drawSquiggleTrackSegment(
    startX: Float,
    endX: Float,
    trackStart: Float,
    trackEnd: Float,
    centerY: Float,
    amplitudePx: Float,
    wavelengthPx: Float,
    phase: Float,
    strokeWidthPx: Float,
    startCornerRadiusPx: Float,
    endCornerRadiusPx: Float,
    color: Color,
    layoutDirection: LayoutDirection,
    outPath: Path,
) {
    if (endX <= startX || strokeWidthPx <= 0f) return

    if (amplitudePx <= 0.01f) {
        drawStraightTrackSegment(
            outPath = outPath,
            startX = startX,
            endX = endX,
            trackStart = trackStart,
            trackEnd = trackEnd,
            centerY = centerY,
            strokeWidthPx = strokeWidthPx,
            startCornerRadiusPx = startCornerRadiusPx,
            endCornerRadiusPx = endCornerRadiusPx,
            color = color,
            layoutDirection = layoutDirection,
        )
        return
    }

    val halfThickness = strokeWidthPx / 2f
    val segmentLength = endX - startX
    val maxCornerRadius = min(halfThickness, segmentLength / 2f)
    val startRadius = startCornerRadiusPx.coerceIn(0f, maxCornerRadius)
    val endRadius = endCornerRadiusPx.coerceIn(0f, maxCornerRadius)
    val bodyStartX = startX + startRadius
    val bodyEndX = endX - endRadius
    val step = (wavelengthPx / 12f).coerceIn(1.5f, 4f)
    val circleKappa = 0.5522848f
    val angularFrequency = 2f * PI.toFloat() / wavelengthPx

    fun angleAt(x: Float): Float = ((x - trackStart) / wavelengthPx + phase) * 2f * PI.toFloat()

    fun waveY(x: Float): Float = centerY + sin(angleAt(x)) * amplitudePx

    fun physicalX(x: Float): Float = logicalToPhysicalX(x, trackStart, trackEnd, layoutDirection)

    fun edgePoint(x: Float, top: Boolean): Offset {
        val slope = cos(angleAt(x)) * amplitudePx * angularFrequency
        val normalLength = sqrt(1f + slope * slope)
        val normalX = slope / normalLength
        val normalY = 1f / normalLength
        val direction = if (top) -1f else 1f
        val logicalX = x + direction * -normalX * halfThickness
        val y = waveY(x) + direction * normalY * halfThickness
        return Offset(physicalX(logicalX), y)
    }

    val startCenterY = waveY(bodyStartX)
    val endCenterY = waveY(bodyEndX)
    val startTop = edgePoint(bodyStartX, top = true)
    val startBottom = edgePoint(bodyStartX, top = false)
    val endTop = edgePoint(bodyEndX, top = true)
    val endBottom = edgePoint(bodyEndX, top = false)
    val startBoundaryX = physicalX(startX)
    val endBoundaryX = physicalX(endX)
    outPath.rewind()

    outPath.moveTo(startTop.x, startTop.y)
    var x = bodyStartX + step
    while (x < bodyEndX) {
        val point = edgePoint(x, top = true)
        outPath.lineTo(point.x, point.y)
        x += step
    }
    outPath.lineTo(endTop.x, endTop.y)

    if (endRadius > 0f) {
        val endUpperY = endCenterY - halfThickness + endRadius
        outPath.cubicTo(
            endTop.x + (endBoundaryX - endTop.x) * circleKappa,
            endTop.y,
            endBoundaryX,
            endUpperY - circleKappa * endRadius,
            endBoundaryX,
            endUpperY,
        )
    } else outPath.lineTo(endBoundaryX, endCenterY - halfThickness)
    outPath.lineTo(endBoundaryX, endCenterY + halfThickness - endRadius)
    if (endRadius > 0f) {
        val endLowerY = endCenterY + halfThickness - endRadius
        outPath.cubicTo(
            endBoundaryX,
            endLowerY + circleKappa * endRadius,
            endBottom.x + (endBoundaryX - endBottom.x) * circleKappa,
            endBottom.y,
            endBottom.x,
            endBottom.y,
        )
    } else outPath.lineTo(endBottom.x, endBottom.y)

    x = bodyEndX - step
    while (x > bodyStartX) {
        val point = edgePoint(x, top = false)
        outPath.lineTo(point.x, point.y)
        x -= step
    }
    outPath.lineTo(startBottom.x, startBottom.y)

    if (startRadius > 0f) {
        val startLowerY = startCenterY + halfThickness - startRadius
        outPath.cubicTo(
            startBottom.x + (startBoundaryX - startBottom.x) * circleKappa,
            startBottom.y,
            startBoundaryX,
            startLowerY + circleKappa * startRadius,
            startBoundaryX,
            startLowerY,
        )
    } else outPath.lineTo(startBoundaryX, startCenterY + halfThickness)
    outPath.lineTo(startBoundaryX, startCenterY - halfThickness + startRadius)
    if (startRadius > 0f) {
        val startUpperY = startCenterY - halfThickness + startRadius
        outPath.cubicTo(
            startBoundaryX,
            startUpperY - circleKappa * startRadius,
            startTop.x + (startBoundaryX - startTop.x) * circleKappa,
            startTop.y,
            startTop.x,
            startTop.y,
        )
    } else outPath.lineTo(startTop.x, startTop.y)
    outPath.close()

    drawPath(path = outPath, color = color)
}

private fun DrawScope.drawStraightTrackSegment(
    outPath: Path,
    startX: Float,
    endX: Float,
    trackStart: Float,
    trackEnd: Float,
    centerY: Float,
    strokeWidthPx: Float,
    startCornerRadiusPx: Float,
    endCornerRadiusPx: Float,
    color: Color,
    layoutDirection: LayoutDirection,
) {
    if (endX <= startX || strokeWidthPx <= 0f) return

    drawPath(
        populateStraightTrackSegmentPath(
            out = outPath,
            startX = startX,
            endX = endX,
            trackStart = trackStart,
            trackEnd = trackEnd,
            centerY = centerY,
            strokeWidthPx = strokeWidthPx,
            startCornerRadiusPx = startCornerRadiusPx,
            endCornerRadiusPx = endCornerRadiusPx,
            layoutDirection = layoutDirection,
        ),
        color,
    )
}

private fun populateStraightTrackSegmentPath(
    out: Path,
    startX: Float,
    endX: Float,
    trackStart: Float,
    trackEnd: Float,
    centerY: Float,
    strokeWidthPx: Float,
    startCornerRadiusPx: Float,
    endCornerRadiusPx: Float,
    layoutDirection: LayoutDirection,
): Path {
    val physicalStart = logicalToPhysicalX(startX, trackStart, trackEnd, layoutDirection)
    val physicalEnd = logicalToPhysicalX(endX, trackStart, trackEnd, layoutDirection)
    val left = min(physicalStart, physicalEnd)
    val right = max(physicalStart, physicalEnd)
    val halfHeight = strokeWidthPx / 2f
    val maxRadius = min(halfHeight, (right - left) / 2f)
    val logicalStartRadius = startCornerRadiusPx.coerceIn(0f, maxRadius)
    val logicalEndRadius = endCornerRadiusPx.coerceIn(0f, maxRadius)
    val leftRadius =
        if (layoutDirection == LayoutDirection.Ltr) logicalStartRadius else logicalEndRadius
    val rightRadius =
        if (layoutDirection == LayoutDirection.Ltr) logicalEndRadius else logicalStartRadius
    val leftCorner = CornerRadius(leftRadius, leftRadius)
    val rightCorner = CornerRadius(rightRadius, rightRadius)
    out.rewind()
    out.addRoundRect(
        RoundRect(
            rect = Rect(left, centerY - halfHeight, right, centerY + halfHeight),
            topLeft = leftCorner,
            bottomLeft = leftCorner,
            topRight = rightCorner,
            bottomRight = rightCorner,
        ),
    )
    return out
}

private fun visibleTrackRanges(
    trackStart: Float,
    trackEnd: Float,
    segmentGaps: List<Float>,
    gapWidthPx: Float,
): List<ClosedFloatingPointRange<Float>> {
    if (trackEnd <= trackStart) return emptyList()

    val trackLength = trackEnd - trackStart
    val halfCut = gapWidthPx / 2f
    val gaps =
        segmentGaps
            .asSequence()
            .filter { it > 0f && it < 1f }
            .map { trackStart + trackLength * it }
            .sorted()
            .toList()

    if (gaps.isEmpty()) return listOf(trackStart..trackEnd)

    val ranges = mutableListOf<ClosedFloatingPointRange<Float>>()
    var rangeStart = trackStart
    gaps.forEach { gapCenter ->
        val rangeEnd = (gapCenter - halfCut).coerceIn(trackStart, trackEnd)
        if (rangeEnd > rangeStart) ranges += rangeStart..rangeEnd
        rangeStart = max(rangeStart, (gapCenter + halfCut).coerceIn(trackStart, trackEnd))
    }
    if (trackEnd > rangeStart) ranges += rangeStart..trackEnd
    return ranges
}

private fun logicalToPhysicalX(
    x: Float,
    trackStart: Float,
    trackEnd: Float,
    layoutDirection: LayoutDirection,
): Float =
    when (layoutDirection) {
        LayoutDirection.Ltr -> x
        LayoutDirection.Rtl -> trackEnd - (x - trackStart)
    }

internal fun snapSliderValue(value: Float, range: ClosedFloatingPointRange<Float>, steps: Int): Float {
    if (steps <= 0) return value.coerceIn(range)
    val intervals = steps + 1
    val tick = (valueFraction(value, range) * intervals).roundToInt()
    return range.start + (range.endInclusive - range.start) * tick / intervals
}

private fun valueFraction(value: Float, valueRange: ClosedFloatingPointRange<Float>): Float {
    val length = valueRange.endInclusive - valueRange.start
    if (length <= 0f) return 0f
    return ((value - valueRange.start) / length).coerceIn(0f, 1f)
}

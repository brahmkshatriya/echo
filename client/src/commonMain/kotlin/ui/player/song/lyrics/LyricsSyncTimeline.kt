package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarControlSize
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_pause
import echo.client.generated.resources.ic_play_arrow
import echo.client.generated.resources.ic_restart_alt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val TIMELINE_HALF_WINDOW_MS = 4_500L
private const val TIMELINE_MAX_OFFSET_MS = 60_000L
private const val TIMELINE_ZERO_SNAP_MS = 80f
private const val TIMELINE_COMMIT_STEP_MS = 50f
private const val TIMELINE_HAPTIC_STEP_MS = 250L
private const val TIMELINE_WHEEL_STEP_MS = 100L
private const val TIMELINE_MIN_CAPSULE_DURATION_MS = 240L
private const val TIMELINE_EDGE_FADE_FRACTION = 0.12f

@Composable
internal fun LyricsSyncDeck(
    selectedLyrics: LyricsSelectionItem?,
    offsetMs: Long,
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    active: Boolean,
    onPlayPause: () -> Unit,
    onOffsetPreview: (Long) -> Unit,
    onOffsetCommit: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val timingIndex = remember(selectedLyrics) {
        when (val lyrics = selectedLyrics?.lyrics) {
            is Lyrics.Word -> selectedLyrics.timingIndex ?: LyricsTimingIndex.word(lyrics.lines)
            is Lyrics.Line -> selectedLyrics.timingIndex ?: LyricsTimingIndex.line(lyrics.lines)
            else -> null
        }
    }

    if (selectedLyrics == null || timingIndex == null || timingIndex.lines.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(playerBottomBarControlSize)
                .clip(RoundedCornerShape(playerBottomBarControlSize / 2f))
                .background(playerItemContentColor.copy(alpha = 0.1f)),
        ) {
            if (selectedLyrics != null) {
                LyricsTicker(
                    lyrics = selectedLyrics.lyrics,
                    timingIndex = selectedLyrics.timingIndex,
                    offsetMs = offsetMs,
                    timelineState = timelineState,
                    isPlaying = isPlaying,
                    active = active,
                )
            } else {
                NoLyricsTicker()
            }
        }
        return
    }

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var isDragging by remember { mutableStateOf(false) }
    var offsetAnimJob by remember { mutableStateOf<Job?>(null) }
    val offsetAnimSpec = motionScheme.fastSpatialSpec<Float>()

    val maxOffsetMs = remember(timelineState, timingIndex) {
        val durationMs = timelineState.durationMs.toLong().coerceAtLeast(0L)
        val lastLineEndMs = timingIndex.lines.lastOrNull()?.line?.endMs ?: 0L
        maxOf(TIMELINE_MAX_OFFSET_MS, durationMs, lastLineEndMs).coerceAtMost(300_000L)
    }

    val animateOffsetTo: (Long) -> Unit = { rawTargetMs ->
        val targetMs = rawTargetMs.coerceIn(-maxOffsetMs, maxOffsetMs)
        offsetAnimJob?.cancel()
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val start = offsetMs.toFloat()
        val end = targetMs.toFloat()
        offsetAnimJob = scope.launch {
            val anim = Animatable(start)
            anim.animateTo(end, offsetAnimSpec) {
                onOffsetPreview(value.roundToLong().coerceIn(-maxOffsetMs, maxOffsetMs))
            }
            onOffsetCommit(targetMs)
        }
    }

    val resetOffset: () -> Unit = {
        if (offsetMs != 0L) animateOffsetTo(0L)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = colorScheme.surface,
        contentColor = colorScheme.onSurface,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .padding(horizontal = 8.dp)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithCache {
                        val fadeBrush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.06f to Color.Black,
                            0.94f to Color.Black,
                            1f to Color.Transparent,
                        )
                        onDrawWithContent {
                            drawContent()
                            drawRect(brush = fadeBrush, blendMode = BlendMode.DstIn)
                        }
                    },
            ) {
                LyricsTicker(
                    lyrics = selectedLyrics.lyrics,
                    timingIndex = timingIndex,
                    offsetMs = offsetMs,
                    timelineState = timelineState,
                    isPlaying = isPlaying,
                    active = active,
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                color = colorScheme.outlineVariant.copy(alpha = 0.35f),
            )

            VisualLyricsTimingTrack(
                timingIndex = timingIndex,
                timelineState = timelineState,
                offsetMs = offsetMs,
                maxOffsetMs = maxOffsetMs,
                active = active,
                isDragging = isDragging,
                onDraggingChange = { dragging ->
                    if (dragging) offsetAnimJob?.cancel()
                    isDragging = dragging
                },
                onOffsetPreview = onOffsetPreview,
                onOffsetCommit = { committed ->
                    offsetAnimJob?.cancel()
                    onOffsetCommit(committed.coerceIn(-maxOffsetMs, maxOffsetMs))
                },
                onJumpToTargetPosition = { targetPositionMs ->
                    val desiredOffset = snapCommittedOffset(
                        (targetPositionMs - timelineState.positionMs.toLong()).toDouble(),
                    ).coerceIn(-maxOffsetMs, maxOffsetMs)
                    animateOffsetTo(desiredOffset)
                },
                onDoubleTapReset = resetOffset,
            )

            LyricsSyncControlRow(
                offsetMs = offsetMs,
                isPlaying = isPlaying,
                isDragging = isDragging,
                interactive = active,
                onPlayPause = onPlayPause,
                onReset = resetOffset,
            )
        }
    }
}

@Composable
private fun VisualLyricsTimingTrack(
    timingIndex: LyricsTimingIndex,
    timelineState: PlayerTimelineState,
    offsetMs: Long,
    maxOffsetMs: Long,
    active: Boolean,
    isDragging: Boolean,
    onDraggingChange: (Boolean) -> Unit,
    onOffsetPreview: (Long) -> Unit,
    onOffsetCommit: (Long) -> Unit,
    onJumpToTargetPosition: (Long) -> Unit,
    onDoubleTapReset: () -> Unit,
) {
    val visualPosition = rememberLyricsVisualPosition(
        timelineState = timelineState,
        active = active,
        offsetMs = offsetMs,
    )
    val haptic = LocalHapticFeedback.current
    val currentOffsetMs by rememberUpdatedState(offsetMs)
    val currentMaxOffsetMs by rememberUpdatedState(maxOffsetMs)
    val currentOnPreview by rememberUpdatedState(onOffsetPreview)
    val currentOnCommit by rememberUpdatedState(onOffsetCommit)
    val currentOnDraggingChange by rememberUpdatedState(onDraggingChange)
    val currentOnDoubleTapReset by rememberUpdatedState(onDoubleTapReset)

    var trackWidthPx by remember { mutableIntStateOf(0) }
    var dragOffsetMs by remember { mutableDoubleStateOf(0.0) }

    val primaryColor = colorScheme.primary
    val primaryContainerColor = colorScheme.primaryContainer
    val onSurfaceColor = colorScheme.onSurface
    val onSurfaceVariantColor = colorScheme.onSurfaceVariant

    val offscreenCue by rememberLyricsStructure(timingIndex, visualPosition) {
        computeOffscreenCue(timingIndex, visualPosition.value)
    }

    val dragModifier = Modifier
        .pointerInput(active) {
            if (!active) return@pointerInput
            detectTapGestures(
                onDoubleTap = { currentOnDoubleTapReset() },
            )
        }
        .pointerInput(active) {
            if (!active) return@pointerInput
            var lastHapticBucket = 0L
            var lastSign = 0
            detectHorizontalDragGestures(
                onDragStart = {
                    val limit = currentMaxOffsetMs.toDouble()
                    dragOffsetMs = currentOffsetMs.toDouble().coerceIn(-limit, limit)
                    lastHapticBucket = currentOffsetMs / TIMELINE_HAPTIC_STEP_MS
                    lastSign = currentOffsetMs.compareTo(0L)
                    currentOnDraggingChange(true)
                },
                onDragEnd = {
                    currentOnDraggingChange(false)
                    val limit = currentMaxOffsetMs
                    val snapped = snapCommittedOffset(dragOffsetMs).coerceIn(-limit, limit)
                    if (snapped == 0L && currentOffsetMs != 0L) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    currentOnCommit(snapped)
                },
                onDragCancel = {
                    currentOnDraggingChange(false)
                    val limit = currentMaxOffsetMs
                    currentOnCommit(snapCommittedOffset(dragOffsetMs).coerceIn(-limit, limit))
                },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    val width = trackWidthPx.coerceAtLeast(1).toDouble()
                    val pxPerMs = width / (TIMELINE_HALF_WINDOW_MS * 2.0)
                    val deltaMs = -dragAmount / pxPerMs
                    val limit = currentMaxOffsetMs.toDouble()
                    dragOffsetMs = (dragOffsetMs + deltaMs).coerceIn(-limit, limit)
                    val previewMs = dragOffsetMs.roundToLong().coerceIn(-currentMaxOffsetMs, currentMaxOffsetMs)
                    val bucket = previewMs / TIMELINE_HAPTIC_STEP_MS
                    val sign = previewMs.compareTo(0L)
                    if (bucket != lastHapticBucket || (sign != lastSign && lastSign != 0)) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        lastHapticBucket = bucket
                        lastSign = sign
                    }
                    currentOnPreview(previewMs)
                },
            )
        }
        .pointerInput(active) {
            if (!active) return@pointerInput
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    val scroll = event.changes.firstOrNull()?.scrollDelta ?: continue
                    val axisDelta = if (abs(scroll.x) > abs(scroll.y)) scroll.x else scroll.y
                    if (axisDelta == 0f) continue
                    event.changes.forEach { it.consume() }
                    val direction = if (axisDelta > 0f) 1L else -1L
                    val limit = currentMaxOffsetMs
                    val nextOffset = (currentOffsetMs + direction * TIMELINE_WHEEL_STEP_MS)
                        .coerceIn(-limit, limit)
                    currentOnCommit(nextOffset)
                }
            }
        }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .onSizeChanged { trackWidthPx = it.width }
            .semantics { contentDescription = "Drag horizontally to align lyrics timing" },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(dragModifier)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val edgeFadeBrush = Brush.horizontalGradient(
                        0f to Color.Transparent,
                        TIMELINE_EDGE_FADE_FRACTION to Color.Black,
                        1f - TIMELINE_EDGE_FADE_FRACTION to Color.Black,
                        1f to Color.Transparent,
                    )
                    onDrawBehind {
                        drawLyricsTimingCanvas(
                            timingIndex = timingIndex,
                            visualPosition = visualPosition,
                            isDragging = isDragging,
                            primaryColor = primaryColor,
                            primaryContainerColor = primaryContainerColor,
                            onSurfaceColor = onSurfaceColor,
                            onSurfaceVariantColor = onSurfaceVariantColor,
                            edgeFadeBrush = edgeFadeBrush,
                        )
                    }
                },
        )

        AnimatedVisibility(
            visible = offscreenCue != null,
            enter = fadeIn(motionScheme.fastEffectsSpec()),
            exit = fadeOut(motionScheme.fastEffectsSpec()),
            modifier = Modifier
                .align(
                    if (offscreenCue?.isAhead == false) Alignment.CenterStart else Alignment.CenterEnd,
                )
                .padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
            val cue = offscreenCue
            if (cue != null) {
                Surface(
                    onClick = { onJumpToTargetPosition(cue.targetPositionMs) },
                    enabled = active,
                    shape = CircleShape,
                    color = colorScheme.surfaceContainerHigh,
                    contentColor = onSurfaceVariantColor,
                ) {
                    Text(
                        text = cue.label,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = typography.labelSmall,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawLyricsTimingCanvas(
    timingIndex: LyricsTimingIndex,
    visualPosition: State<Long>,
    isDragging: Boolean,
    primaryColor: Color,
    primaryContainerColor: Color,
    onSurfaceColor: Color,
    onSurfaceVariantColor: Color,
    edgeFadeBrush: Brush,
) {
    val width = size.width
    val height = size.height
    if (width <= 0f || height <= 0f) return

    val posMs = visualPosition.value
    val centerX = width / 2f
    val pxPerMs = width / (TIMELINE_HALF_WINDOW_MS * 2f)
    val windowStartMs = posMs - TIMELINE_HALF_WINDOW_MS
    val windowEndMs = posMs + TIMELINE_HALF_WINDOW_MS

    drawRulerTicks(
        posMs = posMs,
        centerX = centerX,
        pxPerMs = pxPerMs,
        windowStartMs = windowStartMs,
        windowEndMs = windowEndMs,
        tickColor = onSurfaceVariantColor,
        bottomY = height - 4.dp.toPx(),
    )

    drawLyricCapsules(
        timingIndex = timingIndex,
        posMs = posMs,
        centerX = centerX,
        pxPerMs = pxPerMs,
        windowStartMs = windowStartMs,
        windowEndMs = windowEndMs,
        primaryColor = primaryColor,
        primaryContainerColor = primaryContainerColor,
        onSurfaceColor = onSurfaceColor,
        laneCenterY = height * 0.42f,
    )

    drawRect(brush = edgeFadeBrush, blendMode = BlendMode.DstIn)

    val needleTop = 6.dp.toPx()
    val needleBottom = height - 4.dp.toPx()
    val needleColor = if (isDragging) primaryColor else primaryColor.copy(alpha = 0.9f)
    drawLine(
        color = needleColor,
        start = Offset(centerX, needleTop),
        end = Offset(centerX, needleBottom),
        strokeWidth = (if (isDragging) 3.dp else 2.25.dp).toPx(),
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawRulerTicks(
    posMs: Long,
    centerX: Float,
    pxPerMs: Float,
    windowStartMs: Long,
    windowEndMs: Long,
    tickColor: Color,
    bottomY: Float,
) {
    val firstTickMs = floor(windowStartMs.toDouble() / 250.0).toLong() * 250L
    val minorHeight = 4.dp.toPx()
    val halfSecHeight = 6.5.dp.toPx()
    val majorHeight = 10.dp.toPx()
    val minorStroke = 1.dp.toPx()
    val majorStroke = 1.5.dp.toPx()

    var tickMs = firstTickMs
    while (tickMs <= windowEndMs) {
        if (tickMs >= 0L) {
            val x = centerX + (tickMs - posMs) * pxPerMs
            val modSecond = ((tickMs % 1000L) + 1000L) % 1000L
            val isMajor = modSecond == 0L
            val isHalf = modSecond == 500L
            val tickHeight = when {
                isMajor -> majorHeight
                isHalf -> halfSecHeight
                else -> minorHeight
            }
            val alpha = when {
                isMajor -> 0.42f
                isHalf -> 0.24f
                else -> 0.14f
            }
            drawLine(
                color = tickColor.copy(alpha = alpha),
                start = Offset(x, bottomY - tickHeight),
                end = Offset(x, bottomY),
                strokeWidth = if (isMajor) majorStroke else minorStroke,
                cap = StrokeCap.Round,
            )
        }
        tickMs += 250L
    }
}

private fun DrawScope.drawLyricCapsules(
    timingIndex: LyricsTimingIndex,
    posMs: Long,
    centerX: Float,
    pxPerMs: Float,
    windowStartMs: Long,
    windowEndMs: Long,
    primaryColor: Color,
    primaryContainerColor: Color,
    onSurfaceColor: Color,
    laneCenterY: Float,
) {
    val lines = timingIndex.lines
    if (lines.isEmpty()) return

    val startIdx = timingIndex.lineIndexAtOrBefore(windowStartMs).coerceAtLeast(0)
    val activeHeight = 18.dp.toPx()
    val idleHeight = 14.dp.toPx()
    val capsuleGapPx = 2.dp.toPx()
    val notchStrokePx = 1.25.dp.toPx()

    for (index in startIdx until lines.size) {
        val lineTiming = lines[index]
        val line = lineTiming.line
        if (line.startMs > windowEndMs) break
        val endMs = maxOf(line.endMs, line.startMs + TIMELINE_MIN_CAPSULE_DURATION_MS)
        if (endMs < windowStartMs) continue

        val rawLeft = centerX + (line.startMs - posMs) * pxPerMs + capsuleGapPx / 2f
        val rawRight = centerX + (endMs - posMs) * pxPerMs - capsuleGapPx / 2f
        val leftX = rawLeft.coerceAtMost(rawRight - 4.dp.toPx())
        val widthPx = (rawRight - leftX).coerceAtLeast(6.dp.toPx())

        val isActive = posMs in line.startMs..endMs
        val isPast = endMs < posMs
        val capsuleHeight = if (isActive) activeHeight else idleHeight
        val topY = laneCenterY - capsuleHeight / 2f
        val corner = CornerRadius(capsuleHeight / 2f, capsuleHeight / 2f)

        if (isActive) {
            drawRoundRect(
                color = primaryContainerColor,
                topLeft = Offset(leftX, topY),
                size = Size(widthPx, capsuleHeight),
                cornerRadius = corner,
            )
            val progressWidth = (centerX - leftX).coerceIn(0f, widthPx)
            if (progressWidth > 1f) {
                drawRoundRect(
                    color = primaryColor,
                    topLeft = Offset(leftX, topY),
                    size = Size(progressWidth, capsuleHeight),
                    cornerRadius = corner,
                )
            }
        } else {
            val fillAlpha = if (isPast) 0.12f else 0.24f
            drawRoundRect(
                color = onSurfaceColor.copy(alpha = fillAlpha),
                topLeft = Offset(leftX, topY),
                size = Size(widthPx, capsuleHeight),
                cornerRadius = corner,
            )
        }

        if (lineTiming is WordLineTiming && widthPx > 28.dp.toPx()) {
            drawWordNotches(
                lineTiming = lineTiming,
                posMs = posMs,
                centerX = centerX,
                pxPerMs = pxPerMs,
                leftBound = leftX + 6.dp.toPx(),
                rightBound = leftX + widthPx - 6.dp.toPx(),
                topY = topY + capsuleHeight * 0.28f,
                bottomY = topY + capsuleHeight * 0.72f,
                notchColor = onSurfaceColor.copy(alpha = if (isActive) 0.35f else 0.18f),
                strokeWidth = notchStrokePx,
            )
        }
    }
}

private fun DrawScope.drawWordNotches(
    lineTiming: WordLineTiming,
    posMs: Long,
    centerX: Float,
    pxPerMs: Float,
    leftBound: Float,
    rightBound: Float,
    topY: Float,
    bottomY: Float,
    notchColor: Color,
    strokeWidth: Float,
) {
    val tokens = lineTiming.line.tokens
    for (i in 1 until tokens.size) {
        val x = centerX + (tokens[i].startMs - posMs) * pxPerMs
        if (x in leftBound..rightBound) {
            drawLine(
                color = notchColor,
                start = Offset(x, topY),
                end = Offset(x, bottomY),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun LyricsSyncControlRow(
    offsetMs: Long,
    isPlaying: Boolean,
    isDragging: Boolean,
    interactive: Boolean,
    onPlayPause: () -> Unit,
    onReset: () -> Unit,
) {
    val adjusted = offsetMs != 0L
    val labelText = formatCompactOffset(offsetMs)
    val labelColor = if (adjusted || isDragging) colorScheme.primary else colorScheme.onSurfaceVariant

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 8.dp),
    ) {
        Text(
            text = labelText,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 8.dp),
            style = typography.labelLarge,
            fontWeight = if (adjusted || isDragging) FontWeight.SemiBold else FontWeight.Medium,
            color = labelColor,
            maxLines = 1,
        )

        IconButton(
            onClick = onPlayPause,
            enabled = interactive,
            modifier = Modifier.align(Alignment.Center),
        ) {
            SwitchingIcon(
                icon = if (isPlaying) Res.drawable.ic_pause else Res.drawable.ic_play_arrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                iconSize = 24.dp,
                tint = colorScheme.onSurface,
            )
        }

        AnimatedVisibility(
            visible = adjusted,
            enter = fadeIn(motionScheme.fastEffectsSpec()),
            exit = fadeOut(motionScheme.fastEffectsSpec()),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            IconButton(
                onClick = onReset,
                enabled = interactive,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_restart_alt),
                    contentDescription = "Reset lyrics sync",
                    modifier = Modifier.size(20.dp),
                    tint = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private data class OffscreenLyricCue(
    val label: String,
    val isAhead: Boolean,
    val targetPositionMs: Long,
)

private fun computeOffscreenCue(
    timingIndex: LyricsTimingIndex,
    posMs: Long,
): OffscreenLyricCue? {
    val lines = timingIndex.lines
    if (lines.isEmpty()) return null
    val windowStart = posMs - TIMELINE_HALF_WINDOW_MS
    val windowEnd = posMs + TIMELINE_HALF_WINDOW_MS
    val prevIdx = timingIndex.lineIndexAtOrBefore(posMs)
    val prevLine = lines.getOrNull(prevIdx)?.line
    val nextLine = lines.getOrNull(prevIdx + 1)?.line

    val prevVisible = prevLine != null && maxOf(prevLine.endMs, prevLine.startMs + TIMELINE_MIN_CAPSULE_DURATION_MS) >= windowStart
    val nextVisible = nextLine != null && nextLine.startMs <= windowEnd
    if (prevVisible || nextVisible) return null

    if (nextLine != null) {
        val sec = ((nextLine.startMs - posMs).coerceAtLeast(1_000L) / 1_000.0).roundToInt()
        return OffscreenLyricCue(
            label = "+${sec}s ›",
            isAhead = true,
            targetPositionMs = nextLine.startMs,
        )
    }
    if (prevLine != null) {
        val sec = ((posMs - prevLine.startMs).coerceAtLeast(1_000L) / 1_000.0).roundToInt()
        return OffscreenLyricCue(
            label = "‹ -${sec}s",
            isAhead = false,
            targetPositionMs = prevLine.startMs,
        )
    }
    return null
}

private fun snapCommittedOffset(rawOffsetMs: Double): Long {
    if (abs(rawOffsetMs) <= TIMELINE_ZERO_SNAP_MS) return 0L
    return (rawOffsetMs / TIMELINE_COMMIT_STEP_MS).roundToLong() * TIMELINE_COMMIT_STEP_MS.toLong()
}

internal fun formatCompactOffset(offsetMs: Long): String {
    if (offsetMs == 0L) return "0.0s"
    val sign = if (offsetMs > 0L) "+" else "-"
    val absMs = abs(offsetMs)
    val wholeSec = absMs / 1_000L
    val hundredths = ((absMs % 1_000L) + 5L) / 10L
    val carriedSec = wholeSec + hundredths / 100L
    val rem = hundredths % 100L
    return if (rem % 10L == 0L) {
        "$sign$carriedSec.${rem / 10L}s"
    } else {
        "$sign$carriedSec.${rem.toString().padStart(2, '0')}s"
    }
}

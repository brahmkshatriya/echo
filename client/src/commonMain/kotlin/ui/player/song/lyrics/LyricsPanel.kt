package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import dev.brahmkshatriya.echo.app.ui.theme.playerItemBackgroundColor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_keyboard_arrow_down
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private const val FULL_LYRICS_ANCHOR_RATIO = 0.33f
private const val FULL_LYRICS_MOTION_DURATION_MS = 750
private const val FULL_LYRICS_MANUAL_RESYNC_DURATION_MS = 420
private const val FULL_LYRICS_STAGGER_PER_LINE_MS = 20
private const val FULL_LYRICS_MAX_STAGGER_MS = 200
private const val FULL_LYRICS_ANIMATED_ITEM_RADIUS = 12
private const val FULL_LYRICS_RENDER_BUFFER_VIEWPORTS = 1f
private val FullLyricsItemGap = 16.dp

private sealed interface FullLyricsDisplayItem {
    data class Line(val lineIndex: Int) : FullLyricsDisplayItem

    data class Gap(val timing: LyricsWaitingGap) : FullLyricsDisplayItem
}

private val FullLyricsDisplayItem.isGap: Boolean
    get() = this is FullLyricsDisplayItem.Gap

private fun FloatArray.lowerBound(value: Float): Int {
    var low = 0
    var high = size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (this[mid] < value) low = mid + 1 else high = mid
    }
    return low
}

private fun FloatArray.upperBound(value: Float): Int {
    var low = 0
    var high = size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (this[mid] <= value) low = mid + 1 else high = mid
    }
    return low
}

private fun fullLyricsTransitionOffset(
    startOffset: Float,
    elapsedMs: Float,
    distanceFromAnchor: Int,
    seeking: Boolean,
): Float {
    if (startOffset == 0f || distanceFromAnchor > FULL_LYRICS_ANIMATED_ITEM_RADIUS) return 0f
    val delayMs =
        if (seeking) 0
        else (distanceFromAnchor * FULL_LYRICS_STAGGER_PER_LINE_MS).coerceAtMost(FULL_LYRICS_MAX_STAGGER_MS)
    val durationMs = if (seeking) 140 else FULL_LYRICS_MOTION_DURATION_MS
    val progress = ((elapsedMs - delayMs).coerceAtLeast(0f) / durationMs.toFloat()).coerceIn(0f, 1f)
    return startOffset * (1f - FastOutSlowInEasing.transform(progress))
}

private class LyricsViewportSize {
    var constraints: Constraints? = null
}

/** Lyrics own vertical gestures, including leftover distance and velocity at their boundaries. */
private object LyricsScrollBoundary : NestedScrollConnection {
    @Suppress("unused", "RedundantSuppression")
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset = Offset(0f, available.y)

    override suspend fun onPostFling(
        @Suppress("unused", "RedundantSuppression") consumed: Velocity,
        available: Velocity,
    ): Velocity = Velocity(0f, available.y)
}

@Composable
private fun ReportLyricsScrollState(
    state: ScrollableState,
    active: Boolean,
    onChange: (ScrollableState?) -> Unit,
) {
    if (!active) return
    val currentOnChange by rememberUpdatedState(onChange)
    DisposableEffect(state) {
        currentOnChange(state)
        onDispose { currentOnChange(null) }
    }
}

@Composable
fun LyricsPanel(
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    lyrics: Lyrics,
    timingIndex: LyricsTimingIndex? = null,
    offsetMs: Long = 0L,
    userScrollEnabled: Boolean,
    chromeCollapsed: Boolean = false,
    onChromeInteraction: () -> Unit = {},
    onViewportMotionChange: (Boolean) -> Unit = {},
    onScrollStateChanged: (ScrollableState?) -> Unit = {},
    active: Boolean = true,
    viewportHeightPx: (() -> Float)? = null,
) {
    val viewport = remember { LyricsViewportSize() }
    val currentOnScroll by rememberUpdatedState(onViewportMotionChange)
    val canUserScroll by rememberUpdatedState(userScrollEnabled && active)
    val scrollCollapse = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (canUserScroll && source == NestedScrollSource.UserInput && available.y != 0f)
                    currentOnScroll(true)
                return Offset.Zero
            }
        }
    }
    val edgeFadeFraction = animateFloatAsState(
        targetValue = if (isPlaying) 0.25f else 0.10f,
        animationSpec = motionScheme.defaultSpatialSpec(),
        label = "Lyrics edge fade fraction",
    )
    val currentActive = rememberUpdatedState(active)
    val heldViewportHeight =
        remember(active, viewportHeightPx) {
            Snapshot.withoutReadObservation {
                viewportHeightPx?.invoke()
            }
        }
    val currentHeldHeight = rememberUpdatedState(heldViewportHeight)
    val visibleViewportHeight =
        viewportHeightPx?.let { height ->
            remember(height) {
                { if (currentActive.value) height() else currentHeldHeight.value ?: height() }
            }
        }
    // An outgoing page fades from its last frame. Opening the chrome should
    // resize the incoming cover, without reflowing the disappearing lyrics.
    val contentModifier = modifier
        .nestedScroll(LyricsScrollBoundary)
        .nestedScroll(scrollCollapse)
        .pointerInput(userScrollEnabled, active) {
            if (!canUserScroll) return@pointerInput
            awaitPointerEventScope {
                while (true) {
                    // Let the lyrics handle input first. Native lists can decline wheel
                    // events at an edge without dispatching a nested scroll at all.
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (event.hasVerticalScroll()) {
                        currentOnScroll(true)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }.layout { measurable, constraints ->
            val previous = viewport.constraints
            if (active || previous == null || previous.maxWidth != constraints.maxWidth) {
                viewport.constraints = constraints
            }
            val placeable = measurable.measure(viewport.constraints!!)
            layout(
                placeable.width.coerceIn(constraints.minWidth, constraints.maxWidth),
                placeable.height.coerceIn(constraints.minHeight, constraints.maxHeight),
            ) {
                placeable.place(0, 0)
            }
        }.padding(horizontal = 12.dp)
    when (lyrics) {
        is Lyrics.Simple -> SimpleLyricsPanel(
            text = lyrics.text,
            visibleViewportHeight = visibleViewportHeight,
            edgeFadeFraction = edgeFadeFraction,
            userScrollEnabled = userScrollEnabled,
            active = active,
            onScrollStateChanged = onScrollStateChanged,
            modifier = contentModifier,
        )

        is Lyrics.Line -> FullTimedLyrics(
            timingIndex =
                timingIndex ?: remember(lyrics.lines) { LyricsTimingIndex.line(lyrics.lines) },
            timelineState = timelineState,
            isPlaying = active && isPlaying,
            onSeek = onSeek,
            offsetMs = offsetMs,
            renderActive = active,
            visibleViewportHeightPx = visibleViewportHeight,
            edgeFadeFraction = edgeFadeFraction,
            userScrollEnabled = userScrollEnabled,
            chromeCollapsed = chromeCollapsed,
            onChromeInteraction = onChromeInteraction,
            onViewportMotionChange = onViewportMotionChange,
            onScrollStateChanged = onScrollStateChanged,
            modifier = contentModifier,
        )

        is Lyrics.Word -> FullTimedLyrics(
            timingIndex =
                timingIndex ?: remember(lyrics.lines) { LyricsTimingIndex.word(lyrics.lines) },
            timelineState = timelineState,
            isPlaying = active && isPlaying,
            onSeek = onSeek,
            offsetMs = offsetMs,
            renderActive = active,
            visibleViewportHeightPx = visibleViewportHeight,
            edgeFadeFraction = edgeFadeFraction,
            userScrollEnabled = userScrollEnabled,
            chromeCollapsed = chromeCollapsed,
            onChromeInteraction = onChromeInteraction,
            onViewportMotionChange = onViewportMotionChange,
            onScrollStateChanged = onScrollStateChanged,
            modifier = contentModifier,
        )
    }
}

@Composable
private fun SimpleLyricsPanel(
    text: String,
    visibleViewportHeight: (() -> Float)?,
    edgeFadeFraction: State<Float>,
    userScrollEnabled: Boolean,
    active: Boolean,
    onScrollStateChanged: (ScrollableState?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lines = remember(text) {
        text.replace("\r\n", "\n").replace('\r', '\n').trim().split('\n')
    }
    val lineStyle = typography.headlineMedium.copy(
        lineHeight = typography.headlineLarge.lineHeight,
    )
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val scrollState = rememberScrollState()
        ReportLyricsScrollState(scrollState, active, onScrollStateChanged)
        val topPadding = if (constraints.hasBoundedHeight) minOf(maxHeight * 0.16f, 112.dp) else 64.dp
        val bottomPadding = if (constraints.hasBoundedHeight) maxHeight / 2 else 64.dp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .lyricsEdgeFade(
                    viewportHeightPx = visibleViewportHeight,
                    backgroundColor = playerItemBackgroundColor,
                    fadeFraction = { edgeFadeFraction.value },
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(state = scrollState, enabled = userScrollEnabled)
                    .padding(
                        start = FullLyricsLinePadding,
                        end = FullLyricsLinePadding,
                        top = topPadding,
                        bottom = bottomPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                lines.forEach { rawLine ->
                    SimpleLyricsLine(rawLine = rawLine, lineStyle = lineStyle)
                }
            }
        }
    }
}

@Composable
private fun SimpleLyricsLine(
    rawLine: String,
    lineStyle: TextStyle,
) {
    val clean = rawLine.trim()
    if (clean.isEmpty()) {
        Spacer(Modifier.height(14.dp))
    } else {
        Text(
            text = clean,
            modifier = Modifier.fillMaxWidth(),
            style = lineStyle,
            color = colorScheme.onSurface,
        )
    }
}

@Composable
private fun FullTimedLyrics(
    onSeek: (Float) -> Unit,
    timingIndex: LyricsTimingIndex,
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    offsetMs: Long,
    renderActive: Boolean,
    visibleViewportHeightPx: (() -> Float)?,
    edgeFadeFraction: State<Float>,
    userScrollEnabled: Boolean,
    chromeCollapsed: Boolean,
    onChromeInteraction: () -> Unit,
    onViewportMotionChange: (Boolean) -> Unit,
    onScrollStateChanged: (ScrollableState?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOffsetMs by rememberUpdatedState(offsetMs)
    val playerSheet = LocalPlayerSheet.current
    val lyricsVisible by
    remember(playerSheet) {
        // Matches expandedListItemTransform: the expanded content has zero
        // alpha through the lower half of the sheet transition.
        derivedStateOf { (playerSheet?.progressState?.value ?: 1f) > 0.5f }
    }
    val visualPosition = rememberLyricsVisualPosition(
        timelineState = timelineState,
        active = lyricsVisible && renderActive,
        offsetMs = offsetMs,
    )
    var autoScrollSuppressed by rememberSaveable(timingIndex) { mutableStateOf(false) }
    var followLineIndex by rememberSaveable(timingIndex) { mutableIntStateOf(0) }
    var contentOffsetPx by rememberSaveable(timingIndex) { mutableFloatStateOf(Float.NaN) }
    var transitionStartOffsets by remember(timingIndex) { mutableStateOf(FloatArray(0)) }
    var transitionElapsedMs by remember(timingIndex) { mutableFloatStateOf(0f) }
    var transitionAnchorDisplayIndex by remember(timingIndex) { mutableIntStateOf(0) }
    var transitionSeeking by remember(timingIndex) { mutableStateOf(false) }
    var transitionGeneration by remember(timingIndex) { mutableIntStateOf(0) }
    var manualResyncNonce by remember(timingIndex) { mutableIntStateOf(0) }
    var directManualResyncActive by remember(timingIndex) { mutableStateOf(false) }
    var isInitialLayout by remember(timingIndex) { mutableStateOf(true) }
    var viewportWidthPx by remember(timingIndex) { mutableIntStateOf(0) }
    val viewportHeightPx = remember(timingIndex) { mutableFloatStateOf(0f) }
    var scrollAnchorY by rememberSaveable(timingIndex) { mutableFloatStateOf(Float.NaN) }
    val currentOnViewportMotionChange by rememberUpdatedState(onViewportMotionChange)
    val currentOnChromeInteraction by rememberUpdatedState(onChromeInteraction)
    val currentChromeCollapsed by rememberUpdatedState(chromeCollapsed)
    val displayItems = remember(timingIndex) {
        buildList {
            timingIndex.waitingGapBeforeFirst()?.let { add(FullLyricsDisplayItem.Gap(it)) }
            timingIndex.lines.forEachIndexed { lineIndex, _ ->
                add(FullLyricsDisplayItem.Line(lineIndex))
                timingIndex.waitingGapAfter(lineIndex)?.let { add(FullLyricsDisplayItem.Gap(it)) }
            }
        }
    }
    val gaps = remember(displayItems) { displayItems.filterIsInstance<FullLyricsDisplayItem.Gap>() }
    val visibleGaps by rememberLyricsStructure(gaps, visualPosition) {
        val positionMs = visualPosition.value
        gaps.filter { it.timing.isVisibleInFullLyrics(positionMs) }
    }
    val gapReveals = gaps.associateWith { gap ->
        key(gap) {
            val opening = gap in visibleGaps
            val reveal by animateFloatAsState(
                targetValue = if (opening) 1f else 0f,
                animationSpec = tween(if (opening) 520 else 420, easing = FastOutSlowInEasing),
                label = "Lyrics gap reveal",
            )
            reveal
        }
    }
    val lineDisplayIndices = remember(displayItems, timingIndex.lines.size) {
        IntArray(timingIndex.lines.size) { -1 }
            .also { indices ->
                displayItems.forEachIndexed { displayIndex, item ->
                    if (item is FullLyricsDisplayItem.Line)
                        indices[item.lineIndex] = displayIndex
                }
            }
    }
    val currentIsPlaying by rememberUpdatedState(isPlaying)
    val currentLineIndex by rememberLyricsStructure(timingIndex, visualPosition) {
        timingIndex.currentLineIndex(visualPosition.value)
    }
    val scrollTargetIndex by rememberLyricsStructure(timingIndex, visualPosition) {
        timingIndex.scrollTargetIndex(visualPosition.value)
    }
    val playbackState by rememberLyricsStructure(timingIndex, visualPosition) {
        timingIndex.playbackStateAt(visualPosition.value)
    }
    val isSeeking = renderActive && timelineState.isSeeking

    LaunchedEffect(timingIndex, lyricsVisible, renderActive) {
        // Align retained pages before fading them back into view. Hiding a
        // page must preserve its last scroll position throughout the fade.
        if (!lyricsVisible || !renderActive) return@LaunchedEffect
        isInitialLayout = true
        withFrameNanos {}
        withFrameNanos {}
        isInitialLayout = false
    }

    LaunchedEffect(userScrollEnabled) { if (!userScrollEnabled) autoScrollSuppressed = false }

    LaunchedEffect(transitionGeneration, lyricsVisible, renderActive) {
        if (
            !lyricsVisible ||
            !renderActive ||
            transitionGeneration == 0 ||
            transitionStartOffsets.isEmpty()
        )
            return@LaunchedEffect
        val generation = transitionGeneration
        val totalDurationMs = if (transitionSeeking) 140
        else FULL_LYRICS_MOTION_DURATION_MS + FULL_LYRICS_MAX_STAGGER_MS
        val animation = Animatable(0f)
        animation.animateTo(
            targetValue = totalDurationMs.toFloat(),
            animationSpec = tween(totalDurationMs, easing = LinearEasing),
        ) {
            if (transitionGeneration == generation) transitionElapsedMs = value
        }
        if (transitionGeneration == generation) transitionElapsedMs = totalDurationMs.toFloat()
    }

    // Chrome changes the visible bounds while this viewport keeps its full size.
    // Read the visible height in placement, drawing, and the visible-range lookup.
    Box(
        modifier =
            modifier.fillMaxSize().onSizeChanged { size ->
                val previousHeight = viewportHeightPx.floatValue
                val nextHeight = size.height.toFloat()
                viewportHeightPx.floatValue = nextHeight
                viewportWidthPx = size.width
                if (size.height <= 0) return@onSizeChanged
                if (scrollAnchorY.isNaN()) {
                    scrollAnchorY =
                        (visibleViewportHeightPx?.invoke() ?: nextHeight) *
                            FULL_LYRICS_ANCHOR_RATIO
                    return@onSizeChanged
                }
                if (previousHeight > 0f && abs(previousHeight - nextHeight) > 0.5f) {
                    val nextAnchor = nextHeight * FULL_LYRICS_ANCHOR_RATIO
                    val anchorDelta = nextAnchor - scrollAnchorY
                    scrollAnchorY = nextAnchor
                    if (!contentOffsetPx.isNaN()) contentOffsetPx += anchorDelta
                }
            }
    ) {
        val lineLayouts = rememberFullLyricsLineLayouts(timingIndex, viewportWidthPx)
        Box(Modifier.fillMaxSize().zIndex(1f), contentAlignment = Alignment.Center) {
            LyricsLoadingIndicator(
                visible = lineLayouts == null || timingIndex.lines.isEmpty(),
                animated = timingIndex.lines.isNotEmpty() && renderActive && lyricsVisible,
            )
        }
        if (scrollAnchorY.isNaN() || lineLayouts == null) return@Box
        val density = LocalDensity.current
        val itemGapPx = with(density) { FullLyricsItemGap.toPx() }
        val gapIndicatorHeightPx =
            with(density) { FullLyricsGapIndicatorHeight.roundToPx().toFloat() }
        val positionGroupGapPx = with(density) { FullLyricsPositionGroupGap.roundToPx() }
        val absolutePositions =
            remember(
                displayItems,
                gapReveals,
                lineLayouts,
                itemGapPx,
                gapIndicatorHeightPx,
                positionGroupGapPx,
            ) {
                computeFullLyricsDisplayPositions(
                    displayItems = displayItems,
                    timingIndex = timingIndex,
                    gapReveals = gapReveals,
                    lineLayouts = lineLayouts,
                    itemGapPx = itemGapPx,
                    gapIndicatorHeightPx = gapIndicatorHeightPx,
                    positionGroupGapPx = positionGroupGapPx,
                )
            }
        val targetDisplayIndex =
            lineDisplayIndices.getOrElse(scrollTargetIndex.coerceAtLeast(0)) { -1 }.coerceAtLeast(0)
        val targetContentOffsetPx =
            scrollAnchorY - absolutePositions.getOrElse(targetDisplayIndex) { 0f }
        // Keep scroll/transition coordinates stable while placement follows the
        // current visible viewport, including chrome animation and window resizing.
        val displayedContentOffsetPx = {
            val visibleHeight = visibleViewportHeightPx?.invoke() ?: viewportHeightPx.floatValue
            val baseOffset =
                if (contentOffsetPx.isNaN()) targetContentOffsetPx else contentOffsetPx
            baseOffset + visibleHeight * FULL_LYRICS_ANCHOR_RATIO - scrollAnchorY
        }
        var previousPositions by remember(timingIndex) { mutableStateOf<FloatArray?>(null) }
        val latestTargetContentOffsetPx by rememberUpdatedState(targetContentOffsetPx)
        val latestTargetDisplayIndex by rememberUpdatedState(targetDisplayIndex)
        val latestScrollTargetIndex by rememberUpdatedState(scrollTargetIndex)

        // Separate geometry reflows (e.g. gap reveal animations) from line transitions and manual
        // resync so per-frame gap animations never cancel the manual resync Animatable.
        LaunchedEffect(absolutePositions, scrollAnchorY) {
            val oldPositions = previousPositions
            previousPositions = absolutePositions
            if (latestScrollTargetIndex < 0) return@LaunchedEffect
            if (contentOffsetPx.isNaN()) {
                contentOffsetPx = targetContentOffsetPx
                return@LaunchedEffect
            }
            if (directManualResyncActive) return@LaunchedEffect
            val geometryShift = computeLyricsGeometryShift(
                oldPositions = oldPositions,
                newPositions = absolutePositions,
                autoScrollSuppressed = autoScrollSuppressed,
                scrollAnchorY = scrollAnchorY,
                storedOffset = contentOffsetPx,
                lineDisplayIndices = lineDisplayIndices,
                followLineIndex = followLineIndex,
            )
            if (autoScrollSuppressed && !isSeeking) {
                if (geometryShift != 0f) contentOffsetPx += geometryShift
            } else if (!isInitialLayout && geometryShift != 0f) {
                contentOffsetPx = targetContentOffsetPx
            }
        }

        LaunchedEffect(directManualResyncActive, timingIndex) {
            if (!directManualResyncActive || latestScrollTargetIndex < 0) return@LaunchedEffect
            transitionStartOffsets = FloatArray(displayItems.size)
            transitionElapsedMs = 0f
            transitionAnchorDisplayIndex = latestTargetDisplayIndex
            transitionSeeking = false
            followLineIndex = latestScrollTargetIndex
            val startOffset =
                if (contentOffsetPx.isNaN()) latestTargetContentOffsetPx else contentOffsetPx
            try {
                val progress = Animatable(0f)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = FULL_LYRICS_MANUAL_RESYNC_DURATION_MS,
                        easing = FastOutSlowInEasing,
                    ),
                ) {
                    val liveTarget = latestTargetContentOffsetPx
                    contentOffsetPx = startOffset + (liveTarget - startOffset) * value
                }
                contentOffsetPx = latestTargetContentOffsetPx
                followLineIndex = latestScrollTargetIndex
            } finally {
                directManualResyncActive = false
            }
        }

        LaunchedEffect(
            scrollTargetIndex,
            autoScrollSuppressed,
            isSeeking,
            isInitialLayout,
            timingIndex,
        ) {
            if (scrollTargetIndex < 0) return@LaunchedEffect
            if (autoScrollSuppressed && !isSeeking) return@LaunchedEffect
            if (directManualResyncActive && !isSeeking && !isInitialLayout) return@LaunchedEffect
            if (isSeeking) autoScrollSuppressed = false

            val currentTargetOffset = latestTargetContentOffsetPx
            val currentTargetDisplayIdx = latestTargetDisplayIndex
            val oldContentOffset =
                if (contentOffsetPx.isNaN()) currentTargetOffset else contentOffsetPx
            val commonDelta = oldContentOffset - currentTargetOffset

            if (isInitialLayout || contentOffsetPx.isNaN()) {
                directManualResyncActive = false
                contentOffsetPx = currentTargetOffset
                followLineIndex = scrollTargetIndex
                transitionStartOffsets = FloatArray(displayItems.size)
                transitionElapsedMs = 0f
                transitionAnchorDisplayIndex = currentTargetDisplayIdx
                return@LaunchedEffect
            }

            if (isSeeking) {
                directManualResyncActive = false
                transitionStartOffsets = FloatArray(displayItems.size)
                transitionElapsedMs = 0f
                transitionAnchorDisplayIndex = currentTargetDisplayIdx
                transitionSeeking = true
                contentOffsetPx = currentTargetOffset
                followLineIndex = scrollTargetIndex
                return@LaunchedEffect
            }

            if (followLineIndex == scrollTargetIndex && abs(commonDelta) < 0.5f) {
                contentOffsetPx = currentTargetOffset
                return@LaunchedEffect
            }

            val previousStarts = transitionStartOffsets
            val previousElapsed = transitionElapsedMs
            val previousAnchor = transitionAnchorDisplayIndex
            val previousSeeking = transitionSeeking
            val newStarts = FloatArray(displayItems.size) { displayIndex ->
                commonDelta + fullLyricsTransitionOffset(
                    startOffset = previousStarts.getOrElse(displayIndex) { 0f },
                    elapsedMs = previousElapsed,
                    distanceFromAnchor = abs(displayIndex - previousAnchor),
                    seeking = previousSeeking,
                )
            }

            transitionStartOffsets = newStarts
            transitionElapsedMs = 0f
            transitionAnchorDisplayIndex = currentTargetDisplayIdx
            transitionSeeking = isSeeking
            contentOffsetPx = currentTargetOffset
            followLineIndex = scrollTargetIndex
            transitionGeneration++
        }

        // Keep manual scroll limits stable while the chrome changes viewport height.
        val manualOverscrollPx = scrollAnchorY / FULL_LYRICS_ANCHOR_RATIO * 0.12f
        val scrollClampMin =
            if (absolutePositions.isEmpty()) 0f
            else scrollAnchorY - absolutePositions.last() - manualOverscrollPx
        val scrollClampMax = scrollAnchorY + manualOverscrollPx

        LaunchedEffect(scrollClampMin, scrollClampMax) {
            if (!contentOffsetPx.isNaN())
                contentOffsetPx = contentOffsetPx.coerceIn(scrollClampMin, scrollClampMax)
        }

        val renderedItemRange by rememberLyricsStructure(
            displayItems,
            absolutePositions,
            viewportHeightPx,
            visibleViewportHeightPx,
            targetContentOffsetPx,
        ) {
            if (absolutePositions.isEmpty()) displayItems.indices
            else {
                val baseOffset = displayedContentOffsetPx()
                val heightPx = visibleViewportHeightPx?.invoke() ?: viewportHeightPx.floatValue
                val bufferPx = heightPx * FULL_LYRICS_RENDER_BUFFER_VIEWPORTS
                val contentTop = -bufferPx - baseOffset
                val contentBottom = heightPx + bufferPx - baseOffset
                val first =
                    (absolutePositions.lowerBound(contentTop) - 1).coerceIn(
                        0,
                        displayItems.lastIndex,
                    )
                val last =
                    (absolutePositions.upperBound(contentBottom) + 1).coerceIn(
                        first,
                        displayItems.lastIndex,
                    )
                first..last
            }
        }

        val manualScrollState = rememberScrollableState { delta ->
            if (!userScrollEnabled || absolutePositions.isEmpty()) 0f
            else {
                var previousOffset =
                    if (contentOffsetPx.isNaN()) targetContentOffsetPx else contentOffsetPx
                if (!autoScrollSuppressed) {
                    // Hand off the line at the reading anchor without letting an auto-follow
                    // stagger keep moving rows relative to each other during a manual fling.
                    val anchor = (absolutePositions.upperBound(scrollAnchorY - previousOffset) - 1)
                        .coerceIn(0, absolutePositions.lastIndex)
                    previousOffset += fullLyricsTransitionOffset(
                        startOffset = transitionStartOffsets.getOrElse(anchor) { 0f },
                        elapsedMs = transitionElapsedMs,
                        distanceFromAnchor = abs(anchor - transitionAnchorDisplayIndex),
                        seeking = transitionSeeking,
                    )
                    transitionGeneration = 0
                    transitionStartOffsets = FloatArray(0)
                }
                autoScrollSuppressed = true
                directManualResyncActive = false
                val nextOffset = (previousOffset + delta).coerceIn(scrollClampMin, scrollClampMax)
                contentOffsetPx = nextOffset
                nextOffset - previousOffset
            }
        }

        ReportLyricsScrollState(manualScrollState, renderActive, onScrollStateChanged)
        LaunchedEffect(manualScrollState, autoScrollSuppressed, manualResyncNonce, renderActive) {
            if (!renderActive || !autoScrollSuppressed) return@LaunchedEffect

            snapshotFlow { manualScrollState.isScrollInProgress }
                .collectLatest { isScrolling ->
                    if (isScrolling) return@collectLatest

                    delay(3_000.milliseconds)
                    if (!currentIsPlaying) snapshotFlow { currentIsPlaying }.first { it }

                    if (autoScrollSuppressed) {
                        currentOnViewportMotionChange(true)
                        directManualResyncActive = true
                        autoScrollSuppressed = false
                    }
                }
        }

        val syncArrowPointsUp by remember(
            absolutePositions,
            lineDisplayIndices,
            currentLineIndex,
            scrollAnchorY,
            targetContentOffsetPx,
        ) {
            derivedStateOf {
                if (absolutePositions.isEmpty()) false
                else {
                    val currentDisplayIndex = lineDisplayIndices.getOrElse(currentLineIndex) { -1 }
                        .coerceAtLeast(0)
                    val baseOffset =
                        if (contentOffsetPx.isNaN()) targetContentOffsetPx else contentOffsetPx
                    val transitionOffset = fullLyricsTransitionOffset(
                        startOffset = transitionStartOffsets.getOrElse(currentDisplayIndex) { 0f },
                        elapsedMs = transitionElapsedMs,
                        distanceFromAnchor = abs(currentDisplayIndex - transitionAnchorDisplayIndex),
                        seeking = transitionSeeking,
                    )
                    absolutePositions.getOrElse(currentDisplayIndex) { 0f } + baseOffset + transitionOffset < scrollAnchorY
                }
            }
        }

        if (timingIndex.lines.isNotEmpty()) {
            FullTimedLyricsViewport(
                displayItems = displayItems,
                renderedItemRange = renderedItemRange,
                timingIndex = timingIndex,
                lineLayouts = lineLayouts,
                timelineState = timelineState,
                visualPosition = visualPosition,
                playbackState = playbackState,
                isPlaying = isPlaying && lyricsVisible,
                autoScrollSuppressed = autoScrollSuppressed,
                gapReveals = gapReveals,
                absolutePositions = absolutePositions,
                displayedContentOffsetPx = displayedContentOffsetPx,
                viewportHeightPx = viewportHeightPx,
                visibleViewportHeightPx = visibleViewportHeightPx,
                edgeFadeFraction = edgeFadeFraction,
                userScrollEnabled = userScrollEnabled,
                manualScrollState = manualScrollState,
                transitionStartOffsets = transitionStartOffsets,
                transitionElapsedMs = transitionElapsedMs,
                transitionAnchorDisplayIndex = transitionAnchorDisplayIndex,
                transitionSeeking = transitionSeeking,
                onLineClick = { startMs ->
                    val collapsed = currentChromeCollapsed
                    currentOnChromeInteraction()
                    if (!collapsed) {
                        val maxDuration = timelineState.durationMs.coerceAtLeast(0f)
                        val requested = (startMs - currentOffsetMs).toFloat().coerceIn(0f, maxDuration)
                        currentOnSeek(requested)
                        if (autoScrollSuppressed) manualResyncNonce++
                    }
                },
            )
        }

        val syncArrowRotation by animateFloatAsState(
            targetValue = if (syncArrowPointsUp) 180f else 0f,
            animationSpec = tween(220, easing = FastOutSlowInEasing),
        )

        AnimatedVisibility(
            visible = autoScrollSuppressed,
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .offset {
                        val fullHeight = viewportHeightPx.floatValue
                        val visibleHeight =
                            (visibleViewportHeightPx?.invoke() ?: fullHeight).coerceIn(
                                0f,
                                fullHeight,
                            )
                        IntOffset(x = 0, y = (visibleHeight - fullHeight).roundToInt())
                    }
                    .padding(bottom = 24.dp),
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        ) {
            Button(
                onClick = {
                    directManualResyncActive = true
                    autoScrollSuppressed = false
                },
                contentPadding =
                    PaddingValues(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
                shapes = ButtonDefaults.shapes(),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorScheme.onSecondaryContainer,
                        contentColor = colorScheme.secondaryContainer,
                    ),
            ) {
                Text("Sync")
                Spacer(Modifier.width(4.dp))
                Icon(
                    painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
                    contentDescription = if (syncArrowPointsUp) "Sync up" else "Sync down",
                    modifier = Modifier.graphicsLayer { rotationZ = syncArrowRotation },
                )
            }
        }
    }
}

private fun computeLyricsGeometryShift(
    oldPositions: FloatArray?,
    newPositions: FloatArray,
    autoScrollSuppressed: Boolean,
    scrollAnchorY: Float,
    storedOffset: Float,
    lineDisplayIndices: IntArray,
    followLineIndex: Int,
): Float {
    if (oldPositions == null || oldPositions === newPositions || oldPositions.size != newPositions.size) {
        return 0f
    }
    // Gap rows retain their indices for the stagger and have no height outside
    // their window. Keep the line at the reading anchor in place as they reflow.
    val anchor = if (autoScrollSuppressed) {
        (oldPositions.upperBound(scrollAnchorY - storedOffset) - 1).coerceAtLeast(0)
    } else {
        lineDisplayIndices.getOrElse(followLineIndex) { -1 }
    }
    return oldPositions.getOrElse(anchor) { 0f } - newPositions.getOrElse(anchor) { 0f }
}

@Composable
private fun FullTimedLyricsViewport(
    displayItems: List<FullLyricsDisplayItem>,
    renderedItemRange: IntRange,
    timingIndex: LyricsTimingIndex,
    lineLayouts: List<FullLyricsLineLayout>,
    timelineState: PlayerTimelineState,
    visualPosition: State<Long>,
    playbackState: LyricsPlaybackState,
    isPlaying: Boolean,
    autoScrollSuppressed: Boolean,
    gapReveals: Map<FullLyricsDisplayItem.Gap, Float>,
    absolutePositions: FloatArray,
    displayedContentOffsetPx: () -> Float,
    viewportHeightPx: MutableFloatState,
    visibleViewportHeightPx: (() -> Float)?,
    edgeFadeFraction: State<Float>,
    userScrollEnabled: Boolean,
    manualScrollState: ScrollableState,
    transitionStartOffsets: FloatArray,
    transitionElapsedMs: Float,
    transitionAnchorDisplayIndex: Int,
    transitionSeeking: Boolean,
    onLineClick: (startMs: Long) -> Unit,
) {
    val scrollModifier = if (userScrollEnabled) {
        Modifier.scrollable(state = manualScrollState, orientation = Orientation.Vertical)
    } else Modifier
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .lyricsEdgeFade(
                viewportHeightPx = { visibleViewportHeightPx?.invoke() ?: viewportHeightPx.floatValue },
                backgroundColor = playerItemBackgroundColor,
                fadeFraction = { edgeFadeFraction.value },
            )
            .then(scrollModifier)
    ) {
        Box(
            modifier = Modifier.fillMaxSize().offset {
                IntOffset(x = 0, y = displayedContentOffsetPx().roundToInt())
            }
        ) {
            val resolvedViewportHeight = {
                visibleViewportHeightPx?.invoke() ?: viewportHeightPx.floatValue
            }
            renderedItemRange.forEach { displayIndex ->
                val displayItem = displayItems[displayIndex]
                // Keep the row composed until its exit animation has finished.
                if (displayItem is FullLyricsDisplayItem.Gap && gapReveals.getValue(displayItem) <= 0f) {
                    return@forEach
                }
                val gapReveal =
                    if (displayItem is FullLyricsDisplayItem.Gap) gapReveals.getValue(displayItem)
                    else 0f
                val rowTransitionOffset = {
                    fullLyricsTransitionOffset(
                        startOffset = transitionStartOffsets.getOrElse(displayIndex) { 0f },
                        elapsedMs = transitionElapsedMs,
                        distanceFromAnchor = abs(displayIndex - transitionAnchorDisplayIndex),
                        seeking = transitionSeeking,
                    )
                }
                key(displayItem) {
                    FullTimedLyricsDisplayRow(
                        displayItem = displayItem,
                        timingIndex = timingIndex,
                        lineLayouts = lineLayouts,
                        timelineState = timelineState,
                        visualPosition = visualPosition,
                        playbackState = playbackState,
                        isPlaying = isPlaying,
                        autoScrollSuppressed = autoScrollSuppressed,
                        gapReveal = gapReveal,
                        absoluteY = absolutePositions[displayIndex],
                        displayedContentOffsetPx = displayedContentOffsetPx,
                        viewportHeightPx = resolvedViewportHeight,
                        transitionOffset = rowTransitionOffset,
                        onLineClick = onLineClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun FullTimedLyricsDisplayRow(
    displayItem: FullLyricsDisplayItem,
    timingIndex: LyricsTimingIndex,
    lineLayouts: List<FullLyricsLineLayout>,
    timelineState: PlayerTimelineState,
    visualPosition: State<Long>,
    playbackState: LyricsPlaybackState,
    isPlaying: Boolean,
    autoScrollSuppressed: Boolean,
    gapReveal: Float,
    absoluteY: Float,
    displayedContentOffsetPx: () -> Float,
    viewportHeightPx: () -> Float,
    transitionOffset: () -> Float,
    onLineClick: (startMs: Long) -> Unit,
) {
    val itemTopPx = { displayedContentOffsetPx() + absoluteY + transitionOffset() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
                layout(placeable.width, 0) { placeable.place(0, 0) }
            }
            .offset { IntOffset(x = 0, y = (absoluteY + transitionOffset()).roundToInt()) },
    ) {
        when (displayItem) {
            is FullLyricsDisplayItem.Line -> {
                val lineIndex = displayItem.lineIndex
                val lineTiming = timingIndex.lines[lineIndex]
                val startsNewPositionGroup = lineIndex > 0 &&
                    timingIndex.lines[lineIndex - 1].line.position != lineTiming.line.position
                val clickAction = remember(lineTiming, onLineClick) {
                    { onLineClick(lineTiming.line.startMs) }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .lyricsItemViewport(itemTopPx = itemTopPx, viewportHeightPx = viewportHeightPx)
                        .padding(top = if (startsNewPositionGroup) FullLyricsPositionGroupGap else 0.dp),
                ) {
                    val isActive = playbackState.isActive(lineIndex)
                    val isPast = playbackState.isPast(lineIndex)
                    when (lineTiming) {
                        is WordLineTiming -> FullTimedLyricsLine(
                            timingIndex = timingIndex,
                            lineTiming = lineTiming,
                            lineLayout = lineLayouts[lineIndex],
                            timelineState = timelineState,
                            positionMs = visualPosition,
                            isActive = isActive,
                            isPast = isPast,
                            onClick = clickAction,
                        )

                        is LineTiming -> FullLineLyricsLine(
                            lineTiming = lineTiming,
                            lineLayout = lineLayouts[lineIndex],
                            positionMs = visualPosition,
                            isActive = isActive,
                            isPast = isPast,
                            onClick = clickAction,
                        )
                    }
                }
            }

            is FullLyricsDisplayItem.Gap -> {
                FullLyricsTimelineGapIndicator(
                    waitingGap = displayItem.timing,
                    positionMs = visualPosition,
                    isPlaying = isPlaying,
                    autoScrollSuppressed = autoScrollSuppressed,
                    reveal = gapReveal,
                    modifier = Modifier
                        .fillMaxWidth()
                        .lyricsItemViewport(itemTopPx = itemTopPx, viewportHeightPx = viewportHeightPx),
                )
            }
        }
    }
}

private fun PointerEvent.hasVerticalScroll(): Boolean = when (type) {
    PointerEventType.Scroll -> changes.any { it.scrollDelta.y != 0f }
    PointerEventType.PanStart,
    PointerEventType.PanMove,
    PointerEventType.PanEnd -> changes.any { change ->
        change.panOffset.y != 0f || change.historical.any { it.panOffset.y != 0f }
    }
    else -> false
}

private fun computeFullLyricsDisplayPositions(
    displayItems: List<FullLyricsDisplayItem>,
    timingIndex: LyricsTimingIndex,
    gapReveals: Map<FullLyricsDisplayItem.Gap, Float>,
    lineLayouts: List<FullLyricsLineLayout>,
    itemGapPx: Float,
    gapIndicatorHeightPx: Float,
    positionGroupGapPx: Int,
): FloatArray = FloatArray(displayItems.size).also { offsets ->
    var y = 0f
    displayItems.forEachIndexed { index, item ->
        offsets[index] = y
        val height = when (item) {
            is FullLyricsDisplayItem.Gap -> gapIndicatorHeightPx * gapReveals.getValue(item)
            is FullLyricsDisplayItem.Line -> {
                val lineIndex = item.lineIndex
                val startsNewGroup =
                    lineIndex > 0 &&
                        timingIndex.lines[lineIndex - 1].line.position !=
                        timingIndex.lines[lineIndex].line.position
                lineLayouts[lineIndex].heightPx.toFloat() +
                    if (startsNewGroup) positionGroupGapPx else 0
            }
        }
        val nextItem = displayItems.getOrNull(index + 1)
        val gap = when {
            nextItem == null || item.isGap -> 0f
            nextItem is FullLyricsDisplayItem.Gap -> itemGapPx * (1f - gapReveals.getValue(nextItem))
            else -> itemGapPx
        }
        y += height + gap
    }
}

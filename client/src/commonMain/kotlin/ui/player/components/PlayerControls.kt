package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.platform.hasTouchInput
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.ui.components.MorphingProgressIconButton
import dev.brahmkshatriya.echo.app.ui.components.SquigglySlider
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.components.playbackTrackClover6Sided
import dev.brahmkshatriya.echo.app.ui.player.artwork.LocalPlayerFavouriteAccent
import dev.brahmkshatriya.echo.app.ui.player.artwork.favouriteButtonPalette
import dev.brahmkshatriya.echo.app.ui.theme.playerItemBackgroundColor
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_favorite
import echo.client.generated.resources.ic_favorite_filled
import echo.client.generated.resources.ic_more_vert
import echo.client.generated.resources.ic_pause
import echo.client.generated.resources.ic_play_arrow
import echo.client.generated.resources.ic_repeat
import echo.client.generated.resources.ic_repeat_on
import echo.client.generated.resources.ic_repeat_one_on
import echo.client.generated.resources.ic_shuffle
import echo.client.generated.resources.ic_shuffle_on
import echo.client.generated.resources.ic_skip_next
import echo.client.generated.resources.ic_skip_next_32
import echo.client.generated.resources.ic_skip_previous
import echo.client.generated.resources.ic_skip_previous_32
import echo.client.generated.resources.ic_volume_off
import echo.client.generated.resources.ic_volume_up
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

@Composable
fun defaultIconButtonColors() =
    IconButtonDefaults.iconButtonColors(
        contentColor = playerItemContentColor,
        containerColor = playerItemContentColor.copy(0.1f),
        disabledContainerColor = playerItemContentColor.copy(0.05f),
        disabledContentColor = playerItemContentColor.copy(0.5f),
    )

@Composable
fun RepeatButton(mode: RepeatMode, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TransparentIconButton(
        onClick = onClick,
        modifier = modifier,
        contentColor = playerItemContentColor,
        pressedContainerColor = colorScheme.secondary,
        pressedContentColor = colorScheme.onSecondary,
    ) {
        SwitchingIcon(
            icon =
                when (mode) {
                    RepeatMode.Off -> Res.drawable.ic_repeat
                    RepeatMode.All -> Res.drawable.ic_repeat_on
                    RepeatMode.One -> Res.drawable.ic_repeat_one_on
                },
            contentDescription =
                when (mode) {
                    RepeatMode.Off -> "Repeat off; enable repeat all"
                    RepeatMode.All -> "Repeat all; enable repeat one"
                    RepeatMode.One -> "Repeat one; disable repeat"
                },
        )
    }
}

@Composable
fun PreviousButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    shapes: IconButtonShapes? = null,
    iconSize: Dp = if (large) 32.dp else 24.dp,
) {
    TransparentIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shapes = shapes,
        interactionSource = interactionSource,
        contentColor = playerItemContentColor,
        pressedContainerColor = colorScheme.tertiary,
        pressedContentColor = colorScheme.onTertiary,
    ) {
        SwitchingIcon(
            icon = if (large) Res.drawable.ic_skip_previous_32 else Res.drawable.ic_skip_previous,
            contentDescription = "Previous item",
            iconSize = iconSize,
        )
    }
}

internal val PlayPauseStrokeWidth = 3.5.dp
internal val PlayPauseGapWidth = 4.25.dp
internal val PlayPauseReferenceSize = 52.dp
internal val PlayPauseLargeIconSize = 30.dp

/** Progress uses the button's ring when its seekbar is hidden. */
@Composable
fun PlayPauseButton(
    isPlaying: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    timelineState: PlayerTimelineState? = null,
    timelineVisible: Boolean = true,
) {
    val ringTimeline = timelineState?.takeIf { !timelineVisible && it.durationMs > 0f }
    MorphingProgressIconButton(
        progress = ringTimeline?.let { timeline ->
            {
                val duration = timeline.durationMs
                if (duration > 0f) timeline.positionMs / duration else 0f
            }
        },
        isPlaying = isPlaying,
        indeterminate = isLoading,
        strokeWidth = PlayPauseStrokeWidth,
        gapWidth = PlayPauseGapWidth,
        referenceSize = PlayPauseReferenceSize,
        trackPolygon = playbackTrackClover6Sided(),
        onClick = onClick,
        backgroundColor = colorScheme.primary.copy(alpha = 0.33f),
        progressColor = colorScheme.primary,
        buttonColor = colorScheme.primary,
        modifier = modifier,
    ) {
        SwitchingIcon(
            icon = when {
                isPlaying -> Res.drawable.ic_pause
                else -> Res.drawable.ic_play_arrow
            },
            contentDescription =
                when {
                    isLoading -> "Song loading"
                    isPlaying -> "Pause"
                    else -> "Play"
                },
            tint = colorScheme.onPrimary,
            iconSize = if (large) PlayPauseLargeIconSize else null,
        )
    }
}

@Composable
fun NextButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    shapes: IconButtonShapes? = null,
    iconSize: Dp = if (large) 32.dp else 24.dp,
) {
    TransparentIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shapes = shapes,
        interactionSource = interactionSource,
        contentColor = playerItemContentColor,
        pressedContainerColor = colorScheme.tertiary,
        pressedContentColor = colorScheme.onTertiary,
    ) {
        SwitchingIcon(
            icon = if (large) Res.drawable.ic_skip_next_32 else Res.drawable.ic_skip_next,
            contentDescription = "Next item",
            iconSize = iconSize,
        )
    }
}

internal fun controllerEdgeIconHalfWidths(
    shuffleEnabled: Boolean,
    repeatMode: RepeatMode,
): Pair<Dp, Dp> =
    (if (shuffleEnabled) 11.dp else 8.dp) to
            (if (repeatMode == RepeatMode.Off) 8.5.dp else 11.dp)

@Composable
fun Controller(
    isPlaying: Boolean,
    isLoading: Boolean,
    nextEnabled: Boolean,
    shuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    onShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    topPadding: Dp = 28.dp,
    horizontalPadding: Dp = 12.dp,
    coverEdgeInset: Dp? = null,
) =
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .padding(top = topPadding, bottom = 20.dp)
    ) {
        val expandedShapes =
            IconButtonDefaults.shapes(
                shape = RoundedCornerShape(50),
                pressedShape = RoundedCornerShape(16.dp),
            )
        val sideHeight = (maxWidth / 5).coerceAtMost(48.dp)
        val sideWidth = sideHeight.coerceAtMost(44.dp)
        // The outer buttons show a glyph inside their wider hit area. Give Play/Pause
        // the same inset so SpaceBetween aligns the gaps between the visible controls.
        val sideGlyphWidth = 22.dp
        val playMargin = maxOf(4.dp, (sideWidth - sideGlyphWidth) / 2)
        val transportWidth = (maxWidth - (sideWidth + playMargin) * 2).coerceAtLeast(0.dp)
        val skipSize = (transportWidth / 3).coerceAtMost(56.dp)
        val playSize = (transportWidth - skipSize * 2).coerceAtMost(52.dp)
        // The filled and unfilled vectors have different visible widths in their 24 dp assets.
        val (shuffleHalfWidth, repeatHalfWidth) = controllerEdgeIconHalfWidths(
            shuffleEnabled,
            repeatMode
        )
        val shuffleOffset = coverEdgeInset?.let { inset ->
            inset - sideWidth / 2 + shuffleHalfWidth
        } ?: 0.dp
        val repeatOffset = coverEdgeInset?.let { inset ->
            sideWidth / 2 - repeatHalfWidth - inset
        } ?: 0.dp
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransparentIconButton(
                onClick = onShuffle,
                checked = shuffleEnabled,
                modifier = Modifier.offset(x = shuffleOffset).size(sideWidth, sideHeight),
                contentColor = playerItemContentColor,
                pressedContainerColor = colorScheme.secondary,
                pressedContentColor = colorScheme.onSecondary,
            ) {
                SwitchingIcon(
                    icon = if (shuffleEnabled) Res.drawable.ic_shuffle_on else Res.drawable.ic_shuffle,
                    contentDescription = "Shuffle",
                )
            }
            PreviousButton(
                enabled = true,
                onClick = onPrevious,
                modifier = Modifier.size(skipSize),
                large = true,
                shapes = expandedShapes,
            )
            PlayPauseButton(
                isPlaying = isPlaying,
                isLoading = isLoading,
                onClick = onPlayPause,
                modifier = Modifier.padding(horizontal = playMargin).size(playSize),
                large = true,
            )
            NextButton(
                enabled = nextEnabled,
                onClick = onNext,
                modifier = Modifier.size(skipSize),
                large = true,
                shapes = expandedShapes,
            )
            RepeatButton(
                repeatMode,
                onRepeat,
                Modifier.offset(x = repeatOffset).size(sideWidth, sideHeight),
            )
        }
    }

@Composable
fun MoreButton(modifier: Modifier = Modifier, alignToEnd: Boolean = false) {
    val alignment = if (alignToEnd) Modifier.layout { measurable, constraints ->
        val button = measurable.measure(constraints)
        // The 24 dp vector draws its dots 2 dp on either side of the center.
        val visualEnd = (button.width / 2f + 2.dp.toPx()).roundToInt()
        layout(constraints.constrainWidth(visualEnd), button.height) {
            button.placeRelative(0, 0)
        }
    } else Modifier
    TransparentIconButton(
        onClick = {},
        modifier = modifier.then(alignment).height(44.dp).width(36.dp),
        contentColor = playerItemContentColor,
    ) {
        Icon(painterResource(Res.drawable.ic_more_vert), contentDescription = "Close Player")
    }
}

@Composable
fun LikeToggle(favourite: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val (accent, onAccent) = playerItemBackgroundColor.favouriteButtonPalette(
        dark = colorScheme.background.luminance() < 0.20f,
        artworkAccent = LocalPlayerFavouriteAccent.current,
    )
    TransparentIconButton(
        checked = favourite,
        onClick = { onCheckedChange(!favourite) },
        modifier = Modifier.size(44.dp),
        shape = animatedPolygonIconShape(
            shape = MaterialShapes.Clover4Leaf,
            pressedShape = MaterialShapes.Square,
            checkedShape = MaterialShapes.Clover4Leaf,
            checked = favourite,
            interactionSource = interactionSource,
        ),
        interactionSource = interactionSource,
        contentColor = playerItemContentColor,
        pressedContainerColor = accent,
        pressedContentColor = onAccent,
    ) {
        SwitchingIcon(
            icon = if (favourite) Res.drawable.ic_favorite_filled else Res.drawable.ic_favorite,
            contentDescription = if (favourite) "Unfavourite" else "Favourite",
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

fun formatTime(ms: Float): String {
    val totalSeconds = (ms / 1000).toInt().coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

@Composable
fun TimelineWithVolume(
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    volume: FloatState,
    lastAudibleVolume: FloatState,
    onVolumeChange: (Float) -> Unit,
    onSeekPreview: (Float) -> Unit,
    onSeekCommit: () -> Unit,
    onSeekCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.widthIn(256.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Timeline(
            timelineState,
            isPlaying,
            onSeekPreview,
            onSeekCommit,
            onSeekCancel,
            Modifier.weight(1f),
        )
        VolumeAdjuster(volume, lastAudibleVolume, onVolumeChange)
    }
}

@Composable
fun Timeline(
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    onSeekPreview: (Float) -> Unit,
    onSeekCommit: () -> Unit,
    onSeekCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mergedStyle = LocalTextStyle.current.merge(typography.labelLarge)

    var showRemainingTime by remember { mutableStateOf(false) }
    val timeLabels = rememberTimelineLabels(timelineState, showRemainingTime)
    val (currentTimeLabel, endLabel) = timeLabels.value
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = currentTimeLabel,
            style = mergedStyle,
            modifier = Modifier.widthIn(min = 40.dp).padding(8.dp, 4.dp),
            textAlign = TextAlign.Center,
        )

        PlayerSlider(
            modifier = Modifier.weight(1f).height(32.dp),
            timelineState = timelineState,
            isPlaying = isPlaying,
            onSeekPreview = onSeekPreview,
            onSeekCommit = onSeekCommit,
            onSeekCancel = onSeekCancel,
        )

        PlayerEndTimestamp(
            text = endLabel,
            style = mergedStyle,
            showLiveIndicator = timelineState.showLiveIndicator,
            onClick = { showRemainingTime = !showRemainingTime },
            modifier = Modifier.widthIn(min = 40.dp),
        )
    }
}

@Composable
fun PlayerSlider(
    modifier: Modifier = Modifier,
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    onSeekPreview: (Float) -> Unit,
    onSeekCommit: () -> Unit,
    onSeekCancel: () -> Unit,
) {
    val rangeMS = remember(timelineState.durationMs) { 0f..timelineState.durationMs }
    val interactionSource = remember(timelineState) { MutableInteractionSource() }
    val isDragged by interactionSource.collectIsDraggedAsState()
    val currentOnSeekCancel by rememberUpdatedState(onSeekCancel)
    val trackColor = playerItemContentColor
    LaunchedEffect(timelineState, isDragged) { if (!isDragged) currentOnSeekCancel() }
    androidx.compose.runtime.DisposableEffect(timelineState) { onDispose { onSeekCancel() } }

    SquigglySlider(
        enabled = timelineState.durationMs > 0f,
        valueRange = rangeMS,
        value = { timelineState.positionMs },
        bufferedValue = { timelineState.bufferedMs },
        onValueChange = onSeekPreview,
        onValueChangeFinished = onSeekCommit,
        modifier = modifier.pointerHoverIcon(PointerIcon.Hand),
        interactionSource = interactionSource,
        squiggleAmplitude = if (isPlaying) 0.66f else 0f,
        squiggleWavelength = 40.dp,
        waveSpeed = 40.dp,
        trackHeight = 16.dp,
        trackStrokeWidth = 4.dp,
        draggedTrackStrokeWidth = 12.dp,
        trackCornerSize = Dp.Unspecified,
        trackInsideCornerSize = 2.dp,
        stopIndicatorSize = 3.dp,
        thumbSize = DpSize(4.dp, 24.dp),
        activeColor = colorScheme.primary,
        inactiveColor = trackColor.copy(alpha = 0.10f),
        bufferedColor = trackColor.copy(alpha = 0.35f),
    )
}

@Composable
fun VolumeAdjuster(
    position: FloatState,
    lastAudiblePosition: FloatState,
    onVolumeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 38.dp,
    sliderAfterIcon: Boolean = false,
) {
    val pillPadding = if (sliderAfterIcon) 0.dp else 4.dp
    val sliderEdge = if (sliderAfterIcon) Alignment.Start else Alignment.End
    val sliderWidthMotion = motionScheme.fastSpatialSpec<IntSize>()
    val sliderFadeMotion = motionScheme.fastEffectsSpec<Float>()
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered = interactionSource.collectIsHoveredAsState()
    val pillColor = defaultIconButtonColors().containerColor
    val pillAlpha = if (sliderAfterIcon) {
        animateFloatAsState(
            targetValue = if (isHovered.value) 1f else 0f,
            animationSpec = sliderFadeMotion,
            label = "Volume hover background",
        )
    } else null
    val hasTouch = hasTouchInput.value
    var isSliderPinned by remember { mutableStateOf(false) }
    val sliderInteraction = remember { MutableInteractionSource() }
    val isSliderDragged = sliderInteraction.collectIsDraggedAsState()
    val currentVolume by rememberUpdatedState(position)
    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)

    fun toggleMute() =
        onVolumeChange(
            if (position.floatValue > 0f) 0f
            else lastAudiblePosition.floatValue.coerceAtLeast(0.01f)
        )

    val volumeButton: @Composable () -> Unit = {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides buttonSize) {
            IconButton(
                onClick = { if (hasTouch) isSliderPinned = !isSliderPinned else toggleMute() },
                modifier = Modifier.size(buttonSize),
            ) {
                val muted = position.floatValue == 0f
                SwitchingIcon(
                    icon = if (muted) Res.drawable.ic_volume_off else Res.drawable.ic_volume_up,
                    contentDescription = if (hasTouch) {
                        if (isSliderPinned) "Unpin volume slider" else "Pin volume slider"
                    } else {
                        if (muted) "Unmute" else "Mute"
                    },
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }

    Row(
        modifier =
            modifier.height(buttonSize + pillPadding * 2)
                .clip(RoundedCornerShape(100))
                .hoverable(interactionSource)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (event.type != PointerEventType.Scroll ||
                                event.changes.any { it.isConsumed }
                            ) continue
                            var delta = 0f
                            event.changes.forEach { delta += it.scrollDelta.y }
                            if (delta == 0f) continue
                            // Own the gesture even when volume is already at its limit.
                            event.changes.forEach { it.consume() }
                            currentOnVolumeChange(
                                (currentVolume.floatValue - delta * 0.0015f).coerceIn(0f, 1f)
                            )
                        }
                    }
                }
                .drawBehind {
                    drawRect(pillColor, alpha = pillAlpha?.value ?: 1f)
                }
                .padding(pillPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sliderAfterIcon) volumeButton()
        AnimatedVisibility(
            visible = isHovered.value || isSliderDragged.value || (hasTouch && isSliderPinned),
            enter = fadeIn(sliderFadeMotion) +
                    expandHorizontally(sliderWidthMotion, expandFrom = sliderEdge),
            exit = fadeOut(sliderFadeMotion) +
                    shrinkHorizontally(sliderWidthMotion, shrinkTowards = sliderEdge),
        ) {
            val sliderModifier = if (sliderAfterIcon) {
                Modifier.width(96.dp).height(buttonSize).padding(start = 4.dp, end = 12.dp)
            } else {
                Modifier.padding(end = 4.dp).width(96.dp).height(buttonSize)
                    .padding(start = 12.dp, end = 4.dp)
            }
            SquigglySlider(
                value = { position.floatValue },
                modifier = sliderModifier.semantics { contentDescription = "Volume" }
                    .pointerHoverIcon(PointerIcon.Hand),
                interactionSource = sliderInteraction,
                onValueChange = onVolumeChange,
                squiggleAmplitude = 0f,
                trackStrokeWidth = 4.dp,
                draggedTrackStrokeWidth = 8.dp,
                thumbSize = DpSize(4.dp, 20.dp),
                activeColor = colorScheme.primary,
                inactiveColor = colorScheme.primary.copy(0.25f),
            )
        }
        if (!sliderAfterIcon) volumeButton()
    }
}

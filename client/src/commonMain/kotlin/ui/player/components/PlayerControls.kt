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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.platform.hasTouchInput
import dev.brahmkshatriya.echo.app.playback.MAX_PLAYBACK_VOLUME
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.settings.LocalAppSettings
import dev.brahmkshatriya.echo.app.ui.components.MorphingProgressIconButton
import dev.brahmkshatriya.echo.app.ui.components.SquigglySlider
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.components.playbackTrackClover6Sided
import dev.brahmkshatriya.echo.app.ui.components.snapSliderValue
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
import kotlin.math.expm1
import kotlin.math.ln
import kotlin.math.ln1p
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
            fill = true,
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
    bottomPadding: Dp = 20.dp,
    horizontalPadding: Dp = 8.dp,
) =
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .padding(top = topPadding, bottom = bottomPadding)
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransparentIconButton(
                onClick = onShuffle,
                checked = shuffleEnabled,
                modifier = Modifier.size(sideWidth, sideHeight),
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
                Modifier.size(sideWidth, sideHeight),
            )
        }
    }

@Composable
fun MoreButton(
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    alignToEnd: Boolean = false,
) {
    val alignment = if (alignToEnd) Modifier.layout { measurable, constraints ->
        val button = measurable.measure(constraints)
        // The 24 dp vector draws its dots 2 dp on either side of the center.
        val visualEnd = (button.width / 2f + 2.dp.toPx()).roundToInt()
        layout(constraints.constrainWidth(visualEnd), button.height) {
            button.placeRelative(0, 0)
        }
    } else Modifier
    TransparentIconButton(
        onClick = onClick,
        modifier = modifier.then(alignment).height(44.dp).width(36.dp),
        contentColor = playerItemContentColor,
    ) {
        Icon(painterResource(Res.drawable.ic_more_vert), contentDescription = "More options")
    }
}

@Composable
fun LikeToggle(favourite: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val backgroundColor = playerItemBackgroundColor
    val dark = colorScheme.background.luminance() < 0.20f
    val favouriteAccent = LocalPlayerFavouriteAccent.current
    val [accent, onAccent] = remember(backgroundColor, dark, favouriteAccent) {
        backgroundColor.favouriteButtonPalette(
            dark = dark,
            artworkAccent = favouriteAccent,
        )
    }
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
    val totalSeconds = (ms / 1000f).toInt().coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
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
internal fun TimelineElapsedLabel(
    timeLabels: State<Pair<String, String>>,
    style: TextStyle,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Center,
) {
    Text(
        text = timeLabels.value.first,
        style = style,
        modifier = modifier,
        textAlign = textAlign,
    )
}

@Composable
internal fun TimelineEndLabel(
    timeLabels: State<Pair<String, String>>,
    style: TextStyle,
    showLiveIndicator: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    centerLabel: Boolean = false,
) {
    PlayerEndTimestamp(
        text = timeLabels.value.second,
        style = style,
        showLiveIndicator = showLiveIndicator,
        onClick = onClick,
        modifier = modifier,
        centerLabel = centerLabel,
    )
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
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        TimelineElapsedLabel(
            timeLabels = timeLabels,
            style = mergedStyle,
            modifier = Modifier.widthIn(min = 40.dp).padding(8.dp, 4.dp),
        )

        PlayerSlider(
            modifier = Modifier.weight(1f).height(32.dp),
            timelineState = timelineState,
            isPlaying = isPlaying,
            onSeekPreview = onSeekPreview,
            onSeekCommit = onSeekCommit,
            onSeekCancel = onSeekCancel,
        )

        TimelineEndLabel(
            timeLabels = timeLabels,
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
    val wavyTimeline = LocalAppSettings.current?.snapshot?.wavyTimelineEnabled ?: true
    val trackColor = playerItemContentColor
    LaunchedEffect(timelineState, isDragged) { if (!isDragged) currentOnSeekCancel() }
    DisposableEffect(timelineState) { onDispose { currentOnSeekCancel() } }

    SquigglySlider(
        enabled = timelineState.durationMs > 0f,
        valueRange = rangeMS,
        value = { timelineState.positionMs },
        bufferedValue = { timelineState.bufferedMs },
        onValueChange = onSeekPreview,
        onValueChangeFinished = onSeekCommit,
        modifier = modifier.pointerHoverIcon(PointerIcon.Hand),
        interactionSource = interactionSource,
        squiggleAmplitude = if (isPlaying && wavyTimeline) 0.66f else 0f,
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

internal const val VOLUME_SLIDER_STEP = 0.05f

// A 40 dB logarithmic taper, shifted so the left endpoint is exactly mute.
private val VolumeSliderLogSpan = 40f * ln(10f) / 20f
private val VolumeSliderGainSpan = expm1(VolumeSliderLogSpan)

internal fun volumeToSliderPosition(volume: Float): Float =
    if (volume > 1f) volume else ln1p(volume * VolumeSliderGainSpan) / VolumeSliderLogSpan

internal fun sliderPositionToVolume(position: Float): Float =
    if (position > 1f) position else expm1(position * VolumeSliderLogSpan) / VolumeSliderGainSpan

internal fun stepPlaybackVolume(currentVolume: Float, deltaSteps: Int): Float {
    val currentPos = volumeToSliderPosition(currentVolume.coerceAtLeast(0f))
    val upperLimit = if (currentPos > 1f) currentPos else 1f
    val snapped = ((currentPos + deltaSteps * VOLUME_SLIDER_STEP) / VOLUME_SLIDER_STEP)
        .roundToInt() * VOLUME_SLIDER_STEP
    val targetPos = snapped.coerceIn(0f, upperLimit)
    return sliderPositionToVolume(targetPos).coerceIn(0f, MAX_PLAYBACK_VOLUME)
}

internal fun toggledMuteVolume(currentVolume: Float, lastAudibleVolume: Float): Float =
    if (currentVolume > 0f) 0f
    else lastAudibleVolume.takeIf { it > 0f } ?: 0.01f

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
    val volumeRange = 0f..MAX_PLAYBACK_VOLUME
    val sliderSteps = (MAX_PLAYBACK_VOLUME / VOLUME_SLIDER_STEP).roundToInt() - 1
    val boosted = position.floatValue > 1f

    fun toggleMute() =
        onVolumeChange(toggledMuteVolume(position.floatValue, lastAudiblePosition.floatValue))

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
                .volumeWheelInput(
                    volumeRange = volumeRange,
                    sliderSteps = sliderSteps,
                    currentVolume = { currentVolume.floatValue },
                    onVolumeChange = { currentOnVolumeChange(it) },
                )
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
                value = { volumeToSliderPosition(position.floatValue) },
                modifier = sliderModifier
                    .semantics {
                        contentDescription = "Volume"
                        stateDescription = "${(volumeToSliderPosition(position.floatValue) * 100f).roundToInt()}%"
                    }
                    .pointerHoverIcon(PointerIcon.Hand),
                interactionSource = sliderInteraction,
                onValueChange = { onVolumeChange(sliderPositionToVolume(it)) },
                valueRange = volumeRange,
                steps = sliderSteps,
                wrapAt = 1f,
                wrapDragThreshold = 12.dp,
                wrappedTrackColor = colorScheme.primary,
                squiggleAmplitude = 0f,
                trackStrokeWidth = 4.dp,
                draggedTrackStrokeWidth = 8.dp,
                thumbSize = DpSize(4.dp, 20.dp),
                activeColor = if (boosted) colorScheme.error else colorScheme.primary,
                inactiveColor = if (boosted) Color.Transparent else colorScheme.primary.copy(0.25f),
                stopIndicatorColor = colorScheme.primary,
            )
        }
        if (!sliderAfterIcon) volumeButton()
    }
}

private fun Modifier.volumeWheelInput(
    volumeRange: ClosedFloatingPointRange<Float>,
    sliderSteps: Int,
    currentVolume: () -> Float,
    onVolumeChange: (Float) -> Unit,
): Modifier = pointerInput(volumeRange, sliderSteps) {
    // Compose Desktop reports one wheel notch as 40 dp of scroll.
    val wheelNotchPx = 40.dp.toPx()
    var wheelPosition = 0f
    var lastWheelVolume: Float? = null
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            if (event.type != PointerEventType.Scroll || event.changes.any { it.isConsumed }) continue
            var delta = 0f
            event.changes.forEach { delta += it.scrollDelta.y }
            if (delta == 0f) continue
            // Own the gesture even when volume is already at its limit.
            event.changes.forEach { it.consume() }
            val volume = currentVolume()
            val sliderPosition = volumeToSliderPosition(volume)
            // Keep fractional wheel input until it reaches the next step.
            if (volume != lastWheelVolume) wheelPosition = sliderPosition
            wheelPosition =
                (wheelPosition - delta / wheelNotchPx * VOLUME_SLIDER_STEP).coerceIn(volumeRange)
            var targetPosition = snapSliderValue(wheelPosition, volumeRange, sliderSteps)
            if (sliderPosition < 1f && targetPosition >= 1f) {
                // Reaching the end of the normal track uses up this scroll.
                wheelPosition = 1f
                targetPosition = 1f
            }
            val targetVolume = sliderPositionToVolume(targetPosition)
            lastWheelVolume = targetVolume
            if (targetVolume != volume) onVolumeChange(targetVolume)
        }
    }
}

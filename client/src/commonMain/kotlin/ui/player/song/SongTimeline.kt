package dev.brahmkshatriya.echo.app.ui.player.song

import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.playback.MediaQuality
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.ui.Media
import dev.brahmkshatriya.echo.app.ui.components.FadedMarqueeBox
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSkipNavigator
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerVisualsActive
import dev.brahmkshatriya.echo.app.ui.player.PlayerTrackMoreButton
import dev.brahmkshatriya.echo.app.ui.player.artwork.PlayerArtwork
import dev.brahmkshatriya.echo.app.ui.player.components.Controller
import dev.brahmkshatriya.echo.app.ui.player.components.EndTimestampHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.player.components.LikeToggle
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseButton
import dev.brahmkshatriya.echo.app.ui.player.components.NextButton
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerAudioSettings
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerAudioSettingsButtonHeight
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerSlider
import dev.brahmkshatriya.echo.app.ui.player.components.PreviousButton
import dev.brahmkshatriya.echo.app.ui.player.components.TimelineElapsedLabel
import dev.brahmkshatriya.echo.app.ui.player.components.TimelineEndLabel
import dev.brahmkshatriya.echo.app.ui.player.components.timelineTimestampMinWidth
import dev.brahmkshatriya.echo.app.ui.player.components.VolumeAdjuster
import dev.brahmkshatriya.echo.app.ui.player.components.rememberTimelineLabels
import dev.brahmkshatriya.echo.models.Artist
import kotlin.math.roundToInt

private val PlayerEdgeButtonPadding = 8.dp
private val DesktopUtilityButtonSize = 44.dp

@Composable
fun ExpandedTimeline(
    session: PlayerSession,
    i: Int,
    compactControls: Boolean,
    geometry: ExpandedTimelineGeometry,
    rowsCollapsed: Boolean,
    compactVerticalSpacing: Boolean = false,
    lyricsVisible: Boolean = false,
    showCompactArtwork: Boolean = false,
    rowsCollapseProgress: () -> Float = { 0f },
    desktop: Boolean = false,
    desktopChromeVisible: Boolean = true,
    desktopChromeProgress: State<Float>? = null,
    onAudioSettingsVisibilityChanged: (Boolean) -> Unit = {},
    chaptersState: TrackChaptersState? = null,
    subtitlesState: TrackSubtitlesState? = null,
) {
    val navigator = LocalPlayerSkipNavigator.current
    val song = session.mediaFor(i) ?: return
    val quality = session.qualityFor(i) ?: return
    val timelineState = session.timelineForOrNull(i) ?: return
    var showRemainingTime by remember { mutableStateOf(false) }
    val timeLabels = rememberTimelineLabels(timelineState, showRemainingTime)
    val mergedStyle = LocalTextStyle.current.merge(typography.labelLarge)
    val coverWidthSpec = motionScheme.defaultSpatialSpec<IntSize>()
    val metadataArtworkVisible = lyricsVisible || showCompactArtwork
    val artworkSize = 48.dp
    val sideGutter = if (desktop) DesktopChromeGutter else 0.dp
    val artworkStartPadding = 16.dp
    val artworkEndPadding = 8.dp
    val fullArtworkSlotWidth = artworkStartPadding + artworkSize + artworkEndPadding
    val artworkSlotWidth by animateDpAsState(
        if (metadataArtworkVisible) fullArtworkSlotWidth else 0.dp,
        motionScheme.defaultSpatialSpec(),
        label = "Metadata artwork slot",
    )

    val nextEnabled = navigator?.canGoNext ?: (session.nextEntryId(i) != null)
    val onPrevious: () -> Unit = {
        navigator?.previous() ?: session.previous()
    }
    val onNext: () -> Unit = {
        navigator?.next() ?: session.next()
    }

    Box(Modifier.fillMaxWidth()) {
        val timelineCollapsed = lyricsVisible && rowsCollapsed
        val timelineVisible = !timelineCollapsed && desktopChromeVisible
        val compactPlayPauseVisible = compactControls || !timelineVisible
        val sidePadding = if (compactControls) 12.dp else 0.dp
        val sideWidth = if (compactControls) 44.dp else 0.dp
        val centerInset = sidePadding + sideWidth
        Layout(
            modifier = Modifier.fillMaxWidth().graphicsLayer {
                clip = true
                shape = PlayerViewportShape(geometry.visibleHeightPx(rowsCollapseProgress()))
            },
            content = {
                SongMetadataRow(
                    session = session,
                    entryId = i,
                    showPlayPause = compactPlayPauseVisible,
                    timelineVisible = timelineVisible,
                    modifier = Modifier.padding(start = sideGutter),
                    overflowEndPadding = PlayerEdgeButtonPadding,
                ) {
                    MetadataArtworkSlot(
                        albumName = song.album,
                        artworkSize = artworkSize,
                        startPadding = artworkStartPadding,
                        endPadding = artworkEndPadding,
                        fullSlotWidth = fullArtworkSlotWidth,
                        animatedSlotWidth = artworkSlotWidth,
                        showLocalArtwork = showCompactArtwork && !lyricsVisible,
                        showLeadingSpacer = !desktop && !metadataArtworkVisible,
                        spacerSpec = coverWidthSpec,
                    )
                }
                TimelineChromeLayout(
                    compactControls = compactControls,
                    sidePadding = sidePadding,
                    sideWidth = sideWidth,
                    centerInset = centerInset,
                    nextEnabled = nextEnabled,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    modifier = Modifier.fillMaxWidth()
                        .then(if (timelineCollapsed) Modifier.clearAndSetSemantics {} else Modifier),
                ) {
                    TimelineChromeContent(
                        session = session,
                        entryId = i,
                        song = song,
                        quality = quality,
                        timelineState = timelineState,
                        desktop = desktop,
                        compactControls = compactControls,
                        compactVerticalSpacing = compactVerticalSpacing,
                        sideGutter = sideGutter,
                        timeLabels = timeLabels,
                        timeStyle = mergedStyle,
                        nextEnabled = nextEnabled,
                        onPrevious = onPrevious,
                        onNext = onNext,
                        onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                        onAudioSettingsVisibilityChanged = onAudioSettingsVisibilityChanged,
                        chaptersState = chaptersState,
                        subtitlesState = subtitlesState,
                    )
                }
            },
        ) { measurables, constraints ->
            val looseConstraints = constraints.copy(minHeight = 0)
            val metadata = measurables[0].measure(looseConstraints)
            val chrome = measurables[1].measure(looseConstraints)
            val metadataOverlap = when {
                desktop -> 4.dp
                compactVerticalSpacing && !compactControls -> 8.dp
                else -> 12.dp
            }
            val chromeTop = (metadata.height - metadataOverlap.roundToPx()).coerceAtLeast(0)
            val expandedContentHeight = chromeTop + chrome.height
            val artworkSizePx = artworkSize.roundToPx().toFloat()
            val artworkInset = artworkStartPadding.roundToPx() + sideGutter.roundToPx()
            val artworkLeft = if (layoutDirection == LayoutDirection.Ltr) artworkInset.toFloat()
                else metadata.width - artworkInset - artworkSizePx
            val nextArtworkBounds = Rect(
                Offset(
                    artworkLeft,
                    ((metadata.height - artworkSizePx) / 2f).roundToInt().toFloat(),
                ),
                Size(artworkSizePx, artworkSizePx),
            )
            if (geometry.artworkBounds != nextArtworkBounds) {
                geometry.artworkBounds = nextArtworkBounds
            }
            if (geometry.metadataHeightPx != metadata.height) {
                geometry.metadataHeightPx = metadata.height
            }
            if (geometry.expandedHeightPx != expandedContentHeight) {
                geometry.expandedHeightPx = expandedContentHeight
            }

            // The parent moves the measured timeline. Only layer properties read
            // animation progress, so the controls and lyric viewport keep their size.
            layout(
                constraints.maxWidth,
                expandedContentHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
            ) {
                val desktopProgress = (desktopChromeProgress?.value ?: 0f).coerceIn(0f, 1f)
                if (desktopProgress < 1f) {
                    chrome.placeRelativeWithLayer(0, chromeTop) {
                        val collapseProgress = if (desktop) desktopProgress
                        else rowsCollapseProgress().coerceIn(0f, 1f)
                        alpha = 1f - collapseProgress
                        val slideDistance = if (desktop) 24.dp.toPx()
                        else geometry.secondaryHeightPx.toFloat()
                        translationY = slideDistance * collapseProgress
                    }
                }
                metadata.placeRelative(0, 0)
            }
        }
    }
}

@Composable
private fun TimelineChromeLayout(
    compactControls: Boolean,
    sidePadding: Dp,
    sideWidth: Dp,
    centerInset: Dp,
    nextEnabled: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier,
        content = {
            content()
            if (compactControls) {
                PreviousButton(
                    enabled = true,
                    onClick = onPrevious,
                    modifier = Modifier.width(sideWidth).fillMaxHeight().padding(top = 4.dp),
                )
                NextButton(
                    enabled = nextEnabled,
                    onClick = onNext,
                    modifier = Modifier.width(sideWidth).fillMaxHeight().padding(top = 4.dp),
                )
            }
        },
    ) { measurables, constraints ->
        val inset = centerInset.roundToPx()
        val centerWidth = (constraints.maxWidth - inset * 2).coerceAtLeast(0)
        val center = measurables[0].measure(
            constraints.copy(
                minWidth = centerWidth,
                maxWidth = centerWidth,
                minHeight = 0,
            ),
        )
        val buttonsTop = if (compactControls) 12.dp.roundToPx() else 0
        val buttonConstraints = Constraints.fixed(
            sideWidth.roundToPx(),
            (center.height - buttonsTop).coerceAtLeast(0),
        )
        val previous = if (compactControls) measurables[1].measure(buttonConstraints) else null
        val next = if (compactControls) measurables[2].measure(buttonConstraints) else null
        layout(constraints.maxWidth, center.height) {
            center.placeRelative(inset, 0)
            previous?.placeRelative(sidePadding.roundToPx(), buttonsTop)
            next?.placeRelative(
                constraints.maxWidth - sidePadding.roundToPx() - next.width,
                buttonsTop,
            )
        }
    }
}

@Composable
private fun MetadataArtworkSlot(
    albumName: String?,
    artworkSize: Dp,
    startPadding: Dp,
    endPadding: Dp,
    fullSlotWidth: Dp,
    animatedSlotWidth: Dp,
    showLocalArtwork: Boolean,
    showLeadingSpacer: Boolean,
    spacerSpec: FiniteAnimationSpec<IntSize>,
) {
    // Keep the geometry available for Nav3 before the image starts moving.
    Box(Modifier.layout { measurable, constraints ->
        val width = fullSlotWidth.roundToPx()
        val slot = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(animatedSlotWidth.roundToPx().coerceAtLeast(0), slot.height) {
            slot.placeRelative(0, 0)
        }
    }) {
        // Compact window layouts use a local image, never a shared-artwork route.
        if (showLocalArtwork) {
            PlayerArtwork(
                contentDescription = "$albumName artwork",
                modifier = Modifier
                    .padding(start = startPadding, end = endPadding)
                    .size(artworkSize)
                    .clip(RoundedCornerShape(4.dp)),
            )
        }
        Box(
            Modifier.padding(start = startPadding, end = endPadding).size(artworkSize),
        )
    }
    AnimatedVisibility(
        visible = showLeadingSpacer,
        enter = expandHorizontally(spacerSpec),
        exit = shrinkHorizontally(spacerSpec),
    ) {
        Spacer(Modifier.width(16.dp))
    }
}

@Composable
private fun TimelineChromeContent(
    session: PlayerSession,
    entryId: Int,
    song: PlayableMedia,
    quality: MediaQuality,
    timelineState: PlayerTimelineState,
    desktop: Boolean,
    compactControls: Boolean,
    compactVerticalSpacing: Boolean,
    sideGutter: Dp,
    timeLabels: State<Pair<String, String>>,
    timeStyle: TextStyle,
    nextEnabled: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleRemainingTime: () -> Unit,
    onAudioSettingsVisibilityChanged: (Boolean) -> Unit,
    chaptersState: TrackChaptersState?,
    subtitlesState: TrackSubtitlesState?,
) {
    val sheet = LocalPlayerSheet.current
    val visualsActive = LocalPlayerVisualsActive.current
    val expandedSliderVisible by remember(sheet) {
        derivedStateOf { (sheet?.progressState?.value ?: 1f) > 0.01f }
    }
    val segmentGaps = remember(chaptersState?.chapters, timelineState.durationMs) {
        chaptersState?.segmentGaps(timelineState.durationMs).orEmpty()
    }
    val slider: @Composable (Modifier) -> Unit = { modifier ->
        PlayerSlider(
            modifier = modifier,
            timelineState = timelineState,
            isPlaying = session.isPlaying && expandedSliderVisible && visualsActive,
            onSeekPreview = { session.previewSeek(entryId, it) },
            onSeekCommit = { session.commitSeek(entryId) },
            onSeekCancel = { session.cancelScrub(entryId) },
            segmentGaps = segmentGaps,
        )
    }
    val timestampMinWidth = timelineTimestampMinWidth(timelineState.durationMs)
    val endTimestamp: @Composable (Modifier) -> Unit = { modifier ->
        TimelineEndLabel(
            timeLabels = timeLabels,
            style = timeStyle,
            showLiveIndicator = timelineState.showLiveIndicator,
            onClick = onToggleRemainingTime,
            modifier = modifier,
            centerLabel = desktop,
        )
    }
    val audioSettings: @Composable (Modifier) -> Unit = { modifier ->
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerAudioSettings(
                entryId = entryId,
                media = song,
                quality = quality,
                liveAudioInfo = session.audioInfoFor(entryId),
                isAutoQualityActive = session.isAutoQualityActiveFor(entryId),
                autoQualityStatus = session.autoQualityStatusLabel,
                outputs = session.audioOutputs,
                onQualitySelected = { session.selectQuality(entryId, it) },
                onAutoQualitySelected = { session.selectAutoQuality(entryId) },
                onOutputSelected = session::selectAudioOutput,
                onSheetVisibilityChanged = onAudioSettingsVisibilityChanged,
            )
            TrackExtrasPillButtons(
                chaptersState = chaptersState,
                subtitlesState = subtitlesState,
                timelineState = timelineState,
                onSeek = { session.seekTo(it, entryId) },
                onSheetVisibilityChanged = onAudioSettingsVisibilityChanged,
            )
        }
    }
    val controller: @Composable () -> Unit = {
        Controller(
            isPlaying = session.isPlaying,
            isLoading = session.isLoading,
            nextEnabled = nextEnabled,
            shuffleEnabled = session.shuffleEnabled,
            repeatMode = session.repeatMode,
            onShuffle = { session.setShuffle(!session.shuffleEnabled) },
            onPrevious = onPrevious,
            onPlayPause = session::togglePlayPause,
            onNext = onNext,
            onRepeat = { session.repeatMode = session.repeatMode.next() },
            topPadding = when {
                desktop -> 8.dp
                compactVerticalSpacing -> 12.dp
                else -> 22.dp
            },
            bottomPadding = when {
                desktop -> 12.dp
                compactVerticalSpacing -> 8.dp
                else -> 20.dp
            },
            horizontalPadding = PlayerEdgeButtonPadding,
        )
    }
    if (desktop) {
        DesktopTimelineControls(
            session = session,
            extensionId = song.extensionId,
            sideGutter = sideGutter,
            timestampMinWidth = timestampMinWidth,
            timeLabels = timeLabels,
            timeStyle = timeStyle,
            slider = slider,
            endTimestamp = endTimestamp,
            controller = controller,
            audioSettings = audioSettings,
        )
    } else {
        MobileTimelineControls(
            compactControls = compactControls,
            compactVerticalSpacing = compactVerticalSpacing,
            timeLabels = timeLabels,
            timeStyle = timeStyle,
            slider = slider,
            endTimestamp = endTimestamp,
            controller = controller,
            audioSettings = audioSettings,
        )
    }
}

@Composable
private fun MobileTimelineControls(
    compactControls: Boolean,
    compactVerticalSpacing: Boolean,
    timeLabels: State<Pair<String, String>>,
    timeStyle: TextStyle,
    slider: @Composable (Modifier) -> Unit,
    endTimestamp: @Composable (Modifier) -> Unit,
    controller: @Composable () -> Unit,
    audioSettings: @Composable (Modifier) -> Unit,
) {
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            val sideInset = if (compactControls) 4.dp else 12.dp
            Box(Modifier.padding(horizontal = sideInset)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TimelineElapsedLabel(
                        timeLabels = timeLabels,
                        style = timeStyle,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    endTimestamp(Modifier)
                }
                audioSettings(
                    Modifier
                        .align(Alignment.Center)
                        .padding(
                            top = if (compactControls || compactVerticalSpacing) 4.dp else 10.dp,
                        ),
                )
            }
            slider(
                Modifier.height(if (compactVerticalSpacing && !compactControls) 56.dp else 72.dp)
                    .padding(horizontal = if (compactControls) 12.dp else 16.dp),
            )
            Box(Modifier.fillMaxWidth()) {
                AnimatedVisibility(
                    visible = !compactControls,
                    enter = expandVertically(motionScheme.defaultSpatialSpec()) +
                            fadeIn(motionScheme.defaultEffectsSpec()),
                    exit = shrinkVertically(motionScheme.defaultSpatialSpec()) +
                            fadeOut(motionScheme.defaultEffectsSpec()),
                ) {
                    controller()
                }
            }
        },
    ) { measurables, chromeConstraints ->
        val chromeLoose = chromeConstraints.copy(minHeight = 0)
        val times = measurables[0].measure(chromeLoose)
        val sliderPlaceable = measurables[1].measure(chromeLoose)
        val controls = measurables[2].measure(chromeLoose)
        // Metadata is at least 48.dp high. Its height cancels out
        // against the chrome's 12.dp overlap, so composition does not
        // need to run from the parent's measurement pass.
        val timesTop = (if (compactVerticalSpacing && !compactControls) 40.dp else 52.dp)
            .roundToPx()
        val chromeContentHeight = maxOf(
            timesTop + times.height,
            sliderPlaceable.height,
        )

        layout(chromeConstraints.maxWidth, chromeContentHeight + controls.height) {
            sliderPlaceable.placeRelative(0, 0)
            times.placeRelative(0, timesTop)
            controls.placeRelative(0, chromeContentHeight)
        }
    }
}

@Composable
private fun DesktopTimelineControls(
    session: PlayerSession,
    extensionId: String?,
    sideGutter: Dp,
    timestampMinWidth: Dp,
    timeLabels: State<Pair<String, String>>,
    timeStyle: TextStyle,
    slider: @Composable (Modifier) -> Unit,
    endTimestamp: @Composable (Modifier) -> Unit,
    controller: @Composable () -> Unit,
    audioSettings: @Composable (Modifier) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        val timestampRowPadding = (sideGutter - EndTimestampHorizontalPadding).coerceAtLeast(0.dp)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = timestampRowPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimelineElapsedLabel(
                timeLabels = timeLabels,
                style = timeStyle,
                modifier = Modifier
                    .widthIn(min = timestampMinWidth)
                    .padding(horizontal = EndTimestampHorizontalPadding, vertical = 4.dp),
            )
            slider(Modifier.weight(1f).height(48.dp))
            endTimestamp(Modifier.widthIn(min = timestampMinWidth))
        }
        controller()
        DesktopUtilityRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PlayerEdgeButtonPadding)
                .padding(bottom = 12.dp)
                .height(DesktopUtilityButtonSize),
            volume = {
                VolumeAdjuster(
                    position = session.volume,
                    lastAudiblePosition = session.lastAudibleVolume,
                    onVolumeChange = session::setVolume,
                    buttonSize = DesktopUtilityButtonSize,
                    sliderAfterIcon = true,
                )
            },
            audioSettings = {
                audioSettings(Modifier.height(PlayerAudioSettingsButtonHeight))
            },
            extensionBadge = {
                ExtensionBadgeButton(
                    extensionId = extensionId,
                    modifier = Modifier.size(DesktopUtilityButtonSize),
                )
            },
        )
    }
}

@Composable
private fun DesktopUtilityRow(
    volume: @Composable () -> Unit,
    audioSettings: @Composable () -> Unit,
    extensionBadge: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier,
        content = {
            volume()
            audioSettings()
            extensionBadge()
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val volumePlaceable = measurables[0].measure(loose)
        val extensionPlaceable = measurables[2].measure(loose)
        val gap = 8.dp.roundToPx()
        val availableCenterWidth = (
            constraints.maxWidth - volumePlaceable.width - extensionPlaceable.width - gap * 2
        ).coerceAtLeast(0)
        val audioPlaceable = measurables[1].measure(
            loose.copy(maxWidth = availableCenterWidth),
        )
        val rowHeight = maxOf(
            constraints.minHeight,
            volumePlaceable.height,
            audioPlaceable.height,
            extensionPlaceable.height,
        )
        val width = constraints.maxWidth
        val minAudioX = volumePlaceable.width + gap
        val maxAudioX = (width - extensionPlaceable.width - gap - audioPlaceable.width)
            .coerceAtLeast(minAudioX)
        val audioX = ((width - audioPlaceable.width) / 2).coerceIn(minAudioX, maxAudioX)
        layout(width, rowHeight) {
            volumePlaceable.placeRelative(0, (rowHeight - volumePlaceable.height) / 2)
            audioPlaceable.placeRelative(audioX, (rowHeight - audioPlaceable.height) / 2)
            extensionPlaceable.placeRelative(
                width - extensionPlaceable.width,
                (rowHeight - extensionPlaceable.height) / 2,
            )
        }
    }
}

@Composable
internal fun SongMetadataRow(
    session: PlayerSession,
    entryId: Int,
    showPlayPause: Boolean,
    timelineVisible: Boolean,
    modifier: Modifier = Modifier,
    alignOverflowToEnd: Boolean = false,
    overflowEndPadding: Dp = 8.dp,
    content: @Composable () -> Unit = { Spacer(Modifier.width(16.dp)) },
) {
    val song = session.mediaFor(entryId) ?: return
    val sheet = LocalPlayerSheet.current
    val visualsActive = LocalPlayerVisualsActive.current
    val marqueeActive by remember(sheet, visualsActive) {
        derivedStateOf { visualsActive && (sheet?.progressState?.value ?: 1f) > 0.01f }
    }
    Row(
        modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            FadedMarqueeBox(active = marqueeActive, resetKey = song.title) {
                Text(
                    text = song.title,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            SongMetadataArtistText(
                artistLabel = song.artist,
                artists = song.sourceTrack?.artists.orEmpty(),
                extensionId = song.extensionId,
                marqueeActive = marqueeActive,
            )
        }
        if (session.canFavourite(entryId)) {
            Spacer(Modifier.width(4.dp))
            LikeToggle(session.isFavourite(entryId)) { session.setFavourite(entryId, it) }
        }
        AnimatedVisibility(showPlayPause) {
            session.timelineForOrNull(entryId)?.let { timelineState ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(4.dp))
                    PlayPauseButton(
                        timelineVisible = timelineVisible,
                        isPlaying = session.isPlaying,
                        isLoading = session.isLoading,
                        timelineState = timelineState,
                        onClick = session::togglePlayPause,
                    )
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        PlayerTrackMoreButton(
            session = session,
            entryId = entryId,
            media = song,
            alignToEnd = alignOverflowToEnd,
        )
        if (!alignOverflowToEnd) Spacer(Modifier.width(overflowEndPadding))
    }
}

@Composable
private fun SongMetadataArtistText(
    artistLabel: String,
    artists: List<Artist>,
    extensionId: String?,
    marqueeActive: Boolean,
) {
    val displayArtists = remember(artists) { artists.filter { it.name.isNotBlank() } }
    val fallbackLabel = artistLabel.trim()
    if (fallbackLabel.isEmpty() && (extensionId == null || displayArtists.isEmpty())) return
    val backStack = LocalMainBackStack.current
    val playerSheet = LocalPlayerSheet.current
    val artistColor = playerItemContentColor.copy(0.66f)
    val openArtist: (Artist) -> Unit = { artist ->
        if (extensionId != null && backStack != null) {
            playerSheet?.collapse()
            backStack.navigateFrom(
                sourceKey = backStack.lastOrNull(),
                target = Media(extensionId = extensionId, item = artist, loaded = false),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }
    if (extensionId == null || displayArtists.isEmpty()) {
        FadedMarqueeBox(active = marqueeActive, resetKey = fallbackLabel) {
            Text(
                text = fallbackLabel,
                color = artistColor,
                maxLines = 1,
                softWrap = false,
            )
        }
        return
    }
    if (displayArtists.size == 1) {
        val singleArtist = displayArtists.first()
        val label = fallbackLabel.ifEmpty { singleArtist.name.trim() }
        FadedMarqueeBox(
            active = marqueeActive,
            resetKey = label,
            modifier = Modifier.clickable { openArtist(singleArtist) },
        ) {
            Text(
                text = label,
                color = artistColor,
                maxLines = 1,
                softWrap = false,
            )
        }
        return
    }
    val annotated = remember(displayArtists, artistColor, extensionId) {
        buildAnnotatedString {
            displayArtists.forEachIndexed { idx, artist ->
                if (idx > 0) append(", ")
                val link = LinkAnnotation.Clickable(
                    tag = "player-artist:${artist.id}:$idx",
                    styles = TextLinkStyles(style = SpanStyle(color = artistColor)),
                    linkInteractionListener = { openArtist(artist) },
                )
                withLink(link) { append(artist.name.trim()) }
            }
        }
    }
    FadedMarqueeBox(active = marqueeActive, resetKey = fallbackLabel.ifEmpty { annotated.text }) {
        Text(
            text = annotated,
            color = artistColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

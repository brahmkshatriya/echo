package dev.brahmkshatriya.echo.app.ui.player.song

import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.player.artwork.PlayerArtwork
import dev.brahmkshatriya.echo.app.ui.player.components.Controller
import dev.brahmkshatriya.echo.app.ui.player.components.EndTimestampHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.player.components.LikeToggle
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseButton
import dev.brahmkshatriya.echo.app.ui.player.components.MoreButton
import dev.brahmkshatriya.echo.app.ui.player.components.NextButton
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerAudioSettings
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerAudioSettingsButtonHeight
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerEndTimestamp
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerSlider
import dev.brahmkshatriya.echo.app.ui.player.components.PreviousButton
import dev.brahmkshatriya.echo.app.ui.player.components.VolumeAdjuster
import dev.brahmkshatriya.echo.app.ui.player.components.rememberTimelineLabels
import kotlin.math.roundToInt

private val DesktopControlInset = 4.dp

@Composable
fun ExpandedTimeline(
    session: PlayerSession,
    i: Int,
    compactControls: Boolean,
    geometry: ExpandedTimelineGeometry,
    rowsCollapsed: Boolean,
    lyricsVisible: Boolean = false,
    showCompactArtwork: Boolean = false,
    rowsCollapseProgress: () -> Float = { 0f },
    desktop: Boolean = false,
    desktopChromeVisible: Boolean = true,
    desktopChromeProgress: State<Float>? = null,
    onAudioSettingsVisibilityChanged: (Boolean) -> Unit = {},
) {
    val navigator = dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSkipNavigator.current
    val timelineState = session.timelineFor(i)
    val song = session.mediaFor(i) ?: return
    val quality = session.qualityFor(i) ?: return
    var showRemainingTime by remember { mutableStateOf(false) }
    val timeLabels by rememberTimelineLabels(timelineState, showRemainingTime)
    val (currentTimeLabel, endLabel) = timeLabels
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

    val onPrevious: () -> Unit = {
        if (navigator != null) navigator.previous() else session.previous()
    }
    val onNext: () -> Unit = { navigator?.next() }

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
                    overflowEndPadding = if (desktop) 0.dp else 8.dp,
                    overflowInset = if (desktop) DesktopControlInset else 0.dp,
                ) {
                    // Keep the geometry available for Nav3 before the image starts moving.
                    Box(Modifier.layout { measurable, constraints ->
                        val width = fullArtworkSlotWidth.roundToPx()
                        val slot =
                            measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                        layout(artworkSlotWidth.roundToPx().coerceAtLeast(0), slot.height) {
                            slot.placeRelative(0, 0)
                        }
                    }) {
                        // Compact window layouts use a local image, never a shared-artwork route.
                        if (showCompactArtwork && !lyricsVisible)
                            PlayerArtwork(
                                contentDescription = "${song.album} artwork",
                                modifier = Modifier.padding(
                                    start = artworkStartPadding,
                                    end = artworkEndPadding
                                )
                                    .size(artworkSize).clip(RoundedCornerShape(4.dp)),
                            )
                        Box(
                            Modifier.padding(start = artworkStartPadding, end = artworkEndPadding)
                                .size(artworkSize)
                        )
                    }
                    AnimatedVisibility(
                        visible = !desktop && !metadataArtworkVisible,
                        enter = expandHorizontally(coverWidthSpec),
                        exit = shrinkHorizontally(coverWidthSpec),
                    ) {
                        Spacer(Modifier.width(16.dp))
                    }
                }
                Layout(
                    modifier = Modifier.fillMaxWidth()
                        .then(if (timelineCollapsed) Modifier.clearAndSetSemantics {} else Modifier),
                    content = {
                        val slider: @Composable (Modifier) -> Unit = { modifier ->
                            PlayerSlider(
                                modifier = modifier,
                                timelineState = timelineState,
                                isPlaying = session.isPlaying,
                                onSeekPreview = { session.previewSeek(i, it) },
                                onSeekCommit = { session.commitSeek(i) },
                                onSeekCancel = { session.cancelScrub(i) },
                            )
                        }
                        val endTimestamp: @Composable () -> Unit = {
                            PlayerEndTimestamp(
                                text = endLabel,
                                style = mergedStyle,
                                showLiveIndicator = timelineState.showLiveIndicator,
                                onClick = { showRemainingTime = !showRemainingTime },
                                centerLabel = desktop,
                            )
                        }
                        val audioSettings: @Composable (Modifier) -> Unit = { modifier ->
                            PlayerAudioSettings(
                                entryId = i,
                                media = song,
                                quality = quality,
                                outputs = session.audioOutputs,
                                onQualitySelected = { session.selectQuality(i, it) },
                                onOutputSelected = session::selectAudioOutput,
                                modifier = modifier,
                                onSheetVisibilityChanged = onAudioSettingsVisibilityChanged,
                            )
                        }
                        val controller: @Composable () -> Unit = {
                            Controller(
                                isPlaying = session.isPlaying,
                                isLoading = session.isLoading,
                                nextEnabled = navigator?.canGoNext == true,
                                shuffleEnabled = session.shuffleEnabled,
                                repeatMode = session.repeatMode,
                                onShuffle = { session.setShuffle(!session.shuffleEnabled) },
                                onPrevious = onPrevious,
                                onPlayPause = session::togglePlayPause,
                                onNext = onNext,
                                onRepeat = { session.repeatMode = session.repeatMode.next() },
                                topPadding = if (desktop) 0.dp else 22.dp,
                                horizontalPadding = if (desktop) 0.dp else 12.dp,
                                coverEdgeInset = if (desktop) sideGutter + DesktopControlInset else null,
                            )
                        }
                        if (desktop) {
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    Modifier.fillMaxWidth().padding(
                                        start = sideGutter,
                                        end = sideGutter - EndTimestampHorizontalPadding,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(currentTimeLabel, style = mergedStyle)
                                    slider(Modifier.weight(1f).height(48.dp))
                                    endTimestamp()
                                }
                                controller()
                                val edgeButtonSize = 44.dp
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(start = sideGutter, end = sideGutter, bottom = 12.dp)
                                        .height(edgeButtonSize),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    VolumeAdjuster(
                                        position = session.volume,
                                        lastAudiblePosition = session.lastAudibleVolume,
                                        onVolumeChange = session::setVolume,
                                        modifier = Modifier.offset {
                                            // The mute slash extends beyond the usual speaker glyph.
                                            val iconHalfWidth = if (session.volume.floatValue == 0f) 10.dp else 9.dp
                                            val offset = DesktopControlInset + iconHalfWidth - edgeButtonSize / 2
                                            IntOffset(offset.roundToPx(), 0)
                                        },
                                        buttonSize = edgeButtonSize,
                                        sliderAfterIcon = true,
                                    )
                                    Spacer(Modifier.weight(1f))
                                    audioSettings(
                                        Modifier.padding(horizontal = 8.dp)
                                            .height(PlayerAudioSettingsButtonHeight),
                                    )
                                    Spacer(Modifier.weight(1f))
                                    // The badge already has 4 dp of padding inside the button.
                                    SpotifyButton(Modifier.size(edgeButtonSize))
                                }
                            }
                        } else Layout(
                            modifier = Modifier.fillMaxWidth(),
                            content = {
                                val sideInset = if (compactControls) 4.dp else 12.dp
                                Box(Modifier.padding(horizontal = sideInset)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = currentTimeLabel,
                                            style = mergedStyle,
                                            modifier =
                                                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                        endTimestamp()
                                    }
                                    audioSettings(
                                        Modifier
                                            .align(Alignment.Center)
                                            .padding(top = if (compactControls) 4.dp else 10.dp),
                                    )
                                }
                                slider(
                                    Modifier.height(72.dp)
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
                            val slider = measurables[1].measure(chromeLoose)
                            val controls = measurables[2].measure(chromeLoose)
                            // Metadata is at least 48.dp high. Its height cancels out
                            // against the chrome's 12.dp overlap, so composition does not
                            // need to run from the parent's measurement pass.
                            val timesTop = 52.dp.roundToPx()
                            val chromeContentHeight = maxOf(
                                timesTop + times.height,
                                slider.height,
                            )

                            layout(
                                chromeConstraints.maxWidth,
                                chromeContentHeight + controls.height
                            ) {
                                slider.placeRelative(0, 0)
                                times.placeRelative(0, timesTop)
                                controls.placeRelative(0, chromeContentHeight)
                            }
                        }
                        if (compactControls) {
                            PreviousButton(
                                enabled = true,
                                onClick = onPrevious,
                                modifier = Modifier.width(sideWidth).fillMaxHeight()
                                    .padding(top = 4.dp),
                            )
                            NextButton(
                                enabled = navigator?.canGoNext == true,
                                onClick = onNext,
                                modifier = Modifier.width(sideWidth).fillMaxHeight()
                                    .padding(top = 4.dp),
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
                            minHeight = 0
                        )
                    )
                    val buttonsTop = if (compactControls) 12.dp.roundToPx() else 0
                    val buttonConstraints = Constraints.fixed(
                        sideWidth.roundToPx(), (center.height - buttonsTop).coerceAtLeast(0)
                    )
                    val previous =
                        if (compactControls) measurables[1].measure(buttonConstraints) else null
                    val next =
                        if (compactControls) measurables[2].measure(buttonConstraints) else null
                    layout(constraints.maxWidth, center.height) {
                        center.placeRelative(inset, 0)
                        previous?.placeRelative(sidePadding.roundToPx(), buttonsTop)
                        next?.placeRelative(
                            constraints.maxWidth - sidePadding.roundToPx() - next.width,
                            buttonsTop
                        )
                    }
                }
            },
        ) { measurables, constraints ->
            val looseConstraints = constraints.copy(minHeight = 0)
            val metadata = measurables[0].measure(looseConstraints)
            val chrome = measurables[1].measure(looseConstraints)
            val metadataOverlap = if (desktop) 4.dp else 12.dp
            val chromeTop = (metadata.height - metadataOverlap.roundToPx()).coerceAtLeast(0)
            val expandedContentHeight = chromeTop + chrome.height
            val artworkSizePx = artworkSize.roundToPx().toFloat()
            val artworkInset = artworkStartPadding.roundToPx() + sideGutter.roundToPx()
            val artworkLeft = if (layoutDirection == LayoutDirection.Ltr) artworkInset.toFloat()
                else metadata.width - artworkInset - artworkSizePx
            geometry.artworkBounds = Rect(
                Offset(
                    artworkLeft,
                    ((metadata.height - artworkSizePx) / 2f).roundToInt().toFloat()
                ),
                Size(artworkSizePx, artworkSizePx),
            )
            geometry.metadataHeightPx = metadata.height
            geometry.expandedHeightPx = expandedContentHeight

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
internal fun SongMetadataRow(
    session: PlayerSession,
    entryId: Int,
    showPlayPause: Boolean,
    timelineVisible: Boolean,
    modifier: Modifier = Modifier,
    alignOverflowToEnd: Boolean = false,
    overflowEndPadding: Dp = 8.dp,
    overflowInset: Dp = 0.dp,
    leading: @Composable () -> Unit = { Spacer(Modifier.width(16.dp)) },
) {
    val song = session.mediaFor(entryId) ?: return
    Row(
        modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                song.artist,
                color = playerItemContentColor.copy(0.66f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        LikeToggle(session.isFavourite(entryId)) { session.setFavourite(entryId, it) }
        AnimatedVisibility(showPlayPause) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(4.dp))
                PlayPauseButton(
                    timelineVisible = timelineVisible,
                    isPlaying = session.isPlaying,
                    isLoading = session.isLoading,
                    timelineState = session.timelineFor(entryId),
                    onClick = session::togglePlayPause,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        MoreButton(
            alignToEnd = alignOverflowToEnd,
            modifier = if (overflowInset > 0.dp) Modifier.offset(x = -overflowInset) else Modifier,
        )
        if (!alignOverflowToEnd) Spacer(Modifier.width(overflowEndPadding))
    }
}

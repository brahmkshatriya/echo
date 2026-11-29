package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.derivedStateOf
import dev.brahmkshatriya.echo.app.platform.hasTouchInput
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.components.ResponsiveRow
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerPadding
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.app.ui.player.artwork.PlayerArtwork
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.player.song.LocalSongPlayerArtwork
import dev.brahmkshatriya.echo.app.ui.player.collapsedHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_keyboard_arrow_down
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

@Composable
internal fun PlayerBarPlaybackContent(
    session: PlayerSession,
    index: Int,
) {
    val playerSheet = LocalPlayerSheet.current
    val showTrailingContent = !hasTouchInput.value

    CollapsedPlayerContent(
        session,
        index,
        trailingWidth = if (showTrailingContent) 44.dp else 0.dp,
        artworkWidth = 52.dp,
        modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
        leadingContent = {
            val modifier = Modifier.padding(start = 4.dp).size(48.dp)
            PlayerArtwork(
                contentDescription = "${session.mediaFor(index)?.album ?: "Album"} cover art",
                modifier = modifier.clip(RoundedCornerShape(4.dp)),
            )
        },
        trailingContent = {
            if (showTrailingContent) {
                TransparentIconButton(
                    onClick = { playerSheet?.collapse() },
                    modifier = Modifier.size(44.dp),
                    contentColor = playerItemContentColor,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_keyboard_arrow_down),
                        contentDescription = "Collapse Player"
                    )
                }
            }
        },
    )
}

@Composable
fun CollapsedPlayer(
    session: PlayerSession,
    i: Int,
    showCover: Boolean = false,
) {
    val playerSheet = LocalPlayerSheet.current
    val visible by remember(playerSheet) {
        derivedStateOf {
            (playerSheet?.progressState?.value ?: 0f) < 1f
        }
    }
    val playerPadding = LocalPlayerPadding.current
    val artwork = LocalSongPlayerArtwork.current
    val imageSize = 48.dp
    val contentPadding = 8.dp
    val endInset = 2.dp
    CollapsedPlayerContent(
        session,
        i,
        trailingWidth = if (hasTouchInput.value) 0.dp else 44.dp,
        modifier = Modifier.layout { measurable, constraints ->
            val content = measurable.measure(constraints)
            if (artwork != null) {
                val imageSizePx = imageSize.roundToPx().toFloat()
                val leading = playerPadding.calculateStartPadding(layoutDirection).roundToPx() +
                        collapsedHorizontalPadding.dp.roundToPx() + contentPadding.roundToPx()
                val rowHeight = content.height - playerPadding.calculateTopPadding().roundToPx() -
                        playerPadding.calculateBottomPadding().roundToPx() -
                        2 * contentPadding.roundToPx()
                val left = if (layoutDirection == LayoutDirection.Ltr) leading.toFloat()
                else content.width - leading - imageSizePx
                val top = playerPadding.calculateTopPadding().roundToPx() +
                        contentPadding.roundToPx() + ((rowHeight - imageSizePx) / 2f).roundToInt()
                artwork.miniPlayer =
                    Rect(Offset(left, top.toFloat()), Size(imageSizePx, imageSizePx))
            }
            layout(content.width, content.height) { content.placeRelative(0, 0) }
        }
            .then(if (visible) Modifier else Modifier.clearAndSetSemantics {})
            .fillMaxWidth()
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                val positiveProgress = playerSheet?.expansionProgress?.value ?: 0f
                alpha = 1 - positiveProgress
                translationY = -positiveProgress * size.height
            }
            .padding(playerPadding)
            .padding(end = endInset)
            .padding(horizontal = collapsedHorizontalPadding.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable { playerSheet?.expand() }
            .padding(contentPadding),
        leadingContent = {
            Box(Modifier.size(imageSize)) {
                if (showCover) {
                    PlayerArtwork(
                        contentDescription = "${session.mediaFor(i)?.album ?: "Album"} artwork",
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(4.dp)),
                    )
                }
            }
        },
        trailingContent = {
            if (!hasTouchInput.value) {
                TransparentIconButton(
                    onClick = { playerSheet?.hide() },
                    modifier = Modifier.size(44.dp),
                    contentColor = playerItemContentColor,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_close),
                        contentDescription = "Close Player"
                    )
                }
            }
        },
    )
}

@Composable
private fun CollapsedPlayerContent(
    session: PlayerSession,
    i: Int,
    modifier: Modifier = Modifier,
    trailingWidth: Dp = 44.dp,
    artworkWidth: Dp = 48.dp,
    leadingContent: @Composable () -> Unit,
    trailingContent: @Composable () -> Unit,
) {
    val navigator = dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSkipNavigator.current
    val timelineState = session.mediaFor(i)?.let { session.timelineFor(i) }
    val song = session.mediaFor(i)
    ResponsiveRow(
        modifier = modifier,
        spacing = 4.dp,
    ) {
        item(priority = 109, key = "artwork", preferredWidth = artworkWidth) {
            leadingContent()
        }

        item(priority = 108, key = "metadata", preferredWidth = 160.dp) {
            Column(Modifier.width(160.dp).padding(start = 4.dp)) {
                val mergedStyle = LocalTextStyle.current.merge(typography.labelLarge)
                Text(
                    song?.title ?: "Unknown track",
                    fontWeight = FontWeight.Bold,
                    style = mergedStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    song?.artist ?: "Unknown artist",
                    fontWeight = FontWeight.Normal,
                    style = mergedStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        spacer(
            whenItemHidden = "timeline-volume",
            key = "metadata-favourite-spacer",
            weight = 1f,
        )

        item(priority = 105, key = "favourite", preferredWidth = 44.dp) {
            LikeToggle(session.isFavourite(i)) { session.setFavourite(i, it) }
        }

        item(priority = 50, key = "timeline-volume", weight = 1f, preferredWidth = 256.dp) {
            timelineState?.let { timeline ->
                TimelineWithVolume(
                    timelineState = timeline,
                    isPlaying = session.isPlaying,
                    volume = session.volume,
                    lastAudibleVolume = session.lastAudibleVolume,
                    onVolumeChange = session::setVolume,
                    onSeekPreview = { session.previewSeek(i, it) },
                    onSeekCommit = { session.commitSeek(i) },
                    onSeekCancel = { session.cancelScrub(i) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item(priority = 30, key = "previous", preferredWidth = 44.dp) {
            PreviousButton(
                enabled = timelineState != null,
                onClick = { if (navigator != null) navigator.previous() else session.previous() },
                modifier = Modifier.size(44.dp),
                iconSize = 28.dp,
            )
        }

        item(
            priority = 110,
            key = "play-pause-compact",
            whenItemHidden = "timeline-volume",
            preferredWidth = 46.dp,
        ) {
            PlayPauseButton(
                isPlaying = session.isPlaying,
                isLoading = session.isLoading,
                timelineState = timelineState,
                timelineVisible = false,
                onClick = session::togglePlayPause,
            )
        }

        item(
            priority = 110,
            key = "play-pause",
            whenItemVisible = "timeline-volume",
            preferredWidth = 46.dp,
        ) {
            PlayPauseButton(
                isPlaying = session.isPlaying,
                isLoading = session.isLoading,
                onClick = session::togglePlayPause,
                timelineState = timelineState,
                timelineVisible = true,
            )
        }

        item(priority = 100, key = "next", preferredWidth = 44.dp) {
            NextButton(
                enabled = timelineState != null && navigator?.canGoNext == true,
                onClick = { navigator?.next() },
                modifier = Modifier.size(44.dp),
                iconSize = 28.dp,
            )
        }

        item(priority = 40, key = "repeat", preferredWidth = 44.dp) {
            RepeatButton(
                session.repeatMode,
                { session.repeatMode = session.repeatMode.next() },
                Modifier.size(44.dp)
            )
        }

        item(priority = 111, key = "trailing", preferredWidth = trailingWidth) {
            trailingContent()
        }
    }
}

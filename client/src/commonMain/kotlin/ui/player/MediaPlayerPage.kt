package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import dev.brahmkshatriya.echo.app.extensions.RenderPlayerVideoSurface
import dev.brahmkshatriya.echo.app.playback.*
import dev.brahmkshatriya.echo.app.ui.errors.playerTickerAnchor
import dev.brahmkshatriya.echo.app.ui.player.artwork.*
import dev.brahmkshatriya.echo.app.ui.player.components.*
import dev.brahmkshatriya.echo.app.ui.player.song.SongPlayerArtworkGeometry
import dev.brahmkshatriya.echo.app.ui.player.song.SongPlayerItem
import dev.brahmkshatriya.echo.app.ui.player.song.MAX_DESKTOP_SONG_COVER_SIZE
import dev.brahmkshatriya.echo.app.ui.player.song.rememberSongPlayerPagerState
import dev.brahmkshatriya.echo.app.ui.theme.LocalSongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SyncWindowBackgroundColor
import dev.brahmkshatriya.echo.app.ui.theme.WINDOW_BACKGROUND_PRIORITY_PLAYER

internal fun Density.isDesktopPlayerLayout(viewport: IntSize): Boolean =
    viewport.width > viewport.height &&
        viewport.width.toDp() >= 840.dp && viewport.height.toDp() >= 600.dp

@Composable
fun MediaPlayerPage(
    session: PlayerSession,
    i: Int,
    viewport: IntSize,
    onScrolledToTopChanged: (Boolean) -> Unit,
) {
    val media = session.mediaFor(i) ?: return
    val landscape = viewport.width > viewport.height
    val desktop = media.kind == MediaKind.Audio && LocalDensity.current.isDesktopPlayerLayout(viewport)
    val presentation = LocalPlayerPresentation.current
    val themeMode = if (media.kind == MediaKind.Audio) LocalSongItemTheme.current.value
    else SongItemTheme.Colorful
    val useSurfaceContainer = if (desktop) {
        themeMode == SongItemTheme.Surface && presentation.mode != PlayerPresentationMode.Kinetic &&
            (presentation.desktopTab == DesktopPlayerTab.Info || presentation.desktopTab == DesktopPlayerTab.Queue)
    } else presentation.mode == PlayerPresentationMode.Queue
    val verticalPager = rememberSongPlayerPagerState()
    val artworkGeometry = remember(i) { SongPlayerArtworkGeometry() }
    val songPager = LocalPlayerPagerState.current
    val pageVisible by remember(songPager, i) {
        derivedStateOf {
            songPager == null || session.entryIdAt(songPager.currentPage) == i ||
                    songPager.layoutInfo.visiblePagesInfo.any { it.key == i }
        }
    }
    val skipNavigator = LocalPlayerSkipNavigator.current
    val playerSheet = LocalPlayerSheet.current
    val isExpandedCurrentPage by remember(playerSheet, session, i) {
        derivedStateOf {
            session.currentEntryId == i && playerSheet?.isExpandedState?.value == true
        }
    }
    PlayerArtworkHost(
        media.artworkUri,
        (if (desktop) MAX_DESKTOP_SONG_COVER_SIZE else MAX_PLAYER_ARTWORK_SIZE).dp,
        themeMode = themeMode,
        useSurfaceContainer = useSurfaceContainer,
        listScrollProgress = { if (landscape) 0f else verticalPager.visualProgress },
        queueOriginProgress = if (desktop) 0f else verticalPager.queueOriginProgress,
        backgroundActive = pageVisible,
    ) {
        val playerWindowBg = if (isExpandedCurrentPage) {
            if (themeMode == SongItemTheme.Colorful) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surface.copy(alpha = 1f)
        } else {
            null
        }
        SyncWindowBackgroundColor(playerWindowBg, priority = WINDOW_BACKGROUND_PRIORITY_PLAYER)
        Box(Modifier.fillMaxSize().animatedSkipEntrance(skipNavigator, i)) {
            PrecomposedPlayerContent(
                viewport = viewport,
                compactContent = { CollapsedPlayer(session, i, showCover = true) },
                expandedContent = {
                    when (media.kind) {
                        MediaKind.Audio ->
                            SongPlayerItem(
                                session,
                                i,
                                viewport,
                                landscape = landscape && !desktop,
                                desktop = desktop,
                                verticalPagerState = verticalPager,
                                artworkGeometry = artworkGeometry,
                                onScrolledToTopChanged = onScrolledToTopChanged,
                            )

                        MediaKind.Video -> VideoPlayerItem(session, i)
                    }
                },
            )
        }
    }
}

private class VideoPlayerAnchors {
    var root: LayoutCoordinates? = null
    var queueButton: LayoutCoordinates? = null
}

@Composable
private fun VideoPlayerItem(
    session: PlayerSession,
    entryId: Int,
) {
    val navigator = LocalPlayerSkipNavigator.current
    val media = session.mediaFor(entryId) ?: return
    val timelineState = session.timelineForOrNull(entryId) ?: return
    val sheet = LocalPlayerSheet.current
    val transition = LocalPlayerQueueTransition.current
    val anchors = remember { VideoPlayerAnchors() }
    val active = session.currentEntryId == entryId
    val presentation = LocalPlayerPresentation.current
    val overlayMounted = transition.open || transition.mounted
    DisposableEffect(presentation, active, overlayMounted) {
        if (active) presentation.overlayMounted = overlayMounted
        onDispose {
            if (active) presentation.overlayMounted = false
        }
    }
    val openQueueFromAnchor: () -> Unit = {
        val parent = anchors.root
        val button = anchors.queueButton
        if (parent != null && button != null && parent.isAttached && button.isAttached) {
            transition.openFrom(parent.localBoundingBoxOf(button, clipBounds = false))
        }
    }
    val updateQueueAnchor: (LayoutCoordinates) -> Unit = { button ->
        anchors.queueButton = button
        val parent = anchors.root
        if (active && parent != null && parent.isAttached && button.isAttached) {
            transition.updateAnchor(parent.localBoundingBoxOf(button, clipBounds = false))
        }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { anchors.root = it }) {
        Column(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = (sheet?.currentProgress() ?: 1f).coerceIn(0f, 1f) }
                .padding(WindowInsets.safeDrawing.asPaddingValues())
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center,
                ) {
                    val artistText = media.displayArtistOrNull()
                    Text(
                        media.title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (artistText != null) {
                        Text(artistText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (session.canFavourite(entryId)) {
                    LikeToggle(session.isFavourite(entryId)) { session.setFavourite(entryId, it) }
                }
                TextButton(onClick = { sheet?.collapse() }) { Text("Collapse") }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // Adjacent retained pages never attach the active player's surface.
                if (session.currentEntryId == entryId) {
                    val activeEngine = session.activePlayerEngine
                    val activeDeck = session.activeDeck
                    if (activeEngine != null && activeDeck != null) {
                        RenderPlayerVideoSurface(activeEngine, activeDeck, VideoScale.Fit, Modifier.fillMaxSize())
                    }
                }
            }
            val visualsActive = LocalPlayerVisualsActive.current
            val videoSliderVisible by remember(sheet) {
                derivedStateOf { (sheet?.progressState?.value ?: 1f) > 0.01f }
            }
            TimelineWithVolume(
                timelineState = timelineState,
                isPlaying = session.isPlaying && videoSliderVisible && visualsActive,
                volume = session.volume,
                lastAudibleVolume = session.lastAudibleVolume,
                onVolumeChange = session::setVolume,
                onSeekPreview = { session.previewSeek(entryId, it) },
                onSeekCommit = { session.commitSeek(entryId) },
                onSeekCancel = { session.cancelScrub(entryId) },
                modifier = Modifier.fillMaxWidth(),
            )
            Controller(
                isPlaying = session.isPlaying,
                isLoading = session.isLoading,
                nextEnabled = navigator?.canGoNext ?: (session.nextEntryId(entryId) != null),
                shuffleEnabled = session.shuffleEnabled,
                repeatMode = session.repeatMode,
                onShuffle = { session.setShuffle(!session.shuffleEnabled) },
                onPrevious = {
                    navigator?.previous() ?: session.previous()
                },
                onPlayPause = session::togglePlayPause,
                onNext = { navigator?.next() ?: session.next() },
                onRepeat = { session.repeatMode = session.repeatMode.next() },
            )
            Row(
                Modifier.fillMaxWidth().playerTickerAnchor(entryId).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                PlayerTrackMoreButton(
                    session = session,
                    entryId = entryId,
                    media = media,
                )
                QueueButton(
                    onClick = openQueueFromAnchor,
                    modifier = Modifier.onGloballyPositioned(updateQueueAnchor),
                )
            }
        }
        CollapsedPlayer(session, entryId, showCover = true)
    }
}

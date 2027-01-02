package dev.brahmkshatriya.echo.app.ui.player.song

import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import dev.brahmkshatriya.echo.app.ui.theme.playerItemBackgroundColor
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.playback.PlayerQueue
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.components.paddingMask
import dev.brahmkshatriya.echo.app.ui.components.redrawOnReveal
import dev.brahmkshatriya.echo.app.ui.player.DesktopPlayerTab
import dev.brahmkshatriya.echo.app.ui.player.LocalKineticShapesEnabled
import dev.brahmkshatriya.echo.app.ui.player.LocalOpenSleepTimer
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerPagerState
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerPresentation
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerQueueContent
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.app.ui.player.PlayerButtonGroupInnerCornerRadius
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationMode
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationState
import dev.brahmkshatriya.echo.app.ui.player.blockDescendantBringIntoView
import dev.brahmkshatriya.echo.app.ui.player.canNavigateToQueueSource
import dev.brahmkshatriya.echo.app.ui.player.formatQueueSongCount
import dev.brahmkshatriya.echo.app.ui.player.navigateToQueueSource
import dev.brahmkshatriya.echo.app.ui.player.components.CollapsedPlayer
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerPillOverlay
import dev.brahmkshatriya.echo.app.ui.player.components.SleepTimerBottomSheet
import dev.brahmkshatriya.echo.app.ui.player.components.rememberPlayerPillTransition
import dev.brahmkshatriya.echo.app.ui.player.expandedListItemTransform
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarControlSize
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarHeight
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectionItem
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectionPage
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectorPageInfo
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectorPlayerInfo
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.MotionLyrics
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.MotionLyricsTiming
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.rememberMotionLyricsPosition
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.rememberTrackLyricsState
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun SongPlayerItem(
    controls: PlayerSession,
    i: Int,
    viewport: IntSize,
    landscape: Boolean,
    desktop: Boolean,
    verticalPagerState: SongPlayerPagerState,
    artworkGeometry: SongPlayerArtworkGeometry,
    onScrolledToTopChanged: (Boolean) -> Unit = {},
) {
    val timelineState = controls.timelineForOrNull(i) ?: return
    CompositionLocalProvider(
        LocalContentColor provides playerItemContentColor,
        LocalSongPlayerArtwork provides artworkGeometry,
    ) {
        SongPlayerItemContent(
            controls = controls,
            i = i,
            timelineState = timelineState,
            viewport = viewport,
            landscape = landscape,
            desktop = desktop,
            verticalPagerState = verticalPagerState,
            onScrolledToTopChanged = onScrolledToTopChanged,
        )
    }
}

@Composable
private fun SongPlayerItemContent(
    controls: PlayerSession,
    i: Int,
    timelineState: PlayerTimelineState,
    viewport: IntSize,
    landscape: Boolean,
    desktop: Boolean,
    verticalPagerState: SongPlayerPagerState,
    onScrolledToTopChanged: (Boolean) -> Unit,
) {
    val pagerState = LocalPlayerPagerState.current
    val scope = rememberCoroutineScope()
    val isCurrentItem = pagerState == null || controls.currentEntryId == i
    // Use one measured layout for both the displayed position and its key. The pager
    // updates currentPage during reordering before it publishes the new layoutInfo.
    val isQueueHost by remember(pagerState, i) {
        derivedStateOf {
            pagerState == null || pagerState.layoutInfo.visiblePagesInfo
                .minByOrNull { abs(it.offset) }?.key == i
        }
    }
    val pageVisible by
    remember(pagerState, i) {
        derivedStateOf {
            pagerState == null || pagerState.layoutInfo.visiblePagesInfo.any { it.key == i }
        }
    }
    val artwork = checkNotNull(LocalSongPlayerArtwork.current)
    val playerSheet = LocalPlayerSheet.current
    val shaderMode = LocalPlayerItemTheme.current == SongItemTheme.Shader
    val presentation = LocalPlayerPresentation.current
    val showKineticShapes = presentation.mode == PlayerPresentationMode.Kinetic
    val showLyrics = !desktop && presentation.mode == PlayerPresentationMode.Lyrics
    val showDesktopLyrics = desktop && !showKineticShapes &&
            presentation.desktopTab == DesktopPlayerTab.Lyrics
    val opensLyricsSelector = showLyrics || showDesktopLyrics
    val showQueue = !desktop && presentation.mode == PlayerPresentationMode.Queue
    LaunchedEffect(desktop, isCurrentItem, presentation.mode) {
        if (desktop && isCurrentItem && presentation.mode != PlayerPresentationMode.Cover &&
            presentation.mode != PlayerPresentationMode.Kinetic
        ) {
            presentation.showCover()
        }
    }
    val landscapeKineticOpacity = remember(i) { mutableStateOf<(() -> Float)?>(null) }
    val immersiveMode = showLyrics || showKineticShapes || showQueue
    val lyricsChromeCollapsed = !landscape && !desktop && presentation.chromeCollapsed
    val pagerMotion = motionScheme.defaultSpatialSpec<Float>()
    val showQueueHeader = showQueue || (desktop && presentation.desktopTab == DesktopPlayerTab.Queue)
    val queueSummary = remember(controls.queues, showQueueHeader) {
        if (showQueueHeader) formatQueueSummary(controls.queues) else ""
    }
    val lyricsTransition = rememberPlayerPillTransition("lyrics")
    val queueContent = LocalPlayerQueueContent.current
    val overlays = remember(i) { SongPlayerOverlayState() }
    // The sheet already knows its viewport. Avoid deferring the entire player composition
    // to BoxWithConstraints.measure, where it cannot be prepared in paused slices.
    val density = LocalDensity.current
    val maxWidth = with(density) { viewport.width.toDp() }
    val maxHeight = with(density) { viewport.height.toDp() }
    Box {
        val immersiveContentVisibleState = remember(playerSheet) {
            derivedStateOf {
                (playerSheet?.progressState?.value ?: 1f) > 0.5f
            }
        }
        val safeInsets = WindowInsets.safeDrawing
        val safeDrawing = safeInsets.asPaddingValues()
        val topPadding = safeDrawing.calculateTopPadding()
        val bottomPadding = safeDrawing.calculateBottomPadding()
        val layoutDirection = LocalLayoutDirection.current
        val startPadding = safeDrawing.calculateStartPadding(layoutDirection)
        val endPadding = safeDrawing.calculateEndPadding(layoutDirection)
        val desktopContentBounds = if (desktop) with(density) {
            val left = safeInsets.getLeft(this, layoutDirection)
            val top = safeInsets.getTop(this)
            val right = safeInsets.getRight(this, layoutDirection)
            val bottom = safeInsets.getBottom(this)
            val availableWidth = (viewport.width - left - right).coerceAtLeast(0)
            val availableHeight = (viewport.height - top - bottom).coerceAtLeast(0)
            val contentWidth = minOf(availableWidth, 1600.dp.roundToPx())
            val leftInset = (64.dp.roundToPx() - DesktopChromeGutter.roundToPx())
                .coerceAtMost(contentWidth)
            val size = IntSize(
                contentWidth - leftInset,
                minOf(availableHeight, 1080.dp.roundToPx()),
            )
            val origin = IntOffset(
                left + (availableWidth - contentWidth) / 2 + leftInset,
                top + (availableHeight - size.height) / 2,
            )
            IntRect(origin, size)
        } else null
        val desktopContentModifier = if (desktopContentBounds != null) with(density) {
            Modifier.align(AbsoluteAlignment.TopLeft)
                .absoluteOffset(desktopContentBounds.left.toDp(), desktopContentBounds.top.toDp())
                .size(desktopContentBounds.width.toDp(), desktopContentBounds.height.toDp())
        } else Modifier
        val coverViewportWidth = desktopContentBounds?.let { with(density) { it.width.toDp() } }
            ?: (maxWidth - startPadding - endPadding).coerceAtLeast(0.dp)
        val leftBottomBarHeight = if (desktop) 0.dp else playerBottomBarHeight
        val heroHeight =
            (maxHeight - topPadding - bottomPadding - leftBottomBarHeight).coerceAtLeast(0.dp)
        var showCompactArtwork by remember { mutableStateOf(false) }
        val media = controls.mediaFor(i)
        val listState = rememberRestorableLazyListState(key = "player-info:${media?.id ?: "entry:$i"}")
        val scrollHeight = if (landscape) maxHeight - topPadding - bottomPadding else heroHeight
        val scrollHeightPx = desktopContentBounds?.height?.toFloat()
            ?: with(density) { scrollHeight.toPx() }
        SideEffect { verticalPagerState.updateHeroHeight(scrollHeightPx) }
        val back = rememberSongPlayerBackState(i)
        val heroScrollProgress by remember(verticalPagerState, landscape, desktop) {
            derivedStateOf { if (landscape || desktop) 0f else verticalPagerState.visualProgress }
        }
        val showInfo by remember(verticalPagerState, landscape, immersiveMode) {
            derivedStateOf {
                landscape && !immersiveMode && verticalPagerState.visualProgress >= 0.5f
            }
        }
        val heroAlpha = remember(verticalPagerState, landscape, desktop) {
            {
                if (landscape || desktop) 1f else
                    (1f - verticalPagerState.visualProgress / SONG_PLAYER_COVER_HIDDEN_PROGRESS)
                        .coerceIn(0f, 1f)
            }
        }
        val infoPageReached by remember(verticalPagerState) {
            derivedStateOf { verticalPagerState.progress >= 1f }
        }
        val isBottomBarSticky = !landscape && !desktop && infoPageReached
        val compactArtwork =
            (!desktop && immersiveMode) || showInfo || (!landscape && showCompactArtwork)
        var lyricsScrollState by remember(i) { mutableStateOf<ScrollableState?>(null) }
        val chrome =
            rememberSongPlayerChromeState(
                entryId = i,
                presentation = presentation,
                isCurrentItem = isCurrentItem,
                isSeeking = timelineState.isSeeking,
                isBottomBarSticky = isBottomBarSticky,
                isCollapseBlocked = {
                    presentation.pageBackGestureActive ||
                            back.active || (playerSheet?.backProgressState?.floatValue
                        ?: 0f) > 0f ||
                            lyricsTransition.backGestureActive || verticalPagerState.isScrollInProgress ||
                            verticalPagerState.isSnapping || verticalPagerState.visualProgress > 0f ||
                            listState.isScrollInProgress || pagerState?.isScrollInProgress == true ||
                            (pagerState?.currentPageOffsetFraction ?: 0f) != 0f ||
                            (playerSheet?.progressState?.value ?: 1f) != 1f
                },
                isAutoCollapseBlocked = { lyricsScrollState?.isScrollInProgress == true },
                enabled = !landscape && !desktop,
            )
        val setLyricsChromeCollapsed: (Boolean) -> Unit = chrome::setCollapsed
        val onLyricsChromeInteraction: () -> Unit = chrome::interact
        // Each song owns the lyrics selector morph and its pill anchor.
        val lyricsMounted = lyricsTransition.open || lyricsTransition.mounted
        val trackLyricsState = rememberTrackLyricsState(
            media = media,
            shouldLoad = isCurrentItem || opensLyricsSelector || lyricsMounted,
        )
        val trackChaptersState = rememberTrackChaptersState(
            media = media,
            shouldLoad = isCurrentItem,
        )
        val trackSubtitlesState = rememberTrackSubtitlesState(media = media)
        val selectedLyrics = trackLyricsState.selectedLyrics
        val hasSelectedLyrics = selectedLyrics != null
        val backgroundController = LocalTrackBackgroundController.current
        val effectiveShowAbstractShapes =
            backgroundController?.effectiveShowAbstractShapes ?: LocalKineticShapesEnabled.current.value
        val effectiveShowKineticLyrics =
            backgroundController?.effectiveShowKineticLyrics ?: true
        val canOpenKinetic = effectiveShowAbstractShapes ||
            shaderMode ||
            (backgroundController?.isCustomBackgroundActive == true) ||
            (hasSelectedLyrics && effectiveShowKineticLyrics)
        LaunchedEffect(presentation, isCurrentItem, hasSelectedLyrics) {
            if (isCurrentItem) {
                presentation.currentSongHasSelectedLyrics = hasSelectedLyrics
            }
        }
        val motionLyricsTiming = remember(selectedLyrics) { MotionLyricsTiming(selectedLyrics?.lyrics) }
        val desktopChrome = if (desktop) LocalDesktopPlayerChrome.current else null
        val desktopChromeVisible = desktopChrome?.visible != false
        val desktopChromeProgress = desktopChrome?.hideProgress
        // Queue covers the previous page; its outgoing pill keeps that page's content.
        val pillMode = presentation.backStack.lastOrNull { it != PlayerPresentationMode.Queue }
            ?: PlayerPresentationMode.Cover
        val livePillDisplay = LyricsPillDisplay(
            if (desktop) showDesktopLyrics else pillMode == PlayerPresentationMode.Lyrics,
            !landscape && !desktop && pillMode == PlayerPresentationMode.Lyrics &&
                    presentation.isChromeCollapsed(pillMode),
        )
        var selectorPillDisplay by remember(i) { mutableStateOf<LyricsPillDisplay?>(null) }
        val pillDisplay =
            if (lyricsMounted) selectorPillDisplay ?: livePillDisplay else livePillDisplay
        val pillSelectionProgress = animateFloatAsState(
            if (pillDisplay.lyricsVisible) 1f else 0f,
            tween(LYRICS_TRANSITION_DURATION_MS),
            label = "Lyrics source pill visibility",
        )
        DisposableEffect(presentation, lyricsMounted, isCurrentItem) {
            if (isCurrentItem) {
                presentation.lyricsSelectorMounted = lyricsMounted
            }
            onDispose {
                if (isCurrentItem) {
                    presentation.lyricsSelectorMounted = false
                }
            }
        }
        val currentIsBottomBarSticky by rememberUpdatedState(isBottomBarSticky)
        LaunchedEffect(isBottomBarSticky) {
            if (!isBottomBarSticky) {
                overlays.localBounds(overlays.lyricsPillCoordinates)
                    ?.let(lyricsTransition::updateAnchor)
            }
        }
        val isPlayerScrolledToTop by remember(landscape, verticalPagerState) {
            derivedStateOf { landscape || verticalPagerState.progress == 0f }
        }
        val shareMiniPlayer by remember(
            landscape, desktop, immersiveMode, showCompactArtwork, verticalPagerState,
        ) {
            derivedStateOf {
                landscape || (!showCompactArtwork &&
                        (desktop || (!immersiveMode && verticalPagerState.visualProgress == 0f)))
            }
        }
        val heroInViewport by
        remember(landscape, desktop) { derivedStateOf { heroScrollProgress < 1f } }
        var wasHeroInViewport by remember(i) { mutableStateOf(heroInViewport) }
        LaunchedEffect(heroInViewport, isCurrentItem) {
            val returnedToHero = !wasHeroInViewport && heroInViewport
            wasHeroInViewport = heroInViewport
            if (returnedToHero && isCurrentItem) onLyricsChromeInteraction()
        }
        SongPlayerBackHandler(
            back = back,
            listState = listState,
            pagerState = verticalPagerState,
            isCurrentItem = isCurrentItem,
            selectorMounted = lyricsMounted,
            isBottomBarSticky = !desktop && infoPageReached,
        )
        val currentOnScrolledToTopChanged by rememberUpdatedState(onScrolledToTopChanged)

        LaunchedEffect(verticalPagerState, desktop) {
            snapshotFlow { desktop || verticalPagerState.progress == 0f }
                .collect { currentOnScrolledToTopChanged(it) }
        }
        SongPlayerSheetResetEffect(
            playerSheet = playerSheet,
            listState = listState,
            verticalPagerState = verticalPagerState,
        )

        val playerViewportHeightPx = viewport.height
        val chromeOffset: () -> Int = remember(playerSheet, playerViewportHeightPx) {
            {
                val expansion = playerSheet?.currentExpansionProgress() ?: 0f
                ((1f - expansion) * playerViewportHeightPx * 0.33f).roundToInt()
            }
        }
        val transformModifier = remember(playerSheet, playerViewportHeightPx) {
            Modifier.expandedListItemTransform(
                offset = {
                    val expansion = playerSheet?.currentExpansionProgress() ?: 0f
                    ((1f - expansion) * playerViewportHeightPx * 0.33f).roundToInt()
                },
                opacity = { playerSheet?.currentExpandedControlsAlpha() ?: 0f },
            )
        }
        val heroVisible by remember(landscape, desktop) {
            derivedStateOf {
                pageVisible && heroScrollProgress < SONG_PLAYER_COVER_HIDDEN_PROGRESS
            }
        }
        val leaveInfo: () -> Unit = {
            scope.launch {
                verticalPagerState.animateTo(0f, pagerMotion)
                listState.scrollToItem(0)
            }
        }
        val kineticOpacity = if (landscape || desktop) landscapeKineticOpacity.value else null
        val kineticMediaBackground = backgroundController?.activeKineticMediaBackground
        val shapeFieldOpacity = kineticOpacity?.takeIf { effectiveShowAbstractShapes }
        val mediaFieldOpacity = kineticOpacity?.takeIf { kineticMediaBackground != null }
        val hasKineticBackdrop = shapeFieldOpacity != null || mediaFieldOpacity != null
        // The full-width field already fades at the window edges, and desktop layout
        // already positions its content strictly inside safeDrawing insets.
        val insetMask = if (!hasKineticBackdrop && !desktop) {
            Modifier.paddingMask(safeDrawing, playerItemBackgroundColor, gradient = false) {
                playerSheet?.currentExpansionProgress() ?: 0f
            }
        } else Modifier
        val hostOpenSleepTimer = LocalOpenSleepTimer.current
        var showLocalSleepTimer by remember { mutableStateOf(false) }
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    val reveal = lyricsTransition.reveal.value
                    val back = if (lyricsTransition.backGestureActive)
                        lyricsTransition.backProgress.value.coerceIn(0f, 1f) else 0f
                    val pageProgress = (reveal / 0.45f).coerceIn(0f, 1f)
                    val scale = 1f - 0.04f * pageProgress * (1f - back)
                    scaleX = scale
                    scaleY = scale
                }
                .then(insetMask)
                // The selector fills this same viewport. Use its unscaled coordinates
                // so the close target is where the ticker lands at the end of the morph.
                .onGloballyPositioned { coords ->
                    overlays.updatePlayer(coords)
                    if (!currentIsBottomBarSticky) {
                        overlays.localBounds(overlays.lyricsPillCoordinates)
                            ?.let(lyricsTransition::updateAnchor)
                    }
                }
        ) {
            if (mediaFieldOpacity != null && kineticMediaBackground != null) {
                val expandedForVideo by remember(playerSheet) {
                    derivedStateOf { (playerSheet?.progressState?.value ?: 1f) > 0.05f }
                }
                LandscapeKineticMedia(
                    background = kineticMediaBackground,
                    playerEngine = controls.engine.activeEngine,
                    isCurrentItem = isCurrentItem,
                    isPlaying = controls.isPlaying,
                    expandedForVideo = expandedForVideo,
                    opacity = {
                        mediaFieldOpacity() * (playerSheet?.currentExpandedControlsAlpha() ?: 1f)
                    },
                    windowPadding = safeDrawing,
                    modifier = Modifier.matchParentSize(),
                )
            }
            if (shapeFieldOpacity != null) {
                val immersiveContentVisible = immersiveContentVisibleState.value
                val positionMs = rememberMotionLyricsPosition(
                    timelineState,
                    active = pageVisible && isCurrentItem && immersiveContentVisible && !lyricsMounted,
                    offsetMs = trackLyricsState.offsetMs,
                )
                val shapesOpacity = rememberKineticShapesOpacity(motionLyricsTiming, positionMs)
                LandscapeKineticShapes(
                    artworkKey = controls.mediaFor(i)?.artworkUri.orEmpty(),
                    active = pageVisible && isCurrentItem && immersiveContentVisible,
                    shaderMode = shaderMode,
                    opacity = {
                        shapeFieldOpacity() * shapesOpacity.value *
                            (playerSheet?.currentExpandedControlsAlpha() ?: 1f)
                    },
                    windowPadding = safeDrawing,
                    modifier = Modifier.matchParentSize(),
                )
            }
            val infoActive by remember(
                isCurrentItem,
                desktop,
                presentation,
                verticalPagerState,
            ) {
                derivedStateOf {
                    isCurrentItem && (
                        (desktop && presentation.desktopTab == DesktopPlayerTab.Info) ||
                            (!desktop && verticalPagerState.visualProgress > 0.01f)
                        )
                }
            }
            val onOpenLyricsFromInfo: () -> Unit = {
                if (isCurrentItem) {
                    lyricsTransition.close()
                    setLyricsChromeCollapsed(false)
                    chrome.restartTimeout()
                    presentation.showLyrics()
                    scope.launch {
                        verticalPagerState.animateTo(0f, pagerMotion)
                        listState.scrollToItem(0)
                    }
                }
            }
            val infoList: @Composable () -> Unit = {
                PlayerTrackInfoList(
                    session = controls,
                    entryId = i,
                    media = media,
                    listState = listState,
                    timelineState = timelineState,
                    selectedLyrics = selectedLyrics,
                    lyricsOffsetMs = trackLyricsState.offsetMs,
                    lyricsTickerActive =
                        infoActive && pageVisible && !lyricsMounted && immersiveContentVisibleState.value,
                    onOpenLyrics = onOpenLyricsFromInfo,
                    active = infoActive,
                    userScrollEnabled = isCurrentItem && !lyricsMounted && !back.active &&
                        !presentation.pageBackGestureActive,
                    landscape = landscape,
                    desktop = desktop,
                    startPadding = startPadding,
                    endPadding = endPadding,
                    bottomPadding = bottomPadding,
                    modifier = transformModifier,
                )
            }
            val onTimerClick: () -> Unit = {
                if (hostOpenSleepTimer != null) hostOpenSleepTimer() else showLocalSleepTimer = true
            }
            val onToggleQueue: () -> Unit = {
                if (isCurrentItem) {
                    lyricsTransition.close()
                    verticalPagerState.resetForQueue()
                    listState.requestScrollToItem(0)
                    presentation.toggleQueue()
                }
            }
            val backStack = LocalMainBackStack.current
            val extensionComponent = LocalExtensionComponent.current
            val playingFromSource = controls.sourceFor(i)
            val playingFromFallback = controls.queueFor(i)?.title
            val onPlayingFromClick: () -> Unit = {
                val navigated = canNavigateToQueueSource(playingFromSource) && navigateToQueueSource(
                    source = playingFromSource,
                    backStack = backStack,
                    extensionComponent = extensionComponent,
                    onBeforeNavigate = { playerSheet?.collapse() },
                )
                if (!navigated) {
                    onToggleQueue()
                }
            }
            val onArtworkClick: () -> Unit = {
                if (isCurrentItem) {
                    if (desktopChrome?.visible == false) {
                        desktopChrome.state.reveal()
                    } else if (compactArtwork || showKineticShapes) {
                        if (showInfo) leaveInfo() else presentation.showCover()
                    } else if (canOpenKinetic) {
                        verticalPagerState.requestProgress(0f)
                        presentation.showKinetic(preserveChrome = true)
                        chrome.restartTimeout()
                    }
                }
            }
            val onAudioSettingsVisibilityChanged: (Boolean) -> Unit = {
                desktopChrome?.state?.audioSettingsOpen = it || presentation.openAudioSettingsTab != null
            }
            LaunchedEffect(desktopChrome, presentation.openAudioSettingsTab) {
                if (desktopChrome != null && isCurrentItem) {
                    desktopChrome.state.audioSettingsOpen = presentation.openAudioSettingsTab != null
                }
            }
            val heroTimelineContent:
                @Composable (ExpandedTimelineGeometry, Boolean, Boolean, () -> Float) -> Unit =
                { geometry, rowsCollapsed, compactArtwork, collapseProgress ->
                    ExpandedTimeline(
                        session = controls,
                        compactControls = !landscape && !desktop && heroHeight < 360.dp,
                        compactVerticalSpacing = !desktop && heroHeight < 360.dp,
                        i = i,
                        geometry = geometry,
                        rowsCollapsed = rowsCollapsed,
                        lyricsVisible = !landscape && !desktop && immersiveMode,
                        showCompactArtwork = compactArtwork,
                        rowsCollapseProgress = collapseProgress,
                        desktop = desktop,
                        desktopChromeVisible = desktopChromeVisible,
                        desktopChromeProgress = desktopChromeProgress,
                        onAudioSettingsVisibilityChanged = onAudioSettingsVisibilityChanged,
                        chaptersState = trackChaptersState,
                        subtitlesState = trackSubtitlesState,
                    )
                }
            val heroQueueContent: @Composable (Boolean) -> Unit = { preparePosition ->
                if (!desktop && isQueueHost) {
                    queueContent(isCurrentItem && !lyricsMounted && showQueue, preparePosition, true)
                }
            }
            val heroModifier = when {
                desktop -> Modifier.fillMaxHeight()
                landscape -> Modifier.fillMaxSize()
                else -> Modifier.fillMaxWidth()
                    .padding(start = startPadding, end = endPadding)
                    .height(heroHeight)
            }.then(if (shaderMode) Modifier else Modifier.graphicsLayer { alpha = heroAlpha() })
                .redrawOnReveal(heroVisible)
            val playerHero: @Composable () -> Unit = {
                PlayerHero(
                    media = media,
                    playingFromSource = playingFromSource,
                    playingFromFallback = playingFromFallback,
                    timelineState = timelineState,
                    isPlaying = controls.isPlaying,
                    onSeek = { controls.seekTo(it, i) },
                    timelineContent = heroTimelineContent,
                    lyrics = selectedLyrics?.lyrics,
                    lyricsTimingIndex = selectedLyrics?.timingIndex,
                    lyricsOffsetMs = trackLyricsState.offsetMs,
                    lyricsLoading = trackLyricsState.isLoadingInitial,
                    lyricsError = trackLyricsState.loadError,
                    motionLyricsTiming = motionLyricsTiming,
                    showLyrics = showLyrics,
                    showQueue = showQueue,
                    queueCount = controls.queues.size,
                    queueSummary = queueSummary,
                    onClearQueue = {
                        presentation.closeQueue()
                        controls.clearQueue()
                    },
                    onPlayingFromClick = onPlayingFromClick,
                    queueContent = heroQueueContent,
                    showKineticShapes = showKineticShapes,
                    showAbstractShapes = effectiveShowAbstractShapes,
                    showKineticLyrics = effectiveShowKineticLyrics,
                    kineticMediaBackground = kineticMediaBackground,
                    playerEngine = controls.engine.activeEngine,
                    pageActive = pageVisible,
                    isCurrentItem = isCurrentItem,
                    immersiveContentActive =
                        isCurrentItem && !isBottomBarSticky && immersiveContentVisibleState.value,
                    collapseTimelineRowsForLyrics = lyricsChromeCollapsed,
                    onCollapseTimelineRowsForLyricsChange = setLyricsChromeCollapsed,
                    onLyricsChromeInteraction = onLyricsChromeInteraction,
                    onLyricsScrollStateChanged = { lyricsScrollState = it },
                    onKineticShapesChromeClick = chrome::toggleKineticChrome,
                    userScrollEnabled = isPlayerScrolledToTop,
                    viewportWidth = coverViewportWidth,
                    showCompactArtwork = showCompactArtwork,
                    onCompactArtworkChange = { showCompactArtwork = it },
                    transformModifier = transformModifier,
                    chromeOffset = chromeOffset,
                    heroOpacity = heroAlpha,
                    landscape = landscape,
                    desktop = desktop,
                    desktopChromeProgress = desktopChromeProgress,
                    landscapeKineticOpacity = if (landscape || desktop) landscapeKineticOpacity else null,
                    onCoverClick = if (!desktop && !landscape) onArtworkClick else null,
                    modifier = heroModifier,
                )
            }
            val onBackToCover: () -> Unit = {
                lyricsTransition.close()
                verticalPagerState.requestProgress(0f)
                listState.requestScrollToItem(0)
                if (showLyrics) {
                    setLyricsChromeCollapsed(false)
                }
                chrome.restartTimeout()
                presentation.showCover()
            }
            val onLyricsPillClick: () -> Unit = {
                if (isCurrentItem && !isBottomBarSticky) {
                    if (opensLyricsSelector) {
                        selectorPillDisplay = pillDisplay
                        overlays.localBounds(overlays.lyricsPillCoordinates)
                            ?.let(lyricsTransition::openFrom)
                    } else if (desktop) {
                        if (showKineticShapes) presentation.showCover()
                        presentation.desktopTab = DesktopPlayerTab.Lyrics
                    } else {
                        lyricsTransition.close()
                        verticalPagerState.requestProgress(0f)
                        listState.requestScrollToItem(0)
                        presentation.showLyrics()
                    }
                }
            }
            val onLyricsPillBoundsChanged: (LayoutCoordinates) -> Unit = { bounds ->
                overlays.updateLyricsPill(bounds)
                if (!isBottomBarSticky) {
                    overlays.localBounds(bounds)?.let(lyricsTransition::updateAnchor)
                }
            }
            val onInfoClick: () -> Unit = {
                if (isCurrentItem) {
                    lyricsTransition.close()
                    scope.launch { verticalPagerState.animateTo(1f, pagerMotion) }
                }
            }
            val playerBar: @Composable () -> Unit = {
                Box(
                    (if (desktop) Modifier else transformModifier)
                        .blockDescendantBringIntoView()
                        .height(if (desktop) playerBottomBarControlSize else playerBottomBarHeight)
                ) {
                    SongPlayerBar(
                        session = controls,
                        index = i,
                        scrollProgress = if (landscape || desktop) null else ({ heroScrollProgress }),
                        showBackToCover = showLyrics || showKineticShapes,
                        selectedLyrics = selectedLyrics,
                        lyricsOffsetMs = trackLyricsState.offsetMs,
                        pillDisplay = pillDisplay,
                        pillSelectionProgress = pillSelectionProgress,
                        lyricsSelectorActive = lyricsMounted,
                        queueVisible = showQueue,
                        desktop = desktop,
                        opensLyricsSelector = opensLyricsSelector,
                        onLyricsPillBoundsChanged = onLyricsPillBoundsChanged,
                        onLyricsPillClick = onLyricsPillClick,
                        onQueueButtonClick = onToggleQueue,
                        onBackToCover = onBackToCover,
                        onTimerClick = onTimerClick,
                        onInfoClick = onInfoClick,
                        modifier = if (landscape || desktop) Modifier else
                            Modifier.padding(start = startPadding, end = endPadding),
                    )
                }
            }

            val pager: @Composable () -> Unit = {
                SongPlayerPager(
                    modifier = Modifier.fillMaxSize()
                        .then(if (landscape) Modifier.clipToBounds() else Modifier),
                    state = verticalPagerState,
                    listState = listState,
                    topPadding = if (landscape) 0.dp else topPadding,
                    bottomPadding = if (landscape) 0.dp else bottomPadding,
                    enabled = isCurrentItem && !lyricsMounted && !showQueue && !back.active &&
                            !presentation.pageBackGestureActive && (!landscape || !immersiveMode),
                    chromeCollapsed = immersiveMode && lyricsChromeCollapsed,
                    onExpandChrome = onLyricsChromeInteraction,
                    hero = playerHero,
                    bar = playerBar,
                    barScrollsWithHero = landscape,
                    list = infoList,
                )
            }

            val landscapeMetadata: @Composable () -> Unit = {
                SongMetadataRow(
                    session = controls,
                    entryId = i,
                    showPlayPause = true,
                    timelineVisible = false,
                    modifier = transformModifier.padding(bottom = 8.dp),
                    alignOverflowToEnd = true,
                    content = {
                        LandscapeBackToCoverButton(
                            visible = showInfo,
                            enabled = showInfo && isCurrentItem,
                            onClick = leaveInfo,
                        )
                    },
                )
            }
            if (desktop) {
                DesktopSongPlayer(
                    chromeVisible = desktopChromeVisible,
                    modifier = desktopContentModifier,
                    hero = playerHero,
                    panel = {
                        DesktopSongPlayerPanel(
                            controls = controls,
                            entryId = i,
                            presentation = presentation,
                            showKineticShapes = showKineticShapes,
                            isQueueHost = isQueueHost,
                            isCurrentItem = isCurrentItem,
                            immersiveContentVisible = immersiveContentVisibleState.value,
                            lyricsMounted = lyricsMounted,
                            pageVisible = pageVisible,
                            desktopChromeVisible = desktopChromeVisible,
                            queueSummary = queueSummary,
                            selectedLyrics = selectedLyrics,
                            lyricsOffsetMs = trackLyricsState.offsetMs,
                            lyricsLoading = trackLyricsState.isLoadingInitial,
                            lyricsError = trackLyricsState.loadError,
                            timelineState = timelineState,
                            motionLyricsTiming = motionLyricsTiming,
                            showKineticLyrics = effectiveShowKineticLyrics,
                            kineticOpacity = kineticOpacity,
                            transformModifier = transformModifier,
                            onTimerClick = onTimerClick,
                            onBackToCover = onBackToCover,
                            queueContent = queueContent,
                            infoList = infoList,
                        )
                    },
                    bottomBar = {
                        val interactive =
                            isCurrentItem && immersiveContentVisibleState.value && !lyricsMounted
                        DesktopPlayerBottomBar(
                            presentation = presentation,
                            interactive = interactive && desktopChromeVisible,
                            onTickerClick = onLyricsPillClick,
                            modifier = transformModifier,
                            content = playerBar,
                        )
                    },
                )
            } else if (landscape) {
                LandscapeSongPlayer(
                    artwork = artwork,
                    showMetadata = immersiveMode || showInfo,
                    modifier = Modifier.fillMaxSize().padding(
                        start = startPadding,
                        end = endPadding,
                        top = topPadding,
                        bottom = bottomPadding,
                    ),
                    metadata = landscapeMetadata,
                    page = pager,
                )
            } else {
                pager()
            }

            CollapsedPlayer(
                session = controls,
                i = i,
                showCover = !shareMiniPlayer,
            )
            val heroOrigin: () -> Offset = {
                if (desktopContentBounds != null) {
                    Offset(
                        desktopContentBounds.left.toFloat(),
                        desktopContentBounds.top.toFloat(),
                    )
                } else {
                    val horizontalPadding =
                        if (layoutDirection == LayoutDirection.Ltr) startPadding else endPadding
                    val verticalScroll =
                        if (landscape) 0f else verticalPagerState.visualOffset.roundToInt().toFloat()
                    with(density) {
                        Offset(horizontalPadding.toPx(), topPadding.toPx() - verticalScroll)
                    }
                }
            }
            SongPlayerArtwork(
                geometry = artwork,
                compact = (!desktop && immersiveMode) || showInfo,
                shareMiniPlayer = shareMiniPlayer,
                coverAvailable = landscape || !showCompactArtwork,
                desktop = desktop,
                passThroughCover = !desktop && !landscape,
                heroAtTop = { heroScrollProgress == 0f },
                heroOrigin = heroOrigin,
                chromeTranslation = {
                    if (landscape || playerSheet == null) 0f else chromeOffset().toFloat()
                },
                description = "${controls.mediaFor(i)?.album ?: "Album"} cover art",
                expandedAlpha = heroAlpha,
                onClick = onArtworkClick,
            )
            if (desktop) {
                DesktopPlayerCornerChrome(
                    desktopChromeVisible = desktopChromeVisible,
                    cornerButtonsEnabled = isCurrentItem && immersiveContentVisibleState.value && !lyricsMounted,
                    startPadding = startPadding,
                    topPadding = topPadding,
                    bottomPadding = bottomPadding,
                    transformModifier = transformModifier,
                )
            }
            val showTrackOverlays = isCurrentItem &&
                !showLyrics &&
                !showQueue &&
                !lyricsMounted &&
                immersiveContentVisibleState.value
            TrackPlaybackOverlays(
                chaptersState = trackChaptersState,
                subtitlesState = trackSubtitlesState,
                timelineState = timelineState,
                visible = showTrackOverlays,
                onSeek = { controls.seekTo(it, i) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = startPadding + 16.dp,
                        end = endPadding + 16.dp,
                        bottom = bottomPadding + (if (desktop) 96.dp else 136.dp),
                    )
                    .then(transformModifier),
            )
        }
        if (lyricsMounted) {
            PlayerPillOverlay(
                transition = lyricsTransition,
                viewport = Size(viewport.width.toFloat(), viewport.height.toFloat()),
                isCurrentPage = isCurrentItem,
                pillColor = playerItemContentColor.copy(alpha = 0.1f),
                collapsedCornerRadius = if (desktop) PlayerButtonGroupInnerCornerRadius else null,
                openInfo = LyricsSelectorPageInfo,
                closedInfo = LyricsSelectorPlayerInfo,
                currentSource = { overlays.localBounds(overlays.lyricsPillCoordinates) },
                pillContent = {
                    LyricsPillContent(
                        timelineState = timelineState,
                        isPlaying = controls.isPlaying,
                        selectedLyrics = selectedLyrics,
                        lyricsOffsetMs = trackLyricsState.offsetMs,
                        display = pillDisplay,
                        selectionProgress = pillSelectionProgress,
                        tickerActive = false,
                    )
                },
                pageContent = { interactive ->
                    LyricsSelectionPage(
                        selectedLyrics = selectedLyrics,
                        items = trackLyricsState.items,
                        timelineState = timelineState,
                        isPlaying = controls.isPlaying,
                        topPadding = topPadding,
                        offsetMs = trackLyricsState.offsetMs,
                        onPlayPause = controls::togglePlayPause,
                        onOffsetPreview = trackLyricsState.onOffsetPreview,
                        onOffsetCommit = trackLyricsState.onOffsetCommit,
                        interactive = interactive,
                        pastSelectedItems = trackLyricsState.pastSelectedItems,
                        searchHistory = trackLyricsState.searchHistory,
                        searchItems = trackLyricsState.searchItems,
                        isLoadingInitial = trackLyricsState.isLoadingInitial,
                        loadError = trackLyricsState.loadError,
                        isSearching = trackLyricsState.isSearching,
                        onRemoteSearch = trackLyricsState.onSearch,
                        onClearRemoteSearch = trackLyricsState.onClearSearch,
                        onDeleteSearchHistory = trackLyricsState.onDeleteSearchHistory,
                        onDeletePastSelected = trackLyricsState.onDeletePastSelected,
                        onSelectorClosed = trackLyricsState.onSelectorClosed,
                        onSelect = trackLyricsState.onSelect,
                        onClearSelection = trackLyricsState.onClearSelection,
                        onBack = { lyricsTransition.close() },
                    )
                },
            )
        }
        if (showLocalSleepTimer) {
            SleepTimerBottomSheet(
                session = controls,
                onDismiss = { showLocalSleepTimer = false },
            )
        }
    }
}

@Composable
private fun SongPlayerSheetResetEffect(
    playerSheet: BetterSheet?,
    listState: LazyListState,
    verticalPagerState: SongPlayerPagerState,
) {
    val sheet = playerSheet ?: return
    LaunchedEffect(sheet, listState, verticalPagerState) {
        snapshotFlow { sheet.progressState.value <= 0f }
            .collect { shouldReset ->
                if (!shouldReset) return@collect
                if (verticalPagerState.visualProgress <= 0f && !listState.canScrollBackward) return@collect
                withFrameNanos {}
                verticalPagerState.scrollTo(0f)
                listState.scrollToItem(0)
            }
    }
}

@Composable
private fun DesktopSongPlayerPanel(
    controls: PlayerSession,
    entryId: Int,
    presentation: PlayerPresentationState,
    showKineticShapes: Boolean,
    isQueueHost: Boolean,
    isCurrentItem: Boolean,
    immersiveContentVisible: Boolean,
    lyricsMounted: Boolean,
    pageVisible: Boolean,
    desktopChromeVisible: Boolean,
    queueSummary: String,
    selectedLyrics: LyricsSelectionItem?,
    lyricsOffsetMs: Long,
    lyricsLoading: Boolean,
    lyricsError: String?,
    timelineState: PlayerTimelineState,
    motionLyricsTiming: MotionLyricsTiming,
    showKineticLyrics: Boolean,
    kineticOpacity: (() -> Float)?,
    @Suppress("ModifierParameter") transformModifier: Modifier,
    onTimerClick: () -> Unit,
    onBackToCover: () -> Unit,
    queueContent: @Composable (Boolean, Boolean, Boolean) -> Unit,
    infoList: @Composable () -> Unit,
) {
    val interactive = isCurrentItem && immersiveContentVisible && !lyricsMounted
    Box(Modifier.fillMaxSize()) {
        if (!showKineticShapes) {
            DesktopSongPlayerTabContent(
                controls = controls,
                entryId = entryId,
                presentation = presentation,
                isQueueHost = isQueueHost,
                interactive = interactive,
                pageVisible = pageVisible,
                desktopChromeVisible = desktopChromeVisible,
                queueSummary = queueSummary,
                selectedLyrics = selectedLyrics,
                lyricsOffsetMs = lyricsOffsetMs,
                lyricsLoading = lyricsLoading,
                lyricsError = lyricsError,
                timelineState = timelineState,
                transformModifier = transformModifier,
                onTimerClick = onTimerClick,
                queueContent = queueContent,
                infoList = infoList,
            )
        }
        if (kineticOpacity != null && showKineticLyrics) {
            val positionMs = rememberMotionLyricsPosition(
                timelineState,
                active = interactive && pageVisible,
                offsetMs = lyricsOffsetMs,
            )
            MotionLyrics(
                timing = motionLyricsTiming,
                positionMs = positionMs,
                modifier = transformModifier.fillMaxSize()
                    .graphicsLayer { alpha = kineticOpacity() }
                    .padding(24.dp),
            )
        }
        DesktopKineticBackButton(
            visible = showKineticShapes && desktopChromeVisible,
            enabled = interactive && desktopChromeVisible,
            onClick = onBackToCover,
            modifier = Modifier.align(Alignment.TopStart)
                .padding(start = 12.dp, top = 8.dp)
                .then(transformModifier),
        )
    }
}

@Composable
private fun DesktopSongPlayerTabContent(
    controls: PlayerSession,
    entryId: Int,
    presentation: PlayerPresentationState,
    isQueueHost: Boolean,
    interactive: Boolean,
    pageVisible: Boolean,
    desktopChromeVisible: Boolean,
    queueSummary: String,
    selectedLyrics: LyricsSelectionItem?,
    lyricsOffsetMs: Long,
    lyricsLoading: Boolean,
    lyricsError: String?,
    timelineState: PlayerTimelineState,
    @Suppress("ModifierParameter") transformModifier: Modifier,
    onTimerClick: () -> Unit,
    queueContent: @Composable (Boolean, Boolean, Boolean) -> Unit,
    infoList: @Composable () -> Unit,
) {
    when (presentation.desktopTab) {
        DesktopPlayerTab.Queue -> if (isQueueHost) {
            Column(transformModifier.fillMaxSize()) {
                DesktopQueueHeader(
                    presentation = presentation,
                    session = controls,
                    summary = queueSummary,
                    interactive = interactive,
                    onTimerClick = onTimerClick,
                )
                Box(Modifier.weight(1f)) {
                    queueContent(interactive, false, presentation.desktopQueueEditing)
                }
            }
        }
        DesktopPlayerTab.Lyrics -> SongLyricsContent(
            lyrics = selectedLyrics?.lyrics,
            timingIndex = selectedLyrics?.timingIndex,
            offsetMs = lyricsOffsetMs,
            isLoading = lyricsLoading,
            loadError = lyricsError,
            timelineState = timelineState,
            isPlaying = controls.isPlaying,
            onSeek = { controls.seekTo(it, entryId) },
            userScrollEnabled = interactive,
            active = interactive && pageVisible,
            modifier = transformModifier,
            showEmptyMessage = desktopChromeVisible,
        )
        DesktopPlayerTab.Info -> infoList()
    }
}

@Composable
private fun LandscapeBackToCoverButton(
    visible: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val motion = motionScheme
    AnimatedVisibility(
        visible = visible,
        enter = expandHorizontally(
            animationSpec = motion.defaultSpatialSpec(),
            expandFrom = Alignment.Start,
        ) + fadeIn(motion.fastEffectsSpec()),
        exit = shrinkHorizontally(
            animationSpec = motion.defaultSpatialSpec(),
            shrinkTowards = Alignment.Start,
        ) + fadeOut(motion.fastEffectsSpec()),
    ) {
        TransparentIconButton(
            onClick = onClick,
            modifier = Modifier.padding(end = 8.dp)
                .layout { measurable, constraints ->
                    val button = measurable.measure(constraints)
                    // Align the vector's visible edge to the cover.
                    val inset = (button.width / 2f - 7.5.dp.toPx())
                        .roundToInt().coerceAtLeast(0)
                    layout(
                        constraints.constrainWidth(button.width - inset),
                        button.height,
                    ) {
                        button.placeRelative(-inset, 0)
                    }
                }
                .size(40.dp),
            enabled = enabled,
            pressedContainerColor = colorScheme.secondary,
            pressedContentColor = colorScheme.onSecondary,
        ) {
            Icon(
                painterResource(Res.drawable.ic_back),
                contentDescription = "Back to cover",
            )
        }
    }
}

@Composable
private fun BoxScope.DesktopPlayerCornerChrome(
    desktopChromeVisible: Boolean,
    cornerButtonsEnabled: Boolean,
    startPadding: Dp,
    topPadding: Dp,
    bottomPadding: Dp,
    @Suppress("ModifierParameter") transformModifier: Modifier,
) {
    DesktopChromeVisibility(
        visible = desktopChromeVisible,
        modifier = Modifier.align(Alignment.TopStart)
            .padding(start = startPadding + 8.dp, top = topPadding + 8.dp)
            .then(transformModifier),
    ) {
        PlayerCollapseButton(
            modifier = Modifier.height(IconButtonDefaults.smallContainerSize().height),
            enabled = cornerButtonsEnabled && desktopChromeVisible,
            colors = IconButtonDefaults.iconButtonColors(contentColor = playerItemContentColor),
        )
    }
    val control = LocalWindowFullscreenControl.current ?: return
    DesktopChromeVisibility(
        visible = desktopChromeVisible,
        modifier = Modifier.align(Alignment.BottomStart)
            .padding(start = startPadding + 8.dp, bottom = bottomPadding + 8.dp)
            .then(transformModifier),
    ) {
        PlayerFullscreenButton(
            control = control,
            enabled = cornerButtonsEnabled && desktopChromeVisible,
            modifier = Modifier.size(IconButtonDefaults.smallContainerSize().height),
        )
    }
}

private fun formatQueueSummary(queues: List<PlayerQueue>): String {
    val entries = queues.flatMap { it.entries }
    val hasMore = queues.any { it.hasMorePages }
    val seconds = entries.sumOf { it.media.durationMs?.coerceAtLeast(0L) ?: 0L } / 1_000
    val hours = seconds / 3_600
    val minutes = seconds / 60 % 60
    return buildString {
        append(formatQueueSongCount(entries.size, hasMore))
        append(" · ")
        if (hours > 0) append("${hours}h ")
        append("${minutes}m ${seconds % 60}s")
        if (hasMore) append("+")
    }
}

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.ui.Media
import dev.brahmkshatriya.echo.app.ui.components.FastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.listHeader
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.paddingMask
import dev.brahmkshatriya.echo.app.ui.components.redrawOnReveal
import dev.brahmkshatriya.echo.app.ui.components.rememberCompactListHeaders
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.main.Header
import dev.brahmkshatriya.echo.app.ui.player.DesktopPlayerTab
import dev.brahmkshatriya.echo.app.ui.player.LocalKineticShapesEnabled
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerPagerState
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerPresentation
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerQueueContent
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.app.ui.player.PlayerButtonGroupInnerCornerRadius
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationMode
import dev.brahmkshatriya.echo.app.ui.player.PlayerQueueRowHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.player.PlayerScrollbarItemSizes
import dev.brahmkshatriya.echo.app.ui.player.blockDescendantBringIntoView
import dev.brahmkshatriya.echo.app.ui.player.components.CollapsedPlayer
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerPillOverlay
import dev.brahmkshatriya.echo.app.ui.player.components.rememberPlayerPillTransition
import dev.brahmkshatriya.echo.app.ui.player.expandedListItemTransform
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarControlSize
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarHeight
import dev.brahmkshatriya.echo.app.ui.player.rememberPlayerScrollbarState
import dev.brahmkshatriya.echo.app.ui.player.rememberPlayerScrollbarThumbMover
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectionPage
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectorPageInfo
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectorPlayerInfo
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.MotionLyrics
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.MotionLyricsTiming
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.rememberLyricsSelections
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.rememberMotionLyricsPosition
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
) =
    CompositionLocalProvider(
        LocalContentColor provides playerItemContentColor,
        LocalSongPlayerArtwork provides artworkGeometry,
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
        val lyricsSelections = rememberLyricsSelections()
        val timelineState = controls.timelineFor(i)
        val pagerMotion = motionScheme.defaultSpatialSpec<Float>()
        val showQueueHeader = showQueue || (desktop && presentation.desktopTab == DesktopPlayerTab.Queue)
        val queueSummary = remember(controls.queues, showQueueHeader) {
            if (!showQueueHeader) ""
            else {
                val queues = controls.queues
                val entries = queues.flatMap { it.entries }
                val seconds = entries.sumOf { it.media.durationMs?.coerceAtLeast(0L) ?: 0L } / 1_000
                val hours = seconds / 3_600
                val minutes = seconds / 60 % 60
                buildString {
                    append("${entries.size} ${if (entries.size == 1) "song" else "songs"}")
                    append(" · ")
                    if (hours > 0) append("${hours}h ")
                    append("${minutes}m ${seconds % 60}s")
                }
            }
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
            val immersiveContentVisible by remember(playerSheet) {
                derivedStateOf {
                    (playerSheet?.progressState?.value ?: 1f) > 0.5f
                }
            }
            val backStack = LocalMainBackStack.current
            val cardColors =
                CardDefaults.cardColors(
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.onSurface,
                )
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
            val listState = rememberLazyListState()
            val scrollbarItemSizes = remember { PlayerScrollbarItemSizes() }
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
                        (1f - verticalPagerState.visualProgress / SongPlayerCoverHiddenProgress)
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
            val media = controls.mediaFor(i)
            val mediaId = media?.id
            val matchingLyricsIndex = lyricsSelections.indexOfFirst { it.mediaUri == media?.uri }
                .takeIf { it >= 0 }
            val selectedLyricsIndex = presentation.lyricsSource(mediaId, matchingLyricsIndex)
            val setSelectedLyricsIndex: (Int?) -> Unit = { index ->
                mediaId?.let { presentation.selectLyricsSource(it, index) }
            }
            val selectedLyrics = selectedLyricsIndex?.let(lyricsSelections::getOrNull)
            val motionLyricsTiming = remember(selectedLyrics) { MotionLyricsTiming(selectedLyrics?.lyrics) }
            val lyricsMounted = lyricsTransition.open || lyricsTransition.mounted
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
                tween(LyricsTransitionDurationMs),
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
            LaunchedEffect(
                overlays.playerCoordinates,
                overlays.lyricsPillCoordinates,
                isBottomBarSticky,
            ) {
                if (!isBottomBarSticky)
                    overlays.localBounds(overlays.lyricsPillCoordinates)
                        ?.let(lyricsTransition::updateAnchor)
            }
            val isPlayerScrolledToTop by remember(landscape) {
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
            LaunchedEffect(heroInViewport, isCurrentItem) {
                if (heroInViewport && isCurrentItem) onLyricsChromeInteraction()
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
            playerSheet?.let { sheet ->
                LaunchedEffect(sheet, listState, verticalPagerState) {
                    snapshotFlow { sheet.progressState.value <= 0f }
                        .collect { shouldReset ->
                            if (shouldReset && (verticalPagerState.visualProgress > 0f ||
                                        listState.canScrollBackward)
                            ) {
                                withFrameNanos {}
                                verticalPagerState.scrollTo(0f)
                                listState.scrollToItem(0)
                            }
                        }
                }
            }

            val playerViewportHeightPx = viewport.height
            val chromeOffset = remember(playerSheet, playerViewportHeightPx) {
                derivedStateOf {
                    val expansion = playerSheet?.expansionProgress?.value ?: 0f
                    ((1f - expansion) * playerViewportHeightPx * 0.33f).roundToInt()
                }
            }
            val transformModifier = remember(playerSheet, chromeOffset) {
                Modifier.expandedListItemTransform(chromeOffset, playerSheet?.expandedControlsAlpha)
            }
            val heroVisible by remember(landscape, desktop) {
                derivedStateOf {
                    pageVisible && heroScrollProgress < SongPlayerCoverHiddenProgress
                }
            }
            val leaveInfo: () -> Unit = {
                scope.launch {
                    verticalPagerState.animateTo(0f, pagerMotion)
                    listState.scrollToItem(0)
                }
            }
            val kineticOpacity = if (landscape || desktop) landscapeKineticOpacity.value else null
            val shapeFieldOpacity = kineticOpacity?.takeIf { LocalKineticShapesEnabled.current.value }
            // The full-width field already fades at the window edges.
            val insetMask = if (shapeFieldOpacity == null) {
                Modifier.paddingMask(safeDrawing, playerItemBackgroundColor, gradient = false) {
                    playerSheet?.expansionProgress?.value ?: 0f
                }
            } else Modifier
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
                    .onGloballyPositioned(overlays::updatePlayer)
            ) {
                if (shapeFieldOpacity != null) {
                    val positionMs = rememberMotionLyricsPosition(
                        timelineState,
                        active = pageVisible && isCurrentItem && immersiveContentVisible && !lyricsMounted,
                    )
                    val shapesOpacity = rememberKineticShapesOpacity(motionLyricsTiming, positionMs)
                    LandscapeKineticShapes(
                        artworkKey = controls.mediaFor(i)?.artworkUri.orEmpty(),
                        active = pageVisible && isCurrentItem && immersiveContentVisible,
                        shaderMode = shaderMode,
                        opacity = {
                            shapeFieldOpacity() * shapesOpacity.value *
                                (playerSheet?.expandedControlsAlpha?.value ?: 1f)
                        },
                        windowPadding = safeDrawing,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                val infoList: @Composable () -> Unit = {
                    val headerPinning =
                        rememberCompactListHeaders(listState, isCompactListWindow())
                    val headerOffset =
                        if (headerPinning != null) headerPinning::offset else null
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(
                            Modifier.fillMaxSize()
                                .then(headerPinning?.scrollModifier ?: Modifier),
                            state = listState,
                            contentPadding = PaddingValues(
                                start = if (landscape || desktop) 0.dp else startPadding,
                                end = if (landscape || desktop) 0.dp else endPadding,
                                bottom = if (landscape || desktop) 8.dp else bottomPadding + 8.dp,
                            ),
                            userScrollEnabled = isCurrentItem && !lyricsMounted && !back.active &&
                                    !presentation.pageBackGestureActive,
                        ) {
                            val pinHeaders = headerPinning?.pinned ?: true
                            val firstHeaderKey = "Header $i"
                            listHeader(firstHeaderKey, "player-header", pinHeaders) {
                                Box(
                                    transformModifier
                                        .blockDescendantBringIntoView()
                                        .then(headerPinning?.measureModifier ?: Modifier)
                                        .stickyHeaderEdgeMask(
                                            listState,
                                            firstHeaderKey,
                                            headerOffset = headerOffset
                                        )
                                ) {
                                    Header(i.toString())
                                }
                            }
                            materialGroup(listState, stickyHeaderOffset = headerOffset) {
                                (0 until SongQueueItemsPerGroup).forEach {
                                    card(
                                        modifier = transformModifier.padding(
                                            start = if (desktop) PlayerQueueRowHorizontalPadding else 8.dp,
                                            end = 8.dp,
                                        ),
                                        key = "$i$it",
                                        contentType = SongQueueItemContentType,
                                        colors = cardColors,
                                    ) {
                                        Box(
                                            Modifier.fillMaxWidth()
                                                .clickable {
                                                    scope.launch {
                                                        playerSheet?.sheetState?.partialExpand()
                                                        backStack?.add(Media(it.toString()))
                                                    }
                                                }
                                                .padding(16.dp, 24.dp)
                                        ) {
                                            Text("Item $it")
                                        }
                                    }
                                }
                            }

                            val secondHeaderKey = "Header $i-2"
                            listHeader(secondHeaderKey, "player-header-2", pinHeaders) {
                                Box(
                                    transformModifier
                                        .blockDescendantBringIntoView()
                                        .then(headerPinning?.measureModifier ?: Modifier)
                                        .stickyHeaderEdgeMask(
                                            listState,
                                            secondHeaderKey,
                                            headerOffset = headerOffset
                                        )
                                ) {
                                    Header("$i 2")
                                }
                            }
                            materialGroup(listState, stickyHeaderOffset = headerOffset) {
                                (0 until SongQueueItemsPerGroup).forEach {
                                    card(
                                        modifier = transformModifier.padding(
                                            start = if (desktop) PlayerQueueRowHorizontalPadding else 8.dp,
                                            end = 8.dp,
                                        ),
                                        key = "$i$it 2",
                                        contentType = SongQueueItemContentType,
                                        colors = cardColors,
                                    ) {
                                        Box(
                                            Modifier.fillMaxWidth()
                                                .clickable {
                                                    scope.launch {
                                                        playerSheet?.sheetState?.partialExpand()
                                                        backStack?.add(Media(it.toString()))
                                                    }
                                                }
                                                .padding(16.dp, 24.dp)
                                        ) {
                                            Text("Item $it")
                                        }
                                    }
                                }
                            }
                        }
                        val scrollbarState =
                            rememberPlayerScrollbarState(listState, scrollbarItemSizes)
                        val scrollbarThumbMover =
                            rememberPlayerScrollbarThumbMover(listState, scrollbarItemSizes)
                        FastScrollbar(
                            modifier =
                                transformModifier
                                    .align(Alignment.TopEnd)
                                    .fillMaxHeight()
                                    .padding(end = if (landscape || desktop) 0.dp else endPadding)
                                    .padding(
                                        top = 4.dp,
                                        bottom = if (landscape || desktop) 4.dp else 4.dp + bottomPadding,
                                    )
                                    .graphicsLayer {
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                        alpha = playerSheet?.progressState?.value ?: 1f
                                    },
                            state = scrollbarState,
                            scrollInProgress =
                                listState.isScrollInProgress ||
                                        verticalPagerState.isScrollInProgress,
                            onThumbMoved = scrollbarThumbMover,
                        )
                    }
                }
                val playerHero: @Composable () -> Unit = {
                    PlayerHero(
                        media = controls.mediaFor(i),
                        timelineState = timelineState,
                        isPlaying = controls.isPlaying,
                        onSeek = { controls.seekTo(it, i) },
                        timelineContent = { geometry,
                                            rowsCollapsed,
                                            compactArtwork,
                                            collapseProgress ->
                            ExpandedTimeline(
                                session = controls,
                                compactControls = !landscape && !desktop && heroHeight < 360.dp,
                                i = i,
                                geometry = geometry,
                                rowsCollapsed = rowsCollapsed,
                                lyricsVisible = !landscape && !desktop && immersiveMode,
                                showCompactArtwork = compactArtwork,
                                rowsCollapseProgress = collapseProgress,
                                desktop = desktop,
                                desktopChromeVisible = desktopChromeVisible,
                                desktopChromeProgress = desktopChromeProgress,
                                onAudioSettingsVisibilityChanged = {
                                    desktopChrome?.state?.audioSettingsOpen = it
                                },
                            )
                        },
                        lyrics = selectedLyrics?.lyrics,
                        lyricsTimingIndex = selectedLyrics?.timingIndex,
                        motionLyricsTiming = motionLyricsTiming,
                        showLyrics = showLyrics,
                        showQueue = showQueue,
                        queueCount = controls.queues.size,
                        queueSummary = queueSummary,
                        onClearQueue = {
                            presentation.closeQueue()
                            controls.clearQueue()
                        },
                        queueContent = { preparePosition ->
                            if (!desktop && isQueueHost)
                                queueContent(isCurrentItem && !lyricsMounted && showQueue, preparePosition, true)
                        },
                        showKineticShapes = showKineticShapes,
                        pageActive = pageVisible,
                        isCurrentItem = isCurrentItem,
                        immersiveContentActive =
                            isCurrentItem && !isBottomBarSticky && immersiveContentVisible,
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
                        modifier =
                            (when {
                                desktop -> Modifier.fillMaxHeight()
                                landscape -> Modifier.fillMaxSize()
                                else -> Modifier.fillMaxWidth()
                                    .padding(start = startPadding, end = endPadding).height(heroHeight)
                            })
                                .then(if (shaderMode) Modifier else Modifier.graphicsLayer {
                                    alpha = heroAlpha()
                                })
                                .redrawOnReveal(heroVisible),
                    )
                }
                val onBackToCover: () -> Unit = {
                    lyricsTransition.close()
                    verticalPagerState.requestProgress(0f)
                    listState.requestScrollToItem(0)
                    setLyricsChromeCollapsed(false)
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
                            pillDisplay = pillDisplay,
                            pillSelectionProgress = pillSelectionProgress,
                            lyricsSelectorActive = lyricsMounted,
                            queueVisible = showQueue,
                            desktop = desktop,
                            opensLyricsSelector = opensLyricsSelector,
                            onLyricsPillBoundsChanged = { bounds ->
                                overlays.updateLyricsPill(bounds)
                                if (!isBottomBarSticky)
                                    overlays.localBounds(bounds)?.let {
                                        lyricsTransition.updateAnchor(it)
                                    }
                            },
                            onLyricsPillClick = onLyricsPillClick,
                            onQueueButtonClick = {
                                if (isCurrentItem) {
                                    lyricsTransition.close()
                                    verticalPagerState.resetForQueue()
                                    listState.requestScrollToItem(0)
                                    presentation.toggleQueue()
                                }
                            },
                            onBackToCover = onBackToCover,
                            onInfoClick = {
                                if (isCurrentItem) {
                                    lyricsTransition.close()
                                    scope.launch {
                                        verticalPagerState.animateTo(1f, pagerMotion)
                                    }
                                }
                            },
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

                if (desktop) {
                    val interactive = isCurrentItem && immersiveContentVisible && !lyricsMounted
                    DesktopSongPlayer(
                        chromeVisible = desktopChromeVisible,
                        modifier = desktopContentModifier,
                        hero = playerHero,
                        panel = {
                            Box(Modifier.fillMaxSize()) {
                                if (!showKineticShapes) {
                                    when (presentation.desktopTab) {
                                        DesktopPlayerTab.Queue -> if (isQueueHost) {
                                            Column(transformModifier.fillMaxSize()) {
                                                DesktopQueueHeader(presentation, controls, queueSummary, interactive)
                                                Box(Modifier.weight(1f)) {
                                                    queueContent(interactive, false, presentation.desktopQueueEditing)
                                                }
                                            }
                                        }
                                        DesktopPlayerTab.Lyrics -> SongLyricsContent(
                                            lyrics = selectedLyrics?.lyrics,
                                            timingIndex = selectedLyrics?.timingIndex,
                                            timelineState = timelineState,
                                            isPlaying = controls.isPlaying,
                                            onSeek = { controls.seekTo(it, i) },
                                            userScrollEnabled = interactive,
                                            active = interactive && pageVisible,
                                            modifier = transformModifier,
                                            showEmptyMessage = desktopChromeVisible,
                                        )
                                        DesktopPlayerTab.Info -> infoList()
                                    }
                                }
                                if (kineticOpacity != null) {
                                    val positionMs = rememberMotionLyricsPosition(
                                        timelineState,
                                        active = interactive && pageVisible,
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
                        },
                        bottomBar = {
                            DesktopPlayerBottomBar(
                                presentation = presentation,
                                interactive = interactive && desktopChromeVisible,
                                ticker = playerBar,
                                onTickerClick = onLyricsPillClick,
                                modifier = transformModifier,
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
                        metadata = {
                            SongMetadataRow(
                                session = controls,
                                entryId = i,
                                showPlayPause = true,
                                timelineVisible = false,
                                modifier = transformModifier.padding(bottom = 8.dp),
                                alignOverflowToEnd = true,
                                leading = {
                                    val motion = motionScheme
                                    AnimatedVisibility(
                                        visible = showInfo,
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
                                            onClick = leaveInfo,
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
                                            enabled = showInfo && isCurrentItem,
                                            pressedContainerColor = colorScheme.secondary,
                                            pressedContentColor = colorScheme.onSecondary,
                                        ) {
                                            Icon(
                                                painterResource(Res.drawable.ic_back),
                                                contentDescription = "Back to cover",
                                            )
                                        }
                                    }
                                },
                            )
                        },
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
                SongPlayerArtwork(
                    geometry = artwork,
                    compact = (!desktop && immersiveMode) || showInfo,
                    shareMiniPlayer = shareMiniPlayer,
                    coverAvailable = landscape || !showCompactArtwork,
                    heroAtTop = { heroScrollProgress == 0f },
                    heroOrigin = {
                        if (desktopContentBounds != null) {
                            Offset(
                                desktopContentBounds.left.toFloat(),
                                desktopContentBounds.top.toFloat(),
                            )
                        } else with(density) {
                            Offset(
                                (if (layoutDirection == LayoutDirection.Ltr)
                                    startPadding else endPadding).toPx(),
                                topPadding.toPx() - if (landscape) 0f
                                else verticalPagerState.visualOffset.roundToInt().toFloat(),
                            )
                        }
                    },
                    chromeTranslation = {
                        if (landscape || playerSheet == null) 0f else chromeOffset.value.toFloat()
                    },
                    description = "${controls.mediaFor(i)?.album ?: "Album"} cover art",
                    expandedAlpha = heroAlpha,
                    onClick = {
                        if (isCurrentItem) {
                            if (desktopChrome?.visible == false) {
                                desktopChrome.state.reveal()
                            } else if (compactArtwork || showKineticShapes) {
                                if (showInfo) leaveInfo() else presentation.showCover()
                            } else {
                                verticalPagerState.requestProgress(0f)
                                presentation.show(PlayerPresentationMode.Kinetic)
                                setLyricsChromeCollapsed(false)
                                chrome.restartTimeout()
                            }
                        }
                    },
                )
                if (desktop) {
                    val cornerButtonsEnabled = isCurrentItem && immersiveContentVisible && !lyricsMounted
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
                    LocalWindowFullscreenControl.current?.let { control ->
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
                }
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
                            display = pillDisplay,
                            selectionProgress = pillSelectionProgress,
                            tickerActive = false,
                        )
                    },
                    pageContent = { interactive ->
                        LyricsSelectionPage(
                            selectedLyrics = selectedLyrics,
                            items = lyricsSelections,
                            timelineState = timelineState,
                            isPlaying = controls.isPlaying,
                            topPadding = topPadding,
                            interactive = interactive,
                            onSelect = { selected ->
                                val index = lyricsSelections.indexOf(selected)
                                if (index >= 0) setSelectedLyricsIndex(index)
                                lyricsTransition.close()
                            },
                            onClearSelection = { setSelectedLyricsIndex(null) },
                            onBack = { lyricsTransition.close() },
                        )
                    },
                )
            }
        }
    }

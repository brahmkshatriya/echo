package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.platform.WindowFullscreenControl
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerEngine
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.ui.ExtensionDetail
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.FadedMarqueeBox
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.components.animatedButtonShape
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.errors.playerTickerAnchor
import dev.brahmkshatriya.echo.app.ui.feed.EchoImageSource
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.player.LocalKineticShapesEnabled
import dev.brahmkshatriya.echo.app.ui.player.LocalOpenSleepTimer
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerPresentation
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.app.ui.player.PlayerButtonGroupInnerCornerRadius
import dev.brahmkshatriya.echo.app.ui.player.PlayerPageNavDisplay
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationMode
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationState
import dev.brahmkshatriya.echo.app.ui.player.QueueActionButtons
import dev.brahmkshatriya.echo.app.ui.player.components.LoopingBackgroundVideoSurface
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerBarPlaybackContent
import dev.brahmkshatriya.echo.app.ui.player.components.SleepTimerBottomSheet
import dev.brahmkshatriya.echo.app.ui.player.showQueueEditNotImplementedSnackbar
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarControlSize
import dev.brahmkshatriya.echo.app.ui.player.playerScrollFade
import dev.brahmkshatriya.echo.app.ui.player.queueSourceIcon
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.FullLyricsBottomFadeHeight
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.FullLyricsTopFadeHeight
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.Lyrics
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsPanel
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectionItem
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectionPillContent
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsTicker
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsTimingIndex
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.MotionLyrics
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.MotionLyricsTiming
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.NoLyricsTicker
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.lyricsEdgeFade
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.rememberMotionLyricsPosition
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.playerItemBackgroundColor
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import dev.brahmkshatriya.echo.models.BackgroundMedia
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_close_fullscreen
import echo.client.generated.resources.ic_edit
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_info
import echo.client.generated.resources.ic_keyboard_arrow_down
import echo.client.generated.resources.ic_open_in_full
import echo.client.generated.resources.ic_playlist_play
import echo.client.generated.resources.ic_playlist_remove
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

private class PlayerLyricsContentState(val lyrics: Lyrics?, val timingIndex: LyricsTimingIndex?) {
    override fun equals(other: Any?): Boolean =
        other is PlayerLyricsContentState && lyrics === other.lyrics && timingIndex === other.timingIndex

    override fun hashCode(): Int = if (lyrics == null) 0 else 1
}

private class PlayerHeroGeometry(
    private val timeline: ExpandedTimelineGeometry,
    private val landscape: Boolean,
) {
    var heightPx by mutableIntStateOf(0)
    var topBarHeightPx by mutableIntStateOf(0)
    val maxCoverHeightPx: Int
        get() = (heightPx - topBarHeightPx - if (landscape) 0 else timeline.metadataHeightPx)
            .coerceAtLeast(0)

    fun visibleChromeHeightPx(collapseProgress: Float): Float =
        if (landscape) 0f else timeline.visibleHeightPx(collapseProgress)

    fun coverHeightPx(collapseProgress: Float): Float {
        val chromeHeight = if (landscape) 0f else timeline.visibleHeightPx(collapseProgress)
        return (heightPx - topBarHeightPx - chromeHeight).coerceAtLeast(0f)
    }

    fun kineticLyricsBottomInsetPx(collapseProgress: Float): Float {
        if (landscape) return 0f
        val progress = collapseProgress.coerceIn(0f, 1f)
        return (timeline.visibleHeightPx(progress) * (1f - progress)).coerceIn(
            0f,
            heightPx.toFloat()
        )
    }
}

@Composable
internal fun PlayerHero(
    media: PlayableMedia?,
    playingFromSource: QueueSource?,
    playingFromFallback: String?,
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    onSeek: (Float) -> Unit,
    timelineContent: @Composable (ExpandedTimelineGeometry, Boolean, Boolean, () -> Float) -> Unit,
    lyrics: Lyrics?,
    lyricsTimingIndex: LyricsTimingIndex?,
    lyricsOffsetMs: Long = 0L,
    lyricsLoading: Boolean = false,
    lyricsError: String? = null,
    motionLyricsTiming: MotionLyricsTiming,
    showLyrics: Boolean,
    showKineticShapes: Boolean,
    showAbstractShapes: Boolean = LocalKineticShapesEnabled.current.value,
    showKineticLyrics: Boolean = true,
    kineticMediaBackground: ActivePlayerBackground.Custom? = null,
    playerEngine: PlayerEngine? = null,
    showQueue: Boolean,
    queueCount: Int,
    queueSummary: String,
    onClearQueue: () -> Unit,
    onPlayingFromClick: () -> Unit,
    queueContent: @Composable (Boolean) -> Unit,
    pageActive: Boolean,
    isCurrentItem: Boolean,
    immersiveContentActive: Boolean,
    @Suppress("ModifierParameter") transformModifier: Modifier,
    chromeOffset: State<Int>,
    heroOpacity: () -> Float,
    collapseTimelineRowsForLyrics: Boolean,
    onCollapseTimelineRowsForLyricsChange: (Boolean) -> Unit,
    onLyricsChromeInteraction: () -> Unit,
    onLyricsScrollStateChanged: (ScrollableState?) -> Unit,
    onKineticShapesChromeClick: () -> Unit,
    userScrollEnabled: Boolean,
    viewportWidth: Dp,
    showCompactArtwork: Boolean,
    onCompactArtworkChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    landscape: Boolean = false,
    desktop: Boolean = false,
    desktopChromeProgress: State<Float>? = null,
    landscapeKineticOpacity: MutableState<(() -> Float)?>? = null,
    onCoverClick: (() -> Unit)? = null,
) {
    val immersiveMode = !desktop && (showLyrics || showKineticShapes || showQueue)
    val shaderMode = LocalPlayerItemTheme.current == SongItemTheme.Shader
    val sheet = LocalPlayerSheet.current
    // Let the shader shapes apply the hero fade on their own blended layer.
    val heroFade = if (shaderMode) Modifier.graphicsLayer { alpha = heroOpacity() } else Modifier
    val presentation = LocalPlayerPresentation.current
    val artwork = checkNotNull(LocalSongPlayerArtwork.current)
    // Chrome follows committed navigation only, never a predictive-back preview.
    val chromeCollapseProgress = animateFloatAsState(
        if (immersiveMode && collapseTimelineRowsForLyrics) 1f else 0f,
        tween(LYRICS_MODE_TRANSITION_DURATION_MS, easing = FastOutSlowInEasing),
        label = "Player chrome collapse",
    )
    SideEffect {
        artwork.chromeCollapseProgress = if (landscape) null else chromeCollapseProgress
        artwork.desktopChromeProgress = desktopChromeProgress
    }
    val timelineGeometry = remember { ExpandedTimelineGeometry() }
    val geometry = remember(timelineGeometry, landscape) {
        PlayerHeroGeometry(timelineGeometry, landscape)
    }
    val kineticState = if (landscape || desktop || !showAbstractShapes) null
        else remember(media?.artworkUri) { KineticShapesState() }
    val lyricsViewportHeight =
        remember(geometry, chromeCollapseProgress) {
            { geometry.coverHeightPx(chromeCollapseProgress.value) }
        }
    val currentOnLyricsChromeInteraction by rememberUpdatedState(onLyricsChromeInteraction)
    val currentOnKineticShapesChromeClick by rememberUpdatedState(onKineticShapesChromeClick)
    val kineticShapesInteractionSource = remember { MutableInteractionSource() }
    val chromeInteractionModifier =
        if (!landscape && immersiveMode)
            Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    var consumedByDescendant: Boolean
                    val down =
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                    consumedByDescendant = down.isConsumed
                    var anyPressed = true
                    while (anyPressed) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        if (event.changes.any { it.isConsumed }) consumedByDescendant = true
                        anyPressed = event.changes.any { it.pressed }
                    }
                    if (!consumedByDescendant) currentOnLyricsChromeInteraction()
                }
            }
        else Modifier

    Layout(
        modifier = modifier.then(if (immersiveMode) Modifier.clipToBounds() else Modifier),
        content = {
            Box(if (landscape) Modifier else heroFade.then(transformModifier).then(chromeInteractionModifier)) {
                if (!landscape) {
                    timelineContent(
                        timelineGeometry,
                        immersiveMode && collapseTimelineRowsForLyrics,
                        showCompactArtwork,
                    ) { chromeCollapseProgress.value }
                }
            }
            PlayerPageNavDisplay(
                presentation = presentation,
                isCurrentItem = isCurrentItem,
                isBackEnabled = immersiveContentActive && !presentation.lyricsSelectorMounted &&
                        !presentation.overlayMounted,
                blendKineticShapes = shaderMode || landscapeKineticOpacity != null,
                modifier = Modifier.fillMaxSize(),
            ) { page, pageOpacity ->
                when (page) {
                    PlayerPresentationMode.Cover -> PlayerHeroCoverPage(
                        heroFade = heroFade,
                        transformModifier = transformModifier,
                        geometry = geometry,
                        timelineGeometry = timelineGeometry,
                        chromeCollapseProgress = chromeCollapseProgress,
                        viewportWidth = viewportWidth,
                        landscape = landscape,
                        desktop = desktop,
                        artwork = artwork,
                        onCoverClick = onCoverClick,
                        timelineContent = timelineContent,
                    )

                    PlayerPresentationMode.Kinetic -> PlayerHeroKineticPage(
                        media = media,
                        timelineState = timelineState,
                        motionLyricsTiming = motionLyricsTiming,
                        lyricsOffsetMs = lyricsOffsetMs,
                        kineticState = kineticState,
                        kineticMediaBackground = kineticMediaBackground,
                        playerEngine = playerEngine,
                        isPlaying = isPlaying,
                        isCurrentItem = isCurrentItem,
                        presentation = presentation,
                        geometry = geometry,
                        chromeCollapseProgress = chromeCollapseProgress,
                        chromeOffset = chromeOffset,
                        transformModifier = transformModifier,
                        shaderMode = shaderMode,
                        sheet = sheet,
                        heroOpacity = heroOpacity,
                        pageOpacity = pageOpacity,
                        pageActive = pageActive,
                        immersiveContentActive = immersiveContentActive,
                        showKineticShapes = showKineticShapes,
                        showKineticLyrics = showKineticLyrics,
                        landscape = landscape,
                        desktop = desktop,
                        landscapeKineticOpacity = landscapeKineticOpacity,
                        interactionSource = kineticShapesInteractionSource,
                        onChromeClick = { currentOnKineticShapesChromeClick() },
                    )

                    PlayerPresentationMode.Lyrics -> Box(
                        heroFade.fillMaxSize().coverPageViewport(geometry, chromeCollapseProgress)
                    ) {
                        SongLyricsContent(
                            lyrics = lyrics,
                            timingIndex = lyricsTimingIndex,
                            offsetMs = lyricsOffsetMs,
                            isLoading = lyricsLoading,
                            loadError = lyricsError,
                            timelineState = timelineState,
                            isPlaying = isPlaying,
                            onSeek = onSeek,
                            userScrollEnabled = userScrollEnabled,
                            active = immersiveContentActive,
                            modifier = transformModifier,
                            chromeCollapsed = collapseTimelineRowsForLyrics,
                            onChromeInteraction = currentOnLyricsChromeInteraction,
                            onViewportMotionChange = onCollapseTimelineRowsForLyricsChange,
                            onScrollStateChanged = onLyricsScrollStateChanged,
                            viewportHeightPx = lyricsViewportHeight,
                        )
                    }

                    PlayerPresentationMode.Queue -> PlayerHeroQueuePage(
                        heroFade = heroFade,
                        transformModifier = transformModifier,
                        geometry = geometry,
                        chromeCollapseProgress = chromeCollapseProgress,
                        queueContent = queueContent,
                    )

                }
            }

            if (!desktop) {
                TopBar(
                    playingFromSource = playingFromSource,
                    playingFromFallback = playingFromFallback,
                    extensionId = media?.extensionId,
                    modifier = heroFade.then(transformModifier),
                    queueVisible = showQueue,
                    queueCount = queueCount,
                    queueSummary = queueSummary,
                    queueActionsEnabled = immersiveContentActive,
                    onClearQueue = onClearQueue,
                    onPlayingFromClick = onPlayingFromClick,
                )
            }
        },
    ) { measurables, constraints ->
        // Measure the largest content viewport once. Chrome movement changes
        // clips/translations rather than constraints on every animation frame.
        val childConstraints = constraints.copy(minHeight = 0)
        val chromeWidth = if (desktop) {
            (artwork.coverWidthWithin(constraints.maxWidth) + DesktopChromeGutter.roundToPx() * 2)
                .coerceAtMost(constraints.maxWidth)
        } else constraints.maxWidth
        val chromeConstraints = if (desktop)
            childConstraints.copy(minWidth = chromeWidth, maxWidth = chromeWidth)
        else childConstraints
        val header = if (desktop) null else measurables[2].measure(childConstraints)
        val timeline = measurables[0].measure(chromeConstraints)
        if (geometry.heightPx != constraints.maxHeight) {
            geometry.heightPx = constraints.maxHeight
        }
        val topBarHeight = header?.height ?: 0
        if (geometry.topBarHeightPx != topBarHeight) {
            geometry.topBarHeightPx = topBarHeight
        }
        if (landscape) {
            val pages = measurables[1].measure(childConstraints.copy(minHeight = constraints.maxHeight))
            return@Layout layout(constraints.maxWidth, constraints.maxHeight) {
                pages.placeRelative(0, 0)
                header?.placeRelative(0, 0)
            }
        }
        val coverViewportWidth = minOf(viewportWidth.roundToPx(), constraints.maxWidth)
        val measuredCover = songCoverBounds(
            coverViewportWidth,
            geometry.maxCoverHeightPx,
            geometry.coverHeightPx(0f),
            desktop = desktop,
        )
        val heroWidth = if (desktop) {
            constraints.constrainWidth(
                measuredCover.width.roundToInt() + DesktopChromeGutter.roundToPx() * 2,
            )
        } else constraints.maxWidth
        val coverBounds = if (desktop) {
            measuredCover.translate(Offset((heroWidth - coverViewportWidth) / 2f, 0f))
        } else measuredCover
        val pages = measurables[1].measure(
            if (desktop) Constraints.fixed(heroWidth, constraints.maxHeight)
            else childConstraints.copy(minHeight = constraints.maxHeight),
        )
        val chromeStart = if (desktop) 0 else (heroWidth - chromeWidth) / 2
        val chromeLeft = if (layoutDirection == LayoutDirection.Ltr) chromeStart
            else heroWidth - chromeWidth - chromeStart
        val chromeBottom = if (desktop) {
            val coverBottom = topBarHeight + coverBounds.bottom.roundToInt()
            (coverBottom + DesktopCoverBottomPadding.roundToPx() + timelineGeometry.expandedHeightPx)
                .coerceAtMost(constraints.maxHeight)
        } else constraints.maxHeight
        val expandedChromeTop = chromeBottom - timelineGeometry.expandedHeightPx
        val collapsedChromeTop = chromeBottom - timelineGeometry.metadataHeightPx
        val desktopFocusOffsetY = if (desktop) {
            val stackHeight = expandedChromeTop + timelineGeometry.metadataHeightPx - coverBounds.top
            ((constraints.maxHeight - stackHeight) / 2f).coerceAtLeast(0f) - coverBounds.top
        } else 0f
        val nextHero = SongArtworkHeroGeometry(
            cover = coverBounds.translate(Offset(0f, topBarHeight.toFloat())),
            chromeExpanded = timelineGeometry.artworkBounds.translate(
                Offset(chromeLeft.toFloat(), expandedChromeTop.toFloat()),
            ),
            chromeCollapsed = timelineGeometry.artworkBounds.translate(
                Offset(chromeLeft.toFloat(), collapsedChromeTop.toFloat()),
            ),
            desktopFocusOffsetY = desktopFocusOffsetY,
        )
        if (artwork.hero != nextHero) {
            artwork.hero = nextHero
        }
        val nextCompactArtwork = coverBounds.width < 64.dp.toPx()
        if (showCompactArtwork != nextCompactArtwork) {
            onCompactArtworkChange(nextCompactArtwork)
        }

        layout(heroWidth, constraints.maxHeight) {
            pages.placeRelative(0, 0)
            header?.placeRelative(0, 0)
            timeline.placeRelativeWithLayer(chromeStart, collapsedChromeTop) {
                translationY =
                    -timelineGeometry.secondaryHeightPx *
                            (1f - chromeCollapseProgress.value.coerceIn(0f, 1f)) +
                        artwork.desktopCoverOffsetY()
            }
        }
    }
}

@Composable
internal fun SongLyricsContent(
    modifier: Modifier = Modifier,
    lyrics: Lyrics?,
    timingIndex: LyricsTimingIndex?,
    offsetMs: Long = 0L,
    isLoading: Boolean = false,
    loadError: String? = null,
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    onSeek: (Float) -> Unit,
    userScrollEnabled: Boolean,
    active: Boolean,
    chromeCollapsed: Boolean = false,
    onChromeInteraction: () -> Unit = {},
    onViewportMotionChange: (Boolean) -> Unit = {},
    onScrollStateChanged: (ScrollableState?) -> Unit = {},
    viewportHeightPx: (() -> Float)? = null,
    showEmptyMessage: Boolean = true,
) {
    AnimatedContent(
        targetState = PlayerLyricsContentState(lyrics, timingIndex),
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
        transitionSpec = {
            val sourceAnimation = tween<IntOffset>(
                LYRICS_TRANSITION_DURATION_MS, easing = FastOutSlowInEasing,
            )
            val enter = fadeIn(tween(LYRICS_TRANSITION_DURATION_MS)) +
                    slideInVertically(sourceAnimation) { it / 20 }
            val exit = fadeOut(tween(LYRICS_TRANSITION_DURATION_MS / 2)) +
                    slideOutVertically(sourceAnimation) { -it / 32 }
            enter togetherWith exit
        },
    ) { state ->
        if (state.lyrics != null) LyricsPanel(
            timelineState = timelineState,
            isPlaying = isPlaying,
            onSeek = onSeek,
            modifier = modifier.fillMaxSize(),
            lyrics = state.lyrics,
            timingIndex = state.timingIndex,
            offsetMs = offsetMs,
            userScrollEnabled = userScrollEnabled,
            chromeCollapsed = chromeCollapsed,
            onChromeInteraction = onChromeInteraction,
            onViewportMotionChange = onViewportMotionChange,
            onScrollStateChanged = onScrollStateChanged,
            active = active && state.lyrics === lyrics,
            viewportHeightPx = viewportHeightPx,
        ) else Box(
            modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            DesktopChromeVisibility(showEmptyMessage || isLoading) {
                when {
                    isLoading -> LoadingIndicator(
                        modifier = Modifier.size(40.dp),
                        color = playerItemContentColor,
                    )
                    !loadError.isNullOrBlank() -> Text(
                        text = loadError,
                        style = typography.bodyLarge,
                        color = colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                    else -> Text(
                        "No Lyrics",
                        style = typography.headlineSmall,
                        color = colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}

/** Keep lyrics and queue below the shared header while their scenes fill the hero. */
private fun Modifier.coverPageViewport(
    geometry: PlayerHeroGeometry,
    chromeCollapseProgress: State<Float>,
): Modifier = layout { measurable, constraints ->
    val height = geometry.maxCoverHeightPx.coerceIn(0, constraints.maxHeight)
    val page = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(constraints.maxWidth, constraints.maxHeight) {
        page.placeRelative(0, geometry.topBarHeightPx)
    }
}.graphicsLayer {
    clip = true
    shape = PlayerViewportShape(geometry.coverHeightPx(chromeCollapseProgress.value))
}

@Composable
private fun CoverArtworkFrame(
    viewportWidth: Dp,
    geometry: PlayerHeroGeometry,
    desktop: Boolean,
    content: @Composable () -> Unit,
) {
    val artworkGeometry = checkNotNull(LocalSongPlayerArtwork.current)
    Layout(modifier = Modifier.fillMaxSize(), content = content) { measurables, constraints ->
        val bounds = songCoverBounds(
            minOf(viewportWidth.roundToPx(), constraints.maxWidth),
            constraints.maxHeight,
            geometry.coverHeightPx(0f),
            desktop = desktop,
        )
        val side = bounds.width.roundToInt()
        val artwork = measurables.single().measure(Constraints.fixed(side, side))
        layout(constraints.maxWidth, constraints.maxHeight) {
            artwork.placeRelativeWithLayer(0, 0) {
                alpha = if (bounds.width < 64.dp.toPx()) 0f else 1f
                translationX = bounds.left
                translationY = bounds.top + artworkGeometry.desktopCoverOffsetY()
                clip = true
                shape = RoundedCornerShape(minOf(8.dp.toPx(), bounds.width / 12f).toDp())
            }
        }
    }
}

@Composable
fun TopBar(
    playingFromSource: QueueSource?,
    playingFromFallback: String? = null,
    modifier: Modifier = Modifier,
    extensionId: String? = null,
    queueVisible: Boolean = false,
    queueCount: Int = 0,
    queueSummary: String = "",
    queueActionsEnabled: Boolean = true,
    onClearQueue: () -> Unit = {},
    onPlayingFromClick: (() -> Unit)? = null,
) {
    Row(
        modifier.padding(horizontal = 8.dp).padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(4.dp))
        PlayerCollapseButton()
        Spacer(Modifier.width(8.dp))
        Crossfade(
            targetState = queueVisible,
            modifier = Modifier.weight(1f),
            animationSpec = tween(LYRICS_MODE_TRANSITION_DURATION_MS),
            label = "Player top bar",
        ) { showQueueHeader ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (showQueueHeader) {
                        QueueHeaderText("Queue ($queueCount)", queueSummary)
                    } else {
                        PlayingFromHeaderText(
                            source = playingFromSource,
                            fallbackTitle = playingFromFallback,
                            onPlayingFromClick = onPlayingFromClick,
                        )
                    }
                }
                if (showQueueHeader) {
                    val actionInteraction = remember { MutableInteractionSource() }
                    IconButton(
                        onClick = onClearQueue,
                        enabled = queueVisible && queueActionsEnabled,
                        modifier = Modifier.size(44.dp),
                        shape = animatedButtonShape(actionInteraction),
                        interactionSource = actionInteraction,
                    ) {
                        Icon(painterResource(Res.drawable.ic_playlist_remove), "Clear queue")
                    }
                } else {
                    ExtensionBadgeButton(
                        extensionId = extensionId,
                        modifier = Modifier.size(44.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayingFromHeaderText(
    source: QueueSource?,
    fallbackTitle: String?,
    onPlayingFromClick: (() -> Unit)?,
) {
    val sourceIcon = queueSourceIcon(source)
    val sourceKindDescription = source?.headerLabel
        ?.removePrefix("Playing from")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    val titleText = source?.title?.takeIf { it.isNotBlank() }
        ?: fallbackTitle?.takeIf { it.isNotBlank() }
        ?: "Queue"
    val clickModifier = if (onPlayingFromClick != null) {
        Modifier.clickable(onClick = onPlayingFromClick)
    } else {
        Modifier
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .then(clickModifier)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val mergedStyle = LocalTextStyle.current.merge(typography.labelLarge)
        Text(
            "Playing from",
            color = playerItemContentColor.copy(0.66f),
            fontWeight = FontWeight.Normal,
            style = mergedStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        ) {
            Icon(
                painter = painterResource(sourceIcon),
                contentDescription = sourceKindDescription,
                tint = playerItemContentColor.copy(alpha = 0.78f),
                modifier = Modifier.size(16.dp),
            )
            FadedMarqueeBox(
                resetKey = titleText,
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Text(
                    titleText,
                    fontWeight = FontWeight.Bold,
                    style = mergedStyle,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
internal fun PlayerCollapseButton(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
) {
    val playerSheet = LocalPlayerSheet.current
    PlayerCornerButton(
        icon = Res.drawable.ic_keyboard_arrow_down,
        description = "Minimize Player",
        onClick = { playerSheet?.collapse() },
        modifier = modifier,
        enabled = enabled,
        colors = colors,
    )
}

@Composable
internal fun PlayerFullscreenButton(
    control: WindowFullscreenControl,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val fullscreen = control.isFullscreen.value
    PlayerCornerButton(
        icon = if (fullscreen) Res.drawable.ic_close_fullscreen else Res.drawable.ic_open_in_full,
        description = if (fullscreen) "Exit fullscreen" else "Enter fullscreen",
        onClick = control.toggle,
        modifier = modifier,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(contentColor = playerItemContentColor),
    )
}

@Composable
private fun PlayerCornerButton(
    icon: DrawableResource,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    colors: IconButtonColors,
) {
    val interaction = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        modifier = modifier.width(32.dp),
        enabled = enabled,
        colors = colors,
        shape = animatedButtonShape(interaction),
        interactionSource = interaction,
    ) {
        Icon(painterResource(icon), description)
    }
}

@Composable
internal fun QueueHeaderText(
    title: String,
    summary: String,
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
) {
    Column(modifier, horizontalAlignment = horizontalAlignment) {
        Text(title, style = typography.titleMedium)
        Text(
            summary,
            color = playerItemContentColor.copy(alpha = 0.66f),
            style = typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ExtensionBadgeButton(
    extensionId: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val extensionComponent = LocalExtensionComponent.current
    val playerSheet = LocalPlayerSheet.current
    val backStack = LocalMainBackStack.current
    val extension = extensionId?.let(extensionComponent::get) ?: extensionComponent.selectedContentExtension
    val interaction = remember { MutableInteractionSource() }
    IconButton(
        onClick = {
            val targetId = extension?.id ?: return@IconButton
            playerSheet?.collapse()
            val stack = backStack ?: return@IconButton
            stack.navigateFrom(
                sourceKey = stack.lastOrNull(),
                target = ExtensionDetail(targetId),
                isSameDestination = ::isSameAppDestination,
            )
        },
        enabled = enabled && extension != null,
        modifier = modifier,
        shape = animatedButtonShape(interaction),
        interactionSource = interaction,
    ) {
        if (extension != null) {
            ExtensionIcon(
                extension = extension,
                modifier = Modifier.padding(8.dp).fillMaxSize().clip(Circle.toShape()),
                fallbackIconSize = 16.dp,
            )
        } else {
            Icon(
                painter = painterResource(Res.drawable.ic_extension),
                contentDescription = "Extension",
                tint = playerItemContentColor,
            )
        }
    }
}

/** One bar switches between lyrics, queue actions, and the scrolled playback controls. */
internal data class LyricsPillDisplay(val lyricsVisible: Boolean, val chromeCollapsed: Boolean)

@Composable
internal fun SongPlayerBar(
    modifier: Modifier = Modifier,
    session: PlayerSession,
    index: Int = 0,
    scrollProgress: (() -> Float)? = null,
    showBackToCover: Boolean = false,
    selectedLyrics: LyricsSelectionItem? = null,
    lyricsOffsetMs: Long = 0L,
    pillDisplay: LyricsPillDisplay,
    pillSelectionProgress: State<Float>,
    lyricsSelectorActive: Boolean = false,
    queueVisible: Boolean = false,
    desktop: Boolean = false,
    opensLyricsSelector: Boolean = pillDisplay.lyricsVisible,
    onLyricsPillClick: () -> Unit = {},
    onLyricsPillBoundsChanged: (LayoutCoordinates) -> Unit = {},
    onQueueButtonClick: () -> Unit = {},
    onBackToCover: () -> Unit = {},
    onInfoClick: () -> Unit = {},
    onTimerClick: (() -> Unit)? = null,
) {
    val currentScrollProgress by rememberUpdatedState(scrollProgress)
    val playbackBarVisible by remember {
        derivedStateOf { (currentScrollProgress?.invoke() ?: 0f) > 0.4f }
    }
    val snackbarHostState = LocalSnackbarHostState.current
    val hostOpenSleepTimer = LocalOpenSleepTimer.current
    var showLocalSleepTimer by remember { mutableStateOf(false) }
    val openSleepTimer: () -> Unit = {
        val action = onTimerClick ?: hostOpenSleepTimer
        if (action != null) action() else showLocalSleepTimer = true
    }
    val timelineState = session.timelineForOrNull(index)
    val ticker: @Composable () -> Unit = {
        if (timelineState != null) {
            LyricsPill(
                timelineState = timelineState,
                isPlaying = session.isPlaying,
                display = pillDisplay,
                selectionProgress = pillSelectionProgress,
                selectedLyrics = selectedLyrics,
                lyricsOffsetMs = lyricsOffsetMs,
                lyricsSelectorActive = lyricsSelectorActive,
                shape = RoundedCornerShape(
                    if (desktop) PlayerButtonGroupInnerCornerRadius else playerBottomBarControlSize / 2f,
                ),
                opensLyricsSelector = opensLyricsSelector,
                interactive = !queueVisible,
                onLyricsPillClick = onLyricsPillClick,
                onLyricsPillBoundsChanged = onLyricsPillBoundsChanged,
            )
        }
    }
    Box(
        Modifier.fillMaxWidth()
            .playerTickerAnchor(index)
            .then(modifier)
            .then(if (desktop) Modifier else Modifier.padding(8.dp))
    ) {
        if (desktop) {
            Box(Modifier.fillMaxWidth().height(playerBottomBarControlSize)) { ticker() }
            return@Box
        }
        // Each fade spans 60% of the scroll transition, overlapping from 40% to 60%.
        Box(
            if (scrollProgress != null)
                Modifier.playerScrollFade { 1f - scrollProgress() / 0.6f }
            else Modifier
        ) {
            val leftChecked = !queueVisible && showBackToCover
            val onLeftClick: () -> Unit = {
                when {
                    queueVisible -> session.showQueueEditNotImplementedSnackbar(snackbarHostState)
                    showBackToCover -> onBackToCover()
                    else -> onInfoClick()
                }
            }
            Row(
                Modifier.fillMaxWidth().height(playerBottomBarControlSize),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PlayerBarSideButton(
                    checked = leftChecked,
                    shapeChecked = queueVisible || showBackToCover,
                    playerShape = Circle,
                    queueShape = Circle,
                    alternateCheckedShape = MaterialShapes.Pill,
                    useAlternateCheckedShape = queueVisible,
                    icon = when {
                        queueVisible -> Res.drawable.ic_edit
                        showBackToCover -> Res.drawable.ic_back
                        else -> Res.drawable.ic_info
                    },
                    description = when {
                        queueVisible -> "Edit"
                        showBackToCover -> "Back to cover"
                        else -> "Show information"
                    },
                    pressedContainerColor = colorScheme.secondary,
                    pressedContentColor = colorScheme.onSecondary,
                    onClick = onLeftClick,
                )
                Crossfade(
                    targetState = queueVisible,
                    modifier = Modifier.weight(1f).height(playerBottomBarControlSize),
                    animationSpec = tween(LYRICS_MODE_TRANSITION_DURATION_MS),
                    label = "Player bar center",
                ) { showQueueActions ->
                    if (showQueueActions) {
                        QueueActionButtons(
                            repeatMode = session.repeatMode,
                            shuffle = session.shuffleEnabled,
                            timerActive = session.isSleepTimerActive,
                            onShuffle = { session.setShuffle(!session.shuffleEnabled) },
                            onRepeat = { session.repeatMode = session.repeatMode.next() },
                            onTimer = openSleepTimer,
                            interactive = queueVisible,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        ticker()
                    }
                }
                PlayerBarSideButton(
                    checked = queueVisible,
                    shapeChecked = queueVisible,
                    playerShape = Circle,
                    queueShape = Circle,
                    icon = if (queueVisible) Res.drawable.ic_back else Res.drawable.ic_playlist_play,
                    description = if (queueVisible) "Close queue" else "Show queue",
                    pressedContainerColor = colorScheme.secondary,
                    pressedContentColor = colorScheme.onSecondary,
                    onClick = onQueueButtonClick,
                )
            }
        }
        if (scrollProgress != null) {
            Box(Modifier.playerScrollFade { (scrollProgress() - 0.4f) / 0.6f }
                .then(if (playbackBarVisible) Modifier else Modifier.clearAndSetSemantics {})) {
                PlayerBarPlaybackContent(session, index, active = playbackBarVisible)
            }
        }
    }
    if (showLocalSleepTimer) {
        SleepTimerBottomSheet(
            session = session,
            onDismiss = { showLocalSleepTimer = false },
        )
    }
}

@Composable
internal fun DesktopKineticBackButton(
    visible: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val effects = motionScheme.fastEffectsSpec<Float>()
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(effects),
        exit = fadeOut(effects),
    ) {
        PlayerBarSideButton(
            checked = true,
            shapeChecked = true,
            playerShape = Circle,
            queueShape = Circle,
            icon = Res.drawable.ic_back,
            description = "Back to cover",
            pressedContainerColor = colorScheme.secondary,
            pressedContentColor = colorScheme.onSecondary,
            enabled = enabled && visible,
            onClick = onClick,
        )
    }
}

/** Both edge controls keep their shape animation and interaction source across player modes. */
@Composable
private fun PlayerBarSideButton(
    checked: Boolean,
    shapeChecked: Boolean,
    playerShape: RoundedPolygon,
    queueShape: RoundedPolygon,
    alternateCheckedShape: RoundedPolygon? = null,
    useAlternateCheckedShape: Boolean = false,
    icon: DrawableResource,
    description: String,
    pressedContainerColor: Color,
    pressedContentColor: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    TransparentIconButton(
        checked = checked,
        onClick = onClick,
        enabled = enabled,
        shape = animatedPolygonIconShape(
            shape = playerShape,
            pressedShape = MaterialShapes.Square,
            checkedShape = queueShape,
            alternateCheckedShape = alternateCheckedShape,
            useAlternateCheckedShape = useAlternateCheckedShape,
            checked = shapeChecked,
            interactionSource = interactionSource,
        ),
        interactionSource = interactionSource,
        contentColor = playerItemContentColor,
        pressedContainerColor = pressedContainerColor,
        pressedContentColor = pressedContentColor,
    ) {
        SwitchingIcon(icon, description)
    }
}

@Composable
private fun LyricsPill(
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    display: LyricsPillDisplay,
    selectionProgress: State<Float>,
    selectedLyrics: LyricsSelectionItem?,
    lyricsOffsetMs: Long = 0L,
    lyricsSelectorActive: Boolean,
    shape: Shape,
    opensLyricsSelector: Boolean,
    interactive: Boolean,
    onLyricsPillClick: () -> Unit,
    onLyricsPillBoundsChanged: (LayoutCoordinates) -> Unit,
) {
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { onLyricsPillBoundsChanged(it) }
            .graphicsLayer { alpha = if (lyricsSelectorActive) 0f else 1f }
            .clip(shape)
            .background(
                color = playerItemContentColor.copy(0.1f),
                shape = shape,
            )
            .clickable(
                enabled = interactive,
                onClickLabel = if (opensLyricsSelector) "Select lyrics source" else "Show lyrics",
                onClick = onLyricsPillClick,
            )
    ) {
        LyricsPillContent(
            timelineState = timelineState,
            isPlaying = isPlaying,
            selectedLyrics = selectedLyrics,
            lyricsOffsetMs = lyricsOffsetMs,
            display = display,
            selectionProgress = selectionProgress,
            tickerActive = interactive && !lyricsSelectorActive,
        )
    }
}

/** The bar and its moving overlay render the same ticker/source presentation. */
@Composable
internal fun LyricsPillContent(
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    selectedLyrics: LyricsSelectionItem?,
    lyricsOffsetMs: Long = 0L,
    display: LyricsPillDisplay,
    selectionProgress: State<Float>,
    tickerActive: Boolean,
) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - selectionProgress.value }) {
            if (selectedLyrics != null)
                LyricsTicker(
                    lyrics = selectedLyrics.lyrics,
                    timingIndex = selectedLyrics.timingIndex,
                    offsetMs = lyricsOffsetMs,
                    timelineState = timelineState,
                    isPlaying = isPlaying,
                    active = tickerActive && !display.lyricsVisible,
                )
            else NoLyricsTicker()
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = selectionProgress.value }) {
            Crossfade(
                targetState = selectedLyrics,
                animationSpec = tween(LYRICS_TRANSITION_DURATION_MS),
            ) { selection ->
                LyricsSelectionPillContent(
                    selectedLyrics = selection,
                    chromeCollapsed = display.chromeCollapsed,
                )
            }
        }
    }
}

@Composable
private fun PlayerHeroCoverPage(
    @Suppress("ModifierParameter") heroFade: Modifier,
    @Suppress("ModifierParameter") transformModifier: Modifier,
    geometry: PlayerHeroGeometry,
    timelineGeometry: ExpandedTimelineGeometry,
    chromeCollapseProgress: State<Float>,
    viewportWidth: Dp,
    landscape: Boolean,
    desktop: Boolean,
    artwork: SongPlayerArtworkGeometry,
    onCoverClick: (() -> Unit)?,
    timelineContent: @Composable (ExpandedTimelineGeometry, Boolean, Boolean, () -> Float) -> Unit,
) {
    Box(
        heroFade.fillMaxSize()
            .then(
                if (desktop) Modifier
                else Modifier.coverPageViewport(geometry, chromeCollapseProgress)
            )
            .then(if (landscape) Modifier.clipToBounds() else Modifier),
        contentAlignment = if (landscape) Alignment.Center else Alignment.TopStart,
    ) {
        if (landscape) {
            Box(transformModifier.verticalScroll(rememberScrollState())) {
                timelineContent(timelineGeometry, false, false) { 0f }
            }
            return@Box
        }
        CoverArtworkFrame(viewportWidth, geometry, desktop) {
            val coverClickModifier = if (!desktop && !landscape && onCoverClick != null) {
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onCoverClick,
                )
            } else {
                Modifier
            }
            Box(Modifier.fillMaxSize().then(coverClickModifier)) {
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer { alpha = artwork.coverGhostAlpha() }
                        .background(playerItemContentColor.copy(alpha = 0.25f))
                )
            }
        }
    }
}

@Composable
internal fun KineticMediaBackgroundLayer(
    background: ActivePlayerBackground.Custom,
    playerEngine: PlayerEngine?,
    isCurrentItem: Boolean,
    isPlaying: Boolean,
    expandedForVideo: Boolean,
    modifier: Modifier = Modifier,
) {
    when (val bgMedia = background.media) {
        is BackgroundMedia.Video -> {
            if (isCurrentItem && expandedForVideo) {
                LoopingBackgroundVideoSurface(
                    engine = playerEngine,
                    url = bgMedia.url,
                    headers = bgMedia.headers,
                    playing = isPlaying,
                    modifier = modifier,
                )
            }
        }

        is BackgroundMedia.Image -> {
            EchoImageSource(
                source = bgMedia.source,
                contentDescription = null,
                extensionPackageId = background.providerPackageId,
                contentScale = ContentScale.Crop,
                modifier = modifier,
            )
        }

        is BackgroundMedia.Shader, null -> Unit
    }
}

@Composable
private fun PlayerHeroKineticPage(
    media: PlayableMedia?,
    timelineState: PlayerTimelineState,
    motionLyricsTiming: MotionLyricsTiming,
    lyricsOffsetMs: Long,
    kineticState: KineticShapesState?,
    kineticMediaBackground: ActivePlayerBackground.Custom?,
    playerEngine: PlayerEngine?,
    isPlaying: Boolean,
    isCurrentItem: Boolean,
    presentation: PlayerPresentationState,
    geometry: PlayerHeroGeometry,
    chromeCollapseProgress: State<Float>,
    chromeOffset: State<Int>,
    @Suppress("ModifierParameter") transformModifier: Modifier,
    shaderMode: Boolean,
    sheet: BetterSheet?,
    heroOpacity: () -> Float,
    pageOpacity: () -> Float,
    pageActive: Boolean,
    immersiveContentActive: Boolean,
    showKineticShapes: Boolean,
    showKineticLyrics: Boolean,
    landscape: Boolean,
    desktop: Boolean,
    landscapeKineticOpacity: MutableState<(() -> Float)?>?,
    interactionSource: MutableInteractionSource,
    onChromeClick: () -> Unit,
) {
    if (landscapeKineticOpacity != null) {
        val currentOpacity = rememberUpdatedState(pageOpacity)
        DisposableEffect(landscapeKineticOpacity) {
            val animatedOpacity = { currentOpacity.value() }
            landscapeKineticOpacity.value = animatedOpacity
            onDispose {
                if (landscapeKineticOpacity.value === animatedOpacity) {
                    landscapeKineticOpacity.value = null
                }
            }
        }
    }
    if (desktop) return
    val fadeColor = playerItemBackgroundColor
    val opacity: (() -> Float)? = if (shaderMode) {
        { pageOpacity() * heroOpacity() * (sheet?.expandedControlsAlpha?.value ?: 0f) }
    } else null
    val expandedForVideo by remember(sheet) {
        derivedStateOf { (sheet?.progressState?.value ?: 1f) > 0.05f }
    }

    fun Modifier.edgeFade(
        blendMode: BlendMode = BlendMode.SrcOver,
        layerAlpha: (() -> Float)? = opacity,
    ): Modifier = lyricsEdgeFade(
        topFadeHeight = FullLyricsTopFadeHeight,
        bottomFadeHeight = FullLyricsBottomFadeHeight,
        bottomFadeExtensionPx = { geometry.visibleChromeHeightPx(chromeCollapseProgress.value) },
        backgroundColor = fadeColor,
        layerBlendMode = blendMode,
        layerAlpha = layerAlpha,
    )

    val contentFade = if (landscape) Modifier else Modifier.edgeFade()
    val placement =
        if (shaderMode) Modifier.offset { IntOffset(0, chromeOffset.value) }
        else transformModifier
    Box(
        Modifier.fillMaxSize()
            .then(
                if (landscape) Modifier.coverPageViewport(geometry, chromeCollapseProgress)
                else Modifier
            )
            .then(placement).clipToBounds()
            .then(if (shaderMode) Modifier else contentFade)
            .clickable(
                enabled = !landscape && showKineticShapes && !presentation.pageBackGestureActive,
                interactionSource = interactionSource,
                indication = null,
                onClick = onChromeClick,
            )
    ) {
        if (!landscape && kineticMediaBackground != null) {
            KineticMediaBackgroundLayer(
                background = kineticMediaBackground,
                playerEngine = playerEngine,
                isCurrentItem = isCurrentItem,
                isPlaying = isPlaying,
                expandedForVideo = expandedForVideo,
                modifier = Modifier.fillMaxSize()
                    .then(if (shaderMode) contentFade else Modifier),
            )
        }
        val positionMs = rememberMotionLyricsPosition(
            timelineState,
            active = pageActive && immersiveContentActive,
            offsetMs = lyricsOffsetMs,
        )
        // Dynamically follow player chrome collapse so more of the video/image/shapes is revealed.
        if (kineticState != null) {
            val shapesOpacity = rememberKineticShapesOpacity(motionLyricsTiming, positionMs)
            KineticShapesBackground(
                artworkKey = media?.artworkUri.orEmpty(),
                state = kineticState,
                active = pageActive && immersiveContentActive,
                modifier = if (shaderMode) Modifier.edgeFade(
                    kineticShaderBlendMode(LocalIsDarkTheme.current),
                    layerAlpha = { (opacity?.invoke() ?: 1f) * shapesOpacity.value },
                ) else Modifier.graphicsLayer { alpha = shapesOpacity.value },
            )
        }
        if (showKineticLyrics) {
            PlayerHeroKineticLyrics(
                timing = motionLyricsTiming,
                positionMs = positionMs,
                geometry = geometry,
                chromeCollapseProgress = chromeCollapseProgress,
                landscape = landscape,
                shaderMode = shaderMode,
                sheet = sheet,
                pageOpacity = pageOpacity,
                modifier = Modifier.fillMaxSize().then(if (shaderMode) contentFade else Modifier),
            )
        }
    }
}

@Composable
private fun PlayerHeroKineticLyrics(
    timing: MotionLyricsTiming,
    positionMs: State<Long>,
    geometry: PlayerHeroGeometry,
    chromeCollapseProgress: State<Float>,
    landscape: Boolean,
    shaderMode: Boolean,
    sheet: BetterSheet?,
    pageOpacity: () -> Float,
    modifier: Modifier = Modifier,
) {
    MotionLyrics(
        timing = timing,
        positionMs = positionMs,
        modifier = modifier
            .graphicsLayer {
                if (landscape) {
                    val controlsAlpha =
                        if (shaderMode) sheet?.currentExpandedControlsAlpha() ?: 1f else 1f
                    alpha = pageOpacity() * controlsAlpha
                }
                translationY = -geometry.kineticLyricsBottomInsetPx(
                    chromeCollapseProgress.value
                ) / 2f
            }.padding(24.dp),
    )
}

@Composable
private fun PlayerHeroQueuePage(
    @Suppress("ModifierParameter") heroFade: Modifier,
    @Suppress("ModifierParameter") transformModifier: Modifier,
    geometry: PlayerHeroGeometry,
    chromeCollapseProgress: State<Float>,
    queueContent: @Composable (Boolean) -> Unit,
) {
    Box(heroFade.fillMaxSize().coverPageViewport(geometry, chromeCollapseProgress)) {
        Box(
            transformModifier.fillMaxSize().layout { measurable, constraints ->
                val height = (geometry.coverHeightPx(1f) - 12.dp.toPx()).toInt()
                    .coerceIn(0, constraints.maxHeight)
                val content = measurable.measure(
                    constraints.copy(minHeight = height, maxHeight = height)
                )
                layout(constraints.maxWidth, constraints.maxHeight) {
                    content.placeRelative(0, 0)
                }
            }
        ) { queueContent(false) }
    }
}

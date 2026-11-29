package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.PlaybackError
import dev.brahmkshatriya.echo.app.playback.PlayerBeatPlayback
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.platform.rememberDeviceMotion
import dev.brahmkshatriya.echo.app.playback.ProvidePlaybackSession
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.BetterSheetScaffold
import dev.brahmkshatriya.echo.app.ui.components.blurFadePagerTransition
import dev.brahmkshatriya.echo.app.ui.components.paddingMask
import dev.brahmkshatriya.echo.app.ui.components.redrawOnReveal
import dev.brahmkshatriya.echo.app.platform.fluidShaderSupported
import dev.brahmkshatriya.echo.app.ui.player.artwork.MaxPlayerArtworkSize
import dev.brahmkshatriya.echo.app.ui.player.artwork.PlayerArtworkHost
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerPillTransition
import dev.brahmkshatriya.echo.app.ui.player.components.rememberPlayerPillTransition
import dev.brahmkshatriya.echo.app.ui.theme.LocalSongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach

val LocalPlayerPadding = compositionLocalOf { PaddingValues.Zero }
val LocalPlayerSheet = staticCompositionLocalOf<BetterSheet?> { null }
val LocalInitialPlayerSheetValue = staticCompositionLocalOf { SheetValue.PartiallyExpanded }

val LocalPlayerPagerState = staticCompositionLocalOf<PagerState?> { null }
val LocalPlayerSkipNavigator = staticCompositionLocalOf<PlayerSkipNavigator?> { null }
internal val LocalPlayerQueueContent =
    staticCompositionLocalOf<@Composable (Boolean, Boolean, Boolean) -> Unit> {
        error("Player navigation must provide the inline queue")
    }
val LocalPlayerQueueTransition =
    staticCompositionLocalOf<PlayerPillTransition> {
        error("Player navigation must provide the queue transition")
    }

internal const val CollapsedPlayerPageSnapThreshold = 0.25f

@Composable
private fun ProvidePlayerNavigation(
    controls: PlayerSession,
    pagerState: PagerState,
    queueListState: LazyListState,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val skipNavigator =
        remember(pagerState, controls) { PlayerSkipNavigator(pagerState, controls, scope) }
    val queueTransition = rememberPlayerPillTransition("queue")
    val presentation = LocalPlayerPresentation.current
    val queueTrackPosition = remember(presentation, queueListState) { QueueTrackPosition() }
    LaunchedEffect(presentation.mode) {
        if (presentation.mode != PlayerPresentationMode.Queue) queueTrackPosition.reset()
    }
    // Keep scrolling and track positioning shared, while each song scene owns its composition.
    // Moving one queue composition between precomposed pager pages can lose its slot state.
    val queueContent: @Composable (Boolean, Boolean, Boolean) -> Unit = remember(
        controls, skipNavigator, presentation, queueListState
    ) {
        { interactive, preparePosition, editable ->
            QueuePage(
                controls = controls,
                currentEntryId = controls.currentEntryId,
                onBack = presentation::closeQueue,
                onEntrySelected = skipNavigator::selectEntry,
                interactive = interactive,
                embedded = true,
                preparePosition = preparePosition,
                editable = editable,
                trackPosition = queueTrackPosition,
                listState = queueListState,
            )
        }
    }
    CompositionLocalProvider(
        LocalPlayerQueueContent provides queueContent,
        LocalPlayerPagerState provides pagerState,
        LocalPlayerSkipNavigator provides skipNavigator,
        LocalPlayerQueueTransition provides queueTransition,
        content = content,
    )
}

@Composable
fun Modifier.applyPlayerTranslation(): Modifier =
    LocalPlayerSheet.current?.let { applyPlayerTranslation(it) } ?: this

internal fun Modifier.applyPlayerTranslation(playerSheet: BetterSheet): Modifier =
    offset {
        val translation = (playerSheet.offsetState.value - playerSheet.midPointState.intValue)
            .coerceAtMost(0f)
        IntOffset(0, translation.roundToInt())
    }

internal fun Modifier.reserveSystemGestureEdges(
    leftInsetPx: Int,
    rightInsetPx: Int,
    edgeTouchActive: MutableState<Boolean>,
): Modifier =
    pointerInput(leftInsetPx, rightInsetPx, edgeTouchActive) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val fromLeftEdge = leftInsetPx > 0 && down.position.x <= leftInsetPx
            val fromRightEdge = rightInsetPx > 0 && down.position.x >= size.width - rightInsetPx
            if (!fromLeftEdge && !fromRightEdge) return@awaitEachGesture

            edgeTouchActive.value = true
            var claimedForSystemBack = false
            var otherDirection = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break

                    if (!claimedForSystemBack && !otherDirection) {
                        val delta = change.position - down.position
                        val movingInward =
                            (fromLeftEdge && delta.x > 0f) || (fromRightEdge && delta.x < 0f)
                        val slop = viewConfiguration.touchSlop
                        if (movingInward && abs(delta.x) > slop / 2f && abs(delta.x) >= abs(delta.y)) {
                            claimedForSystemBack = true
                        } else if (abs(delta.y) > slop || (abs(delta.x) > slop && !movingInward)) {
                            otherDirection = true
                        }
                    }
                    if (claimedForSystemBack) event.changes.forEach { it.consume() }
                }
            } finally {
                edgeTouchActive.value = false
            }
        }
    }

@Composable
fun PlayerBottomSheet(
    controls: PlayerSession,
    betterSheet: BetterSheet,
    startPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
    queueListState: LazyListState = rememberLazyListState(),
    onViewError: (PlaybackError) -> Unit,
    content: @Composable () -> Unit,
) {
    val safePadding = WindowInsets.safeDrawing.asPaddingValues()
    val actualBottomPadding =
        safePadding.calculateBottomPadding() + bottomPadding + MiniPlayerBottomGap
    val bodyBackgroundColor = MaterialTheme.colorScheme.surfaceContainer

    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val startPadding = startPadding + safePadding.calculateStartPadding(layoutDirection)
    val endPadding = safePadding.calculateEndPadding(layoutDirection)
    val systemGestureInsets = WindowInsets.systemGestures
    val leftSystemGestureInset = systemGestureInsets.getLeft(density, layoutDirection)
    val rightSystemGestureInset = systemGestureInsets.getRight(density, layoutDirection)
    val snackbarAnchors = remember { dev.brahmkshatriya.echo.app.ui.errors.PlayerSnackbarAnchors() }
    val presentation = rememberPlayerPresentationState()
    val windowVisible = playerWindowVisible()
    val theme = LocalSongItemTheme.current.value
    val expanded by remember(betterSheet) {
        derivedStateOf { betterSheet.progressState.value > 0f }
    }
    val playerVisible by remember(betterSheet) {
        derivedStateOf { betterSheet.progressState.value > -1f }
    }
    val audioVisualsActive =
        windowVisible && playerVisible && controls.currentMedia?.kind == MediaKind.Audio &&
                ((theme == SongItemTheme.Shader && fluidShaderSupported) ||
                        (expanded && presentation.mode == PlayerPresentationMode.Kinetic &&
                            LocalKineticShapesEnabled.current.value))
    val motionEffectsEnabled = LocalMotionEffects.current.enabled
    val motion = rememberDeviceMotion(audioVisualsActive && motionEffectsEnabled)
    val fftInterpolation = LocalFftInterpolation.current
    val currentEntryId = controls.currentEntryId
    val beat = remember(controls, currentEntryId) { mutableStateOf<PlayerBeatPlayback?>(null) }
    LaunchedEffect(beat, audioVisualsActive, fftInterpolation) {
        if (!audioVisualsActive) return@LaunchedEffect
        beat.value = PlayerBeatPlayback(this, controls, currentEntryId) { fftInterpolation.value }
        try {
            awaitCancellation()
        } finally {
            beat.value = null
        }
    }
    CompositionLocalProvider(
        LocalPlayerMotion provides motion,
        LocalPlayerBeat provides beat,
        LocalPlayerVisualsActive provides (windowVisible && playerVisible),
        dev.brahmkshatriya.echo.app.ui.errors.LocalPlayerSnackbarAnchors provides snackbarAnchors,
        LocalPlayerPresentation provides presentation,
        LocalPlayerSheet provides betterSheet,
        LocalPlayerPadding provides
                remember(startPadding, endPadding, bottomPadding) {
                    PaddingValues(start = startPadding, end = endPadding, bottom = bottomPadding)
                },
    ) {
        val pagerState = rememberPagerState(0, pageCount = { controls.playbackOrder.size })
        val expandedPagerFling = PagerDefaults.flingBehavior(pagerState)
        val collapsedPagerFling = PagerDefaults.flingBehavior(
            pagerState,
            snapPositionalThreshold = CollapsedPlayerPageSnapThreshold,
        )
        val sheetState = betterSheet.sheetState
        val dismissalAlpha = remember(betterSheet) {
            derivedStateOf { 1f + betterSheet.progressState.value.coerceIn(-1f, 0f) }
        }
        val backgroundContentVisible by remember(betterSheet) {
            derivedStateOf {
                betterSheet.progressState.value < 1f
            }
        }
        val hasQueue = controls.hasQueue
        val queueGeneration = controls.queueGeneration
        // Queue mutations own visibility. Keep this animation at the player root
        // so navigation and replacing compact content cannot cancel it.
        LaunchedEffect(sheetState, controls, hasQueue, queueGeneration) {
            if (!hasQueue) sheetState.hide()
            else if (sheetState.targetValue == SheetValue.Hidden) sheetState.show()
        }
        LaunchedEffect(sheetState, controls, hasQueue, queueGeneration) {
            if (!hasQueue) return@LaunchedEffect
            // A restored queue can still be at the Hidden anchor while its
            // reveal starts. Only a subsequent dismissal should empty it.
            snapshotFlow { sheetState.targetValue != SheetValue.Hidden }.first { it }
            try {
                snapshotFlow {
                    val hidden = sheetState.currentValue == SheetValue.Hidden
                    val dismissed = hidden && sheetState.targetValue == SheetValue.Hidden
                    val gain = when {
                        dismissed -> 0f
                        hidden -> 1f
                        else -> dismissalAlpha.value
                    }
                    gain to dismissed
                }
                    .onEach { (gain, _) -> controls.engine.setDismissalGain(gain) }
                    .first { (_, dismissed) -> dismissed }
                if (
                    controls.queueGeneration == queueGeneration &&
                    sheetState.currentValue == SheetValue.Hidden &&
                    sheetState.targetValue == SheetValue.Hidden
                )
                    controls.clearQueue()
            } finally {
                controls.engine.setDismissalGain(1f)
            }
        }
        val pageScrolledToTop = remember { mutableStateMapOf<Int, Boolean>() }
        LaunchedEffect(controls.queueGeneration) {
            snackbarAnchors.clear()
            pageScrolledToTop.clear()
        }
        val interactionLocked by remember(presentation) {
            derivedStateOf {
                presentation.isInteractionLocked
            }
        }
        val sheetDragAllowed by remember(presentation, sheetState) {
            derivedStateOf {
                !presentation.isInteractionLocked ||
                        sheetState.currentValue != SheetValue.Expanded || sheetState.offset > 0f
            }
        }
        val backGestureActive by remember {
            derivedStateOf {
                betterSheet.backGestureActive.value || betterSheet.backProgressState.floatValue > 0f ||
                        presentation.pageBackGestureActive
            }
        }
        val edgeTouchActive = remember { mutableStateOf(false) }
        val pagerUserScrollEnabled by remember {
            derivedStateOf {
                !interactionLocked &&
                        !backGestureActive &&
                        !edgeTouchActive.value &&
                        pageScrolledToTop[controls.entryIdAt(pagerState.currentPage)] != false
            }
        }

        LaunchedEffect(pagerState, betterSheet, presentation) {
            snapshotFlow { backGestureActive }
                .distinctUntilChanged()
                .filter { it }
                .collectLatest {
                    if (pagerState.isScrollInProgress || pagerState.currentPageOffsetFraction != 0f) {
                        val page = pagerState.settledPage
                        pagerState.stopScroll(MutatePriority.PreventUserInput)
                        pagerState.scrollToPage(page)
                    }
                }
        }

        val modifier =
            Modifier.graphicsLayer {
                val backProgress = betterSheet.backProgressState.floatValue
                val scale = 1 - 0.15f * backProgress
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
        ProvidePlaybackSession(controls, pagerState) {
            Box(Modifier.fillMaxSize()) {
                BetterSheetScaffold(
                    sheetContent = {
                        BoxWithConstraints(
                            Modifier.fillMaxSize().graphicsLayer {
                                alpha = dismissalAlpha.value
                                val backProgress = betterSheet.backProgressState.floatValue
                                val scale = 1f - 0.15f * backProgress
                                scaleX = scale
                                scaleY = scale
                                transformOrigin = TransformOrigin(0.5f, 1f)
                            }
                        ) {
                            val queueViewport =
                                Size(
                                    constraints.maxWidth.toFloat(),
                                    constraints.maxHeight.toFloat(),
                                )
                            val playerViewport =
                                IntSize(constraints.maxWidth, constraints.maxHeight)
                            if (controls.hasQueue)
                                ProvidePlayerNavigation(controls, pagerState, queueListState) {
                                    val queueTransition = LocalPlayerQueueTransition.current
                                    val skipNavigator = LocalPlayerSkipNavigator.current
                                    ProvidePlayerPresentation(controls, playerViewport) { desktopInput ->
                                        Box(Modifier.fillMaxSize()) {
                                            HorizontalPager(
                                                pagerState,
                                                Modifier.fillMaxSize()
                                                    .reserveSystemGestureEdges(
                                                        leftInsetPx = leftSystemGestureInset,
                                                        rightInsetPx = rightSystemGestureInset,
                                                        edgeTouchActive = edgeTouchActive,
                                                    ).then(desktopInput),
                                                userScrollEnabled = pagerUserScrollEnabled,
                                                flingBehavior = if (sheetState.currentValue == SheetValue.PartiallyExpanded)
                                                    collapsedPagerFling else expandedPagerFling,
                                                key = { controls.entryIdAt(it) },
                                            ) { page ->
                                                val entryId = controls.entryIdAt(page)
                                                val pageVisible by
                                                remember(pagerState, entryId) {
                                                    derivedStateOf {
                                                        pagerState.layoutInfo.visiblePagesInfo
                                                            .any { it.key == entryId }
                                                    }
                                                }
                                                val effectProgress = {
                                                    if (
                                                        betterSheet.backProgressState.floatValue >
                                                        0f
                                                    )
                                                        0f
                                                    else
                                                        betterSheet.progressState.value.coerceIn(
                                                            0f,
                                                            1f,
                                                        )
                                                }
                                                Box(
                                                    Modifier.fillMaxSize()
                                                        // Focus within a transformed page must not
                                                        // navigate the horizontal song pager.
                                                        .blockDescendantBringIntoView()
                                                        .blurFadePagerTransition(
                                                            pagerState,
                                                            page,
                                                            effectProgress,
                                                        )
                                                        .animatedSkipEntrance(
                                                            skipNavigator,
                                                            entryId,
                                                            effectProgress,
                                                        )
                                                        .redrawOnReveal(pageVisible)
                                                ) {
                                                    MediaPlayerPage(
                                                        session = controls,
                                                        i = entryId,
                                                        viewport = playerViewport,
                                                        onScrolledToTopChanged = { scrolledToTop ->
                                                            pageScrolledToTop[entryId] =
                                                                scrolledToTop
                                                        },
                                                    )
                                                }
                                            }
                                            if (queueTransition.open || queueTransition.mounted)
                                                PlayerArtworkHost(
                                                    artworkModel =
                                                        controls.currentMedia?.artworkUri,
                                                    artworkMaxSize = MaxPlayerArtworkSize.dp,
                                                    coloredBackground = false,
                                                ) {
                                                    SharedPlayerQueueOverlay(
                                                        session = controls,
                                                        transition = queueTransition,
                                                        viewport = queueViewport,
                                                        currentEntryId = currentEntryId,
                                                        onEntrySelected = { entryId ->
                                                            skipNavigator?.selectEntry(entryId)
                                                        },
                                                    )
                                                }
                                        }
                                    }
                                }
                        }
                    },
                    bottomPadding = actualBottomPadding,
                    betterSheet = betterSheet,
                    sheetShape = RectangleShape,
                    snackBarHost = {},
                    sheetShadowElevation = 0.dp,
                    sheetContainerColor = Color.Unspecified,
                    sheetMaxWidth = Dp.Unspecified,
                    // Retained queue/overlay state must not lock the collapsed player.
                    sheetSwipeEnabled = controls.hasQueue && sheetDragAllowed,
                    containerColor = Color.Unspecified,
                    content = {
                        Box(
                            Modifier.paddingMask(backgroundColor = bodyBackgroundColor)
                                .then(modifier).applyPlayerTranslation()
                                .then(if (backgroundContentVisible) Modifier else Modifier.clearAndSetSemantics {})
                        ) {
                            content()
                        }
                    },
                )
                dev.brahmkshatriya.echo.app.ui.errors.PlaybackErrors(
                    controls,
                    betterSheet,
                    snackbarAnchors,
                    startPadding,
                    endPadding,
                    bottomPadding,
                    onViewError,
                )
            }
        }
    }
}

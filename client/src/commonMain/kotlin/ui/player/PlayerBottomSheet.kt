package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.PlayerBeatPlayback
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.platform.rememberDeviceMotion
import dev.brahmkshatriya.echo.app.playback.ProvidePlaybackSession
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.BetterSheetScaffold
import dev.brahmkshatriya.echo.app.ui.components.ContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.components.LocalContentOverlayHost
import dev.brahmkshatriya.echo.app.ui.components.blurFadePagerTransition
import dev.brahmkshatriya.echo.app.ui.components.redrawOnReveal
import dev.brahmkshatriya.echo.app.platform.ProvideFluidGpuContext
import dev.brahmkshatriya.echo.app.platform.fluidShaderSupported
import dev.brahmkshatriya.echo.app.ui.components.LocalBackgroundContentVisible
import dev.brahmkshatriya.echo.app.ui.errors.ErrorDetailsRequest
import dev.brahmkshatriya.echo.app.ui.errors.LocalPlayerSnackbarAnchors
import dev.brahmkshatriya.echo.app.ui.errors.PlaybackErrors
import dev.brahmkshatriya.echo.app.ui.errors.PlayerSnackbarAnchors
import dev.brahmkshatriya.echo.app.ui.player.artwork.MAX_PLAYER_ARTWORK_SIZE
import dev.brahmkshatriya.echo.app.ui.player.artwork.PlayerArtworkHost
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerAudioSettingsSheetHost
import dev.brahmkshatriya.echo.app.ui.player.components.PlayerPillTransition
import dev.brahmkshatriya.echo.app.ui.player.components.SleepTimerBottomSheet
import dev.brahmkshatriya.echo.app.ui.player.components.rememberPlayerPillTransition
import dev.brahmkshatriya.echo.app.ui.theme.LocalSongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import kotlin.math.abs
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach

val LocalPlayerPadding = compositionLocalOf { PaddingValues.Zero }
val LocalPlayerSheet = staticCompositionLocalOf<BetterSheet?> { null }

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
internal val LocalOpenSleepTimer = staticCompositionLocalOf<(() -> Unit)?> { null }

internal const val COLLAPSED_PLAYER_PAGE_SNAP_THRESHOLD = 0.25f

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
    val openSleepTimer = remember(presentation) { { presentation.sleepTimerOpen = true } }
    CompositionLocalProvider(
        LocalPlayerQueueContent provides queueContent,
        LocalPlayerPagerState provides pagerState,
        LocalPlayerSkipNavigator provides skipNavigator,
        LocalPlayerQueueTransition provides queueTransition,
        LocalOpenSleepTimer provides openSleepTimer,
        content = content,
    )
}

@Composable
fun Modifier.applyPlayerTranslation(): Modifier =
    LocalPlayerSheet.current?.let { applyPlayerTranslation(it) } ?: this

internal fun Modifier.applyPlayerTranslation(playerSheet: BetterSheet): Modifier =
    graphicsLayer {
        translationY = (playerSheet.currentOffset() - playerSheet.midPointState.intValue)
            .coerceAtMost(0f)
    }

internal fun Modifier.reserveSystemGestureEdges(
    leftInsetPx: Int,
    rightInsetPx: Int,
    edgeTouchActive: MutableState<Boolean>,
): Modifier = pointerInput(leftInsetPx, rightInsetPx, edgeTouchActive) {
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
                    val inward = (fromLeftEdge && delta.x > 0f) || (fromRightEdge && delta.x < 0f)
                    val slop = viewConfiguration.touchSlop
                    if (inward && abs(delta.x) > slop / 2f && abs(delta.x) >= abs(delta.y)) {
                        claimedForSystemBack = true
                    } else if (abs(delta.y) > slop || (abs(delta.x) > slop && !inward)) {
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
    presentation: PlayerPresentationState = rememberPlayerPresentationState(),
    startPaddingState: State<Dp> = remember { mutableStateOf(0.dp) },
    bottomPaddingState: State<Dp> = remember { mutableStateOf(0.dp) },
    queueListState: LazyListState = rememberLazyListState(),
    overlayHost: ContentOverlayHost? = null,
    onViewError: (ErrorDetailsRequest) -> Unit,
    content: @Composable () -> Unit,
) {
    val safePadding = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val actualBottomPadding by remember(safePadding, bottomPaddingState) {
        derivedStateOf {
            safePadding.calculateBottomPadding() + bottomPaddingState.value + MiniPlayerBottomGap
        }
    }

    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val safeStartPadding = safePadding.calculateStartPadding(layoutDirection)
    val endPadding = safePadding.calculateEndPadding(layoutDirection)
    val playerPadding = remember(startPaddingState, bottomPaddingState, safeStartPadding, endPadding) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) =
                if (layoutDirection == LayoutDirection.Ltr) startPaddingState.value + safeStartPadding else endPadding

            override fun calculateTopPadding() = 0.dp

            override fun calculateRightPadding(layoutDirection: LayoutDirection) =
                if (layoutDirection == LayoutDirection.Rtl) startPaddingState.value + safeStartPadding else endPadding

            override fun calculateBottomPadding() = bottomPaddingState.value
        }
    }
    val systemGestureInsets = WindowInsets.systemGestures
    val leftSystemGestureInset = systemGestureInsets.getLeft(density, layoutDirection)
    val rightSystemGestureInset = systemGestureInsets.getRight(density, layoutDirection)
    val snackbarAnchors = remember { PlayerSnackbarAnchors() }
    val windowVisible = playerWindowVisible()
    val theme = LocalSongItemTheme.current.value
    val abstractShapesEnabled = LocalKineticShapesEnabled.current.value
    val shaderMode = theme == SongItemTheme.Shader
    val effectiveShaderVisuals = shaderMode || presentation.currentSongHasCustomShader
    val effectiveAbstractShapes =
        if (presentation.currentSongHasCustomBackground) presentation.currentSongShowAbstractShapes
        else abstractShapesEnabled
    val prevAbstractShapes = remember { mutableStateOf(abstractShapesEnabled) }
    val prevShaderMode = remember { mutableStateOf(shaderMode) }
    LaunchedEffect(abstractShapesEnabled, shaderMode) {
        val settingChanged = abstractShapesEnabled != prevAbstractShapes.value || shaderMode != prevShaderMode.value
        prevAbstractShapes.value = abstractShapesEnabled
        prevShaderMode.value = shaderMode
        if (
            settingChanged &&
            !effectiveAbstractShapes &&
            !effectiveShaderVisuals &&
            !presentation.currentSongHasCustomBackground &&
            !(presentation.currentSongHasSelectedLyrics && presentation.currentSongShowKineticLyrics)
        ) {
            presentation.closeKinetic()
        }
    }
    val playerVisible by remember(betterSheet) {
        derivedStateOf { betterSheet.progressState.value > -1f }
    }
    val playerExpandedForVisuals by remember(betterSheet) {
        derivedStateOf { betterSheet.progressState.value > 0.05f }
    }
    val currentMediaKind = controls.currentMedia?.kind
    val audioVisualsActive by remember(
        windowVisible,
        playerVisible,
        playerExpandedForVisuals,
        currentMediaKind,
        effectiveShaderVisuals,
        effectiveAbstractShapes,
        presentation,
    ) {
        derivedStateOf {
            windowVisible && playerVisible && currentMediaKind == MediaKind.Audio &&
                ((effectiveShaderVisuals && fluidShaderSupported) ||
                    (presentation.mode == PlayerPresentationMode.Kinetic &&
                        effectiveAbstractShapes &&
                        playerExpandedForVisuals))
        }
    }
    // Keep the analyzer attached across pause/resume and miniplayer collapse while visuals are
    // active so GStreamer's downstream audio buffer stays timed and beat reactivity resumes
    // immediately on play instead of waiting 1-2s for the pipeline buffer to drain.
    val audioAnalyzerNeeded = audioVisualsActive
    val motionEffectsEnabled = LocalMotionEffects.current.enabled
    val motion = rememberDeviceMotion(audioVisualsActive && motionEffectsEnabled)
    val currentEntryId = controls.currentEntryId
    DisposableEffect(controls, audioAnalyzerNeeded) {
        controls.engine.setAudioAnalyzerActive(audioAnalyzerNeeded)
        onDispose {
            controls.engine.setAudioAnalyzerActive(false)
        }
    }
    val beat = remember(controls, currentEntryId) { mutableStateOf<PlayerBeatPlayback?>(null) }
    LaunchedEffect(beat, audioAnalyzerNeeded) {
        if (!audioAnalyzerNeeded) return@LaunchedEffect
        beat.value = PlayerBeatPlayback(this, controls, currentEntryId) { true }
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
        LocalPlayerSnackbarAnchors provides snackbarAnchors,
        LocalPlayerPresentation provides presentation,
        LocalPlayerSheet provides betterSheet,
        LocalPlayerPadding provides playerPadding,
    ) {
        PlayerBottomSheetScaffoldHost(
            controls = controls,
            betterSheet = betterSheet,
            theme = theme,
            currentEntryId = currentEntryId,
            actualBottomPadding = actualBottomPadding,
            safeStartPadding = safeStartPadding,
            endPadding = endPadding,
            leftSystemGestureInset = leftSystemGestureInset,
            rightSystemGestureInset = rightSystemGestureInset,
            startPaddingState = startPaddingState,
            bottomPaddingState = bottomPaddingState,
            queueListState = queueListState,
            overlayHost = overlayHost,
            snackbarAnchors = snackbarAnchors,
            presentation = presentation,
            windowVisible = windowVisible,
            highPrecisionTimeline = playerExpandedForVisuals,
            onViewError = onViewError,
            content = content,
        )
    }
}

@Composable
private fun PlayerBottomSheetScaffoldHost(
    controls: PlayerSession,
    betterSheet: BetterSheet,
    theme: SongItemTheme,
    currentEntryId: Int,
    actualBottomPadding: Dp,
    safeStartPadding: Dp,
    endPadding: Dp,
    leftSystemGestureInset: Int,
    rightSystemGestureInset: Int,
    startPaddingState: State<Dp>,
    bottomPaddingState: State<Dp>,
    queueListState: LazyListState,
    overlayHost: ContentOverlayHost?,
    snackbarAnchors: PlayerSnackbarAnchors,
    presentation: PlayerPresentationState,
    windowVisible: Boolean,
    highPrecisionTimeline: Boolean,
    onViewError: (ErrorDetailsRequest) -> Unit,
    content: @Composable () -> Unit,
) {
    val pagerState = rememberPagerState(0, pageCount = { controls.playbackOrder.size })
    val expandedPagerFling = PagerDefaults.flingBehavior(pagerState)
    val collapsedPagerFling = PagerDefaults.flingBehavior(
        pagerState,
        snapPositionalThreshold = COLLAPSED_PLAYER_PAGE_SNAP_THRESHOLD,
    )
    val sheetState = betterSheet.sheetState
    val dismissalAlpha = remember(betterSheet) {
        derivedStateOf { 1f + betterSheet.progressState.value.coerceIn(-1f, 0f) }
    }
    PlayerSheetVisibilityEffects(
        controls = controls,
        betterSheet = betterSheet,
        dismissalAlpha = dismissalAlpha,
    )
    val pageScrolledToTop = remember { mutableStateMapOf<Int, Boolean>() }
    LaunchedEffect(controls.hasQueue) {
        if (!controls.hasQueue) {
            presentation.sleepTimerOpen = false
            presentation.openAudioSettingsTab = null
        }
    }
    LaunchedEffect(controls.queueGeneration) {
        snackbarAnchors.clear()
        pageScrolledToTop.clear()
    }
    val sheetDragAllowed by remember(presentation, sheetState) {
        derivedStateOf {
            !presentation.isInteractionLocked ||
                sheetState.currentValue != SheetValue.Expanded ||
                sheetState.offset > 0f
        }
    }
    val backGestureActiveState = remember(betterSheet, presentation) {
        derivedStateOf {
            betterSheet.backGestureActive.value ||
                betterSheet.backProgressState.floatValue > 0f ||
                presentation.pageBackGestureActive
        }
    }
    val edgeTouchActive = remember { mutableStateOf(false) }
    val pagerUserScrollEnabled by remember(
        controls,
        pagerState,
        presentation,
        backGestureActiveState,
        edgeTouchActive,
        pageScrolledToTop,
    ) {
        derivedStateOf {
            !presentation.isInteractionLocked &&
                !backGestureActiveState.value &&
                !edgeTouchActive.value &&
                pageScrolledToTop[controls.entryIdAt(pagerState.currentPage)] != false
        }
    }
    LaunchedEffect(controls, pagerState, backGestureActiveState) {
        snapshotFlow { backGestureActiveState.value }
            .distinctUntilChanged()
            .filter { it }
            .collectLatest {
                if (pagerState.isScrollInProgress || pagerState.currentPageOffsetFraction != 0f) {
                    val page = controls.indexOfEntry(controls.currentEntryId)
                        .takeIf { it in 0 until pagerState.pageCount }
                        ?: pagerState.settledPage
                    pagerState.stopScroll(MutatePriority.PreventUserInput)
                    pagerState.scrollToPage(page)
                }
            }
    }

    val backgroundScaleModifier = Modifier.graphicsLayer {
        val backProgress = betterSheet.backProgressState.floatValue
        val scale = 1 - 0.15f * backProgress
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin(0.5f, 1f)
    }
    val flingBehavior = if (sheetState.currentValue == SheetValue.PartiallyExpanded) {
        collapsedPagerFling
    } else {
        expandedPagerFling
    }
    val sheetContentSlot: @Composable () -> Unit = {
        PlayerSheetContent(
            controls = controls,
            betterSheet = betterSheet,
            pagerState = pagerState,
            queueListState = queueListState,
            theme = theme,
            currentEntryId = currentEntryId,
            leftSystemGestureInset = leftSystemGestureInset,
            rightSystemGestureInset = rightSystemGestureInset,
            edgeTouchActive = edgeTouchActive,
            pagerUserScrollEnabled = pagerUserScrollEnabled,
            flingBehavior = flingBehavior,
            pageScrolledToTop = pageScrolledToTop,
            presentation = presentation,
        )
    }
    val backgroundContentSlot: @Composable (PaddingValues) -> Unit = {
        PlayerBackgroundContent(
            betterSheet = betterSheet,
            overlayHost = overlayHost,
            windowVisible = windowVisible,
            modifier = backgroundScaleModifier,
            content = content,
        )
    }
    ProvidePlaybackSession(
        session = controls,
        pagerState = pagerState,
        highPrecisionTimeline = highPrecisionTimeline,
    ) {
        ProvideFluidGpuContext { gpuContextModifier ->
            Box(Modifier.fillMaxSize().then(gpuContextModifier)) {
                BetterSheetScaffold(
                    sheetContent = sheetContentSlot,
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
                    content = backgroundContentSlot,
                )
                PlayerErrorsOverlay(
                    controls = controls,
                    betterSheet = betterSheet,
                    snackbarAnchors = snackbarAnchors,
                    startPaddingState = startPaddingState,
                    safeStartPadding = safeStartPadding,
                    endPadding = endPadding,
                    bottomPaddingState = bottomPaddingState,
                    onViewError = onViewError,
                )
            }
        }
    }
}

@Composable
private fun PlayerSheetVisibilityEffects(
    controls: PlayerSession,
    betterSheet: BetterSheet,
    dismissalAlpha: State<Float>,
) {
    val sheetState = betterSheet.sheetState
    val hasQueue = controls.hasQueue
    val queueGeneration = controls.queueGeneration
    val expandPlayerRequests = controls.expandPlayerRequests
    // Queue mutations own visibility. Keep this animation at the player root
    // so navigation and replacing compact content cannot cancel it.
    LaunchedEffect(sheetState, controls, hasQueue, queueGeneration, expandPlayerRequests) {
        if (!hasQueue) {
            sheetState.hide()
        } else if (controls.consumeExpandPlayerRequest()) {
            val isExpanded = sheetState.currentValue == SheetValue.Expanded &&
                sheetState.targetValue == SheetValue.Expanded
            if (!isExpanded) {
                betterSheet.cancelAnimation()
                sheetState.expand()
            }
        } else if (sheetState.targetValue == SheetValue.Hidden) {
            sheetState.show()
        }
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
                .onEach { [gain, _] -> controls.engine.setDismissalGain(gain) }
                .first { [_, dismissed] -> dismissed }
            val stillDismissed = controls.queueGeneration == queueGeneration &&
                sheetState.currentValue == SheetValue.Hidden &&
                sheetState.targetValue == SheetValue.Hidden
            if (stillDismissed) controls.clearQueue()
        } finally {
            controls.engine.setDismissalGain(1f)
        }
    }
}

@Composable
private fun PlayerSheetContent(
    controls: PlayerSession,
    betterSheet: BetterSheet,
    pagerState: PagerState,
    queueListState: LazyListState,
    theme: SongItemTheme,
    currentEntryId: Int,
    leftSystemGestureInset: Int,
    rightSystemGestureInset: Int,
    edgeTouchActive: MutableState<Boolean>,
    pagerUserScrollEnabled: Boolean,
    flingBehavior: TargetedFlingBehavior,
    pageScrolledToTop: MutableMap<Int, Boolean>,
    presentation: PlayerPresentationState,
) {
    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = betterSheet.currentDismissalAlpha()
            val backProgress = betterSheet.backProgressState.floatValue
            val scale = 1f - 0.15f * backProgress
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0.5f, 1f)
        },
    ) {
        val queueViewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val playerViewport = IntSize(constraints.maxWidth, constraints.maxHeight)
        if (!controls.hasQueue) return@BoxWithConstraints
        ProvidePlayerNavigation(controls, pagerState, queueListState) {
            PlayerPagerViewport(
                controls = controls,
                betterSheet = betterSheet,
                pagerState = pagerState,
                theme = theme,
                currentEntryId = currentEntryId,
                playerViewport = playerViewport,
                queueViewport = queueViewport,
                leftSystemGestureInset = leftSystemGestureInset,
                rightSystemGestureInset = rightSystemGestureInset,
                edgeTouchActive = edgeTouchActive,
                pagerUserScrollEnabled = pagerUserScrollEnabled,
                flingBehavior = flingBehavior,
                pageScrolledToTop = pageScrolledToTop,
                presentation = presentation,
            )
        }
    }
}

@Composable
private fun PlayerPagerViewport(
    controls: PlayerSession,
    betterSheet: BetterSheet,
    pagerState: PagerState,
    theme: SongItemTheme,
    currentEntryId: Int,
    playerViewport: IntSize,
    queueViewport: Size,
    leftSystemGestureInset: Int,
    rightSystemGestureInset: Int,
    edgeTouchActive: MutableState<Boolean>,
    pagerUserScrollEnabled: Boolean,
    flingBehavior: TargetedFlingBehavior,
    pageScrolledToTop: MutableMap<Int, Boolean>,
    presentation: PlayerPresentationState,
) {
    val queueTransition = LocalPlayerQueueTransition.current
    val skipNavigator = LocalPlayerSkipNavigator.current
    var manualSwipeBlurActive by remember(pagerState) { mutableStateOf(false) }
    LaunchedEffect(pagerState) {
        pagerState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                manualSwipeBlurActive = true
            }
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress || pagerState.currentPageOffsetFraction != 0f }
            .collect { moving ->
                if (!moving) manualSwipeBlurActive = false
            }
    }
    ProvidePlayerPresentation(controls, playerViewport) { desktopInput ->
        Box(Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
                    .trackManualHorizontalScroll(pagerState) { manualSwipeBlurActive = true }
                    .reserveSystemGestureEdges(
                        leftInsetPx = leftSystemGestureInset,
                        rightInsetPx = rightSystemGestureInset,
                        edgeTouchActive = edgeTouchActive,
                    )
                    .then(desktopInput),
                userScrollEnabled = pagerUserScrollEnabled,
                flingBehavior = flingBehavior,
                key = { page ->
                    val entryId = controls.entryIdAt(page)
                    if (entryId >= 0) entryId else -1 - page
                },
            ) { page ->
                PlayerPagerPage(
                    controls = controls,
                    betterSheet = betterSheet,
                    pagerState = pagerState,
                    manualSwipeBlurActive = manualSwipeBlurActive,
                    page = page,
                    playerViewport = playerViewport,
                    pageScrolledToTop = pageScrolledToTop,
                )
            }
            if (queueTransition.open || queueTransition.mounted) {
                PlayerArtworkHost(
                    artworkModel = controls.currentMedia?.artworkUri,
                    artworkMaxSize = MAX_PLAYER_ARTWORK_SIZE.dp,
                    themeMode = theme,
                    coloredBackground = false,
                ) {
                    SharedPlayerQueueOverlay(
                        session = controls,
                        transition = queueTransition,
                        viewport = queueViewport,
                        currentEntryId = currentEntryId,
                        onEntrySelected = { entryId -> skipNavigator?.selectEntry(entryId) },
                    )
                }
            }
            if (presentation.sleepTimerOpen) {
                PlayerArtworkHost(
                    artworkModel = controls.currentMedia?.artworkUri,
                    artworkMaxSize = MAX_PLAYER_ARTWORK_SIZE.dp,
                    themeMode = theme,
                    coloredBackground = false,
                ) {
                    SleepTimerBottomSheet(
                        session = controls,
                        onDismiss = { presentation.sleepTimerOpen = false },
                    )
                }
            }
            if (presentation.openAudioSettingsTab != null) {
                val activeBgController = presentation.currentTrackBackgroundController
                val sheetThemeMode = activeBgController?.effectiveThemeMode ?: theme
                PlayerArtworkHost(
                    artworkModel = controls.currentMedia?.artworkUri,
                    artworkMaxSize = MAX_PLAYER_ARTWORK_SIZE.dp,
                    themeMode = sheetThemeMode,
                    coloredBackground = false,
                ) {
                    PlayerAudioSettingsSheetHost(
                        session = controls,
                        presentation = presentation,
                        backgroundController = activeBgController,
                    )
                }
            }
        }
    }
}

private fun Modifier.trackManualHorizontalScroll(
    key: Any,
    onHorizontalScroll: () -> Unit,
): Modifier = pointerInput(key) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type != PointerEventType.Scroll) continue
            val dx = event.changes.firstOrNull()?.scrollDelta?.x ?: 0f
            if (dx != 0f) onHorizontalScroll()
        }
    }
}

@Composable
private fun PlayerPagerPage(
    controls: PlayerSession,
    betterSheet: BetterSheet,
    pagerState: PagerState,
    manualSwipeBlurActive: Boolean,
    page: Int,
    playerViewport: IntSize,
    pageScrolledToTop: MutableMap<Int, Boolean>,
) {
    val entryId = controls.entryIdAt(page)
    val pageVisible by remember(pagerState, entryId) {
        derivedStateOf {
            pagerState.layoutInfo.visiblePagesInfo.any { it.key == entryId }
        }
    }
    val blurProgress = {
        if (!manualSwipeBlurActive || betterSheet.backProgressState.floatValue > 0f) 0f
        else betterSheet.currentExpansionProgress()
    }
    Box(
        Modifier.fillMaxSize()
            // Focus within a transformed page must not navigate the horizontal song pager.
            .blockDescendantBringIntoView()
            .blurFadePagerTransition(pagerState, page, blurProgress)
            .redrawOnReveal(pageVisible),
    ) {
        MediaPlayerPage(
            session = controls,
            i = entryId,
            viewport = playerViewport,
            onScrolledToTopChanged = { scrolledToTop -> pageScrolledToTop[entryId] = scrolledToTop },
        )
    }
}

@Composable
private fun PlayerBackgroundContent(
    betterSheet: BetterSheet,
    overlayHost: ContentOverlayHost?,
    windowVisible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val backgroundContentVisible by remember(betterSheet) {
        derivedStateOf {
            betterSheet.progressState.value < 1f
        }
    }
    val fallbackOverlayHost = remember { ContentOverlayHost() }
    val activeOverlayHost = overlayHost ?: fallbackOverlayHost
    val renderLocalOverlay = overlayHost == null
    Box(
        Modifier.fillMaxSize()
            .drawWithContent {
                if (
                    betterSheet.progressState.value < 1f ||
                    betterSheet.backProgressState.floatValue > 0f
                ) {
                    drawContent()
                }
            }
            .then(modifier)
            .applyPlayerTranslation()
            .then(if (backgroundContentVisible) Modifier else Modifier.clearAndSetSemantics {})
            .then(
                if (renderLocalOverlay) {
                    Modifier.onGloballyPositioned { fallbackOverlayHost.rootCoords = it }
                } else {
                    Modifier
                },
            ),
    ) {
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                LocalContentOverlayHost provides activeOverlayHost,
                LocalBackgroundContentVisible provides backgroundContentVisible,
                LocalPlayerVisualsActive provides (windowVisible && backgroundContentVisible),
            ) {
                content()
            }
        }
        if (renderLocalOverlay) {
            fallbackOverlayHost.Content()
        }
    }
}

@Composable
private fun PlayerErrorsOverlay(
    controls: PlayerSession,
    betterSheet: BetterSheet,
    snackbarAnchors: PlayerSnackbarAnchors,
    startPaddingState: State<Dp>,
    safeStartPadding: Dp,
    endPadding: Dp,
    bottomPaddingState: State<Dp>,
    onViewError: (ErrorDetailsRequest) -> Unit,
) {
    PlaybackErrors(
        controls,
        betterSheet,
        snackbarAnchors,
        { startPaddingState.value + safeStartPadding },
        endPadding,
        { bottomPaddingState.value },
        onViewError,
    )
}

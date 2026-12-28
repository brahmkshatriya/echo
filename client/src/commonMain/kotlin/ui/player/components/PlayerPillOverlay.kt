package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.graphics.shapes.RoundedPolygon
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val SHAPE_CHANGE_END = 0.5f

class PlayerPillTransition(openState: MutableState<Boolean>) {
    var open by openState
        private set

    var mounted by mutableStateOf(openState.value)
    var restoring by mutableStateOf(openState.value)
    var source by mutableStateOf<Rect?>(null)
        private set

    // Rotation can settle bottom-bar placement over multiple layout passes.
    private var trackingRestoredAnchor = openState.value
    var backGestureActive by mutableStateOf(false)

    val backProgress = Animatable(0f)
    val center = Animatable(Offset.Zero, Offset.VectorConverter)
    val size = Animatable(Size.Zero, Size.VectorConverter)
    val radius = Animatable(0f)
    val reveal = Animatable(if (openState.value) 1f else 0f)
    val contentScale = Animatable(if (openState.value) 1f else 0.66f)

    fun openFrom(bounds: Rect) {
        trackingRestoredAnchor = false
        source = bounds
        open = true
    }

    fun updateAnchor(bounds: Rect) {
        if ((trackingRestoredAnchor || open || mounted) && source != bounds) source = bounds
    }

    fun close() {
        trackingRestoredAnchor = false
        open = false
    }

    fun finishExit() {
        mounted = false
        source = null
    }
}

@Composable
fun rememberPlayerPillTransition(key: String): PlayerPillTransition {
    val savedOpen = rememberSaveable(key) { mutableStateOf(false) }
    return remember(key, savedOpen) { PlayerPillTransition(savedOpen) }
}

/** Reusable animation wrapper. Each caller provides its own real page and pill content. */
@Composable
fun PlayerPillOverlay(
    transition: PlayerPillTransition,
    viewport: Size,
    isCurrentPage: Boolean,
    pillColor: Color,
    collapsedCornerRadius: Dp? = null,
    collapsedPolygon: RoundedPolygon? = null,
    openInfo: NavigationEventInfo,
    closedInfo: NavigationEventInfo,
    currentSource: (() -> Rect?)? = null,
    pillContent: @Composable () -> Unit,
    pageContent: @Composable (Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val spatial = motionScheme.defaultSpatialSpec<Offset>()
    val sizeSpec = motionScheme.defaultEffectsSpec<Size>()
    val radiusSpec = motionScheme.defaultSpatialSpec<Float>()
    val fadeSpec = motionScheme.defaultSpatialSpec<Float>()
    val scope = rememberCoroutineScope()
    val collapsedRadiusPx = collapsedCornerRadius?.let { with(density) { it.toPx() } }
    val collapsedShape = collapsedPolygon?.toShape()
    // Remember the viewport only while this overlay is mounted. Reopening after
    // a window resize should still animate from the pill, not snap open.
    var previousViewport by remember(transition) { mutableStateOf(viewport) }

    val navigationState =
        rememberNavigationEventState(
            currentInfo = if (transition.open) openInfo else closedInfo,
            backInfo = if (transition.open) listOf(closedInfo) else emptyList(),
        )
    val currentIsCurrentPage by rememberUpdatedState(isCurrentPage)
    val currentAnchorSource by rememberUpdatedState(currentSource)
    LaunchedEffect(navigationState, transition) {
        snapshotFlow {
            when (val state = navigationState.transitionState) {
                NavigationEventTransitionState.Idle -> null
                is NavigationEventTransitionState.InProgress -> state.latestEvent.progress
            }
        }.collectLatest { progress ->
            if (progress != null && currentIsCurrentPage) {
                transition.backGestureActive = true
                transition.backProgress.snapTo(progress.coerceIn(0f, 1f))
            }
        }
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(
            state = navigationState,
            isBackEnabled = isCurrentPage && transition.open && transition.mounted,
            onBackCompleted = {
                transition.close()
                if (transition.backGestureActive) {
                    scope.launch {
                        transition.backProgress.animateTo(0f, fadeSpec)
                        transition.backGestureActive = false
                    }
                }
            },
            onBackCancelled = {
                scope.launch {
                    transition.backProgress.animateTo(0f, fadeSpec)
                    transition.backGestureActive = false
                }
            },
        )
    }

    val viewportChanged = previousViewport != viewport
    // Key on source while awaiting mount so opening before anchor measurement never stalls invisible.
    val pendingOpenSource = if (transition.open && !transition.mounted) transition.source else null
    LaunchedEffect(
        transition,
        transition.open,
        pendingOpenSource,
        viewport,
        collapsedRadiusPx,
        spatial,
        sizeSpec,
        radiusSpec,
        fadeSpec,
    ) {
        if (viewportChanged && transition.open && transition.mounted) {
            transition.snapExpanded(viewport)
            previousViewport = viewport
            transition.restoring = false
            return@LaunchedEffect
        }
        previousViewport = viewport
        val source =
            if (!transition.open) {
                (currentAnchorSource?.invoke() ?: transition.source).also { bounds ->
                    if (bounds != null) transition.updateAnchor(bounds)
                }
            } else {
                transition.source
            }
        if (transition.open) {
            if (transition.restoring) {
                transition.snapExpanded(viewport)
                transition.mounted = true
                transition.restoring = false
            } else if (!transition.mounted) {
                val openBounds = source ?: currentAnchorSource?.invoke() ?: return@LaunchedEffect
                transition.updateAnchor(openBounds)
                transition.mounted = true
                transition.snapCollapsed(openBounds, collapsedRadiusPx)
            }
            coroutineScope {
                launch {
                    transition.center.animateTo(
                        Offset(viewport.width / 2f, viewport.height / 2f),
                        spatial,
                    )
                }
                launch { transition.size.animateTo(viewport, sizeSpec) }
                launch { transition.radius.animateTo(0f, radiusSpec) }
                launch { transition.reveal.animateTo(1f, fadeSpec) }
                launch { transition.contentScale.animateTo(1f, fadeSpec) }
            }
        } else if (transition.mounted) {
            val exitSource =
                source ?: Rect(
                    viewport.width / 2f - 24f,
                    viewport.height - 64f,
                    viewport.width / 2f + 24f,
                    viewport.height - 16f,
                )
            coroutineScope {
                launch { transition.center.animateTo(exitSource.center, spatial) }
                launch { transition.size.animateTo(exitSource.size, sizeSpec) }
                launch {
                    transition.radius.animateTo(
                        collapsedRadiusPx ?: (exitSource.height / 2f),
                        radiusSpec,
                    )
                }
                launch { transition.reveal.animateTo(0f, fadeSpec) }
                launch { transition.contentScale.animateTo(0.66f, fadeSpec) }
            }
            transition.finishExit()
        }
    }

    if (!transition.mounted) return
    // LaunchedEffect runs after composition. Read the new viewport immediately
    // on a resize, rather than drawing one frame at the previous animation
    // bounds and waiting for its snapTo calls.
    val resizeSnap = viewportChanged && transition.open
    val surfaceContainerColor = colorScheme.surfaceContainer
    val showSilhouettes by remember(transition, collapsedShape, resizeSnap) {
        derivedStateOf { collapsedShape != null && !resizeSnap && transition.reveal.value < SHAPE_CHANGE_END }
    }
    val showPill by remember(transition, resizeSnap) {
        derivedStateOf { !resizeSnap && transition.reveal.value < 0.5f }
    }
    val showPage by remember(transition, resizeSnap) {
        derivedStateOf { resizeSnap || transition.reveal.value > 0.5f }
    }
    val showReopenTarget by remember(transition, resizeSnap) {
        derivedStateOf { !transition.open || (!resizeSnap && transition.reveal.value < 0.5f) }
    }

    fun currentProgress(): Float =
        if (resizeSnap) 1f else transition.reveal.value.coerceIn(0f, 1f)

    fun resolveBackgroundColor(progress: Float): Color =
        if (collapsedShape != null) {
            lerp(pillColor, surfaceContainerColor, (progress / SHAPE_CHANGE_END).coerceIn(0f, 1f))
        } else {
            lerp(pillColor, surfaceContainerColor, progress)
        }

    fun resolveCornerRadiusPx(progress: Float): Float =
        if (collapsedShape != null) {
            val pageCornerProgress = ((progress - SHAPE_CHANGE_END) / (1f - SHAPE_CHANGE_END)).coerceIn(0f, 1f)
            with(density) { ((collapsedCornerRadius ?: 12.dp) * (1f - pageCornerProgress)).toPx() }
        } else {
            transition.radius.value.coerceAtLeast(0f)
        }

    val anchorSource = transition.source ?: Rect(0f, 0f, viewport.width, viewport.height)

    Box(
        Modifier.fillMaxSize().zIndex(if (transition.open) 2f else 1f).graphicsLayer {
            val back = if (transition.backGestureActive) {
                transition.backProgress.value.coerceIn(0f, 1f)
            } else {
                0f
            }
            val scale = 1f - 0.1f * back
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin.Center
            shape = RoundedCornerShape(28.dp * back)
            clip = back > 0f
        },
    ) {
        if (transition.backGestureActive && transition.open) {
            Box(Modifier.matchParentSize().background(surfaceContainerColor))
        }
        Box(
            Modifier
                .layout { measurable, _ ->
                    val currentSize = if (resizeSnap) viewport else transition.size.value
                    val currentCenter = if (resizeSnap) {
                        Offset(viewport.width / 2f, viewport.height / 2f)
                    } else {
                        transition.center.value
                    }
                    val widthPx = currentSize.width.roundToInt().coerceAtLeast(1)
                    val heightPx = currentSize.height.roundToInt().coerceAtLeast(1)
                    val placeable = measurable.measure(Constraints.fixed(widthPx, heightPx))
                    val leftPx = (currentCenter.x - currentSize.width / 2f).roundToInt()
                    val topPx = (currentCenter.y - currentSize.height / 2f).roundToInt()
                    layout(widthPx, heightPx) {
                        placeable.place(leftPx, topPx)
                    }
                }
                .graphicsLayer {
                    if (!showSilhouettes) {
                        shape = RoundedCornerShape(resolveCornerRadiusPx(currentProgress()))
                        clip = true
                    } else {
                        clip = false
                    }
                }
                .drawBehind {
                    if (!showSilhouettes) {
                        drawRect(resolveBackgroundColor(currentProgress()))
                    }
                }
                .clickable(interactionSource = null, indication = null) {
                    // Consume background taps without dismissing the expanded page.
                    if (!transition.open) transition.openFrom(anchorSource)
                },
        ) {
            if (showSilhouettes && collapsedShape != null) {
                PlayerPillSilhouetteLayer(
                    collapsedShape = collapsedShape,
                    resizeSnap = resizeSnap,
                    viewport = viewport,
                    transition = transition,
                    currentProgress = { currentProgress() },
                    resolveCornerRadiusPx = { resolveCornerRadiusPx(it) },
                    resolveBackgroundColor = { resolveBackgroundColor(it) },
                )
            }
            if (showPill) {
                val pillWidth = with(density) { anchorSource.width.coerceAtLeast(1f).toDp() }
                val pillHeight = with(density) { anchorSource.height.coerceAtLeast(1f).toDp() }
                val pillLayer = Modifier
                    .align(Alignment.Center)
                    .requiredSize(pillWidth, pillHeight)
                    .graphicsLayer { alpha = (1f - currentProgress() / 0.5f).coerceIn(0f, 1f) }
                Box(pillLayer) { pillContent() }
            }
            if (showPage) {
                val pageWidth = with(density) { viewport.width.coerceAtLeast(1f).toDp() }
                val pageHeight = with(density) { viewport.height.coerceAtLeast(1f).toDp() }
                val pageLayer = Modifier
                    .align(Alignment.Center)
                    .requiredSize(pageWidth, pageHeight)
                    .graphicsLayer {
                        val progress = currentProgress()
                        alpha = ((progress - 0.5f) / 0.5f).coerceIn(0f, 1f)
                        val scale = if (resizeSnap) 1f else transition.contentScale.value
                        scaleX = scale
                        scaleY = scale
                    }
                Box(pageLayer) { pageContent(transition.open) }
            }
        }
        if (showReopenTarget) {
            Box(
                Modifier
                    .offset { IntOffset(anchorSource.left.roundToInt(), anchorSource.top.roundToInt()) }
                    .size(
                        with(density) { anchorSource.width.coerceAtLeast(1f).toDp() },
                        with(density) { anchorSource.height.coerceAtLeast(1f).toDp() },
                    )
                    .clickable(interactionSource = null, indication = null) {
                        if (!transition.open) transition.openFrom(anchorSource)
                    },
            )
        }
    }
}

@Composable
private fun BoxScope.PlayerPillSilhouetteLayer(
    collapsedShape: Shape,
    resizeSnap: Boolean,
    viewport: Size,
    transition: PlayerPillTransition,
    currentProgress: () -> Float,
    resolveCornerRadiusPx: (Float) -> Float,
    resolveBackgroundColor: (Float) -> Color,
) {
    val silhouetteLayout = Modifier.layout { measurable, _ ->
        val currentSize = if (resizeSnap) viewport else transition.size.value
        val diameter = minOf(currentSize.width, currentSize.height).roundToInt().coerceAtLeast(1)
        val placeable = measurable.measure(Constraints.fixed(diameter, diameter))
        layout(diameter, diameter) { placeable.place(0, 0) }
    }
    Box(
        Modifier
            .align(Alignment.Center)
            .then(silhouetteLayout)
            .graphicsLayer {
                val blend = (currentProgress() / SHAPE_CHANGE_END).coerceIn(0f, 1f)
                alpha = 1f - blend
            }
            .clip(collapsedShape)
            .drawBehind { drawRect(resolveBackgroundColor(currentProgress())) },
    )
    Box(
        Modifier
            .matchParentSize()
            .graphicsLayer {
                val progress = currentProgress()
                alpha = (progress / SHAPE_CHANGE_END).coerceIn(0f, 1f)
                shape = RoundedCornerShape(resolveCornerRadiusPx(progress))
                clip = true
            }
            .drawBehind { drawRect(resolveBackgroundColor(currentProgress())) },
    )
}

private suspend fun PlayerPillTransition.snapExpanded(viewport: Size) {
    coroutineScope {
        launch { center.snapTo(Offset(viewport.width / 2f, viewport.height / 2f)) }
        launch { size.snapTo(viewport) }
        launch { radius.snapTo(0f) }
        launch { reveal.snapTo(1f) }
        launch { contentScale.snapTo(1f) }
    }
}

private suspend fun PlayerPillTransition.snapCollapsed(source: Rect, collapsedRadiusPx: Float?) {
    coroutineScope {
        launch { center.snapTo(source.center) }
        launch { size.snapTo(source.size) }
        launch { radius.snapTo(collapsedRadiusPx ?: (source.height / 2f)) }
        launch { reveal.snapTo(0f) }
        launch { contentScale.snapTo(0.66f) }
    }
}

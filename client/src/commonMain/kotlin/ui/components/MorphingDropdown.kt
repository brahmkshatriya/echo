package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val MORPH_STAGGER = 0.25f

private class MorphingDropdownSizeRef {
    var width: Int = 0
    var height: Int = 0
}

private class MorphingDropdownProgress {
    val position: Animatable<Float, AnimationVector1D> = Animatable(0f, visibilityThreshold = 0.0005f)
    val scale: Animatable<Float, AnimationVector1D> = Animatable(0f, visibilityThreshold = 0.0005f)
    val lift: Animatable<Float, AnimationVector1D> = Animatable(0f, visibilityThreshold = 0.001f)
    val crossfade: Animatable<Float, AnimationVector1D> = Animatable(0f, visibilityThreshold = 0.001f)
}

@Composable
internal fun MorphingDropdown(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    collapsedCornerRadius: Dp,
    collapsedContainerColor: Color,
    collapsedBorderColor: Color? = null,
    expandedContainerColor: Color = MenuDefaults.groupStandardContainerColor,
    menuVerticalArrangement: Arrangement.Vertical = Arrangement.Top,
    anchorContent: @Composable (Modifier) -> Unit,
    collapsedOverlayContent: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val overlayHost = LocalContentOverlayHost.current
    val overlayKey = remember { Any() }
    val latestOnExpandedChange by rememberUpdatedState(onExpandedChange)
    var anchorBounds by remember { mutableStateOf<Rect?>(null) }
    val expandedSizeRef = remember { MorphingDropdownSizeRef() }
    val progress = remember { MorphingDropdownProgress() }
    var mounted by remember { mutableStateOf(false) }
    val backTransitionState = remember {
        mutableStateOf<NavigationEventTransitionState>(NavigationEventTransitionState.Idle)
    }

    MorphingDropdownAnimationEffect(
        expanded = expanded,
        hasOverlayHost = overlayHost != null,
        mounted = mounted,
        onMountedChange = { mounted = it },
        progress = progress,
        backTransitionState = backTransitionState,
    )

    val showOverlay = overlayHost != null && anchorBounds != null && (expanded || mounted)

    Box {
        anchorContent(
            Modifier
                .onGloballyPositioned { coords ->
                    val root = overlayHost?.rootCoords
                    if (root != null && root.isAttached && coords.isAttached) {
                        val next = root.localBoundingBoxOf(coords, clipBounds = false)
                        if (anchorBounds != next) anchorBounds = next
                    }
                }
                .graphicsLayer { alpha = if (showOverlay) 0f else 1f },
        )

        if (overlayHost == null) {
            MorphingDropdownFallbackPopup(
                expanded = expanded,
                onDismiss = { latestOnExpandedChange(false) },
                expandedContainerColor = expandedContainerColor,
                menuVerticalArrangement = menuVerticalArrangement,
                content = menuContent,
            )
        } else if (showOverlay) {
            val anchorRect = anchorBounds ?: return@Box
            ContentOverlay(key = overlayKey) {
                MorphingDropdownOverlay(
                    expanded = expanded,
                    onExpandedChange = { latestOnExpandedChange(it) },
                    anchorRect = anchorRect,
                    collapsedCornerRadius = collapsedCornerRadius,
                    collapsedContainerColor = collapsedContainerColor,
                    collapsedBorderColor = collapsedBorderColor,
                    expandedContainerColor = expandedContainerColor,
                    menuVerticalArrangement = menuVerticalArrangement,
                    progress = progress,
                    expandedSizeRef = expandedSizeRef,
                    backTransitionState = backTransitionState,
                    collapsedOverlayContent = collapsedOverlayContent,
                    menuContent = menuContent,
                )
            }
        }
    }
}

@Composable
private fun MorphingDropdownAnimationEffect(
    expanded: Boolean,
    hasOverlayHost: Boolean,
    mounted: Boolean,
    onMountedChange: (Boolean) -> Unit,
    progress: MorphingDropdownProgress,
    backTransitionState: MutableState<NavigationEventTransitionState>,
) {
    val spatialSpec = motionScheme.defaultSpatialSpec<Float>()
    val effectsSpec = motionScheme.defaultEffectsSpec<Float>()

    LaunchedEffect(expanded, hasOverlayHost, spatialSpec, effectsSpec) {
        if (!hasOverlayHost) {
            onMountedChange(false)
            return@LaunchedEffect
        }
        if (expanded) {
            onMountedChange(true)
            snapshotFlow { backTransitionState.value }.collectLatest { transition ->
                applyExpandedTransition(transition, progress, spatialSpec, effectsSpec)
            }
        } else if (mounted) {
            backTransitionState.value = NavigationEventTransitionState.Idle
            animateDropdownClosed(progress, spatialSpec, effectsSpec)
            onMountedChange(false)
        }
    }
}

private suspend fun applyExpandedTransition(
    transition: NavigationEventTransitionState,
    progress: MorphingDropdownProgress,
    spatialSpec: FiniteAnimationSpec<Float>,
    effectsSpec: FiniteAnimationSpec<Float>,
) {
    when (transition) {
        is NavigationEventTransitionState.InProgress -> {
            val back = transition.latestEvent.progress.coerceIn(0f, 1f) * 0.65f
            val scaleAndFade = (1f - back).coerceIn(0f, 1f)
            val posAndLift = (1f - ((back - MORPH_STAGGER) / (1f - MORPH_STAGGER)).coerceIn(0f, 1f))
            progress.scale.snapTo(scaleAndFade)
            progress.crossfade.snapTo(scaleAndFade)
            progress.position.snapTo(posAndLift)
            progress.lift.snapTo(posAndLift)
        }
        NavigationEventTransitionState.Idle -> coroutineScope {
            launch { progress.position.animateTo(1f, spatialSpec) }
            launch { progress.lift.animateTo(1f, effectsSpec) }
            launch {
                if (progress.position.value < MORPH_STAGGER) {
                    snapshotFlow { progress.position.value >= MORPH_STAGGER }.first { it }
                }
                launch { progress.scale.animateTo(1f, spatialSpec) }
                launch { progress.crossfade.animateTo(1f, effectsSpec) }
            }
        }
    }
}

private suspend fun animateDropdownClosed(
    progress: MorphingDropdownProgress,
    spatialSpec: FiniteAnimationSpec<Float>,
    effectsSpec: FiniteAnimationSpec<Float>,
) = coroutineScope {
    launch { progress.scale.animateTo(0f, spatialSpec) }
    launch { progress.crossfade.animateTo(0f, effectsSpec) }
    launch {
        if (progress.scale.value > 1f - MORPH_STAGGER) {
            snapshotFlow { progress.scale.value <= 1f - MORPH_STAGGER }.first { it }
        }
        launch { progress.position.animateTo(0f, spatialSpec) }
        launch { progress.lift.animateTo(0f, effectsSpec) }
    }
}

@Composable
private fun MorphingDropdownFallbackPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    expandedContainerColor: Color,
    menuVerticalArrangement: Arrangement.Vertical,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShape(index = 0, count = 1),
            containerColor = expandedContainerColor,
        ) {
            Column(verticalArrangement = menuVerticalArrangement, content = content)
        }
    }
}

@Composable
private fun MorphingDropdownBackBridge(
    expanded: Boolean,
    onDismiss: () -> Unit,
    backTransitionState: MutableState<NavigationEventTransitionState>,
) {
    if (LocalNavigationEventDispatcherOwner.current == null) return
    val navEventState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = navEventState,
        isBackEnabled = expanded,
        onBackCompleted = onDismiss,
    )
    LaunchedEffect(navEventState) {
        snapshotFlow { navEventState.transitionState }.collect {
            backTransitionState.value = it
        }
    }
    DisposableEffect(Unit) {
        onDispose { backTransitionState.value = NavigationEventTransitionState.Idle }
    }
}

@Composable
private fun MorphingDropdownOverlay(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    anchorRect: Rect,
    collapsedCornerRadius: Dp,
    collapsedContainerColor: Color,
    collapsedBorderColor: Color?,
    expandedContainerColor: Color,
    menuVerticalArrangement: Arrangement.Vertical,
    progress: MorphingDropdownProgress,
    expandedSizeRef: MorphingDropdownSizeRef,
    backTransitionState: MutableState<NavigationEventTransitionState>,
    collapsedOverlayContent: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    MorphingDropdownBackBridge(
        expanded = expanded,
        onDismiss = { onExpandedChange(false) },
        backTransitionState = backTransitionState,
    )

    val density = LocalDensity.current

    Box(modifier = Modifier.fillMaxSize()) {
        if (expanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { onExpandedChange(false) }
                    },
            )
        }

        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                MorphingDropdownSurface(
                    expanded = expanded,
                    onExpandedChange = onExpandedChange,
                    anchorRect = anchorRect,
                    collapsedCornerRadius = collapsedCornerRadius,
                    collapsedContainerColor = collapsedContainerColor,
                    collapsedBorderColor = collapsedBorderColor,
                    expandedContainerColor = expandedContainerColor,
                    menuVerticalArrangement = menuVerticalArrangement,
                    progress = progress,
                    expandedSizeRef = expandedSizeRef,
                    collapsedOverlayContent = collapsedOverlayContent,
                    menuContent = menuContent,
                )
            },
        ) { measurables, constraints ->
            val maxW = constraints.maxWidth.coerceAtLeast(1)
            val maxH = constraints.maxHeight.coerceAtLeast(1)
            val marginPx = with(density) { 8.dp.roundToPx() }
            val surfacePlaceable = measurables.first().measure(
                Constraints(
                    maxWidth = (maxW - marginPx * 2).coerceAtLeast(1),
                    maxHeight = (maxH - marginPx * 2).coerceAtLeast(1),
                ),
            )
            val expandedW = expandedSizeRef.width.coerceAtLeast(1)
            val expandedH = expandedSizeRef.height.coerceAtLeast(1)
            val minX = minOf(marginPx, anchorRect.left.roundToInt()).coerceAtLeast(0)
            val minY = minOf(marginPx, anchorRect.top.roundToInt()).coerceAtLeast(0)
            val targetLeft = (anchorRect.right.roundToInt() - expandedW)
                .coerceIn(minX, (maxW - marginPx - expandedW).coerceAtLeast(minX))
            val targetTop = anchorRect.top.roundToInt()
                .coerceIn(minY, (maxH - marginPx - expandedH).coerceAtLeast(minY))
            val targetCenterX = targetLeft + expandedW / 2f
            val targetCenterY = targetTop + expandedH / 2f
            layout(maxW, maxH) {
                val pos = progress.position.value
                val curCenterX = lerp(anchorRect.center.x, targetCenterX, pos)
                val curCenterY = lerp(anchorRect.center.y, targetCenterY, pos)
                val exactX = curCenterX - surfacePlaceable.width / 2f
                val exactY = curCenterY - surfacePlaceable.height / 2f
                val intX = exactX.roundToInt()
                val intY = exactY.roundToInt()
                surfacePlaceable.placeWithLayer(intX, intY) {
                    translationX = exactX - intX
                    translationY = exactY - intY
                }
            }
        }
    }
}

private class MorphingRoundedShape(
    private val collapsedCornerRadius: Dp,
    private val expandedCornerRadius: Dp,
    private val scaleProgress: () -> Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val t = scaleProgress().coerceIn(0f, 1f)
        val radiusPx = with(density) {
            lerp(collapsedCornerRadius.toPx(), expandedCornerRadius.toPx(), t)
        }.coerceIn(0f, size.minDimension / 2f)
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                cornerRadius = CornerRadius(radiusPx, radiusPx),
            ),
        )
    }
}

@Composable
private fun MorphingDropdownSurface(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    anchorRect: Rect,
    collapsedCornerRadius: Dp,
    collapsedContainerColor: Color,
    collapsedBorderColor: Color?,
    expandedContainerColor: Color,
    menuVerticalArrangement: Arrangement.Vertical,
    progress: MorphingDropdownProgress,
    expandedSizeRef: MorphingDropdownSizeRef,
    collapsedOverlayContent: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val expandedTintedColor = if (expandedContainerColor == colorScheme.surface) {
        colorScheme.surfaceColorAtElevation(MenuDefaults.TonalElevation)
    } else {
        expandedContainerColor
    }
    val contentColor = contentColorFor(expandedContainerColor)
    val morphShape = remember(collapsedCornerRadius, progress) {
        MorphingRoundedShape(
            collapsedCornerRadius = collapsedCornerRadius,
            expandedCornerRadius = 16.dp,
            scaleProgress = { progress.scale.value },
        )
    }
    val scrollState = rememberScrollState()

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Layout(
            modifier = Modifier
                .graphicsLayer {
                    val lift = progress.lift.value.coerceIn(0f, 1f)
                    shadowElevation = lerp(0f, MenuDefaults.ShadowElevation.toPx(), lift)
                    shape = morphShape
                    clip = true
                }
                .morphingDropdownBackdrop(
                    collapsedCornerRadius = collapsedCornerRadius,
                    collapsedContainerColor = collapsedContainerColor,
                    expandedTintedColor = expandedTintedColor,
                    collapsedBorderColor = collapsedBorderColor,
                    progress = progress,
                )
                .morphingSurfacePointerHandler(
                    expanded = expanded,
                    crossfadeProgress = { progress.crossfade.value },
                    onExpandedChange = onExpandedChange,
                ),
            content = {
                Column(
                    verticalArrangement = menuVerticalArrangement,
                    modifier = Modifier
                        .width(IntrinsicSize.Max)
                        .verticalScroll(scrollState)
                        .padding(MenuDefaults.DropdownMenuGroupContentPadding)
                        .graphicsLayer { alpha = progress.crossfade.value.coerceIn(0f, 1f) },
                    content = menuContent,
                )

                Box(
                    modifier = Modifier.graphicsLayer {
                        alpha = (1f - progress.crossfade.value.coerceIn(0f, 1f) * 1.4f)
                            .coerceIn(0f, 1f)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    collapsedOverlayContent()
                }
            },
        ) { innerMeasurables, innerConstraints ->
            val menuMeasurable = innerMeasurables[0]
            val anchorMeasurable = innerMeasurables[1]
            val maxW = innerConstraints.maxWidth.coerceAtLeast(1)
            val maxH = innerConstraints.maxHeight.coerceAtLeast(1)
            val anchorW = anchorRect.width.roundToInt().coerceIn(1, maxW)
            val anchorH = anchorRect.height.roundToInt().coerceIn(1, maxH)

            val menuPlaceable = menuMeasurable.measure(
                Constraints(
                    minWidth = anchorW,
                    maxWidth = maxW,
                    minHeight = anchorH,
                    maxHeight = maxH,
                ),
            )
            val anchorPlaceable = anchorMeasurable.measure(
                Constraints.fixed(anchorW, anchorH),
            )

            expandedSizeRef.width = menuPlaceable.width
            expandedSizeRef.height = menuPlaceable.height

            val scale = progress.scale.value
            val exactW = lerp(anchorW.toFloat(), menuPlaceable.width.toFloat(), scale)
                .coerceIn(1f, maxW.toFloat())
            val exactH = lerp(anchorH.toFloat(), menuPlaceable.height.toFloat(), scale)
                .coerceIn(1f, maxH.toFloat())
            val curW = exactW.roundToInt().coerceAtLeast(1)
            val curH = exactH.roundToInt().coerceAtLeast(1)

            layout(curW, curH) {
                val crossfade = progress.crossfade.value.coerceIn(0f, 1f)
                val anchorAlpha = (1f - crossfade * 1.4f).coerceIn(0f, 1f)
                if (anchorAlpha > 0f) {
                    val anchorExactX = (exactW - anchorPlaceable.width) / 2f
                    val anchorExactY = (exactH - anchorPlaceable.height) / 2f
                    val anchorX = anchorExactX.roundToInt()
                    val anchorY = anchorExactY.roundToInt()
                    anchorPlaceable.placeWithLayer(anchorX, anchorY) {
                        translationX = anchorExactX - anchorX
                        translationY = anchorExactY - anchorY
                    }
                }

                if (crossfade > 0f) {
                    val menuExactX = (exactW - menuPlaceable.width) / 2f
                    val menuExactY = (exactH - menuPlaceable.height) / 2f
                    val menuX = menuExactX.roundToInt()
                    val menuY = menuExactY.roundToInt()
                    menuPlaceable.placeWithLayer(menuX, menuY) {
                        translationX = menuExactX - menuX
                        translationY = menuExactY - menuY
                    }
                }
            }
        }
    }
}

private fun Modifier.morphingDropdownBackdrop(
    collapsedCornerRadius: Dp,
    collapsedContainerColor: Color,
    expandedTintedColor: Color,
    collapsedBorderColor: Color?,
    progress: MorphingDropdownProgress,
): Modifier = drawWithCache {
    val strokePx = 1.dp.toPx()
    val halfStroke = strokePx / 2f
    val stroke = Stroke(width = strokePx)
    val collapsedRadiusPx = collapsedCornerRadius.toPx()
    val expandedRadiusPx = 16.dp.toPx()
    onDrawWithContent {
        val lift = progress.lift.value.coerceIn(0f, 1f)
        drawRect(lerpColor(collapsedContainerColor, expandedTintedColor, lift))
        drawContent()
        drawMorphingBorder(
            borderColor = collapsedBorderColor,
            lift = lift,
            scale = progress.scale.value.coerceIn(0f, 1f),
            collapsedRadiusPx = collapsedRadiusPx,
            expandedRadiusPx = expandedRadiusPx,
            strokePx = strokePx,
            halfStroke = halfStroke,
            stroke = stroke,
        )
    }
}

private fun ContentDrawScope.drawMorphingBorder(
    borderColor: Color?,
    lift: Float,
    scale: Float,
    collapsedRadiusPx: Float,
    expandedRadiusPx: Float,
    strokePx: Float,
    halfStroke: Float,
    stroke: Stroke,
) {
    if (borderColor == null) return
    val borderAlpha = (1f - lift * 1.4f).coerceIn(0f, 1f)
    if (borderAlpha <= 0.01f) return
    val radiusPx = (lerp(collapsedRadiusPx, expandedRadiusPx, scale) - halfStroke)
        .coerceAtLeast(0f)
    drawRoundRect(
        color = borderColor.copy(alpha = borderColor.alpha * borderAlpha),
        topLeft = Offset(halfStroke, halfStroke),
        size = Size(
            (size.width - strokePx).coerceAtLeast(0f),
            (size.height - strokePx).coerceAtLeast(0f),
        ),
        cornerRadius = CornerRadius(radiusPx, radiusPx),
        style = stroke,
    )
}

private fun Modifier.morphingSurfacePointerHandler(
    expanded: Boolean,
    crossfadeProgress: () -> Float,
    onExpandedChange: (Boolean) -> Unit,
): Modifier = pointerInput(expanded) {
    if (expanded) {
        detectTapGestures {
            if (crossfadeProgress() < 0.5f) {
                onExpandedChange(false)
            }
        }
    } else {
        awaitEachGesture {
            val down = awaitFirstDown(
                requireUnconsumed = false,
                pass = PointerEventPass.Initial,
            )
            down.consume()
            val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
            if (up != null) {
                up.consume()
                onExpandedChange(true)
            }
        }
    }
}

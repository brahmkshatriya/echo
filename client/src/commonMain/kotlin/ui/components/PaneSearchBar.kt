package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExpandedDockedSearchBar
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarColors
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarScrollBehavior
import androidx.compose.material3.SearchBarScrollState
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_search_outline
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

val LargeScreenSearchSideClearance: Dp = 196.dp
val LargeScreenSearchMinWidth: Dp = 360.dp
val LargeScreenSearchMaxWidth: Dp = 540.dp
val LargeScreenBreakpoint: Dp = LargeScreenSearchMinWidth + LargeScreenSearchSideClearance * 2
val DockedSearchCornerRadius: Dp = 28.dp

private val SearchBarPredictiveBackEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
private const val SEARCH_BAR_PREDICTIVE_BACK_MIN_SCALE = 0.9f
private val SearchBarPredictiveBackMinMargin = 8.dp
private val SearchBarPredictiveBackMaxOffsetY = 24.dp

/**
 * Adds a collapsing 8.dp top breathing gap above compact search bars as the top app bar hides
 * on scroll, keeping the pill separated from the top viewport edge.
 */
fun compactSearchTopGapModifier(
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollState: SearchBarScrollState? = null,
): Modifier = Modifier.layout { measurable, constraints ->
    val visibleFraction = 1f - (searchBarScrollState?.hiddenFraction ?: 0f)
    val topGapPx = (8.dp * scrollBehavior.hiddenFraction * visibleFraction)
        .roundToPx()
        .coerceAtLeast(0)
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height + topGapPx) {
        placeable.placeRelative(0, topGapPx)
    }
}

@Composable
fun LargeScreenSearchBarSlot(
    searchBarState: SearchBarState,
    collapsedSearchBarColors: SearchBarColors,
    searchOutlineColor: Color,
    topAndHorizontalInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    hideOnScroll: Boolean,
    inputField: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .windowInsetsPadding(topAndHorizontalInsets)
            .hideWithTopBar(scrollBehavior, enabled = hideOnScroll)
            .padding(bottom = 8.dp)
            .height(EchoTopBarCollapsedHeightWithSubtitle),
        contentAlignment = Alignment.Center,
    ) {
        SearchBar(
            state = searchBarState,
            inputField = inputField,
            shape = SearchBarDefaults.inputFieldShape,
            colors = collapsedSearchBarColors,
            modifier = Modifier
                .padding(horizontal = LargeScreenSearchSideClearance)
                .widthIn(min = LargeScreenSearchMinWidth, max = LargeScreenSearchMaxWidth)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = if (searchBarState.progress > 0.05f) 0f else 1f
                }
                .border(
                    width = 1.dp,
                    color = searchOutlineColor,
                    shape = SearchBarDefaults.inputFieldShape,
                ),
        )
    }
}

@Composable
fun CompactSearchBarSlot(
    searchBarState: SearchBarState,
    collapsedSearchBarColors: SearchBarColors,
    searchOutlineColor: Color,
    horizontalInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarScrollState: SearchBarScrollState?,
    searchBarScrollBehavior: SearchBarScrollBehavior?,
    paneRootCoordinates: () -> LayoutCoordinates?,
    onCollapsedBoundsChanged: (Rect) -> Unit,
    inputField: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = MaterialGroupDefaults.HorizontalPadding,
) {
    val barModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = horizontalPadding)
        .padding(bottom = 8.dp)
        .onGloballyPositioned { coords ->
            val root = paneRootCoordinates()
            if (root != null && root.isAttached && coords.isAttached) {
                onCollapsedBoundsChanged(root.localBoundingBoxOf(coords, clipBounds = false))
            }
        }
        .graphicsLayer {
            val isCollapsed = searchBarState.currentValue == SearchBarValue.Collapsed &&
                searchBarState.targetValue == SearchBarValue.Collapsed
            alpha = if (isCollapsed) 1f else 0f
        }
        .border(
            width = 1.dp,
            color = searchOutlineColor,
            shape = SearchBarDefaults.inputFieldShape,
        )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(horizontalInsets)
            .then(compactSearchTopGapModifier(scrollBehavior, searchBarScrollState))
            .then(searchBarScrollBehavior?.searchBarScrollBehaviorModifier ?: Modifier),
    ) {
        SearchBar(
            state = searchBarState,
            inputField = inputField,
            colors = collapsedSearchBarColors,
            modifier = barModifier,
        )
    }
}

@Composable
fun ResponsiveSearchBarOverlay(
    isLargeScreen: Boolean,
    searchBarState: SearchBarState,
    collapsedBounds: Rect?,
    paneBounds: Rect?,
    paneInfo: PaneInfo,
    collapsedSearchBarColors: SearchBarColors,
    dockedExpandedSearchBarColors: SearchBarColors,
    searchOutlineColor: Color,
    overlayKey: String,
    inputField: @Composable () -> Unit,
    onDismiss: () -> Unit,
    compactBackgroundColor: Color = colorScheme.surfaceContainerLow,
    startPadding: Dp = 0.dp,
    extendToBottom: Boolean = false,
    content: @Composable (fillHeight: Boolean) -> Unit,
) {
    val dockedSearchShape = remember { RoundedCornerShape(DockedSearchCornerRadius) }
    if (isLargeScreen) {
        ExpandedDockedSearchBar(
            state = searchBarState,
            inputField = inputField,
            shape = dockedSearchShape,
            colors = dockedExpandedSearchBarColors,
            shadowElevation = 8.dp,
            modifier = Modifier.border(
                width = 1.dp,
                color = searchOutlineColor,
                shape = dockedSearchShape,
            ),
        ) {
            content(false)
        }
        return
    }
    PaneExpandedSearchBar(
        state = searchBarState,
        collapsedBounds = collapsedBounds,
        paneBounds = paneBounds,
        paneInfo = paneInfo,
        colors = collapsedSearchBarColors,
        outlineColor = searchOutlineColor,
        overlayKey = overlayKey,
        inputField = inputField,
        onDismiss = onDismiss,
        startPadding = startPadding,
        extendToBottom = extendToBottom,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(compactBackgroundColor)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true, bottom = true)
                        .union(WindowInsets.ime),
                ),
        ) {
            content(true)
        }
    }
}

@Composable
fun SearchBarLeadingIcon(
    showBackWhenCollapsed: Boolean,
    crossfadeToBack: Boolean,
    searchBarState: SearchBarState,
    searchContentDescription: String,
    backContentDescription: String,
    onBackClick: () -> Unit,
) {
    if (showBackWhenCollapsed) {
        IconButton(
            onClick = onBackClick,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_back),
                contentDescription = backContentDescription,
            )
        }
        return
    }
    if (!crossfadeToBack) {
        Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_search_outline),
                contentDescription = searchContentDescription,
            )
        }
        return
    }
    IconButton(
        onClick = onBackClick,
        shapes = IconButtonDefaults.shapes(),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(Res.drawable.ic_search_outline),
                contentDescription = null,
                modifier = Modifier.graphicsLayer {
                    val p = searchBarState.progress.coerceIn(0f, 1f)
                    alpha = (1f - p * 1.4f).coerceIn(0f, 1f)
                },
            )
            Icon(
                painter = painterResource(Res.drawable.ic_back),
                contentDescription = backContentDescription,
                modifier = Modifier.graphicsLayer {
                    val p = searchBarState.progress.coerceIn(0f, 1f)
                    alpha = ((p - 0.15f) / 0.7f).coerceIn(0f, 1f)
                },
            )
        }
    }
}

@Composable
fun PaneExpandedSearchBar(
    state: SearchBarState,
    collapsedBounds: Rect?,
    paneBounds: Rect?,
    paneInfo: PaneInfo,
    colors: SearchBarColors,
    inputField: @Composable () -> Unit,
    onDismiss: () -> Unit,
    outlineColor: Color = Color.Unspecified,
    overlayKey: String = "extensions-pane-search",
    startPadding: Dp = 0.dp,
    extendToBottom: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (state.currentValue == SearchBarValue.Collapsed && state.targetValue == SearchBarValue.Collapsed) {
        return
    }

    ContentOverlay(key = overlayKey) {
        PaneExpandedSearchBarOverlay(
            state = state,
            collapsedBounds = collapsedBounds,
            paneBounds = paneBounds,
            paneInfo = paneInfo,
            colors = colors,
            outlineColor = outlineColor,
            inputField = inputField,
            onDismiss = onDismiss,
            startPadding = startPadding,
            extendToBottom = extendToBottom,
            content = content,
        )
    }
}

@Composable
private fun PaneExpandedSearchBarOverlay(
    state: SearchBarState,
    collapsedBounds: Rect?,
    paneBounds: Rect?,
    paneInfo: PaneInfo,
    colors: SearchBarColors,
    outlineColor: Color,
    inputField: @Composable () -> Unit,
    onDismiss: () -> Unit,
    startPadding: Dp,
    extendToBottom: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val backProgress = remember { Animatable(0f) }
    var firstBackEvent by remember { mutableStateOf<NavigationEvent?>(null) }
    var lastBackEvent by remember { mutableStateOf<NavigationEvent?>(null) }

    PaneSearchPredictiveBackEffect(
        state = state,
        backProgress = backProgress,
        onBackEventsChanged = { first, last ->
            firstBackEvent = first
            lastBackEvent = last
        },
        onDismiss = onDismiss,
    )

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(state) {
        snapshotFlow {
            state.currentValue == SearchBarValue.Expanded || state.progress >= 0.5f
        }.first { it }
        try {
            focusRequester.requestFocus()
        } catch (_: IllegalStateException) {
        }
    }

    val focusManager = LocalFocusManager.current
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(state.targetValue) {
        if (state.targetValue == SearchBarValue.Collapsed) {
            focusManager.clearFocus(force = true)
            softwareKeyboardController?.hide()
        }
    }

    val density = LocalDensity.current
    val paneHorizontalInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true)
    val topSafeInsetPx = WindowInsets.safeDrawing.getTop(density)
    val layoutMetrics = remember { PaneSearchLayoutMetrics() }

    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            PaneExpandedSearchContainer(
                state = state,
                backProgress = backProgress,
                layoutMetrics = layoutMetrics,
                topSafeInsetPx = topSafeInsetPx,
                colors = colors,
                outlineColor = outlineColor,
                focusRequester = focusRequester,
                inputField = inputField,
                content = content,
            )
        },
    ) { measurables, constraints ->
        val frame = measurePaneSearchMetrics(
            metrics = layoutMetrics,
            constraints = constraints,
            layoutDirection = layoutDirection,
            density = density,
            paneHorizontalInsets = paneHorizontalInsets,
            paneBounds = paneBounds,
            collapsedBounds = collapsedBounds,
            startPadding = startPadding,
            extendToBottom = extendToBottom,
            topSafeInsetPx = topSafeInsetPx,
            progress = state.progress.coerceIn(0f, 1f),
            back = backProgress.value.coerceIn(0f, 1f),
            firstBackEvent = firstBackEvent,
            lastBackEvent = lastBackEvent,
        )
        val placeable = measurables.first().measure(
            Constraints.fixed(frame.widthPx, frame.heightPx),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(frame.xPx, frame.yPx)
        }
    }
}

private fun measurePaneSearchMetrics(
    metrics: PaneSearchLayoutMetrics,
    constraints: Constraints,
    layoutDirection: LayoutDirection,
    density: Density,
    paneHorizontalInsets: WindowInsets,
    paneBounds: Rect?,
    collapsedBounds: Rect?,
    startPadding: Dp,
    extendToBottom: Boolean,
    topSafeInsetPx: Int,
    progress: Float,
    back: Float,
    firstBackEvent: NavigationEvent?,
    lastBackEvent: NavigationEvent?,
): PaneSearchFrame {
    val maxWidth = constraints.maxWidth.coerceAtLeast(1)
    val maxHeight = constraints.maxHeight.coerceAtLeast(1)
    val startPaddingPx = with(density) { startPadding.roundToPx().coerceAtLeast(0) }
    val rawPaneLeft = paneBounds?.left?.roundToInt()?.coerceIn(0, maxWidth - 1) ?: 0
    val rawPaneRight = paneBounds?.right?.roundToInt()?.coerceIn(rawPaneLeft + 1, maxWidth) ?: maxWidth
    val paneLeft = if (layoutDirection == LayoutDirection.Ltr) {
        (rawPaneLeft + startPaddingPx).coerceAtMost(rawPaneRight - 1)
    } else {
        rawPaneLeft
    }
    val paneRight = if (layoutDirection == LayoutDirection.Rtl) {
        (rawPaneRight - startPaddingPx).coerceAtLeast(paneLeft + 1)
    } else {
        rawPaneRight
    }
    val paneTop = paneBounds?.top?.roundToInt()?.coerceIn(0, maxHeight - 1) ?: 0
    val paneBottom = if (extendToBottom) {
        maxHeight
    } else {
        paneBounds?.bottom?.roundToInt()?.coerceIn(paneTop + 1, maxHeight) ?: maxHeight
    }
    val targetWidth = (paneRight - paneLeft).coerceAtLeast(1)
    val targetHeight = (paneBottom - paneTop).coerceAtLeast(1)

    val paneLeftInset = paneHorizontalInsets.getLeft(density, layoutDirection)
    val paneRightInset = paneHorizontalInsets.getRight(density, layoutDirection)
    metrics.paneStartInsetPx = if (layoutDirection == LayoutDirection.Ltr) paneLeftInset else paneRightInset
    metrics.paneEndInsetPx = if (layoutDirection == LayoutDirection.Ltr) paneRightInset else paneLeftInset
    metrics.rawPaneLeft = rawPaneLeft.toFloat()
    metrics.rawPaneRight = rawPaneRight.toFloat()
    metrics.paneLeft = paneLeft.toFloat()
    metrics.paneTop = paneTop.toFloat()
    metrics.targetWidth = targetWidth.toFloat()
    metrics.targetHeight = targetHeight.toFloat()

    val frame = computePaneSearchFrame(
        metrics = metrics,
        progress = progress,
        back = back,
        collapsedBounds = collapsedBounds,
        topSafeInsetPx = topSafeInsetPx.toFloat(),
        density = density,
        firstBackEvent = firstBackEvent,
        lastBackEvent = lastBackEvent,
    )
    metrics.inputHeightPx = frame.startHeightPx
    metrics.animatedTopInsetPx = frame.animatedTopInsetPx
    metrics.cornerRadiusPx = frame.cornerRadiusPx
    return frame
}

@Composable
private fun PaneSearchPredictiveBackEffect(
    state: SearchBarState,
    backProgress: Animatable<Float, *>,
    onBackEventsChanged: (first: NavigationEvent?, last: NavigationEvent?) -> Unit,
    onDismiss: () -> Unit,
) {
    if (LocalNavigationEventDispatcherOwner.current == null) return
    val spatialSpec = motionScheme.fastSpatialSpec<Float>()
    val navEventState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = navEventState,
        isBackEnabled = state.targetValue == SearchBarValue.Expanded,
        onBackCompleted = onDismiss,
    )
    LaunchedEffect(navEventState, state, spatialSpec) {
        var firstEvent: NavigationEvent? = null
        snapshotFlow { state.targetValue to navEventState.transitionState }
            .collectLatest { pair ->
                val target = pair.first
                val transition = pair.second
                if (target != SearchBarValue.Expanded) return@collectLatest
                if (transition is NavigationEventTransitionState.InProgress) {
                    val event = transition.latestEvent
                    if (firstEvent == null) firstEvent = event
                    onBackEventsChanged(firstEvent, event)
                    backProgress.snapTo(
                        SearchBarPredictiveBackEasing.transform(event.progress.coerceIn(0f, 1f)),
                    )
                    return@collectLatest
                }
                if (backProgress.value > 0f) {
                    backProgress.animateTo(0f, spatialSpec)
                }
                firstEvent = null
                onBackEventsChanged(null, null)
            }
    }
}

@Composable
private fun PaneExpandedSearchContainer(
    state: SearchBarState,
    backProgress: Animatable<Float, *>,
    layoutMetrics: PaneSearchLayoutMetrics,
    topSafeInsetPx: Int,
    colors: SearchBarColors,
    outlineColor: Color,
    focusRequester: FocusRequester,
    inputField: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Layout(
        modifier = Modifier
            .graphicsLayer {
                val p = state.progress.coerceIn(0f, 1f)
                val b = backProgress.value.coerceIn(0f, 1f)
                val isFullyExpanded = p >= 0.999f && b <= 0.001f
                shape = if (isFullyExpanded) {
                    RectangleShape
                } else {
                    RoundedCornerShape(layoutMetrics.cornerRadiusPx.coerceAtLeast(0f))
                }
                clip = !isFullyExpanded
                shadowElevation = (6.dp * b).toPx()
            }
            .background(colors.containerColor)
            .drawWithContent {
                drawContent()
                drawPaneSearchOutline(
                    outlineColor = outlineColor,
                    progress = state.progress.coerceIn(0f, 1f),
                    cornerRadiusPx = layoutMetrics.cornerRadiusPx,
                )
            }
            .pointerInput(Unit) { detectTapGestures {} },
        content = {
            Box(
                modifier = Modifier.focusRequester(focusRequester),
                propagateMinConstraints = true,
            ) {
                inputField()
            }
            Column(
                modifier = Modifier.graphicsLayer {
                    alpha = ((state.progress - 0.15f) / 0.85f).coerceIn(0f, 1f)
                },
            ) {
                HorizontalDivider(color = colors.dividerColor)
                content()
            }
        },
    ) { containerMeasurables, containerConstraints ->
        val boxWidth = containerConstraints.maxWidth.coerceAtLeast(1)
        val boxHeight = containerConstraints.maxHeight.coerceAtLeast(1)
        val progress = state.progress.coerceIn(0f, 1f)
        val inputStartInset = lerp(0, layoutMetrics.paneStartInsetPx, progress)
        val inputEndInset = lerp(0, layoutMetrics.paneEndInsetPx, progress)
        val inputWidth = (boxWidth - inputStartInset - inputEndInset).coerceAtLeast(1)
        val inputHeight = layoutMetrics.inputHeightPx.coerceAtLeast(1)
        val inputPlaceable = containerMeasurables[0].measure(
            Constraints.fixed(inputWidth, inputHeight),
        )
        val contentWidth = layoutMetrics.targetWidth.roundToInt().coerceAtLeast(1)
        val contentHeight = (layoutMetrics.targetHeight.roundToInt() - topSafeInsetPx - inputHeight)
            .coerceAtLeast(1)
        val contentPlaceable = containerMeasurables[1].measure(
            Constraints.fixed(contentWidth, contentHeight),
        )
        val inputTop = layoutMetrics.animatedTopInsetPx
        layout(boxWidth, boxHeight) {
            contentPlaceable.placeRelative(0, inputTop + inputHeight)
            inputPlaceable.placeRelative(inputStartInset, inputTop)
        }
    }
}

private class PaneSearchLayoutMetrics {
    var rawPaneLeft: Float = 0f
    var rawPaneRight: Float = 0f
    var paneLeft: Float = 0f
    var paneTop: Float = 0f
    var targetWidth: Float = 1f
    var targetHeight: Float = 1f
    var paneStartInsetPx: Int = 0
    var paneEndInsetPx: Int = 0
    var inputHeightPx: Int = 1
    var animatedTopInsetPx: Int = 0
    var cornerRadiusPx: Float = 0f
}

private data class PaneSearchFrame(
    val xPx: Int,
    val yPx: Int,
    val widthPx: Int,
    val heightPx: Int,
    val startHeightPx: Int,
    val animatedTopInsetPx: Int,
    val cornerRadiusPx: Float,
)

private fun ContentDrawScope.drawPaneSearchOutline(
    outlineColor: Color,
    progress: Float,
    cornerRadiusPx: Float,
) {
    if (outlineColor == Color.Unspecified) return
    val borderAlpha = (1f - progress * 2.5f).coerceIn(0f, 1f)
    if (borderAlpha <= 0.001f) return
    val strokePx = 1.dp.toPx()
    val halfStroke = strokePx / 2f
    val radius = (cornerRadiusPx - halfStroke).coerceAtLeast(0f)
    drawRoundRect(
        color = outlineColor.copy(alpha = outlineColor.alpha * borderAlpha),
        topLeft = Offset(halfStroke, halfStroke),
        size = Size(
            (size.width - strokePx).coerceAtLeast(0f),
            (size.height - strokePx).coerceAtLeast(0f),
        ),
        cornerRadius = CornerRadius(radius, radius),
        style = Stroke(width = strokePx),
    )
}

private fun computePaneSearchFrame(
    metrics: PaneSearchLayoutMetrics,
    progress: Float,
    back: Float,
    collapsedBounds: Rect?,
    topSafeInsetPx: Float,
    density: Density,
    firstBackEvent: NavigationEvent?,
    lastBackEvent: NavigationEvent?,
): PaneSearchFrame {
    val targetWidth = metrics.targetWidth.coerceAtLeast(1f)
    val targetHeight = metrics.targetHeight.coerceAtLeast(1f)
    val defaultInputHeightPx = with(density) { 56.dp.toPx() }
    val startWidth = (collapsedBounds?.width ?: targetWidth).coerceIn(1f, targetWidth)
    val startHeight = (collapsedBounds?.height ?: defaultInputHeightPx).coerceIn(1f, targetHeight)

    if (progress >= 0.999f && back <= 0.001f) {
        return PaneSearchFrame(
            xPx = metrics.paneLeft.roundToInt(),
            yPx = metrics.paneTop.roundToInt(),
            widthPx = targetWidth.roundToInt().coerceAtLeast(1),
            heightPx = targetHeight.roundToInt().coerceAtLeast(1),
            startHeightPx = startHeight.roundToInt().coerceAtLeast(1),
            animatedTopInsetPx = topSafeInsetPx.roundToInt().coerceAtLeast(0),
            cornerRadiusPx = 0f,
        )
    }

    val rawSpanX = (metrics.rawPaneRight - metrics.rawPaneLeft - startWidth).coerceAtLeast(0f)
    val startX = metrics.rawPaneLeft + (collapsedBounds?.left ?: 0f).coerceIn(0f, rawSpanX)
    val startY = metrics.paneTop + (collapsedBounds?.top ?: topSafeInsetPx)
        .coerceIn(0f, (targetHeight - startHeight).coerceAtLeast(0f))

    val predictiveBackEndWidth = (targetWidth * SEARCH_BAR_PREDICTIVE_BACK_MIN_SCALE).coerceAtLeast(startWidth)
    val predictiveBackEndHeight = (targetHeight * SEARCH_BAR_PREDICTIVE_BACK_MIN_SCALE).coerceAtLeast(startHeight)
    val endWidth = lerp(targetWidth, predictiveBackEndWidth, back)
    val endHeight = lerp(targetHeight, predictiveBackEndHeight, back)

    val width = lerp(startWidth, endWidth, progress).coerceAtLeast(1f)
    val height = lerp(startHeight, endHeight, progress).coerceAtLeast(1f)

    val minMarginPx = with(density) { SearchBarPredictiveBackMinMargin.toPx() }
    val maxOffsetYPx = with(density) { SearchBarPredictiveBackMaxOffsetY.toPx() }
    val endOffsetX = when (lastBackEvent?.swipeEdge) {
        NavigationEvent.EDGE_LEFT -> targetWidth - minMarginPx - predictiveBackEndWidth
        NavigationEvent.EDGE_RIGHT -> minMarginPx
        else -> (targetWidth - predictiveBackEndWidth) / 2f
    }.coerceIn(0f, (targetWidth - predictiveBackEndWidth).coerceAtLeast(0f))

    val centerOffsetY = ((targetHeight - predictiveBackEndHeight) / 2f).coerceAtLeast(0f)
    val availableY = (centerOffsetY - minMarginPx).coerceAtLeast(0f)
    val deltaY = if (firstBackEvent != null && lastBackEvent != null) {
        lastBackEvent.touchY - firstBackEvent.touchY
    } else {
        0f
    }
    val relY = (abs(deltaY) / targetHeight).coerceIn(0f, 1f)
    val shiftY = lerp(0f, minOf(availableY, maxOffsetYPx), relY) * sign(deltaY)
    val endOffsetY = (topSafeInsetPx + shiftY)
        .coerceIn(0f, (targetHeight - predictiveBackEndHeight).coerceAtLeast(0f))

    val x = lerp(startX, metrics.paneLeft + lerp(0f, endOffsetX, back), progress)
    val y = lerp(startY, metrics.paneTop + lerp(0f, endOffsetY, back), progress)
    val animatedTopInset = topSafeInsetPx * minOf(progress, 1f - back)
    val collapsedCornerPx = startHeight / 2f
    val backCornerPx = with(density) { DockedSearchCornerRadius.toPx() } * back
    val cornerRadiusPx = maxOf(collapsedCornerPx * (1f - progress), backCornerPx)

    return PaneSearchFrame(
        xPx = x.roundToInt(),
        yPx = y.roundToInt(),
        widthPx = width.roundToInt().coerceAtLeast(1),
        heightPx = height.roundToInt().coerceAtLeast(1),
        startHeightPx = startHeight.roundToInt().coerceAtLeast(1),
        animatedTopInsetPx = animatedTopInset.roundToInt().coerceAtLeast(0),
        cornerRadiusPx = cornerRadiusPx,
    )
}

package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import dev.brahmkshatriya.echo.models.Tab
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val FeedTabSpacing = 6.dp
private val FeedTabEdgePadding = 10.dp
private val FeedTabEdgeFadeWidth = 18.dp
private val FeedTabBaseHorizontalPadding = 16.dp
private val FeedTabPressedHorizontalPaddingBoost = 4.dp
private val FeedTabMinHorizontalPadding = 4.dp
private val FeedTabSelectedCornerRadius = 12.dp
private val FeedTabPressedCornerRadius = 8.dp
private val FeedTabMinCornerRadius = 6.dp

@Composable
internal fun FeedTabsRow(
    tabs: List<Tab>,
    selectedTabId: String?,
    onSelectTab: (Tab) -> Unit,
    modifier: Modifier = Modifier,
    topPadding: Dp = 0.dp,
) {
    if (tabs.isEmpty()) return
    val resolvedSelectedId = selectedTabId ?: tabs.firstOrNull()?.id
    val listState = rememberFeedNestedLazyListState()
    val tabsKey = remember(tabs) { tabs.map { it.id to it.title } }
    val pressAnimatables = remember(tabsKey) { List(tabs.size) { Animatable(0f) } }
    val density = LocalDensity.current
    val tabButtonSize = maxOf(
        FeedControlSize,
        with(density) { typography.labelLarge.lineHeight.toDp() + 16.dp },
    )

    LaunchedEffect(resolvedSelectedId, tabs) {
        val selectedIndex = tabs.indexOfFirst { it.id == resolvedSelectedId }
        if (selectedIndex < 0) return@LaunchedEffect
        val layoutInfo = listState.layoutInfo
        val visibleItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
        val fullyVisible = visibleItem != null &&
            visibleItem.offset >= layoutInfo.viewportStartOffset &&
            visibleItem.offset + visibleItem.size <= layoutInfo.viewportEndOffset
        if (fullyVisible) return@LaunchedEffect
        if (layoutInfo.visibleItemsInfo.isNotEmpty()) {
            listState.animateScrollToItem(selectedIndex)
        } else if (selectedIndex > 0) {
            listState.scrollToItem(selectedIndex)
        }
    }

    val canScrollBackward by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val canScrollForward by remember(listState) { derivedStateOf { listState.canScrollForward } }
    val startFadeAlpha by animateFloatAsState(
        targetValue = if (canScrollBackward) 1f else 0f,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "FeedTabsStartFade",
    )
    val endFadeAlpha by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "FeedTabsEndFade",
    )

    LazyRow(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = topPadding, bottom = 8.dp)
            .horizontalEdgeFade(
                fadeWidth = FeedTabEdgeFadeWidth,
                startAlpha = { startFadeAlpha },
                endAlpha = { endFadeAlpha },
            ),
        contentPadding = PaddingValues(horizontal = FeedTabEdgePadding),
        horizontalArrangement = Arrangement.spacedBy(FeedTabSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val keys = FeedKeyDeduplicator()
        itemsIndexed(
            items = tabs,
            key = { _, tab -> keys.next(tab.id) },
        ) { index, tab ->
            FeedTabButton(
                title = tab.title,
                selected = tab.id == resolvedSelectedId,
                minHeight = tabButtonSize,
                pressAnimatable = pressAnimatables[index],
                leftNeighborPress = pressAnimatables.getOrNull(index - 1),
                rightNeighborPress = pressAnimatables.getOrNull(index + 1),
                isSingleTab = tabs.size == 1,
                onSelect = { onSelectTab(tab) },
            )
        }
    }
}

@Composable
private fun FeedTabButton(
    title: String,
    selected: Boolean,
    minHeight: Dp,
    pressAnimatable: Animatable<Float, AnimationVector1D>,
    leftNeighborPress: Animatable<Float, AnimationVector1D>?,
    rightNeighborPress: Animatable<Float, AnimationVector1D>?,
    isSingleTab: Boolean,
    onSelect: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    FeedTabPressAnimationEffect(interactionSource, pressAnimatable)

    val containerColor by animateColorAsState(
        targetValue = if (selected) colorScheme.secondary else colorScheme.secondary.copy(alpha = 0.25f),
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "FeedTabBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) colorScheme.onSecondary else colorScheme.onSurface,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "FeedTabFg",
    )
    val unselectedCornerRadius = minHeight / 2
    val restingCornerRadius by animateDpAsState(
        targetValue = if (selected) FeedTabSelectedCornerRadius else unselectedCornerRadius,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "FeedTabCorner",
    )

    val selfPress = pressAnimatable.value
    val startDelta = when {
        isSingleTab -> selfPress.coerceAtLeast(0f)
        leftNeighborPress != null -> selfPress - leftNeighborPress.value
        else -> 0f
    }
    val endDelta = when {
        isSingleTab -> selfPress.coerceAtLeast(0f)
        rightNeighborPress != null -> selfPress - rightNeighborPress.value
        else -> 0f
    }
    val startPadding = (FeedTabBaseHorizontalPadding + FeedTabPressedHorizontalPaddingBoost * startDelta)
        .coerceAtLeast(FeedTabMinHorizontalPadding)
    val endPadding = (FeedTabBaseHorizontalPadding + FeedTabPressedHorizontalPaddingBoost * endDelta)
        .coerceAtLeast(FeedTabMinHorizontalPadding)
    val cornerRadius = lerp(restingCornerRadius, FeedTabPressedCornerRadius, selfPress)
        .coerceIn(FeedTabMinCornerRadius, unselectedCornerRadius)

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(
            selected = selected,
            onClick = { if (!selected) onSelect() },
            shape = RoundedCornerShape(cornerRadius),
            color = containerColor,
            contentColor = contentColor,
            interactionSource = interactionSource,
            modifier = Modifier.semantics { role = Role.Tab },
        ) {
            Box(
                modifier = Modifier
                    .heightIn(min = minHeight)
                    .padding(start = startPadding, end = endPadding, top = 8.dp, bottom = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title,
                    style = typography.labelLarge,
                    softWrap = false,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun FeedTabPressAnimationEffect(
    interactionSource: MutableInteractionSource,
    pressAnimatable: Animatable<Float, AnimationVector1D>,
) {
    val spatialSpec = motionScheme.fastSpatialSpec<Float>()
    val isPressed by interactionSource.collectIsPressedAsState()
    LaunchedEffect(pressAnimatable, spatialSpec) {
        var activeJob: Job? = null
        snapshotFlow { isPressed }.collect { pressed ->
            if (pressed) {
                activeJob?.cancel()
                activeJob = launch { pressAnimatable.animateTo(1f, spatialSpec) }
                return@collect
            }
            val expandJob = activeJob
            activeJob = launch {
                if (expandJob != null && expandJob.isActive && pressAnimatable.value <= 0.75f) {
                    snapshotFlow { pressAnimatable.value > 0.75f || !expandJob.isActive }.first { it }
                }
                expandJob?.cancel()
                if (pressAnimatable.value != 0f) {
                    pressAnimatable.animateTo(0f, spatialSpec)
                }
            }
        }
    }
}

private fun Modifier.horizontalEdgeFade(
    fadeWidth: Dp,
    startAlpha: () -> Float,
    endAlpha: () -> Float,
): Modifier = graphicsLayer {
    val active = startAlpha() > 0.001f || endAlpha() > 0.001f
    compositingStrategy = if (active) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithCache {
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val edgePx = fadeWidth.toPx().coerceIn(0f, size.width / 2f)
    val leftBrush = if (edgePx > 0f) {
        Brush.horizontalGradient(
            0f to Color.Black,
            0.2f to Color.Black,
            1f to Color.Transparent,
            startX = 0f,
            endX = edgePx,
        )
    } else {
        null
    }
    val rightBrush = if (edgePx > 0f) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.8f to Color.Black,
            1f to Color.Black,
            startX = size.width - edgePx,
            endX = size.width,
        )
    } else {
        null
    }
    val edgeSize = Size(edgePx, size.height)
    val rightOffset = Offset(size.width - edgePx, 0f)
    onDrawWithContent {
        drawContent()
        val leftAlpha = (if (isRtl) endAlpha() else startAlpha()).coerceIn(0f, 1f)
        val rightAlpha = (if (isRtl) startAlpha() else endAlpha()).coerceIn(0f, 1f)
        if (leftBrush != null && leftAlpha > 0.001f) {
            drawRect(
                brush = leftBrush,
                size = edgeSize,
                alpha = leftAlpha,
                blendMode = BlendMode.DstOut,
            )
        }
        if (rightBrush != null && rightAlpha > 0.001f) {
            drawRect(
                brush = rightBrush,
                topLeft = rightOffset,
                size = edgeSize,
                alpha = rightAlpha,
                blendMode = BlendMode.DstOut,
            )
        }
    }
}

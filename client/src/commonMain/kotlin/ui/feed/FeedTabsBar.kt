package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalToggleButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.shapes
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MultiContentMeasurePolicy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.MorphingDropdown
import dev.brahmkshatriya.echo.models.Tab
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_more_vert
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.math.min
import kotlin.math.roundToInt

private const val FEED_TAB_EXPANDED_RATIO = 0.08f
private val FeedTabSpacing = 4.dp
private val FeedTabCompressionLimit = 16.dp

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
    val extraSmall = shapes.extraSmall
    MaterialExpressiveTheme(
        shapes = shapes.copy(extraSmall = shapes.large),
    ) {
        FeedTabsButtonGroup(
            tabs = tabs,
            resolvedSelectedId = resolvedSelectedId,
            extraSmallShape = extraSmall,
            onSelectTab = onSelectTab,
            topPadding = topPadding,
            modifier = modifier,
        )
    }
}

@Composable
private fun FeedTabsButtonGroup(
    tabs: List<Tab>,
    resolvedSelectedId: String?,
    extraSmallShape: CornerBasedShape,
    onSelectTab: (Tab) -> Unit,
    modifier: Modifier = Modifier,
    topPadding: Dp = 0.dp,
) {
    val pressAnimatables = remember(tabs.size) { List(tabs.size) { Animatable(0f) } }
    var visibleItemCount by remember(tabs.size) { mutableIntStateOf(tabs.size) }
    var overflowExpanded by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val tabButtonSize = maxOf(
        FeedControlSize,
        with(density) { typography.labelLarge.lineHeight.toDp() + 16.dp },
    )

    val overflowTabs = remember(tabs, visibleItemCount) {
        tabs.drop(visibleItemCount.coerceIn(0, tabs.size))
    }
    LaunchedEffect(overflowTabs.isEmpty()) {
        if (overflowTabs.isEmpty()) overflowExpanded = false
    }

    val intrinsicWidthCache = remember(tabs, density, tabButtonSize) {
        FeedTabsIntrinsicWidthCache(tabs.size)
    }
    val measurePolicy = remember(pressAnimatables, intrinsicWidthCache) {
        createFeedTabsMeasurePolicy(
            pressAnimatables = pressAnimatables,
            intrinsicWidthCache = intrinsicWidthCache,
            onVisibleCountMeasured = { count ->
                if (visibleItemCount != count) visibleItemCount = count
            },
        )
    }

    Layout(
        contents = listOf(
            {
                tabs.forEachIndexed { idx, tab ->
                    val interactionSource = remember(tab.id) { MutableInteractionSource() }
                    FeedTabPressAnimationEffect(interactionSource, pressAnimatables[idx])
                    FeedTabToggleButton(
                        title = tab.title,
                        selected = tab.id == resolvedSelectedId,
                        interactionSource = interactionSource,
                        minHeight = tabButtonSize,
                        modifier = Modifier,
                        onSelect = { onSelectTab(tab) },
                    )
                }
            },
            {
                FeedTabOverflowButton(
                    overflowTabs = overflowTabs,
                    resolvedSelectedId = resolvedSelectedId,
                    extraSmallShape = extraSmallShape,
                    buttonSize = tabButtonSize,
                    expanded = overflowExpanded,
                    onExpandedChange = { overflowExpanded = it },
                    onSelectTab = onSelectTab,
                )
            },
        ),
        measurePolicy = measurePolicy,
        modifier = modifier.padding(start = 10.dp, end = 10.dp, top = topPadding, bottom = 4.dp),
    )
}

@Composable
private fun FeedTabPressAnimationEffect(
    interactionSource: MutableInteractionSource,
    pressAnimatable: Animatable<Float, AnimationVector1D>,
) {
    val spatialSpec = motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(interactionSource, pressAnimatable, spatialSpec) {
        val outerScope = this
        val activePresses = mutableListOf<PressInteraction.Press>()
        interactionSource.interactions
            .map { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> activePresses.add(interaction)
                    is PressInteraction.Release -> activePresses.remove(interaction.press)
                    is PressInteraction.Cancel -> activePresses.remove(interaction.press)
                }
                activePresses.isNotEmpty()
            }
            .distinctUntilChanged()
            .collectLatest { pressed ->
                if (pressed) {
                    outerScope.launch { pressAnimatable.animateTo(1f, spatialSpec) }
                    return@collectLatest
                }
                if (pressAnimatable.value <= 0.75f && pressAnimatable.isRunning) {
                    snapshotFlow { pressAnimatable.value > 0.75f || !pressAnimatable.isRunning }.first { it }
                }
                pressAnimatable.animateTo(0f, spatialSpec)
            }
    }
}

private class FeedTabsIntrinsicWidthCache(count: Int) {
    var cachedMaxHeight: Int = Int.MIN_VALUE
    var widths: IntArray = IntArray(count)
    var overflowWidth: Int = -1
    var hasTabWidths: Boolean = false
}

private fun createFeedTabsMeasurePolicy(
    pressAnimatables: List<Animatable<Float, AnimationVector1D>>,
    intrinsicWidthCache: FeedTabsIntrinsicWidthCache,
    onVisibleCountMeasured: (Int) -> Unit,
): MultiContentMeasurePolicy = MultiContentMeasurePolicy { measurables, constraints ->
    val contentMeasurables = measurables[0]
    val overflowMeasurables = measurables[1]
    val count = contentMeasurables.size
    val spacingPx = FeedTabSpacing.roundToPx()
    val compressionLimitPx = FeedTabCompressionLimit.toPx()
    val maxWidth = constraints.maxWidth
    if (!intrinsicWidthCache.hasTabWidths ||
        intrinsicWidthCache.widths.size != count ||
        intrinsicWidthCache.cachedMaxHeight != constraints.maxHeight
    ) {
        intrinsicWidthCache.cachedMaxHeight = constraints.maxHeight
        intrinsicWidthCache.widths = IntArray(count) { idx ->
            contentMeasurables[idx].maxIntrinsicWidth(constraints.maxHeight).coerceAtLeast(0)
        }
        intrinsicWidthCache.overflowWidth = -1
        intrinsicWidthCache.hasTabWidths = true
    }
    val widths = intrinsicWidthCache.widths.copyOf()
    val desiredWidth = widths.sum() + spacingPx * (count - 1).coerceAtLeast(0)

    var visibleCount = count
    var mainSpace = desiredWidth
    var shownItemSpace = desiredWidth
    val overflowPlaceables = if (desiredWidth <= maxWidth) {
        null
    } else {
        val overflowWidth = if (intrinsicWidthCache.overflowWidth >= 0) {
            intrinsicWidthCache.overflowWidth
        } else {
            (overflowMeasurables.maxOfOrNull {
                it.maxIntrinsicWidth(constraints.maxHeight)
            } ?: 0).also { intrinsicWidthCache.overflowWidth = it }
        }
        var remaining = (maxWidth - overflowWidth).coerceAtLeast(0)
        visibleCount = 0
        shownItemSpace = 0
        while (visibleCount < count) {
            val needed = widths[visibleCount] + spacingPx
            if (needed > remaining) break
            shownItemSpace += needed
            remaining -= needed
            visibleCount++
        }
        mainSpace = shownItemSpace + overflowWidth
        overflowMeasurables.map { measurable ->
            measurable.measure(
                constraints.copy(
                    minWidth = 0,
                    maxWidth = (remaining + overflowWidth).coerceAtLeast(0),
                ),
            )
        }
    }

    onVisibleCountMeasured(visibleCount)
    applyFeedTabPressGrowth(widths, visibleCount, pressAnimatables, compressionLimitPx)

    val placeables = List(visibleCount) { idx ->
        contentMeasurables[idx].measure(
            constraints.copy(minWidth = widths[idx], maxWidth = widths[idx]),
        )
    }
    val layoutWidth = maxOf(mainSpace.coerceAtLeast(0), constraints.minWidth)
    val contentHeight = placeables.maxOfOrNull { it.height } ?: 0
    val overflowHeight = overflowPlaceables?.maxOfOrNull { it.height } ?: 0
    val layoutHeight = maxOf(contentHeight, overflowHeight, constraints.minHeight)

    layout(layoutWidth, layoutHeight) {
        var cursorX = 0
        for (placeable in placeables) {
            val y = (layoutHeight - placeable.height) / 2
            placeable.placeRelative(cursorX, y)
            cursorX += placeable.width + spacingPx
        }
        overflowPlaceables?.forEach { placeable ->
            val y = (layoutHeight - placeable.height) / 2
            placeable.placeRelative(shownItemSpace, y)
        }
    }
}

private fun applyFeedTabPressGrowth(
    widths: IntArray,
    visibleCount: Int,
    pressAnimatables: List<Animatable<Float, AnimationVector1D>>,
    compressionLimitPx: Float,
) {
    if (visibleCount <= 1) return
    for (index in 0 until visibleCount) {
        val progress = pressAnimatables.getOrNull(index)?.value ?: 0f
        if (progress == 0f) continue
        val actualGrowth = when (index) {
            0 -> {
                val target = (progress * min(FEED_TAB_EXPANDED_RATIO * widths[index], compressionLimitPx)).roundToInt()
                val right = min(target, widths[1])
                widths[1] -= right
                right
            }
            visibleCount - 1 -> {
                val target = (progress * min(FEED_TAB_EXPANDED_RATIO * widths[index], compressionLimitPx)).roundToInt()
                val left = min(target, widths[index - 1])
                widths[index - 1] -= left
                left
            }
            else -> {
                val target = (progress * min(FEED_TAB_EXPANDED_RATIO * widths[index] / 2f, compressionLimitPx)).roundToInt()
                val left = min(target, widths[index - 1])
                val right = min(target, widths[index + 1])
                widths[index - 1] -= left
                widths[index + 1] -= right
                left + right
            }
        }
        widths[index] += actualGrowth
    }
}

@Composable
private fun FeedTabOverflowButton(
    overflowTabs: List<Tab>,
    resolvedSelectedId: String?,
    extraSmallShape: CornerBasedShape,
    buttonSize: Dp,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelectTab: (Tab) -> Unit,
) {
    val hasSelectedOverflow = overflowTabs.any { it.id == resolvedSelectedId }
    val containerColor = if (hasSelectedOverflow) {
        colorScheme.secondary
    } else {
        colorScheme.secondary.copy(alpha = 0.25f)
    }
    val contentColor = if (hasSelectedOverflow) {
        colorScheme.onSecondary
    } else {
        colorScheme.onSurface
    }

    Box(
        modifier = Modifier.heightIn(min = maxOf(48.dp, buttonSize)),
        contentAlignment = Alignment.Center,
    ) {
        MorphingDropdown(
            expanded = expanded,
            onExpandedChange = onExpandedChange,
            collapsedCornerRadius = buttonSize / 2,
            collapsedContainerColor = containerColor,
            menuVerticalArrangement = Arrangement.spacedBy(2.dp),
            anchorContent = { anchorModifier ->
                FeedTabOverflowAnchor(
                    containerColor = containerColor,
                    contentColor = contentColor,
                    buttonSize = buttonSize,
                    onClick = { onExpandedChange(!expanded) },
                    modifier = anchorModifier,
                )
            },
            collapsedOverlayContent = {
                Icon(
                    painter = painterResource(Res.drawable.ic_more_vert),
                    contentDescription = null,
                    tint = contentColor,
                )
            },
        ) {
            overflowTabs.forEachIndexed { overflowIndex, tab ->
                FeedTabOverflowItem(
                    title = tab.title,
                    selected = tab.id == resolvedSelectedId,
                    index = overflowIndex,
                    count = overflowTabs.size,
                    extraSmallShape = extraSmallShape,
                    onDismiss = { onExpandedChange(false) },
                    onSelect = { onSelectTab(tab) },
                )
            }
        }
    }
}

@Composable
private fun FeedTabOverflowAnchor(
    containerColor: Color,
    contentColor: Color,
    buttonSize: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        FilledIconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = containerColor,
                contentColor = contentColor,
            ),
            modifier = modifier.size(buttonSize),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_more_vert),
                contentDescription = "More tabs",
            )
        }
    }
}

@Composable
private fun FeedTabToggleButton(
    title: String,
    selected: Boolean,
    interactionSource: MutableInteractionSource,
    minHeight: Dp,
    modifier: Modifier,
    onSelect: () -> Unit,
) {
    ToggleButton(
        modifier = modifier.heightIn(min = minHeight),
        interactionSource = interactionSource,
        checked = selected,
        onCheckedChange = { checked -> if (checked && !selected) onSelect() },
        contentPadding = PaddingValues(vertical = 8.dp),
        colors = FilledTonalToggleButtonDefaults.colors(
            containerColor = colorScheme.secondary.copy(alpha = 0.25f),
            contentColor = colorScheme.onSurface,
            checkedContainerColor = colorScheme.secondary,
            checkedContentColor = colorScheme.onSecondary,
        ),
    ) {
        Row {
            Spacer(Modifier.width(16.dp))
            Text(title, softWrap = false)
            Spacer(Modifier.width(16.dp))
        }
    }
}

@Composable
private fun FeedTabOverflowItem(
    title: String,
    selected: Boolean,
    index: Int,
    count: Int,
    extraSmallShape: CornerBasedShape,
    onDismiss: () -> Unit,
    onSelect: () -> Unit,
) {
    MaterialExpressiveTheme(
        shapes = shapes.copy(extraSmall = extraSmallShape),
    ) {
        SelectableDropdownMenuItem(
            selected = selected,
            onClick = {
                if (!selected) onSelect()
                onDismiss()
            },
            text = { Text(title) },
            shapes = MenuDefaults.itemShape(index, count),
            colors = MenuDefaults.selectableItemColors(
                textColor = colorScheme.onSurface,
                containerColor = colorScheme.secondary.copy(alpha = 0.25f),
                leadingIconColor = colorScheme.onSurface,
                trailingContentColor = colorScheme.onSurface,
                selectedContainerColor = colorScheme.secondary,
                selectedTextColor = colorScheme.onSecondary,
                selectedLeadingIconColor = colorScheme.onSecondary,
                selectedTrailingContentColor = colorScheme.onSecondary,
            ),
            selectedLeadingIcon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(MenuDefaults.LeadingIconSize),
                )
            },
        )
    }
}

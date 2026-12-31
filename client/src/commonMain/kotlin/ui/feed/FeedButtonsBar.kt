package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MultiContentMeasurePolicy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.brahmkshatriya.echo.app.ui.components.echoLazyItemAnimation
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilter
import dev.brahmkshatriya.echo.models.FeedFilterGroup
import dev.brahmkshatriya.echo.models.FeedFilterOption
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedSearch
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_play_arrow
import echo.client.generated.resources.ic_shuffle
import echo.client.generated.resources.ic_sort
import echo.client.generated.resources.ic_tune
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

internal val FeedControlSize: Dp = 40.dp
private val FeedControlGap = 8.dp
private val FeedButtonsEdgePadding = 12.dp

@Composable
internal fun FeedButtonsBar(
    buttons: FeedButtons,
    state: FeedUiState,
    canPlayTracks: Boolean,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    isStartingPlay: Boolean = false,
    isStartingShuffle: Boolean = false,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenFilterSort: () -> Unit,
    onClearSortOption: () -> Unit,
    onClearReversed: () -> Unit,
    onRemoveFilterChip: (groupId: String, optionId: String, excluded: Boolean) -> Unit,
    onToggleInlineSingleFilter: (FeedFilterGroup.Single, FeedFilterOption) -> Unit,
    onToggleInlineMultiFilter: (FeedFilterGroup.Multi, FeedFilterOption, Boolean) -> Unit,
    onToggleInlineToggleFilter: (FeedFilterGroup.Toggle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val inlineGroups = remember(buttons.filter) {
        (buttons.filter as? FeedFilter.Custom)?.groups?.filter { it.inline }.orEmpty()
    }
    val allFilterGroups = remember(buttons.filter, state.rawItems) {
        availableFilterGroups(buttons, state.rawItems)
    }
    val activeFilterChips = remember(allFilterGroups, inlineGroups, state.selectedFilters, state.excludedFilters) {
        buildActiveNonInlineFilterChips(
            allGroups = allFilterGroups,
            inlineGroupIds = inlineGroups.map { it.id }.toSet(),
            selectedFilters = state.selectedFilters,
            excludedFilters = state.excludedFilters,
        )
    }
    val showPlayRow = buttons.showPlayAndShuffle && canPlayTracks
    val showSheetFilterSort = buttons.showSort ||
        buttons.filter is FeedFilter.Local ||
        (buttons.filter as? FeedFilter.Custom)?.groups?.any { !it.inline } == true
    val showActionRow = showPlayRow || buttons.showSearch || showSheetFilterSort
    if (!showActionRow && inlineGroups.isEmpty() && activeFilterChips.isEmpty()) return

    val searchExpanded = buttons.showSearch && state.isSearchExpanded
    val searchConfig = buttons.search as? FeedSearch.Custom
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val closeSearch: () -> Unit = {
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        onToggleSearch(false)
    }

    if (LocalNavigationEventDispatcherOwner.current != null) {
        val playerSheet = LocalPlayerSheet.current
        val navEventState = rememberNavigationEventState(NavigationEventInfo.None)
        NavigationBackHandler(
            state = navEventState,
            isBackEnabled = searchExpanded && playerSheet?.isExpandedState?.value != true,
            onBackCompleted = closeSearch,
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = FeedButtonsEdgePadding, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showActionRow) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                FeedButtonsActionRow(
                    showPlayRow = showPlayRow,
                    showSearch = buttons.showSearch,
                    showFilterSort = showSheetFilterSort,
                    hasFiltersCapability = buttons.showFilter,
                    searchExpanded = searchExpanded,
                    searchQuery = state.searchQuery,
                    searchPlaceholder = searchConfig?.placeholder ?: "Search feed",
                    submitOnlySearch = searchConfig?.submitOnly == true,
                    activeFilterSortCount = state.activeFilterAndSortCount,
                    onPlayAll = onPlayAll,
                    onShuffleAll = onShuffleAll,
                    isStartingPlay = isStartingPlay,
                    isStartingShuffle = isStartingShuffle,
                    onOpenSearch = { onToggleSearch(true) },
                    onCloseSearch = closeSearch,
                    onSearchQueryChange = onSearchQueryChange,
                    onSubmitSearch = onSubmitSearch,
                    onOpenFilterSort = onOpenFilterSort,
                )
            }
        }

        if (state.isLoadingAllForTransform || state.isQueryLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                LoadingIndicator(modifier = Modifier.size(48.dp))
            }
        }

        if (inlineGroups.isNotEmpty()) {
            InlineFilterChipsRow(
                groups = inlineGroups,
                selectedFilters = state.selectedFilters,
                excludedFilters = state.excludedFilters,
                onToggleSingle = onToggleInlineSingleFilter,
                onToggleMulti = onToggleInlineMultiFilter,
                onToggleToggle = onToggleInlineToggleFilter,
            )
        }

        val showSortChip = state.hasNonDefaultSort && (state.activeSortLabel != null || state.isReversed)
        if (showSortChip || activeFilterChips.isNotEmpty()) {
            ActiveFilterSortChipsRow(
                sortLabel = if (state.sortId != state.defaultSelection.sortId) state.activeSortLabel else null,
                isReversed = state.isReversed != state.defaultSelection.isReversed && state.isReversed,
                filterChips = activeFilterChips,
                onClearSortOption = onClearSortOption,
                onClearReversed = onClearReversed,
                onRemoveFilterChip = onRemoveFilterChip,
            )
        }
    }
}

@Composable
private fun FeedButtonsActionRow(
    showPlayRow: Boolean,
    showSearch: Boolean,
    showFilterSort: Boolean,
    hasFiltersCapability: Boolean,
    searchExpanded: Boolean,
    searchQuery: String,
    searchPlaceholder: String,
    submitOnlySearch: Boolean,
    activeFilterSortCount: Int,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    isStartingPlay: Boolean = false,
    isStartingShuffle: Boolean = false,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenFilterSort: () -> Unit,
) {
    val expandProgressState = animateFloatAsState(
        targetValue = if (searchExpanded) 1f else 0f,
        animationSpec = motionScheme.defaultSpatialSpec(),
        visibilityThreshold = 0.001f,
        label = "FeedSearchPillExpand",
    )
    val density = LocalDensity.current
    val minControlSize = maxOf(
        FeedControlSize,
        with(density) {
            maxOf(
                typography.labelLarge.lineHeight.toDp() + 20.dp,
                typography.bodyLarge.lineHeight.toDp() + 16.dp,
            )
        },
    )
    val expandedContentWidthHolder = remember { SearchPillExpandedWidthHolder() }
    val measurePolicy = remember(minControlSize, expandProgressState, expandedContentWidthHolder) {
        createFeedButtonsActionMeasurePolicy(
            minControlSize = minControlSize,
            expandProgress = { expandProgressState.value },
            expandedContentWidthHolder = expandedContentWidthHolder,
        )
    }

    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds(),
        measurePolicy = measurePolicy,
        contents = listOf(
            { if (showPlayRow) FeedShuffleActionButton(isLoading = isStartingShuffle, onShuffleAll = onShuffleAll) },
            { if (showPlayRow) FeedPlayActionButton(minControlSize, isLoading = isStartingPlay, onPlayAll = onPlayAll) },
            {
                if (showSearch) {
                    FeedExpandingSearchPill(
                        expanded = searchExpanded,
                        expandProgress = { expandProgressState.value },
                        expandedContentWidthPx = { expandedContentWidthHolder.contentWidthPx },
                        query = searchQuery,
                        placeholder = searchPlaceholder,
                        submitOnly = submitOnlySearch,
                        onQueryChange = onSearchQueryChange,
                        onSubmitSearch = onSubmitSearch,
                        onOpenSearch = onOpenSearch,
                        onCloseSearch = onCloseSearch,
                    )
                }
            },
            {
                if (showFilterSort) {
                    FeedButtonsFilterSortButton(
                        activeCount = activeFilterSortCount,
                        showFilterIcon = hasFiltersCapability,
                        onOpenFilterSort = onOpenFilterSort,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            },
        ),
    )
}

@Composable
private fun FeedShuffleActionButton(
    isLoading: Boolean,
    onShuffleAll: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onShuffleAll,
        enabled = !isLoading,
        shapes = IconButtonDefaults.shapes(),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (isLoading) {
            LoadingIndicator(
                modifier = Modifier.size(18.dp),
                color = LocalContentColor.current,
            )
        } else {
            Icon(
                painter = painterResource(Res.drawable.ic_shuffle),
                contentDescription = "Shuffle",
            )
        }
    }
}

@Composable
private fun FeedPlayActionButton(
    minControlSize: Dp,
    isLoading: Boolean,
    onPlayAll: () -> Unit,
) {
    Button(
        onClick = onPlayAll,
        enabled = !isLoading,
        shapes = ButtonDefaults.shapes(),
        contentPadding = PaddingValues(start = 16.dp, end = 22.dp, top = 10.dp, bottom = 10.dp),
        modifier = Modifier.heightIn(min = minControlSize),
    ) {
        if (isLoading) {
            LoadingIndicator(
                modifier = Modifier.size(18.dp),
                color = LocalContentColor.current,
            )
        } else {
            Icon(
                painter = painterResource(Res.drawable.ic_play_arrow),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        Text("Play")
    }
}

private class SearchPillExpandedWidthHolder {
    var contentWidthPx: Int = 0
}

private fun createFeedButtonsActionMeasurePolicy(
    minControlSize: Dp,
    expandProgress: () -> Float,
    expandedContentWidthHolder: SearchPillExpandedWidthHolder,
): MultiContentMeasurePolicy = MultiContentMeasurePolicy { measurables, constraints ->
    val rowWidth = constraints.maxWidth
    val edgePadPx = FeedButtonsEdgePadding.roundToPx()
    val gapPx = FeedControlGap.roundToPx()
    val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
    val progress = expandProgress()

    val playPlaceable = measurables[1].firstOrNull()?.measure(looseConstraints)
    val controlSizePx = maxOf(minControlSize.roundToPx(), playPlaceable?.height ?: 0)
    val squareConstraints = Constraints.fixed(controlSizePx, controlSizePx)

    val shufflePlaceable = measurables[0].firstOrNull()?.measure(squareConstraints)
    val sortPlaceable = measurables[3].firstOrNull()?.measure(squareConstraints)
    val sortWidth = sortPlaceable?.width ?: 0
    val rightReservedPx = if (sortWidth > 0) sortWidth + gapPx else 0

    val searchMeasurable = measurables[2].firstOrNull()
    val searchMaxWidthPx =
        (rowWidth - edgePadPx * 2 - rightReservedPx).coerceAtLeast(controlSizePx)
    expandedContentWidthHolder.contentWidthPx = (searchMaxWidthPx - controlSizePx).coerceAtLeast(0)
    val maxOvershootWidthPx =
        (rowWidth - edgePadPx - rightReservedPx).coerceAtLeast(searchMaxWidthPx)
    val pillWidthPx = if (searchMeasurable != null) {
        (controlSizePx + (searchMaxWidthPx - controlSizePx) * progress)
            .roundToInt()
            .coerceIn(controlSizePx, maxOvershootWidthPx)
    } else {
        0
    }
    val searchPlaceable = searchMeasurable?.measure(Constraints.fixed(pillWidthPx, controlSizePx))
    val searchX = rowWidth - edgePadPx - rightReservedPx - pillWidthPx

    val playGroupWidth = when {
        shufflePlaceable != null && playPlaceable != null -> shufflePlaceable.width + gapPx + playPlaceable.width
        playPlaceable != null -> playPlaceable.width
        shufflePlaceable != null -> shufflePlaceable.width
        else -> 0
    }

    layout(rowWidth, controlSizePx) {
        if (playGroupWidth > 0) {
            val pushStartSearchX = edgePadPx + playGroupWidth + gapPx
            val groupX = if (searchPlaceable == null || searchX >= pushStartSearchX) {
                edgePadPx
            } else {
                val pushFraction = ((pushStartSearchX - searchX).toFloat() /
                    (playGroupWidth + gapPx).coerceAtLeast(1)).coerceIn(0f, 1f)
                val totalSlide = edgePadPx + playGroupWidth
                edgePadPx - (totalSlide * pushFraction).roundToInt()
            }
            if (groupX + playGroupWidth > 0) {
                var cursorX = groupX
                if (shufflePlaceable != null) {
                    shufflePlaceable.placeRelative(cursorX, (controlSizePx - shufflePlaceable.height) / 2)
                    cursorX += shufflePlaceable.width + gapPx
                }
                playPlaceable?.placeRelative(cursorX, (controlSizePx - playPlaceable.height) / 2)
            }
        }
        searchPlaceable?.placeRelative(searchX, 0)
        sortPlaceable?.placeRelative(rowWidth - edgePadPx - sortWidth, 0)
    }
}

@Composable
private fun FeedButtonsFilterSortButton(
    activeCount: Int,
    showFilterIcon: Boolean,
    onOpenFilterSort: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconRes = if (showFilterIcon) Res.drawable.ic_tune else Res.drawable.ic_sort
    val contentDesc = if (showFilterIcon) "Filter and sort" else "Sort"
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (activeCount > 0) {
            FilledTonalIconButton(
                onClick = onOpenFilterSort,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Icon(painter = painterResource(iconRes), contentDescription = contentDesc)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .heightIn(min = 16.dp)
                    .widthIn(min = 16.dp)
                    .clip(CircleShape)
                    .background(colorScheme.primary)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = activeCount.toString(),
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colorScheme.onPrimary,
                    maxLines = 1,
                )
            }
        } else {
            OutlinedIconButton(
                onClick = onOpenFilterSort,
                shapes = IconButtonDefaults.shapes(),
                border = BorderStroke(1.dp, colorScheme.outlineVariant),
                modifier = Modifier.fillMaxSize(),
            ) {
                Icon(painter = painterResource(iconRes), contentDescription = contentDesc)
            }
        }
    }
}

private data class ActiveFilterChipEntry(
    val groupId: String,
    val optionId: String,
    val label: String,
    val excluded: Boolean,
)

private fun buildActiveNonInlineFilterChips(
    allGroups: List<FeedFilterGroup>,
    inlineGroupIds: Set<String>,
    selectedFilters: Map<String, List<String>>,
    excludedFilters: Map<String, List<String>>,
): List<ActiveFilterChipEntry> = buildList {
    for (group in allGroups) {
        if (group.id in inlineGroupIds) continue
        when (group) {
            is FeedFilterGroup.Toggle -> {
                if (selectedFilters[group.id]?.contains(FeedQuery.TOGGLE_TRUE) == true) {
                    add(ActiveFilterChipEntry(group.id, FeedQuery.TOGGLE_TRUE, group.title, excluded = false))
                }
            }
            is FeedFilterGroup.Single -> {
                val selected = selectedFilters[group.id].orEmpty().toSet()
                group.options.filter { it.id in selected }.forEach { opt ->
                    add(ActiveFilterChipEntry(group.id, opt.id, opt.title, excluded = false))
                }
            }
            is FeedFilterGroup.Multi -> {
                val included = selectedFilters[group.id].orEmpty().toSet()
                val excluded = excludedFilters[group.id].orEmpty().toSet()
                group.options.filter { it.id in included }.forEach { opt ->
                    add(ActiveFilterChipEntry(group.id, opt.id, opt.title, excluded = false))
                }
                group.options.filter { it.id in excluded }.forEach { opt ->
                    add(ActiveFilterChipEntry(group.id, opt.id, "Not ${opt.title}", excluded = true))
                }
            }
        }
    }
}

@Composable
private fun InlineFilterChipsRow(
    groups: List<FeedFilterGroup>,
    selectedFilters: Map<String, List<String>>,
    excludedFilters: Map<String, List<String>>,
    onToggleSingle: (FeedFilterGroup.Single, FeedFilterOption) -> Unit,
    onToggleMulti: (FeedFilterGroup.Multi, FeedFilterOption, Boolean) -> Unit,
    onToggleToggle: (FeedFilterGroup.Toggle) -> Unit,
) {
    LazyRow(
        state = rememberFeedNestedLazyListState(),
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = FeedButtonsEdgePadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val keys = FeedKeyDeduplicator()
        for (group in groups) {
            inlineFilterGroupItems(
                group = group,
                keys = keys,
                selectedFilters = selectedFilters,
                excludedFilters = excludedFilters,
                onToggleSingle = onToggleSingle,
                onToggleMulti = onToggleMulti,
                onToggleToggle = onToggleToggle,
            )
        }
    }
}

private fun LazyListScope.inlineFilterGroupItems(
    group: FeedFilterGroup,
    keys: FeedKeyDeduplicator,
    selectedFilters: Map<String, List<String>>,
    excludedFilters: Map<String, List<String>>,
    onToggleSingle: (FeedFilterGroup.Single, FeedFilterOption) -> Unit,
    onToggleMulti: (FeedFilterGroup.Multi, FeedFilterOption, Boolean) -> Unit,
    onToggleToggle: (FeedFilterGroup.Toggle) -> Unit,
) {
    when (group) {
        is FeedFilterGroup.Toggle -> item(key = keys.next("inline-toggle:${group.id}")) {
            val enabled = selectedFilters[group.id]?.contains(FeedQuery.TOGGLE_TRUE) == true
            FeedSelectableFilterChip(
                label = group.title,
                mode = if (enabled) ChipFilterMode.Included else ChipFilterMode.None,
                count = null,
                supportsExclude = false,
                onClick = { onToggleToggle(group) },
                onExcludeToggle = {},
                modifier = Modifier.echoLazyItemAnimation(this),
            )
        }
        is FeedFilterGroup.Single -> {
            val activeId = selectedFilters[group.id]?.firstOrNull()
            items(group.options, key = { opt -> keys.next("inline-single:${group.id}:${opt.id}") }) { opt ->
                FeedSelectableFilterChip(
                    label = opt.title,
                    mode = if (activeId == opt.id) ChipFilterMode.Included else ChipFilterMode.None,
                    count = opt.count,
                    supportsExclude = false,
                    onClick = { onToggleSingle(group, opt) },
                    onExcludeToggle = {},
                    modifier = Modifier.echoLazyItemAnimation(this),
                )
            }
        }
        is FeedFilterGroup.Multi -> {
            val included = selectedFilters[group.id].orEmpty()
            val excluded = excludedFilters[group.id].orEmpty()
            items(group.options, key = { opt -> keys.next("inline-multi:${group.id}:${opt.id}") }) { opt ->
                val mode = when (opt.id) {
                    in excluded -> ChipFilterMode.Excluded
                    in included -> ChipFilterMode.Included
                    else -> ChipFilterMode.None
                }
                FeedSelectableFilterChip(
                    label = opt.title,
                    mode = mode,
                    count = opt.count,
                    supportsExclude = group.supportsExclude,
                    onClick = { onToggleMulti(group, opt, false) },
                    onExcludeToggle = { onToggleMulti(group, opt, true) },
                    modifier = Modifier.echoLazyItemAnimation(this),
                )
            }
        }
    }
}

@Composable
private fun ActiveFilterSortChipsRow(
    sortLabel: String?,
    isReversed: Boolean,
    filterChips: List<ActiveFilterChipEntry>,
    onClearSortOption: () -> Unit,
    onClearReversed: () -> Unit,
    onRemoveFilterChip: (groupId: String, optionId: String, excluded: Boolean) -> Unit,
) {
    LazyRow(
        state = rememberFeedNestedLazyListState(),
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = FeedButtonsEdgePadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val keys = FeedKeyDeduplicator()
        if (sortLabel != null) {
            item(key = "active-sort") {
                RemovableFilterChip(
                    label = sortLabel,
                    clearDescription = "Clear sort",
                    excluded = false,
                    onClick = onClearSortOption,
                    modifier = Modifier.echoLazyItemAnimation(this),
                )
            }
        }
        if (isReversed) {
            item(key = "active-reversed") {
                RemovableFilterChip(
                    label = "Reversed",
                    clearDescription = "Clear reverse",
                    excluded = false,
                    onClick = onClearReversed,
                    modifier = Modifier.echoLazyItemAnimation(this),
                )
            }
        }
        items(
            items = filterChips,
            key = { chip -> keys.next("active-filter:${chip.groupId}:${chip.optionId}:${chip.excluded}") },
        ) { chip ->
            RemovableFilterChip(
                label = chip.label,
                clearDescription = "Remove ${chip.label}",
                excluded = chip.excluded,
                onClick = { onRemoveFilterChip(chip.groupId, chip.optionId, chip.excluded) },
                modifier = Modifier.echoLazyItemAnimation(this),
            )
        }
    }
}

@Composable
private fun RemovableFilterChip(
    label: String,
    clearDescription: String,
    excluded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = if (excluded) {
        InputChipDefaults.inputChipColors(
            selectedContainerColor = colorScheme.errorContainer,
            selectedLabelColor = colorScheme.onErrorContainer,
            selectedTrailingIconColor = colorScheme.onErrorContainer,
        )
    } else {
        InputChipDefaults.inputChipColors()
    }
    InputChip(
        selected = true,
        onClick = onClick,
        modifier = modifier,
        colors = colors,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
            Icon(
                painter = painterResource(Res.drawable.ic_close_small),
                contentDescription = clearDescription,
                modifier = Modifier.size(16.dp),
            )
        },
    )
}

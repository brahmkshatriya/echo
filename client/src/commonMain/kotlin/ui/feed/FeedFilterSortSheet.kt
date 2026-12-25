package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.EchoCountBadge
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoSheetDismiss
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilterGroup
import dev.brahmkshatriya.echo.models.FeedFilterOption
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedSortOption
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_keyboard_arrow_down
import echo.client.generated.resources.ic_keyboard_arrow_up
import echo.client.generated.resources.ic_restart_alt
import org.jetbrains.compose.resources.painterResource

internal enum class ChipFilterMode {
    None,
    Included,
    Excluded,
}

@Composable
internal fun FeedFilterSortSheet(
    state: FeedUiState,
    onApply: (FeedFilterSortSelection) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val sortOptions = remember(state.buttons.sort, state.rawItems) {
        availableSortOptions(state.buttons, state.rawItems)
    }
    val filterGroups = remember(state.buttons.filter, state.rawItems) {
        availableFilterGroups(state.buttons, state.rawItems)
    }
    // Keep unsaved user edits intact while background revalidation updates `state`.
    var draft by remember {
        mutableStateOf(
            FeedFilterSortSelection(
                sortId = state.sortId,
                isReversed = state.isReversed,
                filters = state.selectedFilters,
                excludedFilters = state.excludedFilters,
            ),
        )
    }

    val dismiss = rememberEchoSheetDismiss(sheetState, onDismiss)

    val sheetTitle = when {
        state.buttons.showSort && state.buttons.showFilter -> "Filter & sort"
        state.buttons.showFilter -> "Filter"
        else -> "Sort"
    }
    val canReset = draft != state.defaultSelection
    val isBusy = state.isLoadingAllForTransform || state.isQueryLoading

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        FeedFilterSortSheetContent(
            title = sheetTitle,
            buttons = state.buttons,
            defaultSelection = state.defaultSelection,
            sortOptions = sortOptions,
            filterGroups = filterGroups,
            draft = draft,
            isBusy = isBusy,
            canReset = canReset,
            onDraftChange = { draft = it },
            onReset = { draft = state.defaultSelection },
            onApply = {
                onApply(draft)
                dismiss()
            },
            onDismiss = dismiss,
        )
    }
}

@Composable
private fun FeedFilterSortSheetContent(
    title: String,
    buttons: FeedButtons,
    defaultSelection: FeedFilterSortSelection,
    sortOptions: List<FeedSortOption>,
    filterGroups: List<FeedFilterGroup>,
    draft: FeedFilterSortSelection,
    isBusy: Boolean,
    canReset: Boolean,
    onDraftChange: (FeedFilterSortSelection) -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 640.dp),
    ) {
        EchoSheetHeader(
            title = title,
            onDismiss = onDismiss,
            contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
            trailingContent = {
                if (isBusy) {
                    LoadingIndicator(modifier = Modifier.size(24.dp))
                }
                TextButton(
                    onClick = onReset,
                    enabled = canReset,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_restart_alt),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Reset")
                }
            },
        )
        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))

        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            FeedFilterSortSheetBody(
                buttons = buttons,
                sortOptions = sortOptions,
                filterGroups = filterGroups,
                draft = draft,
                onDraftChange = onDraftChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
            )
        }

        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        FeedFilterSortSheetFooter(
            activeCount = countActiveFilterSortSelections(draft, defaultSelection),
            onApply = onApply,
        )
    }
}

@Composable
private fun FeedFilterSortSheetBody(
    buttons: FeedButtons,
    sortOptions: List<FeedSortOption>,
    filterGroups: List<FeedFilterGroup>,
    draft: FeedFilterSortSelection,
    onDraftChange: (FeedFilterSortSelection) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (buttons.showSort) {
            FeedSortSection(
                buttons = buttons,
                options = sortOptions,
                selectedSortId = draft.sortId,
                isReversed = draft.isReversed,
                onSelectSort = { option ->
                    val nextId = if (draft.sortId == option.id) null else option.id
                    val nextReversed = allowsReverseForSort(buttons.sort, nextId) && draft.isReversed
                    onDraftChange(draft.copy(sortId = nextId, isReversed = nextReversed))
                },
                onToggleReversed = { onDraftChange(draft.copy(isReversed = !draft.isReversed)) },
            )
        }

        if (buttons.showFilter) {
            if (filterGroups.isEmpty() && !buttons.showSort) {
                Text(
                    text = "No filters available for this feed.",
                    style = typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant,
                )
            }
            filterGroups.forEach { group ->
                FeedFilterGroupSection(
                    group = group,
                    draft = draft,
                    onDraftChange = onDraftChange,
                )
            }
        }
    }
}

@Composable
private fun FeedFilterSortSheetFooter(
    activeCount: Int,
    onApply: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 14.dp),
    ) {
        Button(
            onClick = onApply,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(if (activeCount > 0) "Apply ($activeCount)" else "Apply")
        }
    }
}

@Composable
private fun FeedSortSection(
    buttons: FeedButtons,
    options: List<FeedSortOption>,
    selectedSortId: String?,
    isReversed: Boolean,
    onSelectSort: (FeedSortOption) -> Unit,
    onToggleReversed: () -> Unit,
) {
    val canReverse = allowsReverseForSort(buttons.sort, selectedSortId)
    if (options.isEmpty() && !canReverse) return

    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = Color.Transparent,
        selectedContainerColor = colorScheme.secondaryContainer,
        selectedLabelColor = colorScheme.onSecondaryContainer,
        selectedLeadingIconColor = colorScheme.onSecondaryContainer,
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FeedSortHeaderRow(
            canReverse = canReverse,
            isReversed = isReversed,
            chipColors = chipColors,
            onToggleReversed = onToggleReversed,
        )
        if (options.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                options.forEach { option ->
                    FeedSortOptionChip(
                        title = option.title,
                        selected = selectedSortId == option.id,
                        chipColors = chipColors,
                        onClick = { onSelectSort(option) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedSortHeaderRow(
    canReverse: Boolean,
    isReversed: Boolean,
    chipColors: SelectableChipColors,
    onToggleReversed: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Sort by",
            style = typography.titleSmall,
            color = colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (!canReverse) return
        val arrowIcon = if (isReversed) Res.drawable.ic_keyboard_arrow_up else Res.drawable.ic_keyboard_arrow_down
        FilterChip(
            selected = isReversed,
            onClick = onToggleReversed,
            shapes = FilterChipDefaults.shapes(),
            colors = chipColors,
            leadingIcon = {
                Icon(
                    painter = painterResource(arrowIcon),
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            },
            label = {
                Text(
                    text = if (isReversed) "Reversed" else "Default order",
                    maxLines = 1,
                )
            },
        )
    }
}

@Composable
private fun FeedSortOptionChip(
    title: String,
    selected: Boolean,
    chipColors: SelectableChipColors,
    onClick: () -> Unit,
) {
    val leadingIcon: (@Composable () -> Unit)? = if (selected) {
        {
            Icon(
                painter = painterResource(Res.drawable.ic_check),
                contentDescription = null,
                modifier = Modifier.size(FilterChipDefaults.IconSize),
            )
        }
    } else {
        null
    }
    FilterChip(
        selected = selected,
        onClick = onClick,
        shapes = FilterChipDefaults.shapes(),
        colors = chipColors,
        leadingIcon = leadingIcon,
        label = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}

@Composable
private fun FeedFilterGroupSection(
    group: FeedFilterGroup,
    draft: FeedFilterSortSelection,
    onDraftChange: (FeedFilterSortSelection) -> Unit,
) {
    when (group) {
        is FeedFilterGroup.Toggle -> FeedToggleFilterGroupSection(group, draft, onDraftChange)
        is FeedFilterGroup.Single -> FeedSingleFilterGroupSection(group, draft, onDraftChange)
        is FeedFilterGroup.Multi -> FeedMultiFilterGroupSection(group, draft, onDraftChange)
    }
}

@Composable
private fun FeedToggleFilterGroupSection(
    group: FeedFilterGroup.Toggle,
    draft: FeedFilterSortSelection,
    onDraftChange: (FeedFilterSortSelection) -> Unit,
) {
    val enabled = draft.filters[group.id]?.contains(FeedQuery.TOGGLE_TRUE) == true
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = group.title,
            style = typography.titleSmall,
            color = colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = enabled,
            onCheckedChange = { checked ->
                val next = draft.filters.toMutableMap()
                if (checked) next[group.id] = listOf(FeedQuery.TOGGLE_TRUE) else next.remove(group.id)
                onDraftChange(draft.copy(filters = next))
            },
        )
    }
}

@Composable
private fun FeedSingleFilterGroupSection(
    group: FeedFilterGroup.Single,
    draft: FeedFilterSortSelection,
    onDraftChange: (FeedFilterSortSelection) -> Unit,
) {
    if (group.options.isEmpty()) return
    val activeId = draft.filters[group.id]?.firstOrNull()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = group.title,
            style = typography.titleSmall,
            color = colorScheme.onSurface,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            group.options.forEach { option ->
                val selected = activeId == option.id
                FeedSelectableFilterChip(
                    label = option.title,
                    mode = if (selected) ChipFilterMode.Included else ChipFilterMode.None,
                    count = option.count,
                    supportsExclude = false,
                    onClick = {
                        if (selected && group.required) return@FeedSelectableFilterChip
                        val next = draft.filters.toMutableMap()
                        if (selected) next.remove(group.id) else next[group.id] = listOf(option.id)
                        onDraftChange(draft.copy(filters = next))
                    },
                    onExcludeToggle = {},
                )
            }
        }
    }
}

@Composable
private fun FeedMultiFilterGroupSection(
    group: FeedFilterGroup.Multi,
    draft: FeedFilterSortSelection,
    onDraftChange: (FeedFilterSortSelection) -> Unit,
) {
    if (group.options.isEmpty()) return
    val included = draft.filters[group.id].orEmpty()
    val excluded = draft.excludedFilters[group.id].orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = group.title,
                style = typography.titleSmall,
                color = colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (group.supportsExclude) {
                Text(
                    text = "Hold to exclude",
                    style = typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            group.options.forEach { option ->
                val mode = when (option.id) {
                    in excluded -> ChipFilterMode.Excluded
                    in included -> ChipFilterMode.Included
                    else -> ChipFilterMode.None
                }
                FeedSelectableFilterChip(
                    label = option.title,
                    mode = mode,
                    count = option.count,
                    supportsExclude = group.supportsExclude,
                    onClick = {
                        onDraftChange(toggleMultiDraftOption(draft, group, option, excludeGesture = false))
                    },
                    onExcludeToggle = {
                        onDraftChange(toggleMultiDraftOption(draft, group, option, excludeGesture = true))
                    },
                )
            }
        }
    }
}

private fun toggleMultiDraftOption(
    draft: FeedFilterSortSelection,
    group: FeedFilterGroup.Multi,
    option: FeedFilterOption,
    excludeGesture: Boolean,
): FeedFilterSortSelection {
    val toggled = toggleMultiFilterOption(
        currentIncluded = draft.filters,
        currentExcluded = draft.excludedFilters,
        groupId = group.id,
        optionId = option.id,
        supportsExclude = group.supportsExclude,
        excludeGesture = excludeGesture,
    )
    return draft.copy(filters = toggled.included, excludedFilters = toggled.excluded)
}

@Composable
internal fun FeedSelectableFilterChip(
    label: String,
    mode: ChipFilterMode,
    count: Int?,
    supportsExclude: Boolean,
    onClick: () -> Unit,
    onExcludeToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val shape = RoundedCornerShape(8.dp)
    val containerColor = when (mode) {
        ChipFilterMode.None -> Color.Transparent
        ChipFilterMode.Included -> colorScheme.secondaryContainer
        ChipFilterMode.Excluded -> colorScheme.errorContainer
    }
    val contentColor = when (mode) {
        ChipFilterMode.None -> colorScheme.onSurfaceVariant
        ChipFilterMode.Included -> colorScheme.onSecondaryContainer
        ChipFilterMode.Excluded -> colorScheme.onErrorContainer
    }
    val border = if (mode == ChipFilterMode.None) {
        BorderStroke(1.dp, colorScheme.outlineVariant)
    } else {
        null
    }
    Surface(
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = border,
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .semantics {
                role = Role.Checkbox
                selected = mode != ChipFilterMode.None
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (supportsExclude) {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onExcludeToggle()
                    }
                } else {
                    null
                },
            ),
    ) {
        Row(
            modifier = Modifier.padding(
                start = if (mode != ChipFilterMode.None) 8.dp else 12.dp,
                end = if (count != null) 8.dp else 12.dp,
                top = 6.dp,
                bottom = 6.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (mode == ChipFilterMode.Included) {
                Icon(
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            } else if (mode == ChipFilterMode.Excluded) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close_small),
                    contentDescription = "Excluded",
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label,
                style = typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (count != null) {
                EchoCountBadge(
                    count = count,
                    selected = mode != ChipFilterMode.None,
                    excluded = mode == ChipFilterMode.Excluded,
                    animateCorner = false,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipState
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.EchoCountBadge
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_keyboard_arrow_down
import echo.client.generated.resources.ic_keyboard_arrow_up
import echo.client.generated.resources.ic_restart_alt
import echo.client.generated.resources.ic_swap_vert
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@Composable
private fun extensionFilterChipColors(): SelectableChipColors = FilterChipDefaults.filterChipColors(
    containerColor = Color.Transparent,
    selectedContainerColor = colorScheme.secondaryContainer,
    selectedLabelColor = colorScheme.onSecondaryContainer,
    selectedLeadingIconColor = colorScheme.onSecondaryContainer,
    selectedTrailingIconColor = colorScheme.onSecondaryContainer,
)

/**
 * Horizontally scrollable `FilterChip` bar rendered inside the expanded search bar results area.
 *
 * Displays the active sort chip (when non-default), any custom/negated/non-quick typed filter
 * tokens as removable chips, followed by quick `is:` and `has:` preset filter chips.
 */
@Composable
internal fun ExtensionSearchFilterBar(
    viewModel: ExtensionsViewModel,
    horizontalPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val parsed = viewModel.parsedSearchQuery
    val showAdultExtensions = viewModel.showAdultExtensions
    val quickSpecs = remember(showAdultExtensions) {
        ExtensionFilterCatalog.quickChips(showAdultExtensions)
    }
    val quickSpecSet = remember(quickSpecs) { quickSpecs.toSet() }
    val customActiveFilters = remember(parsed, quickSpecSet) {
        parsed.filters.filter { it.negated || it.spec == null || it.spec !in quickSpecSet }
    }
    val chipColors = extensionFilterChipColors()

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        LazyRow(
            modifier = modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (viewModel.isCustomSortActive) {
                item(key = "active-sort") {
                    val sortOption = viewModel.effectiveSortOption
                    val ascending = viewModel.effectiveSortAscending
                    TooltipFilterChip(
                        tooltipTitle = "sort:${sortOption.queryKey}",
                        tooltipDescription = sortOption.description,
                        selected = true,
                        chipColors = chipColors,
                        leadingIconRes = Res.drawable.ic_swap_vert,
                        labelText = "${sortOption.label}: ${sortOption.directionLabel(ascending)}",
                        onClick = { viewModel.filterSheetVisible = true },
                    )
                }
            }

            items(
                items = customActiveFilters,
                key = { filter -> "custom-${filter.range.first}-${filter.displayToken}" },
            ) { filter ->
                TooltipFilterChip(
                    tooltipTitle = filter.displayToken,
                    tooltipDescription = "Tap to remove filter",
                    selected = true,
                    chipColors = chipColors,
                    trailingIconRes = Res.drawable.ic_close_small,
                    trailingIconDescription = "Remove ${filter.displayToken}",
                    labelText = filter.displayToken,
                    onClick = { viewModel.removeFilter(filter) },
                )
            }

            items(
                items = quickSpecs,
                key = { spec -> "quick-${spec.token}" },
            ) { spec ->
                val selected = parsed.isSpecSelected(spec)
                TooltipFilterChip(
                    tooltipTitle = "${spec.label} (${spec.token})",
                    tooltipDescription = spec.description,
                    selected = selected,
                    chipColors = chipColors,
                    leadingIconRes = if (selected) Res.drawable.ic_check else null,
                    labelText = spec.token,
                    onClick = { viewModel.toggleFilter(spec) },
                )
            }
        }
    }
}

/**
 * Detailed Material 3 modal bottom sheet exposing all extension search filters (with descriptions,
 * `is:`/`has:`/`tag:` syntax tokens, and live match counts) plus sorting options and direction.
 */
@Composable
internal fun ExtensionFilterSortSheet(
    viewModel: ExtensionsViewModel,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismiss = rememberSafeEchoSheetDismiss(sheetState, onDismiss)

    val showAdultExtensions = viewModel.showAdultExtensions
    val rawExtensions = viewModel.extensionComponent.extensions
    val rawNotInstalled = viewModel.extensionComponent.notInstalledExtensions
    val parsed = viewModel.parsedSearchQuery
    val hasAdultFilter = parsed.hasAdultContentFilter
    val poolInstalled = remember(rawExtensions, showAdultExtensions, hasAdultFilter) {
        rawExtensions.filter { it.adultContent.matchesExtensionSearchPool(showAdultExtensions, hasAdultFilter) }
    }
    val poolNotInstalled = remember(rawNotInstalled, showAdultExtensions, hasAdultFilter) {
        rawNotInstalled.filter { it.adultContent.matchesExtensionSearchPool(showAdultExtensions, hasAdultFilter) }
    }
    val searchResults = viewModel.searchResults
    val filterContext = viewModel.filterContext
    val availableTags = viewModel.availableTags

    val specCounts = remember(
        poolInstalled,
        poolNotInstalled,
        rawExtensions,
        rawNotInstalled,
        showAdultExtensions,
        filterContext,
    ) {
        ExtensionFilterCatalog.all.associateWith { spec ->
            val useFullForContentRating =
                spec.category == ExtensionFilterCategory.ContentRating && showAdultExtensions
            val installedSource = if (useFullForContentRating) rawExtensions else poolInstalled
            val notInstalledSource = if (useFullForContentRating) rawNotInstalled else poolNotInstalled
            installedSource.count { ext -> spec.predicate(filterContext, ext) } +
                notInstalledSource.count { ext -> spec.availablePredicate(filterContext, ext) }
        }
    }
    val tagCounts = remember(poolInstalled, poolNotInstalled, availableTags) {
        availableTags.associateWith { tag ->
            poolInstalled.count { ext -> ext.entry.tags.any { it.equals(tag, ignoreCase = true) } } +
                poolNotInstalled.count { ext -> ext.tags.any { it.equals(tag, ignoreCase = true) } }
        }
    }
    val customTypedFilters = remember(parsed) {
        parsed.filters.filter {
            it.negated || (it.spec == null && it.dynamicKind != DynamicFilterKind.Tag)
        }
    }
    val chipColors = extensionFilterChipColors()

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 680.dp),
        ) {
            EchoSheetHeader(
                title = "Filter & sort",
                subtitle = "${searchResults.size} of ${poolInstalled.size + poolNotInstalled.size}",
                onDismiss = dismiss,
                contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                trailingContent = {
                    FilterResetButton(
                        enabled = viewModel.activeFilterAndSortCount > 0,
                        onClick = viewModel::resetFiltersAndSort,
                    )
                },
            )
            HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
            FilterSortSheetBody(
                viewModel = viewModel,
                parsed = parsed,
                showAdultExtensions = showAdultExtensions,
                customTypedFilters = customTypedFilters,
                specCounts = specCounts,
                availableTags = availableTags,
                tagCounts = tagCounts,
                chipColors = chipColors,
            )
        }
    }
}

@Composable
private fun FilterSortSheetBody(
    viewModel: ExtensionsViewModel,
    parsed: ParsedExtensionSearchQuery,
    showAdultExtensions: Boolean,
    customTypedFilters: List<ParsedExtensionFilter>,
    specCounts: Map<ExtensionFilterSpec, Int>,
    availableTags: List<String>,
    tagCounts: Map<String, Int>,
    chipColors: SelectableChipColors,
) {
    var capabilitiesExpanded by remember { mutableStateOf(false) }
    var tagsExpanded by remember { mutableStateOf(false) }
    val chipCategories = remember(showAdultExtensions) {
        buildList {
            add(ExtensionFilterCategory.UpdateStatus)
            add(ExtensionFilterCategory.InstallSource)
            add(ExtensionFilterCategory.RuntimeAndType)
            add(ExtensionFilterCategory.Status)
            if (showAdultExtensions) add(ExtensionFilterCategory.ContentRating)
        }
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val activeQueryPreview = viewModel.activeSearchQuery
            if (activeQueryPreview.isNotEmpty()) {
                ActiveQueryPreviewCard(query = activeQueryPreview)
            }
            if (customTypedFilters.isNotEmpty()) {
                CustomTypedFiltersSection(
                    filters = customTypedFilters,
                    chipColors = chipColors,
                    onRemove = viewModel::removeFilter,
                )
            }
            SortOptionsSection(
                activeSort = viewModel.effectiveSortOption,
                activeAscending = viewModel.effectiveSortAscending,
                chipColors = chipColors,
                onSelectSort = viewModel::selectSort,
                onToggleDirection = viewModel::toggleSortDirection,
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 24.dp),
                color = colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            chipCategories.forEach { category ->
                val specs = ExtensionFilterCatalog.byCategory[category].orEmpty()
                if (specs.isNotEmpty()) {
                    FilterCategorySection(
                        category = category,
                        specs = specs,
                        parsed = parsed,
                        specCounts = specCounts,
                        chipColors = chipColors,
                        onToggleFilter = viewModel::toggleFilter,
                    )
                }
            }
            CollapsibleCapabilitiesAndTagsSection(
                parsed = parsed,
                specCounts = specCounts,
                availableTags = availableTags,
                tagCounts = tagCounts,
                capabilitiesExpanded = capabilitiesExpanded,
                tagsExpanded = tagsExpanded,
                chipColors = chipColors,
                onToggleCapabilities = { capabilitiesExpanded = !capabilitiesExpanded },
                onToggleTags = { tagsExpanded = !tagsExpanded },
                onToggleFilter = viewModel::toggleFilter,
                onToggleTag = viewModel::toggleTagFilter,
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun ActiveQueryPreviewCard(query: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
    ) {
        Text(
            text = query,
            style = typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            color = colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun CustomTypedFiltersSection(
    filters: List<ParsedExtensionFilter>,
    chipColors: SelectableChipColors,
    onRemove: (ParsedExtensionFilter) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterSectionHeader(title = "Custom filters", syntaxPrefix = null)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            filters.forEach { filter ->
                TooltipFilterChip(
                    tooltipTitle = filter.displayToken,
                    tooltipDescription = "Tap to remove filter",
                    selected = true,
                    chipColors = chipColors,
                    trailingIconRes = Res.drawable.ic_close_small,
                    trailingIconDescription = "Remove ${filter.displayToken}",
                    labelText = filter.displayToken,
                    onClick = { onRemove(filter) },
                )
            }
        }
    }
}

@Composable
private fun SortOptionsSection(
    activeSort: ExtensionSortOption,
    activeAscending: Boolean,
    chipColors: SelectableChipColors,
    onSelectSort: (ExtensionSortOption) -> Unit,
    onToggleDirection: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterSectionHeader(
                title = "Sort by",
                syntaxPrefix = "sort:",
                modifier = Modifier.weight(1f),
            )
            if (activeSort != ExtensionSortOption.CustomOrder) {
                Spacer(Modifier.width(8.dp))
                TooltipFilterChip(
                    tooltipTitle = activeSort.directionLabel(activeAscending),
                    tooltipDescription = "Reverse sort direction",
                    selected = true,
                    chipColors = chipColors,
                    leadingIconRes = if (activeAscending) {
                        Res.drawable.ic_keyboard_arrow_up
                    } else {
                        Res.drawable.ic_keyboard_arrow_down
                    },
                    leadingIconDescription = "Toggle sort direction",
                    labelText = activeSort.directionLabel(activeAscending),
                    onClick = onToggleDirection,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExtensionSortOption.entries.forEach { option ->
                val selected = activeSort == option
                TooltipFilterChip(
                    tooltipTitle = "sort:${option.queryKey}",
                    tooltipDescription = option.description,
                    selected = selected,
                    chipColors = chipColors,
                    leadingIconRes = if (selected) Res.drawable.ic_check else null,
                    labelText = option.label,
                    onClick = { onSelectSort(option) },
                )
            }
        }
    }
}

@Composable
private fun FilterCategorySection(
    category: ExtensionFilterCategory,
    specs: List<ExtensionFilterSpec>,
    parsed: ParsedExtensionSearchQuery,
    specCounts: Map<ExtensionFilterSpec, Int>,
    chipColors: SelectableChipColors,
    onToggleFilter: (ExtensionFilterSpec) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterSectionHeader(title = category.title, syntaxPrefix = category.syntaxPrefix)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            specs.forEach { spec ->
                FilterCountChip(
                    label = spec.label,
                    count = specCounts[spec] ?: 0,
                    selected = parsed.isSpecSelected(spec),
                    tooltipTitle = spec.token,
                    tooltipDescription = spec.description,
                    chipColors = chipColors,
                    onClick = { onToggleFilter(spec) },
                )
            }
        }
    }
}

@Composable
private fun CollapsibleCapabilitiesAndTagsSection(
    parsed: ParsedExtensionSearchQuery,
    specCounts: Map<ExtensionFilterSpec, Int>,
    availableTags: List<String>,
    tagCounts: Map<String, Int>,
    capabilitiesExpanded: Boolean,
    tagsExpanded: Boolean,
    chipColors: SelectableChipColors,
    onToggleCapabilities: () -> Unit,
    onToggleTags: () -> Unit,
    onToggleFilter: (ExtensionFilterSpec) -> Unit,
    onToggleTag: (String) -> Unit,
) {
    val capabilitySpecs = ExtensionFilterCatalog.byCategory[ExtensionFilterCategory.Capabilities].orEmpty()
    if (capabilitySpecs.isEmpty() && availableTags.isEmpty()) return

    val expandEnter = expandVertically(motionScheme.defaultSpatialSpec()) + fadeIn(motionScheme.defaultEffectsSpec())
    val collapseExit = shrinkVertically(motionScheme.defaultSpatialSpec()) + fadeOut(motionScheme.defaultEffectsSpec())

    Column {
        if (capabilitySpecs.isNotEmpty()) {
            val selectedCapabilitiesCount = capabilitySpecs.count { parsed.isSpecSelected(it) }
            CollapsibleFilterSectionHeader(
                title = ExtensionFilterCategory.Capabilities.title,
                syntaxPrefix = ExtensionFilterCategory.Capabilities.syntaxPrefix,
                selectedCount = selectedCapabilitiesCount,
                expanded = capabilitiesExpanded,
                onToggle = onToggleCapabilities,
            )
            AnimatedVisibility(visible = capabilitiesExpanded, enter = expandEnter, exit = collapseExit) {
                CapabilityChipsFlowRow(
                    capabilitySpecs = capabilitySpecs,
                    parsed = parsed,
                    specCounts = specCounts,
                    chipColors = chipColors,
                    onToggleFilter = onToggleFilter,
                )
            }
        }

        if (availableTags.isNotEmpty()) {
            val selectedTagsCount = availableTags.count { parsed.isTagSelected(it) }
            CollapsibleFilterSectionHeader(
                title = "Tags",
                syntaxPrefix = "tag:",
                selectedCount = selectedTagsCount,
                expanded = tagsExpanded,
                onToggle = onToggleTags,
            )
            AnimatedVisibility(visible = tagsExpanded, enter = expandEnter, exit = collapseExit) {
                TagChipsFlowRow(
                    availableTags = availableTags,
                    parsed = parsed,
                    tagCounts = tagCounts,
                    chipColors = chipColors,
                    onToggleTag = onToggleTag,
                )
            }
        }
    }
}

@Composable
private fun FilterResetButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, enabled = enabled) {
        Icon(
            painter = painterResource(Res.drawable.ic_restart_alt),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text("Reset")
    }
}

@Composable
private fun CapabilityChipsFlowRow(
    capabilitySpecs: List<ExtensionFilterSpec>,
    parsed: ParsedExtensionSearchQuery,
    specCounts: Map<ExtensionFilterSpec, Int>,
    chipColors: SelectableChipColors,
    onToggleFilter: (ExtensionFilterSpec) -> Unit,
) {
    FlowRow(
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        capabilitySpecs.forEach { spec ->
            FilterCountChip(
                label = spec.label,
                count = specCounts[spec] ?: 0,
                selected = parsed.isSpecSelected(spec),
                tooltipTitle = spec.token,
                tooltipDescription = spec.description,
                chipColors = chipColors,
                onClick = { onToggleFilter(spec) },
            )
        }
    }
}

@Composable
private fun TagChipsFlowRow(
    availableTags: List<String>,
    parsed: ParsedExtensionSearchQuery,
    tagCounts: Map<String, Int>,
    chipColors: SelectableChipColors,
    onToggleTag: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        availableTags.forEach { tag ->
            FilterCountChip(
                label = tag,
                count = tagCounts[tag] ?: 0,
                selected = parsed.isTagSelected(tag),
                tooltipTitle = "tag:$tag",
                tooltipDescription = "Extensions tagged \"$tag\"",
                chipColors = chipColors,
                onClick = { onToggleTag(tag) },
            )
        }
    }
}

@Composable
private fun TooltipFilterChip(
    tooltipTitle: String,
    tooltipDescription: String,
    selected: Boolean,
    chipColors: SelectableChipColors,
    labelText: String,
    onClick: () -> Unit,
    leadingIconRes: DrawableResource? = null,
    leadingIconDescription: String? = null,
    trailingIconRes: DrawableResource? = null,
    trailingIconDescription: String? = null,
) {
    ChipTooltip(
        title = tooltipTitle,
        description = tooltipDescription,
    ) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            shapes = FilterChipDefaults.shapes(),
            colors = chipColors,
            border = FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = selected,
                borderColor = colorScheme.outlineVariant,
            ),
            leadingIcon = leadingIconRes?.let { iconRes ->
                {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = leadingIconDescription,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                }
            },
            trailingIcon = trailingIconRes?.let { iconRes ->
                {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = trailingIconDescription,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                }
            },
            label = { Text(text = labelText, maxLines = 1) },
        )
    }
}

private const val CHIP_TOOLTIP_HOVER_DELAY_MS = 500L
private val ChipTooltipWarmWindow = 350.milliseconds

private class TooltipHoverCoordinator {
    private var activeCount = 0
    private var lastDismissedAt: TimeMark? = null

    fun isWarm(): Boolean =
        activeCount > 0 || (lastDismissedAt?.elapsedNow() ?: Duration.INFINITE) < ChipTooltipWarmWindow

    fun onShown() {
        activeCount++
    }

    fun onDismissed(warm: Boolean) {
        if (activeCount > 0) activeCount--
        lastDismissedAt = if (warm) TimeSource.Monotonic.markNow() else null
    }
}

private val LocalTooltipHoverCoordinator = staticCompositionLocalOf { TooltipHoverCoordinator() }

@Composable
internal fun ChipTooltip(
    title: String,
    description: String,
    content: @Composable () -> Unit,
) {
    val tooltipState = rememberTooltipState()
    val hoverCoordinator = LocalTooltipHoverCoordinator.current
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            positioning = TooltipAnchorPosition.Above,
        ),
        tooltip = {
            PlainTooltip {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = description,
                        style = typography.bodySmall,
                    )
                }
            }
        },
        state = tooltipState,
        enableUserInput = false,
        modifier = Modifier
            .pointerInput(tooltipState) { handleTouchLongPressTooltip(tooltipState) }
            .pointerInput(tooltipState, hoverCoordinator) {
                handleMouseHoverTooltip(tooltipState, hoverCoordinator)
            },
        content = content,
    )
}

private suspend fun PointerInputScope.handleTouchLongPressTooltip(
    tooltipState: TooltipState,
) = coroutineScope {
    val scope = this
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
        if (down.type != PointerType.Touch && down.type != PointerType.Stylus) return@awaitEachGesture
        val longPressed = try {
            withTimeout(viewConfiguration.longPressTimeoutMillis) {
                waitForUpOrCancellation(pass = PointerEventPass.Main)
            }
            false
        } catch (_: PointerEventTimeoutCancellationException) {
            true
        }
        if (longPressed) {
            scope.launch { tooltipState.show(MutatePriority.UserInput) }
            waitForUpOrCancellation(pass = PointerEventPass.Initial)?.consume()
        }
    }
}

private suspend fun PointerInputScope.handleMouseHoverTooltip(
    tooltipState: TooltipState,
    hoverCoordinator: TooltipHoverCoordinator,
) = coroutineScope {
    val scope = this
    var hoverJob: Job? = null
    var keepWarmOnDismiss = true
    fun launchHoverTooltip(): Job = scope.launch {
        if (!hoverCoordinator.isWarm()) {
            delay(CHIP_TOOLTIP_HOVER_DELAY_MS.milliseconds)
        }
        hoverCoordinator.onShown()
        try {
            tooltipState.show(MutatePriority.UserInput)
        } finally {
            hoverCoordinator.onDismissed(warm = keepWarmOnDismiss)
        }
    }
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            if (event.changes.firstOrNull()?.type != PointerType.Mouse) continue
            when (event.type) {
                PointerEventType.Enter -> {
                    hoverJob?.cancel()
                    keepWarmOnDismiss = true
                    hoverJob = launchHoverTooltip()
                }
                PointerEventType.Exit -> {
                    keepWarmOnDismiss = true
                    hoverJob?.cancel()
                    hoverJob = null
                    tooltipState.dismiss()
                }
                PointerEventType.Press -> {
                    keepWarmOnDismiss = false
                    hoverJob?.cancel()
                    hoverJob = null
                    tooltipState.dismiss()
                }
            }
        }
    }
}

@Composable
private fun FilterCountChip(
    label: String,
    count: Int,
    selected: Boolean,
    tooltipTitle: String,
    tooltipDescription: String,
    chipColors: SelectableChipColors,
    onClick: () -> Unit,
) {
    ChipTooltip(
        title = tooltipTitle,
        description = tooltipDescription,
    ) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            shapes = FilterChipDefaults.shapes(),
            colors = chipColors,
            border = FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = selected,
                borderColor = colorScheme.outlineVariant,
            ),
            horizontalArrangement = Arrangement.spacedBy(0.dp),
            contentPadding = PaddingValues(horizontal = 6.dp),
            leadingIcon = if (selected) {
                { FilterCountChipSelectedIcon() }
            } else {
                null
            },
            label = { FilterCountChipLabel(label = label, count = count, selected = selected) },
        )
    }
}

@Composable
private fun FilterCountChipSelectedIcon() {
    Icon(
        painter = painterResource(Res.drawable.ic_check),
        contentDescription = null,
        modifier = Modifier
            .padding(start = 2.dp, end = 6.dp)
            .size(FilterChipDefaults.IconSize),
    )
}

@Composable
private fun FilterCountChipLabel(
    label: String,
    count: Int,
    selected: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            maxLines = 1,
            modifier = Modifier.padding(
                start = if (selected) 0.dp else 10.dp,
                end = if (count > 0) 8.dp else 10.dp,
            ),
        )
        if (count > 0) {
            EchoCountBadge(count = count, selected = selected)
        }
    }
}

@Composable
private fun CollapsibleFilterSectionHeader(
    title: String,
    syntaxPrefix: String?,
    selectedCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motionScheme.defaultSpatialSpec(),
        label = "$title section chevron",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onToggle)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterSectionHeader(
            title = title,
            syntaxPrefix = syntaxPrefix,
            modifier = Modifier.weight(1f),
        )
        if (selectedCount > 0) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(colorScheme.secondaryContainer)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = selectedCount.toString(),
                    style = typography.labelSmall,
                    color = colorScheme.onSecondaryContainer,
                )
            }
        }
        Icon(
            painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
            contentDescription = if (expanded) "Collapse $title" else "Expand $title",
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer { rotationZ = chevronRotation },
        )
    }
}

@Composable
private fun FilterSectionHeader(
    title: String,
    syntaxPrefix: String?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colorScheme.onSurface,
        )
        if (syntaxPrefix != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(colorScheme.surfaceContainerHighest)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = syntaxPrefix,
                    style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

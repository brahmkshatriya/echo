package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SearchBarColors
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarScrollBehavior
import androidx.compose.material3.SearchBarScrollState
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.CompactSearchBarSlot
import dev.brahmkshatriya.echo.app.ui.components.EchoCountBadge
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarBackButton
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarCollapsedHeight
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarCollapsedHeightWithSubtitle
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarExpandedExtraBottom
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarExpandedHeight
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarExpandedHeightWithSubtitle
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarTitleBottomPadding
import dev.brahmkshatriya.echo.app.ui.components.ExtensionHeaderBackdropBox
import dev.brahmkshatriya.echo.app.ui.components.LargeScreenSearchBarSlot
import dev.brahmkshatriya.echo.app.ui.components.MorphingDropdown
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_18_plus
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_keyboard_arrow_down
import echo.client.generated.resources.ic_link
import echo.client.generated.resources.ic_more_vert
import echo.client.generated.resources.ic_refresh
import echo.client.generated.resources.ic_tune
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

internal val ExtensionsHeaderShapeSeed = "extensions-list-header".hashCode()

@Composable
internal fun ExtensionsSearchScrollEffects(
    isLargeScreen: Boolean,
    searchBarScrollState: SearchBarScrollState,
    listState: LazyListState,
) {
    val searchSnapSpec = motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(isLargeScreen, searchBarScrollState, searchSnapSpec) {
        if (isLargeScreen) return@LaunchedEffect
        var settlingOffset = Float.NaN
        snapshotFlow {
            Triple(
                searchBarScrollState.scrollOffset,
                searchBarScrollState.scrollOffsetLimit,
                listState.isScrollInProgress,
            )
        }
            .filter { state ->
                state.third || settlingOffset.isNaN() || abs(state.first - settlingOffset) >= 0.5f
            }
            .collectLatest { state ->
                val offset = state.first
                val limit = state.second
                val scrolling = state.third
                settlingOffset = Float.NaN
                if (scrolling || limit >= 0f || offset >= 0f || offset <= limit) return@collectLatest
                val fraction = offset / limit
                if (fraction !in 0.01f..0.99f) return@collectLatest
                delay(180.milliseconds)
                val target = if (fraction < 0.5f) 0f else limit
                try {
                    AnimationState(initialValue = searchBarScrollState.scrollOffset).animateTo(
                        targetValue = target,
                        animationSpec = searchSnapSpec,
                    ) {
                        settlingOffset = value
                        searchBarScrollState.scrollOffset = value
                    }
                } finally {
                    settlingOffset = Float.NaN
                }
            }
    }
}

@Composable
internal fun ExtensionsTopBar(
    showBack: Boolean,
    showAdultExtensions: Boolean,
    isLargeScreen: Boolean,
    compactWindow: Boolean,
    headerShapeColors: List<Color>,
    topAndHorizontalInsets: WindowInsets,
    horizontalInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    searchBarState: SearchBarState,
    searchBarScrollState: SearchBarScrollState,
    searchBarScrollBehavior: SearchBarScrollBehavior,
    collapsedSearchBarColors: SearchBarColors,
    searchOutlineColor: Color,
    isContentScrolling: () -> Boolean,
    paneRootCoordinates: () -> LayoutCoordinates?,
    onCollapsedBoundsChanged: (Rect) -> Unit,
    onBackClick: () -> Unit,
    overflowMenuExpanded: Boolean,
    onOverflowMenuExpandedChange: (Boolean) -> Unit,
    storeCount: Int,
    onOpenStores: () -> Unit,
    onCheckUpdates: () -> Unit,
    onToggleAdultExtensions: (Boolean) -> Unit,
    collapsedSearchInputField: @Composable () -> Unit,
) {
    val hasSubtitle = showAdultExtensions
    val extraBottom = if (isLargeScreen) EchoTopBarExpandedExtraBottom else 0.dp
    val collapsedHeight = when {
        isLargeScreen || hasSubtitle -> EchoTopBarCollapsedHeightWithSubtitle
        else -> EchoTopBarCollapsedHeight
    }
    val expandedHeight = (
        if (hasSubtitle) EchoTopBarExpandedHeightWithSubtitle else EchoTopBarExpandedHeight
        ) + extraBottom
    val navIcon: (@Composable () -> Unit)? = if (showBack) {
        {
            EchoTopBarBackButton(
                visible = true,
                iconRes = Res.drawable.ic_back,
                contentDescription = "Back",
                onClick = onBackClick,
            )
        }
    } else {
        null
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        ExtensionHeaderBackdropBox(
            seed = ExtensionsHeaderShapeSeed,
            colors = headerShapeColors,
            scrollBehavior = scrollBehavior,
        ) { textBounds ->
            ScaledTopAppBar(
                title = "Extensions",
                subtitle = if (hasSubtitle) "18+ extensions" else null,
                icon = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_extension),
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(48.dp),
                    )
                },
                collapsedIconSize = 24.dp,
                navigationIcon = navIcon,
                actions = {
                    ExtensionOverflowMenuButton(
                        expanded = overflowMenuExpanded,
                        onExpandedChange = onOverflowMenuExpandedChange,
                        storeCount = storeCount,
                        showAdultExtensions = showAdultExtensions,
                        onOpenStores = onOpenStores,
                        onCheckUpdates = onCheckUpdates,
                        onToggleAdultExtensions = onToggleAdultExtensions,
                    )
                },
                collapsedHeight = collapsedHeight,
                expandedHeight = expandedHeight,
                titleBottomPadding = EchoTopBarTitleBottomPadding + extraBottom,
                hideOnScroll = compactWindow,
                windowInsets = topAndHorizontalInsets,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
                scrollBehavior = scrollBehavior,
                isContentScrolling = isContentScrolling,
                onExpandedTextBoundsMeasured = textBounds::update,
            )

            if (isLargeScreen) {
                LargeScreenSearchBarSlot(
                    searchBarState = searchBarState,
                    collapsedSearchBarColors = collapsedSearchBarColors,
                    searchOutlineColor = searchOutlineColor,
                    topAndHorizontalInsets = topAndHorizontalInsets,
                    scrollBehavior = scrollBehavior,
                    hideOnScroll = compactWindow,
                    inputField = collapsedSearchInputField,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }

        if (!isLargeScreen) {
            CompactSearchBarSlot(
                searchBarState = searchBarState,
                collapsedSearchBarColors = collapsedSearchBarColors,
                searchOutlineColor = searchOutlineColor,
                horizontalInsets = horizontalInsets,
                scrollBehavior = scrollBehavior,
                searchBarScrollState = searchBarScrollState,
                searchBarScrollBehavior = searchBarScrollBehavior,
                paneRootCoordinates = paneRootCoordinates,
                onCollapsedBoundsChanged = onCollapsedBoundsChanged,
                inputField = collapsedSearchInputField,
            )
        }
    }
}

@Composable
internal fun ExtensionsSearchInputField(
    expanded: Boolean,
    searchScaffold: PaneSearchScaffoldState,
    searchInputFieldColors: TextFieldColors,
    viewModel: ExtensionsViewModel,
    shape: Shape = SearchBarDefaults.inputFieldShape,
) {
    val scope = rememberCoroutineScope()
    val openFilters: () -> Unit = {
        if (expanded) {
            viewModel.filterSheetVisible = true
        } else {
            scope.launch {
                searchScaffold.searchBarState.animateToExpanded()
                viewModel.filterSheetVisible = true
            }
        }
    }
    EchoPaneSearchInputField(
        expanded = expanded,
        scaffoldState = searchScaffold,
        colors = searchInputFieldColors,
        placeholderText = "Search extensions",
        searchContentDescription = "Search extensions",
        shape = shape,
        onSearch = { submitted ->
            if (expanded) {
                viewModel.extensionComponent.addExtensionSearchHistory(submitted)
            }
        },
        extraTrailingActions = {
            ExtensionFilterToolbarButton(
                filterCount = viewModel.activeFilterAndSortCount,
                onClick = openFilters,
            )
        },
    )
}

@Composable
private fun ExtensionFilterToolbarButton(
    filterCount: Int,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
    ) {
        BadgedBox(
            badge = {
                if (filterCount > 0) {
                    Badge { Text(filterCount.toString()) }
                }
            },
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_tune),
                contentDescription = "Filter and sort",
                tint = if (filterCount > 0) colorScheme.primary else LocalContentColor.current,
            )
        }
    }
}

@Composable
internal fun ExtensionOverflowMenuButton(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    storeCount: Int,
    showAdultExtensions: Boolean,
    onOpenStores: () -> Unit,
    onCheckUpdates: () -> Unit,
    onToggleAdultExtensions: (Boolean) -> Unit,
) {
    MorphingDropdown(
        expanded = expanded,
        onExpandedChange = onExpandedChange,
        collapsedCornerRadius = 20.dp,
        collapsedContainerColor = MenuDefaults.groupStandardContainerColor.copy(alpha = 0f),
        collapsedBorderColor = null,
        anchorContent = { anchorModifier ->
            IconButton(
                onClick = { onExpandedChange(!expanded) },
                shapes = IconButtonDefaults.shapes(),
                modifier = anchorModifier,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_more_vert),
                    contentDescription = "More options",
                )
            }
        },
        collapsedOverlayContent = {
            Icon(
                painter = painterResource(Res.drawable.ic_more_vert),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
            )
        },
    ) {
        val count = 3
        var nextIndex = 0
        val storeCountBadge: (@Composable () -> Unit)? = if (storeCount > 0) {
            {
                EchoCountBadge(
                    count = storeCount,
                    selected = false,
                    selectedContentColor = LocalContentColor.current,
                )
            }
        } else {
            null
        }
        DropdownMenuItem(
            onClick = {
                onExpandedChange(false)
                onOpenStores()
            },
            text = { Text("Extension stores") },
            shape = MenuDefaults.itemShape(index = nextIndex++, count = count).shape,
            leadingIcon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_link),
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(MenuDefaults.LeadingIconSize),
                )
            },
            trailingContent = storeCountBadge,
        )
        DropdownMenuItem(
            onClick = {
                onExpandedChange(false)
                onCheckUpdates()
            },
            text = { Text("Check for updates") },
            shape = MenuDefaults.itemShape(index = nextIndex++, count = count).shape,
            leadingIcon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_refresh),
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(MenuDefaults.LeadingIconSize),
                )
            },
        )
        DropdownMenuItem(
            onClick = {
                onExpandedChange(false)
                onToggleAdultExtensions(!showAdultExtensions)
            },
            text = { Text("18+ extensions") },
            shape = MenuDefaults.itemShape(index = nextIndex, count = count).shape,
            leadingIcon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_18_plus),
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(MenuDefaults.LeadingIconSize),
                )
            },
            trailingContent = {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    Checkbox(
                        checked = showAdultExtensions,
                        onCheckedChange = null,
                    )
                }
            },
        )
    }
}

@Composable
internal fun ExtensionCategoryFilterDropdown(
    selectedCategory: ExtensionListCategory?,
    totalCount: Int,
    categoryCounts: Map<ExtensionListCategory, Int>,
    onSelect: (ExtensionListCategory?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motionScheme.defaultSpatialSpec(),
        label = "Extension category filter chevron",
    )
    val options: List<ExtensionListCategory?> = remember {
        listOf(null) + ExtensionListCategory.entries
    }
    val hasSelection = selectedCategory != null
    val selectedLabel = selectedCategory?.label ?: "All"

    MorphingDropdown(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        collapsedCornerRadius = if (hasSelection) 16.dp else 12.dp,
        collapsedContainerColor = if (hasSelection) colorScheme.tertiaryContainer else colorScheme.surfaceContainer,
        collapsedBorderColor = if (hasSelection) null else colorScheme.outlineVariant,
        anchorContent = { anchorModifier ->
            CategoryFilterChip(
                label = selectedLabel,
                selected = hasSelection,
                chevronRotation = chevronRotation,
                chevronDescription = if (expanded) "Collapse filter menu" else "Expand filter menu",
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = Color.Transparent,
                    selectedContainerColor = colorScheme.tertiaryContainer,
                    selectedLabelColor = colorScheme.onTertiaryContainer,
                    selectedTrailingIconColor = colorScheme.onTertiaryContainer,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = hasSelection,
                ),
                onClick = { expanded = !expanded },
                modifier = anchorModifier,
            )
        },
        collapsedOverlayContent = {
            CategoryFilterChip(
                label = selectedLabel,
                selected = hasSelection,
                chevronRotation = chevronRotation,
                chevronDescription = null,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = Color.Transparent,
                    selectedContainerColor = Color.Transparent,
                    labelColor = colorScheme.onSurfaceVariant,
                    iconColor = colorScheme.onSurfaceVariant,
                    selectedLabelColor = colorScheme.onTertiaryContainer,
                    selectedTrailingIconColor = colorScheme.onTertiaryContainer,
                ),
                border = null,
                onClick = { expanded = !expanded },
            )
        },
    ) {
        options.forEachIndexed { index, category ->
            val isSelected = selectedCategory == category
            val label = category?.label ?: "All"
            val count = if (category == null) totalCount else categoryCounts[category] ?: 0
            val countBadge: (@Composable () -> Unit)? = if (count > 0) {
                {
                    EchoCountBadge(
                        count = count,
                        selected = isSelected,
                        selectedContentColor = LocalContentColor.current,
                    )
                }
            } else {
                null
            }
            SelectableDropdownMenuItem(
                selected = isSelected,
                onClick = {
                    onSelect(category)
                    expanded = false
                },
                text = { Text(label) },
                shapes = MenuDefaults.itemShape(index = index, count = options.size),
                colors = MenuDefaults.selectableItemColors(
                    selectedContainerColor = colorScheme.tertiaryContainer,
                    selectedTextColor = colorScheme.onTertiaryContainer,
                    selectedLeadingIconColor = colorScheme.onTertiaryContainer,
                    selectedTrailingContentColor = colorScheme.onTertiaryContainer,
                ),
                selectedLeadingIcon = {
                    val iconModifier = Modifier.padding(end = 4.dp).size(MenuDefaults.LeadingIconSize)
                    Icon(
                        painter = painterResource(Res.drawable.ic_check),
                        contentDescription = null,
                        modifier = iconModifier,
                    )
                },
                trailingContent = countBadge,
            )
        }
    }
}

@Composable
private fun CategoryFilterChip(
    label: String,
    selected: Boolean,
    chevronRotation: Float,
    chevronDescription: String?,
    colors: SelectableChipColors,
    border: BorderStroke?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            shapes = FilterChipDefaults.shapes(),
            colors = colors,
            border = border,
            label = {
                Text(
                    text = label,
                    maxLines = 1,
                    softWrap = false,
                )
            },
            trailingIcon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
                    contentDescription = chevronDescription,
                    modifier = Modifier
                        .size(FilterChipDefaults.IconSize)
                        .graphicsLayer { rotationZ = chevronRotation },
                )
            },
            modifier = modifier,
        )
    }
}

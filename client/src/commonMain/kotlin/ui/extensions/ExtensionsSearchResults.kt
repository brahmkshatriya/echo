package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.CardColors
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_history
import echo.client.generated.resources.ic_restart_alt
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun ExtensionsSearchResults(
    viewModel: ExtensionsViewModel,
    cardColors: CardColors,
    selectedDetailCardColors: CardColors,
    activeDetailExtensionId: String?,
    fillHeight: Boolean,
    bottomSpacerHeight: Dp = 0.dp,
    onOpenExtension: (ManagedExtension) -> Unit,
    onOpenContentExtension: (ManagedExtension) -> Unit,
    onCollapseSearch: () -> Unit,
    onMessage: (String) -> Unit = {},
) {
    val query = viewModel.activeSearchQuery
    val parsed = viewModel.parsedSearchQuery
    val results = viewModel.searchResults
    val visibleHistory = viewModel.visibleSearchHistory
    val searchListState = rememberLazyListState()

    Column(
        modifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
    ) {
        ExtensionSearchFilterBar(
            viewModel = viewModel,
            horizontalPadding = MaterialGroupDefaults.HorizontalPadding,
        )

        if (results.isEmpty() && visibleHistory.isEmpty()) {
            ExtensionsSearchEmptyState(
                query = query,
                hasActiveFilters = parsed.hasActiveFilters,
                canReset = parsed.hasActiveFilters || viewModel.isCustomSortActive,
                onReset = viewModel::resetFiltersAndSort,
            )
            return
        }

        Box(
            modifier = if (fillHeight) {
                Modifier.weight(1f).fillMaxWidth()
            } else {
                Modifier.fillMaxWidth()
            },
        ) {
            ExtensionsSearchResultsList(
                viewModel = viewModel,
                searchListState = searchListState,
                query = query,
                results = results,
                visibleHistory = visibleHistory,
                cardColors = cardColors,
                selectedDetailCardColors = selectedDetailCardColors,
                activeDetailExtensionId = activeDetailExtensionId,
                fillHeight = fillHeight,
                bottomSpacerHeight = bottomSpacerHeight,
                onOpenExtension = onOpenExtension,
                onOpenContentExtension = onOpenContentExtension,
                onCollapseSearch = onCollapseSearch,
                onMessage = onMessage,
            )

            val scrollbarBottomPadding = if (fillHeight) bottomSpacerHeight + 4.dp else 4.dp
            Box(modifier = Modifier.matchParentSize()) {
                LazyListFastScrollbar(
                    listState = searchListState,
                    resetKey = query,
                    gutterWidth = MaterialGroupDefaults.HorizontalPadding,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .fillMaxHeight()
                        .padding(top = 4.dp, bottom = scrollbarBottomPadding),
                )
            }
        }
    }
}

@Composable
private fun ExtensionsSearchEmptyState(
    query: String,
    hasActiveFilters: Boolean,
    canReset: Boolean,
    onReset: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = when {
                query.isEmpty() -> "No extensions found"
                hasActiveFilters -> "No extensions match your filters"
                else -> "No extensions matching \"$query\""
            },
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
        if (canReset) {
            TextButton(onClick = onReset) {
                Icon(
                    painter = painterResource(Res.drawable.ic_restart_alt),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Clear filters")
            }
        }
    }
}

@Composable
private fun ExtensionsSearchResultsList(
    viewModel: ExtensionsViewModel,
    searchListState: LazyListState,
    query: String,
    results: List<ExtensionSearchResult>,
    visibleHistory: List<String>,
    cardColors: CardColors,
    selectedDetailCardColors: CardColors,
    activeDetailExtensionId: String?,
    fillHeight: Boolean,
    bottomSpacerHeight: Dp,
    onOpenExtension: (ManagedExtension) -> Unit,
    onOpenContentExtension: (ManagedExtension) -> Unit,
    onCollapseSearch: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val availableUpdates = viewModel.extensionComponent.availableUpdates
    val updatingPackageIds = viewModel.extensionComponent.updatingPackageIds
    val installingPackageIds = viewModel.extensionComponent.installingPackageIds
    val recordSearchHistory = {
        if (query.isNotEmpty()) {
            viewModel.extensionComponent.addExtensionSearchHistory(query)
        }
    }

    LazyColumn(
        state = searchListState,
        modifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            top = 4.dp,
            bottom = if (fillHeight) {
                bottomSpacerHeight + MaterialGroupDefaults.HorizontalPadding
            } else {
                MaterialGroupDefaults.HorizontalPadding
            },
        ),
    ) {
        if (visibleHistory.isNotEmpty()) {
            searchHistoryGroup(
                searchListState = searchListState,
                visibleHistory = visibleHistory,
                hasResults = results.isNotEmpty(),
                cardColors = cardColors,
                onSelectEntry = { entry ->
                    viewModel.searchTextFieldState.setTextAndPlaceCursorAtEnd(entry)
                    viewModel.extensionComponent.addExtensionSearchHistory(entry)
                },
                onDeleteEntry = { entry ->
                    viewModel.extensionComponent.removeExtensionSearchHistory(entry)
                },
            )
        }

        if (results.isNotEmpty()) {
            searchResultsGroup(
                searchListState = searchListState,
                results = results,
                viewModel = viewModel,
                availableUpdates = availableUpdates,
                updatingPackageIds = updatingPackageIds,
                installingPackageIds = installingPackageIds,
                cardColors = cardColors,
                selectedDetailCardColors = selectedDetailCardColors,
                activeDetailExtensionId = activeDetailExtensionId,
                recordSearchHistory = recordSearchHistory,
                onOpenExtension = onOpenExtension,
                onOpenContentExtension = onOpenContentExtension,
                onCollapseSearch = onCollapseSearch,
                onMessage = onMessage,
            )
        }
    }
}

private fun LazyListScope.searchHistoryGroup(
    searchListState: LazyListState,
    visibleHistory: List<String>,
    hasResults: Boolean,
    cardColors: CardColors,
    onSelectEntry: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
) {
    materialGroup(
        lazyListState = searchListState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        visibleHistory.forEach { entry ->
            card(
                key = "search-history-$entry",
                contentType = "search-history",
                colors = cardColors,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                ExtensionSearchHistoryRow(
                    query = entry,
                    onClick = { onSelectEntry(entry) },
                    onDelete = { onDeleteEntry(entry) },
                )
            }
        }
    }
    if (hasResults) {
        item(key = "search-history-spacer", contentType = "spacer") {
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun LazyListScope.searchResultsGroup(
    searchListState: LazyListState,
    results: List<ExtensionSearchResult>,
    viewModel: ExtensionsViewModel,
    availableUpdates: Map<String, EchoAvailableUpdate>,
    updatingPackageIds: Set<String>,
    installingPackageIds: Set<String>,
    cardColors: CardColors,
    selectedDetailCardColors: CardColors,
    activeDetailExtensionId: String?,
    recordSearchHistory: () -> Unit,
    onOpenExtension: (ManagedExtension) -> Unit,
    onOpenContentExtension: (ManagedExtension) -> Unit,
    onCollapseSearch: () -> Unit,
    onMessage: (String) -> Unit,
) {
    materialGroup(
        lazyListState = searchListState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        ignoredStickyHeaderKeys = setOf("search-history-spacer"),
    ) {
        results.forEach { result ->
            val rowColors = when {
                result is ExtensionSearchResult.Installed && result.extension.id == activeDetailExtensionId ->
                    selectedDetailCardColors
                else -> cardColors
            }
            val contentType = when (result) {
                is ExtensionSearchResult.Installed ->
                    if (availableUpdates[result.extension.packageId] != null) "ext-update" else "ext-all"
                is ExtensionSearchResult.NotInstalled -> "ext-available"
            }
            card(
                key = result.key,
                contentType = contentType,
                colors = rowColors,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                ExtensionSearchResultRow(
                    result = result,
                    viewModel = viewModel,
                    availableUpdates = availableUpdates,
                    updatingPackageIds = updatingPackageIds,
                    installingPackageIds = installingPackageIds,
                    recordSearchHistory = recordSearchHistory,
                    onOpenExtension = onOpenExtension,
                    onOpenContentExtension = onOpenContentExtension,
                    onCollapseSearch = onCollapseSearch,
                    onMessage = onMessage,
                )
            }
        }
    }
}

@Composable
private fun ExtensionSearchResultRow(
    result: ExtensionSearchResult,
    viewModel: ExtensionsViewModel,
    availableUpdates: Map<String, EchoAvailableUpdate>,
    updatingPackageIds: Set<String>,
    installingPackageIds: Set<String>,
    recordSearchHistory: () -> Unit,
    onOpenExtension: (ManagedExtension) -> Unit,
    onOpenContentExtension: (ManagedExtension) -> Unit,
    onCollapseSearch: () -> Unit,
    onMessage: (String) -> Unit,
) {
    when (result) {
        is ExtensionSearchResult.Installed -> {
            val extension = result.extension
            val update = availableUpdates[extension.packageId]
            val openDetail = {
                recordSearchHistory()
                onCollapseSearch()
                onOpenExtension(extension)
            }
            if (update != null) {
                ExtensionUpdateRow(
                    extension = extension,
                    update = update,
                    isUpdating = extension.packageId in updatingPackageIds,
                    showAdultBadge = viewModel.showAdultExtensions,
                    onClick = openDetail,
                    onUpdate = { viewModel.updatePackage(extension.packageId, onError = onMessage) },
                )
            } else {
                val openContent: (() -> Unit)? = if (extension.isOpenableContent) {
                    {
                        recordSearchHistory()
                        onCollapseSearch()
                        onOpenContentExtension(extension)
                    }
                } else {
                    null
                }
                ExtensionListRow(
                    extension = extension,
                    reorderEnabled = false,
                    listCoordinates = { null },
                    showAdultBadge = viewModel.showAdultExtensions,
                    onClick = openDetail,
                    onOpen = openContent,
                    onDragStart = {},
                    onDrag = { _, _ -> },
                    onDragEnd = {},
                )
            }
        }

        is ExtensionSearchResult.NotInstalled -> {
            val extension = result.extension
            AvailableExtensionRow(
                extension = extension,
                isInstalling = extension.packageId in installingPackageIds,
                showAdultBadge = viewModel.showAdultExtensions,
                onInstall = {
                    recordSearchHistory()
                    viewModel.installAvailable(extension, onError = onMessage)
                },
            )
        }
    }
}

@Composable
private fun ExtensionSearchHistoryRow(
    query: String,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_history),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = query,
            style = typography.bodyMedium,
            color = colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onDelete,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_close_small),
                contentDescription = "Delete search \"$query\"",
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

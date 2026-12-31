package dev.brahmkshatriya.echo.app.ui.errors

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import dev.brahmkshatriya.echo.app.ui.rememberRestorableLazyListState
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.errors.buildCrashLogsZip
import dev.brahmkshatriya.echo.app.errors.suggestedCrashLogsZipFileName
import dev.brahmkshatriya.echo.app.errors.toErrorDetailsRequest
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.rememberBinaryFileSaver
import dev.brahmkshatriya.echo.app.platform.currentEpochMillis
import dev.brahmkshatriya.echo.app.storage.CrashLogEntry
import dev.brahmkshatriya.echo.app.storage.CrashLogSource
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.SwipeableSnackbarHost
import dev.brahmkshatriya.echo.app.ui.components.effectiveCollapsedFraction
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.popFrom
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_close
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CrashLogsPage(
    initialExtensionId: String? = null,
    initialAppOnly: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val extensionComponent = LocalExtensionComponent.current
    val openErrorDetails = LocalOpenErrorDetails.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val paneInfo = LocalPaneInfo.current
    val appSnackbarHostState = LocalSnackbarHostState.current
    val snackbarHostState = appSnackbarHostState ?: remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val database = extensionComponent.database
    val allEntriesNullable by remember(database) { database.crashLogs.observeAll() }
        .collectAsState(initial = null)
    val allEntries = allEntriesNullable.orEmpty()
    val installedById = remember(extensionComponent.extensions) {
        extensionComponent.extensions.associateBy { it.id }
    }

    var selectedFilter by remember(initialExtensionId, initialAppOnly) {
        mutableStateOf(
            when {
                !initialExtensionId.isNullOrBlank() -> CrashLogFilter.SpecificExtension(initialExtensionId)
                initialAppOnly -> CrashLogFilter.AppOnly
                else -> CrashLogFilter.All
            },
        )
    }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var isExporting by remember { mutableStateOf(false) }
    var pendingExportCount by remember { mutableIntStateOf(0) }
    var deletePrompt by remember { mutableStateOf<CrashLogsDeletePrompt?>(null) }

    val extensionOptions = remember(allEntries, installedById, initialExtensionId) {
        buildExtensionFilterOptions(
            entries = allEntries,
            installedById = installedById,
            pinnedExtensionId = initialExtensionId,
        )
    }
    val filteredEntries = remember(allEntries, selectedFilter) {
        allEntries.filter { selectedFilter.matches(it) }
    }
    val appCount = remember(allEntries) { allEntries.count { it.source == CrashLogSource.App } }
    val extensionCount = allEntries.size - appCount
    val filterLabel = remember(selectedFilter, extensionOptions) {
        selectedFilter.displayLabel(extensionOptions)
    }
    val isFiltered = selectedFilter != CrashLogFilter.All

    LaunchedEffect(filteredEntries) {
        if (selectedIds.isNotEmpty()) {
            val visibleIds = filteredEntries.mapTo(hashSetOf()) { it.id }
            val pruned = selectedIds.filterTo(linkedSetOf()) { it in visibleIds }
            if (pruned.size != selectedIds.size) {
                selectedIds = pruned
            }
        }
        if (filteredEntries.isEmpty() && selectionMode) {
            selectionMode = false
        }
    }

    val showMessage: (String) -> Unit = remember(scope, snackbarHostState) {
        { message ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message)
            }
        }
    }
    val zipSaver = rememberBinaryFileSaver(mimeType = "application/zip") { result ->
        isExporting = false
        val count = pendingExportCount
        pendingExportCount = 0
        result?.fold(
            onSuccess = { fileName ->
                val noun = if (count == 1) "crash log" else "crash logs"
                showMessage("Exported $count $noun to $fileName")
            },
            onFailure = { err ->
                showMessage(err.message ?: "Could not export crash logs")
            },
        )
    }

    val triggerExport: () -> Unit = {
        val targetEntries = if (selectionMode) {
            filteredEntries.filter { it.id in selectedIds }
        } else {
            filteredEntries
        }
        if (!isExporting && targetEntries.isNotEmpty()) {
            isExporting = true
            pendingExportCount = targetEntries.size
            val exportLabel = if (selectionMode) "Selected ($filterLabel)" else filterLabel
            val fileFilter = if (selectionMode) "selected" else filterLabel
            val extensionNames = installedById.mapValues { it.value.name }
            val extensionSdkVersions = installedById.mapValues { it.value.sdkVersion }
            scope.launch {
                exportCrashLogsZip(
                    entries = targetEntries,
                    extensionNames = extensionNames,
                    extensionSdkVersions = extensionSdkVersions,
                    exportLabel = exportLabel,
                    fileFilter = fileFilter,
                    onZipReady = zipSaver,
                    onError = { message ->
                        isExporting = false
                        pendingExportCount = 0
                        showMessage(message)
                    },
                )
            }
        }
    }

    val listState = rememberRestorableLazyListState(key = "crash-logs")
    val compactWindow = isCompactListWindow()
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        hideWhenCompact = compactWindow,
        persistKey = "crash-logs",
    )
    val fabExpanded by remember(listState, scrollBehavior) {
        derivedStateOf {
            scrollBehavior.effectiveCollapsedFraction < 0.05f &&
                listState.firstVisibleItemIndex == 0 &&
                listState.firstVisibleItemScrollOffset == 0
        }
    }
    val showBack = backStack != null && backStack.size > 1
    val isSecondaryPane = paneInfo.isMultiPane && !paneInfo.isFirst
    val navIconRes = if (isSecondaryPane) Res.drawable.ic_close else Res.drawable.ic_back
    val navDescription = if (isSecondaryPane) "Close" else "Back"
    val navigateBack: () -> Unit = remember(backStack, currentNavKey) {
        { backStack?.popFrom(currentNavKey) }
    }
    val topAndHorizontalInsets = WindowInsets.safeDrawing.paneOnly(
        paneInfo = paneInfo,
        top = true,
        start = true,
        end = true,
    )
    val horizontalInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, start = true, end = true)
    val bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true)
    val fabInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true, end = true)
    val exportFabVisible = if (selectionMode) selectedIds.isNotEmpty() else filteredEntries.isNotEmpty()

    val toggleItemSelection: (Long) -> Unit = { id ->
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }
    val exitSelectionMode: () -> Unit = {
        selectionMode = false
        selectedIds = emptySet()
    }
    val toggleSelectAll: () -> Unit = {
        val visibleIds = filteredEntries.mapTo(linkedSetOf()) { it.id }
        selectedIds = if (visibleIds.isNotEmpty() && selectedIds.containsAll(visibleIds)) {
            emptySet()
        } else {
            visibleIds
        }
    }

    val enterSelectionMode: () -> Unit = {
        selectionMode = true
        selectedIds = emptySet()
    }
    val requestDeleteAll: () -> Unit = {
        deletePrompt = CrashLogsDeletePrompt.ClearAll(
            filterLabel = if (isFiltered) filterLabel else null,
            filteredCount = filteredEntries.size,
            totalCount = allEntries.size,
        )
    }
    val requestDeleteSelected: () -> Unit = {
        if (selectedIds.isNotEmpty()) {
            deletePrompt = CrashLogsDeletePrompt.Selected(selectedIds.size)
        }
    }
    val selectFilter: (CrashLogFilter) -> Unit = { nextFilter ->
        selectedFilter = nextFilter
        if (selectionMode) {
            selectedIds = emptySet()
        }
    }
    val openEntryDetails: (CrashLogEntry) -> Unit = { entry ->
        val ext = entry.extensionId?.let { installedById[it] }
        openErrorDetails(entry.toErrorDetailsRequest(ext?.name, ext?.sdkVersion))
    }
    val startSelectionWith: (Long) -> Unit = { id ->
        selectionMode = true
        selectedIds += id
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = colorScheme.surfaceContainer,
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .topBarWheelScroll(scrollBehavior, expandOnly = true),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            snackbarHost = {
                if (appSnackbarHostState == null) {
                    SwipeableSnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.paneOnly(
                                paneInfo = paneInfo,
                                bottom = !exportFabVisible,
                                start = true,
                                end = true,
                            ),
                        ),
                    )
                }
            },
            topBar = {
                CrashLogsTopBar(
                    selectionMode = selectionMode,
                    selectedCount = selectedIds.size,
                    filteredCount = filteredEntries.size,
                    totalCount = allEntries.size,
                    filterLabel = filterLabel,
                    isFiltered = isFiltered,
                    showBack = showBack,
                    navIconRes = navIconRes,
                    navDescription = navDescription,
                    windowInsets = topAndHorizontalInsets,
                    scrollBehavior = scrollBehavior,
                    hideOnScroll = compactWindow,
                    isContentScrolling = { listState.isScrollInProgress },
                    onNavigateBack = navigateBack,
                    onEnterSelectionMode = enterSelectionMode,
                    onExitSelectionMode = exitSelectionMode,
                    onToggleSelectAll = toggleSelectAll,
                    onRequestDeleteAll = requestDeleteAll,
                    onRequestDeleteSelected = requestDeleteSelected,
                )
            },
            floatingActionButton = {
                CrashLogsExportFab(
                    visible = exportFabVisible,
                    expanded = fabExpanded,
                    isExporting = isExporting,
                    selectionMode = selectionMode,
                    selectedCount = selectedIds.size,
                    insets = fabInsets,
                    onClick = triggerExport,
                )
            },
        ) { innerPadding ->
            CrashLogsListBody(
                isLoading = allEntriesNullable == null,
                entries = filteredEntries,
                totalCount = allEntries.size,
                appCount = appCount,
                extensionCount = extensionCount,
                selectedFilter = selectedFilter,
                filterLabel = filterLabel,
                extensionOptions = extensionOptions,
                installedById = installedById,
                selectionMode = selectionMode,
                selectedIds = selectedIds,
                exportFabVisible = exportFabVisible,
                listState = listState,
                onSelectFilter = selectFilter,
                onOpenEntry = openEntryDetails,
                onToggleSelect = toggleItemSelection,
                onStartSelectionWith = startSelectionWith,
                modifier = Modifier
                    .fillMaxSize()
                    .feedScaffoldBodyPadding(
                        innerPadding = innerPadding,
                        bottomInsets = bottomInsets,
                        extraTop = { 8.dp * scrollBehavior.hiddenFraction },
                        extraBottom = MaterialGroupDefaults.HorizontalPadding,
                    )
                    .windowInsetsPadding(horizontalInsets),
            )
        }
    }

    val activeDeletePrompt = deletePrompt
    if (activeDeletePrompt != null) {
        CrashLogsDeleteDialogHost(
            prompt = activeDeletePrompt,
            selectedIds = selectedIds,
            selectedFilter = selectedFilter,
            filterLabel = filterLabel,
            extensionComponent = extensionComponent,
            scope = scope,
            onDismiss = { deletePrompt = null },
            onExitSelectionMode = exitSelectionMode,
            onMessage = showMessage,
        )
    }
}

@Composable
private fun CrashLogsDeleteDialogHost(
    prompt: CrashLogsDeletePrompt,
    selectedIds: Set<Long>,
    selectedFilter: CrashLogFilter,
    filterLabel: String,
    extensionComponent: ExtensionComponent,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
    onExitSelectionMode: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val launchDelete: (suspend () -> Unit, String, String) -> Unit = { action, successMsg, errorFallback ->
        onDismiss()
        onExitSelectionMode()
        scope.launch {
            runDeleteCrashAction(
                action = action,
                onSuccess = { onMessage(successMsg) },
                onFailure = { err -> onMessage(err.message ?: errorFallback) },
            )
        }
    }
    CrashLogsDeleteDialog(
        prompt = prompt,
        onDismiss = onDismiss,
        onConfirmDeleteSelected = {
            val idsToDelete = selectedIds.toList()
            val noun = if (idsToDelete.size == 1) "crash log" else "crash logs"
            launchDelete(
                { extensionComponent.runDetached { extensionComponent.database.crashLogs.deleteByIds(idsToDelete) } },
                "Deleted ${idsToDelete.size} $noun",
                "Could not delete crash logs",
            )
        },
        onConfirmDeleteFiltered = {
            launchDelete(
                { deleteCrashesForFilter(extensionComponent, selectedFilter) },
                "Cleared crash logs for $filterLabel",
                "Could not delete crash logs",
            )
        },
        onConfirmDeleteAll = {
            launchDelete(
                { extensionComponent.runDetached { extensionComponent.database.crashLogs.clearAll() } },
                "Cleared all crash logs",
                "Could not clear crash logs",
            )
        },
    )
}

@Composable
private fun CrashLogsListBody(
    isLoading: Boolean,
    entries: List<CrashLogEntry>,
    totalCount: Int,
    appCount: Int,
    extensionCount: Int,
    selectedFilter: CrashLogFilter,
    filterLabel: String,
    extensionOptions: List<CrashLogExtensionFilterOption>,
    installedById: Map<String, ManagedExtension>,
    selectionMode: Boolean,
    selectedIds: Set<Long>,
    exportFabVisible: Boolean,
    listState: LazyListState,
    onSelectFilter: (CrashLogFilter) -> Unit,
    onOpenEntry: (CrashLogEntry) -> Unit,
    onToggleSelect: (Long) -> Unit,
    onStartSelectionWith: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardColors: CardColors = MaterialGroupDefaults.surfaceCardColors()
    val selectedCardColors = CardDefaults.cardColors(
        containerColor = colorScheme.secondaryContainer.copy(alpha = 0.55f),
        contentColor = colorScheme.onSurface,
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    val nowMillis = remember(entries.size, entries.firstOrNull()?.id) { currentEpochMillis() }

    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "crash-filter-row", contentType = "filter-row") {
                CrashLogFilterRow(
                    selectedFilter = selectedFilter,
                    totalCount = totalCount,
                    appCount = appCount,
                    extensionCount = extensionCount,
                    extensionOptions = extensionOptions,
                    onSelectFilter = onSelectFilter,
                )
            }
            item(key = "crash-filter-spacer", contentType = "spacer") {
                Spacer(Modifier.height(6.dp))
            }

            if (isLoading) {
                item(key = "crash-loading", contentType = "loading") {
                    Box(
                        modifier = Modifier
                            .fillParentMaxWidth()
                            .padding(vertical = 64.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        LoadingIndicator()
                    }
                }
            } else if (entries.isEmpty()) {
                item(key = "crash-empty", contentType = "empty") {
                    CrashLogsEmptyState(
                        isFiltered = selectedFilter != CrashLogFilter.All,
                        filterLabel = filterLabel,
                        totalCount = totalCount,
                        onShowAll = { onSelectFilter(CrashLogFilter.All) },
                    )
                }
            } else {
                crashLogsEntriesGroup(
                    listState = listState,
                    entries = entries,
                    installedById = installedById,
                    selectionMode = selectionMode,
                    selectedIds = selectedIds,
                    nowMillis = nowMillis,
                    cardColors = cardColors,
                    selectedCardColors = selectedCardColors,
                    cardElevation = cardElevation,
                    cardModifier = cardModifier,
                    onOpenEntry = onOpenEntry,
                    onToggleSelect = onToggleSelect,
                    onStartSelectionWith = onStartSelectionWith,
                )
                if (exportFabVisible) {
                    item(key = "crash-fab-spacer", contentType = "spacer") {
                        Spacer(Modifier.height(84.dp))
                    }
                }
            }
        }

        LazyListFastScrollbar(
            listState = listState,
            resetKey = "echo-crash-logs-$selectedFilter",
            gutterWidth = MaterialGroupDefaults.HorizontalPadding,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .padding(vertical = 4.dp),
        )
    }
}

private fun LazyListScope.crashLogsEntriesGroup(
    listState: LazyListState,
    entries: List<CrashLogEntry>,
    installedById: Map<String, ManagedExtension>,
    selectionMode: Boolean,
    selectedIds: Set<Long>,
    nowMillis: Long,
    cardColors: CardColors,
    selectedCardColors: CardColors,
    cardElevation: CardElevation,
    cardModifier: Modifier,
    onOpenEntry: (CrashLogEntry) -> Unit,
    onToggleSelect: (Long) -> Unit,
    onStartSelectionWith: (Long) -> Unit,
) {
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        entries.forEach { entry ->
            val isSelected = selectionMode && entry.id in selectedIds
            val installedExt = entry.extensionId?.let(installedById::get)
            val handleClick: () -> Unit = {
                if (selectionMode) onToggleSelect(entry.id) else onOpenEntry(entry)
            }
            val handleLongClick: () -> Unit = {
                if (selectionMode) onToggleSelect(entry.id) else onStartSelectionWith(entry.id)
            }
            card(
                key = "crash-${entry.id}",
                contentType = "crash-entry",
                colors = if (isSelected) selectedCardColors else cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                CrashLogListCardContent(
                    entry = entry,
                    extension = installedExt,
                    selectionMode = selectionMode,
                    selected = isSelected,
                    nowMillis = nowMillis,
                    onClick = handleClick,
                    onLongClick = handleLongClick,
                )
            }
        }
    }
}

private suspend fun exportCrashLogsZip(
    entries: List<CrashLogEntry>,
    extensionNames: Map<String, String>,
    extensionSdkVersions: Map<String, String?>,
    exportLabel: String,
    fileFilter: String,
    onZipReady: (suggestedFileName: String, bytes: ByteArray) -> Unit,
    onError: (String) -> Unit,
) {
    try {
        val zipBytes = withContext(Dispatchers.Default) {
            buildCrashLogsZip(
                entries = entries,
                extensionNamesById = extensionNames,
                extensionSdkVersionsById = extensionSdkVersions,
                filterLabel = exportLabel,
            )
        }
        val suggestedName = suggestedCrashLogsZipFileName(filterLabel = fileFilter)
        onZipReady(suggestedName, zipBytes)
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Throwable) {
        onError(err.message ?: "Could not build crash logs ZIP")
    }
}

private suspend fun deleteCrashesForFilter(
    extensionComponent: ExtensionComponent,
    filter: CrashLogFilter,
) {
    extensionComponent.runDetached {
        val repo = extensionComponent.database.crashLogs
        when (filter) {
            CrashLogFilter.All -> repo.clearAll()
            CrashLogFilter.AppOnly -> repo.deleteBySource(CrashLogSource.App)
            CrashLogFilter.ExtensionsOnly -> repo.deleteBySource(CrashLogSource.Extension)
            is CrashLogFilter.SpecificExtension -> repo.deleteForExtension(filter.extensionId)
        }
    }
}

private suspend inline fun runDeleteCrashAction(
    action: suspend () -> Unit,
    onSuccess: () -> Unit,
    onFailure: (Throwable) -> Unit,
) {
    try {
        action()
        onSuccess()
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Throwable) {
        onFailure(err)
    }
}

package dev.brahmkshatriya.echo.app.ui.errors

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.errors.extractCrashPreviewLine
import dev.brahmkshatriya.echo.app.errors.formatCrashRelativeTimestamp
import dev.brahmkshatriya.echo.app.errors.sourceDisplayName
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.storage.CrashLogEntry
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.storage.CrashLogSource
import dev.brahmkshatriya.echo.app.ui.components.EchoAlertDialog
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarBackButton
import dev.brahmkshatriya.echo.app.ui.components.ExtensionHeaderBackdropBox
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.snackbarFabAnchor
import dev.brahmkshatriya.echo.app.ui.extensions.ChipTooltip
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_check_circle
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_delete
import echo.client.generated.resources.ic_download
import echo.client.generated.resources.ic_error
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_mono
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

internal sealed interface CrashLogFilter {
    data object All : CrashLogFilter
    data object AppOnly : CrashLogFilter
    data object ExtensionsOnly : CrashLogFilter
    data class SpecificExtension(val extensionId: String) : CrashLogFilter
}

@Immutable
internal data class CrashLogExtensionFilterOption(
    val extensionId: String,
    val displayName: String,
    val extension: ManagedExtension?,
    val count: Int,
)

internal sealed interface CrashLogsDeletePrompt {
    data class Selected(val count: Int) : CrashLogsDeletePrompt
    data class ClearAll(
        val filterLabel: String?,
        val filteredCount: Int,
        val totalCount: Int,
    ) : CrashLogsDeletePrompt
}

internal fun CrashLogFilter.matches(entry: CrashLogEntry): Boolean = when (this) {
    CrashLogFilter.All -> true
    CrashLogFilter.AppOnly -> entry.source == CrashLogSource.App
    CrashLogFilter.ExtensionsOnly -> entry.source == CrashLogSource.Extension
    is CrashLogFilter.SpecificExtension ->
        entry.source == CrashLogSource.Extension && entry.extensionId == extensionId
}

internal fun CrashLogFilter.displayLabel(extensionOptions: List<CrashLogExtensionFilterOption>): String =
    when (this) {
        CrashLogFilter.All -> "All"
        CrashLogFilter.AppOnly -> "App"
        CrashLogFilter.ExtensionsOnly -> "Extensions"
        is CrashLogFilter.SpecificExtension ->
            extensionOptions.firstOrNull { it.extensionId == extensionId }?.displayName ?: extensionId
    }

internal fun buildExtensionFilterOptions(
    entries: List<CrashLogEntry>,
    installedById: Map<String, ManagedExtension>,
    pinnedExtensionId: String?,
): List<CrashLogExtensionFilterOption> {
    val countsById = linkedMapOf<String, Int>()
    val fallbackNames = linkedMapOf<String, String>()
    entries.asSequence()
        .filter { it.source == CrashLogSource.Extension }
        .forEach { entry ->
            val extId = entry.extensionId?.takeIf(String::isNotBlank) ?: return@forEach
            countsById[extId] = (countsById[extId] ?: 0) + 1
            if (extId !in fallbackNames && !entry.extensionName.isNullOrBlank()) {
                fallbackNames[extId] = entry.extensionName
            }
        }
    if (!pinnedExtensionId.isNullOrBlank() && pinnedExtensionId !in countsById) {
        countsById[pinnedExtensionId] = 0
    }
    return countsById.entries
        .map { [extId, count] ->
            val installed = installedById[extId]
            val name = installed?.name ?: fallbackNames[extId] ?: extId
            CrashLogExtensionFilterOption(
                extensionId = extId,
                displayName = name,
                extension = installed,
                count = count,
            )
        }
        .sortedWith(
            compareByDescending { opt: CrashLogExtensionFilterOption -> opt.extensionId == pinnedExtensionId }
                .thenByDescending { it.count }
                .thenBy { it.displayName.lowercase() },
        )
}

@Composable
internal fun CrashLogsTopBar(
    selectionMode: Boolean,
    selectedCount: Int,
    filteredCount: Int,
    totalCount: Int,
    filterLabel: String,
    isFiltered: Boolean,
    showBack: Boolean,
    navIconRes: DrawableResource,
    navDescription: String,
    windowInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    hideOnScroll: Boolean,
    isContentScrolling: () -> Boolean,
    onNavigateBack: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onExitSelectionMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onRequestDeleteAll: () -> Unit,
    onRequestDeleteSelected: () -> Unit,
) {
    val scheme = colorScheme
    val shapeColors = remember(scheme) {
        listOf(
            scheme.error,
            scheme.errorContainer,
            scheme.tertiary,
            scheme.secondary,
        )
    }
    val title = if (selectionMode) "$selectedCount selected" else "Crash logs"
    val subtitle = remember(selectionMode, selectedCount, filteredCount, totalCount, filterLabel, isFiltered) {
        when {
            selectionMode && filteredCount > 0 && selectedCount == filteredCount -> "All visible logs selected"
            selectionMode -> "Tap logs to select"
            totalCount == 0 -> "No crashes recorded"
            isFiltered -> "$filteredCount of $totalCount · $filterLabel"
            else -> "$totalCount recorded ${if (totalCount == 1) "log" else "logs"}"
        }
    }

    ExtensionHeaderBackdropBox(
        seed = "echo-crash-logs".hashCode(),
        colors = shapeColors,
        scrollBehavior = scrollBehavior,
    ) { textBounds ->
        ScaledTopAppBar(
            title = title,
            subtitle = subtitle,
            icon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_error),
                    contentDescription = null,
                    tint = scheme.error,
                    modifier = Modifier.size(48.dp),
                )
            },
            collapsedIconSize = 24.dp,
            navigationIcon = {
                if (selectionMode) {
                    EchoTopBarBackButton(
                        visible = true,
                        iconRes = Res.drawable.ic_close,
                        contentDescription = "Cancel selection",
                        onClick = onExitSelectionMode,
                    )
                } else {
                    EchoTopBarBackButton(
                        visible = showBack,
                        iconRes = navIconRes,
                        contentDescription = navDescription,
                        onClick = onNavigateBack,
                    )
                }
            },
            actions = {
                CrashLogsTopBarActions(
                    selectionMode = selectionMode,
                    selectedCount = selectedCount,
                    filteredCount = filteredCount,
                    totalCount = totalCount,
                    onEnterSelectionMode = onEnterSelectionMode,
                    onToggleSelectAll = onToggleSelectAll,
                    onRequestDeleteAll = onRequestDeleteAll,
                    onRequestDeleteSelected = onRequestDeleteSelected,
                )
            },
            hideOnScroll = hideOnScroll,
            windowInsets = windowInsets,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
            ),
            scrollBehavior = scrollBehavior,
            isContentScrolling = isContentScrolling,
            onExpandedTextBoundsMeasured = textBounds::update,
        )
    }
}

@Composable
private fun CrashLogsTopBarActions(
    selectionMode: Boolean,
    selectedCount: Int,
    filteredCount: Int,
    totalCount: Int,
    onEnterSelectionMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onRequestDeleteAll: () -> Unit,
    onRequestDeleteSelected: () -> Unit,
) {
    if (selectionMode) {
        val allSelected = filteredCount in 1..selectedCount
        ChipTooltip(
            title = if (allSelected) "Deselect all" else "Select all",
            description = if (allSelected) "Clear current selection" else "Select all visible crash logs",
        ) {
            IconButton(
                onClick = onToggleSelectAll,
                enabled = filteredCount > 0,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_check_circle),
                    contentDescription = if (allSelected) "Deselect all" else "Select all",
                    tint = if (allSelected) colorScheme.primary else LocalContentColor.current,
                )
            }
        }
        ChipTooltip(
            title = "Delete selected",
            description = "Remove selected crash logs",
        ) {
            IconButton(
                onClick = onRequestDeleteSelected,
                enabled = selectedCount > 0,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_delete),
                    contentDescription = "Delete selected crash logs",
                )
            }
        }
        return
    }
    if (filteredCount > 0) {
        ChipTooltip(
            title = "Select",
            description = "Select multiple crash logs to export or delete",
        ) {
            IconButton(
                onClick = onEnterSelectionMode,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_check_circle),
                    contentDescription = "Select crash logs",
                )
            }
        }
    }
    if (totalCount > 0) {
        ChipTooltip(
            title = "Delete logs",
            description = "Clear filtered or all crash logs",
        ) {
            IconButton(
                onClick = onRequestDeleteAll,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_delete),
                    contentDescription = "Delete crash logs",
                )
            }
        }
    }
}

@Composable
internal fun CrashLogFilterRow(
    selectedFilter: CrashLogFilter,
    totalCount: Int,
    appCount: Int,
    extensionCount: Int,
    extensionOptions: List<CrashLogExtensionFilterOption>,
    onSelectFilter: (CrashLogFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowState = rememberLazyListState()
    val selectedIndex = remember(selectedFilter, extensionOptions) {
        when (selectedFilter) {
            CrashLogFilter.All -> 0
            CrashLogFilter.AppOnly -> 1
            CrashLogFilter.ExtensionsOnly -> 2
            is CrashLogFilter.SpecificExtension -> {
                val extIdx = extensionOptions.indexOfFirst { it.extensionId == selectedFilter.extensionId }
                if (extIdx >= 0) 3 + extIdx else 0
            }
        }
    }
    LaunchedEffect(selectedIndex) {
        if (selectedIndex > 0) {
            rowState.animateScrollToItem(selectedIndex)
        }
    }
    LazyRow(
        state = rowState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = MaterialGroupDefaults.HorizontalPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "filter-all") {
            CrashFilterChip(
                label = formatChipLabel("All", totalCount),
                selected = selectedFilter == CrashLogFilter.All,
                onClick = { onSelectFilter(CrashLogFilter.All) },
                leadingIcon = null,
            )
        }
        item(key = "filter-app") {
            CrashFilterChip(
                label = formatChipLabel("App", appCount),
                selected = selectedFilter == CrashLogFilter.AppOnly,
                onClick = { onSelectFilter(CrashLogFilter.AppOnly) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_mono),
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                },
            )
        }
        item(key = "filter-extensions") {
            CrashFilterChip(
                label = formatChipLabel("Extensions", extensionCount),
                selected = selectedFilter == CrashLogFilter.ExtensionsOnly,
                onClick = { onSelectFilter(CrashLogFilter.ExtensionsOnly) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_extension),
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                },
            )
        }
        items(
            items = extensionOptions,
            key = { "filter-ext-${it.extensionId}" },
        ) { option ->
            val selected = selectedFilter is CrashLogFilter.SpecificExtension &&
                selectedFilter.extensionId == option.extensionId
            CrashFilterChip(
                label = formatChipLabel(option.displayName, option.count),
                selected = selected,
                onClick = { onSelectFilter(CrashLogFilter.SpecificExtension(option.extensionId)) },
                leadingIcon = {
                    val ext = option.extension
                    if (ext != null) {
                        ExtensionIcon(
                            extension = ext,
                            modifier = Modifier
                                .size(FilterChipDefaults.IconSize)
                                .clip(Circle.toShape()),
                            fallbackIconSize = 14.dp,
                        )
                    } else {
                        Icon(
                            painter = painterResource(Res.drawable.ic_extension),
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun CrashFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leadingIcon: (@Composable () -> Unit)?,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = if (selected && leadingIcon == null) {
            {
                Icon(
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            }
        } else {
            leadingIcon
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CrashLogListCardContent(
    entry: CrashLogEntry,
    extension: ManagedExtension?,
    selectionMode: Boolean,
    selected: Boolean,
    nowMillis: Long,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val sourceLabel = remember(entry, extension) {
        entry.sourceDisplayName(extension?.name)
    }
    val timeLabel = remember(entry.createdAtMs, nowMillis) {
        formatCrashRelativeTimestamp(entry.createdAtMs, nowMillis)
    }
    val preview = remember(entry.id, entry.details, entry.title) {
        extractCrashPreviewLine(entry)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CrashLogSourceAvatar(
            source = entry.source,
            kind = entry.kind,
            extension = extension,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CrashLogMetadataRow(
                sourceLabel = sourceLabel,
                kind = entry.kind,
                timeLabel = timeLabel,
            )
            Text(
                text = entry.title,
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (preview != null) {
                Text(
                    text = preview,
                    style = typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selectionMode) {
            Checkbox(
                checked = selected,
                onCheckedChange = null,
            )
        } else {
            Icon(
                painter = painterResource(Res.drawable.ic_chevron_right),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun CrashLogSourceAvatar(
    source: CrashLogSource,
    kind: CrashLogKind,
    extension: ManagedExtension?,
) {
    if (source == CrashLogSource.Extension && extension != null) {
        ExtensionIcon(
            extension = extension,
            modifier = Modifier
                .size(40.dp)
                .clip(Circle.toShape()),
            fallbackIconSize = 20.dp,
        )
        return
    }
    val containerColor = when {
        kind == CrashLogKind.FatalCrash -> colorScheme.errorContainer
        source == CrashLogSource.Extension -> colorScheme.secondaryContainer
        else -> colorScheme.surfaceContainerHighest
    }
    val iconTint = when {
        kind == CrashLogKind.FatalCrash -> colorScheme.onErrorContainer
        source == CrashLogSource.Extension -> colorScheme.onSecondaryContainer
        else -> colorScheme.onSurfaceVariant
    }
    val iconRes = if (source == CrashLogSource.App) Res.drawable.ic_mono else Res.drawable.ic_extension
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(Circle.toShape())
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun CrashLogMetadataRow(
    sourceLabel: String,
    kind: CrashLogKind,
    timeLabel: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = sourceLabel,
            style = typography.labelMedium,
            color = colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        CrashLogKindBadge(kind = kind)
        Spacer(Modifier.weight(1f))
        Text(
            text = timeLabel,
            style = typography.labelSmall,
            color = colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun CrashLogKindBadge(kind: CrashLogKind) {
    val [bg, fg] = when (kind) {
        CrashLogKind.FatalCrash -> colorScheme.errorContainer to colorScheme.onErrorContainer
        CrashLogKind.LoadError -> colorScheme.tertiaryContainer to colorScheme.onTertiaryContainer
        CrashLogKind.PlaybackError,
        CrashLogKind.FeedError,
        CrashLogKind.RuntimeError,
        -> colorScheme.surfaceContainerHighest to colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
        contentColor = fg,
    ) {
        Text(
            text = kind.label,
            style = typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun CrashLogsExportFab(
    visible: Boolean,
    expanded: Boolean,
    isExporting: Boolean,
    selectionMode: Boolean,
    selectedCount: Int,
    insets: WindowInsets,
    onClick: () -> Unit,
) {
    Box(modifier = Modifier.windowInsetsPadding(insets)) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(motionScheme.defaultEffectsSpec()) +
                scaleIn(motionScheme.fastSpatialSpec(), initialScale = 0.8f),
            exit = fadeOut(motionScheme.fastEffectsSpec()) +
                scaleOut(motionScheme.fastSpatialSpec(), targetScale = 0.8f),
        ) {
            val label = when {
                isExporting -> "Exporting…"
                selectionMode -> "Export ZIP ($selectedCount)"
                else -> "Export ZIP"
            }
            SmallExtendedFloatingActionButton(
                onClick = onClick,
                expanded = expanded,
                modifier = Modifier.snackbarFabAnchor("crash-logs-export-fab"),
                icon = {
                    CrashLogsExportFabIcon(isExporting = isExporting, contentDescription = label)
                },
                text = {
                    Text(
                        text = label,
                        maxLines = 1,
                        softWrap = false,
                    )
                },
            )
        }
    }
}

@Composable
private fun CrashLogsExportFabIcon(
    isExporting: Boolean,
    contentDescription: String,
) {
    Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        if (isExporting) {
            LoadingIndicator(
                modifier = Modifier.size(20.dp),
                color = LocalContentColor.current,
            )
        } else {
            Icon(
                painter = painterResource(Res.drawable.ic_download),
                contentDescription = contentDescription,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
internal fun CrashLogsEmptyState(
    isFiltered: Boolean,
    filterLabel: String,
    totalCount: Int,
    onShowAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(Circle.toShape())
                .background(colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_check_circle),
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            text = if (isFiltered) "No crash logs for $filterLabel" else "No crash logs",
            style = typography.titleMedium,
            color = colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = if (isFiltered) {
                "No errors or crashes have been recorded for this filter."
            } else {
                "App crashes and extension errors will appear here automatically so you can inspect or export them."
            },
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (isFiltered && totalCount > 0) {
            Spacer(Modifier.height(4.dp))
            FilledTonalButton(
                onClick = onShowAll,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text("Show all logs ($totalCount)")
            }
        }
    }
}

@Composable
internal fun CrashLogsDeleteDialog(
    prompt: CrashLogsDeletePrompt,
    onDismiss: () -> Unit,
    onConfirmDeleteSelected: () -> Unit,
    onConfirmDeleteFiltered: () -> Unit,
    onConfirmDeleteAll: () -> Unit,
) {
    when (prompt) {
        is CrashLogsDeletePrompt.Selected -> DeleteSelectedCrashesDialog(
            count = prompt.count,
            onDismiss = onDismiss,
            onConfirm = onConfirmDeleteSelected,
        )
        is CrashLogsDeletePrompt.ClearAll -> DeleteAllCrashesDialog(
            prompt = prompt,
            onDismiss = onDismiss,
            onConfirmDeleteFiltered = onConfirmDeleteFiltered,
            onConfirmDeleteAll = onConfirmDeleteAll,
        )
    }
}

@Composable
private fun DeleteSelectedCrashesDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val plural = if (count == 1) "crash log" else "crash logs"
    EchoAlertDialog(
        title = "Delete $count $plural?",
        onDismiss = onDismiss,
    ) {
        Text(
            text = "The selected $plural will be permanently removed.",
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss) { Text("Cancel") }
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.error,
                    contentColor = colorScheme.onError,
                ),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text("Delete")
            }
        }
    }
}

@Composable
private fun DeleteAllCrashesDialog(
    prompt: CrashLogsDeletePrompt.ClearAll,
    onDismiss: () -> Unit,
    onConfirmDeleteFiltered: () -> Unit,
    onConfirmDeleteAll: () -> Unit,
) {
    val hasFilteredSubset = prompt.filterLabel != null &&
        prompt.filteredCount > 0 &&
        prompt.filteredCount < prompt.totalCount
    val title = if (hasFilteredSubset) "Delete crash logs?" else "Delete all crash logs?"
    val body = if (hasFilteredSubset) {
        "Remove ${prompt.filteredCount} logs matching ${prompt.filterLabel}, or clear all ${prompt.totalCount} stored crash logs."
    } else {
        "All ${prompt.totalCount} recorded crash logs will be permanently removed."
    }
    val errorButtonColors = ButtonDefaults.buttonColors(
        containerColor = colorScheme.error,
        contentColor = colorScheme.onError,
    )
    EchoAlertDialog(
        title = title,
        onDismiss = onDismiss,
    ) {
        Text(
            text = body,
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss) { Text("Cancel") }
            if (hasFilteredSubset) {
                TextButton(
                    onClick = onConfirmDeleteAll,
                    colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.error),
                ) {
                    Text("All (${prompt.totalCount})")
                }
                Button(
                    onClick = onConfirmDeleteFiltered,
                    colors = errorButtonColors,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text("Delete ${prompt.filteredCount}")
                }
            } else {
                Button(
                    onClick = onConfirmDeleteAll,
                    colors = errorButtonColors,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text("Delete all")
                }
            }
        }
    }
}

private fun formatChipLabel(name: String, count: Int): String =
    if (count > 0) "$name · $count" else name

package dev.brahmkshatriya.echo.offline.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.OfflineLibraryController
import dev.brahmkshatriya.echo.offline.OfflineScanState
import echo.client.generated.resources.Res as ClientRes
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_delete
import echo.client.generated.resources.ic_info
import echo.client.generated.resources.ic_refresh
import echo.offline.generated.resources.Res as OfflineRes
import echo.offline.generated.resources.ic_folder
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * Returns `true` when Offline Home/Library should render the inline [OfflineStatusBannerCard]
 * (empty onboarding, live scan progress, missing folder permissions, or unsupported Web browser).
 */
internal fun shouldShowOfflineStatusBanner(
    controller: OfflineLibraryController,
    hasIndexedTracks: Boolean = true,
): Boolean {
    val roots = controller.roots.value
    val scan = controller.scanState.value
    if (scan.isScanning) return true
    if (roots.isEmpty()) return true
    if (roots.any { it.needsPermission }) return true
    if (!hasIndexedTracks) return true
    return !controller.source.supportsFolderPicker && controller.source.unsupportedBrowserMessage != null
}

private data class OfflineFolderUiState(
    val roots: List<MusicRoot>,
    val scanState: OfflineScanState,
    val suggestedRoots: List<MusicRoot>,
    val launchFolderPicker: () -> Unit,
    val addSuggested: (MusicRoot) -> Unit,
    val removeRoot: (MusicRoot) -> Unit,
    val reconnect: () -> Unit,
)

@Composable
private fun rememberOfflineFolderUiState(
    controller: OfflineLibraryController,
    showSuccessNotices: Boolean,
): OfflineFolderUiState {
    val roots by controller.roots.collectAsState()
    val scanState by controller.scanState.collectAsState()
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    var suggestedRoots by remember { mutableStateOf<List<MusicRoot>>(emptyList()) }

    LaunchedEffect(controller) {
        controller.loadState()
        suggestedRoots = runCatchingNonCancellation { controller.source.suggestedDefaultRoots() }
            .getOrDefault(emptyList())
    }

    val showMessage: (String) -> Unit = { msg ->
        scope.launch {
            snackbar?.currentSnackbarData?.dismiss()
            snackbar?.showSnackbar(msg)
        }
    }

    val launchFolderPicker = rememberMusicFolderPicker { result ->
        if (result == null) return@rememberMusicFolderPicker
        result.onSuccess { picked ->
            controller.launchAddRoot(picked) { addResult ->
                addResult
                    .onSuccess { if (showSuccessNotices) showMessage("Added ${picked.label}") }
                    .onFailure { err -> showMessage(err.message ?: "Failed to add music folder") }
            }
        }.onFailure { err ->
            showMessage(err.message ?: "Failed to open folder picker")
        }
    }

    val addSuggested: (MusicRoot) -> Unit = { suggested ->
        scope.launch {
            runCatchingNonCancellation { controller.addRoot(suggested) }
                .onSuccess { if (showSuccessNotices) showMessage("Added ${suggested.label}") }
                .onFailure { err -> showMessage(err.message ?: "Failed to add ${suggested.label}") }
        }
    }

    val removeRoot: (MusicRoot) -> Unit = { root ->
        scope.launch {
            runCatchingNonCancellation { controller.removeRoot(root.id) }
                .onSuccess { if (showSuccessNotices) showMessage("Removed ${root.label}") }
                .onFailure { err -> showMessage(err.message ?: "Failed to remove folder") }
        }
    }

    val reconnect: () -> Unit = {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val granted = runCatchingNonCancellation { controller.reconnectInaccessibleRoots() }
                .getOrDefault(false)
            if (granted) {
                if (showSuccessNotices) showMessage("Reconnected music folders")
            } else {
                showMessage("Folder access was not granted")
            }
        }
    }

    return OfflineFolderUiState(
        roots = roots,
        scanState = scanState,
        suggestedRoots = suggestedRoots,
        launchFolderPicker = launchFolderPicker,
        addSuggested = addSuggested,
        removeRoot = removeRoot,
        reconnect = reconnect,
    )
}

/**
 * Minimal inline Compose banner rendered on Home / Library only when user action or live scan
 * progress needs to be surfaced.
 */
@Composable
internal fun OfflineStatusBannerCard(
    controller: OfflineLibraryController,
) {
    val ui = rememberOfflineFolderUiState(controller = controller, showSuccessNotices = false)
    val inaccessibleCount = ui.roots.count { it.needsPermission }
    val unsupportedMessage = controller.source.unsupportedBrowserMessage

    when {
        ui.scanState.isScanning -> OfflineScanProgressContent(scanState = ui.scanState)
        inaccessibleCount > 0 -> OfflineReconnectBannerContent(
            inaccessibleCount = inaccessibleCount,
            onReconnect = ui.reconnect,
            onAddAnother = if (controller.source.supportsFolderPicker) ui.launchFolderPicker else null,
        )
        unsupportedMessage != null && !controller.source.supportsFolderPicker ->
            OfflineUnsupportedBannerContent(message = unsupportedMessage)
        ui.roots.isEmpty() -> OfflineOnboardingBannerContent(
            supportsPicker = controller.source.supportsFolderPicker,
            suggestedRoots = ui.suggestedRoots,
            onAddFolder = ui.launchFolderPicker,
            onAddSuggested = ui.addSuggested,
        )
        else -> OfflineEmptyLibraryBannerContent(
            lastError = ui.scanState.lastError,
            onAddFolder = if (controller.source.supportsFolderPicker) ui.launchFolderPicker else null,
        )
    }
}

/**
 * Compact Music Folders management section rendered via Echo's generic `settingsUi` capability.
 */
@Composable
internal fun OfflineMusicFoldersSettingsUi(
    controller: OfflineLibraryController,
) {
    val ui = rememberOfflineFolderUiState(controller = controller, showSuccessNotices = true)
    val cards = buildFolderSettingsCards(
        controller = controller,
        roots = ui.roots,
        suggestedRoots = ui.suggestedRoots,
        scanState = ui.scanState,
        onAddFolder = ui.launchFolderPicker,
        onAddSuggested = ui.addSuggested,
        onRemoveRoot = ui.removeRoot,
        onReconnect = ui.reconnect,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = "Music folders",
            style = typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 5.dp),
        )
        cards.forEachIndexed { idx, content ->
            val shape = groupedCardShape(idx, cards.size)
            Surface(
                shape = shape,
                color = colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                content()
            }
        }
    }
}

private fun groupedCardShape(index: Int, count: Int): RoundedCornerShape {
    val outer = 22.dp
    val inner = 4.dp
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

private fun buildFolderSettingsCards(
    controller: OfflineLibraryController,
    roots: List<MusicRoot>,
    suggestedRoots: List<MusicRoot>,
    scanState: OfflineScanState,
    onAddFolder: () -> Unit,
    onAddSuggested: (MusicRoot) -> Unit,
    onRemoveRoot: (MusicRoot) -> Unit,
    onReconnect: () -> Unit,
): List<@Composable () -> Unit> = buildList {
    val existingIds = roots.mapTo(hashSetOf()) { it.id }
    val pendingSuggestions = suggestedRoots.filter { it.id !in existingIds }
    val hasInaccessible = roots.any { it.needsPermission }
    val unsupportedMsg = controller.source.unsupportedBrowserMessage

    if (scanState.isScanning) {
        add { OfflineScanProgressContent(scanState = scanState) }
    }
    roots.forEach { root ->
        add { OfflineMusicRootRow(root = root, onRemove = { onRemoveRoot(root) }) }
    }
    if (hasInaccessible) {
        add {
            OfflineFolderActionRow(
                icon = ClientRes.drawable.ic_refresh,
                title = "Reconnect folders",
                summary = "Re-authorize read access to your saved music folders",
                onClick = onReconnect,
            )
        }
    }
    if (controller.source.supportsFolderPicker) {
        add {
            OfflineFolderActionRow(
                icon = ClientRes.drawable.ic_add,
                title = "Add music folder",
                summary = "Choose a folder on this device to index",
                onClick = onAddFolder,
            )
        }
    } else if (unsupportedMsg != null) {
        add { OfflineUnsupportedBannerContent(message = unsupportedMsg) }
    }
    pendingSuggestions.forEach { suggested ->
        add {
            OfflineFolderActionRow(
                icon = OfflineRes.drawable.ic_folder,
                title = "Add ${suggested.label}",
                summary = suggested.uri,
                onClick = { onAddSuggested(suggested) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfflineEmptyLibraryBannerContent(
    lastError: String?,
    onAddFolder: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(OfflineRes.drawable.ic_folder),
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(26.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "No songs found yet",
                    style = typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = lastError?.takeIf { it.isNotBlank() }
                        ?: "Your watched music folders update automatically when audio files are added.",
                    style = typography.bodySmall,
                    color = if (lastError != null) colorScheme.error else colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onAddFolder != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(onClick = onAddFolder) {
                    Icon(
                        painter = painterResource(ClientRes.drawable.ic_add),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(6.dp))
                    Text("Add folder")
                }
            }
        }
    }
}

@Composable
private fun OfflineScanProgressContent(
    scanState: OfflineScanState,
) {
    val label = scanState.currentRootLabel?.takeIf { it.isNotBlank() } ?: "music library"
    val subtitle = if (scanState.totalFiles > 0) {
        "Scanning $label • ${scanState.scannedFiles} / ${scanState.totalFiles} files"
    } else {
        "Scanning $label…"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(ClientRes.drawable.ic_refresh),
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Scanning local music",
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (scanState.totalFiles > 0) {
            val progress = (scanState.scannedFiles.toFloat() / scanState.totalFiles.toFloat())
                .coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfflineReconnectBannerContent(
    inaccessibleCount: Int,
    onReconnect: () -> Unit,
    onAddAnother: (() -> Unit)?,
) {
    val folderWord = if (inaccessibleCount == 1) "folder needs" else "folders need"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(OfflineRes.drawable.ic_folder),
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Reconnect music folders",
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = "$inaccessibleCount $folderWord permission again to play local audio.",
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onReconnect) {
                Text("Reconnect")
            }
            if (onAddAnother != null) {
                FilledTonalButton(onClick = onAddAnother) {
                    Text("Add folder")
                }
            }
        }
    }
}

@Composable
private fun OfflineUnsupportedBannerContent(message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painter = painterResource(ClientRes.drawable.ic_info),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Local folder access unavailable",
                style = typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurface,
            )
            Text(
                text = message,
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfflineOnboardingBannerContent(
    supportsPicker: Boolean,
    suggestedRoots: List<MusicRoot>,
    onAddFolder: () -> Unit,
    onAddSuggested: (MusicRoot) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(OfflineRes.drawable.ic_folder),
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(26.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Add your music folders",
                    style = typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = "Echo scans your chosen folders directly without broad media permissions.",
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (supportsPicker) {
                Button(onClick = onAddFolder) {
                    Icon(
                        painter = painterResource(ClientRes.drawable.ic_add),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(6.dp))
                    Text("Add music folder")
                }
            }
            suggestedRoots.forEach { suggested ->
                if (supportsPicker) {
                    FilledTonalButton(onClick = { onAddSuggested(suggested) }) {
                        Text("Add ${suggested.label}")
                    }
                } else {
                    Button(onClick = { onAddSuggested(suggested) }) {
                        Text("Add ${suggested.label}")
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineMusicRootRow(
    root: MusicRoot,
    onRemove: () -> Unit,
) {
    val subtitle = if (root.needsPermission) {
        "Needs folder permission • ${root.uri}"
    } else {
        root.uri
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            painter = painterResource(OfflineRes.drawable.ic_folder),
            contentDescription = null,
            tint = if (root.needsPermission) colorScheme.error else colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = root.label,
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = typography.bodySmall,
                color = if (root.needsPermission) colorScheme.error else colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(
                painter = painterResource(ClientRes.drawable.ic_delete),
                contentDescription = "Remove ${root.label}",
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun OfflineFolderActionRow(
    icon: DrawableResource,
    title: String,
    summary: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            Text(
                text = summary,
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = painterResource(ClientRes.drawable.ic_chevron_right),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

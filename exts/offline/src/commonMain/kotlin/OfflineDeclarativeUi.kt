package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.dsl.EchoScope
import dev.brahmkshatriya.echo.dsl.EchoUiContainerScope
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.UiButtonStyle
import dev.brahmkshatriya.echo.models.UiColorRole
import dev.brahmkshatriya.echo.models.UiIcon
import dev.brahmkshatriya.echo.models.UiTextStyle
import kotlinx.serialization.json.Json

internal const val OFFLINE_STATUS_BANNER_BLOCK_ID: String = "status_banner"
internal const val OFFLINE_MUSIC_FOLDERS_SETTING_KEY: String = "music_folders"

private const val ACTION_PICK_FOLDER = "pick_folder"
private const val ACTION_ADD_SUGGESTED = "add_suggested"
private const val ACTION_REMOVE_ROOT = "remove_root"
private const val ACTION_RECONNECT = "reconnect"
private const val ACTION_RESCAN = "rescan"
private const val ACTION_STEP_PROGRESS = "__echo_step_progress"

private val UiRootJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun EchoScope.registerOfflineDeclarativeUi(
    controller: OfflineLibraryController,
) {
    ui {
        block(OFFLINE_STATUS_BANNER_BLOCK_ID) {
            render {
                controller.loadState()
                renderOfflineStatusBannerIfNeeded(controller)
            }
            onAction { actionId, payload, _ ->
                handleOfflineUiAction(controller, actionId, payload)
            }
        }
    }
}

internal suspend fun EchoUiContainerScope.renderMusicFoldersSettingsCard(
    controller: OfflineLibraryController,
) {
    val roots = controller.roots.value
    val scanState = controller.scanState.value
    val suggested = controller.source.suggestedMusicFolders()
    val existingIds = roots.mapTo(hashSetOf()) { it.id }
    val pendingSuggestions = suggested.filter { it.id !in existingIds }
    val hasInaccessible = roots.any { it.needsPermission }
    val supportsPicker = controller.source.supportsFolderPicker
    val unsupportedMsg = controller.source.unavailableMessage

    card(
        subtitle = if (roots.isEmpty()) "No folders yet" else "${roots.size} ${if (roots.size == 1) "folder" else "folders"}",
    ) {
        if (scanState.isScanning) {
            renderScanProgressBlock(scanState)
        }
        for (root in roots) {
            listItem(
                title = root.label,
                subtitle = if (root.needsPermission) "Needs permission • ${root.uri}" else root.uri,
                leadingIcon = UiIcon.Folder,
                trailingActionId = ACTION_REMOVE_ROOT,
                trailingActionIcon = UiIcon.Delete,
                trailingActionPayload = root.id,
            )
        }
        if (hasInaccessible) {
            listItem(
                title = "Reconnect folders",
                subtitle = "Grant folder access again",
                leadingIcon = UiIcon.Refresh,
                actionId = ACTION_RECONNECT,
            )
        }
        if (supportsPicker) {
            listItem(
                title = "Add folder",
                leadingIcon = UiIcon.Add,
                actionId = ACTION_PICK_FOLDER,
            )
        } else if (!unsupportedMsg.isNullOrBlank()) {
            text(
                text = unsupportedMsg,
                style = UiTextStyle.BodySmall,
                color = UiColorRole.OnSurfaceVariant,
            )
        }
        for (item in pendingSuggestions) {
            listItem(
                title = "Add ${item.label}",
                subtitle = item.uri,
                leadingIcon = UiIcon.Folder,
                actionId = ACTION_ADD_SUGGESTED,
                payload = UiRootJson.encodeToString(item),
            )
        }
        if (roots.isNotEmpty() && !scanState.isScanning) {
            flowRow(spacingDp = 8) {
                button(
                    label = "Rescan",
                    actionId = ACTION_RESCAN,
                    style = UiButtonStyle.Tonal,
                    icon = UiIcon.Refresh,
                )
            }
        }
    }
}

private suspend fun EchoUiContainerScope.renderOfflineStatusBannerIfNeeded(
    controller: OfflineLibraryController,
) {
    val roots = controller.roots.value
    val scanState = controller.scanState.value
    val hasIndexedTracks = controller.database.trackCount() > 0L
    val inaccessibleCount = roots.count { it.needsPermission }
    val supportsPicker = controller.source.supportsFolderPicker
    val unsupportedMsg = controller.source.unavailableMessage
    val lastError = scanState.lastError?.takeIf(String::isNotBlank)

    val shouldShow = scanState.isScanning ||
        roots.isEmpty() ||
        inaccessibleCount > 0 ||
        !hasIndexedTracks ||
        lastError != null ||
        (!supportsPicker && !unsupportedMsg.isNullOrBlank())
    if (!shouldShow) return

    when {
        scanState.isScanning -> card(title = "Scanning local music", highlighted = true) {
            renderScanProgressBlock(scanState)
        }
        inaccessibleCount > 0 -> renderReconnectBannerCard(inaccessibleCount, supportsPicker)
        !supportsPicker && !unsupportedMsg.isNullOrBlank() -> card(
            title = "Local folder access unavailable",
            subtitle = unsupportedMsg,
        ) {}
        roots.isEmpty() -> renderEmptyRootsBannerCard(controller, supportsPicker)
        !hasIndexedTracks -> renderNoSongsBannerCard(lastError, supportsPicker)
        lastError != null -> renderScanErrorBannerCard(lastError)
    }
}

private fun EchoUiContainerScope.renderReconnectBannerCard(
    inaccessibleCount: Int,
    supportsPicker: Boolean,
) {
    val folderWord = if (inaccessibleCount == 1) "folder needs" else "folders need"
    card(
        title = "Reconnect music folders",
        subtitle = "$inaccessibleCount $folderWord permission again to play local audio.",
        highlighted = true,
    ) {
        flowRow(spacingDp = 8) {
            button(label = "Reconnect", actionId = ACTION_RECONNECT, style = UiButtonStyle.Filled)
            if (supportsPicker) {
                button(
                    label = "Add folder",
                    actionId = ACTION_PICK_FOLDER,
                    style = UiButtonStyle.Tonal,
                    icon = UiIcon.Add,
                )
            }
        }
    }
}

private suspend fun EchoUiContainerScope.renderEmptyRootsBannerCard(
    controller: OfflineLibraryController,
    supportsPicker: Boolean,
) {
    val suggested = controller.source.suggestedMusicFolders()
    card(
        title = "Add music folders",
        subtitle = "Pick folders to scan. No broad storage permission needed.",
        highlighted = true,
    ) {
        flowRow(spacingDp = 8) {
            if (supportsPicker) {
                button(
                    label = "Add music folder",
                    actionId = ACTION_PICK_FOLDER,
                    style = UiButtonStyle.Filled,
                    icon = UiIcon.Add,
                )
            }
            for (item in suggested) {
                button(
                    label = "Add ${item.label}",
                    actionId = ACTION_ADD_SUGGESTED,
                    payload = UiRootJson.encodeToString(item),
                    style = if (supportsPicker) UiButtonStyle.Tonal else UiButtonStyle.Filled,
                    icon = UiIcon.Folder,
                )
            }
        }
    }
}

private fun EchoUiContainerScope.renderNoSongsBannerCard(
    lastError: String?,
    supportsPicker: Boolean,
) {
    card(
        title = "No songs found",
        subtitle = lastError ?: "Drop audio files in your folders or pick another.",
    ) {
        flowRow(spacingDp = 8) {
            if (supportsPicker) {
                button(
                    label = "Add folder",
                    actionId = ACTION_PICK_FOLDER,
                    style = UiButtonStyle.Tonal,
                    icon = UiIcon.Add,
                )
            }
            button(
                label = "Rescan",
                actionId = ACTION_RESCAN,
                style = UiButtonStyle.Tonal,
                icon = UiIcon.Refresh,
            )
        }
    }
}

private fun EchoUiContainerScope.renderScanErrorBannerCard(lastError: String) {
    card(
        title = "Scan error",
        subtitle = lastError,
        highlighted = true,
    ) {
        flowRow(spacingDp = 8) {
            button(
                label = "Rescan",
                actionId = ACTION_RESCAN,
                style = UiButtonStyle.Tonal,
                icon = UiIcon.Refresh,
            )
        }
    }
}

private fun EchoUiContainerScope.renderScanProgressBlock(scanState: OfflineScanState) {
    val label = scanState.currentRootLabel?.takeIf(String::isNotBlank) ?: "music library"
    val subtitle = when {
        scanState.totalFiles > 0 -> buildString {
            append("Scanning ").append(label)
            append(" • ").append(scanState.scannedFiles).append(" / ").append(scanState.totalFiles).append(" files")
            if (scanState.indexedTracks > 0) {
                val word = if (scanState.indexedTracks == 1) "song" else "songs"
                append(" (").append(scanState.indexedTracks).append(' ').append(word).append(')')
            }
        }
        scanState.discoveredFiles > 0 -> "Discovering files in $label • ${scanState.discoveredFiles} found…"
        else -> "Discovering files in $label…"
    }
    val fraction = if (scanState.totalFiles > 0) {
        (scanState.scannedFiles.toFloat() / scanState.totalFiles.toFloat()).coerceIn(0f, 1f)
    } else {
        null
    }
    progressBar(progress = fraction, label = subtitle)
    scanState.currentFileName?.takeIf(String::isNotBlank)?.let { fileName ->
        text(
            text = fileName,
            style = UiTextStyle.BodySmall,
            color = UiColorRole.OnSurfaceVariant,
            maxLines = 1,
        )
    }
}

internal suspend fun handleOfflineUiAction(
    controller: OfflineLibraryController,
    actionId: String,
    payload: String?,
): EchoUiActionResponse = when (actionId) {
    ACTION_PICK_FOLDER -> {
        val added = controller.pickAndAddFolder()
        if (added != null) {
            EchoUiActionResponse(
                message = "Added ${added.label}",
                refresh = true,
                refreshFeed = true,
            )
        } else {
            EchoUiActionResponse(refresh = false)
        }
    }
    ACTION_ADD_SUGGESTED -> {
        val root = payload?.let { UiRootJson.decodeFromString<MusicRoot>(it) }
            ?: return EchoUiActionResponse(refresh = false)
        controller.addRoot(root)
        EchoUiActionResponse(
            message = "Added ${root.label}",
            refresh = true,
            refreshFeed = true,
        )
    }
    ACTION_REMOVE_ROOT -> {
        val rootId = payload?.takeIf(String::isNotBlank)
            ?: return EchoUiActionResponse(refresh = false)
        val label = controller.roots.value.firstOrNull { it.id == rootId }?.label ?: "folder"
        controller.removeRoot(rootId)
        EchoUiActionResponse(
            message = "Removed $label",
            refresh = true,
            refreshFeed = true,
        )
    }
    ACTION_RECONNECT -> {
        val granted = controller.reconnectInaccessibleRoots()
        EchoUiActionResponse(
            message = if (granted) "Reconnected music folders" else "Folder access was not granted",
            refresh = true,
            refreshFeed = granted,
        )
    }
    ACTION_RESCAN -> {
        controller.startRescanAsync(forceReparse = false)
        EchoUiActionResponse(
            message = "Scanning local music…",
            refresh = true,
            refreshFeed = true,
        )
    }
    ACTION_STEP_PROGRESS -> {
        controller.advanceBackgroundScanIfActive()
        EchoUiActionResponse(refresh = false)
    }
    else -> EchoUiActionResponse(refresh = false)
}

package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.LinkOpenerStatus
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.settings.LocalAppSettings
import dev.brahmkshatriya.echo.app.storage.FeedCacheStats
import dev.brahmkshatriya.echo.app.storage.LyricsCacheStats
import dev.brahmkshatriya.echo.app.ui.CrashLogs
import dev.brahmkshatriya.echo.app.ui.components.EchoAlertDialog
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.extensions.rememberJsonSettingsBackupHandlers
import dev.brahmkshatriya.echo.app.ui.extensions.rememberLinkOpenerInstaller
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.webview.WebViewBackendAvailability
import dev.brahmkshatriya.webview.platformWebViewBackends
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_delete
import echo.client.generated.resources.ic_download
import echo.client.generated.resources.ic_error
import echo.client.generated.resources.ic_history
import echo.client.generated.resources.ic_language
import echo.client.generated.resources.ic_link
import echo.client.generated.resources.ic_more_horiz
import echo.client.generated.resources.ic_restart_alt
import echo.client.generated.resources.ic_upload_file
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SettingsOtherPage(
    targetKey: String? = null,
    modifier: Modifier = Modifier,
) {
    val settingsStore = LocalAppSettings.current
    val extensionComponent = LocalExtensionComponent.current
    val snackbarHostState = LocalSnackbarHostState.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val scope = rememberCoroutineScope()
    val linkOpenerStatus by PlatformLinkOpener.status.collectAsState()
    val webViewBackends = remember { platformWebViewBackends() }

    var webViewSheetOpen by remember { mutableStateOf(false) }
    var resetConfirmOpen by remember { mutableStateOf(false) }
    var clearHistoryConfirmOpen by remember { mutableStateOf(false) }

    val database = extensionComponent.database
    val feedCacheStats by remember(database) { database.feedCache.observeStats() }
        .collectAsState(initial = FeedCacheStats())
    val lyricsCacheStats by remember(database) { database.lyricsCache.observeStats() }
        .collectAsState(initial = LyricsCacheStats())
    val searchHistoryCount by remember(database) { database.searchHistory.observeCount() }
        .collectAsState(initial = 0L)
    val playHistoryCount by remember(database) { database.history.observeHistoryCount() }
        .collectAsState(initial = 0L)
    val crashLogCount by remember(database) { database.crashLogs.observeCount() }
        .collectAsState(initial = 0L)

    val openCrashLogs: () -> Unit = remember(backStack, currentNavKey) {
        {
            backStack?.navigateFrom(
                sourceKey = currentNavKey ?: backStack.lastOrNull(),
                target = CrashLogs(),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }

    val showMessage: (String) -> Unit = remember(extensionComponent, snackbarHostState) {
        { message ->
            extensionComponent.launchOnUiScope {
                snackbarHostState?.currentSnackbarData?.dismiss()
                snackbarHostState?.showSnackbar(message)
            }
        }
    }
    val backupHandlers = rememberJsonSettingsBackupHandlers(
        onMessage = showMessage,
        onImportRawJson = { raw ->
            settingsStore?.importJson(raw)
                ?.onSuccess { showMessage("Imported app settings") }
                ?.onFailure { err -> showMessage(err.message ?: "Invalid settings file") }
        },
        saveErrorFallback = "Could not export settings",
        readErrorFallback = "Could not read file",
        openErrorFallback = "Could not open file",
    )
    val linkOpenerInstaller = rememberLinkOpenerInstaller(
        onError = showMessage,
        defaultErrorMessage = "Could not install Link Opener",
    )

    val cardColors = MaterialGroupDefaults.surfaceCardColors()
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    val showSystemGroup = linkOpenerStatus.supported || webViewBackends.size > 1
    val handleLinkOpenerClick: () -> Unit = {
        if (!linkOpenerStatus.installed || linkOpenerStatus.needsUpdate) {
            linkOpenerInstaller.installOrUpdate()
        } else {
            PlatformLinkOpener.openDefaultLinkSettings()
                .onFailure { err -> showMessage(err.message ?: "Could not open link settings") }
        }
    }
    val currentWebViewLabel = webViewBackends
        .firstOrNull { it.id.value == extensionComponent.preferredWebViewBackendId }
        ?.displayName ?: "Automatic"

    SettingsSubPageScaffold(
        section = AppSettingsSection.Other,
        icon = Res.drawable.ic_more_horiz,
        targetKey = targetKey,
        modifier = modifier,
    ) { listState ->
        if (showSystemGroup) {
            settingsOtherSystemGroup(
                listState = listState,
                linkOpenerStatus = linkOpenerStatus,
                showWebViewSelector = webViewBackends.size > 1,
                currentWebViewLabel = currentWebViewLabel,
                cardColors = cardColors,
                cardElevation = cardElevation,
                onLinkOpenerClick = handleLinkOpenerClick,
                onWebViewClick = { webViewSheetOpen = true },
            )
        }

        settingsOtherStorageGroup(
            listState = listState,
            topSpace = showSystemGroup,
            feedCacheStats = feedCacheStats,
            lyricsCacheStats = lyricsCacheStats,
            searchHistoryCount = searchHistoryCount,
            playHistoryCount = playHistoryCount,
            cardColors = cardColors,
            cardElevation = cardElevation,
            onClearFeedCache = {
                scope.launch {
                    runStorageAction(
                        action = { extensionComponent.runDetached { database.feedCache.clearAll() } },
                        onSuccess = { showMessage("Feed cache cleared") },
                        onFailure = { err -> showMessage(err.message ?: "Could not clear feed cache") },
                    )
                }
            },
            onClearLyricsCache = {
                scope.launch {
                    runStorageAction(
                        action = { extensionComponent.runDetached { database.lyricsCache.clearAll() } },
                        onSuccess = { showMessage("Lyrics cache cleared") },
                        onFailure = { err -> showMessage(err.message ?: "Could not clear lyrics cache") },
                    )
                }
            },
            onClearSearchHistory = {
                scope.launch {
                    runStorageAction(
                        action = { extensionComponent.runDetached { database.searchHistory.clearAll() } },
                        onSuccess = { showMessage("Search history cleared") },
                        onFailure = { err -> showMessage(err.message ?: "Could not clear search history") },
                    )
                }
            },
            onClearListeningHistory = { clearHistoryConfirmOpen = true },
        )

        settingsOtherDiagnosticsGroup(
            listState = listState,
            crashLogCount = crashLogCount,
            cardColors = cardColors,
            cardElevation = cardElevation,
            onOpenCrashLogs = openCrashLogs,
        )

        settingsSectionHeading(listState, "other-backup-header", "Backup", topSpace = true)
        materialGroup(
            lazyListState = listState,
            roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
            gap = MaterialGroupDefaults.CardGap,
        ) {
            card(
                key = "other-export",
                contentType = "settings-action",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SettingsNavigationRow(
                    icon = Res.drawable.ic_upload_file,
                    title = "Export app settings",
                    subtitle = "Save theme and playback preferences to JSON",
                    onClick = {
                        val content = settingsStore?.exportJson() ?: return@SettingsNavigationRow
                        backupHandlers.exportJson("echo-settings.json", content)
                    },
                )
            }
            card(
                key = "other-import",
                contentType = "settings-action",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SettingsNavigationRow(
                    icon = Res.drawable.ic_download,
                    title = "Import app settings",
                    subtitle = "Restore preferences from a saved JSON file",
                    onClick = backupHandlers.launchImport,
                )
            }
            card(
                key = "other-reset",
                contentType = "settings-action",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SettingsNavigationRow(
                    icon = Res.drawable.ic_restart_alt,
                    title = "Reset settings",
                    subtitle = "Restore all app settings to their defaults",
                    onClick = { resetConfirmOpen = true },
                )
            }
        }
    }

    if (webViewSheetOpen) {
        val options = remember(webViewBackends) {
            buildList {
                add(
                    SettingsChoiceOption<String?>(
                        value = null,
                        title = "Automatic",
                        subtitle = "Use the recommended WebView for this platform",
                    ),
                )
                webViewBackends.forEach { backend ->
                    val unavailable = backend.availability() as? WebViewBackendAvailability.Unavailable
                    add(
                        SettingsChoiceOption<String?>(
                            value = backend.id.value,
                            title = backend.displayName,
                            subtitle = unavailable?.let { "Unavailable · ${it.reason}" },
                        ),
                    )
                }
            }
        }
        SettingsChoiceSheet(
            title = "WebView backend",
            options = options,
            selected = extensionComponent.preferredWebViewBackendId,
            onDismiss = { webViewSheetOpen = false },
            onSelect = { id ->
                extensionComponent.launchOnUiScope {
                    extensionComponent.setPreferredWebViewBackend(id)
                }
            },
        )
    }

    if (resetConfirmOpen) {
        SettingsConfirmDialog(
            title = "Reset app settings?",
            message = "Theme, player style, and playback preferences will be restored to defaults.",
            confirmLabel = "Reset",
            onDismiss = { resetConfirmOpen = false },
            onConfirm = {
                resetConfirmOpen = false
                settingsStore?.resetToDefaults()
                showMessage("App settings reset to defaults")
            },
        )
    }

    if (clearHistoryConfirmOpen) {
        ClearListeningHistoryDialog(
            onDismiss = { clearHistoryConfirmOpen = false },
            onConfirm = {
                clearHistoryConfirmOpen = false
                scope.launch {
                    runStorageAction(
                        action = { extensionComponent.runDetached { database.history.clearHistory() } },
                        onSuccess = { showMessage("Listening history cleared") },
                        onFailure = { err -> showMessage(err.message ?: "Could not clear history") },
                    )
                }
            },
        )
    }
}

@Composable
private fun SettingsConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    EchoAlertDialog(
        title = title,
        onDismiss = onDismiss,
    ) {
        Text(
            text = message,
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
            Button(
                onClick = onConfirm,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(confirmLabel)
            }
        }
    }
}

@Composable
private fun ClearListeningHistoryDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    SettingsConfirmDialog(
        title = "Clear listening history?",
        message = "All locally recorded plays and track statistics will be removed.",
        confirmLabel = "Clear",
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

private fun LazyListScope.settingsOtherStorageGroup(
    listState: LazyListState,
    topSpace: Boolean,
    feedCacheStats: FeedCacheStats,
    lyricsCacheStats: LyricsCacheStats,
    searchHistoryCount: Long,
    playHistoryCount: Long,
    cardColors: CardColors,
    cardElevation: CardElevation,
    onClearFeedCache: () -> Unit,
    onClearLyricsCache: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onClearListeningHistory: () -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    val totalCached = feedCacheStats.pageCount + feedCacheStats.mediaDetailsCount
    val feedCacheSubtitle = if (totalCached == 0L) {
        "Empty"
    } else {
        "$totalCached cached entries · ${formatStorageSize(feedCacheStats.totalBytes)}"
    }
    val totalLyricsCached = lyricsCacheStats.entryCount + lyricsCacheStats.selectionCount
    val lyricsCacheSubtitle = if (totalLyricsCached == 0L) {
        "Empty"
    } else {
        "$totalLyricsCached cached entries · ${formatStorageSize(lyricsCacheStats.totalBytes)}"
    }
    val searchSubtitle = when (searchHistoryCount) {
        0L -> "Empty"
        1L -> "1 saved query"
        else -> "$searchHistoryCount saved queries"
    }
    val historySubtitle = when (playHistoryCount) {
        0L -> "Empty"
        1L -> "1 recorded play"
        else -> "$playHistoryCount recorded plays"
    }

    settingsSectionHeading(listState, "other-storage-header", "Storage & cache", topSpace = topSpace)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        card(
            key = "other-clear-feed-cache",
            contentType = "settings-action",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_delete,
                title = "Clear feed cache",
                subtitle = feedCacheSubtitle,
                onClick = onClearFeedCache,
                showChevron = false,
            )
        }
        card(
            key = "other-clear-lyrics-cache",
            contentType = "settings-action",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_delete,
                title = "Clear lyrics cache",
                subtitle = lyricsCacheSubtitle,
                onClick = onClearLyricsCache,
                showChevron = false,
            )
        }
        card(
            key = "other-clear-search-history",
            contentType = "settings-action",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_history,
                title = "Clear search history",
                subtitle = searchSubtitle,
                onClick = onClearSearchHistory,
                showChevron = false,
            )
        }
        card(
            key = "other-clear-listening-history",
            contentType = "settings-action",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_delete,
                title = "Clear listening history",
                subtitle = historySubtitle,
                onClick = onClearListeningHistory,
                showChevron = false,
            )
        }
    }
}

private suspend inline fun runStorageAction(
    action: suspend () -> Unit,
    onSuccess: () -> Unit,
    onFailure: (Throwable) -> Unit,
) {
    try {
        action()
        onSuccess()
    } catch (e: CancellationException) {
        throw e
    } catch (err: Throwable) {
        onFailure(err)
    }
}

private fun formatStorageSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    else -> {
        val tenthsMb = (bytes * 10L) / (1024L * 1024L)
        "${tenthsMb / 10L}.${tenthsMb % 10L} MB"
    }
}

private fun LazyListScope.settingsOtherDiagnosticsGroup(
    listState: LazyListState,
    crashLogCount: Long,
    cardColors: CardColors,
    cardElevation: CardElevation,
    onOpenCrashLogs: () -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    val crashSubtitle = when (crashLogCount) {
        0L -> "No crashes recorded"
        1L -> "1 crash log · browse or export as ZIP"
        else -> "$crashLogCount crash logs · browse or export as ZIP"
    }
    settingsSectionHeading(listState, "other-diagnostics-header", "Diagnostics", topSpace = true)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        card(
            key = "other-crash-logs",
            contentType = "settings-action",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_error,
                title = "Crash logs",
                subtitle = crashSubtitle,
                onClick = onOpenCrashLogs,
            )
        }
    }
}

private fun LazyListScope.settingsOtherSystemGroup(
    listState: LazyListState,
    linkOpenerStatus: LinkOpenerStatus,
    showWebViewSelector: Boolean,
    currentWebViewLabel: String,
    cardColors: CardColors,
    cardElevation: CardElevation,
    onLinkOpenerClick: () -> Unit,
    onWebViewClick: () -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    settingsSectionHeading(listState, "other-system-header", "System", topSpace = false)
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        if (linkOpenerStatus.supported) {
            card(
                key = "other-link-opener",
                contentType = "settings-action",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                val subtitle = when {
                    !linkOpenerStatus.installed && linkOpenerStatus.requiresUserInstall ->
                        "Not installed · tap to install helper"
                    linkOpenerStatus.needsUpdate ->
                        "Update available · ${linkOpenerStatus.ruleCount} link rules"
                    linkOpenerStatus.installed ->
                        "Installed · ${linkOpenerStatus.ruleCount} link rules"
                    else -> "Manage supported web links"
                }
                SettingsNavigationRow(
                    icon = Res.drawable.ic_link,
                    title = "Echo Link Opener",
                    subtitle = subtitle,
                    onClick = onLinkOpenerClick,
                )
            }
        }
        if (showWebViewSelector) {
            card(
                key = "other-webview-backend",
                contentType = "settings-action",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SettingsNavigationRow(
                    icon = Res.drawable.ic_language,
                    title = "WebView backend",
                    subtitle = currentWebViewLabel,
                    onClick = onWebViewClick,
                )
            }
        }
    }
}

package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ExtensionLoadState
import dev.brahmkshatriya.echo.app.extensions.ExtensionProgressEntry
import dev.brahmkshatriya.echo.app.extensions.LinkOpenerStatus
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.platform.setPlainText
import dev.brahmkshatriya.echo.app.ui.components.EchoSectionHeader
import dev.brahmkshatriya.echo.app.ui.components.EchoSettingRow
import dev.brahmkshatriya.echo.app.ui.components.KeyTrackedLazyColumn
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.echoLazyItemAnimation
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.errors.ErrorCopyResult
import dev.brahmkshatriya.echo.app.ui.errors.ErrorDetailsRequest
import dev.brahmkshatriya.echo.app.ui.errors.LocalOpenErrorDetails
import dev.brahmkshatriya.echo.app.ui.errors.copyErrorToClipboard
import dev.brahmkshatriya.echo.app.ui.errors.formatExtensionSubtitle
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.models.Account
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_check_circle
import echo.client.generated.resources.ic_download
import echo.client.generated.resources.ic_error
import echo.client.generated.resources.ic_info
import echo.client.generated.resources.ic_restart_alt
import echo.client.generated.resources.ic_upload_file
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.time.Duration.Companion.seconds

@Composable
internal fun ExtensionDetailBody(
    extension: ManagedExtension,
    viewModel: ExtensionDetailViewModel,
    authController: ExtensionAuthController?,
    listState: LazyListState,
    keyIndices: MutableMap<Any, Int>,
    snackbarHostState: SnackbarHostState,
    cardColor: Color,
    cardColors: CardColors,
    linkWarningCardColors: CardColors,
    availableUpdate: EchoAvailableUpdate?,
    isUpdating: Boolean,
    activeProgress: List<ExtensionProgressEntry>,
    canOpen: Boolean,
    showAuthSection: Boolean,
    settingsSections: List<SettingsSectionGroup>,
    otherWasmExtensions: List<ManagedExtension>,
    allowAdultContent: Boolean,
    linkOpenerStatus: LinkOpenerStatus,
    isBuildingLinkOpener: Boolean,
    onInstallOrUpdateLinkOpener: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onExportBackup: (fileName: String, bytes: ByteArray) -> Unit,
    onImportBackup: () -> Unit,
    crashLogCount: Long,
    onOpenCrashLogs: () -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    val exportExtensionBackup: () -> Unit = {
        viewModel.exportBackup(
            onExported = { zipBytes ->
                val safeId = extension.id.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "extension" }
                onExportBackup("$safeId-backup.zip", zipBytes)
            },
            onError = onMessage,
        )
    }
    val openDefaultLinkSettings: (String?) -> Unit = { packageName ->
        PlatformLinkOpener.openDefaultLinkSettings(packageName)
            .onFailure { err -> onMessage(err.message ?: "Unable to open link settings") }
    }
    val togglePermissionCategory: (String) -> Unit = { key ->
        val current = viewModel.expandedPermissionCategories
        viewModel.expandedPermissionCategories = if (key in current) current - key else current + key
    }

    Box(modifier = modifier) {
        KeyTrackedLazyColumn(
            state = listState,
            keyIndices = keyIndices,
            modifier = Modifier.fillMaxSize(),
        ) {
            extensionDetailPrimaryItems(
                listState = listState,
                extension = extension,
                viewModel = viewModel,
                snackbarHostState = snackbarHostState,
                cardColor = cardColor,
                availableUpdate = availableUpdate,
                isUpdating = isUpdating,
                activeProgress = activeProgress,
                allowAdultContent = allowAdultContent,
                onOpenUrl = onOpenUrl,
                onMessage = onMessage,
            )

            if (showAuthSection) {
                extensionDetailAccountSection(
                    listState = listState,
                    cardColors = cardColors,
                    extension = extension,
                    isAuthenticating = authController?.isAuthenticating(extension.id) == true,
                    isAccountBusy = viewModel.isAccountBusy,
                    onSignIn = { authController?.openLogin(extension.id) },
                    onSwitchAccount = { viewModel.accountSwitcherVisible = true },
                    onIncognito = { viewModel.selectAccount(null, onMessage) },
                    onSignOut = { account -> viewModel.signOutAccount(account.id, onMessage) },
                )
            }

            extensionSettingsSections(
                listState = listState,
                cardColors = cardColors,
                extension = extension,
                hostState = viewModel.settingsHost,
                keyPrefix = "detail-settings",
                itemKeyPrefix = "ext-setting-",
                defaultSectionTitle = "Settings",
                sections = settingsSections,
                animateItems = true,
                onMessage = onMessage,
            )

            extensionDetailBackupSection(
                listState = listState,
                cardColors = cardColors,
                isBusy = viewModel.isBusy,
                onExport = exportExtensionBackup,
                onImport = onImportBackup,
                onReset = { viewModel.confirmResetVisible = true },
            )

            if (extension.links.isNotEmpty()) {
                extensionExternalLinksSection(
                    listState = listState,
                    cardColors = cardColors,
                    warningCardColors = linkWarningCardColors,
                    extension = extension,
                    linkOpenerStatus = linkOpenerStatus,
                    isBuildingLinkOpener = isBuildingLinkOpener,
                    onUpdatePolicy = { transform -> viewModel.updateLinkPolicy(transform, onMessage) },
                    onResetPolicy = { viewModel.resetLinkPolicy(onMessage) },
                    onInstallOrUpdateLinkOpener = onInstallOrUpdateLinkOpener,
                    onOpenDefaultLinkSettings = openDefaultLinkSettings,
                )
            }

            item(key = "detail-permissions-spacer", contentType = "spacer") {
                Spacer(Modifier.echoLazyItemAnimation(this).height(12.dp))
            }
            extensionPermissionsGroup(
                listState = listState,
                cardColors = cardColors,
                extension = extension,
                otherWasmExtensions = otherWasmExtensions,
                expanded = viewModel.permissionsExpanded,
                expandedCategories = viewModel.expandedPermissionCategories,
                onToggleSection = { viewModel.permissionsExpanded = !viewModel.permissionsExpanded },
                onToggleExpand = togglePermissionCategory,
                onUpdatePolicy = { transform -> viewModel.updatePermissionPolicy(transform, onMessage) },
                onReset = { viewModel.resetPermissions(onMessage) },
                onOpenAddPattern = { category ->
                    viewModel.addPermissionPatternError = null
                    viewModel.addPermissionPatternCategory = category
                },
            )

            extensionDetailMetadataSection(
                listState = listState,
                cardColors = cardColors,
                extension = extension,
                allowAdultContent = allowAdultContent,
                capabilitiesExpanded = viewModel.capabilitiesExpanded,
                packageInfoExpanded = viewModel.packageInfoExpanded,
                crashLogCount = crashLogCount,
                onToggleCapabilities = { viewModel.capabilitiesExpanded = !viewModel.capabilitiesExpanded },
                onTogglePackageInfo = { viewModel.packageInfoExpanded = !viewModel.packageInfoExpanded },
                onOpenUrl = onOpenUrl,
                onOpenCrashLogs = onOpenCrashLogs,
                onCopyValue = { label, value ->
                    scope.launch {
                        clipboard.setPlainText(value)
                        onMessage("$label copied")
                    }
                },
            )

            if (canOpen) {
                item(key = "detail-open-fab-spacer", contentType = "spacer") {
                    Spacer(Modifier.echoLazyItemAnimation(this).height(76.dp))
                }
            }
        }

        LazyListFastScrollbar(
            listState = listState,
            resetKey = extension.id,
            gutterWidth = MaterialGroupDefaults.HorizontalPadding,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .padding(vertical = 4.dp),
        )
    }
}

private fun LazyListScope.extensionDetailPrimaryItems(
    listState: LazyListState,
    extension: ManagedExtension,
    viewModel: ExtensionDetailViewModel,
    snackbarHostState: SnackbarHostState,
    cardColor: Color,
    availableUpdate: EchoAvailableUpdate?,
    isUpdating: Boolean,
    activeProgress: List<ExtensionProgressEntry>,
    allowAdultContent: Boolean,
    onOpenUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
) {
    item(key = "detail-overview", contentType = "overview") {
        ExtensionOverviewBlock(
            extension = extension,
            allowAdultContent = allowAdultContent,
            onOpenUrl = onOpenUrl,
            modifier = Modifier
                .echoLazyItemAnimation(this)
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = "detail-overview",
                    clipAfterContentPadding = true,
                ),
        )
    }

    item(key = "detail-enabled-spacer", contentType = "spacer") {
        Spacer(Modifier.echoLazyItemAnimation(this).height(10.dp))
    }
    item(key = "detail-enabled-toggle", contentType = "master-toggle") {
        ExtensionEnabledToggleCard(
            extension = extension,
            isBusy = viewModel.isBusy,
            cardColor = cardColor,
            onCheckedChange = { checked -> viewModel.setEnabled(checked, onMessage) },
            modifier = Modifier
                .echoLazyItemAnimation(this)
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = "detail-enabled-toggle",
                    clipAfterContentPadding = true,
                ),
        )
    }

    val errorState = extension.state as? ExtensionLoadState.Error
    if (errorState != null) {
        item(key = "detail-error-spacer", contentType = "spacer") {
            Spacer(Modifier.echoLazyItemAnimation(this).height(10.dp))
        }
        item(key = "detail-error-card", contentType = "error") {
            ExtensionLoadErrorSectionCard(
                extension = extension,
                errorState = errorState,
                isReloading = viewModel.isReloading,
                snackbarHostState = snackbarHostState,
                onRetry = { viewModel.reload(onMessage) },
                onMessage = onMessage,
                modifier = Modifier
                    .echoLazyItemAnimation(this)
                    .stickyHeaderEdgeMask(
                        state = listState,
                        key = "detail-error-card",
                        clipAfterContentPadding = true,
                    ),
            )
        }
    }

    if (activeProgress.isNotEmpty()) {
        item(key = "detail-progress-spacer", contentType = "spacer") {
            Spacer(Modifier.echoLazyItemAnimation(this).height(10.dp))
        }
        item(key = "detail-progress-card", contentType = "progress") {
            ExtensionProgressCard(
                entries = activeProgress,
                modifier = Modifier
                    .echoLazyItemAnimation(this)
                    .stickyHeaderEdgeMask(
                        state = listState,
                        key = "detail-progress-card",
                        clipAfterContentPadding = true,
                    ),
            )
        }
    }

    if (availableUpdate != null) {
        item(key = "detail-update-spacer", contentType = "spacer") {
            Spacer(Modifier.echoLazyItemAnimation(this).height(10.dp))
        }
        item(key = "detail-update-card", contentType = "update") {
            ExtensionUpdateBannerCard(
                update = availableUpdate,
                isUpdating = isUpdating,
                onUpdate = { viewModel.updatePackage(extension.packageId, onMessage) },
                modifier = Modifier
                    .echoLazyItemAnimation(this)
                    .stickyHeaderEdgeMask(
                        state = listState,
                        key = "detail-update-card",
                        clipAfterContentPadding = true,
                    ),
            )
        }
    }
}

@Composable
private fun ExtensionProgressCard(
    entries: List<ExtensionProgressEntry>,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
        shape = RoundedCornerShape(MaterialGroupDefaults.OuterRadius),
        colors = CardDefaults.cardColors(
            containerColor = colorScheme.secondaryContainer.copy(alpha = 0.45f),
            contentColor = colorScheme.onSurface,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (entry in entries) {
                ExtensionProgressRow(entry)
            }
        }
    }
}

@Composable
private fun ExtensionProgressRow(entry: ExtensionProgressEntry) {
    val countText = entry.total?.let { total -> "${entry.completed} / $total" }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = entry.label,
                style = typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (countText != null) {
                Text(
                    text = countText,
                    style = typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        val fraction = entry.fraction
        if (fraction == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ExtensionLoadErrorSectionCard(
    extension: ManagedExtension,
    errorState: ExtensionLoadState.Error,
    isReloading: Boolean,
    snackbarHostState: SnackbarHostState,
    onRetry: () -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboard.current
    val openErrorDetails = LocalOpenErrorDetails.current
    val scope = rememberCoroutineScope()
    var isCopyingError by remember(extension.id) { mutableStateOf(false) }
    var justCopiedError by remember(extension.id) { mutableStateOf(false) }
    LaunchedEffect(justCopiedError) {
        if (justCopiedError) {
            delay(2.seconds)
            justCopiedError = false
        }
    }

    ExtensionErrorCard(
        error = errorState,
        isReloading = isReloading,
        isCopying = isCopyingError,
        justCopied = justCopiedError,
        onRetry = onRetry,
        onViewError = {
            openErrorDetails(
                ErrorDetailsRequest(
                    header = "Extension Error",
                    title = "${extension.name} failed to load",
                    details = formatExtensionErrorDetails(extension, errorState),
                    subtitle = formatExtensionSubtitle(extension),
                ),
            )
        },
        onCopy = {
            if (isCopyingError) return@ExtensionErrorCard
            scope.launch {
                isCopyingError = true
                val fullDetails = formatExtensionErrorDetails(extension, errorState)
                val uploadingJob = launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar("Uploading error…")
                }
                val result = try {
                    copyErrorToClipboard(clipboard, fullDetails)
                } finally {
                    uploadingJob.cancel()
                    isCopyingError = false
                }
                justCopiedError = true
                onMessage(
                    when (result) {
                        ErrorCopyResult.PasteLinkCopied -> "Copied paste.rs link"
                        ErrorCopyResult.RawTextCopied -> "Copied error details"
                    },
                )
            }
        },
        modifier = modifier,
    )
}

private fun LazyListScope.extensionDetailAccountSection(
    listState: LazyListState,
    cardColors: CardColors,
    extension: ManagedExtension,
    isAuthenticating: Boolean,
    isAccountBusy: Boolean,
    onSignIn: () -> Unit,
    onSwitchAccount: () -> Unit,
    onIncognito: () -> Unit,
    onSignOut: (Account) -> Unit,
) {
    item(key = "detail-account-spacer", contentType = "spacer") {
        Spacer(Modifier.echoLazyItemAnimation(this).height(12.dp))
    }
    item(key = "detail-account-header", contentType = "section-header") {
        EchoSectionHeader(
            title = "Account",
            modifier = Modifier
                .echoLazyItemAnimation(this)
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = "detail-account-header",
                    clipAfterContentPadding = true,
                ),
        )
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        animateItems = true,
    ) {
        card(
            key = "detail-account-card",
            contentType = "account-card",
            colors = cardColors,
            modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
        ) {
            ExtensionAccountCardContent(
                extension = extension,
                isAuthenticating = isAuthenticating,
                isBusy = isAccountBusy,
                onSignIn = onSignIn,
                onSwitchAccount = onSwitchAccount,
                onIncognito = onIncognito,
                onSignOut = onSignOut,
            )
        }
    }
}

private fun LazyListScope.extensionDetailBackupSection(
    listState: LazyListState,
    cardColors: CardColors,
    isBusy: Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onReset: () -> Unit,
) {
    item(key = "detail-backup-spacer", contentType = "spacer") {
        Spacer(Modifier.echoLazyItemAnimation(this).height(12.dp))
    }
    item(key = "detail-backup-header", contentType = "section-header") {
        EchoSectionHeader(
            title = "Data & backup",
            modifier = Modifier
                .echoLazyItemAnimation(this)
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = "detail-backup-header",
                    clipAfterContentPadding = true,
                ),
        )
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        animateItems = true,
    ) {
        card(
            key = "detail-export-backup",
            contentType = "settings-backup",
            colors = cardColors,
            modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
        ) {
            EchoSettingRow(
                title = "Export backup",
                summary = "Save settings and extension data to a ZIP archive",
                enabled = !isBusy,
                leadingContent = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_download),
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                },
                onClick = onExport,
            )
        }
        card(
            key = "detail-import-backup",
            contentType = "settings-backup",
            colors = cardColors,
            modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
        ) {
            EchoSettingRow(
                title = "Import backup",
                summary = "Restore settings and extension data from a ZIP archive",
                enabled = !isBusy,
                leadingContent = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_upload_file),
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                },
                onClick = onImport,
            )
        }
        card(
            key = "detail-reset-data",
            contentType = "settings-backup",
            colors = cardColors,
            modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
        ) {
            EchoSettingRow(
                title = "Reset data",
                summary = "Clear settings, saved data, and cache",
                enabled = !isBusy,
                leadingContent = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_restart_alt),
                        contentDescription = null,
                        tint = colorScheme.error,
                        modifier = Modifier.size(22.dp),
                    )
                },
                onClick = onReset,
            )
        }
    }
}

private fun LazyListScope.extensionDetailMetadataSection(
    listState: LazyListState,
    cardColors: CardColors,
    extension: ManagedExtension,
    allowAdultContent: Boolean,
    capabilitiesExpanded: Boolean,
    packageInfoExpanded: Boolean,
    crashLogCount: Long,
    onToggleCapabilities: () -> Unit,
    onTogglePackageInfo: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenCrashLogs: () -> Unit,
    onCopyValue: (label: String, value: String) -> Unit,
) {
    item(key = "detail-about-spacer", contentType = "spacer") {
        Spacer(Modifier.echoLazyItemAnimation(this).height(12.dp))
    }
    item(key = "detail-about-header", contentType = "section-header") {
        EchoSectionHeader(
            title = "Details",
            modifier = Modifier
                .echoLazyItemAnimation(this)
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = "detail-about-header",
                    clipAfterContentPadding = true,
                ),
        )
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        animateItems = true,
    ) {
        if (extension.capabilities.isNotEmpty()) {
            card(
                key = "detail-capabilities",
                contentType = "collapsible-detail",
                colors = cardColors,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                CollapsibleDetailCard(
                    icon = Res.drawable.ic_check_circle,
                    title = "Capabilities",
                    count = extension.capabilities.size,
                    expanded = capabilitiesExpanded,
                    onToggle = onToggleCapabilities,
                ) {
                    ExtensionCapabilitiesContent(capabilities = extension.capabilities)
                }
            }
        }

        card(
            key = "detail-package-info",
            contentType = "collapsible-detail",
            colors = cardColors,
            modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
        ) {
            CollapsibleDetailCard(
                icon = Res.drawable.ic_info,
                title = "Package info",
                count = null,
                expanded = packageInfoExpanded,
                onToggle = onTogglePackageInfo,
            ) {
                ExtensionPackageInfoContent(
                    extension = extension,
                    allowAdultContent = allowAdultContent,
                    onOpenUrl = onOpenUrl,
                    onCopyValue = onCopyValue,
                )
            }
        }

        card(
            key = "detail-crash-logs",
            contentType = "settings-action",
            colors = cardColors,
            modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
        ) {
            val crashSummary = when (crashLogCount) {
                0L -> "No crashes recorded"
                1L -> "1 crash log recorded"
                else -> "$crashLogCount crash logs recorded"
            }
            EchoSettingRow(
                title = "Crash logs",
                summary = crashSummary,
                leadingContent = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_error),
                        contentDescription = null,
                        tint = if (crashLogCount > 0L) colorScheme.error else colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                },
                onClick = onOpenCrashLogs,
            )
        }
    }
}

@Composable
internal fun ExtensionDetailOverlays(
    extension: ManagedExtension,
    viewModel: ExtensionDetailViewModel,
    authController: ExtensionAuthController?,
    onNavigateBack: () -> Unit,
    onMessage: (String) -> Unit,
) {
    if (viewModel.confirmUninstallVisible) {
        UninstallExtensionDialog(
            extension = extension,
            isBusy = viewModel.isBusy,
            onDismiss = { viewModel.confirmUninstallVisible = false },
            onConfirm = {
                viewModel.uninstall(
                    packageId = extension.packageId,
                    onUninstalled = onNavigateBack,
                    onError = onMessage,
                )
            },
        )
    }

    if (viewModel.confirmResetVisible) {
        ResetExtensionDataDialog(
            extension = extension,
            isBusy = viewModel.isBusy,
            onDismiss = { viewModel.confirmResetVisible = false },
            onConfirm = {
                viewModel.resetData(
                    onSuccess = { onMessage("Reset ${extension.name}") },
                    onError = onMessage,
                )
            },
        )
    }

    if (viewModel.accountSwitcherVisible) {
        ExtensionAccountSwitcherSheet(
            extension = extension,
            isBusy = viewModel.isAccountBusy,
            onDismiss = { viewModel.accountSwitcherVisible = false },
            onSelectAccount = { accountId -> viewModel.selectAccount(accountId, onMessage) },
            onSignOut = { account -> viewModel.signOutAccount(account.id, onMessage) },
            onAddAccount = {
                viewModel.accountSwitcherVisible = false
                authController?.openLogin(extension.id)
            },
        )
    }

    ExtensionSettingsOverlays(
        extension = extension,
        hostState = viewModel.settingsHost,
        onMessage = onMessage,
    )

    viewModel.addPermissionPatternCategory?.let { category ->
        val currentPolicy = extension.permissionPolicy
        val catPolicy = category.policyOf(currentPolicy)
        AddPermissionPatternDialog(
            category = category,
            declared = category.declaredPatterns(extension.entry.permissions),
            patternPolicy = catPolicy,
            errorMessage = viewModel.addPermissionPatternError,
            onErrorChange = { viewModel.addPermissionPatternError = it },
            onDismiss = {
                viewModel.addPermissionPatternCategory = null
                viewModel.addPermissionPatternError = null
            },
            onAdd = { normalizedRule ->
                viewModel.updatePermissionPolicy(
                    transform = { it.withAddedPatternRule(category, normalizedRule) },
                    onMessage = onMessage,
                )
                viewModel.addPermissionPatternCategory = null
                viewModel.addPermissionPatternError = null
            },
        )
    }
}

private fun EchoExtensionPermissionPolicy.withAddedPatternRule(
    category: PermissionPatternCategory,
    normalizedRule: String,
): EchoExtensionPermissionPolicy {
    val liveCat = category.policyOf(this)
    val nextDenied = liveCat.denied.filterNot {
        category.normalizePattern(it) == normalizedRule
    }.toSet()
    val nextCustom = (liveCat.custom + normalizedRule).distinctBy {
        category.normalizePattern(it)
    }
    return withPatternPolicy(category, liveCat.copy(denied = nextDenied, custom = nextCustom))
}

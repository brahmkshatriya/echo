package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.brahmkshatriya.echo.app.extensions.ExtensionBackupImportResult
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionLinkPolicy
import dev.brahmkshatriya.echo.app.extensions.ExtensionLoadState
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.defaultMainRoute
import dev.brahmkshatriya.echo.app.ui.main.MainRoute
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ExtensionDetailViewModel(
    val extensionComponent: ExtensionComponent,
    val extensionId: String,
) : ViewModel() {

    private val permissionPolicyMutex = Mutex()
    private val linkPolicyMutex = Mutex()

    internal val settingsHost = ExtensionSettingsHostState(extensionComponent, viewModelScope)

    var isBusy by mutableStateOf(false)
    var isReloading by mutableStateOf(false)
    var isAccountBusy by mutableStateOf(false)
        private set
    var confirmUninstallVisible by mutableStateOf(false)
    var confirmResetVisible by mutableStateOf(false)
    var accountSwitcherVisible by mutableStateOf(false)

    var capabilitiesExpanded by mutableStateOf(false)
    var packageInfoExpanded by mutableStateOf(false)
    var permissionsExpanded by mutableStateOf(false)
    var expandedPermissionCategories by mutableStateOf<Set<String>>(emptySet())
    internal var addPermissionPatternCategory by mutableStateOf<PermissionPatternCategory?>(null)
    var addPermissionPatternError by mutableStateOf<String?>(null)

    val extension: ManagedExtension?
        get() = extensionComponent.get(extensionId)

    fun setEnabled(enabled: Boolean, onError: (String) -> Unit) {
        if (isBusy) return
        isBusy = true
        viewModelScope.launch {
            try {
                extensionComponent.setExtensionEnabled(extensionId, enabled)
                    .onFailure { onError(it.message ?: "Failed to update extension state") }
            } finally {
                isBusy = false
            }
        }
    }

    fun updatePermissionPolicy(
        transform: (EchoExtensionPermissionPolicy) -> EchoExtensionPermissionPolicy,
        onMessage: (String) -> Unit,
    ) {
        viewModelScope.launch {
            permissionPolicyMutex.withLock {
                val current = extension?.permissionPolicy ?: return@withLock
                val next = transform(current)
                val result = extensionComponent.updatePermissionPolicy(extensionId, next)
                result.onSuccess { reloaded ->
                    if (reloaded) onMessage("Reloaded extension to apply shared permission change")
                }.onFailure {
                    onMessage(it.message ?: "Failed to update permissions")
                }
            }
        }
    }

    fun resetPermissions(onMessage: (String) -> Unit) {
        viewModelScope.launch {
            permissionPolicyMutex.withLock {
                extensionComponent.updatePermissionPolicy(extensionId, EchoExtensionPermissionPolicy.Default)
                    .onSuccess { onMessage("Permissions reset to defaults") }
                    .onFailure { onMessage(it.message ?: "Failed to reset permissions") }
            }
        }
    }

    fun updateLinkPolicy(
        transform: (ExtensionLinkPolicy) -> ExtensionLinkPolicy,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            linkPolicyMutex.withLock {
                val current = extension?.linkPolicy ?: return@withLock
                val next = transform(current)
                extensionComponent.updateLinkPolicy(extensionId, next)
                    .onFailure { onError(it.message ?: "Failed to update external links") }
            }
        }
    }

    fun resetLinkPolicy(onMessage: (String) -> Unit) {
        viewModelScope.launch {
            linkPolicyMutex.withLock {
                extensionComponent.updateLinkPolicy(extensionId, ExtensionLinkPolicy.Default)
                    .onSuccess { onMessage("External link settings reset") }
                    .onFailure { onMessage(it.message ?: "Failed to reset external links") }
            }
        }
    }

    fun reload(onResult: (String) -> Unit) {
        if (isReloading) return
        isReloading = true
        viewModelScope.launch {
            try {
                performReloadOrUpdateCheck(onResult)
            } finally {
                isReloading = false
            }
        }
    }

    private suspend fun performReloadOrUpdateCheck(onResult: (String) -> Unit) {
        val current = extension
        if (current?.state is ExtensionLoadState.Error) {
            extensionComponent.reloadExtension(extensionId)
                .onSuccess { onResult("Reloaded ${current.name}") }
                .onFailure { onResult(it.message ?: "Failed to reload ${current.name}") }
            return
        }
        onResult("Checking for updates")
        extensionComponent.checkForUpdates()
            .onSuccess { updates ->
                val found = current?.packageId?.let { updates[it] }
                val message = if (found != null) {
                    "Update v${found.latestVersion} available"
                } else {
                    "Extension is up to date"
                }
                onResult(message)
            }
            .onFailure { onResult(it.message ?: "Update check failed") }
    }

    fun openExtension(
        onOpened: (MainRoute) -> Unit,
        onError: (String) -> Unit,
    ) {
        val current = extension ?: return
        if (!current.isOpenableContent) return
        val route = current.defaultMainRoute()
        if (current.id == extensionComponent.selectedContentExtension?.id) {
            onOpened(route)
            return
        }
        viewModelScope.launch {
            extensionComponent.selectContentExtension(extensionId)
                .onSuccess { onOpened(route) }
                .onFailure { onError(it.message ?: "Failed to open extension") }
        }
    }

    fun updatePackage(packageId: String, onMessage: (String) -> Unit) {
        viewModelScope.launch {
            extensionComponent.updateExtensionPackage(packageId)
                .onSuccess { onMessage("Extension updated") }
                .onFailure { onMessage(it.message ?: "Update failed") }
        }
    }

    fun uninstall(packageId: String, onUninstalled: () -> Unit, onError: (String) -> Unit) {
        if (isBusy) return
        isBusy = true
        viewModelScope.launch {
            try {
                extensionComponent.uninstallFilePackage(packageId)
                    .onSuccess {
                        confirmUninstallVisible = false
                        onUninstalled()
                    }
                    .onFailure { onError(it.message ?: "Failed to uninstall extension") }
            } finally {
                isBusy = false
            }
        }
    }

    fun selectAccount(accountId: String?, onMessage: (String) -> Unit) {
        if (isAccountBusy) return
        isAccountBusy = true
        viewModelScope.launch {
            try {
                extensionComponent.selectAccount(extensionId, accountId)
                    .onSuccess {
                        accountSwitcherVisible = false
                        if (accountId == null) onMessage("Switched to incognito")
                    }
                    .onFailure { onMessage(it.message ?: "Failed to switch account") }
            } finally {
                isAccountBusy = false
            }
        }
    }

    fun signOutAccount(accountId: String, onMessage: (String) -> Unit) {
        if (isAccountBusy) return
        isAccountBusy = true
        viewModelScope.launch {
            try {
                extensionComponent.signOutAccount(extensionId, accountId)
                    .onSuccess { onMessage("Signed out") }
                    .onFailure { onMessage(it.message ?: "Failed to sign out") }
            } finally {
                isAccountBusy = false
            }
        }
    }

    fun exportBackup(
        onExported: (ByteArray) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            runCatching { extensionComponent.exportExtensionBackup(extensionId) }
                .onSuccess(onExported)
                .onFailure { onError(it.message ?: "Failed to export backup") }
        }
    }

    fun importBackup(
        zipBytes: ByteArray,
        onSuccess: (ExtensionBackupImportResult) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            extensionComponent.importExtensionBackup(extensionId, zipBytes)
                .onSuccess(onSuccess)
                .onFailure { onError(it.message ?: "Invalid backup archive") }
        }
    }

    fun resetData(
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        if (isBusy) return
        isBusy = true
        viewModelScope.launch {
            try {
                extensionComponent.resetExtensionData(extensionId)
                    .onSuccess {
                        confirmResetVisible = false
                        onSuccess()
                    }
                    .onFailure { onError(it.message ?: "Failed to reset extension data") }
            } finally {
                isBusy = false
            }
        }
    }
}

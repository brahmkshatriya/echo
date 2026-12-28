package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.PickedExtensionFile
import dev.brahmkshatriya.echo.host.EchoResolvedExtensionCandidate
import dev.brahmkshatriya.echo.host.EchoResolvedSource
import dev.brahmkshatriya.echo.host.EchoResolvedStore
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal data class SelectionCandidateItem(
    val key: String,
    val candidate: EchoResolvedExtensionCandidate,
)

internal data class PendingInstallSelection(
    val title: String,
    val subtitle: String? = null,
    val items: List<SelectionCandidateItem>,
    val selectedKeys: Set<String>,
    val storeToSave: EchoResolvedStore? = null,
    val saveStoreChecked: Boolean = false,
)

/**
 * Lightweight, composition-scoped controller driving the "Add Extensions" bottom sheet flow.
 * Shared by [ExtensionsViewModel] and [dev.brahmkshatriya.echo.app.ui.settings.SettingsPage]
 * without retaining a full [ExtensionsViewModel] outside the Extensions screen.
 */
@Stable
internal class AddExtensionController(
    val extensionComponent: ExtensionComponent,
    private val scope: CoroutineScope,
) {
    val sourceInputState = TextFieldState()

    var addDialogVisible by mutableStateOf(false)
    var isInstallingExtension by mutableStateOf(false)
        private set
    var isConfirmingSelection by mutableStateOf(false)
        private set
    var installProgressText by mutableStateOf<String?>(null)
        private set
    var installProgressSubtitle by mutableStateOf<String?>(null)
        private set
    var addExtensionError by mutableStateOf<String?>(null)
    var pendingInstallSelection by mutableStateOf<PendingInstallSelection?>(null)
        private set
    var selectionError by mutableStateOf<String?>(null)
        private set

    val isBusy: Boolean
        get() = isInstallingExtension || isConfirmingSelection

    val isFlowVisible: Boolean
        get() = addDialogVisible || pendingInstallSelection != null

    val showAdultExtensions: Boolean
        get() = extensionComponent.showAdultExtensions

    fun open() {
        sourceInputState.clearText()
        addExtensionError = null
        selectionError = null
        addDialogVisible = true
    }

    fun clearInputError() {
        if (addExtensionError != null) addExtensionError = null
    }

    fun clearInput() {
        sourceInputState.clearText()
        addExtensionError = null
    }

    fun installedExtensionForCandidate(candidate: EchoResolvedExtensionCandidate): ManagedExtension? =
        extensionComponent.extensions.firstOrNull { ext ->
            ext.packageId == candidate.packageId || ext.id == candidate.id
        }

    fun isCandidateInstalled(candidate: EchoResolvedExtensionCandidate): Boolean =
        installedExtensionForCandidate(candidate) != null

    fun isCandidateUpdate(candidate: EchoResolvedExtensionCandidate): Boolean {
        val installed = installedExtensionForCandidate(candidate) ?: return false
        val vc = candidate.versionCode
        return if (vc != null) {
            vc > installed.versionCode
        } else {
            candidate.version.isNotBlank() && candidate.version != installed.version
        }
    }

    fun dismissAddFlow() {
        if (isBusy) return
        addDialogVisible = false
        pendingInstallSelection = null
        sourceInputState.clearText()
        addExtensionError = null
        selectionError = null
        installProgressText = null
        installProgressSubtitle = null
    }

    fun submitSource() {
        val trimmed = sourceInputState.text.toString().trim()
        if (trimmed.isEmpty() || isInstallingExtension) return
        runResolveFlow(
            progressLabel = "Resolving source...",
            failureFallback = "Failed to install extension",
        ) {
            extensionComponent.resolveInstallSource(trimmed)
        }
    }

    fun onFilesPicked(result: Result<List<PickedExtensionFile>>?) {
        if (result == null || isInstallingExtension) return
        val picked = result.getOrElse { err ->
            addExtensionError = err.message ?: "Failed to open extension file(s)"
            return
        }
        if (picked.isEmpty()) return
        runResolveFlow(
            progressLabel = "Reading ${picked.size} file(s)...",
            failureFallback = "Failed to install selected file(s)",
        ) {
            extensionComponent.resolveLocalFiles(picked)
        }
    }

    fun toggleCandidate(key: String) {
        val current = pendingInstallSelection ?: return
        if (isConfirmingSelection) return
        val nextKeys = if (key in current.selectedKeys) {
            current.selectedKeys - key
        } else {
            current.selectedKeys + key
        }
        pendingInstallSelection = current.copy(selectedKeys = nextKeys)
        selectionError = null
    }

    fun toggleSelectAll(selectAll: Boolean) {
        val current = pendingInstallSelection ?: return
        if (isConfirmingSelection) return
        val nextKeys = if (selectAll) {
            current.items.mapTo(linkedSetOf()) { it.key }
        } else {
            emptySet()
        }
        pendingInstallSelection = current.copy(selectedKeys = nextKeys)
        selectionError = null
    }

    fun toggleSaveStore(checked: Boolean) {
        val current = pendingInstallSelection ?: return
        if (isConfirmingSelection || current.storeToSave == null) return
        pendingInstallSelection = current.copy(saveStoreChecked = checked)
        selectionError = null
    }

    fun confirmPendingSelection() {
        val current = pendingInstallSelection ?: return
        if (isConfirmingSelection) return
        val selected = current.items
            .filter { it.key in current.selectedKeys }
            .map { it.candidate }
        val store = current.storeToSave?.takeIf { current.saveStoreChecked }
        if (selected.isEmpty() && store == null) return

        isConfirmingSelection = true
        selectionError = null
        installProgressText = if (selected.isEmpty()) "Saving store..." else "Installing..."
        installProgressSubtitle = null
        scope.launch {
            val result = try {
                installSelectedCandidates(selected, store)
            } finally {
                isConfirmingSelection = false
                installProgressText = null
                installProgressSubtitle = null
            }
            result.onSuccess {
                addDialogVisible = false
                pendingInstallSelection = null
                sourceInputState.clearText()
                selectionError = null
            }.onFailure { err ->
                selectionError = err.message ?: "Failed to install selected extensions"
            }
        }
    }

    private suspend fun installSelectedCandidates(
        selected: List<EchoResolvedExtensionCandidate>,
        store: EchoResolvedStore?,
    ) = extensionComponent.installResolvedCandidates(
        candidates = selected,
        saveStore = store,
        onProgress = { idx, total, name, stage ->
            installProgressText = if (stage == "Saving store") {
                "Saving store..."
            } else {
                "$stage $name..."
            }
            installProgressSubtitle = if (total > 1 && stage != "Saving store") {
                "${idx + 1} of $total"
            } else {
                null
            }
        },
    )

    private fun runResolveFlow(
        progressLabel: String,
        failureFallback: String,
        resolve: suspend () -> Result<EchoResolvedSource>,
    ) {
        isInstallingExtension = true
        installProgressText = progressLabel
        installProgressSubtitle = null
        addExtensionError = null
        scope.launch {
            val result = try {
                resolve().fold(
                    onSuccess = { resolved -> handleResolvedSource(resolved) },
                    onFailure = { err -> Result.failure(err) },
                )
            } finally {
                isInstallingExtension = false
                installProgressText = null
                installProgressSubtitle = null
            }
            result.onSuccess {
                if (pendingInstallSelection == null) {
                    addDialogVisible = false
                    sourceInputState.clearText()
                    addExtensionError = null
                }
            }.onFailure { err ->
                addExtensionError = err.message ?: failureFallback
            }
        }
    }

    private suspend fun handleResolvedSource(resolved: EchoResolvedSource): Result<Unit> = when (resolved) {
        is EchoResolvedSource.Packages -> handleResolvedPackages(resolved.candidates)
        is EchoResolvedSource.Store -> handleResolvedStore(resolved.store)
    }

    private suspend fun handleResolvedPackages(
        candidates: List<EchoResolvedExtensionCandidate>,
    ): Result<Unit> {
        val visibleCandidates = filterVisibleCandidates(candidates)
        if (visibleCandidates.isEmpty()) {
            val msg = if (candidates.isNotEmpty()) {
                "18+ extensions are hidden (enable 18+ extensions in the menu to install)"
            } else {
                "No extensions found"
            }
            return Result.failure(IllegalStateException(msg))
        }
        if (visibleCandidates.size == 1 && candidates.size == 1) {
            return extensionComponent.installResolvedCandidates(
                candidates = visibleCandidates,
                saveStore = null,
                onProgress = { _, _, name, stage ->
                    installProgressText = "$stage $name..."
                    installProgressSubtitle = null
                },
            ).map { }
        }
        val items = deduplicateCandidateItems(visibleCandidates)
        val actionableKeys = items
            .filter { !isCandidateInstalled(it.candidate) || isCandidateUpdate(it.candidate) }
            .mapTo(linkedSetOf()) { it.key }
        val defaultSelected = actionableKeys.ifEmpty { items.mapTo(linkedSetOf()) { it.key } }
        setPendingSelection(
            PendingInstallSelection(
                title = "Select extensions",
                subtitle = "${items.size} extensions detected",
                items = items,
                selectedKeys = defaultSelected,
            ),
        )
        return Result.success(Unit)
    }

    private fun handleResolvedStore(store: EchoResolvedStore): Result<Unit> {
        if (store.entries.isEmpty()) {
            return Result.failure(IllegalStateException("Extension store '${store.name}' is empty"))
        }
        val visibleEntries = filterVisibleCandidates(store.entries)
        if (visibleEntries.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    "Store '${store.name}' only lists 18+ extensions (enable 18+ extensions in the menu)",
                ),
            )
        }
        val items = deduplicateCandidateItems(visibleEntries)
        val updatable = items.filter { isCandidateUpdate(it.candidate) }
        val notInstalled = items.filterNot { isCandidateInstalled(it.candidate) }
        val defaultSelected = if (items.size <= 3) {
            (updatable + notInstalled).mapTo(linkedSetOf()) { it.key }
        } else {
            updatable.mapTo(linkedSetOf()) { it.key }
        }
        val savableStore = store.takeIf { sanitizeHttpUrl(it.storeUrl) != null }
        setPendingSelection(
            PendingInstallSelection(
                title = store.name.ifBlank { "Extension Store" },
                subtitle = store.description ?: "${items.size} extensions available",
                items = items,
                selectedKeys = defaultSelected,
                storeToSave = savableStore,
                saveStoreChecked = savableStore != null,
            ),
        )
        return Result.success(Unit)
    }

    private fun filterVisibleCandidates(
        candidates: List<EchoResolvedExtensionCandidate>,
    ): List<EchoResolvedExtensionCandidate> = if (extensionComponent.showAdultExtensions) {
        candidates
    } else {
        candidates.filter { it.adultContent != EchoAdultContent.Yes }
    }

    private fun setPendingSelection(selection: PendingInstallSelection) {
        pendingInstallSelection = selection
        selectionError = null
        sourceInputState.clearText()
        addExtensionError = null
    }
}

internal fun deduplicateCandidateItems(
    candidates: List<EchoResolvedExtensionCandidate>,
): List<SelectionCandidateItem> {
    val seenCounts = hashMapOf<String, Int>()
    return candidates.map { candidate ->
        val baseKey = "${candidate.packageId}:${candidate.id}:${candidate.fileName}"
        val seen = seenCounts[baseKey] ?: 0
        seenCounts[baseKey] = seen + 1
        val uniqueKey = if (seen == 0) baseKey else "$baseKey#$seen"
        SelectionCandidateItem(key = uniqueKey, candidate = candidate)
    }
}

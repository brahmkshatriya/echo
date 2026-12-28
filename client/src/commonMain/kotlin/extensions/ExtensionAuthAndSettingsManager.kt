package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoPermissionEnforcer
import dev.brahmkshatriya.echo.host.KmpStorageEchoSettingsStore
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates extension authentication, persisted accounts and account-change notifications,
 * extension settings import/export/updates, and Wasm/link policy overrides.
 */
internal class ExtensionAuthAndSettingsManager(
    private val component: ExtensionComponent,
    private val registryStore: ExtensionRegistryStore,
    private val settingsStore: KmpStorageEchoSettingsStore,
    private val nativeHost: ExtensionNativeHostFactory,
    private val wasmHost: ExtensionWasmHost,
    private val packageLoader: ExtensionPackageLoader,
) {
    private val accountSyncLock = Mutex()
    private val accountMutationLock = Mutex()
    private val accountSyncJobs = linkedMapOf<String, Job>()
    private val accountSyncEpochs = linkedMapOf<String, Long>()

    suspend fun currentAccountSyncEpoch(extensionId: String): Long =
        accountSyncLock.withLock { accountSyncEpochs[extensionId] ?: 0L }

    suspend fun cancelAccountSync(extensionId: String) {
        accountSyncLock.withLock {
            accountSyncJobs.remove(extensionId)?.cancel()
            accountSyncEpochs[extensionId] = (accountSyncEpochs[extensionId] ?: 0L) + 1L
        }
    }

    fun cancelAllAccountSyncSync() {
        if (accountSyncLock.tryLock()) {
            try {
                accountSyncJobs.values.forEach { it.cancel() }
                accountSyncJobs.clear()
            } finally {
                accountSyncLock.unlock()
            }
        }
    }

    suspend fun updatePermissionPolicy(
        extensionId: String,
        policy: EchoExtensionPermissionPolicy,
    ): Result<Boolean> =
        component.runLockedCatching(errorFallback = "Failed to update permissions for '$extensionId'") {
            val current = component.extensionMap[extensionId] ?: error("Unknown extension '$extensionId'")
            if (current.runtime != EchoRuntimeKind.Wasm) return@runLockedCatching false
            if (policy.isDefault) {
                component.permissionPolicies.remove(extensionId)
            } else {
                component.permissionPolicies[extensionId] = policy
            }
            registryStore.persistPermissionPolicies(component.permissionPolicies)
            component.extensionMap[extensionId] = current.copy(permissionPolicy = policy)
            val needsReload = current.isLoaded && wasmHost.updatePermissionPolicy(extensionId, policy)
            if (needsReload && current.enabled) {
                packageLoader.unloadSingleExtensionLocked(extensionId, current.runtime)
                packageLoader.reloadSingleExtensionLocked(component.extensionMap[extensionId] ?: current)
                component.ensureValidContentSelectionLocked()
            }
            component.publishStateLocked()
            needsReload
        }

    suspend fun updateLinkPolicy(
        extensionId: String,
        policy: ExtensionLinkPolicy,
    ): Result<Unit> =
        component.runLockedCatching(errorFallback = "Failed to update link settings for '$extensionId'") {
            val current = component.extensionMap[extensionId] ?: error("Unknown extension '$extensionId'")
            val cleanPolicy = policy.copy(
                disabledRules = policy.disabledRules.mapNotNull { it.normalized() }.toSet(),
            )
            if (cleanPolicy.isDefault) {
                component.linkPolicies.remove(extensionId)
            } else {
                component.linkPolicies[extensionId] = cleanPolicy
            }
            registryStore.persistLinkPolicies(component.linkPolicies)
            component.extensionMap[extensionId] = current.copy(linkPolicy = cleanPolicy)
            component.publishStateLocked()
        }

    suspend fun exportSettingsJson(extensionId: String): String =
        withContext(component.dispatcher) {
            val stored = settingsStore.getAll(extensionId)
            val fallback = component.lifecycleLock.withLock {
                component.extensionMap[extensionId]?.settingsValues.orEmpty()
            }
            registryStore.encodeSettingsPretty(fallback + stored)
        }

    suspend fun importSettingsJson(extensionId: String, rawJson: String): Result<Int> =
        component.runDetachedCatching(errorFallback = "Failed to import settings") {
            val decoded = registryStore.decodeSettingsMap(rawJson)
            val current = component.get(extensionId) ?: error("Unknown extension '$extensionId'")
            for ((key, value) in decoded) {
                current.handle?.updateSetting(key, value)
                settingsStore.set(extensionId, key, value)
            }
            component.clearLyricsCacheIfApplicable(current)
            component.lifecycleLock.withLock {
                val latest = component.extensionMap[extensionId] ?: return@withLock
                component.extensionMap[extensionId] = latest.copy(settingsValues = latest.settingsValues + decoded)
                component.publishStateLocked()
            }
            decoded.size
        }

    suspend fun updateSetting(extensionId: String, key: String, encodedValue: String): Result<Unit> =
        component.runDetachedCatching(errorFallback = "Failed to update setting '$key'") {
            val current = component.get(extensionId) ?: error("Unknown extension '$extensionId'")
            val previousValue = current.settingsValues[key]
            settingsStore.set(extensionId, key, encodedValue)
            component.lifecycleLock.withLock {
                val latest = component.extensionMap[extensionId] ?: return@withLock
                component.extensionMap[extensionId] = latest.copy(
                    settingsValues = latest.settingsValues + (key to encodedValue),
                )
                component.publishStateLocked()
            }
            try {
                current.handle?.updateSetting(key, encodedValue)
                component.clearLyricsCacheIfApplicable(current)
            } catch (err: Throwable) {
                if (previousValue == null) {
                    settingsStore.remove(extensionId, key)
                } else {
                    settingsStore.set(extensionId, key, previousValue)
                }
                component.lifecycleLock.withLock {
                    val latest = component.extensionMap[extensionId] ?: return@withLock
                    val reverted = if (previousValue == null) {
                        latest.settingsValues - key
                    } else {
                        latest.settingsValues + (key to previousValue)
                    }
                    component.extensionMap[extensionId] = latest.copy(settingsValues = reverted)
                    component.publishStateLocked()
                }
                throw err
            }
        }

    suspend fun invokeSettingAction(extensionId: String, key: String): Result<Boolean> =
        component.runDetachedCatching {
            val handle = component.requireLoadedHandle(extensionId)
            val beforeMessageId = nativeHost.currentRequestId
            handle.invokeSettingAction(key)
            nativeHost.currentRequestId > beforeMessageId
        }

    suspend fun submitFormLogin(
        extensionId: String,
        methodId: String,
        values: Map<String, String>,
    ): Result<AuthResult> = component.runDetachedCatching {
        val handle = component.requireLoadedHandle(extensionId)
        handle.submitFormLogin(methodId, values).also { applyAuthResult(extensionId, it) }
    }

    suspend fun completeWebLogin(
        extensionId: String,
        method: AuthMethodSpec.WebLogin,
    ): Result<AuthResult> = runCatchingNonCancellation {
        val ext = component.getExtensionSnapshot(extensionId)
            ?: component.get(extensionId)
            ?: error("Extension '$extensionId' is not loaded")
        val handle = ext.handle ?: error("Extension '$extensionId' is not loaded")
        enforceWasmWebViewTaskPermissions(ext, method.task)
        val webResult = nativeHost.runWebView(
            extensionId,
            method.task.copy(profile = WebProfile.Ephemeral, interactive = true),
        )
        component.runDetached {
            handle.completeWebLogin(method.id, webResult).also { applyAuthResult(extensionId, it) }
        }
    }

    private fun enforceWasmWebViewTaskPermissions(
        ext: ManagedExtension,
        task: WebViewTask,
    ) {
        if (ext.runtime != EchoRuntimeKind.Wasm) return
        val effective = EchoPermissionEnforcer.resolve(
            declared = ext.entry.permissions,
            declaredShared = ext.manifest.sharedPermissions,
            policy = ext.permissionPolicy,
        )
        EchoPermissionEnforcer.checkWebViewUrl(ext.id, effective, task.url)
        task.captureCookieUrls.forEach { cookieUrl ->
            EchoPermissionEnforcer.checkWebViewUrl(ext.id, effective, cookieUrl)
        }
    }

    suspend fun completeOAuthLogin(
        extensionId: String,
        methodId: String,
        callbackUrl: String,
        code: String? = null,
    ): Result<AuthResult> = component.runDetachedCatching {
        val handle = component.requireLoadedHandle(extensionId)
        handle.completeOAuthLogin(methodId, callbackUrl, code).also { applyAuthResult(extensionId, it) }
    }

    suspend fun selectAccount(extensionId: String, accountId: String?): Result<Unit> =
        component.runDetachedCatching(errorFallback = "Failed to switch account") {
            val selected = accountMutationLock.withLock {
                val persisted = registryStore.readAccounts(extensionId)
                val target = accountId?.let { targetId ->
                    persisted.accounts.firstOrNull { it.id == targetId }
                        ?: error("Account '$targetId' not found for '$extensionId'")
                }
                persistAccounts(extensionId, persisted.copy(activeAccountId = target?.id))
                target
            }
            scheduleAccountNotification(extensionId, selected)
        }

    suspend fun signOutAccount(extensionId: String, accountId: String): Result<Unit> =
        component.runDetachedCatching(errorFallback = "Failed to sign out account") {
            val [wasActive, nextAccount] = accountMutationLock.withLock {
                val persisted = registryStore.readAccounts(extensionId)
                val remaining = persisted.accounts.filterNot { it.id == accountId }
                val activeChanged = persisted.activeAccountId == accountId
                val nextActiveId = if (activeChanged) {
                    remaining.firstOrNull()?.id
                } else {
                    persisted.activeAccountId
                }
                val next = remaining.firstOrNull { it.id == nextActiveId }
                registryStore.removeAccountSecrets(extensionId, accountId)
                persistAccounts(extensionId, PersistedExtensionAccounts(remaining, nextActiveId))
                activeChanged to next
            }
            if (wasActive) {
                scheduleAccountNotification(extensionId, nextAccount)
            }
        }

    private suspend fun applyAuthResult(extensionId: String, result: AuthResult) {
        withContext(component.dispatcher) {
            val newActive = accountMutationLock.withLock {
                val existing = registryStore.readAccounts(extensionId)
                val mergedById = existing.accounts.associateBy { it.id }.toMutableMap()
                result.accounts.forEach { mergedById[it.id] = it }
                val active = result.accounts.firstOrNull()
                if (active != null && result.secrets.data.isNotEmpty()) {
                    registryStore.saveAccountSecrets(extensionId, active.id, result.secrets)
                }
                val nextState = PersistedExtensionAccounts(
                    accounts = mergedById.values.toList(),
                    activeAccountId = active?.id ?: existing.activeAccountId,
                )
                persistAccounts(extensionId, nextState)
                active
            }
            scheduleAccountNotification(extensionId, newActive)
        }
    }

    private suspend fun persistAccounts(extensionId: String, accounts: PersistedExtensionAccounts) {
        registryStore.writeAccounts(extensionId, accounts)
        component.lifecycleLock.withLock {
            val existing = component.extensionMap[extensionId] ?: return@withLock
            component.extensionMap[extensionId] = existing.copy(
                accounts = accounts.accounts,
                activeAccountId = accounts.activeAccountId,
            )
            component.publishStateLocked()
        }
    }

    private suspend fun scheduleAccountNotification(
        extensionId: String,
        account: Account?,
    ) {
        val handle = withContext(component.uiDispatcher) { component.get(extensionId)?.handle } ?: return
        val epoch = accountSyncLock.withLock {
            val next = (accountSyncEpochs[extensionId] ?: 0L) + 1L
            accountSyncEpochs[extensionId] = next
            accountSyncJobs.remove(extensionId)?.cancel()
            next
        }
        component.emitAccountSwitchingSignal(extensionId)
        val job = component.scope.launch(component.dispatcher) {
            runCatchingNonCancellation {
                handle.notifyAccountChanged(account)
                if (currentAccountSyncEpoch(extensionId) == epoch) {
                    nativeHost.emitExtensionEvent(
                        extensionId = extensionId,
                        event = ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All),
                    )
                }
            }.onFailure { err ->
                echoPlatformLog(EchoLogLevel.Warn, "EchoExt", "Account sync failed for '$extensionId': ${err.message}", err)
                if (currentAccountSyncEpoch(extensionId) == epoch) {
                    component.setLastErrorOnUi(err.message ?: "Failed to switch account")
                    // Release feeds suspended in AccountFeedSignal.Switching so they never wedge loading.
                    nativeHost.emitExtensionEvent(
                        extensionId = extensionId,
                        event = ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All),
                    )
                }
            }
        }
        accountSyncLock.withLock {
            if (accountSyncEpochs[extensionId] == epoch) {
                accountSyncJobs[extensionId] = job
            } else {
                job.cancel()
            }
        }
    }
}

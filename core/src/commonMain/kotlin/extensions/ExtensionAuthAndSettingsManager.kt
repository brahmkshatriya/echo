package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.dsl.EchoAccounts
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoPermissionEnforcer
import dev.brahmkshatriya.echo.host.KmpStorageEchoSettingsStore
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AccountSecrets
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates extension authentication, persisted accounts and account-change notifications,
 * extension settings import/export/updates, and Wasm/link policy overrides.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ExtensionAuthAndSettingsManager(
    private val component: ExtensionComponent,
    private val registryStore: ExtensionRegistryStore,
    private val settingsStore: KmpStorageEchoSettingsStore,
    private val hostCoordinator: ExtensionHostCoordinator,
    private val wasmHost: ExtensionWasmHost,
    private val packageLoader: ExtensionPackageLoader,
) {
    private val accountSyncLock = Mutex()
    private val accountMutationLock = Mutex()
    private val accountSyncJobs = linkedMapOf<String, Job>()
    private val accountSyncEpochs = linkedMapOf<String, Long>()
    private val reauthPromptCount = AtomicLong(0L)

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
            if (policy.isDefault) {
                component.permissionPolicies.remove(extensionId)
            } else {
                component.permissionPolicies[extensionId] = policy
            }
            registryStore.persistPermissionPolicies(component.permissionPolicies)
            component.extensionMap[extensionId] = current.copy(permissionPolicy = policy)
            val needsReload = current.isLoaded && wasmHost.updatePermissionPolicy(extensionId, policy)
            if (needsReload && current.enabled) {
                packageLoader.unloadSingleExtensionLocked(extensionId)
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
            val [fallback, schema] = component.lifecycleLock.withLock {
                val ext = component.extensionMap[extensionId]
                ext?.settingsValues.orEmpty() to ext?.settingsSchema.orEmpty()
            }
            val secretKeys = collectSecretSettingKeys(schema)
            val exportable = (fallback + stored).filterKeys { it !in secretKeys }
            registryStore.encodeSettingsPretty(exportable)
        }

    private fun collectSecretSettingKeys(schema: List<SettingSchemaItem>): Set<String> {
        val result = hashSetOf<String>()
        fun walk(items: List<SettingSchemaItem>) {
            for (item in items) {
                when (item) {
                    is SettingSchemaItem.Text -> if (item.secret) result.add(item.key)
                    is SettingSchemaItem.Category -> walk(item.items)
                    is SettingSchemaItem.Page -> walk(item.items)
                    else -> Unit
                }
            }
        }
        walk(schema)
        return result
    }

    suspend fun importSettingsJson(extensionId: String, rawJson: String): Result<Int> =
        component.runDetachedCatching(errorFallback = "Failed to import settings") {
            val decoded = registryStore.decodeSettingsMap(rawJson)
            val current = component.get(extensionId) ?: error("Unknown extension '$extensionId'")
            for ([key, value] in decoded) {
                val previous = settingsStore.getAll(extensionId)[key]
                settingsStore.set(extensionId, key, value)
                try {
                    current.handle?.updateSetting(key, value)
                } catch (err: Throwable) {
                    if (previous == null) {
                        settingsStore.remove(extensionId, key)
                    } else {
                        settingsStore.set(extensionId, key, previous)
                    }
                    throw err
                }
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
            val beforeMessageId = hostCoordinator.currentRequestId
            val beforeReauthCount = reauthPromptCount.load()
            handle.invokeSettingAction(key)
            hostCoordinator.currentRequestId > beforeMessageId ||
                reauthPromptCount.load() > beforeReauthCount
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
        val webResult = hostCoordinator.runWebView(
            extensionId,
            method.task.copy(interactive = true),
        )
        component.runDetached {
            handle.completeWebLogin(method.id, webResult).also { applyAuthResult(extensionId, it) }
        }
    }

    private fun enforceWasmWebViewTaskPermissions(
        ext: ManagedExtension,
        task: WebViewTask,
    ) {
        val effective = EchoPermissionEnforcer.resolve(
            declared = ext.entry.permissions,
            policy = ext.permissionPolicy,
        )
        EchoPermissionEnforcer.checkWebViewUrl(ext.id, effective, task.url)
        task.captureCookieUrls.forEach { cookieUrl ->
            EchoPermissionEnforcer.checkWebViewUrl(ext.id, effective, cookieUrl)
        }
    }

    fun createAccountsAdapter(extensionId: String): EchoAccounts = object : EchoAccounts {
        override suspend fun current(): Account? = withContext(component.dispatcher) {
            accountMutationLock.withLock {
                val persisted = registryStore.readAccounts(extensionId)
                persisted.activeAccountId?.let { id -> persisted.accounts.firstOrNull { it.id == id } }
            }
        }

        override suspend fun list(): List<Account> = withContext(component.dispatcher) {
            accountMutationLock.withLock {
                registryStore.readAccounts(extensionId).accounts
            }
        }

        override suspend fun getSecret(key: String, accountId: String?): String? =
            withContext(component.dispatcher) {
                accountMutationLock.withLock {
                    val targetId = resolveExistingAccountIdLocked(extensionId, accountId) ?: return@withLock null
                    registryStore.readAccountSecrets(extensionId, targetId)[key]
                }
            }

        override suspend fun getSecrets(accountId: String?): Map<String, String> =
            withContext(component.dispatcher) {
                accountMutationLock.withLock {
                    val targetId = resolveExistingAccountIdLocked(extensionId, accountId) ?: return@withLock emptyMap()
                    registryStore.readAccountSecrets(extensionId, targetId)
                }
            }

        override suspend fun putSecret(key: String, value: String, accountId: String?) {
            putSecrets(mapOf(key to value), accountId)
        }

        override suspend fun putSecrets(secrets: Map<String, String>, accountId: String?) {
            if (secrets.isEmpty()) return
            withContext(component.dispatcher) {
                accountMutationLock.withLock {
                    val targetId = requireExistingAccountIdLocked(extensionId, accountId)
                    val merged = registryStore.readAccountSecrets(extensionId, targetId) + secrets
                    registryStore.saveAccountSecrets(extensionId, targetId, AccountSecrets(merged))
                }
            }
        }

        override suspend fun removeSecret(key: String, accountId: String?) {
            withContext(component.dispatcher) {
                accountMutationLock.withLock {
                    val targetId = resolveExistingAccountIdLocked(extensionId, accountId) ?: return@withLock
                    val existing = registryStore.readAccountSecrets(extensionId, targetId)
                    if (key !in existing) return@withLock
                    val updated = existing - key
                    if (updated.isEmpty()) {
                        registryStore.removeAccountSecrets(extensionId, targetId)
                    } else {
                        registryStore.saveAccountSecrets(extensionId, targetId, AccountSecrets(updated))
                    }
                }
            }
        }

        override suspend fun upsert(
            account: Account,
            secrets: Map<String, String>?,
            replaceSecrets: Boolean,
            select: Boolean,
        ) = upsertExtensionAccount(extensionId, account, secrets, replaceSecrets, select)

        override suspend fun select(accountId: String?) =
            selectExtensionAccount(extensionId, accountId)

        override suspend fun signOut(accountId: String?) =
            signOutExtensionAccount(extensionId, accountId)

        override suspend fun requestReauth(message: String?, accountId: String?) {
            reauthPromptCount.addAndFetch(1L).let { }
            val extName = component.getExtensionSnapshot(extensionId)?.name ?: extensionId
            val prompt = message?.takeIf(String::isNotBlank)
                ?: "$extName requires you to sign in again"
            component.scope.launch(component.dispatcher) {
                runCatchingNonCancellation {
                    val clicked = hostCoordinator.showExtensionSnackbar(
                        extensionId = extensionId,
                        text = prompt,
                        actionLabel = "Sign in",
                    )
                    if (clicked) {
                        component.requestOpenLogin(extensionId)
                    }
                }
            }
        }
    }

    suspend fun selectAccount(extensionId: String, accountId: String?): Result<Unit> =
        component.runDetachedCatching(errorFallback = "Failed to switch account") {
            val selected = accountMutationLock.withLock {
                val persisted = registryStore.readAccounts(extensionId)
                val target = accountId?.let { targetId ->
                    persisted.accounts.firstOrNull { it.id == targetId }
                        ?: error("Account '$targetId' not found for '$extensionId'")
                }
                registryStore.writeAccounts(extensionId, persisted.copy(activeAccountId = target?.id))
                target
            }
            syncAccountsToComponent(extensionId)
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
                registryStore.writeAccounts(extensionId, PersistedExtensionAccounts(remaining, nextActiveId))
                activeChanged to next
            }
            syncAccountsToComponent(extensionId)
            if (wasActive) {
                scheduleAccountNotification(extensionId, nextAccount)
            }
        }

    private suspend fun applyAuthResult(extensionId: String, result: AuthResult) {
        withContext(component.dispatcher) {
            val newActive = accountMutationLock.withLock {
                val existing = registryStore.readAccounts(extensionId)
                val mergedById = existing.accounts.associateBy { it.id }.toMutableMap()
                result.accounts.forEach { acc ->
                    mergedById[acc.id] = acc
                    if (result.secrets.data.isNotEmpty()) {
                        registryStore.saveAccountSecrets(extensionId, acc.id, result.secrets)
                    }
                }
                val active = result.accounts.firstOrNull()
                val nextActiveId = active?.id ?: existing.activeAccountId
                val nextState = PersistedExtensionAccounts(
                    accounts = mergedById.values.toList(),
                    activeAccountId = nextActiveId,
                )
                registryStore.writeAccounts(extensionId, nextState)
                nextActiveId?.let { id -> nextState.accounts.firstOrNull { it.id == id } }
            }
            syncAccountsToComponent(extensionId)
            scheduleAccountNotification(extensionId, newActive)
        }
    }

    private suspend fun resolveExistingAccountIdLocked(
        extensionId: String,
        accountId: String?,
    ): String? {
        val persisted = registryStore.readAccounts(extensionId)
        val target = accountId ?: persisted.activeAccountId ?: return null
        return target.takeIf { id -> persisted.accounts.any { it.id == id } }
    }

    private suspend fun requireExistingAccountIdLocked(
        extensionId: String,
        accountId: String?,
    ): String {
        val persisted = registryStore.readAccounts(extensionId)
        val target = accountId ?: persisted.activeAccountId
            ?: throw EchoError.LoginRequired.asException("No active account")
        if (persisted.accounts.none { it.id == target }) {
            throw EchoError.LoginRequired.asException("Account '$target' is not signed in")
        }
        return target
    }

    private suspend fun upsertExtensionAccount(
        extensionId: String,
        account: Account,
        secrets: Map<String, String>?,
        replaceSecrets: Boolean,
        select: Boolean,
    ) {
        val notifyTarget: Account? = withContext(component.dispatcher) {
            accountMutationLock.withLock {
                val persisted = registryStore.readAccounts(extensionId)
                val mergedById = persisted.accounts.associateBy { it.id }.toMutableMap()
                mergedById[account.id] = account
                if (secrets != null) {
                    writeUpsertedSecretsLocked(extensionId, account.id, secrets, replaceSecrets)
                }
                val nextActiveId = if (select) account.id else persisted.activeAccountId
                val activeChanged = select && persisted.activeAccountId != account.id
                registryStore.writeAccounts(
                    extensionId,
                    PersistedExtensionAccounts(mergedById.values.toList(), nextActiveId),
                )
                if (activeChanged) account else null
            }
        }
        scheduleAccountsUiSync(extensionId)
        if (notifyTarget != null) {
            scheduleAccountNotification(extensionId, notifyTarget)
        }
    }

    private suspend fun writeUpsertedSecretsLocked(
        extensionId: String,
        accountId: String,
        secrets: Map<String, String>,
        replaceSecrets: Boolean,
    ) {
        if (replaceSecrets) {
            if (secrets.isEmpty()) {
                registryStore.removeAccountSecrets(extensionId, accountId)
            } else {
                registryStore.saveAccountSecrets(extensionId, accountId, AccountSecrets(secrets))
            }
            return
        }
        if (secrets.isEmpty()) return
        val merged = registryStore.readAccountSecrets(extensionId, accountId) + secrets
        registryStore.saveAccountSecrets(extensionId, accountId, AccountSecrets(merged))
    }

    private suspend fun selectExtensionAccount(extensionId: String, accountId: String?) {
        val [changed, target] = withContext(component.dispatcher) {
            accountMutationLock.withLock {
                val persisted = registryStore.readAccounts(extensionId)
                val resolved = accountId?.let { targetId ->
                    persisted.accounts.firstOrNull { it.id == targetId }
                        ?: throw EchoError.Custom("account_not_found", "Account '$targetId' not found")
                            .asException("Account '$targetId' not found")
                }
                val didChange = persisted.activeAccountId != resolved?.id
                if (didChange) {
                    registryStore.writeAccounts(extensionId, persisted.copy(activeAccountId = resolved?.id))
                }
                didChange to resolved
            }
        }
        if (!changed) return
        scheduleAccountsUiSync(extensionId)
        scheduleAccountNotification(extensionId, target)
    }

    private suspend fun signOutExtensionAccount(extensionId: String, accountId: String?) {
        val [didMutate, wasActive, nextAccount] = withContext(component.dispatcher) {
            accountMutationLock.withLock {
                val persisted = registryStore.readAccounts(extensionId)
                val targetId = accountId ?: persisted.activeAccountId
                    ?: return@withLock Triple(false, false, null)
                val hadAccount = persisted.accounts.any { it.id == targetId }
                val activeChanged = persisted.activeAccountId == targetId
                if (!hadAccount && !activeChanged) {
                    return@withLock Triple(false, false, null)
                }
                val remaining = persisted.accounts.filterNot { it.id == targetId }
                val nextActiveId = if (activeChanged) {
                    remaining.firstOrNull()?.id
                } else {
                    persisted.activeAccountId
                }
                val next = remaining.firstOrNull { it.id == nextActiveId }
                registryStore.removeAccountSecrets(extensionId, targetId)
                registryStore.writeAccounts(extensionId, PersistedExtensionAccounts(remaining, nextActiveId))
                Triple(true, activeChanged, next)
            }
        }
        if (!didMutate) return
        scheduleAccountsUiSync(extensionId)
        if (wasActive) {
            scheduleAccountNotification(extensionId, nextAccount)
        }
    }

    private fun scheduleAccountsUiSync(extensionId: String) {
        component.scope.launch(component.dispatcher) {
            runCatchingNonCancellation { syncAccountsToComponent(extensionId) }
        }
    }

    private suspend fun syncAccountsToComponent(extensionId: String) {
        val latest = accountMutationLock.withLock { registryStore.readAccounts(extensionId) }
        component.lifecycleLock.withLock {
            val existing = component.extensionMap[extensionId] ?: return@withLock
            component.extensionMap[extensionId] = existing.copy(
                accounts = latest.accounts,
                activeAccountId = latest.activeAccountId,
            )
            component.publishStateLocked()
        }
    }

    private suspend fun scheduleAccountNotification(
        extensionId: String,
        account: Account?,
    ) {
        val handle = component.getExtensionSnapshot(extensionId)?.handle
            ?: withContext(component.uiDispatcher) { component.get(extensionId)?.handle }
            ?: return
        val epoch = accountSyncLock.withLock {
            val next = (accountSyncEpochs[extensionId] ?: 0L) + 1L
            accountSyncEpochs[extensionId] = next
            accountSyncJobs.remove(extensionId)?.cancel()
            next
        }
        component.emitAccountSwitchingSignal(extensionId)
        val job = component.scope.launch(component.dispatcher) {
            runCatchingNonCancellation {
                val secrets = account?.let { acc ->
                    accountMutationLock.withLock { registryStore.readAccountSecrets(extensionId, acc.id) }
                }.orEmpty()
                if (currentAccountSyncEpoch(extensionId) != epoch) return@runCatchingNonCancellation
                handle.notifyAccountChanged(account, secrets)
                if (currentAccountSyncEpoch(extensionId) == epoch) {
                    hostCoordinator.emitExtensionEvent(
                        extensionId = extensionId,
                        event = ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All),
                    )
                }
            }.onFailure { err ->
                echoPlatformLog(EchoLogLevel.Warn, "EchoExt", "Account sync failed for '$extensionId': ${err.message}", err)
                if (currentAccountSyncEpoch(extensionId) == epoch) {
                    component.setLastErrorOnUi(err.message ?: "Failed to switch account")
                    // Release feeds suspended in AccountFeedSignal.Switching so they never wedge loading.
                    hostCoordinator.emitExtensionEvent(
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

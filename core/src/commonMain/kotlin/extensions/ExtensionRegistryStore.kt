package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.models.AccountSecrets
import dev.brahmkshatriya.kmpstorage.KmpStorage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal const val AUTO_UPDATE_CHECK_INTERVAL_MS: Long = 6L * 60L * 60L * 1000L

private const val MAX_EXTENSION_SEARCH_HISTORY: Int = 10

private const val KEY_VALUE_REGISTRY_STORE = "echo-extensions-registry"
private const val KEY_VALUE_ACCOUNTS_STORE = "echo-ext-accounts"
private const val KEY_VALUE_UI_PREFS_STORE = "echo-ui-prefs"
private const val KEY_INSTALLED_RECORDS = "installed_file_packages"
private const val KEY_SAVED_EXTENSION_STORES = "saved_extension_stores"
private const val KEY_CACHED_STORE_EXTENSIONS = "cached_store_extensions"
private const val KEY_LAST_UPDATE_CHECK_EPOCH_MS = "last_update_check_epoch_ms"
private const val KEY_DISABLED_EXTENSION_IDS = "disabled_extension_ids"
private const val KEY_EXTENSION_PERMISSION_POLICIES = "extension_permission_policies"
private const val KEY_EXTENSION_LINK_POLICIES = "extension_link_policies"
private const val KEY_EXTENSION_ORDER = "extension_order"
private const val KEY_EXTENSION_SEARCH_HISTORY = "extension_search_history"
private const val KEY_SELECTED_CONTENT_EXTENSION_ID = "selected_content_extension_id"
private const val KEY_PREFERRED_WEB_VIEW_BACKEND = "preferred_webview_backend"
private const val KEY_ALLOW_ADULT_CONTENT = "allow_adult_content"
private const val KEY_EXTENSION_WEB_VIEW_PROFILES = "extension_webview_profiles"
private const val KEY_CACHED_WASM_METADATA = "cached_wasm_handshake_metadata_v1"
private const val SECRET_ACCOUNT_SCOPE_PREFIX = "echo-account-secrets:"

internal data class LoadedRegistryState(
    val selectedContentExtensionId: String?,
    val preferredWebViewBackendId: String?,
    val showAdultExtensions: Boolean,
    val disabledExtensionIds: List<String>?,
    val permissionPolicies: Map<String, EchoExtensionPermissionPolicy>?,
    val linkPolicies: Map<String, ExtensionLinkPolicy>?,
    val installedRecords: List<InstalledExtensionRecord>?,
    val extensionOrder: List<String>?,
    val searchHistory: List<String>?,
    val savedStores: List<SavedExtensionStore>?,
    val cachedStoreExtensions: List<AvailableExtension>?,
    val webViewProfiles: Map<String, MutableSet<String>>?,
    val cachedWasmMetadata: Map<String, CachedWasmHandshakeMetadata>?,
)

/**
 * Persistent key-value and credential-vault store backing [ExtensionComponent] registry state,
 * extension accounts, and host UI preferences.
 */
internal class ExtensionRegistryStore(
    private val storage: KmpStorage,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val uiDispatcher: CoroutineDispatcher,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val prettyJson = Json { prettyPrint = true }
    private val registryKv = storage.keyValue(KEY_VALUE_REGISTRY_STORE)
    private val accountsKv = storage.keyValue(KEY_VALUE_ACCOUNTS_STORE)
    private val uiPrefsKv = storage.keyValue(KEY_VALUE_UI_PREFS_STORE)
    private val adultPrefLock = Mutex()
    private val searchHistoryLock = Mutex()

    var extensionSearchHistory by mutableStateOf<List<String>>(emptyList())
        private set

    var preferredWebViewBackendId by mutableStateOf<String?>(null)
        private set

    var showAdultExtensions by mutableStateOf(false)
        private set

    fun applyRemoteMirrorState(
        searchHistory: List<String>,
        preferredWebViewBackendId: String?,
        showAdultExtensions: Boolean,
    ) {
        this.extensionSearchHistory = searchHistory
        this.preferredWebViewBackendId = preferredWebViewBackendId
        this.showAdultExtensions = showAdultExtensions
    }

    fun restoreUiPreferencesOnUi(state: LoadedRegistryState) {
        preferredWebViewBackendId = state.preferredWebViewBackendId
        showAdultExtensions = state.showAdultExtensions
        state.searchHistory?.let { extensionSearchHistory = it }
    }

    fun addExtensionSearchHistory(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        val updated = buildList {
            add(normalized)
            extensionSearchHistory.forEach { existing ->
                if (!existing.equals(normalized, ignoreCase = true) && size < MAX_EXTENSION_SEARCH_HISTORY) {
                    add(existing)
                }
            }
        }
        extensionSearchHistory = updated
        persistSearchHistoryAsync()
    }

    fun removeExtensionSearchHistory(query: String) {
        val updated = extensionSearchHistory.filterNot { it == query }
        if (updated.size == extensionSearchHistory.size) return
        extensionSearchHistory = updated
        persistSearchHistoryAsync()
    }

    fun clearExtensionSearchHistory() {
        if (extensionSearchHistory.isEmpty()) return
        extensionSearchHistory = emptyList()
        persistSearchHistoryAsync()
    }

    suspend fun setPreferredWebViewBackend(backendId: String?) {
        val normalized = backendId?.trim()?.takeIf(String::isNotBlank)
        if (normalized == null) {
            registryKv.remove(KEY_PREFERRED_WEB_VIEW_BACKEND)
        } else {
            registryKv.putString(KEY_PREFERRED_WEB_VIEW_BACKEND, normalized)
        }
        withContext(uiDispatcher) { preferredWebViewBackendId = normalized }
    }

    fun updateShowAdultExtensions(enabled: Boolean) {
        showAdultExtensions = enabled
        scope.launch(dispatcher) {
            adultPrefLock.withLock {
                val latest = withContext(uiDispatcher) { showAdultExtensions }
                registryKv.putString(KEY_ALLOW_ADULT_CONTENT, latest.toString())
            }
        }
    }

    private fun persistSearchHistoryAsync() {
        scope.launch(dispatcher) {
            searchHistoryLock.withLock {
                val latest = withContext(uiDispatcher) { extensionSearchHistory }
                persistSearchHistory(latest)
            }
        }
    }

    suspend fun loadPersistedState(): LoadedRegistryState {
        val selectedId = registryKv.getString(KEY_SELECTED_CONTENT_EXTENSION_ID)
        val backendId = registryKv.getString(KEY_PREFERRED_WEB_VIEW_BACKEND)?.takeIf(String::isNotBlank)
        val showAdult = registryKv.getString(KEY_ALLOW_ADULT_CONTENT)?.toBooleanStrictOrNull() == true

        val permissionPolicies = readJson<Map<String, EchoExtensionPermissionPolicy>>(KEY_EXTENSION_PERMISSION_POLICIES)
            ?.filterValues { !it.isDefault }
        val linkPolicies = readJson<Map<String, ExtensionLinkPolicy>>(KEY_EXTENSION_LINK_POLICIES)
            ?.entries
            ?.mapNotNull { entry ->
                val normalized = entry.value.copy(
                    disabledRules = entry.value.disabledRules.mapNotNull { it.normalized() }.toSet(),
                )
                if (normalized.isDefault) null else entry.key to normalized
            }
            ?.toMap()
        val searchHistory = readJson<List<String>>(KEY_EXTENSION_SEARCH_HISTORY)
            ?.mapNotNull { entry -> entry.trim().takeIf { it.isNotEmpty() } }
            ?.distinctBy { it.lowercase() }
            ?.take(MAX_EXTENSION_SEARCH_HISTORY)
        val webViewProfiles = readJson<Map<String, List<String>>>(KEY_EXTENSION_WEB_VIEW_PROFILES)
            ?.entries
            ?.mapNotNull { entry ->
                val cleaned = entry.value.mapNotNull { it.takeIf(String::isNotBlank) }.toMutableSet()
                if (cleaned.isEmpty()) null else entry.key to cleaned
            }
            ?.toMap()

        return LoadedRegistryState(
            selectedContentExtensionId = selectedId,
            preferredWebViewBackendId = backendId,
            showAdultExtensions = showAdult,
            disabledExtensionIds = readJson<List<String>>(KEY_DISABLED_EXTENSION_IDS),
            permissionPolicies = permissionPolicies,
            linkPolicies = linkPolicies,
            installedRecords = readJson<List<InstalledExtensionRecord>>(KEY_INSTALLED_RECORDS),
            extensionOrder = readJson<List<String>>(KEY_EXTENSION_ORDER)?.distinct(),
            searchHistory = searchHistory,
            savedStores = readJson<List<SavedExtensionStore>>(KEY_SAVED_EXTENSION_STORES),
            cachedStoreExtensions = readJson<List<AvailableExtension>>(KEY_CACHED_STORE_EXTENSIONS),
            webViewProfiles = webViewProfiles,
            cachedWasmMetadata = readJson<Map<String, CachedWasmHandshakeMetadata>>(KEY_CACHED_WASM_METADATA),
        )
    }

    suspend fun persistInstalledRecords(records: Collection<InstalledExtensionRecord>) {
        writeJson(KEY_INSTALLED_RECORDS, records.toList())
    }

    suspend fun persistSavedStores(stores: List<SavedExtensionStore>) {
        writeJson(KEY_SAVED_EXTENSION_STORES, stores)
    }

    suspend fun persistCachedStoreExtensions(items: List<AvailableExtension>) {
        writeJson(KEY_CACHED_STORE_EXTENSIONS, items)
    }

    suspend fun persistDisabledIds(ids: Collection<String>) {
        writeJson(KEY_DISABLED_EXTENSION_IDS, ids.toList())
    }

    suspend fun persistPermissionPolicies(policies: Map<String, EchoExtensionPermissionPolicy>) {
        writeJson(KEY_EXTENSION_PERMISSION_POLICIES, policies.toMap())
    }

    suspend fun persistLinkPolicies(policies: Map<String, ExtensionLinkPolicy>) {
        writeJson(KEY_EXTENSION_LINK_POLICIES, policies.toMap())
    }

    suspend fun persistExtensionOrder(order: List<String>) {
        writeJson(KEY_EXTENSION_ORDER, order.toList())
    }

    suspend fun persistSearchHistory(history: List<String>) {
        writeJson(KEY_EXTENSION_SEARCH_HISTORY, history)
    }

    suspend fun persistWebViewProfiles(profiles: Map<String, Set<String>>) {
        val snapshot = profiles.mapValues { entry -> entry.value.toList() }
        writeJson(KEY_EXTENSION_WEB_VIEW_PROFILES, snapshot)
    }

    suspend fun persistCachedWasmMetadata(metadata: Map<String, CachedWasmHandshakeMetadata>) {
        writeJson(KEY_CACHED_WASM_METADATA, metadata.toMap())
    }

    suspend fun getSelectedContentExtensionId(): String? =
        registryKv.getString(KEY_SELECTED_CONTENT_EXTENSION_ID)

    suspend fun putSelectedContentExtensionId(extensionId: String) {
        registryKv.putString(KEY_SELECTED_CONTENT_EXTENSION_ID, extensionId)
    }

    suspend fun getLastUpdateCheckEpochMs(): Long =
        registryKv.getString(KEY_LAST_UPDATE_CHECK_EPOCH_MS)?.toLongOrNull() ?: 0L

    suspend fun putLastUpdateCheckEpochMs(epochMs: Long) {
        registryKv.putString(KEY_LAST_UPDATE_CHECK_EPOCH_MS, epochMs.toString())
    }

    suspend fun readAccounts(extensionId: String): PersistedExtensionAccounts {
        val raw = accountsKv.getString(extensionId) ?: return PersistedExtensionAccounts()
        return runCatching { json.decodeFromString<PersistedExtensionAccounts>(raw) }
            .onFailure { err ->
                echoPlatformLog(
                    EchoLogLevel.Warn,
                    "EchoExt",
                    "Failed to decode persisted accounts for '$extensionId': ${err.message}",
                    err,
                )
            }
            .getOrDefault(PersistedExtensionAccounts())
    }

    suspend fun writeAccounts(extensionId: String, accounts: PersistedExtensionAccounts) {
        accountsKv.putString(extensionId, json.encodeToString(accounts))
    }

    suspend fun readAccountSecrets(extensionId: String, accountId: String): Map<String, String> {
        val raw = storage.vault.get("$SECRET_ACCOUNT_SCOPE_PREFIX$extensionId", accountId)
            ?: return emptyMap()
        return runCatching { json.decodeFromString(AccountSecrets.serializer(), raw).data }
            .onFailure { err ->
                echoPlatformLog(
                    EchoLogLevel.Warn,
                    "EchoExt",
                    "Failed to decode account secrets for '$extensionId'/'$accountId': ${err.message}",
                    err,
                )
            }
            .getOrDefault(emptyMap())
    }

    suspend fun saveAccountSecrets(extensionId: String, accountId: String, secrets: AccountSecrets) {
        storage.vault.put(
            "$SECRET_ACCOUNT_SCOPE_PREFIX$extensionId",
            accountId,
            json.encodeToString(AccountSecrets.serializer(), secrets),
        )
    }

    suspend fun removeAccountSecrets(extensionId: String, accountId: String) {
        storage.vault.remove("$SECRET_ACCOUNT_SCOPE_PREFIX$extensionId", accountId)
    }

    suspend fun getUiPreference(key: String): String? = uiPrefsKv.getString(key)

    suspend fun putUiPreference(key: String, value: String?) {
        if (value == null) uiPrefsKv.remove(key) else uiPrefsKv.putString(key, value)
    }

    fun encodeSettingsPretty(settings: Map<String, String>): String =
        prettyJson.encodeToString(settings)

    fun decodeSettingsMap(rawJson: String): Map<String, String> =
        json.decodeFromString<Map<String, String>>(rawJson.trim())

    private suspend inline fun <reified T> readJson(key: String): T? {
        val raw = registryKv.getString(key) ?: return null
        return runCatching { json.decodeFromString<T>(raw) }
            .onFailure { err ->
                echoPlatformLog(
                    EchoLogLevel.Warn,
                    "EchoExt",
                    "Failed to decode persisted registry key '$key': ${err.message}",
                    err,
                )
            }
            .getOrNull()
    }

    private suspend inline fun <reified T> writeJson(key: String, value: T) {
        registryKv.putString(key, json.encodeToString(value))
    }
}

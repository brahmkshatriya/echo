package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.storage.EchoDatabase
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoResolvedExtensionCandidate
import dev.brahmkshatriya.echo.host.EchoResolvedSource
import dev.brahmkshatriya.echo.host.EchoResolvedStore
import dev.brahmkshatriya.echo.host.KmpStorageEchoCredentialVault
import dev.brahmkshatriya.echo.host.KmpStorageEchoSettingsStore
import dev.brahmkshatriya.echo.host.NativeExtensionLoader
import dev.brahmkshatriya.echo.host.WasmExtensionManager
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EmittedExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.createPlatformKmpStorage
import dev.brahmkshatriya.wasmtime.WasmtimeRuntime
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.cancel as cancelScope

val LocalExtensionComponent = staticCompositionLocalOf<ExtensionComponent> {
    error("The app entry point must provide an extension component")
}

interface ExtensionComponentOwner {
    val extensionComponent: ExtensionComponent
    val playbackBridge: ExtensionPlaybackBridge
}

fun createExtensionComponent(
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    uiDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    appId: String = "dev.brahmkshatriya.echo",
    builtInExtensions: List<BuiltInExtensionRegistration> = emptyList(),
    nativeLoader: NativeExtensionLoader? = createPlatformNativeExtensionLoader(),
    watchDirectories: Boolean = true,
    autoCheckUpdates: Boolean = true,
): ExtensionComponent = ExtensionComponent(
    storage = createPlatformKmpStorage(appId),
    dispatcher = dispatcher,
    uiDispatcher = uiDispatcher,
    builtInExtensions = builtInExtensions,
    nativeLoader = nativeLoader,
    watchDirectories = watchDirectories,
    autoCheckUpdates = autoCheckUpdates,
)

internal fun ExtensionComponent.requireLoadedHandle(extensionId: String): EchoExtensionHandle =
    (getExtensionSnapshot(extensionId) ?: get(extensionId))?.handle
        ?: error("Extension '$extensionId' is not loaded")

internal inline fun <T> Result<T>.logWarnOnFailure(
    tag: String,
    message: (Throwable) -> String,
): Result<T> = onFailure { err ->
    echoPlatformLog(EchoLogLevel.Warn, tag, message(err), err)
}

internal fun Collection<ManagedExtension>.sortedByOrder(orderedIds: List<String>): List<ManagedExtension> {
    val rank = orderedIds.withIndex().associate { [idx, id] -> id to idx }
    return sortedWith(
        compareBy(
            { rank[it.id] ?: Int.MAX_VALUE },
            { it.source.ordinal },
            { it.name.lowercase() },
        ),
    )
}

/**
 * Application-scoped manager coordinating Echo's 3 extension sources ([ExtensionInstallSource.BuiltIn],
 * [ExtensionInstallSource.SystemInstalled], [ExtensionInstallSource.File]), runtime instantiation
 * (Wasm + Native), persistent storage/settings/accounts, and interactive host UI callbacks.
 */
@OptIn(ExperimentalAtomicApi::class)
@Suppress("unused")
class ExtensionComponent(
    internal val storage: KmpStorage,
    internal val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    val uiDispatcher: CoroutineDispatcher = dispatcher,
    builtInExtensions: List<BuiltInExtensionRegistration> = emptyList(),
    nativeLoader: NativeExtensionLoader? = null,
    wasmRuntimeLoader: (suspend () -> WasmtimeRuntime)? = null,
    watchDirectories: Boolean = true,
    private val autoCheckUpdates: Boolean = true,
) : AutoCloseable {

    data class ResolvedDeepLink(
        val extensionId: String,
        val extensionName: String,
        val url: String,
        val target: DeepLinkTarget,
        val preferDetailPage: Boolean = false,
    )

    data class PendingSearchRequest(
        val extensionId: String,
        val query: String,
        val requestId: Long,
    )

    internal sealed interface AccountFeedSignal {
        val extensionId: String

        data class Switching(override val extensionId: String) : AccountFeedSignal
        data class Invalidated(
            override val extensionId: String,
            val scope: ExtensionEvent.FeedInvalidated.Scope,
            val feedId: String? = null,
        ) : AccountFeedSignal
    }

    internal val lifecycleLock = Mutex()
    internal val scope = CoroutineScope(SupervisorJob() + dispatcher)
    val database: EchoDatabase = EchoDatabase(storage)

    private val registryStore = ExtensionRegistryStore(
        storage = storage,
        scope = scope,
        dispatcher = dispatcher,
        uiDispatcher = uiDispatcher,
    )
    private val settingsStore = KmpStorageEchoSettingsStore(storage)
    private val credentialVault = KmpStorageEchoCredentialVault(storage.vault)

    internal val installedFileRecords = linkedMapOf<String, InstalledExtensionRecord>()
    internal val disabledExtensionIds = linkedSetOf<String>()
    internal val permissionPolicies = linkedMapOf<String, EchoExtensionPermissionPolicy>()
    internal val linkPolicies = linkedMapOf<String, ExtensionLinkPolicy>()
    internal val extensionWebViewProfiles = linkedMapOf<String, MutableSet<String>>()
    internal val extensionMap = linkedMapOf<String, ManagedExtension>()
    @Volatile
    private var extensionSnapshot: Map<String, ManagedExtension> = emptyMap()

    private val extensionOrder = mutableListOf<String>()
    @Volatile
    private var latestRequestedOrder: List<String>? = null
    private var initialized = false
    private val closedFlag = AtomicBoolean(false)
    private var activeSelectedHandle: EchoExtensionHandle? = null
    private var appInForeground: Boolean = true
    private var nextSearchRequestId: Long = 0L

    internal val isClosed: Boolean
        get() = closedFlag.load()

    internal fun getExtensionSnapshot(id: String): ManagedExtension? = extensionSnapshot[id]

    internal fun refreshExtensionSnapshotLocked() {
        extensionSnapshot = extensionMap.toMap()
    }

    var extensions by mutableStateOf<List<ManagedExtension>>(emptyList())
        private set

    var selectedContentExtensionId by mutableStateOf<String?>(null)
        private set

    var isDiscovering by mutableStateOf(false)
        private set

    var lastError by mutableStateOf<String?>(null)
        private set

    var pendingSearchRequest by mutableStateOf<PendingSearchRequest?>(null)
        private set

    private val _events = MutableSharedFlow<EmittedExtensionEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<EmittedExtensionEvent> = _events.asSharedFlow()

    private val _feedSignals = MutableSharedFlow<AccountFeedSignal>(extraBufferCapacity = 64)
    internal val feedSignals: SharedFlow<AccountFeedSignal> = _feedSignals.asSharedFlow()

    private val nativeHost = ExtensionNativeHostFactory(
        component = this,
        settingsStore = settingsStore,
        credentialVault = credentialVault,
    )

    private val wasmHost = ExtensionWasmHost(
        storage = storage,
        dispatcher = dispatcher,
        uiDispatcher = uiDispatcher,
        scope = scope,
        wasmRuntimeLoader = wasmRuntimeLoader,
        resolveDefaultWebViewRequester = {
            extensions.firstOrNull { Capability.Auth in it.capabilities }?.id ?: "extension"
        },
        onRunWebView = { extId, task -> nativeHost.runWebView(extId, task) },
        onShowMessage = { extId, text, actionLabel -> nativeHost.showExtensionSnackbar(extId, text, actionLabel) },
        onEmitEvent = { extId, event -> nativeHost.emitExtensionEvent(extId, event) },
    )

    private val packageLoader = ExtensionPackageLoader(
        component = this,
        registryStore = registryStore,
        settingsStore = settingsStore,
        nativeHost = nativeHost,
        wasmHost = wasmHost,
        builtInExtensions = builtInExtensions,
        nativeLoader = nativeLoader,
    )

    private val packageScanner = ExtensionPackageScanner(
        component = this,
        registryStore = registryStore,
        settingsStore = settingsStore,
        packageLoader = packageLoader,
        watchDirectories = watchDirectories,
    )

    private val installManager = ExtensionInstallAndUpdateManager(
        component = this,
        registryStore = registryStore,
        packageLoader = packageLoader,
        packageScanner = packageScanner,
    )

    private val authAndSettings = ExtensionAuthAndSettingsManager(
        component = this,
        registryStore = registryStore,
        settingsStore = settingsStore,
        nativeHost = nativeHost,
        wasmHost = wasmHost,
        packageLoader = packageLoader,
    )

    private val deepLinkRouter = ExtensionDeepLinkRouter(this)

    val resolvedDeepLinks: SharedFlow<ResolvedDeepLink> = deepLinkRouter.resolvedDeepLinks

    val savedStores: List<SavedExtensionStore>
        get() = installManager.savedStores

    val isCheckingUpdates: Boolean
        get() = installManager.isCheckingUpdates

    val availableUpdates: Map<String, EchoAvailableUpdate>
        get() = installManager.availableUpdates

    val updatingPackageIds: Set<String>
        get() = installManager.updatingPackageIds

    val availableExtensions: List<AvailableExtension>
        get() = installManager.availableExtensions

    val installingPackageIds: Set<String>
        get() = installManager.installingPackageIds

    val notInstalledExtensions: List<AvailableExtension>
        get() {
            val installedPackages = extensions.mapTo(hashSetOf()) { it.packageId }
            val installedIds = extensions.mapTo(hashSetOf()) { it.id }
            return availableExtensions.filter { it.packageId !in installedPackages && it.id !in installedIds }
        }

    val pendingMessages: SnapshotStateList<ExtensionSnackbarMessage>
        get() = nativeHost.pendingMessages

    val wasmRuntimeCompileStatus: WasmRuntimeCompileStatus
        get() = wasmHost.compileStatus

    val wasmCompilingExtensionName: String?
        get() = wasmHost.compilingExtensionName

    val activeWebViewRequest: ActiveWebViewRequest?
        get() = nativeHost.activeWebViewRequest

    val backgroundWebViewRequests: SnapshotStateList<ActiveWebViewRequest>
        get() = nativeHost.backgroundWebViewRequests

    val extensionSearchHistory: List<String>
        get() = registryStore.extensionSearchHistory

    val preferredWebViewBackendId: String?
        get() = registryStore.preferredWebViewBackendId

    /**
     * Persisted opt-in controlling whether 18+ extensions, filters, and badges are shown.
     * Off by default (normal mode shows `No` + `Maybe`; on shows `Yes` + `Maybe`).
     */
    val showAdultExtensions: Boolean
        get() = registryStore.showAdultExtensions

    init {
        deepLinkRouter.startLinkRuleSync()
    }

    val contentExtensions: List<ManagedExtension>
        get() = extensions.filter { it.hasContentCapabilities && it.isLoaded }

    val selectedContentExtension: ManagedExtension?
        get() = selectedContentExtensionId?.let(::get)?.takeIf { it.isOpenableContent }
            ?: contentExtensions.firstOrNull()

    val lyricsExtensions: List<ManagedExtension>
        get() = extensions.filter { it.isLoaded && it.capabilities.hasLyricsCapabilities() }

    val trackerExtensions: List<ManagedExtension>
        get() = extensions.filter { it.isLoaded && it.capabilities.hasTrackerCapabilities() }

    val playerExtensions: List<ManagedExtension>
        get() = extensions.filter { it.isLoaded && Capability.PlayerEngine in it.capabilities }

    val updatableExtensions: List<Pair<ManagedExtension, EchoAvailableUpdate>>
        get() {
            val updates = availableUpdates
            if (updates.isEmpty()) return emptyList()
            val seenPackages = mutableSetOf<String>()
            return extensions.mapNotNull { ext ->
                val update = updates[ext.packageId] ?: return@mapNotNull null
                if (!seenPackages.add(ext.packageId)) return@mapNotNull null
                ext to update
            }
        }

    suspend fun <T> runDetached(block: suspend CoroutineScope.() -> T): T =
        scope.async(dispatcher, block = block).await()

    fun launchOnUiScope(block: suspend CoroutineScope.() -> Unit): Job =
        scope.launch(uiDispatcher, block = block)

    fun requestSearch(extensionId: String, query: String) {
        pendingSearchRequest = PendingSearchRequest(
            extensionId = extensionId,
            query = query,
            requestId = ++nextSearchRequestId,
        )
    }

    fun consumePendingSearchRequest(requestId: Long) {
        if (pendingSearchRequest?.requestId == requestId) {
            pendingSearchRequest = null
        }
    }

    fun requestOpenExtensionMedia(
        extensionId: String,
        item: MediaItem,
        preferDetailPage: Boolean = true,
        sourceUrl: String = "",
    ): Boolean = deepLinkRouter.requestOpenExtensionMedia(extensionId, item, preferDetailPage, sourceUrl)

    fun acknowledgeWasmRuntimeCompileCompleted() = wasmHost.acknowledgeCompileCompleted()

    fun get(id: String): ManagedExtension? = extensions.firstOrNull { it.id == id }

    fun bySource(source: ExtensionInstallSource): List<ManagedExtension> =
        extensions.filter { it.source == source }

    fun readCachedAsset(packageId: String, path: String?): ByteArray? =
        packageLoader.readCachedAsset(packageId, path)

    suspend fun initialize() {
        var shouldAutoCheckUpdates = false
        runDetached {
            lifecycleLock.withLock {
                if (initialized || isClosed) return@withLock
                withContext(uiDispatcher) { isDiscovering = true }
                try {
                    performInitialDiscoveryLocked(publishBuiltInsEarly = true)
                    shouldAutoCheckUpdates = autoCheckUpdates && !isClosed
                } finally {
                    withContext(NonCancellable + uiDispatcher) { isDiscovering = false }
                }
            }
        }
        if (shouldAutoCheckUpdates) {
            scope.launch { checkForUpdates(force = false) }
        }
    }

    fun ensureInitializedAsync() {
        scope.launch {
            runCatchingNonCancellation { initialize() }
                .onFailure { error ->
                    recordReportedError(
                        error = error,
                        fallbackTitle = "Failed to initialize extensions",
                        header = "App Error",
                        kind = CrashLogKind.RuntimeError,
                    )
                    setLastErrorOnUi(error.message ?: "Failed to initialize extensions")
                }
        }
    }

    suspend fun rescanSystemExtensions(): Result<Unit> =
        runLockedCatching(errorFallback = "Failed to rescan system extensions") {
            val previouslySelectedId = withContext(uiDispatcher) { selectedContentExtensionId }
            val previousSelectedHandle = previouslySelectedId?.let { extensionMap[it]?.handle }
            withContext(uiDispatcher) { isDiscovering = true }
            try {
                val filesResult = packageScanner.syncInstalledFilePackagesLocked()
                val systemChanged = packageScanner.scanSystemPackagesLocked()
                if (filesResult.changed || systemChanged) {
                    ensureValidContentSelectionLocked(
                        previouslySelectedId = previouslySelectedId,
                        previousSelectedHandle = previousSelectedHandle,
                    )
                    publishStateLocked()
                }
            } finally {
                withContext(NonCancellable + uiDispatcher) { isDiscovering = false }
            }
        }

    suspend fun checkForUpdates(force: Boolean = true): Result<Map<String, EchoAvailableUpdate>> =
        installManager.checkForUpdates(force)

    suspend fun refreshExtensionsAndUpdates(): Result<Unit> =
        installManager.refreshExtensionsAndUpdates()

    suspend fun updateExtensionPackage(packageId: String): Result<List<ManagedExtension>> =
        installManager.updateExtensionPackage(packageId)

    suspend fun updateAllExtensions(): Result<Unit> =
        installManager.updateAllExtensions()

    fun reorderExtensions(orderedIds: List<String>) {
        val current = extensions
        if (current.size <= 1) return
        val reordered = current.sortedByOrder(orderedIds)
        val normalizedIds = reordered.map { it.id }
        extensions = reordered
        latestRequestedOrder = normalizedIds
        scope.launch {
            lifecycleLock.withLock {
                val latestOrder = latestRequestedOrder ?: return@withLock
                extensionOrder.clear()
                extensionOrder.addAll(latestOrder)
                registryStore.persistExtensionOrder(extensionOrder)
            }
        }
    }

    fun moveExtension(extensionId: String, toIndex: Int) {
        val ids = extensions.mapTo(mutableListOf()) { it.id }
        val fromIndex = ids.indexOf(extensionId)
        if (fromIndex < 0) return
        val clamped = toIndex.coerceIn(0, ids.lastIndex)
        if (fromIndex == clamped) return
        ids.add(clamped, ids.removeAt(fromIndex))
        reorderExtensions(ids)
    }

    fun addExtensionSearchHistory(query: String) = registryStore.addExtensionSearchHistory(query)

    fun removeExtensionSearchHistory(query: String) = registryStore.removeExtensionSearchHistory(query)

    fun clearExtensionSearchHistory() = registryStore.clearExtensionSearchHistory()

    suspend fun installFromBytes(
        fileName: String,
        bytes: ByteArray,
        storeUrl: String? = null,
        storeName: String? = null,
    ): Result<List<ManagedExtension>> =
        installManager.installFromBytes(fileName, bytes, storeUrl, storeName)

    suspend fun installFromPath(path: String): Result<List<ManagedExtension>> =
        installManager.installFromPath(path)

    suspend fun installLocalFilePath(
        path: String,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result<List<ManagedExtension>> =
        installManager.installLocalFilePath(path, onProgress)

    suspend fun installFromUrl(url: String): Result<List<ManagedExtension>> =
        installManager.installFromUrl(url)

    suspend fun resolveInstallSource(input: String): Result<EchoResolvedSource> =
        installManager.resolveInstallSource(input)

    suspend fun resolveLocalFiles(files: List<PickedExtensionFile>): Result<EchoResolvedSource> =
        installManager.resolveLocalFiles(files)

    suspend fun saveExtensionStore(store: EchoResolvedStore) =
        installManager.saveExtensionStore(store)

    suspend fun removeExtensionStore(storeUrl: String) =
        installManager.removeExtensionStore(storeUrl)

    suspend fun installResolvedCandidates(
        candidates: List<EchoResolvedExtensionCandidate>,
        saveStore: EchoResolvedStore? = null,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result<List<ManagedExtension>> =
        installManager.installResolvedCandidates(candidates, saveStore, onProgress)

    suspend fun installFromSource(
        input: String,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result<List<ManagedExtension>> =
        installManager.installFromSource(input, onProgress)

    suspend fun installAvailableExtension(extension: AvailableExtension): Result<List<ManagedExtension>> =
        installManager.installAvailableExtension(extension)

    fun setAppInForeground(inForeground: Boolean) {
        if (isClosed) return
        scope.launch(dispatcher) {
            lifecycleLock.withLock {
                if (isClosed || appInForeground == inForeground) return@withLock
                appInForeground = inForeground
                syncActiveSelectionLocked()
            }
        }
    }

    suspend fun selectContentExtension(extensionId: String): Result<Unit> =
        runLockedCatching(errorFallback = "Failed to select extension '$extensionId'") {
            val ext = extensionMap[extensionId] ?: error("Unknown extension '$extensionId'")
            check(ext.isOpenableContent) { "Extension '${ext.name}' is not openable" }
            withContext(uiDispatcher) { selectedContentExtensionId = extensionId }
            registryStore.putSelectedContentExtensionId(extensionId)
            syncActiveSelectionLocked()
        }

    suspend fun setExtensionEnabled(extensionId: String, enabled: Boolean): Result<Unit> =
        packageLoader.setExtensionEnabled(extensionId, enabled)

    suspend fun reloadExtension(extensionId: String): Result<Unit> =
        packageLoader.reloadExtension(extensionId)

    suspend fun uninstallByIdOrPackage(idOrPackageId: String): Result<String> =
        installManager.uninstallByIdOrPackage(idOrPackageId)

    suspend fun uninstallFilePackage(packageId: String): Result<Unit> =
        installManager.uninstallFilePackage(packageId)

    suspend fun updatePermissionPolicy(
        extensionId: String,
        policy: EchoExtensionPermissionPolicy,
    ): Result<Boolean> = authAndSettings.updatePermissionPolicy(extensionId, policy)

    suspend fun updateLinkPolicy(
        extensionId: String,
        policy: ExtensionLinkPolicy,
    ): Result<Unit> = authAndSettings.updateLinkPolicy(extensionId, policy)

    suspend fun exportSettingsJson(extensionId: String): String =
        authAndSettings.exportSettingsJson(extensionId)

    suspend fun importSettingsJson(extensionId: String, rawJson: String): Result<Int> =
        authAndSettings.importSettingsJson(extensionId, rawJson)

    suspend fun updateSetting(extensionId: String, key: String, encodedValue: String): Result<Unit> =
        authAndSettings.updateSetting(extensionId, key, encodedValue)

    suspend fun invokeSettingAction(extensionId: String, key: String): Result<Boolean> =
        authAndSettings.invokeSettingAction(extensionId, key)

    suspend fun submitFormLogin(
        extensionId: String,
        methodId: String,
        values: Map<String, String>,
    ): Result<AuthResult> = authAndSettings.submitFormLogin(extensionId, methodId, values)

    suspend fun completeWebLogin(
        extensionId: String,
        method: AuthMethodSpec.WebLogin,
    ): Result<AuthResult> = authAndSettings.completeWebLogin(extensionId, method)

    suspend fun completeOAuthLogin(
        extensionId: String,
        methodId: String,
        callbackUrl: String,
        code: String? = null,
    ): Result<AuthResult> = authAndSettings.completeOAuthLogin(extensionId, methodId, callbackUrl, code)

    suspend fun selectAccount(extensionId: String, accountId: String?): Result<Unit> =
        authAndSettings.selectAccount(extensionId, accountId)

    suspend fun signOutAccount(extensionId: String, accountId: String): Result<Unit> =
        authAndSettings.signOutAccount(extensionId, accountId)

    fun resolveMessage(messageId: Long, actionClicked: Boolean) =
        nativeHost.resolveMessage(messageId, actionClicked)

    fun completeWebView(requestId: Long, result: WebViewResult) =
        nativeHost.completeWebView(requestId, result)

    fun cancelWebView(requestId: Long) =
        nativeHost.cancelWebView(requestId)

    fun failWebView(requestId: Long, error: Throwable) =
        nativeHost.failWebView(requestId, error)

    suspend fun setPreferredWebViewBackend(backendId: String?) {
        runDetached { registryStore.setPreferredWebViewBackend(backendId) }
    }

    fun hasInAppLinkCandidate(rawUrl: String): Boolean =
        deepLinkRouter.hasInAppLinkCandidate(rawUrl)

    suspend fun tryResolveInAppLink(
        rawUrl: String,
        preferredExtensionId: String? = null,
    ): ResolvedDeepLink? = deepLinkRouter.tryResolveInAppLink(rawUrl, preferredExtensionId)

    fun dispatchResolvedDeepLink(resolved: ResolvedDeepLink) =
        deepLinkRouter.dispatchResolvedDeepLink(resolved)

    suspend fun handleIncomingUrl(
        rawUrl: String,
        allowFallbackAll: Boolean = false,
    ): Result<ResolvedDeepLink?> = deepLinkRouter.handleIncomingUrl(rawUrl, allowFallbackAll)

    suspend fun postMessage(
        extensionId: String,
        text: String,
        actionLabel: String? = null,
    ): Boolean = nativeHost.showExtensionSnackbar(extensionId, text, actionLabel)

    suspend fun getUiPreference(key: String): String? =
        withContext(dispatcher) { registryStore.getUiPreference(key) }

    suspend fun putUiPreference(key: String, value: String?) {
        runDetached { registryStore.putUiPreference(key, value) }
    }

    fun updateShowAdultExtensions(enabled: Boolean) = registryStore.updateShowAdultExtensions(enabled)

    suspend fun closeAndJoin() {
        if (!closedFlag.compareAndSet(expectedValue = false, newValue = true)) return
        deepLinkRouter.closeSync()
        packageLoader.cancelStartupJobsSync()
        authAndSettings.cancelAllAccountSyncSync()
        scope.cancelScope()
        val targets = withTimeoutOrNull(2.seconds) {
            lifecycleLock.withLock { detachCloseTargetsLocked() }
        } ?: detachCloseTargetsFromSnapshot()
        coroutineScope {
            targets.wasm?.let { manager ->
                launch(dispatcher) { manager.closeAsync() }
            }
            launch(dispatcher) {
                targets.nativeIdsToUnload.forEach { id ->
                    runCatchingNonCancellation { packageLoader.nativeManager.unload(id) }
                }
                runCatchingNonCancellation { database.close() }
            }
        }
    }

    override fun close() {
        val targets = beginCloseSync() ?: return
        targets.wasm?.close()
        CoroutineScope(SupervisorJob() + dispatcher).launch {
            targets.nativeIdsToUnload.forEach { id ->
                runCatchingNonCancellation { packageLoader.nativeManager.unload(id) }
            }
            runCatchingNonCancellation { database.close() }
        }
    }

    internal suspend fun <T> runDetachedCatching(
        errorFallback: String? = null,
        block: suspend CoroutineScope.() -> T,
    ): Result<T> = runDetached {
        runCatchingNonCancellation { block() }.onFailure { error ->
            if (errorFallback != null) {
                setLastErrorOnUi(error.message ?: errorFallback)
            }
        }
    }

    internal suspend fun <T> runLockedCatching(
        errorFallback: String? = null,
        block: suspend CoroutineScope.() -> T,
    ): Result<T> = runDetachedCatching(errorFallback) {
        lifecycleLock.withLock { block() }
    }

    internal suspend fun initializeIfNeededLocked() {
        if (!initialized && !isClosed) {
            performInitialDiscoveryLocked(publishBuiltInsEarly = false)
        }
    }

    private suspend fun performInitialDiscoveryLocked(publishBuiltInsEarly: Boolean) {
        packageScanner.startDirectoryWatcherLocked()
        loadPersistedRegistryLocked()
        packageLoader.registerBuiltInLocked()
        if (publishBuiltInsEarly) {
            publishStateLocked()
        }
        packageScanner.syncInstalledFilePackagesLocked()
        packageScanner.scanSystemPackagesLocked()
        packageLoader.awaitPendingStartupJobsLocked()
        ensureValidContentSelectionLocked()
        deepLinkRouter.markLinkSyncReady()
        publishStateLocked()
        initialized = true
    }

    internal suspend fun clearLyricsCacheIfApplicable(ext: ManagedExtension) {
        if (ext.capabilities.hasLyricsCapabilities()) {
            runCatchingNonCancellation { database.lyricsCache.clearLyricsExtension(ext.id) }
        }
    }

    internal suspend fun emitEventToFlows(extensionId: String, event: ExtensionEvent) {
        _events.emit(EmittedExtensionEvent(extensionId, event))
        if (event is ExtensionEvent.FeedInvalidated) {
            _feedSignals.emit(AccountFeedSignal.Invalidated(extensionId, event.scope, event.feedId))
        }
    }

    internal suspend fun emitAccountSwitchingSignal(extensionId: String) {
        _feedSignals.emit(AccountFeedSignal.Switching(extensionId))
    }

    internal suspend fun recordWebViewProfile(extensionId: String, scopedName: String) {
        runDetached {
            lifecycleLock.withLock {
                val profiles = extensionWebViewProfiles.getOrPut(extensionId) { linkedSetOf() }
                if (profiles.add(scopedName)) {
                    registryStore.persistWebViewProfiles(extensionWebViewProfiles)
                }
            }
        }
    }

    internal suspend fun setLastErrorOnUi(message: String) = withContext(uiDispatcher) { lastError = message }

    internal suspend fun currentAccountSyncEpoch(extensionId: String): Long =
        authAndSettings.currentAccountSyncEpoch(extensionId)

    internal suspend fun cancelAccountSync(extensionId: String) =
        authAndSettings.cancelAccountSync(extensionId)

    internal suspend fun clearActiveSelectionIfMatchingLocked(handle: EchoExtensionHandle?) {
        if (handle != null && activeSelectedHandle === handle) {
            activeSelectedHandle = null
            runCatchingNonCancellation { handle.deselected() }
        }
    }

    internal suspend fun ensureValidContentSelectionLocked(
        previouslySelectedId: String? = null,
        previousSelectedHandle: EchoExtensionHandle? = null,
    ) {
        val loadedContent = extensionMap.values
            .filter { it.hasContentCapabilities && it.isLoaded }
            .sortedByOrder(extensionOrder)
        val currentId = withContext(uiDispatcher) { selectedContentExtensionId }
        val current = currentId?.let { id -> loadedContent.firstOrNull { it.id == id } }
        if (current != null) {
            val handleReplaced = previouslySelectedId == current.id &&
                previousSelectedHandle != null &&
                current.handle !== previousSelectedHandle &&
                activeSelectedHandle === previousSelectedHandle
            if (handleReplaced) activeSelectedHandle = null
            syncActiveSelectionLocked()
            return
        }
        val persistedPreferred = registryStore.getSelectedContentExtensionId()
        val next = persistedPreferred?.let { id -> loadedContent.firstOrNull { it.id == id } }
            ?: loadedContent.firstOrNull()
        withContext(uiDispatcher) { selectedContentExtensionId = next?.id }
        if (next != null && next.id != persistedPreferred) {
            registryStore.putSelectedContentExtensionId(next.id)
        }
        syncActiveSelectionLocked()
    }

    internal suspend fun publishStateLocked() {
        val sorted = extensionMap.values.map { ext ->
            val policy = if (ext.runtime == EchoRuntimeKind.Wasm) {
                permissionPolicies[ext.id] ?: EchoExtensionPermissionPolicy.Default
            } else {
                EchoExtensionPermissionPolicy.Default
            }
            val linkPolicy = linkPolicies[ext.id] ?: ExtensionLinkPolicy.Default
            if (ext.permissionPolicy == policy && ext.linkPolicy == linkPolicy) {
                ext
            } else {
                ext.copy(permissionPolicy = policy, linkPolicy = linkPolicy)
                    .also { extensionMap[ext.id] = it }
            }
        }.sortedByOrder(extensionOrder)
        val installedByPackage = sorted.associateBy { it.packageId }
        refreshExtensionSnapshotLocked()
        withContext(uiDispatcher) {
            extensions = sorted
            installManager.pruneStaleUpdatesOnUi(installedByPackage)
        }
        deepLinkRouter.syncLinkRulesIfNeeded(sorted)
    }

    private suspend fun loadPersistedRegistryLocked() {
        val state = registryStore.loadPersistedState()
        withContext(uiDispatcher) {
            state.selectedContentExtensionId?.let { selectedContentExtensionId = it }
            registryStore.restoreUiPreferencesOnUi(state)
            state.savedStores?.let { installManager.restoreSavedStoresOnUi(it) }
        }
        state.disabledExtensionIds?.let { disabledExtensionIds.addAll(it) }
        state.permissionPolicies?.let { saved ->
            permissionPolicies.clear()
            permissionPolicies.putAll(saved)
        }
        state.linkPolicies?.let { saved ->
            linkPolicies.clear()
            linkPolicies.putAll(saved)
        }
        state.installedRecords?.forEach { record ->
            installedFileRecords[record.packageId] = record
        }
        state.extensionOrder?.let { savedOrder ->
            extensionOrder.clear()
            extensionOrder.addAll(savedOrder)
        }
        state.cachedStoreExtensions?.let { cachedItems ->
            installManager.setCachedStoreExtensionsLocked(cachedItems)
        }
        state.webViewProfiles?.let { savedProfiles ->
            extensionWebViewProfiles.clear()
            extensionWebViewProfiles.putAll(savedProfiles)
        }
    }

    private suspend fun syncActiveSelectionLocked() {
        val desired = if (!isClosed && appInForeground) {
            val currentId = withContext(uiDispatcher) { selectedContentExtensionId }
            currentId?.let { extensionMap[it] }?.takeIf { it.hasContentCapabilities && it.isLoaded }
        } else {
            null
        }
        val desiredHandle = desired?.handle
        val previous = activeSelectedHandle
        if (previous === desiredHandle) return
        activeSelectedHandle = desiredHandle
        if (previous != null) {
            runCatchingNonCancellation { previous.deselected() }
                .logWarnOnFailure("EchoExt") { error -> "onDeselected failed: ${error.message}" }
        }
        if (desiredHandle != null) {
            runCatchingNonCancellation { desiredHandle.selected() }
                .onFailure { error ->
                    recordReportedError(
                        error = error,
                        fallbackTitle = "Failed to activate '${desired.name}'",
                        header = "Extension Error",
                        kind = CrashLogKind.RuntimeError,
                        extensionId = desired.id,
                        extensionOverride = desired,
                    )
                    setLastErrorOnUi(error.message ?: "Failed to activate '${desired.name}'")
                }
        }
    }

    private data class CloseTargets(
        val nativeIdsToUnload: List<String>,
        val wasm: WasmExtensionManager?,
    )

    private fun beginCloseSync(): CloseTargets? {
        if (!closedFlag.compareAndSet(expectedValue = false, newValue = true)) return null
        deepLinkRouter.closeSync()
        packageLoader.cancelStartupJobsSync()
        authAndSettings.cancelAllAccountSyncSync()
        scope.cancelScope()
        return detachCloseTargetsFromSnapshot()
    }

    private fun detachCloseTargetsLocked(): CloseTargets {
        activeSelectedHandle = null
        val nativeIdsToUnload = extensionMap.values
            .filter { it.runtime == EchoRuntimeKind.Native }
            .map { it.id }
        nativeHost.closeAllSync()
        return CloseTargets(
            nativeIdsToUnload = nativeIdsToUnload,
            wasm = wasmHost.detachManager(),
        )
    }

    private fun detachCloseTargetsFromSnapshot(): CloseTargets {
        activeSelectedHandle = null
        val nativeIdsToUnload = extensionSnapshot.values
            .filter { it.runtime == EchoRuntimeKind.Native }
            .map { it.id }
        nativeHost.closeAllSync()
        return CloseTargets(
            nativeIdsToUnload = nativeIdsToUnload,
            wasm = wasmHost.detachManager(),
        )
    }
}

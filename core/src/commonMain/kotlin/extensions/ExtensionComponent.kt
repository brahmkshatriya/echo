package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.storage.EchoDatabase
import dev.brahmkshatriya.echo.dsl.EchoAccounts
import dev.brahmkshatriya.echo.dsl.EchoCliSession
import dev.brahmkshatriya.echo.dsl.NonInteractiveEchoCliSession
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoNativeDriverHost
import dev.brahmkshatriya.echo.host.EchoRemoteExtensionCatalog
import dev.brahmkshatriya.echo.host.EchoResolvedExtensionCandidate
import dev.brahmkshatriya.echo.host.EchoResolvedSource
import dev.brahmkshatriya.echo.host.EchoResolvedStore
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.host.KmpStorageEchoSettingsStore
import dev.brahmkshatriya.echo.host.LoadedWasmEchoExtension
import dev.brahmkshatriya.echo.host.WasmExtensionManager
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.EmittedExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.knetworkquality.NetworkQualityMonitor
import dev.brahmkshatriya.knetworkquality.NetworkQualitySnapshot
import dev.brahmkshatriya.knetworkquality.NetworkTransport
import dev.brahmkshatriya.knetworkquality.createNetworkQualityMonitor
import kotlin.io.encoding.Base64
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.createPlatformKmpStorage
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.cancel as cancelScope

private val IDLE_SWEEP_INTERVAL = 5.seconds
private val FOREGROUND_IDLE_WORKER_TIMEOUT = 45.seconds
private val PLAYER_IDLE_WORKER_TIMEOUT = 8.seconds
private val BACKGROUND_IDLE_WORKER_TIMEOUT = 5.seconds
private val FOREGROUND_IDLE_DRIVER_TIMEOUT = 5.seconds
private val BACKGROUND_IDLE_DRIVER_TIMEOUT = 2.seconds
private const val PROGRESS_PUMP_BLOCK_ID: String = "__echo_progress"
private const val PROGRESS_PUMP_ACTION_ID: String = "__echo_step_progress"
private const val MAX_NOOP_PROGRESS_PUMP_STEPS: Int = 8
private val STALE_PROGRESS_TIMEOUT = 60.seconds

internal fun findProgressPumpSurfaceId(schema: List<SettingSchemaItem>): String? {
    for (item in schema) {
        when (item) {
            is SettingSchemaItem.Custom -> return EchoUiSurfaceId.setting(item.key)
            is SettingSchemaItem.Category -> findProgressPumpSurfaceId(item.items)?.let { return it }
            is SettingSchemaItem.Page -> findProgressPumpSurfaceId(item.items)?.let { return it }
            else -> Unit
        }
    }
    return null
}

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
    builtInArchives: List<BuiltInExtensionArchive> = emptyList(),
    inProcessDrivers: Map<String, () -> EchoNativeDriverHost> = emptyMap(),
    platformWasmLoaderFactory: (() -> EchoWasmExtensionLoader?)? = ::createPlatformWasmExtensionLoader,
    watchDirectories: Boolean = true,
    autoCheckUpdates: Boolean = true,
    initialForeground: Boolean = true,
    remoteHost: RemoteExtensionHostDelegate? = null,
): ExtensionComponent = ExtensionComponent(
    storage = createPlatformKmpStorage(appId),
    dispatcher = dispatcher,
    uiDispatcher = uiDispatcher,
    builtInExtensions = builtInExtensions,
    builtInArchives = builtInArchives,
    inProcessDrivers = inProcessDrivers,
    platformWasmLoaderFactory = platformWasmLoaderFactory,
    watchDirectories = watchDirectories,
    autoCheckUpdates = autoCheckUpdates,
    initialForeground = initialForeground,
    remoteHost = remoteHost,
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
 * [ExtensionInstallSource.SystemInstalled], [ExtensionInstallSource.File]), Wasm runtime instantiation,
 * persistent storage/settings/accounts, and interactive host UI callbacks.
 */
@OptIn(ExperimentalAtomicApi::class)
@Suppress("unused")
class ExtensionComponent(
    val storage: KmpStorage,
    internal val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    val uiDispatcher: CoroutineDispatcher = dispatcher,
    builtInExtensions: List<BuiltInExtensionRegistration> = emptyList(),
    builtInArchives: List<BuiltInExtensionArchive> = emptyList(),
    inProcessDrivers: Map<String, () -> EchoNativeDriverHost> = emptyMap(),
    wasmRuntimeLoader: (suspend () -> NanoWasmRuntime)? = null,
    platformWasmLoaderFactory: (() -> EchoWasmExtensionLoader?)? = ::createPlatformWasmExtensionLoader,
    watchDirectories: Boolean = true,
    private val autoCheckUpdates: Boolean = true,
    initialForeground: Boolean = true,
    private val remoteHost: RemoteExtensionHostDelegate? = null,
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

    sealed interface AccountFeedSignal {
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
    val backgrounds: ExtensionBackgroundCoordinator = ExtensionBackgroundCoordinator(this)

    private val registryStore = ExtensionRegistryStore(
        storage = storage,
        scope = scope,
        dispatcher = dispatcher,
        uiDispatcher = uiDispatcher,
    )
    private val settingsStore = KmpStorageEchoSettingsStore(storage)

    internal val installedFileRecords = linkedMapOf<String, InstalledExtensionRecord>()
    internal val disabledExtensionIds = linkedSetOf<String>()
    internal val permissionPolicies = linkedMapOf<String, EchoExtensionPermissionPolicy>()
    internal val linkPolicies = linkedMapOf<String, ExtensionLinkPolicy>()
    internal val extensionWebViewProfiles = linkedMapOf<String, MutableSet<String>>()
    internal val cachedWasmMetadata = linkedMapOf<String, CachedWasmHandshakeMetadata>()
    internal val extensionMap = linkedMapOf<String, ManagedExtension>()
    @Volatile
    private var extensionSnapshot: Map<String, ManagedExtension> = emptyMap()

    private val extensionOrder = mutableListOf<String>()
    @Volatile
    private var latestRequestedOrder: List<String>? = null
    private var initialized = false
    private val closedFlag = AtomicBoolean(false)
    private var activeSelectedHandle: EchoExtensionHandle? = null
    @Volatile
    private var appInForeground: Boolean = initialForeground
    private var nextSearchRequestId: Long = 0L
    private var idleSweepJob: Job? = null
    private var backgroundSweepJob: Job? = null
    private val progressPumpLock = Mutex()
    private val progressPumpJobs = linkedMapOf<String, Job>()
    private val progressUpdateGenerations = linkedMapOf<String, Long>()
    private val progressLastUpdateMarks = AtomicReference<Map<String, TimeMark>>(emptyMap())
    private val activeProgressExtensionIds = AtomicReference<Set<String>>(emptySet())
    private val networkMonitorRef = AtomicReference<NetworkQualityMonitor?>(null)
    private var networkMonitorJob: Job? = null

    @Volatile
    internal var currentNetworkState: NetworkState = NetworkState.Unmetered
        private set

    @Volatile
    var pinnedExtensionIdsProvider: (() -> Set<String>)? = null

    @Volatile
    var onWorkersHibernated: (() -> Unit)? = null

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

    var activeExtensionProgress by mutableStateOf<Map<String, List<ExtensionProgressEntry>>>(emptyMap())
        private set

    var localArtworkRevision by mutableLongStateOf(0L)
        private set

    private val _events = MutableSharedFlow<EmittedExtensionEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<EmittedExtensionEvent> = _events.asSharedFlow()

    private val _feedSignals = MutableSharedFlow<AccountFeedSignal>(extraBufferCapacity = 64)
    val feedSignals: SharedFlow<AccountFeedSignal> = _feedSignals.asSharedFlow()

    private val _loginRequests = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val loginRequests: SharedFlow<String> = _loginRequests.asSharedFlow()

    fun requestOpenLogin(extensionId: String) {
        _loginRequests.tryEmit(extensionId)
    }

    private val hostCoordinator = ExtensionHostCoordinator(component = this)

    private val remoteIconDecodeCache = hashMapOf<String, Pair<String, ByteArray>>()
    private val remoteAssetCache = BoundedRemoteAssetCache()
    private class CustomImageInFlightEntry(
        val deferred: CompletableDeferred<ImageSource?> = CompletableDeferred(),
        var activeWaiters: Int = 0,
    )

    private class CustomImagePermitQueue(
        private val maxPermits: Int = 4,
    ) {
        private val lock = Mutex()
        private var activePermits = 0
        private val waiters = ArrayDeque<CompletableDeferred<Unit>>()

        suspend fun <T> withPermit(prioritize: Boolean = false, block: suspend () -> T): T {
            acquire(prioritize)
            return try {
                block()
            } finally {
                release()
            }
        }

        private suspend fun acquire(prioritize: Boolean) {
            val gate = lock.withLock {
                if (activePermits < maxPermits) {
                    activePermits++
                    return
                }
                CompletableDeferred<Unit>().also { waiter ->
                    if (prioritize) waiters.addFirst(waiter) else waiters.addLast(waiter)
                }
            }
            try {
                gate.await()
            } catch (c: CancellationException) {
                val passToNext = lock.withLock { !waiters.remove(gate) && gate.isCompleted }
                if (passToNext) release()
                throw c
            }
        }

        private suspend fun release() {
            val next = lock.withLock {
                while (waiters.isNotEmpty()) {
                    val candidate = waiters.removeFirst()
                    if (!candidate.isCancelled) return@withLock candidate
                }
                activePermits = (activePermits - 1).coerceAtLeast(0)
                null
            }
            next?.complete(Unit)
        }
    }

    private val customImageCache = BoundedCustomImageCache()
    private val customImageInFlightLock = Mutex()
    private val customImageInFlight = hashMapOf<String, CustomImageInFlightEntry>()
    private val customImageExtensionPermits = hashMapOf<String, CustomImagePermitQueue>()
    private val lastRemotePackageSignatures = hashMapOf<String, String>()

    var externalWebViewHandler: (suspend (extensionId: String, task: WebViewTask, isCookieUrlAllowed: (String) -> Boolean) -> WebViewResult)?
        get() = hostCoordinator.externalWebViewHandler
        set(value) {
            hostCoordinator.externalWebViewHandler = value
        }

    var externalMessageHandler: (suspend (extensionId: String, text: String, actionLabel: String?) -> Boolean)?
        get() = hostCoordinator.externalMessageHandler
        set(value) {
            hostCoordinator.externalMessageHandler = value
        }

    var externalFolderPickerHandler: (suspend (extensionId: String, title: String?, initialPath: String?) -> String?)? = null

    var externalCliSessionProvider: ((extensionId: String) -> EchoCliSession)? = null

    @Volatile
    var externalWebViewProfileDeleter: (suspend (profileId: String) -> Unit)? = null

    val isRemoteMirror: Boolean
        get() = remoteHost != null

    private val builtInDriverFactories = buildMap<String, () -> EchoNativeDriverHost> {
        putAll(inProcessDrivers)
        for (reg in builtInExtensions) {
            reg.inProcessDriverFactory?.let { put(reg.entry.id, it) }
        }
    }

    private val wasmHost = ExtensionWasmHost(
        storage = storage,
        dispatcher = dispatcher,
        uiDispatcher = uiDispatcher,
        scope = scope,
        wasmRuntimeLoader = wasmRuntimeLoader,
        platformWasmLoaderFactory = platformWasmLoaderFactory,
        resolveDefaultWebViewRequester = {
            extensions.firstOrNull { Capability.Auth in it.capabilities }?.id ?: "extension"
        },
        onRunWebView = { extId, task -> hostCoordinator.runWebView(extId, task) },
        onShowMessage = { extId, text, actionLabel -> hostCoordinator.showExtensionSnackbar(extId, text, actionLabel) },
        onEmitEvent = { extId, event -> hostCoordinator.emitExtensionEvent(extId, event) },
        accountsProvider = { extId -> createAccountsAdapter(extId) },
        networkStateProvider = { currentNetworkState },
        inProcessDriverProvider = { extId -> builtInDriverFactories[extId]?.invoke() },
        folderPickerProvider = { externalFolderPickerHandler },
        cliSessionProvider = { extId -> externalCliSessionProvider?.invoke(extId) ?: NonInteractiveEchoCliSession },
        remoteExtensionCatalog = object : EchoRemoteExtensionCatalog {
            override fun listEnabledEntries(): List<EchoExtensionEntry> =
                extensionSnapshot.values
                    .filter { it.enabled && it.isLoaded }
                    .map { it.entry }

            override fun listCachedRemoteInfos(): List<RemoteExtensionInfo> =
                extensionSnapshot.values
                    .filter { it.enabled && it.isLoaded }
                    .map { ext ->
                        RemoteExtensionInfo(
                            id = ext.id,
                            packageId = ext.packageId,
                            name = ext.name,
                            version = ext.version,
                            capabilities = ext.capabilities,
                        )
                    }

            override suspend fun ensureAwake(extensionId: String): LoadedWasmEchoExtension? {
                val ext = extensionSnapshot[extensionId] ?: return null
                if (!ext.enabled || !ext.isLoaded) return null
                return when (val handle = ext.handle) {
                    is LazyWasmEchoExtensionHandle -> handle.ensureLoadedWasmExtension()
                    is WasmEchoExtensionHandle -> handle.loadedDelegate
                    else -> null
                }
            }
        },
        onGuestSettingChanged = { extId, key, encodedValue ->
            applyGuestSettingUpdateToUiState(extId, key, encodedValue)
        },
    )

    private val packageLoader = ExtensionPackageLoader(
        component = this,
        registryStore = registryStore,
        settingsStore = settingsStore,
        hostCoordinator = hostCoordinator,
        wasmHost = wasmHost,
        builtInExtensions = builtInExtensions,
        builtInArchives = builtInArchives,
        useRegisteredBundledExtensions = remoteHost == null,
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
        hostCoordinator = hostCoordinator,
        wasmHost = wasmHost,
        packageLoader = packageLoader,
    )

    private val backupManager = ExtensionBackupManager(
        component = this,
        registryStore = registryStore,
        settingsStore = settingsStore,
        packageLoader = packageLoader,
        onCancelAccountSync = authAndSettings::cancelAccountSync,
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
        get() = hostCoordinator.pendingMessages

    val wasmRuntimeCompileStatus: WasmRuntimeCompileStatus
        get() = wasmHost.compileStatus

    val wasmCompilingExtensionName: String?
        get() = wasmHost.compilingExtensionName

    val activeWebViewRequest: ActiveWebViewRequest?
        get() = hostCoordinator.activeWebViewRequest

    val backgroundWebViewRequests: SnapshotStateList<ActiveWebViewRequest>
        get() = hostCoordinator.backgroundWebViewRequests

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
        get() {
            val preferredId = selectedContentExtensionId
            if (preferredId != null) {
                val preferred = get(preferredId)?.takeIf { it.isOpenableContent }
                if (preferred != null) return preferred
                if (isDiscovering) return null
            }
            return contentExtensions.firstOrNull()
        }

    val lyricsExtensions: List<ManagedExtension>
        get() = extensions.filter { it.isLoaded && it.capabilities.hasLyricsCapabilities() }

    val trackerExtensions: List<ManagedExtension>
        get() = extensions.filter { it.isLoaded && it.capabilities.hasTrackerCapabilities() }

    val backgroundExtensions: List<ManagedExtension>
        get() = extensions.filter { it.isLoaded && Capability.Background in it.capabilities }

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

    fun acknowledgeWasmRuntimeCompileCompleted() {
        remoteHost?.let {
            it.acknowledgeWasmRuntimeCompileCompleted()
            return
        }
        wasmHost.acknowledgeCompileCompleted()
    }

    fun get(id: String): ManagedExtension? = extensions.firstOrNull { it.id == id }

    fun bySource(source: ExtensionInstallSource): List<ManagedExtension> =
        extensions.filter { it.source == source }

    fun readCachedAsset(packageId: String, path: String?): ByteArray? {
        if (path.isNullOrBlank()) return null
        val local = packageLoader.readCachedAsset(packageId, path)
        if (local != null || remoteHost == null) return local
        val cacheKey = "$packageId::$path"
        remoteAssetCache.get(cacheKey)?.let { return it }
        return remoteHost.readCachedAssetSync(packageId, path)?.also {
            remoteAssetCache.put(cacheKey, it)
        }
    }

    /**
     * Synchronously checks whether a custom image key has already been resolved and cached.
     * Returns `null` on cache miss, or a [CustomImageCacheHit] wrapping the resolved [ImageSource]
     * (which itself may be `null` if the extension reported no image for that key).
     */
    data class CustomImageCacheHit(val source: ImageSource?)

    fun peekCachedCustomImage(
        extensionIdOrPackageId: String?,
        imageId: String,
    ): CustomImageCacheHit? {
        if (imageId.isBlank()) return null
        val ext = findCustomImageExtension(extensionIdOrPackageId) ?: return null
        return customImageCache.get("${ext.id}::$imageId")
    }

    /**
     * Lazily resolves an [ImageSource.Custom] key via the owning extension's `images { load { ... } }`
     * handler, with bounded LRU caching, in-flight request deduplication, and a concurrency cap so
     * scrolling large media grids never saturates the extension's Wasm worker.
     */
    suspend fun resolveCustomImage(
        extensionIdOrPackageId: String?,
        imageId: String,
        prioritize: Boolean = false,
    ): ImageSource? {
        if (imageId.isBlank()) return null
        val ext = findCustomImageExtension(extensionIdOrPackageId) ?: return null
        val handle = ext.handle ?: return null
        val cacheKey = "${ext.id}::$imageId"
        customImageCache.get(cacheKey)?.let { return it.source }

        val [isOwner, entry] = acquireOrCreateCustomImageEntry(cacheKey)
            ?: return customImageCache.get(cacheKey)?.source
        if (isOwner) {
            val permitQueue = customImagePermitQueueFor(ext.id)
            scope.launch {
                runCustomImageFetch(handle, permitQueue, cacheKey, imageId, entry, prioritize)
            }
        }
        return try {
            entry.deferred.await()
        } finally {
            withContext(NonCancellable) {
                releaseCustomImageWaiter(entry)
            }
        }
    }

    private suspend fun customImagePermitQueueFor(extensionId: String): CustomImagePermitQueue =
        customImageInFlightLock.withLock {
            customImageExtensionPermits.getOrPut(extensionId) { CustomImagePermitQueue() }
        }

    internal fun invalidateCustomImagesForExtension(extensionId: String) {
        customImageCache.invalidateExtension(extensionId)
    }

    private fun findCustomImageExtension(extensionIdOrPackageId: String?): ManagedExtension? {
        val snapshot = extensionSnapshot
        if (!extensionIdOrPackageId.isNullOrBlank()) {
            snapshot[extensionIdOrPackageId]
                ?.takeIf(::supportsCustomImages)
                ?.let { return it }
            snapshot.values.firstOrNull { ext ->
                ext.packageId == extensionIdOrPackageId && supportsCustomImages(ext)
            }?.let { return it }
            return null
        }
        return selectedContentExtension?.takeIf(::supportsCustomImages)
    }

    private fun supportsCustomImages(ext: ManagedExtension): Boolean =
        ext.enabled && ext.handle != null && Capability.CustomImage in ext.capabilities

    private suspend fun acquireOrCreateCustomImageEntry(
        cacheKey: String,
    ): Pair<Boolean, CustomImageInFlightEntry>? = customImageInFlightLock.withLock {
        if (customImageCache.get(cacheKey) != null) return@withLock null
        val existing = customImageInFlight[cacheKey]
        if (existing != null) {
            existing.activeWaiters++
            false to existing
        } else {
            val created = CustomImageInFlightEntry(activeWaiters = 1)
            customImageInFlight[cacheKey] = created
            true to created
        }
    }

    private suspend fun releaseCustomImageWaiter(entry: CustomImageInFlightEntry) {
        customImageInFlightLock.withLock {
            if (entry.activeWaiters > 0) entry.activeWaiters--
        }
    }

    private suspend fun runCustomImageFetch(
        handle: EchoExtensionHandle,
        permitQueue: CustomImagePermitQueue,
        cacheKey: String,
        imageId: String,
        entry: CustomImageInFlightEntry,
        prioritize: Boolean,
    ) {
        try {
            val loaded = permitQueue.withPermit(prioritize = prioritize) {
                val skipResult = prepareCustomImagePermitSlot(cacheKey, entry)
                if (skipResult != null) return@withPermit skipResult.source
                val result = withContext(dispatcher) {
                    runCatchingNonCancellation { handle.loadImage(imageId) }
                }
                val resolved = result.getOrNull()?.takeUnless { it is ImageSource.Custom }
                if (result.isSuccess) {
                    customImageCache.put(cacheKey, resolved)
                }
                resolved
            }
            entry.deferred.complete(loaded)
        } catch (c: CancellationException) {
            entry.deferred.cancel(c)
            throw c
        } finally {
            withContext(NonCancellable) {
                customImageInFlightLock.withLock {
                    if (customImageInFlight[cacheKey] === entry) {
                        customImageInFlight.remove(cacheKey)
                    }
                }
                if (!entry.deferred.isCompleted) {
                    entry.deferred.complete(null)
                }
            }
        }
    }

    private suspend fun prepareCustomImagePermitSlot(
        cacheKey: String,
        entry: CustomImageInFlightEntry,
    ): CustomImageCacheHit? = customImageInFlightLock.withLock {
        customImageCache.get(cacheKey)?.let { return@withLock it }
        if (entry.activeWaiters <= 0) {
            if (customImageInFlight[cacheKey] === entry) {
                customImageInFlight.remove(cacheKey)
            }
            return@withLock CustomImageCacheHit(null)
        }
        null
    }

    fun exportRemoteSnapshot(
        iconCache: MutableMap<String, Pair<ByteArray, String>> = hashMapOf(),
        includeIcons: Boolean = true,
        includeCatalog: Boolean = true,
    ): RemoteExtensionsSnapshot {
        val currentExtensions = extensions
        val activeIds = currentExtensions.mapTo(hashSetOf()) { it.id }
        iconCache.keys.retainAll(activeIds)
        val mapped = currentExtensions.map { ext ->
            val iconB64 = if (includeIcons) {
                ext.iconBytes?.let { bytes ->
                    val cached = iconCache[ext.id]
                    if (cached != null && cached.first === bytes) {
                        cached.second
                    } else {
                        Base64.encode(bytes).also { iconCache[ext.id] = bytes to it }
                    }
                }
            } else {
                null
            }
            val handleInfo = ext.handle?.info
            RemoteManagedExtensionState(
                id = ext.id,
                packageId = ext.packageId,
                name = ext.name,
                description = ext.description,
                version = ext.version,
                versionCode = ext.versionCode,
                runtime = ext.runtime,
                source = ext.source,
                format = ext.format,
                sourceLocation = ext.sourceLocation,
                iconBase64 = iconB64,
                iconPath = ext.iconPath,
                manifest = ext.manifest,
                entry = ext.entry,
                capabilities = ext.capabilities,
                settingsSchema = ext.settingsSchema,
                authMethods = ext.authMethods,
                customActions = ext.customActions,
                cliCommands = ext.cliCommands,
                state = ext.state.toRemoteState(),
                enabled = ext.enabled,
                canDisable = ext.canDisable,
                canUninstall = ext.canUninstall,
                accounts = ext.accounts,
                activeAccountId = ext.activeAccountId,
                settingsValues = ext.settingsValues,
                permissionPolicy = ext.permissionPolicy,
                linkPolicy = ext.linkPolicy,
                hasLoadedHandle = ext.handle != null,
                needsMaterializedLocalCovers = ext.handle?.needsMaterializedLocalCovers ?: true,
                trackerScope = ext.handle?.trackerScope,
                trackerProgressIntervalMs = ext.handle?.trackerProgressIntervalMs,
                backgroundScope = ext.handle?.backgroundScope,
                playerEngineDescriptor = ext.handle?.playerEngineDescriptor,
                echoVersion = handleInfo?.echoVersion ?: "0.0.1",
                platformKind = handleInfo?.platform ?: PlatformKind.Linux,
                runtimeTier = handleInfo?.runtime ?: RuntimeTier.Wasm,
            )
        }
        return RemoteExtensionsSnapshot(
            extensions = mapped,
            selectedContentExtensionId = selectedContentExtensionId,
            isDiscovering = isDiscovering,
            lastError = lastError,
            savedStores = if (includeCatalog) savedStores else emptyList(),
            isCheckingUpdates = isCheckingUpdates,
            availableUpdates = availableUpdates,
            updatingPackageIds = updatingPackageIds,
            availableExtensions = if (includeCatalog) availableExtensions else emptyList(),
            installingPackageIds = installingPackageIds,
            wasmCompileStatus = wasmRuntimeCompileStatus.name,
            wasmCompilingExtensionName = wasmCompilingExtensionName,
            extensionSearchHistory = extensionSearchHistory,
            preferredWebViewBackendId = preferredWebViewBackendId,
            showAdultExtensions = showAdultExtensions,
            activeProgress = activeExtensionProgress,
            iconsOmitted = !includeIcons,
            catalogOmitted = !includeCatalog,
        )
    }

    fun applyRemoteSnapshot(snapshot: RemoteExtensionsSnapshot) {
        val host = remoteHost ?: return
        val existingById = extensions.associateBy { it.id }
        val activeIds = snapshot.extensions.mapTo(hashSetOf()) { it.id }
        remoteIconDecodeCache.keys.retainAll(activeIds)
        invalidateStaleRemoteAssets(snapshot.extensions)
        val built = snapshot.extensions.map { remote ->
            val existingExt = existingById[remote.id]
            val iconBytes = if (snapshot.iconsOmitted) {
                existingExt?.iconBytes
            } else {
                decodeCachedRemoteIcon(remote.id, remote.iconBase64)
            }
            val handle = resolveMirroredHandle(remote, existingExt, host)
            val wasmPlayerEngine = if (
                handle != null &&
                Capability.PlayerEngine in remote.capabilities &&
                remote.playerEngineDescriptor != null
            ) {
                if (existingExt?.handle === handle && existingExt.wasmPlayerEngine != null) {
                    existingExt.wasmPlayerEngine
                } else {
                    WasmPlayerEngine(handle = handle, descriptor = remote.playerEngineDescriptor)
                }
            } else {
                null
            }
            ManagedExtension(
                id = remote.id,
                packageId = remote.packageId,
                name = remote.name,
                description = remote.description,
                version = remote.version,
                versionCode = remote.versionCode,
                runtime = remote.runtime,
                source = remote.source,
                format = remote.format,
                sourceLocation = remote.sourceLocation,
                iconBytes = iconBytes,
                iconPath = remote.iconPath,
                manifest = remote.manifest,
                entry = remote.entry,
                capabilities = remote.capabilities,
                settingsSchema = remote.settingsSchema,
                authMethods = remote.authMethods,
                customActions = remote.customActions,
                cliCommands = remote.cliCommands,
                state = remote.state.toLocalState(),
                enabled = remote.enabled,
                canDisable = remote.canDisable,
                canUninstall = remote.canUninstall,
                accounts = remote.accounts,
                activeAccountId = remote.activeAccountId,
                handle = handle,
                wasmPlayerEngine = wasmPlayerEngine,
                settingsValues = remote.settingsValues,
                permissionPolicy = remote.permissionPolicy,
                linkPolicy = remote.linkPolicy,
            )
        }
        extensionMap.clear()
        built.forEach { extensionMap[it.id] = it }
        refreshExtensionSnapshotLocked()
        extensions = built
        selectedContentExtensionId = snapshot.selectedContentExtensionId
        isDiscovering = snapshot.isDiscovering
        lastError = snapshot.lastError
        installManager.applyRemoteMirrorState(
            savedStores = if (snapshot.catalogOmitted) savedStores else snapshot.savedStores,
            isCheckingUpdates = snapshot.isCheckingUpdates,
            availableUpdates = snapshot.availableUpdates,
            updatingPackageIds = snapshot.updatingPackageIds,
            availableExtensions = if (snapshot.catalogOmitted) availableExtensions else snapshot.availableExtensions,
            installingPackageIds = snapshot.installingPackageIds,
        )
        registryStore.applyRemoteMirrorState(
            searchHistory = snapshot.extensionSearchHistory,
            preferredWebViewBackendId = snapshot.preferredWebViewBackendId,
            showAdultExtensions = snapshot.showAdultExtensions,
        )
        val compileStatus = WasmRuntimeCompileStatus.entries
            .firstOrNull { it.name == snapshot.wasmCompileStatus }
            ?: WasmRuntimeCompileStatus.Idle
        wasmHost.applyRemoteMirrorState(compileStatus, snapshot.wasmCompilingExtensionName)
        publishActiveExtensionProgress(snapshot.activeProgress)
    }

    private fun invalidateStaleRemoteAssets(remoteExtensions: List<RemoteManagedExtensionState>) {
        val nextSignatures = hashMapOf<String, String>()
        for (remote in remoteExtensions) {
            nextSignatures[remote.packageId] = "${remote.version}:${remote.versionCode}:${remote.sourceLocation}"
        }
        for ([packageId, prevSig] in lastRemotePackageSignatures) {
            if (nextSignatures[packageId] != prevSig) {
                remoteAssetCache.invalidatePackage(packageId)
                customImageCache.clear()
            }
        }
        lastRemotePackageSignatures.clear()
        lastRemotePackageSignatures.putAll(nextSignatures)
    }

    private fun decodeCachedRemoteIcon(id: String, encoded: String?): ByteArray? {
        if (encoded.isNullOrEmpty()) return null
        val cached = remoteIconDecodeCache[id]
        if (cached != null && cached.first == encoded) return cached.second
        return runCatching { Base64.decode(encoded) }.getOrNull()?.also { bytes ->
            remoteIconDecodeCache[id] = encoded to bytes
        }
    }

    private fun resolveMirroredHandle(
        remote: RemoteManagedExtensionState,
        existing: ManagedExtension?,
        host: RemoteExtensionHostDelegate,
    ): EchoExtensionHandle? {
        if (!remote.hasLoadedHandle) return null
        val prev = existing?.handle as? RemoteCoreExtensionHandle
        val canReuse = prev != null &&
            prev.capabilities == remote.capabilities &&
            prev.settingsSchema == remote.settingsSchema &&
            prev.authMethods == remote.authMethods &&
            prev.customActions == remote.customActions &&
            prev.cliCommands == remote.cliCommands &&
            prev.playerEngineDescriptor == remote.playerEngineDescriptor &&
            prev.backgroundScope == remote.backgroundScope &&
            prev.info.version == remote.version
        if (canReuse) return prev
        return RemoteCoreExtensionHandle(
            info = remote.toExtensionInfo(),
            capabilities = remote.capabilities,
            settingsSchema = remote.settingsSchema,
            authMethods = remote.authMethods,
            customActions = remote.customActions,
            needsMaterializedLocalCovers = remote.needsMaterializedLocalCovers,
            trackerScope = remote.trackerScope,
            trackerProgressIntervalMs = remote.trackerProgressIntervalMs,
            backgroundScope = remote.backgroundScope,
            playerEngineDescriptor = remote.playerEngineDescriptor,
            cliCommands = remote.cliCommands,
            invokeWire = host::invokeExtensionWire,
        )
    }

    suspend fun emitRemoteEvent(extensionId: String, event: ExtensionEvent) {
        emitEventToFlows(extensionId, event)
    }

    fun enqueueRemoteSnackbar(
        messageId: Long,
        extensionId: String,
        text: String,
        actionLabel: String?,
        onResolved: (Boolean) -> Unit,
    ) = hostCoordinator.enqueueRemoteSnackbar(messageId, extensionId, text, actionLabel, onResolved)

    fun enqueueRemoteWebView(
        requestId: Long,
        extensionId: String,
        task: WebViewTask,
        onComplete: (WebViewResult) -> Unit,
        onCancel: () -> Unit,
        onFail: (Throwable) -> Unit,
    ) = hostCoordinator.enqueueRemoteWebView(requestId, extensionId, task, onComplete, onCancel, onFail)

    suspend fun initialize() {
        remoteHost?.let {
            it.initialize()
            return
        }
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
        if (remoteHost == null && !initialized && !isClosed) {
            scope.launch(uiDispatcher) {
                if (!initialized && !isClosed) {
                    isDiscovering = true
                }
            }
        }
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

    suspend fun rescanSystemExtensions(): Result<Unit> {
        remoteHost?.let { return it.rescanSystemExtensions() }
        return runLockedCatching(errorFallback = "Failed to rescan system extensions") {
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
    }

    suspend fun checkForUpdates(force: Boolean = true): Result<Map<String, EchoAvailableUpdate>> =
        remoteHost?.checkForUpdates(force) ?: installManager.checkForUpdates(force)

    suspend fun refreshExtensionsAndUpdates(): Result<Unit> =
        remoteHost?.refreshExtensionsAndUpdates() ?: installManager.refreshExtensionsAndUpdates()

    suspend fun updateExtensionPackage(packageId: String): Result<List<ManagedExtension>> =
        remoteHost?.updateExtensionPackage(packageId)?.map { ids -> ids.mapNotNull(::get) }
            ?: installManager.updateExtensionPackage(packageId)

    suspend fun updateAllExtensions(): Result<Unit> =
        remoteHost?.updateAllExtensions() ?: installManager.updateAllExtensions()

    fun reorderExtensions(orderedIds: List<String>) {
        val current = extensions
        if (current.size <= 1) return
        val reordered = current.sortedByOrder(orderedIds)
        val normalizedIds = reordered.map { it.id }
        extensions = reordered
        remoteHost?.let {
            it.reorderExtensions(normalizedIds)
            return
        }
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

    fun addExtensionSearchHistory(query: String) {
        remoteHost?.let { it.addExtensionSearchHistory(query); return }
        registryStore.addExtensionSearchHistory(query)
    }

    fun removeExtensionSearchHistory(query: String) {
        remoteHost?.let { it.removeExtensionSearchHistory(query); return }
        registryStore.removeExtensionSearchHistory(query)
    }

    fun clearExtensionSearchHistory() {
        remoteHost?.let { it.clearExtensionSearchHistory(); return }
        registryStore.clearExtensionSearchHistory()
    }

    suspend fun installFromBytes(
        fileName: String,
        bytes: ByteArray,
        storeUrl: String? = null,
        storeName: String? = null,
    ): Result<List<ManagedExtension>> =
        remoteHost?.installFromBytes(fileName, bytes, storeUrl, storeName)?.map { ids -> ids.mapNotNull(::get) }
            ?: installManager.installFromBytes(fileName, bytes, storeUrl, storeName)

    suspend fun installFromPath(path: String): Result<List<ManagedExtension>> =
        remoteHost?.installFromPath(path)?.map { ids -> ids.mapNotNull(::get) }
            ?: installManager.installFromPath(path)

    suspend fun installLocalFilePath(
        path: String,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result<List<ManagedExtension>> =
        remoteHost?.installLocalFilePath(path)?.map { ids -> ids.mapNotNull(::get) }
            ?: installManager.installLocalFilePath(path, onProgress)

    suspend fun installFromUrl(url: String): Result<List<ManagedExtension>> =
        remoteHost?.installFromUrl(url)?.map { ids -> ids.mapNotNull(::get) }
            ?: installManager.installFromUrl(url)

    suspend fun resolveInstallSource(input: String): Result<EchoResolvedSource> =
        remoteHost?.resolveInstallSource(input) ?: installManager.resolveInstallSource(input)

    suspend fun resolveLocalFilePaths(paths: List<String>): Result<EchoResolvedSource> =
        remoteHost?.resolveLocalFilePaths(paths) ?: installManager.resolveLocalFilePaths(paths)

    suspend fun resolveLocalFiles(files: List<PickedExtensionFile>): Result<EchoResolvedSource> {
        val remote = remoteHost
        if (remote != null && files.isNotEmpty() && files.all { !it.localPath.isNullOrBlank() }) {
            return remote.resolveLocalFilePaths(files.mapNotNull { it.localPath })
        }
        return installManager.resolveLocalFiles(files)
    }

    suspend fun saveExtensionStore(store: EchoResolvedStore) {
        remoteHost?.let { it.saveExtensionStore(store); return }
        installManager.saveExtensionStore(store)
    }

    suspend fun removeExtensionStore(storeUrl: String) {
        remoteHost?.let { it.removeExtensionStore(storeUrl); return }
        installManager.removeExtensionStore(storeUrl)
    }

    suspend fun installResolvedCandidates(
        candidates: List<EchoResolvedExtensionCandidate>,
        saveStore: EchoResolvedStore? = null,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result<List<ManagedExtension>> {
        val remote = remoteHost
        if (remote != null) {
            return installResolvedCandidatesRemotely(remote, candidates, saveStore)
        }
        return installManager.installResolvedCandidates(candidates, saveStore, onProgress)
    }

    private suspend fun installResolvedCandidatesRemotely(
        remote: RemoteExtensionHostDelegate,
        candidates: List<EchoResolvedExtensionCandidate>,
        saveStore: EchoResolvedStore?,
    ): Result<List<ManagedExtension>> {
        val directBytes = candidates.filter { it.localBytes != null && it.stagedPackageId == null }
        if (directBytes.isEmpty()) {
            return remote.installResolvedCandidates(candidates, saveStore).map { ids -> ids.mapNotNull(::get) }
        }
        val remaining = candidates.filterNot { it.localBytes != null && it.stagedPackageId == null }
        return runCatchingNonCancellation {
            if (saveStore != null && remaining.isEmpty()) {
                remote.saveExtensionStore(saveStore)
            }
            val installedIds = linkedSetOf<String>()
            for (candidate in directBytes) {
                val bytes = candidate.localBytes ?: continue
                installedIds += remote.installFromBytes(
                    fileName = candidate.fileName.ifBlank { "${candidate.packageId}.ewasm" },
                    bytes = bytes,
                    storeUrl = saveStore?.storeUrl ?: candidate.storeUrl,
                    storeName = saveStore?.name ?: candidate.storeName,
                ).getOrThrow()
            }
            if (remaining.isNotEmpty()) {
                installedIds += remote.installResolvedCandidates(remaining, saveStore).getOrThrow()
            }
            installedIds.mapNotNull(::get)
        }
    }

    suspend fun installFromSource(
        input: String,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result<List<ManagedExtension>> =
        remoteHost?.installFromSource(input)?.map { ids -> ids.mapNotNull(::get) }
            ?: installManager.installFromSource(input, onProgress)

    suspend fun installAvailableExtension(extension: AvailableExtension): Result<List<ManagedExtension>> =
        remoteHost?.installAvailableExtension(extension)?.map { ids -> ids.mapNotNull(::get) }
            ?: installManager.installAvailableExtension(extension)

    fun setAppInForeground(inForeground: Boolean) {
        if (isClosed) return
        remoteHost?.let { it.setAppInForeground(inForeground); return }
        scope.launch(dispatcher) {
            lifecycleLock.withLock {
                if (isClosed || appInForeground == inForeground) return@withLock
                appInForeground = inForeground
                syncActiveSelectionLocked()
                scheduleBackgroundSweepLocked(inForeground)
            }
        }
    }

    private fun startIdleWorkerSweeperLocked() {
        if (remoteHost != null || idleSweepJob != null) return
        idleSweepJob = scope.launch(dispatcher) {
            while (isActive && !isClosed) {
                delay(IDLE_SWEEP_INTERVAL)
                runCatchingNonCancellation { sweepIdleWasmWorkers() }
            }
        }
        if (!appInForeground) {
            scheduleBackgroundSweepLocked(inForeground = false)
        }
    }

    private fun scheduleBackgroundSweepLocked(inForeground: Boolean) {
        backgroundSweepJob?.cancel()
        backgroundSweepJob = null
        if (inForeground || remoteHost != null || isClosed) return
        backgroundSweepJob = scope.launch(dispatcher) {
            delay(BACKGROUND_IDLE_WORKER_TIMEOUT + 250.milliseconds)
            if (!isClosed && !appInForeground) {
                runCatchingNonCancellation { sweepIdleWasmWorkers() }
            }
        }
    }

    suspend fun sweepIdleResourcesNow() {
        sweepIdleWasmWorkers()
    }

    /** Emits a monotonically increasing worker generation when the extension's Wasm instance is recreated. */
    fun instanceGenerationFlow(extensionId: String): StateFlow<Long>? {
        val lazy = extensionMap[extensionId]?.handle as? LazyWasmEchoExtensionHandle ?: return null
        return lazy.instanceGeneration
    }

    private suspend fun sweepIdleWasmWorkers() {
        if (remoteHost != null || isClosed) return
        val inForeground = appInForeground
        val selectedId = withContext(uiDispatcher) { selectedContentExtensionId }
        val pinnedIds = pinnedExtensionIdsProvider?.let { provider ->
            withContext(uiDispatcher) { provider() }
        }.orEmpty()
        val threshold = if (inForeground) FOREGROUND_IDLE_WORKER_TIMEOUT else BACKGROUND_IDLE_WORKER_TIMEOUT

        var hibernatedAny = false
        val snapshot = extensionSnapshot.values
        for (ext in snapshot) {
            val lazy = ext.handle as? LazyWasmEchoExtensionHandle ?: continue
            if (!lazy.isAwake || lazy.isBusy) continue
            if (Capability.BackgroundEvents in ext.capabilities) continue
            if (hasActiveExtensionProgress(ext.id)) continue
            if (ext.id in pinnedIds) continue
            if (inForeground && ext.id == selectedId) continue
            if (hostCoordinator.hasActiveWebViewFor(ext.id)) continue
            val isDirectPlayerOnly =
                Capability.PlayerEngine in ext.capabilities && !ext.hasContentCapabilities
            val effectiveThreshold = if (isDirectPlayerOnly) {
                minOf(threshold, PLAYER_IDLE_WORKER_TIMEOUT)
            } else {
                threshold
            }
            if (lazy.hibernateIfIdle(effectiveThreshold)) {
                hibernatedAny = true
            }
        }

        val driverThreshold = if (inForeground) FOREGROUND_IDLE_DRIVER_TIMEOUT else BACKGROUND_IDLE_DRIVER_TIMEOUT
        for (ext in snapshot) {
            val lazy = ext.handle as? LazyWasmEchoExtensionHandle ?: continue
            if (lazy.hibernateDriverHostIfIdle(driverThreshold)) {
                hibernatedAny = true
            }
        }

        val anyAwake = extensionSnapshot.values.any { (it.handle as? LazyWasmEchoExtensionHandle)?.isAwake == true }
        if (!anyAwake && wasmHost.closeZygoteIfIdle()) {
            hibernatedAny = true
        }
        if (hibernatedAny) {
            onWorkersHibernated?.invoke()
        }
    }

    suspend fun selectContentExtension(extensionId: String): Result<Unit> {
        remoteHost?.let { return it.selectContentExtension(extensionId) }
        return runLockedCatching(errorFallback = "Failed to select extension '$extensionId'") {
            val ext = extensionMap[extensionId] ?: error("Unknown extension '$extensionId'")
            check(ext.isOpenableContent) { "Extension '${ext.name}' is not openable" }
            withContext(uiDispatcher) { selectedContentExtensionId = extensionId }
            registryStore.putSelectedContentExtensionId(extensionId)
            syncActiveSelectionLocked()
        }
    }

    suspend fun setExtensionEnabled(extensionId: String, enabled: Boolean): Result<Unit> =
        remoteHost?.setExtensionEnabled(extensionId, enabled)
            ?: packageLoader.setExtensionEnabled(extensionId, enabled)

    suspend fun reloadExtension(extensionId: String): Result<Unit> =
        remoteHost?.reloadExtension(extensionId) ?: packageLoader.reloadExtension(extensionId)

    suspend fun uninstallByIdOrPackage(idOrPackageId: String): Result<String> =
        remoteHost?.uninstallByIdOrPackage(idOrPackageId)
            ?: installManager.uninstallByIdOrPackage(idOrPackageId)

    suspend fun uninstallFilePackage(packageId: String): Result<Unit> =
        remoteHost?.uninstallFilePackage(packageId) ?: installManager.uninstallFilePackage(packageId)

    suspend fun updatePermissionPolicy(
        extensionId: String,
        policy: EchoExtensionPermissionPolicy,
    ): Result<Boolean> =
        remoteHost?.updatePermissionPolicy(extensionId, policy)
            ?: authAndSettings.updatePermissionPolicy(extensionId, policy)

    suspend fun updateLinkPolicy(
        extensionId: String,
        policy: ExtensionLinkPolicy,
    ): Result<Unit> =
        remoteHost?.updateLinkPolicy(extensionId, policy)
            ?: authAndSettings.updateLinkPolicy(extensionId, policy)

    suspend fun exportSettingsJson(extensionId: String): String =
        remoteHost?.exportSettingsJson(extensionId) ?: authAndSettings.exportSettingsJson(extensionId)

    suspend fun importSettingsJson(extensionId: String, rawJson: String): Result<Int> =
        remoteHost?.importSettingsJson(extensionId, rawJson)
            ?: authAndSettings.importSettingsJson(extensionId, rawJson)

    suspend fun exportExtensionBackup(extensionId: String): ByteArray =
        remoteHost?.exportExtensionBackup(extensionId) ?: backupManager.exportExtensionBackup(extensionId)

    suspend fun importExtensionBackup(
        extensionId: String,
        zipBytes: ByteArray,
    ): Result<ExtensionBackupImportResult> =
        (remoteHost?.importExtensionBackup(extensionId, zipBytes)
            ?: backupManager.importExtensionBackup(extensionId, zipBytes)).also { result ->
            if (result.isSuccess) customImageCache.invalidateExtension(extensionId)
        }

    suspend fun resetExtensionData(extensionId: String): Result<Unit> =
        (remoteHost?.resetExtensionData(extensionId)
            ?: backupManager.resetExtensionData(extensionId)).also { result ->
            if (result.isSuccess) customImageCache.invalidateExtension(extensionId)
        }

    suspend fun exportUnifiedBackup(
        appSettingsJson: String? = null,
        themeSeedImageBytes: ByteArray? = null,
    ): ByteArray =
        remoteHost?.exportUnifiedBackup(appSettingsJson, themeSeedImageBytes)
            ?: backupManager.exportUnifiedBackup(appSettingsJson, themeSeedImageBytes)

    suspend fun importUnifiedBackup(zipBytes: ByteArray): Result<UnifiedBackupImportResult> =
        (remoteHost?.importUnifiedBackup(zipBytes)
            ?: backupManager.importUnifiedBackup(zipBytes)).also { result ->
            if (result.isSuccess) {
                for (ext in extensions) {
                    customImageCache.invalidateExtension(ext.id)
                }
            }
        }

    suspend fun updateSetting(extensionId: String, key: String, encodedValue: String): Result<Unit> =
        (remoteHost?.updateSetting(extensionId, key, encodedValue)
            ?: authAndSettings.updateSetting(extensionId, key, encodedValue)).also {
            customImageCache.invalidateExtension(extensionId)
        }

    suspend fun invokeSettingAction(extensionId: String, key: String): Result<Boolean> =
        (remoteHost?.invokeSettingAction(extensionId, key)
            ?: authAndSettings.invokeSettingAction(extensionId, key)).also {
            customImageCache.invalidateExtension(extensionId)
        }

    suspend fun submitFormLogin(
        extensionId: String,
        methodId: String,
        values: Map<String, String>,
    ): Result<AuthResult> =
        remoteHost?.submitFormLogin(extensionId, methodId, values)
            ?: authAndSettings.submitFormLogin(extensionId, methodId, values)

    suspend fun completeWebLogin(
        extensionId: String,
        method: AuthMethodSpec.WebLogin,
    ): Result<AuthResult> =
        remoteHost?.completeWebLogin(extensionId, method)
            ?: authAndSettings.completeWebLogin(extensionId, method)

    suspend fun selectAccount(extensionId: String, accountId: String?): Result<Unit> =
        remoteHost?.selectAccount(extensionId, accountId)
            ?: authAndSettings.selectAccount(extensionId, accountId)

    suspend fun signOutAccount(extensionId: String, accountId: String): Result<Unit> =
        remoteHost?.signOutAccount(extensionId, accountId)
            ?: authAndSettings.signOutAccount(extensionId, accountId)

    fun resolveMessage(messageId: Long, actionClicked: Boolean) =
        hostCoordinator.resolveMessage(messageId, actionClicked)

    fun completeWebView(requestId: Long, result: WebViewResult) =
        hostCoordinator.completeWebView(requestId, result)

    fun cancelWebView(requestId: Long) =
        hostCoordinator.cancelWebView(requestId)

    fun failWebView(requestId: Long, error: Throwable) =
        hostCoordinator.failWebView(requestId, error)

    suspend fun setPreferredWebViewBackend(backendId: String?) {
        remoteHost?.let { it.setPreferredWebViewBackend(backendId); return }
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
    ): Result<ResolvedDeepLink?> =
        remoteHost?.handleIncomingUrl(rawUrl, allowFallbackAll)
            ?: deepLinkRouter.handleIncomingUrl(rawUrl, allowFallbackAll)

    suspend fun postMessage(
        extensionId: String,
        text: String,
        actionLabel: String? = null,
    ): Boolean = hostCoordinator.showExtensionSnackbar(extensionId, text, actionLabel)

    suspend fun getUiPreference(key: String): String? =
        withContext(dispatcher) { registryStore.getUiPreference(key) }

    suspend fun putUiPreference(key: String, value: String?) {
        runDetached { registryStore.putUiPreference(key, value) }
    }

    fun updateShowAdultExtensions(enabled: Boolean) {
        remoteHost?.let { it.updateShowAdultExtensions(enabled); return }
        registryStore.updateShowAdultExtensions(enabled)
    }

    fun warmWasmHostAsync() {
        if (remoteHost != null || isClosed) return
        scope.launch(dispatcher) {
            runCatchingNonCancellation { wasmHost.warmUp() }
        }
    }

    internal suspend fun awaitPendingStartupJobs(timeout: Duration = 15.seconds) {
        if (remoteHost != null || isClosed) return
        packageLoader.awaitPendingStartupJobs(timeout)
    }

    suspend fun closeAndJoin() {
        if (!closedFlag.compareAndSet(expectedValue = false, newValue = true)) return
        deepLinkRouter.closeSync()
        closeNetworkMonitorSync()
        packageLoader.cancelStartupJobsSync()
        authAndSettings.cancelAllAccountSyncSync()
        scope.cancelScope()
        val targets = withTimeoutOrNull(2.seconds) {
            lifecycleLock.withLock { detachCloseTargets() }
        } ?: detachCloseTargets()
        coroutineScope {
            for (lazy in targets.lazyHandles) {
                launch(dispatcher) {
                    runCatchingNonCancellation { lazy.shutdown() }
                }
            }
        }
        coroutineScope {
            for (manager in targets.wasmManagers) {
                launch(dispatcher) { manager.closeAsync() }
            }
            launch(dispatcher) {
                runCatchingNonCancellation { database.close() }
            }
        }
        for (loader in targets.platformLoaders) {
            runCatchingNonCancellation {
                (loader as? AutoCloseable)?.close()
            }.let { }
        }
    }

    override fun close() {
        if (!closedFlag.compareAndSet(expectedValue = false, newValue = true)) return
        if (progressPumpLock.tryLock()) {
            try {
                progressPumpJobs.values.forEach { it.cancel() }
                progressPumpJobs.clear()
            } finally {
                progressPumpLock.unlock()
            }
        }
        deepLinkRouter.closeSync()
        closeNetworkMonitorSync()
        packageLoader.cancelStartupJobsSync()
        authAndSettings.cancelAllAccountSyncSync()
        scope.cancelScope()
        val targets = detachCloseTargets()
        for (lazy in targets.lazyHandles) {
            try {
                lazy.closeDriverHostSync()
            } catch (_: Throwable) {
            }
        }
        for (manager in targets.wasmManagers) {
            try {
                manager.close()
            } catch (_: Throwable) {
            }
        }
        for (loader in targets.platformLoaders) {
            try {
                (loader as? AutoCloseable)?.close()
            } catch (_: Throwable) {
            }
        }
        CoroutineScope(SupervisorJob() + dispatcher).launch {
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
        startNetworkStateMonitoringLocked()
        packageScanner.startDirectoryWatcherLocked()
        loadPersistedRegistryLocked()
        val preferredId = withContext(uiDispatcher) { selectedContentExtensionId }
        val bootstrappedSelectedEarly = publishBuiltInsEarly &&
            preferredId != null &&
            bootstrapSelectedInstalledExtensionLocked(preferredId)
        if (bootstrappedSelectedEarly) {
            syncActiveSelectionLocked()
            publishStateLocked()
        }
        packageLoader.registerBuiltInLocked()
        val preferredReadyEarly = preferredId == null ||
            extensionMap[preferredId]?.isOpenableContent == true
        if (publishBuiltInsEarly && !bootstrappedSelectedEarly && preferredReadyEarly) {
            syncActiveSelectionLocked()
            publishStateLocked()
        }
        packageScanner.syncInstalledFilePackagesLocked()
        packageScanner.scanSystemPackagesLocked()
        packageLoader.awaitPendingStartupJobsLocked()
        ensureValidContentSelectionLocked()
        deepLinkRouter.markLinkSyncReady()
        publishStateLocked()
        initialized = true
        startIdleWorkerSweeperLocked()
        if (extensionMap.values.any { it.enabled && it.format == EchoPackageFormat.Wasm }) {
            warmWasmHostAsync()
        }
    }

    private suspend fun bootstrapSelectedInstalledExtensionLocked(preferredId: String): Boolean {
        val record = installedFileRecords.values.firstOrNull { rec ->
            rec.manifest.extensions.any { it.id == preferredId }
        } ?: return false
        if (packageLoader.tryBootstrapCachedFileEntryLocked(record, preferredId)) {
            return true
        }
        packageScanner.syncSingleInstalledFileLocked(record.fileName, record)
        return extensionMap[preferredId]?.isOpenableContent == true
    }

    internal suspend fun clearLyricsCacheIfApplicable(ext: ManagedExtension) {
        if (ext.capabilities.hasLyricsCapabilities()) {
            runCatchingNonCancellation { database.lyricsCache.clearLyricsExtension(ext.id) }
        }
    }

    internal suspend fun emitEventToFlows(extensionId: String, event: ExtensionEvent) {
        if (event is ExtensionEvent.Progress) {
            updateExtensionProgress(extensionId, event)
        }
        _events.emit(EmittedExtensionEvent(extensionId, event))
        if (event is ExtensionEvent.FeedInvalidated) {
            if (event.scope == ExtensionEvent.FeedInvalidated.Scope.All) {
                customImageCache.invalidateExtension(extensionId)
                bumpLocalArtworkRevision()
            }
            _feedSignals.emit(AccountFeedSignal.Invalidated(extensionId, event.scope, event.feedId))
        }
    }

    internal suspend fun bumpLocalArtworkRevision() = withContext(uiDispatcher) {
        localArtworkRevision++
    }

    private fun publishActiveExtensionProgress(next: Map<String, List<ExtensionProgressEntry>>) {
        activeExtensionProgress = next
        activeProgressExtensionIds.store(next.keys.toSet())
    }

    private suspend fun applyGuestSettingUpdateToUiState(
        extensionId: String,
        key: String,
        encodedValue: String?,
    ) {
        lifecycleLock.withLock {
            val latest = extensionMap[extensionId] ?: return@withLock
            val updated = if (encodedValue == null) {
                latest.settingsValues - key
            } else {
                latest.settingsValues + (key to encodedValue)
            }
            extensionMap[extensionId] = latest.copy(settingsValues = updated)
            publishStateLocked()
        }
    }

    private fun hasActiveExtensionProgress(extensionId: String): Boolean {
        if (extensionId !in activeProgressExtensionIds.load()) return false
        val lastMark = progressLastUpdateMarks.load()[extensionId]
        return lastMark == null || lastMark.elapsedNow() < STALE_PROGRESS_TIMEOUT
    }

    private suspend fun updateExtensionProgress(
        extensionId: String,
        event: ExtensionEvent.Progress,
    ) = withContext(uiDispatcher) {
        progressUpdateGenerations[extensionId] = (progressUpdateGenerations[extensionId] ?: 0L) + 1L
        val existing = activeExtensionProgress[extensionId].orEmpty()
            .filterNot { it.operationId == event.operationId }
        val updated = if (event.finished) {
            existing
        } else {
            existing + ExtensionProgressEntry(
                extensionId = extensionId,
                operationId = event.operationId,
                label = event.label?.takeIf(String::isNotBlank) ?: "Working…",
                completed = event.completed.coerceAtLeast(0L),
                total = event.total?.takeIf { it > 0L },
            )
        }
        val hasActive = updated.isNotEmpty()
        progressLastUpdateMarks.store(
            if (hasActive) {
                progressLastUpdateMarks.load() + (extensionId to TimeSource.Monotonic.markNow())
            } else {
                progressLastUpdateMarks.load() - extensionId
            },
        )
        val nextProgress = if (!hasActive) {
            activeExtensionProgress - extensionId
        } else {
            activeExtensionProgress + (extensionId to updated)
        }
        publishActiveExtensionProgress(nextProgress)
        // Only start the pump when progress becomes active. Do NOT cancel the running pump job
        // when finished=true: that event is emitted synchronously inside stepProgressOnce, so
        // cancelling here would abort the in-flight RPC before post-completion invalidations run.
        if (remoteHost == null && !isClosed && hasActive) {
            ensureProgressPumpRunning(extensionId)
        }
    }

    internal suspend fun clearExtensionProgress(extensionId: String) {
        val callerJob = currentCoroutineContext()[Job]
        withContext(uiDispatcher) {
            progressLastUpdateMarks.store(progressLastUpdateMarks.load() - extensionId)
            if (extensionId in activeExtensionProgress) {
                publishActiveExtensionProgress(activeExtensionProgress - extensionId)
            }
            stopProgressPump(extensionId, skipIfJob = callerJob)
        }
    }

    private fun ensureProgressPumpRunning(extensionId: String) {
        scope.launch(dispatcher) {
            progressPumpLock.withLock {
                if (isClosed || progressPumpJobs[extensionId]?.isActive == true) return@withLock
                progressPumpJobs[extensionId] = scope.launch(dispatcher) {
                    runProgressPumpLoop(extensionId)
                }
            }
        }
    }

    private fun stopProgressPump(extensionId: String, skipIfJob: Job? = null) {
        scope.launch(dispatcher) {
            progressPumpLock.withLock {
                val job = progressPumpJobs[extensionId] ?: return@withLock
                if (skipIfJob != null && job === skipIfJob) return@withLock
                progressPumpJobs.remove(extensionId)
                job.cancel()
            }
        }
    }

    private suspend fun runProgressPumpLoop(extensionId: String) {
        val selfJob = currentCoroutineContext()[Job]
        var consecutiveFailures = 0
        var consecutiveNoOps = 0
        var abortedOnError = false
        var stoppedAsPassive = false
        try {
            while (!isClosed && hasActiveExtensionProgress(extensionId)) {
                delay(120.milliseconds)
                if (isClosed || !hasActiveExtensionProgress(extensionId)) break
                val ext = getExtensionSnapshot(extensionId) ?: break
                val handle = ext.handle ?: break
                val targetSurfaceId = findProgressPumpSurfaceId(ext.settingsSchema)
                    ?: EchoUiSurfaceId.block(PROGRESS_PUMP_BLOCK_ID)
                val genBefore = withContext(uiDispatcher) { progressUpdateGenerations[extensionId] ?: 0L }
                val stepOutcome = stepProgressOnce(handle, targetSurfaceId)
                if (stepOutcome == null) {
                    consecutiveFailures++
                    if (consecutiveFailures >= 3) {
                        abortedOnError = true
                        break
                    }
                    delay(400.milliseconds)
                    continue
                }
                consecutiveFailures = 0
                val genAfter = withContext(uiDispatcher) { progressUpdateGenerations[extensionId] ?: 0L }
                if (genAfter != genBefore || stepOutcome.refresh) {
                    consecutiveNoOps = 0
                    continue
                }
                consecutiveNoOps++
                if (consecutiveNoOps >= MAX_NOOP_PROGRESS_PUMP_STEPS) {
                    stoppedAsPassive = true
                    break
                }
            }
        } finally {
            finalizeProgressPumpLoop(extensionId, selfJob, abortedOnError, stoppedAsPassive)
        }
    }

    private suspend fun finalizeProgressPumpLoop(
        extensionId: String,
        selfJob: Job?,
        abortedOnError: Boolean,
        stoppedAsPassive: Boolean,
    ) {
        val shouldRestart = withContext(NonCancellable) {
            progressPumpLock.withLock {
                if (progressPumpJobs[extensionId] === selfJob) {
                    progressPumpJobs.remove(extensionId)
                }
                !isClosed && !abortedOnError && !stoppedAsPassive && hasActiveExtensionProgress(extensionId)
            }
        }
        if (abortedOnError && !isClosed) {
            withContext(NonCancellable) { clearExtensionProgress(extensionId) }
        } else if (shouldRestart) {
            ensureProgressPumpRunning(extensionId)
        }
    }

    private suspend fun stepProgressOnce(
        handle: EchoExtensionHandle,
        surfaceId: String,
    ): EchoUiActionResponse? = runCatchingNonCancellation {
        handle.invokeUiAction(
            surfaceId = surfaceId,
            actionId = PROGRESS_PUMP_ACTION_ID,
            payload = null,
            values = emptyMap(),
        )
    }.getOrNull()

    internal fun getOrCreateNetworkMonitor(): NetworkQualityMonitor? {
        if (isClosed) return null
        networkMonitorRef.load()?.let { return it }
        val created = runCatching { createNetworkQualityMonitor() }.getOrNull() ?: return null
        if (isClosed) {
            try {
                created.close()
            } catch (_: Throwable) {
            }
            return null
        }
        if (networkMonitorRef.compareAndSet(null, created)) {
            return created
        }
        try {
            created.close()
        } catch (_: Throwable) {
        }
        return networkMonitorRef.load()
    }

    private fun startNetworkStateMonitoringLocked() {
        if (remoteHost != null || isClosed || networkMonitorJob != null) return
        val monitor = getOrCreateNetworkMonitor() ?: return
        currentNetworkState = monitor.state.value.toEchoNetworkState()
        networkMonitorJob = scope.launch(dispatcher) {
            monitor.state
                .map(NetworkQualitySnapshot::toEchoNetworkState)
                .distinctUntilChanged()
                .collect { nextState ->
                    val previousState = currentNetworkState
                    val changed = previousState != nextState
                    currentNetworkState = nextState
                    if (!changed) return@collect
                    if (previousState == NetworkState.Offline && nextState != NetworkState.Offline) {
                        customImageCache.invalidateNulls()
                        bumpLocalArtworkRevision()
                    }
                    broadcastNetworkState(nextState)
                }
        }
    }

    private suspend fun broadcastNetworkState(state: NetworkState) {
        val handles = extensionSnapshot.values.mapNotNull { it.handle }
        for (handle in handles) {
            runCatchingNonCancellation { handle.updateNetworkState(state) }
        }
    }

    private fun closeNetworkMonitorSync() {
        networkMonitorJob?.cancel()
        networkMonitorJob = null
        val monitor = networkMonitorRef.exchange(null)
        try {
            monitor?.close()
        } catch (_: Throwable) {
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

    internal fun createAccountsAdapter(extensionId: String): EchoAccounts =
        authAndSettings.createAccountsAdapter(extensionId)

    internal suspend fun currentAccountSyncEpoch(extensionId: String): Long =
        authAndSettings.currentAccountSyncEpoch(extensionId)

    internal suspend fun cancelAccountSync(extensionId: String) =
        authAndSettings.cancelAccountSync(extensionId)

    internal suspend fun clearActiveSelectionIfMatchingLocked(handle: EchoExtensionHandle?) {
        if (handle != null && activeSelectedHandle === handle) {
            (handle as? LazyWasmEchoExtensionHandle)?.markDeselected()
            activeSelectedHandle = null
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
            val policy = permissionPolicies[ext.id] ?: EchoExtensionPermissionPolicy.Default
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
        state.cachedWasmMetadata?.let { savedWasm ->
            cachedWasmMetadata.clear()
            cachedWasmMetadata.putAll(savedWasm)
        }
    }

    private var selectionActivationJob: Job? = null

    private suspend fun syncActiveSelectionLocked() {
        // Keep the lock-free snapshot up to date before invoking selected() so lazy Wasm handles
        // waking during selection see the latest ManagedExtension, policy, and active account.
        refreshExtensionSnapshotLocked()
        val desired = if (!isClosed && appInForeground) {
            val currentId = withContext(uiDispatcher) { selectedContentExtensionId }
            currentId?.let { extensionMap[it] }?.takeIf { it.hasContentCapabilities && it.isLoaded }
        } else {
            null
        }
        val desiredHandle = desired?.handle
        val previous = activeSelectedHandle
        if (previous === desiredHandle) return
        (previous as? LazyWasmEchoExtensionHandle)?.markDeselected()
        activeSelectedHandle = desiredHandle
        selectionActivationJob?.cancel()
        selectionActivationJob = null
        if (desiredHandle == null) return
        selectionActivationJob = scope.launch(dispatcher) {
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

    internal fun schedulePruneUnusedWasmRuntimesLocked() {
        if (remoteHost != null || isClosed) return
        val referenced = buildSet {
            for (ext in extensionMap.values) {
                ext.manifest.runtimeId?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            }
            for (record in installedFileRecords.values) {
                record.manifest.runtimeId?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            }
        }
        scope.launch(dispatcher) {
            runCatchingNonCancellation { wasmHost.pruneUnusedRuntimes(referenced) }
        }
    }

    private data class CloseTargets(
        val wasmManagers: List<WasmExtensionManager>,
        val platformLoaders: List<EchoWasmExtensionLoader>,
        val lazyHandles: List<LazyWasmEchoExtensionHandle>,
    )

    private fun detachCloseTargets(): CloseTargets {
        activeSelectedHandle = null
        selectionActivationJob?.cancel()
        selectionActivationJob = null
        hostCoordinator.closeAllSync()
        remoteAssetCache.clear()
        customImageCache.clear()
        val handles = linkedSetOf<LazyWasmEchoExtensionHandle>()
        for (ext in extensionMap.values) {
            (ext.handle as? LazyWasmEchoExtensionHandle)?.let(handles::add)
        }
        for (ext in extensionSnapshot.values) {
            (ext.handle as? LazyWasmEchoExtensionHandle)?.let(handles::add)
        }
        val detached = wasmHost.detachForClose()
        return CloseTargets(
            wasmManagers = detached.managers,
            platformLoaders = detached.platformLoaders,
            lazyHandles = handles.toList(),
        )
    }
}

@OptIn(ExperimentalAtomicApi::class)
private class BoundedRemoteAssetCache(
    private val maxEntries: Int = 64,
    private val maxTotalBytes: Int = 8 * 1024 * 1024,
) {
    private val state = AtomicReference<Map<String, ByteArray>>(emptyMap())

    fun get(key: String): ByteArray? = state.load()[key]

    fun put(key: String, bytes: ByteArray) {
        if (bytes.size > maxTotalBytes) return
        while (true) {
            val current = state.load()
            val next = LinkedHashMap<String, ByteArray>(current.size + 1)
            next.putAll(current)
            next.remove(key)
            next[key] = bytes
            var totalBytes = next.values.sumOf { it.size }
            val iter = next.entries.iterator()
            while ((next.size > maxEntries || totalBytes > maxTotalBytes) && iter.hasNext()) {
                val oldest = iter.next()
                if (oldest.key == key) break
                totalBytes -= oldest.value.size
                iter.remove()
            }
            if (state.compareAndSet(current, next)) return
        }
    }

    fun invalidatePackage(packageId: String) {
        val prefix = "$packageId::"
        while (true) {
            val current = state.load()
            if (current.keys.none { it.startsWith(prefix) }) return
            val next = LinkedHashMap<String, ByteArray>(current.size)
            for ([k, v] in current) {
                if (!k.startsWith(prefix)) next[k] = v
            }
            if (state.compareAndSet(current, next)) return
        }
    }

    fun clear() {
        state.store(emptyMap())
    }
}

@OptIn(ExperimentalAtomicApi::class)
private class BoundedCustomImageCache(
    private val maxEntries: Int = 256,
    private val maxTotalBytes: Int = 12 * 1024 * 1024,
) {
    private val state = AtomicReference<Map<String, ExtensionComponent.CustomImageCacheHit>>(emptyMap())

    fun get(key: String): ExtensionComponent.CustomImageCacheHit? = state.load()[key]

    fun put(key: String, source: ImageSource?) {
        val byteSize = (source as? ImageSource.Bytes)?.data?.size ?: 0
        if (byteSize > maxTotalBytes) return
        val hit = ExtensionComponent.CustomImageCacheHit(source)
        while (true) {
            val current = state.load()
            val next = LinkedHashMap<String, ExtensionComponent.CustomImageCacheHit>(current.size + 1)
            next.putAll(current)
            next.remove(key)
            next[key] = hit
            var totalBytes = next.values.sumOf { (it.source as? ImageSource.Bytes)?.data?.size ?: 0 }
            val iter = next.entries.iterator()
            while ((next.size > maxEntries || totalBytes > maxTotalBytes) && iter.hasNext()) {
                val oldest = iter.next()
                if (oldest.key == key) break
                totalBytes -= (oldest.value.source as? ImageSource.Bytes)?.data?.size ?: 0
                iter.remove()
            }
            if (state.compareAndSet(current, next)) return
        }
    }

    fun invalidateExtension(extensionId: String) {
        val prefix = "$extensionId::"
        while (true) {
            val current = state.load()
            if (current.keys.none { it.startsWith(prefix) }) return
            val next = LinkedHashMap<String, ExtensionComponent.CustomImageCacheHit>(current.size)
            for ([k, v] in current) {
                if (!k.startsWith(prefix)) next[k] = v
            }
            if (state.compareAndSet(current, next)) return
        }
    }

    fun invalidateNulls() {
        while (true) {
            val current = state.load()
            if (current.values.none { it.source == null }) return
            val next = LinkedHashMap<String, ExtensionComponent.CustomImageCacheHit>(current.size)
            for ([k, v] in current) {
                if (v.source != null) next[k] = v
            }
            if (state.compareAndSet(current, next)) return
        }
    }

    fun clear() {
        state.store(emptyMap())
    }
}

internal fun NetworkQualitySnapshot.toEchoNetworkState(): NetworkState = when {
    !isConnected || transport == NetworkTransport.Offline -> NetworkState.Offline
    isMetered || transport == NetworkTransport.Cellular -> NetworkState.Metered
    else -> NetworkState.Unmetered
}

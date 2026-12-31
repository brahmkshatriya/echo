package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.dsl.EchoAccounts
import dev.brahmkshatriya.echo.dsl.EchoCliSession
import dev.brahmkshatriya.echo.dsl.NonInteractiveEchoCliSession
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoNativeDriverHost
import dev.brahmkshatriya.echo.host.EchoPackageArchive
import dev.brahmkshatriya.echo.host.EchoRemoteExtensionCatalog
import dev.brahmkshatriya.echo.host.EchoRuntimeRepository
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.host.EchoWasmHostConfig
import dev.brahmkshatriya.echo.host.ResolvedEchoRuntimePack
import dev.brahmkshatriya.echo.host.WasmExtensionManager
import dev.brahmkshatriya.echo.host.createPersistentEchoHostConfig
import dev.brahmkshatriya.echo.host.createPlatformNativeDriverHost
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionLogEvent
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionLogger
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val COLD_COMPILE_NOTICE_DELAY = 1.2.seconds
private val ZYGOTE_WARMUP_GRACE_PERIOD = 30.seconds

internal interface WarmableWasmExtensionLoader {
    suspend fun warmUp()
}

internal interface UsableWasmExtensionLoader {
    fun isUsable(): Boolean
}

private const val BUNDLED_RUNTIME_SLOT_KEY: String = "__bundled__"

/**
 * Lazily initializes and manages versioned NanoWasm runtime slots and [WasmExtensionManager]
 * instances (including persistent bundled runtime snapshots and on-demand downloads from
 * `brahmkshatriya/echo` orphan `rt-*` tags via jsDelivr / GitHub Raw), plus cold-compile status notices surfaced to
 * the UI.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ExtensionWasmHost(
    private val storage: KmpStorage,
    private val dispatcher: CoroutineDispatcher,
    private val uiDispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val wasmRuntimeLoader: (suspend () -> NanoWasmRuntime)?,
    private val platformWasmLoaderFactory: (() -> EchoWasmExtensionLoader?)? = ::createPlatformWasmExtensionLoader,
    private val resolveDefaultWebViewRequester: () -> String,
    private val onRunWebView: suspend (extensionId: String, task: WebViewTask) -> WebViewResult,
    private val onShowMessage: suspend (extensionId: String, text: String, actionLabel: String?) -> Boolean,
    private val onEmitEvent: suspend (extensionId: String, event: ExtensionEvent) -> Unit,
    private val accountsProvider: (extensionId: String) -> EchoAccounts,
    private val networkStateProvider: () -> NetworkState = { NetworkState.Unmetered },
    private val inProcessDriverProvider: (extensionId: String) -> EchoNativeDriverHost? = { null },
    private val folderPickerProvider: () -> (suspend (extensionId: String, title: String?, initialPath: String?) -> String?)? = { null },
    private val cliSessionProvider: (extensionId: String) -> EchoCliSession = { NonInteractiveEchoCliSession },
    private val remoteExtensionCatalog: EchoRemoteExtensionCatalog? = null,
    private val onGuestSettingChanged: (suspend (extensionId: String, key: String, encodedValue: String?) -> Unit)? = null,
) {
    private data class RuntimeSlot(
        val key: String,
        val manager: WasmExtensionManager,
        val platformLoader: EchoWasmExtensionLoader?,
        val runtime: NanoWasmRuntime?,
    )

    private val runtimeRepository = EchoRuntimeRepository(
        storage = storage,
        bundledSourceProvider = ::defaultBundledRuntimeSource,
    )
    private val slots = linkedMapOf<String, RuntimeSlot>()
    private val extensionSlots = hashMapOf<String, String>()
    private var wasmRuntimeWarmedInSession = false
    private val managerLock = Mutex()
    private val inFlightLoads = AtomicInt(0)
    @Volatile
    private var lastWarmedMark: TimeMark? = null

    var compileStatus by mutableStateOf(WasmRuntimeCompileStatus.Idle)
        private set

    var compilingExtensionName by mutableStateOf<String?>(null)
        private set

    fun applyRemoteMirrorState(
        compileStatus: WasmRuntimeCompileStatus,
        compilingExtensionName: String?,
    ) {
        this.compileStatus = compileStatus
        this.compilingExtensionName = compilingExtensionName
    }

    fun acknowledgeCompileCompleted() {
        if (compileStatus == WasmRuntimeCompileStatus.Completed) {
            compileStatus = WasmRuntimeCompileStatus.Idle
        }
    }

    suspend fun loadEntry(
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
        permissionPolicy: EchoExtensionPermissionPolicy,
        existingDriverHost: EchoNativeDriverHost? = null,
    ): WasmEchoExtensionHandle {
        inFlightLoads.addAndFetch(1).let { }
        try {
            val [pack, showedDownloadNotice] = resolveRuntimePackForLoad(archive, entry)
            if (pack?.isBundled == true) {
                scheduleBundledRuntimeSnapshot()
            }
            val loaded = withWasmColdCompileNotice(
                extensionName = entry.name,
                alreadyShowingNotice = showedDownloadNotice,
            ) {
                val slot = managerLock.withLock { ensureRuntimeSlotLocked(pack) }
                val instance = slot.manager.loadPackage(
                    archive = archive,
                    enabledIds = setOf(entry.id),
                    startImmediately = false,
                    permissionPolicies = mapOf(entry.id to permissionPolicy),
                    existingDriverHosts = existingDriverHost?.let { mapOf(entry.id to it) }.orEmpty(),
                ).firstOrNull() ?: error("Extension '${entry.id}' did not instantiate")
                managerLock.withLock {
                    extensionSlots[entry.id] = slot.key
                }
                instance
            }
            return WasmEchoExtensionHandle(
                delegate = loaded,
                onFeedInvalidated = { event -> onEmitEvent(entry.id, event) },
            )
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            throw formatFriendlyWasmLoadError(entry.name, error)
        } finally {
            inFlightLoads.addAndFetch(-1).let { }
        }
    }

    private suspend fun resolveRuntimePackForLoad(
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
    ): Pair<ResolvedEchoRuntimePack?, Boolean> {
        if (wasmRuntimeLoader != null) return null to false
        var showedDownloadNotice = false
        val pack = try {
            runtimeRepository.resolveRuntimePack(archive.manifest.runtimeId) {
                showedDownloadNotice = true
                withContext(uiDispatcher) {
                    compilingExtensionName = entry.name.takeIf(String::isNotBlank)
                    compileStatus = WasmRuntimeCompileStatus.DownloadingRuntime
                }
            }
        } catch (e: Throwable) {
            if (showedDownloadNotice) {
                clearDownloadNotice()
            }
            throw e
        }
        return pack to showedDownloadNotice
    }

    private suspend fun clearDownloadNotice() {
        withContext(NonCancellable + uiDispatcher) {
            compilingExtensionName = null
            if (compileStatus == WasmRuntimeCompileStatus.DownloadingRuntime) {
                compileStatus = WasmRuntimeCompileStatus.Idle
            }
        }
    }

    private fun formatFriendlyWasmLoadError(extensionName: String, error: Throwable): Throwable {
        val raw = error.message.orEmpty()
        if ("unknown import:" in raw && "dev.brahmkshatriya.echo:lib" in raw) {
            return IllegalStateException(
                "Extension '$extensionName' was built for an incompatible Echo SDK version. " +
                    "Update or rebuild it ($raw)",
                error,
            )
        }
        return error
    }

    suspend fun updatePermissionPolicy(
        extensionId: String,
        policy: EchoExtensionPermissionPolicy,
    ): Boolean {
        val targets = managerLock.withLock {
            val mapped = extensionSlots[extensionId]?.let { slots[it] }
            if (mapped != null) listOf(mapped.manager) else slots.values.map { it.manager }
        }
        var needsReload = false
        for (manager in targets) {
            if (manager.updatePermissionPolicy(extensionId, policy)) {
                needsReload = true
            }
        }
        return needsReload
    }

    suspend fun unload(id: String) {
        val targets = managerLock.withLock {
            val mappedKey = extensionSlots.remove(id)
            val mapped = mappedKey?.let { slots[it] }
            if (mapped != null) listOf(mapped.manager) else slots.values.map { it.manager }
        }
        for (manager in targets) {
            manager.unload(id)
        }
    }

    suspend fun pruneUnusedRuntimes(referencedRuntimeIds: Set<String>): Int =
        runtimeRepository.pruneUnusedRuntimes(referencedRuntimeIds)

    suspend fun warmUp() {
        inFlightLoads.addAndFetch(1).let { }
        try {
            if (wasmRuntimeLoader == null) {
                scheduleBundledRuntimeSnapshot()
            }
            val loader = managerLock.withLock {
                ensureRuntimeSlotLocked(pack = null).platformLoader
            }
            (loader as? WarmableWasmExtensionLoader)?.warmUp()
            lastWarmedMark = TimeSource.Monotonic.markNow()
        } finally {
            inFlightLoads.addAndFetch(-1).let { }
        }
    }

    suspend fun closeZygoteIfIdle(): Boolean {
        if (inFlightLoads.load() > 0) return false
        val warmed = lastWarmedMark
        val bundledInGracePeriod = warmed != null && warmed.elapsedNow() < ZYGOTE_WARMUP_GRACE_PERIOD
        val detached = managerLock.withLock {
            if (inFlightLoads.load() > 0) return@withLock emptyList()
            val idleKeys = slots.entries
                .filter { [key, slot] ->
                    if (key == BUNDLED_RUNTIME_SLOT_KEY && bundledInGracePeriod) return@filter false
                    slot.manager.activeExtensions().isEmpty()
                }
                .map { it.key }
            if (idleKeys.isEmpty()) return@withLock emptyList()
            idleKeys.mapNotNull { key ->
                if (key == BUNDLED_RUNTIME_SLOT_KEY) {
                    lastWarmedMark = null
                }
                slots.remove(key)
            }
        }
        if (detached.isEmpty()) return false
        for (slot in detached) {
            runCatchingNonCancellation { slot.manager.closeAsync() }
            runCatchingNonCancellation { (slot.platformLoader as? AutoCloseable)?.close() }
        }
        return true
    }

    internal data class DetachedWasmHost(
        val managers: List<WasmExtensionManager>,
        val platformLoaders: List<EchoWasmExtensionLoader>,
    )

    fun detachForClose(): DetachedWasmHost {
        val currentSlots = slots.values.toList()
        slots.clear()
        extensionSlots.clear()
        return DetachedWasmHost(
            managers = currentSlots.map { it.manager },
            platformLoaders = currentSlots.mapNotNull { it.platformLoader },
        )
    }

    private fun scheduleBundledRuntimeSnapshot() {
        scope.launch(dispatcher) {
            runCatchingNonCancellation {
                runtimeRepository.snapshotBundledRuntimeToStorage()
            }
        }
    }

    private suspend fun ensureRuntimeSlotLocked(pack: ResolvedEchoRuntimePack?): RuntimeSlot {
        val isBundled = wasmRuntimeLoader != null || pack == null || pack.isBundled
        val slotKey = if (isBundled) {
            BUNDLED_RUNTIME_SLOT_KEY
        } else {
            pack.runtimeId ?: BUNDLED_RUNTIME_SLOT_KEY
        }
        val existing = slots[slotKey]
        if (existing != null) {
            val loaderUsable = (existing.platformLoader as? UsableWasmExtensionLoader)?.isUsable() ?: true
            if (loaderUsable) return existing
            slots.remove(slotKey)
            try {
                (existing.platformLoader as? AutoCloseable)?.close()
            } catch (_: Throwable) {
            }
        }

        val createdPlatformLoader = when {
            wasmRuntimeLoader != null -> null
            isBundled -> platformWasmLoaderFactory?.invoke()
            platformWasmLoaderFactory != null -> createPlatformWasmExtensionLoaderForDir(pack.onDiskDirectory)
            else -> null
        }
        val runtime = if (createdPlatformLoader != null) {
            null
        } else {
            loadRuntimeForSlot(isBundled = isBundled, pack = pack)
        }
        val wasmLogger = NanoWasmExtensionLogger { event ->
            val level = when (event.level) {
                NanoWasmExtensionLogEvent.Level.Debug -> EchoLogLevel.Debug
                NanoWasmExtensionLogEvent.Level.Info -> EchoLogLevel.Info
                NanoWasmExtensionLogEvent.Level.Warning -> EchoLogLevel.Warn
                NanoWasmExtensionLogEvent.Level.Error -> EchoLogLevel.Error
            }
            if (level != EchoLogLevel.Debug) {
                val prefix = event.extensionId?.let { "[$it] " }.orEmpty()
                echoPlatformLog(level, "EchoWasm", "$prefix${event.message}", event.throwable)
            }
        }
        val config: EchoWasmHostConfig = createPersistentEchoHostConfig(
            storage = storage,
            runtime = runtime,
            webViewRunner = { task ->
                onRunWebView(resolveDefaultWebViewRequester(), task)
            },
            extensionWebViewRunner = { extId, task ->
                onRunWebView(extId, task)
            },
            messageSink = { extId, text, actionLabel ->
                onShowMessage(extId, text, actionLabel)
            },
            eventSink = { extId, event ->
                onEmitEvent(extId, event)
            },
            accountsProvider = accountsProvider,
            networkStateProvider = networkStateProvider,
            logger = wasmLogger,
            wasmExtensionLoader = createdPlatformLoader,
            driverHostFactory = { archive, entry ->
                inProcessDriverProvider(entry.id) ?: createPlatformNativeDriverHost(archive, entry)
            },
            folderPickerProvider = folderPickerProvider,
            cliSessionProvider = cliSessionProvider,
            remoteExtensionCatalog = remoteExtensionCatalog,
            onGuestSettingChanged = onGuestSettingChanged,
        )
        val manager = WasmExtensionManager(config)
        return RuntimeSlot(
            key = slotKey,
            manager = manager,
            platformLoader = createdPlatformLoader,
            runtime = runtime,
        ).also { slots[slotKey] = it }
    }

    private suspend fun loadRuntimeForSlot(
        isBundled: Boolean,
        pack: ResolvedEchoRuntimePack?,
    ): NanoWasmRuntime {
        wasmRuntimeLoader?.let { return it() }
        if (!isBundled && pack != null) {
            return withContext(dispatcher) { pack.loadRuntime() }
        }
        return withContext(dispatcher) {
            loadDefaultBundledWasmRuntime()
        }
    }

    private suspend fun <T> withWasmColdCompileNotice(
        extensionName: String?,
        alreadyShowingNotice: Boolean = false,
        block: suspend () -> T,
    ): T {
        val targetStatus = if (wasmRuntimeWarmedInSession) {
            WasmRuntimeCompileStatus.CompilingExtension
        } else {
            WasmRuntimeCompileStatus.CompilingRuntime
        }
        if (alreadyShowingNotice) {
            withContext(uiDispatcher) {
                compilingExtensionName = extensionName?.takeIf(String::isNotBlank)
                compileStatus = targetStatus
            }
        }
        val noticeJob = if (alreadyShowingNotice) {
            null
        } else {
            scope.launch(uiDispatcher) {
                delay(COLD_COMPILE_NOTICE_DELAY)
                compilingExtensionName = extensionName?.takeIf(String::isNotBlank)
                compileStatus = targetStatus
            }
        }
        return try {
            val result = block()
            noticeJob?.cancelAndJoin()
            wasmRuntimeWarmedInSession = true
            withContext(uiDispatcher) {
                compilingExtensionName = null
                if (compileStatus.isCompiling) {
                    compileStatus = WasmRuntimeCompileStatus.Completed
                }
            }
            result
        } catch (e: Throwable) {
            withContext(NonCancellable) {
                noticeJob?.cancelAndJoin()
            }
            withContext(NonCancellable + uiDispatcher) {
                compilingExtensionName = null
                if (compileStatus.isCompiling) {
                    compileStatus = WasmRuntimeCompileStatus.Idle
                }
            }
            throw e
        }
    }
}

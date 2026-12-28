package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.errors.recordExtensionLoadFailure
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.host.AbiCompatibilityResult
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoPackageArchive
import dev.brahmkshatriya.echo.host.EchoPackageReader
import dev.brahmkshatriya.echo.host.KmpStorageEchoSettingsStore
import dev.brahmkshatriya.echo.host.NativeExtensionLoader
import dev.brahmkshatriya.echo.host.NativeExtensionManager
import dev.brahmkshatriya.echo.host.checkAbiCompatibility
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds

internal const val PACKAGE_FILES_SCOPE: String = "installed-packages"
private const val MAX_CACHED_ASSET_BYTES: Int = 512 * 1024

/**
 * Instantiates, loads, reloads, starts, and unloads built-in, Wasm, and native extension runtimes
 * along with their cached package archives and assets.
 */
internal class ExtensionPackageLoader(
    private val component: ExtensionComponent,
    private val registryStore: ExtensionRegistryStore,
    private val settingsStore: KmpStorageEchoSettingsStore,
    private val nativeHost: ExtensionNativeHostFactory,
    private val wasmHost: ExtensionWasmHost,
    private val builtInExtensions: List<BuiltInExtensionRegistration>,
    nativeLoader: NativeExtensionLoader?,
) {
    private data class BuiltInLoadResult(
        val handle: EchoExtensionHandle,
        val artifacts: NativeExtensionArtifacts?,
    )

    val packageFiles = component.storage.scopedFiles(PACKAGE_FILES_SCOPE)
    val nativeManager = NativeExtensionManager(loader = nativeLoader)

    val builtInMap = linkedMapOf<String, BuiltInExtensionRegistration>()
    val systemPackageOrigins = linkedMapOf<String, String>()
    private val mutableAssetCaches = linkedMapOf<String, Map<String, ByteArray>>()
    @Volatile
    private var assetCacheSnapshot: Map<String, Map<String, ByteArray>> = emptyMap()
    val startupJobs = linkedMapOf<String, Job>()

    fun readCachedAsset(packageId: String, path: String?): ByteArray? {
        if (path.isNullOrBlank()) return null
        val clean = path.replace('\\', '/').trimStart('/')
        val map = assetCacheSnapshot[packageId] ?: return null
        return map[clean] ?: map["assets/$clean"]
    }

    fun registerSystemPackageOriginLocked(packageId: String, originId: String) {
        systemPackageOrigins[packageId] = originId
    }

    fun removeSystemPackageOriginLocked(packageId: String, clearAssets: Boolean) {
        systemPackageOrigins.remove(packageId)
        if (clearAssets) {
            removeAssetCacheLocked(packageId)
        }
    }

    fun removeAssetCacheIfUnusedLocked(packageId: String) {
        if (packageId !in systemPackageOrigins) {
            removeAssetCacheLocked(packageId)
        }
    }

    private fun updateAssetCacheLocked(packageId: String, assets: Map<String, ByteArray>) {
        if (assets.isEmpty()) {
            mutableAssetCaches.remove(packageId)
        } else {
            mutableAssetCaches[packageId] = assets
        }
        assetCacheSnapshot = mutableAssetCaches.toMap()
    }

    private fun removeAssetCacheLocked(packageId: String) {
        if (mutableAssetCaches.remove(packageId) != null) {
            assetCacheSnapshot = mutableAssetCaches.toMap()
        }
    }

    private fun extractLightweightAssets(archive: EchoPackageArchive): Map<String, ByteArray> {
        val iconPaths = archive.manifest.extensions
            .mapNotNull { it.icon?.replace('\\', '/')?.trimStart('/') }
            .toSet()
        return buildMap {
            for ([rawKey, bytes] in archive.entries) {
                val clean = rawKey.replace('\\', '/').trimStart('/')
                if (isBinaryCodeEntry(clean)) continue
                val isIcon = clean in iconPaths || clean.removePrefix("assets/") in iconPaths
                if (isIcon || bytes.size <= MAX_CACHED_ASSET_BYTES) {
                    put(clean, bytes)
                }
            }
        }
    }

    private fun isBinaryCodeEntry(cleanPath: String): Boolean {
        val lower = cleanPath.lowercase()
        return lower == "manifest.json" ||
            lower.endsWith(".wasm") ||
            lower.endsWith(".so") ||
            lower.endsWith(".dylib") ||
            lower.endsWith(".dll") ||
            lower.endsWith(".jar") ||
            lower.endsWith(".dex") ||
            lower.endsWith(".apk")
    }

    fun defaultFormatForManifest(manifest: EchoManifest): EchoPackageFormat? =
        if (manifest.runtime == EchoRuntimeKind.Wasm) EchoPackageFormat.Wasm else null

    suspend fun registerBuiltInLocked(onlyId: String? = null) {
        for (reg in builtInExtensions) {
            val manifest = reg.manifest
            val entry = reg.entry
            if (onlyId != null && entry.id != onlyId) continue
            builtInMap[entry.id] = reg
            val enabled = !reg.canDisable || entry.id !in component.disabledExtensionIds
            val accountsState = registryStore.readAccounts(entry.id)
            val savedSettings = settingsStore.getAll(entry.id)
            var state: ExtensionLoadState = if (enabled) ExtensionLoadState.Unloaded else ExtensionLoadState.Disabled
            var handle: EchoExtensionHandle? = null
            var capturedArtifacts: NativeExtensionArtifacts? = null
            var caps = reg.capabilities
            var schema = reg.settingsSchema
            var auth = emptyList<AuthMethodSpec>()
            var customActions = emptyList<CustomActionSpec>()

            if (enabled && (reg.nativeDefinition != null || reg.runtimeFactory != null || reg.bundle != null)) {
                runCatchingNonCancellation {
                    instantiateBuiltInRuntimeLocked(reg, savedSettings)
                }.onSuccess { loaded ->
                    handle = loaded.handle
                    capturedArtifacts = loaded.artifacts
                    caps = caps + loaded.handle.capabilities + loaded.artifacts?.nativeCapabilities.orEmpty()
                    schema = loaded.handle.settingsSchema
                    auth = loaded.handle.authMethods
                    customActions = loaded.handle.customActions
                    state = ExtensionLoadState.Loaded
                    nativeHost.startEventStreamIfSupported(entry.id, loaded.handle)
                }.onFailure { err ->
                    val message = err.message ?: "Failed to initialize built-in extension"
                    val details = err.stackTraceToString()
                    component.recordExtensionLoadFailure(
                        extensionId = entry.id,
                        extensionName = entry.name,
                        extensionVersion = manifest.version,
                        message = message,
                        details = details,
                        error = err,
                    )
                    state = ExtensionLoadState.Error(
                        message = message,
                        details = details,
                    )
                }
            } else if (enabled) {
                state = ExtensionLoadState.Loaded
            }

            val iconBytes = component.extensionMap[entry.id]?.iconBytes ?: reg.iconLoader?.let { loader ->
                runCatchingNonCancellation { loader() }.getOrNull()
            }

            component.extensionMap[entry.id] = buildManagedExtension(
                entry = entry,
                manifest = manifest,
                source = ExtensionInstallSource.BuiltIn,
                format = null,
                sourceLocation = "app://builtin/${manifest.packageId}",
                iconBytes = iconBytes,
                capabilities = caps,
                settingsSchema = schema,
                authMethods = auth,
                customActions = customActions,
                state = state,
                enabled = enabled,
                canDisable = reg.canDisable,
                canUninstall = false,
                accountsState = accountsState,
                handle = handle,
                nativeArtifacts = capturedArtifacts,
                settingsValues = savedSettings,
            )
        }
    }

    suspend fun loadArchiveEntriesLocked(
        archive: EchoPackageArchive,
        source: ExtensionInstallSource,
        format: EchoPackageFormat?,
        sourceLocation: String?,
        canUninstall: Boolean,
        onlyExtensionId: String? = null,
    ): List<ManagedExtension> {
        val manifest = archive.manifest
        updateAssetCacheLocked(manifest.packageId, extractLightweightAssets(archive))
        val compat = checkAbiCompatibility(manifest)
        val created = mutableListOf<ManagedExtension>()

        for (entry in manifest.extensions) {
            if (onlyExtensionId != null && entry.id != onlyExtensionId) continue
            created += loadSingleArchiveEntryLocked(
                archive = archive,
                entry = entry,
                source = source,
                format = format,
                sourceLocation = sourceLocation,
                canUninstall = canUninstall,
                compat = compat,
            )
        }
        return created
    }

    suspend fun setExtensionEnabled(extensionId: String, enabled: Boolean): Result<Unit> =
        component.runLockedCatching {
            val current = component.extensionMap[extensionId] ?: error("Unknown extension '$extensionId'")
            if (!enabled && !current.canDisable) {
                error("'${current.name}' is required by the host and cannot be disabled")
            }
            if (enabled) {
                component.disabledExtensionIds.remove(extensionId)
            } else {
                component.disabledExtensionIds.add(extensionId)
            }
            registryStore.persistDisabledIds(component.disabledExtensionIds)

            if (!enabled) {
                unloadSingleExtensionLocked(extensionId, current.runtime)
                component.extensionMap[extensionId] = current.copy(
                    enabled = false,
                    state = ExtensionLoadState.Disabled,
                    handle = null,
                    nativeArtifacts = null,
                )
            } else {
                reloadExtensionWithErrorStateLocked(current, clearHandleFirst = false)
            }
            component.ensureValidContentSelectionLocked()
            component.publishStateLocked()
        }

    suspend fun reloadExtension(extensionId: String): Result<Unit> =
        component.runLockedCatching(errorFallback = "Failed to reload extension '$extensionId'") {
            val current = component.extensionMap[extensionId] ?: error("Unknown extension '$extensionId'")
            if (!current.enabled) {
                component.disabledExtensionIds.remove(extensionId)
                registryStore.persistDisabledIds(component.disabledExtensionIds)
            }
            unloadSingleExtensionLocked(extensionId, current.runtime)
            reloadExtensionWithErrorStateLocked(current, clearHandleFirst = true)
            component.ensureValidContentSelectionLocked()
            component.publishStateLocked()
        }

    suspend fun reloadSingleExtensionLocked(ext: ManagedExtension) {
        if (ext.source == ExtensionInstallSource.BuiltIn) {
            registerBuiltInLocked(onlyId = ext.id)
            return
        }
        val archive = resolveReloadArchiveLocked(ext)
        if (archive != null) {
            loadArchiveEntriesLocked(
                archive = archive,
                source = ext.source,
                format = ext.format,
                sourceLocation = ext.sourceLocation,
                canUninstall = ext.canUninstall,
                onlyExtensionId = ext.id,
            )
        } else {
            component.extensionMap[ext.id] = ext.copy(
                enabled = true,
                state = ExtensionLoadState.Error("Archive for '${ext.packageId}' is unavailable for reload"),
            )
        }
    }

    suspend fun reloadExtensionWithErrorStateLocked(
        current: ManagedExtension,
        clearHandleFirst: Boolean,
    ) {
        component.extensionMap[current.id] = current.copy(
            enabled = true,
            state = ExtensionLoadState.Loading,
            handle = if (clearHandleFirst) null else current.handle,
        )
        component.publishStateLocked()
        try {
            reloadSingleExtensionLocked(current)
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            val message = err.message ?: "Failed to load extension"
            val details = err.stackTraceToString()
            component.recordExtensionLoadFailure(
                extensionId = current.id,
                extensionName = current.name,
                extensionVersion = current.version,
                message = message,
                details = details,
                error = err,
            )
            val latest = component.extensionMap[current.id]
            if (latest?.state is ExtensionLoadState.Loading) {
                component.extensionMap[current.id] = latest.copy(
                    enabled = true,
                    state = ExtensionLoadState.Error(
                        message = message,
                        details = details,
                    ),
                    handle = null,
                )
                component.publishStateLocked()
            }
            throw err
        }
    }

    suspend fun unloadPackageEntriesLocked(packageId: String) {
        val matching = component.extensionMap.values.filter { it.packageId == packageId }
        matching.forEach { entry ->
            unloadSingleExtensionLocked(entry.id, entry.runtime)
        }
    }

    suspend fun unloadSingleExtensionLocked(id: String, runtime: EchoRuntimeKind) {
        val existingHandle = component.extensionMap[id]?.handle
        component.clearActiveSelectionIfMatchingLocked(existingHandle)
        startupJobs.remove(id)?.cancel()
        nativeHost.cancelEventStream(id)
        nativeHost.cancelWebViews(id)
        component.cancelAccountSync(id)
        when (runtime) {
            EchoRuntimeKind.Wasm -> wasmHost.unload(id)
            EchoRuntimeKind.Native -> {
                nativeManager.unload(id)
                nativeHost.closeHttpClient(id)
            }
        }
    }

    suspend fun awaitPendingStartupJobsLocked() {
        val jobs = startupJobs.values.filter { it.isActive }
        if (jobs.isEmpty()) return
        withTimeoutOrNull(1_500.milliseconds) {
            jobs.joinAll()
        }
    }

    fun removePackageCachesLocked(packageId: String) {
        removeAssetCacheLocked(packageId)
    }

    fun cancelStartupJobsSync() {
        startupJobs.values.forEach { it.cancel() }
        startupJobs.clear()
    }

    fun buildManagedExtension(
        entry: EchoExtensionEntry,
        manifest: EchoManifest,
        packageIdOverride: String = manifest.packageId,
        source: ExtensionInstallSource,
        format: EchoPackageFormat?,
        sourceLocation: String?,
        iconBytes: ByteArray? = null,
        capabilities: Set<Capability> = emptySet(),
        settingsSchema: List<SettingSchemaItem> = emptyList(),
        authMethods: List<AuthMethodSpec> = emptyList(),
        customActions: List<CustomActionSpec> = emptyList(),
        state: ExtensionLoadState,
        enabled: Boolean,
        canDisable: Boolean = true,
        canUninstall: Boolean,
        accountsState: PersistedExtensionAccounts,
        handle: EchoExtensionHandle? = null,
        nativeArtifacts: NativeExtensionArtifacts? = null,
        settingsValues: Map<String, String>,
    ): ManagedExtension = ManagedExtension(
        id = entry.id,
        packageId = packageIdOverride,
        name = entry.name,
        description = entry.description,
        version = manifest.version,
        versionCode = manifest.versionCode,
        runtime = manifest.runtime,
        source = source,
        format = format,
        sourceLocation = sourceLocation,
        iconBytes = iconBytes,
        iconPath = entry.icon,
        manifest = manifest,
        entry = entry,
        capabilities = capabilities,
        settingsSchema = settingsSchema,
        authMethods = authMethods,
        customActions = customActions,
        state = state,
        enabled = enabled,
        canDisable = canDisable,
        canUninstall = canUninstall,
        accounts = accountsState.accounts,
        activeAccountId = accountsState.activeAccountId,
        handle = handle,
        nativeArtifacts = nativeArtifacts,
        settingsValues = settingsValues,
    )

    private suspend fun instantiateBuiltInRuntimeLocked(
        reg: BuiltInExtensionRegistration,
        savedSettings: Map<String, String>,
    ): BuiltInLoadResult {
        var capturedArtifacts: NativeExtensionArtifacts? = null
        val instance = when {
            reg.nativeDefinition != null -> nativeManager.loadRuntime(
                manifest = reg.manifest,
                entry = reg.entry,
                servicesFactory = { info -> nativeHost.createNativeHostServices(info, savedSettings) },
                runtimeFactory = { services ->
                    val [runtime, artifacts] = reg.nativeDefinition.instantiate(
                        services = services,
                        host = nativeHost.createNativeHostContext(reg.entry.id),
                    )
                    capturedArtifacts = artifacts
                    runtime
                },
                startImmediately = true,
            )
            reg.runtimeFactory != null -> nativeManager.loadRuntime(
                manifest = reg.manifest,
                entry = reg.entry,
                servicesFactory = { info -> nativeHost.createNativeHostServices(info, savedSettings) },
                runtimeFactory = reg.runtimeFactory,
                startImmediately = true,
            )
            else -> nativeManager.loadBundle(
                manifest = reg.manifest,
                bundle = requireNotNull(reg.bundle),
                servicesFactory = { info -> nativeHost.createNativeHostServices(info, savedSettings) },
                enabledIds = setOf(reg.entry.id),
                startImmediately = true,
            ).firstOrNull() ?: error("Built-in extension '${reg.entry.id}' missing from bundle")
        }
        return BuiltInLoadResult(
            handle = NativeEchoExtensionHandle(
                delegate = instance,
                onDeselectedHooks = capturedArtifacts?.onDeselectedHooks.orEmpty(),
                onFeedInvalidated = { event -> nativeHost.emitExtensionEvent(reg.entry.id, event) },
            ),
            artifacts = capturedArtifacts,
        )
    }

    private suspend fun loadSingleArchiveEntryLocked(
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
        source: ExtensionInstallSource,
        format: EchoPackageFormat?,
        sourceLocation: String?,
        canUninstall: Boolean,
        compat: AbiCompatibilityResult,
    ): ManagedExtension {
        val manifest = archive.manifest
        val enabled = entry.id !in component.disabledExtensionIds
        val accountsState = registryStore.readAccounts(entry.id)
        val savedSettings = settingsStore.getAll(entry.id)
        val iconBytes = entry.icon?.let { archive.readAsset(it) }

        if (!enabled) {
            val disabledModel = buildManagedExtension(
                entry = entry,
                manifest = manifest,
                source = source,
                format = format,
                sourceLocation = sourceLocation,
                iconBytes = iconBytes,
                state = ExtensionLoadState.Disabled,
                enabled = false,
                canUninstall = canUninstall,
                accountsState = accountsState,
                settingsValues = savedSettings,
            )
            component.extensionMap[entry.id] = disabledModel
            return disabledModel
        }

        if (compat is AbiCompatibilityResult.Incompatible) {
            val incompatibleModel = buildManagedExtension(
                entry = entry,
                manifest = manifest,
                source = source,
                format = format,
                sourceLocation = sourceLocation,
                iconBytes = iconBytes,
                state = ExtensionLoadState.Error(compat.message, abiIncompatible = true),
                enabled = true,
                canUninstall = canUninstall,
                accountsState = accountsState,
                settingsValues = savedSettings,
            )
            component.extensionMap[entry.id] = incompatibleModel
            return incompatibleModel
        }

        val loadedResult = instantiateSingleArchiveEntry(
            archive = archive,
            entry = entry,
            permissionPolicy = component.permissionPolicies[entry.id] ?: EchoExtensionPermissionPolicy.Default,
        )
        val model = loadedResult.fold(
            onSuccess = { handle ->
                buildManagedExtension(
                    entry = entry,
                    manifest = manifest,
                    source = source,
                    format = format,
                    sourceLocation = sourceLocation,
                    iconBytes = iconBytes,
                    capabilities = handle.capabilities,
                    settingsSchema = handle.settingsSchema,
                    authMethods = handle.authMethods,
                    customActions = handle.customActions,
                    state = ExtensionLoadState.Loaded,
                    enabled = true,
                    canUninstall = canUninstall,
                    accountsState = accountsState,
                    handle = handle,
                    settingsValues = savedSettings,
                )
            },
            onFailure = { error ->
                val message = error.message ?: "Failed to load extension"
                val details = error.stackTraceToString()
                echoPlatformLog(
                    EchoLogLevel.Warn,
                    "EchoExt",
                    "Extension '${entry.id}' load failed: ${error.message}",
                    error,
                )
                component.recordExtensionLoadFailure(
                    extensionId = entry.id,
                    extensionName = entry.name,
                    extensionVersion = manifest.version,
                    message = message,
                    details = details,
                    error = error,
                )
                buildManagedExtension(
                    entry = entry,
                    manifest = manifest,
                    source = source,
                    format = format,
                    sourceLocation = sourceLocation,
                    iconBytes = iconBytes,
                    state = ExtensionLoadState.Error(
                        message = message,
                        details = details,
                    ),
                    enabled = true,
                    canUninstall = canUninstall,
                    accountsState = accountsState,
                    settingsValues = savedSettings,
                )
            },
        )
        component.extensionMap[entry.id] = model
        model.handle?.let { handle ->
            scheduleExtensionStartupLocked(entry.id, entry.name, handle, accountsState)
        }
        return model
    }

    private suspend fun resolveReloadArchiveLocked(ext: ManagedExtension): EchoPackageArchive? = when (ext.source) {
        ExtensionInstallSource.SystemInstalled -> reloadSystemArchiveLocked(ext)
        ExtensionInstallSource.File -> {
            val record = component.installedFileRecords[ext.packageId]
            val bytes = record?.let { packageFiles.readBytes(KmpStorageArea.Persistent, it.fileName) }
            bytes?.let { EchoPackageReader.read(it, verifyChecksums = true) }
        }
        ExtensionInstallSource.BuiltIn -> null
    }

    private suspend fun reloadSystemArchiveLocked(ext: ManagedExtension): EchoPackageArchive? {
        val originId = systemPackageOrigins[ext.packageId]
        val discovered = discoverSystemExtensionPackages()
        val match = discovered.firstOrNull { item ->
            item.archiveBytes != null &&
                ((originId != null && item.originId == originId) ||
                    (ext.sourceLocation != null && item.displayLocation == ext.sourceLocation))
        }
        val bytes = match?.archiveBytes ?: return null
        return EchoPackageReader.read(bytes, verifyChecksums = true)
    }

    private suspend fun instantiateSingleArchiveEntry(
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
        permissionPolicy: EchoExtensionPermissionPolicy = EchoExtensionPermissionPolicy.Default,
    ): Result<EchoExtensionHandle> = runCatchingNonCancellation {
        when (archive.manifest.runtime) {
            EchoRuntimeKind.Wasm -> wasmHost.loadEntry(archive, entry, permissionPolicy)
            EchoRuntimeKind.Native -> {
                val preloadedSettings = settingsStore.getAll(entry.id)
                val loaded = nativeManager.loadPackage(
                    archive = archive,
                    servicesFactory = { info -> nativeHost.createNativeHostServices(info, preloadedSettings) },
                    enabledIds = setOf(entry.id),
                    startImmediately = false,
                ).firstOrNull() ?: error("Native extension '${entry.id}' did not instantiate")
                NativeEchoExtensionHandle(
                    delegate = loaded,
                    onFeedInvalidated = { event -> nativeHost.emitExtensionEvent(entry.id, event) },
                )
            }
        }
    }

    private fun scheduleExtensionStartupLocked(
        extensionId: String,
        extensionName: String,
        handle: EchoExtensionHandle,
        accountsState: PersistedExtensionAccounts,
    ) {
        startupJobs.remove(extensionId)?.cancel()
        val initialActiveAccount = accountsState.activeAccountId?.let { id ->
            accountsState.accounts.firstOrNull { it.id == id }
        }
        startupJobs[extensionId] = component.scope.launch(component.dispatcher) {
            runExtensionStartup(extensionId, extensionName, handle, initialActiveAccount)
        }
    }

    private suspend fun runExtensionStartup(
        extensionId: String,
        extensionName: String,
        handle: EchoExtensionHandle,
        initialActiveAccount: Account?,
    ) {
        val startEpoch = component.currentAccountSyncEpoch(extensionId)
        runCatchingNonCancellation {
            handle.start()
            nativeHost.startEventStreamIfSupported(extensionId, handle)
            val unchanged = component.currentAccountSyncEpoch(extensionId) == startEpoch
            if (!unchanged || initialActiveAccount == null) return@runCatchingNonCancellation
            handle.notifyAccountChanged(initialActiveAccount)
            if (component.currentAccountSyncEpoch(extensionId) == startEpoch) {
                nativeHost.emitExtensionEvent(
                    extensionId = extensionId,
                    event = ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All),
                )
            }
        }.onFailure { err ->
            echoPlatformLog(EchoLogLevel.Warn, "EchoExt", "Startup failed for '$extensionId': ${err.message}", err)
            val extVersion = component.getExtensionSnapshot(extensionId)?.version
            component.recordExtensionLoadFailure(
                extensionId = extensionId,
                extensionName = extensionName,
                extensionVersion = extVersion,
                message = err.message ?: "Failed to initialize '$extensionName'",
                details = err.stackTraceToString(),
                error = err,
            )
            val isStillActiveHandle = withContext(component.uiDispatcher) {
                component.get(extensionId)?.handle === handle
            }
            if (isStillActiveHandle) {
                component.setLastErrorOnUi(err.message ?: "Failed to initialize '$extensionName'")
            }
        }
    }
}

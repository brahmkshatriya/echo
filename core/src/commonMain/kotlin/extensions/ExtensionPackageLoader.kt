package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.errors.recordExtensionLoadFailure
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.app.platform.readLocalDiskBytesOrNull
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoNativeDriverHost
import dev.brahmkshatriya.echo.host.EchoPackageArchive
import dev.brahmkshatriya.echo.host.EchoPackageReader
import dev.brahmkshatriya.echo.host.KmpStorageEchoSettingsStore
import dev.brahmkshatriya.echo.host.sha256Hex
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

internal const val PACKAGE_FILES_SCOPE: String = "installed-packages"
internal const val WASM_CACHE_SCOPE: String = "wasm"
internal const val EXT_ASSET_CACHE_SCOPE: String = "ext-assets-cache"
private const val MAX_CACHED_ASSET_BYTES: Int = 512 * 1024

/**
 * Instantiates, loads, reloads, starts, and unloads built-in and externally installed `.ewasm`
 * extension runtimes along with their cached package archives and assets.
 */
internal class ExtensionPackageLoader(
    private val component: ExtensionComponent,
    private val registryStore: ExtensionRegistryStore,
    private val settingsStore: KmpStorageEchoSettingsStore,
    private val hostCoordinator: ExtensionHostCoordinator,
    private val wasmHost: ExtensionWasmHost,
    private val builtInExtensions: List<BuiltInExtensionRegistration>,
    private val builtInArchives: List<BuiltInExtensionArchive> = emptyList(),
    private val useRegisteredBundledExtensions: Boolean = true,
) {
    val packageFiles = component.storage.scopedFiles(PACKAGE_FILES_SCOPE)
    private val wasmCacheFiles = component.storage.scopedFiles(WASM_CACHE_SCOPE)
    private val diskAssetCacheFiles = component.storage.scopedFiles(EXT_ASSET_CACHE_SCOPE)

    val builtInMap = linkedMapOf<String, BuiltInExtensionRegistration>()
    @Volatile
    private var builtInSnapshot: Map<String, BuiltInExtensionRegistration> = emptyMap()
    private val builtInArchiveMap = linkedMapOf<String, BuiltInExtensionArchive>()
    @Volatile
    private var builtInArchiveSnapshot: Map<String, BuiltInExtensionArchive> = emptyMap()
    val systemPackageOrigins = linkedMapOf<String, String>()
    @Volatile
    private var systemOriginSnapshot: Map<String, String> = emptyMap()
    val systemPackagePaths = linkedMapOf<String, String>()
    @Volatile
    private var systemPathSnapshot: Map<String, String> = emptyMap()
    private val mutableAssetCaches = linkedMapOf<String, Map<String, ByteArray>>()
    @Volatile
    private var assetCacheSnapshot: Map<String, Map<String, ByteArray>> = emptyMap()
    val startupJobs = linkedMapOf<String, Job>()
    @Volatile
    private var startupJobsSnapshot: List<Job> = emptyList()

    fun readCachedAsset(packageId: String, path: String?): ByteArray? {
        if (path.isNullOrBlank()) return null
        val clean = path.replace('\\', '/').trimStart('/')
        val map = assetCacheSnapshot[packageId]
        if (map != null) {
            return map[clean] ?: map["assets/$clean"]
        }
        return readCachedAssetFromDisk(packageId, clean)
    }

    private fun readCachedAssetFromDisk(packageId: String, cleanPath: String): ByteArray? {
        val safePkg = runCatching { validateSafeExtensionIdentifier(packageId, "packageId") }.getOrNull() ?: return null
        if (cleanPath.isEmpty() || ".." in cleanPath.split('/')) return null
        val cacheDir = component.storage.dirs.cacheDir.trim()
        if (cacheDir.isEmpty() || "://" in cacheDir) return null
        val sep = if ('\\' in cacheDir && '/' !in cacheDir) '\\' else '/'
        val base = "${cacheDir.trimEnd('/', '\\')}${sep}files${sep}$EXT_ASSET_CACHE_SCOPE${sep}$safePkg"
        val directRel = if (sep == '\\') cleanPath.replace('/', '\\') else cleanPath
        readLocalDiskBytesOrNull("$base$sep$directRel", maxBytes = MAX_CACHED_ASSET_BYTES * 2)?.let { return it }
        if (!cleanPath.startsWith("assets/")) {
            val altRel = if (sep == '\\') "assets\\$directRel" else "assets/$directRel"
            return readLocalDiskBytesOrNull("$base$sep$altRel", maxBytes = MAX_CACHED_ASSET_BYTES * 2)
        }
        return null
    }

    fun registerSystemPackageOriginLocked(packageId: String, originId: String, filePath: String? = null) {
        systemPackageOrigins[packageId] = originId
        systemOriginSnapshot = systemPackageOrigins.toMap()
        if (!filePath.isNullOrBlank()) {
            systemPackagePaths[packageId] = filePath
            systemPathSnapshot = systemPackagePaths.toMap()
        }
    }

    fun removeSystemPackageOriginLocked(packageId: String, clearAssets: Boolean) {
        systemPackageOrigins.remove(packageId)
        systemOriginSnapshot = systemPackageOrigins.toMap()
        systemPackagePaths.remove(packageId)
        systemPathSnapshot = systemPackagePaths.toMap()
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

    fun isBuiltIn(extensionId: String): Boolean =
        extensionId in builtInMap || extensionId in builtInArchiveMap

    suspend fun registerBuiltInLocked(onlyId: String? = null) {
        if (onlyId != null) {
            builtInArchiveMap[onlyId]?.let { archiveSpec ->
                registerBuiltInBundledArchiveLocked(archiveSpec, onlyId, rethrowOnError = true)
                return
            }
        }
        val bundledArchives = resolveBundledArchives()
        var firstBundledError: Throwable? = null
        for (archiveSpec in bundledArchives) {
            val error = registerBuiltInBundledArchiveLocked(archiveSpec, onlyId)
            if (error != null && firstBundledError == null) {
                firstBundledError = error
            }
        }
        for (reg in builtInExtensions) {
            val entry = reg.entry
            if (onlyId != null && entry.id != onlyId) continue
            builtInMap[entry.id] = reg
            builtInSnapshot = builtInMap.toMap()
            registerBuiltInArchiveLocked(reg)
        }
        if (onlyId != null && component.extensionMap[onlyId]?.state is ExtensionLoadState.Loading) {
            throw firstBundledError
                ?: IllegalStateException("Built-in extension '$onlyId' archive is unavailable")
        }
    }

    private suspend fun resolveBundledArchives(): List<BuiltInExtensionArchive> {
        val registered = if (useRegisteredBundledExtensions) {
            runCatchingNonCancellation { EchoBundledExtensionsRegistry.loader?.invoke() }
                .getOrNull()
                .orEmpty()
        } else {
            emptyList()
        }
        return registered + builtInArchives
    }

    private suspend fun registerBuiltInBundledArchiveLocked(
        archiveSpec: BuiltInExtensionArchive,
        onlyId: String?,
        rethrowOnError: Boolean = false,
    ): Throwable? {
        val bytesResult = runCatchingNonCancellation { archiveSpec.loadBytes() }
        val bytes = bytesResult.getOrNull()
        if (bytes == null) {
            val err = bytesResult.exceptionOrNull()
                ?: IllegalStateException("Failed to read bundled extension '${archiveSpec.name}'")
            echoPlatformLog(
                EchoLogLevel.Warn,
                "EchoExt",
                "Failed to read bundled extension '${archiveSpec.name}': ${err.message}",
                err,
            )
            if (rethrowOnError) throw err
            return err
        }
        val archiveResult = runCatchingNonCancellation {
            withContext(component.dispatcher) { EchoPackageReader.readWasmOnly(bytes, verifyChecksums = true) }
        }
        val archive = archiveResult.getOrNull()
        if (archive == null) {
            val err = archiveResult.exceptionOrNull()
                ?: IllegalStateException("Failed to parse bundled extension '${archiveSpec.name}'")
            echoPlatformLog(
                EchoLogLevel.Warn,
                "EchoExt",
                "Failed to parse bundled extension '${archiveSpec.name}': ${err.message}",
                err,
            )
            if (rethrowOnError) throw err
            return err
        }
        for (entry in archive.manifest.extensions) {
            builtInArchiveMap[entry.id] = archiveSpec
        }
        builtInArchiveSnapshot = builtInArchiveMap.toMap()
        if (onlyId != null && archive.manifest.extensions.none { it.id == onlyId }) return null
        loadArchiveEntriesLocked(
            archive = archive,
            source = ExtensionInstallSource.BuiltIn,
            format = EchoPackageFormat.Wasm,
            sourceLocation = "app://builtin/${archive.manifest.packageId}",
            canUninstall = false,
            canDisable = archiveSpec.canDisable,
            onlyExtensionId = onlyId,
            rawArchiveBytes = bytes,
        )
        return null
    }

    private suspend fun registerBuiltInArchiveLocked(reg: BuiltInExtensionRegistration) {
        val bytes = reg.packageArchiveLoader?.let { loader ->
            runCatchingNonCancellation { loader() }.getOrNull()
        }
        if (bytes == null) {
            val enabled = !reg.canDisable || reg.entry.id !in component.disabledExtensionIds
            val accountsState = registryStore.readAccounts(reg.entry.id)
            val savedSettings = settingsStore.getAll(reg.entry.id)
            val iconBytes = component.extensionMap[reg.entry.id]?.iconBytes
                ?: reg.iconLoader?.let { fn -> runCatchingNonCancellation { fn() }.getOrNull() }
            component.extensionMap[reg.entry.id] = buildManagedExtension(
                entry = reg.entry,
                manifest = reg.manifest,
                source = ExtensionInstallSource.BuiltIn,
                format = EchoPackageFormat.Wasm,
                sourceLocation = "app://builtin/${reg.manifest.packageId}",
                iconBytes = iconBytes,
                capabilities = reg.capabilities,
                state = if (enabled) {
                    ExtensionLoadState.Error("Built-in universal package '${reg.entry.id}' is unavailable")
                } else {
                    ExtensionLoadState.Disabled
                },
                enabled = enabled,
                canDisable = reg.canDisable,
                canUninstall = false,
                accountsState = accountsState,
                settingsValues = savedSettings,
            )
            return
        }
        val archive = EchoPackageReader.read(bytes, verifyChecksums = true)
        loadArchiveEntriesLocked(
            archive = archive,
            source = ExtensionInstallSource.BuiltIn,
            format = EchoPackageFormat.Wasm,
            sourceLocation = "app://builtin/${archive.manifest.packageId}",
            canUninstall = false,
            canDisable = reg.canDisable,
            onlyExtensionId = reg.entry.id,
        )
    }

    suspend fun loadArchiveEntriesLocked(
        archive: EchoPackageArchive,
        source: ExtensionInstallSource,
        format: EchoPackageFormat?,
        sourceLocation: String?,
        canUninstall: Boolean,
        canDisable: Boolean = true,
        onlyExtensionId: String? = null,
        rawArchiveBytes: ByteArray? = null,
        preserveEntryIds: Set<String> = emptySet(),
    ): List<ManagedExtension> {
        val manifest = archive.manifest
        val lightweightAssets = extractLightweightAssets(archive)
        updateAssetCacheLocked(manifest.packageId, lightweightAssets)
        persistLightweightAssetsToDiskCache(manifest.packageId, lightweightAssets)
        cacheWasmBytesOnDisk(manifest, archive.wasmBytes)
        val created = mutableListOf<ManagedExtension>()

        for (entry in manifest.extensions) {
            if (onlyExtensionId != null && entry.id != onlyExtensionId) continue
            if (entry.id in preserveEntryIds) {
                val refreshed = refreshPreservedBootstrappedEntryLocked(archive, entry)
                if (refreshed != null) {
                    created += refreshed
                    continue
                }
            }
            created += loadSingleArchiveEntryLocked(
                archive = archive,
                entry = entry,
                source = source,
                format = format,
                sourceLocation = sourceLocation,
                canUninstall = canUninstall,
                canDisable = canDisable,
                rawArchiveBytes = rawArchiveBytes,
            )
        }
        return created
    }

    private fun refreshPreservedBootstrappedEntryLocked(
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
    ): ManagedExtension? {
        val existing = component.extensionMap[entry.id] ?: return null
        if (existing.iconBytes != null) return existing
        val iconBytes = entry.icon?.let { archive.readAsset(it) } ?: return existing
        return existing.copy(iconBytes = iconBytes).also { component.extensionMap[entry.id] = it }
    }

    suspend fun tryBootstrapCachedFileEntryLocked(
        record: InstalledExtensionRecord,
        extensionId: String,
    ): Boolean {
        val manifest = record.manifest
        val entry = manifest.extensions.firstOrNull { it.id == extensionId } ?: return false
        if (entry.id in component.disabledExtensionIds) return false
        if (manifest.protocolVersion != ECHO_BRIDGE_PROTOCOL_VERSION) return false
        val fingerprint = computeWasmPackageFingerprint(manifest, entry, wasmBytes = null)
        val cached = component.cachedWasmMetadata[entry.id]
            ?.takeIf { it.packageFingerprint == fingerprint }
            ?: return false
        if (!cached.capabilities.hasContentCapabilities()) return false
        val cacheKey = wasmDiskCacheKey(manifest) ?: return false
        val fileExists = runCatchingNonCancellation {
            packageFiles.exists(KmpStorageArea.Persistent, record.fileName)
        }.getOrDefault(false)
        if (!fileExists) return false
        val cachedWasmExists = runCatchingNonCancellation {
            wasmCacheFiles.exists(KmpStorageArea.Cache, cacheKey)
        }.getOrDefault(false)
        if (!cachedWasmExists) return false

        val format = record.formatName?.let { runCatching { EchoPackageFormat.valueOf(it) }.getOrNull() }
            ?: EchoPackageFormat.fromFileName(record.fileName)
            ?: EchoPackageFormat.Wasm
        val accountsState = registryStore.readAccounts(entry.id)
        val savedSettings = settingsStore.getAll(entry.id)
        val iconBytes = readCachedAsset(record.packageId, entry.icon)
        val lazyHandle = createLazyWasmHandle(entry.id, cached, initialDelegate = null)
        val model = buildManagedExtension(
            entry = entry,
            manifest = manifest,
            source = ExtensionInstallSource.File,
            format = format,
            sourceLocation = record.fileName,
            iconBytes = iconBytes,
            capabilities = lazyHandle.capabilities,
            settingsSchema = lazyHandle.settingsSchema,
            authMethods = lazyHandle.authMethods,
            customActions = lazyHandle.customActions,
            cliCommands = lazyHandle.cliCommands,
            state = ExtensionLoadState.Loaded,
            enabled = true,
            canDisable = true,
            canUninstall = true,
            accountsState = accountsState,
            handle = lazyHandle,
            settingsValues = savedSettings,
        )
        component.extensionMap[entry.id] = model
        component.refreshExtensionSnapshotLocked()
        if (Capability.BackgroundEvents in cached.capabilities) {
            scheduleExtensionStartupLocked(entry.id, entry.name, lazyHandle, accountsState)
        }
        return true
    }

    fun canReuseBootstrappedFileEntryLocked(
        fileName: String,
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
    ): Boolean {
        val existing = component.extensionMap[entry.id] ?: return false
        if (existing.source != ExtensionInstallSource.File || existing.sourceLocation != fileName) return false
        if (existing.handle !is LazyWasmEchoExtensionHandle || !existing.enabled || !existing.isLoaded) return false
        if (existing.manifest.packageId != archive.manifest.packageId) return false
        if (existing.manifest.versionCode != archive.manifest.versionCode) return false
        if (entry.id in component.disabledExtensionIds) return false
        if (archive.manifest.protocolVersion != ECHO_BRIDGE_PROTOCOL_VERSION) return false
        val fingerprint = computeWasmPackageFingerprint(archive, entry)
        return component.cachedWasmMetadata[entry.id]?.packageFingerprint == fingerprint
    }

    private suspend fun cacheWasmBytesOnDisk(manifest: EchoManifest, wasmBytes: ByteArray?) {
        if (wasmBytes == null || wasmBytes.isEmpty()) return
        val cacheKey = wasmDiskCacheKey(manifest) ?: return
        runCatchingNonCancellation {
            if (wasmCacheFiles.exists(KmpStorageArea.Cache, cacheKey)) return@runCatchingNonCancellation
            val safePkg = validateSafeExtensionIdentifier(manifest.packageId, "packageId")
            val stale = wasmCacheFiles.list(KmpStorageArea.Cache, safePkg)
            for (oldName in stale) {
                if ("$safePkg/$oldName" != cacheKey) {
                    wasmCacheFiles.delete(KmpStorageArea.Cache, "$safePkg/$oldName")
                }
            }
            wasmCacheFiles.writeBytes(KmpStorageArea.Cache, cacheKey, wasmBytes)
        }
    }

    private suspend fun readCachedWasmArchive(manifest: EchoManifest): EchoPackageArchive? {
        val cacheKey = wasmDiskCacheKey(manifest) ?: return null
        val bytes = runCatchingNonCancellation {
            wasmCacheFiles.readBytes(KmpStorageArea.Cache, cacheKey)
        }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        return EchoPackageArchive(manifest = manifest, wasmBytes = bytes, entries = emptyMap())
    }

    private fun wasmDiskCacheKey(manifest: EchoManifest): String? {
        val safePkg = runCatching { validateSafeExtensionIdentifier(manifest.packageId, "packageId") }.getOrNull()
            ?: return null
        val sha = manifest.artifacts.wasm?.sha256?.trim()?.lowercase()?.takeIf {
            it.length in 16..128 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' }
        } ?: return null
        return "$safePkg/$sha.wasm"
    }

    private suspend fun persistLightweightAssetsToDiskCache(
        packageId: String,
        assets: Map<String, ByteArray>,
    ) {
        val safePkg = runCatching { validateSafeExtensionIdentifier(packageId, "packageId") }.getOrNull() ?: return
        runCatchingNonCancellation {
            for ([relPath, bytes] in assets) {
                val clean = relPath.replace('\\', '/').trimStart('/')
                if (clean.isEmpty() || ".." in clean.split('/')) continue
                val key = "$safePkg/$clean"
                if (!diskAssetCacheFiles.exists(KmpStorageArea.Cache, key)) {
                    diskAssetCacheFiles.writeBytes(KmpStorageArea.Cache, key, bytes)
                }
            }
        }
    }

    private suspend fun clearDiskCachesForPackage(packageId: String) {
        val safePkg = runCatching { validateSafeExtensionIdentifier(packageId, "packageId") }.getOrNull() ?: return
        runCatchingNonCancellation {
            for (name in wasmCacheFiles.list(KmpStorageArea.Cache, safePkg)) {
                wasmCacheFiles.delete(KmpStorageArea.Cache, "$safePkg/$name")
            }
        }
        runCatchingNonCancellation {
            for (name in diskAssetCacheFiles.list(KmpStorageArea.Cache, safePkg)) {
                diskAssetCacheFiles.delete(KmpStorageArea.Cache, "$safePkg/$name")
            }
        }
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
                unloadSingleExtensionLocked(extensionId)
                component.extensionMap[extensionId] = current.copy(
                    enabled = false,
                    state = ExtensionLoadState.Disabled,
                    handle = null,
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
            if (component.cachedWasmMetadata.remove(extensionId) != null) {
                registryStore.persistCachedWasmMetadata(component.cachedWasmMetadata)
            }
            unloadSingleExtensionLocked(extensionId)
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
            if (component.extensionMap[current.id]?.state is ExtensionLoadState.Loading) {
                error("Extension '${current.name}' did not finish loading")
            }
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

    suspend fun unloadPackageEntriesLocked(
        packageId: String,
        excludeExtensionIds: Set<String> = emptySet(),
    ) {
        val matching = component.extensionMap.values.filter {
            it.packageId == packageId && it.id !in excludeExtensionIds
        }
        matching.forEach { entry ->
            unloadSingleExtensionLocked(entry.id)
        }
    }

    suspend fun unloadSingleExtensionLocked(id: String) {
        val existingHandle = component.extensionMap[id]?.handle
        component.clearActiveSelectionIfMatchingLocked(existingHandle)
        startupJobs.remove(id)?.cancel()
        startupJobsSnapshot = startupJobs.values.toList()
        hostCoordinator.cancelBackgroundEvents(id)
        hostCoordinator.cancelWebViews(id)
        component.cancelAccountSync(id)
        component.clearExtensionProgress(id)
        if (existingHandle is LazyWasmEchoExtensionHandle) {
            runCatchingNonCancellation { existingHandle.shutdown() }
        }
        wasmHost.unload(id)
    }

    suspend fun awaitPendingStartupJobsLocked() {
        val jobs = startupJobs.values.filter { it.isActive }
        if (jobs.isEmpty()) return
        withTimeoutOrNull(1_500.milliseconds) {
            jobs.joinAll()
        }
    }

    suspend fun awaitPendingStartupJobs(timeout: Duration = 15.seconds) {
        val jobs = startupJobsSnapshot.filter { it.isActive }
        if (jobs.isEmpty()) return
        withTimeoutOrNull(timeout) {
            jobs.joinAll()
        }
    }

    suspend fun removePackageCachesLocked(packageId: String) {
        removeAssetCacheLocked(packageId)
        clearDiskCachesForPackage(packageId)
    }

    fun cancelStartupJobsSync() {
        startupJobs.values.forEach { it.cancel() }
        startupJobs.clear()
        startupJobsSnapshot = emptyList()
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
        cliCommands: List<CliCommandSpec> = emptyList(),
        state: ExtensionLoadState,
        enabled: Boolean,
        canDisable: Boolean = true,
        canUninstall: Boolean,
        accountsState: PersistedExtensionAccounts,
        handle: EchoExtensionHandle? = null,
        settingsValues: Map<String, String>,
    ): ManagedExtension {
        val wasmPlayerEngine = if (
            handle != null &&
            Capability.PlayerEngine in capabilities
        ) {
            val descriptor = handle.playerEngineDescriptor
            if (descriptor != null) {
                val existing = component.extensionMap[entry.id]
                if (existing?.handle === handle && existing.wasmPlayerEngine != null) {
                    existing.wasmPlayerEngine
                } else {
                    WasmPlayerEngine(handle = handle, descriptor = descriptor)
                }
            } else {
                null
            }
        } else {
            null
        }
        return ManagedExtension(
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
            cliCommands = cliCommands,
            state = state,
            enabled = enabled,
            canDisable = canDisable,
            canUninstall = canUninstall,
            accounts = accountsState.accounts,
            activeAccountId = accountsState.activeAccountId,
            handle = handle,
            wasmPlayerEngine = wasmPlayerEngine,
            settingsValues = settingsValues,
            permissionPolicy = component.permissionPolicies[entry.id] ?: EchoExtensionPermissionPolicy.Default,
            linkPolicy = component.linkPolicies[entry.id] ?: ExtensionLinkPolicy.Default,
        )
    }

    private suspend fun loadSingleArchiveEntryLocked(
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
        source: ExtensionInstallSource,
        format: EchoPackageFormat?,
        sourceLocation: String?,
        canUninstall: Boolean,
        canDisable: Boolean = true,
        rawArchiveBytes: ByteArray? = null,
    ): ManagedExtension {
        val manifest = archive.manifest
        val enabled = !canDisable || entry.id !in component.disabledExtensionIds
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
                canDisable = canDisable,
                canUninstall = canUninstall,
                accountsState = accountsState,
                settingsValues = savedSettings,
            )
            component.extensionMap[entry.id] = disabledModel
            return disabledModel
        }

        return loadWasmArchiveEntryLocked(
            archive = archive,
            entry = entry,
            source = source,
            format = format,
            sourceLocation = sourceLocation,
            canUninstall = canUninstall,
            canDisable = canDisable,
            accountsState = accountsState,
            savedSettings = savedSettings,
            iconBytes = iconBytes,
            rawArchiveBytes = rawArchiveBytes,
        )
    }

    private suspend fun loadWasmArchiveEntryLocked(
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
        source: ExtensionInstallSource,
        format: EchoPackageFormat?,
        sourceLocation: String?,
        canUninstall: Boolean,
        canDisable: Boolean = true,
        accountsState: PersistedExtensionAccounts,
        savedSettings: Map<String, String>,
        iconBytes: ByteArray?,
        rawArchiveBytes: ByteArray? = null,
    ): ManagedExtension {
        val manifest = archive.manifest
        if (manifest.protocolVersion != ECHO_BRIDGE_PROTOCOL_VERSION) {
            val incompatibility = IllegalStateException(
                "Incompatible extension '${entry.name}' (protocol v${manifest.protocolVersion}, " +
                    "Echo requires v$ECHO_BRIDGE_PROTOCOL_VERSION). Update or rebuild it",
            )
            val failed = buildFailedArchiveExtension(
                entry = entry,
                manifest = manifest,
                source = source,
                format = format,
                sourceLocation = sourceLocation,
                canDisable = canDisable,
                canUninstall = canUninstall,
                accountsState = accountsState,
                savedSettings = savedSettings,
                iconBytes = iconBytes,
                error = incompatibility,
            )
            component.extensionMap[entry.id] = failed
            component.refreshExtensionSnapshotLocked()
            return failed
        }
        val fingerprint = computeWasmPackageFingerprint(archive, entry)
        val cached = component.cachedWasmMetadata[entry.id]?.takeIf { it.packageFingerprint == fingerprint }
        if (cached != null) {
            val lazyHandle = createLazyWasmHandle(entry.id, cached, initialDelegate = null)
            val model = buildManagedExtension(
                entry = entry,
                manifest = manifest,
                source = source,
                format = format,
                sourceLocation = sourceLocation,
                iconBytes = iconBytes,
                capabilities = lazyHandle.capabilities,
                settingsSchema = lazyHandle.settingsSchema,
                authMethods = lazyHandle.authMethods,
                customActions = lazyHandle.customActions,
                cliCommands = lazyHandle.cliCommands,
                state = ExtensionLoadState.Loaded,
                enabled = true,
                canDisable = canDisable,
                canUninstall = canUninstall,
                accountsState = accountsState,
                handle = lazyHandle,
                settingsValues = savedSettings,
            )
            component.extensionMap[entry.id] = model
            component.refreshExtensionSnapshotLocked()
            if (Capability.BackgroundEvents in cached.capabilities) {
                scheduleExtensionStartupLocked(entry.id, entry.name, lazyHandle, accountsState)
            }
            return model
        }

        val effectiveArchive = if (
            rawArchiveBytes != null &&
            entry.permissions.nativeDriver &&
            manifest.artifacts.drivers.isNotEmpty() &&
            archive.driverArtifact(manifest.artifacts.drivers.keys) == null
        ) {
            EchoPackageReader.read(rawArchiveBytes, verifyChecksums = true, extractDrivers = true)
        } else {
            archive
        }
        val permissionPolicy = component.permissionPolicies[entry.id] ?: EchoExtensionPermissionPolicy.Default
        val loadedResult = runCatchingNonCancellation {
            wasmHost.loadEntry(effectiveArchive, entry, permissionPolicy)
        }
        val model = loadedResult.fold(
            onSuccess = { warmHandle ->
                val freshMeta = warmHandle.toCachedWasmMetadata(fingerprint)
                component.cachedWasmMetadata[entry.id] = freshMeta
                registryStore.persistCachedWasmMetadata(component.cachedWasmMetadata)
                val lazyHandle = createLazyWasmHandle(entry.id, freshMeta, initialDelegate = warmHandle)
                buildManagedExtension(
                    entry = entry,
                    manifest = manifest,
                    source = source,
                    format = format,
                    sourceLocation = sourceLocation,
                    iconBytes = iconBytes,
                    capabilities = lazyHandle.capabilities,
                    settingsSchema = lazyHandle.settingsSchema,
                    authMethods = lazyHandle.authMethods,
                    customActions = lazyHandle.customActions,
                    cliCommands = lazyHandle.cliCommands,
                    state = ExtensionLoadState.Loaded,
                    enabled = true,
                    canDisable = canDisable,
                    canUninstall = canUninstall,
                    accountsState = accountsState,
                    handle = lazyHandle,
                    settingsValues = savedSettings,
                )
            },
            onFailure = { error ->
                buildFailedArchiveExtension(
                    entry = entry,
                    manifest = manifest,
                    source = source,
                    format = format,
                    sourceLocation = sourceLocation,
                    canDisable = canDisable,
                    canUninstall = canUninstall,
                    accountsState = accountsState,
                    savedSettings = savedSettings,
                    iconBytes = iconBytes,
                    error = error,
                )
            },
        )
        component.extensionMap[entry.id] = model
        model.handle?.let { handle ->
            scheduleExtensionStartupLocked(entry.id, entry.name, handle, accountsState)
        }
        return model
    }

    private fun createLazyWasmHandle(
        extensionId: String,
        metadata: CachedWasmHandshakeMetadata,
        initialDelegate: WasmEchoExtensionHandle?,
    ): LazyWasmEchoExtensionHandle = LazyWasmEchoExtensionHandle(
        initialMetadata = metadata,
        initialDelegate = initialDelegate,
        wakeLoader = { existingDriverHost -> wakeWasmExtension(extensionId, existingDriverHost) },
        onHibernated = { wasmHost.unload(extensionId) },
    )

    private fun WasmEchoExtensionHandle.toCachedWasmMetadata(
        fingerprint: String,
    ): CachedWasmHandshakeMetadata = CachedWasmHandshakeMetadata(
        packageFingerprint = fingerprint,
        info = info,
        capabilities = capabilities,
        settingsSchema = settingsSchema,
        authMethods = authMethods,
        customActions = customActions,
        trackerScope = trackerScope,
        trackerProgressIntervalMs = trackerProgressIntervalMs,
        backgroundScope = backgroundScope,
        playerEngineDescriptor = playerEngineDescriptor,
        cliCommands = cliCommands,
        hasSettingChangeListeners = hasSettingChangeListeners,
        maxWorkers = maxWorkers,
    )

    internal fun computeWasmPackageFingerprint(
        archive: EchoPackageArchive,
        entry: EchoExtensionEntry,
    ): String = computeWasmPackageFingerprint(archive.manifest, entry, archive.wasmBytes)

    internal fun computeWasmPackageFingerprint(
        manifest: EchoManifest,
        entry: EchoExtensionEntry,
        wasmBytes: ByteArray?,
    ): String {
        val wasmSha = manifest.artifacts.wasm?.sha256?.takeIf(String::isNotBlank)
            ?: wasmBytes?.let(::sha256Hex)
            ?: ""
        val driverSig = manifest.artifacts.drivers.entries
            .sortedBy { it.key }
            .joinToString(",") { [k, v] -> "$k=${v.sha256.take(12)}" }
        return "${manifest.packageId}:${manifest.versionCode}:p${manifest.protocolVersion}:hp$ECHO_BRIDGE_PROTOCOL_VERSION:m2:${entry.id}:$wasmSha:$driverSig"
    }

    private data class WasmWakeSpec(
        val ext: ManagedExtension,
        val policy: EchoExtensionPermissionPolicy,
        val fileName: String?,
        val originId: String?,
        val systemFilePath: String?,
        val activeAccount: Account?,
    )

    private suspend fun wakeWasmExtension(
        extensionId: String,
        existingDriverHost: EchoNativeDriverHost? = null,
    ): WasmEchoExtensionHandle =
        withContext(component.dispatcher) {
            // Read exclusively from lock-free volatile snapshots so waking from inside
            // lifecycle-locked callbacks (e.g. syncActiveSelectionLocked -> selected()) never deadlocks.
            val ext = component.getExtensionSnapshot(extensionId)
                ?: error("Extension '$extensionId' is no longer installed")
            check(ext.enabled) { "Extension '$extensionId' is disabled" }
            val spec = WasmWakeSpec(
                ext = ext,
                policy = ext.permissionPolicy,
                fileName = ext.sourceLocation?.takeIf { ext.source == ExtensionInstallSource.File },
                originId = systemOriginSnapshot[ext.packageId],
                systemFilePath = systemPathSnapshot[ext.packageId]
                    ?: ext.sourceLocation?.takeIf { ext.source == ExtensionInstallSource.SystemInstalled },
                activeAccount = ext.activeAccount,
            )
            val needsDriverExtraction = existingDriverHost == null &&
                ext.entry.permissions.nativeDriver &&
                ext.manifest.artifacts.drivers.isNotEmpty()
            val archive = if (!needsDriverExtraction) {
                readCachedWasmArchive(ext.manifest)
                    ?: readArchiveForWake(spec, extractDrivers = false)?.also {
                        cacheWasmBytesOnDisk(it.manifest, it.wasmBytes)
                    }
            } else {
                readArchiveForWake(spec, extractDrivers = true)?.also {
                    cacheWasmBytesOnDisk(it.manifest, it.wasmBytes)
                }
            } ?: error("Archive for '${spec.ext.packageId}' is unavailable to wake '$extensionId'")
            val entry = archive.manifest.extensions.firstOrNull { it.id == extensionId } ?: spec.ext.entry
            val loaded = wasmHost.loadEntry(archive, entry, spec.policy, existingDriverHost)
            try {
                loaded.start()
                runCatchingNonCancellation {
                    loaded.setNetworkState(component.currentNetworkState)
                }
                spec.activeAccount?.let { account ->
                    runCatchingNonCancellation {
                        val secrets = registryStore.readAccountSecrets(extensionId, account.id)
                        loaded.notifyAccountChanged(account, secrets)
                    }.onFailure { err ->
                        echoPlatformLog(
                            EchoLogLevel.Warn,
                            "EchoExt",
                            "Failed restoring active account for '$extensionId': ${err.message}",
                            err,
                        )
                    }
                }
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    runCatchingNonCancellation { loaded.shutdown() }
                    runCatchingNonCancellation { wasmHost.unload(extensionId) }
                }
                throw error
            }
            loaded
        }

    private suspend fun readArchiveForWake(
        spec: WasmWakeSpec,
        extractDrivers: Boolean,
    ): EchoPackageArchive? = when (spec.ext.source) {
        ExtensionInstallSource.File -> {
            val bytes = spec.fileName?.let { packageFiles.readBytes(KmpStorageArea.Persistent, it) }
            bytes?.let { EchoPackageReader.read(it, verifyChecksums = true, extractDrivers = extractDrivers) }
        }
        ExtensionInstallSource.SystemInstalled -> readSystemArchiveByPathOrScan(
            filePath = spec.systemFilePath,
            originId = spec.originId,
            displayLocation = spec.ext.sourceLocation,
            extractDrivers = extractDrivers,
        )
        ExtensionInstallSource.BuiltIn -> {
            val bytes = builtInArchiveSnapshot[spec.ext.id]?.loadBytes?.invoke()
                ?: builtInSnapshot[spec.ext.id]?.packageArchiveLoader?.invoke()
            bytes?.let { EchoPackageReader.read(it, verifyChecksums = true, extractDrivers = extractDrivers) }
        }
    }

    private suspend fun readSystemArchiveByPathOrScan(
        filePath: String?,
        originId: String?,
        displayLocation: String?,
        extractDrivers: Boolean,
    ): EchoPackageArchive? {
        val directBytes = filePath?.takeIf(String::isNotBlank)?.let { path ->
            runCatchingNonCancellation { readLocalExtensionFile(path).bytes }.getOrNull()
        }
        if (directBytes != null) {
            return EchoPackageReader.read(directBytes, verifyChecksums = true, extractDrivers = extractDrivers)
        }
        val discovered = discoverSystemExtensionPackages()
        val match = discovered.firstOrNull { item ->
            item.archiveBytes != null &&
                ((originId != null && item.originId == originId) ||
                    (displayLocation != null && item.displayLocation == displayLocation))
        }
        return match?.archiveBytes?.let {
            EchoPackageReader.read(it, verifyChecksums = true, extractDrivers = extractDrivers)
        }
    }

    private fun buildFailedArchiveExtension(
        entry: EchoExtensionEntry,
        manifest: EchoManifest,
        source: ExtensionInstallSource,
        format: EchoPackageFormat?,
        sourceLocation: String?,
        canDisable: Boolean = true,
        canUninstall: Boolean,
        accountsState: PersistedExtensionAccounts,
        savedSettings: Map<String, String>,
        iconBytes: ByteArray?,
        error: Throwable,
    ): ManagedExtension {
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
        return buildManagedExtension(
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
            canDisable = canDisable,
            canUninstall = canUninstall,
            accountsState = accountsState,
            settingsValues = savedSettings,
        )
    }

    private suspend fun resolveReloadArchiveLocked(ext: ManagedExtension): EchoPackageArchive? = when (ext.source) {
        ExtensionInstallSource.SystemInstalled -> reloadSystemArchiveLocked(ext)
        ExtensionInstallSource.File -> {
            val record = component.installedFileRecords[ext.packageId]
            val bytes = record?.let { packageFiles.readBytes(KmpStorageArea.Persistent, it.fileName) }
            bytes?.let { EchoPackageReader.read(it, verifyChecksums = true) }
        }
        ExtensionInstallSource.BuiltIn -> {
            val bytes = builtInArchiveSnapshot[ext.id]?.loadBytes?.invoke()
                ?: builtInSnapshot[ext.id]?.packageArchiveLoader?.invoke()
            bytes?.let { EchoPackageReader.read(it, verifyChecksums = true) }
        }
    }

    private suspend fun reloadSystemArchiveLocked(ext: ManagedExtension): EchoPackageArchive? =
        readSystemArchiveByPathOrScan(
            filePath = systemPackagePaths[ext.packageId] ?: ext.sourceLocation,
            originId = systemPackageOrigins[ext.packageId],
            displayLocation = ext.sourceLocation,
            extractDrivers = true,
        )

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
        startupJobsSnapshot = startupJobs.values.toList()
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
            runCatchingNonCancellation {
                handle.setNetworkState(component.currentNetworkState)
            }
            hostCoordinator.startBackgroundEventsIfSupported(extensionId, handle)
            val unchanged = component.currentAccountSyncEpoch(extensionId) == startEpoch
            if (!unchanged || initialActiveAccount == null) return@runCatchingNonCancellation
            val secrets = registryStore.readAccountSecrets(extensionId, initialActiveAccount.id)
            handle.notifyAccountChanged(initialActiveAccount, secrets)
            if (component.currentAccountSyncEpoch(extensionId) == startEpoch) {
                hostCoordinator.emitExtensionEvent(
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

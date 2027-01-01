package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.errors.recordExtensionLoadFailure
import dev.brahmkshatriya.echo.app.platform.LocalFileStat
import dev.brahmkshatriya.echo.app.platform.readLocalFileStat
import dev.brahmkshatriya.echo.host.EchoPackageReader
import dev.brahmkshatriya.echo.host.KmpStorageEchoSettingsStore
import dev.brahmkshatriya.echo.host.sha256Hex
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

internal data class LoadedOriginRecord(
    val fingerprint: String,
    val packageId: String?,
    val displayLocation: String,
    val extensionIds: Set<String>,
    val shadowed: Boolean = false,
)

internal data class FileSyncResult(
    val changed: Boolean,
    val removedAny: Boolean,
)

/**
 * Scans host OS system extension locations, synchronizes user-installed file packages on disk,
 * watches extension directories for live OS changes, and records broken package diagnostics.
 */
internal class ExtensionPackageScanner(
    private val component: ExtensionComponent,
    private val registryStore: ExtensionRegistryStore,
    private val settingsStore: KmpStorageEchoSettingsStore,
    private val packageLoader: ExtensionPackageLoader,
    private val watchDirectories: Boolean,
) {
    private data class PruneOutcome(
        val changed: Boolean,
        val removedAny: Boolean,
        val registryDirty: Boolean,
    )

    private data class SingleFileOutcome(
        val changed: Boolean,
        val registryDirty: Boolean,
    )

    val loadedFilePackages = linkedMapOf<String, LoadedOriginRecord>()
    private val loadedFileStats = linkedMapOf<String, LocalFileStat>()
    private val loadedSystemOrigins = linkedMapOf<String, LoadedOriginRecord>()
    private val loadedSystemStats = linkedMapOf<String, LocalFileStat>()
    private var directoryWatcherStarted = false

    fun recordInstalledFileStat(fileName: String) {
        val fullPath = installedPackageFullPath(fileName) ?: return
        val stat = readLocalFileStat(fullPath) ?: return
        loadedFileStats[fileName] = stat
    }

    fun removeInstalledFileTracking(fileName: String) {
        loadedFilePackages.remove(fileName)
        loadedFileStats.remove(fileName)
    }

    fun startDirectoryWatcherLocked() {
        if (!watchDirectories || directoryWatcherStarted || component.isClosed) return
        directoryWatcherStarted = true
        val installedDir = installedPackagesDirPath()
        val pendingSignals = Channel<ExtensionChangeScope>(Channel.UNLIMITED)
        component.scope.launch {
            try {
                observeExtensionDirectoryChanges(installedDir).collect { signal ->
                    pendingSignals.trySend(signal)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // OS watcher unavailable; extension state remains intact.
            } finally {
                pendingSignals.close()
            }
        }
        component.scope.launch {
            for (first in pendingSignals) {
                var merged = first
                // Coalesce rapid OS bursts (e.g. write + rename) without polling.
                withTimeoutOrNull(250.milliseconds) {
                    while (true) {
                        val next = pendingSignals.receiveCatching().getOrNull() ?: break
                        merged = mergeChangeScopes(merged, next)
                    }
                }
                if (component.isClosed) break
                handleDirectoryChange(merged)
            }
        }
    }

    suspend fun scanSystemPackagesLocked(): Boolean {
        val listedFiles = listSystemExtensionFiles()
        if (listedFiles != null) {
            return scanSystemPackageFilesLocked(listedFiles)
        }
        val discovered = discoverSystemExtensionPackages()
        val discoveredIds = discovered.mapTo(mutableSetOf()) { it.originId }
        var changed = pruneRemovedSystemOriginsLocked(discoveredIds)
        for (item in discovered) {
            if (syncDiscoveredSystemPackageLocked(item)) {
                changed = true
            }
        }
        return changed
    }

    private suspend fun scanSystemPackageFilesLocked(files: List<SystemPackageFileRef>): Boolean {
        val discoveredIds = files.mapTo(mutableSetOf()) { it.originId }
        var changed = pruneRemovedSystemOriginsLocked(discoveredIds)
        for (ref in files) {
            val existingOrigin = loadedSystemOrigins[ref.originId]
            val statUnchanged = ref.stat != null &&
                existingOrigin != null &&
                !existingOrigin.shadowed &&
                loadedSystemStats[ref.originId] == ref.stat &&
                isOriginLoadedLocked(existingOrigin, ExtensionInstallSource.SystemInstalled, ref.filePath)
            if (statUnchanged) continue
            val item = readSystemPackageFile(ref)
            if (syncDiscoveredSystemPackageLocked(item)) {
                changed = true
            }
            if (ref.stat != null) {
                loadedSystemStats[ref.originId] = ref.stat
            } else {
                loadedSystemStats.remove(ref.originId)
            }
        }
        return changed
    }

    private suspend fun readSystemPackageFile(ref: SystemPackageFileRef): DiscoveredSystemPackage =
        runCatchingNonCancellation {
            val picked = readLocalExtensionFile(ref.filePath)
            DiscoveredSystemPackage(
                originId = ref.originId,
                displayLocation = ref.filePath,
                format = ref.format,
                archiveBytes = picked.bytes,
            )
        }.getOrElse { err ->
            DiscoveredSystemPackage(
                originId = ref.originId,
                displayLocation = ref.filePath,
                format = ref.format,
                archiveBytes = null,
                error = err.message ?: "Failed to read system package ${ref.filePath}",
            )
        }

    private fun isOriginLoadedLocked(
        origin: LoadedOriginRecord,
        source: ExtensionInstallSource,
        displayLocation: String,
    ): Boolean = origin.extensionIds.all { extId ->
        val ext = component.extensionMap[extId]
        ext != null && ext.source == source && ext.sourceLocation == displayLocation
    }

    suspend fun syncSingleInstalledFileLocked(
        fileName: String,
        existingRecord: InstalledExtensionRecord?,
    ): Boolean {
        val outcome = syncSingleFilePackageLocked(fileName, existingRecord)
        if (outcome.registryDirty) {
            registryStore.persistInstalledRecords(component.installedFileRecords.values)
        }
        return outcome.changed
    }

    suspend fun syncInstalledFilePackagesLocked(): FileSyncResult {
        val actualFiles = packageLoader.packageFiles.list(KmpStorageArea.Persistent)
            .filter { EchoPackageFormat.fromFileName(it) != null }
        val actualFileSet = actualFiles.toSet()

        val removedOriginResult = pruneRemovedFilePackagesLocked(actualFileSet)
        val staleRecordResult = pruneStaleFileRecordsLocked(actualFileSet)
        var changed = removedOriginResult.changed || staleRecordResult.changed
        val removedAny = removedOriginResult.removedAny || staleRecordResult.removedAny
        var registryDirty = removedOriginResult.registryDirty || staleRecordResult.registryDirty

        val recordsByFileName = component.installedFileRecords.values.associateBy { it.fileName }
        for (fileName in actualFiles) {
            val fileOutcome = syncSingleFilePackageLocked(fileName, recordsByFileName[fileName])
            if (fileOutcome.changed) changed = true
            if (fileOutcome.registryDirty) registryDirty = true
        }

        if (registryDirty) {
            registryStore.persistInstalledRecords(component.installedFileRecords.values)
        }
        return FileSyncResult(changed = changed, removedAny = removedAny)
    }

    private fun installedPackagesDirPath(): String? {
        val dataDir = component.storage.dirs.dataDir.trim()
        if (dataDir.isEmpty() || "://" in dataDir) return null
        val sep = if ('\\' in dataDir && '/' !in dataDir) '\\' else '/'
        return "${dataDir.trimEnd('/', '\\')}${sep}files$sep$PACKAGE_FILES_SCOPE"
    }

    private fun installedPackageFullPath(fileName: String): String? {
        val dir = installedPackagesDirPath() ?: return null
        val sep = if ('\\' in dir && '/' !in dir) '\\' else '/'
        return "$dir$sep$fileName"
    }

    private fun mergeChangeScopes(
        a: ExtensionChangeScope,
        b: ExtensionChangeScope,
    ): ExtensionChangeScope = if (a == b) a else ExtensionChangeScope.All

    private suspend fun handleDirectoryChange(changeScope: ExtensionChangeScope) {
        runCatchingNonCancellation {
            component.lifecycleLock.withLock {
                if (component.isClosed) return@withLock
                val previouslySelectedId = withContext(component.uiDispatcher) {
                    component.selectedContentExtensionId
                }
                val previousSelectedHandle = previouslySelectedId?.let { component.extensionMap[it]?.handle }
                val changed = when (changeScope) {
                    ExtensionChangeScope.SystemPackages -> scanSystemPackagesLocked()
                    ExtensionChangeScope.InstalledFiles -> {
                        val filesResult = syncInstalledFilePackagesLocked()
                        filesResult.changed || (filesResult.removedAny && scanSystemPackagesLocked())
                    }
                    ExtensionChangeScope.All -> {
                        val filesResult = syncInstalledFilePackagesLocked()
                        val systemChanged = scanSystemPackagesLocked()
                        filesResult.changed || systemChanged
                    }
                }
                if (changed) {
                    component.ensureValidContentSelectionLocked(
                        previouslySelectedId = previouslySelectedId,
                        previousSelectedHandle = previousSelectedHandle,
                    )
                    component.publishStateLocked()
                }
            }
        }.onFailure { error ->
            component.setLastErrorOnUi(error.message ?: "Failed to sync extension directory changes")
        }
    }

    private suspend fun removeLoadedOriginEntriesLocked(
        origin: LoadedOriginRecord,
        source: ExtensionInstallSource,
    ) {
        for (extId in origin.extensionIds) {
            val existing = component.extensionMap[extId] ?: continue
            if (existing.source == source && existing.sourceLocation == origin.displayLocation) {
                packageLoader.unloadSingleExtensionLocked(existing.id)
                component.extensionMap.remove(extId)
            }
        }
    }

    private suspend fun pruneRemovedSystemOriginsLocked(discoveredIds: Set<String>): Boolean {
        val removedOrigins = loadedSystemOrigins.keys.filter { it !in discoveredIds }
        var changed = false
        for (originId in removedOrigins) {
            val old = loadedSystemOrigins.remove(originId) ?: continue
            loadedSystemStats.remove(originId)
            removeLoadedOriginEntriesLocked(old, ExtensionInstallSource.SystemInstalled)
            val pkgId = old.packageId
            if (pkgId != null && loadedSystemOrigins.values.none { it.packageId == pkgId }) {
                packageLoader.removeSystemPackageOriginLocked(
                    packageId = pkgId,
                    clearAssets = pkgId !in component.installedFileRecords,
                )
            }
            changed = true
        }
        return changed
    }

    private suspend fun syncDiscoveredSystemPackageLocked(item: DiscoveredSystemPackage): Boolean {
        val bytes = item.archiveBytes
        val fingerprint = if (bytes != null) {
            "bytes:${sha256Hex(bytes)}"
        } else {
            "meta:${item.manifestOverride?.packageId}:${item.manifestOverride?.versionCode}:${item.error}"
        }
        val existingOrigin = loadedSystemOrigins[item.originId]
        val unchanged = existingOrigin != null &&
            !existingOrigin.shadowed &&
            existingOrigin.fingerprint == fingerprint &&
            existingOrigin.extensionIds.all { extId ->
                val ext = component.extensionMap[extId]
                ext != null &&
                    ext.source == ExtensionInstallSource.SystemInstalled &&
                    ext.sourceLocation == item.displayLocation
            }
        if (unchanged) return false

        if (existingOrigin != null) {
            removeLoadedOriginEntriesLocked(existingOrigin, ExtensionInstallSource.SystemInstalled)
        }

        val error = item.error
        if (error != null && item.manifestOverride == null && bytes == null) {
            return recordSystemDiscoveryErrorLocked(item, fingerprint, error)
        }
        if (bytes != null) {
            return syncSystemArchivePackageLocked(item, bytes, fingerprint, existingOrigin)
        }
        if (item.manifestOverride != null) {
            return syncSystemManifestOnlyPackageLocked(item, item.manifestOverride, fingerprint, existingOrigin)
        }
        return false
    }

    private fun recordSystemDiscoveryErrorLocked(
        item: DiscoveredSystemPackage,
        fingerprint: String,
        error: String,
    ): Boolean {
        if (isShadowedByHigherPriorityOrigin(item.originId, item.originId)) {
            loadedSystemOrigins[item.originId] = LoadedOriginRecord(
                fingerprint = fingerprint,
                packageId = item.originId,
                displayLocation = item.displayLocation,
                extensionIds = emptySet(),
                shadowed = true,
            )
            return false
        }
        recordBrokenPackageLocked(
            id = item.originId,
            displayName = systemPackageDisplayName(item),
            source = ExtensionInstallSource.SystemInstalled,
            format = item.format,
            sourceLocation = item.displayLocation,
            canUninstall = false,
            errorMessage = error,
        )
        loadedSystemOrigins[item.originId] = LoadedOriginRecord(
            fingerprint = fingerprint,
            packageId = item.originId,
            displayLocation = item.displayLocation,
            extensionIds = setOf(item.originId),
        )
        return true
    }

    private suspend fun syncSystemArchivePackageLocked(
        item: DiscoveredSystemPackage,
        bytes: ByteArray,
        fingerprint: String,
        existingOrigin: LoadedOriginRecord?,
    ): Boolean {
        val archive = runCatchingNonCancellation {
            EchoPackageReader.readWasmOnly(bytes, verifyChecksums = true)
        }.getOrElse { readError ->
            recordBrokenPackageLocked(
                id = item.originId,
                displayName = systemPackageDisplayName(item),
                source = ExtensionInstallSource.SystemInstalled,
                format = item.format,
                sourceLocation = item.displayLocation,
                canUninstall = false,
                errorMessage = readError.message ?: "Failed to read system package '${item.displayLocation}'",
                errorDetails = readError.stackTraceToString(),
            )
            loadedSystemOrigins[item.originId] = LoadedOriginRecord(
                fingerprint = fingerprint,
                packageId = item.originId,
                displayLocation = item.displayLocation,
                extensionIds = setOf(item.originId),
            )
            return true
        }

        // Don't shadow BuiltIn IDs or user File-overridden packages.
        val shadowed = archive.manifest.packageId in component.installedFileRecords ||
            archive.manifest.extensions.any { entry ->
                isShadowedByHigherPriorityOrigin(entry.id, archive.manifest.packageId)
            }
        if (shadowed) {
            loadedSystemOrigins[item.originId] = LoadedOriginRecord(
                fingerprint = fingerprint,
                packageId = archive.manifest.packageId,
                displayLocation = item.displayLocation,
                extensionIds = emptySet(),
                shadowed = true,
            )
            return existingOrigin != null && !existingOrigin.shadowed
        }

        packageLoader.unloadPackageEntriesLocked(archive.manifest.packageId)
        packageLoader.registerSystemPackageOriginLocked(
            packageId = archive.manifest.packageId,
            originId = item.originId,
            filePath = item.displayLocation,
        )
        val loaded = packageLoader.loadArchiveEntriesLocked(
            archive = archive,
            source = ExtensionInstallSource.SystemInstalled,
            format = item.format,
            sourceLocation = item.displayLocation,
            canUninstall = false,
            rawArchiveBytes = bytes,
        )
        loadedSystemOrigins[item.originId] = LoadedOriginRecord(
            fingerprint = fingerprint,
            packageId = archive.manifest.packageId,
            displayLocation = item.displayLocation,
            extensionIds = loaded.mapTo(linkedSetOf()) { it.id },
        )
        return true
    }

    private suspend fun syncSystemManifestOnlyPackageLocked(
        item: DiscoveredSystemPackage,
        manifest: EchoManifest,
        fingerprint: String,
        existingOrigin: LoadedOriginRecord?,
    ): Boolean {
        val addedIds = linkedSetOf<String>()
        var anyShadowed = false
        for (entry in manifest.extensions) {
            if (isShadowedByHigherPriorityOrigin(entry.id, manifest.packageId)) {
                anyShadowed = true
                continue
            }
            val accountsState = registryStore.readAccounts(entry.id)
            val savedSettings = settingsStore.getAll(entry.id)
            val errMsg = item.error ?: "System package '${item.displayLocation}' has no readable archive"
            component.extensionMap[entry.id] = packageLoader.buildManagedExtension(
                entry = entry,
                manifest = manifest,
                source = ExtensionInstallSource.SystemInstalled,
                format = item.format,
                sourceLocation = item.displayLocation,
                state = ExtensionLoadState.Error(message = errMsg),
                enabled = entry.id !in component.disabledExtensionIds,
                canUninstall = false,
                accountsState = accountsState,
                settingsValues = savedSettings,
            )
            addedIds += entry.id
        }
        loadedSystemOrigins[item.originId] = LoadedOriginRecord(
            fingerprint = fingerprint,
            packageId = manifest.packageId,
            displayLocation = item.displayLocation,
            extensionIds = addedIds,
            shadowed = anyShadowed && addedIds.isEmpty(),
        )
        return addedIds.isNotEmpty() || existingOrigin != null
    }

    private fun isShadowedByHigherPriorityOrigin(extensionId: String, packageId: String): Boolean =
        packageLoader.isBuiltIn(extensionId) ||
            packageId in component.installedFileRecords ||
            component.extensionMap[extensionId]?.source == ExtensionInstallSource.File

    private fun systemPackageDisplayName(item: DiscoveredSystemPackage): String =
        item.displayLocation
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .ifBlank { item.originId }

    private suspend fun pruneRemovedFilePackagesLocked(actualFileSet: Set<String>): PruneOutcome {
        val removedFiles = loadedFilePackages.keys.filter { it !in actualFileSet }
        var changed = false
        var removedAny = false
        var registryDirty = false
        for (fileName in removedFiles) {
            val old = loadedFilePackages.remove(fileName) ?: continue
            loadedFileStats.remove(fileName)
            removeLoadedOriginEntriesLocked(old, ExtensionInstallSource.File)
            old.packageId?.let { pkgId ->
                if (component.installedFileRecords[pkgId]?.fileName == fileName) {
                    component.installedFileRecords.remove(pkgId)
                    registryDirty = true
                }
                if (loadedFilePackages.values.none { it.packageId == pkgId }) {
                    packageLoader.removeAssetCacheIfUnusedLocked(pkgId)
                }
            }
            changed = true
            removedAny = true
        }
        return PruneOutcome(changed = changed, removedAny = removedAny, registryDirty = registryDirty)
    }

    private suspend fun pruneStaleFileRecordsLocked(actualFileSet: Set<String>): PruneOutcome {
        val staleRecordPackages = component.installedFileRecords.values
            .filter { it.fileName !in actualFileSet }
            .map { it.packageId }
        var changed = false
        var removedAny = false
        var registryDirty = false
        for (pkgId in staleRecordPackages) {
            val record = component.installedFileRecords.remove(pkgId) ?: continue
            for (entry in record.manifest.extensions) {
                val existing = component.extensionMap[entry.id]
                val matchesRecord = existing != null &&
                    existing.source == ExtensionInstallSource.File &&
                    existing.sourceLocation == record.fileName
                if (matchesRecord) {
                    packageLoader.unloadSingleExtensionLocked(existing.id)
                    component.extensionMap.remove(entry.id)
                    changed = true
                    removedAny = true
                }
            }
            registryDirty = true
        }
        return PruneOutcome(changed = changed, removedAny = removedAny, registryDirty = registryDirty)
    }

    private suspend fun syncSingleFilePackageLocked(
        fileName: String,
        existingRecord: InstalledExtensionRecord?,
    ): SingleFileOutcome {
        val existingLoaded = loadedFilePackages[fileName]
        val fileStat = installedPackageFullPath(fileName)?.let(::readLocalFileStat)
        val statUnchanged = fileStat != null &&
            existingLoaded != null &&
            loadedFileStats[fileName] == fileStat &&
            isOriginLoadedLocked(existingLoaded, ExtensionInstallSource.File, fileName)
        if (statUnchanged) return SingleFileOutcome(changed = false, registryDirty = false)

        val bytes = packageLoader.packageFiles.readBytes(KmpStorageArea.Persistent, fileName)
            ?: return SingleFileOutcome(changed = false, registryDirty = false)
        val fingerprint = sha256Hex(bytes)
        val unchanged = existingLoaded != null &&
            existingLoaded.fingerprint == fingerprint &&
            isOriginLoadedLocked(existingLoaded, ExtensionInstallSource.File, fileName)
        if (unchanged) {
            if (fileStat != null) loadedFileStats[fileName] = fileStat
            return SingleFileOutcome(changed = false, registryDirty = false)
        }

        if (existingLoaded != null) {
            removeLoadedOriginEntriesLocked(existingLoaded, ExtensionInstallSource.File)
        }

        val format = existingRecord?.formatName?.let { runCatching { EchoPackageFormat.valueOf(it) }.getOrNull() }
            ?: EchoPackageFormat.fromFileName(fileName)
        val archive = runCatchingNonCancellation {
            withContext(component.dispatcher) { EchoPackageReader.readWasmOnly(bytes, verifyChecksums = true) }
        }.getOrElse { err ->
            recordFailedFilePackageLocked(fileName, existingRecord, format, fingerprint, err)
            if (fileStat != null) loadedFileStats[fileName] = fileStat
            return SingleFileOutcome(changed = true, registryDirty = false)
        }

        val manifest = archive.manifest
        if (manifest.extensions.isEmpty() || manifest.extensions.any { packageLoader.isBuiltIn(it.id) }) {
            return SingleFileOutcome(changed = false, registryDirty = false)
        }

        val preservedEntryIds = manifest.extensions
            .filter { entry -> packageLoader.canReuseBootstrappedFileEntryLocked(fileName, archive, entry) }
            .mapTo(linkedSetOf()) { it.id }

        packageLoader.unloadPackageEntriesLocked(manifest.packageId, excludeExtensionIds = preservedEntryIds)
        for (entry in manifest.extensions) {
            if (entry.id in preservedEntryIds) continue
            component.extensionMap[entry.id]?.let { existing ->
                packageLoader.unloadSingleExtensionLocked(existing.id)
            }
        }

        var registryDirty = false
        val resolvedFormat = format ?: EchoPackageFormat.Wasm
        val updatedRecord = InstalledExtensionRecord(
            packageId = manifest.packageId,
            fileName = fileName,
            formatName = resolvedFormat.name,
            installedAtEpochMs = existingRecord?.installedAtEpochMs ?: 0L,
            manifest = manifest,
            storeUrl = existingRecord?.storeUrl,
            storeName = existingRecord?.storeName,
        )
        if (component.installedFileRecords[manifest.packageId] != updatedRecord) {
            component.installedFileRecords[manifest.packageId] = updatedRecord
            registryDirty = true
        }

        val loaded = packageLoader.loadArchiveEntriesLocked(
            archive = archive,
            source = ExtensionInstallSource.File,
            format = resolvedFormat,
            sourceLocation = fileName,
            canUninstall = true,
            rawArchiveBytes = bytes,
            preserveEntryIds = preservedEntryIds,
        )
        loadedFilePackages[fileName] = LoadedOriginRecord(
            fingerprint = fingerprint,
            packageId = manifest.packageId,
            displayLocation = fileName,
            extensionIds = loaded.mapTo(linkedSetOf()) { it.id },
        )
        if (fileStat != null) loadedFileStats[fileName] = fileStat
        return SingleFileOutcome(changed = true, registryDirty = registryDirty)
    }

    private suspend fun recordFailedFilePackageLocked(
        fileName: String,
        existingRecord: InstalledExtensionRecord?,
        format: EchoPackageFormat?,
        fingerprint: String,
        err: Throwable,
    ) {
        val errorMessage = err.message ?: "Failed to read package '$fileName'"
        val errorDetails = err.stackTraceToString()
        val failedIds = linkedSetOf<String>()
        if (existingRecord != null) {
            val manifest = existingRecord.manifest
            for (entry in manifest.extensions) {
                val accountsState = registryStore.readAccounts(entry.id)
                component.recordExtensionLoadFailure(
                    extensionId = entry.id,
                    extensionName = entry.name,
                    extensionVersion = manifest.version,
                    message = errorMessage,
                    details = errorDetails,
                    error = err,
                )
                component.extensionMap[entry.id] = packageLoader.buildManagedExtension(
                    entry = entry,
                    manifest = manifest,
                    packageIdOverride = existingRecord.packageId,
                    source = ExtensionInstallSource.File,
                    format = format,
                    sourceLocation = fileName,
                    state = ExtensionLoadState.Error(message = errorMessage, details = errorDetails),
                    enabled = entry.id !in component.disabledExtensionIds,
                    canUninstall = true,
                    accountsState = accountsState,
                    settingsValues = settingsStore.getAll(entry.id),
                )
                failedIds += entry.id
            }
        } else {
            val syntheticId = "file:$fileName"
            recordBrokenPackageLocked(
                id = syntheticId,
                displayName = fileName,
                source = ExtensionInstallSource.File,
                format = format,
                sourceLocation = fileName,
                canUninstall = true,
                errorMessage = errorMessage,
                errorDetails = errorDetails,
            )
            failedIds += syntheticId
        }
        loadedFilePackages[fileName] = LoadedOriginRecord(
            fingerprint = fingerprint,
            packageId = existingRecord?.packageId ?: "file:$fileName",
            displayLocation = fileName,
            extensionIds = failedIds,
        )
    }

    private fun recordBrokenPackageLocked(
        id: String,
        displayName: String,
        source: ExtensionInstallSource,
        format: EchoPackageFormat?,
        sourceLocation: String,
        canUninstall: Boolean,
        errorMessage: String,
        errorDetails: String = errorMessage,
    ) {
        val shadowedSystem = source == ExtensionInstallSource.SystemInstalled &&
            isShadowedByHigherPriorityOrigin(id, id)
        if (shadowedSystem) return
        component.recordExtensionLoadFailure(
            extensionId = id,
            extensionName = displayName,
            extensionVersion = null,
            message = errorMessage,
            details = errorDetails,
        )
        val entry = EchoExtensionEntry(id = id, name = displayName)
        val manifest = EchoManifest(
            packageId = id,
            version = "0.0.0",
            versionCode = 0,
            runtime = EchoRuntimeKind.Wasm,
            extensions = listOf(entry),
        )
        component.extensionMap[id] = packageLoader.buildManagedExtension(
            entry = entry,
            manifest = manifest,
            source = source,
            format = format,
            sourceLocation = sourceLocation,
            state = ExtensionLoadState.Error(message = errorMessage, details = errorDetails),
            enabled = id !in component.disabledExtensionIds,
            canUninstall = canUninstall,
            accountsState = PersistedExtensionAccounts(),
            settingsValues = emptyMap(),
        )
    }
}

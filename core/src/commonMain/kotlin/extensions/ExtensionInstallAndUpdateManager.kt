package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.platform.currentEpochMillis
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.host.EchoExtensionUpdater
import dev.brahmkshatriya.echo.host.EchoPackageReader
import dev.brahmkshatriya.echo.host.EchoResolvedExtensionCandidate
import dev.brahmkshatriya.echo.host.EchoResolvedSource
import dev.brahmkshatriya.echo.host.EchoResolvedStore
import dev.brahmkshatriya.echo.host.downloadEchoPackageBytes
import dev.brahmkshatriya.echo.host.isEchoUpdateNewer
import dev.brahmkshatriya.echo.host.parseExtensionStoreJson
import dev.brahmkshatriya.echo.host.sha256Hex
import dev.brahmkshatriya.echo.host.toExtensionCandidate
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import dev.brahmkshatriya.webview.WebViewProfile
import io.ktor.client.HttpClient
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Manages extension installation, uninstallation, store subscriptions, catalog resolution,
 * and remote update checks/upgrades for [ExtensionComponent].
 */
internal class ExtensionInstallAndUpdateManager(
    private val component: ExtensionComponent,
    private val registryStore: ExtensionRegistryStore,
    private val packageLoader: ExtensionPackageLoader,
    private val packageScanner: ExtensionPackageScanner,
) {
    private var storeAvailableList: List<AvailableExtension> = emptyList()
    private val updateCheckLock = Mutex()

    var savedStores by mutableStateOf<List<SavedExtensionStore>>(emptyList())
        private set

    var isCheckingUpdates by mutableStateOf(false)
        private set

    var availableUpdates by mutableStateOf<Map<String, EchoAvailableUpdate>>(emptyMap())
        private set

    var updatingPackageIds by mutableStateOf<Set<String>>(emptySet())
        private set

    var availableExtensions by mutableStateOf<List<AvailableExtension>>(emptyList())
        private set

    var installingPackageIds by mutableStateOf<Set<String>>(emptySet())
        private set

    fun applyRemoteMirrorState(
        savedStores: List<SavedExtensionStore>,
        isCheckingUpdates: Boolean,
        availableUpdates: Map<String, EchoAvailableUpdate>,
        updatingPackageIds: Set<String>,
        availableExtensions: List<AvailableExtension>,
        installingPackageIds: Set<String>,
    ) {
        this.savedStores = savedStores
        this.isCheckingUpdates = isCheckingUpdates
        this.availableUpdates = availableUpdates
        this.updatingPackageIds = updatingPackageIds
        this.availableExtensions = availableExtensions
        this.installingPackageIds = installingPackageIds
    }

    fun restoreSavedStoresOnUi(stores: List<SavedExtensionStore>) {
        savedStores = stores
    }

    fun pruneStaleUpdatesOnUi(installedByPackage: Map<String, ManagedExtension>) {
        if (availableUpdates.isEmpty()) return
        val pruned = availableUpdates.filter { [pkgId, update] ->
            val installed = installedByPackage[pkgId] ?: return@filter false
            isEchoUpdateNewer(
                currentVersion = installed.version,
                currentVersionCode = installed.versionCode,
                remoteVersion = update.latestVersion,
                remoteVersionCode = update.latestVersionCode,
            )
        }
        if (pruned.size != availableUpdates.size) {
            availableUpdates = pruned
        }
    }

    suspend fun setCachedStoreExtensionsLocked(items: List<AvailableExtension>) {
        storeAvailableList = items
        publishAvailableExtensionsLocked()
    }

    suspend fun publishAvailableExtensionsLocked() {
        val merged = storeAvailableList.distinctBy { it.id }
        withContext(component.uiDispatcher) { availableExtensions = merged }
    }

    suspend fun checkForUpdates(force: Boolean = true): Result<Map<String, EchoAvailableUpdate>> =
        component.runDetached {
            updateCheckLock.withLock {
                if (component.isClosed) return@withLock Result.success(emptyMap())
                val nowMs = currentEpochMillis()
                if (!force && !isAutoUpdateCheckDue(nowMs)) {
                    val cached = withContext(component.uiDispatcher) { availableUpdates }
                    return@withLock Result.success(cached)
                }
                withContext(component.uiDispatcher) { isCheckingUpdates = true }
                try {
                    runCatchingNonCancellation { fetchAndApplyUpdates(nowMs) }
                } finally {
                    withContext(NonCancellable + component.uiDispatcher) {
                        isCheckingUpdates = false
                    }
                }
            }
        }

    suspend fun refreshExtensionsAndUpdates(): Result<Unit> =
        runCatchingNonCancellation {
            component.rescanSystemExtensions().getOrThrow()
            checkForUpdates(force = true).exceptionOrNull()?.let { throw it }
        }

    suspend fun updateExtensionPackage(packageId: String): Result<List<ManagedExtension>> =
        component.runDetached {
            val update = withContext(component.uiDispatcher) { availableUpdates[packageId] }
                ?: return@runDetached Result.failure(IllegalStateException("No update available for '$packageId'"))
            val alreadyUpdating = withContext(component.uiDispatcher) {
                if (packageId in updatingPackageIds) true else {
                    updatingPackageIds += packageId
                    false
                }
            }
            if (alreadyUpdating) {
                return@runDetached Result.failure(IllegalStateException("Update already in progress for '$packageId'"))
            }
            try {
                runCatchingNonCancellation {
                    val existingRecord = component.lifecycleLock.withLock { component.installedFileRecords[packageId] }
                    val bytes = withUpdater { updater -> updater.downloadUpdateBytes(update) }
                    val loaded = installFromBytes(
                        fileName = update.fileName,
                        bytes = bytes,
                        storeUrl = existingRecord?.storeUrl,
                        storeName = existingRecord?.storeName,
                    ).getOrThrow()
                    withContext(component.uiDispatcher) {
                        availableUpdates -= packageId
                    }
                    loaded
                }.onFailure { error ->
                    component.setLastErrorOnUi(error.message ?: "Failed to update '${update.fileName}'")
                }
            } finally {
                withContext(NonCancellable + component.uiDispatcher) {
                    updatingPackageIds -= packageId
                }
            }
        }

    suspend fun updateAllExtensions(): Result<Unit> =
        component.runDetachedCatching {
            val pendingPackageIds = withContext(component.uiDispatcher) {
                component.updatableExtensions.map { it.second.packageId }
            }
            var firstFailure: Throwable? = null
            for (pkgId in pendingPackageIds) {
                updateExtensionPackage(pkgId).onFailure { err ->
                    if (firstFailure == null) firstFailure = err
                }
            }
            firstFailure?.let { throw it }
        }

    suspend fun installFromBytes(
        fileName: String,
        bytes: ByteArray,
        storeUrl: String? = null,
        storeName: String? = null,
    ): Result<List<ManagedExtension>> =
        component.runLockedCatching(errorFallback = "Failed to install $fileName") {
            component.initializeIfNeededLocked()
            val archive = EchoPackageReader.read(bytes, verifyChecksums = true)
            val manifest = archive.manifest
            require(manifest.protocolVersion == ECHO_BRIDGE_PROTOCOL_VERSION) {
                "Incompatible extension '${manifest.packageId}' (protocol v${manifest.protocolVersion}, " +
                    "Echo requires v$ECHO_BRIDGE_PROTOCOL_VERSION). Update or rebuild it"
            }
            require(manifest.extensions.isNotEmpty()) {
                "Package '${manifest.packageId}' contains no declared extensions"
            }

            // Prevent overwriting built-in IDs.
            for (entry in manifest.extensions) {
                val existing = component.extensionMap[entry.id]
                if (existing != null && existing.source == ExtensionInstallSource.BuiltIn) {
                    error("Extension '${entry.id}' conflicts with built-in '${existing.name}'")
                }
            }

            val inferredFormat = EchoPackageFormat.fromFileName(fileName) ?: EchoPackageFormat.Wasm
            val targetFileName = EchoPackageFormat.packageFileName(
                packageId = manifest.packageId,
                extensionIds = manifest.extensions.map { e -> e.id },
                version = manifest.version,
                format = inferredFormat,
            )

            // Write new archive to disk BEFORE unloading or deleting the old working version so
            // disk-full / I/O errors never leave the user without a working package.
            val oldRecord = component.installedFileRecords[manifest.packageId]
            writePackageFileSafely(
                targetFileName = targetFileName,
                bytes = bytes,
                overwritingExisting = oldRecord?.fileName == targetFileName,
            )

            // Unload existing entries for this package (and any shadowed extension IDs).
            val previouslySelectedId = withContext(component.uiDispatcher) { component.selectedContentExtensionId }
            val previousSelectedHandle = previouslySelectedId?.let { component.extensionMap[it]?.handle }
            val newExtensionIds = manifest.extensions.mapTo(hashSetOf()) { it.id }
            val droppedExtensionIds = component.extensionMap.values
                .filter { it.packageId == manifest.packageId && it.id !in newExtensionIds }
                .map { it.id }
            packageLoader.unloadPackageEntriesLocked(manifest.packageId)
            for (entry in manifest.extensions) {
                component.extensionMap[entry.id]?.let { existing ->
                    packageLoader.unloadSingleExtensionLocked(existing.id)
                }
            }
            var removedDroppedMetadata = false
            for (droppedId in droppedExtensionIds) {
                component.extensionMap.remove(droppedId)
                component.disabledExtensionIds.remove(droppedId)
                if (component.cachedWasmMetadata.remove(droppedId) != null) {
                    removedDroppedMetadata = true
                }
            }
            if (removedDroppedMetadata) {
                registryStore.persistCachedWasmMetadata(component.cachedWasmMetadata)
            }
            if (oldRecord != null && oldRecord.fileName != targetFileName) {
                packageScanner.removeInstalledFileTracking(oldRecord.fileName)
                packageLoader.packageFiles.delete(KmpStorageArea.Persistent, oldRecord.fileName)
            }

            val record = InstalledExtensionRecord(
                packageId = manifest.packageId,
                fileName = targetFileName,
                formatName = inferredFormat.name,
                installedAtEpochMs = currentEpochMillis(),
                manifest = manifest,
                storeUrl = storeUrl?.trim()?.takeIf(String::isNotEmpty),
                storeName = storeName?.trim()?.takeIf(String::isNotEmpty),
            )
            component.installedFileRecords[manifest.packageId] = record
            registryStore.persistInstalledRecords(component.installedFileRecords.values)

            // Re-enable entries of newly installed package explicitly.
            manifest.extensions.forEach { component.disabledExtensionIds.remove(it.id) }
            registryStore.persistDisabledIds(component.disabledExtensionIds)

            val loaded = packageLoader.loadArchiveEntriesLocked(
                archive = archive,
                source = ExtensionInstallSource.File,
                format = inferredFormat,
                sourceLocation = targetFileName,
                canUninstall = true,
                rawArchiveBytes = bytes,
            )
            for (ext in loaded) {
                component.clearLyricsCacheIfApplicable(ext)
            }
            packageScanner.loadedFilePackages[targetFileName] = LoadedOriginRecord(
                fingerprint = sha256Hex(bytes),
                packageId = manifest.packageId,
                displayLocation = targetFileName,
                extensionIds = loaded.mapTo(linkedSetOf()) { it.id },
            )
            packageScanner.recordInstalledFileStat(targetFileName)
            component.ensureValidContentSelectionLocked(
                previouslySelectedId = previouslySelectedId,
                previousSelectedHandle = previousSelectedHandle,
            )
            component.publishStateLocked()
            loaded
        }

    private suspend fun writePackageFileSafely(
        targetFileName: String,
        bytes: ByteArray,
        overwritingExisting: Boolean,
    ) {
        if (!overwritingExisting) {
            packageLoader.packageFiles.writeBytes(KmpStorageArea.Persistent, targetFileName, bytes)
            return
        }
        val stagingFileName = "$targetFileName.staging.${currentEpochMillis()}.tmp"
        try {
            packageLoader.packageFiles.writeBytes(KmpStorageArea.Persistent, stagingFileName, bytes)
            packageLoader.packageFiles.writeBytes(KmpStorageArea.Persistent, targetFileName, bytes)
        } finally {
            runCatchingNonCancellation {
                packageLoader.packageFiles.delete(KmpStorageArea.Persistent, stagingFileName)
            }
        }
    }

    suspend fun installFromPath(path: String): Result<List<ManagedExtension>> =
        runCatchingNonCancellation {
            val picked = readLocalExtensionFile(path.trim())
            installFromBytes(picked.fileName, picked.bytes).getOrThrow()
        }

    suspend fun installLocalFilePath(
        path: String,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result<List<ManagedExtension>> =
        runCatchingNonCancellation {
            val picked = readLocalExtensionFile(path.trim())
            val resolved = resolveLocalFiles(listOf(picked)).getOrThrow()
            installResolvedSource(resolved, onProgress)
        }

    suspend fun installFromUrl(url: String): Result<List<ManagedExtension>> =
        runCatchingNonCancellation {
            val cleanUrl = url.trim()
            require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
                "URL must start with http:// or https://"
            }
            val bytes = downloadEchoPackageBytes(cleanUrl)
            val fileName = cleanUrl.substringBefore('?').substringAfterLast('/').ifBlank { "extension.ewasm" }
            installFromBytes(fileName, bytes).getOrThrow()
        }

    suspend fun resolveInstallSource(input: String): Result<EchoResolvedSource> =
        withContext(component.dispatcher) {
            runCatchingNonCancellation {
                withUpdater { updater -> updater.resolveInstallSource(input) }
            }
        }

    suspend fun resolveLocalFiles(files: List<PickedExtensionFile>): Result<EchoResolvedSource> =
        withContext(component.dispatcher) {
            runCatchingNonCancellation { resolveLocalFilesBlocking(files) }
        }

    suspend fun resolveLocalFilePaths(paths: List<String>): Result<EchoResolvedSource> =
        withContext(component.dispatcher) {
            runCatchingNonCancellation {
                val cleaned = paths.map(String::trim).filter(String::isNotEmpty)
                require(cleaned.isNotEmpty()) { "No files selected" }
                val picked = cleaned.map { readLocalExtensionFile(it) }
                resolveLocalFilesBlocking(picked)
            }
        }

    private fun resolveLocalFilesBlocking(files: List<PickedExtensionFile>): EchoResolvedSource {
        require(files.isNotEmpty()) { "No files selected" }
        val packageCandidates = mutableListOf<EchoResolvedExtensionCandidate>()
        val parsedStores = mutableListOf<EchoResolvedStore>()

        for (file in files) {
            inspectLocalFile(file, packageCandidates, parsedStores)
        }

        if (parsedStores.size == 1 && packageCandidates.isEmpty()) {
            return EchoResolvedSource.Store(parsedStores.first())
        }
        val combined = (packageCandidates + parsedStores.flatMap { it.entries })
            .distinctBy { it.packageId }
        require(combined.isNotEmpty()) { "No compatible Echo extensions found in selected file(s)" }
        return EchoResolvedSource.Packages(combined)
    }

    private fun inspectLocalFile(
        file: PickedExtensionFile,
        packageCandidates: MutableList<EchoResolvedExtensionCandidate>,
        parsedStores: MutableList<EchoResolvedStore>,
    ) {
        val trimmedName = file.fileName.trim()
        val directArchive = runCatchingNonCancellation {
            EchoPackageReader.inspectPackageOrZip(
                fileName = trimmedName,
                bytes = file.bytes,
                verifyChecksums = true,
            )
        }.getOrNull()
        if (directArchive != null) {
            packageCandidates += directArchive.map { it.toExtensionCandidate() }
            return
        }

        val storeJson = runCatchingNonCancellation {
            parseExtensionStoreJson(
                rawJson = file.bytes.decodeToString(),
                storeUrl = "",
            )
        }.getOrNull()
        if (storeJson != null && storeJson.entries.isNotEmpty()) {
            parsedStores += storeJson
            return
        }
        error("Unsupported or invalid extension file: $trimmedName")
    }

    suspend fun saveExtensionStore(store: EchoResolvedStore) {
        val cleanUrl = store.storeUrl.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            return
        }
        component.runDetached {
            component.lifecycleLock.withLock {
                val now = currentEpochMillis()
                val existingList = withContext(component.uiDispatcher) { savedStores }
                val existing = existingList.firstOrNull { it.url == cleanUrl }
                val entry = SavedExtensionStore(
                    url = cleanUrl,
                    name = store.name.ifBlank { existing?.name ?: "Extension Store" },
                    description = store.description ?: existing?.description,
                    iconUrl = store.iconUrl ?: existing?.iconUrl,
                    addedAtEpochMs = existing?.addedAtEpochMs ?: now,
                )
                val updatedStores = existingList.filterNot { it.url == cleanUrl } + entry
                registryStore.persistSavedStores(updatedStores)
                withContext(component.uiDispatcher) { savedStores = updatedStores }

                val remainingOther = storeAvailableList.filterNot { it.storeUrl == cleanUrl }
                val storeEntries = store.entries.map { it.toAvailableExtension(store) }
                storeAvailableList = (remainingOther + storeEntries).distinctBy { it.id }
                registryStore.persistCachedStoreExtensions(storeAvailableList)
                publishAvailableExtensionsLocked()
            }
        }
    }

    suspend fun removeExtensionStore(storeUrl: String) {
        val cleanUrl = storeUrl.trim()
        component.runDetached {
            component.lifecycleLock.withLock {
                val existingList = withContext(component.uiDispatcher) { savedStores }
                val updatedStores = existingList.filterNot { it.url == cleanUrl }
                if (updatedStores.size != existingList.size) {
                    registryStore.persistSavedStores(updatedStores)
                    withContext(component.uiDispatcher) { savedStores = updatedStores }
                }

                val updatedAvailable = storeAvailableList.filterNot { it.storeUrl == cleanUrl }
                if (updatedAvailable.size != storeAvailableList.size) {
                    storeAvailableList = updatedAvailable
                    registryStore.persistCachedStoreExtensions(updatedAvailable)
                    publishAvailableExtensionsLocked()
                }

                clearStoreProvenanceLocked(cleanUrl)
            }
        }
    }

    private suspend fun clearStoreProvenanceLocked(cleanUrl: String) {
        var recordsDirty = false
        for (entry in component.installedFileRecords.entries.toList()) {
            if (entry.value.storeUrl != cleanUrl) continue
            component.installedFileRecords[entry.key] = entry.value.copy(
                storeUrl = null,
                storeName = null,
            )
            recordsDirty = true
        }
        if (recordsDirty) {
            registryStore.persistInstalledRecords(component.installedFileRecords.values)
        }
    }

    suspend fun installResolvedCandidates(
        candidates: List<EchoResolvedExtensionCandidate>,
        saveStore: EchoResolvedStore? = null,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result<List<ManagedExtension>> =
        component.runDetachedCatching(errorFallback = "Failed to install extension(s)") {
            if (saveStore != null) {
                onProgress(0, candidates.size, saveStore.name.ifBlank { "store" }, "Saving store")
                saveExtensionStore(saveStore)
            }
            withUpdater { updater ->
                val installed = mutableListOf<ManagedExtension>()
                for ([index, candidate] in candidates.withIndex()) {
                    installed += installSingleCandidate(
                        updater = updater,
                        index = index,
                        total = candidates.size,
                        candidate = candidate,
                        saveStore = saveStore,
                        onProgress = onProgress,
                    )
                }
                installed
            }
        }

    private suspend fun installSingleCandidate(
        updater: EchoExtensionUpdater,
        index: Int,
        total: Int,
        candidate: EchoResolvedExtensionCandidate,
        saveStore: EchoResolvedStore?,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit,
    ): List<ManagedExtension> {
        if (candidate.localBytes == null) {
            onProgress(index, total, candidate.name, "Downloading")
        }
        val [fileName, bytes] = updater.downloadCandidateBytes(candidate)
        val isUpdate = component.lifecycleLock.withLock {
            component.extensionMap.values.any { ext ->
                ext.packageId == candidate.packageId || ext.id == candidate.id
            }
        }
        onProgress(index, total, candidate.name, if (isUpdate) "Updating" else "Installing")
        return installFromBytes(
            fileName = fileName,
            bytes = bytes,
            storeUrl = saveStore?.storeUrl ?: candidate.storeUrl,
            storeName = saveStore?.name ?: candidate.storeName,
        ).getOrThrow()
    }

    suspend fun installFromSource(
        input: String,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result<List<ManagedExtension>> =
        component.runDetachedCatching(errorFallback = "Failed to install extension from '$input'") {
            val resolved = resolveInstallSource(input).getOrThrow()
            installResolvedSource(resolved, onProgress)
        }

    suspend fun installAvailableExtension(extension: AvailableExtension): Result<List<ManagedExtension>> =
        component.runDetached {
            val alreadyInstalling = withContext(component.uiDispatcher) {
                if (extension.packageId in installingPackageIds) true else {
                    installingPackageIds += extension.packageId
                    false
                }
            }
            if (alreadyInstalling) {
                return@runDetached Result.failure(
                    IllegalStateException("Install already in progress for '${extension.packageId}'"),
                )
            }
            try {
                val candidate = EchoResolvedExtensionCandidate(
                    id = extension.id,
                    packageId = extension.packageId,
                    name = extension.name,
                    description = extension.description,
                    version = extension.version,
                    versionCode = extension.versionCode,
                    runtime = extension.runtime,
                    iconUrl = extension.iconPath,
                    author = extension.author,
                    tags = extension.tags,
                    storeUrl = extension.storeUrl,
                    storeName = extension.repositoryName,
                    downloadUrl = extension.downloadUrl ?: extension.sourceUrl,
                    fileName = extension.fileName ?: "${extension.id}-${extension.version}.ewasm",
                    expectedSha256 = extension.expectedSha256,
                    repoOrUpdateUrl = extension.sourceUrl,
                    adultContent = extension.adultContent,
                )
                installResolvedCandidates(listOf(candidate), saveStore = null)
            } finally {
                withContext(NonCancellable + component.uiDispatcher) {
                    installingPackageIds -= extension.packageId
                }
            }
        }

    suspend fun uninstallByIdOrPackage(idOrPackageId: String): Result<String> =
        runCatchingNonCancellation {
            val query = idOrPackageId.trim()
            require(query.isNotEmpty()) { "Extension ID or package ID must not be blank" }
            component.initialize()
            val matchedPackageId = component.lifecycleLock.withLock {
                findInstalledPackageIdLocked(query)
            } ?: error("Installed extension '$query' not found")
            uninstallFilePackage(matchedPackageId).getOrThrow()
            matchedPackageId
        }

    private fun findInstalledPackageIdLocked(query: String): String? {
        if (query in component.installedFileRecords) return query
        return component.extensionMap.values.firstOrNull {
            it.id.equals(query, ignoreCase = true) ||
                it.packageId.equals(query, ignoreCase = true)
        }?.packageId
    }

    suspend fun uninstallFilePackage(packageId: String): Result<Unit> =
        component.runLockedCatching {
            val entries = component.extensionMap.values.filter { it.packageId == packageId }
            val record = component.installedFileRecords[packageId]
                ?: error("Package '$packageId' is not a user-installed File package")
            require(entries.none { !it.canUninstall }) {
                "Package '$packageId' cannot be uninstalled"
            }
            packageLoader.unloadPackageEntriesLocked(packageId)
            val profilesToDelete = linkedSetOf<String>()
            var removedCachedWasm = false
            for (entry in entries) {
                val id = entry.id
                component.extensionMap.remove(id)
                component.disabledExtensionIds.remove(id)
                component.permissionPolicies.remove(id)
                component.linkPolicies.remove(id)
                if (component.cachedWasmMetadata.remove(id) != null) {
                    removedCachedWasm = true
                }
                component.extensionWebViewProfiles.remove(id)?.let { profilesToDelete.addAll(it) }
                runCatchingNonCancellation { component.database.feedCache.clearExtension(id) }
                runCatchingNonCancellation { component.database.feedPreferences.clearExtension(id) }
                runCatchingNonCancellation { component.database.trackPreferences.clearExtension(id) }
                runCatchingNonCancellation { component.backgrounds.clearExtensionCache(id) }
                runCatchingNonCancellation { component.database.lyricsCache.clearExtension(id) }
            }
            if (removedCachedWasm) {
                registryStore.persistCachedWasmMetadata(component.cachedWasmMetadata)
            }
            if (profilesToDelete.isNotEmpty()) {
                val deleter = EchoWebViewProfileDeleter.deleteProfile
                val externalDeleter = component.externalWebViewProfileDeleter
                for (scopedName in profilesToDelete) {
                    if (deleter != null) {
                        runCatchingNonCancellation { deleter(WebViewProfile.Persistent(scopedName)) }
                    }
                    if (externalDeleter != null) {
                        runCatchingNonCancellation { externalDeleter(scopedName) }
                    }
                }
                registryStore.persistWebViewProfiles(component.extensionWebViewProfiles)
            }
            packageLoader.removePackageCachesLocked(packageId)
            packageScanner.removeInstalledFileTracking(record.fileName)
            component.installedFileRecords.remove(packageId)
            packageLoader.packageFiles.delete(KmpStorageArea.Persistent, record.fileName)
            registryStore.persistInstalledRecords(component.installedFileRecords.values)
            registryStore.persistDisabledIds(component.disabledExtensionIds)
            registryStore.persistPermissionPolicies(component.permissionPolicies)
            registryStore.persistLinkPolicies(component.linkPolicies)
            packageScanner.scanSystemPackagesLocked()
            component.ensureValidContentSelectionLocked()
            component.publishStateLocked()
            component.schedulePruneUnusedWasmRuntimesLocked()
        }

    private suspend fun isAutoUpdateCheckDue(nowMs: Long): Boolean {
        val lastCheckMs = registryStore.getLastUpdateCheckEpochMs()
        return lastCheckMs <= 0L || (nowMs - lastCheckMs) >= AUTO_UPDATE_CHECK_INTERVAL_MS
    }

    private suspend fun fetchAndApplyUpdates(nowMs: Long): Map<String, EchoAvailableUpdate> {
        val packageTargets = collectUpdateTargets()
        val currentStores = withContext(component.uiDispatcher) { savedStores }
        val storeUrlsToFetch = (currentStores.map { it.url } + packageTargets.mapNotNull { it.second }).distinct()

        if (packageTargets.isEmpty() && storeUrlsToFetch.isEmpty()) {
            withContext(component.uiDispatcher) { availableUpdates = emptyMap() }
            registryStore.putLastUpdateCheckEpochMs(nowMs)
            return emptyMap()
        }

        val found = withUpdater { updater ->
            val fetchedStores = fetchStoresConcurrently(updater, storeUrlsToFetch)
            if (fetchedStores.isNotEmpty()) {
                refreshSavedStores(fetchedStores)
            }
            val storeBackedUpdates = packageTargets
                .mapNotNull { [manifest, storeUrl] ->
                    if (storeUrl == null) return@mapNotNull null
                    val store = fetchedStores[storeUrl] ?: return@mapNotNull null
                    updater.checkForStoreUpdate(manifest, store)
                }
                .associateBy { it.packageId }
            val directUpdates = checkDirectUpdatesConcurrently(updater, packageTargets)
            directUpdates + storeBackedUpdates
        }
        withContext(component.uiDispatcher) { availableUpdates = found }
        registryStore.putLastUpdateCheckEpochMs(nowMs)
        return found
    }

    private suspend fun collectUpdateTargets(): List<Pair<EchoManifest, String?>> =
        component.lifecycleLock.withLock {
            component.extensionMap.values
                .filter { it.source != ExtensionInstallSource.BuiltIn }
                .distinctBy { it.packageId }
                .map { ext ->
                    val storeUrl = component.installedFileRecords[ext.packageId]?.storeUrl
                        ?.trim()?.takeIf(String::isNotEmpty)
                    ext.manifest to storeUrl
                }
        }

    private suspend fun fetchStoresConcurrently(
        updater: EchoExtensionUpdater,
        storeUrls: List<String>,
    ): Map<String, EchoResolvedStore> = coroutineScope {
        storeUrls.map { url ->
            async {
                url to runCatchingNonCancellation { updater.fetchExtensionStore(url) }.getOrNull()
            }
        }.awaitAll().mapNotNull { [url, store] ->
            if (store != null) url to store else null
        }.toMap()
    }

    private suspend fun checkDirectUpdatesConcurrently(
        updater: EchoExtensionUpdater,
        packageTargets: List<Pair<EchoManifest, String?>>,
    ): Map<String, EchoAvailableUpdate> = coroutineScope {
        packageTargets
            .filter { it.second == null }
            .map { [manifest, _] ->
                async {
                    runCatchingNonCancellation { updater.checkForUpdate(manifest) }.getOrNull()
                }
            }
            .awaitAll()
            .filterNotNull()
            .associateBy { it.packageId }
    }

    private inline fun <T> withUpdater(block: (EchoExtensionUpdater) -> T): T {
        val httpClient = HttpClient {
            expectSuccess = false
            followRedirects = true
        }
        return try {
            block(EchoExtensionUpdater(httpClient = httpClient))
        } finally {
            httpClient.close()
        }
    }

    private suspend fun refreshSavedStores(
        fetchedStores: Map<String, EchoResolvedStore>,
    ) {
        component.lifecycleLock.withLock {
            val liveStores = withContext(component.uiDispatcher) { savedStores }
            if (liveStores.isEmpty()) return@withLock
            var storesChanged = false
            val updatedSaved = liveStores.map { saved ->
                val fetched = fetchedStores[saved.url] ?: return@map saved
                val next = saved.copy(
                    name = fetched.name.ifBlank { saved.name },
                    description = fetched.description ?: saved.description,
                    iconUrl = fetched.iconUrl ?: saved.iconUrl,
                )
                if (next != saved) storesChanged = true
                next
            }
            if (storesChanged) {
                registryStore.persistSavedStores(updatedSaved)
                withContext(component.uiDispatcher) { savedStores = updatedSaved }
            }
            val updatedUrls = updatedSaved.mapTo(hashSetOf()) { it.url }
            val retainedOld = storeAvailableList.filter { item ->
                val url = item.storeUrl
                url != null && url in updatedUrls && url !in fetchedStores
            }
            val refreshed = updatedSaved.flatMap { saved ->
                val fetched = fetchedStores[saved.url] ?: return@flatMap emptyList()
                fetched.entries.map { it.toAvailableExtension(fetched) }
            }
            storeAvailableList = (refreshed + retainedOld).distinctBy { it.id }
            registryStore.persistCachedStoreExtensions(storeAvailableList)
            publishAvailableExtensionsLocked()
        }
    }

    private suspend fun installResolvedSource(
        resolved: EchoResolvedSource,
        onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit,
    ): List<ManagedExtension> = when (resolved) {
        is EchoResolvedSource.Store -> installResolvedCandidates(
            candidates = resolved.store.entries,
            saveStore = resolved.store,
            onProgress = onProgress,
        ).getOrThrow()
        is EchoResolvedSource.Packages -> installResolvedCandidates(
            candidates = resolved.candidates,
            saveStore = null,
            onProgress = onProgress,
        ).getOrThrow()
    }

    private fun categoryCapabilities(category: String?): Set<Capability> = when (category?.trim()?.lowercase()) {
        "content" -> setOf(
            Capability.HomeFeed,
            Capability.LibraryFeed,
            Capability.SearchFeed,
            Capability.TrackLoad,
            Capability.TrackStream,
        )
        "tracker" -> setOf(Capability.Tracker)
        "lyrics" -> setOf(Capability.LyricsForTrack)
        else -> emptySet()
    }

    private fun EchoResolvedExtensionCandidate.toAvailableExtension(store: EchoResolvedStore): AvailableExtension {
        val resolvedDownload = downloadUrl?.trim()?.takeIf(String::isNotEmpty)
        val resolvedSource = resolvedDownload ?: repoOrUpdateUrl?.trim()?.takeIf(String::isNotEmpty) ?: store.storeUrl
        return AvailableExtension(
            id = id,
            packageId = packageId,
            name = name,
            description = description,
            version = version,
            versionCode = versionCode ?: 0,
            runtime = runtime,
            capabilities = categoryCapabilities(category),
            author = author,
            repositoryName = store.name,
            sourceUrl = resolvedSource,
            iconPath = iconUrl,
            tags = tags,
            storeUrl = store.storeUrl,
            downloadUrl = resolvedDownload,
            expectedSha256 = expectedSha256,
            fileName = fileName,
            adultContent = adultContent,
        )
    }
}

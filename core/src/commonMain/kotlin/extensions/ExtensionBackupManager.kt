package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.currentEpochMillis
import dev.brahmkshatriya.echo.host.EchoSettingsStore
import dev.brahmkshatriya.echo.host.isZipArchiveBytes
import dev.brahmkshatriya.echo.host.readEchoZipArchive
import dev.brahmkshatriya.echo.host.writeEchoZipArchive
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.sandbox.normalizeEchoStoragePath
import dev.brahmkshatriya.kmpstorage.KmpFileStorage
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import kotlin.io.encoding.Base64
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val ECHO_BACKUP_FORMAT_VERSION: Int = 1
private const val BACKUP_MANIFEST_PATH: String = "backup-manifest.json"
private const val APP_SETTINGS_PATH: String = "app/settings.json"
private const val APP_SEED_IMAGE_PATH: String = "app/theme-seed-image.bin"
private const val EXT_SETTINGS_PATH: String = "settings.json"
private const val EXT_STORAGE_PREFIX: String = "storage/ext/"
private const val SHARED_STORAGE_PREFIX: String = "storage/shared/"
private const val EXT_DB_PREFIX: String = "db/ext/"
private const val SHARED_DB_PREFIX: String = "db/shared/"
private const val UNIFIED_EXTENSIONS_PREFIX: String = "extensions/"
private const val UNIFIED_PACKAGES_PREFIX: String = "packages/"
private const val MAX_STORAGE_WALK_DEPTH: Int = 32

@Serializable
enum class EchoBackupScope {
    Extension,
    Unified,
}

@Serializable
data class EchoBackupManifest(
    val formatVersion: Int = ECHO_BACKUP_FORMAT_VERSION,
    val scope: EchoBackupScope,
    val extensionId: String? = null,
    val packageId: String? = null,
    val extensionName: String? = null,
    val createdAtEpochMs: Long = 0L,
)

@Serializable
data class ExtensionBackupMetadata(
    val extensionId: String,
    val packageId: String,
    val name: String? = null,
)

@Serializable
data class ExtensionBackupImportResult(
    val settingsCount: Int = 0,
    val storageFileCount: Int = 0,
    val databaseFileCount: Int = 0,
)

@Serializable
data class UnifiedBackupImportResult(
    val appSettingsJson: String? = null,
    val themeSeedImageBase64: String? = null,
    val restoredExtensionCount: Int = 0,
    val totalSettingsCount: Int = 0,
    val totalStorageFileCount: Int = 0,
    val totalDatabaseFileCount: Int = 0,
)

/**
 * Exports and restores ZIP backup archives for individual extensions (settings + persistent
 * `EchoStorage` files + persistent SQLite databases) and unified Echo backups (app settings +
 * all extensions).
 */
internal class ExtensionBackupManager(
    private val component: ExtensionComponent,
    private val registryStore: ExtensionRegistryStore,
    private val settingsStore: EchoSettingsStore,
    private val packageLoader: ExtensionPackageLoader,
    private val onCancelAccountSync: suspend (String) -> Unit = {},
) {
    private val backupJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportExtensionBackup(extensionId: String): ByteArray =
        withContext(component.dispatcher) {
            val ext = component.lifecycleLock.withLock {
                component.extensionMap[extensionId] ?: error("Unknown extension '$extensionId'")
            }
            val safePkg = validateSafeExtensionIdentifier(ext.packageId, "packageId")
            val safeExt = validateSafeExtensionIdentifier(ext.id, "extensionId")
            val entries = linkedMapOf<String, ByteArray>()

            val manifest = EchoBackupManifest(
                formatVersion = ECHO_BACKUP_FORMAT_VERSION,
                scope = EchoBackupScope.Extension,
                extensionId = ext.id,
                packageId = ext.packageId,
                extensionName = ext.name,
                createdAtEpochMs = currentEpochMillis(),
            )
            entries[BACKUP_MANIFEST_PATH] = backupJson.encodeToString(manifest).encodeToByteArray()

            val exportableSettings = readExportableSettings(ext.id, ext.settingsValues, ext.settingsSchema)
            if (exportableSettings.isNotEmpty()) {
                entries[EXT_SETTINGS_PATH] = registryStore.encodeSettingsPretty(exportableSettings).encodeToByteArray()
            }

            collectScopedPersistentFiles(
                scopeNamespace = "ext/$safePkg/$safeExt",
                entryPrefix = EXT_STORAGE_PREFIX,
                out = entries,
            )
            collectScopedPersistentFiles(
                scopeNamespace = "shared/$safePkg",
                entryPrefix = SHARED_STORAGE_PREFIX,
                out = entries,
            )

            for ([name, bytes] in readBackupDatabaseFiles(component.storage, listOf("ext_${safePkg}_${safeExt}_"))) {
                entries["$EXT_DB_PREFIX$name"] = bytes
            }
            for ([name, bytes] in readBackupDatabaseFiles(component.storage, listOf("shared_${safePkg}_"))) {
                entries["$SHARED_DB_PREFIX$name"] = bytes
            }

            writeEchoZipArchive(entries)
        }

    suspend fun importExtensionBackup(
        extensionId: String,
        zipBytes: ByteArray,
    ): Result<ExtensionBackupImportResult> =
        component.runLockedCatching(errorFallback = "Failed to import extension backup") {
            val archiveEntries = parseBackupZip(zipBytes)
            val manifest = parseBackupManifest(archiveEntries)
            validateExtensionImportManifest(manifest, extensionId)

            val target = component.extensionMap[extensionId] ?: error("Unknown extension '$extensionId'")
            val safePkg = validateSafeExtensionIdentifier(target.packageId, "packageId")
            val safeExt = validateSafeExtensionIdentifier(target.id, "extensionId")

            val restoredSettings = archiveEntries[EXT_SETTINGS_PATH]?.let {
                registryStore.decodeSettingsMap(it.decodeToString())
            } ?: emptyMap()
            val extStorageFiles = extractPrefixedEntries(archiveEntries, EXT_STORAGE_PREFIX)
            val sharedStorageFiles = extractPrefixedEntries(archiveEntries, SHARED_STORAGE_PREFIX)
            val extDbFiles = extractPrefixedEntries(archiveEntries, EXT_DB_PREFIX)
            val sharedDbFiles = extractPrefixedEntries(archiveEntries, SHARED_DB_PREFIX)
            val touchesShared = sharedStorageFiles.isNotEmpty() || sharedDbFiles.isNotEmpty()

            val affectedExtensions = if (touchesShared) {
                component.extensionMap.values.filter { it.packageId == target.packageId }
            } else {
                listOf(target)
            }
            val enabledBefore = affectedExtensions.filter { it.enabled }.map { it.id }

            if (touchesShared) {
                packageLoader.unloadPackageEntriesLocked(target.packageId)
            } else {
                packageLoader.unloadSingleExtensionLocked(target.id)
            }

            val updatedSettings = replaceNonSecretSettings(
                extensionId = target.id,
                schema = target.settingsSchema,
                restored = restoredSettings,
            )
            replaceScopedPersistentFiles("ext/$safePkg/$safeExt", extStorageFiles)
            if (touchesShared) {
                replaceScopedPersistentFiles("shared/$safePkg", sharedStorageFiles)
            }
            replaceBackupDatabaseFiles(
                storage = component.storage,
                prefixes = listOf("ext_${safePkg}_${safeExt}_"),
                files = extDbFiles,
            )
            if (touchesShared) {
                replaceBackupDatabaseFiles(
                    storage = component.storage,
                    prefixes = listOf("shared_${safePkg}_"),
                    files = sharedDbFiles,
                )
            }

            component.extensionMap[target.id]?.let { latest ->
                component.extensionMap[target.id] = latest.copy(settingsValues = updatedSettings)
            }
            component.clearLyricsCacheIfApplicable(target)

            reloadRestoredExtensionsLocked(enabledBefore)

            ExtensionBackupImportResult(
                settingsCount = restoredSettings.size,
                storageFileCount = extStorageFiles.size + sharedStorageFiles.size,
                databaseFileCount = extDbFiles.size + sharedDbFiles.size,
            )
        }

    /**
     * Clears all settings, persistent and cached storage files, SQLite databases, and saved
     * accounts for [extensionId], then reloads the extension if it was enabled.
     */
    suspend fun resetExtensionData(extensionId: String): Result<Unit> {
        val resetResult = component.runLockedCatching(errorFallback = "Failed to reset extension data") {
            val target = component.extensionMap[extensionId] ?: error("Unknown extension '$extensionId'")
            val safePkg = validateSafeExtensionIdentifier(target.packageId, "packageId")
            val safeExt = validateSafeExtensionIdentifier(target.id, "extensionId")
            val isSoloInPackage = component.extensionMap.values.count { it.packageId == target.packageId } <= 1
            val enabledBefore = if (target.enabled) listOf(target.id) else emptyList()

            onCancelAccountSync(target.id)
            packageLoader.unloadSingleExtensionLocked(target.id)

            for (key in settingsStore.getAll(target.id).keys) {
                settingsStore.remove(target.id, key)
            }

            val persistedAccounts = registryStore.readAccounts(target.id)
            for (account in persistedAccounts.accounts) {
                registryStore.removeAccountSecrets(target.id, account.id)
            }
            if (persistedAccounts.accounts.isNotEmpty() || persistedAccounts.activeAccountId != null) {
                registryStore.writeAccounts(target.id, PersistedExtensionAccounts())
            }

            val extFiles = component.storage.scopedFiles("ext/$safePkg/$safeExt")
            extFiles.clear(KmpStorageArea.Persistent)
            extFiles.clear(KmpStorageArea.Cache)
            replaceBackupDatabaseFiles(
                storage = component.storage,
                prefixes = listOf("ext_${safePkg}_${safeExt}_"),
                files = emptyMap(),
            )
            if (isSoloInPackage) {
                val sharedFiles = component.storage.scopedFiles("shared/$safePkg")
                sharedFiles.clear(KmpStorageArea.Persistent)
                sharedFiles.clear(KmpStorageArea.Cache)
                replaceBackupDatabaseFiles(
                    storage = component.storage,
                    prefixes = listOf("shared_${safePkg}_"),
                    files = emptyMap(),
                )
            }

            component.extensionMap[target.id]?.let { latest ->
                component.extensionMap[target.id] = latest.copy(
                    settingsValues = emptyMap(),
                    accounts = emptyList(),
                    activeAccountId = null,
                )
            }
            component.clearLyricsCacheIfApplicable(target)

            reloadRestoredExtensionsLocked(enabledBefore)
        }
        if (resetResult.isSuccess) {
            component.clearExtensionProgress(extensionId)
            component.emitEventToFlows(
                extensionId = extensionId,
                event = ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All),
            )
            component.emitEventToFlows(
                extensionId = extensionId,
                event = ExtensionEvent.UiInvalidated(surfaceId = null),
            )
        }
        return resetResult
    }

    suspend fun exportUnifiedBackup(
        appSettingsJson: String? = null,
        themeSeedImageBytes: ByteArray? = null,
    ): ByteArray = withContext(component.dispatcher) {
        val snapshot = component.lifecycleLock.withLock {
            component.extensionMap.values.toList()
        }
        val entries = linkedMapOf<String, ByteArray>()
        val manifest = EchoBackupManifest(
            formatVersion = ECHO_BACKUP_FORMAT_VERSION,
            scope = EchoBackupScope.Unified,
            createdAtEpochMs = currentEpochMillis(),
        )
        entries[BACKUP_MANIFEST_PATH] = backupJson.encodeToString(manifest).encodeToByteArray()

        if (!appSettingsJson.isNullOrBlank()) {
            entries[APP_SETTINGS_PATH] = appSettingsJson.encodeToByteArray()
        }
        if (themeSeedImageBytes != null && themeSeedImageBytes.isNotEmpty()) {
            entries[APP_SEED_IMAGE_PATH] = themeSeedImageBytes
        }

        val exportedPackages = linkedSetOf<String>()
        for (ext in snapshot) {
            appendUnifiedExtensionEntries(ext, entries, exportedPackages)
        }

        writeEchoZipArchive(entries)
    }

    suspend fun importUnifiedBackup(zipBytes: ByteArray): Result<UnifiedBackupImportResult> =
        component.runLockedCatching(errorFallback = "Failed to import backup") {
            val archiveEntries = parseBackupZip(zipBytes)
            val manifest = parseBackupManifest(archiveEntries)
            if (manifest.scope != EchoBackupScope.Unified) {
                val targetName = manifest.extensionName ?: manifest.extensionId ?: "an extension"
                throw IllegalArgumentException(
                    "This backup is for $targetName. Import it from that extension's page instead.",
                )
            }

            val appSettingsJson = archiveEntries[APP_SETTINGS_PATH]?.decodeToString()
            val themeSeedImageBase64 = archiveEntries[APP_SEED_IMAGE_PATH]
                ?.takeIf { it.isNotEmpty() }
                ?.let { Base64.encode(it) }

            val extSlices = collectUnifiedExtensionSlices(archiveEntries)
            val pkgSlices = collectUnifiedPackageSlices(archiveEntries)

            val affectedIds = linkedSetOf<String>()
            val affectedPackages = pkgSlices.mapTo(linkedSetOf()) { it.packageId }
            extSlices.mapNotNullTo(affectedIds) { slice ->
                slice.extensionId.takeIf { it in component.extensionMap }
            }
            component.extensionMap.values
                .filter { it.packageId in affectedPackages }
                .mapTo(affectedIds) { it.id }
            val enabledToReload = affectedIds.filter { component.extensionMap[it]?.enabled == true }

            for (pkgId in affectedPackages) {
                packageLoader.unloadPackageEntriesLocked(pkgId)
            }
            for (extId in affectedIds) {
                val ext = component.extensionMap[extId]
                if (ext != null && ext.packageId !in affectedPackages) {
                    packageLoader.unloadSingleExtensionLocked(extId)
                }
            }

            var totalSettings = 0
            var totalStorageFiles = 0
            var totalDbFiles = 0

            for (slice in extSlices) {
                val counts = restoreUnifiedExtensionSliceLocked(slice)
                totalSettings += counts.settingsCount
                totalStorageFiles += counts.storageFileCount
                totalDbFiles += counts.databaseFileCount
            }
            for (pkgSlice in pkgSlices) {
                val counts = restoreUnifiedPackageSlice(pkgSlice)
                totalStorageFiles += counts.storageFileCount
                totalDbFiles += counts.databaseFileCount
            }

            reloadRestoredExtensionsLocked(enabledToReload)

            UnifiedBackupImportResult(
                appSettingsJson = appSettingsJson,
                themeSeedImageBase64 = themeSeedImageBase64,
                restoredExtensionCount = extSlices.size,
                totalSettingsCount = totalSettings,
                totalStorageFileCount = totalStorageFiles,
                totalDatabaseFileCount = totalDbFiles,
            )
        }

    private suspend fun appendUnifiedExtensionEntries(
        ext: ManagedExtension,
        entries: MutableMap<String, ByteArray>,
        exportedPackages: MutableSet<String>,
    ) {
        val safePkg = validateSafeExtensionIdentifier(ext.packageId, "packageId")
        val safeExt = validateSafeExtensionIdentifier(ext.id, "extensionId")
        val extRoot = "$UNIFIED_EXTENSIONS_PREFIX$safeExt/"
        val meta = ExtensionBackupMetadata(
            extensionId = ext.id,
            packageId = ext.packageId,
            name = ext.name,
        )
        entries["${extRoot}meta.json"] = backupJson.encodeToString(meta).encodeToByteArray()

        val exportableSettings = readExportableSettings(ext.id, ext.settingsValues, ext.settingsSchema)
        if (exportableSettings.isNotEmpty()) {
            entries["${extRoot}settings.json"] = registryStore.encodeSettingsPretty(exportableSettings).encodeToByteArray()
        }
        collectScopedPersistentFiles(
            scopeNamespace = "ext/$safePkg/$safeExt",
            entryPrefix = "${extRoot}storage/",
            out = entries,
        )
        for ([name, bytes] in readBackupDatabaseFiles(component.storage, listOf("ext_${safePkg}_${safeExt}_"))) {
            entries["${extRoot}db/$name"] = bytes
        }

        if (exportedPackages.add(safePkg)) {
            val pkgRoot = "$UNIFIED_PACKAGES_PREFIX$safePkg/"
            collectScopedPersistentFiles(
                scopeNamespace = "shared/$safePkg",
                entryPrefix = "${pkgRoot}storage/",
                out = entries,
            )
            for ([name, bytes] in readBackupDatabaseFiles(component.storage, listOf("shared_${safePkg}_"))) {
                entries["${pkgRoot}db/$name"] = bytes
            }
        }
    }

    private data class UnifiedExtensionSlice(
        val extensionId: String,
        val packageId: String,
        val settings: Map<String, String>,
        val storageFiles: Map<String, ByteArray>,
        val dbFiles: Map<String, ByteArray>,
    )

    private data class UnifiedPackageSlice(
        val packageId: String,
        val storageFiles: Map<String, ByteArray>,
        val dbFiles: Map<String, ByteArray>,
    )

    private fun collectUnifiedExtensionSlices(
        archiveEntries: Map<String, ByteArray>,
    ): List<UnifiedExtensionSlice> {
        val extDirs = archiveEntries.keys
            .asSequence()
            .filter { it.startsWith(UNIFIED_EXTENSIONS_PREFIX) }
            .map { it.removePrefix(UNIFIED_EXTENSIONS_PREFIX).substringBefore('/') }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .toList()

        return extDirs.mapNotNull { dirKey ->
            val root = "$UNIFIED_EXTENSIONS_PREFIX$dirKey/"
            val meta = archiveEntries["${root}meta.json"]?.let {
                backupJson.decodeFromString<ExtensionBackupMetadata>(it.decodeToString())
            }
            val installed = meta?.extensionId?.let { component.extensionMap[it] }
                ?: component.extensionMap[dirKey]
            val extId = meta?.extensionId ?: installed?.id ?: return@mapNotNull null
            val pkgId = meta?.packageId ?: installed?.packageId ?: return@mapNotNull null
            val settings = archiveEntries["${root}settings.json"]?.let {
                registryStore.decodeSettingsMap(it.decodeToString())
            } ?: emptyMap()
            UnifiedExtensionSlice(
                extensionId = extId,
                packageId = pkgId,
                settings = settings,
                storageFiles = extractPrefixedEntries(archiveEntries, "${root}storage/"),
                dbFiles = extractPrefixedEntries(archiveEntries, "${root}db/"),
            )
        }
    }

    private fun collectUnifiedPackageSlices(
        archiveEntries: Map<String, ByteArray>,
    ): List<UnifiedPackageSlice> {
        val pkgDirs = archiveEntries.keys
            .asSequence()
            .filter { it.startsWith(UNIFIED_PACKAGES_PREFIX) }
            .map { it.removePrefix(UNIFIED_PACKAGES_PREFIX).substringBefore('/') }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .toList()

        return pkgDirs.map { pkgKey ->
            val root = "$UNIFIED_PACKAGES_PREFIX$pkgKey/"
            UnifiedPackageSlice(
                packageId = pkgKey,
                storageFiles = extractPrefixedEntries(archiveEntries, "${root}storage/"),
                dbFiles = extractPrefixedEntries(archiveEntries, "${root}db/"),
            )
        }
    }

    private suspend fun restoreUnifiedExtensionSliceLocked(
        slice: UnifiedExtensionSlice,
    ): ExtensionBackupImportResult {
        val safePkg = validateSafeExtensionIdentifier(slice.packageId, "packageId")
        val safeExt = validateSafeExtensionIdentifier(slice.extensionId, "extensionId")
        val installed = component.extensionMap[slice.extensionId]
        val updatedSettings = replaceNonSecretSettings(
            extensionId = slice.extensionId,
            schema = installed?.settingsSchema.orEmpty(),
            restored = slice.settings,
        )
        replaceScopedPersistentFiles("ext/$safePkg/$safeExt", slice.storageFiles)
        replaceBackupDatabaseFiles(
            storage = component.storage,
            prefixes = listOf("ext_${safePkg}_${safeExt}_"),
            files = slice.dbFiles,
        )
        if (installed != null) {
            component.extensionMap[slice.extensionId] = installed.copy(settingsValues = updatedSettings)
            component.clearLyricsCacheIfApplicable(installed)
        }
        return ExtensionBackupImportResult(
            settingsCount = slice.settings.size,
            storageFileCount = slice.storageFiles.size,
            databaseFileCount = slice.dbFiles.size,
        )
    }

    private suspend fun restoreUnifiedPackageSlice(
        slice: UnifiedPackageSlice,
    ): ExtensionBackupImportResult {
        val safePkg = validateSafeExtensionIdentifier(slice.packageId, "packageId")
        replaceScopedPersistentFiles("shared/$safePkg", slice.storageFiles)
        replaceBackupDatabaseFiles(
            storage = component.storage,
            prefixes = listOf("shared_${safePkg}_"),
            files = slice.dbFiles,
        )
        return ExtensionBackupImportResult(
            storageFileCount = slice.storageFiles.size,
            databaseFileCount = slice.dbFiles.size,
        )
    }

    private suspend fun reloadRestoredExtensionsLocked(enabledIds: List<String>) {
        for (extId in enabledIds) {
            val latest = component.extensionMap[extId] ?: continue
            packageLoader.reloadExtensionWithErrorStateLocked(latest, clearHandleFirst = true)
        }
        component.ensureValidContentSelectionLocked()
        component.publishStateLocked()
    }

    private suspend fun readExportableSettings(
        extensionId: String,
        fallback: Map<String, String>,
        schema: List<SettingSchemaItem>,
    ): Map<String, String> {
        val stored = settingsStore.getAll(extensionId)
        val secretKeys = collectSecretKeys(schema)
        return (fallback + stored).filterKeys { it !in secretKeys }
    }

    private suspend fun replaceNonSecretSettings(
        extensionId: String,
        schema: List<SettingSchemaItem>,
        restored: Map<String, String>,
    ): Map<String, String> {
        val secretKeys = collectSecretKeys(schema)
        val existing = settingsStore.getAll(extensionId)
        val filteredRestored = restored.filterKeys { it !in secretKeys }
        for (existingKey in existing.keys) {
            if (existingKey !in secretKeys && existingKey !in filteredRestored) {
                settingsStore.remove(extensionId, existingKey)
            }
        }
        for ([key, value] in filteredRestored) {
            settingsStore.set(extensionId, key, value)
        }
        return existing.filterKeys { it in secretKeys } + filteredRestored
    }

    private suspend fun collectScopedPersistentFiles(
        scopeNamespace: String,
        entryPrefix: String,
        out: MutableMap<String, ByteArray>,
    ) {
        val scoped = component.storage.scopedFiles(scopeNamespace)
        val collected = linkedMapOf<String, ByteArray>()
        collectAllFiles(scoped, KmpStorageArea.Persistent, dir = "", out = collected, depth = 0)
        for ([relativePath, bytes] in collected) {
            out["$entryPrefix$relativePath"] = bytes
        }
    }

    private suspend fun replaceScopedPersistentFiles(
        scopeNamespace: String,
        files: Map<String, ByteArray>,
    ) {
        val scoped = component.storage.scopedFiles(scopeNamespace)
        scoped.clear(KmpStorageArea.Persistent)
        for ([relativePath, bytes] in files) {
            val clean = normalizeEchoStoragePath(relativePath, allowEmpty = false)
            scoped.writeBytes(KmpStorageArea.Persistent, clean, bytes)
        }
    }

    private suspend fun collectAllFiles(
        files: KmpFileStorage,
        area: KmpStorageArea,
        dir: String,
        out: MutableMap<String, ByteArray>,
        depth: Int,
    ) {
        if (depth > MAX_STORAGE_WALK_DEPTH) return
        for (child in files.list(area, dir)) {
            if (child.isEmpty() || child == "." || child == ".." || child.startsWith(".kmpstorage.tmp.")) {
                continue
            }
            val childPath = if (dir.isEmpty()) child else "$dir/$child"
            val bytes = files.readBytes(area, childPath)
            if (bytes != null) {
                out[childPath] = bytes
            } else {
                collectAllFiles(files, area, childPath, out, depth + 1)
            }
        }
    }

    private fun parseBackupZip(zipBytes: ByteArray): Map<String, ByteArray> {
        require(isZipArchiveBytes(zipBytes)) {
            "Invalid backup file: expected an Echo ZIP backup archive"
        }
        return readEchoZipArchive(zipBytes)
    }

    private fun parseBackupManifest(archiveEntries: Map<String, ByteArray>): EchoBackupManifest {
        val manifestBytes = archiveEntries[BACKUP_MANIFEST_PATH]
            ?: throw IllegalArgumentException("Invalid backup archive: missing $BACKUP_MANIFEST_PATH")
        val manifest = runCatching {
            backupJson.decodeFromString<EchoBackupManifest>(manifestBytes.decodeToString())
        }.getOrElse { err ->
            throw IllegalArgumentException("Invalid backup manifest: ${err.message}", err)
        }
        require(manifest.formatVersion == ECHO_BACKUP_FORMAT_VERSION) {
            "Unsupported backup format version ${manifest.formatVersion}"
        }
        return manifest
    }

    private fun validateExtensionImportManifest(
        manifest: EchoBackupManifest,
        targetExtensionId: String,
    ) {
        if (manifest.scope == EchoBackupScope.Unified) {
            throw IllegalArgumentException(
                "This is a full Echo backup. Import it from Settings > Other > Backup instead.",
            )
        }
        val sourceId = manifest.extensionId
        if (sourceId != null && sourceId != targetExtensionId) {
            val targetName = component.extensionMap[targetExtensionId]?.name ?: targetExtensionId
            val sourceName = manifest.extensionName ?: sourceId
            throw IllegalArgumentException(
                "This backup belongs to '$sourceName', not '$targetName'.",
            )
        }
    }

    private fun extractPrefixedEntries(
        archiveEntries: Map<String, ByteArray>,
        prefix: String,
    ): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        for ([path, bytes] in archiveEntries) {
            if (!path.startsWith(prefix)) continue
            val relative = path.removePrefix(prefix)
            if (relative.isNotEmpty()) {
                out[relative] = bytes
            }
        }
        return out
    }

    private fun collectSecretKeys(schema: List<SettingSchemaItem>): Set<String> {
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
}

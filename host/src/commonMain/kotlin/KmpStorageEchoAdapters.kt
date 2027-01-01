package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoAccounts
import dev.brahmkshatriya.echo.dsl.EchoCliSession
import dev.brahmkshatriya.echo.dsl.EchoDatabase
import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.InMemoryEchoAccounts
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.DbSchema
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.sandbox.normalizeEchoStoragePath
import dev.brahmkshatriya.kmpstorage.KmpFileStorage
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionLogger
import dev.brahmkshatriya.nanowasm.NanoWasmHttpHandler
import dev.brahmkshatriya.nanowasm.NanoWasmLimits
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import io.ktor.client.HttpClient

internal fun EchoStorage.StorageArea.toKmpStorageArea(): KmpStorageArea = when (this) {
    EchoStorage.StorageArea.Persistent -> KmpStorageArea.Persistent
    EchoStorage.StorageArea.Cache -> KmpStorageArea.Cache
    EchoStorage.StorageArea.Temporary -> KmpStorageArea.Temporary
}

/**
 * Adapts a [KmpFileStorage] (typically scoped per package/extension) and optional [KmpStorage]
 * database backing to Echo's [EchoStorage] contract.
 */
public class KmpStorageEchoStorage(
    private val files: KmpFileStorage,
    private val storage: KmpStorage? = null,
    private val dbNamespace: String = "ext",
) : EchoStorage {
    override suspend fun readBytes(area: EchoStorage.StorageArea, path: String): ByteArray? =
        files.readBytes(area.toKmpStorageArea(), normalizeEchoStoragePath(path, allowEmpty = false))

    override suspend fun writeBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) {
        files.writeBytes(area.toKmpStorageArea(), normalizeEchoStoragePath(path, allowEmpty = false), bytes)
    }

    override suspend fun delete(area: EchoStorage.StorageArea, path: String): Boolean =
        files.delete(area.toKmpStorageArea(), normalizeEchoStoragePath(path, allowEmpty = false))

    internal suspend fun exists(area: EchoStorage.StorageArea, path: String): Boolean =
        files.exists(area.toKmpStorageArea(), normalizeEchoStoragePath(path, allowEmpty = false))

    override suspend fun list(area: EchoStorage.StorageArea, dir: String): List<String> =
        files.list(
            area.toKmpStorageArea(),
            if (dir.isBlank()) "" else normalizeEchoStoragePath(dir, allowEmpty = true),
        )

    override suspend fun openDatabase(
        name: String,
        schema: DbSchema,
        area: EchoStorage.StorageArea,
    ): EchoDatabase {
        val backingStorage = storage ?: return super.openDatabase(name, schema, area)
        return KmpStorageEchoDatabase.open(
            storage = backingStorage,
            namespace = dbNamespace,
            name = name,
            schema = schema,
            area = area,
        )
    }
}

/** Persistent [EchoSettingsStore] backed by [KmpStorage.keyValue]. */
public class KmpStorageEchoSettingsStore(
    private val storage: KmpStorage,
) : EchoSettingsStore {
    private fun storeFor(extensionId: String) =
        storage.keyValue("echo-ext-settings-${validateSafeExtensionIdentifier(extensionId, "extensionId")}")

    override suspend fun getAll(extensionId: String): Map<String, String> =
        storeFor(extensionId).getAll()

    override suspend fun set(extensionId: String, key: String, encodedValue: String) {
        storeFor(extensionId).putString(key, encodedValue)
    }

    override suspend fun remove(extensionId: String, key: String) {
        storeFor(extensionId).remove(key)
    }
}

/** Creates an [EchoWasmHostConfig] persisted across app restarts via [storage]. */
public fun createPersistentEchoHostConfig(
    storage: KmpStorage,
    echoVersion: String = "0.0.1",
    runtime: NanoWasmRuntime? = null,
    httpClient: HttpClient? = null,
    customHttpHandler: ((EchoExtensionEntry) -> NanoWasmHttpHandler)? = null,
    limits: NanoWasmLimits = NanoWasmLimits(
        maxMemoryBytes = 128L * 1024L * 1024L,
        fuel = 0L,
        maxExecutionMillis = 45_000L,
        maxHostCallBytes = 16 * 1024 * 1024,
    ),
    accountsProvider: (extensionId: String) -> EchoAccounts = { InMemoryEchoAccounts() },
    webViewRunner: EchoWebViewRunner = UnsupportedEchoWebViewRunner,
    extensionWebViewRunner: (suspend (extensionId: String, task: WebViewTask) -> WebViewResult)? = null,
    messageSink: EchoMessageSink = NoOpEchoMessageSink,
    eventSink: EchoEventSink = NoOpEchoEventSink,
    networkStateProvider: () -> NetworkState = { NetworkState.Unmetered },
    logger: NanoWasmExtensionLogger? = null,
    enforceHttpPermissions: Boolean = true,
    enforceWebViewPermissions: Boolean = true,
    enforceWebSocketPermissions: Boolean = true,
    enforceSocketPermissions: Boolean = true,
    wasmExtensionLoader: EchoWasmExtensionLoader? = null,
    driverHostFactory: ((EchoPackageArchive, EchoExtensionEntry) -> EchoNativeDriverHost?)? = { archive, entry ->
        createPlatformNativeDriverHost(archive, entry)
    },
    folderPicker: EchoFolderPicker? = null,
    folderPickerProvider: (() -> EchoFolderPicker?)? = null,
    filesProvider: ((packageId: String, extensionId: String, storage: EchoStorage) -> EchoFiles)? = null,
    cliSessionProvider: ((extensionId: String) -> EchoCliSession)? = null,
    remoteExtensionCatalog: EchoRemoteExtensionCatalog? = null,
    onGuestSettingChanged: (suspend (extensionId: String, key: String, encodedValue: String?) -> Unit)? = null,
    imageProcessor: EchoImageProcessor = createPlatformImageProcessor(),
): EchoWasmHostConfig = EchoWasmHostConfig(
    echoVersion = echoVersion,
    runtime = runtime,
    httpClient = httpClient,
    customHttpHandler = customHttpHandler,
    limits = limits,
    settingsStore = KmpStorageEchoSettingsStore(storage),
    accountsProvider = accountsProvider,
    webViewRunner = webViewRunner,
    extensionWebViewRunner = extensionWebViewRunner,
    messageSink = messageSink,
    eventSink = eventSink,
    storageProvider = { packageId, extensionId ->
        val safePkg = validateSafeExtensionIdentifier(packageId, "packageId")
        val safeExt = validateSafeExtensionIdentifier(extensionId, "extensionId")
        KmpStorageEchoStorage(
            files = storage.scopedFiles("ext/$safePkg/$safeExt"),
            storage = storage,
            dbNamespace = "ext_${safePkg}_$safeExt",
        )
    },
    sharedStorageProvider = { packageId ->
        val safePkg = validateSafeExtensionIdentifier(packageId, "packageId")
        KmpStorageEchoStorage(
            files = storage.scopedFiles("shared/$safePkg"),
            storage = storage,
            dbNamespace = "shared_$safePkg",
        )
    },
    networkStateProvider = networkStateProvider,
    logger = logger,
    enforceHttpPermissions = enforceHttpPermissions,
    enforceWebViewPermissions = enforceWebViewPermissions,
    enforceWebSocketPermissions = enforceWebSocketPermissions,
    enforceSocketPermissions = enforceSocketPermissions,
    wasmExtensionLoader = wasmExtensionLoader,
    driverHostFactory = driverHostFactory,
    filesProvider = filesProvider ?: { packageId, extensionId, extStorage ->
        createPlatformHostFiles(
            packageId = packageId,
            extensionId = extensionId,
            storage = extStorage,
            folderPicker = folderPicker,
            folderPickerProvider = folderPickerProvider,
        )
    },
    folderPicker = folderPicker,
    folderPickerProvider = folderPickerProvider,
    cliSessionProvider = cliSessionProvider,
    remoteExtensionCatalog = remoteExtensionCatalog,
    onGuestSettingChanged = onGuestSettingChanged,
    imageProcessor = imageProcessor,
)

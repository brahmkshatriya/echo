package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.sandbox.normalizeEchoStoragePath
import dev.brahmkshatriya.echo.sandbox.resolveBoundHttpHeader
import dev.brahmkshatriya.echo.sandbox.resolveBoundHttpHeaderOrNull
import dev.brahmkshatriya.echo.sandbox.validateBoundHttpHeader
import dev.brahmkshatriya.kmpstorage.KmpFileStorage
import dev.brahmkshatriya.kmpstorage.KmpSecureVault
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import dev.brahmkshatriya.wasmtime.WasmtimeExtensionLogger
import dev.brahmkshatriya.wasmtime.WasmtimeHttpHandler
import dev.brahmkshatriya.wasmtime.WasmtimeHttpHeader
import dev.brahmkshatriya.wasmtime.WasmtimeLimits
import dev.brahmkshatriya.wasmtime.WasmtimeRuntime
import io.ktor.client.HttpClient
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun EchoStorage.StorageArea.toKmpStorageArea(): KmpStorageArea = when (this) {
    EchoStorage.StorageArea.Persistent -> KmpStorageArea.Persistent
    EchoStorage.StorageArea.Cache -> KmpStorageArea.Cache
    EchoStorage.StorageArea.Temporary -> KmpStorageArea.Temporary
}

/** Adapts a [KmpFileStorage] (typically scoped per package) to Echo's [EchoStorage] contract. */
public class KmpStorageEchoStorage(
    private val files: KmpFileStorage,
) : EchoStorage {
    override suspend fun readBytes(area: EchoStorage.StorageArea, path: String): ByteArray? =
        files.readBytes(area.toKmpStorageArea(), normalizeEchoStoragePath(path, allowEmpty = false))

    override suspend fun writeBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) {
        files.writeBytes(area.toKmpStorageArea(), normalizeEchoStoragePath(path, allowEmpty = false), bytes)
    }

    override suspend fun delete(area: EchoStorage.StorageArea, path: String): Boolean =
        files.delete(area.toKmpStorageArea(), normalizeEchoStoragePath(path, allowEmpty = false))

    override suspend fun list(area: EchoStorage.StorageArea, dir: String): List<String> =
        files.list(
            area.toKmpStorageArea(),
            if (dir.isBlank()) "" else normalizeEchoStoragePath(dir, allowEmpty = true),
        )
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

@Serializable
private data class PersistedBoundCredential(
    val headerName: String,
    val headerValue: String,
    val allowedHosts: List<String>,
)

/** Persistent encrypted [EchoCredentialVault] backed by [KmpSecureVault]. */
public class KmpStorageEchoCredentialVault(
    private val vault: KmpSecureVault,
) : EchoCredentialVault {
    private val lock = Mutex()

    private fun secretsScope(scopeKey: String): String = "$scopeKey:secrets"
    private fun bindingsScope(scopeKey: String): String = "$scopeKey:http-bindings"

    override suspend fun get(scopeKey: String, key: String): String? =
        lock.withLock { vault.get(secretsScope(scopeKey), key) }

    override suspend fun put(scopeKey: String, key: String, value: String) {
        lock.withLock { vault.put(secretsScope(scopeKey), key, value) }
    }

    override suspend fun remove(scopeKey: String, key: String) {
        withContext(NonCancellable) {
            lock.withLock {
                var firstError: Throwable? = null
                try {
                    vault.remove(secretsScope(scopeKey), key)
                } catch (t: Throwable) {
                    firstError = t
                }
                try {
                    vault.remove(bindingsScope(scopeKey), key)
                } catch (t: Throwable) {
                    if (firstError == null) {
                        firstError = t
                    } else if (firstError !== t) {
                        firstError.addSuppressed(t)
                    }
                }
                firstError?.let { throw it }
            }
        }
    }

    override suspend fun bindHttpHeader(
        scopeKey: String,
        name: String,
        headerName: String,
        headerValue: String,
        allowedHosts: List<String>,
    ) {
        validateBoundHttpHeader(headerName, headerValue)
        val encoded = vaultJson.encodeToString(
            PersistedBoundCredential(
                headerName = headerName,
                headerValue = headerValue,
                allowedHosts = allowedHosts.toList(),
            ),
        )
        lock.withLock {
            vault.put(bindingsScope(scopeKey), name, encoded)
        }
    }

    override suspend fun resolveHttpHeaders(
        scopeKey: String,
        name: String,
        url: String,
    ): List<WasmtimeHttpHeader> {
        val encoded = lock.withLock { vault.get(bindingsScope(scopeKey), name) }
            ?: throw EchoError.Unauthorized.asException("Unknown credential binding '$name'")
        val binding = vaultJson.decodeFromString<PersistedBoundCredential>(encoded)
        val resolved = resolveBoundHttpHeader(
            name = name,
            url = url,
            headerName = binding.headerName,
            headerValue = binding.headerValue,
            allowedHosts = binding.allowedHosts,
        )
        return listOf(WasmtimeHttpHeader(resolved.first, resolved.second))
    }

    override suspend fun resolveHttpHeadersOrNull(
        scopeKey: String,
        name: String,
        url: String,
    ): List<WasmtimeHttpHeader>? {
        val encoded = lock.withLock { vault.get(bindingsScope(scopeKey), name) } ?: return null
        val binding = vaultJson.decodeFromString<PersistedBoundCredential>(encoded)
        val resolved = resolveBoundHttpHeaderOrNull(
            url = url,
            headerName = binding.headerName,
            headerValue = binding.headerValue,
            allowedHosts = binding.allowedHosts,
        ) ?: return null
        return listOf(WasmtimeHttpHeader(resolved.first, resolved.second))
    }

    private companion object {
        val vaultJson: Json = Json { ignoreUnknownKeys = true }
    }
}

/** Creates an [EchoWasmHostConfig] persisted across app restarts via [storage]. */
public fun createPersistentEchoHostConfig(
    storage: KmpStorage,
    echoVersion: String = "0.0.1",
    runtime: WasmtimeRuntime? = null,
    httpClient: HttpClient? = null,
    customHttpHandler: ((EchoExtensionEntry) -> WasmtimeHttpHandler)? = null,
    limits: WasmtimeLimits = WasmtimeLimits(
        maxMemoryBytes = 128L * 1024L * 1024L,
        fuel = 0L,
        maxExecutionMillis = 45_000L,
        maxHostCallBytes = 16 * 1024 * 1024,
    ),
    webViewRunner: EchoWebViewRunner = UnsupportedEchoWebViewRunner,
    extensionWebViewRunner: (suspend (extensionId: String, task: WebViewTask) -> WebViewResult)? = null,
    messageSink: EchoMessageSink = NoOpEchoMessageSink,
    eventSink: EchoEventSink = NoOpEchoEventSink,
    networkStateProvider: () -> NetworkState = { NetworkState.Unmetered },
    logger: WasmtimeExtensionLogger? = null,
    enforceHttpPermissions: Boolean = true,
    enforceWebViewPermissions: Boolean = true,
    enforceWebSocketPermissions: Boolean = true,
    enforceSocketPermissions: Boolean = true,
    wasmExtensionLoader: EchoWasmExtensionLoader? = null,
): EchoWasmHostConfig = EchoWasmHostConfig(
    echoVersion = echoVersion,
    runtime = runtime,
    httpClient = httpClient,
    customHttpHandler = customHttpHandler,
    limits = limits,
    settingsStore = KmpStorageEchoSettingsStore(storage),
    credentialVault = KmpStorageEchoCredentialVault(storage.vault),
    webViewRunner = webViewRunner,
    extensionWebViewRunner = extensionWebViewRunner,
    messageSink = messageSink,
    eventSink = eventSink,
    storageProvider = { packageId, extensionId ->
        val safePkg = validateSafeExtensionIdentifier(packageId, "packageId")
        val safeExt = validateSafeExtensionIdentifier(extensionId, "extensionId")
        KmpStorageEchoStorage(storage.scopedFiles("ext/$safePkg/$safeExt"))
    },
    sharedStorageProvider = { packageId ->
        val safePkg = validateSafeExtensionIdentifier(packageId, "packageId")
        KmpStorageEchoStorage(storage.scopedFiles("shared/$safePkg"))
    },
    networkStateProvider = networkStateProvider,
    logger = logger,
    enforceHttpPermissions = enforceHttpPermissions,
    enforceWebViewPermissions = enforceWebViewPermissions,
    enforceWebSocketPermissions = enforceWebSocketPermissions,
    enforceSocketPermissions = enforceSocketPermissions,
    wasmExtensionLoader = wasmExtensionLoader,
)

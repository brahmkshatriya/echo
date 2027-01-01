package dev.brahmkshatriya.echo.wasm

import dev.brahmkshatriya.echo.dsl.EchoAccounts
import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.dsl.EchoCliSession
import dev.brahmkshatriya.echo.dsl.EchoDatabase
import dev.brahmkshatriya.echo.dsl.EchoEventEmitter
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoNativeDriver
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.dsl.UnsupportedEchoFiles
import dev.brahmkshatriya.echo.dsl.UnsupportedEchoImageProcessor
import dev.brahmkshatriya.echo.dsl.UnsupportedEchoNativeDriver
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CliChoiceOption
import dev.brahmkshatriya.echo.models.DbFilter
import dev.brahmkshatriya.echo.models.DbMutation
import dev.brahmkshatriya.echo.models.DbPageResult
import dev.brahmkshatriya.echo.models.DbQuery
import dev.brahmkshatriya.echo.models.DbSchema
import dev.brahmkshatriya.echo.models.DbValue
import dev.brahmkshatriya.echo.models.EchoFileRoot
import dev.brahmkshatriya.echo.models.EchoFileScanChunk
import dev.brahmkshatriya.echo.models.EchoFileSliceResult
import dev.brahmkshatriya.echo.models.EchoFilesCapabilities
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.protocol.EchoBridgeDispatcher
import dev.brahmkshatriya.echo.protocol.EchoHostCallbackRequest
import dev.brahmkshatriya.echo.protocol.EchoWasmBridge
import dev.brahmkshatriya.echo.protocol.RemoteExtensionWireClient
import dev.brahmkshatriya.echo.protocol.WireRawStreamFactory
import dev.brahmkshatriya.echo.protocol.createHostCallbackRawStream
import dev.brahmkshatriya.echo.protocol.decodeEnvelope
import dev.brahmkshatriya.echo.protocol.decodeUnitEnvelope
import dev.brahmkshatriya.echo.protocol.encodeHostCallbackRequest
import dev.brahmkshatriya.echo.sandbox.normalizeEchoStoragePath
import dev.brahmkshatriya.nanowasm.extension.ExtensionHostCallback
import dev.brahmkshatriya.nanowasm.extension.ExtensionLog
import dev.brahmkshatriya.nanowasm.extension.ExtensionRemoteResources
import dev.brahmkshatriya.nanowasm.extension.NanoWasmExtensionCall
import dev.brahmkshatriya.nanowasm.extension.NanoWasmExtensionExecution
import dev.brahmkshatriya.nanowasm.extension.NanoWasmExtensionLifecycle
import dev.brahmkshatriya.nanowasm.extension.registerNanoWasmExtensionCall
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.ContinuationInterceptor

private const val ECHO_BRIDGE_CONTRACT = "dev.brahmkshatriya.echo.protocol.EchoWasmBridge"
private const val ECHO_METHOD_ON_LOAD: Int = Int.MIN_VALUE
private const val ECHO_METHOD_ON_UNLOAD: Int = Int.MIN_VALUE + 1
private const val ECHO_METHOD_REMOTE_RESOURCE: Int = Int.MIN_VALUE + 2
private val ECHO_METHOD_HANDSHAKE: Int =
    stableMethodId("$ECHO_BRIDGE_CONTRACT#handshake(kotlin.ByteArray):kotlin.ByteArray")
private val ECHO_METHOD_INVOKE: Int =
    stableMethodId("$ECHO_BRIDGE_CONTRACT#invoke(kotlin.ByteArray):kotlin.ByteArray")
private val ECHO_METHOD_STREAM_OPEN: Int =
    stableMethodId("$ECHO_BRIDGE_CONTRACT#streamOpen(kotlin.ByteArray):kotlin.ByteArray")
private val ECHO_METHOD_STREAM_READ: Int =
    stableMethodId("$ECHO_BRIDGE_CONTRACT#streamRead(kotlin.Long,kotlin.Int):kotlin.ByteArray")
private val ECHO_METHOD_STREAM_WRITE: Int =
    stableMethodId("$ECHO_BRIDGE_CONTRACT#streamWrite(kotlin.Long,kotlin.ByteArray):kotlin.Int")
private val ECHO_METHOD_STREAM_CLOSE: Int =
    stableMethodId("$ECHO_BRIDGE_CONTRACT#streamClose(kotlin.Long,kotlin.Int):kotlin.Unit")

private fun stableMethodId(signature: String): Int {
    var hash = 0x811c9dc5u
    for (byte in signature.encodeToByteArray()) {
        hash = hash xor byte.toUByte().toUInt()
        hash *= 0x01000193u
    }
    return hash.toInt()
}

/**
 * Registers [bundle] with the host runtime's shared NanoWasm extension dispatcher.
 *
 * Echo Wasm extensions invoke this once from `main()`, keeping all NanoWasm ABI framing,
 * method-ID dispatch, and lifecycle glue inside the host-bundled `echo:lib` and `guest-runtime`
 * modules instead of duplicating it in every `.ewasm` binary.
 */
public fun registerEchoWasmBundle(bundle: EchoBundle) {
    ensureNanoWasmParallelEngineRegistered()
    val bridge = EchoWasmBundleBridge(bundle)
    registerNanoWasmExtensionCall(createEchoExtensionCall(bridge))
}

private fun createEchoExtensionCall(bridge: EchoWasmBundleBridge): NanoWasmExtensionCall =
    NanoWasmExtensionCall { methodId, argumentBytes ->
        try {
            val result = when (methodId) {
                ECHO_METHOD_ON_LOAD -> {
                    bridge.onLoad()
                    ByteArray(0)
                }

                ECHO_METHOD_ON_UNLOAD -> {
                    try {
                        bridge.onUnload()
                    } finally {
                        ExtensionRemoteResources.clear()
                    }
                    ByteArray(0)
                }

                ECHO_METHOD_REMOTE_RESOURCE -> ExtensionRemoteResources.dispatch(argumentBytes)

                ECHO_METHOD_HANDSHAKE -> bridge.handshake(argumentBytes)

                ECHO_METHOD_INVOKE -> bridge.invoke(argumentBytes)

                ECHO_METHOD_STREAM_OPEN -> bridge.streamOpen(argumentBytes)

                ECHO_METHOD_STREAM_READ -> {
                    val arguments = decodeNanoWasmArguments(argumentBytes)
                    bridge.streamRead(decodeNanoWasmLong(arguments[0]), decodeNanoWasmInt(arguments[1]))
                }

                ECHO_METHOD_STREAM_WRITE -> {
                    val arguments = decodeNanoWasmArguments(argumentBytes)
                    encodeNanoWasmInt(bridge.streamWrite(decodeNanoWasmLong(arguments[0]), arguments[1]))
                }

                ECHO_METHOD_STREAM_CLOSE -> {
                    val arguments = decodeNanoWasmArguments(argumentBytes)
                    bridge.streamClose(decodeNanoWasmLong(arguments[0]), decodeNanoWasmInt(arguments[1]))
                    ByteArray(0)
                }

                else -> error("unknown EchoWasmBridge method id: $methodId")
            }
            NanoWasmExtensionExecution.success(result)
        } catch (cause: CancellationException) {
            NanoWasmExtensionExecution.cancelled(
                type = cause::class.simpleName ?: "CancellationException",
                message = cause.message ?: "extension call cancelled",
            )
        } catch (cause: Throwable) {
            NanoWasmExtensionExecution.failure(
                type = cause::class.simpleName ?: "Throwable",
                message = cause.message ?: "extension call failed",
            )
        }
    }

private fun decodeNanoWasmArguments(bytes: ByteArray): List<ByteArray> {
    require(bytes.size >= 4) { "truncated NanoWasm argument frame" }
    var offset = 0
    fun readInt(): Int {
        require(offset + 4 <= bytes.size) { "truncated NanoWasm argument frame" }
        return ((bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)).also { offset += 4 }
    }
    val count = readInt()
    require(count == 2) {
        "NanoWasm argument count mismatch: expected 2, got $count"
    }
    val result = ArrayList<ByteArray>(count)
    repeat(count) {
        val length = readInt()
        require(length >= 0 && offset + length <= bytes.size) {
            "invalid NanoWasm argument length: $length"
        }
        result += bytes.copyOfRange(offset, offset + length)
        offset += length
    }
    require(offset == bytes.size) { "trailing bytes in NanoWasm argument frame" }
    return result
}

private fun encodeNanoWasmInt(value: Int): ByteArray = byteArrayOf(
    value.toByte(),
    (value ushr 8).toByte(),
    (value ushr 16).toByte(),
    (value ushr 24).toByte(),
)

private fun decodeNanoWasmInt(bytes: ByteArray): Int {
    require(bytes.size == 4) { "invalid NanoWasm Int payload size: ${bytes.size}" }
    return (bytes[0].toInt() and 0xff) or
        ((bytes[1].toInt() and 0xff) shl 8) or
        ((bytes[2].toInt() and 0xff) shl 16) or
        ((bytes[3].toInt() and 0xff) shl 24)
}

private fun decodeNanoWasmLong(bytes: ByteArray): Long {
    require(bytes.size == 8) { "invalid NanoWasm Long payload size: ${bytes.size}" }
    return (bytes[0].toLong() and 0xffL) or
        ((bytes[1].toLong() and 0xffL) shl 8) or
        ((bytes[2].toLong() and 0xffL) shl 16) or
        ((bytes[3].toLong() and 0xffL) shl 24) or
        ((bytes[4].toLong() and 0xffL) shl 32) or
        ((bytes[5].toLong() and 0xffL) shl 40) or
        ((bytes[6].toLong() and 0xffL) shl 48) or
        ((bytes[7].toLong() and 0xffL) shl 56)
}

/**
 * Sandboxed Wasm-WASI guest entry implementing [EchoWasmBridge].
 *
 * One Wasm instance hosts one active extension selected during [handshake], backed by
 * `nanowasm-kmp` `guest-runtime` primitives and a multiplexed [ExtensionHostCallback].
 */
public class EchoWasmBundleBridge(
    bundle: EchoBundle,
) : EchoWasmBridge, NanoWasmExtensionLifecycle {
    init {
        ensureNanoWasmParallelEngineRegistered()
    }

    private var activeHttpClient: HttpClient? = null

    private val dispatcher = EchoBridgeDispatcher(
        bundle = bundle,
        servicesFactory = { req ->
            activeHttpClient?.close()
            val httpClient = HttpClient(NanoWasmParallelWasi) {
                expectSuccess = false
            }.also { activeHttpClient = it }
            val hostCallback = req.hostCallbackHandle?.let(::ExtensionHostCallback)
            ActiveWasmHttpUploadBridge.hostCallback = hostCallback
            EchoHostServices(
                info = req.info,
                http = httpClient,
                storage = WasmEchoStorage(
                    hostCallback = hostCallback,
                    shared = false,
                ),
                accounts = WasmEchoAccounts(hostCallback),
                messages = WasmEchoMessages(hostCallback),
                webView = WasmEchoWebView(hostCallback),
                extensions = WasmEchoExtensions(hostCallback),
                initialNetworkState = req.initialNetworkState,
                log = WasmEchoLogger,
                events = WasmEchoEventEmitter(hostCallback),
                packageStorage = WasmEchoStorage(
                    hostCallback = hostCallback,
                    shared = true,
                ),
                initialSettings = req.initialSettings,
                writeSetting = { key, encodedValue ->
                    hostCallback?.invokeHost(EchoHostCallbackRequest.SettingWrite(key, encodedValue))
                        ?.decodeUnitEnvelope()
                },
                driver = if (req.nativeDriverAvailable && hostCallback != null) {
                    WasmEchoNativeDriver(
                        hostCallback = hostCallback,
                        platformKey = req.nativeDriverPlatform,
                    )
                } else {
                    UnsupportedEchoNativeDriver
                },
                cliSession = WasmEchoCliSession(hostCallback),
                files = if (req.filesAvailable && hostCallback != null) {
                    WasmEchoFiles(hostCallback)
                } else {
                    UnsupportedEchoFiles
                },
                imageProcessor = if (hostCallback != null) {
                    WasmEchoImageProcessor(hostCallback)
                } else {
                    UnsupportedEchoImageProcessor
                },
            )
        },
    )

    override suspend fun onUnload() {
        try {
            dispatcher.shutdown()
        } finally {
            ActiveWasmHttpUploadBridge.hostCallback = null
            activeHttpClient?.close()
            activeHttpClient = null
            ActiveNanoWasmExtensionDispatcher.dispatcher = null
        }
    }

    override suspend fun handshake(request: ByteArray): ByteArray {
        val currentDispatcher = currentCoroutineContext()[ContinuationInterceptor] as? CoroutineDispatcher
        if (currentDispatcher != null) {
            ActiveNanoWasmExtensionDispatcher.dispatcher = currentDispatcher
        }
        return dispatcher.handshake(request)
    }

    override suspend fun invoke(request: ByteArray): ByteArray = dispatcher.invoke(request)

    override suspend fun streamOpen(request: ByteArray): ByteArray = dispatcher.streamOpen(request)

    override suspend fun streamRead(streamId: Long, maxBytes: Int): ByteArray =
        dispatcher.streamRead(streamId, maxBytes)

    override suspend fun streamWrite(streamId: Long, chunk: ByteArray): Int =
        dispatcher.streamWrite(streamId, chunk)

    override suspend fun streamClose(streamId: Long, reason: Int): Unit =
        dispatcher.streamClose(streamId, reason)
}

private suspend fun ExtensionHostCallback.invokeHost(request: EchoHostCallbackRequest): ByteArray =
    invoke(encodeHostCallbackRequest(request))

private class WasmEchoStorage(
    private val hostCallback: ExtensionHostCallback?,
    private val shared: Boolean,
) : EchoStorage {
    private fun requireHost(): ExtensionHostCallback =
        requireNotNull(hostCallback) { "Storage requires an active host callback" }

    override suspend fun readBytes(area: EchoStorage.StorageArea, path: String): ByteArray? {
        val clean = normalizeEchoStoragePath(path, allowEmpty = false)
        return requireHost().invokeHost(EchoHostCallbackRequest.StorageRead(area, clean, shared)).decodeEnvelope()
    }

    override suspend fun writeBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) {
        val clean = normalizeEchoStoragePath(path, allowEmpty = false)
        requireHost().invokeHost(EchoHostCallbackRequest.StorageWrite(area, clean, bytes, shared)).decodeUnitEnvelope()
    }

    override suspend fun delete(area: EchoStorage.StorageArea, path: String): Boolean {
        val clean = normalizeEchoStoragePath(path, allowEmpty = false)
        return requireHost().invokeHost(EchoHostCallbackRequest.StorageDelete(area, clean, shared)).decodeEnvelope()
    }

    override suspend fun list(area: EchoStorage.StorageArea, dir: String): List<String> {
        val clean = if (dir.isBlank()) "" else normalizeEchoStoragePath(dir, allowEmpty = true)
        return requireHost().invokeHost(EchoHostCallbackRequest.StorageList(area, clean, shared)).decodeEnvelope()
    }

    override suspend fun openDatabase(
        name: String,
        schema: DbSchema,
        area: EchoStorage.StorageArea,
    ): EchoDatabase {
        val clean = normalizeEchoStoragePath(name, allowEmpty = false)
        val host = requireHost()
        val handle = host.invokeHost(
            EchoHostCallbackRequest.DbOpen(name = clean, schema = schema, area = area, shared = shared),
        ).decodeEnvelope<Long>()
        return WasmEchoDatabase(host, handle)
    }
}

private class WasmEchoDatabase(
    private val hostCallback: ExtensionHostCallback,
    private val handle: Long,
) : EchoDatabase {
    override suspend fun get(table: String, key: DbValue): Map<String, DbValue>? =
        hostCallback.invokeHost(EchoHostCallbackRequest.DbGet(handle, table, key)).decodeEnvelope()

    override suspend fun getByKeys(table: String, keys: List<DbValue>): List<Map<String, DbValue>> =
        hostCallback.invokeHost(EchoHostCallbackRequest.DbGetByKeys(handle, table, keys)).decodeEnvelope()

    override suspend fun query(query: DbQuery): List<Map<String, DbValue>> =
        hostCallback.invokeHost(EchoHostCallbackRequest.DbQueryReq(handle, query)).decodeEnvelope()

    override suspend fun queryPage(query: DbQuery): DbPageResult =
        hostCallback.invokeHost(EchoHostCallbackRequest.DbQueryPage(handle, query)).decodeEnvelope()

    override suspend fun count(table: String, filter: DbFilter?): Long =
        hostCallback.invokeHost(EchoHostCallbackRequest.DbCount(handle, table, filter)).decodeEnvelope()

    override suspend fun write(mutations: List<DbMutation>) {
        if (mutations.isEmpty()) return
        hostCallback.invokeHost(EchoHostCallbackRequest.DbWrite(handle, mutations)).decodeUnitEnvelope()
    }

    override suspend fun close() {
        hostCallback.invokeHost(EchoHostCallbackRequest.DbClose(handle)).decodeUnitEnvelope()
    }
}

private class WasmEchoAccounts(
    private val hostCallback: ExtensionHostCallback?,
) : EchoAccounts {
    private fun requireHost(): ExtensionHostCallback =
        requireNotNull(hostCallback) { "Accounts require an active host callback" }

    override suspend fun current(): Account? =
        requireHost().invokeHost(EchoHostCallbackRequest.AccountCurrent).decodeEnvelope()

    override suspend fun list(): List<Account> =
        requireHost().invokeHost(EchoHostCallbackRequest.AccountList).decodeEnvelope()

    override suspend fun getSecret(key: String, accountId: String?): String? =
        requireHost().invokeHost(EchoHostCallbackRequest.AccountSecretGet(key, accountId)).decodeEnvelope()

    override suspend fun getSecrets(accountId: String?): Map<String, String> =
        requireHost().invokeHost(EchoHostCallbackRequest.AccountSecretsGet(accountId)).decodeEnvelope()

    override suspend fun putSecret(key: String, value: String, accountId: String?) {
        requireHost().invokeHost(EchoHostCallbackRequest.AccountSecretPut(key, value, accountId)).decodeUnitEnvelope()
    }

    override suspend fun putSecrets(secrets: Map<String, String>, accountId: String?) {
        if (secrets.isEmpty()) return
        requireHost().invokeHost(EchoHostCallbackRequest.AccountSecretsPut(secrets, accountId)).decodeUnitEnvelope()
    }

    override suspend fun removeSecret(key: String, accountId: String?) {
        requireHost().invokeHost(EchoHostCallbackRequest.AccountSecretRemove(key, accountId)).decodeUnitEnvelope()
    }

    override suspend fun upsert(
        account: Account,
        secrets: Map<String, String>?,
        replaceSecrets: Boolean,
        select: Boolean,
    ) {
        requireHost().invokeHost(
            EchoHostCallbackRequest.AccountUpsert(account, secrets, replaceSecrets, select),
        ).decodeUnitEnvelope()
    }

    override suspend fun select(accountId: String?) {
        requireHost().invokeHost(EchoHostCallbackRequest.AccountSelect(accountId)).decodeUnitEnvelope()
    }

    override suspend fun signOut(accountId: String?) {
        requireHost().invokeHost(EchoHostCallbackRequest.AccountSignOut(accountId)).decodeUnitEnvelope()
    }

    override suspend fun requestReauth(message: String?, accountId: String?) {
        requireHost().invokeHost(EchoHostCallbackRequest.AccountRequestReauth(message, accountId)).decodeUnitEnvelope()
    }
}

private class WasmEchoMessages(
    private val hostCallback: ExtensionHostCallback?,
) : EchoMessages {
    override suspend fun show(text: String) {
        val cb = hostCallback ?: return
        cb.invokeHost(EchoHostCallbackRequest.MessageShow(text, actionLabel = null)).decodeEnvelope<Boolean>()
    }

    override suspend fun show(text: String, actionLabel: String, onAction: suspend () -> Unit) {
        val cb = hostCallback ?: return
        val clicked = cb.invokeHost(EchoHostCallbackRequest.MessageShow(text, actionLabel)).decodeEnvelope<Boolean>()
        if (clicked) {
            onAction()
        }
    }
}

private class WasmEchoWebView(
    private val hostCallback: ExtensionHostCallback?,
) : EchoWebView {
    override suspend fun run(task: WebViewTask): WebViewResult {
        val cb = requireNotNull(hostCallback) { "WebView requires an active host callback" }
        return cb.invokeHost(EchoHostCallbackRequest.WebViewRun(task)).decodeEnvelope()
    }
}

private class WasmEchoExtensions(
    private val hostCallback: ExtensionHostCallback?,
) : EchoExtensions {
    override suspend fun list(): List<RemoteExtensionInfo> {
        val cb = hostCallback ?: return emptyList()
        return cb.invokeHost(EchoHostCallbackRequest.ExtList).decodeEnvelope()
    }

    override suspend fun listWith(capability: Capability): List<RemoteExtensionInfo> {
        val cb = hostCallback ?: return emptyList()
        return cb.invokeHost(EchoHostCallbackRequest.ExtListWith(capability)).decodeEnvelope()
    }

    override suspend fun get(id: String): RemoteExtension? {
        val cb = hostCallback ?: return null
        val info = cb.invokeHost(EchoHostCallbackRequest.ExtGet(id))
            .decodeEnvelope<RemoteExtensionInfo?>() ?: return null
        val rawFactory = WireRawStreamFactory { raw ->
            createHostCallbackRawStream(
                extensionId = info.id,
                streamHandle = raw.handle,
                contentLength = raw.contentLength,
                seekable = raw.seekable,
                invokeHost = cb::invokeHost,
            )
        }
        return RemoteExtensionWireClient(info, rawFactory) { request ->
            cb.invokeHost(EchoHostCallbackRequest.ExtInvoke(info.id, request)).decodeEnvelope()
        }
    }
}

private class WasmEchoEventEmitter(
    private val hostCallback: ExtensionHostCallback?,
) : EchoEventEmitter {
    override suspend fun emit(event: ExtensionEvent) {
        val cb = hostCallback ?: return
        cb.invokeHost(EchoHostCallbackRequest.PushEvent(event)).decodeUnitEnvelope()
    }
}

private class WasmEchoNativeDriver(
    private val hostCallback: ExtensionHostCallback,
    override val platformKey: String?,
) : EchoNativeDriver {
    override val isAvailable: Boolean = true

    override suspend fun call(method: String, payload: ByteArray): ByteArray =
        hostCallback.invokeHost(EchoHostCallbackRequest.DriverCall(method, payload)).decodeEnvelope()

    override suspend fun close() {
        hostCallback.invokeHost(EchoHostCallbackRequest.DriverClose).decodeUnitEnvelope()
    }
}

private class WasmEchoFiles(
    private val hostCallback: ExtensionHostCallback,
) : EchoFiles {
    override suspend fun capabilities(): EchoFilesCapabilities =
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesCapabilities).decodeEnvelope()

    override suspend fun pickFolder(title: String?, initialPath: String?): EchoFileRoot? =
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesPickFolder(title, initialPath)).decodeEnvelope()

    override suspend fun suggestedMusicFolders(): List<EchoFileRoot> =
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesSuggestedMusicFolders).decodeEnvelope()

    override suspend fun addFolderPath(path: String): EchoFileRoot? =
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesAddFolderPath(path)).decodeEnvelope()

    override suspend fun hasReadAccess(root: EchoFileRoot): Boolean =
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesHasReadAccess(root)).decodeEnvelope()

    override suspend fun releaseRoot(root: EchoFileRoot) {
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesReleaseRoot(root)).decodeUnitEnvelope()
    }

    override suspend fun startScan(
        root: EchoFileRoot,
        audioExtensions: Set<String>,
        coverFileNames: Set<String>,
        lyricExtensions: Set<String>,
        ignoreNomedia: Boolean,
    ): String = hostCallback.invokeHost(
        EchoHostCallbackRequest.FilesStartScan(
            root = root,
            audioExtensions = audioExtensions,
            coverFileNames = coverFileNames,
            lyricExtensions = lyricExtensions,
            ignoreNomedia = ignoreNomedia,
        ),
    ).decodeEnvelope()

    override suspend fun pollScanChunk(sessionId: String, maxEntries: Int): EchoFileScanChunk =
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesPollScanChunk(sessionId, maxEntries)).decodeEnvelope()

    override suspend fun finishScan(sessionId: String) {
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesFinishScan(sessionId)).decodeUnitEnvelope()
    }

    override suspend fun readHeaderAndTail(
        rootId: String,
        relativePath: String,
        playUri: String,
        headBytes: Int,
        tailBytes: Int,
        parseOggGranule: Boolean,
    ): EchoFileSliceResult = hostCallback.invokeHost(
        EchoHostCallbackRequest.FilesReadHeaderAndTail(
            rootId = rootId,
            relativePath = relativePath,
            playUri = playUri,
            headBytes = headBytes,
            tailBytes = tailBytes,
            parseOggGranule = parseOggGranule,
        ),
    ).decodeEnvelope()

    override suspend fun readRange(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
    ): ByteArray = hostCallback.invokeHost(
        EchoHostCallbackRequest.FilesReadRange(
            rootId = rootId,
            relativePath = relativePath,
            playUri = playUri,
            offset = offset,
            length = length,
        ),
    ).decodeEnvelope()

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        maxBytes: Int,
    ): String? = hostCallback.invokeHost(
        EchoHostCallbackRequest.FilesReadTextFile(
            rootId = rootId,
            relativePath = relativePath,
            playUri = playUri,
            maxBytes = maxBytes,
        ),
    ).decodeEnvelope()

    override suspend fun extractToCache(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
        cacheSubdir: String,
        mimeTypeHint: String?,
    ): String? = hostCallback.invokeHost(
        EchoHostCallbackRequest.FilesExtractToCache(
            rootId = rootId,
            relativePath = relativePath,
            playUri = playUri,
            offset = offset,
            length = length,
            cacheSubdir = cacheSubdir,
            mimeTypeHint = mimeTypeHint,
        ),
    ).decodeEnvelope()

    override suspend fun resolveCachedImage(cacheSubdir: String, key: String): ImageSource? =
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesResolveCachedImage(cacheSubdir, key)).decodeEnvelope()

    override suspend fun resolveFolderCoverSource(rootId: String, playUri: String): ImageSource? =
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesResolveFolderCoverSource(rootId, playUri)).decodeEnvelope()

    override suspend fun setWatchedRoots(roots: List<EchoFileRoot>) {
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesSetWatchedRoots(roots)).decodeUnitEnvelope()
    }

    override suspend fun pollWatchChanges(): Boolean =
        hostCallback.invokeHost(EchoHostCallbackRequest.FilesPollWatchChanges).decodeEnvelope()
}

private class WasmEchoCliSession(
    private val hostCallback: ExtensionHostCallback?,
) : EchoCliSession {
    override suspend fun println(text: String) {
        val cb = hostCallback ?: return
        cb.invokeHost(EchoHostCallbackRequest.CliPrint(text, isError = false)).decodeUnitEnvelope()
    }

    override suspend fun error(text: String) {
        val cb = hostCallback ?: return
        cb.invokeHost(EchoHostCallbackRequest.CliPrint(text, isError = true)).decodeUnitEnvelope()
    }

    override suspend fun prompt(label: String, default: String?, secret: Boolean): String? {
        val cb = hostCallback ?: return default
        return cb.invokeHost(EchoHostCallbackRequest.CliPrompt(label, default, secret)).decodeEnvelope()
    }

    override suspend fun confirm(message: String, default: Boolean): Boolean {
        val cb = hostCallback ?: return default
        return cb.invokeHost(EchoHostCallbackRequest.CliConfirm(message, default)).decodeEnvelope()
    }

    override suspend fun choose(title: String, options: List<CliChoiceOption>): String? {
        val cb = hostCallback ?: return null
        return cb.invokeHost(EchoHostCallbackRequest.CliChoose(title, options)).decodeEnvelope()
    }
}

private class WasmEchoImageProcessor(
    private val hostCallback: ExtensionHostCallback,
) : EchoImageProcessor {
    override suspend fun reencode(
        bytes: ByteArray,
        options: ImageEncodeOptions,
    ): EncodedImage = hostCallback
        .invokeHost(EchoHostCallbackRequest.ImageReencode(bytes, options))
        .decodeEnvelope()
}

private object WasmEchoLogger : EchoLogger {
    override suspend fun debug(message: String) {
        ExtensionLog.debug(message)
    }

    override suspend fun info(message: String) {
        ExtensionLog.info(message)
    }

    override suspend fun warn(message: String) {
        ExtensionLog.warn(message)
    }

    override suspend fun error(message: String, cause: String?) {
        ExtensionLog.error(if (cause != null) "$message: $cause" else message)
    }
}

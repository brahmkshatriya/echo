package dev.brahmkshatriya.echo.wasm

import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.dsl.EchoCredentials
import dev.brahmkshatriya.echo.dsl.EchoEventEmitter
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.asException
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
import dev.brahmkshatriya.wasmtime.extension.ExtensionHostCallback
import dev.brahmkshatriya.wasmtime.extension.ExtensionLog
import dev.brahmkshatriya.wasmtime.extension.ExtensionRemoteResources
import dev.brahmkshatriya.wasmtime.extension.WasmtimeExtensionCall
import dev.brahmkshatriya.wasmtime.extension.WasmtimeExtensionExecution
import dev.brahmkshatriya.wasmtime.extension.WasmtimeExtensionLifecycle
import dev.brahmkshatriya.wasmtime.extension.registerWasmtimeExtensionCall
import io.ktor.client.HttpClient
import io.ktor.client.engine.wasi.Wasi
import kotlinx.coroutines.CancellationException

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
 * Registers [bundle] with the host runtime's shared Wasmtime extension dispatcher.
 *
 * Echo Wasm extensions invoke this once from `main()`, keeping all Wasmtime ABI framing,
 * method-ID dispatch, and lifecycle glue inside the host-bundled `echo:lib` and `guest-runtime`
 * modules instead of duplicating it in every `.ewasm` binary.
 */
public fun registerEchoWasmBundle(bundle: EchoBundle) {
    val bridge = EchoWasmBundleBridge(bundle)
    registerWasmtimeExtensionCall(createEchoExtensionCall(bridge))
}

private fun createEchoExtensionCall(bridge: EchoWasmBundleBridge): WasmtimeExtensionCall =
    WasmtimeExtensionCall { methodId, argumentBytes ->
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
                    val arguments = decodeWasmtimeArguments(argumentBytes)
                    bridge.streamRead(decodeWasmtimeLong(arguments[0]), decodeWasmtimeInt(arguments[1]))
                }

                ECHO_METHOD_STREAM_WRITE -> {
                    val arguments = decodeWasmtimeArguments(argumentBytes)
                    encodeWasmtimeInt(bridge.streamWrite(decodeWasmtimeLong(arguments[0]), arguments[1]))
                }

                ECHO_METHOD_STREAM_CLOSE -> {
                    val arguments = decodeWasmtimeArguments(argumentBytes)
                    bridge.streamClose(decodeWasmtimeLong(arguments[0]), decodeWasmtimeInt(arguments[1]))
                    ByteArray(0)
                }

                else -> error("unknown EchoWasmBridge method id: $methodId")
            }
            WasmtimeExtensionExecution.success(result)
        } catch (cause: CancellationException) {
            WasmtimeExtensionExecution.cancelled(
                type = cause::class.simpleName ?: "CancellationException",
                message = cause.message ?: "extension call cancelled",
            )
        } catch (cause: Throwable) {
            WasmtimeExtensionExecution.failure(
                type = cause::class.simpleName ?: "Throwable",
                message = cause.message ?: "extension call failed",
            )
        }
    }

private fun decodeWasmtimeArguments(bytes: ByteArray): List<ByteArray> {
    require(bytes.size >= 4) { "truncated Wasmtime argument frame" }
    var offset = 0
    fun readInt(): Int {
        require(offset + 4 <= bytes.size) { "truncated Wasmtime argument frame" }
        return ((bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)).also { offset += 4 }
    }
    val count = readInt()
    require(count == 2) {
        "Wasmtime argument count mismatch: expected 2, got $count"
    }
    val result = ArrayList<ByteArray>(count)
    repeat(count) {
        val length = readInt()
        require(length >= 0 && offset + length <= bytes.size) {
            "invalid Wasmtime argument length: $length"
        }
        result += bytes.copyOfRange(offset, offset + length)
        offset += length
    }
    require(offset == bytes.size) { "trailing bytes in Wasmtime argument frame" }
    return result
}

private fun encodeWasmtimeInt(value: Int): ByteArray = byteArrayOf(
    value.toByte(),
    (value ushr 8).toByte(),
    (value ushr 16).toByte(),
    (value ushr 24).toByte(),
)

private fun decodeWasmtimeInt(bytes: ByteArray): Int {
    require(bytes.size == 4) { "invalid Wasmtime Int payload size: ${bytes.size}" }
    return (bytes[0].toInt() and 0xff) or
        ((bytes[1].toInt() and 0xff) shl 8) or
        ((bytes[2].toInt() and 0xff) shl 16) or
        ((bytes[3].toInt() and 0xff) shl 24)
}

private fun decodeWasmtimeLong(bytes: ByteArray): Long {
    require(bytes.size == 8) { "invalid Wasmtime Long payload size: ${bytes.size}" }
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
 * `wasmtime-kmp` `guest-runtime` primitives and a multiplexed [ExtensionHostCallback].
 */
public class EchoWasmBundleBridge(
    bundle: EchoBundle,
) : EchoWasmBridge, WasmtimeExtensionLifecycle {
    private var activeHttpClient: HttpClient? = null

    private val dispatcher = EchoBridgeDispatcher(
        bundle = bundle,
        servicesFactory = { req ->
            activeHttpClient?.close()
            val httpClient = HttpClient(Wasi) {
                expectSuccess = false
            }.also { activeHttpClient = it }
            val hostCallback = req.hostCallbackHandle?.let(::ExtensionHostCallback)
            EchoHostServices(
                info = req.info,
                http = httpClient,
                storage = WasmEchoStorage(
                    hostCallback = hostCallback,
                    shared = false,
                    enabled = req.storageEnabled,
                    extensionId = req.info.id,
                ),
                credentials = WasmEchoCredentials(hostCallback, shared = false),
                messages = WasmEchoMessages(hostCallback),
                webView = WasmEchoWebView(hostCallback),
                extensions = WasmEchoExtensions(hostCallback),
                initialNetworkState = req.initialNetworkState,
                log = WasmEchoLogger,
                events = WasmEchoEventEmitter(hostCallback),
                packageStorage = if (req.sharedStorageEnabled) {
                    WasmEchoStorage(
                        hostCallback = hostCallback,
                        shared = true,
                        enabled = true,
                        extensionId = req.info.id,
                    )
                } else {
                    null
                },
                packageCredentials = if (req.sharedCredentialsEnabled) {
                    WasmEchoCredentials(hostCallback, shared = true)
                } else {
                    null
                },
                initialSettings = req.initialSettings,
                writeSetting = { key, encodedValue ->
                    hostCallback?.invokeHost(EchoHostCallbackRequest.SettingWrite(key, encodedValue))
                        ?.decodeUnitEnvelope()
                },
            )
        },
    )

    override suspend fun onUnload() {
        try {
            dispatcher.shutdown()
        } finally {
            activeHttpClient?.close()
            activeHttpClient = null
        }
    }

    override suspend fun handshake(request: ByteArray): ByteArray = dispatcher.handshake(request)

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
    private val enabled: Boolean,
    private val extensionId: String,
) : EchoStorage {
    private fun requireHost(): ExtensionHostCallback {
        if (!enabled) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' does not have ${if (shared) "shared " else ""}storage permission",
            )
        }
        return requireNotNull(hostCallback) { "Storage requires an active host callback" }
    }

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
}

private class WasmEchoCredentials(
    private val hostCallback: ExtensionHostCallback?,
    private val shared: Boolean,
) : EchoCredentials {
    private fun requireHost(): ExtensionHostCallback =
        requireNotNull(hostCallback) { "Credentials require an active host callback" }

    override suspend fun get(key: String): String? =
        requireHost().invokeHost(EchoHostCallbackRequest.CredentialGet(key, shared)).decodeEnvelope()

    override suspend fun put(key: String, value: String) {
        requireHost().invokeHost(EchoHostCallbackRequest.CredentialPut(key, value, shared)).decodeUnitEnvelope()
    }

    override suspend fun remove(key: String) {
        requireHost().invokeHost(EchoHostCallbackRequest.CredentialRemove(key, shared)).decodeUnitEnvelope()
    }

    override suspend fun bindHttpHeader(
        name: String,
        headerName: String,
        headerValue: String,
        allowedHosts: List<String>,
    ) {
        requireHost().invokeHost(
            EchoHostCallbackRequest.CredentialBindHttp(name, headerName, headerValue, allowedHosts, shared),
        ).decodeUnitEnvelope()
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

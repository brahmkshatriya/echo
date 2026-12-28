package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.wasmtime.WasmtimeHttpHeader
import dev.brahmkshatriya.wasmtime.WasmtimePermissionDeniedException
import dev.brahmkshatriya.wasmtime.WasmtimeReceiveResult
import dev.brahmkshatriya.wasmtime.WasmtimeSocketAddress
import dev.brahmkshatriya.wasmtime.WasmtimeSocketHandler
import dev.brahmkshatriya.wasmtime.WasmtimeTcpServerSocket
import dev.brahmkshatriya.wasmtime.WasmtimeTcpSocket
import dev.brahmkshatriya.wasmtime.WasmtimeUdpDatagram
import dev.brahmkshatriya.wasmtime.WasmtimeUdpSocket
import dev.brahmkshatriya.wasmtime.WasmtimeWebSocketConnectRequest
import dev.brahmkshatriya.wasmtime.WasmtimeWebSocketConnectResponse
import dev.brahmkshatriya.wasmtime.WasmtimeWebSocketFrame
import dev.brahmkshatriya.wasmtime.WasmtimeWebSocketFrameType
import dev.brahmkshatriya.wasmtime.WasmtimeWebSocketHandler
import dev.brahmkshatriya.wasmtime.WasmtimeWebSocketSession
import io.ktor.client.HttpClient
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.headers
import io.ktor.http.HttpHeaders
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds

internal const val MAX_TCP_READ_BYTES: Int = 1024 * 1024
internal const val MAX_UDP_PAYLOAD_BYTES: Int = 65_507

internal suspend fun <T> ReceiveChannel<T>.receiveWithTimeout(timeoutMs: Long): ChannelResult<T>? =
    if (timeoutMs <= 0L) {
        val tried = tryReceive()
        if (tried.isFailure && !tried.isClosed) null else tried
    } else {
        withTimeoutOrNull(timeoutMs.milliseconds) { receiveCatching() }
    }

/**
 * Host-side WebSocket and TCP/UDP socket coordinator backing Ktor (`ktor-client-wasi` and
 * `ktor-network`) inside Wasmtime extensions, with per-extension sandbox permission enforcement.
 */
public class EchoHostNetwork(
    private val borrowedHttpClient: HttpClient? = null,
    private val enforceWebSocketPermissions: Boolean = true,
    private val enforceSocketPermissions: Boolean = true,
) : AutoCloseable {
    private val initLock = Mutex()

    @Volatile
    private var closed = false

    @Volatile
    private var ownedWsHttpClient: HttpClient? = null

    @Volatile
    private var socketDriver: PlatformSocketDriver? = null

    public fun webSocketHandlerFor(entry: EchoExtensionEntry): WasmtimeWebSocketHandler =
        effectiveWebSocketHandlerFor(entry) { EchoEffectivePermissions(entry.permissions) }

    public fun webSocketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoExtensionPermissions,
    ): WasmtimeWebSocketHandler =
        effectiveWebSocketHandlerFor(entry) { EchoEffectivePermissions(permissionsProvider()) }

    public fun effectiveWebSocketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoEffectivePermissions,
    ): WasmtimeWebSocketHandler =
        WasmtimeWebSocketHandler { request: WasmtimeWebSocketConnectRequest ->
            check(!closed) { "EchoHostNetwork is closed" }
            if (enforceWebSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkWebSocketUrl(entry.id, permissionsProvider(), request.url)
                }
            }
            val client = ensureWebSocketHttpClient()
            val session = client.webSocketSession(request.url) {
                headers {
                    request.headers
                        .filterNot { isRestrictedWebSocketHeader(it.name) }
                        .forEach { append(it.name, it.value) }
                }
            }
            val responseHeaders = extractWebSocketResponseHeaders(session)
            WasmtimeWebSocketConnectResponse(
                session = KtorWasmtimeWebSocketSession(request.url, session),
                responseHeaders = responseHeaders,
            )
        }

    private fun extractWebSocketResponseHeaders(session: DefaultClientWebSocketSession): List<WasmtimeHttpHeader> =
        try {
            session.call.response.headers.entries().flatMap { [name, values] ->
                if (name.startsWith("X-Ktor-Wasi-", ignoreCase = true)) {
                    emptyList()
                } else {
                    values.map { value -> WasmtimeHttpHeader(name, value) }
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }

    public fun socketHandlerFor(entry: EchoExtensionEntry): WasmtimeSocketHandler =
        effectiveSocketHandlerFor(entry) { EchoEffectivePermissions(entry.permissions) }

    public fun socketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoExtensionPermissions,
    ): WasmtimeSocketHandler =
        effectiveSocketHandlerFor(entry) { EchoEffectivePermissions(permissionsProvider()) }

    public fun effectiveSocketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoEffectivePermissions,
    ): WasmtimeSocketHandler = object : WasmtimeSocketHandler {
        override suspend fun connectTcp(
            host: String,
            port: Int,
            timeoutMs: Long?,
            noDelay: Boolean,
            keepAlive: Boolean?,
        ): WasmtimeTcpSocket {
            check(!closed) { "EchoHostNetwork is closed" }
            if (enforceSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkTcpEndpoint(entry.id, permissionsProvider(), host, port)
                }
            }
            return ensureSocketDriver().connectTcp(host, port, timeoutMs, noDelay, keepAlive)
        }

        override suspend fun bindTcp(
            localHost: String,
            localPort: Int,
            backlog: Int,
            reuseAddress: Boolean,
        ): WasmtimeTcpServerSocket {
            check(!closed) { "EchoHostNetwork is closed" }
            if (enforceSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkTcpBind(entry.id, permissionsProvider(), localHost, localPort)
                }
            }
            return ensureSocketDriver().bindTcp(localHost, localPort, backlog, reuseAddress)
        }

        override suspend fun bindUdp(
            localHost: String,
            localPort: Int,
            broadcast: Boolean,
            reuseAddress: Boolean,
        ): WasmtimeUdpSocket {
            check(!closed) { "EchoHostNetwork is closed" }
            if (enforceSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkUdpBind(entry.id, permissionsProvider(), localHost, localPort)
                }
            }
            val delegate = ensureSocketDriver().bindUdp(localHost, localPort, broadcast, reuseAddress)
            return wrapUdpSendGuard(entry.id, permissionsProvider, delegate)
        }

        override suspend fun connectUdp(
            host: String,
            port: Int,
            localHost: String?,
            localPort: Int,
            broadcast: Boolean,
            reuseAddress: Boolean,
        ): WasmtimeUdpSocket {
            check(!closed) { "EchoHostNetwork is closed" }
            if (enforceSocketPermissions) {
                checkPermission {
                    val effective = permissionsProvider()
                    EchoPermissionEnforcer.checkUdpEndpoint(entry.id, effective, host, port)
                    if (localHost != null || localPort != 0) {
                        EchoPermissionEnforcer.checkUdpBind(entry.id, effective, localHost ?: "0.0.0.0", localPort)
                    }
                }
            }
            val delegate = ensureSocketDriver().connectUdp(host, port, localHost, localPort, broadcast, reuseAddress)
            return wrapUdpSendGuard(entry.id, permissionsProvider, delegate)
        }
    }

    internal fun wrapUdpSendGuard(
        extensionId: String,
        permissionsProvider: () -> EchoEffectivePermissions,
        delegate: WasmtimeUdpSocket,
    ): WasmtimeUdpSocket = PermissionEnforcedUdpSocket(
        delegate = delegate,
        checkSend = { destHost, destPort ->
            if (enforceSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkUdpEndpoint(extensionId, permissionsProvider(), destHost, destPort)
                }
            }
        },
    )

    private suspend fun ensureWebSocketHttpClient(): HttpClient {
        check(!closed) { "EchoHostNetwork is closed" }
        val borrowed = borrowedHttpClient
        if (borrowed?.pluginOrNull(WebSockets) != null) {
            return borrowed
        }
        ownedWsHttpClient?.let { return it }
        return initLock.withLock {
            check(!closed) { "EchoHostNetwork is closed" }
            ownedWsHttpClient ?: HttpClient {
                expectSuccess = false
                followRedirects = false
                install(WebSockets)
            }.also { created ->
                ownedWsHttpClient = created
                if (closed) {
                    ownedWsHttpClient = null
                    created.close()
                    error("EchoHostNetwork is closed")
                }
            }
        }
    }

    internal suspend fun ensureSocketDriver(): PlatformSocketDriver {
        check(!closed) { "EchoHostNetwork is closed" }
        socketDriver?.let { return it }
        return initLock.withLock {
            check(!closed) { "EchoHostNetwork is closed" }
            socketDriver ?: createPlatformSocketDriver().also { created ->
                socketDriver = created
                if (closed) {
                    socketDriver = null
                    created.close()
                    error("EchoHostNetwork is closed")
                }
            }
        }
    }

    override fun close() {
        closed = true
        val driver = socketDriver
        socketDriver = null
        try {
            driver?.close()
        } catch (_: Throwable) {
        }
        val wsClient = ownedWsHttpClient
        ownedWsHttpClient = null
        try {
            wsClient?.close()
        } catch (_: Throwable) {
        }
    }
}

internal inline fun checkPermission(block: () -> Unit) {
    try {
        block()
    } catch (ex: EchoException) {
        throw WasmtimePermissionDeniedException(ex.message ?: "Permission denied", ex)
    }
}

private class KtorWasmtimeWebSocketSession(
    private val url: String,
    private val session: DefaultClientWebSocketSession,
) : WasmtimeWebSocketSession {
    private val sendLock = Mutex()
    private val receiveLock = Mutex()

    @Volatile
    private var closed = false
    @Volatile
    private var sessionCancelled = false
    private var emittedClose = false

    override suspend fun send(frame: WasmtimeWebSocketFrame) {
        sendLock.withLock {
            if (closed) throw IllegalStateException("WebSocket '$url' is closed")
            when (frame.type) {
                WasmtimeWebSocketFrameType.Text -> session.send(Frame.Text(fin = frame.fin, data = frame.data))
                WasmtimeWebSocketFrameType.Binary -> session.send(Frame.Binary(fin = frame.fin, data = frame.data))
                WasmtimeWebSocketFrameType.Close -> {
                    val reason = decodeCloseReason(frame.data)
                    session.close(reason)
                }
                WasmtimeWebSocketFrameType.Ping -> session.send(Frame.Ping(data = frame.data))
                WasmtimeWebSocketFrameType.Pong -> session.send(Frame.Pong(data = frame.data))
            }
        }
    }

    override suspend fun receive(timeoutMs: Long): WasmtimeReceiveResult<WasmtimeWebSocketFrame> = receiveLock.withLock {
        if (closed) return@withLock WasmtimeReceiveResult.Closed
        val result = session.incoming.receiveWithTimeout(timeoutMs)
            ?: return@withLock WasmtimeReceiveResult.Timeout
        if (result.isClosed) {
            return@withLock handleClosedChannel(result.exceptionOrNull())
        }
        WasmtimeReceiveResult.Value(mapIncomingFrame(result.getOrThrow()))
    }

    private suspend fun handleClosedChannel(cause: Throwable?): WasmtimeReceiveResult<WasmtimeWebSocketFrame> {
        if (cause != null && !closed) {
            throw cause
        }
        if (emittedClose || closed) {
            return WasmtimeReceiveResult.Closed
        }
        val reason = awaitCloseReasonOrNull() ?: return WasmtimeReceiveResult.Closed
        emittedClose = true
        return WasmtimeReceiveResult.Value(
            WasmtimeWebSocketFrame(
                type = WasmtimeWebSocketFrameType.Close,
                data = encodeClosePayload(reason.code, reason.message),
                fin = true,
            ),
        )
    }

    private suspend fun awaitCloseReasonOrNull(): CloseReason? = try {
        withTimeoutOrNull(100.milliseconds) { session.closeReason.await() }
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Throwable) {
        null
    }

    @Suppress("REDUNDANT_ELSE_IN_WHEN")
    private fun mapIncomingFrame(frame: Frame): WasmtimeWebSocketFrame = when (frame) {
        is Frame.Text -> WasmtimeWebSocketFrame(WasmtimeWebSocketFrameType.Text, frame.data, frame.fin)
        is Frame.Binary -> WasmtimeWebSocketFrame(WasmtimeWebSocketFrameType.Binary, frame.data, frame.fin)
        is Frame.Close -> {
            emittedClose = true
            WasmtimeWebSocketFrame(WasmtimeWebSocketFrameType.Close, frame.data, fin = true)
        }
        is Frame.Ping -> WasmtimeWebSocketFrame(WasmtimeWebSocketFrameType.Ping, frame.data, fin = true)
        is Frame.Pong -> WasmtimeWebSocketFrame(WasmtimeWebSocketFrameType.Pong, frame.data, fin = true)
        else -> error("Unsupported WebSocket frame type: ${frame::class.simpleName}")
    }

    private fun cancelSession() {
        if (sessionCancelled) return
        sessionCancelled = true
        try {
            session.cancel()
        } catch (_: Throwable) {
        }
    }

    override suspend fun close(code: Short, reason: String) {
        withContext(NonCancellable) {
            sendLock.withLock {
                if (closed || sessionCancelled) return@withLock
                closed = true
                var gracefulSucceeded = false
                try {
                    gracefulSucceeded = withTimeoutOrNull(1_000.milliseconds) {
                        session.close(CloseReason(code, reason))
                        true
                    } == true
                } catch (_: Throwable) {
                } finally {
                    if (!gracefulSucceeded) {
                        cancelSession()
                    }
                }
            }
        }
    }

    override fun closeNow() {
        closed = true
        cancelSession()
    }
}

private class PermissionEnforcedUdpSocket(
    private val delegate: WasmtimeUdpSocket,
    private val checkSend: (host: String, port: Int) -> Unit,
) : WasmtimeUdpSocket {
    override val localAddress: WasmtimeSocketAddress get() = delegate.localAddress
    override val remoteAddress: WasmtimeSocketAddress? get() = delegate.remoteAddress

    override suspend fun send(host: String, port: Int, data: ByteArray) {
        checkSend(host, port)
        delegate.send(host, port, data)
    }

    override suspend fun receive(timeoutMs: Long): WasmtimeReceiveResult<WasmtimeUdpDatagram> =
        delegate.receive(timeoutMs)

    override suspend fun close() = delegate.close()

    override fun closeNow(): Unit = delegate.closeNow()
}

internal fun encodeClosePayload(code: Short, reason: String): ByteArray {
    val rawReason = reason.encodeToByteArray()
    val reasonLen = minOf(rawReason.size, 123)
    val out = ByteArray(2 + reasonLen)
    out[0] = ((code.toInt() ushr 8) and 0xFF).toByte()
    out[1] = (code.toInt() and 0xFF).toByte()
    rawReason.copyInto(out, destinationOffset = 2, startIndex = 0, endIndex = reasonLen)
    return out
}

internal fun decodeCloseReason(data: ByteArray): CloseReason {
    if (data.size < 2) return CloseReason(CloseReason.Codes.NORMAL, "")
    val code = (((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)).toShort()
    val message = if (data.size > 2) data.decodeToString(startIndex = 2, endIndex = data.size) else ""
    return CloseReason(code, message)
}

internal fun isRestrictedWebSocketHeader(name: String): Boolean =
    name.equals(HttpHeaders.Host, ignoreCase = true) ||
        name.equals(HttpHeaders.Upgrade, ignoreCase = true) ||
        name.equals(HttpHeaders.Connection, ignoreCase = true) ||
        name.equals(HttpHeaders.SecWebSocketKey, ignoreCase = true) ||
        name.equals(HttpHeaders.SecWebSocketVersion, ignoreCase = true) ||
        name.equals(HttpHeaders.SecWebSocketExtensions, ignoreCase = true) ||
        name.equals(HttpHeaders.ContentLength, ignoreCase = true) ||
        name.equals(HttpHeaders.TransferEncoding, ignoreCase = true)

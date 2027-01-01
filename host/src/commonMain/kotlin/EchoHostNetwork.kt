package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.nanowasm.NanoWasmHttpHeader
import dev.brahmkshatriya.nanowasm.NanoWasmPermissionDeniedException
import dev.brahmkshatriya.nanowasm.NanoWasmReceiveResult
import dev.brahmkshatriya.nanowasm.NanoWasmSocketAddress
import dev.brahmkshatriya.nanowasm.NanoWasmSocketHandler
import dev.brahmkshatriya.nanowasm.NanoWasmTcpServerSocket
import dev.brahmkshatriya.nanowasm.NanoWasmTcpSocket
import dev.brahmkshatriya.nanowasm.NanoWasmUdpDatagram
import dev.brahmkshatriya.nanowasm.NanoWasmUdpSocket
import dev.brahmkshatriya.nanowasm.NanoWasmWebSocketConnectRequest
import dev.brahmkshatriya.nanowasm.NanoWasmWebSocketConnectResponse
import dev.brahmkshatriya.nanowasm.NanoWasmWebSocketFrame
import dev.brahmkshatriya.nanowasm.NanoWasmWebSocketFrameType
import dev.brahmkshatriya.nanowasm.NanoWasmWebSocketHandler
import dev.brahmkshatriya.nanowasm.NanoWasmWebSocketSession
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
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

internal interface DeadlinePauser {
    suspend fun <T> withPaused(block: suspend () -> T): T
}

internal suspend fun <T> ReceiveChannel<T>.receiveWithTimeout(timeoutMs: Long): ChannelResult<T>? =
    if (timeoutMs <= 0L) {
        val tried = tryReceive()
        if (tried.isFailure && !tried.isClosed) null else tried
    } else {
        withTimeoutOrNull(timeoutMs.milliseconds) { receiveCatching() }
    }

/**
 * Host-side WebSocket and TCP/UDP socket coordinator backing Ktor (`ktor-client-wasi` and
 * `ktor-network`) inside NanoWasm extensions, with per-extension sandbox permission enforcement.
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

    private val proxyHttpClientPool = EchoProxyHttpClientPool()

    @Volatile
    private var socketDriver: PlatformSocketDriver? = null

    public fun webSocketHandlerFor(entry: EchoExtensionEntry): NanoWasmWebSocketHandler =
        effectiveWebSocketHandlerFor(entry) { EchoEffectivePermissions(entry.permissions) }

    public fun webSocketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoExtensionPermissions,
    ): NanoWasmWebSocketHandler =
        effectiveWebSocketHandlerFor(entry) { EchoEffectivePermissions(permissionsProvider()) }

    public fun effectiveWebSocketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoEffectivePermissions,
    ): NanoWasmWebSocketHandler = effectiveWebSocketHandlerFor(entry, permissionsProvider, deadlinePauser = null)

    internal fun effectiveWebSocketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoEffectivePermissions,
        deadlinePauser: DeadlinePauser?,
    ): NanoWasmWebSocketHandler =
        NanoWasmWebSocketHandler { request: NanoWasmWebSocketConnectRequest ->
            check(!closed) { "EchoHostNetwork is closed" }
            if (enforceWebSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkWebSocketUrl(entry.id, permissionsProvider(), request.url)
                }
            }
            val proxyUrl = request.proxyUrl?.trim()?.takeIf(String::isNotEmpty)
            val client = if (proxyUrl != null) {
                proxyHttpClientPool.getOrCreate(
                    proxyUrl = proxyUrl,
                    installWebSockets = true,
                    followRedirects = false,
                    connectTimeoutMs = 15_000L,
                    socketTimeoutMs = 30_000L,
                    requestTimeoutMs = null,
                )
            } else {
                ensureWebSocketHttpClient()
            }
            val connectBlock: suspend () -> DefaultClientWebSocketSession = {
                client.webSocketSession(request.url) {
                    headers {
                        request.headers
                            .filterNot { isRestrictedWebSocketHeader(it.name) }
                            .forEach { append(it.name, it.value) }
                    }
                }
            }
            val session = deadlinePauser?.withPaused(connectBlock) ?: connectBlock()
            val responseHeaders = extractWebSocketResponseHeaders(session)
            val rawSession: NanoWasmWebSocketSession = KtorNanoWasmWebSocketSession(request.url, session)
            val wrappedSession = if (deadlinePauser != null) {
                DeadlinePausingWebSocketSession(rawSession, deadlinePauser)
            } else {
                rawSession
            }
            NanoWasmWebSocketConnectResponse(
                session = wrappedSession,
                responseHeaders = responseHeaders,
            )
        }

    private fun extractWebSocketResponseHeaders(session: DefaultClientWebSocketSession): List<NanoWasmHttpHeader> =
        try {
            session.call.response.headers.entries().flatMap { [name, values] ->
                if (name.startsWith("X-Ktor-Wasi-", ignoreCase = true)) {
                    emptyList()
                } else {
                    values.map { value -> NanoWasmHttpHeader(name, value) }
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }

    public fun socketHandlerFor(entry: EchoExtensionEntry): NanoWasmSocketHandler =
        effectiveSocketHandlerFor(entry) { EchoEffectivePermissions(entry.permissions) }

    public fun socketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoExtensionPermissions,
    ): NanoWasmSocketHandler =
        effectiveSocketHandlerFor(entry) { EchoEffectivePermissions(permissionsProvider()) }

    public fun effectiveSocketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoEffectivePermissions,
    ): NanoWasmSocketHandler = effectiveSocketHandlerFor(entry, permissionsProvider, deadlinePauser = null)

    internal fun effectiveSocketHandlerFor(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoEffectivePermissions,
        deadlinePauser: DeadlinePauser?,
    ): NanoWasmSocketHandler = object : NanoWasmSocketHandler {
        private suspend fun <T> maybePause(block: suspend () -> T): T =
            deadlinePauser?.withPaused(block) ?: block()

        override suspend fun connectTcp(
            host: String,
            port: Int,
            timeoutMs: Long?,
            noDelay: Boolean,
            keepAlive: Boolean?,
        ): NanoWasmTcpSocket {
            check(!closed) { "EchoHostNetwork is closed" }
            if (enforceSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkTcpEndpoint(entry.id, permissionsProvider(), host, port)
                }
            }
            val socket = maybePause { ensureSocketDriver().connectTcp(host, port, timeoutMs, noDelay, keepAlive) }
            return if (deadlinePauser != null) DeadlinePausingTcpSocket(socket, deadlinePauser) else socket
        }

        override suspend fun bindTcp(
            localHost: String,
            localPort: Int,
            backlog: Int,
            reuseAddress: Boolean,
        ): NanoWasmTcpServerSocket {
            check(!closed) { "EchoHostNetwork is closed" }
            if (enforceSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkTcpBind(entry.id, permissionsProvider(), localHost, localPort)
                }
            }
            val server = maybePause { ensureSocketDriver().bindTcp(localHost, localPort, backlog, reuseAddress) }
            return if (deadlinePauser != null) DeadlinePausingTcpServerSocket(server, deadlinePauser) else server
        }

        override suspend fun bindUdp(
            localHost: String,
            localPort: Int,
            broadcast: Boolean,
            reuseAddress: Boolean,
        ): NanoWasmUdpSocket {
            check(!closed) { "EchoHostNetwork is closed" }
            if (enforceSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkUdpBind(entry.id, permissionsProvider(), localHost, localPort)
                }
            }
            val delegate = maybePause { ensureSocketDriver().bindUdp(localHost, localPort, broadcast, reuseAddress) }
            val guarded = wrapUdpSendGuard(entry.id, permissionsProvider, delegate)
            return if (deadlinePauser != null) DeadlinePausingUdpSocket(guarded, deadlinePauser) else guarded
        }

        override suspend fun connectUdp(
            host: String,
            port: Int,
            localHost: String?,
            localPort: Int,
            broadcast: Boolean,
            reuseAddress: Boolean,
        ): NanoWasmUdpSocket {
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
            val delegate = maybePause {
                ensureSocketDriver().connectUdp(host, port, localHost, localPort, broadcast, reuseAddress)
            }
            val guarded = wrapUdpSendGuard(entry.id, permissionsProvider, delegate)
            return if (deadlinePauser != null) DeadlinePausingUdpSocket(guarded, deadlinePauser) else guarded
        }
    }

    internal fun wrapUdpSendGuard(
        extensionId: String,
        permissionsProvider: () -> EchoEffectivePermissions,
        delegate: NanoWasmUdpSocket,
    ): NanoWasmUdpSocket = PermissionEnforcedUdpSocket(
        delegate = delegate,
        checkSend = { destHost, destPort ->
            if (enforceSocketPermissions) {
                checkPermission {
                    EchoPermissionEnforcer.checkUdpEndpoint(extensionId, permissionsProvider(), destHost, destPort)
                }
            }
        },
    )

    internal suspend fun ensureWebSocketHttpClient(): HttpClient {
        check(!closed) { "EchoHostNetwork is closed" }
        val borrowed = borrowedHttpClient
        if (borrowed?.pluginOrNull(WebSockets) != null && borrowed.pluginOrNull(HttpTimeout) == null) {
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
        try {
            proxyHttpClientPool.close()
        } catch (_: Throwable) {
        }
    }
}

internal inline fun checkPermission(block: () -> Unit) {
    try {
        block()
    } catch (ex: EchoException) {
        throw NanoWasmPermissionDeniedException(ex.message ?: "Permission denied", ex)
    }
}

private class KtorNanoWasmWebSocketSession(
    private val url: String,
    private val session: DefaultClientWebSocketSession,
) : NanoWasmWebSocketSession {
    private val sendLock = Mutex()
    private val receiveLock = Mutex()

    @Volatile
    private var closed = false
    @Volatile
    private var sessionCancelled = false
    private var emittedClose = false

    override suspend fun send(frame: NanoWasmWebSocketFrame) {
        sendLock.withLock {
            if (closed) throw IllegalStateException("WebSocket '$url' is closed")
            when (frame.type) {
                NanoWasmWebSocketFrameType.Text -> session.send(Frame.Text(fin = frame.fin, data = frame.data))
                NanoWasmWebSocketFrameType.Binary -> session.send(Frame.Binary(fin = frame.fin, data = frame.data))
                NanoWasmWebSocketFrameType.Close -> {
                    val reason = decodeCloseReason(frame.data)
                    session.close(reason)
                }
                NanoWasmWebSocketFrameType.Ping -> session.send(Frame.Ping(data = frame.data))
                NanoWasmWebSocketFrameType.Pong -> session.send(Frame.Pong(data = frame.data))
            }
        }
    }

    override suspend fun receive(timeoutMs: Long): NanoWasmReceiveResult<NanoWasmWebSocketFrame> = receiveLock.withLock {
        if (closed) return@withLock NanoWasmReceiveResult.Closed
        val result = session.incoming.receiveWithTimeout(timeoutMs)
            ?: return@withLock NanoWasmReceiveResult.Timeout
        if (result.isClosed) {
            return@withLock handleClosedChannel(result.exceptionOrNull())
        }
        NanoWasmReceiveResult.Value(mapIncomingFrame(result.getOrThrow()))
    }

    private suspend fun handleClosedChannel(cause: Throwable?): NanoWasmReceiveResult<NanoWasmWebSocketFrame> {
        if (cause != null && !closed) {
            throw cause
        }
        if (emittedClose || closed) {
            return NanoWasmReceiveResult.Closed
        }
        val reason = awaitCloseReasonOrNull() ?: return NanoWasmReceiveResult.Closed
        emittedClose = true
        return NanoWasmReceiveResult.Value(
            NanoWasmWebSocketFrame(
                type = NanoWasmWebSocketFrameType.Close,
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
    private fun mapIncomingFrame(frame: Frame): NanoWasmWebSocketFrame = when (frame) {
        is Frame.Text -> NanoWasmWebSocketFrame(NanoWasmWebSocketFrameType.Text, frame.data, frame.fin)
        is Frame.Binary -> NanoWasmWebSocketFrame(NanoWasmWebSocketFrameType.Binary, frame.data, frame.fin)
        is Frame.Close -> {
            emittedClose = true
            NanoWasmWebSocketFrame(NanoWasmWebSocketFrameType.Close, frame.data, fin = true)
        }
        is Frame.Ping -> NanoWasmWebSocketFrame(NanoWasmWebSocketFrameType.Ping, frame.data, fin = true)
        is Frame.Pong -> NanoWasmWebSocketFrame(NanoWasmWebSocketFrameType.Pong, frame.data, fin = true)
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

private class DeadlinePausingWebSocketSession(
    private val delegate: NanoWasmWebSocketSession,
    private val pauser: DeadlinePauser,
) : NanoWasmWebSocketSession {
    override suspend fun send(frame: NanoWasmWebSocketFrame) = pauser.withPaused { delegate.send(frame) }
    override suspend fun receive(timeoutMs: Long): NanoWasmReceiveResult<NanoWasmWebSocketFrame> =
        pauser.withPaused { delegate.receive(timeoutMs) }
    override suspend fun close(code: Short, reason: String) = pauser.withPaused { delegate.close(code, reason) }
    override fun closeNow() = delegate.closeNow()
}

private class DeadlinePausingTcpSocket(
    private val delegate: NanoWasmTcpSocket,
    private val pauser: DeadlinePauser,
) : NanoWasmTcpSocket {
    override val localAddress: NanoWasmSocketAddress get() = delegate.localAddress
    override val remoteAddress: NanoWasmSocketAddress get() = delegate.remoteAddress
    override suspend fun read(maxBytes: Int, timeoutMs: Long): NanoWasmReceiveResult<ByteArray> =
        pauser.withPaused { delegate.read(maxBytes, timeoutMs) }
    override suspend fun write(bytes: ByteArray) = pauser.withPaused { delegate.write(bytes) }
    override suspend fun close() = pauser.withPaused { delegate.close() }
    override fun closeNow() = delegate.closeNow()
}

private class DeadlinePausingTcpServerSocket(
    private val delegate: NanoWasmTcpServerSocket,
    private val pauser: DeadlinePauser,
) : NanoWasmTcpServerSocket {
    override val localAddress: NanoWasmSocketAddress get() = delegate.localAddress
    override suspend fun accept(timeoutMs: Long): NanoWasmReceiveResult<NanoWasmTcpSocket> =
        pauser.withPaused {
            when (val res = delegate.accept(timeoutMs)) {
                is NanoWasmReceiveResult.Value ->
                    NanoWasmReceiveResult.Value(DeadlinePausingTcpSocket(res.value, pauser))
                NanoWasmReceiveResult.Timeout -> NanoWasmReceiveResult.Timeout
                NanoWasmReceiveResult.Closed -> NanoWasmReceiveResult.Closed
            }
        }
    override suspend fun close() = pauser.withPaused { delegate.close() }
    override fun closeNow() = delegate.closeNow()
}

private class DeadlinePausingUdpSocket(
    private val delegate: NanoWasmUdpSocket,
    private val pauser: DeadlinePauser,
) : NanoWasmUdpSocket {
    override val localAddress: NanoWasmSocketAddress get() = delegate.localAddress
    override val remoteAddress: NanoWasmSocketAddress? get() = delegate.remoteAddress
    override suspend fun send(host: String, port: Int, data: ByteArray) =
        pauser.withPaused { delegate.send(host, port, data) }
    override suspend fun receive(timeoutMs: Long): NanoWasmReceiveResult<NanoWasmUdpDatagram> =
        pauser.withPaused { delegate.receive(timeoutMs) }
    override suspend fun close() = pauser.withPaused { delegate.close() }
    override fun closeNow() = delegate.closeNow()
}

private class PermissionEnforcedUdpSocket(
    private val delegate: NanoWasmUdpSocket,
    private val checkSend: (host: String, port: Int) -> Unit,
) : NanoWasmUdpSocket {
    override val localAddress: NanoWasmSocketAddress get() = delegate.localAddress
    override val remoteAddress: NanoWasmSocketAddress? get() = delegate.remoteAddress

    override suspend fun send(host: String, port: Int, data: ByteArray) {
        checkSend(host, port)
        delegate.send(host, port, data)
    }

    override suspend fun receive(timeoutMs: Long): NanoWasmReceiveResult<NanoWasmUdpDatagram> =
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

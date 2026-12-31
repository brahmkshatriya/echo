package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.nanowasm.NanoWasmReceiveResult
import dev.brahmkshatriya.nanowasm.NanoWasmSocketAddress
import dev.brahmkshatriya.nanowasm.NanoWasmTcpServerSocket
import dev.brahmkshatriya.nanowasm.NanoWasmTcpSocket
import dev.brahmkshatriya.nanowasm.NanoWasmTimeoutException
import dev.brahmkshatriya.nanowasm.NanoWasmUdpDatagram
import dev.brahmkshatriya.nanowasm.NanoWasmUdpSocket
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.ABoundSocket
import io.ktor.network.sockets.ASocket
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.DatagramReadWriteChannel
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.SocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel as cancelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds

private const val TCP_PUMP_BUFFER_BYTES: Int = 16_384
private const val TCP_INCOMING_CAPACITY: Int = 32
private const val TCP_ACCEPT_CAPACITY: Int = 16

internal fun SocketAddress.toNanoWasmAddress(): NanoWasmSocketAddress? = when (this) {
    is InetSocketAddress -> NanoWasmSocketAddress(host = hostname, port = port)
    else -> null
}

private class KtorPlatformSocketDriver : PlatformSocketDriver {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var closed = false

    @Volatile
    private var selector: SelectorManager? = null

    private suspend fun ensureSelector(): SelectorManager {
        check(!closed) { "Socket driver is closed" }
        selector?.let { return it }
        return lock.withLock {
            check(!closed) { "Socket driver is closed" }
            selector ?: SelectorManager(Dispatchers.IO).also { created ->
                selector = created
                if (closed) {
                    selector = null
                    created.close()
                    error("Socket driver is closed")
                }
            }
        }
    }

    override suspend fun connectTcp(
        host: String,
        port: Int,
        timeoutMs: Long?,
        noDelay: Boolean,
        keepAlive: Boolean?,
    ): NanoWasmTcpSocket {
        require(host.isNotBlank()) { "TCP host must not be blank" }
        require(port in 1..65535) { "TCP port must be in 1..65535 (got $port)" }
        val sel = ensureSelector()
        val rawSocket = if (timeoutMs == null) {
            aSocket(sel).tcp().connect(host, port) {
                this.noDelay = noDelay
                if (keepAlive != null) {
                    this.keepAlive = keepAlive
                }
            }
        } else {
            connectTcpWithTimeout(sel, host, port, timeoutMs, noDelay, keepAlive)
        }
        return KtorNanoWasmTcpSocket(
            rawSocket = rawSocket,
            fallbackRemote = NanoWasmSocketAddress(host, port),
            scope = scope,
        )
    }

    private suspend fun connectTcpWithTimeout(
        sel: SelectorManager,
        host: String,
        port: Int,
        timeoutMs: Long,
        noDelay: Boolean,
        keepAlive: Boolean?,
    ): Socket {
        require(timeoutMs > 0L) { "timeoutMs must be positive (got $timeoutMs)" }
        val handoffLock = Mutex()
        var abandoned = false
        var opened: Socket? = null
        val connectJob = scope.async {
            val socket = aSocket(sel).tcp().connect(host, port) {
                this.noDelay = noDelay
                if (keepAlive != null) {
                    this.keepAlive = keepAlive
                }
            }
            val shouldClose = handoffLock.withLock {
                if (abandoned) {
                    true
                } else {
                    opened = socket
                    false
                }
            }
            if (shouldClose) {
                try {
                    socket.close()
                } catch (_: Throwable) {
                }
                throw CancellationException("TCP connect abandoned after timeout or cancellation")
            }
            socket
        }
        try {
            val connected = withTimeoutOrNull(timeoutMs.milliseconds) { connectJob.await() }
            if (connected != null) {
                handoffLock.withLock { opened = null }
                return connected
            }
            abandonConnect(connectJob, handoffLock, markAbandoned = { abandoned = true }, takeOpened = {
                opened.also { opened = null }
            })
            throw NanoWasmTimeoutException("TCP connect $host:$port timed out after ${timeoutMs}ms")
        } catch (t: Throwable) {
            if (t !is NanoWasmTimeoutException) {
                abandonConnect(connectJob, handoffLock, markAbandoned = { abandoned = true }, takeOpened = {
                    opened.also { opened = null }
                })
            }
            throw t
        }
    }

    private suspend fun abandonConnect(
        connectJob: Deferred<Socket>,
        handoffLock: Mutex,
        markAbandoned: () -> Unit,
        takeOpened: () -> Socket?,
    ) {
        withContext(NonCancellable) {
            val toClose = handoffLock.withLock {
                markAbandoned()
                takeOpened()
            }
            connectJob.cancel()
            try {
                toClose?.close()
            } catch (_: Throwable) {
            }
        }
    }

    override suspend fun bindTcp(
        localHost: String,
        localPort: Int,
        backlog: Int,
        reuseAddress: Boolean,
    ): NanoWasmTcpServerSocket {
        require(localHost.isNotBlank()) { "TCP localHost must not be blank" }
        require(localPort in 0..65535) { "TCP localPort must be in 0..65535 (got $localPort)" }
        require(backlog > 0) { "TCP backlog must be positive (got $backlog)" }
        val sel = ensureSelector()
        val server = aSocket(sel).tcp().bind(localHost, localPort) {
            this.backlogSize = backlog
            this.reuseAddress = reuseAddress
        }
        return KtorNanoWasmTcpServerSocket(
            serverSocket = server,
            fallbackLocal = NanoWasmSocketAddress(localHost, localPort),
            scope = scope,
        )
    }

    override suspend fun bindUdp(
        localHost: String,
        localPort: Int,
        broadcast: Boolean,
        reuseAddress: Boolean,
    ): NanoWasmUdpSocket {
        require(localHost.isNotBlank()) { "UDP localHost must not be blank" }
        require(localPort in 0..65535) { "UDP localPort must be in 0..65535 (got $localPort)" }
        val sel = ensureSelector()
        val bound = aSocket(sel).udp().bind(InetSocketAddress(localHost, localPort)) {
            this.broadcast = broadcast
            this.reuseAddress = reuseAddress
        }
        val localAddress = bound.localAddress.toNanoWasmAddress()
            ?: NanoWasmSocketAddress(localHost, localPort)
        return KtorNanoWasmUdpSocket(
            socket = bound,
            channel = bound,
            localAddress = localAddress,
            remoteAddress = null,
        )
    }

    override suspend fun connectUdp(
        host: String,
        port: Int,
        localHost: String?,
        localPort: Int,
        broadcast: Boolean,
        reuseAddress: Boolean,
    ): NanoWasmUdpSocket {
        require(host.isNotBlank()) { "UDP host must not be blank" }
        require(port in 1..65535) { "UDP port must be in 1..65535 (got $port)" }
        require(localPort in 0..65535) { "UDP localPort must be in 0..65535 (got $localPort)" }
        val sel = ensureSelector()
        val localBindAddr = if (localHost != null || localPort != 0) {
            InetSocketAddress(localHost ?: "0.0.0.0", localPort)
        } else {
            null
        }
        val connected = aSocket(sel).udp().connect(InetSocketAddress(host, port), localBindAddr) {
            this.broadcast = broadcast
            this.reuseAddress = reuseAddress
        }
        val localAddr = (connected as ABoundSocket).localAddress.toNanoWasmAddress()
            ?: NanoWasmSocketAddress(localHost ?: "0.0.0.0", localPort)
        return KtorNanoWasmUdpSocket(
            socket = connected,
            channel = connected,
            localAddress = localAddr,
            remoteAddress = NanoWasmSocketAddress(host, port),
        )
    }

    override fun close() {
        closed = true
        scope.cancelScope()
        val existing = selector
        selector = null
        try {
            existing?.close()
        } catch (_: Throwable) {
        }
    }
}

private class KtorNanoWasmTcpSocket(
    private val rawSocket: Socket,
    fallbackRemote: NanoWasmSocketAddress,
    scope: CoroutineScope,
) : NanoWasmTcpSocket {
    private val readChannel: ByteReadChannel = rawSocket.openReadChannel()
    private val writeChannel: ByteWriteChannel = rawSocket.openWriteChannel(autoFlush = false)
    private val undelivered = Channel<ByteArray>(capacity = Channel.UNLIMITED)
    private val incoming = Channel<ByteArray>(
        capacity = TCP_INCOMING_CAPACITY,
        onUndeliveredElement = { chunk ->
            if (!closed) {
                undelivered.trySend(chunk)
            }
        },
    )
    private val readLock = Mutex()
    private val writeLock = Mutex()

    private var pendingChunk: ByteArray? = null
    private var pendingOffset: Int = 0

    @Volatile
    private var closed = false

    override val localAddress: NanoWasmSocketAddress = try {
        rawSocket.localAddress.toNanoWasmAddress() ?: NanoWasmSocketAddress("0.0.0.0", 0)
    } catch (_: Throwable) {
        NanoWasmSocketAddress("0.0.0.0", 0)
    }

    override val remoteAddress: NanoWasmSocketAddress = try {
        rawSocket.remoteAddress.toNanoWasmAddress() ?: fallbackRemote
    } catch (_: Throwable) {
        fallbackRemote
    }

    private val readerJob = scope.launch {
        val buf = ByteArray(TCP_PUMP_BUFFER_BYTES)
        try {
            while (!closed) {
                val n = readChannel.readAvailable(buf, 0, buf.size)
                if (n < 0) {
                    incoming.close()
                    break
                }
                if (n > 0) {
                    incoming.send(buf.copyOf(n))
                }
            }
        } catch (c: CancellationException) {
            incoming.close()
            throw c
        } catch (t: Throwable) {
            if (closed) {
                incoming.close()
            } else {
                incoming.close(t)
            }
        }
    }

    override suspend fun read(maxBytes: Int, timeoutMs: Long): NanoWasmReceiveResult<ByteArray> {
        require(maxBytes in 1..MAX_TCP_READ_BYTES) {
            "maxBytes must be in 1..$MAX_TCP_READ_BYTES (got $maxBytes)"
        }
        return readLock.withLock {
            if (closed) return@withLock NanoWasmReceiveResult.Closed
            pendingChunk?.let { buffered ->
                val remaining = buffered.size - pendingOffset
                val take = minOf(maxBytes, remaining)
                val slice = buffered.copyOfRange(pendingOffset, pendingOffset + take)
                if (pendingOffset + take >= buffered.size) {
                    pendingChunk = null
                    pendingOffset = 0
                } else {
                    pendingOffset += take
                }
                return@withLock NanoWasmReceiveResult.Value(slice)
            }

            val firstUndelivered = undelivered.tryReceive()
            if (firstUndelivered.isSuccess) {
                val chunk = firstUndelivered.getOrThrow()
                return@withLock if (chunk.size <= maxBytes) {
                    NanoWasmReceiveResult.Value(chunk)
                } else {
                    pendingChunk = chunk
                    pendingOffset = maxBytes
                    NanoWasmReceiveResult.Value(chunk.copyOfRange(0, maxBytes))
                }
            }

            val result = incoming.receiveWithTimeout(timeoutMs)
                ?: return@withLock NanoWasmReceiveResult.Timeout

            if (result.isClosed) {
                val cause = result.exceptionOrNull()
                if (cause != null && !closed) {
                    throw cause
                }
                return@withLock NanoWasmReceiveResult.Closed
            }

            val chunk = result.getOrThrow()
            if (chunk.size <= maxBytes) {
                NanoWasmReceiveResult.Value(chunk)
            } else {
                pendingChunk = chunk
                pendingOffset = maxBytes
                NanoWasmReceiveResult.Value(chunk.copyOfRange(0, maxBytes))
            }
        }
    }

    override suspend fun write(bytes: ByteArray) {
        writeLock.withLock {
            if (closed) throw IllegalStateException("TCP socket ${remoteAddress.host}:${remoteAddress.port} is closed")
            if (bytes.isEmpty()) return
            writeChannel.writeFully(bytes, 0, bytes.size)
            writeChannel.flush()
        }
    }

    override suspend fun close() {
        withContext(NonCancellable) {
            writeLock.withLock {
                if (closed) return@withLock
                closed = true
                readerJob.cancel()
                incoming.cancel()
                undelivered.cancel()
                try {
                    readChannel.cancel()
                } catch (_: Throwable) {
                }
                try {
                    withTimeoutOrNull(1_000.milliseconds) {
                        writeChannel.flushAndClose()
                    }
                } catch (_: Throwable) {
                } finally {
                    try {
                        rawSocket.close()
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    override fun closeNow() {
        if (closed) return
        closed = true
        readerJob.cancel()
        incoming.cancel()
        undelivered.cancel()
        try {
            readChannel.cancel()
        } catch (_: Throwable) {
        }
        try {
            rawSocket.close()
        } catch (_: Throwable) {
        }
    }
}

private class KtorNanoWasmTcpServerSocket(
    private val serverSocket: ServerSocket,
    fallbackLocal: NanoWasmSocketAddress,
    private val scope: CoroutineScope,
) : NanoWasmTcpServerSocket {
    private val incoming = Channel<Socket>(
        capacity = TCP_ACCEPT_CAPACITY,
        onUndeliveredElement = { sock ->
            try {
                sock.close()
            } catch (_: Throwable) {
            }
        },
    )
    private val acceptLock = Mutex()

    @Volatile
    private var closed = false

    override val localAddress: NanoWasmSocketAddress = try {
        serverSocket.localAddress.toNanoWasmAddress() ?: fallbackLocal
    } catch (_: Throwable) {
        fallbackLocal
    }

    private val acceptJob = scope.launch {
        try {
            while (!closed) {
                val accepted = serverSocket.accept()
                incoming.send(accepted)
            }
        } catch (c: CancellationException) {
            incoming.close()
            throw c
        } catch (t: Throwable) {
            if (closed) {
                incoming.close()
            } else {
                incoming.close(t)
            }
        }
    }

    override suspend fun accept(timeoutMs: Long): NanoWasmReceiveResult<NanoWasmTcpSocket> =
        acceptLock.withLock {
            if (closed) return@withLock NanoWasmReceiveResult.Closed

            val result = incoming.receiveWithTimeout(timeoutMs)
                ?: return@withLock NanoWasmReceiveResult.Timeout
            if (result.isClosed) {
                val cause = result.exceptionOrNull()
                if (cause != null && !closed) {
                    throw cause
                }
                return@withLock NanoWasmReceiveResult.Closed
            }
            val accepted = result.getOrThrow()
            NanoWasmReceiveResult.Value(
                KtorNanoWasmTcpSocket(
                    rawSocket = accepted,
                    fallbackRemote = NanoWasmSocketAddress("0.0.0.0", 0),
                    scope = scope,
                ),
            )
        }

    override suspend fun close() {
        closeNow()
    }

    override fun closeNow() {
        if (closed) return
        closed = true
        acceptJob.cancel()
        incoming.cancel()
        try {
            serverSocket.close()
        } catch (_: Throwable) {
        }
    }
}

private class KtorNanoWasmUdpSocket(
    private val socket: ASocket,
    private val channel: DatagramReadWriteChannel,
    override val localAddress: NanoWasmSocketAddress,
    override val remoteAddress: NanoWasmSocketAddress?,
) : NanoWasmUdpSocket {
    private val sendLock = Mutex()
    private val receiveLock = Mutex()

    @Volatile
    private var closed = false

    override suspend fun send(host: String, port: Int, data: ByteArray) {
        require(host.isNotBlank()) { "UDP destination host must not be blank" }
        require(port in 1..65535) { "UDP destination port must be in 1..65535 (got $port)" }
        require(data.size <= MAX_UDP_PAYLOAD_BYTES) {
            "UDP datagram size ${data.size} exceeds max $MAX_UDP_PAYLOAD_BYTES bytes"
        }
        sendLock.withLock {
            if (closed) throw IllegalStateException("UDP socket is closed")
            val packet = Buffer().apply { write(data) }
            channel.send(Datagram(packet = packet, address = InetSocketAddress(host, port)))
        }
    }

    override suspend fun receive(timeoutMs: Long): NanoWasmReceiveResult<NanoWasmUdpDatagram> =
        receiveLock.withLock {
            if (closed) return@withLock NanoWasmReceiveResult.Closed

            val result = channel.incoming.receiveWithTimeout(timeoutMs)
                ?: return@withLock NanoWasmReceiveResult.Timeout
            if (result.isClosed) {
                val cause = result.exceptionOrNull()
                if (cause != null && !closed) {
                    throw cause
                }
                return@withLock NanoWasmReceiveResult.Closed
            }
            val datagram = result.getOrThrow()
            val rawBytes = datagram.packet.readByteArray()
            val sender = datagram.address.toNanoWasmAddress()
            NanoWasmReceiveResult.Value(
                NanoWasmUdpDatagram(
                    host = sender?.host ?: remoteAddress?.host.orEmpty(),
                    port = sender?.port ?: remoteAddress?.port ?: 0,
                    data = rawBytes,
                ),
            )
        }

    override suspend fun close() {
        withContext(NonCancellable) {
            sendLock.withLock {
                closeNow()
            }
        }
    }

    override fun closeNow() {
        if (closed) return
        closed = true
        try {
            socket.close()
        } catch (_: Throwable) {
        }
    }
}

internal actual fun createPlatformSocketDriver(): PlatformSocketDriver = KtorPlatformSocketDriver()

internal actual fun <T> runBlockingOrImmediate(
    suspendBlock: suspend () -> T,
    immediateFallback: () -> T,
): T = runBlocking { suspendBlock() }

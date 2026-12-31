@file:OptIn(NativeRuntimeApi::class, ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.extensions.kmplayer.driver

import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray

private const val DRIVER_GC_MIN_HEAP_BYTES = 4L * 1024L * 1024L
private const val DRIVER_GC_TARGET_HEAP_BYTES = 16L * 1024L * 1024L
private const val DRIVER_GC_MAX_HEAP_BYTES = 64L * 1024L * 1024L
internal const val MAX_DRIVER_FRAME_BYTES = 64 * 1024 * 1024
private const val COALESCED_WRITE_THRESHOLD = 64 * 1024

internal interface DesktopDriverTcpSocket {
    fun readFrame(): ByteArray?
    fun writeFrame(frame: ByteArray)
    fun close()
}

internal abstract class FramedDesktopDriverTcpSocket : DesktopDriverTcpSocket {
    protected abstract fun readSome(dest: ByteArray, offset: Int, length: Int): Int
    protected abstract fun writeSome(src: ByteArray, offset: Int, length: Int): Int

    override fun readFrame(): ByteArray? {
        val header = ByteArray(4)
        val headerRead = readExact(header)
        if (headerRead == 0) return null
        if (headerRead < 4) {
            error("Truncated driver frame header ($headerRead/4 bytes)")
        }
        val len = ((header[0].toInt() and 0xFF) shl 24) or
            ((header[1].toInt() and 0xFF) shl 16) or
            ((header[2].toInt() and 0xFF) shl 8) or
            (header[3].toInt() and 0xFF)
        if (len !in 0..MAX_DRIVER_FRAME_BYTES) {
            error("Invalid driver frame size: $len (max $MAX_DRIVER_FRAME_BYTES)")
        }
        if (len == 0) return ByteArray(0)
        val body = ByteArray(len)
        val bodyRead = readExact(body)
        if (bodyRead < len) {
            error("Truncated driver frame body ($bodyRead/$len bytes)")
        }
        return body
    }

    override fun writeFrame(frame: ByteArray) {
        val len = frame.size
        require(len <= MAX_DRIVER_FRAME_BYTES) {
            "Driver frame exceeds max size ($MAX_DRIVER_FRAME_BYTES bytes): $len"
        }
        val header = byteArrayOf(
            ((len ushr 24) and 0xFF).toByte(),
            ((len ushr 16) and 0xFF).toByte(),
            ((len ushr 8) and 0xFF).toByte(),
            (len and 0xFF).toByte(),
        )
        if (len == 0) {
            writeAll(header)
            return
        }
        if (len <= COALESCED_WRITE_THRESHOLD) {
            val combined = ByteArray(4 + len)
            header.copyInto(combined, destinationOffset = 0)
            frame.copyInto(combined, destinationOffset = 4)
            writeAll(combined)
        } else {
            writeAll(header)
            writeAll(frame)
        }
    }

    private fun readExact(dest: ByteArray): Int {
        var offset = 0
        while (offset < dest.size) {
            val n = readSome(dest, offset, dest.size - offset)
            if (n <= 0) return offset
            offset += n
        }
        return offset
    }

    private fun writeAll(src: ByteArray) {
        var offset = 0
        while (offset < src.size) {
            val n = writeSome(src, offset, src.size - offset)
            check(n > 0) { "Driver socket write failed" }
            offset += n
        }
    }
}

internal expect val desktopDriverPlatformName: String
internal expect val desktopDriverSupportsVideoShm: Boolean
internal expect fun desktopDriverIgnoreSigPipe()
internal expect fun desktopDriverEnv(name: String): String?
internal expect fun desktopDriverIsPidAlive(pid: Int): Boolean
internal expect fun desktopDriverCacheDir(cacheName: String): String?
internal expect fun desktopDriverTrimNativeHeap()
internal expect fun desktopDriverCleanupStaleShm()
internal expect fun connectDesktopDriverSocket(port: Int): DesktopDriverTcpSocket
internal expect fun createDesktopShmVideoController(dispatcher: CoroutineDispatcher): DriverShmVideoController?

private data class DriverCliArgs(
    val port: Int,
    val token: String,
    val parentPid: Int,
)

private fun parseCliArgs(args: Array<String>): DriverCliArgs {
    var port = 0
    var token = desktopDriverEnv("ECHO_DRIVER_TOKEN").orEmpty()
    var parentPid = 0
    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--port" -> port = args.getOrNull(++i)?.toIntOrNull() ?: 0
            "--token" -> token = args.getOrNull(++i).orEmpty()
            "--parent-pid" -> parentPid = args.getOrNull(++i)?.toIntOrNull() ?: 0
        }
        i++
    }
    require(port in 1..65535) { "kmplayer-driver requires --port <1..65535>" }
    require(token.isNotBlank()) { "kmplayer-driver requires ECHO_DRIVER_TOKEN or --token <secret>" }
    return DriverCliArgs(port = port, token = token, parentPid = parentPid)
}

private fun configureDriverGcLimits() {
    GC.minHeapBytes = DRIVER_GC_MIN_HEAP_BYTES
    GC.targetHeapBytes = DRIVER_GC_TARGET_HEAP_BYTES
    GC.maxHeapBytes = DRIVER_GC_MAX_HEAP_BYTES
}

public fun main(args: Array<String>): Unit = runBlocking {
    desktopDriverIgnoreSigPipe()
    configureDriverGcLimits()
    desktopDriverCleanupStaleShm()
    val cli = parseCliArgs(args)
    val workerDispatcher = Dispatchers.Default.limitedParallelism(1)
    val videoDispatcher = Dispatchers.IO.limitedParallelism(1)
    val writeDispatcher = Dispatchers.IO.limitedParallelism(1)
    val shmController = createDesktopShmVideoController(videoDispatcher)
    val outgoingFrames = Channel<ByteArray>(Channel.UNLIMITED)
    val engine = KmPlayerDriverEngine(
        platformName = desktopDriverPlatformName,
        supportsAudioOffload = false,
        supportsVideoShm = desktopDriverSupportsVideoShm,
        cacheDirResolver = ::desktopDriverCacheDir,
        shmController = shmController,
        httpMethodProxy = LocalHttpMethodProxy(),
        workerDispatcher = workerDispatcher,
        onDeckUpdate = { push ->
            val frame = DriverCbor.encodeToByteArray(
                DriverRpcResponse(
                    id = 0L,
                    ok = true,
                    result = DriverCbor.encodeToByteArray(push),
                    event = "__player.deckUpdate",
                ),
            )
            outgoingFrames.trySend(frame)
        },
    )
    val socket = connectDesktopDriverSocket(cli.port)
    val backgroundScope = CoroutineScope(SupervisorJob() + workerDispatcher)
    val writerJob = backgroundScope.launch(writeDispatcher) {
        try {
            for (frame in outgoingFrames) {
                socket.writeFrame(frame)
            }
        } catch (_: Throwable) {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
        }
    }

    var watchdogJob: Job? = null
    if (cli.parentPid > 0) {
        watchdogJob = backgroundScope.launch {
            while (isActive) {
                delay(2.seconds)
                if (!desktopDriverIsPidAlive(cli.parentPid)) {
                    try {
                        socket.close()
                    } catch (_: Throwable) {
                    }
                    break
                }
            }
        }
    }

    try {
        outgoingFrames.send(
            DriverCbor.encodeToByteArray(
                DriverAuthHello(auth = cli.token, supportsDeckPush = true),
            ),
        )

        while (true) {
            val frame = socket.readFrame() ?: break
            if (frame.isEmpty()) continue
            val req = try {
                DriverCbor.decodeFromByteArray<DriverRpcRequest>(frame)
            } catch (_: Throwable) {
                continue
            }
            if (req.method == "__shutdown") {
                break
            }
            val reply = try {
                val result = engine.dispatch(req.method, req.payload)
                DriverRpcResponse(id = req.id, ok = true, result = result)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                DriverRpcResponse(
                    id = req.id,
                    ok = false,
                    error = t.message ?: t::class.simpleName ?: "Driver error",
                    code = "kmplayer-driver-error",
                )
            }
            outgoingFrames.send(DriverCbor.encodeToByteArray(reply))

            if ((req.method == "closeDeck" || req.method == "__player.closeDeck") && engine.activeDeckCount() == 0) {
                backgroundScope.launch {
                    desktopDriverTrimNativeHeap()
                }
            }
        }
    } finally {
        watchdogJob?.cancel()
        outgoingFrames.close()
        writerJob.cancel()
        backgroundScope.cancel()
        try {
            engine.closeAll()
        } catch (_: Throwable) {
        }
        try {
            socket.close()
        } catch (_: Throwable) {
        }
    }
}

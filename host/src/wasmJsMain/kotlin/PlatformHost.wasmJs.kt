package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.nanowasm.NanoWasmTcpServerSocket
import dev.brahmkshatriya.nanowasm.NanoWasmTcpSocket
import dev.brahmkshatriya.nanowasm.NanoWasmUdpSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal actual fun currentHostPlatform(): PlatformKind = PlatformKind.Web

internal actual fun crc32Platform(data: ByteArray): Long = crc32PureKotlin(data)

internal actual fun inflateRawDeflatePlatform(
    src: ByteArray,
    start: Int,
    end: Int,
    expectedSize: Long,
    maxBytes: Long,
): ByteArray = inflateRawDeflatePureKotlin(src, start, end, expectedSize, maxBytes)

internal actual fun deflateZlibPlatform(data: ByteArray): ByteArray = deflateZlibStoredPureKotlin(data)

private object UnsupportedPlatformSocketDriver : PlatformSocketDriver {
    private fun unsupported(): Nothing = throw UnsupportedOperationException(
        "Raw TCP and UDP sockets are not supported on Web (wasmJs)",
    )

    override suspend fun connectTcp(
        host: String,
        port: Int,
        timeoutMs: Long?,
        noDelay: Boolean,
        keepAlive: Boolean?,
    ): NanoWasmTcpSocket = unsupported()

    override suspend fun bindTcp(
        localHost: String,
        localPort: Int,
        backlog: Int,
        reuseAddress: Boolean,
    ): NanoWasmTcpServerSocket = unsupported()

    override suspend fun bindUdp(
        localHost: String,
        localPort: Int,
        broadcast: Boolean,
        reuseAddress: Boolean,
    ): NanoWasmUdpSocket = unsupported()

    override suspend fun connectUdp(
        host: String,
        port: Int,
        localHost: String?,
        localPort: Int,
        broadcast: Boolean,
        reuseAddress: Boolean,
    ): NanoWasmUdpSocket = unsupported()

    override fun close() = Unit
}

internal actual fun createPlatformSocketDriver(): PlatformSocketDriver = UnsupportedPlatformSocketDriver

internal actual fun <T> runBlockingOrImmediate(
    suspendBlock: suspend () -> T,
    immediateFallback: () -> T,
): T {
    var completed = false
    var result: T? = null
    var failure: Throwable? = null
    CoroutineScope(Dispatchers.Unconfined).launch {
        try {
            result = suspendBlock()
            completed = true
        } catch (t: Throwable) {
            failure = t
        }
    }
    failure?.let { throw it }
    @Suppress("UNCHECKED_CAST")
    return if (completed) result as T else immediateFallback()
}

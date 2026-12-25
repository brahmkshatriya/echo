package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.wasmtime.WasmtimeTcpServerSocket
import dev.brahmkshatriya.wasmtime.WasmtimeTcpSocket
import dev.brahmkshatriya.wasmtime.WasmtimeUdpSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal actual fun currentHostPlatform(): PlatformKind = PlatformKind.Web

internal actual fun readZipArchiveEntries(zipBytes: ByteArray): Map<String, ByteArray> =
    parseZipEntriesPureKotlin(zipBytes)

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
    ): WasmtimeTcpSocket = unsupported()

    override suspend fun bindTcp(
        localHost: String,
        localPort: Int,
        backlog: Int,
        reuseAddress: Boolean,
    ): WasmtimeTcpServerSocket = unsupported()

    override suspend fun bindUdp(
        localHost: String,
        localPort: Int,
        broadcast: Boolean,
        reuseAddress: Boolean,
    ): WasmtimeUdpSocket = unsupported()

    override suspend fun connectUdp(
        host: String,
        port: Int,
        localHost: String?,
        localPort: Int,
        broadcast: Boolean,
        reuseAddress: Boolean,
    ): WasmtimeUdpSocket = unsupported()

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

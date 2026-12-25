package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.wasmtime.WasmtimeSocketHandler

internal expect fun currentHostPlatform(): PlatformKind

internal expect fun readZipArchiveEntries(zipBytes: ByteArray): Map<String, ByteArray>

internal interface PlatformSocketDriver : WasmtimeSocketHandler, AutoCloseable

internal expect fun createPlatformSocketDriver(): PlatformSocketDriver

internal expect fun <T> runBlockingOrImmediate(
    suspendBlock: suspend () -> T,
    immediateFallback: () -> T,
): T

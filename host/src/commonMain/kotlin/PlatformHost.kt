package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.nanowasm.NanoWasmSocketHandler

internal expect fun currentHostPlatform(): PlatformKind

internal expect fun crc32Platform(data: ByteArray): Long

internal expect fun inflateRawDeflatePlatform(
    src: ByteArray,
    start: Int,
    end: Int,
    expectedSize: Long,
    maxBytes: Long,
): ByteArray

internal expect fun deflateZlibPlatform(data: ByteArray): ByteArray

internal interface PlatformSocketDriver : NanoWasmSocketHandler, AutoCloseable

internal expect fun createPlatformSocketDriver(): PlatformSocketDriver

internal expect fun <T> runBlockingOrImmediate(
    suspendBlock: suspend () -> T,
    immediateFallback: () -> T,
): T

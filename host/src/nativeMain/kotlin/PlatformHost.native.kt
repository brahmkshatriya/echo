@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.PlatformKind
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2
import platform.zlib.z_stream
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform

private const val RAW_DEFLATE_WBITS: Int = -15
private const val ZLIB_GROW_STEP_BYTES: Long = 65_536L

internal actual fun currentHostPlatform(): PlatformKind = when (Platform.osFamily) {
    OsFamily.MACOSX -> PlatformKind.MacOS
    OsFamily.IOS -> PlatformKind.IOS
    OsFamily.WINDOWS -> PlatformKind.Windows
    else -> PlatformKind.Linux
}

internal actual fun crc32Platform(data: ByteArray): Long {
    if (data.isEmpty()) return 0L
    return data.usePinned { pinned ->
        val ptr = pinned.addressOf(0).reinterpret<UByteVar>()
        val raw = platform.zlib.crc32(0u.convert(), ptr, data.size.convert())
        raw.toLong() and 0xffffffffL
    }
}

internal actual fun inflateRawDeflatePlatform(
    src: ByteArray,
    start: Int,
    end: Int,
    expectedSize: Long,
    maxBytes: Long,
): ByteArray {
    val compLen = end - start
    require(start >= 0 && compLen > 0 && end <= src.size) {
        "Unexpected end of deflate stream"
    }
    val initialCap = computeNativeInflateCapacity(compLen, expectedSize, maxBytes)
    return memScoped {
        val strm = alloc<z_stream>()
        val initRc = inflateInit2(strm.ptr, RAW_DEFLATE_WBITS)
        check(initRc == Z_OK) { "zlib inflateInit2 failed with code $initRc" }
        try {
            val probe = alloc<UByteVar>()
            src.usePinned { srcPinned ->
                strm.next_in = srcPinned.addressOf(start).reinterpret()
                strm.avail_in = compLen.convert()
                inflateNativeLoop(strm, probe.ptr, initialCap, maxBytes)
            }
        } finally {
            inflateEnd(strm.ptr)
        }
    }
}

private fun computeNativeInflateCapacity(compLen: Int, expectedSize: Long, maxBytes: Long): Int {
    val safeMax = maxOf(maxBytes, 64L)
    val heuristicCap = maxOf(compLen.toLong() * 8L, ZLIB_GROW_STEP_BYTES)
    val target = maxOf(expectedSize, 64L)
    return minOf(target, heuristicCap, safeMax).toInt()
}

private fun inflateNativeLoop(
    strm: z_stream,
    probePtr: CPointer<UByteVar>,
    initialCap: Int,
    maxBytes: Long,
): ByteArray {
    var out = ByteArray(initialCap)
    var totalOut = 0
    while (true) {
        if (totalOut.toLong() >= maxBytes) {
            if (probeEndAtLimit(strm, probePtr, maxBytes)) break
            continue
        }
        if (totalOut == out.size) {
            val nextCap = minOf(
                maxOf(out.size.toLong() * 2L, totalOut.toLong() + ZLIB_GROW_STEP_BYTES),
                maxBytes,
            ).toInt()
            out = out.copyOf(nextCap)
        }
        val space = out.size - totalOut
        val rc = out.usePinned { outPinned ->
            strm.next_out = outPinned.addressOf(totalOut).reinterpret()
            strm.avail_out = space.convert()
            inflate(strm.ptr, Z_NO_FLUSH)
        }
        val produced = space - strm.avail_out.toInt()
        totalOut += produced
        if (rc == Z_STREAM_END) break
        validateInflateStep(rc, produced, strm)
    }
    return if (totalOut == out.size) out else out.copyOf(totalOut)
}

private fun probeEndAtLimit(
    strm: z_stream,
    probePtr: CPointer<UByteVar>,
    maxBytes: Long,
): Boolean {
    strm.next_out = probePtr
    strm.avail_out = 1u
    val rc = inflate(strm.ptr, Z_NO_FLUSH)
    val produced = 1 - strm.avail_out.toInt()
    require(produced == 0) {
        "Deflate stream exceeds maximum uncompressed size ($maxBytes bytes)"
    }
    if (rc == Z_STREAM_END) return true
    validateInflateStep(rc, produced, strm)
    return false
}

private fun validateInflateStep(rc: Int, produced: Int, strm: z_stream) {
    if (rc == Z_OK) {
        if (produced == 0 && strm.avail_in == 0u && strm.avail_out > 0u) {
            throw IllegalArgumentException("Unexpected end of deflate stream")
        }
        return
    }
    if (rc == Z_BUF_ERROR) {
        if (strm.avail_out == 0u) return
        throw IllegalArgumentException("Unexpected end of deflate stream")
    }
    throw IllegalArgumentException("Invalid deflate stream (zlib error $rc)")
}

internal actual fun deflateZlibPlatform(data: ByteArray): ByteArray = memScoped {
    val strm = alloc<z_stream>()
    val initRc = deflateInit(strm.ptr, Z_DEFAULT_COMPRESSION)
    check(initRc == Z_OK) { "zlib deflateInit failed with code $initRc" }
    try {
        var out = ByteArray(maxOf(64, data.size / 2 + 64))
        var totalOut = 0
        if (data.isEmpty()) {
            strm.next_in = null
            strm.avail_in = 0u
            totalOut = deflateNativeDrain(strm, out) { out = it }
        } else {
            data.usePinned { srcPinned ->
                strm.next_in = srcPinned.addressOf(0).reinterpret()
                strm.avail_in = data.size.convert()
                totalOut = deflateNativeDrain(strm, out) { out = it }
            }
        }
        if (totalOut == out.size) out else out.copyOf(totalOut)
    } finally {
        deflateEnd(strm.ptr)
    }
}

private fun deflateNativeDrain(
    strm: z_stream,
    initialOut: ByteArray,
    onRealloc: (ByteArray) -> Unit,
): Int {
    var out = initialOut
    var totalOut = 0
    while (true) {
        if (totalOut == out.size) {
            out = out.copyOf(maxOf(out.size * 2, totalOut + 16_384))
            onRealloc(out)
        }
        val space = out.size - totalOut
        val rc = out.usePinned { outPinned ->
            strm.next_out = outPinned.addressOf(totalOut).reinterpret()
            strm.avail_out = space.convert()
            deflate(strm.ptr, Z_FINISH)
        }
        totalOut += space - strm.avail_out.toInt()
        if (rc == Z_STREAM_END) break
        check(rc == Z_OK || rc == Z_BUF_ERROR) { "zlib deflate failed with code $rc" }
    }
    return totalOut
}

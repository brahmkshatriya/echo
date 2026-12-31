package dev.brahmkshatriya.echo.host

import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

private const val JVM_INFLATE_GROW_STEP_BYTES: Long = 65_536L

internal actual fun crc32Platform(data: ByteArray): Long {
    if (data.isEmpty()) return 0L
    val crc = CRC32()
    crc.update(data)
    return crc.value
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
    val inflater = Inflater(true)
    try {
        inflater.setInput(src, start, compLen)
        return inflateJvmLoop(inflater, compLen, expectedSize, maxBytes)
    } catch (e: DataFormatException) {
        throw IllegalArgumentException("Invalid deflate stream: ${e.message}", e)
    } finally {
        inflater.end()
    }
}

private fun inflateJvmLoop(
    inflater: Inflater,
    compLen: Int,
    expectedSize: Long,
    maxBytes: Long,
): ByteArray {
    val safeMax = maxOf(maxBytes, 64L)
    val initialCap = minOf(
        maxOf(expectedSize, 64L),
        maxOf(compLen.toLong() * 8L, JVM_INFLATE_GROW_STEP_BYTES),
        safeMax,
    ).toInt()
    var out = ByteArray(initialCap)
    var totalOut = 0
    val probe = ByteArray(1)
    while (!inflater.finished()) {
        if (totalOut.toLong() >= maxBytes) {
            val extra = inflater.inflate(probe, 0, 1)
            require(extra == 0) {
                "Deflate stream exceeds maximum uncompressed size ($maxBytes bytes)"
            }
            if (inflater.finished()) break
            if (inflater.needsInput() || inflater.needsDictionary()) {
                throw IllegalArgumentException("Unexpected end of deflate stream")
            }
            continue
        }
        if (totalOut == out.size) {
            val nextCap = minOf(
                maxOf(out.size.toLong() * 2L, totalOut.toLong() + JVM_INFLATE_GROW_STEP_BYTES),
                maxBytes,
            ).toInt()
            out = out.copyOf(nextCap)
        }
        val n = inflater.inflate(out, totalOut, out.size - totalOut)
        totalOut += n
        if (n == 0 && !inflater.finished() && (inflater.needsInput() || inflater.needsDictionary())) {
            throw IllegalArgumentException("Unexpected end of deflate stream")
        }
    }
    return if (totalOut == out.size) out else out.copyOf(totalOut)
}

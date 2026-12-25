package dev.brahmkshatriya.echo.offline.audio

/**
 * Random-access byte source used by Echo's pure-Kotlin audio metadata parsers so only
 * small header/tail ranges are read instead of loading entire audio files into memory.
 */
interface RandomAccessSource : AutoCloseable {
    /** Total file length in bytes, or `-1L` if unknown. */
    val size: Long

    /**
     * Reads up to [length] bytes starting at [offset].
     * Returns fewer bytes (or an empty array) when EOF is reached.
     */
    suspend fun readAt(offset: Long, length: Int): ByteArray

    override fun close() {}
}

class ByteArrayRandomAccessSource(
    private val bytes: ByteArray,
) : RandomAccessSource {
    override val size: Long = bytes.size.toLong()

    override suspend fun readAt(offset: Long, length: Int): ByteArray {
        if (offset < 0L || length <= 0 || offset >= bytes.size.toLong()) return ByteArray(0)
        val start = offset.toInt()
        val end = start + length.coerceAtMost(bytes.size - start)
        return bytes.copyOfRange(start, end)
    }
}

internal fun ByteArray.u8(offset: Int): Int = this[offset].toInt() and 0xFF

internal fun ByteArray.u16BE(offset: Int): Int =
    (u8(offset) shl 8) or u8(offset + 1)

internal fun ByteArray.u16LE(offset: Int): Int =
    u8(offset) or (u8(offset + 1) shl 8)

internal fun ByteArray.u24BE(offset: Int): Int =
    (u8(offset) shl 16) or (u8(offset + 1) shl 8) or u8(offset + 2)

internal fun ByteArray.u32BE(offset: Int): Long =
    (u8(offset).toLong() shl 24) or
        (u8(offset + 1).toLong() shl 16) or
        (u8(offset + 2).toLong() shl 8) or
        u8(offset + 3).toLong()

internal fun ByteArray.u32LE(offset: Int): Long =
    u8(offset).toLong() or
        (u8(offset + 1).toLong() shl 8) or
        (u8(offset + 2).toLong() shl 16) or
        (u8(offset + 3).toLong() shl 24)

internal fun ByteArray.i64BE(offset: Int): Long =
    (u32BE(offset) shl 32) or u32BE(offset + 4)

internal fun ByteArray.i64LE(offset: Int): Long =
    u32LE(offset) or (u32LE(offset + 4) shl 32)

internal fun ByteArray.syncSafeInt(offset: Int): Int =
    ((u8(offset) and 0x7F) shl 21) or
        ((u8(offset + 1) and 0x7F) shl 14) or
        ((u8(offset + 2) and 0x7F) shl 7) or
        (u8(offset + 3) and 0x7F)

internal fun ByteArray.ascii(offset: Int, length: Int): String {
    if (length <= 0 || offset < 0 || offset > size || length > size - offset) return ""
    val chars = CharArray(length)
    for (i in 0 until length) {
        chars[i] = (this[offset + i].toInt() and 0xFF).toChar()
    }
    return chars.concatToString()
}

internal fun ByteArray.decodeUtf8(offset: Int = 0, length: Int = size - offset): String {
    if (length <= 0 || offset < 0 || offset >= size) return ""
    val end = offset + length.coerceAtMost(size - offset)
    return decodeToString(startIndex = offset, endIndex = end)
}

internal fun ByteArray.decodeLatin1(offset: Int = 0, length: Int = size - offset): String {
    if (length <= 0 || offset < 0 || offset >= size) return ""
    val end = offset + length.coerceAtMost(size - offset)
    val sb = StringBuilder(end - offset)
    for (i in offset until end) {
        val b = this[i].toInt() and 0xFF
        sb.append(win1252Char(b))
    }
    return sb.toString()
}

private fun win1252Char(b: Int): Char = when (b) {
    0x80 -> '\u20AC'
    0x82 -> '\u201A'
    0x83 -> '\u0192'
    0x84 -> '\u201E'
    0x85 -> '\u2026'
    0x86 -> '\u2020'
    0x87 -> '\u2021'
    0x88 -> '\u02C6'
    0x89 -> '\u2030'
    0x8A -> '\u0160'
    0x8B -> '\u2039'
    0x8C -> '\u0152'
    0x8E -> '\u017D'
    0x91 -> '\u2018'
    0x92 -> '\u2019'
    0x93 -> '\u201C'
    0x94 -> '\u201D'
    0x95 -> '\u2022'
    0x96 -> '\u2013'
    0x97 -> '\u2014'
    0x98 -> '\u02DC'
    0x99 -> '\u2122'
    0x9A -> '\u0161'
    0x9B -> '\u203A'
    0x9C -> '\u0153'
    0x9E -> '\u017E'
    0x9F -> '\u0178'
    else -> b.toChar()
}

internal fun ByteArray.decodeUtf16(
    offset: Int = 0,
    length: Int = size - offset,
    bigEndianDefault: Boolean = true,
): String {
    if (length < 2 || offset < 0 || offset >= size) return ""
    val end = offset + length.coerceAtMost(size - offset)
    var pos = offset
    var bigEndian = bigEndianDefault
    if (pos + 2 <= end) {
        val b0 = u8(pos)
        val b1 = u8(pos + 1)
        if (b0 == 0xFE && b1 == 0xFF) {
            bigEndian = true
            pos += 2
        } else if (b0 == 0xFF && b1 == 0xFE) {
            bigEndian = false
            pos += 2
        }
    }
    val count = (end - pos) / 2
    val chars = CharArray(count)
    var out = 0
    while (pos + 1 < end) {
        val code = if (bigEndian) u16BE(pos) else u16LE(pos)
        chars[out++] = code.toChar()
        pos += 2
    }
    return chars.concatToString(0, out)
}

internal fun fnv1a64Hex(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): String {
    var hash = -3750763034362895579L // 0xcbf29ce484222325
    val safeOffset = offset.coerceIn(0, bytes.size)
    val safeLen = length.coerceIn(0, bytes.size - safeOffset)
    val end = safeOffset + safeLen
    for (i in safeOffset until end) {
        hash = hash xor (bytes[i].toLong() and 0xFFL)
        hash *= 1099511628211L // 0x100000001b3
    }
    return hash.toULong().toString(16).padStart(16, '0')
}

internal fun fnv1a64Hex(text: String): String = fnv1a64Hex(text.encodeToByteArray())

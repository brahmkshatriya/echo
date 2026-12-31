package dev.brahmkshatriya.echo.host

private const val ZSTD_MAGIC: Long = 0xFD2FB528L
private const val ZSTD_SKIPPABLE_MASK: Long = 0xFFFFFFF0L
private const val ZSTD_SKIPPABLE_MAGIC: Long = 0x184D2A50L
private const val ZSTD_MAX_BLOCK_SIZE: Int = 128 * 1024
private const val ZSTD_MAX_WINDOW_SIZE: Long = 128L * 1024L * 1024L
private const val ZSTD_INITIAL_OUT_CAP: Long = 65_536L

private val LL_BASE = intArrayOf(
    0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
    16, 18, 20, 22, 24, 28, 32, 40, 48, 64, 128, 256, 512, 1024,
    2048, 4096, 8192, 16384, 32768, 65536,
)
private val LL_EXTRA_BITS = intArrayOf(
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    1, 1, 1, 1, 2, 2, 3, 3, 4, 6, 7, 8, 9, 10,
    11, 12, 13, 14, 15, 16,
)
private val ML_BASE = intArrayOf(
    3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18,
    19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34,
    35, 37, 39, 41, 43, 47, 51, 59, 67, 83, 99, 131, 259, 515, 1027, 2051,
    4099, 8195, 16387, 32771, 65539,
)
private val ML_EXTRA_BITS = intArrayOf(
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 7, 8, 9, 10, 11,
    12, 13, 14, 15, 16,
)

private val PREDEFINED_LL_NORM = intArrayOf(
    4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1,
    2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 2, 1, 1, 1, 1, 1,
    -1, -1, -1, -1,
)
private val PREDEFINED_ML_NORM = intArrayOf(
    1, 4, 3, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1,
    1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
    1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1,
    -1, -1, -1, -1, -1,
)
private val PREDEFINED_OF_NORM = intArrayOf(
    1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1,
    1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1,
)

private val PREDEFINED_LL_TABLE: FseTable by lazy { buildFseTable(PREDEFINED_LL_NORM, 6) }
private val PREDEFINED_ML_TABLE: FseTable by lazy { buildFseTable(PREDEFINED_ML_NORM, 6) }
private val PREDEFINED_OF_TABLE: FseTable by lazy { buildFseTable(PREDEFINED_OF_NORM, 5) }

private class FseTable(
    val accuracyLog: Int,
    val symbols: IntArray,
    val numBits: IntArray,
    val baselines: IntArray,
)

private class HuffmanTable(
    val maxBits: Int,
    val symbols: ByteArray,
    val numBits: ByteArray,
)

private class ZstdOutBuffer(
    initialCapacity: Int,
    private val maxBytes: Long,
) {
    var data: ByteArray = ByteArray(initialCapacity.coerceAtLeast(64))
    var size: Int = 0

    fun ensureAdditional(extra: Int) {
        require(extra >= 0 && size.toLong() + extra.toLong() <= maxBytes) {
            "Zstd stream exceeds maximum uncompressed size ($maxBytes bytes)"
        }
        val needed = size + extra
        if (needed <= data.size) return
        var next = data.size.toLong()
        while (next < needed.toLong()) next *= 2L
        data = data.copyOf(minOf(next, maxBytes).toInt())
    }

    fun appendBytes(src: ByteArray, off: Int, len: Int) {
        if (len == 0) return
        ensureAdditional(len)
        src.copyInto(data, destinationOffset = size, startIndex = off, endIndex = off + len)
        size += len
    }

    fun appendRle(value: Byte, len: Int) {
        if (len == 0) return
        ensureAdditional(len)
        data.fill(value, fromIndex = size, toIndex = size + len)
        size += len
    }

    fun appendMatch(offset: Int, length: Int, frameStart: Int) {
        require(offset >= 1 && size - offset >= frameStart) {
            "Invalid Zstd match offset $offset at frame position ${size - frameStart}"
        }
        ensureAdditional(length)
        var srcIdx = size - offset
        var dstIdx = size
        if (offset >= length) {
            data.copyInto(data, destinationOffset = dstIdx, startIndex = srcIdx, endIndex = srcIdx + length)
            size += length
            return
        }
        val endDst = dstIdx + length
        while (dstIdx < endDst) {
            data[dstIdx++] = data[srcIdx++]
        }
        size = endDst
    }

    fun toByteArray(): ByteArray = if (size == data.size) data else data.copyOf(size)
}

private class ReverseBitReader(
    private val src: ByteArray,
    private val start: Int,
    end: Int,
) {
    private var bytePos: Int = end
    private var bitContainer: Long = 0L
    private var bitsInContainer: Int = 0
    var bitsRemaining: Int

    init {
        require(end > start) { "Empty Zstd reverse bitstream" }
        val lastByte = src[end - 1].toInt() and 0xFF
        require(lastByte != 0) { "Corrupt Zstd reverse bitstream: missing sentinel bit" }
        val sentinelBit = 31 - lastByte.countLeadingZeroBits()
        bitsRemaining = (end - start - 1) * 8 + sentinelBit
        bytePos = end - 1
        if (sentinelBit > 0) {
            bitContainer = (lastByte and ((1 shl sentinelBit) - 1)).toLong()
            bitsInContainer = sentinelBit
        }
        refill()
    }

    private fun refill() {
        while (bitsInContainer <= 56 && bytePos > start) {
            val next = src[--bytePos].toLong() and 0xFFL
            bitContainer = (bitContainer shl 8) or next
            bitsInContainer += 8
        }
    }

    fun peekBitsPadded(count: Int): Int {
        if (count == 0) return 0
        if (bitsInContainer < count) refill()
        return if (bitsInContainer >= count) {
            ((bitContainer ushr (bitsInContainer - count)) and ((1L shl count) - 1L)).toInt()
        } else {
            val shift = count - bitsInContainer
            val availMask = if (bitsInContainer == 0) 0L else (1L shl bitsInContainer) - 1L
            ((bitContainer and availMask) shl shift).toInt()
        }
    }

    fun consumeBits(count: Int) {
        if (count == 0) return
        require(count <= bitsRemaining) { "Unexpected end of Zstd reverse bitstream" }
        if (bitsInContainer < count) refill()
        bitsInContainer -= count
        bitsRemaining -= count
    }

    fun readBits(count: Int): Int {
        if (count == 0) return 0
        require(count <= bitsRemaining) { "Unexpected end of Zstd reverse bitstream" }
        if (bitsInContainer < count) refill()
        bitsInContainer -= count
        bitsRemaining -= count
        return ((bitContainer ushr bitsInContainer) and ((1L shl count) - 1L)).toInt()
    }
}

private class ForwardBitReader(
    private val src: ByteArray,
    private val start: Int,
    end: Int,
) {
    private var bitPos: Int = 0
    private val totalBits: Int = (end - start) * 8

    fun bytesConsumed(): Int = (bitPos + 7) ushr 3

    fun readBits(count: Int): Int {
        if (count == 0) return 0
        require(bitPos + count <= totalBits) { "Truncated Zstd FSE table header" }
        var out = 0
        var shift = 0
        var rem = count
        while (rem > 0) {
            val byteIdx = start + (bitPos ushr 3)
            val bitOff = bitPos and 7
            val take = minOf(rem, 8 - bitOff)
            val chunk = ((src[byteIdx].toInt() and 0xFF) ushr bitOff) and ((1 shl take) - 1)
            out = out or (chunk shl shift)
            bitPos += take
            shift += take
            rem -= take
        }
        return out
    }
}

private class ZstdFrameState {
    var huffmanTable: HuffmanTable? = null
    var llTable: FseTable? = null
    var ofTable: FseTable? = null
    var mlTable: FseTable? = null
    var rep1: Int = 1
    var rep2: Int = 4
    var rep3: Int = 8
}

/**
 * Pure-Kotlin RFC 8878 Zstandard (Zstd) decompressor supporting single/multi-frame archives,
 * raw/RLE/compressed blocks, 1-stream & 4-stream Huffman literals, FSE/predefined/RLE/repeat
 * sequences, repeat offsets, and XXH64 content checksum verification.
 */
internal fun decompressZstdPureKotlin(
    src: ByteArray,
    start: Int,
    end: Int,
    expectedSize: Long,
    maxBytes: Long,
): ByteArray {
    require(start in 0..end && end <= src.size) { "Invalid Zstd input bounds" }
    val initCap = minOf(maxOf(expectedSize, 64L), ZSTD_INITIAL_OUT_CAP, maxOf(maxBytes, 64L)).toInt()
    val out = ZstdOutBuffer(initCap, maxBytes)
    var pos = start
    require(pos < end) { "Empty Zstd stream" }
    while (pos < end) {
        require(pos + 4 <= end) { "Truncated Zstd frame magic" }
        val magic = readLeU32(src, pos)
        pos += 4
        if ((magic and ZSTD_SKIPPABLE_MASK) == ZSTD_SKIPPABLE_MAGIC) {
            require(pos + 4 <= end) { "Truncated Zstd skippable frame size" }
            val skipLen = readLeU32(src, pos)
            pos += 4
            require(skipLen <= (end - pos).toLong()) { "Truncated Zstd skippable frame payload" }
            pos += skipLen.toInt()
            continue
        }
        require(magic == ZSTD_MAGIC) { "Invalid Zstd frame magic: 0x${magic.toString(16)}" }
        pos = decodeZstdFrame(src, pos, end, out)
    }
    return out.toByteArray()
}

private fun decodeZstdFrame(
    src: ByteArray,
    startPos: Int,
    end: Int,
    out: ZstdOutBuffer,
): Int {
    var pos = startPos
    require(pos < end) { "Truncated Zstd frame header descriptor" }
    val fhd = src[pos++].toInt() and 0xFF
    val fcsFlag = (fhd ushr 6) and 3
    val singleSegment = (fhd and 0x20) != 0
    require((fhd and 0x08) == 0) { "Reserved Zstd frame header bit is set" }
    val hasChecksum = (fhd and 0x04) != 0
    val dictIdFlag = fhd and 3

    var windowSize: Long
    if (!singleSegment) {
        require(pos < end) { "Truncated Zstd window descriptor" }
        val wd = src[pos++].toInt() and 0xFF
        val exp = wd ushr 3
        val mant = wd and 7
        val base = 1L shl (10 + exp)
        windowSize = base + (base ushr 3) * mant.toLong()
        require(windowSize in 1L..ZSTD_MAX_WINDOW_SIZE) { "Unsupported Zstd window size: $windowSize" }
    } else {
        windowSize = ZSTD_MAX_WINDOW_SIZE
    }

    val dictIdLen = when (dictIdFlag) {
        0 -> 0
        1 -> 1
        2 -> 2
        else -> 4
    }
    if (dictIdLen > 0) {
        require(pos + dictIdLen <= end) { "Truncated Zstd dictionary ID" }
        var dictId = 0L
        for (i in 0 until dictIdLen) {
            dictId = dictId or ((src[pos + i].toLong() and 0xFFL) shl (i * 8))
        }
        pos += dictIdLen
        require(dictId == 0L) { "Zstd custom dictionaries are not supported (dictId=$dictId)" }
    }

    val frameContentSize = readFrameContentSize(src, pos, end, fcsFlag, singleSegment)
    pos = frameContentSize.second
    val expectedFrameBytes = frameContentSize.first
    if (singleSegment && expectedFrameBytes >= 0L) {
        windowSize = expectedFrameBytes
    }
    val maxBlockUncompressed = minOf(ZSTD_MAX_BLOCK_SIZE.toLong(), maxOf(windowSize, 1L)).toInt()

    val frameStart = out.size
    val state = ZstdFrameState()
    while (true) {
        require(pos + 3 <= end) { "Truncated Zstd block header" }
        val hdr = (src[pos].toInt() and 0xFF) or
            ((src[pos + 1].toInt() and 0xFF) shl 8) or
            ((src[pos + 2].toInt() and 0xFF) shl 16)
        pos += 3
        val lastBlock = (hdr and 1) != 0
        val blockType = (hdr ushr 1) and 3
        val blockSize = hdr ushr 3
        val blockOutStart = out.size
        when (blockType) {
            0 -> {
                require(pos + blockSize <= end) { "Truncated Zstd raw block" }
                out.appendBytes(src, pos, blockSize)
                pos += blockSize
            }
            1 -> {
                require(pos < end) { "Truncated Zstd RLE block" }
                val fill = src[pos++]
                out.appendRle(fill, blockSize)
            }
            2 -> {
                require(pos + blockSize <= end) { "Truncated Zstd compressed block" }
                decodeCompressedBlock(src, pos, pos + blockSize, frameStart, state, out)
                pos += blockSize
            }
            else -> error("Reserved Zstd block type 3")
        }
        require(out.size - blockOutStart <= maxBlockUncompressed) {
            "Zstd block output exceeds maximum block size"
        }
        if (lastBlock) break
    }

    val frameLen = out.size - frameStart
    if (expectedFrameBytes >= 0L) {
        require(frameLen.toLong() == expectedFrameBytes) {
            "Zstd frame size mismatch: expected $expectedFrameBytes, got $frameLen"
        }
    }
    if (hasChecksum) {
        require(pos + 4 <= end) { "Truncated Zstd content checksum" }
        val expectedHash = readLeU32(src, pos)
        pos += 4
        val actualHash = xxHash64(out.data, frameStart, frameLen).toLong() and 0xFFFFFFFFL
        if (actualHash != expectedHash) {
            throw EchoPackageIntegrityException(
                "Zstd content checksum mismatch: expected 0x${expectedHash.toString(16)}, got 0x${actualHash.toString(16)}",
            )
        }
    }
    return pos
}

private fun readFrameContentSize(
    src: ByteArray,
    pos: Int,
    end: Int,
    fcsFlag: Int,
    singleSegment: Boolean,
): Pair<Long, Int> = when (fcsFlag) {
    0 -> if (singleSegment) {
        require(pos < end) { "Truncated Zstd 1-byte FCS" }
        (src[pos].toLong() and 0xFFL) to (pos + 1)
    } else {
        -1L to pos
    }
    1 -> {
        require(pos + 2 <= end) { "Truncated Zstd 2-byte FCS" }
        val v = (src[pos].toLong() and 0xFFL) or ((src[pos + 1].toLong() and 0xFFL) shl 8)
        (v + 256L) to (pos + 2)
    }
    2 -> {
        require(pos + 4 <= end) { "Truncated Zstd 4-byte FCS" }
        readLeU32(src, pos) to (pos + 4)
    }
    else -> {
        require(pos + 8 <= end) { "Truncated Zstd 8-byte FCS" }
        var v = 0L
        for (i in 0 until 8) v = v or ((src[pos + i].toLong() and 0xFFL) shl (i * 8))
        require(v >= 0L) { "Zstd 8-byte FCS overflow" }
        v to (pos + 8)
    }
}

private fun decodeCompressedBlock(
    src: ByteArray,
    start: Int,
    end: Int,
    frameStart: Int,
    state: ZstdFrameState,
    out: ZstdOutBuffer,
) {
    val [literals, seqPos] = decodeLiteralsSection(src, start, end, state)
    decodeSequencesSection(src, seqPos, end, literals, frameStart, state, out)
}

private fun decodeLiteralsSection(
    src: ByteArray,
    start: Int,
    end: Int,
    state: ZstdFrameState,
): Pair<ByteArray, Int> {
    require(start < end) { "Truncated Zstd literals section" }
    val b0 = src[start].toInt() and 0xFF
    val litType = b0 and 3
    val sizeFormat = (b0 ushr 2) and 3
    if (litType == 0 || litType == 1) {
        val [regenSize, dataPos] = readRawOrRleLiteralsHeader(src, start, end, b0, sizeFormat)
        return if (litType == 0) {
            require(dataPos + regenSize <= end) { "Truncated Zstd raw literals" }
            src.copyOfRange(dataPos, dataPos + regenSize) to (dataPos + regenSize)
        } else {
            require(dataPos < end) { "Truncated Zstd RLE literal byte" }
            val fill = src[dataPos]
            ByteArray(regenSize) { fill } to (dataPos + 1)
        }
    }
    return decodeHuffmanLiterals(src, start, end, b0, litType, sizeFormat, state)
}

private fun readRawOrRleLiteralsHeader(
    src: ByteArray,
    start: Int,
    end: Int,
    b0: Int,
    sizeFormat: Int,
): Pair<Int, Int> = when (sizeFormat) {
    0, 2 -> (b0 ushr 3) to (start + 1)
    1 -> {
        require(start + 2 <= end) { "Truncated Zstd 2-byte literals header" }
        val u16 = b0 or ((src[start + 1].toInt() and 0xFF) shl 8)
        (u16 ushr 4) to (start + 2)
    }
    else -> {
        require(start + 3 <= end) { "Truncated Zstd 3-byte literals header" }
        val u24 = b0 or ((src[start + 1].toInt() and 0xFF) shl 8) or ((src[start + 2].toInt() and 0xFF) shl 16)
        (u24 ushr 4) to (start + 3)
    }
}

private fun decodeHuffmanLiterals(
    src: ByteArray,
    start: Int,
    end: Int,
    b0: Int,
    litType: Int,
    sizeFormat: Int,
    state: ZstdFrameState,
): Pair<ByteArray, Int> {
    val fourStreams = sizeFormat != 0
    val regenSize: Int
    val compSize: Int
    var pos: Int
    when (sizeFormat) {
        0, 1 -> {
            require(start + 3 <= end) { "Truncated Zstd 3-byte Huffman literals header" }
            val u24 = b0 or ((src[start + 1].toInt() and 0xFF) shl 8) or ((src[start + 2].toInt() and 0xFF) shl 16)
            regenSize = (u24 ushr 4) and 0x3FF
            compSize = (u24 ushr 14) and 0x3FF
            pos = start + 3
        }
        2 -> {
            require(start + 4 <= end) { "Truncated Zstd 4-byte Huffman literals header" }
            val u32 = readLeU32(src, start)
            regenSize = ((u32 ushr 4) and 0x3FFFL).toInt()
            compSize = ((u32 ushr 18) and 0x3FFFL).toInt()
            pos = start + 4
        }
        else -> {
            require(start + 5 <= end) { "Truncated Zstd 5-byte Huffman literals header" }
            val u40 = readLeU32(src, start) or ((src[start + 4].toLong() and 0xFFL) shl 32)
            regenSize = ((u40 ushr 4) and 0x3FFFFL).toInt()
            compSize = ((u40 ushr 22) and 0x3FFFFL).toInt()
            pos = start + 5
        }
    }

    val payloadEnd = pos + compSize
    require(payloadEnd <= end) { "Truncated Zstd Huffman literals payload" }

    val table = if (litType == 2) {
        val [decodedTable, afterTree] = decodeHuffmanTree(src, pos, payloadEnd)
        state.huffmanTable = decodedTable
        pos = afterTree
        decodedTable
    } else {
        requireNotNull(state.huffmanTable) { "Zstd treeless literals block without prior Huffman table" }
    }

    val out = ByteArray(regenSize)
    if (!fourStreams) {
        decodeHuffmanStream(src, pos, payloadEnd, table, out, 0, regenSize)
    } else {
        require(pos + 6 <= payloadEnd) { "Truncated Zstd 4-stream jump table" }
        val s1 = (src[pos].toInt() and 0xFF) or ((src[pos + 1].toInt() and 0xFF) shl 8)
        val s2 = (src[pos + 2].toInt() and 0xFF) or ((src[pos + 3].toInt() and 0xFF) shl 8)
        val s3 = (src[pos + 4].toInt() and 0xFF) or ((src[pos + 5].toInt() and 0xFF) shl 8)
        val p1 = pos + 6
        val p2 = p1 + s1
        val p3 = p2 + s2
        val p4 = p3 + s3
        require(p4 <= payloadEnd) { "Corrupt Zstd 4-stream jump table sizes" }
        val chunk = (regenSize + 3) / 4
        require(chunk * 3 <= regenSize) { "Invalid Zstd 4-stream regenerated size $regenSize" }
        decodeHuffmanStream(src, p1, p2, table, out, 0, chunk)
        decodeHuffmanStream(src, p2, p3, table, out, chunk, chunk)
        decodeHuffmanStream(src, p3, p4, table, out, chunk * 2, chunk)
        decodeHuffmanStream(src, p4, payloadEnd, table, out, chunk * 3, regenSize - chunk * 3)
    }
    return out to payloadEnd
}

private fun decodeHuffmanStream(
    src: ByteArray,
    start: Int,
    end: Int,
    table: HuffmanTable,
    out: ByteArray,
    outOffset: Int,
    count: Int,
) {
    if (count == 0) return
    val reader = ReverseBitReader(src, start, end)
    val maxBits = table.maxBits
    val syms = table.symbols
    val bits = table.numBits
    for (i in 0 until count) {
        val idx = reader.peekBitsPadded(maxBits)
        out[outOffset + i] = syms[idx]
        reader.consumeBits(bits[idx].toInt() and 0xFF)
    }
    require(reader.bitsRemaining == 0) {
        "Trailing bits in Zstd Huffman stream: ${reader.bitsRemaining}"
    }
}

private fun decodeHuffmanTree(
    src: ByteArray,
    start: Int,
    end: Int,
): Pair<HuffmanTable, Int> {
    require(start < end) { "Truncated Zstd Huffman tree header" }
    val headerByte = src[start].toInt() and 0xFF
    var pos = start + 1
    val weights: IntArray
    if (headerByte >= 128) {
        val numSymbols = headerByte - 127
        val byteLen = (numSymbols + 1) / 2
        require(pos + byteLen <= end) { "Truncated direct Zstd Huffman weights" }
        weights = IntArray(numSymbols + 1)
        for (i in 0 until numSymbols) {
            val b = src[pos + (i ushr 1)].toInt() and 0xFF
            weights[i] = if ((i and 1) == 0) b ushr 4 else b and 0x0F
        }
        pos += byteLen
    } else {
        require(pos + headerByte <= end) { "Truncated FSE-compressed Zstd Huffman weights" }
        weights = decodeFseHuffmanWeights(src, pos, pos + headerByte)
        pos += headerByte
    }
    return buildHuffmanTable(weights) to pos
}

private fun decodeFseHuffmanWeights(src: ByteArray, start: Int, end: Int): IntArray {
    val [fseTable, streamStart] = decodeFseTable(src, start, end, maxSymbol = 12, maxAccuracyLog = 6)
    val reader = ReverseBitReader(src, streamStart, end)
    val accLog = fseTable.accuracyLog
    var state1 = reader.readBits(accLog)
    var state2 = reader.readBits(accLog)
    val weights = IntArray(256)
    var count = 0

    while (true) {
        require(count < 255) { "Too many Zstd Huffman weights" }
        weights[count++] = fseTable.symbols[state1]
        val nb1 = fseTable.numBits[state1]
        if (reader.bitsRemaining < nb1) {
            weights[count++] = fseTable.symbols[state2]
            break
        }
        state1 = fseTable.baselines[state1] + reader.readBits(nb1)

        require(count < 255) { "Too many Zstd Huffman weights" }
        weights[count++] = fseTable.symbols[state2]
        val nb2 = fseTable.numBits[state2]
        if (reader.bitsRemaining < nb2) {
            weights[count++] = fseTable.symbols[state1]
            break
        }
        state2 = fseTable.baselines[state2] + reader.readBits(nb2)
    }
    return weights.copyOf(count + 1)
}

private fun buildHuffmanTable(weights: IntArray): HuffmanTable {
    val lastIdx = weights.lastIndex
    var weightSum = 0
    for (i in 0 until lastIdx) {
        val w = weights[i]
        require(w in 0..11) { "Invalid Zstd Huffman weight $w" }
        if (w > 0) weightSum += 1 shl (w - 1)
    }
    require(weightSum > 0) { "Empty Zstd Huffman tree" }
    val maxBits = 32 - weightSum.countLeadingZeroBits()
    require(maxBits in 1..11) { "Invalid Zstd Huffman maxBits $maxBits" }
    val leftOver = (1 shl maxBits) - weightSum
    require(leftOver > 0 && (leftOver and (leftOver - 1)) == 0) {
        "Invalid Zstd Huffman leftover weight $leftOver"
    }
    weights[lastIdx] = (31 - leftOver.countLeadingZeroBits()) + 1

    val tableSize = 1 shl maxBits
    val syms = ByteArray(tableSize)
    val bits = ByteArray(tableSize)
    var cursor = 0
    for (w in 1..maxBits) {
        val width = 1 shl (w - 1)
        val nbBits = (maxBits + 1 - w).toByte()
        for (sym in weights.indices) {
            if (weights[sym] != w) continue
            val symByte = sym.toByte()
            for (k in 0 until width) {
                syms[cursor] = symByte
                bits[cursor] = nbBits
                cursor++
            }
        }
    }
    require(cursor == tableSize) { "Incomplete Zstd Huffman table ($cursor/$tableSize)" }
    return HuffmanTable(maxBits, syms, bits)
}

private fun decodeSequencesSection(
    src: ByteArray,
    start: Int,
    end: Int,
    literals: ByteArray,
    frameStart: Int,
    state: ZstdFrameState,
    out: ZstdOutBuffer,
) {
    require(start < end) { "Truncated Zstd sequences header" }
    var pos = start
    val b0 = src[pos++].toInt() and 0xFF
    val numSeq = when {
        b0 == 0 -> 0
        b0 < 128 -> b0
        b0 < 255 -> {
            require(pos < end) { "Truncated Zstd 2-byte sequence count" }
            ((b0 - 128) shl 8) + (src[pos++].toInt() and 0xFF)
        }
        else -> {
            require(pos + 2 <= end) { "Truncated Zstd 3-byte sequence count" }
            val lo = src[pos++].toInt() and 0xFF
            val hi = src[pos++].toInt() and 0xFF
            lo + (hi shl 8) + 0x7F00
        }
    }
    if (numSeq == 0) {
        out.appendBytes(literals, 0, literals.size)
        return
    }

    require(pos < end) { "Truncated Zstd sequence compression modes" }
    val modes = src[pos++].toInt() and 0xFF
    require((modes and 3) == 0) { "Reserved Zstd sequence mode bits are non-zero" }
    val [llTable, p1] = resolveSequenceTable(src, pos, end, (modes ushr 6) and 3, PREDEFINED_LL_TABLE, state.llTable, 35, 9)
    val [ofTable, p2] = resolveSequenceTable(src, p1, end, (modes ushr 4) and 3, PREDEFINED_OF_TABLE, state.ofTable, 31, 8)
    val [mlTable, p3] = resolveSequenceTable(src, p2, end, (modes ushr 2) and 3, PREDEFINED_ML_TABLE, state.mlTable, 52, 9)
    state.llTable = llTable
    state.ofTable = ofTable
    state.mlTable = mlTable

    executeSequences(src, p3, end, numSeq, llTable, ofTable, mlTable, literals, frameStart, state, out)
}

private fun resolveSequenceTable(
    src: ByteArray,
    pos: Int,
    end: Int,
    mode: Int,
    predefined: FseTable,
    previous: FseTable?,
    maxSymbol: Int,
    maxAccuracyLog: Int,
): Pair<FseTable, Int> = when (mode) {
    0 -> predefined to pos
    1 -> {
        require(pos < end) { "Truncated Zstd RLE sequence symbol" }
        val sym = src[pos].toInt() and 0xFF
        require(sym <= maxSymbol) { "Zstd RLE sequence symbol $sym exceeds max $maxSymbol" }
        FseTable(0, intArrayOf(sym), intArrayOf(0), intArrayOf(0)) to (pos + 1)
    }
    2 -> decodeFseTable(src, pos, end, maxSymbol, maxAccuracyLog)
    else -> requireNotNull(previous) { "Zstd repeat sequence mode without previous table" } to pos
}

private fun decodeFseTable(
    src: ByteArray,
    start: Int,
    end: Int,
    maxSymbol: Int,
    maxAccuracyLog: Int,
): Pair<FseTable, Int> {
    val reader = ForwardBitReader(src, start, end)
    val accLog = reader.readBits(4) + 5
    require(accLog <= maxAccuracyLog) { "Zstd FSE accuracyLog $accLog exceeds max $maxAccuracyLog" }
    val tableSize = 1 shl accLog
    val norm = IntArray(maxSymbol + 1)
    var remaining = tableSize + 1
    var threshold = tableSize
    var nbBits = accLog + 1
    var symbol = 0
    var previousIsZero = false

    while (remaining > 1 && symbol <= maxSymbol) {
        if (previousIsZero) {
            var repeat: Int
            do {
                repeat = reader.readBits(2)
                symbol += repeat
            } while (repeat == 3)
            if (symbol > maxSymbol) break
        }
        val maxVal = (2 * threshold - 1) - remaining
        var value = reader.readBits(nbBits - 1)
        if (value >= maxVal) {
            value += reader.readBits(1) shl (nbBits - 1)
            if (value >= threshold) value -= maxVal
        }
        val prob = value - 1
        norm[symbol++] = prob
        remaining -= if (prob == -1) 1 else prob
        require(remaining >= 1) { "Invalid Zstd FSE probability sum" }
        while (remaining < threshold) {
            nbBits--
            threshold = threshold ushr 1
        }
        previousIsZero = prob == 0
    }
    require(remaining == 1) { "Incomplete Zstd FSE probability table (remaining=$remaining)" }
    val table = buildFseTable(norm.copyOf(symbol), accLog)
    return table to (start + reader.bytesConsumed())
}

private fun buildFseTable(norm: IntArray, accLog: Int): FseTable {
    val tableSize = 1 shl accLog
    val tableMask = tableSize - 1
    val step = (tableSize ushr 1) + (tableSize ushr 3) + 3
    val symbols = IntArray(tableSize)
    val symbolNext = IntArray(norm.size)
    var highThreshold = tableSize - 1

    for (s in norm.indices) {
        if (norm[s] == -1) {
            symbols[highThreshold--] = s
            symbolNext[s] = 1
        } else if (norm[s] > 0) {
            symbolNext[s] = norm[s]
        }
    }

    var pos = 0
    for (s in norm.indices) {
        val count = norm[s]
        if (count <= 0) continue
        for (i in 0 until count) {
            symbols[pos] = s
            do {
                pos = (pos + step) and tableMask
            } while (pos > highThreshold)
        }
    }
    require(pos == 0) { "Corrupt Zstd FSE state distribution" }

    val numBits = IntArray(tableSize)
    val baselines = IntArray(tableSize)
    for (i in 0 until tableSize) {
        val s = symbols[i]
        val nextState = symbolNext[s]++
        val highBit = 31 - nextState.countLeadingZeroBits()
        val nb = accLog - highBit
        numBits[i] = nb
        baselines[i] = (nextState shl nb) - tableSize
    }
    return FseTable(accLog, symbols, numBits, baselines)
}

private fun executeSequences(
    src: ByteArray,
    start: Int,
    end: Int,
    numSeq: Int,
    llTable: FseTable,
    ofTable: FseTable,
    mlTable: FseTable,
    literals: ByteArray,
    frameStart: Int,
    state: ZstdFrameState,
    out: ZstdOutBuffer,
) {
    val reader = ReverseBitReader(src, start, end)
    var llState = reader.readBits(llTable.accuracyLog)
    var ofState = reader.readBits(ofTable.accuracyLog)
    var mlState = reader.readBits(mlTable.accuracyLog)
    var litPos = 0

    for (seq in 0 until numSeq) {
        val llCode = llTable.symbols[llState]
        val ofCode = ofTable.symbols[ofState]
        val mlCode = mlTable.symbols[mlState]
        require(llCode in LL_BASE.indices && mlCode in ML_BASE.indices && ofCode in 0..28) {
            "Invalid Zstd sequence codes (ll=$llCode, of=$ofCode, ml=$mlCode)"
        }

        val offsetBase = (1 shl ofCode) + reader.readBits(ofCode)
        val matchLen = ML_BASE[mlCode] + reader.readBits(ML_EXTRA_BITS[mlCode])
        val litLen = LL_BASE[llCode] + reader.readBits(LL_EXTRA_BITS[llCode])

        if (seq + 1 < numSeq) {
            llState = llTable.baselines[llState] + reader.readBits(llTable.numBits[llState])
            mlState = mlTable.baselines[mlState] + reader.readBits(mlTable.numBits[mlState])
            ofState = ofTable.baselines[ofState] + reader.readBits(ofTable.numBits[ofState])
        }

        val actualOffset = resolveSequenceOffset(ofCode, offsetBase, litLen, state)
        require(litPos + litLen <= literals.size) { "Zstd sequence literal overflow" }
        out.appendBytes(literals, litPos, litLen)
        litPos += litLen
        out.appendMatch(actualOffset, matchLen, frameStart)
    }

    require(reader.bitsRemaining == 0) {
        "Trailing bits in Zstd sequence stream: ${reader.bitsRemaining}"
    }
    if (litPos < literals.size) {
        out.appendBytes(literals, litPos, literals.size - litPos)
    }
}

private fun resolveSequenceOffset(
    ofCode: Int,
    offsetVal: Int,
    litLen: Int,
    state: ZstdFrameState,
): Int {
    if (ofCode > 1) {
        val actual = offsetVal - 3
        state.rep3 = state.rep2
        state.rep2 = state.rep1
        state.rep1 = actual
        return actual
    }
    val adjusted = if (litLen == 0) offsetVal + 1 else offsetVal
    val actual = when (adjusted) {
        1 -> state.rep1
        2 -> state.rep2
        3 -> state.rep3
        else -> {
            val dec = state.rep1 - 1
            require(dec >= 1) { "Invalid Zstd repeat offset 0" }
            dec
        }
    }
    when (adjusted) {
        1 -> Unit
        2 -> {
            state.rep2 = state.rep1
            state.rep1 = actual
        }
        else -> {
            state.rep3 = state.rep2
            state.rep2 = state.rep1
            state.rep1 = actual
        }
    }
    return actual
}

private fun readLeU32(bytes: ByteArray, offset: Int): Long =
    (bytes[offset].toLong() and 0xFFL) or
        ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
        ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
        ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

private fun readLeU64(bytes: ByteArray, offset: Int): ULong =
    (bytes[offset].toULong() and 0xFFuL) or
        ((bytes[offset + 1].toULong() and 0xFFuL) shl 8) or
        ((bytes[offset + 2].toULong() and 0xFFuL) shl 16) or
        ((bytes[offset + 3].toULong() and 0xFFuL) shl 24) or
        ((bytes[offset + 4].toULong() and 0xFFuL) shl 32) or
        ((bytes[offset + 5].toULong() and 0xFFuL) shl 40) or
        ((bytes[offset + 6].toULong() and 0xFFuL) shl 48) or
        ((bytes[offset + 7].toULong() and 0xFFuL) shl 56)

private const val XXH_P1: ULong = 0x9E3779B185EBCA87uL
private const val XXH_P2: ULong = 0xC2B2AE3D27D4EB4FuL
private const val XXH_P3: ULong = 0x165667B19E3779F9uL
private const val XXH_P4: ULong = 0x85EBCA77C2B2AE63uL
private const val XXH_P5: ULong = 0x27D4EB2F165667C5uL

private fun xxhRound(acc: ULong, input: ULong): ULong =
    (acc + input * XXH_P2).rotateLeft(31) * XXH_P1

private fun xxhMergeRound(acc: ULong, value: ULong): ULong =
    (acc xor xxhRound(0uL, value)) * XXH_P1 + XXH_P4

private fun xxHash64(data: ByteArray, start: Int, len: Int): ULong {
    val end = start + len
    var p = start
    var h64: ULong
    if (len >= 32) {
        var v1 = XXH_P1 + XXH_P2
        var v2 = XXH_P2
        var v3 = 0uL
        var v4 = 0uL - XXH_P1
        val limit = end - 32
        while (p <= limit) {
            v1 = xxhRound(v1, readLeU64(data, p))
            v2 = xxhRound(v2, readLeU64(data, p + 8))
            v3 = xxhRound(v3, readLeU64(data, p + 16))
            v4 = xxhRound(v4, readLeU64(data, p + 24))
            p += 32
        }
        h64 = v1.rotateLeft(1) + v2.rotateLeft(7) + v3.rotateLeft(12) + v4.rotateLeft(18)
        h64 = xxhMergeRound(h64, v1)
        h64 = xxhMergeRound(h64, v2)
        h64 = xxhMergeRound(h64, v3)
        h64 = xxhMergeRound(h64, v4)
    } else {
        h64 = XXH_P5
    }
    h64 += len.toULong()
    while (p + 8 <= end) {
        h64 = (h64 xor xxhRound(0uL, readLeU64(data, p))).rotateLeft(27) * XXH_P1 + XXH_P4
        p += 8
    }
    if (p + 4 <= end) {
        val k32 = readLeU32(data, p).toULong() and 0xFFFFFFFFuL
        h64 = (h64 xor (k32 * XXH_P1)).rotateLeft(23) * XXH_P2 + XXH_P3
        p += 4
    }
    while (p < end) {
        val b = data[p++].toULong() and 0xFFuL
        h64 = (h64 xor (b * XXH_P5)).rotateLeft(11) * XXH_P1
    }
    h64 = (h64 xor (h64 shr 33)) * XXH_P2
    h64 = (h64 xor (h64 shr 29)) * XXH_P3
    return h64 xor (h64 shr 32)
}

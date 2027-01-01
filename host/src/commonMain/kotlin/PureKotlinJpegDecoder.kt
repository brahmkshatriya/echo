package dev.brahmkshatriya.echo.host

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal val JPEG_ZIGZAG_TO_NATURAL: IntArray = intArrayOf(
    0, 1, 8, 16, 9, 2, 3, 10,
    17, 24, 32, 25, 18, 11, 4, 5,
    12, 19, 26, 33, 40, 48, 41, 34,
    27, 20, 13, 6, 7, 14, 21, 28,
    35, 42, 49, 56, 57, 50, 43, 36,
    29, 22, 15, 23, 30, 37, 44, 51,
    58, 59, 52, 45, 38, 31, 39, 46,
    53, 60, 61, 54, 47, 55, 62, 63,
)

private val IDCT_COS_TABLE: DoubleArray = DoubleArray(64) { idx ->
    val x = idx / 8
    val u = idx % 8
    val alpha = if (u == 0) 1.0 / sqrt(2.0) else 1.0
    0.5 * alpha * cos((2 * x + 1) * u * PI / 16.0)
}

private class JpegHuffmanTable(
    val minCode: IntArray,
    val maxCode: IntArray,
    val valPtr: IntArray,
    val symbols: ByteArray,
    val fastSymbol: IntArray,
    val fastBits: IntArray,
)

private class JpegComponent(
    val id: Int,
    val hSampling: Int,
    val vSampling: Int,
    val quantTableId: Int,
    var dcTableId: Int = 0,
    var acTableId: Int = 0,
    var dcPred: Int = 0,
    var blockCols: Int = 0,
    var blockRows: Int = 0,
    var strideBlocks: Int = 0,
    var coeffs: ShortArray = ShortArray(0),
    var samples: ByteArray = ByteArray(0),
    var sampleWidth: Int = 0,
    var sampleHeight: Int = 0,
)

private class JpegDecoderState(val data: ByteArray) {
    var pos: Int = 2
    var width: Int = 0
    var height: Int = 0
    var progressive: Boolean = false
    var restartInterval: Int = 0
    var adobeTransform: Int = -1
    var maxH: Int = 1
    var maxV: Int = 1
    var mcuCols: Int = 0
    var mcuRows: Int = 0
    val quantTables: Array<IntArray?> = arrayOfNulls(4)
    val dcTables: Array<JpegHuffmanTable?> = arrayOfNulls(4)
    val acTables: Array<JpegHuffmanTable?> = arrayOfNulls(4)
    var components: List<JpegComponent> = emptyList()
    var hasScan: Boolean = false
}

private class JpegBitReader(
    private val data: ByteArray,
    var pos: Int,
) {
    private var bitBuf: Int = 0
    private var bitCount: Int = 0
    var markerSeen: Int = 0
        private set

    fun ensureBits(needed: Int) {
        while (bitCount < needed) {
            val nextByte = readEntropyByte()
            bitBuf = (bitBuf shl 8) or nextByte
            bitCount += 8
        }
    }

    fun readBits(count: Int): Int {
        if (count == 0) return 0
        ensureBits(count)
        bitCount -= count
        return (bitBuf ushr bitCount) and ((1 shl count) - 1)
    }

    fun decodeHuffman(table: JpegHuffmanTable): Int {
        ensureBits(16)
        val peek8 = (bitBuf ushr (bitCount - 8)) and 0xFF
        val fastLen = table.fastBits[peek8]
        if (fastLen > 0) {
            bitCount -= fastLen
            return table.fastSymbol[peek8]
        }
        var code = 0
        for (len in 1..16) {
            bitCount--
            code = (code shl 1) or ((bitBuf ushr bitCount) and 1)
            if (code <= table.maxCode[len]) {
                val idx = table.valPtr[len] + (code - table.minCode[len])
                if (idx !in table.symbols.indices) invalidImageError("Corrupt JPEG Huffman index")
                return table.symbols[idx].toInt() and 0xFF
            }
        }
        invalidImageError("Corrupt JPEG Huffman code")
    }

    fun consumeRestartMarker(): Boolean {
        bitBuf = 0
        bitCount = 0
        if (markerSeen in 0xD0..0xD7) {
            markerSeen = 0
            return true
        }
        while (pos < data.size && data[pos] == 0xFF.toByte()) {
            var nextPos = pos + 1
            while (nextPos < data.size && data[nextPos] == 0xFF.toByte()) nextPos++
            if (nextPos >= data.size) return false
            val m = data[nextPos].toInt() and 0xFF
            if (m in 0xD0..0xD7) {
                pos = nextPos + 1
                markerSeen = 0
                return true
            }
            if (m == 0x00) {
                pos = nextPos + 1
                continue
            }
            markerSeen = m
            pos = nextPos - 1
            return false
        }
        return false
    }

    fun finishScanPosition(): Int {
        if (markerSeen != 0) {
            return pos
        }
        while (pos < data.size) {
            if (data[pos] == 0xFF.toByte()) {
                var p = pos + 1
                while (p < data.size && data[p] == 0xFF.toByte()) p++
                if (p >= data.size) return data.size
                val m = data[p].toInt() and 0xFF
                if (m != 0x00) {
                    return p - 1
                }
                pos = p + 1
            } else {
                pos++
            }
        }
        return pos
    }

    private fun readEntropyByte(): Int {
        if (markerSeen != 0 || pos >= data.size) return 0
        val b = data[pos++].toInt() and 0xFF
        if (b != 0xFF) return b
        while (pos < data.size && data[pos] == 0xFF.toByte()) pos++
        if (pos >= data.size) {
            markerSeen = 0xD9
            return 0
        }
        val next = data[pos].toInt() and 0xFF
        if (next == 0x00) {
            pos++
            return 0xFF
        }
        markerSeen = next
        pos-- // leave at 0xFF so finishScanPosition or consumeRestartMarker sees marker
        return 0
    }
}

internal fun isJpegSignature(bytes: ByteArray): Boolean =
    bytes.size >= 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()

internal fun decodeJpegPureKotlin(bytes: ByteArray): RgbaImage? {
    if (!isJpegSignature(bytes)) return null
    val state = JpegDecoderState(bytes)
    parseJpegMarkers(state)
    if (!state.hasScan || state.width <= 0 || state.height <= 0 || state.components.isEmpty()) {
        return null
    }
    dequantizeAndIdctAll(state)
    return composeJpegRgba(state)
}

private fun parseJpegMarkers(state: JpegDecoderState) {
    val data = state.data
    while (state.pos + 1 < data.size) {
        while (state.pos < data.size && data[state.pos] != 0xFF.toByte()) state.pos++
        while (state.pos < data.size && data[state.pos] == 0xFF.toByte()) state.pos++
        if (state.pos >= data.size) break
        val marker = data[state.pos++].toInt() and 0xFF
        if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD7 || marker == 0xD8) continue
        if (marker == 0xD9) break

        if (state.pos + 1 >= data.size) break
        val segLen = readU16(data, state.pos)
        if (segLen < 2 || state.pos + segLen > data.size) invalidImageError("Truncated JPEG marker segment")
        val payloadStart = state.pos + 2
        val payloadEnd = state.pos + segLen
        state.pos = payloadEnd

        when (marker) {
            0xDB -> parseDqt(state, payloadStart, payloadEnd)
            0xC4 -> parseDht(state, payloadStart, payloadEnd)
            0xDD -> if (segLen >= 4) state.restartInterval = readU16(data, payloadStart)
            0xEE -> parseAdobeApp14(state, payloadStart, payloadEnd)
            0xC0, 0xC1, 0xC2 -> parseSof(state, payloadStart, payloadEnd, progressive = marker == 0xC2)
            0xDA -> {
                decodeScan(state, payloadStart, payloadEnd)
                state.hasScan = true
            }
            0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF -> {
                invalidImageError("Unsupported JPEG encoding mode (SOF marker 0x${marker.toString(16)})")
            }
        }
    }
}

private fun parseDqt(state: JpegDecoderState, start: Int, end: Int) {
    val data = state.data
    var pos = start
    while (pos < end) {
        val info = data[pos++].toInt() and 0xFF
        val precision = info ushr 4
        val id = info and 0x0F
        if (id !in 0..3) invalidImageError("Invalid JPEG DQT table id $id")
        val table = IntArray(64)
        if (precision == 0) {
            if (pos + 64 > end) invalidImageError("Truncated 8-bit JPEG DQT table")
            for (i in 0 until 64) table[JPEG_ZIGZAG_TO_NATURAL[i]] = data[pos++].toInt() and 0xFF
        } else if (precision == 1) {
            if (pos + 128 > end) invalidImageError("Truncated 16-bit JPEG DQT table")
            for (i in 0 until 64) {
                table[JPEG_ZIGZAG_TO_NATURAL[i]] = readU16(data, pos)
                pos += 2
            }
        } else {
            invalidImageError("Invalid JPEG DQT precision $precision")
        }
        state.quantTables[id] = table
    }
}

private fun parseDht(state: JpegDecoderState, start: Int, end: Int) {
    val data = state.data
    var pos = start
    while (pos < end) {
        if (pos + 17 > end) invalidImageError("Truncated JPEG DHT header")
        val info = data[pos++].toInt() and 0xFF
        val tableClass = info ushr 4
        val id = info and 0x0F
        if (tableClass !in 0..1 || id !in 0..3) invalidImageError("Invalid JPEG DHT id")
        val counts = IntArray(17)
        var total = 0
        for (len in 1..16) {
            val c = data[pos++].toInt() and 0xFF
            counts[len] = c
            total += c
        }
        if (pos + total > end || total > 256) invalidImageError("Truncated JPEG DHT symbols")
        val symbols = data.copyOfRange(pos, pos + total)
        pos += total
        val table = buildHuffmanTable(counts, symbols)
        if (tableClass == 0) state.dcTables[id] = table else state.acTables[id] = table
    }
}

private fun buildHuffmanTable(counts: IntArray, symbols: ByteArray): JpegHuffmanTable {
    val minCode = IntArray(17)
    val maxCode = IntArray(17) { -1 }
    val valPtr = IntArray(17)
    val fastSymbol = IntArray(256)
    val fastBits = IntArray(256)
    var code = 0
    var idx = 0
    for (len in 1..16) {
        val count = counts[len]
        if (count > 0) {
            valPtr[len] = idx
            minCode[len] = code
            maxCode[len] = code + count - 1
            if (len <= 8) {
                populateFastHuffmanSlots(
                    symbols = symbols,
                    idx = idx,
                    code = code,
                    len = len,
                    count = count,
                    fastSymbol = fastSymbol,
                    fastBits = fastBits,
                )
            }
            idx += count
            code += count
        }
        code = code shl 1
    }
    return JpegHuffmanTable(minCode, maxCode, valPtr, symbols, fastSymbol, fastBits)
}

private fun populateFastHuffmanSlots(
    symbols: ByteArray,
    idx: Int,
    code: Int,
    len: Int,
    count: Int,
    fastSymbol: IntArray,
    fastBits: IntArray,
) {
    val shift = 8 - len
    val span = 1 shl shift
    for (j in 0 until count) {
        val sym = symbols[idx + j].toInt() and 0xFF
        val base = (code + j) shl shift
        for (k in 0 until span) {
            val slot = base + k
            if (slot in 0..255) {
                fastSymbol[slot] = sym
                fastBits[slot] = len
            }
        }
    }
}

private fun parseAdobeApp14(state: JpegDecoderState, start: Int, end: Int) {
    val data = state.data
    if (end - start < 12) return
    if (data[start] == 'A'.code.toByte() &&
        data[start + 1] == 'd'.code.toByte() &&
        data[start + 2] == 'o'.code.toByte() &&
        data[start + 3] == 'b'.code.toByte() &&
        data[start + 4] == 'e'.code.toByte()
    ) {
        state.adobeTransform = data[start + 11].toInt() and 0xFF
    }
}

private fun parseSof(state: JpegDecoderState, start: Int, end: Int, progressive: Boolean) {
    val data = state.data
    if (end - start < 6) invalidImageError("Truncated JPEG SOF header")
    val precision = data[start].toInt() and 0xFF
    if (precision != 8) invalidImageError("Unsupported JPEG bit precision: $precision")
    val height = readU16(data, start + 1)
    val width = readU16(data, start + 3)
    validateImageDimensions(width, height)
    val numComponents = data[start + 5].toInt() and 0xFF
    if (numComponents != 1 && numComponents != 3 && numComponents != 4) {
        invalidImageError("Unsupported JPEG component count: $numComponents")
    }
    if (end - start < 6 + numComponents * 3) invalidImageError("Truncated JPEG SOF component table")

    var maxH = 1
    var maxV = 1
    val comps = ArrayList<JpegComponent>(numComponents)
    var pos = start + 6
    for (i in 0 until numComponents) {
        val id = data[pos++].toInt() and 0xFF
        val hv = data[pos++].toInt() and 0xFF
        val h = hv ushr 4
        val v = hv and 0x0F
        val qId = data[pos++].toInt() and 0xFF
        if (h !in 1..4 || v !in 1..4 || qId !in 0..3) {
            invalidImageError("Invalid JPEG component sampling factors")
        }
        if (h > maxH) maxH = h
        if (v > maxV) maxV = v
        comps += JpegComponent(id = id, hSampling = h, vSampling = v, quantTableId = qId)
    }

    val mcuCols = (width + maxH * 8 - 1) / (maxH * 8)
    val mcuRows = (height + maxV * 8 - 1) / (maxV * 8)
    for (comp in comps) {
        val compW = (width * comp.hSampling + maxH - 1) / maxH
        val compH = (height * comp.vSampling + maxV - 1) / maxV
        comp.blockCols = (compW + 7) / 8
        comp.blockRows = (compH + 7) / 8
        comp.strideBlocks = mcuCols * comp.hSampling
        val allocRows = mcuRows * comp.vSampling
        val totalBlocks = comp.strideBlocks.toLong() * allocRows.toLong()
        if (totalBlocks > MAX_IMAGE_PIXELS / 16L) {
            invalidImageError("JPEG block buffer exceeds host safety limits")
        }
        comp.coeffs = ShortArray(totalBlocks.toInt() * 64)
    }

    state.width = width
    state.height = height
    state.progressive = progressive
    state.maxH = maxH
    state.maxV = maxV
    state.mcuCols = mcuCols
    state.mcuRows = mcuRows
    state.components = comps
}

private fun decodeScan(state: JpegDecoderState, start: Int, end: Int) {
    val data = state.data
    if (state.components.isEmpty()) invalidImageError("JPEG SOS encountered before SOF")
    if (end - start < 4) invalidImageError("Truncated JPEG SOS header")
    val ns = data[start].toInt() and 0xFF
    if (ns !in 1..4 || end - start < 4 + ns * 2) invalidImageError("Invalid JPEG SOS component count")

    val scanComps = ArrayList<JpegComponent>(ns)
    var pos = start + 1
    for (i in 0 until ns) {
        val cid = data[pos++].toInt() and 0xFF
        val tdta = data[pos++].toInt() and 0xFF
        val comp = state.components.firstOrNull { it.id == cid }
            ?: invalidImageError("Unknown JPEG scan component id $cid")
        comp.dcTableId = (tdta ushr 4) and 0x03
        comp.acTableId = tdta and 0x03
        comp.dcPred = 0
        scanComps += comp
    }
    val ss = data[pos++].toInt() and 0xFF
    val se = data[pos++].toInt() and 0xFF
    val ahal = data[pos].toInt() and 0xFF
    val ah = (ahal ushr 4) and 0x0F
    val al = ahal and 0x0F
    if (se !in ss..63) invalidImageError("Invalid JPEG spectral selection $ss..$se")

    val reader = JpegBitReader(data, state.pos)
    if (!state.progressive) {
        decodeBaselineScan(state, scanComps, reader)
    } else {
        decodeProgressiveScan(state, scanComps, ss, se, ah, al, reader)
    }
    state.pos = reader.finishScanPosition()
}

private fun decodeBaselineScan(
    state: JpegDecoderState,
    scanComps: List<JpegComponent>,
    reader: JpegBitReader,
) {
    val restartInterval = state.restartInterval
    var mcuCount = 0
    if (scanComps.size == 1) {
        val comp = scanComps[0]
        val dcTable = state.dcTables[comp.dcTableId] ?: invalidImageError("Missing JPEG DC Huffman table")
        val acTable = state.acTables[comp.acTableId] ?: invalidImageError("Missing JPEG AC Huffman table")
        for (by in 0 until comp.blockRows) {
            for (bx in 0 until comp.blockCols) {
                if (restartInterval > 0 && mcuCount > 0 && mcuCount % restartInterval == 0) {
                    reader.consumeRestartMarker()
                    comp.dcPred = 0
                }
                decodeBaselineBlock(reader, dcTable, acTable, comp, (by * comp.strideBlocks + bx) * 64)
                mcuCount++
            }
        }
        return
    }
    for (my in 0 until state.mcuRows) {
        for (mx in 0 until state.mcuCols) {
            if (restartInterval > 0 && mcuCount > 0 && mcuCount % restartInterval == 0) {
                reader.consumeRestartMarker()
                for (c in scanComps) c.dcPred = 0
            }
            for (comp in scanComps) {
                val dcTable = state.dcTables[comp.dcTableId] ?: invalidImageError("Missing JPEG DC Huffman table")
                val acTable = state.acTables[comp.acTableId] ?: invalidImageError("Missing JPEG AC Huffman table")
                for (v in 0 until comp.vSampling) {
                    val by = my * comp.vSampling + v
                    for (h in 0 until comp.hSampling) {
                        val bx = mx * comp.hSampling + h
                        decodeBaselineBlock(reader, dcTable, acTable, comp, (by * comp.strideBlocks + bx) * 64)
                    }
                }
            }
            mcuCount++
        }
    }
}

private fun decodeBaselineBlock(
    reader: JpegBitReader,
    dcTable: JpegHuffmanTable,
    acTable: JpegHuffmanTable,
    comp: JpegComponent,
    blockOffset: Int,
) {
    val coeffs = comp.coeffs
    val dcCat = reader.decodeHuffman(dcTable)
    val dcDiff = if (dcCat == 0) 0 else extendSign(reader.readBits(dcCat), dcCat)
    comp.dcPred += dcDiff
    coeffs[blockOffset] = comp.dcPred.toShort()

    var k = 1
    while (k < 64) {
        val rs = reader.decodeHuffman(acTable)
        val r = rs ushr 4
        val s = rs and 0x0F
        if (s == 0) {
            if (r == 15) {
                k += 16
            } else {
                break
            }
        } else {
            k += r
            if (k >= 64) break
            val v = extendSign(reader.readBits(s), s)
            coeffs[blockOffset + JPEG_ZIGZAG_TO_NATURAL[k]] = v.toShort()
            k++
        }
    }
}

private fun decodeProgressiveScan(
    state: JpegDecoderState,
    scanComps: List<JpegComponent>,
    ss: Int,
    se: Int,
    ah: Int,
    al: Int,
    reader: JpegBitReader,
) {
    val restartInterval = state.restartInterval
    var eobRun = 0
    var mcuCount = 0

    if (ss == 0 && se == 0) {
        decodeProgressiveDcScan(state, scanComps, ah, al, reader)
        return
    }

    val comp = scanComps[0]
    val acTable = state.acTables[comp.acTableId] ?: invalidImageError("Missing JPEG AC Huffman table")
    for (by in 0 until comp.blockRows) {
        for (bx in 0 until comp.blockCols) {
            if (restartInterval > 0 && mcuCount > 0 && mcuCount % restartInterval == 0) {
                reader.consumeRestartMarker()
                eobRun = 0
            }
            val blockOffset = (by * comp.strideBlocks + bx) * 64
            eobRun = if (ah == 0) {
                decodeProgressiveAcFirst(reader, acTable, comp.coeffs, blockOffset, ss, se, al, eobRun)
            } else {
                decodeProgressiveAcRefine(reader, acTable, comp.coeffs, blockOffset, ss, se, al, eobRun)
            }
            mcuCount++
        }
    }
}

private fun decodeProgressiveDcScan(
    state: JpegDecoderState,
    scanComps: List<JpegComponent>,
    ah: Int,
    al: Int,
    reader: JpegBitReader,
) {
    val restartInterval = state.restartInterval
    var mcuCount = 0
    if (scanComps.size == 1) {
        val comp = scanComps[0]
        val dcTable = if (ah == 0) state.dcTables[comp.dcTableId] else null
        for (by in 0 until comp.blockRows) {
            for (bx in 0 until comp.blockCols) {
                if (restartInterval > 0 && mcuCount > 0 && mcuCount % restartInterval == 0) {
                    reader.consumeRestartMarker()
                    comp.dcPred = 0
                }
                decodeProgressiveDcBlock(reader, dcTable, comp, (by * comp.strideBlocks + bx) * 64, ah, al)
                mcuCount++
            }
        }
        return
    }
    for (my in 0 until state.mcuRows) {
        for (mx in 0 until state.mcuCols) {
            if (restartInterval > 0 && mcuCount > 0 && mcuCount % restartInterval == 0) {
                reader.consumeRestartMarker()
                for (c in scanComps) c.dcPred = 0
            }
            decodeProgressiveDcMcu(state, scanComps, mx, my, ah, al, reader)
            mcuCount++
        }
    }
}

private fun decodeProgressiveDcMcu(
    state: JpegDecoderState,
    scanComps: List<JpegComponent>,
    mx: Int,
    my: Int,
    ah: Int,
    al: Int,
    reader: JpegBitReader,
) {
    for (comp in scanComps) {
        val dcTable = if (ah == 0) state.dcTables[comp.dcTableId] else null
        for (v in 0 until comp.vSampling) {
            val by = my * comp.vSampling + v
            for (h in 0 until comp.hSampling) {
                val bx = mx * comp.hSampling + h
                decodeProgressiveDcBlock(reader, dcTable, comp, (by * comp.strideBlocks + bx) * 64, ah, al)
            }
        }
    }
}

private fun decodeProgressiveDcBlock(
    reader: JpegBitReader,
    dcTable: JpegHuffmanTable?,
    comp: JpegComponent,
    blockOffset: Int,
    ah: Int,
    al: Int,
) {
    if (ah == 0) {
        val table = dcTable ?: invalidImageError("Missing JPEG DC Huffman table")
        val cat = reader.decodeHuffman(table)
        val diff = if (cat == 0) 0 else extendSign(reader.readBits(cat), cat)
        comp.dcPred += diff
        comp.coeffs[blockOffset] = (comp.dcPred shl al).toShort()
    } else {
        if (reader.readBits(1) != 0) {
            comp.coeffs[blockOffset] = (comp.coeffs[blockOffset].toInt() or (1 shl al)).toShort()
        }
    }
}

private fun decodeProgressiveAcFirst(
    reader: JpegBitReader,
    acTable: JpegHuffmanTable,
    coeffs: ShortArray,
    blockOffset: Int,
    ss: Int,
    se: Int,
    al: Int,
    initialEobRun: Int,
): Int {
    if (initialEobRun > 0) return initialEobRun - 1
    var k = ss
    while (k <= se) {
        val rs = reader.decodeHuffman(acTable)
        val r = rs ushr 4
        val s = rs and 0x0F
        if (s == 0) {
            if (r == 15) {
                k += 16
            } else {
                var eobRun = 1 shl r
                if (r > 0) eobRun += reader.readBits(r)
                return eobRun - 1
            }
        } else {
            k += r
            if (k > se) break
            val v = extendSign(reader.readBits(s), s) shl al
            coeffs[blockOffset + JPEG_ZIGZAG_TO_NATURAL[k]] = v.toShort()
            k++
        }
    }
    return 0
}

private fun decodeProgressiveAcRefine(
    reader: JpegBitReader,
    acTable: JpegHuffmanTable,
    coeffs: ShortArray,
    blockOffset: Int,
    ss: Int,
    se: Int,
    al: Int,
    initialEobRun: Int,
): Int {
    val p1 = 1 shl al
    val m1 = -p1
    var eobRun = initialEobRun
    var k = ss
    if (eobRun == 0) {
        while (k <= se) {
            val rs = reader.decodeHuffman(acTable)
            val r = rs ushr 4
            val s = rs and 0x0F
            var newVal = 0
            if (s != 0) {
                newVal = if (reader.readBits(1) != 0) p1 else m1
            } else if (r != 15) {
                eobRun = 1 shl r
                if (r > 0) eobRun += reader.readBits(r)
                break
            }
            var zeroCount = r
            while (k <= se) {
                val idx = blockOffset + JPEG_ZIGZAG_TO_NATURAL[k]
                val existing = coeffs[idx].toInt()
                if (existing != 0) {
                    if (reader.readBits(1) != 0 && (existing and p1) == 0) {
                        coeffs[idx] = (existing + if (existing > 0) p1 else m1).toShort()
                    }
                } else {
                    if (zeroCount == 0) {
                        if (newVal != 0) coeffs[idx] = newVal.toShort()
                        k++
                        break
                    }
                    zeroCount--
                }
                k++
            }
        }
    }
    if (eobRun > 0) {
        while (k <= se) {
            val idx = blockOffset + JPEG_ZIGZAG_TO_NATURAL[k]
            val existing = coeffs[idx].toInt()
            if (existing != 0 && reader.readBits(1) != 0 && (existing and p1) == 0) {
                coeffs[idx] = (existing + if (existing > 0) p1 else m1).toShort()
            }
            k++
        }
        eobRun--
    }
    return eobRun
}

private fun dequantizeAndIdctAll(state: JpegDecoderState) {
    val tmp = DoubleArray(64)
    val block = DoubleArray(64)
    for (comp in state.components) {
        val qt = state.quantTables[comp.quantTableId] ?: invalidImageError("Missing JPEG quantization table")
        val sw = comp.blockCols * 8
        val sh = comp.blockRows * 8
        val samples = ByteArray(sw * sh)
        comp.sampleWidth = sw
        comp.sampleHeight = sh
        comp.samples = samples
        for (by in 0 until comp.blockRows) {
            for (bx in 0 until comp.blockCols) {
                val off = (by * comp.strideBlocks + bx) * 64
                for (i in 0 until 64) {
                    block[i] = comp.coeffs[off + i].toDouble() * qt[i].toDouble()
                }
                idct8x8(block, tmp, samples, sw, bx * 8, by * 8)
            }
        }
    }
}

private fun idct8x8(
    input: DoubleArray,
    tmp: DoubleArray,
    outSamples: ByteArray,
    stride: Int,
    outX: Int,
    outY: Int,
) {
    for (row in 0 until 8) {
        val rOff = row * 8
        for (x in 0 until 8) {
            val cOff = x * 8
            var sum = 0.0
            for (u in 0 until 8) {
                sum += input[rOff + u] * IDCT_COS_TABLE[cOff + u]
            }
            tmp[rOff + x] = sum
        }
    }
    for (col in 0 until 8) {
        for (y in 0 until 8) {
            val cOff = y * 8
            var sum = 0.0
            for (v in 0 until 8) {
                sum += tmp[v * 8 + col] * IDCT_COS_TABLE[cOff + v]
            }
            val value = (sum + 128.5).toInt().coerceIn(0, 255)
            outSamples[(outY + y) * stride + (outX + col)] = value.toByte()
        }
    }
}

private fun composeJpegRgba(state: JpegDecoderState): RgbaImage {
    val width = state.width
    val height = state.height
    val maxH = state.maxH
    val maxV = state.maxV
    val comps = state.components
    val rgba = ByteArray(width * height * 4)

    fun sampleAt(c: JpegComponent, x: Int, y: Int): Int {
        val sx = min((x * c.hSampling) / maxH, c.sampleWidth - 1)
        val sy = min((y * c.vSampling) / maxV, c.sampleHeight - 1)
        return c.samples[sy * c.sampleWidth + sx].toInt() and 0xFF
    }

    val isRgb3 = comps.size == 3 && (
        state.adobeTransform == 0 ||
            (comps[0].id == 'R'.code && comps[1].id == 'G'.code && comps[2].id == 'B'.code)
        )

    for (y in 0 until height) {
        val rowOff = y * width * 4
        for (x in 0 until width) {
            val dst = rowOff + x * 4
            when (comps.size) {
                1 -> {
                    val g = sampleAt(comps[0], x, y).toByte()
                    rgba[dst] = g
                    rgba[dst + 1] = g
                    rgba[dst + 2] = g
                    rgba[dst + 3] = 0xFF.toByte()
                }
                3 -> if (isRgb3) {
                    rgba[dst] = sampleAt(comps[0], x, y).toByte()
                    rgba[dst + 1] = sampleAt(comps[1], x, y).toByte()
                    rgba[dst + 2] = sampleAt(comps[2], x, y).toByte()
                    rgba[dst + 3] = 0xFF.toByte()
                } else {
                    val yv = sampleAt(comps[0], x, y).toDouble()
                    val cb = sampleAt(comps[1], x, y).toDouble() - 128.0
                    val cr = sampleAt(comps[2], x, y).toDouble() - 128.0
                    rgba[dst] = (yv + 1.402 * cr).roundToInt().coerceIn(0, 255).toByte()
                    rgba[dst + 1] = (yv - 0.344136 * cb - 0.714136 * cr).roundToInt().coerceIn(0, 255).toByte()
                    rgba[dst + 2] = (yv + 1.772 * cb).roundToInt().coerceIn(0, 255).toByte()
                    rgba[dst + 3] = 0xFF.toByte()
                }
                4 -> {
                    val c0 = sampleAt(comps[0], x, y)
                    val c1 = sampleAt(comps[1], x, y)
                    val c2 = sampleAt(comps[2], x, y)
                    val k = sampleAt(comps[3], x, y)
                    if (state.adobeTransform == 2) {
                        val yv = c0.toDouble()
                        val cb = c1.toDouble() - 128.0
                        val cr = c2.toDouble() - 128.0
                        val rInv = (yv + 1.402 * cr).roundToInt().coerceIn(0, 255)
                        val gInv = (yv - 0.344136 * cb - 0.714136 * cr).roundToInt().coerceIn(0, 255)
                        val bInv = (yv + 1.772 * cb).roundToInt().coerceIn(0, 255)
                        rgba[dst] = ((rInv * k) / 255).toByte()
                        rgba[dst + 1] = ((gInv * k) / 255).toByte()
                        rgba[dst + 2] = ((bInv * k) / 255).toByte()
                    } else {
                        rgba[dst] = ((c0 * k) / 255).toByte()
                        rgba[dst + 1] = ((c1 * k) / 255).toByte()
                        rgba[dst + 2] = ((c2 * k) / 255).toByte()
                    }
                    rgba[dst + 3] = 0xFF.toByte()
                }
            }
        }
    }
    return RgbaImage(width, height, rgba)
}

private fun extendSign(value: Int, bits: Int): Int {
    val threshold = 1 shl (bits - 1)
    return if (value < threshold) value - ((1 shl bits) - 1) else value
}

private fun readU16(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

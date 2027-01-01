package dev.brahmkshatriya.echo.host

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Standard ITU-T T.81 Annex K luminance & chrominance quantization tables (natural row-major order).
private val BASE_LUMA_QT: IntArray = intArrayOf(
    16, 11, 10, 16, 24, 40, 51, 61,
    12, 12, 14, 19, 26, 58, 60, 55,
    14, 13, 16, 24, 40, 57, 69, 56,
    14, 17, 22, 29, 51, 87, 80, 62,
    18, 22, 37, 56, 68, 109, 103, 77,
    24, 35, 55, 64, 81, 104, 113, 92,
    49, 64, 78, 87, 103, 121, 120, 101,
    72, 92, 95, 98, 112, 100, 103, 99,
)

private val BASE_CHROMA_QT: IntArray = intArrayOf(
    17, 18, 24, 47, 99, 99, 99, 99,
    18, 21, 26, 66, 99, 99, 99, 99,
    24, 26, 56, 99, 99, 99, 99, 99,
    47, 66, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
)

// Standard ITU-T T.81 Annex K Huffman tables (K.3, K.4, K.5, K.6).
private val STD_DC_LUMA_BITS: IntArray = intArrayOf(0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0)
private val STD_DC_LUMA_VALS: IntArray = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)

private val STD_DC_CHROMA_BITS: IntArray = intArrayOf(0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0)
private val STD_DC_CHROMA_VALS: IntArray = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)

private val STD_AC_LUMA_BITS: IntArray = intArrayOf(0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 125)
private val STD_AC_LUMA_VALS: IntArray = intArrayOf(
    0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12,
    0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
    0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xA1, 0x08,
    0x23, 0x42, 0xB1, 0xC1, 0x15, 0x52, 0xD1, 0xF0,
    0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0A, 0x16,
    0x17, 0x18, 0x19, 0x1A, 0x25, 0x26, 0x27, 0x28,
    0x29, 0x2A, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39,
    0x3A, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49,
    0x4A, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59,
    0x5A, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
    0x6A, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79,
    0x7A, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89,
    0x8A, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98,
    0x99, 0x9A, 0xA2, 0xA3, 0xA4, 0xA5, 0xA6, 0xA7,
    0xA8, 0xA9, 0xAA, 0xB2, 0xB3, 0xB4, 0xB5, 0xB6,
    0xB7, 0xB8, 0xB9, 0xBA, 0xC2, 0xC3, 0xC4, 0xC5,
    0xC6, 0xC7, 0xC8, 0xC9, 0xCA, 0xD2, 0xD3, 0xD4,
    0xD5, 0xD6, 0xD7, 0xD8, 0xD9, 0xDA, 0xE1, 0xE2,
    0xE3, 0xE4, 0xE5, 0xE6, 0xE7, 0xE8, 0xE9, 0xEA,
    0xF1, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xF8,
    0xF9, 0xFA,
)

private val STD_AC_CHROMA_BITS: IntArray = intArrayOf(0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 119)
private val STD_AC_CHROMA_VALS: IntArray = intArrayOf(
    0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21,
    0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
    0x13, 0x22, 0x32, 0x81, 0x08, 0x14, 0x42, 0x91,
    0xA1, 0xB1, 0xC1, 0x09, 0x23, 0x33, 0x52, 0xF0,
    0x15, 0x62, 0x72, 0xD1, 0x0A, 0x16, 0x24, 0x34,
    0xE1, 0x25, 0xF1, 0x17, 0x18, 0x19, 0x1A, 0x26,
    0x27, 0x28, 0x29, 0x2A, 0x35, 0x36, 0x37, 0x38,
    0x39, 0x3A, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48,
    0x49, 0x4A, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58,
    0x59, 0x5A, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68,
    0x69, 0x6A, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78,
    0x79, 0x7A, 0x82, 0x83, 0x84, 0x85, 0x86, 0x87,
    0x88, 0x89, 0x8A, 0x92, 0x93, 0x94, 0x95, 0x96,
    0x97, 0x98, 0x99, 0x9A, 0xA2, 0xA3, 0xA4, 0xA5,
    0xA6, 0xA7, 0xA8, 0xA9, 0xAA, 0xB2, 0xB3, 0xB4,
    0xB5, 0xB6, 0xB7, 0xB8, 0xB9, 0xBA, 0xC2, 0xC3,
    0xC4, 0xC5, 0xC6, 0xC7, 0xC8, 0xC9, 0xCA, 0xD2,
    0xD3, 0xD4, 0xD5, 0xD6, 0xD7, 0xD8, 0xD9, 0xDA,
    0xE2, 0xE3, 0xE4, 0xE5, 0xE6, 0xE7, 0xE8, 0xE9,
    0xEA, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xF8,
    0xF9, 0xFA,
)

private class JpegEncHuffman(val codes: IntArray, val lengths: IntArray)

private val ENC_DC_LUMA: JpegEncHuffman by lazy { buildEncoderHuffman(STD_DC_LUMA_BITS, STD_DC_LUMA_VALS) }
private val ENC_DC_CHROMA: JpegEncHuffman by lazy { buildEncoderHuffman(STD_DC_CHROMA_BITS, STD_DC_CHROMA_VALS) }
private val ENC_AC_LUMA: JpegEncHuffman by lazy { buildEncoderHuffman(STD_AC_LUMA_BITS, STD_AC_LUMA_VALS) }
private val ENC_AC_CHROMA: JpegEncHuffman by lazy { buildEncoderHuffman(STD_AC_CHROMA_BITS, STD_AC_CHROMA_VALS) }

private val FDCT_COS_TABLE: DoubleArray = DoubleArray(64) { idx ->
    val u = idx / 8
    val x = idx % 8
    val alpha = if (u == 0) 1.0 / sqrt(2.0) else 1.0
    0.5 * alpha * cos((2 * x + 1) * u * PI / 16.0)
}

private class JpegByteWriter(initialCapacity: Int) {
    private var buf: ByteArray = ByteArray(initialCapacity.coerceAtLeast(1024))
    private var size: Int = 0
    private var bitBuf: Int = 0
    private var bitCount: Int = 0

    fun writeByte(b: Int) {
        if (size == buf.size) buf = buf.copyOf(buf.size * 2)
        buf[size++] = (b and 0xFF).toByte()
    }

    fun writeShort(v: Int) {
        writeByte(v ushr 8)
        writeByte(v)
    }

    fun writeBytes(bytes: ByteArray) {
        ensure(bytes.size)
        bytes.copyInto(buf, size)
        size += bytes.size
    }

    fun writeBits(bits: Int, count: Int) {
        if (count == 0) return
        bitBuf = (bitBuf shl count) or (bits and ((1 shl count) - 1))
        bitCount += count
        while (bitCount >= 8) {
            bitCount -= 8
            val outByte = (bitBuf ushr bitCount) and 0xFF
            writeByte(outByte)
            if (outByte == 0xFF) writeByte(0x00)
        }
    }

    fun flushBits() {
        if (bitCount > 0) {
            val pad = 8 - bitCount
            writeBits((1 shl pad) - 1, pad)
        }
    }

    fun toByteArray(): ByteArray = if (size == buf.size) buf else buf.copyOf(size)

    private fun ensure(extra: Int) {
        val needed = size + extra
        if (needed <= buf.size) return
        var next = buf.size
        while (next < needed) next *= 2
        buf = buf.copyOf(next)
    }
}

internal fun encodeJpegPureKotlin(image: RgbaImage, quality: Int): ByteArray {
    val width = image.width
    val height = image.height
    val lumaQt = scaleQuantTable(BASE_LUMA_QT, quality)
    val chromaQt = scaleQuantTable(BASE_CHROMA_QT, quality)

    val writer = JpegByteWriter(maxOf(4096, width * height / 2))
    writeJpegHeaders(writer, width, height, lumaQt, chromaQt)

    val rgba = image.rgba
    val yBlock = DoubleArray(64)
    val cbBlock = DoubleArray(64)
    val crBlock = DoubleArray(64)
    val tmp = DoubleArray(64)
    val dctOut = IntArray(64)
    var prevY = 0
    var prevCb = 0
    var prevCr = 0

    // 4:2:0 MCU loop (16x16 pixels per MCU: 4 Y blocks, 1 Cb block, 1 Cr block).
    var mcuY = 0
    while (mcuY < height) {
        var mcuX = 0
        while (mcuX < width) {
            for (subY in 0 until 2) {
                for (subX in 0 until 2) {
                    fillLumaBlock(rgba, width, height, mcuX + subX * 8, mcuY + subY * 8, yBlock)
                    fdctAndQuantize(yBlock, tmp, lumaQt, dctOut)
                    prevY = encodeBlock(writer, dctOut, prevY, ENC_DC_LUMA, ENC_AC_LUMA)
                }
            }
            fillChromaBlocks420(rgba, width, height, mcuX, mcuY, cbBlock, crBlock)
            fdctAndQuantize(cbBlock, tmp, chromaQt, dctOut)
            prevCb = encodeBlock(writer, dctOut, prevCb, ENC_DC_CHROMA, ENC_AC_CHROMA)
            fdctAndQuantize(crBlock, tmp, chromaQt, dctOut)
            prevCr = encodeBlock(writer, dctOut, prevCr, ENC_DC_CHROMA, ENC_AC_CHROMA)
            mcuX += 16
        }
        mcuY += 16
    }

    writer.flushBits()
    writer.writeByte(0xFF)
    writer.writeByte(0xD9) // EOI
    return writer.toByteArray()
}

private fun writeJpegHeaders(
    writer: JpegByteWriter,
    width: Int,
    height: Int,
    lumaQt: IntArray,
    chromaQt: IntArray,
) {
    // SOI
    writer.writeByte(0xFF)
    writer.writeByte(0xD8)

    // APP0 JFIF 1.01
    writer.writeByte(0xFF)
    writer.writeByte(0xE0)
    writer.writeShort(16)
    writer.writeBytes(byteArrayOf('J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0))
    writer.writeByte(1)
    writer.writeByte(1)
    writer.writeByte(0)
    writer.writeShort(1)
    writer.writeShort(1)
    writer.writeByte(0)
    writer.writeByte(0)

    // DQT (Y = 0, Cb/Cr = 1)
    writeDqtMarker(writer, 0, lumaQt)
    writeDqtMarker(writer, 1, chromaQt)

    // SOF0 (Baseline DCT, 3 components, 4:2:0)
    writer.writeByte(0xFF)
    writer.writeByte(0xC0)
    writer.writeShort(17)
    writer.writeByte(8)
    writer.writeShort(height)
    writer.writeShort(width)
    writer.writeByte(3)
    // Y: id=1, 2x2, qt=0
    writer.writeByte(1)
    writer.writeByte(0x22)
    writer.writeByte(0)
    // Cb: id=2, 1x1, qt=1
    writer.writeByte(2)
    writer.writeByte(0x11)
    writer.writeByte(1)
    // Cr: id=3, 1x1, qt=1
    writer.writeByte(3)
    writer.writeByte(0x11)
    writer.writeByte(1)

    // DHT
    writeDhtMarker(writer, 0x00, STD_DC_LUMA_BITS, STD_DC_LUMA_VALS)
    writeDhtMarker(writer, 0x10, STD_AC_LUMA_BITS, STD_AC_LUMA_VALS)
    writeDhtMarker(writer, 0x01, STD_DC_CHROMA_BITS, STD_DC_CHROMA_VALS)
    writeDhtMarker(writer, 0x11, STD_AC_CHROMA_BITS, STD_AC_CHROMA_VALS)

    // SOS
    writer.writeByte(0xFF)
    writer.writeByte(0xDA)
    writer.writeShort(12)
    writer.writeByte(3)
    writer.writeByte(1)
    writer.writeByte(0x00)
    writer.writeByte(2)
    writer.writeByte(0x11)
    writer.writeByte(3)
    writer.writeByte(0x11)
    writer.writeByte(0)
    writer.writeByte(63)
    writer.writeByte(0)
}

private fun writeDqtMarker(writer: JpegByteWriter, tableId: Int, qt: IntArray) {
    writer.writeByte(0xFF)
    writer.writeByte(0xDB)
    writer.writeShort(67)
    writer.writeByte(tableId)
    for (i in 0 until 64) {
        writer.writeByte(qt[JPEG_ZIGZAG_TO_NATURAL[i]])
    }
}

private fun writeDhtMarker(writer: JpegByteWriter, tableInfo: Int, bits: IntArray, vals: IntArray) {
    writer.writeByte(0xFF)
    writer.writeByte(0xC4)
    writer.writeShort(19 + vals.size)
    writer.writeByte(tableInfo)
    for (b in bits) writer.writeByte(b)
    for (v in vals) writer.writeByte(v)
}

private fun fillLumaBlock(
    rgba: ByteArray,
    width: Int,
    height: Int,
    startX: Int,
    startY: Int,
    outY: DoubleArray,
) {
    for (by in 0 until 8) {
        val py = min(startY + by, height - 1)
        val rowOff = py * width * 4
        val dstOff = by * 8
        for (bx in 0 until 8) {
            val px = min(startX + bx, width - 1)
            val idx = rowOff + px * 4
            val a = (rgba[idx + 3].toInt() and 0xFF) / 255.0
            val r = (rgba[idx].toInt() and 0xFF) * a
            val g = (rgba[idx + 1].toInt() and 0xFF) * a
            val b = (rgba[idx + 2].toInt() and 0xFF) * a
            outY[dstOff + bx] = 0.299 * r + 0.587 * g + 0.114 * b - 128.0
        }
    }
}

private fun fillChromaBlocks420(
    rgba: ByteArray,
    width: Int,
    height: Int,
    mcuX: Int,
    mcuY: Int,
    outCb: DoubleArray,
    outCr: DoubleArray,
) {
    for (cy in 0 until 8) {
        val py0 = min(mcuY + cy * 2, height - 1)
        val py1 = min(mcuY + cy * 2 + 1, height - 1)
        val row0 = py0 * width * 4
        val row1 = py1 * width * 4
        val dstOff = cy * 8
        for (cx in 0 until 8) {
            val px0 = min(mcuX + cx * 2, width - 1)
            val px1 = min(mcuX + cx * 2 + 1, width - 1)
            val i00 = row0 + px0 * 4
            val i10 = row0 + px1 * 4
            val i01 = row1 + px0 * 4
            val i11 = row1 + px1 * 4

            val a00 = (rgba[i00 + 3].toInt() and 0xFF) / 255.0
            val a10 = (rgba[i10 + 3].toInt() and 0xFF) / 255.0
            val a01 = (rgba[i01 + 3].toInt() and 0xFF) / 255.0
            val a11 = (rgba[i11 + 3].toInt() and 0xFF) / 255.0

            val r = ((rgba[i00].toInt() and 0xFF) * a00 +
                (rgba[i10].toInt() and 0xFF) * a10 +
                (rgba[i01].toInt() and 0xFF) * a01 +
                (rgba[i11].toInt() and 0xFF) * a11) * 0.25
            val g = ((rgba[i00 + 1].toInt() and 0xFF) * a00 +
                (rgba[i10 + 1].toInt() and 0xFF) * a10 +
                (rgba[i01 + 1].toInt() and 0xFF) * a01 +
                (rgba[i11 + 1].toInt() and 0xFF) * a11) * 0.25
            val b = ((rgba[i00 + 2].toInt() and 0xFF) * a00 +
                (rgba[i10 + 2].toInt() and 0xFF) * a10 +
                (rgba[i01 + 2].toInt() and 0xFF) * a01 +
                (rgba[i11 + 2].toInt() and 0xFF) * a11) * 0.25

            outCb[dstOff + cx] = -0.168736 * r - 0.331264 * g + 0.5 * b
            outCr[dstOff + cx] = 0.5 * r - 0.418688 * g - 0.081312 * b
        }
    }
}

private fun fdctAndQuantize(
    input: DoubleArray,
    tmp: DoubleArray,
    qt: IntArray,
    outZigzag: IntArray,
) {
    for (row in 0 until 8) {
        val rOff = row * 8
        for (u in 0 until 8) {
            val cOff = u * 8
            var sum = 0.0
            for (x in 0 until 8) {
                sum += input[rOff + x] * FDCT_COS_TABLE[cOff + x]
            }
            tmp[rOff + u] = sum
        }
    }
    for (i in 0 until 64) {
        val naturalIdx = JPEG_ZIGZAG_TO_NATURAL[i]
        val v = naturalIdx / 8
        val u = naturalIdx % 8
        val cOff = v * 8
        var sum = 0.0
        for (y in 0 until 8) {
            sum += tmp[y * 8 + u] * FDCT_COS_TABLE[cOff + y]
        }
        outZigzag[i] = (sum / qt[naturalIdx].toDouble()).roundToInt().coerceIn(-1023, 1023)
    }
}

private fun encodeBlock(
    writer: JpegByteWriter,
    zigzag: IntArray,
    prevDc: Int,
    dcHuff: JpegEncHuffman,
    acHuff: JpegEncHuffman,
): Int {
    val dc = zigzag[0]
    val diff = dc - prevDc
    if (diff == 0) {
        writer.writeBits(dcHuff.codes[0], dcHuff.lengths[0])
    } else {
        val cat = jpegBitCategory(diff)
        writer.writeBits(dcHuff.codes[cat], dcHuff.lengths[cat])
        val bits = if (diff > 0) diff else diff + ((1 shl cat) - 1)
        writer.writeBits(bits, cat)
    }

    var lastNonZero = 63
    while (lastNonZero > 0 && zigzag[lastNonZero] == 0) lastNonZero--

    var zeroRun = 0
    for (k in 1..lastNonZero) {
        val v = zigzag[k]
        if (v == 0) {
            zeroRun++
            if (zeroRun == 16) {
                writer.writeBits(acHuff.codes[0xF0], acHuff.lengths[0xF0])
                zeroRun = 0
            }
        } else {
            val cat = jpegBitCategory(v)
            val sym = (zeroRun shl 4) or cat
            writer.writeBits(acHuff.codes[sym], acHuff.lengths[sym])
            val bits = if (v > 0) v else v + ((1 shl cat) - 1)
            writer.writeBits(bits, cat)
            zeroRun = 0
        }
    }
    if (lastNonZero < 63) {
        writer.writeBits(acHuff.codes[0x00], acHuff.lengths[0x00])
    }
    return dc
}

private fun jpegBitCategory(value: Int): Int {
    var v = abs(value)
    var bits = 0
    while (v > 0) {
        bits++
        v = v ushr 1
    }
    return bits
}

private fun scaleQuantTable(base: IntArray, quality: Int): IntArray {
    val q = quality.coerceIn(1, 100)
    val scale = if (q < 50) 5000 / q else 200 - q * 2
    return IntArray(64) { i ->
        ((base[i] * scale + 50) / 100).coerceIn(1, 255)
    }
}

private fun buildEncoderHuffman(bits: IntArray, vals: IntArray): JpegEncHuffman {
    val codes = IntArray(256)
    val lengths = IntArray(256)
    var code = 0
    var idx = 0
    for (len in 1..16) {
        val count = bits[len - 1]
        for (j in 0 until count) {
            val sym = vals[idx++]
            codes[sym] = code
            lengths[sym] = len
            code++
        }
        code = code shl 1
    }
    return JpegEncHuffman(codes, lengths)
}

package dev.brahmkshatriya.echo.host

import kotlin.math.abs

private val PNG_SIGNATURE: ByteArray = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
)
private val ADAM7_X_START: IntArray = intArrayOf(0, 4, 0, 2, 0, 1, 0)
private val ADAM7_X_STEP: IntArray = intArrayOf(8, 8, 4, 4, 2, 2, 1)
private val ADAM7_Y_START: IntArray = intArrayOf(0, 0, 4, 0, 2, 0, 1)
private val ADAM7_Y_STEP: IntArray = intArrayOf(8, 8, 8, 4, 4, 2, 2)

private class PngHeader(
    val width: Int,
    val height: Int,
    val bitDepth: Int,
    val colorType: Int,
    val interlace: Int,
) {
    val channels: Int
        get() = when (colorType) {
            0 -> 1
            2 -> 3
            3 -> 1
            4 -> 2
            6 -> 4
            else -> 0
        }
}

private class PngChunks(
    val header: PngHeader,
    val palette: ByteArray?,
    val trns: ByteArray?,
    val idat: ByteArray,
)

internal fun isPngSignature(bytes: ByteArray): Boolean {
    if (bytes.size < PNG_SIGNATURE.size) return false
    for (i in PNG_SIGNATURE.indices) {
        if (bytes[i] != PNG_SIGNATURE[i]) return false
    }
    return true
}

internal fun decodePngPureKotlin(bytes: ByteArray): RgbaImage? {
    if (!isPngSignature(bytes)) return null
    val chunks = parsePngChunks(bytes) ?: return null
    val header = chunks.header
    validateImageDimensions(header.width, header.height)
    val expectedRawBytes = expectedPngInflatedSize(header)
    if (expectedRawBytes <= 0L || expectedRawBytes > MAX_IMAGE_PIXELS * 8L + header.height.toLong() * 8L) {
        invalidImageError("PNG image exceeds host decoding limits")
    }
    val inflated = inflateZlibStream(chunks.idat, expectedRawBytes)
    val rgba = ByteArray(header.width * header.height * 4)
    if (header.interlace == 0) {
        decodePngPass(
            inflated = inflated,
            inflatedOffset = 0,
            header = header,
            palette = chunks.palette,
            trns = chunks.trns,
            passWidth = header.width,
            passHeight = header.height,
            xStart = 0,
            xStep = 1,
            yStart = 0,
            yStep = 1,
            outRgba = rgba,
        )
    } else {
        decodePngAdam7(inflated, header, chunks.palette, chunks.trns, rgba)
    }
    return RgbaImage(header.width, header.height, rgba)
}

internal fun encodePngPureKotlin(image: RgbaImage): ByteArray {
    val width = image.width
    val height = image.height
    val rowBytes = width * 4
    val filtered = ByteArray(height * (rowBytes + 1))
    val rgba = image.rgba
    for (y in 0 until height) {
        val srcRow = y * rowBytes
        val dstRow = y * (rowBytes + 1)
        filtered[dstRow] = 1 // Sub filter
        for (x in 0 until rowBytes) {
            val cur = rgba[srcRow + x].toInt() and 0xFF
            val left = if (x >= 4) rgba[srcRow + x - 4].toInt() and 0xFF else 0
            filtered[dstRow + 1 + x] = ((cur - left) and 0xFF).toByte()
        }
    }
    val compressed = deflateZlibPlatform(filtered)
    val ihdr = ByteArray(13)
    writeBeInt(ihdr, 0, width)
    writeBeInt(ihdr, 4, height)
    ihdr[8] = 8 // bit depth
    ihdr[9] = 6 // RGBA
    ihdr[10] = 0
    ihdr[11] = 0
    ihdr[12] = 0

    val out = ByteArray(8 + (12 + ihdr.size) + (12 + compressed.size) + 12)
    PNG_SIGNATURE.copyInto(out, 0)
    var pos = 8
    pos = writePngChunk(out, pos, "IHDR", ihdr)
    pos = writePngChunk(out, pos, "IDAT", compressed)
    writePngChunk(out, pos, "IEND", ByteArray(0))
    return out
}

internal fun isBmpSignature(bytes: ByteArray): Boolean =
    bytes.size >= 54 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()

internal fun decodeBmpPureKotlin(bytes: ByteArray): RgbaImage? {
    if (!isBmpSignature(bytes)) return null
    val pixelOffset = readLeInt(bytes, 10)
    val dibHeaderSize = readLeInt(bytes, 14)
    if (dibHeaderSize < 40 || pixelOffset < 54 || pixelOffset >= bytes.size) return null
    val width = readLeInt(bytes, 18)
    val rawHeight = readLeInt(bytes, 22)
    val topDown = rawHeight < 0
    val height = abs(rawHeight)
    val planes = readLeShort(bytes, 26)
    val bpp = readLeShort(bytes, 28)
    val compression = readLeInt(bytes, 30)
    if (planes != 1 || (bpp != 24 && bpp != 32) || (compression != 0 && compression != 3)) return null
    validateImageDimensions(width, height)

    val bytesPerPixel = bpp / 8
    val stride = ((width * bytesPerPixel + 3) / 4) * 4
    if (pixelOffset.toLong() + stride.toLong() * height.toLong() > bytes.size.toLong()) return null

    val rgba = ByteArray(width * height * 4)
    for (y in 0 until height) {
        val srcY = if (topDown) y else height - 1 - y
        val srcRow = pixelOffset + srcY * stride
        val dstRow = y * width * 4
        for (x in 0 until width) {
            val s = srcRow + x * bytesPerPixel
            val d = dstRow + x * 4
            rgba[d] = bytes[s + 2]
            rgba[d + 1] = bytes[s + 1]
            rgba[d + 2] = bytes[s]
            rgba[d + 3] = if (bytesPerPixel == 4 && compression == 0) {
                // BMP 32-bit BI_RGB often stores 0x00 in the padding byte; treat 0xFF if all-zero later? Keep alpha when non-zero.
                bytes[s + 3]
            } else {
                0xFF.toByte()
            }
        }
    }
    if (bytesPerPixel == 4 && compression == 0) {
        var anyNonZeroAlpha = false
        var idx = 3
        while (idx < rgba.size) {
            if (rgba[idx] != 0.toByte()) {
                anyNonZeroAlpha = true
                break
            }
            idx += 4
        }
        if (!anyNonZeroAlpha) {
            idx = 3
            while (idx < rgba.size) {
                rgba[idx] = 0xFF.toByte()
                idx += 4
            }
        }
    }
    return RgbaImage(width, height, rgba)
}

private fun parsePngChunks(bytes: ByteArray): PngChunks? {
    var pos = 8
    var header: PngHeader? = null
    var palette: ByteArray? = null
    var trns: ByteArray? = null
    val idatParts = mutableListOf<ByteArray>()
    var idatTotal = 0L

    while (pos + 12 <= bytes.size) {
        val chunkLen = readBeInt(bytes, pos)
        if (chunkLen < 0 || pos.toLong() + 12L + chunkLen.toLong() > bytes.size.toLong()) return null
        val type = readAscii4(bytes, pos + 4)
        val dataStart = pos + 8
        val dataEnd = dataStart + chunkLen
        when (type) {
            "IHDR" -> {
                if (chunkLen != 13 || header != null) return null
                header = parsePngHeader(bytes, dataStart) ?: return null
            }
            "PLTE" -> {
                if (chunkLen == 0 || chunkLen % 3 != 0 || chunkLen > 768) return null
                palette = bytes.copyOfRange(dataStart, dataEnd)
            }
            "tRNS" -> {
                trns = bytes.copyOfRange(dataStart, dataEnd)
            }
            "IDAT" -> {
                if (chunkLen > 0) {
                    idatTotal += chunkLen.toLong()
                    if (idatTotal > MAX_IMAGE_INPUT_BYTES.toLong()) {
                        invalidImageError("PNG IDAT payload exceeds host limit")
                    }
                    idatParts += bytes.copyOfRange(dataStart, dataEnd)
                }
            }
            "IEND" -> break
        }
        pos = dataEnd + 4
    }
    val parsedHeader = header ?: return null
    if (idatTotal <= 0L) return null
    if (parsedHeader.colorType == 3 && palette == null) return null
    val mergedIdat = ByteArray(idatTotal.toInt())
    var writePos = 0
    for (part in idatParts) {
        part.copyInto(mergedIdat, writePos)
        writePos += part.size
    }
    return PngChunks(parsedHeader, palette, trns, mergedIdat)
}

private fun parsePngHeader(bytes: ByteArray, offset: Int): PngHeader? {
    val width = readBeInt(bytes, offset)
    val height = readBeInt(bytes, offset + 4)
    val bitDepth = bytes[offset + 8].toInt() and 0xFF
    val colorType = bytes[offset + 9].toInt() and 0xFF
    val compression = bytes[offset + 10].toInt() and 0xFF
    val filter = bytes[offset + 11].toInt() and 0xFF
    val interlace = bytes[offset + 12].toInt() and 0xFF
    if (compression != 0 || filter != 0 || (interlace != 0 && interlace != 1)) return null
    val validDepth = when (colorType) {
        0 -> bitDepth == 1 || bitDepth == 2 || bitDepth == 4 || bitDepth == 8 || bitDepth == 16
        2, 4, 6 -> bitDepth == 8 || bitDepth == 16
        3 -> bitDepth == 1 || bitDepth == 2 || bitDepth == 4 || bitDepth == 8
        else -> false
    }
    if (!validDepth) return null
    return PngHeader(width, height, bitDepth, colorType, interlace)
}

private fun expectedPngInflatedSize(header: PngHeader): Long {
    val bitsPerPixel = header.channels.toLong() * header.bitDepth.toLong()
    if (header.interlace == 0) {
        val rowBytes = (header.width.toLong() * bitsPerPixel + 7L) / 8L
        return (rowBytes + 1L) * header.height.toLong()
    }
    var total = 0L
    for (pass in 0 until 7) {
        val pw = (header.width - ADAM7_X_START[pass] + ADAM7_X_STEP[pass] - 1) / ADAM7_X_STEP[pass]
        val ph = (header.height - ADAM7_Y_START[pass] + ADAM7_Y_STEP[pass] - 1) / ADAM7_Y_STEP[pass]
        if (pw > 0 && ph > 0) {
            val rowBytes = (pw.toLong() * bitsPerPixel + 7L) / 8L
            total += (rowBytes + 1L) * ph.toLong()
        }
    }
    return total
}

private fun inflateZlibStream(zlib: ByteArray, expectedBytes: Long): ByteArray {
    if (zlib.size < 6) invalidImageError("Truncated PNG zlib stream")
    val cmf = zlib[0].toInt() and 0xFF
    val flg = zlib[1].toInt() and 0xFF
    if ((cmf and 0x0F) != 8 || ((cmf shl 8) or flg) % 31 != 0 || (flg and 0x20) != 0) {
        invalidImageError("Invalid PNG zlib header")
    }
    val rawEnd = (zlib.size - 4).coerceAtLeast(3)
    return try {
        inflateRawDeflatePlatform(
            src = zlib,
            start = 2,
            end = rawEnd,
            expectedSize = expectedBytes,
            maxBytes = expectedBytes + 1024L,
        )
    } catch (t: IllegalArgumentException) {
        invalidImageError("Corrupt PNG image data: ${t.message}")
    }
}

private fun decodePngAdam7(
    inflated: ByteArray,
    header: PngHeader,
    palette: ByteArray?,
    trns: ByteArray?,
    outRgba: ByteArray,
) {
    var offset = 0
    for (pass in 0 until 7) {
        val pw = (header.width - ADAM7_X_START[pass] + ADAM7_X_STEP[pass] - 1) / ADAM7_X_STEP[pass]
        val ph = (header.height - ADAM7_Y_START[pass] + ADAM7_Y_STEP[pass] - 1) / ADAM7_Y_STEP[pass]
        if (pw <= 0 || ph <= 0) continue
        offset = decodePngPass(
            inflated = inflated,
            inflatedOffset = offset,
            header = header,
            palette = palette,
            trns = trns,
            passWidth = pw,
            passHeight = ph,
            xStart = ADAM7_X_START[pass],
            xStep = ADAM7_X_STEP[pass],
            yStart = ADAM7_Y_START[pass],
            yStep = ADAM7_Y_STEP[pass],
            outRgba = outRgba,
        )
    }
}

private fun decodePngPass(
    inflated: ByteArray,
    inflatedOffset: Int,
    header: PngHeader,
    palette: ByteArray?,
    trns: ByteArray?,
    passWidth: Int,
    passHeight: Int,
    xStart: Int,
    xStep: Int,
    yStart: Int,
    yStep: Int,
    outRgba: ByteArray,
): Int {
    val rowBytes = ((passWidth.toLong() * header.channels * header.bitDepth + 7L) / 8L).toInt()
    val bpp = maxOf(1, (header.channels * header.bitDepth + 7) / 8)
    val needed = inflatedOffset.toLong() + (rowBytes.toLong() + 1L) * passHeight.toLong()
    if (needed > inflated.size.toLong()) invalidImageError("Truncated PNG scanline data")

    var prev = ByteArray(rowBytes)
    var cur = ByteArray(rowBytes)
    var pos = inflatedOffset
    for (py in 0 until passHeight) {
        val filterType = inflated[pos++].toInt() and 0xFF
        unfilterPngRow(filterType, inflated, pos, prev, cur, rowBytes, bpp)
        pos += rowBytes
        val dstY = yStart + py * yStep
        expandPngScanline(cur, header, palette, trns, passWidth, dstY, xStart, xStep, outRgba)
        val tmp = prev
        prev = cur
        cur = tmp
    }
    return pos
}

private fun unfilterPngRow(
    filterType: Int,
    src: ByteArray,
    srcOffset: Int,
    prev: ByteArray,
    dst: ByteArray,
    rowBytes: Int,
    bpp: Int,
) {
    when (filterType) {
        0 -> src.copyInto(dst, 0, srcOffset, srcOffset + rowBytes)
        1 -> for (i in 0 until rowBytes) {
            val left = if (i >= bpp) dst[i - bpp].toInt() and 0xFF else 0
            dst[i] = (((src[srcOffset + i].toInt() and 0xFF) + left) and 0xFF).toByte()
        }
        2 -> for (i in 0 until rowBytes) {
            val up = prev[i].toInt() and 0xFF
            dst[i] = (((src[srcOffset + i].toInt() and 0xFF) + up) and 0xFF).toByte()
        }
        3 -> for (i in 0 until rowBytes) {
            val left = if (i >= bpp) dst[i - bpp].toInt() and 0xFF else 0
            val up = prev[i].toInt() and 0xFF
            dst[i] = (((src[srcOffset + i].toInt() and 0xFF) + ((left + up) ushr 1)) and 0xFF).toByte()
        }
        4 -> for (i in 0 until rowBytes) {
            val a = if (i >= bpp) dst[i - bpp].toInt() and 0xFF else 0
            val b = prev[i].toInt() and 0xFF
            val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
            dst[i] = (((src[srcOffset + i].toInt() and 0xFF) + paethPredictor(a, b, c)) and 0xFF).toByte()
        }
        else -> invalidImageError("Unsupported PNG filter type: $filterType")
    }
}

private fun paethPredictor(a: Int, b: Int, c: Int): Int {
    val p = a + b - c
    val pa = abs(p - a)
    val pb = abs(p - b)
    val pc = abs(p - c)
    return when {
        pa <= pb && pa <= pc -> a
        pb <= pc -> b
        else -> c
    }
}

private fun expandPngScanline(
    row: ByteArray,
    header: PngHeader,
    palette: ByteArray?,
    trns: ByteArray?,
    passWidth: Int,
    dstY: Int,
    xStart: Int,
    xStep: Int,
    outRgba: ByteArray,
) {
    val depth = header.bitDepth
    val dstRowBase = dstY * header.width * 4
    when (header.colorType) {
        0 -> expandPngGray(row, depth, trns, passWidth, dstRowBase, xStart, xStep, outRgba)
        2 -> expandPngRgb(row, depth, trns, passWidth, dstRowBase, xStart, xStep, outRgba)
        3 -> expandPngPalette(row, depth, palette!!, trns, passWidth, dstRowBase, xStart, xStep, outRgba)
        4 -> expandPngGrayAlpha(row, depth, passWidth, dstRowBase, xStart, xStep, outRgba)
        6 -> expandPngRgba(row, depth, passWidth, dstRowBase, xStart, xStep, outRgba)
    }
}

private fun expandPngGray(
    row: ByteArray,
    depth: Int,
    trns: ByteArray?,
    passWidth: Int,
    dstRowBase: Int,
    xStart: Int,
    xStep: Int,
    outRgba: ByteArray,
) {
    val hasTrns = trns != null && trns.size >= 2
    val trnsKey = if (hasTrns) ((trns[0].toInt() and 0xFF) shl 8) or (trns[1].toInt() and 0xFF) else -1
    val maxVal = if (depth < 8) (1 shl depth) - 1 else 255
    for (px in 0 until passWidth) {
        val rawSample = readPngSample(row, px, depth)
        val g8 = when (depth) {
            16 -> rawSample ushr 8
            8 -> rawSample
            else -> (rawSample * 255 + maxVal / 2) / maxVal
        }
        val a = if (hasTrns && rawSample == trnsKey) 0 else 255
        writeRgbaPixel(outRgba, dstRowBase + (xStart + px * xStep) * 4, g8, g8, g8, a)
    }
}

private fun expandPngRgb(
    row: ByteArray,
    depth: Int,
    trns: ByteArray?,
    passWidth: Int,
    dstRowBase: Int,
    xStart: Int,
    xStep: Int,
    outRgba: ByteArray,
) {
    val hasTrns = trns != null && trns.size >= 6
    val tr = if (hasTrns) ((trns[0].toInt() and 0xFF) shl 8) or (trns[1].toInt() and 0xFF) else -1
    val tg = if (hasTrns) ((trns[2].toInt() and 0xFF) shl 8) or (trns[3].toInt() and 0xFF) else -1
    val tb = if (hasTrns) ((trns[4].toInt() and 0xFF) shl 8) or (trns[5].toInt() and 0xFF) else -1
    val is16 = depth == 16
    for (px in 0 until passWidth) {
        val base = px * if (is16) 6 else 3
        val rawR = if (is16) ((row[base].toInt() and 0xFF) shl 8) or (row[base + 1].toInt() and 0xFF) else row[base].toInt() and 0xFF
        val rawG = if (is16) ((row[base + 2].toInt() and 0xFF) shl 8) or (row[base + 3].toInt() and 0xFF) else row[base + 1].toInt() and 0xFF
        val rawB = if (is16) ((row[base + 4].toInt() and 0xFF) shl 8) or (row[base + 5].toInt() and 0xFF) else row[base + 2].toInt() and 0xFF
        val a = if (hasTrns && rawR == tr && rawG == tg && rawB == tb) 0 else 255
        val r8 = if (is16) rawR ushr 8 else rawR
        val g8 = if (is16) rawG ushr 8 else rawG
        val b8 = if (is16) rawB ushr 8 else rawB
        writeRgbaPixel(outRgba, dstRowBase + (xStart + px * xStep) * 4, r8, g8, b8, a)
    }
}

private fun expandPngPalette(
    row: ByteArray,
    depth: Int,
    palette: ByteArray,
    trns: ByteArray?,
    passWidth: Int,
    dstRowBase: Int,
    xStart: Int,
    xStep: Int,
    outRgba: ByteArray,
) {
    val paletteCount = palette.size / 3
    for (px in 0 until passWidth) {
        val idx = readPngSample(row, px, depth)
        val clamped = idx.coerceIn(0, paletteCount - 1)
        val pOff = clamped * 3
        val r = palette[pOff].toInt() and 0xFF
        val g = palette[pOff + 1].toInt() and 0xFF
        val b = palette[pOff + 2].toInt() and 0xFF
        val a = if (trns != null && idx < trns.size) trns[idx].toInt() and 0xFF else 255
        writeRgbaPixel(outRgba, dstRowBase + (xStart + px * xStep) * 4, r, g, b, a)
    }
}

private fun expandPngGrayAlpha(
    row: ByteArray,
    depth: Int,
    passWidth: Int,
    dstRowBase: Int,
    xStart: Int,
    xStep: Int,
    outRgba: ByteArray,
) {
    val is16 = depth == 16
    for (px in 0 until passWidth) {
        val base = px * if (is16) 4 else 2
        val g = row[base].toInt() and 0xFF
        val a = row[base + if (is16) 2 else 1].toInt() and 0xFF
        writeRgbaPixel(outRgba, dstRowBase + (xStart + px * xStep) * 4, g, g, g, a)
    }
}

private fun expandPngRgba(
    row: ByteArray,
    depth: Int,
    passWidth: Int,
    dstRowBase: Int,
    xStart: Int,
    xStep: Int,
    outRgba: ByteArray,
) {
    val is16 = depth == 16
    for (px in 0 until passWidth) {
        val base = px * if (is16) 8 else 4
        val r = row[base].toInt() and 0xFF
        val g = row[base + if (is16) 2 else 1].toInt() and 0xFF
        val b = row[base + if (is16) 4 else 2].toInt() and 0xFF
        val a = row[base + if (is16) 6 else 3].toInt() and 0xFF
        writeRgbaPixel(outRgba, dstRowBase + (xStart + px * xStep) * 4, r, g, b, a)
    }
}

private fun readPngSample(row: ByteArray, index: Int, depth: Int): Int = when (depth) {
    8 -> row[index].toInt() and 0xFF
    16 -> ((row[index * 2].toInt() and 0xFF) shl 8) or (row[index * 2 + 1].toInt() and 0xFF)
    else -> {
        val bitPos = index * depth
        val byteVal = row[bitPos ushr 3].toInt() and 0xFF
        val shift = 8 - depth - (bitPos and 7)
        (byteVal ushr shift) and ((1 shl depth) - 1)
    }
}

private fun writeRgbaPixel(out: ByteArray, idx: Int, r: Int, g: Int, b: Int, a: Int) {
    out[idx] = r.toByte()
    out[idx + 1] = g.toByte()
    out[idx + 2] = b.toByte()
    out[idx + 3] = a.toByte()
}

private fun writePngChunk(out: ByteArray, start: Int, type: String, payload: ByteArray): Int {
    writeBeInt(out, start, payload.size)
    out[start + 4] = type[0].code.toByte()
    out[start + 5] = type[1].code.toByte()
    out[start + 6] = type[2].code.toByte()
    out[start + 7] = type[3].code.toByte()
    if (payload.isNotEmpty()) {
        payload.copyInto(out, start + 8)
    }
    val crcInput = out.copyOfRange(start + 4, start + 8 + payload.size)
    writeBeInt(out, start + 8 + payload.size, crc32Platform(crcInput).toInt())
    return start + 12 + payload.size
}

private fun readBeInt(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)

private fun writeBeInt(bytes: ByteArray, offset: Int, value: Int) {
    bytes[offset] = ((value ushr 24) and 0xFF).toByte()
    bytes[offset + 1] = ((value ushr 16) and 0xFF).toByte()
    bytes[offset + 2] = ((value ushr 8) and 0xFF).toByte()
    bytes[offset + 3] = (value and 0xFF).toByte()
}

private fun readLeInt(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 3].toInt() and 0xFF) shl 24)

private fun readLeShort(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

private fun readAscii4(bytes: ByteArray, offset: Int): String = charArrayOf(
    (bytes[offset].toInt() and 0xFF).toChar(),
    (bytes[offset + 1].toInt() and 0xFF).toChar(),
    (bytes[offset + 2].toInt() and 0xFF).toChar(),
    (bytes[offset + 3].toInt() and 0xFF).toChar(),
).concatToString()

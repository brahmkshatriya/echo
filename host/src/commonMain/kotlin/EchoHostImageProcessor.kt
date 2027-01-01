package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.ImageFormat
import dev.brahmkshatriya.echo.models.asException
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

internal const val MAX_IMAGE_INPUT_BYTES: Int = 16 * 1024 * 1024
internal const val MAX_IMAGE_DIMENSION: Int = 16_384
internal const val MAX_IMAGE_PIXELS: Long = 33_554_432L

/**
 * Creates the default platform-native [EchoImageProcessor] backed by OS codecs (Android
 * `BitmapFactory`, JVM `ImageIO`, Apple `ImageIO`/`CoreGraphics`, Windows `GDI+`, Web Canvas,
 * and a native pure-Kotlin + zlib codec on Linux).
 */
public expect fun createPlatformImageProcessor(): EchoImageProcessor

internal data class ImageDimensions(
    val width: Int,
    val height: Int,
)

internal class RgbaImage(
    val width: Int,
    val height: Int,
    val rgba: ByteArray,
)

internal fun validateImageInput(bytes: ByteArray) {
    if (bytes.isEmpty()) {
        throw EchoError.Custom("invalid-image", "Image bytes are empty").asException()
    }
    if (bytes.size > MAX_IMAGE_INPUT_BYTES) {
        throw EchoError.Custom(
            code = "image-too-large",
            message = "Image input (${bytes.size} bytes) exceeds maximum limit ($MAX_IMAGE_INPUT_BYTES bytes)",
        ).asException()
    }
}

internal fun validateImageDimensions(width: Int, height: Int) {
    if (width <= 0 || height <= 0) {
        throw EchoError.Custom("invalid-image", "Invalid image dimensions: ${width}x$height").asException()
    }
    if (width > MAX_IMAGE_DIMENSION || height > MAX_IMAGE_DIMENSION || width.toLong() * height.toLong() > MAX_IMAGE_PIXELS) {
        throw EchoError.Custom(
            code = "image-too-large",
            message = "Image dimensions (${width}x$height) exceed host processing limits",
        ).asException()
    }
}

internal fun computeTargetImageDimensions(
    srcWidth: Int,
    srcHeight: Int,
    maxWidth: Int?,
    maxHeight: Int?,
): ImageDimensions {
    validateImageDimensions(srcWidth, srcHeight)
    val scaleW = if (maxWidth != null && srcWidth > maxWidth) maxWidth.toDouble() / srcWidth.toDouble() else 1.0
    val scaleH = if (maxHeight != null && srcHeight > maxHeight) maxHeight.toDouble() / srcHeight.toDouble() else 1.0
    val scale = min(scaleW, scaleH)
    if (scale >= 1.0) return ImageDimensions(srcWidth, srcHeight)
    var dstW = (srcWidth * scale).roundToInt().coerceAtLeast(1)
    var dstH = (srcHeight * scale).roundToInt().coerceAtLeast(1)
    if (maxWidth != null) dstW = min(dstW, maxWidth)
    if (maxHeight != null) dstH = min(dstH, maxHeight)
    return ImageDimensions(dstW, dstH)
}

internal fun invalidImageError(message: String): Nothing =
    throw EchoError.Custom("invalid-image", message).asException()

internal fun unsupportedFormatError(format: ImageFormat, platform: String): Nothing =
    throw EchoError.NotSupported.asException("Encoding ${format.mimeType} is not supported on $platform")

internal fun reencodeWithPureKotlin(
    bytes: ByteArray,
    options: ImageEncodeOptions,
    platformLabel: String = "this host",
    extraDecoder: ((ByteArray) -> RgbaImage?)? = null,
): EncodedImage {
    validateImageInput(bytes)
    val decoded = decodePureKotlinImage(bytes)
        ?: extraDecoder?.invoke(bytes)
        ?: invalidImageError("Unsupported or corrupt image data")
    val target = computeTargetImageDimensions(
        srcWidth = decoded.width,
        srcHeight = decoded.height,
        maxWidth = options.maxWidth,
        maxHeight = options.maxHeight,
    )
    val resized = if (target.width == decoded.width && target.height == decoded.height) {
        decoded
    } else {
        resizeRgbaImage(decoded, target.width, target.height)
    }
    val encodedBytes = when (options.format) {
        ImageFormat.Jpeg -> encodeJpegPureKotlin(resized, options.quality)
        ImageFormat.Png -> encodePngPureKotlin(resized)
        ImageFormat.Webp -> unsupportedFormatError(options.format, platformLabel)
    }
    return EncodedImage(
        bytes = encodedBytes,
        mimeType = options.format.mimeType,
        width = resized.width,
        height = resized.height,
    )
}

internal fun decodePureKotlinImage(bytes: ByteArray): RgbaImage? = when {
    isPngSignature(bytes) -> decodePngPureKotlin(bytes)
    isJpegSignature(bytes) -> decodeJpegPureKotlin(bytes)
    isBmpSignature(bytes) -> decodeBmpPureKotlin(bytes)
    else -> null
}

internal fun resizeRgbaImage(src: RgbaImage, dstWidth: Int, dstHeight: Int): RgbaImage {
    if (src.width == dstWidth && src.height == dstHeight) return src
    return if (dstWidth * 2 <= src.width || dstHeight * 2 <= src.height) {
        resizeRgbaAreaAverage(src, dstWidth, dstHeight)
    } else {
        resizeRgbaBilinear(src, dstWidth, dstHeight)
    }
}

private fun resizeRgbaAreaAverage(src: RgbaImage, dstWidth: Int, dstHeight: Int): RgbaImage {
    val srcW = src.width
    val srcH = src.height
    val srcRgba = src.rgba
    val out = ByteArray(dstWidth * dstHeight * 4)
    val scaleX = srcW.toDouble() / dstWidth.toDouble()
    val scaleY = srcH.toDouble() / dstHeight.toDouble()

    for (dy in 0 until dstHeight) {
        val y0 = dy * scaleY
        val y1 = min((dy + 1) * scaleY, srcH.toDouble())
        val syStart = floor(y0).toInt().coerceIn(0, srcH - 1)
        val syEnd = ceil(y1).toInt().coerceIn(syStart + 1, srcH)
        val dstRowBase = dy * dstWidth * 4
        for (dx in 0 until dstWidth) {
            val x0 = dx * scaleX
            val x1 = min((dx + 1) * scaleX, srcW.toDouble())
            val sxStart = floor(x0).toInt().coerceIn(0, srcW - 1)
            val sxEnd = ceil(x1).toInt().coerceIn(sxStart + 1, srcW)
            var sumR = 0.0
            var sumG = 0.0
            var sumB = 0.0
            var sumA = 0.0
            var totalArea = 0.0
            for (sy in syStart until syEnd) {
                val wy = (min(y1, (sy + 1).toDouble()) - maxOf(y0, sy.toDouble())).coerceAtLeast(0.0)
                if (wy <= 0.0) continue
                val srcRow = sy * srcW * 4
                for (sx in sxStart until sxEnd) {
                    val wx = (min(x1, (sx + 1).toDouble()) - maxOf(x0, sx.toDouble())).coerceAtLeast(0.0)
                    if (wx <= 0.0) continue
                    val area = wx * wy
                    val idx = srcRow + sx * 4
                    val a = (srcRgba[idx + 3].toInt() and 0xFF) / 255.0
                    val wa = area * a
                    sumR += (srcRgba[idx].toInt() and 0xFF) * wa
                    sumG += (srcRgba[idx + 1].toInt() and 0xFF) * wa
                    sumB += (srcRgba[idx + 2].toInt() and 0xFF) * wa
                    sumA += wa
                    totalArea += area
                }
            }
            val dstIdx = dstRowBase + dx * 4
            if (sumA > 1e-6 && totalArea > 0.0) {
                out[dstIdx] = (sumR / sumA).roundToInt().coerceIn(0, 255).toByte()
                out[dstIdx + 1] = (sumG / sumA).roundToInt().coerceIn(0, 255).toByte()
                out[dstIdx + 2] = (sumB / sumA).roundToInt().coerceIn(0, 255).toByte()
                out[dstIdx + 3] = ((sumA / totalArea) * 255.0).roundToInt().coerceIn(0, 255).toByte()
            } else {
                out[dstIdx] = 0
                out[dstIdx + 1] = 0
                out[dstIdx + 2] = 0
                out[dstIdx + 3] = 0
            }
        }
    }
    return RgbaImage(dstWidth, dstHeight, out)
}

private fun resizeRgbaBilinear(src: RgbaImage, dstWidth: Int, dstHeight: Int): RgbaImage {
    val srcW = src.width
    val srcH = src.height
    val srcRgba = src.rgba
    val out = ByteArray(dstWidth * dstHeight * 4)
    val scaleX = srcW.toDouble() / dstWidth.toDouble()
    val scaleY = srcH.toDouble() / dstHeight.toDouble()

    for (dy in 0 until dstHeight) {
        val fy = ((dy + 0.5) * scaleY - 0.5).coerceIn(0.0, (srcH - 1).toDouble())
        val y0 = floor(fy).toInt()
        val y1 = min(y0 + 1, srcH - 1)
        val ty = fy - y0
        val row0 = y0 * srcW * 4
        val row1 = y1 * srcW * 4
        val dstRow = dy * dstWidth * 4
        for (dx in 0 until dstWidth) {
            val fx = ((dx + 0.5) * scaleX - 0.5).coerceIn(0.0, (srcW - 1).toDouble())
            val x0 = floor(fx).toInt()
            val x1 = min(x0 + 1, srcW - 1)
            val tx = fx - x0

            val w00 = (1.0 - tx) * (1.0 - ty)
            val w10 = tx * (1.0 - ty)
            val w01 = (1.0 - tx) * ty
            val w11 = tx * ty

            val i00 = row0 + x0 * 4
            val i10 = row0 + x1 * 4
            val i01 = row1 + x0 * 4
            val i11 = row1 + x1 * 4

            val a00 = (srcRgba[i00 + 3].toInt() and 0xFF) / 255.0
            val a10 = (srcRgba[i10 + 3].toInt() and 0xFF) / 255.0
            val a01 = (srcRgba[i01 + 3].toInt() and 0xFF) / 255.0
            val a11 = (srcRgba[i11 + 3].toInt() and 0xFF) / 255.0

            val wa00 = w00 * a00
            val wa10 = w10 * a10
            val wa01 = w01 * a01
            val wa11 = w11 * a11
            val sumA = wa00 + wa10 + wa01 + wa11

            val dstIdx = dstRow + dx * 4
            if (sumA > 1e-6) {
                val r = (srcRgba[i00].toInt() and 0xFF) * wa00 +
                    (srcRgba[i10].toInt() and 0xFF) * wa10 +
                    (srcRgba[i01].toInt() and 0xFF) * wa01 +
                    (srcRgba[i11].toInt() and 0xFF) * wa11
                val g = (srcRgba[i00 + 1].toInt() and 0xFF) * wa00 +
                    (srcRgba[i10 + 1].toInt() and 0xFF) * wa10 +
                    (srcRgba[i01 + 1].toInt() and 0xFF) * wa01 +
                    (srcRgba[i11 + 1].toInt() and 0xFF) * wa11
                val b = (srcRgba[i00 + 2].toInt() and 0xFF) * wa00 +
                    (srcRgba[i10 + 2].toInt() and 0xFF) * wa10 +
                    (srcRgba[i01 + 2].toInt() and 0xFF) * wa01 +
                    (srcRgba[i11 + 2].toInt() and 0xFF) * wa11
                out[dstIdx] = (r / sumA).roundToInt().coerceIn(0, 255).toByte()
                out[dstIdx + 1] = (g / sumA).roundToInt().coerceIn(0, 255).toByte()
                out[dstIdx + 2] = (b / sumA).roundToInt().coerceIn(0, 255).toByte()
                out[dstIdx + 3] = (sumA * 255.0).roundToInt().coerceIn(0, 255).toByte()
            } else {
                out[dstIdx] = 0
                out[dstIdx + 1] = 0
                out[dstIdx + 2] = 0
                out[dstIdx + 3] = 0
            }
        }
    }
    return RgbaImage(dstWidth, dstHeight, out)
}

internal fun deflateZlibStoredPureKotlin(data: ByteArray): ByteArray {
    val maxBlock = 65_535
    val blockCount = if (data.isEmpty()) 1 else (data.size + maxBlock - 1) / maxBlock
    val out = ByteArray(2 + data.size + blockCount * 5 + 4)
    var pos = 0
    out[pos++] = 0x78.toByte()
    out[pos++] = 0x01.toByte()

    var offset = 0
    for (b in 0 until blockCount) {
        val len = min(maxBlock, data.size - offset)
        val isFinal = b == blockCount - 1
        out[pos++] = if (isFinal) 0x01 else 0x00
        out[pos++] = (len and 0xFF).toByte()
        out[pos++] = ((len ushr 8) and 0xFF).toByte()
        val nlen = len.inv() and 0xFFFF
        out[pos++] = (nlen and 0xFF).toByte()
        out[pos++] = ((nlen ushr 8) and 0xFF).toByte()
        if (len > 0) {
            data.copyInto(out, destinationOffset = pos, startIndex = offset, endIndex = offset + len)
            pos += len
            offset += len
        }
    }

    var s1 = 1L
    var s2 = 0L
    for (byte in data) {
        s1 = (s1 + (byte.toInt() and 0xFF)) % 65_521L
        s2 = (s2 + s1) % 65_521L
    }
    val adler = ((s2 shl 16) or s1).toInt()
    out[pos++] = ((adler ushr 24) and 0xFF).toByte()
    out[pos++] = ((adler ushr 16) and 0xFF).toByte()
    out[pos++] = ((adler ushr 8) and 0xFF).toByte()
    out[pos] = (adler and 0xFF).toByte()
    return out
}

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.ImageFormat
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

public actual fun createPlatformImageProcessor(): EchoImageProcessor = JvmEchoImageProcessor

private object JvmEchoImageProcessor : EchoImageProcessor {
    override suspend fun reencode(
        bytes: ByteArray,
        options: ImageEncodeOptions,
    ): EncodedImage = withContext(Dispatchers.Default) {
        validateImageInput(bytes)
        val decoded = decodeJvmBufferedImage(bytes)
            ?: return@withContext reencodeWithPureKotlin(bytes, options, platformLabel = "JVM")
        val targetDims = computeTargetImageDimensions(
            srcWidth = decoded.width,
            srcHeight = decoded.height,
            maxWidth = options.maxWidth,
            maxHeight = options.maxHeight,
        )
        val dstW = targetDims.width
        val dstH = targetDims.height
        val resized = resizeJvmBufferedImage(decoded, dstW, dstH, opaqueBackground = options.format == ImageFormat.Jpeg)
        val encodedBytes = encodeJvmBufferedImage(resized, options)
        EncodedImage(
            bytes = encodedBytes,
            mimeType = options.format.mimeType,
            width = dstW,
            height = dstH,
        )
    }
}

private fun decodeJvmBufferedImage(bytes: ByteArray): BufferedImage? {
    val iis = ImageIO.createImageInputStream(ByteArrayInputStream(bytes)) ?: return null
    return iis.use { stream ->
        val readers = ImageIO.getImageReaders(stream)
        if (!readers.hasNext()) return null
        val reader = readers.next()
        try {
            reader.input = stream
            val srcW = reader.getWidth(0)
            val srcH = reader.getHeight(0)
            validateImageDimensions(srcW, srcH)
            reader.read(0)
        } finally {
            reader.dispose()
        }
    }
}

private fun resizeJvmBufferedImage(
    source: BufferedImage,
    dstW: Int,
    dstH: Int,
    opaqueBackground: Boolean,
): BufferedImage {
    var current = source
    var curW = source.width
    var curH = source.height

    // Multi-step halving avoids aliasing when downscaling large artwork.
    while (curW / 2 > dstW || curH / 2 > dstH) {
        val nextW = maxOf(dstW, curW / 2)
        val nextH = maxOf(dstH, curH / 2)
        val step = BufferedImage(nextW, nextH, BufferedImage.TYPE_INT_ARGB)
        val g = step.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(current, 0, 0, nextW, nextH, null)
        } finally {
            g.dispose()
        }
        current = step
        curW = nextW
        curH = nextH
    }

    val targetType = if (opaqueBackground) BufferedImage.TYPE_INT_RGB else BufferedImage.TYPE_INT_ARGB
    if (curW == dstW && curH == dstH && current.type == targetType) {
        return current
    }
    val out = BufferedImage(dstW, dstH, targetType)
    val g = out.createGraphics()
    try {
        if (opaqueBackground) {
            g.color = Color.BLACK
            g.fillRect(0, 0, dstW, dstH)
        }
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.drawImage(current, 0, 0, dstW, dstH, null)
    } finally {
        g.dispose()
    }
    return out
}

private fun encodeJvmBufferedImage(image: BufferedImage, options: ImageEncodeOptions): ByteArray {
    val out = ByteArrayOutputStream()
    when (options.format) {
        ImageFormat.Jpeg -> {
            val writers = ImageIO.getImageWritersByFormatName("jpeg")
            if (!writers.hasNext()) unsupportedFormatError(options.format, "JVM")
            val writer = writers.next()
            try {
                val ios = ImageIO.createImageOutputStream(out)
                    ?: invalidImageError("Failed to create JVM JPEG output stream")
                ios.use { stream ->
                    writer.output = stream
                    val param = writer.defaultWriteParam
                    if (param.canWriteCompressed()) {
                        param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                        param.compressionQuality = options.quality / 100f
                    }
                    writer.write(null, IIOImage(image, null, null), param)
                }
            } finally {
                writer.dispose()
            }
        }
        ImageFormat.Png -> {
            if (!ImageIO.write(image, "png", out)) {
                unsupportedFormatError(options.format, "JVM")
            }
        }
        ImageFormat.Webp -> {
            val writers = ImageIO.getImageWritersByMIMEType(ImageFormat.Webp.mimeType)
            if (!writers.hasNext()) unsupportedFormatError(options.format, "JVM")
            val writer = writers.next()
            try {
                val ios = ImageIO.createImageOutputStream(out)
                    ?: invalidImageError("Failed to create JVM WebP output stream")
                ios.use { stream ->
                    writer.output = stream
                    val param = writer.defaultWriteParam
                    if (param.canWriteCompressed()) {
                        param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                        param.compressionQuality = options.quality / 100f
                    }
                    writer.write(null, IIOImage(image, null, null), param)
                }
            } finally {
                writer.dispose()
            }
        }
    }
    return out.toByteArray()
}

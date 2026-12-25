package dev.brahmkshatriya.echo.app.ui.player.artwork

import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.brahmkshatriya.echo.app.platform.computeScaledBitmapSize
import dev.brahmkshatriya.echo.app.platform.toByteArray
import dev.brahmkshatriya.echo.app.ui.components.LIGHT_FLUID_SATURATION
import dev.brahmkshatriya.echo.app.ui.components.vibrantFluidColor
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.roundToInt

private const val FLUID_THUMBNAIL_MAX_SIZE = 64

internal data class FluidArtwork(val dark: ImageBitmap, val light: ImageBitmap)

/** Blur once on the artwork worker and grade the shared result for both themes. */
internal fun prepareFluidArtwork(artwork: ImageBitmap): FluidArtwork {
    val downscaled = readDownscaledArtworkPixels(artwork)
    val width = downscaled.width
    val height = downscaled.height
    val pixels = downscaled.pixels
    var source = FloatArray(pixels.size * 4)
    var target = FloatArray(source.size)
    pixels.forEachIndexed { index, pixel ->
        val alpha = (pixel ushr 24) / 255f
        val offset = index * 4
        source[offset] = ((pixel ushr 16) and 255) * alpha
        source[offset + 1] = ((pixel ushr 8) and 255) * alpha
        source[offset + 2] = (pixel and 255) * alpha
        source[offset + 3] = alpha * 255f
    }
    val radius = (minOf(width, height) * 0.12f).roundToInt().coerceAtLeast(1)
    repeat(3) {
        blurSeparablePass(source, target, width, height, radius, horizontal = true)
        val midSwap = source
        source = target
        target = midSwap
        blurSeparablePass(source, target, width, height, radius, horizontal = false)
        val endSwap = source
        source = target
        target = endSwap
    }

    val pixelCount = width * height
    val darkColors = IntArray(pixelCount)
    val lightColors = IntArray(pixelCount)
    for (pixelIndex in 0 until pixelCount) {
        val offset = pixelIndex * 4
        val alpha = source[offset + 3].coerceIn(0f, 255f)
        if (alpha <= 0f) continue
        val color = Color(
            (source[offset] / alpha).coerceIn(0f, 1f),
            (source[offset + 1] / alpha).coerceIn(0f, 1f),
            (source[offset + 2] / alpha).coerceIn(0f, 1f),
            alpha / 255f,
        )
        val peak = maxOf(color.red, color.green, color.blue)
        // Avoid boosting 8-bit quantization noise inside near-black artwork shadows without
        // penalizing deep blues or reds that have low Rec.709 luma.
        val darkSaturation = 1f + 0.40f * ((peak - 0.04f) / 0.18f).coerceIn(0f, 1f)
        darkColors[pixelIndex] = color.vibrantFluidColor(darkSaturation).toArgb()
        lightColors[pixelIndex] = color.vibrantFluidColor(LIGHT_FLUID_SATURATION, shadowLift = 0.45f).toArgb()
    }
    return FluidArtwork(
        dark = renderColorGridToBitmap(width, height, darkColors),
        light = renderColorGridToBitmap(width, height, lightColors),
    )
}

private class DownscaledPixels(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
)

private fun readDownscaledArtworkPixels(artwork: ImageBitmap): DownscaledPixels {
    val targetSize = computeScaledBitmapSize(artwork.width, artwork.height, FLUID_THUMBNAIL_MAX_SIZE)
    try {
        if (targetSize == null) {
            val pixels = IntArray(artwork.width * artwork.height)
            artwork.readPixels(pixels)
            return DownscaledPixels(artwork.width, artwork.height, pixels)
        }
        val [targetWidth, targetHeight] = targetSize
        val thumbnail = ImageBitmap(targetWidth, targetHeight)
        val paint = Paint().apply { filterQuality = FilterQuality.Medium }
        Canvas(thumbnail).drawImageRect(
            image = artwork,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(artwork.width, artwork.height),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(targetWidth, targetHeight),
            paint = paint,
        )
        val pixels = IntArray(targetWidth * targetHeight)
        thumbnail.readPixels(pixels)
        return DownscaledPixels(targetWidth, targetHeight, pixels)
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        // Fallback for Android hardware bitmaps that reject software Canvas/readPixels access.
        val thumbnail = artwork.toByteArray(-1, FLUID_THUMBNAIL_MAX_SIZE).decodeToImageBitmap()
        val pixels = IntArray(thumbnail.width * thumbnail.height)
        thumbnail.readPixels(pixels)
        return DownscaledPixels(thumbnail.width, thumbnail.height, pixels)
    }
}

private fun blurSeparablePass(
    source: FloatArray,
    target: FloatArray,
    width: Int,
    height: Int,
    radius: Int,
    horizontal: Boolean,
) {
    val length = if (horizontal) width else height
    val lines = if (horizontal) height else width
    val stride = if (horizontal) 4 else width * 4
    val kernelSize = (radius * 2 + 1).toFloat()
    for (line in 0 until lines) {
        val base = if (horizontal) line * width * 4 else line * 4
        blurLineChannels(source, target, base, length, stride, radius, kernelSize)
    }
}

private fun blurLineChannels(
    source: FloatArray,
    target: FloatArray,
    base: Int,
    length: Int,
    stride: Int,
    radius: Int,
    kernelSize: Float,
) {
    for (channel in 0..3) {
        var sum = 0f
        for (tap in -radius..radius) {
            sum += source[base + tap.coerceIn(0, length - 1) * stride + channel]
        }
        for (position in 0 until length) {
            target[base + position * stride + channel] = sum / kernelSize
            val outgoing = (position - radius).coerceIn(0, length - 1)
            val incoming = (position + radius + 1).coerceIn(0, length - 1)
            sum += source[base + incoming * stride + channel] - source[base + outgoing * stride + channel]
        }
    }
}

private fun renderColorGridToBitmap(
    width: Int,
    height: Int,
    argbPixels: IntArray,
): ImageBitmap {
    val bitmap = ImageBitmap(width, height)
    val canvas = Canvas(bitmap)
    if (width < 2 || height < 2 || width * height > Short.MAX_VALUE) {
        val paint = Paint().apply { isAntiAlias = false }
        for (y in 0 until height) {
            for (x in 0 until width) {
                val argb = argbPixels[y * width + x]
                if ((argb ushr 24) == 0) continue
                paint.color = Color(argb)
                canvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, paint)
            }
        }
        return bitmap
    }
    val positions = FloatArray(width * height * 2)
    val xScale = width.toFloat() / (width - 1).toFloat()
    val yScale = height.toFloat() / (height - 1).toFloat()
    var posOffset = 0
    for (y in 0 until height) {
        val py = y * yScale
        for (x in 0 until width) {
            positions[posOffset++] = x * xScale
            positions[posOffset++] = py
        }
    }
    val indices = ShortArray((width - 1) * (height - 1) * 6)
    var idxOffset = 0
    for (y in 0 until height - 1) {
        val rowStart = y * width
        val nextRowStart = rowStart + width
        for (x in 0 until width - 1) {
            val tl = (rowStart + x).toShort()
            val tr = (rowStart + x + 1).toShort()
            val bl = (nextRowStart + x).toShort()
            val br = (nextRowStart + x + 1).toShort()
            indices[idxOffset++] = tl
            indices[idxOffset++] = tr
            indices[idxOffset++] = bl
            indices[idxOffset++] = tr
            indices[idxOffset++] = br
            indices[idxOffset++] = bl
        }
    }
    val vertices = Vertices(
        vertexMode = VertexMode.Triangles,
        positions = positions,
        textureCoordinates = positions,
        colors = argbPixels,
        indices = indices,
    )
    val paint = Paint().apply {
        color = Color.White
        isAntiAlias = false
    }
    canvas.drawVertices(vertices, BlendMode.Modulate, paint)
    return bitmap
}

package dev.brahmkshatriya.echo.app.ui.player.artwork

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import dev.brahmkshatriya.echo.app.platform.toByteArray
import dev.brahmkshatriya.echo.app.ui.components.LightFluidSaturation
import dev.brahmkshatriya.echo.app.ui.components.vibrantFluidColor
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.roundToInt

internal data class FluidArtwork(val dark: ImageBitmap, val light: ImageBitmap)

/** Blur once on the artwork worker and grade the shared result for both themes. */
internal fun prepareFluidArtwork(artwork: ImageBitmap): FluidArtwork {
    // The existing exporter also copies Android hardware bitmaps before software access.
    val thumbnail = artwork.toByteArray(-1, 64).decodeToImageBitmap()
    val width = thumbnail.width
    val height = thumbnail.height
    val pixels = IntArray(width * height)
    thumbnail.readPixels(pixels)
    var source = FloatArray(pixels.size * 4)
    var target = FloatArray(source.size)
    pixels.forEachIndexed { index, pixel ->
        val alpha = (pixel ushr 24) / 255f
        source[index * 4] = ((pixel ushr 16) and 255) * alpha
        source[index * 4 + 1] = ((pixel ushr 8) and 255) * alpha
        source[index * 4 + 2] = (pixel and 255) * alpha
        source[index * 4 + 3] = alpha * 255f
    }
    val radius = (minOf(width, height) * 0.12f).roundToInt().coerceAtLeast(1)
    repeat(3) {
        for (horizontal in listOf(true, false)) {
            val length = if (horizontal) width else height
            val lines = if (horizontal) height else width
            val stride = if (horizontal) 4 else width * 4
            for (line in 0 until lines) {
                val base = if (horizontal) line * width * 4 else line * 4
                for (channel in 0..3) {
                    var sum = 0f
                    for (tap in -radius..radius) sum += source[base + tap.coerceIn(
                        0,
                        length - 1
                    ) * stride + channel]
                    for (position in 0 until length) {
                        target[base + position * stride + channel] = sum / (radius * 2 + 1)
                        val outgoing = (position - radius).coerceIn(0, length - 1)
                        val incoming = (position + radius + 1).coerceIn(0, length - 1)
                        sum += source[base + incoming * stride + channel] - source[base + outgoing * stride + channel]
                    }
                }
            }
            val swap = source
            source = target
            target = swap
        }
    }
    val dark = ImageBitmap(width, height)
    val light = ImageBitmap(width, height)
    val darkCanvas = Canvas(dark)
    val lightCanvas = Canvas(light)
    val paint = Paint().apply { isAntiAlias = false }
    for (y in 0 until height) for (x in 0 until width) {
        val index = (y * width + x) * 4
        val alpha = source[index + 3].coerceIn(0f, 255f)
        if (alpha <= 0f) continue
        val color = Color(
            (source[index] / alpha).coerceIn(0f, 1f),
            (source[index + 1] / alpha).coerceIn(0f, 1f),
            (source[index + 2] / alpha).coerceIn(0f, 1f),
            alpha / 255f,
        )
        paint.color = color.vibrantFluidColor()
        darkCanvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, paint)
        paint.color = color.vibrantFluidColor(LightFluidSaturation, shadowLift = 0.62f)
        lightCanvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, paint)
    }
    return FluidArtwork(dark, light)
}

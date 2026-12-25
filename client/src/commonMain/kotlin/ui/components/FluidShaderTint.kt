package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import kotlin.math.pow

private const val FLUID_TEXT_CONTRAST = 4.6f // Leave a little room for framebuffer quantization.
private const val DARK_FLUID_MAX_LUMINANCE = 0.115f
private const val LIGHT_FLUID_MIN_LUMINANCE = 0.48f

// Keep the same visible grain amplitude as when it was under the 25% surface scrim.
internal const val FLUID_SHADER_GRAIN_INTENSITY = FILM_GRAIN_INTENSITY * 0.75f
internal const val DARK_FLUID_SATURATION = 1.45f
internal const val LIGHT_FLUID_SATURATION = 2.65f

internal data class FluidColorBounds(val darkest: Color, val brightest: Color)
internal data class FluidToneRange(val shadow: Float, val highlight: Float)

internal fun fluidToneRange(text: Color, dark: Boolean): FluidToneRange {
    val textLuminance = text.luminance()
    if (dark) {
        val highlight = ((textLuminance + 0.05f) / FLUID_TEXT_CONTRAST - 0.05f)
            .coerceIn(0f, DARK_FLUID_MAX_LUMINANCE)
        return FluidToneRange(highlight * 0.10f, highlight)
    }
    val afterGrain = ((textLuminance + 0.05f) * FLUID_TEXT_CONTRAST - 0.05f).coerceIn(0f, 1f)
    val encoded = if (afterGrain <= 0.0031308f) afterGrain * 12.92f
    else 1.055f * afterGrain.pow(1f / 2.4f) - 0.055f
    val withGrain = (encoded + 1.414214f * FLUID_SHADER_GRAIN_INTENSITY).coerceAtMost(1f)
    val shadow = maxOf(LIGHT_FLUID_MIN_LUMINANCE, Color(withGrain, withGrain, withGrain).luminance())
    return FluidToneRange(shadow, maxOf(shadow, 0.91f))
}

internal data class FluidColorGrade(val multiplier: Color, val offset: Color) {
    fun apply(color: Color): Color = Color(
        color.red * multiplier.red + offset.red,
        color.green * multiplier.green + offset.green,
        color.blue * multiplier.blue + offset.blue,
    )
}

/** The cached cover is at most 64px. These channel bounds also bound bilinear samples. */
internal fun fluidArtworkBounds(image: ImageBitmap?): FluidColorBounds? {
    if (image == null) return null
    val pixels = IntArray(image.width * image.height)
    image.readPixels(pixels)
    var minR = 255
    var minG = 255
    var minB = 255
    var maxR = 0
    var maxG = 0
    var maxB = 0
    for (pixel in pixels) {
        val r = (pixel ushr 16) and 255
        val g = (pixel ushr 8) and 255
        val b = pixel and 255
        minR = minOf(minR, r)
        minG = minOf(minG, g)
        minB = minOf(minB, b)
        maxR = maxOf(maxR, r)
        maxG = maxOf(maxG, g)
        maxB = maxOf(maxB, b)
    }
    return FluidColorBounds(Color(minR, minG, minB), Color(maxR, maxG, maxB))
}

/** Lift the luma and boost channel separation together, preserving hue at the gamut limit. */
internal fun Color.vibrantFluidColor(
    saturation: Float = DARK_FLUID_SATURATION,
    shadowLift: Float = 0f,
): Color {
    val luma = 0.2126f * red + 0.7152f * green + 0.0722f * blue
    val lifted = luma + (1f - luma) * shadowLift
    fun channelLimit(channel: Float): Float = when {
        channel > luma -> (1f - lifted) / (channel - luma)
        channel < luma -> lifted / (luma - channel)
        else -> saturation
    }

    val gain = minOf(saturation, channelLimit(red), channelLimit(green), channelLimit(blue))
    fun boost(channel: Float) = (lifted + (channel - luma) * gain).coerceIn(0f, 1f)
    return copy(red = boost(red), green = boost(green), blue = boost(blue))
}

internal fun fluidColorGrade(
    bounds: FluidColorBounds?,
    primaryContainer: Color,
    mainColor: Color,
    secondaryColor: Color,
    tertiaryColor: Color,
    text: Color,
    dark: Boolean,
    artworkInfluence: Float = 1f,
): FluidColorGrade {
    val palette = listOf(mainColor, secondaryColor, tertiaryColor)
    val artwork = if (dark) bounds?.brightest else bounds?.darkest

    // Include the palette on its own and the most the cover can move each channel.
    fun bound(channel: (Color) -> Float): Float {
        val paletteEdge = if (dark) palette.maxOf(channel) else palette.minOf(channel)
        val artworkEdge = artwork?.let(channel) ?: return paletteEdge
        val blended = paletteEdge + (artworkEdge - paletteEdge) * artworkInfluence
        return if (dark) maxOf(paletteEdge, blended) else minOf(paletteEdge, blended)
    }

    val worst = Color(
        bound { it.red },
        bound { it.green },
        bound { it.blue },
    )
    // Treat the primary hue as a gentle white balance without washing out secondary hues.
    val peak = maxOf(primaryContainer.red, primaryContainer.green, primaryContainer.blue)
    val strength = if (dark) 0.18f else 0.50f
    fun channelGain(channel: Float) = (1f - (peak - channel) * strength)
        .coerceAtLeast(if (dark) 0.86f else 0.81f)

    val red = channelGain(primaryContainer.red)
    val green = channelGain(primaryContainer.green)
    val blue = channelGain(primaryContainer.blue)
    // Keep dark exposure nearly pure without washing colors to gray, leaving a tiny floor for stability.
    val neutral = if (dark) 0.015f else 1f
    fun grade(amount: Float): FluidColorGrade {
        val range = 1f - amount
        val floor = neutral * amount
        return FluidColorGrade(
            multiplier = Color(red * range, green * range, blue * range),
            offset = Color(red * floor, green * floor, blue * floor),
        )
    }

    val textLuminance = text.luminance()
    fun fitsTheme(amount: Float): Boolean {
        val color = grade(amount).apply(worst)
        val luminance = color.luminance()
        if (dark) {
            return luminance <= DARK_FLUID_MAX_LUMINANCE &&
                    (textLuminance + 0.05f) / (luminance + 0.05f) >= FLUID_TEXT_CONTRAST
        }
        if (luminance < LIGHT_FLUID_MIN_LUMINANCE) return false
        // Dark-mode text has the least contrast before grain, light-mode text after it.
        val grain = 1.414214f * FLUID_SHADER_GRAIN_INTENSITY
        val grained = Color(
            (color.red - grain).coerceAtLeast(0f),
            (color.green - grain).coerceAtLeast(0f),
            (color.blue - grain).coerceAtLeast(0f),
        )
        return (grained.luminance() + 0.05f) / (textLuminance + 0.05f) >= FLUID_TEXT_CONTRAST
    }

    var low = 0f
    if (fitsTheme(low)) return grade(low)
    var high = 1f
    repeat(12) {
        val middle = (low + high) / 2f
        if (fitsTheme(middle)) high = middle else low = middle
    }
    return grade(high)
}

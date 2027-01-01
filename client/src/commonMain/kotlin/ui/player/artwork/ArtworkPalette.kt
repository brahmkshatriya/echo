package dev.brahmkshatriya.echo.app.ui.player.artwork

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.kmpalette.color
import com.kmpalette.palette.graphics.Palette
import dev.brahmkshatriya.echo.app.ui.theme.Primary
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight OKLab values for hue, chroma, and population-weighted blending. Compose
 * ColorSpaces.Oklab handles the actual color-space conversions.
 */
private data class Lab(val l: Double, val a: Double, val b: Double) {
    val chroma
        get() = sqrt(a * a + b * b)

    val hue
        get() = atan2(b, a)

    fun withHueOffset(degrees: Double, saturation: Double = chroma): Lab {
        val angle = hue + degrees * PI / 180.0
        return Lab(l, cos(angle) * saturation, sin(angle) * saturation)
    }

    fun withChroma(minimum: Double, maximum: Double = 0.22): Lab {
        val saturation = chroma.coerceIn(minimum, maximum)
        return withHueOffset(0.0, saturation)
    }

    fun distance(other: Lab): Double {
        val dl = (l - other.l) * 0.8
        val da = (a - other.a) * 1.3
        val db = (b - other.b) * 1.3
        return sqrt(dl * dl + da * da + db * db)
    }

    fun tone(value: Double, chromaMultiplier: Double = 1.0): Lab =
        Lab(value.coerceIn(0.0, 1.0), a * chromaMultiplier, b * chromaMultiplier)

    fun muted(amount: Double): Lab = Lab(l, a * amount, b * amount)

    fun blend(other: Lab, otherWeight: Double): Lab {
        val weight = otherWeight.coerceIn(0.0, 1.0)
        return Lab(
            l * (1.0 - weight) + other.l * weight,
            a * (1.0 - weight) + other.a * weight,
            b * (1.0 - weight) + other.b * weight,
        )
    }

    fun toColor(): Color {
        // Compose handles OKLab <-> sRGB conversion. Extended sRGB preserves
        // out-of-gamut channel values so they can be checked before clipping.
        fun extendedRgb(chromaScale: Double): Color =
            Color(
                l.toFloat(),
                (a * chromaScale).toFloat(),
                (b * chromaScale).toFloat(),
                colorSpace = ColorSpaces.Oklab,
            )
                .convert(ColorSpaces.ExtendedSrgb)

        fun inGamut(rgb: Color) = rgb.red in 0f..1f && rgb.green in 0f..1f && rgb.blue in 0f..1f

        var rgb = extendedRgb(1.0)
        if (!inGamut(rgb)) {
            var lo = 0.0
            var hi = 1.0
            repeat(12) {
                val mid = (lo + hi) / 2.0
                if (inGamut(extendedRgb(mid))) lo = mid else hi = mid
            }
            rgb = extendedRgb(lo)
        }
        return Color(
            rgb.red.coerceIn(0f, 1f),
            rgb.green.coerceIn(0f, 1f),
            rgb.blue.coerceIn(0f, 1f),
        )
    }
}

private fun Color.toLab(): Lab {
    val oklab = convert(ColorSpaces.Oklab)
    return Lab(oklab.red.toDouble(), oklab.green.toDouble(), oklab.blue.toDouble())
}

private data class Sample(val color: Lab, val population: Int)

/** Convert swatches once; dominant hues and small accents share these values. */
private fun Palette?.samples(): List<Sample> =
    this?.swatches
        .orEmpty()
        .filter { it.population > 0 }
        .map { Sample(it.color.toLab(), it.population) }

private fun List<Sample>.averageColor(): Lab? {
    val total = sumOf { it.population }.toDouble()
    if (total == 0.0) return null
    return Lab(
        sumOf { it.color.l * it.population } / total,
        sumOf { it.color.a * it.population } / total,
        sumOf { it.color.b * it.population } / total,
    )
}

/**
 * Find the most prevalent *colored hue family* rather than averaging all album colors together. A
 * wall made of several blue shades should beat smaller red/yellow details even if those are
 * individually more saturated. Group hues independently of lightness, with a gentle cap on chroma
 * weight so a small vivid subject cannot overwhelm a large muted background.
 */
private fun List<Sample>.dominantColorFamily(neutralDominates: Boolean): Lab? {
    val samples = this
    val total = samples.sumOf { it.population }.toDouble().coerceAtLeast(1.0)
    fun weight(sample: Sample): Double {
        val color = sample.color
        val chroma = ((color.chroma - 0.02) / 0.04).coerceIn(0.0, 1.0)
        // Tiny RGB differences in shadows have unreliable hue; bright, truly
        // colorful regions are counted without further saturation bonuses.
        val visibility = ((color.l - 0.16) / 0.12).coerceIn(0.0, 1.0)
        return sample.population / total * chroma * visibility
    }

    val weighted = samples.map { it to weight(it) }.filter { it.second > 0.0 }
    if (weighted.isEmpty()) return null

    // A coherent patch can set the hue of a mostly neutral cover. Require more support in
    // that case so small accents and compression casts on grayscale art leave it neutral.
    val minimumCoverage = if (neutralDominates) 0.10 else 0.0
    val minimumStrength = if (neutralDominates) 0.035 else 0.018
    val hueRadius = 26.0
    var bestColor: Lab? = null
    var bestStrength = 0.0
    for ([candidate, _] in weighted) {
        var coverage = 0.0
        var strength = 0.0
        var l = 0.0
        var a = 0.0
        var b = 0.0
        for ([sample, weight] in weighted) {
            val distance = candidate.color.hueSeparationDegrees(sample.color)
            if (distance >= hueRadius) continue
            val contribution = weight * (1.0 - distance / hueRadius)
            coverage += sample.population / total
            strength += contribution
            l += sample.color.l * contribution
            a += sample.color.a * contribution
            b += sample.color.b * contribution
        }
        if (coverage >= minimumCoverage && strength >= minimumStrength && strength > bestStrength) {
            bestColor = Lab(l / strength, a / strength, b / strength)
            bestStrength = strength
        }
    }
    return bestColor
}

private fun Lab.hueSeparationDegrees(other: Lab): Double =
    abs(atan2(sin(hue - other.hue), cos(hue - other.hue))) * 180.0 / PI

/**
 * Treat photographic color casts as neutral when the image is otherwise grayscale. The stricter
 * threshold retains black/white art with a colorful subject; the second catches near-gray shadows
 * and cream whites on monochrome covers without washing out warm-toned art.
 */
private fun List<Sample>.isMostlyGrayscale(): Boolean {
    val total = sumOf { it.population }.toDouble().coerceAtLeast(1.0)
    val colors = map { it.population to it.color.chroma }
    val grayCoverage =
        colors.sumOf { [population, chroma] -> if (chroma < 0.012) population else 0 } / total
    val nearGrayCoverage =
        colors.sumOf { [population, chroma] -> if (chroma < 0.020) population else 0 } / total
    val colorfulCoverage =
        colors.sumOf { [population, chroma] -> if (chroma >= 0.032) population else 0 } / total
    return grayCoverage >= 0.57 || (nearGrayCoverage >= 0.87 && colorfulCoverage < 0.06)
}

/**
 * Very dark photographic pixels often have a small blue/purple chroma from compression. Count those
 * as near-black when they make up most of the cover; otherwise a few much brighter colored pixels
 * can tint the entire player. This doesn't affect vibrant accents, which are selected separately.
 */
private fun List<Sample>.dominantNearBlack(): Lab? {
    val total = sumOf { it.population }.toDouble().coerceAtLeast(1.0)
    val nearBlack = filter { it.color.l < 0.28 && it.color.chroma < 0.06 }
    if (nearBlack.sumOf { it.population } / total < 0.65) return null
    return nearBlack.averageColor()?.let { Lab(it.l, 0.0, 0.0) }
}

/**
 * Extract small, vivid accent *families* instead of requiring individual swatches to cover a large
 * part of the image. The red type on Ready to Die is split across several tiny palette swatches,
 * while most of its pixels are white or the much less saturated reddish-brown skin tones.
 *
 * Chroma is weighted strongly relative to the dominant cover color, but we require a coherent patch
 * of pixels with the same hue; one noisy pixel is not enough to invent an accent. Muted green
 * details also qualify on covers where the dominant color is itself muted.
 */
private fun List<Sample>.vibrantArtworkAccents(dominant: Lab, grayscale: Boolean): List<Lab> {
    val samples = this
    val total = samples.sumOf { it.population }.toDouble().coerceAtLeast(1.0)
    val baselineChroma = if (grayscale) 0.055 else dominant.chroma.coerceAtLeast(0.038)
    val minimumChroma = if (grayscale) 0.045 else max(0.024, dominant.chroma * 0.70)
    val eligible =
        samples.filter { sample ->
            val color = sample.color
            color.chroma >= minimumChroma &&
                    color.l in 0.18..0.94 &&
                    (color.l >= 0.30 || color.chroma >= 0.10) &&
                    (grayscale || color.hueSeparationDegrees(dominant) >= 32.0)
        }
    if (eligible.isEmpty()) return emptyList()

    fun vividWeight(sample: Sample): Double {
        val strength = (sample.color.chroma / baselineChroma).coerceAtMost(5.0)
        return (sample.population / total) * strength * strength * strength
    }

    val hueRadius = 22.0
    val ranked =
        eligible
            .map { center ->
                var population = 0.0
                var support = 0.0
                var l = 0.0
                var a = 0.0
                var b = 0.0
                for (sample in eligible) {
                    val distance = sample.color.hueSeparationDegrees(center.color)
                    val similarity = (1.0 - distance / hueRadius).coerceAtLeast(0.0)
                    population += sample.population / total * similarity
                    val weight = vividWeight(sample) * similarity
                    support += weight
                    l += sample.color.l * weight
                    a += sample.color.a * weight
                    b += sample.color.b * weight
                }
                // Several tiny red-letter swatches together count as a real patch,
                // but not as the dominant color of the artwork.
                val color =
                    if (support > 0.0) Lab(l / support, a / support, b / support) else center.color
                val separation =
                    if (grayscale) 1.0
                    else (color.hueSeparationDegrees(dominant) / 70.0).coerceIn(0.35, 1.0)
                Triple(color, support * sqrt(separation), population)
            }
            .sortedByDescending { it.second }

    val accents = mutableListOf<Lab>()
    for ([color, score, population] in ranked) {
        if (population < 0.0008 || score < 0.00075) continue
        if (accents.any { it.hueSeparationDegrees(color) < 25.0 }) continue
        accents += color
        if (accents.size == 5) break
    }
    return accents
}

/**
 * How strongly a cover is limited to one hue (or no hue at all). Ignore changes in brightness:
 * black and white shades are not new accent colors. This restrains backgrounds and secondary, but
 * not tertiary separation.
 */
private fun List<Sample>.monochromeRestraint(): Double {
    val total = sumOf { it.population }.toDouble().coerceAtLeast(1.0)
    var colorWeight = 0.0
    var hueX = 0.0
    var hueY = 0.0
    for ([color, population] in this) {
        val chroma = color.chroma
        if (chroma < 0.018) continue
        val weight = population / total * ((chroma - 0.018) / 0.075).coerceIn(0.0, 1.0)
        colorWeight += weight
        hueX += cos(color.hue) * weight
        hueY += sin(color.hue) * weight
    }
    if (colorWeight < 0.001) return 1.0
    val coherence = (sqrt(hueX * hueX + hueY * hueY) / colorWeight).coerceIn(0.0, 1.0)
    val diversity = colorWeight * (1.0 - coherence)
    // Gradual transition: covers with several substantial, distinct colors
    // retain the existing colorful palette; one-hue covers remain restrained.
    return (1.0 - diversity / 0.25).coerceIn(0.0, 1.0)
}

/** Keep the artwork hue while applying a bounded chroma range. */
private fun Lab.tinted(minChroma: Double, maxChroma: Double, fallback: Lab): Lab {
    val direction = if (chroma >= 0.018) this else fallback
    val amount = chroma.coerceIn(minChroma, maxChroma)
    return Lab(l, cos(direction.hue) * amount, sin(direction.hue) * amount)
}

/**
 * Start from the rendered primary container's hue rather than an unrelated artwork swatch. The
 * final primary is selected for visual contrast below.
 */
private fun primaryNearContainer(main: Lab, container: Color): Lab {
    val displayed = container.toLab()
    val hue = if (displayed.chroma >= 0.02) displayed.hue else main.hue
    val chroma = max(main.chroma * 1.30, displayed.chroma * 1.35 + 0.025).coerceIn(0.16, 0.27)
    return Lab(displayed.l, cos(hue) * chroma, sin(hue) * chroma)
}

/**
 * Light-mode primary uses a deep, saturated shade of the dominant hue so controls, sliders,
 * and icon cutouts maintain strong contrast against the light primaryContainer.
 */
private fun primaryDistinctFromContainer(
    source: Lab,
    container: Color,
): Color {
    val vivid = if (source.chroma < 0.012) source else source.withHueOffset(0.0, source.chroma * 1.18)
    var best = vivid.tone(0.46).toColor()
    var bestScore = Double.MAX_VALUE
    for (step in 0..76) {
        val tone = 0.24 + step * 0.005
        val candidate = vivid.tone(tone).toColor()
        if (Color.White.contrastWith(candidate) < 4.5) continue
        val contrast = candidate.contrastWith(container)
        val displayed = candidate.toLab()
        val penalty =
            when {
                contrast < LIGHT_PRIMARY_MIN_CONTRAST -> (LIGHT_PRIMARY_MIN_CONTRAST - contrast) * 12.0
                contrast > 7.0 -> (contrast - 7.0) * 5.0
                else -> 0.0
            }
        val score =
            abs(contrast - LIGHT_PRIMARY_TARGET_CONTRAST) +
                abs(tone - 0.46) * 0.40 +
                penalty -
                displayed.chroma * 0.50
        if (score < bestScore) {
            bestScore = score
            best = candidate
        }
    }
    return best
}

/**
 * Keep text in the artwork hue while avoiding muddy near-black yellows, greens and cyans. Grayscale
 * artwork stays neutral.
 */
private fun Lab.foregroundTint(darkText: Boolean): Lab {
    if (chroma < 0.012) return muted(0.0)
    val hueDegrees = (hue * 180.0 / PI + 360.0) % 360.0
    val chromaLimit =
        when {
            darkText && hueDegrees in 65.0..210.0 -> 0.045
            darkText -> 0.065
            else -> 0.075
        }
    return withHueOffset(0.0, chroma.coerceIn(0.02, chromaLimit))
}

/** Darker or lighter artwork-tinted text, selected against the rendered fill. */
private fun tintedForeground(
    background: Color,
    source: Lab = background.toLab(),
    preferDark: Boolean? = null,
    minimumContrast: Double = 4.5,
    preferredTone: Double? = null,
    chromaScale: Double = 1.0,
): Color {
    val darkText =
        preferDark ?: (Color.Black.contrastWith(background) >= Color.White.contrastWith(background))
    val tint = source.foregroundTint(darkText).muted(chromaScale)
    val startTone = preferredTone ?: if (darkText) 0.28 else 0.89
    val step = if (darkText) -0.01 else 0.005
    val count = if (darkText) 24 else 20
    for (index in 0..count) {
        val candidate = tint.tone(startTone + index * step).toColor()
        if (candidate.contrastWith(background) >= minimumContrast) return candidate
    }
    // Extreme cases receive the most contrasting tinted shade, not a pure
    // black or white that breaks the artwork's palette.
    return tint.tone(startTone + count * step).toColor()
}

private data class Role(
    val color: Color,
    val onColor: Color,
    val container: Color,
    val onContainer: Color,
)

// Tuning points for the three artwork-derived color roles. Contrast targets
// guide candidate selection; the tertiary foreground minimum is mandatory.
private const val DARK_PRIMARY_CONTAINER_MAX_CHROMA = 0.095
private const val DARK_PRIMARY_MIN_CONTRAST = 4.0
private const val DARK_AUX_ACCENT_MIN_CONTRAST = 3.5
private const val DARK_PRIMARY_MAX_TONE = 0.93
private const val DARK_ACCENT_MAX_CHROMA = 0.18
private const val DARK_ACCENT_TARGET_MAX_CHROMA = 0.14
private const val DARK_AUX_CONTAINER_MAX_TONE = 0.40
private const val LIGHT_AUX_CONTAINER_MIN_TONE = 0.72
private const val LIGHT_PRIMARY_CONTAINER_MAX_CHROMA = 0.105
private const val LIGHT_PRIMARY_TARGET_CONTRAST = 5.2
private const val LIGHT_PRIMARY_MIN_CONTRAST = 4.5
private const val LIGHT_SECONDARY_TARGET_CONTRAST = 4.3
private const val LIGHT_SECONDARY_MIN_CONTRAST = 3.8
private const val LIGHT_TERTIARY_TARGET_CONTRAST = 5.0
private const val LIGHT_TERTIARY_MIN_CONTRAST = 4.2
private const val LIGHT_TERTIARY_MAX_CHROMA = 0.16
private const val LIGHT_FOREGROUND_START_TONE = 0.95
private const val PRIMARY_CONTAINER_FOREGROUND_CHROMA_SCALE = 0.5
private const val TARGET_SECONDARY_PRIMARY_CONTRAST = 1.4
private const val TARGET_TERTIARY_PRIMARY_CONTRAST = 1.8
private const val MINIMUM_TERTIARY_FOREGROUND_CONTRAST = 3.0
private const val TERTIARY_MINIMUM_TONE = 0.82
private const val TERTIARY_CHROMA_SCALE = 0.90
private const val TERTIARY_MAX_CHROMA = 0.13

private fun primaryContainerTone(dark: Boolean, seedTone: Double = 0.50): Double =
    ((if (dark) 0.27 else 0.87) + (seedTone - 0.50) * 0.06).coerceIn(
        if (dark) 0.24 else 0.84,
        if (dark) 0.31 else 0.90,
    )

private fun primaryContainerForeground(container: Color, hue: Lab, dark: Boolean): Color =
    tintedForeground(
        container,
        hue,
        preferDark = !dark,
        minimumContrast = 5.0,
        chromaScale = PRIMARY_CONTAINER_FOREGROUND_CHROMA_SCALE,
    )

private fun Lab.cappedContainerChroma(dark: Boolean): Lab {
    if (chroma < 0.012) return this
    val limit = if (dark) DARK_PRIMARY_CONTAINER_MAX_CHROMA else LIGHT_PRIMARY_CONTAINER_MAX_CHROMA
    return withHueOffset(0.0, chroma.coerceAtMost(limit))
}

private fun darkPrimaryDistinctFromContainer(
    source: Lab,
    container: Color,
): Color {
    // Brighten the dark-mode primary and push it further from the container.
    val vivid = source.withHueOffset(0.0, source.chroma * 1.18)
    var best = vivid.tone(0.84).toColor()
    var bestScore = Double.MAX_VALUE
    for (step in 0..76) {
        val tone = 0.60 + step * 0.005
        val candidate = vivid.tone(tone).toColor()
        val contrast = candidate.contrastWith(container)
        val penalty =
            when {
                contrast < 3.0 -> (3.0 - contrast) * 8.0
                contrast > 7.0 -> (contrast - 7.0) * 5.0
                else -> 0.0
            }
        val score = abs(contrast - 6.0) + abs(tone - 0.84) * 0.40 + penalty
        if (score < bestScore) {
            bestScore = score
            best = candidate
        }
    }
    return best
}

private fun normalizeAuxPlayerContainer(
    container: Color,
    onContainer: Color,
    fallbackHue: Lab,
    dark: Boolean,
): Pair<Color, Color> {
    val lab = container.toLab()
    val chromaLimit = if (dark) DARK_PRIMARY_CONTAINER_MAX_CHROMA else LIGHT_PRIMARY_CONTAINER_MAX_CHROMA
    val needsToneNormalization = if (dark) lab.l > DARK_AUX_CONTAINER_MAX_TONE else lab.l < LIGHT_AUX_CONTAINER_MIN_TONE
    val needsChromaNormalization = lab.chroma > chromaLimit
    if (!needsToneNormalization && !needsChromaNormalization) {
        return container to onContainer
    }
    val hue = if (lab.chroma >= 0.012) lab else fallbackHue
    val normalizedContainer = hue.cappedContainerChroma(dark)
        .tone(if (dark) 0.30 else 0.88)
        .toColor()
    val normalizedOnContainer = if (
        (onContainer.luminance() > normalizedContainer.luminance()) == dark &&
        onContainer.contrastWith(normalizedContainer) >= 5.0
    ) {
        onContainer
    } else {
        tintedForeground(normalizedContainer, hue, preferDark = !dark, minimumContrast = 5.0)
    }
    return normalizedContainer to normalizedOnContainer
}

private fun normalizePlayerAccent(
    accent: Color,
    onAccent: Color,
    container: Color,
    fallbackHue: Lab,
    dark: Boolean,
    darkMinContrast: Double,
    lightMinContrast: Double,
): Pair<Color, Color> {
    val accentLab = accent.toLab()
    val accentHue = if (accentLab.chroma >= 0.02) accentLab else fallbackHue
    val accentNeedsAdjustment = if (dark) {
        accent.luminance() <= container.luminance() ||
            accent.contrastWith(container) < darkMinContrast ||
            (accentLab.chroma >= 0.012 && accentLab.l > DARK_PRIMARY_MAX_TONE) ||
            accentLab.chroma > DARK_ACCENT_MAX_CHROMA
    } else {
        accent.contrastWith(container) < lightMinContrast
    }
    val adjustedAccent = if (!accentNeedsAdjustment) {
        accent
    } else if (dark) {
        val boundedHue = if (accentHue.chroma > DARK_ACCENT_TARGET_MAX_CHROMA) {
            accentHue.withHueOffset(0.0, DARK_ACCENT_TARGET_MAX_CHROMA)
        } else {
            accentHue
        }
        darkPrimaryDistinctFromContainer(boundedHue, container)
    } else {
        primaryDistinctFromContainer(accentHue, container)
    }
    val adjustedOnAccent = if (!accentNeedsAdjustment && onAccent.contrastWith(adjustedAccent) >= 4.5) {
        onAccent
    } else {
        tintedForeground(
            adjustedAccent,
            accentHue,
            preferDark = if (dark) null else false,
            preferredTone = if (dark) null else LIGHT_FOREGROUND_START_TONE,
        )
    }
    return adjustedAccent to adjustedOnAccent
}

internal fun ColorScheme.withPlayerPrimaryContainer(dark: Boolean): ColorScheme {
    val rawContainer = primaryContainer.toLab()
    val hue = if (rawContainer.chroma >= 0.012) rawContainer else primary.toLab()
    val container = hue.cappedContainerChroma(dark).tone(primaryContainerTone(dark)).toColor()
    val foreground = if (
        (onPrimaryContainer.luminance() > container.luminance()) == dark &&
        onPrimaryContainer.contrastWith(container) >= 5.0
    ) onPrimaryContainer else primaryContainerForeground(container, hue, dark)

    val [adjustedPrimary, adjustedOnPrimary] = normalizePlayerAccent(
        accent = primary,
        onAccent = onPrimary,
        container = container,
        fallbackHue = hue,
        dark = dark,
        darkMinContrast = DARK_PRIMARY_MIN_CONTRAST,
        lightMinContrast = LIGHT_PRIMARY_MIN_CONTRAST,
    )
    val [adjustedSecondary, adjustedOnSecondary] = normalizePlayerAccent(
        accent = secondary,
        onAccent = onSecondary,
        container = container,
        fallbackHue = hue,
        dark = dark,
        darkMinContrast = DARK_AUX_ACCENT_MIN_CONTRAST,
        lightMinContrast = LIGHT_SECONDARY_MIN_CONTRAST,
    )
    val [adjustedTertiary, adjustedOnTertiary] = normalizePlayerAccent(
        accent = tertiary,
        onAccent = onTertiary,
        container = container,
        fallbackHue = hue,
        dark = dark,
        darkMinContrast = DARK_AUX_ACCENT_MIN_CONTRAST,
        lightMinContrast = LIGHT_TERTIARY_MIN_CONTRAST,
    )

    val [normalizedSecondaryContainer, normalizedOnSecondaryContainer] =
        normalizeAuxPlayerContainer(secondaryContainer, onSecondaryContainer, hue, dark)
    val [normalizedTertiaryContainer, normalizedOnTertiaryContainer] =
        normalizeAuxPlayerContainer(tertiaryContainer, onTertiaryContainer, hue, dark)

    return copy(
        primary = adjustedPrimary,
        onPrimary = adjustedOnPrimary,
        primaryContainer = container,
        onPrimaryContainer = foreground,
        secondary = adjustedSecondary,
        onSecondary = adjustedOnSecondary,
        secondaryContainer = normalizedSecondaryContainer,
        onSecondaryContainer = normalizedOnSecondaryContainer,
        tertiary = adjustedTertiary,
        onTertiary = adjustedOnTertiary,
        tertiaryContainer = normalizedTertiaryContainer,
        onTertiaryContainer = normalizedOnTertiaryContainer,
    )
}

internal fun Color.fluidPrimaryColor(dark: Boolean): Color {
    if (dark) return this
    // Leave room for the shader's subtractive grain and dark artwork in light mode.
    val lab = toLab()
    return lab.tone(max(lab.l, 0.90)).toColor()
}

internal fun Color.lightFluidAccent(tone: Double): Color {
    val lab = toLab()
    val accent = if (lab.chroma < 0.02) lab else lab.withChroma(0.14, 0.21)
    return accent.tone(tone).toColor()
}

@Immutable
internal data class CoverStackSeed(
    val color: Color,
    val grayscale: Boolean,
)

private data class DominantSeedAnalysis(
    val dominantHue: Lab?,
    val nearBlack: Lab?,
    val overall: Lab?,
    val grayscale: Boolean,
) {
    fun mainSeed(fallback: Lab): Lab = dominantHue ?: nearBlack ?: overall ?: fallback
}

private fun List<Sample>.analyzeDominantSeed(): DominantSeedAnalysis {
    if (isEmpty()) {
        return DominantSeedAnalysis(dominantHue = null, nearBlack = null, overall = null, grayscale = false)
    }
    val nearBlack = dominantNearBlack()
    val neutralDominates = nearBlack != null || isMostlyGrayscale()
    val dominantHue = dominantColorFamily(neutralDominates)
    return DominantSeedAnalysis(
        dominantHue = dominantHue,
        nearBlack = nearBlack,
        overall = averageColor(),
        grayscale = neutralDominates && dominantHue == null,
    )
}

internal fun Palette?.extractCoverStackSeed(): CoverStackSeed? {
    val samples = samples()
    if (samples.isEmpty()) return null
    val analysis = samples.analyzeDominantSeed()
    val overall = analysis.overall ?: return null
    val seed = analysis.mainSeed(overall)
    return CoverStackSeed(
        color = seed.toColor(),
        grayscale = analysis.grayscale || seed.chroma < 0.015,
    )
}

internal fun Color.toCoverStackSeed(): CoverStackSeed =
    CoverStackSeed(
        color = this,
        grayscale = toLab().chroma < 0.015,
    )

internal fun CoverStackSeed.listStackColors(dark: Boolean): Pair<Color, Color> {
    if (grayscale) {
        return if (dark) {
            Lab(0.32, 0.0, 0.0).toColor() to Lab(0.46, 0.0, 0.0).toColor()
        } else {
            Lab(0.86, 0.0, 0.0).toColor() to Lab(0.74, 0.0, 0.0).toColor()
        }
    }
    val lab = color.toLab()
    return if (dark) {
        val back = lab.withChroma(0.055, 0.14).tone(0.36).toColor()
        val front = lab.withChroma(0.08, 0.19).tone(0.54).toColor()
        back to front
    } else {
        val back = lab.withChroma(0.05, 0.11).tone(0.84).toColor()
        val front = lab.withChroma(0.075, 0.16).tone(0.70).toColor()
        back to front
    }
}

@Immutable
internal data class CategoryCardPalette(
    val containerColor: Color,
    val contentColor: Color,
)

internal fun seededCategorySeed(seed: Int): CoverStackSeed {
    val unsigned = seed.toLong() and 0xFFFFFFFFL
    val hueDegrees = (unsigned * 137.50776405003785) % 360.0
    val angle = hueDegrees * PI / 180.0
    val chroma = 0.145 + (unsigned % 5L) * 0.012
    val color = Lab(0.50, cos(angle) * chroma, sin(angle) * chroma).toColor()
    return CoverStackSeed(color = color, grayscale = false)
}

internal fun CoverStackSeed.categoryCardPalette(dark: Boolean): CategoryCardPalette {
    if (grayscale) {
        val baseTone = if (dark) 0.36 else 0.42
        val container = Lab(baseTone, 0.0, 0.0).toColor()
        val content = tintedForeground(container, Lab(baseTone, 0.0, 0.0), preferDark = false, minimumContrast = 4.8)
        return CategoryCardPalette(container, content)
    }
    val vivid = color.toLab().withChroma(0.115, 0.21)
    var tone = if (dark) 0.50 else 0.54
    var container = vivid.tone(tone).toColor()
    while (Color.White.contrastWith(container) < 4.6 && tone > 0.28) {
        tone -= 0.02
        container = vivid.tone(tone).toColor()
    }
    val content = tintedForeground(container, vivid, preferDark = false, minimumContrast = 4.6)
    return CategoryCardPalette(container, content)
}

@Immutable
internal data class CoverOverlayScrim(
    val scrimColor: Color,
    val contentColor: Color,
    val secondaryContentColor: Color,
)

internal fun CoverStackSeed.coverOverlayScrim(): CoverOverlayScrim {
    val baseLab = if (grayscale) {
        Lab(0.18, 0.0, 0.0)
    } else {
        color.toLab().withChroma(0.06, 0.14)
    }
    var tone = 0.26
    var scrim = baseLab.tone(tone).toColor()
    while (Color.White.contrastWith(scrim) < 7.0 && tone > 0.12) {
        tone -= 0.02
        scrim = baseLab.tone(tone).toColor()
    }
    val content = tintedForeground(scrim, baseLab, preferDark = false, minimumContrast = 7.0)
    return CoverOverlayScrim(
        scrimColor = scrim,
        contentColor = content,
        secondaryContentColor = content.copy(alpha = 0.82f),
    )
}

@Immutable
internal data class RichCardPalette(
    val containerColor: Color,
    val innerSurfaceColor: Color,
    val borderColor: Color,
    val contentColor: Color,
    val secondaryContentColor: Color,
    val pillContainerColor: Color,
    val pillContentColor: Color,
)

internal fun CoverStackSeed.richCardPalette(
    dark: Boolean,
    subtle: Boolean = false,
): RichCardPalette {
    val lab = if (grayscale) {
        Lab(if (dark) 0.24 else 0.90, 0.0, 0.0)
    } else {
        val minC = if (subtle) 0.025 else 0.055
        val maxC = if (subtle) 0.065 else 0.13
        color.toLab().withChroma(minC, maxC)
    }
    val containerTone = when {
        dark && subtle -> 0.20
        dark -> 0.22
        subtle -> 0.94
        else -> 0.92
    }
    val innerTone = when {
        dark && subtle -> 0.14
        dark -> 0.16
        subtle -> 0.98
        else -> 0.96
    }
    val container = lab.tone(containerTone).toColor()
    val inner = lab.tone(innerTone).toColor()
    val content = tintedForeground(
        container,
        lab,
        preferDark = !dark,
        minimumContrast = 6.0,
    )
    val pillTone = if (dark) 0.37 else 0.80
    val pillBg = (
        if (grayscale) Lab(pillTone, 0.0, 0.0)
        else color.toLab().withChroma(0.07, 0.16).tone(pillTone)
    ).toColor()
    val pillFg = tintedForeground(pillBg, lab, preferDark = !dark, minimumContrast = 5.5)
    val border = content.copy(alpha = if (dark) 0.14f else 0.12f)
    return RichCardPalette(
        containerColor = container,
        innerSurfaceColor = inner,
        borderColor = border,
        contentColor = content,
        secondaryContentColor = content.copy(alpha = 0.78f),
        pillContainerColor = pillBg,
        pillContentColor = pillFg,
    )
}

/**
 * Primary keeps the dominant hue while maintaining strong contrast against its container
 * (bright on dark containers in dark mode, deep and vivid on light containers in light mode).
 */
private fun primaryRole(
    source: Lab,
    container: Color,
    hue: Lab,
    dark: Boolean,
): Role {
    val chosen =
        if (!dark) primaryDistinctFromContainer(source, container)
        else darkPrimaryDistinctFromContainer(source, container)
    return Role(
        chosen,
        tintedForeground(
            chosen,
            source,
            preferDark = if (dark) null else false,
            preferredTone = if (dark) null else LIGHT_FOREGROUND_START_TONE,
        ),
        container,
        primaryContainerForeground(container, hue, dark),
    )
}

/**
 * Keep the extracted accent hue: a soft pastel in dark mode, and a deep contrasting accent in
 * light mode so active controls and surface icons stay legible.
 */
private fun Lab.softenedTertiaryTint(dark: Boolean): Lab =
    if (!dark) {
        withHueOffset(0.0, chroma.coerceAtMost(LIGHT_TERTIARY_MAX_CHROMA))
    } else {
        withHueOffset(0.0, (chroma * TERTIARY_CHROMA_SCALE).coerceAtMost(TERTIARY_MAX_CHROMA))
    }

private fun tertiaryRole(
    source: Lab,
    color: Color,
    primaryContainer: Color,
    dark: Boolean,
): Pair<Lab, Role> {
    val accent = source.softenedTertiaryTint(dark)
    if (!dark) {
        val container = accent.tone(0.86, 0.85).toColor()
        var chosen = accent.tone(0.46).toColor()
        var bestScore = Double.MAX_VALUE
        for (step in 0..64) {
            val tone = 0.26 + step * 0.005
            val candidate = accent.tone(tone).toColor()
            if (Color.White.contrastWith(candidate) < 4.5) continue
            val contrast = candidate.contrastWith(primaryContainer)
            val displayed = candidate.toLab()
            val penalty =
                when {
                    contrast < LIGHT_TERTIARY_MIN_CONTRAST -> (LIGHT_TERTIARY_MIN_CONTRAST - contrast) * 12.0
                    contrast > 7.0 -> (contrast - 7.0) * 4.0
                    else -> 0.0
                }
            val score =
                abs(contrast - LIGHT_TERTIARY_TARGET_CONTRAST) +
                    abs(tone - 0.46) * 0.50 +
                    penalty -
                    displayed.chroma * 0.80
            if (score < bestScore) {
                bestScore = score
                chosen = candidate
            }
        }
        return accent to
            Role(
                chosen,
                tintedForeground(
                    chosen,
                    accent,
                    preferDark = false,
                    minimumContrast = 4.5,
                    preferredTone = LIGHT_FOREGROUND_START_TONE,
                ),
                container,
                tintedForeground(container, accent, preferDark = true, minimumContrast = 5.0),
            )
    }
    val container = accent.tone(0.30, 1.14).toColor()
    val adjusted = color.brightenForDarkForeground(accent, MINIMUM_TERTIARY_FOREGROUND_CONTRAST)
    return accent to
            Role(
                adjusted,
                tintedForeground(
                    adjusted,
                    accent,
                    preferDark = true,
                    minimumContrast = MINIMUM_TERTIARY_FOREGROUND_CONTRAST,
                ),
                container,
                tintedForeground(container, accent, preferDark = false, minimumContrast = 5.0),
            )
}

/**
 * Use a light tertiary tone, raising it further only when required for contrast with the
 * artwork-tinted dark foreground.
 */
private fun Color.brightenForDarkForeground(source: Lab, minimumContrast: Double): Color {
    val originalTone = toLab().l
    val startTone = max(originalTone, TERTIARY_MINIMUM_TONE)
    for (step in 0..100) {
        val tone = (startTone + step * 0.01).coerceAtMost(0.99)
        val candidate = source.tone(tone).toColor()
        val foreground =
            tintedForeground(
                candidate,
                source,
                preferDark = true,
                minimumContrast = minimumContrast,
            )
        if (candidate.contrastWith(foreground) >= minimumContrast) return candidate
        if (tone >= 0.99) break
    }
    return source.tone(0.99).toColor()
}

/**
 * Preserve a small artwork accent's actual hue and chroma. Only use the per-artwork seed when no
 * coherent vibrant accent family was extracted.
 */
private fun selectContrastingTertiaryTint(
    primary: Role,
    primaryLab: Lab,
    hints: List<Lab>,
    dark: Boolean,
    artworkSeed: Int,
): Pair<Lab, Color> {
    val displayedPrimary = primary.color.toLab()
    val seed = artworkSeed.toLong() and 0xFFFFFFFFL
    // Prefer an actually contrasting hue; if nothing is that far away, still
    // allow nearby genuine colors to contrast through tone rather than seed
    // an unrelated color.
    val separatedHints =
        hints.filter {
            displayedPrimary.chroma < 0.015 || it.hueSeparationDegrees(displayedPrimary) >= 42.0
        }
    val colors =
        (separatedHints.ifEmpty { hints }).ifEmpty {
            val hue =
                if (displayedPrimary.chroma < 0.015) (seed % 360L).toDouble() * PI / 180.0
                else {
                    // For single-hue artwork, choose a sufficiently distant hue,
                    // varying the direction and angle across cover identities.
                    val direction = if (seed % 2L == 0L) 1.0 else -1.0
                    displayedPrimary.hue + direction * (105.0 + seed % 65L) * PI / 180.0
                }
            listOf(Lab(primaryLab.l, cos(hue) * 0.18, sin(hue) * 0.18))
        }
    var best: Pair<Lab, Color>? = null
    var bestScore = Double.MAX_VALUE
    val candidateTones =
        if (dark) listOf(0.43, 0.49, 0.55, 0.61, 0.67, 0.73, 0.79, 0.85, 0.91)
        else listOf(0.32, 0.37, 0.42, 0.47, 0.52, 0.57)
    for ([index, hint] in colors.withIndex()) {
        // A vivid red from the image should remain red.
        val chroma = if (hints.isEmpty()) 0.18 else hint.chroma.coerceIn(0.075, 0.22)
        for (rotation in listOf(0.0, -4.0, 4.0, -8.0, 8.0)) {
            val tint = hint.withHueOffset(rotation, chroma)
            // Adjust lightness to separate tertiary from primary, but stay
            // close to the original artwork's tone whenever possible.
            for (tone in candidateTones) {
                val color = tint.tone(tone).toColor()
                val displayed = color.toLab()
                val distance = displayed.distance(displayedPrimary)
                val hueGap = displayed.hueSeparationDegrees(displayedPrimary)
                val score =
                    if (dark) {
                        val contrast = color.contrastWith(primary.color)
                        // Contrast with tinted onTertiary is enforced after selecting
                        // the best artwork hue, by brightening the tertiary itself.
                        (TARGET_TERTIARY_PRIMARY_CONTRAST - contrast).coerceAtLeast(0.0) * 25.0 +
                            (0.20 - distance).coerceAtLeast(0.0) * 16.0 +
                            (MINIMUM_TERTIARY_FOREGROUND_CONTRAST - color.contrastWith(Color.Black))
                                .coerceAtLeast(0.0) * 3.0 +
                            (if (hints.isEmpty()) (80.0 - hueGap).coerceAtLeast(0.0) * 0.04 else 0.0) +
                            index * 1.1 +
                            abs(rotation) * 0.035 +
                            abs(tone - hint.l.coerceIn(0.48, 0.75)) * 2.2
                    } else {
                        val containerContrast = color.contrastWith(primary.container)
                        (LIGHT_TERTIARY_MIN_CONTRAST - containerContrast).coerceAtLeast(0.0) * 18.0 +
                            (0.20 - distance).coerceAtLeast(0.0) * 16.0 +
                            (4.5 - color.contrastWith(Color.White)).coerceAtLeast(0.0) * 8.0 +
                            (if (hints.isEmpty()) (80.0 - hueGap).coerceAtLeast(0.0) * 0.04 else 0.0) +
                            index * 1.1 +
                            abs(rotation) * 0.035 +
                            abs(tone - 0.45) * 1.2 -
                            displayed.chroma * 1.4
                    }
                if (score < bestScore) {
                    bestScore = score
                    best = tint to color
                }
            }
        }
    }
    return best ?: run {
        val fallback = colors.first().withChroma(0.16)
        fallback to fallback.tone(if (dark) 0.90 else 0.45).toColor()
    }
}

private fun contrastingTertiary(
    primary: Role,
    primaryLab: Lab,
    hints: List<Lab>,
    dark: Boolean,
    artworkSeed: Int,
): Pair<Lab, Role> {
    val [tint, chosen] = selectContrastingTertiaryTint(primary, primaryLab, hints, dark, artworkSeed)
    return tertiaryRole(tint, chosen, primary.container, dark)
}

/**
 * Secondary follows the dominant hue, softer and separated from primary while maintaining clear
 * contrast against primaryContainer in both themes.
 */
private fun mutedDominantSecondary(
    dominant: Lab,
    primary: Color,
    container: Color,
    dark: Boolean,
): Role {
    val source = dominant.muted(0.62)
    val base = if (source.chroma < 0.02) source else source.muted(0.70)
    if (!dark) {
        val secondaryContainer = base.tone(0.91, 1.0).toColor()
        var chosen = base.tone(0.50).toColor()
        var bestScore = Double.MAX_VALUE
        for (step in 0..64) {
            val tone = 0.26 + step * 0.005
            val candidate = base.tone(tone).toColor()
            if (Color.White.contrastWith(candidate) < 4.5) continue
            val containerContrast = candidate.contrastWith(container)
            val penalty =
                when {
                    containerContrast < LIGHT_SECONDARY_MIN_CONTRAST ->
                        (LIGHT_SECONDARY_MIN_CONTRAST - containerContrast) * 12.0
                    containerContrast > 6.0 -> (containerContrast - 6.0) * 3.0
                    else -> 0.0
                }
            val neutralSeparation =
                if (base.chroma < 0.02) (1.35 - candidate.contrastWith(primary)).coerceAtLeast(0.0) * 14.0
                else 0.0
            val score =
                abs(containerContrast - LIGHT_SECONDARY_TARGET_CONTRAST) +
                    abs(tone - 0.50) * 0.50 +
                    penalty +
                    neutralSeparation
            if (score < bestScore) {
                chosen = candidate
                bestScore = score
            }
        }
        return Role(
            chosen,
            tintedForeground(
                chosen,
                source,
                preferDark = false,
                preferredTone = LIGHT_FOREGROUND_START_TONE,
            ),
            secondaryContainer,
            tintedForeground(secondaryContainer, source, preferDark = true, minimumContrast = 5.0),
        )
    }
    val secondaryContainer = base.tone(0.30, 1.14).toColor()
    var chosen = base.tone(0.87).toColor()
    var bestScore = Double.MAX_VALUE
    for (step in 0..43) {
        val tone = 0.55 + step * 0.01
        val candidate = base.tone(tone).toColor()
        if (Color.Black.contrastWith(candidate) < 4.5) continue
        val separation = candidate.contrastWith(primary)
        val score =
            (TARGET_SECONDARY_PRIMARY_CONTRAST - separation).coerceAtLeast(0.0) * 18.0 +
                abs(tone - 0.88) * 1.8
        if (score < bestScore) {
            chosen = candidate
            bestScore = score
        }
    }
    return Role(
        chosen,
        tintedForeground(chosen, source),
        secondaryContainer,
        tintedForeground(secondaryContainer, source, preferDark = false, minimumContrast = 5.0),
    )
}

internal fun Color.contrastWith(other: Color): Double {
    val a = luminance().toDouble()
    val b = other.luminance().toDouble()
    return (max(a, b) + 0.05) / (min(a, b) + 0.05)
}

internal fun Color.ensureContrastOn(background: Color, minimumContrast: Double): Color {
    if (contrastWith(background) >= minimumContrast) return this
    val original = convert(ColorSpaces.Oklab)
    val preferLight = Color.White.contrastWith(background) > Color.Black.contrastWith(background)
    val extremeTone = if (preferLight) 1f else 0f
    fun withTone(tone: Float) =
        Color(tone, original.green, original.blue, original.alpha, colorSpace = ColorSpaces.Oklab)
            .convert(ColorSpaces.Srgb)

    val extreme = withTone(extremeTone)
    if (extreme.contrastWith(background) < minimumContrast) {
        return if (preferLight) Color.White else Color.Black
    }

    var tooClose = original.red
    var sufficient = extremeTone
    repeat(10) {
        val midpoint = (tooClose + sufficient) / 2f
        if (withTone(midpoint).contrastWith(background) >= minimumContrast) {
            sufficient = midpoint
        } else {
            tooClose = midpoint
        }
    }
    return withTone(sufficient)
}

/**
 * A warm, per-cover accent independent of tertiary. Use real red/pink/orange swatches when present;
 * otherwise map the cover's stable seed onto that range. Nearby warm swatches vote as a family, so
 * one stray pixel cannot win.
 */
fun Palette?.favouriteArtworkAccent(artworkSeed: Int): Color {
    val samples = samples()
    val total = samples.sumOf { it.population }.toDouble().coerceAtLeast(1.0)
    val warm =
        samples.filter { sample ->
            val hue = (sample.color.hue * 180.0 / PI + 360.0) % 360.0
            sample.color.chroma >= 0.045 &&
                    sample.color.l in 0.26..0.93 &&
                    (hue >= 318.0 || hue <= 55.0)
        }
    val ranked =
        warm
            .map { candidate ->
                val support =
                    warm.sumOf { sample ->
                        val hueDistance = candidate.color.hueSeparationDegrees(sample.color)
                        val similarity = (1.0 - hueDistance / 25.0).coerceAtLeast(0.0)
                        (sample.population / total) *
                                similarity *
                                (sample.color.chroma / 0.10).coerceIn(0.5, 2.0)
                    }
                candidate.color to support
            }
            .sortedByDescending { it.second }
    val families = mutableListOf<Lab>()
    val minimumSupport = max(0.001, (ranked.firstOrNull()?.second ?: 0.0) * 0.25)
    for ([color, support] in ranked) {
        if (support < minimumSupport) break
        if (families.none { it.hueSeparationDegrees(color) < 19.0 }) families += color
        if (families.size == 3) break
    }

    val seed = artworkSeed.toLong() and 0xFFFFFFFFL
    val preferredHue =
        families.getOrNull((seed % families.size.coerceAtLeast(1)).toInt())?.hue
            ?: (listOf(333.0, 348.0, 5.0, 19.0, 34.0, 47.0)[(seed % 6L).toInt()] * PI / 180.0)
    // The small rotation gives similarly colored albums different warm accents,
    // without pushing them out of the red-to-orange/pink family.
    val rotation = ((seed / 7L % 13L).toDouble() - 6.0) * PI / 180.0
    val hue = preferredHue + rotation
    val chroma = 0.15 + (seed / 37L % 6L) * 0.008
    return Lab(0.69, cos(hue) * chroma, sin(hue) * chroma).toColor()
}

/**
 * Button fills are in the artwork's warm accent family rather than fixed rose. Keep the unchecked
 * fill visibly separate from primaryContainer (3:1), with a more saturated fill for the checked
 * state. Both heart icons remain legible.
 */
fun Color.favouriteButtonPalette(dark: Boolean, artworkAccent: Color): Pair<Color, Color> {
    val warm = artworkAccent.toLab()
    fun fill(source: Lab, preferredTone: Double, minimumContrast: Double): Color {
        val preferred = source.tone(preferredTone).toColor()
        if (preferred.contrastWith(this) >= minimumContrast) return preferred

        val limit = if (dark) 0.96 else 0.12
        val strongest = source.tone(limit).toColor()
        if (strongest.contrastWith(this) < minimumContrast) return strongest

        // Find the closest readable tone without dragging the warm accent
        // unnecessarily toward white or near-black.
        var low = min(preferredTone, limit)
        var high = max(preferredTone, limit)
        repeat(12) {
            val tone = (low + high) / 2.0
            val candidate = source.tone(tone).toColor()
            if (candidate.contrastWith(this) >= minimumContrast) {
                if (dark) high = tone else low = tone
            } else {
                if (dark) low = tone else high = tone
            }
        }
        return source.tone(if (dark) high else low).toColor()
    }

    val checkedTint = warm.withChroma(0.15, 0.21)
    val checked = fill(checkedTint, if (dark) 0.72 else 0.56, if (dark) 2.0 else 3.0)
    return Pair(checked, tintedForeground(checked, warm))
}

/**
 * Artwork palette rules:
 * 1. Primary and its container follow the strongest supported hue, even on mostly neutral art.
 * 2. Secondary is a brighter, muted version of that same family.
 * 3. Tertiary uses a small vivid artwork accent, or a stable per-cover seed; it contrasts with
 *    primary and always uses dark, artwork-tinted text. Surfaces are neutral shades of the
 *    displayed primary container. This only changes the player; the outer app theme is untouched.
 */
fun Palette?.artworkColorScheme(dark: Boolean, artworkSeed: Int = 0): ColorScheme =
    buildArtworkColorScheme(
        samples = samples(),
        dark = dark,
        artworkSeed = artworkSeed,
        applyMonochromeRestraint = true,
    )

/** Generate an Echo artwork-style theme from a single seed color without desaturating vibrant seeds. */
fun Color.echoColorScheme(dark: Boolean): ColorScheme {
    val lab = toLab()
    return buildArtworkColorScheme(
        samples = listOf(Sample(lab, 1000)),
        dark = dark,
        artworkSeed = toArgb(),
        applyMonochromeRestraint = lab.chroma < 0.015,
    )
}

/** Generate an Echo artwork-style theme seeded from platform system main colors. */
fun echoSystemColorScheme(
    primary: Color,
    secondary: Color?,
    tertiary: Color?,
    dark: Boolean,
): ColorScheme {
    val primaryLab = primary.toLab()
    val samples = buildList {
        add(Sample(primaryLab, 1000))
        secondary?.let { add(Sample(it.toLab(), 220)) }
        tertiary?.let { add(Sample(it.toLab(), 140)) }
    }
    return buildArtworkColorScheme(
        samples = samples,
        dark = dark,
        artworkSeed = primary.toArgb(),
        applyMonochromeRestraint = primaryLab.chroma < 0.015,
    )
}

/** Dominant hue seed extracted from a [Palette] for Material Kolor theme generators. */
fun Palette?.dominantSeedColor(fallback: Color = Primary): Color {
    val samples = samples()
    if (samples.isEmpty()) return fallback
    val analysis = samples.analyzeDominantSeed()
    val dominant = analysis.dominantHue ?: analysis.overall
    return dominant?.toColor() ?: fallback
}

private data class FixedToneSet(
    val fixed: Color,
    val fixedDim: Color,
    val onFixed: Color,
    val onFixedVariant: Color,
)

private fun Lab.toFixedToneSet(): FixedToneSet {
    val fixed = tone(0.87, 0.78).toColor()
    return FixedToneSet(
        fixed = fixed,
        fixedDim = tone(0.78, 0.88).toColor(),
        onFixed = tintedForeground(fixed, this, preferDark = true),
        onFixedVariant = tintedForeground(fixed, this, preferDark = true, preferredTone = 0.33),
    )
}

private fun ColorScheme.withArtworkRoles(
    primary: Role,
    primaryLab: Lab,
    secondary: Role,
    secondaryLab: Lab,
    tertiary: Role,
    tertiaryLab: Lab,
    dark: Boolean,
): ColorScheme {
    val primaryFixed = primaryLab.toFixedToneSet()
    val secondaryFixed = secondaryLab.toFixedToneSet()
    val tertiaryFixed = tertiaryLab.toFixedToneSet()
    return copy(
        primary = primary.color,
        onPrimary = primary.onColor,
        primaryContainer = primary.container,
        onPrimaryContainer = primary.onContainer,
        inversePrimary = primaryLab.tone(if (dark) 0.43 else 0.78).toColor(),
        secondary = secondary.color,
        onSecondary = secondary.onColor,
        secondaryContainer = secondary.container,
        onSecondaryContainer = secondary.onContainer,
        tertiary = tertiary.color,
        onTertiary = tertiary.onColor,
        tertiaryContainer = tertiary.container,
        onTertiaryContainer = tertiary.onContainer,
        primaryFixed = primaryFixed.fixed,
        primaryFixedDim = primaryFixed.fixedDim,
        onPrimaryFixed = primaryFixed.onFixed,
        onPrimaryFixedVariant = primaryFixed.onFixedVariant,
        secondaryFixed = secondaryFixed.fixed,
        secondaryFixedDim = secondaryFixed.fixedDim,
        onSecondaryFixed = secondaryFixed.onFixed,
        onSecondaryFixedVariant = secondaryFixed.onFixedVariant,
        tertiaryFixed = tertiaryFixed.fixed,
        tertiaryFixedDim = tertiaryFixed.fixedDim,
        onTertiaryFixed = tertiaryFixed.onFixed,
        onTertiaryFixedVariant = tertiaryFixed.onFixedVariant,
    )
}

private fun buildArtworkColorScheme(
    samples: List<Sample>,
    dark: Boolean,
    artworkSeed: Int,
    applyMonochromeRestraint: Boolean,
): ColorScheme {
    val analysis = samples.analyzeDominantSeed()
    val grayscale = analysis.grayscale
    val restraint = if (!applyMonochromeRestraint || samples.isEmpty()) 0.0 else samples.monochromeRestraint()
    val overall = analysis.overall ?: Primary.toLab()
    val mainSeed = analysis.mainSeed(overall)
    val hueReference =
        if (mainSeed.chroma >= 0.02) mainSeed
        else if (overall.chroma >= 0.02) overall else Primary.toLab()
    val mainColor =
        if (grayscale) Lab(mainSeed.l, 0.0, 0.0)
        else
            mainSeed
                .tinted(0.105, 0.21, hueReference)
                .blend(mainSeed.tinted(0.025, 0.085, hueReference), restraint)
    val mainTone = primaryContainerTone(dark, mainSeed.l)
    val mainContainer =
        if (dark || grayscale) mainColor.tone(mainTone, if (dark) 1.05 else 1.0).toColor()
        else {
            val containerChroma = (mainColor.chroma * 1.15).coerceAtMost(LIGHT_PRIMARY_CONTAINER_MAX_CHROMA)
            mainColor.withHueOffset(0.0, containerChroma).tone(mainTone).toColor()
        }

    val primaryLab =
        if (grayscale) mainColor
        else
            primaryNearContainer(mainColor, mainContainer)
                .blend(mainColor.withChroma(0.06, 0.11), restraint)
    val primary = primaryRole(primaryLab, mainContainer, mainColor, dark)
    // Secondary stays in the dominant color family; tertiary is an independent
    // small accent, seeded only when the artwork has no eligible accent.
    val secondaryLab = mainColor.muted(0.62)
    val secondary = mutedDominantSecondary(mainColor, primary.color, primary.container, dark)
    val tertiaryHints = samples.vibrantArtworkAccents(mainSeed, grayscale)
    val [tertiaryLab, tertiary] =
        contrastingTertiary(primary, primaryLab, tertiaryHints, dark, artworkSeed)

    // Keep the displayed primary container's hue in every neutral. Dark
    // surfaces sit below the container, while light surfaces stay nearly white
    // with only a subtle tint. Preserve a wider gap to surfaceVariant.
    val containerLab = primary.container.toLab()
    val neutral =
        if (grayscale) containerLab
        else if (dark) containerLab.muted(0.60)
        else containerLab.withChroma(0.055, 0.085).blend(containerLab.muted(0.65), restraint)
    val neutralStartTone =
        if (dark) (containerLab.l - 0.11).coerceIn(0.15, 0.19)
        else (containerLab.l + 0.14).coerceIn(0.94, 0.97)
    var darkestLightTone = (containerLab.l - 0.06).coerceIn(0.72, 0.78)
    if (!dark) {
        // onSurface is reused on elevated surfaces: keep even the darkest
        // light-mode shade readable with black foreground text.
        while (
            Color.Black.contrastWith(neutral.tone(darkestLightTone).toColor()) < 4.5
        ) darkestLightTone += 0.005
    }
    val neutralEndTone =
        if (dark) (containerLab.l + 0.035).coerceIn(0.29, 0.34) else darkestLightTone

    fun surface(level: Double) =
        neutral.tone(neutralStartTone + (neutralEndTone - neutralStartTone) * level).toColor()

    val background = surface(if (dark) 0.10 else 0.06)
    val surface = surface(if (dark) 0.18 else 0.16)
    // Push the variant toward the opposite end of the neutral ramp, making it
    // visibly distinct from surface instead of a near-identical adjacent shade.
    val surfaceVariant = surface(if (dark) 0.92 else 0.90)
    // Inverse colors must remain on the opposite side of the luminance range.
    val inverseSurface = neutral.tone(if (dark) 0.87 else 0.25).toColor()

    val defaults = if (dark) darkColorScheme() else lightColorScheme()
    return defaults
        .withArtworkRoles(
            primary = primary,
            primaryLab = primaryLab,
            secondary = secondary,
            secondaryLab = secondaryLab,
            tertiary = tertiary,
            tertiaryLab = tertiaryLab,
            dark = dark,
        )
        .copy(
            background = background,
            onBackground = tintedForeground(background, neutral),
            surface = surface,
            onSurface = tintedForeground(surface, neutral),
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = tintedForeground(surfaceVariant, neutral),
            surfaceTint = primary.color,
            surfaceDim = surface(if (dark) 0.05 else 0.92),
            surfaceBright = surface(if (dark) 0.96 else 0.02),
            surfaceContainerLowest = surface(0.0),
            surfaceContainerLow = surface(0.25),
            surfaceContainer = surface(0.50),
            surfaceContainerHigh = surface(0.75),
            surfaceContainerHighest = surface(1.0),
            inverseSurface = inverseSurface,
            inverseOnSurface = tintedForeground(inverseSurface, neutral),
            outline = neutral.tone(if (dark) 0.58 else 0.43).toColor(),
            outlineVariant = neutral.tone(if (dark) 0.43 else 0.61).toColor(),
            onError = tintedForeground(defaults.error, defaults.error.toLab()),
            onErrorContainer = tintedForeground(defaults.errorContainer, defaults.error.toLab()),
        )
}

/** Artwork accents for app surfaces; never synthesize a second set of surface colors. */
internal fun Palette.surfaceArtworkTheme(
    dark: Boolean,
    appScheme: ColorScheme,
    artworkSeed: Int,
): ArtworkTheme {
    val samples = samples()
    val analysis = samples.analyzeDominantSeed()
    val grayscale = analysis.grayscale
    val surface = appScheme.surface.toLab()
    val dominant = analysis.mainSeed(surface)
    // Near-neutral surfaces have an unreliable hue. Their low chroma still restrains
    // saturation, but must not rotate an artwork toward an incidental RGB cast.
    val surfaceStrength = ((surface.chroma - 0.004) / 0.036).coerceIn(0.0, 1.0)

    fun harmonize(source: Lab, maxRotation: Double = 32.0): Lab {
        if (source.chroma < 0.012) return surface.muted(0.75).tone(source.l)
        val delta = atan2(sin(surface.hue - source.hue), cos(surface.hue - source.hue))
        val rotation = (delta * 180.0 / PI * 0.45 * surfaceStrength)
            .coerceIn(-maxRotation, maxRotation)
        val surfaceWeight = 0.22 + 0.18 * surfaceStrength
        val chroma = (source.chroma * (1.0 - surfaceWeight) +
                (surface.chroma * 2.2).coerceAtMost(0.16) * surfaceWeight).coerceAtMost(0.19)
        // Rotate in polar OKLab: mixing complementary RGB/Cartesian colors would
        // destroy the cover's hue and produce a muddy intermediate.
        return source.withHueOffset(rotation, chroma)
    }

    val surfaces = listOf(
        appScheme.surface, appScheme.surfaceContainer, appScheme.surfaceContainerHigh,
        appScheme.surfaceContainerHighest,
    )
    val main = harmonize(
        if (grayscale) Lab(dominant.l, 0.0, 0.0)
        // Primary is an accent on a neutral surface, so it can carry more of
        // the artwork's color than a full-page colorful background can.
        else dominant.withHueOffset(0.0, (dominant.chroma * 1.5).coerceIn(0.13, 0.26)),
    )
    val primary = surfaceArtworkRole(
        main,
        surfaces,
        dark,
        containerForegroundChromaScale = PRIMARY_CONTAINER_FOREGROUND_CHROMA_SCALE,
    )
    val secondaryLab = harmonize(dominant.muted(if (grayscale) 0.0 else 0.48))
    val secondary = surfaceArtworkRole(secondaryLab, surfaces, dark, primary.color)
    // Reuse coherent accent-family selection without computing an unused dark/light Role.
    val [selectedTint, _] = selectContrastingTertiaryTint(
        primary, main, samples.vibrantArtworkAccents(dominant, grayscale), dark, artworkSeed,
    )
    val accent = selectedTint.softenedTertiaryTint(dark)
    val tertiaryLab = harmonize(accent, maxRotation = 22.0)
    val tertiary = surfaceArtworkRole(tertiaryLab, surfaces, dark, primary.color)
    return ArtworkTheme(
        appScheme.withArtworkRoles(
            primary = primary,
            primaryLab = main,
            secondary = secondary,
            secondaryLab = secondaryLab,
            tertiary = tertiary,
            tertiaryLab = tertiaryLab,
            dark = dark,
        ),
        // Keep the favourite recognizable as a warm accent while tempering its
        // saturation for the same surface as the rest of the controls.
        harmonize(favouriteArtworkAccent(artworkSeed).toLab(), maxRotation = 12.0).toColor(),
    )
}

/** Select tones against the real surfaces, not an artwork-generated container. */
private fun surfaceArtworkRole(
    source: Lab,
    surfaces: List<Color>,
    dark: Boolean,
    adjacent: Color? = null,
    containerForegroundChromaScale: Double = 1.0,
): Role {
    var chosen = source.tone(if (dark) 0.84 else 0.43).toColor()
    var bestScore = Double.MAX_VALUE
    for (step in 0..88) {
        val tone = 0.08 + step * 0.01
        val candidate = source.tone(tone).toColor()
        val contrast = surfaces.minOf { candidate.contrastWith(it) }
        val displayed = candidate.toLab()
        val distance = adjacent?.let { displayed.distance(it.toLab()) } ?: 1.0
        val score = (4.5 - contrast).coerceAtLeast(0.0) * 100.0 +
                (0.065 - distance).coerceAtLeast(0.0) * 6.0 +
                (source.chroma - displayed.chroma).coerceAtLeast(0.0) * 3.0 +
                abs(tone - if (dark) 0.84 else 0.43)
        if (score < bestScore) {
            chosen = candidate
            bestScore = score
        }
    }
    val surfaceTone = surfaces.first().toLab().l
    val containerTone = if (dark) (surfaceTone + 0.13).coerceIn(0.24, 0.38)
    else (surfaceTone - 0.12).coerceIn(0.82, 0.91)
    val container = source.tone(containerTone, 0.55).toColor()
    return Role(
        chosen, tintedForeground(chosen, source),
        container,
        tintedForeground(
            container,
            source,
            minimumContrast = 5.0,
            chromaScale = containerForegroundChromaScale,
        ),
    )
}

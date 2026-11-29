package dev.brahmkshatriya.echo.app.platform

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.fonts.Font as AndroidFont
import android.graphics.fonts.FontFamily as AndroidFontFamily
import android.graphics.fonts.FontVariationAxis
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val GoogleSansFlexAssetPath =
    "composeResources/echo.client.generated.resources/font/GoogleSansFlex.ttf"

private var variableLyricsAndroidBaseTypeface: Typeface? = null
private var variableLyricsAndroidBaseFont: AndroidFont? = null
private val variableLyricsAndroidTypefaces = mutableMapOf<Int, Typeface>()
private val variableTextAndroidUniformTypefaces = mutableMapOf<Int, Typeface>()

private fun variableLyricsFontKey(weight: Int, roundness: Int): Int = (weight shl 8) or roundness

private fun variableTextUniformFontKey(weight: Int, width: Int): Int = (weight shl 9) or width

@Composable
actual fun VariableText(
    modifier: Modifier,
    text: String,
    peakPosition: () -> Float?,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    glyphPeakPositions: FloatArray?,
    glyphRightPositions: FloatArray?,
    horizontalRevealPosition: (() -> Float?)?,
    bloom: (() -> LyricsBloom?)?,
    horizontalRevealFeather: Float,
    unrevealedAlpha: () -> Float,
    offsetX: Float,
    offsetY: Float,
    color: Color,
    fontSize: TextUnit,
    uniformWeight: (() -> Float)?,
    uniformWidth: (() -> Float)?,
    fontScale: () -> Float,
    scaleFromBottom: Boolean,
    uniformLines: (() -> List<String>)?,
    lineHeight: TextUnit,
) {
    if (remember(text) { requiresShapedVariableText(text) }) {
        ShapedVariableText(
            text,
            peakPosition,
            glyphXPositions,
            glyphBaselines,
            glyphPeakPositions,
            horizontalRevealPosition,
            bloom,
            unrevealedAlpha,
            offsetX,
            offsetY,
            color,
            fontSize,
            uniformWeight,
            uniformWidth,
            fontScale,
            scaleFromBottom,
            uniformLines,
            lineHeight,
            modifier,
        )
        return
    }
    val assets = LocalContext.current.assets
    val density = LocalDensity.current
    val fontSizePx = with(density) { if (fontSize.isSp) fontSize.toPx() else 16.sp.toPx() }
    val lineHeightPx = with(density) { if (lineHeight.isSp) lineHeight.toPx() else fontSizePx }
    val glyphTexts = remember(text) { text.map { it.toString() } }
    val cache = remember(assets, fontSizePx) { VariableLyricsAndroidFontCache(assets, fontSizePx) }
    val frameFonts = remember(text, cache) { arrayOfNulls<VariableLyricsAndroidFont>(text.length) }

    Canvas(modifier) {
        if (glyphTexts.isEmpty()) return@Canvas

        val lastPosition = glyphTexts.lastIndex.toFloat()
        val resolvedScale = fontScale().coerceAtLeast(0f)
        cache.drawPaint.color = color.toArgb()
        cache.drawPaint.textSize = fontSizePx * resolvedScale
        cache.drawPaint.textScaleX = 1f

        if (uniformWeight != null || uniformWidth != null) {
            val weight =
                (((uniformWeight?.invoke() ?: 400f) / 8f).roundToInt() * 8).coerceIn(1, 1000)
            val width = (uniformWidth?.invoke() ?: 100f).roundToInt().coerceIn(25, 200)
            cache.drawPaint.typeface = cache.uniformTypeface(weight, width)
            if (Build.VERSION.SDK_INT < 31) cache.drawPaint.textScaleX = width / 100f
            cache.drawPaint.alpha = 255
            val baseline = glyphBaselines.firstOrNull() ?: 0f
            val baselineY =
                if (scaleFromBottom)
                    size.height - (size.height - offsetY - baseline) * resolvedScale
                else offsetY + baseline * resolvedScale
            val firstX = glyphXPositions.firstOrNull() ?: 0f
            val drawX = offsetX + firstX
            val lines = uniformLines?.invoke() ?: listOf(text)
            lines.forEachIndexed { index, line ->
                drawContext.canvas.nativeCanvas.drawText(
                    line,
                    drawX,
                    baselineY + index * lineHeightPx * resolvedScale,
                    cache.drawPaint,
                )
            }
            return@Canvas
        }

        val peakPosition = peakPosition()
        val revealPosition = horizontalRevealPosition?.invoke()
        if (peakPosition != null && revealPosition != null) {
            frameFonts.fill(null)
            fun peakPositionFor(index: Int) =
                glyphPeakPositions?.getOrNull(index) ?: index.toFloat()

            // The base, reveal and halo all draw the same glyph shape. Resolve
            // its animated font once per frame, including every halo ring.
            fun fontFor(index: Int) =
                frameFonts[index]
                    ?: cache
                        .fontFor(
                            position = peakPositionFor(index),
                            peakPosition = peakPosition,
                            lastPosition = lastPosition,
                        )
                        .also { frameFonts[index] = it }

            fun drawGlyph(index: Int, alpha: Float) {
                cache.drawPaint.typeface = fontFor(index).typeface
                cache.drawPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                drawContext.canvas.nativeCanvas.drawText(
                    glyphTexts[index],
                    offsetX + glyphXPositions.getOrElse(index) { 0f },
                    offsetY + glyphBaselines.getOrElse(index) { 0f },
                    cache.drawPaint,
                )
            }

            fun drawBloom() {
                val state = bloom?.invoke() ?: return
                val strength = state.strength.coerceIn(0f, 1f)
                if (strength <= 0.001f) return

                val start = state.startPosition.coerceIn(0, glyphTexts.size)
                val end = state.endPositionExclusive.coerceIn(start, glyphTexts.size)
                if (start >= end) return

                cache.drawPaint.shader = null
                cache.drawPaint.color = state.color.takeOrElse { Color.White }.toArgb()

                fun drawRing(radius: Float, alpha: Float) {
                    cache.drawPaint.alpha = (alpha * strength * 255f).roundToInt().coerceIn(0, 255)
                    repeat(8) { step ->
                        val angle = step * (2f * PI.toFloat() / 8f)
                        val dx = cos(angle) * radius
                        val dy = sin(angle) * radius
                        for (index in start until end) {
                            cache.drawPaint.typeface = fontFor(index).typeface
                            drawContext.canvas.nativeCanvas.drawText(
                                glyphTexts[index],
                                offsetX + glyphXPositions.getOrElse(index) { 0f } + dx,
                                offsetY + glyphBaselines.getOrElse(index) { 0f } + dy,
                                cache.drawPaint,
                            )
                        }
                    }
                }

                drawRing(fontSizePx * 0.11f, 0.025f)
                drawRing(fontSizePx * 0.055f, 0.045f)
                cache.drawPaint.alpha = (0.08f * strength * 255f).roundToInt().coerceIn(0, 255)
                for (index in start until end) {
                    cache.drawPaint.typeface = fontFor(index).typeface
                    drawContext.canvas.nativeCanvas.drawText(
                        glyphTexts[index],
                        offsetX + glyphXPositions.getOrElse(index) { 0f },
                        offsetY + glyphBaselines.getOrElse(index) { 0f },
                        cache.drawPaint,
                    )
                }
                cache.drawPaint.color = color.toArgb()
            }

            drawBloom()
            cache.drawPaint.shader = null
            val baseAlpha = unrevealedAlpha().coerceIn(0f, 1f)
            glyphTexts.indices.forEach { index -> drawGlyph(index, baseAlpha) }

            val clampedReveal = revealPosition.coerceIn(0f, glyphTexts.size.toFloat())
            if (clampedReveal >= glyphTexts.size.toFloat()) {
                glyphTexts.indices.forEach { index -> drawGlyph(index, 1f) }
                return@Canvas
            }

            val currentIndex = clampedReveal.toInt().coerceIn(0, glyphTexts.lastIndex)
            val fraction = (clampedReveal - currentIndex).coerceIn(0f, 1f)
            val currentBaseline = glyphBaselines.getOrElse(currentIndex) { 0f }

            glyphTexts.indices.forEach { index ->
                if (
                    index < currentIndex &&
                        glyphBaselines.getOrElse(index) { 0f } != currentBaseline
                )
                    drawGlyph(index, 1f)
            }

            val left = offsetX + glyphXPositions.getOrElse(currentIndex) { 0f }
            val right =
                offsetX +
                    (glyphRightPositions?.getOrNull(currentIndex)
                        ?: glyphXPositions.getOrNull(currentIndex + 1)
                        ?: (glyphXPositions.getOrElse(currentIndex) { 0f } + fontSizePx * 0.55f))
            val revealX = left + (right - left).coerceAtLeast(0f) * fraction
            val feather = fontSizePx * horizontalRevealFeather.coerceAtLeast(0f)
            cache.drawPaint.shader =
                LinearGradient(
                    revealX - feather * 0.5f,
                    0f,
                    revealX + feather * 0.5f,
                    0f,
                    color.toArgb(),
                    color.copy(alpha = 0f).toArgb(),
                    Shader.TileMode.CLAMP,
                )
            cache.drawPaint.alpha = 255
            glyphTexts.indices.forEach { index ->
                if (glyphBaselines.getOrElse(index) { 0f } == currentBaseline) {
                    cache.drawPaint.typeface = fontFor(index).typeface
                    drawContext.canvas.nativeCanvas.drawText(
                        glyphTexts[index],
                        offsetX + glyphXPositions.getOrElse(index) { 0f },
                        offsetY + glyphBaselines.getOrElse(index) { 0f },
                        cache.drawPaint,
                    )
                }
            }
            cache.drawPaint.shader = null
            return@Canvas
        }

        if (peakPosition == null) {
            cache.drawPaint.typeface = cache.staticFont.typeface
            cache.drawPaint.alpha = 255
            glyphTexts.forEachIndexed { index, glyph ->
                drawContext.canvas.nativeCanvas.drawText(
                    glyph,
                    offsetX + glyphXPositions.getOrElse(index) { 0f },
                    offsetY + glyphBaselines.getOrElse(index) { 0f },
                    cache.drawPaint,
                )
            }
            return@Canvas
        }

        glyphTexts.forEachIndexed { index, glyph ->
            val position = glyphPeakPositions?.getOrNull(index) ?: index.toFloat()
            val font =
                cache.fontFor(
                    position = position,
                    peakPosition = peakPosition,
                    lastPosition = lastPosition,
                )
            cache.drawPaint.typeface = font.typeface
            val alpha =
                lyricsAlphaAt(
                    position = position,
                    peakPosition = peakPosition,
                    quantizedWeight = font.weight,
                )
            cache.drawPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
            drawContext.canvas.nativeCanvas.drawText(
                glyph,
                offsetX + glyphXPositions.getOrElse(index) { 0f },
                offsetY + glyphBaselines.getOrElse(index) { 0f },
                cache.drawPaint,
            )
        }
    }
}

private class VariableLyricsAndroidFontCache(
    private val assets: android.content.res.AssetManager,
    fontSize: Float,
) {
    private val fonts = mutableMapOf<Int, VariableLyricsAndroidFont>()
    val staticFont by
        lazy(LazyThreadSafetyMode.NONE) {
            fontFor(weight = LyricsMinWeight.toInt(), roundness = LyricsMaxRoundness.toInt())
        }
    val drawPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = fontSize
            isSubpixelText = true
            isLinearText = true
            hinting = Paint.HINTING_OFF
        }

    fun uniformTypeface(weight: Int, width: Int): Typeface =
        variableTextAndroidUniformTypeface(
            assets = assets,
            key = variableTextUniformFontKey(weight, width),
            weight = weight,
            width = width,
        )

    fun fontFor(
        position: Float,
        peakPosition: Float,
        lastPosition: Float,
    ): VariableLyricsAndroidFont {
        val weight = quantizeLyricsWeight(lyricsWeightAt(position, peakPosition, lastPosition))
        val roundness =
            lyricsRoundnessAt(position, peakPosition, weight)
                .roundToInt()
                .coerceIn(0, LyricsMaxRoundness.toInt())
        return fontFor(weight, roundness)
    }

    private fun fontFor(weight: Int, roundness: Int): VariableLyricsAndroidFont {
        val key = variableLyricsFontKey(weight, roundness)
        return fonts.getOrPut(key) {
            VariableLyricsAndroidFont(
                weight = weight,
                typeface =
                    variableLyricsAndroidTypeface(
                        assets = assets,
                        key = key,
                        weight = weight,
                        roundness = roundness,
                    ),
            )
        }
    }
}

private data class VariableLyricsAndroidFont(val weight: Int, val typeface: Typeface)

private fun variableLyricsAndroidTypeface(
    assets: android.content.res.AssetManager,
    key: Int,
    weight: Int,
    roundness: Int,
): Typeface =
    variableLyricsAndroidTypefaces.getOrPut(key) {
        when {
            Build.VERSION.SDK_INT >= 31 -> {
                val baseFont =
                    variableLyricsAndroidBaseFont
                        ?: AndroidFont.Builder(assets, GoogleSansFlexAssetPath).build().also {
                            variableLyricsAndroidBaseFont = it
                        }
                val variableFont =
                    AndroidFont.Builder(baseFont)
                        .setWeight(weight)
                        .setFontVariationSettings(
                            arrayOf(
                                FontVariationAxis("wght", weight.toFloat()),
                                FontVariationAxis("ROND", roundness.toFloat()),
                            )
                        )
                        .build()
                val family = AndroidFontFamily.Builder(variableFont).build()
                Typeface.CustomFallbackBuilder(family).build()
            }

            Build.VERSION.SDK_INT >= 28 -> {
                val baseTypeface =
                    variableLyricsAndroidBaseTypeface
                        ?: Typeface.createFromAsset(assets, GoogleSansFlexAssetPath).also {
                            variableLyricsAndroidBaseTypeface = it
                        }
                Typeface.create(baseTypeface, weight, false)
            }

            else ->
                variableLyricsAndroidBaseTypeface
                    ?: Typeface.createFromAsset(assets, GoogleSansFlexAssetPath).also {
                        variableLyricsAndroidBaseTypeface = it
                    }
        }
    }

private fun variableTextAndroidUniformTypeface(
    assets: android.content.res.AssetManager,
    key: Int,
    weight: Int,
    width: Int,
): Typeface =
    variableTextAndroidUniformTypefaces.getOrPut(key) {
        when {
            Build.VERSION.SDK_INT >= 31 -> {
                val baseFont =
                    variableLyricsAndroidBaseFont
                        ?: AndroidFont.Builder(assets, GoogleSansFlexAssetPath).build().also {
                            variableLyricsAndroidBaseFont = it
                        }
                val variableFont =
                    AndroidFont.Builder(baseFont)
                        .setWeight(weight)
                        .setFontVariationSettings(
                            arrayOf(
                                FontVariationAxis("wght", weight.toFloat()),
                                FontVariationAxis("wdth", width.toFloat()),
                            )
                        )
                        .build()
                val family = AndroidFontFamily.Builder(variableFont).build()
                Typeface.CustomFallbackBuilder(family).build()
            }

            Build.VERSION.SDK_INT >= 28 -> {
                val baseTypeface =
                    variableLyricsAndroidBaseTypeface
                        ?: Typeface.createFromAsset(assets, GoogleSansFlexAssetPath).also {
                            variableLyricsAndroidBaseTypeface = it
                        }
                Typeface.create(baseTypeface, weight, false)
            }

            else ->
                variableLyricsAndroidBaseTypeface
                    ?: Typeface.createFromAsset(assets, GoogleSansFlexAssetPath).also {
                        variableLyricsAndroidBaseTypeface = it
                    }
        }
    }

package dev.brahmkshatriya.echo.app.platform

import android.content.res.AssetManager
import android.graphics.Canvas as AndroidCanvas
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
import kotlin.math.roundToInt

private const val GOOGLE_SANS_FLEX_ASSET_PATH =
    "composeResources/echo.client.generated.resources/font/GoogleSansFlex.ttf"

private var variableLyricsAndroidBaseTypeface: Typeface? = null
private var variableLyricsAndroidBaseFont: AndroidFont? = null
private val variableLyricsAndroidTypefaces = LinkedHashMap<Int, Typeface>()
private val variableTextAndroidUniformTypefaces = LinkedHashMap<Int, Typeface>()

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
    uniformAccentStart: Int,
    uniformAccentColor: Color,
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
            uniformAccentStart,
            uniformAccentColor,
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
        val nativeCanvas = drawContext.canvas.nativeCanvas
        cache.drawPaint.color = color.toArgb()
        cache.drawPaint.textSize = fontSizePx * resolvedScale
        cache.drawPaint.textScaleX = 1f

        if (uniformWeight != null || uniformWidth != null) {
            drawUniformAndroidText(
                canvas = nativeCanvas,
                cache = cache,
                text = text,
                canvasHeight = size.height,
                lineHeightPx = lineHeightPx,
                resolvedScale = resolvedScale,
                scaleFromBottom = scaleFromBottom,
                offsetX = offsetX,
                offsetY = offsetY,
                glyphXPositions = glyphXPositions,
                glyphBaselines = glyphBaselines,
                color = color,
                uniformWeight = uniformWeight,
                uniformWidth = uniformWidth,
                uniformLines = uniformLines,
                uniformAccentStart = uniformAccentStart,
                uniformAccentColor = uniformAccentColor,
            )
            return@Canvas
        }

        val resolvedPeak = peakPosition()
        val revealPosition = horizontalRevealPosition?.invoke()
        if (resolvedPeak != null && revealPosition != null) {
            drawRevealAndroidText(
                canvas = nativeCanvas,
                cache = cache,
                frameFonts = frameFonts,
                glyphTexts = glyphTexts,
                glyphXPositions = glyphXPositions,
                glyphBaselines = glyphBaselines,
                glyphPeakPositions = glyphPeakPositions,
                glyphRightPositions = glyphRightPositions,
                peakPosition = resolvedPeak,
                lastPosition = lastPosition,
                revealPosition = revealPosition,
                bloom = bloom?.invoke(),
                horizontalRevealFeather = horizontalRevealFeather,
                baseAlpha = unrevealedAlpha().coerceIn(0f, 1f),
                offsetX = offsetX,
                offsetY = offsetY,
                color = color,
                fontSizePx = fontSizePx,
            )
            return@Canvas
        }

        if (resolvedPeak == null) {
            drawStaticAndroidText(
                canvas = nativeCanvas,
                cache = cache,
                glyphTexts = glyphTexts,
                glyphXPositions = glyphXPositions,
                glyphBaselines = glyphBaselines,
                offsetX = offsetX,
                offsetY = offsetY,
            )
            return@Canvas
        }

        drawAnimatedAndroidText(
            canvas = nativeCanvas,
            cache = cache,
            glyphTexts = glyphTexts,
            glyphXPositions = glyphXPositions,
            glyphBaselines = glyphBaselines,
            glyphPeakPositions = glyphPeakPositions,
            peakPosition = resolvedPeak,
            lastPosition = lastPosition,
            offsetX = offsetX,
            offsetY = offsetY,
        )
    }
}

private fun drawUniformAndroidText(
    canvas: AndroidCanvas,
    cache: VariableLyricsAndroidFontCache,
    text: String,
    canvasHeight: Float,
    lineHeightPx: Float,
    resolvedScale: Float,
    scaleFromBottom: Boolean,
    offsetX: Float,
    offsetY: Float,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    color: Color,
    uniformWeight: (() -> Float)?,
    uniformWidth: (() -> Float)?,
    uniformLines: (() -> List<String>)?,
    uniformAccentStart: Int,
    uniformAccentColor: Color,
) {
    val weight = quantizeUniformWeight(uniformWeight?.invoke() ?: 400f)
    val width = clampUniformWidth(uniformWidth?.invoke() ?: 100f)
    cache.drawPaint.typeface = cache.uniformTypeface(weight, width)
    if (Build.VERSION.SDK_INT < 31) cache.drawPaint.textScaleX = width / 100f
    cache.drawPaint.alpha = 255
    val baseline = glyphBaselines.firstOrNull() ?: 0f
    val baselineY = resolveUniformBaselineY(canvasHeight, offsetY, baseline, resolvedScale, scaleFromBottom)
    val drawX = offsetX + (glyphXPositions.firstOrNull() ?: 0f)
    val lines = uniformLines?.invoke() ?: listOf(text)
    val baseArgb = color.toArgb()
    val accentArgb = if (uniformAccentColor != Color.Unspecified) uniformAccentColor.toArgb() else baseArgb
    lines.forEachIndexed { index, line ->
        val splitAt = splitLineForAccent(text, lines, index, uniformAccentStart)
        drawUniformAndroidLine(
            canvas = canvas,
            paint = cache.drawPaint,
            line = line,
            drawX = drawX,
            y = baselineY + index * lineHeightPx * resolvedScale,
            splitAt = splitAt,
            baseArgb = baseArgb,
            accentArgb = accentArgb,
        )
    }
    cache.drawPaint.color = baseArgb
}

private fun drawRevealAndroidText(
    canvas: AndroidCanvas,
    cache: VariableLyricsAndroidFontCache,
    frameFonts: Array<VariableLyricsAndroidFont?>,
    glyphTexts: List<String>,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    glyphPeakPositions: FloatArray?,
    glyphRightPositions: FloatArray?,
    peakPosition: Float,
    lastPosition: Float,
    revealPosition: Float,
    bloom: LyricsBloom?,
    horizontalRevealFeather: Float,
    baseAlpha: Float,
    offsetX: Float,
    offsetY: Float,
    color: Color,
    fontSizePx: Float,
) {
    frameFonts.fill(null)
    fun typefaceFor(index: Int): Typeface {
        val resolved = frameFonts[index] ?: cache.fontFor(
            position = glyphPeakPositions?.getOrNull(index) ?: index.toFloat(),
            peakPosition = peakPosition,
            lastPosition = lastPosition,
        ).also { frameFonts[index] = it }
        return resolved.typeface
    }

    if (bloom != null) {
        drawAndroidBloom(
            canvas = canvas,
            paint = cache.drawPaint,
            bloom = bloom,
            glyphTexts = glyphTexts,
            glyphXPositions = glyphXPositions,
            glyphBaselines = glyphBaselines,
            offsetX = offsetX,
            offsetY = offsetY,
            fontSizePx = fontSizePx,
            restoreColor = color,
            typefaceFor = ::typefaceFor,
        )
    }

    cache.drawPaint.shader = null
    drawAndroidGlyphRange(canvas, cache.drawPaint, glyphTexts, glyphXPositions, glyphBaselines, offsetX, offsetY, baseAlpha, ::typefaceFor)

    val clampedReveal = revealPosition.coerceIn(0f, glyphTexts.size.toFloat())
    if (clampedReveal >= glyphTexts.size.toFloat()) {
        drawAndroidGlyphRange(canvas, cache.drawPaint, glyphTexts, glyphXPositions, glyphBaselines, offsetX, offsetY, 1f, ::typefaceFor)
        return
    }

    val geom = computeHorizontalRevealGeometry(
        clampedReveal = clampedReveal,
        glyphCount = glyphTexts.size,
        glyphXPositions = glyphXPositions,
        glyphBaselines = glyphBaselines,
        glyphRightPositions = glyphRightPositions,
        offsetX = offsetX,
        fontSizePx = fontSizePx,
        horizontalRevealFeather = horizontalRevealFeather,
    )

    cache.drawPaint.alpha = 255
    for (index in 0 until geom.currentIndex) {
        if (glyphBaselines.getOrElse(index) { 0f } != geom.currentBaseline) {
            cache.drawPaint.typeface = typefaceFor(index)
            canvas.drawText(
                glyphTexts[index],
                offsetX + glyphXPositions.getOrElse(index) { 0f },
                offsetY + glyphBaselines.getOrElse(index) { 0f },
                cache.drawPaint,
            )
        }
    }

    cache.drawPaint.shader = LinearGradient(
        geom.revealX - geom.feather * 0.5f,
        0f,
        geom.revealX + geom.feather * 0.5f,
        0f,
        color.toArgb(),
        color.copy(alpha = 0f).toArgb(),
        Shader.TileMode.CLAMP,
    )
    try {
        cache.drawPaint.alpha = 255
        for (index in glyphTexts.indices) {
            if (glyphBaselines.getOrElse(index) { 0f } == geom.currentBaseline) {
                cache.drawPaint.typeface = typefaceFor(index)
                canvas.drawText(
                    glyphTexts[index],
                    offsetX + glyphXPositions.getOrElse(index) { 0f },
                    offsetY + glyphBaselines.getOrElse(index) { 0f },
                    cache.drawPaint,
                )
            }
        }
    } finally {
        cache.drawPaint.shader = null
    }
}

private fun drawAndroidGlyphRange(
    canvas: AndroidCanvas,
    paint: Paint,
    glyphTexts: List<String>,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    offsetX: Float,
    offsetY: Float,
    alpha: Float,
    typefaceFor: (Int) -> Typeface,
) {
    paint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
    for (index in glyphTexts.indices) {
        paint.typeface = typefaceFor(index)
        canvas.drawText(
            glyphTexts[index],
            offsetX + glyphXPositions.getOrElse(index) { 0f },
            offsetY + glyphBaselines.getOrElse(index) { 0f },
            paint,
        )
    }
}

private fun drawAndroidBloom(
    canvas: AndroidCanvas,
    paint: Paint,
    bloom: LyricsBloom,
    glyphTexts: List<String>,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    offsetX: Float,
    offsetY: Float,
    fontSizePx: Float,
    restoreColor: Color,
    typefaceFor: (Int) -> Typeface,
) {
    val strength = bloom.strength.coerceIn(0f, 1f)
    if (strength <= 0.001f) return
    val start = bloom.startPosition.coerceIn(0, glyphTexts.size)
    val end = bloom.endPositionExclusive.coerceIn(start, glyphTexts.size)
    if (start >= end) return

    paint.shader = null
    paint.color = bloom.color.takeOrElse { Color.White }.toArgb()
    drawAndroidBloomRing(canvas, paint, glyphTexts, glyphXPositions, glyphBaselines, start, end, offsetX, offsetY, fontSizePx * 0.11f, 0.025f * strength, typefaceFor)
    drawAndroidBloomRing(canvas, paint, glyphTexts, glyphXPositions, glyphBaselines, start, end, offsetX, offsetY, fontSizePx * 0.055f, 0.045f * strength, typefaceFor)
    paint.alpha = (0.08f * strength * 255f).roundToInt().coerceIn(0, 255)
    for (index in start until end) {
        paint.typeface = typefaceFor(index)
        canvas.drawText(
            glyphTexts[index],
            offsetX + glyphXPositions.getOrElse(index) { 0f },
            offsetY + glyphBaselines.getOrElse(index) { 0f },
            paint,
        )
    }
    paint.color = restoreColor.toArgb()
}

private fun drawAndroidBloomRing(
    canvas: AndroidCanvas,
    paint: Paint,
    glyphTexts: List<String>,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    start: Int,
    end: Int,
    offsetX: Float,
    offsetY: Float,
    radius: Float,
    alpha: Float,
    typefaceFor: (Int) -> Typeface,
) {
    paint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
    for (step in 0 until BLOOM_RING_STEPS) {
        val dx = BLOOM_RING_COS[step] * radius
        val dy = BLOOM_RING_SIN[step] * radius
        for (index in start until end) {
            paint.typeface = typefaceFor(index)
            canvas.drawText(
                glyphTexts[index],
                offsetX + glyphXPositions.getOrElse(index) { 0f } + dx,
                offsetY + glyphBaselines.getOrElse(index) { 0f } + dy,
                paint,
            )
        }
    }
}

private fun drawStaticAndroidText(
    canvas: AndroidCanvas,
    cache: VariableLyricsAndroidFontCache,
    glyphTexts: List<String>,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    offsetX: Float,
    offsetY: Float,
) {
    cache.drawPaint.typeface = cache.staticFont.typeface
    cache.drawPaint.alpha = 255
    glyphTexts.forEachIndexed { index, glyph ->
        canvas.drawText(
            glyph,
            offsetX + glyphXPositions.getOrElse(index) { 0f },
            offsetY + glyphBaselines.getOrElse(index) { 0f },
            cache.drawPaint,
        )
    }
}

private fun drawAnimatedAndroidText(
    canvas: AndroidCanvas,
    cache: VariableLyricsAndroidFontCache,
    glyphTexts: List<String>,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    glyphPeakPositions: FloatArray?,
    peakPosition: Float,
    lastPosition: Float,
    offsetX: Float,
    offsetY: Float,
) {
    glyphTexts.forEachIndexed { index, glyph ->
        val position = glyphPeakPositions?.getOrNull(index) ?: index.toFloat()
        val font = cache.fontFor(
            position = position,
            peakPosition = peakPosition,
            lastPosition = lastPosition,
        )
        cache.drawPaint.typeface = font.typeface
        val alpha = lyricsAlphaAt(
            position = position,
            peakPosition = peakPosition,
            quantizedWeight = font.weight,
        )
        cache.drawPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawText(
            glyph,
            offsetX + glyphXPositions.getOrElse(index) { 0f },
            offsetY + glyphBaselines.getOrElse(index) { 0f },
            cache.drawPaint,
        )
    }
}

private fun drawUniformAndroidLine(
    canvas: AndroidCanvas,
    paint: Paint,
    line: String,
    drawX: Float,
    y: Float,
    splitAt: Int,
    baseArgb: Int,
    accentArgb: Int,
) {
    if (splitAt >= line.length || accentArgb == baseArgb) {
        paint.color = baseArgb
        canvas.drawText(line, drawX, y, paint)
        return
    }
    if (splitAt <= 0) {
        paint.color = accentArgb
        canvas.drawText(line, drawX, y, paint)
        return
    }
    val prefix = line.substring(0, splitAt)
    val suffix = line.substring(splitAt)
    paint.color = baseArgb
    canvas.drawText(prefix, drawX, y, paint)
    val prefixWidth = paint.measureText(prefix)
    paint.color = accentArgb
    canvas.drawText(suffix, drawX + prefixWidth, y, paint)
}

private class VariableLyricsAndroidFontCache(
    private val assets: AssetManager,
    fontSize: Float,
) {
    private val fonts = mutableMapOf<Int, VariableLyricsAndroidFont>()
    val staticFont by
        lazy(LazyThreadSafetyMode.NONE) {
            fontFor(weight = LYRICS_MIN_WEIGHT.toInt(), roundness = LYRICS_MAX_ROUNDNESS.toInt())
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
                .coerceIn(0, LYRICS_MAX_ROUNDNESS.toInt())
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

internal fun variableLyricsAndroidTypeface(
    assets: AssetManager,
    key: Int,
    weight: Int,
    roundness: Int,
): Typeface = variableLyricsAndroidTypefaces.getOrPutBounded(key) {
    buildAndroidVariableTypeface(
        assets = assets,
        weight = weight,
        axes = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(
                FontVariationAxis("wght", weight.toFloat()),
                FontVariationAxis("ROND", roundness.toFloat()),
            )
        } else {
            emptyArray()
        },
    )
}

internal fun variableTextAndroidUniformTypeface(
    assets: AssetManager,
    key: Int,
    weight: Int,
    width: Int,
): Typeface = variableTextAndroidUniformTypefaces.getOrPutBounded(key) {
    buildAndroidVariableTypeface(
        assets = assets,
        weight = weight,
        axes = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(
                FontVariationAxis("wght", weight.toFloat()),
                FontVariationAxis("wdth", width.toFloat()),
                FontVariationAxis("ROND", 100f),
            )
        } else {
            emptyArray()
        },
    )
}

private fun buildAndroidVariableTypeface(
    assets: AssetManager,
    weight: Int,
    axes: Array<FontVariationAxis>,
): Typeface {
    if (Build.VERSION.SDK_INT >= 31) {
        val baseFont = variableLyricsAndroidBaseFont
            ?: AndroidFont.Builder(assets, GOOGLE_SANS_FLEX_ASSET_PATH).build().also {
                variableLyricsAndroidBaseFont = it
            }
        val variableFont = AndroidFont.Builder(baseFont)
            .setWeight(weight)
            .setFontVariationSettings(axes)
            .build()
        return Typeface.CustomFallbackBuilder(AndroidFontFamily.Builder(variableFont).build()).build()
    }
    val baseTypeface = variableLyricsAndroidBaseTypeface
        ?: Typeface.createFromAsset(assets, GOOGLE_SANS_FLEX_ASSET_PATH).also {
            variableLyricsAndroidBaseTypeface = it
        }
    return if (Build.VERSION.SDK_INT >= 28) {
        Typeface.create(baseTypeface, weight, false)
    } else {
        baseTypeface
    }
}

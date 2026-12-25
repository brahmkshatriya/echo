package dev.brahmkshatriya.echo.app.platform

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import echo.client.generated.resources.GoogleSansFlex
import echo.client.generated.resources.Res
import kotlin.math.roundToInt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.getFontResourceBytes
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontEdging
import org.jetbrains.skia.FontHinting
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontVariation
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Typeface

private var variableLyricsBaseTypeface by mutableStateOf<Typeface?>(null)
private val variableLyricsTypefaceMutex = Mutex()
private val variableLyricsTypefaces = LinkedHashMap<Int, Typeface>()
private val variableTextUniformTypefaces = LinkedHashMap<Int, Typeface>()

private suspend fun ensureVariableTextBaseTypeface(
    environment: ResourceEnvironment
): Typeface {
    variableLyricsBaseTypeface?.let {
        return it
    }
    return variableLyricsTypefaceMutex.withLock {
        variableLyricsBaseTypeface
            ?: run {
                val bytes = getFontResourceBytes(environment, Res.font.GoogleSansFlex)
                val data = Data.makeFromBytes(bytes)
                try {
                    requireNotNull(FontMgr.default.makeFromData(data)).also {
                        variableLyricsBaseTypeface = it
                    }
                } finally {
                    data.close()
                }
            }
    }
}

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
    val environment = rememberResourceEnvironment()
    LaunchedEffect(environment) { ensureVariableTextBaseTypeface(environment) }

    val density = LocalDensity.current
    val fontSizePx = with(density) { if (fontSize.isSp) fontSize.toPx() else 16.sp.toPx() }
    val lineHeightPx = with(density) { if (lineHeight.isSp) lineHeight.toPx() else fontSizePx }
    val glyphTexts = remember(text) { text.map { it.toString() } }
    val baseTypeface = variableLyricsBaseTypeface
    val fontCache =
        remember(baseTypeface, fontSizePx) {
            baseTypeface?.let { VariableLyricsSkiaFontCache(it, fontSizePx) }
        }
    DisposableEffect(fontCache) { onDispose { fontCache?.close() } }

    Canvas(modifier) {
        val cache = fontCache ?: return@Canvas
        if (glyphTexts.isEmpty()) return@Canvas

        val lastPosition = glyphTexts.lastIndex.toFloat()
        val resolvedScale = fontScale().coerceAtLeast(0f)
        val skiaCanvas = drawContext.canvas.skiaCanvas
        cache.paint.color = color.toArgb()

        if (uniformWeight != null || uniformWidth != null) {
            drawUniformSkiaText(
                canvas = skiaCanvas,
                cache = cache,
                text = text,
                canvasHeight = size.height,
                fontSizePx = fontSizePx,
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
            drawRevealSkiaText(
                canvas = skiaCanvas,
                cache = cache,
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
            drawStaticSkiaText(
                canvas = skiaCanvas,
                cache = cache,
                glyphTexts = glyphTexts,
                glyphXPositions = glyphXPositions,
                glyphBaselines = glyphBaselines,
                offsetX = offsetX,
                offsetY = offsetY,
            )
            return@Canvas
        }

        drawAnimatedSkiaText(
            canvas = skiaCanvas,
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

private fun drawUniformSkiaText(
    canvas: SkiaCanvas,
    cache: VariableLyricsSkiaFontCache,
    text: String,
    canvasHeight: Float,
    fontSizePx: Float,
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
    val font = cache.uniformFontFor(weight, width).font
    font.size = fontSizePx * resolvedScale
    cache.paint.setAlphaf(1f)
    val baseline = glyphBaselines.firstOrNull() ?: 0f
    val baselineY = resolveUniformBaselineY(canvasHeight, offsetY, baseline, resolvedScale, scaleFromBottom)
    val drawX = offsetX + (glyphXPositions.firstOrNull() ?: 0f)
    val lines = uniformLines?.invoke() ?: listOf(text)
    val baseArgb = color.toArgb()
    val accentArgb = if (uniformAccentColor != Color.Unspecified) uniformAccentColor.toArgb() else baseArgb
    lines.forEachIndexed { index, line ->
        val splitAt = splitLineForAccent(text, lines, index, uniformAccentStart)
        drawUniformSkiaLine(
            canvas = canvas,
            font = font,
            paint = cache.paint,
            line = line,
            drawX = drawX,
            y = baselineY + index * lineHeightPx * resolvedScale,
            splitAt = splitAt,
            baseArgb = baseArgb,
            accentArgb = accentArgb,
        )
    }
    cache.paint.color = baseArgb
}

private fun drawRevealSkiaText(
    canvas: SkiaCanvas,
    cache: VariableLyricsSkiaFontCache,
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
    fun fontFor(index: Int): Font = cache.fontFor(
        position = glyphPeakPositions?.getOrNull(index) ?: index.toFloat(),
        peakPosition = peakPosition,
        lastPosition = lastPosition,
    ).font

    if (bloom != null) {
        drawSkiaBloom(
            canvas = canvas,
            paint = cache.paint,
            bloom = bloom,
            glyphTexts = glyphTexts,
            glyphXPositions = glyphXPositions,
            glyphBaselines = glyphBaselines,
            offsetX = offsetX,
            offsetY = offsetY,
            fontSizePx = fontSizePx,
            restoreColor = color,
            fontFor = ::fontFor,
        )
    }

    cache.paint.shader = null
    drawSkiaGlyphRange(canvas, cache.paint, glyphTexts, glyphXPositions, glyphBaselines, offsetX, offsetY, baseAlpha, ::fontFor)

    val clampedReveal = revealPosition.coerceIn(0f, glyphTexts.size.toFloat())
    if (clampedReveal >= glyphTexts.size.toFloat()) {
        drawSkiaGlyphRange(canvas, cache.paint, glyphTexts, glyphXPositions, glyphBaselines, offsetX, offsetY, 1f, ::fontFor)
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

    cache.paint.setAlphaf(1f)
    for (index in 0 until geom.currentIndex) {
        if (glyphBaselines.getOrElse(index) { 0f } != geom.currentBaseline) {
            canvas.drawString(
                glyphTexts[index],
                offsetX + glyphXPositions.getOrElse(index) { 0f },
                offsetY + glyphBaselines.getOrElse(index) { 0f },
                fontFor(index),
                cache.paint,
            )
        }
    }

    val baseColor = Color4f(color.toArgb())
    val shader = Shader.makeLinearGradient(
        geom.revealX - geom.feather * 0.5f,
        0f,
        geom.revealX + geom.feather * 0.5f,
        0f,
        Gradient(
            Gradient.Colors(
                colors = arrayOf(baseColor, baseColor.withA(0f)),
                tileMode = FilterTileMode.CLAMP,
            ),
        ),
    )
    try {
        cache.paint.shader = shader
        cache.paint.setAlphaf(1f)
        for (index in glyphTexts.indices) {
            if (glyphBaselines.getOrElse(index) { 0f } == geom.currentBaseline) {
                canvas.drawString(
                    glyphTexts[index],
                    offsetX + glyphXPositions.getOrElse(index) { 0f },
                    offsetY + glyphBaselines.getOrElse(index) { 0f },
                    fontFor(index),
                    cache.paint,
                )
            }
        }
    } finally {
        cache.paint.shader = null
        shader.close()
    }
}

private fun drawSkiaGlyphRange(
    canvas: SkiaCanvas,
    paint: Paint,
    glyphTexts: List<String>,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    offsetX: Float,
    offsetY: Float,
    alpha: Float,
    fontFor: (Int) -> Font,
) {
    paint.setAlphaf(alpha)
    for (index in glyphTexts.indices) {
        canvas.drawString(
            glyphTexts[index],
            offsetX + glyphXPositions.getOrElse(index) { 0f },
            offsetY + glyphBaselines.getOrElse(index) { 0f },
            fontFor(index),
            paint,
        )
    }
}

private fun drawSkiaBloom(
    canvas: SkiaCanvas,
    paint: Paint,
    bloom: LyricsBloom,
    glyphTexts: List<String>,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    offsetX: Float,
    offsetY: Float,
    fontSizePx: Float,
    restoreColor: Color,
    fontFor: (Int) -> Font,
) {
    val strength = bloom.strength.coerceIn(0f, 1f)
    if (strength <= 0.001f) return
    val start = bloom.startPosition.coerceIn(0, glyphTexts.size)
    val end = bloom.endPositionExclusive.coerceIn(start, glyphTexts.size)
    if (start >= end) return

    paint.shader = null
    paint.color = bloom.color.takeOrElse { Color.White }.toArgb()
    drawSkiaBloomRing(canvas, paint, glyphTexts, glyphXPositions, glyphBaselines, start, end, offsetX, offsetY, fontSizePx * 0.11f, 0.025f * strength, fontFor)
    drawSkiaBloomRing(canvas, paint, glyphTexts, glyphXPositions, glyphBaselines, start, end, offsetX, offsetY, fontSizePx * 0.055f, 0.045f * strength, fontFor)
    paint.setAlphaf(0.08f * strength)
    for (index in start until end) {
        canvas.drawString(
            glyphTexts[index],
            offsetX + glyphXPositions.getOrElse(index) { 0f },
            offsetY + glyphBaselines.getOrElse(index) { 0f },
            fontFor(index),
            paint,
        )
    }
    paint.color = restoreColor.toArgb()
}

private fun drawSkiaBloomRing(
    canvas: SkiaCanvas,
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
    fontFor: (Int) -> Font,
) {
    paint.setAlphaf(alpha)
    for (step in 0 until BLOOM_RING_STEPS) {
        val dx = BLOOM_RING_COS[step] * radius
        val dy = BLOOM_RING_SIN[step] * radius
        for (index in start until end) {
            canvas.drawString(
                glyphTexts[index],
                offsetX + glyphXPositions.getOrElse(index) { 0f } + dx,
                offsetY + glyphBaselines.getOrElse(index) { 0f } + dy,
                fontFor(index),
                paint,
            )
        }
    }
}

private fun drawStaticSkiaText(
    canvas: SkiaCanvas,
    cache: VariableLyricsSkiaFontCache,
    glyphTexts: List<String>,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    offsetX: Float,
    offsetY: Float,
) {
    val font = cache.staticFont.font
    cache.paint.setAlphaf(1f)
    glyphTexts.forEachIndexed { index, glyph ->
        canvas.drawString(
            glyph,
            offsetX + glyphXPositions.getOrElse(index) { 0f },
            offsetY + glyphBaselines.getOrElse(index) { 0f },
            font,
            cache.paint,
        )
    }
}

private fun drawAnimatedSkiaText(
    canvas: SkiaCanvas,
    cache: VariableLyricsSkiaFontCache,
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
        cache.paint.setAlphaf(
            lyricsAlphaAt(
                position = position,
                peakPosition = peakPosition,
                quantizedWeight = font.weight,
            ),
        )
        canvas.drawString(
            glyph,
            offsetX + glyphXPositions.getOrElse(index) { 0f },
            offsetY + glyphBaselines.getOrElse(index) { 0f },
            font.font,
            cache.paint,
        )
    }
}

private class VariableLyricsSkiaFontCache(
    private val baseTypeface: Typeface,
    private val fontSize: Float,
) {
    private val fonts = mutableMapOf<Int, VariableLyricsSkiaFont>()
    private val uniformFonts = mutableMapOf<Int, VariableLyricsSkiaFont>()
    val paint = Paint().apply { isAntiAlias = true }
    val staticFont by
        lazy(LazyThreadSafetyMode.NONE) {
            fontFor(weight = LYRICS_MIN_WEIGHT.toInt(), roundness = LYRICS_MAX_ROUNDNESS.toInt())
        }

    fun uniformFontFor(weight: Int, width: Int): VariableLyricsSkiaFont {
        val key = variableTextUniformFontKey(weight, width)
        return uniformFonts.getOrPut(key) {
            VariableLyricsSkiaFont(
                typeface =
                    variableTextUniformTypeface(
                        baseTypeface = baseTypeface,
                        key = key,
                        weight = weight,
                        width = width,
                    ),
                weight = weight,
                fontSize = fontSize,
            )
        }
    }

    fun fontFor(position: Float, peakPosition: Float, lastPosition: Float): VariableLyricsSkiaFont {
        val weight = quantizeLyricsWeight(lyricsWeightAt(position, peakPosition, lastPosition))
        val roundness =
            lyricsRoundnessAt(position, peakPosition, weight)
                .roundToInt()
                .coerceIn(0, LYRICS_MAX_ROUNDNESS.toInt())
        return fontFor(weight, roundness)
    }

    private fun fontFor(weight: Int, roundness: Int): VariableLyricsSkiaFont {
        val key = variableLyricsFontKey(weight, roundness)
        return fonts.getOrPut(key) {
            VariableLyricsSkiaFont(
                typeface =
                    variableLyricsTypeface(
                        baseTypeface = baseTypeface,
                        key = key,
                        weight = weight,
                        roundness = roundness,
                    ),
                weight = weight,
                fontSize = fontSize,
            )
        }
    }

    fun close() {
        fonts.values.forEach(VariableLyricsSkiaFont::close)
        uniformFonts.values.forEach(VariableLyricsSkiaFont::close)
        fonts.clear()
        uniformFonts.clear()
        paint.close()
    }
}

private fun variableLyricsTypeface(
    baseTypeface: Typeface,
    key: Int,
    weight: Int,
    roundness: Int,
): Typeface =
    variableLyricsTypefaces.getOrPutBounded(key) {
        baseTypeface.makeClone(
            arrayOf(
                FontVariation("wght", weight.toFloat()),
                FontVariation("ROND", roundness.toFloat()),
            )
        )
    }

private fun variableTextUniformTypeface(
    baseTypeface: Typeface,
    key: Int,
    weight: Int,
    width: Int,
): Typeface =
    variableTextUniformTypefaces.getOrPutBounded(key) {
        baseTypeface.makeClone(
            arrayOf(
                FontVariation("wght", weight.toFloat()),
                FontVariation("wdth", width.toFloat()),
                FontVariation("ROND", 100f),
            )
        )
    }

private class VariableLyricsSkiaFont(typeface: Typeface, val weight: Int, fontSize: Float) {
    val font =
        Font(typeface, fontSize).apply {
            isAutoHintingForced = false
            isSubpixel = true
            isLinearMetrics = true
            isBaselineSnapped = false
            hinting = FontHinting.NONE
            edging = FontEdging.ANTI_ALIAS
        }

    fun close() {
        font.close()
    }
}

private fun drawUniformSkiaLine(
    canvas: SkiaCanvas,
    font: Font,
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
        canvas.drawString(line, drawX, y, font, paint)
        return
    }
    if (splitAt <= 0) {
        paint.color = accentArgb
        canvas.drawString(line, drawX, y, font, paint)
        return
    }
    val prefix = line.substring(0, splitAt)
    val suffix = line.substring(splitAt)
    paint.color = baseArgb
    canvas.drawString(prefix, drawX, y, font, paint)
    val prefixWidth = measureUniformSkiaWidth(font, prefix)
    paint.color = accentArgb
    canvas.drawString(suffix, drawX + prefixWidth, y, font, paint)
}

private fun measureUniformSkiaWidth(font: Font, text: String): Float {
    if (text.isEmpty()) return 0f
    val glyphs = font.getStringGlyphs(text)
    if (glyphs.isEmpty()) return 0f
    val widths = font.getWidths(glyphs)
    var total = 0f
    for (width in widths) total += width
    return total
}

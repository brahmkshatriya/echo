package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import kotlin.math.abs
import kotlin.math.roundToInt

const val LYRICS_MIN_WEIGHT = 400f
const val LYRICS_MAX_WEIGHT = 700f
const val LYRICS_WEIGHT_RANGE = LYRICS_MAX_WEIGHT - LYRICS_MIN_WEIGHT
const val LYRICS_WEIGHT_STEP = 16
const val LYRICS_MIN_ALPHA = 0.66f
const val LYRICS_MAX_ROUNDNESS = 100f

/** These precomposed Latin characters and punctuation have independent glyphs in our font. */
fun requiresShapedVariableText(text: String): Boolean =
    text.any {
        when (it.code) {
            in 0x00..0x7f,
            in 0x00c0..0x00ff,
            in 0x2013..0x2014,
            in 0x2018..0x201a,
            in 0x201c..0x201e -> false
            // Keep combining marks, joining scripts, bidi text and emoji on the full-run renderer.
            else -> true
        }
    }

data class LyricsBloom(
    val startPosition: Int,
    val endPositionExclusive: Int,
    val strength: Float,
    val color: Color = Color.Unspecified,
)

fun lyricsWeightAt(position: Float, peakPosition: Float, lastPosition: Float): Float {
    if (lastPosition <= 0f) return LYRICS_MAX_WEIGHT

    val peak = peakPosition.coerceAtLeast(0f)
    val influenceRadius = lastPosition / 4f
    val distanceFromPeak = abs(position - peak)
    val progress = 1f - distanceFromPeak / influenceRadius
    return LYRICS_MIN_WEIGHT + LYRICS_WEIGHT_RANGE * progress.coerceIn(0f, 1f)
}

fun quantizeLyricsWeight(weight: Float): Int =
    ((weight / LYRICS_WEIGHT_STEP).roundToInt() * LYRICS_WEIGHT_STEP).coerceIn(
        LYRICS_MIN_WEIGHT.toInt(),
        LYRICS_MAX_WEIGHT.toInt(),
    )

fun lyricsWeightProgress(quantizedWeight: Int): Float =
    ((quantizedWeight - LYRICS_MIN_WEIGHT) / LYRICS_WEIGHT_RANGE).coerceIn(0f, 1f)

fun lyricsAlphaAt(position: Float, peakPosition: Float, quantizedWeight: Int): Float {
    if (position <= peakPosition) return 1f

    val weightProgress = lyricsWeightProgress(quantizedWeight)
    return LYRICS_MIN_ALPHA + (1f - LYRICS_MIN_ALPHA) * weightProgress
}

fun lyricsRoundnessAt(position: Float, peakPosition: Float, quantizedWeight: Int): Float {
    if (position <= peakPosition) return LYRICS_MAX_ROUNDNESS

    return LYRICS_MAX_ROUNDNESS * lyricsWeightProgress(quantizedWeight)
}

@Suppress("unused", "RedundantSuppression")
@Composable
expect fun VariableText(
    modifier: Modifier = Modifier,
    text: String,
    peakPosition: () -> Float?,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    glyphPeakPositions: FloatArray? = null,
    glyphRightPositions: FloatArray? = null,
    horizontalRevealPosition: (() -> Float?)? = null,
    bloom: (() -> LyricsBloom?)? = null,
    horizontalRevealFeather: Float = 0.45f,
    unrevealedAlpha: () -> Float = { LYRICS_MIN_ALPHA },
    offsetX: Float = 0f,
    offsetY: Float = 0f,
    color: Color,
    fontSize: TextUnit,
    uniformWeight: (() -> Float)? = null,
    uniformWidth: (() -> Float)? = null,
    fontScale: () -> Float = { 1f },
    scaleFromBottom: Boolean = false,
    uniformLines: (() -> List<String>)? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    uniformAccentStart: Int = -1,
    uniformAccentColor: Color = Color.Unspecified,
)

/**
 * Returns the character offset within `lines[lineIndex]` where [accentStart] (in [fullText])
 * begins: `0` means the whole line is accented, `line.length` means none of the line is accented.
 */
internal fun splitLineForAccent(
    fullText: String,
    lines: List<String>,
    lineIndex: Int,
    accentStart: Int,
): Int {
    val line = lines[lineIndex]
    if (accentStart < 0 || line.isEmpty()) return line.length
    var cursor = 0
    for (i in 0 until lineIndex) {
        while (cursor < fullText.length && fullText[cursor].isWhitespace() && !lines[i].startsWith(fullText[cursor])) {
            cursor++
        }
        cursor += lines[i].length
    }
    while (cursor < fullText.length && fullText[cursor].isWhitespace() && !line.startsWith(fullText[cursor])) {
        cursor++
    }
    return (accentStart - cursor).coerceIn(0, line.length)
}

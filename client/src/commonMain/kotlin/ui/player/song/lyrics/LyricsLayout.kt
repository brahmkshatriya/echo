package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.theme.googleSansFontFamily
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

val FullLyricsLinePadding = 8.dp
val FullLyricsAuxiliaryGap = 4.dp
val FullLyricsPositionGroupGap = 14.dp

class FullLyricsLineLayout(val textLayout: TextLayoutResult, val heightPx: Int)

/** Resolve wrapping once, before allowing scrolling, without composing every lyric row. */
@Composable
fun rememberFullLyricsLineLayouts(
    timingIndex: LyricsTimingIndex,
    widthPx: Int,
): List<FullLyricsLineLayout>? {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val fontFamily = googleSansFontFamily()
    val wordStyle =
        typography.headlineMedium.copy(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontFeatureSettings = "liga 0, kern 1",
            lineHeight = typography.headlineLarge.lineHeight,
        )
    val lineStyle =
        typography.headlineMedium.copy(
            fontWeight = FontWeight.Normal,
            lineHeight = typography.headlineLarge.lineHeight,
        )
    val translationStyle = typography.bodyLarge.copy(fontWeight = FontWeight.Normal)
    val vocalsStyle = typography.bodyMedium.copy(fontWeight = FontWeight.Normal)
    val paddingPx = with(density) { FullLyricsLinePadding.roundToPx() }
    val gapPx = with(density) { FullLyricsAuxiliaryGap.roundToPx() }
    // Retain the previous measurements for the same lyrics while remeasuring after a width or
    // style change so live window resizing never blanks the panel back to the loading spinner.
    var layouts by remember(timingIndex) { mutableStateOf<List<FullLyricsLineLayout>?>(null) }
    LaunchedEffect(
        timingIndex,
        widthPx,
        measurer,
        wordStyle,
        lineStyle,
        translationStyle,
        vocalsStyle,
        paddingPx,
        gapPx,
    ) {
        if (widthPx <= 0) return@LaunchedEffect
        layouts = measureFullLyricsLineLayouts(
            timingIndex = timingIndex,
            widthPx = widthPx,
            paddingPx = paddingPx,
            gapPx = gapPx,
            measurer = measurer,
            wordStyle = wordStyle,
            lineStyle = lineStyle,
            translationStyle = translationStyle,
            vocalsStyle = vocalsStyle,
        )
    }
    return layouts
}

private suspend fun measureFullLyricsLineLayouts(
    timingIndex: LyricsTimingIndex,
    widthPx: Int,
    paddingPx: Int,
    gapPx: Int,
    measurer: TextMeasurer,
    wordStyle: TextStyle,
    lineStyle: TextStyle,
    translationStyle: TextStyle,
    vocalsStyle: TextStyle,
): List<FullLyricsLineLayout> {
    val constraints = Constraints.fixedWidth((widthPx - paddingPx * 2).coerceAtLeast(0))
    val result = ArrayList<FullLyricsLineLayout>(timingIndex.lines.size)
    var slice = TimeSource.Monotonic.markNow()
    for (timing in timingIndex.lines) {
        result.add(
            measureSingleLyricsLineLayout(
                timing = timing,
                constraints = constraints,
                paddingPx = paddingPx,
                gapPx = gapPx,
                measurer = measurer,
                wordStyle = wordStyle,
                lineStyle = lineStyle,
                translationStyle = translationStyle,
                vocalsStyle = vocalsStyle,
            ),
        )
        // Long tracks must not turn their first layout into one long UI frame.
        if (slice.elapsedNow() >= 4.milliseconds) {
            withFrameNanos {}
            slice = TimeSource.Monotonic.markNow()
        }
    }
    return result
}

private fun measureSingleLyricsLineLayout(
    timing: FullLyricsLineTiming,
    constraints: Constraints,
    paddingPx: Int,
    gapPx: Int,
    measurer: TextMeasurer,
    wordStyle: TextStyle,
    lineStyle: TextStyle,
    translationStyle: TextStyle,
    vocalsStyle: TextStyle,
): FullLyricsLineLayout {
    val align = timing.line.position.textAlign
    val text = measurer.measure(
        text = timing.text,
        style = (if (timing is WordLineTiming) wordStyle else lineStyle).copy(textAlign = align),
        constraints = constraints,
    )
    var height = text.size.height + paddingPx * 2
    val vocals = (timing.line as? WordsLyric)?.backgroundVocals.orEmpty()
    if (vocals.isNotEmpty()) {
        val vocalsText = vocals.joinToString("") { it.text + it.trailingSpace }
        height += gapPx + measurer.measure(
            text = vocalsText,
            style = vocalsStyle.copy(textAlign = align),
            constraints = constraints,
        ).size.height
    }
    val translations = when (val line = timing.line) {
        is WordsLyric -> line.translations
        is LineLyric -> line.translations
    }
    for ([_, translation] in translations) {
        height += gapPx + measurer.measure(
            text = translation,
            style = translationStyle.copy(textAlign = align),
            constraints = constraints,
        ).size.height
    }
    return FullLyricsLineLayout(text, height)
}

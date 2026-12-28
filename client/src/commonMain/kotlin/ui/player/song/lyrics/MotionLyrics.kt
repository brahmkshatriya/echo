package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.ui.theme.playerItemBackgroundColor
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

private const val WORD_STRETCH_MIN_LENGTH = 6
private const val WORD_STRETCH_MIN_DURATION_MS = 750L
private const val MOTION_TRANSITION_FRACTION = 0.35f
private const val LINE_LEAD_IN_MS = 60L
private const val LINE_TAIL_MS = 70L
private const val LYRIC_SPATIAL_START_VELOCITY = 32f

internal class MotionLyricsTiming(lyrics: Lyrics?) {
    val words by lazy { (lyrics as? Lyrics.Word)?.let { MotionWordIndex(groupMotionWords(it.lines)) } }
    val lines by lazy { (lyrics as? Lyrics.Line)?.let { LyricsTimingIndex.line(it.lines) } }

    fun hasVisibleLyrics(positionMs: Long): Boolean {
        words?.let { return it.at(positionMs) != null }
        val timing = lines ?: return false
        return timing.motionLineCueAt(positionMs) != null
    }
}

internal data class MotionLineCue(
    val text: String,
    val enterAt: Long,
    val leaveAt: Long,
)

internal fun LyricsTimingIndex.motionLineCueAt(positionMs: Long): MotionLineCue? {
    val active = activeLineIndices(positionMs + LINE_LEAD_IN_MS)
        .filter { lines[it].text.isNotBlank() }
    if (active.isEmpty()) return null

    val firstStartMs = lines[active.first()].line.startMs
    val maxEndMs = active.maxOf { lines[it].line.endMs }
    val nextStartMs = nextStrictlyGreaterStartMs(active.last(), firstStartMs)
    val leaveAt = minOf(maxEndMs + LINE_TAIL_MS, nextStartMs?.minus(LINE_LEAD_IN_MS) ?: Long.MAX_VALUE)
    if (positionMs >= leaveAt) return null

    return MotionLineCue(
        text = active.joinToString("\n") { lines[it].text },
        enterAt = firstStartMs - LINE_LEAD_IN_MS,
        leaveAt = leaveAt,
    )
}

private fun LyricsTimingIndex.nextStrictlyGreaterStartMs(fromIndex: Int, startMs: Long): Long? {
    for (i in (fromIndex + 1) until lines.size) {
        val candidate = lines[i].line.startMs
        if (candidate > startMs) return candidate
    }
    return null
}

// Text shadows extend beyond glyph/layout bounds. Leave room *inside* the
// graphics layer so alpha animation cannot crop the blur against its edges.
private val MotionLyricShadowInset = 26.dp

private fun smoothstep(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun TargetBasedAnimation<Float, AnimationVector1D>.progressAt(
    elapsedNanos: Long,
    windowNanos: Long,
): Float {
    if (elapsedNanos < 0L) return initialValue
    if (elapsedNanos >= windowNanos) return targetValue
    val fraction = elapsedNanos.toDouble() / windowNanos
    return getValueFromNanos((fraction * durationNanos).toLong())
}

/** Sustained, long words widen only while sung. Short/quick words stay at natural width. */
fun motionWordStretch(token: TimedToken, positionMs: Long): Float {
    val letters = token.text.count { it.isLetterOrDigit() }
    val duration = token.endMs - token.startMs
    if (
        letters < WORD_STRETCH_MIN_LENGTH ||
        duration <= WORD_STRETCH_MIN_DURATION_MS ||
        positionMs !in token.startMs..token.endMs
    )
        return 1f

    val durationStretch = ((duration - WORD_STRETCH_MIN_DURATION_MS) / 1_500f).coerceIn(0f, 1f)
    val lengthStretch = ((letters - 5f) / 5f).coerceIn(0.25f, 1f)
    val attack = smoothstep((positionMs - token.startMs) / 260f)
    val release = smoothstep((token.endMs - positionMs) / 240f)
    return 1f + 0.58f * durationStretch * lengthStretch * min(attack, release)
}

private fun Modifier.lyricMotion(
    positionMs: State<Long>,
    enterAt: Long,
    leaveAt: Long,
    effects: TargetBasedAnimation<Float, AnimationVector1D>,
    slide: TargetBasedAnimation<Float, AnimationVector1D>,
    word: TimedToken? = null,
    maxScaleX: Float = Float.POSITIVE_INFINITY,
): Modifier {
    val duration = leaveAt - enterAt
    val transitionBudget = (duration.milliseconds * MOTION_TRANSITION_FRACTION.toDouble())
        .inWholeNanoseconds
    val effectsWindow = minOf(transitionBudget, effects.durationNanos)
    val slideWindow = minOf(transitionBudget, slide.durationNanos)
    val wordTravel = (duration / 250f).coerceIn(0.25f, 1f)
    return graphicsLayer {
        // Sample the theme motion on the playback clock and leave room for the text shadow.
        compositingStrategy = CompositingStrategy.ModulateAlpha
        val now = positionMs.value
        val elapsed = (now - enterAt).milliseconds.inWholeNanoseconds
        val remaining = (leaveAt - now).milliseconds.inWholeNanoseconds
        val slideIn = slide.progressAt(elapsed, slideWindow)
        // Reverse the spring overshoot into a pullback before moving out.
        val slideOut = 1f - slide.progressAt(remaining, slideWindow)
        val enter = effects.progressAt(elapsed, effectsWindow)
        val exit = effects.progressAt(effectsWindow - remaining, effectsWindow)

        translationX = if (word == null) {
            val travel = min(size.width / 3f, 32.dp.toPx())
            (slideOut * 0.75f - (1f - slideIn)) * travel
        } else {
            (slideOut * 10.dp.toPx() - (1f - slideIn) * 17.dp.toPx()) * wordTravel
        }
        alpha = minOf(enter, 1f - exit).coerceIn(0f, 1f)
        val scale = 0.95f + 0.05f * (enter - exit)
        val stretch = if (word != null) motionWordStretch(word, now) else 1f
        scaleX = minOf(scale * stretch, maxScaleX)
        scaleY = scale
    }.padding(MotionLyricShadowInset)
}

/** Reuses the actual media timeline; the same lyric view follows playback and seeking. */
@Composable
fun rememberMotionLyricsPosition(
    timeline: PlayerTimelineState?,
    active: Boolean,
    offsetMs: Long = 0L,
): State<Long> =
    if (timeline != null) rememberLyricsVisualPosition(timeline, active, offsetMs)
    else remember { mutableLongStateOf(0L) }

/** Kinetic, cinematic lyric typography over the shapes field. No plain/unsynced mode. */
@Composable
internal fun MotionLyrics(
    timing: MotionLyricsTiming,
    positionMs: State<Long>,
    modifier: Modifier = Modifier,
) {
    val words = timing.words
    val lines = timing.lines
    if (words == null && lines == null) return
    val backgroundColor = playerItemBackgroundColor
    // Use the higher-contrast pure black or white against the kinetic background.
    val lyricColor = if (backgroundColor.luminance() > 0.179f) Color.Black else Color.White
    val scheme = motionScheme
    val effects = remember(scheme) {
        TargetBasedAnimation(scheme.defaultEffectsSpec(), Float.VectorConverter, 0f, 1f)
    }
    val slide = remember(scheme) {
        TargetBasedAnimation(
            scheme.defaultSpatialSpec(),
            Float.VectorConverter,
            initialValue = 0f,
            targetValue = 1f,
            initialVelocityVector = AnimationVector1D(LYRIC_SPATIAL_START_VELOCITY),
        )
    }

    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val compact = maxWidth < 400.dp
        val fontSize = if (compact) 48.sp else 72.sp
        val style =
            MaterialTheme.typography.displaySmall.copy(
                fontSize = fontSize,
                lineHeight = if (compact) 54.sp else 80.sp,
                fontWeight = FontWeight.Black,
                shadow = Shadow(backgroundColor, Offset(1f, 3f), 12f),
            )
        if (words != null) {
            // Only recompose when the displayed word changes. The letterform is
            // then animated entirely in a graphics layer, with no remeasurement.
            val currentWord =
                rememberLyricsStructure(words, positionMs) { words.at(positionMs.value) }
            val word = currentWord.value
            if (word != null) {
                val token = remember(word) { TimedToken(word.text, word.startMs, word.endMs) }
                val measurer = rememberTextMeasurer()
                val measuredWidth =
                    remember(word, style, measurer) {
                        measurer
                            .measure(word.text, style = style, softWrap = false, maxLines = 1)
                            .size
                            .width
                    }
                        .coerceAtLeast(1)
                val maxScale =
                    with(LocalDensity.current) {
                        maxWidth.toPx() / (measuredWidth + 2f * MotionLyricShadowInset.toPx())
                    }
                Text(
                    text = word.text,
                    modifier = Modifier.wrapContentWidth(unbounded = true).lyricMotion(
                        positionMs, word.startMs, word.endMs, effects, slide,
                        word = token,
                        maxScaleX = maxScale,
                    ),
                    style = style,
                    color = lyricColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Visible,
                )
            }
        } else if (lines != null) {
            val currentCue by rememberLyricsStructure(lines, positionMs) {
                lines.motionLineCueAt(positionMs.value)
            }
            val cue = currentCue
            if (cue != null) {
                Text(
                    text = cue.text,
                    modifier = Modifier.fillMaxWidth()
                        .lyricMotion(positionMs, cue.enterAt, cue.leaveAt, effects, slide),
                    style = style.copy(
                        fontSize = if (compact) 36.sp else 52.sp,
                        lineHeight = if (compact) 41.sp else 57.sp,
                    ),
                    textAlign = TextAlign.Center,
                    color = lyricColor,
                )
            }
        }
    }
}

package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
private const val BACKGROUND_VOCAL_ALPHA = 0.78f

internal class MotionLyricsTiming(lyrics: Lyrics?) {
    val words by lazy { (lyrics as? Lyrics.Word)?.let { MotionWordIndex.fromLines(it.lines) } }
    val lines by lazy { (lyrics as? Lyrics.Line)?.let { MotionLineIndex.fromLines(it.lines) } }

    fun hasVisibleLyrics(positionMs: Long): Boolean {
        words?.let { return it.hasVisibleAt(positionMs) }
        val timing = lines ?: return false
        return timing.hasVisibleAt(positionMs)
    }
}

internal data class MotionLineCue(
    val trackIndex: Int,
    val lineIndex: Int,
    val text: String,
    val enterAt: Long,
    val leaveAt: Long,
)

private data class RawMotionLine(
    val lineIndex: Int,
    val line: LineLyric,
)

private class MotionLineTrack(
    val trackIndex: Int,
    entries: List<RawMotionLine>,
) {
    private val cues: List<MotionLineCue> = entries.mapIndexed { index, entry ->
        val nextStartMs = entries.getOrNull(index + 1)?.line?.startMs
        val enterAt = entry.line.startMs - LINE_LEAD_IN_MS
        val rawLeaveAt = minOf(
            entry.line.endMs + LINE_TAIL_MS,
            nextStartMs?.minus(LINE_LEAD_IN_MS) ?: Long.MAX_VALUE,
        )
        MotionLineCue(
            trackIndex = trackIndex,
            lineIndex = entry.lineIndex,
            text = entry.line.text,
            enterAt = enterAt,
            leaveAt = rawLeaveAt.coerceAtLeast(enterAt + 1L),
        )
    }

    fun cueAt(positionMs: Long): MotionLineCue? {
        var low = 0
        var high = cues.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (cues[mid].enterAt <= positionMs) low = mid + 1 else high = mid
        }
        val cue = cues.getOrNull(low - 1) ?: return null
        return cue.takeIf { positionMs < it.leaveAt }
    }
}

/**
 * Multi-track binary lookup for line-synced kinetic lyrics. Overlapping sentences occupy
 * independent tracks so each enters, holds, and exits on its own timing without cutting off or
 * restarting concurrent sentences.
 */
internal class MotionLineIndex private constructor(
    private val tracks: List<MotionLineTrack>,
) {
    fun hasVisibleAt(positionMs: Long): Boolean {
        for (track in tracks) {
            if (track.cueAt(positionMs) != null) return true
        }
        return false
    }

    fun cuesAt(positionMs: Long): List<MotionLineCue> {
        if (tracks.isEmpty()) return emptyList()
        if (tracks.size == 1) {
            val cue = tracks[0].cueAt(positionMs) ?: return emptyList()
            return listOf(cue)
        }
        val active = ArrayList<MotionLineCue>(tracks.size)
        for (track in tracks) {
            track.cueAt(positionMs)?.let { active += it }
        }
        return active
    }

    companion object {
        fun fromLines(lines: List<LineLyric>): MotionLineIndex {
            val entries = lines.mapIndexedNotNull { index, line ->
                if (line.text.isBlank()) null else RawMotionLine(index, line)
            }
            if (entries.isEmpty()) return MotionLineIndex(emptyList())
            val buckets = partitionLinesIntoTracks(entries)
            return MotionLineIndex(buckets.mapIndexed { idx, bucket -> MotionLineTrack(idx, bucket) })
        }
    }
}

private fun partitionLinesIntoTracks(entries: List<RawMotionLine>): List<List<RawMotionLine>> {
    val buckets = mutableListOf<MutableList<RawMotionLine>>()
    for (entry in entries) {
        val target = findAvailableLineTrack(buckets, entry.line)
        if (target != null) {
            target += entry
        } else {
            buckets += mutableListOf(entry)
        }
    }
    return buckets
}

private fun findAvailableLineTrack(
    buckets: List<MutableList<RawMotionLine>>,
    candidate: LineLyric,
): MutableList<RawMotionLine>? {
    for (bucket in buckets) {
        val prev = bucket.last().line
        val overlaps = sentencesOverlap(
            prevStartMs = prev.startMs,
            prevEndMs = prev.endMs,
            prevPosition = prev.position,
            prevBackground = false,
            nextStartMs = candidate.startMs,
            nextEndMs = candidate.endMs,
            nextPosition = candidate.position,
            nextBackground = false,
        )
        if (!overlaps) return bucket
    }
    return null
}

// Text shadows extend beyond glyph/layout bounds. Leave room *inside* the
// graphics layer so alpha animation cannot crop the blur against its edges.
private val MotionLyricShadowInset = 26.dp

// Cancel out double vertical shadow padding between stacked simultaneous sentences while keeping
// each item's own graphicsLayer shadow inset intact.
private val ConcurrentStackSpacing = -32.dp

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
    alphaMultiplier: Float = 1f,
): Modifier {
    val duration = (leaveAt - enterAt).coerceAtLeast(1L)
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
        alpha = (minOf(enter, 1f - exit) * alphaMultiplier).coerceIn(0f, 1f)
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
        val baseStyle =
            MaterialTheme.typography.displaySmall.copy(
                fontWeight = FontWeight.Black,
                shadow = Shadow(backgroundColor, Offset(1f, 3f), 12f),
            )
        if (words != null) {
            MotionWordStack(
                words = words,
                positionMs = positionMs,
                maxWidth = maxWidth,
                compact = compact,
                baseStyle = baseStyle,
                lyricColor = lyricColor,
                effects = effects,
                slide = slide,
            )
        } else if (lines != null) {
            MotionLineStack(
                lines = lines,
                positionMs = positionMs,
                compact = compact,
                baseStyle = baseStyle,
                lyricColor = lyricColor,
                effects = effects,
                slide = slide,
            )
        }
    }
}

@Composable
private fun MotionWordStack(
    words: MotionWordIndex,
    positionMs: State<Long>,
    maxWidth: Dp,
    compact: Boolean,
    baseStyle: TextStyle,
    lyricColor: Color,
    effects: TargetBasedAnimation<Float, AnimationVector1D>,
    slide: TargetBasedAnimation<Float, AnimationVector1D>,
) {
    // Only recompose when the displayed word(s) or active voice tracks change.
    val activeSlots by rememberLyricsStructure(words, positionMs) {
        words.activeSlotsAt(positionMs.value)
    }
    if (activeSlots.isEmpty()) return

    val trackCount = activeSlots.size
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ConcurrentStackSpacing, Alignment.CenterVertically),
    ) {
        for (slot in activeSlots) {
            key(slot.trackIndex) {
                val style = wordTrackStyle(baseStyle, compact, trackCount, slot.isBackground)
                val word = slot.word
                if (word != null) {
                    MotionWordItem(
                        word = word,
                        positionMs = positionMs,
                        maxWidth = maxWidth,
                        style = style,
                        lyricColor = lyricColor,
                        alphaMultiplier = if (slot.isBackground) BACKGROUND_VOCAL_ALPHA else 1f,
                        effects = effects,
                        slide = slide,
                    )
                } else {
                    val slotHeight = with(LocalDensity.current) {
                        style.lineHeight.toDp() + MotionLyricShadowInset * 2
                    }
                    Spacer(Modifier.height(slotHeight))
                }
            }
        }
    }
}

@Composable
private fun MotionWordItem(
    word: MotionWord,
    positionMs: State<Long>,
    maxWidth: Dp,
    style: TextStyle,
    lyricColor: Color,
    alphaMultiplier: Float,
    effects: TargetBasedAnimation<Float, AnimationVector1D>,
    slide: TargetBasedAnimation<Float, AnimationVector1D>,
) {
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
            positionMs = positionMs,
            enterAt = word.startMs,
            leaveAt = word.endMs,
            effects = effects,
            slide = slide,
            word = token,
            maxScaleX = maxScale,
            alphaMultiplier = alphaMultiplier,
        ),
        style = style,
        color = lyricColor,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Visible,
    )
}

@Composable
private fun MotionLineStack(
    lines: MotionLineIndex,
    positionMs: State<Long>,
    compact: Boolean,
    baseStyle: TextStyle,
    lyricColor: Color,
    effects: TargetBasedAnimation<Float, AnimationVector1D>,
    slide: TargetBasedAnimation<Float, AnimationVector1D>,
) {
    val activeCues by rememberLyricsStructure(lines, positionMs) {
        lines.cuesAt(positionMs.value)
    }
    if (activeCues.isEmpty()) return

    val trackCount = activeCues.size
    val style = lineTrackStyle(baseStyle, compact, trackCount)
    Column(
        modifier = Modifier.fillMaxWidth().animateContentSize(motionScheme.defaultSpatialSpec()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ConcurrentStackSpacing, Alignment.CenterVertically),
    ) {
        for (cue in activeCues) {
            key(cue.trackIndex) {
                Text(
                    text = cue.text,
                    modifier = Modifier.fillMaxWidth()
                        .lyricMotion(positionMs, cue.enterAt, cue.leaveAt, effects, slide),
                    style = style,
                    textAlign = TextAlign.Center,
                    color = lyricColor,
                )
            }
        }
    }
}

private fun wordTrackStyle(
    baseStyle: TextStyle,
    compact: Boolean,
    trackCount: Int,
    isBackground: Boolean,
): TextStyle = when {
    isBackground && trackCount <= 1 -> baseStyle.scaled(compact, 40, 46, 60, 68)
    isBackground && trackCount == 2 -> baseStyle.scaled(compact, 30, 36, 44, 50)
    isBackground -> baseStyle.scaled(compact, 24, 28, 34, 40)
    trackCount <= 1 -> baseStyle.scaled(compact, 48, 54, 72, 80)
    trackCount == 2 -> baseStyle.scaled(compact, 38, 44, 56, 64)
    else -> baseStyle.scaled(compact, 30, 36, 44, 50)
}

private fun lineTrackStyle(
    baseStyle: TextStyle,
    compact: Boolean,
    trackCount: Int,
): TextStyle = when {
    trackCount <= 1 -> baseStyle.scaled(compact, 36, 41, 52, 57)
    trackCount == 2 -> baseStyle.scaled(compact, 28, 33, 40, 46)
    else -> baseStyle.scaled(compact, 22, 26, 32, 37)
}

private fun TextStyle.scaled(
    compact: Boolean,
    compactFontSp: Int,
    compactLineSp: Int,
    wideFontSp: Int,
    wideLineSp: Int,
): TextStyle = copy(
    fontSize = (if (compact) compactFontSp else wideFontSp).sp,
    lineHeight = (if (compact) compactLineSp else wideLineSp).sp,
)

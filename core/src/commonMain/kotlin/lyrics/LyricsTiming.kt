package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import dev.brahmkshatriya.echo.app.ui.player.song.LYRICS_WAITING_DOTS_POST_ROLL_MS
import dev.brahmkshatriya.echo.app.ui.player.song.LYRICS_WAITING_GAP_MS

data class LyricsBloomRange(
    val startPosition: Int,
    val endPositionExclusive: Int,
    val strength: Float,
)

data class LyricsWaitingGap(val afterLineIndex: Int, val startMs: Long, val endMs: Long) {
    fun contains(positionMs: Long): Boolean = positionMs in (startMs + 1)..<endMs

    fun isVisibleInFullLyrics(positionMs: Long): Boolean {
        val visibleEndMs = endMs + LYRICS_WAITING_DOTS_POST_ROLL_MS
        return positionMs in startMs..visibleEndMs
    }
}

fun upperBound(values: LongArray, value: Long): Int {
    var low = 0
    var high = values.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (values[mid] <= value) low = mid + 1 else high = mid
    }
    return low
}

fun lowerBound(values: LongArray, value: Long): Int {
    var low = 0
    var high = values.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (values[mid] < value) low = mid + 1 else high = mid
    }
    return low
}

fun timedLyricsBloomStrength(
    positionMs: Long,
    startMs: Long,
    endMs: Long,
    attackMs: Float? = null,
    releaseMs: Float? = null,
): Float {
    val duration = (endMs - startMs).toFloat()
    if (duration <= 0f || positionMs !in startMs..endMs) return 0f

    fun ramp(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    val attack = attackMs ?: minOf(650f, duration * 0.4f)
    val release = releaseMs ?: minOf(220f, duration * 0.25f)
    return ramp((positionMs - startMs) / attack) * ramp((endMs - positionMs) / release)
}

sealed interface FullLyricsLineTiming {
    val line: TimedLyricsLine
    val text: String
}

class WordLineTiming(override val line: WordsLyric) : FullLyricsLineTiming {
    override val text = buildString {
        line.tokens.forEach { token ->
            append(token.text)
            append(token.trailingSpace)
        }
    }
    val tokenOffsets = IntArray(line.tokens.size)
    private val tokenStarts = LongArray(line.tokens.size)
    private val tokenLengths = IntArray(line.tokens.size)
    private var tokensSorted = true
    val globalGlyphPositions = FloatArray(text.length) { it.toFloat() }

    init {
        populateTokens()
    }

    private fun populateTokens() {
        var offset = 0
        var previousStart = Long.MIN_VALUE
        line.tokens.forEachIndexed { index, token ->
            tokenOffsets[index] = offset
            tokenStarts[index] = token.startMs
            if (token.startMs < previousStart) tokensSorted = false
            previousStart = token.startMs
            tokenLengths[index] = (token.text.length + token.trailingSpace.length).coerceAtLeast(1)
            offset += token.text.length + token.trailingSpace.length
        }
    }

    fun tokenIndexAt(positionMs: Long): Int {
        if (tokensSorted) return upperBound(tokenStarts, positionMs) - 1
        var bestIndex = -1
        var bestStart = Long.MIN_VALUE
        for (index in tokenStarts.indices) {
            val start = tokenStarts[index]
            if (start in bestStart..positionMs) {
                bestStart = start
                bestIndex = index
            }
        }
        return bestIndex
    }

    fun bloomRangeAt(positionMs: Long, fullLyrics: Boolean = false): LyricsBloomRange? {
        if (line.tokens.isEmpty()) return null
        val tokenIndex = tokenIndexAt(positionMs)
        val token = line.tokens.getOrNull(tokenIndex) ?: return null
        if (positionMs < token.startMs || positionMs > token.endMs) return null

        val startPosition = tokenOffsets[tokenIndex]
        val endPositionExclusive = (startPosition + token.text.length).coerceAtMost(text.length)
        if (endPositionExclusive <= startPosition) return null

        val strength = if (fullLyrics) {
            timedLyricsBloomStrength(positionMs, token.startMs, token.endMs, attackMs = 300f)
        } else {
            timedLyricsBloomStrength(positionMs, token.startMs, token.endMs, attackMs = 650f, releaseMs = 220f)
        }
        return LyricsBloomRange(startPosition, endPositionExclusive, strength)
    }

    fun revealPositionAt(positionMs: Long): Float {
        if (line.tokens.isEmpty()) return 0f
        val tokenIndex = tokenIndexAt(positionMs)
        val token = line.tokens.getOrNull(tokenIndex) ?: return 0f
        val tokenProgress =
            if (token.endMs > token.startMs)
                ((positionMs - token.startMs).toFloat() / (token.endMs - token.startMs).toFloat())
                    .coerceIn(0f, 1f)
            else 1f
        val start = tokenOffsets[tokenIndex].toFloat()
        val length = tokenLengths[tokenIndex].toFloat()
        return (start + length * tokenProgress).coerceIn(0f, text.length.toFloat())
    }
}

private data class PeakTimelineSegment(
    val startMs: Long,
    val endMs: Long,
    val startPosition: Float,
    val endPosition: Float,
)

private data class PeakTokenRun(
    val lineTiming: WordLineTiming,
    val tokenIndex: Int,
    val token: TimedToken,
)

private fun collectPeakTokenRuns(lines: List<WordLineTiming>): List<PeakTokenRun> =
    lines.flatMap { lineTiming ->
        lineTiming.line.tokens.mapIndexed { tokenIndex, token ->
            PeakTokenRun(lineTiming, tokenIndex, token)
        }
    }.sortedBy { it.token.startMs }

private class LyricsPeakTimeline
private constructor(
    private val segments: List<PeakTimelineSegment>,
    private val segmentStarts: LongArray,
    private val averageCharacterDurationMs: Float,
    private val lastTimedEndMs: Long,
    private val lastPosition: Float,
) {
    companion object {
        fun build(lines: List<WordLineTiming>): LyricsPeakTimeline {
            val runs = collectPeakTokenRuns(lines)

            var totalTimedDurationMs = 0L
            var totalCharacters = 0
            runs.forEach { run ->
                val characterCount = run.token.text.length + run.token.trailingSpace.length
                if (characterCount > 0 && run.token.endMs > run.token.startMs) {
                    totalTimedDurationMs += run.token.endMs - run.token.startMs
                    totalCharacters += characterCount
                }
            }
            val averageCharacterDurationMs =
                if (totalCharacters > 0 && totalTimedDurationMs > 0L)
                    totalTimedDurationMs.toFloat() / totalCharacters.toFloat()
                else 120f

            val segments = mutableListOf<PeakTimelineSegment>()
            var cursorMs = 0L
            var cursorPosition = 0f
            runs.forEach { run ->
                val token = run.token
                val characterCount = token.text.length + token.trailingSpace.length
                if (characterCount <= 0) return@forEach

                if (token.startMs > cursorMs) {
                    val gapEndPosition =
                        cursorPosition +
                                (token.startMs - cursorMs).toFloat() / averageCharacterDurationMs
                    segments +=
                        PeakTimelineSegment(
                            startMs = cursorMs,
                            endMs = token.startMs,
                            startPosition = cursorPosition,
                            endPosition = gapEndPosition,
                        )
                    cursorPosition = gapEndPosition
                    cursorMs = token.startMs
                }

                val tokenOffset = run.lineTiming.tokenOffsets[run.tokenIndex]
                repeat(characterCount) { characterIndex ->
                    val textIndex = tokenOffset + characterIndex
                    if (textIndex in run.lineTiming.globalGlyphPositions.indices)
                        run.lineTiming.globalGlyphPositions[textIndex] =
                            cursorPosition + characterIndex
                }

                val tokenEndPosition = cursorPosition + characterCount
                val effectiveStartMs = maxOf(cursorMs, token.startMs)
                if (token.endMs > effectiveStartMs)
                    segments +=
                        PeakTimelineSegment(
                            startMs = effectiveStartMs,
                            endMs = token.endMs,
                            startPosition = cursorPosition,
                            endPosition = tokenEndPosition,
                        )
                cursorPosition = tokenEndPosition
                cursorMs = maxOf(cursorMs, token.endMs)
            }

            return LyricsPeakTimeline(
                segments = segments,
                segmentStarts = LongArray(segments.size) { segments[it].startMs },
                averageCharacterDurationMs = averageCharacterDurationMs,
                lastTimedEndMs = cursorMs,
                lastPosition = cursorPosition,
            )
        }
    }

    fun positionAt(positionMs: Long, songDurationMs: Long): Float {
        val timeMs = positionMs.coerceAtLeast(0L)
        val segmentIndex = upperBound(segmentStarts, timeMs) - 1
        val segment = segments.getOrNull(segmentIndex)
        if (segment != null && timeMs <= segment.endMs) {
            val durationMs = (segment.endMs - segment.startMs).coerceAtLeast(1L)
            val progress =
                ((timeMs - segment.startMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            return segment.startPosition + (segment.endPosition - segment.startPosition) * progress
        }

        val tailEndMs = songDurationMs.coerceAtLeast(lastTimedEndMs)
        val tailTimeMs = timeMs.coerceIn(lastTimedEndMs, tailEndMs)
        return lastPosition + (tailTimeMs - lastTimedEndMs).toFloat() / averageCharacterDurationMs
    }
}

class LineTiming(override val line: LineLyric) : FullLyricsLineTiming {
    override val text: String = line.text
}

data class LyricsPlaybackState(
    val activeIndices: List<Int>,
    val completedPrefixEnd: Int,
    val completedAfterPrefix: List<Int>,
) {
    fun isActive(lineIndex: Int): Boolean = lineIndex in activeIndices

    fun isPast(lineIndex: Int): Boolean =
        lineIndex <= completedPrefixEnd || lineIndex in completedAfterPrefix
}

class LyricsTimingIndex
private constructor(
    val lines: List<FullLyricsLineTiming>,
    private val peakTimeline: LyricsPeakTimeline? = null,
) {
    private val lineStarts = LongArray(lines.size) { lines[it].line.startMs }
    private val prefixMaxEndMs = buildPrefixMaxEndMs(lines)

    private fun buildPrefixMaxEndMs(lines: List<FullLyricsLineTiming>): LongArray {
        val maxEnds = LongArray(lines.size)
        var runningMax = Long.MIN_VALUE
        for (index in lines.indices) {
            runningMax = maxOf(runningMax, lines[index].line.endMs)
            maxEnds[index] = runningMax
        }
        return maxEnds
    }

    companion object {
        fun word(lines: List<WordsLyric>): LyricsTimingIndex {
            val timings = lines.map(::WordLineTiming)
            return LyricsTimingIndex(
                lines = timings,
                peakTimeline = LyricsPeakTimeline.build(timings),
            )
        }

        fun line(lines: List<LineLyric>) = LyricsTimingIndex(lines.map(::LineTiming))
    }

    fun waitingGapBeforeFirst(): LyricsWaitingGap? {
        val firstLine = lines.firstOrNull()?.line ?: return null
        if (firstLine.startMs < LYRICS_WAITING_GAP_MS) return null
        return LyricsWaitingGap(afterLineIndex = -1, startMs = 0L, endMs = firstLine.startMs)
    }

    fun waitingGapAfter(lineIndex: Int): LyricsWaitingGap? {
        if (lineIndex !in lines.indices) return null
        val nextLine = lines.getOrNull(lineIndex + 1)?.line ?: return null
        val effectiveEndMs = prefixMaxEndMs[lineIndex]
        val gapMs = nextLine.startMs - effectiveEndMs
        if (gapMs < LYRICS_WAITING_GAP_MS) return null
        return LyricsWaitingGap(
            afterLineIndex = lineIndex,
            startMs = effectiveEndMs,
            endMs = nextLine.startMs,
        )
    }

    fun waitingGapAt(positionMs: Long): LyricsWaitingGap? {
        val previousIndex = lineIndexAtOrBefore(positionMs)
        val gap = if (previousIndex < 0) waitingGapBeforeFirst() else waitingGapAfter(previousIndex)
        return gap?.takeIf { it.contains(positionMs) }
    }

    fun peakPositionAt(positionMs: Long, songDurationMs: Long): Float? =
        peakTimeline?.positionAt(positionMs, songDurationMs)

    fun lineIndexAtOrBefore(positionMs: Long): Int = upperBound(lineStarts, positionMs) - 1

    private fun latestActiveAnchorIndex(positionMs: Long): Int {
        val lastStarted = lineIndexAtOrBefore(positionMs)
        if (lastStarted < 0) return -1
        val active = activeLineIndices(positionMs)
        if (active.isEmpty()) return -1
        val latestStartMs = lines[lastStarted].line.startMs
        // Anchor on the newest active start group rather than staying pinned to an older
        // long-running line that still overlaps subsequent lines.
        return active.firstOrNull { lines[it].line.startMs == latestStartMs } ?: -1
    }

    fun currentLineIndex(positionMs: Long): Int {
        val anchor = latestActiveAnchorIndex(positionMs)
        if (anchor >= 0) return anchor
        return lineIndexAtOrBefore(positionMs).coerceAtLeast(0)
    }

    fun hasLineStartingAt(positionMs: Long): Boolean {
        val index = lowerBound(lineStarts, positionMs)
        return index < lineStarts.size && lineStarts[index] == positionMs
    }

    private fun isLineActiveAt(line: TimedLyricsLine, positionMs: Long, hasHandOffAtPosition: Boolean): Boolean {
        if (positionMs < line.startMs) return false
        if (line.endMs <= line.startMs) return positionMs == line.startMs
        return positionMs < line.endMs || (positionMs == line.endMs && !hasHandOffAtPosition)
    }

    fun activeLineIndices(positionMs: Long): List<Int> {
        var index = lineIndexAtOrBefore(positionMs)
        if (index < 0 || prefixMaxEndMs[index] < positionMs) return emptyList()
        val hasHandOff = hasLineStartingAt(positionMs)
        val active = ArrayList<Int>(2)
        while (index >= 0 && prefixMaxEndMs[index] >= positionMs) {
            val line = lines[index].line
            if (isLineActiveAt(line, positionMs, hasHandOff)) {
                active += index
            }
            index--
        }
        active.reverse()
        return active
    }

    fun activeLineIndex(positionMs: Long): Int = activeLineIndices(positionMs).lastOrNull() ?: -1

    fun latestCompletedLineIndex(positionMs: Long): Int {
        val hasHandOff = hasLineStartingAt(positionMs)
        return if (hasHandOff) {
            upperBound(prefixMaxEndMs, positionMs) - 1
        } else {
            lowerBound(prefixMaxEndMs, positionMs) - 1
        }
    }

    fun playbackStateAt(positionMs: Long): LyricsPlaybackState {
        val lastStarted = lineIndexAtOrBefore(positionMs)
        val completedPrefixEnd = latestCompletedLineIndex(positionMs).coerceAtMost(lastStarted)
        if (lastStarted < 0) {
            return LyricsPlaybackState(
                activeIndices = emptyList(),
                completedPrefixEnd = -1,
                completedAfterPrefix = emptyList(),
            )
        }
        val hasHandOff = hasLineStartingAt(positionMs)
        val active = ArrayList<Int>(2)
        val extraCompleted = ArrayList<Int>(2)
        for (index in (completedPrefixEnd + 1)..lastStarted) {
            val line = lines[index].line
            if (isLineActiveAt(line, positionMs, hasHandOff)) {
                active += index
            } else if (positionMs >= line.endMs) {
                extraCompleted += index
            }
        }
        return LyricsPlaybackState(
            activeIndices = active,
            completedPrefixEnd = completedPrefixEnd,
            completedAfterPrefix = extraCompleted,
        )
    }

    fun scrollTargetIndex(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        val lookAheadMs = if (lines.firstOrNull() is LineTiming) 250L else 0L
        val anticipatedPosition = positionMs + lookAheadMs
        val anchor = latestActiveAnchorIndex(anticipatedPosition)
        if (anchor >= 0) return anchor

        val previousIndex = lineIndexAtOrBefore(anticipatedPosition)
        if (previousIndex < 0) return 0
        return (previousIndex + 1).coerceAtMost(lines.lastIndex)
    }
}

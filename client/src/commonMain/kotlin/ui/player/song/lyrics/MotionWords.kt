package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

/**
 * Overlap below this threshold between consecutive sentences of the same voice is treated as a
 * normal line hand-off rather than two simultaneous sentences.
 */
internal const val MOTION_CONSECUTIVE_OVERLAP_TOLERANCE_MS = 120L

/** A complete written word, which may span several individually timed syllables. */
data class MotionWord(val text: String, val startMs: Long, val endMs: Long)

/** One active voice lane in word-synced kinetic lyrics at a given playback timestamp. */
internal data class MotionWordSlot(
    val trackIndex: Int,
    val word: MotionWord?,
    val isBackground: Boolean,
)

internal fun sentencesOverlap(
    prevStartMs: Long,
    prevEndMs: Long,
    prevPosition: LyricsPosition,
    prevBackground: Boolean,
    nextStartMs: Long,
    nextEndMs: Long,
    nextPosition: LyricsPosition,
    nextBackground: Boolean,
): Boolean {
    if (nextStartMs >= prevEndMs) return false
    if (nextStartMs == prevStartMs) return true
    if (prevPosition != nextPosition || prevBackground != nextBackground) return true
    val overlapMs = minOf(prevEndMs, nextEndMs) - nextStartMs
    return overlapMs > MOTION_CONSECUTIVE_OVERLAP_TOLERANCE_MS
}

/**
 * TTML spans are not guaranteed to be whole words: a word can be split into several syllables or a
 * span can contain multiple whitespace-separated words. Whitespace (including
 * [TimedToken.trailingSpace]) ends a word; unseparated spans, clitics and hyphenated fragments form
 * one displayed word. Terminal punctuation attaches to its word but separates it from the following
 * word.
 */
private fun groupTokensToMotionWords(tokens: List<TimedToken>): List<MotionWord> =
    buildList {
        appendLineMotionWords(tokens)
    }.sortedBy(MotionWord::startMs)

private fun MutableList<MotionWord>.appendLineMotionWords(tokens: List<TimedToken>) {
    val text = StringBuilder()
    var startMs = 0L
    var endMs = 0L

    fun emit() {
        val complete = text.toString().trim()
        if (complete.isNotEmpty()) {
            add(MotionWord(complete, startMs, endMs.coerceAtLeast(startMs + 1L)))
        }
        text.clear()
    }

    fun append(fragment: String, fromMs: Long, toMs: Long) {
        if (fragment.isEmpty()) return
        // A new letter after sentence punctuation starts a new word even
        // when the source omitted the whitespace between timed spans.
        if (text.isNotEmpty() && fragment.first().isLetterOrDigit() && text.last() in ".,;:!?…。！？") {
            emit()
        }
        if (text.isEmpty()) {
            startMs = fromMs
            endMs = toMs
        } else {
            endMs = maxOf(endMs, toMs)
        }
        text.append(fragment)
    }

    for (token in tokens) {
        val source = token.text
        val tokenStartMs = token.startMs
        val tokenEndMs = token.endMs
        val duration = (tokenEndMs - tokenStartMs).coerceAtLeast(0L)
        var cursor = 0
        while (cursor < source.length) {
            if (source[cursor].isWhitespace()) {
                emit()
                cursor++
                continue
            }
            val first = cursor
            while (cursor < source.length && !source[cursor].isWhitespace()) cursor++
            val from = tokenStartMs + duration * first / source.length
            val to = tokenStartMs + duration * cursor / source.length
            append(source.substring(first, cursor), from, to)
        }

        // Trailing content can be a space (word boundary), a connector
        // like a hyphen/apostrophe, or punctuation belonging to this word.
        for (character in token.trailingSpace) {
            if (character.isWhitespace()) emit()
            else append(character.toString(), tokenEndMs, tokenEndMs)
        }
    }
    emit() // A line break also separates words, even with no trailing space.
}

private data class MotionWordSentence(
    val startMs: Long,
    val endMs: Long,
    val words: List<MotionWord>,
    val isBackground: Boolean,
    val position: LyricsPosition,
)

private data class TrackWordEntry(
    val word: MotionWord,
    val isBackground: Boolean,
)

private class MotionWordTrack(
    val trackIndex: Int,
    sentences: List<MotionWordSentence>,
) {
    private val spans: List<MotionWordSentence>
    private val entries: List<TrackWordEntry>

    init {
        spans = sentences.mapIndexed { index, sentence ->
            val nextStartMs = sentences.getOrNull(index + 1)?.startMs
            if (nextStartMs != null && nextStartMs < sentence.endMs) {
                sentence.copy(endMs = nextStartMs.coerceAtLeast(sentence.startMs + 1L))
            } else {
                sentence
            }
        }
        val rawEntries = buildList {
            for (sentence in spans) {
                for (word in sentence.words) {
                    val clampedEnd = word.endMs.coerceAtMost(sentence.endMs)
                    if (clampedEnd > word.startMs) {
                        add(
                            TrackWordEntry(
                                word = word.copy(endMs = clampedEnd),
                                isBackground = sentence.isBackground,
                            ),
                        )
                    }
                }
            }
        }
        entries = rawEntries.mapIndexed { index, entry ->
            val nextStartMs = rawEntries.getOrNull(index + 1)?.word?.startMs
            if (nextStartMs != null && nextStartMs < entry.word.endMs) {
                entry.copy(word = entry.word.copy(endMs = nextStartMs))
            } else {
                entry
            }
        }
    }

    fun wordEntryAt(positionMs: Long): TrackWordEntry? {
        var low = 0
        var high = entries.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (entries[mid].word.startMs <= positionMs) low = mid + 1 else high = mid
        }
        val entry = entries.getOrNull(low - 1) ?: return null
        return entry.takeIf { positionMs < it.word.endMs }
    }

    private fun sentenceAt(positionMs: Long): MotionWordSentence? {
        var low = 0
        var high = spans.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (spans[mid].startMs <= positionMs) low = mid + 1 else high = mid
        }
        val span = spans.getOrNull(low - 1) ?: return null
        return span.takeIf { positionMs < it.endMs }
    }

    fun slotAt(positionMs: Long): MotionWordSlot? {
        val activeWord = wordEntryAt(positionMs)
        val activeSentence = sentenceAt(positionMs)
        if (activeWord == null && activeSentence == null) return null
        return MotionWordSlot(
            trackIndex = trackIndex,
            word = activeWord?.word,
            isBackground = activeWord?.isBackground ?: activeSentence?.isBackground ?: false,
        )
    }
}

/**
 * Multi-track binary lookup for word-synced kinetic lyrics. Non-overlapping sentences share track
 * 0 while simultaneous sentences (duets, overlapping vocals, or background vocals) are placed into
 * independent tracks so they animate side-by-side instead of clipping each other.
 */
class MotionWordIndex private constructor(
    private val tracks: List<MotionWordTrack>,
) {
    internal fun hasVisibleAt(positionMs: Long): Boolean {
        for (track in tracks) {
            if (track.wordEntryAt(positionMs) != null) return true
        }
        return false
    }

    internal fun activeSlotsAt(positionMs: Long): List<MotionWordSlot> {
        if (tracks.isEmpty()) return emptyList()
        if (tracks.size == 1) {
            val entry = tracks[0].wordEntryAt(positionMs) ?: return emptyList()
            return listOf(
                MotionWordSlot(
                    trackIndex = 0,
                    word = entry.word,
                    isBackground = entry.isBackground,
                ),
            )
        }
        val slots = ArrayList<MotionWordSlot>(tracks.size)
        var anyWord = false
        for (track in tracks) {
            val slot = track.slotAt(positionMs) ?: continue
            if (slot.word != null) anyWord = true
            slots += slot
        }
        return if (anyWord) slots else emptyList()
    }

    companion object {
        fun fromLines(lines: List<WordsLyric>): MotionWordIndex {
            val sentences = extractMotionWordSentences(lines)
            if (sentences.isEmpty()) return MotionWordIndex(emptyList())
            val buckets = partitionSentencesIntoTracks(sentences)
            val tracks = buckets.mapIndexed { index, trackSentences ->
                MotionWordTrack(index, trackSentences)
            }
            return MotionWordIndex(tracks)
        }
    }
}

private fun extractMotionWordSentences(lines: List<WordsLyric>): List<MotionWordSentence> =
    buildList {
        for (line in lines) {
            val mainWords = groupTokensToMotionWords(line.tokens)
            if (mainWords.isNotEmpty()) {
                add(
                    MotionWordSentence(
                        startMs = mainWords.first().startMs,
                        endMs = mainWords.maxOf(MotionWord::endMs),
                        words = mainWords,
                        isBackground = false,
                        position = line.position,
                    ),
                )
            }
            if (line.backgroundVocals.isNotEmpty()) {
                val bgWords = groupTokensToMotionWords(line.backgroundVocals)
                if (bgWords.isNotEmpty()) {
                    add(
                        MotionWordSentence(
                            startMs = bgWords.first().startMs,
                            endMs = bgWords.maxOf(MotionWord::endMs),
                            words = bgWords,
                            isBackground = true,
                            position = line.position,
                        ),
                    )
                }
            }
        }
    }.sortedWith(compareBy(MotionWordSentence::startMs, MotionWordSentence::isBackground))

private fun partitionSentencesIntoTracks(
    sentences: List<MotionWordSentence>,
): List<List<MotionWordSentence>> {
    val buckets = mutableListOf<MutableList<MotionWordSentence>>()
    for (sentence in sentences) {
        val target = findAvailableTrack(buckets, sentence)
        if (target != null) {
            target += sentence
        } else {
            buckets += mutableListOf(sentence)
        }
    }
    return buckets
}

private fun findAvailableTrack(
    buckets: List<MutableList<MotionWordSentence>>,
    candidate: MotionWordSentence,
): MutableList<MotionWordSentence>? {
    for (bucket in buckets) {
        val prev = bucket.last()
        val overlaps = sentencesOverlap(
            prevStartMs = prev.startMs,
            prevEndMs = prev.endMs,
            prevPosition = prev.position,
            prevBackground = prev.isBackground,
            nextStartMs = candidate.startMs,
            nextEndMs = candidate.endMs,
            nextPosition = candidate.position,
            nextBackground = candidate.isBackground,
        )
        if (!overlaps) return bucket
    }
    return null
}

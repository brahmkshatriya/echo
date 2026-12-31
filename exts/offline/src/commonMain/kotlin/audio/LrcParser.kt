package dev.brahmkshatriya.echo.offline.audio

import dev.brahmkshatriya.echo.models.Lyrics

/**
 * Parses plain text, standard `[mm:ss.xx]` line-synced LRC, and enhanced `<mm:ss.xx>` word-synced
 * LRC lyrics into Echo's [Lyrics.Content] model.
 */
object LrcParser {
    private val lineTimestampRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordTimestampRegex = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val offsetTagRegex = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)
    private val metadataTagRegex = Regex(
        """^\[(?:ti|ar|al|au|by|offset|re|ve|length|la|tool|id):.*]$""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(raw: String?): Lyrics.Content? {
        val text = raw?.trimStart('\uFEFF')?.replace("\r\n", "\n")?.replace('\r', '\n')?.trim()
        if (text.isNullOrEmpty()) return null

        var offsetMs = 0L
        val rawTimedEntries = mutableListOf<Pair<Long, String>>()
        val plainLines = mutableListOf<String>()

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val offsetMatch = offsetTagRegex.matchEntire(line)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                continue
            }
            val matches = lineTimestampRegex.findAll(line).toList()
            if (matches.isEmpty()) {
                if (!metadataTagRegex.matches(line)) plainLines += line
                continue
            }
            val body = lineTimestampRegex.replace(line, "").trim()
            for (match in matches) {
                rawTimedEntries += parseTimestampMs(match) to body
            }
        }

        if (rawTimedEntries.isEmpty()) {
            val joined = plainLines.joinToString("\n").trim()
            return joined.takeIf { it.isNotEmpty() }?.let { Lyrics.Simple(it) }
        }

        val sorted = rawTimedEntries
            .map { [rawStartMs, body] -> (rawStartMs + offsetMs).coerceAtLeast(0L) to body }
            .sortedBy { it.first }
        val hasWordTags = sorted.any { wordTimestampRegex.containsMatchIn(it.second) }
        return if (hasWordTags) {
            buildWordLyrics(sorted, offsetMs)
        } else {
            buildLineLyrics(sorted)
        }
    }

    private fun buildLineLyrics(sorted: List<Pair<Long, String>>): Lyrics.Line {
        val lines = sorted.mapIndexed { index, [startMs, body] ->
            val endMs = nextStrictlyGreaterStartMs(sorted, index, startMs) ?: (startMs + 4_000L)
            Lyrics.LineLyric(
                startMs = startMs,
                endMs = endMs,
                text = body,
            )
        }
        return Lyrics.Line(lines)
    }

    private fun buildWordLyrics(
        sorted: List<Pair<Long, String>>,
        offsetMs: Long,
    ): Lyrics.Word {
        val lines = sorted.mapIndexed { index, [lineStartMs, body] ->
            val lineEndMs = nextStrictlyGreaterStartMs(sorted, index, lineStartMs) ?: (lineStartMs + 4_000L)
            val tokens = parseWordTokens(body, lineStartMs, lineEndMs, offsetMs)
            Lyrics.WordsLyric(
                startMs = lineStartMs,
                endMs = lineEndMs,
                tokens = tokens,
            )
        }
        return Lyrics.Word(lines)
    }

    private fun nextStrictlyGreaterStartMs(
        sorted: List<Pair<Long, String>>,
        fromIndex: Int,
        startMs: Long,
    ): Long? {
        for (i in (fromIndex + 1) until sorted.size) {
            val candidate = sorted[i].first
            if (candidate > startMs) return candidate
        }
        return null
    }

    private fun parseWordTokens(
        body: String,
        lineStartMs: Long,
        lineEndMs: Long,
        offsetMs: Long,
    ): List<Lyrics.TimedToken> {
        val matches = wordTimestampRegex.findAll(body).toList()
        if (matches.isEmpty()) {
            return if (body.isEmpty()) {
                emptyList()
            } else {
                listOf(Lyrics.TimedToken(text = body, startMs = lineStartMs, endMs = lineEndMs))
            }
        }
        val tokens = mutableListOf<Lyrics.TimedToken>()
        val prefix = body.substring(0, matches.first().range.first)
        if (prefix.isNotEmpty()) {
            val firstWordStart = (parseTimestampMs(matches.first()) + offsetMs).coerceAtLeast(lineStartMs)
            val tokenEnd = firstWordStart.takeIf { it > lineStartMs } ?: lineEndMs
            tokens += makeToken(prefix, lineStartMs, tokenEnd)
        }
        for (i in matches.indices) {
            val current = matches[i]
            val startMs = (parseTimestampMs(current) + offsetMs).coerceAtLeast(0L)
            val nextStart = matches.getOrNull(i + 1)?.let { (parseTimestampMs(it) + offsetMs).coerceAtLeast(startMs) }
            val endIndex = matches.getOrNull(i + 1)?.range?.first ?: body.length
            val chunk = body.substring(current.range.last + 1, endIndex)
            if (chunk.isEmpty()) continue
            val tokenEnd = (nextStart ?: lineEndMs).coerceAtLeast(startMs + 100L)
            tokens += makeToken(chunk, startMs, tokenEnd)
        }
        return tokens
    }

    private fun makeToken(rawChunk: String, startMs: Long, endMs: Long): Lyrics.TimedToken {
        val trailingSpace = if (rawChunk.lastOrNull()?.isWhitespace() == true) " " else ""
        val text = rawChunk.trim()
        return Lyrics.TimedToken(
            text = text,
            startMs = startMs,
            endMs = endMs,
            trailingSpace = trailingSpace,
        )
    }

    private fun parseTimestampMs(match: MatchResult): Long {
        val minutes = match.groupValues[1].toLongOrNull() ?: 0L
        val seconds = match.groupValues[2].toLongOrNull() ?: 0L
        val fracRaw = match.groupValues[3]
        val millis = when (fracRaw.length) {
            0 -> 0L
            1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
            2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
            else -> fracRaw.take(3).toLongOrNull() ?: 0L
        }
        return minutes * 60_000L + seconds * 1_000L + millis
    }
}

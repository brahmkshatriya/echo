package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.models.StreamMedia

@Immutable
data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

private val HTML_TAG_REGEX = Regex("<[^>]+>")
private val ASS_OVERRIDE_REGEX = Regex("\\{[^}]*\\}")

/**
 * Parses WebVTT, SubRip (SRT), or SubStation Alpha (ASS/SSA) subtitle files into sorted [SubtitleCue]s.
 */
internal fun parseSubtitles(
    content: String,
    format: StreamMedia.Subtitle.SubtitleFormat,
): List<SubtitleCue> {
    val clean = content.removePrefix("\uFEFF")
    val cues = when (format) {
        StreamMedia.Subtitle.SubtitleFormat.Vtt -> parseVttOrSrt(clean, isVtt = true)
        StreamMedia.Subtitle.SubtitleFormat.Srt -> parseVttOrSrt(clean, isVtt = false)
        StreamMedia.Subtitle.SubtitleFormat.Ass -> parseAss(clean)
    }
    return cues.sortedWith(compareBy({ it.startMs }, { it.endMs }))
}

/**
 * Returns the active caption text at [positionMs], joining simultaneous cues with newlines,
 * or `null` when no cue is active.
 */
fun List<SubtitleCue>.activeTextAt(positionMs: Long): String? {
    if (isEmpty() || positionMs < 0L) return null
    val active = mutableListOf<String>()
    for (cue in this) {
        if (cue.startMs > positionMs) break
        if (positionMs < cue.endMs && cue.text.isNotBlank()) {
            active += cue.text
        }
    }
    return if (active.isEmpty()) null else active.joinToString("\n")
}

private fun parseVttOrSrt(content: String, isVtt: Boolean): List<SubtitleCue> {
    val cues = mutableListOf<SubtitleCue>()
    val lines = content.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    var index = 0
    while (index < lines.size) {
        val rawLine = lines[index].trim()
        if (rawLine.isEmpty()) {
            index++
            continue
        }
        if (isVtt && isVttMetadataBlock(rawLine)) {
            index = skipUntilBlankLine(lines, index + 1)
            continue
        }
        val timingLine = when {
            rawLine.contains("-->") -> rawLine
            index + 1 < lines.size && lines[index + 1].contains("-->") -> {
                index++
                lines[index].trim()
            }
            else -> {
                index++
                continue
            }
        }
        val timing = parseCueTimingRange(timingLine)
        index++
        val textLines = mutableListOf<String>()
        while (index < lines.size && lines[index].isNotBlank()) {
            textLines += lines[index]
            index++
        }
        if (timing != null && textLines.isNotEmpty()) {
            val cleaned = cleanCaptionText(textLines.joinToString("\n"))
            if (cleaned.isNotEmpty()) {
                cues += SubtitleCue(startMs = timing.first, endMs = timing.second, text = cleaned)
            }
        }
    }
    return cues
}

private fun isVttMetadataBlock(line: String): Boolean =
    line.startsWith("WEBVTT", ignoreCase = true) ||
        line.startsWith("NOTE", ignoreCase = true) ||
        line.startsWith("STYLE", ignoreCase = true) ||
        line.startsWith("REGION", ignoreCase = true)

private fun skipUntilBlankLine(lines: List<String>, startIndex: Int): Int {
    var idx = startIndex
    while (idx < lines.size && lines[idx].isNotBlank()) {
        idx++
    }
    return idx
}

private fun parseCueTimingRange(line: String): Pair<Long, Long>? {
    val arrow = line.indexOf("-->")
    if (arrow < 0) return null
    val startToken = line.substring(0, arrow).trim()
    val endSection = line.substring(arrow + 3).trim()
    val endToken = endSection.takeWhile { !it.isWhitespace() }
    val startMs = parseTimestampMs(startToken) ?: return null
    val endMs = parseTimestampMs(endToken) ?: return null
    if (endMs <= startMs) return null
    return startMs to endMs
}

private fun parseTimestampMs(token: String): Long? {
    val normalized = token.trim().replace(',', '.')
    val parts = normalized.split(':')
    if (parts.size != 2 && parts.size != 3) return null
    val hours = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0L
    val minutes = parts[parts.size - 2].toLongOrNull() ?: return null
    val secParts = parts.last().split('.')
    val seconds = secParts[0].toLongOrNull() ?: return null
    val millis = when {
        secParts.size < 2 -> 0L
        secParts[1].isEmpty() -> 0L
        else -> {
            val digits = secParts[1].take(3).padEnd(3, '0')
            digits.toLongOrNull() ?: return null
        }
    }
    return ((hours * 3600L + minutes * 60L + seconds) * 1000L) + millis
}

private fun parseAss(content: String): List<SubtitleCue> {
    val cues = mutableListOf<SubtitleCue>()
    val lines = content.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    var inEvents = false
    var startIdx = 1
    var endIdx = 2
    var textIdx = 9
    var fieldCount = 10

    for (raw in lines) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith(";")) continue
        if (line.startsWith("[") && line.endsWith("]")) {
            inEvents = line.equals("[Events]", ignoreCase = true)
            continue
        }
        if (!inEvents) continue
        if (line.startsWith("Format:", ignoreCase = true)) {
            val fields = line.substringAfter(':').split(',').map { it.trim().lowercase() }
            fieldCount = fields.size.coerceAtLeast(3)
            fields.indexOf("start").takeIf { it >= 0 }?.let { startIdx = it }
            fields.indexOf("end").takeIf { it >= 0 }?.let { endIdx = it }
            fields.indexOf("text").takeIf { it >= 0 }?.let { textIdx = it }
            continue
        }
        if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
        val payload = line.substringAfter(':').trimStart()
        val parts = splitAssDialogue(payload, fieldCount)
        if (parts.size <= maxOf(startIdx, endIdx, textIdx)) continue
        val startMs = parseAssTimestampMs(parts[startIdx]) ?: continue
        val endMs = parseAssTimestampMs(parts[endIdx]) ?: continue
        if (endMs <= startMs) continue
        val text = cleanAssText(parts[textIdx])
        if (text.isNotEmpty()) {
            cues += SubtitleCue(startMs = startMs, endMs = endMs, text = text)
        }
    }
    return cues
}

private fun splitAssDialogue(payload: String, fieldCount: Int): List<String> {
    val result = mutableListOf<String>()
    var cursor = 0
    while (result.size < fieldCount - 1) {
        val comma = payload.indexOf(',', cursor)
        if (comma < 0) break
        result += payload.substring(cursor, comma).trim()
        cursor = comma + 1
    }
    result += payload.substring(cursor)
    return result
}

private fun parseAssTimestampMs(token: String): Long? {
    val parts = token.trim().split(':')
    if (parts.size != 3) return null
    val hours = parts[0].toLongOrNull() ?: return null
    val minutes = parts[1].toLongOrNull() ?: return null
    val secParts = parts[2].split('.')
    val seconds = secParts[0].toLongOrNull() ?: return null
    val centis = if (secParts.size >= 2) {
        secParts[1].take(2).padEnd(2, '0').toLongOrNull() ?: return null
    } else {
        0L
    }
    return ((hours * 3600L + minutes * 60L + seconds) * 1000L) + centis * 10L
}

private fun cleanAssText(raw: String): String =
    raw.replace(ASS_OVERRIDE_REGEX, "")
        .replace("\\N", "\n")
        .replace("\\n", "\n")
        .replace("\\h", " ")
        .lines()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .joinToString("\n")

private fun cleanCaptionText(raw: String): String =
    raw.replace(HTML_TAG_REGEX, "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&nbsp;", " ")
        .replace("&#39;", "'")
        .lines()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .joinToString("\n")

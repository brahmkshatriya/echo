package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

object TtmlLyricsParser {
    private val bodyRegex = Regex(pattern = "(?is)<body\\b[^>]*>(.*?)</body>")
    private val divRegex = Regex(pattern = "(?is)<div\\b[^>]*>(.*?)</div>")
    private val paragraphRegex = Regex(pattern = "(?is)<p\\b([^>]*)>(.*?)</p>")
    private val spanRegex = Regex(pattern = "(?is)<span\\b([^>]*)>(.*?)</span>")
    private val spanTagRegex = Regex(pattern = "(?is)<(/?)span\\b([^>]*)>")
    private val attributeRegex = Regex(pattern = "(?s)([A-Za-z_][\\w:.-]*)\\s*=\\s*([\"'])(.*?)\\2")
    private val closingBlockTagRegex = Regex("</(?:p|div)>", RegexOption.IGNORE_CASE)
    private val tagRegex = Regex("<[^>]+>")
    private val brTagRegex = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val horizontalWhitespaceRegex = Regex("[ \\t\\r\\f\\u000B]+")
    private val newlineSurroundingSpacesRegex = Regex(" *\\n *")

    fun parse(ttml: String): Lyrics {
        val wordLines = mutableListOf<WordsLyric>()
        val lineLines = mutableListOf<LineLyric>()

        paragraphRegex.findAll(ttml).forEach { paragraph ->
            val attrs = parseAttributes(paragraph.groupValues[1])
            val body = paragraph.groupValues[2]
            val startMs = parseTimeMs(attrs["begin"]) ?: return@forEach
            val explicitEndMs =
                parseTimeMs(attrs["end"]) ?: parseTimeMs(attrs["dur"])?.let(startMs::plus)

            val parsedSpans = parseSpans(body)
            val translations = parsedSpans.translations
            val tokens = parsedSpans.tokens
            val backgroundVocals = parsedSpans.backgroundVocals

            val paragraphEndMs =
                (explicitEndMs
                    ?: tokens.maxOfOrNull(TimedToken::endMs)
                    ?: backgroundVocals.maxOfOrNull(TimedToken::endMs)
                    ?: startMs).coerceAtLeast(startMs)
            val position = parsePosition(attrs)

            if (tokens.isNotEmpty())
                wordLines +=
                    WordsLyric(
                        startMs = startMs,
                        endMs = paragraphEndMs,
                        tokens = tokens,
                        translations = translations,
                        backgroundVocals = backgroundVocals,
                        position = position,
                    )
            else {
                val textWithoutTranslations = removeTranslationSpans(body)
                val text = plainText(textWithoutTranslations)
                if (text.isNotEmpty())
                    lineLines +=
                        LineLyric(
                            startMs = startMs,
                            endMs = paragraphEndMs,
                            text = text,
                            translations = translations,
                            position = position,
                        )
            }
        }

        return when {
            wordLines.isNotEmpty() -> Lyrics.Word(wordLines.sortedBy(WordsLyric::startMs))
            lineLines.isNotEmpty() -> Lyrics.Line(lineLines.sortedBy(LineLyric::startMs))
            else -> Lyrics.Simple(extractPlainBody(ttml))
        }
    }

    private fun extractPlainBody(ttml: String): String {
        val body = bodyRegex.find(ttml)?.groupValues?.get(1) ?: ttml
        val divs = divRegex.findAll(body).toList()
        if (divs.isNotEmpty()) {
            val stanzas = divs.mapNotNull { div ->
                extractPlainLines(div.groupValues[1]).takeIf(String::isNotEmpty)
            }
            if (stanzas.isNotEmpty()) return stanzas.joinToString("\n\n")
        }
        return extractPlainLines(body)
    }

    private fun extractPlainLines(container: String): String {
        val paragraphs = paragraphRegex.findAll(container).mapNotNull { match ->
            plainText(match.groupValues[2]).takeIf(String::isNotEmpty)
        }.toList()
        if (paragraphs.isNotEmpty()) return paragraphs.joinToString("\n")
        return plainText(closingBlockTagRegex.replace(container, "\n"))
    }

    private data class ParsedSpans(
        val tokens: List<TimedToken>,
        val translations: List<Translation>,
        val backgroundVocals: List<TimedToken>,
    )

    private data class SpanContext(
        val attrs: Map<String, String>,
        val background: Boolean,
        val translation: Boolean,
        val text: StringBuilder = StringBuilder(),
        var hasTimedDescendant: Boolean = false,
    )

    private data class EmittedToken(val background: Boolean, val index: Int)

    private fun parseSpans(body: String): ParsedSpans {
        val tokens = mutableListOf<TimedToken>()
        val translations = mutableListOf<Translation>()
        val backgroundVocals = mutableListOf<TimedToken>()
        val stack = mutableListOf<SpanContext>()
        var cursor = 0
        var pendingWhitespace = false
        var lastEmittedToken: EmittedToken? = null

        fun appendText(rawText: String) {
            if (rawText.isEmpty()) return
            stack.forEach { it.text.append(rawText) }
            if (lastEmittedToken != null && rawText.any(Char::isWhitespace))
                pendingWhitespace = true
        }

        fun addToken(token: TimedToken, background: Boolean) {
            val previous = lastEmittedToken
            if (pendingWhitespace && previous != null && previous.background == background) {
                val list = if (background) backgroundVocals else tokens
                val oldToken = list[previous.index]
                if (oldToken.trailingSpace.isEmpty())
                    list[previous.index] = oldToken.copy(trailingSpace = " ")
            }
            pendingWhitespace = false

            val list = if (background) backgroundVocals else tokens
            list += token
            lastEmittedToken = EmittedToken(background = background, index = list.lastIndex)
        }

        spanTagRegex.findAll(body).forEach { tag ->
            appendText(body.substring(cursor, tag.range.first))
            cursor = tag.range.last + 1

            val closing = tag.groupValues[1].isNotEmpty()
            if (!closing) {
                val attrs = parseAttributes(tag.groupValues[2])
                val role = attrs.role()
                val parent = stack.lastOrNull()
                stack +=
                    SpanContext(
                        attrs = attrs,
                        background = parent?.background == true || role.isBackgroundRole(),
                        translation = parent?.translation == true || role.isTranslationRole(),
                    )
                return@forEach
            }

            val context = stack.removeLastOrNull() ?: return@forEach
            val text = plainText(context.text.toString())
            val tokenStartMs = parseTimeMs(context.attrs["begin"])
            val tokenEndMs =
                parseTimeMs(context.attrs["end"])
                    ?: parseTimeMs(context.attrs["dur"])?.let { duration ->
                        tokenStartMs?.plus(duration)
                    }
            val isTimed = tokenStartMs != null && tokenEndMs != null

            if (context.translation) {
                if (text.isNotEmpty()) {
                    val language = context.attrs["xml:lang"] ?: context.attrs["lang"] ?: "und"
                    translations += Translation(language, text)
                }
            } else if (isTimed && !context.hasTimedDescendant && text.isNotEmpty())
                addToken(
                    token = TimedToken(
                        text = text,
                        startMs = tokenStartMs,
                        endMs = tokenEndMs.coerceAtLeast(tokenStartMs),
                    ),
                    background = context.background,
                )

            if (isTimed || context.hasTimedDescendant) stack.lastOrNull()?.hasTimedDescendant = true
        }
        appendText(body.substring(cursor))

        return ParsedSpans(
            tokens = tokens.sortedBy(TimedToken::startMs),
            translations = translations,
            backgroundVocals = backgroundVocals.sortedBy(TimedToken::startMs),
        )
    }

    private fun Map<String, String>.role(): String =
        entries
            .firstOrNull { it.key.endsWith(":role") || it.key == "role" }
            ?.value
            ?.lowercase()
            .orEmpty()

    private fun String.isTranslationRole(): Boolean = "translation" in this || "translated" in this

    private fun String.isBackgroundRole(): Boolean =
        "background" in this || "x-bg" in this || "x-background" in this

    private fun parseAttributes(source: String): Map<String, String> = buildMap {
        attributeRegex.findAll(source).forEach { match ->
            put(match.groupValues[1], decodeXml(match.groupValues[3]))
        }
    }

    private fun parsePosition(attrs: Map<String, String>): LyricsPosition {
        val value =
            attrs.entries
                .firstOrNull { it.key.endsWith(":textAlign") || it.key == "textAlign" }
                ?.value
                ?.lowercase()
        return if (value == "end" || value == "right") LyricsPosition.End else LyricsPosition.Start
    }

    private fun removeTranslationSpans(body: String): String =
        spanRegex.replace(body) { match ->
            val attrs = parseAttributes(match.groupValues[1])
            val role =
                attrs.entries
                    .firstOrNull { it.key.endsWith(":role") || it.key == "role" }
                    ?.value
                    ?.lowercase()
                    .orEmpty()
            if ("translation" in role || "translated" in role) "" else match.value
        }

    private fun plainText(source: String): String =
        decodeXml(
            source
                .replace(brTagRegex, "\n")
                .replace(tagRegex, ""),
        )
            .replace(horizontalWhitespaceRegex, " ")
            .replace(newlineSurroundingSpacesRegex, "\n")
            .trim()

    private fun decodeXml(value: String): String =
        value
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")

    fun parseTimeMs(value: String?): Long? {
        val raw = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (raw.endsWith("ms", ignoreCase = true)) return raw.dropLast(2).toDoubleOrNull()?.toLong()
        if (raw.endsWith("s", ignoreCase = true))
            return raw.dropLast(1).toDoubleOrNull()?.times(1_000.0)?.toLong()

        val parts = raw.split(':')
        if (parts.size !in 2..3) return null
        val seconds = parts.last().toDoubleOrNull() ?: return null
        val minutes = parts[parts.lastIndex - 1].toLongOrNull() ?: return null
        val hours = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0L
        return ((hours * 3_600L + minutes * 60L) * 1_000L + seconds * 1_000.0).toLong()
    }
}

object LrcLyricsParser {
    private val timestampRegex = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val enhancedInlineTagRegex = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")
    private val metadataRegex = Regex("^\\[[A-Za-z]+:.*]$")
    private val horizontalWhitespaceRegex = Regex("[ \\t]+")

    private fun parseTimestampMs(match: MatchResult): Long {
        val minutes = match.groupValues[1].toLong()
        val seconds = match.groupValues[2].toLong()
        val fractionText = match.groupValues[3]
        val fractionMs =
            when (fractionText.length) {
                0 -> 0L
                1 -> fractionText.toLong() * 100L
                2 -> fractionText.toLong() * 10L
                else -> fractionText.take(3).padEnd(3, '0').toLong()
            }
        return (minutes * 60L + seconds) * 1_000L + fractionMs
    }

    fun parse(lrc: String): Lyrics {
        data class Entry(val startMs: Long, val text: String, val explicitEndMs: Long? = null)

        val entries =
            buildList {
                lrc.lineSequence().forEach { rawLine ->
                    val line = rawLine.trimEnd()
                    if (line.isBlank() || metadataRegex.matches(line)) return@forEach
                    val timestamps = timestampRegex.findAll(line).toList()
                    if (timestamps.isEmpty()) return@forEach

                    val leadingTimestamps = collectLeadingTimestamps(line, timestamps)
                    val activeTimestamps = leadingTimestamps.ifEmpty { listOf(timestamps.first()) }
                    val rawBody = if (leadingTimestamps.isNotEmpty()) {
                        line.substring(leadingTimestamps.last().range.last + 1)
                    } else {
                        line
                    }
                    val text = rawBody
                        .replace(timestampRegex, " ")
                        .replace(enhancedInlineTagRegex, "")
                        .replace(horizontalWhitespaceRegex, " ")
                        .trim()
                    val trailingEndMs = if (
                        activeTimestamps.size == 1 &&
                        timestamps.size > 1 &&
                        timestamps.last().range.last == line.lastIndex
                    ) {
                        parseTimestampMs(timestamps.last())
                    } else {
                        null
                    }
                    activeTimestamps.forEach { timestamp ->
                        val startMs = parseTimestampMs(timestamp)
                        add(Entry(startMs, text, trailingEndMs?.coerceAtLeast(startMs)))
                    }
                }
            }.sortedBy(Entry::startMs)

        if (entries.isEmpty()) {
            val plain =
                lrc.lineSequence()
                    .filterNot { metadataRegex.matches(it.trim()) }
                    .joinToString("\n") {
                        it.replace(timestampRegex, "").replace(enhancedInlineTagRegex, "")
                    }
                    .trim()
            return Lyrics.Simple(plain)
        }

        val lines =
            entries.mapIndexed { index, entry ->
                var nextStartMs: Long? = null
                for (i in (index + 1) until entries.size) {
                    val candidate = entries[i].startMs
                    if (candidate > entry.startMs) {
                        nextStartMs = candidate
                        break
                    }
                }
                val endMs = entry.explicitEndMs
                    ?: nextStartMs
                    ?: (entry.startMs + 4_000L)
                LineLyric(startMs = entry.startMs, endMs = endMs, text = entry.text)
            }
        return Lyrics.Line(lines)
    }

    private fun collectLeadingTimestamps(
        line: String,
        timestamps: List<MatchResult>,
    ): List<MatchResult> {
        val leading = mutableListOf<MatchResult>()
        var cursor = 0
        for (timestamp in timestamps) {
            if (line.substring(cursor, timestamp.range.first).isNotBlank()) break
            leading += timestamp
            cursor = timestamp.range.last + 1
        }
        return leading
    }
}

object LrcLibLyricsParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseJson(response: String): Lyrics {
        val root = try {
            json.parseToJsonElement(response) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return Lyrics.Simple("")
        if ((root["instrumental"] as? JsonPrimitive)?.booleanOrNull == true) return Lyrics.Simple("")
        val synced = (root["syncedLyrics"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        if (synced != null) return LrcLyricsParser.parse(synced)

        val plain = (root["plainLyrics"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return Lyrics.Simple(plain)
    }
}

internal val JsonPrimitive.contentOrNull: String?
    get() = if (isString) content else content.takeIf { it != "null" }

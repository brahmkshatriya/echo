package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

private val HeadingRegex = Regex("""^(#{1,6})\s+(.+?)(?:\s+#+\s*)?$""")
private val HorizontalRuleRegex = Regex("""^\s{0,3}([-*_])(?:\s*\1){2,}\s*$""")
private val BlockquoteRegex = Regex("""^\s{0,3}>\s?(.*)$""")
private val UnorderedListRegex = Regex("""^(\s*)[-*+]\s+(.+)$""")
private val OrderedListRegex = Regex("""^(\s*)(\d+[.)])\s+(.+)$""")
private val CodeFenceRegex = Regex("""^\s{0,3}(`{3,}|~{3,}).*$""")

private const val ESCAPABLE_PUNCTUATION = """\*_~`[]()<>#+-.!"""

private val BlockedUrlSchemes = setOf("javascript", "vbscript", "data", "file")
private val UrlSchemeRegex = Regex("""^[a-z][a-z0-9+.-]*$""")

private data class MarkdownPalette(
    val linkStyles: TextLinkStyles,
    val headingColor: Color,
    val quoteColor: Color,
    val quoteBarColor: Color,
    val ruleColor: Color,
    val codeBackground: Color,
)

@Composable
internal fun ExpandableMarkdownText(
    markdown: String,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    resetKey: Any? = markdown,
    collapsedMaxLines: Int = 3,
    style: TextStyle = typography.bodyMedium,
    color: Color = colorScheme.onSurfaceVariant,
) {
    var expanded by rememberSaveable(resetKey) { mutableStateOf(false) }
    var canExpand by remember(markdown, collapsedMaxLines) { mutableStateOf(false) }
    val annotated = rememberMarkdownAnnotatedString(
        markdown = markdown,
        onLinkClick = onLinkClick,
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = motionScheme.defaultSpatialSpec()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    enabled = !expanded && canExpand,
                    onClick = { expanded = true },
                )
                .padding(vertical = 2.dp),
        ) {
            Text(
                text = annotated,
                style = style,
                color = color,
                maxLines = if (expanded) Int.MAX_VALUE else collapsedMaxLines,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { result ->
                    if (!expanded) {
                        canExpand = result.hasVisualOverflow
                    }
                },
            )
        }
        if (canExpand || expanded) {
            Text(
                text = if (expanded) "Show less" else "Read more",
                style = typography.labelMedium,
                color = colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun rememberMarkdownAnnotatedString(
    markdown: String,
    onLinkClick: (String) -> Unit,
): AnnotatedString {
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)
    val linkColor = colorScheme.primary
    val headingColor = colorScheme.onSurface
    val quoteColor = colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
    val codeBackground = colorScheme.onSurface.copy(alpha = 0.08f)

    return remember(markdown, linkColor, headingColor, quoteColor, codeBackground) {
        val palette = MarkdownPalette(
            linkStyles = TextLinkStyles(
                style = SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                ),
                focusedStyle = SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                ),
                hoveredStyle = SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                ),
                pressedStyle = SpanStyle(
                    color = linkColor.copy(alpha = 0.7f),
                    textDecoration = TextDecoration.Underline,
                ),
            ),
            headingColor = headingColor,
            quoteColor = quoteColor,
            quoteBarColor = linkColor.copy(alpha = 0.65f),
            ruleColor = quoteColor.copy(alpha = 0.45f),
            codeBackground = codeBackground,
        )
        parseMarkdownToAnnotatedString(
            markdown = markdown,
            palette = palette,
            onLinkClick = { url -> currentOnLinkClick(url) },
        )
    }
}

private fun parseMarkdownToAnnotatedString(
    markdown: String,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
): AnnotatedString {
    val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n').trim()
    if (normalized.isEmpty()) return AnnotatedString("")

    val lines = normalized.split('\n')
    return buildAnnotatedString {
        var inCodeBlock = false
        var fenceChar = '`'
        var fenceLength = 3
        var blankRun = 0
        var hasEmittedLine = false

        for (rawLine in lines) {
            if (inCodeBlock) {
                val trimmed = rawLine.trim()
                if (trimmed.length >= fenceLength && trimmed.all { it == fenceChar }) {
                    inCodeBlock = false
                } else {
                    if (hasEmittedLine) append('\n')
                    hasEmittedLine = true
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = palette.codeBackground)) {
                        append(rawLine)
                    }
                }
                continue
            }

            val fenceMatch = CodeFenceRegex.matchEntire(rawLine)
            if (fenceMatch != null) {
                val fence = fenceMatch.groupValues[1]
                fenceChar = fence[0]
                fenceLength = fence.length
                inCodeBlock = true
                blankRun = 0
                continue
            }

            if (rawLine.isBlank()) {
                blankRun++
                if (hasEmittedLine && blankRun == 1) {
                    append('\n')
                }
                continue
            }

            if (hasEmittedLine) append('\n')
            hasEmittedLine = true
            blankRun = 0

            appendMarkdownBlockLine(
                line = rawLine,
                palette = palette,
                onLinkClick = onLinkClick,
            )
        }
    }
}

private fun AnnotatedString.Builder.appendMarkdownBlockLine(
    line: String,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
) {
    val headingMatch = HeadingRegex.matchEntire(line)
    if (headingMatch != null) {
        val level = headingMatch.groupValues[1].length
        val fontSize = when (level) {
            1 -> 1.22.em
            2 -> 1.14.em
            else -> 1.06.em
        }
        withStyle(
            SpanStyle(
                fontWeight = FontWeight.SemiBold,
                fontSize = fontSize,
                color = palette.headingColor,
            ),
        ) {
            appendInlineMarkdown(headingMatch.groupValues[2], palette, onLinkClick)
        }
        return
    }

    if (HorizontalRuleRegex.matches(line)) {
        withStyle(SpanStyle(color = palette.ruleColor)) {
            append("────────")
        }
        return
    }

    val quoteMatch = BlockquoteRegex.matchEntire(line)
    if (quoteMatch != null) {
        withStyle(SpanStyle(color = palette.quoteBarColor, fontWeight = FontWeight.Bold)) {
            append("▎ ")
        }
        withStyle(SpanStyle(color = palette.quoteColor, fontStyle = FontStyle.Italic)) {
            appendInlineMarkdown(quoteMatch.groupValues[1], palette, onLinkClick)
        }
        return
    }

    val ulMatch = UnorderedListRegex.matchEntire(line)
    if (ulMatch != null) {
        val indentLevel = (ulMatch.groupValues[1].length / 2).coerceAtMost(4)
        append("  ".repeat(indentLevel))
        append("• ")
        appendInlineMarkdown(ulMatch.groupValues[2], palette, onLinkClick)
        return
    }

    val olMatch = OrderedListRegex.matchEntire(line)
    if (olMatch != null) {
        val indentLevel = (olMatch.groupValues[1].length / 2).coerceAtMost(4)
        append("  ".repeat(indentLevel))
        withStyle(SpanStyle(fontWeight = FontWeight.Medium)) {
            append(olMatch.groupValues[2])
            append(' ')
        }
        appendInlineMarkdown(olMatch.groupValues[3], palette, onLinkClick)
        return
    }

    appendInlineMarkdown(line, palette, onLinkClick)
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    text: String,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
    insideLink: Boolean = false,
) {
    var i = 0
    val len = text.length
    while (i < len) {
        val ch = text[i]

        if (ch == '\\' && i + 1 < len && text[i + 1] in ESCAPABLE_PUNCTUATION) {
            append(text[i + 1])
            i += 2
            continue
        }

        if (ch == '`') {
            val end = appendInlineCode(text, i, palette)
            if (end > i) {
                i = end
                continue
            }
        }

        if (!insideLink && (ch == '[' || (ch == '!' && i + 1 < len && text[i + 1] == '['))) {
            val startBracket = if (ch == '!') i + 1 else i
            val end = appendMarkdownLink(text, startBracket, palette, onLinkClick)
            if (end > startBracket) {
                i = end
                continue
            }
        }

        if (!insideLink && ch == '<') {
            val end = appendAngleAutolink(text, i, palette, onLinkClick)
            if (end > i) {
                i = end
                continue
            }
        }

        if (!insideLink && isPotentialBareUrlStart(text, i)) {
            val end = appendBareUrl(text, i, palette, onLinkClick)
            if (end > i) {
                i = end
                continue
            }
        }

        val styledEnd = tryAppendStyledSpan(text, i, palette, onLinkClick, insideLink)
        if (styledEnd > i) {
            i = styledEnd
            continue
        }

        append(ch)
        i++
    }
}

private fun AnnotatedString.Builder.appendInlineCode(
    text: String,
    start: Int,
    palette: MarkdownPalette,
): Int {
    var tickCount = 0
    while (start + tickCount < text.length && text[start + tickCount] == '`') {
        tickCount++
    }
    val delim = "`".repeat(tickCount)
    val closeIdx = text.indexOf(delim, start + tickCount)
    if (closeIdx <= start + tickCount) return start
    val code = text.substring(start + tickCount, closeIdx)
    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = palette.codeBackground)) {
        append(code)
    }
    return closeIdx + tickCount
}

private fun AnnotatedString.Builder.appendMarkdownLink(
    text: String,
    bracketStart: Int,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
): Int {
    val bracketEnd = findMatchingBracket(text, bracketStart) ?: return bracketStart
    if (bracketEnd + 1 >= text.length || text[bracketEnd + 1] != '(') return bracketStart
    val parenEnd = findMatchingParen(text, bracketEnd + 1) ?: return bracketStart

    val rawLabel = text.substring(bracketStart + 1, bracketEnd)
    val rawDest = text.substring(bracketEnd + 2, parenEnd).trim()
    val url = extractDestinationUrl(rawDest) ?: return bracketStart
    val normalizedUrl = normalizeSafeUrl(url) ?: return bracketStart

    val displayLabel = rawLabel.ifBlank { normalizedUrl }
    val link = LinkAnnotation.Clickable(
        tag = normalizedUrl,
        styles = palette.linkStyles,
        linkInteractionListener = { onLinkClick(normalizedUrl) },
    )
    withLink(link) {
        appendInlineMarkdown(displayLabel, palette, onLinkClick, insideLink = true)
    }
    return parenEnd + 1
}

private fun AnnotatedString.Builder.appendAngleAutolink(
    text: String,
    start: Int,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
): Int {
    val end = text.indexOf('>', start + 1)
    if (end <= start + 1) return start
    val inner = text.substring(start + 1, end).trim()
    if (inner.any { it.isWhitespace() }) return start
    val normalizedUrl = normalizeSafeUrl(inner) ?: return start
    val link = LinkAnnotation.Clickable(
        tag = normalizedUrl,
        styles = palette.linkStyles,
        linkInteractionListener = { onLinkClick(normalizedUrl) },
    )
    withLink(link) {
        append(inner)
    }
    return end + 1
}

private fun isPotentialBareUrlStart(text: String, index: Int): Boolean {
    if (index > 0) {
        val prev = text[index - 1]
        if (prev.isLetterOrDigit() || prev == '/' || prev == '@') return false
    }
    return text.startsWith("https://", index, ignoreCase = true) ||
        text.startsWith("http://", index, ignoreCase = true) ||
        text.startsWith("www.", index, ignoreCase = true)
}

private fun AnnotatedString.Builder.appendBareUrl(
    text: String,
    start: Int,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
): Int {
    var end = start
    while (end < text.length) {
        val c = text[end]
        if (c.isWhitespace() || c == '<' || c == '>' || c == '"' || c == '\'') break
        end++
    }
    val raw = text.substring(start, end)
    val trimmed = trimTrailingUrlPunctuation(raw)
    if (trimmed.length < 7 || '.' !in trimmed) return start
    val normalizedUrl = normalizeSafeUrl(trimmed) ?: return start
    val link = LinkAnnotation.Clickable(
        tag = normalizedUrl,
        styles = palette.linkStyles,
        linkInteractionListener = { onLinkClick(normalizedUrl) },
    )
    withLink(link) {
        append(trimmed)
    }
    return start + trimmed.length
}

private fun AnnotatedString.Builder.tryAppendStyledSpan(
    text: String,
    start: Int,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
    insideLink: Boolean,
): Int {
    val ch = text[start]
    return when {
        text.startsWith("***", start) ->
            appendDelimitedSpan(text, start, "***", SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic), palette, onLinkClick, insideLink)
        text.startsWith("**", start) ->
            appendDelimitedSpan(text, start, "**", SpanStyle(fontWeight = FontWeight.Bold), palette, onLinkClick, insideLink)
        text.startsWith("__", start) && isWordBoundaryBefore(text, start) ->
            appendDelimitedSpan(text, start, "__", SpanStyle(fontWeight = FontWeight.Bold), palette, onLinkClick, insideLink, requireWordBoundaryAfter = true)
        text.startsWith("~~", start) ->
            appendDelimitedSpan(text, start, "~~", SpanStyle(textDecoration = TextDecoration.LineThrough), palette, onLinkClick, insideLink)
        ch == '*' ->
            appendDelimitedSpan(text, start, "*", SpanStyle(fontStyle = FontStyle.Italic), palette, onLinkClick, insideLink)
        ch == '_' && isWordBoundaryBefore(text, start) ->
            appendDelimitedSpan(text, start, "_", SpanStyle(fontStyle = FontStyle.Italic), palette, onLinkClick, insideLink, requireWordBoundaryAfter = true)
        else -> start
    }
}

private fun AnnotatedString.Builder.appendDelimitedSpan(
    text: String,
    start: Int,
    delimiter: String,
    spanStyle: SpanStyle,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
    insideLink: Boolean,
    requireWordBoundaryAfter: Boolean = false,
): Int {
    val contentStart = start + delimiter.length
    if (contentStart >= text.length || text[contentStart].isWhitespace()) return start
    val closeIdx = findClosingDelimiter(text, contentStart, delimiter, requireWordBoundaryAfter)
        ?: return start
    val inner = text.substring(contentStart, closeIdx)
    if (inner.isEmpty()) return start
    withStyle(spanStyle) {
        appendInlineMarkdown(inner, palette, onLinkClick, insideLink = insideLink)
    }
    return closeIdx + delimiter.length
}

private fun findClosingDelimiter(
    text: String,
    fromIndex: Int,
    delimiter: String,
    requireWordBoundaryAfter: Boolean,
): Int? {
    var i = fromIndex
    val delimLen = delimiter.length
    while (i + delimLen <= text.length) {
        if (text[i] == '\\' && i + 1 < text.length) {
            i += 2
            continue
        }
        if (text.startsWith(delimiter, i) && i > fromIndex && !text[i - 1].isWhitespace()) {
            val afterIdx = i + delimLen
            val boundaryOk = !requireWordBoundaryAfter ||
                afterIdx >= text.length ||
                !text[afterIdx].isLetterOrDigit()
            if (boundaryOk) return i
        }
        i++
    }
    return null
}

private fun isWordBoundaryBefore(text: String, index: Int): Boolean =
    index == 0 || !text[index - 1].isLetterOrDigit()

private fun findMatchingBracket(text: String, openIndex: Int): Int? {
    var depth = 0
    var i = openIndex
    while (i < text.length) {
        val c = text[i]
        if (c == '\\' && i + 1 < text.length) {
            i += 2
            continue
        }
        if (c == '[') depth++
        else if (c == ']') {
            depth--
            if (depth == 0) return i
        }
        i++
    }
    return null
}

private fun findMatchingParen(text: String, openIndex: Int): Int? {
    var depth = 0
    var i = openIndex
    while (i < text.length) {
        val c = text[i]
        if (c == '\\' && i + 1 < text.length) {
            i += 2
            continue
        }
        if (c == '(') depth++
        else if (c == ')') {
            depth--
            if (depth == 0) return i
        }
        i++
    }
    return null
}

private fun extractDestinationUrl(rawDest: String): String? {
    if (rawDest.isEmpty()) return null
    val unwrapped = if (rawDest.startsWith('<') && '>' in rawDest) {
        rawDest.substring(1, rawDest.indexOf('>'))
    } else {
        rawDest.substringBefore(' ').substringBefore('\t')
    }
    return unwrapped.trim().takeIf { it.isNotEmpty() }
}

private fun normalizeSafeUrl(rawUrl: String): String? {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("www.", ignoreCase = true)) {
        return "https://$trimmed"
    }
    val colonIdx = trimmed.indexOf(':')
    if (colonIdx <= 0) return null
    val scheme = trimmed.substring(0, colonIdx).lowercase()
    if (!UrlSchemeRegex.matches(scheme) || scheme in BlockedUrlSchemes) return null
    return trimmed
}

private fun trimTrailingUrlPunctuation(url: String): String {
    var end = url.length
    while (end > 0) {
        val last = url[end - 1]
        val shouldStrip = when (last) {
            '.', ',', ';', ':', '!', '?' -> true
            ')' -> url.substring(0, end).count { it == ')' } > url.substring(0, end).count { it == '(' }
            ']' -> url.substring(0, end).count { it == ']' } > url.substring(0, end).count { it == '[' }
            '}' -> url.substring(0, end).count { it == '}' } > url.substring(0, end).count { it == '{' }
            else -> false
        }
        if (!shouldStrip) break
        end--
    }
    return url.substring(0, end)
}

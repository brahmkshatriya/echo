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
import androidx.compose.ui.text.style.BaselineShift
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

private const val ESCAPABLE_PUNCTUATION = """\*_~`[]()<>#+-.!=^"""

private val BlockedUrlSchemes = setOf("javascript", "vbscript", "data", "file")
private val UrlSchemeRegex = Regex("""^[a-z][a-z0-9+.-]*$""")

internal data class MarkdownPalette(
    val linkStyles: TextLinkStyles,
    val headingColor: Color,
    val quoteColor: Color,
    val quoteBarColor: Color,
    val ruleColor: Color,
    val codeBackground: Color,
    val highlightBackground: Color,
    val highlightColor: Color,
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
    val highlightBackground = colorScheme.tertiaryContainer
    val highlightColor = colorScheme.onTertiaryContainer

    return remember(
        markdown,
        linkColor,
        headingColor,
        quoteColor,
        codeBackground,
        highlightBackground,
        highlightColor,
    ) {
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
            highlightBackground = highlightBackground,
            highlightColor = highlightColor,
        )
        parseMarkdownToAnnotatedString(
            markdown = markdown,
            palette = palette,
            onLinkClick = { url -> currentOnLinkClick(url) },
        )
    }
}

internal fun parseMarkdownToAnnotatedString(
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
        val paragraphLines = mutableListOf<String>()
        val quoteLines = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphLines.isEmpty()) return
            if (hasEmittedLine) append('\n')
            hasEmittedLine = true
            blankRun = 0
            appendInlineMarkdown(paragraphLines.joinToString("\n"), palette, onLinkClick)
            paragraphLines.clear()
        }

        fun flushBlockquote() {
            if (quoteLines.isEmpty()) return
            val quoteContent = buildAnnotatedString {
                appendInlineMarkdown(quoteLines.joinToString("\n"), palette, onLinkClick)
            }
            var lineStart = 0
            val text = quoteContent.text
            while (lineStart <= text.length) {
                val nlIndex = text.indexOf('\n', lineStart)
                val lineEnd = if (nlIndex >= 0) nlIndex else text.length
                if (hasEmittedLine) append('\n')
                hasEmittedLine = true
                withStyle(SpanStyle(color = palette.quoteBarColor, fontWeight = FontWeight.Bold)) {
                    append("▎ ")
                }
                withStyle(SpanStyle(color = palette.quoteColor, fontStyle = FontStyle.Italic)) {
                    append(quoteContent.subSequence(lineStart, lineEnd))
                }
                if (nlIndex < 0) break
                lineStart = nlIndex + 1
            }
            blankRun = 0
            quoteLines.clear()
        }

        fun flushPendingBlocks() {
            flushParagraph()
            flushBlockquote()
        }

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
                flushPendingBlocks()
                val fence = fenceMatch.groupValues[1]
                fenceChar = fence[0]
                fenceLength = fence.length
                inCodeBlock = true
                blankRun = 0
                continue
            }

            if (rawLine.isBlank()) {
                flushPendingBlocks()
                blankRun++
                if (hasEmittedLine && blankRun == 1) {
                    append('\n')
                }
                continue
            }

            val quoteMatch = BlockquoteRegex.matchEntire(rawLine)
            if (quoteMatch != null) {
                flushParagraph()
                val quoteText = quoteMatch.groupValues[1]
                if (quoteText.isBlank()) {
                    flushBlockquote()
                    if (hasEmittedLine) append('\n')
                    hasEmittedLine = true
                    blankRun = 0
                    withStyle(SpanStyle(color = palette.quoteBarColor, fontWeight = FontWeight.Bold)) {
                        append("▎ ")
                    }
                } else {
                    quoteLines += quoteText
                }
                continue
            }

            if (isSingleLineBlock(rawLine)) {
                flushPendingBlocks()
                if (hasEmittedLine) append('\n')
                hasEmittedLine = true
                blankRun = 0
                appendSingleLineBlock(
                    line = rawLine,
                    palette = palette,
                    onLinkClick = onLinkClick,
                )
                continue
            }

            flushBlockquote()
            paragraphLines += rawLine
        }

        flushPendingBlocks()
    }
}

private fun isSingleLineBlock(line: String): Boolean =
    HeadingRegex.matches(line) ||
        HorizontalRuleRegex.matches(line) ||
        UnorderedListRegex.matches(line) ||
        OrderedListRegex.matches(line)

private fun AnnotatedString.Builder.appendSingleLineBlock(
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

private enum class InlineStyleKind {
    Italic,
    Bold,
    Strikethrough,
    Highlight,
    Superscript,
    Subscript,
}

private sealed class InlineNode {
    var prev: InlineNode? = null
    var next: InlineNode? = null

    class Text(val text: String) : InlineNode()
    class Escaped(val ch: Char) : InlineNode()
    class Code(val code: String) : InlineNode()
    class Link(val url: String, val label: String, val parseLabel: Boolean) : InlineNode()
    class Styled(val kind: InlineStyleKind, val children: InlineNodeList) : InlineNode()
    class Delimiter(
        val ch: Char,
        val originalLength: Int,
        var remaining: Int,
        val canOpen: Boolean,
        val canClose: Boolean,
    ) : InlineNode()
}

private class InlineNodeList {
    var head: InlineNode? = null
    var tail: InlineNode? = null

    fun append(node: InlineNode) {
        node.prev = tail
        node.next = null
        val currentTail = tail
        if (currentTail == null) {
            head = node
        } else {
            currentTail.next = node
        }
        tail = node
    }

    fun remove(node: InlineNode) {
        val p = node.prev
        val n = node.next
        if (p == null) head = n else p.next = n
        if (n == null) tail = p else n.prev = p
        node.prev = null
        node.next = null
    }

    fun insertAfter(target: InlineNode, node: InlineNode) {
        val n = target.next
        node.prev = target
        node.next = n
        target.next = node
        if (n == null) tail = node else n.prev = node
    }
}

private class DelimiterEntry(
    val index: Int,
    val node: InlineNode.Delimiter,
) {
    var prev: DelimiterEntry? = null
    var next: DelimiterEntry? = null
    var active: Boolean = true
}

private data class DelimiterBottomKey(
    val ch: Char,
    val lengthKey: Int,
    val closerCanOpen: Boolean,
)

private fun AnnotatedString.Builder.appendInlineMarkdown(
    text: String,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
    insideLink: Boolean = false,
) {
    if (text.isEmpty()) return
    val nodes = InlineNodeList()
    val firstDelim = tokenizeInlineMarkdown(text, nodes, insideLink)
    if (firstDelim != null) {
        processEmphasis(nodes, firstDelim)
    }
    renderInlineNodes(nodes, palette, onLinkClick)
}

private fun tokenizeInlineMarkdown(
    text: String,
    nodes: InlineNodeList,
    insideLink: Boolean,
): DelimiterEntry? {
    var firstDelim: DelimiterEntry? = null
    var lastDelim: DelimiterEntry? = null
    var delimIndex = 0
    val pendingOpenCounts = mutableMapOf<Char, Int>()
    val plainBuffer = StringBuilder()

    fun flushPlain() {
        if (plainBuffer.isNotEmpty()) {
            nodes.append(InlineNode.Text(plainBuffer.toString()))
            plainBuffer.clear()
        }
    }

    fun appendDelimiter(node: InlineNode.Delimiter) {
        flushPlain()
        nodes.append(node)
        val entry = DelimiterEntry(delimIndex++, node)
        entry.prev = lastDelim
        if (lastDelim == null) {
            firstDelim = entry
        } else {
            lastDelim!!.next = entry
        }
        lastDelim = entry
        val current = pendingOpenCounts[node.ch] ?: 0
        pendingOpenCounts[node.ch] = when {
            node.canOpen && !node.canClose -> current + node.originalLength
            node.canClose && !node.canOpen -> (current - node.originalLength).coerceAtLeast(0)
            current > 0 -> (current - node.originalLength).coerceAtLeast(0)
            else -> node.originalLength
        }
    }

    var i = 0
    val len = text.length
    while (i < len) {
        val ch = text[i]

        if (ch == '\\' && i + 1 < len && text[i + 1] in ESCAPABLE_PUNCTUATION) {
            flushPlain()
            nodes.append(InlineNode.Escaped(text[i + 1]))
            i += 2
            continue
        }

        if (ch == '`') {
            val codeSpan = findInlineCodeSpan(text, i)
            if (codeSpan != null) {
                flushPlain()
                nodes.append(InlineNode.Code(codeSpan.first))
                i = codeSpan.second
                continue
            }
            var tickEnd = i
            while (tickEnd < len && text[tickEnd] == '`') tickEnd++
            plainBuffer.append(text, i, tickEnd)
            i = tickEnd
            continue
        }

        if (!insideLink && (ch == '[' || (ch == '!' && i + 1 < len && text[i + 1] == '['))) {
            val startBracket = if (ch == '!') i + 1 else i
            val link = parseMarkdownLinkToken(text, startBracket)
            if (link != null) {
                flushPlain()
                nodes.append(link.first)
                i = link.second
                continue
            }
        }

        if (!insideLink && ch == '<') {
            val autolink = parseAngleAutolinkToken(text, i)
            if (autolink != null) {
                flushPlain()
                nodes.append(autolink.first)
                i = autolink.second
                continue
            }
        }

        if (!insideLink && isPotentialBareUrlStart(text, i)) {
            val bareUrl = parseBareUrlToken(text, i, pendingOpenCounts)
            if (bareUrl != null) {
                flushPlain()
                nodes.append(bareUrl.first)
                i = bareUrl.second
                continue
            }
        }

        if (ch == '*' || ch == '_' || ch == '~' || ch == '=' || ch == '^') {
            var runEnd = i + 1
            while (runEnd < len && text[runEnd] == ch) runEnd++
            val runLen = runEnd - i
            val delim = createDelimiterNode(text, ch, i, runEnd, runLen)
            if (delim != null) {
                appendDelimiter(delim)
            } else {
                plainBuffer.append(text, i, runEnd)
            }
            i = runEnd
            continue
        }

        plainBuffer.append(ch)
        i++
    }

    flushPlain()
    return firstDelim
}

private fun createDelimiterNode(
    text: String,
    ch: Char,
    runStart: Int,
    runEnd: Int,
    runLen: Int,
): InlineNode.Delimiter? {
    val beforeChar = text.getOrNull(runStart - 1)
    val afterChar = text.getOrNull(runEnd)
    val beforeIsWhitespace = beforeChar == null || beforeChar.isWhitespace()
    val afterIsWhitespace = afterChar == null || afterChar.isWhitespace()
    val beforeIsPunct = beforeChar != null && beforeChar.isMarkdownPunctuation()
    val afterIsPunct = afterChar != null && afterChar.isMarkdownPunctuation()

    val leftFlanking = !afterIsWhitespace && (!afterIsPunct || beforeIsWhitespace || beforeIsPunct)
    val rightFlanking = !beforeIsWhitespace && (!beforeIsPunct || afterIsWhitespace || afterIsPunct)

    val canOpen: Boolean
    val canClose: Boolean
    when (ch) {
        '*' -> {
            canOpen = leftFlanking
            canClose = rightFlanking
        }
        '_' -> {
            canOpen = leftFlanking && (!rightFlanking || beforeIsPunct)
            canClose = rightFlanking && (!leftFlanking || afterIsPunct)
        }
        '~' -> when (runLen) {
            1 -> {
                canOpen = !afterIsWhitespace
                canClose = !beforeIsWhitespace
            }
            2 -> {
                canOpen = leftFlanking
                canClose = rightFlanking
            }
            else -> return null
        }
        '=' -> {
            if (runLen != 2) return null
            canOpen = leftFlanking && (!rightFlanking || beforeIsPunct)
            canClose = rightFlanking && (!leftFlanking || afterIsPunct)
        }
        '^' -> {
            if (runLen != 1) return null
            canOpen = !afterIsWhitespace
            canClose = !beforeIsWhitespace
        }
        else -> return null
    }

    if (!canOpen && !canClose) return null
    return InlineNode.Delimiter(
        ch = ch,
        originalLength = runLen,
        remaining = runLen,
        canOpen = canOpen,
        canClose = canClose,
    )
}

private fun processEmphasis(
    nodes: InlineNodeList,
    firstDelim: DelimiterEntry,
) {
    val openersBottom = mutableMapOf<DelimiterBottomKey, Int>()
    var closer: DelimiterEntry? = firstDelim

    while (closer != null) {
        if (!closer.active || !closer.node.canClose || closer.node.remaining == 0) {
            closer = closer.next
            continue
        }

        val closerNode = closer.node
        val bottomKey = DelimiterBottomKey(
            ch = closerNode.ch,
            lengthKey = if (closerNode.ch == '*' || closerNode.ch == '_') {
                closerNode.originalLength % 3
            } else {
                closerNode.originalLength
            },
            closerCanOpen = closerNode.canOpen,
        )
        val bottomIndex = openersBottom[bottomKey] ?: -1

        var opener = closer.prev
        var foundOpener: DelimiterEntry? = null
        while (opener != null && opener.index > bottomIndex) {
            if (opener.active && opener.node.canOpen && opener.node.remaining > 0 &&
                canMatchDelimiters(opener.node, closerNode)
            ) {
                foundOpener = opener
                break
            }
            opener = opener.prev
        }

        if (foundOpener == null) {
            openersBottom[bottomKey] = closer.prev?.index ?: -1
            val nextCloser = closer.next
            if (!closerNode.canOpen) {
                val clPrev = closer.prev
                if (clPrev != null) clPrev.next = nextCloser
                if (nextCloser != null) nextCloser.prev = clPrev
                closer.active = false
            }
            closer = nextCloser
            continue
        }

        val openerNode = foundOpener.node
        val [useDelims, styleKind] = resolveDelimiterMatch(openerNode, closerNode)
        openerNode.remaining -= useDelims
        closerNode.remaining -= useDelims

        val children = InlineNodeList()
        var cur = openerNode.next
        while (cur != null && cur !== closerNode) {
            val nextNode = cur.next
            nodes.remove(cur)
            children.append(cur)
            cur = nextNode
        }
        nodes.insertAfter(openerNode, InlineNode.Styled(styleKind, children))

        var mid = foundOpener.next
        while (mid != null && mid !== closer) {
            mid.active = false
            mid = mid.next
        }
        foundOpener.next = closer
        closer.prev = foundOpener

        if (openerNode.remaining == 0) {
            nodes.remove(openerNode)
            foundOpener.active = false
            val opPrev = foundOpener.prev
            if (opPrev != null) opPrev.next = closer
            closer.prev = opPrev
        }

        if (closerNode.remaining == 0) {
            val nextCloser = closer.next
            nodes.remove(closerNode)
            closer.active = false
            val clPrev = closer.prev
            if (clPrev != null) clPrev.next = nextCloser
            if (nextCloser != null) nextCloser.prev = clPrev
            closer = nextCloser
        }
    }
}

private fun canMatchDelimiters(
    opener: InlineNode.Delimiter,
    closer: InlineNode.Delimiter,
): Boolean {
    if (opener.ch != closer.ch) return false
    if (opener.next === closer) return false
    return when (opener.ch) {
        '*', '_' -> {
            val isIntraword = opener.canClose || closer.canOpen
            !(isIntraword &&
                (opener.originalLength + closer.originalLength) % 3 == 0 &&
                !(opener.originalLength % 3 == 0 && closer.originalLength % 3 == 0))
        }
        '~' -> {
            if (opener.originalLength != closer.originalLength) return false
            if (opener.originalLength == 1) {
                !hasUnescapedWhitespaceBetween(opener, closer)
            } else {
                opener.originalLength == 2
            }
        }
        '=' -> opener.originalLength == 2 && closer.originalLength == 2
        '^' -> opener.originalLength == 1 && closer.originalLength == 1 &&
            !hasUnescapedWhitespaceBetween(opener, closer)
        else -> false
    }
}

private fun resolveDelimiterMatch(
    opener: InlineNode.Delimiter,
    closer: InlineNode.Delimiter,
): Pair<Int, InlineStyleKind> = when (opener.ch) {
    '*', '_' -> {
        if (opener.remaining >= 2 && closer.remaining >= 2) {
            2 to InlineStyleKind.Bold
        } else {
            1 to InlineStyleKind.Italic
        }
    }
    '~' -> if (opener.originalLength == 2) {
        2 to InlineStyleKind.Strikethrough
    } else {
        1 to InlineStyleKind.Subscript
    }
    '=' -> 2 to InlineStyleKind.Highlight
    '^' -> 1 to InlineStyleKind.Superscript
    else -> error("Unexpected delimiter: ${opener.ch}")
}

private fun hasUnescapedWhitespaceBetween(
    opener: InlineNode.Delimiter,
    closer: InlineNode.Delimiter,
): Boolean {
    var cur = opener.next
    while (cur != null && cur !== closer) {
        if (nodeContainsUnescapedWhitespace(cur)) return true
        cur = cur.next
    }
    return false
}

private fun nodeContainsUnescapedWhitespace(node: InlineNode): Boolean = when (node) {
    is InlineNode.Text -> node.text.any { it.isWhitespace() }
    is InlineNode.Escaped -> false
    is InlineNode.Code -> node.code.any { it.isWhitespace() }
    is InlineNode.Link -> node.label.any { it.isWhitespace() }
    is InlineNode.Delimiter -> false
    is InlineNode.Styled -> {
        var child = node.children.head
        while (child != null) {
            if (nodeContainsUnescapedWhitespace(child)) return true
            child = child.next
        }
        false
    }
}

private fun AnnotatedString.Builder.renderInlineNodes(
    nodes: InlineNodeList,
    palette: MarkdownPalette,
    onLinkClick: (String) -> Unit,
) {
    var node = nodes.head
    while (node != null) {
        when (node) {
            is InlineNode.Text -> append(node.text)
            is InlineNode.Escaped -> append(node.ch)
            is InlineNode.Code -> {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = palette.codeBackground)) {
                    append(node.code)
                }
            }
            is InlineNode.Link -> {
                val url = node.url
                val link = LinkAnnotation.Clickable(
                    tag = url,
                    styles = palette.linkStyles,
                    linkInteractionListener = { onLinkClick(url) },
                )
                withLink(link) {
                    if (node.parseLabel) {
                        appendInlineMarkdown(node.label, palette, onLinkClick, insideLink = true)
                    } else {
                        append(node.label)
                    }
                }
            }
            is InlineNode.Delimiter -> {
                repeat(node.remaining) { append(node.ch) }
            }
            is InlineNode.Styled -> {
                withStyle(styleForInlineKind(node.kind, palette)) {
                    renderInlineNodes(node.children, palette, onLinkClick)
                }
            }
        }
        node = node.next
    }
}

private fun styleForInlineKind(
    kind: InlineStyleKind,
    palette: MarkdownPalette,
): SpanStyle = when (kind) {
    InlineStyleKind.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
    InlineStyleKind.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
    InlineStyleKind.Strikethrough -> SpanStyle(textDecoration = TextDecoration.LineThrough)
    InlineStyleKind.Highlight -> SpanStyle(
        background = palette.highlightBackground,
        color = palette.highlightColor,
    )
    InlineStyleKind.Superscript -> SpanStyle(
        baselineShift = BaselineShift.Superscript,
        fontSize = 0.75.em,
    )
    InlineStyleKind.Subscript -> SpanStyle(
        baselineShift = BaselineShift.Subscript,
        fontSize = 0.75.em,
    )
}

private fun findInlineCodeSpan(text: String, start: Int): Pair<String, Int>? {
    var tickCount = 0
    while (start + tickCount < text.length && text[start + tickCount] == '`') {
        tickCount++
    }
    var i = start + tickCount
    while (i < text.length) {
        if (text[i] == '`') {
            var closeCount = 0
            while (i + closeCount < text.length && text[i + closeCount] == '`') {
                closeCount++
            }
            if (closeCount == tickCount) {
                var code = text.substring(start + tickCount, i)
                if (code.length >= 2 && code.startsWith(' ') && code.endsWith(' ') && code.any { it != ' ' }) {
                    code = code.substring(1, code.length - 1)
                }
                return code to (i + closeCount)
            }
            i += closeCount
        } else {
            i++
        }
    }
    return null
}

private fun parseMarkdownLinkToken(
    text: String,
    bracketStart: Int,
): Pair<InlineNode.Link, Int>? {
    val bracketEnd = findMatchingBracket(text, bracketStart) ?: return null
    if (bracketEnd + 1 >= text.length || text[bracketEnd + 1] != '(') return null
    val parenEnd = findMatchingParen(text, bracketEnd + 1) ?: return null

    val rawLabel = text.substring(bracketStart + 1, bracketEnd)
    val rawDest = text.substring(bracketEnd + 2, parenEnd).trim()
    val url = extractDestinationUrl(rawDest) ?: return null
    val normalizedUrl = normalizeSafeUrl(url) ?: return null

    val displayLabel = rawLabel.ifBlank { normalizedUrl }
    return InlineNode.Link(url = normalizedUrl, label = displayLabel, parseLabel = true) to (parenEnd + 1)
}

private fun parseAngleAutolinkToken(
    text: String,
    start: Int,
): Pair<InlineNode.Link, Int>? {
    val end = text.indexOf('>', start + 1)
    if (end <= start + 1) return null
    val inner = text.substring(start + 1, end).trim()
    if (inner.any { it.isWhitespace() }) return null
    val normalizedUrl = normalizeSafeUrl(inner) ?: return null
    return InlineNode.Link(url = normalizedUrl, label = inner, parseLabel = false) to (end + 1)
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

private fun parseBareUrlToken(
    text: String,
    start: Int,
    pendingOpenCounts: Map<Char, Int>,
): Pair<InlineNode.Link, Int>? {
    var end = start
    while (end < text.length) {
        val c = text[end]
        if (c.isWhitespace() || c == '<' || c == '>' || c == '"' || c == '\'') break
        end++
    }
    val raw = text.substring(start, end)
    val trimmed = trimTrailingUrlPunctuation(raw, pendingOpenCounts)
    if (trimmed.length < 7 || '.' !in trimmed) return null
    val normalizedUrl = normalizeSafeUrl(trimmed) ?: return null
    return InlineNode.Link(url = normalizedUrl, label = trimmed, parseLabel = false) to (start + trimmed.length)
}

private fun Char.isMarkdownPunctuation(): Boolean {
    if (this in '!'..'/' || this in ':'..'@' || this in '['..'`' || this in '{'..'~') return true
    return when (category) {
        CharCategory.DASH_PUNCTUATION,
        CharCategory.START_PUNCTUATION,
        CharCategory.END_PUNCTUATION,
        CharCategory.CONNECTOR_PUNCTUATION,
        CharCategory.OTHER_PUNCTUATION,
        CharCategory.INITIAL_QUOTE_PUNCTUATION,
        CharCategory.FINAL_QUOTE_PUNCTUATION,
        -> true
        else -> false
    }
}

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
        rawDest.takeWhile { !it.isWhitespace() }
    }
    return unwrapped.trim().takeIf { it.isNotEmpty() && '\n' !in it }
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

private fun trimTrailingUrlPunctuation(
    url: String,
    pendingOpenCounts: Map<Char, Int> = emptyMap(),
): String {
    var end = url.length
    val strippedCounts = mutableMapOf<Char, Int>()
    while (end > 0) {
        val last = url[end - 1]
        if (last == '=' && end >= 2 && url[end - 2] == '=') {
            val budget = (pendingOpenCounts['='] ?: 0) - (strippedCounts['='] ?: 0)
            if (budget >= 2) {
                strippedCounts['='] = (strippedCounts['='] ?: 0) + 2
                end -= 2
                continue
            }
        }
        val shouldStrip = when (last) {
            '.', ',', ';', ':', '!', '?' -> true
            ')' -> url.substring(0, end).count { it == ')' } > url.substring(0, end).count { it == '(' }
            ']' -> url.substring(0, end).count { it == ']' } > url.substring(0, end).count { it == '[' }
            '}' -> url.substring(0, end).count { it == '}' } > url.substring(0, end).count { it == '{' }
            '*', '_', '~', '^' -> {
                val budget = (pendingOpenCounts[last] ?: 0) - (strippedCounts[last] ?: 0)
                if (budget > 0) {
                    strippedCounts[last] = (strippedCounts[last] ?: 0) + 1
                    true
                } else {
                    false
                }
            }
            else -> false
        }
        if (!shouldStrip) break
        end--
    }
    return url.substring(0, end)
}

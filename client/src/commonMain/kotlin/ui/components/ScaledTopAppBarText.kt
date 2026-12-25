package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.platform.VariableText
import dev.brahmkshatriya.echo.app.ui.theme.googleSansFont
import kotlin.math.roundToInt

internal val MarqueeLeftFade = 6.dp
internal val MarqueeRightFade = 10.dp
internal val MarqueeTailBuffer = 4.dp
internal const val EXPANDED_TITLE_WIDTH_AXIS = 125f
internal const val COLLAPSED_TITLE_WIDTH_AXIS = 100f
private const val TITLE_TRIM_COMPLETE_PROGRESS = 0.78f

internal class ScaledTitleLines(var value: List<String>)

internal class CollapsedTitleCache(
    var width: Int = -1,
    var visibleEnd: Int = 0,
)

internal class ScaledTopAppBarMarqueeMetrics {
    // Written in parent measure right before measuring title/subtitle children.
    var titleContentWidth: Int = 0
    var titleLeftFadePx: Int = 0
    var subtitleOverflowsInMeasure: Boolean = false

    // Pending overflow flags staged during measure and committed to snapshot state in onPlaced.
    private var pendingTitleOverflowsCollapsed: Boolean = false
    private var pendingSubtitleOverflowsCollapsed: Boolean = false

    var titleOverflowsCollapsed by mutableStateOf(false)
        private set
    var subtitleOverflowsCollapsed by mutableStateOf(false)
        private set

    fun stageOverflow(titleOverflows: Boolean, subtitleOverflows: Boolean) {
        pendingTitleOverflowsCollapsed = titleOverflows
        pendingSubtitleOverflowsCollapsed = subtitleOverflows
        subtitleOverflowsInMeasure = subtitleOverflows
    }

    fun commitAfterLayout() {
        if (titleOverflowsCollapsed != pendingTitleOverflowsCollapsed) {
            titleOverflowsCollapsed = pendingTitleOverflowsCollapsed
        }
        if (subtitleOverflowsCollapsed != pendingSubtitleOverflowsCollapsed) {
            subtitleOverflowsCollapsed = pendingSubtitleOverflowsCollapsed
        }
    }
}

internal data class CollapsingTitleFrameMetrics(
    val currentTitleHeight: Int,
    val titleOverflowsCollapsed: Boolean,
    val titleLeftFadePx: Int,
)

internal fun resolveCollapsingTitleFrame(
    title: String,
    singleLineTitleList: List<String>,
    metrics: ScaledTopAppBarTypographyMetrics,
    expandedTitleMeasure: TextLayoutResult,
    titleLineHeightPx: Float,
    collapsedMaxTitleWidth: Int,
    maxTitleWidth: Int,
    isExpanded: Boolean,
    isCollapsed: Boolean,
    trimProgressFraction: Float,
    morphProgress: Float,
    leftFadePx: Int,
    tailBufferPx: Int,
    maxWrapLines: Int = Int.MAX_VALUE,
): CollapsingTitleFrameMetrics {
    val collapsedVisibleEnd = resolveCachedCollapsedVisibleEnd(
        cache = metrics.collapsedTitleCache,
        collapsedMaxTitleWidth = collapsedMaxTitleWidth,
        collapsedFullTitleWidth = metrics.collapsedFullTitleWidth,
        title = title,
        style = metrics.collapsedTitleMeasureStyle,
        textMeasurer = metrics.textMeasurer,
    )
    val currentTitleScale = 1f + (metrics.collapsedTitleScale - 1f) * morphProgress
    val currentTitleWidthAxis =
        EXPANDED_TITLE_WIDTH_AXIS +
            (COLLAPSED_TITLE_WIDTH_AXIS - EXPANDED_TITLE_WIDTH_AXIS) * morphProgress
    val baseCollapsedWidthRatio =
        metrics.collapsedTitleScale * (COLLAPSED_TITLE_WIDTH_AXIS / EXPANDED_TITLE_WIDTH_AXIS)
    val weightWidthRatio = computeScaledTitleWeightWidthRatio(
        expandedSingleLineWidth = metrics.titleLayout.size.width,
        collapsedSingleLineWidth = metrics.collapsedFullTitleWidth,
        baseCollapsedWidthRatio = baseCollapsedWidthRatio,
    )
    val currentWeightWidthFactor = 1f + (weightWidthRatio - 1f) * morphProgress
    val measurementToRenderedWidthScale =
        (currentTitleScale *
            (currentTitleWidthAxis / EXPANDED_TITLE_WIDTH_AXIS) *
            currentWeightWidthFactor
        ).coerceAtLeast(0.001f)
    val currentLogicalTitleWidth =
        (maxTitleWidth / measurementToRenderedWidthScale).roundToInt().coerceAtLeast(0)
    val currentTitleLines = resolveScaledTransitionTitleLines(
        title = title,
        singleLineTitleList = singleLineTitleList,
        isExpanded = isExpanded,
        isCollapsed = isCollapsed,
        progress = trimProgressFraction,
        collapsedVisibleEnd = collapsedVisibleEnd,
        expandedTitleMeasure = expandedTitleMeasure,
        expandedTitleMeasureStyle = metrics.expandedTitleMeasureStyle,
        logicalTitleWidth = currentLogicalTitleWidth,
        textMeasurer = metrics.textMeasurer,
        maxWrapLines = maxWrapLines,
    )
    metrics.titleLines.value = currentTitleLines
    val currentTitleHeight =
        (titleLineHeightPx * currentTitleLines.size * currentTitleScale)
            .roundToInt()
            .coerceAtLeast(1)

    val titleOverflowsCollapsed = metrics.collapsedFullTitleWidth > collapsedMaxTitleWidth
    val titleLeftFadePx = if (isCollapsed && titleOverflowsCollapsed) leftFadePx else 0
    val marquee = metrics.marqueeMetrics
    marquee.titleLeftFadePx = titleLeftFadePx
    marquee.titleContentWidth = if (isCollapsed && titleOverflowsCollapsed) {
        metrics.collapsedFullTitleWidth + tailBufferPx
    } else {
        maxTitleWidth
    }
    return CollapsingTitleFrameMetrics(
        currentTitleHeight = currentTitleHeight,
        titleOverflowsCollapsed = titleOverflowsCollapsed,
        titleLeftFadePx = titleLeftFadePx,
    )
}

internal fun resolveCachedCollapsedVisibleEnd(
    cache: CollapsedTitleCache,
    collapsedMaxTitleWidth: Int,
    collapsedFullTitleWidth: Int,
    title: String,
    style: TextStyle,
    textMeasurer: TextMeasurer,
): Int {
    if (cache.width != collapsedMaxTitleWidth) {
        cache.width = collapsedMaxTitleWidth
        cache.visibleEnd = if (collapsedFullTitleWidth <= collapsedMaxTitleWidth) {
            title.length
        } else {
            resolveCollapsedVisibleEnd(
                text = title,
                maxWidth = collapsedMaxTitleWidth,
                style = style,
                textMeasurer = textMeasurer,
            )
        }
    }
    return cache.visibleEnd
}

internal fun computeCollapsingTitleY(
    topInsetPx: Int,
    bottomInsetPx: Int,
    effectiveExpandedHeightPx: Int,
    collapsedHeightPx: Int,
    collapseRangePx: Float,
    expandedTitleY: Int,
    expandedRenderedTitleHeight: Int,
    expandedSubtitleHeight: Int,
    subtitleGapPx: Int,
    collapsedVisualTop: Float,
    collapsedTitleHeight: Float,
    collapsedSubtitleHeight: Float,
    currentTitleHeight: Int,
    currentSubtitleGapPx: Int,
    visualSubtitleHeight: Float,
    hasSubtitle: Boolean,
    progress: Float,
    titleYCurve: Float,
    clampToVisibleBottom: Boolean,
): Int {
    val inv = 1f - progress
    val titleYEase = progress + titleYCurve * progress * inv
    val idealTitleY = expandedTitleY + (collapsedVisualTop - expandedTitleY) * titleYEase
    if (!clampToVisibleBottom) return idealTitleY.roundToInt()
    val visibleBottomY =
        topInsetPx + bottomInsetPx + (effectiveExpandedHeightPx - collapseRangePx * progress)
    val expandedBlockHeight = expandedRenderedTitleHeight +
        if (hasSubtitle) subtitleGapPx + expandedSubtitleHeight else 0
    val expandedBottomPad =
        (topInsetPx + bottomInsetPx + effectiveExpandedHeightPx - (expandedTitleY + expandedBlockHeight))
            .toFloat()
    val collapsedBottomPad =
        (collapsedHeightPx - (collapsedTitleHeight + collapsedSubtitleHeight)) / 2f + bottomInsetPx
    val currentBottomPad = expandedBottomPad + (collapsedBottomPad - expandedBottomPad) * progress
    val currentBlockHeight = currentTitleHeight +
        if (hasSubtitle) currentSubtitleGapPx + visualSubtitleHeight else 0f
    val maxSafeTitleY = visibleBottomY - currentBottomPad - currentBlockHeight
    return kotlin.math.min(idealTitleY, maxSafeTitleY)
        .coerceAtLeast(topInsetPx.toFloat())
        .roundToInt()
}

internal class ScaledTopAppBarTypographyMetrics(
    val textMeasurer: TextMeasurer,
    val expandedTitleStyle: TextStyle,
    val expandedSubtitleStyle: TextStyle,
    val expandedTitleMeasureStyle: TextStyle,
    val collapsedTitleMeasureStyle: TextStyle,
    val collapsedTitleWeight: Int,
    val collapsedTitleScale: Float,
    val collapsedSubtitleScale: Float,
    val titleLayout: TextLayoutResult,
    val collapsedFullTitleWidth: Int,
    val collapsedFullSubtitleWidth: Int,
    val expandedSubtitleSingleLineLayout: TextLayoutResult?,
    val titleBaseline: FloatArray,
    val titleX: FloatArray,
    val singleLineTitleList: List<String>,
    val titleLines: ScaledTitleLines,
    val collapsedTitleCache: CollapsedTitleCache,
    val marqueeMetrics: ScaledTopAppBarMarqueeMetrics,
    val expandedMetricsCache: ScaledTopAppBarExpandedMetricsCache,
)

@Composable
internal fun rememberScaledTopAppBarTypographyMetrics(
    title: String,
    subtitle: String?,
    expandedTitleStyle: TextStyle = typography.titleLarge,
): ScaledTopAppBarTypographyMetrics {
    val collapsedTitleStyle = typography.titleMedium
    val expandedSubtitleStyle = typography.bodyMedium
    val collapsedSubtitleStyle = typography.bodySmall
    val collapsedTitleWeight = collapsedTitleStyle.fontWeight?.weight ?: FontWeight.Medium.weight
    val collapsedTitleScale = collapsedTitleStyle.fontSize.value / expandedTitleStyle.fontSize.value
    val collapsedSubtitleScale =
        collapsedSubtitleStyle.fontSize.value / expandedSubtitleStyle.fontSize.value
    val collapsedTitleFontWeight = FontWeight(collapsedTitleWeight)
    val expandedVariationSettings = remember {
        FontVariation.Settings(
            FontVariation.Setting("wght", 800f),
            FontVariation.Setting("wdth", EXPANDED_TITLE_WIDTH_AXIS),
            FontVariation.Setting("ROND", 100f),
        )
    }
    val collapsedVariationSettings = remember(collapsedTitleWeight) {
        FontVariation.Settings(
            FontVariation.Setting("wght", collapsedTitleWeight.toFloat()),
            FontVariation.Setting("wdth", COLLAPSED_TITLE_WIDTH_AXIS),
            FontVariation.Setting("ROND", 100f),
        )
    }
    val expandedMeasurementFont = googleSansFont(
        weight = FontWeight.ExtraBold,
        variationSettings = expandedVariationSettings,
    )
    val collapsedMeasurementFont = googleSansFont(
        weight = collapsedTitleFontWeight,
        variationSettings = collapsedVariationSettings,
    )
    val expandedMeasurementFontFamily = remember(expandedMeasurementFont) {
        FontFamily(expandedMeasurementFont)
    }
    val collapsedMeasurementFontFamily = remember(collapsedMeasurementFont) {
        FontFamily(collapsedMeasurementFont)
    }
    val textMeasurer = rememberTextMeasurer()
    val expandedTitleMeasureStyle = remember(expandedMeasurementFontFamily, expandedTitleStyle) {
        expandedTitleStyle.copy(
            fontFamily = expandedMeasurementFontFamily,
            fontWeight = FontWeight.ExtraBold,
        )
    }
    val collapsedTitleMeasureStyle =
        remember(collapsedMeasurementFontFamily, collapsedTitleStyle, collapsedTitleFontWeight) {
            collapsedTitleStyle.copy(
                fontFamily = collapsedMeasurementFontFamily,
                fontWeight = collapsedTitleFontWeight,
            )
        }
    val titleLayout = remember(title, expandedTitleMeasureStyle, textMeasurer) {
        textMeasurer.measure(
            text = title,
            style = expandedTitleMeasureStyle,
            maxLines = 1,
            softWrap = false,
            constraints = Constraints(maxWidth = Constraints.Infinity),
        )
    }
    val collapsedFullTitleWidth = remember(title, collapsedTitleMeasureStyle, textMeasurer) {
        measureSingleLineTextWidth(title, collapsedTitleMeasureStyle, textMeasurer)
    }
    val collapsedFullSubtitleWidth = remember(subtitle, collapsedSubtitleStyle, textMeasurer) {
        if (subtitle.isNullOrEmpty()) {
            0
        } else {
            measureSingleLineTextWidth(subtitle, collapsedSubtitleStyle, textMeasurer)
        }
    }
    val expandedSubtitleSingleLineLayout = remember(subtitle, expandedSubtitleStyle, textMeasurer) {
        subtitle?.let {
            textMeasurer.measure(
                text = it,
                style = expandedSubtitleStyle,
                softWrap = false,
                maxLines = 1,
                constraints = Constraints(maxWidth = Constraints.Infinity),
            )
        }
    }
    val titleBaseline = remember(titleLayout) { floatArrayOf(titleLayout.getLineBaseline(0)) }
    val titleX = remember(title) { floatArrayOf(0f) }
    val singleLineTitleList = remember(title) { listOf(title) }
    val titleLines = remember(title) { ScaledTitleLines(singleLineTitleList) }
    val collapsedTitleCache = remember(title) { CollapsedTitleCache() }
    val marqueeMetrics = remember(title, subtitle) { ScaledTopAppBarMarqueeMetrics() }
    val expandedMetricsCache = remember(title, subtitle, expandedTitleMeasureStyle, expandedSubtitleStyle) {
        ScaledTopAppBarExpandedMetricsCache()
    }
    return ScaledTopAppBarTypographyMetrics(
        textMeasurer = textMeasurer,
        expandedTitleStyle = expandedTitleStyle,
        expandedSubtitleStyle = expandedSubtitleStyle,
        expandedTitleMeasureStyle = expandedTitleMeasureStyle,
        collapsedTitleMeasureStyle = collapsedTitleMeasureStyle,
        collapsedTitleWeight = collapsedTitleWeight,
        collapsedTitleScale = collapsedTitleScale,
        collapsedSubtitleScale = collapsedSubtitleScale,
        titleLayout = titleLayout,
        collapsedFullTitleWidth = collapsedFullTitleWidth,
        collapsedFullSubtitleWidth = collapsedFullSubtitleWidth,
        expandedSubtitleSingleLineLayout = expandedSubtitleSingleLineLayout,
        titleBaseline = titleBaseline,
        titleX = titleX,
        singleLineTitleList = singleLineTitleList,
        titleLines = titleLines,
        collapsedTitleCache = collapsedTitleCache,
        marqueeMetrics = marqueeMetrics,
        expandedMetricsCache = expandedMetricsCache,
    )
}

private fun measureSingleLineTextWidth(
    text: String,
    style: TextStyle,
    textMeasurer: TextMeasurer,
): Int {
    if (text.isEmpty()) return 0
    return textMeasurer
        .measure(
            text = text,
            style = style,
            maxLines = 1,
            softWrap = false,
            constraints = Constraints(maxWidth = Constraints.Infinity),
        )
        .size
        .width
}

@Composable
internal fun ScaledTopAppBarTitle(
    title: String,
    titleX: FloatArray,
    titleBaseline: FloatArray,
    titleLines: ScaledTitleLines,
    marqueeMetrics: ScaledTopAppBarMarqueeMetrics,
    isCollapsedVisible: Boolean,
    color: Color,
    expandedTitleStyle: TextStyle,
    collapsedTitleWeight: Int,
    collapsedTitleScale: Float,
    collapseFraction: () -> Float,
    titleHighlightStart: Int = -1,
    titleHighlightColor: Color = Color.Unspecified,
    morphProgress: () -> Float = collapseFraction,
) {
    Box(
        modifier = Modifier
            .layoutId("title")
            .fadedMarqueeEdge(
                isEnabled = { isCollapsedVisible && marqueeMetrics.titleOverflowsCollapsed },
                startFade = MarqueeLeftFade,
                endFade = MarqueeRightFade,
            )
            .then(
                if (isCollapsedVisible) Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                else Modifier,
            ),
    ) {
        VariableText(
            modifier = Modifier.layout { measurable, constraints ->
                val leftPad = marqueeMetrics.titleLeftFadePx
                val contentWidth = marqueeMetrics.titleContentWidth.coerceAtLeast(0)
                val placeable = measurable.measure(
                    Constraints(
                        minWidth = contentWidth,
                        maxWidth = contentWidth,
                        minHeight = constraints.minHeight,
                        maxHeight = constraints.maxHeight,
                    ),
                )
                val totalWidth = (contentWidth + leftPad).coerceAtLeast(constraints.minWidth)
                layout(totalWidth, placeable.height) {
                    placeable.placeRelative(leftPad, 0)
                }
            },
            text = title,
            peakPosition = { null },
            glyphXPositions = titleX,
            glyphBaselines = titleBaseline,
            color = color,
            fontSize = expandedTitleStyle.fontSize,
            uniformWeight = {
                val progress = morphProgress()
                800f + (collapsedTitleWeight - 800f) * progress
            },
            uniformWidth = {
                EXPANDED_TITLE_WIDTH_AXIS +
                    (COLLAPSED_TITLE_WIDTH_AXIS - EXPANDED_TITLE_WIDTH_AXIS) * morphProgress()
            },
            fontScale = { 1f + (collapsedTitleScale - 1f) * morphProgress() },
            uniformLines = { titleLines.value },
            lineHeight = expandedTitleStyle.lineHeight,
            uniformAccentStart = titleHighlightStart,
            uniformAccentColor = titleHighlightColor,
        )
    }
}

@Composable
internal fun ScaledTopAppBarSubtitle(
    subtitle: String,
    style: TextStyle,
    color: Color,
    collapsedSubtitleScale: Float,
    isCollapsedVisible: Boolean,
    marqueeMetrics: ScaledTopAppBarMarqueeMetrics,
) {
    val subtitleLeftFade = MarqueeLeftFade / collapsedSubtitleScale
    val subtitleRightFade = MarqueeRightFade / collapsedSubtitleScale
    Box(modifier = Modifier.layoutId("subtitle")) {
        if (!isCollapsedVisible) {
            Text(
                text = subtitle,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = style,
                color = color,
            )
        } else {
            ScaledTopAppBarCollapsedSubtitle(
                subtitle = subtitle,
                style = style,
                color = color,
                subtitleLeftFade = subtitleLeftFade,
                subtitleRightFade = subtitleRightFade,
                marqueeMetrics = marqueeMetrics,
            )
        }
    }
}

@Composable
internal fun ScaledTopAppBarCollapsedSubtitle(
    subtitle: String,
    style: TextStyle,
    color: Color,
    subtitleLeftFade: Dp,
    subtitleRightFade: Dp,
    marqueeMetrics: ScaledTopAppBarMarqueeMetrics,
) {
    Box(
        modifier = Modifier
            .fadedMarqueeEdge(
                isEnabled = { marqueeMetrics.subtitleOverflowsCollapsed },
                startFade = subtitleLeftFade,
                endFade = subtitleRightFade,
            )
            .basicMarquee(iterations = Int.MAX_VALUE),
    ) {
        Text(
            text = subtitle,
            maxLines = 1,
            softWrap = false,
            style = style,
            color = color,
            modifier = Modifier.layout { measurable, constraints ->
                val leftPad = if (marqueeMetrics.subtitleOverflowsInMeasure) {
                    subtitleLeftFade.roundToPx()
                } else {
                    0
                }
                val placeable = measurable.measure(constraints.copy(minWidth = 0))
                layout(placeable.width + leftPad, placeable.height) {
                    placeable.placeRelative(leftPad, 0)
                }
            },
        )
    }
}

internal fun resolvedTitleLines(
    text: String,
    layout: TextLayoutResult,
): List<String> = buildList {
    for (lineIndex in 0 until layout.lineCount) {
        val start = layout.getLineStart(lineIndex).coerceIn(0, text.length)
        val end = layout.getLineEnd(lineIndex, visibleEnd = true).coerceIn(start, text.length)
        add(text.substring(start, end).trimEnd())
    }
}

private fun safeTitlePrefix(text: String, visibleEnd: Int): String {
    if (visibleEnd >= text.length) return text
    if (visibleEnd <= 0) return ""

    var safeEnd = visibleEnd.coerceIn(0, text.length)
    if (
        safeEnd in 1 until text.length &&
        text[safeEnd].isLowSurrogate() &&
        text[safeEnd - 1].isHighSurrogate()
    ) {
        safeEnd--
    }
    return text.substring(0, safeEnd).trimEnd()
}

internal fun resolveCollapsedVisibleEnd(
    text: String,
    maxWidth: Int,
    style: TextStyle,
    textMeasurer: TextMeasurer,
): Int {
    if (text.isEmpty() || maxWidth <= 0) return 0

    val fullWidth = measureSingleLineTextWidth(text, style, textMeasurer)
    if (fullWidth <= maxWidth) return text.length

    var low = 0
    var high = text.length
    while (low < high) {
        val mid = (low + high + 1) / 2
        val candidate = safeTitlePrefix(text, mid)
        val candidateWidth = measureSingleLineTextWidth(candidate, style, textMeasurer)
        if (candidateWidth <= maxWidth) low = mid else high = mid - 1
    }
    return low
}

internal fun computeScaledTitleWeightWidthRatio(
    expandedSingleLineWidth: Int,
    collapsedSingleLineWidth: Int,
    baseCollapsedWidthRatio: Float,
): Float {
    if (expandedSingleLineWidth <= 0 || collapsedSingleLineWidth <= 0 || baseCollapsedWidthRatio <= 0.001f) {
        return 1f
    }
    val actualRatio = collapsedSingleLineWidth.toFloat() / expandedSingleLineWidth.toFloat()
    return (actualRatio / baseCollapsedWidthRatio).coerceIn(0.6f, 1.25f)
}

internal fun resolveScaledTransitionTitleLines(
    title: String,
    singleLineTitleList: List<String>,
    isExpanded: Boolean,
    isCollapsed: Boolean,
    progress: Float,
    collapsedVisibleEnd: Int,
    expandedTitleMeasure: TextLayoutResult,
    expandedTitleMeasureStyle: TextStyle,
    logicalTitleWidth: Int,
    textMeasurer: TextMeasurer,
    maxWrapLines: Int = Int.MAX_VALUE,
): List<String> = when {
    isCollapsed -> singleLineTitleList
    expandedTitleMeasure.lineCount <= 1 -> singleLineTitleList
    isExpanded -> resolvedTitleLines(title, expandedTitleMeasure)
    else -> {
        val trimProgress = (progress / TITLE_TRIM_COMPLETE_PROGRESS).coerceIn(0f, 1f)
        val visibleTitleEnd =
            (title.length + (collapsedVisibleEnd - title.length) * trimProgress)
                .roundToInt()
                .coerceIn(collapsedVisibleEnd, title.length)
        val visibleTitle = safeTitlePrefix(title, visibleTitleEnd)
        if (collapsedVisibleEnd < title.length && trimProgress >= 1f) {
            listOf(visibleTitle)
        } else {
            val currentTitleMeasure = textMeasurer.measure(
                text = visibleTitle,
                style = expandedTitleMeasureStyle,
                softWrap = true,
                maxLines = maxWrapLines,
                constraints = Constraints(maxWidth = logicalTitleWidth),
            )
            resolvedTitleLines(visibleTitle, currentTitleMeasure)
        }
    }
}

internal class ScaledTopAppBarExpandedMetricsCache {
    private var lastTitleWidth: Int = -1
    private var cachedTitle: TextLayoutResult? = null
    private var lastSubtitleWidth: Int = -1
    private var cachedSubtitle: TextLayoutResult? = null
    private var lastBoundsWidth: Int = -1
    private var lastBoundsTitleX: Int = -1
    private var lastBoundsTitleY: Int = -1
    private var lastBoundsTitle: TextLayoutResult? = null
    private var lastBoundsSubtitle: TextLayoutResult? = null
    private var lastBoundsDirection: LayoutDirection? = null

    fun resolveTitle(
        maxWidth: Int,
        singleLineLayout: TextLayoutResult,
        title: String,
        style: TextStyle,
        textMeasurer: TextMeasurer,
    ): TextLayoutResult {
        if (singleLineLayout.size.width <= maxWidth) return singleLineLayout
        val existing = cachedTitle
        if (existing != null && lastTitleWidth == maxWidth) return existing
        val measured = textMeasurer.measure(
            text = title,
            style = style,
            softWrap = true,
            maxLines = Int.MAX_VALUE,
            constraints = Constraints(maxWidth = maxWidth),
        )
        lastTitleWidth = maxWidth
        cachedTitle = measured
        return measured
    }

    fun resolveSubtitle(
        maxWidth: Int,
        singleLineLayout: TextLayoutResult?,
        subtitle: String?,
        style: TextStyle,
        textMeasurer: TextMeasurer,
    ): TextLayoutResult? {
        if (subtitle == null || singleLineLayout == null) return null
        if (singleLineLayout.size.width <= maxWidth) return singleLineLayout
        val existing = cachedSubtitle
        if (existing != null && lastSubtitleWidth == maxWidth) return existing
        val measured = textMeasurer.measure(
            text = subtitle,
            style = style,
            softWrap = false,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = maxWidth),
        )
        lastSubtitleWidth = maxWidth
        cachedSubtitle = measured
        return measured
    }

    fun shouldReportTextBounds(
        containerWidth: Int,
        titleX: Int,
        titleY: Int,
        titleMeasure: TextLayoutResult,
        subtitleMeasure: TextLayoutResult?,
        layoutDirection: LayoutDirection,
    ): Boolean {
        val widthRelevant = layoutDirection == LayoutDirection.Rtl
        if ((!widthRelevant || lastBoundsWidth == containerWidth) &&
            lastBoundsTitleX == titleX &&
            lastBoundsTitleY == titleY &&
            lastBoundsTitle === titleMeasure &&
            lastBoundsSubtitle === subtitleMeasure &&
            lastBoundsDirection == layoutDirection
        ) {
            return false
        }
        lastBoundsWidth = containerWidth
        lastBoundsTitleX = titleX
        lastBoundsTitleY = titleY
        lastBoundsTitle = titleMeasure
        lastBoundsSubtitle = subtitleMeasure
        lastBoundsDirection = layoutDirection
        return true
    }
}

internal fun MutableList<Rect>.addDirectedTextRect(
    containerWidth: Float,
    startX: Float,
    top: Float,
    width: Float,
    height: Float,
    layoutDirection: LayoutDirection,
) {
    if (width <= 0f || height <= 0f) return
    val left = if (layoutDirection == LayoutDirection.Rtl) {
        (containerWidth - startX - width).coerceAtLeast(0f)
    } else {
        startX
    }
    add(Rect(left = left, top = top, right = left + width, bottom = top + height))
}

internal fun MutableList<Rect>.addTitleMeasureRects(
    containerWidth: Float,
    titleStartX: Float,
    titleTopY: Float,
    titleMeasure: TextLayoutResult,
    titleLineHeightPx: Float,
    layoutDirection: LayoutDirection,
) {
    for (line in 0 until titleMeasure.lineCount) {
        val lineWidth = (titleMeasure.getLineRight(line) - titleMeasure.getLineLeft(line))
            .coerceAtLeast(0f)
        addDirectedTextRect(
            containerWidth = containerWidth,
            startX = titleStartX,
            top = titleTopY + line * titleLineHeightPx,
            width = lineWidth,
            height = titleLineHeightPx,
            layoutDirection = layoutDirection,
        )
    }
}

internal fun buildScaledTopAppBarTextRects(
    containerWidth: Float,
    titleStartX: Float,
    titleTopY: Float,
    titleMeasure: TextLayoutResult,
    titleLineHeightPx: Float,
    renderedTitleHeight: Float,
    subtitleMeasure: TextLayoutResult?,
    layoutDirection: LayoutDirection,
): List<Rect> = buildList {
    addTitleMeasureRects(
        containerWidth = containerWidth,
        titleStartX = titleStartX,
        titleTopY = titleTopY,
        titleMeasure = titleMeasure,
        titleLineHeightPx = titleLineHeightPx,
        layoutDirection = layoutDirection,
    )
    if (subtitleMeasure != null) {
        addDirectedTextRect(
            containerWidth = containerWidth,
            startX = titleStartX,
            top = titleTopY + renderedTitleHeight,
            width = subtitleMeasure.size.width.toFloat(),
            height = subtitleMeasure.size.height.toFloat(),
            layoutDirection = layoutDirection,
        )
    }
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.isSpecified
import kotlin.math.max
import kotlin.math.roundToInt

private const val MULTILINE_TITLE_Y_CURVE = 0.7f

internal class ScaledTopAppBarPendingMeasureState(
    var collapseRangePx: Float,
    var totalScrollRangePx: Float,
) {
    var pendingTextBounds: List<Rect>? = null
}

internal class ScaledTopAppBarLayoutSpec(
    val title: String,
    val subtitle: String?,
    val hasIcon: Boolean,
    val hasNavigationIcon: Boolean,
    val typographyMetrics: ScaledTopAppBarTypographyMetrics,
    val insetPadding: PaddingValues,
    val layoutDirection: LayoutDirection,
    val horizontalPaddingPx: Int,
    val titleInsetPx: Int,
    val mediumTitleBottomPaddingPx: Int,
    val collapsedHeightPx: Int,
    val minimumExpandedHeightPx: Int,
    val titleLineHeightPx: Float,
    val expandedIconSpacingPx: Int,
    val expandedIconBlockHeight: Int,
    val collapsedIconSizePx: Int,
    val collapsedIconTotalWidth: Int,
    val collapsedTitleStartOffset: Dp,
    val isHideOnScroll: Boolean,
    val scrollBehavior: TopAppBarScrollBehavior?,
    val pendingMeasureState: ScaledTopAppBarPendingMeasureState,
    val hasExpandedTextBoundsCallback: Boolean,
)

private class ScaledTopAppBarPlacementData(
    val layoutWidth: Int,
    val startInsetPx: Int,
    val endInsetPx: Int,
    val topInsetPx: Int,
    val bottomInsetPx: Int,
    val effectiveExpandedHeightPx: Int,
    val collapseRangePx: Float,
    val heightOffsetPx: Float,
    val expandedTitleX: Int,
    val expandedTitleY: Int,
    val expandedRenderedTitleHeight: Int,
    val collapsedIconX: Int,
    val collapsedTitleX: Int,
    val titleLeftFadePx: Int,
    val subtitleLeftFadePx: Int,
    val currentTitleHeight: Int,
    val isMultiLineExpanded: Boolean,
    val navigationPlaceable: Placeable,
    val actionIconsPlaceable: Placeable,
    val titlePlaceable: Placeable,
    val subtitlePlaceable: Placeable?,
    val iconPlaceable: Placeable?,
)

private fun computeCollapseFractionForRange(heightOffset: Float, collapseRangePx: Float): Float =
    when {
        collapseRangePx <= 0f -> 0f
        isTopBarOffsetCollapsed(heightOffset, collapseRangePx) -> 1f
        else -> (-heightOffset / collapseRangePx).coerceIn(0f, 1f)
    }

internal fun MeasureScope.measureScaledTopAppBar(
    spec: ScaledTopAppBarLayoutSpec,
    measurables: List<Measurable>,
    constraints: Constraints,
): MeasureResult {
    val metrics = spec.typographyMetrics
    val startInsetPx = spec.insetPadding.calculateStartPadding(spec.layoutDirection).roundToPx()
    val endInsetPx = spec.insetPadding.calculateEndPadding(spec.layoutDirection).roundToPx()
    val topInsetPx = spec.insetPadding.calculateTopPadding().roundToPx()
    val bottomInsetPx = spec.insetPadding.calculateBottomPadding().roundToPx()
    val layoutWidth =
        if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
    val innerWidth = (layoutWidth - startInsetPx - endInsetPx).coerceAtLeast(0)
    val expandedMaxTitleWidth =
        (innerWidth - spec.titleInsetPx - spec.horizontalPaddingPx - 2 * spec.horizontalPaddingPx)
            .coerceAtLeast(0)

    val expandedTitleMeasure = metrics.expandedMetricsCache.resolveTitle(
        maxWidth = expandedMaxTitleWidth,
        singleLineLayout = metrics.titleLayout,
        title = spec.title,
        style = metrics.expandedTitleMeasureStyle,
        textMeasurer = metrics.textMeasurer,
    )
    val expandedSubtitleMeasure = metrics.expandedMetricsCache.resolveSubtitle(
        maxWidth = expandedMaxTitleWidth,
        singleLineLayout = metrics.expandedSubtitleSingleLineLayout,
        subtitle = spec.subtitle,
        style = metrics.expandedSubtitleStyle,
        textMeasurer = metrics.textMeasurer,
    )
    val expandedRenderedTitleHeight =
        (spec.titleLineHeightPx * expandedTitleMeasure.lineCount).roundToInt()
    val expandedLastBaseline = if (expandedSubtitleMeasure != null) {
        expandedRenderedTitleHeight + expandedSubtitleMeasure.getLineBaseline(0).roundToInt()
    } else {
        ((metrics.titleBaseline.firstOrNull() ?: 0f) +
            (expandedTitleMeasure.lineCount - 1) * spec.titleLineHeightPx).roundToInt()
    }
    val expandedGroupHeight =
        expandedRenderedTitleHeight + (expandedSubtitleMeasure?.size?.height ?: 0)
    val expandedBottomPadding =
        max(0, spec.mediumTitleBottomPaddingPx - (expandedGroupHeight - expandedLastBaseline))
    val effectiveExpandedHeightPx = max(
        spec.minimumExpandedHeightPx + spec.expandedIconBlockHeight,
        spec.collapsedHeightPx + spec.expandedIconBlockHeight + expandedGroupHeight + expandedBottomPadding,
    )
    val collapseRangePx = (effectiveExpandedHeightPx - spec.collapsedHeightPx).toFloat()
    val totalScrollRangePx =
        if (spec.isHideOnScroll) effectiveExpandedHeightPx.toFloat() else collapseRangePx
    spec.pendingMeasureState.collapseRangePx = collapseRangePx
    spec.pendingMeasureState.totalScrollRangePx = totalScrollRangePx

    val expandedTitleX = startInsetPx + spec.titleInsetPx + spec.horizontalPaddingPx
    val expandedTitleY =
        topInsetPx + bottomInsetPx + effectiveExpandedHeightPx -
            expandedGroupHeight -
            expandedBottomPadding
    stageExpandedTextBoundsIfChanged(
        spec = spec,
        layoutWidth = layoutWidth,
        expandedTitleX = expandedTitleX,
        expandedTitleY = expandedTitleY,
        expandedTitleMeasure = expandedTitleMeasure,
        expandedRenderedTitleHeight = expandedRenderedTitleHeight,
        expandedSubtitleMeasure = expandedSubtitleMeasure,
    )

    val collapsedRowConstraints = Constraints(
        minWidth = 0,
        maxWidth = innerWidth,
        minHeight = 0,
        maxHeight = spec.collapsedHeightPx,
    )
    val navigationPlaceable =
        measurables.first { it.layoutId == "navigationIcon" }.measure(collapsedRowConstraints)
    val actionIconsPlaceable =
        measurables.first { it.layoutId == "actionIcons" }.measure(collapsedRowConstraints)

    val collapsedTitleStartAdjustmentPx =
        if (spec.collapsedTitleStartOffset.isSpecified && spec.collapsedTitleStartOffset.isFinite) {
            spec.collapsedTitleStartOffset.roundToPx()
        } else {
            0
        }
    val collapsedTitleStartSpace =
        (max(spec.titleInsetPx, navigationPlaceable.width) + collapsedTitleStartAdjustmentPx)
            .coerceAtLeast(spec.titleInsetPx)
    val collapsedMaxTitleWidth =
        (innerWidth -
            collapsedTitleStartSpace -
            spec.collapsedIconTotalWidth -
            actionIconsPlaceable.width -
            2 * spec.horizontalPaddingPx)
            .coerceAtLeast(0)
    val heightOffsetPx = spec.scrollBehavior?.state?.heightOffset ?: 0f
    val measureProgress = computeCollapseFractionForRange(heightOffsetPx, collapseRangePx)
    val titleXProgress = computeTitleXProgress(measureProgress, spec.hasIcon || spec.hasNavigationIcon)
    val maxTitleWidth =
        (expandedMaxTitleWidth + (collapsedMaxTitleWidth - expandedMaxTitleWidth) * titleXProgress)
            .roundToInt()

    val collapsedIconX = startInsetPx + collapsedTitleStartSpace + spec.horizontalPaddingPx
    val collapsedTitleX = collapsedIconX + spec.collapsedIconTotalWidth
    val leftFadePx = MarqueeLeftFade.roundToPx()
    val tailBufferPx = MarqueeTailBuffer.roundToPx()

    val isExpanded = measureProgress <= 0.0001f
    val isCollapsed = collapseRangePx <= 0f || measureProgress >= 0.999f
    val titleFrame = resolveCollapsingTitleFrame(
        title = spec.title,
        singleLineTitleList = metrics.singleLineTitleList,
        metrics = metrics,
        expandedTitleMeasure = expandedTitleMeasure,
        titleLineHeightPx = spec.titleLineHeightPx,
        collapsedMaxTitleWidth = collapsedMaxTitleWidth,
        maxTitleWidth = maxTitleWidth,
        isExpanded = isExpanded,
        isCollapsed = isCollapsed,
        trimProgressFraction = measureProgress,
        morphProgress = measureProgress,
        leftFadePx = leftFadePx,
        tailBufferPx = tailBufferPx,
    )

    val currentSubtitleScale = 1f + (metrics.collapsedSubtitleScale - 1f) * measureProgress
    val subtitleOverflowsCollapsed = metrics.collapsedFullSubtitleWidth > collapsedMaxTitleWidth
    val subtitleLeftFadePx = if (isCollapsed && subtitleOverflowsCollapsed) leftFadePx else 0
    metrics.marqueeMetrics.stageOverflow(
        titleOverflows = titleFrame.titleOverflowsCollapsed,
        subtitleOverflows = subtitleOverflowsCollapsed,
    )

    val titleBoxWidth = maxTitleWidth + titleFrame.titleLeftFadePx
    val titlePlaceable = measurables.first { it.layoutId == "title" }.measure(
        Constraints(
            minWidth = titleBoxWidth,
            maxWidth = titleBoxWidth,
            minHeight = titleFrame.currentTitleHeight,
            maxHeight = titleFrame.currentTitleHeight,
        ),
    )
    val subtitleMaxLogicalWidth =
        ((maxTitleWidth + subtitleLeftFadePx) / currentSubtitleScale)
            .roundToInt()
            .coerceAtLeast(0)
    val subtitlePlaceable = measurables.firstOrNull { it.layoutId == "subtitle" }?.measure(
        Constraints(
            minWidth = 0,
            maxWidth = subtitleMaxLogicalWidth,
            minHeight = 0,
            maxHeight = Constraints.Infinity,
        ),
    )
    val iconPlaceable = measurables.firstOrNull { it.layoutId == "icon" }?.measure(
        Constraints(
            minWidth = 0,
            maxWidth = expandedMaxTitleWidth,
            minHeight = 0,
            maxHeight = Constraints.Infinity,
        ),
    )

    val minContentHeightPx = if (spec.isHideOnScroll) 0 else spec.collapsedHeightPx
    val currentContentHeight =
        (effectiveExpandedHeightPx + heightOffsetPx.roundToInt()).coerceAtLeast(minContentHeightPx)
    val desiredHeight = topInsetPx + bottomInsetPx + currentContentHeight
    val layoutHeight = desiredHeight.coerceIn(constraints.minHeight, constraints.maxHeight)

    val placement = ScaledTopAppBarPlacementData(
        layoutWidth = layoutWidth,
        startInsetPx = startInsetPx,
        endInsetPx = endInsetPx,
        topInsetPx = topInsetPx,
        bottomInsetPx = bottomInsetPx,
        effectiveExpandedHeightPx = effectiveExpandedHeightPx,
        collapseRangePx = collapseRangePx,
        heightOffsetPx = heightOffsetPx,
        expandedTitleX = expandedTitleX,
        expandedTitleY = expandedTitleY,
        expandedRenderedTitleHeight = expandedRenderedTitleHeight,
        collapsedIconX = collapsedIconX,
        collapsedTitleX = collapsedTitleX,
        titleLeftFadePx = titleFrame.titleLeftFadePx,
        subtitleLeftFadePx = subtitleLeftFadePx,
        currentTitleHeight = titleFrame.currentTitleHeight,
        isMultiLineExpanded = expandedTitleMeasure.lineCount > 1,
        navigationPlaceable = navigationPlaceable,
        actionIconsPlaceable = actionIconsPlaceable,
        titlePlaceable = titlePlaceable,
        subtitlePlaceable = subtitlePlaceable,
        iconPlaceable = iconPlaceable,
    )
    return layout(layoutWidth, layoutHeight) {
        placeScaledTopAppBar(spec = spec, placement = placement)
    }
}

private fun stageExpandedTextBoundsIfChanged(
    spec: ScaledTopAppBarLayoutSpec,
    layoutWidth: Int,
    expandedTitleX: Int,
    expandedTitleY: Int,
    expandedTitleMeasure: TextLayoutResult,
    expandedRenderedTitleHeight: Int,
    expandedSubtitleMeasure: TextLayoutResult?,
) {
    if (!spec.hasExpandedTextBoundsCallback) return
    val shouldReport = spec.typographyMetrics.expandedMetricsCache.shouldReportTextBounds(
        containerWidth = layoutWidth,
        titleX = expandedTitleX,
        titleY = expandedTitleY,
        titleMeasure = expandedTitleMeasure,
        subtitleMeasure = expandedSubtitleMeasure,
        layoutDirection = spec.layoutDirection,
    )
    if (!shouldReport) return
    spec.pendingMeasureState.pendingTextBounds = buildScaledTopAppBarTextRects(
        containerWidth = layoutWidth.toFloat(),
        titleStartX = expandedTitleX.toFloat(),
        titleTopY = expandedTitleY.toFloat(),
        titleMeasure = expandedTitleMeasure,
        titleLineHeightPx = spec.titleLineHeightPx,
        renderedTitleHeight = expandedRenderedTitleHeight.toFloat(),
        subtitleMeasure = expandedSubtitleMeasure,
        layoutDirection = spec.layoutDirection,
    )
}

private fun computeTitleXProgress(progress: Float, easeOut: Boolean): Float {
    if (!easeOut) return progress
    val inv = 1f - progress
    return 1f - inv * inv * inv
}

private fun Placeable.PlacementScope.placeScaledTopAppBar(
    spec: ScaledTopAppBarLayoutSpec,
    placement: ScaledTopAppBarPlacementData,
) {
    val metrics = spec.typographyMetrics
    val hideOffsetPx = if (spec.isHideOnScroll) {
        (placement.heightOffsetPx + placement.collapseRangePx)
            .coerceIn(-spec.collapsedHeightPx.toFloat(), 0f)
            .roundToInt()
    } else {
        0
    }
    val progress = computeCollapseFractionForRange(placement.heightOffsetPx, placement.collapseRangePx)
    val subtitleScale = 1f + (metrics.collapsedSubtitleScale - 1f) * progress
    val placementTitleXProgress = computeTitleXProgress(progress, spec.hasIcon || spec.hasNavigationIcon)

    val titlePositionX =
        (placement.expandedTitleX + (placement.collapsedTitleX - placement.expandedTitleX) * placementTitleXProgress)
            .roundToInt()

    val collapsedTitleHeight = spec.titleLineHeightPx * metrics.collapsedTitleScale
    val collapsedSubtitleHeight = (placement.subtitlePlaceable?.height ?: 0) * metrics.collapsedSubtitleScale
    val visualSubtitleHeight = (placement.subtitlePlaceable?.height ?: 0) * subtitleScale
    val collapsedVisualHeight = collapsedTitleHeight + collapsedSubtitleHeight
    val collapsedVisualTop =
        placement.topInsetPx + (spec.collapsedHeightPx - collapsedVisualHeight) / 2f

    val titlePositionY = computeCollapsingTitleY(
        topInsetPx = placement.topInsetPx,
        bottomInsetPx = placement.bottomInsetPx,
        effectiveExpandedHeightPx = placement.effectiveExpandedHeightPx,
        collapsedHeightPx = spec.collapsedHeightPx,
        collapseRangePx = placement.collapseRangePx,
        expandedTitleY = placement.expandedTitleY,
        expandedRenderedTitleHeight = placement.expandedRenderedTitleHeight,
        expandedSubtitleHeight = placement.subtitlePlaceable?.height ?: 0,
        subtitleGapPx = 0,
        collapsedVisualTop = collapsedVisualTop,
        collapsedTitleHeight = collapsedTitleHeight,
        collapsedSubtitleHeight = collapsedSubtitleHeight,
        currentTitleHeight = placement.currentTitleHeight,
        currentSubtitleGapPx = 0,
        visualSubtitleHeight = visualSubtitleHeight,
        hasSubtitle = placement.subtitlePlaceable != null,
        progress = progress,
        titleYCurve = if (placement.isMultiLineExpanded) MULTILINE_TITLE_Y_CURVE else 0f,
        clampToVisibleBottom = placement.isMultiLineExpanded,
    )
    val subtitlePositionY = titlePositionY + placement.currentTitleHeight

    placement.iconPlaceable?.let { placeable ->
        val inv = 1f - progress
        val iconMoveProgress = 1f - inv * inv
        val collapsedIconScale =
            if (placeable.height > 0) spec.collapsedIconSizePx.toFloat() / placeable.height else 1f
        val iconScale = 1f + (collapsedIconScale - 1f) * progress
        val expandedIconY = placement.expandedTitleY - spec.expandedIconSpacingPx - placeable.height
        val collapsedIconY = placement.topInsetPx + (spec.collapsedHeightPx - spec.collapsedIconSizePx) / 2f
        val iconPositionX =
            (placement.expandedTitleX + (placement.collapsedIconX - placement.expandedTitleX) * iconMoveProgress)
                .roundToInt()
        val iconPositionY =
            (expandedIconY + (collapsedIconY - expandedIconY) * iconMoveProgress)
                .roundToInt() + hideOffsetPx
        placeable.placeRelativeWithLayer(x = iconPositionX, y = iconPositionY) {
            scaleX = iconScale
            scaleY = iconScale
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }

    placement.navigationPlaceable.placeRelative(
        x = placement.startInsetPx,
        y = placement.topInsetPx + (spec.collapsedHeightPx - placement.navigationPlaceable.height) / 2 + hideOffsetPx,
    )
    placement.titlePlaceable.placeRelative(
        x = titlePositionX - placement.titleLeftFadePx,
        y = titlePositionY + hideOffsetPx,
    )
    placement.subtitlePlaceable?.placeRelativeWithLayer(
        x = titlePositionX - placement.subtitleLeftFadePx,
        y = subtitlePositionY + hideOffsetPx,
    ) {
        scaleX = subtitleScale
        scaleY = subtitleScale
        transformOrigin = TransformOrigin(0f, 0f)
    }
    placement.actionIconsPlaceable.placeRelative(
        x = placement.layoutWidth - placement.endInsetPx - placement.actionIconsPlaceable.width,
        y = placement.topInsetPx + (spec.collapsedHeightPx - placement.actionIconsPlaceable.height) / 2 + hideOffsetPx,
    )
}

internal fun computeExpandedBarHeightPx(
    titleLineHeightPx: Float,
    titleBaseline: Float,
    subtitleMeasure: TextLayoutResult?,
    mediumTitleBottomPaddingPx: Int,
    minimumExpandedHeightPx: Int,
    collapsedHeightPx: Int,
    expandedIconBlockHeight: Int,
): Int {
    val renderedTitleHeight = titleLineHeightPx.roundToInt()
    val lastBaseline = if (subtitleMeasure != null) {
        renderedTitleHeight + subtitleMeasure.getLineBaseline(0).roundToInt()
    } else {
        titleBaseline.roundToInt()
    }
    val groupHeight = renderedTitleHeight + (subtitleMeasure?.size?.height ?: 0)
    val bottomPadding = max(0, mediumTitleBottomPaddingPx - (groupHeight - lastBaseline))
    return max(
        minimumExpandedHeightPx + expandedIconBlockHeight,
        collapsedHeightPx + expandedIconBlockHeight + groupHeight + bottomPadding,
    )
}

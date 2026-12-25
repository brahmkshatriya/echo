package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.isSpecified

internal val EchoTopBarCollapsedHeight = 48.dp
internal val EchoTopBarCollapsedHeightWithSubtitle = 56.dp
internal val EchoTopBarExpandedHeight = 96.dp
internal val EchoTopBarExpandedHeightWithSubtitle = 112.dp
internal val EchoTopBarTitleBottomPadding = 12.dp
internal val EchoTopBarExpandedExtraBottom = 8.dp
private val TopAppBarHorizontalPadding = 4.dp
private val TopAppBarTitleInset = 12.dp
private val DefaultTitleBottomPadding = EchoTopBarTitleBottomPadding + EchoTopBarExpandedExtraBottom
private val ExpandedIconBottomSpacing = 12.dp
private val CollapsedIconEndSpacing = 12.dp

@Composable
fun ScaledTopAppBar(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String? = null,
    titleHighlightStart: Int = -1,
    titleHighlightColor: Color = Color.Unspecified,
    icon: (@Composable () -> Unit)? = null,
    iconSize: Dp = 48.dp,
    collapsedIconSize: Dp = 32.dp,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    collapsedHeight: Dp = if (subtitle != null) EchoTopBarCollapsedHeightWithSubtitle else EchoTopBarCollapsedHeight,
    expandedHeight: Dp = (if (subtitle != null) EchoTopBarExpandedHeightWithSubtitle else EchoTopBarExpandedHeight) +
        EchoTopBarExpandedExtraBottom,
    titleBottomPadding: Dp = DefaultTitleBottomPadding,
    collapsedTitleStartOffset: Dp = 0.dp,
    hideOnScroll: Boolean = false,
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    scrollBehavior: TopAppBarScrollBehavior? = null,
    isContentScrolling: () -> Boolean = { false },
    onExpandedTextBoundsMeasured: ((List<Rect>) -> Unit)? = null,
) {
    val defaultCollapsedHeight =
        if (subtitle != null) EchoTopBarCollapsedHeightWithSubtitle else EchoTopBarCollapsedHeight
    val defaultExpandedHeight =
        (if (subtitle != null) EchoTopBarExpandedHeightWithSubtitle else EchoTopBarExpandedHeight) +
            EchoTopBarExpandedExtraBottom
    val resolvedCollapsedHeight =
        if (!collapsedHeight.isSpecified || !collapsedHeight.isFinite) defaultCollapsedHeight
        else collapsedHeight
    val resolvedExpandedHeight =
        if (!expandedHeight.isSpecified || !expandedHeight.isFinite) defaultExpandedHeight
        else expandedHeight
    require(resolvedExpandedHeight >= resolvedCollapsedHeight) {
        "The expandedHeight is expected to be greater or equal to the collapsedHeight"
    }

    val typographyMetrics = rememberScaledTopAppBarTypographyMetrics(title = title, subtitle = subtitle)
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val insetPadding = windowInsets.asPaddingValues()

    val horizontalPaddingPx = with(density) { TopAppBarHorizontalPadding.roundToPx() }
    val titleInsetPx = with(density) { TopAppBarTitleInset.roundToPx() }
    val resolvedTitleBottomPadding =
        if (titleBottomPadding.isSpecified && titleBottomPadding.isFinite) titleBottomPadding
        else DefaultTitleBottomPadding
    val mediumTitleBottomPaddingPx = with(density) { resolvedTitleBottomPadding.roundToPx() }
    val collapsedHeightPx = with(density) { resolvedCollapsedHeight.roundToPx() }
    val minimumExpandedHeightPx = with(density) { resolvedExpandedHeight.roundToPx() }
    val titleLineHeightPx = with(density) {
        if (typographyMetrics.expandedTitleStyle.lineHeight.isSp) {
            typographyMetrics.expandedTitleStyle.lineHeight.toPx()
        } else {
            typographyMetrics.titleLayout.size.height.toFloat()
        }
    }
    val expandedIconHeightPx = if (icon != null) with(density) { iconSize.roundToPx() } else 0
    val expandedIconSpacingPx =
        if (icon != null) with(density) { ExpandedIconBottomSpacing.roundToPx() } else 0
    val expandedIconBlockHeight = expandedIconHeightPx + expandedIconSpacingPx
    val collapsedIconSizePx =
        if (icon != null) with(density) { collapsedIconSize.roundToPx() } else 0
    val collapsedIconSpacingPx =
        if (icon != null) with(density) { CollapsedIconEndSpacing.roundToPx() } else 0
    val collapsedIconTotalWidth = collapsedIconSizePx + collapsedIconSpacingPx
    val isHideOnScroll = hideOnScroll || scrollBehavior is HideOnScrollTopAppBarBehavior

    val initialExpandedHeightPx = computeExpandedBarHeightPx(
        titleLineHeightPx = titleLineHeightPx,
        titleBaseline = typographyMetrics.titleBaseline.firstOrNull() ?: 0f,
        subtitleMeasure = typographyMetrics.expandedSubtitleSingleLineLayout,
        mediumTitleBottomPaddingPx = mediumTitleBottomPaddingPx,
        minimumExpandedHeightPx = minimumExpandedHeightPx,
        collapsedHeightPx = collapsedHeightPx,
        expandedIconBlockHeight = expandedIconBlockHeight,
    )
    val initialCollapseRangePx = (initialExpandedHeightPx - collapsedHeightPx).toFloat()
    val initialTotalScrollRangePx =
        if (isHideOnScroll) initialExpandedHeightPx.toFloat() else initialCollapseRangePx
    val collapseRangeState = remember { mutableFloatStateOf(initialCollapseRangePx) }
    val totalScrollRangeState = remember { mutableFloatStateOf(initialTotalScrollRangePx) }
    val collapseFraction = remember(scrollBehavior, collapseRangeState) {
        {
            val range = collapseRangeState.floatValue
            val offset = scrollBehavior?.state?.heightOffset ?: 0f
            when {
                range <= 0f -> 0f
                isTopBarOffsetCollapsed(offset, range) -> 1f
                else -> (-offset / range).coerceIn(0f, 1f)
            }
        }
    }
    val isCollapsedVisible by remember(scrollBehavior, collapseRangeState, isHideOnScroll) {
        derivedStateOf {
            val range = collapseRangeState.floatValue
            val offset = scrollBehavior?.state?.heightOffset ?: 0f
            if (!isTopBarOffsetCollapsed(offset, range)) return@derivedStateOf false
            !isHideOnScroll ||
                scrollBehavior !is HideOnScrollTopAppBarBehavior ||
                scrollBehavior.hiddenFraction < 0.99f
        }
    }

    SideEffect {
        syncScaledTopAppBarScrollLimits(
            scrollBehavior = scrollBehavior,
            isHideOnScroll = isHideOnScroll,
            collapseRange = collapseRangeState.floatValue,
            totalRange = totalScrollRangeState.floatValue,
        )
    }
    LaunchedEffect(scrollBehavior, isHideOnScroll) {
        if (scrollBehavior == null) return@LaunchedEffect
        snapshotFlow { collapseRangeState.floatValue to totalScrollRangeState.floatValue }
            .collect { [collapseRange, totalRange] ->
                syncScaledTopAppBarScrollLimits(
                    scrollBehavior = scrollBehavior,
                    isHideOnScroll = isHideOnScroll,
                    collapseRange = collapseRange,
                    totalRange = totalRange,
                )
            }
    }

    val pendingMeasureState = remember {
        ScaledTopAppBarPendingMeasureState(initialCollapseRangePx, initialTotalScrollRangePx)
    }
    val currentOnExpandedTextBounds by rememberUpdatedState(onExpandedTextBoundsMeasured)

    val containerColor = {
        lerp(
            colors.containerColor,
            colors.scrolledContainerColor,
            FastOutLinearInEasing.transform(collapseFraction()),
        )
    }
    val layoutSpec = ScaledTopAppBarLayoutSpec(
        title = title,
        subtitle = subtitle,
        hasIcon = icon != null,
        hasNavigationIcon = navigationIcon != null,
        typographyMetrics = typographyMetrics,
        insetPadding = insetPadding,
        layoutDirection = layoutDirection,
        horizontalPaddingPx = horizontalPaddingPx,
        titleInsetPx = titleInsetPx,
        mediumTitleBottomPaddingPx = mediumTitleBottomPaddingPx,
        collapsedHeightPx = collapsedHeightPx,
        minimumExpandedHeightPx = minimumExpandedHeightPx,
        titleLineHeightPx = titleLineHeightPx,
        expandedIconSpacingPx = expandedIconSpacingPx,
        expandedIconBlockHeight = expandedIconBlockHeight,
        collapsedIconSizePx = collapsedIconSizePx,
        collapsedIconTotalWidth = collapsedIconTotalWidth,
        collapsedTitleStartOffset = collapsedTitleStartOffset,
        isHideOnScroll = isHideOnScroll,
        scrollBehavior = scrollBehavior,
        pendingMeasureState = pendingMeasureState,
        hasExpandedTextBoundsCallback = onExpandedTextBoundsMeasured != null,
    )

    Layout(
        modifier = modifier
            .fillMaxWidth()
            .collapsingHeaderGestures(
                scrollBehavior = scrollBehavior,
                isContentScrolling = isContentScrolling,
            )
            .onPlaced {
                if (collapseRangeState.floatValue != pendingMeasureState.collapseRangePx) {
                    collapseRangeState.floatValue = pendingMeasureState.collapseRangePx
                }
                if (totalScrollRangeState.floatValue != pendingMeasureState.totalScrollRangePx) {
                    totalScrollRangeState.floatValue = pendingMeasureState.totalScrollRangePx
                }
                typographyMetrics.marqueeMetrics.commitAfterLayout()
                val textBounds = pendingMeasureState.pendingTextBounds
                if (textBounds != null) {
                    pendingMeasureState.pendingTextBounds = null
                    currentOnExpandedTextBounds?.invoke(textBounds)
                }
            }
            .drawBehind { drawRect(containerColor()) }
            .semantics { isTraversalGroup = true }
            .pointerInput(Unit) {}
            .clipToBounds(),
        content = {
            ScaledTopAppBarSlots(
                title = title,
                subtitle = subtitle,
                titleHighlightStart = titleHighlightStart,
                titleHighlightColor = titleHighlightColor,
                icon = icon,
                navigationIcon = navigationIcon,
                actions = actions,
                colors = colors,
                typographyMetrics = typographyMetrics,
                isCollapsedVisible = isCollapsedVisible,
                collapseFraction = collapseFraction,
            )
        },
    ) { measurables, constraints ->
        measureScaledTopAppBar(
            spec = layoutSpec,
            measurables = measurables,
            constraints = constraints,
        )
    }
}

@Composable
private fun ScaledTopAppBarSlots(
    title: String,
    subtitle: String?,
    titleHighlightStart: Int,
    titleHighlightColor: Color,
    icon: (@Composable () -> Unit)?,
    navigationIcon: (@Composable () -> Unit)?,
    actions: (@Composable RowScope.() -> Unit)?,
    colors: TopAppBarColors,
    typographyMetrics: ScaledTopAppBarTypographyMetrics,
    isCollapsedVisible: Boolean,
    collapseFraction: () -> Float,
) {
    Box(
        modifier = Modifier
            .layoutId("navigationIcon")
            .padding(start = TopAppBarHorizontalPadding),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.navigationIconContentColor) {
            navigationIcon?.invoke()
        }
    }

    icon?.let {
        Box(
            modifier = Modifier.layoutId("icon"),
            contentAlignment = Alignment.CenterStart,
        ) {
            CompositionLocalProvider(LocalContentColor provides colors.titleContentColor) {
                it()
            }
        }
    }

    ScaledTopAppBarTitle(
        title = title,
        titleX = typographyMetrics.titleX,
        titleBaseline = typographyMetrics.titleBaseline,
        titleLines = typographyMetrics.titleLines,
        marqueeMetrics = typographyMetrics.marqueeMetrics,
        isCollapsedVisible = isCollapsedVisible,
        color = colors.titleContentColor,
        expandedTitleStyle = typographyMetrics.expandedTitleStyle,
        collapsedTitleWeight = typographyMetrics.collapsedTitleWeight,
        collapsedTitleScale = typographyMetrics.collapsedTitleScale,
        collapseFraction = collapseFraction,
        titleHighlightStart = titleHighlightStart,
        titleHighlightColor = titleHighlightColor,
    )

    subtitle?.let {
        ScaledTopAppBarSubtitle(
            subtitle = it,
            style = typographyMetrics.expandedSubtitleStyle,
            color = colors.subtitleContentColor,
            collapsedSubtitleScale = typographyMetrics.collapsedSubtitleScale,
            isCollapsedVisible = isCollapsedVisible,
            marqueeMetrics = typographyMetrics.marqueeMetrics,
        )
    }

    Box(
        modifier = Modifier
            .layoutId("actionIcons")
            .padding(end = TopAppBarHorizontalPadding),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.actionIconContentColor) {
            Row(
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions?.invoke(this)
            }
        }
    }
}

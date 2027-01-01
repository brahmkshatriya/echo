package dev.brahmkshatriya.echo.app.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.util.lerp
import com.kmpalette.palette.graphics.Palette
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarBackButton
import dev.brahmkshatriya.echo.app.ui.components.HideOnScrollTopAppBarBehavior
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.MarqueeLeftFade
import dev.brahmkshatriya.echo.app.ui.components.MarqueeRightFade
import dev.brahmkshatriya.echo.app.ui.components.MarqueeTailBuffer
import dev.brahmkshatriya.echo.app.ui.components.PlayingBarsBadge
import dev.brahmkshatriya.echo.app.ui.components.PlayingBarsCoverOverlay
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBarCollapsedSubtitle
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBarMarqueeMetrics
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBarTitle
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBarTypographyMetrics
import dev.brahmkshatriya.echo.app.ui.components.addDirectedTextRect
import dev.brahmkshatriya.echo.app.ui.components.addTitleMeasureRects
import dev.brahmkshatriya.echo.app.ui.components.collapsingHeaderGestures
import dev.brahmkshatriya.echo.app.ui.components.computeCollapsingTitleY
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isTopBarOffsetCollapsed
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.rememberScaledTopAppBarTypographyMetrics
import dev.brahmkshatriya.echo.app.ui.components.resolveCollapsingTitleFrame
import dev.brahmkshatriya.echo.app.ui.components.syncScaledTopAppBarScrollLimits
import dev.brahmkshatriya.echo.app.ui.feed.EchoImageSource
import dev.brahmkshatriya.echo.app.ui.feed.HeaderBackdropLayout
import dev.brahmkshatriya.echo.app.ui.feed.HeaderShapesBackdrop
import dev.brahmkshatriya.echo.app.ui.feed.HeaderTextBounds
import dev.brahmkshatriya.echo.app.ui.feed.MediaCoverCornerRadius
import dev.brahmkshatriya.echo.app.ui.feed.MediaCoverOutlineWidth
import dev.brahmkshatriya.echo.app.ui.feed.SmallMediaCoverCornerRadius
import dev.brahmkshatriya.echo.app.ui.feed.circleCoverOutline
import dev.brahmkshatriya.echo.app.ui.feed.formatFollowerCountLabel
import dev.brahmkshatriya.echo.app.ui.feed.mediaTypeIcon
import dev.brahmkshatriya.echo.app.ui.feed.mediaTypeLabel
import dev.brahmkshatriya.echo.app.ui.feed.rememberExtractedCoverPalette
import dev.brahmkshatriya.echo.app.ui.feed.rememberHeaderShapeColors
import dev.brahmkshatriya.echo.app.ui.feed.trackCountUnitLabel
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Track
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_artist
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_explicit
import echo.client.generated.resources.ic_more_horiz
import org.jetbrains.compose.resources.painterResource
import kotlin.math.max
import kotlin.math.roundToInt

internal val MediaHeaderWideBreakpoint: Dp = 560.dp
private val MediaHeaderCollapsedHeight: Dp = 48.dp
private val MediaHeaderCollapsedCoverSize: Dp = 32.dp
private val MediaHeaderCompactCoverHorizontalPadding: Dp = 16.dp
private val MediaHeaderCompactTextHorizontalPadding: Dp = 12.dp
private val MediaHeaderWideHorizontalPadding: Dp = 16.dp
private val MediaHeaderWideCoverTextGap: Dp = 20.dp
private val MediaHeaderNavEdgePadding: Dp = 4.dp
private val MediaHeaderCollapsedCoverGap: Dp = 10.dp
private const val MEDIA_PORTRAIT_TITLE_Y_CURVE = 0.35f
private const val MEDIA_WIDE_TITLE_Y_CURVE = 0.55f

private fun mediaHeaderMorphEase(progress: Float): Float {
    val inv = 1f - progress.coerceIn(0f, 1f)
    return 1f - inv * inv
}

private class PendingMediaHeaderTextBounds {
    var rects: List<Rect>? = null
}

@Composable
internal fun MediaCollapsingTopBar(
    item: MediaItem,
    followerCount: Long?,
    extensionPackageId: String?,
    isPlaying: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    onBack: () -> Unit,
    onMore: () -> Unit,
    onArtistClick: (Artist) -> Unit,
    modifier: Modifier = Modifier,
    isLoadingDetails: Boolean = false,
    coverColorKey: Any? = null,
    extractedPalette: Palette? = null,
    hideOnScroll: Boolean = false,
    isContentScrolling: () -> Boolean = { false },
) {
    val paneInfo = LocalPaneInfo.current
    val windowInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, top = true, start = true, end = true)
    val mediaSeed = remember(item.id, item::class) {
        "${item::class.simpleName}:${item.id}".hashCode()
    }
    val fallbackPalette = if (coverColorKey == null && extractedPalette == null) {
        rememberExtractedCoverPalette(
            source = item.cover,
            extensionPackageId = extensionPackageId,
        )
    } else {
        null
    }
    val resolvedColorKey = coverColorKey ?: fallbackPalette?.first
    val resolvedPalette = extractedPalette ?: fallbackPalette?.second
    val shapeColors = rememberHeaderShapeColors(
        source = item.cover,
        palette = resolvedPalette,
        seededFallbackKey = if (item.cover == null) mediaSeed else null,
        mediaSeed = mediaSeed,
    )

    val artists = remember(item) { mediaItemArtists(item) }
    val eyebrowText = remember(item) { mediaTypeLabel(item) }
    val subtitleText = remember(item, followerCount) {
        buildHeaderSubtitleText(item, followerCount)
    }

    val title = item.title
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val windowInfo = LocalWindowInfo.current
    val insetPadding = windowInsets.asPaddingValues()

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val containerWidthPx =
            if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
        val startInsetPx = with(density) { insetPadding.calculateStartPadding(layoutDirection).roundToPx() }
        val endInsetPx = with(density) { insetPadding.calculateEndPadding(layoutDirection).roundToPx() }
        val topInsetPx = with(density) { insetPadding.calculateTopPadding().roundToPx() }
        val innerWidthPx = (containerWidthPx - startInsetPx - endInsetPx).coerceAtLeast(0)
        val innerWidthDp = with(density) { innerWidthPx.toDp() }
        val isWide = innerWidthDp >= MediaHeaderWideBreakpoint

        val expandedTitleStyle = if (isWide) typography.headlineMedium else typography.headlineSmall
        val typographyMetrics = rememberScaledTopAppBarTypographyMetrics(
            title = title,
            subtitle = subtitleText,
            expandedTitleStyle = expandedTitleStyle,
        )
        val titleLineHeightPx = with(density) {
            if (expandedTitleStyle.lineHeight.isSp) expandedTitleStyle.lineHeight.toPx()
            else typographyMetrics.titleLayout.size.height.toFloat()
        }

        val collapsedHeightPx = with(density) { MediaHeaderCollapsedHeight.roundToPx() }
        val collapsedCoverSizePx = with(density) { MediaHeaderCollapsedCoverSize.roundToPx() }
        val compactTextHorizPadPx = with(density) { MediaHeaderCompactTextHorizontalPadding.roundToPx() }
        val wideHorizPadPx = with(density) { MediaHeaderWideHorizontalPadding.roundToPx() }
        val wideGapPx = with(density) { MediaHeaderWideCoverTextGap.roundToPx() }

        val windowHeightDp = windowInfo.containerDpSize.height
        val expandedCoverSizePx = with(density) {
            if (isWide) {
                (innerWidthDp * 0.24f).coerceIn(156.dp, 204.dp).roundToPx()
            } else {
                val fullWidthCover = (innerWidthDp - MediaHeaderCompactCoverHorizontalPadding * 2)
                    .coerceAtLeast(120.dp)
                val heightCap = if (windowHeightDp.isSpecified && windowHeightDp > 0.dp) {
                    (windowHeightDp * 0.52f).coerceAtLeast(160.dp)
                } else {
                    fullWidthCover
                }
                minOf(fullWidthCover, heightCap).roundToPx()
            }
        }

        val expandedMaxTitleWidth = if (isWide) {
            (innerWidthPx - wideHorizPadPx * 2 - expandedCoverSizePx - wideGapPx).coerceAtLeast(0)
        } else {
            (innerWidthPx - compactTextHorizPadPx * 2).coerceAtLeast(0)
        }

        val expandedTitleMeasure = remember(
            title,
            typographyMetrics.expandedTitleMeasureStyle,
            expandedMaxTitleWidth,
            typographyMetrics.titleLayout,
            typographyMetrics.textMeasurer,
        ) {
            if (typographyMetrics.titleLayout.size.width <= expandedMaxTitleWidth) {
                typographyMetrics.titleLayout
            } else {
                typographyMetrics.textMeasurer.measure(
                    text = title,
                    style = typographyMetrics.expandedTitleMeasureStyle,
                    softWrap = true,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    constraints = Constraints(maxWidth = expandedMaxTitleWidth),
                )
            }
        }
        val expandedRenderedTitleHeight =
            (titleLineHeightPx * expandedTitleMeasure.lineCount).roundToInt().coerceAtLeast(1)

        val eyebrowHeightPx = with(density) {
            maxOf(20.dp, typography.labelLarge.lineHeight.toDp()).roundToPx()
        }
        val eyebrowGapPx = with(density) { 4.dp.roundToPx() }
        val subtitleGapPx = with(density) { 6.dp.roundToPx() }
        val expandedSubtitleHeightPx = if (subtitleText != null) {
            with(density) {
                maxOf(22.dp, typographyMetrics.expandedSubtitleStyle.lineHeight.toDp()).roundToPx()
            }
        } else {
            0
        }
        val expandedTextGroupHeight =
            eyebrowHeightPx + eyebrowGapPx + expandedRenderedTitleHeight +
                if (subtitleText != null) subtitleGapPx + expandedSubtitleHeightPx else 0

        val navBottomGapPx = with(density) { if (isWide) 8.dp.roundToPx() else 4.dp.roundToPx() }
        val coverToTextGapPx = with(density) { 16.dp.roundToPx() }
        val headerBottomPadPx = with(density) { if (isWide) 18.dp.roundToPx() else 12.dp.roundToPx() }

        val effectiveExpandedHeightPx = if (isWide) {
            collapsedHeightPx + navBottomGapPx +
                max(expandedCoverSizePx, expandedTextGroupHeight) + headerBottomPadPx
        } else {
            collapsedHeightPx + navBottomGapPx + expandedCoverSizePx +
                coverToTextGapPx + expandedTextGroupHeight + headerBottomPadPx
        }

        val isHideOnScroll = hideOnScroll || scrollBehavior is HideOnScrollTopAppBarBehavior
        val collapseRangePx = (effectiveExpandedHeightPx - collapsedHeightPx).coerceAtLeast(0).toFloat()
        val totalScrollRangePx =
            if (isHideOnScroll) effectiveExpandedHeightPx.toFloat() else collapseRangePx
        val collapseFraction = remember(scrollBehavior, collapseRangePx) {
            {
                val offset = scrollBehavior.state.heightOffset
                when {
                    collapseRangePx <= 0f -> 0f
                    isTopBarOffsetCollapsed(offset, collapseRangePx) -> 1f
                    else -> (-offset / collapseRangePx).coerceIn(0f, 1f)
                }
            }
        }
        val isCollapsedVisible by remember(scrollBehavior, collapseRangePx, isHideOnScroll) {
            derivedStateOf {
                if (!isTopBarOffsetCollapsed(scrollBehavior.state.heightOffset, collapseRangePx)) {
                    return@derivedStateOf false
                }
                !isHideOnScroll ||
                    scrollBehavior !is HideOnScrollTopAppBarBehavior ||
                    scrollBehavior.hiddenFraction < 0.99f
            }
        }
        val isExpandedInteractive by remember(scrollBehavior, collapseRangePx) {
            derivedStateOf {
                collapseRangePx > 0f &&
                    (-scrollBehavior.state.heightOffset / collapseRangePx) < 0.45f
            }
        }

        SideEffect {
            syncScaledTopAppBarScrollLimits(
                scrollBehavior = scrollBehavior,
                isHideOnScroll = isHideOnScroll,
                collapseRange = collapseRangePx,
                totalRange = totalScrollRangePx,
            )
        }

        val contentColor = LocalContentColor.current
        val textBounds = remember { HeaderTextBounds() }
        val pendingTextBounds = remember { PendingMediaHeaderTextBounds() }
        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .collapsingHeaderGestures(
                    scrollBehavior = scrollBehavior,
                    isContentScrolling = isContentScrolling,
                )
                .onPlaced {
                    typographyMetrics.marqueeMetrics.commitAfterLayout()
                    val rects = pendingTextBounds.rects
                    if (rects != null) {
                        pendingTextBounds.rects = null
                        textBounds.update(rects)
                    }
                }
                .semantics { isTraversalGroup = true }
                .pointerInput(Unit) {}
                .clipToBounds(),
            content = {
                MediaCollapsingHeaderSlots(
                    item = item,
                    mediaSeed = mediaSeed,
                    shapeColors = shapeColors,
                    topInsetPx = topInsetPx,
                    effectiveExpandedHeightPx = effectiveExpandedHeightPx,
                    isWide = isWide,
                    extensionPackageId = extensionPackageId,
                    isPlaying = isPlaying,
                    isLoadingDetails = isLoadingDetails,
                    expandedCoverSizePx = expandedCoverSizePx,
                    resolvedColorKey = resolvedColorKey,
                    eyebrowText = eyebrowText,
                    title = title,
                    subtitleText = subtitleText,
                    artists = artists,
                    typographyMetrics = typographyMetrics,
                    isCollapsedVisible = isCollapsedVisible,
                    isExpandedInteractive = isExpandedInteractive,
                    contentColor = contentColor,
                    textBounds = textBounds,
                    collapseFraction = collapseFraction,
                    onBack = onBack,
                    onMore = onMore,
                    onArtistClick = onArtistClick,
                )
            },
        ) { measurables, layoutConstraints ->
            val layoutWidth =
                if (layoutConstraints.hasBoundedWidth) layoutConstraints.maxWidth else layoutConstraints.minWidth
            val progress = collapseFraction()
            val heightOffsetPx = scrollBehavior.state.heightOffset
            val minContentHeightPx = if (isHideOnScroll) 0 else collapsedHeightPx
            val currentContentHeight =
                (effectiveExpandedHeightPx + heightOffsetPx.roundToInt()).coerceAtLeast(minContentHeightPx)
            val layoutHeight =
                (topInsetPx + currentContentHeight).coerceIn(layoutConstraints.minHeight, layoutConstraints.maxHeight)

            val backdropPlaceable = measurables
                .firstOrNull { it.layoutId == "backdrop" }
                ?.measure(Constraints.fixed(layoutWidth, layoutHeight))

            val navRowConstraints = Constraints(
                minWidth = 0,
                maxWidth = innerWidthPx,
                minHeight = 0,
                maxHeight = collapsedHeightPx,
            )
            val navPlaceable = measurables
                .first { it.layoutId == "navigationIcon" }
                .measure(navRowConstraints)
            val actionsPlaceable = measurables
                .first { it.layoutId == "actionIcons" }
                .measure(navRowConstraints)

            val coverGapPx = MediaHeaderCollapsedCoverGap.roundToPx()
            val collapsedCoverX = startInsetPx + navPlaceable.width + 4.dp.roundToPx()
            val collapsedTitleX = collapsedCoverX + collapsedCoverSizePx + coverGapPx
            val collapsedMaxTitleWidth = (
                layoutWidth - endInsetPx - actionsPlaceable.width -
                    collapsedTitleX - 8.dp.roundToPx()
                ).coerceAtLeast(0)

            val moveEase = mediaHeaderMorphEase(progress)
            val currentCoverSizePx = (
                expandedCoverSizePx + (collapsedCoverSizePx - expandedCoverSizePx) * moveEase
                ).roundToInt().coerceAtLeast(1)
            val coverPlaceable = measurables
                .first { it.layoutId == "cover" }
                .measure(Constraints.fixed(currentCoverSizePx, currentCoverSizePx))

            val maxTitleWidth = (
                expandedMaxTitleWidth + (collapsedMaxTitleWidth - expandedMaxTitleWidth) * moveEase
                ).roundToInt().coerceAtLeast(0)

            val leftFadePx = MarqueeLeftFade.roundToPx()
            val tailBufferPx = MarqueeTailBuffer.roundToPx()
            val isExpanded = progress <= 0.0001f
            val isCollapsed = progress >= 0.999f
            val titleFrame = resolveCollapsingTitleFrame(
                title = title,
                singleLineTitleList = typographyMetrics.singleLineTitleList,
                metrics = typographyMetrics,
                expandedTitleMeasure = expandedTitleMeasure,
                titleLineHeightPx = titleLineHeightPx,
                collapsedMaxTitleWidth = collapsedMaxTitleWidth,
                maxTitleWidth = maxTitleWidth,
                isExpanded = isExpanded,
                isCollapsed = isCollapsed,
                trimProgressFraction = progress,
                morphProgress = moveEase,
                leftFadePx = leftFadePx,
                tailBufferPx = tailBufferPx,
                maxWrapLines = 3,
            )

            val currentSubtitleScale = 1f + (typographyMetrics.collapsedSubtitleScale - 1f) * moveEase
            val subtitleOverflowsCollapsed =
                typographyMetrics.collapsedFullSubtitleWidth > collapsedMaxTitleWidth
            val subtitleLeftFadePx = if (isCollapsed && subtitleOverflowsCollapsed) leftFadePx else 0
            typographyMetrics.marqueeMetrics.stageOverflow(
                titleOverflows = titleFrame.titleOverflowsCollapsed,
                subtitleOverflows = subtitleOverflowsCollapsed,
            )

            val titleBoxWidth = maxTitleWidth + titleFrame.titleLeftFadePx
            val titlePlaceable = measurables
                .first { it.layoutId == "title" }
                .measure(Constraints.fixed(titleBoxWidth, titleFrame.currentTitleHeight))

            val eyebrowPlaceable = measurables
                .first { it.layoutId == "eyebrow" }
                .measure(Constraints(minWidth = 0, maxWidth = expandedMaxTitleWidth.coerceAtLeast(0)))

            val subtitleMaxLogicalWidth =
                ((maxTitleWidth + subtitleLeftFadePx) / currentSubtitleScale).roundToInt().coerceAtLeast(0)
            val subtitlePlaceable = measurables
                .firstOrNull { it.layoutId == "subtitle" }
                ?.measure(Constraints(minWidth = 0, maxWidth = subtitleMaxLogicalWidth))

            val expandedCoverX = if (isWide) {
                startInsetPx + wideHorizPadPx
            } else {
                startInsetPx + (innerWidthPx - expandedCoverSizePx) / 2
            }
            val expandedCoverY = topInsetPx + collapsedHeightPx + navBottomGapPx

            val expandedTextX = if (isWide) {
                expandedCoverX + expandedCoverSizePx + wideGapPx
            } else {
                startInsetPx + compactTextHorizPadPx
            }
            val expandedTextTopY = if (isWide) {
                val blockHeight = max(expandedCoverSizePx, expandedTextGroupHeight)
                val bottomAligned = expandedCoverY + blockHeight - expandedTextGroupHeight
                max(expandedCoverY, bottomAligned)
            } else {
                expandedCoverY + expandedCoverSizePx + coverToTextGapPx
            }
            val expandedTitleY = expandedTextTopY + eyebrowHeightPx + eyebrowGapPx
            if (isExpanded || textBounds.rects.isEmpty()) {
                pendingTextBounds.rects = buildMediaHeaderTextRects(
                    containerWidth = layoutWidth.toFloat(),
                    textStartX = expandedTextX.toFloat(),
                    eyebrowTopY = (expandedTitleY - eyebrowGapPx - eyebrowPlaceable.height).toFloat(),
                    eyebrowWidth = eyebrowPlaceable.width.toFloat(),
                    eyebrowHeight = eyebrowPlaceable.height.toFloat(),
                    titleTopY = expandedTitleY.toFloat(),
                    titleMeasure = expandedTitleMeasure,
                    titleLineHeightPx = titleLineHeightPx,
                    subtitleTopY = (expandedTitleY + expandedRenderedTitleHeight + subtitleGapPx).toFloat(),
                    subtitleWidth = (subtitlePlaceable?.width ?: 0).toFloat(),
                    subtitleHeight = (subtitlePlaceable?.height ?: 0).toFloat(),
                    layoutDirection = layoutDirection,
                )
            }

            val collapsedCoverY = topInsetPx + (collapsedHeightPx - collapsedCoverSizePx) / 2
            val collapsedTitleHeight = titleLineHeightPx * typographyMetrics.collapsedTitleScale
            val collapsedSubtitleHeight =
                (subtitlePlaceable?.height ?: 0) * typographyMetrics.collapsedSubtitleScale
            val visualSubtitleHeight = (subtitlePlaceable?.height ?: 0) * currentSubtitleScale
            val collapsedVisualTop =
                topInsetPx + (collapsedHeightPx - (collapsedTitleHeight + collapsedSubtitleHeight)) / 2f

            val coverPosX = (expandedCoverX + (collapsedCoverX - expandedCoverX) * moveEase).roundToInt()
            val coverPosY = (expandedCoverY + (collapsedCoverY - expandedCoverY) * moveEase).roundToInt()
            val titlePosX = (expandedTextX + (collapsedTitleX - expandedTextX) * moveEase).roundToInt()
            val subtitleGapCurrent = (subtitleGapPx * (1f - progress)).roundToInt()
            val titlePosY = computeCollapsingTitleY(
                topInsetPx = topInsetPx,
                bottomInsetPx = 0,
                effectiveExpandedHeightPx = effectiveExpandedHeightPx,
                collapsedHeightPx = collapsedHeightPx,
                collapseRangePx = collapseRangePx,
                expandedTitleY = expandedTitleY,
                expandedRenderedTitleHeight = expandedRenderedTitleHeight,
                expandedSubtitleHeight = subtitlePlaceable?.height ?: 0,
                subtitleGapPx = subtitleGapPx,
                collapsedVisualTop = collapsedVisualTop,
                collapsedTitleHeight = collapsedTitleHeight,
                collapsedSubtitleHeight = collapsedSubtitleHeight,
                currentTitleHeight = titleFrame.currentTitleHeight,
                currentSubtitleGapPx = subtitleGapCurrent,
                visualSubtitleHeight = visualSubtitleHeight,
                hasSubtitle = subtitlePlaceable != null,
                progress = progress,
                titleYCurve = if (isWide) MEDIA_WIDE_TITLE_Y_CURVE else MEDIA_PORTRAIT_TITLE_Y_CURVE,
                clampToVisibleBottom = true,
            )
            val subtitlePosY = titlePosY + titleFrame.currentTitleHeight + subtitleGapCurrent
            val eyebrowPosY = titlePosY - eyebrowGapPx - eyebrowPlaceable.height

            val hideOffsetPx = if (isHideOnScroll) {
                (heightOffsetPx + collapseRangePx)
                    .coerceIn(-collapsedHeightPx.toFloat(), 0f)
                    .roundToInt()
            } else {
                0
            }
            layout(layoutWidth, layoutHeight) {
                backdropPlaceable?.placeRelative(0, 0)
                coverPlaceable.placeRelative(coverPosX, coverPosY + hideOffsetPx)
                eyebrowPlaceable.placeRelative(titlePosX, eyebrowPosY + hideOffsetPx)
                titlePlaceable.placeRelative(
                    x = titlePosX - titleFrame.titleLeftFadePx,
                    y = titlePosY + hideOffsetPx,
                )
                subtitlePlaceable?.placeRelativeWithLayer(
                    x = titlePosX - subtitleLeftFadePx,
                    y = subtitlePosY + hideOffsetPx,
                ) {
                    scaleX = currentSubtitleScale
                    scaleY = currentSubtitleScale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
                navPlaceable.placeRelative(
                    x = startInsetPx,
                    y = topInsetPx + (collapsedHeightPx - navPlaceable.height) / 2 + hideOffsetPx,
                )
                actionsPlaceable.placeRelative(
                    x = layoutWidth - endInsetPx - actionsPlaceable.width,
                    y = topInsetPx + (collapsedHeightPx - actionsPlaceable.height) / 2 + hideOffsetPx,
                )
            }
        }
    }
}

@Composable
private fun MediaCollapsingHeaderSlots(
    item: MediaItem,
    mediaSeed: Int,
    shapeColors: List<Color>,
    topInsetPx: Int,
    effectiveExpandedHeightPx: Int,
    isWide: Boolean,
    extensionPackageId: String?,
    isPlaying: Boolean,
    isLoadingDetails: Boolean,
    expandedCoverSizePx: Int,
    resolvedColorKey: Any?,
    eyebrowText: String,
    title: String,
    subtitleText: String?,
    artists: List<Artist>,
    typographyMetrics: ScaledTopAppBarTypographyMetrics,
    isCollapsedVisible: Boolean,
    isExpandedInteractive: Boolean,
    contentColor: Color,
    textBounds: HeaderTextBounds,
    collapseFraction: () -> Float,
    onBack: () -> Unit,
    onMore: () -> Unit,
    onArtistClick: (Artist) -> Unit,
) {
    HeaderShapesBackdrop(
        seed = mediaSeed,
        colors = shapeColors,
        expandedHeightPx = (topInsetPx + effectiveExpandedHeightPx).toFloat(),
        collapseFraction = collapseFraction,
        layout = if (isWide) {
            HeaderBackdropLayout.MediaWide
        } else {
            HeaderBackdropLayout.MediaPortrait
        },
        textBoundsPx = { textBounds.rects },
        modifier = Modifier.layoutId("backdrop"),
    )

    Box(
        modifier = Modifier
            .layoutId("navigationIcon")
            .padding(start = MediaHeaderNavEdgePadding),
    ) {
        EchoTopBarBackButton(
            visible = true,
            iconRes = Res.drawable.ic_back,
            contentDescription = "Back",
            onClick = onBack,
        )
    }

    MediaHeaderMorphingCover(
        item = item,
        extensionPackageId = extensionPackageId,
        isPlaying = isPlaying,
        isLoadingDetails = isLoadingDetails,
        expandedSizePx = expandedCoverSizePx,
        extractColorKey = resolvedColorKey,
        collapseFraction = collapseFraction,
        modifier = Modifier.layoutId("cover"),
    )

    MediaHeaderEyebrow(
        label = eyebrowText,
        isExplicit = item.isExplicit,
        collapseFraction = collapseFraction,
        modifier = Modifier.layoutId("eyebrow"),
    )

    ScaledTopAppBarTitle(
        title = title,
        titleX = typographyMetrics.titleX,
        titleBaseline = typographyMetrics.titleBaseline,
        titleLines = typographyMetrics.titleLines,
        marqueeMetrics = typographyMetrics.marqueeMetrics,
        isCollapsedVisible = isCollapsedVisible,
        color = contentColor,
        expandedTitleStyle = typographyMetrics.expandedTitleStyle,
        collapsedTitleWeight = typographyMetrics.collapsedTitleWeight,
        collapsedTitleScale = typographyMetrics.collapsedTitleScale,
        collapseFraction = collapseFraction,
        morphProgress = { mediaHeaderMorphEase(collapseFraction()) },
    )

    if (subtitleText != null) {
        MediaHeaderSubtitle(
            text = subtitleText,
            artists = artists,
            extensionPackageId = extensionPackageId,
            style = typographyMetrics.expandedSubtitleStyle,
            collapsedSubtitleScale = typographyMetrics.collapsedSubtitleScale,
            isCollapsedVisible = isCollapsedVisible,
            isInteractive = isExpandedInteractive,
            collapseFraction = collapseFraction,
            marqueeMetrics = typographyMetrics.marqueeMetrics,
            onArtistClick = onArtistClick,
        )
    }

    Box(
        modifier = Modifier
            .layoutId("actionIcons")
            .padding(end = MediaHeaderNavEdgePadding),
    ) {
        IconButton(
            onClick = onMore,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_more_horiz),
                contentDescription = "More options",
            )
        }
    }
}

private class MorphingCoverRoundedShape(
    private val expandedRadius: Dp,
    private val collapsedRadius: Dp,
    private val collapseFraction: () -> Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val progress = collapseFraction().coerceIn(0f, 1f)
        val radiusPx = with(density) {
            lerp(expandedRadius.toPx(), collapsedRadius.toPx(), progress)
        }.coerceIn(0f, size.minDimension / 2f)
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                cornerRadius = CornerRadius(radiusPx, radiusPx),
            ),
        )
    }
}

private fun Modifier.morphingGrayCoverOutline(
    expandedRadius: Dp,
    collapsedRadius: Dp,
    collapseFraction: () -> Float,
    outlineColor: Color = Color.Gray,
    outlineWidth: Dp = MediaCoverOutlineWidth,
): Modifier {
    val resolvedColor = outlineColor.copy(alpha = 0.5f)
    return drawWithContent {
        drawContent()
        val strokePx = outlineWidth.toPx().coerceAtLeast(0f)
        if (strokePx <= 0f) return@drawWithContent
        val halfStroke = strokePx / 2f
        val progress = collapseFraction().coerceIn(0f, 1f)
        val radiusPx = (lerp(expandedRadius.toPx(), collapsedRadius.toPx(), progress) - halfStroke)
            .coerceAtLeast(0f)
        drawRoundRect(
            color = resolvedColor,
            topLeft = Offset(halfStroke, halfStroke),
            size = Size(
                (size.width - strokePx).coerceAtLeast(0f),
                (size.height - strokePx).coerceAtLeast(0f),
            ),
            cornerRadius = CornerRadius(radiusPx, radiusPx),
            style = Stroke(width = strokePx),
        )
    }
}

@Composable
private fun MediaHeaderMorphingCover(
    item: MediaItem,
    extensionPackageId: String?,
    isPlaying: Boolean,
    isLoadingDetails: Boolean,
    expandedSizePx: Int,
    extractColorKey: Any?,
    collapseFraction: () -> Float,
    modifier: Modifier = Modifier,
) {
    val isArtist = item is Artist
    val coverShape = remember(isArtist, collapseFraction) {
        if (isArtist) {
            CircleShape
        } else {
            MorphingCoverRoundedShape(
                expandedRadius = MediaCoverCornerRadius,
                collapsedRadius = SmallMediaCoverCornerRadius,
                collapseFraction = collapseFraction,
            )
        }
    }
    val outlineModifier = remember(isArtist, collapseFraction) {
        if (isArtist) {
            Modifier.circleCoverOutline(Color.Gray, MediaCoverOutlineWidth)
        } else {
            Modifier.morphingGrayCoverOutline(
                expandedRadius = MediaCoverCornerRadius,
                collapsedRadius = SmallMediaCoverCornerRadius,
                collapseFraction = collapseFraction,
            )
        }
    }
    val showCompactPlayingOverlay by remember(collapseFraction) {
        derivedStateOf { ((collapseFraction() - 0.55f) / 0.45f).coerceIn(0f, 1f) > 0.01f }
    }
    val showExpandedPlayingBadge by remember(collapseFraction) {
        derivedStateOf { (1f - collapseFraction() * 2.2f).coerceIn(0f, 1f) > 0.01f }
    }

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(coverShape)
                .then(outlineModifier),
        ) {
            // Keep the image measured at expandedSizePx so Landscapist never re-requests on scroll frames.
            Layout(
                modifier = Modifier.fillMaxSize(),
                content = {
                    EchoImageSource(
                        source = item.cover,
                        contentDescription = item.title,
                        modifier = Modifier.fillMaxSize(),
                        extensionPackageId = extensionPackageId,
                        contentScale = if (isArtist) ContentScale.Crop else ContentScale.Fit,
                        fallbackIcon = mediaTypeIcon(item),
                        extractColorKey = extractColorKey,
                        extractTopFraction = null,
                    )
                },
            ) { measurables, constraints ->
                val fixedSide = expandedSizePx.coerceAtLeast(1)
                val child = measurables.first().measure(Constraints.fixed(fixedSide, fixedSide))
                val outW = constraints.maxWidth.coerceAtLeast(1)
                val outH = constraints.maxHeight.coerceAtLeast(1)
                val sx = outW.toFloat() / fixedSide.toFloat()
                val sy = outH.toFloat() / fixedSide.toFloat()
                layout(outW, outH) {
                    child.placeRelativeWithLayer(0, 0) {
                        scaleX = sx
                        scaleY = sy
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                }
            }
            if (isPlaying && !isLoadingDetails && showCompactPlayingOverlay) {
                PlayingBarsCoverOverlay(
                    animating = true,
                    modifier = Modifier.graphicsLayer {
                        alpha = ((collapseFraction() - 0.55f) / 0.45f).coerceIn(0f, 1f)
                    },
                )
            }
            MediaHeaderCoverLoadingOverlay(
                visible = isLoadingDetails,
                collapseFraction = collapseFraction,
            )
        }
        if (isPlaying && !isLoadingDetails && showExpandedPlayingBadge) {
            PlayingBarsBadge(
                animating = true,
                badgeSize = 32.dp,
                barWidth = 3.5.dp,
                barSpacing = 2.5.dp,
                minHeight = 9.dp,
                maxHeight = 17.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(if (isArtist) 4.dp else 8.dp)
                    .graphicsLayer {
                        alpha = (1f - collapseFraction() * 2.2f).coerceIn(0f, 1f)
                    },
            )
        }
    }
}

@Composable
private fun MediaHeaderCoverLoadingOverlay(
    visible: Boolean,
    collapseFraction: () -> Float,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(motionScheme.fastEffectsSpec()),
        exit = fadeOut(motionScheme.fastEffectsSpec()),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            LoadingIndicator(
                color = Color.White,
                modifier = Modifier
                    .size(44.dp)
                    .graphicsLayer {
                        val scale = lerp(1f, 0.5f, collapseFraction().coerceIn(0f, 1f))
                        scaleX = scale
                        scaleY = scale
                    },
            )
        }
    }
}

@Composable
private fun MediaHeaderEyebrow(
    label: String,
    isExplicit: Boolean,
    collapseFraction: () -> Float,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.graphicsLayer {
            alpha = (1f - collapseFraction() * 2.4f).coerceIn(0f, 1f)
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            style = typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            color = colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (isExplicit) {
            Icon(
                painter = painterResource(Res.drawable.ic_explicit),
                contentDescription = "Explicit",
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun MediaHeaderSubtitle(
    text: String,
    artists: List<Artist>,
    extensionPackageId: String?,
    style: TextStyle,
    collapsedSubtitleScale: Float,
    isCollapsedVisible: Boolean,
    isInteractive: Boolean,
    collapseFraction: () -> Float,
    marqueeMetrics: ScaledTopAppBarMarqueeMetrics,
    onArtistClick: (Artist) -> Unit,
) {
    val subtitleLeftFade = MarqueeLeftFade / collapsedSubtitleScale
    val subtitleRightFade = MarqueeRightFade / collapsedSubtitleScale
    Box(modifier = Modifier.layoutId("subtitle")) {
        if (isCollapsedVisible) {
            ScaledTopAppBarCollapsedSubtitle(
                subtitle = text,
                style = style,
                color = colorScheme.onSurfaceVariant,
                subtitleLeftFade = subtitleLeftFade,
                subtitleRightFade = subtitleRightFade,
                marqueeMetrics = marqueeMetrics,
            )
        } else if (artists.isNotEmpty() && isInteractive) {
            MediaHeaderArtistsSubtitle(
                artists = artists,
                extensionPackageId = extensionPackageId,
                style = style,
                collapseFraction = collapseFraction,
                onArtistClick = onArtistClick,
            )
        } else {
            Text(
                text = text,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = style,
                color = colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MediaHeaderArtistsSubtitle(
    artists: List<Artist>,
    extensionPackageId: String?,
    style: TextStyle,
    collapseFraction: () -> Float,
    onArtistClick: (Artist) -> Unit,
) {
    val primaryArtist = artists.firstOrNull()
    val linkColor = colorScheme.onSurface
    val currentOnArtistClick by rememberUpdatedState(onArtistClick)
    val annotated = remember(artists, linkColor) {
        buildAnnotatedString {
            artists.forEachIndexed { idx, artist ->
                if (idx > 0) append(", ")
                val link = LinkAnnotation.Clickable(
                    tag = "header-artist:${artist.id}:$idx",
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = linkColor,
                            fontWeight = FontWeight.Medium,
                        ),
                    ),
                    linkInteractionListener = { currentOnArtistClick(artist) },
                )
                withLink(link) {
                    append(artist.name)
                }
            }
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (primaryArtist?.cover != null) {
            EchoImageSource(
                source = primaryArtist.cover,
                contentDescription = primaryArtist.name,
                extensionPackageId = extensionPackageId,
                fallbackIcon = Res.drawable.ic_artist,
                modifier = Modifier
                    .graphicsLayer { alpha = (1f - collapseFraction() * 2.5f).coerceIn(0f, 1f) }
                    .size(20.dp)
                    .clip(CircleShape)
                    .circleCoverOutline(Color.Gray, MediaCoverOutlineWidth),
            )
        }
        Text(
            text = annotated,
            style = style,
            color = colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun mediaItemArtists(item: MediaItem): List<Artist> = when (item) {
    is Track -> item.artists
    is MediaList -> item.artists
    is Artist -> emptyList()
}

private fun buildHeaderSubtitleText(item: MediaItem, followerCount: Long?): String? = when (item) {
    is Track -> item.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }
        ?: item.album?.title?.takeIf { it.isNotBlank() }
        ?: item.subtitle?.takeIf { it.isNotBlank() }
    is MediaList -> item.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }
        ?: item.subtitle?.takeIf { it.isNotBlank() }
        ?: item.trackCount?.let { "$it ${trackCountUnitLabel(item, it)}" }
    is Artist -> when {
        followerCount != null -> formatFollowerCountLabel(followerCount)
        else -> item.subtitle?.takeIf { it.isNotBlank() }
    }
}

private fun buildMediaHeaderTextRects(
    containerWidth: Float,
    textStartX: Float,
    eyebrowTopY: Float,
    eyebrowWidth: Float,
    eyebrowHeight: Float,
    titleTopY: Float,
    titleMeasure: TextLayoutResult,
    titleLineHeightPx: Float,
    subtitleTopY: Float,
    subtitleWidth: Float,
    subtitleHeight: Float,
    layoutDirection: LayoutDirection,
): List<Rect> = buildList {
    addDirectedTextRect(
        containerWidth = containerWidth,
        startX = textStartX,
        top = eyebrowTopY,
        width = eyebrowWidth,
        height = eyebrowHeight,
        layoutDirection = layoutDirection,
    )
    addTitleMeasureRects(
        containerWidth = containerWidth,
        titleStartX = textStartX,
        titleTopY = titleTopY,
        titleMeasure = titleMeasure,
        titleLineHeightPx = titleLineHeightPx,
        layoutDirection = layoutDirection,
    )
    addDirectedTextRect(
        containerWidth = containerWidth,
        startX = textStartX,
        top = subtitleTopY,
        width = subtitleWidth,
        height = subtitleHeight,
        layoutDirection = layoutDirection,
    )
}

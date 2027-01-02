package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.player.artwork.categoryCardPalette
import dev.brahmkshatriya.echo.app.ui.player.artwork.grayCoverOutline
import dev.brahmkshatriya.echo.app.ui.player.artwork.seededCategorySeed
import dev.brahmkshatriya.echo.app.ui.player.artwork.toCoverStackSeed
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.CardColor
import dev.brahmkshatriya.echo.models.CategoryImage
import dev.brahmkshatriya.echo.models.CategoryStyle
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.MediaCardStyle
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Track
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_chevron_backward
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_more_horiz
import echo.client.generated.resources.ic_play_arrow
import echo.client.generated.resources.ic_shuffle
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

private val CarouselCoverSize = 120.dp
private val TileCarouselSize = 100.dp
private val PortraitCarouselWidth = 152.dp
private val WideCarouselWidth = 272.dp
private val RichCarouselWidth = 312.dp
private val SmallCoverSize = 48.dp
private val CategoryTileHeight = 56.dp
private val CategoryChipHeight = 36.dp
private val CategoryHorizontalCardWidth = 172.dp
private val CategoryStartArtworkSize = 44.dp
private val CategoryAngledArtworkSize = 44.dp
private val ThreeTracksMinColumnWidth = 264.dp
private val ThreeTracksMaxColumnWidth = 340.dp
private val FeedItemClipShape = RoundedCornerShape(12.dp)
private const val MEDIA_TITLE_INLINE_ICON_ID = "media-title-inline-icon"
private const val HORIZONTAL_CHEVRON_SCROLL_DURATION_MS = 300
private val CarouselHeightAnimationSpec: AnimationSpec<Float> = spring(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

@Immutable
internal data class WideTrackRowColumns(
    val showAlbum: Boolean = false,
    val showPlays: Boolean = false,
    val showDuration: Boolean = false,
) {
    val hasAny: Boolean get() = showAlbum || showPlays || showDuration
}

private data class ThreeTracksCarouselMetrics(
    val columnWidth: Dp,
    val endPadding: Dp,
    val visibleFullColumns: Int,
)

private data class TileCarouselMetrics(
    val tileSize: Dp,
    val visibleColumns: Int,
)

@Composable
internal fun MediaItemTitleText(
    item: MediaItem,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    prefix: String? = null,
    maxLines: Int = 2,
    textAlign: TextAlign = TextAlign.Start,
    iconAtStart: Boolean = false,
) {
    val iconRes = mediaTitleInlineIcon(item)
    val displayTitle = if (prefix != null) "$prefix${item.title}" else item.title
    if (iconRes == null) {
        Text(
            text = displayTitle,
            style = style,
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign,
            modifier = modifier,
        )
        return
    }
    if (iconAtStart) {
        MediaItemInlineStartTitle(
            displayTitle = displayTitle,
            iconRes = iconRes,
            style = style,
            color = color,
            maxLines = maxLines,
            textAlign = textAlign,
            modifier = modifier,
        )
        return
    }
    val density = LocalDensity.current
    val lineHeightDp = with(density) {
        if (style.lineHeight.isSp) style.lineHeight.toDp() else 20.dp
    }
    val iconSizeDp = with(density) {
        if (style.fontSize.isSp) (style.fontSize.value * 1.05f).sp.toDp() else 15.dp
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = displayTitle,
            style = style,
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier.height(lineHeightDp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = color.copy(alpha = 0.78f),
                modifier = Modifier.size(iconSizeDp),
            )
        }
    }
}

@Composable
private fun MediaItemInlineStartTitle(
    displayTitle: String,
    iconRes: DrawableResource,
    style: TextStyle,
    color: Color,
    maxLines: Int,
    textAlign: TextAlign,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val fontSizeSp = if (style.fontSize.isSp) style.fontSize.value else 16f
    val iconSizeSp = (fontSizeSp * 1.05f).sp
    val placeholderWidthSp = (iconSizeSp.value + 5f).sp
    val iconSizeDp = with(density) { iconSizeSp.toDp() }
    val annotated = remember(displayTitle) {
        buildAnnotatedString {
            appendInlineContent(MEDIA_TITLE_INLINE_ICON_ID, "\uFFFD")
            append('\u2060')
            append(displayTitle)
        }
    }
    val inlineContent = remember(iconRes, color, iconSizeSp, placeholderWidthSp, iconSizeDp) {
        val placeholder = Placeholder(
            width = placeholderWidthSp,
            height = iconSizeSp,
            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
        )
        mapOf(
            MEDIA_TITLE_INLINE_ICON_ID to InlineTextContent(placeholder) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = color.copy(alpha = 0.78f),
                        modifier = Modifier.size(iconSizeDp),
                    )
                }
            },
        )
    }
    Text(
        text = annotated,
        inlineContent = inlineContent,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        modifier = modifier,
    )
}

@Composable
internal fun ShelfHeaderRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onShuffle: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    onMoreLongClick: (() -> Unit)? = null,
    topPadding: Dp = 12.dp,
) {
    if (title.isBlank() && subtitle.isNullOrBlank() && onShuffle == null && onMore == null) return
    val haptic = LocalHapticFeedback.current
    val hasActions = onShuffle != null || onMore != null
    val hasSubtitle = !subtitle.isNullOrBlank()
    val resolvedTopPadding = if (hasActions && !hasSubtitle) {
        (topPadding - 4.dp).coerceAtLeast(0.dp)
    } else {
        topPadding
    }
    val resolvedBottomPadding = if (hasActions && !hasSubtitle) 0.dp else 4.dp
    val endPadding = when {
        onMore != null -> 8.dp
        onShuffle != null -> 12.dp
        else -> 16.dp
    }
    val headerClickModifier = if (onMore != null || onMoreLongClick != null) {
        Modifier.combinedClickable(
            onClick = { onMore?.invoke() },
            onLongClick = onMoreLongClick?.let { handler ->
                {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    handler()
                }
            },
        )
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(headerClickModifier)
            .padding(
                start = 16.dp,
                end = endPadding,
                top = resolvedTopPadding,
                bottom = resolvedBottomPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (title.isNotBlank()) {
                Text(
                    text = title,
                    style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasSubtitle) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (hasActions) {
            ShelfHeaderActions(
                title = title,
                onShuffle = onShuffle,
                onMore = onMore,
            )
        }
    }
}

@Composable
private fun ShelfHeaderActions(
    title: String,
    onShuffle: (() -> Unit)?,
    onMore: (() -> Unit)?,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onShuffle != null) {
                FilledTonalIconButton(
                    onClick = onShuffle,
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_shuffle),
                        contentDescription = "Shuffle $title",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (onMore != null) {
                IconButton(
                    onClick = onMore,
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_chevron_right),
                        contentDescription = "More $title",
                    )
                }
            }
        }
    }
}

@Composable
internal fun MediaCarouselCard(
    item: MediaItem,
    extensionPackageId: String?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = CarouselCoverSize,
    alignWithListStack: Boolean = true,
) {
    val haptic = LocalHapticFeedback.current
    val isArtist = item is Artist
    val topAlignmentPad = if (alignWithListStack && item !is MediaList) 4.dp else 0.dp
    Column(
        modifier = modifier
            .width(width)
            .clip(FeedItemClipShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            )
            .padding(4.dp),
        horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        val podcastProgress = remember(item) { podcastInlineProgress(item) }
        MediaCover(
            item = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            showListStack = true,
            showPlayedProgress = podcastProgress == null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topAlignmentPad),
        )
        Spacer(Modifier.height(8.dp))
        MediaItemTitleText(
            item = item,
            style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = colorScheme.onSurface,
            maxLines = 2,
            textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
        val subtitle = remember(item) { formatMediaSubtitle(item) }
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (podcastProgress != null) {
            Spacer(Modifier.height(6.dp))
            PodcastProgressBarRow(
                progress = podcastProgress.first,
                label = podcastProgress.second,
                compact = true,
            )
        }
    }
}

@Composable
internal fun MediaFeedGridCard(
    item: MediaItem,
    extensionPackageId: String?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleContext: LocalTransformSubtitleContext? = null,
) {
    val haptic = LocalHapticFeedback.current
    val isArtist = item is Artist
    val topAlignmentPad = if (item is MediaList) 0.dp else 4.dp
    val subtitle = remember(item, subtitleContext) {
        formatMediaSubtitle(item, subtitleContext = subtitleContext)
    }
    val podcastProgress = remember(item) { podcastInlineProgress(item) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(FeedItemClipShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMoreClick()
                },
            )
            .padding(4.dp),
        horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        MediaCover(
            item = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            showListStack = true,
            showPlayedProgress = podcastProgress == null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topAlignmentPad),
        )
        Spacer(Modifier.height(8.dp))
        if (isArtist) {
            Text(
                text = item.title,
                style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (isPlaying) colorScheme.primary else colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    MediaItemTitleText(
                        item = item,
                        style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (isPlaying) colorScheme.primary else colorScheme.onSurface,
                        maxLines = 2,
                        iconAtStart = true,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (podcastProgress != null) {
                        Spacer(Modifier.height(4.dp))
                        PodcastProgressBarRow(
                            progress = podcastProgress.first,
                            label = podcastProgress.second,
                            compact = true,
                        )
                    }
                }
                IconButton(
                    onClick = onMoreClick,
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_more_horiz),
                        contentDescription = "More options for ${item.title}",
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun MediaRowItem(
    item: MediaItem,
    extensionPackageId: String?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    onInlinePlayClick: (() -> Unit)? = null,
    horizontalPadding: Dp = 12.dp,
    clipRounded: Boolean = false,
    singleLine: Boolean = false,
    wideTrackColumns: WideTrackRowColumns? = null,
    subtitleContext: LocalTransformSubtitleContext? = null,
) {
    val haptic = LocalHapticFeedback.current
    val activeWideColumns = wideTrackColumns?.takeIf { it.hasAny }
    val omitDurationInSubtitle = activeWideColumns?.showDuration == true && item is Track
    val omitAlbumInSubtitle = activeWideColumns?.showAlbum == true && item is Track
    val baseModifier = if (clipRounded) {
        modifier.fillMaxWidth().clip(FeedItemClipShape)
    } else {
        modifier.fillMaxWidth()
    }
    val startPadding = if (number != null) {
        (horizontalPadding - 4.dp).coerceAtLeast(6.dp)
    } else {
        horizontalPadding
    }
    Row(
        modifier = baseModifier
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMoreClick()
                },
            )
            .padding(
                start = startPadding,
                end = (horizontalPadding - 8.dp).coerceAtLeast(4.dp),
                top = 8.dp,
                bottom = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) {
            Text(
                text = number.toString(),
                style = typography.bodyMedium.copy(
                    fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
                color = if (isPlaying) colorScheme.primary else colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.widthIn(min = 24.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        val podcastProgress = remember(item, singleLine) {
            if (singleLine) null else podcastInlineProgress(item)
        }
        MediaCover(
            item = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            showListStack = item is MediaList,
            showPlayedProgress = podcastProgress == null,
            compact = true,
            cornerRadius = SmallMediaCoverCornerRadius,
            modifier = Modifier.width(SmallCoverSize),
        )
        Spacer(Modifier.width(12.dp))
        val textMaxLines = if (singleLine) 1 else 2
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            MediaItemTitleText(
                item = item,
                style = typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = if (isPlaying) colorScheme.primary else colorScheme.onSurface,
                maxLines = textMaxLines,
                iconAtStart = true,
            )
            val omitProgressInSubtitle = omitDurationInSubtitle || podcastProgress != null
            val subtitle = remember(item, omitProgressInSubtitle, omitDurationInSubtitle, omitAlbumInSubtitle, subtitleContext) {
                formatMediaSubtitle(
                    item = item,
                    omitDuration = omitProgressInSubtitle,
                    omitSortDuration = omitDurationInSubtitle,
                    omitAlbum = omitAlbumInSubtitle,
                    subtitleContext = subtitleContext,
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = textMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (podcastProgress != null) {
                Spacer(Modifier.height(2.dp))
                PodcastProgressBarRow(
                    progress = podcastProgress.first,
                    label = podcastProgress.second,
                    compact = false,
                )
            }
        }
        if (activeWideColumns != null) {
            WideTrackMetadataCells(item = item, columns = activeWideColumns)
        }
        Spacer(Modifier.width(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onInlinePlayClick != null) {
                IconButton(
                    onClick = onInlinePlayClick,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_play_arrow),
                        contentDescription = "Play ${item.title}",
                    )
                }
            }
            IconButton(
                onClick = onMoreClick,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_more_horiz),
                    contentDescription = "More options for ${item.title}",
                    tint = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RowScope.WideTrackMetadataCells(
    item: MediaItem,
    columns: WideTrackRowColumns,
) {
    val track = item as? Track
    if (columns.showAlbum) {
        Text(
            text = track?.album?.title.orEmpty(),
            style = typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(0.55f)
                .padding(start = 16.dp),
        )
    }
    if (columns.showPlays) {
        val playsLabel = remember(track?.plays) {
            track?.plays?.takeIf { it > 0L }?.let(::formatCompactCount).orEmpty()
        }
        Text(
            text = playsLabel,
            style = typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .padding(start = 16.dp)
                .widthIn(min = 52.dp),
        )
    }
    if (columns.showDuration) {
        val durationLabel = remember(track?.durationMs, track?.playedDurationMs, track?.type) {
            track?.let(::formatTrackProgressSummary)
                ?: track?.durationMs?.let(::formatDurationMs)
                ?: ""
        }
        Text(
            text = durationLabel,
            style = typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .padding(start = 16.dp)
                .widthIn(min = 44.dp),
        )
    }
}

@Composable
internal fun MediaGridTile(
    item: MediaItem,
    extensionPackageId: String?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(FeedItemClipShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            )
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MediaCover(
            item = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            showListStack = item is MediaList,
            compact = true,
            cornerRadius = SmallMediaCoverCornerRadius,
            modifier = Modifier.width(SmallCoverSize),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            MediaItemTitleText(
                item = item,
                prefix = number?.let { "$it. " },
                style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (isPlaying) colorScheme.primary else colorScheme.onSurface,
                maxLines = 2,
                iconAtStart = true,
            )
            val subtitle = remember(item) { formatMediaSubtitle(item) }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun podcastInlineProgress(item: MediaItem): Pair<Float, String>? {
    val track = item as? Track ?: return null
    val isResumableLongForm = track.type == Track.Type.Podcast ||
        track.type == Track.Type.Movie ||
        track.type == Track.Type.Episode
    if (!isResumableLongForm) return null
    val fraction = trackPlayedProgressFraction(track) ?: return null
    val label = formatTrackProgressSummary(track) ?: return null
    return fraction to label
}

@Composable
private fun PodcastProgressBarRow(
    progress: Float,
    label: String,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(4.dp)
                .clip(CircleShape)
                .background(colorScheme.surfaceContainerHighest),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .background(colorScheme.primary),
            )
        }
        if (!compact) {
            Text(
                text = label,
                style = typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun CategoryCard(
    category: FeedItem.Category,
    extensionPackageId: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: CategoryStyle = CategoryStyle.Auto,
    onLongClick: (() -> Unit)? = null,
) {
    val resolvedStyle = if (style == CategoryStyle.Auto) {
        resolveCategoryStyle(category = category)
    } else {
        style
    }
    when (resolvedStyle) {
        CategoryStyle.Chip -> CategoryChipCard(
            category = category,
            extensionPackageId = extensionPackageId,
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier,
        )
        CategoryStyle.Poster -> CategoryPosterCard(
            category = category,
            extensionPackageId = extensionPackageId,
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier,
        )
        CategoryStyle.Card,
        CategoryStyle.Tile,
        CategoryStyle.Auto,
        -> CategorySurfaceCard(
            category = category,
            isFullColorCard = resolvedStyle == CategoryStyle.Card,
            extensionPackageId = extensionPackageId,
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier,
        )
    }
}

@Composable
private fun CategoryChipCard(
    category: FeedItem.Category,
    extensionPackageId: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val surfaceColor = LocalSurfaceColor.current
    val isDark = surfaceColor.luminance() < 0.5f
    val colorMode = category.backgroundColor
    val [extractKey, extractedSeed] = if (category.image != null && colorMode is CardColor.Auto) {
        rememberExtractedCoverSeed(category.image?.source, extensionPackageId, topFraction = null)
    } else {
        null to null
    }
    val resolvedSeed = remember(category.id, category.title, colorMode, extractedSeed) {
        when (colorMode) {
            CardColor.None -> null
            CardColor.Auto -> extractedSeed ?: seededCategorySeed("${category.id}:${category.title}".hashCode())
            is CardColor.Custom -> parseHexColorOrNull(colorMode.hex)?.toCoverStackSeed()
        }
    }
    val palette = remember(resolvedSeed, isDark) { resolvedSeed?.categoryCardPalette(isDark) }
    val chipShape = RoundedCornerShape(10.dp)
    val clickModifier = if (category.feed != null || onLongClick != null) {
        Modifier.combinedClickable(
            onClick = { if (category.feed != null) onClick() },
            onLongClick = onLongClick?.let { handler ->
                {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    handler()
                }
            },
        )
    } else {
        Modifier
    }
    Surface(
        modifier = modifier
            .height(CategoryChipHeight)
            .clip(chipShape)
            .then(clickModifier),
        shape = chipShape,
        color = palette?.containerColor ?: colorScheme.surfaceContainerHigh,
        contentColor = palette?.contentColor ?: colorScheme.onSurface,
        border = if (palette == null) BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.45f)) else null,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val imgSource = category.image?.source
            if (imgSource != null) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape),
                ) {
                    EchoImageSource(
                        source = imgSource,
                        contentDescription = category.title,
                        modifier = Modifier.fillMaxSize(),
                        extensionPackageId = extensionPackageId,
                        contentScale = ContentScale.Crop,
                        extractColorKey = extractKey,
                        extractTopFraction = null,
                    )
                }
            }
            Text(
                text = category.title,
                style = typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CategoryPosterCard(
    category: FeedItem.Category,
    extensionPackageId: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val imageSource = category.image?.source
    val [extractKey, scrim] = rememberCoverOverlayScrim(imageSource, extensionPackageId)
    val clickModifier = if (category.feed != null || onLongClick != null) {
        Modifier.combinedClickable(
            onClick = { if (category.feed != null) onClick() },
            onLongClick = onLongClick?.let { handler ->
                {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    handler()
                }
            },
        )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .aspectRatio(16f / 10f)
            .clip(MediaCoverShape)
            .grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, MediaCoverCornerRadius)
            .then(clickModifier),
    ) {
        if (imageSource != null) {
            EchoImageSource(
                source = imageSource,
                contentDescription = category.title,
                modifier = Modifier.fillMaxSize(),
                extensionPackageId = extensionPackageId,
                contentScale = ContentScale.Crop,
                extractColorKey = extractKey,
                extractTopFraction = null,
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrim.scrimColor),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.68f)
                .background(coverBottomScrimBrush(scrim.scrimColor)),
        )
        CategoryCardTextColumn(
            category = category,
            contentColor = scrim.contentColor,
            subtitleColor = scrim.secondaryContentColor,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun CategorySurfaceCard(
    category: FeedItem.Category,
    isFullColorCard: Boolean,
    extensionPackageId: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val imageSource = category.image?.source
    val colorMode = category.backgroundColor
    val isAccentStripeTile = !isFullColorCard && imageSource == null && colorMode != CardColor.None
    val [extractKey, extractedSeed] = if (imageSource != null && colorMode is CardColor.Auto) {
        rememberExtractedCoverSeed(
            source = imageSource,
            extensionPackageId = extensionPackageId,
            topFraction = null,
        )
    } else {
        null to null
    }
    val resolvedSeed = remember(category.id, category.title, colorMode, extractedSeed) {
        when (colorMode) {
            CardColor.None -> null
            CardColor.Auto -> extractedSeed
                ?: seededCategorySeed("${category.id}:${category.title}".hashCode())
            is CardColor.Custom -> parseHexColorOrNull(colorMode.hex)?.toCoverStackSeed()
        }
    }
    val surfaceColor = LocalSurfaceColor.current
    val isDark = surfaceColor.luminance() < 0.5f
    val targetPalette = remember(resolvedSeed, isDark) {
        resolvedSeed?.categoryCardPalette(isDark)
    }
    val useFullTint = !isAccentStripeTile && targetPalette != null
    val targetContainerColor = if (useFullTint) targetPalette.containerColor else colorScheme.surfaceContainerHigh
    val targetContentColor = if (useFullTint) targetPalette.contentColor else colorScheme.onSurface
    val animateColor = remember(extractKey) { extractKey != null && extractedSeed == null }
    val containerColor: Color
    val contentColor: Color
    if (animateColor) {
        val effectsSpec = motionScheme.defaultEffectsSpec<Color>()
        containerColor = animateColorAsState(
            targetValue = targetContainerColor,
            animationSpec = effectsSpec,
            label = "CategoryContainerColor",
        ).value
        contentColor = animateColorAsState(
            targetValue = targetContentColor,
            animationSpec = effectsSpec,
            label = "CategoryContentColor",
        ).value
    } else {
        containerColor = targetContainerColor
        contentColor = targetContentColor
    }
    val subtitleColor = if (useFullTint) {
        contentColor.copy(alpha = 0.82f)
    } else {
        colorScheme.onSurfaceVariant
    }
    val cardShape = MediaCoverShape
    val clickModifier = if (category.feed != null || onLongClick != null) {
        Modifier.combinedClickable(
            onClick = { if (category.feed != null) onClick() },
            onLongClick = onLongClick?.let { handler ->
                {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    handler()
                }
            },
        )
    } else {
        Modifier
    }

    val cardHeight = with(LocalDensity.current) {
        maxOf(CategoryTileHeight, CategoryTileHeight.value.sp.toDp())
    }
    Surface(
        modifier = modifier
            .height(cardHeight)
            .clip(cardShape)
            .then(clickModifier),
        shape = cardShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        CategoryCardContent(
            category = category,
            contentColor = contentColor,
            subtitleColor = subtitleColor,
            showOutline = useFullTint,
            accentStripeColor = if (isAccentStripeTile) targetPalette?.containerColor else null,
            cardShape = cardShape,
            extensionPackageId = extensionPackageId,
            extractKey = extractKey,
        )
    }
}

@Composable
private fun CategoryCardContent(
    category: FeedItem.Category,
    contentColor: Color,
    subtitleColor: Color,
    showOutline: Boolean,
    accentStripeColor: Color?,
    cardShape: RoundedCornerShape,
    extensionPackageId: String?,
    extractKey: Any?,
) {
    val outlineModifier = if (showOutline) {
        Modifier.grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, MediaCoverCornerRadius)
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(outlineModifier),
    ) {
        when (val image = category.image) {
            is CategoryImage.Start -> CategoryStartImageContent(
                category = category,
                image = image,
                contentColor = contentColor,
                subtitleColor = subtitleColor,
                extensionPackageId = extensionPackageId,
                extractKey = extractKey,
            )
            is CategoryImage.Angled -> CategoryAngledImageContent(
                category = category,
                image = image,
                contentColor = contentColor,
                subtitleColor = subtitleColor,
                cardShape = cardShape,
                extensionPackageId = extensionPackageId,
                extractKey = extractKey,
            )
            is CategoryImage.Cover -> CategoryStartImageContent(
                category = category,
                image = CategoryImage.Start(image.source),
                contentColor = contentColor,
                subtitleColor = subtitleColor,
                extensionPackageId = extensionPackageId,
                extractKey = extractKey,
            )
            null -> Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (accentStripeColor != null) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .fillMaxHeight()
                            .background(accentStripeColor),
                    )
                }
                CategoryCardTextColumn(
                    category = category,
                    contentColor = contentColor,
                    subtitleColor = subtitleColor,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun CategoryStartImageContent(
    category: FeedItem.Category,
    image: CategoryImage.Start,
    contentColor: Color,
    subtitleColor: Color,
    extensionPackageId: String?,
    extractKey: Any?,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 4.dp, top = 4.dp, bottom = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(CategoryStartArtworkSize)
                .clip(SmallMediaCoverShape)
                .grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, SmallMediaCoverCornerRadius),
        ) {
            EchoImageSource(
                source = image.source,
                contentDescription = category.title,
                modifier = Modifier.fillMaxSize(),
                extensionPackageId = extensionPackageId,
                contentScale = ContentScale.Crop,
                extractColorKey = extractKey,
                extractTopFraction = null,
            )
        }
        CategoryCardTextColumn(
            category = category,
            contentColor = contentColor,
            subtitleColor = subtitleColor,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp),
        )
    }
}

@Composable
private fun BoxScope.CategoryAngledImageContent(
    category: FeedItem.Category,
    image: CategoryImage.Angled,
    contentColor: Color,
    subtitleColor: Color,
    cardShape: RoundedCornerShape,
    extensionPackageId: String?,
    extractKey: Any?,
) {
    FixedSquareBox(
        size = CategoryAngledArtworkSize,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .graphicsLayer {
                rotationZ = 24f
                translationX = 6.dp.toPx()
                translationY = 6.dp.toPx()
                shape = cardShape
                clip = true
            }
            .grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, MediaCoverCornerRadius),
    ) {
        EchoImageSource(
            source = image.source,
            contentDescription = category.title,
            modifier = Modifier.fillMaxSize(),
            extensionPackageId = extensionPackageId,
            extractColorKey = extractKey,
            extractTopFraction = null,
        )
    }
    CategoryCardTextColumn(
        category = category,
        contentColor = contentColor,
        subtitleColor = subtitleColor,
        modifier = Modifier
            .align(Alignment.CenterStart)
            .fillMaxWidth()
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 48.dp),
    )
}

@Composable
private fun CategoryCardTextColumn(
    category: FeedItem.Category,
    contentColor: Color,
    subtitleColor: Color,
    modifier: Modifier = Modifier,
) {
    val hasSubtitle = !category.subtitle.isNullOrBlank()
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = category.title,
            style = typography.titleSmall.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                lineHeight = 18.sp,
            ),
            color = contentColor,
            maxLines = if (hasSubtitle) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (hasSubtitle) {
            Text(
                text = category.subtitle.orEmpty(),
                style = typography.bodySmall,
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Suppress("DEPRECATION")
private class NoNestedPrefetchLazyListStrategy(
    private val delegate: LazyListPrefetchStrategy = LazyListPrefetchStrategy(nestedPrefetchItemCount = 0),
) : LazyListPrefetchStrategy {
    override fun LazyListPrefetchScope.onScroll(delta: Float, layoutInfo: LazyListLayoutInfo) {
        with(delegate) { onScroll(delta, layoutInfo) }
    }

    override fun LazyListPrefetchScope.onVisibleItemsUpdated(layoutInfo: LazyListLayoutInfo) {
        with(delegate) { onVisibleItemsUpdated(layoutInfo) }
    }

    // Avoid nested pausable precomposition from outer LazyColumn prefetch passes (Compose 1.14-alpha01 GapComposer bug).
    override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) = Unit
}

@OptIn(ExperimentalFoundationApi::class)
@Suppress("DEPRECATION", "UnnecessaryOptInAnnotation")
@Composable
internal fun rememberFeedNestedLazyListState(): LazyListState {
    val strategy = remember { NoNestedPrefetchLazyListStrategy() }
    return rememberLazyListState(prefetchStrategy = strategy)
}

private fun Modifier.trackMouseHover(
    onHoverChanged: (Boolean) -> Unit,
): Modifier = pointerInput(Unit) {
    try {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                val mouse = event.changes.firstOrNull { it.type == PointerType.Mouse } ?: continue
                val inside = event.type != PointerEventType.Exit &&
                    mouse.position.x >= 0f && mouse.position.x < size.width &&
                    mouse.position.y >= 0f && mouse.position.y < size.height
                onHoverChanged(inside)
            }
        }
    } finally {
        onHoverChanged(false)
    }
}

@Composable
private fun HorizontalScrollChevronButton(
    visible: Boolean,
    icon: DrawableResource,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(motionScheme.fastEffectsSpec()) + scaleIn(
            animationSpec = motionScheme.fastSpatialSpec(),
            initialScale = 0.85f,
        ),
        exit = fadeOut(motionScheme.fastEffectsSpec()) + scaleOut(
            animationSpec = motionScheme.fastSpatialSpec(),
            targetScale = 0.85f,
        ),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = colorScheme.surfaceContainer,
            contentColor = colorScheme.onSurface,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier
                .size(40.dp)
                .pointerHoverIcon(PointerIcon.Hand),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = contentDescription,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
internal fun HorizontalCarouselScrollContainer(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    scrollStepPx: ((viewportWidthPx: Int) -> Float)? = null,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var isMouseHovered by remember { mutableStateOf(false) }
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    val canScrollBackward by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val canScrollForward by remember(listState) { derivedStateOf { listState.canScrollForward } }
    val scrollByDirection: (Int) -> Unit = { direction ->
        val viewportWidth = listState.layoutInfo.viewportSize.width
        val step = (scrollStepPx?.invoke(viewportWidth) ?: (viewportWidth * 0.75f)).coerceAtLeast(180f)
        scrollJob?.cancel()
        scrollJob = scope.launch {
            listState.animateScrollBy(
                value = direction * step,
                animationSpec = tween(
                    durationMillis = HORIZONTAL_CHEVRON_SCROLL_DURATION_MS,
                    easing = FastOutSlowInEasing,
                ),
            )
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .trackMouseHover { hovered -> isMouseHovered = hovered },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
                .then(AnimateHeightChangeElement(CarouselHeightAnimationSpec)),
        ) {
            content()
        }
        HorizontalScrollChevronButton(
            visible = isMouseHovered && canScrollBackward,
            icon = if (isRtl) Res.drawable.ic_chevron_right else Res.drawable.ic_chevron_backward,
            contentDescription = "Scroll backward",
            onClick = { scrollByDirection(-1) },
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 10.dp),
        )
        HorizontalScrollChevronButton(
            visible = isMouseHovered && canScrollForward,
            icon = if (isRtl) Res.drawable.ic_chevron_backward else Res.drawable.ic_chevron_right,
            contentDescription = "Scroll forward",
            onClick = { scrollByDirection(1) },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 10.dp),
        )
    }
}

@Composable
internal fun SectionMediaHorizontalCarousel(
    section: FeedItem.Section,
    mediaCards: List<FeedItem.Media>,
    resolvedStyle: MediaCardStyle,
    rows: Int,
    queueTracks: List<Track>?,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    topPadding: Dp = 2.dp,
) {
    if (mediaCards.isEmpty()) return
    val clampedRows = effectiveHorizontalRows(rows, resolvedStyle)
    if (resolvedStyle == MediaCardStyle.Row) {
        MultiRowTrackHorizontalCarousel(
            section = section,
            mediaCards = mediaCards,
            rows = clampedRows,
            queueTracks = queueTracks,
            extensionId = extensionId,
            extensionPackageId = extensionPackageId,
            session = session,
            actions = actions,
            topPadding = topPadding,
        )
        return
    }

    val listState = rememberFeedNestedLazyListState()
    val hasListStackItems = remember(mediaCards) { mediaCards.any { it.item is MediaList } }
    val itemGap = when (resolvedStyle) {
        MediaCardStyle.Tile -> 6.dp
        MediaCardStyle.Square, MediaCardStyle.Auto, MediaCardStyle.Wide -> 4.dp
        else -> 10.dp
    }
    val horizontalPadding = when (resolvedStyle) {
        MediaCardStyle.Square, MediaCardStyle.Auto, MediaCardStyle.Wide -> 8.dp
        else -> 12.dp
    }
    val density = LocalDensity.current
    val rowWidthPxState = remember { mutableIntStateOf(0) }
    val tileMetrics by remember(density, horizontalPadding, itemGap) {
        derivedStateOf {
            computeTileCarouselMetrics(
                rowWidthPx = rowWidthPxState.intValue,
                horizontalPadding = horizontalPadding,
                itemGap = itemGap,
                density = density,
            )
        }
    }
    val effectiveRows = if (resolvedStyle == MediaCardStyle.Tile) {
        (mediaCards.size / tileMetrics.visibleColumns).coerceIn(1, clampedRows)
    } else {
        clampedRows
    }
    val chunks = remember(mediaCards, effectiveRows) { mediaCards.chunked(effectiveRows) }
    val cardWidth = when (resolvedStyle) {
        MediaCardStyle.Tile -> tileMetrics.tileSize
        MediaCardStyle.Portrait -> PortraitCarouselWidth
        MediaCardStyle.Wide -> WideCarouselWidth
        MediaCardStyle.Rich -> RichCarouselWidth
        MediaCardStyle.Square, MediaCardStyle.Auto, MediaCardStyle.Row -> CarouselCoverSize
    }
    val flingBehavior = if (resolvedStyle == MediaCardStyle.Tile) {
        rememberSnapFlingBehavior(lazyListState = listState, snapPosition = SnapPosition.Start)
    } else {
        ScrollableDefaults.flingBehavior()
    }

    if (chunks.size == 1 && (resolvedStyle == MediaCardStyle.Rich || resolvedStyle == MediaCardStyle.Wide)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = horizontalPadding, end = horizontalPadding, top = topPadding, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(itemGap),
        ) {
            chunks[0].forEachIndexed { rowIdx, card ->
                SectionCarouselCardCell(
                    section = section,
                    card = card,
                    flatIdx = rowIdx,
                    resolvedStyle = resolvedStyle,
                    cardWidth = cardWidth,
                    hasListStackItems = hasListStackItems,
                    queueTracks = queueTracks,
                    extensionId = extensionId,
                    extensionPackageId = extensionPackageId,
                    session = session,
                    actions = actions,
                )
            }
        }
        return
    }

    val tileScrollStepPx: ((Int) -> Float)? = if (resolvedStyle == MediaCardStyle.Tile) {
        { with(density) { ((cardWidth + itemGap) * tileMetrics.visibleColumns).toPx() } }
    } else {
        null
    }

    val rowModifier = if (resolvedStyle == MediaCardStyle.Tile) {
        Modifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                if (size.width > 0 && rowWidthPxState.intValue != size.width) {
                    rowWidthPxState.intValue = size.width
                }
            }
    } else {
        Modifier.fillMaxWidth()
    }

    HorizontalCarouselScrollContainer(
        listState = listState,
        scrollStepPx = tileScrollStepPx,
    ) {
        LazyRow(
            state = listState,
            flingBehavior = flingBehavior,
            modifier = rowModifier,
            contentPadding = PaddingValues(start = horizontalPadding, end = horizontalPadding, top = topPadding, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(itemGap),
        ) {
            itemsIndexed(
                items = chunks,
                key = { colIdx, col -> "${section.id}:mcol:$colIdx:${col.first().id}" },
            ) { colIdx, group ->
                Column(
                    modifier = Modifier
                        .feedLazyItemAnimation(this)
                        .width(cardWidth),
                    verticalArrangement = Arrangement.spacedBy(itemGap),
                ) {
                    group.forEachIndexed { rowIdx, card ->
                        val flatIdx = colIdx * effectiveRows + rowIdx
                        SectionCarouselCardCell(
                            section = section,
                            card = card,
                            flatIdx = flatIdx,
                            resolvedStyle = resolvedStyle,
                            cardWidth = cardWidth,
                            hasListStackItems = hasListStackItems,
                            queueTracks = queueTracks,
                            extensionId = extensionId,
                            extensionPackageId = extensionPackageId,
                            session = session,
                            actions = actions,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCarouselCardCell(
    section: FeedItem.Section,
    card: FeedItem.Media,
    flatIdx: Int,
    resolvedStyle: MediaCardStyle,
    cardWidth: Dp,
    hasListStackItems: Boolean,
    queueTracks: List<Track>?,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
) {
    val number = card.rank ?: if (section.numbered) flatIdx + 1 else null
    val cardStyle = resolveSectionCardStyle(card, resolvedStyle)
    val trackIdx = if (card.item is Track && queueTracks != null) flatIdx else null
    val playing = isItemCurrentlyPlaying(session, extensionId, card.item)
    val onClick = {
        actions.clickItem(
            item = card.item,
            queueTracks = queueTracks,
            trackIndex = trackIdx,
            queueTitle = section.title,
            shelfMore = section.more,
        )
    }
    val onMore = { actions.onItemMore(card.item) }
    when (cardStyle) {
        MediaCardStyle.Tile -> MediaTileCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = playing,
            number = number,
            onClick = { if (card.item is Track) onClick() else actions.onInlinePlay(card.item) },
            onMoreClick = onMore,
        )
        MediaCardStyle.Portrait -> MediaPortraitCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = playing,
            number = number,
            onClick = onClick,
            onMoreClick = onMore,
        )
        MediaCardStyle.Wide -> WideMediaCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = playing,
            actions = actions,
            number = number,
            compact = true,
            onClick = onClick,
            onMoreClick = onMore,
        )
        MediaCardStyle.Rich -> RichMediaCard(
            card = card,
            extensionId = extensionId,
            extensionPackageId = extensionPackageId,
            session = session,
            isPlaying = playing,
            actions = actions,
            number = number,
            numberedTracks = section.numbered,
            inCarousel = true,
            onClick = onClick,
            onMoreClick = onMore,
        )
        MediaCardStyle.Square, MediaCardStyle.Auto, MediaCardStyle.Row -> MediaCarouselCard(
            item = card.item,
            extensionPackageId = extensionPackageId,
            isPlaying = playing,
            width = cardWidth,
            alignWithListStack = hasListStackItems,
            onClick = onClick,
            onLongClick = onMore,
        )
    }
}

@Composable
private fun MultiRowTrackHorizontalCarousel(
    section: FeedItem.Section,
    mediaCards: List<FeedItem.Media>,
    rows: Int,
    queueTracks: List<Track>?,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    topPadding: Dp = 0.dp,
) {
    val chunks = remember(mediaCards, rows) { mediaCards.chunked(rows) }
    val density = LocalDensity.current
    val rowWidthPxState = remember { mutableIntStateOf(0) }
    val listState = rememberFeedNestedLazyListState()
    val flingBehavior = rememberSnapFlingBehavior(
        lazyListState = listState,
        snapPosition = SnapPosition.Start,
    )
    val startPadding = 4.dp
    val columnGap = 4.dp
    val metrics by remember(density, chunks.size) {
        derivedStateOf {
            computeThreeTracksMetrics(
                rowWidthPx = rowWidthPxState.intValue,
                chunkCount = chunks.size,
                startPadding = startPadding,
                columnGap = columnGap,
                density = density,
            )
        }
    }
    HorizontalCarouselScrollContainer(
        listState = listState,
        scrollStepPx = {
            with(density) { ((metrics.columnWidth + columnGap) * metrics.visibleFullColumns).toPx() }
        },
    ) {
        LazyRow(
            state = listState,
            flingBehavior = flingBehavior,
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { size ->
                    if (size.width > 0 && rowWidthPxState.intValue != size.width) {
                        rowWidthPxState.intValue = size.width
                    }
                },
            contentPadding = PaddingValues(
                start = startPadding,
                end = metrics.endPadding,
                top = topPadding,
                bottom = 4.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(columnGap),
        ) {
            itemsIndexed(
                items = chunks,
                key = { colIdx, _ -> "${section.id}:rcol:$colIdx" },
            ) { colIdx, group ->
                MultiRowTrackColumn(
                    section = section,
                    group = group,
                    colIdx = colIdx,
                    rows = rows,
                    columnWidth = metrics.columnWidth,
                    queueTracks = queueTracks,
                    extensionId = extensionId,
                    extensionPackageId = extensionPackageId,
                    session = session,
                    actions = actions,
                    modifier = Modifier.feedLazyItemAnimation(this),
                )
            }
        }
    }
}

@Composable
private fun MultiRowTrackColumn(
    section: FeedItem.Section,
    group: List<FeedItem.Media>,
    colIdx: Int,
    rows: Int,
    columnWidth: Dp,
    queueTracks: List<Track>?,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.width(columnWidth)) {
        group.forEachIndexed { rowIdx, card ->
            val flatIdx = colIdx * rows + rowIdx
            val number = card.rank ?: if (section.numbered) flatIdx + 1 else null
            val trackIdx = if (card.item is Track && queueTracks != null) flatIdx else null
            MediaRowItem(
                item = card.item,
                extensionPackageId = extensionPackageId,
                isPlaying = isItemCurrentlyPlaying(session, extensionId, card.item),
                number = number,
                horizontalPadding = 8.dp,
                clipRounded = true,
                singleLine = true,
                onClick = {
                    actions.clickItem(
                        item = card.item,
                        queueTracks = queueTracks,
                        trackIndex = trackIdx,
                        queueTitle = section.title,
                        shelfMore = section.more,
                    )
                },
                onMoreClick = { actions.onItemMore(card.item) },
            )
        }
    }
}

private fun computeTileCarouselMetrics(
    rowWidthPx: Int,
    horizontalPadding: Dp,
    itemGap: Dp,
    density: Density,
): TileCarouselMetrics {
    if (rowWidthPx <= 0) return TileCarouselMetrics(tileSize = TileCarouselSize, visibleColumns = 3)
    return with(density) {
        val padPx = horizontalPadding.roundToPx()
        val gapPx = itemGap.roundToPx()
        val availablePx = (rowWidthPx - padPx * 2).coerceAtLeast(200.dp.roundToPx())
        val availableDp = availablePx.toDp()
        val columns = ((availableDp + itemGap) / (128.dp + itemGap)).roundToInt().coerceIn(3, 9)
        val tilePx = ((availablePx - gapPx * (columns - 1)) / columns).coerceAtLeast(80.dp.roundToPx())
        TileCarouselMetrics(tileSize = tilePx.toDp(), visibleColumns = columns)
    }
}

private fun computeThreeTracksMetrics(
    rowWidthPx: Int,
    chunkCount: Int,
    startPadding: Dp,
    columnGap: Dp,
    density: Density,
): ThreeTracksCarouselMetrics {
    if (rowWidthPx <= 0) {
        return ThreeTracksCarouselMetrics(
            columnWidth = ThreeTracksMaxColumnWidth,
            endPadding = startPadding,
            visibleFullColumns = 1,
        )
    }
    val rowDp = with(density) { rowWidthPx.toDp() }
    val columnDp = with(density) {
        (rowWidthPx * 0.86f).roundToInt().toDp()
            .coerceIn(ThreeTracksMinColumnWidth, ThreeTracksMaxColumnWidth)
    }
    val stepDp = columnDp + columnGap
    val visibleFullCols = ((rowDp - startPadding) / stepDp).toInt().coerceAtLeast(1)
    val endPadding = if (chunkCount > visibleFullCols) {
        val occupied = columnDp * visibleFullCols + columnGap * (visibleFullCols - 1)
        (rowDp - startPadding - occupied).coerceAtLeast(startPadding)
    } else {
        startPadding
    }
    return ThreeTracksCarouselMetrics(
        columnWidth = columnDp,
        endPadding = endPadding,
        visibleFullColumns = visibleFullCols,
    )
}

@Composable
internal fun SectionCategoriesHorizontalCarousel(
    section: FeedItem.Section,
    categories: List<FeedItem.Category>,
    rows: Int,
    extensionPackageId: String?,
    actions: FeedActions,
    topPadding: Dp = 4.dp,
) {
    if (categories.isEmpty()) return
    val clampedRows = rows.coerceIn(1, 4)
    val listState = rememberFeedNestedLazyListState()
    val firstResolved = resolveCategoryStyle(categories.first(), section.categoryStyle, section.layout)

    if (clampedRows == 1 && firstResolved == CategoryStyle.Chip) {
        val itemKeys = remember(section.id, categories) {
            val keys = FeedKeyDeduplicator()
            categories.map { cat -> keys.next("${section.id}:${cat.id}") }
        }
        HorizontalCarouselScrollContainer(listState = listState) {
            LazyRow(
                state = listState,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = topPadding, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = categories,
                    key = { idx, _ -> itemKeys[idx] },
                ) { _, cat ->
                    val style = resolveCategoryStyle(cat, section.categoryStyle, section.layout)
                    CategoryCard(
                        category = cat,
                        style = style,
                        extensionPackageId = extensionPackageId,
                        onClick = { actions.openCategory(cat) },
                        onLongClick = { actions.onCategoryMore(cat) },
                        modifier = Modifier.feedLazyItemAnimation(this),
                    )
                }
            }
        }
        return
    }

    val chunks = remember(categories, clampedRows) { categories.chunked(clampedRows) }
    val colWidth = when (firstResolved) {
        CategoryStyle.Poster -> 188.dp
        CategoryStyle.Card -> 176.dp
        else -> CategoryHorizontalCardWidth
    }
    HorizontalCarouselScrollContainer(listState = listState) {
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = topPadding, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(
                items = chunks,
                key = { colIdx, col -> "${section.id}:ccol:$colIdx:${col.first().id}" },
            ) { _, group ->
                Column(
                    modifier = Modifier
                        .feedLazyItemAnimation(this)
                        .width(colWidth),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    group.forEach { cat ->
                        val style = resolveCategoryStyle(cat, section.categoryStyle, section.layout)
                        CategoryCard(
                            category = cat,
                            style = style,
                            extensionPackageId = extensionPackageId,
                            onClick = { actions.openCategory(cat) },
                            onLongClick = { actions.onCategoryMore(cat) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FixedSquareBox(
    size: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val policy = remember(size) { FixedSquareMeasurePolicy(size) }
    Layout(
        content = content,
        modifier = modifier,
        measurePolicy = policy,
    )
}

private class FixedSquareMeasurePolicy(private val size: Dp) : MeasurePolicy {
    override fun MeasureScope.measure(
        measurables: List<Measurable>,
        constraints: Constraints,
    ): MeasureResult {
        val side = size.roundToPx()
        val childConstraints = Constraints.fixed(side, side)
        val placeables = measurables.map { it.measure(childConstraints) }
        return layout(side, side) {
            placeables.forEach { it.placeRelative(0, 0) }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(
        measurables: List<IntrinsicMeasurable>,
        height: Int,
    ): Int = size.roundToPx()

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(
        measurables: List<IntrinsicMeasurable>,
        height: Int,
    ): Int = size.roundToPx()

    override fun IntrinsicMeasureScope.minIntrinsicHeight(
        measurables: List<IntrinsicMeasurable>,
        width: Int,
    ): Int = size.roundToPx()

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(
        measurables: List<IntrinsicMeasurable>,
        width: Int,
    ): Int = size.roundToPx()
}

private data class AnimateHeightChangeElement(
    val animationSpec: AnimationSpec<Float>,
) : ModifierNodeElement<AnimateHeightChangeNode>() {
    override fun create(): AnimateHeightChangeNode = AnimateHeightChangeNode(animationSpec)

    override fun update(node: AnimateHeightChangeNode) {
        node.animationSpec = animationSpec
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "animateHeightChange"
        properties["animationSpec"] = animationSpec
    }
}

private class AnimateHeightChangeNode(
    var animationSpec: AnimationSpec<Float>,
) : Modifier.Node(), LayoutModifierNode {
    private var lastTargetHeight: Int = -1
    private var heightAnim: Animatable<Float, AnimationVector1D>? = null
    private var animationJob: Job? = null

    override fun onReset() {
        animationJob?.cancel()
        animationJob = null
        lastTargetHeight = -1
        heightAnim = null
    }

    override fun onDetach() {
        animationJob?.cancel()
        animationJob = null
        lastTargetHeight = -1
        heightAnim = null
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        val targetHeight = placeable.height
        if (isLookingAhead) {
            return layout(placeable.width, targetHeight) {
                placeable.placeRelative(0, 0)
            }
        }
        val anim = heightAnim
        if (anim == null || lastTargetHeight < 0) {
            lastTargetHeight = targetHeight
            heightAnim = Animatable(targetHeight.toFloat())
            return layout(placeable.width, targetHeight) {
                placeable.placeRelative(0, 0)
            }
        }
        if (targetHeight != lastTargetHeight) {
            lastTargetHeight = targetHeight
            animationJob = coroutineScope.launch {
                anim.animateTo(
                    targetValue = targetHeight.toFloat(),
                    animationSpec = animationSpec,
                )
            }
        }
        val animatedHeight = anim.value.roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        return layout(placeable.width, animatedHeight) {
            placeable.placeRelative(0, 0)
        }
    }
}

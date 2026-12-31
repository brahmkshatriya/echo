package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupScope
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionFeedCustomBlock
import dev.brahmkshatriya.echo.app.ui.extensions.LocalOpenExtensionCustomScreen
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.launch

@Composable
internal fun <T> WeightedGridRow(
    rowItems: List<T>,
    columns: Int,
    horizontalGap: Dp,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    itemContent: @Composable (index: Int, item: T) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(horizontalGap),
        verticalAlignment = verticalAlignment,
    ) {
        for (i in rowItems.indices) {
            Box(modifier = Modifier.weight(1f)) {
                itemContent(i, rowItems[i])
            }
        }
        val remainder = columns - rowItems.size
        if (remainder > 0) {
            Spacer(modifier = Modifier.weight(remainder.toFloat()))
        }
    }
}

internal fun isVideoFeedTrack(item: MediaItem, suppressVideoCards: Boolean): Boolean =
    !suppressVideoCards &&
        item is Track &&
        (
            item.type == Track.Type.Video ||
                item.type == Track.Type.HorizontalVideo ||
                item.type == Track.Type.Movie ||
                item.type == Track.Type.Episode
            )

internal fun isPureNonTrackMediaRun(items: List<FeedItem>, startIndex: Int, endExclusive: Int): Boolean {
    for (i in startIndex until endExclusive) {
        if ((items[i] as FeedItem.Media).item is Track) return false
    }
    return true
}

internal fun computeWideTrackRowColumns(
    items: List<FeedItem>,
    startIndex: Int,
    endExclusive: Int,
): WideTrackRowColumns? {
    var hasAlbum = false
    var hasPlays = false
    var hasDuration = false
    for (i in startIndex until endExclusive) {
        val track = (items[i] as FeedItem.Media).item as? Track ?: continue
        if (!track.album?.title.isNullOrBlank()) hasAlbum = true
        if ((track.plays ?: 0L) > 0L) hasPlays = true
        if ((track.durationMs ?: 0L) > 0L) hasDuration = true
        if (hasAlbum && hasPlays && hasDuration) break
    }
    val cols = WideTrackRowColumns(showAlbum = hasAlbum, showPlays = hasPlays, showDuration = hasDuration)
    return cols.takeIf { it.hasAny }
}

internal fun MaterialGroupScope.emitMediaGridRun(
    keyPrefix: String,
    items: List<FeedItem>,
    startIndex: Int,
    endExclusive: Int,
    columns: Int,
    isVideo: Boolean,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    trackQueueForRows: List<Track>?,
    trackIndexByItemIndex: IntArray?,
    suppressTopPadding: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
) {
    val gap = if (isVideo) WideVideoGridGap else WideMediaGridGap
    val horizontalPad = if (isVideo) 12.dp else 8.dp
    val contentType = if (isVideo) "media-video-grid-row-$columns" else "media-card-grid-row-$columns"
    var rowStart = startIndex
    while (rowStart < endExclusive) {
        val rowStartOffset = rowStart
        val rowEnd = minOf(rowStart + columns, endExclusive)
        val rowItems = List(rowEnd - rowStart) { offset ->
            items[rowStart + offset] as FeedItem.Media
        }
        val firstRow = rowStart == startIndex
        val lastRow = rowEnd >= endExclusive
        val rowTopPad = when {
            firstRow && suppressTopPadding -> 0.dp
            firstRow -> 8.dp
            else -> 4.dp
        }
        val rowBottomPad = if (lastRow) 8.dp else 4.dp
        val rowKey = animation.keys.next(
            "$keyPrefix:grid:${if (isVideo) "vid" else "med"}:${rowItems.first().id}:$columns",
        )
        animatedFeedCard(
            key = rowKey,
            contentType = contentType,
            layout = layout,
            animation = animation,
        ) {
            FeedMediaGridRow(
                rowItems = rowItems,
                rowStartIndex = rowStartOffset,
                columns = columns,
                isVideo = isVideo,
                gap = gap,
                horizontalPadding = horizontalPad,
                topPadding = rowTopPad,
                bottomPadding = rowBottomPad,
                trackQueueForRows = trackQueueForRows,
                trackIndexByItemIndex = trackIndexByItemIndex,
                extensionId = extensionId,
                extensionPackageId = extensionPackageId,
                session = session,
                actions = actions,
            )
        }
        rowStart = rowEnd
    }
}

@Composable
private fun FeedMediaGridRow(
    rowItems: List<FeedItem.Media>,
    rowStartIndex: Int,
    columns: Int,
    isVideo: Boolean,
    gap: Dp,
    horizontalPadding: Dp,
    topPadding: Dp,
    bottomPadding: Dp,
    trackQueueForRows: List<Track>?,
    trackIndexByItemIndex: IntArray?,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
) {
    WeightedGridRow(
        rowItems = rowItems,
        columns = columns,
        horizontalGap = gap,
        contentPadding = PaddingValues(
            start = horizontalPadding,
            end = horizontalPadding,
            top = topPadding,
            bottom = bottomPadding,
        ),
        verticalAlignment = Alignment.Top,
    ) { colIdx, feedMedia ->
        val mediaItem = feedMedia.item
        val isPlaying = isItemCurrentlyPlaying(session, extensionId, mediaItem)
        val queueIdx = if (mediaItem is Track) {
            trackIndexByItemIndex?.getOrNull(rowStartIndex + colIdx)?.takeIf { it >= 0 }
        } else {
            null
        }
        if (isVideo && mediaItem is Track) {
            VideoItemCard(
                track = mediaItem,
                extensionPackageId = extensionPackageId,
                isPlaying = isPlaying,
                inGrid = true,
                onClick = { actions.clickItem(mediaItem, trackQueueForRows, queueIdx) },
                onMoreClick = { actions.onItemMore(mediaItem) },
            )
        } else {
            MediaFeedGridCard(
                item = mediaItem,
                extensionPackageId = extensionPackageId,
                isPlaying = isPlaying,
                onClick = { actions.clickItem(mediaItem, trackQueueForRows, queueIdx) },
                onMoreClick = { actions.onItemMore(mediaItem) },
            )
        }
    }
}

internal fun MaterialGroupScope.emitCategoryGridRun(
    keyPrefix: String,
    items: List<FeedItem>,
    startIndex: Int,
    endExclusive: Int,
    columns: Int,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    suppressTopPadding: Boolean,
    extensionPackageId: String?,
    actions: FeedActions,
) {
    var rowStart = startIndex
    while (rowStart < endExclusive) {
        val rowEnd = minOf(rowStart + columns, endExclusive)
        val rowItems = List(rowEnd - rowStart) { offset ->
            items[rowStart + offset] as FeedItem.Category
        }
        val firstRow = rowStart == startIndex
        val rowTopPad = if (firstRow && suppressTopPadding) 0.dp else 4.dp
        val rowKey = animation.keys.next("$keyPrefix:cat-grid:${rowItems.first().id}:$columns")
        animatedFeedCard(
            key = rowKey,
            contentType = "category-grid-row-$columns",
            layout = layout,
            animation = animation,
        ) {
            FeedCategoryGridRow(
                rowItems = rowItems,
                columns = columns,
                topPadding = rowTopPad,
                extensionPackageId = extensionPackageId,
                actions = actions,
            )
        }
        rowStart = rowEnd
    }
}

@Composable
private fun FeedCategoryGridRow(
    rowItems: List<FeedItem.Category>,
    columns: Int,
    topPadding: Dp,
    extensionPackageId: String?,
    actions: FeedActions,
) {
    WeightedGridRow(
        rowItems = rowItems,
        columns = columns,
        horizontalGap = WideMediaGridGap,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = topPadding, bottom = 4.dp),
    ) { _, cat ->
        CategoryCard(
            category = cat,
            extensionPackageId = extensionPackageId,
            onClick = { actions.openCategory(cat) },
            onLongClick = { actions.onCategoryMore(cat) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

internal fun MaterialGroupScope.emitSingleFeedCard(
    keyPrefix: String,
    index: Int,
    feedItem: FeedItem,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    trackQueueForRows: List<Track>?,
    trackIndexByItemIndex: IntArray?,
    numberedMediaRows: Boolean,
    suppressVideoCards: Boolean,
    suppressTopPadding: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    wideTrackColumns: WideTrackRowColumns? = null,
    onRefreshFeed: (() -> Unit)? = null,
) {
    when (feedItem) {
        is FeedItem.Media -> animatedFeedCard(
            key = animation.keys.next("$keyPrefix:${feedItem.id}"),
            contentType = "media-${feedItem.item::class.simpleName}",
            layout = layout,
            animation = animation,
        ) {
            RenderSingleMediaFeedItem(
                item = feedItem.item,
                index = index,
                trackQueueForRows = trackQueueForRows,
                trackIndex = trackIndexByItemIndex?.getOrNull(index)?.takeIf { it >= 0 },
                numberedMediaRows = numberedMediaRows,
                suppressVideoCards = suppressVideoCards,
                wideTrackColumns = wideTrackColumns,
                extensionId = extensionId,
                extensionPackageId = extensionPackageId,
                session = session,
                actions = actions,
            )
        }
        is FeedItem.Header -> animatedFeedCard(
            key = animation.keys.next("$keyPrefix:hdr:${feedItem.id}"),
            contentType = "header",
            layout = layout,
            animation = animation,
        ) {
            ShelfHeaderRow(
                title = feedItem.title,
                subtitle = feedItem.subtitle,
                topPadding = if (suppressTopPadding) 0.dp else 12.dp,
            )
        }
        is FeedItem.Category -> emitCategoryFeedCard(
            keyPrefix = keyPrefix,
            category = feedItem,
            layout = layout,
            animation = animation,
            suppressTopPadding = suppressTopPadding,
            extensionPackageId = extensionPackageId,
            actions = actions,
        )
        is FeedItem.Section -> emitSectionFeedCards(
            keyPrefix = keyPrefix,
            section = feedItem,
            layout = layout,
            animation = animation,
            suppressTopPadding = suppressTopPadding,
            extensionId = extensionId,
            extensionPackageId = extensionPackageId,
            session = session,
            actions = actions,
        )
        is FeedItem.TrackList -> emitTrackListFeedCards(
            keyPrefix = keyPrefix,
            shelf = feedItem,
            layout = layout,
            animation = animation,
            suppressTopPadding = suppressTopPadding,
            extensionId = extensionId,
            extensionPackageId = extensionPackageId,
            session = session,
            actions = actions,
        )
        is FeedItem.Categories -> emitCategoriesFeedCards(
            keyPrefix = keyPrefix,
            shelf = feedItem,
            layout = layout,
            animation = animation,
            suppressTopPadding = suppressTopPadding,
            extensionPackageId = extensionPackageId,
            actions = actions,
        )
        is FeedItem.Custom -> emitCustomFeedCard(
            keyPrefix = keyPrefix,
            item = feedItem,
            layout = layout,
            animation = animation,
            suppressTopPadding = suppressTopPadding,
            extensionId = extensionId,
            onRefreshFeed = onRefreshFeed,
        )
    }
}

private fun MaterialGroupScope.emitCustomFeedCard(
    keyPrefix: String,
    item: FeedItem.Custom,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    suppressTopPadding: Boolean,
    extensionId: String,
    onRefreshFeed: (() -> Unit)?,
) {
    animatedFeedCard(
        key = animation.keys.next("$keyPrefix:custom:${item.id}"),
        contentType = "custom",
        layout = layout,
        animation = animation,
    ) {
        RenderCustomFeedItem(
            extensionId = extensionId,
            item = item,
            topPadding = if (suppressTopPadding) 0.dp else 8.dp,
            onRefreshFeed = onRefreshFeed,
        )
    }
}

@Composable
private fun RenderCustomFeedItem(
    extensionId: String,
    item: FeedItem.Custom,
    topPadding: Dp,
    onRefreshFeed: (() -> Unit)?,
) {
    val extensionComponent = LocalExtensionComponent.current
    val extension = extensionComponent.get(extensionId) ?: return
    val snackbarHostState = LocalSnackbarHostState.current
    val openCustomScreen = LocalOpenExtensionCustomScreen.current
    val scope = rememberCoroutineScope()
    ExtensionFeedCustomBlock(
        extension = extension,
        item = item,
        extensionComponent = extensionComponent,
        onMessage = { message ->
            scope.launch {
                snackbarHostState?.currentSnackbarData?.dismiss()
                snackbarHostState?.showSnackbar(message)
            }
        },
        onRefreshFeed = onRefreshFeed,
        onNavigateToScreen = openCustomScreen?.let { open ->
            { screenId, payload -> open(extension.id, screenId, payload, null) }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = FeedCardHorizontalPadding,
                end = FeedCardHorizontalPadding,
                top = topPadding,
                bottom = 8.dp,
            ),
    )
}

private fun MaterialGroupScope.emitCategoryFeedCard(
    keyPrefix: String,
    category: FeedItem.Category,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    suppressTopPadding: Boolean,
    extensionPackageId: String?,
    actions: FeedActions,
) {
    if (category.feed == null) {
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:cat-hdr:${category.id}"),
            contentType = "category-header",
            layout = layout,
            animation = animation,
        ) {
            ShelfHeaderRow(
                title = category.title,
                subtitle = category.subtitle,
                topPadding = if (suppressTopPadding) 0.dp else 12.dp,
            )
        }
        return
    }
    animatedFeedCard(
        key = animation.keys.next("$keyPrefix:cat:${category.id}"),
        contentType = "category",
        layout = layout,
        animation = animation,
    ) {
        CategoryCard(
            category = category,
            extensionPackageId = extensionPackageId,
            onClick = { actions.openCategory(category) },
            onLongClick = { actions.onCategoryMore(category) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    top = if (suppressTopPadding) 0.dp else 4.dp,
                    bottom = 4.dp,
                ),
        )
    }
}

private fun MaterialGroupScope.emitSectionFeedCards(
    keyPrefix: String,
    section: FeedItem.Section,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    suppressTopPadding: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
) {
    val hasHeader = section.title.isNotBlank() || !section.subtitle.isNullOrBlank() || section.more != null
    if (!hasHeader && section.items.isEmpty()) return
    val headerTopPadding = if (suppressTopPadding) 0.dp else 12.dp
    val onMoreClick = section.more?.let { ref ->
        { actions.openFeed(ref, section.title, section.subtitle) }
    }
    val onMoreLongClick = section.more?.let { ref ->
        { actions.onFeedMore(ref, section.title, section.subtitle) }
    }

    if (section.layout == FeedItem.Layout.Horizontal || section.items.isEmpty()) {
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:sec:${section.id}"),
            contentType = "section-horizontal",
            layout = layout,
            animation = animation,
        ) {
            if (hasHeader) {
                ShelfHeaderRow(
                    title = section.title,
                    subtitle = section.subtitle,
                    onMore = onMoreClick,
                    onMoreLongClick = onMoreLongClick,
                    topPadding = headerTopPadding,
                )
            }
            if (section.items.isNotEmpty()) {
                SectionHorizontalCarousel(
                    section = section,
                    extensionId = extensionId,
                    extensionPackageId = extensionPackageId,
                    session = session,
                    actions = actions,
                    topPadding = if (hasHeader) 2.dp else 8.dp,
                )
            }
        }
        return
    }

    if (hasHeader) {
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:sec-hdr:${section.id}"),
            contentType = "section-header",
            layout = layout,
            animation = animation,
        ) {
            ShelfHeaderRow(
                title = section.title,
                subtitle = section.subtitle,
                onMore = onMoreClick,
                onMoreLongClick = onMoreLongClick,
                topPadding = headerTopPadding,
            )
        }
    }
    val columns = layout.sectionGridColumns.coerceAtLeast(1)
    var rowStart = 0
    while (rowStart < section.items.size) {
        val rowEnd = minOf(rowStart + columns, section.items.size)
        val rowItems = section.items.subList(rowStart, rowEnd)
        val isFirstRow = rowStart == 0
        val isLastRow = rowEnd >= section.items.size
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:sec-grid:${section.id}:${rowItems.first().id}:$columns"),
            contentType = "section-grid-row-$columns",
            layout = layout,
            animation = animation,
        ) {
            ShelfCompactGridRow(
                rowItems = rowItems,
                columns = columns,
                startNumber = null,
                topPadding = if (isFirstRow && !hasHeader && suppressTopPadding) 0.dp else if (isFirstRow) 4.dp else 3.dp,
                bottomPadding = if (isLastRow) 8.dp else 3.dp,
                queueTracks = null,
                queueTitle = section.title,
                shelfMore = section.more,
                extensionId = extensionId,
                extensionPackageId = extensionPackageId,
                session = session,
                actions = actions,
            )
        }
        rowStart = rowEnd
    }
}

private fun MaterialGroupScope.emitTrackListFeedCards(
    keyPrefix: String,
    shelf: FeedItem.TrackList,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    suppressTopPadding: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
) {
    val hasHeader = shelf.title.isNotBlank() || !shelf.subtitle.isNullOrBlank() || shelf.tracks.isNotEmpty() || shelf.more != null
    if (!hasHeader && shelf.tracks.isEmpty()) return
    val headerTopPadding = if (suppressTopPadding) 0.dp else 12.dp

    if (shelf.layout == FeedItem.Layout.Horizontal || shelf.tracks.isEmpty()) {
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:tl:${shelf.id}"),
            contentType = "tracklist-horizontal",
            layout = layout,
            animation = animation,
        ) {
            if (hasHeader) {
                TrackListShelfHeader(
                    shelf = shelf,
                    actions = actions,
                    topPadding = headerTopPadding,
                )
            }
            if (shelf.tracks.isNotEmpty()) {
                ThreeTracksHorizontalCarousel(
                    shelf = shelf,
                    extensionId = extensionId,
                    extensionPackageId = extensionPackageId,
                    session = session,
                    actions = actions,
                    topPadding = if (hasHeader) 0.dp else 4.dp,
                )
            }
        }
        return
    }

    if (hasHeader) {
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:tl-hdr:${shelf.id}"),
            contentType = "tracklist-header",
            layout = layout,
            animation = animation,
        ) {
            TrackListShelfHeader(
                shelf = shelf,
                actions = actions,
                topPadding = headerTopPadding,
            )
        }
    }
    val columns = layout.trackListGridColumns
    if (columns >= 2) {
        var rowStart = 0
        while (rowStart < shelf.tracks.size) {
            val rowEnd = minOf(rowStart + columns, shelf.tracks.size)
            val rowItems = shelf.tracks.subList(rowStart, rowEnd)
            val isFirstRow = rowStart == 0
            val isLastRow = rowEnd >= shelf.tracks.size
            val rowNumberStart = rowStart + 1
            animatedFeedCard(
                key = animation.keys.next("$keyPrefix:tl-grid:${shelf.id}:${rowItems.first().id}:$columns"),
                contentType = "tracklist-grid-row-$columns",
                layout = layout,
                animation = animation,
            ) {
                ShelfCompactGridRow(
                    rowItems = rowItems,
                    columns = columns,
                    startNumber = rowNumberStart,
                    topPadding = if (isFirstRow && !hasHeader && suppressTopPadding) 0.dp else if (isFirstRow) 4.dp else 3.dp,
                    bottomPadding = if (isLastRow) 8.dp else 3.dp,
                    queueTracks = shelf.tracks,
                    queueTitle = shelf.title,
                    shelfMore = shelf.more,
                    extensionId = extensionId,
                    extensionPackageId = extensionPackageId,
                    session = session,
                    actions = actions,
                )
            }
            rowStart = rowEnd
        }
        return
    }
    shelf.tracks.forEachIndexed { trackIdx, track ->
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:tl:${shelf.id}:${track.id}"),
            contentType = "tracklist-row",
            layout = layout,
            animation = animation,
        ) {
            MediaRowItem(
                item = track,
                extensionPackageId = extensionPackageId,
                isPlaying = isItemCurrentlyPlaying(session, extensionId, track),
                number = trackIdx + 1,
                onClick = { actions.clickItem(track, shelf.tracks, trackIdx, shelf.title, shelf.more) },
                onMoreClick = { actions.onItemMore(track) },
            )
        }
    }
}

@Composable
private fun ShelfCompactGridRow(
    rowItems: List<MediaItem>,
    columns: Int,
    startNumber: Int?,
    topPadding: Dp,
    bottomPadding: Dp,
    queueTracks: List<Track>?,
    queueTitle: String,
    shelfMore: FeedRef?,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
) {
    WeightedGridRow(
        rowItems = rowItems,
        columns = columns,
        horizontalGap = SectionGridGap,
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = topPadding, bottom = bottomPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) { i, item ->
        val number = startNumber?.plus(i)
        val trackIdx = if (item is Track && queueTracks != null && startNumber != null) {
            (startNumber - 1) + i
        } else {
            null
        }
        MediaGridTile(
            item = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isItemCurrentlyPlaying(session, extensionId, item),
            number = number,
            onClick = { actions.clickItem(item, queueTracks, trackIdx, queueTitle, shelfMore) },
            onLongClick = { actions.onItemMore(item) },
        )
    }
}

@Composable
private fun TrackListShelfHeader(
    shelf: FeedItem.TrackList,
    actions: FeedActions,
    topPadding: Dp = 12.dp,
) {
    ShelfHeaderRow(
        title = shelf.title,
        subtitle = shelf.subtitle,
        onShuffle = shelf.tracks.takeIf { it.isNotEmpty() }?.let { tracks ->
            { actions.playTracks(tracks, 0, shelf.title, shuffle = true, shelf.more) }
        },
        onMore = shelf.more?.let { ref ->
            { actions.openFeed(ref, shelf.title, shelf.subtitle) }
        },
        onMoreLongClick = shelf.more?.let { ref ->
            { actions.onFeedMore(ref, shelf.title, shelf.subtitle) }
        },
        topPadding = topPadding,
    )
}

private fun MaterialGroupScope.emitCategoriesFeedCards(
    keyPrefix: String,
    shelf: FeedItem.Categories,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    suppressTopPadding: Boolean,
    extensionPackageId: String?,
    actions: FeedActions,
) {
    val hasHeader = shelf.title.isNotBlank() || !shelf.subtitle.isNullOrBlank() || shelf.more != null
    if (!hasHeader && shelf.categories.isEmpty()) return
    val headerTopPadding = if (suppressTopPadding) 0.dp else 12.dp
    val onMoreClick = shelf.more?.let { ref ->
        { actions.openFeed(ref, shelf.title, shelf.subtitle) }
    }
    val onMoreLongClick = shelf.more?.let { ref ->
        { actions.onFeedMore(ref, shelf.title, shelf.subtitle) }
    }

    if (shelf.layout == FeedItem.Layout.Horizontal || shelf.categories.isEmpty()) {
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:cats:${shelf.id}"),
            contentType = "categories-horizontal",
            layout = layout,
            animation = animation,
        ) {
            if (hasHeader) {
                ShelfHeaderRow(
                    title = shelf.title,
                    subtitle = shelf.subtitle,
                    onMore = onMoreClick,
                    onMoreLongClick = onMoreLongClick,
                    topPadding = headerTopPadding,
                )
            }
            if (shelf.categories.isNotEmpty()) {
                CategoriesHorizontalRow(
                    shelf = shelf,
                    extensionPackageId = extensionPackageId,
                    actions = actions,
                    topPadding = if (hasHeader) 4.dp else 8.dp,
                )
            }
        }
        return
    }

    if (hasHeader) {
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:cats-hdr:${shelf.id}"),
            contentType = "categories-header",
            layout = layout,
            animation = animation,
        ) {
            ShelfHeaderRow(
                title = shelf.title,
                subtitle = shelf.subtitle,
                onMore = onMoreClick,
                onMoreLongClick = onMoreLongClick,
                topPadding = headerTopPadding,
            )
        }
    }
    val columns = layout.shelfCategoryGridColumns.coerceAtLeast(1)
    var rowStart = 0
    while (rowStart < shelf.categories.size) {
        val rowEnd = minOf(rowStart + columns, shelf.categories.size)
        val rowItems = shelf.categories.subList(rowStart, rowEnd)
        val isFirstRow = rowStart == 0
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:cats-grid:${shelf.id}:${rowItems.first().id}:$columns"),
            contentType = "categories-grid-row-$columns",
            layout = layout,
            animation = animation,
        ) {
            FeedCategoryGridRow(
                rowItems = rowItems,
                columns = columns,
                topPadding = if (isFirstRow && !hasHeader && suppressTopPadding) 0.dp else 4.dp,
                extensionPackageId = extensionPackageId,
                actions = actions,
            )
        }
        rowStart = rowEnd
    }
}

@Composable
private fun RenderSingleMediaFeedItem(
    item: MediaItem,
    index: Int,
    trackQueueForRows: List<Track>?,
    trackIndex: Int?,
    numberedMediaRows: Boolean,
    suppressVideoCards: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    wideTrackColumns: WideTrackRowColumns? = null,
) {
    val isPlaying = isItemCurrentlyPlaying(session, extensionId, item)
    val isVideoTrack = isVideoFeedTrack(item, suppressVideoCards)
    val trackIdx = if (item is Track && trackQueueForRows != null) trackIndex else null

    if (isVideoTrack && item is Track) {
        VideoItemCard(
            track = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            onClick = { actions.clickItem(item, trackQueueForRows, trackIdx) },
            onMoreClick = { actions.onItemMore(item) },
        )
        return
    }

    val rowNumber = if (numberedMediaRows && item is Track) (trackIdx ?: index) + 1 else null
    MediaRowItem(
        item = item,
        extensionPackageId = extensionPackageId,
        isPlaying = isPlaying,
        number = rowNumber,
        wideTrackColumns = wideTrackColumns,
        onClick = { actions.clickItem(item, trackQueueForRows, trackIdx) },
        onInlinePlayClick = if (item !is Track) {
            { actions.onInlinePlay(item) }
        } else {
            null
        },
        onMoreClick = { actions.onItemMore(item) },
    )
}

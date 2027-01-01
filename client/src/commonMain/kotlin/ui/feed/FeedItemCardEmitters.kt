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
import dev.brahmkshatriya.echo.models.CategoryStyle
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaCardStyle
import dev.brahmkshatriya.echo.models.SectionLayout
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.categories
import dev.brahmkshatriya.echo.models.mediaCards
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

internal fun isPureNonTrackMediaRun(items: List<FeedItem>, startIndex: Int, endExclusive: Int): Boolean {
    for (i in startIndex until endExclusive) {
        if ((items[i] as FeedItem.Media).item is Track) return false
    }
    return true
}

internal fun computeWideTrackRowColumns(
    cards: List<FeedItem.Media>,
): WideTrackRowColumns? {
    var hasAlbum = false
    var hasPlays = false
    var hasDuration = false
    for ((item) in cards) {
        val track = item as? Track ?: continue
        if (!track.album?.title.isNullOrBlank()) hasAlbum = true
        if ((track.plays ?: 0L) > 0L) hasPlays = true
        if ((track.durationMs ?: 0L) > 0L) hasDuration = true
        if (hasAlbum && hasPlays && hasDuration) break
    }
    val cols = WideTrackRowColumns(showAlbum = hasAlbum, showPlays = hasPlays, showDuration = hasDuration)
    return cols.takeIf { it.hasAny }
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

internal fun MaterialGroupScope.emitMediaStyleGridRun(
    keyPrefix: String,
    cards: List<FeedItem.Media>,
    startFlatIndex: Int,
    style: MediaCardStyle,
    columns: Int,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    numbered: Boolean,
    trackQueueForRows: List<Track>?,
    trackIndexByItemIndex: IntArray?,
    queueTitle: String?,
    shelfMore: FeedRef?,
    suppressTopPadding: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    subtitleContext: LocalTransformSubtitleContext? = null,
) {
    val safeCols = columns.coerceAtLeast(1)
    if (safeCols == 1 && style == MediaCardStyle.Wide) {
        cards.forEachIndexed { localIdx, card ->
            val flatIdx = startFlatIndex + localIdx
            val mediaItem = card.item
            val rowKey = animation.keys.next("$keyPrefix:single:Wide:${card.id}")
            animatedFeedCard(
                key = rowKey,
                contentType = "media-single-Wide",
                layout = layout,
                animation = animation,
            ) {
                val isPlaying = isItemCurrentlyPlaying(session, extensionId, mediaItem)
                val queueIdx = when {
                    mediaItem !is Track || trackQueueForRows == null -> null
                    trackIndexByItemIndex != null -> trackIndexByItemIndex.getOrNull(flatIdx)?.takeIf { it >= 0 }
                    else -> localIdx
                }
                val number = card.rank ?: if (numbered) localIdx + 1 else null
                val onClick = {
                    actions.clickItem(
                        item = mediaItem,
                        queueTracks = trackQueueForRows,
                        trackIndex = queueIdx,
                        queueTitle = queueTitle,
                        shelfMore = shelfMore,
                    )
                }
                val onMore = { actions.onItemMore(mediaItem) }
                WideMediaCard(
                    card = card,
                    extensionPackageId = extensionPackageId,
                    isPlaying = isPlaying,
                    actions = actions,
                    number = number,
                    compact = false,
                    horizontalLayout = false,
                    subtitleContext = subtitleContext,
                    onClick = onClick,
                    onMoreClick = onMore,
                )
            }
        }
        return
    }

    val gap = when (style) {
        MediaCardStyle.Tile -> TileGridGap
        MediaCardStyle.Wide -> 4.dp
        MediaCardStyle.Rich -> WideVideoGridGap
        MediaCardStyle.Row -> SectionGridGap
        else -> WideMediaGridGap
    }
    val horizontalPad = when (style) {
        MediaCardStyle.Rich, MediaCardStyle.Tile, MediaCardStyle.Portrait -> 12.dp
        else -> 8.dp
    }
    val contentType = "media-grid-${style.name}-$safeCols"
    var rowStart = 0
    while (rowStart < cards.size) {
        val rowEnd = minOf(rowStart + safeCols, cards.size)
        val rowCards = cards.subList(rowStart, rowEnd)
        val firstRow = rowStart == 0
        val lastRow = rowEnd >= cards.size
        val rowTopPad = when {
            firstRow && suppressTopPadding -> 0.dp
            firstRow -> 8.dp
            style == MediaCardStyle.Rich -> 6.dp
            else -> 4.dp
        }
        val rowBottomPad = when {
            lastRow -> 12.dp
            style == MediaCardStyle.Rich -> 6.dp
            else -> 4.dp
        }
        val baseRowOffset = rowStart
        val rowKey = animation.keys.next(
            "$keyPrefix:grid:${style.name}:${rowCards.first().id}:$safeCols",
        )
        animatedFeedCard(
            key = rowKey,
            contentType = contentType,
            layout = layout,
            animation = animation,
        ) {
            WeightedGridRow(
                rowItems = rowCards,
                columns = safeCols,
                horizontalGap = gap,
                contentPadding = PaddingValues(
                    start = horizontalPad,
                    end = horizontalPad,
                    top = rowTopPad,
                    bottom = rowBottomPad,
                ),
                verticalAlignment = if (style == MediaCardStyle.Row) Alignment.CenterVertically else Alignment.Top,
            ) { colIdx, card ->
                val localIdx = baseRowOffset + colIdx
                val flatIdx = startFlatIndex + localIdx
                val mediaItem = card.item
                val isPlaying = isItemCurrentlyPlaying(session, extensionId, mediaItem)
                val queueIdx = when {
                    mediaItem !is Track || trackQueueForRows == null -> null
                    trackIndexByItemIndex != null -> trackIndexByItemIndex.getOrNull(flatIdx)?.takeIf { it >= 0 }
                    else -> localIdx
                }
                val number = card.rank ?: if (numbered) localIdx + 1 else null
                val onClick = {
                    actions.clickItem(
                        item = mediaItem,
                        queueTracks = trackQueueForRows,
                        trackIndex = queueIdx,
                        queueTitle = queueTitle,
                        shelfMore = shelfMore,
                    )
                }
                val onMore = { actions.onItemMore(mediaItem) }
                RenderMediaGridCell(
                    card = card,
                    style = style,
                    safeCols = safeCols,
                    number = number,
                    numbered = numbered,
                    isPlaying = isPlaying,
                    extensionId = extensionId,
                    extensionPackageId = extensionPackageId,
                    session = session,
                    actions = actions,
                    subtitleContext = subtitleContext,
                    onClick = onClick,
                    onMore = onMore,
                )
            }
        }
        rowStart = rowEnd
    }
}

@Composable
private fun RenderMediaGridCell(
    card: FeedItem.Media,
    style: MediaCardStyle,
    safeCols: Int,
    number: Int?,
    numbered: Boolean,
    isPlaying: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    subtitleContext: LocalTransformSubtitleContext?,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val mediaItem = card.item
    when (style) {
        MediaCardStyle.Row -> MediaGridTile(
            item = mediaItem,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            number = number,
            onClick = onClick,
            onLongClick = onMore,
        )
        MediaCardStyle.Tile -> MediaTileCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            number = number,
            onClick = { if (mediaItem is Track) onClick() else actions.onInlinePlay(mediaItem) },
            onMoreClick = onMore,
        )
        MediaCardStyle.Portrait -> MediaPortraitCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            number = number,
            onClick = onClick,
            onMoreClick = onMore,
        )
        MediaCardStyle.Wide -> WideMediaCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            actions = actions,
            number = number,
            compact = safeCols >= 2,
            horizontalLayout = false,
            subtitleContext = subtitleContext,
            onClick = onClick,
            onMoreClick = onMore,
        )
        MediaCardStyle.Rich -> RichMediaCard(
            card = card,
            extensionId = extensionId,
            extensionPackageId = extensionPackageId,
            session = session,
            isPlaying = isPlaying,
            actions = actions,
            number = number,
            numberedTracks = numbered,
            onClick = onClick,
            onMoreClick = onMore,
        )
        MediaCardStyle.Square, MediaCardStyle.Auto -> MediaFeedGridCard(
            item = mediaItem,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            subtitleContext = subtitleContext,
            onClick = onClick,
            onMoreClick = onMore,
        )
    }
}

internal fun MaterialGroupScope.emitCategoryGridRun(
    keyPrefix: String,
    categories: List<FeedItem.Category>,
    sectionCategoryStyle: CategoryStyle,
    sectionLayout: SectionLayout,
    columns: Int,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    suppressTopPadding: Boolean,
    atFeedStart: Boolean = false,
    extensionPackageId: String?,
    actions: FeedActions,
) {
    val safeCols = columns.coerceAtLeast(1)
    var rowStart = 0
    while (rowStart < categories.size) {
        val rowEnd = minOf(rowStart + safeCols, categories.size)
        val rowItems = categories.subList(rowStart, rowEnd)
        val firstRow = rowStart == 0
        val lastRow = rowEnd >= categories.size
        val rowTopPad = when {
            firstRow && suppressTopPadding -> 0.dp
            firstRow && atFeedStart -> 12.dp
            else -> 4.dp
        }
        val rowBottomPad = if (lastRow) 8.dp else 4.dp
        val rowKey = animation.keys.next("$keyPrefix:cat-grid:${rowItems.first().id}:$safeCols")
        animatedFeedCard(
            key = rowKey,
            contentType = "category-grid-row-$safeCols",
            layout = layout,
            animation = animation,
        ) {
            WeightedGridRow(
                rowItems = rowItems,
                columns = safeCols,
                horizontalGap = WideMediaGridGap,
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = rowTopPad,
                    bottom = rowBottomPad,
                ),
            ) { _, cat ->
                val catStyle = resolveCategoryStyle(cat, sectionCategoryStyle, sectionLayout)
                CategoryCard(
                    category = cat,
                    style = catStyle,
                    extensionPackageId = extensionPackageId,
                    onClick = { actions.openCategory(cat) },
                    onLongClick = { actions.onCategoryMore(cat) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        rowStart = rowEnd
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
    atFeedStart: Boolean = false,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    wideTrackColumns: WideTrackRowColumns? = null,
    onRefreshFeed: (() -> Unit)? = null,
    subtitleContext: LocalTransformSubtitleContext? = null,
) {
    when (feedItem) {
        is FeedItem.Media -> animatedFeedCard(
            key = animation.keys.next("$keyPrefix:${feedItem.id}"),
            contentType = "media-${feedItem.item::class.simpleName}",
            layout = layout,
            animation = animation,
        ) {
            val resolvedStyle = resolveStandaloneMediaStyle(
                card = feedItem,
                isPureNonTrackRun = false,
                suppressVideoCards = suppressVideoCards,
                numberedMediaRows = numberedMediaRows,
            )
            RenderSingleMediaCard(
                card = feedItem,
                style = resolvedStyle,
                index = index,
                trackQueueForRows = trackQueueForRows,
                trackIndex = trackIndexByItemIndex?.getOrNull(index)?.takeIf { it >= 0 },
                numberedMediaRows = numberedMediaRows,
                wideTrackColumns = wideTrackColumns,
                isWideDesktopWidth = layout.isWideDesktopWidth,
                extensionId = extensionId,
                extensionPackageId = extensionPackageId,
                session = session,
                actions = actions,
                subtitleContext = subtitleContext,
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
            atFeedStart = atFeedStart,
            extensionPackageId = extensionPackageId,
            actions = actions,
        )
        is FeedItem.Section -> emitSectionFeedCards(
            keyPrefix = keyPrefix,
            section = feedItem,
            layout = layout,
            animation = animation,
            suppressTopPadding = suppressTopPadding,
            atFeedStart = atFeedStart,
            extensionId = extensionId,
            extensionPackageId = extensionPackageId,
            session = session,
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
    atFeedStart: Boolean,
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
        val catStyle = resolveCategoryStyle(category, CategoryStyle.Auto, SectionLayout.Vertical)
        CategoryCard(
            category = category,
            style = catStyle,
            extensionPackageId = extensionPackageId,
            onClick = { actions.openCategory(category) },
            onLongClick = { actions.onCategoryMore(category) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    top = when {
                        suppressTopPadding -> 0.dp
                        atFeedStart -> 12.dp
                        else -> 4.dp
                    },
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
    atFeedStart: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
) {
    val mediaCards = section.mediaCards()
    val categoryCards = section.categories()
    val pureTracks = section.pureTracksOrNull()
    val resolvedMediaStyle = resolveSectionMediaStyle(section, mediaCards)
    val showShuffle = pureTracks != null &&
        pureTracks.isNotEmpty() &&
        (resolvedMediaStyle == MediaCardStyle.Row || section.numbered)
    val hasHeader = section.title.isNotBlank() ||
        !section.subtitle.isNullOrBlank() ||
        section.more != null ||
        showShuffle
    if (!hasHeader && section.items.isEmpty()) return

    val headerTopPadding = if (suppressTopPadding) 0.dp else 12.dp
    val onMoreClick = section.more?.let { ref ->
        { actions.openFeed(ref, section.title, section.subtitle) }
    }
    val onMoreLongClick = section.more?.let { ref ->
        { actions.onFeedMore(ref, section.title, section.subtitle) }
    }
    val onShuffleClick = if (showShuffle) {
        { actions.playTracks(pureTracks, 0, section.title, shuffle = true, shelfMore = section.more) }
    } else {
        null
    }

    when (val secLayout = section.layout) {
        is SectionLayout.Horizontal -> {
            animatedFeedCard(
                key = animation.keys.next("$keyPrefix:sec:${section.id}"),
                contentType = "section-horizontal-${resolvedMediaStyle.name}-${secLayout.rows}",
                layout = layout,
                animation = animation,
            ) {
                if (hasHeader) {
                    ShelfHeaderRow(
                        title = section.title,
                        subtitle = section.subtitle,
                        onShuffle = onShuffleClick,
                        onMore = onMoreClick,
                        onMoreLongClick = onMoreLongClick,
                        topPadding = headerTopPadding,
                    )
                }
                if (categoryCards.isNotEmpty()) {
                    SectionCategoriesHorizontalCarousel(
                        section = section,
                        categories = categoryCards,
                        rows = secLayout.rows,
                        extensionPackageId = extensionPackageId,
                        actions = actions,
                        topPadding = if (hasHeader) 4.dp else 12.dp,
                    )
                }
                if (mediaCards.isNotEmpty()) {
                    SectionMediaHorizontalCarousel(
                        section = section,
                        mediaCards = mediaCards,
                        resolvedStyle = resolvedMediaStyle,
                        rows = secLayout.rows,
                        queueTracks = pureTracks,
                        extensionId = extensionId,
                        extensionPackageId = extensionPackageId,
                        session = session,
                        actions = actions,
                        topPadding = if (hasHeader) 4.dp else 12.dp,
                    )
                }
            }
        }
        SectionLayout.Grid -> {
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
                        onShuffle = onShuffleClick,
                        onMore = onMoreClick,
                        onMoreLongClick = onMoreLongClick,
                        topPadding = headerTopPadding,
                    )
                }
            }
            if (categoryCards.isNotEmpty()) {
                val firstCatStyle = resolveCategoryStyle(categoryCards.first(), section.categoryStyle, secLayout)
                val wideRun = isWideCategoryRun(categoryCards, firstCatStyle)
                emitCategoryGridRun(
                    keyPrefix = "$keyPrefix:sec:${section.id}",
                    categories = categoryCards,
                    sectionCategoryStyle = section.categoryStyle,
                    sectionLayout = secLayout,
                    columns = layout.categoryGridColumnsFor(firstCatStyle, wide = wideRun),
                    layout = layout,
                    animation = animation,
                    suppressTopPadding = !hasHeader && suppressTopPadding,
                    atFeedStart = !hasHeader && atFeedStart,
                    extensionPackageId = extensionPackageId,
                    actions = actions,
                )
            }
            if (mediaCards.isNotEmpty()) {
                emitMediaStyleGridRun(
                    keyPrefix = "$keyPrefix:sec:${section.id}",
                    cards = mediaCards,
                    startFlatIndex = 0,
                    style = resolvedMediaStyle,
                    columns = layout.gridColumnsFor(resolvedMediaStyle),
                    layout = layout,
                    animation = animation,
                    numbered = section.numbered,
                    trackQueueForRows = pureTracks,
                    trackIndexByItemIndex = null,
                    queueTitle = section.title,
                    shelfMore = section.more,
                    suppressTopPadding = !hasHeader && suppressTopPadding,
                    extensionId = extensionId,
                    extensionPackageId = extensionPackageId,
                    session = session,
                    actions = actions,
                )
            }
        }
        SectionLayout.Vertical -> {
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
                        onShuffle = onShuffleClick,
                        onMore = onMoreClick,
                        onMoreLongClick = onMoreLongClick,
                        topPadding = headerTopPadding,
                    )
                }
            }
            if (categoryCards.isNotEmpty()) {
                val firstCatStyle = resolveCategoryStyle(categoryCards.first(), section.categoryStyle, secLayout)
                val wideRun = isWideCategoryRun(categoryCards, firstCatStyle)
                val catCols = if (layout.isWideDesktopWidth) {
                    layout.categoryGridColumnsFor(firstCatStyle, wide = wideRun)
                } else {
                    1
                }
                emitCategoryGridRun(
                    keyPrefix = "$keyPrefix:sec:${section.id}",
                    categories = categoryCards,
                    sectionCategoryStyle = section.categoryStyle,
                    sectionLayout = secLayout,
                    columns = catCols,
                    layout = layout,
                    animation = animation,
                    suppressTopPadding = !hasHeader && suppressTopPadding,
                    atFeedStart = !hasHeader && atFeedStart,
                    extensionPackageId = extensionPackageId,
                    actions = actions,
                )
            }
            if (mediaCards.isNotEmpty()) {
                emitSectionVerticalMediaCards(
                    keyPrefix = keyPrefix,
                    section = section,
                    mediaCards = mediaCards,
                    resolvedMediaStyle = resolvedMediaStyle,
                    pureTracks = pureTracks,
                    hasHeader = hasHeader,
                    layout = layout,
                    animation = animation,
                    suppressTopPadding = suppressTopPadding,
                    extensionId = extensionId,
                    extensionPackageId = extensionPackageId,
                    session = session,
                    actions = actions,
                )
            }
        }
    }
}

private fun MaterialGroupScope.emitSectionVerticalMediaCards(
    keyPrefix: String,
    section: FeedItem.Section,
    mediaCards: List<FeedItem.Media>,
    resolvedMediaStyle: MediaCardStyle,
    pureTracks: List<Track>?,
    hasHeader: Boolean,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    suppressTopPadding: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
) {
    // Prevent Square / Tile / Portrait from ever stretching into giant desktop billboards in Vertical
    val isPosterOnly = resolvedMediaStyle == MediaCardStyle.Square ||
        resolvedMediaStyle == MediaCardStyle.Tile ||
        resolvedMediaStyle == MediaCardStyle.Portrait
    if (isPosterOnly) {
        emitMediaStyleGridRun(
            keyPrefix = "$keyPrefix:sec:${section.id}",
            cards = mediaCards,
            startFlatIndex = 0,
            style = resolvedMediaStyle,
            columns = layout.gridColumnsFor(resolvedMediaStyle),
            layout = layout,
            animation = animation,
            numbered = section.numbered,
            trackQueueForRows = pureTracks,
            trackIndexByItemIndex = null,
            queueTitle = section.title,
            shelfMore = section.more,
            suppressTopPadding = !hasHeader && suppressTopPadding,
            extensionId = extensionId,
            extensionPackageId = extensionPackageId,
            session = session,
            actions = actions,
        )
        return
    }
    val wideColumns = if (resolvedMediaStyle == MediaCardStyle.Row && layout.useWideTrackTable) {
        computeWideTrackRowColumns(mediaCards)
    } else {
        null
    }
    mediaCards.forEachIndexed { idx, card ->
        val cardStyle = resolveSectionCardStyle(card, resolvedMediaStyle)
        val topPad = when (idx) {
            0 if !hasHeader && suppressTopPadding -> 0.dp
            0 if hasHeader -> 4.dp
            else -> 6.dp
        }
        val bottomPad = if (idx == mediaCards.lastIndex) 12.dp else 6.dp
        animatedFeedCard(
            key = animation.keys.next("$keyPrefix:sec:${section.id}:${card.id}"),
            contentType = "section-v-${cardStyle.name}",
            layout = layout,
            animation = animation,
        ) {
            RenderSectionVerticalCard(
                section = section,
                card = card,
                cardStyle = cardStyle,
                idx = idx,
                pureTracks = pureTracks,
                wideColumns = wideColumns,
                isWideDesktopWidth = layout.isWideDesktopWidth,
                extensionId = extensionId,
                extensionPackageId = extensionPackageId,
                session = session,
                actions = actions,
                richCardPadding = PaddingValues(start = 12.dp, end = 12.dp, top = topPad, bottom = bottomPad),
            )
        }
    }
}

@Composable
private fun RenderSectionVerticalCard(
    section: FeedItem.Section,
    card: FeedItem.Media,
    cardStyle: MediaCardStyle,
    idx: Int,
    pureTracks: List<Track>?,
    wideColumns: WideTrackRowColumns?,
    isWideDesktopWidth: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    richCardPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
) {
    val number = card.rank ?: if (section.numbered) idx + 1 else null
    val trackIdx = if (card.item is Track && pureTracks != null) idx else null
    val playing = isItemCurrentlyPlaying(session, extensionId, card.item)
    val onClick = {
        actions.clickItem(
            item = card.item,
            queueTracks = pureTracks,
            trackIndex = trackIdx,
            queueTitle = section.title,
            shelfMore = section.more,
        )
    }
    val onMore = { actions.onItemMore(card.item) }
    when (cardStyle) {
        MediaCardStyle.Wide -> WideMediaCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = playing,
            actions = actions,
            number = number,
            horizontalLayout = isWideDesktopWidth,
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
            onClick = onClick,
            onMoreClick = onMore,
            modifier = Modifier.padding(richCardPadding),
        )
        else -> MediaRowItem(
            item = card.item,
            extensionPackageId = extensionPackageId,
            isPlaying = playing,
            number = number,
            wideTrackColumns = wideColumns,
            onClick = onClick,
            onInlinePlayClick = if (card.item !is Track) {
                { actions.onInlinePlay(card.item) }
            } else {
                null
            },
            onMoreClick = onMore,
        )
    }
}

@Composable
private fun RenderSingleMediaCard(
    card: FeedItem.Media,
    style: MediaCardStyle,
    index: Int,
    trackQueueForRows: List<Track>?,
    trackIndex: Int?,
    numberedMediaRows: Boolean,
    isWideDesktopWidth: Boolean,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    wideTrackColumns: WideTrackRowColumns? = null,
    subtitleContext: LocalTransformSubtitleContext? = null,
) {
    val item = card.item
    val isPlaying = isItemCurrentlyPlaying(session, extensionId, item)
    val trackIdx = if (item is Track && trackQueueForRows != null) trackIndex else null
    val onClick = { actions.clickItem(item, trackQueueForRows, trackIdx) }
    val onMore = { actions.onItemMore(item) }
    val rowNumber = card.rank ?: if (numberedMediaRows && item is Track) (trackIdx ?: index) + 1 else null

    when (style) {
        MediaCardStyle.Wide -> WideMediaCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            actions = actions,
            number = rowNumber,
            horizontalLayout = isWideDesktopWidth,
            subtitleContext = subtitleContext,
            onClick = onClick,
            onMoreClick = onMore,
        )
        MediaCardStyle.Rich -> RichMediaCard(
            card = card,
            extensionId = extensionId,
            extensionPackageId = extensionPackageId,
            session = session,
            isPlaying = isPlaying,
            actions = actions,
            number = rowNumber,
            onClick = onClick,
            onMoreClick = onMore,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        MediaCardStyle.Tile -> MediaTileCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            number = rowNumber,
            onClick = { if (item is Track) onClick() else actions.onInlinePlay(item) },
            onMoreClick = onMore,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        MediaCardStyle.Portrait -> MediaPortraitCard(
            card = card,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            number = rowNumber,
            onClick = onClick,
            onMoreClick = onMore,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        MediaCardStyle.Square -> MediaFeedGridCard(
            item = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            subtitleContext = subtitleContext,
            onClick = onClick,
            onMoreClick = onMore,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        MediaCardStyle.Row, MediaCardStyle.Auto -> MediaRowItem(
            item = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            number = rowNumber,
            wideTrackColumns = wideTrackColumns,
            subtitleContext = subtitleContext,
            onClick = onClick,
            onInlinePlayClick = if (item !is Track) {
                { actions.onInlinePlay(item) }
            } else {
                null
            },
            onMoreClick = onMore,
        )
    }
}

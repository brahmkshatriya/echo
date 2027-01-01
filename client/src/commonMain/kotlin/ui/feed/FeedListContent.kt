package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupScope
import dev.brahmkshatriya.echo.app.ui.components.listHeader
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.models.FeedFilter
import dev.brahmkshatriya.echo.models.FeedFilterGroup
import dev.brahmkshatriya.echo.models.FeedFilterOption
import dev.brahmkshatriya.echo.models.CategoryStyle
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.MediaCardStyle
import dev.brahmkshatriya.echo.models.SectionLayout
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track

private val FeedNonFirstTabsTopPadding: Dp = 8.dp

internal class FeedKeyDeduplicator {
    private val counts = HashMap<String, Int>()

    fun next(baseKey: String): String {
        val count = counts[baseKey] ?: 0
        counts[baseKey] = count + 1
        return if (count == 0) baseKey else "$baseKey#$count"
    }
}

internal class FeedCardAnimationContext(
    val tracker: FeedItemEntranceTracker,
) {
    val keys = FeedKeyDeduplicator()
    val emittedKeys = ArrayList<Any>()
}

internal fun MaterialGroupScope.animatedFeedCard(
    key: Any,
    contentType: Any,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    content: @Composable ColumnScope.() -> Unit,
) {
    animation.emittedKeys.add(key)
    card(
        modifier = Modifier.padding(horizontal = FeedCardHorizontalPadding),
        key = key,
        contentType = contentType,
        colors = layout.cardColors,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .feedItemEntrance(key, animation.tracker),
            content = content,
        )
    }
}

internal fun MaterialGroupScope.viewportFillerCard(
    key: Any,
    layout: FeedListLayoutContext,
    minHeight: Dp = FeedGroupEndSpacerHeight,
) {
    card(
        modifier = Modifier.padding(horizontal = FeedCardHorizontalPadding),
        key = key,
        contentType = "feed-viewport-filler",
        colors = layout.cardColors,
        animate = false,
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .fillFeedRemainingViewport(
                    layout = layout,
                    targetKey = key,
                    minHeight = minHeight,
                ),
        )
    }
}

private fun LazyListScope.feedTabsStickyHeader(
    key: Any,
    tabsState: FeedTabsTransitionState,
    layout: FeedListLayoutContext,
    tabs: List<Tab>,
    selectedTabId: String?,
    topPadding: Dp,
    onSelectTab: (Tab) -> Unit,
) {
    listHeader(key, FEED_HEADER_CONTENT_TYPE, layout.pinHeaders) {
        Box(
            (layout.headerPinning?.measureModifier ?: Modifier).stickyHeaderEdgeMask(
                state = layout.listState,
                key = key,
                headerOffset = layout.headerOffset,
            ),
        ) {
            AnimatedFeedTabsBar(
                tabsState = tabsState,
                tabs = tabs,
                selectedTabId = selectedTabId,
                topPadding = topPadding,
                onSelectTab = onSelectTab,
            )
        }
    }
}

internal fun LazyListScope.feedSectionItems(
    keyPrefix: String,
    state: FeedUiState,
    layout: FeedListLayoutContext,
    extensionId: String,
    extensionName: String?,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    onSelectTab: (Tab) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenFilterSort: () -> Unit,
    onClearSortOption: () -> Unit,
    onClearReversed: () -> Unit,
    onRemoveFilterChip: (groupId: String, optionId: String, excluded: Boolean) -> Unit,
    onToggleInlineSingleFilter: (FeedFilterGroup.Single, FeedFilterOption) -> Unit,
    onToggleInlineMultiFilter: (FeedFilterGroup.Multi, FeedFilterOption, Boolean) -> Unit,
    onToggleInlineToggleFilter: (FeedFilterGroup.Toggle) -> Unit,
    onResetFilterAndSort: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    isStartingPlay: Boolean = false,
    isStartingShuffle: Boolean = false,
    sectionHeaderTitle: String? = null,
    numberedMediaRows: Boolean = false,
    suppressVideoCards: Boolean = false,
    showEmptyState: Boolean = true,
    suppressInitialLoading: Boolean = false,
    fillViewport: Boolean = false,
    endSpacerMinHeight: Dp = FeedGroupEndSpacerHeight,
    tabsAreFirstItem: Boolean = true,
    tabsSlotKey: Any = "$keyPrefix:tabs",
    emptyTitle: String = "Nothing here yet",
    emptySubtitle: String? = null,
    onRefreshFeed: (() -> Unit)? = onRetry,
) {
    val tabsState = layout.tabsTransitionState(tabsSlotKey)
    tabsState.recordEmission(state.hasVisibleTabs)
    if (state.hasVisibleTabs || tabsState.keepMountedForExit) {
        feedTabsStickyHeader(
            key = tabsSlotKey,
            tabsState = tabsState,
            layout = layout,
            tabs = state.tabs,
            selectedTabId = state.selectedTabId,
            topPadding = if (tabsAreFirstItem) 0.dp else FeedNonFirstTabsTopPadding,
            onSelectTab = onSelectTab,
        )
    }

    val tabSegment = state.selectedTabId?.takeIf { it.isNotBlank() }?.let { ":tab:$it" }.orEmpty()
    val bodyKeyPrefix = "$keyPrefix$tabSegment"
    val entranceTracker = layout.entranceTracker(keyPrefix)

    val allTracks = state.extractedTracks
    val canPlayTracks = state.buttons.customTracks != null || allTracks.isNotEmpty()
    val hasInlineFilters = (state.buttons.filter as? FeedFilter.Custom)?.groups?.any { it.inline } == true
    val showButtons = (state.buttons.showPlayAndShuffle && canPlayTracks) ||
        state.buttons.showSearch ||
        state.buttons.showFilterOrSort ||
        hasInlineFilters
    val hasActiveFilters = state.hasActiveControls
    val emitButtons = showButtons && (state.displayItems.isNotEmpty() || hasActiveFilters || state.isQueryLoading)
    val showLoadingOnly = !suppressInitialLoading &&
        !state.isRefreshing &&
        (state.isInitialLoading || state.isQueryLoading) &&
        state.displayItems.isEmpty()
    val topError = state.error
    val showErrorOnly = !showLoadingOnly && topError != null && state.displayItems.isEmpty()
    val showEmptyOnly = !showLoadingOnly && !showErrorOnly && state.isEmpty

    if (showEmptyOnly && !showEmptyState && !emitButtons && sectionHeaderTitle == null) {
        entranceTracker.syncWave(
            scopeKey = bodyKeyPrefix,
            layoutConfig = layout.layoutConfigKey,
            itemsRef = state.displayItems,
            currentKeys = emptyList(),
        )
        if (fillViewport) {
            materialGroup(
                lazyListState = layout.listState,
                roundedCornerRadius = FeedCardCornerRadius,
                stickyHeaderOffset = layout.headerOffset,
            ) {
                viewportFillerCard("$keyPrefix:viewport-filler", layout, minHeight = endSpacerMinHeight)
            }
        }
        return
    }

    val animation = FeedCardAnimationContext(entranceTracker)
    materialGroup(
        lazyListState = layout.listState,
        roundedCornerRadius = FeedCardCornerRadius,
        stickyHeaderOffset = layout.headerOffset,
        animateItems = false,
    ) {
        if (!sectionHeaderTitle.isNullOrBlank()) {
            animatedFeedCard(
                key = "$keyPrefix:section-title",
                contentType = "feed-section-title",
                layout = layout,
                animation = animation,
            ) {
                ShelfHeaderRow(title = sectionHeaderTitle)
            }
        }

        if (emitButtons) {
            animatedFeedCard(
                key = "$keyPrefix:buttons",
                contentType = "feed-buttons",
                layout = layout,
                animation = animation,
            ) {
                FeedButtonsBar(
                    buttons = state.buttons,
                    state = state,
                    canPlayTracks = canPlayTracks,
                    onPlayAll = onPlayAll,
                    onShuffleAll = onShuffleAll,
                    isStartingPlay = isStartingPlay || actions.isStartingPlay(),
                    isStartingShuffle = isStartingShuffle || actions.isStartingShuffle(),
                    onToggleSearch = onToggleSearch,
                    onSearchQueryChange = onSearchQueryChange,
                    onSubmitSearch = onSubmitSearch,
                    onOpenFilterSort = onOpenFilterSort,
                    onClearSortOption = onClearSortOption,
                    onClearReversed = onClearReversed,
                    onRemoveFilterChip = onRemoveFilterChip,
                    onToggleInlineSingleFilter = onToggleInlineSingleFilter,
                    onToggleInlineMultiFilter = onToggleInlineMultiFilter,
                    onToggleInlineToggleFilter = onToggleInlineToggleFilter,
                )
            }
        }

        when {
            showLoadingOnly -> emitCenteredStatusCard(
                key = "$bodyKeyPrefix:loading",
                contentType = "feed-loading",
                layout = layout,
                fillViewport = fillViewport,
                animateCard = false,
                animation = null,
            ) {
                FeedLoadingBlock()
            }
            showErrorOnly -> emitCenteredStatusCard(
                key = "$bodyKeyPrefix:error",
                contentType = "feed-error",
                layout = layout,
                fillViewport = fillViewport,
                animateCard = true,
                animation = animation,
            ) {
                FeedExtensionErrorCard(
                    error = topError,
                    extensionId = extensionId,
                    extensionName = extensionName,
                    onRetry = onRetry,
                    actions = actions,
                )
            }
            showEmptyOnly -> emitEmptyStatusCard(
                keyPrefix = bodyKeyPrefix,
                fillerKey = "$keyPrefix:viewport-filler",
                state = state,
                layout = layout,
                animation = animation,
                showEmptyState = showEmptyState,
                fillViewport = fillViewport,
                endSpacerMinHeight = endSpacerMinHeight,
                emptyTitle = emptyTitle,
                emptySubtitle = emptySubtitle,
                onSearchQueryChange = onSearchQueryChange,
                onResetFilterAndSort = onResetFilterAndSort,
                onRetry = onRetry,
            )
            else -> {
                val staleError = state.staleError
                val showStaleBanner = staleError != null && state.displayItems.isNotEmpty()
                if (showStaleBanner) {
                    emitStaleCacheBannerCard(
                        key = "$bodyKeyPrefix:stale-cache-banner",
                        error = staleError,
                        extensionId = extensionId,
                        layout = layout,
                        animation = animation,
                        onRetry = onRetry,
                        actions = actions,
                    )
                }
                emitFeedBodyCards(
                    keyPrefix = bodyKeyPrefix,
                    fillerKey = "$keyPrefix:viewport-filler",
                    endSpacerKey = "$keyPrefix:end-spacer",
                    state = state,
                    allTracks = allTracks,
                    layout = layout,
                    animation = animation,
                    numberedMediaRows = numberedMediaRows,
                    suppressVideoCards = suppressVideoCards,
                    extensionId = extensionId,
                    extensionName = extensionName,
                    extensionPackageId = extensionPackageId,
                    session = session,
                    actions = actions,
                    onLoadMore = onLoadMore,
                    onRefreshFeed = onRefreshFeed,
                    fillViewport = fillViewport,
                    endSpacerMinHeight = endSpacerMinHeight,
                    precededBySectionHeader = !sectionHeaderTitle.isNullOrBlank(),
                    precededByButtons = emitButtons || showStaleBanner,
                )
            }
        }
        entranceTracker.syncWave(
            scopeKey = bodyKeyPrefix,
            layoutConfig = layout.layoutConfigKey,
            itemsRef = state.displayItems,
            currentKeys = animation.emittedKeys,
        )
    }
}

@Composable
private fun FeedExtensionErrorCard(
    error: FeedErrorState,
    extensionId: String,
    extensionName: String?,
    onRetry: () -> Unit,
    actions: FeedActions,
) {
    val ext = LocalExtensionComponent.current.get(extensionId)
    FeedErrorCard(
        error = error,
        extensionName = extensionName,
        activeAccount = ext?.activeAccount,
        onRetry = onRetry,
        onOpenLogin = if (ext != null && ext.authMethods.isNotEmpty()) actions.onOpenLogin else null,
        onOpenPermissions = actions.onOpenPermissions,
        onViewDetails = { actions.onViewError(error.title, error.details) },
    )
}

private fun MaterialGroupScope.emitStaleCacheBannerCard(
    key: Any,
    error: FeedErrorState,
    extensionId: String,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    onRetry: () -> Unit,
    actions: FeedActions,
) {
    animatedFeedCard(
        key = key,
        contentType = "feed-stale-banner",
        layout = layout,
        animation = animation,
    ) {
        val ext = LocalExtensionComponent.current.get(extensionId)
        FeedStaleCacheBanner(
            error = error,
            onRetry = onRetry,
            onOpenLogin = if (ext != null && ext.authMethods.isNotEmpty()) actions.onOpenLogin else null,
            onOpenPermissions = actions.onOpenPermissions,
            onViewDetails = { actions.onViewError(error.title, error.details) },
        )
    }
}

private fun MaterialGroupScope.emitCenteredStatusCard(
    key: Any,
    contentType: Any,
    layout: FeedListLayoutContext,
    fillViewport: Boolean,
    animateCard: Boolean,
    animation: FeedCardAnimationContext?,
    content: @Composable () -> Unit,
) {
    animation?.emittedKeys?.add(key)
    card(
        modifier = Modifier.padding(horizontal = FeedCardHorizontalPadding),
        key = key,
        contentType = contentType,
        colors = layout.cardColors,
        animate = animateCard,
    ) {
        val boxModifier = if (fillViewport) {
            Modifier
                .fillMaxWidth()
                .fillFeedRemainingViewport(
                    layout = layout,
                    targetKey = key,
                    minHeight = 160.dp,
                )
        } else {
            Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp)
        }
        Box(
            modifier = boxModifier,
            contentAlignment = Alignment.Center,
        ) {
            if (animation != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .feedItemEntrance(key, animation.tracker),
                    contentAlignment = Alignment.Center,
                ) {
                    content()
                }
            } else {
                content()
            }
        }
    }
}

private fun MaterialGroupScope.emitEmptyStatusCard(
    keyPrefix: String,
    fillerKey: Any,
    state: FeedUiState,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    showEmptyState: Boolean,
    fillViewport: Boolean,
    endSpacerMinHeight: Dp,
    emptyTitle: String,
    emptySubtitle: String?,
    onSearchQueryChange: (String) -> Unit,
    onResetFilterAndSort: () -> Unit,
    onRetry: () -> Unit,
) {
    if (!showEmptyState) {
        if (fillViewport) viewportFillerCard(fillerKey, layout, minHeight = endSpacerMinHeight)
        return
    }
    emitCenteredStatusCard(
        key = "$keyPrefix:empty",
        contentType = "feed-empty",
        layout = layout,
        fillViewport = fillViewport,
        animateCard = true,
        animation = animation,
    ) {
        val hasQuery = state.searchQuery.isNotBlank()
        val hasFilters = state.hasNonDefaultFilters || state.hasNonDefaultSort
        val title = when {
            hasQuery -> "No matches for \"${state.searchQuery.trim()}\""
            hasFilters -> "No matching items"
            else -> emptyTitle
        }
        val actionLabel = when {
            hasQuery && hasFilters -> "Clear search & filters"
            hasQuery -> "Clear search"
            hasFilters -> "Reset filters"
            else -> "Refresh"
        }
        FeedEmptyState(
            title = title,
            subtitle = if (hasQuery || hasFilters) null else emptySubtitle,
            actionLabel = actionLabel,
            onAction = {
                when {
                    hasQuery && hasFilters -> {
                        onSearchQueryChange("")
                        onResetFilterAndSort()
                    }
                    hasQuery -> onSearchQueryChange("")
                    hasFilters -> onResetFilterAndSort()
                    else -> onRetry()
                }
            },
        )
    }
}

private fun MaterialGroupScope.emitFeedBodyCards(
    keyPrefix: String,
    fillerKey: Any,
    endSpacerKey: Any,
    state: FeedUiState,
    allTracks: List<Track>,
    layout: FeedListLayoutContext,
    animation: FeedCardAnimationContext,
    numberedMediaRows: Boolean,
    suppressVideoCards: Boolean,
    extensionId: String,
    extensionName: String?,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    onLoadMore: () -> Unit,
    onRefreshFeed: (() -> Unit)?,
    fillViewport: Boolean,
    endSpacerMinHeight: Dp,
    precededBySectionHeader: Boolean,
    precededByButtons: Boolean,
) {
    val trackQueueForRows = if (state.buttons.showPlayAndShuffle || numberedMediaRows) allTracks else null
    val trackIndexByItemIndex = if (trackQueueForRows != null) state.extractedTrackIndexByItemIndex else null
    val subtitleContext = state.localSubtitleContext
    val items = state.displayItems
    val hasPrecedingTopCard = precededBySectionHeader || precededByButtons
    var index = 0
    while (index < items.size) {
        val current = items[index]
        if (current is FeedItem.Media) {
            var mediaRunEnd = index + 1
            while (mediaRunEnd < items.size && items[mediaRunEnd] is FeedItem.Media) {
                mediaRunEnd++
            }
            val isPureNonTrack = isPureNonTrackMediaRun(items, index, mediaRunEnd)
            var cursor = index
            while (cursor < mediaRunEnd) {
                val firstCard = items[cursor] as FeedItem.Media
                val resolvedStyle = resolveStandaloneMediaStyle(
                    card = firstCard,
                    isPureNonTrackRun = isPureNonTrack,
                    suppressVideoCards = suppressVideoCards,
                    numberedMediaRows = numberedMediaRows,
                )
                var styleRunEnd = cursor + 1
                while (styleRunEnd < mediaRunEnd) {
                    val nextCard = items[styleRunEnd] as FeedItem.Media
                    val nextStyle = resolveStandaloneMediaStyle(
                        card = nextCard,
                        isPureNonTrackRun = isPureNonTrack,
                        suppressVideoCards = suppressVideoCards,
                        numberedMediaRows = numberedMediaRows,
                    )
                    if (nextStyle != resolvedStyle) break
                    styleRunEnd++
                }

                if (resolvedStyle != MediaCardStyle.Row) {
                    val styleCards = List(styleRunEnd - cursor) { offset ->
                        items[cursor + offset] as FeedItem.Media
                    }
                    emitMediaStyleGridRun(
                        keyPrefix = keyPrefix,
                        cards = styleCards,
                        startFlatIndex = cursor,
                        style = resolvedStyle,
                        columns = layout.gridColumnsFor(resolvedStyle),
                        layout = layout,
                        animation = animation,
                        numbered = numberedMediaRows,
                        trackQueueForRows = trackQueueForRows,
                        trackIndexByItemIndex = trackIndexByItemIndex,
                        queueTitle = null,
                        shelfMore = null,
                        suppressTopPadding = precededByButtons && cursor == 0,
                        extensionId = extensionId,
                        extensionPackageId = extensionPackageId,
                        session = session,
                        actions = actions,
                        subtitleContext = subtitleContext,
                    )
                } else {
                    val wideTrackColumns = if (layout.useWideTrackTable) {
                        computeWideTrackRowColumns(items, cursor, styleRunEnd)
                    } else {
                        null
                    }
                    var rowIdx = cursor
                    while (rowIdx < styleRunEnd) {
                        emitSingleFeedCard(
                            keyPrefix = keyPrefix,
                            index = rowIdx,
                            feedItem = items[rowIdx],
                            layout = layout,
                            animation = animation,
                            trackQueueForRows = trackQueueForRows,
                            trackIndexByItemIndex = trackIndexByItemIndex,
                            numberedMediaRows = numberedMediaRows,
                            suppressVideoCards = suppressVideoCards,
                            suppressTopPadding = precededByButtons && rowIdx == 0,
                            wideTrackColumns = wideTrackColumns,
                            extensionId = extensionId,
                            extensionPackageId = extensionPackageId,
                            session = session,
                            actions = actions,
                            onRefreshFeed = onRefreshFeed,
                            subtitleContext = subtitleContext,
                        )
                        rowIdx++
                    }
                }
                cursor = styleRunEnd
            }
            index = mediaRunEnd
            continue
        }
        if (current is FeedItem.Category && current.feed != null) {
            var runEnd = index + 1
            while (runEnd < items.size) {
                val next = items[runEnd] as? FeedItem.Category ?: break
                if (next.feed == null) break
                runEnd++
            }
            val runCategories = List(runEnd - index) { offset ->
                items[index + offset] as FeedItem.Category
            }
            val catStyle = resolveCategoryStyle(current, CategoryStyle.Auto, SectionLayout.Grid)
            val wideRun = isWideCategoryRun(runCategories, catStyle)
            val columns = layout.categoryGridColumnsFor(catStyle, wide = wideRun)
            if (columns >= 2 && runCategories.size >= 2 || wideRun) {
                emitCategoryGridRun(
                    keyPrefix = keyPrefix,
                    categories = runCategories,
                    sectionCategoryStyle = CategoryStyle.Auto,
                    sectionLayout = SectionLayout.Grid,
                    columns = columns,
                    layout = layout,
                    animation = animation,
                    suppressTopPadding = precededByButtons && index == 0,
                    atFeedStart = index == 0 && !hasPrecedingTopCard,
                    extensionPackageId = extensionPackageId,
                    actions = actions,
                )
                index = runEnd
                continue
            }
        }
        val suppressItemTopPadding = (precededByButtons && index == 0) ||
            (current is FeedItem.Custom && index > 0 && items[index - 1] is FeedItem.Custom)
        emitSingleFeedCard(
            keyPrefix = keyPrefix,
            index = index,
            feedItem = current,
            layout = layout,
            animation = animation,
            trackQueueForRows = trackQueueForRows,
            trackIndexByItemIndex = trackIndexByItemIndex,
            numberedMediaRows = numberedMediaRows,
            suppressVideoCards = suppressVideoCards,
            suppressTopPadding = suppressItemTopPadding,
            atFeedStart = index == 0 && !hasPrecedingTopCard,
            extensionId = extensionId,
            extensionPackageId = extensionPackageId,
            session = session,
            actions = actions,
            onRefreshFeed = onRefreshFeed,
        )
        index++
    }

    if (state.isAppending) {
        card(
            modifier = Modifier.padding(horizontal = FeedCardHorizontalPadding),
            key = "$keyPrefix:append-loading",
            contentType = "feed-append-loading",
            colors = layout.cardColors,
            animate = false,
        ) {
            FeedAppendLoadingBlock()
        }
    } else if (state.appendError != null) {
        val appendErr = state.appendError
        animatedFeedCard(
            key = "$keyPrefix:append-error",
            contentType = "feed-append-error",
            layout = layout,
            animation = animation,
        ) {
            FeedExtensionErrorCard(
                error = appendErr,
                extensionId = extensionId,
                extensionName = extensionName,
                onRetry = onLoadMore,
                actions = actions,
            )
        }
    }

    if (fillViewport) {
        viewportFillerCard(fillerKey, layout, minHeight = endSpacerMinHeight)
    } else {
        card(
            modifier = Modifier.padding(horizontal = FeedCardHorizontalPadding),
            key = endSpacerKey,
            contentType = "feed-end-spacer",
            colors = layout.cardColors,
            animate = false,
        ) {
            Spacer(modifier = Modifier.fillMaxWidth().height(endSpacerMinHeight))
        }
    }
}

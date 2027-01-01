package dev.brahmkshatriya.echo.app.ui.feed

import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilter
import dev.brahmkshatriya.echo.models.FeedFilterGroup
import dev.brahmkshatriya.echo.models.FeedFilterOption
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.FeedSearch
import dev.brahmkshatriya.echo.models.FeedSort
import dev.brahmkshatriya.echo.models.FeedSortOption
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.PartialDate
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Track

internal const val LOCAL_FILTER_TYPE_ID = "local:type"
internal const val LOCAL_FILTER_CONTENT_ID = "local:content"
internal const val LOCAL_FILTER_PLAYABLE_ID = "local:playable"

internal data class FeedSelectionUpdate(
    val selection: FeedFilterSortSelection,
    val overrideFeed: FeedRef? = null,
)

internal data class CustomFeedQueryResolution(
    val needsCustomQuery: Boolean,
    val queryRef: FeedRef? = null,
    val query: FeedQuery? = null,
)

internal fun computeClearedReversedSelection(state: FeedUiState): FeedSelectionUpdate =
    FeedSelectionUpdate(
        FeedFilterSortSelection(
            sortId = state.sortId,
            isReversed = state.defaultSelection.isReversed,
            filters = state.selectedFilters,
            excludedFilters = state.excludedFilters,
        ),
    )

internal fun computeClearedSortSelection(state: FeedUiState): FeedSelectionUpdate {
    val defaultSort = state.defaultSelection.sortId
    val nextReversed = (defaultSort != null || allowsReverseForSort(state.buttons.sort, null)) && state.isReversed
    return FeedSelectionUpdate(
        FeedFilterSortSelection(
            sortId = defaultSort,
            isReversed = nextReversed,
            filters = state.selectedFilters,
            excludedFilters = state.excludedFilters,
        ),
    )
}

internal fun computeRemovedFilterChipSelection(
    state: FeedUiState,
    groupId: String,
    optionId: String,
    excluded: Boolean,
): FeedSelectionUpdate {
    val nextIncluded = state.selectedFilters.toMutableMap()
    val nextExcluded = state.excludedFilters.toMutableMap()
    if (excluded) {
        val updated = nextExcluded[groupId].orEmpty().filterNot { it == optionId }
        if (updated.isEmpty()) nextExcluded.remove(groupId) else nextExcluded[groupId] = updated
    } else {
        val updated = nextIncluded[groupId].orEmpty().filterNot { it == optionId }
        if (updated.isEmpty()) nextIncluded.remove(groupId) else nextIncluded[groupId] = updated
    }
    return FeedSelectionUpdate(
        FeedFilterSortSelection(
            sortId = state.sortId,
            isReversed = state.isReversed,
            filters = nextIncluded,
            excludedFilters = nextExcluded,
        ),
    )
}

internal fun computeToggledSingleFilterSelection(
    state: FeedUiState,
    group: FeedFilterGroup.Single,
    option: FeedFilterOption,
): FeedSelectionUpdate? {
    val current = state.selectedFilters[group.id]?.firstOrNull()
    val isClearing = current == option.id
    if (isClearing && group.required) return null
    val nextIncluded = state.selectedFilters.toMutableMap()
    if (isClearing) {
        nextIncluded.remove(group.id)
    } else {
        nextIncluded[group.id] = listOf(option.id)
    }
    return FeedSelectionUpdate(
        selection = FeedFilterSortSelection(
            sortId = state.sortId,
            isReversed = state.isReversed,
            filters = nextIncluded,
            excludedFilters = state.excludedFilters,
        ),
        overrideFeed = if (!isClearing) option.feed else null,
    )
}

internal data class ToggledMultiFilterMaps(
    val included: Map<String, List<String>>,
    val excluded: Map<String, List<String>>,
    val isNowIncluded: Boolean,
)

internal fun toggleMultiFilterOption(
    currentIncluded: Map<String, List<String>>,
    currentExcluded: Map<String, List<String>>,
    groupId: String,
    optionId: String,
    supportsExclude: Boolean,
    excludeGesture: Boolean,
): ToggledMultiFilterMaps {
    val included = currentIncluded[groupId].orEmpty().toMutableList()
    val excluded = currentExcluded[groupId].orEmpty().toMutableList()
    val wasIncluded = optionId in included
    val wasExcluded = optionId in excluded
    when {
        excludeGesture && supportsExclude -> {
            included.remove(optionId)
            if (wasExcluded) excluded.remove(optionId) else excluded.add(optionId)
        }
        wasIncluded -> included.remove(optionId)
        wasExcluded -> excluded.remove(optionId)
        else -> included.add(optionId)
    }
    val nextIncluded = currentIncluded.toMutableMap()
    val nextExcluded = currentExcluded.toMutableMap()
    if (included.isEmpty()) nextIncluded.remove(groupId) else nextIncluded[groupId] = included
    if (excluded.isEmpty()) nextExcluded.remove(groupId) else nextExcluded[groupId] = excluded
    return ToggledMultiFilterMaps(
        included = nextIncluded,
        excluded = nextExcluded,
        isNowIncluded = optionId in included,
    )
}

internal fun computeToggledMultiFilterSelection(
    state: FeedUiState,
    group: FeedFilterGroup.Multi,
    option: FeedFilterOption,
    excludeGesture: Boolean,
): FeedSelectionUpdate {
    val toggled = toggleMultiFilterOption(
        currentIncluded = state.selectedFilters,
        currentExcluded = state.excludedFilters,
        groupId = group.id,
        optionId = option.id,
        supportsExclude = group.supportsExclude,
        excludeGesture = excludeGesture,
    )
    return FeedSelectionUpdate(
        selection = FeedFilterSortSelection(
            sortId = state.sortId,
            isReversed = state.isReversed,
            filters = toggled.included,
            excludedFilters = toggled.excluded,
        ),
        overrideFeed = if (toggled.isNowIncluded) option.feed else null,
    )
}

internal fun computeToggledToggleFilterSelection(
    state: FeedUiState,
    group: FeedFilterGroup.Toggle,
): FeedSelectionUpdate {
    val enabled = state.selectedFilters[group.id]?.contains(FeedQuery.TOGGLE_TRUE) == true
    val nextIncluded = state.selectedFilters.toMutableMap()
    if (enabled) {
        nextIncluded.remove(group.id)
    } else {
        nextIncluded[group.id] = listOf(FeedQuery.TOGGLE_TRUE)
    }
    return FeedSelectionUpdate(
        selection = FeedFilterSortSelection(
            sortId = state.sortId,
            isReversed = state.isReversed,
            filters = nextIncluded,
            excludedFilters = state.excludedFilters,
        ),
        overrideFeed = if (!enabled) group.feed else null,
    )
}

internal fun resolveCustomFeedQuery(
    nextState: FeedUiState,
    baseButtons: FeedButtons,
    defaults: FeedFilterSortSelection,
    overrideFeed: FeedRef?,
): CustomFeedQueryResolution {
    val buttons = nextState.buttons
    val customSearch = buttons.search as? FeedSearch.Custom
    val customSort = buttons.sort as? FeedSort.Custom
    val customFilter = buttons.filter as? FeedFilter.Custom

    val activeSearchText = nextState.submittedSearchQuery.trim().takeIf { it.isNotEmpty() }
    val customSearchChanged = customSearch != null && activeSearchText != null
    val customSortChanged = customSort != null &&
        (nextState.sortId != defaults.sortId || nextState.isReversed != defaults.isReversed)
    val customFilterChanged = customFilter != null && (
        normalizedFilterMap(nextState.selectedFilters) != normalizedFilterMap(defaults.filters) ||
            normalizedFilterMap(nextState.excludedFilters) != normalizedFilterMap(defaults.excludedFilters)
        )

    val needsCustomQuery = customSearchChanged || customSortChanged || customFilterChanged || overrideFeed != null
    if (!needsCustomQuery) return CustomFeedQueryResolution(needsCustomQuery = false)

    val query = FeedQuery(
        search = if (customSearch != null) activeSearchText else null,
        sortId = if (customSort != null) nextState.sortId else null,
        isReversed = customSort != null && nextState.isReversed,
        filters = if (customFilter != null) normalizedFilterMap(nextState.selectedFilters) else emptyMap(),
        excludedFilters = if (customFilter != null) normalizedFilterMap(nextState.excludedFilters) else emptyMap(),
    )
    val targetRef = resolveTargetFeedRef(
        buttons = buttons,
        fallbackButtons = baseButtons,
        query = query,
        customSearchChanged = customSearchChanged,
        customSortChanged = customSortChanged,
        customFilterChanged = customFilterChanged,
        overrideFeed = overrideFeed,
    )
    return CustomFeedQueryResolution(
        needsCustomQuery = true,
        queryRef = targetRef?.copy(query = query),
        query = query,
    )
}

internal fun extractDefaultSelection(buttons: FeedButtons): FeedFilterSortSelection {
    val customSort = buttons.sort as? FeedSort.Custom
    val included = mutableMapOf<String, List<String>>()
    val excluded = mutableMapOf<String, List<String>>()
    val customFilter = buttons.filter as? FeedFilter.Custom
    if (customFilter != null) {
        for (group in customFilter.groups) {
            when (group) {
                is FeedFilterGroup.Single -> {
                    val chosen = group.options.firstOrNull { it.selected }
                        ?: if (group.required) group.options.firstOrNull() else null
                    if (chosen != null) included[group.id] = listOf(chosen.id)
                }
                is FeedFilterGroup.Multi -> {
                    val inc = group.options.filter { it.selected && !it.excluded }.map { it.id }
                    val exc = if (group.supportsExclude) {
                        group.options.filter { it.excluded }.map { it.id }
                    } else {
                        emptyList()
                    }
                    if (inc.isNotEmpty()) included[group.id] = inc
                    if (exc.isNotEmpty()) excluded[group.id] = exc
                }
                is FeedFilterGroup.Toggle -> {
                    if (group.selected) included[group.id] = listOf(FeedQuery.TOGGLE_TRUE)
                }
            }
        }
    }
    return FeedFilterSortSelection(
        sortId = customSort?.selectedId,
        isReversed = customSort?.isReversed == true,
        filters = included,
        excludedFilters = excluded,
    )
}

internal fun mergeServerButtonsSelection(
    returnedButtons: FeedButtons?,
    currentState: FeedUiState,
): FeedFilterSortSelection {
    if (returnedButtons == null) {
        return FeedFilterSortSelection(
            sortId = currentState.sortId,
            isReversed = currentState.isReversed,
            filters = currentState.selectedFilters,
            excludedFilters = currentState.excludedFilters,
        )
    }
    val returnedDefaults = extractDefaultSelection(returnedButtons)
    val customSort = returnedButtons.sort as? FeedSort.Custom
    val sortId = when {
        customSort == null -> currentState.sortId
        customSort.selectedId != null -> customSort.selectedId
        currentState.sortId != null && customSort.options.any { it.id == currentState.sortId } -> currentState.sortId
        else -> null
    }
    val isReversed = when {
        customSort == null -> currentState.isReversed
        customSort.isReversed -> true
        else -> currentState.isReversed && allowsReverseForSort(customSort, sortId)
    }
    val customFilter = returnedButtons.filter as? FeedFilter.Custom ?: return FeedFilterSortSelection(
        sortId = sortId,
        isReversed = isReversed,
        filters = currentState.selectedFilters,
        excludedFilters = currentState.excludedFilters,
    )
    val hasExplicitServerSelection = returnedDefaults.filters.isNotEmpty() || returnedDefaults.excludedFilters.isNotEmpty()
    if (hasExplicitServerSelection) {
        return FeedFilterSortSelection(
            sortId = sortId,
            isReversed = isReversed,
            filters = returnedDefaults.filters,
            excludedFilters = returnedDefaults.excludedFilters,
        )
    }
    val validGroupIds = customFilter.groups.associateBy { it.id }
    val filteredIncluded = currentState.selectedFilters.mapNotNull { [gid, values] ->
        val group = validGroupIds[gid] ?: return@mapNotNull null
        val kept = keepValidOptionIds(group, values)
        if (kept.isEmpty()) null else gid to kept
    }.toMap()
    val filteredExcluded = currentState.excludedFilters.mapNotNull { [gid, values] ->
        val group = validGroupIds[gid] as? FeedFilterGroup.Multi ?: return@mapNotNull null
        if (!group.supportsExclude) return@mapNotNull null
        val kept = keepValidOptionIds(group, values)
        if (kept.isEmpty()) null else gid to kept
    }.toMap()
    return FeedFilterSortSelection(
        sortId = sortId,
        isReversed = isReversed,
        filters = filteredIncluded,
        excludedFilters = filteredExcluded,
    )
}

private fun keepValidOptionIds(group: FeedFilterGroup, values: List<String>): List<String> = when (group) {
    is FeedFilterGroup.Single -> {
        val valid = group.options.map { it.id }.toSet()
        values.filter { it in valid }.take(1)
    }
    is FeedFilterGroup.Multi -> {
        val valid = group.options.map { it.id }.toSet()
        values.filter { it in valid }
    }
    is FeedFilterGroup.Toggle -> values.filter { it == FeedQuery.TOGGLE_TRUE }
}

private fun resolveTargetFeedRef(
    buttons: FeedButtons,
    fallbackButtons: FeedButtons,
    query: FeedQuery,
    customSearchChanged: Boolean,
    customSortChanged: Boolean,
    customFilterChanged: Boolean,
    overrideFeed: FeedRef?,
): FeedRef? {
    if (overrideFeed != null) return overrideFeed
    val activeAxesCount = listOf(customSearchChanged, customSortChanged, customFilterChanged).count { it }
    val shared = buttons.customFeed ?: fallbackButtons.customFeed
    if (activeAxesCount > 1 && shared != null) return shared

    val customSort = buttons.sort as? FeedSort.Custom
    val selectedSortFeed = query.sortId?.let { id ->
        customSort?.options?.firstOrNull { it.id == id }?.feed
    }
    if (customSortChanged && activeAxesCount == 1 && selectedSortFeed != null) {
        return selectedSortFeed
    }
    val customFilter = buttons.filter as? FeedFilter.Custom
    if (customFilterChanged && activeAxesCount == 1 && customFilter != null) {
        val singleOptionFeed = findSingleSelectedOptionFeed(customFilter, query)
        if (singleOptionFeed != null) return singleOptionFeed
    }
    val searchFeed = (buttons.search as? FeedSearch.Custom)?.feed
        ?: (fallbackButtons.search as? FeedSearch.Custom)?.feed
    val sortFeed = customSort?.feed ?: (fallbackButtons.sort as? FeedSort.Custom)?.feed
    val filterFeed = customFilter?.feed ?: (fallbackButtons.filter as? FeedFilter.Custom)?.feed
    return when {
        customSearchChanged && searchFeed != null -> searchFeed
        customSortChanged && sortFeed != null -> sortFeed
        customFilterChanged && filterFeed != null -> filterFeed
        else -> shared ?: searchFeed ?: sortFeed ?: filterFeed
    }
}

private fun findSingleSelectedOptionFeed(customFilter: FeedFilter.Custom, query: FeedQuery): FeedRef? {
    val feeds = buildList {
        for (group in customFilter.groups) {
            val selected = query.filters[group.id].orEmpty()
            if (selected.isEmpty()) continue
            when (group) {
                is FeedFilterGroup.Single -> {
                    group.options.firstOrNull { it.id in selected }?.feed?.let(::add)
                }
                is FeedFilterGroup.Multi -> {
                    group.options.filter { it.id in selected }.mapNotNull { it.feed }.forEach(::add)
                }
                is FeedFilterGroup.Toggle -> {
                    if (FeedQuery.TOGGLE_TRUE in selected) group.feed?.let(::add)
                }
            }
        }
    }
    return feeds.singleOrNull()
}

internal fun allowsReverseForSort(sort: FeedSort, sortId: String?): Boolean = when (sort) {
    FeedSort.Disabled -> false
    FeedSort.Local -> true
    is FeedSort.Custom -> {
        val option = sortId?.let { id -> sort.options.firstOrNull { it.id == id } }
        option?.supportsReverse ?: sort.supportsReverse
    }
}

private val LOCAL_MEDIA_TYPE_IDS: Set<String> = setOf("track", "album", "artist", "playlist", "radio")
private val LOCAL_CONTENT_FILTER_IDS: Set<String> = setOf("explicit", "clean")

internal fun isSameFilterSortSelection(
    a: FeedFilterSortSelection,
    b: FeedFilterSortSelection,
): Boolean = a.sortId == b.sortId &&
    a.isReversed == b.isReversed &&
    normalizedFilterMap(a.filters) == normalizedFilterMap(b.filters) &&
    normalizedFilterMap(a.excludedFilters) == normalizedFilterMap(b.excludedFilters)

internal fun sanitizeFilterSortSelection(
    selection: FeedFilterSortSelection,
    buttons: FeedButtons,
    defaults: FeedFilterSortSelection,
): FeedFilterSortSelection {
    val sortId = when (val sort = buttons.sort) {
        FeedSort.Disabled -> null
        FeedSort.Local -> selection.sortId?.takeIf { id ->
            LocalFeedSortOption.entries.any { it.name == id }
        }
        is FeedSort.Custom -> when {
            selection.sortId == null -> null
            sort.options.any { it.id == selection.sortId } -> selection.sortId
            else -> defaults.sortId
        }
    }
    val isReversed = selection.isReversed && allowsReverseForSort(buttons.sort, sortId)
    val [filters, excludedFilters] = when (val filter = buttons.filter) {
        FeedFilter.Disabled -> emptyMap<String, List<String>>() to emptyMap()
        FeedFilter.Local -> sanitizeLocalFilters(selection.filters, selection.excludedFilters)
        is FeedFilter.Custom -> sanitizeCustomFilters(
            filter = filter,
            selected = selection.filters,
            excluded = selection.excludedFilters,
            defaults = defaults,
        )
    }
    return FeedFilterSortSelection(
        sortId = sortId,
        isReversed = isReversed,
        filters = normalizedFilterMap(filters),
        excludedFilters = normalizedFilterMap(excludedFilters),
    )
}

private fun sanitizeLocalFilters(
    selected: Map<String, List<String>>,
    excluded: Map<String, List<String>>,
): Pair<Map<String, List<String>>, Map<String, List<String>>> {
    val nextIncluded = linkedMapOf<String, List<String>>()
    val nextExcluded = linkedMapOf<String, List<String>>()
    val incTypes = selected[LOCAL_FILTER_TYPE_ID].orEmpty().filter { it in LOCAL_MEDIA_TYPE_IDS }.distinct()
    if (incTypes.isNotEmpty()) nextIncluded[LOCAL_FILTER_TYPE_ID] = incTypes
    val excTypes = excluded[LOCAL_FILTER_TYPE_ID].orEmpty()
        .filter { it in LOCAL_MEDIA_TYPE_IDS && it !in incTypes }
        .distinct()
    if (excTypes.isNotEmpty()) nextExcluded[LOCAL_FILTER_TYPE_ID] = excTypes
    val content = selected[LOCAL_FILTER_CONTENT_ID].orEmpty().firstOrNull { it in LOCAL_CONTENT_FILTER_IDS }
    if (content != null) nextIncluded[LOCAL_FILTER_CONTENT_ID] = listOf(content)
    if (selected[LOCAL_FILTER_PLAYABLE_ID]?.contains(FeedQuery.TOGGLE_TRUE) == true) {
        nextIncluded[LOCAL_FILTER_PLAYABLE_ID] = listOf(FeedQuery.TOGGLE_TRUE)
    }
    return nextIncluded to nextExcluded
}

private fun sanitizeCustomFilters(
    filter: FeedFilter.Custom,
    selected: Map<String, List<String>>,
    excluded: Map<String, List<String>>,
    defaults: FeedFilterSortSelection,
): Pair<Map<String, List<String>>, Map<String, List<String>>> {
    val nextIncluded = linkedMapOf<String, List<String>>()
    val nextExcluded = linkedMapOf<String, List<String>>()
    for (group in filter.groups) {
        val keptInc = keepValidOptionIds(group, selected[group.id].orEmpty())
        val finalInc = if (keptInc.isEmpty() && group is FeedFilterGroup.Single && group.required) {
            defaults.filters[group.id].orEmpty()
        } else {
            keptInc
        }
        if (finalInc.isNotEmpty()) nextIncluded[group.id] = finalInc
        if (group is FeedFilterGroup.Multi && group.supportsExclude) {
            val keptExc = keepValidOptionIds(group, excluded[group.id].orEmpty())
                .filterNot { it in finalInc }
            if (keptExc.isNotEmpty()) nextExcluded[group.id] = keptExc
        }
    }
    return nextIncluded to nextExcluded
}

internal fun normalizedFilterMap(raw: Map<String, List<String>>): Map<String, List<String>> =
    raw.mapNotNull { [key, values] ->
        val clean = values.distinct()
        if (clean.isEmpty()) null else key to clean
    }.toMap()

private fun flattenMediaItems(items: List<FeedItem>): List<MediaItem> = buildList {
    for (entry in items) {
        when (entry) {
            is FeedItem.Media -> add(entry.item)
            is FeedItem.Section -> {
                for (card in entry.items) {
                    if (card is FeedItem.Media) add(card.item)
                }
            }
            is FeedItem.Category,
            is FeedItem.Header,
            is FeedItem.Custom,
            -> Unit
        }
    }
}

internal fun countFlattenedMedia(items: List<FeedItem>): Int =
    items.sumOf { entry ->
        when (entry) {
            is FeedItem.Section -> entry.items.size
            is FeedItem.Media,
            is FeedItem.Category,
            is FeedItem.Header,
            is FeedItem.Custom,
            -> 1
        }
    }

internal fun availableSortOptions(buttons: FeedButtons, rawItems: List<FeedItem>): List<FeedSortOption> =
    when (val sort = buttons.sort) {
        FeedSort.Disabled -> emptyList()
        is FeedSort.Custom -> sort.options
        FeedSort.Local -> availableLocalSortOptions(rawItems).map { opt ->
            FeedSortOption(id = opt.name, title = opt.label, supportsReverse = true)
        }
    }

internal fun availableLocalSortOptions(rawItems: List<FeedItem>): List<LocalFeedSortOption> {
    val media = flattenMediaItems(rawItems)
    if (media.isEmpty()) return emptyList()
    val tracks = media.filterIsInstance<Track>()
    val lists = media.filterIsInstance<MediaList>()
    val distinctAlbums = tracks.mapNotNull { it.album?.id }.toSet()
    return buildList {
        add(LocalFeedSortOption.Title)
        if (media.any { !formatMediaSubtitle(it).isNullOrBlank() }) add(LocalFeedSortOption.Subtitle)
        if (tracks.any { it.durationMs != null } || lists.any { it.durationMs != null }) {
            add(LocalFeedSortOption.Duration)
        }
        if (tracks.any { it.releaseDate != null } || lists.any { it.date != null }) {
            add(LocalFeedSortOption.Date)
        }
        if (tracks.any { it.playlistAddedDate != null }) add(LocalFeedSortOption.DateAdded)
        if (tracks.any { it.artists.isNotEmpty() } || lists.any { it.artists.isNotEmpty() }) {
            add(LocalFeedSortOption.Artists)
        }
        if (distinctAlbums.size > 1) add(LocalFeedSortOption.Album)
        if (lists.any { it.trackCount != null }) add(LocalFeedSortOption.Tracks)
    }
}

internal fun availableFilterGroups(buttons: FeedButtons, rawItems: List<FeedItem>): List<FeedFilterGroup> =
    when (val filter = buttons.filter) {
        FeedFilter.Disabled -> emptyList()
        is FeedFilter.Custom -> filter.groups
        FeedFilter.Local -> availableLocalFilterGroups(rawItems)
    }

private fun availableLocalFilterGroups(rawItems: List<FeedItem>): List<FeedFilterGroup> {
    val media = flattenMediaItems(rawItems)
    if (media.isEmpty()) return emptyList()
    return buildList {
        val typeCounts = linkedMapOf<String, Pair<String, Int>>()
        fun countType(id: String, label: String, count: Int) {
            if (count > 0) typeCounts[id] = label to count
        }
        countType("track", "Tracks", media.count { it is Track })
        countType("album", "Albums", media.count { it is Album })
        countType("artist", "Artists", media.count { it is Artist })
        countType("playlist", "Playlists", media.count { it is Playlist })
        countType("radio", "Radios", media.count { it is Radio })
        if (typeCounts.size >= 2) {
            add(
                FeedFilterGroup.Multi(
                    id = LOCAL_FILTER_TYPE_ID,
                    title = "Type",
                    options = typeCounts.map { [id, info] ->
                        FeedFilterOption(id = id, title = info.first, count = info.second)
                    },
                    supportsExclude = true,
                ),
            )
        }
        val tracks = media.filterIsInstance<Track>()
        val explicitCount = tracks.count { it.isExplicit }
        val cleanCount = tracks.size - explicitCount
        if (explicitCount > 0 && cleanCount > 0) {
            add(
                FeedFilterGroup.Single(
                    id = LOCAL_FILTER_CONTENT_ID,
                    title = "Content",
                    options = listOf(
                        FeedFilterOption(id = "explicit", title = "Explicit", count = explicitCount),
                        FeedFilterOption(id = "clean", title = "Clean", count = cleanCount),
                    ),
                ),
            )
        }
        val unavailableCount = tracks.count { it.playability != Playability.Playable }
        if (unavailableCount > 0 && unavailableCount < tracks.size) {
            add(
                FeedFilterGroup.Toggle(
                    id = LOCAL_FILTER_PLAYABLE_ID,
                    title = "Playable only",
                ),
            )
        }
    }
}

internal fun transformFeedItems(
    rawItems: List<FeedItem>,
    buttons: FeedButtons,
    searchQuery: String,
    sortId: String?,
    isReversed: Boolean,
    selectedFilters: Map<String, List<String>>,
    excludedFilters: Map<String, List<String>>,
): List<FeedItem> {
    val localSearch = if (buttons.search is FeedSearch.Local) searchQuery.trim() else ""
    val localSort = if (buttons.sort is FeedSort.Local) {
        sortId?.let { id -> LocalFeedSortOption.entries.firstOrNull { it.name == id } }
    } else {
        null
    }
    val localReverse = buttons.sort is FeedSort.Local && isReversed
    val useLocalFilter = buttons.filter is FeedFilter.Local &&
        (selectedFilters.values.any { it.isNotEmpty() } || excludedFilters.values.any { it.isNotEmpty() })

    if (localSearch.isEmpty() && localSort == null && !localReverse && !useLocalFilter) {
        return rawItems
    }
    var media = flattenMediaItems(rawItems)
    if (localSearch.isNotEmpty()) {
        val needle = localSearch.lowercase()
        media = media.filter { matchesMediaQuery(it, needle) }
    }
    if (useLocalFilter) {
        media = media.filter { matchesLocalFilters(it, selectedFilters, excludedFilters) }
    }
    if (localSort != null) {
        media = sortMediaItems(media, localSort)
    }
    if (localReverse) {
        media = media.reversed()
    }
    return media.map { FeedItem.Media(it) }
}

private fun matchesLocalFilters(
    item: MediaItem,
    selectedFilters: Map<String, List<String>>,
    excludedFilters: Map<String, List<String>>,
): Boolean {
    val itemType = localMediaTypeKey(item)
    val includedTypes = selectedFilters[LOCAL_FILTER_TYPE_ID].orEmpty()
    if (includedTypes.isNotEmpty() && itemType !in includedTypes) return false
    val excludedTypes = excludedFilters[LOCAL_FILTER_TYPE_ID].orEmpty()
    if (itemType in excludedTypes) return false

    val contentFilter = selectedFilters[LOCAL_FILTER_CONTENT_ID]?.firstOrNull()
    if (contentFilter != null) {
        val track = item as? Track ?: return false
        if (contentFilter == "explicit" && !track.isExplicit) return false
        if (contentFilter == "clean" && track.isExplicit) return false
    }

    val playableOnly = selectedFilters[LOCAL_FILTER_PLAYABLE_ID]?.contains(FeedQuery.TOGGLE_TRUE) == true
    return !playableOnly || item !is Track || item.playability == Playability.Playable
}

private fun localMediaTypeKey(item: MediaItem): String = when (item) {
    is Track -> "track"
    is Album -> "album"
    is Artist -> "artist"
    is Playlist -> "playlist"
    is Radio -> "radio"
}

private fun matchesMediaQuery(item: MediaItem, needle: String): Boolean {
    if (item.title.lowercase().contains(needle)) return true
    if (item.subtitle?.lowercase()?.contains(needle) == true) return true
    val artists = when (item) {
        is Track -> item.artists
        is MediaList -> item.artists
        else -> emptyList()
    }
    return artists.any { it.name.lowercase().contains(needle) } ||
        (item is Track && item.album?.title?.lowercase()?.contains(needle) == true)
}

private fun sortMediaItems(items: List<MediaItem>, option: LocalFeedSortOption): List<MediaItem> = when (option) {
    LocalFeedSortOption.Title -> items.sortedBy { it.title.lowercase() }
    LocalFeedSortOption.Subtitle -> items.sortedBy { formatMediaSubtitle(it).orEmpty().lowercase() }
    LocalFeedSortOption.Duration -> items.sortedBy { mediaDurationMs(it) ?: Long.MAX_VALUE }
    LocalFeedSortOption.Date -> items.sortedByDescending { partialDateSortKey(mediaDate(it)) }
    LocalFeedSortOption.DateAdded -> items.sortedByDescending {
        partialDateSortKey((it as? Track)?.playlistAddedDate)
    }
    LocalFeedSortOption.Artists -> items.sortedBy { mediaFirstArtistName(it).lowercase() }
    LocalFeedSortOption.Album -> items.sortedBy {
        when (it) {
            is Track -> it.album?.title.orEmpty().lowercase()
            is Album -> it.title.lowercase()
            else -> ""
        }
    }
    LocalFeedSortOption.Tracks -> items.sortedByDescending { (it as? MediaList)?.trackCount ?: -1L }
}

private fun mediaDurationMs(item: MediaItem): Long? = when (item) {
    is Track -> item.durationMs
    is MediaList -> item.durationMs
    else -> null
}

private fun mediaDate(item: MediaItem): PartialDate? = when (item) {
    is Track -> item.releaseDate
    is MediaList -> item.date
    else -> null
}

private fun mediaFirstArtistName(item: MediaItem): String = when (item) {
    is Track -> item.artists.firstOrNull()?.name.orEmpty()
    is MediaList -> item.artists.firstOrNull()?.name.orEmpty()
    else -> item.title
}

private fun partialDateSortKey(date: PartialDate?): Int {
    if (date == null) return Int.MIN_VALUE
    return date.year * 10000 + (date.month ?: 0) * 100 + (date.day ?: 0)
}

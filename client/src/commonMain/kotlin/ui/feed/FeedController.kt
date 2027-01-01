package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.extensions.SeededTrackPage
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.app.storage.CachedFeedSnapshot
import dev.brahmkshatriya.echo.app.storage.containsMediaItem
import dev.brahmkshatriya.echo.app.ui.SavedFeedControls
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilterGroup
import dev.brahmkshatriya.echo.models.FeedFilterOption
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.FeedSearch
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.extractTracks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

private const val MAX_TRANSFORM_PAGES = 20
private const val MAX_TRANSFORM_ITEMS = 2000
private const val MAX_CONSECUTIVE_EMPTY_APPEND_PAGES = 2
private const val LOCAL_SEARCH_DEBOUNCE_MS = 150L
private const val CUSTOM_SEARCH_DEBOUNCE_MS = 350L

internal class FeedController(
    private val scope: CoroutineScope,
    initialButtons: FeedButtons = FeedButtons.None,
    private val onLoadError: ((Throwable, FeedErrorState) -> Unit)? = null,
) {
    private data class BaseTabSnapshot(
        val tabId: String?,
        val rawItems: List<FeedItem>,
        val buttons: FeedButtons,
        val nextCursor: String?,
        val defaultSelection: FeedFilterSortSelection,
    )

    private data class CacheScratchOutcome(
        val resolvedTabId: String?,
        val renderedCache: Boolean,
        val skipNetwork: Boolean,
    )

    var state by mutableStateOf(FeedUiState(buttons = initialButtons))
        private set

    private var source: FeedDataSource? = null
    private var cacheBinding: FeedCacheBinding? = null
    private var pendingInitialControls: SavedFeedControls? = null
    private var cachedPageCount: Int = 1
    private var baseSnapshot: BaseTabSnapshot? = null
    private var generation: Long = 0L
    private var loadJob: Job? = null
    private var appendJob: Job? = null
    private var transformJob: Job? = null
    private var queryJob: Job? = null
    private var searchDebounceJob: Job? = null
    private var persistPrefsJob: Job? = null

    fun preloadFromCache(
        defaultButtons: FeedButtons,
        cache: FeedCacheBinding,
        preferredTabId: String? = null,
        initialControls: SavedFeedControls? = null,
    ) {
        val effectivePreferredTab = preferredTabId ?: initialControls?.selectedTabId
        if (
            cacheBinding?.key == cache.key &&
            state.rawItems.isNotEmpty() &&
            (effectivePreferredTab == null || effectivePreferredTab == state.selectedTabId)
        ) {
            return
        }
        beginGeneration()
        source = null
        cacheBinding = cache
        pendingInitialControls = initialControls
        val defaults = extractDefaultSelection(defaultButtons)
        state = createInitialLoadingState(
            buttons = defaultButtons,
            defaults = defaults,
            preferredTabId = effectivePreferredTab,
            preserveTransforms = false,
        )
        val gen = generation
        loadJob = scope.launch {
            val cachedTabs = cache.readTabsSafe()
            val targetTabId = effectivePreferredTab
                ?: cachedTabs?.selectedTabId
                ?: cachedTabs?.tabs?.firstOrNull()?.id
            val cachedPage = cache.readPageSafe(targetTabId) ?: return@launch
            if (gen != generation) return@launch
            val tabs = cachedPage.tabs ?: cachedTabs?.tabs.orEmpty()
            val chosenTab = tabs.firstOrNull { it.id == targetTabId } ?: tabs.firstOrNull()
            val resolvedTabId = chosenTab?.id?.takeIf { id -> tabs.any { it.id == id } }
                ?: tabs.firstOrNull()?.id
            val persisted = readPersistedFilterSort(cache, resolvedTabId)
            if (gen != generation) return@launch
            val isFresh = !cache.revalidateIfFresh && cachedPage.isFresh(cache.key.scope)
            applyCachedSnapshot(
                defaultButtons = defaultButtons,
                tabs = tabs,
                chosenTab = chosenTab,
                snapshot = cachedPage,
                isRevalidating = !isFresh,
                persistedSelection = persisted,
                runCustomQuery = false,
            )
        }
    }

    fun exportControls(): SavedFeedControls = SavedFeedControls(
        selectedTabId = state.selectedTabId,
        searchQuery = state.searchQuery,
        submittedSearchQuery = state.submittedSearchQuery,
        isSearchExpanded = state.isSearchExpanded,
        sortId = state.sortId.takeIf { it != state.defaultSelection.sortId },
        isReversed = state.isReversed,
        selectedFilters = state.selectedFilters.takeIf { it != state.defaultSelection.filters }.orEmpty(),
        excludedFilters = state.excludedFilters.takeIf { it != state.defaultSelection.excludedFilters }.orEmpty(),
    )

    fun bind(
        dataSource: FeedDataSource?,
        preferredTabId: String? = null,
        resetTransforms: Boolean = true,
        cache: FeedCacheBinding? = null,
        initialControls: SavedFeedControls? = null,
    ) {
        val effectivePreferredTab = preferredTabId ?: initialControls?.selectedTabId
        val keepPreloaded = dataSource != null &&
            cache != null &&
            cacheBinding?.key == cache.key &&
            state.rawItems.isNotEmpty() &&
            (effectivePreferredTab == null || effectivePreferredTab == state.selectedTabId)
        beginGeneration(clearBaseSnapshot = !keepPreloaded)
        source = dataSource
        cacheBinding = cache
        if (dataSource == null) {
            pendingInitialControls = null
            state = FeedUiState()
            return
        }
        if (keepPreloaded) {
            if (initialControls != null && pendingInitialControls == null) {
                pendingInitialControls = initialControls
            }
            loadFromScratch(
                isRefresh = false,
                preferredTabId = effectivePreferredTab,
                forceNetwork = false,
                keepVisibleContent = true,
            )
            return
        }
        pendingInitialControls = initialControls
        val defaults = extractDefaultSelection(dataSource.defaultButtons)
        state = createInitialLoadingState(
            buttons = dataSource.defaultButtons,
            defaults = defaults,
            preferredTabId = effectivePreferredTab,
            preserveTransforms = !resetTransforms,
        )
        loadFromScratch(isRefresh = false, preferredTabId = effectivePreferredTab, forceNetwork = false)
    }

    fun setStaticItems(
        items: List<FeedItem>,
        buttons: FeedButtons = FeedButtons.None,
    ) {
        beginGeneration()
        source = null
        cacheBinding = null
        val defaults = extractDefaultSelection(buttons)
        baseSnapshot = BaseTabSnapshot(
            tabId = null,
            rawItems = items,
            buttons = buttons,
            nextCursor = null,
            defaultSelection = defaults,
        )
        state = FeedUiState(
            rawItems = items,
            displayItems = items,
            buttons = buttons,
            sortId = defaults.sortId,
            isReversed = defaults.isReversed,
            selectedFilters = defaults.filters,
            excludedFilters = defaults.excludedFilters,
            defaultSelection = defaults,
        )
    }

    fun clear() {
        beginGeneration()
        source = null
        cacheBinding = null
        state = FeedUiState()
    }

    fun refresh(showRefreshIndicator: Boolean = true) {
        val currentSource = source ?: return
        beginGeneration()
        val keepTabId = state.selectedTabId
        val defaults = extractDefaultSelection(currentSource.defaultButtons)
        val useRefreshIndicator = showRefreshIndicator || state.rawItems.isNotEmpty()
        state = createRefreshingState(currentSource.defaultButtons, defaults, useRefreshIndicator)
        loadFromScratch(isRefresh = useRefreshIndicator, preferredTabId = keepTabId, forceNetwork = true)
    }

    fun retry() = refresh(showRefreshIndicator = false)

    fun suspendForReload() {
        val currentSource = source ?: return
        beginGeneration()
        val defaults = extractDefaultSelection(currentSource.defaultButtons)
        state = createInitialLoadingState(currentSource.defaultButtons, defaults)
    }

    fun containsMediaItem(itemId: String): Boolean =
        state.rawItems.containsMediaItem(itemId) || (baseSnapshot?.rawItems?.containsMediaItem(itemId) == true)

    fun invalidate(cache: FeedCacheBinding? = cacheBinding) {
        val currentSource = source ?: return
        val preserveVisible = !state.isInitialLoading &&
            state.error == null &&
            (state.rawItems.isNotEmpty() || state.tabs.isNotEmpty())
        val keepTabId = if (preserveVisible) state.selectedTabId else null
        beginGeneration(clearBaseSnapshot = !preserveVisible)
        cacheBinding = cache
        if (preserveVisible) {
            state = state.copy(
                isRevalidating = true,
                isAppending = false,
                isLoadingAllForTransform = false,
                staleError = null,
                appendError = null,
            )
            loadFromScratch(
                isRefresh = false,
                preferredTabId = keepTabId,
                forceNetwork = true,
                keepVisibleContent = true,
            )
            return
        }
        val defaults = extractDefaultSelection(currentSource.defaultButtons)
        state = createInitialLoadingState(currentSource.defaultButtons, defaults)
        loadFromScratch(isRefresh = false, preferredTabId = null, forceNetwork = true)
    }

    fun refreshWithSource(dataSource: FeedDataSource, cache: FeedCacheBinding? = cacheBinding) {
        beginGeneration()
        source = dataSource
        cacheBinding = cache
        val keepTabId = state.selectedTabId
        val defaults = extractDefaultSelection(dataSource.defaultButtons)
        state = createRefreshingState(dataSource.defaultButtons, defaults, useRefreshIndicator = true)
        loadFromScratch(isRefresh = true, preferredTabId = keepTabId, forceNetwork = true)
    }

    fun selectTab(tab: Tab) {
        val currentSource = source ?: return
        if (state.selectedTabId == tab.id && state.error == null && state.staleError == null) return
        beginGeneration()
        cacheBinding?.saveSelectedTabAsync(scope, tab.id)
        val gen = generation
        state = FeedUiState(
            tabs = state.tabs,
            selectedTabId = tab.id,
            buttons = currentSource.defaultButtons,
            isInitialLoading = true,
        )
        loadFirstPageForTab(tab, gen)
    }

    fun loadMore() {
        val currentSource = source ?: return
        val cursor = state.nextCursor ?: return
        if (state.isInitialLoading || state.isRefreshing || state.isRevalidating ||
            state.isAppending || state.isQueryLoading || state.isLoadingAllForTransform
        ) return
        val gen = generation
        val activeTab = state.selectedTab
        val customRef = state.activeCustomFeedRef
        val activeCache = cacheBinding
        state = state.copy(isAppending = true, appendError = null)
        appendJob = scope.launch {
            runLoadMorePage(currentSource, activeTab, customRef, cursor, activeCache, gen)
        }
    }

    private suspend fun runLoadMorePage(
        currentSource: FeedDataSource,
        activeTab: Tab?,
        customRef: FeedRef?,
        cursor: String,
        activeCache: FeedCacheBinding?,
        gen: Long,
    ) {
        try {
            val resolved = fetchNextNonEmptyPage(
                currentSource = currentSource,
                activeTab = activeTab,
                customRef = customRef,
                initialCursor = cursor,
            )
            if (gen != generation) return
            val merged = if (resolved.items.isEmpty()) state.rawItems else state.rawItems + resolved.items
            if (customRef == null) {
                cachedPageCount++
                baseSnapshot = baseSnapshot?.copy(rawItems = merged, nextCursor = resolved.nextCursor)
                activeCache?.savePageAsync(
                    scope = scope,
                    tabId = state.selectedTabId,
                    items = merged,
                    tabs = state.tabs.takeIf { it.isNotEmpty() },
                    buttons = state.buttons,
                    nextCursor = resolved.nextCursor,
                    pageCount = cachedPageCount,
                )
            }
            updateRawItems(merged, resolved.nextCursor)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (gen != generation) return
            val classified = classifyFeedError(t)
            onLoadError?.invoke(t, classified)
            state = state.copy(isAppending = false, appendError = classified)
        }
    }

    fun createTrackPaginationSeed(): SeededTrackPage {
        val snapshot = state
        val currentSource = source
        val nextCursor = snapshot.nextCursor
        if (currentSource == null || nextCursor == null) {
            return SeededTrackPage(
                initialTracks = snapshot.extractedTracks,
                nextCursor = null,
                loadPage = null,
            )
        }
        val activeTab = snapshot.selectedTab
        val customRef = snapshot.activeCustomFeedRef
        val buttons = snapshot.buttons
        val searchQuery = snapshot.searchQuery
        val sortId = snapshot.sortId
        val isReversed = snapshot.isReversed
        val selectedFilters = snapshot.selectedFilters
        val excludedFilters = snapshot.excludedFilters
        return SeededTrackPage(
            initialTracks = snapshot.extractedTracks,
            nextCursor = nextCursor,
            loadPage = { cursor ->
                val page = if (customRef != null) {
                    currentSource.loadCustomFeed(customRef, cursor)
                } else {
                    currentSource.loadPage(activeTab, cursor)
                }
                val transformed = transformFeedItems(
                    rawItems = page.items,
                    buttons = buttons,
                    searchQuery = searchQuery,
                    sortId = sortId,
                    isReversed = isReversed,
                    selectedFilters = selectedFilters,
                    excludedFilters = excludedFilters,
                )
                FeedPage(
                    items = transformed.extractTracks(),
                    nextCursor = page.nextCursor?.takeIf { it.isNotBlank() && it != cursor },
                )
            },
        )
    }

    fun setSearchExpanded(expanded: Boolean) {
        if (!expanded && state.searchQuery.isNotEmpty()) {
            setSearchQuery("")
        }
        state = state.copy(isSearchExpanded = expanded)
    }

    fun setSearchQuery(query: String) {
        if (state.searchQuery == query) return
        searchDebounceJob?.cancel()
        val searchMode = state.buttons.search
        if (searchMode !is FeedSearch.Custom) {
            if (query.isBlank()) {
                val next = state.copy(searchQuery = "", submittedSearchQuery = "")
                applyLocalTransforms(next)
                return
            }
            state = state.copy(searchQuery = query)
            val gen = generation
            searchDebounceJob = scope.launch {
                delay(LOCAL_SEARCH_DEBOUNCE_MS.milliseconds)
                if (gen != generation) return@launch
                applyLocalTransforms(state.copy(submittedSearchQuery = query))
            }
            return
        }
        if (query.isBlank()) {
            val next = state.copy(searchQuery = "", submittedSearchQuery = "")
            state = next
            syncCustomOrLocalQuery(next)
            return
        }
        state = state.copy(searchQuery = query)
        if (!searchMode.submitOnly) {
            val gen = generation
            searchDebounceJob = scope.launch {
                delay(CUSTOM_SEARCH_DEBOUNCE_MS.milliseconds)
                if (gen != generation) return@launch
                val submitted = state.copy(submittedSearchQuery = query)
                state = submitted
                syncCustomOrLocalQuery(submitted)
            }
        }
    }

    fun submitSearch() {
        searchDebounceJob?.cancel()
        val currentQuery = state.searchQuery
        val searchMode = state.buttons.search
        if (searchMode !is FeedSearch.Custom) {
            applyLocalTransforms(state.copy(submittedSearchQuery = currentQuery))
            return
        }
        val next = state.copy(submittedSearchQuery = currentQuery)
        state = next
        syncCustomOrLocalQuery(next)
    }

    fun applyFilterSort(selection: FeedFilterSortSelection, overrideFeed: FeedRef? = null) {
        val cleaned = selection.copy(
            filters = normalizedFilterMap(selection.filters),
            excludedFilters = normalizedFilterMap(selection.excludedFilters),
        )
        val defaults = baseSnapshot?.defaultSelection ?: state.defaultSelection
        persistFilterSortSelection(cleaned, defaults)
        val next = state.copy(
            sortId = cleaned.sortId,
            isReversed = cleaned.isReversed,
            selectedFilters = cleaned.filters,
            excludedFilters = cleaned.excludedFilters,
        )
        state = next
        syncCustomOrLocalQuery(next, overrideFeed = overrideFeed)
    }

    private fun persistFilterSortSelection(
        selection: FeedFilterSortSelection,
        defaults: FeedFilterSortSelection,
    ) {
        val activeCache = cacheBinding ?: return
        val tabId = baseSnapshot?.tabId ?: state.selectedTabId
        val previous = persistPrefsJob
        val matchesDefault = isSameFilterSortSelection(selection, defaults)
        persistPrefsJob = scope.launch {
            withContext(NonCancellable) {
                previous?.join()
                if (matchesDefault) {
                    activeCache.clearFilterSortSafe(tabId)
                } else {
                    activeCache.saveFilterSortSafe(tabId, selection)
                }
            }
        }
    }

    private suspend fun readPersistedFilterSort(
        activeCache: FeedCacheBinding?,
        tabId: String?,
    ): FeedFilterSortSelection? {
        if (activeCache == null) return null
        persistPrefsJob?.join()
        return activeCache.readFilterSortSafe(tabId)
    }

    fun clearSortOption() = applySelectionUpdate(computeClearedSortSelection(state))

    fun clearReversed() = applySelectionUpdate(computeClearedReversedSelection(state))

    fun removeFilterChip(groupId: String, optionId: String, excluded: Boolean) =
        applySelectionUpdate(computeRemovedFilterChipSelection(state, groupId, optionId, excluded))

    fun toggleInlineSingleFilter(group: FeedFilterGroup.Single, option: FeedFilterOption) {
        val update = computeToggledSingleFilterSelection(state, group, option) ?: return
        applySelectionUpdate(update)
    }

    fun toggleInlineMultiFilter(
        group: FeedFilterGroup.Multi,
        option: FeedFilterOption,
        excludeGesture: Boolean = false,
    ) = applySelectionUpdate(computeToggledMultiFilterSelection(state, group, option, excludeGesture))

    fun toggleInlineToggleFilter(group: FeedFilterGroup.Toggle) =
        applySelectionUpdate(computeToggledToggleFilterSelection(state, group))

    fun resetFilterAndSort() = applyFilterSort(state.defaultSelection)

    private fun applySelectionUpdate(update: FeedSelectionUpdate) {
        applyFilterSort(update.selection, overrideFeed = update.overrideFeed)
    }

    private fun syncCustomOrLocalQuery(
        nextState: FeedUiState,
        overrideFeed: FeedRef? = null,
    ) {
        val base = baseSnapshot
        val resolved = resolveCustomFeedQuery(
            nextState = nextState,
            baseButtons = base?.buttons ?: nextState.buttons,
            defaults = base?.defaultSelection ?: nextState.defaultSelection,
            overrideFeed = overrideFeed,
        )
        if (!resolved.needsCustomQuery) {
            queryJob?.cancel()
            queryJob = null
            if (nextState.activeCustomFeedRef != null && base != null) {
                val restored = nextState.copy(
                    rawItems = base.rawItems,
                    buttons = base.buttons,
                    nextCursor = base.nextCursor,
                    isQueryLoading = false,
                    error = null,
                    appendError = null,
                    activeCustomFeedRef = null,
                    activeCustomQuery = null,
                )
                applyLocalTransforms(restored)
            } else {
                applyLocalTransforms(nextState.copy(isQueryLoading = false, activeCustomQuery = null))
            }
            return
        }
        val queryRef = resolved.queryRef
        val query = resolved.query
        if (queryRef == null || query == null) {
            applyLocalTransforms(nextState)
            return
        }
        if (queryRef == nextState.activeCustomFeedRef && !nextState.isQueryLoading && nextState.error == null) {
            applyLocalTransforms(nextState)
            return
        }
        executeCustomFeedQuery(nextState, queryRef, query)
    }

    private fun executeCustomFeedQuery(
        baseState: FeedUiState,
        targetRef: FeedRef,
        query: FeedQuery,
    ) {
        val currentSource = source ?: return
        queryJob?.cancel()
        appendJob?.cancel()
        transformJob?.cancel()
        val gen = ++generation
        state = baseState.copy(
            isQueryLoading = true,
            isAppending = false,
            isLoadingAllForTransform = false,
            error = null,
            appendError = null,
            activeCustomFeedRef = targetRef,
            activeCustomQuery = query,
        )
        queryJob = scope.launch {
            try {
                val page = currentSource.loadCustomFeed(targetRef, cursor = null)
                if (gen != generation) return@launch
                val pageButtons = page.buttons
                val resolvedButtons = pageButtons ?: baseSnapshot?.buttons ?: state.buttons
                val syncedSelection = mergeServerButtonsSelection(pageButtons, state)
                val loaded = state.copy(
                    rawItems = page.items,
                    buttons = resolvedButtons,
                    nextCursor = if (page.items.isEmpty()) null else page.nextCursor?.takeIf { it.isNotBlank() },
                    isQueryLoading = false,
                    isAppending = false,
                    error = null,
                    appendError = null,
                    sortId = syncedSelection.sortId,
                    isReversed = syncedSelection.isReversed,
                    selectedFilters = syncedSelection.filters,
                    excludedFilters = syncedSelection.excludedFilters,
                    activeCustomFeedRef = targetRef,
                    activeCustomQuery = query,
                )
                applyLocalTransforms(loaded)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (gen != generation) return@launch
                val classified = classifyFeedError(t)
                onLoadError?.invoke(t, classified)
                state = state.copy(
                    rawItems = emptyList(),
                    displayItems = emptyList(),
                    nextCursor = null,
                    isQueryLoading = false,
                    error = classified,
                )
            }
        }
    }

    private fun applyLocalTransforms(nextState: FeedUiState) {
        val transformed = transformFeedItems(
            rawItems = nextState.rawItems,
            buttons = nextState.buttons,
            searchQuery = nextState.searchQuery,
            sortId = nextState.sortId,
            isReversed = nextState.isReversed,
            selectedFilters = nextState.selectedFilters,
            excludedFilters = nextState.excludedFilters,
        )
        if (!nextState.hasActiveLocalTransform) {
            transformJob?.cancel()
            transformJob = null
            state = nextState.copy(
                displayItems = transformed,
                isLoadingAllForTransform = false,
            )
            return
        }
        state = nextState.copy(displayItems = transformed)
        if (nextState.nextCursor != null &&
            !nextState.isInitialLoading &&
            !nextState.isRefreshing &&
            !nextState.isRevalidating &&
            !nextState.isQueryLoading
        ) {
            loadRemainingForTransform()
        }
    }

    private fun loadRemainingForTransform() {
        val currentSource = source ?: return
        if (transformJob?.isActive == true) return
        appendJob?.cancel()
        appendJob = null
        val gen = generation
        val activeTab = state.selectedTab
        val customRef = state.activeCustomFeedRef
        state = state.copy(isAppending = false, isLoadingAllForTransform = true)
        transformJob = scope.launch {
            try {
                var pagesLoaded = 0
                var cursor = state.nextCursor
                var items = state.rawItems
                while (cursor != null && pagesLoaded < MAX_TRANSFORM_PAGES && countFlattenedMedia(items) < MAX_TRANSFORM_ITEMS) {
                    val resolved = fetchNextNonEmptyPage(
                        currentSource = currentSource,
                        activeTab = activeTab,
                        customRef = customRef,
                        initialCursor = cursor,
                    )
                    if (gen != generation) return@launch
                    if (resolved.items.isNotEmpty()) {
                        items += resolved.items
                    }
                    cursor = resolved.nextCursor
                    pagesLoaded++
                    if (customRef == null) {
                        baseSnapshot = baseSnapshot?.copy(rawItems = items, nextCursor = cursor)
                    }
                    updateRawItems(items, cursor)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Keep partial transformed results loaded so far.
            } finally {
                if (gen == generation) {
                    transformJob = null
                    state = state.copy(isLoadingAllForTransform = false)
                }
            }
        }
    }

    private fun loadFromScratch(
        isRefresh: Boolean,
        preferredTabId: String?,
        forceNetwork: Boolean,
        keepVisibleContent: Boolean = false,
    ) {
        val currentSource = source ?: return
        val activeCache = cacheBinding
        val gen = generation
        loadJob = scope.launch {
            var resolvedPreferredTab = preferredTabId
            var renderedCache = false

            if (!forceNetwork && activeCache != null) {
                val cacheOutcome = tryApplyCachedScratch(currentSource, activeCache, preferredTabId, gen)
                if (gen != generation) return@launch
                resolvedPreferredTab = cacheOutcome.resolvedTabId ?: resolvedPreferredTab
                renderedCache = cacheOutcome.renderedCache
                if (cacheOutcome.skipNetwork) return@launch
            }

            fetchScratchFromNetwork(
                currentSource = currentSource,
                activeCache = activeCache,
                preferredTabId = resolvedPreferredTab,
                isRefresh = isRefresh,
                hasCachedFallback = renderedCache || keepVisibleContent,
                gen = gen,
            )
        }
    }

    private suspend fun tryApplyCachedScratch(
        currentSource: FeedDataSource,
        activeCache: FeedCacheBinding,
        preferredTabId: String?,
        gen: Long,
    ): CacheScratchOutcome {
        val cachedTabs = activeCache.readTabsSafe()
        val targetTabId = preferredTabId
            ?: cachedTabs?.selectedTabId
            ?: cachedTabs?.tabs?.firstOrNull()?.id
        val cachedPage = activeCache.readPageSafe(targetTabId)
            ?: return CacheScratchOutcome(targetTabId, renderedCache = false, skipNetwork = false)

        if (gen != generation) {
            return CacheScratchOutcome(targetTabId, renderedCache = false, skipNetwork = true)
        }
        val tabs = cachedPage.tabs ?: cachedTabs?.tabs.orEmpty()
        val chosenTab = tabs.firstOrNull { it.id == targetTabId } ?: tabs.firstOrNull()
        val resolvedTabId = chosenTab?.id?.takeIf { id -> tabs.any { it.id == id } }
            ?: tabs.firstOrNull()?.id
        val persisted = readPersistedFilterSort(activeCache, resolvedTabId)
        if (gen != generation) {
            return CacheScratchOutcome(resolvedTabId ?: targetTabId, renderedCache = false, skipNetwork = true)
        }
        val isFresh = !activeCache.revalidateIfFresh && cachedPage.isFresh(activeCache.key.scope)
        applyCachedSnapshot(
            defaultButtons = currentSource.defaultButtons,
            tabs = tabs,
            chosenTab = chosenTab,
            snapshot = cachedPage,
            isRevalidating = !isFresh,
            persistedSelection = persisted,
            runCustomQuery = isFresh,
        )
        return CacheScratchOutcome(
            resolvedTabId = resolvedTabId ?: targetTabId,
            renderedCache = true,
            skipNetwork = isFresh,
        )
    }

    private suspend fun fetchScratchFromNetwork(
        currentSource: FeedDataSource,
        activeCache: FeedCacheBinding?,
        preferredTabId: String?,
        isRefresh: Boolean,
        hasCachedFallback: Boolean,
        gen: Long,
    ) {
        try {
            val tabs = currentSource.loadTabs()
            if (gen != generation) return
            val effectivePreferred = preferredTabId ?: activeCache?.readSelectedTabIdSafe()
            val chosenTab = tabs.firstOrNull { it.id == effectivePreferred } ?: tabs.firstOrNull()
            if (!hasCachedFallback) {
                state = state.copy(tabs = tabs, selectedTabId = chosenTab?.id)
            }
            val page = currentSource.loadPage(chosenTab, cursor = null)
            if (gen != generation) return
            val finalTabs = page.tabs ?: tabs
            val resolvedTabId = chosenTab?.id?.takeIf { id -> finalTabs.any { it.id == id } }
                ?: finalTabs.firstOrNull()?.id
            val persisted = readPersistedFilterSort(activeCache, resolvedTabId)
            if (gen != generation) return
            cachedPageCount = 1
            applyInitialPage(currentSource, tabs, chosenTab, page, persistedSelection = persisted)
            activeCache?.saveTabsAndPageAsync(scope, finalTabs, resolvedTabId, page)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            handleLoadFailure("loadFromScratch", t, gen, allowStale = isRefresh || hasCachedFallback, clearOnFailure = true)
        }
    }

    private fun loadFirstPageForTab(tab: Tab, gen: Long) {
        val currentSource = source ?: return
        val activeCache = cacheBinding
        loadJob = scope.launch {
            var renderedCache = false
            val persisted = readPersistedFilterSort(activeCache, tab.id)
            if (gen != generation) return@launch
            if (activeCache != null) {
                val cached = activeCache.readPageSafe(tab.id)
                if (gen != generation) return@launch
                if (cached != null) {
                    val isFresh = !activeCache.revalidateIfFresh && cached.isFresh(activeCache.key.scope)
                    applyCachedSnapshot(
                        defaultButtons = currentSource.defaultButtons,
                        tabs = cached.tabs ?: state.tabs,
                        chosenTab = tab,
                        snapshot = cached,
                        isRevalidating = !isFresh,
                        persistedSelection = persisted,
                        runCustomQuery = isFresh,
                    )
                    renderedCache = true
                    if (isFresh) return@launch
                }
            }
            try {
                val page = currentSource.loadPage(tab, cursor = null)
                if (gen != generation) return@launch
                val refreshedPersisted = if (renderedCache) {
                    persisted
                } else {
                    readPersistedFilterSort(activeCache, tab.id)
                }
                if (gen != generation) return@launch
                cachedPageCount = 1
                applyInitialPage(currentSource, state.tabs, tab, page, persistedSelection = refreshedPersisted)
                activeCache?.savePageAsync(scope, tab.id, page)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                handleLoadFailure("loadFirstPageForTab(${tab.id})", t, gen, allowStale = renderedCache, clearOnFailure = false)
            }
        }
    }

    private fun handleLoadFailure(
        contextLabel: String,
        t: Throwable,
        gen: Long,
        allowStale: Boolean,
        clearOnFailure: Boolean,
    ) {
        echoPlatformLog(EchoLogLevel.Warn, "EchoFeed", "$contextLabel failed: ${t.message ?: t::class.simpleName}", t)
        if (gen != generation) return
        val classified = classifyFeedError(t)
        onLoadError?.invoke(t, classified)
        val keepStale = allowStale && state.rawItems.isNotEmpty() && !classified.isLoginRequired
        state = state.copy(
            isInitialLoading = false,
            isRefreshing = false,
            isRevalidating = false,
            rawItems = if (!clearOnFailure || keepStale) state.rawItems else emptyList(),
            displayItems = if (!clearOnFailure || keepStale) state.displayItems else emptyList(),
            error = if (keepStale) null else classified,
            staleError = if (keepStale) classified else null,
        )
    }

    private fun applyCachedSnapshot(
        defaultButtons: FeedButtons,
        tabs: List<Tab>,
        chosenTab: Tab?,
        snapshot: CachedFeedSnapshot,
        isRevalidating: Boolean,
        persistedSelection: FeedFilterSortSelection? = null,
        runCustomQuery: Boolean = false,
    ) {
        cachedPageCount = snapshot.pageCount.coerceAtLeast(1)
        val recorded = recordBaseSnapshot(
            defaultButtons = defaultButtons,
            tabs = tabs,
            chosenTab = chosenTab,
            items = snapshot.items,
            buttons = snapshot.buttons,
            nextCursor = snapshot.nextCursor,
        )
        val restoredControls = pendingInitialControls
        pendingInitialControls = null
        val built = buildAppliedPageState(
            tabs = tabs,
            snapshot = recorded,
            isFromCache = true,
            isRevalidating = isRevalidating,
            restoredControls = restoredControls,
            persistedSelection = persistedSelection,
        )
        if (runCustomQuery) {
            syncCustomOrLocalQuery(built)
        } else {
            applyLocalTransforms(built)
        }
    }

    private fun applyInitialPage(
        currentSource: FeedDataSource,
        existingTabs: List<Tab>,
        chosenTab: Tab?,
        page: FeedPage<FeedItem>,
        persistedSelection: FeedFilterSortSelection? = null,
    ) {
        val finalTabs = page.tabs ?: existingTabs
        val recorded = recordBaseSnapshot(
            defaultButtons = currentSource.defaultButtons,
            tabs = finalTabs,
            chosenTab = chosenTab,
            items = page.items,
            buttons = page.buttons,
            nextCursor = page.nextCursor,
        )
        // Avoid list churn when background revalidation matches the rendered snapshot.
        val unchangedSnapshot = (state.isFromCache || state.isRevalidating) &&
            state.activeCustomFeedRef == null &&
            state.tabs == finalTabs &&
            state.selectedTabId == recorded.tabId &&
            state.buttons == recorded.buttons &&
            state.rawItems == recorded.rawItems
        if (unchangedSnapshot) {
            pendingInitialControls = null
            val next = state.copy(
                nextCursor = recorded.nextCursor,
                isInitialLoading = false,
                isRefreshing = false,
                isFromCache = false,
                isRevalidating = false,
                error = null,
                staleError = null,
                appendError = null,
            )
            state = next
            val customRes = resolveCustomFeedQuery(
                nextState = next,
                baseButtons = recorded.buttons,
                defaults = recorded.defaultSelection,
                overrideFeed = null,
            )
            if (customRes.needsCustomQuery) {
                syncCustomOrLocalQuery(next)
            } else if (next.hasActiveLocalTransform && next.nextCursor != null) {
                loadRemainingForTransform()
            }
            return
        }
        val preserveLocalTransforms = state.isRevalidating &&
            state.activeCustomFeedRef == null &&
            state.selectedTabId == recorded.tabId &&
            state.buttons == recorded.buttons
        val restoredControls = pendingInitialControls
        pendingInitialControls = null
        val built = buildAppliedPageState(
            tabs = finalTabs,
            snapshot = recorded,
            isFromCache = false,
            isRevalidating = false,
            preserveLocalTransforms = preserveLocalTransforms,
            restoredControls = restoredControls,
            persistedSelection = persistedSelection,
        )
        syncCustomOrLocalQuery(built)
    }

    private fun recordBaseSnapshot(
        defaultButtons: FeedButtons,
        tabs: List<Tab>,
        chosenTab: Tab?,
        items: List<FeedItem>,
        buttons: FeedButtons?,
        nextCursor: String?,
    ): BaseTabSnapshot {
        val resolvedTabId = chosenTab?.id?.takeIf { id -> tabs.any { it.id == id } }
            ?: tabs.firstOrNull()?.id
        val resolvedButtons = buttons ?: defaultButtons
        val defaults = extractDefaultSelection(resolvedButtons)
        val initialNextCursor = if (items.isEmpty()) null else nextCursor?.takeIf { it.isNotBlank() }
        return BaseTabSnapshot(
            tabId = resolvedTabId,
            rawItems = items,
            buttons = resolvedButtons,
            nextCursor = initialNextCursor,
            defaultSelection = defaults,
        ).also { baseSnapshot = it }
    }

    private fun buildAppliedPageState(
        tabs: List<Tab>,
        snapshot: BaseTabSnapshot,
        isFromCache: Boolean,
        isRevalidating: Boolean,
        preserveLocalTransforms: Boolean = false,
        restoredControls: SavedFeedControls? = null,
        persistedSelection: FeedFilterSortSelection? = null,
    ): FeedUiState {
        val resetSearch = snapshot.buttons.search is FeedSearch.Custom ||
            snapshot.buttons.search is FeedSearch.Disabled
        val searchQuery = when {
            resetSearch -> ""
            restoredControls != null -> restoredControls.searchQuery
            else -> state.searchQuery
        }
        val submittedSearchQuery = when {
            resetSearch -> ""
            restoredControls != null -> restoredControls.submittedSearchQuery
            else -> state.submittedSearchQuery
        }
        val isSearchExpanded = !resetSearch && (restoredControls?.isSearchExpanded ?: state.isSearchExpanded)
        val selection = resolveAppliedSelection(
            snapshot = snapshot,
            preserveLocalTransforms = preserveLocalTransforms,
            restoredControls = restoredControls,
            persistedSelection = persistedSelection,
        )
        return state.copy(
            tabs = tabs,
            selectedTabId = snapshot.tabId,
            rawItems = snapshot.rawItems,
            buttons = snapshot.buttons,
            nextCursor = snapshot.nextCursor,
            isInitialLoading = false,
            isRefreshing = false,
            isFromCache = isFromCache,
            isRevalidating = isRevalidating,
            isAppending = false,
            isQueryLoading = false,
            error = null,
            staleError = null,
            appendError = null,
            searchQuery = searchQuery,
            submittedSearchQuery = submittedSearchQuery,
            isSearchExpanded = isSearchExpanded,
            sortId = selection.sortId,
            isReversed = selection.isReversed,
            selectedFilters = selection.filters,
            excludedFilters = selection.excludedFilters,
            defaultSelection = snapshot.defaultSelection,
            activeCustomFeedRef = null,
            activeCustomQuery = null,
        )
    }

    private fun resolveAppliedSelection(
        snapshot: BaseTabSnapshot,
        preserveLocalTransforms: Boolean,
        restoredControls: SavedFeedControls?,
        persistedSelection: FeedFilterSortSelection?,
    ): FeedFilterSortSelection {
        val raw = when {
            preserveLocalTransforms -> FeedFilterSortSelection(
                sortId = state.sortId,
                isReversed = state.isReversed,
                filters = state.selectedFilters,
                excludedFilters = state.excludedFilters,
            )
            persistedSelection != null -> persistedSelection
            restoredControls != null -> FeedFilterSortSelection(
                sortId = restoredControls.sortId ?: snapshot.defaultSelection.sortId,
                isReversed = restoredControls.isReversed,
                filters = restoredControls.selectedFilters.ifEmpty { snapshot.defaultSelection.filters },
                excludedFilters = restoredControls.excludedFilters.ifEmpty { snapshot.defaultSelection.excludedFilters },
            )
            else -> return snapshot.defaultSelection
        }
        return sanitizeFilterSortSelection(raw, snapshot.buttons, snapshot.defaultSelection)
    }

    private fun createInitialLoadingState(
        buttons: FeedButtons,
        defaults: FeedFilterSortSelection,
        preferredTabId: String? = null,
        preserveTransforms: Boolean = false,
    ): FeedUiState = FeedUiState(
        selectedTabId = preferredTabId,
        buttons = buttons,
        isInitialLoading = true,
        searchQuery = if (preserveTransforms) state.searchQuery else "",
        submittedSearchQuery = if (preserveTransforms) state.submittedSearchQuery else "",
        isSearchExpanded = preserveTransforms && state.isSearchExpanded,
        sortId = if (preserveTransforms) state.sortId else defaults.sortId,
        isReversed = if (preserveTransforms) state.isReversed else defaults.isReversed,
        selectedFilters = if (preserveTransforms) state.selectedFilters else defaults.filters,
        excludedFilters = if (preserveTransforms) state.excludedFilters else defaults.excludedFilters,
        defaultSelection = defaults,
    )

    private fun createRefreshingState(
        buttons: FeedButtons,
        defaults: FeedFilterSortSelection,
        useRefreshIndicator: Boolean,
    ): FeedUiState {
        val resetSearch = state.activeCustomFeedRef != null ||
            state.activeCustomQuery != null ||
            state.buttons.search is FeedSearch.Custom ||
            buttons.search is FeedSearch.Disabled
        return state.copy(
            isRefreshing = useRefreshIndicator,
            isInitialLoading = !useRefreshIndicator,
            isRevalidating = false,
            isAppending = false,
            isQueryLoading = false,
            error = null,
            staleError = null,
            appendError = null,
            searchQuery = if (resetSearch) "" else state.searchQuery,
            submittedSearchQuery = if (resetSearch) "" else state.submittedSearchQuery,
            isSearchExpanded = !resetSearch && state.isSearchExpanded,
            buttons = buttons,
            activeCustomFeedRef = null,
            activeCustomQuery = null,
            defaultSelection = defaults,
        )
    }

    private fun updateRawItems(
        merged: List<FeedItem>,
        nextCursor: String?,
    ) {
        val transformed = transformFeedItems(
            rawItems = merged,
            buttons = state.buttons,
            searchQuery = state.searchQuery,
            sortId = state.sortId,
            isReversed = state.isReversed,
            selectedFilters = state.selectedFilters,
            excludedFilters = state.excludedFilters,
        )
        state = state.copy(
            rawItems = merged,
            displayItems = transformed,
            nextCursor = nextCursor,
            isAppending = false,
            appendError = null,
        )
    }

    private fun beginGeneration(clearBaseSnapshot: Boolean = true) {
        cancelAllJobs()
        generation++
        cachedPageCount = 1
        if (clearBaseSnapshot) {
            baseSnapshot = null
        }
    }

    private fun cancelAllJobs() {
        loadJob?.cancel()
        appendJob?.cancel()
        transformJob?.cancel()
        queryJob?.cancel()
        searchDebounceJob?.cancel()
        loadJob = null
        appendJob = null
        transformJob = null
        queryJob = null
        searchDebounceJob = null
    }
}

internal data class ResolvedAppendPage(
    val items: List<FeedItem>,
    val nextCursor: String?,
)

internal suspend fun fetchNextNonEmptyPage(
    currentSource: FeedDataSource,
    activeTab: Tab?,
    customRef: FeedRef?,
    initialCursor: String,
): ResolvedAppendPage {
    var currentCursor: String? = initialCursor
    var emptyPages = 0
    while (currentCursor != null) {
        val page = if (customRef != null) {
            currentSource.loadCustomFeed(customRef, currentCursor)
        } else {
            currentSource.loadPage(activeTab, currentCursor)
        }
        val candidateNext = page.nextCursor?.takeIf { it.isNotBlank() && it != currentCursor }
        if (page.items.isNotEmpty()) {
            return ResolvedAppendPage(items = page.items, nextCursor = candidateNext)
        }
        emptyPages++
        if (candidateNext == null || emptyPages >= MAX_CONSECUTIVE_EMPTY_APPEND_PAGES) {
            return ResolvedAppendPage(items = emptyList(), nextCursor = null)
        }
        currentCursor = candidateNext
    }
    return ResolvedAppendPage(items = emptyList(), nextCursor = null)
}

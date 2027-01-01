package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.app.extensions.EchoExtensionHandle
import dev.brahmkshatriya.echo.app.storage.CachedFeedSnapshot
import dev.brahmkshatriya.echo.app.storage.CachedFeedTabs
import dev.brahmkshatriya.echo.app.storage.EchoFeedCacheRepository
import dev.brahmkshatriya.echo.app.storage.EchoFeedPreferencesRepository
import dev.brahmkshatriya.echo.app.storage.FeedCacheKey
import dev.brahmkshatriya.echo.app.storage.PersistedFeedFilterSort
import dev.brahmkshatriya.echo.app.ui.errors.cleanSingleLine
import dev.brahmkshatriya.echo.app.ui.errors.findEchoException
import dev.brahmkshatriya.echo.app.ui.errors.formatNetworkErrorMessage
import dev.brahmkshatriya.echo.app.ui.errors.formatRateLimitCooldown
import dev.brahmkshatriya.echo.app.ui.errors.isHostPermissionDenied
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilter
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.FeedSearch
import dev.brahmkshatriya.echo.models.FeedSort
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.models.extractTracks
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal enum class LocalFeedSortOption(val label: String) {
    Title("Title"),
    Subtitle("Subtitle"),
    Duration("Duration"),
    Date("Date"),
    DateAdded("Date added"),
    Artists("Artists"),
    Album("Album"),
    Tracks("Tracks"),
}

@Immutable
internal data class LocalTransformSubtitleContext(
    val sortOption: LocalFeedSortOption? = null,
    val showTypeTag: Boolean = false,
)

@Immutable
internal data class FeedFilterSortSelection(
    val sortId: String? = null,
    val isReversed: Boolean = false,
    val filters: Map<String, List<String>> = emptyMap(),
    val excludedFilters: Map<String, List<String>> = emptyMap(),
)

@Immutable
internal data class FeedErrorState(
    val title: String,
    val details: String,
    val isLoginRequired: Boolean = false,
    val isPermissionDenied: Boolean = false,
    val isNotSupported: Boolean = false,
    val isRegionLocked: Boolean = false,
    val isRateLimited: Boolean = false,
)

@Immutable
internal data class FeedUiState(
    val tabs: List<Tab> = emptyList(),
    val selectedTabId: String? = null,
    val rawItems: List<FeedItem> = emptyList(),
    val displayItems: List<FeedItem> = emptyList(),
    val buttons: FeedButtons = FeedButtons.None,
    val nextCursor: String? = null,
    val isInitialLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isAppending: Boolean = false,
    val isQueryLoading: Boolean = false,
    val isLoadingAllForTransform: Boolean = false,
    val isFromCache: Boolean = false,
    val isRevalidating: Boolean = false,
    val error: FeedErrorState? = null,
    val staleError: FeedErrorState? = null,
    val appendError: FeedErrorState? = null,
    val searchQuery: String = "",
    val submittedSearchQuery: String = "",
    val isSearchExpanded: Boolean = false,
    val sortId: String? = null,
    val isReversed: Boolean = false,
    val selectedFilters: Map<String, List<String>> = emptyMap(),
    val excludedFilters: Map<String, List<String>> = emptyMap(),
    val defaultSelection: FeedFilterSortSelection = FeedFilterSortSelection(),
    val activeCustomFeedRef: FeedRef? = null,
    val activeCustomQuery: FeedQuery? = null,
) {
    val activeSortLabel: String?
        get() {
            val id = sortId ?: return null
            return when (val sort = buttons.sort) {
                is FeedSort.Local -> LocalFeedSortOption.entries.firstOrNull { it.name == id }?.label
                is FeedSort.Custom -> sort.options.firstOrNull { it.id == id }?.title
                FeedSort.Disabled -> null
            }
        }

    val activeFilterCount: Int
        get() = selectedFilters.values.sumOf { it.size } + excludedFilters.values.sumOf { it.size }

    val hasNonDefaultSort: Boolean
        get() = sortId != defaultSelection.sortId || isReversed != defaultSelection.isReversed

    val hasNonDefaultFilters: Boolean
        get() = normalizedFilterMap(selectedFilters) != normalizedFilterMap(defaultSelection.filters) ||
            normalizedFilterMap(excludedFilters) != normalizedFilterMap(defaultSelection.excludedFilters)

    val activeFilterAndSortCount: Int
        get() = countActiveFilterSortSelections(
            selection = FeedFilterSortSelection(
                sortId = sortId,
                isReversed = isReversed,
                filters = selectedFilters,
                excludedFilters = excludedFilters,
            ),
            defaults = defaultSelection,
        )

    val hasActiveLocalTransform: Boolean
        get() {
            val localSearch = buttons.search is FeedSearch.Local && searchQuery.isNotBlank()
            val localSort = buttons.sort is FeedSort.Local && (sortId != null || isReversed)
            val localFilter = buttons.filter is FeedFilter.Local && activeFilterCount > 0
            return localSearch || localSort || localFilter
        }

    val localSubtitleContext: LocalTransformSubtitleContext?
        get() {
            val activeLocalSort = if (buttons.sort is FeedSort.Local) {
                sortId?.let { id -> LocalFeedSortOption.entries.firstOrNull { it.name == id } }
            } else {
                null
            }
            val showTypeTag = buttons.filter is FeedFilter.Local && (
                selectedFilters[LOCAL_FILTER_TYPE_ID].orEmpty().isNotEmpty() ||
                    excludedFilters[LOCAL_FILTER_TYPE_ID].orEmpty().isNotEmpty()
                )
            if (activeLocalSort == null && !showTypeTag) return null
            return LocalTransformSubtitleContext(
                sortOption = activeLocalSort,
                showTypeTag = showTypeTag,
            )
        }

    val hasActiveControls: Boolean
        get() = searchQuery.isNotBlank() ||
            isSearchExpanded ||
            hasNonDefaultSort ||
            hasNonDefaultFilters ||
            activeCustomFeedRef != null

    val isEmpty: Boolean
        get() = !isInitialLoading && !isRefreshing && !isQueryLoading && error == null && displayItems.isEmpty()

    val hasVisibleTabs: Boolean
        get() = tabs.size > 1

    /** Whether `feedSectionItems` with [showEmptyState] will render any visible cards or tabs. */
    fun hasVisibleSectionContent(showEmptyState: Boolean = false): Boolean =
        showEmptyState || hasVisibleTabs || !isEmpty || hasActiveControls

    val selectedTab: Tab?
        get() = tabs.firstOrNull { it.id == selectedTabId } ?: tabs.firstOrNull()

    val extractedTracks: List<Track> by lazy(LazyThreadSafetyMode.NONE) {
        displayItems.extractTracks()
    }

    /**
     * Exact ordinal index in [extractedTracks] for each entry in [displayItems] that is a single
     * [FeedItem.Media] wrapping a [Track], or `-1` otherwise. Preserves distinct queue
     * indices when duplicate track IDs appear in a feed.
     */
    val extractedTrackIndexByItemIndex: IntArray by lazy(LazyThreadSafetyMode.NONE) {
        computeExtractedTrackIndices()
    }

    private fun computeExtractedTrackIndices(): IntArray {
        val indices = IntArray(displayItems.size) { -1 }
        var trackOffset = 0
        for (i in displayItems.indices) {
            when (val entry = displayItems[i]) {
                is FeedItem.Media -> {
                    if (entry.item is Track) {
                        indices[i] = trackOffset++
                    }
                }
                is FeedItem.Section -> {
                    for (card in entry.items) {
                        if (card is FeedItem.Media && card.item is Track) trackOffset++
                    }
                }
                is FeedItem.Category,
                is FeedItem.Header,
                is FeedItem.Custom,
                -> Unit
            }
        }
        return indices
    }
}

internal fun countActiveFilterSortSelections(
    selection: FeedFilterSortSelection,
    defaults: FeedFilterSortSelection,
): Int {
    var count = 0
    if (selection.sortId != defaults.sortId || selection.isReversed != defaults.isReversed) {
        count++
    }
    val allGroupIds = selection.filters.keys + selection.excludedFilters.keys +
        defaults.filters.keys + defaults.excludedFilters.keys
    for (groupId in allGroupIds) {
        val defaultIncluded = defaults.filters[groupId].orEmpty().toSet()
        val defaultExcluded = defaults.excludedFilters[groupId].orEmpty().toSet()
        val currentIncluded = selection.filters[groupId].orEmpty()
        val currentExcluded = selection.excludedFilters[groupId].orEmpty()
        count += currentIncluded.count { it !in defaultIncluded }
        count += currentExcluded.count { it !in defaultExcluded }
    }
    return count
}

internal interface FeedDataSource {
    val defaultButtons: FeedButtons
    suspend fun loadTabs(): List<Tab> = emptyList()
    suspend fun loadPage(tab: Tab?, cursor: String?): FeedPage<FeedItem>
    suspend fun loadCustomFeed(ref: FeedRef, cursor: String?): FeedPage<FeedItem> {
        throw EchoError.NotSupported.asException("Custom feed queries are not supported here")
    }
}

internal open class HandleFeedDataSource(
    protected val handle: EchoExtensionHandle,
    override val defaultButtons: FeedButtons = FeedButtons.None,
    private val tabsLoader: (suspend EchoExtensionHandle.() -> List<Tab>)? = null,
    private val pageLoader: (suspend EchoExtensionHandle.(tab: Tab?, cursor: String?) -> FeedPage<FeedItem>)? = null,
) : FeedDataSource {
    override suspend fun loadTabs(): List<Tab> =
        tabsLoader?.invoke(handle) ?: emptyList()

    override suspend fun loadPage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        pageLoader?.invoke(handle, tab, cursor)
            ?: throw EchoError.NotSupported.asException("Feed page loader not configured")

    override suspend fun loadCustomFeed(ref: FeedRef, cursor: String?): FeedPage<FeedItem> =
        handle.loadFeed(ref = ref, tab = null, cursor = cursor)
}

internal data class FeedCacheBinding(
    val repository: EchoFeedCacheRepository,
    val key: FeedCacheKey,
    val revalidateIfFresh: Boolean = false,
    val preferences: EchoFeedPreferencesRepository? = null,
    val preferencesKey: FeedCacheKey = key,
) {
    suspend fun readTabsSafe(): CachedFeedTabs? =
        runCatchingNonCancellation { repository.readTabs(key) }.getOrNull()

    suspend fun readSelectedTabIdSafe(): String? =
        runCatchingNonCancellation { repository.readSelectedTabId(key) }.getOrNull()

    suspend fun readPageSafe(tabId: String?): CachedFeedSnapshot? =
        runCatchingNonCancellation { repository.readPage(key, tabId) }.getOrNull()

    suspend fun readFilterSortSafe(tabId: String?): FeedFilterSortSelection? =
        preferences?.let { repo ->
            runCatchingNonCancellation { repo.readFilterSort(preferencesKey, tabId) }
                .getOrNull()
                ?.let { saved ->
                    FeedFilterSortSelection(
                        sortId = saved.sortId,
                        isReversed = saved.isReversed,
                        filters = saved.filters,
                        excludedFilters = saved.excludedFilters,
                    )
                }
        }

    suspend fun saveFilterSortSafe(tabId: String?, selection: FeedFilterSortSelection) {
        val repo = preferences ?: return
        runCatchingNonCancellation {
            repo.saveFilterSort(
                key = preferencesKey,
                tabId = tabId,
                selection = PersistedFeedFilterSort(
                    sortId = selection.sortId,
                    isReversed = selection.isReversed,
                    filters = selection.filters,
                    excludedFilters = selection.excludedFilters,
                ),
            )
        }
    }

    suspend fun clearFilterSortSafe(tabId: String?) {
        val repo = preferences ?: return
        runCatchingNonCancellation { repo.clearFilterSort(preferencesKey, tabId) }
    }

    fun saveSelectedTabAsync(scope: CoroutineScope, tabId: String) {
        scope.launch {
            runCatchingNonCancellation { repository.saveSelectedTab(key, tabId) }
        }
    }

    fun saveTabsAndPageAsync(
        scope: CoroutineScope,
        tabs: List<Tab>,
        tabId: String?,
        page: FeedPage<FeedItem>,
    ) {
        scope.launch {
            runCatchingNonCancellation {
                repository.saveTabs(key, tabs, tabId)
                repository.savePage(
                    key = key,
                    tabId = tabId,
                    items = page.items,
                    tabs = page.tabs,
                    buttons = page.buttons,
                    nextCursor = page.nextCursor,
                    pageCount = 1,
                )
            }
        }
    }

    fun savePageAsync(
        scope: CoroutineScope,
        tabId: String?,
        page: FeedPage<FeedItem>,
    ) = savePageAsync(
        scope = scope,
        tabId = tabId,
        items = page.items,
        tabs = page.tabs,
        buttons = page.buttons,
        nextCursor = page.nextCursor,
        pageCount = 1,
    )

    fun savePageAsync(
        scope: CoroutineScope,
        tabId: String?,
        items: List<FeedItem>,
        tabs: List<Tab>?,
        buttons: FeedButtons?,
        nextCursor: String?,
        pageCount: Int,
    ) {
        scope.launch {
            runCatchingNonCancellation {
                repository.savePage(
                    key = key,
                    tabId = tabId,
                    items = items,
                    tabs = tabs,
                    buttons = buttons,
                    nextCursor = nextCursor,
                    pageCount = pageCount,
                )
            }
        }
    }
}

internal fun classifyFeedError(t: Throwable): FeedErrorState {
    val found = findEchoException(t)
    val echoErr = found?.error
    val rawMessage = cleanSingleLine(found?.message ?: t.message)
    val details = t.stackTraceToString()
    if (isHostPermissionDenied(t, echoErr, rawMessage)) {
        return FeedErrorState(
            title = rawMessage.ifBlank { "Permission denied" },
            details = details,
            isPermissionDenied = true,
        )
    }
    return when (echoErr) {
        EchoError.LoginRequired, EchoError.Unauthorized -> FeedErrorState(
            title = rawMessage.ifBlank { "Sign in required" },
            details = details,
            isLoginRequired = true,
        )
        EchoError.NotSupported -> FeedErrorState(
            title = rawMessage.takeIf { it.isNotBlank() && !it.equals("Not supported", ignoreCase = true) }
                ?: "Not supported by this extension",
            details = details,
            isNotSupported = true,
        )
        EchoError.RegionLocked -> FeedErrorState(
            title = rawMessage.takeIf { it.isNotBlank() && !it.equals("Region locked", ignoreCase = true) }
                ?: "Not available in your region",
            details = details,
            isRegionLocked = true,
        )
        is EchoError.RateLimited -> FeedErrorState(
            title = rawMessage.takeIf {
                it.isNotBlank() &&
                    !it.equals("Rate limited", ignoreCase = true) &&
                    !it.startsWith("Rate limited;", ignoreCase = true)
            } ?: formatRateLimitCooldown(echoErr.retryAfterMs),
            details = details,
            isRateLimited = true,
        )
        is EchoError.Network -> FeedErrorState(
            title = formatNetworkErrorMessage(echoErr, rawMessage),
            details = details,
        )
        else -> FeedErrorState(
            title = rawMessage.ifBlank { t::class.simpleName ?: "Something went wrong" },
            details = details,
        )
    }
}

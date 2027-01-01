package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.extensions.EchoExtensionHandle
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.storage.FeedCacheKey
import dev.brahmkshatriya.echo.app.storage.FeedCacheScope
import dev.brahmkshatriya.echo.app.ui.SavedSearchUiState
import dev.brahmkshatriya.echo.app.ui.UiSessionStore
import dev.brahmkshatriya.echo.app.ui.restoreTextAndSelection
import dev.brahmkshatriya.echo.app.ui.feed.FeedCacheBinding
import dev.brahmkshatriya.echo.app.ui.feed.FeedController
import dev.brahmkshatriya.echo.app.ui.feed.FeedFilterSortSelection
import dev.brahmkshatriya.echo.app.ui.feed.FeedUiState
import dev.brahmkshatriya.echo.app.ui.feed.HandleFeedDataSource
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilterGroup
import dev.brahmkshatriya.echo.models.FeedFilterOption
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Tab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

private const val QUICK_SEARCH_DEBOUNCE_MS = 200L
private const val MAX_RECENT_QUERIES = 12

internal class SearchViewModel(
    private val extensionComponent: ExtensionComponent,
    private val uiSessionStore: UiSessionStore? = null,
) : ViewModel() {
    val controller = FeedController(
        scope = viewModelScope,
        initialButtons = SearchDefaultButtons,
        onLoadError = { err, classified ->
            extensionComponent.recordReportedError(
                error = err,
                fallbackTitle = classified.title,
                header = "Search Error",
                kind = CrashLogKind.FeedError,
                extensionId = boundExtensionId,
                details = classified.details,
                skipPassiveNetworkAndAuth = true,
            )
        },
    )
    val searchTextFieldState = TextFieldState()

    var submittedQuery by mutableStateOf("")
        private set

    var isSuggestionsOpen by mutableStateOf(false)
        private set

    var suggestions by mutableStateOf<List<QuickSearchItem>>(emptyList())
        private set

    var isLoadingSuggestions by mutableStateOf(false)
        private set

    var boundExtensionId by mutableStateOf<String?>(null)
        private set
    private var boundAccountId: String? = null
    private var boundHandle by mutableStateOf<EchoExtensionHandle?>(null)
    private var boundSupportsQuickSearch: Boolean = false
    private var suggestionJob: Job? = null
    private var suggestionGeneration: Long = 0L
    private var historyLoadJob: Job? = null
    private var historyVersion: Long = 0L
    private var persistedRecentQueries: List<String> = emptyList()

    val feedState: FeedUiState get() = controller.state

    init {
        observeSelectedExtension()
        observeDraftChanges()
        observePendingSearchRequests()
        observeFeedInvalidations()
        observeSearchStatePersistence()
    }

    private fun observeSearchStatePersistence() {
        val store = uiSessionStore ?: return
        viewModelScope.launch {
            snapshotFlow {
                val extId = boundExtensionId ?: return@snapshotFlow null
                val draft = searchTextFieldState.text.toString()
                val sel = searchTextFieldState.selection
                val tabId = controller.state.selectedTabId
                val controls = if (controller.state.isInitialLoading && controller.state.rawItems.isEmpty()) {
                    null
                } else {
                    controller.exportControls()
                }
                Triple(
                    extId,
                    SavedSearchUiState(
                        submittedQuery = submittedQuery,
                        draftQuery = draft,
                        selectedTabId = tabId,
                        draftSelectionStart = sel.start,
                        draftSelectionEnd = sel.end,
                    ),
                    controls,
                )
            }
                .distinctUntilChanged()
                .collect { snapshot ->
                    if (snapshot != null) {
                        store.updateSearchState(snapshot.first, snapshot.second)
                        snapshot.third?.let { store.updateFeedControls("search:${snapshot.first}", it) }
                    }
                }
        }
    }

    private fun observeSelectedExtension() {
        viewModelScope.launch {
            snapshotFlow {
                val ext = extensionComponent.selectedContentExtension
                ext?.let { BindingKey(it.id, it.handle) }
            }
                .distinctUntilChanged()
                .collect { key ->
                    val ext = key?.let { extensionComponent.get(it.extensionId) }
                    bindExtension(ext)
                }
        }
    }

    private fun observeDraftChanges() {
        viewModelScope.launch {
            snapshotFlow { searchTextFieldState.text.toString() }
                .distinctUntilChanged()
                .collect { draft ->
                    if (isSuggestionsOpen) {
                        scheduleSuggestions(draft, immediate = draft.isBlank())
                    }
                }
        }
    }

    private fun observePendingSearchRequests() {
        viewModelScope.launch {
            snapshotFlow {
                val request = extensionComponent.pendingSearchRequest
                val handle = boundHandle
                if (request != null && request.extensionId == boundExtensionId && handle != null) {
                    request
                } else {
                    null
                }
            }
                .distinctUntilChanged()
                .collect { request ->
                    if (request != null) {
                        extensionComponent.consumePendingSearchRequest(request.requestId)
                        submitQuery(request.query)
                    }
                }
        }
    }

    private fun observeFeedInvalidations() {
        viewModelScope.launch {
            extensionComponent.feedSignals.collect(::handleFeedSignal)
        }
    }

    private fun handleFeedSignal(signal: ExtensionComponent.AccountFeedSignal) {
        if (signal.extensionId != boundExtensionId) return
        when (signal) {
            is ExtensionComponent.AccountFeedSignal.Switching -> {
                historyLoadJob?.cancel()
                historyLoadJob = null
                historyVersion++
                cancelSuggestions()
                persistedRecentQueries = emptyList()
                suggestions = emptyList()
                controller.suspendForReload()
            }
            is ExtensionComponent.AccountFeedSignal.Invalidated -> {
                val isFullInvalidation = signal.scope == ExtensionEvent.FeedInvalidated.Scope.All
                val targetId = signal.feedId
                val matchesDisplayedMedia = signal.scope == ExtensionEvent.FeedInvalidated.Scope.MediaItem &&
                    (targetId == null || controller.containsMediaItem(targetId))
                if (!isFullInvalidation && !matchesDisplayedMedia) return
                val ext = boundExtensionId?.let(extensionComponent::get)
                if (isFullInvalidation) {
                    boundAccountId = ext?.activeAccountId
                    if (ext != null) {
                        loadPersistedSearchHistory(ext.id, ext.activeAccountId)
                    }
                }
                controller.invalidate(cache = ext?.let { searchCacheBinding(it, submittedQuery) })
            }
        }
    }

    private fun bindExtension(ext: ManagedExtension?) {
        val extensionChanged = ext?.id != boundExtensionId
        boundExtensionId = ext?.id
        boundAccountId = ext?.activeAccountId
        boundHandle = ext?.handle
        boundSupportsQuickSearch = ext != null && Capability.QuickSearch in ext.capabilities

        cancelSuggestions()
        if (extensionChanged) {
            historyLoadJob?.cancel()
            historyLoadJob = null
            historyVersion++
            persistedRecentQueries = emptyList()
            suggestions = emptyList()
        }
        if (ext == null || Capability.SearchFeed !in ext.capabilities) {
            if (extensionChanged) {
                submittedQuery = ""
                searchTextFieldState.clearText()
            }
            isSuggestionsOpen = false
            controller.clear()
            return
        }

        val savedSearch = uiSessionStore?.searchState(ext.id)
        val savedControls = uiSessionStore?.feedControls("search:${ext.id}")
        val pending = extensionComponent.pendingSearchRequest
        val handle = ext.handle
        val hasMatchingPending = pending != null && pending.extensionId == ext.id
        val nextQuery = when {
            hasMatchingPending -> {
                if (handle != null) {
                    extensionComponent.consumePendingSearchRequest(pending.requestId)
                }
                pending.query.trim()
            }
            extensionChanged -> savedSearch?.submittedQuery.orEmpty()
            else -> submittedQuery
        }
        val restoredDraft = if (extensionChanged && !hasMatchingPending) {
            savedSearch?.draftQuery?.takeIf { it.isNotEmpty() } ?: nextQuery
        } else {
            nextQuery
        }
        val preferredTabId = if (!hasMatchingPending) savedSearch?.selectedTabId ?: savedControls?.selectedTabId else null

        if (nextQuery.isNotEmpty()) {
            recordRecentQuery(ext.id, ext.activeAccountId, nextQuery)
        } else {
            loadPersistedSearchHistory(ext.id, ext.activeAccountId)
        }
        submittedQuery = nextQuery
        if (searchTextFieldState.text.toString() != restoredDraft) {
            if (extensionChanged && !hasMatchingPending && restoredDraft == savedSearch?.draftQuery) {
                searchTextFieldState.restoreTextAndSelection(
                    value = restoredDraft,
                    selectionStart = savedSearch.draftSelectionStart,
                    selectionEnd = savedSearch.draftSelectionEnd,
                )
            } else if (restoredDraft.isEmpty()) {
                searchTextFieldState.clearText()
            } else {
                searchTextFieldState.setTextAndPlaceCursorAtEnd(restoredDraft)
            }
        }
        isSuggestionsOpen = false
        if (handle == null) {
            controller.preloadFromCache(
                defaultButtons = SearchDefaultButtons,
                cache = searchCacheBinding(ext, nextQuery),
                preferredTabId = preferredTabId,
                initialControls = savedControls,
            )
            return
        }
        controller.bind(
            dataSource = searchDataSource(handle, nextQuery),
            preferredTabId = preferredTabId,
            resetTransforms = true,
            cache = searchCacheBinding(ext, nextQuery),
            initialControls = savedControls,
        )
    }

    private fun searchCacheBinding(ext: ManagedExtension, query: String): FeedCacheBinding {
        val normalizedQuery = query.trim().lowercase()
        val cacheKey = FeedCacheKey.of(
            extensionId = ext.id,
            accountId = ext.activeAccountId,
            scope = FeedCacheScope.Search,
            feedId = normalizedQuery,
        )
        return FeedCacheBinding(
            repository = extensionComponent.database.feedCache,
            preferences = extensionComponent.database.feedPreferences,
            key = cacheKey,
            preferencesKey = cacheKey.copy(feedId = if (normalizedQuery.isEmpty()) "" else "__query__"),
        )
    }

    private fun loadPersistedSearchHistory(extensionId: String, accountId: String?) {
        historyLoadJob?.cancel()
        val version = ++historyVersion
        historyLoadJob = viewModelScope.launch {
            val loaded = readRecentQueriesSafe(extensionId, accountId)
            if (version != historyVersion) return@launch
            if (boundExtensionId == extensionId && boundAccountId == accountId) {
                persistedRecentQueries = loaded
                if (isSuggestionsOpen) {
                    scheduleSuggestions(searchTextFieldState.text.toString(), immediate = true)
                }
            }
        }
    }

    private suspend fun readRecentQueriesSafe(extensionId: String, accountId: String?): List<String> = try {
        extensionComponent.database.searchHistory.getRecent(
            extensionId = extensionId,
            accountId = accountId,
            limit = MAX_RECENT_QUERIES,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        emptyList()
    }

    fun openSuggestions() {
        if (boundHandle == null) return
        if (!isSuggestionsOpen) {
            isSuggestionsOpen = true
        }
        val draft = searchTextFieldState.text.toString()
        scheduleSuggestions(draft, immediate = true)
    }

    fun closeSuggestions() {
        isSuggestionsOpen = false
        cancelSuggestions()
        if (searchTextFieldState.text.toString() != submittedQuery) {
            if (submittedQuery.isEmpty()) {
                searchTextFieldState.clearText()
            } else {
                searchTextFieldState.setTextAndPlaceCursorAtEnd(submittedQuery)
            }
        }
    }

    fun clearDraft() {
        searchTextFieldState.clearText()
        if (isSuggestionsOpen) {
            scheduleSuggestions("", immediate = true)
        }
    }

    fun insertDraftQuery(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        searchTextFieldState.setTextAndPlaceCursorAtEnd(trimmed)
    }

    fun clearSearch() {
        cancelSuggestions()
        isSuggestionsOpen = false
        searchTextFieldState.clearText()
        if (submittedQuery.isEmpty() && controller.state.error == null) return
        submittedQuery = ""
        val handle = boundHandle ?: return
        val ext = boundExtensionId?.let(extensionComponent::get)
        controller.bind(
            dataSource = searchDataSource(handle, ""),
            preferredTabId = null,
            resetTransforms = true,
            cache = ext?.let { searchCacheBinding(it, "") },
        )
    }

    fun submitQuery(rawQuery: String = searchTextFieldState.text.toString()) {
        val trimmed = rawQuery.trim()
        cancelSuggestions()
        isSuggestionsOpen = false
        val ext = boundExtensionId?.let(extensionComponent::get)
        if (trimmed.isEmpty()) {
            searchTextFieldState.clearText()
        } else {
            searchTextFieldState.setTextAndPlaceCursorAtEnd(trimmed)
            boundExtensionId?.let { recordRecentQuery(it, ext?.activeAccountId ?: boundAccountId, trimmed) }
        }
        val shouldReload = trimmed != submittedQuery || controller.state.error != null
        submittedQuery = trimmed
        val handle = boundHandle ?: return
        if (shouldReload) {
            controller.bind(
                dataSource = searchDataSource(handle, trimmed),
                preferredTabId = null,
                resetTransforms = true,
                cache = ext?.let { searchCacheBinding(it, trimmed) },
            )
        }
    }

    fun deleteSuggestion(item: QuickSearchItem) {
        val extId = boundExtensionId
        val accountId = boundAccountId
        if (item is QuickSearchItem.Query && extId != null) {
            historyLoadJob?.cancel()
            historyLoadJob = null
            historyVersion++
            persistedRecentQueries = persistedRecentQueries.filterNot { it.equals(item.query, ignoreCase = true) }
            viewModelScope.launch {
                try {
                    extensionComponent.database.searchHistory.delete(extId, accountId, item.query)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                }
            }
        }
        suggestions = suggestions.filterNot { it == item }

        val handle = boundHandle
        if (handle != null && boundSupportsQuickSearch) {
            viewModelScope.launch {
                try {
                    handle.deleteQuickSearch(item)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Best-effort history removal on extensions that reject deletion.
                }
            }
        }
    }

    private fun scheduleSuggestions(rawQuery: String, immediate: Boolean) {
        suggestionJob?.cancel()
        val generation = ++suggestionGeneration
        val trimmed = rawQuery.trim()
        val extId = boundExtensionId
        val initialLocalMatches = matchingRecentQueries(extId, trimmed)
        val handle = boundHandle

        if (handle == null || !boundSupportsQuickSearch) {
            isLoadingSuggestions = false
            suggestions = initialLocalMatches
            return
        }

        if (initialLocalMatches.isNotEmpty() || trimmed.isEmpty()) {
            suggestions = initialLocalMatches
        }

        suggestionJob = viewModelScope.launch {
            if (!immediate) {
                delay(QUICK_SEARCH_DEBOUNCE_MS.milliseconds)
            }
            if (generation != suggestionGeneration || !isSuggestionsOpen) return@launch
            isLoadingSuggestions = true
            try {
                val remote = handle.quickSearch(trimmed)
                if (generation != suggestionGeneration || !isSuggestionsOpen) return@launch
                suggestions = mergeSuggestions(remote, matchingRecentQueries(extId, trimmed))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (generation != suggestionGeneration) return@launch
                suggestions = matchingRecentQueries(extId, trimmed)
            } finally {
                if (generation == suggestionGeneration) {
                    isLoadingSuggestions = false
                }
            }
        }
    }

    private fun cancelSuggestions() {
        suggestionJob?.cancel()
        suggestionJob = null
        suggestionGeneration++
        isLoadingSuggestions = false
    }

    private fun recordRecentQuery(extensionId: String, accountId: String?, query: String) {
        val updated = buildList {
            add(query)
            for (entry in persistedRecentQueries) {
                if (!entry.equals(query, ignoreCase = true) && size < MAX_RECENT_QUERIES) {
                    add(entry)
                }
            }
        }
        persistedRecentQueries = updated
        historyLoadJob?.cancel()
        val version = ++historyVersion
        historyLoadJob = viewModelScope.launch {
            try {
                extensionComponent.database.searchHistory.record(
                    extensionId = extensionId,
                    accountId = accountId,
                    query = query,
                    maxEntries = MAX_RECENT_QUERIES,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                return@launch
            }
            val loaded = readRecentQueriesSafe(extensionId, accountId)
            if (version == historyVersion && boundExtensionId == extensionId && boundAccountId == accountId) {
                persistedRecentQueries = loaded
            }
        }
    }

    private fun matchingRecentQueries(extensionId: String?, query: String): List<QuickSearchItem.Query> {
        if (extensionId == null) return emptyList()
        val entries = persistedRecentQueries
        val filtered = if (query.isEmpty()) {
            entries
        } else {
            entries.filter { it.contains(query, ignoreCase = true) }
        }
        return filtered.map { QuickSearchItem.Query(query = it, isHistory = true) }
    }

    private fun mergeSuggestions(
        remote: List<QuickSearchItem>,
        localHistory: List<QuickSearchItem.Query>,
    ): List<QuickSearchItem> {
        if (localHistory.isEmpty()) return remote
        val seenQueries = hashSetOf<String>()
        val result = ArrayList<QuickSearchItem>(remote.size + localHistory.size)
        for (item in localHistory) {
            if (seenQueries.add(item.query.lowercase())) {
                result += item
            }
        }
        for (item in remote) {
            if (item is QuickSearchItem.Query) {
                if (seenQueries.add(item.query.lowercase())) {
                    result += item
                }
            } else {
                result += item
            }
        }
        return result
    }

    fun selectTab(tab: Tab) = controller.selectTab(tab)
    fun refresh() = controller.refresh()
    fun retry() = controller.retry()
    fun loadMore() = controller.loadMore()
    fun setSearchExpanded(expanded: Boolean) = controller.setSearchExpanded(expanded)
    fun setSearchQuery(query: String) = controller.setSearchQuery(query)
    fun submitFeedSearch() = controller.submitSearch()
    fun applyFilterSort(selection: FeedFilterSortSelection) = controller.applyFilterSort(selection)
    fun clearSortOption() = controller.clearSortOption()
    fun clearReversed() = controller.clearReversed()
    fun removeFilterChip(groupId: String, optionId: String, excluded: Boolean) =
        controller.removeFilterChip(groupId, optionId, excluded)
    fun toggleInlineSingleFilter(group: FeedFilterGroup.Single, option: FeedFilterOption) =
        controller.toggleInlineSingleFilter(group, option)
    fun toggleInlineMultiFilter(group: FeedFilterGroup.Multi, option: FeedFilterOption, exclude: Boolean) =
        controller.toggleInlineMultiFilter(group, option, exclude)
    fun toggleInlineToggleFilter(group: FeedFilterGroup.Toggle) =
        controller.toggleInlineToggleFilter(group)
    fun resetFilterAndSort() = controller.resetFilterAndSort()

    private data class BindingKey(
        val extensionId: String,
        val handle: EchoExtensionHandle?,
    )
}

private val SearchDefaultButtons = FeedButtons.None

internal fun searchDataSource(
    handle: EchoExtensionHandle,
    query: String,
): HandleFeedDataSource = HandleFeedDataSource(
    handle = handle,
    defaultButtons = SearchDefaultButtons,
    tabsLoader = { searchTabs(query) },
    pageLoader = { tab, cursor -> searchResults(query = query, tab = tab, cursor = cursor) },
)

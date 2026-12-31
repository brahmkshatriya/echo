package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.brahmkshatriya.echo.app.extensions.AvailableExtension
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.hasContentCapabilities
import dev.brahmkshatriya.echo.app.extensions.hasLyricsCapabilities
import dev.brahmkshatriya.echo.app.extensions.hasTrackerCapabilities
import dev.brahmkshatriya.echo.app.extensions.matchesExtensionsMode
import dev.brahmkshatriya.echo.app.ui.SavedExtensionsUiState
import dev.brahmkshatriya.echo.app.ui.UiSessionStore
import dev.brahmkshatriya.echo.app.ui.restoreTextAndSelection
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.models.Capability
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

enum class ExtensionListCategory(val label: String) {
    Content("Content"),
    Tracker("Tracker"),
    Lyrics("Lyrics"),
    Others("Others"),
    ;

    fun matches(extension: ManagedExtension): Boolean = matches(extension.capabilities)

    fun matches(extension: AvailableExtension): Boolean = matches(extension.capabilities)

    private fun matches(capabilities: Set<Capability>): Boolean = when (this) {
        Content -> capabilities.hasContentCapabilities()
        Tracker -> capabilities.hasTrackerCapabilities()
        Lyrics -> capabilities.hasLyricsCapabilities()
        Others -> !Content.matches(capabilities) &&
            !Tracker.matches(capabilities) &&
            !Lyrics.matches(capabilities)
    }
}

internal fun EchoAdultContent.matchesExtensionSearchPool(
    showAdultExtensions: Boolean,
    hasAdultContentFilter: Boolean,
): Boolean = if (!showAdultExtensions) {
    this != EchoAdultContent.Yes
} else {
    hasAdultContentFilter || matchesExtensionsMode(showAdultExtensions = true)
}

class ExtensionsViewModel(
    val extensionComponent: ExtensionComponent,
    private val uiSessionStore: UiSessionStore? = null,
) : ViewModel() {

    private var refreshJob: Job? = null

    internal val addController = AddExtensionController(extensionComponent, viewModelScope)

    var manualRefreshing by mutableStateOf(false)
    val isRefreshing: Boolean
        get() = manualRefreshing || extensionComponent.isDiscovering || extensionComponent.isCheckingUpdates

    var overflowMenuExpanded by mutableStateOf(false)
    var selectedCategory by mutableStateOf<ExtensionListCategory?>(null)
    var selectedNotInstalledCategory by mutableStateOf<ExtensionListCategory?>(null)
    var filterSheetVisible by mutableStateOf(false)
    var sortOption by mutableStateOf(ExtensionSortOption.CustomOrder)
    var sortAscending by mutableStateOf(ExtensionSortOption.CustomOrder.defaultAscending)
    var storesDialogVisible by mutableStateOf(false)
    val searchTextFieldState = TextFieldState()

    init {
        restoreSavedUiState()
        observeUiStatePersistence()
    }

    private fun restoreSavedUiState() {
        val saved = uiSessionStore?.extensionsUiState ?: return
        selectedCategory = saved.selectedCategory?.let { name ->
            ExtensionListCategory.entries.firstOrNull { it.name == name }
        }
        selectedNotInstalledCategory = saved.selectedNotInstalledCategory?.let { name ->
            ExtensionListCategory.entries.firstOrNull { it.name == name }
        }
        saved.sortOption?.let { name ->
            ExtensionSortOption.entries.firstOrNull { it.name == name }?.let { sortOption = it }
        }
        sortAscending = saved.sortAscending
        if (saved.searchQuery.isNotEmpty()) {
            searchTextFieldState.restoreTextAndSelection(
                value = saved.searchQuery,
                selectionStart = saved.searchSelectionStart,
                selectionEnd = saved.searchSelectionEnd,
            )
        }
    }

    private fun observeUiStatePersistence() {
        val store = uiSessionStore ?: return
        viewModelScope.launch {
            snapshotFlow {
                val sel = searchTextFieldState.selection
                SavedExtensionsUiState(
                    searchQuery = searchTextFieldState.text.toString(),
                    searchSelectionStart = sel.start,
                    searchSelectionEnd = sel.end,
                    selectedCategory = selectedCategory?.name,
                    selectedNotInstalledCategory = selectedNotInstalledCategory?.name,
                    sortOption = sortOption.takeIf { it != ExtensionSortOption.CustomOrder }?.name,
                    sortAscending = sortAscending,
                )
            }
                .distinctUntilChanged()
                .collect(store::updateExtensionsUiState)
        }
    }

    val showAdultExtensions: Boolean
        get() = extensionComponent.showAdultExtensions

    val activeSearchQuery: String by derivedStateOf {
        searchTextFieldState.text.toString().trim()
    }

    val parsedSearchQuery: ParsedExtensionSearchQuery by derivedStateOf {
        parseExtensionSearchQuery(
            raw = searchTextFieldState.text.toString(),
            allowAdultContent = extensionComponent.showAdultExtensions,
        )
    }

    val filterContext: ExtensionFilterContext by derivedStateOf {
        ExtensionFilterContext(
            availableUpdates = extensionComponent.availableUpdates,
        )
    }

    val effectiveSortOption: ExtensionSortOption
        get() = parsedSearchQuery.sortDirective?.option ?: sortOption

    val effectiveSortAscending: Boolean
        get() = parsedSearchQuery.sortDirective?.ascending ?: sortAscending

    val isCustomSortActive: Boolean
        get() = effectiveSortOption != ExtensionSortOption.CustomOrder || !effectiveSortAscending

    val activeFilterAndSortCount: Int by derivedStateOf {
        parsedSearchQuery.filters.size + if (isCustomSortActive) 1 else 0
    }

    val availableTags: List<String> by derivedStateOf {
        val showAdult = extensionComponent.showAdultExtensions
        val hasAdultFilter = parsedSearchQuery.hasAdultContentFilter
        (extensionComponent.extensions.asSequence()
            .filter { it.adultContent.matchesExtensionSearchPool(showAdult, hasAdultFilter) }
            .flatMap { it.entry.tags.asSequence() } +
            extensionComponent.notInstalledExtensions.asSequence()
                .filter { it.adultContent.matchesExtensionSearchPool(showAdult, hasAdultFilter) }
                .flatMap { it.tags.asSequence() })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
            .toList()
    }

    val searchResults: List<ExtensionSearchResult> by derivedStateOf {
        val showAdult = extensionComponent.showAdultExtensions
        val hasAdultFilter = parsedSearchQuery.hasAdultContentFilter
        val visibleInstalled = extensionComponent.extensions.filter { ext ->
            ext.adultContent.matchesExtensionSearchPool(showAdult, hasAdultFilter)
        }
        val visibleNotInstalled = extensionComponent.notInstalledExtensions.filter { ext ->
            ext.adultContent.matchesExtensionSearchPool(showAdult, hasAdultFilter)
        }
        filterAndSortSearchResults(
            installed = visibleInstalled,
            notInstalled = visibleNotInstalled,
            query = parsedSearchQuery,
            context = filterContext,
            sortOption = sortOption,
            sortAscending = sortAscending,
        )
    }

    val visibleSearchHistory: List<String> by derivedStateOf {
        if (activeSearchQuery.isEmpty()) extensionComponent.extensionSearchHistory else emptyList()
    }

    fun setShowAdultExtensions(enabled: Boolean) {
        extensionComponent.updateShowAdultExtensions(enabled)
        if (!enabled) {
            val cleaned = removeAdultContentFiltersFromQuery(searchTextFieldState.text.toString())
            if (cleaned != searchTextFieldState.text.toString()) {
                searchTextFieldState.setTextAndPlaceCursorAtEnd(cleaned)
            }
        }
    }

    fun toggleFilter(spec: ExtensionFilterSpec) {
        val updated = toggleFilterSpecInQuery(searchTextFieldState.text.toString(), spec)
        searchTextFieldState.setTextAndPlaceCursorAtEnd(updated)
    }

    fun toggleTagFilter(tag: String) {
        val updated = toggleTagFilterInQuery(searchTextFieldState.text.toString(), tag)
        searchTextFieldState.setTextAndPlaceCursorAtEnd(updated)
    }

    fun removeFilter(filter: ParsedExtensionFilter) {
        val updated = removeParsedFilterFromQuery(searchTextFieldState.text.toString(), filter)
        searchTextFieldState.setTextAndPlaceCursorAtEnd(updated)
    }

    fun selectSort(option: ExtensionSortOption) {
        if (parsedSearchQuery.sortDirectives.isNotEmpty()) {
            val cleaned = removeSortDirectiveFromQuery(searchTextFieldState.text.toString())
            searchTextFieldState.setTextAndPlaceCursorAtEnd(cleaned)
        }
        if (sortOption == option && option != ExtensionSortOption.CustomOrder) {
            sortAscending = !sortAscending
        } else {
            sortOption = option
            sortAscending = option.defaultAscending
        }
    }

    fun toggleSortDirection() {
        val currentOption = effectiveSortOption
        val nextAscending = !effectiveSortAscending
        if (parsedSearchQuery.sortDirectives.isNotEmpty()) {
            val cleaned = removeSortDirectiveFromQuery(searchTextFieldState.text.toString())
            searchTextFieldState.setTextAndPlaceCursorAtEnd(cleaned)
        }
        sortOption = currentOption
        sortAscending = nextAscending
    }

    fun resetFiltersAndSort() {
        val cleaned = clearAllFiltersFromQuery(searchTextFieldState.text.toString())
        searchTextFieldState.setTextAndPlaceCursorAtEnd(cleaned)
        sortOption = ExtensionSortOption.CustomOrder
        sortAscending = ExtensionSortOption.CustomOrder.defaultAscending
    }

    fun refresh() {
        refreshJob?.cancel()
        manualRefreshing = true
        val launched = viewModelScope.launch {
            try {
                extensionComponent.refreshExtensionsAndUpdates()
            } finally {
                if (refreshJob === coroutineContext[Job]) {
                    refreshJob = null
                    manualRefreshing = false
                }
            }
        }
        refreshJob = launched
    }

    fun openExtension(
        extension: ManagedExtension,
        onOpened: () -> Unit,
        onError: (String) -> Unit,
    ) {
        if (!extension.isOpenableContent) return
        if (extension.id == extensionComponent.selectedContentExtension?.id) {
            onOpened()
            return
        }
        viewModelScope.launch {
            extensionComponent.selectContentExtension(extension.id)
                .onSuccess { onOpened() }
                .onFailure { onError(it.message ?: "Failed to open extension") }
        }
    }

    fun updatePackage(packageId: String, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            extensionComponent.updateExtensionPackage(packageId)
                .onFailure { onError(it.message ?: "Failed to update extension") }
        }
    }

    fun updateAll(onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            extensionComponent.updateAllExtensions()
                .onFailure { onError(it.message ?: "Failed to update extensions") }
        }
    }

    fun installAvailable(extension: AvailableExtension, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            extensionComponent.installAvailableExtension(extension)
                .onFailure { onError(it.message ?: "Failed to install ${extension.name}") }
        }
    }

    fun removeSavedStore(storeUrl: String) {
        viewModelScope.launch {
            extensionComponent.removeExtensionStore(storeUrl)
        }
    }
}

class ExtensionMenuViewModel(
    val extensionComponent: ExtensionComponent,
) : ViewModel() {

    fun selectExtension(extensionId: String) {
        if (extensionId == extensionComponent.selectedContentExtension?.id) return
        viewModelScope.launch { extensionComponent.selectContentExtension(extensionId) }
    }
}

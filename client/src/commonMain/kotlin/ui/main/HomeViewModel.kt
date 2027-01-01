package dev.brahmkshatriya.echo.app.ui.main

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
import dev.brahmkshatriya.echo.app.ui.UiSessionStore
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
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.Tab
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Shared ViewModel base for extension-scoped main feed tabs (Home and Library).
 */
internal abstract class ExtensionFeedScreenViewModel(
    private val extensionComponent: ExtensionComponent,
    private val uiSessionStore: UiSessionStore?,
    private val requiredCapability: Capability,
    private val invalidationScopes: Set<ExtensionEvent.FeedInvalidated.Scope>,
    private val cacheScope: FeedCacheScope,
    private val cacheFeedId: String,
    private val defaultButtons: FeedButtons = FeedButtons.None,
    private val tabsLoader: suspend EchoExtensionHandle.() -> List<Tab>,
    private val pageLoader: suspend EchoExtensionHandle.(tab: Tab?, cursor: String?) -> FeedPage<FeedItem>,
) : ViewModel() {
    val controller = FeedController(
        scope = viewModelScope,
        initialButtons = defaultButtons,
        onLoadError = { err, classified ->
            extensionComponent.recordReportedError(
                error = err,
                fallbackTitle = classified.title,
                header = "Feed Error",
                kind = CrashLogKind.FeedError,
                extensionId = boundExtensionId,
                details = classified.details,
                skipPassiveNetworkAndAuth = true,
            )
        },
    )
    private val selectedTabsByExtension = HashMap<String, String>()
    var boundExtensionId by mutableStateOf<String?>(null)
        private set

    val feedState: FeedUiState get() = controller.state

    init {
        observeSelectedExtension()
        observeFeedInvalidations()
        observeFeedControlsPersistence()
    }

    private fun observeFeedControlsPersistence() {
        val store = uiSessionStore ?: return
        viewModelScope.launch {
            snapshotFlow {
                val extId = boundExtensionId ?: return@snapshotFlow null
                if (controller.state.isInitialLoading && controller.state.rawItems.isEmpty()) return@snapshotFlow null
                extId to controller.exportControls()
            }
                .distinctUntilChanged()
                .collect { pair ->
                    if (pair != null) {
                        store.updateFeedControls("$cacheFeedId:${pair.first}", pair.second)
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

    private fun observeFeedInvalidations() {
        viewModelScope.launch {
            extensionComponent.feedSignals.collect(::handleFeedSignal)
        }
    }

    private fun handleFeedSignal(signal: ExtensionComponent.AccountFeedSignal) {
        if (signal.extensionId != boundExtensionId) return
        when (signal) {
            is ExtensionComponent.AccountFeedSignal.Switching -> controller.suspendForReload()
            is ExtensionComponent.AccountFeedSignal.Invalidated -> {
                val targetId = signal.feedId
                val matchesDisplayedMedia = signal.scope == ExtensionEvent.FeedInvalidated.Scope.MediaItem &&
                    (targetId == null || controller.containsMediaItem(targetId))
                val affectsFeed = signal.scope == ExtensionEvent.FeedInvalidated.Scope.All ||
                    signal.scope in invalidationScopes ||
                    matchesDisplayedMedia
                if (!affectsFeed) return
                val ext = boundExtensionId?.let(extensionComponent::get)
                controller.invalidate(cache = ext?.let(::cacheBinding))
            }
        }
    }

    private fun bindExtension(ext: ManagedExtension?) {
        boundExtensionId = ext?.id
        if (ext == null || requiredCapability !in ext.capabilities) {
            controller.clear()
            return
        }
        val savedControls = uiSessionStore?.feedControls("$cacheFeedId:${ext.id}")
        val preferredTab = selectedTabsByExtension[ext.id] ?: savedControls?.selectedTabId
        val handle = ext.handle
        if (handle == null) {
            controller.preloadFromCache(
                defaultButtons = defaultButtons,
                cache = cacheBinding(ext),
                preferredTabId = preferredTab,
                initialControls = savedControls,
            )
            return
        }
        controller.bind(
            dataSource = HandleFeedDataSource(
                handle = handle,
                defaultButtons = defaultButtons,
                tabsLoader = tabsLoader,
                pageLoader = pageLoader,
            ),
            preferredTabId = preferredTab,
            resetTransforms = true,
            cache = cacheBinding(ext),
            initialControls = savedControls,
        )
    }

    private fun cacheBinding(ext: ManagedExtension): FeedCacheBinding = FeedCacheBinding(
        repository = extensionComponent.database.feedCache,
        preferences = extensionComponent.database.feedPreferences,
        key = FeedCacheKey.of(
            extensionId = ext.id,
            accountId = ext.activeAccountId,
            scope = cacheScope,
            feedId = cacheFeedId,
        ),
    )

    fun selectTab(tab: Tab) {
        boundExtensionId?.let { selectedTabsByExtension[it] = tab.id }
        controller.selectTab(tab)
    }

    fun refresh() = controller.refresh()
    fun retry() = controller.retry()
    fun loadMore() = controller.loadMore()
    fun setSearchExpanded(expanded: Boolean) = controller.setSearchExpanded(expanded)
    fun setSearchQuery(query: String) = controller.setSearchQuery(query)
    fun submitSearch() = controller.submitSearch()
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

internal class HomeViewModel(
    extensionComponent: ExtensionComponent,
    uiSessionStore: UiSessionStore? = null,
) : ExtensionFeedScreenViewModel(
    extensionComponent = extensionComponent,
    uiSessionStore = uiSessionStore,
    requiredCapability = Capability.HomeFeed,
    invalidationScopes = setOf(ExtensionEvent.FeedInvalidated.Scope.Home),
    cacheScope = FeedCacheScope.Home,
    cacheFeedId = "home",
    tabsLoader = { homeTabs() },
    pageLoader = { tab, cursor -> homePage(tab = tab, cursor = cursor) },
)

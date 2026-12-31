package dev.brahmkshatriya.echo.app.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val MAX_SAVED_SCROLL_ENTRIES = 64
private const val MAX_SAVED_HEADER_ENTRIES = 64
private const val MAX_SAVED_FEED_CONTROL_ENTRIES = 48
private const val MAX_SAVED_SEARCH_ENTRIES = 24

private val UiSessionJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

@Serializable
data class SavedScrollPosition(
    val index: Int = 0,
    val offset: Int = 0,
)

@Serializable
data class SavedHeaderState(
    val collapseFraction: Float = 0f,
    val hideFraction: Float = 0f,
    val contentOffset: Float = 0f,
) {
    fun hasCollapseOrHide(): Boolean =
        collapseFraction > 0.005f || hideFraction > 0.005f || contentOffset < -0.5f
}

@Serializable
data class SavedSearchUiState(
    val submittedQuery: String = "",
    val draftQuery: String = "",
    val selectedTabId: String? = null,
    val draftSelectionStart: Int? = null,
    val draftSelectionEnd: Int? = null,
)

@Serializable
data class SavedExtensionsUiState(
    val searchQuery: String = "",
    val searchSelectionStart: Int? = null,
    val searchSelectionEnd: Int? = null,
    val selectedCategory: String? = null,
    val selectedNotInstalledCategory: String? = null,
    val sortOption: String? = null,
    val sortAscending: Boolean = true,
) {
    fun hasContent(): Boolean =
        searchQuery.isNotEmpty() ||
            selectedCategory != null ||
            selectedNotInstalledCategory != null ||
            sortOption != null ||
            !sortAscending
}

@Serializable
data class SavedSettingsUiState(
    val searchQuery: String = "",
    val searchSelectionStart: Int? = null,
    val searchSelectionEnd: Int? = null,
) {
    fun hasContent(): Boolean = searchQuery.isNotEmpty()
}

@Serializable
data class SavedFeedControls(
    val selectedTabId: String? = null,
    val searchQuery: String = "",
    val submittedSearchQuery: String = "",
    val isSearchExpanded: Boolean = false,
    val sortId: String? = null,
    val isReversed: Boolean = false,
    val selectedFilters: Map<String, List<String>> = emptyMap(),
    val excludedFilters: Map<String, List<String>> = emptyMap(),
) {
    fun hasContent(): Boolean =
        selectedTabId != null ||
            searchQuery.isNotEmpty() ||
            submittedSearchQuery.isNotEmpty() ||
            isSearchExpanded ||
            sortId != null ||
            isReversed ||
            selectedFilters.isNotEmpty() ||
            excludedFilters.isNotEmpty()
}

@Serializable
data class SavedPlayerPresentation(
    val desktopTab: String = "Queue",
    val desktopQueueEditing: Boolean = false,
    val backStackModes: List<String> = listOf("Cover"),
    val chromeCollapsedModes: Set<String> = emptySet(),
    val lyricsSources: Map<String, Int?> = emptyMap(),
)

@Serializable
data class UiSessionSnapshot(
    val backStackJson: String? = null,
    val playerExpanded: Boolean = false,
    val playerPresentation: SavedPlayerPresentation? = null,
    val scrollPositions: Map<String, SavedScrollPosition> = emptyMap(),
    val headerStates: Map<String, SavedHeaderState> = emptyMap(),
    val searchStates: Map<String, SavedSearchUiState> = emptyMap(),
    val feedControls: Map<String, SavedFeedControls> = emptyMap(),
    val extensionsUiState: SavedExtensionsUiState? = null,
    val settingsUiState: SavedSettingsUiState? = null,
)

/**
 * In-memory registry of serializable UI states (scroll positions, search queries, feed tabs and
 * filter/sort controls, player sheet presentation) that survives desktop UI process teardown when
 * hidden to tray via `echo-playerd`.
 */
class UiSessionStore(initialSnapshot: UiSessionSnapshot = UiSessionSnapshot()) {
    private val scrollPositions = LinkedHashMap<String, SavedScrollPosition>(initialSnapshot.scrollPositions)
    private val headerStates = LinkedHashMap<String, SavedHeaderState>(initialSnapshot.headerStates)
    private val searchStates = LinkedHashMap<String, SavedSearchUiState>(initialSnapshot.searchStates)
    private val feedControls = LinkedHashMap<String, SavedFeedControls>(initialSnapshot.feedControls)

    var playerPresentation: SavedPlayerPresentation? = initialSnapshot.playerPresentation
        private set
    var extensionsUiState: SavedExtensionsUiState? = initialSnapshot.extensionsUiState
        private set
    var settingsUiState: SavedSettingsUiState? = initialSnapshot.settingsUiState
        private set

    fun scrollPosition(key: String): SavedScrollPosition? = scrollPositions[key]

    fun updateScrollPosition(key: String, index: Int, offset: Int) {
        if (index <= 0 && offset <= 0) {
            scrollPositions.remove(key)
            return
        }
        scrollPositions.remove(key)
        scrollPositions[key] = SavedScrollPosition(index = index.coerceAtLeast(0), offset = offset.coerceAtLeast(0))
        trimMap(scrollPositions, MAX_SAVED_SCROLL_ENTRIES)
    }

    fun headerState(key: String): SavedHeaderState? = headerStates[key]

    fun updateHeaderState(key: String, state: SavedHeaderState) {
        if (!state.hasCollapseOrHide()) {
            headerStates.remove(key)
            return
        }
        headerStates.remove(key)
        headerStates[key] = state
        trimMap(headerStates, MAX_SAVED_HEADER_ENTRIES)
    }

    fun searchState(extensionId: String): SavedSearchUiState? = searchStates[extensionId]

    fun updateSearchState(extensionId: String, state: SavedSearchUiState) {
        if (state.submittedQuery.isEmpty() && state.draftQuery.isEmpty() && state.selectedTabId == null) {
            searchStates.remove(extensionId)
            return
        }
        searchStates.remove(extensionId)
        searchStates[extensionId] = state
        trimMap(searchStates, MAX_SAVED_SEARCH_ENTRIES)
    }

    fun feedControls(key: String): SavedFeedControls? = feedControls[key]

    fun updateFeedControls(key: String, controls: SavedFeedControls) {
        if (!controls.hasContent()) {
            feedControls.remove(key)
            return
        }
        feedControls.remove(key)
        feedControls[key] = controls
        trimMap(feedControls, MAX_SAVED_FEED_CONTROL_ENTRIES)
    }

    fun updatePlayerPresentation(state: SavedPlayerPresentation) {
        playerPresentation = state
    }

    fun updateExtensionsUiState(state: SavedExtensionsUiState) {
        extensionsUiState = state.takeIf { it.hasContent() }
    }

    fun updateSettingsUiState(state: SavedSettingsUiState) {
        settingsUiState = state.takeIf { it.hasContent() }
    }

    fun exportSnapshot(
        backStack: List<AppNavKey>,
        playerExpanded: Boolean,
    ): UiSessionSnapshot = UiSessionSnapshot(
        backStackJson = encodeAppBackStackJson(backStack),
        playerExpanded = playerExpanded,
        playerPresentation = playerPresentation,
        scrollPositions = scrollPositions.toMap(),
        headerStates = headerStates.toMap(),
        searchStates = searchStates.toMap(),
        feedControls = feedControls.toMap(),
        extensionsUiState = extensionsUiState,
        settingsUiState = settingsUiState,
    )

    fun encodeSnapshotJson(
        backStack: List<AppNavKey>,
        playerExpanded: Boolean,
    ): String? = runCatching {
        UiSessionJson.encodeToString(UiSessionSnapshot.serializer(), exportSnapshot(backStack, playerExpanded))
    }.getOrNull()

    private fun <K, V> trimMap(map: LinkedHashMap<K, V>, maxSize: Int) {
        while (map.size > maxSize) {
            val firstKey = map.keys.firstOrNull() ?: break
            map.remove(firstKey)
        }
    }

    companion object {
        fun decodeSnapshot(raw: String?): UiSessionSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                UiSessionJson.decodeFromString(UiSessionSnapshot.serializer(), raw)
            }.getOrNull()
        }

        fun fromJson(raw: String?): UiSessionStore =
            UiSessionStore(decodeSnapshot(raw) ?: UiSessionSnapshot())
    }
}

val LocalUiSessionStore = staticCompositionLocalOf<UiSessionStore?> { null }

internal fun TextFieldState.restoreTextAndSelection(
    value: String,
    selectionStart: Int?,
    selectionEnd: Int?,
) {
    if (value.isEmpty()) {
        if (text.isNotEmpty()) clearText()
        return
    }
    val maxIdx = value.length
    val start = (selectionStart ?: maxIdx).coerceIn(0, maxIdx)
    val end = (selectionEnd ?: start).coerceIn(0, maxIdx)
    edit {
        replace(0, length, value)
        selection = TextRange(start, end)
    }
}

/**
 * [rememberLazyListState] that restores its saved scroll position from [LocalUiSessionStore] once
 * [readyToRestore] is `true` and the list has items, preventing async cache hydration from
 * clamping the scroll position back to `0`.
 */
@Composable
internal fun rememberRestorableLazyListState(
    key: String,
    readyToRestore: Boolean = true,
): LazyListState {
    val store = LocalUiSessionStore.current
    val saved = remember(store, key) { store?.scrollPosition(key) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = saved?.index ?: 0,
        initialFirstVisibleItemScrollOffset = saved?.offset ?: 0,
    )
    var restored by remember(key, saved) {
        mutableStateOf(saved == null || (saved.index == 0 && saved.offset == 0))
    }

    LaunchedEffect(key, readyToRestore, listState, saved) {
        if (restored || !readyToRestore || saved == null) return@LaunchedEffect
        val itemCount = snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
        val clampedIndex = saved.index.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
        listState.scrollToItem(clampedIndex, saved.offset.coerceAtLeast(0))
        restored = true
    }

    LaunchedEffect(key, listState, store, restored) {
        if (store == null || !restored) return@LaunchedEffect
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            if (total <= 0) null
            else listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
            .distinctUntilChanged()
            .collect { position ->
                if (position != null) {
                    store.updateScrollPosition(key, position.first, position.second)
                }
            }
    }

    return listState
}

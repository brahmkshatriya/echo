package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarExpandedHeightWithSubtitle
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarTitleBottomPadding
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarControlSize
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.models.Capability
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_check_circle
import echo.client.generated.resources.ic_chevron_backward
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_history
import echo.client.generated.resources.ic_playlist_remove
import echo.client.generated.resources.ic_search_outline
import org.jetbrains.compose.resources.painterResource

object LyricsSelectorPlayerInfo : NavigationEventInfo()

object LyricsSelectorPageInfo : NavigationEventInfo()

private data class VisibleEmptySearchLyrics(
    val searchHistory: List<LyricsSearchHistoryItem>,
    val pastSelected: List<LyricsSelectionItem>,
    val trackItems: List<LyricsSelectionItem>,
) {
    val isEmpty: Boolean
        get() = searchHistory.isEmpty() && pastSelected.isEmpty() && trackItems.isEmpty()

    val hasLyricsResults: Boolean
        get() = pastSelected.isNotEmpty() || trackItems.isNotEmpty()
}

private fun resolveVisibleEmptySearchLyrics(
    items: List<LyricsSelectionItem>,
    pastSelectedItems: List<LyricsSelectionItem>,
    searchHistory: List<LyricsSearchHistoryItem>,
    selectedExtensionId: String?,
): VisibleEmptySearchLyrics {
    val matchesExt: (LyricsSelectionItem) -> Boolean = { item ->
        selectedExtensionId == null || item.lyricsExtensionId == selectedExtensionId
    }
    val visibleHistory = searchHistory.filter { entry ->
        selectedExtensionId == null || entry.extensionId == null || entry.extensionId == selectedExtensionId
    }
    val seenKeys = LinkedHashSet<String>()
    val visiblePastSelected = pastSelectedItems.filter { item ->
        matchesExt(item) && seenKeys.add(item.selectionKey)
    }
    val visibleTrackItems = items.filter { item ->
        matchesExt(item) && seenKeys.add(item.selectionKey)
    }
    return VisibleEmptySearchLyrics(
        searchHistory = visibleHistory,
        pastSelected = visiblePastSelected,
        trackItems = visibleTrackItems,
    )
}

private fun resolveVisibleSearchLyrics(
    items: List<LyricsSelectionItem>,
    pastSelectedItems: List<LyricsSelectionItem>,
    searchItems: List<LyricsSelectionItem>?,
    appliedQuery: String,
    selectedExtensionId: String?,
    hasRemoteSearch: Boolean,
): List<LyricsSelectionItem> {
    val matchesExt: (LyricsSelectionItem) -> Boolean = { item ->
        selectedExtensionId == null || item.lyricsExtensionId == selectedExtensionId
    }
    if (searchItems != null) {
        val seen = LinkedHashSet<String>()
        return searchItems.filter { item -> matchesExt(item) && seen.add(item.selectionKey) }
    }
    if (hasRemoteSearch) {
        return emptyList()
    }
    val needle = appliedQuery.trim()
    val seen = LinkedHashSet<String>()
    return (pastSelectedItems + items).filter { item ->
        matchesExt(item) && seen.add(item.selectionKey) && (
            item.title.contains(needle, ignoreCase = true) ||
                item.subtitle.contains(needle, ignoreCase = true) ||
                item.source?.contains(needle, ignoreCase = true) == true
            )
    }
}

val LyricsPosition.textAlign: TextAlign
    get() =
        when (this) {
            LyricsPosition.Start -> TextAlign.Start
            LyricsPosition.End -> TextAlign.End
        }

@Composable
fun LyricsSelectionPillContent(
    modifier: Modifier = Modifier,
    selectedLyrics: LyricsSelectionItem?,
    chromeCollapsed: Boolean = false,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (selectedLyrics != null) {
            Crossfade(
                targetState = if (chromeCollapsed) "Lyrics By" else "Selected Lyrics",
                modifier = Modifier.fillMaxWidth(),
                animationSpec = motionScheme.fastEffectsSpec(),
                label = "Lyrics pill label",
            ) { label ->
                Text(
                    text = label,
                    modifier = Modifier.fillMaxWidth(),
                    style = typography.labelSmall,
                    color = playerItemContentColor.copy(0.66f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = selectedLyrics.attribution,
                style = typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else Text(text = "Choose Lyrics", style = typography.labelLarge)
    }
}

@Composable
fun LyricsSelectionPage(
    selectedLyrics: LyricsSelectionItem?,
    items: List<LyricsSelectionItem>,
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    topPadding: Dp,
    offsetMs: Long = 0L,
    onPlayPause: () -> Unit = {},
    onOffsetPreview: (Long) -> Unit = {},
    onOffsetCommit: (Long) -> Unit = {},
    interactive: Boolean = true,
    pastSelectedItems: List<LyricsSelectionItem> = emptyList(),
    searchHistory: List<LyricsSearchHistoryItem> = emptyList(),
    searchItems: List<LyricsSelectionItem>? = null,
    isLoadingInitial: Boolean = false,
    loadError: String? = null,
    isSearching: Boolean = false,
    onRemoteSearch: ((query: String, extensionId: String?) -> Unit)? = null,
    onClearRemoteSearch: (() -> Unit)? = null,
    onDeleteSearchHistory: ((LyricsSearchHistoryItem) -> Unit)? = null,
    onDeletePastSelected: ((LyricsSelectionItem) -> Unit)? = null,
    onSelectorClosed: (() -> Unit)? = null,
    onSelect: (item: LyricsSelectionItem, fromManualSearch: Boolean) -> Unit,
    onClearSelection: () -> Unit,
    onBack: () -> Unit,
) {
    val extensionComponent = LocalExtensionComponent.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val latestOnSelectorClosed by rememberUpdatedState(onSelectorClosed)
    DisposableEffect(Unit) {
        onDispose {
            latestOnSelectorClosed?.invoke()
        }
    }

    val allLyricsExtensions = remember(extensionComponent.lyricsExtensions, extensionComponent.showAdultExtensions) {
        extensionComponent.lyricsExtensions.filter { ext ->
            extensionComponent.showAdultExtensions || ext.adultContent != EchoAdultContent.Yes
        }
    }
    val searchableLyricsExtensions = remember(allLyricsExtensions) {
        allLyricsExtensions.filter { Capability.LyricsSearch in it.capabilities }
    }
    var selectedExtensionId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(searchableLyricsExtensions, selectedExtensionId) {
        if (selectedExtensionId != null && searchableLyricsExtensions.none { it.id == selectedExtensionId }) {
            selectedExtensionId = null
        }
    }
    val selectedExtension = remember(searchableLyricsExtensions, selectedExtensionId) {
        selectedExtensionId?.let { id -> searchableLyricsExtensions.firstOrNull { it.id == id } }
    }

    val queryState = rememberTextFieldState()
    var appliedQuery by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val extensionMenuExpanded = remember { mutableStateOf(false) }
    val extensionMenuBackProgress = rememberLyricsExtensionMenuBackProgress(extensionMenuExpanded)

    LaunchedEffect(interactive, searchExpanded) {
        if (!interactive || searchExpanded) {
            extensionMenuExpanded.value = false
        }
    }

    val emptySearchSections = remember(items, pastSelectedItems, searchHistory, selectedExtensionId) {
        resolveVisibleEmptySearchLyrics(items, pastSelectedItems, searchHistory, selectedExtensionId)
    }
    val visibleSearchResults = remember(
        items,
        pastSelectedItems,
        searchItems,
        appliedQuery,
        selectedExtensionId,
        onRemoteSearch,
    ) {
        if (appliedQuery.isEmpty()) {
            emptyList()
        } else {
            resolveVisibleSearchLyrics(
                items = items,
                pastSelectedItems = pastSelectedItems,
                searchItems = searchItems,
                appliedQuery = appliedQuery,
                selectedExtensionId = selectedExtensionId,
                hasRemoteSearch = onRemoteSearch != null,
            )
        }
    }
    val pastSelectedKeys = remember(pastSelectedItems) {
        pastSelectedItems.mapTo(HashSet()) { it.selectionKey }
    }
    val resultsListState = rememberLazyListState()
    LaunchedEffect(appliedQuery) {
        resultsListState.scrollToItem(0)
    }
    val compactWindow = isCompactListWindow()
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = resultsListState,
        hideWhenCompact = compactWindow,
        reverseLayout = true,
    )

    val handleSelectExtension: (String?) -> Unit = { nextExtensionId ->
        selectedExtensionId = nextExtensionId
        if (appliedQuery.isNotEmpty()) {
            onRemoteSearch?.invoke(appliedQuery, nextExtensionId)
        } else if (nextExtensionId != null && items.none { it.lyricsExtensionId == nextExtensionId }) {
            onRemoteSearch?.invoke("", nextExtensionId)
        }
    }

    val handleHistoryQueryClick: (LyricsSearchHistoryItem) -> Unit = { entry ->
        val targetExtensionId = selectedExtensionId
            ?: entry.extensionId?.takeIf { id -> searchableLyricsExtensions.any { it.id == id } }
        selectedExtensionId = targetExtensionId
        queryState.setTextAndPlaceCursorAtEnd(entry.query)
        appliedQuery = entry.query
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        searchExpanded = false
        onRemoteSearch?.invoke(entry.query, targetExtensionId)
    }

    Box(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .topBarWheelScroll(scrollBehavior, expandOnly = true),
            containerColor = Color.Transparent,
            contentColor = colorScheme.onSurface,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                LyricsSelectorTopBar(
                    selectedLyrics = selectedLyrics,
                    offsetMs = offsetMs,
                    timelineState = timelineState,
                    isPlaying = isPlaying,
                    topPadding = topPadding,
                    compactWindow = compactWindow,
                    scrollBehavior = scrollBehavior,
                    isContentScrolling = { resultsListState.isScrollInProgress },
                    interactive = interactive,
                    menuExpanded = extensionMenuExpanded.value,
                    onPlayPause = onPlayPause,
                    onOffsetPreview = onOffsetPreview,
                    onOffsetCommit = onOffsetCommit,
                    onClearSelection = onClearSelection,
                )
            },
            bottomBar = {
                val showLoading = isSearching ||
                    (isLoadingInitial && appliedQuery.isEmpty() && emptySearchSections.isEmpty)
                LyricsSelectorBottomBar(
                    isSearching = showLoading,
                    queryState = queryState,
                    selectedExtension = selectedExtension,
                    searchExpanded = searchExpanded,
                    onSearchExpandedChange = { searchExpanded = it },
                    onClear = {
                        queryState.clearText()
                        appliedQuery = ""
                        onClearRemoteSearch?.invoke()
                    },
                    onSearch = {
                        val query = queryState.text.toString().trim()
                        appliedQuery = query
                        onRemoteSearch?.invoke(query, selectedExtensionId)
                    },
                    onBack = onBack,
                    interactive = interactive && !extensionMenuExpanded.value,
                )
            },
        ) { contentPadding ->
            LyricsResultsList(
                emptySearchSections = emptySearchSections,
                searchResults = visibleSearchResults,
                pastSelectedKeys = pastSelectedKeys,
                selectedLyrics = selectedLyrics,
                selectedExtension = selectedExtension,
                appliedQuery = appliedQuery,
                isSearching = isSearching || (isLoadingInitial && appliedQuery.isEmpty()),
                loadError = loadError,
                hasLyricsExtensions = allLyricsExtensions.isNotEmpty(),
                hasSearchableLyricsExtensions = searchableLyricsExtensions.isNotEmpty(),
                resolveExtension = { extId ->
                    extId.takeIf { it.isNotEmpty() }?.let(extensionComponent::get)
                },
                listState = resultsListState,
                contentPadding = contentPadding,
                interactive = interactive && !extensionMenuExpanded.value,
                onHistoryQueryClick = handleHistoryQueryClick,
                onDeleteSearchHistory = onDeleteSearchHistory,
                onDeletePastSelected = onDeletePastSelected,
                onItemClick = { item ->
                    if (item.selectionKey == selectedLyrics?.selectionKey) {
                        onBack()
                    } else {
                        onSelect(item, appliedQuery.isNotEmpty())
                    }
                },
            )
        }

        LyricsExtensionPickerScrim(
            visible = extensionMenuExpanded.value,
            backProgress = extensionMenuBackProgress,
            onDismiss = { extensionMenuExpanded.value = false },
        )

        LyricsExtensionFabMenu(
            visible = !searchExpanded,
            expanded = extensionMenuExpanded.value,
            onExpandedChange = { extensionMenuExpanded.value = it },
            backProgress = extensionMenuBackProgress,
            extensions = searchableLyricsExtensions,
            selectedExtensionId = selectedExtensionId,
            interactive = interactive,
            onSelectExtension = handleSelectExtension,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
}

@Composable
private fun LyricsSelectorTopBar(
    selectedLyrics: LyricsSelectionItem?,
    offsetMs: Long,
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    topPadding: Dp,
    compactWindow: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    isContentScrolling: () -> Boolean,
    interactive: Boolean,
    menuExpanded: Boolean,
    onPlayPause: () -> Unit,
    onOffsetPreview: (Long) -> Unit,
    onOffsetCommit: (Long) -> Unit,
    onClearSelection: () -> Unit,
) {
    Column {
        ScaledTopAppBar(
            modifier = Modifier.padding(top = topPadding),
            title = selectedLyrics?.title ?: "Choose Lyrics",
            subtitle = selectedLyrics?.displaySubtitle ?: "Search or select a lyrics source",
            actions = {
                IconButton(
                    onClick = onClearSelection,
                    enabled = interactive && selectedLyrics != null,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_playlist_remove),
                        contentDescription = "Deselect lyrics",
                    )
                }
            },
            expandedHeight = EchoTopBarExpandedHeightWithSubtitle,
            titleBottomPadding = EchoTopBarTitleBottomPadding,
            hideOnScroll = compactWindow,
            windowInsets = WindowInsets(0.dp),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
            ),
            scrollBehavior = scrollBehavior,
            isContentScrolling = isContentScrolling,
        )
        LyricsSyncDeck(
            selectedLyrics = selectedLyrics,
            offsetMs = offsetMs,
            timelineState = timelineState,
            isPlaying = isPlaying,
            active = interactive && !menuExpanded,
            onPlayPause = onPlayPause,
            onOffsetPreview = onOffsetPreview,
            onOffsetCommit = onOffsetCommit,
            modifier = Modifier
                .layout { measurable, constraints ->
                    val topGapPx = (8.dp * scrollBehavior.hiddenFraction).roundToPx().coerceAtLeast(0)
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height + topGapPx) {
                        placeable.placeRelative(0, topGapPx)
                    }
                }
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        )
    }
}

@Composable
private fun LyricsSelectorBottomBar(
    isSearching: Boolean,
    queryState: TextFieldState,
    selectedExtension: ManagedExtension?,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onClear: () -> Unit,
    onSearch: () -> Unit,
    onBack: () -> Unit,
    interactive: Boolean,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        LyricsSearchLoadingIndicator(visible = isSearching)
        LyricsSelectionSearchBar(
            queryState = queryState,
            selectedExtension = selectedExtension,
            searchExpanded = searchExpanded,
            onSearchExpandedChange = onSearchExpandedChange,
            onClear = onClear,
            onSearch = onSearch,
            onBack = onBack,
            interactive = interactive,
        )
    }
}

@Composable
private fun LyricsSearchLoadingIndicator(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(motionScheme.fastEffectsSpec()) + expandVertically(expandFrom = Alignment.Bottom),
        exit = fadeOut(motionScheme.fastEffectsSpec()) + shrinkVertically(shrinkTowards = Alignment.Bottom),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            LoadingIndicator(
                modifier = Modifier.size(48.dp),
                color = playerItemContentColor,
            )
        }
    }
}

private data class LyricsResultCardColors(
    val default: CardColors,
    val selected: CardColors,
    val pastSelected: CardColors,
    val history: CardColors,
)

@Composable
private fun LyricsResultsList(
    emptySearchSections: VisibleEmptySearchLyrics,
    searchResults: List<LyricsSelectionItem>,
    pastSelectedKeys: Set<String>,
    selectedLyrics: LyricsSelectionItem?,
    selectedExtension: ManagedExtension?,
    appliedQuery: String,
    isSearching: Boolean,
    loadError: String?,
    hasLyricsExtensions: Boolean,
    hasSearchableLyricsExtensions: Boolean,
    resolveExtension: (String) -> ManagedExtension?,
    listState: LazyListState,
    contentPadding: PaddingValues,
    interactive: Boolean,
    onHistoryQueryClick: (LyricsSearchHistoryItem) -> Unit,
    onDeleteSearchHistory: ((LyricsSearchHistoryItem) -> Unit)?,
    onDeletePastSelected: ((LyricsSelectionItem) -> Unit)?,
    onItemClick: (LyricsSelectionItem) -> Unit,
) {
    val cardPalette = LyricsResultCardColors(
        default = CardDefaults.cardColors(containerColor = colorScheme.surface),
        selected = CardDefaults.cardColors(
            containerColor = colorScheme.secondaryContainer,
            contentColor = colorScheme.onSecondaryContainer,
        ),
        pastSelected = CardDefaults.cardColors(
            containerColor = lerp(
                colorScheme.surfaceContainerHigh,
                colorScheme.secondaryContainer,
                0.42f,
            ),
            contentColor = colorScheme.onSurface,
        ),
        history = CardDefaults.cardColors(
            containerColor = colorScheme.surfaceContainerHigh,
            contentColor = colorScheme.onSurface,
        ),
    )

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 8.dp),
        reverseLayout = true,
        userScrollEnabled = interactive,
        verticalArrangement = Arrangement.Bottom,
    ) {
        if (appliedQuery.isNotEmpty()) {
            lyricsSearchResultsItems(
                listState = listState,
                searchResults = searchResults,
                pastSelectedKeys = pastSelectedKeys,
                selectedLyrics = selectedLyrics,
                selectedExtension = selectedExtension,
                appliedQuery = appliedQuery,
                isSearching = isSearching,
                hasLyricsExtensions = hasLyricsExtensions,
                hasSearchableLyricsExtensions = hasSearchableLyricsExtensions,
                cardPalette = cardPalette,
                resolveExtension = resolveExtension,
                interactive = interactive,
                onItemClick = onItemClick,
            )
        } else {
            lyricsEmptySearchItems(
                listState = listState,
                sections = emptySearchSections,
                selectedLyrics = selectedLyrics,
                selectedExtension = selectedExtension,
                isSearching = isSearching,
                loadError = loadError,
                hasLyricsExtensions = hasLyricsExtensions,
                hasSearchableLyricsExtensions = hasSearchableLyricsExtensions,
                cardPalette = cardPalette,
                resolveExtension = resolveExtension,
                interactive = interactive,
                onHistoryQueryClick = onHistoryQueryClick,
                onDeleteSearchHistory = onDeleteSearchHistory,
                onDeletePastSelected = onDeletePastSelected,
                onItemClick = onItemClick,
            )
        }
    }
}

private fun LazyListScope.lyricsSearchResultsItems(
    listState: LazyListState,
    searchResults: List<LyricsSelectionItem>,
    pastSelectedKeys: Set<String>,
    selectedLyrics: LyricsSelectionItem?,
    selectedExtension: ManagedExtension?,
    appliedQuery: String,
    isSearching: Boolean,
    hasLyricsExtensions: Boolean,
    hasSearchableLyricsExtensions: Boolean,
    cardPalette: LyricsResultCardColors,
    resolveExtension: (String) -> ManagedExtension?,
    interactive: Boolean,
    onItemClick: (LyricsSelectionItem) -> Unit,
) {
    materialGroup(lazyListState = listState, gap = 3.dp, reverseLayout = true) {
        searchResults.forEach { item ->
            val isSelected = item.selectionKey == selectedLyrics?.selectionKey
            val isPast = item.selectionKey in pastSelectedKeys
            val cardColors = when {
                isSelected -> cardPalette.selected
                isPast -> cardPalette.pastSelected
                else -> cardPalette.default
            }
            card(
                key = "lyrics-search:${item.selectionKey}",
                contentType = if (isPast) "lyrics-past-selection" else "lyrics-selection",
                colors = cardColors,
            ) {
                LyricsSelectionRow(
                    item = item,
                    extension = resolveExtension(item.lyricsExtensionId),
                    selected = isSelected,
                    isPastSelected = isPast,
                    cardContainerColor = cardColors.containerColor,
                    enabled = interactive,
                    onClick = { onItemClick(item) },
                )
            }
        }
    }
    if (searchResults.isEmpty() && !isSearching) {
        item(key = "lyrics-empty-state") {
            LyricsResultsEmptyState(
                appliedQuery = appliedQuery,
                selectedExtension = selectedExtension,
                loadError = null,
                hasLyricsExtensions = hasLyricsExtensions,
                hasSearchableLyricsExtensions = hasSearchableLyricsExtensions,
            )
        }
    }
}

private fun LazyListScope.lyricsEmptySearchItems(
    listState: LazyListState,
    sections: VisibleEmptySearchLyrics,
    selectedLyrics: LyricsSelectionItem?,
    selectedExtension: ManagedExtension?,
    isSearching: Boolean,
    loadError: String?,
    hasLyricsExtensions: Boolean,
    hasSearchableLyricsExtensions: Boolean,
    cardPalette: LyricsResultCardColors,
    resolveExtension: (String) -> ManagedExtension?,
    interactive: Boolean,
    onHistoryQueryClick: (LyricsSearchHistoryItem) -> Unit,
    onDeleteSearchHistory: ((LyricsSearchHistoryItem) -> Unit)?,
    onDeletePastSelected: ((LyricsSelectionItem) -> Unit)?,
    onItemClick: (LyricsSelectionItem) -> Unit,
) {
    val hasHistory = sections.searchHistory.isNotEmpty() || sections.pastSelected.isNotEmpty()
    val historyGroupKeys = buildHistoryGroupKeys(sections, hasHistory)

    if (hasHistory) {
        lyricsHistoryGroup(
            listState = listState,
            sections = sections,
            selectedLyrics = selectedLyrics,
            cardPalette = cardPalette,
            resolveExtension = resolveExtension,
            interactive = interactive,
            onHistoryQueryClick = onHistoryQueryClick,
            onDeleteSearchHistory = onDeleteSearchHistory,
            onDeletePastSelected = onDeletePastSelected,
            onItemClick = onItemClick,
        )
    }

    if (hasHistory && sections.trackItems.isNotEmpty()) {
        item(key = "lyrics-history-spacer", contentType = "spacer") {
            Spacer(Modifier.height(10.dp))
        }
    }

    if (sections.trackItems.isNotEmpty()) {
        materialGroup(
            lazyListState = listState,
            gap = 3.dp,
            reverseLayout = true,
            ignoredStickyHeaderKeys = historyGroupKeys,
        ) {
            sections.trackItems.forEach { item ->
                val isSelected = item.selectionKey == selectedLyrics?.selectionKey
                val cardColors = if (isSelected) cardPalette.selected else cardPalette.default
                card(
                    key = "lyrics-track:${item.selectionKey}",
                    contentType = "lyrics-selection",
                    colors = cardColors,
                ) {
                    LyricsSelectionRow(
                        item = item,
                        extension = resolveExtension(item.lyricsExtensionId),
                        selected = isSelected,
                        isPastSelected = false,
                        cardContainerColor = cardColors.containerColor,
                        enabled = interactive,
                        onClick = { onItemClick(item) },
                    )
                }
            }
        }
    }

    if (!sections.hasLyricsResults && !isSearching) {
        item(key = "lyrics-empty-state") {
            LyricsResultsEmptyState(
                appliedQuery = "",
                selectedExtension = selectedExtension,
                loadError = loadError,
                hasLyricsExtensions = hasLyricsExtensions,
                hasSearchableLyricsExtensions = hasSearchableLyricsExtensions,
            )
        }
    }
}

private fun buildHistoryGroupKeys(
    sections: VisibleEmptySearchLyrics,
    hasHistory: Boolean,
): Set<Any> {
    if (!hasHistory) return emptySet()
    return buildSet {
        sections.searchHistory.forEach { entry ->
            add("lyrics-history-query:${entry.query.lowercase()}")
        }
        sections.pastSelected.forEach { item ->
            add("lyrics-past:${item.selectionKey}")
        }
        add("lyrics-history-spacer")
    }
}

private fun LazyListScope.lyricsHistoryGroup(
    listState: LazyListState,
    sections: VisibleEmptySearchLyrics,
    selectedLyrics: LyricsSelectionItem?,
    cardPalette: LyricsResultCardColors,
    resolveExtension: (String) -> ManagedExtension?,
    interactive: Boolean,
    onHistoryQueryClick: (LyricsSearchHistoryItem) -> Unit,
    onDeleteSearchHistory: ((LyricsSearchHistoryItem) -> Unit)?,
    onDeletePastSelected: ((LyricsSelectionItem) -> Unit)?,
    onItemClick: (LyricsSelectionItem) -> Unit,
) {
    materialGroup(lazyListState = listState, gap = 3.dp, reverseLayout = true) {
        sections.searchHistory.forEach { entry ->
            card(
                key = "lyrics-history-query:${entry.query.lowercase()}",
                contentType = "lyrics-history-query",
                colors = cardPalette.history,
            ) {
                LyricsSearchHistoryRow(
                    entry = entry,
                    extension = entry.extensionId?.let(resolveExtension),
                    enabled = interactive,
                    onClick = { onHistoryQueryClick(entry) },
                    onDelete = onDeleteSearchHistory?.let { cb -> { cb(entry) } },
                )
            }
        }
        sections.pastSelected.forEach { item ->
            val isSelected = item.selectionKey == selectedLyrics?.selectionKey
            val cardColors = if (isSelected) cardPalette.selected else cardPalette.pastSelected
            val removeAction = if (!isSelected) {
                onDeletePastSelected?.let { cb -> { cb(item) } }
            } else {
                null
            }
            card(
                key = "lyrics-past:${item.selectionKey}",
                contentType = "lyrics-past-selection",
                colors = cardColors,
            ) {
                LyricsSelectionRow(
                    item = item,
                    extension = resolveExtension(item.lyricsExtensionId),
                    selected = isSelected,
                    isPastSelected = true,
                    cardContainerColor = cardColors.containerColor,
                    enabled = interactive,
                    onClick = { onItemClick(item) },
                    onRemovePastSelected = removeAction,
                )
            }
        }
    }
}

@Composable
private fun LyricsResultsEmptyState(
    appliedQuery: String,
    selectedExtension: ManagedExtension?,
    loadError: String?,
    hasLyricsExtensions: Boolean,
    hasSearchableLyricsExtensions: Boolean,
) {
    val errorText = loadError?.takeIf { appliedQuery.isEmpty() && it.isNotBlank() }
    val emptyText = when {
        errorText != null -> errorText
        appliedQuery.isNotEmpty() && !hasSearchableLyricsExtensions -> "No lyrics search extensions installed"
        !hasLyricsExtensions -> "No lyrics extensions installed"
        appliedQuery.isNotEmpty() && selectedExtension != null ->
            "No lyrics in ${selectedExtension.name} for \"$appliedQuery\""
        appliedQuery.isNotEmpty() -> "No lyrics found for \"$appliedQuery\""
        selectedExtension != null -> "No lyrics for this song in ${selectedExtension.name}"
        else -> "No lyrics found for this song"
    }
    Text(
        text = emptyText,
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        style = typography.bodyLarge,
        color = if (errorText != null) colorScheme.error else colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun LyricsSearchHistoryRow(
    entry: LyricsSearchHistoryItem,
    extension: ManagedExtension?,
    enabled: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val extLabel = extension?.name ?: entry.extensionName
    val subtitle = if (!extLabel.isNullOrBlank()) {
        "Search history • $extLabel"
    } else {
        "Search history"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                start = 14.dp,
                end = if (onDelete != null) 6.dp else 14.dp,
                top = 12.dp,
                bottom = 12.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(36.dp),
            shape = CircleShape,
            color = colorScheme.surfaceContainerHighest,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(Res.drawable.ic_history),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = colorScheme.onSurfaceVariant,
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = entry.query,
                style = typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (onDelete != null) {
            IconButton(
                onClick = onDelete,
                enabled = enabled,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close_small),
                    contentDescription = "Delete search \"${entry.query}\"",
                    modifier = Modifier.size(18.dp),
                    tint = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LyricsSelectionRow(
    item: LyricsSelectionItem,
    extension: ManagedExtension?,
    selected: Boolean,
    isPastSelected: Boolean,
    cardContainerColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    onRemovePastSelected: (() -> Unit)? = null,
) {
    val titleColor = if (selected) colorScheme.onSecondaryContainer else colorScheme.onSurface
    val subtitleColor = if (selected) {
        colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
    } else {
        colorScheme.onSurfaceVariant
    }
    val pastAccentColor = if (selected) colorScheme.onSecondaryContainer else colorScheme.primary
    val showRemoveAction = !selected && onRemovePastSelected != null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                start = 14.dp,
                end = if (showRemoveAction) 6.dp else 14.dp,
                top = 12.dp,
                bottom = 12.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LyricsResultExtensionBadge(
            extension = extension,
            isPastSelected = isPastSelected,
            selected = selected,
            badgeBorderColor = cardContainerColor,
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.title,
                style = typography.titleMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitleText = item.displaySubtitle
            if (isPastSelected) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Previously selected",
                        style = typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = pastAccentColor,
                        maxLines = 1,
                    )
                    if (subtitleText.isNotBlank()) {
                        Text(
                            text = "• $subtitleText",
                            style = typography.bodySmall,
                            color = subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            } else if (subtitleText.isNotBlank()) {
                Text(
                    text = subtitleText,
                    style = typography.bodySmall,
                    color = subtitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (selected) {
            Icon(
                painter = painterResource(Res.drawable.ic_check_circle),
                contentDescription = "Selected lyrics",
                modifier = Modifier.size(22.dp),
                tint = colorScheme.primary,
            )
        } else if (onRemovePastSelected != null) {
            IconButton(
                onClick = onRemovePastSelected,
                enabled = enabled,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close_small),
                    contentDescription = "Remove from past selected lyrics",
                    modifier = Modifier.size(18.dp),
                    tint = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LyricsResultExtensionBadge(
    extension: ManagedExtension?,
    isPastSelected: Boolean = false,
    selected: Boolean = false,
    badgeBorderColor: Color = colorScheme.surface,
) {
    Box(modifier = Modifier.size(36.dp)) {
        if (extension != null) {
            ExtensionIcon(
                extension = extension,
                modifier = Modifier.size(36.dp).clip(CircleShape),
                fallbackIconSize = 20.dp,
            )
        } else {
            Surface(
                modifier = Modifier.size(36.dp),
                shape = CircleShape,
                color = colorScheme.surfaceContainerHigh,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_extension),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (isPastSelected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(badgeBorderColor)
                    .padding(1.5.dp)
                    .clip(CircleShape)
                    .background(if (selected) colorScheme.primary else colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_history),
                    contentDescription = null,
                    modifier = Modifier.size(10.dp),
                    tint = if (selected) colorScheme.onPrimary else colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun LyricsSelectionSearchBar(
    modifier: Modifier = Modifier,
    queryState: TextFieldState,
    selectedExtension: ManagedExtension?,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onClear: () -> Unit,
    onSearch: () -> Unit,
    onBack: () -> Unit,
    interactive: Boolean,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    var fieldFocused by remember { mutableStateOf(false) }
    val placeholderText = remember(selectedExtension?.name) {
        selectedExtension?.let { "Search in ${it.name}" } ?: "Search lyrics everywhere"
    }
    val widthMotion = motionScheme.fastSpatialSpec<IntSize>()
    val fadeMotion = motionScheme.fastEffectsSpec<Float>()

    fun closeSearch() {
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        onSearchExpandedChange(false)
    }

    fun submitSearch() {
        onSearch()
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        onSearchExpandedChange(false)
    }

    LaunchedEffect(interactive) {
        if (!interactive) {
            keyboardController?.hide()
            focusManager.clearFocus(force = true)
            onSearchExpandedChange(false)
        }
    }

    LaunchedEffect(fieldFocused, interactive) {
        if (!fieldFocused || !interactive) return@LaunchedEffect
        var imeWasVisible = false
        snapshotFlow { imeInsets.getBottom(density) > 0 }
            .collect { visible ->
                if (visible) {
                    imeWasVisible = true
                    onSearchExpandedChange(true)
                } else if (imeWasVisible) {
                    focusManager.clearFocus(force = true)
                    onSearchExpandedChange(false)
                }
            }
    }

    Row(
        modifier = modifier.fillMaxWidth().padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = !searchExpanded,
            enter = fadeIn(animationSpec = fadeMotion) +
                expandHorizontally(animationSpec = widthMotion, expandFrom = Alignment.Start),
            exit = fadeOut(animationSpec = fadeMotion) +
                shrinkHorizontally(animationSpec = widthMotion, shrinkTowards = Alignment.Start),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val backInteractionSource = remember { MutableInteractionSource() }
                TransparentIconButton(
                    onClick = onBack,
                    enabled = interactive,
                    shape = animatedPolygonIconShape(
                        shape = MaterialShapes.Circle,
                        pressedShape = MaterialShapes.Square,
                        interactionSource = backInteractionSource,
                    ),
                    interactionSource = backInteractionSource,
                    contentColor = playerItemContentColor,
                    pressedContainerColor = colorScheme.secondary,
                    pressedContentColor = colorScheme.onSecondary,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_back),
                        contentDescription = "Close lyrics selector",
                    )
                }
                Spacer(Modifier.size(4.dp))
            }
        }

        Row(
            modifier = Modifier
                .height(playerBottomBarControlSize)
                .weight(1f)
                .clip(RoundedCornerShape(playerBottomBarControlSize / 2))
                .background(colorScheme.onSurface.copy(alpha = 0.08f))
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = searchExpanded,
                enter = fadeIn(animationSpec = fadeMotion) +
                    expandHorizontally(animationSpec = widthMotion, expandFrom = Alignment.Start),
                exit = fadeOut(animationSpec = fadeMotion) +
                    shrinkHorizontally(animationSpec = widthMotion, shrinkTowards = Alignment.Start),
            ) {
                IconButton(
                    onClick = ::closeSearch,
                    enabled = interactive,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_chevron_backward),
                        contentDescription = "Exit search",
                    )
                }
            }

            LyricsSearchInputBox(
                queryState = queryState,
                placeholderText = placeholderText,
                searchExpanded = searchExpanded,
                interactive = interactive,
                onFocusChanged = { focused ->
                    fieldFocused = focused
                    onSearchExpandedChange(focused)
                },
                onCloseSearch = ::closeSearch,
                onSubmitSearch = ::submitSearch,
                modifier = Modifier
                    .weight(1f)
                    .padding(
                        start = if (searchExpanded) 4.dp else 12.dp,
                        end = 4.dp,
                        top = 4.dp,
                        bottom = 4.dp,
                    ),
            )

            if (queryState.text.isNotEmpty()) {
                IconButton(
                    onClick = onClear,
                    enabled = interactive,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_close_small),
                        contentDescription = "Clear search",
                    )
                }
            }

            TransparentIconButton(
                onClick = ::submitSearch,
                enabled = interactive,
                modifier = Modifier.size(40.dp),
                contentColor = colorScheme.onSurface,
                pressedContainerColor = colorScheme.primary,
                pressedContentColor = colorScheme.onPrimary,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_search_outline),
                    contentDescription = "Search lyrics",
                )
            }
        }

        AnimatedVisibility(
            visible = !searchExpanded,
            enter = fadeIn(animationSpec = fadeMotion) +
                expandHorizontally(animationSpec = widthMotion, expandFrom = Alignment.End),
            exit = fadeOut(animationSpec = fadeMotion) +
                shrinkHorizontally(animationSpec = widthMotion, shrinkTowards = Alignment.End),
        ) {
            Spacer(Modifier.width(playerBottomBarControlSize + 4.dp))
        }
    }
}

@Composable
private fun LyricsSearchInputBox(
    queryState: TextFieldState,
    placeholderText: String,
    searchExpanded: Boolean,
    interactive: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    onCloseSearch: () -> Unit,
    onSubmitSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fadeMotion = motionScheme.fastEffectsSpec<Float>()
    Box(
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        if (queryState.text.isEmpty()) {
            Crossfade(
                targetState = placeholderText,
                animationSpec = fadeMotion,
                label = "LyricsSearchPlaceholder",
            ) { label ->
                Text(
                    text = label,
                    style = typography.bodyLarge,
                    color = colorScheme.onSurfaceVariant.copy(
                        alpha = if (searchExpanded) 0.65f else 0.9f,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        BasicTextField(
            state = queryState,
            enabled = interactive,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onFocusChanged(it.isFocused) }
                .onPreviewKeyEvent { event ->
                    handleLyricsSearchKeyEvent(
                        event = event,
                        onCloseSearch = onCloseSearch,
                        onSubmitSearch = onSubmitSearch,
                    )
                },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSubmitSearch() },
            textStyle = typography.bodyLarge.copy(color = colorScheme.onSurface),
            cursorBrush = SolidColor(
                if (searchExpanded) colorScheme.onSurface else Color.Transparent,
            ),
        )
    }
}

private fun handleLyricsSearchKeyEvent(
    event: KeyEvent,
    onCloseSearch: () -> Unit,
    onSubmitSearch: () -> Unit,
): Boolean = event.type == KeyEventType.KeyDown && when (event.key) {
    Key.Escape -> {
        onCloseSearch()
        true
    }
    Key.Enter -> {
        onSubmitSearch()
        true
    }
    else -> false
}

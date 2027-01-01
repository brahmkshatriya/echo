package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.ui.errors.LocalAppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.report
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val MAX_UI_LYRICS_HISTORY_ITEMS: Int = 5

@Stable
internal class TrackLyricsState(
    val items: List<LyricsSelectionItem>,
    val pastSelectedItems: List<LyricsSelectionItem>,
    val searchHistory: List<LyricsSearchHistoryItem>,
    val selectedLyrics: LyricsSelectionItem?,
    val offsetMs: Long,
    val searchItems: List<LyricsSelectionItem>?,
    val isLoadingInitial: Boolean,
    val loadError: String?,
    val isSearching: Boolean,
    val onSelect: (item: LyricsSelectionItem, fromManualSearch: Boolean) -> Unit,
    val onClearSelection: () -> Unit,
    val onOffsetPreview: (Long) -> Unit,
    val onOffsetCommit: (Long) -> Unit,
    val onSearch: (query: String, extensionId: String?) -> Unit,
    val onClearSearch: () -> Unit,
    val onDeleteSearchHistory: (LyricsSearchHistoryItem) -> Unit,
    val onDeletePastSelected: (LyricsSelectionItem) -> Unit,
    val onSelectorClosed: () -> Unit,
)

private class SearchJobHolder {
    var job: Job? = null
}

private class PendingSelectionHistoryHolder {
    var item: LyricsSelectionItem? = null
    var offsetMs: Long = 0L
}

@Composable
internal fun rememberTrackLyricsState(
    media: PlayableMedia?,
    shouldLoad: Boolean,
): TrackLyricsState {
    val playbackBridge = LocalExtensionPlaybackBridge.current
    val extensionComponent = LocalExtensionComponent.current
    val errorReporter = LocalAppErrorReporter.current
    val scope = rememberCoroutineScope()

    val mediaId = media?.id
    val track = media?.sourceTrack
    val trackExtensionId = media?.extensionId
    val mediaUri = media?.uri.orEmpty()
    val lyricsExtensionSignature = remember(extensionComponent.lyricsExtensions) {
        extensionComponent.lyricsExtensions.joinToString("|") { ext ->
            "${ext.id}:${ext.settingsValues.hashCode()}"
        }
    }

    var loadedItems by remember(mediaId) { mutableStateOf<List<LyricsSelectionItem>>(emptyList()) }
    var pastSelectedItems by remember(mediaId) { mutableStateOf<List<LyricsSelectionItem>>(emptyList()) }
    var pastSelectedOffsets by remember(mediaId) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var searchHistory by remember(mediaId) { mutableStateOf<List<LyricsSearchHistoryItem>>(emptyList()) }
    var selectedItem by remember(mediaId) { mutableStateOf<LyricsSelectionItem?>(null) }
    var userModifiedSelection by remember(mediaId) { mutableStateOf(false) }
    var offsetMs by remember(mediaId) { mutableLongStateOf(0L) }
    var searchItems by remember(mediaId) { mutableStateOf<List<LyricsSelectionItem>?>(null) }
    var isLoadingInitial by remember(mediaId) { mutableStateOf(shouldLoad && track != null) }
    var loadError by remember(mediaId) { mutableStateOf<String?>(null) }
    var isSearching by remember(mediaId) { mutableStateOf(false) }
    val searchJobHolder = remember(mediaId) { SearchJobHolder() }
    val pendingHistoryHolder = remember(mediaId) { PendingSelectionHistoryHolder() }

    fun commitPendingHistorySelection(updateInMemory: Boolean) {
        val settled = pendingHistoryHolder.item ?: return
        val settledOffset = if (selectedItem?.selectionKey == settled.selectionKey) {
            offsetMs
        } else {
            pendingHistoryHolder.offsetMs
        }
        pendingHistoryHolder.item = null
        pendingHistoryHolder.offsetMs = 0L
        if (updateInMemory) {
            pastSelectedItems = prependDistinctSelection(pastSelectedItems, settled)
            pastSelectedOffsets += (settled.selectionKey to settledOffset)
        }
        if (track != null) {
            playbackBridge.enqueueLyricsSelectionHistory(
                trackExtensionId = trackExtensionId,
                trackId = track.id,
                item = settled,
                offsetMs = settledOffset,
            )
        }
    }

    DisposableEffect(mediaId, searchJobHolder, pendingHistoryHolder) {
        onDispose {
            searchJobHolder.job?.cancel()
            searchJobHolder.job = null
            commitPendingHistorySelection(updateInMemory = false)
        }
    }

    LaunchedEffect(mediaId, track, trackExtensionId, lyricsExtensionSignature, shouldLoad) {
        if (!shouldLoad || track == null) {
            isLoadingInitial = false
            return@LaunchedEffect
        }
        isLoadingInitial = true
        loadError = null
        val result = try {
            playbackBridge.loadLyricsForTrack(
                track = track,
                trackExtensionId = trackExtensionId.orEmpty(),
                mediaUri = mediaUri.ifBlank { track.id },
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            loadError = error.message?.takeIf(String::isNotBlank) ?: "Could not load lyrics"
            return@LaunchedEffect
        } finally {
            isLoadingInitial = false
        }
        loadedItems = result.items
        pastSelectedItems = result.pastSelectedItems
        pastSelectedOffsets = result.pastSelectedOffsets
        searchHistory = result.searchHistory
        if (!userModifiedSelection) {
            val preferred = result.preferredSelection
            if (result.explicitlyDeselected) {
                selectedItem = null
                offsetMs = 0L
            } else if (preferred != null && selectedItem?.selectionKey != preferred.selectionKey) {
                selectedItem = preferred
                offsetMs = result.savedOffsetMs
            } else if (selectedItem == null) {
                offsetMs = 0L
            }
        }
    }

    fun startSearchJob(block: suspend () -> Unit) {
        searchJobHolder.job?.cancel()
        isSearching = true
        var currentJobRef: Job? = null
        val currentJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } finally {
                if (searchJobHolder.job === currentJobRef) {
                    searchJobHolder.job = null
                    isSearching = false
                }
            }
        }
        currentJobRef = currentJob
        searchJobHolder.job = currentJob
        currentJob.start()
    }

    fun refreshTrackLyrics(extensionIdFilter: String?) {
        searchItems = null
        if (track == null) {
            searchJobHolder.job?.cancel()
            searchJobHolder.job = null
            isSearching = false
            return
        }
        startSearchJob {
            try {
                val result = playbackBridge.loadLyricsForTrack(
                    track = track,
                    trackExtensionId = trackExtensionId.orEmpty(),
                    mediaUri = mediaUri.ifBlank { track.id },
                    forceRefresh = true,
                    extensionIdFilter = extensionIdFilter,
                )
                loadedItems = mergeRefreshedTrackLyrics(
                    existing = loadedItems,
                    refreshed = result.items,
                    extensionIdFilter = extensionIdFilter,
                )
                if (extensionIdFilter == null) {
                    pastSelectedItems = result.pastSelectedItems
                    pastSelectedOffsets = result.pastSelectedOffsets
                    searchHistory = result.searchHistory
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                errorReporter?.report(
                    error = error,
                    fallbackMessage = "Could not load lyrics",
                    header = "Lyrics Error",
                    extensionId = extensionIdFilter,
                )
            }
        }
    }

    fun executeRemoteSearch(cleanQuery: String, extensionIdFilter: String?) {
        searchItems = emptyList()
        val extensionName = extensionIdFilter?.let { id -> extensionComponent.get(id)?.name }
        if (track != null) {
            val historyEntry = LyricsSearchHistoryItem(
                query = cleanQuery,
                extensionId = extensionIdFilter,
                extensionName = extensionName,
            )
            searchHistory = (listOf(historyEntry) + searchHistory.filterNot {
                it.query.equals(cleanQuery, ignoreCase = true)
            }).take(MAX_UI_LYRICS_HISTORY_ITEMS)
        }
        startSearchJob {
            try {
                if (track != null) {
                    playbackBridge.recordLyricsSearchHistory(
                        trackExtensionId = trackExtensionId,
                        trackId = track.id,
                        query = cleanQuery,
                        extensionId = extensionIdFilter,
                        extensionName = extensionName,
                    )
                }
                val result = playbackBridge.searchLyrics(
                    query = cleanQuery,
                    mediaUri = mediaUri,
                    extensionIdFilter = extensionIdFilter,
                )
                searchItems = result.items
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                errorReporter?.report(
                    error = error,
                    fallbackMessage = "Could not search lyrics",
                    header = "Lyrics Error",
                    extensionId = extensionIdFilter,
                )
            }
        }
    }

    val launchSearch: (String, String?) -> Unit = { rawQuery, extensionIdFilter ->
        val clean = rawQuery.trim()
        if (clean.isEmpty()) {
            refreshTrackLyrics(extensionIdFilter)
        } else {
            executeRemoteSearch(clean, extensionIdFilter)
        }
    }

    return TrackLyricsState(
        items = loadedItems,
        pastSelectedItems = pastSelectedItems,
        searchHistory = searchHistory,
        selectedLyrics = selectedItem,
        offsetMs = offsetMs,
        searchItems = searchItems,
        isLoadingInitial = isLoadingInitial,
        loadError = loadError,
        isSearching = isSearching,
        onSelect = { chosen, fromManualSearch ->
            userModifiedSelection = true
            val sameSelection = selectedItem?.selectionKey == chosen.selectionKey
            val nextOffset = if (sameSelection) {
                offsetMs
            } else {
                pastSelectedOffsets[chosen.selectionKey] ?: 0L
            }
            offsetMs = nextOffset
            selectedItem = chosen
            if (track != null) {
                if (fromManualSearch) {
                    pendingHistoryHolder.item = null
                    pendingHistoryHolder.offsetMs = 0L
                    pastSelectedItems = prependDistinctSelection(pastSelectedItems, chosen)
                    pastSelectedOffsets += (chosen.selectionKey to nextOffset)
                    scope.launch {
                        playbackBridge.saveLyricsSelection(
                            trackExtensionId = trackExtensionId,
                            trackId = track.id,
                            item = chosen,
                            offsetMs = nextOffset,
                            recordInHistory = true,
                        )
                    }
                } else {
                    pendingHistoryHolder.item = chosen
                    pendingHistoryHolder.offsetMs = nextOffset
                    scope.launch {
                        playbackBridge.saveLyricsSelection(
                            trackExtensionId = trackExtensionId,
                            trackId = track.id,
                            item = chosen,
                            offsetMs = nextOffset,
                            recordInHistory = false,
                        )
                    }
                }
            }
        },
        onClearSelection = {
            userModifiedSelection = true
            selectedItem = null
            offsetMs = 0L
            pendingHistoryHolder.item = null
            pendingHistoryHolder.offsetMs = 0L
            if (track != null) {
                scope.launch {
                    playbackBridge.saveLyricsSelection(
                        trackExtensionId = trackExtensionId,
                        trackId = track.id,
                        item = null,
                        offsetMs = 0L,
                        recordInHistory = false,
                    )
                }
            }
        },
        onOffsetPreview = { preview ->
            offsetMs = preview
        },
        onOffsetCommit = { committed ->
            userModifiedSelection = true
            offsetMs = committed
            val active = selectedItem
            if (active != null) {
                pastSelectedOffsets += (active.selectionKey to committed)
                if (pendingHistoryHolder.item?.selectionKey == active.selectionKey) {
                    pendingHistoryHolder.offsetMs = committed
                }
                if (track != null) {
                    scope.launch {
                        playbackBridge.saveLyricsSelection(
                            trackExtensionId = trackExtensionId,
                            trackId = track.id,
                            item = active,
                            offsetMs = committed,
                            recordInHistory = false,
                        )
                    }
                }
            }
        },
        onSearch = launchSearch,
        onClearSearch = {
            searchJobHolder.job?.cancel()
            searchJobHolder.job = null
            searchItems = null
            isSearching = false
        },
        onDeleteSearchHistory = { entry ->
            searchHistory = searchHistory.filterNot { it.query.equals(entry.query, ignoreCase = true) }
            if (track != null) {
                scope.launch {
                    playbackBridge.deleteLyricsSearchHistory(
                        trackExtensionId = trackExtensionId,
                        trackId = track.id,
                        query = entry.query,
                    )
                }
            }
        },
        onDeletePastSelected = { item ->
            pastSelectedItems = pastSelectedItems.filterNot { it.selectionKey == item.selectionKey }
            pastSelectedOffsets -= item.selectionKey
            if (pendingHistoryHolder.item?.selectionKey == item.selectionKey) {
                pendingHistoryHolder.item = null
                pendingHistoryHolder.offsetMs = 0L
            }
            if (track != null) {
                scope.launch {
                    playbackBridge.deleteLyricsSelectionHistory(
                        trackExtensionId = trackExtensionId,
                        trackId = track.id,
                        item = item,
                    )
                }
            }
        },
        onSelectorClosed = {
            commitPendingHistorySelection(updateInMemory = true)
        },
    )
}

private fun prependDistinctSelection(
    existing: List<LyricsSelectionItem>,
    item: LyricsSelectionItem,
): List<LyricsSelectionItem> =
    (listOf(item) + existing.filterNot { it.selectionKey == item.selectionKey })
        .take(MAX_UI_LYRICS_HISTORY_ITEMS)

private fun mergeRefreshedTrackLyrics(
    existing: List<LyricsSelectionItem>,
    refreshed: List<LyricsSelectionItem>,
    extensionIdFilter: String?,
): List<LyricsSelectionItem> {
    if (extensionIdFilter == null) return refreshed
    val preserved = existing.filter { it.lyricsExtensionId != extensionIdFilter }
    return refreshed + preserved
}

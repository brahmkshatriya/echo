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

@Stable
internal class TrackLyricsState(
    val items: List<LyricsSelectionItem>,
    val selectedLyrics: LyricsSelectionItem?,
    val offsetMs: Long,
    val searchItems: List<LyricsSelectionItem>?,
    val isLoadingInitial: Boolean,
    val loadError: String?,
    val isSearching: Boolean,
    val onSelect: (LyricsSelectionItem) -> Unit,
    val onClearSelection: () -> Unit,
    val onOffsetPreview: (Long) -> Unit,
    val onOffsetCommit: (Long) -> Unit,
    val onSearch: (query: String, extensionId: String?) -> Unit,
    val onClearSearch: () -> Unit,
)

private class SearchJobHolder {
    var job: Job? = null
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
    var selectedItem by remember(mediaId) { mutableStateOf<LyricsSelectionItem?>(null) }
    var userModifiedSelection by remember(mediaId) { mutableStateOf(false) }
    var offsetMs by remember(mediaId) { mutableLongStateOf(0L) }
    var searchItems by remember(mediaId) { mutableStateOf<List<LyricsSelectionItem>?>(null) }
    var isLoadingInitial by remember(mediaId) { mutableStateOf(shouldLoad && track != null) }
    var loadError by remember(mediaId) { mutableStateOf<String?>(null) }
    var isSearching by remember(mediaId) { mutableStateOf(false) }
    val searchJobHolder = remember(mediaId) { SearchJobHolder() }

    DisposableEffect(mediaId, searchJobHolder) {
        onDispose {
            searchJobHolder.job?.cancel()
            searchJobHolder.job = null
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
        if (selectedItem == null && !userModifiedSelection) {
            selectedItem = if (result.explicitlyDeselected) null else result.preferredSelection
            offsetMs = if (result.explicitlyDeselected) 0L else result.savedOffsetMs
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

    val launchSearch: (String, String?) -> Unit = { rawQuery, extensionIdFilter ->
        val clean = rawQuery.trim()
        if (clean.isEmpty()) {
            searchItems = null
            if (track == null) {
                searchJobHolder.job?.cancel()
                searchJobHolder.job = null
                isSearching = false
            } else {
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
        } else {
            startSearchJob {
                try {
                    val result = playbackBridge.searchLyrics(
                        query = clean,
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
    }

    return TrackLyricsState(
        items = loadedItems,
        selectedLyrics = selectedItem,
        offsetMs = offsetMs,
        searchItems = searchItems,
        isLoadingInitial = isLoadingInitial,
        loadError = loadError,
        isSearching = isSearching,
        onSelect = { chosen ->
            userModifiedSelection = true
            val sameSelection = selectedItem?.selectionKey == chosen.selectionKey
            val nextOffset = if (sameSelection) offsetMs else 0L
            offsetMs = nextOffset
            if (track != null) {
                loadedItems = listOf(chosen) + loadedItems.filterNot { it.selectionKey == chosen.selectionKey }
                selectedItem = chosen
                scope.launch {
                    playbackBridge.saveLyricsSelection(trackExtensionId, track.id, chosen, offsetMs = nextOffset)
                }
            } else {
                selectedItem = chosen
            }
        },
        onClearSelection = {
            userModifiedSelection = true
            selectedItem = null
            offsetMs = 0L
            if (track != null) {
                scope.launch {
                    playbackBridge.saveLyricsSelection(trackExtensionId, track.id, null, offsetMs = 0L)
                }
            }
        },
        onOffsetPreview = { preview ->
            offsetMs = preview
        },
        onOffsetCommit = { committed ->
            offsetMs = committed
            val active = selectedItem
            if (track != null && active != null) {
                scope.launch {
                    playbackBridge.saveLyricsSelection(trackExtensionId, track.id, active, offsetMs = committed)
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
    )
}

private fun mergeRefreshedTrackLyrics(
    existing: List<LyricsSelectionItem>,
    refreshed: List<LyricsSelectionItem>,
    extensionIdFilter: String?,
): List<LyricsSelectionItem> {
    if (extensionIdFilter == null) return refreshed
    val preserved = existing.filter { it.lyricsExtensionId != extensionIdFilter }
    return refreshed + preserved
}

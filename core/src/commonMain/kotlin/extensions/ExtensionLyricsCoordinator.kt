package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.storage.CachedLyricsSelection
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LineLyric
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.Lyrics as UiLyrics
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsPosition
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectionItem
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsTimingIndex
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.TimedToken
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.Translation
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.WordsLyric
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.Lyrics as ExtLyrics
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

data class LyricsQueryResult(
    val items: List<LyricsSelectionItem>,
    val errors: List<Pair<String, Throwable>> = emptyList(),
    val preferredSelection: LyricsSelectionItem? = null,
    val explicitlyDeselected: Boolean = false,
    val fromCache: Boolean = false,
    val savedOffsetMs: Long = 0L,
)

/**
 * Queries lyrics-capable extensions in parallel, manages persistent lyrics cache & selection
 * preferences, and converts extension [ExtLyrics] models into UI-ready [LyricsSelectionItem]s.
 */
internal class ExtensionLyricsCoordinator(
    private val extensions: ExtensionComponent,
    private val runDetached: suspend (suspend CoroutineScope.() -> Unit) -> Unit,
) {
    private data class ExtensionLyricsFetchOutcome(
        val items: List<LyricsSelectionItem>,
        val error: Pair<String, Throwable>? = null,
        val fromCache: Boolean = false,
    )

    suspend fun loadLyricsForTrack(
        track: Track,
        trackExtensionId: String = "",
        mediaUri: String = track.id,
        forceRefresh: Boolean = false,
        extensionIdFilter: String? = null,
    ): LyricsQueryResult = withContext(extensions.dispatcher) {
        val targets = extensions.lyricsExtensions.filter { ext ->
            val matchesFilter = extensionIdFilter == null || ext.id == extensionIdFilter
            matchesFilter && ext.handle != null && ext.capabilities.hasLyricsCapabilities()
        }
        val outcomes = coroutineScope {
            targets.map { ext ->
                async {
                    loadTrackLyricsFromExtension(
                        ext = ext,
                        track = track,
                        trackExtensionId = trackExtensionId,
                        mediaUri = mediaUri,
                        forceRefresh = forceRefresh,
                    )
                }
            }.awaitAll()
        }
        val results = outcomes.flatMapTo(mutableListOf()) { it.items }
        val errors = outcomes.mapNotNull { it.error }
        val allFromCache = outcomes.isNotEmpty() && outcomes.all { it.fromCache }

        val savedSelection = runCatchingNonCancellation {
            extensions.database.lyricsCache.readSelection(trackExtensionId, track.id)
        }.getOrNull()

        buildLyricsQueryResult(
            items = results,
            errors = errors,
            savedSelection = savedSelection,
            mediaUri = mediaUri,
            fromCache = allFromCache,
            extensionIdFilter = extensionIdFilter,
        )
    }

    suspend fun saveLyricsSelection(
        trackExtensionId: String?,
        trackId: String,
        item: LyricsSelectionItem?,
        offsetMs: Long = 0L,
    ) = runDetached {
        val lyricsCache = extensions.database.lyricsCache
        runCatchingNonCancellation {
            if (item == null) {
                lyricsCache.saveSelection(
                    trackExtensionId = trackExtensionId,
                    trackId = trackId,
                    lyricsExtensionId = null,
                    lyricsExtensionName = null,
                    lyricsId = null,
                    item = null,
                    offsetMs = 0L,
                )
            } else {
                lyricsCache.saveSelection(
                    trackExtensionId = trackExtensionId,
                    trackId = trackId,
                    lyricsExtensionId = item.lyricsExtensionId.ifBlank { item.extension },
                    lyricsExtensionName = item.extension,
                    lyricsId = item.lyricsId.ifBlank { item.selectionKey },
                    item = item.rawLyrics,
                    offsetMs = offsetMs,
                )
            }
        }
    }

    suspend fun searchLyrics(
        query: String,
        mediaUri: String = "",
        extensionIdFilter: String? = null,
    ): LyricsQueryResult = withContext(extensions.dispatcher) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext LyricsQueryResult(emptyList())
        val targets = extensions.lyricsExtensions.filter { ext ->
            val matchesFilter = extensionIdFilter == null || ext.id == extensionIdFilter
            matchesFilter && ext.handle != null && Capability.LyricsSearch in ext.capabilities
        }
        val outcomes = coroutineScope {
            targets.map { ext ->
                async { searchLyricsInExtension(ext, clean, mediaUri) }
            }.awaitAll()
        }
        LyricsQueryResult(
            items = outcomes.flatMap { it.items },
            errors = outcomes.mapNotNull { it.error },
        )
    }

    private suspend fun loadTrackLyricsFromExtension(
        ext: ManagedExtension,
        track: Track,
        trackExtensionId: String,
        mediaUri: String,
        forceRefresh: Boolean,
    ): ExtensionLyricsFetchOutcome {
        val activeHandle = ext.handle ?: return ExtensionLyricsFetchOutcome(emptyList())
        val lyricsCache = extensions.database.lyricsCache
        val cached = runCatchingNonCancellation {
            lyricsCache.readForTrack(trackExtensionId, track.id, ext.id)
        }.getOrNull()

        if (!forceRefresh && cached != null && cached.isFresh()) {
            return ExtensionLyricsFetchOutcome(
                items = mapLyricsToUiItems(ext, cached.items, mediaUri),
                fromCache = true,
            )
        }

        val fetched = runCatchingNonCancellation {
            val page = if (Capability.LyricsForTrack in ext.capabilities) {
                activeHandle.lyricsForTrack(track)
            } else {
                val query = buildTrackLyricsQuery(track)
                if (query.isEmpty()) FeedPage<ExtLyrics>(emptyList()) else activeHandle.searchLyrics(query)
            }
            loadLyricsCandidatesConcurrently(activeHandle, page.items.take(MAX_LYRICS_CANDIDATES))
        }
        return fetched.fold(
            onSuccess = { loadedItems ->
                runCatchingNonCancellation {
                    lyricsCache.saveForTrack(trackExtensionId, track.id, ext.id, ext.name, loadedItems)
                }
                ExtensionLyricsFetchOutcome(
                    items = mapLyricsToUiItems(ext, loadedItems, mediaUri),
                    fromCache = false,
                )
            },
            onFailure = { err ->
                extensions.recordReportedError(
                    error = err,
                    fallbackTitle = "Failed to load lyrics",
                    header = "Lyrics Error",
                    kind = CrashLogKind.RuntimeError,
                    extensionId = ext.id,
                    extensionOverride = ext,
                    skipPassiveNetworkAndAuth = true,
                )
                ExtensionLyricsFetchOutcome(
                    items = mapLyricsToUiItems(ext, cached?.items.orEmpty(), mediaUri),
                    error = ext.id to err,
                    fromCache = false,
                )
            },
        )
    }

    private suspend fun searchLyricsInExtension(
        ext: ManagedExtension,
        query: String,
        mediaUri: String,
    ): ExtensionLyricsFetchOutcome {
        val activeHandle = ext.handle ?: return ExtensionLyricsFetchOutcome(emptyList())
        val fetched = runCatchingNonCancellation {
            val page = activeHandle.searchLyrics(query)
            val loadedItems = loadLyricsCandidatesConcurrently(activeHandle, page.items.take(MAX_LYRICS_CANDIDATES))
            mapLyricsToUiItems(ext, loadedItems, mediaUri)
        }
        return fetched.fold(
            onSuccess = { ExtensionLyricsFetchOutcome(items = it) },
            onFailure = { err ->
                extensions.recordReportedError(
                    error = err,
                    fallbackTitle = "Failed to search lyrics",
                    header = "Lyrics Error",
                    kind = CrashLogKind.RuntimeError,
                    extensionId = ext.id,
                    extensionOverride = ext,
                    skipPassiveNetworkAndAuth = true,
                )
                ExtensionLyricsFetchOutcome(items = emptyList(), error = ext.id to err)
            },
        )
    }

    private suspend fun loadLyricsCandidatesConcurrently(
        handle: EchoExtensionHandle,
        candidates: List<ExtLyrics>,
    ): List<ExtLyrics> = coroutineScope {
        candidates.map { candidate ->
            async {
                runCatchingNonCancellation {
                    val loaded = if (candidate.content != null) candidate else handle.loadLyrics(candidate)
                    loaded.takeIf { it.content != null }
                }.getOrNull()
            }
        }.awaitAll().filterNotNull()
    }

    private fun buildLyricsQueryResult(
        items: MutableList<LyricsSelectionItem>,
        errors: List<Pair<String, Throwable>>,
        savedSelection: CachedLyricsSelection?,
        mediaUri: String,
        fromCache: Boolean,
        extensionIdFilter: String? = null,
    ): LyricsQueryResult {
        if (savedSelection == null) {
            return LyricsQueryResult(
                items = items,
                errors = errors,
                preferredSelection = items.firstOrNull(),
                explicitlyDeselected = false,
                fromCache = fromCache,
            )
        }
        if (savedSelection.isExplicitlyDeselected) {
            return LyricsQueryResult(
                items = items,
                errors = errors,
                preferredSelection = null,
                explicitlyDeselected = true,
                fromCache = fromCache,
            )
        }
        val targetExtId = savedSelection.lyricsExtensionId.orEmpty()
        val targetLyricsId = savedSelection.lyricsId.orEmpty()
        val existingMatch = items.firstOrNull { candidate ->
            (candidate.lyricsExtensionId == targetExtId || candidate.extension == targetExtId) &&
                (candidate.lyricsId == targetLyricsId || candidate.selectionKey == targetLyricsId)
        }
        if (existingMatch != null) {
            return LyricsQueryResult(
                items = items,
                errors = errors,
                preferredSelection = existingMatch,
                explicitlyDeselected = false,
                fromCache = fromCache,
                savedOffsetMs = savedSelection.offsetMs,
            )
        }
        val includeSavedCustom = extensionIdFilter == null || targetExtId == extensionIdFilter
        val customItem = if (includeSavedCustom) {
            savedSelection.item?.let { raw ->
                toUiLyricsSelectionItem(
                    extensionId = targetExtId,
                    extensionName = savedSelection.lyricsExtensionName ?: targetExtId,
                    source = raw,
                    mediaUri = mediaUri,
                )
            }
        } else {
            null
        }
        if (customItem != null) {
            items.add(0, customItem)
        }
        return LyricsQueryResult(
            items = items,
            errors = errors,
            preferredSelection = customItem ?: items.firstOrNull(),
            explicitlyDeselected = false,
            fromCache = fromCache,
            savedOffsetMs = if (customItem != null) savedSelection.offsetMs else 0L,
        )
    }

    private fun buildTrackLyricsQuery(track: Track): String = listOfNotNull(
        track.title.trim().takeIf { it.isNotEmpty() },
        track.artists.firstOrNull()?.name?.trim()?.takeIf { it.isNotEmpty() },
    ).joinToString(" ")

    private fun mapLyricsToUiItems(
        ext: ManagedExtension,
        items: List<ExtLyrics>,
        mediaUri: String,
    ): List<LyricsSelectionItem> = items.mapNotNull { item ->
        toUiLyricsSelectionItem(ext.id, ext.name, item, mediaUri = mediaUri)
    }

    private fun toUiLyricsSelectionItem(
        extensionId: String,
        extensionName: String,
        source: ExtLyrics,
        mediaUri: String,
    ): LyricsSelectionItem? {
        val content = source.content ?: return null
        val uiLyrics = convertExtLyricsContent(content)
        val syncLabel = when (uiLyrics) {
            is UiLyrics.Word -> "Word synced lyrics"
            is UiLyrics.Line -> "Line synced lyrics"
            is UiLyrics.Simple -> "Plain lyrics"
        }
        val timingIndex = when (uiLyrics) {
            is UiLyrics.Word -> LyricsTimingIndex.word(uiLyrics.lines)
            is UiLyrics.Line -> LyricsTimingIndex.line(uiLyrics.lines)
            is UiLyrics.Simple -> null
        }
        val cleanedSubtitle = stripExtensionNameFromSubtitle(
            rawSubtitle = source.subtitle,
            extensionId = extensionId,
            extensionName = extensionName,
        ) ?: syncLabel
        val lyricsSource = source.source?.trim()?.takeIf { it.isNotEmpty() }
        return LyricsSelectionItem(
            title = source.title,
            subtitle = cleanedSubtitle,
            extension = extensionName,
            lyrics = uiLyrics,
            mediaUri = mediaUri,
            timingIndex = timingIndex,
            lyricsExtensionId = extensionId,
            lyricsId = source.id,
            rawLyrics = source,
            source = lyricsSource,
        )
    }

    private fun stripExtensionNameFromSubtitle(
        rawSubtitle: String?,
        extensionId: String,
        extensionName: String,
    ): String? {
        val trimmed = rawSubtitle?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = trimmed
            .split("•", "·")
            .map { it.trim() }
            .filter { part ->
                part.isNotEmpty() &&
                    !part.equals(extensionName, ignoreCase = true) &&
                    !part.equals(extensionId, ignoreCase = true)
            }
        return parts.joinToString(" • ").takeIf { it.isNotEmpty() }
    }

    private fun convertExtLyricsContent(content: ExtLyrics.Content): UiLyrics = when (content) {
        is ExtLyrics.Simple -> UiLyrics.Simple(content.text)
        is ExtLyrics.Line -> UiLyrics.Line(
            content.lines.map { line ->
                LineLyric(
                    startMs = line.startMs,
                    endMs = line.endMs,
                    text = line.text,
                    translations = line.translations.map { Translation(it.language, it.text) },
                    position = line.position.toUiPosition(),
                )
            },
        )
        is ExtLyrics.Word -> UiLyrics.Word(
            content.lines.map { line ->
                WordsLyric(
                    startMs = line.startMs,
                    endMs = line.endMs,
                    tokens = line.tokens.map { it.toUiToken() },
                    translations = line.translations.map { Translation(it.language, it.text) },
                    backgroundVocals = line.backgroundVocals.map { it.toUiToken() },
                    position = line.position.toUiPosition(),
                )
            },
        )
    }

    private fun ExtLyrics.Position.toUiPosition(): LyricsPosition =
        if (this == ExtLyrics.Position.End) LyricsPosition.End else LyricsPosition.Start

    private fun ExtLyrics.TimedToken.toUiToken(): TimedToken =
        TimedToken(text, startMs, endMs, trailingSpace)

    private companion object {
        const val MAX_LYRICS_CANDIDATES = 6
    }
}

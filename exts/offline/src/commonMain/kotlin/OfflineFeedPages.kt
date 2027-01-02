package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.models.CardColor
import dev.brahmkshatriya.echo.models.CategoryImage
import dev.brahmkshatriya.echo.models.CategoryStyle
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilter
import dev.brahmkshatriya.echo.models.FeedFilterGroup
import dev.brahmkshatriya.echo.models.FeedFilterOption
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.FeedSearch
import dev.brahmkshatriya.echo.models.FeedSort
import dev.brahmkshatriya.echo.models.FeedSortOption
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.toFeedPage
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlin.random.Random

internal class OfflineExtensionBackend(
    internal val controller: OfflineLibraryController,
    internal val renderStatusBanner: suspend () -> FeedItem.Custom? = { null },
) {
    private val homeShuffleSeed: Long = Random.nextLong()

    // ---- Home Feed ----

    suspend fun homePage(cursor: String?): FeedPage<FeedItem> =
        buildOfflineHomePage(cursor = cursor, homeShuffleSeed = homeShuffleSeed)

    // ---- Library Feed ----

    suspend fun libraryPage(tabId: String, cursor: String?): FeedPage<FeedItem> {
        controller.loadState()
        controller.syncWatchChangesIfAny()
        val page = when (tabId) {
            "albums" -> albumsPage(query = null, cursor = cursor)
            "artists" -> artistsPage(query = null, cursor = cursor)
            "folders" -> foldersPage(parentPath = null, query = null, cursor = cursor, flatOverride = true)
            "filesystem" -> foldersPage(parentPath = null, query = null, cursor = cursor, flatOverride = false)
            else -> playlistsPage(cursor = cursor)
        }
        if (cursor != null) return page
        val banner = renderStatusBanner() ?: return page
        return page.copy(items = listOf(banner) + page.items)
    }

    // ---- Dynamic Feeds ----

    suspend fun dynamicFeedPage(ref: FeedRef, cursor: String?): FeedPage<FeedItem> {
        controller.ensureReadStateLoaded()
        return when (ref.id) {
            FEED_SONGS -> songsPage(query = ref.query, cursor = cursor)
            FEED_SONGS_ADDED -> songsPage(
                query = ref.query ?: FeedQuery(sortId = "added"),
                cursor = cursor,
            )
            FEED_PLAY_SONGS -> playSongsPage(
                query = ref.query,
                cursor = cursor,
            )
            FEED_ALBUMS -> albumsPage(query = ref.query, cursor = cursor)
            FEED_ARTISTS -> artistsPage(query = ref.query, cursor = cursor)
            FEED_FOLDER -> foldersPage(
                parentPath = ref.extras["path"],
                query = ref.query,
                cursor = cursor,
            )
            FEED_FOLDER_PLAY -> scopedTracksPage(
                query = ref.query,
                cursor = cursor,
                pageSize = PLAY_PAGE_SIZE,
                preserveOrderWhenQueryEmpty = true,
                selectTracks = { controller.tracksUnderFolder(it, ref.extras["path"].orEmpty()) },
            )
            FEED_GENRES -> genresPage(cursor = cursor)
            FEED_GENRE -> genreTracksPage(
                genre = ref.extras["genre"].orEmpty(),
                query = ref.query,
                cursor = cursor,
            )
            FEED_GENRE_PLAY -> scopedTracksPage(
                query = ref.query,
                cursor = cursor,
                pageSize = PLAY_PAGE_SIZE,
                selectTracks = { tracksForGenre(it, ref.extras["genre"].orEmpty()) },
            )
            FEED_LYRICS -> lyricsTracksPage(query = ref.query, cursor = cursor)
            FEED_LYRICS_PLAY -> scopedTracksPage(
                query = ref.query,
                cursor = cursor,
                pageSize = PLAY_PAGE_SIZE,
                selectTracks = ::tracksWithLyrics,
            )
            FEED_DECADE -> decadeTracksPage(
                decade = ref.extras["decade"]?.toIntOrNull(),
                query = ref.query,
                cursor = cursor,
            )
            FEED_DECADE_PLAY -> decadePlayTracksPage(
                decade = ref.extras["decade"]?.toIntOrNull(),
                query = ref.query,
                cursor = cursor,
            )
            FEED_ARTIST_TRACKS -> artistTracksPage(
                artistId = ref.extras["artistId"].orEmpty(),
                cursor = cursor,
            )
            else -> emptyList<FeedItem>().toFeedPage()
        }
    }

    // ---- Songs / Albums / Artists / Playlists / Folders / Genres ----

    internal suspend fun songsPage(query: FeedQuery?, cursor: String?): FeedPage<FeedItem> {
        val canUseDbPagination = canServeTracksViaDb(query)
        val shouldUseLightButtons = cursor != null ||
            !query?.search.isNullOrBlank() ||
            query?.sortId == "added" ||
            (!controller.database.isCatalogLoaded() && controller.database.trackCount() > INLINE_TAXONOMY_TRACK_LIMIT)
        if (canUseDbPagination && shouldUseLightButtons) {
            val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val [slice, total] = queryTracksViaDb(query, offset, PAGE_SIZE)
            val nextCursor = if (offset + slice.size < total) (offset + slice.size).toString() else null
            val buttons = if (cursor == null) buildSongsButtonsLightweight(hasItems = total > 0L, query = query) else null
            return controller.toEchoTracks(slice).map(FeedItem::Media)
                .toFeedPage(nextCursor = nextCursor, buttons = buttons)
        }
        return scopedTracksPage(
            query = query,
            cursor = cursor,
            buildButtons = { allTracks, _ -> buildSongsButtons(allTracks, query) },
        )
    }

    private suspend fun playSongsPage(query: FeedQuery?, cursor: String?): FeedPage<FeedItem> {
        if (canServeTracksViaDb(query)) {
            val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val [slice, total] = queryTracksViaDb(query, offset, PLAY_PAGE_SIZE)
            val nextCursor = if (offset + slice.size < total) (offset + slice.size).toString() else null
            return controller.toEchoTracks(slice).map(FeedItem::Media)
                .toFeedPage(nextCursor = nextCursor)
        }
        return scopedTracksPage(
            query = query,
            cursor = cursor,
            pageSize = PLAY_PAGE_SIZE,
        )
    }

    private fun canServeTracksViaDb(query: FeedQuery?): Boolean {
        if (query == null) return true
        val hasFilters = query.filters("genre").isNotEmpty() ||
            query.excludedFilters("genre").isNotEmpty() ||
            query.isToggled("lossless") ||
            query.filters("origin").isNotEmpty()
        if (hasFilters) return false
        val hasSearch = !query.search.isNullOrBlank()
        return if (hasSearch) {
            query.sortId == null || query.sortId == "title"
        } else {
            query.sortId == null || query.sortId == "title" || query.sortId == "added"
        }
    }

    private suspend fun queryTracksViaDb(
        query: FeedQuery?,
        offset: Int,
        limit: Int,
    ): Pair<List<IndexedTrack>, Long> {
        val search = query?.search?.trim()?.takeIf { it.isNotEmpty() }
        if (search != null) {
            return controller.database.searchTracksPage(
                query = search,
                offset = offset,
                limit = limit,
                ascending = query.isReversed != true,
            )
        }
        val sortBy = if (query?.sortId == "added") "added" else "title"
        val ascending = if (sortBy == "added") {
            query?.isReversed == true
        } else {
            query?.isReversed != true
        }
        return controller.database.loadTracksPage(
            offset = offset,
            limit = limit,
            sortBy = sortBy,
            ascending = ascending,
        )
    }

    internal suspend fun albumsPage(query: FeedQuery?, cursor: String?): FeedPage<FeedItem> {
        val sortIsDefault = query == null || query.sortId == null || query.sortId == "title"
        val buttons = if (cursor == null) buildAlbumsButtons(query) else null
        if (sortIsDefault) {
            val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val search = query?.search?.trim()?.takeIf { it.isNotEmpty() }
            val [slice, total] = if (search != null) {
                controller.database.searchAlbumsPage(
                    query = search,
                    offset = offset,
                    limit = PAGE_SIZE,
                    ascending = query.isReversed != true,
                )
            } else {
                controller.database.loadAlbumsPage(
                    offset = offset,
                    limit = PAGE_SIZE,
                    ascending = query?.isReversed != true,
                )
            }
            val nextCursor = if (offset + slice.size < total) (offset + slice.size).toString() else null
            return controller.toEchoAlbums(slice).map(FeedItem::Media)
                .toFeedPage(nextCursor = nextCursor, buttons = buttons)
        }
        val allAlbums = controller.database.loadAllAlbums()
        val filtered = controller.queryAlbums(allAlbums, query)
        val (slice, nextCursor) = slicePage(filtered, cursor)
        return controller.toEchoAlbums(slice).map(FeedItem::Media)
            .toFeedPage(nextCursor = nextCursor, buttons = buttons)
    }

    internal suspend fun artistsPage(query: FeedQuery?, cursor: String?): FeedPage<FeedItem> {
        val sortIsDefault = query == null || query.sortId == null || query.sortId == "name"
        val buttons = if (cursor == null) buildArtistsButtons(query) else null
        if (sortIsDefault) {
            val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val search = query?.search?.trim()?.takeIf { it.isNotEmpty() }
            val [slice, total] = if (search != null) {
                controller.database.searchArtistsPage(
                    query = search,
                    offset = offset,
                    limit = PAGE_SIZE,
                    ascending = query.isReversed != true,
                )
            } else {
                controller.database.loadArtistsPage(
                    offset = offset,
                    limit = PAGE_SIZE,
                    ascending = query?.isReversed != true,
                )
            }
            val nextCursor = if (offset + slice.size < total) (offset + slice.size).toString() else null
            return controller.toEchoArtists(slice).map(FeedItem::Media)
                .toFeedPage(nextCursor = nextCursor, buttons = buttons)
        }
        val allArtists = controller.database.loadAllArtists()
        val filtered = controller.queryArtists(allArtists, query)
        val (slice, nextCursor) = slicePage(filtered, cursor)
        return controller.toEchoArtists(slice).map(FeedItem::Media)
            .toFeedPage(nextCursor = nextCursor, buttons = buttons)
    }

    private suspend fun playlistsPage(cursor: String?): FeedPage<FeedItem> {
        if (cursor != null) return emptyList<FeedItem>().toFeedPage()
        val likedIds = controller.database.listLikedTrackIds()
        val indexedPlaylists = controller.database.listPlaylists()
        val neededIds = hashSetOf<String>()
        neededIds.addAll(likedIds)
        for (pl in indexedPlaylists) neededIds.addAll(pl.trackIds)
        val tracksById = controller.database.getTracksByIds(neededIds)
        val likedPlaylist = buildLikedPlaylist(tracksById, likedIds)
        val userPlaylists = indexedPlaylists.map { controller.toEchoPlaylist(it, tracksById) }
        val allPlaylists = buildList {
            if (likedPlaylist != null) add(likedPlaylist)
            addAll(userPlaylists)
        }
        return allPlaylists
            .map { FeedItem.Media(it) }
            .toFeedPage(buttons = localSearchAndSortButtons())
    }

    private suspend fun foldersPage(
        parentPath: String?,
        query: FeedQuery?,
        cursor: String?,
        flatOverride: Boolean? = null,
    ): FeedPage<FeedItem> {
        val allTracks = controller.database.loadAllTracks()
        val flat = parentPath == null && (flatOverride ?: controller.settings.value.flatFolderView)
        val (subfolders, directTracks) = controller.listFoldersAt(allTracks, parentPath, flat)
        val filteredDirect = if (query != null && !query.isEmpty) {
            controller.queryTracks(directTracks, query)
        } else {
            directTracks
        }
        val searchText = query?.search?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val filteredFolders = if (searchText != null) {
            subfolders.filter {
                it.displayName.lowercase().contains(searchText) ||
                    it.folderPath.lowercase().contains(searchText)
            }
        } else {
            subfolders
        }

        val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val combinedItems = mutableListOf<FeedItem>()
        if (offset == 0) {
            for (folder in filteredFolders) {
                combinedItems += folderToCategory(folder)
            }
        }
        val trackPage = slicePage(filteredDirect, cursor)
        for (track in controller.toEchoTracks(trackPage.slice)) {
            combinedItems += FeedItem.Media(track)
        }

        val buttons = when {
            cursor != null -> null
            parentPath != null -> buildFolderButtons(parentPath, query)
            else -> localSearchAndSortButtons()
        }
        return combinedItems.toFeedPage(nextCursor = trackPage.nextCursor, buttons = buttons)
    }

    internal suspend fun genresPage(cursor: String?): FeedPage<FeedItem> {
        if (cursor != null) return emptyList<FeedItem>().toFeedPage()
        val allTracks = controller.database.loadAllTracks()
        val genres = OfflineDatabase.summarizeGenresAndOrigins(allTracks).genres
        val tracksByGenre = groupTracksByGenre(allTracks)
        val usedCoverKeys = hashSetOf<String>()
        return genres.map { genre ->
            val cover = pickSampleCover(tracksByGenre[genre.name.lowercase()].orEmpty(), usedCoverKeys)
            genreToCategory(genre, sampleCover = cover)
        }.toFeedPage(buttons = localSearchAndSortButtons())
    }

    private suspend fun genreTracksPage(
        genre: String,
        query: FeedQuery?,
        cursor: String?,
    ): FeedPage<FeedItem> {
        val extras = mapOf("genre" to genre)
        return scopedTracksPage(
            query = query,
            cursor = cursor,
            selectTracks = { tracksForGenre(it, genre) },
            buildButtons = { _, matching ->
                buildScopedTrackButtons(
                    placeholder = "Search $genre",
                    customFeed = FeedRef(FEED_GENRE, title = genre, extras = extras),
                    customTracks = FeedRef(FEED_GENRE_PLAY, title = genre, extras = extras, query = query),
                    query = query,
                    hasItems = matching.isNotEmpty(),
                )
            },
        )
    }

    private suspend fun lyricsTracksPage(
        query: FeedQuery?,
        cursor: String?,
    ): FeedPage<FeedItem> = scopedTracksPage(
        query = query,
        cursor = cursor,
        selectTracks = ::tracksWithLyrics,
        buildButtons = { _, matching ->
            buildScopedTrackButtons(
                placeholder = "Search songs with lyrics",
                customFeed = FeedRef(FEED_LYRICS, title = "With Lyrics"),
                customTracks = FeedRef(FEED_LYRICS_PLAY, title = "With Lyrics", query = query),
                query = query,
                hasItems = matching.isNotEmpty(),
            )
        },
    )

    private suspend fun decadeTracksPage(
        decade: Int?,
        query: FeedQuery?,
        cursor: String?,
    ): FeedPage<FeedItem> {
        if (decade == null) return emptyList<FeedItem>().toFeedPage()
        val label = "${decade}s"
        val extras = mapOf("decade" to decade.toString())
        return scopedTracksPage(
            query = query,
            cursor = cursor,
            selectTracks = { tracksForDecade(it, decade) },
            buildButtons = { _, matching ->
                buildScopedTrackButtons(
                    placeholder = "Search $label",
                    customFeed = FeedRef(FEED_DECADE, title = label, extras = extras),
                    customTracks = FeedRef(FEED_DECADE_PLAY, title = label, extras = extras, query = query),
                    query = query,
                    hasItems = matching.isNotEmpty(),
                )
            },
        )
    }

    private suspend fun decadePlayTracksPage(
        decade: Int?,
        query: FeedQuery?,
        cursor: String?,
    ): FeedPage<FeedItem> {
        if (decade == null) return emptyList<FeedItem>().toFeedPage()
        return scopedTracksPage(
            query = query,
            cursor = cursor,
            pageSize = PLAY_PAGE_SIZE,
            selectTracks = { tracksForDecade(it, decade) },
        )
    }

    private suspend fun artistTracksPage(artistId: String, cursor: String?): FeedPage<FeedItem> =
        scopedTracksPage(
            query = null,
            cursor = cursor,
            selectTracks = { tracksForArtist(it, artistId) },
            buildButtons = { _, matching -> FeedButtons(showPlayAndShuffle = matching.isNotEmpty()) },
        )

    private suspend fun scopedTracksPage(
        query: FeedQuery?,
        cursor: String?,
        pageSize: Int = PAGE_SIZE,
        preserveOrderWhenQueryEmpty: Boolean = false,
        selectTracks: (List<IndexedTrack>) -> List<IndexedTrack> = { it },
        buildButtons: ((allTracks: List<IndexedTrack>, matching: List<IndexedTrack>) -> FeedButtons)? = null,
    ): FeedPage<FeedItem> {
        val allTracks = controller.database.loadAllTracks()
        val matching = selectTracks(allTracks)
        val filtered = if (preserveOrderWhenQueryEmpty && (query == null || query.isEmpty)) {
            matching
        } else {
            val playCounts = if (query?.sortId == "plays") loadPlayCounts() else emptyMap()
            controller.queryTracks(matching, query, playCounts)
        }
        val (slice, nextCursor) = slicePage(filtered, cursor, pageSize = pageSize)
        val buttons = if (cursor == null) buildButtons?.invoke(allTracks, matching) else null
        return controller.toEchoTracks(slice).map(FeedItem::Media)
            .toFeedPage(nextCursor = nextCursor, buttons = buttons)
    }

    // ---- Shared Helpers ----

    internal suspend fun buildLikedPlaylist(
        tracksById: Map<String, IndexedTrack>,
        preloadedLikedIds: List<String>? = null,
    ): Playlist? {
        val likedIds = (preloadedLikedIds ?: controller.database.listLikedTrackIds())
            .filter { it in tracksById }
        if (likedIds.isEmpty()) return null
        val pseudo = IndexedPlaylist(
            id = LIKED_PLAYLIST_ID,
            title = "Liked Songs",
            description = "Songs you've liked in Offline",
            createdAtMs = 0L,
            updatedAtMs = 0L,
            trackIds = likedIds,
        )
        return controller.toEchoPlaylist(pseudo, tracksById)
    }

    internal suspend fun folderToCategory(entry: OfflineFolderEntry): FeedItem.Category {
        val cover = controller.resolveCover(entry.sampleCoverKey, entry.sampleFolderCoverUri, entry.sampleRootId)
        val parts = buildList {
            if (entry.subfolderCount > 0) {
                add("${entry.subfolderCount} ${if (entry.subfolderCount == 1) "folder" else "folders"}")
            }
            add(songCountLabel(entry.trackCount))
        }
        val subtitle = parts.joinToString(" • ")
        return FeedItem.Category(
            id = "folder:${entry.folderPath}",
            title = entry.displayName,
            subtitle = subtitle,
            image = cover?.let(CategoryImage::Start),
            feed = FeedRef(
                id = FEED_FOLDER,
                title = entry.displayName,
                subtitle = subtitle,
                cover = cover,
                extras = mapOf("path" to entry.folderPath),
                actions = setOf(ItemAction.Play, ItemAction.Radio),
            ),
            actions = setOf(ItemAction.Play, ItemAction.Radio),
        )
    }

    internal suspend fun buildCardedMediaListCard(
        mediaList: MediaList,
        tracks: List<IndexedTrack>,
        kicker: String? = null,
    ): FeedItem.Media {
        val inlineTracks = if (tracks.size <= CARDED_LIST_INLINE_TRACK_LIMIT) {
            controller.toEchoTracks(tracks)
        } else {
            emptyList()
        }
        return FeedItem.Media(
            item = mediaList,
            kicker = kicker,
            tint = CardColor.Auto,
            tracks = inlineTracks,
            loadTracks = inlineTracks.isEmpty(),
        )
    }

    internal suspend fun loadPlayCountsList(limit: Int = 500): List<Pair<String, Long>> =
        runCatchingNonCancellation {
            controller.database.topTrackCounts(limit = limit)
        }.getOrDefault(emptyList())

    internal suspend fun loadPlayCounts(): Map<String, Long> =
        loadPlayCountsList(limit = 500).toMap()
}

private const val CARDED_LIST_INLINE_TRACK_LIMIT = 32

// ---- Feed Button & Filter Builders ----

internal fun localSearchAndSortButtons(): FeedButtons = FeedButtons(
    search = FeedSearch.Local,
    sort = FeedSort.Local,
    filter = FeedFilter.Disabled,
)

private fun sortOption(id: String, title: String): FeedSortOption =
    FeedSortOption(id, title, supportsReverse = true)

private fun customSort(
    options: List<FeedSortOption>,
    query: FeedQuery?,
    defaultId: String? = "title",
): FeedSort.Custom = FeedSort.Custom(
    options = options,
    selectedId = query?.sortId ?: defaultId,
    isReversed = query?.isReversed == true,
    supportsReverse = true,
)

internal fun buildSongsButtons(
    allTracks: List<IndexedTrack>,
    query: FeedQuery?,
): FeedButtons {
    val (genres, origins) = OfflineDatabase.summarizeGenresAndOrigins(allTracks)
    val selectedGenres = query?.filters("genre").orEmpty().map { it.lowercase() }.toSet()
    val excludedGenres = query?.excludedFilters("genre").orEmpty().map { it.lowercase() }.toSet()
    val filterGroups = buildList {
        if (genres.isNotEmpty()) {
            add(buildGenreFilterGroup(genres, selectedGenres, excludedGenres))
        }
        add(
            FeedFilterGroup.Toggle(
                id = "lossless",
                title = "Lossless only (FLAC / ALAC / WAV)",
                selected = query?.isToggled("lossless") == true,
            ),
        )
        if (origins.isNotEmpty()) {
            add(buildOriginFilterGroup(allTracks, origins, query?.filters("origin").orEmpty().toSet()))
        }
    }
    return FeedButtons(
        search = FeedSearch.Custom(placeholder = "Search songs"),
        sort = buildSongsSort(query),
        filter = FeedFilter.Custom(groups = filterGroups),
        customFeed = FeedRef(FEED_SONGS, title = "Songs"),
        showPlayAndShuffle = allTracks.isNotEmpty(),
        customTracks = FeedRef(FEED_PLAY_SONGS, title = "Songs", query = query),
    )
}

internal fun buildSongsButtonsLightweight(
    hasItems: Boolean,
    query: FeedQuery?,
): FeedButtons = FeedButtons(
    search = FeedSearch.Custom(placeholder = "Search songs"),
    sort = buildSongsSort(query),
    filter = FeedFilter.Custom(
        groups = listOf(
            FeedFilterGroup.Toggle(
                id = "lossless",
                title = "Lossless only (FLAC / ALAC / WAV)",
                selected = query?.isToggled("lossless") == true,
            ),
        ),
    ),
    customFeed = FeedRef(FEED_SONGS, title = "Songs"),
    showPlayAndShuffle = hasItems,
    customTracks = FeedRef(FEED_PLAY_SONGS, title = "Songs", query = query),
)

private fun buildSongsSort(query: FeedQuery?): FeedSort.Custom = customSort(
    options = listOf(
        sortOption("title", "Title"),
        sortOption("added", "Date Added"),
        sortOption("artist", "Artist"),
        sortOption("album", "Album"),
        sortOption("year", "Year"),
        sortOption("duration", "Duration"),
        sortOption("plays", "Play Count"),
    ),
    query = query,
)

private const val INLINE_TAXONOMY_TRACK_LIMIT: Long = 1_500L

internal fun buildAlbumsButtons(query: FeedQuery?): FeedButtons = FeedButtons(
    search = FeedSearch.Custom(placeholder = "Search albums"),
    sort = customSort(
        options = listOf(
            sortOption("title", "Title"),
            sortOption("artist", "Artist"),
            sortOption("year", "Year"),
            sortOption("added", "Date Added"),
            sortOption("tracks", "Track Count"),
        ),
        query = query,
    ),
    filter = FeedFilter.Disabled,
    customFeed = FeedRef(FEED_ALBUMS, title = "Albums"),
)

internal fun buildArtistsButtons(query: FeedQuery?): FeedButtons = FeedButtons(
    search = FeedSearch.Custom(placeholder = "Search artists"),
    sort = customSort(
        options = listOf(
            sortOption("name", "Name"),
            sortOption("tracks", "Songs"),
            sortOption("albums", "Albums"),
        ),
        query = query,
        defaultId = "name",
    ),
    filter = FeedFilter.Disabled,
    customFeed = FeedRef(FEED_ARTISTS, title = "Artists"),
)

internal fun buildFolderButtons(parentPath: String, query: FeedQuery?): FeedButtons {
    val extras = mapOf("path" to parentPath)
    return FeedButtons(
        search = FeedSearch.Custom(placeholder = "Search folder"),
        sort = customSort(
            options = listOf(
                sortOption("title", "Title"),
                sortOption("artist", "Artist"),
                sortOption("added", "Date Added"),
                sortOption("duration", "Duration"),
            ),
            query = query,
            defaultId = null,
        ),
        filter = FeedFilter.Disabled,
        customFeed = FeedRef(FEED_FOLDER, extras = extras),
        showPlayAndShuffle = true,
        customTracks = FeedRef(id = FEED_FOLDER_PLAY, extras = extras, query = query),
    )
}

internal fun buildScopedTrackButtons(
    placeholder: String,
    customFeed: FeedRef,
    customTracks: FeedRef,
    query: FeedQuery?,
    hasItems: Boolean,
): FeedButtons = FeedButtons(
    search = FeedSearch.Custom(placeholder = placeholder),
    sort = customSort(
        options = listOf(
            sortOption("title", "Title"),
            sortOption("artist", "Artist"),
            sortOption("album", "Album"),
            sortOption("added", "Date Added"),
            sortOption("year", "Year"),
        ),
        query = query,
    ),
    filter = FeedFilter.Disabled,
    customFeed = customFeed,
    showPlayAndShuffle = hasItems,
    customTracks = customTracks,
)

private fun buildGenreFilterGroup(
    genres: List<IndexedGenreSummary>,
    selectedGenresLower: Set<String> = emptySet(),
    excludedGenresLower: Set<String> = emptySet(),
): FeedFilterGroup.Multi = FeedFilterGroup.Multi(
    id = "genre",
    title = "Genres",
    options = genres.take(40).map { g ->
        val lower = g.name.lowercase()
        FeedFilterOption(
            id = g.name,
            title = g.name,
            selected = lower in selectedGenresLower,
            excluded = lower in excludedGenresLower,
            count = g.trackCount,
        )
    },
    supportsExclude = true,
)

private fun buildOriginFilterGroup(
    allTracks: List<IndexedTrack>,
    origins: List<IndexedOriginSummary>,
    selectedOrigins: Set<String> = emptySet(),
): FeedFilterGroup.Multi {
    val localOnlyCount = allTracks.count { it.origin == null }
    val originOptions = origins.map { o ->
        FeedFilterOption(
            id = o.extensionId,
            title = o.extensionName,
            selected = o.extensionId in selectedOrigins,
            count = o.trackCount,
        )
    } + listOfNotNull(
        if (localOnlyCount > 0) {
            FeedFilterOption(
                id = OfflineLibraryController.ORIGIN_LOCAL_ONLY,
                title = "Local only",
                selected = OfflineLibraryController.ORIGIN_LOCAL_ONLY in selectedOrigins,
                count = localOnlyCount,
            )
        } else {
            null
        },
    )
    return FeedFilterGroup.Multi(
        id = "origin",
        title = "Source",
        options = originOptions,
    )
}

// ---- Shared Track Filtering, Taxonomy & Pagination Helpers ----

internal fun tracksForGenre(allTracks: List<IndexedTrack>, genre: String): List<IndexedTrack> =
    allTracks.filter { track -> track.genres.any { it.equals(genre, ignoreCase = true) } }

internal fun tracksWithLyrics(allTracks: List<IndexedTrack>): List<IndexedTrack> =
    allTracks.filter { it.hasEmbeddedLyrics || it.sidecarLrcPath != null }

internal fun tracksForArtist(allTracks: List<IndexedTrack>, artistId: String): List<IndexedTrack> =
    allTracks.filter { t ->
        t.artists.any { it.id == artistId } || t.albumArtists.any { it.id == artistId }
    }

internal fun tracksForDecade(allTracks: List<IndexedTrack>, decade: Int): List<IndexedTrack> =
    allTracks.filter { track -> track.year != null && track.year in decade..(decade + 9) }

internal fun genreToCategory(
    genre: IndexedGenreSummary,
    sampleCover: ImageSource? = null,
): FeedItem.Category {
    val color = GENRE_PALETTE[(genre.name.lowercase().hashCode() and Int.MAX_VALUE) % GENRE_PALETTE.size]
    val subtitle = songCountLabel(genre.trackCount)
    return FeedItem.Category(
        id = "genre:${genre.name.lowercase()}",
        title = genre.name,
        subtitle = subtitle,
        image = sampleCover?.let(CategoryImage::Angled),
        backgroundColor = CardColor.Custom(color),
        style = CategoryStyle.Card,
        feed = FeedRef(
            id = FEED_GENRE,
            title = genre.name,
            subtitle = subtitle,
            cover = sampleCover,
            extras = mapOf("genre" to genre.name),
            actions = setOf(ItemAction.Play, ItemAction.Radio),
        ),
        actions = setOf(ItemAction.Play, ItemAction.Radio),
    )
}

internal fun songCountLabel(count: Int): String = "$count ${if (count == 1) "song" else "songs"}"

internal data class PageSlice<T>(
    val slice: List<T>,
    val nextCursor: String?,
)

internal fun <T> slicePage(
    all: List<T>,
    cursor: String?,
    pageSize: Int = PAGE_SIZE,
): PageSlice<T> {
    val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
    if (offset >= all.size) return PageSlice(emptyList(), null)
    val end = (offset + pageSize).coerceAtMost(all.size)
    val next = if (end < all.size) end.toString() else null
    return PageSlice(all.subList(offset, end), next)
}

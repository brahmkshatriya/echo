package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.app.extensions.ComposableFeedItem
import dev.brahmkshatriya.echo.app.extensions.EchoHistoryReader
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
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.StandardFeedItem
import dev.brahmkshatriya.echo.models.toFeedPage
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.offline.ui.OfflineStatusBannerCard
import dev.brahmkshatriya.echo.offline.ui.shouldShowOfflineStatusBanner
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlin.random.Random

internal class OfflineExtensionBackend(
    internal val controller: OfflineLibraryController,
    internal val history: EchoHistoryReader,
) {
    private val homeShuffleSeed: Long = Random.nextLong()
    internal val statusBannerItem = ComposableFeedItem(
        id = "offline-status-banner",
        contentType = "offline-status-banner",
    ) {
        OfflineStatusBannerCard(controller = controller)
    }

    // ---- Home Feed ----

    suspend fun homePage(cursor: String?): FeedPage<FeedItem> =
        buildOfflineHomePage(cursor = cursor, homeShuffleSeed = homeShuffleSeed)

    // ---- Library Feed ----

    suspend fun libraryPage(tabId: String, cursor: String?): FeedPage<FeedItem> {
        controller.loadState()
        val hasTracks = controller.database.trackCount() > 0L
        val page = when (tabId) {
            "albums" -> albumsPage(query = null, cursor = cursor)
            "artists" -> artistsPage(query = null, cursor = cursor)
            "playlists" -> playlistsPage(cursor = cursor)
            "folders" -> foldersPage(parentPath = null, query = null, cursor = cursor)
            "genres" -> genresPage(cursor = cursor)
            else -> songsPage(query = null, cursor = cursor)
        }
        if (cursor == null && shouldShowOfflineStatusBanner(controller, hasIndexedTracks = hasTracks)) {
            return page.copy(items = listOf(statusBannerItem) + page.items)
        }
        return page
    }

    // ---- Dynamic Feeds ----

    suspend fun dynamicFeedPage(ref: FeedRef, cursor: String?): FeedPage<FeedItem> {
        controller.loadState()
        return when (ref.id) {
            FEED_SONGS -> songsPage(query = ref.query, cursor = cursor)
            FEED_SONGS_ADDED -> songsPage(
                query = ref.query ?: FeedQuery(sortId = "added"),
                cursor = cursor,
            )
            FEED_PLAY_SONGS -> scopedTracksPage(
                query = ref.query,
                cursor = cursor,
                pageSize = PLAY_PAGE_SIZE,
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

    internal suspend fun songsPage(query: FeedQuery?, cursor: String?): FeedPage<FeedItem> =
        scopedTracksPage(
            query = query,
            cursor = cursor,
            buildButtons = { allTracks, _ -> buildSongsButtons(allTracks, query) },
        )

    internal suspend fun albumsPage(query: FeedQuery?, cursor: String?): FeedPage<FeedItem> {
        val allAlbums = controller.database.loadAllAlbums()
        val filtered = controller.queryAlbums(allAlbums, query)
        val (slice, nextCursor) = slicePage(filtered, cursor)
        val buttons = if (cursor == null) buildAlbumsButtons(query) else null
        return slice.map { StandardFeedItem.Media(controller.toEchoAlbum(it)) }
            .toFeedPage(nextCursor = nextCursor, buttons = buttons)
    }

    internal suspend fun artistsPage(query: FeedQuery?, cursor: String?): FeedPage<FeedItem> {
        val allArtists = controller.database.loadAllArtists()
        val filtered = controller.queryArtists(allArtists, query)
        val (slice, nextCursor) = slicePage(filtered, cursor)
        val buttons = if (cursor == null) buildArtistsButtons(query) else null
        return slice.map { StandardFeedItem.Media(controller.toEchoArtist(it)) }
            .toFeedPage(nextCursor = nextCursor, buttons = buttons)
    }

    private suspend fun playlistsPage(cursor: String?): FeedPage<FeedItem> {
        if (cursor != null) return emptyList<FeedItem>().toFeedPage()
        val tracksById = controller.database.loadTracksById()
        val likedPlaylist = buildLikedPlaylist(tracksById)
        val userPlaylists = controller.database.listPlaylists()
            .map { controller.toEchoPlaylist(it, tracksById) }
        val allPlaylists = buildList {
            if (likedPlaylist != null) add(likedPlaylist)
            addAll(userPlaylists)
        }
        return allPlaylists
            .map { StandardFeedItem.Media(it) }
            .toFeedPage(buttons = localSearchAndSortButtons())
    }

    private suspend fun foldersPage(
        parentPath: String?,
        query: FeedQuery?,
        cursor: String?,
    ): FeedPage<FeedItem> {
        val allTracks = controller.database.loadAllTracks()
        val flat = controller.settings.value.flatFolderView && parentPath == null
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
        for (track in trackPage.slice) {
            combinedItems += StandardFeedItem.Media(controller.toEchoTrack(track))
        }

        val buttons = when {
            cursor != null -> null
            parentPath != null -> buildFolderButtons(parentPath, query)
            else -> localSearchAndSortButtons()
        }
        return combinedItems.toFeedPage(nextCursor = trackPage.nextCursor, buttons = buttons)
    }

    private suspend fun genresPage(cursor: String?): FeedPage<FeedItem> {
        if (cursor != null) return emptyList<FeedItem>().toFeedPage()
        val genres = controller.database.listGenresAndOrigins().genres
        return genres.map { genreToCategory(it) }.toFeedPage(buttons = localSearchAndSortButtons())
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
        return slice.map { StandardFeedItem.Media(controller.toEchoTrack(it)) }
            .toFeedPage(nextCursor = nextCursor, buttons = buttons)
    }

    // ---- Shared Helpers ----

    internal suspend fun buildLikedPlaylist(tracksById: Map<String, IndexedTrack>): Playlist? {
        val likedIds = controller.database.listLikedTrackIds().filter { it in tracksById }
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

    internal suspend fun folderToCategory(entry: OfflineFolderEntry): StandardFeedItem.Category {
        val cover = controller.resolveCover(entry.sampleCoverKey, entry.sampleFolderCoverUri, entry.sampleRootId)
        val parts = buildList {
            if (entry.subfolderCount > 0) {
                add("${entry.subfolderCount} ${if (entry.subfolderCount == 1) "folder" else "folders"}")
            }
            add(songCountLabel(entry.trackCount))
        }
        val subtitle = parts.joinToString(" • ")
        return StandardFeedItem.Category(
            id = "folder:${entry.folderPath}",
            title = entry.displayName,
            subtitle = subtitle,
            image = cover,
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

    private suspend fun loadPlayCounts(): Map<String, Long> =
        runCatchingNonCancellation {
            history.topTracks(limit = 500)
                .associate { it.trackId to it.playCount }
        }.getOrDefault(emptyMap())
}

// ---- Feed Button & Filter Builders ----

private fun localSearchAndSortButtons(): FeedButtons = FeedButtons(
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

private fun buildSongsButtons(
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
        sort = customSort(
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
        ),
        filter = FeedFilter.Custom(groups = filterGroups),
        customFeed = FeedRef(FEED_SONGS, title = "Songs"),
        showPlayAndShuffle = allTracks.isNotEmpty(),
        customTracks = FeedRef(FEED_PLAY_SONGS, title = "Songs", query = query),
    )
}

private fun buildAlbumsButtons(query: FeedQuery?): FeedButtons = FeedButtons(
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

private fun buildArtistsButtons(query: FeedQuery?): FeedButtons = FeedButtons(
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

private fun buildFolderButtons(parentPath: String, query: FeedQuery?): FeedButtons {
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

private fun buildScopedTrackButtons(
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

private fun tracksForDecade(allTracks: List<IndexedTrack>, decade: Int): List<IndexedTrack> =
    allTracks.filter { track -> track.year != null && track.year in decade..(decade + 9) }

internal fun genreToCategory(
    genre: IndexedGenreSummary,
    sampleCover: ImageSource? = null,
): StandardFeedItem.Category {
    val color = GENRE_PALETTE[(genre.name.lowercase().hashCode() and Int.MAX_VALUE) % GENRE_PALETTE.size]
    val subtitle = songCountLabel(genre.trackCount)
    return StandardFeedItem.Category(
        id = "genre:${genre.name.lowercase()}",
        title = genre.name,
        subtitle = subtitle,
        image = sampleCover,
        backgroundColor = color,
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

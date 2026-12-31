package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.models.CategoryColor
import dev.brahmkshatriya.echo.models.CategoryImage
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.toFeedPage
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.runCatchingNonCancellation

internal suspend fun OfflineExtensionBackend.searchSuggestions(query: String): List<QuickSearchItem> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return emptyList()

    val results = mutableListOf<QuickSearchItem>()
    val [artists, _] = controller.database.searchArtistsPage(trimmed, offset = 0, limit = 2)
    controller.toEchoArtists(artists).forEach { results += QuickSearchItem.Media(it) }

    val [albums, _] = controller.database.searchAlbumsPage(trimmed, offset = 0, limit = 2)
    controller.toEchoAlbums(albums).forEach { results += QuickSearchItem.Media(it) }

    val [tracks, _] = controller.database.searchTracksPage(trimmed, offset = 0, limit = 6)
    controller.toEchoTracks(tracks.take(2)).forEach { results += QuickSearchItem.Media(it) }
    tracks.map { it.title }.distinct().take(4).forEach { title ->
        results += QuickSearchItem.Query(title)
    }
    return results
}

internal fun offlineSearchTabs(query: String): List<Tab> = if (query.isBlank()) {
    listOf(
        Tab("songs", "Songs"),
        Tab("albums", "Albums"),
        Tab("artists", "Artists"),
        Tab("explore", "Explore"),
        Tab("genres", "Genres"),
    )
} else {
    listOf(
        Tab("all", "All"),
        Tab("songs", "Songs"),
        Tab("albums", "Albums"),
        Tab("artists", "Artists"),
        Tab("playlists", "Playlists"),
        Tab("folders", "Folders"),
        Tab("genres", "Genres"),
    )
}

internal suspend fun OfflineExtensionBackend.searchPage(
    query: String,
    tabId: String?,
    cursor: String?,
): FeedPage<FeedItem> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return emptySearchTabPage(tabId ?: "songs", cursor)
    val feedQuery = FeedQuery(search = trimmed)

    return when (tabId ?: "all") {
        "songs" -> songsPage(feedQuery, cursor)
        "albums" -> albumsPage(feedQuery, cursor)
        "artists" -> artistsPage(feedQuery, cursor)
        "playlists" -> searchPlaylistsPage(trimmed, cursor)
        "folders" -> searchFoldersPage(trimmed, cursor)
        "genres" -> searchGenresPage(trimmed, cursor)
        else -> searchAllPage(trimmed, feedQuery, cursor)
    }
}

private suspend fun OfflineExtensionBackend.emptySearchTabPage(
    tabId: String,
    cursor: String?,
): FeedPage<FeedItem> {
    if (tabId == "explore") return searchBrowsePage(cursor)
    controller.ensureReadStateLoaded()
    return when (tabId) {
        "albums" -> albumsPage(query = null, cursor = cursor)
        "artists" -> artistsPage(query = null, cursor = cursor)
        "genres" -> genresPage(cursor = cursor)
        else -> songsPage(query = null, cursor = cursor)
    }
}

private suspend fun OfflineExtensionBackend.searchBrowsePage(cursor: String?): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    controller.ensureReadStateLoaded()

    val allTracks = controller.database.loadAllTracks()
    val items = mutableListOf<FeedItem>()
    if (allTracks.isEmpty()) {
        return items.toFeedPage(buttons = FeedButtons.None)
    }

    val taxonomies = OfflineDatabase.summarizeGenresAndOrigins(allTracks)
    val topStats = runCatchingNonCancellation {
        controller.database.topTrackCounts(limit = 30)
    }.getOrDefault(emptyList())
    val usedCoverKeys = hashSetOf<String>()

    val exploreCategories = buildExploreCategories(allTracks, taxonomies, topStats.map { it.first }, usedCoverKeys)
    if (exploreCategories.isNotEmpty()) {
        items += FeedItem.Categories(
            id = "search:browse:explore",
            title = "Explore",
            categories = exploreCategories,
            layout = FeedItem.Layout.Horizontal,
        )
    }

    val folders = controller.listFoldersAt(
        allTracks = allTracks,
        parentPath = null,
        flat = controller.settings.value.flatFolderView,
    ).subfolders.sortedByDescending { it.trackCount }
    if (folders.isNotEmpty()) {
        items += FeedItem.Categories(
            id = "search:browse:folders",
            title = "Folders",
            categories = folders.take(12).map { folderToCategory(it) },
            layout = FeedItem.Layout.Horizontal,
            more = if (folders.size > 4) FeedRef(FEED_FOLDER, title = "Folders") else null,
        )
    }

    val topGenres = taxonomies.genres.sortedByDescending { it.trackCount }
    if (topGenres.isNotEmpty()) {
        val tracksByGenre = groupTracksByGenre(allTracks)
        items += FeedItem.Categories(
            id = "search:browse:genres",
            title = "Genres",
            categories = topGenres.take(16).map { genre ->
                val cover = pickSampleCover(tracksByGenre[genre.name.lowercase()].orEmpty(), usedCoverKeys)
                genreToCategory(genre, sampleCover = cover)
            },
            layout = FeedItem.Layout.Horizontal,
            more = if (topGenres.size > 16) FeedRef(FEED_GENRES, title = "Genres") else null,
        )
    }

    val decadeCategories = buildDecadeCategories(allTracks, usedCoverKeys)
    if (decadeCategories.isNotEmpty()) {
        items += FeedItem.Categories(
            id = "search:browse:decades",
            title = "Decades",
            categories = decadeCategories,
            layout = FeedItem.Layout.Horizontal,
        )
    }

    val discoverTracks = pickDiscoverTracks(allTracks)
    if (discoverTracks.isNotEmpty()) {
        items += FeedItem.TrackList(
            id = "search:browse:discover",
            title = "Discover",
            subtitle = "From your local library",
            tracks = controller.toEchoTracks(discoverTracks),
        )
    }

    val topArtists = controller.database.loadAllArtists()
        .sortedByDescending { it.trackCount }
        .take(12)
    if (topArtists.isNotEmpty()) {
        items += FeedItem.Section(
            id = "search:browse:artists",
            title = "Top Artists",
            items = controller.toEchoArtists(topArtists),
            more = FeedRef(FEED_ARTISTS, title = "Artists", query = FeedQuery(sortId = "tracks")),
        )
    }

    val recentAlbums = controller.database.loadAllAlbums()
        .sortedByDescending { it.addedAtMs }
        .take(12)
    if (recentAlbums.isNotEmpty()) {
        items += FeedItem.Section(
            id = "search:browse:albums",
            title = "Albums",
            items = controller.toEchoAlbums(recentAlbums),
            more = FeedRef(FEED_ALBUMS, title = "Albums", query = FeedQuery(sortId = "added")),
        )
    }

    return items.toFeedPage(buttons = FeedButtons.None)
}

private suspend fun OfflineExtensionBackend.buildExploreCategories(
    allTracks: List<IndexedTrack>,
    taxonomies: OfflineDatabase.LibraryTaxonomies,
    topTrackIds: List<String>,
    usedCoverKeys: MutableSet<String>,
): List<FeedItem.Category> {
    val tracksById = allTracks.associateBy { it.id }
    val categories = mutableListOf<FeedItem.Category>()

    val newestCover = pickSampleCover(allTracks.sortedByDescending { it.addedAtMs }, usedCoverKeys)
    categories += exploreCategory(
        id = "explore:recently-added",
        title = "Recently Added",
        count = allTracks.size,
        cover = newestCover,
        backgroundColor = CategoryColor.Custom(GENRE_PALETTE[5]),
        feedId = FEED_SONGS_ADDED,
        query = FeedQuery(sortId = "added"),
    )

    val playedTracks = topTrackIds.mapNotNull { tracksById[it] }
    if (playedTracks.isNotEmpty()) {
        categories += exploreCategory(
            id = "explore:most-played",
            title = "Most Played",
            count = playedTracks.size,
            cover = pickSampleCover(playedTracks, usedCoverKeys),
            backgroundColor = CategoryColor.Custom(GENRE_PALETTE[1]),
            feedId = FEED_SONGS,
            query = FeedQuery(sortId = "plays"),
        )
    }

    val losslessTracks = allTracks.filter { controller.isLosslessCodec(it.codec) }
    if (losslessTracks.isNotEmpty()) {
        categories += exploreCategory(
            id = "explore:lossless",
            title = "Lossless",
            count = losslessTracks.size,
            cover = pickSampleCover(losslessTracks, usedCoverKeys),
            backgroundColor = CategoryColor.Custom(GENRE_PALETTE[7]),
            feedId = FEED_SONGS,
            query = FeedQuery(filters = mapOf("lossless" to listOf(FeedQuery.TOGGLE_TRUE))),
        )
    }

    val lyricsTracks = tracksWithLyrics(allTracks)
    if (lyricsTracks.isNotEmpty()) {
        categories += exploreCategory(
            id = "explore:lyrics",
            title = "With Lyrics",
            count = lyricsTracks.size,
            cover = pickSampleCover(lyricsTracks, usedCoverKeys),
            backgroundColor = CategoryColor.Custom(GENRE_PALETTE[9]),
            feedId = FEED_LYRICS,
        )
    }

    taxonomies.origins.sortedByDescending { it.trackCount }.take(4).forEachIndexed { idx, origin ->
        val originTracks = allTracks.filter { it.origin?.extensionId == origin.extensionId }
        categories += exploreCategory(
            id = "explore:origin:${origin.extensionId}",
            title = origin.extensionName,
            count = origin.trackCount,
            cover = pickSampleCover(originTracks, usedCoverKeys),
            backgroundColor = CategoryColor.Custom(GENRE_PALETTE[(idx + 2) % GENRE_PALETTE.size]),
            feedId = FEED_SONGS,
            query = FeedQuery(filters = mapOf("origin" to listOf(origin.extensionId))),
        )
    }

    return categories
}

internal suspend fun OfflineExtensionBackend.buildDecadeCategories(
    allTracks: List<IndexedTrack>,
    usedCoverKeys: MutableSet<String>,
): List<FeedItem.Category> {
    val grouped = allTracks
        .mapNotNull { track ->
            val decade = track.year?.takeIf { it in 1900..2099 }?.let { (it / 10) * 10 }
            decade?.let { it to track }
        }
        .groupBy({ it.first }, { it.second })
    if (grouped.isEmpty()) return emptyList()

    return grouped.entries
        .sortedByDescending { it.key }
        .map { [decade, tracks] ->
            exploreCategory(
                id = "decade:$decade",
                title = "${decade}s",
                count = tracks.size,
                cover = pickSampleCover(tracks, usedCoverKeys),
                backgroundColor = CategoryColor.Custom(GENRE_PALETTE[((decade / 10) and Int.MAX_VALUE) % GENRE_PALETTE.size]),
                feedId = FEED_DECADE,
                extras = mapOf("decade" to decade.toString()),
            )
        }
}

internal fun exploreCategory(
    id: String,
    title: String,
    count: Int,
    cover: ImageSource?,
    backgroundColor: CategoryColor = CategoryColor.None,
    feedId: String,
    query: FeedQuery? = null,
    extras: Map<String, String> = emptyMap(),
): FeedItem.Category {
    val subtitle = songCountLabel(count)
    return FeedItem.Category(
        id = id,
        title = title,
        subtitle = subtitle,
        image = cover?.let(CategoryImage::Angled),
        backgroundColor = backgroundColor,
        feed = FeedRef(
            id = feedId,
            title = title,
            subtitle = subtitle,
            cover = cover,
            query = query,
            extras = extras,
            actions = setOf(ItemAction.Play),
        ),
        actions = setOf(ItemAction.Play),
    )
}

internal fun groupTracksByGenre(allTracks: List<IndexedTrack>): Map<String, List<IndexedTrack>> {
    val byGenre = hashMapOf<String, MutableList<IndexedTrack>>()
    for (track in allTracks) {
        if (track.coverKey == null && track.folderCoverUri == null) continue
        for (genre in track.genres) {
            byGenre.getOrPut(genre.lowercase()) { mutableListOf() }.add(track)
        }
    }
    return byGenre
}

internal suspend fun OfflineExtensionBackend.pickSampleCover(
    tracks: List<IndexedTrack>,
    usedCoverKeys: MutableSet<String>,
): ImageSource? {
    val candidates = tracks.filter { it.coverKey != null || it.folderCoverUri != null }
    if (candidates.isEmpty()) return null
    val chosen = candidates.firstOrNull { track ->
        val key = track.coverKey ?: track.folderCoverUri.orEmpty()
        key !in usedCoverKeys
    } ?: candidates.first()
    val key = chosen.coverKey ?: chosen.folderCoverUri
    if (key != null) usedCoverKeys += key
    return controller.resolveCover(chosen.coverKey, chosen.folderCoverUri, chosen.rootId, sourceTrack = chosen)
}

internal fun pickDiscoverTracks(allTracks: List<IndexedTrack>): List<IndexedTrack> {
    val limit = 12
    val buckets = allTracks.groupBy { it.folderPath.ifEmpty { it.artistNames } }
        .values
        .map { it.shuffled().iterator() }
        .shuffled()
    val picked = mutableListOf<IndexedTrack>()
    while (picked.size < limit) {
        var progressed = false
        for (iter in buckets) {
            if (!iter.hasNext()) continue
            picked += iter.next()
            progressed = true
            if (picked.size >= limit) break
        }
        if (!progressed) break
    }
    return picked
}

private suspend fun OfflineExtensionBackend.searchAllPage(
    rawQuery: String,
    feedQuery: FeedQuery,
    cursor: String?,
): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    val [matchingTracks, totalTracks] = controller.database.searchTracksPage(rawQuery, offset = 0, limit = 8)
    val [matchingAlbums, totalAlbums] = controller.database.searchAlbumsPage(rawQuery, offset = 0, limit = 10)
    val [matchingArtists, totalArtists] = controller.database.searchArtistsPage(rawQuery, offset = 0, limit = 10)
    val items = mutableListOf<FeedItem>()

    if (matchingTracks.isNotEmpty()) {
        items += FeedItem.TrackList(
            id = "search:songs",
            title = "Songs",
            tracks = controller.toEchoTracks(matchingTracks),
            more = if (totalTracks > 8L) {
                FeedRef(FEED_SONGS, title = "Songs matching \"$rawQuery\"", query = feedQuery)
            } else {
                null
            },
        )
    }
    if (matchingAlbums.isNotEmpty()) {
        items += FeedItem.Section(
            id = "search:albums",
            title = "Albums",
            items = controller.toEchoAlbums(matchingAlbums),
            more = if (totalAlbums > 10L) {
                FeedRef(FEED_ALBUMS, title = "Albums matching \"$rawQuery\"", query = feedQuery)
            } else {
                null
            },
        )
    }
    if (matchingArtists.isNotEmpty()) {
        items += FeedItem.Section(
            id = "search:artists",
            title = "Artists",
            items = controller.toEchoArtists(matchingArtists),
            more = if (totalArtists > 10L) {
                FeedRef(FEED_ARTISTS, title = "Artists matching \"$rawQuery\"", query = feedQuery)
            } else {
                null
            },
        )
    }
    val lower = rawQuery.lowercase()
    val matchingPlaylists = controller.database.listPlaylists()
        .filter { it.title.lowercase().contains(lower) }
        .take(10)
    if (matchingPlaylists.isNotEmpty()) {
        val neededIds = matchingPlaylists.flatMapTo(hashSetOf()) { it.trackIds }
        val tracksById = controller.database.getTracksByIds(neededIds)
        items += FeedItem.Section(
            id = "search:playlists",
            title = "Playlists",
            items = matchingPlaylists.map { controller.toEchoPlaylist(it, tracksById) },
        )
    }
    if (controller.database.isCatalogLoaded() || controller.database.trackCount() <= SEARCH_INLINE_GENRES_LIMIT) {
        val genres = OfflineDatabase.summarizeGenresAndOrigins(controller.database.loadAllTracks()).genres
        val matchingGenres = genres.filter { it.name.lowercase().contains(lower) }
        if (matchingGenres.isNotEmpty()) {
            items += FeedItem.Categories(
                id = "search:genres",
                title = "Genres",
                categories = matchingGenres.take(12).map { genreToCategory(it) },
            )
        }
    }
    return items.toFeedPage()
}

private const val SEARCH_INLINE_GENRES_LIMIT: Long = 1_500L

private suspend fun OfflineExtensionBackend.searchPlaylistsPage(
    query: String,
    cursor: String?,
): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    val lower = query.lowercase()
    val matchLiked = "liked songs".contains(lower)
    val likedIds = if (matchLiked) controller.database.listLikedTrackIds() else emptyList()
    val matchingUser = controller.database.listPlaylists()
        .filter { it.title.lowercase().contains(lower) || it.description?.lowercase()?.contains(lower) == true }
    val neededIds = hashSetOf<String>()
    neededIds.addAll(likedIds)
    for (pl in matchingUser) neededIds.addAll(pl.trackIds)
    val tracksById = controller.database.getTracksByIds(neededIds)
    val liked = if (matchLiked) buildLikedPlaylist(tracksById, likedIds) else null
    val user = matchingUser.map { controller.toEchoPlaylist(it, tracksById) }
    return (listOfNotNull(liked) + user).map { FeedItem.Media(it) }.toFeedPage()
}

private suspend fun OfflineExtensionBackend.searchFoldersPage(
    query: String,
    cursor: String?,
): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    val lower = query.lowercase()
    val allTracks = controller.database.loadAllTracks()
    val folders = controller.listFoldersAt(allTracks, parentPath = null, flat = true).subfolders
    return folders
        .filter { it.displayName.lowercase().contains(lower) || it.folderPath.lowercase().contains(lower) }
        .map { folderToCategory(it) }
        .toFeedPage()
}

private suspend fun OfflineExtensionBackend.searchGenresPage(
    query: String,
    cursor: String?,
): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    val lower = query.lowercase()
    val genres = controller.database.listGenresAndOrigins().genres
    return genres
        .filter { it.name.lowercase().contains(lower) }
        .map { genreToCategory(it) }
        .toFeedPage()
}

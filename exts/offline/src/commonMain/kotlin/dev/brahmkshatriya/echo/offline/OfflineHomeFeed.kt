package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.StandardFeedItem
import dev.brahmkshatriya.echo.models.toFeedPage
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.offline.ui.shouldShowOfflineStatusBanner
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlin.random.Random

private const val HOME_JUMP_BACK_IN_LIMIT = 8
private const val HOME_RECENTLY_ADDED_LIMIT = 16
private const val HOME_MOST_PLAYED_LIMIT = 12
private const val HOME_ALBUMS_LIMIT = 16
private const val HOME_FORGOTTEN_GEMS_LIMIT = 9
private const val HOME_ARTISTS_LIMIT = 16
private const val HOME_FOLDERS_LIMIT = 8
private const val HOME_EXPLORE_GENRES_LIMIT = 6
private const val HOME_EXPLORE_TOTAL_LIMIT = 12
private const val FORGOTTEN_GEMS_SEED_MASK: Long = 0x517CC1B727220A95L
private const val ARTISTS_SEED_MASK: Long = 0x3C6EF372FE94F82BL

internal suspend fun OfflineExtensionBackend.buildOfflineHomePage(
    cursor: String?,
    homeShuffleSeed: Long,
): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    controller.loadState()

    val allTracks = controller.database.loadAllTracks()
    val items = mutableListOf<FeedItem>()
    if (shouldShowOfflineStatusBanner(controller, hasIndexedTracks = allTracks.isNotEmpty())) {
        items += statusBannerItem
    }
    if (allTracks.isEmpty()) {
        return items.toFeedPage(buttons = FeedButtons.None)
    }

    val tracksById = allTracks.associateBy { it.id }
    val allAlbums = controller.database.loadAllAlbums()
    val albumsById = allAlbums.associateBy { it.id }
    val allArtists = controller.database.loadAllArtists()
    val likedPlaylist = buildLikedPlaylist(tracksById)
    val userPlaylists = controller.database.listPlaylists()
        .sortedByDescending { it.updatedAtMs }
        .map { controller.toEchoPlaylist(it, tracksById) }
    val allPlaylists = buildList {
        if (likedPlaylist != null) add(likedPlaylist)
        addAll(userPlaylists)
    }

    val recentHistory = runCatchingNonCancellation {
        history.recentHistory(limit = 40)
    }.getOrDefault(emptyList())
    val recentlyPlayed = recentHistory
        .mapNotNull { tracksById[it.track.id] }
        .distinctBy { it.id }

    val topStats = runCatchingNonCancellation {
        history.topTracks(limit = 30)
    }.getOrDefault(emptyList())
    val mostPlayed = topStats.mapNotNull { tracksById[it.trackId] }
    val newestTracks = allTracks.sortedByDescending { it.addedAtMs }

    val jumpBackItems = buildJumpBackInItems(
        playlists = allPlaylists,
        recentlyPlayed = recentlyPlayed,
        mostPlayed = mostPlayed,
        newestTracks = newestTracks,
        albumsById = albumsById,
    )
    if (jumpBackItems.isNotEmpty()) {
        items += StandardFeedItem.Section(
            id = "home:jump-back-in",
            title = if (recentlyPlayed.isNotEmpty()) "Jump Back In" else "Quick Access",
            layout = StandardFeedItem.Layout.Grid,
            items = jumpBackItems,
        )
    }

    val recentlyAdded = newestTracks.take(HOME_RECENTLY_ADDED_LIMIT)
    if (recentlyAdded.isNotEmpty()) {
        items += StandardFeedItem.Section(
            id = "home:recently-added",
            title = "Recently Added",
            layout = StandardFeedItem.Layout.Horizontal,
            items = recentlyAdded.map { controller.toEchoTrack(it) },
            more = FeedRef(
                id = FEED_SONGS_ADDED,
                title = "Recently Added",
                query = FeedQuery(sortId = "added"),
            ),
        )
    }

    buildHomeExploreSection(allTracks, mostPlayed)?.let { items += it }

    buildFeaturedTrackListSection(
        mostPlayed = mostPlayed,
        allTracks = allTracks,
    )?.let { items += it }

    if (allAlbums.isNotEmpty()) {
        val pickAlbums = pickHomeAlbums(allAlbums, homeShuffleSeed)
        items += StandardFeedItem.Section(
            id = "home:albums",
            title = "Albums",
            layout = StandardFeedItem.Layout.Horizontal,
            items = pickAlbums.map { controller.toEchoAlbum(it) },
            more = FeedRef(id = FEED_ALBUMS, title = "Albums"),
        )
    }

    val topTrackIds = topStats.map { it.trackId }
    buildForgottenGemsSection(
        allTracks = allTracks,
        topTrackIds = topTrackIds,
        recentlyPlayed = recentlyPlayed,
        homeShuffleSeed = homeShuffleSeed,
    )?.let { items += it }

    if (allArtists.isNotEmpty()) {
        val pickArtists = pickHomeArtists(allArtists, homeShuffleSeed)
        items += StandardFeedItem.Section(
            id = "home:artists",
            title = "Artists",
            layout = StandardFeedItem.Layout.Horizontal,
            items = pickArtists.map { controller.toEchoArtist(it) },
            more = FeedRef(id = FEED_ARTISTS, title = "Artists"),
        )
    }

    buildHomeFoldersSection(allTracks)?.let { items += it }

    if (allPlaylists.size >= 2) {
        items += StandardFeedItem.Section(
            id = "home:playlists",
            title = "Your Playlists",
            layout = StandardFeedItem.Layout.Horizontal,
            items = allPlaylists.take(12),
        )
    }

    return items.toFeedPage(buttons = FeedButtons.None)
}

private suspend fun OfflineExtensionBackend.buildJumpBackInItems(
    playlists: List<Playlist>,
    recentlyPlayed: List<IndexedTrack>,
    mostPlayed: List<IndexedTrack>,
    newestTracks: List<IndexedTrack>,
    albumsById: Map<String, IndexedAlbum>,
): List<MediaItem> {
    val picked = mutableListOf<MediaItem>()
    val seenIds = hashSetOf<String>()
    val seenAlbumIds = hashSetOf<String>()
    val seenTrackSignatures = hashSetOf<String>()
    val recentAlbumPlayCounts = recentlyPlayed
        .mapNotNull { it.albumId }
        .groupingBy { it }
        .eachCount()
    var albumsAdded = 0

    fun addUnique(item: MediaItem): Boolean {
        if (picked.size >= HOME_JUMP_BACK_IN_LIMIT) return false
        if (!seenIds.add(item.id)) return false
        picked += item
        return true
    }

    suspend fun tryAddTrackOrAlbum(track: IndexedTrack, allowAlbumSubstitution: Boolean) {
        if (picked.size >= HOME_JUMP_BACK_IN_LIMIT) return
        val signature = "${track.title.trim().lowercase()}|${track.artistNames.trim().lowercase()}"
        val album = track.albumId?.let { albumsById[it] }
        if (album != null && album.id in seenAlbumIds) return
        if (signature in seenTrackSignatures) return

        val preferAlbum = album != null &&
            allowAlbumSubstitution &&
            album.trackCount >= 3 &&
            ((recentAlbumPlayCounts[album.id] ?: 0) >= 2 ||
                (!album.title.equals(track.title, ignoreCase = true) && albumsAdded < 2))

        if (preferAlbum) {
            if (addUnique(controller.toEchoAlbum(album))) {
                seenAlbumIds += album.id
                seenTrackSignatures += signature
                albumsAdded++
            }
            return
        }

        if (addUnique(controller.toEchoTrack(track))) {
            seenTrackSignatures += signature
            if (album != null) seenAlbumIds += album.id
        }
    }

    for (playlist in playlists.take(2)) {
        addUnique(playlist)
    }
    for (track in recentlyPlayed) {
        if (picked.size >= HOME_JUMP_BACK_IN_LIMIT) break
        tryAddTrackOrAlbum(track, allowAlbumSubstitution = true)
    }
    for (track in mostPlayed) {
        if (picked.size >= HOME_JUMP_BACK_IN_LIMIT) break
        tryAddTrackOrAlbum(track, allowAlbumSubstitution = false)
    }
    for (track in newestTracks) {
        if (picked.size >= HOME_JUMP_BACK_IN_LIMIT) break
        tryAddTrackOrAlbum(track, allowAlbumSubstitution = false)
    }

    return picked
}

private suspend fun OfflineExtensionBackend.buildHomeExploreSection(
    allTracks: List<IndexedTrack>,
    mostPlayed: List<IndexedTrack>,
): StandardFeedItem.Categories? {
    val taxonomies = OfflineDatabase.summarizeGenresAndOrigins(allTracks)
    val usedCoverKeys = hashSetOf<String>()
    val categories = mutableListOf<StandardFeedItem.Category>()

    val topGenres = taxonomies.genres.sortedByDescending { it.trackCount }
    if (topGenres.isNotEmpty()) {
        val tracksByGenre = groupTracksByGenre(allTracks)
        for (genre in topGenres.take(HOME_EXPLORE_GENRES_LIMIT)) {
            val cover = pickSampleCover(tracksByGenre[genre.name.lowercase()].orEmpty(), usedCoverKeys)
            categories += genreToCategory(genre, sampleCover = cover)
        }
    }

    val losslessTracks = allTracks.filter { controller.isLosslessCodec(it.codec) }
    if (losslessTracks.isNotEmpty() && categories.size < HOME_EXPLORE_TOTAL_LIMIT) {
        categories += exploreCategory(
            id = "home:explore:lossless",
            title = "Lossless",
            count = losslessTracks.size,
            cover = pickSampleCover(losslessTracks, usedCoverKeys),
            backgroundColor = GENRE_PALETTE[7],
            feedId = FEED_SONGS,
            query = FeedQuery(filters = mapOf("lossless" to listOf(FeedQuery.TOGGLE_TRUE))),
        )
    }

    val lyricsTracks = tracksWithLyrics(allTracks)
    if (lyricsTracks.isNotEmpty() && categories.size < HOME_EXPLORE_TOTAL_LIMIT) {
        categories += exploreCategory(
            id = "home:explore:lyrics",
            title = "With Lyrics",
            count = lyricsTracks.size,
            cover = pickSampleCover(lyricsTracks, usedCoverKeys),
            backgroundColor = GENRE_PALETTE[9],
            feedId = FEED_LYRICS,
        )
    }

    val decades = buildDecadeCategories(allTracks, usedCoverKeys)
    for (decade in decades) {
        if (categories.size >= HOME_EXPLORE_TOTAL_LIMIT) break
        categories += decade.copy(id = "home:${decade.id}")
    }

    if (categories.size < 4 && mostPlayed.isNotEmpty()) {
        categories += exploreCategory(
            id = "home:explore:most-played",
            title = "Top Played",
            count = mostPlayed.size,
            cover = pickSampleCover(mostPlayed, usedCoverKeys),
            backgroundColor = GENRE_PALETTE[1],
            feedId = FEED_SONGS,
            query = FeedQuery(sortId = "plays"),
        )
    }

    if (categories.isEmpty()) return null
    val hasGenres = topGenres.isNotEmpty()
    return StandardFeedItem.Categories(
        id = "home:explore",
        title = if (hasGenres) "Explore & Genres" else "Explore",
        layout = StandardFeedItem.Layout.Horizontal,
        categories = categories,
        more = if (hasGenres) FeedRef(id = FEED_GENRES, title = "Genres") else null,
    )
}

private suspend fun OfflineExtensionBackend.buildFeaturedTrackListSection(
    mostPlayed: List<IndexedTrack>,
    allTracks: List<IndexedTrack>,
): StandardFeedItem.TrackList? {
    val topTracks = mostPlayed.take(HOME_MOST_PLAYED_LIMIT)
    if (topTracks.isNotEmpty()) {
        return StandardFeedItem.TrackList(
            id = "home:most-played",
            title = "Most Played",
            layout = StandardFeedItem.Layout.Horizontal,
            tracks = topTracks.map { controller.toEchoTrack(it) },
            more = FeedRef(
                id = FEED_SONGS,
                title = "Most Played",
                query = FeedQuery(sortId = "plays"),
            ),
        )
    }

    val discover = pickDiscoverTracks(allTracks)
    if (discover.isEmpty()) return null
    return StandardFeedItem.TrackList(
        id = "home:quick-picks",
        title = "Quick Picks",
        subtitle = "A mix from your library",
        layout = StandardFeedItem.Layout.Horizontal,
        tracks = discover.map { controller.toEchoTrack(it) },
    )
}

private fun pickHomeAlbums(
    allAlbums: List<IndexedAlbum>,
    seed: Long,
): List<IndexedAlbum> {
    val random = Random(seed)
    val partitioned = allAlbums.partition {
        it.coverKey != null || it.folderCoverUri != null
    }
    return (partitioned.first.shuffled(random) + partitioned.second.shuffled(random))
        .take(HOME_ALBUMS_LIMIT)
}

private suspend fun OfflineExtensionBackend.pickHomeArtists(
    allArtists: List<IndexedArtist>,
    seed: Long,
): List<IndexedArtist> {
    val cachedImages = controller.database.loadAllArtistImages()
    val random = Random(seed xor ARTISTS_SEED_MASK)
    val partitioned = allArtists.partition { artist ->
        artist.coverKey != null ||
            artist.folderCoverUri != null ||
            cachedImages[artist.id]?.let { it.coverKey != null || !it.imageUrl.isNullOrBlank() } == true
    }
    val rankedWithArt = partitioned.first
        .sortedByDescending { it.trackCount }
        .take(HOME_ARTISTS_LIMIT * 2)
        .shuffled(random)
    val fallback = partitioned.second
        .sortedByDescending { it.trackCount }
        .take(HOME_ARTISTS_LIMIT)
    return (rankedWithArt + fallback).take(HOME_ARTISTS_LIMIT)
}

private suspend fun OfflineExtensionBackend.buildForgottenGemsSection(
    allTracks: List<IndexedTrack>,
    topTrackIds: List<String>,
    recentlyPlayed: List<IndexedTrack>,
    homeShuffleSeed: Long,
): StandardFeedItem.TrackList? {
    val playedIds = topTrackIds.toHashSet().apply {
        recentlyPlayed.forEach { add(it.id) }
    }
    val random = Random(homeShuffleSeed xor FORGOTTEN_GEMS_SEED_MASK)
    val unplayed = if (playedIds.isNotEmpty()) {
        allTracks.filter { it.id !in playedIds }.shuffled(random).take(HOME_FORGOTTEN_GEMS_LIMIT)
    } else {
        emptyList()
    }
    if (unplayed.isNotEmpty()) {
        return StandardFeedItem.TrackList(
            id = "home:forgotten-gems",
            title = "Forgotten Gems",
            subtitle = "Songs you haven't played yet",
            layout = StandardFeedItem.Layout.Grid,
            tracks = unplayed.map { controller.toEchoTrack(it) },
        )
    }
    if (allTracks.size <= HOME_JUMP_BACK_IN_LIMIT) return null
    val rediscover = allTracks.shuffled(random).take(HOME_FORGOTTEN_GEMS_LIMIT)
    return StandardFeedItem.TrackList(
        id = "home:rediscover",
        title = "Rediscover",
        subtitle = "Deep cuts from your library",
        layout = StandardFeedItem.Layout.Grid,
        tracks = rediscover.map { controller.toEchoTrack(it) },
    )
}

private suspend fun OfflineExtensionBackend.buildHomeFoldersSection(
    allTracks: List<IndexedTrack>,
): StandardFeedItem.Categories? {
    val folders = controller.listFoldersAt(
        allTracks = allTracks,
        parentPath = null,
        flat = controller.settings.value.flatFolderView,
    ).subfolders.sortedByDescending { it.trackCount }
    if (folders.size < 2) return null
    return StandardFeedItem.Categories(
        id = "home:folders",
        title = "Folders",
        layout = StandardFeedItem.Layout.Grid,
        categories = folders.take(HOME_FOLDERS_LIMIT).map { folderToCategory(it) },
        more = if (folders.size > HOME_FOLDERS_LIMIT) {
            FeedRef(id = FEED_FOLDER, title = "Folders")
        } else {
            null
        },
    )
}

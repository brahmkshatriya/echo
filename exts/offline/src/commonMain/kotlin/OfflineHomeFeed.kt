package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.models.CardColor
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaCardStyle
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.SectionLayout
import dev.brahmkshatriya.echo.models.toFeedPage
import dev.brahmkshatriya.echo.models.toSection
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlin.random.Random

private const val HOME_SPEED_DIAL_LIMIT = 18
private const val HOME_SPOTLIGHT_LIMIT = 6
private const val HOME_MOST_PLAYED_LIMIT = 16
private const val HOME_RECENTLY_ADDED_LIMIT = 16
private const val HOME_ALBUMS_LIMIT = 16
private const val HOME_ARTISTS_LIMIT = 16
private const val HOME_TOP_ARTISTS_LIMIT = 10
private const val HOME_FORGOTTEN_GEMS_LIMIT = 12
private const val HOME_FOLDERS_LIMIT = 6
private const val HOME_GENRES_GRID_LIMIT = 6
private const val HOME_EXPLORE_POSTERS_LIMIT = 10
private const val FORGOTTEN_GEMS_SEED_MASK: Long = 0x517CC1B727220A95L
private const val ARTISTS_SEED_MASK: Long = 0x3C6EF372FE94F82BL
private const val SPOTLIGHT_SEED_MASK: Long = 0x7A2F4B9E1D3C8653L
private const val FEATURED_LISTS_SEED_MASK: Long = 0x2F9B6D14A8E507C1L

internal suspend fun OfflineExtensionBackend.buildOfflineHomePage(
    cursor: String?,
    homeShuffleSeed: Long,
): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    controller.loadState()
    controller.syncWatchChangesIfAny()

    val items = mutableListOf<FeedItem>()
    renderStatusBanner()?.let { items += it }

    val allTracks = controller.database.loadAllTracks()
    if (allTracks.isEmpty()) {
        return items.toFeedPage(buttons = FeedButtons.None)
    }

    val tracksById = allTracks.associateBy { it.id }
    val allAlbums = controller.database.loadAllAlbums()
    val albumsById = allAlbums.associateBy { it.id }
    val allArtists = controller.database.loadAllArtists()
    val artistsById = allArtists.associateBy { it.id }
    val cachedArtistImages = controller.database.loadAllArtistImages()
    val taxonomies = OfflineDatabase.summarizeGenresAndOrigins(allTracks)

    val likedIds = controller.database.listLikedTrackIds().filter { it in tracksById }
    val likedPlaylist = buildLikedPlaylist(tracksById, likedIds)
    val indexedUserPlaylists = controller.database.listPlaylists()
        .sortedByDescending { it.updatedAtMs }
    val userPlaylists = indexedUserPlaylists.map { controller.toEchoPlaylist(it, tracksById) }
    val allPlaylists = buildList {
        if (likedPlaylist != null) add(likedPlaylist)
        addAll(userPlaylists)
    }

    val recentIds = runCatchingNonCancellation {
        controller.database.recentTrackIds(limit = 50)
    }.getOrDefault(emptyList())
    val recentlyPlayed = recentIds
        .mapNotNull { tracksById[it] }
        .distinctBy { it.id }

    val topStats = loadPlayCountsList(limit = 500)
    val playCountsById = topStats.toMap()
    val mostPlayed = topStats.mapNotNull { tracksById[it.first] }
    val newestTracks = allTracks.sortedByDescending { it.addedAtMs }
    val losslessTracks = allTracks.filter { controller.isLosslessCodec(it.codec) }
    val lyricsTracks = tracksWithLyrics(allTracks)
    val folders = controller.listFoldersAt(
        allTracks = allTracks,
        parentPath = null,
        flat = controller.settings.value.flatFolderView,
    ).subfolders.sortedByDescending { it.trackCount }

    buildQuickChipsSection(
        hasAlbums = allAlbums.isNotEmpty(),
        hasArtists = allArtists.isNotEmpty(),
        hasLossless = losslessTracks.isNotEmpty(),
        hasLyrics = lyricsTracks.isNotEmpty(),
        hasGenres = taxonomies.genres.isNotEmpty(),
        hasFolders = folders.size >= 2,
    )?.let { items += it }

    val speedDialItems = buildSpeedDialItems(
        playlists = allPlaylists,
        recentlyPlayed = recentlyPlayed,
        mostPlayed = mostPlayed,
        newestTracks = newestTracks,
        albumsById = albumsById,
    )
    if (speedDialItems.isNotEmpty()) {
        val tileRows = when {
            speedDialItems.size >= 7 -> 3
            speedDialItems.size >= 4 -> 2
            else -> 1
        }
        items += speedDialItems.toSection(
            id = "home:jump-back-in",
            title = if (recentlyPlayed.isNotEmpty()) "Speed Dial" else "Quick Access",
            style = MediaCardStyle.Tile,
            layout = SectionLayout.Horizontal(rows = tileRows),
        )
    }

    val albumPlayTotals = computeAlbumPlayTotals(allTracks, playCountsById)
    val artistPlayTotals = computeArtistPlayTotals(allTracks, playCountsById)

    val spotlightSection = buildSpotlightSection(
        allTracks = allTracks,
        allAlbums = allAlbums,
        albumsById = albumsById,
        artistsById = artistsById,
        cachedArtistImages = cachedArtistImages,
        allPlaylists = allPlaylists,
        likedPlaylist = likedPlaylist,
        albumPlayTotals = albumPlayTotals,
        artistPlayTotals = artistPlayTotals,
        seed = homeShuffleSeed,
    )
    val spotlightPrimaryAlbumId = spotlightSection?.items
        ?.firstOrNull()
        ?.let { (it as? FeedItem.Media)?.item?.id }
    if (spotlightSection != null) {
        items += spotlightSection
    }

    buildFeaturedTrackListSection(
        mostPlayed = mostPlayed,
        playCountsById = playCountsById,
        allTracks = allTracks,
    )?.let { items += it }

    buildFeaturedCardedListsSection(
        allAlbums = allAlbums,
        albumPlayTotals = albumPlayTotals,
        spotlightPrimaryAlbumId = spotlightPrimaryAlbumId,
        likedPlaylist = likedPlaylist,
        likedIds = likedIds,
        indexedUserPlaylists = indexedUserPlaylists,
        userPlaylists = userPlaylists,
        tracksById = tracksById,
        seed = homeShuffleSeed,
    )?.let { items += it }

    val recentlyAdded = newestTracks.take(HOME_RECENTLY_ADDED_LIMIT)
    if (recentlyAdded.isNotEmpty()) {
        items += controller.toEchoTracks(recentlyAdded).toSection(
            id = "home:recently-added",
            title = "Recently Added",
            layout = SectionLayout.Horizontal(),
            more = FeedRef(
                id = FEED_SONGS_ADDED,
                title = "Recently Added",
                query = FeedQuery(sortId = "added"),
            ),
        )
    }

    buildHomeArtistsSection(
        allArtists = allArtists,
        artistsById = artistsById,
        artistPlayTotals = artistPlayTotals,
        cachedArtistImages = cachedArtistImages,
        homeShuffleSeed = homeShuffleSeed,
    )?.let { items += it }

    if (allAlbums.isNotEmpty()) {
        val pickAlbums = pickHomeAlbums(allAlbums, homeShuffleSeed)
        items += controller.toEchoAlbums(pickAlbums).toSection(
            id = "home:albums",
            title = "Albums",
            layout = SectionLayout.Horizontal(),
            more = FeedRef(id = FEED_ALBUMS, title = "Albums"),
        )
    }

    val usedCoverKeys = hashSetOf<String>()
    buildHomeExplorePostersSection(
        allTracks = allTracks,
        taxonomies = taxonomies,
        losslessTracks = losslessTracks,
        lyricsTracks = lyricsTracks,
        mostPlayed = mostPlayed,
        usedCoverKeys = usedCoverKeys,
    )?.let { items += it }

    buildHomeGenresGridSection(
        allTracks = allTracks,
        topGenres = taxonomies.genres.sortedByDescending { it.trackCount },
        usedCoverKeys = usedCoverKeys,
    )?.let { items += it }

    val topTrackIds = topStats.map { it.first }
    buildForgottenGemsSection(
        allTracks = allTracks,
        topTrackIds = topTrackIds,
        recentlyPlayed = recentlyPlayed,
        homeShuffleSeed = homeShuffleSeed,
    )?.let { items += it }

    if (folders.size >= 2) {
        items += folders.take(HOME_FOLDERS_LIMIT).map { folderToCategory(it) }.toSection(
            id = "home:folders",
            title = "Folders",
            layout = SectionLayout.Grid,
            more = if (folders.size > HOME_FOLDERS_LIMIT) {
                FeedRef(id = FEED_FOLDER, title = "Folders")
            } else {
                null
            },
        )
    }

    if (allPlaylists.size >= 2) {
        items += allPlaylists.take(12).toSection(
            id = "home:playlists",
            title = "Your Playlists",
            layout = SectionLayout.Horizontal(),
        )
    }

    return items.toFeedPage(buttons = FeedButtons.None)
}

private fun buildQuickChipsSection(
    hasAlbums: Boolean,
    hasArtists: Boolean,
    hasLossless: Boolean,
    hasLyrics: Boolean,
    hasGenres: Boolean,
    hasFolders: Boolean,
): FeedItem.Section? {
    val chips = mutableListOf<FeedItem.Category>()
    fun addChip(
        id: String,
        title: String,
        feedId: String,
        query: FeedQuery? = null,
        actions: Set<ItemAction> = emptySet(),
    ) {
        chips += FeedItem.Category(
            id = "home:chip:$id",
            title = title,
            backgroundColor = CardColor.None,
            feed = FeedRef(
                id = feedId,
                title = title,
                query = query,
                actions = actions,
            ),
            actions = actions,
        )
    }

    addChip("songs", "Songs", FEED_SONGS, actions = setOf(ItemAction.Play))
    if (hasAlbums) addChip("albums", "Albums", FEED_ALBUMS)
    if (hasArtists) addChip("artists", "Artists", FEED_ARTISTS)
    if (hasLossless) {
        addChip(
            id = "lossless",
            title = "Lossless",
            feedId = FEED_SONGS,
            query = FeedQuery(filters = mapOf("lossless" to listOf(FeedQuery.TOGGLE_TRUE))),
            actions = setOf(ItemAction.Play),
        )
    }
    if (hasLyrics) addChip("lyrics", "With Lyrics", FEED_LYRICS, actions = setOf(ItemAction.Play))
    if (hasGenres) addChip("genres", "Genres", FEED_GENRES)
    if (hasFolders) addChip("folders", "Folders", FEED_FOLDER)

    if (chips.size < 2) return null
    return chips.toSection(
        id = "home:quick-chips",
        title = "",
        layout = SectionLayout.Horizontal(),
    )
}

private suspend fun OfflineExtensionBackend.buildSpeedDialItems(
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
        if (picked.size >= HOME_SPEED_DIAL_LIMIT) return false
        if (!seenIds.add(item.id)) return false
        picked += item
        return true
    }

    suspend fun tryAddTrackOrAlbum(track: IndexedTrack, allowAlbumSubstitution: Boolean) {
        if (picked.size >= HOME_SPEED_DIAL_LIMIT) return
        val signature = "${track.title.trim().lowercase()}|${track.artistNames.trim().lowercase()}"
        val album = track.albumId?.let { albumsById[it] }
        if (album != null && album.id in seenAlbumIds) return
        if (signature in seenTrackSignatures) return

        val preferAlbum = album != null &&
            allowAlbumSubstitution &&
            album.trackCount >= 3 &&
            ((recentAlbumPlayCounts[album.id] ?: 0) >= 2 ||
                (!album.title.equals(track.title, ignoreCase = true) && albumsAdded < 3))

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
        if (picked.size >= HOME_SPEED_DIAL_LIMIT) break
        tryAddTrackOrAlbum(track, allowAlbumSubstitution = true)
    }
    for (track in mostPlayed) {
        if (picked.size >= HOME_SPEED_DIAL_LIMIT) break
        tryAddTrackOrAlbum(track, allowAlbumSubstitution = false)
    }
    // Fill remaining tiles preferring tracks with cover art so Speed Dial stays vibrant.
    val (newestWithArt, newestWithoutArt) = newestTracks.partition {
        it.coverKey != null || it.folderCoverUri != null
    }
    for (track in newestWithArt + newestWithoutArt) {
        if (picked.size >= HOME_SPEED_DIAL_LIMIT) break
        tryAddTrackOrAlbum(track, allowAlbumSubstitution = false)
    }

    return picked
}

private suspend fun OfflineExtensionBackend.buildSpotlightSection(
    allTracks: List<IndexedTrack>,
    allAlbums: List<IndexedAlbum>,
    albumsById: Map<String, IndexedAlbum>,
    artistsById: Map<String, IndexedArtist>,
    cachedArtistImages: Map<String, CachedArtistImage>,
    allPlaylists: List<Playlist>,
    likedPlaylist: Playlist?,
    albumPlayTotals: List<Pair<String, Long>>,
    artistPlayTotals: List<Pair<String, Long>>,
    seed: Long,
): FeedItem.Section? {
    val cards = mutableListOf<FeedItem.Media>()
    val seenIds = hashSetOf<String>()

    fun addCard(item: MediaItem, kicker: String): Boolean {
        if (cards.size >= HOME_SPOTLIGHT_LIMIT) return false
        if (!seenIds.add(item.id)) return false
        cards += FeedItem.Media(
            item = item,
            kicker = kicker,
            tint = CardColor.Auto,
        )
        return true
    }

    // 1. Top played multi-track album
    val topAlbum = albumPlayTotals
        .mapNotNull { albumsById[it.first] }
        .firstOrNull { it.trackCount >= 3 && hasLocalAlbumArt(it) }
        ?: albumPlayTotals.mapNotNull { albumsById[it.first] }.firstOrNull { it.trackCount >= 3 }
    if (topAlbum != null) {
        addCard(controller.toEchoAlbum(topAlbum), kicker = "Heavy Rotation")
    }

    // 2. Top played artist (only when they have artwork/portrait)
    val topArtistEntry = artistPlayTotals
        .mapNotNull { [artistId, plays] -> artistsById[artistId]?.let { it to plays } }
        .firstOrNull { [artist, _] -> hasArtistArt(artist, cachedArtistImages) }
    if (topArtistEntry != null) {
        val [artist, plays] = topArtistEntry
        val echoArtist = controller.toEchoArtist(artist).copy(subtitle = playCountLabel(plays))
        addCard(echoArtist, kicker = "Your Top Artist")
    }

    // 3. Newest multi-track album with art
    val newestAlbum = allAlbums
        .filter { it.trackCount >= 3 && it.id !in seenIds && hasLocalAlbumArt(it) }
        .maxByOrNull { it.addedAtMs }
        ?: allAlbums.filter { it.trackCount >= 3 && it.id !in seenIds }.maxByOrNull { it.addedAtMs }
    if (newestAlbum != null) {
        addCard(controller.toEchoAlbum(newestAlbum), kicker = "Recently Added")
    }

    // 4. Liked Songs or user playlist with >= 3 tracks
    val featuredPlaylist = likedPlaylist?.takeIf { (it.trackCount ?: 0L) >= 3L }
        ?: allPlaylists.firstOrNull { (it.trackCount ?: 0L) >= 3L && it.id !in seenIds }
    if (featuredPlaylist != null) {
        val kicker = if (featuredPlaylist.id == LIKED_PLAYLIST_ID) "Favorites" else "Your Playlist"
        addCard(featuredPlaylist, kicker = kicker)
    }

    // 5. Lossless album spotlight
    val losslessAlbumIds = allTracks
        .filter { it.albumId != null && controller.isLosslessCodec(it.codec) }
        .mapNotNullTo(hashSetOf()) { it.albumId }
    val losslessAlbum = allAlbums
        .filter { it.id in losslessAlbumIds && it.id !in seenIds && it.trackCount >= 3 && hasLocalAlbumArt(it) }
        .shuffled(Random(seed xor SPOTLIGHT_SEED_MASK))
        .firstOrNull()
    if (losslessAlbum != null) {
        addCard(controller.toEchoAlbum(losslessAlbum), kicker = "Lossless Album")
    }

    // 6. Throwback or shuffled album picks to keep Spotlight rich
    val random = Random(seed xor SPOTLIGHT_SEED_MASK)
    val throwbackCandidates = allAlbums
        .filter { album ->
            album.id !in seenIds &&
                album.trackCount >= 3 &&
                hasLocalAlbumArt(album) &&
                album.year != null &&
                album.year in 1950..2019
        }
        .shuffled(random)
    val throwback = throwbackCandidates.firstOrNull()
    if (throwback != null && throwback.year != null) {
        val decade = (throwback.year / 10) * 10
        addCard(controller.toEchoAlbum(throwback), kicker = "Throwback • ${decade}s")
    }

    if (cards.size < 4) {
        val extraAlbums = allAlbums
            .filter { it.id !in seenIds && it.trackCount >= 2 && hasLocalAlbumArt(it) }
            .shuffled(random)
        for (album in extraAlbums) {
            if (cards.size >= HOME_SPOTLIGHT_LIMIT) break
            val kicker = album.year?.takeIf { it in 1900..2099 }?.let { "From $it" } ?: "Album Pick"
            addCard(controller.toEchoAlbum(album), kicker = kicker)
        }
    }

    if (cards.size < 2) return null
    return cards.toSection(
        id = "home:spotlight",
        title = "Picked for You",
        layout = SectionLayout.Horizontal(),
    )
}

private suspend fun OfflineExtensionBackend.buildFeaturedCardedListsSection(
    allAlbums: List<IndexedAlbum>,
    albumPlayTotals: List<Pair<String, Long>>,
    spotlightPrimaryAlbumId: String?,
    likedPlaylist: Playlist?,
    likedIds: List<String>,
    indexedUserPlaylists: List<IndexedPlaylist>,
    userPlaylists: List<Playlist>,
    tracksById: Map<String, IndexedTrack>,
    seed: Long,
): FeedItem.Section? {
    val cards = mutableListOf<FeedItem.Media>()
    val usedIds = hashSetOf<String>()
    val random = Random(seed xor FEATURED_LISTS_SEED_MASK)

    // Slot 1: Standout multi-track album with cover art
    val multiTrackAlbums = allAlbums.filter { it.trackCount >= 4 }
    val withArt = multiTrackAlbums.filter(::hasLocalAlbumArt)
    val pool = withArt.ifEmpty { multiTrackAlbums }
    val playedOrder = albumPlayTotals.map { it.first }
    val preferredAlbum = pool
        .filter { it.id != spotlightPrimaryAlbumId }
        .ifEmpty { pool }
        .let { candidates ->
            val topPlayed = playedOrder.firstNotNullOfOrNull { id -> candidates.firstOrNull { it.id == id } }
            topPlayed ?: candidates.shuffled(random).firstOrNull()
        }

    if (preferredAlbum != null) {
        val albumTracks = controller.database.loadAlbumTracks(preferredAlbum.id)
        if (albumTracks.isNotEmpty()) {
            val echoAlbum = controller.toEchoAlbum(preferredAlbum)
            val kicker = if (preferredAlbum.id in playedOrder.take(3)) "Album on Repeat" else "Album Spotlight"
            cards += buildCardedMediaListCard(
                mediaList = echoAlbum,
                tracks = albumTracks,
                kicker = kicker,
            )
            usedIds += preferredAlbum.id
        }
    }

    // Slot 2: User playlist or Liked Songs with >= 4 tracks, otherwise a second album
    val eligibleUserIdx = indexedUserPlaylists.indexOfFirst { pl ->
        pl.trackIds.count { it in tracksById } >= 4
    }
    if (eligibleUserIdx >= 0) {
        val indexedPl = indexedUserPlaylists[eligibleUserIdx]
        val echoPl = userPlaylists[eligibleUserIdx]
        val plTracks = indexedPl.trackIds.mapNotNull { tracksById[it] }
        cards += buildCardedMediaListCard(
            mediaList = echoPl,
            tracks = plTracks,
            kicker = if (indexedPl.isExternal) "Imported Playlist" else "Your Playlist",
        )
        usedIds += echoPl.id
    } else if (likedPlaylist != null && likedIds.size >= 4) {
        val likedTracks = likedIds.mapNotNull { tracksById[it] }
        cards += buildCardedMediaListCard(
            mediaList = likedPlaylist,
            tracks = likedTracks,
            kicker = "Favorites",
        )
        usedIds += likedPlaylist.id
    } else {
        val secondAlbum = pool
            .filter { it.id !in usedIds }
            .shuffled(random)
            .firstOrNull()
        if (secondAlbum != null) {
            val albumTracks = controller.database.loadAlbumTracks(secondAlbum.id)
            if (albumTracks.isNotEmpty()) {
                cards += buildCardedMediaListCard(
                    mediaList = controller.toEchoAlbum(secondAlbum),
                    tracks = albumTracks,
                    kicker = "Dive Back In",
                )
                usedIds += secondAlbum.id
            }
        }
    }

    if (cards.isEmpty()) return null
    return cards.toSection(
        id = "home:featured-lists",
        title = "In Focus",
        layout = SectionLayout.Grid,
    )
}

private suspend fun OfflineExtensionBackend.buildFeaturedTrackListSection(
    mostPlayed: List<IndexedTrack>,
    playCountsById: Map<String, Long>,
    allTracks: List<IndexedTrack>,
): FeedItem.Section? {
    val topTracks = mostPlayed.take(HOME_MOST_PLAYED_LIMIT)
    if (topTracks.isNotEmpty()) {
        val rows = if (topTracks.size >= 8) 4 else 3
        val echoTracks = controller.toEchoTracks(topTracks).map { tr ->
            val plays = playCountsById[tr.id]
            if (plays != null && plays > 0L) tr.copy(plays = plays) else tr
        }
        return echoTracks.toSection(
            id = "home:most-played",
            title = "Most Played",
            layout = SectionLayout.Horizontal(rows = rows),
            numbered = true,
            more = FeedRef(
                id = FEED_SONGS,
                title = "Most Played",
                query = FeedQuery(sortId = "plays"),
            ),
        )
    }

    val discover = pickDiscoverTracks(allTracks, limit = HOME_MOST_PLAYED_LIMIT)
    if (discover.isEmpty()) return null
    return controller.toEchoTracks(discover).toSection(
        id = "home:quick-picks",
        title = "Quick Picks",
        subtitle = "A mix from your library",
        layout = SectionLayout.Horizontal(rows = if (discover.size >= 8) 4 else 3),
    )
}

private suspend fun OfflineExtensionBackend.buildHomeArtistsSection(
    allArtists: List<IndexedArtist>,
    artistsById: Map<String, IndexedArtist>,
    artistPlayTotals: List<Pair<String, Long>>,
    cachedArtistImages: Map<String, CachedArtistImage>,
    homeShuffleSeed: Long,
): FeedItem.Section? {
    if (allArtists.isEmpty()) return null
    val playedArtists = artistPlayTotals
        .mapNotNull { [artistId, plays] -> artistsById[artistId]?.let { it to plays } }
        .take(HOME_TOP_ARTISTS_LIMIT)
    if (playedArtists.size >= 3) {
        val echoArtists = controller.toEchoArtists(playedArtists.map { it.first })
            .mapIndexed { idx, echoArtist ->
                echoArtist.copy(subtitle = playCountLabel(playedArtists[idx].second))
            }
        return echoArtists.toSection(
            id = "home:top-artists",
            title = "Your Top Artists",
            layout = SectionLayout.Horizontal(),
            numbered = true,
            more = FeedRef(id = FEED_ARTISTS, title = "Artists"),
        )
    }

    val pickArtists = pickHomeArtists(allArtists, cachedArtistImages, homeShuffleSeed)
    return controller.toEchoArtists(pickArtists).toSection(
        id = "home:artists",
        title = "Artists",
        layout = SectionLayout.Horizontal(),
        more = FeedRef(id = FEED_ARTISTS, title = "Artists"),
    )
}

private suspend fun OfflineExtensionBackend.buildHomeExplorePostersSection(
    allTracks: List<IndexedTrack>,
    taxonomies: OfflineDatabase.LibraryTaxonomies,
    losslessTracks: List<IndexedTrack>,
    lyricsTracks: List<IndexedTrack>,
    mostPlayed: List<IndexedTrack>,
    usedCoverKeys: MutableSet<String>,
): FeedItem.Section? {
    val posters = mutableListOf<FeedItem.Category>()

    if (losslessTracks.isNotEmpty() && posters.size < HOME_EXPLORE_POSTERS_LIMIT) {
        posters += exploreCategory(
            id = "home:explore:lossless",
            title = "Lossless",
            count = losslessTracks.size,
            cover = pickSampleCover(losslessTracks, usedCoverKeys),
            backgroundColor = CardColor.Auto,
            feedId = FEED_SONGS,
            query = FeedQuery(filters = mapOf("lossless" to listOf(FeedQuery.TOGGLE_TRUE))),
            posterStyle = true,
        )
    }

    if (lyricsTracks.isNotEmpty() && posters.size < HOME_EXPLORE_POSTERS_LIMIT) {
        posters += exploreCategory(
            id = "home:explore:lyrics",
            title = "With Lyrics",
            count = lyricsTracks.size,
            cover = pickSampleCover(lyricsTracks, usedCoverKeys),
            backgroundColor = CardColor.Auto,
            feedId = FEED_LYRICS,
            posterStyle = true,
        )
    }

    if (mostPlayed.isNotEmpty() && posters.size < HOME_EXPLORE_POSTERS_LIMIT) {
        posters += exploreCategory(
            id = "home:explore:most-played",
            title = "Top Played",
            count = mostPlayed.size,
            cover = pickSampleCover(mostPlayed, usedCoverKeys),
            backgroundColor = CardColor.Auto,
            feedId = FEED_SONGS,
            query = FeedQuery(sortId = "plays"),
            posterStyle = true,
        )
    }

    for (origin in taxonomies.origins.sortedByDescending { it.trackCount }.take(3)) {
        if (posters.size >= HOME_EXPLORE_POSTERS_LIMIT) break
        val originTracks = allTracks.filter { it.origin?.extensionId == origin.extensionId }
        posters += exploreCategory(
            id = "home:explore:origin:${origin.extensionId}",
            title = origin.extensionName,
            count = origin.trackCount,
            cover = pickSampleCover(originTracks, usedCoverKeys),
            backgroundColor = CardColor.Auto,
            feedId = FEED_SONGS,
            query = FeedQuery(filters = mapOf("origin" to listOf(origin.extensionId))),
            posterStyle = true,
        )
    }

    val decades = buildDecadeCategories(allTracks, usedCoverKeys, posterStyle = true)
    for (decade in decades) {
        if (posters.size >= HOME_EXPLORE_POSTERS_LIMIT) break
        posters += decade.copy(id = "home:${decade.id}")
    }

    if (posters.isEmpty()) return null
    return posters.toSection(
        id = "home:explore",
        title = "Browse Your Library",
        layout = SectionLayout.Horizontal(),
    )
}

private suspend fun OfflineExtensionBackend.buildHomeGenresGridSection(
    allTracks: List<IndexedTrack>,
    topGenres: List<IndexedGenreSummary>,
    usedCoverKeys: MutableSet<String>,
): FeedItem.Section? {
    if (topGenres.size < 2) return null
    val tracksByGenre = groupTracksByGenre(allTracks)
    val categories = topGenres.take(HOME_GENRES_GRID_LIMIT).map { genre ->
        val cover = pickSampleCover(tracksByGenre[genre.name.lowercase()].orEmpty(), usedCoverKeys)
        genreToCategory(genre, sampleCover = cover)
    }
    return categories.toSection(
        id = "home:genres",
        title = "Genres",
        layout = SectionLayout.Grid,
        more = if (topGenres.size > HOME_GENRES_GRID_LIMIT) {
            FeedRef(id = FEED_GENRES, title = "Genres")
        } else {
            null
        },
    )
}

private fun pickHomeAlbums(
    allAlbums: List<IndexedAlbum>,
    seed: Long,
): List<IndexedAlbum> {
    val random = Random(seed)
    val (withArt, withoutArt) = allAlbums.partition(::hasLocalAlbumArt)
    return (withArt.shuffled(random) + withoutArt.shuffled(random))
        .take(HOME_ALBUMS_LIMIT)
}

private fun pickHomeArtists(
    allArtists: List<IndexedArtist>,
    cachedImages: Map<String, CachedArtistImage>,
    seed: Long,
): List<IndexedArtist> {
    val random = Random(seed xor ARTISTS_SEED_MASK)
    val (withArt, withoutArt) = allArtists.partition { hasArtistArt(it, cachedImages) }
    val rankedWithArt = withArt
        .sortedByDescending { it.trackCount }
        .take(HOME_ARTISTS_LIMIT * 2)
        .shuffled(random)
    val fallback = withoutArt
        .sortedByDescending { it.trackCount }
        .take(HOME_ARTISTS_LIMIT)
    return (rankedWithArt + fallback).take(HOME_ARTISTS_LIMIT)
}

private suspend fun OfflineExtensionBackend.buildForgottenGemsSection(
    allTracks: List<IndexedTrack>,
    topTrackIds: List<String>,
    recentlyPlayed: List<IndexedTrack>,
    homeShuffleSeed: Long,
): FeedItem.Section? {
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
        return controller.toEchoTracks(unplayed).toSection(
            id = "home:forgotten-gems",
            title = "Forgotten Gems",
            subtitle = "Songs you haven't played yet",
            layout = SectionLayout.Horizontal(rows = 3),
        )
    }
    if (allTracks.size <= HOME_MOST_PLAYED_LIMIT) return null
    val rediscover = allTracks.shuffled(random).take(HOME_FORGOTTEN_GEMS_LIMIT)
    return controller.toEchoTracks(rediscover).toSection(
        id = "home:rediscover",
        title = "Rediscover",
        subtitle = "Deep cuts from your library",
        layout = SectionLayout.Horizontal(rows = 3),
    )
}

private fun hasLocalAlbumArt(album: IndexedAlbum): Boolean =
    album.coverKey != null || album.folderCoverUri != null

private fun hasArtistArt(
    artist: IndexedArtist,
    cachedImages: Map<String, CachedArtistImage>,
): Boolean = artist.coverKey != null ||
    artist.folderCoverUri != null ||
    cachedImages[artist.id]?.let { it.coverKey != null || !it.imageUrl.isNullOrBlank() } == true

internal fun computeAlbumPlayTotals(
    allTracks: List<IndexedTrack>,
    playCountsById: Map<String, Long>,
): List<Pair<String, Long>> {
    if (playCountsById.isEmpty()) return emptyList()
    val totals = hashMapOf<String, Long>()
    for (track in allTracks) {
        val albumId = track.albumId ?: continue
        val plays = playCountsById[track.id] ?: continue
        if (plays > 0L) totals[albumId] = (totals[albumId] ?: 0L) + plays
    }
    return totals.entries
        .sortedByDescending { it.value }
        .map { it.key to it.value }
}

internal fun computeArtistPlayTotals(
    allTracks: List<IndexedTrack>,
    playCountsById: Map<String, Long>,
): List<Pair<String, Long>> {
    if (playCountsById.isEmpty()) return emptyList()
    val totals = hashMapOf<String, Long>()
    for (track in allTracks) {
        val plays = playCountsById[track.id] ?: continue
        if (plays <= 0L) continue
        val seenArtistIds = hashSetOf<String>()
        for (artist in track.artists) {
            if (seenArtistIds.add(artist.id)) {
                totals[artist.id] = (totals[artist.id] ?: 0L) + plays
            }
        }
    }
    return totals.entries
        .sortedByDescending { it.value }
        .map { it.key to it.value }
}

internal fun playCountLabel(plays: Long): String =
    "$plays ${if (plays == 1L) "play" else "plays"}"

package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.SectionLayout
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.models.toFeedPage
import dev.brahmkshatriya.echo.models.toSection
import kotlin.random.Random

// ---- Media Detail Loaders ----

internal suspend fun OfflineExtensionBackend.loadTrack(partial: Track): Track {
    val indexed = controller.resolveTrackOrAdHoc(partial) ?: return partial
    return controller.toEchoTrack(indexed)
}

internal suspend fun OfflineExtensionBackend.trackRelatedPage(
    track: Track,
    cursor: String?,
): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    val indexed = controller.database.getTrack(track.id) ?: return emptyList<FeedItem>().toFeedPage()
    val items = mutableListOf<FeedItem>()

    val albumId = indexed.albumId
    if (albumId != null) {
        val albumTracks = controller.database.loadAlbumTracks(albumId).filter { it.id != indexed.id }
        if (albumTracks.isNotEmpty()) {
            val slice = albumTracks.take(12)
            items += controller.toEchoTracks(slice).toSection(
                id = "track:more-album",
                title = "More from ${indexed.albumTitle ?: "this album"}",
                layout = if (slice.size <= 4) SectionLayout.Vertical else SectionLayout.Horizontal(rows = 4),
            )
        }
    }
    val allTracks = controller.database.loadAllTracks()
    val primaryArtist = indexed.artists.firstOrNull()
    val artistIds = indexed.artists.mapTo(hashSetOf()) { it.id }
    if (primaryArtist != null) {
        val artistTracks = allTracks
            .filter { t -> t.id != indexed.id && t.artists.any { it.id == primaryArtist.id } }
            .take(12)
        if (artistTracks.isNotEmpty()) {
            items += controller.toEchoTracks(artistTracks).toSection(
                id = "track:more-artist",
                title = "More by ${primaryArtist.name}",
                layout = if (artistTracks.size <= 4) SectionLayout.Vertical else SectionLayout.Horizontal(rows = 4),
                more = FeedRef(
                    id = FEED_ARTIST_TRACKS,
                    title = "Songs by ${primaryArtist.name}",
                    extras = mapOf("artistId" to primaryArtist.id),
                ),
            )
        }
    }
    val trackGenres = indexed.genres.mapTo(hashSetOf()) { it.lowercase() }
    if (trackGenres.isNotEmpty()) {
        val similarTracks = allTracks
            .filter { candidate ->
                candidate.id != indexed.id &&
                    (albumId == null || candidate.albumId != albumId) &&
                    candidate.artists.none { it.id in artistIds } &&
                    candidate.genres.any { it.lowercase() in trackGenres }
            }
            .take(12)
        if (similarTracks.isNotEmpty()) {
            items += controller.toEchoTracks(similarTracks).toSection(
                id = "track:similar",
                title = "Similar Songs",
                layout = if (similarTracks.size <= 4) SectionLayout.Vertical else SectionLayout.Horizontal(rows = 4),
            )
        }
    }
    return items.toFeedPage()
}

internal suspend fun OfflineExtensionBackend.loadAlbum(partial: Album): Album {
    val indexed = controller.database.getAlbum(partial.id) ?: return partial
    return controller.toEchoAlbum(indexed)
}

internal suspend fun OfflineExtensionBackend.albumTracksPage(
    album: Album,
    cursor: String?,
): FeedPage<Track> {
    val tracks = controller.database.loadAlbumTracks(album.id)
    val (slice, nextCursor) = slicePage(tracks, cursor, pageSize = 100)
    return controller.toEchoTracks(slice).toFeedPage(nextCursor = nextCursor)
}

internal suspend fun OfflineExtensionBackend.albumRelatedPage(
    album: Album,
    cursor: String?,
): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    val indexed = controller.database.getAlbum(album.id) ?: return emptyList<FeedItem>().toFeedPage()
    val allAlbums = controller.database.loadAllAlbums()
    val items = mutableListOf<FeedItem>()

    val primaryArtist = indexed.artists.firstOrNull()
    val shownAlbumIds = hashSetOf(indexed.id)
    if (primaryArtist != null) {
        val otherAlbums = allAlbums
            .filter { a -> a.id != indexed.id && a.artists.any { it.id == primaryArtist.id } }
            .sortedByDescending { it.year ?: 0 }
        if (otherAlbums.isNotEmpty()) {
            otherAlbums.forEach { shownAlbumIds += it.id }
            items += controller.toEchoAlbums(otherAlbums).toSection(
                id = "album:more-by-artist",
                title = "More by ${primaryArtist.name}",
            )
        }
    }

    val albumTracks = controller.database.loadAlbumTracks(indexed.id)
    val primaryGenre = albumTracks
        .flatMap { it.genres }
        .groupingBy { it }
        .eachCount()
        .maxByOrNull { it.value }
        ?.key
    if (primaryGenre != null) {
        val allTracks = controller.database.loadAllTracks()
        val matchingAlbumIds = allTracks
            .filter { t ->
                t.albumId != null &&
                    t.albumId !in shownAlbumIds &&
                    t.genres.any { it.equals(primaryGenre, ignoreCase = true) }
            }
            .mapNotNullTo(hashSetOf()) { it.albumId }
        val genreAlbums = allAlbums
            .filter { it.id in matchingAlbumIds }
            .sortedByDescending { it.year ?: 0 }
            .take(10)
        if (genreAlbums.isNotEmpty()) {
            items += controller.toEchoAlbums(genreAlbums).toSection(
                id = "album:more-in-genre",
                title = "More in $primaryGenre",
                more = FeedRef(
                    id = FEED_GENRE,
                    title = primaryGenre,
                    extras = mapOf("genre" to primaryGenre),
                ),
            )
        }
    }

    return items.toFeedPage()
}

internal suspend fun OfflineExtensionBackend.loadArtist(partial: Artist): Artist {
    val indexed = controller.database.getArtist(partial.id) ?: return partial
    return controller.toEchoArtist(indexed)
}

internal suspend fun OfflineExtensionBackend.artistFeedPage(
    artist: Artist,
    cursor: String?,
): FeedPage<FeedItem> {
    if (cursor != null) return emptyList<FeedItem>().toFeedPage()
    val allTracks = controller.database.loadAllTracks()
    val playCounts = loadPlayCounts()
    val rawArtistTracks = tracksForArtist(allTracks, artist.id)
    val hasPlayHistory = rawArtistTracks.any { (playCounts[it.id] ?: 0L) > 0L }
    val artistTracks = if (hasPlayHistory) {
        rawArtistTracks.sortedWith(
            compareByDescending<IndexedTrack> { playCounts[it.id] ?: 0L }
                .thenBy { it.sortTitle },
        )
    } else {
        rawArtistTracks.sortedBy { it.sortTitle }
    }
    val artistAlbums = controller.database.loadAllAlbums()
        .filter { a -> a.artists.any { it.id == artist.id } }
        .sortedByDescending { it.year ?: 0 }

    val items = mutableListOf<FeedItem>()
    if (artistTracks.isNotEmpty()) {
        val slice = artistTracks.take(16)
        val echoTracks = controller.toEchoTracks(slice).map { tr ->
            val plays = playCounts[tr.id]
            if (plays != null && plays > 0L) tr.copy(plays = plays) else tr
        }
        items += echoTracks.toSection(
            id = "artist:songs",
            title = if (hasPlayHistory) "Top Songs" else "Songs",
            layout = if (slice.size <= 5) SectionLayout.Vertical else SectionLayout.Horizontal(rows = 4),
            numbered = hasPlayHistory,
            more = if (artistTracks.size > slice.size) {
                FeedRef(
                    id = FEED_ARTIST_TRACKS,
                    title = "Songs by ${artist.name}",
                    extras = mapOf("artistId" to artist.id),
                )
            } else {
                null
            },
        )
    }
    if (artistAlbums.size == 1 && artistAlbums[0].trackCount >= 3) {
        val soloAlbum = artistAlbums[0]
        val soloTracks = controller.database.loadAlbumTracks(soloAlbum.id)
        if (soloTracks.isNotEmpty()) {
            items += listOf(
                buildCardedMediaListCard(
                    mediaList = controller.toEchoAlbum(soloAlbum),
                    tracks = soloTracks,
                    kicker = soloAlbum.year?.let { "Album • $it" } ?: "Album",
                ),
            ).toSection(
                id = "artist:albums",
                title = "Album",
                layout = SectionLayout.Grid,
            )
        }
    } else if (artistAlbums.isNotEmpty()) {
        items += controller.toEchoAlbums(artistAlbums).toSection(
            id = "artist:albums",
            title = "Albums",
        )
    }

    val artistGenres = rawArtistTracks
        .flatMap { it.genres }
        .mapTo(hashSetOf()) { it.lowercase() }
    if (artistGenres.isNotEmpty()) {
        val overlapCounts = hashMapOf<String, Int>()
        for (track in allTracks) {
            val shared = track.genres.count { it.lowercase() in artistGenres }
            if (shared == 0) continue
            for (ref in track.artists) {
                if (ref.id != artist.id) {
                    overlapCounts[ref.id] = (overlapCounts[ref.id] ?: 0) + shared
                }
            }
        }
        if (overlapCounts.isNotEmpty()) {
            val artistsById = controller.database.loadArtistsById()
            val similarArtists = overlapCounts.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Int>> { it.value }
                        .thenByDescending { artistsById[it.key]?.trackCount ?: 0 },
                )
                .mapNotNull { artistsById[it.key] }
                .take(10)
            if (similarArtists.isNotEmpty()) {
                items += controller.toEchoArtists(similarArtists).toSection(
                    id = "artist:similar",
                    title = "Similar in Your Library",
                    layout = SectionLayout.Horizontal(),
                )
            }
        }
    }
    return items.toFeedPage()
}

// ---- Playlists & Editing ----

internal suspend fun OfflineExtensionBackend.loadPlaylist(partial: Playlist): Playlist {
    if (partial.id == LIKED_PLAYLIST_ID) {
        val likedIds = controller.database.listLikedTrackIds()
        val tracksById = controller.database.getTracksByIds(likedIds)
        return buildLikedPlaylist(tracksById, likedIds) ?: Playlist(
            id = LIKED_PLAYLIST_ID,
            title = "Liked Songs",
            subtitle = "0 songs",
            isEditable = false,
            isPrivate = true,
            actions = setOf(ItemAction.Play, ItemAction.Radio),
        )
    }
    val indexed = controller.database.getPlaylist(partial.id) ?: return partial
    val tracksById = controller.database.getTracksByIds(indexed.trackIds)
    return controller.toEchoPlaylist(indexed, tracksById)
}

internal suspend fun OfflineExtensionBackend.playlistTracksPage(
    playlist: Playlist,
    cursor: String?,
): FeedPage<Track> {
    val trackIds = resolvePlaylistTrackIds(playlist.id)
    val tracksById = controller.database.getTracksByIds(trackIds)
    val ordered = trackIds.mapNotNull { tracksById[it] }
    val (slice, nextCursor) = slicePage(ordered, cursor, pageSize = 100)
    return controller.toEchoTracks(slice).toFeedPage(nextCursor = nextCursor)
}

internal suspend fun OfflineExtensionBackend.editablePlaylists(track: Track?): List<Pair<Playlist, Boolean>> {
    val playlists = controller.database.listPlaylists().filterNot { it.isExternal }
    val neededIds = playlists.flatMapTo(hashSetOf()) { it.trackIds }
    val tracksById = controller.database.getTracksByIds(neededIds)
    return playlists.map { indexed ->
        val echoPlaylist = controller.toEchoPlaylist(indexed, tracksById)
        val contains = track != null && track.id in indexed.trackIds
        echoPlaylist to contains
    }
}

internal suspend fun OfflineExtensionBackend.createPlaylist(title: String, description: String?): Playlist {
    val created = controller.database.createPlaylist(title, description)
    return controller.toEchoPlaylist(created, emptyMap())
}

internal suspend fun OfflineExtensionBackend.deletePlaylist(playlist: Playlist) {
    if (playlist.id == LIKED_PLAYLIST_ID) {
        throw EchoError.NotSupported.asException("Liked Songs cannot be deleted")
    }
    requireMutablePlaylist(playlist.id, action = "Deleting")
    controller.database.deletePlaylist(playlist.id)
}

internal suspend fun OfflineExtensionBackend.editPlaylistMetadata(
    playlist: Playlist,
    title: String,
    description: String?,
) {
    if (playlist.id == LIKED_PLAYLIST_ID) {
        throw EchoError.NotSupported.asException("Liked Songs cannot be renamed")
    }
    requireMutablePlaylist(playlist.id, action = "Editing")
    controller.database.updatePlaylistMetadata(playlist.id, title, description)
}

internal suspend fun OfflineExtensionBackend.addTracksToPlaylist(
    playlist: Playlist,
    index: Int,
    newTracks: List<Track>,
) {
    if (playlist.id == LIKED_PLAYLIST_ID) {
        for (t in newTracks) controller.database.setTrackLiked(t.id, liked = true)
        return
    }
    val target = requireMutablePlaylist(playlist.id, action = "Editing")
    val existing = target?.trackIds.orEmpty().toMutableList()
    val insertAt = index.coerceIn(0, existing.size)
    existing.addAll(insertAt, newTracks.map { it.id })
    controller.database.replacePlaylistTracks(playlist.id, existing)
}

internal suspend fun OfflineExtensionBackend.removeTracksFromPlaylist(
    playlist: Playlist,
    indices: List<Int>,
) {
    if (playlist.id == LIKED_PLAYLIST_ID) {
        val rawLikedIds = controller.database.listLikedTrackIds()
        val liveTracksById = controller.database.getTracksByIds(rawLikedIds)
        val likedIds = rawLikedIds.filter { it in liveTracksById }
        indices.mapNotNull { likedIds.getOrNull(it) }.forEach { id ->
            controller.database.setTrackLiked(id, liked = false)
        }
        return
    }
    val target = requireMutablePlaylist(playlist.id, action = "Editing")
    val rawIds = target?.trackIds.orEmpty()
    val liveTracksById = controller.database.getTracksByIds(rawIds)
    val existing = rawIds.filter { it in liveTracksById }
    val dropSet = indices.toSet()
    val next = existing.filterIndexed { idx, _ -> idx !in dropSet }
    controller.database.replacePlaylistTracks(playlist.id, next)
}

internal suspend fun OfflineExtensionBackend.movePlaylistTrack(
    playlist: Playlist,
    fromIndex: Int,
    toIndex: Int,
) {
    if (playlist.id == LIKED_PLAYLIST_ID) return
    val target = requireMutablePlaylist(playlist.id, action = "Editing")
    val rawIds = target?.trackIds.orEmpty()
    val liveTracksById = controller.database.getTracksByIds(rawIds)
    val existing = rawIds.filterTo(mutableListOf()) { it in liveTracksById }
    if (fromIndex !in existing.indices || toIndex !in existing.indices) return
    val moved = existing.removeAt(fromIndex)
    existing.add(toIndex, moved)
    controller.database.replacePlaylistTracks(playlist.id, existing)
}

private suspend fun OfflineExtensionBackend.requireMutablePlaylist(
    playlistId: String,
    action: String,
): IndexedPlaylist? {
    val existing = controller.database.getPlaylist(playlistId)
    val external = existing?.externalSource
    if (external != null) {
        throw EchoError.NotSupported.asException(
            "$action external .${external.format} playlists is not supported yet",
        )
    }
    return existing
}

private suspend fun OfflineExtensionBackend.resolvePlaylistTrackIds(playlistId: String): List<String> =
    if (playlistId == LIKED_PLAYLIST_ID) {
        controller.database.listLikedTrackIds()
    } else {
        controller.database.getPlaylist(playlistId)?.trackIds.orEmpty()
    }

// ---- Smart Local Radio ----

internal fun createOfflineRadio(item: Actionable): Radio {
    val seedKind = when (item) {
        is Track -> "track"
        is Album -> "album"
        is Artist -> "artist"
        is Playlist -> "playlist"
        is FeedItem.Category -> "category"
        else -> "library"
    }
    val baseTitle = item.title?.takeIf { it.isNotBlank() } ?: "Local"
    val cover = when (item) {
        is Track -> item.cover
        is Album -> item.cover
        is Artist -> item.cover
        is Playlist -> item.cover
        is FeedItem.Category -> item.image?.source
        else -> null
    }
    val seedRng = Random.nextLong().toString()
    val extraMap = buildMap {
        put("seedKind", seedKind)
        put("seedId", item.id)
        put("rng", seedRng)
        if (item is FeedItem.Category) {
            item.feed?.extras?.get("genre")?.let { put("genre", it) }
            item.feed?.extras?.get("path")?.let { put("path", it) }
        }
    }
    return Radio(
        id = "offline:radio:$seedKind:${item.id}:$seedRng",
        title = "$baseTitle Radio",
        subtitle = "Local mix",
        cover = cover,
        actions = setOf(ItemAction.Play),
        extras = extraMap,
    )
}

internal suspend fun OfflineExtensionBackend.radioTracksPage(
    station: Radio,
    cursor: String?,
): FeedPage<Track> {
    val allTracks = controller.database.loadAllTracks()
    if (allTracks.isEmpty()) return emptyList<Track>().toFeedPage()

    val rngSeed = station.extras["rng"]?.toLongOrNull() ?: station.id.hashCode().toLong()
    val rng = Random(rngSeed)
    val ordered = buildRadioTrackPool(allTracks, station, rng)
    val (slice, nextCursor) = slicePage(ordered, cursor, pageSize = 50)
    return controller.toEchoTracks(slice).toFeedPage(nextCursor = nextCursor)
}

private suspend fun OfflineExtensionBackend.buildRadioTrackPool(
    allTracks: List<IndexedTrack>,
    station: Radio,
    rng: Random,
): List<IndexedTrack> {
    val kind = station.extras["seedKind"]
    val seedId = station.extras["seedId"].orEmpty()
    val primary = mutableListOf<IndexedTrack>()
    val secondary = mutableListOf<IndexedTrack>()

    when (kind) {
        "track" -> seedTrackRadio(allTracks, seedId, rng, primary)
        "album" -> seedAlbumRadio(allTracks, seedId, rng, primary, secondary)
        "artist" -> seedArtistRadio(allTracks, seedId, rng, primary, secondary)
        "playlist" -> seedPlaylistRadio(allTracks, seedId, rng, primary, secondary)
        "category" -> seedCategoryRadio(allTracks, station, rng, primary)
    }

    val usedIds = (primary + secondary).mapTo(hashSetOf()) { it.id }
    val remainder = allTracks.filter { it.id !in usedIds }.shuffled(rng)
    return (primary + secondary + remainder).take(150)
}

private fun seedTrackRadio(
    allTracks: List<IndexedTrack>,
    seedId: String,
    rng: Random,
    primary: MutableList<IndexedTrack>,
) {
    val seed = allTracks.firstOrNull { it.id == seedId } ?: return
    val seedArtistIds = seed.artists.mapTo(hashSetOf()) { it.id }
    val seedGenres = seed.genres.mapTo(hashSetOf()) { it.lowercase() }
    primary += seed
    primary += allTracks.filter { t ->
        t.id != seed.id && (
            t.artists.any { it.id in seedArtistIds } ||
                t.genres.any { it.lowercase() in seedGenres } ||
                (seed.albumId != null && t.albumId == seed.albumId)
            )
    }.shuffled(rng)
}

private fun seedAlbumRadio(
    allTracks: List<IndexedTrack>,
    seedId: String,
    rng: Random,
    primary: MutableList<IndexedTrack>,
    secondary: MutableList<IndexedTrack>,
) {
    val albumTracks = allTracks.filter { it.albumId == seedId }
    val artistIds = albumTracks.flatMap { it.artists }.mapTo(hashSetOf()) { it.id }
    val genres = albumTracks.flatMap { it.genres }.mapTo(hashSetOf()) { it.lowercase() }
    primary += albumTracks.shuffled(rng)
    secondary += allTracks.filter { t ->
        t.albumId != seedId && (
            t.artists.any { it.id in artistIds } ||
                t.genres.any { it.lowercase() in genres }
            )
    }.shuffled(rng)
}

private fun seedArtistRadio(
    allTracks: List<IndexedTrack>,
    seedId: String,
    rng: Random,
    primary: MutableList<IndexedTrack>,
    secondary: MutableList<IndexedTrack>,
) {
    val artistTracks = tracksForArtist(allTracks, seedId)
    val artistTrackIds = artistTracks.mapTo(hashSetOf()) { it.id }
    val genres = artistTracks.flatMap { it.genres }.mapTo(hashSetOf()) { it.lowercase() }
    primary += artistTracks.shuffled(rng)
    secondary += allTracks.filter { t ->
        t.id !in artistTrackIds && t.genres.any { it.lowercase() in genres }
    }.shuffled(rng)
}

private suspend fun OfflineExtensionBackend.seedPlaylistRadio(
    allTracks: List<IndexedTrack>,
    seedId: String,
    rng: Random,
    primary: MutableList<IndexedTrack>,
    secondary: MutableList<IndexedTrack>,
) {
    val ids = resolvePlaylistTrackIds(seedId).toSet()
    val plTracks = allTracks.filter { it.id in ids }
    val genres = plTracks.flatMap { it.genres }.mapTo(hashSetOf()) { it.lowercase() }
    primary += plTracks.shuffled(rng)
    secondary += allTracks.filter { t ->
        t.id !in ids && t.genres.any { it.lowercase() in genres }
    }.shuffled(rng)
}

private fun OfflineExtensionBackend.seedCategoryRadio(
    allTracks: List<IndexedTrack>,
    station: Radio,
    rng: Random,
    primary: MutableList<IndexedTrack>,
) {
    val genre = station.extras["genre"]
    val path = station.extras["path"]
    if (genre != null) {
        primary += tracksForGenre(allTracks, genre).shuffled(rng)
    } else if (path != null) {
        primary += controller.tracksUnderFolder(allTracks, path).shuffled(rng)
    }
}

// ---- Lyrics ----

internal suspend fun OfflineExtensionBackend.lyricsForTrack(
    track: Track,
    cursor: String?,
): FeedPage<Lyrics> {
    if (cursor != null) return emptyList<Lyrics>().toFeedPage()
    val direct = controller.loadTrackLyrics(track)
    if (direct.isNotEmpty()) return direct.toFeedPage()

    val normalizedTitle = track.title.trim().lowercase()
    val primaryArtist = track.artists.firstOrNull()?.name?.trim()?.lowercase()
    if (normalizedTitle.isEmpty()) return emptyList<Lyrics>().toFeedPage()

    val candidate = controller.database.findTracksByTitleArtist(
        title = normalizedTitle,
        artist = primaryArtist,
        requireLyrics = true,
        limit = 5,
    ).firstOrNull() ?: return emptyList<Lyrics>().toFeedPage()
    return controller.loadTrackLyrics(candidate.id).toFeedPage()
}

package dev.brahmkshatriya.echo.offline.storage

import dev.brahmkshatriya.echo.dsl.EchoDatabase
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.write
import dev.brahmkshatriya.echo.models.DbFilter
import dev.brahmkshatriya.echo.models.DbOrderBy
import dev.brahmkshatriya.echo.models.DbQuery
import dev.brahmkshatriya.echo.models.DbSchema
import dev.brahmkshatriya.echo.models.DbValue
import dev.brahmkshatriya.echo.models.dbRow
import dev.brahmkshatriya.echo.models.dbSchema
import dev.brahmkshatriya.echo.models.getLong
import dev.brahmkshatriya.echo.models.getString
import dev.brahmkshatriya.echo.models.getStringOrNull
import dev.brahmkshatriya.echo.offline.CachedArtistImage
import dev.brahmkshatriya.echo.offline.CachedOnlineCover
import dev.brahmkshatriya.echo.offline.IndexedAlbum
import dev.brahmkshatriya.echo.offline.IndexedArtist
import dev.brahmkshatriya.echo.offline.IndexedGenreSummary
import dev.brahmkshatriya.echo.offline.IndexedOriginSummary
import dev.brahmkshatriya.echo.offline.IndexedPlaylist
import dev.brahmkshatriya.echo.offline.IndexedTrack
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

private val OfflineStoreJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

internal fun offlineNowMs(): Long = Clock.System.now().toEpochMilliseconds()

private const val DB_NAME = "offline_library"
private const val TABLE_KV = "kv"
private const val TABLE_ROOTS = "roots"
private const val TABLE_TRACKS = "tracks"
private const val TABLE_ALBUMS = "albums"
private const val TABLE_ARTISTS = "artists"
private const val TABLE_PLAYLISTS = "playlists"
private const val TABLE_LIKES = "likes"
private const val TABLE_ARTIST_IMAGES = "artist_images"
private const val TABLE_ONLINE_COVERS = "online_covers"
private const val TABLE_PLAY_HISTORY = "play_history"

private val OFFLINE_DB_SCHEMA: DbSchema = dbSchema(version = 2) {
    table(TABLE_KV) {
        text("k")
        text("v")
        primaryKey("k")
    }
    table(TABLE_ROOTS) {
        text("id")
        integer("added_at_ms")
        text("payload_json")
        primaryKey("id")
        index("idx_roots_added", "added_at_ms")
    }
    table(TABLE_TRACKS) {
        text("id")
        text("root_id")
        text("sort_title")
        text("album_id", nullable = true)
        text("payload_json")
        text("title_lower")
        text("artist_lower")
        text("search_text")
        integer("added_at_ms")
        boolean("has_lyrics")
        primaryKey("id")
        index("idx_tracks_root", "root_id")
        index("idx_tracks_album", "album_id")
        index("idx_tracks_sort", "sort_title")
        index("idx_tracks_title_lower", "title_lower")
        index("idx_tracks_added", "added_at_ms")
        index("idx_tracks_lyrics", "has_lyrics")
    }
    table(TABLE_ALBUMS) {
        text("id")
        text("sort_title")
        text("payload_json")
        text("search_text")
        primaryKey("id")
        index("idx_albums_sort", "sort_title")
    }
    table(TABLE_ARTISTS) {
        text("id")
        text("sort_name")
        text("payload_json")
        text("search_text")
        primaryKey("id")
        index("idx_artists_sort", "sort_name")
    }
    table(TABLE_PLAYLISTS) {
        text("id")
        integer("updated_at_ms")
        text("payload_json")
        primaryKey("id")
        index("idx_playlists_updated", "updated_at_ms")
    }
    table(TABLE_LIKES) {
        text("track_id")
        integer("liked_at_ms")
        primaryKey("track_id")
        index("idx_likes_time", "liked_at_ms")
    }
    table(TABLE_ARTIST_IMAGES) {
        text("artist_id")
        text("payload_json")
        primaryKey("artist_id")
    }
    table(TABLE_ONLINE_COVERS) {
        text("target_key")
        text("payload_json")
        primaryKey("target_key")
    }
    table(TABLE_PLAY_HISTORY) {
        text("track_id")
        integer("last_played_ms")
        integer("play_count")
        primaryKey("track_id")
        index("idx_history_last_played", "last_played_ms")
    }
}

/**
 * Persistent local-library index backed directly by Echo's host-provided SQLite database
 * ([EchoStorage.openDatabase]), with lazy in-memory caching for fast repeated reads.
 */
class OfflineDatabase(
    private val storage: EchoStorage,
) {
    private val lock = Mutex()
    private var db: EchoDatabase? = null
    private var playlistCounter = 0L

    private var rootsLoaded = false
    private val roots = linkedMapOf<String, MusicRoot>()

    private var catalogLoaded = false
    private val tracksMap = linkedMapOf<String, IndexedTrack>()
    private var sortedTracksCache: List<IndexedTrack>? = null
    private var tracksByIdCache: Map<String, IndexedTrack>? = null
    private var tracksByCoverKeyCache: Map<String, IndexedTrack>? = null
    private var albums: List<IndexedAlbum> = emptyList()
    private var albumsById: Map<String, IndexedAlbum> = emptyMap()
    private var artists: List<IndexedArtist> = emptyList()
    private var artistsById: Map<String, IndexedArtist> = emptyMap()

    private var playlistsLoaded = false
    private val playlists = linkedMapOf<String, IndexedPlaylist>()

    private var likedLoaded = false
    private val likedOrder = mutableListOf<String>()
    private val likedSet = hashSetOf<String>()

    private var artistImagesLoaded = false
    private val artistImages = linkedMapOf<String, CachedArtistImage>()

    private var onlineCoversLoaded = false
    private val onlineCovers = linkedMapOf<String, CachedOnlineCover>()

    private var historyLoaded = false
    private val recentPlayedIds = mutableListOf<String>()
    private val playCounts = linkedMapOf<String, Long>()

    private val kvMap = linkedMapOf<String, String>()
    private val kvMissing = hashSetOf<String>()

    suspend fun close() {
        val locked = lock.tryLock()
        val toClose = try {
            db.also { db = null }
        } finally {
            if (locked) lock.unlock()
        }
        runCatchingNonCancellation { toClose?.close() }
    }

    // ---- Key-value metadata ----

    suspend fun getMeta(key: String): String? = lock.withLock {
        kvMap[key]?.let { return@withLock it }
        if (key in kvMissing) return@withLock null
        val loaded = ensureDbLocked().get(TABLE_KV, DbValue.Text(key))?.getStringOrNull("v")
        if (loaded != null) {
            kvMap[key] = loaded
        } else {
            kvMissing += key
        }
        loaded
    }

    suspend fun putMeta(key: String, value: String) = lock.withLock {
        ensureDbLocked().write {
            put(TABLE_KV) {
                text("k", key)
                text("v", value)
            }
        }
        kvMap[key] = value
        kvMissing.remove(key)
    }

    // ---- Roots ----

    suspend fun listRoots(): List<MusicRoot> = lock.withLock {
        ensureRootsLocked()
        roots.values.sortedBy { it.addedAtMs }
    }

    suspend fun upsertRoot(root: MusicRoot) = lock.withLock {
        ensureRootsLocked()
        ensureDbLocked().write {
            put(TABLE_ROOTS, toRootRow(root))
        }
        roots[root.id] = root
    }

    suspend fun updateRootScanTimestamp(rootId: String, scannedAtMs: Long) = lock.withLock {
        ensureRootsLocked()
        val existing = roots[rootId] ?: return@withLock
        val updated = existing.copy(lastScannedAtMs = scannedAtMs)
        ensureDbLocked().write {
            put(TABLE_ROOTS, toRootRow(updated))
        }
        roots[rootId] = updated
    }

    suspend fun deleteRoot(rootId: String) = lock.withLock {
        ensureRootsLocked()
        ensureLikedLocked()
        ensurePlaylistsLocked()
        val database = ensureDbLocked()
        val rootFilter = DbFilter.Eq("root_id", DbValue.Text(rootId))
        val removedIds = database.query(
            DbQuery(
                table = TABLE_TRACKS,
                columns = listOf("id"),
                filter = rootFilter,
            ),
        ).mapTo(hashSetOf()) { it.getString("id") }
        val removedExternalPlaylistIds = playlists.values
            .filter { it.externalSource?.rootId == rootId }
            .mapTo(hashSetOf()) { it.id }
        val modifiedPlaylists = computeModifiedPlaylistsLocked(removedIds)
            .filter { it.id !in removedExternalPlaylistIds }
        database.write {
            deleteByKey(TABLE_ROOTS, rootId)
            deleteWhere(TABLE_TRACKS, rootFilter)
            if (removedIds.isNotEmpty()) {
                deleteByKeys(TABLE_LIKES, removedIds.map(DbValue::Text))
            }
            if (removedExternalPlaylistIds.isNotEmpty()) {
                deleteByKeys(TABLE_PLAYLISTS, removedExternalPlaylistIds.map(DbValue::Text))
            }
            for (playlist in modifiedPlaylists) {
                put(TABLE_PLAYLISTS, toPlaylistRow(playlist))
            }
        }
        roots.remove(rootId)
        for (playlistId in removedExternalPlaylistIds) {
            playlists.remove(playlistId)
        }
        if (catalogLoaded) {
            val toRemove = tracksMap.values.filter { it.rootId == rootId || it.id in removedIds }.map { it.id }
            for (id in toRemove) tracksMap.remove(id)
            invalidateTrackCachesLocked()
        }
        pruneTrackRefsLocked(removedIds)
    }

    // ---- Tracks / Incremental Scan ----

    suspend fun loadAllTracks(): List<IndexedTrack> = lock.withLock {
        ensureCatalogLocked()
        sortedTracksLocked()
    }

    suspend fun loadTracksById(): Map<String, IndexedTrack> = lock.withLock {
        ensureCatalogLocked()
        tracksByIdLocked()
    }

    suspend fun getTrack(trackId: String): IndexedTrack? = lock.withLock {
        if (!catalogLoaded) {
            return@withLock getSingleByIdLocked(TABLE_TRACKS, trackId, IndexedTrack.serializer())
        }
        tracksMap[trackId]
    }

    suspend fun getTracksByIds(ids: Collection<String>): Map<String, IndexedTrack> = lock.withLock {
        if (ids.isEmpty()) return@withLock emptyMap()
        if (!catalogLoaded) {
            return@withLock getByIdsLocked(TABLE_TRACKS, ids, IndexedTrack.serializer(), IndexedTrack::id)
        }
        buildMap(ids.size) {
            for (id in ids) {
                tracksMap[id]?.let { put(id, it) }
            }
        }
    }

    suspend fun findTrackByCoverKey(coverKey: String): IndexedTrack? = lock.withLock {
        if (coverKey.isBlank()) return@withLock null
        if (catalogLoaded) {
            return@withLock tracksByCoverKeyLocked()[coverKey]
        }
        val rows = ensureDbLocked().query(
            DbQuery(
                table = TABLE_TRACKS,
                columns = listOf("payload_json"),
                filter = DbFilter.Contains("payload_json", coverKey, ignoreCase = false),
                limit = 8,
            ),
        )
        rows.firstNotNullOfOrNull { row ->
            decodePayload(row, IndexedTrack.serializer())?.takeIf { it.coverKey == coverKey }
        }
    }

    suspend fun hasMissingTrackCoverKeys(existingCoverKeys: Set<String>): Boolean = lock.withLock {
        if (catalogLoaded) {
            return@withLock tracksMap.values.any { it.coverKey != null && it.coverKey !in existingCoverKeys }
        }
        val nonNullCoverFilter = DbFilter.Contains("payload_json", "\"coverKey\":\"", ignoreCase = false)
        val database = ensureDbLocked()
        if (existingCoverKeys.isEmpty()) {
            return@withLock database.query(
                DbQuery(
                    table = TABLE_TRACKS,
                    columns = listOf("payload_json"),
                    filter = nonNullCoverFilter,
                    limit = 1,
                ),
            ).any { decodePayload(it, IndexedTrack.serializer())?.coverKey != null }
        }
        if (hasMissingCoverInTableLocked(database, TABLE_ALBUMS, nonNullCoverFilter, IndexedAlbum.serializer(), existingCoverKeys) { it.coverKey }) {
            return@withLock true
        }
        hasMissingCoverInTableLocked(database, TABLE_TRACKS, nonNullCoverFilter, IndexedTrack.serializer(), existingCoverKeys) { it.coverKey }
    }

    suspend fun isCatalogLoaded(): Boolean = lock.withLock { catalogLoaded }

    suspend fun trackCount(): Long = lock.withLock {
        if (!catalogLoaded) return@withLock ensureDbLocked().count(TABLE_TRACKS)
        tracksMap.size.toLong()
    }

    suspend fun albumCount(): Long = lock.withLock {
        if (!catalogLoaded) return@withLock ensureDbLocked().count(TABLE_ALBUMS)
        albums.size.toLong()
    }

    suspend fun artistCount(): Long = lock.withLock {
        if (!catalogLoaded) return@withLock ensureDbLocked().count(TABLE_ARTISTS)
        artists.size.toLong()
    }

    suspend fun countTracksByRoot(): Map<String, Int> = lock.withLock {
        if (!catalogLoaded) {
            ensureRootsLocked()
            val database = ensureDbLocked()
            val counts = linkedMapOf<String, Int>()
            for (rootId in roots.keys) {
                val n = database.count(TABLE_TRACKS, DbFilter.Eq("root_id", DbValue.Text(rootId))).toInt()
                if (n > 0) counts[rootId] = n
            }
            return@withLock counts
        }
        tracksMap.values.groupingBy { it.rootId }.eachCount()
    }

    suspend fun loadTracksPage(
        offset: Int,
        limit: Int,
        sortBy: String = "title",
        ascending: Boolean = true,
    ): Pair<List<IndexedTrack>, Long> = lock.withLock {
        if (!catalogLoaded) {
            val sortColumn = if (sortBy == "added") "added_at_ms" else "sort_title"
            return@withLock queryTracksPageLocked(offset, limit, sortColumn, ascending, filter = null)
        }
        val base = if (sortBy == "added") {
            sortedTracksLocked().sortedBy { it.addedAtMs }
        } else {
            sortedTracksLocked()
        }
        val ordered = if (ascending) base else base.asReversed()
        ordered.drop(offset.coerceAtLeast(0)).take(limit.coerceAtLeast(1)) to ordered.size.toLong()
    }

    suspend fun loadTracksByRootPage(
        rootId: String,
        offset: Int,
        limit: Int = CATALOG_PAGE_SIZE,
    ): Pair<List<IndexedTrack>, Long> = lock.withLock {
        if (!catalogLoaded) {
            return@withLock queryTracksPageLocked(
                offset = offset,
                limit = limit,
                sortColumn = "sort_title",
                ascending = true,
                filter = DbFilter.Eq("root_id", DbValue.Text(rootId)),
            )
        }
        val matching = sortedTracksLocked().filter { it.rootId == rootId }
        matching.drop(offset.coerceAtLeast(0)).take(limit.coerceAtLeast(1)) to matching.size.toLong()
    }

    suspend fun findTracksByTitleArtist(
        title: String,
        artist: String?,
        requireLyrics: Boolean = true,
        limit: Int = 10,
    ): List<IndexedTrack> = lock.withLock {
        val normalizedTitle = title.trim().lowercase()
        if (normalizedTitle.isEmpty()) return@withLock emptyList()
        val normalizedArtist = artist?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val boundedLimit = limit.coerceIn(1, 50)
        if (!catalogLoaded) {
            return@withLock queryTracksByTitleArtistLocked(
                titleLower = normalizedTitle,
                artistLower = normalizedArtist,
                requireLyrics = requireLyrics,
                limit = boundedLimit,
            )
        }
        sortedTracksLocked()
            .asSequence()
            .filter { track ->
                (!requireLyrics || track.hasEmbeddedLyrics || track.sidecarLrcPath != null) &&
                    track.title.trim().lowercase() == normalizedTitle &&
                    (normalizedArtist == null || track.artistNames.lowercase().contains(normalizedArtist))
            }
            .take(boundedLimit)
            .toList()
    }

    suspend fun searchTracksPage(
        query: String,
        offset: Int,
        limit: Int,
        ascending: Boolean = true,
    ): Pair<List<IndexedTrack>, Long> = lock.withLock {
        val tokens = tokenizeSearchQuery(query)
        if (!catalogLoaded) {
            return@withLock queryTracksPageLocked(
                offset = offset,
                limit = limit,
                sortColumn = "sort_title",
                ascending = ascending,
                filter = buildSearchFilter(tokens),
            )
        }
        val filtered = if (tokens.isEmpty()) {
            sortedTracksLocked()
        } else {
            sortedTracksLocked().filter { t -> tokens.all { t.searchText.contains(it) } }
        }
        val ordered = if (ascending) filtered else filtered.asReversed()
        ordered.drop(offset.coerceAtLeast(0)).take(limit.coerceAtLeast(1)) to ordered.size.toLong()
    }

    suspend fun searchAlbumsPage(
        query: String,
        offset: Int,
        limit: Int,
        ascending: Boolean = true,
    ): Pair<List<IndexedAlbum>, Long> = lock.withLock {
        val tokens = tokenizeSearchQuery(query)
        if (!catalogLoaded) {
            return@withLock queryAlbumsPageLocked(
                offset = offset,
                limit = limit,
                ascending = ascending,
                filter = buildSearchFilter(tokens),
            )
        }
        val filtered = if (tokens.isEmpty()) {
            albums
        } else {
            albums.filter { a -> tokens.all { a.searchText.contains(it) } }
        }
        val ordered = if (ascending) filtered else filtered.asReversed()
        ordered.drop(offset.coerceAtLeast(0)).take(limit.coerceAtLeast(1)) to ordered.size.toLong()
    }

    suspend fun searchArtistsPage(
        query: String,
        offset: Int,
        limit: Int,
        ascending: Boolean = true,
    ): Pair<List<IndexedArtist>, Long> = lock.withLock {
        val tokens = tokenizeSearchQuery(query)
        if (!catalogLoaded) {
            return@withLock queryArtistsPageLocked(
                offset = offset,
                limit = limit,
                ascending = ascending,
                filter = buildSearchFilter(tokens),
            )
        }
        val filtered = if (tokens.isEmpty()) {
            artists
        } else {
            artists.filter { a -> tokens.all { a.searchText.contains(it) } }
        }
        val ordered = if (ascending) filtered else filtered.asReversed()
        ordered.drop(offset.coerceAtLeast(0)).take(limit.coerceAtLeast(1)) to ordered.size.toLong()
    }

    suspend fun loadAlbumsPage(
        offset: Int,
        limit: Int,
        ascending: Boolean = true,
    ): Pair<List<IndexedAlbum>, Long> = lock.withLock {
        if (!catalogLoaded) {
            return@withLock queryAlbumsPageLocked(offset, limit, ascending, filter = null)
        }
        val ordered = if (ascending) albums else albums.asReversed()
        ordered.drop(offset.coerceAtLeast(0)).take(limit.coerceAtLeast(1)) to ordered.size.toLong()
    }

    suspend fun loadArtistsPage(
        offset: Int,
        limit: Int,
        ascending: Boolean = true,
    ): Pair<List<IndexedArtist>, Long> = lock.withLock {
        if (!catalogLoaded) {
            return@withLock queryArtistsPageLocked(offset, limit, ascending, filter = null)
        }
        val ordered = if (ascending) artists else artists.asReversed()
        ordered.drop(offset.coerceAtLeast(0)).take(limit.coerceAtLeast(1)) to ordered.size.toLong()
    }

    /**
     * Incrementally persists newly parsed tracks mid-scan without rebuilding album/artist
     * aggregates yet, so interrupted scans retain already-indexed files on resume.
     */
    suspend fun upsertScannedTracks(upsertedTracks: List<IndexedTrack>) = lock.withLock {
        if (upsertedTracks.isEmpty()) return@withLock
        applyCatalogDeltaLocked(
            upsertedTracks = upsertedTracks,
            removedTrackIds = emptyList(),
            albums = emptyList(),
            artists = emptyList(),
            replaceAggregates = false,
            modifiedPlaylists = emptyList(),
        )
        if (catalogLoaded) {
            for (track in upsertedTracks) tracksMap[track.id] = track
            invalidateTrackCachesLocked()
        }
    }

    suspend fun replaceIndexedCatalog(
        upsertedTracks: List<IndexedTrack>,
        removedTrackIds: List<String>,
        albums: List<IndexedAlbum>,
        artists: List<IndexedArtist>,
    ) = lock.withLock {
        val removed = removedTrackIds.toHashSet()
        val sortedAlbums = albums.sortedBy { it.sortTitle }
        val sortedArtists = artists.sortedBy { it.sortName }
        val modifiedPlaylists = if (removed.isNotEmpty()) {
            ensureLikedLocked()
            ensurePlaylistsLocked()
            computeModifiedPlaylistsLocked(removed)
        } else {
            emptyList()
        }
        applyCatalogDeltaLocked(
            upsertedTracks = upsertedTracks,
            removedTrackIds = removedTrackIds,
            albums = sortedAlbums,
            artists = sortedArtists,
            replaceAggregates = true,
            modifiedPlaylists = modifiedPlaylists,
        )
        if (removed.isNotEmpty()) {
            pruneTrackRefsLocked(removed)
        }
        if (catalogLoaded) {
            for (id in removed) tracksMap.remove(id)
            for (track in upsertedTracks) tracksMap[track.id] = track
            invalidateTrackCachesLocked()
            updateAggregatesInMemoryLocked(sortedAlbums, sortedArtists)
        }
    }

    suspend fun rebuildAggregatesOnly(
        albums: List<IndexedAlbum>,
        artists: List<IndexedArtist>,
    ) = lock.withLock {
        val sortedAlbums = albums.sortedBy { it.sortTitle }
        val sortedArtists = artists.sortedBy { it.sortName }
        applyCatalogDeltaLocked(
            upsertedTracks = emptyList(),
            removedTrackIds = emptyList(),
            albums = sortedAlbums,
            artists = sortedArtists,
            replaceAggregates = true,
            modifiedPlaylists = emptyList(),
        )
        if (catalogLoaded) {
            updateAggregatesInMemoryLocked(sortedAlbums, sortedArtists)
        }
    }

    // ---- Albums & Artists ----

    suspend fun loadAllAlbums(): List<IndexedAlbum> = lock.withLock {
        ensureCatalogLocked()
        albums
    }

    suspend fun loadAlbumsById(): Map<String, IndexedAlbum> = lock.withLock {
        ensureCatalogLocked()
        albumsById
    }

    suspend fun getAlbum(albumId: String): IndexedAlbum? = lock.withLock {
        if (!catalogLoaded) {
            return@withLock getSingleByIdLocked(TABLE_ALBUMS, albumId, IndexedAlbum.serializer())
        }
        albumsById[albumId]
    }

    suspend fun getAlbumsByIds(ids: Collection<String>): Map<String, IndexedAlbum> = lock.withLock {
        if (ids.isEmpty()) return@withLock emptyMap()
        if (!catalogLoaded) {
            return@withLock getByIdsLocked(TABLE_ALBUMS, ids, IndexedAlbum.serializer(), IndexedAlbum::id)
        }
        buildMap(ids.size) {
            for (id in ids) {
                albumsById[id]?.let { put(id, it) }
            }
        }
    }

    suspend fun loadAlbumTracks(albumId: String): List<IndexedTrack> = lock.withLock {
        val rawTracks = if (!catalogLoaded) {
            ensureDbLocked().query(
                DbQuery(
                    table = TABLE_TRACKS,
                    columns = listOf("payload_json"),
                    filter = DbFilter.Eq("album_id", DbValue.Text(albumId)),
                    orderBy = listOf(DbOrderBy("sort_title", ascending = true)),
                ),
            ).mapNotNull { decodePayload(it, IndexedTrack.serializer()) }
        } else {
            tracksMap.values.filter { it.albumId == albumId }
        }
        rawTracks.sortedWith(
            compareBy<IndexedTrack> { it.discNumber ?: 0 }
                .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                .thenBy { it.sortTitle },
        )
    }

    suspend fun loadAllArtists(): List<IndexedArtist> = lock.withLock {
        ensureCatalogLocked()
        artists
    }

    suspend fun loadArtistsById(): Map<String, IndexedArtist> = lock.withLock {
        ensureCatalogLocked()
        artistsById
    }

    suspend fun getArtist(artistId: String): IndexedArtist? = lock.withLock {
        if (!catalogLoaded) {
            return@withLock getSingleByIdLocked(TABLE_ARTISTS, artistId, IndexedArtist.serializer())
        }
        artistsById[artistId]
    }

    suspend fun getArtistsByIds(ids: Collection<String>): Map<String, IndexedArtist> = lock.withLock {
        if (ids.isEmpty()) return@withLock emptyMap()
        if (!catalogLoaded) {
            return@withLock getByIdsLocked(TABLE_ARTISTS, ids, IndexedArtist.serializer(), IndexedArtist::id)
        }
        buildMap(ids.size) {
            for (id in ids) {
                artistsById[id]?.let { put(id, it) }
            }
        }
    }

    // ---- Artist Images ----

    suspend fun loadAllArtistImages(): Map<String, CachedArtistImage> = lock.withLock {
        ensureArtistImagesLocked()
        artistImages.toMap()
    }

    suspend fun upsertArtistImage(entry: CachedArtistImage) = lock.withLock {
        ensureArtistImagesLocked()
        val encoded = OfflineStoreJson.encodeToString(CachedArtistImage.serializer(), entry)
        ensureDbLocked().write {
            put(TABLE_ARTIST_IMAGES) {
                text("artist_id", entry.artistId)
                text("payload_json", encoded)
            }
        }
        artistImages[entry.artistId] = entry
    }

    suspend fun clearArtistImages() = lock.withLock {
        ensureDbLocked().write {
            clear(TABLE_ARTIST_IMAGES)
        }
        artistImages.clear()
        artistImagesLoaded = true
    }

    // ---- Online Album & Track Covers ----

    suspend fun loadAllOnlineCovers(): Map<String, CachedOnlineCover> = lock.withLock {
        ensureOnlineCoversLocked()
        onlineCovers.toMap()
    }

    suspend fun upsertOnlineCover(entry: CachedOnlineCover) = lock.withLock {
        ensureOnlineCoversLocked()
        val encoded = OfflineStoreJson.encodeToString(CachedOnlineCover.serializer(), entry)
        ensureDbLocked().write {
            put(TABLE_ONLINE_COVERS) {
                text("target_key", entry.targetKey)
                text("payload_json", encoded)
            }
        }
        onlineCovers[entry.targetKey] = entry
    }

    suspend fun clearOnlineCovers() = lock.withLock {
        ensureDbLocked().write {
            clear(TABLE_ONLINE_COVERS)
        }
        onlineCovers.clear()
        onlineCoversLoaded = true
    }

    // ---- Taxonomies ----

    data class LibraryTaxonomies(
        val genres: List<IndexedGenreSummary>,
        val origins: List<IndexedOriginSummary>,
    )

    suspend fun listGenresAndOrigins(): LibraryTaxonomies =
        summarizeGenresAndOrigins(loadAllTracks())

    // ---- Likes ----

    suspend fun isTrackLiked(trackId: String): Boolean = lock.withLock {
        ensureLikedLocked()
        trackId in likedSet
    }

    suspend fun setTrackLiked(trackId: String, liked: Boolean) = lock.withLock {
        ensureLikedLocked()
        val changed = if (liked) {
            likedSet.add(trackId).also { if (it) likedOrder.add(0, trackId) }
        } else {
            likedSet.remove(trackId).also { if (it) likedOrder.remove(trackId) }
        }
        if (!changed) return@withLock
        val now = offlineNowMs()
        ensureDbLocked().write {
            if (liked) {
                put(TABLE_LIKES) {
                    text("track_id", trackId)
                    int64("liked_at_ms", now)
                }
            } else {
                deleteByKey(TABLE_LIKES, trackId)
            }
        }
    }

    suspend fun listLikedTrackIds(): List<String> = lock.withLock {
        ensureLikedLocked()
        likedOrder.toList()
    }

    // ---- Playlists ----

    suspend fun listPlaylists(): List<IndexedPlaylist> = lock.withLock {
        ensurePlaylistsLocked()
        playlists.values.sortedByDescending { it.updatedAtMs }
    }

    suspend fun getPlaylist(playlistId: String): IndexedPlaylist? = lock.withLock {
        ensurePlaylistsLocked()
        playlists[playlistId]
    }

    suspend fun createPlaylist(title: String, description: String?): IndexedPlaylist = lock.withLock {
        ensurePlaylistsLocked()
        val now = offlineNowMs()
        val id = "pl_${now.toString(36)}_${(++playlistCounter).toString(36)}_${Random.nextInt(1000, 9999)}"
        val created = IndexedPlaylist(
            id = id,
            title = title.trim().ifEmpty { "Untitled Playlist" },
            description = description?.trim()?.takeIf(String::isNotEmpty),
            createdAtMs = now,
            updatedAtMs = now,
            trackIds = emptyList(),
        )
        ensureDbLocked().write {
            put(TABLE_PLAYLISTS, toPlaylistRow(created))
        }
        playlists[id] = created
        created
    }

    suspend fun updatePlaylistMetadata(playlistId: String, title: String, description: String?) = lock.withLock {
        ensurePlaylistsLocked()
        val existing = playlists[playlistId] ?: return@withLock
        val updated = existing.copy(
            title = title.trim().ifEmpty { existing.title },
            description = description?.trim()?.takeIf(String::isNotEmpty),
            updatedAtMs = offlineNowMs(),
        )
        ensureDbLocked().write {
            put(TABLE_PLAYLISTS, toPlaylistRow(updated))
        }
        playlists[playlistId] = updated
    }

    suspend fun deletePlaylist(playlistId: String) = lock.withLock {
        ensurePlaylistsLocked()
        if (playlists.remove(playlistId) == null) return@withLock
        ensureDbLocked().write {
            deleteByKey(TABLE_PLAYLISTS, playlistId)
        }
    }

    suspend fun replacePlaylistTracks(playlistId: String, trackIds: List<String>) = lock.withLock {
        ensurePlaylistsLocked()
        val existing = playlists[playlistId] ?: return@withLock
        val updated = existing.copy(
            trackIds = trackIds,
            updatedAtMs = offlineNowMs(),
        )
        ensureDbLocked().write {
            put(TABLE_PLAYLISTS, toPlaylistRow(updated))
        }
        playlists[playlistId] = updated
    }

    suspend fun syncExternalPlaylists(
        upserted: List<IndexedPlaylist>,
        removedIds: List<String>,
    ) = lock.withLock {
        if (upserted.isEmpty() && removedIds.isEmpty()) return@withLock
        ensurePlaylistsLocked()
        ensureDbLocked().write {
            if (removedIds.isNotEmpty()) {
                deleteByKeys(TABLE_PLAYLISTS, removedIds.map(DbValue::Text))
            }
            for (playlist in upserted) {
                put(TABLE_PLAYLISTS, toPlaylistRow(playlist))
            }
        }
        for (id in removedIds) {
            playlists.remove(id)
        }
        for (playlist in upserted) {
            playlists[playlist.id] = playlist
        }
    }

    // ---- Play History ----

    suspend fun recordPlay(trackId: String) = lock.withLock {
        ensureHistoryLocked()
        val now = offlineNowMs()
        recentPlayedIds.remove(trackId)
        recentPlayedIds.add(0, trackId)
        while (recentPlayedIds.size > MAX_RECENT_HISTORY) {
            recentPlayedIds.removeAt(recentPlayedIds.lastIndex)
        }
        val nextCount = (playCounts[trackId] ?: 0L) + 1L
        playCounts[trackId] = nextCount
        ensureDbLocked().write {
            put(TABLE_PLAY_HISTORY) {
                text("track_id", trackId)
                int64("last_played_ms", now)
                int64("play_count", nextCount)
            }
        }
    }

    suspend fun recentTrackIds(limit: Int): List<String> = lock.withLock {
        ensureHistoryLocked()
        recentPlayedIds.take(limit)
    }

    suspend fun topTrackCounts(limit: Int): List<Pair<String, Long>> = lock.withLock {
        ensureHistoryLocked()
        playCounts.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key to it.value }
    }

    // ---- Internal Database & Cache Helpers ----

    private suspend fun ensureDbLocked(): EchoDatabase {
        db?.let { return it }
        val opened = storage.openDatabase(
            name = DB_NAME,
            schema = OFFLINE_DB_SCHEMA,
        )
        db = opened
        return opened
    }

    private suspend fun ensureRootsLocked() {
        if (rootsLoaded) return
        val rows = ensureDbLocked().query(
            DbQuery(
                table = TABLE_ROOTS,
                columns = listOf("payload_json"),
                orderBy = listOf(DbOrderBy("added_at_ms", ascending = true)),
            ),
        )
        roots.clear()
        for (row in rows) {
            decodePayload(row, MusicRoot.serializer())?.let { roots[it.id] = it }
        }
        rootsLoaded = true
    }

    private suspend fun ensureCatalogLocked() {
        if (catalogLoaded) return
        val database = ensureDbLocked()
        val loadedTracks = loadAllPagesLocked(database, TABLE_TRACKS, "sort_title", IndexedTrack.serializer())
        val loadedAlbums = loadAllPagesLocked(database, TABLE_ALBUMS, "sort_title", IndexedAlbum.serializer())
        val loadedArtists = loadAllPagesLocked(database, TABLE_ARTISTS, "sort_name", IndexedArtist.serializer())
        updateCatalogInMemoryLocked(
            nextTracks = loadedTracks,
            nextAlbums = loadedAlbums,
            nextArtists = loadedArtists,
        )
        catalogLoaded = true
    }

    private suspend fun ensurePlaylistsLocked() {
        if (playlistsLoaded) return
        val rows = ensureDbLocked().query(
            DbQuery(
                table = TABLE_PLAYLISTS,
                columns = listOf("payload_json"),
                orderBy = listOf(DbOrderBy("updated_at_ms", ascending = false)),
            ),
        )
        playlists.clear()
        for (row in rows) {
            decodePayload(row, IndexedPlaylist.serializer())?.let { playlists[it.id] = it }
        }
        playlistsLoaded = true
    }

    private suspend fun ensureLikedLocked() {
        if (likedLoaded) return
        val rows = ensureDbLocked().query(
            DbQuery(
                table = TABLE_LIKES,
                columns = listOf("track_id"),
                orderBy = listOf(DbOrderBy("liked_at_ms", ascending = false)),
            ),
        )
        likedOrder.clear()
        likedSet.clear()
        for (row in rows) {
            val id = row.getString("track_id")
            if (likedSet.add(id)) likedOrder += id
        }
        likedLoaded = true
    }

    private suspend fun ensureArtistImagesLocked() {
        if (artistImagesLoaded) return
        val rows = ensureDbLocked().query(
            DbQuery(
                table = TABLE_ARTIST_IMAGES,
                columns = listOf("payload_json"),
            ),
        )
        artistImages.clear()
        for (row in rows) {
            decodePayload(row, CachedArtistImage.serializer())?.let { artistImages[it.artistId] = it }
        }
        artistImagesLoaded = true
    }

    private suspend fun ensureOnlineCoversLocked() {
        if (onlineCoversLoaded) return
        val rows = ensureDbLocked().query(
            DbQuery(
                table = TABLE_ONLINE_COVERS,
                columns = listOf("payload_json"),
            ),
        )
        onlineCovers.clear()
        for (row in rows) {
            decodePayload(row, CachedOnlineCover.serializer())?.let { onlineCovers[it.targetKey] = it }
        }
        onlineCoversLoaded = true
    }

    private suspend fun ensureHistoryLocked() {
        if (historyLoaded) return
        val database = ensureDbLocked()
        val recentRows = database.query(
            DbQuery(
                table = TABLE_PLAY_HISTORY,
                columns = listOf("track_id"),
                orderBy = listOf(DbOrderBy("last_played_ms", ascending = false)),
                limit = MAX_RECENT_HISTORY,
            ),
        )
        val countRows = database.query(
            DbQuery(
                table = TABLE_PLAY_HISTORY,
                columns = listOf("track_id", "play_count"),
            ),
        )
        recentPlayedIds.clear()
        for (row in recentRows) {
            recentPlayedIds += row.getString("track_id")
        }
        playCounts.clear()
        for (row in countRows) {
            playCounts[row.getString("track_id")] = row.getLong("play_count")
        }
        historyLoaded = true
    }

    private suspend fun <T> getSingleByIdLocked(
        table: String,
        id: String,
        serializer: KSerializer<T>,
    ): T? {
        val row = ensureDbLocked().get(table, DbValue.Text(id)) ?: return null
        return decodePayload(row, serializer)
    }

    private suspend fun <T> getByIdsLocked(
        table: String,
        ids: Collection<String>,
        serializer: KSerializer<T>,
        idOf: (T) -> String,
    ): Map<String, T> {
        val database = ensureDbLocked()
        val result = linkedMapOf<String, T>()
        for (chunk in ids.distinct().chunked(LOOKUP_CHUNK_SIZE)) {
            val rows = database.getByKeys(table, chunk.map(DbValue::Text))
            for (row in rows) {
                decodePayload(row, serializer)?.let { item -> result[idOf(item)] = item }
            }
        }
        return result
    }

    private suspend fun <T> loadAllPagesLocked(
        database: EchoDatabase,
        table: String,
        sortColumn: String,
        serializer: KSerializer<T>,
    ): List<T> {
        val result = mutableListOf<T>()
        var offset = 0
        while (true) {
            val rows = database.query(
                DbQuery(
                    table = table,
                    columns = listOf("payload_json"),
                    orderBy = listOf(DbOrderBy(sortColumn, ascending = true)),
                    limit = CATALOG_BULK_PAGE_SIZE,
                    offset = offset,
                ),
            )
            if (rows.isEmpty()) break
            for (row in rows) {
                decodePayload(row, serializer)?.let { result += it }
            }
            if (rows.size < CATALOG_BULK_PAGE_SIZE) break
            offset += rows.size
        }
        return result
    }

    private suspend fun queryTracksPageLocked(
        offset: Int,
        limit: Int,
        sortColumn: String,
        ascending: Boolean,
        filter: DbFilter?,
    ): Pair<List<IndexedTrack>, Long> = queryTablePageLocked(
        table = TABLE_TRACKS,
        sortColumn = sortColumn,
        offset = offset,
        limit = limit,
        ascending = ascending,
        filter = filter,
        serializer = IndexedTrack.serializer(),
    )

    private suspend fun queryAlbumsPageLocked(
        offset: Int,
        limit: Int,
        ascending: Boolean,
        filter: DbFilter?,
    ): Pair<List<IndexedAlbum>, Long> = queryTablePageLocked(
        table = TABLE_ALBUMS,
        sortColumn = "sort_title",
        offset = offset,
        limit = limit,
        ascending = ascending,
        filter = filter,
        serializer = IndexedAlbum.serializer(),
    )

    private suspend fun queryArtistsPageLocked(
        offset: Int,
        limit: Int,
        ascending: Boolean,
        filter: DbFilter?,
    ): Pair<List<IndexedArtist>, Long> = queryTablePageLocked(
        table = TABLE_ARTISTS,
        sortColumn = "sort_name",
        offset = offset,
        limit = limit,
        ascending = ascending,
        filter = filter,
        serializer = IndexedArtist.serializer(),
    )

    private suspend fun <T> queryTablePageLocked(
        table: String,
        sortColumn: String,
        offset: Int,
        limit: Int,
        ascending: Boolean,
        filter: DbFilter?,
        serializer: KSerializer<T>,
    ): Pair<List<T>, Long> {
        val page = ensureDbLocked().queryPage(
            DbQuery(
                table = table,
                columns = listOf("payload_json"),
                filter = filter,
                orderBy = listOf(DbOrderBy(sortColumn, ascending = ascending)),
                limit = limit.coerceAtLeast(1),
                offset = offset.coerceAtLeast(0),
            ),
        )
        val items = page.rows.mapNotNull { decodePayload(it, serializer) }
        return items to page.totalCount
    }

    private suspend fun queryTracksByTitleArtistLocked(
        titleLower: String,
        artistLower: String?,
        requireLyrics: Boolean,
        limit: Int,
    ): List<IndexedTrack> {
        val predicates = buildList {
            add(DbFilter.Eq("title_lower", DbValue.Text(titleLower)))
            if (requireLyrics) {
                add(DbFilter.Eq("has_lyrics", DbValue.Bool(true)))
            }
            if (artistLower != null) {
                add(DbFilter.Contains("artist_lower", artistLower, ignoreCase = true))
            }
        }
        val filter = if (predicates.size == 1) predicates[0] else DbFilter.And(predicates)
        return ensureDbLocked().query(
            DbQuery(
                table = TABLE_TRACKS,
                columns = listOf("payload_json"),
                filter = filter,
                limit = limit,
            ),
        ).mapNotNull { decodePayload(it, IndexedTrack.serializer()) }
    }

    private suspend fun applyCatalogDeltaLocked(
        upsertedTracks: List<IndexedTrack>,
        removedTrackIds: List<String>,
        albums: List<IndexedAlbum>,
        artists: List<IndexedArtist>,
        replaceAggregates: Boolean,
        modifiedPlaylists: List<IndexedPlaylist>,
    ) {
        ensureDbLocked().write {
            if (removedTrackIds.isNotEmpty()) {
                val removedKeys = removedTrackIds.map(DbValue::Text)
                deleteByKeys(TABLE_TRACKS, removedKeys)
                deleteByKeys(TABLE_LIKES, removedKeys)
            }
            if (upsertedTracks.isNotEmpty()) {
                putAll(TABLE_TRACKS, upsertedTracks.map(::toTrackRow))
            }
            if (replaceAggregates) {
                clear(TABLE_ALBUMS)
                clear(TABLE_ARTISTS)
                if (albums.isNotEmpty()) {
                    putAll(TABLE_ALBUMS, albums.map(::toAlbumRow))
                }
                if (artists.isNotEmpty()) {
                    putAll(TABLE_ARTISTS, artists.map(::toArtistRow))
                }
            }
            for (playlist in modifiedPlaylists) {
                put(TABLE_PLAYLISTS, toPlaylistRow(playlist))
            }
        }
    }

    private suspend fun <T> hasMissingCoverInTableLocked(
        database: EchoDatabase,
        table: String,
        filter: DbFilter,
        serializer: KSerializer<T>,
        existingCoverKeys: Set<String>,
        extractCoverKey: (T) -> String?,
    ): Boolean {
        var offset = 0
        while (true) {
            val rows = database.query(
                DbQuery(
                    table = table,
                    columns = listOf("payload_json"),
                    filter = filter,
                    orderBy = listOf(DbOrderBy("sort_title", ascending = true)),
                    limit = CATALOG_BULK_PAGE_SIZE,
                    offset = offset,
                ),
            )
            if (rows.isEmpty()) return false
            for (row in rows) {
                val key = decodePayload(row, serializer)?.let(extractCoverKey) ?: continue
                if (key !in existingCoverKeys) return true
            }
            if (rows.size < CATALOG_BULK_PAGE_SIZE) return false
            offset += rows.size
        }
    }

    private fun invalidateTrackCachesLocked() {
        sortedTracksCache = null
        tracksByIdCache = null
        tracksByCoverKeyCache = null
    }

    private fun sortedTracksLocked(): List<IndexedTrack> {
        sortedTracksCache?.let { return it }
        val sorted = tracksMap.values.sortedBy { it.sortTitle }
        sortedTracksCache = sorted
        return sorted
    }

    private fun tracksByIdLocked(): Map<String, IndexedTrack> {
        tracksByIdCache?.let { return it }
        val snapshot = LinkedHashMap(tracksMap)
        tracksByIdCache = snapshot
        return snapshot
    }

    private fun tracksByCoverKeyLocked(): Map<String, IndexedTrack> {
        tracksByCoverKeyCache?.let { return it }
        val index = HashMap<String, IndexedTrack>()
        for (track in tracksMap.values) {
            val key = track.coverKey ?: continue
            if (key !in index) index[key] = track
        }
        tracksByCoverKeyCache = index
        return index
    }

    private fun updateCatalogInMemoryLocked(
        nextTracks: List<IndexedTrack>,
        nextAlbums: List<IndexedAlbum>,
        nextArtists: List<IndexedArtist>,
    ) {
        tracksMap.clear()
        for (track in nextTracks) tracksMap[track.id] = track
        sortedTracksCache = nextTracks
        tracksByIdCache = null
        tracksByCoverKeyCache = null
        updateAggregatesInMemoryLocked(nextAlbums, nextArtists)
    }

    private fun updateAggregatesInMemoryLocked(
        nextAlbums: List<IndexedAlbum>,
        nextArtists: List<IndexedArtist>,
    ) {
        albums = nextAlbums
        albumsById = nextAlbums.associateBy { it.id }
        artists = nextArtists
        artistsById = nextArtists.associateBy { it.id }
    }

    private fun computeModifiedPlaylistsLocked(removedIds: Set<String>): List<IndexedPlaylist> {
        if (removedIds.isEmpty()) return emptyList()
        val modified = mutableListOf<IndexedPlaylist>()
        for (pl in playlists.values) {
            val filtered = pl.trackIds.filter { it !in removedIds }
            if (filtered.size != pl.trackIds.size) {
                modified += pl.copy(trackIds = filtered)
            }
        }
        return modified
    }

    private fun pruneTrackRefsLocked(removedIds: Set<String>) {
        if (removedIds.isEmpty()) return
        likedSet.removeAll(removedIds)
        likedOrder.removeAll(removedIds)
        for (id in playlists.keys.toList()) {
            val pl = playlists[id] ?: continue
            val filtered = pl.trackIds.filter { it !in removedIds }
            if (filtered.size != pl.trackIds.size) {
                playlists[id] = pl.copy(trackIds = filtered)
            }
        }
    }

    // ---- Row Serialization Helpers ----

    private fun toRootRow(root: MusicRoot): Map<String, DbValue> = dbRow {
        text("id", root.id)
        int64("added_at_ms", root.addedAtMs)
        text("payload_json", OfflineStoreJson.encodeToString(MusicRoot.serializer(), root))
    }

    private fun toTrackRow(track: IndexedTrack): Map<String, DbValue> = dbRow {
        text("id", track.id)
        text("root_id", track.rootId)
        text("sort_title", track.sortTitle)
        text("album_id", track.albumId)
        text("payload_json", OfflineStoreJson.encodeToString(IndexedTrack.serializer(), track))
        text("title_lower", track.title.trim().lowercase())
        text("artist_lower", track.artistNames.trim().lowercase())
        text("search_text", track.searchText)
        int64("added_at_ms", track.addedAtMs)
        bool("has_lyrics", track.hasEmbeddedLyrics || track.sidecarLrcPath != null)
    }

    private fun toAlbumRow(album: IndexedAlbum): Map<String, DbValue> = dbRow {
        text("id", album.id)
        text("sort_title", album.sortTitle)
        text("payload_json", OfflineStoreJson.encodeToString(IndexedAlbum.serializer(), album))
        text("search_text", album.searchText)
    }

    private fun toArtistRow(artist: IndexedArtist): Map<String, DbValue> = dbRow {
        text("id", artist.id)
        text("sort_name", artist.sortName)
        text("payload_json", OfflineStoreJson.encodeToString(IndexedArtist.serializer(), artist))
        text("search_text", artist.searchText)
    }

    private fun toPlaylistRow(playlist: IndexedPlaylist): Map<String, DbValue> = dbRow {
        text("id", playlist.id)
        int64("updated_at_ms", playlist.updatedAtMs)
        text("payload_json", OfflineStoreJson.encodeToString(IndexedPlaylist.serializer(), playlist))
    }

    private fun buildSearchFilter(tokens: List<String>): DbFilter? = when (tokens.size) {
        0 -> null
        1 -> DbFilter.Contains("search_text", tokens[0], ignoreCase = true)
        else -> DbFilter.And(tokens.map { DbFilter.Contains("search_text", it, ignoreCase = true) })
    }

    private fun tokenizeSearchQuery(query: String): List<String> =
        query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(12)

    private fun <T> decodePayload(row: Map<String, DbValue>, serializer: KSerializer<T>): T? {
        val raw = row.getStringOrNull("payload_json") ?: return null
        return runCatchingNonCancellation { OfflineStoreJson.decodeFromString(serializer, raw) }.getOrNull()
    }

    companion object {
        private const val MAX_RECENT_HISTORY = 120
        private const val LOOKUP_CHUNK_SIZE = 250
        private const val CATALOG_PAGE_SIZE = 250
        private const val CATALOG_BULK_PAGE_SIZE = 1000

        fun summarizeGenresAndOrigins(allTracks: List<IndexedTrack>): LibraryTaxonomies {
            val genreCounts = linkedMapOf<String, Pair<String, Int>>()
            val originCounts = linkedMapOf<String, Pair<String, Int>>()
            for (track in allTracks) {
                for (rawGenre in track.genres) {
                    val clean = rawGenre.trim()
                    if (clean.isEmpty()) continue
                    val key = clean.lowercase()
                    val existing = genreCounts[key]
                    genreCounts[key] = (existing?.first ?: clean) to ((existing?.second ?: 0) + 1)
                }
                val origin = track.origin
                if (origin != null && origin.extensionId.isNotBlank()) {
                    val label = origin.extensionName?.takeIf(String::isNotBlank) ?: origin.extensionId
                    val existing = originCounts[origin.extensionId]
                    originCounts[origin.extensionId] = (existing?.first ?: label) to ((existing?.second ?: 0) + 1)
                }
            }
            return LibraryTaxonomies(
                genres = genreCounts.values
                    .map { [name, count] -> IndexedGenreSummary(name, count) }
                    .sortedWith(compareByDescending<IndexedGenreSummary> { it.trackCount }.thenBy { it.name.lowercase() }),
                origins = originCounts.entries
                    .map { [id, pair] -> IndexedOriginSummary(id, pair.first, pair.second) }
                    .sortedByDescending { it.trackCount },
            )
        }
    }
}

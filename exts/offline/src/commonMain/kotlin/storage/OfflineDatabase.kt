package dev.brahmkshatriya.echo.offline.storage

import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.PartialDate
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.offline.CachedArtistImage
import dev.brahmkshatriya.echo.offline.IndexedAlbum
import dev.brahmkshatriya.echo.offline.IndexedArtist
import dev.brahmkshatriya.echo.offline.IndexedArtistRef
import dev.brahmkshatriya.echo.offline.IndexedGenreSummary
import dev.brahmkshatriya.echo.offline.IndexedOriginSummary
import dev.brahmkshatriya.echo.offline.IndexedPlaylist
import dev.brahmkshatriya.echo.offline.IndexedTrack
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.audio.EchoOriginMetadata
import dev.brahmkshatriya.echo.offline.audio.fnv1a64Hex
import dev.brahmkshatriya.echo.offline.extractWebFsaaRootId
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import dev.brahmkshatriya.kmpstorage.db.KmpDbConfigBuilder
import dev.brahmkshatriya.kmpstorage.db.KmpDbDowngradePolicy
import dev.brahmkshatriya.kmpstorage.db.KmpDbRow
import dev.brahmkshatriya.kmpstorage.db.KmpDbSortOrder
import dev.brahmkshatriya.kmpstorage.db.KmpDbWriteSession
import dev.brahmkshatriya.kmpstorage.db.openDatabase
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.random.Random
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private val OfflineDbJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

internal fun offlineNowMs(): Long = Clock.System.now().toEpochMilliseconds()

/**
 * Persistent local-library index backed by `kmpstorage-db` (OS SQLite on native/Android/JVM/iOS,
 * IndexedDB on Web). Stores folder roots, incrementally scanned tracks, materialized albums and
 * artists, user playlists, and liked track IDs.
 */
@OptIn(ExperimentalAtomicApi::class)
class OfflineDatabase(
    private val storage: KmpStorage,
) {
    private val openLock = Mutex()
    private val cacheLock = Mutex()
    private val playlistIdCounter = AtomicLong(0L)
    private var db: KmpDatabase? = null

    private var cacheVersion: Long = 0L
    private var cachedTracks: List<IndexedTrack>? = null
    private var cachedTracksById: Map<String, IndexedTrack>? = null
    private var cachedAlbums: List<IndexedAlbum>? = null
    private var cachedAlbumsById: Map<String, IndexedAlbum>? = null
    private var cachedArtists: List<IndexedArtist>? = null
    private var cachedArtistsById: Map<String, IndexedArtist>? = null

    private suspend fun invalidateCatalogCache() {
        cacheLock.withLock {
            cacheVersion++
            cachedTracks = null
            cachedTracksById = null
            cachedAlbums = null
            cachedAlbumsById = null
            cachedArtists = null
            cachedArtistsById = null
        }
    }

    private suspend fun invalidateAggregatesCache() {
        cacheLock.withLock {
            cacheVersion++
            cachedAlbums = null
            cachedAlbumsById = null
            cachedArtists = null
            cachedArtistsById = null
        }
    }

    private suspend fun ensureDb(): KmpDatabase = openLock.withLock {
        val existing = db
        if (existing != null && !existing.isClosed) return existing
        val opened = storage.openDatabase(
            name = DB_NAME,
            area = KmpStorageArea.Persistent,
            configure = ::configureSchema,
        )
        db = opened
        opened
    }

    suspend fun close() {
        invalidateCatalogCache()
        val toClose = openLock.withLock {
            val current = db
            db = null
            current
        }
        toClose?.close()
    }

    // ---- Roots ----

    suspend fun listRoots(): List<MusicRoot> = ensureDb().read {
        query("roots") { orderBy("added_at_ms", KmpDbSortOrder.Asc) }.map(::rowToRoot)
    }

    suspend fun upsertRoot(root: MusicRoot) {
        ensureDb().write {
            put("roots") {
                "root_id" to root.id
                "label" to root.label
                "uri" to root.uri
                "enabled" to root.enabled
                "added_at_ms" to root.addedAtMs
                "last_scanned_at_ms" to root.lastScannedAtMs
            }
        }
    }

    suspend fun updateRootScanTimestamp(rootId: String, scannedAtMs: Long) {
        ensureDb().write {
            updateByKey("roots", rootId) {
                "last_scanned_at_ms" to scannedAtMs
            }
        }
    }

    suspend fun deleteRoot(rootId: String) {
        ensureDb().write {
            val removedIds = query("tracks") {
                where { "root_id" eq rootId }
            }.mapTo(hashSetOf()) { it.getString("track_id") }
            deleteByKey("roots", rootId)
            deleteWhere("tracks") { "root_id" eq rootId }
            pruneOrphanedTrackReferencesLocked(removedIds)
        }
        invalidateCatalogCache()
    }

    // ---- Tracks / Incremental Scan ----

    suspend fun loadAllTracks(): List<IndexedTrack> {
        val readVersion = cacheLock.withLock {
            cachedTracks?.let { return it }
            cacheVersion
        }
        val loaded = ensureDb().read {
            query("tracks") { orderBy("sort_title", KmpDbSortOrder.Asc) }.map(::rowToTrack)
        }
        val byId = loaded.associateBy { it.id }
        cacheLock.withLock {
            if (cacheVersion == readVersion) {
                cachedTracks = loaded
                cachedTracksById = byId
            }
        }
        return loaded
    }

    suspend fun loadTracksById(): Map<String, IndexedTrack> {
        cacheLock.withLock {
            cachedTracksById?.let { return it }
        }
        val loaded = loadAllTracks()
        return cacheLock.withLock { cachedTracksById } ?: loaded.associateBy { it.id }
    }

    suspend fun getTrack(trackId: String): IndexedTrack? {
        cacheLock.withLock {
            cachedTracksById?.let { return it[trackId] }
        }
        return ensureDb().read {
            get("tracks", trackId)?.let(::rowToTrack)
        }
    }

    suspend fun getTracksByIds(ids: Collection<String>): Map<String, IndexedTrack> {
        if (ids.isEmpty()) return emptyMap()
        cacheLock.withLock {
            cachedTracksById?.let { map ->
                val result = linkedMapOf<String, IndexedTrack>()
                for (id in ids) {
                    map[id]?.let { result[id] = it }
                }
                return result
            }
        }
        return ensureDb().read {
            val result = linkedMapOf<String, IndexedTrack>()
            for (id in ids) {
                get("tracks", id)?.let { result[id] = rowToTrack(it) }
            }
            result
        }
    }

    suspend fun trackCount(): Long {
        cacheLock.withLock {
            cachedTracks?.let { return it.size.toLong() }
        }
        return ensureDb().count("tracks")
    }

    suspend fun replaceIndexedCatalog(
        upsertedTracks: List<IndexedTrack>,
        removedTrackIds: Collection<String>,
        albums: List<IndexedAlbum>,
        artists: List<IndexedArtist>,
    ) {
        val removedSet = if (removedTrackIds is Set<String>) removedTrackIds else removedTrackIds.toHashSet()
        ensureDb().write {
            for (removedId in removedSet) {
                deleteByKey("tracks", removedId)
            }
            if (removedSet.isNotEmpty()) {
                pruneOrphanedTrackReferencesLocked(removedSet)
            }
            for (track in upsertedTracks) {
                putTrackLocked(track)
            }
            clear("albums")
            for (album in albums) {
                putAlbumLocked(album)
            }
            clear("artists")
            for (artist in artists) {
                putArtistLocked(artist)
            }
        }
        invalidateCatalogCache()
    }

    suspend fun rebuildAggregatesOnly(
        albums: List<IndexedAlbum>,
        artists: List<IndexedArtist>,
    ) {
        ensureDb().write {
            clear("albums")
            for (album in albums) putAlbumLocked(album)
            clear("artists")
            for (artist in artists) putArtistLocked(artist)
        }
        invalidateAggregatesCache()
    }

    private suspend fun KmpDbWriteSession.pruneOrphanedTrackReferencesLocked(removedSet: Set<String>) {
        if (removedSet.isEmpty()) return
        for (id in removedSet) {
            deleteByKey("liked_tracks", id)
        }
        val entries = query("playlist_tracks") {
            orderBy("position", KmpDbSortOrder.Asc)
        }
        val keptByPlaylist = linkedMapOf<String, MutableList<Pair<String, Long>>>()
        val dirtyPlaylists = hashSetOf<String>()
        for (row in entries) {
            val playlistId = row.getString("playlist_id")
            val trackId = row.getString("track_id")
            if (trackId in removedSet) {
                dirtyPlaylists += playlistId
            } else {
                val addedAt = row.getLong("added_at_ms")
                keptByPlaylist.getOrPut(playlistId) { mutableListOf() } += trackId to addedAt
            }
        }
        for (playlistId in dirtyPlaylists) {
            deleteWhere("playlist_tracks") { "playlist_id" eq playlistId }
            val kept = keptByPlaylist[playlistId].orEmpty()
            for (idx in kept.indices) {
                val (trackId, addedAt) = kept[idx]
                put("playlist_tracks") {
                    "playlist_id" to playlistId
                    "position" to idx.toLong()
                    "track_id" to trackId
                    "added_at_ms" to addedAt
                }
            }
        }
    }

    // ---- Albums & Artists ----

    suspend fun loadAllAlbums(): List<IndexedAlbum> {
        val readVersion = cacheLock.withLock {
            cachedAlbums?.let { return it }
            cacheVersion
        }
        val loaded = ensureDb().read {
            query("albums") { orderBy("sort_title", KmpDbSortOrder.Asc) }.map(::rowToAlbum)
        }
        val byId = loaded.associateBy { it.id }
        cacheLock.withLock {
            if (cacheVersion == readVersion) {
                cachedAlbums = loaded
                cachedAlbumsById = byId
            }
        }
        return loaded
    }

    suspend fun loadAlbumsById(): Map<String, IndexedAlbum> {
        cacheLock.withLock {
            cachedAlbumsById?.let { return it }
        }
        val loaded = loadAllAlbums()
        return cacheLock.withLock {
            cachedAlbumsById ?: loaded.associateBy { it.id }
        }
    }

    suspend fun getAlbum(albumId: String): IndexedAlbum? {
        cacheLock.withLock {
            cachedAlbumsById?.let { return it[albumId] }
        }
        return ensureDb().read {
            get("albums", albumId)?.let(::rowToAlbum)
        }
    }

    suspend fun loadAlbumTracks(albumId: String): List<IndexedTrack> {
        cacheLock.withLock {
            cachedTracks?.let { all ->
                return all.filter { it.albumId == albumId }.sortedWith(
                    compareBy<IndexedTrack> { it.discNumber ?: 0 }
                        .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                        .thenBy { it.sortTitle },
                )
            }
        }
        return ensureDb().read {
            query("tracks") {
                where { "album_id" eq albumId }
                orderBy("disc_number", KmpDbSortOrder.Asc)
                orderBy("track_number", KmpDbSortOrder.Asc)
                orderBy("sort_title", KmpDbSortOrder.Asc)
            }.map(::rowToTrack)
        }
    }

    suspend fun loadAllArtists(): List<IndexedArtist> {
        val readVersion = cacheLock.withLock {
            cachedArtists?.let { return it }
            cacheVersion
        }
        val loaded = ensureDb().read {
            query("artists") { orderBy("sort_name", KmpDbSortOrder.Asc) }.map(::rowToArtist)
        }
        val byId = loaded.associateBy { it.id }
        cacheLock.withLock {
            if (cacheVersion == readVersion) {
                cachedArtists = loaded
                cachedArtistsById = byId
            }
        }
        return loaded
    }

    suspend fun loadArtistsById(): Map<String, IndexedArtist> {
        cacheLock.withLock {
            cachedArtistsById?.let { return it }
        }
        val loaded = loadAllArtists()
        return cacheLock.withLock {
            cachedArtistsById ?: loaded.associateBy { it.id }
        }
    }

    suspend fun getArtist(artistId: String): IndexedArtist? {
        cacheLock.withLock {
            cachedArtistsById?.let { return it[artistId] }
        }
        return ensureDb().read {
            get("artists", artistId)?.let(::rowToArtist)
        }
    }

    // ---- Cached Artist Portraits ----

    suspend fun loadAllArtistImages(): Map<String, CachedArtistImage> = ensureDb().read {
        query("artist_images") {}.associate { row ->
            val entry = rowToArtistImage(row)
            entry.artistId to entry
        }
    }

    suspend fun upsertArtistImage(entry: CachedArtistImage) {
        ensureDb().write {
            put("artist_images") {
                "artist_id" to entry.artistId
                "artist_name" to entry.artistName
                "image_url" to entry.imageUrl
                "cover_key" to entry.coverKey
                "fetched_at_ms" to entry.fetchedAtMs
            }
        }
    }

    suspend fun clearArtistImages() {
        ensureDb().write {
            clear("artist_images")
        }
    }

    data class LibraryTaxonomies(
        val genres: List<IndexedGenreSummary>,
        val origins: List<IndexedOriginSummary>,
    )

    suspend fun listGenresAndOrigins(): LibraryTaxonomies =
        summarizeGenresAndOrigins(loadAllTracks())

    // ---- Likes ----

    suspend fun isTrackLiked(trackId: String): Boolean = ensureDb().read {
        get("liked_tracks", trackId) != null
    }

    suspend fun setTrackLiked(trackId: String, liked: Boolean) {
        val now = offlineNowMs()
        ensureDb().write {
            if (liked) {
                put("liked_tracks") {
                    "track_id" to trackId
                    "liked_at_ms" to now
                }
            } else {
                deleteByKey("liked_tracks", trackId)
            }
        }
    }

    suspend fun listLikedTrackIds(): List<String> = ensureDb().read {
        query("liked_tracks") {
            orderBy("liked_at_ms", KmpDbSortOrder.Desc)
        }.map { it.getString("track_id") }
    }

    // ---- Playlists ----

    suspend fun listPlaylists(): List<IndexedPlaylist> = ensureDb().read {
        val headers = query("playlists") { orderBy("updated_at_ms", KmpDbSortOrder.Desc) }
        if (headers.isEmpty()) return@read emptyList()
        val membersByPlaylist = linkedMapOf<String, MutableList<String>>()
        val allMembers = query("playlist_tracks") { orderBy("position", KmpDbSortOrder.Asc) }
        for (row in allMembers) {
            val playlistId = row.getString("playlist_id")
            val trackId = row.getString("track_id")
            membersByPlaylist.getOrPut(playlistId) { mutableListOf() } += trackId
        }
        headers.map { row ->
            val id = row.getString("playlist_id")
            IndexedPlaylist(
                id = id,
                title = row.getString("title"),
                description = row.getStringOrNull("description"),
                createdAtMs = row.getLong("created_at_ms"),
                updatedAtMs = row.getLong("updated_at_ms"),
                trackIds = membersByPlaylist[id].orEmpty(),
            )
        }
    }

    suspend fun getPlaylist(playlistId: String): IndexedPlaylist? = ensureDb().read {
        val row = get("playlists", playlistId) ?: return@read null
        val members = query("playlist_tracks") {
            where { "playlist_id" eq playlistId }
            orderBy("position", KmpDbSortOrder.Asc)
        }.map { it.getString("track_id") }
        IndexedPlaylist(
            id = playlistId,
            title = row.getString("title"),
            description = row.getStringOrNull("description"),
            createdAtMs = row.getLong("created_at_ms"),
            updatedAtMs = row.getLong("updated_at_ms"),
            trackIds = members,
        )
    }

    suspend fun createPlaylist(title: String, description: String?): IndexedPlaylist {
        val now = offlineNowMs()
        val cleanTitle = title.trim()
        val cleanDescription = description?.trim()?.takeIf { it.isNotEmpty() }
        val seq = playlistIdCounter.addAndFetch(1L)
        val salt = Random.nextLong()
        val id = "pl_${fnv1a64Hex("$cleanTitle:$now:$seq:$salt")}"
        ensureDb().write {
            put("playlists") {
                "playlist_id" to id
                "title" to cleanTitle
                "description" to cleanDescription
                "created_at_ms" to now
                "updated_at_ms" to now
            }
        }
        return IndexedPlaylist(id, cleanTitle, cleanDescription, now, now, emptyList())
    }

    suspend fun updatePlaylistMetadata(playlistId: String, title: String, description: String?) {
        val now = offlineNowMs()
        ensureDb().write {
            updateByKey("playlists", playlistId) {
                "title" to title.trim()
                "description" to description?.trim()?.takeIf { it.isNotEmpty() }
                "updated_at_ms" to now
            }
        }
    }

    suspend fun deletePlaylist(playlistId: String) {
        ensureDb().write {
            deleteByKey("playlists", playlistId)
            deleteWhere("playlist_tracks") { "playlist_id" eq playlistId }
        }
    }

    suspend fun replacePlaylistTracks(playlistId: String, trackIds: List<String>) {
        val now = offlineNowMs()
        ensureDb().write {
            deleteWhere("playlist_tracks") { "playlist_id" eq playlistId }
            for (index in trackIds.indices) {
                put("playlist_tracks") {
                    "playlist_id" to playlistId
                    "position" to index.toLong()
                    "track_id" to trackIds[index]
                    "added_at_ms" to now
                }
            }
            updateByKey("playlists", playlistId) {
                "updated_at_ms" to now
            }
        }
    }

    // ---- Serialization helpers ----

    private suspend fun KmpDbWriteSession.putTrackLocked(track: IndexedTrack) {
        put("tracks") {
            "track_id" to track.id
            "root_id" to track.rootId
            "relative_path" to track.relativePath
            "folder_path" to track.folderPath
            "play_uri" to track.playUri
            "file_size" to track.fileSize
            "mtime_ms" to track.mtimeMs
            "title" to track.title
            "sort_title" to track.sortTitle
            "album_id" to track.albumId
            "album_title" to track.albumTitle
            "artist_names" to track.artistNames
            "artists_json" to OfflineDbJson.encodeToString(ListSerializer(IndexedArtistRef.serializer()), track.artists)
            "album_artists_json" to OfflineDbJson.encodeToString(ListSerializer(IndexedArtistRef.serializer()), track.albumArtists)
            "genres_json" to OfflineDbJson.encodeToString(ListSerializer(String.serializer()), track.genres)
            "track_number" to track.trackNumber?.toLong()
            "disc_number" to track.discNumber?.toLong()
            "year" to track.year?.toLong()
            "release_date_json" to track.releaseDate?.let { OfflineDbJson.encodeToString(PartialDate.serializer(), it) }
            "duration_ms" to track.durationMs
            "bitrate_kbps" to track.bitrateKbps?.toLong()
            "sample_rate_hz" to track.sampleRateHz?.toLong()
            "bit_depth" to track.bitDepth?.toLong()
            "codec" to track.codec
            "mime_type" to track.mimeType
            "cover_key" to track.coverKey
            "folder_cover_uri" to track.folderCoverUri
            "has_embedded_lyrics" to track.hasEmbeddedLyrics
            "sidecar_lrc_path" to track.sidecarLrcPath
            "sidecar_lrc_uri" to track.sidecarLrcUri
            "replay_gain_json" to track.replayGain?.let { OfflineDbJson.encodeToString(ReplayGain.serializer(), it) }
            "chapters_json" to track.chapters.takeIf { it.isNotEmpty() }?.let {
                OfflineDbJson.encodeToString(ListSerializer(Chapter.serializer()), it)
            }
            "origin_ext_id" to track.origin?.extensionId
            "origin_ext_name" to track.origin?.extensionName
            "origin_json" to track.origin?.encode()
            "added_at_ms" to track.addedAtMs
            "search_text" to track.searchText
        }
    }

    private suspend fun KmpDbWriteSession.putAlbumLocked(album: IndexedAlbum) {
        put("albums") {
            "album_id" to album.id
            "title" to album.title
            "sort_title" to album.sortTitle
            "artist_names" to album.artistNames
            "artists_json" to OfflineDbJson.encodeToString(ListSerializer(IndexedArtistRef.serializer()), album.artists)
            "year" to album.year?.toLong()
            "track_count" to album.trackCount.toLong()
            "duration_ms" to album.durationMs
            "cover_key" to album.coverKey
            "folder_cover_uri" to album.folderCoverUri
            "added_at_ms" to album.addedAtMs
            "search_text" to album.searchText
        }
    }

    private suspend fun KmpDbWriteSession.putArtistLocked(artist: IndexedArtist) {
        put("artists") {
            "artist_id" to artist.id
            "name" to artist.name
            "sort_name" to artist.sortName
            "track_count" to artist.trackCount.toLong()
            "album_count" to artist.albumCount.toLong()
            "cover_key" to artist.coverKey
            "folder_cover_uri" to artist.folderCoverUri
            "search_text" to artist.searchText
        }
    }

    private fun rowToRoot(row: KmpDbRow): MusicRoot = MusicRoot(
        id = row.getString("root_id"),
        label = row.getString("label"),
        uri = row.getString("uri"),
        enabled = row.getBoolean("enabled"),
        addedAtMs = row.getLong("added_at_ms"),
        lastScannedAtMs = row.getLong("last_scanned_at_ms"),
    )

    private fun rowToTrack(row: KmpDbRow): IndexedTrack = IndexedTrack(
        id = row.getString("track_id"),
        rootId = row.getString("root_id"),
        relativePath = row.getString("relative_path"),
        folderPath = row.getString("folder_path"),
        playUri = row.getString("play_uri"),
        fileSize = row.getLong("file_size"),
        mtimeMs = row.getLong("mtime_ms"),
        title = row.getString("title"),
        sortTitle = row.getString("sort_title"),
        albumId = row.getStringOrNull("album_id"),
        albumTitle = row.getStringOrNull("album_title"),
        artistNames = row.getString("artist_names"),
        artists = decodeArtistRefs(row.getStringOrNull("artists_json")),
        albumArtists = decodeArtistRefs(row.getStringOrNull("album_artists_json")),
        genres = decodeStrings(row.getStringOrNull("genres_json")),
        trackNumber = row.getLongOrNull("track_number")?.toInt(),
        discNumber = row.getLongOrNull("disc_number")?.toInt(),
        year = row.getLongOrNull("year")?.toInt(),
        releaseDate = row.getStringOrNull("release_date_json")?.let {
            runCatching { OfflineDbJson.decodeFromString(PartialDate.serializer(), it) }.getOrNull()
        },
        durationMs = row.getLongOrNull("duration_ms"),
        bitrateKbps = row.getLongOrNull("bitrate_kbps")?.toInt(),
        sampleRateHz = row.getLongOrNull("sample_rate_hz")?.toInt(),
        bitDepth = row.getLongOrNull("bit_depth")?.toInt(),
        codec = row.getStringOrNull("codec"),
        mimeType = row.getStringOrNull("mime_type"),
        coverKey = row.getStringOrNull("cover_key"),
        folderCoverUri = row.getStringOrNull("folder_cover_uri"),
        hasEmbeddedLyrics = row.getBoolean("has_embedded_lyrics"),
        sidecarLrcPath = row.getStringOrNull("sidecar_lrc_path"),
        sidecarLrcUri = row.getStringOrNull("sidecar_lrc_uri"),
        replayGain = row.getStringOrNull("replay_gain_json")?.let {
            runCatching { OfflineDbJson.decodeFromString(ReplayGain.serializer(), it) }.getOrNull()
        },
        chapters = row.getStringOrNull("chapters_json")?.let {
            runCatching { OfflineDbJson.decodeFromString(ListSerializer(Chapter.serializer()), it) }.getOrNull()
        }.orEmpty(),
        origin = EchoOriginMetadata.decodeOrNull(row.getStringOrNull("origin_json")),
        addedAtMs = row.getLong("added_at_ms"),
        searchText = row.getString("search_text"),
    )

    private fun rowToAlbum(row: KmpDbRow): IndexedAlbum {
        val folderCoverUri = row.getStringOrNull("folder_cover_uri")
        return IndexedAlbum(
            id = row.getString("album_id"),
            title = row.getString("title"),
            sortTitle = row.getString("sort_title"),
            artistNames = row.getString("artist_names"),
            artists = decodeArtistRefs(row.getStringOrNull("artists_json")),
            year = row.getLongOrNull("year")?.toInt(),
            trackCount = row.getLong("track_count").toInt(),
            durationMs = row.getLong("duration_ms"),
            coverKey = row.getStringOrNull("cover_key"),
            folderCoverUri = folderCoverUri,
            addedAtMs = row.getLong("added_at_ms"),
            searchText = row.getString("search_text"),
            coverRootId = extractWebFsaaRootId(folderCoverUri),
        )
    }

    private fun rowToArtist(row: KmpDbRow): IndexedArtist {
        val folderCoverUri = row.getStringOrNull("folder_cover_uri")
        return IndexedArtist(
            id = row.getString("artist_id"),
            name = row.getString("name"),
            sortName = row.getString("sort_name"),
            trackCount = row.getLong("track_count").toInt(),
            albumCount = row.getLong("album_count").toInt(),
            coverKey = row.getStringOrNull("cover_key"),
            folderCoverUri = folderCoverUri,
            searchText = row.getString("search_text"),
            coverRootId = extractWebFsaaRootId(folderCoverUri),
        )
    }

    private fun rowToArtistImage(row: KmpDbRow): CachedArtistImage = CachedArtistImage(
        artistId = row.getString("artist_id"),
        artistName = row.getString("artist_name"),
        imageUrl = row.getStringOrNull("image_url"),
        coverKey = row.getStringOrNull("cover_key"),
        fetchedAtMs = row.getLong("fetched_at_ms"),
    )

    private fun decodeArtistRefs(raw: String?): List<IndexedArtistRef> = raw?.let {
        runCatching { OfflineDbJson.decodeFromString(ListSerializer(IndexedArtistRef.serializer()), it) }.getOrNull()
    }.orEmpty()

    private fun decodeStrings(raw: String?): List<String> = raw?.let {
        runCatching { OfflineDbJson.decodeFromString(ListSerializer(String.serializer()), it) }.getOrNull()
    }.orEmpty()

    companion object {
        private const val DB_NAME: String = "echo_offline_library"
        private const val SCHEMA_VERSION: Int = 2

        /**
         * Summarizes genres (case-insensitively merged to avoid duplicate category keys) and
         * extension origins across [tracks].
         */
        fun summarizeGenresAndOrigins(tracks: List<IndexedTrack>): LibraryTaxonomies {
            val genreNames = linkedMapOf<String, String>()
            val genreCounts = linkedMapOf<String, Int>()
            val originCounts = linkedMapOf<String, Pair<String, Int>>()
            val seenTrackGenres = hashSetOf<String>()

            for (track in tracks) {
                seenTrackGenres.clear()
                for (rawGenre in track.genres) {
                    val trimmed = rawGenre.trim()
                    if (trimmed.isEmpty()) continue
                    val key = trimmed.lowercase()
                    if (!seenTrackGenres.add(key)) continue
                    val existingName = genreNames[key]
                    if (existingName == null || preferGenreDisplayName(existingName, trimmed)) {
                        genreNames[key] = trimmed
                    }
                    genreCounts[key] = (genreCounts[key] ?: 0) + 1
                }
                val origin = track.origin ?: continue
                val label = origin.extensionName?.takeIf { it.isNotBlank() } ?: origin.extensionId
                val prev = originCounts[origin.extensionId]?.second ?: 0
                originCounts[origin.extensionId] = label to (prev + 1)
            }

            val genres = genreCounts.entries
                .map { [key, count] -> IndexedGenreSummary(genreNames[key] ?: key, count) }
                .sortedBy { it.name.lowercase() }
            val origins = originCounts.entries
                .map { IndexedOriginSummary(it.key, it.value.first, it.value.second) }
                .sortedBy { it.extensionName.lowercase() }
            return LibraryTaxonomies(genres = genres, origins = origins)
        }

        private fun preferGenreDisplayName(existing: String, candidate: String): Boolean {
            val existingHasUpper = existing.any { it.isUpperCase() }
            val candidateHasUpper = candidate.any { it.isUpperCase() }
            val existingAllUpper = existingHasUpper && existing.none { it.isLowerCase() }
            val candidateMixed = candidateHasUpper && candidate.any { it.isLowerCase() }
            return (!existingHasUpper && candidateHasUpper) || (existingAllUpper && candidateMixed)
        }

        private fun configureSchema(builder: KmpDbConfigBuilder) {
            builder.version = SCHEMA_VERSION
            builder.downgradePolicy = KmpDbDowngradePolicy.DestructiveRecreate

            builder.table("roots") {
                text("root_id")
                text("label")
                text("uri")
                boolean("enabled")
                integer("added_at_ms")
                integer("last_scanned_at_ms")
                primaryKey("root_id")
            }

            builder.table("tracks") {
                text("track_id")
                text("root_id")
                text("relative_path")
                text("folder_path")
                text("play_uri")
                integer("file_size")
                integer("mtime_ms")
                text("title")
                text("sort_title")
                text("album_id", nullable = true)
                text("album_title", nullable = true)
                text("artist_names")
                text("artists_json")
                text("album_artists_json")
                text("genres_json")
                integer("track_number", nullable = true)
                integer("disc_number", nullable = true)
                integer("year", nullable = true)
                text("release_date_json", nullable = true)
                integer("duration_ms", nullable = true)
                integer("bitrate_kbps", nullable = true)
                integer("sample_rate_hz", nullable = true)
                integer("bit_depth", nullable = true)
                text("codec", nullable = true)
                text("mime_type", nullable = true)
                text("cover_key", nullable = true)
                text("folder_cover_uri", nullable = true)
                boolean("has_embedded_lyrics")
                text("sidecar_lrc_path", nullable = true)
                text("sidecar_lrc_uri", nullable = true)
                text("replay_gain_json", nullable = true)
                text("chapters_json", nullable = true)
                text("origin_ext_id", nullable = true)
                text("origin_ext_name", nullable = true)
                text("origin_json", nullable = true)
                integer("added_at_ms")
                text("search_text")
                primaryKey("track_id")
                index("idx_tracks_root", "root_id")
                index("idx_tracks_album", "album_id")
                index("idx_tracks_added", "added_at_ms")
                index("idx_tracks_sort", "sort_title")
            }

            builder.table("albums") {
                text("album_id")
                text("title")
                text("sort_title")
                text("artist_names")
                text("artists_json")
                integer("year", nullable = true)
                integer("track_count")
                integer("duration_ms")
                text("cover_key", nullable = true)
                text("folder_cover_uri", nullable = true)
                integer("added_at_ms")
                text("search_text")
                primaryKey("album_id")
                index("idx_albums_sort", "sort_title")
                index("idx_albums_added", "added_at_ms")
            }

            builder.table("artists") {
                text("artist_id")
                text("name")
                text("sort_name")
                integer("track_count")
                integer("album_count")
                text("cover_key", nullable = true)
                text("folder_cover_uri", nullable = true)
                text("search_text")
                primaryKey("artist_id")
                index("idx_artists_sort", "sort_name")
            }

            builder.table("playlists") {
                text("playlist_id")
                text("title")
                text("description", nullable = true)
                integer("created_at_ms")
                integer("updated_at_ms")
                primaryKey("playlist_id")
                index("idx_playlists_updated", "updated_at_ms")
            }

            builder.table("playlist_tracks") {
                text("playlist_id")
                integer("position")
                text("track_id")
                integer("added_at_ms")
                primaryKey("playlist_id", "position")
                index("idx_playlist_tracks_track", "track_id")
            }

            builder.table("liked_tracks") {
                text("track_id")
                integer("liked_at_ms")
                primaryKey("track_id")
                index("idx_liked_tracks_time", "liked_at_ms")
            }

            builder.table("artist_images") {
                text("artist_id")
                text("artist_name")
                text("image_url", nullable = true)
                text("cover_key", nullable = true)
                integer("fetched_at_ms")
                primaryKey("artist_id")
            }
        }
    }
}

package dev.brahmkshatriya.echo.app.storage

import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import dev.brahmkshatriya.kmpstorage.db.KmpDbReadSession
import dev.brahmkshatriya.kmpstorage.db.KmpDbSortOrder
import dev.brahmkshatriya.kmpstorage.db.KmpDbWriteSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

data class PlayHistoryEntry(
    val id: Long,
    val extensionId: String,
    val accountKey: String,
    val track: Track,
    val playedAtMs: Long,
    val listenedMs: Long,
    val durationMs: Long?,
    val completed: Boolean,
    val source: QueueSource?,
)

data class TrackPlayStats(
    val extensionId: String,
    val accountKey: String,
    val trackId: String,
    val playCount: Long,
    val totalListenedMs: Long,
    val firstPlayedAtMs: Long,
    val lastPlayedAtMs: Long,
    val track: Track?,
)

class EchoHistoryRepository internal constructor(
    private val openDb: suspend () -> KmpDatabase,
) {
    suspend fun recordPlay(
        extensionId: String,
        accountId: String?,
        track: Track,
        listenedMs: Long,
        durationMs: Long?,
        completed: Boolean,
        source: QueueSource?,
    ): Long = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        val accountKey = normalizeAccountKey(accountId)
        val clampedListened = listenedMs.coerceAtLeast(0L)
        val trackJson = EchoStorageJson.encodeToString(Track.serializer(), track)
        val sourceJson = source?.toPersisted()?.let {
            EchoStorageJson.encodeToString(PersistedQueueSource.serializer(), it)
        }
        val artistNames = track.extractArtistNames()
        val albumTitle = track.extractAlbumTitle()
        val artworkUrl = track.extractArtworkUrl()
        val resolvedDur = durationMs?.takeIf { it > 0L } ?: track.durationMs

        db.write {
            upsertMediaItemLocked(extensionId, track, now)
            val historyId = insert("play_history") {
                "extension_id" to extensionId
                "account_key" to accountKey
                "track_id" to track.id
                "title" to track.title
                "artist_names" to artistNames
                "album_title" to albumTitle
                "artwork_url" to artworkUrl
                "duration_ms" to resolvedDur
                "listened_ms" to clampedListened
                "completed" to completed
                "played_at_ms" to now
                "source_json" to sourceJson
                "track_json" to trackJson
            }
            val existingStats = get("track_stats", extensionId, accountKey, track.id)
            put("track_stats") {
                "extension_id" to extensionId
                "account_key" to accountKey
                "track_id" to track.id
                "play_count" to ((existingStats?.getLong("play_count") ?: 0L) + 1L)
                "total_listened_ms" to ((existingStats?.getLong("total_listened_ms") ?: 0L) + clampedListened)
                "first_played_at_ms" to (existingStats?.getLong("first_played_at_ms") ?: now)
                "last_played_at_ms" to now
            }
            historyId
        }
    }

    suspend fun updatePlayProgress(
        historyId: Long,
        extensionId: String,
        accountId: String?,
        trackId: String,
        sessionListenedMs: Long,
        deltaListenedMs: Long,
        completed: Boolean,
    ) {
        if (historyId <= 0L) return
        val db = openDb()
        val accountKey = normalizeAccountKey(accountId)
        val clampedTotal = sessionListenedMs.coerceAtLeast(0L)
        val clampedDelta = deltaListenedMs.coerceAtLeast(0L)
        db.write {
            val row = get("play_history", historyId)
            if (row != null) {
                val mergedListened = maxOf(row.getLong("listened_ms"), clampedTotal)
                val mergedCompleted = row.getBoolean("completed") || completed
                updateByKey("play_history", historyId) {
                    "listened_ms" to mergedListened
                    "completed" to mergedCompleted
                }
            }
            if (clampedDelta > 0L) {
                val stats = get("track_stats", extensionId, accountKey, trackId)
                if (stats != null) {
                    updateByKey("track_stats", extensionId, accountKey, trackId) {
                        "total_listened_ms" to (stats.getLong("total_listened_ms") + clampedDelta)
                    }
                }
            }
        }
    }

    suspend fun upsertMediaItem(extensionId: String, item: MediaItem) = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        db.write {
            upsertMediaItemLocked(extensionId, item, now)
        }
    }

    suspend fun recentHistory(
        limit: Int = 50,
        extensionId: String? = null,
        accountId: String? = null,
    ): List<PlayHistoryEntry> = withContext(Dispatchers.Default) {
        val db = openDb()
        db.read { queryRecentHistory(limit, extensionId, accountId) }
    }

    fun observeRecentHistory(
        limit: Int = 50,
        extensionId: String? = null,
        accountId: String? = null,
    ): Flow<List<PlayHistoryEntry>> = flow {
        val db = openDb()
        emitAll(
            db.observe(setOf("play_history")) {
                queryRecentHistory(limit, extensionId, accountId)
            },
        )
    }.flowOn(Dispatchers.Default)

    suspend fun topTracks(
        limit: Int = 30,
        extensionId: String? = null,
        accountId: String? = null,
    ): List<TrackPlayStats> = withContext(Dispatchers.Default) {
        val db = openDb()
        val accountKey = accountId?.let(::normalizeAccountKey)
        db.read {
            val rows = query("track_stats") {
                if (extensionId != null || accountKey != null) {
                    where {
                        if (extensionId != null) "extension_id" eq extensionId
                        if (accountKey != null) "account_key" eq accountKey
                    }
                }
                orderBy("play_count", KmpDbSortOrder.Desc)
                orderBy("total_listened_ms", KmpDbSortOrder.Desc)
                limit(limit.coerceAtLeast(1))
            }
            if (rows.isEmpty()) return@read emptyList()
            val extIds = rows.mapTo(LinkedHashSet()) { it.getString("extension_id") }
            val trackIds = rows.mapTo(LinkedHashSet()) { it.getString("track_id") }
            val mediaRows = query("media_items") {
                where {
                    "extension_id" isIn extIds
                    "item_kind" eq "Track"
                    "item_id" isIn trackIds
                }
            }
            val tracksByKey = HashMap<Pair<String, String>, Track>(mediaRows.size * 2)
            for (mediaRow in mediaRows) {
                val track = decodeTrackOrNull(mediaRow.getString("payload_json")) ?: continue
                tracksByKey[mediaRow.getString("extension_id") to mediaRow.getString("item_id")] = track
            }
            rows.map { row ->
                val extId = row.getString("extension_id")
                val trackId = row.getString("track_id")
                TrackPlayStats(
                    extensionId = extId,
                    accountKey = row.getString("account_key"),
                    trackId = trackId,
                    playCount = row.getLong("play_count"),
                    totalListenedMs = row.getLong("total_listened_ms"),
                    firstPlayedAtMs = row.getLong("first_played_at_ms"),
                    lastPlayedAtMs = row.getLong("last_played_at_ms"),
                    track = tracksByKey[extId to trackId],
                )
            }
        }
    }

    /** Tokenized substring search across all locally cached/played media items. */
    suspend fun searchKnownMedia(
        query: String,
        extensionId: String? = null,
        limit: Int = 30,
    ): List<Pair<String, MediaItem>> = withContext(Dispatchers.Default) {
        val tokens = query.trim()
            .lowercase()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return@withContext emptyList()
        val db = openDb()
        val rows = db.query("media_items") {
            where {
                if (extensionId != null) "extension_id" eq extensionId
                for (token in tokens) {
                    "search_text".contains(token, ignoreCase = false)
                }
            }
            orderBy("updated_at_ms", KmpDbSortOrder.Desc)
            limit(limit.coerceAtLeast(1))
        }
        rows.mapNotNull { row ->
            val item = decodeMediaOrNull(row.getString("payload_json")) ?: return@mapNotNull null
            row.getString("extension_id") to item
        }
    }

    suspend fun historyCount(): Long {
        val db = openDb()
        return db.count("play_history")
    }

    fun observeHistoryCount(): Flow<Long> = flow {
        val db = openDb()
        emitAll(db.observeCount("play_history"))
    }

    suspend fun clearHistory() {
        val db = openDb()
        db.write {
            clear("play_history")
            clear("track_stats")
        }
    }

    private suspend fun KmpDbReadSession.queryRecentHistory(
        limit: Int,
        extensionId: String?,
        accountId: String?,
    ): List<PlayHistoryEntry> {
        val accountKey = accountId?.let(::normalizeAccountKey)
        val rows = query("play_history") {
            if (extensionId != null || accountKey != null) {
                where {
                    if (extensionId != null) "extension_id" eq extensionId
                    if (accountKey != null) "account_key" eq accountKey
                }
            }
            orderBy("played_at_ms", KmpDbSortOrder.Desc)
            orderBy("id", KmpDbSortOrder.Desc)
            limit(limit.coerceAtLeast(1))
        }
        return rows.mapNotNull { row ->
            val track = decodeTrackOrNull(row.getString("track_json")) ?: return@mapNotNull null
            val source = row.getStringOrNull("source_json")?.let { raw ->
                decodeJsonOrNull {
                    EchoStorageJson.decodeFromString(PersistedQueueSource.serializer(), raw)
                }?.toModel()
            }
            PlayHistoryEntry(
                id = row.getLong("id"),
                extensionId = row.getString("extension_id"),
                accountKey = row.getString("account_key"),
                track = track,
                playedAtMs = row.getLong("played_at_ms"),
                listenedMs = row.getLong("listened_ms"),
                durationMs = row.getLongOrNull("duration_ms"),
                completed = row.getBoolean("completed"),
                source = source,
            )
        }
    }

    private suspend fun KmpDbWriteSession.upsertMediaItemLocked(
        extensionId: String,
        item: MediaItem,
        now: Long,
    ) {
        val kind = item.storageKind()
        val existing = get("media_items", extensionId, kind, item.id)
        val payloadJson = EchoStorageJson.encodeToString(MediaItem.serializer(), item)
        put("media_items") {
            "extension_id" to extensionId
            "item_kind" to kind
            "item_id" to item.id
            "title" to item.title
            "subtitle" to item.subtitle.orEmpty()
            "artist_names" to item.extractArtistNames()
            "album_title" to item.extractAlbumTitle()
            "search_text" to item.buildSearchText()
            "duration_ms" to (item.extractDurationMs() ?: existing?.getLongOrNull("duration_ms"))
            "artwork_url" to (item.extractArtworkUrl() ?: existing?.getStringOrNull("artwork_url"))
            "payload_json" to payloadJson
            "updated_at_ms" to now
        }
    }
}

internal fun decodeTrackOrNull(raw: String): Track? = decodeJsonOrNull {
    EchoStorageJson.decodeFromString(Track.serializer(), raw)
}

internal fun decodeMediaOrNull(raw: String): MediaItem? = decodeJsonOrNull {
    EchoStorageJson.decodeFromString(MediaItem.serializer(), raw)
}

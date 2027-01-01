package dev.brahmkshatriya.echo.app.storage

import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import dev.brahmkshatriya.kmpstorage.db.KmpDbReadSession
import dev.brahmkshatriya.kmpstorage.db.KmpDbSortOrder
import dev.brahmkshatriya.kmpstorage.db.KmpDbWriteSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

internal const val UNKNOWN_TRACK_EXTENSION_ID: String = "__unknown__"

private const val LYRICS_HIT_FRESH_TTL_MS: Long = 14L * 86_400_000L
private const val LYRICS_MISS_FRESH_TTL_MS: Long = 12L * 3_600_000L
private const val LYRICS_MAX_STALE_MS: Long = 30L * 86_400_000L
private const val MAX_LYRICS_CACHE_ENTRIES: Int = 500
private const val MAX_LYRICS_SELECTION_ENTRIES: Int = 500
private const val MAX_LYRICS_SELECTION_HISTORY_PER_TRACK: Int = 5
private const val MAX_LYRICS_SELECTION_HISTORY_ENTRIES: Int = 500
private const val MAX_LYRICS_SEARCH_HISTORY_PER_TRACK: Int = 5
private const val MAX_LYRICS_SEARCH_HISTORY_ENTRIES: Int = 500
private const val MAX_TOTAL_LYRICS_CACHE_BYTES: Long = 16L * 1024L * 1024L
private const val MAX_TOTAL_LYRICS_HISTORY_BYTES: Long = 16L * 1024L * 1024L

internal fun normalizeTrackExtensionId(extensionId: String?): String =
    extensionId?.trim()?.takeIf { it.isNotEmpty() } ?: UNKNOWN_TRACK_EXTENSION_ID

data class CachedTrackLyricsEntry(
    val lyricsExtensionId: String,
    val lyricsExtensionName: String,
    val items: List<Lyrics>,
    val fetchedAtMs: Long,
) {
    fun isFresh(nowMs: Long = storageNowMs()): Boolean {
        val ttl = if (items.isEmpty()) LYRICS_MISS_FRESH_TTL_MS else LYRICS_HIT_FRESH_TTL_MS
        return (nowMs - fetchedAtMs) in 0L..ttl
    }
}

data class CachedLyricsSelection(
    val lyricsExtensionId: String?,
    val lyricsExtensionName: String?,
    val lyricsId: String?,
    val item: Lyrics?,
    val updatedAtMs: Long,
    val offsetMs: Long = 0L,
) {
    val isExplicitlyDeselected: Boolean
        get() = lyricsExtensionId == null && lyricsId == null
}

data class CachedPastLyricsSelection(
    val lyricsExtensionId: String,
    val lyricsExtensionName: String,
    val lyricsId: String,
    val item: Lyrics?,
    val offsetMs: Long = 0L,
    val selectedAtMs: Long,
)

data class CachedLyricsSearchHistory(
    val query: String,
    val lyricsExtensionId: String?,
    val lyricsExtensionName: String?,
    val lastUsedAtMs: Long,
)

data class LyricsCacheStats(
    val entryCount: Long = 0L,
    val selectionCount: Long = 0L,
    val totalBytes: Long = 0L,
    val historyCount: Long = 0L,
)

@OptIn(ExperimentalAtomicApi::class)
class EchoLyricsCacheRepository internal constructor(
    private val openDb: suspend () -> KmpDatabase,
) {
    private val lyricsListSerializer = ListSerializer(Lyrics.serializer())
    private val lastTimestampMs = AtomicLong(0L)

    suspend fun readForTrack(
        trackExtensionId: String?,
        trackId: String,
        lyricsExtensionId: String,
    ): CachedTrackLyricsEntry? = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        val row = db.get("lyrics_cache", extKey, trackId, lyricsExtensionId)
            ?: return@withContext null
        val fetchedAtMs = row.getLong("fetched_at_ms")
        if (now - fetchedAtMs > LYRICS_MAX_STALE_MS) return@withContext null

        val items = decodeJsonOrNull {
            EchoStorageJson.decodeFromString(lyricsListSerializer, row.getString("items_json"))
        } ?: return@withContext null

        runCatchingNonCancellation {
            db.updateByKey("lyrics_cache", extKey, trackId, lyricsExtensionId) {
                "last_accessed_at_ms" to now
            }
        }
        CachedTrackLyricsEntry(
            lyricsExtensionId = lyricsExtensionId,
            lyricsExtensionName = row.getString("lyrics_extension_name"),
            items = items,
            fetchedAtMs = fetchedAtMs,
        )
    }

    suspend fun saveForTrack(
        trackExtensionId: String?,
        trackId: String,
        lyricsExtensionId: String,
        lyricsExtensionName: String,
        items: List<Lyrics>,
    ) = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        val encoded = EchoStorageJson.encodeToString(lyricsListSerializer, items)
        val byteSize = encoded.encodeToByteArray().size.toLong()

        db.write {
            put("lyrics_cache") {
                "track_extension_id" to extKey
                "track_id" to trackId
                "lyrics_extension_id" to lyricsExtensionId
                "lyrics_extension_name" to lyricsExtensionName
                "items_json" to encoded
                "is_empty" to items.isEmpty()
                "fetched_at_ms" to now
                "last_accessed_at_ms" to now
                "byte_size" to byteSize
            }
            pruneLyricsEntriesLocked(now)
            pruneLyricsBytesLocked()
        }
    }

    suspend fun readSelection(
        trackExtensionId: String?,
        trackId: String,
    ): CachedLyricsSelection? = withContext(Dispatchers.Default) {
        val db = openDb()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        val row = db.get("lyrics_selection_cache", extKey, trackId)
            ?: return@withContext null
        val item = row.getStringOrNull("selected_item_json")?.let { raw ->
            decodeJsonOrNull { EchoStorageJson.decodeFromString(Lyrics.serializer(), raw) }
        }
        CachedLyricsSelection(
            lyricsExtensionId = row.getStringOrNull("selected_lyrics_extension_id"),
            lyricsExtensionName = row.getStringOrNull("selected_lyrics_extension_name"),
            lyricsId = row.getStringOrNull("selected_lyrics_id"),
            item = item,
            updatedAtMs = row.getLong("updated_at_ms"),
            offsetMs = row.getLongOrNull("offset_ms") ?: 0L,
        )
    }

    suspend fun saveSelection(
        trackExtensionId: String?,
        trackId: String,
        lyricsExtensionId: String?,
        lyricsExtensionName: String?,
        lyricsId: String?,
        item: Lyrics?,
        offsetMs: Long = 0L,
        recordInHistory: Boolean = false,
    ) = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = nextMonotonicTimestamp()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        val itemJson = item?.let { EchoStorageJson.encodeToString(Lyrics.serializer(), it) }
        val byteSize = itemJson?.encodeToByteArray()?.size?.toLong() ?: 0L

        db.write {
            put("lyrics_selection_cache") {
                "track_extension_id" to extKey
                "track_id" to trackId
                "selected_lyrics_extension_id" to lyricsExtensionId
                "selected_lyrics_extension_name" to lyricsExtensionName
                "selected_lyrics_id" to lyricsId
                "selected_item_json" to itemJson
                "offset_ms" to offsetMs
                "updated_at_ms" to now
                "byte_size" to byteSize
            }
            pruneSelectionsLocked()

            if (lyricsExtensionId != null && lyricsId != null) {
                if (recordInHistory) {
                    putSelectionHistoryLocked(
                        extKey = extKey,
                        trackId = trackId,
                        lyricsExtensionId = lyricsExtensionId,
                        lyricsExtensionName = lyricsExtensionName ?: lyricsExtensionId,
                        lyricsId = lyricsId,
                        itemJson = itemJson,
                        offsetMs = offsetMs,
                        now = now,
                        byteSize = byteSize,
                    )
                } else {
                    updateByKey("lyrics_selection_history", extKey, trackId, lyricsExtensionId, lyricsId) {
                        "offset_ms" to offsetMs
                    }
                }
            }
        }
    }

    suspend fun recordSelectionHistory(
        trackExtensionId: String?,
        trackId: String,
        lyricsExtensionId: String,
        lyricsExtensionName: String,
        lyricsId: String,
        item: Lyrics?,
        offsetMs: Long = 0L,
    ) = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = nextMonotonicTimestamp()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        val itemJson = item?.let { EchoStorageJson.encodeToString(Lyrics.serializer(), it) }
        val byteSize = itemJson?.encodeToByteArray()?.size?.toLong() ?: 0L

        db.write {
            putSelectionHistoryLocked(
                extKey = extKey,
                trackId = trackId,
                lyricsExtensionId = lyricsExtensionId,
                lyricsExtensionName = lyricsExtensionName,
                lyricsId = lyricsId,
                itemJson = itemJson,
                offsetMs = offsetMs,
                now = now,
                byteSize = byteSize,
            )
        }
    }

    suspend fun readSelectionHistory(
        trackExtensionId: String?,
        trackId: String,
        limit: Int = MAX_LYRICS_SELECTION_HISTORY_PER_TRACK,
    ): List<CachedPastLyricsSelection> = withContext(Dispatchers.Default) {
        val db = openDb()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        val rows = db.query("lyrics_selection_history") {
            where {
                "track_extension_id" eq extKey
                "track_id" eq trackId
            }
            orderBy("selected_at_ms", KmpDbSortOrder.Desc)
            limit(limit.coerceAtLeast(1))
        }
        rows.map { row ->
            val decoded = row.getStringOrNull("item_json")?.let { raw ->
                decodeJsonOrNull { EchoStorageJson.decodeFromString(Lyrics.serializer(), raw) }
            }
            CachedPastLyricsSelection(
                lyricsExtensionId = row.getString("lyrics_extension_id"),
                lyricsExtensionName = row.getString("lyrics_extension_name"),
                lyricsId = row.getString("lyrics_id"),
                item = decoded,
                offsetMs = row.getLong("offset_ms"),
                selectedAtMs = row.getLong("selected_at_ms"),
            )
        }
    }

    suspend fun deleteSelectionHistory(
        trackExtensionId: String?,
        trackId: String,
        lyricsExtensionId: String,
        lyricsId: String,
    ) = withContext(Dispatchers.Default) {
        val db = openDb()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        db.deleteByKey("lyrics_selection_history", extKey, trackId, lyricsExtensionId, lyricsId)
    }

    suspend fun recordSearchHistory(
        trackExtensionId: String?,
        trackId: String,
        query: String,
        lyricsExtensionId: String? = null,
        lyricsExtensionName: String? = null,
    ) = withContext(Dispatchers.Default) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext
        val db = openDb()
        val now = nextMonotonicTimestamp()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        val norm = trimmed.lowercase()
        val byteSize = trimmed.encodeToByteArray().size.toLong() +
            (lyricsExtensionId?.encodeToByteArray()?.size?.toLong() ?: 0L) +
            (lyricsExtensionName?.encodeToByteArray()?.size?.toLong() ?: 0L)

        db.write {
            put("lyrics_search_history") {
                "track_extension_id" to extKey
                "track_id" to trackId
                "query_norm" to norm
                "query_text" to trimmed
                "lyrics_extension_id" to lyricsExtensionId
                "lyrics_extension_name" to lyricsExtensionName
                "last_used_at_ms" to now
                "byte_size" to byteSize
            }
            pruneTrackSearchHistoryLocked(extKey, trackId)
            pruneGlobalSearchHistoryLocked()
        }
    }

    suspend fun readSearchHistory(
        trackExtensionId: String?,
        trackId: String,
        limit: Int = MAX_LYRICS_SEARCH_HISTORY_PER_TRACK,
    ): List<CachedLyricsSearchHistory> = withContext(Dispatchers.Default) {
        val db = openDb()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        val rows = db.query("lyrics_search_history") {
            where {
                "track_extension_id" eq extKey
                "track_id" eq trackId
            }
            orderBy("last_used_at_ms", KmpDbSortOrder.Desc)
            limit(limit.coerceAtLeast(1))
        }
        rows.map { row ->
            CachedLyricsSearchHistory(
                query = row.getString("query_text"),
                lyricsExtensionId = row.getStringOrNull("lyrics_extension_id"),
                lyricsExtensionName = row.getStringOrNull("lyrics_extension_name"),
                lastUsedAtMs = row.getLong("last_used_at_ms"),
            )
        }
    }

    suspend fun deleteSearchHistory(
        trackExtensionId: String?,
        trackId: String,
        query: String,
    ) = withContext(Dispatchers.Default) {
        val norm = query.trim().lowercase()
        if (norm.isEmpty()) return@withContext
        val db = openDb()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        db.deleteByKey("lyrics_search_history", extKey, trackId, norm)
    }

    suspend fun clearSelection(
        trackExtensionId: String?,
        trackId: String,
    ) {
        val db = openDb()
        val extKey = normalizeTrackExtensionId(trackExtensionId)
        db.deleteByKey("lyrics_selection_cache", extKey, trackId)
    }

    suspend fun clearLyricsExtension(lyricsExtensionId: String) {
        val db = openDb()
        db.write {
            deleteWhere("lyrics_cache") { "lyrics_extension_id" eq lyricsExtensionId }
            deleteWhere("lyrics_selection_cache") { "selected_lyrics_extension_id" eq lyricsExtensionId }
            deleteWhere("lyrics_selection_history") { "lyrics_extension_id" eq lyricsExtensionId }
            deleteWhere("lyrics_search_history") { "lyrics_extension_id" eq lyricsExtensionId }
        }
    }

    suspend fun clearExtension(extensionId: String) {
        val db = openDb()
        db.write {
            deleteWhere("lyrics_cache") { "lyrics_extension_id" eq extensionId }
            deleteWhere("lyrics_cache") { "track_extension_id" eq extensionId }
            deleteWhere("lyrics_selection_cache") { "selected_lyrics_extension_id" eq extensionId }
            deleteWhere("lyrics_selection_cache") { "track_extension_id" eq extensionId }
            deleteWhere("lyrics_selection_history") { "lyrics_extension_id" eq extensionId }
            deleteWhere("lyrics_selection_history") { "track_extension_id" eq extensionId }
            deleteWhere("lyrics_search_history") { "lyrics_extension_id" eq extensionId }
            deleteWhere("lyrics_search_history") { "track_extension_id" eq extensionId }
        }
    }

    suspend fun clearAll() {
        val db = openDb()
        db.write {
            clear("lyrics_cache")
            clear("lyrics_selection_cache")
            clear("lyrics_selection_history")
            clear("lyrics_search_history")
        }
        db.compact()
    }

    suspend fun stats(): LyricsCacheStats {
        val db = openDb()
        return db.read { queryStats() }
    }

    fun observeStats(): Flow<LyricsCacheStats> = flow {
        val db = openDb()
        emitAll(
            db.observe(
                setOf(
                    "lyrics_cache",
                    "lyrics_selection_cache",
                    "lyrics_selection_history",
                    "lyrics_search_history",
                ),
            ) {
                queryStats()
            },
        )
    }

    private suspend fun KmpDbReadSession.queryStats(): LyricsCacheStats {
        val entryCount = count("lyrics_cache")
        val entryBytes = sumLong("lyrics_cache", "byte_size")
        val selectionCount = count("lyrics_selection_cache")
        val selectionBytes = sumLong("lyrics_selection_cache", "byte_size")
        val selectionHistoryCount = count("lyrics_selection_history")
        val selectionHistoryBytes = sumLong("lyrics_selection_history", "byte_size")
        val searchHistoryCount = count("lyrics_search_history")
        val searchHistoryBytes = sumLong("lyrics_search_history", "byte_size")
        return LyricsCacheStats(
            entryCount = entryCount,
            selectionCount = selectionCount,
            totalBytes = entryBytes + selectionBytes + selectionHistoryBytes + searchHistoryBytes,
            historyCount = selectionHistoryCount + searchHistoryCount,
        )
    }

    private suspend fun KmpDbWriteSession.pruneLyricsEntriesLocked(now: Long) {
        val cutoff = now - LYRICS_MAX_STALE_MS
        deleteWhere("lyrics_cache") { "fetched_at_ms" lt cutoff }
        val overflow = query("lyrics_cache") {
            orderBy("last_accessed_at_ms", KmpDbSortOrder.Desc)
            offset(MAX_LYRICS_CACHE_ENTRIES)
        }
        for (row in overflow) {
            deleteByKey(
                "lyrics_cache",
                row.getString("track_extension_id"),
                row.getString("track_id"),
                row.getString("lyrics_extension_id"),
            )
        }
    }

    private suspend fun KmpDbWriteSession.pruneLyricsBytesLocked() {
        pruneTableByByteBudgetLocked(
            table = "lyrics_cache",
            maxBytes = MAX_TOTAL_LYRICS_CACHE_BYTES,
        ) { row ->
            deleteByKey(
                "lyrics_cache",
                row.getString("track_extension_id"),
                row.getString("track_id"),
                row.getString("lyrics_extension_id"),
            )
        }
    }

    private suspend fun KmpDbWriteSession.pruneSelectionsLocked() {
        val overflow = query("lyrics_selection_cache") {
            orderBy("updated_at_ms", KmpDbSortOrder.Desc)
            offset(MAX_LYRICS_SELECTION_ENTRIES)
        }
        for (row in overflow) {
            deleteByKey(
                "lyrics_selection_cache",
                row.getString("track_extension_id"),
                row.getString("track_id"),
            )
        }
    }

    private suspend fun KmpDbWriteSession.putSelectionHistoryLocked(
        extKey: String,
        trackId: String,
        lyricsExtensionId: String,
        lyricsExtensionName: String,
        lyricsId: String,
        itemJson: String?,
        offsetMs: Long,
        now: Long,
        byteSize: Long,
    ) {
        put("lyrics_selection_history") {
            "track_extension_id" to extKey
            "track_id" to trackId
            "lyrics_extension_id" to lyricsExtensionId
            "lyrics_extension_name" to lyricsExtensionName
            "lyrics_id" to lyricsId
            "item_json" to itemJson
            "offset_ms" to offsetMs
            "selected_at_ms" to now
            "byte_size" to byteSize
        }
        pruneTrackSelectionHistoryLocked(extKey, trackId)
        pruneGlobalSelectionHistoryLocked()
        pruneSelectionHistoryBytesLocked()
    }

    private suspend fun KmpDbWriteSession.pruneTrackSelectionHistoryLocked(
        extKey: String,
        trackId: String,
    ) {
        val overflow = query("lyrics_selection_history") {
            where {
                "track_extension_id" eq extKey
                "track_id" eq trackId
            }
            orderBy("selected_at_ms", KmpDbSortOrder.Desc)
            offset(MAX_LYRICS_SELECTION_HISTORY_PER_TRACK)
        }
        for (row in overflow) {
            deleteByKey(
                "lyrics_selection_history",
                extKey,
                trackId,
                row.getString("lyrics_extension_id"),
                row.getString("lyrics_id"),
            )
        }
    }

    private suspend fun KmpDbWriteSession.pruneGlobalSelectionHistoryLocked() {
        val overflow = query("lyrics_selection_history") {
            orderBy("selected_at_ms", KmpDbSortOrder.Desc)
            offset(MAX_LYRICS_SELECTION_HISTORY_ENTRIES)
        }
        for (row in overflow) {
            deleteByKey(
                "lyrics_selection_history",
                row.getString("track_extension_id"),
                row.getString("track_id"),
                row.getString("lyrics_extension_id"),
                row.getString("lyrics_id"),
            )
        }
    }

    private suspend fun KmpDbWriteSession.pruneSelectionHistoryBytesLocked() {
        pruneTableByByteBudgetLocked(
            table = "lyrics_selection_history",
            maxBytes = MAX_TOTAL_LYRICS_HISTORY_BYTES,
            orderColumn = "selected_at_ms",
        ) { row ->
            deleteByKey(
                "lyrics_selection_history",
                row.getString("track_extension_id"),
                row.getString("track_id"),
                row.getString("lyrics_extension_id"),
                row.getString("lyrics_id"),
            )
        }
    }

    private suspend fun KmpDbWriteSession.pruneTrackSearchHistoryLocked(
        extKey: String,
        trackId: String,
    ) {
        val overflow = query("lyrics_search_history") {
            where {
                "track_extension_id" eq extKey
                "track_id" eq trackId
            }
            orderBy("last_used_at_ms", KmpDbSortOrder.Desc)
            offset(MAX_LYRICS_SEARCH_HISTORY_PER_TRACK)
        }
        for (row in overflow) {
            deleteByKey(
                "lyrics_search_history",
                extKey,
                trackId,
                row.getString("query_norm"),
            )
        }
    }

    private suspend fun KmpDbWriteSession.pruneGlobalSearchHistoryLocked() {
        val overflow = query("lyrics_search_history") {
            orderBy("last_used_at_ms", KmpDbSortOrder.Desc)
            offset(MAX_LYRICS_SEARCH_HISTORY_ENTRIES)
        }
        for (row in overflow) {
            deleteByKey(
                "lyrics_search_history",
                row.getString("track_extension_id"),
                row.getString("track_id"),
                row.getString("query_norm"),
            )
        }
    }

    private fun nextMonotonicTimestamp(): Long {
        val now = storageNowMs()
        while (true) {
            val previous = lastTimestampMs.load()
            val next = if (now > previous) now else previous + 1L
            if (lastTimestampMs.compareAndSet(previous, next)) return next
        }
    }
}

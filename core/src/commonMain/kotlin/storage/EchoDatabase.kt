package dev.brahmkshatriya.echo.app.storage

import dev.brahmkshatriya.echo.app.platform.currentEpochMillis
import dev.brahmkshatriya.echo.app.playback.extractDisplayUri
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import dev.brahmkshatriya.kmpstorage.db.KmpDbConfigBuilder
import dev.brahmkshatriya.kmpstorage.db.KmpDbDowngradePolicy
import dev.brahmkshatriya.kmpstorage.db.KmpDbRow
import dev.brahmkshatriya.kmpstorage.db.KmpDbSortOrder
import dev.brahmkshatriya.kmpstorage.db.KmpDbWriteSession
import dev.brahmkshatriya.kmpstorage.db.openDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal const val GUEST_ACCOUNT_KEY: String = "__guest__"

internal val EchoStorageJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
    classDiscriminator = "#class"
}

internal fun normalizeAccountKey(accountId: String?): String =
    accountId?.trim()?.takeIf { it.isNotEmpty() } ?: GUEST_ACCOUNT_KEY

internal fun storageNowMs(): Long = currentEpochMillis()

internal inline fun <T> decodeJsonOrNull(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Throwable) {
    null
}

private const val BYTE_BUDGET_PRUNE_BATCH_SIZE: Int = 64
private const val MAX_BYTE_BUDGET_PRUNE_ITERATIONS: Int = 512

internal suspend fun KmpDbWriteSession.pruneTableByByteBudgetLocked(
    table: String,
    maxBytes: Long,
    orderColumn: String = "last_accessed_at_ms",
    deleteRow: suspend KmpDbWriteSession.(KmpDbRow) -> Unit,
) {
    val totalBytes = sumLong(table, "byte_size")
    if (totalBytes <= maxBytes) return
    val targetBytes = (maxBytes * 3L) / 4L
    var remaining = totalBytes
    var iterations = 0
    while (remaining > targetBytes && iterations < MAX_BYTE_BUDGET_PRUNE_ITERATIONS) {
        iterations++
        val oldest = query(table) {
            orderBy(orderColumn, KmpDbSortOrder.Asc)
            limit(BYTE_BUDGET_PRUNE_BATCH_SIZE)
        }
        if (oldest.isEmpty()) break
        for (row in oldest) {
            if (remaining <= targetBytes) break
            deleteRow(row)
            remaining -= row.getLong("byte_size").coerceAtLeast(0L)
        }
    }
}

fun MediaItem.storageKind(): String = when (this) {
    is Track -> "Track"
    is Album -> "Album"
    is Artist -> "Artist"
    is Playlist -> "Playlist"
    is Radio -> "Radio"
}

internal fun MediaItem.extractArtworkUrl(): String? = cover.extractDisplayUri()

internal fun MediaItem.extractArtistNames(): String = when (this) {
    is Track -> artists.joinToString(", ") { it.name }
    is Album -> artists.joinToString(", ") { it.name }
    is Artist -> name
    is Playlist -> authors.joinToString(", ") { it.name }
    is Radio -> subtitle.orEmpty()
}

internal fun MediaItem.extractAlbumTitle(): String = when (this) {
    is Track -> album?.title.orEmpty()
    is Album -> title
    else -> ""
}

internal fun MediaItem.extractDurationMs(): Long? = when (this) {
    is Track -> durationMs
    is Album -> durationMs
    is Playlist -> durationMs
    else -> null
}

internal fun MediaItem.buildSearchText(): String = listOf(
    title,
    extractArtistNames(),
    extractAlbumTitle(),
    subtitle.orEmpty(),
).filter { it.isNotBlank() }
    .joinToString(" ")
    .lowercase()

/**
 * Owns Echo's two zero-bundle structured databases (backed by OS SQLite on native/Android/JVM and
 * IndexedDB on Web):
 * - `echo.db` ([KmpStorageArea.Persistent]): playback queue & resumption, listening history,
 *   per-track stats, normalized media items, and search history.
 * - `cache.db` ([KmpStorageArea.Cache]): disposable account-scoped feed, tab, and media detail caches.
 */
class EchoDatabase(
    private val storage: KmpStorage,
) {
    private val mainLock = Mutex()
    private val cacheLock = Mutex()
    private val crashLock = Mutex()
    private var mainDb: KmpDatabase? = null
    private var cacheDb: KmpDatabase? = null
    private var crashDb: KmpDatabase? = null

    val feedCache: EchoFeedCacheRepository = EchoFeedCacheRepository(::ensureCacheDb)
    val feedPreferences: EchoFeedPreferencesRepository = EchoFeedPreferencesRepository(::ensureMainDb)
    val trackPreferences: EchoTrackPreferencesRepository = EchoTrackPreferencesRepository(::ensureMainDb)
    val lyricsCache: EchoLyricsCacheRepository = EchoLyricsCacheRepository(::ensureCacheDb)
    val playback: EchoPlaybackRepository = EchoPlaybackRepository(::ensureMainDb)
    val history: EchoHistoryRepository = EchoHistoryRepository(::ensureMainDb)
    val searchHistory: EchoSearchHistoryRepository = EchoSearchHistoryRepository(::ensureMainDb)
    val crashLogs: EchoCrashLogRepository = EchoCrashLogRepository(::ensureCrashDb)

    private suspend fun ensureMainDb(): KmpDatabase = mainLock.withLock {
        val existing = mainDb
        if (existing != null && !existing.isClosed) return existing
        val opened = storage.openDatabase(
            name = MAIN_DB_NAME,
            area = KmpStorageArea.Persistent,
            configure = ::configureMainSchema,
        )
        mainDb = opened
        opened
    }

    private suspend fun ensureCacheDb(): KmpDatabase = cacheLock.withLock {
        val existing = cacheDb
        if (existing != null && !existing.isClosed) return existing
        val opened = storage.openDatabase(
            name = CACHE_DB_NAME,
            area = KmpStorageArea.Cache,
            configure = ::configureCacheSchema,
        )
        cacheDb = opened
        opened
    }

    private suspend fun ensureCrashDb(): KmpDatabase = crashLock.withLock {
        val existing = crashDb
        if (existing != null && !existing.isClosed) return existing
        val opened = storage.openDatabase(
            name = CRASH_DB_NAME,
            area = KmpStorageArea.Persistent,
            configure = ::configureCrashSchema,
        )
        crashDb = opened
        opened
    }

    suspend fun close() {
        val mainToClose = mainLock.withLock {
            val db = mainDb
            mainDb = null
            db
        }
        val cacheToClose = cacheLock.withLock {
            val db = cacheDb
            cacheDb = null
            db
        }
        val crashToClose = crashLock.withLock {
            val db = crashDb
            crashDb = null
            db
        }
        var firstError: Throwable? = null
        for (db in listOfNotNull(mainToClose, cacheToClose, crashToClose)) {
            try {
                if (firstError is CancellationException) {
                    withContext(NonCancellable) { db.close() }
                } else {
                    db.close()
                }
            } catch (t: Throwable) {
                if (firstError == null || (t is CancellationException && firstError !is CancellationException)) {
                    firstError = t
                }
            }
        }
        firstError?.let { throw it }
    }

    private companion object {
        const val MAIN_DB_NAME: String = "echo_main"
        const val CACHE_DB_NAME: String = "echo_cache"
        const val CRASH_DB_NAME: String = "echo_crashes"
        const val MAIN_SCHEMA_VERSION: Int = 3
        const val CACHE_SCHEMA_VERSION: Int = 4
        const val CRASH_SCHEMA_VERSION: Int = 1

        fun configureCrashSchema(builder: KmpDbConfigBuilder) {
            builder.version = CRASH_SCHEMA_VERSION
            builder.downgradePolicy = KmpDbDowngradePolicy.Throw

            builder.table(EchoCrashLogRepository.TABLE_CRASH_LOGS) {
                autoIncrementId("id")
                text("source")
                text("kind")
                text("extension_id", nullable = true)
                text("extension_name", nullable = true)
                text("extension_version", nullable = true)
                text("header")
                text("title")
                text("subtitle", nullable = true)
                text("details")
                text("platform")
                text("app_version")
                integer("created_at_ms")
                index("idx_crash_logs_created", "created_at_ms")
                index("idx_crash_logs_source_created", "source", "created_at_ms")
                index("idx_crash_logs_ext_created", "extension_id", "created_at_ms")
            }
        }

        fun configureMainSchema(builder: KmpDbConfigBuilder) {
            builder.version = MAIN_SCHEMA_VERSION
            builder.downgradePolicy = KmpDbDowngradePolicy.Throw

            builder.table("media_items") {
                text("extension_id")
                text("item_kind")
                text("item_id")
                text("title")
                text("subtitle")
                text("artist_names")
                text("album_title")
                text("search_text")
                integer("duration_ms", nullable = true)
                text("artwork_url", nullable = true)
                text("payload_json")
                integer("updated_at_ms")
                primaryKey("extension_id", "item_kind", "item_id")
                index("idx_media_items_updated", "extension_id", "updated_at_ms")
            }

            builder.table("playback_state") {
                integer("id")
                integer("current_entry_id")
                integer("position_ms")
                integer("duration_ms")
                boolean("radio_enabled")
                integer("updated_at_ms")
                primaryKey("id")
            }

            builder.table("playback_queues") {
                integer("queue_index")
                text("queue_id")
                text("title")
                text("source_json", nullable = true)
                text("unshuffled_order_json", nullable = true)
                boolean("shuffle_enabled")
                text("repeat_mode")
                primaryKey("queue_index")
            }

            builder.table("playback_queue_entries") {
                integer("queue_index")
                integer("position")
                integer("entry_id")
                text("media_id")
                text("extension_id", nullable = true)
                text("track_id", nullable = true)
                text("playable_json")
                text("source_override_json", nullable = true)
                primaryKey("queue_index", "position")
                index("idx_playback_entries_entry_id", "entry_id")
            }

            builder.table("playback_resume_positions") {
                text("media_id")
                integer("position_ms")
                integer("updated_at_ms")
                primaryKey("media_id")
                index("idx_resume_positions_updated", "updated_at_ms")
            }

            builder.table("play_history") {
                autoIncrementId("id")
                text("extension_id")
                text("account_key")
                text("track_id")
                text("title")
                text("artist_names")
                text("album_title")
                text("artwork_url", nullable = true)
                integer("duration_ms", nullable = true)
                integer("listened_ms")
                boolean("completed")
                integer("played_at_ms")
                text("source_json", nullable = true)
                text("track_json")
                index("idx_play_history_recent", "extension_id", "account_key", "played_at_ms")
                index("idx_play_history_time", "played_at_ms")
            }

            builder.table("track_stats") {
                text("extension_id")
                text("account_key")
                text("track_id")
                integer("play_count")
                integer("total_listened_ms")
                integer("first_played_at_ms")
                integer("last_played_at_ms")
                primaryKey("extension_id", "account_key", "track_id")
                index("idx_track_stats_top", "extension_id", "account_key", "play_count")
            }

            builder.table("search_history") {
                text("extension_id")
                text("account_key")
                text("query_norm")
                text("query_text")
                integer("last_used_at_ms")
                primaryKey("extension_id", "account_key", "query_norm")
                index("idx_search_history_recent", "extension_id", "account_key", "last_used_at_ms")
            }

            builder.table(EchoFeedPreferencesRepository.TABLE_FEED_FILTER_SORT_PREFS) {
                text("extension_id")
                text("account_key")
                text("feed_scope")
                text("feed_id")
                text("tab_id")
                text("selection_json")
                integer("updated_at_ms")
                primaryKey("extension_id", "account_key", "feed_scope", "feed_id", "tab_id")
                index("idx_feed_filter_sort_ext", "extension_id")
                index("idx_feed_filter_sort_updated", "updated_at_ms")
            }

            builder.table(EchoTrackPreferencesRepository.TABLE_TRACK_PLAYBACK_PREFS) {
                text("extension_id")
                text("track_id")
                text("quality_json", nullable = true)
                text("background_json", nullable = true)
                integer("updated_at_ms")
                primaryKey("extension_id", "track_id")
                index("idx_track_playback_prefs_ext", "extension_id")
                index("idx_track_playback_prefs_updated", "updated_at_ms")
            }
        }

        fun configureCacheSchema(builder: KmpDbConfigBuilder) {
            builder.version = CACHE_SCHEMA_VERSION
            builder.downgradePolicy = KmpDbDowngradePolicy.DestructiveRecreate

            builder.table("feed_tabs_cache") {
                text("extension_id")
                text("account_key")
                text("feed_scope")
                text("feed_id")
                text("tabs_json")
                text("selected_tab_id", nullable = true)
                integer("fetched_at_ms")
                integer("last_accessed_at_ms")
                primaryKey("extension_id", "account_key", "feed_scope", "feed_id")
                index("idx_feed_tabs_scope_lru", "feed_scope", "last_accessed_at_ms")
            }

            builder.table("feed_pages_cache") {
                text("extension_id")
                text("account_key")
                text("feed_scope")
                text("feed_id")
                text("tab_id")
                text("items_json")
                text("tabs_json", nullable = true)
                text("buttons_json", nullable = true)
                text("background_json", nullable = true)
                text("next_cursor", nullable = true)
                integer("page_count")
                integer("fetched_at_ms")
                integer("last_accessed_at_ms")
                integer("byte_size")
                primaryKey("extension_id", "account_key", "feed_scope", "feed_id", "tab_id")
                index("idx_feed_pages_scope_lru", "feed_scope", "last_accessed_at_ms")
                index("idx_feed_pages_global_lru", "last_accessed_at_ms")
            }

            builder.table("media_details_cache") {
                text("extension_id")
                text("account_key")
                text("item_kind")
                text("item_id")
                text("item_json")
                integer("fetched_at_ms")
                integer("last_accessed_at_ms")
                integer("byte_size")
                primaryKey("extension_id", "account_key", "item_kind", "item_id")
                index("idx_media_details_lru", "last_accessed_at_ms")
            }

            builder.table("lyrics_cache") {
                text("track_extension_id")
                text("track_id")
                text("lyrics_extension_id")
                text("lyrics_extension_name")
                text("items_json")
                boolean("is_empty")
                integer("fetched_at_ms")
                integer("last_accessed_at_ms")
                integer("byte_size")
                primaryKey("track_extension_id", "track_id", "lyrics_extension_id")
                index("idx_lyrics_cache_track", "track_extension_id", "track_id")
                index("idx_lyrics_cache_ext", "lyrics_extension_id")
                index("idx_lyrics_cache_lru", "last_accessed_at_ms")
            }

            builder.table("lyrics_selection_cache") {
                text("track_extension_id")
                text("track_id")
                text("selected_lyrics_extension_id", nullable = true)
                text("selected_lyrics_extension_name", nullable = true)
                text("selected_lyrics_id", nullable = true)
                text("selected_item_json", nullable = true)
                integer("offset_ms", nullable = true)
                integer("updated_at_ms")
                integer("byte_size")
                primaryKey("track_extension_id", "track_id")
                index("idx_lyrics_selection_ext", "selected_lyrics_extension_id")
                index("idx_lyrics_selection_updated", "updated_at_ms")
            }

            builder.table("lyrics_selection_history") {
                text("track_extension_id")
                text("track_id")
                text("lyrics_extension_id")
                text("lyrics_extension_name")
                text("lyrics_id")
                text("item_json", nullable = true)
                integer("offset_ms")
                integer("selected_at_ms")
                integer("byte_size")
                primaryKey("track_extension_id", "track_id", "lyrics_extension_id", "lyrics_id")
                index("idx_lyrics_sel_history_track", "track_extension_id", "track_id", "selected_at_ms")
                index("idx_lyrics_sel_history_ext", "lyrics_extension_id")
                index("idx_lyrics_sel_history_time", "selected_at_ms")
            }

            builder.table("lyrics_search_history") {
                text("track_extension_id")
                text("track_id")
                text("query_norm")
                text("query_text")
                text("lyrics_extension_id", nullable = true)
                text("lyrics_extension_name", nullable = true)
                integer("last_used_at_ms")
                integer("byte_size")
                primaryKey("track_extension_id", "track_id", "query_norm")
                index("idx_lyrics_search_history_track", "track_extension_id", "track_id", "last_used_at_ms")
                index("idx_lyrics_search_history_ext", "lyrics_extension_id")
                index("idx_lyrics_search_history_used", "last_used_at_ms")
            }
        }
    }
}

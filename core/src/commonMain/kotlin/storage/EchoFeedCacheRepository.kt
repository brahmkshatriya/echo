package dev.brahmkshatriya.echo.app.storage

import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Tab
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
import kotlinx.serialization.builtins.serializer

private val MEDIA_STORAGE_KINDS: List<String> = listOf("Track", "Album", "Artist", "Playlist", "Radio")

private const val MAX_TOTAL_FEED_CACHE_BYTES: Long = 32L * 1024L * 1024L
private const val MAX_MEDIA_DETAILS_ENTRIES: Int = 250
private const val MEDIA_DETAILS_FRESH_TTL_MS: Long = 10L * 60_000L
private const val MEDIA_DETAILS_MAX_STALE_MS: Long = 14L * 86_400_000L

/**
 * Isolated caching policy per feed surface so ephemeral queries (like Search) never evict
 * primary feeds (Home / Library) and stale-while-revalidate freshness fits each surface.
 */
enum class FeedCacheScope(
    val dbKey: String,
    val freshTtlMs: Long,
    val maxStaleAgeMs: Long,
    val maxEntries: Int,
    val maxCachedItems: Int,
) {
    Home(
        dbKey = "home",
        freshTtlMs = 3L * 60_000L,
        maxStaleAgeMs = 14L * 86_400_000L,
        maxEntries = 40,
        maxCachedItems = 240,
    ),
    Library(
        dbKey = "library",
        freshTtlMs = 3L * 60_000L,
        maxStaleAgeMs = 14L * 86_400_000L,
        maxEntries = 40,
        maxCachedItems = 240,
    ),
    Dynamic(
        dbKey = "dynamic",
        freshTtlMs = 5L * 60_000L,
        maxStaleAgeMs = 7L * 86_400_000L,
        maxEntries = 100,
        maxCachedItems = 240,
    ),
    MediaTracks(
        dbKey = "media_tracks",
        freshTtlMs = 10L * 60_000L,
        maxStaleAgeMs = 14L * 86_400_000L,
        maxEntries = 160,
        maxCachedItems = 300,
    ),
    MediaRelated(
        dbKey = "media_related",
        freshTtlMs = 10L * 60_000L,
        maxStaleAgeMs = 14L * 86_400_000L,
        maxEntries = 160,
        maxCachedItems = 240,
    ),
    Search(
        dbKey = "search",
        freshTtlMs = 5L * 60_000L,
        maxStaleAgeMs = 24L * 3_600_000L,
        maxEntries = 30,
        maxCachedItems = 150,
    ),
}

data class FeedCacheKey(
    val extensionId: String,
    val accountKey: String,
    val scope: FeedCacheScope,
    val feedId: String,
) {
    companion object {
        fun of(
            extensionId: String,
            accountId: String?,
            scope: FeedCacheScope,
            feedId: String = "",
        ): FeedCacheKey = FeedCacheKey(
            extensionId = extensionId,
            accountKey = normalizeAccountKey(accountId),
            scope = scope,
            feedId = feedId,
        )
    }
}

data class CachedFeedTabs(
    val tabs: List<Tab>,
    val selectedTabId: String?,
    val fetchedAtMs: Long,
) {
    fun isFresh(scope: FeedCacheScope, nowMs: Long = storageNowMs()): Boolean =
        (nowMs - fetchedAtMs) in 0L..scope.freshTtlMs
}

data class CachedFeedSnapshot(
    val items: List<FeedItem>,
    val tabs: List<Tab>?,
    val buttons: FeedButtons?,
    val nextCursor: String?,
    val pageCount: Int,
    val fetchedAtMs: Long,
) {
    fun isFresh(scope: FeedCacheScope, nowMs: Long = storageNowMs()): Boolean =
        (nowMs - fetchedAtMs) in 0L..scope.freshTtlMs
}

data class CachedMediaDetails(
    val item: MediaItem,
    val fetchedAtMs: Long,
) {
    fun isFresh(nowMs: Long = storageNowMs()): Boolean =
        (nowMs - fetchedAtMs) in 0L..MEDIA_DETAILS_FRESH_TTL_MS
}

data class FeedCacheStats(
    val pageCount: Long = 0L,
    val mediaDetailsCount: Long = 0L,
    val totalBytes: Long = 0L,
)

class EchoFeedCacheRepository internal constructor(
    private val openDb: suspend () -> KmpDatabase,
) {
    private val tabListSerializer = ListSerializer(Tab.serializer())
    private val feedItemListSerializer = ListSerializer(FeedItem.serializer())

    suspend fun readTabs(key: FeedCacheKey): CachedFeedTabs? = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        val row = db.get("feed_tabs_cache", key.extensionId, key.accountKey, key.scope.dbKey, key.feedId)
            ?: return@withContext null
        val fetchedAtMs = row.getLong("fetched_at_ms")
        if (now - fetchedAtMs > key.scope.maxStaleAgeMs) return@withContext null
        val tabs = decodeJsonOrNull {
            EchoStorageJson.decodeFromString(tabListSerializer, row.getString("tabs_json"))
        } ?: return@withContext null
        CachedFeedTabs(
            tabs = tabs,
            selectedTabId = row.getStringOrNull("selected_tab_id"),
            fetchedAtMs = fetchedAtMs,
        )
    }

    suspend fun readSelectedTabId(key: FeedCacheKey): String? {
        val db = openDb()
        return db.get("feed_tabs_cache", key.extensionId, key.accountKey, key.scope.dbKey, key.feedId)
            ?.getStringOrNull("selected_tab_id")
    }

    suspend fun saveTabs(
        key: FeedCacheKey,
        tabs: List<Tab>,
        selectedTabId: String? = null,
    ) = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        val tabsJson = EchoStorageJson.encodeToString(tabListSerializer, tabs)
        db.write {
            val existingTab = get("feed_tabs_cache", key.extensionId, key.accountKey, key.scope.dbKey, key.feedId)
                ?.getStringOrNull("selected_tab_id")
            put("feed_tabs_cache") {
                "extension_id" to key.extensionId
                "account_key" to key.accountKey
                "feed_scope" to key.scope.dbKey
                "feed_id" to key.feedId
                "tabs_json" to tabsJson
                "selected_tab_id" to (selectedTabId ?: existingTab)
                "fetched_at_ms" to now
                "last_accessed_at_ms" to now
            }
        }
    }

    suspend fun saveSelectedTab(key: FeedCacheKey, tabId: String?) {
        val db = openDb()
        val now = storageNowMs()
        db.updateByKey("feed_tabs_cache", key.extensionId, key.accountKey, key.scope.dbKey, key.feedId) {
            "selected_tab_id" to tabId
            "last_accessed_at_ms" to now
        }
    }

    suspend fun readPage(key: FeedCacheKey, tabId: String?): CachedFeedSnapshot? = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        val normalizedTab = tabId.orEmpty()
        val row = db.get("feed_pages_cache", key.extensionId, key.accountKey, key.scope.dbKey, key.feedId, normalizedTab)
            ?: return@withContext null
        val fetchedAtMs = row.getLong("fetched_at_ms")
        if (now - fetchedAtMs > key.scope.maxStaleAgeMs) return@withContext null

        val items = decodeJsonOrNull {
            EchoStorageJson.decodeFromString(feedItemListSerializer, row.getString("items_json"))
        } ?: return@withContext null
        val tabs = row.getStringOrNull("tabs_json")?.let { raw ->
            decodeJsonOrNull { EchoStorageJson.decodeFromString(tabListSerializer, raw) }
        }
        val buttons = row.getStringOrNull("buttons_json")?.let { raw ->
            decodeJsonOrNull { EchoStorageJson.decodeFromString(FeedButtons.serializer(), raw) }
        }

        touchPageAccess(db, key, normalizedTab, now)
        CachedFeedSnapshot(
            items = items,
            tabs = tabs,
            buttons = buttons,
            nextCursor = row.getStringOrNull("next_cursor"),
            pageCount = row.getInt("page_count"),
            fetchedAtMs = fetchedAtMs,
        )
    }

    suspend fun savePage(
        key: FeedCacheKey,
        tabId: String?,
        items: List<FeedItem>,
        tabs: List<Tab>?,
        buttons: FeedButtons?,
        nextCursor: String?,
        pageCount: Int = 1,
    ) = withContext(Dispatchers.Default) {
        val cachedItems = items.take(key.scope.maxCachedItems)

        val db = openDb()
        val now = storageNowMs()
        val normalizedTab = tabId.orEmpty()
        val itemsJson = EchoStorageJson.encodeToString(feedItemListSerializer, cachedItems)
        val tabsJson = tabs?.let { EchoStorageJson.encodeToString(tabListSerializer, it) }
        val buttonsJson = buttons?.let { EchoStorageJson.encodeToString(FeedButtons.serializer(), it) }
        val byteSize = itemsJson.encodeToByteArray().size.toLong() +
            (tabsJson?.encodeToByteArray()?.size ?: 0) +
            (buttonsJson?.encodeToByteArray()?.size ?: 0)

        db.write {
            put("feed_pages_cache") {
                "extension_id" to key.extensionId
                "account_key" to key.accountKey
                "feed_scope" to key.scope.dbKey
                "feed_id" to key.feedId
                "tab_id" to normalizedTab
                "items_json" to itemsJson
                "tabs_json" to tabsJson
                "buttons_json" to buttonsJson
                "background_json" to null
                "next_cursor" to nextCursor
                "page_count" to pageCount.coerceAtLeast(1)
                "fetched_at_ms" to now
                "last_accessed_at_ms" to now
                "byte_size" to byteSize
            }
            pruneScopeLocked(key.scope, now)
            pruneGlobalBytesLocked()
        }
    }

    suspend fun readMediaDetails(
        extensionId: String,
        accountId: String?,
        itemKind: String,
        itemId: String,
    ): CachedMediaDetails? = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        val accountKey = normalizeAccountKey(accountId)
        val row = db.get("media_details_cache", extensionId, accountKey, itemKind, itemId)
            ?: return@withContext null
        val fetchedAtMs = row.getLong("fetched_at_ms")
        if (now - fetchedAtMs > MEDIA_DETAILS_MAX_STALE_MS) return@withContext null
        val item = decodeJsonOrNull {
            EchoStorageJson.decodeFromString(MediaItem.serializer(), row.getString("item_json"))
        } ?: return@withContext null

        runCatchingNonCancellation {
            db.updateByKey("media_details_cache", extensionId, accountKey, itemKind, itemId) {
                "last_accessed_at_ms" to now
            }
        }
        CachedMediaDetails(item = item, fetchedAtMs = fetchedAtMs)
    }

    suspend fun saveMediaDetails(
        extensionId: String,
        accountId: String?,
        item: MediaItem,
    ) = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        val accountKey = normalizeAccountKey(accountId)
        val itemJson = EchoStorageJson.encodeToString(MediaItem.serializer(), item)
        val byteSize = itemJson.encodeToByteArray().size.toLong()
        db.write {
            put("media_details_cache") {
                "extension_id" to extensionId
                "account_key" to accountKey
                "item_kind" to item.storageKind()
                "item_id" to item.id
                "item_json" to itemJson
                "fetched_at_ms" to now
                "last_accessed_at_ms" to now
                "byte_size" to byteSize
            }
            val overflow = query("media_details_cache") {
                orderBy("last_accessed_at_ms", KmpDbSortOrder.Desc)
                offset(MAX_MEDIA_DETAILS_ENTRIES)
            }
            for (row in overflow) {
                deleteByKey(
                    "media_details_cache",
                    row.getString("extension_id"),
                    row.getString("account_key"),
                    row.getString("item_kind"),
                    row.getString("item_id"),
                )
            }
        }
    }

    suspend fun invalidate(
        extensionId: String,
        accountId: String?,
        scope: ExtensionEvent.FeedInvalidated.Scope,
        feedId: String? = null,
    ) {
        val db = openDb()
        val accountKey = normalizeAccountKey(accountId)
        db.write {
            when (scope) {
                ExtensionEvent.FeedInvalidated.Scope.Home -> deleteScopeRows(extensionId, accountKey, FeedCacheScope.Home)
                ExtensionEvent.FeedInvalidated.Scope.Library -> deleteScopeRows(extensionId, accountKey, FeedCacheScope.Library)
                ExtensionEvent.FeedInvalidated.Scope.Dynamic -> deleteScopeRows(extensionId, accountKey, FeedCacheScope.Dynamic, feedId)
                ExtensionEvent.FeedInvalidated.Scope.MediaItem -> deleteMediaItemRows(extensionId, accountKey, feedId)
                ExtensionEvent.FeedInvalidated.Scope.All -> deleteAllScopeRows(extensionId, accountKey)
            }
        }
    }

    suspend fun clearExtension(extensionId: String) {
        val db = openDb()
        db.write {
            deleteWhere("feed_pages_cache") { "extension_id" eq extensionId }
            deleteWhere("feed_tabs_cache") { "extension_id" eq extensionId }
            deleteWhere("media_details_cache") { "extension_id" eq extensionId }
        }
    }

    suspend fun clearAll() {
        val db = openDb()
        db.write {
            clear("feed_pages_cache")
            clear("feed_tabs_cache")
            clear("media_details_cache")
        }
        db.compact()
    }

    suspend fun stats(): FeedCacheStats {
        val db = openDb()
        return db.read { queryStats() }
    }

    fun observeStats(): Flow<FeedCacheStats> = flow {
        val db = openDb()
        emitAll(
            db.observe(setOf("feed_pages_cache", "media_details_cache")) {
                queryStats()
            },
        )
    }

    private suspend fun KmpDbReadSession.queryStats(): FeedCacheStats {
        val pageCount = count("feed_pages_cache")
        val pageBytes = sumLong("feed_pages_cache", "byte_size")
        val mediaCount = count("media_details_cache")
        val mediaBytes = sumLong("media_details_cache", "byte_size")
        return FeedCacheStats(
            pageCount = pageCount,
            mediaDetailsCount = mediaCount,
            totalBytes = pageBytes + mediaBytes,
        )
    }

    private suspend fun touchPageAccess(
        db: KmpDatabase,
        key: FeedCacheKey,
        normalizedTab: String,
        now: Long,
    ) {
        runCatchingNonCancellation {
            db.updateByKey("feed_pages_cache", key.extensionId, key.accountKey, key.scope.dbKey, key.feedId, normalizedTab) {
                "last_accessed_at_ms" to now
            }
        }
    }

    private suspend fun KmpDbWriteSession.pruneScopeLocked(scope: FeedCacheScope, now: Long) {
        val cutoff = now - scope.maxStaleAgeMs
        deleteWhere("feed_pages_cache") {
            "feed_scope" eq scope.dbKey
            "fetched_at_ms" lt cutoff
        }
        val overflow = query("feed_pages_cache") {
            where { "feed_scope" eq scope.dbKey }
            orderBy("last_accessed_at_ms", KmpDbSortOrder.Desc)
            offset(scope.maxEntries)
        }
        for (row in overflow) {
            deleteByKey(
                "feed_pages_cache",
                row.getString("extension_id"),
                row.getString("account_key"),
                row.getString("feed_scope"),
                row.getString("feed_id"),
                row.getString("tab_id"),
            )
        }
    }

    private suspend fun KmpDbWriteSession.pruneGlobalBytesLocked() {
        pruneTableByByteBudgetLocked(
            table = "feed_pages_cache",
            maxBytes = MAX_TOTAL_FEED_CACHE_BYTES,
        ) { row ->
            deleteByKey(
                "feed_pages_cache",
                row.getString("extension_id"),
                row.getString("account_key"),
                row.getString("feed_scope"),
                row.getString("feed_id"),
                row.getString("tab_id"),
            )
        }
    }

    private suspend fun KmpDbWriteSession.deleteScopeRows(
        extensionId: String,
        accountKey: String,
        scope: FeedCacheScope,
        feedId: String? = null,
    ) {
        deleteWhere("feed_pages_cache") {
            "extension_id" eq extensionId
            "account_key" eq accountKey
            "feed_scope" eq scope.dbKey
            if (feedId != null) "feed_id" eq feedId
        }
        deleteWhere("feed_tabs_cache") {
            "extension_id" eq extensionId
            "account_key" eq accountKey
            "feed_scope" eq scope.dbKey
            if (feedId != null) "feed_id" eq feedId
        }
    }

    private suspend fun KmpDbWriteSession.deleteMediaItemRows(
        extensionId: String,
        accountKey: String,
        itemId: String?,
    ) {
        if (itemId != null) {
            for (kind in MEDIA_STORAGE_KINDS) {
                val mediaFeedId = "$kind:$itemId"
                deleteScopeRows(extensionId, accountKey, FeedCacheScope.MediaTracks, mediaFeedId)
                deleteScopeRows(extensionId, accountKey, FeedCacheScope.MediaRelated, mediaFeedId)
            }
            deleteWhere("media_details_cache") {
                "extension_id" eq extensionId
                "account_key" eq accountKey
                "item_id" eq itemId
            }
            deleteFeedPagesContainingMediaItem(extensionId, accountKey, itemId)
        } else {
            deleteScopeRows(extensionId, accountKey, FeedCacheScope.MediaTracks)
            deleteScopeRows(extensionId, accountKey, FeedCacheScope.MediaRelated)
            deleteWhere("media_details_cache") {
                "extension_id" eq extensionId
                "account_key" eq accountKey
            }
        }
        // Always evict cached Library pages (while keeping selected tabs in feed_tabs_cache)
        // so newly created or removed items like virtual Liked Songs stay in sync.
        deleteWhere("feed_pages_cache") {
            "extension_id" eq extensionId
            "account_key" eq accountKey
            "feed_scope" eq FeedCacheScope.Library.dbKey
        }
    }

    private suspend fun KmpDbWriteSession.deleteFeedPagesContainingMediaItem(
        extensionId: String,
        accountKey: String,
        itemId: String,
    ) {
        val encodedId = EchoStorageJson.encodeToString(String.serializer(), itemId)
        val candidateRows = query("feed_pages_cache") {
            where {
                "extension_id" eq extensionId
                "account_key" eq accountKey
            }
        }
        for (row in candidateRows) {
            val scopeKey = row.getString("feed_scope")
            if (scopeKey == FeedCacheScope.Library.dbKey ||
                scopeKey == FeedCacheScope.MediaTracks.dbKey ||
                scopeKey == FeedCacheScope.MediaRelated.dbKey
            ) {
                continue
            }
            val itemsJson = row.getString("items_json")
            if (encodedId !in itemsJson) continue
            val items = decodeJsonOrNull {
                EchoStorageJson.decodeFromString(feedItemListSerializer, itemsJson)
            } ?: continue
            if (items.containsMediaItem(itemId)) {
                deleteByKey(
                    "feed_pages_cache",
                    row.getString("extension_id"),
                    row.getString("account_key"),
                    scopeKey,
                    row.getString("feed_id"),
                    row.getString("tab_id"),
                )
            }
        }
    }

    private suspend fun KmpDbWriteSession.deleteAllScopeRows(
        extensionId: String,
        accountKey: String,
    ) {
        deleteWhere("feed_pages_cache") {
            "extension_id" eq extensionId
            "account_key" eq accountKey
        }
        deleteWhere("feed_tabs_cache") {
            "extension_id" eq extensionId
            "account_key" eq accountKey
        }
        deleteWhere("media_details_cache") {
            "extension_id" eq extensionId
            "account_key" eq accountKey
        }
    }
}

/** Returns `true` if this [FeedItem] directly displays a [MediaItem] matching [itemId]. */
fun FeedItem.containsMediaItem(itemId: String): Boolean = when (this) {
    is FeedItem.Media -> item.id == itemId || tracks.any { it.id == itemId }
    is FeedItem.Section -> items.any { card ->
        card is FeedItem.Media && (card.item.id == itemId || card.tracks.any { it.id == itemId })
    }
    is FeedItem.Category,
    is FeedItem.Header,
    is FeedItem.Custom,
    -> false
}

/** Returns `true` if any item in this feed list directly displays a [MediaItem] matching [itemId]. */
fun List<FeedItem>.containsMediaItem(itemId: String): Boolean = any { it.containsMediaItem(itemId) }

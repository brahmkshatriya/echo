package dev.brahmkshatriya.echo.app.storage

import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Serialized user-selected sort and filter state for a specific feed (and optional tab).
 */
@Serializable
data class PersistedFeedFilterSort(
    val sortId: String? = null,
    val isReversed: Boolean = false,
    val filters: Map<String, List<String>> = emptyMap(),
    val excludedFilters: Map<String, List<String>> = emptyMap(),
)

/**
 * Persistent storage for per-feed (and per-tab) sort and filter selections in `echo_main`,
 * so user-applied feed filters and sorts survive app restarts and cache clears until manually removed.
 */
class EchoFeedPreferencesRepository internal constructor(
    private val openDb: suspend () -> KmpDatabase,
) {
    suspend fun readFilterSort(
        key: FeedCacheKey,
        tabId: String?,
    ): PersistedFeedFilterSort? = withContext(Dispatchers.Default) {
        val db = openDb()
        val row = db.get(
            TABLE_FEED_FILTER_SORT_PREFS,
            key.extensionId,
            key.accountKey,
            key.scope.dbKey,
            key.feedId,
            tabId.orEmpty(),
        ) ?: return@withContext null
        decodeJsonOrNull {
            EchoStorageJson.decodeFromString(
                PersistedFeedFilterSort.serializer(),
                row.getString("selection_json"),
            )
        }
    }

    suspend fun saveFilterSort(
        key: FeedCacheKey,
        tabId: String?,
        selection: PersistedFeedFilterSort,
    ) = withContext(Dispatchers.Default) {
        val db = openDb()
        val json = EchoStorageJson.encodeToString(PersistedFeedFilterSort.serializer(), selection)
        db.write {
            put(TABLE_FEED_FILTER_SORT_PREFS) {
                "extension_id" to key.extensionId
                "account_key" to key.accountKey
                "feed_scope" to key.scope.dbKey
                "feed_id" to key.feedId
                "tab_id" to tabId.orEmpty()
                "selection_json" to json
                "updated_at_ms" to storageNowMs()
            }
        }
    }

    suspend fun clearFilterSort(
        key: FeedCacheKey,
        tabId: String?,
    ) = withContext(Dispatchers.Default) {
        val db = openDb()
        db.deleteByKey(
            TABLE_FEED_FILTER_SORT_PREFS,
            key.extensionId,
            key.accountKey,
            key.scope.dbKey,
            key.feedId,
            tabId.orEmpty(),
        )
    }

    suspend fun clearExtension(extensionId: String) = withContext(Dispatchers.Default) {
        val db = openDb()
        db.write {
            deleteWhere(TABLE_FEED_FILTER_SORT_PREFS) {
                "extension_id" eq extensionId
            }
        }
    }

    internal companion object {
        const val TABLE_FEED_FILTER_SORT_PREFS: String = "feed_filter_sort_prefs"
    }
}

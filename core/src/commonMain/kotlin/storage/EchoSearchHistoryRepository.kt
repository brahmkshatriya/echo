package dev.brahmkshatriya.echo.app.storage

import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import dev.brahmkshatriya.kmpstorage.db.KmpDbSortOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

private const val DEFAULT_MAX_SEARCH_HISTORY: Int = 30

@OptIn(ExperimentalAtomicApi::class)
class EchoSearchHistoryRepository internal constructor(
    private val openDb: suspend () -> KmpDatabase,
) {
    private val lastRecordedMs = AtomicLong(0L)

    suspend fun getRecent(
        extensionId: String,
        accountId: String?,
        filter: String = "",
        limit: Int = 20,
    ): List<String> {
        val db = openDb()
        val accountKey = normalizeAccountKey(accountId)
        val trimmed = filter.trim().lowercase()
        val rows = db.query("search_history") {
            where {
                "extension_id" eq extensionId
                "account_key" eq accountKey
                if (trimmed.isNotEmpty()) {
                    "query_norm".contains(trimmed, ignoreCase = false)
                }
            }
            orderBy("last_used_at_ms", KmpDbSortOrder.Desc)
            limit(limit.coerceAtLeast(1))
        }
        return rows.map { it.getString("query_text") }
    }

    suspend fun record(
        extensionId: String,
        accountId: String?,
        query: String,
        maxEntries: Int = DEFAULT_MAX_SEARCH_HISTORY,
    ) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val db = openDb()
        val accountKey = normalizeAccountKey(accountId)
        val norm = trimmed.lowercase()
        val now = nextMonotonicTimestamp()
        db.write {
            put("search_history") {
                "extension_id" to extensionId
                "account_key" to accountKey
                "query_norm" to norm
                "query_text" to trimmed
                "last_used_at_ms" to now
            }
            val overflow = query("search_history") {
                where {
                    "extension_id" eq extensionId
                    "account_key" eq accountKey
                }
                orderBy("last_used_at_ms", KmpDbSortOrder.Desc)
                offset(maxEntries.coerceAtLeast(1))
            }
            for (row in overflow) {
                deleteByKey("search_history", extensionId, accountKey, row.getString("query_norm"))
            }
        }
    }

    suspend fun delete(
        extensionId: String,
        accountId: String?,
        query: String,
    ) {
        val norm = query.trim().lowercase()
        if (norm.isEmpty()) return
        val db = openDb()
        val accountKey = normalizeAccountKey(accountId)
        db.deleteByKey("search_history", extensionId, accountKey, norm)
    }

    suspend fun count(): Long {
        val db = openDb()
        return db.count("search_history")
    }

    fun observeCount(): Flow<Long> = flow {
        val db = openDb()
        emitAll(db.observeCount("search_history"))
    }

    suspend fun clearAll() {
        val db = openDb()
        db.clear("search_history")
    }

    private fun nextMonotonicTimestamp(): Long {
        val now = storageNowMs()
        while (true) {
            val previous = lastRecordedMs.load()
            val next = if (now > previous) now else previous + 1L
            if (lastRecordedMs.compareAndSet(previous, next)) return next
        }
    }
}

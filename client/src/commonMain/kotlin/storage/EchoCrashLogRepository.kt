package dev.brahmkshatriya.echo.app.storage

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_VERSION
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import dev.brahmkshatriya.kmpstorage.db.KmpDbRow
import dev.brahmkshatriya.kmpstorage.db.KmpDbSortOrder
import dev.brahmkshatriya.kmpstorage.db.KmpDbWriteSession
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val DEFAULT_MAX_CRASH_LOGS: Int = 500
private const val MAX_CRASH_DETAILS_CHARS: Int = 128 * 1024
private const val MAX_CRASH_TITLE_CHARS: Int = 512
private const val DUPLICATE_WINDOW_MS: Long = 2_500L

@Immutable
enum class CrashLogSource(val label: String) {
    App("App"),
    Extension("Extension"),
    ;

    companion object {
        fun fromStored(raw: String?): CrashLogSource =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: App
    }
}

@Immutable
enum class CrashLogKind(val label: String) {
    FatalCrash("Fatal crash"),
    LoadError("Load error"),
    PlaybackError("Playback"),
    FeedError("Feed error"),
    RuntimeError("Error"),
    ;

    companion object {
        fun fromStored(raw: String?): CrashLogKind =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: RuntimeError
    }
}

@Immutable
data class CrashLogEntry(
    val id: Long,
    val source: CrashLogSource,
    val kind: CrashLogKind,
    val extensionId: String? = null,
    val extensionName: String? = null,
    val extensionVersion: String? = null,
    val header: String,
    val title: String,
    val subtitle: String? = null,
    val details: String,
    val platform: String,
    val appVersion: String,
    val createdAtMs: Long,
)

data class CrashLogDraft(
    val source: CrashLogSource,
    val kind: CrashLogKind,
    val extensionId: String? = null,
    val extensionName: String? = null,
    val extensionVersion: String? = null,
    val header: String,
    val title: String,
    val subtitle: String? = null,
    val details: String,
    val platform: String = getPlatform().name,
    val appVersion: String = ECHO_APP_VERSION,
    val createdAtMs: Long = storageNowMs(),
)

@OptIn(ExperimentalAtomicApi::class)
class EchoCrashLogRepository internal constructor(
    private val openDb: suspend () -> KmpDatabase,
) {
    private data class DedupSignature(
        val source: CrashLogSource,
        val kind: CrashLogKind,
        val extensionId: String?,
        val title: String,
    )

    private val lastTimestampMs = AtomicLong(0L)
    private val dedupLock = Mutex()
    private val recentSignatures = LinkedHashMap<DedupSignature, Long>()

    suspend fun record(
        draft: CrashLogDraft,
        deduplicate: Boolean = true,
        maxEntries: Int = DEFAULT_MAX_CRASH_LOGS,
    ): Long = withContext(Dispatchers.Default) {
        val normalized = normalizeDraft(draft)
        if (deduplicate && normalized.kind != CrashLogKind.FatalCrash && isRecentDuplicate(normalized)) {
            return@withContext -1L
        }
        val db = openDb()
        val timestamp = nextMonotonicTimestamp(normalized.createdAtMs)
        db.write {
            val id = insertCrashRowLocked(normalized, timestamp)
            pruneOverflowLocked(maxEntries.coerceAtLeast(1))
            id
        }
    }

    suspend fun recordBatch(
        drafts: List<CrashLogDraft>,
        maxEntries: Int = DEFAULT_MAX_CRASH_LOGS,
    ): Int = withContext(Dispatchers.Default) {
        if (drafts.isEmpty()) return@withContext 0
        val normalized = drafts.map(::normalizeDraft)
        val db = openDb()
        db.write {
            for (draft in normalized) {
                val timestamp = nextMonotonicTimestamp(draft.createdAtMs)
                insertCrashRowLocked(draft, timestamp)
            }
            pruneOverflowLocked(maxEntries.coerceAtLeast(1))
        }
        normalized.size
    }

    fun observeAll(limit: Int = DEFAULT_MAX_CRASH_LOGS): Flow<List<CrashLogEntry>> = flow {
        val db = openDb()
        emitAll(
            db.observe(setOf(TABLE_CRASH_LOGS)) {
                query(TABLE_CRASH_LOGS) {
                    orderBy("created_at_ms", KmpDbSortOrder.Desc)
                    orderBy("id", KmpDbSortOrder.Desc)
                    limit(limit.coerceAtLeast(1))
                }.map(::rowToEntry)
            },
        )
    }.flowOn(Dispatchers.Default)

    fun observeCount(): Flow<Long> = flow {
        val db = openDb()
        emitAll(db.observeCount(TABLE_CRASH_LOGS))
    }.flowOn(Dispatchers.Default)

    fun observeCountForExtension(extensionId: String): Flow<Long> = flow {
        val db = openDb()
        emitAll(
            db.observe(setOf(TABLE_CRASH_LOGS)) {
                query(TABLE_CRASH_LOGS) {
                    where { "extension_id" eq extensionId }
                }.size.toLong()
            },
        )
    }.flowOn(Dispatchers.Default)

    suspend fun deleteByIds(ids: Collection<Long>): Int = withContext(Dispatchers.Default) {
        val uniqueIds = ids.toSet()
        if (uniqueIds.isEmpty()) return@withContext 0
        val db = openDb()
        db.write {
            for (id in uniqueIds) {
                deleteByKey(TABLE_CRASH_LOGS, id)
            }
        }
        uniqueIds.size
    }

    suspend fun deleteForExtension(extensionId: String) = withContext(Dispatchers.Default) {
        val db = openDb()
        db.write {
            deleteWhere(TABLE_CRASH_LOGS) { "extension_id" eq extensionId }
        }
    }

    suspend fun deleteBySource(source: CrashLogSource) = withContext(Dispatchers.Default) {
        val db = openDb()
        db.write {
            deleteWhere(TABLE_CRASH_LOGS) { "source" eq source.name }
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.Default) {
        val db = openDb()
        db.clear(TABLE_CRASH_LOGS)
    }

    private suspend fun isRecentDuplicate(draft: CrashLogDraft): Boolean = dedupLock.withLock {
        val now = storageNowMs()
        val iterator = recentSignatures.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.value !in 0L..DUPLICATE_WINDOW_MS) {
                iterator.remove()
            }
        }
        val signature = DedupSignature(
            source = draft.source,
            kind = draft.kind,
            extensionId = draft.extensionId,
            title = draft.title,
        )
        val previous = recentSignatures[signature]
        if (previous != null && now - previous in 0L..DUPLICATE_WINDOW_MS) {
            return@withLock true
        }
        recentSignatures[signature] = now
        while (recentSignatures.size > 64) {
            recentSignatures.remove(recentSignatures.keys.first())
        }
        false
    }

    private suspend fun KmpDbWriteSession.insertCrashRowLocked(
        draft: CrashLogDraft,
        timestampMs: Long,
    ): Long = insert(TABLE_CRASH_LOGS) {
        "source" to draft.source.name
        "kind" to draft.kind.name
        "extension_id" to draft.extensionId
        "extension_name" to draft.extensionName
        "extension_version" to draft.extensionVersion
        "header" to draft.header
        "title" to draft.title
        "subtitle" to draft.subtitle
        "details" to draft.details
        "platform" to draft.platform
        "app_version" to draft.appVersion
        "created_at_ms" to timestampMs
    }

    private suspend fun KmpDbWriteSession.pruneOverflowLocked(maxEntries: Int) {
        val overflow = query(TABLE_CRASH_LOGS) {
            orderBy("created_at_ms", KmpDbSortOrder.Desc)
            orderBy("id", KmpDbSortOrder.Desc)
            offset(maxEntries)
        }
        for (row in overflow) {
            deleteByKey(TABLE_CRASH_LOGS, row.getLong("id"))
        }
    }

    private fun normalizeDraft(draft: CrashLogDraft): CrashLogDraft {
        val cleanExtensionId = draft.extensionId?.trim()?.takeIf(String::isNotEmpty)
        val cleanExtensionName = draft.extensionName?.trim()?.takeIf(String::isNotEmpty)
        val cleanExtensionVersion = draft.extensionVersion?.trim()?.takeIf(String::isNotEmpty)
        val cleanHeader = draft.header.trim().ifBlank {
            if (draft.source == CrashLogSource.Extension) "Extension Error" else "App Error"
        }
        val cleanTitle = draft.title
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
            .ifBlank { cleanHeader }
            .take(MAX_CRASH_TITLE_CHARS)
        val cleanSubtitle = draft.subtitle?.trim()?.takeIf(String::isNotEmpty)
        val rawDetails = draft.details.trimEnd().ifBlank { cleanTitle }
        val cleanDetails = if (rawDetails.length > MAX_CRASH_DETAILS_CHARS) {
            rawDetails.take(MAX_CRASH_DETAILS_CHARS) + "\n\n... [truncated]"
        } else {
            rawDetails
        }
        return draft.copy(
            extensionId = cleanExtensionId,
            extensionName = cleanExtensionName,
            extensionVersion = cleanExtensionVersion,
            header = cleanHeader,
            title = cleanTitle,
            subtitle = cleanSubtitle,
            details = cleanDetails,
            platform = draft.platform.trim().ifBlank { getPlatform().name },
            appVersion = draft.appVersion.trim().ifBlank { ECHO_APP_VERSION },
        )
    }

    private fun rowToEntry(row: KmpDbRow): CrashLogEntry = CrashLogEntry(
        id = row.getLong("id"),
        source = CrashLogSource.fromStored(row.getString("source")),
        kind = CrashLogKind.fromStored(row.getString("kind")),
        extensionId = row.getStringOrNull("extension_id"),
        extensionName = row.getStringOrNull("extension_name"),
        extensionVersion = row.getStringOrNull("extension_version"),
        header = row.getString("header"),
        title = row.getString("title"),
        subtitle = row.getStringOrNull("subtitle"),
        details = row.getString("details"),
        platform = row.getString("platform"),
        appVersion = row.getString("app_version"),
        createdAtMs = row.getLong("created_at_ms"),
    )

    private fun nextMonotonicTimestamp(candidateMs: Long): Long {
        val candidate = if (candidateMs > 0L) candidateMs else storageNowMs()
        while (true) {
            val previous = lastTimestampMs.load()
            val next = if (candidate > previous) candidate else previous + 1L
            if (lastTimestampMs.compareAndSet(previous, next)) return next
        }
    }

    internal companion object {
        const val TABLE_CRASH_LOGS: String = "crash_logs"
    }
}

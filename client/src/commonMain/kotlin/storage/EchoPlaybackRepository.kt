package dev.brahmkshatriya.echo.app.storage

import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerQueue
import dev.brahmkshatriya.echo.app.playback.QueueEntry
import dev.brahmkshatriya.echo.app.playback.QueueMainTab
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.playback.streamablesToUnresolvedMediaQualities
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import dev.brahmkshatriya.kmpstorage.db.KmpDbSortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

private const val MAX_PERSISTED_RESUME_POSITIONS: Int = 128

@Serializable
internal data class PersistedPlayableMedia(
    val id: String,
    val uri: String = "",
    val title: String,
    val artist: String = "",
    val album: String = "",
    val artworkUri: String? = null,
    val durationMs: Long? = null,
    val kind: String = MediaKind.Audio.name,
    val mimeType: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val extensionId: String? = null,
    val sourceTrack: Track? = null,
)

@Serializable
internal sealed interface PersistedQueueSource {
    @Serializable
    data class Media(
        val extensionId: String,
        val item: MediaItem,
        val title: String,
    ) : PersistedQueueSource

    @Serializable
    data class Feed(
        val extensionId: String,
        val ref: FeedRef,
        val title: String,
        val subtitle: String? = null,
        val accentImage: ImageSource? = null,
        val accentHexColor: String? = null,
        val accentSeedKey: String? = null,
    ) : PersistedQueueSource

    @Serializable
    data class Search(
        val extensionId: String,
        val query: String,
        val activeTab: Tab? = null,
        val shelfTitle: String? = null,
    ) : PersistedQueueSource

    @Serializable
    data class MainTab(
        val tab: String,
        val extensionId: String,
        val activeTab: Tab? = null,
        val shelfTitle: String? = null,
        val fallbackTitle: String,
    ) : PersistedQueueSource

    @Serializable
    data class SingleTrack(
        val extensionId: String?,
        val track: Track,
        val extensionName: String? = null,
    ) : PersistedQueueSource

    @Serializable
    data class ManualQueue(
        val title: String = "Queue",
        val headerLabel: String = "Playing from",
    ) : PersistedQueueSource
}

data class PersistedPlaybackSnapshot(
    val queues: List<PlayerQueue>,
    val currentEntryId: Int,
    val positionMs: Long,
    val durationMs: Long,
    val radioEnabled: Boolean,
    val resumePositions: Map<String, Float> = emptyMap(),
)

internal fun QueueSource.toPersisted(): PersistedQueueSource = when (this) {
    is QueueSource.Media -> PersistedQueueSource.Media(extensionId, item, title)
    is QueueSource.Feed -> PersistedQueueSource.Feed(
        extensionId = extensionId,
        ref = ref,
        title = title,
        subtitle = subtitle,
        accentImage = accentImage,
        accentHexColor = accentHexColor,
        accentSeedKey = accentSeedKey,
    )
    is QueueSource.Search -> PersistedQueueSource.Search(extensionId, query, activeTab, shelfTitle)
    is QueueSource.MainTab -> PersistedQueueSource.MainTab(
        tab = tab.name,
        extensionId = extensionId,
        activeTab = activeTab,
        shelfTitle = shelfTitle,
        fallbackTitle = fallbackTitle,
    )
    is QueueSource.SingleTrack -> PersistedQueueSource.SingleTrack(extensionId, track, extensionName)
    is QueueSource.ManualQueue -> PersistedQueueSource.ManualQueue(title, headerLabel)
}

internal fun PersistedQueueSource.toModel(): QueueSource = when (this) {
    is PersistedQueueSource.Media -> QueueSource.Media(extensionId, item, title)
    is PersistedQueueSource.Feed -> QueueSource.Feed(
        extensionId = extensionId,
        ref = ref,
        title = title,
        subtitle = subtitle,
        accentImage = accentImage,
        accentHexColor = accentHexColor,
        accentSeedKey = accentSeedKey,
    )
    is PersistedQueueSource.Search -> QueueSource.Search(extensionId, query, activeTab, shelfTitle)
    is PersistedQueueSource.MainTab -> QueueSource.MainTab(
        tab = QueueMainTab.entries.firstOrNull { it.name == tab } ?: QueueMainTab.Home,
        extensionId = extensionId,
        activeTab = activeTab,
        shelfTitle = shelfTitle,
        fallbackTitle = fallbackTitle,
    )
    is PersistedQueueSource.SingleTrack -> QueueSource.SingleTrack(extensionId, track, extensionName)
    is PersistedQueueSource.ManualQueue -> QueueSource.ManualQueue(title, headerLabel)
}

internal fun PlayableMedia.toPersisted(): PersistedPlayableMedia {
    val isExtensionTrack = extensionId != null && sourceTrack != null
    return PersistedPlayableMedia(
        id = id,
        // Extension stream URLs expire; always re-resolve fresh on next playback.
        uri = if (isExtensionTrack) "" else uri,
        title = title,
        artist = artist,
        album = album,
        artworkUri = artworkUri,
        durationMs = durationMs,
        kind = kind.name,
        mimeType = if (isExtensionTrack) null else mimeType,
        headers = if (isExtensionTrack) emptyMap() else headers,
        extensionId = extensionId,
        sourceTrack = sourceTrack,
    )
}

internal fun PersistedPlayableMedia.toModel(): PlayableMedia {
    val isExtensionTrack = extensionId != null && sourceTrack != null
    val resolvedKind = MediaKind.entries.firstOrNull { it.name == kind } ?: MediaKind.Audio
    val restoredQualities = if (isExtensionTrack) {
        streamablesToUnresolvedMediaQualities(sourceTrack.streamables)
    } else {
        emptyList()
    }
    return PlayableMedia(
        id = id,
        uri = if (isExtensionTrack) "" else uri,
        title = title,
        artist = artist,
        album = album,
        artworkUri = artworkUri,
        durationMs = durationMs,
        kind = resolvedKind,
        mimeType = if (isExtensionTrack) null else mimeType,
        qualities = restoredQualities,
        headers = if (isExtensionTrack) emptyMap() else headers,
        extensionId = extensionId,
        sourceTrack = sourceTrack,
        isStreamResolved = !isExtensionTrack && uri.isNotBlank(),
    )
}

class EchoPlaybackRepository internal constructor(
    private val openDb: suspend () -> KmpDatabase,
) {
    private val intListSerializer = ListSerializer(Int.serializer())

    suspend fun loadSnapshot(): PersistedPlaybackSnapshot? = withContext(Dispatchers.Default) {
        val db = openDb()
        db.read {
            val stateRow = get("playback_state", 1L) ?: return@read null
            val queueRows = query("playback_queues") {
                orderBy("queue_index", KmpDbSortOrder.Asc)
            }
            if (queueRows.isEmpty()) return@read null

            val entryRows = query("playback_queue_entries") {
                orderBy("queue_index", KmpDbSortOrder.Asc)
                orderBy("position", KmpDbSortOrder.Asc)
            }
            val entriesByQueue = HashMap<Int, MutableList<QueueEntry>>()
            for (row in entryRows) {
                val playable = decodeJsonOrNull {
                    EchoStorageJson.decodeFromString(PersistedPlayableMedia.serializer(), row.getString("playable_json"))
                }?.toModel() ?: continue
                val sourceOverride = row.getStringOrNull("source_override_json")?.let { raw ->
                    decodeJsonOrNull {
                        EchoStorageJson.decodeFromString(PersistedQueueSource.serializer(), raw)
                    }?.toModel()
                }
                entriesByQueue.getOrPut(row.getInt("queue_index")) { mutableListOf() }
                    .add(QueueEntry(id = row.getInt("entry_id"), media = playable, sourceOverride = sourceOverride))
            }

            val queues = queueRows.mapNotNull { row ->
                val entries = entriesByQueue[row.getInt("queue_index")].orEmpty()
                if (entries.isEmpty()) return@mapNotNull null
                val source = row.getStringOrNull("source_json")?.let { raw ->
                    decodeJsonOrNull {
                        EchoStorageJson.decodeFromString(PersistedQueueSource.serializer(), raw)
                    }?.toModel()
                }
                val unshuffledOrder = row.getStringOrNull("unshuffled_order_json")?.let { raw ->
                    decodeJsonOrNull { EchoStorageJson.decodeFromString(intListSerializer, raw) }
                }?.takeIf { it.isNotEmpty() } ?: entries.map { it.id }
                val repeatMode = RepeatMode.entries.firstOrNull { it.name == row.getString("repeat_mode") }
                    ?: RepeatMode.Off
                PlayerQueue(
                    id = row.getString("queue_id"),
                    title = row.getString("title"),
                    entries = entries,
                    source = source,
                    unshuffledOrder = unshuffledOrder,
                    shuffleEnabled = row.getBoolean("shuffle_enabled"),
                    repeatMode = repeatMode,
                )
            }
            if (queues.isEmpty()) return@read null

            val resumeRows = query("playback_resume_positions") {
                orderBy("updated_at_ms", KmpDbSortOrder.Desc)
                limit(MAX_PERSISTED_RESUME_POSITIONS)
            }
            val resumeMap = LinkedHashMap<String, Float>(resumeRows.size * 2)
            for (row in resumeRows) {
                resumeMap[row.getString("media_id")] = row.getLong("position_ms").coerceAtLeast(0L).toFloat()
            }

            PersistedPlaybackSnapshot(
                queues = queues,
                currentEntryId = stateRow.getInt("current_entry_id"),
                positionMs = stateRow.getLong("position_ms").coerceAtLeast(0L),
                durationMs = stateRow.getLong("duration_ms").coerceAtLeast(0L),
                radioEnabled = stateRow.getBoolean("radio_enabled"),
                resumePositions = resumeMap,
            )
        }
    }

    suspend fun saveSnapshot(snapshot: PersistedPlaybackSnapshot) = withContext(Dispatchers.Default) {
        val db = openDb()
        val now = storageNowMs()
        if (snapshot.queues.isEmpty()) {
            clearSnapshot()
            return@withContext
        }

        val queueParams = snapshot.queues.mapIndexed { qIdx, queue ->
            QueueInsertParam(
                index = qIdx,
                id = queue.id,
                title = queue.title,
                sourceJson = queue.source?.toPersisted()?.let {
                    EchoStorageJson.encodeToString(PersistedQueueSource.serializer(), it)
                },
                unshuffledOrderJson = queue.unshuffledOrder
                    .takeIf { it.isNotEmpty() }
                    ?.let { EchoStorageJson.encodeToString(intListSerializer, it) },
                shuffleEnabled = queue.shuffleEnabled,
                repeatMode = queue.repeatMode.name,
            )
        }
        val entryParams = buildEntryInsertParams(snapshot.queues)

        db.write {
            clear("playback_queue_entries")
            clear("playback_queues")
            put("playback_state") {
                "id" to 1L
                "current_entry_id" to snapshot.currentEntryId
                "position_ms" to snapshot.positionMs.coerceAtLeast(0L)
                "duration_ms" to snapshot.durationMs.coerceAtLeast(0L)
                "radio_enabled" to snapshot.radioEnabled
                "updated_at_ms" to now
            }
            putAll("playback_queues", queueParams) { param ->
                "queue_index" to param.index
                "queue_id" to param.id
                "title" to param.title
                "source_json" to param.sourceJson
                "unshuffled_order_json" to param.unshuffledOrderJson
                "shuffle_enabled" to param.shuffleEnabled
                "repeat_mode" to param.repeatMode
            }
            putAll("playback_queue_entries", entryParams) { param ->
                "queue_index" to param.queueIndex
                "position" to param.position
                "entry_id" to param.entryId
                "media_id" to param.mediaId
                "extension_id" to param.extensionId
                "track_id" to param.trackId
                "playable_json" to param.playableJson
                "source_override_json" to param.sourceOverrideJson
            }

            if (snapshot.resumePositions.isNotEmpty()) {
                val recentEntries = snapshot.resumePositions.entries.toList()
                    .takeLast(MAX_PERSISTED_RESUME_POSITIONS)
                putAll("playback_resume_positions", recentEntries) { entry ->
                    "media_id" to entry.key
                    "position_ms" to entry.value.toLong().coerceAtLeast(0L)
                    "updated_at_ms" to now
                }
                val overflow = query("playback_resume_positions") {
                    orderBy("updated_at_ms", KmpDbSortOrder.Desc)
                    offset(MAX_PERSISTED_RESUME_POSITIONS)
                }
                for (row in overflow) {
                    deleteByKey("playback_resume_positions", row.getString("media_id"))
                }
            }
        }
    }

    suspend fun savePlaybackPointer(
        currentEntryId: Int,
        positionMs: Long,
        durationMs: Long,
        radioEnabled: Boolean,
    ): Boolean {
        val db = openDb()
        val now = storageNowMs()
        val clampedPos = positionMs.coerceAtLeast(0L)
        val clampedDur = durationMs.coerceAtLeast(0L)
        return db.write {
            val existing = get("playback_state", 1L) ?: return@write false
            val resolvedDur = if (clampedDur > 0L) clampedDur else existing.getLong("duration_ms")
            updateByKey("playback_state", 1L) {
                "current_entry_id" to currentEntryId
                "position_ms" to clampedPos
                "duration_ms" to resolvedDur
                "radio_enabled" to radioEnabled
                "updated_at_ms" to now
            }
            true
        }
    }

    suspend fun savePosition(
        currentEntryId: Int,
        mediaId: String?,
        positionMs: Long,
        durationMs: Long,
    ) {
        val db = openDb()
        val now = storageNowMs()
        val clampedPos = positionMs.coerceAtLeast(0L)
        val clampedDur = durationMs.coerceAtLeast(0L)
        db.write {
            val existing = get("playback_state", 1L)
            if (existing != null) {
                val resolvedDur = if (clampedDur > 0L) clampedDur else existing.getLong("duration_ms")
                updateByKey("playback_state", 1L) {
                    "current_entry_id" to currentEntryId
                    "position_ms" to clampedPos
                    "duration_ms" to resolvedDur
                    "updated_at_ms" to now
                }
            }
            if (!mediaId.isNullOrBlank()) {
                put("playback_resume_positions") {
                    "media_id" to mediaId
                    "position_ms" to clampedPos
                    "updated_at_ms" to now
                }
            }
        }
    }

    suspend fun clearSnapshot() {
        val db = openDb()
        db.write {
            clear("playback_queue_entries")
            clear("playback_queues")
            clear("playback_state")
        }
    }

    private fun buildEntryInsertParams(queues: List<PlayerQueue>): List<EntryInsertParam> = buildList {
        queues.forEachIndexed { qIdx, queue ->
            queue.entries.forEachIndexed { pos, entry ->
                add(toEntryInsertParam(qIdx, pos, entry))
            }
        }
    }

    private fun toEntryInsertParam(
        queueIndex: Int,
        position: Int,
        entry: QueueEntry,
    ): EntryInsertParam = EntryInsertParam(
        queueIndex = queueIndex,
        position = position,
        entryId = entry.id,
        mediaId = entry.media.id,
        extensionId = entry.media.extensionId,
        trackId = entry.media.sourceTrack?.id,
        playableJson = EchoStorageJson.encodeToString(
            PersistedPlayableMedia.serializer(),
            entry.media.toPersisted(),
        ),
        sourceOverrideJson = entry.sourceOverride?.toPersisted()?.let {
            EchoStorageJson.encodeToString(PersistedQueueSource.serializer(), it)
        },
    )

    private data class QueueInsertParam(
        val index: Int,
        val id: String,
        val title: String,
        val sourceJson: String?,
        val unshuffledOrderJson: String?,
        val shuffleEnabled: Boolean,
        val repeatMode: String,
    )

    private data class EntryInsertParam(
        val queueIndex: Int,
        val position: Int,
        val entryId: Int,
        val mediaId: String,
        val extensionId: String?,
        val trackId: String?,
        val playableJson: String,
        val sourceOverrideJson: String?,
    )
}

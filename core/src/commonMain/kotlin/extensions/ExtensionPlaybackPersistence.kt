package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import dev.brahmkshatriya.echo.app.playback.MAX_PLAYBACK_VOLUME
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlaybackResumptionSnapshot
import dev.brahmkshatriya.echo.app.playback.PlayerQueue
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.ReplayGainConfig
import dev.brahmkshatriya.echo.app.playback.withUpdatedTrackMetadata
import dev.brahmkshatriya.echo.app.platform.isLocalFileUriMissing
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.loadAppSettingsSnapshot
import dev.brahmkshatriya.echo.app.storage.PersistedPlaybackSnapshot
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

internal const val QUEUE_PREFETCH_THRESHOLD: Int = 3
internal const val MAX_EMPTY_QUEUE_PAGES: Int = 5
private const val MAX_SYNCED_MEDIA_GENERATION_ENTRIES: Int = 256
private const val MAX_FAVOURITE_LOCK_ENTRIES: Int = 64
private const val PLAYBACK_STATE_NAMESPACE: String = "playback_state"
private const val KEY_PLAYBACK_VOLUME: String = "playback_volume_v1"
private const val KEY_LAST_AUDIBLE_VOLUME: String = "last_audible_volume_v1"

internal data class QueuePagerState(
    val extensionId: String,
    var nextCursor: String?,
    val loadNextPage: suspend (cursor: String) -> FeedPage<Track>,
    var loadJob: Job? = null,
)

/**
 * Handles persisted playback queue snapshots and OS resumption, lazy queue pagination, active
 * player-engine binding, and favourite/account/invalidation synchronization for [ExtensionPlaybackBridge].
 */
internal class ExtensionPlaybackPersistence(
    private val extensions: ExtensionComponent,
    private val session: PlayerSession,
    private val scope: CoroutineScope,
    private val applyInitialSettings: (AppSettingsSnapshot) -> Unit,
    private val readPreferredPlayerExtensionId: () -> String?,
    private val trackToPlayableMedia: (extensionId: String, track: Track) -> PlayableMedia,
) {
    private data class FavouriteSyncKey(
        val mediaId: String?,
        val extensionId: String?,
        val trackId: String?,
        val isStreamResolved: Boolean,
        val handle: EchoExtensionHandle?,
    )

    private data class QueuePersistSignal(
        val queues: List<PlayerQueue>,
        val currentEntryId: Int,
        val radioEnabled: Boolean,
    )

    private val restorationDone = CompletableDeferred<Unit>()
    private val queuePagers = mutableMapOf<String, QueuePagerState>()
    private var favouriteSyncJob: Job? = null
    private val favouriteMutationMapLock = Mutex()
    private val favouriteMutationLocks = hashMapOf<String, Mutex>()
    private val latestFavouriteTarget = hashMapOf<String, Boolean>()
    private val switchingAccountExtensions = mutableSetOf<String>()
    private val extensionAccountGeneration = mutableMapOf<String, Long>()
    private val syncedMediaGeneration = mutableMapOf<String, Long>()

    var keepPlayerQueue: Boolean = true
    var onResumableStateChanged: ((Boolean) -> Unit)? = null

    fun attach() {
        session.onQueueLoadMoreRequest = ::loadNextQueuePage
        session.onPlaybackResumption = ::handlePlaybackResumption
        session.onFavouriteChanged = ::handleFavouriteChanged

        launchQueuePersistence()
        launchPlayerEngineObserver()
        launchQueuePagerObserver()
        launchFavouriteSyncObserver()
    }

    fun updateKeepPlayerQueue(enabled: Boolean) {
        if (keepPlayerQueue == enabled) return
        keepPlayerQueue = enabled
        session.keepPlayerQueue = enabled
        onResumableStateChanged?.invoke(enabled && session.hasQueue)
        scope.launch {
            if (!enabled) {
                runCatchingNonCancellation {
                    extensions.database.playback.clearSnapshot()
                }.logWarnOnFailure("EchoPlayback") { t -> "Failed to clear saved queue: ${t.message}" }
            } else if (session.hasQueue) {
                persistPlaybackSnapshot(
                    QueuePersistSignal(
                        queues = session.queues,
                        currentEntryId = session.currentEntryId,
                        radioEnabled = session.radioEnabled,
                    ),
                )
            }
        }
    }

    suspend fun handlePlaybackResumption(forPlayback: Boolean): PlaybackResumptionSnapshot? {
        restorationDone.await()
        if (!keepPlayerQueue) return null
        if (!session.hasQueue) {
            val saved = runCatchingNonCancellation { extensions.database.playback.loadSnapshot() }.getOrNull()
                ?: return null
            if (!forPlayback) {
                val entries = saved.queues.flatMap { it.entries }
                if (entries.isEmpty()) return null
                val startIndex = entries.indexOfFirst { it.id == saved.currentEntryId }.coerceAtLeast(0)
                return PlaybackResumptionSnapshot(
                    items = entries,
                    startIndex = startIndex,
                    startPositionMs = saved.positionMs.coerceAtLeast(0L),
                )
            }
            session.restorePersistedState(
                queues = saved.queues,
                currentEntryId = saved.currentEntryId,
                positionMs = saved.positionMs,
                durationMs = saved.durationMs,
                radioEnabled = saved.radioEnabled,
            )
        }
        val entries = session.entries
        if (entries.isEmpty()) return null
        val startIndex = session.indexOfEntry(session.currentEntryId).coerceIn(0, entries.lastIndex)
        val startPositionMs = session.activeTimeline?.second?.positionMs?.toLong()?.coerceAtLeast(0L) ?: 0L
        if (forPlayback) {
            extensions.initialize()
            ensurePlayerEngineBoundForResumption()
            session.play()
        }
        return PlaybackResumptionSnapshot(
            items = entries,
            startIndex = startIndex,
            startPositionMs = startPositionMs,
        )
    }

    suspend fun ensureReadyForPlayback() {
        restorationDone.await()
        extensions.initialize()
        withContext(extensions.uiDispatcher) {
            ensurePlayerEngineBoundForResumption()
        }
    }

    private suspend fun ensurePlayerEngineBoundForResumption() {
        if (session.engine.activeEngine != null) return
        extensions.awaitPendingStartupJobs()
        val resolvedEngine = resolveActivePlayerExtension()?.playerEngine
        if (resolvedEngine != null) {
            session.engine.setPlayerEngine(resolvedEngine)
            return
        }
        val hasEnabledPlayerExtension = extensions.extensions.any { ext ->
            ext.enabled && Capability.PlayerEngine in ext.capabilities
        }
        if (hasEnabledPlayerExtension) {
            withTimeoutOrNull(15.seconds) {
                snapshotFlow { session.engine.activeEngine }.first { it != null }
            }
        }
    }

    fun registerQueuePager(queueId: String, state: QueuePagerState) {
        queuePagers[queueId] = state
        session.setQueueHasMorePages(queueId, state.nextCursor != null)
    }

    fun clearAllQueuePagers() {
        val existingIds = queuePagers.keys.toList()
        queuePagers.values.forEach { it.loadJob?.cancel() }
        queuePagers.clear()
        for (queueId in existingIds) {
            session.setQueueHasMorePages(queueId, hasMore = false)
        }
    }

    fun currentAccountGeneration(extensionId: String): Long =
        extensionAccountGeneration[extensionId] ?: 0L

    fun recordSyncedMediaGeneration(mediaId: String, generation: Long) {
        if (syncedMediaGeneration.size >= MAX_SYNCED_MEDIA_GENERATION_ENTRIES) {
            val activeIds = session.entries.mapTo(HashSet()) { it.media.id }
            syncedMediaGeneration.keys.retainAll(activeIds)
        }
        syncedMediaGeneration[mediaId] = generation
    }

    fun loadNextQueuePage(queueId: String) {
        val pager = queuePagers[queueId] ?: return
        val cursor = pager.nextCursor ?: return
        if (pager.loadJob?.isActive == true) return
        pager.loadJob = scope.launch {
            runCatchingNonCancellation {
                fetchAndAppendNextQueuePage(queueId, pager, cursor)
            }.onFailure { t ->
                session.reportError(
                    title = "Could not load more queue tracks",
                    error = t,
                    entryId = null,
                    extensionId = pager.extensionId,
                    header = "Extension Error",
                    onRetry = { loadNextQueuePage(queueId) },
                )
            }
        }
    }

    private suspend fun fetchAndAppendNextQueuePage(
        queueId: String,
        pager: QueuePagerState,
        initialCursor: String,
    ) {
        var currentCursor: String? = initialCursor
        var attempts = 0
        while (currentCursor != null && attempts < MAX_EMPTY_QUEUE_PAGES) {
            val cursorToFetch = currentCursor
            val page = withContext(extensions.dispatcher) { pager.loadNextPage(cursorToFetch) }
            currentCursor = page.nextCursor
            attempts++
            if (page.items.isEmpty()) continue
            if (queuePagers[queueId] === pager) {
                pager.nextCursor = currentCursor
                session.appendToQueueGroup(
                    queueId = queueId,
                    items = page.items.map { trackToPlayableMedia(pager.extensionId, it) },
                )
                session.setQueueHasMorePages(queueId, currentCursor != null)
            }
            return
        }
        if (queuePagers[queueId] === pager) {
            pager.nextCursor = currentCursor
            session.setQueueHasMorePages(queueId, currentCursor != null)
        }
    }

    private fun handleFavouriteChanged(media: PlayableMedia, favourite: Boolean) {
        if (session.currentMedia?.id == media.id) {
            favouriteSyncJob?.cancel()
        }
        val extId = media.extensionId ?: return
        val track = media.sourceTrack ?: return
        latestFavouriteTarget[media.id] = favourite
        scope.launch {
            withFavouriteLock(media.id) {
                syncSingleFavouriteChangeLocked(media, extId, track, favourite)
            }
        }
    }

    private suspend fun syncSingleFavouriteChangeLocked(
        media: PlayableMedia,
        extId: String,
        track: Track,
        favourite: Boolean,
    ) {
        if (latestFavouriteTarget[media.id] != favourite) return
        val handle = extensions.get(extId)?.handle
        if (handle == null) {
            if (latestFavouriteTarget[media.id] == favourite) {
                session.setFavouriteLocal(media.id, !favourite)
            }
            session.reportError(
                title = if (favourite) "Could not like '${track.title}'" else "Could not unlike '${track.title}'",
                error = IllegalStateException("Extension '$extId' is not loaded"),
                entryId = session.currentEntryId,
                extensionId = extId,
                header = "Extension Error",
            )
            return
        }
        if (Capability.Like !in handle.capabilities || ItemAction.Like !in track.actions) return
        runCatchingNonCancellation {
            withContext(extensions.dispatcher) { handle.setLiked(track, favourite) }
        }.onFailure { e ->
            if (latestFavouriteTarget[media.id] == favourite) {
                session.setFavouriteLocal(media.id, !favourite)
            }
            session.reportError(
                title = if (favourite) "Could not like '${track.title}'" else "Could not unlike '${track.title}'",
                error = e,
                entryId = session.currentEntryId,
                extensionId = extId,
                header = "Extension Error",
                onRetry = {
                    session.setFavouriteLocal(media.id, favourite)
                    handleFavouriteChanged(media, favourite)
                },
            )
        }
    }

    private suspend fun <T> withFavouriteLock(mediaId: String, block: suspend () -> T): T {
        val lock = favouriteMutationMapLock.withLock {
            favouriteMutationLocks.getOrPut(mediaId) { Mutex() }
        }
        return try {
            lock.withLock { block() }
        } finally {
            favouriteMutationMapLock.withLock {
                if (favouriteMutationLocks.size > MAX_FAVOURITE_LOCK_ENTRIES && !lock.isLocked) {
                    favouriteMutationLocks.remove(mediaId)
                }
            }
        }
    }

    private fun resolveActivePlayerExtension(): ManagedExtension? {
        val loaded = extensions.playerExtensions.filter { it.playerEngine != null }
        val preferredId = readPreferredPlayerExtensionId()
        if (!preferredId.isNullOrBlank()) {
            loaded.firstOrNull { it.id == preferredId }?.let { return it }
        }
        return loaded.firstOrNull()
    }

    private fun launchPlayerEngineObserver() {
        val initialEngine = resolveActivePlayerExtension()?.playerEngine
        if (initialEngine != null) {
            session.engine.setPlayerEngine(initialEngine)
        }
        scope.launch {
            snapshotFlow {
                val activeExt = resolveActivePlayerExtension()
                activeExt?.playerEngine to activeExt?.settingsValues
            }
                .distinctUntilChanged()
                .collect { [activeEngine, settingsValues] ->
                    val engineChanged = session.engine.activeEngine !== activeEngine
                    session.engine.setPlayerEngine(activeEngine)
                    if (!engineChanged && activeEngine != null && settingsValues != null) {
                        session.engine.resetDecksIfIdle()
                    }
                }
        }
    }

    private fun launchQueuePersistence() {
        scope.launch {
            try {
                restoreInitialSettingsAndQueue()
            } finally {
                restorationDone.complete(Unit)
            }
        }

        // Persist playback volume across app restarts regardless of keepPlayerQueue.
        scope.launch {
            restorationDone.await()
            snapshotFlow { session.volume.floatValue to session.lastAudibleVolume.floatValue }
                .distinctUntilChanged()
                .collectLatest { [vol, lastAudible] ->
                    delay(250.milliseconds)
                    persistPlaybackVolume(vol, lastAudible)
                }
        }

        // Keep OS media-button resumption eligibility synchronized immediately on queue changes.
        scope.launch {
            restorationDone.await()
            snapshotFlow { keepPlayerQueue && session.hasQueue }
                .distinctUntilChanged()
                .collect { resumable -> onResumableStateChanged?.invoke(resumable) }
        }

        // Persist structural queue/shuffle/repeat changes atomically (debounced) without triggering
        // full SQLite rewrites on ephemeral stream-URL resolution (`updateEntryMedia`).
        scope.launch {
            restorationDone.await()
            snapshotFlow { session.queueStructureGeneration }
                .distinctUntilChanged()
                .collectLatest {
                    delay(350.milliseconds)
                    val structuralQueues = Snapshot.withoutReadObservation { session.queues }
                    persistStructuralQueues(structuralQueues)
                }
        }

        // Persist lightweight pointer/flag changes (track skips, radio toggle) without rewriting all queue entries.
        scope.launch {
            restorationDone.await()
            snapshotFlow { session.currentEntryId to session.radioEnabled }
                .distinctUntilChanged()
                .collectLatest { [entryId, radioEnabled] ->
                    if (!session.hasQueue) return@collectLatest
                    delay(200.milliseconds)
                    persistPlaybackPointer(entryId, radioEnabled)
                }
        }

        // Periodic position checkpoint while playing (every 5s) + immediate flush on pause / track change.
        scope.launch {
            restorationDone.await()
            launch {
                while (true) {
                    delay(5.seconds)
                    if (session.isPlaying && session.hasQueue) {
                        flushCurrentPosition()
                    }
                }
            }
            snapshotFlow { session.isPlaying to session.currentEntryId }
                .distinctUntilChanged()
                .collect { state ->
                    if (!state.first && session.hasQueue) {
                        flushCurrentPosition()
                    }
                }
        }
    }

    private suspend fun restoreInitialSettingsAndQueue() {
        runCatchingNonCancellation {
            val initialSettings = loadAppSettingsSnapshot(extensions.storage)
            applyInitialSettings(initialSettings)
            keepPlayerQueue = initialSettings.keepPlayerQueue
            session.keepPlayerQueue = initialSettings.keepPlayerQueue
            session.stopPlayerOnTaskRemoved = initialSettings.stopPlayerOnTaskRemoved
            session.autoSkipUnplayableTracks = initialSettings.autoSkipUnplayableTracks
            session.engine.setAudioFadeDurationMs(initialSettings.audioFadeSeconds * 1_000L)
            session.engine.setReplayGainConfig(
                ReplayGainConfig(
                    mode = initialSettings.replayGainMode,
                    preampDb = initialSettings.replayGainPreampDb,
                    fallbackPreampDb = initialSettings.replayGainFallbackPreampDb,
                    preventClipping = initialSettings.replayGainPreventClipping,
                ),
            )
            restorePersistedVolume()
            if (initialSettings.keepPlayerQueue) {
                val saved = extensions.database.playback.loadSnapshot()
                if (saved != null && !session.hasQueue) {
                    session.restorePersistedState(
                        queues = saved.queues,
                        currentEntryId = saved.currentEntryId,
                        positionMs = saved.positionMs,
                        durationMs = saved.durationMs,
                        radioEnabled = saved.radioEnabled,
                    )
                }
            }
            onResumableStateChanged?.invoke(keepPlayerQueue && session.hasQueue)
        }.logWarnOnFailure("EchoPlayback") { t -> "Failed to restore saved queue: ${t.message}" }
    }

    private suspend fun restorePersistedVolume() {
        runCatchingNonCancellation {
            val kv = extensions.storage.keyValue(PLAYBACK_STATE_NAMESPACE)
            val savedLastAudible = kv.getString(KEY_LAST_AUDIBLE_VOLUME)?.toFloatOrNull()
            val savedVolume = kv.getString(KEY_PLAYBACK_VOLUME)?.toFloatOrNull()
            if (savedLastAudible != null && savedLastAudible.isFinite() && savedLastAudible > 0f) {
                session.engine.lastAudibleVolume.floatValue = savedLastAudible.coerceIn(0.01f, MAX_PLAYBACK_VOLUME)
            }
            if (savedVolume != null && savedVolume.isFinite()) {
                session.setVolume(savedVolume.coerceIn(0f, MAX_PLAYBACK_VOLUME))
            }
        }.logWarnOnFailure("EchoPlayback") { t -> "Failed to restore saved volume: ${t.message}" }
    }

    private suspend fun persistPlaybackVolume(volume: Float, lastAudibleVolume: Float) {
        runCatchingNonCancellation {
            val kv = extensions.storage.keyValue(PLAYBACK_STATE_NAMESPACE)
            kv.putString(KEY_PLAYBACK_VOLUME, volume.coerceIn(0f, MAX_PLAYBACK_VOLUME).toString())
            if (lastAudibleVolume > 0f) {
                kv.putString(
                    KEY_LAST_AUDIBLE_VOLUME,
                    lastAudibleVolume.coerceIn(0.01f, MAX_PLAYBACK_VOLUME).toString(),
                )
            }
        }.logWarnOnFailure("EchoPlayback") { t -> "Failed to persist playback volume: ${t.message}" }
    }

    private suspend fun persistStructuralQueues(queues: List<PlayerQueue>) {
        persistPlaybackSnapshot(
            QueuePersistSignal(
                queues = queues,
                currentEntryId = session.currentEntryId,
                radioEnabled = session.radioEnabled,
            ),
        )
    }

    private suspend fun persistPlaybackSnapshot(signal: QueuePersistSignal) {
        if (!keepPlayerQueue) return
        runCatchingNonCancellation {
            if (signal.queues.isEmpty()) {
                extensions.database.playback.clearSnapshot()
                return@runCatchingNonCancellation
            }
            val timeline = session.activeTimeline?.second
            val posMs = timeline?.positionMs?.toLong()?.coerceAtLeast(0L) ?: 0L
            val durMs = timeline?.durationMs?.toLong()?.takeIf { it > 0L }
                ?: session.currentMedia?.durationMs
                ?: 0L
            extensions.database.playback.saveSnapshot(
                PersistedPlaybackSnapshot(
                    queues = signal.queues,
                    currentEntryId = signal.currentEntryId,
                    positionMs = posMs,
                    durationMs = durMs,
                    radioEnabled = signal.radioEnabled,
                ),
            )
        }.logWarnOnFailure("EchoPlayback") { t -> "Failed to persist queue: ${t.message}" }
    }

    private suspend fun persistPlaybackPointer(entryId: Int, radioEnabled: Boolean) {
        if (!keepPlayerQueue || !session.hasQueue) return
        val timeline = session.activeTimeline?.second
        val posMs = timeline?.positionMs?.toLong()?.coerceAtLeast(0L) ?: 0L
        val durMs = timeline?.durationMs?.toLong()?.takeIf { it > 0L }
            ?: session.currentMedia?.durationMs
            ?: 0L
        runCatchingNonCancellation {
            val updated = extensions.database.playback.savePlaybackPointer(
                currentEntryId = entryId,
                positionMs = posMs,
                durationMs = durMs,
                radioEnabled = radioEnabled,
            )
            if (!updated && session.hasQueue) {
                persistPlaybackSnapshot(
                    QueuePersistSignal(
                        queues = session.queues,
                        currentEntryId = entryId,
                        radioEnabled = radioEnabled,
                    ),
                )
            }
        }.logWarnOnFailure("EchoPlayback") { t -> "Failed to persist playback pointer: ${t.message}" }
    }

    internal suspend fun flushCurrentPosition() {
        if (!keepPlayerQueue) return
        val entryId = session.currentEntryId
        val media = session.currentMedia ?: return
        if (entryId < 0) return
        val timeline = session.activeTimeline?.second ?: return
        val posMs = timeline.positionMs.toLong().coerceAtLeast(0L)
        val durMs = timeline.durationMs.toLong().takeIf { it > 0L } ?: media.durationMs ?: 0L
        runCatchingNonCancellation {
            extensions.database.playback.savePosition(
                currentEntryId = entryId,
                positionMs = posMs,
                durationMs = durMs,
            )
        }.logWarnOnFailure("EchoPlayback") { t -> "Failed to persist position: ${t.message}" }
    }

    private fun launchQueuePagerObserver() {
        scope.launch {
            snapshotFlow {
                val activeQueue = session.queueFor(session.currentEntryId)
                val remaining = if (activeQueue != null) {
                    val idx = activeQueue.entryIds.indexOf(session.currentEntryId)
                    if (idx >= 0) activeQueue.entries.lastIndex - idx else Int.MAX_VALUE
                } else {
                    Int.MAX_VALUE
                }
                Triple(session.queues.map { it.id }, activeQueue?.id, remaining)
            }
                .distinctUntilChanged()
                .collect { [activeQueueIds, currentQueueId, remainingAfterCurrent] ->
                    val liveIds = activeQueueIds.toSet()
                    val staleIds = queuePagers.keys.filter { it !in liveIds }
                    for (staleId in staleIds) {
                        queuePagers.remove(staleId)?.loadJob?.cancel()
                    }
                    if (currentQueueId != null && remainingAfterCurrent <= QUEUE_PREFETCH_THRESHOLD) {
                        loadNextQueuePage(currentQueueId)
                    }
                }
        }
    }

    private fun launchFavouriteSyncObserver() {
        scope.launch {
            snapshotFlow {
                val media = session.currentMedia
                val ext = media?.extensionId?.let(extensions::get)
                FavouriteSyncKey(
                    mediaId = media?.id,
                    extensionId = media?.extensionId,
                    trackId = media?.sourceTrack?.id,
                    isStreamResolved = media?.isStreamResolved == true,
                    handle = ext?.handle,
                )
            }
                .distinctUntilChanged()
                .collect { key ->
                    val extId = key.extensionId
                    val mediaId = key.mediaId
                    val currentGen = extId?.let { extensionAccountGeneration[it] ?: 0L } ?: 0L
                    val needsAccountReload = currentGen > 0L &&
                        mediaId != null &&
                        key.isStreamResolved &&
                        syncedMediaGeneration[mediaId] != currentGen
                    syncCurrentTrackStatus(
                        key = key,
                        reloadTrack = needsAccountReload,
                        clearFavouriteOnFailure = needsAccountReload,
                    )
                }
        }
        scope.launch {
            extensions.feedSignals.collect(::handleAccountFeedSignal)
        }
    }

    private fun handleAccountFeedSignal(signal: ExtensionComponent.AccountFeedSignal) {
        when (signal) {
            is ExtensionComponent.AccountFeedSignal.Switching -> handleAccountSwitching(signal.extensionId)
            is ExtensionComponent.AccountFeedSignal.Invalidated -> {
                if (signal.scope == ExtensionEvent.FeedInvalidated.Scope.All) {
                    handleExtensionInvalidated(signal.extensionId)
                }
            }
        }
    }

    private fun handleAccountSwitching(extensionId: String) {
        switchingAccountExtensions += extensionId
        if (session.currentMedia?.extensionId == extensionId) {
            favouriteSyncJob?.cancel()
        }
    }

    private fun handleExtensionInvalidated(extensionId: String) {
        val wasAccountSwitch = switchingAccountExtensions.remove(extensionId)
        val nextGen = (extensionAccountGeneration[extensionId] ?: 0L) + 1L
        extensionAccountGeneration[extensionId] = nextGen
        val media = session.currentMedia
        val matchesCurrent = media != null && media.extensionId == extensionId
        if (wasAccountSwitch) {
            session.clearFavouritesForExtension(
                extensionId = extensionId,
                exceptMediaId = if (matchesCurrent) media.id else null,
            )
        }
        if (!matchesCurrent) return
        val handle = extensions.get(extensionId)?.handle
        if (handle == null) {
            if (wasAccountSwitch) {
                session.setFavouriteLocal(media.id, favourite = false)
            }
            return
        }
        syncCurrentTrackStatus(
            key = FavouriteSyncKey(
                mediaId = media.id,
                extensionId = media.extensionId,
                trackId = media.sourceTrack?.id,
                isStreamResolved = media.isStreamResolved,
                handle = handle,
            ),
            reloadTrack = true,
            clearFavouriteOnFailure = wasAccountSwitch,
        )
    }

    private fun syncCurrentTrackStatus(
        key: FavouriteSyncKey,
        reloadTrack: Boolean,
        clearFavouriteOnFailure: Boolean,
    ) {
        favouriteSyncJob?.cancel()
        val entryId = session.currentEntryId
        val media = session.currentMedia ?: return
        val track = media.sourceTrack ?: return
        val handle = key.handle ?: return
        val mediaId = key.mediaId ?: return
        val extId = key.extensionId
        val caps = handle.capabilities
        val hasLocalFileArtwork = media.artworkUri?.startsWith("file://", ignoreCase = true) == true
        val canCheckMissingArtwork = !reloadTrack && hasLocalFileArtwork && Capability.TrackLoad in caps
        val canReloadTrack = (reloadTrack || canCheckMissingArtwork) && Capability.TrackLoad in caps
        val canSyncLike = Capability.Like in caps && ItemAction.Like in track.actions
        if (!canReloadTrack && !canSyncLike) {
            if (clearFavouriteOnFailure || session.isFavouriteMedia(mediaId)) {
                session.setFavouriteLocal(mediaId, favourite = false)
            }
            return
        }
        // Wait for resolvePlayableMedia -> loadTrack on normal track selection so extensions
        // that populate liked state in Track.extras receive the loaded track in isLiked().
        // On account switch, invalidation, or local file artwork check, verify even when paused.
        if (!reloadTrack && !canCheckMissingArtwork && Capability.TrackLoad in caps && !key.isStreamResolved) return
        val targetGen = extId?.let { extensionAccountGeneration[it] ?: 0L } ?: 0L
        favouriteSyncJob = scope.launch {
            val shouldReload = reloadTrack || (
                canCheckMissingArtwork &&
                    withContext(extensions.dispatcher) { isLocalFileUriMissing(media.artworkUri) }
                )
            val targetTrack = if (shouldReload) {
                reloadTrackForEntry(entryId, mediaId, track, handle, targetGen)
            } else {
                if (!key.isStreamResolved && Capability.TrackLoad in caps) return@launch
                recordSyncedMediaGeneration(mediaId, targetGen)
                track
            }
            val canSyncTargetLike = Capability.Like in caps && ItemAction.Like in targetTrack.actions
            if (!canSyncTargetLike) {
                if (session.currentMedia?.id == mediaId) {
                    session.setFavouriteLocal(mediaId, favourite = false)
                }
                return@launch
            }
            val liked = runCatchingNonCancellation {
                withContext(extensions.dispatcher) { handle.isLiked(targetTrack) }
            }.getOrNull()
            if (session.currentMedia?.id != mediaId) return@launch
            if (liked != null) {
                session.setFavouriteLocal(mediaId, liked)
            } else if (clearFavouriteOnFailure) {
                session.setFavouriteLocal(mediaId, favourite = false)
            }
        }
    }

    private suspend fun reloadTrackForEntry(
        entryId: Int,
        mediaId: String,
        track: Track,
        handle: EchoExtensionHandle,
        targetGen: Long,
    ): Track {
        val reloaded = runCatchingNonCancellation {
            withContext(extensions.dispatcher) { handle.loadTrack(track) }
        }.getOrNull() ?: return track
        if (session.currentEntryId == entryId && session.currentMedia?.id == mediaId) {
            applyRefreshedTrackToEntry(entryId, reloaded)
        }
        val reloadedCoverUri = (reloaded.cover as? ImageSource.Uri)?.uri
        if (reloadedCoverUri?.startsWith("file://", ignoreCase = true) == true) {
            extensions.bumpLocalArtworkRevision()
        }
        recordSyncedMediaGeneration(mediaId, targetGen)
        return reloaded
    }

    private fun applyRefreshedTrackToEntry(entryId: Int, reloaded: Track) {
        val current = session.mediaFor(entryId) ?: return
        if (current.sourceTrack?.id != reloaded.id) return
        val updated = current.withUpdatedTrackMetadata(reloaded)
        if (updated != current) {
            session.updateEntryMedia(entryId, updated)
        }
    }
}

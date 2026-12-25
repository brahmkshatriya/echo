package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.FloatState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/** App/service-owned state. Screens attach to this session and never own native players. */
@Stable
class PlayerSession(
    dispatcher: CoroutineDispatcher,
    createSystemMediaSession: (PlayerSession) -> SystemMediaSession,
    createAudioOutputs: (CoroutineScope) -> AudioOutputs,
    playerCreationDispatcher: CoroutineDispatcher = dispatcher,
) : AutoCloseable {
    val scope =
        CoroutineScope(
            SupervisorJob() +
                    dispatcher +
                    CoroutineExceptionHandler { _, error -> reportError("Playback failed", error) }
        )
    val audioOutputs = createAudioOutputs(scope)
    private var nextEntryId = 0
    private var revision = 0L
    private var errorId = 0L
    private var closed = false
    private var attachedUiCount = 0
    private val snapshotWriteSignals = Channel<Unit>(Channel.CONFLATED)
    private var snapshotWriteObserver: ObserverHandle? = null
    private var sleepTimerJob: Job? = null

    var isPlaying by mutableStateOf(false)
        private set

    var sleepTimer by mutableStateOf<SleepTimerState>(SleepTimerState.Off)
        private set

    var sleepTimerRemainingMs by mutableLongStateOf(0L)
        private set

    val isSleepTimerActive: Boolean
        get() = sleepTimer !is SleepTimerState.Off

    var onSleepTimerCompleted: (() -> Unit)? = null

    var radioEnabled by mutableStateOf(false)
        private set

    var currentEntryId by mutableIntStateOf(-1)
        private set

    var selection by mutableStateOf(PlayerSelection(-1, SelectionReason.Manual, 0L))
        private set

    var queues by mutableStateOf(emptyList<PlayerQueue>())
        private set

    var queueGeneration by mutableIntStateOf(0)
        private set

    private val orderState = derivedStateOf { queues.flatMap { it.entries } }
    private val idsState = derivedStateOf { orderState.value.map { it.id } }
    private val entriesByIdState = derivedStateOf { orderState.value.associateBy { it.id } }
    private val pageByIdState = derivedStateOf {
        idsState.value.withIndex().associate { it.value to it.index }
    }
    private val queueByEntryState = derivedStateOf {
        buildMap { queues.forEach { queue -> queue.entries.forEach { put(it.id, queue) } } }
    }
    val playbackOrder: List<Int>
        get() = idsState.value

    val entries: List<QueueEntry>
        get() = orderState.value

    val hasQueue: Boolean
        get() = entries.isNotEmpty()

    fun entryIdAt(page: Int): Int = playbackOrder.getOrElse(page) { -1 }

    fun indexOfEntry(id: Int): Int = pageByIdState.value[id] ?: -1

    fun entry(id: Int): QueueEntry? = entriesByIdState.value[id]

    fun mediaFor(id: Int): PlayableMedia? = entry(id)?.media

    fun queueFor(id: Int): PlayerQueue? = queueByEntryState.value[id]

    fun sourceFor(id: Int): QueueSource? = entry(id)?.sourceOverride ?: queueFor(id)?.source

    val currentMedia: PlayableMedia?
        get() = mediaFor(currentEntryId)

    private val timelines = mutableMapOf<Int, PlayerTimelineState>()
    private val resumePositions = LinkedHashMap<String, Float>()
    private var queueResumePositions: Map<String, Float> = emptyMap()
    private var favourites by mutableStateOf(emptySet<String>())
    private var selectedQualities by mutableStateOf(emptyMap<String, String>())
    private var manualQualities by mutableStateOf(emptyMap<String, String>())
    private var autoManagedMediaIds by mutableStateOf(emptySet<String>())
    var autoQualityModeEnabled by mutableStateOf(false)
    var autoQualityStatusLabel by mutableStateOf<String?>(null)
    val pendingErrors: List<PlaybackError>
        field = mutableStateListOf<PlaybackError>()

    var mediaResolver: (suspend (PlayableMedia, MediaQuality?, Boolean) -> PlayableMedia)? = null
    var onAutoQualitySelected: ((entryId: Int) -> Unit)? = null
    var onFavouriteChanged: ((PlayableMedia, Boolean) -> Unit)? = null
    var onRadioRequest: ((PlayableMedia) -> Unit)? = null
    var onQueueLoadMoreRequest: ((queueId: String) -> Unit)? = null
    var onPlaybackResumption: (suspend (forPlayback: Boolean) -> PlaybackResumptionSnapshot?)? = null
    private val _seekEvents = MutableSharedFlow<Pair<Int, Long>>(extraBufferCapacity = 16)
    internal val seekEvents: SharedFlow<Pair<Int, Long>> = _seekEvents.asSharedFlow()

    internal fun notifySeekApplied(entryId: Int, positionMs: Long) {
        _seekEvents.tryEmit(entryId to positionMs.coerceAtLeast(0L))
    }
    var keepPlayerQueue: Boolean = true
    var stopPlayerOnTaskRemoved: Boolean = false
    var hasActivatedPlayback by mutableStateOf(false)
        private set

    var pendingExpandPlayer by mutableStateOf(false)
        private set

    var expandPlayerRequests by mutableLongStateOf(0L)
        private set

    fun requestExpandPlayer() {
        pendingExpandPlayer = true
        expandPlayerRequests++
    }

    fun consumeExpandPlayerRequest(): Boolean {
        if (!pendingExpandPlayer) return false
        pendingExpandPlayer = false
        return true
    }

    val engine = PlaybackEngine(this, scope, playerCreationDispatcher)
    val systemMedia = createSystemMediaSession(this)
    val activeDeck: PlayerDeck?
        get() = engine.activeDeck

    val activePlayerEngine: PlayerEngine?
        get() = engine.activeEngine

    val activeAudioInfo: PlayerAudioStreamInfo?
        get() = engine.activeAudioInfo

    fun audioInfoFor(entryId: Int): PlayerAudioStreamInfo? =
        if (entryId == currentEntryId) engine.activeAudioInfo else null

    val isLoading: Boolean
        get() = engine.loading.value

    val volume: FloatState
        get() = engine.volume

    val lastAudibleVolume: FloatState
        get() = engine.lastAudibleVolume

    val activeTimeline: Pair<Int, PlayerTimelineState>?
        get() = currentMedia?.let { currentEntryId to timelineFor(currentEntryId) }

    init {
        syncHeadlessSnapshotObserver()
        scope.launch {
            // Headless background playback (e.g. cold media-button/SystemUI resumption before any
            // Activity mounts Compose) still relies on snapshotFlow observers for system media and
            // persistence updates, so coalesce and flush global snapshot notifications only while
            // no Compose UI is attached.
            while (snapshotWriteSignals.receiveCatching().isSuccess) {
                yield()
                if (attachedUiCount == 0 && !closed) {
                    Snapshot.sendApplyNotifications()
                }
            }
        }
        scope.launch {
            audioOutputs.errors.collect { reportError("Could not change audio output", it) }
        }
        scope.launch {
            snapshotFlow { buildSystemMediaState() }
                .collect(systemMedia::update)
        }
    }

    internal fun attachUi() {
        if (closed) return
        attachedUiCount++
        syncHeadlessSnapshotObserver()
    }

    internal fun detachUi() {
        if (attachedUiCount > 0) attachedUiCount--
        syncHeadlessSnapshotObserver()
    }

    private fun syncHeadlessSnapshotObserver() {
        if (closed || attachedUiCount > 0) {
            snapshotWriteObserver?.dispose()
            snapshotWriteObserver = null
        } else if (snapshotWriteObserver == null) {
            snapshotWriteObserver = Snapshot.registerGlobalWriteObserver {
                snapshotWriteSignals.trySend(Unit)
            }
        }
    }

    fun setSleepTimerDuration(durationMs: Long) {
        if (closed) return
        if (durationMs <= 0L) {
            cancelSleepTimer()
            return
        }
        sleepTimerJob?.cancel()
        val endEpochMs = Clock.System.now().toEpochMilliseconds() + durationMs
        val startMark = TimeSource.Monotonic.markNow()
        sleepTimer = SleepTimerState.Countdown(totalMs = durationMs, endEpochMs = endEpochMs)
        sleepTimerRemainingMs = durationMs
        sleepTimerJob = scope.launch {
            while (isActive) {
                val elapsedMs = startMark.elapsedNow().inWholeMilliseconds
                val remainingMs = (durationMs - elapsedMs).coerceAtLeast(0L)
                sleepTimerRemainingMs = remainingMs
                if (remainingMs == 0L) {
                    sleepTimer = SleepTimerState.Off
                    sleepTimerJob = null
                    pause()
                    onSleepTimerCompleted?.invoke()
                    return@launch
                }
                val stepMs = minOf(remainingMs, 1_000L)
                delay(stepMs.milliseconds)
            }
        }
    }

    fun setSleepTimerEndOfTrack() {
        if (closed || !hasQueue || currentEntryId < 0) {
            cancelSleepTimer()
            return
        }
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerRemainingMs = 0L
        sleepTimer = SleepTimerState.EndOfTrack(currentEntryId)
        engine.sleepTimerChanged()
    }

    fun cancelSleepTimer() {
        val wasEndOfTrack = sleepTimer is SleepTimerState.EndOfTrack
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimer = SleepTimerState.Off
        sleepTimerRemainingMs = 0L
        if (wasEndOfTrack && !closed) {
            engine.sleepTimerChanged()
        }
    }

    internal fun consumeEndOfTrackSleepTimer(endedEntryId: Int): Boolean {
        if (sleepTimer !is SleepTimerState.EndOfTrack) return false
        if (endedEntryId != currentEntryId && (sleepTimer as SleepTimerState.EndOfTrack).entryId != endedEntryId) {
            return false
        }
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimer = SleepTimerState.Off
        sleepTimerRemainingMs = 0L
        pause()
        onSleepTimerCompleted?.invoke()
        return true
    }

    internal fun buildSystemMediaState(): SystemMediaState {
        val timeline = activeTimeline?.second
        return SystemMediaState(
            media = currentMedia,
            playing = isPlaying,
            loading = engine.loading.value,
            positionMs = timeline?.reportedPositionMs?.toLong() ?: 0L,
            durationMs = timeline?.durationMs?.toLong() ?: 0L,
            canGoNext = nextEntryId() != null,
            canGoPrevious = currentMedia != null,
            speed = timeline?.playbackSpeed ?: 1.0,
            volume = volume.floatValue,
            shuffle = shuffleEnabled,
            repeatMode = repeatMode,
            entryId = currentEntryId.takeIf { currentMedia != null },
            queue = entries,
            favourite = isFavourite(currentEntryId),
            idle = !hasActivatedPlayback,
        )
    }

    fun markPlaybackIdle() {
        hasActivatedPlayback = false
    }

    fun timelineFor(id: Int): PlayerTimelineState {
        val media = requireNotNull(mediaFor(id)) { "Queue entry $id no longer exists" }
        return timelines.getOrPut(id) {
            // Initialize directly: observers can request this inside a read-only snapshot.
            // A duplicate entry must not inherit a sibling's in-progress playback.
            PlayerTimelineState(
                durationMs = media.durationMs?.toFloat() ?: 0f,
                initialPositionMs = queueResumePositions[media.id] ?: 0f,
            )
        }
    }

    fun timelineForOrNull(id: Int): PlayerTimelineState? =
        if (mediaFor(id) != null) timelineFor(id) else null

    fun saveResumePosition(mediaId: String, positionMs: Float) {
        if (!positionMs.isFinite()) return
        resumePositions.remove(mediaId)
        resumePositions[mediaId] = positionMs.coerceAtLeast(0f)
        while (resumePositions.size > MAX_RESUME_POSITIONS) resumePositions.remove(
            resumePositions.keys.first()
        )
    }

    fun snapshotResumePositions(): Map<String, Float> = resumePositions.toMap()

    /**
     * Restores a previously persisted playback queue and position into a fresh, empty session.
     * Returns `false` if the session is already closed or already has an active queue.
     */
    fun restorePersistedState(
        queues: List<PlayerQueue>,
        currentEntryId: Int,
        positionMs: Long,
        durationMs: Long,
        radioEnabled: Boolean,
        resumePositions: Map<String, Float> = emptyMap(),
    ): Boolean {
        if (closed || hasQueue || queues.isEmpty()) return false
        val nonEmpty = queues.filter { it.entries.isNotEmpty() }
        if (nonEmpty.isEmpty()) return false
        val allEntries = nonEmpty.flatMap { it.entries }
        val maxId = allEntries.maxOfOrNull { it.id } ?: -1
        if (maxId >= nextEntryId) {
            nextEntryId = maxId + 1
        }
        this.resumePositions.clear()
        resumePositions.forEach { (key, value) ->
            if (value.isFinite() && value >= 0f) {
                this.resumePositions[key] = value
            }
        }
        queueResumePositions = this.resumePositions.toMap()
        timelines.clear()
        val resolvedCurrent = if (allEntries.any { it.id == currentEntryId }) {
            currentEntryId
        } else {
            allEntries.first().id
        }
        val currentMediaItem = allEntries.first { it.id == resolvedCurrent }.media
        val resolvedDuration = durationMs.takeIf { it > 0L } ?: currentMediaItem.durationMs ?: 0L
        val clampedPos = positionMs.coerceAtLeast(0L).toFloat()
        timelines[resolvedCurrent] = PlayerTimelineState(
            durationMs = resolvedDuration.toFloat(),
            initialPositionMs = clampedPos,
        )
        Snapshot.withMutableSnapshot {
            isPlaying = false
            hasActivatedPlayback = false
            this.radioEnabled = radioEnabled
            this.queues = nonEmpty
            this.currentEntryId = resolvedCurrent
            queueGeneration++
            selection = PlayerSelection(resolvedCurrent, SelectionReason.Manual, ++revision)
        }
        return true
    }

    private fun clearTimelines() {
        val media = currentMedia
        val timeline = timelines[currentEntryId]
        // The engine saved acknowledged positions before releasing its decks.
        // Preserve only an outstanding seek here, which has no backend sample yet.
        if (media != null && timeline?.isAwaitingSeek == true)
            saveResumePosition(media.id, timeline.positionMs)
        timelines.clear()
    }

    fun isFavourite(id: Int): Boolean = mediaFor(id)?.id in favourites

    fun setFavourite(id: Int, favourite: Boolean) {
        val media = mediaFor(id) ?: return
        favourites = if (favourite) favourites + media.id else favourites - media.id
        onFavouriteChanged?.invoke(media, favourite)
    }

    internal fun isFavouriteMedia(mediaId: String): Boolean = mediaId in favourites

    internal fun setFavouriteLocal(mediaId: String, favourite: Boolean) {
        favourites = if (favourite) favourites + mediaId else favourites - mediaId
    }

    internal fun clearFavouritesForExtension(
        extensionId: String,
        exceptMediaId: String? = null,
    ) {
        val prefix = "$extensionId:"
        val remaining = favourites.filterTo(LinkedHashSet()) { id ->
            !id.startsWith(prefix) || id == exceptMediaId
        }
        if (remaining.size != favourites.size) {
            favourites = remaining
        }
    }

    fun updateEntryMedia(entryId: Int, updated: PlayableMedia) {
        queues = queues.map { queue ->
            if (queue.entries.none { it.id == entryId }) {
                queue
            } else {
                queue.copy(
                    entries = queue.entries.map { item ->
                        if (item.id == entryId) item.copy(media = updated) else item
                    },
                )
            }
        }
        timelines[entryId]?.setMetadataDuration(updated.durationMs)
    }

    suspend fun resolveEntryMedia(
        entryId: Int,
        requestedQuality: MediaQuality? = null,
        forceRefresh: Boolean = false,
    ): Pair<PlayableMedia, MediaQuality> {
        val current = entry(entryId) ?: error("Queue entry $entryId no longer exists")
        val targetQuality = requestedQuality ?: qualityFor(entryId)
        val resolver = mediaResolver
        if (
            resolver == null ||
            (!forceRefresh && current.media.isStreamResolved && (targetQuality == null || targetQuality.isResolved))
        ) {
            return current.media to requireNotNull(targetQuality)
        }
        val effectiveRequest = when {
            requestedQuality == null -> null
            current.media.isStreamResolved -> requestedQuality
            isQualityManuallyPinned(current.media.id) -> requestedQuality
            else -> null
        }
        val updated = resolver(current.media, effectiveRequest, forceRefresh)
        updateEntryMedia(entryId, updated)
        val chosen = effectiveRequest?.let { req ->
            updated.availableQualities.firstOrNull { it.id == req.id && it.isResolved }
                ?: req.streamableId?.let { sId ->
                    updated.availableQualities.firstOrNull { it.streamableId == sId && it.isResolved }
                }
        } ?: updated.availableQualities.firstOrNull { it.isResolved }
            ?: updated.availableQualities.first()
        if (chosen.id != "original") {
            selectedQualities = selectedQualities + (updated.id to chosen.id)
        }
        return updated to chosen
    }

    fun enqueueNext(
        media: PlayableMedia,
        source: QueueSource = QueueSource.ManualQueue(title = "Up Next"),
    ) = enqueueNext(listOf(media), source)

    fun enqueueNext(
        items: List<PlayableMedia>,
        source: QueueSource = QueueSource.ManualQueue(title = "Up Next"),
    ) {
        if (closed || items.isEmpty()) return
        if (!hasQueue) {
            val initialSource = if (source is QueueSource.ManualQueue) {
                QueueSource.ManualQueue(title = "Queue")
            } else {
                source
            }
            replaceQueue(
                listOf(QueueSeed("queue-$nextEntryId", initialSource.title, items, source = initialSource)),
                startPlaying = true,
            )
            return
        }
        val currentQueue = queueFor(currentEntryId) ?: queues.first()
        val insertIndex = (currentQueue.entries.indexOfFirst { it.id == currentEntryId } + 1)
            .coerceIn(0, currentQueue.entries.size)
        val newEntries = items.map { QueueEntry(nextEntryId++, it, sourceOverride = source) }
        val newIds = newEntries.map { it.id }
        val updatedEntries = currentQueue.entries.toMutableList().apply { addAll(insertIndex, newEntries) }
        queues = queues.map {
            if (it.id == currentQueue.id) it.copy(
                entries = updatedEntries,
                unshuffledOrder = if (it.shuffleEnabled) it.unshuffledOrder + newIds else updatedEntries.map { e -> e.id },
            ) else it
        }
        engine.queueChanged()
    }

    fun addToQueue(
        media: PlayableMedia,
        source: QueueSource = QueueSource.ManualQueue(title = "Queue"),
    ) = addToQueue(listOf(media), source)

    fun addToQueue(
        items: List<PlayableMedia>,
        source: QueueSource = QueueSource.ManualQueue(title = "Queue"),
    ) {
        if (closed || items.isEmpty()) return
        if (!hasQueue) {
            replaceQueue(
                listOf(QueueSeed("queue-$nextEntryId", source.title, items, source = source)),
                startPlaying = true,
            )
            return
        }
        val targetQueue = queues.last()
        val newEntries = items.map { QueueEntry(nextEntryId++, it, sourceOverride = source) }
        val newIds = newEntries.map { it.id }
        val updatedEntries = targetQueue.entries + newEntries
        queues = queues.map {
            if (it.id == targetQueue.id) it.copy(
                entries = updatedEntries,
                unshuffledOrder = if (it.shuffleEnabled) it.unshuffledOrder + newIds else updatedEntries.map { e -> e.id },
            ) else it
        }
        engine.queueChanged()
    }

    fun appendToQueueGroup(queueId: String, items: List<PlayableMedia>) {
        if (closed || items.isEmpty()) return
        val targetQueue = queues.firstOrNull { it.id == queueId } ?: return
        val newEntries = items.map { QueueEntry(nextEntryId++, it) }
        val newIds = newEntries.map { it.id }
        val appendedEntries = if (targetQueue.shuffleEnabled) {
            targetQueue.entries + newEntries.shuffled()
        } else {
            targetQueue.entries + newEntries
        }
        queues = queues.map {
            if (it.id == queueId) {
                it.copy(
                    entries = appendedEntries,
                    unshuffledOrder = it.unshuffledOrder + newIds,
                )
            } else {
                it
            }
        }
        engine.queueChanged()
    }

    fun requestQueueLoadMore(queueId: String) {
        if (!closed) onQueueLoadMoreRequest?.invoke(queueId)
    }

    fun replaceQueue(
        seeds: List<QueueSeed>,
        startPlaying: Boolean = false,
        startIndex: Int = 0,
        shuffle: Boolean = false,
    ) {
        if (closed) return
        engine.clear()
        clearTimelines()
        queueResumePositions = resumePositions.toMap()
        val builtQueues =
            seeds
                .map { seed ->
                    PlayerQueue(
                        id = seed.id,
                        title = seed.title,
                        entries = seed.items.map { QueueEntry(nextEntryId++, it) },
                        source = seed.source,
                    )
                }
                .filter { it.entries.isNotEmpty() }
        val flatEntries = builtQueues.flatMap { it.entries }
        val chosenEntryId =
            if (flatEntries.isEmpty()) -1
            else flatEntries[startIndex.coerceIn(0, flatEntries.lastIndex)].id
        val finalQueues =
            if (shuffle && chosenEntryId >= 0) {
                builtQueues.map { queue ->
                    if (queue.entries.any { it.id == chosenEntryId }) {
                        shuffleQueueKeepingCurrent(queue, chosenEntryId)
                    } else {
                        queue
                    }
                }
            } else {
                builtQueues
            }
        val willPlay = startPlaying && chosenEntryId >= 0
        Snapshot.withMutableSnapshot {
            pendingExpandPlayer = false
            queues = finalQueues
            currentEntryId = chosenEntryId
            queueGeneration++
            selection = PlayerSelection(chosenEntryId, SelectionReason.Manual, ++revision)
            if (willPlay) {
                hasActivatedPlayback = true
                isPlaying = true
            } else {
                isPlaying = false
            }
        }
        if (willPlay) {
            startPlaybackForCurrentEntry()
        }
    }

    fun clearQueue() {
        cancelSleepTimer()
        if (!hasQueue) {
            pendingExpandPlayer = false
            return
        }
        engine.setPlaying(false)
        engine.clear()
        clearTimelines()
        queueResumePositions = emptyMap()
        Snapshot.withMutableSnapshot {
            pendingExpandPlayer = false
            isPlaying = false
            hasActivatedPlayback = false
            queues = emptyList()
            currentEntryId = -1
            queueGeneration++
            selection = PlayerSelection(-1, SelectionReason.Manual, ++revision)
        }
    }

    fun removeQueueGroup(queueId: String) {
        val group = queues.firstOrNull { it.id == queueId } ?: return
        if (queues.size == 1) {
            clearQueue()
            return
        }
        val removedIds = group.entryIds.toSet()
        val replacement =
            if (currentEntryId in removedIds)
                playbackOrder.dropWhile { it != currentEntryId }
                    .firstOrNull { it !in removedIds }
                    ?: playbackOrder.firstOrNull { it !in removedIds }
            else null

        engine.savePositions()
        val updatedQueues = queues.filterNot { it.id == queueId }
        removedIds.forEach(timelines::remove)
        Snapshot.withMutableSnapshot {
            queues = updatedQueues
            if (replacement != null) {
                currentEntryId = replacement
                selection = PlayerSelection(replacement, SelectionReason.Manual, ++revision)
            }
        }
        if (replacement != null) engine.select(replacement)
        engine.queueChanged()
    }

    fun selectEntry(id: Int, automatic: Boolean = false) {
        if (entry(id) == null || closed) return
        if (currentEntryId == id && !engine.failed) return
        Snapshot.withMutableSnapshot {
            currentEntryId = id
            selection =
                PlayerSelection(
                    id,
                    if (automatic) SelectionReason.Automatic else SelectionReason.Manual,
                    ++revision,
                )
            if (!automatic && sleepTimer is SleepTimerState.EndOfTrack) {
                sleepTimer = SleepTimerState.EndOfTrack(id)
            }
        }
        if (!automatic) engine.select(id)
    }

    fun play() {
        if (closed || !hasQueue) return
        Snapshot.withMutableSnapshot {
            hasActivatedPlayback = true
            isPlaying = true
        }
        startPlaybackForCurrentEntry()
    }

    private fun startPlaybackForCurrentEntry() {
        try {
            systemMedia.activate()
        } catch (error: Exception) {
            reportError("Could not activate system playback controls", error)
        }
        engine.select(currentEntryId)
        engine.setPlaying(true)
    }

    fun pause() {
        isPlaying = false
        engine.setPlaying(false)
    }

    fun updateRadioEnabled(enabled: Boolean) {
        radioEnabled = enabled
    }

    fun togglePlayPause() {
        if (isPlaying) pause() else play()
    }

    fun next() {
        nextEntryId()?.let { selectEntry(it) }
    }

    fun previous() {
        val target = previousTarget() ?: currentEntryId.takeIf { currentMedia != null } ?: return
        if (target == currentEntryId) seekTo(0f) else selectEntry(target)
    }

    fun previousTarget(id: Int = currentEntryId, allowRestart: Boolean = true): Int? =
        if (
            allowRestart &&
            id == currentEntryId &&
            (activeTimeline?.second?.positionMs ?: 0f) > 3_000f &&
            !engine.isCrossfading
        )
            id
        else previousEntryId(id)

    fun seekTo(positionMs: Float, entryId: Int = currentEntryId) =
        engine.seekTo(entryId, positionMs)

    fun previewSeek(entryId: Int, positionMs: Float) {
        if (entry(entryId) != null) timelineFor(entryId).previewSeek(positionMs)
    }

    fun commitSeek(entryId: Int) {
        if (entry(entryId) == null) return
        val timeline = timelineFor(entryId)
        engine.seekTo(entryId, timeline.positionMs)
        timeline.finishScrub()
    }

    fun cancelScrub(entryId: Int) {
        if (entry(entryId) != null) timelineFor(entryId).cancelScrub()
    }

    fun setVolume(volume: Float) = engine.setVolume(volume)

    fun qualityFor(entryId: Int): MediaQuality? {
        val media = mediaFor(entryId) ?: return null
        val chosenId = manualQualities[media.id] ?: selectedQualities[media.id]
        return media.availableQualities.firstOrNull { it.id == chosenId }
            ?: media.availableQualities.first()
    }

    fun isAutoQualityActiveFor(entryId: Int): Boolean {
        val media = mediaFor(entryId) ?: return false
        if (media.availableQualities.size <= 1) return false
        if (media.id in manualQualities) return false
        return autoQualityModeEnabled || media.id in autoManagedMediaIds
    }

    fun isQualityManuallyPinned(mediaId: String): Boolean = mediaId in manualQualities

    fun selectQuality(entryId: Int, qualityId: String) {
        if (closed) return
        val media = mediaFor(entryId) ?: return
        if (media.availableQualities.none { it.id == qualityId }) return
        val alreadyOnQuality = qualityFor(entryId)?.id == qualityId
        autoManagedMediaIds = autoManagedMediaIds - media.id
        manualQualities = manualQualities + (media.id to qualityId)
        if (alreadyOnQuality) return
        // Capture the old source's position before changing which source the engine should load.
        engine.savePositions()
        selectedQualities = selectedQualities + (media.id to qualityId)
        engine.qualityChanged(media.id)
    }

    fun selectAutoQuality(entryId: Int) {
        if (closed) return
        val media = mediaFor(entryId) ?: return
        manualQualities = manualQualities - media.id
        autoManagedMediaIds = autoManagedMediaIds + media.id
        onAutoQualitySelected?.invoke(entryId)
    }

    fun applyAdaptiveQuality(entryId: Int, qualityId: String) {
        if (closed) return
        val media = mediaFor(entryId) ?: return
        if (media.id in manualQualities) return
        if (media.availableQualities.none { it.id == qualityId }) return
        if (qualityFor(entryId)?.id == qualityId) return
        engine.savePositions()
        selectedQualities = selectedQualities + (media.id to qualityId)
        engine.qualityChanged(media.id)
    }

    fun selectAudioOutput(id: String?) {
        if (closed) return
        try {
            audioOutputs.select(id)
        } catch (error: Exception) {
            reportError("Could not change audio output", error)
        }
    }

    val shuffleEnabled: Boolean
        get() = queueFor(currentEntryId)?.shuffleEnabled == true

    var repeatMode: RepeatMode
        get() = queueFor(currentEntryId)?.repeatMode ?: RepeatMode.Off
        set(value) {
            updateQueue(currentEntryId) { it.copy(repeatMode = value) }
            engine.queueChanged()
        }

    private fun updateQueue(id: Int, transform: (PlayerQueue) -> PlayerQueue) {
        val queueId = queueFor(id)?.id ?: return
        queues = queues.map { if (it.id == queueId) transform(it) else it }
    }

    private fun shuffleQueueKeepingCurrent(queue: PlayerQueue, currentId: Int): PlayerQueue {
        val byId = queue.entries.associateBy { it.id }
        val remaining = queue.entryIds.filterNot { it == currentId }
        val shuffled = remaining.shuffled()
        val order =
            listOf(currentId) +
                if (remaining.size > 1 && shuffled == remaining) shuffled.reversed()
                else shuffled
        return queue.copy(entries = order.mapNotNull(byId::get), shuffleEnabled = true)
    }

    fun setShuffle(enabled: Boolean, currentEntryId: Int = this.currentEntryId) {
        updateQueue(currentEntryId) { queue ->
            if (queue.shuffleEnabled == enabled) queue
            else if (enabled) shuffleQueueKeepingCurrent(queue, currentEntryId)
            else {
                val byId = queue.entries.associateBy { it.id }
                queue.copy(entries = queue.unshuffledOrder.mapNotNull(byId::get), shuffleEnabled = false)
            }
        }
        engine.queueChanged()
    }

    fun moveQueueEntry(fromEntryId: Int, toIndex: Int) {
        val target = entryIdAt(toIndex)
        val from = queueFor(fromEntryId) ?: return
        if (queueFor(target)?.id != from.id) return
        updateQueue(fromEntryId) { queue ->
            val order = queue.entries.toMutableList()
            val index = order.indexOfFirst { it.id == fromEntryId }
            val to = order.indexOfFirst { it.id == target }
            if (index < 0 || to < 0 || index == to) queue
            else {
                order.add(to, order.removeAt(index))
                queue.copy(
                    entries = order,
                    unshuffledOrder =
                        if (queue.shuffleEnabled) queue.unshuffledOrder else order.map { it.id },
                )
            }
        }
        engine.queueChanged()
    }

    fun selectRadioNext(id: Int) {
        updateQueue(id) { queue ->
            val index = queue.entries.indexOfFirst { it.id == id }
            if (index < 0 || queue.entries.size <= 2) return@updateQueue queue
            val next =
                if (index == queue.entries.lastIndex) {
                    if (queue.repeatMode == RepeatMode.Off) return@updateQueue queue else 0
                } else index + 1
            val candidate = (next + 1) % queue.entries.size
            if (candidate == index) queue
            else {
                val order = queue.entries.toMutableList()
                val old = order[next]
                order[next] = order[candidate]
                order[candidate] = old
                queue.copy(
                    entries = order,
                    unshuffledOrder =
                        if (queue.shuffleEnabled) queue.unshuffledOrder else order.map { it.id },
                )
            }
        }
    }

    fun nextEntryId(id: Int = currentEntryId): Int? {
        val queue = queueFor(id) ?: return null
        val index = queue.entryIds.indexOf(id)
        if (index < queue.entries.lastIndex) return queue.entryIds[index + 1]
        if (queue.repeatMode != RepeatMode.Off) return queue.entryIds.firstOrNull()
        return queues.getOrNull(queues.indexOf(queue) + 1)?.entryIds?.firstOrNull()
    }

    fun previousEntryId(id: Int = currentEntryId): Int? {
        val queue = queueFor(id) ?: return null
        val index = queue.entryIds.indexOf(id)
        if (index > 0) return queue.entryIds[index - 1]
        if (queue.repeatMode != RepeatMode.Off) return queue.entryIds.lastOrNull()
        return queues.getOrNull(queues.indexOf(queue) - 1)?.entryIds?.lastOrNull()
    }

    fun reportError(
        title: String,
        error: Throwable,
        entryId: Int? = currentEntryId,
        extensionId: String? = entryId?.let(::mediaFor)?.extensionId,
        header: String = "Playback Error",
        onRetry: (() -> Unit)? = null,
    ) {
        val media = entryId?.let(::mediaFor)
        val echoException = extractEchoException(error)
        val rawMessage = echoException?.message?.takeIf { it.isNotBlank() }
            ?: error.message?.takeIf { it.isNotBlank() }
        val summary = rawMessage ?: title
        val displayTitle = if (
            media != null &&
            echoException == null &&
            !summary.contains(media.title, ignoreCase = true)
        ) {
            "${media.title}: $summary"
        } else {
            summary
        }
        pendingErrors +=
            PlaybackError(
                id = ++errorId,
                title = displayTitle,
                details = buildString {
                    appendLine(title)
                    media?.let { appendLine("Media: ${it.title}\nID: ${it.id}\nSource: ${it.uri}") }
                    if (!extensionId.isNullOrBlank()) appendLine("Extension: $extensionId")
                    appendLine()
                    append(error.stackTraceToString())
                },
                header = header,
                subtitle = media?.title?.takeIf { it.isNotBlank() },
                extensionId = extensionId,
                echoError = echoException?.error,
                rawMessage = rawMessage,
                error = error,
                onRetry = onRetry,
            )
    }

    private fun extractEchoException(error: Throwable): EchoException? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < MAX_ERROR_CAUSE_DEPTH) {
            if (current is EchoException) return current
            current = current.cause
            depth++
        }
        return null
    }

    fun dismissError(id: Long) {
        pendingErrors.removeAll { it.id == id }
    }

    override fun close() {
        if (closed) return
        closed = true
        closeAll(
            {
                sleepTimerJob?.cancel()
                sleepTimerJob = null
                sleepTimer = SleepTimerState.Off
                sleepTimerRemainingMs = 0L
            },
            {
                snapshotWriteObserver?.dispose()
                snapshotWriteObserver = null
            },
            { snapshotWriteSignals.close() },
            engine::close,
            audioOutputs::close,
            systemMedia::close,
            {
                timelines.clear()
                resumePositions.clear()
                queueResumePositions = emptyMap()
            },
            { scope.cancel() },
        )
    }

    private companion object {
        const val MAX_RESUME_POSITIONS = 128
        const val MAX_ERROR_CAUSE_DEPTH = 16
    }
}

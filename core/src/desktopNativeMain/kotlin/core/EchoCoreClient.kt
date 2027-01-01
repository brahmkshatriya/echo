@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.app.extensions.AvailableExtension
import dev.brahmkshatriya.echo.app.extensions.EchoWebViewProfileDeleter
import dev.brahmkshatriya.echo.app.extensions.ExtensionBackupImportResult
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionLinkPolicy
import dev.brahmkshatriya.echo.app.extensions.RemoteExtensionHostDelegate
import dev.brahmkshatriya.echo.app.extensions.RemotePlaybackBridgeDelegate
import dev.brahmkshatriya.echo.app.extensions.UnifiedBackupImportResult
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.QueueSeed
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.playback.RemotePlayerSessionDelegate
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.playback.VideoScale
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.StreamQualityPreference
import dev.brahmkshatriya.echo.app.storage.encodeQueueSourceJson
import dev.brahmkshatriya.echo.dsl.EchoCliSession
import dev.brahmkshatriya.echo.dsl.NonInteractiveEchoCliSession
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoResolvedExtensionCandidate
import dev.brahmkshatriya.echo.host.EchoResolvedSource
import dev.brahmkshatriya.echo.host.EchoResolvedStore
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.CliCommandInput
import dev.brahmkshatriya.echo.models.CliCommandResult
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.webview.WebViewProfile
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readLine
import io.ktor.utils.io.writeStringUtf8
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val CORE_BOOT_POLL_MS = 50L
private const val CORE_BOOT_TIMEOUT_MS = 10_000L

data class EchoCoreConnection(
    val client: EchoCoreClient,
    val initialState: CoreResponse.AttachedState,
)

/**
 * Persistent loopback TCP client connecting a GUI window or CLI/TUI process to the
 * headless `echo-core` daemon, implementing [RemotePlayerSessionDelegate],
 * [RemotePlaybackBridgeDelegate], and [RemoteExtensionHostDelegate].
 */
class EchoCoreClient private constructor(
    private val selector: SelectorManager,
    private val socket: Socket,
    private val input: ByteReadChannel,
    private val output: ByteWriteChannel,
) : RemotePlayerSessionDelegate,
    RemotePlaybackBridgeDelegate,
    RemoteExtensionHostDelegate,
    AutoCloseable {

    private enum class ClientConflatedEventSlot {
        PlaybackSnapshot,
        ExtensionsSnapshot,
        TimelineSample,
        BeatSample,
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val outbound = Channel<String>(capacity = Channel.UNLIMITED)
    private val nextRequestId = AtomicLong(1L)
    private val closed = AtomicBoolean(false)
    private val pendingLock = Mutex()
    private val pending = linkedMapOf<Long, CompletableDeferred<CoreWireMessage.Response>>()

    private val reliableEvents = Channel<CoreEvent>(capacity = Channel.UNLIMITED)
    private val conflatedEventSlots = Array(ClientConflatedEventSlot.entries.size) {
        AtomicReference<CoreEvent?>(null)
    }
    private val eventPumpWake = Channel<Unit>(capacity = Channel.CONFLATED)

    private val _events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 128)
    val events: SharedFlow<CoreEvent> = _events.asSharedFlow()

    init {
        startIoLoops()
    }

    private fun startIoLoops() {
        scope.launch {
            try {
                for (line in outbound) {
                    output.writeStringUtf8("$line\n")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            } finally {
                closeInternal()
            }
        }
        scope.launch {
            pumpIncomingEvents()
        }
        scope.launch {
            try {
                while (!closed.load()) {
                    val line = input.readLine() ?: break
                    if (line.isBlank()) continue
                    val msg = try {
                        CoreProtocolJson.decodeFromString(CoreWireMessage.serializer(), line)
                    } catch (t: Throwable) {
                        echoPlatformLog(
                            EchoLogLevel.Warn,
                            "EchoCoreClient",
                            "Closing Echo Core connection after malformed JSON frame: ${t.message ?: t::class.simpleName}",
                            t,
                        )
                        break
                    }
                    handleIncomingMessage(msg)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            } finally {
                closeInternal()
            }
        }
    }

    private suspend fun pumpIncomingEvents() {
        for (signal in eventPumpWake) {
            signal.let { }
            drainIncomingEvents()
            if (closed.load()) break
        }
    }

    private suspend fun drainIncomingEvents() {
        while (!closed.load()) {
            var emittedAny = false
            while (!closed.load()) {
                if (!awaitEventSubscriber()) return
                val event = reliableEvents.tryReceive().getOrNull() ?: break
                _events.emit(event)
                emittedAny = true
            }
            for (slot in conflatedEventSlots) {
                if (closed.load()) return
                if (slot.load() == null) continue
                if (!awaitEventSubscriber()) return
                val event = slot.exchange(null) ?: continue
                _events.emit(event)
                emittedAny = true
            }
            if (!emittedAny) return
        }
    }

    private suspend fun awaitEventSubscriber(): Boolean {
        if (closed.load()) return false
        if (_events.subscriptionCount.value > 0) return true
        _events.subscriptionCount.first { it > 0 || closed.load() }
        return !closed.load()
    }

    private suspend fun handleIncomingMessage(msg: CoreWireMessage) {
        when (msg) {
            is CoreWireMessage.Response -> {
                val waiter = pendingLock.withLock { pending.remove(msg.id) }
                waiter?.complete(msg)
            }
            is CoreWireMessage.Event -> enqueueIncomingEvent(msg.payload)
            is CoreWireMessage.Auth,
            is CoreWireMessage.AuthOk,
            is CoreWireMessage.Request,
            is CoreWireMessage.Notification -> Unit
        }
    }

    private fun enqueueIncomingEvent(event: CoreEvent) {
        if (closed.load()) return
        if (event is CoreEvent.DeleteWebViewProfile) {
            handleDeleteWebViewProfileEvent(event.profileId)
        }
        val slot = conflatedSlotFor(event)
        if (slot != null) {
            storeConflatedEvent(slot, event)
            eventPumpWake.trySend(Unit)
        } else if (reliableEvents.trySend(event).isSuccess) {
            eventPumpWake.trySend(Unit)
        }
    }

    private fun storeConflatedEvent(slot: ClientConflatedEventSlot, event: CoreEvent) {
        val ref = conflatedEventSlots[slot.ordinal]
        if (event !is CoreEvent.ExtensionsSnapshot) {
            ref.store(event)
            return
        }
        while (!closed.load()) {
            val previous = ref.load()
            val next = if (previous is CoreEvent.ExtensionsSnapshot) {
                CoreEvent.ExtensionsSnapshot(
                    mergeConflatedExtensionsSnapshot(previous.snapshot, event.snapshot),
                )
            } else {
                event
            }
            if (ref.compareAndSet(previous, next)) {
                if (closed.load()) ref.store(null)
                return
            }
        }
    }

    private fun conflatedSlotFor(event: CoreEvent): ClientConflatedEventSlot? = when (event) {
        is CoreEvent.PlaybackSnapshot -> ClientConflatedEventSlot.PlaybackSnapshot
        is CoreEvent.ExtensionsSnapshot -> ClientConflatedEventSlot.ExtensionsSnapshot
        is CoreEvent.TimelineSample -> ClientConflatedEventSlot.TimelineSample
        is CoreEvent.BeatSample -> ClientConflatedEventSlot.BeatSample
        else -> null
    }

    private fun handleDeleteWebViewProfileEvent(profileId: String) {
        val deleter = EchoWebViewProfileDeleter.deleteProfile ?: return
        scope.launch {
            runCatchingNonCancellation {
                deleter(WebViewProfile.Persistent(profileId))
            }.onFailure { err ->
                echoPlatformLog(
                    EchoLogLevel.Warn,
                    "EchoCoreClient",
                    "Failed to delete persistent WebView profile '$profileId': ${err.message ?: err::class.simpleName}",
                    err,
                )
            }
        }
    }

    suspend fun call(
        request: CoreRequest,
        timeout: Duration = 60.seconds,
    ): CoreResponse {
        check(!closed.load()) { "Echo Core connection is closed" }
        val id = nextRequestId.fetchAndAdd(1L)
        val encoded = CoreProtocolJson.encodeToString(
            CoreWireMessage.serializer(),
            CoreWireMessage.Request(id, request),
        )
        val deferred = CompletableDeferred<CoreWireMessage.Response>()
        pendingLock.withLock { pending[id] = deferred }
        if (!outbound.trySend(encoded).isSuccess) {
            withContext(NonCancellable) {
                pendingLock.withLock { pending.remove(id) }
            }
            error("Failed to enqueue Echo Core request")
        }
        val reply = try {
            withTimeoutOrNull(timeout) { deferred.await() }
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                pendingLock.withLock { pending.remove(id) }
            }
            throw ce
        } ?: run {
            withContext(NonCancellable) {
                pendingLock.withLock { pending.remove(id) }
            }
            error("Timed out waiting for Echo Core response (${request::class.simpleName})")
        }
        if (!reply.ok) {
            error(reply.error ?: "Echo Core request failed")
        }
        return reply.payload ?: CoreResponse.UnitOk
    }

    fun sendOneWay(request: CoreRequest) {
        if (closed.load()) return
        val encoded = CoreProtocolJson.encodeToString(
            CoreWireMessage.serializer(),
            CoreWireMessage.Notification(request),
        )
        outbound.trySend(encoded)
    }

    suspend fun detachAndClose(uiState: CoreUiWindowState) {
        runCatchingNonCancellation {
            call(CoreRequest.DetachUi(uiState), timeout = 2.seconds)
        }
        close()
    }

    suspend fun shutdownCoreAndClose() {
        runCatchingNonCancellation {
            call(CoreRequest.Shutdown, timeout = 2.seconds)
        }
        close()
    }

    suspend fun attachVideo(width: Int, height: Int, scale: VideoScale): CoreResponse.VideoAttached? =
        runCatchingNonCancellation {
            call(CoreRequest.AttachVideo(width, height, scale.name), timeout = 5.seconds) as? CoreResponse.VideoAttached
        }.getOrNull()

    fun detachVideo() = sendOneWay(CoreRequest.DetachVideo)

    suspend fun attachBackgroundVideo(
        url: String,
        headers: Map<String, String>,
        width: Int,
        height: Int,
        scale: VideoScale,
        playing: Boolean,
    ): CoreResponse.VideoAttached? = runCatchingNonCancellation {
        call(
            CoreRequest.AttachBackgroundVideo(
                url = url,
                headers = headers,
                maxWidth = width,
                maxHeight = height,
                scale = scale.name,
                playing = playing,
            ),
            timeout = 8.seconds,
        ) as? CoreResponse.VideoAttached
    }.getOrNull()

    fun setBackgroundVideoPlaying(playing: Boolean) =
        sendOneWay(CoreRequest.SetBackgroundVideoPlaying(playing))

    fun detachBackgroundVideo() = sendOneWay(CoreRequest.DetachBackgroundVideo)

    fun updateAppSettings(snapshot: AppSettingsSnapshot) =
        sendOneWay(CoreRequest.UpdateAppSettings(snapshot))

    suspend fun getAppSettings(): AppSettingsSnapshot {
        val resp = call(CoreRequest.GetAppSettings, timeout = 10.seconds)
        return (resp as? CoreResponse.AppSettingsResult)?.snapshot ?: AppSettingsSnapshot()
    }

    suspend fun setTrayEnabled(enabled: Boolean): Boolean {
        val resp = call(CoreRequest.SetTrayEnabled(enabled), timeout = 5.seconds)
        return (resp as? CoreResponse.BoolResult)?.value == true
    }

    suspend fun listAudioOutputs(): CoreResponse.AudioOutputsResult {
        val resp = call(CoreRequest.ListAudioOutputs, timeout = 5.seconds)
        return resp as? CoreResponse.AudioOutputsResult ?: CoreResponse.AudioOutputsResult()
    }

    suspend fun getRuntimeStatus(): CoreResponse.RuntimeStatusResult {
        val resp = call(CoreRequest.GetRuntimeStatus, timeout = 10.seconds)
        return resp as? CoreResponse.RuntimeStatusResult ?: error("Missing RuntimeStatusResult")
    }

    fun updateTrayIcon(bgraBytes: ByteArray, width: Int, height: Int) =
        sendOneWay(CoreRequest.UpdateTrayIcon(Base64.encode(bgraBytes), width, height))

    fun playLocalFiles(paths: List<String>) {
        if (paths.isEmpty()) return
        sendOneWay(CoreRequest.PlayLocalFiles(paths))
    }

    suspend fun playLocalFilesSync(paths: List<String>): Boolean {
        if (paths.isEmpty()) return false
        val resp = call(CoreRequest.PlayLocalFiles(paths), timeout = 30.seconds)
        return (resp as? CoreResponse.BoolResult)?.value == true
    }

    fun sendWebViewReply(
        requestId: Long,
        ok: Boolean,
        result: WebViewResult? = null,
        cancelled: Boolean = false,
        errorMessage: String? = null,
    ) = sendOneWay(CoreRequest.WebViewReply(requestId, ok, result, cancelled, errorMessage))

    fun sendSnackbarReply(messageId: Long, actionClicked: Boolean) =
        sendOneWay(CoreRequest.SnackbarReply(messageId, actionClicked))

    fun sendPickFolderReply(
        requestId: Long,
        path: String? = null,
        cancelled: Boolean = false,
        errorMessage: String? = null,
    ) = sendOneWay(CoreRequest.PickFolderReply(requestId, path, cancelled, errorMessage))

    fun sendCliSessionReply(
        requestId: Long,
        textValue: String? = null,
        boolValue: Boolean = false,
        cancelled: Boolean = false,
    ) = sendOneWay(CoreRequest.CliSessionReply(requestId, textValue, boolValue, cancelled))

    /**
     * Invokes an extension `cli { command(...) }` handler on `echo-core`, streaming live stdout/stderr
     * and interactive `prompt`/`confirm`/`choose` callbacks through [session].
     */
    suspend fun invokeExtensionCliCommand(
        extensionId: String,
        input: CliCommandInput,
        session: EchoCliSession = NonInteractiveEchoCliSession,
        timeout: Duration = 300.seconds,
    ): CliCommandResult {
        val relayJob = scope.launch {
            events.collect { event ->
                relayCliSessionEvent(event, extensionId, session)
            }
        }
        return try {
            val resp = call(CoreRequest.ExtInvokeCliCommand(extensionId, input), timeout = timeout)
            (resp as? CoreResponse.CliCommandResultResponse)?.result
                ?: error("Missing CliCommandResultResponse")
        } finally {
            relayJob.cancel()
        }
    }

    private suspend fun relayCliSessionEvent(
        event: CoreEvent,
        extensionId: String,
        session: EchoCliSession,
    ) {
        when (event) {
            is CoreEvent.CliSessionOutput -> if (event.extensionId == extensionId) {
                if (event.isError) session.error(event.text) else session.println(event.text)
            }
            is CoreEvent.CliSessionPrompt -> if (event.extensionId == extensionId) {
                val answer = runCatchingNonCancellation {
                    session.prompt(event.label, event.defaultValue, event.secret)
                }.getOrNull()
                sendCliSessionReply(event.requestId, textValue = answer, cancelled = answer == null)
            }
            is CoreEvent.CliSessionConfirm -> if (event.extensionId == extensionId) {
                val confirmed = runCatchingNonCancellation {
                    session.confirm(event.message, event.defaultValue)
                }.getOrDefault(event.defaultValue)
                sendCliSessionReply(event.requestId, boolValue = confirmed)
            }
            is CoreEvent.CliSessionChoose -> if (event.extensionId == extensionId) {
                val chosen = runCatchingNonCancellation {
                    session.choose(event.title, event.options)
                }.getOrNull()
                sendCliSessionReply(event.requestId, textValue = chosen, cancelled = chosen == null)
            }
            else -> Unit
        }
    }

    override fun close() {
        closeInternal()
    }

    private suspend fun callUnit(
        request: CoreRequest,
        timeout: Duration = 60.seconds,
    ): Result<Unit> = runCatchingNonCancellation {
        call(request, timeout = timeout)
    }

    private fun closeInternal() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        outbound.close()
        reliableEvents.close()
        eventPumpWake.close()
        for (slot in conflatedEventSlots) {
            slot.store(null)
        }
        closeQuietly { socket.close() }
        closeQuietly { selector.close() }
        scope.cancel()
        CoroutineScope(Dispatchers.Default).launch {
            val remaining = pendingLock.withLock {
                pending.values.toList().also { pending.clear() }
            }
            val err = IllegalStateException("Echo Core connection closed")
            remaining.forEach { it.completeExceptionally(err) }
        }
    }

    // --- RemotePlayerSessionDelegate ---

    override fun play() = sendOneWay(CoreRequest.Play)
    override fun pause() = sendOneWay(CoreRequest.Pause)
    override fun togglePlayPause() = sendOneWay(CoreRequest.TogglePlayPause)
    override fun next() = sendOneWay(CoreRequest.Next)
    override fun previous() = sendOneWay(CoreRequest.Previous)
    override fun selectEntry(entryId: Int) = sendOneWay(CoreRequest.SelectEntry(entryId))
    override fun seekTo(entryId: Int, positionMs: Float) = sendOneWay(CoreRequest.SeekTo(entryId, positionMs))
    override fun setVolume(volume: Float) = sendOneWay(CoreRequest.SetVolume(volume))
    override fun setShuffle(enabled: Boolean, currentEntryId: Int) =
        sendOneWay(CoreRequest.SetShuffle(enabled, currentEntryId))
    override fun setRepeatMode(mode: RepeatMode) = sendOneWay(CoreRequest.SetRepeatMode(mode.name))
    override fun setFavourite(entryId: Int, favourite: Boolean) =
        sendOneWay(CoreRequest.SetFavourite(entryId, favourite))
    override fun enqueueNext(items: List<PlayableMedia>, source: QueueSource) =
        sendOneWay(CoreRequest.EnqueueNext(items.map(PlayableMedia::toDto), encodeQueueSourceJson(source)))
    override fun addToQueue(items: List<PlayableMedia>, source: QueueSource) =
        sendOneWay(CoreRequest.AddToQueue(items.map(PlayableMedia::toDto), encodeQueueSourceJson(source)))
    override fun replaceQueue(
        seeds: List<QueueSeed>,
        startPlaying: Boolean,
        startIndex: Int,
        shuffle: Boolean,
        keepStartIndexOnShuffle: Boolean,
    ) = sendOneWay(
        CoreRequest.ReplaceQueue(
            seeds = seeds.map(QueueSeed::toDto),
            startPlaying = startPlaying,
            startIndex = startIndex,
            shuffle = shuffle,
            keepStartIndexOnShuffle = keepStartIndexOnShuffle,
        ),
    )
    override fun clearQueue() = sendOneWay(CoreRequest.ClearQueue)
    override fun removeQueueGroup(queueId: String) = sendOneWay(CoreRequest.RemoveQueueGroup(queueId))
    override fun moveQueueEntry(fromEntryId: Int, toIndex: Int) =
        sendOneWay(CoreRequest.MoveQueueEntry(fromEntryId, toIndex))
    override fun selectQuality(entryId: Int, qualityId: String) =
        sendOneWay(CoreRequest.SelectQuality(entryId, qualityId))
    override fun selectAutoQuality(entryId: Int) = sendOneWay(CoreRequest.SelectAutoQuality(entryId))
    override fun selectAudioOutput(id: String?) = sendOneWay(CoreRequest.SelectAudioOutput(id))
    override fun setSleepTimerDuration(durationMs: Long) = sendOneWay(CoreRequest.SetSleepTimerDuration(durationMs))
    override fun setSleepTimerEndOfTrack() = sendOneWay(CoreRequest.SetSleepTimerEndOfTrack)
    override fun cancelSleepTimer() = sendOneWay(CoreRequest.CancelSleepTimer)
    override fun dismissError(id: Long) = sendOneWay(CoreRequest.DismissError(id))
    override fun requestQueueLoadMore(queueId: String) = sendOneWay(CoreRequest.RequestQueueLoadMore(queueId))
    override fun setAudioAnalyzerActive(active: Boolean) = sendOneWay(CoreRequest.SetAnalyzerActive(active))

    // --- RemotePlaybackBridgeDelegate ---

    override fun playTracks(
        extensionId: String,
        tracks: List<Track>,
        startIndex: Int,
        queueTitle: String,
        shuffle: Boolean,
        source: QueueSource?,
        nextCursor: String?,
    ): String? {
        sendOneWay(
            CoreRequest.BridgePlayTracks(
                extensionId = extensionId,
                tracks = tracks,
                startIndex = startIndex,
                queueTitle = queueTitle,
                shuffle = shuffle,
                sourceJson = source?.let(::encodeQueueSourceJson),
                nextCursor = nextCursor,
            ),
        )
        return "$extensionId:remote"
    }

    override fun playTrack(
        extensionId: String,
        track: Track,
        queueTitle: String,
        source: QueueSource?,
    ) = sendOneWay(
        CoreRequest.BridgePlayTrack(
            extensionId = extensionId,
            track = track,
            queueTitle = queueTitle,
            sourceJson = source?.let(::encodeQueueSourceJson),
        ),
    )

    override fun playNext(extensionId: String, track: Track) =
        sendOneWay(CoreRequest.BridgePlayNext(extensionId, track))

    override fun addToQueue(extensionId: String, track: Track) =
        sendOneWay(CoreRequest.BridgeAddToQueue(extensionId, track))

    override suspend fun playMediaItem(
        extensionId: String,
        item: MediaItem,
        shuffle: Boolean,
    ): Result<Unit> = callUnit(
        CoreRequest.BridgePlayMediaItem(extensionId, item, shuffle),
        timeout = 90.seconds,
    )

    override suspend fun playFeedTracks(
        extensionId: String,
        feed: FeedRef,
        queueTitle: String,
        shuffle: Boolean,
        activeQuery: FeedQuery?,
        source: QueueSource?,
    ): Result<Unit> = callUnit(
        CoreRequest.BridgePlayFeedTracks(
            extensionId = extensionId,
            feed = feed,
            queueTitle = queueTitle,
            shuffle = shuffle,
            activeQuery = activeQuery,
            sourceJson = source?.let(::encodeQueueSourceJson),
        ),
        timeout = 90.seconds,
    )

    override suspend fun enqueueMediaItem(
        extensionId: String,
        item: MediaItem,
        next: Boolean,
    ): Result<Int> = runCatchingNonCancellation {
        val resp = call(CoreRequest.BridgeEnqueueMediaItem(extensionId, item, next), timeout = 60.seconds)
        (resp as? CoreResponse.IntResult)?.value ?: 0
    }

    override suspend fun enqueueFeedTracks(
        extensionId: String,
        feed: FeedRef,
        queueTitle: String,
        next: Boolean,
        activeQuery: FeedQuery?,
        source: QueueSource?,
    ): Result<Int> = runCatchingNonCancellation {
        val resp = call(
            CoreRequest.BridgeEnqueueFeedTracks(
                extensionId = extensionId,
                feed = feed,
                queueTitle = queueTitle,
                next = next,
                activeQuery = activeQuery,
                sourceJson = source?.let(::encodeQueueSourceJson),
            ),
            timeout = 60.seconds,
        )
        (resp as? CoreResponse.IntResult)?.value ?: 0
    }

    override suspend fun startRadio(
        extensionId: String,
        item: Actionable,
        context: Actionable?,
        shuffle: Boolean,
    ): Result<Unit> = callUnit(
        CoreRequest.BridgeStartRadio(extensionId, item, context, shuffle),
        timeout = 60.seconds,
    )

    override fun setKeepPlayerQueue(enabled: Boolean) = sendOneWay(CoreRequest.BridgeSetKeepPlayerQueue(enabled))
    override fun setPreferredStreamQuality(quality: StreamQualityPreference) =
        sendOneWay(CoreRequest.BridgeSetPreferredStreamQuality(quality))
    override fun setPreferredPlayerExtensionId(extensionId: String?) =
        sendOneWay(CoreRequest.BridgeSetPreferredPlayerExtensionId(extensionId))
    override fun setAutoStartRadio(enabled: Boolean) = sendOneWay(CoreRequest.BridgeSetAutoStartRadio(enabled))

    // --- RemoteExtensionHostDelegate ---

    override suspend fun invokeExtensionWire(extensionId: String, requestBytes: ByteArray): ByteArray {
        val resp = call(
            CoreRequest.ExtWireCall(extensionId, Base64.encode(requestBytes)),
            timeout = 90.seconds,
        )
        val b64 = (resp as? CoreResponse.BytesResult)?.base64
            ?: error("Missing wire reply for extension '$extensionId'")
        return Base64.decode(b64)
    }

    override suspend fun initialize() {
        runCatchingNonCancellation { call(CoreRequest.ExtInitialize, timeout = 30.seconds) }
    }

    override suspend fun rescanSystemExtensions(): Result<Unit> =
        callUnit(CoreRequest.ExtRescanSystem, timeout = 60.seconds)

    override suspend fun checkForUpdates(force: Boolean): Result<Map<String, EchoAvailableUpdate>> =
        runCatchingNonCancellation {
            val resp = call(CoreRequest.ExtCheckForUpdates(force), timeout = 90.seconds)
            (resp as? CoreResponse.UpdatesResult)?.updates.orEmpty()
        }

    override suspend fun refreshExtensionsAndUpdates(): Result<Unit> =
        callUnit(CoreRequest.ExtRefreshExtensionsAndUpdates, timeout = 120.seconds)

    override suspend fun updateExtensionPackage(packageId: String): Result<List<String>> =
        runCatchingNonCancellation {
            val resp = call(CoreRequest.ExtUpdatePackage(packageId), timeout = 180.seconds)
            (resp as? CoreResponse.StringListResult)?.values.orEmpty()
        }

    override suspend fun updateAllExtensions(): Result<Unit> =
        callUnit(CoreRequest.ExtUpdateAll, timeout = 240.seconds)

    override fun reorderExtensions(orderedIds: List<String>) = sendOneWay(CoreRequest.ExtReorder(orderedIds))
    override fun addExtensionSearchHistory(query: String) = sendOneWay(CoreRequest.ExtSearchHistoryAdd(query))
    override fun removeExtensionSearchHistory(query: String) = sendOneWay(CoreRequest.ExtSearchHistoryRemove(query))
    override fun clearExtensionSearchHistory() = sendOneWay(CoreRequest.ExtSearchHistoryClear)

    override suspend fun installFromBytes(
        fileName: String,
        bytes: ByteArray,
        storeUrl: String?,
        storeName: String?,
    ): Result<List<String>> = runCatchingNonCancellation {
        val resp = call(
            CoreRequest.ExtInstallFromBytes(fileName, Base64.encode(bytes), storeUrl, storeName),
            timeout = 180.seconds,
        )
        (resp as? CoreResponse.StringListResult)?.values.orEmpty()
    }

    override suspend fun installFromPath(path: String): Result<List<String>> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtInstallFromPath(path), timeout = 180.seconds)
        (resp as? CoreResponse.StringListResult)?.values.orEmpty()
    }

    override suspend fun installLocalFilePath(path: String): Result<List<String>> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtInstallLocalFilePath(path), timeout = 180.seconds)
        (resp as? CoreResponse.StringListResult)?.values.orEmpty()
    }

    override suspend fun installFromUrl(url: String): Result<List<String>> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtInstallFromUrl(url), timeout = 180.seconds)
        (resp as? CoreResponse.StringListResult)?.values.orEmpty()
    }

    override suspend fun resolveInstallSource(input: String): Result<EchoResolvedSource> =
        runCatchingNonCancellation {
            val resp = call(CoreRequest.ExtResolveInstallSource(input), timeout = 90.seconds)
            (resp as? CoreResponse.ResolvedSourceResult)?.source
                ?: error("Missing resolved install source")
        }

    override suspend fun resolveLocalFilePaths(paths: List<String>): Result<EchoResolvedSource> =
        runCatchingNonCancellation {
            val resp = call(CoreRequest.ExtResolveLocalFilePaths(paths), timeout = 90.seconds)
            (resp as? CoreResponse.ResolvedSourceResult)?.source
                ?: error("Missing resolved local files source")
        }

    override suspend fun saveExtensionStore(store: EchoResolvedStore) {
        call(CoreRequest.ExtSaveStore(store), timeout = 30.seconds)
    }

    override suspend fun removeExtensionStore(storeUrl: String) {
        call(CoreRequest.ExtRemoveStore(storeUrl), timeout = 30.seconds)
    }

    override suspend fun installResolvedCandidates(
        candidates: List<EchoResolvedExtensionCandidate>,
        saveStore: EchoResolvedStore?,
    ): Result<List<String>> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtInstallResolvedCandidates(candidates, saveStore), timeout = 240.seconds)
        (resp as? CoreResponse.StringListResult)?.values.orEmpty()
    }

    override suspend fun installFromSource(input: String): Result<List<String>> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtInstallFromSource(input), timeout = 240.seconds)
        (resp as? CoreResponse.StringListResult)?.values.orEmpty()
    }

    override suspend fun installAvailableExtension(extension: AvailableExtension): Result<List<String>> =
        runCatchingNonCancellation {
            val resp = call(CoreRequest.ExtInstallAvailable(extension), timeout = 180.seconds)
            (resp as? CoreResponse.StringListResult)?.values.orEmpty()
        }

    override fun setAppInForeground(inForeground: Boolean) =
        sendOneWay(CoreRequest.ExtSetAppInForeground(inForeground))

    override suspend fun selectContentExtension(extensionId: String): Result<Unit> =
        callUnit(CoreRequest.ExtSelectContent(extensionId), timeout = 30.seconds)

    override suspend fun setExtensionEnabled(extensionId: String, enabled: Boolean): Result<Unit> =
        callUnit(CoreRequest.ExtSetEnabled(extensionId, enabled), timeout = 60.seconds)

    override suspend fun reloadExtension(extensionId: String): Result<Unit> =
        callUnit(CoreRequest.ExtReload(extensionId), timeout = 60.seconds)

    override suspend fun uninstallByIdOrPackage(idOrPackageId: String): Result<String> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtUninstallByIdOrPackage(idOrPackageId), timeout = 60.seconds)
        (resp as? CoreResponse.StringResult)?.value.orEmpty()
    }

    override suspend fun uninstallFilePackage(packageId: String): Result<Unit> =
        callUnit(CoreRequest.ExtUninstallFilePackage(packageId), timeout = 60.seconds)

    override suspend fun updatePermissionPolicy(
        extensionId: String,
        policy: EchoExtensionPermissionPolicy,
    ): Result<Boolean> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtUpdatePermissionPolicy(extensionId, policy), timeout = 60.seconds)
        (resp as? CoreResponse.BoolResult)?.value == true
    }

    override suspend fun updateLinkPolicy(
        extensionId: String,
        policy: ExtensionLinkPolicy,
    ): Result<Unit> = callUnit(CoreRequest.ExtUpdateLinkPolicy(extensionId, policy), timeout = 30.seconds)

    override suspend fun exportSettingsJson(extensionId: String): String {
        val resp = call(CoreRequest.ExtExportSettingsJson(extensionId), timeout = 30.seconds)
        return (resp as? CoreResponse.StringResult)?.value.orEmpty()
    }

    override suspend fun importSettingsJson(extensionId: String, rawJson: String): Result<Int> =
        runCatchingNonCancellation {
            val resp = call(CoreRequest.ExtImportSettingsJson(extensionId, rawJson), timeout = 30.seconds)
            (resp as? CoreResponse.IntResult)?.value ?: 0
        }

    override suspend fun exportExtensionBackup(extensionId: String): ByteArray {
        val resp = call(CoreRequest.ExtExportBackup(extensionId), timeout = 60.seconds)
        val encoded = (resp as? CoreResponse.BytesResult)?.base64
            ?: error("Core did not return extension backup archive")
        return Base64.decode(encoded)
    }

    override suspend fun importExtensionBackup(
        extensionId: String,
        zipBytes: ByteArray,
    ): Result<ExtensionBackupImportResult> = runCatchingNonCancellation {
        val resp = call(
            CoreRequest.ExtImportBackup(extensionId, Base64.encode(zipBytes)),
            timeout = 120.seconds,
        )
        (resp as? CoreResponse.ExtensionBackupImportResponse)?.result
            ?: error("Core did not return backup import result")
    }

    override suspend fun resetExtensionData(extensionId: String): Result<Unit> =
        runCatchingNonCancellation {
            val _ = call(CoreRequest.ExtResetData(extensionId), timeout = 60.seconds)
        }

    override suspend fun exportUnifiedBackup(
        appSettingsJson: String?,
        themeSeedImageBytes: ByteArray?,
    ): ByteArray {
        val resp = call(
            CoreRequest.ExportUnifiedBackup(
                appSettingsJson = appSettingsJson,
                themeSeedImageBase64 = themeSeedImageBytes?.takeIf { it.isNotEmpty() }?.let { Base64.encode(it) },
            ),
            timeout = 120.seconds,
        )
        val encoded = (resp as? CoreResponse.BytesResult)?.base64
            ?: error("Core did not return unified backup archive")
        return Base64.decode(encoded)
    }

    override suspend fun importUnifiedBackup(zipBytes: ByteArray): Result<UnifiedBackupImportResult> =
        runCatchingNonCancellation {
            val resp = call(
                CoreRequest.ImportUnifiedBackup(Base64.encode(zipBytes)),
                timeout = 120.seconds,
            )
            (resp as? CoreResponse.UnifiedBackupImportResponse)?.result
                ?: error("Core did not return unified backup import result")
        }

    override suspend fun updateSetting(extensionId: String, key: String, encodedValue: String): Result<Unit> =
        callUnit(CoreRequest.ExtUpdateSetting(extensionId, key, encodedValue), timeout = 30.seconds)

    override suspend fun invokeSettingAction(extensionId: String, key: String): Result<Boolean> =
        runCatchingNonCancellation {
            val resp = call(CoreRequest.ExtInvokeSettingAction(extensionId, key), timeout = 60.seconds)
            (resp as? CoreResponse.BoolResult)?.value == true
        }

    override suspend fun submitFormLogin(
        extensionId: String,
        methodId: String,
        values: Map<String, String>,
    ): Result<AuthResult> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtSubmitFormLogin(extensionId, methodId, values), timeout = 120.seconds)
        (resp as? CoreResponse.AuthResultResponse)?.auth ?: error("Missing AuthResult")
    }

    override suspend fun completeWebLogin(
        extensionId: String,
        method: AuthMethodSpec.WebLogin,
    ): Result<AuthResult> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtCompleteWebLogin(extensionId, method), timeout = 600.seconds)
        (resp as? CoreResponse.AuthResultResponse)?.auth ?: error("Missing AuthResult")
    }

    override suspend fun selectAccount(extensionId: String, accountId: String?): Result<Unit> =
        callUnit(CoreRequest.ExtSelectAccount(extensionId, accountId), timeout = 60.seconds)

    override suspend fun signOutAccount(extensionId: String, accountId: String): Result<Unit> =
        callUnit(CoreRequest.ExtSignOutAccount(extensionId, accountId), timeout = 60.seconds)

    override suspend fun setPreferredWebViewBackend(backendId: String?) {
        call(CoreRequest.ExtSetPreferredWebViewBackend(backendId), timeout = 15.seconds)
    }

    override suspend fun handleIncomingUrl(
        rawUrl: String,
        allowFallbackAll: Boolean,
    ): Result<ExtensionComponent.ResolvedDeepLink?> = runCatchingNonCancellation {
        val resp = call(CoreRequest.ExtHandleIncomingUrl(rawUrl, allowFallbackAll), timeout = 60.seconds)
        (resp as? CoreResponse.DeepLinkResult)?.resolved?.toModel()
    }

    override fun updateShowAdultExtensions(enabled: Boolean) =
        sendOneWay(CoreRequest.ExtUpdateShowAdultExtensions(enabled))

    override fun acknowledgeWasmRuntimeCompileCompleted() =
        sendOneWay(CoreRequest.ExtAcknowledgeWasmCompileCompleted)

    override fun readCachedAssetSync(packageId: String, path: String): ByteArray? = runBlocking {
        runCatchingNonCancellation {
            val resp = call(CoreRequest.ExtReadCachedAsset(packageId, path), timeout = 5.seconds)
            val b64 = (resp as? CoreResponse.BytesResult)?.base64 ?: return@runCatchingNonCancellation null
            Base64.decode(b64)
        }.getOrNull()
    }

    companion object {
        suspend fun pingLock(lock: CoreLockInfo): Boolean {
            val client = connectAndAuth(lock) ?: return false
            return try {
                client.call(CoreRequest.Ping, timeout = 2.seconds) is CoreResponse.Pong
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                false
            } finally {
                client.close()
            }
        }

        suspend fun tryWakeAttachedUi(openUrl: String?, playFiles: List<String>): Boolean {
            val lock = readCoreLock() ?: return false
            if (!coreIsPidAlive(lock.pid)) return false
            if (lock.buildId != currentCoreBuildId()) return false
            val client = connectAndAuth(lock) ?: return false
            return try {
                val resp = client.call(CoreRequest.WakeUi(openUrl, playFiles), timeout = 3.seconds)
                (resp as? CoreResponse.BoolResult)?.value == true
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                false
            } finally {
                client.close()
            }
        }

        suspend fun connectExisting(): EchoCoreClient? {
            val lock = readCoreLock() ?: return null
            if (!coreIsPidAlive(lock.pid)) return null
            return connectAndAuth(lock)
        }

        suspend fun attachExistingCli(canRenderUi: Boolean = false): EchoCoreConnection? {
            val client = connectExisting() ?: return null
            val state = try {
                client.call(CoreRequest.AttachCli(canRenderUi = canRenderUi), timeout = 15.seconds) as? CoreResponse.AttachedState
            } catch (ce: CancellationException) {
                client.close()
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (state == null) {
                client.close()
                return null
            }
            return EchoCoreConnection(client, state)
        }

        suspend fun ensureCoreAndConnect(enableTray: Boolean = true): Pair<EchoCoreClient, Boolean>? {
            if (!isCoreSplitSupported) return null
            val expectedBuildId = currentCoreBuildId()
            val existingLock = readCoreLock()?.takeIf { coreIsPidAlive(it.pid) }
            if (existingLock != null) {
                if (existingLock.buildId == expectedBuildId) {
                    connectAndAuth(existingLock)?.let { return it to false }
                } else {
                    shutdownStaleCoreAndWait(existingLock)
                }
            }
            val newLock = spawnCoreAndWait(existingLock, enableTray) ?: return null
            val client = connectAndAuth(newLock) ?: return null
            return client to true
        }

        private suspend fun shutdownStaleCoreAndWait(staleLock: CoreLockInfo) {
            val staleClient = connectAndAuth(staleLock)
            if (staleClient != null) {
                try {
                    runCatchingNonCancellation {
                        staleClient.call(CoreRequest.Shutdown, timeout = 3.seconds)
                    }
                } finally {
                    staleClient.close()
                }
            }
            var waitedMs = 0L
            while (waitedMs < 4_000L && coreIsPidAlive(staleLock.pid)) {
                delay(CORE_BOOT_POLL_MS.milliseconds)
                waitedMs += CORE_BOOT_POLL_MS
            }
        }

        suspend fun ensureCoreAndAttach(enableTray: Boolean = true): EchoCoreConnection? {
            val connected = ensureCoreAndConnect(enableTray = enableTray) ?: return null
            val client = connected.first
            val state = try {
                client.call(CoreRequest.AttachUi(enableTray = enableTray), timeout = 15.seconds) as? CoreResponse.AttachedState
            } catch (ce: CancellationException) {
                client.close()
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (state == null) {
                client.close()
                return null
            }
            return EchoCoreConnection(client, state)
        }

        suspend fun ensureCoreAndAttachCli(
            enableTray: Boolean = false,
            canRenderUi: Boolean = false,
        ): Pair<EchoCoreConnection, Boolean>? {
            val connected = ensureCoreAndConnect(enableTray = enableTray) ?: return null
            val client = connected.first
            val spawnedNewCore = connected.second
            val state = try {
                client.call(CoreRequest.AttachCli(canRenderUi = canRenderUi), timeout = 15.seconds) as? CoreResponse.AttachedState
            } catch (ce: CancellationException) {
                client.close()
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (state == null) {
                client.close()
                return null
            }
            return EchoCoreConnection(client, state) to spawnedNewCore
        }

        private suspend fun spawnCoreAndWait(
            previousLock: CoreLockInfo?,
            enableTray: Boolean,
        ): CoreLockInfo? {
            val coreExe = coreResolveSiblingExecutablePath(coreExecutableFileName) ?: return null
            val args = if (enableTray) emptyList() else listOf(ECHO_CORE_NO_TRAY_ARG)
            if (!coreSpawnDetached(coreExe, args)) return null

            var waitedMs = 0L
            while (waitedMs < CORE_BOOT_TIMEOUT_MS) {
                delay(CORE_BOOT_POLL_MS.milliseconds)
                waitedMs += CORE_BOOT_POLL_MS
                val lock = readCoreLock() ?: continue
                if (previousLock != null && lock == previousLock) continue
                if (lock.buildId != currentCoreBuildId()) continue
                if (!coreIsPidAlive(lock.pid)) continue
                if (pingLock(lock)) return lock
            }
            return null
        }

        internal suspend fun connectAndAuth(lock: CoreLockInfo): EchoCoreClient? {
            val selector = SelectorManager(Dispatchers.Default)
            val socket = try {
                withTimeoutOrNull(2.seconds) {
                    aSocket(selector).tcp().connect(InetSocketAddress("127.0.0.1", lock.port))
                }
            } catch (ce: CancellationException) {
                closeQuietly { selector.close() }
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (socket == null) {
                closeQuietly { selector.close() }
                return null
            }
            return try {
                val out = socket.openWriteChannel(autoFlush = true)
                val authLine = CoreProtocolJson.encodeToString(
                    CoreWireMessage.serializer(),
                    CoreWireMessage.Auth(lock.token),
                )
                out.writeStringUtf8("$authLine\n")
                val input = socket.openReadChannel()
                val replyLine = withTimeoutOrNull(2.seconds) { input.readLine() } ?: run {
                    socket.close()
                    selector.close()
                    return null
                }
                val reply = runCatching {
                    CoreProtocolJson.decodeFromString(CoreWireMessage.serializer(), replyLine)
                }.getOrNull()
                if (reply !is CoreWireMessage.AuthOk) {
                    socket.close()
                    selector.close()
                    return null
                }
                EchoCoreClient(selector, socket, input, out)
            } catch (ce: CancellationException) {
                closeQuietly { socket.close() }
                closeQuietly { selector.close() }
                throw ce
            } catch (_: Throwable) {
                closeQuietly { socket.close() }
                closeQuietly { selector.close() }
                null
            }
        }
    }
}

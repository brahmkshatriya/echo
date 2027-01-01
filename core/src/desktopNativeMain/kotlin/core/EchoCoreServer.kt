@file:OptIn(
    ExperimentalAtomicApi::class,
    ExperimentalForeignApi::class,
    NativeRuntimeApi::class,
)

package dev.brahmkshatriya.echo.core

import androidx.compose.runtime.snapshotFlow
import dev.brahmkshatriya.echo.app.extensions.AvailableExtension
import dev.brahmkshatriya.echo.app.extensions.ECHO_CORE_BINARY_NAME
import dev.brahmkshatriya.echo.app.extensions.EchoAppRuntime
import dev.brahmkshatriya.echo.app.extensions.RemoteExtensionsSnapshot
import dev.brahmkshatriya.echo.app.extensions.SavedExtensionStore
import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.createHeadlessDesktopPlaybackComponent
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.echo.app.playback.PlatformVideoFrameCapture
import dev.brahmkshatriya.echo.app.playback.PlayableSource
import dev.brahmkshatriya.echo.app.playback.PlayerAudioStreamInfo
import dev.brahmkshatriya.echo.app.playback.PlayerDeck
import dev.brahmkshatriya.echo.app.playback.PlayerDeckConfig
import dev.brahmkshatriya.echo.app.playback.PlayerMediaStatus
import dev.brahmkshatriya.echo.app.playback.ReplayGainConfig
import dev.brahmkshatriya.echo.app.playback.VideoScale
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.AppSettingsStore
import dev.brahmkshatriya.echo.app.settings.createAppSettingsStore
import dev.brahmkshatriya.echo.dsl.EchoCliSession
import dev.brahmkshatriya.echo.dsl.NonInteractiveEchoCliSession
import dev.brahmkshatriya.echo.models.CliChoiceOption
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readLine
import io.ktor.utils.io.writeStringUtf8
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.io.encoding.Base64
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val BEAT_STREAM_INTERVAL_MS = 33L
private const val VIDEO_FRAME_INTERVAL_MS = 33L
private const val DETACH_GC_SETTLE_DELAY_MS = 150L
private const val CORE_MINIMIZE_TRIM_DELAY_MS = 1_500L
private const val CORE_BACKGROUND_IDLE_DECK_TIMEOUT_MS = 15_000L
private const val CORE_FOREGROUND_IDLE_DECK_TIMEOUT_MS = 60_000L
private const val CORE_DRIVER_HIBERNATE_SETTLE_MS = 2_200L
private const val ZOMBIE_REAP_SETTLE_DELAY_MS = 250L
private const val VIDEO_MAX_DIMENSION = 1920
private const val CORE_SHUTDOWN_TIMEOUT_MS = 6_000L
private const val CORE_GC_MIN_HEAP_BYTES = 8L * 1024L * 1024L
private const val CORE_GC_TARGET_HEAP_BYTES = 16L * 1024L * 1024L
private const val CORE_GC_MAX_HEAP_BYTES = 64L * 1024L * 1024L
private val WEBVIEW_INTERACTIVE_RELAY_TIMEOUT = 5.minutes
private val WEBVIEW_BACKGROUND_RELAY_TIMEOUT = 120.seconds
private val FOLDER_PICKER_RELAY_TIMEOUT = 5.minutes
private val SNACKBAR_RELAY_TIMEOUT = 120.seconds

/**
 * Headless Echo Core daemon (`echo-core`).
 *
 * Runs the real [EchoAppRuntime] (universal `kmplayer.ewasm`, universal `offline.ewasm`, all `.ewasm`
 * extensions, `PlayerSession`, `PlaybackEngine`, `ExtensionPlaybackBridge`,
 * `ExtensionTrackerCoordinator`, `MediaNotificationAdapter` MPRIS, pure-DBus system tray, and
 * unified `EchoCoreProtocol` IPC) in a standalone binary with zero SDL3, OpenGL, EGL, Skia,
 * Landscapist, or Compose UI dependencies.
 */
object EchoCoreServer {
    fun runBlockingMain(
        enableTrayAtStartup: Boolean = true,
        trayFactory: (CoreTrayCallbacks) -> CoreTrayBackend = { NoOpCoreTrayBackend },
        shutdownSignalInstaller: (() -> Unit) -> AutoCloseable = { AutoCloseable {} },
    ) {
        coreIgnoreSigPipe()
        coreSetProcessName(ECHO_CORE_BINARY_NAME)
        configureCoreGcLimits()
        val daemonLock = coreAcquireDaemonLock() ?: return
        try {
            coreReapStaleShmFiles()
            runBlocking {
                if (isExistingCoreResponsive()) return@runBlocking
                val trayDispatcher = coroutineContext[ContinuationInterceptor]
                    ?: Dispatchers.Default.limitedParallelism(1)
                val instance = EchoCoreServerInstance(
                    enableTrayAtStartup = enableTrayAtStartup,
                    trayDispatcher = trayDispatcher,
                    trayFactory = trayFactory,
                    shutdownSignalInstaller = shutdownSignalInstaller,
                )
                instance.runUntilShutdown()
            }
        } finally {
            closeQuietly { daemonLock.close() }
        }
    }

    private fun configureCoreGcLimits() {
        GC.minHeapBytes = CORE_GC_MIN_HEAP_BYTES
        GC.targetHeapBytes = CORE_GC_TARGET_HEAP_BYTES
        GC.maxHeapBytes = CORE_GC_MAX_HEAP_BYTES
    }

    private suspend fun isExistingCoreResponsive(): Boolean {
        val existing = readCoreLock() ?: return false
        return coreIsPidAlive(existing.pid) && EchoCoreClient.pingLock(existing)
    }
}

private enum class ConflatedSlot {
    PlaybackSnapshot,
    TimelineSample,
    BeatSample,
}

private data class IncomingClientCommand(
    val requestId: Long?,
    val payload: CoreRequest,
)

private data class PendingRelay<T>(
    val ownerClientId: Long,
    val deferred: CompletableDeferred<T>,
)

private class CoreClientSession(
    val id: Long,
    val socket: Socket,
) {
    private val reliableOutbound = Channel<String>(capacity = Channel.UNLIMITED)
    private val conflatedSlots = Array(ConflatedSlot.entries.size) { AtomicReference<String?>(null) }
    private val pendingExtensionsSnapshot = AtomicReference<RemoteExtensionsSnapshot?>(null)
    private val writeWake = Channel<Unit>(capacity = Channel.CONFLATED)
    val orderedCommands = Channel<IncomingClientCommand>(capacity = Channel.UNLIMITED)
    val closed = AtomicBoolean(false)

    @Volatile
    var canRenderUi: Boolean = false

    fun trySend(message: CoreWireMessage): Boolean {
        if (closed.load()) return false
        val extSnap = ((message as? CoreWireMessage.Event)?.payload as? CoreEvent.ExtensionsSnapshot)?.snapshot
        if (extSnap != null) {
            return sendExtensionsSnapshot(extSnap)
        }
        val encoded = encodeMessage(message) ?: return false
        val slot = conflatedSlotFor(message)
        return if (slot != null) {
            sendConflatedPreEncoded(slot, encoded)
        } else {
            trySendReliablePreEncoded(encoded)
        }
    }

    fun trySendReliablePreEncoded(encoded: String): Boolean {
        if (closed.load()) return false
        val ok = reliableOutbound.trySend(encoded).isSuccess
        if (ok) writeWake.trySend(Unit)
        return ok
    }

    fun sendConflatedPreEncoded(slot: ConflatedSlot, encoded: String): Boolean {
        if (closed.load()) return false
        conflatedSlots[slot.ordinal].store(encoded)
        writeWake.trySend(Unit)
        return true
    }

    fun sendExtensionsSnapshot(snapshot: RemoteExtensionsSnapshot): Boolean {
        if (closed.load()) return false
        while (!closed.load()) {
            val previous = pendingExtensionsSnapshot.load()
            val merged = if (previous != null) {
                mergeConflatedExtensionsSnapshot(previous, snapshot)
            } else {
                snapshot
            }
            if (pendingExtensionsSnapshot.compareAndSet(previous, merged)) {
                if (closed.load()) {
                    pendingExtensionsSnapshot.store(null)
                    return false
                }
                writeWake.trySend(Unit)
                return true
            }
        }
        return false
    }

    suspend fun pumpOutbound(out: ByteWriteChannel) {
        for (signal in writeWake) {
            signal.let { }
            drainPendingWrites(out)
            if (closed.load()) break
        }
        drainRemainingReliable(out)
    }

    private suspend fun drainPendingWrites(out: ByteWriteChannel) {
        while (!closed.load()) {
            var wroteAny = false
            while (!closed.load()) {
                val line = reliableOutbound.tryReceive().getOrNull() ?: break
                out.writeStringUtf8("$line\n")
                wroteAny = true
            }
            for (slot in conflatedSlots) {
                if (closed.load()) return
                val line = slot.exchange(null) ?: continue
                out.writeStringUtf8("$line\n")
                wroteAny = true
            }
            if (!closed.load()) {
                val extSnap = pendingExtensionsSnapshot.exchange(null)
                if (extSnap != null) {
                    val encoded = encodeMessage(
                        CoreWireMessage.Event(CoreEvent.ExtensionsSnapshot(extSnap)),
                    )
                    if (encoded != null) {
                        out.writeStringUtf8("$encoded\n")
                        wroteAny = true
                    }
                }
            }
            if (!wroteAny) return
        }
    }

    private suspend fun drainRemainingReliable(out: ByteWriteChannel) {
        while (!closed.load()) {
            val line = reliableOutbound.tryReceive().getOrNull() ?: break
            out.writeStringUtf8("$line\n")
        }
    }

    private fun encodeMessage(message: CoreWireMessage): String? = try {
        CoreProtocolJson.encodeToString(CoreWireMessage.serializer(), message)
    } catch (t: Throwable) {
        if (message is CoreWireMessage.Response && message.ok) {
            encodeMessage(
                CoreWireMessage.Response(
                    id = message.id,
                    ok = false,
                    error = "Failed to serialize response: ${t.message ?: t::class.simpleName}",
                ),
            )
        } else {
            null
        }
    }

    private fun conflatedSlotFor(message: CoreWireMessage): ConflatedSlot? {
        val event = (message as? CoreWireMessage.Event)?.payload ?: return null
        return when (event) {
            is CoreEvent.PlaybackSnapshot -> ConflatedSlot.PlaybackSnapshot
            is CoreEvent.TimelineSample -> ConflatedSlot.TimelineSample
            is CoreEvent.BeatSample -> ConflatedSlot.BeatSample
            else -> null
        }
    }

    fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        reliableOutbound.close()
        writeWake.close()
        orderedCommands.close()
        for (slot in conflatedSlots) {
            slot.store(null)
        }
        pendingExtensionsSnapshot.store(null)
        closeQuietly { socket.close() }
    }
}

private class EchoCoreServerInstance(
    private val enableTrayAtStartup: Boolean,
    private val trayDispatcher: CoroutineContext,
    trayFactory: (CoreTrayCallbacks) -> CoreTrayBackend,
    private val shutdownSignalInstaller: (() -> Unit) -> AutoCloseable,
) {
    @Volatile
    private var trayAllowedByHost: Boolean = enableTrayAtStartup
    private val coreMain: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val uncaughtCoroutineHandler = CoroutineExceptionHandler { _, throwable ->
        echoPlatformLog(
            EchoLogLevel.Error,
            "EchoCore",
            "Uncaught coroutine exception in $ECHO_CORE_BINARY_NAME: ${throwable.message ?: throwable::class.simpleName}",
            throwable,
        )
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + uncaughtCoroutineHandler)
    private val shutdownSignal = CompletableDeferred<Unit>()
    private val shuttingDown = AtomicBoolean(false)
    @Volatile
    private var activeLockInfo: CoreLockInfo? = null
    @Volatile
    private var activeServerSocket: ServerSocket? = null
    private val nextClientId = AtomicLong(1L)
    private val nextRelayId = AtomicLong(1L)

    private val attachedUiFlow = MutableStateFlow<CoreClientSession?>(null)
    private val cliSubscribersFlow = MutableStateFlow<List<CoreClientSession>>(emptyList())
    private val uiForegroundFlow = MutableStateFlow(false)
    private val analyzerRequestedFlow = MutableStateFlow(false)
    private val trayActiveFlow = MutableStateFlow(false)
    private val attachLock = Mutex()
    private val pendingWebViewsLock = Mutex()
    private val pendingWebViews = linkedMapOf<Long, PendingRelay<WebViewResult>>()
    private val pendingSnackbarsLock = Mutex()
    private val pendingSnackbars = linkedMapOf<Long, PendingRelay<Boolean>>()
    private val pendingFolderPickersLock = Mutex()
    private val pendingFolderPickers = linkedMapOf<Long, PendingRelay<String?>>()
    private val pendingDeletedProfilesLock = Mutex()
    private val pendingDeletedProfiles = linkedSetOf<String>()
    private val cliSessionLock = Mutex()
    private val activeCliClientByExtension = linkedMapOf<String, CoreClientSession>()
    private val pendingCliReplies = linkedMapOf<Long, Pair<CoreClientSession, CompletableDeferred<CoreRequest.CliSessionReply>>>()
    private val packageStaging = CorePackageStagingStore()

    @Volatile
    private var savedUiState: CoreUiWindowState = CoreUiWindowState()
    @Volatile
    private var pendingOpenUrl: String? = null
    @Volatile
    private var pendingPlayFiles: List<String> = emptyList()
    private var backgroundTrimJob: Job? = null

    private val videoTransitionLock = Mutex()
    private var videoStreamJob: Job? = null
    private var videoDeckObserverJob: Job? = null
    private var videoShmWriter: CoreShmVideoWriter? = null
    private var directShmVideoDeck: PlayerDeck? = null
    private var videoOwnerClient: CoreClientSession? = null
    private var currentVideoShmName: String? = null
    private var currentVideoShmSize: Int = 0

    private val bgVideoLock = Mutex()
    private var bgVideoDeck: PlayerDeck? = null
    private var bgVideoOwnerClient: CoreClientSession? = null
    private var bgVideoLoopJob: Job? = null
    private var bgVideoStreamJob: Job? = null
    private var bgVideoShmWriter: CoreShmVideoWriter? = null
    private var bgVideoDirectAttached: Boolean = false
    private var bgVideoPlaying: Boolean = true

    private val runtime: EchoAppRuntime = EchoAppRuntime.createHeadlessCore(
        playback = createHeadlessDesktopPlaybackComponent(dispatcher = coreMain),
        builtInArchives = desktopBuiltInExtensionArchives(),
        dispatcher = Dispatchers.Default,
        uiDispatcher = coreMain,
        initialForeground = false,
    )

    private val settingsStore: AppSettingsStore = createAppSettingsStore(runtime.extensions)

    private val tray: CoreTrayBackend = trayFactory(
        CoreTrayCallbacks(
            onToggleWindow = { scope.launch { handleTrayToggleWindow() } },
            onTogglePlayPause = { scope.launch(coreMain) { runtime.playback.session.togglePlayPause() } },
            onPrevious = { scope.launch(coreMain) { runtime.playback.session.previous() } },
            onNext = { scope.launch(coreMain) { runtime.playback.session.next() } },
            onQuit = { requestShutdown() },
        ),
    )

    suspend fun runUntilShutdown() {
        installCoreRelayHandlers()
        settingsStore.load()
        applySettingsToCoreRuntime(settingsStore.snapshot)
        if (enableTrayAtStartup && settingsStore.snapshot.systemTrayEnabled) {
            val active = withContext(trayDispatcher) {
                tray.start()
                tray.isActive
            }
            trayActiveFlow.value = active
        }
        startTrayObservers()
        startUiPushObservers()
        runtime.extensions.warmWasmHostAsync()
        schedulePostStartupMemoryTrim()

        val selector = SelectorManager(Dispatchers.IO)
        val serverSocket = aSocket(selector).tcp().bind(InetSocketAddress("127.0.0.1", 0))
        val port = (serverSocket.localAddress as InetSocketAddress).port
        val token = coreGenerateTokenHex(16)
        val lockInfo = CoreLockInfo(
            port = port,
            token = token,
            pid = coreCurrentPid(),
            buildId = currentCoreBuildId(),
        )
        activeServerSocket = serverSocket
        activeLockInfo = lockInfo
        writeCoreLock(lockInfo)

        val acceptJob = scope.launch {
            while (isActive && !shuttingDown.load()) {
                val client = try {
                    serverSocket.accept()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    break
                }
                launch { serveClient(client, token) }
            }
        }

        val signalRegistration = runCatching {
            shutdownSignalInstaller { requestShutdown() }
        }.getOrNull()

        try {
            shutdownSignal.await()
        } finally {
            shuttingDown.store(true)
            closeQuietly { signalRegistration?.close() }
            broadcastToSubscribers(CoreWireMessage.Event(CoreEvent.QuitRequested))
            delay(50.milliseconds)
            attachedUiFlow.value?.close()
            attachedUiFlow.value = null
            cliSubscribersFlow.value.forEach { it.close() }
            cliSubscribersFlow.value = emptyList()
            stopVideoCapture()
            stopBackgroundVideoCapture()
            cancelAllPendingRelays()
            runCatchingNonCancellation { packageStaging.close() }
            trayActiveFlow.value = false
            withContext(NonCancellable + trayDispatcher) {
                tray.close()
            }
            acceptJob.cancel()
            closeQuietly { serverSocket.close() }
            closeQuietly { selector.close() }
            deleteCoreLockIfMatches(lockInfo)
            withTimeoutOrNull(CORE_SHUTDOWN_TIMEOUT_MS.milliseconds) {
                runtime.closeAndJoin()
            } ?: runtime.close()
            scope.cancel()
        }
    }

    private fun installCoreRelayHandlers() {
        runtime.extensions.externalWebViewHandler = { extensionId, task, _ ->
            relayWebViewToUi(extensionId, task)
        }
        runtime.extensions.externalMessageHandler = { extensionId, text, actionLabel ->
            relaySnackbarToUi(extensionId, text, actionLabel)
        }
        runtime.extensions.externalFolderPickerHandler = { extensionId, title, initialPath ->
            relayPickFolderToUi(extensionId, title, initialPath)
        }
        runtime.extensions.externalCliSessionProvider = { extensionId ->
            CoreRelayedCliSession(extensionId)
        }
        runtime.extensions.externalWebViewProfileDeleter = { profileId ->
            relayDeleteWebViewProfileToUi(profileId)
        }
        runtime.extensions.onWorkersHibernated = {
            scope.launch {
                delay(ZOMBIE_REAP_SETTLE_DELAY_MS.milliseconds)
                coreReapZombieChildren()
                if (!shuttingDown.load()) runCoreMemoryTrim()
            }
        }
    }

    private fun activeSubscribers(): List<CoreClientSession> {
        val ui = attachedUiFlow.value
        val clis = cliSubscribersFlow.value
        if (ui == null) return clis
        if (clis.isEmpty()) return listOf(ui)
        return buildList(clis.size + 1) {
            add(ui)
            addAll(clis)
        }
    }

    private fun broadcastToSubscribers(
        message: CoreWireMessage,
        exclude: CoreClientSession? = null,
    ) {
        val subs = activeSubscribers()
        if (subs.isEmpty()) return
        val encoded = runCatching {
            CoreProtocolJson.encodeToString(CoreWireMessage.serializer(), message)
        }.getOrNull() ?: return
        for (sub in subs) {
            if (sub !== exclude) sub.trySendReliablePreEncoded(encoded)
        }
    }

    private fun startTrayObservers() {
        scope.launch {
            trayActiveFlow.collectLatest { active ->
                if (!active) return@collectLatest
                pollTrayWhileActive()
            }
        }
        scope.launch {
            val playbackTrayFlow = snapshotFlow {
                val session = runtime.playback.session
                val media = session.currentMedia
                val tooltip = media?.let { m ->
                    if (m.artist.isNotBlank()) "Echo - ${m.title} · ${m.artist}" else "Echo - ${m.title}"
                } ?: "Echo"
                CoreTrayPresentation(
                    tooltip = tooltip,
                    windowOpen = false,
                    hasQueue = session.hasQueue,
                    isPlaying = session.isPlaying,
                    hasCurrentMedia = media != null,
                    hasNext = session.nextEntryId() != null,
                )
            }
                .flowOn(coreMain)
                .distinctUntilChanged()
            combine(playbackTrayFlow, attachedUiFlow) { presentation, client ->
                presentation.copy(windowOpen = client != null)
            }
                .distinctUntilChanged()
                .collect { presentation ->
                    withContext(trayDispatcher) {
                        tray.updatePresentation(presentation)
                    }
                }
        }
    }

    private fun startUiPushObservers() {
        val activeSubscribersFlow = combine(
            attachedUiFlow,
            uiForegroundFlow,
            cliSubscribersFlow,
        ) { ui, fg, clis ->
            buildList {
                if (ui != null && fg) add(ui)
                addAll(clis)
            }
        }.distinctUntilChanged()

        scope.launch {
            activeSubscribersFlow.collectLatest { subs ->
                if (subs.isEmpty()) return@collectLatest
                snapshotFlow {
                    runtime.playback.session.exportPlaybackSnapshot()
                }
                    .flowOn(coreMain)
                    .distinctUntilChanged()
                    .conflate()
                    .collect { snap ->
                        val encoded = CoreProtocolJson.encodeToString(
                            CoreWireMessage.serializer(),
                            CoreWireMessage.Event(CoreEvent.PlaybackSnapshot(snap.toDto())),
                        )
                        subs.forEach { it.sendConflatedPreEncoded(ConflatedSlot.PlaybackSnapshot, encoded) }
                    }
            }
        }

        scope.launch {
            val iconCache = hashMapOf<String, Pair<ByteArray, String>>()
            activeSubscribersFlow.collectLatest { subs ->
                if (subs.isEmpty()) return@collectLatest
                var lastIconRefs: Map<String, ByteArray?>? = null
                var lastStores: List<SavedExtensionStore>? = null
                var lastAvailable: List<AvailableExtension>? = null
                snapshotFlow {
                    val currentExts = runtime.extensions.extensions
                    val currentStores = runtime.extensions.savedStores
                    val currentAvailable = runtime.extensions.availableExtensions
                    val iconsChanged = lastIconRefs == null ||
                        currentExts.size != lastIconRefs?.size ||
                        currentExts.any { lastIconRefs?.get(it.id) !== it.iconBytes }
                    val catalogChanged = lastStores == null ||
                        currentStores != lastStores ||
                        currentAvailable != lastAvailable
                    if (iconsChanged) {
                        lastIconRefs = currentExts.associate { it.id to it.iconBytes }
                    }
                    if (catalogChanged) {
                        lastStores = currentStores
                        lastAvailable = currentAvailable
                    }
                    runtime.extensions.exportRemoteSnapshot(
                        iconCache = iconCache,
                        includeIcons = iconsChanged,
                        includeCatalog = catalogChanged,
                    )
                }
                    .flowOn(coreMain)
                    .distinctUntilChanged()
                    .collect { snap ->
                        subs.forEach { it.sendExtensionsSnapshot(snap) }
                    }
            }
        }

        scope.launch {
            activeSubscribersFlow.collectLatest { subs ->
                if (subs.isEmpty()) return@collectLatest
                observeTimelineAnchors(subs)
            }
        }

        scope.launch {
            val isPlayingFlow = snapshotFlow { runtime.playback.session.isPlaying }
                .flowOn(coreMain)
                .distinctUntilChanged()
            combine(activeSubscribersFlow, analyzerRequestedFlow, isPlayingFlow) { subs, analyzerActive, playing ->
                if (subs.isNotEmpty() && analyzerActive && playing) subs else emptyList()
            }
                .distinctUntilChanged()
                .collectLatest { subs ->
                    if (subs.isNotEmpty()) streamBeatLevels(subs)
                }
        }

        scope.launch {
            runtime.extensions.events.collect { emitted ->
                broadcastToSubscribers(
                    CoreWireMessage.Event(
                        CoreEvent.ExtensionEmittedEvent(emitted.extensionId, emitted.event),
                    ),
                )
            }
        }
        scope.launch {
            runtime.extensions.resolvedDeepLinks.collect { resolved ->
                val subs = activeSubscribers()
                if (subs.isNotEmpty()) {
                    broadcastToSubscribers(CoreWireMessage.Event(CoreEvent.DeepLinkResolved(resolved.toDto())))
                } else {
                    pendingOpenUrl = resolved.url.ifBlank { null }
                    spawnUiChild()
                }
            }
        }
        scope.launch {
            runtime.extensions.loginRequests.collect { extensionId ->
                broadcastToSubscribers(CoreWireMessage.Event(CoreEvent.LoginRequested(extensionId)))
            }
        }
        startIdlePlaybackReaper()
    }

    private fun startIdlePlaybackReaper() {
        scope.launch {
            val playbackIdleFlow = snapshotFlow {
                val session = runtime.playback.session
                val engine = session.engine
                val active = session.isPlaying || engine.isCrossfading || engine.loading.value
                !active && engine.hasOpenDecks
            }
                .flowOn(coreMain)
                .distinctUntilChanged()
            combine(uiForegroundFlow, playbackIdleFlow) { inForeground, idleWithOpenDecks ->
                if (!idleWithOpenDecks) null
                else if (inForeground) CORE_FOREGROUND_IDLE_DECK_TIMEOUT_MS
                else CORE_BACKGROUND_IDLE_DECK_TIMEOUT_MS
            }
                .distinctUntilChanged()
                .collectLatest { timeoutMs ->
                    if (timeoutMs != null) hibernateIdlePlaybackAfter(timeoutMs)
                }
        }
    }

    private suspend fun hibernateIdlePlaybackAfter(timeoutMs: Long) {
        delay(timeoutMs.milliseconds)
        if (shuttingDown.load()) return
        val released = withContext(coreMain) {
            val session = runtime.playback.session
            val engine = session.engine
            if (session.isPlaying || engine.isCrossfading || engine.loading.value || !engine.hasOpenDecks) {
                false
            } else {
                engine.resetDecksIfIdle(preservePlaybackUiState = true)
                true
            }
        }
        if (!released) return
        delay(CORE_DRIVER_HIBERNATE_SETTLE_MS.milliseconds)
        if (shuttingDown.load()) return
        runtime.extensions.sweepIdleResourcesNow()
        runCoreMemoryTrim()
    }

    private data class TimelineAnchorTrigger(
        val entryId: Int,
        val anchorRevision: Long,
        val discontinuityEpoch: Long,
        val isLoading: Boolean,
        val activeAudioInfo: PlayerAudioStreamInfo?,
        val sleepTimerRemainingMs: Long,
    )

    private suspend fun observeTimelineAnchors(clients: List<CoreClientSession>) {
        snapshotFlow {
            val session = runtime.playback.session
            val active = session.activeTimeline
            val tl = active?.second
            TimelineAnchorTrigger(
                entryId = active?.first ?: -1,
                anchorRevision = tl?.anchorRevision ?: 0L,
                discontinuityEpoch = tl?.discontinuityEpoch ?: 0L,
                isLoading = session.isLoading,
                activeAudioInfo = session.activeAudioInfo,
                sleepTimerRemainingMs = session.sleepTimerRemainingMs,
            )
        }
            .flowOn(coreMain)
            .distinctUntilChanged()
            .collect {
                val sample = withContext(coreMain) {
                    runtime.playback.session.exportTimelineSample()?.toDto()
                }
                if (sample != null) {
                    val encoded = CoreProtocolJson.encodeToString(
                        CoreWireMessage.serializer(),
                        CoreWireMessage.Event(CoreEvent.TimelineSample(sample)),
                    )
                    clients.forEach { it.sendConflatedPreEncoded(ConflatedSlot.TimelineSample, encoded) }
                }
            }
    }

    private suspend fun pollTrayWhileActive() {
        while (coroutineContext.isActive && !shuttingDown.load()) {
            val active = withContext(trayDispatcher) {
                if (!tray.isActive) {
                    false
                } else {
                    tray.poll()
                    tray.isActive
                }
            }
            if (!active) return
            tray.awaitEvents()
        }
    }

    private suspend fun streamBeatLevels(clients: List<CoreClientSession>) {
        while (coroutineContext.isActive && !shuttingDown.load()) {
            val level = withContext(coreMain) {
                val session = runtime.playback.session
                if (!session.isPlaying) null else session.engine.sampleCurrentBeatLevel(interpolate = false)
            }
            if (level != null) {
                val encoded = CoreProtocolJson.encodeToString(
                    CoreWireMessage.serializer(),
                    CoreWireMessage.Event(CoreEvent.BeatSample(level)),
                )
                clients.forEach { it.sendConflatedPreEncoded(ConflatedSlot.BeatSample, encoded) }
            }
            delay(BEAT_STREAM_INTERVAL_MS.milliseconds)
        }
    }

    private suspend fun serveClient(socket: Socket, expectedToken: String) {
        val client = CoreClientSession(nextClientId.fetchAndAdd(1L), socket)
        val writerJob = scope.launch {
            val out = socket.openWriteChannel(autoFlush = true)
            try {
                client.pumpOutbound(out)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            } finally {
                client.close()
            }
        }
        val orderedActorJob = scope.launch {
            for (cmd in client.orderedCommands) {
                if (client.closed.load() || shuttingDown.load()) break
                handleClientCommand(client, cmd)
            }
        }
        try {
            val input = socket.openReadChannel()
            val authLine = withTimeoutOrNull(3.seconds) { input.readLine() } ?: return
            val authMsg = runCatching {
                CoreProtocolJson.decodeFromString(CoreWireMessage.serializer(), authLine)
            }.getOrNull() as? CoreWireMessage.Auth
            if (authMsg == null || authMsg.token != expectedToken) return
            client.trySend(CoreWireMessage.AuthOk(coreCurrentPid()))

            while (!client.closed.load() && !shuttingDown.load()) {
                val line = input.readLine() ?: break
                if (line.isBlank()) continue
                val msg = try {
                    CoreProtocolJson.decodeFromString(CoreWireMessage.serializer(), line)
                } catch (t: Throwable) {
                    echoPlatformLog(
                        EchoLogLevel.Warn,
                        "EchoCore",
                        "Disconnecting client ${client.id} after malformed JSON frame: ${t.message ?: t::class.simpleName}",
                        t,
                    )
                    break
                }
                val cmd = toIncomingClientCommand(msg) ?: continue
                if (isOrderedCoreRequest(cmd.payload)) {
                    client.orderedCommands.trySend(cmd)
                } else {
                    scope.launch { handleClientCommand(client, cmd) }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        } finally {
            client.close()
            orderedActorJob.cancel()
            writerJob.cancel()
            onClientDisconnected(client)
        }
    }

    private fun toIncomingClientCommand(msg: CoreWireMessage): IncomingClientCommand? = when (msg) {
        is CoreWireMessage.Request -> IncomingClientCommand(
            requestId = msg.id.takeIf { it != 0L },
            payload = msg.payload,
        )
        is CoreWireMessage.Notification -> IncomingClientCommand(
            requestId = null,
            payload = msg.payload,
        )
        else -> null
    }

    private suspend fun handleClientCommand(client: CoreClientSession, cmd: IncomingClientCommand) {
        val requestId = cmd.requestId
        if (requestId == null) {
            try {
                dispatchRequest(client, cmd.payload)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                echoPlatformLog(
                    EchoLogLevel.Warn,
                    "EchoCore",
                    "One-way core notification ${cmd.payload::class.simpleName} failed: ${t.message ?: t::class.simpleName}",
                    t,
                )
            }
            return
        }
        val response = try {
            val payload = dispatchRequest(client, cmd.payload)
            CoreWireMessage.Response(id = requestId, ok = true, payload = payload)
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: EchoException) {
            CoreWireMessage.Response(
                id = requestId,
                ok = false,
                error = ex.message ?: ex.error.toString(),
                errorCode = ex.error::class.simpleName,
            )
        } catch (t: Throwable) {
            CoreWireMessage.Response(
                id = requestId,
                ok = false,
                error = t.message ?: t::class.simpleName ?: "Core request failed",
            )
        }
        client.trySend(response)
    }

    private suspend fun dispatchRequest(client: CoreClientSession, req: CoreRequest): CoreResponse {
        dispatchCorePlaybackRequest(
            session = runtime.playback.session,
            extensions = runtime.extensions,
            coreMain = coreMain,
            onAnalyzerActiveChanged = { active ->
                analyzerRequestedFlow.value = active
                val hasConsumers = uiForegroundFlow.value || cliSubscribersFlow.value.isNotEmpty()
                runtime.playback.session.engine.setRemoteAudioAnalyzerActive(active && hasConsumers)
            },
            onTimelineSampleRequested = { sample ->
                val msg = CoreWireMessage.Event(CoreEvent.TimelineSample(sample.toDto()))
                if (uiForegroundFlow.value) attachedUiFlow.value?.trySend(msg)
                cliSubscribersFlow.value.forEach { it.trySend(msg) }
            },
            req = req,
        )?.let { return it }

        dispatchCoreBridgeRequest(
            bridge = runtime.playbackBridge,
            coreMain = coreMain,
            req = req,
        )?.let { return it }

        dispatchCoreExtensionRequest(
            extensions = runtime.extensions,
            packageStaging = packageStaging,
            coreMain = coreMain,
            onUiForegroundChanged = ::handleUiForegroundChanged,
            req = req,
        )?.let { return it }

        return when (req) {
            CoreRequest.Ping -> {
                check(!shuttingDown.load()) { "Echo Core is shutting down" }
                CoreResponse.Pong(coreCurrentPid())
            }
            is CoreRequest.AttachUi -> handleAttachUi(client, req.enableTray)
            is CoreRequest.AttachCli -> handleAttachCli(client, req.canRenderUi)
            is CoreRequest.DetachUi -> handleDetachUi(client, req.uiState)
            CoreRequest.Shutdown -> {
                requestShutdown()
                CoreResponse.UnitOk
            }
            is CoreRequest.SetTrayEnabled -> {
                if (req.enabled) trayAllowedByHost = true
                val active = withContext(trayDispatcher) {
                    if (req.enabled) tray.start() else tray.stop()
                    tray.isActive
                }
                trayActiveFlow.value = active
                CoreResponse.BoolResult(active)
            }
            CoreRequest.GetRuntimeStatus -> handleGetRuntimeStatus()
            is CoreRequest.WakeUi -> {
                val woke = wakeAttachedUiOnly(req.openUrl, req.playFiles)
                CoreResponse.BoolResult(woke)
            }
            is CoreRequest.UpdateTrayIcon -> {
                val bgra = runCatching { Base64.decode(req.bgraBase64) }.getOrNull()
                if (bgra != null) {
                    val active = withContext(trayDispatcher) {
                        tray.updateIcon(bgra, req.width, req.height)
                        tray.isActive
                    }
                    trayActiveFlow.value = active
                }
                CoreResponse.UnitOk
            }
            is CoreRequest.AttachVideo -> {
                val scale = VideoScale.entries.firstOrNull { it.name == req.scale } ?: VideoScale.Fit
                startVideoCapture(client, req.maxWidth, req.maxHeight, scale)
            }
            CoreRequest.DetachVideo -> {
                stopVideoCaptureIfOwner(client)
                CoreResponse.UnitOk
            }
            is CoreRequest.AttachBackgroundVideo -> {
                val scale = VideoScale.entries.firstOrNull { it.name == req.scale } ?: VideoScale.Crop
                startBackgroundVideoCapture(
                    owner = client,
                    url = req.url,
                    headers = req.headers,
                    maxWidth = req.maxWidth,
                    maxHeight = req.maxHeight,
                    scale = scale,
                    playing = req.playing,
                )
            }
            is CoreRequest.SetBackgroundVideoPlaying -> {
                setBackgroundVideoPlaying(client, req.playing)
                CoreResponse.UnitOk
            }
            CoreRequest.DetachBackgroundVideo -> {
                stopBackgroundVideoIfOwner(client)
                CoreResponse.UnitOk
            }
            CoreRequest.GetAppSettings -> CoreResponse.AppSettingsResult(settingsStore.snapshot)
            is CoreRequest.UpdateAppSettings -> {
                settingsStore.update { req.snapshot }
                applySettingsToCoreRuntime(settingsStore.snapshot)
                broadcastToSubscribers(
                    CoreWireMessage.Event(CoreEvent.AppSettingsUpdated(settingsStore.snapshot)),
                    exclude = client,
                )
                CoreResponse.UnitOk
            }
            is CoreRequest.WebViewReply -> {
                completePendingWebView(req)
                CoreResponse.UnitOk
            }
            is CoreRequest.SnackbarReply -> {
                completePendingSnackbar(req)
                CoreResponse.UnitOk
            }
            is CoreRequest.PickFolderReply -> {
                completePendingFolderPicker(req)
                CoreResponse.UnitOk
            }
            is CoreRequest.ExtInvokeCliCommand -> handleInvokeCliCommand(client, req)
            is CoreRequest.CliSessionReply -> {
                completePendingCliReply(req)
                CoreResponse.UnitOk
            }
            else -> error("Unhandled core request: ${req::class.simpleName}")
        }
    }

    private suspend fun handleGetRuntimeStatus(): CoreResponse.RuntimeStatusResult {
        val playbackSnap = withContext(coreMain) {
            runtime.playback.session.exportPlaybackSnapshot().toDto()
        }
        val extSnap = withContext(coreMain) {
            runtime.extensions.exportRemoteSnapshot()
        }
        val (traySupported, trayActive) = withContext(trayDispatcher) {
            tray.isSupported to tray.isActive
        }
        return CoreResponse.RuntimeStatusResult(
            pid = coreCurrentPid(),
            traySupported = traySupported,
            trayActive = trayActive,
            uiAttached = attachedUiFlow.value != null,
            cliClients = cliSubscribersFlow.value.size,
            playback = playbackSnap,
            extensions = extSnap,
        )
    }

    private suspend fun handleAttachUi(
        client: CoreClientSession,
        enableTray: Boolean,
    ): CoreResponse.AttachedState {
        val replacedUi: CoreClientSession?
        val url: String?
        val files: List<String>
        client.canRenderUi = true
        if (enableTray) {
            trayAllowedByHost = true
        }
        syncTrayEnabledState(settingsStore.snapshot.systemTrayEnabled)
        val playbackSnap = withContext(coreMain) {
            runtime.playback.session.exportPlaybackSnapshot().toDto()
        }
        val extSnap = withContext(coreMain) {
            runtime.extensions.exportRemoteSnapshot()
        }
        val settingsSnap = settingsStore.snapshot
        val (traySupported, trayActive) = withContext(trayDispatcher) {
            tray.isSupported to tray.isActive
        }
        attachLock.withLock {
            if (client.closed.load()) {
                replacedUi = null
                url = null
                files = emptyList()
            } else {
                val prev = attachedUiFlow.value
                replacedUi = if (prev != null && prev !== client) prev else null
                replacedUi?.trySend(CoreWireMessage.Event(CoreEvent.HideWindow))
                attachedUiFlow.value = client
                uiForegroundFlow.value = true
                backgroundTrimJob?.cancel()
                backgroundTrimJob = null
                url = pendingOpenUrl
                pendingOpenUrl = null
                files = pendingPlayFiles
                pendingPlayFiles = emptyList()
            }
        }
        if (replacedUi != null) {
            failPendingRelaysForClient(replacedUi.id)
        }
        if (!client.closed.load()) {
            flushPendingDeletedWebViewProfiles(client)
        }
        return CoreResponse.AttachedState(
            playback = playbackSnap,
            extensions = extSnap,
            settings = settingsSnap,
            traySupported = traySupported,
            trayActive = trayActive,
            uiState = savedUiState,
            pendingOpenUrl = url,
            pendingPlayFiles = files,
        )
    }

    private suspend fun handleAttachCli(
        client: CoreClientSession,
        canRenderUi: Boolean,
    ): CoreResponse.AttachedState {
        client.canRenderUi = canRenderUi
        val playbackSnap = withContext(coreMain) {
            runtime.playback.session.exportPlaybackSnapshot().toDto()
        }
        val extSnap = withContext(coreMain) {
            runtime.extensions.exportRemoteSnapshot()
        }
        val settingsSnap = settingsStore.snapshot
        val (traySupported, trayActive) = withContext(trayDispatcher) {
            tray.isSupported to tray.isActive
        }
        attachLock.withLock {
            if (!client.closed.load() && client !in cliSubscribersFlow.value) {
                cliSubscribersFlow.value = cliSubscribersFlow.value + client
            }
        }
        return CoreResponse.AttachedState(
            playback = playbackSnap,
            extensions = extSnap,
            settings = settingsSnap,
            traySupported = traySupported,
            trayActive = trayActive,
            uiState = savedUiState,
        )
    }

    private suspend fun handleDetachUi(
        client: CoreClientSession,
        uiState: CoreUiWindowState,
    ): CoreResponse.UnitOk {
        savedUiState = uiState
        detachClientIfActive(client)
        return CoreResponse.UnitOk
    }

    private suspend fun onClientDisconnected(client: CoreClientSession) {
        failPendingCliRepliesForClient(client)
        failPendingRelaysForClient(client.id)
        detachClientIfActive(client)
    }

    private suspend fun detachClientIfActive(client: CoreClientSession) {
        val [wasUi, remainingCliCount] = attachLock.withLock {
            val removedCli = cliSubscribersFlow.value.filterNot { it === client }
            if (removedCli.size != cliSubscribersFlow.value.size) {
                cliSubscribersFlow.value = removedCli
            }
            val uiMatch = if (attachedUiFlow.value === client) {
                attachedUiFlow.value = null
                true
            } else {
                false
            }
            uiMatch to removedCli.size
        }
        stopVideoCaptureIfOwner(client, allowUnowned = false)
        stopBackgroundVideoIfOwner(client, allowUnowned = false)
        failPendingRelaysForClient(client.id)
        if (!wasUi) {
            if (attachedUiFlow.value == null && remainingCliCount == 0) {
                withContext(coreMain) {
                    analyzerRequestedFlow.value = false
                    runtime.playback.session.engine.setRemoteAudioAnalyzerActive(false)
                }
            }
            return
        }
        uiForegroundFlow.value = false
        if (remainingCliCount == 0) {
            withContext(coreMain) {
                analyzerRequestedFlow.value = false
                runtime.playback.session.engine.setRemoteAudioAnalyzerActive(false)
            }
        }
        runtime.extensions.setAppInForeground(false)
        runCatchingNonCancellation { runtime.playbackBridge.flushPlaybackPosition() }
        schedulePostDetachMemoryTrim()
    }

    private fun handleUiForegroundChanged(inForeground: Boolean) {
        uiForegroundFlow.value = inForeground && attachedUiFlow.value != null
        scope.launch(coreMain) {
            val hasConsumers = uiForegroundFlow.value || cliSubscribersFlow.value.isNotEmpty()
            val active = hasConsumers && analyzerRequestedFlow.value
            runtime.playback.session.engine.setRemoteAudioAnalyzerActive(active)
        }
        backgroundTrimJob?.cancel()
        backgroundTrimJob = null
        if (!inForeground) {
            backgroundTrimJob = scope.launch {
                delay(CORE_MINIMIZE_TRIM_DELAY_MS.milliseconds)
                if (!uiForegroundFlow.value && !shuttingDown.load()) {
                    runCoreMemoryTrim()
                }
            }
        }
    }

    private fun schedulePostStartupMemoryTrim() {
        scope.launch {
            runCatchingNonCancellation { runtime.extensions.initialize() }
            delay(500.milliseconds)
            if (shuttingDown.load()) return@launch
            runCoreMemoryTrim()
        }
    }

    private fun schedulePostDetachMemoryTrim() {
        backgroundTrimJob?.cancel()
        backgroundTrimJob = scope.launch {
            delay(DETACH_GC_SETTLE_DELAY_MS.milliseconds)
            if (attachedUiFlow.value != null || shuttingDown.load()) return@launch
            runCoreMemoryTrim()
        }
    }

    private suspend fun runCoreMemoryTrim() {
        coreReapZombieChildren()
        GC.collect()
        delay(DETACH_GC_SETTLE_DELAY_MS.milliseconds)
        GC.collect()
        GC.targetHeapBytes = CORE_GC_TARGET_HEAP_BYTES
        coreTrimNativeHeap()
    }

    private suspend fun applySettingsToCoreRuntime(snapshot: AppSettingsSnapshot) {
        withContext(coreMain) {
            runtime.playbackBridge.preferredStreamQuality = snapshot.streamQuality
            runtime.playbackBridge.preferredPlayerExtensionId = snapshot.preferredPlayerExtensionId
            runtime.playbackBridge.autoStartRadio = snapshot.autoStartRadio
            runtime.playbackBridge.setKeepPlayerQueue(snapshot.keepPlayerQueue)
            runtime.playback.session.stopPlayerOnTaskRemoved = snapshot.stopPlayerOnTaskRemoved
            runtime.playback.session.autoSkipUnplayableTracks = snapshot.autoSkipUnplayableTracks
            runtime.playback.session.engine.setAudioFadeDurationMs(snapshot.audioFadeSeconds * 1_000L)
            runtime.playback.session.engine.setReplayGainConfig(
                ReplayGainConfig(
                    mode = snapshot.replayGainMode,
                    preampDb = snapshot.replayGainPreampDb,
                    fallbackPreampDb = snapshot.replayGainFallbackPreampDb,
                    preventClipping = snapshot.replayGainPreventClipping,
                ),
            )
        }
        syncTrayEnabledState(snapshot.systemTrayEnabled)
    }

    private suspend fun syncTrayEnabledState(enabledInSettings: Boolean) {
        val shouldRun = trayAllowedByHost && enabledInSettings
        val active = withContext(trayDispatcher) {
            if (shouldRun) {
                if (!tray.isActive) tray.start()
            } else {
                if (tray.isActive) tray.stop()
            }
            tray.isActive
        }
        trayActiveFlow.value = active
    }

    private suspend fun startVideoCapture(
        owner: CoreClientSession,
        maxWidth: Int,
        maxHeight: Int,
        scale: VideoScale,
    ): CoreResponse.VideoAttached = videoTransitionLock.withLock {
        val width = maxWidth.coerceIn(64, VIDEO_MAX_DIMENSION)
        val height = maxHeight.coerceIn(64, VIDEO_MAX_DIMENSION)
        stopVideoCaptureLocked()
        check(!owner.closed.load() && !shuttingDown.load()) { "Client disconnected before video attach" }
        try {
            val activeDeck = withContext(coreMain) { runtime.playback.session.engine.activePlayerDeck }
            val attached = attachVideoPipelineLocked(owner, activeDeck, width, height, scale)
            videoDeckObserverJob = scope.launch {
                observeVideoDeckChanges(owner, width, height, scale)
            }
            attached
        } catch (t: Throwable) {
            withContext(NonCancellable) { stopVideoCaptureLocked() }
            throw t
        }
    }

    private suspend fun attachVideoPipelineLocked(
        owner: CoreClientSession,
        activeDeck: PlayerDeck?,
        width: Int,
        height: Int,
        scale: VideoScale,
    ): CoreResponse.VideoAttached {
        val directShm = activeDeck?.attachDirectVideoShm(width, height, scale)
        if (directShm != null) {
            directShmVideoDeck = activeDeck
            videoOwnerClient = owner
            currentVideoShmName = directShm.shmName
            currentVideoShmSize = directShm.sizeBytes
            return CoreResponse.VideoAttached(shmName = directShm.shmName, sizeBytes = directShm.sizeBytes)
        }
        val maxBytes = width * height * 4
        val shmName = "echo_video_${coreCurrentPid()}_${nextRelayId.fetchAndAdd(1L)}"
        val writer = createCoreShmVideoWriter(shmName, maxBytes)
            ?: error("Could not allocate shared memory video buffer")
        videoShmWriter = writer
        videoOwnerClient = owner
        currentVideoShmName = writer.name
        currentVideoShmSize = writer.capacityBytes
        videoStreamJob = scope.launch {
            runVideoCaptureLoop(owner, writer, width, height, scale)
        }
        return CoreResponse.VideoAttached(shmName = writer.name, sizeBytes = writer.capacityBytes)
    }

    private suspend fun observeVideoDeckChanges(
        owner: CoreClientSession,
        width: Int,
        height: Int,
        scale: VideoScale,
    ) {
        snapshotFlow { runtime.playback.session.engine.activePlayerDeck }
            .flowOn(coreMain)
            .distinctUntilChanged()
            .collect { nextDeck ->
                if (owner.closed.load() || shuttingDown.load()) return@collect
                rebindVideoDeckIfNeeded(owner, nextDeck, width, height, scale)
            }
    }

    private suspend fun rebindVideoDeckIfNeeded(
        owner: CoreClientSession,
        nextDeck: PlayerDeck?,
        width: Int,
        height: Int,
        scale: VideoScale,
    ) = videoTransitionLock.withLock {
        if (videoOwnerClient !== owner || owner.closed.load() || shuttingDown.load()) return@withLock
        if (nextDeck === directShmVideoDeck && (nextDeck != null || videoShmWriter != null)) return@withLock
        val prevShmName = currentVideoShmName
        val prevShmSize = currentVideoShmSize
        val nextDirect = nextDeck?.attachDirectVideoShm(width, height, scale)
        if (nextDirect != null) {
            stopVideoStreamAndDirectLocked(exceptDirectDeck = nextDeck)
            directShmVideoDeck = nextDeck
            currentVideoShmName = nextDirect.shmName
            currentVideoShmSize = nextDirect.sizeBytes
            if (nextDirect.shmName != prevShmName || nextDirect.sizeBytes != prevShmSize) {
                owner.trySend(
                    CoreWireMessage.Event(CoreEvent.VideoReattached(nextDirect.shmName, nextDirect.sizeBytes)),
                )
            }
            return@withLock
        }
        val oldDirect = directShmVideoDeck
        if (oldDirect != null) {
            directShmVideoDeck = null
            runCatchingNonCancellation { oldDirect.detachDirectVideoShm() }
        }
        if (nextDeck != null && videoShmWriter == null) {
            val maxBytes = width * height * 4
            val shmName = "echo_video_${coreCurrentPid()}_${nextRelayId.fetchAndAdd(1L)}"
            val writer = createCoreShmVideoWriter(shmName, maxBytes) ?: return@withLock
            videoShmWriter = writer
            currentVideoShmName = writer.name
            currentVideoShmSize = writer.capacityBytes
            videoStreamJob = scope.launch {
                runVideoCaptureLoop(owner, writer, width, height, scale)
            }
            owner.trySend(
                CoreWireMessage.Event(CoreEvent.VideoReattached(writer.name, writer.capacityBytes)),
            )
        }
    }

    private suspend fun stopVideoCaptureIfOwner(
        client: CoreClientSession,
        allowUnowned: Boolean = true,
    ) = videoTransitionLock.withLock {
        val matches = videoOwnerClient === client || (allowUnowned && videoOwnerClient == null)
        if (matches) stopVideoCaptureLocked()
    }

    private suspend fun stopVideoCapture() = videoTransitionLock.withLock {
        stopVideoCaptureLocked()
    }

    private suspend fun stopVideoCaptureLocked() {
        val observer = videoDeckObserverJob.also { videoDeckObserverJob = null }
        observer?.cancelAndJoin()
        stopVideoStreamAndDirectLocked(exceptDirectDeck = null)
        videoOwnerClient = null
        currentVideoShmName = null
        currentVideoShmSize = 0
    }

    private suspend fun stopVideoStreamAndDirectLocked(exceptDirectDeck: PlayerDeck?) {
        val job = videoStreamJob.also { videoStreamJob = null }
        val writer = videoShmWriter.also { videoShmWriter = null }
        val directDeck = directShmVideoDeck.takeIf { it !== exceptDirectDeck }
        if (directDeck != null) {
            directShmVideoDeck = null
        }
        job?.cancelAndJoin()
        closeQuietly { writer?.close() }
        runCatchingNonCancellation { directDeck?.detachDirectVideoShm() }
    }

    private suspend fun startBackgroundVideoCapture(
        owner: CoreClientSession,
        url: String,
        headers: Map<String, String>,
        maxWidth: Int,
        maxHeight: Int,
        scale: VideoScale,
        playing: Boolean,
    ): CoreResponse.VideoAttached = bgVideoLock.withLock {
        val width = maxWidth.coerceIn(64, VIDEO_MAX_DIMENSION)
        val height = maxHeight.coerceIn(64, VIDEO_MAX_DIMENSION)
        stopBackgroundVideoLocked()
        check(!owner.closed.load() && !shuttingDown.load()) { "Client disconnected before background video attach" }
        val engine = withContext(coreMain) { runtime.playback.session.engine.activeEngine }
            ?: error("No player engine available for background video")
        val deck = engine.createDeck(
            PlayerDeckConfig(
                requireHls = url.contains(".m3u8", ignoreCase = true),
                audioOnly = false,
                enableCache = true,
            ),
        )
        bgVideoDeck = deck
        bgVideoOwnerClient = owner
        bgVideoPlaying = playing
        try {
            deck.muted = true
            deck.setVolume(0.0)
            val loadResult = deck.load(
                source = PlayableSource.Http(uri = url, headers = headers),
                playWhenReady = playing,
                uriOverride = url,
            )
            loadResult.getOrThrow()
            bgVideoLoopJob = scope.launch {
                deck.state.collect { state ->
                    if (state.status == PlayerMediaStatus.Ended && bgVideoPlaying) {
                        deck.seekTo(0L)
                        deck.play()
                    }
                }
            }
            val directShm = deck.attachDirectVideoShm(width, height, scale)
            if (directShm != null) {
                bgVideoDirectAttached = true
                CoreResponse.VideoAttached(shmName = directShm.shmName, sizeBytes = directShm.sizeBytes)
            } else {
                val maxBytes = width * height * 4
                val shmName = "echo_bgvideo_${coreCurrentPid()}_${nextRelayId.fetchAndAdd(1L)}"
                val writer = createCoreShmVideoWriter(shmName, maxBytes)
                    ?: error("Could not allocate shared memory background video buffer")
                bgVideoShmWriter = writer
                bgVideoStreamJob = scope.launch {
                    runFixedDeckVideoCaptureLoop(owner, deck, writer, width, height, scale)
                }
                CoreResponse.VideoAttached(shmName = writer.name, sizeBytes = writer.capacityBytes)
            }
        } catch (t: Throwable) {
            withContext(NonCancellable) { stopBackgroundVideoLocked() }
            throw t
        }
    }

    private suspend fun setBackgroundVideoPlaying(
        client: CoreClientSession,
        playing: Boolean,
    ) = bgVideoLock.withLock {
        if (bgVideoOwnerClient !== client) return@withLock
        bgVideoPlaying = playing
        val deck = bgVideoDeck ?: return@withLock
        if (playing) {
            if (deck.state.value.status == PlayerMediaStatus.Ended) {
                deck.seekTo(0L)
            }
            deck.play()
        } else {
            deck.pause()
        }
    }

    private suspend fun stopBackgroundVideoIfOwner(
        client: CoreClientSession,
        allowUnowned: Boolean = true,
    ) = bgVideoLock.withLock {
        val matches = bgVideoOwnerClient === client || (allowUnowned && bgVideoOwnerClient == null)
        if (matches) stopBackgroundVideoLocked()
    }

    private suspend fun stopBackgroundVideoCapture() = bgVideoLock.withLock {
        stopBackgroundVideoLocked()
    }

    private suspend fun stopBackgroundVideoLocked() {
        val loopJob = bgVideoLoopJob.also { bgVideoLoopJob = null }
        val streamJob = bgVideoStreamJob.also { bgVideoStreamJob = null }
        val writer = bgVideoShmWriter.also { bgVideoShmWriter = null }
        val deck = bgVideoDeck.also { bgVideoDeck = null }
        val hadDirect = bgVideoDirectAttached.also { bgVideoDirectAttached = false }
        bgVideoOwnerClient = null
        loopJob?.cancelAndJoin()
        streamJob?.cancelAndJoin()
        closeQuietly { writer?.close() }
        if (deck != null) {
            if (hadDirect) runCatchingNonCancellation { deck.detachDirectVideoShm() }
            runCatchingNonCancellation { deck.stop() }
            closeQuietly { deck.close() }
        }
    }

    private suspend fun runFixedDeckVideoCaptureLoop(
        owner: CoreClientSession,
        deck: PlayerDeck,
        writer: CoreShmVideoWriter,
        width: Int,
        height: Int,
        scale: VideoScale,
    ) {
        val buffer = ByteArray(width * height * 4)
        val stride = width * 4
        val capture = deck.createVideoFrameCapture() ?: return
        try {
            while (scope.isActive && !owner.closed.load() && !shuttingDown.load()) {
                if (attachedUiFlow.value === owner && !uiForegroundFlow.value) {
                    uiForegroundFlow.first { it || owner.closed.load() || attachedUiFlow.value !== owner }
                    continue
                }
                val rendered = buffer.usePinned { pinned ->
                    capture.renderFrameBgra(
                        pixels = pinned.addressOf(0),
                        width = width,
                        height = height,
                        stride = stride,
                        scale = scale,
                    )
                }
                if (rendered) {
                    writer.publishFrame(width, height, stride, buffer)
                }
                delay(VIDEO_FRAME_INTERVAL_MS.milliseconds)
            }
        } finally {
            closeQuietly { capture.close() }
        }
    }

    private suspend fun runVideoCaptureLoop(
        owner: CoreClientSession,
        writer: CoreShmVideoWriter,
        width: Int,
        height: Int,
        scale: VideoScale,
    ) {
        val buffer = ByteArray(width * height * 4)
        val stride = width * 4
        var boundDeck: PlayerDeck? = null
        var capture: PlatformVideoFrameCapture? = null
        try {
            while (scope.isActive && !owner.closed.load() && !shuttingDown.load()) {
                if (attachedUiFlow.value === owner && !uiForegroundFlow.value) {
                    uiForegroundFlow.first { it || owner.closed.load() || attachedUiFlow.value !== owner }
                    continue
                }
                val activeDeck = withContext(coreMain) { runtime.playback.session.engine.activePlayerDeck }
                if (activeDeck !== boundDeck) {
                    closeQuietly { capture?.close() }
                    capture = activeDeck?.createVideoFrameCapture()
                    boundDeck = activeDeck
                }
                val activeCapture = capture
                if (activeCapture != null) {
                    val rendered = buffer.usePinned { pinned ->
                        activeCapture.renderFrameBgra(
                            pixels = pinned.addressOf(0),
                            width = width,
                            height = height,
                            stride = stride,
                            scale = scale,
                        )
                    }
                    if (rendered) {
                        writer.publishFrame(width, height, stride, buffer)
                    }
                }
                delay(VIDEO_FRAME_INTERVAL_MS.milliseconds)
            }
        } finally {
            closeQuietly { capture?.close() }
        }
    }

    private suspend fun relayDeleteWebViewProfileToUi(profileId: String) {
        val ui = attachedUiFlow.value
        val sent = ui != null && ui.trySend(CoreWireMessage.Event(CoreEvent.DeleteWebViewProfile(profileId)))
        if (!sent) {
            pendingDeletedProfilesLock.withLock {
                pendingDeletedProfiles.add(profileId)
            }
        }
    }

    private suspend fun flushPendingDeletedWebViewProfiles(client: CoreClientSession) {
        val profiles = pendingDeletedProfilesLock.withLock {
            pendingDeletedProfiles.toList().also { pendingDeletedProfiles.clear() }
        }
        for (profileId in profiles) {
            if (!client.trySend(CoreWireMessage.Event(CoreEvent.DeleteWebViewProfile(profileId)))) {
                pendingDeletedProfilesLock.withLock { pendingDeletedProfiles.add(profileId) }
            }
        }
    }

    private suspend fun relayWebViewToUi(extensionId: String, task: WebViewTask): WebViewResult {
        val client = findOrSpawnUiRelayClient()
            ?: throw EchoError.Custom("display_required", "Display required to open WebView").asException()
        val requestId = nextRelayId.fetchAndAdd(1L)
        val deferred = CompletableDeferred<WebViewResult>()
        val timeout = if (task.interactive) WEBVIEW_INTERACTIVE_RELAY_TIMEOUT else WEBVIEW_BACKGROUND_RELAY_TIMEOUT
        pendingWebViewsLock.withLock {
            pendingWebViews[requestId] = PendingRelay(client.id, deferred)
        }
        return try {
            val sent = client.trySend(
                CoreWireMessage.Event(CoreEvent.WebViewRequested(requestId, extensionId, task)),
            )
            if (!sent) {
                throw EchoError.Custom("webview_unavailable", "Echo UI disconnected").asException()
            }
            withTimeoutOrNull(timeout) { deferred.await() }
                ?: throw EchoError.Custom("webview_timeout", "Timed out waiting for WebView").asException()
        } finally {
            withContext(NonCancellable) {
                pendingWebViewsLock.withLock { pendingWebViews.remove(requestId) }
            }
        }
    }

    private suspend fun relayPickFolderToUi(
        extensionId: String,
        title: String?,
        initialPath: String?,
    ): String? {
        val client = findOrSpawnUiRelayClient()
            ?: throw EchoError.Custom(
                "display_required",
                "Display required to open native folder picker (use CLI add-folder <path> in headless mode)",
            ).asException()
        val requestId = nextRelayId.fetchAndAdd(1L)
        val deferred = CompletableDeferred<String?>()
        pendingFolderPickersLock.withLock {
            pendingFolderPickers[requestId] = PendingRelay(client.id, deferred)
        }
        return try {
            val sent = client.trySend(
                CoreWireMessage.Event(CoreEvent.PickFolderRequested(requestId, extensionId, title, initialPath)),
            )
            if (!sent) {
                throw EchoError.Custom("picker_unavailable", "Echo UI disconnected").asException()
            }
            withTimeoutOrNull(FOLDER_PICKER_RELAY_TIMEOUT) { deferred.await() }
        } finally {
            withContext(NonCancellable) {
                pendingFolderPickersLock.withLock { pendingFolderPickers.remove(requestId) }
            }
        }
    }

    private suspend fun relaySnackbarToUi(
        extensionId: String,
        text: String,
        actionLabel: String?,
    ): Boolean {
        val client = attachedUiFlow.value ?: cliSubscribersFlow.value.firstOrNull() ?: return false
        val messageId = nextRelayId.fetchAndAdd(1L)
        val deferred = CompletableDeferred<Boolean>()
        pendingSnackbarsLock.withLock {
            pendingSnackbars[messageId] = PendingRelay(client.id, deferred)
        }
        return try {
            val sent = client.trySend(
                CoreWireMessage.Event(CoreEvent.SnackbarRequested(messageId, extensionId, text, actionLabel)),
            )
            if (!sent) return false
            withTimeoutOrNull(SNACKBAR_RELAY_TIMEOUT) { deferred.await() } ?: false
        } finally {
            withContext(NonCancellable) {
                pendingSnackbarsLock.withLock { pendingSnackbars.remove(messageId) }
            }
        }
    }

    private suspend fun completePendingWebView(reply: CoreRequest.WebViewReply) {
        val entry = pendingWebViewsLock.withLock { pendingWebViews.remove(reply.requestId) } ?: return
        val deferred = entry.deferred
        when {
            reply.ok && reply.result != null -> deferred.complete(reply.result)
            reply.cancelled -> deferred.completeExceptionally(
                EchoError.Custom("cancelled", "Authentication WebView cancelled by user").asException(),
            )
            else -> deferred.completeExceptionally(
                EchoError.Custom("webview_error", reply.errorMessage ?: "Embedded WebView failed").asException(),
            )
        }
    }

    private suspend fun completePendingSnackbar(reply: CoreRequest.SnackbarReply) {
        val entry = pendingSnackbarsLock.withLock { pendingSnackbars.remove(reply.messageId) } ?: return
        entry.deferred.complete(reply.actionClicked)
    }

    private suspend fun completePendingFolderPicker(reply: CoreRequest.PickFolderReply) {
        val entry = pendingFolderPickersLock.withLock { pendingFolderPickers.remove(reply.requestId) } ?: return
        val deferred = entry.deferred
        when {
            reply.errorMessage != null -> deferred.completeExceptionally(
                EchoError.Custom("picker_error", reply.errorMessage).asException(),
            )
            reply.cancelled -> deferred.complete(null)
            else -> deferred.complete(reply.path)
        }
    }

    private suspend fun failPendingRelaysForClient(clientId: Long) {
        val webViews = removeRelaysForClient(pendingWebViewsLock, pendingWebViews, clientId)
        val err = EchoError.Custom("cancelled", "Echo UI closed before WebView completed").asException()
        webViews.forEach { it.completeExceptionally(err) }

        val snackbars = removeRelaysForClient(pendingSnackbarsLock, pendingSnackbars, clientId)
        snackbars.forEach { it.complete(false) }

        val pickers = removeRelaysForClient(pendingFolderPickersLock, pendingFolderPickers, clientId)
        pickers.forEach { it.complete(null) }
    }

    private suspend fun <T> removeRelaysForClient(
        lock: Mutex,
        map: MutableMap<Long, PendingRelay<T>>,
        clientId: Long,
    ): List<CompletableDeferred<T>> = lock.withLock {
        val removed = mutableListOf<CompletableDeferred<T>>()
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
            val relay = iter.next().value
            if (relay.ownerClientId == clientId) {
                removed += relay.deferred
                iter.remove()
            }
        }
        removed
    }

    private suspend fun cancelAllPendingRelays() {
        val webViews = pendingWebViewsLock.withLock {
            pendingWebViews.values.map { it.deferred }.also { pendingWebViews.clear() }
        }
        val cancel = CancellationException("Echo Core shut down")
        webViews.forEach { it.completeExceptionally(cancel) }
        val snackbars = pendingSnackbarsLock.withLock {
            pendingSnackbars.values.map { it.deferred }.also { pendingSnackbars.clear() }
        }
        snackbars.forEach { it.complete(false) }
        val pickers = pendingFolderPickersLock.withLock {
            pendingFolderPickers.values.map { it.deferred }.also { pendingFolderPickers.clear() }
        }
        pickers.forEach { it.completeExceptionally(cancel) }
        val cliReplies = cliSessionLock.withLock {
            activeCliClientByExtension.clear()
            pendingCliReplies.values.map { it.second }.also { pendingCliReplies.clear() }
        }
        cliReplies.forEach { it.completeExceptionally(cancel) }
    }

    private suspend fun handleInvokeCliCommand(
        client: CoreClientSession,
        req: CoreRequest.ExtInvokeCliCommand,
    ): CoreResponse.CliCommandResultResponse {
        val ext = runtime.extensions.getExtensionSnapshot(req.extensionId)
            ?: runtime.extensions.get(req.extensionId)
            ?: throw EchoError.Custom("extension-not-found", "Extension '${req.extensionId}' is not installed").asException()
        val handle = ext.handle
            ?: throw EchoError.Custom("extension-not-loaded", "Extension '${req.extensionId}' is not loaded").asException()
        val previous = cliSessionLock.withLock {
            val prev = activeCliClientByExtension[req.extensionId]
            activeCliClientByExtension[req.extensionId] = client
            prev
        }
        return try {
            val result = handle.invokeCliCommand(req.input)
            CoreResponse.CliCommandResultResponse(result)
        } finally {
            withContext(NonCancellable) {
                restoreActiveCliClient(req.extensionId, client, previous)
            }
        }
    }

    private suspend fun restoreActiveCliClient(
        extensionId: String,
        client: CoreClientSession,
        previous: CoreClientSession?,
    ) = cliSessionLock.withLock {
        if (activeCliClientByExtension[extensionId] !== client) return@withLock
        if (previous != null) {
            activeCliClientByExtension[extensionId] = previous
        } else {
            activeCliClientByExtension.remove(extensionId)
        }
    }

    private suspend fun completePendingCliReply(reply: CoreRequest.CliSessionReply) {
        val entry = cliSessionLock.withLock { pendingCliReplies.remove(reply.requestId) } ?: return
        entry.second.complete(reply)
    }

    private suspend fun failPendingCliRepliesForClient(client: CoreClientSession) {
        val toCancel = cliSessionLock.withLock {
            activeCliClientByExtension.entries.removeAll { it.value === client }
            val matchingIds = pendingCliReplies.entries
                .filter { it.value.first === client }
                .map { it.key }
            matchingIds.mapNotNull { pendingCliReplies.remove(it)?.second }
        }
        toCancel.forEach { deferred ->
            deferred.complete(CoreRequest.CliSessionReply(requestId = 0L, cancelled = true))
        }
    }

    private inner class CoreRelayedCliSession(
        private val extensionId: String,
    ) : EchoCliSession {
        private suspend fun currentClient(): CoreClientSession? = cliSessionLock.withLock {
            activeCliClientByExtension[extensionId]
        }

        override suspend fun println(text: String) {
            currentClient()?.trySend(
                CoreWireMessage.Event(CoreEvent.CliSessionOutput(extensionId, text, isError = false)),
            )
        }

        override suspend fun error(text: String) {
            currentClient()?.trySend(
                CoreWireMessage.Event(CoreEvent.CliSessionOutput(extensionId, text, isError = true)),
            )
        }

        override suspend fun prompt(label: String, default: String?, secret: Boolean): String? {
            val reply = awaitClientReply { requestId ->
                CoreEvent.CliSessionPrompt(requestId, extensionId, label, default, secret)
            } ?: return NonInteractiveEchoCliSession.prompt(label, default, secret)
            return if (reply.cancelled) null else (reply.textValue ?: default)
        }

        override suspend fun confirm(message: String, default: Boolean): Boolean {
            val reply = awaitClientReply { requestId ->
                CoreEvent.CliSessionConfirm(requestId, extensionId, message, default)
            } ?: return NonInteractiveEchoCliSession.confirm(message, default)
            return if (reply.cancelled) default else reply.boolValue
        }

        override suspend fun choose(title: String, options: List<CliChoiceOption>): String? {
            if (options.isEmpty()) return null
            val reply = awaitClientReply { requestId ->
                CoreEvent.CliSessionChoose(requestId, extensionId, title, options)
            } ?: return NonInteractiveEchoCliSession.choose(title, options)
            return if (reply.cancelled) null else reply.textValue
        }

        private suspend fun awaitClientReply(
            buildEvent: (Long) -> CoreEvent,
        ): CoreRequest.CliSessionReply? {
            val client = currentClient() ?: return null
            val requestId = nextRelayId.fetchAndAdd(1L)
            val deferred = CompletableDeferred<CoreRequest.CliSessionReply>()
            cliSessionLock.withLock {
                pendingCliReplies[requestId] = client to deferred
            }
            if (!client.trySend(CoreWireMessage.Event(buildEvent(requestId)))) {
                cliSessionLock.withLock { pendingCliReplies.remove(requestId) }
                return null
            }
            return try {
                deferred.await()
            } finally {
                withContext(NonCancellable) {
                    cliSessionLock.withLock { pendingCliReplies.remove(requestId) }
                }
            }
        }
    }

    private suspend fun findOrSpawnUiRelayClient(): CoreClientSession? {
        attachedUiFlow.value?.let { return it }
        cliSubscribersFlow.value.firstOrNull { it.canRenderUi }?.let { return it }
        if (!coreHasGraphicalDisplay()) return null
        if (!spawnUiChild()) return null
        return withTimeoutOrNull(15.seconds) {
            attachedUiFlow.first { it != null }
        }
    }

    private fun handleTrayToggleWindow() {
        val current = attachedUiFlow.value
        current?.trySend(CoreWireMessage.Event(CoreEvent.HideWindow)) ?: spawnUiChild()
    }

    private fun wakeAttachedUiOnly(openUrl: String?, playFiles: List<String>): Boolean {
        val current = attachedUiFlow.value ?: return false
        return current.trySend(CoreWireMessage.Event(CoreEvent.ShowWindow(openUrl, playFiles)))
    }

    private fun spawnUiChild(): Boolean {
        val exe = coreResolveSiblingExecutablePath(uiExecutableFileName) ?: return false
        return coreSpawnDetached(exe, listOf(ECHO_UI_CHILD_ARG))
    }

    private fun requestShutdown() {
        if (shuttingDown.compareAndSet(expectedValue = false, newValue = true)) {
            activeLockInfo?.let(::deleteCoreLockIfMatches)
            closeQuietly { activeServerSocket?.close() }
            shutdownSignal.complete(Unit)
        }
    }
}

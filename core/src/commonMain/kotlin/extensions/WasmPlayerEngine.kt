@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.playback.DirectShmVideoHandle
import dev.brahmkshatriya.echo.app.playback.PlayableSource
import dev.brahmkshatriya.echo.app.playback.PlayerAudioAnalyzer
import dev.brahmkshatriya.echo.app.playback.PlayerAudioAnalyzerConfig
import dev.brahmkshatriya.echo.app.playback.PlayerAudioFrame
import dev.brahmkshatriya.echo.app.playback.PlayerAudioStreamInfo
import dev.brahmkshatriya.echo.app.playback.PlayerDeck
import dev.brahmkshatriya.echo.app.playback.PlayerDeckConfig
import dev.brahmkshatriya.echo.app.playback.PlayerDeckEvent
import dev.brahmkshatriya.echo.app.playback.PlayerDeckState
import dev.brahmkshatriya.echo.app.playback.PlayerEngine
import dev.brahmkshatriya.echo.app.playback.PlayerEngineCapabilities
import dev.brahmkshatriya.echo.app.playback.PlayerMediaStatus
import dev.brahmkshatriya.echo.app.playback.VideoScale
import dev.brahmkshatriya.echo.host.EchoNativeDriverHost
import dev.brahmkshatriya.echo.host.HostRawStreamProxy
import dev.brahmkshatriya.echo.host.createHostRawStreamProxy
import dev.brahmkshatriya.echo.models.EchoPlayerAudioStreamInfo
import dev.brahmkshatriya.echo.models.EchoPlayerCapabilities
import dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig
import dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
import dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerDeckState
import dev.brahmkshatriya.echo.models.EchoPlayerEngineDescriptor
import dev.brahmkshatriya.echo.models.EchoPlayerMediaStatus
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.milliseconds

private const val ACTIVE_POLL_INTERVAL_MS = 120L
private const val PAUSED_POLL_INTERVAL_MS = 1_000L
private const val IDLE_POLL_INTERVAL_MS = 2_000L
private const val MAX_CONSECUTIVE_POLL_ERRORS = 5

/**
 * [PlayerEngine] adapter backed by any universal `.ewasm` extension registering `player(...)`.
 *
 * Control-plane commands execute through the Wasm extension (applying settings, headers, and
 * lifecycle logic), while high-rate state polling, SHM/Surface video, and audio FFT analysis bind
 * directly to the bundled [EchoNativeDriverHost] whenever `nativeDriverDeckId` is returned.
 */
class WasmPlayerEngine(
    private val handle: EchoExtensionHandle,
    descriptor: EchoPlayerEngineDescriptor,
) : PlayerEngine {
    override val id: String = descriptor.id
    override val name: String = descriptor.name
    override val capabilities: PlayerEngineCapabilities = descriptor.capabilities.toAppCapabilities()

    override fun createDeck(config: PlayerDeckConfig): PlayerDeck =
        WasmPlayerDeck(
            handle = handle,
            initialCapabilities = capabilities,
            config = config,
        )
}

class WasmPlayerDeck(
    private val handle: EchoExtensionHandle,
    initialCapabilities: PlayerEngineCapabilities,
    private val config: PlayerDeckConfig,
) : PlayerDeck {
    private class DeckCommand(
        val generation: Long = 0L,
        val run: suspend (EchoPlayerDeckCreated) -> Unit,
        val onAbort: (Throwable) -> Unit = {},
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile
    private var extensionPin: AutoCloseable? = handle.pinActive()
    @Volatile
    private var driverPin: AutoCloseable? = handle.pinDriverHost()
    private val deckCreateLock = Mutex()
    private val rawStreamProxyLock = Mutex()
    private val createInFlight = AtomicBoolean(false)
    @Volatile
    private var createdDeck: EchoPlayerDeckCreated? = null
    @Volatile
    private var initFailure: Throwable? = null
    @Volatile
    private var rawStreamProxy: HostRawStreamProxy? = null
    private val deckCreated = CompletableDeferred<EchoPlayerDeckCreated>()
    private val commands = Channel<DeckCommand>(Channel.UNLIMITED)
    private val pollWake = Channel<Unit>(Channel.CONFLATED)
    private val _state = MutableStateFlow(PlayerDeckState())
    private val _events = MutableSharedFlow<PlayerDeckEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val closed = AtomicBoolean(false)
    private val commandGen = AtomicLong(0L)
    private val lastAppliedCommandGen = AtomicLong(0L)

    @Volatile
    private var resolvedCapabilities: PlayerEngineCapabilities = initialCapabilities

    @Volatile
    private var localVolume: Double = 100.0

    @Volatile
    private var localMuted: Boolean = false

    @Volatile
    private var localSpeed: Double = 1.0

    override val capabilities: PlayerEngineCapabilities
        get() = resolvedCapabilities

    override val state: StateFlow<PlayerDeckState> = _state.asStateFlow()
    override val events: SharedFlow<PlayerDeckEvent> = _events.asSharedFlow()

    val activeDriverHost: EchoNativeDriverHost?
        get() = handle.driverHost

    @OptIn(ExperimentalCoroutinesApi::class)
    val createdNativeDriverDeckId: String?
        get() = if (deckCreated.isCompleted && !deckCreated.isCancelled) {
            runCatching { deckCreated.getCompleted().nativeDriverDeckId }.getOrNull()
        } else {
            null
        }

    init {
        scope.launch {
            initializeAndProcessCommands()
        }
    }

    private suspend fun initializeAndProcessCommands() {
        var abortCause: Throwable = IllegalStateException("Deck command channel closed")
        try {
            val created = createDeckSerialized() ?: return
            resolvedCapabilities = created.capabilities.toAppCapabilities()
            if (created.directControl && created.nativeDriverDeckId != null && handle.driverHost != null) {
                releaseExtensionPin()
            }
            deckCreated.complete(created)
            val driverDeckId = created.nativeDriverDeckId
            val driver = handle.driverHost
            val pushFlow = if (driverDeckId != null && driver != null) {
                driver.observeDeckUpdatesDirect(driverDeckId)
            } else {
                null
            }
            if (pushFlow != null && driverDeckId != null && driver != null) {
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    runStatePushLoop(driverDeckId, driver, pushFlow)
                }
            } else {
                scope.launch { runStatePollLoop(created) }
            }
            processCommandsLoop(created)
        } catch (c: CancellationException) {
            abortCause = c
            throw c
        } catch (t: Throwable) {
            abortCause = t
            if (!closed.load()) {
                val msg = t.message ?: "Player deck command loop failed"
                _events.tryEmit(PlayerDeckEvent.Error(code = "deck-loop-failed", message = msg))
            }
        } finally {
            drainAndAbortCommands(initFailure ?: abortCause)
        }
    }

    private suspend fun createDeckSerialized(): EchoPlayerDeckCreated? {
        val shouldStart = deckCreateLock.withLock {
            if (closed.load()) {
                false
            } else {
                createInFlight.store(true)
                true
            }
        }
        if (!shouldStart) {
            releasePins()
            deckCreated.cancel(CancellationException("Deck closed before creation"))
            return null
        }
        var created: EchoPlayerDeckCreated? = null
        var failure: Throwable? = null
        try {
            created = handle.playerCreateDeck(
                EchoPlayerDeckConfig(
                    requireHls = config.requireHls,
                    audioOnly = config.audioOnly,
                    enableCache = config.enableCache,
                ),
            )
        } catch (ce: CancellationException) {
            finishCreateDeck(created = null, failure = ce)
            throw ce
        } catch (t: Throwable) {
            failure = t
        }
        return finishCreateDeck(created, failure)
    }

    private suspend fun finishCreateDeck(
        created: EchoPlayerDeckCreated?,
        failure: Throwable?,
    ): EchoPlayerDeckCreated? {
        val closedDuringCreate = withContext(NonCancellable) {
            deckCreateLock.withLock {
                createInFlight.store(false)
                if (closed.load()) {
                    true
                } else {
                    if (created != null) createdDeck = created
                    false
                }
            }
        }
        if (closedDuringCreate) {
            withContext(NonCancellable) {
                if (created != null) closeDeckRemote(created)
                releasePins()
            }
            val cause = failure as? CancellationException ?: CancellationException("Deck closed during creation")
            deckCreated.cancel(cause)
            if (failure is CancellationException) throw failure
            return null
        }
        if (failure != null) {
            releasePins()
            if (failure is CancellationException) {
                deckCreated.cancel(failure)
                throw failure
            }
            initFailure = failure
            deckCreated.completeExceptionally(failure)
            val msg = failure.message ?: "Failed to create player deck"
            _state.value = _state.value.copy(
                status = PlayerMediaStatus.Released,
                errorMessage = msg,
                errorCause = failure,
            )
            _events.tryEmit(PlayerDeckEvent.Error(code = "deck-init-failed", message = msg))
            return null
        }
        return created
    }

    private suspend fun processCommandsLoop(created: EchoPlayerDeckCreated) {
        for (command in commands) {
            if (closed.load()) {
                abortCommandQuietly(command, IllegalStateException("Deck is closed"))
                break
            }
            try {
                command.run(created)
            } catch (c: CancellationException) {
                abortCommandQuietly(command, c)
                throw c
            } catch (t: Throwable) {
                abortCommandQuietly(command, t)
                val msg = t.message ?: "Player command failed"
                _events.tryEmit(PlayerDeckEvent.Error(code = "deck-command-failed", message = msg))
            } finally {
                if (command.generation > 0L) {
                    advanceAppliedCommandGen(command.generation)
                    pollWake.trySend(Unit)
                }
            }
        }
    }

    private suspend fun runStatePushLoop(
        driverDeckId: String,
        driver: EchoNativeDriverHost,
        pushFlow: Flow<EchoPlayerDeckPollResult>,
    ) {
        val syncJob = scope.launch {
            pollOnceDirect(driverDeckId, driver)
            runCommandConfirmSyncLoop(driverDeckId, driver)
        }
        try {
            pushFlow.collect { pushed ->
                applyPushedDeckState(pushed)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (err: Throwable) {
            handlePollFailure(err, MAX_CONSECUTIVE_POLL_ERRORS)
        } finally {
            syncJob.cancel()
        }
    }

    private suspend fun runCommandConfirmSyncLoop(
        driverDeckId: String,
        driver: EchoNativeDriverHost,
    ) {
        for (signal in pollWake) {
            if (!scope.isActive || closed.load()) break
            pollOnceDirect(driverDeckId, driver)
        }
    }

    private suspend fun pollOnceDirect(
        driverDeckId: String,
        driver: EchoNativeDriverHost,
    ) {
        val genBeforePoll = commandGen.load()
        val polled = runCatchingNonCancellation {
            driver.pollDeckStateDirect(driverDeckId)
        }.getOrNull() ?: return
        applyPolledDeckState(polled, genBeforePoll)
    }

    private suspend fun applyPushedDeckState(pushed: EchoPlayerDeckPollResult) {
        val commandIdle = lastAppliedCommandGen.load() >= commandGen.load()
        if (commandIdle) {
            _state.value = pushed.state.toAppState()
        } else {
            pollWake.trySend(Unit)
        }
        for (evt in pushed.events) {
            _events.emit(evt.toAppEvent())
        }
    }

    private suspend fun runStatePollLoop(created: EchoPlayerDeckCreated) {
        val driverDeckId = created.nativeDriverDeckId
        var consecutiveErrors = 0
        while (scope.isActive && !closed.load()) {
            val genBeforePoll = commandGen.load()
            val result = runCatchingNonCancellation {
                val driver = handle.driverHost
                if (driverDeckId != null && driver != null) {
                    driver.pollDeckStateDirect(driverDeckId)
                } else {
                    handle.playerPollState(created.deckId)
                }
            }
            val polled = result.getOrNull()
            if (polled != null) {
                consecutiveErrors = 0
                applyPolledDeckState(polled, genBeforePoll)
            } else {
                val err = result.exceptionOrNull()
                if (err != null && handlePollFailure(err, ++consecutiveErrors)) {
                    break
                }
            }
            awaitNextPollTick()
        }
    }

    private suspend fun applyPolledDeckState(
        polled: EchoPlayerDeckPollResult,
        genBeforePoll: Long,
    ) {
        val staleForCommand = genBeforePoll != commandGen.load() || lastAppliedCommandGen.load() < genBeforePoll
        if (!staleForCommand) {
            _state.value = polled.state.toAppState()
        }
        for (evt in polled.events) {
            _events.emit(evt.toAppEvent())
        }
    }

    private fun handlePollFailure(err: Throwable, consecutiveErrors: Int): Boolean {
        if (closed.load()) return true
        val fatal = isFatalDeckPollError(err) || consecutiveErrors >= MAX_CONSECUTIVE_POLL_ERRORS
        if (!fatal) return false
        val msg = err.message ?: "Player engine disconnected unexpectedly"
        _state.value = _state.value.copy(
            status = PlayerMediaStatus.Error,
            playWhenReady = false,
            isBuffering = false,
            errorMessage = msg,
            errorCause = err,
        )
        _events.tryEmit(PlayerDeckEvent.Error(code = "driver-disconnected", message = msg))
        return true
    }

    private fun isFatalDeckPollError(err: Throwable): Boolean {
        val msg = err.message.orEmpty()
        return ("Unknown" in msg && "deck" in msg) ||
            "disconnected" in msg ||
            "Broken pipe" in msg ||
            "terminated" in msg ||
            "EOF" in msg
    }

    private suspend fun awaitNextPollTick() {
        val current = _state.value
        val active = current.isPlaying || current.isBuffering || current.status == PlayerMediaStatus.Opening
        val waitMs = when {
            active -> ACTIVE_POLL_INTERVAL_MS
            current.status == PlayerMediaStatus.Ready && !current.playWhenReady -> PAUSED_POLL_INTERVAL_MS
            else -> IDLE_POLL_INTERVAL_MS
        }
        withTimeoutOrNull(waitMs.milliseconds) {
            pollWake.receiveCatching()
        }
    }

    private fun advanceAppliedCommandGen(gen: Long) {
        while (true) {
            val current = lastAppliedCommandGen.load()
            if (gen <= current) return
            if (lastAppliedCommandGen.compareAndSet(current, gen)) return
        }
    }

    private fun releasePins() {
        releaseExtensionPin()
        releaseDriverPin()
    }

    private fun releaseExtensionPin() {
        val pin = extensionPin
        extensionPin = null
        pin?.close()
    }

    private fun releaseDriverPin() {
        val pin = driverPin
        driverPin = null
        pin?.close()
    }

    private suspend fun closeDeckRemote(created: EchoPlayerDeckCreated) {
        runCatchingNonCancellation {
            created.nativeDriverDeckId?.let { handle.driverHost?.detachVideoShmDirect(it) }
        }
        runCatchingNonCancellation {
            runDeckCommand(
                created = created,
                direct = { driver, id -> driver.closeDeckDirect(id) },
                fallback = { handle.playerCloseDeck(created.deckId) },
            )
        }
    }

    private fun drainAndAbortCommands(cause: Throwable) {
        commands.close()
        pollWake.close()
        while (true) {
            val pending = commands.tryReceive().getOrNull() ?: break
            abortCommandQuietly(pending, cause)
        }
    }

    private fun abortCommandQuietly(command: DeckCommand, cause: Throwable) {
        try {
            command.onAbort(cause)
        } catch (_: Throwable) {
        }
    }

    private suspend inline fun runDeckCommand(
        created: EchoPlayerDeckCreated,
        direct: suspend (EchoNativeDriverHost, String) -> Boolean,
        fallback: suspend () -> Unit,
    ) {
        val driverDeckId = created.nativeDriverDeckId
        val driver = handle.driverHost
        if (created.directControl && driverDeckId != null && driver != null && direct(driver, driverDeckId)) {
            return
        }
        fallback()
    }

    override suspend fun load(
        source: PlayableSource,
        playWhenReady: Boolean,
        uriOverride: String?,
    ): Result<Unit> {
        if (closed.load()) return Result.failure(IllegalStateException("Deck is closed"))
        val gen = commandGen.addAndFetch(1L)
        return enqueueAwaited(generation = gen) { created ->
            val res = runCatchingNonCancellation {
                rawStreamProxy?.clearDeck(created.deckId)
                val wireSource = resolveWirePlayerSource(created.deckId, source)
                    ?: throw UnsupportedOperationException("Unsupported media source for Wasm player deck")
                runDeckCommand(
                    created = created,
                    direct = { driver, id -> driver.loadDeckDirect(id, wireSource, playWhenReady, uriOverride) },
                    fallback = { handle.playerLoad(created.deckId, wireSource, playWhenReady, uriOverride) },
                )
            }
            res.onFailure { err ->
                _state.value = _state.value.copy(
                    status = PlayerMediaStatus.Error,
                    errorMessage = err.message,
                    errorCause = err,
                )
            }
            res
        }
    }

    private suspend fun getOrCreateRawStreamProxy(): HostRawStreamProxy = rawStreamProxyLock.withLock {
        rawStreamProxy?.let { return@withLock it }
        createHostRawStreamProxy()?.also { rawStreamProxy = it }
            ?: throw UnsupportedOperationException("Raw byte stream proxy is not supported on this platform")
    }

    private suspend fun closeRawStreamProxyAsync() {
        val proxy = rawStreamProxyLock.withLock {
            rawStreamProxy.also { rawStreamProxy = null }
        }
        if (proxy != null) {
            runCatchingNonCancellation { proxy.closeAsync() }
        }
    }

    private suspend fun resolveWirePlayerSource(
        deckId: String,
        source: PlayableSource,
    ): EchoPlayerSource? = when (source) {
        is PlayableSource.Http -> EchoPlayerSource.Http(
            uri = source.uri,
            headers = source.headers,
            method = source.method,
            mimeType = source.mimeType,
            format = source.format,
            isLive = source.isLive,
            drm = source.drm,
            replayGain = source.replayGain,
            proxyUrl = source.proxyUrl,
        )
        is PlayableSource.LocalFile -> EchoPlayerSource.LocalFile(
            path = source.path,
            mimeType = source.mimeType,
            replayGain = source.replayGain,
        )
        is PlayableSource.Merged -> {
            val a = resolveWirePlayerSource(deckId, source.audio)
            val v = resolveWirePlayerSource(deckId, source.video)
            if (a != null && v != null) EchoPlayerSource.Merged(a, v) else null
        }
        is PlayableSource.Raw -> {
            val proxyUrl = getOrCreateRawStreamProxy().register(
                deckId = deckId,
                stream = source.stream,
                mimeType = source.mimeType,
            )
            EchoPlayerSource.Raw(
                proxyUrl = proxyUrl,
                mimeType = source.mimeType,
                contentLength = source.stream.contentLength,
                seekable = source.stream.seekable,
                replayGain = source.replayGain,
            )
        }
    }

    override fun play(): Result<Unit> = enqueueStateCommand(
        optimistic = { it.copy(playWhenReady = true) },
        errorCode = "deck-play-failed",
    ) { created ->
        runDeckCommand(
            created = created,
            direct = { driver, id -> driver.playDeckDirect(id) },
            fallback = { handle.playerPlay(created.deckId) },
        )
    }

    override fun pause(): Result<Unit> = enqueueStateCommand(
        optimistic = { it.copy(playWhenReady = false) },
        errorCode = "deck-pause-failed",
    ) { created ->
        runDeckCommand(
            created = created,
            direct = { driver, id -> driver.pauseDeckDirect(id) },
            fallback = { handle.playerPause(created.deckId) },
        )
    }

    override fun stop(): Result<Unit> = enqueueStateCommand(
        optimistic = { it.copy(playWhenReady = false, status = PlayerMediaStatus.Idle) },
        errorCode = "deck-stop-failed",
    ) { created ->
        runDeckCommand(
            created = created,
            direct = { driver, id -> driver.stopDeckDirect(id) },
            fallback = { handle.playerStop(created.deckId) },
        )
        rawStreamProxy?.clearDeck(created.deckId)
    }

    override fun seekTo(positionMs: Long): Result<Unit> {
        if (closed.load()) return Result.failure(IllegalStateException("Deck is closed"))
        if (_state.value.seekBlockedByBuffering) {
            return Result.failure(IllegalStateException("Seek blocked while buffering"))
        }
        val clamped = positionMs.coerceAtLeast(0L)
        return enqueueStateCommand(
            optimistic = { it.copy(positionMs = clamped) },
            errorCode = "deck-seek-failed",
        ) { created ->
            runDeckCommand(
                created = created,
                direct = { driver, id -> driver.seekDeckDirect(id, clamped) },
                fallback = { handle.playerSeekTo(created.deckId, clamped) },
            )
        }
    }

    override suspend fun seekToConfirmed(positionMs: Long): Result<Unit> {
        if (closed.load()) return Result.failure(IllegalStateException("Deck is closed"))
        if (_state.value.seekBlockedByBuffering) {
            return Result.failure(IllegalStateException("Seek blocked while buffering"))
        }
        val clamped = positionMs.coerceAtLeast(0L)
        val gen = commandGen.addAndFetch(1L)
        _state.value = _state.value.copy(positionMs = clamped)
        return enqueueAwaited(generation = gen) { created ->
            runCatchingNonCancellation {
                runDeckCommand(
                    created = created,
                    direct = { driver, id -> driver.seekDeckDirect(id, clamped) },
                    fallback = { handle.playerSeekTo(created.deckId, clamped) },
                )
            }
        }
    }

    override fun setVolume(volume: Double): Result<Unit> {
        localVolume = volume
        return enqueueControl { created ->
            runDeckCommand(
                created = created,
                direct = { driver, id -> driver.setDeckVolumeDirect(id, volume) },
                fallback = { handle.playerSetVolume(created.deckId, volume) },
            )
        }
    }

    override var volume: Double
        get() = localVolume
        set(value) {
            setVolume(value)
        }

    override var muted: Boolean
        get() = localMuted
        set(value) {
            localMuted = value
            enqueueControl { created ->
                runDeckCommand(
                    created = created,
                    direct = { driver, id -> driver.setDeckMutedDirect(id, value) },
                    fallback = { handle.playerSetMuted(created.deckId, value) },
                )
            }
        }

    override var speed: Double
        get() = localSpeed
        set(value) {
            localSpeed = value
            enqueueStateCommand(
                optimistic = { it.copy(speed = value) },
                errorCode = "deck-speed-failed",
            ) { created ->
                runDeckCommand(
                    created = created,
                    direct = { driver, id -> driver.setDeckSpeedDirect(id, value) },
                    fallback = { handle.playerSetSpeed(created.deckId, value) },
                )
            }
        }

    override fun setAudioOutput(deviceId: String?): Result<Unit> = enqueueControl { created ->
        runCatchingNonCancellation {
            runDeckCommand(
                created = created,
                direct = { driver, id -> driver.setDeckAudioOutputDirect(id, deviceId) },
                fallback = { handle.playerSetAudioOutput(created.deckId, deviceId) },
            )
        }.onFailure { err ->
            val msg = err.message ?: "Could not switch audio output"
            _events.tryEmit(PlayerDeckEvent.Error(code = "audio-output-failed", message = msg))
        }
    }

    override suspend fun setAudioOutputConfirmed(deviceId: String?): Result<Unit> {
        if (closed.load()) return Result.failure(IllegalStateException("Deck is closed"))
        return enqueueAwaited(generation = 0L) { created ->
            runCatchingNonCancellation {
                runDeckCommand(
                    created = created,
                    direct = { driver, id -> driver.setDeckAudioOutputDirect(id, deviceId) },
                    fallback = { handle.playerSetAudioOutput(created.deckId, deviceId) },
                )
            }
        }
    }

    override fun bindAudioOutputs(outputs: AudioOutputs): AutoCloseable {
        var lastDeviceId: String? = null
        val job = scope.launch {
            outputs.state.collect { state ->
                val targetId = state.selectedDeviceId
                if (targetId == lastDeviceId) return@collect
                lastDeviceId = targetId
                applyAudioOutputSelection(targetId)
            }
        }
        return AutoCloseable { job.cancel() }
    }

    private suspend fun applyAudioOutputSelection(targetId: String?) {
        val result = setAudioOutputConfirmed(targetId)
        val err = result.exceptionOrNull() ?: return
        if (closed.load()) return
        val msg = err.message ?: "Could not switch audio output"
        _events.tryEmit(PlayerDeckEvent.Error(code = "audio-output-failed", message = msg))
    }

    override suspend fun attachDirectVideoShm(
        maxWidth: Int,
        maxHeight: Int,
        scale: VideoScale,
    ): DirectShmVideoHandle? {
        if (closed.load()) return null
        val created = runCatchingNonCancellation { deckCreated.await() }.getOrNull() ?: return null
        val driverDeckId = created.nativeDriverDeckId ?: return null
        val driver = handle.driverHost ?: return null
        val attached = runCatchingNonCancellation {
            driver.attachVideoShmDirect(driverDeckId, maxWidth, maxHeight, scale.name.lowercase())
        }.getOrNull() ?: return null
        return DirectShmVideoHandle(shmName = attached.shmName, sizeBytes = attached.sizeBytes)
    }

    override suspend fun detachDirectVideoShm() {
        val driverDeckId = createdNativeDriverDeckId ?: return
        val driver = handle.driverHost ?: return
        runCatchingNonCancellation { driver.detachVideoShmDirect(driverDeckId) }
    }

    suspend fun awaitNativeDriverDeckId(): String? {
        if (closed.load()) return null
        return runCatchingNonCancellation { deckCreated.await().nativeDriverDeckId }.getOrNull()
    }

    override fun createAudioAnalyzer(config: PlayerAudioAnalyzerConfig): PlayerAudioAnalyzer {
        // Enqueue activation on the serial commands channel so it runs strictly before any
        // subsequent load() on a freshly spawned deck (zero 1.4s GStreamer preroll lag).
        val activated = CompletableDeferred<Pair<EchoNativeDriverHost, String>?>()
        val command = DeckCommand(
            run = { created ->
                val driverDeckId = created.nativeDriverDeckId
                val driver = handle.driverHost
                val ok = if (driverDeckId != null && driver != null) {
                    runCatchingNonCancellation {
                        driver.setAudioAnalyzerActiveDirect(
                            driverDeckId = driverDeckId,
                            active = true,
                            fftSize = config.fftSize,
                            updateRateHz = config.updateRateHz,
                            smoothing = config.smoothing,
                        )
                    }.getOrDefault(false)
                } else {
                    false
                }
                activated.complete(if (ok && driverDeckId != null && driver != null) driver to driverDeckId else null)
            },
            onAbort = { activated.complete(null) },
        )
        if (!commands.trySend(command).isSuccess) {
            activated.complete(null)
        }
        return DriverAudioAnalyzer(
            config = config,
            deckState = _state,
            activated = activated,
        )
    }

    override fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        scope.cancel()
        drainAndAbortCommands(IllegalStateException("Deck is closed"))
        val cleanupScope = CoroutineScope(Dispatchers.Default)
        cleanupScope.launch {
            withContext(NonCancellable) {
                val [inFlight, existing] = deckCreateLock.withLock {
                    val created = createdDeck.also { createdDeck = null }
                    createInFlight.load() to created
                }
                if (existing != null) {
                    closeDeckRemote(existing)
                }
                closeRawStreamProxyAsync()
                if (!inFlight) {
                    releasePins()
                }
            }
        }
    }

    private suspend fun enqueueAwaited(
        generation: Long,
        block: suspend (EchoPlayerDeckCreated) -> Result<Unit>,
    ): Result<Unit> {
        if (closed.load()) return Result.failure(IllegalStateException("Deck is closed"))
        val resultDeferred = CompletableDeferred<Result<Unit>>()
        val command = DeckCommand(
            generation = generation,
            run = { created ->
                val res = block(created)
                resultDeferred.complete(res)
            },
            onAbort = { cause -> resultDeferred.complete(Result.failure(cause)) },
        )
        if (!commands.trySend(command).isSuccess) {
            return Result.failure(initFailure ?: IllegalStateException("Deck command channel closed"))
        }
        return try {
            resultDeferred.await()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun enqueueStateCommand(
        optimistic: (PlayerDeckState) -> PlayerDeckState,
        errorCode: String,
        block: suspend (EchoPlayerDeckCreated) -> Unit,
    ): Result<Unit> {
        if (closed.load()) return Result.failure(IllegalStateException("Deck is closed"))
        val gen = commandGen.addAndFetch(1L)
        _state.value = optimistic(_state.value)
        val command = DeckCommand(
            generation = gen,
            run = { created ->
                runCatchingNonCancellation { block(created) }.onFailure { err ->
                    val msg = err.message ?: "Player command failed"
                    _events.tryEmit(PlayerDeckEvent.Error(code = errorCode, message = msg))
                }
            },
        )
        return if (commands.trySend(command).isSuccess) {
            Result.success(Unit)
        } else {
            Result.failure(initFailure ?: IllegalStateException("Deck command channel closed"))
        }
    }

    private fun enqueueControl(block: suspend (EchoPlayerDeckCreated) -> Unit): Result<Unit> {
        if (closed.load()) return Result.failure(IllegalStateException("Deck is closed"))
        return if (commands.trySend(DeckCommand(run = block)).isSuccess) {
            Result.success(Unit)
        } else {
            Result.failure(initFailure ?: IllegalStateException("Deck command channel closed"))
        }
    }
}

private class DriverAudioAnalyzer(
    config: PlayerAudioAnalyzerConfig,
    deckState: StateFlow<PlayerDeckState>,
    private val activated: CompletableDeferred<Pair<EchoNativeDriverHost, String>?>,
) : PlayerAudioAnalyzer {
    private val closedFlow = MutableStateFlow(false)
    private val activatedRef = AtomicReference<Pair<EchoNativeDriverHost, String>?>(null)
    private val deactivatedOnce = AtomicBoolean(false)

    override val frames: Flow<PlayerAudioFrame?> = flow {
        val resolved = runCatchingNonCancellation { activated.await() }.getOrNull() ?: return@flow
        if (closedFlow.value) {
            deactivateOnce(resolved.first, resolved.second)
            return@flow
        }
        activatedRef.store(resolved)
        val [driver, driverDeckId] = resolved
        val intervalMs = (1000L / config.updateRateHz.coerceIn(5, 60)).coerceAtLeast(16L)
        try {
            while (!closedFlow.value) {
                if (!deckState.value.isPlaying) {
                    combine(deckState, closedFlow) { st, isClosed -> st.isPlaying || isClosed }.first { it }
                    if (closedFlow.value) break
                }
                val frame = runCatchingNonCancellation {
                    driver.pollAudioAnalyzerFrameDirect(driverDeckId)
                }.getOrNull()
                if (frame != null) {
                    emit(
                        PlayerAudioFrame(
                            sampleRateHz = frame.sampleRateHz,
                            fftSize = frame.fftSize,
                            frequencyResolutionHz = frame.frequencyResolutionHz,
                            magnitudesDb = frame.magnitudesDb,
                            peak = frame.peak,
                        ),
                    )
                }
                delay(intervalMs.milliseconds)
            }
        } finally {
            activatedRef.store(null)
            deactivateOnce(driver, driverDeckId)
        }
    }

    private suspend fun deactivateOnce(driver: EchoNativeDriverHost, driverDeckId: String) {
        if (!deactivatedOnce.compareAndSet(expectedValue = false, newValue = true)) return
        withContext(NonCancellable) {
            runCatchingNonCancellation {
                driver.setAudioAnalyzerActiveDirect(driverDeckId, active = false)
            }
        }
    }

    private fun launchDeactivateOnce(driver: EchoNativeDriverHost, driverDeckId: String) {
        if (!deactivatedOnce.compareAndSet(expectedValue = false, newValue = true)) return
        CoroutineScope(Dispatchers.Default).launch {
            withContext(NonCancellable) {
                runCatchingNonCancellation {
                    driver.setAudioAnalyzerActiveDirect(driverDeckId, active = false)
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun close() {
        if (!closedFlow.compareAndSet(expect = false, update = true)) return
        activatedRef.exchange(null)?.let { [driver, driverDeckId] ->
            launchDeactivateOnce(driver, driverDeckId)
            return
        }
        activated.invokeOnCompletion {
            val resolved = if (!activated.isCancelled) {
                runCatching { activated.getCompleted() }.getOrNull()
            } else {
                null
            }
            if (resolved != null) {
                launchDeactivateOnce(resolved.first, resolved.second)
            }
        }
    }
}

private fun EchoPlayerCapabilities.toAppCapabilities(): PlayerEngineCapabilities =
    PlayerEngineCapabilities(
        audio = audio,
        video = video,
        hls = hls,
        dash = dash,
        rawByteStream = rawByteStream,
        customHeaders = customHeaders,
        maxVolume = maxVolume,
        prefersLargeAnalyzerFft = prefersLargeAnalyzerFft,
    )

private fun EchoPlayerDeckState.toAppState(): PlayerDeckState = PlayerDeckState(
    status = when (status) {
        EchoPlayerMediaStatus.Idle -> PlayerMediaStatus.Idle
        EchoPlayerMediaStatus.Opening -> PlayerMediaStatus.Opening
        EchoPlayerMediaStatus.Ready -> PlayerMediaStatus.Ready
        EchoPlayerMediaStatus.Ended -> PlayerMediaStatus.Ended
        EchoPlayerMediaStatus.Error -> PlayerMediaStatus.Error
        EchoPlayerMediaStatus.Released -> PlayerMediaStatus.Released
    },
    playWhenReady = playWhenReady,
    isBuffering = isBuffering,
    positionMs = positionMs,
    bufferedPositionMs = bufferedPositionMs,
    durationMs = durationMs,
    volume = volume,
    muted = muted,
    speed = speed,
    seekable = seekable,
    uri = uri,
    isLive = isLive,
    errorMessage = errorMessage,
    seekBlockedByBuffering = seekBlockedByBuffering,
    audioInfo = audioInfo?.toAppAudioInfo(),
    estimatedBandwidthBps = estimatedBandwidthBps,
)

private fun EchoPlayerAudioStreamInfo.toAppAudioInfo(): PlayerAudioStreamInfo = PlayerAudioStreamInfo(
    bitrateBps = bitrateBps,
    bitrateEstimated = bitrateEstimated,
    sampleRateHz = sampleRateHz,
    bitDepth = bitDepth,
    channelCount = channelCount,
    codec = codec,
    mimeType = mimeType,
)

private fun EchoPlayerDeckEvent.toAppEvent(): PlayerDeckEvent = when (this) {
    EchoPlayerDeckEvent.MediaLoaded -> PlayerDeckEvent.MediaLoaded
    EchoPlayerDeckEvent.MediaEnded -> PlayerDeckEvent.MediaEnded
    is EchoPlayerDeckEvent.Error -> PlayerDeckEvent.Error(code = code, message = message)
}

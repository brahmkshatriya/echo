@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.host.EchoNativeDriverHost
import dev.brahmkshatriya.echo.host.LoadedWasmEchoExtension
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.ByteChunkReader
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.CliCommandInput
import dev.brahmkshatriya.echo.models.CliCommandResult
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig
import dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerEngineDescriptor
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiSurface
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.PlayerBackground
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.SeekableByteStream
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.nanowasm.NanoWasmCooperativeCancelException
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Lazy, hibernatable [EchoExtensionHandle] for `.ewasm` extensions.
 *
 * Serves metadata (`capabilities`, `settingsSchema`, `authMethods`, `customActions`,
 * `trackerScope`) immediately from persisted handshake metadata without spawning a NanoWasm worker
 * subprocess until an operation actually needs it, and cleanly tears down idle workers via
 * [hibernateIfIdle].
 */
internal class LazyWasmEchoExtensionHandle(
    initialMetadata: CachedWasmHandshakeMetadata,
    initialDelegate: WasmEchoExtensionHandle? = null,
    private val wakeLoader: suspend (existingDriverHost: EchoNativeDriverHost?) -> WasmEchoExtensionHandle,
    private val onHibernated: suspend () -> Unit,
) : EchoExtensionHandle {

    private val wakeLock = Mutex()
    private val pendingSettingsLock = Mutex()
    private val pendingSettingUpdates = linkedMapOf<String, String?>()
    private val inFlightCalls = AtomicInt(0)
    private val foregroundCallsInFlight = MutableStateFlow(0)
    private val activeBackgroundImageJob = AtomicReference<Job?>(null)
    private val activePins = AtomicInt(0)
    private val activeDriverPins = AtomicInt(0)
    private val backgroundEventsActive = AtomicBoolean(false)
    private val selectedWhileActive = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    @Volatile
    private var lastForegroundFinishMark: TimeMark? = null

    @Volatile
    private var metadata: CachedWasmHandshakeMetadata = initialMetadata

    private val persistentDriverHostRef = AtomicReference<EchoNativeDriverHost?>(
        initialDelegate?.detachDriverHostOwnership(),
    )

    private val activeDelegateRef = AtomicReference<WasmEchoExtensionHandle?>(initialDelegate)

    // Increments each time a fresh Wasm worker instance is created after wake/recycle, so open
    // interactive flows can tell when their in-memory extension state has been reset.
    private val instanceGenerationState = MutableStateFlow(if (initialDelegate != null) 1L else 0L)
    internal val instanceGeneration: StateFlow<Long> get() = instanceGenerationState

    @Volatile
    private var lastActivityMark: TimeMark = TimeSource.Monotonic.markNow()

    @Volatile
    private var lastDriverReleaseMark: TimeMark = TimeSource.Monotonic.markNow()

    override val info: ExtensionInfo get() = metadata.info
    override val capabilities: Set<Capability> get() = metadata.capabilities
    override val settingsSchema: List<SettingSchemaItem> get() = metadata.settingsSchema
    override val authMethods: List<AuthMethodSpec> get() = metadata.authMethods
    override val customActions: List<CustomActionSpec> get() = metadata.customActions
    override val trackerScope: TrackerScope? get() = metadata.trackerScope
    override val trackerProgressIntervalMs: Long? get() = metadata.trackerProgressIntervalMs
    override val backgroundScope: BackgroundScope? get() = metadata.backgroundScope
    override val playerEngineDescriptor: EchoPlayerEngineDescriptor? get() = metadata.playerEngineDescriptor
    override val cliCommands: List<CliCommandSpec> get() = metadata.cliCommands
    override val hasSettingChangeListeners: Boolean get() = metadata.hasSettingChangeListeners
    override val maxWorkers: Int get() = metadata.maxWorkers
    override val needsMaterializedLocalCovers: Boolean get() = true
    override val driverHost: EchoNativeDriverHost?
        get() = activeDelegateRef.load()?.driverHost ?: persistentDriverHostRef.load()

    private val supportsConcurrentInvocations: Boolean
        get() = metadata.maxWorkers > 1 || activeDelegateRef.load()?.supportsConcurrentInvocations == true

    internal fun markDeselected() {
        selectedWhileActive.store(false)
    }

    val isAwake: Boolean
        get() = activeDelegateRef.load() != null

    val isBusy: Boolean
        get() = inFlightCalls.load() > 0 || activePins.load() > 0 || backgroundEventsActive.load()

    override fun pinActive(): AutoCloseable {
        activePins.addAndFetch(1).let { }
        val released = AtomicBoolean(false)
        return AutoCloseable {
            if (released.compareAndSet(expectedValue = false, newValue = true)) {
                lastActivityMark = TimeSource.Monotonic.markNow()
                activePins.addAndFetch(-1).let { }
            }
        }
    }

    override fun pinDriverHost(): AutoCloseable {
        activeDriverPins.addAndFetch(1).let { }
        val released = AtomicBoolean(false)
        return AutoCloseable {
            if (released.compareAndSet(expectedValue = false, newValue = true)) {
                val now = TimeSource.Monotonic.markNow()
                lastDriverReleaseMark = now
                lastActivityMark = now
                activeDriverPins.addAndFetch(-1).let { }
            }
        }
    }

    fun idleElapsed(): Duration = lastActivityMark.elapsedNow()

    suspend fun hibernateIfIdle(idleThreshold: Duration): Boolean {
        if (activeDelegateRef.load() == null || isBusy || idleElapsed() < idleThreshold) return false
        return wakeLock.withLock {
            if (isBusy || idleElapsed() < idleThreshold) return@withLock false
            // Dekker ordering: publish activeDelegate = null BEFORE re-checking inFlightCalls/pins.
            // Callers increment inFlightCalls BEFORE reading activeDelegateRef, so either we observe
            // isBusy == true (and restore the delegate) or the caller observes null and awaits wakeLock.
            val current = activeDelegateRef.exchange(null) ?: return@withLock false
            if (isBusy || idleElapsed() < idleThreshold) {
                activeDelegateRef.store(current)
                return@withLock false
            }
            withContext(NonCancellable) {
                runCatchingNonCancellation { current.shutdown() }
                runCatchingNonCancellation { onHibernated() }
            }
            true
        }
    }

    suspend fun hibernateDriverHostIfIdle(idleThreshold: Duration): Boolean {
        if (!canHibernateDriverHost(idleThreshold)) return false
        val driver = wakeLock.withLock {
            if (!canHibernateDriverHost(idleThreshold)) return@withLock null
            val candidate = persistentDriverHostRef.exchange(null) ?: return@withLock null
            if (!canHibernateDriverHostAfterDetach(idleThreshold)) {
                persistentDriverHostRef.store(candidate)
                return@withLock null
            }
            candidate
        } ?: return false
        runCatchingNonCancellation { driver.closeAsync() }
        return true
    }

    private fun canHibernateDriverHost(idleThreshold: Duration): Boolean =
        persistentDriverHostRef.load() != null && canHibernateDriverHostAfterDetach(idleThreshold)

    private fun canHibernateDriverHostAfterDetach(idleThreshold: Duration): Boolean =
        activeDelegateRef.load() == null &&
            !isBusy &&
            activeDriverPins.load() == 0 &&
            idleElapsed() >= idleThreshold &&
            lastDriverReleaseMark.elapsedNow() >= idleThreshold

    suspend fun ensureLoadedWasmExtension(): LoadedWasmEchoExtension {
        inFlightCalls.addAndFetch(1).let { }
        try {
            val delegate = ensureAwake()
            lastActivityMark = TimeSource.Monotonic.markNow()
            return delegate.loadedDelegate
        } finally {
            lastActivityMark = TimeSource.Monotonic.markNow()
            inFlightCalls.addAndFetch(-1).let { }
        }
    }

    private suspend fun ensureAwake(
        replaySelectedIfNeeded: Boolean = true,
    ): WasmEchoExtensionHandle {
        activeDelegateRef.load()?.let { return it }
        return wakeLock.withLock {
            activeDelegateRef.load()?.let { return@withLock it }
            check(!closed.load()) { "Extension '${info.id}' has been shut down" }
            pendingSettingsLock.withLock { pendingSettingUpdates.clear() }
            val existingDriver = persistentDriverHostRef.load()
            val loaded = wakeLoader(existingDriver)
            if (existingDriver == null) {
                loaded.detachDriverHostOwnership()?.let { owned ->
                    persistentDriverHostRef.store(owned)
                }
            }
            val racingSettings = pendingSettingsLock.withLock {
                pendingSettingUpdates.toMap().also { pendingSettingUpdates.clear() }
            }
            for ([k, v] in racingSettings) {
                runCatchingNonCancellation { loaded.updateSetting(k, v) }
            }
            metadata = metadata.copy(
                info = loaded.info,
                capabilities = loaded.capabilities,
                settingsSchema = loaded.settingsSchema,
                authMethods = loaded.authMethods,
                customActions = loaded.customActions,
                trackerScope = loaded.trackerScope,
                trackerProgressIntervalMs = loaded.trackerProgressIntervalMs,
                backgroundScope = loaded.backgroundScope,
                playerEngineDescriptor = loaded.playerEngineDescriptor,
                cliCommands = loaded.cliCommands,
                hasSettingChangeListeners = loaded.hasSettingChangeListeners,
                maxWorkers = loaded.maxWorkers,
            )
            if (replaySelectedIfNeeded && selectedWhileActive.load()) {
                runCatchingNonCancellation { loaded.selected() }
            }
            instanceGenerationState.update { it + 1 }
            activeDelegateRef.store(loaded)
            lastActivityMark = TimeSource.Monotonic.markNow()
            loaded
        }
    }

    private fun beginForegroundCall() {
        foregroundCallsInFlight.update { it + 1 }
        if (!supportsConcurrentInvocations) {
            activeBackgroundImageJob.load()?.cancel(
                NanoWasmCooperativeCancelException("Preempted by foreground extension call"),
            )
        }
    }

    private fun endForegroundCall() {
        lastForegroundFinishMark = TimeSource.Monotonic.markNow()
        foregroundCallsInFlight.update { (it - 1).coerceAtLeast(0) }
    }

    private suspend inline fun <T> withAwake(
        replaySelectedIfNeeded: Boolean = true,
        crossinline block: suspend (WasmEchoExtensionHandle) -> T,
    ): T {
        beginForegroundCall()
        inFlightCalls.addAndFetch(1).let { }
        try {
            val delegate = ensureAwake(replaySelectedIfNeeded = replaySelectedIfNeeded)
            lastActivityMark = TimeSource.Monotonic.markNow()
            return try {
                block(delegate)
            } catch (error: Throwable) {
                if (shouldRetryAfterRecycle(error)) {
                    recycleDelegateIfMatches(delegate)
                    val fresh = ensureAwake(replaySelectedIfNeeded = replaySelectedIfNeeded)
                    lastActivityMark = TimeSource.Monotonic.markNow()
                    block(fresh)
                } else {
                    if (shouldRecycleAfterFatalTrap(error)) {
                        recycleDelegateIfMatches(delegate)
                    }
                    throw error
                }
            }
        } finally {
            lastActivityMark = TimeSource.Monotonic.markNow()
            inFlightCalls.addAndFetch(-1).let { }
            endForegroundCall()
        }
    }

    /**
     * Executes low-priority background artwork resolution (`loadImage`) so it yields immediately to
     * foreground user/playback RPCs (`loadTrack`, `resolveStream`, feeds, search) and retries once
     * foreground activity settles.
     */
    private suspend fun <T> withBackgroundImageAwake(
        block: suspend (WasmEchoExtensionHandle) -> T,
    ): T {
        if (supportsConcurrentInvocations) {
            return runConcurrentBackgroundImage(block)
        }
        repeat(MAX_BACKGROUND_IMAGE_PREEMPTIONS) {
            awaitForegroundQuiet()
            try {
                return runInterruptibleBackgroundImageOnce(block)
            } catch (preempted: NanoWasmCooperativeCancelException) {
                if (!currentCoroutineContext().isActive) throw preempted
            }
        }
        awaitForegroundQuiet()
        return withAwake { block(it) }
    }

    private suspend fun <T> runConcurrentBackgroundImage(
        block: suspend (WasmEchoExtensionHandle) -> T,
    ): T {
        inFlightCalls.addAndFetch(1).let { }
        try {
            val delegate = ensureAwake()
            lastActivityMark = TimeSource.Monotonic.markNow()
            return block(delegate)
        } finally {
            lastActivityMark = TimeSource.Monotonic.markNow()
            inFlightCalls.addAndFetch(-1).let { }
        }
    }

    private suspend fun awaitForegroundQuiet() {
        while (true) {
            if (activeDelegateRef.load()?.supportsConcurrentInvocations == true) return
            foregroundCallsInFlight.first { it == 0 }
            if (activeDelegateRef.load()?.supportsConcurrentInvocations == true) return
            val finishMark = lastForegroundFinishMark ?: return
            val remainingMs = FOREGROUND_SETTLE_DELAY_MS - finishMark.elapsedNow().inWholeMilliseconds
            if (remainingMs <= 0L) return
            delay(remainingMs.milliseconds)
        }
    }

    private suspend fun <T> runInterruptibleBackgroundImageOnce(
        block: suspend (WasmEchoExtensionHandle) -> T,
    ): T {
        inFlightCalls.addAndFetch(1).let { }
        try {
            val delegate = ensureAwake()
            lastActivityMark = TimeSource.Monotonic.markNow()
            if (delegate.supportsConcurrentInvocations) {
                return block(delegate)
            }
            return coroutineScope {
                val child = async(start = CoroutineStart.LAZY) {
                    block(delegate)
                }
                activeBackgroundImageJob.store(child)
                try {
                    if (foregroundCallsInFlight.value > 0) {
                        child.cancel(NanoWasmCooperativeCancelException("Preempted before start"))
                    } else {
                        child.start()
                    }
                    child.await()
                } finally {
                    activeBackgroundImageJob.compareAndSet(child, null).let { }
                }
            }
        } finally {
            lastActivityMark = TimeSource.Monotonic.markNow()
            inFlightCalls.addAndFetch(-1).let { }
        }
    }

    private fun shouldRetryAfterRecycle(error: Throwable): Boolean {
        if (closed.load()) return false
        val msg = error.message.orEmpty()
        return "argument_prepare rejected" in msg ||
            "argument_window rejected" in msg ||
            "argument_commit rejected" in msg ||
            ("disconnected" in msg && "NanoWasm worker" in msg)
    }

    private fun shouldRecycleAfterFatalTrap(error: Throwable): Boolean {
        if (closed.load()) return false
        val msg = error.message.orEmpty()
        return "GC heap out of memory" in msg ||
            "execution deadline exceeded" in msg ||
            "error while executing at wasm backtrace" in msg ||
            "wasm trap" in msg
    }

    private suspend fun recycleDelegateIfMatches(broken: WasmEchoExtensionHandle) {
        wakeLock.withLock {
            if (!activeDelegateRef.compareAndSet(broken, null)) return@withLock
            withContext(NonCancellable) {
                runCatchingNonCancellation { broken.shutdown() }
                runCatchingNonCancellation { onHibernated() }
            }
        }
    }

    private suspend inline fun withAwakeIfRunning(
        crossinline block: suspend (WasmEchoExtensionHandle) -> Unit,
    ) {
        if (activeDelegateRef.load() == null) return
        inFlightCalls.addAndFetch(1).let { }
        try {
            val current = activeDelegateRef.load() ?: return
            lastActivityMark = TimeSource.Monotonic.markNow()
            block(current)
        } finally {
            lastActivityMark = TimeSource.Monotonic.markNow()
            inFlightCalls.addAndFetch(-1).let { }
        }
    }

    // Lifecycle: avoid waking sleeping workers for passive/no-op notifications, while waking
    // immediately when a setting has registered onChange listeners so validation/side effects run.
    override suspend fun start() = withAwakeIfRunning { it.start() }
    override suspend fun stop() = withAwakeIfRunning { it.stop() }
    override suspend fun selected() {
        selectedWhileActive.store(true)
        withAwake(replaySelectedIfNeeded = false) { it.selected() }
    }

    override suspend fun updateSetting(key: String, encodedValue: String?) {
        if (metadata.hasSettingChangeListeners) {
            withAwake { it.updateSetting(key, encodedValue) }
            return
        }
        if (activeDelegateRef.load() != null) {
            withAwakeIfRunning { it.updateSetting(key, encodedValue) }
            return
        }
        pendingSettingsLock.withLock {
            pendingSettingUpdates[key] = encodedValue
        }
        if (activeDelegateRef.load() != null) {
            val pending = pendingSettingsLock.withLock {
                pendingSettingUpdates.toMap().also { pendingSettingUpdates.clear() }
            }
            if (pending.isNotEmpty()) {
                withAwakeIfRunning { delegate ->
                    for ([k, v] in pending) {
                        delegate.updateSetting(k, v)
                    }
                }
            }
        }
    }

    override suspend fun invokeSettingAction(key: String) =
        withAwake { it.invokeSettingAction(key) }

    override suspend fun setNetworkState(state: NetworkState) =
        withAwakeIfRunning { it.setNetworkState(state) }

    fun closeDriverHostSync() {
        closed.store(true)
        activeDelegateRef.store(null)
        val driver = persistentDriverHostRef.exchange(null)
        if (driver != null) {
            try {
                driver.close()
            } catch (_: Throwable) {
            }
        }
    }

    override suspend fun shutdown() {
        closed.store(true)
        val driver = wakeLock.withLock {
            val delegate = activeDelegateRef.exchange(null)
            val ownedDriver = persistentDriverHostRef.exchange(null)
            if (delegate != null) {
                shutdownDelegate(delegate)
            }
            ownedDriver
        }
        if (driver != null) {
            withContext(NonCancellable) {
                runCatchingNonCancellation { driver.closeAsync() }
            }
        }
    }

    private suspend fun shutdownDelegate(delegate: WasmEchoExtensionHandle) {
        try {
            runCatchingNonCancellation { delegate.shutdown() }
        } finally {
            withContext(NonCancellable) {
                runCatchingNonCancellation { onHibernated() }
            }
        }
    }

    // Feeds & Search
    override suspend fun homeTabs(): List<Tab> = withAwake { it.homeTabs() }
    override suspend fun homePage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        withAwake { it.homePage(tab, cursor) }
    override suspend fun libraryTabs(): List<Tab> = withAwake { it.libraryTabs() }
    override suspend fun libraryPage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        withAwake { it.libraryPage(tab, cursor) }
    override suspend fun quickSearch(query: String): List<QuickSearchItem> =
        withAwake { it.quickSearch(query) }
    override suspend fun deleteQuickSearch(item: QuickSearchItem) =
        withAwake { it.deleteQuickSearch(item) }
    override suspend fun searchTabs(query: String): List<Tab> =
        withAwake { it.searchTabs(query) }
    override suspend fun searchResults(query: String, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        withAwake { it.searchResults(query, tab, cursor) }
    override suspend fun loadFeedTabs(ref: FeedRef): List<Tab> =
        withAwake { it.loadFeedTabs(ref) }
    override suspend fun loadFeed(ref: FeedRef, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        withAwake { it.loadFeed(ref, tab, cursor) }

    // Tracks
    override suspend fun loadTrack(track: Track): Track = withAwake { it.loadTrack(track) }
    override suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia =
        withAwake { delegate ->
            wrapRawStreamForHibernation(
                media = delegate.resolveStream(track, streamable),
                initialDelegate = delegate,
                track = track,
                streamable = streamable,
                extract = { it as? StreamMedia.Raw },
            )
        }

    private fun wrapRawStreamForHibernation(
        media: StreamMedia,
        initialDelegate: WasmEchoExtensionHandle,
        track: Track,
        streamable: Streamable,
        extract: (StreamMedia) -> StreamMedia.Raw?,
    ): StreamMedia = when (media) {
        is StreamMedia.Raw -> media.copy(
            stream = LazyWasmSeekableByteStream(
                track = track,
                streamable = streamable,
                extract = extract,
                initialDelegate = initialDelegate,
                initialStream = media.stream,
            ),
        )
        is StreamMedia.Merged -> media.copy(
            audio = wrapRawStreamForHibernation(
                media = media.audio,
                initialDelegate = initialDelegate,
                track = track,
                streamable = streamable,
                extract = { (it as? StreamMedia.Merged)?.audio as? StreamMedia.Raw },
            ),
            video = wrapRawStreamForHibernation(
                media = media.video,
                initialDelegate = initialDelegate,
                track = track,
                streamable = streamable,
                extract = { (it as? StreamMedia.Merged)?.video as? StreamMedia.Raw },
            ),
        )
        else -> media
    }

    internal fun beginRawStreamRead() {
        inFlightCalls.addAndFetch(1).let { }
        lastActivityMark = TimeSource.Monotonic.markNow()
    }

    internal fun touchRawStreamActivity() {
        lastActivityMark = TimeSource.Monotonic.markNow()
    }

    internal fun endRawStreamRead() {
        lastActivityMark = TimeSource.Monotonic.markNow()
        inFlightCalls.addAndFetch(-1).let { }
    }

    internal fun isRawDelegateCurrent(delegate: WasmEchoExtensionHandle): Boolean =
        activeDelegateRef.load() === delegate

    internal fun canRetryRawOpen(delegate: WasmEchoExtensionHandle, error: Throwable): Boolean =
        !closed.load() && (activeDelegateRef.load() !== delegate || shouldRetryAfterRecycle(error))

    internal suspend fun reopenRawStream(
        track: Track,
        streamable: Streamable,
        extract: (StreamMedia) -> StreamMedia.Raw?,
    ): Pair<WasmEchoExtensionHandle, SeekableByteStream> {
        val freshDelegate = ensureAwake()
        lastActivityMark = TimeSource.Monotonic.markNow()
        val resolved = extract(freshDelegate.resolveStream(track, streamable))
            ?: error("Extension '${info.id}' did not return a raw stream for '${track.id}/${streamable.id}'")
        return freshDelegate to resolved.stream
    }

    private inner class LazyWasmSeekableByteStream(
        private val track: Track,
        private val streamable: Streamable,
        private val extract: (StreamMedia) -> StreamMedia.Raw?,
        initialDelegate: WasmEchoExtensionHandle,
        initialStream: SeekableByteStream,
    ) : SeekableByteStream {
        private val stateLock = Mutex()
        private var cachedDelegate: WasmEchoExtensionHandle? = initialDelegate
        private var cachedStream: SeekableByteStream? = initialStream

        @Volatile
        private var cachedContentLength: Long? = initialStream.contentLength

        @Volatile
        private var cachedSeekable: Boolean = initialStream.seekable

        override val contentLength: Long?
            get() = cachedContentLength

        override val seekable: Boolean
            get() = cachedSeekable

        override suspend fun open(offset: Long, length: Long?): ByteChunkReader {
            beginRawStreamRead()
            val reader = try {
                openWithAutoWake(offset, length)
            } catch (t: Throwable) {
                endRawStreamRead()
                throw t
            }
            return TrackingByteChunkReader(reader)
        }

        private suspend fun openWithAutoWake(offset: Long, length: Long?): ByteChunkReader {
            val [delegate, stream] = ensureLiveStream()
            return try {
                stream.open(offset, length)
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (!canRetryRawOpen(delegate, error)) {
                    throw error
                }
                invalidateIfMatches(delegate, stream)
                val [_, freshStream] = ensureLiveStream()
                freshStream.open(offset, length)
            }
        }

        private suspend fun ensureLiveStream(): Pair<WasmEchoExtensionHandle, SeekableByteStream> =
            stateLock.withLock {
                val existingDelegate = cachedDelegate
                val existingStream = cachedStream
                if (existingDelegate != null && existingStream != null && isRawDelegateCurrent(existingDelegate)) {
                    return@withLock existingDelegate to existingStream
                }
                val [freshDelegate, freshStream] = reopenRawStream(track, streamable, extract)
                cachedDelegate = freshDelegate
                cachedStream = freshStream
                cachedContentLength = freshStream.contentLength
                cachedSeekable = freshStream.seekable
                freshDelegate to freshStream
            }

        private suspend fun invalidateIfMatches(
            delegate: WasmEchoExtensionHandle,
            stream: SeekableByteStream,
        ) {
            stateLock.withLock {
                if (cachedDelegate === delegate && cachedStream === stream) {
                    cachedDelegate = null
                    cachedStream = null
                }
            }
        }

        override suspend fun close() {
            val [delegate, stream] = stateLock.withLock {
                val d = cachedDelegate.also { cachedDelegate = null }
                val s = cachedStream.also { cachedStream = null }
                d to s
            }
            if (stream != null && delegate != null && isRawDelegateCurrent(delegate)) {
                withContext(NonCancellable) {
                    runCatchingNonCancellation { stream.close() }
                }
            }
        }
    }

    private inner class TrackingByteChunkReader(
        private val delegate: ByteChunkReader,
    ) : ByteChunkReader {
        private val readerClosed = AtomicBoolean(false)

        override suspend fun read(maxBytes: Int): ByteArray? {
            touchRawStreamActivity()
            return delegate.read(maxBytes).also {
                touchRawStreamActivity()
            }
        }

        override suspend fun close() {
            if (!readerClosed.compareAndSet(expectedValue = false, newValue = true)) return
            try {
                delegate.close()
            } finally {
                endRawStreamRead()
            }
        }
    }
    override suspend fun loadTrackChapters(track: Track): List<Chapter> =
        withAwake { it.loadTrackChapters(track) }
    override suspend fun loadTrackFeedTabs(track: Track): List<Tab> =
        withAwake { it.loadTrackFeedTabs(track) }
    override suspend fun loadTrackFeed(track: Track, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        withAwake { it.loadTrackFeed(track, tab, cursor) }

    // Albums
    override suspend fun loadAlbum(album: Album): Album = withAwake { it.loadAlbum(album) }
    override suspend fun loadAlbumTracks(album: Album, cursor: String?): FeedPage<Track> =
        withAwake { it.loadAlbumTracks(album, cursor) }
    override suspend fun loadAlbumFeedTabs(album: Album): List<Tab> =
        withAwake { it.loadAlbumFeedTabs(album) }
    override suspend fun loadAlbumFeed(album: Album, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        withAwake { it.loadAlbumFeed(album, tab, cursor) }

    // Artists
    override suspend fun loadArtist(artist: Artist): Artist = withAwake { it.loadArtist(artist) }
    override suspend fun loadArtistFeedTabs(artist: Artist): List<Tab> =
        withAwake { it.loadArtistFeedTabs(artist) }
    override suspend fun loadArtistFeed(artist: Artist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        withAwake { it.loadArtistFeed(artist, tab, cursor) }

    // Playlists
    override suspend fun loadPlaylist(playlist: Playlist): Playlist = withAwake { it.loadPlaylist(playlist) }
    override suspend fun loadPlaylistTracks(playlist: Playlist, cursor: String?): FeedPage<Track> =
        withAwake { it.loadPlaylistTracks(playlist, cursor) }
    override suspend fun loadPlaylistFeedTabs(playlist: Playlist): List<Tab> =
        withAwake { it.loadPlaylistFeedTabs(playlist) }
    override suspend fun loadPlaylistFeed(playlist: Playlist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        withAwake { it.loadPlaylistFeed(playlist, tab, cursor) }
    override suspend fun editablePlaylists(track: Track?): List<Pair<Playlist, Boolean>> =
        withAwake { it.editablePlaylists(track) }
    override suspend fun createPlaylist(title: String, description: String?): Playlist =
        withAwake { it.createPlaylist(title, description) }
    override suspend fun deletePlaylist(playlist: Playlist) = withAwake { it.deletePlaylist(playlist) }
    override suspend fun editPlaylistMetadata(playlist: Playlist, title: String, description: String?) =
        withAwake { it.editPlaylistMetadata(playlist, title, description) }
    override suspend fun addPlaylistTracks(
        playlist: Playlist,
        existing: List<Track>,
        index: Int,
        newTracks: List<Track>,
    ) = withAwake { it.addPlaylistTracks(playlist, existing, index, newTracks) }
    override suspend fun removePlaylistTracks(playlist: Playlist, existing: List<Track>, indices: List<Int>) =
        withAwake { it.removePlaylistTracks(playlist, existing, indices) }
    override suspend fun movePlaylistTrack(
        playlist: Playlist,
        existing: List<Track>,
        fromIndex: Int,
        toIndex: Int,
    ) = withAwake { it.movePlaylistTrack(playlist, existing, fromIndex, toIndex) }
    override suspend fun editPlaylistCover(playlist: Playlist, bytes: ByteArray, mimeType: String) =
        withAwake { it.editPlaylistCover(playlist, bytes, mimeType) }
    override suspend fun editPlaylistPrivacy(playlist: Playlist, isPrivate: Boolean) =
        withAwake { it.editPlaylistPrivacy(playlist, isPrivate) }
    override suspend fun notifyPlaylistChanged(playlist: Playlist) =
        withAwake { it.notifyPlaylistChanged(playlist) }

    // Radio
    override suspend fun radioFrom(item: Actionable, context: Actionable?): Radio =
        withAwake { it.radioFrom(item, context) }
    override suspend fun loadRadioTracks(radio: Radio, cursor: String?): FeedPage<Track> =
        withAwake { it.loadRadioTracks(radio, cursor) }

    // Actions
    override suspend fun isLiked(item: Actionable): Boolean = withAwake { it.isLiked(item) }
    override suspend fun setLiked(item: Actionable, liked: Boolean) = withAwake { it.setLiked(item, liked) }
    override suspend fun isSaved(item: Actionable): Boolean = withAwake { it.isSaved(item) }
    override suspend fun setSaved(item: Actionable, saved: Boolean) = withAwake { it.setSaved(item, saved) }
    override suspend fun isFollowing(item: Actionable): Boolean = withAwake { it.isFollowing(item) }
    override suspend fun followCount(item: Actionable): Long? = withAwake { it.followCount(item) }
    override suspend fun setFollowing(item: Actionable, following: Boolean) =
        withAwake { it.setFollowing(item, following) }
    override suspend fun isHidden(item: Actionable): Boolean = withAwake { it.isHidden(item) }
    override suspend fun setHidden(item: Actionable, hidden: Boolean) = withAwake { it.setHidden(item, hidden) }
    override suspend fun shareUrl(item: Actionable): String = withAwake { it.shareUrl(item) }
    override suspend fun resolveLink(url: String): DeepLinkTarget? = withAwake { it.resolveLink(url) }
    override suspend fun loadImage(id: String): ImageSource? = withBackgroundImageAwake { it.loadImage(id) }
    override suspend fun invokeCustomAction(id: String, context: ActionContext) =
        withAwake { it.invokeCustomAction(id, context) }

    // Auth
    override suspend fun notifyAccountChanged(account: Account?, secrets: Map<String, String>) =
        withAwakeIfRunning { it.notifyAccountChanged(account, secrets) }
    override suspend fun completeWebLogin(id: String, result: WebViewResult): AuthResult =
        withAwake { it.completeWebLogin(id, result) }
    override suspend fun submitFormLogin(id: String, values: Map<String, String>): AuthResult =
        withAwake { it.submitFormLogin(id, values) }

    // Lyrics
    override suspend fun lyricsForTrack(track: Track, cursor: String?): FeedPage<Lyrics> =
        withAwake { it.lyricsForTrack(track, cursor) }
    override suspend fun searchLyrics(query: String, cursor: String?): FeedPage<Lyrics> =
        withAwake { it.searchLyrics(query, cursor) }
    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics =
        withAwake { it.loadLyrics(lyrics) }

    // Backgrounds
    override suspend fun backgroundsForTrack(track: Track, extensionId: String): List<PlayerBackground> =
        withAwake { it.backgroundsForTrack(track, extensionId) }
    override suspend fun loadBackground(background: PlayerBackground): PlayerBackground =
        withAwake { it.loadBackground(background) }

    // Declarative UI
    override suspend fun loadUiSurface(surfaceId: String, payload: String?): EchoUiSurface? =
        withAwake { it.loadUiSurface(surfaceId, payload) }

    override suspend fun invokeUiAction(
        surfaceId: String,
        actionId: String,
        payload: String?,
        values: Map<String, String>,
    ): EchoUiActionResponse = withAwake { it.invokeUiAction(surfaceId, actionId, payload, values) }

    // Player Engine
    override suspend fun playerCreateDeck(config: EchoPlayerDeckConfig): EchoPlayerDeckCreated =
        withAwake { it.playerCreateDeck(config) }

    override suspend fun playerLoad(
        deckId: String,
        source: EchoPlayerSource,
        playWhenReady: Boolean,
        uriOverride: String?,
    ) = withAwake { it.playerLoad(deckId, source, playWhenReady, uriOverride) }

    override suspend fun playerPlay(deckId: String) = withAwake { it.playerPlay(deckId) }
    override suspend fun playerPause(deckId: String) = withAwake { it.playerPause(deckId) }
    override suspend fun playerStop(deckId: String) = withAwake { it.playerStop(deckId) }
    override suspend fun playerSeekTo(deckId: String, positionMs: Long) =
        withAwake { it.playerSeekTo(deckId, positionMs) }
    override suspend fun playerSetVolume(deckId: String, volume: Double) =
        withAwake { it.playerSetVolume(deckId, volume) }
    override suspend fun playerSetMuted(deckId: String, muted: Boolean) =
        withAwake { it.playerSetMuted(deckId, muted) }
    override suspend fun playerSetSpeed(deckId: String, speed: Double) =
        withAwake { it.playerSetSpeed(deckId, speed) }
    override suspend fun playerSetAudioOutput(deckId: String, deviceId: String?) =
        withAwake { it.playerSetAudioOutput(deckId, deviceId) }
    override suspend fun playerPollState(deckId: String): EchoPlayerDeckPollResult =
        withAwake { it.playerPollState(deckId) }
    override suspend fun playerCloseDeck(deckId: String) =
        withAwake { it.playerCloseDeck(deckId) }

    override suspend fun invokeCliCommand(input: CliCommandInput): CliCommandResult =
        withAwake { it.invokeCliCommand(input) }

    // Tracker: avoid waking sleeping trackers for empty/paused/passive events.
    override suspend fun trackChanged(details: TrackPlaybackDetails?) {
        if (details == null) {
            withAwakeIfRunning { it.trackChanged(null) }
        } else {
            withAwake { it.trackChanged(details) }
        }
    }

    override suspend fun playingChanged(details: TrackPlaybackDetails?, isPlaying: Boolean) {
        if (!isPlaying || details == null) {
            withAwakeIfRunning { it.playingChanged(details, isPlaying) }
        } else {
            withAwake { it.playingChanged(details, true) }
        }
    }

    override suspend fun seeked(details: TrackPlaybackDetails) =
        withAwakeIfRunning { it.seeked(details) }

    override suspend fun trackerProgress(details: TrackPlaybackDetails) =
        withAwakeIfRunning { it.trackerProgress(details) }

    override suspend fun trackerMarkThresholdMs(details: TrackPlaybackDetails): Long =
        withAwake { it.trackerMarkThresholdMs(details) }

    override suspend fun trackerMark(details: TrackPlaybackDetails) =
        withAwake { it.trackerMark(details) }

    override fun openBackgroundEventsFlow(): Flow<ExtensionEvent> = flow {
        backgroundEventsActive.store(true)
        try {
            val delegate = ensureAwake()
            delegate.openBackgroundEventsFlow().collect { event ->
                lastActivityMark = TimeSource.Monotonic.markNow()
                emit(event)
            }
        } finally {
            lastActivityMark = TimeSource.Monotonic.markNow()
            backgroundEventsActive.store(false)
        }
    }

    private companion object {
        const val MAX_BACKGROUND_IMAGE_PREEMPTIONS = 8
        const val FOREGROUND_SETTLE_DELAY_MS = 80L
    }
}

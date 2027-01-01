@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.WireRawStreamFactory
import dev.brahmkshatriya.echo.protocol.decodeUnitEnvelope
import dev.brahmkshatriya.echo.protocol.encodeWireRequest
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionLogEvent
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionLogger
import dev.brahmkshatriya.nanowasm.NanoWasmHostResourceRegistry
import dev.brahmkshatriya.nanowasm.NanoWasmLoadedExtension
import dev.brahmkshatriya.nanowasm.generated.EchoWasmBridgeNanoWasmProxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.milliseconds

internal interface WasmWorkerClient {
    val supportsConcurrentInvocations: Boolean
    suspend fun invoke(request: ByteArray): ByteArray
    suspend fun streamOpen(request: ByteArray): ByteArray
    suspend fun streamRead(streamId: Long, maxBytes: Int): ByteArray
    suspend fun streamClose(streamId: Long, reason: Int)
    fun pauseExecutionDeadline(): AutoCloseable?
    suspend fun shutdown()
    fun close()
}

internal class NanoWasmWorkerClient(
    private val loaded: NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>,
) : WasmWorkerClient {
    override val supportsConcurrentInvocations: Boolean
        get() = loaded.supportsConcurrentInvocations

    override suspend fun invoke(request: ByteArray): ByteArray = loaded.api.invoke(request)
    override suspend fun streamOpen(request: ByteArray): ByteArray = loaded.api.streamOpen(request)
    override suspend fun streamRead(streamId: Long, maxBytes: Int): ByteArray = loaded.api.streamRead(streamId, maxBytes)
    override suspend fun streamClose(streamId: Long, reason: Int) = loaded.api.streamClose(streamId, reason)
    override fun pauseExecutionDeadline(): AutoCloseable? = loaded.pauseExecutionDeadline()
    override suspend fun shutdown() = loaded.shutdown()
    override fun close() = loaded.close()
}

internal class WasmWorkerSlot(
    val index: Int,
    val client: WasmWorkerClient,
    val callbackHandle: Long,
    rawFactoryBuilder: (WasmWorkerSlot) -> WireRawStreamFactory,
) {
    val inFlight: AtomicInt = AtomicInt(0)
    val activeStreamReaders: AtomicInt = AtomicInt(0)
    val rawFactory: WireRawStreamFactory = rawFactoryBuilder(this)

    val loadScore: Int
        get() = inFlight.load() * 4 + activeStreamReaders.load()

    suspend inline fun <T> trackCall(block: () -> T): T {
        inFlight.addAndFetch(1).let { }
        return try {
            block()
        } finally {
            inFlight.addAndFetch(-1).let { }
        }
    }
}

/**
 * Manages one primary Wasm worker plus up to `maxWorkers - 1` lazily spawned parallel worker VMs
 * when an extension opts into multi-worker concurrency via `workers = 2..4`.
 */
internal class WasmWorkerPool(
    val primary: WasmWorkerSlot,
    val maxWorkers: Int,
    private val remoteResources: NanoWasmHostResourceRegistry,
    private val workerSpawner: (suspend (workerIndex: Int) -> WasmWorkerSlot)? = null,
) {
    private val spawnLock = Mutex()
    private val asyncBroadcastLock = Mutex()
    private val asyncBroadcastScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asyncBroadcastChannels = hashMapOf<Int, Channel<ByteArray>>()
    private val closed = AtomicBoolean(false)

    @Volatile
    private var workers: List<WasmWorkerSlot> = listOf(primary)

    @Volatile
    private var started: Boolean = false

    @Volatile
    private var lastAccountChanged: EchoWireRequest.AuthAccountChanged? = null

    val supportsConcurrentInvocations: Boolean
        get() = maxWorkers > 1 || primary.client.supportsConcurrentInvocations

    fun slotAt(index: Int): WasmWorkerSlot? = workers.getOrNull(index)

    suspend fun markStarted() {
        started = true
    }

    suspend fun <T> runOnPrimary(block: suspend (WasmWorkerSlot) -> T): T =
        primary.trackCall { block(primary) }

    suspend fun <T> runParallel(block: suspend (WasmWorkerSlot) -> T): T {
        if (maxWorkers <= 1 || workerSpawner == null) {
            return runOnPrimary(block)
        }
        val slot = acquireParallelSlot(preferSecondary = false)
        return try {
            block(slot)
        } finally {
            slot.inFlight.addAndFetch(-1).let { }
        }
    }

    /**
     * Routes work (such as `resolveStream` which may return a long-lived `StreamMedia.Raw` handle)
     * to a secondary worker when `maxWorkers > 1`, keeping primary worker 0 responsive for stateful
     * ops (`tracker`, `auth`, `settings`, playlists, actions) even during sustained raw-stream reads.
     */
    suspend fun <T> runPreferringSecondary(block: suspend (WasmWorkerSlot) -> T): T {
        if (maxWorkers <= 1 || workerSpawner == null) {
            return runOnPrimary(block)
        }
        val slot = acquireParallelSlot(preferSecondary = true)
        return try {
            block(slot)
        } finally {
            slot.inFlight.addAndFetch(-1).let { }
        }
    }

    private suspend fun acquireParallelSlot(preferSecondary: Boolean): WasmWorkerSlot {
        val current = workers
        // Fast path: atomically claim a completely idle worker (no in-flight RPCs or open raw readers).
        tryClaimCompletelyIdle(current, preferSecondary)?.let { return it }

        // Lazily spawn another worker up to maxWorkers when existing preferred workers are busy or streaming.
        if (current.size < maxWorkers && !closed.load()) {
            val spawned = spawnLock.withLock {
                if (closed.load()) return@withLock null
                val latest = workers
                tryClaimCompletelyIdle(latest, preferSecondary)
                    ?: if (latest.size < maxWorkers) {
                        val created = spawnAndInitializeSecondaryLocked(latest.size)
                        created.inFlight.store(1)
                        workers = latest + created
                        created
                    } else {
                        null
                    }
            }
            if (spawned != null) return spawned
        }

        val latest = workers
        // Prefer any slot with zero in-flight RPCs (even if it has a parked/open raw reader).
        tryClaimNoInFlight(latest, preferSecondary)?.let { return it }

        // Pool is saturated: route to least-loaded worker, slightly biasing streams off primary.
        val chosen = latest.minByOrNull { slot ->
            slot.loadScore + if (preferSecondary && slot.index == 0) 2 else 0
        } ?: primary
        chosen.inFlight.addAndFetch(1).let { }
        return chosen
    }

    private fun tryClaimCompletelyIdle(
        snapshot: List<WasmWorkerSlot>,
        preferSecondary: Boolean,
    ): WasmWorkerSlot? {
        for (slot in snapshot) {
            if (preferSecondary && slot.index == 0) continue
            if (slot.activeStreamReaders.load() == 0 && slot.inFlight.compareAndSet(expectedValue = 0, newValue = 1)) {
                return slot
            }
        }
        return null
    }

    private fun tryClaimNoInFlight(
        snapshot: List<WasmWorkerSlot>,
        preferSecondary: Boolean,
    ): WasmWorkerSlot? {
        if (preferSecondary) {
            for (slot in snapshot) {
                if (slot.index == 0) continue
                if (slot.inFlight.compareAndSet(expectedValue = 0, newValue = 1)) {
                    return slot
                }
            }
        }
        for (slot in snapshot) {
            if (slot.inFlight.compareAndSet(expectedValue = 0, newValue = 1)) {
                return slot
            }
        }
        return null
    }

    private suspend fun spawnAndInitializeSecondaryLocked(workerIndex: Int): WasmWorkerSlot {
        val spawner = requireNotNull(workerSpawner)
        val slot = spawner(workerIndex)
        try {
            if (started) {
                slot.client.invoke(encodeWireRequest(EchoWireRequest.OnStart)).decodeUnitEnvelope()
            }
            lastAccountChanged?.let { accountReq ->
                slot.client.invoke(encodeWireRequest(accountReq)).decodeUnitEnvelope()
            }
            return slot
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                try {
                    slot.client.close()
                } catch (_: Throwable) {
                }
                try {
                    remoteResources.release(slot.callbackHandle)
                } catch (_: Throwable) {
                }
            }
            throw t
        }
    }

    suspend fun broadcast(request: EchoWireRequest) {
        if (request is EchoWireRequest.AuthAccountChanged) {
            lastAccountChanged = request
        }
        val snapshot = workers
        val encoded = encodeWireRequest(request)
        if (snapshot.size == 1) {
            runOnPrimary { it.client.invoke(encoded).decodeUnitEnvelope() }
            return
        }
        coroutineScope {
            for (slot in snapshot) {
                launch(Dispatchers.Default) {
                    slot.trackCall {
                        slot.client.invoke(encoded).decodeUnitEnvelope()
                    }
                }
            }
        }
    }

    /**
     * Enqueues a sibling-worker broadcast asynchronously per target worker so a guest host callback
     * (such as `SettingWrite`) never deadlocks when two workers write concurrently or stalls behind
     * a sibling worker busy with raw-stream reads.
     */
    suspend fun broadcastExceptAsync(excludeWorkerIndex: Int, request: EchoWireRequest) {
        if (closed.load()) return
        val targets = workers.filter { it.index != excludeWorkerIndex }
        if (targets.isEmpty()) return
        val encoded = encodeWireRequest(request)
        for (slot in targets) {
            val channel = getOrCreateBroadcastChannel(slot) ?: return
            channel.trySend(encoded)
        }
    }

    private suspend fun getOrCreateBroadcastChannel(slot: WasmWorkerSlot): Channel<ByteArray>? =
        asyncBroadcastLock.withLock {
            if (closed.load()) return@withLock null
            asyncBroadcastChannels.getOrPut(slot.index) { launchBroadcastChannel(slot) }
        }

    private fun launchBroadcastChannel(slot: WasmWorkerSlot): Channel<ByteArray> {
        val channel = Channel<ByteArray>(Channel.UNLIMITED)
        asyncBroadcastScope.launch {
            for (payload in channel) {
                if (closed.load()) break
                deliverBroadcastPayload(slot, payload)
            }
        }
        return channel
    }

    private suspend fun deliverBroadcastPayload(slot: WasmWorkerSlot, payload: ByteArray) {
        try {
            slot.trackCall {
                slot.client.invoke(payload).decodeUnitEnvelope()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    fun pauseAllDeadlines(): AutoCloseable? {
        val handles = workers.mapNotNull { it.client.pauseExecutionDeadline() }
        if (handles.isEmpty()) return null
        if (handles.size == 1) return handles[0]
        return AutoCloseable {
            for (handle in handles) {
                try {
                    handle.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    suspend fun shutdownAll(
        timeoutMs: Long,
        logger: NanoWasmExtensionLogger?,
        extensionId: String,
    ) {
        closed.store(true)
        lastAccountChanged = null
        asyncBroadcastScope.cancel()
        val snapshot = spawnLock.withLock { workers }
        val completed = withTimeoutOrNull(timeoutMs.milliseconds) {
            coroutineScope {
                for (slot in snapshot) {
                    launch(Dispatchers.Default) { shutdownSlotBestEffort(slot) }
                }
            }
            true
        }
        if (completed != true) {
            logger?.log(
                NanoWasmExtensionLogEvent(
                    extensionId = extensionId,
                    level = NanoWasmExtensionLogEvent.Level.Warning,
                    message = "Extension onUnload timed out after ${timeoutMs}ms",
                ),
            )
        }
        withContext(NonCancellable) {
            for (slot in snapshot) {
                try {
                    slot.client.close()
                } catch (_: Throwable) {
                }
            }
            // Release secondary callbacks first, primary last (primary callback's close tears down shared resources).
            for (slot in snapshot.asReversed()) {
                try {
                    remoteResources.release(slot.callbackHandle)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private suspend fun shutdownSlotBestEffort(slot: WasmWorkerSlot) {
        try {
            slot.client.shutdown()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    fun closeAllSync() {
        closed.store(true)
        lastAccountChanged = null
        asyncBroadcastScope.cancel()
        val snapshot = workers
        for (slot in snapshot) {
            try {
                slot.client.close()
            } catch (_: Throwable) {
            }
        }
        runBlockingOrImmediate(
            suspendBlock = {
                for (slot in snapshot.asReversed()) {
                    try {
                        remoteResources.release(slot.callbackHandle)
                    } catch (_: Throwable) {
                    }
                }
            },
            immediateFallback = {},
        )
    }
}

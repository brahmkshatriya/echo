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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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

internal class WasmWorkerSlot(
    val index: Int,
    val loaded: NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>,
    val callbackHandle: Long,
    val rawFactory: WireRawStreamFactory,
) {
    val inFlight: AtomicInt = AtomicInt(0)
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
    private val closed = AtomicBoolean(false)

    @Volatile
    private var workers: List<WasmWorkerSlot> = listOf(primary)

    @Volatile
    private var started: Boolean = false

    @Volatile
    private var lastAccountChanged: EchoWireRequest.AuthAccountChanged? = null

    val supportsConcurrentInvocations: Boolean
        get() = maxWorkers > 1 || primary.loaded.supportsConcurrentInvocations

    fun slotAt(index: Int): WasmWorkerSlot? = workers.getOrNull(index)

    suspend fun markStarted() {
        started = true
    }

    suspend fun <T> runOnPrimary(block: suspend (WasmWorkerSlot) -> T): T {
        primary.inFlight.addAndFetch(1).let { }
        return try {
            block(primary)
        } finally {
            primary.inFlight.addAndFetch(-1).let { }
        }
    }

    suspend fun <T> runParallel(block: suspend (WasmWorkerSlot) -> T): T {
        if (maxWorkers <= 1 || workerSpawner == null) {
            return runOnPrimary(block)
        }
        val slot = acquireParallelSlot()
        return try {
            block(slot)
        } finally {
            slot.inFlight.addAndFetch(-1).let { }
        }
    }

    private suspend fun acquireParallelSlot(): WasmWorkerSlot {
        val current = workers
        // Fast path: atomically claim any idle worker without taking spawnLock.
        for (slot in current) {
            if (slot.inFlight.compareAndSet(expectedValue = 0, newValue = 1)) {
                return slot
            }
        }
        // All existing workers are busy; lazily spawn another up to maxWorkers if allowed.
        if (current.size < maxWorkers && !closed.load()) {
            val spawned = spawnLock.withLock {
                if (closed.load()) return@withLock null
                val latest = workers
                latest.firstOrNull { it.inFlight.compareAndSet(expectedValue = 0, newValue = 1) }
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
        // Pool is at capacity: route to least-loaded worker.
        val chosen = workers.minByOrNull { it.inFlight.load() } ?: primary
        chosen.inFlight.addAndFetch(1).let { }
        return chosen
    }

    private suspend fun spawnAndInitializeSecondaryLocked(workerIndex: Int): WasmWorkerSlot {
        val spawner = requireNotNull(workerSpawner)
        val slot = spawner(workerIndex)
        try {
            if (started) {
                slot.loaded.api.invoke(encodeWireRequest(EchoWireRequest.OnStart)).decodeUnitEnvelope()
            }
            lastAccountChanged?.let { accountReq ->
                slot.loaded.api.invoke(encodeWireRequest(accountReq)).decodeUnitEnvelope()
            }
            return slot
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                try {
                    slot.loaded.close()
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
            runOnPrimary { it.loaded.api.invoke(encoded).decodeUnitEnvelope() }
            return
        }
        coroutineScope {
            for (slot in snapshot) {
                launch(Dispatchers.Default) {
                    slot.inFlight.addAndFetch(1).let { }
                    try {
                        slot.loaded.api.invoke(encoded).decodeUnitEnvelope()
                    } finally {
                        slot.inFlight.addAndFetch(-1).let { }
                    }
                }
            }
        }
    }

    suspend fun broadcastExcept(excludeWorkerIndex: Int, request: EchoWireRequest) {
        val targets = workers.filter { it.index != excludeWorkerIndex }
        if (targets.isEmpty()) return
        val encoded = encodeWireRequest(request)
        if (targets.size == 1) {
            val slot = targets[0]
            slot.inFlight.addAndFetch(1).let { }
            try {
                slot.loaded.api.invoke(encoded).decodeUnitEnvelope()
            } finally {
                slot.inFlight.addAndFetch(-1).let { }
            }
            return
        }
        coroutineScope {
            for (slot in targets) {
                launch(Dispatchers.Default) {
                    slot.inFlight.addAndFetch(1).let { }
                    try {
                        slot.loaded.api.invoke(encoded).decodeUnitEnvelope()
                    } finally {
                        slot.inFlight.addAndFetch(-1).let { }
                    }
                }
            }
        }
    }

    fun pauseAllDeadlines(): AutoCloseable? {
        val handles = workers.mapNotNull { it.loaded.pauseExecutionDeadline() }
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
                    slot.loaded.close()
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
            slot.loaded.shutdown()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    fun closeAllSync() {
        closed.store(true)
        lastAccountChanged = null
        val snapshot = workers
        for (slot in snapshot) {
            try {
                slot.loaded.close()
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

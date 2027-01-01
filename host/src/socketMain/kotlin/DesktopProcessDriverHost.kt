@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoDriverArtifact
import dev.brahmkshatriya.echo.manifest.EchoDriverKind
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerDeckState
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.protocol.EchoCbor
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val DRIVER_CONNECT_TIMEOUT = 10.seconds
private val DEFAULT_DRIVER_RPC_TIMEOUT = 120.seconds
private const val MAX_DRIVER_FRAME_BYTES: Int = 64 * 1024 * 1024

@Serializable
private data class DriverAuthHello(
    val auth: String,
    val supportsDeckPush: Boolean = false,
    val hostManagedCache: Boolean = false,
    val hostManagedHttpProxy: Boolean = false,
)

@Serializable
private data class DriverRpcRequest(
    val id: Long,
    val method: String,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is DriverRpcRequest &&
                id == other.id &&
                method == other.method &&
                payload.contentEquals(other.payload)
            )

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + method.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

@Serializable
private data class DriverRpcResponse(
    val id: Long,
    val ok: Boolean,
    val result: ByteArray = ByteArray(0),
    val error: String? = null,
    val code: String? = null,
    val event: String? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is DriverRpcResponse &&
                id == other.id &&
                ok == other.ok &&
                result.contentEquals(other.result) &&
                error == other.error &&
                code == other.code &&
                event == other.event
            )

    override fun hashCode(): Int {
        var hash = id.hashCode()
        hash = 31 * hash + ok.hashCode()
        hash = 31 * hash + result.contentHashCode()
        hash = 31 * hash + error.hashCode()
        hash = 31 * hash + code.hashCode()
        hash = 31 * hash + event.hashCode()
        return hash
    }
}

@Serializable
private data class DriverDeckPushPayload(
    val deckId: String,
    val state: EchoPlayerDeckState = EchoPlayerDeckState(),
    val events: List<EchoPlayerDeckEvent> = emptyList(),
)

@Serializable
private data class DriverDeckIdArg(
    val deckId: String,
)

@Serializable
private data class DriverAttachShmArg(
    val deckId: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val scale: String,
)

@Serializable
private data class DriverAnalyzerArg(
    val deckId: String,
    val active: Boolean,
    val fftSize: Int,
    val updateRateHz: Int,
    val smoothing: Float,
)

@Serializable
private data class DriverBoolReply(
    val ok: Boolean = false,
)

internal interface PlatformSpawnedProcess {
    val pid: Int
    fun isAlive(): Boolean
    fun terminate()
    fun reap()
}

internal expect fun driverDefaultCacheDir(): String

internal expect fun driverCurrentPid(): Int

internal expect fun driverRandomTokenHex(byteCount: Int): String

internal expect fun driverStageFiles(
    targetDir: String,
    files: Map<String, ByteArray>,
    executableRelPath: String,
    expectedMarker: String = "",
): String

internal expect val driverSupportsEnvToken: Boolean

internal expect fun driverSpawnProcess(
    executablePath: String,
    args: List<String>,
    workDir: String,
    extraEnv: Map<String, String> = emptyMap(),
): PlatformSpawnedProcess

/**
 * Spawns and communicates with a bundled [EchoDriverKind.DesktopProcess] helper binary over a
 * per-launch authenticated loopback TCP channel framed with 4-byte big-endian length-prefixed
 * binary CBOR messages.
 *
 * The child process is spawned lazily on the first [call] and torn down cleanly on [closeAsync].
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DesktopProcessDriverHost(
    private val packageId: String,
    override val platformKey: String,
    override val artifact: EchoDriverArtifact,
    archiveFiles: Map<String, ByteArray>,
    cacheBaseDir: String? = null,
    private val rpcTimeout: Duration = DEFAULT_DRIVER_RPC_TIMEOUT,
) : EchoNativeDriverHost {
    private val stageDir: String
    private val stagedExecutablePath: String
    private val resolvedCacheBaseDir: String

    init {
        require(artifact.kind == EchoDriverKind.DesktopProcess) {
            "Expected DesktopProcess driver, found ${artifact.kind}"
        }
        val cleanMain = normalizeArchiveEntryPath(artifact.path)
            ?: error("Invalid driver executable path '${artifact.path}'")
        val safePkg = validateSafeExtensionIdentifier(packageId, "packageId")
        val shaPrefix = artifact.sha256.lowercase().take(16).ifEmpty { "driver" }
        val baseDir = (cacheBaseDir ?: driverDefaultCacheDir()).trimEnd('/', '\\')
        resolvedCacheBaseDir = baseDir
        stageDir = "$baseDir/echo-drivers/$safePkg/$shaPrefix"
        val stageMarker = buildDriverStageMarker(artifact, archiveFiles, cleanMain)
        // Stage immediately and drop the in-memory ByteArray map so large driver binaries
        // (e.g. 10-15 MB executables) are never retained on the host heap.
        stagedExecutablePath = driverStageFiles(stageDir, archiveFiles, cleanMain, stageMarker)
    }

    private val startLock = Mutex()
    private val nextRequestId = AtomicLong(1L)
    private val deckSubscribersLock = Mutex()
    private val deckSubscribers = linkedMapOf<String, Channel<EchoPlayerDeckPollResult>>()
    private val unclaimedDeckPushes = linkedMapOf<String, EchoPlayerDeckPollResult>()
    private val hostMediaLock = Mutex()
    private val deckCacheConfigs = linkedMapOf<String, HostDeckCacheConfig>()
    private val deckActiveCacheFiles = linkedMapOf<String, String>()
    private var hostHttpProxy: HostHttpMethodProxy? = null
    private var hostDiskCache: HostDiskMediaCache? = null

    @Volatile
    private var closed = false

    @Volatile
    private var activeSession: DriverSession? = null

    private class DriverSession(
        val process: PlatformSpawnedProcess,
        val selector: SelectorManager,
        val socket: Socket,
        val readChannel: ByteReadChannel,
        val writeChannel: ByteWriteChannel,
        val scope: CoroutineScope,
        val supportsDeckPush: Boolean,
        val hostManagedCache: Boolean,
        val hostManagedHttpProxy: Boolean,
    ) {
        val writeLock = Mutex()
        val pendingLock = Mutex()
        val pending = linkedMapOf<Long, CompletableDeferred<DriverRpcResponse>>()
        var disconnectReason: String? = null
        lateinit var readerJob: Job
    }

    override suspend fun call(method: String, payload: ByteArray): ByteArray {
        if (closed) {
            throw EchoError.Custom("driver-closed", "Native driver for '$packageId' is closed").asException()
        }
        val session = ensureSession()
        if (session.hostManagedCache) {
            when (method) {
                "cacheStats" -> return handleHostCacheStats(payload)
                "clearCache" -> return handleHostClearCache(payload)
                "createDeck" -> return handleHostCreateDeck(session, payload)
            }
        }
        if (session.hostManagedCache || session.hostManagedHttpProxy) {
            if (method == "load" || method == "__player.load") {
                return handleHostLoad(session, method, payload)
            }
            when (method) {
                "stop", "__player.stop" -> clearHostDeckMedia(payload, removeConfig = false)
                "closeDeck", "__player.closeDeck" -> clearHostDeckMedia(payload, removeConfig = true)
            }
        }
        return sendDriverRpc(session, method, payload)
    }

    private suspend fun sendDriverRpc(
        session: DriverSession,
        method: String,
        payload: ByteArray,
    ): ByteArray {
        val id = nextRequestId.addAndFetch(1L)
        val requestFrame = EchoCbor.encodeToByteArray(
            DriverRpcRequest(id = id, method = method, payload = payload),
        )
        val deferred = CompletableDeferred<DriverRpcResponse>()
        val deadReason = session.pendingLock.withLock {
            val alreadyDead = session.disconnectReason
            if (alreadyDead == null) {
                session.pending[id] = deferred
            }
            alreadyDead
        }
        if (deadReason != null) {
            throw EchoError.Custom("driver-disconnected", deadReason).asException(deadReason)
        }
        try {
            session.writeLock.withLock {
                writeLengthPrefixedFrame(session.writeChannel, requestFrame)
            }
            val response = withTimeout(rpcTimeout) { deferred.await() }
            if (!response.ok) {
                val code = response.code?.takeIf(String::isNotBlank) ?: "driver-error"
                val msg = response.error?.takeIf(String::isNotBlank) ?: "Native driver method '$method' failed"
                throw EchoError.Custom(code, msg).asException(msg)
            }
            return response.result
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                session.pendingLock.withLock { session.pending.remove(id) }
            }
            if (t !is CancellationException && !session.process.isAlive()) {
                teardownSession(session, reason = t.message ?: "Driver process exited")
            }
            throw t
        }
    }

    private suspend fun getOrCreateHostDiskCache(): HostDiskMediaCache = hostMediaLock.withLock {
        hostDiskCache ?: HostDiskMediaCache(resolvedCacheBaseDir).also { hostDiskCache = it }
    }

    private suspend fun getOrCreateHostHttpProxy(): HostHttpMethodProxy = hostMediaLock.withLock {
        hostHttpProxy ?: HostHttpMethodProxy().also { hostHttpProxy = it }
    }

    private suspend fun handleHostCacheStats(payload: ByteArray): ByteArray {
        val arg = decodeOptionalCbor(payload, HostCacheStatsArg())
        val reply = getOrCreateHostDiskCache().stats(arg.cacheName)
        return EchoCbor.encodeToByteArray(reply)
    }

    private suspend fun handleHostClearCache(payload: ByteArray): ByteArray {
        val arg = decodeOptionalCbor(payload, HostCacheStatsArg())
        val [hasOpen, activeFiles] = hostMediaLock.withLock {
            val names = deckActiveCacheFiles.values.map { it.substringAfterLast('/').substringAfterLast('\\') }.toSet()
            (deckCacheConfigs.isNotEmpty() || deckActiveCacheFiles.isNotEmpty()) to names
        }
        val reply = getOrCreateHostDiskCache().clear(arg.cacheName, hasOpen, activeFiles)
        return EchoCbor.encodeToByteArray(reply)
    }

    private suspend fun handleHostCreateDeck(session: DriverSession, payload: ByteArray): ByteArray {
        val cacheArg = decodeOptionalCbor(payload, HostCreateDeckCacheArg())
        val replyBytes = sendDriverRpc(session, "createDeck", payload)
        val deckConfig = cacheArg.toDeckCacheConfigOrNull()
        if (deckConfig != null && !isEmptyOrNullCbor(replyBytes)) {
            val deckId = runCatching {
                EchoCbor.decodeFromByteArray<HostCreateDeckIdReply>(replyBytes).deckId
            }.getOrNull()
            if (deckId != null) {
                hostMediaLock.withLock { deckCacheConfigs[deckId] = deckConfig }
            }
        }
        return replyBytes
    }

    private suspend fun handleHostLoad(
        session: DriverSession,
        method: String,
        payload: ByteArray,
    ): ByteArray {
        val arg = if (isEmptyOrNullCbor(payload)) {
            null
        } else {
            runCatching { EchoCbor.decodeFromByteArray<DirectDriverLoadArg>(payload) }.getOrNull()
        } ?: return sendDriverRpc(session, method, payload)

        clearDeckProxyAndCacheState(arg.deckId, removeConfig = false)
        val canonicalUri = arg.uriOverride ?: arg.source.uri
            ?: if (arg.source.kind == "merged") "kmplayer-merged://stream" else null

        val needsHostProxy = arg.source.hasProxyUrl() || (session.hostManagedHttpProxy && arg.source.hasNonGetMethod())
        if (needsHostProxy) {
            val proxy = getOrCreateHostHttpProxy()
            val rewritten = rewriteSourceForHostProxy(
                deckId = arg.deckId,
                source = arg.source,
                proxy = proxy,
                rewriteNonGet = session.hostManagedHttpProxy,
                uriOverride = arg.uriOverride,
            )
            val rewrittenPayload = EchoCbor.encodeToByteArray(
                arg.copy(source = rewritten, uriOverride = canonicalUri),
            )
            return sendDriverRpc(session, method, rewrittenPayload)
        }

        val cacheCfg = if (session.hostManagedCache) {
            hostMediaLock.withLock { deckCacheConfigs[arg.deckId] }
        } else {
            null
        }
        val httpUri = arg.uriOverride ?: arg.source.uri
        if (cacheCfg == null ||
            arg.source.kind != "http" ||
            !arg.source.cacheable ||
            isHlsOrManifestSource(arg.source) ||
            httpUri == null ||
            !isHttpUrl(httpUri) ||
            isLoopbackHttpUrl(httpUri)
        ) {
            return sendDriverRpc(session, method, payload)
        }

        val cache = getOrCreateHostDiskCache()
        val cachedPath = cache.cachedFilePath(cacheCfg, httpUri, arg.source.headers)
        if (cachedPath != null) {
            val localArg = arg.copy(
                source = DirectDriverSourceDto(
                    kind = "local",
                    uri = cachedPath,
                    mimeType = arg.source.mimeType,
                ),
                uriOverride = canonicalUri,
            )
            val cachedResult = runCatching {
                sendDriverRpc(session, method, EchoCbor.encodeToByteArray(localArg))
            }
            if (cachedResult.isSuccess) {
                hostMediaLock.withLock { deckActiveCacheFiles[arg.deckId] = cachedPath }
                return cachedResult.getOrThrow()
            }
            val err = cachedResult.exceptionOrNull()
            if (err is CancellationException) throw err
            cache.invalidate(cacheCfg, httpUri, arg.source.headers)
        }

        val reply = sendDriverRpc(session, method, payload)
        cache.storeAsync(cacheCfg, httpUri, arg.source.headers)
        return reply
    }

    private suspend fun clearHostDeckMedia(payload: ByteArray, removeConfig: Boolean) {
        if (isEmptyOrNullCbor(payload)) return
        val deckId = runCatching {
            EchoCbor.decodeFromByteArray<DriverDeckIdArg>(payload).deckId
        }.getOrNull() ?: return
        clearDeckProxyAndCacheState(deckId, removeConfig)
    }

    private suspend fun clearDeckProxyAndCacheState(deckId: String, removeConfig: Boolean) {
        val proxy = hostMediaLock.withLock {
            deckActiveCacheFiles.remove(deckId)
            if (removeConfig) deckCacheConfigs.remove(deckId)
            hostHttpProxy
        }
        proxy?.clearDeck(deckId)
    }

    private suspend fun closeHostMediaHelpers() {
        val [proxy, cache] = hostMediaLock.withLock {
            deckCacheConfigs.clear()
            deckActiveCacheFiles.clear()
            val p = hostHttpProxy.also { hostHttpProxy = null }
            val c = hostDiskCache.also { hostDiskCache = null }
            p to c
        }
        proxy?.close()
        cache?.close()
    }

    private inline fun <reified T> decodeOptionalCbor(payload: ByteArray, default: T): T {
        if (isEmptyOrNullCbor(payload)) return default
        return runCatching { EchoCbor.decodeFromByteArray<T>(payload) }.getOrDefault(default)
    }

    override suspend fun pollDeckStateDirect(driverDeckId: String): EchoPlayerDeckPollResult? {
        val raw = call(
            method = "__player.pollState",
            payload = EchoCbor.encodeToByteArray(DriverDeckIdArg(driverDeckId)),
        )
        if (isEmptyOrNullCbor(raw)) return null
        return EchoCbor.decodeFromByteArray<EchoPlayerDeckPollResult>(raw)
    }

    override fun observeDeckUpdatesDirect(driverDeckId: String): Flow<EchoPlayerDeckPollResult>? {
        val session = activeSession ?: return null
        if (!session.supportsDeckPush) return null
        return channelFlow {
            val sub = registerDeckSubscriber(session, driverDeckId) ?: return@channelFlow
            try {
                for (update in sub) {
                    send(update)
                }
            } finally {
                unregisterDeckSubscriber(driverDeckId, sub)
            }
        }
    }

    private suspend fun registerDeckSubscriber(
        session: DriverSession,
        driverDeckId: String,
    ): Channel<EchoPlayerDeckPollResult>? {
        val sub = Channel<EchoPlayerDeckPollResult>(Channel.UNLIMITED)
        var pending: EchoPlayerDeckPollResult? = null
        val registered = deckSubscribersLock.withLock {
            if (closed || activeSession !== session) {
                false
            } else {
                deckSubscribers[driverDeckId]?.close()
                deckSubscribers[driverDeckId] = sub
                pending = unclaimedDeckPushes.remove(driverDeckId)
                true
            }
        }
        if (!registered) {
            sub.close()
            return null
        }
        pending?.let { sub.trySend(it) }
        return sub
    }

    private suspend fun unregisterDeckSubscriber(
        driverDeckId: String,
        sub: Channel<EchoPlayerDeckPollResult>,
    ) = withContext(NonCancellable) {
        deckSubscribersLock.withLock {
            if (deckSubscribers[driverDeckId] === sub) {
                deckSubscribers.remove(driverDeckId)
            }
        }
        sub.close()
    }

    override suspend fun attachVideoShmDirect(
        driverDeckId: String,
        maxWidth: Int,
        maxHeight: Int,
        scale: String,
    ): EchoDriverShmVideoHandle? {
        val raw = call(
            method = "__player.attachVideoShm",
            payload = EchoCbor.encodeToByteArray(
                DriverAttachShmArg(driverDeckId, maxWidth, maxHeight, scale),
            ),
        )
        if (isEmptyOrNullCbor(raw)) return null
        return EchoCbor.decodeFromByteArray<EchoDriverShmVideoHandle>(raw)
    }

    override suspend fun detachVideoShmDirect(driverDeckId: String) {
        if (activeSession == null) return
        try {
            call(
                method = "__player.detachVideoShm",
                payload = EchoCbor.encodeToByteArray(DriverDeckIdArg(driverDeckId)),
            )
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    override suspend fun setAudioAnalyzerActiveDirect(
        driverDeckId: String,
        active: Boolean,
        fftSize: Int,
        updateRateHz: Int,
        smoothing: Float,
    ): Boolean {
        val raw = call(
            method = "__player.setAudioAnalyzer",
            payload = EchoCbor.encodeToByteArray(
                DriverAnalyzerArg(driverDeckId, active, fftSize, updateRateHz, smoothing),
            ),
        )
        return !isEmptyOrNullCbor(raw) &&
            runCatching { EchoCbor.decodeFromByteArray<DriverBoolReply>(raw).ok }.getOrDefault(false)
    }

    override suspend fun pollAudioAnalyzerFrameDirect(driverDeckId: String): EchoDriverAudioFrame? {
        val raw = call(
            method = "__player.pollAudioAnalyzer",
            payload = EchoCbor.encodeToByteArray(DriverDeckIdArg(driverDeckId)),
        )
        if (isEmptyOrNullCbor(raw)) return null
        return EchoCbor.decodeFromByteArray<EchoDriverAudioFrame>(raw)
    }

    override suspend fun closeAsync() {
        closed = true
        val session = startLock.withLock {
            activeSession.also { activeSession = null }
        }
        withContext(NonCancellable) {
            if (session != null) {
                sendShutdownBestEffort(session)
                teardownSession(session, reason = "Driver closed")
            }
            closeHostMediaHelpers()
        }
    }

    override fun close() {
        closed = true
        runBlockingOrImmediate(
            suspendBlock = { closeAsync() },
            immediateFallback = {
                val session = activeSession
                activeSession = null
                session?.let { closeSessionImmediate(it) }
            },
        )
    }

    private suspend fun ensureSession(): DriverSession {
        activeSession?.takeIf { it.process.isAlive() }?.let { return it }
        return startLock.withLock {
            check(!closed) { "Native driver for '$packageId' is closed" }
            activeSession?.takeIf { it.process.isAlive() }?.let { return@withLock it }
            activeSession?.let { teardownSession(it, reason = "Driver process restarted") }
            val created = spawnSession()
            activeSession = created
            created
        }
    }

    private suspend fun spawnSession(): DriverSession = withContext(Dispatchers.Default) {
        val exePath = stagedExecutablePath
        val selector = SelectorManager(Dispatchers.Default)
        var server: ServerSocket? = null
        var socket: Socket? = null
        var process: PlatformSpawnedProcess? = null
        try {
            val bound = aSocket(selector).tcp().bind(InetSocketAddress("127.0.0.1", 0))
            server = bound
            val port = (bound.localAddress as InetSocketAddress).port
            val token = driverRandomTokenHex(16)
            val useEnvToken = driverSupportsEnvToken
            val args = buildList {
                add("--port")
                add(port.toString())
                if (!useEnvToken) {
                    add("--token")
                    add(token)
                }
                add("--parent-pid")
                add(driverCurrentPid().toString())
                addAll(artifact.args)
            }
            val extraEnv = if (useEnvToken) mapOf("ECHO_DRIVER_TOKEN" to token) else emptyMap()
            val spawned = driverSpawnProcess(exePath, args, stageDir, extraEnv)
            process = spawned

            val accepted = withTimeout(DRIVER_CONNECT_TIMEOUT) { bound.accept() }
            socket = accepted
            // Close listening socket immediately after single child connects.
            server = null
            try { bound.close() } catch (_: Throwable) {}
            val readCh = accepted.openReadChannel()
            val writeCh = accepted.openWriteChannel(autoFlush = false)

            val helloFrame = withTimeout(DRIVER_CONNECT_TIMEOUT) {
                readLengthPrefixedFrame(readCh)
            } ?: error("Native driver exited before authenticating")
            val hello = EchoCbor.decodeFromByteArray<DriverAuthHello>(helloFrame)
            if (!constantTimeEquals(hello.auth, token)) {
                error("Native driver failed authentication handshake")
            }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = DriverSession(
                process = spawned,
                selector = selector,
                socket = accepted,
                readChannel = readCh,
                writeChannel = writeCh,
                scope = scope,
                supportsDeckPush = hello.supportsDeckPush,
                hostManagedCache = hello.hostManagedCache,
                hostManagedHttpProxy = hello.hostManagedHttpProxy,
            )
            val readerJob = scope.launch(start = CoroutineStart.LAZY) {
                readResponseLoop(session)
            }
            session.readerJob = readerJob
            readerJob.start()
            session
        } catch (t: Throwable) {
            try { socket?.close() } catch (_: Throwable) {}
            try { server?.close() } catch (_: Throwable) {}
            try { selector.close() } catch (_: Throwable) {}
            process?.let {
                try { it.terminate() } catch (_: Throwable) {}
                try { it.reap() } catch (_: Throwable) {}
            }
            throw t
        }
    }

    private suspend fun readResponseLoop(session: DriverSession) {
        var disconnectReason = "Native driver disconnected"
        try {
            while (coroutineContext.isActive) {
                val frame = readLengthPrefixedFrame(session.readChannel) ?: break
                if (frame.isEmpty()) continue
                val response = runCatching {
                    EchoCbor.decodeFromByteArray<DriverRpcResponse>(frame)
                }.getOrNull() ?: continue
                if (response.id == 0L && response.event == "__player.deckUpdate") {
                    dispatchDeckPush(response.result)
                    continue
                }
                val deferred = session.pendingLock.withLock { session.pending.remove(response.id) }
                deferred?.complete(response)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            disconnectReason = t.message ?: "Native driver read error"
        } finally {
            withContext(NonCancellable) {
                teardownSession(session, disconnectReason)
            }
        }
    }

    private suspend fun failSessionPending(session: DriverSession, reason: String) {
        val orphaned = session.pendingLock.withLock {
            if (session.disconnectReason == null) {
                session.disconnectReason = reason
            }
            session.pending.values.toList().also { session.pending.clear() }
        }
        if (orphaned.isEmpty()) return
        val err = EchoError.Custom("driver-disconnected", reason).asException(reason)
        for (deferred in orphaned) {
            deferred.completeExceptionally(err)
        }
    }

    private suspend fun sendShutdownBestEffort(session: DriverSession) {
        try {
            val shutdownFrame = EchoCbor.encodeToByteArray(
                DriverRpcRequest(id = 0L, method = "__shutdown", payload = ByteArray(0)),
            )
            session.writeLock.withLock {
                writeLengthPrefixedFrame(session.writeChannel, shutdownFrame)
            }
            repeat(6) {
                if (!session.process.isAlive()) return
                delay(50.milliseconds)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    private suspend fun dispatchDeckPush(payload: ByteArray) {
        if (isEmptyOrNullCbor(payload)) return
        val push = runCatching {
            EchoCbor.decodeFromByteArray<DriverDeckPushPayload>(payload)
        }.getOrNull() ?: return
        val result = EchoPlayerDeckPollResult(state = push.state, events = push.events)
        val subscriber = deckSubscribersLock.withLock {
            val existingSub = deckSubscribers[push.deckId]
            if (existingSub == null) {
                val prev = unclaimedDeckPushes[push.deckId]
                if (prev == null && unclaimedDeckPushes.size >= 32) {
                    unclaimedDeckPushes.keys.firstOrNull()?.let(unclaimedDeckPushes::remove)
                }
                unclaimedDeckPushes[push.deckId] = if (prev != null && prev.events.isNotEmpty()) {
                    result.copy(events = prev.events + result.events)
                } else {
                    result
                }
            }
            existingSub
        }
        subscriber?.trySend(result)
    }

    private suspend fun failDeckSubscribers(reason: String) {
        val subs = deckSubscribersLock.withLock {
            unclaimedDeckPushes.clear()
            deckSubscribers.values.toList().also { deckSubscribers.clear() }
        }
        if (subs.isEmpty()) return
        val err = EchoError.Custom("driver-disconnected", reason).asException(reason)
        for (sub in subs) {
            sub.close(err)
        }
    }

    private suspend fun teardownSession(session: DriverSession, reason: String) {
        if (activeSession === session) {
            activeSession = null
        }
        failSessionPending(session, reason)
        failDeckSubscribers(reason)
        closeHostMediaHelpers()
        closeSessionImmediate(session)
    }

    private fun closeSessionImmediate(session: DriverSession) {
        try { session.readerJob.cancel(null) } catch (_: Throwable) {}
        try { session.scope.cancel() } catch (_: Throwable) {}
        try { session.socket.close() } catch (_: Throwable) {}
        try { session.selector.close() } catch (_: Throwable) {}
        if (session.process.isAlive()) {
            try { session.process.terminate() } catch (_: Throwable) {}
        }
        try { session.process.reap() } catch (_: Throwable) {}
    }
}

internal suspend fun writeLengthPrefixedFrame(channel: ByteWriteChannel, payload: ByteArray) {
    require(payload.size <= MAX_DRIVER_FRAME_BYTES) {
        "Native driver frame exceeds max size ($MAX_DRIVER_FRAME_BYTES bytes): ${payload.size}"
    }
    val len = payload.size
    val header = byteArrayOf(
        ((len ushr 24) and 0xFF).toByte(),
        ((len ushr 16) and 0xFF).toByte(),
        ((len ushr 8) and 0xFF).toByte(),
        (len and 0xFF).toByte(),
    )
    channel.writeFully(header, 0, 4)
    if (len > 0) {
        channel.writeFully(payload, 0, len)
    }
    channel.flush()
}

internal suspend fun readLengthPrefixedFrame(channel: ByteReadChannel): ByteArray? {
    val header = ByteArray(4)
    val headerRead = readExact(channel, header)
    if (headerRead == 0) return null
    if (headerRead < 4) error("Truncated native driver frame header ($headerRead/4 bytes)")
    val len = ((header[0].toInt() and 0xFF) shl 24) or
        ((header[1].toInt() and 0xFF) shl 16) or
        ((header[2].toInt() and 0xFF) shl 8) or
        (header[3].toInt() and 0xFF)
    if (len !in 0..MAX_DRIVER_FRAME_BYTES) {
        error("Invalid native driver frame size: $len (max $MAX_DRIVER_FRAME_BYTES)")
    }
    if (len == 0) return ByteArray(0)
    val body = ByteArray(len)
    val bodyRead = readExact(channel, body)
    if (bodyRead < len) error("Truncated native driver frame body ($bodyRead/$len bytes)")
    return body
}

private suspend fun readExact(channel: ByteReadChannel, dest: ByteArray): Int {
    var offset = 0
    while (offset < dest.size) {
        val n = channel.readAvailable(dest, offset, dest.size - offset)
        if (n < 0) return offset
        offset += n
    }
    return offset
}

internal fun constantTimeEquals(a: String, b: String): Boolean {
    val aBytes = a.encodeToByteArray()
    val bBytes = b.encodeToByteArray()
    var diff = aBytes.size xor bBytes.size
    for (i in bBytes.indices) {
        val ab = if (i < aBytes.size) aBytes[i].toInt() else 0
        diff = diff or (ab xor bBytes[i].toInt())
    }
    return diff == 0
}

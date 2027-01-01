@file:OptIn(ExperimentalAtomicApi::class, ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.extensions.kmplayer.driver

import dev.brahmkshatriya.kmplayer.KMAudioAnalyzer
import dev.brahmkshatriya.kmplayer.KMAudioAnalyzerConfig
import dev.brahmkshatriya.kmplayer.KMBackendKind
import dev.brahmkshatriya.kmplayer.KMCacheConfig
import dev.brahmkshatriya.kmplayer.KMMediaSource
import dev.brahmkshatriya.kmplayer.KMMediaSourceType
import dev.brahmkshatriya.kmplayer.KMMediaStatus
import dev.brahmkshatriya.kmplayer.KMPlayer
import dev.brahmkshatriya.kmplayer.KMPlayerConfig
import dev.brahmkshatriya.kmplayer.KMPlayerError
import dev.brahmkshatriya.kmplayer.KMPlayerEvent
import dev.brahmkshatriya.kmplayer.KMPlayerState
import dev.brahmkshatriya.kmplayer.KMResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.milliseconds

private const val MIN_CACHE_SIZE_MB = 100
private const val MAX_CACHE_SIZE_MB = 50 * 1024
private const val URI_HEX_CHARS = "0123456789ABCDEF"

internal interface DriverShmVideoController {
    suspend fun attach(deckId: String, player: KMPlayer, maxWidth: Int, maxHeight: Int, scale: String): DriverShmHandleReply?
    suspend fun detach(deckId: String)
    suspend fun closeAll()
}

internal interface DriverHttpMethodProxy {
    suspend fun register(
        deckId: String,
        upstreamUrl: String,
        method: String,
        headers: Map<String, String>,
    ): String

    suspend fun clearDeck(deckId: String)
    suspend fun close()
}

internal class ManagedDriverDeck(
    val id: String,
    val player: KMPlayer,
    val enableAudioAnalyzer: Boolean,
    workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onDeckUpdate: (suspend (DriverDeckPushDto) -> Unit)? = null,
) {
    val scope = CoroutineScope(SupervisorJob() + workerDispatcher)
    val eventsLock = Mutex()
    val pendingEvents = mutableListOf<DriverDeckEventDto>()
    val pushLock = Mutex()
    val analyzerLock = Mutex()
    var analyzer: KMAudioAnalyzer? = null
    var analyzerJob: Job? = null

    @Volatile
    var latestAudioFrame: DriverAudioFrameReply? = null

    @Volatile
    var customLoadedUri: String? = null

    init {
        scope.launch {
            player.events.collect { evt ->
                val mapped = when (evt) {
                    KMPlayerEvent.MediaLoaded -> DriverDeckEventDto.MediaLoaded
                    KMPlayerEvent.MediaEnded -> DriverDeckEventDto.MediaEnded
                    is KMPlayerEvent.PlaybackError -> DriverDeckEventDto.Error(
                        code = evt.error.code,
                        message = formatKmPlayerErrorMessage(evt.error),
                    )
                }
                eventsLock.withLock {
                    if (pendingEvents.size < 64) pendingEvents += mapped
                }
                if (onDeckUpdate != null) {
                    pushCurrentUpdate()
                }
            }
        }
        if (onDeckUpdate != null) {
            scope.launch {
                var first = true
                player.state.collect {
                    if (first) {
                        first = false
                        return@collect
                    }
                    pushCurrentUpdate()
                }
            }
        }
    }

    fun snapshotStateDto(): DriverDeckStateDto {
        val raw = player.state.value
        val livePositionMs = player.position.inWholeMilliseconds.coerceAtLeast(0L)
        val rawDto = raw.toDto(player.capabilities.backend).copy(positionMs = livePositionMs)
        val customUri = customLoadedUri
        return if (customUri != null) rawDto.copy(uri = customUri) else rawDto
    }

    private suspend fun pushCurrentUpdate() {
        val sink = onDeckUpdate ?: return
        val push = pushLock.withLock {
            DriverDeckPushDto(
                deckId = id,
                state = snapshotStateDto(),
                events = drainEvents(),
            )
        }
        sink(push)
    }

    suspend fun drainEvents(): List<DriverDeckEventDto> = eventsLock.withLock {
        if (pendingEvents.isEmpty()) return@withLock emptyList()
        pendingEvents.toList().also { pendingEvents.clear() }
    }

    suspend fun setAnalyzerActive(
        active: Boolean,
        fftSize: Int,
        updateRateHz: Int,
        smoothing: Float,
    ): Boolean = analyzerLock.withLock {
        if (!active) {
            stopAnalyzerLocked()
            return@withLock true
        }
        if (!enableAudioAnalyzer) return@withLock false
        stopAnalyzerLocked()
        val created = (
            player.createAudioAnalyzer(
                KMAudioAnalyzerConfig(
                    fftSize = fftSize,
                    updateRateHz = updateRateHz,
                    smoothing = smoothing,
                ),
            ) as? KMResult.Success
            )?.value ?: return@withLock false
        analyzer = created
        analyzerJob = scope.launch {
            created.frames.collect { frame ->
                latestAudioFrame = frame?.let {
                    DriverAudioFrameReply(
                        sampleRateHz = it.sampleRateHz,
                        fftSize = it.fftSize,
                        frequencyResolutionHz = it.frequencyResolutionHz,
                        magnitudesDb = it.magnitudesDb,
                        peak = it.peak,
                    )
                }
            }
        }
        true
    }

    private fun stopAnalyzerLocked() {
        analyzerJob?.cancel()
        analyzerJob = null
        try {
            analyzer?.close()
        } catch (_: Throwable) {
        }
        analyzer = null
        latestAudioFrame = null
    }

    fun close() {
        analyzerJob?.cancel()
        try {
            analyzer?.close()
        } catch (_: Throwable) {
        }
        scope.cancel()
        try {
            player.close()
        } catch (_: Throwable) {
        }
    }
}

internal class KmPlayerDriverEngine(
    private val platformName: String,
    private val supportsAudioOffload: Boolean,
    private val supportsVideoShm: Boolean,
    private val cacheDirResolver: (cacheName: String) -> String?,
    private val shmController: DriverShmVideoController? = null,
    private val httpMethodProxy: DriverHttpMethodProxy? = null,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val customLoadHandler: (suspend (ManagedDriverDeck, DriverSourceDto, Boolean, String?) -> Boolean)? = null,
    private val supportsVideoOutput: Boolean = supportsVideoShm,
    private val onDeckCreated: ((String, KMPlayer) -> Unit)? = null,
    private val onDeckClosed: ((String) -> Unit)? = null,
    private val onDeckUpdate: (suspend (DriverDeckPushDto) -> Unit)? = null,
) {
    private val decksLock = Mutex()
    private val decks = linkedMapOf<String, ManagedDriverDeck>()
    private val nextDeckId = AtomicLong(1L)

    @Volatile
    private var lastKnownBackend: String = "KMPlayer"

    suspend fun activeDeckCount(): Int = decksLock.withLock { decks.size }

    suspend fun dispatch(method: String, payload: ByteArray): ByteArray = when (method) {
        "info" -> handleInfo()
        "cacheStats" -> handleCacheStats(payload)
        "clearCache" -> handleClearCache(payload)
        "createDeck" -> handleCreateDeck(payload)
        "load", "__player.load" -> handleLoad(payload)
        "play", "__player.play" -> handleSimpleDeckAction(payload) { it.player.play() }
        "pause", "__player.pause" -> handleSimpleDeckAction(payload) { it.player.pause() }
        "stop", "__player.stop" -> handleStop(payload)
        "seekTo", "__player.seekTo" -> handleSeekTo(payload)
        "setVolume", "__player.setVolume" -> handleSetVolume(payload)
        "setMuted", "__player.setMuted" -> handleSetMuted(payload)
        "setSpeed", "__player.setSpeed" -> handleSetSpeed(payload)
        "setAudioOutput", "__player.setAudioOutput" -> handleSetAudioOutput(payload)
        "closeDeck", "__player.closeDeck" -> handleCloseDeck(payload)
        "__player.pollState" -> handlePollState(payload)
        "__player.attachVideoShm" -> handleAttachVideoShm(payload)
        "__player.detachVideoShm" -> handleDetachVideoShm(payload)
        "__player.setAudioAnalyzer" -> handleSetAudioAnalyzer(payload)
        "__player.pollAudioAnalyzer" -> handlePollAudioAnalyzer(payload)
        else -> throw IllegalArgumentException("Unknown kmplayer-driver method: '$method'")
    }

    suspend fun closeAll() {
        shmController?.closeAll()
        httpMethodProxy?.close()
        val all = decksLock.withLock { decks.values.toList().also { decks.clear() } }
        for (deck in all) {
            onDeckClosed?.invoke(deck.id)
            deck.close()
        }
    }

    private suspend fun handleInfo(): ByteArray {
        val count = decksLock.withLock { decks.size }
        return DriverCbor.encodeToByteArray(
            DriverInfoReply(
                backend = lastKnownBackend,
                platform = platformName,
                supportsAudioOffload = supportsAudioOffload,
                supportsVideoShm = supportsVideoShm,
                cacheDir = cacheDirResolver("echo-media"),
                activeDecks = count,
            ),
        )
    }

    private fun handleCacheStats(payload: ByteArray): ByteArray {
        val arg = decodeOptional(payload, DriverCacheStatsArg())
        val dirPath = cacheDirResolver(arg.cacheName)
            ?: return DriverCbor.encodeToByteArray(DriverCacheStatsReply(supported = false))
        val dir = Path(dirPath)
        val meta = runCatching { SystemFileSystem.metadataOrNull(dir) }.getOrNull()
        if (meta?.isDirectory != true) {
            return DriverCbor.encodeToByteArray(DriverCacheStatsReply(supported = true, fileCount = 0, totalBytes = 0L))
        }
        val walked = walkCacheEntries(dir)
        var fileCount = 0
        var totalBytes = 0L
        for (file in walked.files) {
            val fileMeta = runCatching { SystemFileSystem.metadataOrNull(file) }.getOrNull() ?: continue
            if (!fileMeta.isRegularFile) continue
            totalBytes += fileMeta.size.coerceAtLeast(0L)
            if (!isAuxiliaryCacheFile(file.name)) {
                fileCount++
            }
        }
        return DriverCbor.encodeToByteArray(
            DriverCacheStatsReply(supported = true, fileCount = fileCount, totalBytes = totalBytes),
        )
    }

    private suspend fun handleClearCache(payload: ByteArray): ByteArray {
        val arg = decodeOptional(payload, DriverCacheStatsArg())
        val dirPath = cacheDirResolver(arg.cacheName)
            ?: return DriverCbor.encodeToByteArray(DriverClearCacheReply(supported = false))
        val dir = Path(dirPath)
        val meta = runCatching { SystemFileSystem.metadataOrNull(dir) }.getOrNull()
        if (meta?.isDirectory != true) {
            return DriverCbor.encodeToByteArray(DriverClearCacheReply(supported = true))
        }
        val activeSnapshot = snapshotActiveCacheFiles()
        val walked = walkCacheEntries(dir)
        var deletedFiles = 0
        var freedBytes = 0L
        for (entry in walked.files) {
            val name = entry.name
            if (shouldSkipCacheDelete(name, activeSnapshot.hasOpenDecks, activeSnapshot.activeFileNames)) {
                continue
            }
            val fileMeta = runCatching { SystemFileSystem.metadataOrNull(entry) }.getOrNull() ?: continue
            if (!fileMeta.isRegularFile) continue
            val size = fileMeta.size.coerceAtLeast(0L)
            val deleted = runCatching {
                SystemFileSystem.delete(entry, mustExist = false)
                !SystemFileSystem.exists(entry)
            }.getOrDefault(false)
            if (deleted) {
                if (!isAuxiliaryCacheFile(name)) {
                    deletedFiles++
                }
                freedBytes += size
            }
        }
        for (subdir in walked.subdirs.asReversed()) {
            val empty = runCatching { SystemFileSystem.list(subdir).isEmpty() }.getOrDefault(false)
            if (empty) {
                runCatching { SystemFileSystem.delete(subdir, mustExist = false) }.let { }
            }
        }
        return DriverCbor.encodeToByteArray(
            DriverClearCacheReply(supported = true, deletedFiles = deletedFiles, freedBytes = freedBytes),
        )
    }

    private data class ActiveCacheSnapshot(
        val hasOpenDecks: Boolean,
        val activeFileNames: Set<String>,
    )

    private suspend fun snapshotActiveCacheFiles(): ActiveCacheSnapshot = decksLock.withLock {
        val activeNames = mutableSetOf<String>()
        for (deck in decks.values) {
            val uri = deck.player.state.value.uri ?: continue
            if (uri.startsWith("file://", ignoreCase = true)) {
                val fileName = uri.substringBefore('?').substringBefore('#').substringAfterLast('/')
                if (fileName.isNotEmpty()) {
                    activeNames += fileName
                    activeNames += percentDecodeMinimal(fileName)
                }
            }
        }
        ActiveCacheSnapshot(hasOpenDecks = decks.isNotEmpty(), activeFileNames = activeNames)
    }

    private suspend fun handleCreateDeck(payload: ByteArray): ByteArray {
        val arg = decodeOptional(payload, DriverCreateDeckArg())
        val cacheConfig = if (arg.enableCache) {
            val maxSizeBytes = arg.cacheMaxSizeMb.coerceIn(MIN_CACHE_SIZE_MB, MAX_CACHE_SIZE_MB).toLong() * 1024L * 1024L
            val maxTrackBytes = (arg.cacheMaxTrackMb.coerceIn(4, 1024).toLong() * 1024L * 1024L)
                .coerceAtMost(maxSizeBytes)
            KMCacheConfig(
                maxSizeBytes = maxSizeBytes,
                maxTrackBytes = maxTrackBytes,
                cacheName = arg.cacheName,
            )
        } else {
            null
        }
        val enableOffload = supportsAudioOffload && arg.audioOffload
        val kmConfig = KMPlayerConfig(
            requireHls = arg.requireHls,
            audioOnly = arg.audioOnly,
            cache = cacheConfig,
            audioOffload = enableOffload,
        )
        val player = when (val res = KMPlayer.create(kmConfig)) {
            is KMResult.Success -> res.value
            is KMResult.Failure -> throw IllegalStateException(
                formatKmPlayerErrorMessage(res.error),
                res.error.cause,
            )
        }
        val kmCaps = player.capabilities
        lastKnownBackend = kmCaps.backend.name
        val deckId = "kmp-deck-${nextDeckId.addAndFetch(1L)}"
        val managed = ManagedDriverDeck(
            id = deckId,
            player = player,
            enableAudioAnalyzer = !enableOffload,
            workerDispatcher = workerDispatcher,
            onDeckUpdate = onDeckUpdate,
        )
        decksLock.withLock { decks[deckId] = managed }
        onDeckCreated?.invoke(deckId, player)
        return DriverCbor.encodeToByteArray(
            DriverCreateDeckReply(
                deckId = deckId,
                capabilities = DriverCapabilitiesDto(
                    audio = kmCaps.audio,
                    video = kmCaps.video && supportsVideoOutput,
                    hls = kmCaps.hls,
                    dash = kmCaps.dash,
                    rawByteStream = false,
                    customHeaders = kmCaps.customHeaders,
                    maxVolume = kmCaps.maxVolume,
                    prefersLargeAnalyzerFft = kmCaps.backend == KMBackendKind.HtmlMedia,
                ),
            ),
        )
    }

    private suspend fun handleLoad(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverLoadArg>(payload)
        val deck = requireDeck(arg.deckId)
        deck.customLoadedUri = null
        httpMethodProxy?.clearDeck(deck.id)
        var effectiveSource = arg.source
        val canonicalRequestedUri = arg.uriOverride ?: arg.source.uri
            ?: if (arg.source.kind == "merged") "kmplayer-merged://stream" else null
        deck.customLoadedUri = canonicalRequestedUri
        if (effectiveSource.requiresCustomHttpOrDrm() || effectiveSource.shouldBypassDriverCache()) {
            val handled = try {
                customLoadHandler?.invoke(deck, effectiveSource, arg.playWhenReady, null) == true
            } catch (t: Throwable) {
                deck.customLoadedUri = null
                throw t
            }
            if (handled) {
                return DriverCbor.encodeToByteArray(DriverBoolReply(true))
            }
            val unsupportedDrm = effectiveSource.firstDrmConfig()
            if (unsupportedDrm != null) {
                deck.customLoadedUri = null
                throw UnsupportedOperationException(
                    "DRM (${unsupportedDrm.scheme}) playback is not supported on $platformName",
                )
            }
            val proxy = httpMethodProxy
            if (proxy != null) {
                effectiveSource = rewriteNonGetMethodsForProxy(deck.id, effectiveSource, proxy)
            } else {
                val unsupportedMethod = effectiveSource.firstNonGetMethod()
                if (unsupportedMethod != null) {
                    deck.customLoadedUri = null
                    throw UnsupportedOperationException(
                        "HTTP method '$unsupportedMethod' is not supported by the $platformName player backend",
                    )
                }
            }
        }
        val mediaSource = effectiveSource.toKmMediaSource(mergedDisplayUri = canonicalRequestedUri)
        try {
            deck.player.load(mediaSource, playWhenReady = arg.playWhenReady).unwrapOrThrow()
        } catch (t: Throwable) {
            deck.customLoadedUri = null
            throw t
        }
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun rewriteNonGetMethodsForProxy(
        deckId: String,
        source: DriverSourceDto,
        proxy: DriverHttpMethodProxy,
        uriOverride: String? = null,
    ): DriverSourceDto = when (source.kind) {
        "http" -> {
            val nonGet = source.method?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "GET" }
            if (nonGet == null) {
                if (uriOverride != null) source.copy(uri = uriOverride) else source
            } else {
                val targetUrl = uriOverride ?: requireNotNull(source.uri) { "HTTP source missing uri" }
                val proxiedUrl = proxy.register(deckId, targetUrl, nonGet, source.headers)
                source.copy(uri = proxiedUrl, method = null, headers = emptyMap())
            }
        }
        "merged" -> source.copy(
            audio = source.audio?.let { rewriteNonGetMethodsForProxy(deckId, it, proxy) },
            video = source.video?.let { rewriteNonGetMethodsForProxy(deckId, it, proxy) },
        )
        else -> source
    }

    private suspend fun handleStop(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverDeckIdArg>(payload)
        val deck = requireDeck(arg.deckId)
        deck.customLoadedUri = null
        httpMethodProxy?.clearDeck(deck.id)
        deck.player.stop().unwrapOrThrow()
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun handleSimpleDeckAction(
        payload: ByteArray,
        action: (ManagedDriverDeck) -> KMResult<Unit>,
    ): ByteArray {
        val arg = decodeRequired<DriverDeckIdArg>(payload)
        val deck = requireDeck(arg.deckId)
        action(deck).unwrapOrThrow()
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun handleSeekTo(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverSeekArg>(payload)
        val deck = requireDeck(arg.deckId)
        deck.player.seekTo(arg.positionMs.milliseconds).unwrapOrThrow()
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun handleSetVolume(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverVolumeArg>(payload)
        val deck = requireDeck(arg.deckId)
        deck.player.setVolume(arg.volume).unwrapOrThrow()
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun handleSetMuted(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverMutedArg>(payload)
        val deck = requireDeck(arg.deckId)
        deck.player.muted = arg.muted
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun handleSetSpeed(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverSpeedArg>(payload)
        val deck = requireDeck(arg.deckId)
        deck.player.speed = arg.speed
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun handleSetAudioOutput(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverAudioOutputArg>(payload)
        val deck = requireDeck(arg.deckId)
        deck.player.setAudioOutputDevice(arg.deviceId).unwrapOrThrow()
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun handleCloseDeck(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverDeckIdArg>(payload)
        shmController?.detach(arg.deckId)
        httpMethodProxy?.clearDeck(arg.deckId)
        val removed = decksLock.withLock { decks.remove(arg.deckId) }
        onDeckClosed?.invoke(arg.deckId)
        removed?.close()
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun handlePollState(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverDeckIdArg>(payload)
        val deck = requireDeck(arg.deckId)
        val stateDto = deck.snapshotStateDto()
        val events = deck.drainEvents()
        return DriverCbor.encodeToByteArray(DriverPollResultDto(state = stateDto, events = events))
    }

    private suspend fun handleAttachVideoShm(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverAttachShmArg>(payload)
        val deck = requireDeck(arg.deckId)
        val attached = shmController?.attach(arg.deckId, deck.player, arg.maxWidth, arg.maxHeight, arg.scale)
            ?: return CBOR_NULL
        return DriverCbor.encodeToByteArray(attached)
    }

    private suspend fun handleDetachVideoShm(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverDeckIdArg>(payload)
        shmController?.detach(arg.deckId)
        return DriverCbor.encodeToByteArray(DriverBoolReply(true))
    }

    private suspend fun handleSetAudioAnalyzer(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverAnalyzerArg>(payload)
        val deck = requireDeck(arg.deckId)
        val ok = deck.setAnalyzerActive(arg.active, arg.fftSize, arg.updateRateHz, arg.smoothing)
        return DriverCbor.encodeToByteArray(DriverBoolReply(ok))
    }

    private suspend fun handlePollAudioAnalyzer(payload: ByteArray): ByteArray {
        val arg = decodeRequired<DriverDeckIdArg>(payload)
        val deck = requireDeck(arg.deckId)
        val frame = deck.latestAudioFrame ?: return CBOR_NULL
        return DriverCbor.encodeToByteArray(frame)
    }

    private suspend fun requireDeck(deckId: String): ManagedDriverDeck =
        decksLock.withLock { decks[deckId] }
            ?: throw IllegalStateException("Unknown KMPlayer driver deck '$deckId'")

    private inline fun <reified T> decodeRequired(payload: ByteArray): T {
        if (isEmptyOrNullCbor(payload)) {
            throw IllegalArgumentException("Missing payload for driver request")
        }
        return DriverCbor.decodeFromByteArray(payload)
    }

    private inline fun <reified T> decodeOptional(payload: ByteArray, default: T): T {
        if (isEmptyOrNullCbor(payload)) return default
        return runCatching { DriverCbor.decodeFromByteArray<T>(payload) }.getOrDefault(default)
    }
}

private fun <T> KMResult<T>.unwrapOrThrow(): T = when (this) {
    is KMResult.Success -> value
    is KMResult.Failure -> throw IllegalStateException(formatKmPlayerErrorMessage(error), error.cause)
}

private const val MAX_DRIVER_ERROR_CAUSE_DEPTH = 6
private val DRIVER_ERROR_WHITESPACE_REGEX = Regex("\\s+")

internal fun formatKmPlayerErrorMessage(error: KMPlayerError): String {
    val base = error.message.trim().ifEmpty { "Playback failed" }
    val causeSummary = extractDriverErrorCauseSummary(error.cause, base)
    return if (causeSummary != null) "$base ($causeSummary)" else base
}

private fun extractDriverErrorCauseSummary(root: Throwable?, alreadyShown: String): String? {
    var current = root
    var depth = 0
    val visited = mutableListOf<Throwable>()
    val parts = mutableListOf<String>()
    while (current != null && depth < MAX_DRIVER_ERROR_CAUSE_DEPTH) {
        if (visited.any { it === current }) break
        visited += current
        val name = current::class.simpleName?.takeIf(String::isNotBlank)
        val msg = current.message?.trim()?.replace(DRIVER_ERROR_WHITESPACE_REGEX, " ").orEmpty()
        val alreadyIncluded = (msg.isNotEmpty() && alreadyShown.contains(msg, ignoreCase = true)) ||
            (name != null && msg.isEmpty() && alreadyShown.contains(name, ignoreCase = true))
        val label = when {
            alreadyIncluded -> ""
            name != null && msg.isNotEmpty() -> "$name: $msg"
            msg.isNotEmpty() -> msg
            name != null -> name
            else -> ""
        }
        if (label.isNotEmpty() && parts.none { it.equals(label, ignoreCase = true) }) {
            parts += label
        }
        current = current.cause
        depth++
    }
    return parts.take(2).joinToString(" <- ").takeIf(String::isNotEmpty)
}

private fun KMPlayerState.toDto(backend: KMBackendKind): DriverDeckStateDto = DriverDeckStateDto(
    status = when (mediaStatus) {
        KMMediaStatus.Idle -> "Idle"
        KMMediaStatus.Opening -> "Opening"
        KMMediaStatus.Ready -> "Ready"
        KMMediaStatus.Ended -> "Ended"
        KMMediaStatus.Error -> "Error"
        KMMediaStatus.Released -> "Released"
    },
    playWhenReady = playWhenReady,
    isBuffering = isBuffering,
    positionMs = position.inWholeMilliseconds,
    bufferedPositionMs = bufferedPosition?.inWholeMilliseconds,
    durationMs = duration?.inWholeMilliseconds,
    volume = volume,
    muted = muted,
    speed = speed,
    seekable = seekable,
    uri = uri,
    isLive = isLive,
    errorMessage = error?.let(::formatKmPlayerErrorMessage),
    seekBlockedByBuffering = backend == KMBackendKind.GStreamer && isBuffering,
    audioInfo = audioInfo?.let { info ->
        DriverAudioStreamInfoDto(
            bitrateBps = info.bitrateBps,
            bitrateEstimated = info.bitrateEstimated,
            sampleRateHz = info.sampleRateHz,
            bitDepth = info.bitDepth,
            channelCount = info.channelCount,
            codec = info.codec,
            mimeType = info.mimeType,
        )
    },
    estimatedBandwidthBps = estimatedBandwidthBps,
)

private fun DriverSourceDto.requiresCustomHttpOrDrm(): Boolean =
    firstDrmConfig() != null || firstNonGetMethod() != null

private fun DriverSourceDto.shouldBypassDriverCache(): Boolean =
    !cacheable ||
        (kind == "http" && isDriverLoopbackHttpUrl(uri)) ||
        audio?.shouldBypassDriverCache() == true ||
        video?.shouldBypassDriverCache() == true

private fun isDriverLoopbackHttpUrl(url: String?): Boolean {
    if (url == null) return false
    val schemeEnd = url.indexOf("://")
    if (schemeEnd < 0) return false
    val scheme = url.substring(0, schemeEnd).lowercase()
    if (scheme != "http" && scheme != "https") return false
    val rest = url.substring(schemeEnd + 3)
    val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
    val authority = (if (authorityEnd >= 0) rest.substring(0, authorityEnd) else rest)
        .substringAfterLast('@')
    if (authority.isEmpty()) return false
    val host = if (authority.startsWith('[')) {
        val close = authority.indexOf(']')
        if (close <= 1) return false
        authority.substring(1, close)
    } else {
        authority.substringBefore(':')
    }.lowercase().trimEnd('.')
    if (host == "localhost" ||
        host.endsWith(".localhost") ||
        host == "::1" ||
        host == "0:0:0:0:0:0:0:1" ||
        host == "0.0.0.0" ||
        host == "::"
    ) {
        return true
    }
    val ipv4Part = if (host.startsWith("::ffff:")) host.removePrefix("::ffff:") else host
    val parts = ipv4Part.split('.')
    if (parts.size != 4) return false
    return parts[0].toIntOrNull() == 127 && parts.drop(1).all { part ->
        val octet = part.toIntOrNull()
        octet != null && octet in 0..255
    }
}

private fun DriverSourceDto.firstDrmConfig(): DriverDrmDto? =
    drm ?: audio?.firstDrmConfig() ?: video?.firstDrmConfig()

private fun DriverSourceDto.firstNonGetMethod(): String? {
    val own = method?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "GET" }
    return own ?: audio?.firstNonGetMethod() ?: video?.firstNonGetMethod()
}

private fun DriverSourceDto.toKmMediaSource(mergedDisplayUri: String? = null): KMMediaSource = when (kind) {
    "http" -> {
        val type = when (format?.lowercase()) {
            "hls" -> KMMediaSourceType.Hls
            "dash" -> KMMediaSourceType.Dash
            else -> KMMediaSourceType.Auto
        }
        KMMediaSource(
            uri = requireNotNull(uri) { "HTTP source missing uri" },
            mimeType = mimeType,
            type = type,
            headers = headers,
        )
    }
    "local" -> {
        val rawPath = requireNotNull(uri) { "Local source missing path" }
        KMMediaSource(
            uri = localPathToFileUri(rawPath),
            mimeType = mimeType,
            type = KMMediaSourceType.Auto,
        )
    }
    "merged" -> {
        val a = requireNotNull(audio) { "Merged source missing audio" }.toKmMediaSource()
        val v = requireNotNull(video) { "Merged source missing video" }.toKmMediaSource()
        KMMediaSource.merged(
            audio = a,
            video = v,
            uri = mergedDisplayUri ?: "kmplayer-merged://stream",
        )
    }
    else -> throw IllegalArgumentException("Unsupported driver media source kind '$kind'")
}

private fun localPathToFileUri(path: String): String {
    if (
        path.startsWith("file://", ignoreCase = true) ||
        path.startsWith("content://", ignoreCase = true) ||
        path.startsWith("blob:", ignoreCase = true)
    ) {
        return path
    }
    val normalized = path.replace('\\', '/')
    val isUnc = normalized.startsWith("//")
    val isWindowsDrive = normalized.length >= 2 &&
        (normalized[0] in 'A'..'Z' || normalized[0] in 'a'..'z') &&
        normalized[1] == ':'
    val uriPath = when {
        isUnc -> normalized.removePrefix("//")
        isWindowsDrive -> "/$normalized"
        normalized.startsWith('/') -> normalized
        else -> "/$normalized"
    }
    return buildString("file://".length + uriPath.length + 16) {
        append("file://")
        val bytes = uriPath.encodeToByteArray()
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 0xFF
            val isDriveColon = isWindowsDrive && i == 2 && b == ':'.code
            if (isUnreservedOrSlash(b) || isDriveColon) {
                append(b.toChar())
            } else {
                append('%')
                append(URI_HEX_CHARS[(b ushr 4) and 0x0F])
                append(URI_HEX_CHARS[b and 0x0F])
            }
        }
    }
}

private fun isUnreservedOrSlash(byte: Int): Boolean =
    (byte in 'A'.code..'Z'.code) ||
        (byte in 'a'.code..'z'.code) ||
        (byte in '0'.code..'9'.code) ||
        byte == '-'.code ||
        byte == '.'.code ||
        byte == '_'.code ||
        byte == '~'.code ||
        byte == '/'.code

private const val MAX_CACHE_WALK_DEPTH = 8

private data class WalkedCacheEntries(
    val files: List<Path>,
    val subdirs: List<Path>,
)

private fun walkCacheEntries(root: Path): WalkedCacheEntries {
    val files = mutableListOf<Path>()
    val subdirs = mutableListOf<Path>()
    val queue = ArrayDeque<Pair<Path, Int>>()
    queue.addLast(root to 0)
    while (queue.isNotEmpty()) {
        val [current, depth] = queue.removeFirst()
        val entries = runCatching { SystemFileSystem.list(current) }.getOrElse { emptyList() }
        for (entry in entries) {
            val meta = runCatching { SystemFileSystem.metadataOrNull(entry) }.getOrNull() ?: continue
            if (meta.isRegularFile) {
                files += entry
            } else if (meta.isDirectory && depth < MAX_CACHE_WALK_DEPTH) {
                subdirs += entry
                queue.addLast(entry to (depth + 1))
            }
        }
    }
    return WalkedCacheEntries(files = files, subdirs = subdirs)
}

private fun isAuxiliaryCacheFile(name: String): Boolean =
    name.endsWith(".used") ||
        name.endsWith(".part") ||
        name.endsWith(".lock") ||
        name.endsWith(".tmp") ||
        name.endsWith(".exi") ||
        name.endsWith(".uid")

private fun shouldSkipCacheDelete(
    name: String,
    hasOpenDecks: Boolean,
    activeFileNames: Set<String>,
): Boolean = name in activeFileNames ||
    (name.endsWith(".used") && name.removeSuffix(".used") in activeFileNames) ||
    (
        hasOpenDecks && (
            name.endsWith(".part") ||
                name.endsWith(".lock") ||
                name.endsWith(".tmp") ||
                name.endsWith(".exi") ||
                name.endsWith(".uid")
            )
        )

private fun percentDecodeMinimal(input: String): String {
    if ('%' !in input) return input
    val src = input.encodeToByteArray()
    val out = ByteArray(src.size)
    var outLen = 0
    var i = 0
    while (i < src.size) {
        if (src[i] == '%'.code.toByte() && i + 2 < src.size) {
            val hi = hexDigit(src[i + 1].toInt().toChar())
            val lo = hexDigit(src[i + 2].toInt().toChar())
            if (hi >= 0 && lo >= 0) {
                out[outLen++] = ((hi shl 4) or lo).toByte()
                i += 3
                continue
            }
        }
        out[outLen++] = src[i++]
    }
    return out.decodeToString(0, outLen)
}

private fun hexDigit(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

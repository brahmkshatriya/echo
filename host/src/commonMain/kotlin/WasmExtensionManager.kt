package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoAccounts
import dev.brahmkshatriya.echo.dsl.EchoCliSession
import dev.brahmkshatriya.echo.dsl.EchoDatabase
import dev.brahmkshatriya.echo.dsl.EchoExtensionRuntime
import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.InMemoryEchoAccounts
import dev.brahmkshatriya.echo.dsl.NonInteractiveEchoCliSession
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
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
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig
import dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerEngineDescriptor
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiSurface
import dev.brahmkshatriya.echo.models.EmittedExtensionEvent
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
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.SeekableByteStream
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.models.defaultMessage
import dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION
import dev.brahmkshatriya.echo.protocol.EchoHostCallbackRequest
import dev.brahmkshatriya.echo.protocol.EchoStreamCloseReason
import dev.brahmkshatriya.echo.protocol.EchoStreamRequest
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.RemoteExtensionWireClient
import dev.brahmkshatriya.echo.protocol.WireEditablePlaylistEntry
import dev.brahmkshatriya.echo.protocol.WireEnvelope
import dev.brahmkshatriya.echo.protocol.WireFeedPage
import dev.brahmkshatriya.echo.protocol.WireHandshakeRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeResponse
import dev.brahmkshatriya.echo.protocol.WireRawStreamFactory
import dev.brahmkshatriya.echo.protocol.WireStreamMedia
import dev.brahmkshatriya.echo.protocol.WireStreamOpenResponse
import dev.brahmkshatriya.echo.protocol.decodeEnvelope
import dev.brahmkshatriya.echo.protocol.decodeUnitEnvelope
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeStreamRequest
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.echo.protocol.encodeWireRequest
import dev.brahmkshatriya.echo.protocol.toModel
import dev.brahmkshatriya.echo.protocol.toStreamMedia
import dev.brahmkshatriya.echo.sandbox.CrossExtensionCallStack
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_CONNECT_TIMEOUT_MS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_FOLLOW_REDIRECTS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_REQUEST_TIMEOUT_MS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_SOCKET_TIMEOUT_MS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_STREAM_RESPONSE
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_UPLOAD_HANDLE
import dev.brahmkshatriya.echo.sandbox.EchoCrossExtensionGuard
import dev.brahmkshatriya.echo.sandbox.clampGuestHttpTimeoutMs
import dev.brahmkshatriya.echo.sandbox.normalizeEchoStoragePath
import dev.brahmkshatriya.echo.sandbox.parseContentTypeOrNull
import dev.brahmkshatriya.echo.sandbox.prepareForwardedHttpRequest
import dev.brahmkshatriya.echo.sandbox.resolveHttpRelativeUrl
import dev.brahmkshatriya.echo.sandbox.sameOriginForCredentials
import dev.brahmkshatriya.nanowasm.KTOR_WASI_HEADER_PROXY
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionLogEvent
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionLogger
import dev.brahmkshatriya.nanowasm.NanoWasmHostResourceHandler
import dev.brahmkshatriya.nanowasm.NanoWasmHostResourceRegistry
import dev.brahmkshatriya.nanowasm.NanoWasmHostServices
import dev.brahmkshatriya.nanowasm.NanoWasmHttpHandler
import dev.brahmkshatriya.nanowasm.NanoWasmHttpRequest
import dev.brahmkshatriya.nanowasm.NanoWasmHttpResponse
import dev.brahmkshatriya.nanowasm.NanoWasmLimits
import dev.brahmkshatriya.nanowasm.NanoWasmLoadedExtension
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import dev.brahmkshatriya.nanowasm.generated.EchoWasmBridgeNanoWasmProxy
import dev.brahmkshatriya.nanowasm.loadNanoWasmExtension
import dev.brahmkshatriya.nanowasm.withNanoWasmUnboundedWait
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

public const val MAX_CROSS_EXTENSION_DEPTH: Int = dev.brahmkshatriya.echo.sandbox.MAX_CROSS_EXTENSION_DEPTH
private const val MAX_HTTP_REDIRECTS: Int = 10
private const val ON_UNLOAD_TIMEOUT_MS: Long = 3_500L
private val HTTP_REDIRECT_CODES: Set<Int> = setOf(301, 302, 303, 307, 308)

public object CrossExtensionGuard {
    public fun validateNextHop(
        currentStack: List<String>,
        callerId: String,
        targetId: String,
        maxDepth: Int = MAX_CROSS_EXTENSION_DEPTH,
    ): List<String> = EchoCrossExtensionGuard.validateNextHop(currentStack, callerId, targetId, maxDepth)
}

public fun interface EchoWasmExtensionLoader {
    public suspend fun load(
        extensionId: String,
        extensionName: String,
        wasmBytes: ByteArray,
        services: NanoWasmHostServices,
        limits: NanoWasmLimits,
    ): NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>
}

public interface EchoRemoteExtensionCatalog {
    public fun listEnabledEntries(): List<EchoExtensionEntry>

    /**
     * Returns cached metadata and capabilities for enabled extensions without waking hibernated
     * workers. Defaults to empty list when a custom catalog only implements [listEnabledEntries].
     */
    public fun listCachedRemoteInfos(): List<RemoteExtensionInfo> = emptyList()

    public suspend fun ensureAwake(extensionId: String): LoadedWasmEchoExtension?
}

public class EchoWasmHostConfig(
    public val echoVersion: String = "0.0.1",
    public val runtime: NanoWasmRuntime? = null,
    public val httpClient: HttpClient? = null,
    public val customHttpHandler: ((EchoExtensionEntry) -> NanoWasmHttpHandler)? = null,
    public val limits: NanoWasmLimits = NanoWasmLimits(
        maxMemoryBytes = 128L * 1024L * 1024L,
        fuel = 0L,
        maxExecutionMillis = 45_000L,
        maxHostCallBytes = 16 * 1024 * 1024,
    ),
    public val settingsStore: EchoSettingsStore = InMemoryEchoSettingsStore(),
    public val accountsProvider: (extensionId: String) -> EchoAccounts = { InMemoryEchoAccounts() },
    public val webViewRunner: EchoWebViewRunner = UnsupportedEchoWebViewRunner,
    public val extensionWebViewRunner: (suspend (extensionId: String, task: WebViewTask) -> WebViewResult)? = null,
    public val messageSink: EchoMessageSink = NoOpEchoMessageSink,
    public val eventSink: EchoEventSink = NoOpEchoEventSink,
    public val storageProvider: (packageId: String, extensionId: String) -> EchoStorage = { _, _ -> InMemoryEchoStorage() },
    public val sharedStorageProvider: (packageId: String) -> EchoStorage = { InMemoryEchoStorage() },
    public val networkStateProvider: () -> NetworkState = { NetworkState.Unmetered },
    public val logger: NanoWasmExtensionLogger? = null,
    public val enforceHttpPermissions: Boolean = true,
    public val enforceWebViewPermissions: Boolean = true,
    public val enforceWebSocketPermissions: Boolean = true,
    public val enforceSocketPermissions: Boolean = true,
    public val wasmExtensionLoader: EchoWasmExtensionLoader? = null,
    public val driverHostFactory: ((EchoPackageArchive, EchoExtensionEntry) -> EchoNativeDriverHost?)? = { archive, entry ->
        createPlatformNativeDriverHost(archive, entry)
    },
    public val filesProvider: ((packageId: String, extensionId: String, storage: EchoStorage) -> EchoFiles)? = null,
    public val folderPicker: EchoFolderPicker? = null,
    public val folderPickerProvider: (() -> EchoFolderPicker?)? = null,
    public val cliSessionProvider: ((extensionId: String) -> EchoCliSession)? = null,
    public val remoteExtensionCatalog: EchoRemoteExtensionCatalog? = null,
    public val onGuestSettingChanged: (suspend (extensionId: String, key: String, encodedValue: String?) -> Unit)? = null,
    public val imageProcessor: EchoImageProcessor = createPlatformImageProcessor(),
)

@OptIn(ExperimentalAtomicApi::class)
private class WasmRemoteByteChunkReader(
    private val slot: WasmWorkerSlot,
    private val streamId: Long,
) : ByteChunkReader {
    private val readerClosed = AtomicBoolean(false)

    override suspend fun read(maxBytes: Int): ByteArray? {
        check(!readerClosed.load()) { "Wasm ByteChunkReader is closed" }
        val chunk = slot.trackCall { slot.client.streamRead(streamId, maxBytes) }
        if (chunk.isEmpty()) {
            if (readerClosed.compareAndSet(expectedValue = false, newValue = true)) {
                slot.activeStreamReaders.addAndFetch(-1).let { }
            }
            return null
        }
        return chunk
    }

    override suspend fun close() {
        if (!readerClosed.compareAndSet(expectedValue = false, newValue = true)) return
        try {
            closeGuestStreamQuietly()
        } finally {
            slot.activeStreamReaders.addAndFetch(-1).let { }
        }
    }

    private suspend fun closeGuestStreamQuietly() {
        withContext(NonCancellable) {
            slot.trackCall { slot.client.streamClose(streamId, EchoStreamCloseReason.NORMAL) }
        }
    }
}

@OptIn(ExperimentalAtomicApi::class)
internal class WasmRemoteSeekableByteStream(
    private val slot: WasmWorkerSlot,
    private val rawHandle: Long,
    initialContentLength: Long?,
    override val seekable: Boolean,
) : SeekableByteStream {
    @Volatile
    private var resolvedContentLength: Long? = initialContentLength

    override val contentLength: Long?
        get() = resolvedContentLength

    override suspend fun open(offset: Long, length: Long?): ByteChunkReader {
        val opened = slot.trackCall {
            slot.client.streamOpen(
                encodeStreamRequest(EchoStreamRequest.RawMedia(rawHandle, offset, length)),
            ).decodeEnvelope<WireStreamOpenResponse>()
        }
        opened.contentLength?.let { resolvedContentLength = it }
        slot.activeStreamReaders.addAndFetch(1).let { }
        return WasmRemoteByteChunkReader(slot = slot, streamId = opened.streamId)
    }

    private val released = AtomicBoolean(false)

    override suspend fun close() {
        release()
    }

    suspend fun release() {
        if (!released.compareAndSet(expectedValue = false, newValue = true)) return
        withContext(NonCancellable) {
            try {
                slot.trackCall {
                    slot.client.invoke(encodeWireRequest(EchoWireRequest.RawStreamRelease(rawHandle)))
                        .decodeUnitEnvelope()
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
        }
    }
}

internal class LiveExtensionPermissions(
    @Volatile var effective: EchoEffectivePermissions,
)

@OptIn(ExperimentalAtomicApi::class)
public class LoadedWasmEchoExtension internal constructor(
    override val info: ExtensionInfo,
    public val manifest: EchoManifest,
    public val entry: EchoExtensionEntry,
    override val capabilities: Set<Capability>,
    override val settingsSchema: List<SettingSchemaItem>,
    override val authMethods: List<AuthMethodSpec>,
    override val customActions: List<CustomActionSpec>,
    override val trackerScope: TrackerScope? = null,
    override val trackerProgressIntervalMs: Long? = null,
    override val backgroundScope: BackgroundScope? = null,
    override val playerEngineDescriptor: EchoPlayerEngineDescriptor? = null,
    override val cliCommands: List<CliCommandSpec> = emptyList(),
    override val hasSettingChangeListeners: Boolean = false,
    override val maxWorkers: Int = 1,
    public val driverHost: EchoNativeDriverHost? = null,
    initialOwnsDriverHost: Boolean = driverHost != null,
    internal val instanceId: Long = 0L,
    internal val livePermissions: LiveExtensionPermissions,
    private val workerPool: WasmWorkerPool,
    private val logger: NanoWasmExtensionLogger? = null,
    private val onClose: () -> Unit = {},
    private val onAfterShutdown: () -> Unit = {},
) : EchoExtensionRuntime {
    private val shutdownStarted = AtomicBoolean(false)
    private val rawStreamOwnersLock = Mutex()
    private val rawStreamOwners = linkedMapOf<Long, WasmWorkerSlot>()

    @Volatile
    private var ownsDriverHost: Boolean = initialOwnsDriverHost

    /**
     * Transfers ownership of [driverHost] to the caller (for example, a lazy Wasm extension handle
     * that keeps the native driver alive across Wasm worker hibernation cycles).
     */
    public fun detachDriverHostOwnership(): EchoNativeDriverHost? {
        ownsDriverHost = false
        return driverHost
    }

    private suspend fun recordRawStreamOwners(slot: WasmWorkerSlot, media: WireStreamMedia) {
        val handles = mutableListOf<Long>()
        collectRawMediaHandles(media, handles)
        if (handles.isEmpty()) return
        rawStreamOwnersLock.withLock {
            for (handle in handles) {
                rawStreamOwners.remove(handle)
                rawStreamOwners[handle] = slot
            }
            while (rawStreamOwners.size > MAX_RAW_STREAM_OWNERS) {
                val eldest = rawStreamOwners.keys.firstOrNull() ?: break
                rawStreamOwners.remove(eldest)
            }
        }
    }

    private fun collectRawMediaHandles(media: WireStreamMedia, out: MutableList<Long>) {
        when (media) {
            is WireStreamMedia.Raw -> out += media.handle
            is WireStreamMedia.Merged -> {
                collectRawMediaHandles(media.audio, out)
                collectRawMediaHandles(media.video, out)
            }
            is WireStreamMedia.Http,
            is WireStreamMedia.LocalFile,
            is WireStreamMedia.Subtitle,
            is WireStreamMedia.BackgroundVideo,
            -> Unit
        }
    }

    private fun slotForRawHandle(handle: Long): WasmWorkerSlot {
        val workerIdx = ((handle ushr 48) and 0xFFFFL).toInt()
        return workerPool.slotAt(workerIdx) ?: workerPool.primary
    }

    public val content: RemoteExtension = RemoteExtensionWireClient(
        info = RemoteExtensionInfo(
            id = info.id,
            packageId = info.packageId,
            name = info.name,
            version = info.version,
            capabilities = capabilities,
        ),
        rawFactory = WireRawStreamFactory { raw ->
            slotForRawHandle(raw.handle).rawFactory.create(raw)
        },
        callEnvelope = ::invokeRawParallel,
    )

    public val supportsConcurrentInvocations: Boolean
        get() = workerPool.supportsConcurrentInvocations

    internal suspend fun invokeRaw(request: ByteArray): ByteArray =
        workerPool.runOnPrimary { it.client.invoke(request) }

    internal suspend fun invokeRawParallel(request: ByteArray): ByteArray =
        workerPool.runParallel { it.client.invoke(request) }

    internal suspend fun invokeRawForCrossExtension(
        request: ByteArray,
        isTrackStream: Boolean,
    ): ByteArray {
        val runner: suspend (suspend (WasmWorkerSlot) -> ByteArray) -> ByteArray =
            if (isTrackStream) workerPool::runPreferringSecondary else workerPool::runParallel
        return runner { slot ->
            val reply = slot.client.invoke(request)
            if (isTrackStream && workerPool.maxWorkers > 1) {
                val env = try {
                    decodeWire<WireEnvelope>(reply)
                } catch (_: Throwable) {
                    null
                }
                if (env?.ok == true) {
                    try {
                        recordRawStreamOwners(slot, decodeWire<WireStreamMedia>(env.data))
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                    }
                }
            }
            reply
        }
    }

    internal fun pauseExecutionDeadline(): AutoCloseable? =
        workerPool.pauseAllDeadlines()

    private suspend inline fun <T> onWorker(crossinline block: suspend () -> T): T =
        withContext(Dispatchers.Default) { block() }

    private suspend fun invokePrimary(request: EchoWireRequest): ByteArray =
        invokeRaw(encodeWireRequest(request))

    private suspend fun invokeParallel(request: EchoWireRequest): ByteArray =
        invokeRawParallel(encodeWireRequest(request))

    internal suspend fun rawStreamForCrossExtension(raw: WireStreamMedia.Raw): SeekableByteStream {
        val owner = if (workerPool.maxWorkers > 1) {
            rawStreamOwnersLock.withLock { rawStreamOwners[raw.handle] } ?: slotForRawHandle(raw.handle)
        } else {
            workerPool.primary
        }
        return owner.rawFactory.create(raw)
    }

    override suspend fun start(): Unit = onWorker {
        invokePrimary(EchoWireRequest.OnStart).decodeUnitEnvelope()
        workerPool.markStarted()
    }

    override suspend fun stop(): Unit = onWorker {
        invokePrimary(EchoWireRequest.OnStop).decodeUnitEnvelope()
    }

    override suspend fun selected(): Unit = onWorker {
        invokePrimary(EchoWireRequest.OnSelected).decodeUnitEnvelope()
    }

    override suspend fun updateSetting(key: String, encodedValue: String?): Unit = onWorker {
        workerPool.broadcast(EchoWireRequest.SettingChanged(key, encodedValue))
    }

    override suspend fun invokeSettingAction(key: String): Unit = onWorker {
        invokePrimary(EchoWireRequest.InvokeSettingAction(key)).decodeUnitEnvelope()
    }

    override suspend fun setNetworkState(state: NetworkState): Unit = updateNetworkState(state)

    public suspend fun updateNetworkState(state: NetworkState): Unit = onWorker {
        workerPool.broadcast(EchoWireRequest.NetworkStateChanged(state))
    }

    override suspend fun homeTabs(): List<Tab> = onWorker {
        invokeParallel(EchoWireRequest.HomeTabs).decodeEnvelope()
    }

    override suspend fun homePage(tab: Tab?, cursor: String?): FeedPage<FeedItem> = onWorker {
        invokeParallel(EchoWireRequest.HomePage(tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()
    }

    override suspend fun libraryTabs(): List<Tab> = onWorker {
        invokeParallel(EchoWireRequest.LibraryTabs).decodeEnvelope()
    }

    override suspend fun libraryPage(tab: Tab?, cursor: String?): FeedPage<FeedItem> = onWorker {
        invokeParallel(EchoWireRequest.LibraryPage(tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()
    }

    override suspend fun quickSearch(query: String): List<QuickSearchItem> = onWorker {
        content.quickSearch(query)
    }

    override suspend fun deleteQuickSearch(item: QuickSearchItem): Unit = onWorker {
        invokePrimary(EchoWireRequest.DeleteQuickSearch(item)).decodeUnitEnvelope()
    }

    override suspend fun searchTabs(query: String): List<Tab> = onWorker {
        invokeParallel(EchoWireRequest.SearchTabs(query)).decodeEnvelope()
    }

    override suspend fun searchResults(query: String, tab: Tab?, cursor: String?): FeedPage<FeedItem> = onWorker {
        content.search(query, tab, cursor)
    }

    override suspend fun loadFeedTabs(ref: FeedRef): List<Tab> = onWorker {
        invokeParallel(EchoWireRequest.LoadFeedTabs(ref)).decodeEnvelope()
    }

    override suspend fun loadFeed(ref: FeedRef, tab: Tab?, cursor: String?): FeedPage<FeedItem> = onWorker {
        content.loadFeed(ref, tab, cursor)
    }

    override suspend fun loadTrack(track: Track): Track = onWorker {
        content.loadTrack(track)
    }

    override suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia = onWorker {
        workerPool.runPreferringSecondary { slot ->
            val wire = slot.client
                .invoke(encodeWireRequest(EchoWireRequest.TrackStream(track, streamable)))
                .decodeEnvelope<WireStreamMedia>()
            if (workerPool.maxWorkers > 1) {
                recordRawStreamOwners(slot, wire)
            }
            wire.toStreamMedia(slot.rawFactory)
        }
    }

    override suspend fun loadTrackChapters(track: Track): List<Chapter> = onWorker {
        invokeParallel(EchoWireRequest.TrackChapters(track)).decodeEnvelope()
    }

    override suspend fun loadTrackFeedTabs(track: Track): List<Tab> = onWorker {
        invokeParallel(EchoWireRequest.TrackFeedTabs(track)).decodeEnvelope()
    }

    override suspend fun loadTrackFeed(track: Track, tab: Tab?, cursor: String?): FeedPage<FeedItem> = onWorker {
        invokeParallel(EchoWireRequest.TrackFeed(track, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()
    }

    override suspend fun loadAlbum(album: Album): Album = onWorker {
        content.loadAlbum(album)
    }

    override suspend fun loadAlbumTracks(album: Album, cursor: String?): FeedPage<Track> = onWorker {
        invokeParallel(EchoWireRequest.AlbumTracks(album, cursor))
            .decodeEnvelope<WireFeedPage<Track>>()
            .toModel()
    }

    override suspend fun loadAlbumFeedTabs(album: Album): List<Tab> = onWorker {
        invokeParallel(EchoWireRequest.AlbumFeedTabs(album)).decodeEnvelope()
    }

    override suspend fun loadAlbumFeed(album: Album, tab: Tab?, cursor: String?): FeedPage<FeedItem> = onWorker {
        invokeParallel(EchoWireRequest.AlbumFeed(album, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()
    }

    override suspend fun loadArtist(artist: Artist): Artist = onWorker {
        content.loadArtist(artist)
    }

    override suspend fun loadArtistFeedTabs(artist: Artist): List<Tab> = onWorker {
        invokeParallel(EchoWireRequest.ArtistFeedTabs(artist)).decodeEnvelope()
    }

    override suspend fun loadArtistFeed(artist: Artist, tab: Tab?, cursor: String?): FeedPage<FeedItem> = onWorker {
        invokeParallel(EchoWireRequest.ArtistFeed(artist, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()
    }

    override suspend fun loadPlaylist(playlist: Playlist): Playlist = onWorker {
        content.loadPlaylist(playlist)
    }

    override suspend fun loadPlaylistTracks(playlist: Playlist, cursor: String?): FeedPage<Track> = onWorker {
        invokeParallel(EchoWireRequest.PlaylistTracks(playlist, cursor))
            .decodeEnvelope<WireFeedPage<Track>>()
            .toModel()
    }

    override suspend fun loadPlaylistFeedTabs(playlist: Playlist): List<Tab> = onWorker {
        invokeParallel(EchoWireRequest.PlaylistFeedTabs(playlist)).decodeEnvelope()
    }

    override suspend fun loadPlaylistFeed(playlist: Playlist, tab: Tab?, cursor: String?): FeedPage<FeedItem> = onWorker {
        invokeParallel(EchoWireRequest.PlaylistFeed(playlist, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()
    }

    override suspend fun editablePlaylists(track: Track?): List<Pair<Playlist, Boolean>> = onWorker {
        invokeParallel(EchoWireRequest.PlaylistEditable(track))
            .decodeEnvelope<List<WireEditablePlaylistEntry>>()
            .map { it.playlist to it.containsTrack }
    }

    override suspend fun createPlaylist(title: String, description: String?): Playlist = onWorker {
        invokePrimary(EchoWireRequest.PlaylistCreate(title, description)).decodeEnvelope()
    }

    override suspend fun deletePlaylist(playlist: Playlist): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlaylistDelete(playlist)).decodeUnitEnvelope()
    }

    override suspend fun editPlaylistMetadata(playlist: Playlist, title: String, description: String?): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlaylistEditMetadata(playlist, title, description)).decodeUnitEnvelope()
    }

    override suspend fun addPlaylistTracks(playlist: Playlist, existing: List<Track>, index: Int, newTracks: List<Track>): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlaylistAddTracks(playlist, existing, index, newTracks)).decodeUnitEnvelope()
    }

    override suspend fun removePlaylistTracks(playlist: Playlist, existing: List<Track>, indices: List<Int>): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlaylistRemoveTracks(playlist, existing, indices)).decodeUnitEnvelope()
    }

    override suspend fun movePlaylistTrack(playlist: Playlist, existing: List<Track>, fromIndex: Int, toIndex: Int): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlaylistMoveTrack(playlist, existing, fromIndex, toIndex)).decodeUnitEnvelope()
    }

    override suspend fun editPlaylistCover(playlist: Playlist, bytes: ByteArray, mimeType: String): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlaylistEditCover(playlist, bytes, mimeType)).decodeUnitEnvelope()
    }

    override suspend fun editPlaylistPrivacy(playlist: Playlist, isPrivate: Boolean): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlaylistEditPrivacy(playlist, isPrivate)).decodeUnitEnvelope()
    }

    override suspend fun notifyPlaylistChanged(playlist: Playlist): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlaylistChanged(playlist)).decodeUnitEnvelope()
    }

    override suspend fun radioFrom(item: Actionable, context: Actionable?): Radio = onWorker {
        invokeParallel(EchoWireRequest.RadioFrom(item, context)).decodeEnvelope()
    }

    override suspend fun loadRadioTracks(radio: Radio, cursor: String?): FeedPage<Track> = onWorker {
        invokeParallel(EchoWireRequest.RadioTracks(radio, cursor))
            .decodeEnvelope<WireFeedPage<Track>>()
            .toModel()
    }

    override suspend fun isLiked(item: Actionable): Boolean = onWorker {
        invokeParallel(EchoWireRequest.ActionIsLiked(item)).decodeEnvelope()
    }

    override suspend fun setLiked(item: Actionable, liked: Boolean): Unit = onWorker {
        invokePrimary(EchoWireRequest.ActionSetLiked(item, liked)).decodeUnitEnvelope()
    }

    override suspend fun isSaved(item: Actionable): Boolean = onWorker {
        invokeParallel(EchoWireRequest.ActionIsSaved(item)).decodeEnvelope()
    }

    override suspend fun setSaved(item: Actionable, saved: Boolean): Unit = onWorker {
        invokePrimary(EchoWireRequest.ActionSetSaved(item, saved)).decodeUnitEnvelope()
    }

    override suspend fun isFollowing(item: Actionable): Boolean = onWorker {
        invokeParallel(EchoWireRequest.ActionIsFollowing(item)).decodeEnvelope()
    }

    override suspend fun followCount(item: Actionable): Long? = onWorker {
        invokeParallel(EchoWireRequest.ActionFollowCount(item)).decodeEnvelope()
    }

    override suspend fun setFollowing(item: Actionable, following: Boolean): Unit = onWorker {
        invokePrimary(EchoWireRequest.ActionSetFollowing(item, following)).decodeUnitEnvelope()
    }

    override suspend fun isHidden(item: Actionable): Boolean = onWorker {
        invokeParallel(EchoWireRequest.ActionIsHidden(item)).decodeEnvelope()
    }

    override suspend fun setHidden(item: Actionable, hidden: Boolean): Unit = onWorker {
        invokePrimary(EchoWireRequest.ActionSetHidden(item, hidden)).decodeUnitEnvelope()
    }

    override suspend fun shareUrl(item: Actionable): String = onWorker {
        invokeParallel(EchoWireRequest.ActionShare(item)).decodeEnvelope()
    }

    override suspend fun resolveLink(url: String): DeepLinkTarget? = onWorker {
        invokeParallel(EchoWireRequest.ResolveLink(url)).decodeEnvelope()
    }

    override suspend fun loadImage(id: String): ImageSource? = onWorker {
        invokeParallel(EchoWireRequest.LoadImage(id))
            .decodeEnvelope<ImageSource?>()
            ?.takeUnless { it is ImageSource.Custom }
    }

    override suspend fun invokeCustomAction(id: String, context: ActionContext): Unit = onWorker {
        invokePrimary(EchoWireRequest.ActionCustom(id, context)).decodeUnitEnvelope()
    }

    override suspend fun notifyAccountChanged(account: Account?, secrets: Map<String, String>): Unit = onWorker {
        workerPool.broadcast(EchoWireRequest.AuthAccountChanged(account, secrets))
    }

    override suspend fun completeWebLogin(id: String, result: WebViewResult): AuthResult = onWorker {
        invokePrimary(EchoWireRequest.AuthWebComplete(id, result)).decodeEnvelope()
    }

    override suspend fun submitFormLogin(id: String, values: Map<String, String>): AuthResult = onWorker {
        invokePrimary(EchoWireRequest.AuthFormSubmit(id, values)).decodeEnvelope()
    }

    override suspend fun lyricsForTrack(track: Track, cursor: String?): FeedPage<Lyrics> = onWorker {
        content.lyricsForTrack(track, cursor)
    }

    override suspend fun searchLyrics(query: String, cursor: String?): FeedPage<Lyrics> = onWorker {
        content.searchLyrics(query, cursor)
    }

    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics = onWorker {
        content.loadLyrics(lyrics)
    }

    override suspend fun backgroundsForTrack(track: Track, extensionId: String): List<PlayerBackground> = onWorker {
        content.backgroundsForTrack(track, extensionId)
    }

    override suspend fun loadBackground(background: PlayerBackground): PlayerBackground = onWorker {
        content.loadBackground(background)
    }

    override suspend fun trackChanged(details: TrackPlaybackDetails?): Unit = onWorker {
        invokePrimary(EchoWireRequest.TrackerTrackChanged(details)).decodeUnitEnvelope()
    }

    override suspend fun playingChanged(details: TrackPlaybackDetails?, isPlaying: Boolean): Unit = onWorker {
        invokePrimary(EchoWireRequest.TrackerPlayingChanged(details, isPlaying)).decodeUnitEnvelope()
    }

    override suspend fun seeked(details: TrackPlaybackDetails): Unit = onWorker {
        invokePrimary(EchoWireRequest.TrackerSeeked(details)).decodeUnitEnvelope()
    }

    override suspend fun trackerProgress(details: TrackPlaybackDetails): Unit = onWorker {
        invokePrimary(EchoWireRequest.TrackerProgress(details)).decodeUnitEnvelope()
    }

    override suspend fun trackerMarkThresholdMs(details: TrackPlaybackDetails): Long = onWorker {
        invokePrimary(EchoWireRequest.TrackerMarkThreshold(details)).decodeEnvelope()
    }

    override suspend fun trackerMark(details: TrackPlaybackDetails): Unit = onWorker {
        invokePrimary(EchoWireRequest.TrackerMark(details)).decodeUnitEnvelope()
    }

    override suspend fun loadUiSurface(surfaceId: String, payload: String?): EchoUiSurface? = onWorker {
        invokePrimary(EchoWireRequest.LoadUiSurface(surfaceId, payload)).decodeEnvelope()
    }

    override suspend fun invokeUiAction(
        surfaceId: String,
        actionId: String,
        payload: String?,
        values: Map<String, String>,
    ): EchoUiActionResponse = onWorker {
        invokePrimary(EchoWireRequest.InvokeUiAction(surfaceId, actionId, payload, values)).decodeEnvelope()
    }

    override suspend fun playerCreateDeck(config: EchoPlayerDeckConfig): EchoPlayerDeckCreated = onWorker {
        invokePrimary(EchoWireRequest.PlayerCreateDeck(config)).decodeEnvelope()
    }

    override suspend fun playerLoad(
        deckId: String,
        source: EchoPlayerSource,
        playWhenReady: Boolean,
        uriOverride: String?,
    ): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerLoad(deckId, source, playWhenReady, uriOverride)).decodeUnitEnvelope()
    }

    override suspend fun playerPlay(deckId: String): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerPlay(deckId)).decodeUnitEnvelope()
    }

    override suspend fun playerPause(deckId: String): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerPause(deckId)).decodeUnitEnvelope()
    }

    override suspend fun playerStop(deckId: String): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerStop(deckId)).decodeUnitEnvelope()
    }

    override suspend fun playerSeekTo(deckId: String, positionMs: Long): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerSeekTo(deckId, positionMs)).decodeUnitEnvelope()
    }

    override suspend fun playerSetVolume(deckId: String, volume: Double): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerSetVolume(deckId, volume)).decodeUnitEnvelope()
    }

    override suspend fun playerSetMuted(deckId: String, muted: Boolean): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerSetMuted(deckId, muted)).decodeUnitEnvelope()
    }

    override suspend fun playerSetSpeed(deckId: String, speed: Double): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerSetSpeed(deckId, speed)).decodeUnitEnvelope()
    }

    override suspend fun playerSetAudioOutput(deckId: String, deviceId: String?): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerSetAudioOutput(deckId, deviceId)).decodeUnitEnvelope()
    }

    override suspend fun playerPollState(deckId: String): EchoPlayerDeckPollResult = onWorker {
        invokePrimary(EchoWireRequest.PlayerPollState(deckId)).decodeEnvelope()
    }

    override suspend fun playerCloseDeck(deckId: String): Unit = onWorker {
        invokePrimary(EchoWireRequest.PlayerCloseDeck(deckId)).decodeUnitEnvelope()
    }

    override suspend fun invokeCliCommand(input: CliCommandInput): CliCommandResult = onWorker {
        invokePrimary(EchoWireRequest.CliInvoke(input)).decodeEnvelope()
    }

    override fun openBackgroundEventsFlow(): Flow<ExtensionEvent> = openBackgroundEvents()

    /**
     * Opens the extension's `backgroundEvents { ... }` over [dev.brahmkshatriya.echo.protocol.EchoWasmBridge]
     * as a cold [Flow] that closes the guest stream on completion or cancellation.
     */
    public fun openBackgroundEvents(): Flow<ExtensionEvent> = flow {
        val primaryClient = workerPool.primary.client
        val opened = primaryClient.streamOpen(encodeStreamRequest(EchoStreamRequest.Events))
            .decodeEnvelope<WireStreamOpenResponse>()
        var completed = false
        try {
            while (true) {
                val frame = withNanoWasmUnboundedWait {
                    primaryClient.streamRead(opened.streamId, 64 * 1024)
                }
                if (frame.isEmpty()) {
                    completed = true
                    break
                }
                emit(decodeWire<ExtensionEvent>(frame))
            }
        } finally {
            if (!completed) {
                withContext(NonCancellable) {
                    primaryClient.streamClose(opened.streamId, EchoStreamCloseReason.CANCELLED)
                }
            }
        }
    }.flowOn(Dispatchers.Default)

    public suspend fun shutdown() {
        if (!shutdownStarted.compareAndSet(expectedValue = false, newValue = true)) return
        onClose()
        try {
            workerPool.shutdownAll(
                timeoutMs = ON_UNLOAD_TIMEOUT_MS,
                logger = logger,
                extensionId = info.id,
            )
        } finally {
            withContext(NonCancellable) {
                finalizeShutdownResourcesAsync()
            }
        }
    }

    private suspend fun finalizeShutdownResourcesAsync() {
        if (ownsDriverHost) {
            try {
                driverHost?.closeAsync()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
        }
        onAfterShutdown()
    }

    public fun close() {
        if (!shutdownStarted.compareAndSet(expectedValue = false, newValue = true)) return
        onClose()
        try {
            workerPool.closeAllSync()
        } finally {
            if (ownsDriverHost) {
                try {
                    driverHost?.close()
                } catch (_: Throwable) {
                }
            }
            onAfterShutdown()
        }
    }

    private companion object {
        const val MAX_RAW_STREAM_OWNERS: Int = 512
    }
}

private class CrossExtensionStreamRegistry {
    private val lock = Mutex()
    private val grantedHandles = linkedSetOf<Pair<Long, Long>>()
    private val streams = linkedMapOf<Triple<String, Long, Long>, ByteChunkReader>()
    private var nextReaderId = 1L

    @Volatile
    private var closed = false

    fun markClosed() {
        closed = true
    }

    suspend fun grantHandle(targetInstanceId: Long, streamHandle: Long) {
        lock.withLock {
            if (!closed) {
                grantedHandles.add(targetInstanceId to streamHandle)
            }
        }
    }

    suspend fun isGranted(targetInstanceId: Long, streamHandle: Long): Boolean {
        return !closed && lock.withLock {
            !closed && (targetInstanceId to streamHandle) in grantedHandles
        }
    }

    suspend fun register(targetExtensionId: String, streamHandle: Long, reader: ByteChunkReader): Long {
        var registered = false
        try {
            return lock.withLock {
                if (closed) {
                    null
                } else {
                    val allocated = nextReaderId++
                    val key = Triple(targetExtensionId, streamHandle, allocated)
                    streams[key] = reader
                    if (closed) {
                        streams.remove(key)
                        null
                    } else {
                        registered = true
                        allocated
                    }
                }
            } ?: throw EchoError.Custom("extension-closed", "Extension is closed").asException()
        } catch (t: Throwable) {
            if (!registered) {
                withContext(NonCancellable) {
                    try {
                        reader.close()
                    } catch (_: Throwable) {
                    }
                }
            }
            throw t
        }
    }

    suspend fun get(targetExtensionId: String, streamHandle: Long, readerId: Long): ByteChunkReader? {
        if (closed) return null
        return lock.withLock {
            if (closed) null else streams[Triple(targetExtensionId, streamHandle, readerId)]
        }
    }

    suspend fun closeStream(targetExtensionId: String, streamHandle: Long, readerId: Long) {
        val reader = lock.withLock { streams.remove(Triple(targetExtensionId, streamHandle, readerId)) } ?: return
        withContext(NonCancellable) {
            reader.close()
        }
    }

    suspend fun closeAll() {
        val remaining = lock.withLock {
            closed = true
            grantedHandles.clear()
            streams.values.toList().also { streams.clear() }
        }
        withContext(NonCancellable) {
            var cancellation: CancellationException? = null
            for (reader in remaining) {
                try {
                    reader.close()
                } catch (c: CancellationException) {
                    if (cancellation == null) cancellation = c
                } catch (_: Throwable) {
                }
            }
            cancellation?.let { throw it }
        }
    }
}

private class ExtensionDatabaseRegistry {
    private val lock = Mutex()
    private val openDatabases = linkedMapOf<Long, EchoDatabase>()
    private var nextHandle = 1L

    @Volatile
    private var closed = false

    suspend fun register(database: EchoDatabase): Long {
        var registered = false
        try {
            return lock.withLock {
                if (closed) return@withLock null
                val handle = nextHandle++
                openDatabases[handle] = database
                if (closed) {
                    openDatabases.remove(handle)
                    return@withLock null
                }
                registered = true
                handle
            } ?: throw EchoError.Custom("extension-closed", "Extension is closed").asException()
        } catch (t: Throwable) {
            if (!registered) {
                withContext(NonCancellable) {
                    closeDatabaseSafely(database)
                }
            }
            throw t
        }
    }

    private suspend fun closeDatabaseSafely(database: EchoDatabase) {
        try {
            database.close()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    suspend fun require(handle: Long): EchoDatabase {
        if (closed) {
            throw EchoError.Custom("extension-closed", "Extension is closed").asException()
        }
        return lock.withLock {
            if (closed) null else openDatabases[handle]
        } ?: throw EchoError.Custom("db-not-found", "Unknown database handle $handle").asException()
    }

    suspend fun closeHandle(handle: Long) {
        val database = lock.withLock { openDatabases.remove(handle) } ?: return
        withContext(NonCancellable) {
            database.close()
        }
    }

    suspend fun closeAll() {
        val remaining = lock.withLock {
            closed = true
            openDatabases.values.toList().also { openDatabases.clear() }
        }
        withContext(NonCancellable) {
            var cancellation: CancellationException? = null
            for (database in remaining) {
                try {
                    database.close()
                } catch (c: CancellationException) {
                    if (cancellation == null) cancellation = c
                } catch (_: Throwable) {
                }
            }
            cancellation?.let { throw it }
        }
    }
}

@OptIn(ExperimentalAtomicApi::class)
private class HostFilesCloseGuard(
    private val hostFiles: EchoFiles?,
) {
    private val closed = AtomicBoolean(false)

    fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        try {
            (hostFiles as? AutoCloseable)?.close()
        } catch (_: Throwable) {
        }
    }
}

public class WasmExtensionManager(
    private val config: EchoWasmHostConfig,
) : AutoCloseable {
    private val lock = Mutex()
    @Volatile
    private var closed = false
    @Volatile
    private var extensions: Map<String, LoadedWasmEchoExtension> = emptyMap()
    private val loadingIds = hashSetOf<String>()
    private val activeCrossExtensionCallers = mutableMapOf<String, MutableList<String>>()
    private var nextInstanceId: Long = 1L
    private val extensionStorageByScope = linkedMapOf<String, EchoStorage>()
    private val sharedStorageByPackage = linkedMapOf<String, EchoStorage>()
    private val accountsByExtension = linkedMapOf<String, EchoAccounts>()
    private val remoteResources = NanoWasmHostResourceRegistry()
    private val _events = MutableSharedFlow<EmittedExtensionEvent>(extraBufferCapacity = 64)

    /** Hot stream of real-time [ExtensionEvent]s pushed by loaded Wasm extensions via `events.emit(...)`. */
    public val events: SharedFlow<EmittedExtensionEvent> = _events.asSharedFlow()
    private val ownsHttpClient = config.customHttpHandler == null
    private val httpClient: HttpClient? = if (config.customHttpHandler == null) {
        val borrowed = config.httpClient
        if (borrowed != null) {
            HttpClient(borrowed.engine) {
                expectSuccess = false
                followRedirects = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 15_000L
                    socketTimeoutMillis = 20_000L
                    requestTimeoutMillis = 30_000L
                }
            }
        } else {
            HttpClient {
                expectSuccess = false
                followRedirects = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 15_000L
                    socketTimeoutMillis = 20_000L
                    requestTimeoutMillis = 30_000L
                }
            }
        }
    } else {
        null
    }
    private val proxyHttpClientPool = EchoProxyHttpClientPool()
    private val hostNetwork = EchoHostNetwork(
        borrowedHttpClient = null,
        enforceWebSocketPermissions = config.enforceWebSocketPermissions,
        enforceSocketPermissions = config.enforceSocketPermissions,
    )

    public suspend fun activeExtensions(): List<LoadedWasmEchoExtension> =
        lock.withLock { extensions.values.toList() }

    public suspend fun get(id: String): LoadedWasmEchoExtension? =
        lock.withLock { extensions[id] }

    public suspend fun loadPackage(
        archive: EchoPackageArchive,
        enabledIds: Set<String> = archive.manifest.extensions.map { it.id }.toSet(),
        startImmediately: Boolean = true,
        permissionPolicies: Map<String, EchoExtensionPermissionPolicy> = emptyMap(),
        existingDriverHosts: Map<String, EchoNativeDriverHost> = emptyMap(),
    ): List<LoadedWasmEchoExtension> {
        check(!closed) { "WasmExtensionManager is closed" }
        val manifest = archive.manifest
        require(manifest.runtime == EchoRuntimeKind.Wasm) {
            "Expected Wasm package for '${manifest.packageId}', found ${manifest.runtime}"
        }
        require(manifest.protocolVersion == ECHO_BRIDGE_PROTOCOL_VERSION) {
            "Incompatible extension '${manifest.packageId}' (protocol v${manifest.protocolVersion}, Echo requires v$ECHO_BRIDGE_PROTOCOL_VERSION). Update or rebuild it"
        }
        val wasmBytes = requireNotNull(archive.wasmBytes) {
            "Wasm binary missing from package '${manifest.packageId}'"
        }
        val targets = manifest.extensions.filter { it.id in enabledIds }
        val loadedList = mutableListOf<LoadedWasmEchoExtension>()
        try {
            for (entry in targets) {
                loadedList += loadSingleExtension(
                    archive = archive,
                    manifest = manifest,
                    entry = entry,
                    wasmBytes = wasmBytes,
                    startImmediately = startImmediately,
                    permissionPolicy = permissionPolicies[entry.id] ?: EchoExtensionPermissionPolicy.Default,
                    existingDriverHost = existingDriverHosts[entry.id],
                )
            }
            return loadedList
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                for (ext in loadedList) {
                    try {
                        unload(ext.info.id)
                    } catch (_: Throwable) {
                    }
                }
            }
            throw error
        }
    }

    /**
     * Updates live runtime permissions for an active Wasm [extensionId].
     * Returns `true` when the extension must be reloaded (for example, when `nativeDriver` or
     * `files` availability flips and cached guest handshake state / host resources must refresh).
     */
    public suspend fun updatePermissionPolicy(
        extensionId: String,
        policy: EchoExtensionPermissionPolicy,
    ): Boolean = lock.withLock {
        val ext = extensions[extensionId] ?: return@withLock false
        val previous = ext.livePermissions.effective.permissions
        val next = EchoPermissionEnforcer.resolve(
            declared = ext.entry.permissions,
            policy = policy,
        )
        ext.livePermissions.effective = next
        previous.nativeDriver != next.permissions.nativeDriver ||
            previous.files != next.permissions.files
    }

    private suspend fun loadSingleExtension(
        archive: EchoPackageArchive,
        manifest: EchoManifest,
        entry: EchoExtensionEntry,
        wasmBytes: ByteArray,
        startImmediately: Boolean,
        permissionPolicy: EchoExtensionPermissionPolicy,
        existingDriverHost: EchoNativeDriverHost? = null,
    ): LoadedWasmEchoExtension {
        val safePackageId = validateSafeExtensionIdentifier(manifest.packageId, "packageId")
        val extId = validateSafeExtensionIdentifier(entry.id, "extensionId")
        val instanceId = lock.withLock {
            check(!closed) { "WasmExtensionManager is closed" }
            require(extensions[extId] == null) { "Extension '$extId' is already loaded" }
            require(loadingIds.add(extId)) { "Extension '$extId' is already loading" }
            nextInstanceId++
        }

        val initialEffective = EchoPermissionEnforcer.resolve(
            declared = entry.permissions,
            policy = permissionPolicy,
        )
        val livePermissions = LiveExtensionPermissions(initialEffective)
        val permissionsProvider: () -> EchoEffectivePermissions = { livePermissions.effective }
        val extensionScopeKey = "ext:$safePackageId:$extId"
        val crossExtStreams = CrossExtensionStreamRegistry()
        val openDatabases = ExtensionDatabaseRegistry()
        val httpStreams = ExtensionHttpStreamRegistry(remoteResources)
        val httpUploads = ExtensionHttpUploadRegistry()

        val ownsDriverHost = existingDriverHost == null
        val driverHost = existingDriverHost ?: if (entry.permissions.nativeDriver && manifest.artifacts.drivers.isNotEmpty()) {
            config.driverHostFactory?.invoke(archive, entry)
        } else {
            null
        }
        val hostFiles: EchoFiles? = if (initialEffective.permissions.files) {
            val extStorage = getOrCreateStorage(
                packageId = manifest.packageId,
                extensionId = entry.id,
                extensionScopeKey = extensionScopeKey,
                shared = false,
            )
            config.filesProvider?.invoke(manifest.packageId, entry.id, extStorage)
                ?: createPlatformHostFiles(
                    packageId = manifest.packageId,
                    extensionId = entry.id,
                    storage = extStorage,
                    folderPicker = config.folderPicker,
                    folderPickerProvider = config.folderPickerProvider,
                )
        } else {
            null
        }
        val hostFilesCloser = HostFilesCloseGuard(hostFiles)
        var callbackHandle: Long? = null
        var loadedWasm: NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>? = null
        var loadedExt: LoadedWasmEchoExtension? = null
        var workerPoolRef: WasmWorkerPool? = null

        val info = ExtensionInfo(
            id = extId,
            packageId = safePackageId,
            name = entry.name,
            version = manifest.version,
            echoVersion = config.echoVersion,
            platform = currentHostPlatform(),
            runtime = RuntimeTier.Wasm,
        )

        suspend fun spawnWorkerSlot(
            workerIndex: Int,
            isPrimary: Boolean,
        ): Pair<WasmWorkerSlot, WireHandshakeResponse> {
            var slotWasm: NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>? = null
            var slotCallbackHandle: Long? = null
            val slotCallbackHandler = NanoWasmHostResourceHandler { _, payload ->
                handleHostCallback(
                    manifest = manifest,
                    entry = entry,
                    extensionScopeKey = extensionScopeKey,
                    permissionsProvider = permissionsProvider,
                    workerIndex = workerIndex,
                    workerPoolProvider = { workerPoolRef },
                    loadedWasmProvider = { slotWasm },
                    crossExtStreams = crossExtStreams,
                    openDatabases = openDatabases,
                    httpUploads = httpUploads,
                    driverHost = driverHost,
                    hostFiles = hostFiles,
                    rawPayload = payload,
                )
            }
            val closeOnUnregister: suspend () -> Unit = if (isPrimary) {
                { closeExtensionResources(crossExtStreams, openDatabases, httpStreams, httpUploads, hostFilesCloser) }
            } else {
                {}
            }
            try {
                val registeredHandle = remoteResources.register(
                    handler = slotCallbackHandler,
                    close = closeOnUnregister,
                )
                slotCallbackHandle = registeredHandle
                if (isPrimary) callbackHandle = registeredHandle

                val httpHandler = config.customHttpHandler?.invoke(entry) ?: createHttpHandler(
                    entry = entry,
                    permissionsProvider = permissionsProvider,
                    loadedWasmProvider = { slotWasm },
                    httpStreams = httpStreams,
                    httpUploads = httpUploads,
                )

                val slotDeadlinePauser = object : DeadlinePauser {
                    override suspend fun <T> withPaused(block: suspend () -> T): T =
                        withPausedExecutionDeadline(entry.id, slotWasm, block)
                }
                val hostServices = NanoWasmHostServices(
                    http = httpHandler,
                    webSocket = hostNetwork.effectiveWebSocketHandlerFor(
                        entry = entry,
                        permissionsProvider = { livePermissions.effective },
                        deadlinePauser = slotDeadlinePauser,
                    ),
                    sockets = hostNetwork.effectiveSocketHandlerFor(
                        entry = entry,
                        permissionsProvider = { livePermissions.effective },
                        deadlinePauser = slotDeadlinePauser,
                    ),
                    storage = null,
                    credentials = null,
                    remoteResources = remoteResources,
                    logger = config.logger ?: NanoWasmExtensionLogger { },
                )

                val workerExtName = if (workerIndex == 0) entry.name else "${entry.name} #$workerIndex"
                val wasm = withContext(Dispatchers.Default) {
                    config.wasmExtensionLoader?.load(
                        extensionId = extId,
                        extensionName = workerExtName,
                        wasmBytes = wasmBytes,
                        services = hostServices,
                        limits = config.limits,
                    ) ?: loadNanoWasmExtension(
                        wasm = wasmBytes,
                        runtime = config.runtime,
                        manifest = null,
                        services = hostServices,
                        limits = config.limits,
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                }
                slotWasm = wasm
                if (isPrimary) loadedWasm = wasm

                val hsReq = WireHandshakeRequest(
                    protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                    info = info,
                    hostCallbackHandle = registeredHandle,
                    initialSettings = config.settingsStore.getAll(extId),
                    initialNetworkState = config.networkStateProvider(),
                    nativeDriverAvailable = driverHost != null && livePermissions.effective.permissions.nativeDriver,
                    nativeDriverPlatform = driverHost?.platformKey,
                    filesAvailable = livePermissions.effective.permissions.files && hostFiles != null,
                    workerIndex = workerIndex,
                )
                val hsResp = withContext(Dispatchers.Default) {
                    decodeWire<WireHandshakeResponse>(wasm.api.handshake(encodeWire(hsReq)))
                }
                hsResp.error?.let { err ->
                    throw EchoException(
                        error = err,
                        message = hsResp.errorMessage ?: err.defaultMessage(),
                        guestExceptionType = hsResp.errorType,
                        guestStackTrace = hsResp.errorStackTrace,
                    )
                }
                if (extId !in hsResp.registeredIds || hsResp.activeExtensionId != extId) {
                    throw EchoError.Custom(
                        code = "extension-id-mismatch",
                        message = "Strict dual-match failed for '$extId': registered in code = ${hsResp.registeredIds}",
                    ).asException()
                }
                val slot = WasmWorkerSlot(
                    index = workerIndex,
                    client = NanoWasmWorkerClient(wasm),
                    callbackHandle = registeredHandle,
                    rawFactoryBuilder = { ownerSlot ->
                        WireRawStreamFactory { raw ->
                            WasmRemoteSeekableByteStream(
                                slot = ownerSlot,
                                rawHandle = raw.handle,
                                initialContentLength = raw.contentLength,
                                seekable = raw.seekable,
                            )
                        }
                    },
                )
                return slot to hsResp
            } catch (t: Throwable) {
                if (!isPrimary) {
                    withContext(NonCancellable) {
                        try {
                            slotWasm?.close()
                        } catch (_: Throwable) {
                        }
                        slotCallbackHandle?.let { h ->
                            try {
                                remoteResources.release(h)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
                throw t
            }
        }

        try {
            val [primarySlot, hsResp] = spawnWorkerSlot(workerIndex = 0, isPrimary = true)
            val resolvedMaxWorkers = hsResp.maxWorkers.coerceIn(1, 4)
            val workerPool = WasmWorkerPool(
                primary = primarySlot,
                maxWorkers = resolvedMaxWorkers,
                remoteResources = remoteResources,
                workerSpawner = if (resolvedMaxWorkers > 1) {
                    { idx -> spawnWorkerSlot(workerIndex = idx, isPrimary = false).first }
                } else {
                    null
                },
            )
            workerPoolRef = workerPool

            val ext = LoadedWasmEchoExtension(
                info = info,
                manifest = manifest,
                entry = entry,
                capabilities = hsResp.capabilities,
                settingsSchema = hsResp.settingsSchema,
                authMethods = hsResp.authMethods,
                customActions = hsResp.customActions,
                trackerScope = hsResp.trackerScope,
                trackerProgressIntervalMs = hsResp.trackerProgressIntervalMs,
                backgroundScope = hsResp.backgroundScope,
                playerEngineDescriptor = hsResp.playerEngine,
                cliCommands = hsResp.cliCommands,
                hasSettingChangeListeners = hsResp.hasSettingChangeListeners,
                maxWorkers = resolvedMaxWorkers,
                driverHost = driverHost,
                initialOwnsDriverHost = ownsDriverHost && driverHost != null,
                instanceId = instanceId,
                livePermissions = livePermissions,
                workerPool = workerPool,
                logger = config.logger,
                onClose = { crossExtStreams.markClosed() },
                onAfterShutdown = { hostFilesCloser.close() },
            )
            loadedExt = ext

            val closedWhileLoading = lock.withLock {
                if (closed) {
                    true
                } else {
                    extensions += (extId to ext)
                    if (closed) {
                        extensions = emptyMap()
                        true
                    } else {
                        false
                    }
                }
            }
            if (closedWhileLoading) {
                throw IllegalStateException("WasmExtensionManager is closed")
            }
            if (startImmediately) {
                ext.start()
            }
            return ext
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                cleanupFailedLoad(
                    extId = extId,
                    crossExtStreams = crossExtStreams,
                    openDatabases = openDatabases,
                    httpStreams = httpStreams,
                    httpUploads = httpUploads,
                    hostFilesCloser = hostFilesCloser,
                    loadedExt = loadedExt,
                    loadedWasm = loadedWasm,
                    driverHost = if (ownsDriverHost) driverHost else null,
                    callbackHandle = callbackHandle,
                )
            }
            throw error
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    loadingIds.remove(extId)
                }
            }
        }
    }

    private suspend fun cleanupFailedLoad(
        extId: String,
        crossExtStreams: CrossExtensionStreamRegistry,
        openDatabases: ExtensionDatabaseRegistry,
        httpStreams: ExtensionHttpStreamRegistry,
        httpUploads: ExtensionHttpUploadRegistry,
        hostFilesCloser: HostFilesCloseGuard,
        loadedExt: LoadedWasmEchoExtension?,
        loadedWasm: NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
        driverHost: EchoNativeDriverHost?,
        callbackHandle: Long?,
    ) {
        crossExtStreams.markClosed()
        if (loadedExt != null) {
            lock.withLock {
                if (extensions[extId] === loadedExt) {
                    extensions = if (closed) emptyMap() else extensions - extId
                }
            }
        }
        if (loadedWasm != null) {
            try {
                loadedWasm.shutdown()
            } catch (_: Throwable) {
            }
        }
        if (driverHost != null) {
            try {
                driverHost.closeAsync()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
        }
        if (callbackHandle != null) {
            try {
                remoteResources.release(callbackHandle)
            } catch (_: Throwable) {
            }
        } else {
            closeExtensionResources(crossExtStreams, openDatabases, httpStreams, httpUploads, hostFilesCloser)
        }
        hostFilesCloser.close()
    }

    private suspend fun closeExtensionResources(
        crossExtStreams: CrossExtensionStreamRegistry,
        openDatabases: ExtensionDatabaseRegistry,
        httpStreams: ExtensionHttpStreamRegistry,
        httpUploads: ExtensionHttpUploadRegistry,
        hostFilesCloser: HostFilesCloseGuard,
    ) {
        try {
            crossExtStreams.closeAll()
        } finally {
            try {
                httpStreams.closeAll()
            } finally {
                try {
                    httpUploads.closeAll()
                } finally {
                    try {
                        openDatabases.closeAll()
                    } finally {
                        hostFilesCloser.close()
                    }
                }
            }
        }
    }

    private suspend fun getOrCreateStorage(
        packageId: String,
        extensionId: String,
        extensionScopeKey: String,
        shared: Boolean,
    ): EchoStorage = if (shared) {
        lock.withLock {
            sharedStorageByPackage.getOrPut(packageId) {
                config.sharedStorageProvider(packageId)
            }
        }
    } else {
        lock.withLock {
            extensionStorageByScope.getOrPut(extensionScopeKey) {
                config.storageProvider(packageId, extensionId)
            }
        }
    }

    private suspend fun handleHostCallback(
        manifest: EchoManifest,
        entry: EchoExtensionEntry,
        extensionScopeKey: String,
        permissionsProvider: () -> EchoEffectivePermissions,
        workerIndex: Int,
        workerPoolProvider: () -> WasmWorkerPool?,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
        crossExtStreams: CrossExtensionStreamRegistry,
        openDatabases: ExtensionDatabaseRegistry,
        httpUploads: ExtensionHttpUploadRegistry,
        driverHost: EchoNativeDriverHost?,
        hostFiles: EchoFiles?,
        rawPayload: ByteArray,
    ): ByteArray = try {
        val req = decodeWire<EchoHostCallbackRequest>(rawPayload)
        val result = dispatchHostCallback(
            manifest = manifest,
            entry = entry,
            extensionScopeKey = extensionScopeKey,
            permissionsProvider = permissionsProvider,
            workerIndex = workerIndex,
            workerPoolProvider = workerPoolProvider,
            loadedWasmProvider = loadedWasmProvider,
            crossExtStreams = crossExtStreams,
            openDatabases = openDatabases,
            httpUploads = httpUploads,
            driverHost = driverHost,
            hostFiles = hostFiles,
            req = req,
        )
        encodeWire(WireEnvelope(ok = true, data = result))
    } catch (c: CancellationException) {
        throw c
    } catch (ex: EchoException) {
        encodeWire(
            WireEnvelope(
                ok = false,
                error = ex.error,
                errorMessage = ex.message,
                errorType = ex.guestExceptionType ?: ex::class.simpleName,
                errorStackTrace = ex.guestStackTrace,
            ),
        )
    } catch (t: Throwable) {
        val msg = t.message ?: t::class.simpleName ?: "Host callback failed"
        encodeWire(
            WireEnvelope(
                ok = false,
                error = EchoError.Custom("host-callback", msg),
                errorMessage = msg,
                errorType = t::class.simpleName,
            ),
        )
    }

    private suspend fun dispatchHostCallback(
        manifest: EchoManifest,
        entry: EchoExtensionEntry,
        extensionScopeKey: String,
        permissionsProvider: () -> EchoEffectivePermissions,
        workerIndex: Int,
        workerPoolProvider: () -> WasmWorkerPool?,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
        crossExtStreams: CrossExtensionStreamRegistry,
        openDatabases: ExtensionDatabaseRegistry,
        httpUploads: ExtensionHttpUploadRegistry,
        driverHost: EchoNativeDriverHost?,
        hostFiles: EchoFiles?,
        req: EchoHostCallbackRequest,
    ): ByteArray {
        suspend fun accountsForExtension(): EchoAccounts = lock.withLock {
            accountsByExtension.getOrPut(entry.id) { config.accountsProvider(entry.id) }
        }

        suspend fun requireStorage(shared: Boolean): EchoStorage = getOrCreateStorage(
            packageId = manifest.packageId,
            extensionId = entry.id,
            extensionScopeKey = extensionScopeKey,
            shared = shared,
        )

        return when (req) {
            is EchoHostCallbackRequest.SettingWrite -> {
                val encoded = req.encodedValue
                if (encoded == null) {
                    config.settingsStore.remove(entry.id, req.key)
                } else {
                    config.settingsStore.set(entry.id, req.key, encoded)
                }
                workerPoolProvider()?.broadcastExceptAsync(
                    excludeWorkerIndex = workerIndex,
                    request = EchoWireRequest.SettingChanged(req.key, encoded),
                )
                config.onGuestSettingChanged?.invoke(entry.id, req.key, encoded)
                ByteArray(0)
            }
            EchoHostCallbackRequest.AccountCurrent -> encodeWire(accountsForExtension().current())
            EchoHostCallbackRequest.AccountList -> encodeWire(accountsForExtension().list())
            is EchoHostCallbackRequest.AccountSecretGet ->
                encodeWire(accountsForExtension().getSecret(req.key, req.accountId))
            is EchoHostCallbackRequest.AccountSecretsGet ->
                encodeWire(accountsForExtension().getSecrets(req.accountId))
            is EchoHostCallbackRequest.AccountSecretPut -> {
                accountsForExtension().putSecret(req.key, req.value, req.accountId)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.AccountSecretsPut -> {
                accountsForExtension().putSecrets(req.secrets, req.accountId)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.AccountSecretRemove -> {
                accountsForExtension().removeSecret(req.key, req.accountId)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.AccountUpsert -> {
                accountsForExtension().upsert(req.account, req.secrets, req.replaceSecrets, req.select)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.AccountSelect -> {
                accountsForExtension().select(req.accountId)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.AccountSignOut -> {
                accountsForExtension().signOut(req.accountId)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.AccountRequestReauth -> {
                accountsForExtension().requestReauth(req.message, req.accountId)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.StorageRead -> {
                val cleanPath = normalizeEchoStoragePath(req.path, allowEmpty = false)
                encodeWire(requireStorage(req.shared).readBytes(req.area, cleanPath))
            }
            is EchoHostCallbackRequest.StorageWrite -> {
                val cleanPath = normalizeEchoStoragePath(req.path, allowEmpty = false)
                requireStorage(req.shared).writeBytes(req.area, cleanPath, req.bytes)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.StorageDelete -> {
                val cleanPath = normalizeEchoStoragePath(req.path, allowEmpty = false)
                encodeWire(requireStorage(req.shared).delete(req.area, cleanPath))
            }
            is EchoHostCallbackRequest.StorageList -> {
                val cleanDir = if (req.dir.isBlank()) "" else normalizeEchoStoragePath(req.dir, allowEmpty = true)
                encodeWire(requireStorage(req.shared).list(req.area, cleanDir))
            }
            is EchoHostCallbackRequest.DbOpen,
            is EchoHostCallbackRequest.DbGet,
            is EchoHostCallbackRequest.DbGetByKeys,
            is EchoHostCallbackRequest.DbQueryReq,
            is EchoHostCallbackRequest.DbQueryPage,
            is EchoHostCallbackRequest.DbCount,
            is EchoHostCallbackRequest.DbWrite,
            is EchoHostCallbackRequest.DbClose,
            -> dispatchDbCallback(
                manifest = manifest,
                entry = entry,
                extensionScopeKey = extensionScopeKey,
                openDatabases = openDatabases,
                req = req,
            )
            is EchoHostCallbackRequest.MessageShow -> {
                val actionClicked = withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                    config.messageSink.show(entry.id, req.text, req.actionLabel)
                }
                encodeWire(actionClicked)
            }
            is EchoHostCallbackRequest.WebViewRun -> {
                val result = withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                    handleWebViewRun(entry, permissionsProvider(), req.task)
                }
                encodeWire(result)
            }
            EchoHostCallbackRequest.ExtList -> {
                encodeWire(visibleRemoteExtensions(entry, permissionsProvider(), loadedWasmProvider))
            }
            is EchoHostCallbackRequest.ExtListWith -> {
                val list = visibleRemoteExtensions(entry, permissionsProvider(), loadedWasmProvider)
                    .filter { req.capability in it.capabilities }
                encodeWire(list)
            }
            is EchoHostCallbackRequest.ExtGet -> {
                encodeWire(findVisibleRemoteExtension(entry, permissionsProvider(), req.extensionId, loadedWasmProvider))
            }
            is EchoHostCallbackRequest.ExtInvoke -> {
                encodeWire(
                    handleCrossExtensionInvoke(
                        entry = entry,
                        effective = permissionsProvider(),
                        loadedWasmProvider = loadedWasmProvider,
                        crossExtStreams = crossExtStreams,
                        req = req,
                    ),
                )
            }
            is EchoHostCallbackRequest.ExtRawStreamOpen -> {
                encodeWire(handleCrossExtensionRawStreamOpen(entry, permissionsProvider(), crossExtStreams, req))
            }
            is EchoHostCallbackRequest.ExtRawStreamRead -> {
                val reader = crossExtStreams.get(req.extensionId, req.streamHandle, req.readerId)
                    ?: throw EchoError.Custom(
                        code = "stream-not-found",
                        message = "Unknown cross-extension stream reader ${req.readerId}",
                    ).asException()
                val chunk = reader.read(req.maxBytes)
                if (chunk == null) {
                    crossExtStreams.closeStream(req.extensionId, req.streamHandle, req.readerId)
                    ByteArray(0)
                } else {
                    chunk
                }
            }
            is EchoHostCallbackRequest.ExtRawStreamClose -> {
                crossExtStreams.closeStream(req.extensionId, req.streamHandle, req.readerId)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.PushEvent -> {
                _events.tryEmit(EmittedExtensionEvent(entry.id, req.event))
                config.eventSink.onEvent(entry.id, req.event)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.DriverCall -> {
                val effective = permissionsProvider()
                EchoPermissionEnforcer.checkNativeDriver(entry.id, effective.permissions)
                val driver = driverHost ?: throw EchoError.NotSupported.asException(
                    "No native driver is available on this platform for extension '${entry.id}'",
                )
                val reply = withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                    driver.call(req.method, req.payload)
                }
                encodeWire(reply)
            }
            EchoHostCallbackRequest.DriverClose -> {
                driverHost?.closeAsync()
                ByteArray(0)
            }
            EchoHostCallbackRequest.FilesCapabilities,
            is EchoHostCallbackRequest.FilesPickFolder,
            EchoHostCallbackRequest.FilesSuggestedMusicFolders,
            is EchoHostCallbackRequest.FilesAddFolderPath,
            is EchoHostCallbackRequest.FilesHasReadAccess,
            is EchoHostCallbackRequest.FilesReleaseRoot,
            is EchoHostCallbackRequest.FilesStartScan,
            is EchoHostCallbackRequest.FilesPollScanChunk,
            is EchoHostCallbackRequest.FilesFinishScan,
            is EchoHostCallbackRequest.FilesReadHeaderAndTail,
            is EchoHostCallbackRequest.FilesReadRange,
            is EchoHostCallbackRequest.FilesReadTextFile,
            is EchoHostCallbackRequest.FilesExtractToCache,
            is EchoHostCallbackRequest.FilesResolveCachedImage,
            is EchoHostCallbackRequest.FilesResolveFolderCoverSource,
            is EchoHostCallbackRequest.FilesSetWatchedRoots,
            EchoHostCallbackRequest.FilesPollWatchChanges,
            -> dispatchFilesCallback(
                entry = entry,
                permissionsProvider = permissionsProvider,
                loadedWasmProvider = loadedWasmProvider,
                hostFiles = hostFiles,
                req = req,
            )
            is EchoHostCallbackRequest.CliPrint -> {
                val session = config.cliSessionProvider?.invoke(entry.id) ?: NonInteractiveEchoCliSession
                if (req.isError) session.error(req.text) else session.println(req.text)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.CliPrompt -> {
                val session = config.cliSessionProvider?.invoke(entry.id) ?: NonInteractiveEchoCliSession
                val answer = withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                    session.prompt(req.label, req.defaultValue, req.secret)
                }
                encodeWire(answer)
            }
            is EchoHostCallbackRequest.CliConfirm -> {
                val session = config.cliSessionProvider?.invoke(entry.id) ?: NonInteractiveEchoCliSession
                val confirmed = withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                    session.confirm(req.message, req.defaultValue)
                }
                encodeWire(confirmed)
            }
            is EchoHostCallbackRequest.CliChoose -> {
                val session = config.cliSessionProvider?.invoke(entry.id) ?: NonInteractiveEchoCliSession
                val chosen = withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                    session.choose(req.title, req.options)
                }
                encodeWire(chosen)
            }
            is EchoHostCallbackRequest.HttpUploadOpen -> {
                encodeWire(httpUploads.open(req.contentLength))
            }
            is EchoHostCallbackRequest.HttpUploadChunk -> {
                httpUploads.append(req.handle, req.chunk)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.HttpUploadAbort -> {
                httpUploads.abort(req.handle)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.ImageReencode -> {
                val result = withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                    config.imageProcessor.reencode(req.bytes, req.options)
                }
                encodeWire(result)
            }
        }
    }

    private suspend fun dispatchDbCallback(
        manifest: EchoManifest,
        entry: EchoExtensionEntry,
        extensionScopeKey: String,
        openDatabases: ExtensionDatabaseRegistry,
        req: EchoHostCallbackRequest,
    ): ByteArray = when (req) {
        is EchoHostCallbackRequest.DbOpen -> {
            val cleanName = normalizeEchoStoragePath(req.name, allowEmpty = false)
            val storage = getOrCreateStorage(
                packageId = manifest.packageId,
                extensionId = entry.id,
                extensionScopeKey = extensionScopeKey,
                shared = req.shared,
            )
            val db = storage.openDatabase(cleanName, req.schema, req.area)
            encodeWire(openDatabases.register(db))
        }
        is EchoHostCallbackRequest.DbGet -> {
            encodeWire(openDatabases.require(req.handle).get(req.table, req.key))
        }
        is EchoHostCallbackRequest.DbGetByKeys -> {
            encodeWire(openDatabases.require(req.handle).getByKeys(req.table, req.keys))
        }
        is EchoHostCallbackRequest.DbQueryReq -> {
            encodeWire(openDatabases.require(req.handle).query(req.query))
        }
        is EchoHostCallbackRequest.DbQueryPage -> {
            encodeWire(openDatabases.require(req.handle).queryPage(req.query))
        }
        is EchoHostCallbackRequest.DbCount -> {
            encodeWire(openDatabases.require(req.handle).count(req.table, req.filter))
        }
        is EchoHostCallbackRequest.DbWrite -> {
            openDatabases.require(req.handle).write(req.mutations)
            ByteArray(0)
        }
        is EchoHostCallbackRequest.DbClose -> {
            openDatabases.closeHandle(req.handle)
            ByteArray(0)
        }
        else -> error("Unexpected non-database callback request: ${req::class.simpleName}")
    }

    private suspend fun dispatchFilesCallback(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoEffectivePermissions,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
        hostFiles: EchoFiles?,
        req: EchoHostCallbackRequest,
    ): ByteArray {
        EchoPermissionEnforcer.checkFiles(entry.id, permissionsProvider().permissions)
        val files = hostFiles ?: throw EchoError.NotSupported.asException(
            "Local files service is not available on this platform for extension '${entry.id}'",
        )
        return withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
            when (req) {
                EchoHostCallbackRequest.FilesCapabilities -> encodeWire(files.capabilities())
                is EchoHostCallbackRequest.FilesPickFolder -> encodeWire(files.pickFolder(req.title, req.initialPath))
                EchoHostCallbackRequest.FilesSuggestedMusicFolders -> encodeWire(files.suggestedMusicFolders())
                is EchoHostCallbackRequest.FilesAddFolderPath -> encodeWire(files.addFolderPath(req.path))
                is EchoHostCallbackRequest.FilesHasReadAccess -> encodeWire(files.hasReadAccess(req.root))
                is EchoHostCallbackRequest.FilesReleaseRoot -> {
                    files.releaseRoot(req.root)
                    ByteArray(0)
                }
                is EchoHostCallbackRequest.FilesStartScan -> encodeWire(
                    files.startScan(
                        root = req.root,
                        audioExtensions = req.audioExtensions,
                        coverFileNames = req.coverFileNames,
                        lyricExtensions = req.lyricExtensions,
                        ignoreNomedia = req.ignoreNomedia,
                    ),
                )
                is EchoHostCallbackRequest.FilesPollScanChunk ->
                    encodeWire(files.pollScanChunk(req.sessionId, req.maxEntries))
                is EchoHostCallbackRequest.FilesFinishScan -> {
                    files.finishScan(req.sessionId)
                    ByteArray(0)
                }
                is EchoHostCallbackRequest.FilesReadHeaderAndTail -> encodeWire(
                    files.readHeaderAndTail(
                        rootId = req.rootId,
                        relativePath = req.relativePath,
                        playUri = req.playUri,
                        headBytes = req.headBytes,
                        tailBytes = req.tailBytes,
                        parseOggGranule = req.parseOggGranule,
                    ),
                )
                is EchoHostCallbackRequest.FilesReadRange -> encodeWire(
                    files.readRange(
                        rootId = req.rootId,
                        relativePath = req.relativePath,
                        playUri = req.playUri,
                        offset = req.offset,
                        length = req.length,
                    ),
                )
                is EchoHostCallbackRequest.FilesReadTextFile -> encodeWire(
                    files.readTextFile(
                        rootId = req.rootId,
                        relativePath = req.relativePath,
                        playUri = req.playUri,
                        maxBytes = req.maxBytes,
                    ),
                )
                is EchoHostCallbackRequest.FilesExtractToCache -> encodeWire(
                    files.extractToCache(
                        rootId = req.rootId,
                        relativePath = req.relativePath,
                        playUri = req.playUri,
                        offset = req.offset,
                        length = req.length,
                        cacheSubdir = req.cacheSubdir,
                        mimeTypeHint = req.mimeTypeHint,
                    ),
                )
                is EchoHostCallbackRequest.FilesResolveCachedImage ->
                    encodeWire(files.resolveCachedImage(req.cacheSubdir, req.key))
                is EchoHostCallbackRequest.FilesResolveFolderCoverSource ->
                    encodeWire(files.resolveFolderCoverSource(req.rootId, req.playUri))
                is EchoHostCallbackRequest.FilesSetWatchedRoots -> {
                    files.setWatchedRoots(req.roots)
                    ByteArray(0)
                }
                EchoHostCallbackRequest.FilesPollWatchChanges -> encodeWire(files.pollWatchChanges())
                else -> error("Unexpected non-files callback request: ${req::class.simpleName}")
            }
        }
    }

    private suspend fun <T> withPausedExecutionDeadline(
        extensionId: String,
        currentLoadedWasm: NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
        block: suspend () -> T,
    ): T {
        val handles = pauseExtensionChainDeadlines(extensionId, currentLoadedWasm)
        return try {
            block()
        } finally {
            handles.forEach { handle ->
                try {
                    handle.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private suspend fun pauseExtensionChainDeadlines(
        extensionId: String,
        currentLoadedWasm: NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
    ): List<AutoCloseable> {
        val contextCallers = currentCoroutineContext()[CrossExtensionCallStack]?.stack.orEmpty()
        val targetIds = lock.withLock {
            collectUpstreamCallersLocked(extensionId, contextCallers)
        }
        val handles = mutableListOf<AutoCloseable>()
        var pausedCurrent = false
        val snapshot = extensions
        for (id in targetIds) {
            if (id == extensionId && currentLoadedWasm != null) {
                currentLoadedWasm.pauseExecutionDeadline()?.let { handles += it }
                pausedCurrent = true
                continue
            }
            val loaded = snapshot[id]
            if (loaded != null) {
                loaded.pauseExecutionDeadline()?.let { handles += it }
                if (id == extensionId) pausedCurrent = true
            }
        }
        if (!pausedCurrent && currentLoadedWasm != null) {
            currentLoadedWasm.pauseExecutionDeadline()?.let { handles += it }
        }
        return handles
    }

    private fun collectUpstreamCallersLocked(
        extensionId: String,
        contextStack: List<String>,
    ): Set<String> {
        val ids = linkedSetOf(extensionId)
        ids.addAll(contextStack)
        val queue = ArrayDeque(ids)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val upstream = activeCrossExtensionCallers[current].orEmpty()
            for (callerId in upstream) {
                if (ids.add(callerId)) queue.addLast(callerId)
            }
        }
        return ids
    }

    private fun maxUpstreamChainDepthLocked(
        extensionId: String,
        visited: MutableSet<String> = hashSetOf(),
    ): Int {
        if (!visited.add(extensionId)) return 1
        var maxParent = 0
        val upstream = activeCrossExtensionCallers[extensionId].orEmpty()
        for (callerId in upstream) {
            val depth = maxUpstreamChainDepthLocked(callerId, visited)
            if (depth > maxParent) maxParent = depth
        }
        visited.remove(extensionId)
        return 1 + maxParent
    }

    private suspend fun beginCrossExtensionHop(
        callerId: String,
        targetId: String,
        contextStack: List<String>,
    ): List<String> {
        val nextStack = EchoCrossExtensionGuard.validateNextHop(contextStack, callerId, targetId)
        lock.withLock {
            val upstream = collectUpstreamCallersLocked(callerId, contextStack)
            if (targetId in upstream) {
                throw EchoError.Custom(
                    code = "cross-extension-cycle",
                    message = "Circular cross-extension call rejected: $callerId -> $targetId",
                ).asException()
            }
            val depth = maxOf(
                contextStack.ifEmpty { listOf(callerId) }.size,
                maxUpstreamChainDepthLocked(callerId),
            )
            if (depth + 1 > MAX_CROSS_EXTENSION_DEPTH) {
                throw EchoError.Custom(
                    code = "cross-extension-depth",
                    message = "Cross-extension call depth exceeded max $MAX_CROSS_EXTENSION_DEPTH: $callerId -> $targetId",
                ).asException()
            }
            activeCrossExtensionCallers.getOrPut(targetId) { mutableListOf() }.add(callerId)
        }
        return nextStack
    }

    private suspend fun endCrossExtensionHop(callerId: String, targetId: String) {
        lock.withLock {
            val callers = activeCrossExtensionCallers[targetId]
            callers?.remove(callerId)
            if (callers != null && callers.isEmpty()) {
                activeCrossExtensionCallers.remove(targetId)
            }
        }
    }

    private suspend fun handleWebViewRun(
        entry: EchoExtensionEntry,
        effective: EchoEffectivePermissions,
        task: WebViewTask,
    ): WebViewResult {
        if (config.enforceWebViewPermissions) {
            EchoPermissionEnforcer.checkWebViewUrl(entry.id, effective, task.url)
            task.captureCookieUrls.forEach { cookieUrl ->
                EchoPermissionEnforcer.checkWebViewUrl(entry.id, effective, cookieUrl)
            }
        }
        val scopedTask = scopeWebViewTaskProfile(entry.id, task)
        val rawResult = config.extensionWebViewRunner?.invoke(entry.id, task)
            ?: config.webViewRunner.run(scopedTask)
        if (!config.enforceWebViewPermissions) {
            return rawResult
        }
        EchoPermissionEnforcer.checkWebViewUrl(entry.id, effective, rawResult.finalUrl)
        val filteredCookies = rawResult.cookies.filterKeys { cookieUrl ->
            EchoPermissionEnforcer.isWebViewUrlAllowed(effective, cookieUrl)
        }
        return if (filteredCookies.size == rawResult.cookies.size) {
            rawResult
        } else {
            rawResult.copy(cookies = filteredCookies)
        }
    }

    private fun scopeWebViewTaskProfile(extensionId: String, task: WebViewTask): WebViewTask {
        val profile = task.profile
        if (profile !is WebProfile.Persistent) return task
        return task.copy(profile = WebProfile.Persistent("ext:$extensionId:${profile.name}"))
    }

    private suspend fun handleCrossExtensionInvoke(
        entry: EchoExtensionEntry,
        effective: EchoEffectivePermissions,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
        crossExtStreams: CrossExtensionStreamRegistry,
        req: EchoHostCallbackRequest.ExtInvoke,
    ): ByteArray {
        EchoPermissionEnforcer.checkCrossExtension(
            extensionId = entry.id,
            permissions = effective.permissions,
            targetId = req.extensionId,
            deniedIds = effective.deniedExtensionIds,
        )
        val decodedRequest = try {
            decodeWire<EchoWireRequest>(req.request)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw EchoError.Custom(
                code = "invalid-cross-extension-request",
                message = "Malformed cross-extension request from '${entry.id}'",
            ).asException(cause = t)
        }
        if (!decodedRequest.isAllowedForCrossExtension()) {
            throw EchoError.Unauthorized.asException(
                "Extension '${entry.id}' is not permitted to invoke '${decodedRequest::class.simpleName}' on '${req.extensionId}'",
            )
        }
        val isTrackStream = decodedRequest is EchoWireRequest.TrackStream
        val contextStack = currentCoroutineContext()[CrossExtensionCallStack]?.stack.orEmpty()
        val nextStack = beginCrossExtensionHop(entry.id, req.extensionId, contextStack)
        val [target, envelopeBytes] = try {
            val resolved = resolveRemoteTargetForInvoke(
                callerId = entry.id,
                targetId = req.extensionId,
                nextStack = nextStack,
                loadedWasmProvider = loadedWasmProvider,
            ) ?: throw EchoError.Custom(
                "extension-not-found",
                "Target Wasm extension '${req.extensionId}' is not active",
            ).asException()
            val bytes = withContext(CrossExtensionCallStack(nextStack)) {
                resolved.invokeRawForCrossExtension(req.request, isTrackStream)
            }
            resolved to bytes
        } finally {
            withContext(NonCancellable) {
                endCrossExtensionHop(entry.id, req.extensionId)
            }
        }
        if (isTrackStream) {
            grantReturnedRawStreams(crossExtStreams, target.instanceId, envelopeBytes)
        }
        return envelopeBytes
    }

    private suspend fun resolveRemoteTargetForInvoke(
        callerId: String,
        targetId: String,
        nextStack: List<String>,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
    ): LoadedWasmEchoExtension? {
        lock.withLock { extensions[targetId] }?.let { return it }
        val catalog = config.remoteExtensionCatalog ?: return null
        if (catalog.listEnabledEntries().none { it.id == targetId }) return null
        return withPausedExecutionDeadline(callerId, loadedWasmProvider()) {
            withContext(CrossExtensionCallStack(nextStack)) {
                catalog.ensureAwake(targetId)
            }
        }
    }

    private suspend fun grantReturnedRawStreams(
        crossExtStreams: CrossExtensionStreamRegistry,
        targetInstanceId: Long,
        envelopeBytes: ByteArray,
    ) {
        val envelope = try {
            decodeWire<WireEnvelope>(envelopeBytes)
        } catch (_: Throwable) {
            return
        }
        if (!envelope.ok) return
        val media = try {
            decodeWire<WireStreamMedia>(envelope.data)
        } catch (_: Throwable) {
            return
        }
        val handles = mutableListOf<Long>()
        collectRawStreamHandles(media, handles)
        for (handle in handles) {
            crossExtStreams.grantHandle(targetInstanceId, handle)
        }
    }

    private fun collectRawStreamHandles(media: WireStreamMedia, out: MutableList<Long>) {
        when (media) {
            is WireStreamMedia.Raw -> out += media.handle
            is WireStreamMedia.Merged -> {
                collectRawStreamHandles(media.audio, out)
                collectRawStreamHandles(media.video, out)
            }
            is WireStreamMedia.Http,
            is WireStreamMedia.LocalFile,
            is WireStreamMedia.Subtitle,
            is WireStreamMedia.BackgroundVideo,
            -> Unit
        }
    }

    private suspend fun handleCrossExtensionRawStreamOpen(
        entry: EchoExtensionEntry,
        effective: EchoEffectivePermissions,
        crossExtStreams: CrossExtensionStreamRegistry,
        req: EchoHostCallbackRequest.ExtRawStreamOpen,
    ): Long {
        EchoPermissionEnforcer.checkCrossExtension(
            extensionId = entry.id,
            permissions = effective.permissions,
            targetId = req.extensionId,
            deniedIds = effective.deniedExtensionIds,
        )
        val target = lock.withLock { extensions[req.extensionId] }
            ?: throw EchoError.Custom("extension-not-found", "Target Wasm extension '${req.extensionId}' is not active")
                .asException()
        if (!crossExtStreams.isGranted(target.instanceId, req.streamHandle)) {
            throw EchoError.Unauthorized.asException(
                "Extension '${entry.id}' is not authorized to open raw stream handle ${req.streamHandle} on '${req.extensionId}'",
            )
        }
        val reader = EchoCrossExtensionGuard.withCrossExtensionHop(entry.id, target.info.id) {
            target.rawStreamForCrossExtension(
                WireStreamMedia.Raw(
                    handle = req.streamHandle,
                    contentLength = null,
                    seekable = true,
                    mimeType = "application/octet-stream",
                ),
            ).open(req.offset, req.length)
        }
        return crossExtStreams.register(req.extensionId, req.streamHandle, reader)
    }

    private suspend fun visibleRemoteExtensions(
        caller: EchoExtensionEntry,
        effective: EchoEffectivePermissions,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
    ): List<RemoteExtensionInfo> {
        if (!effective.permissions.extensions.enabled) return emptyList()
        val byId = linkedMapOf<String, RemoteExtensionInfo>()
        val activeSnapshot = lock.withLock { extensions.values.toList() }
        for (ext in activeSnapshot) {
            if (isRemoteExtensionAllowed(caller.id, effective, ext.info.id)) {
                byId[ext.info.id] = ext.toRemoteExtensionInfo()
            }
        }
        val catalog = config.remoteExtensionCatalog ?: return byId.values.toList()
        // First serve cached capability metadata without waking sleeping/hibernated extensions.
        for (cached in catalog.listCachedRemoteInfos()) {
            val id = cached.id
            if (id in byId || !isRemoteExtensionAllowed(caller.id, effective, id)) continue
            byId[id] = cached
        }
        for (candidate in catalog.listEnabledEntries()) {
            val id = candidate.id
            if (id in byId || !isRemoteExtensionAllowed(caller.id, effective, id)) continue
            val woken = wakeCatalogExtensionForDiscovery(caller.id, id, loadedWasmProvider) ?: continue
            byId[id] = woken.toRemoteExtensionInfo()
        }
        return byId.values.toList()
    }

    private suspend fun findVisibleRemoteExtension(
        caller: EchoExtensionEntry,
        effective: EchoEffectivePermissions,
        targetId: String,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
    ): RemoteExtensionInfo? {
        if (!isRemoteExtensionAllowed(caller.id, effective, targetId)) return null
        lock.withLock { extensions[targetId] }?.let { return it.toRemoteExtensionInfo() }
        val catalog = config.remoteExtensionCatalog ?: return null
        catalog.listCachedRemoteInfos().firstOrNull { it.id == targetId }?.let { return it }
        if (catalog.listEnabledEntries().none { it.id == targetId }) return null
        val woken = wakeCatalogExtensionForDiscovery(caller.id, targetId, loadedWasmProvider) ?: return null
        return woken.toRemoteExtensionInfo()
    }

    private fun isRemoteExtensionAllowed(
        callerId: String,
        effective: EchoEffectivePermissions,
        targetId: String,
    ): Boolean {
        val extPerm = effective.permissions.extensions
        if (!extPerm.enabled || targetId == callerId) return false
        return targetId !in effective.deniedExtensionIds &&
            (extPerm.ids.isEmpty() || targetId in extPerm.ids)
    }

    private fun LoadedWasmEchoExtension.toRemoteExtensionInfo(): RemoteExtensionInfo =
        RemoteExtensionInfo(
            id = info.id,
            packageId = info.packageId,
            name = info.name,
            version = info.version,
            capabilities = capabilities,
        )

    private suspend fun wakeCatalogExtensionForDiscovery(
        callerId: String,
        targetId: String,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
    ): LoadedWasmEchoExtension? {
        val catalog = config.remoteExtensionCatalog ?: return null
        val contextStack = currentCoroutineContext()[CrossExtensionCallStack]?.stack.orEmpty()
        var alreadyLoaded: LoadedWasmEchoExtension? = null
        val registeredHop = lock.withLock {
            alreadyLoaded = extensions[targetId]
            if (alreadyLoaded != null) {
                false
            } else {
                val upstream = collectUpstreamCallersLocked(callerId, contextStack)
                val depth = maxOf(
                    contextStack.ifEmpty { listOf(callerId) }.size,
                    maxUpstreamChainDepthLocked(callerId),
                )
                if (targetId in upstream || depth + 1 > MAX_CROSS_EXTENSION_DEPTH) {
                    false
                } else {
                    activeCrossExtensionCallers.getOrPut(targetId) { mutableListOf() }.add(callerId)
                    true
                }
            }
        }
        alreadyLoaded?.let { return it }
        if (!registeredHop) return null
        val nextStack = contextStack.ifEmpty { listOf(callerId) } + targetId
        return try {
            withPausedExecutionDeadline(callerId, loadedWasmProvider()) {
                withContext(CrossExtensionCallStack(nextStack)) {
                    catalog.ensureAwake(targetId)
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        } finally {
            withContext(NonCancellable) {
                endCrossExtensionHop(callerId, targetId)
            }
        }
    }

    private fun createHttpHandler(
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoEffectivePermissions,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
        httpStreams: ExtensionHttpStreamRegistry,
        httpUploads: ExtensionHttpUploadRegistry,
    ): NanoWasmHttpHandler = NanoWasmHttpHandler { request ->
        val client = requireNotNull(httpClient)
        try {
            withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                executeHttpWithRedirects(
                    client = client,
                    entry = entry,
                    permissionsProvider = permissionsProvider,
                    loadedWasmProvider = loadedWasmProvider,
                    httpStreams = httpStreams,
                    httpUploads = httpUploads,
                    request = request,
                )
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            config.logger?.log(
                NanoWasmExtensionLogEvent(
                    extensionId = entry.id,
                    level = NanoWasmExtensionLogEvent.Level.Warning,
                    message = "HTTP ${request.method} ${request.url.substringBefore('?')} failed: ${t.message ?: t::class.simpleName}",
                    throwable = t,
                ),
            )
            throw t
        }
    }

    private suspend fun executeHttpWithRedirects(
        client: HttpClient,
        entry: EchoExtensionEntry,
        permissionsProvider: () -> EchoEffectivePermissions,
        loadedWasmProvider: () -> NanoWasmLoadedExtension<EchoWasmBridgeNanoWasmProxy>?,
        httpStreams: ExtensionHttpStreamRegistry,
        httpUploads: ExtensionHttpUploadRegistry,
        request: NanoWasmHttpRequest,
    ): NanoWasmHttpResponse {
        fun headerValue(name: String): String? = request.headers
            .firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?.value
            ?.trim()
            ?.takeIf(String::isNotEmpty)

        val proxyUrl = headerValue(KTOR_WASI_HEADER_PROXY)
        val followRedirects = !headerValue(ECHO_HTTP_HEADER_FOLLOW_REDIRECTS).equals("false", ignoreCase = true)
        val allowStreaming = headerValue(ECHO_HTTP_HEADER_STREAM_RESPONSE).equals("true", ignoreCase = true)
        val connectTimeoutMs = clampGuestHttpTimeoutMs(headerValue(ECHO_HTTP_HEADER_CONNECT_TIMEOUT_MS)?.toLongOrNull())
        val socketTimeoutMs = clampGuestHttpTimeoutMs(headerValue(ECHO_HTTP_HEADER_SOCKET_TIMEOUT_MS)?.toLongOrNull())
        val guestRequestTimeoutMs = clampGuestHttpTimeoutMs(
            rawMs = headerValue(ECHO_HTTP_HEADER_REQUEST_TIMEOUT_MS)?.toLongOrNull(),
            allowInfinite = allowStreaming,
        )
        val effectiveRequestTimeoutMs = guestRequestTimeoutMs ?: if (allowStreaming) {
            HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        } else {
            null
        }
        val uploadHandle = headerValue(ECHO_HTTP_HEADER_UPLOAD_HANDLE)?.toLongOrNull()
        var stagedUpload: StagedHttpUpload? = uploadHandle?.let { httpUploads.take(it) }

        var baseHeaders = request.headers
            .filterNot { it.name.startsWith("X-Ktor-Wasi-", ignoreCase = true) }
            .map { it.name to it.value }
        var currentUrl = request.url
        var currentMethod = request.method
        var currentBody = request.body
        val maxResponseBytes = config.limits.maxHostCallBytes.toLong().coerceAtLeast(1L)
        var activeClient: HttpClient? = if (proxyUrl == null) client else null

        for (hop in 0..MAX_HTTP_REDIRECTS) {
            if (config.enforceHttpPermissions) {
                EchoPermissionEnforcer.checkHttpUrl(entry.id, permissionsProvider(), currentUrl)
            }
            val hopClient = activeClient ?: proxyHttpClientPool.getOrCreate(
                proxyUrl = requireNotNull(proxyUrl),
                installWebSockets = false,
                followRedirects = false,
                connectTimeoutMs = 15_000L,
                socketTimeoutMs = 20_000L,
                requestTimeoutMs = 30_000L,
            ).also { activeClient = it }
            val contentTypeHeader = baseHeaders.firstOrNull {
                it.first.equals(HttpHeaders.ContentType, ignoreCase = true)
            }?.second
            val bodyContent = stagedUpload?.toOutgoingContent(parseContentTypeOrNull(contentTypeHeader))
            val statement = prepareForwardedHttpRequest(
                client = hopClient,
                url = currentUrl,
                method = currentMethod,
                headers = baseHeaders,
                body = currentBody,
                bodyContent = bodyContent,
                connectTimeoutMs = connectTimeoutMs,
                socketTimeoutMs = socketTimeoutMs,
                requestTimeoutMs = effectiveRequestTimeoutMs,
            )
            when (
                val outcome = httpStreams.executeHop(
                    statement = statement,
                    redirectCodes = HTTP_REDIRECT_CODES,
                    followRedirects = followRedirects,
                    allowStreaming = allowStreaming,
                    maxNonStreamBytes = maxResponseBytes,
                    pauseDeadline = { loadedWasmProvider()?.pauseExecutionDeadline() },
                )
            ) {
                is HttpHopOutcome.Complete -> return outcome.response
                is HttpHopOutcome.Redirect -> {
                    if (hop == MAX_HTTP_REDIRECTS) {
                        throw EchoError.Network(
                            statusCode = outcome.statusCode,
                            message = "Too many HTTP redirects (exceeded $MAX_HTTP_REDIRECTS)",
                        ).asException()
                    }
                    val nextUrl = resolveHttpRelativeUrl(currentUrl, outcome.location)
                        ?: throw EchoError.Unauthorized.asException(
                            "Extension '${entry.id}' received invalid redirect Location '${outcome.location}'",
                        )
                    if (!sameOriginForCredentials(currentUrl, nextUrl)) {
                        baseHeaders = stripCrossOriginHeaders(baseHeaders)
                    }
                    val redirect = nextRedirectRequest(outcome.statusCode, currentMethod, currentBody)
                    if (redirect.third) {
                        stagedUpload = null
                        baseHeaders = stripContentTypeHeader(baseHeaders)
                    }
                    currentUrl = nextUrl
                    currentMethod = redirect.first
                    currentBody = redirect.second
                }
            }
        }
        throw EchoError.Network(message = "Too many HTTP redirects").asException()
    }

    private fun stripContentTypeHeader(headers: List<Pair<String, String>>): List<Pair<String, String>> =
        headers.filterNot { [name, _] ->
            name.equals(HttpHeaders.ContentType, ignoreCase = true)
        }

    private fun stripCrossOriginHeaders(headers: List<Pair<String, String>>): List<Pair<String, String>> =
        headers.filterNot { [name, _] ->
            name.equals(HttpHeaders.Authorization, ignoreCase = true) ||
                name.equals(HttpHeaders.ProxyAuthorization, ignoreCase = true) ||
                name.equals(HttpHeaders.Cookie, ignoreCase = true)
        }

    private fun nextRedirectRequest(
        statusCode: Int,
        method: String,
        body: ByteArray,
    ): Triple<String, ByteArray, Boolean> = when (statusCode) {
        303 -> {
            val nextMethod = if (method.equals("HEAD", ignoreCase = true)) "HEAD" else "GET"
            Triple(nextMethod, ByteArray(0), true)
        }
        301, 302 -> {
            if (method.equals("POST", ignoreCase = true)) {
                Triple("GET", ByteArray(0), true)
            } else {
                Triple(method, body, false)
            }
        }
        else -> Triple(method, body, false)
    }

    public suspend fun unload(id: String) {
        val ext = lock.withLock {
            val current = extensions[id] ?: return@withLock null
            extensions = if (closed) emptyMap() else extensions - id
            if (closed) extensions = emptyMap()
            current
        } ?: return
        withContext(NonCancellable) {
            ext.shutdown()
        }
    }

    public suspend fun closeAsync() {
        val snapshot = beginCloseLocked() ?: return
        try {
            if (snapshot.size > 1) {
                closeExtensionsInParallel(snapshot)
            } else {
                snapshot.forEach { closeExtensionAsyncSafely(it) }
            }
        } finally {
            closeSharedResources()
        }
    }

    private suspend fun closeExtensionsInParallel(snapshot: List<LoadedWasmEchoExtension>) {
        coroutineScope {
            for (ext in snapshot) {
                launch(Dispatchers.Default) {
                    closeExtensionAsyncSafely(ext)
                }
            }
        }
    }

    override fun close() {
        val snapshot = beginCloseBlocking() ?: return
        try {
            snapshot.forEach(::closeExtensionSafely)
        } finally {
            closeSharedResources()
        }
    }

    private suspend fun beginCloseLocked(): List<LoadedWasmEchoExtension>? = lock.withLock {
        if (closed) return@withLock null
        closed = true
        val snapshot = extensions.values.toList()
        extensions = emptyMap()
        snapshot
    }

    private fun beginCloseBlocking(): List<LoadedWasmEchoExtension>? = runBlockingOrImmediate(
        suspendBlock = { beginCloseLocked() },
        immediateFallback = {
            if (closed) {
                null
            } else {
                closed = true
                val snapshot = extensions.values.toList()
                extensions = emptyMap()
                snapshot
            }
        },
    )

    private suspend fun closeExtensionAsyncSafely(ext: LoadedWasmEchoExtension) {
        try {
            ext.shutdown()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    private fun closeExtensionSafely(ext: LoadedWasmEchoExtension) {
        try {
            ext.close()
        } catch (_: Throwable) {
        }
    }

    private fun closeSharedResources() {
        try {
            hostNetwork.close()
        } catch (_: Throwable) {
        }
        try {
            proxyHttpClientPool.close()
        } catch (_: Throwable) {
        }
        if (ownsHttpClient) {
            try {
                httpClient?.close()
            } catch (_: Throwable) {
            }
        }
    }
}

internal fun EchoWireRequest.isAllowedForCrossExtension(): Boolean = when (this) {
    EchoWireRequest.HomeTabs,
    is EchoWireRequest.HomePage,
    EchoWireRequest.LibraryTabs,
    is EchoWireRequest.LibraryPage,
    is EchoWireRequest.QuickSearch,
    is EchoWireRequest.SearchTabs,
    is EchoWireRequest.SearchResults,
    is EchoWireRequest.LoadFeedTabs,
    is EchoWireRequest.LoadFeed,
    is EchoWireRequest.TrackLoad,
    is EchoWireRequest.TrackStream,
    is EchoWireRequest.TrackChapters,
    is EchoWireRequest.TrackFeedTabs,
    is EchoWireRequest.TrackFeed,
    is EchoWireRequest.AlbumLoad,
    is EchoWireRequest.AlbumTracks,
    is EchoWireRequest.AlbumFeedTabs,
    is EchoWireRequest.AlbumFeed,
    is EchoWireRequest.ArtistLoad,
    is EchoWireRequest.ArtistFeedTabs,
    is EchoWireRequest.ArtistFeed,
    is EchoWireRequest.PlaylistLoad,
    is EchoWireRequest.PlaylistTracks,
    is EchoWireRequest.PlaylistFeedTabs,
    is EchoWireRequest.PlaylistFeed,
    is EchoWireRequest.RadioFrom,
    is EchoWireRequest.RadioTracks,
    is EchoWireRequest.LyricsSearch,
    is EchoWireRequest.LyricsForTrack,
    is EchoWireRequest.LyricsLoad,
    is EchoWireRequest.BackgroundsForTrack,
    is EchoWireRequest.BackgroundLoad,
    is EchoWireRequest.ActionShare,
    is EchoWireRequest.ResolveLink,
    is EchoWireRequest.LoadImage,
    is EchoWireRequest.ActionIsLiked,
    is EchoWireRequest.ActionIsSaved,
    is EchoWireRequest.ActionIsFollowing,
    is EchoWireRequest.ActionFollowCount,
    is EchoWireRequest.ActionIsHidden,
    -> true

    EchoWireRequest.OnStart,
    EchoWireRequest.OnStop,
    EchoWireRequest.OnSelected,
    is EchoWireRequest.SettingChanged,
    is EchoWireRequest.InvokeSettingAction,
    is EchoWireRequest.NetworkStateChanged,
    is EchoWireRequest.DeleteQuickSearch,
    is EchoWireRequest.PlaylistEditable,
    is EchoWireRequest.PlaylistCreate,
    is EchoWireRequest.PlaylistDelete,
    is EchoWireRequest.PlaylistEditMetadata,
    is EchoWireRequest.PlaylistAddTracks,
    is EchoWireRequest.PlaylistRemoveTracks,
    is EchoWireRequest.PlaylistMoveTrack,
    is EchoWireRequest.PlaylistEditCover,
    is EchoWireRequest.PlaylistEditPrivacy,
    is EchoWireRequest.PlaylistChanged,
    is EchoWireRequest.ActionSetLiked,
    is EchoWireRequest.ActionSetSaved,
    is EchoWireRequest.ActionSetFollowing,
    is EchoWireRequest.ActionSetHidden,
    is EchoWireRequest.ActionCustom,
    is EchoWireRequest.AuthAccountChanged,
    is EchoWireRequest.AuthWebComplete,
    is EchoWireRequest.AuthFormSubmit,
    is EchoWireRequest.TrackerTrackChanged,
    is EchoWireRequest.TrackerPlayingChanged,
    is EchoWireRequest.TrackerSeeked,
    is EchoWireRequest.TrackerProgress,
    is EchoWireRequest.TrackerMarkThreshold,
    is EchoWireRequest.TrackerMark,
    is EchoWireRequest.RawStreamRelease,
    is EchoWireRequest.LoadUiSurface,
    is EchoWireRequest.InvokeUiAction,
    is EchoWireRequest.PlayerCreateDeck,
    is EchoWireRequest.PlayerLoad,
    is EchoWireRequest.PlayerPlay,
    is EchoWireRequest.PlayerPause,
    is EchoWireRequest.PlayerStop,
    is EchoWireRequest.PlayerSeekTo,
    is EchoWireRequest.PlayerSetVolume,
    is EchoWireRequest.PlayerSetMuted,
    is EchoWireRequest.PlayerSetSpeed,
    is EchoWireRequest.PlayerSetAudioOutput,
    is EchoWireRequest.PlayerPollState,
    is EchoWireRequest.PlayerCloseDeck,
    is EchoWireRequest.CliInvoke,
    -> false
}

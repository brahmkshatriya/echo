package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.ECHO_CREDENTIAL_HEADER
import dev.brahmkshatriya.echo.dsl.EchoExtensionRuntime
import dev.brahmkshatriya.echo.dsl.EchoStorage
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
import dev.brahmkshatriya.echo.models.ByteChunkReader
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.EmittedExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.SeekableByteStream
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.StandardFeedItem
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
import dev.brahmkshatriya.echo.sandbox.CrossExtensionCallStack
import dev.brahmkshatriya.echo.sandbox.EchoCrossExtensionGuard
import dev.brahmkshatriya.echo.sandbox.executeForwardedHttpRequest
import dev.brahmkshatriya.echo.sandbox.normalizeEchoStoragePath
import dev.brahmkshatriya.echo.sandbox.readBoundedBodyBytes
import dev.brahmkshatriya.echo.sandbox.resolveHttpRelativeUrl
import dev.brahmkshatriya.echo.sandbox.sameOriginForCredentials
import dev.brahmkshatriya.wasmtime.WasmtimeExtensionLogEvent
import dev.brahmkshatriya.wasmtime.WasmtimeExtensionLogger
import dev.brahmkshatriya.wasmtime.WasmtimeHostResourceHandler
import dev.brahmkshatriya.wasmtime.WasmtimeHostResourceRegistry
import dev.brahmkshatriya.wasmtime.WasmtimeHostServices
import dev.brahmkshatriya.wasmtime.WasmtimeHttpHandler
import dev.brahmkshatriya.wasmtime.WasmtimeHttpHeader
import dev.brahmkshatriya.wasmtime.WasmtimeHttpRequest
import dev.brahmkshatriya.wasmtime.WasmtimeHttpResponse
import dev.brahmkshatriya.wasmtime.WasmtimeLimits
import dev.brahmkshatriya.wasmtime.WasmtimeLoadedExtension
import dev.brahmkshatriya.wasmtime.WasmtimeRuntime
import dev.brahmkshatriya.wasmtime.generated.EchoWasmBridgeWasmtimeProxy
import dev.brahmkshatriya.wasmtime.loadWasmtimeExtension
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.cancel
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

public const val MAX_CROSS_EXTENSION_DEPTH: Int = dev.brahmkshatriya.echo.sandbox.MAX_CROSS_EXTENSION_DEPTH
private const val MAX_HTTP_REDIRECTS: Int = 10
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
        services: WasmtimeHostServices,
        limits: WasmtimeLimits,
    ): WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy>
}

public class EchoWasmHostConfig(
    public val echoVersion: String = "0.0.1",
    public val runtime: WasmtimeRuntime? = null,
    public val httpClient: HttpClient? = null,
    public val customHttpHandler: ((EchoExtensionEntry) -> WasmtimeHttpHandler)? = null,
    public val limits: WasmtimeLimits = WasmtimeLimits(
        maxMemoryBytes = 128L * 1024L * 1024L,
        fuel = 0L,
        maxExecutionMillis = 45_000L,
        maxHostCallBytes = 16 * 1024 * 1024,
    ),
    public val settingsStore: EchoSettingsStore = InMemoryEchoSettingsStore(),
    public val credentialVault: EchoCredentialVault = InMemoryEchoCredentialVault(),
    public val webViewRunner: EchoWebViewRunner = UnsupportedEchoWebViewRunner,
    public val extensionWebViewRunner: (suspend (extensionId: String, task: WebViewTask) -> WebViewResult)? = null,
    public val messageSink: EchoMessageSink = NoOpEchoMessageSink,
    public val eventSink: EchoEventSink = NoOpEchoEventSink,
    public val storageProvider: (packageId: String, extensionId: String) -> EchoStorage = { _, _ -> InMemoryEchoStorage() },
    public val sharedStorageProvider: (packageId: String) -> EchoStorage = { InMemoryEchoStorage() },
    public val networkStateProvider: () -> NetworkState = { NetworkState.Unmetered },
    public val logger: WasmtimeExtensionLogger? = null,
    public val enforceHttpPermissions: Boolean = true,
    public val enforceWebViewPermissions: Boolean = true,
    public val enforceWebSocketPermissions: Boolean = true,
    public val enforceSocketPermissions: Boolean = true,
    public val wasmExtensionLoader: EchoWasmExtensionLoader? = null,
)

private class WasmRemoteSeekableByteStream(
    private val loaded: WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy>,
    private val rawHandle: Long,
    override val contentLength: Long?,
    override val seekable: Boolean,
) : SeekableByteStream {
    override suspend fun open(offset: Long, length: Long?): ByteChunkReader {
        val opened = loaded.api.streamOpen(
            encodeStreamRequest(EchoStreamRequest.RawMedia(rawHandle, offset, length)),
        ).decodeEnvelope<WireStreamOpenResponse>()
        return object : ByteChunkReader {
            private var closed = false

            override suspend fun read(maxBytes: Int): ByteArray? {
                check(!closed) { "Wasm ByteChunkReader is closed" }
                val chunk = loaded.api.streamRead(opened.streamId, maxBytes)
                if (chunk.isEmpty()) {
                    closed = true
                    return null
                }
                return chunk
            }

            override suspend fun close() {
                if (closed) return
                closed = true
                withContext(NonCancellable) {
                    loaded.api.streamClose(opened.streamId, EchoStreamCloseReason.NORMAL)
                }
            }
        }
    }

    @Volatile
    private var released = false

    override suspend fun close() {
        release()
    }

    suspend fun release() {
        if (released) return
        released = true
        withContext(NonCancellable) {
            try {
                loaded.api.invoke(encodeWireRequest(EchoWireRequest.RawStreamRelease(rawHandle))).decodeUnitEnvelope()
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
    internal val instanceId: Long = 0L,
    internal val livePermissions: LiveExtensionPermissions,
    private val loaded: WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy>,
    private val remoteResources: WasmtimeHostResourceRegistry,
    private val hostCallbackHandle: Long,
    private val onClose: () -> Unit = {},
) : EchoExtensionRuntime<StandardFeedItem> {
    private val rawFactory = WireRawStreamFactory { raw ->
        WasmRemoteSeekableByteStream(
            loaded = loaded,
            rawHandle = raw.handle,
            contentLength = raw.contentLength,
            seekable = raw.seekable,
        )
    }

    public val content: RemoteExtension = RemoteExtensionWireClient(
        info = RemoteExtensionInfo(
            id = info.id,
            packageId = info.packageId,
            name = info.name,
            version = info.version,
            capabilities = capabilities,
        ),
        rawFactory = rawFactory,
        callEnvelope = ::invokeRaw,
    )

    internal suspend fun invokeRaw(request: ByteArray): ByteArray =
        loaded.api.invoke(request)

    internal fun pauseExecutionDeadline(): AutoCloseable? =
        loaded.pauseExecutionDeadline()

    private suspend inline fun <T> onWorker(crossinline block: suspend () -> T): T =
        withContext(Dispatchers.Default) { block() }

    private suspend fun invoke(request: EchoWireRequest): ByteArray =
        invokeRaw(encodeWireRequest(request))

    internal fun rawStreamForCrossExtension(raw: WireStreamMedia.Raw): SeekableByteStream =
        rawFactory.create(raw)

    override suspend fun start(): Unit = onWorker {
        invoke(EchoWireRequest.OnStart).decodeUnitEnvelope()
    }

    override suspend fun stop(): Unit = onWorker {
        invoke(EchoWireRequest.OnStop).decodeUnitEnvelope()
    }

    override suspend fun selected(): Unit = onWorker {
        invoke(EchoWireRequest.OnSelected).decodeUnitEnvelope()
    }

    override suspend fun updateSetting(key: String, encodedValue: String?): Unit = onWorker {
        invoke(EchoWireRequest.SettingChanged(key, encodedValue)).decodeUnitEnvelope()
    }

    override suspend fun invokeSettingAction(key: String): Unit = onWorker {
        invoke(EchoWireRequest.InvokeSettingAction(key)).decodeUnitEnvelope()
    }

    override suspend fun setNetworkState(state: NetworkState): Unit = updateNetworkState(state)

    public suspend fun updateNetworkState(state: NetworkState): Unit = onWorker {
        invoke(EchoWireRequest.NetworkStateChanged(state)).decodeUnitEnvelope()
    }

    override suspend fun homeTabs(): List<Tab> = onWorker {
        invoke(EchoWireRequest.HomeTabs).decodeEnvelope()
    }

    override suspend fun homePage(tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> = onWorker {
        invoke(EchoWireRequest.HomePage(tab, cursor))
            .decodeEnvelope<WireFeedPage<StandardFeedItem>>()
            .toModel()
    }

    override suspend fun libraryTabs(): List<Tab> = onWorker {
        invoke(EchoWireRequest.LibraryTabs).decodeEnvelope()
    }

    override suspend fun libraryPage(tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> = onWorker {
        invoke(EchoWireRequest.LibraryPage(tab, cursor))
            .decodeEnvelope<WireFeedPage<StandardFeedItem>>()
            .toModel()
    }

    override suspend fun quickSearch(query: String): List<QuickSearchItem> = onWorker {
        content.quickSearch(query)
    }

    override suspend fun deleteQuickSearch(item: QuickSearchItem): Unit = onWorker {
        invoke(EchoWireRequest.DeleteQuickSearch(item)).decodeUnitEnvelope()
    }

    override suspend fun searchTabs(query: String): List<Tab> = onWorker {
        invoke(EchoWireRequest.SearchTabs(query)).decodeEnvelope()
    }

    override suspend fun searchResults(query: String, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> = onWorker {
        content.search(query, tab, cursor)
    }

    override suspend fun loadFeedTabs(ref: FeedRef): List<Tab> = onWorker {
        invoke(EchoWireRequest.LoadFeedTabs(ref)).decodeEnvelope()
    }

    override suspend fun loadFeed(ref: FeedRef, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> = onWorker {
        content.loadFeed(ref, tab, cursor)
    }

    override suspend fun loadTrack(track: Track): Track = onWorker {
        content.loadTrack(track)
    }

    override suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia = onWorker {
        content.resolveStream(track, streamable)
    }

    override suspend fun loadTrackChapters(track: Track): List<Chapter> = onWorker {
        invoke(EchoWireRequest.TrackChapters(track)).decodeEnvelope()
    }

    override suspend fun loadTrackFeedTabs(track: Track): List<Tab> = onWorker {
        invoke(EchoWireRequest.TrackFeedTabs(track)).decodeEnvelope()
    }

    override suspend fun loadTrackFeed(track: Track, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> = onWorker {
        invoke(EchoWireRequest.TrackFeed(track, tab, cursor))
            .decodeEnvelope<WireFeedPage<StandardFeedItem>>()
            .toModel()
    }

    override suspend fun loadAlbum(album: Album): Album = onWorker {
        content.loadAlbum(album)
    }

    override suspend fun loadAlbumTracks(album: Album, cursor: String?): FeedPage<Track> = onWorker {
        invoke(EchoWireRequest.AlbumTracks(album, cursor))
            .decodeEnvelope<WireFeedPage<Track>>()
            .toModel()
    }

    override suspend fun loadAlbumFeedTabs(album: Album): List<Tab> = onWorker {
        invoke(EchoWireRequest.AlbumFeedTabs(album)).decodeEnvelope()
    }

    override suspend fun loadAlbumFeed(album: Album, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> = onWorker {
        invoke(EchoWireRequest.AlbumFeed(album, tab, cursor))
            .decodeEnvelope<WireFeedPage<StandardFeedItem>>()
            .toModel()
    }

    override suspend fun loadArtist(artist: Artist): Artist = onWorker {
        content.loadArtist(artist)
    }

    override suspend fun loadArtistFeedTabs(artist: Artist): List<Tab> = onWorker {
        invoke(EchoWireRequest.ArtistFeedTabs(artist)).decodeEnvelope()
    }

    override suspend fun loadArtistFeed(artist: Artist, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> = onWorker {
        invoke(EchoWireRequest.ArtistFeed(artist, tab, cursor))
            .decodeEnvelope<WireFeedPage<StandardFeedItem>>()
            .toModel()
    }

    override suspend fun loadPlaylist(playlist: Playlist): Playlist = onWorker {
        content.loadPlaylist(playlist)
    }

    override suspend fun loadPlaylistTracks(playlist: Playlist, cursor: String?): FeedPage<Track> = onWorker {
        invoke(EchoWireRequest.PlaylistTracks(playlist, cursor))
            .decodeEnvelope<WireFeedPage<Track>>()
            .toModel()
    }

    override suspend fun loadPlaylistFeedTabs(playlist: Playlist): List<Tab> = onWorker {
        invoke(EchoWireRequest.PlaylistFeedTabs(playlist)).decodeEnvelope()
    }

    override suspend fun loadPlaylistFeed(playlist: Playlist, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> = onWorker {
        invoke(EchoWireRequest.PlaylistFeed(playlist, tab, cursor))
            .decodeEnvelope<WireFeedPage<StandardFeedItem>>()
            .toModel()
    }

    override suspend fun editablePlaylists(track: Track?): List<Pair<Playlist, Boolean>> = onWorker {
        invoke(EchoWireRequest.PlaylistEditable(track))
            .decodeEnvelope<List<WireEditablePlaylistEntry>>()
            .map { it.playlist to it.containsTrack }
    }

    override suspend fun createPlaylist(title: String, description: String?): Playlist = onWorker {
        invoke(EchoWireRequest.PlaylistCreate(title, description)).decodeEnvelope()
    }

    override suspend fun deletePlaylist(playlist: Playlist): Unit = onWorker {
        invoke(EchoWireRequest.PlaylistDelete(playlist)).decodeUnitEnvelope()
    }

    override suspend fun editPlaylistMetadata(playlist: Playlist, title: String, description: String?): Unit = onWorker {
        invoke(EchoWireRequest.PlaylistEditMetadata(playlist, title, description)).decodeUnitEnvelope()
    }

    override suspend fun addPlaylistTracks(playlist: Playlist, existing: List<Track>, index: Int, newTracks: List<Track>): Unit = onWorker {
        invoke(EchoWireRequest.PlaylistAddTracks(playlist, existing, index, newTracks)).decodeUnitEnvelope()
    }

    override suspend fun removePlaylistTracks(playlist: Playlist, existing: List<Track>, indices: List<Int>): Unit = onWorker {
        invoke(EchoWireRequest.PlaylistRemoveTracks(playlist, existing, indices)).decodeUnitEnvelope()
    }

    override suspend fun movePlaylistTrack(playlist: Playlist, existing: List<Track>, fromIndex: Int, toIndex: Int): Unit = onWorker {
        invoke(EchoWireRequest.PlaylistMoveTrack(playlist, existing, fromIndex, toIndex)).decodeUnitEnvelope()
    }

    override suspend fun editPlaylistCover(playlist: Playlist, bytes: ByteArray, mimeType: String): Unit = onWorker {
        invoke(EchoWireRequest.PlaylistEditCover(playlist, bytes, mimeType)).decodeUnitEnvelope()
    }

    override suspend fun editPlaylistPrivacy(playlist: Playlist, isPrivate: Boolean): Unit = onWorker {
        invoke(EchoWireRequest.PlaylistEditPrivacy(playlist, isPrivate)).decodeUnitEnvelope()
    }

    override suspend fun notifyPlaylistChanged(playlist: Playlist): Unit = onWorker {
        invoke(EchoWireRequest.PlaylistChanged(playlist)).decodeUnitEnvelope()
    }

    override suspend fun radioFrom(item: Actionable, context: Actionable?): Radio = onWorker {
        invoke(EchoWireRequest.RadioFrom(item, context)).decodeEnvelope()
    }

    override suspend fun loadRadioTracks(radio: Radio, cursor: String?): FeedPage<Track> = onWorker {
        invoke(EchoWireRequest.RadioTracks(radio, cursor))
            .decodeEnvelope<WireFeedPage<Track>>()
            .toModel()
    }

    override suspend fun isLiked(item: Actionable): Boolean = onWorker {
        invoke(EchoWireRequest.ActionIsLiked(item)).decodeEnvelope()
    }

    override suspend fun setLiked(item: Actionable, liked: Boolean): Unit = onWorker {
        invoke(EchoWireRequest.ActionSetLiked(item, liked)).decodeUnitEnvelope()
    }

    override suspend fun isSaved(item: Actionable): Boolean = onWorker {
        invoke(EchoWireRequest.ActionIsSaved(item)).decodeEnvelope()
    }

    override suspend fun setSaved(item: Actionable, saved: Boolean): Unit = onWorker {
        invoke(EchoWireRequest.ActionSetSaved(item, saved)).decodeUnitEnvelope()
    }

    override suspend fun isFollowing(item: Actionable): Boolean = onWorker {
        invoke(EchoWireRequest.ActionIsFollowing(item)).decodeEnvelope()
    }

    override suspend fun followCount(item: Actionable): Long? = onWorker {
        invoke(EchoWireRequest.ActionFollowCount(item)).decodeEnvelope()
    }

    override suspend fun setFollowing(item: Actionable, following: Boolean): Unit = onWorker {
        invoke(EchoWireRequest.ActionSetFollowing(item, following)).decodeUnitEnvelope()
    }

    override suspend fun isHidden(item: Actionable): Boolean = onWorker {
        invoke(EchoWireRequest.ActionIsHidden(item)).decodeEnvelope()
    }

    override suspend fun setHidden(item: Actionable, hidden: Boolean): Unit = onWorker {
        invoke(EchoWireRequest.ActionSetHidden(item, hidden)).decodeUnitEnvelope()
    }

    override suspend fun shareUrl(item: Actionable): String = onWorker {
        invoke(EchoWireRequest.ActionShare(item)).decodeEnvelope()
    }

    override suspend fun resolveLink(url: String): DeepLinkTarget? = onWorker {
        invoke(EchoWireRequest.ResolveLink(url)).decodeEnvelope()
    }

    override suspend fun invokeCustomAction(id: String, context: ActionContext): Unit = onWorker {
        invoke(EchoWireRequest.ActionCustom(id, context)).decodeUnitEnvelope()
    }

    override suspend fun notifyAccountChanged(account: Account?): Unit = onWorker {
        invoke(EchoWireRequest.AuthAccountChanged(account)).decodeUnitEnvelope()
    }

    override suspend fun completeWebLogin(id: String, result: WebViewResult): AuthResult = onWorker {
        invoke(EchoWireRequest.AuthWebComplete(id, result)).decodeEnvelope()
    }

    override suspend fun submitFormLogin(id: String, values: Map<String, String>): AuthResult = onWorker {
        invoke(EchoWireRequest.AuthFormSubmit(id, values)).decodeEnvelope()
    }

    override suspend fun completeOAuthLogin(id: String, callbackUrl: String, code: String?): AuthResult = onWorker {
        invoke(EchoWireRequest.AuthOAuthCallback(id, callbackUrl, code)).decodeEnvelope()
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

    override suspend fun trackChanged(details: TrackPlaybackDetails?): Unit = onWorker {
        invoke(EchoWireRequest.TrackerTrackChanged(details)).decodeUnitEnvelope()
    }

    override suspend fun playingChanged(details: TrackPlaybackDetails?, isPlaying: Boolean): Unit = onWorker {
        invoke(EchoWireRequest.TrackerPlayingChanged(details, isPlaying)).decodeUnitEnvelope()
    }

    override suspend fun seeked(details: TrackPlaybackDetails): Unit = onWorker {
        invoke(EchoWireRequest.TrackerSeeked(details)).decodeUnitEnvelope()
    }

    override suspend fun trackerProgress(details: TrackPlaybackDetails): Unit = onWorker {
        invoke(EchoWireRequest.TrackerProgress(details)).decodeUnitEnvelope()
    }

    override suspend fun trackerMarkThresholdMs(details: TrackPlaybackDetails): Long = onWorker {
        invoke(EchoWireRequest.TrackerMarkThreshold(details)).decodeEnvelope()
    }

    override suspend fun trackerMark(details: TrackPlaybackDetails): Unit = onWorker {
        invoke(EchoWireRequest.TrackerMark(details)).decodeUnitEnvelope()
    }

    override fun openEventStreamFlow(): Flow<ExtensionEvent> = openEventStream()

    /**
     * Opens the extension's `eventStream { ... }` over [dev.brahmkshatriya.echo.protocol.EchoWasmBridge]
     * as a cold [Flow] that closes the guest stream on completion or cancellation.
     */
    public fun openEventStream(): Flow<ExtensionEvent> = flow {
        val opened = loaded.api.streamOpen(encodeStreamRequest(EchoStreamRequest.Events))
            .decodeEnvelope<WireStreamOpenResponse>()
        var completed = false
        try {
            while (true) {
                val frame = loaded.api.streamRead(opened.streamId, 64 * 1024)
                if (frame.isEmpty()) {
                    completed = true
                    break
                }
                emit(decodeWire<ExtensionEvent>(frame))
            }
        } finally {
            if (!completed) {
                withContext(NonCancellable) {
                    loaded.api.streamClose(opened.streamId, EchoStreamCloseReason.CANCELLED)
                }
            }
        }
    }.flowOn(Dispatchers.Default)

    public suspend fun shutdown() {
        onClose()
        withContext(NonCancellable) {
            try {
                loaded.shutdown()
            } finally {
                remoteResources.release(hostCallbackHandle)
            }
        }
    }

    public fun close() {
        onClose()
        try {
            loaded.close()
        } finally {
            runBlockingOrImmediate(
                suspendBlock = { remoteResources.release(hostCallbackHandle) },
                immediateFallback = {},
            )
        }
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
    private val remoteResources = WasmtimeHostResourceRegistry()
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
                install(WebSockets)
            }
        }
    } else {
        null
    }
    private val hostNetwork = EchoHostNetwork(
        borrowedHttpClient = if (config.httpClient == null) httpClient else null,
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
    ): List<LoadedWasmEchoExtension> {
        check(!closed) { "WasmExtensionManager is closed" }
        val manifest = archive.manifest
        require(manifest.runtime == EchoRuntimeKind.Wasm) {
            "Expected Wasm package for '${manifest.packageId}', found ${manifest.runtime}"
        }
        require(manifest.protocolVersion in 1..ECHO_BRIDGE_PROTOCOL_VERSION) {
            "Unsupported bridge protocol version ${manifest.protocolVersion}"
        }
        val wasmBytes = requireNotNull(archive.wasmBytes) {
            "Wasm binary missing from package '${manifest.packageId}'"
        }
        val targets = manifest.extensions.filter { it.id in enabledIds }
        val loadedList = mutableListOf<LoadedWasmEchoExtension>()
        try {
            for (entry in targets) {
                loadedList += loadSingleExtension(
                    manifest = manifest,
                    entry = entry,
                    wasmBytes = wasmBytes,
                    startImmediately = startImmediately,
                    permissionPolicy = permissionPolicies[entry.id] ?: EchoExtensionPermissionPolicy.Default,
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
     *
     * Returns `true` when shared package permissions (`sharedStorage` / `sharedCredentials`) changed,
     * which requires reloading the extension because handshake capabilities are bound once.
     */
    public suspend fun updatePermissionPolicy(
        extensionId: String,
        policy: EchoExtensionPermissionPolicy,
    ): Boolean = lock.withLock {
        val ext = extensions[extensionId] ?: return@withLock false
        val previous = ext.livePermissions.effective
        val next = EchoPermissionEnforcer.resolve(
            declared = ext.entry.permissions,
            declaredShared = ext.manifest.sharedPermissions,
            policy = policy,
        )
        ext.livePermissions.effective = next
        previous.shared.storage != next.shared.storage ||
            previous.shared.credentials != next.shared.credentials
    }

    private suspend fun loadSingleExtension(
        manifest: EchoManifest,
        entry: EchoExtensionEntry,
        wasmBytes: ByteArray,
        startImmediately: Boolean,
        permissionPolicy: EchoExtensionPermissionPolicy,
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
            declaredShared = manifest.sharedPermissions,
            policy = permissionPolicy,
        )
        val livePermissions = LiveExtensionPermissions(initialEffective)
        val permissionsProvider: () -> EchoEffectivePermissions = { livePermissions.effective }
        val extensionScopeKey = "ext:$safePackageId:$extId"
        val packageScopeKey = "pkg:$safePackageId"
        val crossExtStreams = CrossExtensionStreamRegistry()

        var callbackHandle: Long? = null
        var loadedWasm: WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy>? = null
        var loadedExt: LoadedWasmEchoExtension? = null

        val callbackHandler = WasmtimeHostResourceHandler { _, payload ->
            handleHostCallback(
                manifest = manifest,
                entry = entry,
                extensionScopeKey = extensionScopeKey,
                packageScopeKey = packageScopeKey,
                permissionsProvider = permissionsProvider,
                loadedWasmProvider = { loadedWasm },
                crossExtStreams = crossExtStreams,
                rawPayload = payload,
            )
        }
        try {
            val registeredCallbackHandle = remoteResources.register(
                handler = callbackHandler,
                close = { crossExtStreams.closeAll() },
            )
            callbackHandle = registeredCallbackHandle

            val httpHandler = config.customHttpHandler?.invoke(entry) ?: createHttpHandler(
                entry = entry,
                extensionScopeKey = extensionScopeKey,
                packageScopeKey = packageScopeKey,
                permissionsProvider = permissionsProvider,
            )
            val credentialProvider = if (entry.permissions.credentials || manifest.sharedPermissions.credentials) {
                createExtensionCredentialProvider(
                    extensionId = extId,
                    extensionScopeKey = extensionScopeKey,
                    packageScopeKey = packageScopeKey,
                    permissionsProvider = permissionsProvider,
                    vault = config.credentialVault,
                    deferHttpCredentials = config.customHttpHandler == null,
                )
            } else {
                null
            }

            val hostServices = WasmtimeHostServices(
                http = httpHandler,
                webSocket = hostNetwork.effectiveWebSocketHandlerFor(entry) { livePermissions.effective },
                sockets = hostNetwork.effectiveSocketHandlerFor(entry) { livePermissions.effective },
                storage = null,
                credentials = credentialProvider,
                remoteResources = remoteResources,
                logger = config.logger ?: WasmtimeExtensionLogger { },
            )

            val wasm = withContext(Dispatchers.Default) {
                config.wasmExtensionLoader?.load(
                    extensionId = extId,
                    extensionName = entry.name,
                    wasmBytes = wasmBytes,
                    services = hostServices,
                    limits = config.limits,
                ) ?: loadWasmtimeExtension(
                    wasm = wasmBytes,
                    runtime = config.runtime,
                    manifest = null,
                    services = hostServices,
                    limits = config.limits,
                    proxyFactory = ::EchoWasmBridgeWasmtimeProxy,
                )
            }
            loadedWasm = wasm

            val info = ExtensionInfo(
                id = extId,
                packageId = safePackageId,
                name = entry.name,
                version = manifest.version,
                echoVersion = config.echoVersion,
                platform = currentHostPlatform(),
                runtime = RuntimeTier.Wasm,
            )
            val hsReq = WireHandshakeRequest(
                protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                info = info,
                hostCallbackHandle = registeredCallbackHandle,
                initialSettings = config.settingsStore.getAll(extId),
                initialNetworkState = config.networkStateProvider(),
                storageEnabled = entry.permissions.storage,
                sharedStorageEnabled = initialEffective.shared.storage,
                sharedCredentialsEnabled = initialEffective.shared.credentials,
            )
            val hsResp = withContext(Dispatchers.Default) {
                decodeWire<WireHandshakeResponse>(wasm.api.handshake(encodeWire(hsReq)))
            }
            hsResp.error?.let { err -> throw EchoException(err) }
            if (extId !in hsResp.registeredIds || hsResp.activeExtensionId != extId) {
                throw EchoError.Custom(
                    code = "extension-id-mismatch",
                    message = "Strict dual-match failed for '$extId': registered in code = ${hsResp.registeredIds}",
                ).asException()
            }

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
                instanceId = instanceId,
                livePermissions = livePermissions,
                loaded = wasm,
                remoteResources = remoteResources,
                hostCallbackHandle = registeredCallbackHandle,
                onClose = { crossExtStreams.markClosed() },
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
                cleanupFailedLoad(extId, crossExtStreams, loadedExt, loadedWasm, callbackHandle)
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
        loadedExt: LoadedWasmEchoExtension?,
        loadedWasm: WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy>?,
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
        if (callbackHandle != null) {
            try {
                remoteResources.release(callbackHandle)
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun handleHostCallback(
        manifest: EchoManifest,
        entry: EchoExtensionEntry,
        extensionScopeKey: String,
        packageScopeKey: String,
        permissionsProvider: () -> EchoEffectivePermissions,
        loadedWasmProvider: () -> WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy>?,
        crossExtStreams: CrossExtensionStreamRegistry,
        rawPayload: ByteArray,
    ): ByteArray = try {
        val req = decodeWire<EchoHostCallbackRequest>(rawPayload)
        val result = dispatchHostCallback(
            manifest = manifest,
            entry = entry,
            extensionScopeKey = extensionScopeKey,
            packageScopeKey = packageScopeKey,
            permissionsProvider = permissionsProvider,
            loadedWasmProvider = loadedWasmProvider,
            crossExtStreams = crossExtStreams,
            req = req,
        )
        encodeWire(WireEnvelope(ok = true, data = result))
    } catch (c: CancellationException) {
        throw c
    } catch (ex: EchoException) {
        encodeWire(WireEnvelope(ok = false, error = ex.error, errorMessage = ex.message))
    } catch (t: Throwable) {
        val msg = t.message ?: t::class.simpleName ?: "Host callback failed"
        encodeWire(WireEnvelope(ok = false, error = EchoError.Custom("host-callback", msg), errorMessage = msg))
    }

    private suspend fun dispatchHostCallback(
        manifest: EchoManifest,
        entry: EchoExtensionEntry,
        extensionScopeKey: String,
        packageScopeKey: String,
        permissionsProvider: () -> EchoEffectivePermissions,
        loadedWasmProvider: () -> WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy>?,
        crossExtStreams: CrossExtensionStreamRegistry,
        req: EchoHostCallbackRequest,
    ): ByteArray {
        fun credentialScopeKey(shared: Boolean): String {
            val effective = permissionsProvider()
            return if (shared) {
                EchoPermissionEnforcer.checkSharedCredentials(entry.id, effective.shared)
                packageScopeKey
            } else {
                EchoPermissionEnforcer.checkCredentials(entry.id, effective.permissions)
                extensionScopeKey
            }
        }

        suspend fun requireStorage(shared: Boolean): EchoStorage {
            val effective = permissionsProvider()
            return if (shared) {
                EchoPermissionEnforcer.checkSharedStorage(entry.id, effective.shared)
                lock.withLock {
                    sharedStorageByPackage.getOrPut(manifest.packageId) {
                        config.sharedStorageProvider(manifest.packageId)
                    }
                }
            } else {
                EchoPermissionEnforcer.checkStorage(entry.id, effective.permissions)
                lock.withLock {
                    extensionStorageByScope.getOrPut(extensionScopeKey) {
                        config.storageProvider(manifest.packageId, entry.id)
                    }
                }
            }
        }

        return when (req) {
            is EchoHostCallbackRequest.SettingWrite -> {
                val encoded = req.encodedValue
                if (encoded == null) {
                    config.settingsStore.remove(entry.id, req.key)
                } else {
                    config.settingsStore.set(entry.id, req.key, encoded)
                }
                ByteArray(0)
            }
            is EchoHostCallbackRequest.CredentialGet -> {
                val scopeKey = credentialScopeKey(req.shared)
                encodeWire<String?>(config.credentialVault.get(scopeKey, req.key))
            }
            is EchoHostCallbackRequest.CredentialPut -> {
                val scopeKey = credentialScopeKey(req.shared)
                config.credentialVault.put(scopeKey, req.key, req.value)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.CredentialRemove -> {
                val scopeKey = credentialScopeKey(req.shared)
                config.credentialVault.remove(scopeKey, req.key)
                ByteArray(0)
            }
            is EchoHostCallbackRequest.CredentialBindHttp -> {
                val scopeKey = credentialScopeKey(req.shared)
                config.credentialVault.bindHttpHeader(
                    scopeKey,
                    req.name,
                    req.headerName,
                    req.headerValue,
                    req.allowedHosts,
                )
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
            is EchoHostCallbackRequest.MessageShow -> {
                val actionClicked = withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                    config.messageSink.show(entry.id, req.text, req.actionLabel)
                }
                encodeWire(actionClicked)
            }
            is EchoHostCallbackRequest.WebViewRun -> {
                val result = if (req.task.interactive) {
                    withPausedExecutionDeadline(entry.id, loadedWasmProvider()) {
                        handleWebViewRun(entry, permissionsProvider(), req.task)
                    }
                } else {
                    handleWebViewRun(entry, permissionsProvider(), req.task)
                }
                encodeWire(result)
            }
            EchoHostCallbackRequest.ExtList -> {
                encodeWire(visibleRemoteExtensions(entry, permissionsProvider()))
            }
            is EchoHostCallbackRequest.ExtListWith -> {
                encodeWire(visibleRemoteExtensions(entry, permissionsProvider()).filter { req.capability in it.capabilities })
            }
            is EchoHostCallbackRequest.ExtGet -> {
                encodeWire(visibleRemoteExtensions(entry, permissionsProvider()).firstOrNull { it.id == req.extensionId })
            }
            is EchoHostCallbackRequest.ExtInvoke -> {
                encodeWire(handleCrossExtensionInvoke(entry, permissionsProvider(), crossExtStreams, req))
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
        }
    }

    private suspend fun <T> withPausedExecutionDeadline(
        extensionId: String,
        currentLoadedWasm: WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy>?,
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
        currentLoadedWasm: WasmtimeLoadedExtension<EchoWasmBridgeWasmtimeProxy>?,
    ): List<AutoCloseable> {
        val contextCallers = currentCoroutineContext()[CrossExtensionCallStack]?.stack.orEmpty()
        val targetIds = lock.withLock {
            val ids = linkedSetOf(extensionId)
            ids.addAll(contextCallers)
            val queue = ArrayDeque(ids)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                val upstream = activeCrossExtensionCallers[current].orEmpty()
                for (callerId in upstream) {
                    if (ids.add(callerId)) queue.addLast(callerId)
                }
            }
            ids
        }
        val handles = mutableListOf<AutoCloseable>()
        var pausedCurrent = false
        val snapshot = extensions
        for (id in targetIds) {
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
        crossExtStreams: CrossExtensionStreamRegistry,
        req: EchoHostCallbackRequest.ExtInvoke,
    ): ByteArray {
        EchoPermissionEnforcer.checkCrossExtension(
            extensionId = entry.id,
            permissions = effective.permissions,
            targetId = req.extensionId,
            deniedIds = effective.deniedExtensionIds,
        )
        val target = lock.withLock { extensions[req.extensionId] }
            ?: throw EchoError.Custom("extension-not-found", "Target Wasm extension '${req.extensionId}' is not active")
                .asException()
        val isTrackStream = try {
            decodeWire<EchoWireRequest>(req.request) is EchoWireRequest.TrackStream
        } catch (_: Throwable) {
            false
        }
        lock.withLock {
            activeCrossExtensionCallers.getOrPut(target.info.id) { mutableListOf() }.add(entry.id)
        }
        val envelopeBytes = try {
            EchoCrossExtensionGuard.withCrossExtensionHop(entry.id, target.info.id) {
                target.invokeRaw(req.request)
            }
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    val callers = activeCrossExtensionCallers[target.info.id]
                    callers?.remove(entry.id)
                    if (callers != null && callers.isEmpty()) {
                        activeCrossExtensionCallers.remove(target.info.id)
                    }
                }
            }
        }
        if (isTrackStream) {
            grantReturnedRawStreams(crossExtStreams, target.instanceId, envelopeBytes)
        }
        return envelopeBytes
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
    ): List<RemoteExtensionInfo> {
        val extPerm = effective.permissions.extensions
        if (!extPerm.enabled) return emptyList()
        val allowIds = extPerm.ids
        val deniedIds = effective.deniedExtensionIds
        return lock.withLock {
            extensions.values
                .asSequence()
                .filter { it.info.id != caller.id }
                .filter { it.info.id !in deniedIds }
                .filter { allowIds.isEmpty() || it.info.id in allowIds }
                .map {
                    RemoteExtensionInfo(
                        id = it.info.id,
                        packageId = it.info.packageId,
                        name = it.info.name,
                        version = it.info.version,
                        capabilities = it.capabilities,
                    )
                }
                .toList()
        }
    }

    private fun createHttpHandler(
        entry: EchoExtensionEntry,
        extensionScopeKey: String,
        packageScopeKey: String,
        permissionsProvider: () -> EchoEffectivePermissions,
    ): WasmtimeHttpHandler = WasmtimeHttpHandler { request ->
        val client = requireNotNull(httpClient)
        try {
            executeHttpWithRedirects(
                client = client,
                entry = entry,
                extensionScopeKey = extensionScopeKey,
                packageScopeKey = packageScopeKey,
                permissionsProvider = permissionsProvider,
                request = request,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            config.logger?.log(
                WasmtimeExtensionLogEvent(
                    extensionId = entry.id,
                    level = WasmtimeExtensionLogEvent.Level.Warning,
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
        extensionScopeKey: String,
        packageScopeKey: String,
        permissionsProvider: () -> EchoEffectivePermissions,
        request: WasmtimeHttpRequest,
    ): WasmtimeHttpResponse {
        val credentialNames = request.headers
            .filter { it.name.equals(ECHO_CREDENTIAL_HEADER, ignoreCase = true) }
            .map { it.value.trim() }
            .filter { it.isNotEmpty() }
        var baseHeaders = request.headers
            .filterNot { it.name.equals(ECHO_CREDENTIAL_HEADER, ignoreCase = true) }
            .map { it.name to it.value }
        var currentUrl = request.url
        var currentMethod = request.method
        var currentBody = request.body
        val maxResponseBytes = config.limits.maxHostCallBytes.toLong().coerceAtLeast(1L)

        for (hop in 0..MAX_HTTP_REDIRECTS) {
            if (config.enforceHttpPermissions) {
                EchoPermissionEnforcer.checkHttpUrl(entry.id, permissionsProvider(), currentUrl)
            }
            val boundHeaders = resolveCredentialsForHop(
                hop = hop,
                extensionId = entry.id,
                extensionScopeKey = extensionScopeKey,
                packageScopeKey = packageScopeKey,
                permissionsProvider = permissionsProvider,
                credentialNames = credentialNames,
                url = currentUrl,
            )
            val response = executeForwardedHttpRequest(
                client = client,
                url = currentUrl,
                method = currentMethod,
                headers = baseHeaders + boundHeaders,
                body = currentBody,
            )
            val statusCode = response.status.value
            val location = response.headers[HttpHeaders.Location]
            if (statusCode in HTTP_REDIRECT_CODES && location != null) {
                try {
                    response.bodyAsChannel().cancel()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
                if (hop == MAX_HTTP_REDIRECTS) {
                    throw EchoError.Network(
                        statusCode = statusCode,
                        message = "Too many HTTP redirects (exceeded $MAX_HTTP_REDIRECTS)",
                    ).asException()
                }
                val nextUrl = resolveHttpRelativeUrl(currentUrl, location)
                    ?: throw EchoError.Unauthorized.asException(
                        "Extension '${entry.id}' received invalid redirect Location '$location'",
                    )
                if (!sameOriginForCredentials(currentUrl, nextUrl)) {
                    baseHeaders = stripCrossOriginHeaders(baseHeaders)
                }
                val redirect = nextRedirectRequest(statusCode, currentMethod, currentBody)
                if (redirect.third) {
                    baseHeaders = baseHeaders.filterNot { [name, _] ->
                        name.equals(HttpHeaders.ContentType, ignoreCase = true)
                    }
                }
                currentUrl = nextUrl
                currentMethod = redirect.first
                currentBody = redirect.second
                continue
            }
            val bodyBytes = response.readBoundedBodyBytes(maxResponseBytes)
            return WasmtimeHttpResponse(
                statusCode = statusCode,
                headers = response.headers.entries().flatMap { [name, values] ->
                    values.map { value -> WasmtimeHttpHeader(name, value) }
                },
                body = bodyBytes,
            )
        }
        throw EchoError.Network(message = "Too many HTTP redirects").asException()
    }

    private suspend fun resolveCredentialsForHop(
        hop: Int,
        extensionId: String,
        extensionScopeKey: String,
        packageScopeKey: String,
        permissionsProvider: () -> EchoEffectivePermissions,
        credentialNames: List<String>,
        url: String,
    ): List<Pair<String, String>> {
        if (credentialNames.isEmpty()) return emptyList()
        val resolved = mutableListOf<Pair<String, String>>()
        for (name in credentialNames) {
            val headers = if (hop == 0) {
                resolveExtensionCredentialHeaders(
                    extensionId = extensionId,
                    extensionScopeKey = extensionScopeKey,
                    packageScopeKey = packageScopeKey,
                    permissionsProvider = permissionsProvider,
                    vault = config.credentialVault,
                    name = name,
                    url = url,
                )
            } else {
                resolveExtensionCredentialHeadersOrNull(
                    extensionScopeKey = extensionScopeKey,
                    packageScopeKey = packageScopeKey,
                    permissionsProvider = permissionsProvider,
                    vault = config.credentialVault,
                    name = name,
                    url = url,
                ).orEmpty()
            }
            headers.forEach { resolved += it.name to it.value }
        }
        return resolved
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
        if (ownsHttpClient) {
            try {
                httpClient?.close()
            } catch (_: Throwable) {
            }
        }
    }
}

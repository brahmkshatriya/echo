@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.protocol

import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray

public val EchoCbor: Cbor = Cbor {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

/**
 * Typed host-to-guest RPC requests sent over [EchoWasmBridge.invoke].
 *
 * Polymorphic CBOR encodes the request discriminator by type name, so operations can be added,
 * reordered, or extended with defaulted fields without manual numeric IDs.
 */
@Serializable
public sealed interface EchoWireRequest {
    // Lifecycle
    @Serializable
    public data object OnStart : EchoWireRequest

    @Serializable
    public data object OnStop : EchoWireRequest

    @Serializable
    public data object OnSelected : EchoWireRequest

    @Serializable
    public data class SettingChanged(
        public val key: String,
        public val encodedValue: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class InvokeSettingAction(
        public val key: String,
    ) : EchoWireRequest

    @Serializable
    public data class NetworkStateChanged(
        public val state: NetworkState,
    ) : EchoWireRequest

    // Feeds & Search
    @Serializable
    public data object HomeTabs : EchoWireRequest

    @Serializable
    public data class HomePage(
        public val tab: Tab? = null,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data object LibraryTabs : EchoWireRequest

    @Serializable
    public data class LibraryPage(
        public val tab: Tab? = null,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class QuickSearch(
        public val query: String,
    ) : EchoWireRequest

    @Serializable
    public data class DeleteQuickSearch(
        public val item: QuickSearchItem,
    ) : EchoWireRequest

    @Serializable
    public data class SearchTabs(
        public val query: String,
    ) : EchoWireRequest

    @Serializable
    public data class SearchResults(
        public val query: String,
        public val tab: Tab? = null,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class LoadFeed(
        public val ref: FeedRef,
        public val tab: Tab? = null,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class LoadFeedTabs(
        public val ref: FeedRef,
    ) : EchoWireRequest

    // Tracks
    @Serializable
    public data class TrackLoad(
        public val track: Track,
    ) : EchoWireRequest

    @Serializable
    public data class TrackStream(
        public val track: Track,
        public val streamable: Streamable,
    ) : EchoWireRequest

    @Serializable
    public data class TrackChapters(
        public val track: Track,
    ) : EchoWireRequest

    @Serializable
    public data class TrackFeed(
        public val track: Track,
        public val tab: Tab? = null,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class TrackFeedTabs(
        public val track: Track,
    ) : EchoWireRequest

    // Albums
    @Serializable
    public data class AlbumLoad(
        public val album: Album,
    ) : EchoWireRequest

    @Serializable
    public data class AlbumTracks(
        public val album: Album,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class AlbumFeed(
        public val album: Album,
        public val tab: Tab? = null,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class AlbumFeedTabs(
        public val album: Album,
    ) : EchoWireRequest

    // Artists
    @Serializable
    public data class ArtistLoad(
        public val artist: Artist,
    ) : EchoWireRequest

    @Serializable
    public data class ArtistFeed(
        public val artist: Artist,
        public val tab: Tab? = null,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class ArtistFeedTabs(
        public val artist: Artist,
    ) : EchoWireRequest

    // Playlists
    @Serializable
    public data class PlaylistLoad(
        public val playlist: Playlist,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistTracks(
        public val playlist: Playlist,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistFeed(
        public val playlist: Playlist,
        public val tab: Tab? = null,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistFeedTabs(
        public val playlist: Playlist,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistEditable(
        public val track: Track? = null,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistCreate(
        public val title: String,
        public val description: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistDelete(
        public val playlist: Playlist,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistEditMetadata(
        public val playlist: Playlist,
        public val title: String,
        public val description: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistAddTracks(
        public val playlist: Playlist,
        public val existing: List<Track>,
        public val index: Int,
        public val newTracks: List<Track>,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistRemoveTracks(
        public val playlist: Playlist,
        public val existing: List<Track>,
        public val indices: List<Int>,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistMoveTrack(
        public val playlist: Playlist,
        public val existing: List<Track>,
        public val fromIndex: Int,
        public val toIndex: Int,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistEditCover(
        public val playlist: Playlist,
        public val bytes: ByteArray,
        public val mimeType: String,
    ) : EchoWireRequest {
        override fun equals(other: Any?): Boolean =
            this === other || (
                other is PlaylistEditCover &&
                    playlist == other.playlist &&
                    bytes.contentEquals(other.bytes) &&
                    mimeType == other.mimeType
                )

        override fun hashCode(): Int {
            var result = playlist.hashCode()
            result = 31 * result + bytes.contentHashCode()
            result = 31 * result + mimeType.hashCode()
            return result
        }
    }

    @Serializable
    public data class PlaylistEditPrivacy(
        public val playlist: Playlist,
        public val isPrivate: Boolean,
    ) : EchoWireRequest

    @Serializable
    public data class PlaylistChanged(
        public val playlist: Playlist,
    ) : EchoWireRequest

    // Radio
    @Serializable
    public data class RadioFrom(
        public val item: Actionable,
        public val context: Actionable? = null,
    ) : EchoWireRequest

    @Serializable
    public data class RadioTracks(
        public val radio: Radio,
        public val cursor: String? = null,
    ) : EchoWireRequest

    // Actions
    @Serializable
    public data class ActionIsLiked(
        public val item: Actionable,
    ) : EchoWireRequest

    @Serializable
    public data class ActionSetLiked(
        public val item: Actionable,
        public val liked: Boolean,
    ) : EchoWireRequest

    @Serializable
    public data class ActionIsSaved(
        public val item: Actionable,
    ) : EchoWireRequest

    @Serializable
    public data class ActionSetSaved(
        public val item: Actionable,
        public val saved: Boolean,
    ) : EchoWireRequest

    @Serializable
    public data class ActionIsFollowing(
        public val item: Actionable,
    ) : EchoWireRequest

    @Serializable
    public data class ActionFollowCount(
        public val item: Actionable,
    ) : EchoWireRequest

    @Serializable
    public data class ActionSetFollowing(
        public val item: Actionable,
        public val following: Boolean,
    ) : EchoWireRequest

    @Serializable
    public data class ActionIsHidden(
        public val item: Actionable,
    ) : EchoWireRequest

    @Serializable
    public data class ActionSetHidden(
        public val item: Actionable,
        public val hidden: Boolean,
    ) : EchoWireRequest

    @Serializable
    public data class ActionShare(
        public val item: Actionable,
    ) : EchoWireRequest

    @Serializable
    public data class ResolveLink(
        public val url: String,
    ) : EchoWireRequest

    @Serializable
    public data class ActionCustom(
        public val id: String,
        public val context: ActionContext,
    ) : EchoWireRequest

    // Auth
    @Serializable
    public data class AuthAccountChanged(
        public val account: Account? = null,
    ) : EchoWireRequest

    @Serializable
    public data class AuthWebComplete(
        public val id: String,
        public val result: WebViewResult,
    ) : EchoWireRequest

    @Serializable
    public data class AuthFormSubmit(
        public val id: String,
        public val values: Map<String, String>,
    ) : EchoWireRequest

    @Serializable
    public data class AuthOAuthCallback(
        public val id: String,
        public val callbackUrl: String,
        public val code: String? = null,
    ) : EchoWireRequest

    // Lyrics
    @Serializable
    public data class LyricsForTrack(
        public val track: Track,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class LyricsSearch(
        public val query: String,
        public val cursor: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class LyricsLoad(
        public val lyrics: Lyrics,
    ) : EchoWireRequest

    // Tracker
    @Serializable
    public data class TrackerTrackChanged(
        public val details: TrackPlaybackDetails? = null,
    ) : EchoWireRequest

    @Serializable
    public data class TrackerPlayingChanged(
        public val details: TrackPlaybackDetails? = null,
        public val isPlaying: Boolean,
    ) : EchoWireRequest

    @Serializable
    public data class TrackerSeeked(
        public val details: TrackPlaybackDetails,
    ) : EchoWireRequest

    @Serializable
    public data class TrackerProgress(
        public val details: TrackPlaybackDetails,
    ) : EchoWireRequest

    @Serializable
    public data class TrackerMarkThreshold(
        public val details: TrackPlaybackDetails,
    ) : EchoWireRequest

    @Serializable
    public data class TrackerMark(
        public val details: TrackPlaybackDetails,
    ) : EchoWireRequest

    // Streams
    @Serializable
    public data class RawStreamRelease(
        public val handle: Long,
    ) : EchoWireRequest
}

/**
 * Typed guest-to-host callback requests sent through the multiplexed Wasmtime host resource callback.
 */
@Serializable
public sealed interface EchoHostCallbackRequest {
    @Serializable
    public data class SettingWrite(
        public val key: String,
        public val encodedValue: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class CredentialGet(
        public val key: String,
        public val shared: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class CredentialPut(
        public val key: String,
        public val value: String,
        public val shared: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class CredentialRemove(
        public val key: String,
        public val shared: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class CredentialBindHttp(
        public val name: String,
        public val headerName: String,
        public val headerValue: String,
        public val allowedHosts: List<String>,
        public val shared: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class StorageRead(
        public val area: EchoStorage.StorageArea,
        public val path: String,
        public val shared: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class StorageWrite(
        public val area: EchoStorage.StorageArea,
        public val path: String,
        public val bytes: ByteArray,
        public val shared: Boolean = false,
    ) : EchoHostCallbackRequest {
        override fun equals(other: Any?): Boolean =
            this === other || (
                other is StorageWrite &&
                    area == other.area &&
                    path == other.path &&
                    shared == other.shared &&
                    bytes.contentEquals(other.bytes)
                )

        override fun hashCode(): Int {
            var result = area.hashCode()
            result = 31 * result + path.hashCode()
            result = 31 * result + bytes.contentHashCode()
            result = 31 * result + shared.hashCode()
            return result
        }
    }

    @Serializable
    public data class StorageDelete(
        public val area: EchoStorage.StorageArea,
        public val path: String,
        public val shared: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class StorageList(
        public val area: EchoStorage.StorageArea,
        public val dir: String = "",
        public val shared: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class MessageShow(
        public val text: String,
        public val actionLabel: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class WebViewRun(
        public val task: WebViewTask,
    ) : EchoHostCallbackRequest

    @Serializable
    public data object ExtList : EchoHostCallbackRequest

    @Serializable
    public data class ExtListWith(
        public val capability: Capability,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class ExtGet(
        public val extensionId: String,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class ExtInvoke(
        public val extensionId: String,
        public val request: ByteArray,
    ) : EchoHostCallbackRequest {
        override fun equals(other: Any?): Boolean =
            this === other || (other is ExtInvoke && extensionId == other.extensionId && request.contentEquals(other.request))

        override fun hashCode(): Int {
            var result = extensionId.hashCode()
            result = 31 * result + request.contentHashCode()
            return result
        }
    }

    @Serializable
    public data class ExtRawStreamOpen(
        public val extensionId: String,
        public val streamHandle: Long,
        public val offset: Long,
        public val length: Long? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class ExtRawStreamRead(
        public val extensionId: String,
        public val streamHandle: Long,
        public val readerId: Long,
        public val maxBytes: Int,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class ExtRawStreamClose(
        public val extensionId: String,
        public val streamHandle: Long,
        public val readerId: Long,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class PushEvent(
        public val event: ExtensionEvent,
    ) : EchoHostCallbackRequest
}

/** Stream open requests accepted by [EchoWasmBridge.streamOpen]. */
@Serializable
public sealed interface EchoStreamRequest {
    /** Pull stream over a registered [dev.brahmkshatriya.echo.models.SeekableByteStream] handle. */
    @Serializable
    public data class RawMedia(
        public val rawHandle: Long,
        public val offset: Long,
        public val length: Long? = null,
    ) : EchoStreamRequest

    /** Pull stream over an extension's `eventStream { ... }` [dev.brahmkshatriya.echo.models.ExtensionEventReader]. */
    @Serializable
    public data object Events : EchoStreamRequest
}

/** Close reason codes passed to [EchoWasmBridge.streamClose]. */
public object EchoStreamCloseReason {
    public const val NORMAL: Int = 0
    public const val CANCELLED: Int = 1
    public const val ERROR: Int = 2
}

@Serializable
public data class WireHandshakeRequest(
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    public val protocolVersion: Int = ECHO_BRIDGE_PROTOCOL_VERSION,
    public val info: ExtensionInfo,
    public val hostCallbackHandle: Long? = null,
    public val initialSettings: Map<String, String> = emptyMap(),
    public val initialNetworkState: NetworkState = NetworkState.Unmetered,
    public val storageEnabled: Boolean = false,
    public val sharedStorageEnabled: Boolean = false,
    public val sharedCredentialsEnabled: Boolean = false,
)

@Serializable
public data class WireHandshakeResponse(
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    public val protocolVersion: Int = ECHO_BRIDGE_PROTOCOL_VERSION,
    public val registeredIds: Set<String> = emptySet(),
    public val activeExtensionId: String? = null,
    public val capabilities: Set<Capability> = emptySet(),
    public val settingsSchema: List<SettingSchemaItem> = emptyList(),
    public val authMethods: List<AuthMethodSpec> = emptyList(),
    public val customActions: List<CustomActionSpec> = emptyList(),
    public val trackerScope: TrackerScope? = null,
    public val trackerProgressIntervalMs: Long? = null,
    public val error: EchoError? = null,
)

@Serializable
public data class WireEnvelope(
    public val ok: Boolean,
    public val data: ByteArray = ByteArray(0),
    public val error: EchoError? = null,
    public val errorMessage: String? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is WireEnvelope &&
                ok == other.ok &&
                data.contentEquals(other.data) &&
                error == other.error &&
                errorMessage == other.errorMessage
            )

    override fun hashCode(): Int {
        var result = ok.hashCode()
        result = 31 * result + data.contentHashCode()
        result = 31 * result + error.hashCode()
        result = 31 * result + errorMessage.hashCode()
        return result
    }
}

@Serializable
public data class WireFeedPage<T : Any>(
    public val items: List<T>,
    public val nextCursor: String? = null,
    public val tabs: List<Tab>? = null,
    public val buttons: FeedButtons? = null,
    public val background: ImageSource? = null,
)

public fun <T : Any> FeedPage<T>.toWire(): WireFeedPage<T> = WireFeedPage(
    items = items,
    nextCursor = nextCursor,
    tabs = tabs,
    buttons = buttons,
    background = background,
)

public fun <T : Any> WireFeedPage<T>.toModel(): FeedPage<T> = FeedPage(
    items = items,
    nextCursor = nextCursor,
    tabs = tabs,
    buttons = buttons,
    background = background,
)

@Serializable
public sealed interface WireStreamMedia {
    @Serializable
    public data class Http(
        public val media: StreamMedia.Http,
    ) : WireStreamMedia

    @Serializable
    public data class LocalFile(
        public val media: StreamMedia.LocalFile,
    ) : WireStreamMedia

    @Serializable
    public data class Raw(
        public val handle: Long,
        public val contentLength: Long? = null,
        public val seekable: Boolean = false,
        public val mimeType: String,
        public val isVideo: Boolean = false,
        public val isLive: Boolean = false,
        public val replayGain: ReplayGain? = null,
    ) : WireStreamMedia

    @Serializable
    public data class Merged(
        public val audio: WireStreamMedia,
        public val video: WireStreamMedia,
    ) : WireStreamMedia

    @Serializable
    public data class Subtitle(
        public val media: StreamMedia.Subtitle,
    ) : WireStreamMedia

    @Serializable
    public data class BackgroundVideo(
        public val media: StreamMedia.BackgroundVideo,
    ) : WireStreamMedia
}

@Serializable
public data class WireStreamOpenResponse(
    public val streamId: Long,
    public val contentLength: Long? = null,
    public val seekable: Boolean = false,
)

@Serializable
public data class WireEditablePlaylistEntry(
    public val playlist: Playlist,
    public val containsTrack: Boolean,
)

public inline fun <reified T> encodeWire(value: T): ByteArray = EchoCbor.encodeToByteArray(value)

public inline fun <reified T> decodeWire(bytes: ByteArray): T = EchoCbor.decodeFromByteArray(bytes)

public fun encodeWireRequest(request: EchoWireRequest): ByteArray =
    EchoCbor.encodeToByteArray<EchoWireRequest>(request)

public fun encodeHostCallbackRequest(request: EchoHostCallbackRequest): ByteArray =
    EchoCbor.encodeToByteArray<EchoHostCallbackRequest>(request)

public fun encodeStreamRequest(request: EchoStreamRequest): ByteArray =
    EchoCbor.encodeToByteArray<EchoStreamRequest>(request)

@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.protocol

import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CliChoiceOption
import dev.brahmkshatriya.echo.models.CliCommandInput
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.DbFilter
import dev.brahmkshatriya.echo.models.DbMutation
import dev.brahmkshatriya.echo.models.DbQuery
import dev.brahmkshatriya.echo.models.DbSchema
import dev.brahmkshatriya.echo.models.DbValue
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoFileRoot
import dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig
import dev.brahmkshatriya.echo.models.EchoPlayerEngineDescriptor
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.PlayerBackground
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
    alwaysUseByteString = true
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
    public data class LoadImage(
        public val id: String,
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
        public val secrets: Map<String, String> = emptyMap(),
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

    // Backgrounds
    @Serializable
    public data class BackgroundsForTrack(
        public val track: Track,
        public val extensionId: String,
    ) : EchoWireRequest

    @Serializable
    public data class BackgroundLoad(
        public val background: PlayerBackground,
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

    // Declarative UI
    @Serializable
    public data class LoadUiSurface(
        public val surfaceId: String,
        public val payload: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class InvokeUiAction(
        public val surfaceId: String,
        public val actionId: String,
        public val payload: String? = null,
        public val values: Map<String, String> = emptyMap(),
    ) : EchoWireRequest

    // Player Engine
    @Serializable
    public data class PlayerCreateDeck(
        public val config: EchoPlayerDeckConfig,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerLoad(
        public val deckId: String,
        public val source: EchoPlayerSource,
        public val playWhenReady: Boolean = false,
        public val uriOverride: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerPlay(
        public val deckId: String,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerPause(
        public val deckId: String,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerStop(
        public val deckId: String,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerSeekTo(
        public val deckId: String,
        public val positionMs: Long,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerSetVolume(
        public val deckId: String,
        public val volume: Double,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerSetMuted(
        public val deckId: String,
        public val muted: Boolean,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerSetSpeed(
        public val deckId: String,
        public val speed: Double,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerSetAudioOutput(
        public val deckId: String,
        public val deviceId: String? = null,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerPollState(
        public val deckId: String,
    ) : EchoWireRequest

    @Serializable
    public data class PlayerCloseDeck(
        public val deckId: String,
    ) : EchoWireRequest

    // Extension CLI
    @Serializable
    public data class CliInvoke(
        public val input: CliCommandInput,
    ) : EchoWireRequest
}

/**
 * Typed guest-to-host callback requests sent through the multiplexed NanoWasm host resource callback.
 */
@Serializable
public sealed interface EchoHostCallbackRequest {
    @Serializable
    public data class SettingWrite(
        public val key: String,
        public val encodedValue: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data object AccountCurrent : EchoHostCallbackRequest

    @Serializable
    public data object AccountList : EchoHostCallbackRequest

    @Serializable
    public data class AccountSecretGet(
        public val key: String,
        public val accountId: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class AccountSecretsGet(
        public val accountId: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class AccountSecretPut(
        public val key: String,
        public val value: String,
        public val accountId: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class AccountSecretsPut(
        public val secrets: Map<String, String>,
        public val accountId: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class AccountSecretRemove(
        public val key: String,
        public val accountId: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class AccountUpsert(
        public val account: Account,
        public val secrets: Map<String, String>? = null,
        public val replaceSecrets: Boolean = false,
        public val select: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class AccountSelect(
        public val accountId: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class AccountSignOut(
        public val accountId: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class AccountRequestReauth(
        public val message: String? = null,
        public val accountId: String? = null,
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
    public data class DbOpen(
        public val name: String,
        public val schema: DbSchema,
        public val area: EchoStorage.StorageArea = EchoStorage.StorageArea.Persistent,
        public val shared: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class DbGet(
        public val handle: Long,
        public val table: String,
        public val key: DbValue,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class DbGetByKeys(
        public val handle: Long,
        public val table: String,
        public val keys: List<DbValue>,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class DbQueryReq(
        public val handle: Long,
        public val query: DbQuery,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class DbQueryPage(
        public val handle: Long,
        public val query: DbQuery,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class DbCount(
        public val handle: Long,
        public val table: String,
        public val filter: DbFilter? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class DbWrite(
        public val handle: Long,
        public val mutations: List<DbMutation>,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class DbClose(
        public val handle: Long,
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

    @Serializable
    public data class DriverCall(
        public val method: String,
        public val payload: ByteArray = ByteArray(0),
    ) : EchoHostCallbackRequest {
        override fun equals(other: Any?): Boolean =
            this === other || (
                other is DriverCall &&
                    method == other.method &&
                    payload.contentEquals(other.payload)
                )

        override fun hashCode(): Int {
            var result = method.hashCode()
            result = 31 * result + payload.contentHashCode()
            return result
        }
    }

    @Serializable
    public data object DriverClose : EchoHostCallbackRequest

    @Serializable
    public data object FilesCapabilities : EchoHostCallbackRequest

    @Serializable
    public data class FilesPickFolder(
        public val title: String? = null,
        public val initialPath: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data object FilesSuggestedMusicFolders : EchoHostCallbackRequest

    @Serializable
    public data class FilesAddFolderPath(
        public val path: String,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesHasReadAccess(
        public val root: EchoFileRoot,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesReleaseRoot(
        public val root: EchoFileRoot,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesStartScan(
        public val root: EchoFileRoot,
        public val audioExtensions: Set<String>,
        public val coverFileNames: Set<String> = emptySet(),
        public val lyricExtensions: Set<String> = emptySet(),
        public val ignoreNomedia: Boolean = true,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesPollScanChunk(
        public val sessionId: String,
        public val maxEntries: Int = 200,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesFinishScan(
        public val sessionId: String,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesReadHeaderAndTail(
        public val rootId: String,
        public val relativePath: String,
        public val playUri: String,
        public val headBytes: Int = 65_536,
        public val tailBytes: Int = 16_384,
        public val parseOggGranule: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesReadRange(
        public val rootId: String,
        public val relativePath: String,
        public val playUri: String,
        public val offset: Long,
        public val length: Int,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesReadTextFile(
        public val rootId: String,
        public val relativePath: String,
        public val playUri: String,
        public val maxBytes: Int = 1024 * 1024,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesExtractToCache(
        public val rootId: String,
        public val relativePath: String,
        public val playUri: String,
        public val offset: Long,
        public val length: Int,
        public val cacheSubdir: String = "covers",
        public val mimeTypeHint: String? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesResolveCachedImage(
        public val cacheSubdir: String,
        public val key: String,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesResolveFolderCoverSource(
        public val rootId: String,
        public val playUri: String,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class FilesSetWatchedRoots(
        public val roots: List<EchoFileRoot>,
    ) : EchoHostCallbackRequest

    @Serializable
    public data object FilesPollWatchChanges : EchoHostCallbackRequest

    @Serializable
    public data class CliPrint(
        public val text: String,
        public val isError: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class CliPrompt(
        public val label: String,
        public val defaultValue: String? = null,
        public val secret: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class CliConfirm(
        public val message: String,
        public val defaultValue: Boolean = false,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class CliChoose(
        public val title: String,
        public val options: List<CliChoiceOption>,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class HttpUploadOpen(
        public val contentLength: Long? = null,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class HttpUploadChunk(
        public val handle: Long,
        public val chunk: ByteArray,
    ) : EchoHostCallbackRequest {
        override fun equals(other: Any?): Boolean =
            this === other || (other is HttpUploadChunk && handle == other.handle && chunk.contentEquals(other.chunk))

        override fun hashCode(): Int {
            var result = handle.hashCode()
            result = 31 * result + chunk.contentHashCode()
            return result
        }
    }

    @Serializable
    public data class HttpUploadAbort(
        public val handle: Long,
    ) : EchoHostCallbackRequest

    @Serializable
    public data class ImageReencode(
        public val bytes: ByteArray,
        public val options: ImageEncodeOptions = ImageEncodeOptions(),
    ) : EchoHostCallbackRequest {
        override fun equals(other: Any?): Boolean =
            this === other || (
                other is ImageReencode &&
                    bytes.contentEquals(other.bytes) &&
                    options == other.options
                )

        override fun hashCode(): Int {
            var result = bytes.contentHashCode()
            result = 31 * result + options.hashCode()
            return result
        }
    }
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

    /** Pull stream over an extension's `backgroundEvents { ... }` [dev.brahmkshatriya.echo.models.ExtensionEventReader]. */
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
    public val nativeDriverAvailable: Boolean = false,
    public val nativeDriverPlatform: String? = null,
    public val filesAvailable: Boolean = false,
    public val workerIndex: Int = 0,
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
    public val backgroundScope: BackgroundScope? = null,
    public val playerEngine: EchoPlayerEngineDescriptor? = null,
    public val cliCommands: List<CliCommandSpec> = emptyList(),
    public val hasSettingChangeListeners: Boolean = false,
    public val maxWorkers: Int = 1,
    public val error: EchoError? = null,
    public val errorMessage: String? = null,
    public val errorType: String? = null,
    public val errorStackTrace: String? = null,
)

@Serializable
public data class WireEnvelope(
    public val ok: Boolean,
    public val data: ByteArray = ByteArray(0),
    public val error: EchoError? = null,
    public val errorMessage: String? = null,
    public val errorType: String? = null,
    public val errorStackTrace: String? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is WireEnvelope &&
                ok == other.ok &&
                data.contentEquals(other.data) &&
                error == other.error &&
                errorMessage == other.errorMessage &&
                errorType == other.errorType &&
                errorStackTrace == other.errorStackTrace
            )

    override fun hashCode(): Int {
        var result = ok.hashCode()
        result = 31 * result + data.contentHashCode()
        result = 31 * result + error.hashCode()
        result = 31 * result + errorMessage.hashCode()
        result = 31 * result + errorType.hashCode()
        result = 31 * result + errorStackTrace.hashCode()
        return result
    }
}

@Serializable
public data class WireFeedPage<T : Any>(
    public val items: List<T>,
    public val nextCursor: String? = null,
    public val tabs: List<Tab>? = null,
    public val buttons: FeedButtons? = null,
)

public fun <T : Any> FeedPage<T>.toWire(): WireFeedPage<T> = WireFeedPage(
    items = items,
    nextCursor = nextCursor,
    tabs = tabs,
    buttons = buttons,
)

public fun <T : Any> WireFeedPage<T>.toModel(): FeedPage<T> = FeedPage(
    items = items,
    nextCursor = nextCursor,
    tabs = tabs,
    buttons = buttons,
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

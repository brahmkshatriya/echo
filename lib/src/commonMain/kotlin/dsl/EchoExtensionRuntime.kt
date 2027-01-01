package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.CliCommandInput
import dev.brahmkshatriya.echo.models.CliCommandResult
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig
import dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerEngineDescriptor
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiSurface
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.asException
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
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.models.WebViewResult
import kotlinx.coroutines.flow.Flow

/**
 * Shared runtime dispatch contract implemented by both in-process [EchoRuntimeInstance] and
 * sandboxed Wasm `LoadedWasmEchoExtension` instances.
 */
public interface EchoExtensionRuntime {
    public val info: ExtensionInfo
    public val capabilities: Set<Capability>
    public val settingsSchema: List<SettingSchemaItem>
    public val authMethods: List<AuthMethodSpec>
    public val customActions: List<CustomActionSpec>
    public val trackerScope: TrackerScope?
    public val trackerProgressIntervalMs: Long?
    public val backgroundScope: BackgroundScope?
        get() = null
    public val playerEngineDescriptor: EchoPlayerEngineDescriptor?
        get() = null
    public val cliCommands: List<CliCommandSpec>
        get() = emptyList()
    public val hasSettingChangeListeners: Boolean
        get() = false
    public val maxWorkers: Int
        get() = 1

    public suspend fun start()
    public suspend fun stop()
    public suspend fun selected()

    public suspend fun updateSetting(key: String, encodedValue: String?)
    public suspend fun invokeSettingAction(key: String)
    public suspend fun setNetworkState(state: NetworkState)

    public suspend fun homeTabs(): List<Tab>
    public suspend fun homePage(tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    public suspend fun libraryTabs(): List<Tab>
    public suspend fun libraryPage(tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    public suspend fun quickSearch(query: String): List<QuickSearchItem>
    public suspend fun deleteQuickSearch(item: QuickSearchItem)
    public suspend fun searchTabs(query: String): List<Tab>
    public suspend fun searchResults(query: String, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    public suspend fun loadFeedTabs(ref: FeedRef): List<Tab>
    public suspend fun loadFeed(ref: FeedRef, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    public suspend fun loadTrack(track: Track): Track
    public suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia
    public suspend fun loadTrackChapters(track: Track): List<Chapter>
    public suspend fun loadTrackFeedTabs(track: Track): List<Tab>
    public suspend fun loadTrackFeed(track: Track, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    public suspend fun loadAlbum(album: Album): Album
    public suspend fun loadAlbumTracks(album: Album, cursor: String? = null): FeedPage<Track>
    public suspend fun loadAlbumFeedTabs(album: Album): List<Tab>
    public suspend fun loadAlbumFeed(album: Album, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    public suspend fun loadArtist(artist: Artist): Artist
    public suspend fun loadArtistFeedTabs(artist: Artist): List<Tab>
    public suspend fun loadArtistFeed(artist: Artist, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>

    public suspend fun loadPlaylist(playlist: Playlist): Playlist
    public suspend fun loadPlaylistTracks(playlist: Playlist, cursor: String? = null): FeedPage<Track>
    public suspend fun loadPlaylistFeedTabs(playlist: Playlist): List<Tab>
    public suspend fun loadPlaylistFeed(playlist: Playlist, tab: Tab? = null, cursor: String? = null): FeedPage<FeedItem>
    public suspend fun editablePlaylists(track: Track?): List<Pair<Playlist, Boolean>>
    public suspend fun createPlaylist(title: String, description: String? = null): Playlist
    public suspend fun deletePlaylist(playlist: Playlist)
    public suspend fun editPlaylistMetadata(playlist: Playlist, title: String, description: String? = null)
    public suspend fun addPlaylistTracks(playlist: Playlist, existing: List<Track>, index: Int, newTracks: List<Track>)
    public suspend fun removePlaylistTracks(playlist: Playlist, existing: List<Track>, indices: List<Int>)
    public suspend fun movePlaylistTrack(playlist: Playlist, existing: List<Track>, fromIndex: Int, toIndex: Int)
    public suspend fun editPlaylistCover(playlist: Playlist, bytes: ByteArray, mimeType: String)
    public suspend fun editPlaylistPrivacy(playlist: Playlist, isPrivate: Boolean)
    public suspend fun notifyPlaylistChanged(playlist: Playlist)

    public suspend fun radioFrom(item: Actionable, context: Actionable? = null): Radio
    public suspend fun loadRadioTracks(radio: Radio, cursor: String? = null): FeedPage<Track>

    public suspend fun isLiked(item: Actionable): Boolean
    public suspend fun setLiked(item: Actionable, liked: Boolean)
    public suspend fun isSaved(item: Actionable): Boolean
    public suspend fun setSaved(item: Actionable, saved: Boolean)
    public suspend fun isFollowing(item: Actionable): Boolean
    public suspend fun followCount(item: Actionable): Long?
    public suspend fun setFollowing(item: Actionable, following: Boolean)
    public suspend fun isHidden(item: Actionable): Boolean
    public suspend fun setHidden(item: Actionable, hidden: Boolean)
    public suspend fun shareUrl(item: Actionable): String
    public suspend fun resolveLink(url: String): DeepLinkTarget?
    public suspend fun loadImage(id: String): ImageSource? = null
    public suspend fun invokeCustomAction(id: String, context: ActionContext)

    public suspend fun notifyAccountChanged(account: Account?, secrets: Map<String, String> = emptyMap())
    public suspend fun completeWebLogin(id: String, result: WebViewResult): AuthResult
    public suspend fun submitFormLogin(id: String, values: Map<String, String>): AuthResult

    public suspend fun lyricsForTrack(track: Track, cursor: String? = null): FeedPage<Lyrics>
    public suspend fun searchLyrics(query: String, cursor: String? = null): FeedPage<Lyrics>
    public suspend fun loadLyrics(lyrics: Lyrics): Lyrics

    public suspend fun trackChanged(details: TrackPlaybackDetails?)
    public suspend fun playingChanged(details: TrackPlaybackDetails?, isPlaying: Boolean)
    public suspend fun seeked(details: TrackPlaybackDetails)
    public suspend fun trackerProgress(details: TrackPlaybackDetails)
    public suspend fun trackerMarkThresholdMs(details: TrackPlaybackDetails): Long
    public suspend fun trackerMark(details: TrackPlaybackDetails)

    public suspend fun backgroundsForTrack(track: Track, extensionId: String): List<PlayerBackground> = emptyList()
    public suspend fun loadBackground(background: PlayerBackground): PlayerBackground = background

    public fun openBackgroundEventsFlow(): Flow<ExtensionEvent>

    public suspend fun loadUiSurface(surfaceId: String, payload: String? = null): EchoUiSurface? = null

    public suspend fun invokeUiAction(
        surfaceId: String,
        actionId: String,
        payload: String? = null,
        values: Map<String, String> = emptyMap(),
    ): EchoUiActionResponse = EchoUiActionResponse(refresh = false)

    public suspend fun playerCreateDeck(config: EchoPlayerDeckConfig): EchoPlayerDeckCreated =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerLoad(
        deckId: String,
        source: EchoPlayerSource,
        playWhenReady: Boolean = false,
        uriOverride: String? = null,
    ): Unit = throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerPlay(deckId: String): Unit =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerPause(deckId: String): Unit =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerStop(deckId: String): Unit =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerSeekTo(deckId: String, positionMs: Long): Unit =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerSetVolume(deckId: String, volume: Double): Unit =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerSetMuted(deckId: String, muted: Boolean): Unit =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerSetSpeed(deckId: String, speed: Double): Unit =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerSetAudioOutput(deckId: String, deviceId: String?): Unit =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerPollState(deckId: String): EchoPlayerDeckPollResult =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun playerCloseDeck(deckId: String): Unit =
        throw EchoError.NotSupported.asException("Extension does not provide a player engine")

    public suspend fun invokeCliCommand(input: CliCommandInput): CliCommandResult =
        throw EchoError.NotSupported.asException("Extension does not provide CLI commands")
}

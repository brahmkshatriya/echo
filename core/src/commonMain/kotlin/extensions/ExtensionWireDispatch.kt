package dev.brahmkshatriya.echo.app.extensions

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
import dev.brahmkshatriya.echo.models.EchoException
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
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.RawStreamRegistrar
import dev.brahmkshatriya.echo.protocol.WireEditablePlaylistEntry
import dev.brahmkshatriya.echo.protocol.WireEnvelope
import dev.brahmkshatriya.echo.protocol.WireFeedPage
import dev.brahmkshatriya.echo.protocol.WireRawStreamFactory
import dev.brahmkshatriya.echo.protocol.WireStreamMedia
import dev.brahmkshatriya.echo.protocol.decodeEnvelope
import dev.brahmkshatriya.echo.protocol.decodeUnitEnvelope
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.echo.protocol.encodeWireRequest
import dev.brahmkshatriya.echo.protocol.toModel
import dev.brahmkshatriya.echo.protocol.toStreamMedia
import dev.brahmkshatriya.echo.protocol.toWire
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Executes a CBOR-encoded [EchoWireRequest] against any loaded [EchoExtensionHandle]
 * and returns a CBOR-encoded [WireEnvelope].
 */
suspend fun dispatchExtensionWireRequest(
    handle: EchoExtensionHandle,
    requestBytes: ByteArray,
): ByteArray = try {
    val req = decodeWire<EchoWireRequest>(requestBytes)
    val payload = dispatchHandleRequest(handle, req)
    encodeWire(WireEnvelope(ok = true, data = payload))
} catch (ce: CancellationException) {
    throw ce
} catch (ex: EchoException) {
    encodeWire(WireEnvelope(ok = false, error = ex.error, errorMessage = ex.message))
} catch (t: Throwable) {
    val message = t.message ?: t::class.simpleName ?: "Extension execution failed"
    encodeWire(
        WireEnvelope(
            ok = false,
            error = EchoError.Custom("core-extension-error", message),
            errorMessage = message,
        ),
    )
}

private val UnsupportedRawStreamRegistrar = RawStreamRegistrar {
    throw EchoError.NotSupported.asException("Raw byte streams are resolved inside headless core")
}

private val UnsupportedRawStreamFactory = WireRawStreamFactory {
    throw EchoError.NotSupported.asException("Raw byte streams are resolved inside headless core")
}

private suspend fun dispatchHandleRequest(
    handle: EchoExtensionHandle,
    req: EchoWireRequest,
): ByteArray = when (req) {
    EchoWireRequest.OnStart -> {
        handle.start()
        ByteArray(0)
    }
    EchoWireRequest.OnStop -> {
        handle.stop()
        ByteArray(0)
    }
    EchoWireRequest.OnSelected -> {
        handle.selected()
        ByteArray(0)
    }
    is EchoWireRequest.SettingChanged -> {
        handle.updateSetting(req.key, req.encodedValue)
        ByteArray(0)
    }
    is EchoWireRequest.InvokeSettingAction -> {
        handle.invokeSettingAction(req.key)
        ByteArray(0)
    }
    is EchoWireRequest.NetworkStateChanged -> {
        handle.updateNetworkState(req.state)
        ByteArray(0)
    }
    EchoWireRequest.HomeTabs -> encodeWire(handle.homeTabs())
    is EchoWireRequest.HomePage -> encodeWire(handle.homePage(req.tab, req.cursor).toWire())
    EchoWireRequest.LibraryTabs -> encodeWire(handle.libraryTabs())
    is EchoWireRequest.LibraryPage -> encodeWire(handle.libraryPage(req.tab, req.cursor).toWire())
    is EchoWireRequest.QuickSearch -> encodeWire(handle.quickSearch(req.query))
    is EchoWireRequest.DeleteQuickSearch -> {
        handle.deleteQuickSearch(req.item)
        ByteArray(0)
    }
    is EchoWireRequest.SearchTabs -> encodeWire(handle.searchTabs(req.query))
    is EchoWireRequest.SearchResults ->
        encodeWire(handle.searchResults(req.query, req.tab, req.cursor).toWire())
    is EchoWireRequest.LoadFeed -> encodeWire(handle.loadFeed(req.ref, req.tab, req.cursor).toWire())
    is EchoWireRequest.LoadFeedTabs -> encodeWire(handle.loadFeedTabs(req.ref))
    is EchoWireRequest.TrackLoad -> encodeWire(handle.loadTrack(req.track))
    is EchoWireRequest.TrackStream ->
        encodeWire(handle.resolveStream(req.track, req.streamable).toWire(UnsupportedRawStreamRegistrar))
    is EchoWireRequest.TrackChapters -> encodeWire(handle.loadTrackChapters(req.track))
    is EchoWireRequest.TrackFeed -> encodeWire(handle.loadTrackFeed(req.track, req.tab, req.cursor).toWire())
    is EchoWireRequest.TrackFeedTabs -> encodeWire(handle.loadTrackFeedTabs(req.track))
    is EchoWireRequest.AlbumLoad -> encodeWire(handle.loadAlbum(req.album))
    is EchoWireRequest.AlbumTracks -> encodeWire(handle.loadAlbumTracks(req.album, req.cursor).toWire())
    is EchoWireRequest.AlbumFeed -> encodeWire(handle.loadAlbumFeed(req.album, req.tab, req.cursor).toWire())
    is EchoWireRequest.AlbumFeedTabs -> encodeWire(handle.loadAlbumFeedTabs(req.album))
    is EchoWireRequest.ArtistLoad -> encodeWire(handle.loadArtist(req.artist))
    is EchoWireRequest.ArtistFeed -> encodeWire(handle.loadArtistFeed(req.artist, req.tab, req.cursor).toWire())
    is EchoWireRequest.ArtistFeedTabs -> encodeWire(handle.loadArtistFeedTabs(req.artist))
    is EchoWireRequest.PlaylistLoad -> encodeWire(handle.loadPlaylist(req.playlist))
    is EchoWireRequest.PlaylistTracks -> encodeWire(handle.loadPlaylistTracks(req.playlist, req.cursor).toWire())
    is EchoWireRequest.PlaylistFeed ->
        encodeWire(handle.loadPlaylistFeed(req.playlist, req.tab, req.cursor).toWire())
    is EchoWireRequest.PlaylistFeedTabs -> encodeWire(handle.loadPlaylistFeedTabs(req.playlist))
    is EchoWireRequest.PlaylistEditable -> {
        val entries = handle.editablePlaylists(req.track).map { [playlist, contains] ->
            WireEditablePlaylistEntry(playlist, contains)
        }
        encodeWire(entries)
    }
    is EchoWireRequest.PlaylistCreate -> encodeWire(handle.createPlaylist(req.title, req.description))
    is EchoWireRequest.PlaylistDelete -> {
        handle.deletePlaylist(req.playlist)
        ByteArray(0)
    }
    is EchoWireRequest.PlaylistEditMetadata -> {
        handle.editPlaylistMetadata(req.playlist, req.title, req.description)
        ByteArray(0)
    }
    is EchoWireRequest.PlaylistAddTracks -> {
        handle.addPlaylistTracks(req.playlist, req.existing, req.index, req.newTracks)
        ByteArray(0)
    }
    is EchoWireRequest.PlaylistRemoveTracks -> {
        handle.removePlaylistTracks(req.playlist, req.existing, req.indices)
        ByteArray(0)
    }
    is EchoWireRequest.PlaylistMoveTrack -> {
        handle.movePlaylistTrack(req.playlist, req.existing, req.fromIndex, req.toIndex)
        ByteArray(0)
    }
    is EchoWireRequest.PlaylistEditCover -> {
        handle.editPlaylistCover(req.playlist, req.bytes, req.mimeType)
        ByteArray(0)
    }
    is EchoWireRequest.PlaylistEditPrivacy -> {
        handle.editPlaylistPrivacy(req.playlist, req.isPrivate)
        ByteArray(0)
    }
    is EchoWireRequest.PlaylistChanged -> {
        handle.notifyPlaylistChanged(req.playlist)
        ByteArray(0)
    }
    is EchoWireRequest.RadioFrom -> encodeWire(handle.radioFrom(req.item, req.context))
    is EchoWireRequest.RadioTracks -> encodeWire(handle.loadRadioTracks(req.radio, req.cursor).toWire())
    is EchoWireRequest.ActionIsLiked -> encodeWire(handle.isLiked(req.item))
    is EchoWireRequest.ActionSetLiked -> {
        handle.setLiked(req.item, req.liked)
        ByteArray(0)
    }
    is EchoWireRequest.ActionIsSaved -> encodeWire(handle.isSaved(req.item))
    is EchoWireRequest.ActionSetSaved -> {
        handle.setSaved(req.item, req.saved)
        ByteArray(0)
    }
    is EchoWireRequest.ActionIsFollowing -> encodeWire(handle.isFollowing(req.item))
    is EchoWireRequest.ActionFollowCount -> encodeWire(handle.followCount(req.item))
    is EchoWireRequest.ActionSetFollowing -> {
        handle.setFollowing(req.item, req.following)
        ByteArray(0)
    }
    is EchoWireRequest.ActionIsHidden -> encodeWire(handle.isHidden(req.item))
    is EchoWireRequest.ActionSetHidden -> {
        handle.setHidden(req.item, req.hidden)
        ByteArray(0)
    }
    is EchoWireRequest.ActionShare -> encodeWire(handle.shareUrl(req.item))
    is EchoWireRequest.ResolveLink -> encodeWire(handle.resolveLink(req.url))
    is EchoWireRequest.LoadImage -> encodeWire(handle.loadImage(req.id))
    is EchoWireRequest.ActionCustom -> {
        handle.invokeCustomAction(req.id, req.context)
        ByteArray(0)
    }
    is EchoWireRequest.AuthAccountChanged -> {
        handle.notifyAccountChanged(req.account, req.secrets)
        ByteArray(0)
    }
    is EchoWireRequest.AuthWebComplete -> encodeWire(handle.completeWebLogin(req.id, req.result))
    is EchoWireRequest.AuthFormSubmit -> encodeWire(handle.submitFormLogin(req.id, req.values))
    is EchoWireRequest.LyricsForTrack -> encodeWire(handle.lyricsForTrack(req.track, req.cursor).toWire())
    is EchoWireRequest.LyricsSearch -> encodeWire(handle.searchLyrics(req.query, req.cursor).toWire())
    is EchoWireRequest.LyricsLoad -> encodeWire(handle.loadLyrics(req.lyrics))
    is EchoWireRequest.BackgroundsForTrack -> encodeWire(handle.backgroundsForTrack(req.track, req.extensionId))
    is EchoWireRequest.BackgroundLoad -> encodeWire(handle.loadBackground(req.background))
    is EchoWireRequest.TrackerTrackChanged -> {
        handle.trackChanged(req.details)
        ByteArray(0)
    }
    is EchoWireRequest.TrackerPlayingChanged -> {
        handle.playingChanged(req.details, req.isPlaying)
        ByteArray(0)
    }
    is EchoWireRequest.TrackerSeeked -> {
        handle.seeked(req.details)
        ByteArray(0)
    }
    is EchoWireRequest.TrackerProgress -> {
        handle.trackerProgress(req.details)
        ByteArray(0)
    }
    is EchoWireRequest.TrackerMarkThreshold -> encodeWire(handle.trackerMarkThresholdMs(req.details))
    is EchoWireRequest.TrackerMark -> {
        handle.trackerMark(req.details)
        ByteArray(0)
    }
    is EchoWireRequest.RawStreamRelease -> ByteArray(0)
    is EchoWireRequest.LoadUiSurface -> encodeWire(handle.loadUiSurface(req.surfaceId, req.payload))
    is EchoWireRequest.InvokeUiAction -> encodeWire(
        handle.invokeUiAction(req.surfaceId, req.actionId, req.payload, req.values),
    )
    is EchoWireRequest.PlayerCreateDeck -> encodeWire(handle.playerCreateDeck(req.config))
    is EchoWireRequest.PlayerLoad -> {
        handle.playerLoad(req.deckId, req.source, req.playWhenReady, req.uriOverride)
        ByteArray(0)
    }
    is EchoWireRequest.PlayerPlay -> {
        handle.playerPlay(req.deckId)
        ByteArray(0)
    }
    is EchoWireRequest.PlayerPause -> {
        handle.playerPause(req.deckId)
        ByteArray(0)
    }
    is EchoWireRequest.PlayerStop -> {
        handle.playerStop(req.deckId)
        ByteArray(0)
    }
    is EchoWireRequest.PlayerSeekTo -> {
        handle.playerSeekTo(req.deckId, req.positionMs)
        ByteArray(0)
    }
    is EchoWireRequest.PlayerSetVolume -> {
        handle.playerSetVolume(req.deckId, req.volume)
        ByteArray(0)
    }
    is EchoWireRequest.PlayerSetMuted -> {
        handle.playerSetMuted(req.deckId, req.muted)
        ByteArray(0)
    }
    is EchoWireRequest.PlayerSetSpeed -> {
        handle.playerSetSpeed(req.deckId, req.speed)
        ByteArray(0)
    }
    is EchoWireRequest.PlayerSetAudioOutput -> {
        handle.playerSetAudioOutput(req.deckId, req.deviceId)
        ByteArray(0)
    }
    is EchoWireRequest.PlayerPollState -> encodeWire(handle.playerPollState(req.deckId))
    is EchoWireRequest.PlayerCloseDeck -> {
        handle.playerCloseDeck(req.deckId)
        ByteArray(0)
    }
    is EchoWireRequest.CliInvoke -> encodeWire(handle.invokeCliCommand(req.input))
}

/**
 * Remote proxy [EchoExtensionHandle] used inside ephemeral `echo --ui` windows to forward all
 * extension operations over CBOR [EchoWireRequest] envelopes to headless `echo --core`.
 */
class RemoteCoreExtensionHandle(
    override val info: ExtensionInfo,
    override val capabilities: Set<Capability>,
    override val settingsSchema: List<SettingSchemaItem>,
    override val authMethods: List<AuthMethodSpec>,
    override val customActions: List<CustomActionSpec>,
    override val needsMaterializedLocalCovers: Boolean,
    override val trackerScope: TrackerScope? = null,
    override val trackerProgressIntervalMs: Long? = null,
    override val backgroundScope: BackgroundScope? = null,
    override val playerEngineDescriptor: EchoPlayerEngineDescriptor? = null,
    override val cliCommands: List<CliCommandSpec> = emptyList(),
    private val invokeWire: suspend (extensionId: String, requestBytes: ByteArray) -> ByteArray,
) : EchoExtensionHandle {

    private suspend fun call(request: EchoWireRequest): ByteArray =
        invokeWire(info.id, encodeWireRequest(request))

    override suspend fun start() = call(EchoWireRequest.OnStart).decodeUnitEnvelope()
    override suspend fun stop() = call(EchoWireRequest.OnStop).decodeUnitEnvelope()
    override suspend fun selected() = call(EchoWireRequest.OnSelected).decodeUnitEnvelope()
    override suspend fun shutdown() = Unit

    override suspend fun updateSetting(key: String, encodedValue: String?) =
        call(EchoWireRequest.SettingChanged(key, encodedValue)).decodeUnitEnvelope()

    override suspend fun invokeSettingAction(key: String) =
        call(EchoWireRequest.InvokeSettingAction(key)).decodeUnitEnvelope()

    override suspend fun setNetworkState(state: NetworkState) =
        call(EchoWireRequest.NetworkStateChanged(state)).decodeUnitEnvelope()

    override suspend fun homeTabs(): List<Tab> =
        call(EchoWireRequest.HomeTabs).decodeEnvelope()

    override suspend fun homePage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.HomePage(tab, cursor)).decodeEnvelope<WireFeedPage<FeedItem>>().toModel()

    override suspend fun libraryTabs(): List<Tab> =
        call(EchoWireRequest.LibraryTabs).decodeEnvelope()

    override suspend fun libraryPage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.LibraryPage(tab, cursor)).decodeEnvelope<WireFeedPage<FeedItem>>().toModel()

    override suspend fun quickSearch(query: String): List<QuickSearchItem> =
        call(EchoWireRequest.QuickSearch(query)).decodeEnvelope()

    override suspend fun deleteQuickSearch(item: QuickSearchItem) =
        call(EchoWireRequest.DeleteQuickSearch(item)).decodeUnitEnvelope()

    override suspend fun searchTabs(query: String): List<Tab> =
        call(EchoWireRequest.SearchTabs(query)).decodeEnvelope()

    override suspend fun searchResults(query: String, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.SearchResults(query, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun loadFeedTabs(ref: FeedRef): List<Tab> =
        call(EchoWireRequest.LoadFeedTabs(ref)).decodeEnvelope()

    override suspend fun loadFeed(ref: FeedRef, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.LoadFeed(ref, tab, cursor)).decodeEnvelope<WireFeedPage<FeedItem>>().toModel()

    override suspend fun loadTrack(track: Track): Track =
        call(EchoWireRequest.TrackLoad(track)).decodeEnvelope()

    override suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia =
        call(EchoWireRequest.TrackStream(track, streamable))
            .decodeEnvelope<WireStreamMedia>()
            .toStreamMedia(UnsupportedRawStreamFactory)

    override suspend fun loadTrackChapters(track: Track): List<Chapter> =
        call(EchoWireRequest.TrackChapters(track)).decodeEnvelope()

    override suspend fun loadTrackFeedTabs(track: Track): List<Tab> =
        call(EchoWireRequest.TrackFeedTabs(track)).decodeEnvelope()

    override suspend fun loadTrackFeed(track: Track, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.TrackFeed(track, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun loadAlbum(album: Album): Album =
        call(EchoWireRequest.AlbumLoad(album)).decodeEnvelope()

    override suspend fun loadAlbumTracks(album: Album, cursor: String?): FeedPage<Track> =
        call(EchoWireRequest.AlbumTracks(album, cursor)).decodeEnvelope<WireFeedPage<Track>>().toModel()

    override suspend fun loadAlbumFeedTabs(album: Album): List<Tab> =
        call(EchoWireRequest.AlbumFeedTabs(album)).decodeEnvelope()

    override suspend fun loadAlbumFeed(album: Album, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.AlbumFeed(album, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun loadArtist(artist: Artist): Artist =
        call(EchoWireRequest.ArtistLoad(artist)).decodeEnvelope()

    override suspend fun loadArtistFeedTabs(artist: Artist): List<Tab> =
        call(EchoWireRequest.ArtistFeedTabs(artist)).decodeEnvelope()

    override suspend fun loadArtistFeed(artist: Artist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.ArtistFeed(artist, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun loadPlaylist(playlist: Playlist): Playlist =
        call(EchoWireRequest.PlaylistLoad(playlist)).decodeEnvelope()

    override suspend fun loadPlaylistTracks(playlist: Playlist, cursor: String?): FeedPage<Track> =
        call(EchoWireRequest.PlaylistTracks(playlist, cursor)).decodeEnvelope<WireFeedPage<Track>>().toModel()

    override suspend fun loadPlaylistFeedTabs(playlist: Playlist): List<Tab> =
        call(EchoWireRequest.PlaylistFeedTabs(playlist)).decodeEnvelope()

    override suspend fun loadPlaylistFeed(playlist: Playlist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.PlaylistFeed(playlist, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun editablePlaylists(track: Track?): List<Pair<Playlist, Boolean>> =
        call(EchoWireRequest.PlaylistEditable(track))
            .decodeEnvelope<List<WireEditablePlaylistEntry>>()
            .map { it.playlist to it.containsTrack }

    override suspend fun createPlaylist(title: String, description: String?): Playlist =
        call(EchoWireRequest.PlaylistCreate(title, description)).decodeEnvelope()

    override suspend fun deletePlaylist(playlist: Playlist) =
        call(EchoWireRequest.PlaylistDelete(playlist)).decodeUnitEnvelope()

    override suspend fun editPlaylistMetadata(playlist: Playlist, title: String, description: String?) =
        call(EchoWireRequest.PlaylistEditMetadata(playlist, title, description)).decodeUnitEnvelope()

    override suspend fun addPlaylistTracks(
        playlist: Playlist,
        existing: List<Track>,
        index: Int,
        newTracks: List<Track>,
    ) = call(EchoWireRequest.PlaylistAddTracks(playlist, existing, index, newTracks)).decodeUnitEnvelope()

    override suspend fun removePlaylistTracks(
        playlist: Playlist,
        existing: List<Track>,
        indices: List<Int>,
    ) = call(EchoWireRequest.PlaylistRemoveTracks(playlist, existing, indices)).decodeUnitEnvelope()

    override suspend fun movePlaylistTrack(
        playlist: Playlist,
        existing: List<Track>,
        fromIndex: Int,
        toIndex: Int,
    ) = call(EchoWireRequest.PlaylistMoveTrack(playlist, existing, fromIndex, toIndex)).decodeUnitEnvelope()

    override suspend fun editPlaylistCover(playlist: Playlist, bytes: ByteArray, mimeType: String) =
        call(EchoWireRequest.PlaylistEditCover(playlist, bytes, mimeType)).decodeUnitEnvelope()

    override suspend fun editPlaylistPrivacy(playlist: Playlist, isPrivate: Boolean) =
        call(EchoWireRequest.PlaylistEditPrivacy(playlist, isPrivate)).decodeUnitEnvelope()

    override suspend fun notifyPlaylistChanged(playlist: Playlist) =
        call(EchoWireRequest.PlaylistChanged(playlist)).decodeUnitEnvelope()

    override suspend fun radioFrom(item: Actionable, context: Actionable?): Radio =
        call(EchoWireRequest.RadioFrom(item, context)).decodeEnvelope()

    override suspend fun loadRadioTracks(radio: Radio, cursor: String?): FeedPage<Track> =
        call(EchoWireRequest.RadioTracks(radio, cursor)).decodeEnvelope<WireFeedPage<Track>>().toModel()

    override suspend fun isLiked(item: Actionable): Boolean =
        call(EchoWireRequest.ActionIsLiked(item)).decodeEnvelope()

    override suspend fun setLiked(item: Actionable, liked: Boolean) =
        call(EchoWireRequest.ActionSetLiked(item, liked)).decodeUnitEnvelope()

    override suspend fun isSaved(item: Actionable): Boolean =
        call(EchoWireRequest.ActionIsSaved(item)).decodeEnvelope()

    override suspend fun setSaved(item: Actionable, saved: Boolean) =
        call(EchoWireRequest.ActionSetSaved(item, saved)).decodeUnitEnvelope()

    override suspend fun isFollowing(item: Actionable): Boolean =
        call(EchoWireRequest.ActionIsFollowing(item)).decodeEnvelope()

    override suspend fun followCount(item: Actionable): Long? =
        call(EchoWireRequest.ActionFollowCount(item)).decodeEnvelope()

    override suspend fun setFollowing(item: Actionable, following: Boolean) =
        call(EchoWireRequest.ActionSetFollowing(item, following)).decodeUnitEnvelope()

    override suspend fun isHidden(item: Actionable): Boolean =
        call(EchoWireRequest.ActionIsHidden(item)).decodeEnvelope()

    override suspend fun setHidden(item: Actionable, hidden: Boolean) =
        call(EchoWireRequest.ActionSetHidden(item, hidden)).decodeUnitEnvelope()

    override suspend fun shareUrl(item: Actionable): String =
        call(EchoWireRequest.ActionShare(item)).decodeEnvelope()

    override suspend fun resolveLink(url: String): DeepLinkTarget? =
        call(EchoWireRequest.ResolveLink(url)).decodeEnvelope()

    override suspend fun loadImage(id: String): ImageSource? =
        call(EchoWireRequest.LoadImage(id)).decodeEnvelope()

    override suspend fun invokeCustomAction(id: String, context: ActionContext) =
        call(EchoWireRequest.ActionCustom(id, context)).decodeUnitEnvelope()

    override suspend fun notifyAccountChanged(account: Account?, secrets: Map<String, String>) =
        call(EchoWireRequest.AuthAccountChanged(account, secrets)).decodeUnitEnvelope()

    override suspend fun completeWebLogin(id: String, result: WebViewResult): AuthResult =
        call(EchoWireRequest.AuthWebComplete(id, result)).decodeEnvelope()

    override suspend fun submitFormLogin(id: String, values: Map<String, String>): AuthResult =
        call(EchoWireRequest.AuthFormSubmit(id, values)).decodeEnvelope()

    override suspend fun lyricsForTrack(track: Track, cursor: String?): FeedPage<Lyrics> =
        call(EchoWireRequest.LyricsForTrack(track, cursor)).decodeEnvelope<WireFeedPage<Lyrics>>().toModel()

    override suspend fun searchLyrics(query: String, cursor: String?): FeedPage<Lyrics> =
        call(EchoWireRequest.LyricsSearch(query, cursor)).decodeEnvelope<WireFeedPage<Lyrics>>().toModel()

    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics =
        call(EchoWireRequest.LyricsLoad(lyrics)).decodeEnvelope()

    override suspend fun backgroundsForTrack(track: Track, extensionId: String): List<PlayerBackground> =
        call(EchoWireRequest.BackgroundsForTrack(track, extensionId)).decodeEnvelope()

    override suspend fun loadBackground(background: PlayerBackground): PlayerBackground =
        call(EchoWireRequest.BackgroundLoad(background)).decodeEnvelope()

    override suspend fun trackChanged(details: TrackPlaybackDetails?) =
        call(EchoWireRequest.TrackerTrackChanged(details)).decodeUnitEnvelope()

    override suspend fun playingChanged(details: TrackPlaybackDetails?, isPlaying: Boolean) =
        call(EchoWireRequest.TrackerPlayingChanged(details, isPlaying)).decodeUnitEnvelope()

    override suspend fun seeked(details: TrackPlaybackDetails) =
        call(EchoWireRequest.TrackerSeeked(details)).decodeUnitEnvelope()

    override suspend fun trackerProgress(details: TrackPlaybackDetails) =
        call(EchoWireRequest.TrackerProgress(details)).decodeUnitEnvelope()

    override suspend fun trackerMarkThresholdMs(details: TrackPlaybackDetails): Long =
        call(EchoWireRequest.TrackerMarkThreshold(details)).decodeEnvelope()

    override suspend fun trackerMark(details: TrackPlaybackDetails) =
        call(EchoWireRequest.TrackerMark(details)).decodeUnitEnvelope()

    override fun openBackgroundEventsFlow(): Flow<ExtensionEvent> = emptyFlow()

    override suspend fun loadUiSurface(surfaceId: String, payload: String?): EchoUiSurface? =
        call(EchoWireRequest.LoadUiSurface(surfaceId, payload)).decodeEnvelope()

    override suspend fun invokeUiAction(
        surfaceId: String,
        actionId: String,
        payload: String?,
        values: Map<String, String>,
    ): EchoUiActionResponse =
        call(EchoWireRequest.InvokeUiAction(surfaceId, actionId, payload, values)).decodeEnvelope()

    override suspend fun playerCreateDeck(config: EchoPlayerDeckConfig): EchoPlayerDeckCreated =
        call(EchoWireRequest.PlayerCreateDeck(config)).decodeEnvelope()

    override suspend fun playerLoad(
        deckId: String,
        source: EchoPlayerSource,
        playWhenReady: Boolean,
        uriOverride: String?,
    ) = call(EchoWireRequest.PlayerLoad(deckId, source, playWhenReady, uriOverride)).decodeUnitEnvelope()

    override suspend fun playerPlay(deckId: String) = call(EchoWireRequest.PlayerPlay(deckId)).decodeUnitEnvelope()
    override suspend fun playerPause(deckId: String) = call(EchoWireRequest.PlayerPause(deckId)).decodeUnitEnvelope()
    override suspend fun playerStop(deckId: String) = call(EchoWireRequest.PlayerStop(deckId)).decodeUnitEnvelope()
    override suspend fun playerSeekTo(deckId: String, positionMs: Long) =
        call(EchoWireRequest.PlayerSeekTo(deckId, positionMs)).decodeUnitEnvelope()
    override suspend fun playerSetVolume(deckId: String, volume: Double) =
        call(EchoWireRequest.PlayerSetVolume(deckId, volume)).decodeUnitEnvelope()
    override suspend fun playerSetMuted(deckId: String, muted: Boolean) =
        call(EchoWireRequest.PlayerSetMuted(deckId, muted)).decodeUnitEnvelope()
    override suspend fun playerSetSpeed(deckId: String, speed: Double) =
        call(EchoWireRequest.PlayerSetSpeed(deckId, speed)).decodeUnitEnvelope()
    override suspend fun playerSetAudioOutput(deckId: String, deviceId: String?) =
        call(EchoWireRequest.PlayerSetAudioOutput(deckId, deviceId)).decodeUnitEnvelope()
    override suspend fun playerPollState(deckId: String): EchoPlayerDeckPollResult =
        call(EchoWireRequest.PlayerPollState(deckId)).decodeEnvelope()
    override suspend fun playerCloseDeck(deckId: String) =
        call(EchoWireRequest.PlayerCloseDeck(deckId)).decodeUnitEnvelope()

    override suspend fun invokeCliCommand(input: CliCommandInput): CliCommandResult =
        call(EchoWireRequest.CliInvoke(input)).decodeEnvelope()
}

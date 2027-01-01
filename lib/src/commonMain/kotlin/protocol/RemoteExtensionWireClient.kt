package dev.brahmkshatriya.echo.protocol

import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.ByteChunkReader
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.PlayerBackground
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.SeekableByteStream
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

public fun interface WireRawStreamFactory {
    public fun create(raw: WireStreamMedia.Raw): SeekableByteStream
}

public fun WireStreamMedia.toStreamMedia(rawFactory: WireRawStreamFactory): StreamMedia = when (this) {
    is WireStreamMedia.Http -> media
    is WireStreamMedia.LocalFile -> media
    is WireStreamMedia.Raw -> StreamMedia.Raw(
        stream = rawFactory.create(this),
        mimeType = mimeType,
        isVideo = isVideo,
        isLive = isLive,
        replayGain = replayGain,
    )
    is WireStreamMedia.Merged -> StreamMedia.Merged(
        audio = audio.toStreamMedia(rawFactory),
        video = video.toStreamMedia(rawFactory),
    )
    is WireStreamMedia.Subtitle -> media
    is WireStreamMedia.BackgroundVideo -> media
}

/**
 * Shared client proxy over raw CBOR envelopes implementing [RemoteExtension][dev.brahmkshatriya.echo.dsl.RemoteExtension].
 * Reused by both host-side Wasm proxies and guest-side cross-extension handles.
 */
public class RemoteExtensionWireClient(
    override val info: RemoteExtensionInfo,
    private val rawFactory: WireRawStreamFactory,
    private val callEnvelope: suspend (request: ByteArray) -> ByteArray,
) : RemoteExtension {
    override val capabilities: Set<Capability>
        get() = info.capabilities

    private suspend fun call(request: EchoWireRequest): ByteArray =
        callEnvelope(encodeWireRequest(request))

    override suspend fun homeTabs(): List<Tab> =
        call(EchoWireRequest.HomeTabs).decodeEnvelope()

    override suspend fun homePage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.HomePage(tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun libraryTabs(): List<Tab> =
        call(EchoWireRequest.LibraryTabs).decodeEnvelope()

    override suspend fun libraryPage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.LibraryPage(tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun searchTabs(query: String): List<Tab> =
        call(EchoWireRequest.SearchTabs(query)).decodeEnvelope()

    override suspend fun search(query: String, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.SearchResults(query, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun quickSearch(query: String): List<QuickSearchItem> =
        call(EchoWireRequest.QuickSearch(query))
            .decodeEnvelope<List<QuickSearchItem>>()

    override suspend fun loadFeedTabs(ref: FeedRef): List<Tab> =
        call(EchoWireRequest.LoadFeedTabs(ref)).decodeEnvelope()

    override suspend fun loadFeed(ref: FeedRef, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.LoadFeed(ref, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun loadTrack(track: Track): Track =
        call(EchoWireRequest.TrackLoad(track))
            .decodeEnvelope<Track>()

    override suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia =
        call(EchoWireRequest.TrackStream(track, streamable))
            .decodeEnvelope<WireStreamMedia>()
            .toStreamMedia(rawFactory)

    override suspend fun loadTrackChapters(track: Track): List<Chapter> =
        call(EchoWireRequest.TrackChapters(track)).decodeEnvelope()

    override suspend fun loadTrackFeedTabs(track: Track): List<Tab> =
        call(EchoWireRequest.TrackFeedTabs(track)).decodeEnvelope()

    override suspend fun loadTrackFeed(track: Track, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.TrackFeed(track, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun loadAlbum(album: Album): Album =
        call(EchoWireRequest.AlbumLoad(album))
            .decodeEnvelope<Album>()

    override suspend fun loadAlbumTracks(album: Album, cursor: String?): FeedPage<Track> =
        call(EchoWireRequest.AlbumTracks(album, cursor))
            .decodeEnvelope<WireFeedPage<Track>>()
            .toModel()

    override suspend fun loadAlbumFeedTabs(album: Album): List<Tab> =
        call(EchoWireRequest.AlbumFeedTabs(album)).decodeEnvelope()

    override suspend fun loadAlbumFeed(album: Album, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.AlbumFeed(album, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun loadArtist(artist: Artist): Artist =
        call(EchoWireRequest.ArtistLoad(artist))
            .decodeEnvelope<Artist>()

    override suspend fun loadArtistFeedTabs(artist: Artist): List<Tab> =
        call(EchoWireRequest.ArtistFeedTabs(artist)).decodeEnvelope()

    override suspend fun loadArtistFeed(artist: Artist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.ArtistFeed(artist, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun loadPlaylist(playlist: Playlist): Playlist =
        call(EchoWireRequest.PlaylistLoad(playlist))
            .decodeEnvelope<Playlist>()

    override suspend fun loadPlaylistTracks(playlist: Playlist, cursor: String?): FeedPage<Track> =
        call(EchoWireRequest.PlaylistTracks(playlist, cursor))
            .decodeEnvelope<WireFeedPage<Track>>()
            .toModel()

    override suspend fun loadPlaylistFeedTabs(playlist: Playlist): List<Tab> =
        call(EchoWireRequest.PlaylistFeedTabs(playlist)).decodeEnvelope()

    override suspend fun loadPlaylistFeed(playlist: Playlist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        call(EchoWireRequest.PlaylistFeed(playlist, tab, cursor))
            .decodeEnvelope<WireFeedPage<FeedItem>>()
            .toModel()

    override suspend fun radioFrom(item: Actionable, context: Actionable?): Radio =
        call(EchoWireRequest.RadioFrom(item, context)).decodeEnvelope()

    override suspend fun loadRadioTracks(radio: Radio, cursor: String?): FeedPage<Track> =
        call(EchoWireRequest.RadioTracks(radio, cursor))
            .decodeEnvelope<WireFeedPage<Track>>()
            .toModel()

    override suspend fun searchLyrics(query: String, cursor: String?): FeedPage<Lyrics> =
        call(EchoWireRequest.LyricsSearch(query, cursor))
            .decodeEnvelope<WireFeedPage<Lyrics>>()
            .toModel()

    override suspend fun lyricsForTrack(track: Track, cursor: String?): FeedPage<Lyrics> =
        call(EchoWireRequest.LyricsForTrack(track, cursor))
            .decodeEnvelope<WireFeedPage<Lyrics>>()
            .toModel()

    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics =
        call(EchoWireRequest.LyricsLoad(lyrics))
            .decodeEnvelope<Lyrics>()

    override suspend fun backgroundsForTrack(track: Track, extensionId: String): List<PlayerBackground> =
        call(EchoWireRequest.BackgroundsForTrack(track, extensionId)).decodeEnvelope()

    override suspend fun loadBackground(background: PlayerBackground): PlayerBackground =
        call(EchoWireRequest.BackgroundLoad(background)).decodeEnvelope()

    override suspend fun shareUrl(item: Actionable): String =
        call(EchoWireRequest.ActionShare(item)).decodeEnvelope()

    override suspend fun resolveLink(url: String): DeepLinkTarget? =
        call(EchoWireRequest.ResolveLink(url)).decodeEnvelope()

    override suspend fun loadImage(id: String): ImageSource? =
        call(EchoWireRequest.LoadImage(id))
            .decodeEnvelope<ImageSource?>()
            ?.takeUnless { it is ImageSource.Custom }

    override suspend fun isLiked(item: Actionable): Boolean =
        call(EchoWireRequest.ActionIsLiked(item)).decodeEnvelope()

    override suspend fun isSaved(item: Actionable): Boolean =
        call(EchoWireRequest.ActionIsSaved(item)).decodeEnvelope()

    override suspend fun isFollowing(item: Actionable): Boolean =
        call(EchoWireRequest.ActionIsFollowing(item)).decodeEnvelope()

    override suspend fun followCount(item: Actionable): Long? =
        call(EchoWireRequest.ActionFollowCount(item)).decodeEnvelope()

    override suspend fun isHidden(item: Actionable): Boolean =
        call(EchoWireRequest.ActionIsHidden(item)).decodeEnvelope()
}

public fun createHostCallbackRawStream(
    extensionId: String,
    streamHandle: Long,
    contentLength: Long?,
    seekable: Boolean,
    invokeHost: suspend (EchoHostCallbackRequest) -> ByteArray,
): SeekableByteStream = object : SeekableByteStream {
    override val contentLength: Long? = contentLength
    override val seekable: Boolean = seekable

    override suspend fun open(offset: Long, length: Long?): ByteChunkReader {
        val readerId = invokeHost(
            EchoHostCallbackRequest.ExtRawStreamOpen(extensionId, streamHandle, offset, length),
        ).decodeEnvelope<Long>()
        return object : ByteChunkReader {
            private var closed = false

            override suspend fun read(maxBytes: Int): ByteArray? {
                check(!closed) { "ByteChunkReader is closed" }
                val payload = decodeWire<WireEnvelope>(
                    invokeHost(
                        EchoHostCallbackRequest.ExtRawStreamRead(extensionId, streamHandle, readerId, maxBytes),
                    ),
                ).unwrapData()
                if (payload.isEmpty()) {
                    closed = true
                    return null
                }
                return payload
            }

            override suspend fun close() {
                if (closed) return
                closed = true
                withContext(NonCancellable) {
                    invokeHost(
                        EchoHostCallbackRequest.ExtRawStreamClose(extensionId, streamHandle, readerId),
                    ).decodeUnitEnvelope()
                }
            }
        }
    }
}

package dev.brahmkshatriya.echo.protocol

import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.ByteChunkReader
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.SeekableByteStream
import dev.brahmkshatriya.echo.models.StandardFeedItem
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

    override suspend fun search(query: String, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> =
        call(EchoWireRequest.SearchResults(query, tab, cursor))
            .decodeEnvelope<WireFeedPage<StandardFeedItem>>()
            .toModel()

    override suspend fun quickSearch(query: String): List<QuickSearchItem> =
        call(EchoWireRequest.QuickSearch(query))
            .decodeEnvelope<List<QuickSearchItem>>()

    override suspend fun loadTrack(track: Track): Track =
        call(EchoWireRequest.TrackLoad(track))
            .decodeEnvelope<Track>()

    override suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia =
        call(EchoWireRequest.TrackStream(track, streamable))
            .decodeEnvelope<WireStreamMedia>()
            .toStreamMedia(rawFactory)

    override suspend fun loadAlbum(album: Album): Album =
        call(EchoWireRequest.AlbumLoad(album))
            .decodeEnvelope<Album>()

    override suspend fun loadArtist(artist: Artist): Artist =
        call(EchoWireRequest.ArtistLoad(artist))
            .decodeEnvelope<Artist>()

    override suspend fun loadPlaylist(playlist: Playlist): Playlist =
        call(EchoWireRequest.PlaylistLoad(playlist))
            .decodeEnvelope<Playlist>()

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

    override suspend fun loadFeed(ref: FeedRef, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> =
        call(EchoWireRequest.LoadFeed(ref, tab, cursor))
            .decodeEnvelope<WireFeedPage<StandardFeedItem>>()
            .toModel()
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

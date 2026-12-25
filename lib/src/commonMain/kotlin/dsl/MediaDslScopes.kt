package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track

/**
 * Capability configuration DSL for loading track metadata, resolving playable streams, chapters,
 * and related track feeds (`tracks { ... }`).
 *
 * ### Available inside `tracks { ... }`
 * - **Required:**
 *   - [load][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.load]: resolves full [Track][dev.brahmkshatriya.echo.models.Track] metadata (and attaches [Streamable][dev.brahmkshatriya.echo.models.Streamable]s when [stream][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.stream] is configured)
 * - **Optional:**
 *   - [stream][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.stream]: converts a [Streamable][dev.brahmkshatriya.echo.models.Streamable] into [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] ([toStreamMedia][dev.brahmkshatriya.echo.models.toStreamMedia], [Raw][dev.brahmkshatriya.echo.models.StreamMedia.Raw], [Merged][dev.brahmkshatriya.echo.models.StreamMedia.Merged], [Subtitle][dev.brahmkshatriya.echo.models.StreamMedia.Subtitle], [BackgroundVideo][dev.brahmkshatriya.echo.models.StreamMedia.BackgroundVideo])
 *   - [chapters][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.chapters]: timestamped [Chapter][dev.brahmkshatriya.echo.models.Chapter] / skip markers
 *   - [feed][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.feed]: related/up-next feed beneath track details ([page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional)
 *
 * ```kotlin
 * tracks {
 *     load { partial ->
 *         track(partial.id, partial.title) {
 *             durationMs = 215_000L
 *             artist("a-1", "Nova")
 *             coverUrl("https://cdn.example.com/cover.jpg")
 *             streamable("aac", quality = 256, label = "AAC 256k")
 *         }
 *     }
 *     stream { track, s ->
 *         "https://cdn.example.com/${track.id}/${s.id}.m4a".toStreamMedia()
 *     }
 * }
 * ```
 *
 * @see EchoScope.tracks
 * @see TrackHandler
 * @see dev.brahmkshatriya.echo.models.Track
 * @see dev.brahmkshatriya.echo.models.StreamMedia
 */
@EchoDsl
public interface TrackFeatureScope<F : FeedItem> {
    /**
     * **Required.** Registers the handler that resolves full track metadata (and populates
     * [Track.streamables][dev.brahmkshatriya.echo.models.Track.streamables] when [stream][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.stream] is configured).
     *
     * The input `Track` may only contain `id`, `title`, and `extras` from a feed or search listing.
     * Echo checks [Track.playability][dev.brahmkshatriya.echo.models.Track.playability] both before calling `load` (skipping `load` for tracks already marked unplayable) and again on the returned [Track][dev.brahmkshatriya.echo.models.Track].
     * When [stream][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.stream] is configured, include at least one [Streamable][dev.brahmkshatriya.echo.models.Streamable] in [Track.streamables][dev.brahmkshatriya.echo.models.Track.streamables] for
     * playable tracks so Echo can pass it to [stream][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.stream]; metadata-only extensions without [stream][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.stream]
     * may leave [Track.streamables][dev.brahmkshatriya.echo.models.Track.streamables] empty.
     *
     * ```kotlin
     * load { partial ->
     *     track(partial.id, partial.title) {
     *         durationMs = 215_000L
     *         artist("a-1", "Nova")
     *         coverUrl("https://cdn.example.com/cover.jpg")
     *         streamable(id = "high", quality = 320, label = "MP3 320k")
     *     }
     * }
     * ```
     *
     * @param loader Suspending callback returning the loaded [Track][dev.brahmkshatriya.echo.models.Track].
     */
    public fun load(loader: suspend (Track) -> Track)

    /**
     * Registers an optional handler that converts a selected [Streamable][dev.brahmkshatriya.echo.models.Streamable] on a [Track][dev.brahmkshatriya.echo.models.Track] into a
     * playable [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] ([Capability.TrackStream][dev.brahmkshatriya.echo.models.Capability.TrackStream]).
     *
     * - **Supported media types:** [Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] (via [toStreamMedia][dev.brahmkshatriya.echo.models.toStreamMedia]),
     *   [Raw][dev.brahmkshatriya.echo.models.StreamMedia.Raw], [Merged][dev.brahmkshatriya.echo.models.StreamMedia.Merged], [Subtitle][dev.brahmkshatriya.echo.models.StreamMedia.Subtitle],
     *   [BackgroundVideo][dev.brahmkshatriya.echo.models.StreamMedia.BackgroundVideo]
     *
     * ```kotlin
     * stream { track, streamable ->
     *     val url = "https://cdn.example.com/${track.id}/${streamable.id}.m4a"
     *     url.toStreamMedia(headers = mapOf("Referer" to "https://example.com"))
     * }
     * ```
     *
     * @param resolver Suspending callback returning a [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia] (e.g., `url.toStreamMedia()` or `StreamMedia.Raw`).
     */
    public fun stream(resolver: suspend (Track, Streamable) -> StreamMedia)

    /**
     * Registers an optional loader returning timestamped [Chapter][dev.brahmkshatriya.echo.models.Chapter] markers/sponsor segments for a track.
     *
     * ```kotlin
     * chapters { track ->
     *     listOf(
     *         Chapter("Intro", 0L, 15_000L, SkipBehavior.Skip),
     *         Chapter("Main Episode", 15_000L),
     *     )
     * }
     * ```
     *
     * @param loader Suspending callback returning ordered [Chapter][dev.brahmkshatriya.echo.models.Chapter] segments.
     */
    public fun chapters(loader: suspend (Track) -> List<Chapter>)

    /**
     * Registers an optional related/recommended feed displayed beneath the track details view
     * using [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] ([page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional).
     *
     * ```kotlin
     * feed { track ->
     *     page { _, cursor ->
     *         val related = listOf(track("t-2", "Similar Song"))
     *         val shelf = StandardFeedItem.TrackList(
     *             id = "related",
     *             title = "Up Next",
     *             tracks = related,
     *         )
     *         listOf(shelf).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param block Configuration block executed on [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] with the active [Track][dev.brahmkshatriya.echo.models.Track] (`page` required).
     */
    public fun feed(block: FeedScope<F>.(track: Track) -> Unit)
}

/**
 * Class-based handler alternative to `tracks { ... }`, passed to [EchoScope.tracks][dev.brahmkshatriya.echo.dsl.EchoScope.tracks].
 *
 * Advertises only [Capability.TrackLoad][dev.brahmkshatriya.echo.models.Capability.TrackLoad] by default. Implement optional capability interfaces
 * on the same class to opt into additional track capabilities without falsely advertising unused ones:
 * - [TrackStreamHandler][dev.brahmkshatriya.echo.dsl.TrackStreamHandler]: [Capability.TrackStream][dev.brahmkshatriya.echo.models.Capability.TrackStream]
 * - [TrackChaptersHandler][dev.brahmkshatriya.echo.dsl.TrackChaptersHandler]: [Capability.TrackChapters][dev.brahmkshatriya.echo.models.Capability.TrackChapters]
 * - [TrackFeedHandler][dev.brahmkshatriya.echo.dsl.TrackFeedHandler]: [Capability.TrackFeed][dev.brahmkshatriya.echo.models.Capability.TrackFeed]
 *
 * ```kotlin
 * class MyTracks : TrackHandler, TrackStreamHandler {
 *     override suspend fun load(track: Track) =
 *         track(track.id, track.title) {
 *             streamable("mp3", quality = 320, label = "MP3 320k")
 *         }
 *
 *     override suspend fun stream(track: Track, streamable: Streamable) =
 *         "https://cdn.example.com/${track.id}/${streamable.id}.mp3".toStreamMedia()
 * }
 *
 * tracks(MyTracks())
 * ```
 *
 * @see EchoScope.tracks
 * @see TrackFeatureScope
 */
public interface TrackHandler {
    /** Loads full metadata (and populates [Track.streamables][dev.brahmkshatriya.echo.models.Track.streamables] when [TrackStreamHandler][dev.brahmkshatriya.echo.dsl.TrackStreamHandler] is implemented) for [track]. */
    public suspend fun load(track: Track): Track
}

/**
 * Optional mixin for [TrackHandler][dev.brahmkshatriya.echo.dsl.TrackHandler] advertising [Capability.TrackStream][dev.brahmkshatriya.echo.models.Capability.TrackStream].
 */
public interface TrackStreamHandler {
    /** Resolves [streamable] on [track] into a playable [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia]. */
    public suspend fun stream(track: Track, streamable: Streamable): StreamMedia
}

/**
 * Optional mixin for [TrackHandler][dev.brahmkshatriya.echo.dsl.TrackHandler] advertising [Capability.TrackChapters][dev.brahmkshatriya.echo.models.Capability.TrackChapters].
 */
public interface TrackChaptersHandler {
    /** Returns ordered [Chapter][dev.brahmkshatriya.echo.models.Chapter] markers for [track]. */
    public suspend fun chapters(track: Track): List<Chapter>
}

/**
 * Optional mixin for [TrackHandler][dev.brahmkshatriya.echo.dsl.TrackHandler] advertising [Capability.TrackFeed][dev.brahmkshatriya.echo.models.Capability.TrackFeed].
 *
 * @param F Feed item element type ([StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem] in Wasm extensions, [FeedItem][dev.brahmkshatriya.echo.models.FeedItem] in native Compose extensions).
 */
public interface TrackFeedHandler<out F : FeedItem> {
    /** Returns optional tabs for [track]'s related feed (empty by default). */
    public suspend fun feedTabs(track: Track): List<Tab> = emptyList()

    /** Loads a related [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] for [track]. */
    public suspend fun feed(track: Track, tab: Tab?, cursor: String?): FeedPage<F>
}

/**
 * Capability configuration DSL for loading albums, album track lists, and optional related shelves
 * (`albums { ... }`).
 *
 * ### Available inside `albums { ... }`
 * - **Required:**
 *   - [load][dev.brahmkshatriya.echo.dsl.AlbumFeatureScope.load]: resolves full [Album][dev.brahmkshatriya.echo.models.Album] metadata
 *   - [tracks][dev.brahmkshatriya.echo.dsl.AlbumFeatureScope.tracks]: cursor-paginated album [Track][dev.brahmkshatriya.echo.models.Track] list (via [toFeedPage][dev.brahmkshatriya.echo.models.toFeedPage])
 * - **Optional:**
 *   - [feed][dev.brahmkshatriya.echo.dsl.AlbumFeatureScope.feed]: related shelves beneath the album page ([page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional)
 *
 * ```kotlin
 * albums {
 *     load { partial ->
 *         album(partial.id, partial.title) {
 *             artist("a-1", "Nova")
 *             coverUrl("https://cdn.example.com/album.jpg")
 *             releaseDate = PartialDate(2026, 5)
 *             trackCount = 10L
 *         }
 *     }
 *     tracks { album, cursor ->
 *         val song = track("t-1", "Intro") { albumOrderNumber = 1 }
 *         listOf(song).toFeedPage()
 *     }
 * }
 * ```
 *
 * @see EchoScope.albums
 * @see AlbumHandler
 */
@EchoDsl
public interface AlbumFeatureScope<F : FeedItem> {
    /**
     * **Required.** Registers the album detail loader. Input [Album][dev.brahmkshatriya.echo.models.Album] items from feeds may only carry `id`/`title`/`extras`.
     *
     * ```kotlin
     * load { partial ->
     *     album(partial.id, partial.title) {
     *         artist("a-1", "Nova")
     *         coverUrl("https://cdn.example.com/album.jpg")
     *         trackCount = 10L
     *     }
     * }
     * ```
     *
     * @param loader Suspending callback returning the populated [Album][dev.brahmkshatriya.echo.models.Album].
     */
    public fun load(loader: suspend (Album) -> Album)

    /**
     * **Required.** Registers the cursor-paginated track list loader for an album (`cursor = null` on the first page).
     *
     * ```kotlin
     * tracks { album, cursor ->
     *     val song = track("t-1", "Opening") { albumOrderNumber = 1 }
     *     listOf(song).toFeedPage()
     * }
     * ```
     *
     * @param loader Suspending callback returning a [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] of [Track][dev.brahmkshatriya.echo.models.Track] items.
     */
    public fun tracks(loader: suspend (album: Album, cursor: String?) -> FeedPage<Track>)

    /**
     * Registers an optional related feed (such as more releases by the artist) shown on the album
     * page using [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] ([page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional).
     *
     * ```kotlin
     * feed { album ->
     *     page { _, cursor ->
     *         val more = listOf(album("al-2", "Deluxe Edition"))
     *         val shelf = StandardFeedItem.Section(
     *             id = "more",
     *             title = "More by Artist",
     *             items = more,
     *         )
     *         listOf(shelf).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param block Configuration block executed on [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] with the active [Album][dev.brahmkshatriya.echo.models.Album] (`page` required).
     */
    public fun feed(block: FeedScope<F>.(album: Album) -> Unit)
}

/**
 * Class-based handler alternative to `albums { ... }`, passed to [EchoScope.albums][dev.brahmkshatriya.echo.dsl.EchoScope.albums].
 *
 * Advertises [Capability.AlbumLoad][dev.brahmkshatriya.echo.models.Capability.AlbumLoad] and [Capability.AlbumTracks][dev.brahmkshatriya.echo.models.Capability.AlbumTracks]. Implement
 * [AlbumFeedHandler][dev.brahmkshatriya.echo.dsl.AlbumFeedHandler] on the same class to also advertise [Capability.AlbumFeed][dev.brahmkshatriya.echo.models.Capability.AlbumFeed].
 *
 * @see EchoScope.albums
 * @see AlbumFeatureScope
 */
public interface AlbumHandler {
    /** Loads full details for [album]. */
    public suspend fun load(album: Album): Album

    /** Loads cursor-paginated [Track][dev.brahmkshatriya.echo.models.Track] entries belonging to [album]. */
    public suspend fun tracks(album: Album, cursor: String?): FeedPage<Track>
}

/**
 * Optional mixin for [AlbumHandler][dev.brahmkshatriya.echo.dsl.AlbumHandler] advertising [Capability.AlbumFeed][dev.brahmkshatriya.echo.models.Capability.AlbumFeed].
 *
 * @param F Feed item element type ([StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem] in Wasm extensions, [FeedItem][dev.brahmkshatriya.echo.models.FeedItem] in native Compose extensions).
 */
public interface AlbumFeedHandler<out F : FeedItem> {
    /** Returns optional tabs for [album]'s related feed (empty by default). */
    public suspend fun feedTabs(album: Album): List<Tab> = emptyList()

    /** Loads related shelves for [album]. */
    public suspend fun feed(album: Album, tab: Tab?, cursor: String?): FeedPage<F>
}

/**
 * Capability configuration DSL for loading artist profiles and artist discography/feed shelves
 * (`artists { ... }`).
 *
 * ### Available inside `artists { ... }`
 * - **Required:**
 *   - [load][dev.brahmkshatriya.echo.dsl.ArtistFeatureScope.load]: resolves full [Artist][dev.brahmkshatriya.echo.models.Artist] profile metadata (bio, banners, actions)
 *   - [feed][dev.brahmkshatriya.echo.dsl.ArtistFeatureScope.feed]: artist discography/feed shelves ([page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional)
 *
 * ```kotlin
 * suspend fun artistPage(
 *     artist: Artist,
 *     tab: Tab?,
 * ): FeedPage<StandardFeedItem> {
 *     val release = album("al-1", "Night Drive")
 *     val shelf = StandardFeedItem.Section(
 *         id = "albums",
 *         title = "Albums",
 *         items = listOf(release),
 *     )
 *     return listOf(shelf).toFeedPage()
 * }
 *
 * artists {
 *     load { partial ->
 *         artist(partial.id, partial.name) {
 *             bio = "Electronic producer."
 *             coverUrl("https://cdn.example.com/avatar.jpg")
 *             actions(ItemAction.Follow, ItemAction.Share)
 *         }
 *     }
 *     feed { artist ->
 *         tabs("popular" to "Popular", "albums" to "Albums")
 *         page { tab, _ -> artistPage(artist, tab) }
 *     }
 * }
 * ```
 *
 * @see EchoScope.artists
 * @see ArtistHandler
 */
@EchoDsl
public interface ArtistFeatureScope<F : FeedItem> {
    /**
     * **Required.** Registers the artist profile loader (bio, banners, follower subtitle, actions).
     *
     * ```kotlin
     * load { partial ->
     *     artist(partial.id, partial.name) {
     *         bio = "Electronic producer."
     *         coverUrl("https://cdn.example.com/avatar.jpg")
     *         actions(ItemAction.Follow, ItemAction.Share)
     *     }
     * }
     * ```
     *
     * @param loader Suspending callback returning the loaded [Artist][dev.brahmkshatriya.echo.models.Artist].
     */
    public fun load(loader: suspend (Artist) -> Artist)

    /**
     * **Required.** Declares the artist feed (top tracks, albums, singles, related artists) using
     * [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] ([page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional).
     *
     * ```kotlin
     * feed { artist ->
     *     tabs("tracks" to "Tracks", "albums" to "Albums")
     *     page { tab, cursor ->
     *         val item = when (tab?.id) {
     *             "albums" -> album("al-1", "Night Drive")
     *             else -> track("t-1", "Midnight")
     *         }
     *         listOf(StandardFeedItem.Media(item)).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param block Configuration block executed on [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] with the active [Artist][dev.brahmkshatriya.echo.models.Artist] (`page` required).
     */
    public fun feed(block: FeedScope<F>.(artist: Artist) -> Unit)
}

/**
 * Class-based handler alternative to `artists { ... }`, passed to [EchoScope.artists][dev.brahmkshatriya.echo.dsl.EchoScope.artists].
 *
 * @param F Feed item element type ([StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem] in Wasm extensions, [FeedItem][dev.brahmkshatriya.echo.models.FeedItem] in native Compose extensions).
 * @see EchoScope.artists
 * @see ArtistFeatureScope
 */
public interface ArtistHandler<out F : FeedItem> {
    /** Loads full metadata for [artist]. */
    public suspend fun load(artist: Artist): Artist

    /** Returns optional tabs for [artist]'s feed (empty by default). */
    public suspend fun feedTabs(artist: Artist): List<Tab> = emptyList()

    /** Loads paginated feed shelves (albums, tracks, related artists) for [artist]. */
    public suspend fun feed(artist: Artist, tab: Tab?, cursor: String?): FeedPage<F>
}

/**
 * Capability configuration DSL for loading playlists, playlist tracks, optional related shelves,
 * and playlist editing operations (`playlists { ... }`).
 *
 * ### Available inside `playlists { ... }`
 * - **Required:**
 *   - [load][dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope.load]: resolves full [Playlist][dev.brahmkshatriya.echo.models.Playlist] metadata (set [Playlist.isEditable][dev.brahmkshatriya.echo.models.Playlist.isEditable] for editable playlists)
 *   - [tracks][dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope.tracks]: cursor-paginated playlist [Track][dev.brahmkshatriya.echo.models.Track] list (via [toFeedPage][dev.brahmkshatriya.echo.models.toFeedPage])
 * - **Optional:**
 *   - [feed][dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope.feed]: related/recommended shelves ([page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional)
 *   - [editing][dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope.editing]: user playlist creation & modification ([PlaylistEditScope][dev.brahmkshatriya.echo.dsl.PlaylistEditScope])
 *
 * ```kotlin
 * playlists {
 *     load { partial ->
 *         playlist(partial.id, partial.title) {
 *             description = "Chill instrumentals"
 *             author("u-1", "Curator")
 *             coverUrl("https://cdn.example.com/pl.jpg")
 *             isEditable = true
 *         }
 *     }
 *     tracks { playlist, cursor ->
 *         val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
 *         listOf(song).toFeedPage()
 *     }
 * }
 * ```
 *
 * @see EchoScope.playlists
 * @see PlaylistEditScope
 * @see PlaylistHandler
 */
@EchoDsl
public interface PlaylistFeatureScope<F : FeedItem> {
    /**
     * **Required.** Registers the playlist metadata loader. Set [Playlist.isEditable][dev.brahmkshatriya.echo.models.Playlist.isEditable] when the signed-in user owns it.
     *
     * ```kotlin
     * load { partial ->
     *     playlist(partial.id, partial.title) {
     *         description = "Chill instrumentals"
     *         isEditable = true
     *     }
     * }
     * ```
     *
     * @param loader Suspending callback returning the loaded [Playlist][dev.brahmkshatriya.echo.models.Playlist].
     */
    public fun load(loader: suspend (Playlist) -> Playlist)

    /**
     * **Required.** Registers the cursor-paginated playlist track list loader (`cursor = null` on page 1).
     *
     * ```kotlin
     * tracks { playlist, cursor ->
     *     val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
     *     listOf(song).toFeedPage()
     * }
     * ```
     *
     * @param loader Suspending callback returning a [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] of [Track][dev.brahmkshatriya.echo.models.Track] items.
     */
    public fun tracks(loader: suspend (playlist: Playlist, cursor: String?) -> FeedPage<Track>)

    /**
     * Registers an optional related feed shown beneath a playlist page using [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope]
     * ([page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional).
     *
     * ```kotlin
     * feed { playlist ->
     *     page { _, cursor ->
     *         val rec = track("t-2", "Recommended Track")
     *         val shelf = StandardFeedItem.TrackList(
     *             id = "recs",
     *             title = "Recommended",
     *             tracks = listOf(rec),
     *         )
     *         listOf(shelf).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param block Configuration block executed on [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] with the active [Playlist][dev.brahmkshatriya.echo.models.Playlist] (`page` required).
     */
    public fun feed(block: FeedScope<F>.(playlist: Playlist) -> Unit)

    /**
     * Registers optional playlist editing operations via [PlaylistEditScope][dev.brahmkshatriya.echo.dsl.PlaylistEditScope].
     *
     * - **Available inside:** [editablePlaylists][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editablePlaylists],
     *   [create][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.create], [delete][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.delete],
     *   [editMetadata][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editMetadata], [addTracks][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.addTracks],
     *   [removeTracks][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.removeTracks], [moveTrack][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.moveTrack],
     *   [editCover][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editCover], [editPrivacy][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editPrivacy],
     *   [onChanged][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.onChanged]
     *
     * @param block Configuration block executed on [PlaylistEditScope][dev.brahmkshatriya.echo.dsl.PlaylistEditScope].
     */
    public fun editing(block: PlaylistEditScope.() -> Unit)
}

/**
 * Configuration DSL inside `playlists { editing { ... } }` enabling user playlist management.
 *
 * ### Available inside `editing { ... }` (all optional; declare what your provider supports)
 * - **Core edit handlers** (registering any one of these 7 advertises [Capability.PlaylistEdit][dev.brahmkshatriya.echo.models.Capability.PlaylistEdit]; calling any unregistered one throws [EchoError.NotSupported][dev.brahmkshatriya.echo.models.EchoError.NotSupported]):
 *   [editablePlaylists][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editablePlaylists], [create][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.create], [delete][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.delete], [editMetadata][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editMetadata], [addTracks][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.addTracks], [removeTracks][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.removeTracks], [moveTrack][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.moveTrack]
 * - **Extras** (do not advertise [Capability.PlaylistEdit][dev.brahmkshatriya.echo.models.Capability.PlaylistEdit] by themselves):
 *   [editCover][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editCover] ([Capability.PlaylistEditCover][dev.brahmkshatriya.echo.models.Capability.PlaylistEditCover]), [editPrivacy][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.editPrivacy] ([Capability.PlaylistEditPrivacy][dev.brahmkshatriya.echo.models.Capability.PlaylistEditPrivacy]), [onChanged][dev.brahmkshatriya.echo.dsl.PlaylistEditScope.onChanged]
 *
 * ```kotlin
 * editing {
 *     editablePlaylists { track ->
 *         val pl = playlist("pl-1", "Favorites") { isEditable = true }
 *         listOf(pl to (track != null))
 *     }
 *     create { title, desc ->
 *         playlist("pl-new", title) {
 *             description = desc
 *             isEditable = true
 *         }
 *     }
 *     addTracks { pl, existing, index, newTracks ->
 *         // Insert newTracks at index
 *     }
 *     removeTracks { pl, existing, indices ->
 *         val removedIds = indices.map { existing[it].id }
 *         // Remove removedIds from pl
 *     }
 * }
 * ```
 *
 * @see dev.brahmkshatriya.echo.models.Playlist.isEditable
 */
@EchoDsl
public interface PlaylistEditScope {
    /**
     * Lists playlists owned/editable by the signed-in account.
     *
     * When `track` is non-null, return `(playlist, containsTrack)` pairs indicating whether `track`
     * is already present in each playlist (used in Echo's "Add to playlist" sheet).
     *
     * @param loader Suspending callback returning `(Playlist, containsTrack)` pairs.
     */
    public fun editablePlaylists(loader: suspend (track: Track?) -> List<Pair<Playlist, Boolean>>)

    /**
     * Creates a new user playlist with the given `title` and optional `description`.
     *
     * @param handler Suspending callback returning the newly created [Playlist][dev.brahmkshatriya.echo.models.Playlist].
     */
    public fun create(handler: suspend (title: String, description: String?) -> Playlist)

    /**
     * Deletes the specified user playlist.
     *
     * @param handler Suspending callback performing deletion.
     */
    public fun delete(handler: suspend (Playlist) -> Unit)

    /**
     * Updates a playlist's `title` and `description`.
     *
     * @param handler Suspending callback persisting metadata changes.
     */
    public fun editMetadata(handler: suspend (playlist: Playlist, title: String, description: String?) -> Unit)

    /**
     * Inserts `newTracks` into `playlist` at `index` relative to the current `existing` track list.
     *
     * @param handler Suspending callback adding tracks to the remote playlist.
     */
    public fun addTracks(handler: suspend (playlist: Playlist, existing: List<Track>, index: Int, newTracks: List<Track>) -> Unit)

    /**
     * Removes tracks at `indices` (0-based positions within `existing`) from `playlist`.
     *
     * @param handler Suspending callback removing tracks from the remote playlist.
     */
    public fun removeTracks(handler: suspend (playlist: Playlist, existing: List<Track>, indices: List<Int>) -> Unit)

    /**
     * Reorders a track inside `playlist` from `fromIndex` to `toIndex` within `existing`.
     *
     * @param handler Suspending callback persisting the track move.
     */
    public fun moveTrack(handler: suspend (playlist: Playlist, existing: List<Track>, fromIndex: Int, toIndex: Int) -> Unit)

    /**
     * Uploads or replaces a playlist's cover artwork (registers [Capability.PlaylistEditCover][dev.brahmkshatriya.echo.models.Capability.PlaylistEditCover]).
     *
     * @param handler Suspending callback accepting raw encoded image bytes and MIME type (e.g., `"image/jpeg"`).
     */
    public fun editCover(handler: suspend (playlist: Playlist, bytes: ByteArray, mimeType: String) -> Unit)

    /**
     * Toggles a playlist's public/private visibility (registers [Capability.PlaylistEditPrivacy][dev.brahmkshatriya.echo.models.Capability.PlaylistEditPrivacy]).
     *
     * @param handler Suspending callback updating privacy state.
     */
    public fun editPrivacy(handler: suspend (playlist: Playlist, isPrivate: Boolean) -> Unit)

    /**
     * Optional listener notified after a playlist has been edited by the user inside Echo.
     *
     * @param listener Suspending callback receiving the modified [Playlist][dev.brahmkshatriya.echo.models.Playlist].
     */
    public fun onChanged(listener: suspend (Playlist) -> Unit)
}

/**
 * Class-based handler alternative to `playlists { ... }`, passed to [EchoScope.playlists][dev.brahmkshatriya.echo.dsl.EchoScope.playlists].
 *
 * Advertises [Capability.PlaylistLoad][dev.brahmkshatriya.echo.models.Capability.PlaylistLoad] and [Capability.PlaylistTracks][dev.brahmkshatriya.echo.models.Capability.PlaylistTracks]. Implement
 * [PlaylistFeedHandler][dev.brahmkshatriya.echo.dsl.PlaylistFeedHandler] on the same class to also advertise [Capability.PlaylistFeed][dev.brahmkshatriya.echo.models.Capability.PlaylistFeed].
 * If you also need playlist editing, use the lambda DSL (`playlists { load { ... }; tracks { ... }; editing { ... } }`)
 * instead of [PlaylistHandler][dev.brahmkshatriya.echo.dsl.PlaylistHandler] (calling `playlists { ... }` replaces an earlier `playlists(handler)` registration).
 *
 * @see EchoScope.playlists
 * @see PlaylistFeatureScope
 */
public interface PlaylistHandler {
    /** Loads full metadata for [playlist]. */
    public suspend fun load(playlist: Playlist): Playlist

    /** Loads cursor-paginated [Track][dev.brahmkshatriya.echo.models.Track] entries belonging to [playlist]. */
    public suspend fun tracks(playlist: Playlist, cursor: String?): FeedPage<Track>
}

/**
 * Optional mixin for [PlaylistHandler][dev.brahmkshatriya.echo.dsl.PlaylistHandler] advertising [Capability.PlaylistFeed][dev.brahmkshatriya.echo.models.Capability.PlaylistFeed].
 *
 * @param F Feed item element type ([StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem] in Wasm extensions, [FeedItem][dev.brahmkshatriya.echo.models.FeedItem] in native Compose extensions).
 */
public interface PlaylistFeedHandler<out F : FeedItem> {
    /** Returns optional tabs for [playlist]'s related feed (empty by default). */
    public suspend fun feedTabs(playlist: Playlist): List<Tab> = emptyList()

    /** Loads related shelves for [playlist]. */
    public suspend fun feed(playlist: Playlist, tab: Tab?, cursor: String?): FeedPage<F>
}

/**
 * Capability configuration DSL for dynamic radio generation and radio track pagination (`radio { ... }`).
 *
 * ### Available inside `radio { ... }`
 * - **Required:**
 *   - [from][dev.brahmkshatriya.echo.dsl.RadioFeatureScope.from]: builds a [Radio][dev.brahmkshatriya.echo.models.Radio] station from a seed [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] and optional container `context`
 *   - [tracks][dev.brahmkshatriya.echo.dsl.RadioFeatureScope.tracks]: cursor-paginated [Track][dev.brahmkshatriya.echo.models.Track] list for the station (via [toFeedPage][dev.brahmkshatriya.echo.models.toFeedPage])
 *
 * ```kotlin
 * radio {
 *     from { item, _ ->
 *         radio("radio:${item.id}", "${item.title} Radio") {
 *             cover = item.cover
 *             extra("seed", item.id)
 *         }
 *     }
 *     tracks { station, cursor ->
 *         val seed = station.extras.getValue("seed")
 *         val song = track("t-2", "Similar to $seed")
 *         listOf(song).toFeedPage()
 *     }
 * }
 * ```
 *
 * @see EchoScope.radio
 * @see RadioHandler
 */
@EchoDsl
public interface RadioFeatureScope {
    /**
     * **Required.** Creates a [Radio][dev.brahmkshatriya.echo.models.Radio] station seeded from an [Actionable][dev.brahmkshatriya.echo.models.Actionable]
     * entity ([MediaItem][dev.brahmkshatriya.echo.models.MediaItem], [StandardFeedItem.Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category],
     * or [FeedRef][dev.brahmkshatriya.echo.models.FeedRef]) and optional container `context`.
     *
     * ```kotlin
     * from { item, _ ->
     *     radio("radio:${item.id}", "${item.title ?: item.id} Radio") {
     *         cover = (item as? MediaItem)?.cover
     *         extra("seed", item.id)
     *     }
     * }
     * ```
     *
     * @param generator Suspending callback building a [Radio][dev.brahmkshatriya.echo.models.Radio] from the seed entity and optional context.
     */
    public fun from(generator: suspend (item: Actionable, context: Actionable?) -> Radio)

    /**
     * **Required.** Loads cursor-paginated tracks for a generated [Radio][dev.brahmkshatriya.echo.models.Radio].
     *
     * ```kotlin
     * tracks { station, cursor ->
     *     val song = track("t-2", "Up Next") { artist("a-1", "Nova") }
     *     listOf(song).toFeedPage()
     * }
     * ```
     *
     * @param loader Suspending callback yielding [Track][dev.brahmkshatriya.echo.models.Track] pages for the station.
     */
    public fun tracks(loader: suspend (radio: Radio, cursor: String?) -> FeedPage<Track>)
}

/**
 * Class-based handler alternative to `radio { ... }`, passed to [EchoScope.radio][dev.brahmkshatriya.echo.dsl.EchoScope.radio].
 *
 * @see EchoScope.radio
 * @see RadioFeatureScope
 */
public interface RadioHandler {
    /** Generates a [Radio][dev.brahmkshatriya.echo.models.Radio] from [item] and optional container [context] (e.g., enclosing [Album][dev.brahmkshatriya.echo.models.Album] or [Playlist][dev.brahmkshatriya.echo.models.Playlist]). */
    public suspend fun from(item: Actionable, context: Actionable?): Radio

    /** Loads cursor-paginated [Track][dev.brahmkshatriya.echo.models.Track] entries for [radio]. */
    public suspend fun tracks(radio: Radio, cursor: String?): FeedPage<Track>
}

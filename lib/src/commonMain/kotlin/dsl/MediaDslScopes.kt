package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track

/**
 * Capability DSL for loading track metadata, resolving playable streams, chapters, and related
 * feeds ([EchoScope.tracks]).
 *
 * - **Required:** [load] (full [Track] metadata + [Streamable]s when [stream] is configured)
 * - **Optional:** [stream], [chapters], [feed]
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
 * @see Track
 * @see Streamable
 * @see StreamMedia
 * @see AlbumFeatureScope
 * @see ArtistFeatureScope
 * @see PlaylistFeatureScope
 * @see RadioFeatureScope
 */
@EchoDsl
public interface TrackFeatureScope : EchoServices {
    /**
     * **Required.** Resolves full track metadata (and attaches [Track.streamables] when [stream]
     * is configured).
     *
     * The input [Track] from feeds or search may only contain `id`, `title`, and `extras`. Echo
     * calls `load` before validating [Track.playability] and selecting a [Streamable] so stale
     * preview items can refresh availability and streams. See [TrackFeatureScope] and
     * [track][dev.brahmkshatriya.echo.models.track] for examples.
     */
    public fun load(loader: suspend (Track) -> Track)

    /**
     * **Optional.** Resolves a selected [Streamable] on a [Track] into a playable [StreamMedia]
     * ([StreamMedia.Http], [StreamMedia.LocalFile], [StreamMedia.Raw], [StreamMedia.Merged],
     * [StreamMedia.Subtitle], or [StreamMedia.BackgroundVideo]).
     *
     * See [TrackFeatureScope] and [StreamMedia] for examples.
     */
    public fun stream(resolver: suspend (Track, Streamable) -> StreamMedia)

    /**
     * **Optional.** Returns timestamped [Chapter] markers or sponsor/intro skip segments for a track.
     *
     * ```kotlin
     * chapters { _ ->
     *     listOf(
     *         Chapter("Intro", 0L, 15_000L, SkipBehavior.Skip),
     *         Chapter("Main Episode", 15_000L),
     *     )
     * }
     * ```
     *
     * @see Chapter
     * @see dev.brahmkshatriya.echo.models.SkipBehavior
     */
    public fun chapters(loader: suspend (Track) -> List<Chapter>)

    /**
     * **Optional.** Declares a related/up-next feed beneath the track screen on [FeedScope]
     * (`page` required, `tabs` optional). See [FeedScope] for an example.
     */
    public fun feed(block: FeedScope.(track: Track) -> Unit)
}

/**
 * Capability DSL for loading albums, album track lists, and optional related shelves
 * ([EchoScope.albums]).
 *
 * - **Required:** [load], [tracks]
 * - **Optional:** [feed]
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
 *     tracks { _, _ ->
 *         val song = track("t-1", "Intro") { albumOrderNumber = 1 }
 *         listOf(song).toFeedPage()
 *     }
 * }
 * ```
 *
 * @see EchoScope.albums
 * @see Album
 * @see TrackFeatureScope
 * @see ArtistFeatureScope
 * @see PlaylistFeatureScope
 * @see RadioFeatureScope
 */
@EchoDsl
public interface AlbumFeatureScope : EchoServices {
    /** **Required.** Resolves full [Album] metadata (input from feeds may only carry `id`/`title`/`extras`). See [AlbumFeatureScope]. */
    public fun load(loader: suspend (Album) -> Album)

    /** **Required.** Loads cursor-paginated [Track]s for an [Album] (`cursor = null` on page 1). See [AlbumFeatureScope]. */
    public fun tracks(loader: suspend (album: Album, cursor: String?) -> FeedPage<Track>)

    /** **Optional.** Related shelves beneath the album page on [FeedScope]. See [FeedScope]. */
    public fun feed(block: FeedScope.(album: Album) -> Unit)
}

/**
 * Capability DSL for loading artist profiles and artist discography/feed shelves
 * ([EchoScope.artists]).
 *
 * - **Required:** [load], [feed]
 *
 * ```kotlin
 * artists {
 *     load { partial ->
 *         artist(partial.id, partial.name) {
 *             bio = "Electronic producer."
 *             coverUrl("https://cdn.example.com/avatar.jpg")
 *             actions(ItemAction.Follow, ItemAction.Share)
 *         }
 *     }
 *     feed { _ ->
 *         tabs("popular" to "Popular", "albums" to "Albums")
 *         page { tab, _ ->
 *             val item = when (tab?.id) {
 *                 "albums" -> album("al-1", "Night Drive")
 *                 else -> track("t-1", "Midnight")
 *             }
 *             listOf(item).toMediaFeedPage()
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoScope.artists
 * @see Artist
 * @see FeedScope
 * @see TrackFeatureScope
 * @see AlbumFeatureScope
 * @see PlaylistFeatureScope
 * @see RadioFeatureScope
 */
@EchoDsl
public interface ArtistFeatureScope : EchoServices {
    /** **Required.** Resolves full [Artist] profile metadata (bio, banners, actions). See [ArtistFeatureScope]. */
    public fun load(loader: suspend (Artist) -> Artist)

    /** **Required.** Declares the artist feed (tracks, albums, related artists) on [FeedScope]. See [ArtistFeatureScope]. */
    public fun feed(block: FeedScope.(artist: Artist) -> Unit)
}

/**
 * Capability DSL for loading playlists, playlist tracks, optional related shelves, and playlist
 * editing ([EchoScope.playlists]).
 *
 * - **Required:** [load], [tracks]
 * - **Optional:** [feed], [editing] ([PlaylistEditScope])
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
 *     tracks { _, _ ->
 *         val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
 *         listOf(song).toFeedPage()
 *     }
 * }
 * ```
 *
 * @see EchoScope.playlists
 * @see PlaylistEditScope
 * @see Playlist
 * @see TrackFeatureScope
 * @see AlbumFeatureScope
 * @see ArtistFeatureScope
 * @see RadioFeatureScope
 */
@EchoDsl
public interface PlaylistFeatureScope : EchoServices {
    /** **Required.** Resolves full [Playlist] metadata (set [Playlist.isEditable] for user-owned playlists). See [PlaylistFeatureScope]. */
    public fun load(loader: suspend (Playlist) -> Playlist)

    /** **Required.** Loads cursor-paginated [Track]s for a [Playlist] (`cursor = null` on page 1). See [PlaylistFeatureScope]. */
    public fun tracks(loader: suspend (playlist: Playlist, cursor: String?) -> FeedPage<Track>)

    /** **Optional.** Related shelves beneath a playlist page on [FeedScope]. See [FeedScope]. */
    public fun feed(block: FeedScope.(playlist: Playlist) -> Unit)

    /** **Optional.** Registers user playlist creation and editing handlers ([PlaylistEditScope]). */
    public fun editing(block: PlaylistEditScope.() -> Unit)
}

/**
 * Configuration DSL inside `playlists { editing { ... } }` for user playlist management.
 *
 * - **Core edit handlers** (any one advertises [Capability.PlaylistEdit][dev.brahmkshatriya.echo.models.Capability.PlaylistEdit]):
 *   [editablePlaylists], [create], [delete], [editMetadata], [addTracks], [removeTracks], [moveTrack]
 * - **Extras:** [editCover] ([Capability.PlaylistEditCover][dev.brahmkshatriya.echo.models.Capability.PlaylistEditCover]),
 *   [editPrivacy] ([Capability.PlaylistEditPrivacy][dev.brahmkshatriya.echo.models.Capability.PlaylistEditPrivacy]), [onChanged]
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
 *     addTracks { pl, _, index, newTracks ->
 *         log.info("Added ${newTracks.size} track(s) to ${pl.id} at $index")
 *     }
 *     removeTracks { pl, existing, indices ->
 *         val removedIds = indices.map { existing[it].id }
 *         log.info("Removed $removedIds from ${pl.id}")
 *     }
 * }
 * ```
 *
 * @see PlaylistFeatureScope.editing
 * @see Playlist.isEditable
 */
@EchoDsl
public interface PlaylistEditScope : EchoServices {
    /** Lists user-editable playlists paired with whether `track` (if non-null) is already in each playlist. */
    public fun editablePlaylists(loader: suspend (track: Track?) -> List<Pair<Playlist, Boolean>>)

    /** Creates a new user playlist and returns the created [Playlist]. */
    public fun create(handler: suspend (title: String, description: String?) -> Playlist)

    /** Deletes the specified user playlist. */
    public fun delete(handler: suspend (Playlist) -> Unit)

    /** Updates a playlist's `title` and `description`. */
    public fun editMetadata(handler: suspend (playlist: Playlist, title: String, description: String?) -> Unit)

    /** Inserts `newTracks` into `playlist` at `index` relative to `existing`. */
    public fun addTracks(handler: suspend (playlist: Playlist, existing: List<Track>, index: Int, newTracks: List<Track>) -> Unit)

    /** Removes tracks at 0-based `indices` within `existing` from `playlist`. */
    public fun removeTracks(handler: suspend (playlist: Playlist, existing: List<Track>, indices: List<Int>) -> Unit)

    /** Moves a track in `playlist` from `fromIndex` to `toIndex` within `existing`. */
    public fun moveTrack(handler: suspend (playlist: Playlist, existing: List<Track>, fromIndex: Int, toIndex: Int) -> Unit)

    /** Replaces a playlist's cover artwork with encoded image `bytes` and `mimeType` (e.g. `"image/jpeg"`). */
    public fun editCover(handler: suspend (playlist: Playlist, bytes: ByteArray, mimeType: String) -> Unit)

    /** Updates a playlist's public/private visibility. */
    public fun editPrivacy(handler: suspend (playlist: Playlist, isPrivate: Boolean) -> Unit)

    /** Optional listener invoked after Echo edits a playlist. */
    public fun onChanged(listener: suspend (Playlist) -> Unit)
}

/**
 * Capability DSL for dynamic radio generation and radio track pagination ([EchoScope.radio]).
 *
 * - **Required:** [from] (builds a [Radio] from a seed [Actionable] and optional `context`),
 *   [tracks] (paginates [Track]s for that station)
 *
 * ```kotlin
 * radio {
 *     from { item, _ ->
 *         radio("radio:${item.id}", "${item.title ?: item.id} Radio") {
 *             cover = (item as? MediaItem)?.cover
 *             extra("seed", item.id)
 *         }
 *     }
 *     tracks { station, _ ->
 *         val seed = station.extras.getValue("seed")
 *         val song = track("t-2", "Similar to $seed")
 *         listOf(song).toFeedPage()
 *     }
 * }
 * ```
 *
 * @see EchoScope.radio
 * @see Radio
 * @see Actionable
 * @see TrackFeatureScope
 * @see AlbumFeatureScope
 * @see ArtistFeatureScope
 * @see PlaylistFeatureScope
 */
@EchoDsl
public interface RadioFeatureScope : EchoServices {
    /**
     * **Required.** Creates a [Radio] seeded from an [Actionable]
     * ([MediaItem][dev.brahmkshatriya.echo.models.MediaItem], [FeedItem.Category][dev.brahmkshatriya.echo.models.FeedItem.Category],
     * or [FeedRef][dev.brahmkshatriya.echo.models.FeedRef]) and optional container `context`.
     * See [RadioFeatureScope] for an example.
     */
    public fun from(generator: suspend (item: Actionable, context: Actionable?) -> Radio)

    /**
     * **Required.** Loads cursor-paginated [Track]s for a generated [Radio].
     * See [RadioFeatureScope] for an example.
     */
    public fun tracks(loader: suspend (radio: Radio, cursor: String?) -> FeedPage<Track>)
}

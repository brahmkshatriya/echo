package dev.brahmkshatriya.echo.models

import dev.brahmkshatriya.echo.EchoDsl
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Declares whether a [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] is AI-generated.
 */
@Serializable
public enum class AiGenerated {
    /** Not AI-generated / human-created (default). */
    @SerialName("no")
    No,

    /** Partially AI-generated (e.g., AI-assisted audio, vocals, artwork, or a collection mixing AI and human items). */
    @SerialName("partially")
    Partially,

    /** Fully AI-generated. */
    @SerialName("yes")
    Yes,
}

/**
 * Common contract shared by all playable/browseable media entities in Echo.
 *
 * ### Available media item types & DSL builders
 * - [Track][dev.brahmkshatriya.echo.models.Track] ([track][dev.brahmkshatriya.echo.models.track]): playable song, podcast episode, or video
 * - [Album][dev.brahmkshatriya.echo.models.Album] ([album][dev.brahmkshatriya.echo.models.album]): album, EP, single, show, or audiobook containing tracks
 * - [Artist][dev.brahmkshatriya.echo.models.Artist] ([artist][dev.brahmkshatriya.echo.models.artist]): artist, creator, or channel profile
 * - [Playlist][dev.brahmkshatriya.echo.models.Playlist] ([playlist][dev.brahmkshatriya.echo.models.playlist]): curated or editable user playlist
 * - [Radio][dev.brahmkshatriya.echo.models.Radio] ([radio][dev.brahmkshatriya.echo.models.radio]): dynamic station seeded from another [MediaItem][dev.brahmkshatriya.echo.models.MediaItem]
 *
 * ### Unloaded vs loaded items
 * Items returned inside feeds, search results, or album/playlist track listings may only populate
 * lightweight preview fields (sometimes as little as `id`, `title`, and `extras`). When the user
 * opens or plays an item, Echo passes that instance back to your `load` handler (`tracks { load { ... } }`,
 * `albums { load { ... } }`, `artists { load { ... } }`, `playlists { load { ... } }`), where [extras][dev.brahmkshatriya.echo.models.MediaItem.extras] can carry provider
 * tokens or cursor state needed to fetch full metadata without redundant lookups.
 */
@Serializable
public sealed interface MediaItem : Actionable {
    /** Unique identifier within the extension. */
    override val id: String

    /** Primary display title (for [Artist][dev.brahmkshatriya.echo.models.Artist], aliases `Artist.name`). */
    override val title: String

    /** Optional short secondary text displayed beneath [title][dev.brahmkshatriya.echo.models.MediaItem.title] (e.g., artist names, year, or count). */
    override val subtitle: String?

    /** Optional longer synopsis or editorial description (for [Artist][dev.brahmkshatriya.echo.models.Artist], aliases `Artist.bio`). */
    public val description: String?

    /** Optional square or portrait cover artwork. */
    public val cover: ImageSource?

    /** Optional backdrop/banner image used behind headers or player screens. */
    public val background: ImageSource?

    /** Whether the item contains explicit/mature content (`true` displays an Explicit badge). */
    public val isExplicit: Boolean

    /** Whether the item belongs privately to the signed-in account. */
    public val isPrivate: Boolean

    /** Whether the item is AI-generated ([AiGenerated.No][dev.brahmkshatriya.echo.models.AiGenerated.No], [AiGenerated.Partially][dev.brahmkshatriya.echo.models.AiGenerated.Partially], or [AiGenerated.Yes][dev.brahmkshatriya.echo.models.AiGenerated.Yes]). */
    public val aiGenerated: AiGenerated

    /**
     * Explicit UI action buttons enabled for this item (in addition to global capabilities;
     * defaults to `emptySet()` on all [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] types).
     *
     * @see ItemAction
     */
    override val actions: Set<ItemAction>

    /** Arbitrary opaque key-value metadata preserved across extension handler calls. */
    override val extras: Map<String, String>
}

/**
 * Common subtype for container media items that hold an ordered collection of tracks ([Album][dev.brahmkshatriya.echo.models.Album],
 * [Playlist][dev.brahmkshatriya.echo.models.Playlist], and [Radio][dev.brahmkshatriya.echo.models.Radio]).
 */
@Serializable
public sealed interface MediaList : MediaItem {
    /** Credited artists or curators/authors associated with this collection. */
    public val artists: List<Artist>

    /** Total number of tracks if known. */
    public val trackCount: Long?

    /** Total playback duration across all tracks in milliseconds, if known. */
    public val durationMs: Long?

    /** Release or creation date, if known. */
    public val date: PartialDate?

    /** Publisher, record label, or curator attribution string. */
    public val label: String?
}

/**
 * Playable audio or video track in Echo.
 *
 * When `tracks { stream { ... } }` is configured, populate [streamables][dev.brahmkshatriya.echo.models.Track.streamables] inside `tracks { load { ... } }`
 * with at least one [Streamable][dev.brahmkshatriya.echo.models.Streamable] entry for playable tracks so Echo can pass the selected
 * [Streamable][dev.brahmkshatriya.echo.models.Streamable] to `tracks { stream { ... } }` during playback. Metadata-only extensions without
 * `stream { ... }` may leave [streamables][dev.brahmkshatriya.echo.models.Track.streamables] empty.
 *
 * Prefer the [track][dev.brahmkshatriya.echo.models.track] builder DSL for concise construction:
 *
 * ```kotlin
 * val song = track("tr-1", "Midnight") {
 *     durationMs = 215_000L
 *     artist("ar-1", "Example Artist")
 *     cover = "https://cdn.example.com/cover.jpg".toImageSource()
 *     streamable(id = "mp3", quality = 320, label = "MP3 320k")
 *     actions(ItemAction.Play, ItemAction.Like, ItemAction.Share)
 * }
 * ```
 *
 * @property id Unique track identifier within the extension.
 * @property title Track title.
 * @property type Media presentation kind (defaults to [Type.Song][dev.brahmkshatriya.echo.models.Track.Type.Song]; also [Type.Podcast][dev.brahmkshatriya.echo.models.Track.Type.Podcast], [Type.VideoSong][dev.brahmkshatriya.echo.models.Track.Type.VideoSong],
 * [Type.Video][dev.brahmkshatriya.echo.models.Track.Type.Video], or [Type.HorizontalVideo][dev.brahmkshatriya.echo.models.Track.Type.HorizontalVideo]).
 * @property subtitle Optional short subtitle displayed under the title in lists.
 * @property description Optional track description or show notes.
 * @property cover Track cover artwork.
 * @property background Optional backdrop artwork displayed in full-screen player views.
 * @property artists Credited performing artists.
 * @property album Optional parent [Album][dev.brahmkshatriya.echo.models.Album] metadata.
 * @property durationMs Total track duration in milliseconds, if known.
 * @property playedDurationMs Optional resume/progress offset in milliseconds (useful for podcasts).
 * @property startMs Optional start playback position in milliseconds (for example timestamped track links, intros, or subtracks). When `> 0`, Echo starts fresh playback and restarts at this offset while still allowing free seeking anywhere in the track.
 * @property plays Optional stream/view count displayed in metadata views.
 * @property releaseDate Optional track release date.
 * @property genres Genre tags associated with the track.
 * @property isrc Optional International Standard Recording Code (used by lyrics/tracker matching).
 * @property albumDiscNumber Optional 1-based disc number within [album][dev.brahmkshatriya.echo.models.Track.album].
 * @property albumOrderNumber Optional 1-based track index within [album][dev.brahmkshatriya.echo.models.Track.album] (or within [albumDiscNumber][dev.brahmkshatriya.echo.models.Track.albumDiscNumber]).
 * @property playlistAddedDate Optional date when this track was added to the enclosing [Playlist][dev.brahmkshatriya.echo.models.Playlist].
 * @property playability Availability status controlling whether playback can start and why (defaults to [Playability.Playable][dev.brahmkshatriya.echo.models.Playability.Playable]). Checked by Echo both before calling `tracks { load { ... } }` and again on the returned [Track][dev.brahmkshatriya.echo.models.Track].
 * @property streamables Unloaded audio, video, subtitle, or background-video streams attached to this track.
 * @property isExplicit Whether the track contains explicit content.
 * @property isPrivate Whether the track is private to the user's account.
 * @property actions Enabled [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] flags for this track.
 * @property extras Arbitrary key-value state preserved across extension calls.
 * @property aiGenerated Whether the track is AI-generated (defaults to [AiGenerated.No][dev.brahmkshatriya.echo.models.AiGenerated.No]).
 * @see track
 * @see Streamable
 * @see dev.brahmkshatriya.echo.dsl.TrackFeatureScope
 */
@Serializable
public data class Track(
    override val id: String,
    override val title: String,
    public val type: Type = Type.Song,
    override val subtitle: String? = null,
    override val description: String? = null,
    override val cover: ImageSource? = null,
    override val background: ImageSource? = null,
    public val artists: List<Artist> = emptyList(),
    public val album: Album? = null,
    public val durationMs: Long? = null,
    public val playedDurationMs: Long? = null,
    public val plays: Long? = null,
    public val releaseDate: PartialDate? = null,
    public val genres: List<String> = emptyList(),
    public val isrc: String? = null,
    public val albumDiscNumber: Int? = null,
    public val albumOrderNumber: Int? = null,
    public val playlistAddedDate: PartialDate? = null,
    public val playability: Playability = Playability.Playable,
    public val streamables: List<Streamable> = emptyList(),
    override val isExplicit: Boolean = false,
    override val isPrivate: Boolean = false,
    override val actions: Set<ItemAction> = emptySet(),
    override val extras: Map<String, String> = emptyMap(),
    override val aiGenerated: AiGenerated = AiGenerated.No,
    public val startMs: Long? = null,
) : MediaItem {
    /** Classification controlling how Echo presents and plays a [Track][dev.brahmkshatriya.echo.models.Track]. */
    @Serializable
    public enum class Type {
        /** Standard audio music track. */
        Song,
        /** Spoken-word/podcast episode (may use [playedDurationMs][dev.brahmkshatriya.echo.models.Track.playedDurationMs] resume positions and chapters). */
        Podcast,
        /** Music video tied to a song. */
        VideoSong,
        /** General vertical/square video item. */
        Video,
        /** Landscape video oriented horizontally. */
        HorizontalVideo,
    }
}

/**
 * Album, EP, single, show, or audiobook release containing tracks loaded via `albums { ... }`.
 *
 * Prefer the [album][dev.brahmkshatriya.echo.models.album] builder DSL for concise construction:
 *
 * ```kotlin
 * val release = album("al-1", "Night Drive") {
 *     type = Album.Type.Ep
 *     artist("ar-1", "Example Artist")
 *     cover = "https://cdn.example.com/album.jpg".toImageSource()
 *     releaseDate = PartialDate(year = 2026, month = 5)
 *     trackCount = 5L
 * }
 * ```
 *
 * @property id Unique album identifier within the extension.
 * @property title Album title.
 * @property type Release classification (defaults to [Type.Album][dev.brahmkshatriya.echo.models.Album.Type.Album]).
 * @property subtitle Optional short subtitle displayed under the title.
 * @property description Optional editorial description or liner notes.
 * @property cover Album cover artwork.
 * @property background Optional header backdrop image.
 * @property artists Credited album artists.
 * @property trackCount Expected number of tracks, if known.
 * @property durationMs Total album duration in milliseconds, if known.
 * @property releaseDate Optional release date (exposed via [MediaList.date][dev.brahmkshatriya.echo.models.MediaList.date]).
 * @property label Optional record label or publisher.
 * @property isExplicit Whether the album is marked explicit.
 * @property isPrivate Whether the album is private.
 * @property actions Enabled [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] flags for this album.
 * @property extras Arbitrary provider metadata preserved across calls.
 * @property aiGenerated Whether the album is AI-generated (defaults to [AiGenerated.No][dev.brahmkshatriya.echo.models.AiGenerated.No]).
 * @see album
 * @see dev.brahmkshatriya.echo.dsl.AlbumFeatureScope
 */
@Serializable
public data class Album(
    override val id: String,
    override val title: String,
    public val type: Type = Type.Album,
    override val subtitle: String? = null,
    override val description: String? = null,
    override val cover: ImageSource? = null,
    override val background: ImageSource? = null,
    override val artists: List<Artist> = emptyList(),
    override val trackCount: Long? = null,
    override val durationMs: Long? = null,
    public val releaseDate: PartialDate? = null,
    override val label: String? = null,
    override val isExplicit: Boolean = false,
    override val isPrivate: Boolean = false,
    override val actions: Set<ItemAction> = emptySet(),
    override val extras: Map<String, String> = emptyMap(),
    override val aiGenerated: AiGenerated = AiGenerated.No,
) : MediaList {
    override val date: PartialDate?
        get() = releaseDate

    /** Release format category displayed alongside [Album][dev.brahmkshatriya.echo.models.Album.Type.Album] metadata. */
    @Serializable
    public enum class Type {
        /** Full-length studio album. */
        Album,
        /** Single release (typically 1–3 tracks). */
        Single,
        /** Extended play (EP) release. */
        Ep,
        /** Compilation or greatest-hits release. */
        Compilation,
        /** Live concert recording. */
        Live,
        /** Podcast or episodic show series. */
        Show,
        /** Spoken/digital book release. */
        Book,
        /** Narrated audiobook release. */
        Audiobook,
        /** Film, TV, or game soundtrack release. */
        Soundtrack,
    }
}

/**
 * Artist, creator, or channel profile loaded via `artists { ... }`.
 *
 * Prefer the [artist][dev.brahmkshatriya.echo.models.artist] builder DSL for concise construction:
 *
 * ```kotlin
 * val creator = artist("ar-1", "Example Artist") {
 *     subtitle = "1.2M followers"
 *     bio = "Electronic producer from Tokyo."
 *     cover = "https://cdn.example.com/avatar.jpg".toImageSource()
 *     actions(ItemAction.Follow, ItemAction.Share)
 * }
 * ```
 *
 * @property id Unique artist identifier within the extension.
 * @property name Artist display name (exposed as [MediaItem.title][dev.brahmkshatriya.echo.models.MediaItem.title]).
 * @property subtitle Optional short caption (for example monthly listeners or follower count).
 * @property bio Optional artist biography (exposed as [MediaItem.description][dev.brahmkshatriya.echo.models.MediaItem.description]).
 * @property cover Artist avatar/portrait artwork.
 * @property background Optional backdrop image.
 * @property banners Additional wide banner images shown in artist header galleries.
 * @property isExplicit Whether the artist profile is flagged explicit.
 * @property isPrivate Whether the profile is private.
 * @property actions Enabled [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] flags (such as [ItemAction.Follow][dev.brahmkshatriya.echo.models.ItemAction.Follow]).
 * @property extras Arbitrary provider metadata preserved across calls.
 * @property aiGenerated Whether the artist is AI-generated (defaults to [AiGenerated.No][dev.brahmkshatriya.echo.models.AiGenerated.No]).
 * @see artist
 * @see dev.brahmkshatriya.echo.dsl.ArtistFeatureScope
 */
@Serializable
public data class Artist(
    override val id: String,
    public val name: String,
    override val subtitle: String? = null,
    public val bio: String? = null,
    override val cover: ImageSource? = null,
    override val background: ImageSource? = null,
    public val banners: List<ImageSource> = emptyList(),
    override val isExplicit: Boolean = false,
    override val isPrivate: Boolean = false,
    override val actions: Set<ItemAction> = emptySet(),
    override val extras: Map<String, String> = emptyMap(),
    override val aiGenerated: AiGenerated = AiGenerated.No,
) : MediaItem {
    override val title: String
        get() = name

    override val description: String?
        get() = bio
}

/**
 * Curated or user-owned playlist loaded and optionally edited via `playlists { ... }`.
 *
 * Prefer the [playlist][dev.brahmkshatriya.echo.models.playlist] builder DSL for concise construction:
 *
 * ```kotlin
 * val mix = playlist("pl-1", "Late Night Coding") {
 *     description = "Chill instrumentals"
 *     author("ar-1", "Echo Curator")
 *     cover = "https://cdn.example.com/playlist.jpg".toImageSource()
 *     isEditable = true
 *     trackCount = 24L
 * }
 * ```
 *
 * @property id Unique playlist identifier within the extension.
 * @property title Playlist title.
 * @property subtitle Optional short caption (for example owner name or track count).
 * @property description Optional playlist description.
 * @property cover Playlist cover artwork.
 * @property background Optional backdrop image.
 * @property artists Curators or authors of the playlist (also readable via [authors][dev.brahmkshatriya.echo.models.Playlist.authors]; use `artists = ...` in [copy][dev.brahmkshatriya.echo.models.Playlist.copy] and `authors`/`author(...)` inside [PlaylistBuilder][dev.brahmkshatriya.echo.models.PlaylistBuilder]).
 * @property isEditable Whether the current user can modify this playlist through `playlists { editing { ... } }`.
 * @property isPrivate Whether the playlist is private to its owner.
 * @property trackCount Expected track count, if known.
 * @property durationMs Total playlist duration in milliseconds, if known.
 * @property creationDate Optional creation date (exposed via [MediaList.date][dev.brahmkshatriya.echo.models.MediaList.date]).
 * @property label Optional curator/editorial label.
 * @property isExplicit Whether the playlist contains explicit metadata.
 * @property actions Enabled [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] flags for this playlist.
 * @property extras Arbitrary provider metadata preserved across calls.
 * @property aiGenerated Whether the playlist is AI-generated (defaults to [AiGenerated.No][dev.brahmkshatriya.echo.models.AiGenerated.No]).
 * @see playlist
 * @see dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope
 */
@Serializable
public data class Playlist(
    override val id: String,
    override val title: String,
    override val subtitle: String? = null,
    override val description: String? = null,
    override val cover: ImageSource? = null,
    override val background: ImageSource? = null,
    override val artists: List<Artist> = emptyList(),
    public val isEditable: Boolean = false,
    override val isPrivate: Boolean = false,
    override val trackCount: Long? = null,
    override val durationMs: Long? = null,
    public val creationDate: PartialDate? = null,
    override val label: String? = null,
    override val isExplicit: Boolean = false,
    override val actions: Set<ItemAction> = emptySet(),
    override val extras: Map<String, String> = emptyMap(),
    override val aiGenerated: AiGenerated = AiGenerated.No,
) : MediaList {
    /** Alias for [artists][dev.brahmkshatriya.echo.models.Playlist.artists] representing playlist authors/curators. */
    public val authors: List<Artist>
        get() = artists

    override val date: PartialDate?
        get() = creationDate
}

/**
 * Dynamic radio or algorithmic station created via `radio { ... }`.
 *
 * Prefer the [radio][dev.brahmkshatriya.echo.models.radio] builder DSL for concise construction:
 *
 * ```kotlin
 * val station = radio("radio:tr-1", "Midnight Radio") {
 *     subtitle = "Based on Midnight"
 *     cover = "https://cdn.example.com/cover.jpg".toImageSource()
 *     extra("seedTrackId", "tr-1")
 * }
 * ```
 *
 * @property id Unique radio identifier within the extension.
 * @property title Radio station title.
 * @property subtitle Optional secondary description.
 * @property description Optional longer description.
 * @property cover Station artwork.
 * @property background Optional backdrop image.
 * @property artists Seed or featured artists associated with the radio (also readable via [authors][dev.brahmkshatriya.echo.models.Radio.authors]; use `artists = ...` in [copy][dev.brahmkshatriya.echo.models.Radio.copy] and `authors`/`author(...)` inside [RadioBuilder][dev.brahmkshatriya.echo.models.RadioBuilder]).
 * @property trackCount Optional expected track count if bounded.
 * @property durationMs Optional total duration in milliseconds.
 * @property date Optional station generation/update date.
 * @property label Optional attribution label.
 * @property isExplicit Whether the station contains explicit metadata.
 * @property isPrivate Whether the station is private.
 * @property actions Enabled [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] flags for this radio.
 * @property extras Arbitrary provider metadata preserved across `radio { tracks { ... } }`.
 * @property aiGenerated Whether the radio is AI-generated (defaults to [AiGenerated.No][dev.brahmkshatriya.echo.models.AiGenerated.No]).
 * @see radio
 * @see dev.brahmkshatriya.echo.dsl.EchoScope.radio
 */
@Serializable
public data class Radio(
    override val id: String,
    override val title: String,
    override val subtitle: String? = null,
    override val description: String? = null,
    override val cover: ImageSource? = null,
    override val background: ImageSource? = null,
    override val artists: List<Artist> = emptyList(),
    override val trackCount: Long? = null,
    override val durationMs: Long? = null,
    override val date: PartialDate? = null,
    override val label: String? = null,
    override val isExplicit: Boolean = false,
    override val isPrivate: Boolean = false,
    override val actions: Set<ItemAction> = emptySet(),
    override val extras: Map<String, String> = emptyMap(),
    override val aiGenerated: AiGenerated = AiGenerated.No,
) : MediaList {
    /** Alias for [artists][dev.brahmkshatriya.echo.models.Radio.artists] representing radio creators or seed artists. */
    public val authors: List<Artist>
        get() = artists
}

/**
 * Shared DSL builder base for all [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] builders.
 */
@EchoDsl
public abstract class MediaItemBuilder {
    /** Short secondary caption ([MediaItem.subtitle][dev.brahmkshatriya.echo.models.MediaItem.subtitle]). */
    public var subtitle: String? = null

    /** Cover artwork ([MediaItem.cover][dev.brahmkshatriya.echo.models.MediaItem.cover]). */
    public var cover: ImageSource? = null

    /** Backdrop artwork ([MediaItem.background][dev.brahmkshatriya.echo.models.MediaItem.background]). */
    public var background: ImageSource? = null

    /** Explicit content flag ([MediaItem.isExplicit][dev.brahmkshatriya.echo.models.MediaItem.isExplicit]). */
    public var isExplicit: Boolean = false

    /** Private visibility flag ([MediaItem.isPrivate][dev.brahmkshatriya.echo.models.MediaItem.isPrivate]). */
    public var isPrivate: Boolean = false

    /** AI-generated indicator ([MediaItem.aiGenerated][dev.brahmkshatriya.echo.models.MediaItem.aiGenerated]). */
    public var aiGenerated: AiGenerated = AiGenerated.No

    private val actionSet = linkedSetOf<ItemAction>()
    private val extraMap = linkedMapOf<String, String>()

    /** Sets [cover][dev.brahmkshatriya.echo.models.MediaItemBuilder.cover] to an [ImageSource.Url][dev.brahmkshatriya.echo.models.ImageSource.Url]. */
    public fun coverUrl(url: String, headers: Map<String, String> = emptyMap(), crop: Boolean = false) {
        cover = ImageSource.Url(url, headers, crop)
    }

    /** Adds enabled [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] flags for this item. */
    public fun actions(vararg values: ItemAction) {
        actionSet += values
    }

    /** Populates provider metadata entries in [MediaItem.extras][dev.brahmkshatriya.echo.models.MediaItem.extras]. */
    public fun extras(block: MutableMap<String, String>.() -> Unit) {
        extraMap.apply(block)
    }

    /** Inserts a single key-value pair into [MediaItem.extras][dev.brahmkshatriya.echo.models.MediaItem.extras]. */
    public fun extra(key: String, value: String) {
        extraMap[key] = value
    }

    protected fun buildActions(): Set<ItemAction> = actionSet.toSet()

    protected fun buildExtras(): Map<String, String> = extraMap.toMap()
}

/**
 * Shared DSL builder base for container [MediaList][dev.brahmkshatriya.echo.models.MediaList] builders
 * ([AlbumBuilder], [PlaylistBuilder], and [RadioBuilder]).
 */
@EchoDsl
public abstract class MediaListBuilder : MediaItemBuilder() {
    private val artistList = mutableListOf<Artist>()

    /** Long description ([MediaItem.description][dev.brahmkshatriya.echo.models.MediaItem.description]). */
    public var description: String? = null

    /** Credited artists or curators ([MediaList.artists][dev.brahmkshatriya.echo.models.MediaList.artists]). */
    public var artists: List<Artist>
        get() = artistList.toList()
        set(value) {
            artistList.clear()
            artistList += value
        }

    /** Expected track count ([MediaList.trackCount][dev.brahmkshatriya.echo.models.MediaList.trackCount]). */
    public var trackCount: Long? = null

    /** Total duration in milliseconds ([MediaList.durationMs][dev.brahmkshatriya.echo.models.MediaList.durationMs]). */
    public var durationMs: Long? = null

    /** Publisher, record label, or attribution label ([MediaList.label][dev.brahmkshatriya.echo.models.MediaList.label]). */
    public var label: String? = null

    /** Appends an [Artist][dev.brahmkshatriya.echo.models.Artist] constructed via [ArtistBuilder][dev.brahmkshatriya.echo.models.ArtistBuilder]. */
    public fun artist(id: String, name: String, block: ArtistBuilder.() -> Unit = {}) {
        artistList += dev.brahmkshatriya.echo.models.artist(id, name, block)
    }

    protected fun buildArtists(): List<Artist> = artistList.toList()
}

/**
 * Type-safe DSL builder backing [track][dev.brahmkshatriya.echo.models.track].
 */
@EchoDsl
public class TrackBuilder(
    private val id: String,
    private val title: String,
) : MediaItemBuilder() {
    private val artistList = mutableListOf<Artist>()
    private val streamableList = mutableListOf<Streamable>()

    /** Track format/category ([Track.type][dev.brahmkshatriya.echo.models.Track.type]). */
    public var type: Track.Type = Track.Type.Song
    /** Long description or notes ([Track.description][dev.brahmkshatriya.echo.models.Track.description]). */
    public var description: String? = null
    /** Credited artists ([Track.artists][dev.brahmkshatriya.echo.models.Track.artists]). */
    public var artists: List<Artist>
        get() = artistList.toList()
        set(value) {
            artistList.clear()
            artistList += value
        }
    /** Parent album ([Track.album][dev.brahmkshatriya.echo.models.Track.album]). */
    public var album: Album? = null
    /** Duration in milliseconds ([Track.durationMs][dev.brahmkshatriya.echo.models.Track.durationMs]). */
    public var durationMs: Long? = null
    /** Playback progress offset in milliseconds ([Track.playedDurationMs][dev.brahmkshatriya.echo.models.Track.playedDurationMs]). */
    public var playedDurationMs: Long? = null
    /** Optional start playback position in milliseconds ([Track.startMs][dev.brahmkshatriya.echo.models.Track.startMs]). */
    public var startMs: Long? = null
    /** Play/view count ([Track.plays][dev.brahmkshatriya.echo.models.Track.plays]). */
    public var plays: Long? = null
    /** Release date ([Track.releaseDate][dev.brahmkshatriya.echo.models.Track.releaseDate]). */
    public var releaseDate: PartialDate? = null
    /** Genre tags ([Track.genres][dev.brahmkshatriya.echo.models.Track.genres]). */
    public var genres: List<String> = emptyList()
    /** ISRC code ([Track.isrc][dev.brahmkshatriya.echo.models.Track.isrc]). */
    public var isrc: String? = null
    /** 1-based disc index ([Track.albumDiscNumber][dev.brahmkshatriya.echo.models.Track.albumDiscNumber]). */
    public var albumDiscNumber: Int? = null
    /** 1-based track index ([Track.albumOrderNumber][dev.brahmkshatriya.echo.models.Track.albumOrderNumber]). */
    public var albumOrderNumber: Int? = null
    /** Date added to a playlist ([Track.playlistAddedDate][dev.brahmkshatriya.echo.models.Track.playlistAddedDate]). */
    public var playlistAddedDate: PartialDate? = null
    /** Availability status ([Track.playability][dev.brahmkshatriya.echo.models.Track.playability]). */
    public var playability: Playability = Playability.Playable

    /** Appends an [Artist][dev.brahmkshatriya.echo.models.Artist] constructed via [ArtistBuilder][dev.brahmkshatriya.echo.models.ArtistBuilder]. */
    public fun artist(id: String, name: String, block: ArtistBuilder.() -> Unit = {}) {
        artistList += dev.brahmkshatriya.echo.models.artist(id, name, block)
    }

    /** Appends an unloaded [Streamable][dev.brahmkshatriya.echo.models.Streamable] descriptor to this track. */
    public fun streamable(
        id: String,
        kind: Streamable.Kind = Streamable.Kind.Audio,
        quality: Int = 0,
        label: String? = null,
        mimeType: String? = null,
        bitrate: Int? = null,
        sampleRate: Int? = null,
        extras: Map<String, String> = emptyMap(),
    ) {
        streamableList += Streamable(id, kind, quality, label, mimeType, bitrate, sampleRate, extras)
    }

    /** Appends multiple [Streamable][dev.brahmkshatriya.echo.models.Streamable] entries to this track. */
    public fun streamables(items: Iterable<Streamable>) {
        streamableList += items
    }

    internal fun build(): Track = Track(
        id = id,
        title = title,
        type = type,
        subtitle = subtitle,
        description = description,
        cover = cover,
        background = background,
        artists = artistList.toList(),
        album = album,
        durationMs = durationMs,
        playedDurationMs = playedDurationMs,
        plays = plays,
        releaseDate = releaseDate,
        genres = genres,
        isrc = isrc,
        albumDiscNumber = albumDiscNumber,
        albumOrderNumber = albumOrderNumber,
        playlistAddedDate = playlistAddedDate,
        playability = playability,
        streamables = streamableList.toList(),
        isExplicit = isExplicit,
        isPrivate = isPrivate,
        actions = buildActions(),
        extras = buildExtras(),
        aiGenerated = aiGenerated,
        startMs = startMs,
    )
}

/**
 * Type-safe DSL builder backing [album][dev.brahmkshatriya.echo.models.album].
 */
@EchoDsl
public class AlbumBuilder(
    private val id: String,
    private val title: String,
) : MediaListBuilder() {
    /** Release classification ([Album.type][dev.brahmkshatriya.echo.models.Album.type]). */
    public var type: Album.Type = Album.Type.Album
    /** Release date ([Album.releaseDate][dev.brahmkshatriya.echo.models.Album.releaseDate]). */
    public var releaseDate: PartialDate? = null

    internal fun build(): Album = Album(
        id = id,
        title = title,
        type = type,
        subtitle = subtitle,
        description = description,
        cover = cover,
        background = background,
        artists = buildArtists(),
        trackCount = trackCount,
        durationMs = durationMs,
        releaseDate = releaseDate,
        label = label,
        isExplicit = isExplicit,
        isPrivate = isPrivate,
        actions = buildActions(),
        extras = buildExtras(),
        aiGenerated = aiGenerated,
    )
}

/**
 * Type-safe DSL builder backing [artist][dev.brahmkshatriya.echo.models.artist].
 */
@EchoDsl
public class ArtistBuilder(
    private val id: String,
    private val name: String,
) : MediaItemBuilder() {
    /** Artist biography ([Artist.bio][dev.brahmkshatriya.echo.models.Artist.bio]). */
    public var bio: String? = null
    /** Wide header banner images ([Artist.banners][dev.brahmkshatriya.echo.models.Artist.banners]). */
    public var banners: List<ImageSource> = emptyList()

    internal fun build(): Artist = Artist(
        id = id,
        name = name,
        subtitle = subtitle,
        bio = bio,
        cover = cover,
        background = background,
        banners = banners,
        isExplicit = isExplicit,
        isPrivate = isPrivate,
        actions = buildActions(),
        extras = buildExtras(),
        aiGenerated = aiGenerated,
    )
}

/**
 * Type-safe DSL builder backing [playlist][dev.brahmkshatriya.echo.models.playlist].
 */
@EchoDsl
public class PlaylistBuilder(
    private val id: String,
    private val title: String,
) : MediaListBuilder() {
    /** Alias for [artists][dev.brahmkshatriya.echo.models.MediaListBuilder.artists] representing playlist authors/curators. */
    public var authors: List<Artist>
        get() = artists
        set(value) {
            artists = value
        }
    /** Whether the signed-in user can edit this playlist ([Playlist.isEditable][dev.brahmkshatriya.echo.models.Playlist.isEditable]). */
    public var isEditable: Boolean = false
    /** Playlist creation date ([Playlist.creationDate][dev.brahmkshatriya.echo.models.Playlist.creationDate]). */
    public var creationDate: PartialDate? = null

    /** Appends an author [Artist][dev.brahmkshatriya.echo.models.Artist] constructed via [ArtistBuilder][dev.brahmkshatriya.echo.models.ArtistBuilder]. */
    public fun author(id: String, name: String, block: ArtistBuilder.() -> Unit = {}) {
        artist(id, name, block)
    }

    internal fun build(): Playlist = Playlist(
        id = id,
        title = title,
        subtitle = subtitle,
        description = description,
        cover = cover,
        background = background,
        artists = buildArtists(),
        isEditable = isEditable,
        isPrivate = isPrivate,
        trackCount = trackCount,
        durationMs = durationMs,
        creationDate = creationDate,
        label = label,
        isExplicit = isExplicit,
        actions = buildActions(),
        extras = buildExtras(),
        aiGenerated = aiGenerated,
    )
}

/**
 * Type-safe DSL builder backing [radio][dev.brahmkshatriya.echo.models.radio].
 */
@EchoDsl
public class RadioBuilder(
    private val id: String,
    private val title: String,
) : MediaListBuilder() {
    /** Alias for [artists][dev.brahmkshatriya.echo.models.MediaListBuilder.artists] representing radio creators or seed artists. */
    public var authors: List<Artist>
        get() = artists
        set(value) {
            artists = value
        }
    /** Optional date ([Radio.date][dev.brahmkshatriya.echo.models.Radio.date]). */
    public var date: PartialDate? = null

    /** Appends an author [Artist][dev.brahmkshatriya.echo.models.Artist] constructed via [ArtistBuilder][dev.brahmkshatriya.echo.models.ArtistBuilder]. */
    public fun author(id: String, name: String, block: ArtistBuilder.() -> Unit = {}) {
        artist(id, name, block)
    }

    internal fun build(): Radio = Radio(
        id = id,
        title = title,
        subtitle = subtitle,
        description = description,
        cover = cover,
        background = background,
        artists = buildArtists(),
        trackCount = trackCount,
        durationMs = durationMs,
        date = date,
        label = label,
        isExplicit = isExplicit,
        isPrivate = isPrivate,
        actions = buildActions(),
        extras = buildExtras(),
        aiGenerated = aiGenerated,
    )
}

/**
 * DSL helper for constructing a [Track][dev.brahmkshatriya.echo.models.Track].
 *
 * ```kotlin
 * val item = track("tr-1", "Midnight") {
 *     durationMs = 215_000L
 *     artist("ar-1", "Example Artist")
 *     coverUrl("https://cdn.example.com/cover.jpg")
 *     streamable(id = "mp3", quality = 320, label = "MP3 320k")
 * }
 * ```
 *
 * @param id Unique track identifier.
 * @param title Track title.
 * @param block Configuration block executed on [TrackBuilder][dev.brahmkshatriya.echo.models.TrackBuilder].
 * @return Constructed [Track][dev.brahmkshatriya.echo.models.Track].
 */
public fun track(id: String, title: String, block: TrackBuilder.() -> Unit = {}): Track =
    TrackBuilder(id, title).apply(block).build()

/**
 * DSL helper for constructing an [Album][dev.brahmkshatriya.echo.models.Album].
 *
 * ```kotlin
 * val item = album("al-1", "Night Drive") {
 *     type = Album.Type.Ep
 *     artist("ar-1", "Example Artist")
 *     coverUrl("https://cdn.example.com/album.jpg")
 *     releaseDate = PartialDate(2026, 5)
 *     trackCount = 5L
 * }
 * ```
 *
 * @param id Unique album identifier.
 * @param title Album title.
 * @param block Configuration block executed on [AlbumBuilder][dev.brahmkshatriya.echo.models.AlbumBuilder].
 * @return Constructed [Album][dev.brahmkshatriya.echo.models.Album].
 */
public fun album(id: String, title: String, block: AlbumBuilder.() -> Unit = {}): Album =
    AlbumBuilder(id, title).apply(block).build()

/**
 * DSL helper for constructing an [Artist][dev.brahmkshatriya.echo.models.Artist].
 *
 * ```kotlin
 * val item = artist("ar-1", "Example Artist") {
 *     subtitle = "1.2M followers"
 *     bio = "Electronic producer."
 *     coverUrl("https://cdn.example.com/avatar.jpg")
 *     actions(ItemAction.Follow, ItemAction.Share)
 * }
 * ```
 *
 * @param id Unique artist identifier.
 * @param name Artist display name.
 * @param block Configuration block executed on [ArtistBuilder][dev.brahmkshatriya.echo.models.ArtistBuilder].
 * @return Constructed [Artist][dev.brahmkshatriya.echo.models.Artist].
 */
public fun artist(id: String, name: String, block: ArtistBuilder.() -> Unit = {}): Artist =
    ArtistBuilder(id, name).apply(block).build()

/**
 * DSL helper for constructing a [Playlist][dev.brahmkshatriya.echo.models.Playlist].
 *
 * ```kotlin
 * val item = playlist("pl-1", "Late Night Coding") {
 *     description = "Chill instrumentals"
 *     author("ar-1", "Echo Curator")
 *     coverUrl("https://cdn.example.com/playlist.jpg")
 *     isEditable = true
 * }
 * ```
 *
 * @param id Unique playlist identifier.
 * @param title Playlist title.
 * @param block Configuration block executed on [PlaylistBuilder][dev.brahmkshatriya.echo.models.PlaylistBuilder].
 * @return Constructed [Playlist][dev.brahmkshatriya.echo.models.Playlist].
 */
public fun playlist(id: String, title: String, block: PlaylistBuilder.() -> Unit = {}): Playlist =
    PlaylistBuilder(id, title).apply(block).build()

/**
 * DSL helper for constructing a [Radio][dev.brahmkshatriya.echo.models.Radio].
 *
 * ```kotlin
 * val item = radio("radio:tr-1", "Midnight Radio") {
 *     coverUrl("https://cdn.example.com/cover.jpg")
 *     extra("seedTrackId", "tr-1")
 * }
 * ```
 *
 * @param id Unique radio identifier.
 * @param title Station title.
 * @param block Configuration block executed on [RadioBuilder][dev.brahmkshatriya.echo.models.RadioBuilder].
 * @return Constructed [Radio][dev.brahmkshatriya.echo.models.Radio].
 */
public fun radio(id: String, title: String, block: RadioBuilder.() -> Unit = {}): Radio =
    RadioBuilder(id, title).apply(block).build()

package dev.brahmkshatriya.echo.models

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonClassDiscriminator

/**
 * Selectable category tab displayed at the top of a feed or search page.
 * Register via [FeedScope.tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] or dynamically on [FeedPage.tabs].
 *
 * @property id Stable identifier passed back to feed/search page loaders when selected.
 * @property title User-visible label displayed for the tab.
 * @property extras Arbitrary provider key-value metadata preserved across selection callbacks.
 * @see dev.brahmkshatriya.echo.dsl.FeedScope.tabs
 */
@Serializable
public data class Tab(
    public val id: String,
    public val title: String,
    public val extras: Map<String, String> = emptyMap(),
)

/**
 * Structured in-feed search, sort, and filter query attached to [FeedRef.query] when Echo invokes
 * `feeds { feed { ref -> ... } }` for custom feed controls declared in [FeedButtons].
 *
 * See [DynamicFeedsScope][dev.brahmkshatriya.echo.dsl.DynamicFeedsScope] and [FeedButtons] for examples.
 *
 * @property search Active search text entered by the user, or `null` when inactive.
 * @property sortId Selected [FeedSortOption.id], or `null` for default sort order.
 * @property isReversed Whether the selected (or default) sort order is reversed.
 * @property filters Map from [FeedFilterGroup.id] to included option IDs (or `[TOGGLE_TRUE]`).
 * @property excludedFilters Map from [FeedFilterGroup.id] to excluded option IDs (tri-state multi-select).
 * @see FeedButtons
 * @see FeedRef
 * @see dev.brahmkshatriya.echo.dsl.DynamicFeedsScope
 */
@Serializable
public data class FeedQuery(
    public val search: String? = null,
    public val sortId: String? = null,
    public val isReversed: Boolean = false,
    public val filters: Map<String, List<String>> = emptyMap(),
    public val excludedFilters: Map<String, List<String>> = emptyMap(),
) {
    /** Returns the first included option ID for [groupId] (convenience for single-select groups). */
    public fun filter(groupId: String): String? = filters[groupId]?.firstOrNull()

    /** Returns all included option IDs for [groupId] (convenience for multi-select groups). */
    public fun filters(groupId: String): List<String> = filters[groupId].orEmpty()

    /** Returns all excluded option IDs for [groupId] (for tri-state multi-select groups). */
    public fun excludedFilters(groupId: String): List<String> = excludedFilters[groupId].orEmpty()

    /** Returns `true` when toggle group [groupId] is enabled. */
    public fun isToggled(groupId: String): Boolean = filters[groupId]?.contains(TOGGLE_TRUE) == true

    /** Whether no search text, sort override, reverse flag, or filter selection is active. */
    public val isEmpty: Boolean
        get() = search.isNullOrBlank() &&
            sortId == null &&
            !isReversed &&
            filters.values.all { it.isEmpty() } &&
            excludedFilters.values.all { it.isEmpty() }

    public companion object {
        /** Sentinel value stored in [filters] when a [FeedFilterGroup.Toggle] is enabled. */
        public const val TOGGLE_TRUE: String = "true"
    }
}

/**
 * Serializable pointer to a dynamic child feed resolved via `feeds { feed { ref -> ... } }`.
 *
 * Attach to [FeedItem.Section.more], [FeedItem.Category.feed], [FeedButtons.customFeed],
 * or [FeedButtons.customTracks].
 * See [DynamicFeedsScope][dev.brahmkshatriya.echo.dsl.DynamicFeedsScope] and [FeedItem] for examples.
 *
 * @property id Extension-defined feed identifier (e.g., `"trending"` or `"genre:electronic"`).
 * @property title Optional header title for the opened child feed screen.
 * @property subtitle Optional header subtitle beneath [title].
 * @property extras Arbitrary key-value state preserved across `feeds { ... }` and action calls.
 * @property query Optional active search/sort/filter [FeedQuery] populated during custom feed queries.
 * @property cover Optional artwork associated with this feed.
 * @property actions Explicit [ItemAction] affordances (e.g., `Play`, `Share`, `Save`).
 * @see dev.brahmkshatriya.echo.dsl.DynamicFeedsScope
 * @see FeedQuery
 * @see FeedButtons
 */
@Serializable
public data class FeedRef(
    override val id: String,
    override val title: String? = null,
    override val subtitle: String? = null,
    override val extras: Map<String, String> = emptyMap(),
    public val query: FeedQuery? = null,
    public val cover: ImageSource? = null,
    override val actions: Set<ItemAction> = emptySet(),
) : Actionable

/**
 * In-feed search behavior configured on [FeedButtons.search][dev.brahmkshatriya.echo.models.FeedButtons.search].
 */
@Serializable
public sealed interface FeedSearch {
    /** Hides the in-feed search button. */
    @Serializable
    public data object Disabled : FeedSearch

    /** Filters loaded feed items client-side inside Echo. */
    @Serializable
    public data object Local : FeedSearch

    /**
     * Delegates in-feed search to the extension via `feeds { feed { ref -> ... } }` with
     * [FeedQuery.search][dev.brahmkshatriya.echo.models.FeedQuery.search] populated on [FeedRef.query][dev.brahmkshatriya.echo.models.FeedRef.query].
     *
     * @property feed Target [FeedRef][dev.brahmkshatriya.echo.models.FeedRef]; falls back to [FeedButtons.customFeed][dev.brahmkshatriya.echo.models.FeedButtons.customFeed] when `null`.
     * @property placeholder Optional hint shown inside the expanded search pill.
     * @property submitOnly When `true`, Echo waits for keyboard Search submission instead of debounced live typing.
     */
    @Serializable
    public data class Custom(
        public val feed: FeedRef? = null,
        public val placeholder: String? = null,
        public val submitOnly: Boolean = false,
    ) : FeedSearch
}

/**
 * Single custom sort option displayed inside Echo's Filter & Sort sheet.
 *
 * @property id Stable identifier sent back in [FeedQuery.sortId][dev.brahmkshatriya.echo.models.FeedQuery.sortId].
 * @property title User-visible label for this sort option.
 * @property supportsReverse Whether Echo offers an ascending/descending reverse toggle when this option is selected.
 * @property feed Optional per-option [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] override (useful for opaque continuation/token APIs).
 * @property extras Arbitrary provider metadata preserved with this option.
 */
@Serializable
public data class FeedSortOption(
    public val id: String,
    public val title: String,
    public val supportsReverse: Boolean = false,
    public val feed: FeedRef? = null,
    public val extras: Map<String, String> = emptyMap(),
)

/**
 * In-feed sorting behavior configured on [FeedButtons.sort][dev.brahmkshatriya.echo.models.FeedButtons.sort].
 */
@Serializable
public sealed interface FeedSort {
    /** Disables sorting controls for this feed. */
    @Serializable
    public data object Disabled : FeedSort

    /** Uses Echo's built-in client-side sorting (Title, Duration, Date, Artists, Album, etc.). */
    @Serializable
    public data object Local : FeedSort

    /**
     * Uses extension-defined sort [options] resolved through `feeds { feed { ref -> ... } }`.
     *
     * @property options Available custom sort options.
     * @property selectedId Currently selected [FeedSortOption.id][dev.brahmkshatriya.echo.models.FeedSortOption.id], or `null` for default ordering.
     * @property isReversed Whether the active sort order is currently reversed.
     * @property supportsReverse Whether reversing is also allowed when [selectedId] is `null` (default order).
     * @property feed Target [FeedRef][dev.brahmkshatriya.echo.models.FeedRef]; falls back to [FeedButtons.customFeed][dev.brahmkshatriya.echo.models.FeedButtons.customFeed] when `null`.
     */
    @Serializable
    public data class Custom(
        public val options: List<FeedSortOption>,
        public val selectedId: String? = null,
        public val isReversed: Boolean = false,
        public val supportsReverse: Boolean = false,
        public val feed: FeedRef? = null,
    ) : FeedSort
}

/**
 * Selectable option inside a [FeedFilterGroup.Single][dev.brahmkshatriya.echo.models.FeedFilterGroup.Single] or
 * [FeedFilterGroup.Multi][dev.brahmkshatriya.echo.models.FeedFilterGroup.Multi] filter group.
 *
 * @property id Stable identifier sent back in [FeedQuery.filters][dev.brahmkshatriya.echo.models.FeedQuery.filters] or [FeedQuery.excludedFilters][dev.brahmkshatriya.echo.models.FeedQuery.excludedFilters].
 * @property title User-visible chip label.
 * @property selected Whether this option is currently included (used for initial/server-driven filter state).
 * @property excluded Whether this option is currently excluded (valid when the parent group sets `supportsExclude = true`).
 * @property count Optional match count badge shown on the chip (for example `42`).
 * @property feed Optional per-option [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] override for opaque token APIs.
 * @property extras Arbitrary provider metadata preserved with this option.
 */
@Serializable
public data class FeedFilterOption(
    public val id: String,
    public val title: String,
    public val selected: Boolean = false,
    public val excluded: Boolean = false,
    public val count: Int? = null,
    public val feed: FeedRef? = null,
    public val extras: Map<String, String> = emptyMap(),
)

/**
 * Logical group of custom filter controls displayed inside Echo's Filter & Sort sheet and/or inline beneath the action bar.
 *
 * @property id Stable group identifier used as the key in [FeedQuery.filters][dev.brahmkshatriya.echo.models.FeedQuery.filters] and [FeedQuery.excludedFilters][dev.brahmkshatriya.echo.models.FeedQuery.excludedFilters].
 * @property title User-visible heading for the filter group.
 * @property inline When `true`, Echo also surfaces this group's chips inline beneath the feed action row for one-tap access.
 */
@Serializable
public sealed interface FeedFilterGroup {
    public val id: String
    public val title: String
    public val inline: Boolean

    /**
     * Exclusive single-select chip group (0 or 1 active option, or always 1 when [required] is `true`).
     *
     * @property options Available choices in display order.
     * @property required When `true`, tapping the active option keeps it selected rather than clearing it.
     */
    @Serializable
    public data class Single(
        override val id: String,
        override val title: String,
        public val options: List<FeedFilterOption>,
        public val required: Boolean = false,
        override val inline: Boolean = false,
    ) : FeedFilterGroup

    /**
     * Multi-select chip group allowing any combination of [options].
     *
     * @property options Available choices in display order.
     * @property supportsExclude When `true`, chips support tri-state selection (off -> include -> exclude, or long-press to exclude).
     */
    @Serializable
    public data class Multi(
        override val id: String,
        override val title: String,
        public val options: List<FeedFilterOption>,
        public val supportsExclude: Boolean = false,
        override val inline: Boolean = false,
    ) : FeedFilterGroup

    /**
     * Simple boolean on/off filter (for example `"Hide explicit"` or `"Lossless only"`).
     *
     * @property selected Whether the toggle is currently enabled.
     * @property feed Optional per-toggle [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] override.
     */
    @Serializable
    public data class Toggle(
        override val id: String,
        override val title: String,
        public val selected: Boolean = false,
        public val feed: FeedRef? = null,
        override val inline: Boolean = false,
    ) : FeedFilterGroup
}

/**
 * In-feed filtering behavior configured on [FeedButtons.filter][dev.brahmkshatriya.echo.models.FeedButtons.filter].
 */
@Serializable
public sealed interface FeedFilter {
    /** Disables filtering controls for this feed. */
    @Serializable
    public data object Disabled : FeedFilter

    /** Uses Echo's built-in client-side filters inferred from loaded items (media type, explicit/clean, playable). */
    @Serializable
    public data object Local : FeedFilter

    /**
     * Uses extension-defined filter [groups] resolved through `feeds { feed { ref -> ... } }`.
     *
     * @property groups Ordered filter groups displayed in the Filter & Sort sheet (and inline when `inline = true`).
     * @property feed Target [FeedRef][dev.brahmkshatriya.echo.models.FeedRef]; falls back to [FeedButtons.customFeed][dev.brahmkshatriya.echo.models.FeedButtons.customFeed] when `null`.
     */
    @Serializable
    public data class Custom(
        public val groups: List<FeedFilterGroup>,
        public val feed: FeedRef? = null,
    ) : FeedFilter
}

/**
 * Header action bar controls shown beneath a feed's tabs (Play/Shuffle, Search, Sort, and Filter).
 *
 * Pass `buttons = null` in [FeedPage] for Echo defaults, or [FeedButtons.None] to hide all controls.
 *
 * ```kotlin
 * val playlistId = "pl-1"
 * val tracks = listOf(track("t-1", "Midnight"))
 * tracks.toMediaFeedPage(
 *     buttons = FeedButtons(
 *         search = FeedSearch.Custom(placeholder = "Search tracks"),
 *         sort = FeedSort.Custom(
 *             options = listOf(
 *                 FeedSortOption("newest", "Newest", supportsReverse = true),
 *                 FeedSortOption("plays", "Most played"),
 *             ),
 *         ),
 *         filter = FeedFilter.Custom(
 *             groups = listOf(
 *                 FeedFilterGroup.Multi(
 *                     id = "genre",
 *                     title = "Genres",
 *                     options = listOf(FeedFilterOption("electronic", "Electronic")),
 *                     supportsExclude = true,
 *                 ),
 *             ),
 *         ),
 *         customFeed = FeedRef("library:tracks", extras = mapOf("playlistId" to playlistId)),
 *         showPlayAndShuffle = true,
 *         customTracks = FeedRef("playlist:play:$playlistId"),
 *     ),
 * )
 * ```
 *
 * @property search In-feed search mode ([FeedSearch.Disabled], [FeedSearch.Local], or [FeedSearch.Custom]).
 * @property sort In-feed sort mode ([FeedSort.Disabled], [FeedSort.Local], or [FeedSort.Custom]).
 * @property filter In-feed filter mode ([FeedFilter.Disabled], [FeedFilter.Local], or [FeedFilter.Custom]).
 * @property customFeed Shared target [FeedRef] used when custom search/sort/filter omit their own `feed`.
 * @property showPlayAndShuffle Whether to show Play All / Shuffle buttons (defaults to `false`).
 * @property customTracks Optional paged [FeedRef] resolved via `feeds { ... }` when tapping Play/Shuffle (when [showPlayAndShuffle] is `true`).
 * @see FeedQuery
 * @see FeedRef
 * @see dev.brahmkshatriya.echo.dsl.DynamicFeedsScope
 */
@Serializable
public data class FeedButtons(
    public val search: FeedSearch = FeedSearch.Local,
    public val sort: FeedSort = FeedSort.Local,
    public val filter: FeedFilter = FeedFilter.Local,
    public val customFeed: FeedRef? = null,
    public val showPlayAndShuffle: Boolean = false,
    public val customTracks: FeedRef? = null,
) {
    /** Whether the in-feed search control is enabled. */
    public val showSearch: Boolean
        get() = search !is FeedSearch.Disabled

    /** Whether in-feed sorting is enabled. */
    public val showSort: Boolean
        get() = sort !is FeedSort.Disabled

    /** Whether in-feed filtering is enabled. */
    public val showFilter: Boolean
        get() = filter !is FeedFilter.Disabled

    /** Whether the Filter & Sort button should be displayed. */
    public val showFilterOrSort: Boolean
        get() = showSort || showFilter

    public companion object {
        /** Convenience preset disabling Play/Shuffle, Search, Sort, and Filter controls. */
        public val None: FeedButtons = FeedButtons(
            search = FeedSearch.Disabled,
            sort = FeedSort.Disabled,
            filter = FeedFilter.Disabled,
            showPlayAndShuffle = false,
        )
    }
}

/**
 * Single cursor-paginated response page returned by feeds, searches, track lists, and lyrics queries.
 *
 * Echo passes `cursor = null` on page 1; return `nextCursor != null` to paginate or `null` at the
 * end. Optionally return [tabs] or [buttons] on page 1 when discovered dynamically from the response.
 * Build pages via [toFeedPage] or [toMediaFeedPage] (see [toFeedPage] for an example).
 *
 * @param T Item element type ([FeedItem], [Track], or [Lyrics]).
 * @property items Ordered items in this page.
 * @property nextCursor Opaque cursor token for the next page, or `null` when complete.
 * @property tabs Optional dynamic tabs returned alongside the page.
 * @property buttons Optional header action bar configuration (`null` uses Echo's defaults).
 * @see toFeedPage
 * @see toMediaFeedPage
 * @see FeedButtons
 */
public data class FeedPage<out T : Any>(
    public val items: List<T>,
    public val nextCursor: String? = null,
    public val tabs: List<Tab>? = null,
    public val buttons: FeedButtons? = null,
) {
    /**
     * Transforms each item in [items] with [transform] while preserving [nextCursor], [tabs], and [buttons].
     *
     * ```kotlin
     * val trackPage: FeedPage<Track> = listOf(track("t-1", "Midnight")).toFeedPage("p2")
     * val feedPage: FeedPage<FeedItem> = trackPage.mapItems(FeedItem::Media)
     * ```
     */
    public inline fun <R : Any> mapItems(transform: (T) -> R): FeedPage<R> = FeedPage(
        items = items.map(transform),
        nextCursor = nextCursor,
        tabs = tabs,
        buttons = buttons,
    )
}

/**
 * Wraps this [List] into a cursor-paginated [FeedPage].
 *
 * ```kotlin
 * val tracks = listOf(track("t-1", "Midnight"))
 * val page = tracks.map(FeedItem::Media).toFeedPage(
 *     nextCursor = "page-2",
 *     buttons = FeedButtons(showPlayAndShuffle = true),
 * )
 * ```
 *
 * @see FeedPage
 * @see toMediaFeedPage
 */
public fun <T : Any> List<T>.toFeedPage(
    nextCursor: String? = null,
    tabs: List<Tab>? = null,
    buttons: FeedButtons? = null,
): FeedPage<T> = FeedPage(
    items = this,
    nextCursor = nextCursor,
    tabs = tabs,
    buttons = buttons,
)

/**
 * Visual card presentation style for media items inside [FeedItem.Section] or standalone [FeedItem.Media].
 *
 * Defaults to [Auto], which deterministically picks the best card style from the item's semantic
 * type ([Track.Type], [Album.Type]), metadata (`description`, `kicker`, `tracks`/`loadTracks`),
 * and section layout—consistent across phone and desktop widths.
 */
@Serializable
public enum class MediaCardStyle {
    /** Deterministically resolved from media type, metadata, inline tracks, and layout. */
    Auto,
    /** Compact horizontal row (`48dp` cover + title/subtitle + optional inline rank + more). */
    Row,
    /** `1:1` cover artwork with title and subtitle below (circular cover for [Artist]). */
    Square,
    /** Full-bleed `1:1` cover with cover-derived gradient scrim, overlaid title, and corner menu. */
    Tile,
    /** Tall `3:4` full-bleed cover (`background ?: cover`) with cover-derived gradient scrim and optional kicker or giant rank. */
    Portrait,
    /** Rounded card with `16:9` cover (duration + resume bar), full-width title, creator avatar/stats, and inline [ItemAction]s. */
    Wide,
    /** Cover-tinted spotlight card with square cover, description blurb and/or horizontally paged inline tracks, and footer actions. */
    Rich,
}

/**
 * Visual tile style for [FeedItem.Category] entries inside [FeedItem.Section] or standalone feeds.
 */
@Serializable
public enum class CategoryStyle {
    /** Automatically resolved from [FeedItem.Category.image], [FeedItem.Category.backgroundColor], and section layout. */
    Auto,
    /** Compact horizontal pill chip (e.g. top mood strip). */
    Chip,
    /** Compact rectangular tile (`Start` image or left color accent stripe). */
    Tile,
    /** Taller tinted browse card with rotated `Angled` artwork in the bottom-end corner. */
    Card,
    /** Full-bleed `Cover` poster with cover-derived gradient scrim and overlaid title. */
    Poster,
}

/**
 * Arrangement of [FeedCard] items inside a [FeedItem.Section].
 */
@OptIn(ExperimentalSerializationApi::class)
@JsonClassDiscriminator("#class")
@Serializable
public sealed interface SectionLayout {
    /**
     * Horizontally scrollable carousel stacking [rows] items per column (`1..4`).
     *
     * @property rows Number of stacked rows per horizontal column (`1` to `4`).
     */
    @Serializable
    public data class Horizontal(public val rows: Int = 1) : SectionLayout {
        init {
            require(rows in 1..4) { "SectionLayout.Horizontal.rows must be in 1..4, got $rows" }
        }
    }

    /** Responsive multi-column grid using each card style's natural minimum cell width. */
    @Serializable
    public data object Grid : SectionLayout

    /** Single-column vertical stack (uses compact side-by-side layout on desktop for [MediaCardStyle.Wide]). */
    @Serializable
    public data object Vertical : SectionLayout
}

/**
 * Common card contract for items that can appear both standalone in a feed page and inside
 * [FeedItem.Section.items] ([FeedItem.Media] and [FeedItem.Category]).
 */
@OptIn(ExperimentalSerializationApi::class)
@JsonClassDiscriminator("#class")
@Serializable
public sealed interface FeedCard {
    /** Unique identifier used for list diffing/keys. */
    public val id: String
}

/**
 * Serializable building blocks for Home, Library, Search, Media, and Dynamic feeds.
 *
 * - [Section] / [toSection] / [section]: unified titled shelf of [FeedCard]s ([Media] and/or [Category])
 *   with [SectionLayout] (`Horizontal(rows = 1..4)`, `Grid`, `Vertical`) and optional `more` [FeedRef]
 * - [Media] / [toFeedItem]: media card (standalone or inside [Section]) with optional `style`, `kicker`,
 *   `rank`, `tint`, and inline `tracks` / lazy `loadTracks` for carded [MediaList] views
 * - [Category]: browseable genre/mood tile (standalone or inside [Section]) linking to [FeedRef]
 * - [Header]: section header divider
 * - [Custom]: inline declarative Material3 UI block (via [echoUi][dev.brahmkshatriya.echo.dsl.echoUi] or [renderCustomFeedItem][dev.brahmkshatriya.echo.dsl.EchoServices.renderCustomFeedItem])
 *
 * ```kotlin
 * val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
 * val release = album("al-1", "Night Drive")
 * val page = listOf(
 *     FeedItem.Header("welcome", "Discover"),
 *     listOf(release).toSection("featured", "Featured", more = FeedRef("featured", "All Featured")),
 *     listOf(song).toSection("trending", "Trending Now", layout = SectionLayout.Horizontal(rows = 4), numbered = true),
 *     section("moods", "Moods & Genres") {
 *         layout = SectionLayout.Grid
 *         category(
 *             id = "chill",
 *             title = "Chill",
 *             image = CategoryImage.Angled("https://cdn.example.com/chill.jpg".toImageSource()),
 *             backgroundColor = CardColor.Custom("#3B82F6"),
 *             feed = FeedRef("mood:chill", "Chill"),
 *         )
 *     },
 *     song.toFeedItem(),
 * ).toFeedPage()
 * ```
 *
 * @see FeedPage
 * @see toFeedPage
 * @see toSection
 * @see section
 * @see toFeedItem
 * @see toMediaFeedPage
 * @see dev.brahmkshatriya.echo.dsl.FeedScope
 */
@OptIn(ExperimentalSerializationApi::class)
@JsonClassDiscriminator("#class")
@Serializable
public sealed interface FeedItem {
    /** Unique identifier used for list diffing/keys within a feed page. */
    public val id: String

    /**
     * Unified titled shelf of [FeedCard] entries ([Media] and/or [Category]); optional [more] opens
     * a full page via `feeds { ... }`.
     *
     * @property style Card presentation style for media cards ([MediaCardStyle.Auto] by default).
     * @property categoryStyle Tile presentation style for category cards ([CategoryStyle.Auto] by default).
     * @property layout Arrangement ([SectionLayout.Horizontal], [SectionLayout.Grid], or [SectionLayout.Vertical]).
     * @property numbered When `true`, auto-numbers items `1..N` (shown on `Row`, `Portrait`, etc.).
     * @property items Ordered [FeedCard] entries ([Media] and/or [Category]).
     */
    @Serializable
    public data class Section(
        override val id: String,
        public val title: String,
        public val subtitle: String? = null,
        public val style: MediaCardStyle = MediaCardStyle.Auto,
        public val categoryStyle: CategoryStyle = CategoryStyle.Auto,
        public val layout: SectionLayout = SectionLayout.Horizontal(),
        public val numbered: Boolean = false,
        public val items: List<FeedCard>,
        public val more: FeedRef? = null,
        public val extras: Map<String, String> = emptyMap(),
    ) : FeedItem

    /**
     * Single category tile opening [feed] via `feeds { ... }` when tapped (or a non-clickable label
     * when `feed == null`). Can be placed standalone in a [FeedPage] or inside [Section.items].
     *
     * @property image Optional thumbnail artwork and placement ([CategoryImage.Start], [CategoryImage.Angled], or [CategoryImage.Cover]).
     * @property backgroundColor Tile background tint mode ([CardColor.None] by default, [CardColor.Auto], or [CardColor.Custom]).
     * @property style Explicit tile style override ([CategoryStyle.Auto] by default).
     */
    @Serializable
    public data class Category(
        override val id: String,
        override val title: String,
        override val subtitle: String? = null,
        public val image: CategoryImage? = null,
        public val backgroundColor: CardColor = CardColor.None,
        public val style: CategoryStyle = CategoryStyle.Auto,
        public val feed: FeedRef? = null,
        override val extras: Map<String, String> = emptyMap(),
        override val actions: Set<ItemAction> = emptySet(),
    ) : FeedItem, FeedCard, Actionable

    /**
     * Media item entry usable both standalone in a [FeedPage] (search, library, paginated feeds)
     * and inside [Section.items].
     *
     * [id] delegates to `item.id`; if one page mixes media types with overlapping numeric IDs,
     * prefix them (e.g., `"track:1"` vs `"album:1"`) to keep feed keys unique.
     *
     * @property style Card presentation style ([MediaCardStyle.Auto] inherits section style or auto-detects).
     * @property kicker Optional eyebrow caption (e.g. `"Listen Again"`, `"Trending"`).
     * @property rank Optional explicit rank number (overrides [Section.numbered]).
     * @property tint Background tint mode for [MediaCardStyle.Rich] and [MediaCardStyle.Wide] cards.
     * @property tracks Optional preloaded inline tracks for a carded [MediaList] (`Album`, `Playlist`, or `Radio`).
     * @property loadTracks When `true` on a [MediaList], Echo lazily fetches and renders all tracks inline.
     */
    @Serializable
    public data class Media(
        public val item: MediaItem,
        public val style: MediaCardStyle = MediaCardStyle.Auto,
        public val kicker: String? = null,
        public val rank: Int? = null,
        public val tint: CardColor = CardColor.Auto,
        public val tracks: List<Track> = emptyList(),
        public val loadTracks: Boolean = false,
    ) : FeedItem, FeedCard {
        override val id: String
            get() = item.id
    }

    /** Standalone section header divider rendered between feed items. See [FeedItem]. */
    @Serializable
    public data class Header(
        override val id: String,
        public val title: String,
        public val subtitle: String? = null,
    ) : FeedItem

    /**
     * Inline declarative Material3 UI block rendered inside a feed page.
     * Build inline with [echoUi][dev.brahmkshatriya.echo.dsl.echoUi] or render an interactive
     * registered block via [renderCustomFeedItem][dev.brahmkshatriya.echo.dsl.EchoServices.renderCustomFeedItem].
     */
    @Serializable
    public data class Custom(
        override val id: String,
        public val root: EchoUiNode,
        public val surfaceId: String? = null,
    ) : FeedItem
}

/**
 * Background tint mode for [FeedItem.Category] tiles and [MediaCardStyle.Rich] / [MediaCardStyle.Wide] cards.
 *
 * - [None]: neutral surface without cover-derived tinting.
 * - [Auto]: automatically tinted from cover/image artwork if present, or deterministically seeded.
 * - [Custom]: tinted using an explicit `#RRGGBB` or `#AARRGGBB` [hex][Custom.hex] color string.
 */
@Serializable(with = CardColorSerializer::class)
public sealed interface CardColor {
    /** Neutral surface without background tinting. */
    public data object None : CardColor

    /** Automatically derive tint from artwork or a deterministic seed. */
    public data object Auto : CardColor

    /**
     * Explicit hex color tint.
     *
     * @property hex Color string in `#RRGGBB` or `#AARRGGBB` format.
     */
    public data class Custom(public val hex: String) : CardColor
}

/** Wire serializer for [CardColor], encoding `"none"`, `"auto"`, or the raw hex string. */
public object CardColorSerializer : KSerializer<CardColor> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("dev.brahmkshatriya.echo.models.CardColor", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: CardColor) {
        when (value) {
            CardColor.None -> encoder.encodeString("none")
            CardColor.Auto -> encoder.encodeString("auto")
            is CardColor.Custom -> encoder.encodeString(value.hex)
        }
    }

    override fun deserialize(decoder: Decoder): CardColor {
        val raw = decoder.decodeString().trim()
        return when {
            raw.isEmpty() || raw.equals("none", ignoreCase = true) -> CardColor.None
            raw.equals("auto", ignoreCase = true) -> CardColor.Auto
            else -> CardColor.Custom(raw)
        }
    }
}

/**
 * Thumbnail artwork and placement inside a [FeedItem.Category] tile.
 *
 * - [Start]: square thumbnail placed at the inline start before the category text.
 * - [Angled]: tilted thumbnail tucked into the bottom-end corner.
 * - [Cover]: full-bleed cover behind a cover-derived gradient scrim.
 */
@Serializable
public sealed interface CategoryImage {
    /** Underlying [ImageSource] rendered for the category tile. */
    public val source: ImageSource

    /** Square thumbnail placed at the inline start before the category text. */
    @Serializable
    public data class Start(override val source: ImageSource) : CategoryImage

    /** Tilted thumbnail tucked into the bottom-end corner. */
    @Serializable
    public data class Angled(override val source: ImageSource) : CategoryImage

    /** Full-bleed cover image behind a cover-derived gradient scrim. */
    @Serializable
    public data class Cover(override val source: ImageSource) : CategoryImage
}

/**
 * Autocomplete or search-history suggestion returned by
 * [SearchSuggestionsScope.load][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.load]
 * (see [SearchSuggestionsScope][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope] for an example).
 *
 * @see dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope
 */
@Serializable
public sealed interface QuickSearchItem {
    /**
     * Suggested text query (either from remote autocomplete or search history).
     *
     * @property query Query string populated into the search bar when tapped.
     * @property isHistory Whether this entry comes from user search history (enables delete actions
     * via `search { suggestions { delete { ... } } }`).
     */
    @Serializable
    public data class Query(
        public val query: String,
        public val isHistory: Boolean = false,
    ) : QuickSearchItem

    /**
     * Direct media item jump result shown inside search suggestions.
     *
     * @property item Matching [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] opened immediately when selected.
     */
    @Serializable
    public data class Media(
        public val item: MediaItem,
    ) : QuickSearchItem
}

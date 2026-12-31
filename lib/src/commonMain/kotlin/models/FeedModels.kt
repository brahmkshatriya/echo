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
 * Attach to [FeedItem.Section.more], [FeedItem.TrackList.more], [FeedItem.Categories.more],
 * [FeedItem.Category.feed], [FeedButtons.customFeed], or [FeedButtons.customTracks].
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
 * Serializable building blocks for Home, Library, Search, Media, and Dynamic feeds.
 *
 * - [Section] / [toSection]: titled carousel or grid of mixed [MediaItem] cards (optional `more` [FeedRef])
 * - [TrackList] / [toTrackList]: titled shelf styled specifically for [Track]s (optional `more` [FeedRef])
 * - [Categories] & [Category]: browseable genre/mood tiles linking to [FeedRef]s (or static labels when `feed = null`)
 * - [Media] / [toFeedItem]: single [MediaItem] row (common in search and library lists)
 * - [Header]: section header divider
 * - [Custom]: inline declarative Material3 UI block (via [echoUi][dev.brahmkshatriya.echo.dsl.echoUi] or [renderCustomFeedItem][dev.brahmkshatriya.echo.dsl.EchoServices.renderCustomFeedItem])
 *
 * ```kotlin
 * val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
 * val release = album("al-1", "Night Drive")
 * val page = listOf(
 *     FeedItem.Header("welcome", "Discover"),
 *     listOf(release).toSection("featured", "Featured", more = FeedRef("featured", "All Featured")),
 *     listOf(song).toTrackList("trending", "Trending Now"),
 *     FeedItem.Categories(
 *         id = "moods",
 *         title = "Moods & Genres",
 *         layout = FeedItem.Layout.Grid,
 *         categories = listOf(
 *             FeedItem.Category(
 *                 id = "chill",
 *                 title = "Chill",
 *                 image = CategoryImage.Angled("https://cdn.example.com/chill.jpg".toImageSource()),
 *                 backgroundColor = CategoryColor.Custom("#3B82F6"),
 *                 feed = FeedRef("mood:chill", "Chill"),
 *             ),
 *         ),
 *     ),
 *     song.toFeedItem(),
 * ).toFeedPage()
 * ```
 *
 * @see FeedPage
 * @see toFeedPage
 * @see toSection
 * @see toTrackList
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

    /** Arrangement of items inside a [Section], [TrackList], or [Categories] shelf. */
    @Serializable
    public enum class Layout {
        /** Horizontally scrollable carousel row. */
        Horizontal,
        /** Compact vertical multi-column grid. */
        Grid,
    }

    /**
     * Titled shelf of mixed [MediaItem] cards; optional [more] opens a full page via `feeds { ... }`.
     * See [FeedItem] and [toSection] for examples.
     */
    @Serializable
    public data class Section(
        override val id: String,
        public val title: String,
        public val subtitle: String? = null,
        public val layout: Layout = Layout.Horizontal,
        public val items: List<MediaItem>,
        public val more: FeedRef? = null,
        public val extras: Map<String, String> = emptyMap(),
    ) : FeedItem

    /**
     * Titled shelf styled specifically for [Track] entries; use [Section] for mixed media types.
     * See [FeedItem] and [toTrackList] for examples.
     */
    @Serializable
    public data class TrackList(
        override val id: String,
        public val title: String,
        public val subtitle: String? = null,
        public val layout: Layout = Layout.Horizontal,
        public val tracks: List<Track>,
        public val more: FeedRef? = null,
        public val extras: Map<String, String> = emptyMap(),
    ) : FeedItem

    /**
     * Shelf grouping browseable [Category] tiles (genres, moods, charts).
     * See [FeedItem] for an example.
     */
    @Serializable
    public data class Categories(
        override val id: String,
        public val title: String,
        public val subtitle: String? = null,
        public val layout: Layout = Layout.Horizontal,
        public val categories: List<Category>,
        public val more: FeedRef? = null,
        public val extras: Map<String, String> = emptyMap(),
    ) : FeedItem

    /**
     * Single category tile opening [feed] via `feeds { ... }` when tapped (or a non-clickable label
     * when `feed == null`). See [FeedItem] for an example.
     *
     * @property image Optional thumbnail artwork and placement ([CategoryImage.Start] or [CategoryImage.Angled]).
     * @property backgroundColor Tile background tint mode ([CategoryColor.None] by default, [CategoryColor.Auto],
     * or [CategoryColor.Custom]).
     */
    @Serializable
    public data class Category(
        override val id: String,
        override val title: String,
        override val subtitle: String? = null,
        public val image: CategoryImage? = null,
        public val backgroundColor: CategoryColor = CategoryColor.None,
        public val feed: FeedRef? = null,
        override val extras: Map<String, String> = emptyMap(),
        override val actions: Set<ItemAction> = emptySet(),
    ) : FeedItem, Actionable

    /**
     * Standalone [MediaItem] row (common in search results and library lists).
     *
     * [id] delegates to `item.id`; if one page mixes media types with overlapping numeric IDs,
     * prefix them (e.g., `"track:1"` vs `"album:1"`) to keep feed keys unique.
     * See [FeedItem], [toFeedItem], and [toMediaFeedPage].
     */
    @Serializable
    public data class Media(public val item: MediaItem) : FeedItem {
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
 * Background tint mode for a [FeedItem.Category] tile.
 *
 * - [None]: neutral surface tile without background tinting (default).
 * - [Auto]: automatically tinted from [FeedItem.Category.image] if present, or deterministically seeded from the category.
 * - [Custom]: tinted using an explicit `#RRGGBB` or `#AARRGGBB` [hex][Custom.hex] color string.
 */
@Serializable(with = CategoryColorSerializer::class)
public sealed interface CategoryColor {
    /** Neutral surface tile without background tinting. */
    public data object None : CategoryColor

    /** Automatically derive the tile tint from the category image or a deterministic seed. */
    public data object Auto : CategoryColor

    /**
     * Explicit hex color tint.
     *
     * @property hex Color string in `#RRGGBB` or `#AARRGGBB` format.
     */
    public data class Custom(public val hex: String) : CategoryColor
}

/** Wire serializer for [CategoryColor], encoding `"none"`, `"auto"`, or the raw hex string. */
public object CategoryColorSerializer : KSerializer<CategoryColor> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("dev.brahmkshatriya.echo.models.CategoryColor", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: CategoryColor) {
        when (value) {
            CategoryColor.None -> encoder.encodeString("none")
            CategoryColor.Auto -> encoder.encodeString("auto")
            is CategoryColor.Custom -> encoder.encodeString(value.hex)
        }
    }

    override fun deserialize(decoder: Decoder): CategoryColor {
        val raw = decoder.decodeString().trim()
        return when {
            raw.isEmpty() || raw.equals("none", ignoreCase = true) -> CategoryColor.None
            raw.equals("auto", ignoreCase = true) -> CategoryColor.Auto
            else -> CategoryColor.Custom(raw)
        }
    }
}

/**
 * Thumbnail artwork and placement inside a [FeedItem.Category] tile.
 *
 * - [Start]: square thumbnail placed at the inline start before the category text.
 * - [Angled]: tilted thumbnail tucked into the bottom-end corner.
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

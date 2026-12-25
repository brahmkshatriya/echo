package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Selectable category tab displayed at the top of a feed or search page.
 *
 * ```kotlin
 * feed {
 *     tabs(
 *         Tab("tracks", "Tracks"),
 *         Tab("albums", "Albums"),
 *     )
 *     page { tab, cursor ->
 *         val items = api.fetch(tab = tab?.id, cursor = cursor)
 *         items.map { StandardFeedItem.Media(it) }.toFeedPage()
 *     }
 * }
 * ```
 *
 * @property id Stable identifier passed back to feed/search page loaders when selected.
 * @property title User-visible label displayed for the tab.
 * @property extras Arbitrary provider key-value metadata preserved across selection callbacks.
 */
@Serializable
public data class Tab(
    public val id: String,
    public val title: String,
    public val extras: Map<String, String> = emptyMap(),
)

/**
 * Structured in-feed search, sort, and filter query attached to [FeedRef.query][dev.brahmkshatriya.echo.models.FeedRef.query]
 * when Echo invokes an extension's `feeds { ... }` handler for custom feed querying.
 *
 * ```kotlin
 * feeds {
 *     feed { ref ->
 *         page { _, cursor ->
 *             val q = ref.query
 *             val res = api.queryTracks(
 *                 search = q?.search,
 *                 sort = q?.sortId,
 *                 desc = q?.isReversed == true,
 *                 genres = q?.filters("genre").orEmpty(),
 *                 excludedGenres = q?.excludedFilters("genre").orEmpty(),
 *                 duration = q?.filter("duration"),
 *                 hideExplicit = q?.isToggled("hide_explicit") == true,
 *                 cursor = cursor,
 *             )
 *             res.items.map(StandardFeedItem::Media).toFeedPage(nextCursor = res.nextCursor)
 *         }
 *     }
 * }
 * ```
 *
 * @property search Active search text entered by the user, or `null` when no search query is active.
 * @property sortId Selected [FeedSortOption.id][dev.brahmkshatriya.echo.models.FeedSortOption.id], or `null` for the feed's default sort order.
 * @property isReversed Whether the selected (or default) sort order is reversed.
 * @property filters Map from [FeedFilterGroup.id][dev.brahmkshatriya.echo.models.FeedFilterGroup.id] to included option IDs (or `[TOGGLE_TRUE]` for enabled toggles).
 * @property excludedFilters Map from [FeedFilterGroup.id][dev.brahmkshatriya.echo.models.FeedFilterGroup.id] to excluded option IDs (for tri-state multi-select groups).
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
 * Serializable pointer replacing closure-backed child feeds inside feed shelves, categories,
 * custom feed queries, and paged track queues.
 *
 * Attach a [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] to [StandardFeedItem.Section.more][dev.brahmkshatriya.echo.models.StandardFeedItem.Section.more], [StandardFeedItem.TrackList.more][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList.more],
 * [StandardFeedItem.Categories.more][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories.more], [StandardFeedItem.Category.feed][dev.brahmkshatriya.echo.models.StandardFeedItem.Category.feed],
 * [FeedButtons.customFeed][dev.brahmkshatriya.echo.models.FeedButtons.customFeed], or [FeedButtons.customTracks][dev.brahmkshatriya.echo.models.FeedButtons.customTracks],
 * and handle requests by registering `feeds { feed { ref -> page { tab, cursor -> ... } } }` on
 * [dev.brahmkshatriya.echo.dsl.EchoScope].
 *
 * ```kotlin
 * // 1. Attach a FeedRef on a shelf or category tile:
 * val ref = FeedRef(
 *     id = "genre:electronic",
 *     title = "Electronic",
 *     extras = mapOf("slug" to "electronic"),
 * )
 *
 * // 2. Resolve clicks inside `feeds { ... }`:
 * feeds {
 *     feed { clicked ->
 *         page { _, cursor ->
 *             val slug = clicked.extras.getValue("slug")
 *             val res = api.genreTracks(slug, cursor)
 *             val items = res.tracks.map(StandardFeedItem::Media)
 *             items.toFeedPage(nextCursor = res.nextCursor)
 *         }
 *     }
 * }
 * ```
 *
 * @property id Extension-defined feed identifier (for example `"trending"` or `"genre:electronic"`).
 * @property title Optional title displayed as the opened child feed screen header.
 * @property subtitle Optional subtitle displayed beneath [title] in the opened child feed screen header (for example the artist name on `"Top Tracks"`).
 * @property extras Arbitrary key-value state passed back intact when Echo calls `feeds { ... }` or action handlers.
 * @property query Optional active search/sort/filter [FeedQuery][dev.brahmkshatriya.echo.models.FeedQuery] populated by Echo during custom feed queries.
 * @property cover Optional artwork associated with this feed (displayed in overflow sheets and deep-linked headers).
 * @property actions Explicit [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] affordances supported for this feed (for example `ItemAction.Play`, `ItemAction.Share`, `ItemAction.Save`).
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
 * Passing `buttons = null` in [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] lets Echo choose sensible defaults for the screen;
 * passing [FeedButtons.None][dev.brahmkshatriya.echo.models.FeedButtons.None] disables all controls explicitly.
 *
 * ```kotlin
 * val queryRef = FeedRef("library:tracks", extras = mapOf("playlistId" to id))
 * tracks
 *     .map { StandardFeedItem.Media(it) }
 *     .toFeedPage(
 *         buttons = FeedButtons(
 *             search = FeedSearch.Custom(placeholder = "Search tracks"),
 *             sort = FeedSort.Custom(
 *                 options = listOf(
 *                     FeedSortOption("newest", "Newest", supportsReverse = true),
 *                     FeedSortOption("plays", "Most played"),
 *                 ),
 *             ),
 *             filter = FeedFilter.Custom(
 *                 groups = listOf(
 *                     FeedFilterGroup.Multi(
 *                         id = "genre",
 *                         title = "Genres",
 *                         options = listOf(FeedFilterOption("electronic", "Electronic")),
 *                         supportsExclude = true,
 *                     ),
 *                 ),
 *             ),
 *             customFeed = queryRef,
 *             showPlayAndShuffle = true,
 *             customTracks = FeedRef("playlist:play:$id"),
 *         ),
 *     )
 * ```
 *
 * @property search In-feed search mode ([FeedSearch.Disabled], [FeedSearch.Local], or [FeedSearch.Custom]).
 * @property sort In-feed sort mode ([FeedSort.Disabled], [FeedSort.Local], or [FeedSort.Custom]).
 * @property filter In-feed filter mode ([FeedFilter.Disabled], [FeedFilter.Local], or [FeedFilter.Custom]).
 * @property customFeed Shared target [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] used when custom search, sort, or filter requests do not specify their own `feed`.
 * @property showPlayAndShuffle Whether to show Play All / Shuffle buttons for the feed (defaults to `false`).
 * @property customTracks Optional paged [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] resolved via `feeds { feed { ref -> ... } }` when the user taps Play/Shuffle (used when [showPlayAndShuffle] is `true`). Echo extracts [Track][dev.brahmkshatriya.echo.models.Track] items from each returned [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] and paginates subsequent pages into the player queue via [FeedPage.nextCursor][dev.brahmkshatriya.echo.models.FeedPage.nextCursor].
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
 * Not directly `@Serializable` (use individual model types or your own DTO if caching to storage;
 * Echo serializes [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] across the Wasm wire protocol automatically).
 *
 * ### Pagination contract
 * - Echo passes `cursor = null` for the initial page.
 * - Return `nextCursor != null` to allow loading more items as the user scrolls; return
 *   `nextCursor = null` when the last page is reached.
 * - Optionally attach [tabs][dev.brahmkshatriya.echo.models.FeedPage.tabs], [buttons][dev.brahmkshatriya.echo.models.FeedPage.buttons], or [background][dev.brahmkshatriya.echo.models.FeedPage.background] (typically on the first page) when a feed
 *   discovers tabs dynamically from the page response instead of registering `tabs(...)` / `tabs { ... }` up front.
 *
 * ```kotlin
 * val items = response.items.map { StandardFeedItem.Media(it) }
 * items.toFeedPage(
 *     nextCursor = response.nextOffset?.toString(),
 *     buttons = FeedButtons(showPlayAndShuffle = true),
 *     background = response.bannerUrl?.toImageSource(),
 * )
 * ```
 *
 * @param T Item element type carried by this page (typically [StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem], [Track][dev.brahmkshatriya.echo.models.Track], or [Lyrics][dev.brahmkshatriya.echo.models.Lyrics]).
 * @property items Ordered items in the current page.
 * @property nextCursor Opaque cursor token for the next page, or `null` if no further pages exist.
 * @property tabs Optional dynamic tabs associated with this feed response.
 * @property buttons Optional header action button configuration; `null` uses Echo's defaults.
 * @property background Optional backdrop artwork shown behind the feed header.
 * @see toFeedPage
 */
public data class FeedPage<out T : Any>(
    public val items: List<T>,
    public val nextCursor: String? = null,
    public val tabs: List<Tab>? = null,
    public val buttons: FeedButtons? = null,
    public val background: ImageSource? = null,
) {
    /**
     * Transforms each item in [items][dev.brahmkshatriya.echo.models.FeedPage.items] with [transform] while preserving [nextCursor][dev.brahmkshatriya.echo.models.FeedPage.nextCursor], [tabs][dev.brahmkshatriya.echo.models.FeedPage.tabs],
     * [buttons][dev.brahmkshatriya.echo.models.FeedPage.buttons], and [background][dev.brahmkshatriya.echo.models.FeedPage.background].
     *
     * ```kotlin
     * val trackPage: FeedPage<Track> = api.playlistTracks(id, cursor)
     * val feedPage = trackPage.mapItems(StandardFeedItem::Media)
     * ```
     *
     * @param R Target element type.
     * @param transform Mapping function applied to every item in [items][dev.brahmkshatriya.echo.models.FeedPage.items].
     * @return A new [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] containing the mapped items.
     */
    public inline fun <R : Any> mapItems(transform: (T) -> R): FeedPage<R> = FeedPage(
        items = items.map(transform),
        nextCursor = nextCursor,
        tabs = tabs,
        buttons = buttons,
        background = background,
    )
}

/**
 * Converts a [List] of items into a [FeedPage][dev.brahmkshatriya.echo.models.FeedPage].
 *
 * ```kotlin
 * page { _, cursor ->
 *     val res = api.fetchTracks(cursor)
 *     res.tracks
 *         .map { StandardFeedItem.Media(it) }
 *         .toFeedPage(nextCursor = res.nextCursor)
 * }
 * ```
 *
 * @param nextCursor Opaque pagination cursor for the subsequent page, or `null` when complete.
 * @param tabs Optional dynamic tabs returned alongside the page.
 * @param buttons Optional feed header button configuration.
 * @param background Optional feed header backdrop image.
 * @return A [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] wrapping this list.
 */
public fun <T : Any> List<T>.toFeedPage(
    nextCursor: String? = null,
    tabs: List<Tab>? = null,
    buttons: FeedButtons? = null,
    background: ImageSource? = null,
): FeedPage<T> = FeedPage(
    items = this,
    nextCursor = nextCursor,
    tabs = tabs,
    buttons = buttons,
    background = background,
)

/**
 * Base marker interface for elements rendered inside an Echo feed page.
 *
 * Cross-platform Wasm extensions return [StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem] instances; native Compose extensions
 * can mix [StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem] with custom Compose entries.
 */
public interface FeedItem {
    /** Unique identifier used for list diffing/keys within a feed page. */
    public val id: String
}

/**
 * Serializable building blocks used to compose Home, Library, Search, Media, and Dynamic feeds.
 *
 * ### Available feed item types
 * - [Section][dev.brahmkshatriya.echo.models.StandardFeedItem.Section]: titled carousel or grid of mixed [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] cards (supports optional `more` [FeedRef][dev.brahmkshatriya.echo.models.FeedRef])
 * - [TrackList][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList]: titled shelf styled specifically for [Track][dev.brahmkshatriya.echo.models.Track] entries (supports optional `more` [FeedRef][dev.brahmkshatriya.echo.models.FeedRef])
 * - [Categories][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories]: titled shelf grouping clickable [Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category] tiles
 * - [Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category]: standalone category/genre tile linking to a [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] (or non-clickable label when `feed = null`)
 * - [Media][dev.brahmkshatriya.echo.models.StandardFeedItem.Media]: single [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] row (common in search results and library lists)
 * - [Header][dev.brahmkshatriya.echo.models.StandardFeedItem.Header]: section header divider between items
 *
 * Wrap your items with [List.toFeedPage][dev.brahmkshatriya.echo.models.toFeedPage]:
 *
 * ```kotlin
 * val header = StandardFeedItem.Header("welcome", "Discover")
 * val featured = StandardFeedItem.Section(
 *     id = "featured",
 *     title = "Featured Releases",
 *     items = featuredAlbums,
 *     more = FeedRef("featured", title = "All Featured"),
 * )
 * val trending = StandardFeedItem.TrackList(
 *     id = "trending",
 *     title = "Trending Now",
 *     tracks = trendingTracks,
 * )
 * val chill = StandardFeedItem.Category(
 *     id = "chill",
 *     title = "Chill",
 *     backgroundColor = "#3B82F6",
 *     feed = FeedRef("mood:chill", title = "Chill"),
 * )
 * val moods = StandardFeedItem.Categories(
 *     id = "moods",
 *     title = "Moods & Genres",
 *     layout = StandardFeedItem.Layout.Grid,
 *     categories = listOf(chill),
 * )
 * listOf(header, featured, trending, moods).toFeedPage(nextCursor)
 * ```
 */
@Serializable
public sealed interface StandardFeedItem : FeedItem {
    /**
     * Arrangement of items inside a [Section][dev.brahmkshatriya.echo.models.StandardFeedItem.Section], [TrackList][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList], or [Categories][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories] shelf.
     */
    @Serializable
    public enum class Layout {
        /** Horizontally scrollable carousel row. */
        Horizontal,
        /** Compact vertical multi-column grid. */
        Grid,
    }

    /**
     * Shelf displaying a titled group of mixed [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] cards (tracks, albums, artists, playlists, radios).
     *
     * When [more][dev.brahmkshatriya.echo.models.StandardFeedItem.Section.more] is non-null, Echo renders a "More" button that opens [more][dev.brahmkshatriya.echo.models.StandardFeedItem.Section.more] through
     * [dev.brahmkshatriya.echo.dsl.EchoScope.feeds].
     *
     * ```kotlin
     * StandardFeedItem.Section(
     *     id = "new_releases",
     *     title = "New Releases",
     *     subtitle = "Updated daily",
     *     layout = StandardFeedItem.Layout.Horizontal,
     *     items = albums,
     *     more = FeedRef(id = "new_releases", title = "New Releases"),
     * )
     * ```
     *
     * @property id Unique shelf identifier.
     * @property title Section heading displayed above the items.
     * @property subtitle Optional secondary text shown beneath [title][dev.brahmkshatriya.echo.models.StandardFeedItem.Section.title].
     * @property layout Visual arrangement (`Horizontal` carousel by default, or `Grid`).
     * @property items Media items displayed in the shelf.
     * @property more Optional [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] for a full "More" page.
     * @property extras Arbitrary provider metadata attached to this shelf.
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
    ) : StandardFeedItem

    /**
     * Shelf displaying a titled list of [Track][dev.brahmkshatriya.echo.models.Track] entries (rendered with track/index styling rather
     * than generic media cards; use [Section][dev.brahmkshatriya.echo.models.StandardFeedItem.Section] when mixing media item types).
     *
     * ```kotlin
     * StandardFeedItem.TrackList(
     *     id = "top_tracks",
     *     title = "Top Tracks",
     *     tracks = tracks,
     *     more = FeedRef(id = "top_tracks", title = "Top 50"),
     * )
     * ```
     *
     * @property id Unique shelf identifier.
     * @property title Section heading displayed above the tracks.
     * @property subtitle Optional secondary text shown beneath [title][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList.title].
     * @property layout Visual arrangement (`Horizontal` by default, or `Grid`).
     * @property tracks Tracks rendered in this shelf.
     * @property more Optional [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] for a full "More" page.
     * @property extras Arbitrary provider metadata attached to this shelf.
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
    ) : StandardFeedItem

    /**
     * Shelf grouping multiple browseable [Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category] tiles (for genres, moods, charts, etc.).
     *
     * ```kotlin
     * val tiles = genres.map { genre ->
     *     StandardFeedItem.Category(
     *         id = genre.id,
     *         title = genre.name,
     *         image = genre.iconUrl?.toImageSource(),
     *         feed = FeedRef("genre:${genre.id}", title = genre.name),
     *     )
     * }
     * StandardFeedItem.Categories(
     *     id = "genres",
     *     title = "Browse Genres",
     *     layout = StandardFeedItem.Layout.Grid,
     *     categories = tiles,
     * )
     * ```
     *
     * @property id Unique shelf identifier.
     * @property title Section heading.
     * @property subtitle Optional secondary text shown beneath [title][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories.title].
     * @property layout Visual arrangement (`Horizontal` by default, or `Grid`).
     * @property categories Category tiles displayed inside the shelf.
     * @property more Optional [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] for viewing all categories.
     * @property extras Arbitrary provider metadata attached to this shelf.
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
    ) : StandardFeedItem

    /**
     * Single category tile or inline section header.
     *
     * If [feed][dev.brahmkshatriya.echo.models.StandardFeedItem.Category.feed] is non-null, tapping the tile navigates to the feed resolved by
     * [dev.brahmkshatriya.echo.dsl.EchoScope.feeds]. If [feed][dev.brahmkshatriya.echo.models.StandardFeedItem.Category.feed] is `null`, the category acts as a
     * non-clickable label/header.
     *
     * ```kotlin
     * StandardFeedItem.Category(
     *     id = "rock",
     *     title = "Rock",
     *     backgroundColor = "#DC2626",
     *     image = "https://cdn.example.com/rock.jpg".toImageSource(),
     *     feed = FeedRef(id = "genre:rock", title = "Rock"),
     * )
     * ```
     *
     * @property id Unique category identifier.
     * @property title Category label.
     * @property subtitle Optional secondary description.
     * @property image Optional thumbnail image.
     * @property backgroundColor Optional background tint hex color (`#RRGGBB` or `#AARRGGBB`).
     * @property feed Optional child [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] opened when the category is tapped.
     * @property extras Arbitrary provider metadata.
     * @property actions Explicit [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] affordances supported for this category (for example `ItemAction.Play`, `ItemAction.Share`, `ItemAction.Follow`).
     */
    @Serializable
    public data class Category(
        override val id: String,
        override val title: String,
        override val subtitle: String? = null,
        public val image: ImageSource? = null,
        public val backgroundColor: String? = null,
        public val feed: FeedRef? = null,
        override val extras: Map<String, String> = emptyMap(),
        override val actions: Set<ItemAction> = emptySet(),
    ) : StandardFeedItem, Actionable

    /**
     * Standalone [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] row rendered directly inside a feed (commonly used in search results
     * or library lists).
     *
     * Note that [id][dev.brahmkshatriya.echo.models.StandardFeedItem.Media.id] delegates directly to `item.id`; if a single page mixes different
     * [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] types (e.g., a `Track` and an `Album`) whose provider IDs overlap numerically,
     * prefix their IDs (such as `"track:1"` vs `"album:1"`) to keep [FeedItem.id][dev.brahmkshatriya.echo.models.FeedItem.id] unique.
     *
     * ```kotlin
     * val items = tracks.map(StandardFeedItem::Media)
     * items.toFeedPage(nextCursor = nextCursor)
     * ```
     *
     * @property item Underlying [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] (`Track`, `Album`, `Artist`, `Playlist`, or `Radio`).
     */
    @Serializable
    public data class Media(public val item: MediaItem) : StandardFeedItem {
        override val id: String
            get() = item.id
    }

    /**
     * Standalone section header divider rendered between feed items.
     *
     * ```kotlin
     * StandardFeedItem.Header(
     *     id = "liked_header",
     *     title = "Liked Tracks",
     *     subtitle = "42 tracks",
     * )
     * ```
     *
     * @property id Unique header identifier.
     * @property title Header text.
     * @property subtitle Optional secondary caption.
     */
    @Serializable
    public data class Header(
        override val id: String,
        public val title: String,
        public val subtitle: String? = null,
    ) : StandardFeedItem
}

/**
 * Autocomplete suggestion item returned by [dev.brahmkshatriya.echo.dsl.SearchFeatureScope.suggestions].
 *
 * ```kotlin
 * suggestions {
 *     load { query ->
 *         val queries = api.suggest(query).map(QuickSearchItem::Query)
 *         val direct = api.topMatch(query)?.let(QuickSearchItem::Media)
 *         queries + listOfNotNull(direct)
 *     }
 *     delete { item ->
 *         if (item is QuickSearchItem.Query && item.isHistory) {
 *             api.deleteHistory(item.query)
 *         }
 *     }
 * }
 * ```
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

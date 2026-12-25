package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Tab

internal interface BoundFeed<in A, out F : FeedItem> {
    suspend fun tabs(arg: A): List<Tab>
    suspend fun page(arg: A, tab: Tab?, cursor: String?): FeedPage<F>
}

/**
 * Unified configuration DSL for every tabbed, cursor-paginated feed in Echo
 * (`home`, `library`, `search`, `feeds`, `tracks`, `albums`, `artists`, and `playlists`).
 *
 * ### Available inside `feed { ... }`
 * - **Required:**
 *   - [page][dev.brahmkshatriya.echo.dsl.FeedScope.page]: cursor-paginated loader returning a [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] (via [toFeedPage][dev.brahmkshatriya.echo.models.toFeedPage])
 * - **Optional:**
 *   - [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs]: static `"id" to "Title"` pairs, [Tab][dev.brahmkshatriya.echo.models.Tab] objects (with `extras`), or an async `tabs { ... }` loader
 * - **Feed items you can return:** [Section][dev.brahmkshatriya.echo.models.StandardFeedItem.Section], [TrackList][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList],
 *   [Categories][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories], [Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category],
 *   [Media][dev.brahmkshatriya.echo.models.StandardFeedItem.Media], [Header][dev.brahmkshatriya.echo.models.StandardFeedItem.Header]
 *
 * Parameterized `feed { arg -> ... }` blocks (`feeds`, `search`, `tracks`, `albums`, `artists`,
 * and `playlists`) verify [page][dev.brahmkshatriya.echo.dsl.FeedScope.page] when first configured for a given argument
 * and cache the last configured argument across consecutive `tabs()` / `page()` calls; keep setup outside
 * `tabs { ... }` / `page { ... }` lightweight and side-effect-free (by contrast, `home` and
 * `library` execute once at instantiation). Calling [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] or [page][dev.brahmkshatriya.echo.dsl.FeedScope.page] more than once inside the same
 * `feed { ... }` block overwrites the earlier registration.
 *
 * ```kotlin
 * feed {
 *     tabs("discover" to "Discover", "charts" to "Charts")
 *     page { tab, cursor ->
 *         val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
 *         val shelf = StandardFeedItem.Section(
 *             id = tab?.id ?: "discover",
 *             title = tab?.title ?: "Discover",
 *             items = listOf(song),
 *         )
 *         listOf(shelf).toFeedPage()
 *     }
 * }
 * ```
 *
 * @param F Feed item element type ([StandardFeedItem][dev.brahmkshatriya.echo.models.StandardFeedItem] in Wasm extensions, [FeedItem][dev.brahmkshatriya.echo.models.FeedItem] in native Compose extensions).
 * @see dev.brahmkshatriya.echo.models.FeedPage
 * @see dev.brahmkshatriya.echo.models.StandardFeedItem
 * @see dev.brahmkshatriya.echo.models.toFeedPage
 */
@EchoDsl
public interface FeedScope<F : FeedItem> {
    /**
     * Registers static tabs from `(id, title)` string pairs.
     *
     * ```kotlin
     * feed {
     *     tabs("all" to "All", "tracks" to "Tracks", "albums" to "Albums")
     *     page { tab, cursor ->
     *         val song = track("t-1", "Midnight")
     *         listOf(StandardFeedItem.Media(song)).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param pairs `(Tab.id, Tab.title)` entries displayed in the given order.
     */
    public fun tabs(vararg pairs: Pair<String, String>)

    /**
     * Registers static [Tab][dev.brahmkshatriya.echo.models.Tab] definitions (allowing custom [Tab.extras][dev.brahmkshatriya.echo.models.Tab.extras]).
     *
     * ```kotlin
     * feed {
     *     tabs(
     *         Tab("popular", "Popular"),
     *         Tab("featured", "Featured", extras = mapOf("section" to "featured")),
     *     )
     *     page { tab, cursor ->
     *         val song = track("t-1", "Midnight")
     *         listOf(StandardFeedItem.Media(song)).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param tabs Ordered [Tab][dev.brahmkshatriya.echo.models.Tab] objects displayed for this feed.
     */
    public fun tabs(vararg tabs: Tab)

    /**
     * Registers an asynchronous loader called when Echo needs the feed's tab list.
     *
     * ```kotlin
     * feed {
     *     tabs {
     *         listOf(Tab("rock", "Rock"), Tab("jazz", "Jazz"))
     *     }
     *     page { tab, cursor ->
     *         val song = track("t-1", "${tab?.title} Hit")
     *         listOf(StandardFeedItem.Media(song)).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param loader Suspending function returning the feed's available [Tab][dev.brahmkshatriya.echo.models.Tab] entries.
     */
    public fun tabs(loader: suspend () -> List<Tab>)

    /**
     * **Required.** Registers the cursor-paginated page loader for this feed.
     *
     * `tab` is `null` when no tabs are selected/defined; `cursor` is `null` for the first page.
     * Wrap your items with [List.toFeedPage][dev.brahmkshatriya.echo.models.toFeedPage] (optionally
     * setting `nextCursor`, dynamic `tabs`, `buttons`, or `background`).
     *
     * - **Standard feed items:** [Section][dev.brahmkshatriya.echo.models.StandardFeedItem.Section], [TrackList][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList],
     *   [Categories][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories], [Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category],
     *   [Media][dev.brahmkshatriya.echo.models.StandardFeedItem.Media], [Header][dev.brahmkshatriya.echo.models.StandardFeedItem.Header]
     *
     * ```kotlin
     * page { tab, cursor ->
     *     val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
     *     val shelf = StandardFeedItem.TrackList(
     *         id = "top",
     *         title = tab?.title ?: "Top Tracks",
     *         tracks = listOf(song),
     *     )
     *     listOf(shelf).toFeedPage(nextCursor = "page-2")
     * }
     * ```
     *
     * @param loader Suspending callback returning a [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] of [F] elements.
     */
    public fun page(loader: suspend (tab: Tab?, cursor: String?) -> FeedPage<F>)
}

/**
 * Capability configuration DSL for standalone feed surfaces (`home { ... }` and `library { ... }`).
 *
 * ### Available inside `home { ... }` / `library { ... }`
 * - **Required:** [feed][dev.brahmkshatriya.echo.dsl.FeedFeatureScope.feed]: registers [page][dev.brahmkshatriya.echo.dsl.FeedScope.page] (required) and optional [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs]
 *
 * ```kotlin
 * suspend fun homePage(
 *     tab: Tab?,
 *     cursor: String?,
 * ): FeedPage<StandardFeedItem> {
 *     val song = track("t-1", "Midnight") {
 *         artist("a-1", "Nova")
 *         coverUrl("https://cdn.example.com/cover.jpg")
 *     }
 *     val shelf = StandardFeedItem.Section(
 *         id = "featured",
 *         title = "Featured",
 *         items = listOf(song),
 *     )
 *     return listOf(shelf).toFeedPage()
 * }
 *
 * home {
 *     feed {
 *         tabs("for_you" to "For You", "charts" to "Charts")
 *         page(::homePage)
 *     }
 * }
 * ```
 *
 * @see EchoScope.home
 * @see EchoScope.library
 * @see FeedScope
 */
@EchoDsl
public interface FeedFeatureScope<F : FeedItem> {
    /**
     * **Required.** Declares this feed using [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope].
     *
     * - **Required inside:** [page][dev.brahmkshatriya.echo.dsl.FeedScope.page]
     * - **Optional inside:** [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs]
     *
     * ```kotlin
     * feed {
     *     tabs("liked" to "Liked", "playlists" to "Playlists")
     *     page { tab, cursor ->
     *         val pl = playlist("pl-1", "Favorites") { trackCount = 24L }
     *         listOf(StandardFeedItem.Media(pl)).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param block Configuration block executed on [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] (`page` required).
     */
    public fun feed(block: FeedScope<F>.() -> Unit)
}

/**
 * Capability configuration DSL for dynamic child feeds opened via [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] (`feeds { ... }`).
 *
 * ### Available inside `feeds { ... }`
 * - **Required:** [feed][dev.brahmkshatriya.echo.dsl.DynamicFeedsScope.feed]: receives the clicked [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] and configures [page][dev.brahmkshatriya.echo.dsl.FeedScope.page]
 *   (required) and optional [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs]
 * - **Triggered by:** [Section.more][dev.brahmkshatriya.echo.models.StandardFeedItem.Section.more],
 *   [TrackList.more][dev.brahmkshatriya.echo.models.StandardFeedItem.TrackList.more],
 *   [Categories.more][dev.brahmkshatriya.echo.models.StandardFeedItem.Categories.more], and
 *   [Category.feed][dev.brahmkshatriya.echo.models.StandardFeedItem.Category.feed]
 *
 * ```kotlin
 * // 1. Attach a FeedRef on a shelf or category tile:
 * val shelf = StandardFeedItem.Section(
 *     id = "trending",
 *     title = "Trending",
 *     items = listOf(track("t-1", "Midnight")),
 *     more = FeedRef("trending", title = "All Trending"),
 * )
 *
 * // 2. Resolve that FeedRef in `feeds`:
 * suspend fun sectionPage(
 *     ref: FeedRef,
 *     cursor: String?,
 * ): FeedPage<StandardFeedItem> {
 *     val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
 *     return listOf(StandardFeedItem.Media(song)).toFeedPage()
 * }
 *
 * feeds {
 *     feed { ref ->
 *         page { _, cursor -> sectionPage(ref, cursor) }
 *     }
 * }
 * ```
 *
 * @see EchoScope.feeds
 * @see dev.brahmkshatriya.echo.models.FeedRef
 * @see FeedScope
 */
@EchoDsl
public interface DynamicFeedsScope<F : FeedItem> {
    /**
     * **Required.** Declares how a dynamic [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] loads pages using [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope].
     *
     * - **Required inside:** [page][dev.brahmkshatriya.echo.dsl.FeedScope.page]
     * - **Optional inside:** [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs]
     *
     * ```kotlin
     * feed { ref ->
     *     tabs("top" to "Top", "new" to "New")
     *     page { tab, cursor ->
     *         val song = track("t-1", "${ref.title} Track")
     *         listOf(StandardFeedItem.Media(song)).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param block Configuration block executed on [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] with the requested [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] (`page` required).
     */
    public fun feed(block: FeedScope<F>.(ref: FeedRef) -> Unit)
}

/**
 * Configuration DSL inside `search { suggestions { ... } }` for search autocomplete/history
 * suggestions ([Capability.QuickSearch][dev.brahmkshatriya.echo.models.Capability.QuickSearch]).
 *
 * ### Available inside `suggestions { ... }`
 * - **Required:**
 *   - [load][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.load]: returns [QuickSearchItem.Query][dev.brahmkshatriya.echo.models.QuickSearchItem.Query] and/or [QuickSearchItem.Media][dev.brahmkshatriya.echo.models.QuickSearchItem.Media] entries
 * - **Optional:**
 *   - [delete][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.delete]: deletes a history entry (no-op if omitted)
 *
 * ```kotlin
 * suggestions {
 *     load { query ->
 *         if (query.isBlank()) {
 *             return@load listOf(QuickSearchItem.Query("synthwave", true))
 *         }
 *         listOf(
 *             QuickSearchItem.Query("$query remix"),
 *             QuickSearchItem.Media(artist("a-1", query)),
 *         )
 *     }
 *     delete { item ->
 *         if (item is QuickSearchItem.Query && item.isHistory) {
 *             // Remove item.query from remote search history
 *         }
 *     }
 * }
 * ```
 *
 * @see SearchFeatureScope.suggestions
 * @see dev.brahmkshatriya.echo.models.QuickSearchItem
 */
@EchoDsl
public interface SearchSuggestionsScope {
    /**
     * **Required.** Loads autocomplete/history suggestions displayed while the user types a search query.
     *
     * Note: `query` may be blank when the search screen opens before typing; return recent history
     * or trending queries if supported, or an empty list.
     *
     * ```kotlin
     * load { query ->
     *     listOf(
     *         QuickSearchItem.Query("$query acoustic"),
     *         QuickSearchItem.Media(track("t-1", query)),
     *     )
     * }
     * ```
     *
     * @param loader Suspending callback receiving the current query string and returning [QuickSearchItem][dev.brahmkshatriya.echo.models.QuickSearchItem] suggestions.
     */
    public fun load(loader: suspend (query: String) -> List<QuickSearchItem>)

    /**
     * **Optional.** Deletes a history suggestion entry when the user removes it (no-op if omitted).
     *
     * Omit this block if the provider does not support deleting remote search history.
     *
     * ```kotlin
     * delete { item ->
     *     if (item is QuickSearchItem.Query && item.isHistory) {
     *         // Delete item.query from history
     *     }
     * }
     * ```
     *
     * @param handler Suspending callback invoked when a history suggestion is deleted.
     */
    public fun delete(handler: suspend (item: QuickSearchItem) -> Unit)
}

/**
 * Capability configuration DSL for search results and optional quick-search suggestions (`search { ... }`).
 *
 * ### Available inside `search { ... }`
 * - **Required:**
 *   - [feed][dev.brahmkshatriya.echo.dsl.SearchFeatureScope.feed]: search results for `query` ([Capability.SearchFeed][dev.brahmkshatriya.echo.models.Capability.SearchFeed]; [page][dev.brahmkshatriya.echo.dsl.FeedScope.page] required, [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs] optional)
 * - **Optional:**
 *   - [suggestions][dev.brahmkshatriya.echo.dsl.SearchFeatureScope.suggestions]: autocomplete/history ([Capability.QuickSearch][dev.brahmkshatriya.echo.models.Capability.QuickSearch]; [load][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.load] required, [delete][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.delete] optional)
 *
 * ```kotlin
 * suspend fun searchPage(q: String, tab: Tab?): FeedPage<StandardFeedItem> {
 *     val hit = track("t-1", "Match for $q") { artist("a-1", "Nova") }
 *     return listOf(StandardFeedItem.Media(hit)).toFeedPage()
 * }
 *
 * search {
 *     suggestions {
 *         load { q -> listOf(QuickSearchItem.Query("$q remix")) }
 *         delete { }
 *     }
 *     feed { query ->
 *         tabs("all" to "All", "tracks" to "Tracks")
 *         page { tab, _ -> searchPage(query, tab) }
 *     }
 * }
 * ```
 *
 * @see EchoScope.search
 * @see SearchSuggestionsScope
 * @see dev.brahmkshatriya.echo.models.QuickSearchItem
 * @see FeedScope
 */
@EchoDsl
public interface SearchFeatureScope<F : FeedItem> {
    /**
     * Registers autocomplete/history suggestions ([Capability.QuickSearch][dev.brahmkshatriya.echo.models.Capability.QuickSearch]) via [SearchSuggestionsScope][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope].
     *
     * - **Required inside:** [load][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.load] (optional: [delete][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.delete])
     * - **Suggestion types:** [QuickSearchItem.Query][dev.brahmkshatriya.echo.models.QuickSearchItem.Query], [QuickSearchItem.Media][dev.brahmkshatriya.echo.models.QuickSearchItem.Media]
     *
     * ```kotlin
     * suggestions {
     *     load { q -> listOf(QuickSearchItem.Query("$q live")) }
     *     delete { }
     * }
     * ```
     *
     * @param block Configuration block executed on [SearchSuggestionsScope][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope].
     */
    public fun suggestions(block: SearchSuggestionsScope.() -> Unit)

    /**
     * **Required.** Declares the search feed for a given `query` using [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope].
     *
     * - **Required inside:** [page][dev.brahmkshatriya.echo.dsl.FeedScope.page]
     * - **Optional inside:** [tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs]
     *
     * Note: `query` may be empty if the user visits search before typing; handle or return empty as
     * appropriate for the provider.
     *
     * ```kotlin
     * feed { query ->
     *     tabs("tracks" to "Tracks", "artists" to "Artists")
     *     page { tab, cursor ->
     *         val item = when (tab?.id) {
     *             "artists" -> artist("a-1", query)
     *             else -> track("t-1", query) { artist("a-1", "Nova") }
     *         }
     *         listOf(StandardFeedItem.Media(item)).toFeedPage()
     *     }
     * }
     * ```
     *
     * @param block Configuration block executed on [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] with the search `query` (`page` required).
     */
    public fun feed(block: FeedScope<F>.(query: String) -> Unit)
}

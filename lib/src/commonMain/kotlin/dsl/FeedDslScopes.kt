package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Tab

internal interface BoundFeed<in A> {
    suspend fun tabs(arg: A): List<Tab>
    suspend fun page(arg: A, tab: Tab?, cursor: String?): FeedPage<FeedItem>
}

/**
 * Unified DSL for every tabbed, cursor-paginated feed in Echo
 * ([home][EchoScope.home], [library][EchoScope.library], [search][EchoScope.search],
 * [feeds][EchoScope.feeds], [tracks][EchoScope.tracks], [albums][EchoScope.albums],
 * [artists][EchoScope.artists], and [playlists][EchoScope.playlists]).
 *
 * - **Required:** [page] returning a [FeedPage] (via [toFeedPage][dev.brahmkshatriya.echo.models.toFeedPage] / [toMediaFeedPage][dev.brahmkshatriya.echo.models.toMediaFeedPage])
 * - **Optional:** [tabs] (static pairs, [Tab]s with `extras`, or async loader)
 * - **Items:** [FeedItem.Section], [FeedItem.TrackList], [FeedItem.Categories], [FeedItem.Category],
 *   [FeedItem.Media], [FeedItem.Header], [FeedItem.Custom]
 *
 * Parameterized `feed { arg -> ... }` blocks validate [page] on first use and maintain an LRU
 * cache of up to 16 arguments across `tabs()`/`page()` calls; keep setup outside `tabs`/`page`
 * lightweight and side-effect-free. Calling [tabs] or [page] again inside the same block overwrites the prior one.
 *
 * ```kotlin
 * feed {
 *     tabs("discover" to "Discover", "charts" to "Charts")
 *     page { tab, cursor ->
 *         val song = track("t-1", "Midnight") { artist("a-1", "Nova") }
 *         val shelf = listOf(song).toSection(
 *             id = tab?.id ?: "discover",
 *             title = tab?.title ?: "Discover",
 *         )
 *         listOf(shelf).toFeedPage(nextCursor = if (cursor == null) "p2" else null)
 *     }
 * }
 * ```
 *
 * @see FeedPage
 * @see FeedItem
 * @see dev.brahmkshatriya.echo.models.FeedButtons
 * @see dev.brahmkshatriya.echo.models.toFeedPage
 */
@EchoDsl
public interface FeedScope : EchoServices {
    /**
     * Registers static tabs from `(id, title)` pairs. See [FeedScope] for an example.
     */
    public fun tabs(vararg pairs: Pair<String, String>)

    /**
     * Registers static [Tab] definitions when custom [Tab.extras] are needed.
     *
     * ```kotlin
     * tabs(
     *     Tab("popular", "Popular"),
     *     Tab("featured", "Featured", extras = mapOf("section" to "featured")),
     * )
     * ```
     */
    public fun tabs(vararg tabs: Tab)

    /**
     * Registers an async loader called when Echo requests the feed's tabs.
     *
     * ```kotlin
     * tabs {
     *     listOf(Tab("rock", "Rock"), Tab("jazz", "Jazz"))
     * }
     * ```
     */
    public fun tabs(loader: suspend () -> List<Tab>)

    /**
     * **Required.** Registers the cursor-paginated page loader (`tab` is `null` if no tabs are
     * defined; `cursor` is `null` on page 1).
     *
     * See [FeedScope] and [FeedItem] for examples.
     *
     * @see FeedPage
     * @see FeedItem
     * @see dev.brahmkshatriya.echo.models.toFeedPage
     * @see dev.brahmkshatriya.echo.models.toMediaFeedPage
     */
    public fun page(loader: suspend (tab: Tab?, cursor: String?) -> FeedPage<FeedItem>)
}

/**
 * Capability DSL for standalone feed pages ([EchoScope.home] and [EchoScope.library]).
 *
 * - **Required:** [feed] (`page` required, `tabs` optional)
 * - **Related surfaces:** [EchoScope.home], [EchoScope.library], [EchoScope.search], [EchoScope.feeds]
 *
 * ```kotlin
 * home {
 *     feed {
 *         tabs("for_you" to "For You", "charts" to "Charts")
 *         page { tab, _ ->
 *             val song = track("t-1", "Midnight") {
 *                 artist("a-1", "Nova")
 *                 coverUrl("https://cdn.example.com/cover.jpg")
 *             }
 *             val shelf = listOf(song).toSection(
 *                 id = tab?.id ?: "featured",
 *                 title = tab?.title ?: "Featured",
 *                 more = FeedRef("featured", title = "All Featured"),
 *             )
 *             listOf(shelf).toFeedPage()
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoScope.home
 * @see EchoScope.library
 * @see EchoScope.search
 * @see EchoScope.feeds
 * @see FeedScope
 * @see FeedItem
 */
@EchoDsl
public interface FeedFeatureScope : EchoServices {
    /**
     * **Required.** Declares this feed on [FeedScope] (`page` required, `tabs` optional).
     * See [FeedFeatureScope] and [FeedScope] for examples.
     */
    public fun feed(block: FeedScope.() -> Unit)
}

/**
 * Capability DSL for dynamic child feeds opened via [FeedRef] ([EchoScope.feeds]).
 *
 * Triggered by [FeedItem.Section.more], [FeedItem.TrackList.more], [FeedItem.Categories.more],
 * [FeedItem.Category.feed], [FeedButtons.customFeed][dev.brahmkshatriya.echo.models.FeedButtons.customFeed],
 * and [FeedButtons.customTracks][dev.brahmkshatriya.echo.models.FeedButtons.customTracks].
 *
 * ```kotlin
 * feeds {
 *     feed { ref ->
 *         tabs("top" to "Top", "new" to "New")
 *         page { tab, _ ->
 *             val search = ref.query?.search
 *             val song = track("t-1", search ?: "${ref.title ?: ref.id} (${tab?.title ?: "All"})")
 *             listOf(song).toMediaFeedPage()
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoScope.feeds
 * @see FeedRef
 * @see dev.brahmkshatriya.echo.models.FeedQuery
 * @see dev.brahmkshatriya.echo.models.FeedButtons
 * @see FeedScope
 * @see EchoScope.home
 * @see EchoScope.library
 * @see EchoScope.search
 */
@EchoDsl
public interface DynamicFeedsScope : EchoServices {
    /**
     * **Required.** Resolves a clicked or queried [FeedRef] on [FeedScope] (`page` required, `tabs` optional).
     * See [DynamicFeedsScope] for an example.
     */
    public fun feed(block: FeedScope.(ref: FeedRef) -> Unit)
}

/**
 * Configuration DSL inside `search { suggestions { ... } }` for autocomplete and search history
 * ([Capability.QuickSearch][dev.brahmkshatriya.echo.models.Capability.QuickSearch]).
 *
 * - **Required:** [load] (`query` may be blank when opening search; return recent history or empty)
 * - **Optional:** [delete] (removes a history entry; no-op if omitted)
 *
 * ```kotlin
 * suggestions {
 *     load { query ->
 *         if (query.isBlank()) {
 *             return@load listOf(QuickSearchItem.Query("synthwave", isHistory = true))
 *         }
 *         listOf(
 *             QuickSearchItem.Query("$query remix"),
 *             QuickSearchItem.Media(artist("a-1", query)),
 *         )
 *     }
 *     delete { item ->
 *         if (item is QuickSearchItem.Query && item.isHistory) {
 *             log.info("Deleted search history: ${item.query}")
 *         }
 *     }
 * }
 * ```
 *
 * @see SearchFeatureScope
 * @see QuickSearchItem
 */
@EchoDsl
public interface SearchSuggestionsScope : EchoServices {
    /**
     * **Required.** Loads autocomplete or history [QuickSearchItem] suggestions for `query` (which may be blank).
     * See [SearchSuggestionsScope] for an example.
     */
    public fun load(loader: suspend (query: String) -> List<QuickSearchItem>)

    /**
     * **Optional.** Deletes a history suggestion entry (omit if unsupported).
     * See [SearchSuggestionsScope] for an example.
     */
    public fun delete(handler: suspend (item: QuickSearchItem) -> Unit)
}

/**
 * Capability DSL for search results and optional quick-search suggestions ([EchoScope.search]).
 *
 * - **Required:** [feed] ([Capability.SearchFeed][dev.brahmkshatriya.echo.models.Capability.SearchFeed]; `query` may be empty before typing)
 * - **Optional:** [suggestions] ([Capability.QuickSearch][dev.brahmkshatriya.echo.models.Capability.QuickSearch])
 *
 * ```kotlin
 * search {
 *     suggestions {
 *         load { q -> listOf(QuickSearchItem.Query("$q live")) }
 *     }
 *     feed { query ->
 *         tabs("tracks" to "Tracks", "artists" to "Artists")
 *         page { tab, _ ->
 *             val hit = when (tab?.id) {
 *                 "artists" -> artist("a-1", query)
 *                 else -> track("t-1", query) { artist("a-1", "Nova") }
 *             }
 *             listOf(hit).toMediaFeedPage()
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoScope.search
 * @see SearchSuggestionsScope
 * @see QuickSearchItem
 * @see FeedScope
 * @see EchoScope.home
 * @see EchoScope.library
 * @see EchoScope.feeds
 */
@EchoDsl
public interface SearchFeatureScope : EchoServices {
    /**
     * **Optional.** Registers autocomplete/history suggestions ([SearchSuggestionsScope]).
     * See [SearchSuggestionsScope] for a full example.
     */
    public fun suggestions(block: SearchSuggestionsScope.() -> Unit)

    /**
     * **Required.** Declares the search results feed for `query` on [FeedScope] (`page` required,
     * `tabs` optional). `query` may be empty before the user types.
     * See [SearchFeatureScope] for an example.
     */
    public fun feed(block: FeedScope.(query: String) -> Unit)
}

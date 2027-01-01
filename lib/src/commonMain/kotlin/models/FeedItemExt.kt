package dev.brahmkshatriya.echo.models

import dev.brahmkshatriya.echo.EchoModelDsl
import kotlin.jvm.JvmName

/**
 * Wraps this [MediaItem] as a [FeedItem.Media] entry (usable both standalone and inside [FeedItem.Section]).
 */
public fun MediaItem.toFeedItem(
    style: MediaCardStyle = MediaCardStyle.Auto,
    kicker: String? = null,
    rank: Int? = null,
    tint: CardColor = CardColor.Auto,
    tracks: List<Track> = emptyList(),
    loadTracks: Boolean = false,
): FeedItem.Media = FeedItem.Media(
    item = this,
    style = style,
    kicker = kicker,
    rank = rank,
    tint = tint,
    tracks = tracks,
    loadTracks = loadTracks,
)

/**
 * Wraps this list of [MediaItem]s as a titled [FeedItem.Section] shelf. See [FeedItem].
 */
@JvmName("mediaToSection")
public fun List<MediaItem>.toSection(
    id: String,
    title: String,
    subtitle: String? = null,
    style: MediaCardStyle = MediaCardStyle.Auto,
    layout: SectionLayout = SectionLayout.Horizontal(),
    numbered: Boolean = false,
    more: FeedRef? = null,
    extras: Map<String, String> = emptyMap(),
): FeedItem.Section = FeedItem.Section(
    id = id,
    title = title,
    subtitle = subtitle,
    style = style,
    layout = layout,
    numbered = numbered,
    items = map(MediaItem::toFeedItem),
    more = more,
    extras = extras,
)

/**
 * Wraps this list of [FeedCard]s ([FeedItem.Media] and/or [FeedItem.Category]) as a titled
 * [FeedItem.Section] shelf. See [FeedItem].
 */
@JvmName("cardsToSection")
public fun List<FeedCard>.toSection(
    id: String,
    title: String,
    subtitle: String? = null,
    style: MediaCardStyle = MediaCardStyle.Auto,
    categoryStyle: CategoryStyle = CategoryStyle.Auto,
    layout: SectionLayout = SectionLayout.Horizontal(),
    numbered: Boolean = false,
    more: FeedRef? = null,
    extras: Map<String, String> = emptyMap(),
): FeedItem.Section = FeedItem.Section(
    id = id,
    title = title,
    subtitle = subtitle,
    style = style,
    categoryStyle = categoryStyle,
    layout = layout,
    numbered = numbered,
    items = this,
    more = more,
    extras = extras,
)

/**
 * DSL builder backing [section].
 */
@EchoModelDsl
public class SectionBuilder internal constructor(
    private val id: String,
    private val title: String,
) {
    /** Optional short secondary heading beneath [title]. */
    public var subtitle: String? = null

    /** Card presentation style for media entries ([MediaCardStyle.Auto] by default). */
    public var style: MediaCardStyle = MediaCardStyle.Auto

    /** Tile presentation style for category entries ([CategoryStyle.Auto] by default). */
    public var categoryStyle: CategoryStyle = CategoryStyle.Auto

    /** Section arrangement ([SectionLayout.Horizontal] by default). */
    public var layout: SectionLayout = SectionLayout.Horizontal()

    /** Auto-numbers entries `1..N` when `true`. */
    public var numbered: Boolean = false

    /** Optional "see more" child feed target. */
    public var more: FeedRef? = null

    private val entries = mutableListOf<FeedCard>()
    private val extraMap = linkedMapOf<String, String>()

    /** Appends an already-built [FeedCard] ([FeedItem.Media] or [FeedItem.Category]). */
    public fun card(card: FeedCard) {
        entries += card
    }

    /** Appends a [MediaItem] card with optional per-card presentation overrides. */
    public fun card(
        item: MediaItem,
        style: MediaCardStyle = MediaCardStyle.Auto,
        kicker: String? = null,
        rank: Int? = null,
        tint: CardColor = CardColor.Auto,
        tracks: List<Track> = emptyList(),
        loadTracks: Boolean = false,
    ) {
        entries += FeedItem.Media(
            item = item,
            style = style,
            kicker = kicker,
            rank = rank,
            tint = tint,
            tracks = tracks,
            loadTracks = loadTracks,
        )
    }

    /** Appends all [MediaItem]s using default [FeedItem.Media] wrappers. */
    public fun items(values: List<MediaItem>) {
        values.mapTo(entries, MediaItem::toFeedItem)
    }

    /** Appends a [FeedItem.Category] tile directly into this section. */
    public fun category(
        id: String,
        title: String,
        subtitle: String? = null,
        image: CategoryImage? = null,
        backgroundColor: CardColor = CardColor.None,
        style: CategoryStyle = CategoryStyle.Auto,
        feed: FeedRef? = null,
        actions: Set<ItemAction> = emptySet(),
        extras: Map<String, String> = emptyMap(),
    ) {
        entries += FeedItem.Category(
            id = id,
            title = title,
            subtitle = subtitle,
            image = image,
            backgroundColor = backgroundColor,
            style = style,
            feed = feed,
            extras = extras,
            actions = actions,
        )
    }

    /** Appends all [FeedItem.Category] tiles into this section. */
    public fun categories(values: List<FeedItem.Category>) {
        entries += values
    }

    /** Populates provider metadata entries in [FeedItem.Section.extras]. */
    public fun extras(block: MutableMap<String, String>.() -> Unit) {
        extraMap.apply(block)
    }

    /** Inserts a single key-value pair into [FeedItem.Section.extras]. */
    public fun extra(key: String, value: String) {
        extraMap[key] = value
    }

    internal fun build(): FeedItem.Section = FeedItem.Section(
        id = id,
        title = title,
        subtitle = subtitle,
        style = style,
        categoryStyle = categoryStyle,
        layout = layout,
        numbered = numbered,
        items = entries.toList(),
        more = more,
        extras = extraMap.toMap(),
    )
}

/**
 * Builds a [FeedItem.Section] via [SectionBuilder] DSL.
 */
public fun section(
    id: String,
    title: String,
    block: SectionBuilder.() -> Unit,
): FeedItem.Section = SectionBuilder(id, title).apply(block).build()

/**
 * Returns all [MediaItem]s contained in this [FeedItem.Section].
 */
public fun FeedItem.Section.mediaItems(): List<MediaItem> =
    items.mapNotNull { (it as? FeedItem.Media)?.item }

/**
 * Returns all [FeedItem.Media] cards contained in this [FeedItem.Section].
 */
public fun FeedItem.Section.mediaCards(): List<FeedItem.Media> =
    items.filterIsInstance<FeedItem.Media>()

/**
 * Returns all [FeedItem.Category] tiles contained in this [FeedItem.Section].
 */
public fun FeedItem.Section.categories(): List<FeedItem.Category> =
    items.filterIsInstance<FeedItem.Category>()

/**
 * Wraps each [MediaItem] in this list as a [FeedItem.Media] and returns a [FeedPage].
 *
 * ```kotlin
 * val tracks = listOf(track("t-1", "Midnight"))
 * val page = tracks.toMediaFeedPage(nextCursor = "page-2")
 * ```
 *
 * @see toFeedPage
 * @see FeedItem.Media
 */
public fun List<MediaItem>.toMediaFeedPage(
    style: MediaCardStyle = MediaCardStyle.Auto,
    nextCursor: String? = null,
    tabs: List<Tab>? = null,
    buttons: FeedButtons? = null,
): FeedPage<FeedItem.Media> = map { it.toFeedItem(style = style) }.toFeedPage(
    nextCursor = nextCursor,
    tabs = tabs,
    buttons = buttons,
)

/**
 * Flattens all [Track] entries present in this list of [FeedItem]s, preserving display order
 * across [FeedItem.Media] and [FeedItem.Section].
 */
public fun List<FeedItem>.extractTracks(): List<Track> = buildList {
    for (entry in this@extractTracks) {
        when (entry) {
            is FeedItem.Media -> (entry.item as? Track)?.let(::add)
            is FeedItem.Section -> {
                for (card in entry.items) {
                    if (card is FeedItem.Media) {
                        (card.item as? Track)?.let(::add)
                    }
                }
            }
            is FeedItem.Category,
            is FeedItem.Header,
            is FeedItem.Custom,
            -> Unit
        }
    }
}

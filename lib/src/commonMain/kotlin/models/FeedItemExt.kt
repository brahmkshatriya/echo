package dev.brahmkshatriya.echo.models

/**
 * Wraps this [MediaItem] as a standalone [FeedItem.Media] entry. See [FeedItem].
 */
public fun MediaItem.toFeedItem(): FeedItem.Media = FeedItem.Media(this)

/**
 * Wraps this list of [MediaItem]s as a titled [FeedItem.Section] shelf. See [FeedItem].
 */
public fun List<MediaItem>.toSection(
    id: String,
    title: String,
    subtitle: String? = null,
    layout: FeedItem.Layout = FeedItem.Layout.Horizontal,
    more: FeedRef? = null,
    extras: Map<String, String> = emptyMap(),
): FeedItem.Section = FeedItem.Section(
    id = id,
    title = title,
    subtitle = subtitle,
    layout = layout,
    items = this,
    more = more,
    extras = extras,
)

/**
 * Wraps this list of [Track]s as a titled [FeedItem.TrackList] shelf. See [FeedItem].
 */
public fun List<Track>.toTrackList(
    id: String,
    title: String,
    subtitle: String? = null,
    layout: FeedItem.Layout = FeedItem.Layout.Horizontal,
    more: FeedRef? = null,
    extras: Map<String, String> = emptyMap(),
): FeedItem.TrackList = FeedItem.TrackList(
    id = id,
    title = title,
    subtitle = subtitle,
    layout = layout,
    tracks = this,
    more = more,
    extras = extras,
)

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
    nextCursor: String? = null,
    tabs: List<Tab>? = null,
    buttons: FeedButtons? = null,
): FeedPage<FeedItem.Media> = map(MediaItem::toFeedItem).toFeedPage(
    nextCursor = nextCursor,
    tabs = tabs,
    buttons = buttons,
)

/**
 * Flattens all [Track] entries present in this list of [FeedItem]s, preserving display order
 * across [FeedItem.TrackList], [FeedItem.Media], and [FeedItem.Section].
 */
public fun List<FeedItem>.extractTracks(): List<Track> = buildList {
    for (entry in this@extractTracks) {
        when (entry) {
            is FeedItem.TrackList -> addAll(entry.tracks)
            is FeedItem.Media -> (entry.item as? Track)?.let(::add)
            is FeedItem.Section -> entry.items.filterIsInstance<Track>().forEach(::add)
            is FeedItem.Categories,
            is FeedItem.Category,
            is FeedItem.Header,
            is FeedItem.Custom,
            -> Unit
        }
    }
}

package dev.brahmkshatriya.echo.models

/**
 * Flattens all [Track] entries present in this list of [FeedItem]s, preserving display order
 * across [StandardFeedItem.TrackList], [StandardFeedItem.Media], and [StandardFeedItem.Section].
 */
public fun List<FeedItem>.extractTracks(): List<Track> = buildList {
    for (entry in this@extractTracks) {
        when (entry) {
            is StandardFeedItem.TrackList -> addAll(entry.tracks)
            is StandardFeedItem.Media -> (entry.item as? Track)?.let(::add)
            is StandardFeedItem.Section -> entry.items.filterIsInstance<Track>().forEach(::add)
            else -> Unit
        }
    }
}

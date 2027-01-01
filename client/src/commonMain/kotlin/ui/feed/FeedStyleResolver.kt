package dev.brahmkshatriya.echo.app.ui.feed

import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.CardColor
import dev.brahmkshatriya.echo.models.CategoryImage
import dev.brahmkshatriya.echo.models.CategoryStyle
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.MediaCardStyle
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.SectionLayout
import dev.brahmkshatriya.echo.models.Track

/**
 * Deterministic semantic style resolution for [FeedItem.Section] media entries.
 * Never depends on viewport width so card presentation remains consistent across phone and desktop.
 */
internal fun resolveSectionMediaStyle(
    section: FeedItem.Section,
    mediaCards: List<FeedItem.Media>,
): MediaCardStyle {
    if (section.style != MediaCardStyle.Auto) return section.style
    if (mediaCards.isEmpty()) return MediaCardStyle.Square

    if (mediaCards.any { it.isCardedList }) return MediaCardStyle.Rich

    val items = mediaCards.map { it.item }
    val tracks = items.filterIsInstance<Track>()
    val allTracks = tracks.size == items.size
    val layout = section.layout

    if (allTracks) {
        val wideCount = tracks.count { it.type == Track.Type.HorizontalVideo || it.type == Track.Type.Episode }
        if (wideCount * 2 >= tracks.size) return MediaCardStyle.Wide

        val videoSongCount = tracks.count { it.type == Track.Type.VideoSong }
        if (videoSongCount * 2 >= tracks.size) {
            return when (layout) {
                is SectionLayout.Horizontal -> if (layout.rows == 1) MediaCardStyle.Wide else MediaCardStyle.Row
                SectionLayout.Grid -> MediaCardStyle.Wide
                SectionLayout.Vertical -> MediaCardStyle.Row
            }
        }

        val portraitCount = tracks.count { it.type == Track.Type.Video || it.type == Track.Type.Movie }
        if (portraitCount * 2 >= tracks.size) return MediaCardStyle.Portrait

        val podcastCount = tracks.count { it.type == Track.Type.Podcast }
        if (podcastCount * 2 >= tracks.size) {
            val hasBlurbs = tracks.any { !it.description.isNullOrBlank() }
            return when (layout) {
                SectionLayout.Vertical, SectionLayout.Grid -> MediaCardStyle.Rich
                is SectionLayout.Horizontal -> when {
                    layout.rows >= 2 -> MediaCardStyle.Row
                    hasBlurbs -> MediaCardStyle.Rich
                    else -> MediaCardStyle.Square
                }
            }
        }

        return when (layout) {
            is SectionLayout.Horizontal -> if (layout.rows >= 2) MediaCardStyle.Row else MediaCardStyle.Square
            SectionLayout.Grid -> MediaCardStyle.Row
            SectionLayout.Vertical -> MediaCardStyle.Row
        }
    }

    val albums = items.filterIsInstance<Album>()
    if (albums.size == items.size) {
        val bookCount = albums.count { it.type == Album.Type.Audiobook || it.type == Album.Type.Book }
        if (bookCount * 2 >= albums.size) {
            val hasBlurbs = albums.any { !it.description.isNullOrBlank() }
            return when (layout) {
                SectionLayout.Vertical, SectionLayout.Grid -> MediaCardStyle.Rich
                is SectionLayout.Horizontal -> if (layout.rows == 1 && hasBlurbs) MediaCardStyle.Rich else MediaCardStyle.Square
            }
        }
    }

    if (section.numbered && items.all { it is Artist }) {
        return MediaCardStyle.Portrait
    }

    if (mediaCards.any { !it.kicker.isNullOrBlank() } &&
        (layout is SectionLayout.Horizontal && layout.rows == 1 || layout == SectionLayout.Grid)
    ) {
        return MediaCardStyle.Portrait
    }

    return when (layout) {
        SectionLayout.Vertical -> MediaCardStyle.Row
        is SectionLayout.Horizontal, SectionLayout.Grid -> MediaCardStyle.Square
    }
}

/**
 * Resolves the effective style for a single [FeedItem.Media] inside a section, allowing per-card overrides.
 */
internal fun resolveSectionCardStyle(
    card: FeedItem.Media,
    sectionStyle: MediaCardStyle,
): MediaCardStyle = when {
    card.style != MediaCardStyle.Auto -> card.style
    card.isCardedList -> MediaCardStyle.Rich
    else -> sectionStyle
}

/**
 * Deterministic semantic style resolution for standalone [FeedItem.Media] runs (Search, Library, Dynamic Feeds).
 * Pure non-track runs (Albums / Playlists / Radios / Artists) resolve to [MediaCardStyle.Square] consistently
 * on both phone and desktop.
 */
internal fun resolveStandaloneMediaStyle(
    card: FeedItem.Media,
    isPureNonTrackRun: Boolean,
    suppressVideoCards: Boolean,
    numberedMediaRows: Boolean,
): MediaCardStyle {
    if (card.style != MediaCardStyle.Auto) return card.style
    if (card.isCardedList) return MediaCardStyle.Rich

    when (val item = card.item) {
        is Track -> {
            if (!suppressVideoCards && !numberedMediaRows) {
                when (item.type) {
                    Track.Type.HorizontalVideo, Track.Type.Episode -> return MediaCardStyle.Wide
                    Track.Type.Video, Track.Type.Movie -> return MediaCardStyle.Portrait
                    Track.Type.Podcast -> return MediaCardStyle.Rich
                    Track.Type.Song, Track.Type.VideoSong -> Unit
                }
            }
            return MediaCardStyle.Row
        }
        is Album -> {
            if ((item.type == Album.Type.Audiobook || item.type == Album.Type.Book) &&
                !item.description.isNullOrBlank()
            ) {
                return MediaCardStyle.Rich
            }
        }
        else -> Unit
    }

    return if (!numberedMediaRows && isPureNonTrackRun) {
        MediaCardStyle.Square
    } else {
        MediaCardStyle.Row
    }
}

/**
 * Resolves the effective [CategoryStyle] for a [FeedItem.Category] in a given [SectionLayout].
 */
internal fun resolveCategoryStyle(
    category: FeedItem.Category,
    sectionStyle: CategoryStyle = CategoryStyle.Auto,
    layout: SectionLayout = SectionLayout.Grid,
): CategoryStyle {
    val explicit = when {
        category.style != CategoryStyle.Auto -> category.style
        sectionStyle != CategoryStyle.Auto -> sectionStyle
        else -> CategoryStyle.Auto
    }
    if (explicit != CategoryStyle.Auto) return explicit

    return when (category.image) {
        is CategoryImage.Cover -> CategoryStyle.Poster
        is CategoryImage.Angled -> CategoryStyle.Card
        is CategoryImage.Start -> CategoryStyle.Tile
        null -> when {
            layout is SectionLayout.Horizontal &&
                layout.rows == 1 &&
                category.subtitle.isNullOrBlank() &&
                category.backgroundColor == CardColor.None -> CategoryStyle.Chip
            else -> CategoryStyle.Tile
        }
    }
}

/**
 * Returns `true` for detailed category tile runs (e.g. folder/directory listings with a start
 * thumbnail or neutral surface plus a subtitle) that need wider responsive grid cells (`1` column
 * full-width on phone, scaling cleanly to `2..4` columns on tablet/desktop).
 */
internal fun isWideCategoryRun(
    categories: List<FeedItem.Category>,
    resolvedStyle: CategoryStyle,
): Boolean {
    if (resolvedStyle != CategoryStyle.Tile) return false
    if (categories.none { !it.subtitle.isNullOrBlank() }) return false
    return categories.any { it.image is CategoryImage.Start || it.backgroundColor == CardColor.None }
}

/**
 * Clamps horizontal stacked rows for tall/rich card styles so they never become cramped.
 */
internal fun effectiveHorizontalRows(
    requestedRows: Int,
    style: MediaCardStyle,
): Int = when (style) {
    MediaCardStyle.Rich -> 1
    MediaCardStyle.Wide -> requestedRows.coerceIn(1, 2)
    MediaCardStyle.Portrait -> requestedRows.coerceIn(1, 2)
    MediaCardStyle.Auto,
    MediaCardStyle.Row,
    MediaCardStyle.Square,
    MediaCardStyle.Tile,
    -> requestedRows.coerceIn(1, 4)
}

internal val FeedItem.Media.isCardedList: Boolean
    get() = item is MediaList && (tracks.isNotEmpty() || loadTracks)

internal fun FeedItem.Section.pureTracksOrNull(): List<Track>? {
    if (items.isEmpty()) return null
    val tracks = ArrayList<Track>(items.size)
    for (card in items) {
        val media = card as? FeedItem.Media ?: return null
        val track = media.item as? Track ?: return null
        tracks += track
    }
    return tracks
}

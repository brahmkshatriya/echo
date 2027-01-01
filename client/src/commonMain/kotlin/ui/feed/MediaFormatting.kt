package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.ui.graphics.Color
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.PartialDate
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Track
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_album
import echo.client.generated.resources.ic_artist
import echo.client.generated.resources.ic_headphones
import echo.client.generated.resources.ic_library_music
import echo.client.generated.resources.ic_music
import echo.client.generated.resources.ic_sensors
import org.jetbrains.compose.resources.DrawableResource

private val MONTH_NAMES = listOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)

internal fun formatDurationMs(durationMs: Long?): String? {
    if (durationMs == null || durationMs <= 0L) return null
    val totalSeconds = durationMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    val secStr = seconds.toString().padStart(2, '0')
    return if (hours > 0L) {
        "$hours:${minutes.toString().padStart(2, '0')}:$secStr"
    } else {
        "$minutes:$secStr"
    }
}

internal fun formatCompactCount(value: Long): String {
    val abs = if (value < 0L) -value else value
    val prefix = if (value < 0L) "-" else ""
    return when {
        abs >= 1_000_000_000L -> "$prefix${formatOneDecimal(abs, 1_000_000_000L)}B"
        abs >= 1_000_000L -> "$prefix${formatOneDecimal(abs, 1_000_000L)}M"
        abs >= 1_000L -> "$prefix${formatOneDecimal(abs, 1_000L)}K"
        else -> value.toString()
    }
}

private val FOLLOWER_COUNT_SUBTITLE_REGEX =
    Regex("""^[\d,.\s]+[kKmMbB]?\s+followers?$""", RegexOption.IGNORE_CASE)

internal fun formatFollowerCountLabel(count: Long): String =
    if (count == 1L) "1 follower" else "${formatCompactCount(count)} followers"

internal fun isFollowerCountSubtitle(subtitle: String): Boolean =
    FOLLOWER_COUNT_SUBTITLE_REGEX.matches(subtitle.trim())

private fun formatOneDecimal(value: Long, unit: Long): String {
    val tenths = (value * 10L) / unit
    val whole = tenths / 10L
    val frac = tenths % 10L
    return if (frac == 0L || whole >= 100L) "$whole" else "$whole.$frac"
}

internal fun formatPartialDate(date: PartialDate?): String? {
    if (date == null) return null
    val monthIdx = date.month?.minus(1)
    if (monthIdx == null || monthIdx !in MONTH_NAMES.indices) {
        return date.year.toString()
    }
    val monthName = MONTH_NAMES[monthIdx]
    val day = date.day
    return if (day != null && day in 1..31) {
        "$monthName $day, ${date.year}"
    } else {
        "$monthName ${date.year}"
    }
}

internal fun playabilityReason(playability: Playability): String? = when (playability) {
    Playability.Playable -> null
    Playability.RegionLocked -> "Unavailable in your region"
    Playability.Unreleased -> "Not yet released"
    is Playability.Unavailable -> playability.reason?.takeIf { it.isNotBlank() } ?: "Unavailable"
}

internal fun mediaTypeLabel(item: MediaItem): String = when (item) {
    is Track -> when (item.type) {
        Track.Type.Song, Track.Type.VideoSong -> "Song"
        Track.Type.Podcast -> "Podcast"
        Track.Type.Video, Track.Type.HorizontalVideo -> "Video"
        Track.Type.Movie -> "Movie"
        Track.Type.Episode -> "Episode"
    }
    is Album -> when (item.type) {
        Album.Type.Album -> "Album"
        Album.Type.Single -> "Single"
        Album.Type.Ep -> "EP"
        Album.Type.Compilation -> "Compilation"
        Album.Type.Live -> "Live"
        Album.Type.Show -> "Show"
        Album.Type.Book -> "Book"
        Album.Type.Audiobook -> "Audiobook"
        Album.Type.Soundtrack -> "Soundtrack"
    }
    is Artist -> "Artist"
    is Playlist -> "Playlist"
    is Radio -> "Radio"
}

internal fun trackCountUnitLabel(item: MediaList, count: Long): String {
    val plural = count != 1L
    return when (item) {
        is Album -> when (item.type) {
            Album.Type.Show -> if (plural) "episodes" else "episode"
            Album.Type.Book, Album.Type.Audiobook -> if (plural) "chapters" else "chapter"
            else -> if (plural) "songs" else "song"
        }
        else -> if (plural) "tracks" else "track"
    }
}

internal fun mediaTypeIcon(item: MediaItem): DrawableResource = when (item) {
    is Track -> Res.drawable.ic_music
    is Album -> Res.drawable.ic_album
    is Artist -> Res.drawable.ic_artist
    is Playlist -> Res.drawable.ic_library_music
    is Radio -> Res.drawable.ic_sensors
}

internal fun mediaTitleInlineIcon(item: MediaItem): DrawableResource? = when (item) {
    is Playlist -> Res.drawable.ic_library_music
    is Radio -> Res.drawable.ic_sensors
    is Album -> when (item.type) {
        Album.Type.Audiobook, Album.Type.Book -> Res.drawable.ic_headphones
        else -> Res.drawable.ic_album
    }
    is Track, is Artist -> null
}

private val SUBTITLE_SEGMENT_SPLIT_REGEX = Regex("""\s*[•·|/,–—-]\s*""")
private val YEAR_ONLY_REGEX = Regex("""^\d{4}$""")
private val TRACK_COUNT_UNITS = listOf("song", "track", "episode", "chapter")

internal fun formatMediaSubtitle(
    item: MediaItem,
    omitDuration: Boolean = false,
    omitSortDuration: Boolean = omitDuration,
    omitAlbum: Boolean = false,
    subtitleContext: LocalTransformSubtitleContext? = null,
): String? {
    val isUnavailableTrack = item is Track && item.playability != Playability.Playable
    val base = if (isUnavailableTrack) {
        playabilityReason(item.playability)
    } else {
        when (item) {
            is Track -> item.subtitle?.takeIf { it.isNotBlank() } ?: buildTrackDefaultSubtitle(item, omitDuration)
            is MediaList -> item.subtitle?.takeIf { it.isNotBlank() } ?: buildListDefaultSubtitle(item)
            is Artist -> item.subtitle?.takeIf { it.isNotBlank() }
        }
    }
    val decorated = appendLocalTransformSubtitleContext(
        item = item,
        baseSubtitle = base,
        omitSortDuration = omitSortDuration,
        omitAlbum = omitAlbum,
        subtitleContext = subtitleContext,
    )
    if (isUnavailableTrack) return decorated
    val explicitPrefix = if (item.isExplicit) "\uD83C\uDD74 " else ""
    return decorated?.let { "$explicitPrefix$it" }
}

private fun appendLocalTransformSubtitleContext(
    item: MediaItem,
    baseSubtitle: String?,
    omitSortDuration: Boolean,
    omitAlbum: Boolean,
    subtitleContext: LocalTransformSubtitleContext?,
): String? {
    if (subtitleContext == null) return baseSubtitle
    val prefixes = mutableListOf<String>()

    subtitleContext.sortOption?.let { sortOption ->
        val sortTag = formatLocalSortSubtitleTag(
            item = item,
            sortOption = sortOption,
            omitDuration = omitSortDuration,
            omitAlbum = omitAlbum,
        )
        if (sortTag != null && !subtitleAlreadyContainsSortTag(item, baseSubtitle, sortTag, sortOption)) {
            prefixes += sortTag
        }
    }

    if (subtitleContext.showTypeTag) {
        val typeLabel = mediaTypeLabel(item)
        if (!subtitleAlreadyContainsSegment(baseSubtitle, typeLabel) &&
            prefixes.none { subtitleAlreadyContainsSegment(it, typeLabel) }
        ) {
            prefixes += typeLabel
        }
    }

    if (prefixes.isEmpty()) return baseSubtitle
    return buildList {
        addAll(prefixes)
        baseSubtitle?.takeIf { it.isNotBlank() }?.let(::add)
    }.joinToString(" • ")
}

private fun formatLocalSortSubtitleTag(
    item: MediaItem,
    sortOption: LocalFeedSortOption,
    omitDuration: Boolean,
    omitAlbum: Boolean,
): String? = when (sortOption) {
    LocalFeedSortOption.Title,
    LocalFeedSortOption.Subtitle,
    -> null
    LocalFeedSortOption.Duration -> {
        if (omitDuration && item is Track) {
            null
        } else {
            val ms = when (item) {
                is Track -> item.durationMs
                is MediaList -> item.durationMs
                is Artist -> null
            }
            formatDurationMs(ms)
        }
    }
    LocalFeedSortOption.Date -> {
        val date = when (item) {
            is Track -> item.releaseDate
            is MediaList -> item.date
            is Artist -> null
        }
        formatPartialDate(date)
    }
    LocalFeedSortOption.DateAdded -> {
        val added = (item as? Track)?.playlistAddedDate ?: return null
        formatPartialDate(added)?.let { "Added $it" }
    }
    LocalFeedSortOption.Artists -> {
        val artists = when (item) {
            is Track -> item.artists
            is MediaList -> item.artists
            is Artist -> emptyList()
        }
        artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }
    }
    LocalFeedSortOption.Album -> {
        if (omitAlbum && item is Track) null else (item as? Track)?.album?.title?.takeIf { it.isNotBlank() }
    }
    LocalFeedSortOption.Tracks -> {
        val list = item as? MediaList ?: return null
        val count = list.trackCount ?: return null
        "$count ${trackCountUnitLabel(list, count)}"
    }
}

private fun subtitleAlreadyContainsSortTag(
    item: MediaItem,
    baseSubtitle: String?,
    tag: String,
    sortOption: LocalFeedSortOption,
): Boolean = !baseSubtitle.isNullOrBlank() && when (sortOption) {
    LocalFeedSortOption.Date -> if (YEAR_ONLY_REGEX.matches(tag)) {
        subtitleAlreadyContainsSegment(baseSubtitle, tag)
    } else {
        baseSubtitle.contains(tag, ignoreCase = true)
    }
    LocalFeedSortOption.Artists -> {
        val firstArtist = when (item) {
            is Track -> item.artists.firstOrNull()?.name
            is MediaList -> item.artists.firstOrNull()?.name
            is Artist -> null
        }
        baseSubtitle.contains(tag, ignoreCase = true) ||
            (firstArtist != null && baseSubtitle.contains(firstArtist, ignoreCase = true))
    }
    LocalFeedSortOption.Tracks -> {
        val count = (item as? MediaList)?.trackCount
        baseSubtitle.contains(tag, ignoreCase = true) ||
            (count != null && subtitleHasTrackCount(baseSubtitle, count))
    }
    LocalFeedSortOption.Title,
    LocalFeedSortOption.Subtitle,
    LocalFeedSortOption.Duration,
    LocalFeedSortOption.DateAdded,
    LocalFeedSortOption.Album,
    -> baseSubtitle.contains(tag, ignoreCase = true)
}

private fun subtitleHasTrackCount(subtitle: String, count: Long): Boolean {
    val lower = subtitle.lowercase()
    return TRACK_COUNT_UNITS.any { unit ->
        lower.contains("$count $unit")
    }
}

private fun subtitleAlreadyContainsSegment(subtitle: String?, token: String): Boolean =
    !subtitle.isNullOrBlank() && subtitle.split(SUBTITLE_SEGMENT_SPLIT_REGEX).any { segment ->
        segment.trim().equals(token, ignoreCase = true)
    }

internal fun trackPlayedProgressFraction(track: Track): Float? {
    val played = track.playedDurationMs ?: return null
    val duration = track.durationMs ?: return null
    if (played <= 0L || duration <= 0L) return null
    return (played.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
}

internal fun formatRemainingDurationMs(remainingMs: Long): String {
    val totalSeconds = (remainingMs.coerceAtLeast(0L) + 999L) / 1000L
    if (totalSeconds < 60L) return "${totalSeconds}s left"
    val totalMinutes = (totalSeconds + 30L) / 60L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L && minutes > 0L -> "${hours}h ${minutes}m left"
        hours > 0L -> "${hours}h left"
        else -> "${minutes}m left"
    }
}

internal fun formatTrackProgressSummary(track: Track): String? {
    val played = track.playedDurationMs?.takeIf { it > 0L } ?: return null
    val duration = track.durationMs?.takeIf { it > 0L }
    if (duration == null) {
        return formatDurationMs(played)?.let { "From $it" }
    }
    val remaining = duration - played
    if (remaining <= 2_000L || played * 100L >= duration * 99L) {
        return "Played"
    }
    return if (
        track.type == Track.Type.Podcast ||
        track.type == Track.Type.Movie ||
        track.type == Track.Type.Episode
    ) {
        formatRemainingDurationMs(remaining)
    } else {
        val playedText = formatDurationMs(played) ?: return null
        val durationText = formatDurationMs(duration) ?: return null
        "$playedText / $durationText"
    }
}

private fun buildTrackDefaultSubtitle(track: Track, omitDuration: Boolean): String? {
    val parts = buildList {
        if (!omitDuration) {
            val progressOrDuration = formatTrackProgressSummary(track) ?: formatDurationMs(track.durationMs)
            progressOrDuration?.let(::add)
        }
        val artistsText = track.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }
        if (artistsText != null) add(artistsText)
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
}

private fun buildListDefaultSubtitle(list: MediaList): String? {
    val artistsText = list.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }
    if (artistsText != null) return artistsText
    val count = list.trackCount ?: return null
    return "$count ${trackCountUnitLabel(list, count)}"
}

internal fun isItemCurrentlyPlaying(
    session: PlayerSession,
    extensionId: String,
    item: MediaItem,
): Boolean {
    if (!session.isPlaying) return false
    val current = session.currentMedia ?: return false
    if (current.extensionId != extensionId) return false
    val sourceTrack = current.sourceTrack ?: return false
    return when (item) {
        is Track -> sourceTrack.id == item.id
        is Album -> sourceTrack.album?.id == item.id
        is Artist -> sourceTrack.artists.any { it.id == item.id }
        is Playlist, is Radio -> false
    }
}

internal fun parseHexColorOrNull(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    val cleaned = hex.trim().removePrefix("#")
    val value = cleaned.toLongOrNull(16) ?: return null
    return when (cleaned.length) {
        6 -> Color(0xFF000000L or value)
        8 -> Color(value)
        else -> null
    }
}

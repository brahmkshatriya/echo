package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.PlaybackContext
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.kmedianotification.MediaSession

enum class MediaKind {
    Audio,
    Video,
}

/** An alternate source supplied by the media provider, rather than a transcoding preset. */
@Immutable
data class MediaQuality(
    val id: String,
    val label: String,
    val uri: String,
    val mimeType: String? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val bitrateEstimated: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val streamableId: String? = null,
    val isResolved: Boolean = true,
    val source: PlayableSource? = null,
    val replayGain: ReplayGain? = null,
) {
    init {
        require(id.isNotBlank() && label.isNotBlank() && (!isResolved || uri.isNotBlank() || source != null))
        require(bitrate == null || bitrate > 0)
        require(sampleRate == null || sampleRate > 0)
        require(bitDepth == null || bitDepth > 0)
    }

    val format: String
        get() = resolveAudioCodecName(mimeType = mimeType, uri = uri)
}

/** Media identity is independent of its position or number of occurrences in a queue. */
@Immutable
data class PlayableMedia(
    val id: String,
    val uri: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val artworkUri: String? = null,
    val durationMs: Long? = null,
    val kind: MediaKind = MediaKind.Audio,
    val mimeType: String? = null,
    /** Additional encodings of the same recording. The original [PlayableMedia.uri] is always available. */
    val qualities: List<MediaQuality> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val extensionId: String? = null,
    val sourceTrack: Track? = null,
    val isStreamResolved: Boolean = true,
    val source: PlayableSource? = null,
) {
    init {
        require(qualities.none { it.id == "original" }) { "The original quality is implicit" }
        require(qualities.map { it.id }.distinct().size == qualities.size) {
            "Quality IDs must be unique"
        }
    }

    val startPositionMs: Float
        get() = sourceTrack?.playedDurationMs?.takeIf { it > 0L }?.toFloat() ?: 0f

    val availableQualities: List<MediaQuality>
        get() = when {
            qualities.isNotEmpty() && (
                (uri.isBlank() && !isStreamResolved) ||
                    qualities.any {
                        it.streamableId != null ||
                            (uri.isNotBlank() && it.uri == uri) ||
                            (source != null && it.source == source)
                    }
                ) -> qualities
            else -> listOf(
                MediaQuality(
                    id = "original",
                    label = "Original",
                    uri = uri,
                    mimeType = mimeType,
                    headers = headers,
                    isResolved = isStreamResolved,
                    source = source,
                    replayGain = source?.replayGain,
                ),
            ) + qualities
        }
}

enum class QueueMainTab {
    Home,
    Search,
    Library,
}

/**
 * Structured origin for a [PlayerQueue] or an individual [QueueEntry], powering
 * "Playing From" labels, tap-to-open navigation, radio seeding, and tracker context.
 */
@Immutable
sealed interface QueueSource {
    val headerLabel: String
    val title: String
    val mediaContext: MediaItem? get() = null
    fun toPlaybackContext(): PlaybackContext?

    @Immutable
    data class Media(
        val extensionId: String,
        val item: MediaItem,
        override val title: String = item.title,
    ) : QueueSource {
        override val headerLabel: String
            get() = when (item) {
                is Album -> "Playing from Album"
                is Playlist -> "Playing from Playlist"
                is Artist -> "Playing from Artist"
                is Radio -> "Playing from Radio"
                is Track -> "Playing from"
            }

        override val mediaContext: MediaItem?
            get() = if (item is Track) null else item

        override fun toPlaybackContext(): PlaybackContext? =
            if (item is Track) null else PlaybackContext.Media(item)
    }

    @Immutable
    data class Feed(
        val extensionId: String,
        val ref: FeedRef,
        override val title: String,
        val subtitle: String? = null,
        val accentImage: ImageSource? = null,
        val accentHexColor: String? = null,
        val accentSeedKey: String? = null,
    ) : QueueSource {
        override val headerLabel: String = "Playing from"

        override fun toPlaybackContext(): PlaybackContext {
            val resolvedRef = if (ref.title.isNullOrBlank() && title.isNotBlank()) {
                ref.copy(title = title)
            } else {
                ref
            }
            return PlaybackContext.Feed(resolvedRef)
        }
    }

    @Immutable
    data class Search(
        val extensionId: String,
        val query: String,
        val activeTab: Tab? = null,
        val shelfTitle: String? = null,
    ) : QueueSource {
        override val headerLabel: String
            get() = if (query.isNotBlank()) "Playing from Search" else "Playing from"

        override val title: String
            get() = when {
                query.isNotBlank() -> query
                !shelfTitle.isNullOrBlank() -> shelfTitle
                !activeTab?.title.isNullOrBlank() -> activeTab.title
                else -> "Search"
            }

        override fun toPlaybackContext(): PlaybackContext =
            PlaybackContext.Search(query = query, tab = activeTab)
    }

    @Immutable
    data class MainTab(
        val tab: QueueMainTab,
        val extensionId: String,
        val activeTab: Tab? = null,
        val shelfTitle: String? = null,
        val fallbackTitle: String = tab.name,
    ) : QueueSource {
        override val headerLabel: String
            get() = when (tab) {
                QueueMainTab.Home -> "Playing from Home"
                QueueMainTab.Library -> "Playing from Library"
                QueueMainTab.Search -> "Playing from Search"
            }

        override val title: String
            get() = shelfTitle?.takeIf { it.isNotBlank() }
                ?: activeTab?.title?.takeIf { it.isNotBlank() }
                ?: fallbackTitle.ifBlank { tab.name }

        override fun toPlaybackContext(): PlaybackContext = when (tab) {
            QueueMainTab.Home -> PlaybackContext.Home(tab = activeTab)
            QueueMainTab.Library -> PlaybackContext.Library(tab = activeTab)
            QueueMainTab.Search -> PlaybackContext.Search(query = "", tab = activeTab)
        }
    }

    @Immutable
    data class SingleTrack(
        val extensionId: String?,
        val track: Track,
        val extensionName: String? = null,
    ) : QueueSource {
        override val headerLabel: String
            get() = if (track.album != null) "Playing from Album" else "Playing from"

        override val title: String
            get() = track.album?.title?.takeIf { it.isNotBlank() }
                ?: extensionName?.takeIf { it.isNotBlank() }
                ?: "Queue"

        override fun toPlaybackContext(): PlaybackContext? = null
    }

    @Immutable
    data class ManualQueue(
        override val title: String = "Queue",
        override val headerLabel: String = "Playing from",
    ) : QueueSource {
        override fun toPlaybackContext(): PlaybackContext = PlaybackContext.Queue
    }
}

@Immutable
data class QueueEntry(
    val id: Int,
    val media: PlayableMedia,
    val sourceOverride: QueueSource? = null,
)

@Immutable
data class QueueSeed(
    val id: String,
    val title: String,
    val items: List<PlayableMedia>,
    val source: QueueSource? = null,
    val hasMorePages: Boolean = false,
)

enum class RepeatMode {
    Off,
    All,
    One;

    fun next(): RepeatMode =
        when (this) {
            Off -> All
            All -> One
            One -> Off
        }
}

@Immutable
data class PlayerQueue(
    val id: String,
    val title: String,
    val entries: List<QueueEntry>,
    val source: QueueSource? = null,
    val unshuffledOrder: List<Int> = entries.map { it.id },
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.Off,
    val hasMorePages: Boolean = false,
) {
    val entryIds = entries.map { it.id }
}

enum class SelectionReason {
    Manual,
    Automatic,
}

data class PlayerSelection(val entryId: Int, val reason: SelectionReason, val revision: Long)

data class PlaybackError(
    val id: Long,
    val title: String,
    val details: String,
    val header: String = "Playback Error",
    val subtitle: String? = null,
    val extensionId: String? = null,
    val echoError: EchoError? = null,
    val rawMessage: String? = null,
    val error: Throwable? = null,
    val onRetry: (() -> Unit)? = null,
)

data class PlaybackResumptionSnapshot(
    val items: List<QueueEntry>,
    val startIndex: Int,
    val startPositionMs: Long,
)

data class SystemMediaState(
    val media: PlayableMedia?,
    val playing: Boolean,
    val loading: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val canGoNext: Boolean,
    val canGoPrevious: Boolean,
    val speed: Double,
    val volume: Float = 1f,
    val shuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.Off,
    val entryId: Int? = null,
    val queue: List<QueueEntry> = emptyList(),
    val favourite: Boolean = false,
    val canFavourite: Boolean = false,
    val idle: Boolean = false,
)

interface SystemMediaSession : AutoCloseable {
    val notification: MediaSession

    fun activate()

    fun update(state: SystemMediaState)
}

internal fun ImageSource?.extractDisplayUri(): String? = when (this) {
    is ImageSource.Url -> url
    is ImageSource.Uri -> uri
    else -> null
}

internal fun isPlayableStreamable(streamable: Streamable): Boolean =
    streamable.kind == Streamable.Kind.Audio || streamable.kind == Streamable.Kind.Video

internal fun extractStreamableBitDepth(streamable: Streamable): Int? =
    streamable.extras["bitDepth"]?.toIntOrNull()?.takeIf { it > 0 }

internal fun formatStreamableLabel(streamable: Streamable): String {
    val bitrateLabel = normalizeBitrateToBps(streamable.bitrate)?.let { formatBitrateKbps(it) }
    val codec = resolveAudioCodecName(mimeType = streamable.mimeType).takeUnless { it == "Audio" }
    val bitDepth = extractStreamableBitDepth(streamable)?.let { "$it-bit" }
    return listOfNotNull(codec, bitDepth, bitrateLabel).joinToString(" · ")
        .ifBlank { streamable.kind.name }
}

internal fun sanitizeMediaQualityLabel(streamable: Streamable): String =
    streamable.label?.trim()?.takeIf(String::isNotBlank) ?: formatStreamableLabel(streamable)

internal fun sanitizeMediaQualityId(
    rawId: String?,
    index: Int,
    usedIds: MutableSet<String>,
): String {
    val trimmed = rawId?.trim().orEmpty()
    val base = when {
        trimmed.isEmpty() -> "stream_${index + 1}"
        trimmed == "original" -> "stream_original"
        else -> trimmed
    }
    if (usedIds.add(base)) return base
    var suffix = 2
    while (true) {
        val candidate = "${base}_$suffix"
        if (usedIds.add(candidate)) return candidate
        suffix++
    }
}

internal fun streamablesToUnresolvedMediaQualities(streamables: List<Streamable>): List<MediaQuality> {
    val usedIds = HashSet<String>(streamables.size * 2)
    return streamables.filter(::isPlayableStreamable).mapIndexed { index, streamable ->
        MediaQuality(
            id = sanitizeMediaQualityId(streamable.id, index, usedIds),
            label = sanitizeMediaQualityLabel(streamable),
            uri = "",
            mimeType = streamable.mimeType,
            bitrate = normalizeBitrateToBps(streamable.bitrate),
            sampleRate = streamable.sampleRate?.takeIf { it > 0 },
            bitDepth = extractStreamableBitDepth(streamable),
            streamableId = streamable.id,
            isResolved = false,
        )
    }
}

internal fun PlayableMedia.withUpdatedTrackMetadata(
    track: Track,
    fallbackCover: ImageSource? = null,
    updateUnresolvedHeaders: Boolean = true,
): PlayableMedia {
    val resolvedCover = track.cover ?: fallbackCover
    val resolvedArtworkUri = resolvedCover.extractDisplayUri() ?: artworkUri
    val resolvedHeaders = if (updateUnresolvedHeaders && !isStreamResolved) {
        (resolvedCover as? ImageSource.Url)?.headers ?: headers
    } else {
        headers
    }
    val mergedTrack = mergeTrackMetadataWithPrevious(previous = sourceTrack, updated = track)
    return copy(
        title = mergedTrack.title.ifBlank { title },
        artist = mergedTrack.artists.joinToString(", ") { it.name }.ifBlank { artist },
        album = mergedTrack.album?.title ?: album,
        artworkUri = resolvedArtworkUri,
        durationMs = mergedTrack.durationMs ?: durationMs,
        headers = resolvedHeaders,
        sourceTrack = mergedTrack,
    )
}

/**
 * Preserves previously discovered track-level auxiliary streamables (such as track canvases and
 * subtitles) and [Track.playedDurationMs] when a metadata refresh for the same track transiently
 * omits them (for example during an extension reload or short network timeout).
 */
private fun mergeTrackMetadataWithPrevious(previous: Track?, updated: Track): Track {
    if (previous == null || previous.id != updated.id) return updated
    val nextPlayedDuration = updated.playedDurationMs ?: previous.playedDurationMs
    val preservedAuxiliary = buildList {
        if (updated.streamables.none { it.kind == Streamable.Kind.BackgroundVideo }) {
            addAll(previous.streamables.filter { it.kind == Streamable.Kind.BackgroundVideo })
        }
        if (updated.streamables.none { it.kind == Streamable.Kind.Subtitle }) {
            addAll(previous.streamables.filter { it.kind == Streamable.Kind.Subtitle })
        }
    }
    if (nextPlayedDuration == updated.playedDurationMs && preservedAuxiliary.isEmpty()) {
        return updated
    }
    return updated.copy(
        playedDurationMs = nextPlayedDuration,
        streamables = if (preservedAuxiliary.isEmpty()) {
            updated.streamables
        } else {
            updated.streamables + preservedAuxiliary
        },
    )
}

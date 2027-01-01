package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.PlayerBackground
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope

/**
 * Capability DSL for track-matched and free-text lyrics ([EchoScope.lyrics]).
 *
 * - **Lookup (at least one required):** [forTrack] ([Capability.LyricsForTrack][dev.brahmkshatriya.echo.models.Capability.LyricsForTrack]),
 *   [search] ([Capability.LyricsSearch][dev.brahmkshatriya.echo.models.Capability.LyricsSearch])
 * - **Optional:** [load] (fetches [Lyrics.content] when candidates return `content = null`; Echo
 *   may resolve candidates eagerly during lookup)
 *
 * Echo's lyrics UI currently requests only page 1 (`cursor = null`) from [forTrack] and [search]
 * and presents up to 6 candidates, so rank the best matches first.
 *
 * ```kotlin
 * lyrics {
 *     forTrack { track, _ ->
 *         // Leave `content = null` when `load` fetches the body separately
 *         listOf(Lyrics(id = "l-1", title = track.title)).toFeedPage()
 *     }
 *     search { query, _ ->
 *         listOf(Lyrics(id = "l-1", title = query)).toFeedPage()
 *     }
 *     load { lyrics ->
 *         val lines = listOf(
 *             Lyrics.LineLyric(0L, 4_000L, "First line"),
 *             Lyrics.LineLyric(4_000L, 8_000L, "Second line"),
 *         )
 *         lyrics.copy(content = Lyrics.Line(lines))
 *     }
 * }
 * ```
 *
 * @see EchoScope.lyrics
 * @see Lyrics
 */
@EchoDsl
public interface LyricsFeatureScope : EchoServices {
    /** Cursor-paginated lyrics matching for a playing [Track]. See [LyricsFeatureScope]. */
    public fun forTrack(loader: suspend (track: Track, cursor: String?) -> FeedPage<Lyrics>)

    /** Cursor-paginated free-text lyrics search. See [LyricsFeatureScope]. */
    public fun search(loader: suspend (query: String, cursor: String?) -> FeedPage<Lyrics>)

    /** Resolves [Lyrics.content] for candidates returned with `content == null`. See [LyricsFeatureScope]. */
    public fun load(loader: suspend (Lyrics) -> Lyrics)
}

/**
 * Configuration DSL inside `tracker { mark { ... } }` for scrobbling / listen-marking
 * ([Capability.TrackerMark][dev.brahmkshatriya.echo.models.Capability.TrackerMark]).
 *
 * - **Required:** [thresholdMs], [handle]
 *
 * See [TrackerFeatureScope] for an example.
 *
 * @see TrackerFeatureScope
 * @see TrackPlaybackDetails
 */
@EchoDsl
public interface TrackerMarkScope : EchoServices {
    /**
     * **Required.** Minimum playback position (`positionMs`) in milliseconds at which Echo invokes
     * [handle] (evaluated when a track starts and again if `durationMs` becomes known later).
     */
    public fun thresholdMs(calculator: suspend (TrackPlaybackDetails) -> Long)

    /**
     * **Required.** Invoked once playback position reaches [thresholdMs]. Exceptions are caught by
     * the host so tracking errors never interrupt playback.
     */
    public fun handle(handler: suspend (TrackPlaybackDetails) -> Unit)
}

/**
 * Capability DSL for playback state tracking and scrobbling ([EchoScope.tracker]).
 *
 * - **Handlers (at least one required):** [onTrackChanged], [onPlayingChanged], [onSeek],
 *   [onProgress] ([Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker]),
 *   [mark] ([Capability.TrackerMark][dev.brahmkshatriya.echo.models.Capability.TrackerMark])
 * - **Optional:** [scope] ([TrackerScope.OwnExtension] by default, or [TrackerScope.AllExtensions])
 *
 * Echo pins matching tracker extensions while playback is active so events stay responsive. Once
 * playback pauses and the tracker hibernates due to idle timeout, [onTrackChanged] (`null`),
 * [onPlayingChanged] (`isPlaying = false`), [onSeek], and [onProgress] are not delivered because
 * those events do not wake a hibernated tracker.
 *
 * ```kotlin
 * tracker {
 *     scope = TrackerScope.AllExtensions
 *     onTrackChanged { d ->
 *         d?.let { log.info("Now playing: ${it.track.title}") }
 *     }
 *     onProgress(intervalMs = 15_000L) { d ->
 *         log.debug("Progress: ${d.track.id} at ${d.positionMs}ms")
 *     }
 *     mark {
 *         thresholdMs { d -> ((d.durationMs ?: 0L) / 2L).coerceAtLeast(30_000L) }
 *         handle { d -> log.info("Scrobbled: ${d.track.title}") }
 *     }
 * }
 * ```
 *
 * @see EchoScope.tracker
 * @see TrackerScope
 * @see TrackerMarkScope
 * @see TrackPlaybackDetails
 * @see dev.brahmkshatriya.echo.models.PlaybackContext
 */
@EchoDsl
public interface TrackerFeatureScope : EchoServices {
    /** Which tracks this tracker observes ([TrackerScope.OwnExtension] by default). */
    public var scope: TrackerScope

    /**
     * Called when the active track changes, again once full track metadata finishes loading
     * (`details.isLoaded == true`), or with `null` when the queue is cleared.
     */
    public fun onTrackChanged(listener: suspend (TrackPlaybackDetails?) -> Unit)

    /**
     * Called when playback pauses, resumes, finishes loading full track metadata for an active
     * entry (`details.isLoaded == true`), or stops because the queue cleared (`details == null`).
     */
    public fun onPlayingChanged(listener: suspend (TrackPlaybackDetails?, isPlaying: Boolean) -> Unit)

    /** Called when playback seeks to a new position on the active track. */
    public fun onSeek(listener: suspend (TrackPlaybackDetails) -> Unit)

    /**
     * Called periodically at [intervalMs] (minimum `1_000L` ms, default `15_000L` ms) while playing.
     * Prefer this for keepalives or position syncs instead of polling [TrackerMarkScope.thresholdMs].
     */
    public fun onProgress(intervalMs: Long = 15_000L, listener: suspend (TrackPlaybackDetails) -> Unit)

    /** Enables scrobbling/listen-marking via [TrackerMarkScope] (`thresholdMs` and `handle` required). */
    public fun mark(block: TrackerMarkScope.() -> Unit)
}

/**
 * Capability DSL for custom song-player backgrounds ([EchoScope.background],
 * [Capability.Background][dev.brahmkshatriya.echo.models.Capability.Background]).
 *
 * - **Required:** [forTrack]
 * - **Optional:** [scope] ([BackgroundScope.OwnExtension] by default, or [BackgroundScope.AllExtensions]),
 *   [load] (fetches [PlayerBackground.media] lazily when candidates omit it)
 *
 * ```kotlin
 * background {
 *     scope = BackgroundScope.AllExtensions
 *     forTrack { track, extensionId ->
 *         listOf(
 *             PlayerBackground(
 *                 id = "aurora",
 *                 title = "Aurora",
 *                 subtitle = "Shader",
 *                 media = BackgroundMedia.Shader(sksl = mySksl),
 *                 showAbstractShapes = false,
 *                 showKineticLyrics = true,
 *             ),
 *         )
 *     }
 * }
 * ```
 *
 * @see EchoScope.background
 * @see BackgroundScope
 * @see PlayerBackground
 * @see dev.brahmkshatriya.echo.models.BackgroundMedia
 */
@EchoDsl
public interface BackgroundFeatureScope : EchoServices {
    /** Which tracks this provider supplies backgrounds for ([BackgroundScope.OwnExtension] by default). */
    public var scope: BackgroundScope

    /**
     * **Required.** Returns candidate [PlayerBackground] entries for a playing [Track] from `extensionId`.
     */
    public fun forTrack(loader: suspend (track: Track, extensionId: String) -> List<PlayerBackground>)

    /**
     * Optional lazy resolver called when a [PlayerBackground] returned by [forTrack] has `media == null`.
     */
    public fun load(loader: suspend (PlayerBackground) -> PlayerBackground)
}

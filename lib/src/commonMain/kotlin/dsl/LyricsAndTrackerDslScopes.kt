package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope

/**
 * Capability configuration DSL for track-matched and free-text lyrics (`lyrics { ... }`).
 *
 * ### Available inside `lyrics { ... }`
 * - **Lookup (register at least one; each `lyrics { ... }` block validates immediately):**
 *   - [forTrack][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.forTrack]: match lyrics for a playing [Track][dev.brahmkshatriya.echo.models.Track] ([Capability.LyricsForTrack][dev.brahmkshatriya.echo.models.Capability.LyricsForTrack])
 *   - [search][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.search]: manual free-text lyrics search ([Capability.LyricsSearch][dev.brahmkshatriya.echo.models.Capability.LyricsSearch])
 * - **Optional (does not add a separate [Capability][dev.brahmkshatriya.echo.models.Capability] flag):**
 *   - [load][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.load]: resolves [Lyrics.content][dev.brahmkshatriya.echo.models.Lyrics.content] ([Simple][dev.brahmkshatriya.echo.models.Lyrics.Simple], [Line][dev.brahmkshatriya.echo.models.Lyrics.Line], or [Word][dev.brahmkshatriya.echo.models.Lyrics.Word]) when candidates return `content = null` (Echo may resolve candidates eagerly during lookup, keeping up to 4 `forTrack` / 6 `search` results from page 1)
 *
 * ```kotlin
 * lyrics {
 *     forTrack { track, _ ->
 *         // Leave `content = null` when `load` fetches the body separately
 *         val hit = Lyrics(id = "l-1", title = track.title)
 *         listOf(hit).toFeedPage()
 *     }
 *     search { query, _ ->
 *         val hit = Lyrics(id = "l-1", title = query)
 *         listOf(hit).toFeedPage()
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
 * @see LyricsHandler
 * @see dev.brahmkshatriya.echo.models.Lyrics
 */
@EchoDsl
public interface LyricsFeatureScope {
    /**
     * Registers cursor-paginated lyrics matching for a playing [Track][dev.brahmkshatriya.echo.models.Track].
     *
     * When [load][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.load] is also configured, returned candidates may omit [Lyrics.content][dev.brahmkshatriya.echo.models.Lyrics.content] (`null`) to be
     * fetched via [load][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.load]; otherwise populate [Lyrics.content][dev.brahmkshatriya.echo.models.Lyrics.content] directly.
     *
     * ```kotlin
     * forTrack { track, cursor ->
     *     val hit = Lyrics(id = "l-1", title = track.title)
     *     listOf(hit).toFeedPage()
     * }
     * ```
     *
     * @param loader Suspending callback returning matching [Lyrics][dev.brahmkshatriya.echo.models.Lyrics] candidates.
     */
    public fun forTrack(loader: suspend (track: Track, cursor: String?) -> FeedPage<Lyrics>)

    /**
     * Registers cursor-paginated manual lyrics search by free-text `query`.
     *
     * When [load][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.load] is also configured, returned candidates may omit [Lyrics.content][dev.brahmkshatriya.echo.models.Lyrics.content] (`null`) to be
     * fetched via [load][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.load]; otherwise populate [Lyrics.content][dev.brahmkshatriya.echo.models.Lyrics.content] directly.
     *
     * ```kotlin
     * search { query, cursor ->
     *     val hit = Lyrics(id = "l-1", title = query)
     *     listOf(hit).toFeedPage()
     * }
     * ```
     *
     * @param loader Suspending callback returning matching [Lyrics][dev.brahmkshatriya.echo.models.Lyrics] candidates.
     */
    public fun search(loader: suspend (query: String, cursor: String?) -> FeedPage<Lyrics>)

    /**
     * Registers optional content loading for [Lyrics][dev.brahmkshatriya.echo.models.Lyrics] candidates returned by [forTrack][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.forTrack] or
     * [search][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.search] with `content == null`.
     *
     * Required whenever [forTrack][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.forTrack] or [search][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.search] returns unloaded [Lyrics][dev.brahmkshatriya.echo.models.Lyrics] candidates without
     * [Lyrics.content][dev.brahmkshatriya.echo.models.Lyrics.content]. Note that Echo may invoke [load][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.load] eagerly during lookup so candidates are ready to display.
     *
     * ```kotlin
     * load { lyrics ->
     *     lyrics.copy(content = Lyrics.Simple("First line\nSecond line"))
     * }
     * ```
     *
     * @param loader Suspending callback returning [Lyrics][dev.brahmkshatriya.echo.models.Lyrics] with populated [Lyrics.content][dev.brahmkshatriya.echo.models.Lyrics.content].
     */
    public fun load(loader: suspend (Lyrics) -> Lyrics)
}

/**
 * Base marker for class-based lyrics handlers passed to [EchoScope.lyrics][dev.brahmkshatriya.echo.dsl.EchoScope.lyrics].
 *
 * Implement at least one lookup interface (and optionally [LyricsLoadHandler][dev.brahmkshatriya.echo.dsl.LyricsLoadHandler]) so Echo advertises
 * only the capabilities you actually support:
 * - [LyricsForTrackHandler][dev.brahmkshatriya.echo.dsl.LyricsForTrackHandler]: [Capability.LyricsForTrack][dev.brahmkshatriya.echo.models.Capability.LyricsForTrack]
 * - [LyricsSearchHandler][dev.brahmkshatriya.echo.dsl.LyricsSearchHandler]: [Capability.LyricsSearch][dev.brahmkshatriya.echo.models.Capability.LyricsSearch]
 * - [LyricsLoadHandler][dev.brahmkshatriya.echo.dsl.LyricsLoadHandler]: lazy content loading when `Lyrics.content == null`
 *
 * ```kotlin
 * class MyLyrics : LyricsForTrackHandler, LyricsLoadHandler {
 *     override suspend fun forTrack(track: Track, cursor: String?) =
 *         listOf(Lyrics(id = track.id, title = track.title)).toFeedPage()
 *
 *     override suspend fun load(lyrics: Lyrics) =
 *         lyrics.copy(content = Lyrics.Simple("First line"))
 * }
 *
 * lyrics(MyLyrics())
 * ```
 *
 * @see EchoScope.lyrics
 * @see LyricsFeatureScope
 */
public interface LyricsHandler

/**
 * [LyricsHandler][dev.brahmkshatriya.echo.dsl.LyricsHandler] capability advertising [Capability.LyricsForTrack][dev.brahmkshatriya.echo.models.Capability.LyricsForTrack].
 */
public interface LyricsForTrackHandler : LyricsHandler {
    /** Finds lyrics candidates matching [track] (`cursor = null` for the first page). */
    public suspend fun forTrack(track: Track, cursor: String?): FeedPage<Lyrics>
}

/**
 * [LyricsHandler][dev.brahmkshatriya.echo.dsl.LyricsHandler] capability advertising [Capability.LyricsSearch][dev.brahmkshatriya.echo.models.Capability.LyricsSearch].
 */
public interface LyricsSearchHandler : LyricsHandler {
    /** Searches lyrics by free-text [query] (`cursor = null` for the first page). */
    public suspend fun search(query: String, cursor: String?): FeedPage<Lyrics>
}

/**
 * Optional mixin for [LyricsHandler][dev.brahmkshatriya.echo.dsl.LyricsHandler] lazy-loading full lyrics content when `Lyrics.content == null`.
 */
public interface LyricsLoadHandler : LyricsHandler {
    /** Loads full [Lyrics.content][dev.brahmkshatriya.echo.models.Lyrics.content] for [lyrics]. */
    public suspend fun load(lyrics: Lyrics): Lyrics
}

/**
 * Configuration DSL inside `tracker { mark { ... } }` enabling scrobbling/listen-marking once
 * playback position reaches a computed threshold ([Capability.TrackerMark][dev.brahmkshatriya.echo.models.Capability.TrackerMark]).
 *
 * ### Available inside `mark { ... }`
 * - **Required:** [thresholdMs][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.thresholdMs] (position threshold in ms before marking), [handle][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.handle] (scrobble/record callback)
 *
 * ```kotlin
 * mark {
 *     thresholdMs { d -> ((d.durationMs ?: 0L) / 2L).coerceAtLeast(30_000L) }
 *     handle { d -> api.scrobble(d.track) }
 * }
 * ```
 *
 * @see TrackerFeatureScope.mark
 */
@EchoDsl
public interface TrackerMarkScope {
    /**
     * **Required.** Returns the minimum playback position (`positionMs`) in milliseconds at which
     * Echo triggers [handle][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.handle].
     *
     * Echo evaluates this once when a track starts (and again only if `durationMs` becomes known
     * later) rather than polling periodically. Comparing against `positionMs` means seeking past
     * the threshold also triggers [handle][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.handle].
     *
     * @param calculator Suspending callback computing the mark position threshold in milliseconds.
     */
    public fun thresholdMs(calculator: suspend (TrackPlaybackDetails) -> Long)

    /**
     * **Required.** Invoked when playback position reaches [thresholdMs][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.thresholdMs].
     *
     * Exceptions thrown by tracker callbacks are ignored by the playback engine so tracking errors
     * never interrupt audio playback.
     *
     * @param handler Suspending callback recording the listen/scrobble.
     */
    public fun handle(handler: suspend (TrackPlaybackDetails) -> Unit)
}

/**
 * Capability configuration DSL for playback tracking and scrobbling (`tracker { ... }`).
 *
 * ### Available inside `tracker { ... }`
 * - **Handlers (register at least one; each `tracker { ... }` block validates immediately):**
 *   - [onTrackChanged][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onTrackChanged]: active track changed ([Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker])
 *   - [onPlayingChanged][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onPlayingChanged]: paused or resumed ([Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker])
 *   - [onSeek][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onSeek]: playback seeked to a new position ([Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker])
 *   - [onProgress][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onProgress]: periodic playback progress tick while playing ([Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker])
 *   - [mark][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.mark]: scrobble once playback position reaches [thresholdMs][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.thresholdMs] ([Capability.TrackerMark][dev.brahmkshatriya.echo.models.Capability.TrackerMark])
 * - **Optional:**
 *   - [scope][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.scope]: [OwnExtension][dev.brahmkshatriya.echo.models.TrackerScope.OwnExtension] (default) or [AllExtensions][dev.brahmkshatriya.echo.models.TrackerScope.AllExtensions]
 *
 * ```kotlin
 * tracker {
 *     scope = TrackerScope.AllExtensions
 *     onTrackChanged { d -> api.updateNowPlaying(d.track) }
 *     mark {
 *         thresholdMs { d ->
 *             ((d.durationMs ?: 0L) / 2L).coerceAtLeast(30_000L)
 *         }
 *         handle { d -> api.scrobble(d.track) }
 *     }
 * }
 * ```
 *
 * @see EchoScope.tracker
 * @see dev.brahmkshatriya.echo.models.TrackerScope
 * @see TrackerMarkScope
 * @see TrackerHandler
 * @see dev.brahmkshatriya.echo.models.TrackPlaybackDetails
 */
@EchoDsl
public interface TrackerFeatureScope {
    /**
     * Controls which tracks this tracker observes ([TrackerScope.OwnExtension][dev.brahmkshatriya.echo.models.TrackerScope.OwnExtension] by default, or
     * [TrackerScope.AllExtensions][dev.brahmkshatriya.echo.models.TrackerScope.AllExtensions] to track playback from other extensions as well).
     */
    public var scope: TrackerScope

    /**
     * Called when the active queue entry switches to a different track, or with `null` when the
     * queue is cleared and no track is active (registers [Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker]).
     *
     * @param listener Suspending callback receiving [TrackPlaybackDetails][dev.brahmkshatriya.echo.models.TrackPlaybackDetails], or `null` when cleared.
     */
    public fun onTrackChanged(listener: suspend (TrackPlaybackDetails?) -> Unit)

    /**
     * Called when playback pauses, resumes, or stops because the queue was cleared (`details == null`)
     * (registers [Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker]).
     *
     * @param listener Suspending callback receiving [TrackPlaybackDetails][dev.brahmkshatriya.echo.models.TrackPlaybackDetails] (or `null` when cleared) and current playing state.
     */
    public fun onPlayingChanged(listener: suspend (TrackPlaybackDetails?, isPlaying: Boolean) -> Unit)

    /**
     * Called when playback seeks to a new position on the active track (registers [Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker]).
     *
     * @param listener Suspending callback receiving updated [TrackPlaybackDetails][dev.brahmkshatriya.echo.models.TrackPlaybackDetails] at the target position.
     */
    public fun onSeek(listener: suspend (TrackPlaybackDetails) -> Unit)

    /**
     * Called periodically at [intervalMs] (clamped to at least `1_000L` ms) while a track is
     * actively playing (registers [Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker]).
     *
     * Use this for keepalives or periodic position syncs instead of polling [TrackerMarkScope.thresholdMs].
     *
     * @param intervalMs Desired notification interval in milliseconds (minimum `1_000L`, default `15_000L`).
     * @param listener Suspending callback receiving current [TrackPlaybackDetails][dev.brahmkshatriya.echo.models.TrackPlaybackDetails].
     */
    public fun onProgress(intervalMs: Long = 15_000L, listener: suspend (TrackPlaybackDetails) -> Unit)

    /**
     * Enables scrobbling/listen-marking once playback reaches the computed threshold ([Capability.TrackerMark][dev.brahmkshatriya.echo.models.Capability.TrackerMark]).
     *
     * - **Required inside:** [thresholdMs][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.thresholdMs], [handle][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.handle]
     *
     * @param block Configuration block executed on [TrackerMarkScope][dev.brahmkshatriya.echo.dsl.TrackerMarkScope].
     */
    public fun mark(block: TrackerMarkScope.() -> Unit)
}

/**
 * Base interface for class-based playback tracker handlers passed to [EchoScope.tracker][dev.brahmkshatriya.echo.dsl.EchoScope.tracker].
 *
 * Implement at least one tracker capability interface so Echo advertises only the tracking hooks
 * you actually provide:
 * - [TrackerPlaybackHandler][dev.brahmkshatriya.echo.dsl.TrackerPlaybackHandler]: [Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker] (`onTrackChanged` / `onPlayingChanged`)
 * - [TrackerMarkHandler][dev.brahmkshatriya.echo.dsl.TrackerMarkHandler]: [Capability.TrackerMark][dev.brahmkshatriya.echo.models.Capability.TrackerMark] (`markThresholdMs` / `mark`)
 *
 * ```kotlin
 * class MyScrobbler : TrackerMarkHandler {
 *     override val scope = TrackerScope.AllExtensions
 *     override suspend fun markThresholdMs(details: TrackPlaybackDetails) = 30_000L
 *     override suspend fun mark(details: TrackPlaybackDetails) = scrobble(details.track)
 * }
 *
 * tracker(MyScrobbler())
 * ```
 *
 * @see EchoScope.tracker
 * @see TrackerFeatureScope
 */
public interface TrackerHandler {
    /** Controls whether this tracker observes only its own extension's tracks or all extensions. */
    public val scope: TrackerScope
        get() = TrackerScope.OwnExtension
}

/**
 * [TrackerHandler][dev.brahmkshatriya.echo.dsl.TrackerHandler] capability advertising [Capability.Tracker][dev.brahmkshatriya.echo.models.Capability.Tracker].
 */
public interface TrackerPlaybackHandler : TrackerHandler {
    /** Optional interval in milliseconds for periodic [onProgress] ticks while playing (`null` disables ticks). */
    public val progressIntervalMs: Long?
        get() = null

    /** Called when the active queue entry switches to a different track, or `null` when cleared. */
    public suspend fun onTrackChanged(details: TrackPlaybackDetails?) {}

    /** Called when playing/paused state changes, or with `details = null, isPlaying = false` when cleared. */
    public suspend fun onPlayingChanged(details: TrackPlaybackDetails?, isPlaying: Boolean) {}

    /** Called when playback seeks to a new position on the active track. */
    public suspend fun onSeek(details: TrackPlaybackDetails) {}

    /** Called periodically at [progressIntervalMs] while a track is actively playing. */
    public suspend fun onProgress(details: TrackPlaybackDetails) {}
}

/**
 * [TrackerHandler][dev.brahmkshatriya.echo.dsl.TrackerHandler] capability advertising [Capability.TrackerMark][dev.brahmkshatriya.echo.models.Capability.TrackerMark].
 */
public interface TrackerMarkHandler : TrackerHandler {
    /** Returns playback threshold in milliseconds after which [mark][dev.brahmkshatriya.echo.dsl.TrackerMarkHandler.mark] should fire. */
    public suspend fun markThresholdMs(details: TrackPlaybackDetails): Long

    /** Records that [details] passed the mark threshold (e.g., scrobbles the listen). */
    public suspend fun mark(details: TrackPlaybackDetails)
}

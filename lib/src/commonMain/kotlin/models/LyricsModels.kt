package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Lyrics entry returned by `lyrics { forTrack { ... } }`, `lyrics { search { ... } }`, or
 * `lyrics { load { ... } }`.
 *
 * ### Supported [content][dev.brahmkshatriya.echo.models.Lyrics.content] formats
 * - [Simple][dev.brahmkshatriya.echo.models.Lyrics.Simple]: unsynced plain text
 * - [Line][dev.brahmkshatriya.echo.models.Lyrics.Line]: line-by-line time-synced [LineLyric][dev.brahmkshatriya.echo.models.Lyrics.LineLyric] entries (e.g., standard LRC)
 * - [Word][dev.brahmkshatriya.echo.models.Lyrics.Word]: word/syllable karaoke [WordsLyric][dev.brahmkshatriya.echo.models.Lyrics.WordsLyric] + [TimedToken][dev.brahmkshatriya.echo.models.Lyrics.TimedToken] entries (e.g., enhanced LRC / TTML)
 * - `null`: unloaded candidate (resolved via `lyrics { load { ... } }`)
 *
 * ```kotlin
 * val lines = listOf(
 *     Lyrics.LineLyric(0L, 4_200L, "First line"),
 *     Lyrics.LineLyric(4_200L, 8_500L, "Second line"),
 * )
 * Lyrics(
 *     id = "lyr-1",
 *     title = track.title,
 *     subtitle = "Synced",
 *     content = Lyrics.Line(lines),
 * )
 * ```
 *
 * @property id Unique lyrics identifier passed back to `load`.
 * @property title Display title (typically track title or provider label).
 * @property subtitle Optional secondary label (for example artist name, source, or sync type).
 * @property content Parsed lyrics payload ([Simple][dev.brahmkshatriya.echo.models.Lyrics.Simple], [Line][dev.brahmkshatriya.echo.models.Lyrics.Line], or [Word][dev.brahmkshatriya.echo.models.Lyrics.Word]), or `null` if not yet loaded.
 * @property extras Arbitrary key-value state preserved across `forTrack`/`search` -> `load`.
 * @see dev.brahmkshatriya.echo.dsl.LyricsFeatureScope
 */
@Serializable
public data class Lyrics(
    public val id: String,
    public val title: String,
    public val subtitle: String? = null,
    public val content: Content? = null,
    public val extras: Map<String, String> = emptyMap(),
) {
    /**
     * Representation of loaded lyrics text or time-synced segments.
     */
    @Serializable
    public sealed interface Content

    /**
     * Unsynced plain-text lyrics.
     *
     * ```kotlin
     * Lyrics.Simple("First line\nSecond line")
     * ```
     *
     * @property text Full multi-line lyrics string.
     */
    @Serializable
    public data class Simple(public val text: String) : Content

    /**
     * Line-by-line time-synced lyrics (e.g., standard LRC).
     *
     * ```kotlin
     * val line = Lyrics.LineLyric(12_000L, 15_500L, "Hello world")
     * Lyrics.Line(listOf(line))
     * ```
     *
     * @property lines Ordered sequence of timed [LineLyric][dev.brahmkshatriya.echo.models.Lyrics.LineLyric] entries.
     */
    @Serializable
    public data class Line(public val lines: List<LineLyric>) : Content

    /**
     * Syllable/word-level time-synced lyrics (e.g., enhanced LRC or TTML).
     *
     * ```kotlin
     * val tokens = listOf(
     *     Lyrics.TimedToken("Hello", 1_000L, 1_600L, trailingSpace = " "),
     *     Lyrics.TimedToken("world", 1_600L, 2_400L),
     * )
     * val line = Lyrics.WordsLyric(1_000L, 2_400L, tokens)
     * Lyrics.Word(listOf(line))
     * ```
     *
     * @property lines Ordered sequence of timed [WordsLyric][dev.brahmkshatriya.echo.models.Lyrics.WordsLyric] entries.
     */
    @Serializable
    public data class Word(public val lines: List<WordsLyric>) : Content

    /**
     * Horizontal alignment hint used for multi-vocalist or duet lines.
     */
    @Serializable
    public enum class Position {
        /** Primary / leading vocalist side. */
        Start,
        /** Secondary / duet vocalist side. */
        End,
    }

    /**
     * Translated text paired with a timed lyric line.
     *
     * @property language BCP-47 language code (for example `"en"` or `"ja"`).
     * @property text Translated text for the line.
     */
    @Serializable
    public data class Translation(
        public val language: String,
        public val text: String,
    )

    /**
     * Single timed word or syllable within a [WordsLyric][dev.brahmkshatriya.echo.models.Lyrics.WordsLyric] line.
     *
     * Note that [startMs][dev.brahmkshatriya.echo.models.Lyrics.TimedToken.startMs] and [endMs][dev.brahmkshatriya.echo.models.Lyrics.TimedToken.endMs] are absolute track timestamps (not relative to the line),
     * and [trailingSpace][dev.brahmkshatriya.echo.models.Lyrics.TimedToken.trailingSpace] defaults to `""` (not `" "`) so syllable tokens join seamlessly; set
     * `trailingSpace = " "` between whole words.
     *
     * @property text Displayed word or syllable text.
     * @property startMs Absolute track start timestamp in milliseconds.
     * @property endMs Absolute track end timestamp in milliseconds.
     * @property trailingSpace Whitespace appended after [text][dev.brahmkshatriya.echo.models.Lyrics.TimedToken.text] when rendering the line (defaults to `""`; pass `" "` between words).
     */
    @Serializable
    public data class TimedToken(
        public val text: String,
        public val startMs: Long,
        public val endMs: Long,
        public val trailingSpace: String = "",
    )

    /**
     * Single line entry in [Line][dev.brahmkshatriya.echo.models.Lyrics.Line] synced lyrics.
     *
     * @property startMs Line start timestamp in milliseconds.
     * @property endMs Line end timestamp in milliseconds.
     * @property text Lyric text for the line.
     * @property translations Optional translated variants of this line.
     * @property position Vocalist alignment hint ([Position.Start][dev.brahmkshatriya.echo.models.Lyrics.Position.Start] by default).
     */
    @Serializable
    public data class LineLyric(
        public val startMs: Long,
        public val endMs: Long,
        public val text: String,
        public val translations: List<Translation> = emptyList(),
        public val position: Position = Position.Start,
    )

    /**
     * Single line entry in [Word][dev.brahmkshatriya.echo.models.Lyrics.Word] karaoke/word-synced lyrics.
     *
     * @property startMs Line start timestamp in milliseconds.
     * @property endMs Line end timestamp in milliseconds.
     * @property tokens Timed foreground word/syllable tokens.
     * @property translations Optional translated variants of this line.
     * @property backgroundVocals Optional timed background vocal tokens rendered alongside [tokens][dev.brahmkshatriya.echo.models.Lyrics.WordsLyric.tokens].
     * @property position Vocalist alignment hint ([Position.Start][dev.brahmkshatriya.echo.models.Lyrics.Position.Start] by default).
     */
    @Serializable
    public data class WordsLyric(
        public val startMs: Long,
        public val endMs: Long,
        public val tokens: List<TimedToken>,
        public val translations: List<Translation> = emptyList(),
        public val backgroundVocals: List<TimedToken> = emptyList(),
        public val position: Position = Position.Start,
    )
}

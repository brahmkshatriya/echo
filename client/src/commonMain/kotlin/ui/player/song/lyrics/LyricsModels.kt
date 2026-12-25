package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.models.Lyrics as ExtLyrics

@Immutable
sealed interface Lyrics {
    @Immutable
    data class Simple(val text: String) : Lyrics

    @Immutable
    data class Line(val lines: List<LineLyric>) : Lyrics

    @Immutable
    data class Word(val lines: List<WordsLyric>) : Lyrics
}

@Immutable
enum class LyricsPosition {
    Start,
    End,
}

@Immutable
sealed interface TimedLyricsLine {
    val startMs: Long
    val endMs: Long
    val position: LyricsPosition
}

@Immutable
data class LineLyric(
    override val startMs: Long,
    override val endMs: Long,
    val text: String,
    val translations: List<Translation> = emptyList(),
    override val position: LyricsPosition = LyricsPosition.Start,
) : TimedLyricsLine

@Immutable
data class WordsLyric(
    override val startMs: Long,
    override val endMs: Long,
    val tokens: List<TimedToken>,
    val translations: List<Translation> = emptyList(),
    val backgroundVocals: List<TimedToken> = emptyList(),
    override val position: LyricsPosition = LyricsPosition.Start,
) : TimedLyricsLine

@Immutable
data class TimedToken(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val trailingSpace: String = "",
)

@Immutable
data class Translation(val language: String, val text: String)

data class LyricsSelectionItem(
    val title: String,
    val subtitle: String,
    val extension: String,
    val lyrics: Lyrics,
    internal val mediaUri: String,
    val timingIndex: LyricsTimingIndex? = null,
    val lyricsExtensionId: String = "",
    val lyricsId: String = "",
    internal val rawLyrics: ExtLyrics? = null,
) {
    val selectionKey: String
        get() = if (lyricsExtensionId.isNotEmpty() || lyricsId.isNotEmpty()) {
            "$lyricsExtensionId:$lyricsId"
        } else {
            "$extension:$title:$subtitle"
        }

    // Crossfades key their retained content by this item. Hash the small source metadata,
    // not every token in a word-synced song, when looking up that content on the UI thread.
    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + subtitle.hashCode()
        result = 31 * result + extension.hashCode()
        result = 31 * result + lyricsExtensionId.hashCode()
        result = 31 * result + lyricsId.hashCode()
        return result
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other != null &&
                this::class == other::class &&
                other is LyricsSelectionItem &&
                title == other.title &&
                subtitle == other.subtitle &&
                extension == other.extension &&
                lyricsExtensionId == other.lyricsExtensionId &&
                lyricsId == other.lyricsId &&
                lyrics == other.lyrics &&
                timingIndex == other.timingIndex &&
                mediaUri == other.mediaUri
            )
}
package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import dev.brahmkshatriya.echo.app.playback.DemoBlackOrWhiteAudioUrl
import dev.brahmkshatriya.echo.app.playback.DemoRapGodAudioUrl
import echo.client.generated.resources.Res
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LyricsSelectionItem(
    val title: String,
    val subtitle: String,
    val extension: String,
    val lyrics: Lyrics,
    internal val mediaUri: String,
    val timingIndex: LyricsTimingIndex? = null,
) {
    // Crossfades key their retained content by this item. Hash the small source metadata,
    // not every token in a word-synced song, when looking up that content on the UI thread.
    override fun hashCode(): Int =
        31 * (31 * title.hashCode() + subtitle.hashCode()) + extension.hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as LyricsSelectionItem

        if (title != other.title) return false
        if (subtitle != other.subtitle) return false
        if (extension != other.extension) return false
        if (lyrics != other.lyrics) return false
        if (timingIndex != other.timingIndex) return false
        if (mediaUri != other.mediaUri) return false

        return true
    }
}

@Composable
fun rememberLyricsSelections(load: Boolean = true): List<LyricsSelectionItem> {
    val selections by
    produceState(emptyList(), load) {
        if (load && value.isEmpty())
            value = withContext(Dispatchers.Default) { loadLyricsSelections() }
    }
    return selections
}

private suspend fun loadLyricsSelections(): List<LyricsSelectionItem> =
    lyricsResources.mapNotNull { (path, mediaUri) -> loadLyricsSelection(path, mediaUri) }

private val lyricsResources = mapOf(
    "Rap God - Eminem.ttml" to DemoRapGodAudioUrl,
    "blackorwhite.ttml" to DemoBlackOrWhiteAudioUrl,
)

private suspend fun loadLyricsSelection(relativePath: String, mediaUri: String): LyricsSelectionItem? {
    val fileExtension = relativePath.substringAfterLast('.', "").lowercase()
    if (fileExtension !in supportedLyricsExtensions) return null

    val text =
        try {
            Res.readBytes("files/lyrics/$relativePath").decodeToString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            println("Could not read lyrics '$relativePath': ${error.message}")
            return null
        }

    val lyrics =
        try {
            when (fileExtension) {
                "ttml" -> TtmlLyricsParser.parse(text)
                "lrc" -> LrcLyricsParser.parse(text)
                "json" -> LrcLibLyricsParser.parseJson(text)
                else -> return null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            println("Could not parse lyrics '$relativePath': ${error.message}")
            return null
        }

    val syncType =
        when (lyrics) {
            is Lyrics.Word -> "Word synced lyrics"
            is Lyrics.Line -> "Line synced lyrics"
            is Lyrics.Simple -> "Plain lyrics"
        }
    val timingIndex =
        when (lyrics) {
            is Lyrics.Word -> LyricsTimingIndex.word(lyrics.lines)
            is Lyrics.Line -> LyricsTimingIndex.line(lyrics.lines)
            is Lyrics.Simple -> null
        }
    val extension = "Apple Lyrics"
    return LyricsSelectionItem(
        title = relativePath.substringAfterLast('/').substringBeforeLast('.').toDisplayTitle(),
        subtitle = "$extension • $syncType",
        extension = extension,
        lyrics = lyrics,
        timingIndex = timingIndex,
        mediaUri = mediaUri,
    )
}

private val supportedLyricsExtensions = setOf("ttml", "lrc", "json")

private fun String.toDisplayTitle(): String =
    replace('_', ' ').replace('-', ' ').trim().split(Regex("\\s+")).joinToString(" ") { word ->
        word.replaceFirstChar { char ->
            if (char.isLowerCase()) char.titlecase() else char.toString()
        }
    }

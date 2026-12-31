package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class LyricsAttributionTest {
    @Test
    fun formatLyricsAttributionFallsBackAndDeduplicates() {
        assertEquals("LRC.Red", formatLyricsAttribution(null, "LRC.Red"))
        assertEquals("LRC.Red", formatLyricsAttribution("   ", "LRC.Red"))
        assertEquals("LRC.Red", formatLyricsAttribution("LRC.Red", "LRC.Red"))
        assertEquals("lrc.red", formatLyricsAttribution("lrc.red", "LRC.Red"))
        assertEquals("Musixmatch (LRC.Red)", formatLyricsAttribution("Musixmatch (LRC.Red)", "LRC.Red"))
        assertEquals("Musixmatch • YouTube Music", formatLyricsAttribution("Musixmatch", "YouTube Music"))
        assertEquals("Apple Music", formatLyricsAttribution("Apple Music", ""))
    }

    @Test
    fun selectionItemFormatsAttributionDisplaySubtitleAndEquality() {
        val base = LyricsSelectionItem(
            title = "The Housebuilding Song",
            subtitle = "David Ferguson • Synced",
            extension = "YouTube Music",
            lyrics = Lyrics.Simple("Well, let me have a rule"),
            mediaUri = "track-1",
            lyricsExtensionId = "ytmusic",
            lyricsId = "lyr-1",
            source = "Musixmatch",
        )
        assertEquals("Musixmatch • YouTube Music", base.attribution)
        assertEquals("Musixmatch • David Ferguson • Synced", base.displaySubtitle)

        val withoutSource = base.copy(source = null)
        assertEquals("YouTube Music", withoutSource.attribution)
        assertEquals("David Ferguson • Synced", withoutSource.displaySubtitle)
        assertNotEquals(base, withoutSource)

        val local = LyricsSelectionItem(
            title = "The Housebuilding Song",
            subtitle = "Local .lrc file",
            extension = "Offline",
            lyrics = Lyrics.Simple("Well, let me have a rule"),
            mediaUri = "track-1",
            lyricsExtensionId = "offline",
            lyricsId = "lrc:1",
            source = "Local .lrc",
        )
        assertEquals("Local .lrc • Offline", local.attribution)
        assertEquals("Local .lrc file", local.displaySubtitle)
    }
}

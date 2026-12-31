package dev.brahmkshatriya.echo.app.ui.player.song.lyrics

import dev.brahmkshatriya.echo.app.platform.LyricsBloom

fun WordLineTiming.bloomAt(positionMs: Long, fullLyrics: Boolean = false): LyricsBloom? =
    bloomRangeAt(positionMs, fullLyrics)?.let { range ->
        LyricsBloom(range.startPosition, range.endPositionExclusive, range.strength)
    }

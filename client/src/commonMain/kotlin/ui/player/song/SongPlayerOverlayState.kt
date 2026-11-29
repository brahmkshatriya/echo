package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates

/** Page-owned geometry for the lyrics selector morph. */
internal class SongPlayerOverlayState {
    var playerCoordinates by mutableStateOf<LayoutCoordinates?>(null)
        private set
    var lyricsPillCoordinates by mutableStateOf<LayoutCoordinates?>(null)
        private set

    fun updatePlayer(coordinates: LayoutCoordinates) {
        playerCoordinates = coordinates
    }

    fun updateLyricsPill(coordinates: LayoutCoordinates) {
        lyricsPillCoordinates = coordinates
    }

    fun localBounds(anchor: LayoutCoordinates?): Rect? {
        val root = playerCoordinates
        if (root?.isAttached != true || anchor?.isAttached != true) return null
        return root.localBoundingBoxOf(anchor, clipBounds = false)
    }
}

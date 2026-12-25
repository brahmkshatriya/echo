package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal const val MAX_DESKTOP_SONG_COVER_SIZE = 512
const val SONG_COVER_HORIZONTAL_PADDING = 16
// Horizontal gutter outside the cover so edge icon buttons align symmetrically.
internal val DesktopChromeGutter = SONG_COVER_HORIZONTAL_PADDING.dp
const val SONG_COVER_VERTICAL_PADDING = 16
internal const val SONG_PLAYER_COVER_HIDDEN_PROGRESS = 0.6f

const val LYRICS_WAITING_GAP_MS = 1_500L
const val LYRICS_WAITING_DOTS_POST_ROLL_MS = 1_500L
const val LYRICS_TRANSITION_DURATION_MS = 240
const val LYRICS_MODE_TRANSITION_DURATION_MS = 320


/** A changing viewport clips a measured layer without resizing its descendants. */
class PlayerViewportShape(private val heightPx: Float) : Shape {
    @Suppress("unused", "RedundantSuppression")
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rectangle(Rect(0f, 0f, size.width, heightPx.coerceIn(0f, size.height)))
}

/** Measurement changes must invalidate retained layers even when playback is paused. */
class ExpandedTimelineGeometry {
    var metadataHeightPx by mutableIntStateOf(0)
    var artworkBounds by mutableStateOf(Rect.Zero)
    var expandedHeightPx by mutableIntStateOf(0)
    val secondaryHeightPx: Int get() = (expandedHeightPx - metadataHeightPx).coerceAtLeast(0)

    fun visibleHeightPx(collapseProgress: Float): Float =
        expandedHeightPx - secondaryHeightPx * collapseProgress.coerceIn(0f, 1f)
}

package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.brahmkshatriya.echo.app.playback.PlayerDeck
import dev.brahmkshatriya.echo.app.playback.PlayerEngine
import dev.brahmkshatriya.echo.app.playback.VideoScale

/**
 * Optional UI capability implemented by client-side [PlayerEngine]s that render video directly
 * into Compose (e.g., desktop `RemoteShmVideoEngine`).
 */
interface VideoSurfacePlayerEngine : PlayerEngine {
    @Composable
    fun VideoSurface(deck: PlayerDeck, scale: VideoScale, modifier: Modifier = Modifier)
}

/**
 * Optional UI capability implemented by client-side [PlayerEngine]s that stream an auxiliary
 * looping muted background video over IPC (e.g. desktop `RemoteShmVideoEngine`).
 */
interface BackgroundVideoPlayerEngine : VideoSurfacePlayerEngine {
    @Composable
    fun BackgroundVideoSurface(
        url: String,
        headers: Map<String, String>,
        scale: VideoScale,
        playing: Boolean,
        modifier: Modifier = Modifier,
    )
}

@Composable
internal expect fun PlatformWasmDriverVideoSurface(
    deck: WasmPlayerDeck,
    scale: VideoScale,
    modifier: Modifier = Modifier,
)

/**
 * Renders a [WasmPlayerDeck] inside a clipped/layered background surface (using `TextureView` on
 * Android so Compose `graphicsLayer` rounded corners, miniplayer collapse, and pager swipes clip
 * cleanly without `SurfaceView` hole-punching).
 */
@Composable
internal expect fun PlatformWasmDriverBackgroundVideoSurface(
    deck: WasmPlayerDeck,
    scale: VideoScale,
    modifier: Modifier = Modifier,
)

@Composable
fun RenderPlayerVideoSurface(
    engine: PlayerEngine,
    deck: PlayerDeck,
    scale: VideoScale,
    modifier: Modifier = Modifier,
) {
    when {
        engine is VideoSurfacePlayerEngine -> engine.VideoSurface(deck, scale, modifier)
        deck is WasmPlayerDeck -> PlatformWasmDriverVideoSurface(deck = deck, scale = scale, modifier = modifier)
    }
}

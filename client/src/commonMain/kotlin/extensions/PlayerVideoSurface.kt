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
    fun VideoSurface(deck: PlayerDeck, scale: VideoScale, modifier: Modifier)
}

@Composable
internal expect fun PlatformWasmDriverVideoSurface(
    deck: WasmPlayerDeck,
    scale: VideoScale,
    modifier: Modifier,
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

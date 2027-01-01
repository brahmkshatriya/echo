package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.brahmkshatriya.echo.app.playback.VideoScale

@Composable
internal actual fun PlatformWasmDriverVideoSurface(
    deck: WasmPlayerDeck,
    scale: VideoScale,
    modifier: Modifier,
) {
    Box(modifier = modifier)
}

@Composable
internal actual fun PlatformWasmDriverBackgroundVideoSurface(
    deck: WasmPlayerDeck,
    scale: VideoScale,
    modifier: Modifier,
) {
    Box(modifier = modifier)
}

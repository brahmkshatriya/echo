package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.brahmkshatriya.echo.app.playback.VideoScale

@Composable
internal actual fun PlatformWasmDriverVideoSurface(
    deck: WasmPlayerDeck,
    scale: VideoScale,
    modifier: Modifier,
) {
    // On desktop, video frames render directly from the driver's /dev/shm buffer via
    // RemoteShmVideoEngine. Keeping this no-op also avoids pulling Compose Foundation into echo-core.
}

@Composable
internal actual fun PlatformWasmDriverBackgroundVideoSurface(
    deck: WasmPlayerDeck,
    scale: VideoScale,
    modifier: Modifier,
) = Unit

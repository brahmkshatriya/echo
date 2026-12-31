package dev.brahmkshatriya.echo.app.extensions

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.brahmkshatriya.echo.app.playback.VideoScale

@Composable
internal actual fun PlatformWasmDriverVideoSurface(
    deck: WasmPlayerDeck,
    scale: VideoScale,
    modifier: Modifier,
) {
    var driverDeckId by remember(deck) { mutableStateOf(deck.createdNativeDriverDeckId) }
    var currentSurfaceView by remember { mutableStateOf<SurfaceView?>(null) }

    LaunchedEffect(deck) {
        if (driverDeckId == null) {
            driverDeckId = deck.awaitNativeDriverDeckId()
        }
    }

    DisposableEffect(deck, driverDeckId, scale, currentSurfaceView) {
        val deckId = driverDeckId
        val view = currentSurfaceView
        val driver = deck.activeDriverHost
        val scaleName = scale.name.lowercase()
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (deckId != null) {
                    driver?.attachNativeVideoSurface(deckId, holder.surface, scaleName)
                }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                if (deckId != null) {
                    driver?.attachNativeVideoSurface(deckId, holder.surface, scaleName)
                }
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                if (deckId != null) {
                    driver?.attachNativeVideoSurface(deckId, null, scaleName)
                }
            }
        }
        view?.holder?.addCallback(callback)
        if (deckId != null && view?.holder?.surface?.isValid == true) {
            driver?.attachNativeVideoSurface(deckId, view.holder.surface, scaleName)
        }
        onDispose {
            view?.holder?.removeCallback(callback)
            if (deckId != null) {
                driver?.attachNativeVideoSurface(deckId, null, scaleName)
            }
        }
    }

    AndroidView(
        factory = { ctx -> SurfaceView(ctx).also { currentSurfaceView = it } },
        update = { currentSurfaceView = it },
        modifier = modifier,
    )
}

package dev.brahmkshatriya.echo.app.extensions

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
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

@Composable
internal actual fun PlatformWasmDriverBackgroundVideoSurface(
    deck: WasmPlayerDeck,
    scale: VideoScale,
    modifier: Modifier,
) {
    var driverDeckId by remember(deck) { mutableStateOf(deck.createdNativeDriverDeckId) }
    var currentTextureView by remember { mutableStateOf<TextureView?>(null) }

    LaunchedEffect(deck) {
        if (driverDeckId == null) {
            driverDeckId = deck.awaitNativeDriverDeckId()
        }
    }

    DisposableEffect(deck, driverDeckId, scale, currentTextureView) {
        val deckId = driverDeckId
        val view = currentTextureView
        val driver = deck.activeDriverHost
        val scaleName = scale.name.lowercase()
        if (deckId != null && view != null && driver != null &&
            driver.attachNativeVideoSurface(deckId, view, scaleName)
        ) {
            return@DisposableEffect onDispose {
                driver.attachNativeVideoSurface(deckId, null, scaleName)
            }
        }

        var activeSurface: Surface? = null

        fun attach(texture: SurfaceTexture) {
            activeSurface?.release()
            val surface = Surface(texture)
            activeSurface = surface
            if (deckId != null) {
                driver?.attachNativeVideoSurface(deckId, surface, scaleName)
            }
        }

        fun detach() {
            if (deckId != null) {
                driver?.attachNativeVideoSurface(deckId, null, scaleName)
            }
            activeSurface?.release()
            activeSurface = null
        }

        val listener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                attach(surface)
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                val existing = activeSurface
                if (deckId != null && existing != null && existing.isValid) {
                    driver?.attachNativeVideoSurface(deckId, existing, scaleName)
                }
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                detach()
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }

        view?.surfaceTextureListener = listener
        if (view != null && view.isAvailable) {
            view.surfaceTexture?.let(::attach)
        }
        onDispose {
            if (view?.surfaceTextureListener === listener) {
                view.surfaceTextureListener = null
            }
            detach()
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
            }.also { currentTextureView = it }
        },
        update = { view ->
            if (view.isOpaque) view.isOpaque = false
            currentTextureView = view
        },
        modifier = modifier,
    )
}

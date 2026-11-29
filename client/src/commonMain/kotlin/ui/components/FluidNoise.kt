package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.ui.graphics.ImageBitmap
import echo.client.generated.resources.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

/** The precomputed flow field is shared by every player page and decoded once. */
internal object FluidNoise {
    private val lock = Mutex()
    private var image: ImageBitmap? = null

    suspend fun load(): ImageBitmap = lock.withLock {
        image ?: withContext(Dispatchers.Default) {
            Res.readBytes("files/shaders/noise-fluid.png").decodeToImageBitmap()
        }.also { image = it }
    }
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import echo.client.generated.resources.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

internal const val FILM_GRAIN_INTENSITY = 0.1f

internal object FilmGrain {
    private val lock = Mutex()
    private var bitmap: ImageBitmap? = null

    suspend fun tile(): ImageBitmap = lock.withLock {
        bitmap ?: withContext(Dispatchers.Default) {
            val source = Res.readBytes("files/shaders/noise-filmgrain.png").decodeToImageBitmap()
            // Boost contrast around the mask's average alpha (247) and keep its average darkening.
            val contrast = 4f
            val darkGrain = ColorMatrix(floatArrayOf(
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, -contrast, 247f * contrast + 140f,
            ))
            val paint = Paint().apply { colorFilter = ColorFilter.colorMatrix(darkGrain) }
            ImageBitmap(source.width, source.height).also {
                Canvas(it).drawImage(source, Offset.Zero, paint)
            }
        }.also { bitmap = it }
    }

    suspend fun clear() = lock.withLock {
        bitmap = null
    }
}

@Composable
internal fun rememberFilmGrainTile(): State<ImageBitmap?> = produceState(null) {
    value = FilmGrain.tile()
}


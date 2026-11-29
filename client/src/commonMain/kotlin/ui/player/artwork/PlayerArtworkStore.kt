package dev.brahmkshatriya.echo.app.ui.player.artwork

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.ImageBitmap
import com.kmpalette.generatePalette
import com.kmpalette.palette.graphics.Palette
import com.skydoves.landscapist.core.ImageRequest
import com.skydoves.landscapist.core.Landscapist
import com.skydoves.landscapist.core.model.ImageResult
import com.skydoves.landscapist.core.scheduler.DecodePriority
import com.skydoves.landscapist.image.convertToImageBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class PreparedPlayerArtwork(
    val bitmap: ImageBitmap?,
    val sizePx: Int,
    val palette: Palette?,
    val themes: Map<ArtworkThemeKey, ArtworkTheme>,
    val fluidBitmap: ImageBitmap? = null,
    val lightFluidBitmap: ImageBitmap? = null,
)

/** One application-owned preparation pipeline. Cache and request bookkeeping run on the UI dispatcher. */
class PlayerArtworkStore(
    dispatcher: CoroutineDispatcher,
    private val load: suspend (String, Int, DecodePriority) -> ImageBitmap,
) : AutoCloseable {
    private data class Request(
        val model: String,
        val size: Int,
        val theme: ArtworkThemeKey?,
        val fluid: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val entries = mutableStateMapOf<String, PreparedPlayerArtwork>()
    private val recency = LinkedHashSet<String>()
    private val retained = mutableMapOf<String, Int>()
    private val pending = mutableMapOf<Request, Deferred<PreparedPlayerArtwork>>()

    operator fun get(model: String): PreparedPlayerArtwork? = entries[model]

    fun retain(model: String) {
        retained[model] = (retained[model] ?: 0) + 1
    }

    fun release(model: String) {
        val count = (retained[model] ?: 1) - 1
        if (count == 0) retained.remove(model) else retained[model] = count
        trim()
    }

    suspend fun prepare(
        model: String,
        size: Int,
        dark: Boolean,
        priority: DecodePriority = DecodePriority.NORMAL,
        surfaceScheme: ColorScheme? = null,
        generateTheme: Boolean = true,
        prepareFluidBackground: Boolean = false,
    ): PreparedPlayerArtwork {
        val key = if (generateTheme) ArtworkThemeKey(dark, surfaceScheme) else null
        val previous = entries[model]
        if (previous?.bitmap != null && previous.sizePx >= size && (key == null || key in previous.themes) &&
            (!prepareFluidBackground || previous.fluidBitmap != null)
        ) {
            touch(model)
            return previous
        }
        val request = Request(model, size, key, prepareFluidBackground)
        val work = pending.getOrPut(request) {
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    val cached = entries[model]
                    val bitmap = cached?.bitmap?.takeIf { cached.sizePx >= size }
                        ?: load(model, size, priority)
                    val (palette, theme) = if (key == null) cached?.palette to null else withContext(
                        Dispatchers.Default
                    ) {
                        val palette = cached?.palette ?: bitmap.generatePalette {
                            maximumColorCount(64)
                            clearFilters()
                        }
                        palette to (cached?.themes?.get(key) ?: if (surfaceScheme != null) {
                            palette.surfaceArtworkTheme(dark, surfaceScheme, model.hashCode())
                        } else {
                            ArtworkTheme(
                                palette.artworkColorScheme(dark, model.hashCode()),
                                palette.favouriteArtworkAccent(model.hashCode()),
                            )
                        })
                    }
                    val fluidArtwork = if (prepareFluidBackground && cached?.fluidBitmap == null) {
                        withContext(Dispatchers.Default) { prepareFluidArtwork(bitmap) }
                    } else null
                    val latest = entries[model]
                    val larger = latest?.takeIf { it.bitmap != null && it.sizePx > size }
                    val prepared = PreparedPlayerArtwork(
                        larger?.bitmap ?: bitmap,
                        larger?.sizePx ?: size,
                        latest?.palette ?: palette,
                        latest?.themes.orEmpty() +
                                if (key != null && theme != null) mapOf(key to theme) else emptyMap(),
                        latest?.fluidBitmap ?: fluidArtwork?.dark,
                        latest?.lightFluidBitmap ?: fluidArtwork?.light,
                    )
                    entries[model] = prepared
                    touch(model)
                    trim()
                    prepared
                } finally {
                    @Suppress("DeferredResultUnused")
                    pending.remove(request)
                }
            }
        }
        return work.await()
    }

    private fun touch(model: String) {
        recency.remove(model); recency.add(model)
    }

    private fun trim() {
        var bitmapCount = entries.values.count { it.bitmap != null }
        for (model in recency.toList()) {
            if (model in retained) continue
            val entry = entries[model] ?: continue
            if (entries.size > 48) {
                entries.remove(model)
                recency.remove(model)
                if (entry.bitmap != null) bitmapCount--
            } else if (bitmapCount > 12 && entry.bitmap != null) {
                entries[model] =
                    entry.copy(bitmap = null, fluidBitmap = null, lightFluidBitmap = null)
                bitmapCount--
            }
        }
    }

    override fun close() {
        scope.cancel()
        entries.clear()
        recency.clear()
        retained.clear()
    }
}

internal suspend fun Landscapist.loadPlayerArtwork(
    model: String,
    size: Int,
    priority: DecodePriority
): ImageBitmap {
    val result =
        load(ImageRequest.builder().model(model).size(size, size).priority(priority).build())
            .first { it is ImageResult.Failure || it is ImageResult.Success && it.isFinal }
    if (result is ImageResult.Failure)
        throw result.throwable ?: IllegalStateException(result.message ?: "Artwork request failed")
    return withContext(Dispatchers.Default) {
        checkNotNull(convertToImageBitmap((result as ImageResult.Success).data)) { "Unsupported player artwork" }
    }
}

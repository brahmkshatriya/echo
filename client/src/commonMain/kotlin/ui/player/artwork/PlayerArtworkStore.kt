package dev.brahmkshatriya.echo.app.ui.player.artwork

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.mutableStateMapOf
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

private const val THUMBNAIL_MAX_PX = 256
private const val MAX_FULL_RES_BITMAPS = 4
private const val MAX_THUMBNAIL_BITMAPS = 16
private const val MAX_CACHE_ENTRIES = 32
private const val MAX_THEMES_PER_ENTRY = 4

data class PreparedPlayerArtwork(
    val bitmap: ImageBitmap?,
    val sizePx: Int,
    val palette: Palette?,
    val themes: Map<ArtworkThemeKey, ArtworkTheme>,
    val fluidBitmap: ImageBitmap? = null,
    val lightFluidBitmap: ImageBitmap? = null,
) {
    internal val isThumbnailOnly: Boolean
        get() = sizePx <= THUMBNAIL_MAX_PX && fluidBitmap == null && lightFluidBitmap == null
}

/** One application-owned preparation pipeline. Cache and request bookkeeping run on the UI dispatcher. */
class PlayerArtworkStore(
    dispatcher: CoroutineDispatcher,
    private val load: suspend (String, Int, DecodePriority) -> ImageBitmap,
) : AutoCloseable {
    private data class Request(
        val model: String,
        val size: Int,
        val theme: ArtworkThemeKey?,
        val fluid: Boolean,
    )

    private data class DecodeKey(
        val model: String,
        val size: Int,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val entries = mutableStateMapOf<String, PreparedPlayerArtwork>()
    private val recency = LinkedHashSet<String>()
    private val retained = mutableMapOf<String, Int>()
    private val pending = mutableMapOf<Request, Deferred<PreparedPlayerArtwork>>()
    private val pendingDecodes = mutableMapOf<DecodeKey, Deferred<ImageBitmap>>()

    operator fun get(model: String): PreparedPlayerArtwork? = entries[model]

    fun retain(model: String) {
        retained[model] = (retained[model] ?: 0) + 1
    }

    fun release(model: String) {
        val current = retained[model] ?: return
        val count = current - 1
        if (count <= 0) retained.remove(model) else retained[model] = count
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
                    prepareEntry(
                        model = model,
                        size = size,
                        dark = dark,
                        priority = priority,
                        surfaceScheme = surfaceScheme,
                        key = key,
                        prepareFluidBackground = prepareFluidBackground,
                    )
                } finally {
                    @Suppress("DeferredResultUnused")
                    pending.remove(request)
                }
            }
        }
        return work.await()
    }

    private suspend fun prepareEntry(
        model: String,
        size: Int,
        dark: Boolean,
        priority: DecodePriority,
        surfaceScheme: ColorScheme?,
        key: ArtworkThemeKey?,
        prepareFluidBackground: Boolean,
    ): PreparedPlayerArtwork {
        val cached = entries[model]
        val bitmap = cached?.bitmap?.takeIf { cached.sizePx >= size }
            ?: loadBitmapDeduped(model, size, priority)
        val [palette, theme] = if (key == null) {
            cached?.palette to null
        } else {
            withContext(Dispatchers.Default) {
                val resolvedPalette = cached?.palette ?: bitmap.generatePalette {
                    maximumColorCount(64)
                    clearFilters()
                }
                val resolvedTheme = cached?.themes?.get(key) ?: if (surfaceScheme != null) {
                    resolvedPalette.surfaceArtworkTheme(dark, surfaceScheme, model.hashCode())
                } else {
                    ArtworkTheme(
                        resolvedPalette.artworkColorScheme(dark, model.hashCode()),
                        resolvedPalette.favouriteArtworkAccent(model.hashCode()),
                    )
                }
                resolvedPalette to resolvedTheme
            }
        }
        val fluidArtwork = if (prepareFluidBackground && entries[model]?.fluidBitmap == null) {
            withContext(Dispatchers.Default) { prepareFluidArtwork(bitmap) }
        } else {
            null
        }
        val latest = entries[model]
        val larger = latest?.takeIf { it.bitmap != null && it.sizePx > size }
        val prepared = PreparedPlayerArtwork(
            bitmap = larger?.bitmap ?: bitmap,
            sizePx = larger?.sizePx ?: size,
            palette = latest?.palette ?: palette,
            themes = mergeBoundedThemes(latest?.themes.orEmpty(), key, theme),
            fluidBitmap = latest?.fluidBitmap ?: fluidArtwork?.dark,
            lightFluidBitmap = latest?.lightFluidBitmap ?: fluidArtwork?.light,
        )
        entries[model] = prepared
        touch(model)
        trim()
        return prepared
    }

    private suspend fun loadBitmapDeduped(
        model: String,
        size: Int,
        priority: DecodePriority,
    ): ImageBitmap {
        val existingDecode = pendingDecodes.entries
            .firstOrNull { [decodeKey, _] -> decodeKey.model == model && decodeKey.size >= size }
            ?.value
        if (existingDecode != null) return existingDecode.await()
        val decodeKey = DecodeKey(model, size)
        val deferred = pendingDecodes.getOrPut(decodeKey) {
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    load(model, size, priority)
                } finally {
                    @Suppress("DeferredResultUnused")
                    pendingDecodes.remove(decodeKey)
                }
            }
        }
        return deferred.await()
    }

    private fun mergeBoundedThemes(
        existing: Map<ArtworkThemeKey, ArtworkTheme>,
        key: ArtworkThemeKey?,
        theme: ArtworkTheme?,
    ): Map<ArtworkThemeKey, ArtworkTheme> {
        if (key == null || theme == null) return existing
        val updated = LinkedHashMap<ArtworkThemeKey, ArtworkTheme>(existing.size + 1)
        updated.putAll(existing)
        updated.remove(key)
        updated[key] = theme
        while (updated.size > MAX_THEMES_PER_ENTRY) {
            updated.remove(updated.keys.first())
        }
        return updated
    }

    private fun touch(model: String) {
        recency.remove(model)
        recency.add(model)
    }

    private fun trim() {
        var fullResBitmapCount = 0
        var thumbnailBitmapCount = 0
        for (entry in entries.values) {
            if (entry.bitmap == null) continue
            if (entry.isThumbnailOnly) thumbnailBitmapCount++ else fullResBitmapCount++
        }
        for (model in recency.toList()) {
            if (model in retained) continue
            val entry = entries[model] ?: continue
            if (entries.size > MAX_CACHE_ENTRIES) {
                entries.remove(model)
                recency.remove(model)
                if (entry.bitmap != null) {
                    if (entry.isThumbnailOnly) thumbnailBitmapCount-- else fullResBitmapCount--
                }
            } else if (entry.bitmap != null) {
                if (entry.isThumbnailOnly && thumbnailBitmapCount > MAX_THUMBNAIL_BITMAPS) {
                    entries[model] = entry.copy(bitmap = null)
                    thumbnailBitmapCount--
                } else if (!entry.isThumbnailOnly && fullResBitmapCount > MAX_FULL_RES_BITMAPS) {
                    entries[model] = entry.copy(bitmap = null, fluidBitmap = null, lightFluidBitmap = null)
                    fullResBitmapCount--
                }
            }
        }
    }

    /** Evicts cached bitmaps for entries not currently retained by any mounted UI. */
    fun trimBackgroundMemory() {
        for (model in recency.toList()) {
            if (model in retained) continue
            val entry = entries[model] ?: continue
            if (entry.bitmap != null || entry.fluidBitmap != null || entry.lightFluidBitmap != null) {
                entries[model] = entry.copy(
                    bitmap = null,
                    fluidBitmap = null,
                    lightFluidBitmap = null,
                )
            }
        }
    }

    override fun close() {
        scope.cancel()
        pending.clear()
        pendingDecodes.clear()
        entries.clear()
        recency.clear()
        retained.clear()
    }
}

internal suspend fun Landscapist.loadPlayerArtwork(
    model: String,
    size: Int,
    priority: DecodePriority,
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

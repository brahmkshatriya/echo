package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kmpalette.generatePalette
import com.kmpalette.palette.graphics.Palette
import com.skydoves.landscapist.ImageOptions
import com.skydoves.landscapist.image.LandscapistImageState
import com.skydoves.landscapist.image.convertToImageBitmap
import com.skydoves.landscapist.plugins.ImagePlugin
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.platform.platformIoDispatcher
import dev.brahmkshatriya.echo.app.ui.components.BetterImage
import dev.brahmkshatriya.echo.app.ui.components.PlayingBarsBadge
import dev.brahmkshatriya.echo.app.ui.components.PlayingBarsCoverOverlay
import dev.brahmkshatriya.echo.app.ui.components.rememberImageLoader
import dev.brahmkshatriya.echo.app.ui.player.artwork.CoverStackSeed
import dev.brahmkshatriya.echo.app.ui.player.artwork.extractCoverStackSeed
import dev.brahmkshatriya.echo.app.ui.player.artwork.grayCoverOutline
import dev.brahmkshatriya.echo.app.ui.player.artwork.listStackColors
import dev.brahmkshatriya.echo.app.ui.player.artwork.toCoverStackSeed
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.painterResource

internal val MediaCoverCornerRadius: Dp = 8.dp
internal val SmallMediaCoverCornerRadius: Dp = 4.dp
internal val MediaCoverShape: RoundedCornerShape = RoundedCornerShape(MediaCoverCornerRadius)
internal val SmallMediaCoverShape: RoundedCornerShape = RoundedCornerShape(SmallMediaCoverCornerRadius)
internal val MediaCoverOutlineWidth: Dp = 0.5.dp
private const val MAX_COVER_STACK_COLOR_CACHE_ENTRIES = 160
private const val MAX_COVER_PALETTE_CACHE_ENTRIES = 32
private const val MAX_DECODED_BYTES_BITMAP_CACHE_ENTRIES = 64

/**
 * Bounded, O(1) sampled cache key for raw [ByteArray] images so byte buffers are never retained
 * as keys in global caches and full-buffer hashing never blocks the UI thread.
 */
internal data class BytesCacheKey(
    val size: Int,
    val headHash: Int,
    val midHash: Int,
    val tailHash: Int,
)

internal fun bytesCacheKey(bytes: ByteArray): BytesCacheKey {
    val size = bytes.size
    var head = 1
    val headEnd = minOf(size, 64)
    for (i in 0 until headEnd) {
        head = 31 * head + bytes[i]
    }
    var mid = 1
    if (size > 64) {
        val midStart = ((size - 64) / 2).coerceAtLeast(0)
        val midEnd = minOf(size, midStart + 64)
        for (i in midStart until midEnd) {
            mid = 31 * mid + bytes[i]
        }
    }
    var tail = 1
    val tailStart = maxOf(0, size - 64)
    for (i in tailStart until size) {
        tail = 31 * tail + bytes[i]
    }
    return BytesCacheKey(
        size = size,
        headHash = head,
        midHash = mid,
        tailHash = tail,
    )
}

/**
 * Per-key reactive LRU cache so updating one cover's extracted color only invalidates
 * composables reading that specific key instead of every cover on screen.
 * Bounds both populated entries and unpopulated placeholder cells across threads.
 */
@OptIn(ExperimentalAtomicApi::class)
private class ReactiveKeyLruCache<V>(private val maxEntries: Int) {
    private val maxCells = (maxEntries * 4).coerceAtLeast(maxEntries + 32)
    private val lock = AtomicBoolean(false)
    private val cells = LinkedHashMap<Any, MutableState<V?>>()
    private val populated = LinkedHashSet<Any>()

    private inline fun <T> withLock(block: () -> T): T {
        while (!lock.compareAndSet(expectedValue = false, newValue = true)) {
            // Short spin protecting fast map lookups across UI and background workers.
        }
        return try {
            block()
        } finally {
            lock.store(false)
        }
    }

    private fun touchCellLocked(key: Any, create: () -> MutableState<V?>): MutableState<V?> {
        val existing = cells.remove(key)
        val cell = existing ?: create()
        cells[key] = cell
        return cell
    }

    private fun trimLocked() {
        while (populated.size > maxEntries) {
            val oldest = populated.firstOrNull() ?: break
            populated.remove(oldest)
            cells.remove(oldest)
        }
        if (cells.size <= maxCells) return
        val unpopulatedToRemove = ArrayList<Any>()
        var excess = cells.size - maxCells
        for (key in cells.keys) {
            if (excess <= 0) break
            if (key !in populated) {
                unpopulatedToRemove.add(key)
                excess -= 1
            }
        }
        for (key in unpopulatedToRemove) {
            cells.remove(key)
        }
        while (cells.size > maxCells) {
            val oldest = cells.keys.firstOrNull() ?: break
            cells.remove(oldest)
            populated.remove(oldest)
        }
    }

    fun stateFor(key: Any): MutableState<V?> = withLock {
        val cell = touchCellLocked(key) { mutableStateOf(null) }
        trimLocked()
        cell
    }

    fun peek(key: Any): V? {
        val cell = withLock {
            if (key in populated) cells[key] else null
        }
        return cell?.value
    }

    fun put(key: Any, value: V) {
        val cell = withLock {
            val target = touchCellLocked(key) { mutableStateOf(value) }
            populated.remove(key)
            populated.add(key)
            trimLocked()
            target
        }
        cell.value = value
    }

    fun clear() {
        val cleared = withLock {
            val existing = cells.values.toList()
            cells.clear()
            populated.clear()
            existing
        }
        for (cell in cleared) {
            cell.value = null
        }
    }
}

private val CoverStackColorCache = ReactiveKeyLruCache<CoverStackSeed>(MAX_COVER_STACK_COLOR_CACHE_ENTRIES)
private val CoverPaletteCache = ReactiveKeyLruCache<Palette>(MAX_COVER_PALETTE_CACHE_ENTRIES)
private val DecodedBytesBitmapCache = ReactiveKeyLruCache<ImageBitmap>(MAX_DECODED_BYTES_BITMAP_CACHE_ENTRIES)

internal fun clearDecodedCoverBitmapCache() {
    DecodedBytesBitmapCache.clear()
}

private sealed interface DecodedBitmapState {
    data object Loading : DecodedBitmapState
    data class Ready(val bitmap: ImageBitmap) : DecodedBitmapState
    data object Failed : DecodedBitmapState
}

@Composable
private fun rememberDecodedImageBitmapState(
    cacheKey: Any?,
    readDispatcher: CoroutineDispatcher = Dispatchers.Default,
    bytesProvider: () -> ByteArray?,
): DecodedBitmapState {
    if (cacheKey == null) return DecodedBitmapState.Failed
    val bitmapState = remember(cacheKey) { DecodedBytesBitmapCache.stateFor(cacheKey) }
    val cached = bitmapState.value
    var failed by remember(cacheKey) { mutableStateOf(false) }
    if (cached != null) return DecodedBitmapState.Ready(cached)
    if (!failed && !LocalInspectionMode.current) {
        LaunchedEffect(cacheKey) {
            val bytes = withContext(readDispatcher) { bytesProvider() }
            val decoded = if (bytes == null || bytes.isEmpty()) {
                null
            } else {
                withContext(Dispatchers.Default) {
                    runCatching { bytes.decodeToImageBitmap() }.getOrNull()
                }
            }
            if (decoded != null) {
                DecodedBytesBitmapCache.put(cacheKey, decoded)
            } else {
                failed = true
            }
        }
    }
    return if (failed) DecodedBitmapState.Failed else DecodedBitmapState.Loading
}

@Composable
internal fun rememberDecodedImageBitmap(
    cacheKey: Any?,
    bytesProvider: () -> ByteArray?,
): ImageBitmap? = (rememberDecodedImageBitmapState(cacheKey, bytesProvider = bytesProvider) as? DecodedBitmapState.Ready)?.bitmap

private val coverExtractionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
private val coverExtractionPermits = Semaphore(2)
private val inFlightCoverExtractions = HashSet<Any>()

internal const val LIST_COVER_TOP_EXTRACT_FRACTION = 0.20f

private fun coverColorCacheKey(
    source: ImageSource?,
    extensionPackageId: String?,
    topFraction: Float? = null,
): Any? {
    val base: Any = when (source) {
        is ImageSource.Url -> source.url
        is ImageSource.Uri -> source.uri
        is ImageSource.Asset -> "asset:${extensionPackageId.orEmpty()}:${source.path}"
        is ImageSource.Custom -> "custom:${extensionPackageId.orEmpty()}:${source.id}"
        is ImageSource.Bytes -> bytesCacheKey(source.data)
        is ImageSource.HexColor, null -> return null
    }
    return if (topFraction != null) "top:$topFraction" to base else "full" to base
}

@Composable
internal fun rememberExtractedCoverSeed(
    source: ImageSource?,
    extensionPackageId: String?,
    topFraction: Float? = null,
): Pair<Any?, CoverStackSeed?> {
    val cacheKey = remember(source, extensionPackageId, topFraction) {
        coverColorCacheKey(source, extensionPackageId, topFraction)
    }
    val seed = when (source) {
        is ImageSource.HexColor -> remember(source.hex) {
            parseHexColorOrNull(source.hex)?.toCoverStackSeed()
        }
        else -> cacheKey?.let { key ->
            remember(key) { CoverStackColorCache.stateFor(key) }.value
        }
    }
    return cacheKey to seed
}

@Composable
internal fun rememberExtractedCoverPalette(
    source: ImageSource?,
    extensionPackageId: String?,
): Pair<Any?, Palette?> {
    val cacheKey = remember(source, extensionPackageId) {
        coverColorCacheKey(source, extensionPackageId, topFraction = null)
    }
    val palette = cacheKey?.let { key ->
        remember(key) { CoverPaletteCache.stateFor(key) }.value
    }
    return cacheKey to palette
}

@Composable
internal fun rememberExtractedBytesPalette(
    cacheKey: Any,
    bytes: ByteArray?,
): Palette? {
    val paletteState = remember(cacheKey) { CoverPaletteCache.stateFor(cacheKey) }
    val cached = paletteState.value
    if (cached == null && bytes != null && !LocalInspectionMode.current) {
        LaunchedEffect(cacheKey, bytes) {
            val bitmap = withContext(Dispatchers.Default) {
                runCatching { bytes.decodeToImageBitmap() }.getOrNull()
            } ?: return@LaunchedEffect
            extractAndCacheCoverSeed(cacheKey, bitmap, topFraction = null)
        }
    }
    return cached
}

@Composable
internal fun rememberCoverColorExtractPlugins(cacheKey: Any?): Array<ImagePlugin> =
    remember(cacheKey) {
        if (cacheKey != null) {
            arrayOf(CoverColorExtractPlugin(cacheKey, topFraction = null))
        } else {
            emptyArray()
        }
    }

internal fun enqueueCoverColorExtraction(
    cacheKey: Any,
    bitmap: ImageBitmap,
    topFraction: Float?,
) {
    coverExtractionScope.launch {
        val needsPalette = topFraction == null && CoverPaletteCache.peek(cacheKey) == null
        if (CoverStackColorCache.peek(cacheKey) != null && !needsPalette) return@launch
        if (!inFlightCoverExtractions.add(cacheKey)) return@launch
        try {
            extractAndCacheCoverSeed(cacheKey, bitmap, topFraction)
        } finally {
            inFlightCoverExtractions.remove(cacheKey)
        }
    }
}

private suspend fun extractAndCacheCoverSeed(
    cacheKey: Any,
    bitmap: ImageBitmap,
    topFraction: Float?,
) {
    val needsPalette = topFraction == null && CoverPaletteCache.peek(cacheKey) == null
    if (CoverStackColorCache.peek(cacheKey) != null && !needsPalette) return
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return
    val extracted = coverExtractionPermits.withPermit {
        val palette = try {
            bitmap.generatePalette(Dispatchers.Default) {
                maximumColorCount(if (topFraction != null) 16 else 24)
                if (topFraction != null) {
                    val cropSide = minOf(width, height)
                    val left = (width - cropSide) / 2
                    val top = (height - cropSide) / 2
                    val right = (left + cropSide).coerceAtMost(width)
                    val stripHeight = (cropSide * topFraction).roundToInt().coerceIn(1, height - top)
                    val bottom = (top + stripHeight).coerceAtMost(height)
                    setRegion(left, top, right, bottom)
                }
                clearFilters()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return@withPermit null
        val seed = withContext(Dispatchers.Default) { palette.extractCoverStackSeed() }
        palette to seed
    } ?: return
    val palette = extracted.first
    val seed = extracted.second
    if (topFraction == null) {
        CoverPaletteCache.put(cacheKey, palette)
    }
    if (seed != null) {
        CoverStackColorCache.put(cacheKey, seed)
    }
}

private class CoverColorExtractPlugin(
    private val cacheKey: Any,
    private val topFraction: Float?,
) : ImagePlugin.SuccessStatePlugin {
    @Composable
    override fun compose(
        modifier: Modifier,
        imageModel: Any?,
        imageOptions: ImageOptions,
        imageBitmap: ImageBitmap?,
    ): ImagePlugin {
        if (!LocalInspectionMode.current && imageBitmap != null) {
            SideEffect {
                enqueueCoverColorExtraction(cacheKey, imageBitmap, topFraction)
            }
        }
        return this
    }

    override fun equals(other: Any?): Boolean =
        other is CoverColorExtractPlugin &&
            other.cacheKey == cacheKey &&
            other.topFraction == topFraction

    override fun hashCode(): Int = 31 * cacheKey.hashCode() + topFraction.hashCode()
}

/** Draws a matching inset circular cover outline (Color.Gray @ 50% alpha, 0.5.dp). */
internal fun Modifier.circleCoverOutline(
    outlineColor: Color = Color.Gray,
    outlineWidth: Dp = MediaCoverOutlineWidth,
): Modifier {
    val color = outlineColor.copy(alpha = 0.5f)
    return drawWithContent {
        drawContent()
        val strokeWidth = outlineWidth.toPx().coerceAtLeast(0f)
        val radius = (minOf(size.width, size.height) - strokeWidth) / 2f
        if (strokeWidth > 0f && radius > 0f) {
            drawCircle(
                color = color,
                radius = radius,
                style = Stroke(width = strokeWidth),
            )
        }
    }
}

@Composable
internal fun rememberResolvedCustomImage(
    source: ImageSource.Custom,
    extensionPackageId: String?,
): ImageSource? {
    if (LocalInspectionMode.current) return null
    val extensionComponent = LocalExtensionComponent.current
    val artworkRevision = extensionComponent.localArtworkRevision
    val initialHit = remember(source.id, extensionPackageId, artworkRevision) {
        extensionComponent.peekCachedCustomImage(extensionPackageId, source.id)
    }
    var resolved by remember(source.id, extensionPackageId, artworkRevision) {
        mutableStateOf(initialHit?.source)
    }
    LaunchedEffect(source.id, extensionPackageId, artworkRevision) {
        if (initialHit == null) {
            resolved = extensionComponent.resolveCustomImage(extensionPackageId, source.id)
        }
    }
    return resolved
}

@Composable
internal fun EchoImageSource(
    source: ImageSource?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    extensionPackageId: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    fallbackIcon: DrawableResource? = null,
    fallbackIconFraction: Float = 0.44f,
    extractColorKey: Any? = null,
    extractTopFraction: Float? = null,
    fallbackIconTint: Color = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
) {
    val extensionComponent = LocalExtensionComponent.current
    val isInspection = LocalInspectionMode.current
    val effectiveSource: ImageSource? = if (source is ImageSource.Custom) {
        rememberResolvedCustomImage(source, extensionPackageId)
    } else {
        source
    }
    val imageLoader = if (
        !isInspection &&
        fallbackIcon != null &&
        (effectiveSource is ImageSource.Url || effectiveSource is ImageSource.Uri)
    ) {
        rememberImageLoader()
    } else {
        null
    }
    val initiallyLoaded = remember(effectiveSource, imageLoader) {
        when (effectiveSource) {
            is ImageSource.Url -> imageLoader?.peekMemoryCache(effectiveSource.url) != null
            is ImageSource.Uri -> imageLoader?.peekMemoryCache(effectiveSource.uri) != null
            else -> false
        }
    }
    var imageLoaded by remember(effectiveSource) { mutableStateOf(initiallyLoaded) }
    var retainedBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    val isBitmapBackedSource = effectiveSource is ImageSource.Bytes || effectiveSource is ImageSource.Asset
    LaunchedEffect(isBitmapBackedSource) {
        if (!isBitmapBackedSource) retainedBitmap = null
    }

    val onStateChanged: ((LandscapistImageState) -> Unit)? = remember(
        effectiveSource,
        fallbackIcon,
        extractColorKey,
        extractTopFraction,
        isInspection,
    ) {
        if (fallbackIcon == null && extractColorKey == null) {
            null
        } else {
            { state ->
                handleEchoImageState(
                    state = state,
                    hasFallbackIcon = fallbackIcon != null,
                    isInspection = isInspection,
                    extractColorKey = extractColorKey,
                    extractTopFraction = extractTopFraction,
                    onLoadedChanged = { loaded -> if (imageLoaded != loaded) imageLoaded = loaded },
                )
            }
        }
    }

    Box(
        modifier = modifier.background(colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (fallbackIcon != null && !imageLoaded && effectiveSource !is ImageSource.HexColor) {
            Icon(
                painter = painterResource(fallbackIcon),
                contentDescription = null,
                tint = fallbackIconTint,
                modifier = Modifier.fillMaxSize(fallbackIconFraction),
            )
        }
        val effectiveContentScale = if (source.isCropRequested() || effectiveSource.isCropRequested()) {
            ContentScale.Crop
        } else {
            contentScale
        }
        when (effectiveSource) {
            null, is ImageSource.Custom -> Unit
            is ImageSource.Url -> {
                BetterImage(
                    model = { effectiveSource.url },
                    contentDescription = contentDescription,
                    modifier = Modifier.fillMaxSize(),
                    headers = effectiveSource.headers,
                    contentScale = effectiveContentScale,
                    onImageStateChanged = onStateChanged,
                )
            }
            is ImageSource.Uri -> {
                BetterImage(
                    model = { effectiveSource.uri },
                    contentDescription = contentDescription,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = effectiveContentScale,
                    onImageStateChanged = onStateChanged,
                )
            }
            is ImageSource.Bytes -> {
                val bytesKey = remember(effectiveSource) { bytesCacheKey(effectiveSource.data) }
                val decodeState = rememberDecodedImageBitmapState(bytesKey) { effectiveSource.data }
                RetainedBitmapCoverImage(
                    decodeState = decodeState,
                    retainedBitmap = retainedBitmap,
                    contentDescription = contentDescription,
                    contentScale = effectiveContentScale,
                    extractColorKey = extractColorKey,
                    extractTopFraction = extractTopFraction,
                    onRetained = { retainedBitmap = it },
                    onLoaded = { if (!imageLoaded) imageLoaded = true },
                    onFailed = {
                        retainedBitmap = null
                        if (imageLoaded) imageLoaded = false
                    },
                )
            }
            is ImageSource.Asset -> {
                val assetKey = remember(extensionPackageId, effectiveSource.path) {
                    extensionPackageId?.let { "asset:$it:${effectiveSource.path}" }
                }
                val decodeState = rememberDecodedImageBitmapState(
                    cacheKey = assetKey,
                    readDispatcher = platformIoDispatcher,
                ) {
                    extensionPackageId?.let { extensionComponent.readCachedAsset(it, effectiveSource.path) }
                }
                RetainedBitmapCoverImage(
                    decodeState = decodeState,
                    retainedBitmap = retainedBitmap,
                    contentDescription = contentDescription,
                    contentScale = effectiveContentScale,
                    extractColorKey = extractColorKey,
                    extractTopFraction = extractTopFraction,
                    onRetained = { retainedBitmap = it },
                    onLoaded = { if (!imageLoaded) imageLoaded = true },
                    onFailed = {
                        retainedBitmap = null
                        if (imageLoaded) imageLoaded = false
                    },
                )
            }
            is ImageSource.HexColor -> {
                val parsed = remember(effectiveSource.hex) { parseHexColorOrNull(effectiveSource.hex) }
                if (parsed != null) {
                    Spacer(Modifier.fillMaxSize().background(parsed))
                }
            }
        }
    }
}

private fun ImageSource?.isCropRequested(): Boolean = when (this) {
    is ImageSource.Url -> crop
    is ImageSource.Uri -> crop
    is ImageSource.Asset -> crop
    is ImageSource.Custom -> crop
    is ImageSource.Bytes -> crop
    is ImageSource.HexColor, null -> false
}

private fun handleEchoImageState(
    state: LandscapistImageState,
    hasFallbackIcon: Boolean,
    isInspection: Boolean,
    extractColorKey: Any?,
    extractTopFraction: Float?,
    onLoadedChanged: (Boolean) -> Unit,
) {
    when (state) {
        is LandscapistImageState.Success -> {
            if (hasFallbackIcon) onLoadedChanged(true)
            if (isInspection || extractColorKey == null) return
            val bitmap = state.data?.let(::convertToImageBitmap) ?: return
            enqueueCoverColorExtraction(extractColorKey, bitmap, extractTopFraction)
        }
        is LandscapistImageState.Failure -> onLoadedChanged(false)
        else -> Unit
    }
}

@Composable
private fun RetainedBitmapCoverImage(
    decodeState: DecodedBitmapState,
    retainedBitmap: ImageBitmap?,
    contentDescription: String?,
    contentScale: ContentScale,
    extractColorKey: Any?,
    extractTopFraction: Float?,
    onRetained: (ImageBitmap) -> Unit,
    onLoaded: () -> Unit,
    onFailed: () -> Unit,
) {
    if (decodeState is DecodedBitmapState.Failed) {
        SideEffect { onFailed() }
        return
    }
    val bitmap = (decodeState as? DecodedBitmapState.Ready)?.bitmap
    val displayBitmap = bitmap ?: retainedBitmap ?: return
    BitmapCoverImage(
        bitmap = displayBitmap,
        contentDescription = contentDescription,
        contentScale = contentScale,
        extractColorKey = if (bitmap != null) extractColorKey else null,
        extractTopFraction = extractTopFraction,
        onLoaded = {
            if (bitmap != null) onRetained(bitmap)
            onLoaded()
        },
    )
}

@Composable
private fun BitmapCoverImage(
    bitmap: ImageBitmap,
    contentDescription: String?,
    contentScale: ContentScale,
    extractColorKey: Any?,
    extractTopFraction: Float?,
    onLoaded: () -> Unit,
) {
    val isInspection = LocalInspectionMode.current
    SideEffect {
        onLoaded()
        if (!isInspection && extractColorKey != null) {
            enqueueCoverColorExtraction(extractColorKey, bitmap, extractTopFraction)
        }
    }
    Image(
        bitmap = bitmap,
        contentDescription = contentDescription,
        modifier = Modifier.fillMaxSize(),
        contentScale = contentScale,
        filterQuality = FilterQuality.Medium,
    )
}

internal fun coverRoundedShape(cornerRadius: Dp): RoundedCornerShape = when (cornerRadius) {
    MediaCoverCornerRadius -> MediaCoverShape
    SmallMediaCoverCornerRadius -> SmallMediaCoverShape
    else -> RoundedCornerShape(cornerRadius)
}

@Composable
internal fun TrackCoverProgressBar(
    progress: Float,
    height: Dp = 3.dp,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(Color.Black.copy(alpha = 0.45f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .background(colorScheme.primary),
        )
    }
}

@Composable
internal fun MediaCover(
    item: MediaItem,
    modifier: Modifier = Modifier,
    extensionPackageId: String? = null,
    isPlaying: Boolean = false,
    isLoading: Boolean = false,
    showListStack: Boolean = true,
    showPlayedProgress: Boolean = true,
    compact: Boolean = false,
    aspectRatio: Float = 1f,
    cornerRadius: Dp = MediaCoverCornerRadius,
    extractColorKey: Any? = null,
) {
    val isArtist = item is Artist
    val isList = item is MediaList && showListStack
    val stackTopPadding = if (isList) 4.dp else 0.dp
    val [colorCacheKey, extractedSeed] = if (isList) {
        rememberExtractedCoverSeed(
            source = item.cover,
            extensionPackageId = extensionPackageId,
            topFraction = LIST_COVER_TOP_EXTRACT_FRACTION,
        )
    } else {
        extractColorKey to null
    }

    Box(modifier = modifier) {
        if (isList) {
            StackedListPeekBars(
                seed = extractedSeed,
                cornerRadius = cornerRadius,
                modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
            )
        }
        val coverShape = if (isArtist) CircleShape else coverRoundedShape(cornerRadius)
        val outlineModifier = if (isArtist) {
            Modifier.circleCoverOutline(Color.Gray, MediaCoverOutlineWidth)
        } else {
            Modifier.grayCoverOutline(
                outlineColor = Color.Gray,
                outlineWidth = MediaCoverOutlineWidth,
                outlineRadius = cornerRadius,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = stackTopPadding)
                .aspectRatio(aspectRatio),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(coverShape)
                    .then(outlineModifier),
            ) {
                EchoImageSource(
                    source = item.cover,
                    contentDescription = item.title,
                    modifier = Modifier.fillMaxSize(),
                    extensionPackageId = extensionPackageId,
                    contentScale = if (isArtist) ContentScale.Crop else ContentScale.Fit,
                    fallbackIcon = mediaTypeIcon(item),
                    extractColorKey = colorCacheKey,
                    extractTopFraction = if (isList) LIST_COVER_TOP_EXTRACT_FRACTION else null,
                )
                if (isPlaying && compact) {
                    PlayingBarsCoverOverlay(animating = true)
                }
                if (showPlayedProgress && item is Track) {
                    MediaCoverPlayedProgressOverlay(
                        track = item,
                        compact = compact,
                        modifier = Modifier.align(Alignment.BottomStart),
                    )
                }
                MediaCoverLoadingOverlay(visible = isLoading)
            }
            if (isPlaying && !compact && !isLoading) {
                PlayingBarsBadge(
                    animating = true,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(if (isArtist) 4.dp else 6.dp),
                )
            }
        }
    }
}

@Composable
private fun MediaCoverPlayedProgressOverlay(
    track: Track,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val playedFraction = remember(track.playedDurationMs, track.durationMs) {
        trackPlayedProgressFraction(track)
    } ?: return
    TrackCoverProgressBar(
        progress = playedFraction,
        height = if (compact) 3.dp else 4.dp,
        modifier = modifier,
    )
}

@Composable
private fun MediaCoverLoadingOverlay(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(motionScheme.fastEffectsSpec()),
        exit = fadeOut(motionScheme.fastEffectsSpec()),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            LoadingIndicator(
                color = Color.White,
                modifier = Modifier.size(44.dp),
            )
        }
    }
}

@Composable
private fun StackedListPeekBars(
    seed: CoverStackSeed?,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
) {
    val surfaceColor = LocalSurfaceColor.current
    val isDark = surfaceColor.luminance() < 0.5f
    val fallbackBack = colorScheme.onSurface.copy(alpha = 0.14f).compositeOver(surfaceColor)
    val fallbackFront = colorScheme.onSurface.copy(alpha = 0.24f).compositeOver(surfaceColor)
    val [targetBack, targetFront] = remember(seed, isDark, fallbackBack, fallbackFront) {
        seed?.listStackColors(isDark) ?: (fallbackBack to fallbackFront)
    }
    val animateTransition = remember { seed == null }
    val backColorState = if (animateTransition) {
        animateColorAsState(
            targetValue = targetBack,
            animationSpec = motionScheme.defaultEffectsSpec(),
            label = "List cover back bar",
        )
    } else {
        null
    }
    val frontColorState = if (animateTransition) {
        animateColorAsState(
            targetValue = targetFront,
            animationSpec = motionScheme.defaultEffectsSpec(),
            label = "List cover front bar",
        )
    } else {
        null
    }

    Spacer(
        modifier = modifier
            .height(12.dp)
            .drawBehind {
                val radiusPx = cornerRadius.toPx()
                val cr = CornerRadius(radiusPx, radiusPx)
                val barHeight = 10.dp.toPx()
                val backInset = 7.dp.toPx()
                val frontInset = 3.5.dp.toPx()
                val frontTop = 2.dp.toPx()
                val backWidth = (size.width - backInset * 2f).coerceAtLeast(0f)
                val frontWidth = (size.width - frontInset * 2f).coerceAtLeast(0f)
                if (backWidth > 0f) {
                    drawRoundRect(
                        color = backColorState?.value ?: targetBack,
                        topLeft = Offset(backInset, 0f),
                        size = Size(backWidth, barHeight),
                        cornerRadius = cr,
                    )
                }
                if (frontWidth > 0f) {
                    drawRoundRect(
                        color = frontColorState?.value ?: targetFront,
                        topLeft = Offset(frontInset, frontTop),
                        size = Size(frontWidth, barHeight),
                        cornerRadius = cr,
                    )
                }
            },
    )
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.skydoves.landscapist.ImageOptions
import com.skydoves.landscapist.components.ImageComponent
import com.skydoves.landscapist.components.ImagePluginComponent
import com.skydoves.landscapist.core.ImageRequest
import com.skydoves.landscapist.crossfade.CrossfadePlugin
import com.skydoves.landscapist.image.LandscapistImage
import com.skydoves.landscapist.image.LandscapistImageState
import com.skydoves.landscapist.image.convertToImageBitmap
import com.skydoves.landscapist.plugins.ImagePlugin
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_app_logo
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private const val PREVIOUS_BITMAP_CLEAR_DELAY_MS = 350L

/**
 * Provides a monotonically increasing revision counter read lazily only by failed local `file://`
 * image composables so recovered cached artwork retries without recomposing healthy images.
 */
internal val LocalArtworkRevisionProvider = staticCompositionLocalOf { { 0L } }

private val EmptyImageComponent: ImageComponent = ImagePluginComponent(mutableListOf())
private val DefaultCrossfadeComponent: ImageComponent = ImagePluginComponent(
    mutableListOf(CrossfadePlugin()),
)

@Composable
fun BetterImage(
    model: () -> Any?,
    contentDescription: String?,
    modifier: Modifier,
    vararg plugins: ImagePlugin,
) {
    BetterImage(
        model = model,
        contentDescription = contentDescription,
        modifier = modifier,
        headers = emptyMap(),
        contentScale = ContentScale.Crop,
        onImageStateChanged = null,
        plugins = plugins,
        content = null,
    )
}

@Composable
fun BetterImage(
    model: () -> Any?,
    contentDescription: String?,
    modifier: Modifier,
    headers: Map<String, String> = emptyMap(),
    contentScale: ContentScale = ContentScale.Crop,
    onImageStateChanged: ((LandscapistImageState) -> Unit)? = null,
    vararg plugins: ImagePlugin,
    content: (@Composable () -> Unit)? = null,
) {
    if (LocalInspectionMode.current) {
        Image(painterResource(Res.drawable.ic_app_logo), "", modifier)
        return
    }
    val loader = rememberImageLoader()
    if (loader == null) {
        Box(modifier)
        return
    }
    val requestBuilder: (ImageRequest.Builder.() -> Unit)? = remember(headers) {
        if (headers.isEmpty()) null else {
            { headers(headers) }
        }
    }
    val imageOptions = remember(contentDescription, contentScale) {
        ImageOptions(
            contentDescription = contentDescription,
            contentScale = contentScale,
        )
    }
    val modelValue = model()
    val isLocalFile = (modelValue as? String)?.startsWith("file://", ignoreCase = true) == true
    val artworkRevisionProvider = LocalArtworkRevisionProvider.current
    var failedAtRevision by remember(modelValue) { mutableStateOf<Long?>(null) }
    var retryNonce by remember(modelValue) { mutableStateOf(0L) }
    if (isLocalFile && failedAtRevision != null) {
        val currentRevision = artworkRevisionProvider()
        LaunchedEffect(modelValue, currentRevision) {
            if (failedAtRevision != null && currentRevision != failedAtRevision) {
                failedAtRevision = null
                retryNonce++
            }
        }
    }
    val resolvedModel = remember(modelValue) { { modelValue } }
    val cachedBitmap = remember(modelValue, loader) {
        (modelValue as? String)?.let(loader::peekMemoryCache)?.data?.let(::convertToImageBitmap)
    }
    val isMemoryCached = content == null && cachedBitmap != null
    var previousModel by remember { mutableStateOf(modelValue) }
    var previousBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var currentBitmap by remember { mutableStateOf(cachedBitmap) }
    if (previousModel != modelValue) {
        if (modelValue == null) {
            previousBitmap = null
            currentBitmap = null
        } else {
            if (currentBitmap != null) {
                previousBitmap = currentBitmap
            }
            currentBitmap = cachedBitmap
        }
        previousModel = modelValue
    } else if (currentBitmap == null && cachedBitmap != null) {
        currentBitmap = cachedBitmap
    }
    LaunchedEffect(modelValue, currentBitmap, isMemoryCached) {
        if (previousBitmap != null && currentBitmap != null) {
            if (!isMemoryCached) delay(PREVIOUS_BITMAP_CLEAR_DELAY_MS.milliseconds)
            previousBitmap = null
        }
    }
    val latestOnStateChanged by rememberUpdatedState(onImageStateChanged)
    val latestRevisionProvider by rememberUpdatedState(artworkRevisionProvider)
    val wrappedOnStateChanged: (LandscapistImageState) -> Unit = remember(modelValue) {
        { state ->
            when (state) {
                is LandscapistImageState.Success -> {
                    failedAtRevision = null
                    state.data?.let(::convertToImageBitmap)?.let { currentBitmap = it }
                }
                is LandscapistImageState.Failure -> {
                    previousBitmap = null
                    currentBitmap = null
                    if (isLocalFile) {
                        failedAtRevision = latestRevisionProvider()
                    }
                }
                else -> Unit
            }
            latestOnStateChanged?.invoke(state)
        }
    }
    val component = if (plugins.isEmpty()) {
        // Memory-cached images with no plugins/fallback hit LandscapistImage's single-node
        // canOwnNode fast path, drawing synchronously on frame 1 without a second layout pass.
        if (isMemoryCached) EmptyImageComponent else DefaultCrossfadeComponent
    } else {
        val pluginKey = remember(*plugins) { plugins.toList() }
        remember(pluginKey) {
            ImagePluginComponent(
                ArrayList<ImagePlugin>(plugins.size + 1).apply {
                    add(CrossfadePlugin())
                    addAll(pluginKey)
                },
            )
        }
    }
    val failureContent: (@Composable BoxScope.(LandscapistImageState.Failure) -> Unit)? =
        if (content != null) {
            { Box(Modifier.matchParentSize()) { content() } }
        } else {
            null
        }
    val imageModifier = if (previousBitmap != null) {
        modifier.drawBehind {
            previousBitmap?.let { drawPreviousBitmap(it, contentScale) }
        }
    } else {
        modifier
    }
    key(retryNonce) {
        LandscapistImage(
            imageModel = resolvedModel,
            modifier = imageModifier,
            landscapist = loader,
            requestBuilder = requestBuilder,
            component = component,
            imageOptions = imageOptions,
            onImageStateChanged = wrappedOnStateChanged,
            failure = failureContent,
        )
    }
}

private fun DrawScope.drawPreviousBitmap(
    bitmap: ImageBitmap,
    contentScale: ContentScale,
) {
    val srcSize = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
    if (srcSize.width <= 0f || srcSize.height <= 0f || size.width <= 0f || size.height <= 0f) return
    val scale = contentScale.computeScaleFactor(srcSize, size)
    val dstWidth = (srcSize.width * scale.scaleX).roundToInt().coerceAtLeast(1)
    val dstHeight = (srcSize.height * scale.scaleY).roundToInt().coerceAtLeast(1)
    val dstLeft = ((size.width - dstWidth) * 0.5f).roundToInt()
    val dstTop = ((size.height - dstHeight) * 0.5f).roundToInt()
    clipRect {
        drawImage(
            image = bitmap,
            dstOffset = IntOffset(dstLeft, dstTop),
            dstSize = IntSize(dstWidth, dstHeight),
            filterQuality = FilterQuality.Medium,
        )
    }
}

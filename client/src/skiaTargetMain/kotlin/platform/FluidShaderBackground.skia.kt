package dev.brahmkshatriya.echo.app.platform

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.skiaShader
import androidx.compose.ui.unit.Density
import com.mikepenz.hypnoticcanvas.RuntimeEffect
import dev.brahmkshatriya.echo.app.ui.components.WavyGrainyShader
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme
import kotlin.math.ceil
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.IRect
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.RuntimeEffect as SkiaRuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.SurfaceOrigin
import org.jetbrains.skia.gpu.ganesh.makeRenderTarget
import org.jetbrains.skia.gpu.ganesh.recordingContext
import org.jetbrains.skia.impl.Managed

internal actual val fluidShaderSupported: Boolean = true

/**
 * Caches the 1/3-resolution SkSL fluid output in a reusable offscreen GPU [Surface] (or raster
 * [Surface] under software rendering) so high-refresh-rate UI animations overlaid on the player
 * blit the cached texture directly without re-running the caustic shader or allocating a
 * full-window `ImageFilter` layer. When [visibleHeight] clips the background (e.g. collapsed
 * mini-player), only the visible top rows are shaded.
 */
@Composable
internal actual fun FluidShaderSurface(
    modifier: Modifier,
    shader: WavyGrainyShader,
    effect: RuntimeEffect,
    grain: ImageBitmap,
    artworkVersion: () -> Int,
    artworkMix: () -> Float,
    frame: () -> Int,
    visibleHeight: ((totalHeightPx: Float, density: Density) -> Float)?,
) {
    val cache = remember(shader, effect) { SkiaFluidSurfaceCache() }
    DisposableEffect(cache) {
        onDispose { cache.close() }
    }
    val grainBrush = remember(grain) {
        ShaderBrush(
            grain.asSkiaBitmap().makeShader(
                FilterTileMode.REPEAT,
                FilterTileMode.REPEAT,
                SamplingMode.DEFAULT,
            ).asComposeShader(),
        )
    }
    val opacity = fluidGrainOpacity(LocalIsDarkTheme.current, shader.grainIntensity)
    Spacer(
        modifier.drawBehind {
            if (size.width <= 0f || size.height <= 0f) return@drawBehind
            val currentFrame = frame()
            val currentMaterialVersion = shader.materialVersion
            val currentArtworkVersion = artworkVersion()
            val currentArtworkMix = artworkMix()
            val renderWidth = fluidRenderDimension(size.width.toInt())
            val renderHeight = fluidRenderDimension(size.height.toInt())
            val rawVisibleHeight = visibleHeight?.invoke(size.height, this)
            val neededRows = computeVisibleFluidRows(rawVisibleHeight, size.height, renderHeight)
            val dstHeight =
                if (neededRows >= renderHeight) {
                    size.height
                } else {
                    (neededRows.toFloat() * size.height / renderHeight).coerceAtMost(size.height)
                }
            drawIntoCanvas { composeCanvas ->
                val skiaCanvas = composeCanvas.skiaCanvas
                cache.drawFluid(
                    targetCanvas = skiaCanvas,
                    shader = shader,
                    effect = effect,
                    renderWidth = renderWidth,
                    renderHeight = renderHeight,
                    neededRows = neededRows,
                    dstWidth = size.width,
                    dstHeight = dstHeight,
                    fullDstHeight = size.height,
                    frame = currentFrame,
                    materialVersion = currentMaterialVersion,
                    artworkVersion = currentArtworkVersion,
                    artworkMix = currentArtworkMix,
                )
            }
            if (opacity > 0f) {
                drawRect(grainBrush, size = Size(size.width, dstHeight), alpha = opacity)
            }
        },
    )
}

internal actual fun createFluidRuntimeEffect(sksl: String): RuntimeEffect? {
    val runtime = SkiaRuntimeEffect.makeForShader(sksl)
    return SkiaFluidRuntimeEffect(RuntimeShaderBuilder(runtime))
}

private class SkiaFluidRuntimeEffect(
    private val builder: RuntimeShaderBuilder,
) : RuntimeEffect {
    override val supported = true
    override val ready = true

    override fun setFloatUniform(name: String, value1: Float) {
        builder.uniform(name, value1)
    }

    override fun setFloatUniform(name: String, value1: Float, value2: Float) {
        builder.uniform(name, value1, value2)
    }

    override fun setFloatUniform(name: String, value1: Float, value2: Float, value3: Float) {
        builder.uniform(name, value1, value2, value3)
    }

    override fun setFloatUniform(name: String, values: FloatArray) {
        builder.uniform(name, values)
    }

    override fun setShaderUniform(name: String, shader: Shader) {
        builder.child(name, shader.skiaShader)
    }

    override fun setTextureUniform(
        name: String,
        image: ImageBitmap,
        tileModeX: TileMode,
        tileModeY: TileMode,
    ) {
        val texture = image.asSkiaBitmap().makeShader(
            tileModeX.fluidTileMode(), tileModeY.fluidTileMode(), SamplingMode.LINEAR,
        )
        builder.child(name, texture)
    }

    fun makeSkiaShader(): org.jetbrains.skia.Shader = builder.makeShader()

    override fun build() = ShaderBrush(builder.makeShader().asComposeShader())
}

private fun TileMode.fluidTileMode(): FilterTileMode = when (this) {
    TileMode.Repeated -> FilterTileMode.REPEAT
    TileMode.Mirror -> FilterTileMode.MIRROR
    TileMode.Decal -> FilterTileMode.DECAL
    else -> FilterTileMode.CLAMP
}

private fun computeVisibleFluidRows(
    visibleHeightPx: Float?,
    totalHeightPx: Float,
    renderHeight: Int,
): Int {
    if (visibleHeightPx == null || totalHeightPx <= 0f || visibleHeightPx >= totalHeightPx) {
        return renderHeight
    }
    // Add 2 extra rows below the clip boundary so linear filtering never samples unshaded rows.
    val scaled = ceil(visibleHeightPx.coerceAtLeast(0f) * renderHeight / totalHeightPx).toInt() + 2
    return scaled.coerceIn(1, renderHeight)
}

private class SkiaFluidSurfaceCache {
    private var surface: Surface? = null
    private var snapshot: Image? = null
    private var shaderPaint: Paint? = null
    private var filterPaint: Paint? = null
    private var cachedFilter: ImageFilter? = null
    private var width: Int = 0
    private var height: Int = 0
    private var lastContext: DirectContext? = null

    private var cachedFrame: Int = Int.MIN_VALUE
    private var cachedMaterialVersion: Int = Int.MIN_VALUE
    private var cachedArtworkVersion: Int = Int.MIN_VALUE
    private var cachedArtworkMix: Float = Float.NaN
    private var cachedValidRows: Int = 0

    private var filterFrame: Int = Int.MIN_VALUE
    private var filterMaterialVersion: Int = Int.MIN_VALUE
    private var filterArtworkVersion: Int = Int.MIN_VALUE
    private var filterArtworkMix: Float = Float.NaN
    private var filterRenderWidth: Int = 0
    private var filterRenderHeight: Int = 0
    private var filterRows: Int = 0
    private var filterDstWidth: Float = Float.NaN
    private var filterFullDstHeight: Float = Float.NaN

    fun drawFluid(
        targetCanvas: SkiaCanvas,
        shader: WavyGrainyShader,
        effect: RuntimeEffect,
        renderWidth: Int,
        renderHeight: Int,
        neededRows: Int,
        dstWidth: Float,
        dstHeight: Float,
        fullDstHeight: Float,
        frame: Int,
        materialVersion: Int,
        artworkVersion: Int,
        artworkMix: Float,
    ) {
        val context = targetCanvas.recordingContext
        if (context == null) {
            // Inside a Compose graphicsLayer / SkPictureRecorder, recordingContext is null.
            // Record a GPU-executed source ImageFilter instead of falling back to CPU rasterization.
            drawRecordedGpuFilter(
                targetCanvas = targetCanvas,
                shader = shader,
                effect = effect,
                renderWidth = renderWidth,
                renderHeight = renderHeight,
                activeRows = neededRows,
                dstWidth = dstWidth,
                dstHeight = dstHeight,
                fullDstHeight = fullDstHeight,
                frame = frame,
                materialVersion = materialVersion,
                artworkVersion = artworkVersion,
                artworkMix = artworkMix,
            )
            return
        }
        val image =
            obtainGpuSnapshot(
                context = context,
                shader = shader,
                effect = effect,
                renderWidth = renderWidth,
                renderHeight = renderHeight,
                neededRows = neededRows,
                frame = frame,
                materialVersion = materialVersion,
                artworkVersion = artworkVersion,
                artworkMix = artworkMix,
            ) ?: return
        targetCanvas.drawImageRect(
            image = image,
            src = SkiaRect.makeXYWH(0f, 0f, renderWidth.toFloat(), neededRows.toFloat()),
            dst = SkiaRect.makeXYWH(0f, 0f, dstWidth, dstHeight),
            samplingMode = SamplingMode.LINEAR,
            paint = null,
            strict = true,
        )
    }

    private fun drawRecordedGpuFilter(
        targetCanvas: SkiaCanvas,
        shader: WavyGrainyShader,
        effect: RuntimeEffect,
        renderWidth: Int,
        renderHeight: Int,
        activeRows: Int,
        dstWidth: Float,
        dstHeight: Float,
        fullDstHeight: Float,
        frame: Int,
        materialVersion: Int,
        artworkVersion: Int,
        artworkMix: Float,
    ) {
        val filterChanged =
            cachedFilter == null ||
                frame != filterFrame ||
                materialVersion != filterMaterialVersion ||
                artworkVersion != filterArtworkVersion ||
                artworkMix != filterArtworkMix ||
                renderWidth != filterRenderWidth ||
                renderHeight != filterRenderHeight ||
                activeRows != filterRows ||
                dstWidth != filterDstWidth ||
                fullDstHeight != filterFullDstHeight
        if (filterChanged) {
            rebuildImageFilter(
                shader = shader,
                effect = effect,
                renderWidth = renderWidth,
                renderHeight = renderHeight,
                activeRows = activeRows,
                dstWidth = dstWidth,
                fullDstHeight = fullDstHeight,
                frame = frame,
                materialVersion = materialVersion,
                artworkVersion = artworkVersion,
                artworkMix = artworkMix,
            )
        }
        val paint = filterPaint ?: return
        if (cachedFilter == null) return
        val dstRect = SkiaRect.makeXYWH(0f, 0f, dstWidth, dstHeight)
        targetCanvas.save()
        try {
            targetCanvas.clipRect(dstRect)
            targetCanvas.drawPaint(paint)
        } finally {
            targetCanvas.restore()
        }
    }

    private fun rebuildImageFilter(
        shader: WavyGrainyShader,
        effect: RuntimeEffect,
        renderWidth: Int,
        renderHeight: Int,
        activeRows: Int,
        dstWidth: Float,
        fullDstHeight: Float,
        frame: Int,
        materialVersion: Int,
        artworkVersion: Int,
        artworkMix: Float,
    ) {
        val skiaShader = makeFluidSkiaShader(shader, effect, renderWidth, renderHeight, artworkMix) ?: return
        var shaderFilter: ImageFilter? = null
        try {
            shaderFilter = ImageFilter.makeShader(
                shader = skiaShader,
                dither = false,
                crop = IRect.makeWH(renderWidth, activeRows),
            )
            val scaleX = texelScale(dstWidth, renderWidth)
            val scaleY = texelScale(fullDstHeight, renderHeight)
            val matrix = Matrix33(
                scaleX, 0f, (1f - scaleX) / 2f,
                0f, scaleY, (1f - scaleY) / 2f,
                0f, 0f, 1f,
            )
            val upscaled = ImageFilter.makeMatrixTransform(matrix, SamplingMode.LINEAR, shaderFilter)
            val paint = filterPaint ?: Paint().apply {
                blendMode = BlendMode.SRC_OVER
                isAntiAlias = false
            }.also { filterPaint = it }
            paint.imageFilter = upscaled
            closeQuietly(cachedFilter)
            cachedFilter = upscaled
            filterFrame = frame
            filterMaterialVersion = materialVersion
            filterArtworkVersion = artworkVersion
            filterArtworkMix = artworkMix
            filterRenderWidth = renderWidth
            filterRenderHeight = renderHeight
            filterRows = activeRows
            filterDstWidth = dstWidth
            filterFullDstHeight = fullDstHeight
        } finally {
            closeQuietly(shaderFilter)
            skiaShader.close()
        }
    }

    private fun obtainGpuSnapshot(
        context: DirectContext,
        shader: WavyGrainyShader,
        effect: RuntimeEffect,
        renderWidth: Int,
        renderHeight: Int,
        neededRows: Int,
        frame: Int,
        materialVersion: Int,
        artworkVersion: Int,
        artworkMix: Float,
    ): Image? {
        val targetSurface = ensureGpuSurface(context, renderWidth, renderHeight) ?: return null
        val contentChanged =
            snapshot == null ||
                frame != cachedFrame ||
                materialVersion != cachedMaterialVersion ||
                artworkVersion != cachedArtworkVersion ||
                artworkMix != cachedArtworkMix ||
                neededRows > cachedValidRows
        if (!contentChanged) return snapshot

        // Release the previous snapshot before writing so Ganesh keeps the surface uniquely
        // referenced and updates the GPU texture in place without a copy-on-write clone.
        releaseSnapshot()
        renderFluidRows(
            surface = targetSurface,
            shader = shader,
            effect = effect,
            renderWidth = renderWidth,
            renderHeight = renderHeight,
            activeRows = neededRows,
            artworkMix = artworkMix,
        )
        snapshot = runCatching { targetSurface.makeImageSnapshot() }.getOrNull()
        cachedFrame = frame
        cachedMaterialVersion = materialVersion
        cachedArtworkVersion = artworkVersion
        cachedArtworkMix = artworkMix
        cachedValidRows = neededRows
        return snapshot
    }

    fun close() {
        releaseSurface()
        filterPaint?.imageFilter = null
        closeQuietly(cachedFilter)
        cachedFilter = null
        closeQuietly(filterPaint)
        filterPaint = null
        closeQuietly(shaderPaint)
        shaderPaint = null
    }

    private fun ensureGpuSurface(
        context: DirectContext,
        renderWidth: Int,
        renderHeight: Int,
    ): Surface? {
        if (renderWidth <= 0 || renderHeight <= 0) return null
        val existing = surface
        if (existing != null && width == renderWidth && height == renderHeight && lastContext == context) {
            return existing
        }
        releaseSurface()
        val created = createGpuBackingSurface(context, renderWidth, renderHeight) ?: return null
        surface = created
        width = renderWidth
        height = renderHeight
        lastContext = context
        return created
    }

    private fun createGpuBackingSurface(
        context: DirectContext,
        renderWidth: Int,
        renderHeight: Int,
    ): Surface? =
        runCatching {
            Surface.makeRenderTarget(
                context = context,
                budgeted = true,
                imageInfo = ImageInfo.makeS32(renderWidth, renderHeight, ColorAlphaType.PREMUL),
                sampleCount = 0,
                origin = SurfaceOrigin.TOP_LEFT,
                surfaceProps = null,
                shouldCreateWithMips = false,
            )
        }.getOrNull()

    private fun makeFluidSkiaShader(
        shader: WavyGrainyShader,
        effect: RuntimeEffect,
        renderWidth: Int,
        renderHeight: Int,
        artworkMix: Float,
    ): org.jetbrains.skia.Shader? {
        shader.applyUniforms(effect, 0f, renderWidth.toFloat(), renderHeight.toFloat())
        effect.setFloatUniform("uArtworkMix", artworkMix)
        return if (effect is SkiaFluidRuntimeEffect) {
            effect.makeSkiaShader()
        } else {
            val brush = effect.build() as? ShaderBrush ?: return null
            brush.createShader(Size(renderWidth.toFloat(), renderHeight.toFloat())).skiaShader
        }
    }

    private fun renderFluidRows(
        surface: Surface,
        shader: WavyGrainyShader,
        effect: RuntimeEffect,
        renderWidth: Int,
        renderHeight: Int,
        activeRows: Int,
        artworkMix: Float,
    ) {
        val skiaShader = makeFluidSkiaShader(shader, effect, renderWidth, renderHeight, artworkMix) ?: return
        val paint =
            shaderPaint
                ?: Paint().apply {
                    blendMode = BlendMode.SRC
                    isAntiAlias = false
                }.also { shaderPaint = it }
        try {
            paint.shader = skiaShader
            surface.canvas.drawRect(
                SkiaRect.makeXYWH(0f, 0f, renderWidth.toFloat(), activeRows.toFloat()),
                paint,
            )
        } finally {
            paint.shader = null
            skiaShader.close()
        }
    }

    private fun texelScale(output: Float, input: Int): Float =
        if (input > 1) (output - 1f) / (input - 1) else output

    private fun releaseSnapshot() {
        val current = snapshot
        snapshot = null
        closeQuietly(current)
    }

    private fun releaseSurface() {
        releaseSnapshot()
        val current = surface
        surface = null
        width = 0
        height = 0
        lastContext = null
        cachedValidRows = 0
        closeQuietly(current)
    }

    private fun closeQuietly(resource: Managed?) {
        if (resource == null) return
        try {
            resource.close()
        } catch (_: Throwable) {
            // Ignore teardown errors if the underlying GPU context was already lost or destroyed.
        }
    }
}

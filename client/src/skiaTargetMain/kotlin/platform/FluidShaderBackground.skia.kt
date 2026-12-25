package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.skiaShader
import com.mikepenz.hypnoticcanvas.RuntimeEffect
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.RuntimeEffect as SkiaRuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode

internal actual val fluidShaderSupported: Boolean = true

// Skia concatenates a layer's transform before drawing it into the offscreen buffer.
// Keep the input unscaled so the fluid shader runs at the reduced resolution.
internal actual val upscaleFluidInLayout = false

@Composable
internal actual fun Modifier.fluidGrain(tile: ImageBitmap, intensity: Float): Modifier {
    val upscale = remember { FluidUpscaleEffect() }
    val grain = remember(tile) {
        ShaderBrush(
            tile.asSkiaBitmap().makeShader(
                FilterTileMode.REPEAT,
                FilterTileMode.REPEAT,
                SamplingMode.DEFAULT,
            ).asComposeShader()
        )
    }
    // Draw pixel-sized grain directly onto the display surface after the 1/5-res
    // matrix upscale blit, avoiding full-screen intermediate RuntimeShader FBO passes.
    val opacity = fluidGrainOpacity(LocalIsDarkTheme.current, intensity)
    return drawWithContent {
        drawContent()
        drawRect(grain, alpha = opacity)
    }.graphicsLayer {
        renderEffect = upscale.forSize(size)
    }
}

private class FluidUpscaleEffect {
    private var lastSize = Size.Zero
    private var effect: RenderEffect? = null

    fun forSize(size: Size): RenderEffect? {
        if (size.isEmpty()) return null
        if (size != lastSize) {
            val width = fluidRenderDimension(size.width.toInt())
            val height = fluidRenderDimension(size.height.toInt())
            // Map the first and last input texel centers to the output texel centers so
            // linear filtering never picks up transparent pixels outside the fluid.
            val scaleX = texelScale(size.width, width)
            val scaleY = texelScale(size.height, height)
            val matrix = Matrix33(
                scaleX, 0f, (1f - scaleX) / 2f,
                0f, scaleY, (1f - scaleY) / 2f,
                0f, 0f, 1f,
            )
            effect = ImageFilter.makeMatrixTransform(matrix, SamplingMode.LINEAR, null)
                .asComposeRenderEffect()
            lastSize = size
        }
        return effect
    }

    private fun texelScale(output: Float, input: Int): Float =
        if (input > 1) (output - 1f) / (input - 1) else output
}

internal actual fun createFluidRuntimeEffect(sksl: String): RuntimeEffect? {
    val runtime = SkiaRuntimeEffect.makeForShader(sksl)
    val builder = RuntimeShaderBuilder(runtime)
    return object : RuntimeEffect {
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
            tileModeY: TileMode
        ) {
            val texture = image.asSkiaBitmap().makeShader(
                tileModeX.fluidTileMode(), tileModeY.fluidTileMode(), SamplingMode.LINEAR,
            )
            builder.child(name, texture)
        }

        override fun build() = ShaderBrush(builder.makeShader().asComposeShader())
    }
}

private fun TileMode.fluidTileMode(): FilterTileMode = when (this) {
    TileMode.Repeated -> FilterTileMode.REPEAT
    TileMode.Mirror -> FilterTileMode.MIRROR
    TileMode.Decal -> FilterTileMode.DECAL
    else -> FilterTileMode.CLAMP
}

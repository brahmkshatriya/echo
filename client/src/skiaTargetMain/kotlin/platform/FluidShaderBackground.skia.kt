package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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
    val grain = remember(tile, intensity) { FluidGrainEffect(tile, intensity) }
    return graphicsLayer { renderEffect = grain.forSize(size) }
}

private class FluidGrainEffect(private val tile: ImageBitmap, private val intensity: Float) {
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
            val material = ImageFilter.makeMatrixTransform(matrix, SamplingMode.LINEAR, null)
            val builder = RuntimeShaderBuilder(grainShader)
            val texture = tile.asSkiaBitmap().makeShader(
                FilterTileMode.REPEAT, FilterTileMode.REPEAT, SamplingMode.DEFAULT,
            )
            try {
                builder.child("uGrain", texture)
                builder.uniform("uIntensity", intensity)
                effect = ImageFilter.makeRuntimeShader(builder, "uMaterial", material)
                    .asComposeRenderEffect()
                lastSize = size
            } finally {
                builder.close()
                texture.close()
                material.close()
            }
        }
        return effect
    }

    private fun texelScale(output: Float, input: Int): Float =
        if (input > 1) (output - 1f) / (input - 1) else output

    private companion object {
        val grainShader by lazy { SkiaRuntimeEffect.makeForShader(FluidGrainEffectSource) }
    }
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

private val FluidGrainEffectSource = """
    uniform shader uMaterial;
    uniform shader uGrain;
    uniform float uIntensity;
    half4 main(float2 position) {
        half4 material = uMaterial.eval(position);
        float grain = uGrain.eval(position).a * (1.41421356 * uIntensity);
        return half4(material.rgb - grain * material.a, material.a);
    }
""".trimIndent()

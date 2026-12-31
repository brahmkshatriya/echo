package dev.brahmkshatriya.echo.app.platform

import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader.TileMode.REPEAT
import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import com.mikepenz.hypnoticcanvas.RuntimeEffect
import dev.brahmkshatriya.echo.app.ui.components.WavyGrainyShader
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme

internal actual val fluidShaderSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

@Composable
internal actual fun ProvideFluidGpuContext(content: @Composable (Modifier) -> Unit) = content(Modifier)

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
    val drawFluid = Modifier.drawBehind {
        val currentFrame = frame()
        val currentMaterial = shader.materialVersion
        val currentArtwork = artworkVersion()
        if (currentFrame == Int.MIN_VALUE && currentMaterial == Int.MIN_VALUE && currentArtwork == Int.MIN_VALUE) {
            return@drawBehind
        }
        shader.applyUniforms(effect, 0f, size.width, size.height)
        effect.setFloatUniform("uArtworkMix", artworkMix())
        drawRect(effect.build())
    }
    // The material has already been blurred. Rasterize it into a smaller layer and
    // upscale before applying pixel-sized grain at the display resolution.
    Layout(
        content = { Spacer(drawFluid) },
        modifier = modifier.androidFluidGrain(grain, shader.grainIntensity),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val renderWidth = fluidRenderDimension(width)
        val renderHeight = fluidRenderDimension(height)
        val fluid = measurables.single().measure(Constraints.fixed(renderWidth, renderHeight))
        layout(width, height) {
            fluid.placeWithLayer(0, 0) {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = width.toFloat() / renderWidth
                scaleY = height.toFloat() / renderHeight
                compositingStrategy = CompositingStrategy.Offscreen
            }
        }
    }
}

@Composable
private fun Modifier.androidFluidGrain(tile: ImageBitmap, intensity: Float): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val grain = remember(tile) {
        ShaderBrush(BitmapShader(tile.asAndroidBitmap(), REPEAT, REPEAT).apply {
            filterMode = BitmapShader.FILTER_MODE_NEAREST
        })
    }
    // Approximate the subtractive grain with black alpha at the material's typical tone.
    // This keeps the pixel-sized texture without allocating another screen-sized layer.
    val opacity = fluidGrainOpacity(LocalIsDarkTheme.current, intensity)
    return drawWithContent {
        drawContent()
        drawRect(grain, alpha = opacity)
    }
}

internal actual fun createFluidRuntimeEffect(sksl: String): RuntimeEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val runtime = RuntimeShader(sksl)
    val brush = ShaderBrush(runtime)
    return object : RuntimeEffect {
        override val supported = true
        override val ready = true
        override fun setFloatUniform(name: String, value1: Float) =
            runtime.setFloatUniform(name, value1)

        override fun setFloatUniform(name: String, value1: Float, value2: Float) =
            runtime.setFloatUniform(name, value1, value2)

        override fun setFloatUniform(name: String, value1: Float, value2: Float, value3: Float) =
            runtime.setFloatUniform(name, value1, value2, value3)

        override fun setFloatUniform(name: String, values: FloatArray) =
            runtime.setFloatUniform(name, values)

        override fun setShaderUniform(name: String, shader: Shader) {
            if (shader is BitmapShader) shader.filterMode = BitmapShader.FILTER_MODE_LINEAR
            runtime.setInputShader(name, shader)
        }

        override fun build() = brush
    }
}

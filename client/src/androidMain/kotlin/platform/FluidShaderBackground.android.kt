package dev.brahmkshatriya.echo.app.platform

import android.graphics.RuntimeShader
import android.graphics.BitmapShader
import android.graphics.Shader.TileMode.REPEAT
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.asAndroidBitmap
import com.mikepenz.hypnoticcanvas.RuntimeEffect

internal actual val fluidShaderSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

internal actual val upscaleFluidInLayout = true

@Composable
internal actual fun Modifier.fluidGrain(tile: ImageBitmap, intensity: Float): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val grain = remember(tile) {
        ShaderBrush(BitmapShader(tile.asAndroidBitmap(), REPEAT, REPEAT).apply {
            filterMode = BitmapShader.FILTER_MODE_NEAREST
        })
    }
    // Approximate the subtractive grain with black alpha at the material's typical tone.
    // This keeps the pixel-sized texture without allocating another screen-sized layer.
    val referenceTone = if (isSystemInDarkTheme()) 0.24f else 0.90f
    val opacity = (1.4142135f * intensity / referenceTone).coerceIn(0f, 1f)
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

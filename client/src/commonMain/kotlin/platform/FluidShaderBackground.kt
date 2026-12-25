package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.mikepenz.hypnoticcanvas.RuntimeEffect

internal expect fun createFluidRuntimeEffect(@Suppress("unused", "RedundantSuppression") sksl: String): RuntimeEffect?
internal expect val fluidShaderSupported: Boolean
internal expect val upscaleFluidInLayout: Boolean

internal fun fluidRenderDimension(size: Int): Int = (size / 3).coerceIn(1, 780)

internal fun fluidGrainOpacity(isDarkTheme: Boolean, intensity: Float): Float {
    val referenceTone = if (isDarkTheme) 0.24f else 0.90f
    return (1.4142135f * intensity / referenceTone).coerceIn(0f, 1f)
}

@Suppress("unused", "RedundantSuppression")
@Composable
internal expect fun Modifier.fluidGrain(tile: ImageBitmap, intensity: Float): Modifier

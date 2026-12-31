package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Density
import com.mikepenz.hypnoticcanvas.RuntimeEffect
import dev.brahmkshatriya.echo.app.ui.components.WavyGrainyShader

internal expect fun createFluidRuntimeEffect(@Suppress("unused", "RedundantSuppression") sksl: String): RuntimeEffect?
internal expect val fluidShaderSupported: Boolean

/**
 * Captures the live GPU recording context at an unlayered root so descendant [FluidShaderSurface]
 * composables inside Compose `graphicsLayer`s can still render into a cached offscreen GPU texture
 * instead of re-executing the SkSL caustic shader on every unrelated UI redraw.
 */
@Composable
internal expect fun ProvideFluidGpuContext(content: @Composable (Modifier) -> Unit)

internal fun fluidRenderDimension(size: Int): Int = (size / 3).coerceIn(1, 780)

internal fun fluidGrainOpacity(isDarkTheme: Boolean, intensity: Float): Float {
    val referenceTone = if (isDarkTheme) 0.24f else 0.90f
    return (1.4142135f * intensity / referenceTone).coerceIn(0f, 1f)
}

@Composable
internal expect fun FluidShaderSurface(
    modifier: Modifier,
    shader: WavyGrainyShader,
    effect: RuntimeEffect,
    grain: ImageBitmap,
    artworkVersion: () -> Int,
    artworkMix: () -> Float,
    frame: () -> Int,
    visibleHeight: ((totalHeightPx: Float, density: Density) -> Float)?,
)

package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.mikepenz.hypnoticcanvas.RuntimeEffect

internal expect fun createFluidRuntimeEffect(@Suppress("unused", "RedundantSuppression") sksl: String): RuntimeEffect?
internal expect val fluidShaderSupported: Boolean
internal expect val upscaleFluidInLayout: Boolean

internal fun fluidRenderDimension(size: Int): Int = (size / 5).coerceAtLeast(1)

@Suppress("unused", "RedundantSuppression")
@Composable
internal expect fun Modifier.fluidGrain(tile: ImageBitmap, intensity: Float): Modifier

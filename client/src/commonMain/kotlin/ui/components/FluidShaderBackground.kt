package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import dev.brahmkshatriya.echo.app.platform.DeviceMotionInterpolator
import dev.brahmkshatriya.echo.app.platform.createFluidRuntimeEffect
import dev.brahmkshatriya.echo.app.platform.fluidGrain
import dev.brahmkshatriya.echo.app.platform.fluidRenderDimension
import dev.brahmkshatriya.echo.app.platform.fluidShaderSupported
import dev.brahmkshatriya.echo.app.platform.upscaleFluidInLayout
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerBeat
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerMotion
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerVisualsActive
import kotlinx.coroutines.isActive

/** Follow the display clock, reading motion and invalidating only drawing on each frame. */
@Composable
internal fun FluidShaderBackground(
    modifier: Modifier = Modifier,
    shader: WavyGrainyShader,
    fallback: Brush,
    artwork: ImageBitmap? = null,
    artworkInfluence: Float = 1f,
    transitionActive: () -> Boolean = { false },
) {
    val noise by produceState<ImageBitmap?>(null) {
        if (fluidShaderSupported) value = FluidNoise.load()
    }
    val grain = if (fluidShaderSupported) rememberFilmGrainTile().value else null
    val effect = remember(shader, noise, grain) {
        if (noise == null || grain == null) null else createFluidRuntimeEffect(shader.sksl)
    }
    val emptyArtwork = remember { ImageBitmap(1, 1) }
    val artworkAmount = animateFloatAsState(
        if (artwork == null) 0f else 1f,
        tween(250),
        label = "Fluid artwork arrival",
    )
    DisposableEffect(effect, artwork, noise) {
        val image = artwork ?: emptyArtwork
        effect?.setTextureUniform("uArtwork", image)
        effect?.setFloatUniform("uArtworkSize", image.width.toFloat(), image.height.toFloat())
        noise?.let {
            effect?.setTextureUniform("uNoise", it, TileMode.Repeated, TileMode.Repeated)
            effect?.setFloatUniform("uNoiseSize", it.width.toFloat(), it.height.toFloat())
        }
        onDispose {}
    }
    val active = LocalPlayerVisualsActive.current
    val motion = LocalPlayerMotion.current
    val beat = LocalPlayerBeat.current
    val isTransitionActive by rememberUpdatedState(transitionActive)
    var frame by remember(shader) { mutableIntStateOf(0) }
    LaunchedEffect(effect, active, motion, beat) {
        if (effect == null || !active) return@LaunchedEffect
        var previous = 0L
        val interpolator = DeviceMotionInterpolator()
        while (isActive) {
            withFrameNanos { now ->
                // Cap the fluid at 60 Hz or 30 Hz while the sheet or cover is moving.
                // Those layers still use every display frame.
                val minimumInterval = if (isTransitionActive()) 31_000_000L else 15_000_000L
                if (previous != 0L && now - previous < minimumInterval)
                    return@withFrameNanos
                val dt = if (previous == 0L) 0f else (now - previous) / 1_000_000_000f
                previous = now
                shader.updateMotion(
                    interpolator.update(motion.value, dt),
                    dt,
                    beat?.value?.level(now) ?: 0f
                )
                frame++
            }
        }
    }
    val drawFluid = Modifier.drawBehind {
        frame
        if (effect == null) drawRect(fallback)
        else {
            shader.applyUniforms(effect, 0f, size.width, size.height)
            effect.setFloatUniform("uArtworkMix", artworkAmount.value * artworkInfluence)
            drawRect(effect.build())
        }
    }
    if (effect == null || grain == null) {
        Spacer(modifier.then(drawFluid))
    } else {
        // The material has already been blurred. Rasterize it into a smaller layer and
        // upscale before applying pixel-sized grain at the display resolution.
        Layout(
            content = { Spacer(drawFluid) },
            modifier = modifier.fluidGrain(grain, shader.grainIntensity),
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val renderWidth = fluidRenderDimension(width)
            val renderHeight = fluidRenderDimension(height)
            val fluid = measurables.single().measure(Constraints.fixed(renderWidth, renderHeight))
            layout(width, height) {
                if (upscaleFluidInLayout) {
                    fluid.placeWithLayer(0, 0) {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = width.toFloat() / renderWidth
                        scaleY = height.toFloat() / renderHeight
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                } else {
                    fluid.place(0, 0)
                }
            }
        }
    }
}

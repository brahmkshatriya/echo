package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import dev.brahmkshatriya.echo.app.platform.DeviceMotion
import dev.brahmkshatriya.echo.app.platform.DeviceMotionInterpolator
import dev.brahmkshatriya.echo.app.playback.PlayerBeatPlayback
import dev.brahmkshatriya.echo.app.platform.createFluidRuntimeEffect
import dev.brahmkshatriya.echo.app.platform.fluidGrain
import dev.brahmkshatriya.echo.app.platform.fluidRenderDimension
import dev.brahmkshatriya.echo.app.platform.fluidShaderSupported
import dev.brahmkshatriya.echo.app.platform.upscaleFluidInLayout
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerBeat
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerMotion
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerVisualsActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/** Follow the display clock, reading motion and invalidating only drawing on each frame. */
@Composable
internal fun FluidShaderBackground(
    modifier: Modifier = Modifier,
    shader: WavyGrainyShader,
    fallback: Brush,
    artwork: ImageBitmap? = null,
    artworkInfluence: Float = 1f,
    pauseWhile: (() -> Boolean)? = null,
    lowFrameRate: () -> Boolean = { false },
    transitionActive: () -> Boolean = { false },
) {
    val grain = if (fluidShaderSupported) rememberFilmGrainTile().value else null
    val effect = remember(shader, grain) {
        if (grain == null) null else createFluidRuntimeEffect(shader.sksl)
    }
    val emptyArtwork = remember { ImageBitmap(1, 1) }
    val artworkAmount = animateFloatAsState(
        if (artwork == null) 0f else 1f,
        tween(250),
        label = "Fluid artwork arrival",
    )
    DisposableEffect(effect, artwork) {
        val image = artwork ?: emptyArtwork
        effect?.setTextureUniform("uArtwork", image)
        effect?.setFloatUniform("uArtworkSize", image.width.toFloat(), image.height.toFloat())
        onDispose {}
    }
    val active = LocalPlayerVisualsActive.current
    val motion = LocalPlayerMotion.current
    val beat = LocalPlayerBeat.current
    val isTransitionActive by rememberUpdatedState(transitionActive)
    val isLowFrameRate by rememberUpdatedState(lowFrameRate)
    val currentPauseWhile by rememberUpdatedState(pauseWhile)
    val hasPauseControl = pauseWhile != null
    var frame by remember(shader) { mutableIntStateOf(0) }
    LaunchedEffect(effect, active, motion, beat, hasPauseControl) {
        if (effect == null || !active) return@LaunchedEffect
        val interpolator = DeviceMotionInterpolator()
        if (!hasPauseControl) {
            runFluidMotionLoop(
                shader = shader,
                interpolator = interpolator,
                motion = motion,
                beat = beat,
                isTransitionActive = { isTransitionActive() },
                isLowFrameRate = { isLowFrameRate() },
                onFrame = { frame++ },
            )
            return@LaunchedEffect
        }
        snapshotFlow { currentPauseWhile?.invoke() == true }
            .distinctUntilChanged()
            .collectLatest { paused ->
                if (paused) return@collectLatest
                runFluidMotionLoop(
                    shader = shader,
                    interpolator = interpolator,
                    motion = motion,
                    beat = beat,
                    isTransitionActive = { isTransitionActive() },
                    isLowFrameRate = { isLowFrameRate() },
                    onFrame = { frame++ },
                )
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

private suspend fun runFluidMotionLoop(
    shader: WavyGrainyShader,
    interpolator: DeviceMotionInterpolator,
    motion: State<DeviceMotion>,
    beat: State<PlayerBeatPlayback?>?,
    isTransitionActive: () -> Boolean,
    isLowFrameRate: () -> Boolean,
    onFrame: () -> Unit,
) {
    var previous = 0L
    while (coroutineContext.isActive) {
        withFrameNanos { now ->
            // Render at full display refresh rate (120 Hz on 120 Hz panels) when expanded and
            // settled, 60 Hz during transitions, and 20 Hz when collapsed to the miniplayer.
            val minimumInterval = when {
                isLowFrameRate() -> 50_000_000L
                isTransitionActive() -> 15_000_000L
                else -> 0L
            }
            if (previous != 0L && now - previous < minimumInterval) {
                return@withFrameNanos
            }
            val dt = if (previous == 0L) 0f else (now - previous) / 1_000_000_000f
            previous = now
            shader.updateMotion(
                interpolator.update(motion.value, dt),
                dt,
                beat?.value?.level(now) ?: 0f,
            )
            onFrame()
        }
    }
}

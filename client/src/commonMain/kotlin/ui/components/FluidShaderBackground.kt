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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Density
import dev.brahmkshatriya.echo.app.platform.DeviceMotion
import dev.brahmkshatriya.echo.app.platform.DeviceMotionInterpolator
import dev.brahmkshatriya.echo.app.platform.FluidShaderSurface
import dev.brahmkshatriya.echo.app.platform.createFluidRuntimeEffect
import dev.brahmkshatriya.echo.app.platform.fluidShaderSupported
import dev.brahmkshatriya.echo.app.playback.PlayerBeatPlayback
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerBeat
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerMotion
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerVisualsActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds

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
    visibleHeight: ((totalHeightPx: Float, density: Density) -> Float)? = null,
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
    var artworkVersion by remember(effect) { mutableIntStateOf(0) }
    DisposableEffect(effect, artwork) {
        val image = artwork ?: emptyArtwork
        effect?.setTextureUniform("uArtwork", image)
        effect?.setFloatUniform("uArtworkSize", image.width.toFloat(), image.height.toFloat())
        artworkVersion++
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
        snapshotFlow {
            val paused = hasPauseControl && currentPauseWhile?.invoke() == true
            if (paused) FluidLoopMode.Paused
            else if (isLowFrameRate()) FluidLoopMode.LowRate
            else FluidLoopMode.Active
        }
            .distinctUntilChanged()
            .collectLatest { mode ->
                if (mode == FluidLoopMode.Paused) return@collectLatest
                runFluidMotionLoop(
                    shader = shader,
                    interpolator = interpolator,
                    motion = motion,
                    beat = beat,
                    lowRate = mode == FluidLoopMode.LowRate,
                    isTransitionActive = { isTransitionActive() },
                    onFrame = { frame++ },
                )
            }
    }
    if (effect == null || grain == null) {
        val drawFallback = Modifier.drawBehind { drawRect(fallback) }
        Spacer(modifier.then(drawFallback))
    } else {
        FluidShaderSurface(
            modifier = modifier,
            shader = shader,
            effect = effect,
            grain = grain,
            artworkVersion = { artworkVersion },
            artworkMix = { artworkAmount.value * artworkInfluence },
            frame = { frame },
            visibleHeight = visibleHeight,
        )
    }
}

private enum class FluidLoopMode {
    Paused,
    LowRate,
    Active,
}

private suspend fun runFluidMotionLoop(
    shader: WavyGrainyShader,
    interpolator: DeviceMotionInterpolator,
    motion: State<DeviceMotion>,
    beat: State<PlayerBeatPlayback?>?,
    lowRate: Boolean,
    isTransitionActive: () -> Boolean,
    onFrame: () -> Unit,
) {
    var previous = 0L
    while (coroutineContext.isActive) {
        var sleepMs = 0L
        withFrameNanos { now ->
            // Render at full native display refresh rate when expanded and settled, 60 Hz during
            // transitions, and 20 Hz when collapsed to the miniplayer.
            val elapsed = if (previous == 0L) Long.MAX_VALUE else now - previous
            val minimumInterval = when {
                lowRate -> 50_000_000L
                isTransitionActive() -> 15_000_000L
                else -> 0L
            }
            if (elapsed < minimumInterval) {
                if (lowRate) {
                    sleepMs = ((minimumInterval - elapsed) / 1_000_000L - 4L).coerceAtLeast(0L)
                }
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
            // Sleep between collapsed 20 Hz updates instead of waking the frame clock
            // on every skipped vsync; mode transitions cancel this coroutine immediately.
            if (lowRate) {
                sleepMs = 42L
            }
        }
        if (sleepMs > 0L) {
            delay(sleepMs.milliseconds)
        }
    }
}

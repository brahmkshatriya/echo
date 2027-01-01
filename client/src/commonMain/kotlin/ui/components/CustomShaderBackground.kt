package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import dev.brahmkshatriya.echo.app.platform.DeviceMotion
import dev.brahmkshatriya.echo.app.platform.DeviceMotionInterpolator
import dev.brahmkshatriya.echo.app.platform.createFluidRuntimeEffect
import dev.brahmkshatriya.echo.app.platform.fluidShaderSupported
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerBeat
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerMotion
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerVisualsActive
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme
import kotlin.coroutines.coroutineContext
import kotlin.math.exp
import kotlinx.coroutines.isActive

private data class CustomShaderUniforms(
    val hasResolution: Boolean,
    val hasTime: Boolean,
    val hasBeat: Boolean,
    val hasEnergy: Boolean,
    val hasTilt: Boolean,
    val hasIsDark: Boolean,
    val hasColorPrimary: Boolean,
    val hasColorSecondary: Boolean,
    val hasColorTertiary: Boolean,
    val hasColorSurface: Boolean,
    val hasArtwork: Boolean,
    val hasArtworkSize: Boolean,
    val hasArtworkMix: Boolean,
) {
    val needsAnimation: Boolean
        get() = hasTime || hasBeat || hasEnergy || hasTilt

    companion object {
        fun inspect(sksl: String): CustomShaderUniforms {
            fun hasUniform(name: String): Boolean =
                Regex("""uniform\s+\w+\s+$name\b""").containsMatchIn(sksl)

            return CustomShaderUniforms(
                hasResolution = hasUniform("uResolution"),
                hasTime = hasUniform("uTime"),
                hasBeat = hasUniform("uBeat"),
                hasEnergy = hasUniform("uEnergy"),
                hasTilt = hasUniform("uTilt"),
                hasIsDark = hasUniform("uIsDark"),
                hasColorPrimary = hasUniform("uColorPrimary"),
                hasColorSecondary = hasUniform("uColorSecondary"),
                hasColorTertiary = hasUniform("uColorTertiary"),
                hasColorSurface = hasUniform("uColorSurface"),
                hasArtwork = hasUniform("uArtwork"),
                hasArtworkSize = hasUniform("uArtworkSize"),
                hasArtworkMix = hasUniform("uArtworkMix"),
            )
        }
    }
}

/**
 * Compiles and renders an extension-supplied SkSL / AGSL runtime shader with Echo's standard
 * uniform contract (`uResolution`, `uTime`, `uBeat`, `uEnergy`, `uTilt`, `uIsDark`, theme RGB
 * colors, and `uArtwork` texture). Safely falls back to a palette gradient on unsupported devices
 * or invalid shader code.
 */
@Composable
internal fun CustomShaderBackground(
    sksl: String,
    modifier: Modifier = Modifier,
    scheme: ColorScheme = colorScheme,
    artwork: ImageBitmap? = null,
    animate: Boolean = true,
    staticTimeSeconds: Float = 2.0f,
) {
    val fallbackBrush = remember(scheme.primaryContainer, scheme.secondaryContainer, scheme.tertiaryContainer) {
        Brush.linearGradient(
            colors = listOf(
                scheme.primaryContainer,
                scheme.secondaryContainer,
                scheme.tertiaryContainer,
            ),
        )
    }
    val uniforms = remember(sksl) { CustomShaderUniforms.inspect(sksl) }
    val effect = remember(sksl) {
        if (!fluidShaderSupported || sksl.isBlank()) null
        else runCatching { createFluidRuntimeEffect(sksl) }.getOrNull()
    }
    if (effect == null) {
        Spacer(modifier.drawBehind { drawRect(fallbackBrush) })
        return
    }

    val emptyArtwork = remember { ImageBitmap(1, 1) }
    val artworkAmount = animateFloatAsState(
        targetValue = if (artwork == null) 0f else 1f,
        animationSpec = tween(250),
        label = "Custom shader artwork arrival",
    )
    var artworkVersion by remember(effect) { mutableIntStateOf(0) }
    DisposableEffect(effect, artwork, uniforms.hasArtwork, uniforms.hasArtworkSize) {
        if (uniforms.hasArtwork || uniforms.hasArtworkSize) {
            val image = artwork ?: emptyArtwork
            if (uniforms.hasArtwork) {
                try {
                    effect.setTextureUniform("uArtwork", image)
                } catch (_: Throwable) {
                }
            }
            if (uniforms.hasArtworkSize) {
                try {
                    effect.setFloatUniform("uArtworkSize", image.width.toFloat(), image.height.toFloat())
                } catch (_: Throwable) {
                }
            }
            artworkVersion++
        }
        onDispose {}
    }

    val visualsActive = LocalPlayerVisualsActive.current
    val motion = LocalPlayerMotion.current
    val beat = LocalPlayerBeat.current
    val isDark = LocalIsDarkTheme.current

    var elapsedSeconds by remember(sksl) { mutableFloatStateOf(staticTimeSeconds) }
    var beatLevel by remember(sksl) { mutableFloatStateOf(0f) }
    var smoothEnergy by remember(sksl) { mutableFloatStateOf(0f) }
    var smoothedMotion by remember(sksl) { mutableStateOf(DeviceMotion()) }
    var frame by remember(sksl) { mutableIntStateOf(0) }

    val shouldAnimate = animate && visualsActive && uniforms.needsAnimation
    LaunchedEffect(effect, shouldAnimate, motion, beat) {
        if (!shouldAnimate) return@LaunchedEffect
        val interpolator = DeviceMotionInterpolator()
        var previous = 0L
        while (coroutineContext.isActive) {
            withFrameNanos { now ->
                val dt = if (previous == 0L) 0f else ((now - previous) / 1_000_000_000f).coerceIn(0f, 0.1f)
                previous = now
                elapsedSeconds += dt
                val currentBeat = (beat?.value?.level(now) ?: 0f).coerceAtLeast(0f)
                beatLevel = currentBeat
                val alpha = (1f - exp(-dt * 8f)).coerceIn(0f, 1f)
                smoothEnergy += (currentBeat - smoothEnergy) * alpha
                smoothedMotion = interpolator.update(motion.value, dt)
                frame++
            }
        }
    }

    Spacer(
        modifier.drawBehind {
            if (size.width <= 0f || size.height <= 0f) return@drawBehind
            // Subscribe to frame & artworkVersion invalidation inside the draw phase.
            if (frame == Int.MIN_VALUE && artworkVersion == Int.MIN_VALUE) return@drawBehind
            runCatching {
                if (uniforms.hasResolution) {
                    effect.setFloatUniform("uResolution", size.width, size.height)
                }
                if (uniforms.hasTime) {
                    effect.setFloatUniform("uTime", elapsedSeconds)
                }
                if (uniforms.hasBeat) {
                    effect.setFloatUniform("uBeat", beatLevel)
                }
                if (uniforms.hasEnergy) {
                    effect.setFloatUniform("uEnergy", smoothEnergy)
                }
                if (uniforms.hasTilt) {
                    effect.setFloatUniform("uTilt", smoothedMotion.tilt.x, smoothedMotion.tilt.y)
                }
                if (uniforms.hasIsDark) {
                    effect.setFloatUniform("uIsDark", if (isDark) 1f else 0f)
                }
                if (uniforms.hasColorPrimary) {
                    effect.setFloatUniform("uColorPrimary", scheme.primary.red, scheme.primary.green, scheme.primary.blue)
                }
                if (uniforms.hasColorSecondary) {
                    effect.setFloatUniform("uColorSecondary", scheme.secondary.red, scheme.secondary.green, scheme.secondary.blue)
                }
                if (uniforms.hasColorTertiary) {
                    effect.setFloatUniform("uColorTertiary", scheme.tertiary.red, scheme.tertiary.green, scheme.tertiary.blue)
                }
                if (uniforms.hasColorSurface) {
                    effect.setFloatUniform("uColorSurface", scheme.surface.red, scheme.surface.green, scheme.surface.blue)
                }
                if (uniforms.hasArtworkMix) {
                    effect.setFloatUniform("uArtworkMix", artworkAmount.value)
                }
                drawRect(effect.build())
            }.onFailure {
                drawRect(fallbackBrush)
            }
        },
    )
}

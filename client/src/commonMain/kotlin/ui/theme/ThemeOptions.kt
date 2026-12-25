package dev.brahmkshatriya.echo.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlinx.serialization.Serializable

@Serializable
enum class PlayerColorSource(val label: String) { CoverArt("Cover Art"), AppColors("App Colors") }

val LocalPlayerColorSource = staticCompositionLocalOf<MutableState<PlayerColorSource>> {
    error("EchoTheme must provide the player color source")
}
val LocalAmoledEnabled = staticCompositionLocalOf<MutableState<Boolean>> {
    error("EchoTheme must provide AMOLED mode")
}

/** Keep the theme's container hues, drawing their tonal ramp toward the pure surface. */
internal fun ColorScheme.withAmoledSurfaces(dark: Boolean): ColorScheme {
    val pureSurface = if (dark) Color.Black else Color.White
    fun container(color: Color) = lerp(color, pureSurface, 0.25f)
    val high = container(surfaceContainerHigh)
    val highest = container(surfaceContainerHighest)
    return copy(
        background = pureSurface,
        surface = pureSurface,
        surfaceDim = if (dark) pureSurface else container(surfaceDim),
        surfaceBright = if (dark) container(surfaceBright) else pureSurface,
        surfaceVariant = container(surfaceVariant),
        surfaceContainer = container(surfaceContainer),
        surfaceContainerHigh = high,
        surfaceContainerHighest = highest,
        surfaceContainerLow = high,
        surfaceContainerLowest = highest,
    )
}

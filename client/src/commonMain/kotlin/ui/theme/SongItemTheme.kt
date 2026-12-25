package dev.brahmkshatriya.echo.app.ui.theme

import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.Serializable

@Serializable
enum class SongItemTheme { Colorful, Surface, Shader }

val LocalSongItemTheme = staticCompositionLocalOf<MutableState<SongItemTheme>> {
    error("EchoTheme must provide the song item theme")
}

// The mode applied to this player; video players keep the existing colorful treatment.
internal val LocalPlayerItemTheme = staticCompositionLocalOf { SongItemTheme.Colorful }
internal val LocalPlayerSurfaceContainerProgress = staticCompositionLocalOf<State<Float>?> { null }

internal val playerItemBackgroundColor: Color
    @Composable get() = when (LocalPlayerItemTheme.current) {
        SongItemTheme.Colorful -> colorScheme.primaryContainer
        SongItemTheme.Shader -> colorScheme.surface
        SongItemTheme.Surface -> lerp(
            colorScheme.surface,
            colorScheme.surfaceContainer,
            LocalPlayerSurfaceContainerProgress.current?.value ?: 0f,
        )
    }

internal val playerItemContentColor: Color
    @Composable get() = when (LocalPlayerItemTheme.current) {
        SongItemTheme.Colorful -> colorScheme.onPrimaryContainer
        SongItemTheme.Surface, SongItemTheme.Shader -> colorScheme.onSurface
    }

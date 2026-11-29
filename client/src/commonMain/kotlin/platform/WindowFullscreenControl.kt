package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf

class WindowFullscreenControl(
    val isFullscreen: State<Boolean>,
    val toggle: () -> Unit,
)

val LocalWindowFullscreenControl = staticCompositionLocalOf<WindowFullscreenControl?> { null }

package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import dev.brahmkshatriya.echo.app.platform.DeviceMotion
import dev.brahmkshatriya.echo.app.platform.DeviceMotionAccess
import dev.brahmkshatriya.echo.app.playback.PlayerBeatPlayback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState

private val StillMotion: State<DeviceMotion> = mutableStateOf(DeviceMotion())
internal val LocalPlayerMotion = staticCompositionLocalOf { StillMotion }
internal val LocalPlayerBeat = staticCompositionLocalOf<State<PlayerBeatPlayback?>?> { null }
internal val LocalPlayerVisualsActive = staticCompositionLocalOf { true }
internal val LocalMotionEffects = staticCompositionLocalOf<MotionEffectsSettings> {
    error("EchoTheme must provide motion effects settings")
}
internal val LocalFftInterpolation = staticCompositionLocalOf<MutableState<Boolean>> {
    error("EchoTheme must provide the FFT interpolation setting")
}
internal val LocalKineticShapesEnabled = staticCompositionLocalOf<MutableState<Boolean>> {
    error("EchoTheme must provide the kinetic shapes setting")
}

@Stable
internal class MotionEffectsSettings(
    private val access: DeviceMotionAccess,
    private val preference: MutableState<Boolean>,
) {
    val enabled: Boolean get() = access.granted && preference.value
    val canToggle: Boolean get() = access.granted || access.requestPermission != null
    val explanation: String? get() = access.explanation
    val supported: Boolean get() = access.supported

    fun setEnabled(enabled: Boolean) {
        preference.value = enabled
        if (enabled && !access.granted) access.requestPermission?.invoke()
    }
}

@Composable
internal fun playerWindowVisible(): Boolean {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // An overlay or another window can take focus while the player is still visible.
    return lifecycle.isAtLeast(Lifecycle.State.STARTED)
}

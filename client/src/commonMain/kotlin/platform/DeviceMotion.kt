package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import kotlin.math.exp

@Immutable
internal data class DeviceMotion(
    /** Filtered tilt relative to the viewing pose, bounded to [-1, 1] on each screen axis. */
    val tilt: Offset = Offset.Zero,
    /** Gravity-removed acceleration, in g, pointing in the screen-space inertial direction. */
    val acceleration: Offset = Offset.Zero,
    val shake: Float = 0f,
    /** Gravity-removed screen-normal acceleration in g, used for outward/inward fluid pushes. */
    val depthAcceleration: Float = 0f,
)

/** Resample filtered sensor targets on the display clock, without a second sensor listener. */
internal class DeviceMotionInterpolator {
    private var value = DeviceMotion()

    fun update(target: DeviceMotion, deltaSeconds: Float): DeviceMotion {
        val fraction = 1f - exp(-deltaSeconds.coerceIn(0f, 0.1f) / 0.025f)
        value = DeviceMotion(
            tilt = lerp(value.tilt, target.tilt, fraction),
            acceleration = lerp(value.acceleration, target.acceleration, fraction),
            shake = value.shake + (target.shake - value.shake) * fraction,
            depthAcceleration = value.depthAcceleration + (target.depthAcceleration - value.depthAcceleration) * fraction,
        )
        return value
    }
}

@Composable
internal expect fun rememberDeviceMotion(enabled: Boolean): State<DeviceMotion>

@Immutable
internal data class DeviceMotionAccess(
    val granted: Boolean,
    val requestPermission: (() -> Unit)? = null,
    val explanation: String? = null,
    val supported: Boolean = true,
)

@Composable
internal expect fun deviceMotionAccess(): DeviceMotionAccess

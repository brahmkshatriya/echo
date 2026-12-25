package dev.brahmkshatriya.echo.app.platform

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

internal const val STANDARD_GRAVITY = 9.80665

/** All adapters supply proper acceleration in g, with +z out of the screen, and seconds. */
internal class DeviceMotionFilter {
    private var timestamp = Double.NaN
    private var rotation = -1
    private var gx = 0f
    private var gy = 0f
    private var gz = 0f
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f
    private var neutralRoll = 0f
    private var neutralPitch = 0f
    private var stableTilt = Offset.Zero
    private var value = DeviceMotion()

    fun reset() {
        timestamp = Double.NaN
    }

    /** Null means no meaningful change, so quiet hands do not publish new snapshot state. */
    fun update(
        rawX: Float,
        rawY: Float,
        rawZ: Float,
        seconds: Double,
        screenRotation: Int
    ): DeviceMotion? {
        if (!rawX.isFinite() || !rawY.isFinite() || !rawZ.isFinite() || !seconds.isFinite()) return null
        val reset = timestamp.isNaN() || rotation != screenRotation || seconds <= timestamp ||
                seconds - timestamp > 0.5
        val dt = if (reset) 0f else (seconds - timestamp).toFloat().coerceAtMost(0.1f)
        val blend = if (reset) 1f else 1f - exp(-dt / 0.045f)
        timestamp = seconds
        rotation = screenRotation
        gx += (rawX - gx) * blend
        gy += (rawY - gy) * blend
        gz += (rawZ - gz) * blend
        // A slower gravity estimate separates shaking from the responsive tilt signal.
        val gravityBlend = if (reset) 1f else 1f - exp(-dt / 0.35f)
        gravityX += (rawX - gravityX) * gravityBlend
        gravityY += (rawY - gravityY) * gravityBlend
        gravityZ += (rawZ - gravityZ) * gravityBlend
        val linearX = rawX - gravityX
        val linearY = rawY - gravityY
        val linearZ = rawZ - gravityZ
        val x = screenX(gx, gy, screenRotation)
        val y = screenY(gx, gy, screenRotation)
        val roll = atan2(x, sqrt(y * y + gz * gz))
        val pitch = atan2(y, gz)
        if (reset) {
            neutralRoll = roll
            neutralPitch = pitch
            stableTilt = Offset.Zero
        }
        fun relativeAngle(angle: Float, neutral: Float): Float {
            val difference = angle - neutral
            return (atan2(sin(difference), cos(difference)) / (PI.toFloat() / 10f)).coerceIn(
                -1f,
                1f
            )
        }

        val targetTilt =
            Offset(relativeAngle(roll, neutralRoll), relativeAngle(pitch, neutralPitch))
        val tiltDelta = targetTilt - stableTilt
        val tiltDistance = tiltDelta.getDistance()
        // Hold within ~0.9 degrees of the displayed pose, including away from neutral.
        // Subtract continuously so crossing the threshold never causes a jump.
        if (tiltDistance > 0.05f) {
            val movement = tiltDelta * ((tiltDistance - 0.05f) / tiltDistance)
            val deliberate = ((tiltDistance - 0.05f) / 0.18f).coerceIn(0f, 1f)
            val responseTime = 0.065f - deliberate * 0.04f
            stableTilt += movement * (1f - exp(-dt / responseTime))
        }
        val strength = sqrt(linearX * linearX + linearY * linearY + linearZ * linearZ)
        val stirGain = ((strength - 0.035f) / 0.065f).coerceIn(0f, 1f)
        val next = DeviceMotion(
            tilt = stableTilt,
            acceleration = if (stirGain == 0f) Offset.Zero else Offset(
                (-screenX(linearX, linearY, screenRotation)).coerceIn(-1.5f, 1.5f),
                screenY(linearX, linearY, screenRotation).coerceIn(-1.5f, 1.5f),
            ) * stirGain,
            shake = ((strength - 0.16f) / 0.72f).coerceIn(0f, 1f),
            depthAcceleration = (-linearZ).coerceIn(-1.5f, 1.5f) * stirGain,
        )
        if (!reset && (next.tilt - value.tilt).getDistanceSquared() <= 0.000004f &&
            (next.acceleration - value.acceleration).getDistanceSquared() <= 0.000004f &&
            abs(next.shake - value.shake) <= 0.002f &&
            abs(next.depthAcceleration - value.depthAcceleration) <= 0.002f
        ) return null
        value = next
        return next
    }

    private fun screenX(x: Float, y: Float, rotation: Int) = when (rotation) {
        90 -> -y
        180 -> -x
        270 -> y
        else -> x
    }

    private fun screenY(x: Float, y: Float, rotation: Int) = when (rotation) {
        90 -> x
        180 -> -y
        270 -> -x
        else -> y
    }
}

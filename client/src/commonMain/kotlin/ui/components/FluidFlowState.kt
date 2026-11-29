package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.ui.geometry.Offset
import dev.brahmkshatriya.echo.app.platform.DeviceMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

// Keep the simulation boundary a full cell outside each visible edge.
internal const val FluidGridSize = 7
internal const val FluidGridPadding = 1
internal const val FluidGridVisibleIntervals = FluidGridSize - 1 - FluidGridPadding * 2
private const val FluidNodes = FluidGridSize * FluidGridSize

/** Local material pushes with inertia, neighboring diffusion, and gradual dissipation. */
private class DirectionalFluidField {
    val displacement = FloatArray(FluidNodes * 2)
    private val velocity = FloatArray(FluidNodes * 2)
    private val smoothed = FloatArray(FluidNodes * 2)

    private fun point(node: Int) = Offset(
        (node % FluidGridSize - FluidGridPadding).toFloat() / FluidGridVisibleIntervals,
        (node / FluidGridSize - FluidGridPadding).toFloat() / FluidGridVisibleIntervals,
    )

    private fun weight(point: Offset, origin: Offset) =
        exp(-(point - origin).getDistanceSquared() * 14f)

    fun kick(origin: Offset, direction: Offset, strength: Float, depth: Float = 0f) {
        for (node in 0 until FluidNodes) {
            val point = point(node)
            val weight = weight(point, origin)
            velocity[node * 2] += direction.x * strength * weight + (point.x - 0.5f) * depth
            velocity[node * 2 + 1] += direction.y * strength * weight + (point.y - 0.5f) * depth
        }
    }

    fun step(force: Offset, origin: Offset, depth: Float, dt: Float) {
        val drag = exp(-dt / 0.32f)
        val dissipation = exp(-dt / 2.2f)
        val diffusion = dt * 0.8f
        for (node in 0 until FluidNodes) {
            val point = point(node)
            val weight = weight(point, origin)
            val push = force * weight + (point - Offset(0.5f, 0.5f)) * (depth * 0.9f)
            val x = node * 2
            velocity[x] = (velocity[x] + push.x * dt * 12f) * drag
            velocity[x + 1] = (velocity[x + 1] + push.y * dt * 12f) * drag
            displacement[x] += velocity[x] * dt
            displacement[x + 1] += velocity[x + 1] * dt
            val length =
                sqrt(displacement[x] * displacement[x] + displacement[x + 1] * displacement[x + 1])
            // Discard outward momentum at the boundary so a reversal can respond immediately.
            if (length > 0.55f) {
                displacement[x] *= 0.55f / length
                displacement[x + 1] *= 0.55f / length
                val outward =
                    (velocity[x] * displacement[x] + velocity[x + 1] * displacement[x + 1]) / (0.55f * 0.55f)
                if (outward > 0f) {
                    velocity[x] -= displacement[x] * outward
                    velocity[x + 1] -= displacement[x + 1] * outward
                }
            }
        }
        for (row in 0 until FluidGridSize) for (column in 0 until FluidGridSize) for (axis in 0..1) {
            val index = (row * FluidGridSize + column) * 2 + axis
            val value = displacement[index]
            val neighbors =
                displacement[(row * FluidGridSize + (column - 1).coerceAtLeast(0)) * 2 + axis] +
                        displacement[(row * FluidGridSize + (column + 1).coerceAtMost(FluidGridSize - 1)) * 2 + axis] +
                        displacement[((row - 1).coerceAtLeast(0) * FluidGridSize + column) * 2 + axis] +
                        displacement[((row + 1).coerceAtMost(FluidGridSize - 1) * FluidGridSize + column) * 2 + axis]
            smoothed[index] = (value + (neighbors - 4f * value) * diffusion) * dissipation
        }
        smoothed.copyInto(displacement)
    }
}

/** Directional shaking and independently randomized bass pushes feed the same dissipating flow. */
internal class FluidFlowState(bassSeed: Int = Random.nextInt()) {
    var tilt = Offset.Zero
        private set
    var cameraOffset = Offset.Zero
        private set
    var bassEnergy = 0f
        private set
    val deformation = FloatArray(FluidNodes * 2)

    private val shakeField = DirectionalFluidField()
    private val bassField = DirectionalFluidField()
    private val random = Random(bassSeed)
    private var inertialVelocity = Offset.Zero
    private var bassEnvelope = 0f
    private var bassPulse = 0f
    private var previousBass = 0f
    private var sinceBassHit = 1f
    private var bassOrigin = Offset(0.5f, 0.5f)
    private var bassDirection = Offset.Zero
    private var previousForce = Offset.Zero
    private var previousDepth = 0f

    fun update(motion: DeviceMotion, deltaSeconds: Float, beatLevel: Float) {
        val dt = deltaSeconds.coerceIn(0f, 0.1f)
        tilt = motion.tilt
        inertialVelocity = (inertialVelocity + motion.acceleration * (dt * 2f)) * exp(-dt / 0.6f)
        val camera = (cameraOffset + inertialVelocity * dt) * exp(-dt / 3f)
        cameraOffset = Offset(camera.x.coerceIn(-1f, 1f), camera.y.coerceIn(-1f, 1f))
        val force = motion.acceleration
        val magnitude = force.getDistance()
        val origin = if (magnitude > 0.001f) Offset(0.5f, 0.5f) - force * (0.28f / magnitude)
        else Offset(0.5f, 0.5f)
        // React to a new push immediately, while retaining inertia between sensor samples.
        // Releasing a push does not inject a reverse impulse.
        if (magnitude > 0.001f) {
            val direction = force / magnitude
            val attack = (magnitude - previousForce.x * direction.x - previousForce.y * direction.y)
                .coerceIn(0f, 1.5f)
            shakeField.kick(origin, direction, attack * 8f)
        }
        val depth = motion.depthAcceleration
        val depthAttack = when {
            depth > 0f -> (depth - previousDepth).coerceAtLeast(0f)
            depth < 0f -> (depth - previousDepth).coerceAtMost(0f)
            else -> 0f
        }
        if (depthAttack != 0f) shakeField.kick(origin, Offset.Zero, 0f, depthAttack * 4f)
        previousForce = force
        previousDepth = depth
        shakeField.step(force, origin, motion.depthAcceleration, dt)

        // Most of the Beat signal lives below 1. Give that range room to move the fluid.
        val beat = if (beatLevel.isFinite() && beatLevel > 0f) 1f - exp(-beatLevel / 0.18f) else 0f
        val attack = (beat - previousBass).coerceAtLeast(0f)
        previousBass = beat
        val response = if (beat > bassEnvelope) 0.06f else 0.2f
        val prominence = (beat - bassEnvelope).coerceAtLeast(0f)
        bassEnvelope += (beat - bassEnvelope) * (1f - exp(-dt / response))
        bassPulse = max((attack * 3f).coerceAtMost(1f), bassPulse * exp(-dt / 0.2f))
        bassEnergy = (beat * 0.45f + bassPulse * 0.9f).coerceAtMost(1f)
        sinceBassHit += dt
        if ((attack > 0.025f || prominence > 0.12f) && sinceBassHit >= 0.14f) {
            val angle = random.nextFloat() * (2f * PI.toFloat())
            bassDirection = Offset(cos(angle), sin(angle))
            bassOrigin =
                Offset(0.15f + random.nextFloat() * 0.7f, 0.15f + random.nextFloat() * 0.7f)
            val impulse = (beat * 0.6f + attack * 2f + prominence).coerceAtMost(1.5f)
            bassField.kick(bassOrigin, bassDirection, impulse * 2.4f)
            sinceBassHit = 0f
        }
        bassField.step(bassDirection * (bassEnergy * 0.8f), bassOrigin, 0f, dt)
        for (index in deformation.indices) {
            deformation[index] = shakeField.displacement[index] + bassField.displacement[index]
        }
    }
}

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
internal const val FLUID_GRID_SIZE = 7
internal const val FLUID_GRID_PADDING = 1
internal const val FLUID_GRID_VISIBLE_INTERVALS = FLUID_GRID_SIZE - 1 - FLUID_GRID_PADDING * 2
private const val FLUID_NODES = FLUID_GRID_SIZE * FLUID_GRID_SIZE
private const val TWO_PI = (2.0 * PI).toFloat()

internal fun wrapPhase(value: Float): Float {
    val wrapped = value % TWO_PI
    return if (wrapped < 0f) wrapped + TWO_PI else wrapped
}

private class FluidVortex(initialX: Float, initialY: Float) {
    var x = initialX
    var y = initialY
    var targetX = initialX
    var targetY = initialY
    var spin = 0f
    var spinVelocity = 0f

    fun kick(newX: Float, newY: Float, impulse: Float) {
        targetX = newX
        targetY = newY
        spinVelocity += impulse
    }

    fun step(dt: Float) {
        val follow = (dt * 1.4f).coerceAtMost(1f)
        x += (targetX - x) * follow
        y += (targetY - y) * follow
        spinVelocity *= exp(-dt / 0.65f)
        spin = ((spin + spinVelocity * dt) * exp(-dt / 3.8f)).coerceIn(-1.1f, 1.1f)
    }
}

/** Local material pushes with inertia, neighboring diffusion, and gradual dissipation. */
private class DirectionalFluidField {
    val displacement = FloatArray(FLUID_NODES * 2)
    private val velocity = FloatArray(FLUID_NODES * 2)
    private val smoothed = FloatArray(FLUID_NODES * 2)

    private fun point(node: Int) = Offset(
        (node % FLUID_GRID_SIZE - FLUID_GRID_PADDING).toFloat() / FLUID_GRID_VISIBLE_INTERVALS,
        (node / FLUID_GRID_SIZE - FLUID_GRID_PADDING).toFloat() / FLUID_GRID_VISIBLE_INTERVALS,
    )

    private fun weight(point: Offset, origin: Offset) =
        exp(-(point - origin).getDistanceSquared() * 14f)

    fun kick(origin: Offset, direction: Offset, strength: Float, depth: Float = 0f) {
        for (node in 0 until FLUID_NODES) {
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
        for (node in 0 until FLUID_NODES) {
            val point = point(node)
            val weight = weight(point, origin)
            val push = force * weight + (point - Offset(0.5f, 0.5f)) * (depth * 0.9f)
            val x = node * 2
            velocity[x] = (velocity[x] + push.x * dt * 12f) * drag
            velocity[x + 1] = (velocity[x + 1] + push.y * dt * 12f) * drag
            displacement[x] += velocity[x] * dt
            displacement[x + 1] += velocity[x + 1] * dt
            clampBoundary(x)
        }
        diffuseAndDissipate(diffusion, dissipation)
    }

    private fun clampBoundary(x: Int) {
        val length =
            sqrt(displacement[x] * displacement[x] + displacement[x + 1] * displacement[x + 1])
        if (length <= 0.55f) return
        // Discard outward momentum at the boundary so a reversal can respond immediately.
        displacement[x] *= 0.55f / length
        displacement[x + 1] *= 0.55f / length
        val outward =
            (velocity[x] * displacement[x] + velocity[x + 1] * displacement[x + 1]) / (0.55f * 0.55f)
        if (outward > 0f) {
            velocity[x] -= displacement[x] * outward
            velocity[x + 1] -= displacement[x + 1] * outward
        }
    }

    private fun diffuseAndDissipate(diffusion: Float, dissipation: Float) {
        for (row in 0 until FLUID_GRID_SIZE) for (column in 0 until FLUID_GRID_SIZE) for (axis in 0..1) {
            val index = (row * FLUID_GRID_SIZE + column) * 2 + axis
            val value = displacement[index]
            val neighbors =
                displacement[(row * FLUID_GRID_SIZE + (column - 1).coerceAtLeast(0)) * 2 + axis] +
                    displacement[(row * FLUID_GRID_SIZE + (column + 1).coerceAtMost(FLUID_GRID_SIZE - 1)) * 2 + axis] +
                    displacement[((row - 1).coerceAtLeast(0) * FLUID_GRID_SIZE + column) * 2 + axis] +
                    displacement[((row + 1).coerceAtMost(FLUID_GRID_SIZE - 1) * FLUID_GRID_SIZE + column) * 2 + axis]
            smoothed[index] = (value + (neighbors - 4f * value) * diffusion) * dissipation
        }
        smoothed.copyInto(displacement)
    }
}

/**
 * Combines directional motion inertia with non-snapping internal wave phase evolution
 * and gentle curl vortices so beats and shakes reshape the fluid instead of wobbling the viewport.
 */
internal class FluidFlowState(
    initialElapsedSeconds: Float = 0f,
    bassSeed: Int = Random.nextInt(),
) {
    var tilt = Offset.Zero
        private set
    var cameraOffset = Offset.Zero
        private set
    var bassEnergy = 0f
        private set
    var foldGain = 0f
        private set
    val deformation = FloatArray(FLUID_NODES * 2)

    var phaseAX = wrapPhase(0.4f + initialElapsedSeconds * 0.22f)
        private set
    var phaseAY = wrapPhase(1.7f + initialElapsedSeconds * 0.17f)
        private set
    var phaseBX = wrapPhase(2.9f + initialElapsedSeconds * 0.19f)
        private set
    var phaseBY = wrapPhase(0.8f + initialElapsedSeconds * 0.14f)
        private set
    var phaseCX = wrapPhase(1.1f + initialElapsedSeconds * 0.20f)
        private set
    var phaseCY = wrapPhase(2.3f + initialElapsedSeconds * 0.16f)
        private set
    var morphAngle = wrapPhase(0.3f + initialElapsedSeconds * 0.08f)
        private set
    var cameraAngle = wrapPhase(initialElapsedSeconds * 0.05f)
        private set

    val vortex0X get() = vortex0.x
    val vortex0Y get() = vortex0.y
    val vortex0Spin get() = vortex0.spin
    val vortex1X get() = vortex1.x
    val vortex1Y get() = vortex1.y
    val vortex1Spin get() = vortex1.spin

    private val shakeField = DirectionalFluidField()
    private val bassField = DirectionalFluidField()
    private val random = Random(bassSeed)
    private val vortex0 = FluidVortex(0.32f, 0.42f)
    private val vortex1 = FluidVortex(0.68f, 0.62f)
    private var nextVortex = 0

    private val phaseVel = FloatArray(7)
    private var cameraAngleVel = 0f
    private val cameraSpinSign = if (random.nextBoolean()) 1f else -1f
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
        updateMotionFields(motion, dt)
        updateBeatState(beatLevel, dt)
        advanceShapeEvolution(dt)
        for (index in deformation.indices) {
            deformation[index] = shakeField.displacement[index] + bassField.displacement[index]
        }
    }

    private fun updateMotionFields(motion: DeviceMotion, dt: Float) {
        tilt = motion.tilt
        inertialVelocity = (inertialVelocity + motion.acceleration * (dt * 2f)) * exp(-dt / 0.6f)
        val camera = (cameraOffset + inertialVelocity * dt) * exp(-dt / 3f)
        cameraOffset = Offset(camera.x.coerceIn(-1f, 1f), camera.y.coerceIn(-1f, 1f))
        val force = motion.acceleration
        val magnitude = force.getDistance()
        val origin = if (magnitude > 0.001f) {
            Offset(0.5f, 0.5f) - force * (0.28f / magnitude)
        } else {
            Offset(0.5f, 0.5f)
        }
        // React to a new push immediately while retaining inertia between sensor samples.
        if (magnitude > 0.001f) {
            val direction = force / magnitude
            val attack = (magnitude - previousForce.x * direction.x - previousForce.y * direction.y)
                .coerceIn(0f, 1.5f)
            shakeField.kick(origin, direction, attack * 8f)
            if (attack > 0.04f) {
                phaseVel[0] += direction.x * attack * 1.1f
                phaseVel[2] += direction.y * attack * 1.1f
                phaseVel[6] += (direction.x - direction.y) * attack * 0.45f
            }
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
    }

    private fun updateBeatState(beatLevel: Float, dt: Float) {
        // Most of the Beat signal lives below 1. Give that range room to move the fluid.
        val beat = if (beatLevel.isFinite() && beatLevel > 0f) 1f - exp(-beatLevel / 0.18f) else 0f
        val attack = (beat - previousBass).coerceAtLeast(0f)
        previousBass = beat
        val response = if (beat > bassEnvelope) 0.06f else 0.2f
        val prominence = (beat - bassEnvelope).coerceAtLeast(0f)
        bassEnvelope += (beat - bassEnvelope) * (1f - exp(-dt / response))
        bassPulse = max((attack * 3f).coerceAtMost(1f), bassPulse * exp(-dt / 0.22f))
        if (bassPulse < 0.001f) bassPulse = 0f
        val targetEnergy = (beat * 0.45f + bassPulse * 0.85f).coerceAtMost(1f)
        val energyTau = if (targetEnergy > bassEnergy) 0.04f else 0.22f
        bassEnergy += (targetEnergy - bassEnergy) * (1f - exp(-dt / energyTau))
        if (bassEnergy < 0.001f && targetEnergy == 0f) bassEnergy = 0f
        sinceBassHit += dt
        if ((attack > 0.025f || prominence > 0.12f) && sinceBassHit >= 0.16f) {
            val angle = random.nextFloat() * TWO_PI
            bassDirection = Offset(cos(angle), sin(angle))
            bassOrigin =
                Offset(0.15f + random.nextFloat() * 0.7f, 0.15f + random.nextFloat() * 0.7f)
            val impulse = (beat * 0.6f + attack * 2f + prominence).coerceAtMost(1.35f)
            bassField.kick(bassOrigin, bassDirection, impulse * 1.6f)
            injectShapeBeat(impulse)
            sinceBassHit = 0f
        }
        bassField.step(bassDirection * (bassEnergy * 0.55f), bassOrigin, 0f, dt)
    }

    private fun injectShapeBeat(impulse: Float) {
        val strength = 0.68f * impulse
        // Nudge each independent wave phase mostly forward so shapes continuously evolve.
        for (i in 0 until 6) {
            val sign = if (random.nextFloat() < 0.72f) 1f else -0.55f
            phaseVel[i] += sign * (0.28f + random.nextFloat() * 0.68f) * strength
        }
        phaseVel[6] += (random.nextFloat() - 0.5f) * 0.95f * strength
        cameraAngleVel = (cameraAngleVel + 0.32f * impulse).coerceAtMost(0.85f)
        foldGain = (foldGain + 0.34f * strength).coerceAtMost(1f)

        val vortex = if (nextVortex == 0) vortex0 else vortex1
        nextVortex = 1 - nextVortex
        val spinSign = if (random.nextBoolean()) 1f else -1f
        vortex.kick(
            newX = 0.18f + random.nextFloat() * 0.64f,
            newY = 0.18f + random.nextFloat() * 0.64f,
            impulse = spinSign * (0.48f + random.nextFloat() * 0.62f) * strength,
        )
    }

    private fun advanceShapeEvolution(dt: Float) {
        val drag = exp(-dt / 0.58f)
        for (i in phaseVel.indices) {
            phaseVel[i] *= drag
        }
        phaseAX = wrapPhase(phaseAX + (0.22f + phaseVel[0]) * dt)
        phaseAY = wrapPhase(phaseAY + (0.17f + phaseVel[1]) * dt)
        phaseBX = wrapPhase(phaseBX + (0.19f + phaseVel[2]) * dt)
        phaseBY = wrapPhase(phaseBY + (0.14f + phaseVel[3]) * dt)
        phaseCX = wrapPhase(phaseCX + (0.20f + phaseVel[4]) * dt)
        phaseCY = wrapPhase(phaseCY + (0.16f + phaseVel[5]) * dt)
        morphAngle = wrapPhase(morphAngle + (0.07f + phaseVel[6]) * dt)
        // Smoothly accelerate camera rotation when beats are present and coast down via inertia.
        val targetBeatSpin = bassEnergy * 0.42f
        val spinBlend = 1f - exp(-dt / if (targetBeatSpin > cameraAngleVel) 0.14f else 0.75f)
        cameraAngleVel += (targetBeatSpin - cameraAngleVel) * spinBlend
        cameraAngle = wrapPhase(cameraAngle + cameraSpinSign * (0.05f + cameraAngleVel) * dt)
        foldGain *= exp(-dt / 0.95f)
        vortex0.step(dt)
        vortex1.step(dt)
    }
}

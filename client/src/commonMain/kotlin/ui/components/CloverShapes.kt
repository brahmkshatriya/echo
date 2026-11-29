package dev.brahmkshatriya.echo.app.ui.components

import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A six-leaf counterpart to MaterialShapes.Clover4Leaf. */
private fun createClover6Sided(
    notchRadius: Float,
    cornerRadius: Float = 0.40f,
    lobeCornerAngle: Float = 15f,
): RoundedPolygon {
    val center = 0.5f
    val vertices = FloatArray(6 * 3 * 2)
    val roundings = ArrayList<CornerRounding>(6 * 3)
    val lobeRounding = CornerRounding(cornerRadius)

    fun addPoint(index: Int, angleDegrees: Float, radius: Float, rounding: CornerRounding) {
        val angle = angleDegrees / 180f * PI.toFloat()
        vertices[index * 2] = center + cos(angle) * radius
        vertices[index * 2 + 1] = center + sin(angle) * radius
        roundings.add(rounding)
    }

    repeat(6) { leaf ->
        val angle = -90f + leaf * 60f
        // Each leaf has a concave notch and two mirrored, rounded outer corners.
        addPoint(leaf * 3, angle, notchRadius, CornerRounding.Unrounded)
        addPoint(leaf * 3 + 1, angle + lobeCornerAngle, 0.66f, lobeRounding)
        addPoint(leaf * 3 + 2, angle + 60f - lobeCornerAngle, 0.66f, lobeRounding)
    }

    return RoundedPolygon(
        vertices = vertices,
        perVertexRounding = roundings,
        centerX = center,
        centerY = center,
    ).normalized()
}


// Broad, rounded lobes meet at short straight joins; reducing rounding makes a star instead.
private val playbackClover by lazy {
    createClover6Sided(notchRadius = 0.4875f, lobeCornerAngle = 20f)
}
private val playbackTrackClover by lazy {
    createClover6Sided(notchRadius = 0.55f, lobeCornerAngle = 16f)
}
private const val PlaybackSquareRounding = 0.25f
private val playbackSquare by lazy { createPlaybackSquare(PlaybackSquareRounding) }

private fun createPlaybackSquare(rounding: Float) =
    RoundedPolygon.rectangle(width = 1f, height = 1f, rounding = CornerRounding(rounding))
        .normalized()

internal fun playbackClover6Sided(): RoundedPolygon = playbackClover

internal fun playbackTrackClover6Sided(): RoundedPolygon = playbackTrackClover

internal fun playbackPauseSquare(roundingReduction: Float = 0f): RoundedPolygon =
    if (roundingReduction <= 0f) playbackSquare
    else createPlaybackSquare((PlaybackSquareRounding - roundingReduction).coerceAtLeast(0f))

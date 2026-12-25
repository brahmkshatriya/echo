package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.ripple
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.Cubic
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import kotlin.math.PI
import kotlin.math.atan2

/**
 * Keep the press ripple's indication independent of the changing polygon Shape. The parent icon
 * button clips it to the currently animated polygon outline.
 */
@Composable
fun PolygonIconRipple(
    interactionSource: MutableInteractionSource,
    content: @Composable () -> Unit,
) {
    val rippleColor = LocalContentColor.current
    Box(
        modifier =
            Modifier.fillMaxSize()
                .indication(
                    interactionSource = interactionSource,
                    indication = ripple(color = rippleColor),
                ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** Shift correspondence along the contour, preserving the exact endpoint geometry. */
internal class ContourMappedMorph(
    start: RoundedPolygon,
    end: RoundedPolygon,
    startOffsetDegrees: Float = 0f,
    endOffsetDegrees: Float = 0f,
) {
    private val morph = Morph(start, end)
    private val pairs = if (startOffsetDegrees == 0f && endOffsetDegrees == 0f) null else {
        val source = AngularContour(start)
        val target = AngularContour(end)
        val a = startOffsetDegrees / 360f
        val b = endOffsetDegrees / 360f
        val cuts = (listOf(0f, 1f) + source.boundaries(a) + target.boundaries(b))
            .sorted().fold(mutableListOf<Float>()) { result, value ->
                if (result.isEmpty() || value - result.last() > 0.000001f) result.add(value)
                result
            }
        cuts.zipWithNext { from, to ->
            source.section(from, to, a) to target.section(from, to, b)
        }.also { pairs ->
            // Snap split anchors together to avoid tiny gaps from independent ray intersections.
            for (index in pairs.indices) {
                val previous = pairs[(index + pairs.size - 1) % pairs.size]
                pairs[index].first[0] = previous.first[6]
                pairs[index].first[1] = previous.first[7]
                pairs[index].second[0] = previous.second[6]
                pairs[index].second[1] = previous.second[7]
            }
        }
    }

    fun pathAt(progress: Float): Path {
        val pairs = pairs ?: return morph.toPath(progress)
        return Path().apply {
            for ([index, pair] in pairs.withIndex()) {
                val [a, b] = pair
                fun point(i: Int) = a[i] + (b[i] - a[i]) * progress
                if (index == 0) moveTo(point(0), point(1))
                cubicTo(point(2), point(3), point(4), point(5), point(6), point(7))
            }
            close()
        }
    }
}

/** Split the original cubics at matching rays; only their ordering/parameterization changes. */
private class AngularContour(private val polygon: RoundedPolygon) {
    private data class Section(val cubic: Cubic, val start: Float, val end: Float)

    private fun angle(x: Float, y: Float): Float =
        wrap(atan2(x - polygon.centerX, polygon.centerY - y) / (2f * PI.toFloat()))

    private val sections = polygon.cubics.mapNotNull { cubic ->
        val start = angle(cubic.anchor0X, cubic.anchor0Y)
        val rawEnd = angle(cubic.anchor1X, cubic.anchor1Y)
        val end = if (rawEnd < start) rawEnd + 1f else rawEnd
        if (end - start < 0.0000001f) null else Section(cubic, start, end)
    }

    fun boundaries(offset: Float): List<Float> = sections.map { wrap(it.start - offset) }

    fun section(from: Float, to: Float, offset: Float): FloatArray {
        val middle = wrap((from + to) / 2f + offset)
        val section = sections.first {
            val unwrapped = if (middle < it.start) middle + 1f else middle
            unwrapped >= it.start && unwrapped <= it.end
        }
        val unwrappedMiddle = if (middle < section.start) middle + 1f else middle
        val half = (to - from) / 2f
        fun parameter(target: Float): Float {
            if (target <= section.start + 0.0000001f) return 0f
            if (target >= section.end - 0.0000001f) return 1f
            var low = 0f
            var high = 1f
            repeat(24) {
                val t = (low + high) / 2f
                val u = 1f - t
                val c = section.cubic
                val x =
                    u * u * u * c.anchor0X + 3f * u * u * t * c.control0X + 3f * u * t * t * c.control1X + t * t * t * c.anchor1X
                val y =
                    u * u * u * c.anchor0Y + 3f * u * u * t * c.control0Y + 3f * u * t * t * c.control1Y + t * t * t * c.anchor1Y
                var pointAngle = angle(x, y)
                if (pointAngle < section.start) pointAngle += 1f
                if (pointAngle < target) low = t else high = t
            }
            return (low + high) / 2f
        }

        val start = parameter(unwrappedMiddle - half)
        val end = parameter(unwrappedMiddle + half)
        var cubic = section.cubic
        if (end < 1f) cubic = cubic.split(end).first
        if (start > 0f && end > 0f) cubic = cubic.split((start / end).coerceIn(0f, 1f)).second
        return floatArrayOf(
            cubic.anchor0X, cubic.anchor0Y, cubic.control0X, cubic.control0Y,
            cubic.control1X, cubic.control1Y, cubic.anchor1X, cubic.anchor1Y
        )
    }

    private fun wrap(value: Float) = ((value % 1f) + 1f) % 1f
}

/** A polygon morph that can be used as the clickable surface of an icon button. */
class MorphingPolygonShape private constructor(private val normalizedPath: Path) : Shape {
    internal constructor(morph: ContourMappedMorph, progress: Float) : this(morph.pathAt(progress))

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = normalizedPathOutline(normalizedPath, size)
}

internal fun normalizedPathOutline(normalizedPath: Path, size: Size): Outline {
    val path = Path().apply { addPath(normalizedPath) }
    path.transform(Matrix().apply { scale(size.width, size.height) })
    path.translate(size.center - path.getBounds().center)
    return Outline.Generic(path)
}

private class DeferredMorphingPolygonShape(
    private val morphToPressed: ContourMappedMorph,
    private val morphToChecked: ContourMappedMorph?,
    private val morphToAlternateChecked: ContourMappedMorph?,
    private val progressProvider: () -> Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val progress = progressProvider()
        val normalized = when {
            progress > 2f && morphToAlternateChecked != null ->
                morphToAlternateChecked.pathAt((progress - 2f).coerceIn(0f, 1f))
            progress > 1f && morphToChecked != null ->
                morphToChecked.pathAt((progress - 1f).coerceIn(0f, 1f))
            else -> morphToPressed.pathAt(progress.coerceIn(0f, 1f))
        }
        return normalizedPathOutline(normalized, size)
    }
}

/**
 * Material 3's built-in icon button shapes only interpolate CornerBasedShapes. MaterialShapes
 * polygons need a Morph to animate between their actual outlines.
 *
 * Progress 0 = rest, 1 = pressed, 2 = checked, 3 = alternate checked. Fixed endpoints let
 * checked variants morph into each other without replacing the active outline.
 */
@Composable
fun animatedPolygonIconShape(
    shape: RoundedPolygon,
    pressedShape: RoundedPolygon,
    interactionSource: MutableInteractionSource,
    checked: Boolean = false,
    checkedShape: RoundedPolygon? = null,
    alternateCheckedShape: RoundedPolygon? = null,
    useAlternateCheckedShape: Boolean = false,
    pressedContourOffsetDegrees: Float = 0f,
    checkedContourOffsetDegrees: Float = 0f,
    alternateCheckedContourOffsetDegrees: Float = checkedContourOffsetDegrees,
): Shape {
    val pressed by interactionSource.collectIsPressedAsState()
    val target =
        when {
            pressed -> 1f
            checked && checkedShape != null ->
                if (useAlternateCheckedShape && alternateCheckedShape != null) 3f else 2f

            else -> 0f
        }
    val progressState =
        animateFloatAsState(
            targetValue = target,
            animationSpec = motionScheme.fastSpatialSpec(),
            label = "Material polygon icon button shape",
        )
    val morphToPressed = remember(shape, pressedShape, pressedContourOffsetDegrees) {
        ContourMappedMorph(shape, pressedShape, endOffsetDegrees = pressedContourOffsetDegrees)
    }
    val morphToChecked = remember(
        pressedShape,
        checkedShape,
        pressedContourOffsetDegrees,
        checkedContourOffsetDegrees
    ) {
        checkedShape?.let {
            ContourMappedMorph(
                pressedShape,
                it,
                pressedContourOffsetDegrees,
                checkedContourOffsetDegrees
            )
        }
    }
    val morphToAlternateChecked = remember(
        checkedShape,
        alternateCheckedShape,
        checkedContourOffsetDegrees,
        alternateCheckedContourOffsetDegrees,
    ) {
        if (checkedShape != null && alternateCheckedShape != null)
            ContourMappedMorph(
                checkedShape,
                alternateCheckedShape,
                checkedContourOffsetDegrees,
                alternateCheckedContourOffsetDegrees
            )
        else null
    }
    return remember(morphToPressed, morphToChecked, morphToAlternateChecked, progressState) {
        DeferredMorphingPolygonShape(
            morphToPressed = morphToPressed,
            morphToChecked = morphToChecked,
            morphToAlternateChecked = morphToAlternateChecked,
            progressProvider = { progressState.value },
        )
    }
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathIterator
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import dev.brahmkshatriya.echo.app.platform.platformOutsetProgressButtonPath

internal fun progressButtonGeometryScale(size: Size, density: Density, referenceSize: Dp?): Float =
    referenceSize?.let { size.minDimension / with(density) { it.toPx() } } ?: 1f

internal fun outsetProgressButtonPath(path: Path, distance: Float): Path {
    if (path.isEmpty || distance <= 0f) return Path().apply { addPath(path) }
    // Stroke conversion uses pixel-sized tolerances. Work at 4x so tight clover
    // corners retain the same measured gap as the straight edges.
    val scaled = Path().apply {
        addPath(path)
        transform(Matrix().apply { scale(4f, 4f) })
    }
    val expanded = platformOutsetProgressButtonPath(scaled, distance * 4f).apply {
        transform(Matrix().apply { scale(0.25f, 0.25f) })
    }
    val measure = PathMeasure().apply { setPath(expanded, forceClosed = true) }
    if (measure.length <= 0f) return expanded
    var previous = measure.getPosition(0f)
    var area = 0f
    repeat(128) { index ->
        val point = measure.getPosition(measure.length * (index + 1) / 128f)
        area += previous.x * point.y - point.x * previous.y
        previous = point
    }
    if (area >= 0f) return expanded

    // Path unions may reverse winding. Keep progress and buffering clockwise on every backend.
    val segments = expanded.iterator(PathIterator.ConicEvaluation.AsQuadratics, 0.001f)
        .asSequence().filter {
            it.type == PathSegment.Type.Line || it.type == PathSegment.Type.Quadratic ||
                    it.type == PathSegment.Type.Cubic
        }.toList()
    return Path().apply {
        for ((index, segment) in segments.asReversed().withIndex()) {
            val p = segment.points
            if (index == 0) moveTo(p[p.lastIndex - 1], p[p.lastIndex])
            when (segment.type) {
                PathSegment.Type.Line -> lineTo(p[0], p[1])
                PathSegment.Type.Quadratic -> quadraticTo(p[2], p[3], p[0], p[1])
                PathSegment.Type.Cubic -> cubicTo(p[4], p[5], p[2], p[3], p[0], p[1])
                else -> Unit
            }
        }
        close()
    }
}

internal fun progressButtonFillPath(
    shape: Shape,
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
    stroke: Float,
    gap: Float = stroke,
): Path {
    val diameter = (size.minDimension - (gap + stroke) * 2f).coerceAtLeast(0f)
    return centeredProgressButtonPath(shape, size, layoutDirection, density, diameter)
}

internal fun progressButtonTrackPath(
    fill: Path,
    shape: Shape?,
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
    stroke: Float,
    gap: Float,
): Path = if (shape == null) {
    outsetProgressButtonPath(fill, gap + stroke / 2f)
} else {
    centeredProgressButtonPath(
        shape,
        size,
        layoutDirection,
        density,
        (size.minDimension - stroke).coerceAtLeast(0f)
    )
}

private fun centeredProgressButtonPath(
    shape: Shape,
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
    diameter: Float,
): Path {
    return Path().apply {
        addOutline(shape.createOutline(Size(diameter, diameter), layoutDirection, density))
        translate(Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f))
    }
}

internal class ProgressButtonClipShape(
    private val fillShape: Shape,
    private val strokeWidth: Dp,
    private val gapWidth: Dp,
    private val trackShape: Shape?,
    private val referenceSize: Dp? = null,
    private val ringSize: () -> Float = { 1f },
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val scale =
            progressButtonGeometryScale(size, density, referenceSize) * ringSize().coerceIn(0f, 1f)
        val stroke = with(density) { strokeWidth.toPx() } * scale
        val gap = with(density) { gapWidth.toPx() } * scale
        val fill = progressButtonFillPath(fillShape, size, layoutDirection, density, stroke, gap)
        if (stroke <= 0f) return Outline.Generic(fill)
        // Expand once for the compact button. Expanding its already-expanded track
        // again makes tiny rounded joins that Skia's path union can reject mid-morph.
        if (trackShape == null) {
            return Outline.Generic(outsetProgressButtonPath(fill, gap + stroke))
        }
        val track =
            progressButtonTrackPath(fill, trackShape, size, layoutDirection, density, stroke, gap)
        return Outline.Generic(outsetProgressButtonPath(track, stroke / 2f))
    }
}

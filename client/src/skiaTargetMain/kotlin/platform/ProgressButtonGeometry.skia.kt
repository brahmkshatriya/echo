package dev.brahmkshatriya.echo.app.platform

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.PathIterator
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asSkiaPath
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathUtils
import org.jetbrains.skia.Point
import org.jetbrains.skia.Path as SkiaPath
import kotlin.math.abs
import kotlin.math.hypot

internal actual fun platformOutsetProgressButtonPath(path: Path, distance: Float): Path {
    if (path.isEmpty || distance <= 0f) return Path().apply { addPath(path) }
    val paint = Paint().apply {
        mode = PaintMode.STROKE
        strokeWidth = distance * 2f
        strokeJoin = PaintStrokeJoin.ROUND
    }
    try {
        val stroke = PathUtils.fillPathWithPaint(path.asSkiaPath(), paint)
        try {
            return progressButtonPathWithoutConics(
                Path.combine(PathOperation.Union, path, stroke.asComposePath())
            )
        } finally {
            stroke.close()
        }
    } finally {
        paint.close()
    }
}

/**
 * Rounded stroke joins can produce rational conics. This backend's object iterator
 * mislabels them as quadratics, and AsQuadratics does not convert them yet. Use its
 * buffer iterator and Skia's converter before common outline reversal/extraction.
 */
private fun progressButtonPathWithoutConics(path: Path): Path {
    val iterator = path.iterator(PathIterator.ConicEvaluation.AsConic)
    val p = FloatArray(8)
    return Path().apply {
        fillType = path.fillType
        while (iterator.hasNext()) {
            when (iterator.next(p)) {
                PathSegment.Type.Move -> moveTo(p[0], p[1])
                PathSegment.Type.Line -> lineTo(p[2], p[3])
                PathSegment.Type.Quadratic -> quadraticTo(p[2], p[3], p[4], p[5])
                PathSegment.Type.Cubic -> cubicTo(p[2], p[3], p[4], p[5], p[6], p[7])
                PathSegment.Type.Conic -> {
                    val weight = p[6]
                    val factor = abs((weight - 1f) / (4f * (1f + weight)))
                    var error = factor * hypot(p[0] - 2f * p[2] + p[4], p[1] - 2f * p[3] + p[5])
                    var subdivisions = 0
                    // The caller works at 4x scale: 0.004 here is 0.001 output pixels.
                    while (error > 0.004f && subdivisions < 5) {
                        error *= 0.25f
                        subdivisions++
                    }
                    val points = SkiaPath.convertConicToQuads(
                        Point(p[0], p[1]), Point(p[2], p[3]), Point(p[4], p[5]),
                        weight, subdivisions,
                    )
                    for (index in 1 until points.size - 1 step 2) {
                        val control = points[index]
                        val end = points[index + 1]
                        quadraticTo(control.x, control.y, end.x, end.y)
                    }
                }

                PathSegment.Type.Close -> close()
                PathSegment.Type.Done -> Unit
            }
        }
    }
}

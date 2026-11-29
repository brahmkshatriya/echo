package dev.brahmkshatriya.echo.app.platform

import android.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asAndroidPath

internal actual fun platformOutsetProgressButtonPath(path: Path, distance: Float): Path {
    if (path.isEmpty || distance <= 0f) return Path().apply { addPath(path) }
    val stroke = Path()
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = distance * 2f
        strokeJoin = Paint.Join.ROUND
    }.getFillPath(path.asAndroidPath(), stroke.asAndroidPath())
    return Path.combine(PathOperation.Union, path, stroke)
}

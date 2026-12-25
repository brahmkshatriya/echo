package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt

private class MeasuredWidthRef {
    var widthPx: Int = -1
}

@Composable
fun Modifier.expandingButton(
    interactionSource: MutableInteractionSource,
    increase: Float = 1.1f,
): Modifier {
    val isPressed by interactionSource.collectIsPressedAsState()
    val widthFactor = animateFloatAsState(
        targetValue = if (isPressed) increase else 1f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "PressExpansion",
    )
    val baseWidthRef = remember { MeasuredWidthRef() }
    return layout { measurable, constraints ->
        val factor = widthFactor.value.coerceAtLeast(1f)
        if (factor <= 1.0001f) {
            val placeable = measurable.measure(constraints)
            baseWidthRef.widthPx = placeable.width
            layout(placeable.width, placeable.height) {
                placeable.placeRelative(0, 0)
            }
        } else {
            val recorded = baseWidthRef.widthPx
            if (recorded <= 0) {
                val placeable = measurable.measure(constraints)
                baseWidthRef.widthPx = placeable.width
                layout(placeable.width, placeable.height) {
                    placeable.placeRelative(0, 0)
                }
            } else {
                val naturalWidth = recorded.coerceIn(constraints.minWidth, constraints.maxWidth)
                val expandedWidth = (naturalWidth * factor).roundToInt()
                    .coerceIn(constraints.minWidth, constraints.maxWidth)
                val placeable = measurable.measure(
                    constraints.copy(minWidth = expandedWidth, maxWidth = expandedWidth),
                )
                layout(placeable.width, placeable.height) {
                    placeable.placeRelative(0, 0)
                }
            }
        }
    }
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlin.math.abs
import kotlin.math.roundToInt

val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }

@Stable
class SnackbarFabAnchors {
    val bounds = mutableStateMapOf<Any, Rect>()
}

val LocalSnackbarFabAnchors = staticCompositionLocalOf<SnackbarFabAnchors?> { null }

@Composable
fun Modifier.snackbarFabAnchor(
    key: Any,
    visible: Boolean = true,
): Modifier {
    val anchors = LocalSnackbarFabAnchors.current ?: return this
    DisposableEffect(anchors, key, visible) {
        if (!visible) {
            anchors.bounds.remove(key)
        }
        onDispose {
            anchors.bounds.remove(key)
        }
    }
    if (!visible) return this
    return onGloballyPositioned { coords ->
        if (!coords.isAttached) {
            anchors.bounds.remove(key)
        } else {
            val rect = coords.boundsInRoot()
            if (rect.isEmpty) {
                anchors.bounds.remove(key)
            } else {
                anchors.bounds[key] = rect
            }
        }
    }
}

internal fun resolveSnackbarBottomAvoidingFabs(
    baseBottom: Int,
    snackbarLeft: Float,
    snackbarRight: Float,
    snackbarHeight: Int,
    viewportWidth: Int,
    viewportHeight: Int,
    hostRootPosition: Offset,
    fabBoundsInRoot: Collection<Rect>,
    gapPx: Int,
): Int {
    if (fabBoundsInRoot.isEmpty() || snackbarHeight <= 0 || viewportWidth <= 0 || viewportHeight <= 0) {
        return baseBottom
    }
    val localFabs = fabBoundsInRoot.mapNotNull { rootRect ->
        val translated = rootRect.translate(-hostRootPosition)
        val intersectsViewport =
            translated.right > 0f &&
                translated.left < viewportWidth.toFloat() &&
                translated.bottom > 0f &&
                translated.top < viewportHeight.toFloat()
        translated.takeIf { intersectsViewport && !it.isEmpty }
    }
    if (localFabs.isEmpty()) return baseBottom

    var bottom = baseBottom
    repeat(localFabs.size) {
        var changed = false
        val snackTop = (bottom - snackbarHeight).toFloat()
        val snackBottom = bottom.toFloat()
        for ([left, top, right, bottomEdge] in localFabs) {
            val overlapsHorizontally =
                snackbarLeft < right + gapPx && snackbarRight + gapPx > left
            if (!overlapsHorizontally) continue
            val overlapsVertically =
                snackTop < bottomEdge + gapPx && snackBottom + gapPx > top
            if (!overlapsVertically) continue
            val candidateBottom = top.roundToInt() - gapPx
            if (candidateBottom < bottom) {
                bottom = candidateBottom
                changed = true
            }
        }
        if (!changed) return bottom
    }
    return bottom
}

@Composable
fun SwipeableSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    snackbar: @Composable (SnackbarData) -> Unit = { Snackbar(it) },
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier,
    ) { data ->
        val dismissState = rememberSwipeToDismissBoxState()
        SwipeToDismissBox(
            state = dismissState,
            backgroundContent = {},
            onDismiss = { data.dismiss() },
        ) {
            Box(
                modifier = Modifier.graphicsLayer {
                    val width = size.width
                    val dragOffset = runCatching { dismissState.requireOffset() }.getOrDefault(0f)
                    alpha = if (width > 0f && !dragOffset.isNaN()) {
                        (1f - abs(dragOffset) / width).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                },
            ) {
                snackbar(data)
            }
        }
    }
}

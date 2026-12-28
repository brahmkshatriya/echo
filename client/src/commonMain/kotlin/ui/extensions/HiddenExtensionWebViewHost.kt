package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ActiveWebViewRequest
import dev.brahmkshatriya.echo.app.platform.HiddenWebViewHostMode
import dev.brahmkshatriya.echo.app.platform.hiddenWebViewHostMode
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.webview.WebView

private val MinHiddenViewportWidth = 360.dp
private val MinHiddenViewportHeight = 480.dp
private val DefaultHiddenViewportWidth = 1280.dp
private val DefaultHiddenViewportHeight = 800.dp
private const val OFFSCREEN_MARGIN_PX = 128

private fun HiddenWebViewHostMode.usesZeroAlpha(): Boolean =
    this != HiddenWebViewHostMode.ClippedZeroInBounds

internal data class HiddenWebViewLayoutSpec(
    val hostWidthPx: Int,
    val hostHeightPx: Int,
    val childWidthPx: Int,
    val childHeightPx: Int,
    val childOffsetX: Int,
    val childOffsetY: Int,
    val useZeroAlpha: Boolean,
)

internal fun computeHiddenWebViewLayout(
    availableWidthPx: Int,
    availableHeightPx: Int,
    minWidthPx: Int,
    minHeightPx: Int,
    defaultWidthPx: Int,
    defaultHeightPx: Int,
    hostMode: HiddenWebViewHostMode,
): HiddenWebViewLayoutSpec {
    val childWidth = if (availableWidthPx > 0) availableWidthPx.coerceAtLeast(minWidthPx) else defaultWidthPx
    val childHeight = if (availableHeightPx > 0) availableHeightPx.coerceAtLeast(minHeightPx) else defaultHeightPx
    return when (hostMode) {
        HiddenWebViewHostMode.ClippedPixelBehindUi -> HiddenWebViewLayoutSpec(
            hostWidthPx = 1,
            hostHeightPx = 1,
            childWidthPx = childWidth,
            childHeightPx = childHeight,
            childOffsetX = 0,
            childOffsetY = 0,
            useZeroAlpha = hostMode.usesZeroAlpha(),
        )

        HiddenWebViewHostMode.ClippedZeroInBounds -> HiddenWebViewLayoutSpec(
            hostWidthPx = 0,
            hostHeightPx = 0,
            childWidthPx = childWidth,
            childHeightPx = childHeight,
            childOffsetX = 0,
            childOffsetY = 0,
            useZeroAlpha = hostMode.usesZeroAlpha(),
        )

        HiddenWebViewHostMode.OffscreenClipped -> HiddenWebViewLayoutSpec(
            hostWidthPx = 0,
            hostHeightPx = 0,
            childWidthPx = childWidth,
            childHeightPx = childHeight,
            childOffsetX = -(childWidth + OFFSCREEN_MARGIN_PX),
            childOffsetY = -(childHeight + OFFSCREEN_MARGIN_PX),
            useZeroAlpha = hostMode.usesZeroAlpha(),
        )
    }
}

/**
 * Mounts non-interactive (`WebViewTask.interactive == false`) extension WebViews behind the main UI
 * using the real platform browser engine with a full viewport while keeping them invisible and
 * unreachable by pointer, keyboard focus, or accessibility traversal.
 */
@Composable
internal fun HiddenExtensionWebViewHost(
    requests: List<ActiveWebViewRequest>,
    preferredBackendId: String?,
    onComplete: (Long, WebViewResult) -> Unit,
    onFail: (Long, Throwable) -> Unit,
    modifier: Modifier = Modifier,
    hostMode: HiddenWebViewHostMode = hiddenWebViewHostMode,
) {
    if (requests.isEmpty()) return
    val contentAlignment = if (hostMode == HiddenWebViewHostMode.ClippedPixelBehindUi) {
        Alignment.Center
    } else {
        Alignment.TopStart
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .clearAndSetSemantics {}
            .focusProperties {
                canFocus = false
                onEnter = { cancelFocusChange() }
            },
        contentAlignment = contentAlignment,
    ) {
        requests.forEach { request ->
            key(request.id) {
                HiddenExtensionWebViewSlot(
                    request = request,
                    preferredBackendId = preferredBackendId,
                    hostMode = hostMode,
                    onComplete = { result -> onComplete(request.id, result) },
                    onFail = { error -> onFail(request.id, error) },
                )
            }
        }
    }
}

@Composable
private fun HiddenExtensionWebViewSlot(
    request: ActiveWebViewRequest,
    preferredBackendId: String?,
    hostMode: HiddenWebViewHostMode,
    onComplete: (WebViewResult) -> Unit,
    onFail: (Throwable) -> Unit,
) {
    val controller = rememberExtensionWebViewController(
        request = request,
        preferredBackendId = preferredBackendId,
        onComplete = onComplete,
        onFail = onFail,
    ) ?: return

    val density = LocalDensity.current
    val minWidthPx = with(density) { MinHiddenViewportWidth.roundToPx() }
    val minHeightPx = with(density) { MinHiddenViewportHeight.roundToPx() }
    val defaultWidthPx = with(density) { DefaultHiddenViewportWidth.roundToPx() }
    val defaultHeightPx = with(density) { DefaultHiddenViewportHeight.roundToPx() }
    val useZeroAlpha = hostMode.usesZeroAlpha()

    val slotModifier = Modifier
        .graphicsLayer {
            clip = true
            if (useZeroAlpha) alpha = 0f
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                }
            }
        }

    Layout(
        content = {
            WebView(
                controller = controller,
                modifier = Modifier.fillMaxSize(),
            )
        },
        modifier = slotModifier,
    ) { measurables, constraints ->
        val availableWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
        val availableHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        val spec = computeHiddenWebViewLayout(
            availableWidthPx = availableWidth,
            availableHeightPx = availableHeight,
            minWidthPx = minWidthPx,
            minHeightPx = minHeightPx,
            defaultWidthPx = defaultWidthPx,
            defaultHeightPx = defaultHeightPx,
            hostMode = hostMode,
        )
        val childConstraints = Constraints.fixed(spec.childWidthPx, spec.childHeightPx)
        val placeables = measurables.map { it.measure(childConstraints) }
        layout(spec.hostWidthPx, spec.hostHeightPx) {
            placeables.forEach { it.place(spec.childOffsetX, spec.childOffsetY) }
        }
    }
}

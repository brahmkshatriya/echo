package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates

/**
 * Coordinates an overlay layer rendered above page content (and above any edge/padding masks)
 * while allowing descendants to position overlays relative to [rootCoords].
 */
@Stable
class ContentOverlayHost {
    var rootCoords: LayoutCoordinates? by mutableStateOf(null)
    private val entries = mutableStateListOf<OverlayEntry>()
    val hasEntries: Boolean
        get() = entries.isNotEmpty()

    @Stable
    class OverlayEntry(
        val key: Any,
        initialContent: @Composable () -> Unit,
    ) {
        var content: @Composable () -> Unit by mutableStateOf(initialContent)
    }

    fun acquire(key: Any, initialContent: @Composable () -> Unit): OverlayEntry =
        entries.firstOrNull { it.key == key }
            ?: OverlayEntry(key, initialContent).also { entries.add(it) }

    fun release(entry: OverlayEntry) {
        entries.remove(entry)
    }

    @Composable
    fun Content() {
        if (entries.isEmpty()) return
        Box(modifier = Modifier.fillMaxSize()) {
            entries.forEach { entry ->
                key(entry.key) {
                    entry.content()
                }
            }
        }
    }
}

val LocalContentOverlayHost = staticCompositionLocalOf<ContentOverlayHost?> { null }

/**
 * Emits [content] into the nearest [LocalContentOverlayHost] when present, or inline otherwise.
 */
@Composable
fun ContentOverlay(
    key: Any,
    content: @Composable () -> Unit,
) {
    val host = LocalContentOverlayHost.current
    if (host == null) {
        content()
        return
    }
    val entry = remember(host, key) { host.acquire(key, content) }
    SideEffect {
        if (entry.content !== content) {
            entry.content = content
        }
    }
    DisposableEffect(host, entry) {
        onDispose { host.release(entry) }
    }
}

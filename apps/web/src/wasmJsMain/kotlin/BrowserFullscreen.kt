@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import dev.brahmkshatriya.echo.app.platform.WindowFullscreenControl

@Composable
internal fun rememberBrowserFullscreenControl(): WindowFullscreenControl? {
    if (!remember { supportsFullscreen() }) return null
    val fullscreen = remember { mutableStateOf(false) }
    DisposableEffect(fullscreen) {
        val stopObserving = observeFullscreen { fullscreen.value = it }
        onDispose { stopObserving() }
    }
    return remember(fullscreen) { WindowFullscreenControl(fullscreen, ::toggleFullscreen) }
}

@JsFun("() => Boolean(document.fullscreenEnabled || document.webkitFullscreenEnabled)")
private external fun supportsFullscreen(): Boolean

@JsFun(
    """(onChange) => {
        const update = () => onChange(Boolean(document.fullscreenElement || document.webkitFullscreenElement));
        document.addEventListener('fullscreenchange', update);
        document.addEventListener('webkitfullscreenchange', update);
        update();
        return () => {
            document.removeEventListener('fullscreenchange', update);
            document.removeEventListener('webkitfullscreenchange', update);
        };
    }"""
)
private external fun observeFullscreen(onChange: (Boolean) -> Unit): () -> Unit

@JsFun(
    """() => {
        const root = document.documentElement;
        const fullscreen = document.fullscreenElement || document.webkitFullscreenElement;
        const receiver = fullscreen ? document : root;
        const action = fullscreen
            ? document.exitFullscreen || document.webkitExitFullscreen
            : root.requestFullscreen || root.webkitRequestFullscreen;
        Promise.resolve(action?.call(receiver)).catch(() => {});
    }"""
)
private external fun toggleFullscreen()

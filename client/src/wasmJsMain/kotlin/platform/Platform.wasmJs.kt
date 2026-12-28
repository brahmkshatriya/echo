@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

private object WasmPlatform : Platform {
    override val name: String = "WebAssembly"
    override val deviceName: String
        get() = browserDeviceName()
}

private fun browserDeviceName(): String = js("navigator.userAgent || 'Browser'")

actual fun getPlatform(): Platform = WasmPlatform

@get:Composable
actual val hasTouchInput: State<Boolean>
    get() {
        val state = remember { mutableStateOf(browserHasTouchInput()) }
        DisposableEffect(state) {
            val stopObserving = observeTouchInputChanges {
                state.value = browserHasTouchInput()
            }
            state.value = browserHasTouchInput()
            onDispose { stopObserving() }
        }
        return state
    }

private fun browserHasTouchInput(): Boolean = js("navigator.maxTouchPoints > 0")

@JsFun(
    """(onChange) => {
        const pointerQuery = window.matchMedia('(any-pointer: coarse)');
        const refresh = () => onChange();
        pointerQuery.addEventListener('change', refresh);
        window.addEventListener('focus', refresh);
        window.addEventListener('pointerdown', refresh);
        return () => {
            pointerQuery.removeEventListener('change', refresh);
            window.removeEventListener('focus', refresh);
            window.removeEventListener('pointerdown', refresh);
        };
    }"""
)
private external fun observeTouchInputChanges(onChange: () -> Unit): () -> Unit

private var webKeepScreenAwakeCount: Int = 0
private var activeWebWakeLockRelease: (() -> Unit)? = null

@Composable
actual fun KeepScreenAwake(enabled: Boolean) {
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        if (webKeepScreenAwakeCount == 0) {
            activeWebWakeLockRelease = acquireScreenWakeLock()
        }
        webKeepScreenAwakeCount++
        onDispose {
            webKeepScreenAwakeCount--
            if (webKeepScreenAwakeCount <= 0) {
                webKeepScreenAwakeCount = 0
                activeWebWakeLockRelease?.invoke()
                activeWebWakeLockRelease = null
            }
        }
    }
}

@Composable
actual fun PreventScreenshots(
    enabled: Boolean,
    onScreenshotAttempt: () -> Unit,
) = Unit

@Composable
internal actual fun Modifier.hidePlayerCursor(hidden: Boolean): Modifier =
    pointerHoverIcon(
        icon = if (hidden) PointerIcon("none") else PointerIcon.Default,
        overrideDescendants = hidden,
    )

internal actual val horizontalResizePointerIcon: PointerIcon = PointerIcon("ew-resize")

/** The Screen Wake Lock API is optional and works only in secure contexts.
 * Re-acquire after the tab becomes visible because browsers release the lock
 * when the document is hidden. Release on disposal, including pending requests. */
@JsFun(
    """() => {
        let active = true;
        let sentinel = null;
        let pending = false;
        const releaseSentinel = () => {
            const current = sentinel;
            sentinel = null;
            if (current) {
                try { current.release(); } catch (_) {}
            }
        };
        const request = async () => {
            if (!active || pending || sentinel || document.visibilityState !== 'visible' || !navigator.wakeLock) return;
            pending = true;
            try {
                const acquired = await navigator.wakeLock.request('screen');
                pending = false;
                if (!active) {
                    try { acquired.release(); } catch (_) {}
                    return;
                }
                releaseSentinel();
                sentinel = acquired;
                acquired.addEventListener('release', () => {
                    if (sentinel === acquired) sentinel = null;
                }, { once: true });
            } catch (_) {
                pending = false;
            }
        };
        const onVisibility = () => {
            if (document.visibilityState === 'visible') request();
        };
        document.addEventListener('visibilitychange', onVisibility);
        request();
        return () => {
            active = false;
            document.removeEventListener('visibilitychange', onVisibility);
            releaseSentinel();
        };
    }"""
)
private external fun acquireScreenWakeLock(): () -> Unit

actual suspend fun Clipboard.setPlainText(text: String) {
    setClipEntry(ClipEntry.withPlainText(text))
}

@JsFun("() => new Date().getHours()")
private external fun jsCurrentLocalHour(): Int

@JsFun("() => new Date().getMinutes()")
private external fun jsCurrentLocalMinute(): Int

actual fun currentLocalHour(): Int = jsCurrentLocalHour().coerceIn(0, 23)

actual fun currentLocalMinute(): Int = jsCurrentLocalMinute().coerceIn(0, 59)

internal actual fun Density.wheelScrollDeltaYPx(scrollDeltaY: Float): Float =
    -scrollDeltaY * 1.dp.toPx()

internal actual val hiddenWebViewHostMode: HiddenWebViewHostMode =
    HiddenWebViewHostMode.OffscreenClipped

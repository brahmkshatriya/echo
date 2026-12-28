@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoKeyStroke
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutAction
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutController
import kotlin.js.ExperimentalWasmJsInterop

@JsFun(
    """() => {
        if (typeof navigator === 'undefined') return false;
        const info = (navigator.platform || navigator.userAgent || '');
        return /(Mac|iPhone|iPad|iPod)/i.test(info);
    }""",
)
internal external fun isAppleWebPlatform(): Boolean

@JsFun(
    """(onPreview, onFallback, onMouseHistory) => {
        if (typeof window === 'undefined') return () => {};
        let consumedBack = false;
        let consumedForward = false;
        let suppressAuxBack = false;
        let suppressAuxForward = false;
        const handleCapture = (event) => {
            if (event.isComposing) return;
            const handled = onPreview(
                event.code || '',
                event.key || '',
                event.type === 'keydown',
                Boolean(event.ctrlKey),
                Boolean(event.metaKey),
                Boolean(event.altKey),
                Boolean(event.shiftKey),
            );
            if (handled) {
                event.preventDefault();
                event.stopPropagation();
            }
        };
        const handleBubble = (event) => {
            if (event.isComposing || event.defaultPrevented) return;
            const handled = onFallback(
                event.code || '',
                event.key || '',
                event.type === 'keydown',
                Boolean(event.ctrlKey),
                Boolean(event.metaKey),
                Boolean(event.altKey),
                Boolean(event.shiftKey),
            );
            if (handled) {
                event.preventDefault();
            }
        };
        const handleMouseDown = (event) => {
            if (event.button === 3) {
                const handled = Boolean(onMouseHistory(true));
                consumedBack = handled;
                suppressAuxBack = handled;
                if (handled) {
                    event.preventDefault();
                    event.stopPropagation();
                }
            } else if (event.button === 4) {
                const handled = Boolean(onMouseHistory(false));
                consumedForward = handled;
                suppressAuxForward = handled;
                if (handled) {
                    event.preventDefault();
                    event.stopPropagation();
                }
            } else {
                suppressAuxBack = false;
                suppressAuxForward = false;
            }
        };
        const handleMouseUp = (event) => {
            if (event.button === 3 && consumedBack) {
                consumedBack = false;
                event.preventDefault();
                event.stopPropagation();
            } else if (event.button === 4 && consumedForward) {
                consumedForward = false;
                event.preventDefault();
                event.stopPropagation();
            }
        };
        const handleAuxClick = (event) => {
            if (event.button === 3 && suppressAuxBack) {
                suppressAuxBack = false;
                event.preventDefault();
                event.stopPropagation();
            } else if (event.button === 4 && suppressAuxForward) {
                suppressAuxForward = false;
                event.preventDefault();
                event.stopPropagation();
            }
        };
        const handleBlur = () => {
            consumedBack = false;
            consumedForward = false;
            suppressAuxBack = false;
            suppressAuxForward = false;
        };
        window.addEventListener('keydown', handleCapture, true);
        window.addEventListener('keyup', handleCapture, true);
        window.addEventListener('keydown', handleBubble, false);
        window.addEventListener('mousedown', handleMouseDown, true);
        window.addEventListener('mouseup', handleMouseUp, true);
        window.addEventListener('auxclick', handleAuxClick, true);
        window.addEventListener('blur', handleBlur);
        return () => {
            window.removeEventListener('keydown', handleCapture, true);
            window.removeEventListener('keyup', handleCapture, true);
            window.removeEventListener('keydown', handleBubble, false);
            window.removeEventListener('mousedown', handleMouseDown, true);
            window.removeEventListener('mouseup', handleMouseUp, true);
            window.removeEventListener('auxclick', handleAuxClick, true);
            window.removeEventListener('blur', handleBlur);
        };
    }""",
)
private external fun installWebShortcutListeners(
    onPreview: (String, String, Boolean, Boolean, Boolean, Boolean, Boolean) -> Boolean,
    onFallback: (String, String, Boolean, Boolean, Boolean, Boolean, Boolean) -> Boolean,
    onMouseHistory: (Boolean) -> Boolean,
): () -> Unit

internal fun observeWebKeyboardShortcuts(controller: EchoShortcutController): () -> Unit =
    installWebShortcutListeners(
        onPreview = { code, key, isDown, ctrl, meta, alt, shift ->
            val stroke = domEventToEchoKeyStroke(code, key, isDown, ctrl, meta, alt, shift)
                ?: return@installWebShortcutListeners false
            controller.handlePreviewKeyStroke(stroke)
        },
        onFallback = { code, key, isDown, ctrl, meta, alt, shift ->
            val stroke = domEventToEchoKeyStroke(code, key, isDown, ctrl, meta, alt, shift)
                ?: return@installWebShortcutListeners false
            controller.handleFallbackKeyStroke(stroke)
        },
        onMouseHistory = { isBack ->
            controller.dispatch(
                if (isBack) EchoShortcutAction.NavigateBack else EchoShortcutAction.NavigateForward,
            )
        },
    )

private fun domEventToEchoKeyStroke(
    code: String,
    key: String,
    isDown: Boolean,
    ctrl: Boolean,
    meta: Boolean,
    alt: Boolean,
    shift: Boolean,
): EchoKeyStroke? {
    val mappedKey = domCodeToComposeKey(code, key) ?: return null
    return EchoKeyStroke(
        key = mappedKey,
        type = if (isDown) KeyEventType.KeyDown else KeyEventType.KeyUp,
        isCtrlPressed = ctrl,
        isMetaPressed = meta,
        isAltPressed = alt,
        isShiftPressed = shift,
    )
}

private fun domCodeToComposeKey(code: String, key: String): Key? = when (code) {
    "Space" -> Key.Spacebar
    "KeyF" -> Key.F
    "KeyI" -> Key.I
    "KeyJ" -> Key.J
    "KeyK" -> Key.K
    "KeyL" -> Key.L
    "KeyM" -> Key.M
    "KeyN" -> Key.N
    "KeyP" -> Key.P
    "KeyQ" -> Key.Q
    "KeyR" -> Key.R
    "KeyS" -> Key.S
    "KeyY" -> Key.Y
    "Digit0" -> Key.Zero
    "Digit1" -> Key.One
    "Digit2" -> Key.Two
    "Digit3" -> Key.Three
    "Digit4" -> Key.Four
    "Digit5" -> Key.Five
    "Digit6" -> Key.Six
    "Digit7" -> Key.Seven
    "Digit8" -> Key.Eight
    "Digit9" -> Key.Nine
    "Numpad0" -> Key.NumPad0
    "Numpad1" -> Key.NumPad1
    "Numpad2" -> Key.NumPad2
    "Numpad3" -> Key.NumPad3
    "Numpad4" -> Key.NumPad4
    "Numpad5" -> Key.NumPad5
    "Numpad6" -> Key.NumPad6
    "Numpad7" -> Key.NumPad7
    "Numpad8" -> Key.NumPad8
    "Numpad9" -> Key.NumPad9
    "ArrowLeft" -> Key.DirectionLeft
    "ArrowRight" -> Key.DirectionRight
    "ArrowUp" -> Key.DirectionUp
    "ArrowDown" -> Key.DirectionDown
    "Home" -> Key.MoveHome
    "Slash" -> Key.Slash
    "Comma" -> Key.Comma
    "F5" -> Key.F5
    "BrowserForward" -> Key.Forward
    "MediaPlayPause" -> Key.MediaPlayPause
    "MediaStop" -> Key.MediaStop
    "MediaTrackNext" -> Key.MediaNext
    "MediaTrackPrevious" -> Key.MediaPrevious
    else -> domKeyToComposeKey(key)
}

private fun domKeyToComposeKey(key: String): Key? = when (key) {
    "MediaPlayPause" -> Key.MediaPlayPause
    "MediaPlay" -> Key.MediaPlay
    "MediaPause" -> Key.MediaPause
    "MediaStop" -> Key.MediaStop
    "MediaTrackNext" -> Key.MediaNext
    "MediaTrackPrevious" -> Key.MediaPrevious
    "BrowserForward" -> Key.Forward
    "/" -> Key.Slash
    "," -> Key.Comma
    else -> null
}

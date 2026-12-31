@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeViewport
import dev.brahmkshatriya.echo.app.extensions.EchoAppRuntime
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.platform.LocalWindowAttentionRequester
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.WindowAttentionRequester
import dev.brahmkshatriya.echo.app.platform.createPlaybackComponent
import dev.brahmkshatriya.echo.app.platform.installFatalCrashHandler
import dev.brahmkshatriya.echo.app.ui.App
import dev.brahmkshatriya.echo.app.ui.AppActivityStatusController
import dev.brahmkshatriya.echo.app.ui.LocalAppActivityStatus
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.shortcuts.EchoShortcutController
import dev.brahmkshatriya.echo.app.ui.shortcuts.LocalEchoShortcutController
import kotlin.js.ExperimentalWasmJsInterop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@JsFun(
    """(onChange, onPageHide) => {
        if (typeof document === 'undefined') return () => {};
        const update = () => onChange(!Boolean(document.hidden));
        const hide = () => onPageHide();
        document.addEventListener('visibilitychange', update);
        if (typeof window !== 'undefined') {
            window.addEventListener('pagehide', hide);
        }
        update();
        return () => {
            document.removeEventListener('visibilitychange', update);
            if (typeof window !== 'undefined') {
                window.removeEventListener('pagehide', hide);
            }
        };
    }""",
)
private external fun observeDocumentLifecycle(
    onChange: (Boolean) -> Unit,
    onPageHide: () -> Unit,
): () -> Unit

@JsFun(
    """() => {
        try {
            if (typeof window !== 'undefined' && typeof window.focus === 'function') {
                window.focus();
            }
        } catch (_) {}
    }""",
)
private external fun requestBrowserWindowFocus()

fun main() {
    installFatalCrashHandler()
    val runtime = EchoAppRuntime.create(
        playback = createPlaybackComponent(),
        dispatcher = Dispatchers.Main.immediate,
        uiDispatcher = Dispatchers.Main.immediate,
    )
    val activityStatus = AppActivityStatusController()
    registerWebLaunchQueueConsumer(
        scope = runtime.playback.session.scope,
        extensions = runtime.extensions,
        playbackBridge = runtime.playbackBridge,
        session = runtime.playback.session,
        activityStatus = activityStatus,
    )
    ComposeViewport {
        val shortcutController = remember {
            EchoShortcutController(
                usesMeta = isAppleWebPlatform(),
                allowFullscreenShortcut = false,
                handlePointerHistoryNavigation = false,
            )
        }
        DisposableEffect(runtime, shortcutController) {
            val flushPosition: () -> Unit = {
                runtime.playback.session.scope.launch {
                    runtime.playbackBridge.flushPlaybackPosition()
                }
            }
            val stopLifecycle = observeDocumentLifecycle(
                onChange = { visible ->
                    runtime.extensions.setAppInForeground(visible)
                    if (!visible) flushPosition()
                },
                onPageHide = flushPosition,
            )
            val stopShortcuts = observeWebKeyboardShortcuts(shortcutController)
            onDispose {
                stopShortcuts()
                stopLifecycle()
                runtime.close()
            }
        }
        val attentionRequester = remember {
            object : WindowAttentionRequester {
                override fun requestAttention(reason: String?) {
                    requestBrowserWindowFocus()
                }
            }
        }
        CompositionLocalProvider(
            LocalPlaybackComponent provides runtime.playback,
            LocalExtensionComponent provides runtime.extensions,
            LocalExtensionPlaybackBridge provides runtime.playbackBridge,
            LocalWindowFullscreenControl provides rememberBrowserFullscreenControl(),
            LocalWindowAttentionRequester provides attentionRequester,
            LocalEchoShortcutController provides shortcutController,
            LocalAppActivityStatus provides activityStatus,
        ) {
            App()
        }
    }
}

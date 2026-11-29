package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.UIKit.UIPointerInteraction
import platform.UIKit.UIPointerInteractionDelegateProtocol
import platform.UIKit.UIPointerRegion
import platform.UIKit.UIPointerStyle
import platform.UIKit.addInteraction
import platform.UIKit.removeInteraction
import platform.darwin.NSObject

private class IosPlatform : Platform {
    override val name: String = buildString {
        append(UIDevice.currentDevice.systemName)
        append(' ')
        append(UIDevice.currentDevice.systemVersion)
    }
}

actual fun getPlatform(): Platform = IosPlatform()

@get:Composable
actual val hasTouchInput: State<Boolean>
    get() = remember { mutableStateOf(true) }

@Composable
actual fun KeepScreenAwake(enabled: Boolean) {
    DisposableEffect(enabled) {
        val application = UIApplication.sharedApplication
        val wasDisabled = application.idleTimerDisabled
        if (enabled) application.idleTimerDisabled = true
        onDispose {
            if (enabled) application.idleTimerDisabled = wasDisabled
        }
    }
}

@Composable
@OptIn(ExperimentalForeignApi::class)
internal actual fun Modifier.hidePlayerCursor(hidden: Boolean): Modifier {
    if (hidden) {
        val view = LocalUIViewController.current.view
        val delegate = remember {
            object : NSObject(), UIPointerInteractionDelegateProtocol {
                override fun pointerInteraction(
                    interaction: UIPointerInteraction,
                    styleForRegion: UIPointerRegion,
                ): UIPointerStyle = UIPointerStyle.hiddenPointerStyle()
            }
        }
        DisposableEffect(view, delegate) {
            val interaction = UIPointerInteraction(delegate)
            view.addInteraction(interaction)
            onDispose { view.removeInteraction(interaction) }
        }
    }
    return this
}

@OptIn(ExperimentalComposeUiApi::class)
actual suspend fun Clipboard.setPlainText(text: String) {
    setClipEntry(ClipEntry.withPlainText(text))
}

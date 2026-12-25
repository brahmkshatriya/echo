package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.uikit.LocalUIViewController
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSDate
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationUserDidTakeScreenshotNotification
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

private var iosKeepScreenAwakeCount: Int = 0
private var iosIdleTimerWasDisabled: Boolean = false

@Composable
actual fun KeepScreenAwake(enabled: Boolean) {
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        val application = UIApplication.sharedApplication
        if (iosKeepScreenAwakeCount == 0) {
            iosIdleTimerWasDisabled = application.idleTimerDisabled
            application.idleTimerDisabled = true
        }
        iosKeepScreenAwakeCount++
        onDispose {
            iosKeepScreenAwakeCount--
            if (iosKeepScreenAwakeCount <= 0) {
                iosKeepScreenAwakeCount = 0
                application.idleTimerDisabled = iosIdleTimerWasDisabled
            }
        }
    }
}

@Composable
actual fun PreventScreenshots(
    enabled: Boolean,
    onScreenshotAttempt: () -> Unit,
) {
    val currentOnAttempt by rememberUpdatedState(onScreenshotAttempt)
    DisposableEffect(enabled) {
        if (!enabled) {
            return@DisposableEffect onDispose {}
        }
        val center = NSNotificationCenter.defaultCenter
        val observer = center.addObserverForName(
            name = UIApplicationUserDidTakeScreenshotNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            currentOnAttempt()
        }
        onDispose {
            center.removeObserver(observer)
        }
    }
}

@Composable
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

internal actual val horizontalResizePointerIcon: PointerIcon = PointerIcon.Default

@OptIn(ExperimentalComposeUiApi::class)
actual suspend fun Clipboard.setPlainText(text: String) {
    setClipEntry(ClipEntry.withPlainText(text))
}

actual fun currentLocalHour(): Int =
    NSCalendar.currentCalendar.component(NSCalendarUnitHour, fromDate = NSDate()).toInt().coerceIn(0, 23)

actual fun currentLocalMinute(): Int =
    NSCalendar.currentCalendar.component(NSCalendarUnitMinute, fromDate = NSDate()).toInt().coerceIn(0, 59)

internal actual fun Density.wheelScrollDeltaYPx(scrollDeltaY: Float): Float =
    -scrollDeltaY * 64.dp.toPx()

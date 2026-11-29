package dev.brahmkshatriya.echo

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.window.ComposeUIViewController
import dev.brahmkshatriya.echo.app.platform.IosApp
import dev.brahmkshatriya.echo.app.platform.LocalWindowFullscreenControl
import dev.brahmkshatriya.echo.app.platform.WindowFullscreenControl
import dev.brahmkshatriya.echo.app.playback.createPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import platform.UIKit.UIViewController

/** Retained by the SwiftUI application, independently of its view controllers. */
class EchoApplication : AutoCloseable {
    val playback = createPlaybackComponent()

    override fun close() = playback.close()
}

fun interface IosFullscreenListener {
    fun fullscreenChanged(isFullscreen: Boolean)
}

@Suppress("unused", "FunctionName")
fun MainViewController(
    application: EchoApplication,
    fullscreenListener: IosFullscreenListener,
): UIViewController {
    val fullscreen = mutableStateOf(false)
    val fullscreenControl = WindowFullscreenControl(fullscreen) {
        fullscreen.value = !fullscreen.value
        fullscreenListener.fullscreenChanged(fullscreen.value)
    }
    return ComposeUIViewController {
        CompositionLocalProvider(
            LocalPlaybackComponent provides application.playback,
            LocalWindowFullscreenControl provides fullscreenControl,
        ) {
            IosApp()
        }
    }
}

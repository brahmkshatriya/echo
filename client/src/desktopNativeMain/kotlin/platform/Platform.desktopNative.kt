package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import sdl3.SDL_CursorVisible
import sdl3.SDL_DateTime
import sdl3.SDL_DisableScreenSaver
import sdl3.SDL_EnableScreenSaver
import sdl3.SDL_GetCurrentTime
import sdl3.SDL_GetTouchDeviceType
import sdl3.SDL_GetTouchDevices
import sdl3.SDL_HideCursor
import sdl3.SDL_ScreenSaverEnabled
import sdl3.SDL_SetClipboardText
import sdl3.SDL_ShowCursor
import sdl3.SDL_TOUCH_DEVICE_DIRECT
import sdl3.SDL_TimeToDateTime
import sdl3.SDL_TimeVar
import sdl3.SDL_free
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform as NativePlatform

class DesktopNativePlatform : Platform {
    @OptIn(ExperimentalNativeApi::class)
    @Suppress("UnnecessaryOptInAnnotation")
    override val name: String = "Kotlin/Native ${NativePlatform.osFamily.name}"
}

actual fun getPlatform(): Platform = DesktopNativePlatform()

@get:Composable
actual val hasTouchInput: State<Boolean>
    get() {
        val isWindowFocused = LocalWindowInfo.current.isWindowFocused
        val state = remember { mutableStateOf(queryHasTouchInput()) }
        LaunchedEffect(isWindowFocused) {
            if (isWindowFocused) state.value = queryHasTouchInput()
        }
        return state
    }

@OptIn(ExperimentalForeignApi::class)
private fun queryHasTouchInput(): Boolean = memScoped {
    val count = alloc<IntVar>()
    val devices = SDL_GetTouchDevices(count.ptr) ?: return@memScoped false
    try {
        (0 until count.value).any { index ->
            SDL_GetTouchDeviceType(devices[index]) == SDL_TOUCH_DEVICE_DIRECT
        }
    } finally {
        SDL_free(devices)
    }
}

private var desktopKeepScreenAwakeCount: Int = 0
private var desktopScreenSaverWasEnabled: Boolean = false

@Composable
@OptIn(ExperimentalForeignApi::class)
actual fun KeepScreenAwake(enabled: Boolean) {
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        if (desktopKeepScreenAwakeCount == 0) {
            desktopScreenSaverWasEnabled = SDL_ScreenSaverEnabled()
            SDL_DisableScreenSaver()
        }
        desktopKeepScreenAwakeCount++
        onDispose {
            desktopKeepScreenAwakeCount--
            if (desktopKeepScreenAwakeCount <= 0) {
                desktopKeepScreenAwakeCount = 0
                if (desktopScreenSaverWasEnabled) SDL_EnableScreenSaver()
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
@OptIn(ExperimentalForeignApi::class)
internal actual fun Modifier.hidePlayerCursor(hidden: Boolean): Modifier {
    if (hidden) {
        DisposableEffect(Unit) {
            val shouldRestore = SDL_CursorVisible() && SDL_HideCursor()
            onDispose { if (shouldRestore) SDL_ShowCursor() }
        }
    }
    return this
}

internal actual val horizontalResizePointerIcon: PointerIcon = PointerIcon("ew-resize")

@OptIn(ExperimentalForeignApi::class)
actual suspend fun Clipboard.setPlainText(text: String) {
    SDL_SetClipboardText(text)
}

@OptIn(ExperimentalForeignApi::class)
actual fun currentLocalHour(): Int = memScoped {
    val ticks = alloc<SDL_TimeVar>()
    if (!SDL_GetCurrentTime(ticks.ptr)) return@memScoped 12
    val dt = alloc<SDL_DateTime>()
    if (!SDL_TimeToDateTime(ticks.value, dt.ptr, true)) return@memScoped 12
    dt.hour.coerceIn(0, 23)
}

@OptIn(ExperimentalForeignApi::class)
actual fun currentLocalMinute(): Int = memScoped {
    val ticks = alloc<SDL_TimeVar>()
    if (!SDL_GetCurrentTime(ticks.ptr)) return@memScoped 0
    val dt = alloc<SDL_DateTime>()
    if (!SDL_TimeToDateTime(ticks.value, dt.ptr, true)) return@memScoped 0
    dt.minute.coerceIn(0, 59)
}

internal actual fun Density.wheelScrollDeltaYPx(scrollDeltaY: Float): Float = -scrollDeltaY

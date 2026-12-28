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
import okio.FileSystem
import okio.Path.Companion.toPath
import sdl3.SDL_CursorVisible
import sdl3.SDL_DateTime
import sdl3.SDL_DisableScreenSaver
import sdl3.SDL_EnableScreenSaver
import sdl3.SDL_FlashOperation
import sdl3.SDL_FlashWindow
import sdl3.SDL_GetCurrentTime
import sdl3.SDL_GetTouchDeviceType
import sdl3.SDL_GetTouchDevices
import sdl3.SDL_GetWindowFlags
import sdl3.SDL_GetWindows
import sdl3.SDL_HideCursor
import sdl3.SDL_ScreenSaverEnabled
import sdl3.SDL_SetClipboardText
import sdl3.SDL_ShowCursor
import sdl3.SDL_TOUCH_DEVICE_DIRECT
import sdl3.SDL_TimeToDateTime
import sdl3.SDL_TimeVar
import sdl3.SDL_WINDOW_HIDDEN
import sdl3.SDL_WINDOW_INPUT_FOCUS
import sdl3.SDL_free
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CpuArchitecture
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform

private val GENERIC_DMI_VALUES = setOf(
    "default string",
    "none",
    "not applicable",
    "not specified",
    "oem",
    "system manufacturer",
    "system product name",
    "to be filled by o.e.m.",
    "unknown",
)

class DesktopNativePlatform : Platform {
    @OptIn(ExperimentalNativeApi::class)
    @Suppress("UnnecessaryOptInAnnotation")
    override val name: String = buildDesktopPlatformName()

    @OptIn(ExperimentalNativeApi::class)
    @Suppress("UnnecessaryOptInAnnotation")
    override val deviceName: String = buildDesktopDeviceName()
}

@OptIn(ExperimentalNativeApi::class)
@Suppress("UnnecessaryOptInAnnotation")
private fun buildDesktopPlatformName(): String {
    val os = when (NativePlatform.osFamily) {
        OsFamily.LINUX -> "Linux"
        OsFamily.MACOSX -> "macOS"
        OsFamily.WINDOWS -> "Windows"
        else -> NativePlatform.osFamily.name
    }
    val arch = when (NativePlatform.cpuArchitecture) {
        CpuArchitecture.X64 -> "x64"
        CpuArchitecture.ARM64 -> "arm64"
        else -> NativePlatform.cpuArchitecture.name.lowercase()
    }
    return "$os ($arch)"
}

@OptIn(ExperimentalNativeApi::class)
@Suppress("UnnecessaryOptInAnnotation")
private fun buildDesktopDeviceName(): String {
    if (NativePlatform.osFamily == OsFamily.LINUX) {
        readLinuxDmiDeviceName()?.let { return it }
    }
    val arch = when (NativePlatform.cpuArchitecture) {
        CpuArchitecture.X64 -> "x64"
        CpuArchitecture.ARM64 -> "arm64"
        else -> NativePlatform.cpuArchitecture.name.lowercase()
    }
    return when (NativePlatform.osFamily) {
        OsFamily.MACOSX -> if (arch == "arm64") "Apple Silicon Mac" else "Mac ($arch)"
        OsFamily.WINDOWS -> "Windows PC ($arch)"
        OsFamily.LINUX -> "Linux PC ($arch)"
        else -> "${NativePlatform.osFamily.name} ($arch)"
    }
}

private fun readLinuxDmiDeviceName(): String? {
    val vendor = readDmiValue("/sys/devices/virtual/dmi/id/sys_vendor")
        ?: readDmiValue("/sys/devices/virtual/dmi/id/board_vendor")
    val product = readDmiValue("/sys/devices/virtual/dmi/id/product_name")
        ?: readDmiValue("/sys/devices/virtual/dmi/id/board_name")
    return when {
        product == null -> vendor
        vendor == null -> product
        product.startsWith(vendor, ignoreCase = true) -> product
        else -> "$vendor $product"
    }
}

private fun readDmiValue(path: String): String? = runCatching {
    FileSystem.SYSTEM.read(path.toPath()) { readUtf8() }
}.getOrNull()
    ?.trim()
    ?.takeIf { it.isNotEmpty() && it.lowercase() !in GENERIC_DMI_VALUES }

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
    if (!SDL_TimeToDateTime(ticks.value, dt.ptr, localTime = true)) return@memScoped 12
    dt.hour.coerceIn(0, 23)
}

@OptIn(ExperimentalForeignApi::class)
actual fun currentLocalMinute(): Int = memScoped {
    val ticks = alloc<SDL_TimeVar>()
    if (!SDL_GetCurrentTime(ticks.ptr)) return@memScoped 0
    val dt = alloc<SDL_DateTime>()
    if (!SDL_TimeToDateTime(ticks.value, dt.ptr, localTime = true)) return@memScoped 0
    dt.minute.coerceIn(0, 59)
}

internal actual fun Density.wheelScrollDeltaYPx(scrollDeltaY: Float): Float = -scrollDeltaY

@OptIn(ExperimentalNativeApi::class)
internal actual val hiddenWebViewHostMode: HiddenWebViewHostMode = when (NativePlatform.osFamily) {
    OsFamily.LINUX -> HiddenWebViewHostMode.ClippedPixelBehindUi
    OsFamily.WINDOWS -> HiddenWebViewHostMode.ClippedZeroInBounds
    else -> HiddenWebViewHostMode.OffscreenClipped
}

@OptIn(ExperimentalForeignApi::class)
fun requestDesktopWindowAttention() {
    flashDesktopWindows(SDL_FlashOperation.SDL_FLASH_UNTIL_FOCUSED)
}

@OptIn(ExperimentalForeignApi::class)
fun clearDesktopWindowAttention() {
    flashDesktopWindows(SDL_FlashOperation.SDL_FLASH_CANCEL)
}

@OptIn(ExperimentalForeignApi::class)
private fun flashDesktopWindows(operation: SDL_FlashOperation) = memScoped {
    val count = alloc<IntVar>()
    val windows = SDL_GetWindows(count.ptr) ?: return@memScoped
    try {
        for (index in 0 until count.value) {
            val win = windows[index] ?: continue
            val flags = SDL_GetWindowFlags(win)
            if (operation != SDL_FlashOperation.SDL_FLASH_CANCEL &&
                ((flags and SDL_WINDOW_HIDDEN) != 0UL || (flags and SDL_WINDOW_INPUT_FOCUS) != 0UL)
            ) {
                continue
            }
            SDL_FlashWindow(win, operation)
        }
    } finally {
        SDL_free(windows)
    }
}

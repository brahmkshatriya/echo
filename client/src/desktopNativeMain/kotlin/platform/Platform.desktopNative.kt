@file:OptIn(ExperimentalAtomicApi::class)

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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.NativeDesktopProcess
import androidx.compose.ui.window.WindowPosition
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import sdl3.SDL_CursorVisible
import sdl3.SDL_DisableScreenSaver
import sdl3.SDL_EnableScreenSaver
import sdl3.SDL_FlashOperation
import sdl3.SDL_FlashWindow
import sdl3.SDL_GL_GetCurrentContext
import sdl3.SDL_GetCurrentVideoDriver
import sdl3.SDL_GetDisplayBounds
import sdl3.SDL_GetDisplayUsableBounds
import sdl3.SDL_GetDisplays
import sdl3.SDL_GetTouchDeviceType
import sdl3.SDL_GetTouchDevices
import sdl3.SDL_GetWindowFlags
import sdl3.SDL_GetWindows
import sdl3.SDL_HideCursor
import sdl3.SDL_Rect
import sdl3.SDL_ScreenSaverEnabled
import sdl3.SDL_SetClipboardText
import sdl3.SDL_ShowCursor
import sdl3.SDL_TOUCH_DEVICE_DIRECT
import cnames.structs.SDL_Window
import sdl3.SDL_WINDOW_HIDDEN
import sdl3.SDL_WINDOW_INPUT_FOCUS
import sdl3.SDL_WINDOW_MINIMIZED
import sdl3.SDL_free
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.roundToInt
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.jetbrains.skia.Graphics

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

internal actual fun Density.wheelScrollDeltaYPx(scrollDeltaY: Float): Float = -scrollDeltaY

@OptIn(ExperimentalNativeApi::class)
internal actual val hiddenWebViewHostMode: HiddenWebViewHostMode = when (NativePlatform.osFamily) {
    OsFamily.LINUX -> HiddenWebViewHostMode.ClippedPixelBehindUi
    OsFamily.WINDOWS -> HiddenWebViewHostMode.ClippedZeroInBounds
    else -> HiddenWebViewHostMode.OffscreenClipped
}

internal actual val platformIoDispatcher: CoroutineDispatcher = Dispatchers.IO

private const val MIN_VISIBLE_WINDOW_OVERLAP_PX = 80
private const val MIN_VISIBLE_TITLEBAR_OVERLAP_PX = 40

private data class DisplayBoundsRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

/**
 * Returns the active visible SDL3 window handle (preferring the focused window) so native OS
 * dialogs attach as modal sheets/parents instead of opening behind Echo.
 */
@OptIn(ExperimentalForeignApi::class)
internal fun findActiveDesktopSdlWindow(): CPointer<SDL_Window>? = memScoped {
    val count = alloc<IntVar>()
    val windows = SDL_GetWindows(count.ptr) ?: return@memScoped null
    try {
        var firstVisible: CPointer<SDL_Window>? = null
        for (index in 0 until count.value) {
            val win = windows[index] ?: continue
            val flags = SDL_GetWindowFlags(win)
            if ((flags and SDL_WINDOW_HIDDEN) != 0UL) continue
            if ((flags and SDL_WINDOW_INPUT_FOCUS) != 0UL) return@memScoped win
            if (firstVisible == null) firstVisible = win
        }
        firstVisible
    } finally {
        SDL_free(windows)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun queryDesktopDisplayBounds(): List<DisplayBoundsRect> = memScoped {
    val count = alloc<IntVar>()
    val displays = SDL_GetDisplays(count.ptr) ?: return@memScoped emptyList()
    val rect = alloc<SDL_Rect>()
    try {
        buildList {
            for (index in 0 until count.value) {
                val displayId = displays[index]
                val ok = SDL_GetDisplayUsableBounds(displayId, rect.ptr) ||
                    SDL_GetDisplayBounds(displayId, rect.ptr)
                if (ok && rect.w > 0 && rect.h > 0) {
                    add(DisplayBoundsRect(rect.x, rect.y, rect.w, rect.h))
                }
            }
        }
    } finally {
        SDL_free(displays)
    }
}

/**
 * Clamps saved desktop window coordinates against currently connected displays so unplugging an
 * external monitor never leaves Echo stranded off-screen. Falls back to [WindowPosition.PlatformDefault]
 * if display bounds are unavailable or the saved coordinates do not intersect any active display.
 */
fun resolveClampedDesktopWindowPosition(
    savedPosX: Float?,
    savedPosY: Float?,
    widthDp: Float,
    heightDp: Float,
): WindowPosition {
    if (savedPosX == null || savedPosY == null || !savedPosX.isFinite() || !savedPosY.isFinite()) {
        return WindowPosition.PlatformDefault
    }
    val displays = queryDesktopDisplayBounds()
    if (displays.isEmpty()) return WindowPosition.PlatformDefault

    val x = savedPosX.roundToInt()
    val y = savedPosY.roundToInt()
    val w = widthDp.roundToInt().coerceAtLeast(1)
    val h = heightDp.roundToInt().coerceAtLeast(1)
    val targetDisplay = displays.firstOrNull { bounds ->
        val overlapX = minOf(x + w, bounds.right) - maxOf(x, bounds.x)
        val overlapY = minOf(y + h, bounds.bottom) - maxOf(y, bounds.y)
        val topVisible = y >= bounds.y && y < bounds.bottom - MIN_VISIBLE_TITLEBAR_OVERLAP_PX
        overlapX >= MIN_VISIBLE_WINDOW_OVERLAP_PX && overlapY >= MIN_VISIBLE_TITLEBAR_OVERLAP_PX && topVisible
    } ?: return WindowPosition.PlatformDefault

    val maxX = (targetDisplay.right - minOf(w, targetDisplay.width)).coerceAtLeast(targetDisplay.x)
    val maxY = (targetDisplay.bottom - minOf(h, targetDisplay.height)).coerceAtLeast(targetDisplay.y)
    val clampedX = x.coerceIn(targetDisplay.x, maxX)
    val clampedY = y.coerceIn(targetDisplay.y, maxY)
    return WindowPosition.Absolute(clampedX.dp, clampedY.dp)
}

private val desktopAttentionRequested = AtomicBoolean(false)

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
private fun isWaylandDesktopSession(): Boolean =
    NativePlatform.osFamily == OsFamily.LINUX &&
        SDL_GetCurrentVideoDriver()?.toKString() == "wayland"

/**
 * Returns whether the desktop window is genuinely minimized according to SDL
 * (`SDL_WINDOW_MINIMIZED`), distinguishing real minimize from Wayland
 * `SDL_EVENT_WINDOW_OCCLUDED` (`XDG_TOPLEVEL_STATE_SUSPENDED`) emitted on virtual desktop
 * switches or when covered by another window.
 */
@OptIn(ExperimentalForeignApi::class)
fun isDesktopWindowMinimizedInOs(): Boolean = memScoped {
    val count = alloc<IntVar>()
    val windows = SDL_GetWindows(count.ptr) ?: return@memScoped false
    try {
        var foundVisibleWindow = false
        for (index in 0 until count.value) {
            val win = windows[index] ?: continue
            val flags = SDL_GetWindowFlags(win)
            if ((flags and SDL_WINDOW_HIDDEN) != 0UL) continue
            foundVisibleWindow = true
            if ((flags and SDL_WINDOW_MINIMIZED) == 0UL) return@memScoped false
        }
        foundVisibleWindow
    } finally {
        SDL_free(windows)
    }
}

@OptIn(ExperimentalForeignApi::class)
fun requestDesktopWindowAttention() {
    if (flashDesktopWindows(SDL_FlashOperation.SDL_FLASH_UNTIL_FOCUSED)) {
        desktopAttentionRequested.store(true)
    }
}

@OptIn(ExperimentalForeignApi::class)
fun clearDesktopWindowAttention() {
    if (!desktopAttentionRequested.exchange(false)) return
    // SDL3's Wayland_FlashWindow ignores SDL_FlashOperation and unconditionally fires an
    // xdg_activation_v1 urgency request even for SDL_FLASH_CANCEL. Wayland compositors clear
    // urgency automatically when the window gains focus.
    if (isWaylandDesktopSession()) return
    flashDesktopWindows(SDL_FlashOperation.SDL_FLASH_CANCEL)
}

@OptIn(ExperimentalForeignApi::class)
private fun flashDesktopWindows(operation: SDL_FlashOperation): Boolean = memScoped {
    if (operation == SDL_FlashOperation.SDL_FLASH_CANCEL && isWaylandDesktopSession()) {
        return@memScoped false
    }
    val count = alloc<IntVar>()
    val windows = SDL_GetWindows(count.ptr) ?: return@memScoped false
    var flashedAny = false
    try {
        for (index in 0 until count.value) {
            val win = windows[index] ?: continue
            val flags = SDL_GetWindowFlags(win)
            if (operation != SDL_FlashOperation.SDL_FLASH_CANCEL &&
                ((flags and SDL_WINDOW_HIDDEN) != 0UL || (flags and SDL_WINDOW_INPUT_FOCUS) != 0UL)
            ) {
                continue
            }
            if (SDL_FlashWindow(win, operation)) {
                flashedAny = true
            }
        }
    } finally {
        SDL_free(windows)
    }
    flashedAny
}

private const val FINALIZER_DRAIN_DELAY_MS = 150L
private const val UI_SKIA_RESOURCE_CACHE_BYTES = 8 * 1024 * 1024
private const val UI_SKIA_FONT_CACHE_BYTES = 2 * 1024 * 1024
private const val UI_GC_MIN_HEAP_BYTES = 16L * 1024L * 1024L
private const val UI_GC_TARGET_HEAP_BYTES = 48L * 1024L * 1024L
private const val UI_GC_MAX_HEAP_BYTES = 256L * 1024L * 1024L

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
internal actual fun isSkiaGpuContextCurrent(): Boolean =
    NativePlatform.osFamily == OsFamily.MACOSX || SDL_GL_GetCurrentContext() != null

/** Bounds Skia CPU caches and Kotlin/Native GC headroom for the desktop UI process. */
@OptIn(NativeRuntimeApi::class)
fun configureDesktopUiMemoryLimits() {
    Graphics.resourceCacheTotalLimit = UI_SKIA_RESOURCE_CACHE_BYTES
    Graphics.fontCacheLimit = UI_SKIA_FONT_CACHE_BYTES
    GC.minHeapBytes = UI_GC_MIN_HEAP_BYTES
    GC.targetHeapBytes = UI_GC_TARGET_HEAP_BYTES
    GC.maxHeapBytes = UI_GC_MAX_HEAP_BYTES
}

/**
 * Returns freed glibc heap pages back to the OS while the window is open without dropping active
 * Skia/Compose surfaces or causing frame hitches.
 */
fun trimDesktopForegroundNativeHeap() {
    NativeDesktopProcess.trimNativeHeap()
}

@OptIn(NativeRuntimeApi::class)
suspend fun trimDesktopBackgroundMemory(playback: PlaybackComponent) {
    playback.trimBackgroundMemory()
    Graphics.purgeAllCaches()
    // First GC sweeps unreachable Compose/Skia objects into empty arenas and enqueues Skia Cleaners.
    GC.collect()
    delay(FINALIZER_DRAIN_DELAY_MS.milliseconds)
    Graphics.purgeAllCaches()
    // Second GC runs PageStore::PrepareForGC, which unmaps arenas emptied during the first cycle.
    GC.collect()
    GC.targetHeapBytes = UI_GC_TARGET_HEAP_BYTES
    NativeDesktopProcess.trimNativeHeap()
}

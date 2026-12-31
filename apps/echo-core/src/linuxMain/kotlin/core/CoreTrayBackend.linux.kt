@file:OptIn(ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.core.tray.echo_tray_create
import dev.brahmkshatriya.echo.core.tray.echo_tray_destroy
import dev.brahmkshatriya.echo.core.tray.echo_tray_free_string
import dev.brahmkshatriya.echo.core.tray.echo_tray_menu_add
import dev.brahmkshatriya.echo.core.tray.echo_tray_menu_clear
import dev.brahmkshatriya.echo.core.tray.echo_tray_menu_commit
import dev.brahmkshatriya.echo.core.tray.echo_tray_poll
import dev.brahmkshatriya.echo.core.tray.echo_tray_supported
import dev.brahmkshatriya.echo.core.tray.echo_tray_update
import dev.brahmkshatriya.echo.core.tray.echo_tray_wait_events
import dev.brahmkshatriya.echo.core.tray.echo_tray_wake
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds

private const val MENU_ITEM_NORMAL = 0
private const val MENU_ITEM_SEPARATOR = 2

private const val EVENT_ACTIVATE = 1
private const val EVENT_SECONDARY_ACTIVATE = 2
private const val EVENT_MENU_ITEM = 4

internal actual fun createPlatformCoreTrayBackend(callbacks: CoreTrayCallbacks): CoreTrayBackend =
    LinuxCoreTrayBackend(callbacks)

/**
 * Headless Linux StatusNotifierItem (`libdbus-1`) tray controller for `echo-core` with zero
 * dependency on Compose UI, Skia, or SDL3.
 */
private class LinuxCoreTrayBackend(
    private val callbacks: CoreTrayCallbacks,
) : CoreTrayBackend {
    @Volatile
    private var handle: COpaquePointer? = null
    private var iconBytes: ByteArray = loadCachedTrayIcon() ?: generateFallbackTrayIcon()
    private var iconWidth: Int = DEFAULT_TRAY_ICON_SIZE
    private var iconHeight: Int = DEFAULT_TRAY_ICON_SIZE
    private var presentation: CoreTrayPresentation = CoreTrayPresentation()
    private var started = false
    private var menuPublished = false
    private var closed = false

    override val isSupported: Boolean
        get() = echo_tray_supported() != 0

    override val isActive: Boolean
        get() = handle != null

    override fun start(): Boolean {
        if (closed) return false
        started = true
        if (handle != null) return true
        if (!isSupported) return false
        val created = createNative(iconBytes, iconWidth, iconHeight, presentation.tooltip)
            ?: return false
        handle = created
        publishMenu(created, presentation)
        menuPublished = true
        return true
    }

    override fun stop() {
        started = false
        menuPublished = false
        handle?.let(::echo_tray_destroy)
        handle = null
    }

    override fun updateIcon(bgraBytes: ByteArray, width: Int, height: Int) {
        if (closed || width <= 0 || height <= 0 || bgraBytes.size < width * height * 4) return
        val unchanged = width == iconWidth && height == iconHeight && bgraBytes.contentEquals(iconBytes)
        if (unchanged && handle != null) return
        iconBytes = bgraBytes
        iconWidth = width
        iconHeight = height
        persistTrayIconIfDefaultSize(bgraBytes, width, height)
        val current = handle
        if (current == null) {
            if (started && isSupported) {
                val created = createNative(bgraBytes, iconWidth, iconHeight, presentation.tooltip) ?: return
                handle = created
                publishMenu(created, presentation)
                menuPublished = true
            }
            return
        }
        updateNative(current, bgraBytes, iconWidth, iconHeight, presentation.tooltip)
    }

    override fun updatePresentation(next: CoreTrayPresentation) {
        if (closed) return
        val prev = presentation
        presentation = next
        val current = handle ?: return
        if (next.tooltip != prev.tooltip) {
            updateNative(current, iconBytes, iconWidth, iconHeight, next.tooltip)
        }
        val menuChanged = !menuPublished ||
            next.windowOpen != prev.windowOpen ||
            next.hasQueue != prev.hasQueue ||
            next.isPlaying != prev.isPlaying ||
            next.hasCurrentMedia != prev.hasCurrentMedia ||
            next.hasNext != prev.hasNext
        if (menuChanged) {
            publishMenu(current, next)
            menuPublished = true
        }
    }

    override fun poll() {
        val current = handle ?: return
        memScoped {
            val eventType = alloc<IntVar>()
            val itemId = alloc<IntVar>()
            while (echo_tray_poll(current, eventType.ptr, itemId.ptr) != 0) {
                when (eventType.value) {
                    EVENT_ACTIVATE,
                    EVENT_SECONDARY_ACTIVATE -> callbacks.onToggleWindow()
                    EVENT_MENU_ITEM -> dispatchTrayMenuItem(callbacks, itemId.value)
                }
            }
        }
    }

    override suspend fun awaitEvents() {
        val current = handle ?: return
        val wakeHook = coroutineContext.job.invokeOnCompletion { echo_tray_wake(current) }
        val result = try {
            withContext(Dispatchers.IO) {
                echo_tray_wait_events(current, -1)
            }
        } finally {
            wakeHook.dispose()
        }
        if (result < 0) {
            delay(1_000.milliseconds)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        handle?.let(::echo_tray_destroy)
        handle = null
    }

    private fun publishMenu(tray: COpaquePointer, state: CoreTrayPresentation) {
        echo_tray_menu_clear(tray)
        val toggleLabel = if (state.windowOpen) "Hide Echo" else "Show Echo"
        echo_tray_menu_add(tray, 0, TRAY_ITEM_TOGGLE_WINDOW, MENU_ITEM_NORMAL, toggleLabel, 1, 0)
        if (state.hasQueue) {
            echo_tray_menu_add(tray, 0, TRAY_ITEM_SEP_PLAYBACK, MENU_ITEM_SEPARATOR, "", 1, 0)
            val playLabel = if (state.isPlaying) "Pause" else "Play"
            echo_tray_menu_add(tray, 0, TRAY_ITEM_PLAY_PAUSE, MENU_ITEM_NORMAL, playLabel, 1, 0)
            val prevEnabled = if (state.hasCurrentMedia) 1 else 0
            echo_tray_menu_add(tray, 0, TRAY_ITEM_PREVIOUS, MENU_ITEM_NORMAL, "Previous", prevEnabled, 0)
            val nextEnabled = if (state.hasNext) 1 else 0
            echo_tray_menu_add(tray, 0, TRAY_ITEM_NEXT, MENU_ITEM_NORMAL, "Next", nextEnabled, 0)
        }
        echo_tray_menu_add(tray, 0, TRAY_ITEM_SEP_QUIT, MENU_ITEM_SEPARATOR, "", 1, 0)
        echo_tray_menu_add(tray, 0, TRAY_ITEM_QUIT, MENU_ITEM_NORMAL, "Quit", 1, 0)
        echo_tray_menu_commit(tray)
    }

    private fun createNative(
        pixels: ByteArray,
        width: Int,
        height: Int,
        tooltip: String,
    ): COpaquePointer? = pixels.usePinned { pinned ->
        memScoped {
            val error = alloc<CPointerVar<ByteVar>>()
            error.value = null
            val created = echo_tray_create(
                TRAY_TITLE,
                tooltip,
                pinned.addressOf(0).reinterpret(),
                width,
                height,
                width * 4,
                error.ptr,
            )
            error.value?.let(::echo_tray_free_string)
            created
        }
    }

    private fun updateNative(
        tray: COpaquePointer,
        pixels: ByteArray,
        width: Int,
        height: Int,
        tooltip: String,
    ) {
        pixels.usePinned { pinned ->
            memScoped {
                val error = alloc<CPointerVar<ByteVar>>()
                error.value = null
                echo_tray_update(
                    tray,
                    TRAY_TITLE,
                    tooltip,
                    pinned.addressOf(0).reinterpret(),
                    width,
                    height,
                    width * 4,
                    error.ptr,
                )
                error.value?.let(::echo_tray_free_string)
            }
        }
    }
}

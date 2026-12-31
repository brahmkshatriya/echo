@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.core

import kotlinx.cinterop.COpaque
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.NativePtr
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.convert
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix.memcpy
import platform.windows.AppendMenuW
import platform.windows.BITMAPV5HEADER
import platform.windows.BI_BITFIELDS
import platform.windows.CreateBitmap
import platform.windows.CreateDIBSection
import platform.windows.CreateIconIndirect
import platform.windows.CreatePopupMenu
import platform.windows.CreateWindowExW
import platform.windows.DIB_RGB_COLORS
import platform.windows.DefWindowProcW
import platform.windows.DeleteObject
import platform.windows.DestroyIcon
import platform.windows.DestroyMenu
import platform.windows.DestroyWindow
import platform.windows.DispatchMessageW
import platform.windows.GWLP_USERDATA
import platform.windows.GetCursorPos
import platform.windows.GetDC
import platform.windows.GetModuleHandleW
import platform.windows.GetWindowLongPtrW
import platform.windows.HICON
import platform.windows.HMENU
import platform.windows.HWND
import platform.windows.HWND_MESSAGE
import platform.windows.ICONINFO
import platform.windows.LPARAM
import platform.windows.LRESULT
import platform.windows.MF_GRAYED
import platform.windows.MF_SEPARATOR
import platform.windows.MF_STRING
import platform.windows.MSG
import platform.windows.NIF_ICON
import platform.windows.NIF_MESSAGE
import platform.windows.NIF_TIP
import platform.windows.NIM_ADD
import platform.windows.NIM_DELETE
import platform.windows.NIM_MODIFY
import platform.windows.NOTIFYICONDATAW
import platform.windows.PM_REMOVE
import platform.windows.POINT
import platform.windows.PeekMessageW
import platform.windows.PostMessageW
import platform.windows.RegisterClassExW
import platform.windows.ReleaseDC
import platform.windows.SetForegroundWindow
import platform.windows.SetWindowLongPtrW
import platform.windows.Shell_NotifyIconW
import platform.windows.TPM_BOTTOMALIGN
import platform.windows.TPM_LEFTALIGN
import platform.windows.TPM_NONOTIFY
import platform.windows.TPM_RETURNCMD
import platform.windows.TrackPopupMenu
import platform.windows.TranslateMessage
import platform.windows.TRUE
import platform.windows.UINT
import platform.windows.WM_APP
import platform.windows.WM_CONTEXTMENU
import platform.windows.WM_LBUTTONDBLCLK
import platform.windows.WM_LBUTTONUP
import platform.windows.WM_NULL
import platform.windows.WM_RBUTTONUP
import platform.windows.WNDCLASSEXW
import platform.windows.WPARAM

private const val TRAY_WINDOW_CLASS = "EchoCoreNativeTrayWindow"
private val WM_TRAY_CALLBACK: UINT = (WM_APP + 1).toUInt()
private const val TRAY_UID: UInt = 1u
private const val MAX_TIP_CHARS = 127

internal actual fun createPlatformCoreTrayBackend(callbacks: CoreTrayCallbacks): CoreTrayBackend =
    WindowsCoreTrayBackend(callbacks)

/**
 * Pure Win32 `Shell_NotifyIconW` headless tray backend for `echo-core` with zero SDL3 or Compose UI
 * dependencies.
 */
private class WindowsCoreTrayBackend(
    private val callbacks: CoreTrayCallbacks,
) : CoreTrayBackend {
    private var hwnd: HWND? = null
    private var hicon: HICON? = null
    private var selfRef: StableRef<WindowsCoreTrayBackend>? = null
    private var iconBytes: ByteArray = loadCachedTrayIcon() ?: generateFallbackTrayIcon()
    private var iconWidth: Int = DEFAULT_TRAY_ICON_SIZE
    private var iconHeight: Int = DEFAULT_TRAY_ICON_SIZE
    private var presentation: CoreTrayPresentation = CoreTrayPresentation()
    private var started = false
    private var active = false
    private var closed = false

    override val isSupported: Boolean = true
    override val isActive: Boolean get() = active

    override fun start(): Boolean {
        if (closed) return false
        started = true
        if (active) return true
        val window = ensureMessageWindow() ?: return false
        val icon = createIconFromBgra(iconBytes, iconWidth, iconHeight)
        hicon?.let(::DestroyIcon)
        hicon = icon
        val added = sendNotifyIcon(window, NIM_ADD.toUInt(), icon, presentation.tooltip)
        active = added
        return added
    }

    override fun stop() {
        started = false
        if (active) {
            hwnd?.let { sendNotifyIcon(it, NIM_DELETE.toUInt(), null, "") }
            active = false
        }
        destroyResources()
    }

    override fun updateIcon(bgraBytes: ByteArray, width: Int, height: Int) {
        if (closed || width <= 0 || height <= 0 || bgraBytes.size < width * height * 4) return
        val unchanged = width == iconWidth && height == iconHeight && bgraBytes.contentEquals(iconBytes)
        if (unchanged && active) return
        iconBytes = bgraBytes
        iconWidth = width
        iconHeight = height
        persistTrayIconIfDefaultSize(bgraBytes, width, height)
        if (!active) {
            if (started) start()
            return
        }
        val window = hwnd ?: return
        val nextIcon = createIconFromBgra(bgraBytes, width, height) ?: return
        hicon?.let(::DestroyIcon)
        hicon = nextIcon
        sendNotifyIcon(window, NIM_MODIFY.toUInt(), nextIcon, presentation.tooltip)
    }

    override fun updatePresentation(next: CoreTrayPresentation) {
        if (closed) return
        val prev = presentation
        presentation = next
        if (!active || next.tooltip == prev.tooltip) return
        val window = hwnd ?: return
        sendNotifyIcon(window, NIM_MODIFY.toUInt(), hicon, next.tooltip)
    }

    override fun poll() {
        val window = hwnd ?: return
        memScoped {
            val msg = alloc<MSG>()
            while (PeekMessageW(msg.ptr, window, 0u, 0u, PM_REMOVE.toUInt()) != 0) {
                TranslateMessage(msg.ptr)
                DispatchMessageW(msg.ptr)
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        stop()
    }

    internal fun onTrayMessage(lParam: LPARAM) {
        when ((lParam and 0xFFFFL).toInt()) {
            WM_LBUTTONUP,
            WM_LBUTTONDBLCLK -> callbacks.onToggleWindow()
            WM_RBUTTONUP,
            WM_CONTEXTMENU -> showContextMenu()
        }
    }

    private fun showContextMenu() {
        val window = hwnd ?: return
        val menu = CreatePopupMenu() ?: return
        try {
            populatePopupMenu(menu, presentation)
            val chosenId = memScoped {
                val pt = alloc<POINT>()
                GetCursorPos(pt.ptr)
                SetForegroundWindow(window)
                val flags = (TPM_RETURNCMD or TPM_NONOTIFY or TPM_LEFTALIGN or TPM_BOTTOMALIGN).toUInt()
                val cmd = TrackPopupMenu(menu, flags, pt.x, pt.y, 0, window, null)
                PostMessageW(window, WM_NULL.toUInt(), 0uL, 0L)
                cmd
            }
            if (chosenId > 0) {
                dispatchTrayMenuItem(callbacks, chosenId)
            }
        } finally {
            DestroyMenu(menu)
        }
    }

    private fun populatePopupMenu(menu: HMENU, state: CoreTrayPresentation) {
        val toggleLabel = if (state.windowOpen) "Hide Echo" else "Show Echo"
        appendMenuItem(menu, TRAY_ITEM_TOGGLE_WINDOW, toggleLabel, enabled = true)
        if (state.hasQueue) {
            AppendMenuW(menu, MF_SEPARATOR.toUInt(), 0u, null)
            val playLabel = if (state.isPlaying) "Pause" else "Play"
            appendMenuItem(menu, TRAY_ITEM_PLAY_PAUSE, playLabel, enabled = true)
            appendMenuItem(menu, TRAY_ITEM_PREVIOUS, "Previous", enabled = state.hasCurrentMedia)
            appendMenuItem(menu, TRAY_ITEM_NEXT, "Next", enabled = state.hasNext)
        }
        AppendMenuW(menu, MF_SEPARATOR.toUInt(), 0u, null)
        appendMenuItem(menu, TRAY_ITEM_QUIT, "Quit", enabled = true)
    }

    private fun appendMenuItem(menu: HMENU, id: Int, label: String, enabled: Boolean) {
        val flags = if (enabled) MF_STRING.toUInt() else (MF_STRING or MF_GRAYED).toUInt()
        memScoped {
            AppendMenuW(menu, flags, id.toULong(), label.wcstr.ptr)
        }
    }

    private fun ensureMessageWindow(): HWND? {
        hwnd?.let { return it }
        val hInstance = GetModuleHandleW(null)
        memScoped {
            val wc = alloc<WNDCLASSEXW>()
            wc.cbSize = sizeOf<WNDCLASSEXW>().toUInt()
            wc.lpfnWndProc = staticCFunction(::echoTrayWndProc)
            wc.hInstance = hInstance
            wc.lpszClassName = TRAY_WINDOW_CLASS.wcstr.ptr
            RegisterClassExW(wc.ptr)
            val created = CreateWindowExW(
                0u,
                TRAY_WINDOW_CLASS.wcstr.ptr,
                TRAY_TITLE.wcstr.ptr,
                0u,
                0,
                0,
                0,
                0,
                HWND_MESSAGE,
                null,
                hInstance,
                null,
            ) ?: return null
            val ref = StableRef.create(this@WindowsCoreTrayBackend)
            SetWindowLongPtrW(created, GWLP_USERDATA, ref.asCPointer().rawValue.toLong())
            selfRef = ref
            hwnd = created
            return created
        }
    }

    private fun sendNotifyIcon(window: HWND, action: UINT, icon: HICON?, tooltip: String): Boolean = memScoped {
        val data = alloc<NOTIFYICONDATAW>()
        data.cbSize = sizeOf<NOTIFYICONDATAW>().toUInt()
        data.hWnd = window
        data.uID = TRAY_UID
        data.uCallbackMessage = WM_TRAY_CALLBACK
        var flags = NIF_MESSAGE or NIF_TIP
        if (icon != null) {
            data.hIcon = icon
            flags = flags or NIF_ICON
        }
        data.uFlags = flags.toUInt()
        val clipped = tooltip.ifBlank { TRAY_TITLE }.take(MAX_TIP_CHARS)
        for (i in clipped.indices) {
            data.szTip[i] = clipped[i].code.toUShort()
        }
        data.szTip[clipped.length] = 0u
        Shell_NotifyIconW(action, data.ptr) == TRUE
    }

    private fun createIconFromBgra(bgra: ByteArray, width: Int, height: Int): HICON? = memScoped {
        val bmi = alloc<BITMAPV5HEADER>()
        bmi.bV5Size = sizeOf<BITMAPV5HEADER>().toUInt()
        bmi.bV5Width = width
        bmi.bV5Height = -height
        bmi.bV5Planes = 1u
        bmi.bV5BitCount = 32u
        bmi.bV5Compression = BI_BITFIELDS.toUInt()
        bmi.bV5RedMask = 0x00FF0000u
        bmi.bV5GreenMask = 0x0000FF00u
        bmi.bV5BlueMask = 0x000000FFu
        bmi.bV5AlphaMask = 0xFF000000u

        val bitsPtr = alloc<COpaquePointerVar>()
        val screenDc = GetDC(null)
        val colorBitmap = try {
            CreateDIBSection(
                screenDc,
                bmi.ptr.reinterpret(),
                DIB_RGB_COLORS.toUInt(),
                bitsPtr.ptr,
                null,
                0u,
            )
        } finally {
            ReleaseDC(null, screenDc)
        } ?: return null

        val maskBitmap = CreateBitmap(width, height, 1u, 1u, null)
        if (maskBitmap == null) {
            DeleteObject(colorBitmap)
            return null
        }

        try {
            val dst = bitsPtr.value ?: return null
            val byteCount = width * height * 4
            bgra.usePinned { pinned ->
                memcpy(dst, pinned.addressOf(0), byteCount.convert())
            }
            val info = alloc<ICONINFO>()
            info.fIcon = TRUE
            info.hbmColor = colorBitmap
            info.hbmMask = maskBitmap
            CreateIconIndirect(info.ptr)
        } finally {
            DeleteObject(colorBitmap)
            DeleteObject(maskBitmap)
        }
    }

    private fun destroyResources() {
        hwnd?.let { window ->
            SetWindowLongPtrW(window, GWLP_USERDATA, 0L)
            DestroyWindow(window)
        }
        hwnd = null
        selfRef?.dispose()
        selfRef = null
        hicon?.let(::DestroyIcon)
        hicon = null
    }
}

private fun echoTrayWndProc(
    hwnd: HWND?,
    msg: UINT,
    wParam: WPARAM,
    lParam: LPARAM,
): LRESULT {
    if (hwnd != null && msg == WM_TRAY_CALLBACK) {
        val raw = GetWindowLongPtrW(hwnd, GWLP_USERDATA)
        if (raw != 0L) {
            val backend = interpretCPointer<COpaque>(
                NativePtr.NULL.plus(raw),
            )?.asStableRef<WindowsCoreTrayBackend>()?.get()
            backend?.onTrayMessage(lParam)
            return 0L
        }
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam)
}

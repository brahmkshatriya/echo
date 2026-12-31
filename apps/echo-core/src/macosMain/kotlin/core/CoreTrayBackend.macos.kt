@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package dev.brahmkshatriya.echo.core

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AppKit.NSApplication
import platform.AppKit.NSApplicationActivationPolicy
import platform.AppKit.NSBitmapImageRep
import platform.AppKit.NSCalibratedRGBColorSpace
import platform.AppKit.NSEventMaskAny
import platform.AppKit.NSImage
import platform.AppKit.NSMenu
import platform.AppKit.NSMenuItem
import platform.AppKit.NSStatusBar
import platform.AppKit.NSStatusItem
import platform.AppKit.NSVariableStatusItemLength
import platform.AppKit.nextEventMatchingMask
import platform.AppKit.sendEvent
import platform.Foundation.NSDate
import platform.Foundation.NSDefaultRunLoopMode
import platform.Foundation.NSMakeSize
import platform.Foundation.NSSelectorFromString
import platform.Foundation.distantPast
import platform.darwin.NSObject
import platform.posix.memcpy

internal actual fun createPlatformCoreTrayBackend(callbacks: CoreTrayCallbacks): CoreTrayBackend =
    MacosCoreTrayBackend(callbacks)

private class MacosTrayMenuTarget(
    private val callbacks: CoreTrayCallbacks,
) : NSObject() {
    @ObjCAction
    fun onToggleWindow(@Suppress("UNUSED_PARAMETER") sender: NSMenuItem) {
        dispatchTrayMenuItem(callbacks, TRAY_ITEM_TOGGLE_WINDOW)
    }

    @ObjCAction
    fun onPlayPause(@Suppress("UNUSED_PARAMETER") sender: NSMenuItem) {
        dispatchTrayMenuItem(callbacks, TRAY_ITEM_PLAY_PAUSE)
    }

    @ObjCAction
    fun onPrevious(@Suppress("UNUSED_PARAMETER") sender: NSMenuItem) {
        dispatchTrayMenuItem(callbacks, TRAY_ITEM_PREVIOUS)
    }

    @ObjCAction
    fun onNext(@Suppress("UNUSED_PARAMETER") sender: NSMenuItem) {
        dispatchTrayMenuItem(callbacks, TRAY_ITEM_NEXT)
    }

    @ObjCAction
    fun onQuit(@Suppress("UNUSED_PARAMETER") sender: NSMenuItem) {
        dispatchTrayMenuItem(callbacks, TRAY_ITEM_QUIT)
    }
}

/**
 * Pure AppKit `NSStatusBar` headless tray backend for `echo-core` on macOS with zero SDL3 or
 * Compose UI dependencies.
 */
private class MacosCoreTrayBackend(
    callbacks: CoreTrayCallbacks,
) : CoreTrayBackend {
    private val target = MacosTrayMenuTarget(callbacks)
    private var statusItem: NSStatusItem? = null
    private var iconBytes: ByteArray = loadCachedTrayIcon() ?: generateFallbackTrayIcon()
    private var iconWidth: Int = DEFAULT_TRAY_ICON_SIZE
    private var iconHeight: Int = DEFAULT_TRAY_ICON_SIZE
    private var presentation: CoreTrayPresentation = CoreTrayPresentation()
    private var started = false
    private var menuPublished = false
    private var closed = false

    override val isSupported: Boolean = true
    override val isActive: Boolean get() = statusItem != null

    override fun start(): Boolean {
        if (closed) return false
        started = true
        if (statusItem != null) return true
        val app = NSApplication.sharedApplication()
        app.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val item = NSStatusBar.systemStatusBar.statusItemWithLength(NSVariableStatusItemLength)
        applyIconAndTooltip(item, iconBytes, iconWidth, iconHeight, presentation.tooltip)
        item.menu = buildMenu(presentation)
        statusItem = item
        menuPublished = true
        return true
    }

    override fun stop() {
        started = false
        menuPublished = false
        statusItem?.let { NSStatusBar.systemStatusBar.removeStatusItem(it) }
        statusItem = null
    }

    override fun updateIcon(bgraBytes: ByteArray, width: Int, height: Int) {
        if (closed || width <= 0 || height <= 0 || bgraBytes.size < width * height * 4) return
        val unchanged = width == iconWidth && height == iconHeight && bgraBytes.contentEquals(iconBytes)
        if (unchanged && statusItem != null) return
        iconBytes = bgraBytes
        iconWidth = width
        iconHeight = height
        persistTrayIconIfDefaultSize(bgraBytes, width, height)
        val item = statusItem
        if (item == null) {
            if (started) start()
            return
        }
        applyIconAndTooltip(item, bgraBytes, width, height, presentation.tooltip)
    }

    override fun updatePresentation(next: CoreTrayPresentation) {
        if (closed) return
        val prev = presentation
        presentation = next
        val item = statusItem ?: return
        if (next.tooltip != prev.tooltip) {
            item.button?.toolTip = next.tooltip.ifBlank { TRAY_TITLE }
        }
        val menuChanged = !menuPublished ||
            next.windowOpen != prev.windowOpen ||
            next.hasQueue != prev.hasQueue ||
            next.isPlaying != prev.isPlaying ||
            next.hasCurrentMedia != prev.hasCurrentMedia ||
            next.hasNext != prev.hasNext
        if (menuChanged) {
            item.menu = buildMenu(next)
            menuPublished = true
        }
    }

    override fun poll() {
        if (statusItem == null) return
        val app = NSApplication.sharedApplication()
        while (true) {
            val event = app.nextEventMatchingMask(
                NSEventMaskAny,
                untilDate = NSDate.distantPast,
                inMode = NSDefaultRunLoopMode,
                dequeue = true,
            ) ?: break
            app.sendEvent(event)
        }
        app.updateWindows()
    }

    override fun close() {
        if (closed) return
        closed = true
        stop()
    }

    private fun buildMenu(state: CoreTrayPresentation): NSMenu {
        val menu = NSMenu(title = TRAY_TITLE)
        menu.autoenablesItems = false
        val toggleLabel = if (state.windowOpen) "Hide Echo" else "Show Echo"
        menu.addItem(makeMenuItem("onToggleWindow:", toggleLabel, enabled = true))
        if (state.hasQueue) {
            menu.addItem(NSMenuItem.separatorItem())
            val playLabel = if (state.isPlaying) "Pause" else "Play"
            menu.addItem(makeMenuItem("onPlayPause:", playLabel, enabled = true))
            menu.addItem(makeMenuItem("onPrevious:", "Previous", enabled = state.hasCurrentMedia))
            menu.addItem(makeMenuItem("onNext:", "Next", enabled = state.hasNext))
        }
        menu.addItem(NSMenuItem.separatorItem())
        menu.addItem(makeMenuItem("onQuit:", "Quit", enabled = true))
        return menu
    }

    private fun makeMenuItem(selectorName: String, title: String, enabled: Boolean): NSMenuItem {
        val item = NSMenuItem(
            title = title,
            action = NSSelectorFromString(selectorName),
            keyEquivalent = "",
        )
        item.target = target
        item.enabled = enabled
        return item
    }

    private fun applyIconAndTooltip(
        item: NSStatusItem,
        bgra: ByteArray,
        width: Int,
        height: Int,
        tooltip: String,
    ) {
        val button = item.button ?: return
        button.toolTip = tooltip.ifBlank { TRAY_TITLE }
        val rgba = convertBgraToRgba(bgra, width, height)
        val rep = NSBitmapImageRep(
            bitmapDataPlanes = null,
            pixelsWide = width.toLong(),
            pixelsHigh = height.toLong(),
            bitsPerSample = 8L,
            samplesPerPixel = 4L,
            hasAlpha = true,
            isPlanar = false,
            colorSpaceName = NSCalibratedRGBColorSpace,
            bytesPerRow = (width * 4).toLong(),
            bitsPerPixel = 32L,
        )
        val dst = rep.bitmapData
        if (dst != null) {
            rgba.usePinned { pinned ->
                memcpy(dst, pinned.addressOf(0), rgba.size.toULong())
            }
        }
        val image = NSImage(size = NSMakeSize(18.0, 18.0))
        image.addRepresentation(rep)
        button.image = image
    }

    private fun convertBgraToRgba(bgra: ByteArray, width: Int, height: Int): ByteArray {
        val totalBytes = width * height * 4
        val rgba = ByteArray(totalBytes)
        var i = 0
        while (i + 3 < totalBytes) {
            rgba[i] = bgra[i + 2]
            rgba[i + 1] = bgra[i + 1]
            rgba[i + 2] = bgra[i]
            rgba[i + 3] = bgra[i + 3]
            i += 4
        }
        return rgba
    }
}

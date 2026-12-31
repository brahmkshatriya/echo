package dev.brahmkshatriya.echo.core

import kotlin.math.sqrt

internal const val TRAY_TITLE: String = "Echo"
internal const val DEFAULT_TRAY_ICON_SIZE: Int = 32

internal const val TRAY_ITEM_TOGGLE_WINDOW: Int = 1
internal const val TRAY_ITEM_SEP_PLAYBACK: Int = 2
internal const val TRAY_ITEM_PLAY_PAUSE: Int = 3
internal const val TRAY_ITEM_PREVIOUS: Int = 4
internal const val TRAY_ITEM_NEXT: Int = 5
internal const val TRAY_ITEM_SEP_QUIT: Int = 6
internal const val TRAY_ITEM_QUIT: Int = 7

internal expect fun createPlatformCoreTrayBackend(callbacks: CoreTrayCallbacks): CoreTrayBackend

internal fun dispatchTrayMenuItem(callbacks: CoreTrayCallbacks, itemId: Int) {
    when (itemId) {
        TRAY_ITEM_TOGGLE_WINDOW -> callbacks.onToggleWindow()
        TRAY_ITEM_PLAY_PAUSE -> callbacks.onTogglePlayPause()
        TRAY_ITEM_PREVIOUS -> callbacks.onPrevious()
        TRAY_ITEM_NEXT -> callbacks.onNext()
        TRAY_ITEM_QUIT -> callbacks.onQuit()
    }
}

internal fun loadCachedTrayIcon(): ByteArray? {
    val expectedBytes = DEFAULT_TRAY_ICON_SIZE * DEFAULT_TRAY_ICON_SIZE * 4
    val cached = coreReadBytesFile(coreCacheFilePath(ECHO_CORE_TRAY_ICON_CACHE_FILE))
    return cached?.takeIf { it.size == expectedBytes }
}

internal fun persistTrayIconIfDefaultSize(bgraBytes: ByteArray, width: Int, height: Int) {
    if (width != DEFAULT_TRAY_ICON_SIZE || height != DEFAULT_TRAY_ICON_SIZE) return
    coreWriteBytesFileAtomic(
        path = coreCacheFilePath(ECHO_CORE_TRAY_ICON_CACHE_FILE),
        bytes = bgraBytes,
        privateOwnerOnly = false,
    )
}

/**
 * Generates a clean 32x32 BGRA fallback Echo icon so headless/CLI-only `--background`
 * launches always display a tray icon even before the GUI has ever run once.
 */
internal fun generateFallbackTrayIcon(): ByteArray {
    val size = DEFAULT_TRAY_ICON_SIZE
    val bytes = ByteArray(size * size * 4)
    val cx = (size - 1) / 2.0
    val cy = (size - 1) / 2.0
    val outerR = size * 0.46
    val innerRingOuter = size * 0.30
    val innerRingInner = size * 0.21
    val dotR = size * 0.11
    for (y in 0 until size) {
        for (x in 0 until size) {
            val dx = x - cx
            val dy = y - cy
            val dist = sqrt(dx * dx + dy * dy)
            if (dist > outerR + 0.5) continue
            val alpha = ((outerR + 0.5 - dist).coerceIn(0.0, 1.0) * 255.0).toInt()
            val isGlyph = (dist in innerRingInner..innerRingOuter) || dist <= dotR
            val idx = (y * size + x) * 4
            if (isGlyph) {
                bytes[idx] = 255.toByte()
                bytes[idx + 1] = 255.toByte()
                bytes[idx + 2] = 255.toByte()
            } else {
                bytes[idx] = 212.toByte()
                bytes[idx + 1] = 188.toByte()
                bytes[idx + 2] = 0.toByte()
            }
            bytes[idx + 3] = alpha.toByte()
        }
    }
    return bytes
}

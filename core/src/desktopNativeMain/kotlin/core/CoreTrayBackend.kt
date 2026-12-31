package dev.brahmkshatriya.echo.core

import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val DEFAULT_TRAY_POLL_INTERVAL_MS = 150L

data class CoreTrayPresentation(
    val tooltip: String = "Echo",
    val windowOpen: Boolean = false,
    val hasQueue: Boolean = false,
    val isPlaying: Boolean = false,
    val hasCurrentMedia: Boolean = false,
    val hasNext: Boolean = false,
)

/**
 * Abstraction over the desktop system tray owned by `echo-core` so `:core` stays free of
 * `compose-native-desktop` / Skia / SDL3 while supporting dynamic tray enable/disable for CLI vs
 * GUI sessions.
 */
interface CoreTrayBackend : AutoCloseable {
    val isSupported: Boolean
    val isActive: Boolean
    fun start(): Boolean
    fun stop()
    fun updateIcon(bgraBytes: ByteArray, width: Int, height: Int)
    fun updatePresentation(next: CoreTrayPresentation)
    fun poll()

    /**
     * Suspends until the tray backend may have events ready to drain via [poll].
     * Defaults to periodic polling; Linux overrides this to block on the D-Bus socket FD via
     * `poll(2)` so active tray icons produce zero idle wakeups.
     */
    suspend fun awaitEvents() {
        delay(DEFAULT_TRAY_POLL_INTERVAL_MS.milliseconds)
    }
}

data class CoreTrayCallbacks(
    val onToggleWindow: () -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onQuit: () -> Unit,
)

object NoOpCoreTrayBackend : CoreTrayBackend {
    override val isSupported: Boolean = false
    override val isActive: Boolean = false
    override fun start(): Boolean = false
    override fun stop() = Unit
    override fun updateIcon(bgraBytes: ByteArray, width: Int, height: Int) = Unit
    override fun updatePresentation(next: CoreTrayPresentation) = Unit
    override fun poll() = Unit
    override fun close() = Unit
}

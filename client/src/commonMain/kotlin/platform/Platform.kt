package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Clock

internal const val ECHO_APP_NAME: String = "Echo"
internal const val ECHO_APP_VERSION: String = "0.2.0"

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform

@get:Composable
expect val hasTouchInput: State<Boolean>

/** Prevent screen timeout while the expanded player displays immersive content. */
@Composable
expect fun KeepScreenAwake(enabled: Boolean)

/**
 * Prevents screenshots/screen recordings where the platform supports it (e.g. `FLAG_SECURE` on Android)
 * and invokes [onScreenshotAttempt] when a screenshot attempt is detected.
 */
@Composable
expect fun PreventScreenshots(
    enabled: Boolean = true,
    onScreenshotAttempt: () -> Unit = {},
)

@Composable
internal expect fun Modifier.hidePlayerCursor(hidden: Boolean): Modifier

internal expect val horizontalResizePointerIcon: PointerIcon

expect suspend fun Clipboard.setPlainText(text: String)

/**
 * Returns a callback that shares a URL using the native share sheet where supported (Android),
 * or copies it to the clipboard and invokes [onCopied] on other platforms.
 */
@Composable
internal expect fun rememberLinkSharer(
    onCopied: () -> Unit,
    onError: (String) -> Unit,
): (title: String?, url: String) -> Unit

private val clipboardShareScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

@Composable
internal fun rememberClipboardLinkSharer(
    onCopied: () -> Unit,
    onError: (String) -> Unit,
): (title: String?, url: String) -> Unit {
    val clipboard = LocalClipboard.current
    val currentOnCopied by rememberUpdatedState(onCopied)
    val currentOnError by rememberUpdatedState(onError)
    return remember(clipboard) {
        { _, url ->
            clipboardShareScope.launch {
                try {
                    clipboard.setPlainText(url)
                    currentOnCopied()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    currentOnError(t.message ?: "Unable to copy link")
                }
            }
        }
    }
}

/**
 * Encodes as lossless PNG when [quality] is -1, or JPEG at a quality from 0 to 100.
 * Limits the longest edge to [maxSize], preserving aspect ratio without upscaling.
 */
expect fun ImageBitmap.toByteArray(quality: Int, maxSize: Int = Int.MAX_VALUE): ByteArray

/** Current local wall-clock hour of day in `0..23`. */
expect fun currentLocalHour(): Int

/** Current local wall-clock minute of hour in `0..59`. */
expect fun currentLocalMinute(): Int

/**
 * Converts a platform vertical `PointerEventType.Scroll` delta into vertical content pixels
 * where positive means scrolling up / expanding top chrome and negative means scrolling down / collapsing.
 */
internal expect fun Density.wheelScrollDeltaYPx(scrollDeltaY: Float): Float

internal enum class EchoLogLevel { Debug, Info, Warn, Error }

internal expect fun echoPlatformLog(
    level: EchoLogLevel,
    tag: String,
    message: String,
    throwable: Throwable? = null,
)

internal fun currentEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

/**
 * Computes scaled bitmap dimensions fitting within [maxSize] along the longest edge without
 * upscaling, or returns `null` when no scaling is needed.
 */
internal fun computeScaledBitmapSize(width: Int, height: Int, maxSize: Int): Pair<Int, Int>? {
    if (width <= 0 || height <= 0 || maxSize <= 0) return null
    val longest = max(width, height)
    if (longest <= maxSize) return null
    val scale = maxSize.toDouble() / longest.toDouble()
    val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
    return targetWidth to targetHeight
}

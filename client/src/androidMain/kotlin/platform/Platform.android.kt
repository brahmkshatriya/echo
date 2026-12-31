package dev.brahmkshatriya.echo.app.platform

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.PointerIcon as AndroidPointerIcon
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.ByteArrayOutputStream
import java.util.WeakHashMap

@get:Composable
actual val hasTouchInput: State<Boolean>
    get() {
        val context = LocalContext.current
        return remember(context) {
            mutableStateOf(
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
            )
        }
    }

private data class WindowFlagRefCount(
    var count: Int,
    val originallyEnabled: Boolean,
)

private val keepScreenAwakeRefs = WeakHashMap<View, WindowFlagRefCount>()
private val preventScreenshotsRefs = WeakHashMap<Window, WindowFlagRefCount>()

@Composable
actual fun KeepScreenAwake(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        val ref = keepScreenAwakeRefs.getOrPut(view) {
            WindowFlagRefCount(count = 0, originallyEnabled = view.keepScreenOn)
        }
        ref.count++
        view.keepScreenOn = true
        onDispose {
            ref.count--
            if (ref.count <= 0) {
                keepScreenAwakeRefs.remove(view)
                view.keepScreenOn = ref.originallyEnabled
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@SuppressLint("MissingPermission")
@Composable
actual fun PreventScreenshots(
    enabled: Boolean,
    onScreenshotAttempt: () -> Unit,
) {
    val currentOnAttempt by rememberUpdatedState(onScreenshotAttempt)
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity, enabled) {
        if (!enabled || activity == null) {
            return@DisposableEffect onDispose {}
        }
        val window = activity.window
        val ref = preventScreenshotsRefs.getOrPut(window) {
            val wasSecure = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            WindowFlagRefCount(count = 0, originallyEnabled = wasSecure)
        }
        ref.count++
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Activity.ScreenCaptureCallback { currentOnAttempt() }.also { cb ->
                try {
                    activity.registerScreenCaptureCallback(activity.mainExecutor, cb)
                } catch (_: Throwable) {
                }
            }
        } else {
            null
        }
        onDispose {
            ref.count--
            if (ref.count <= 0) {
                preventScreenshotsRefs.remove(window)
                if (!ref.originallyEnabled) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && callback != null) {
                try {
                    activity.unregisterScreenCaptureCallback(callback)
                } catch (_: Throwable) {
                }
            }
        }
    }
}

@Composable
internal actual fun Modifier.hidePlayerCursor(hidden: Boolean): Modifier {
    val icon = remember {
        PointerIcon(AndroidPointerIcon.create(createBitmap(1, 1), 0f, 0f))
    }
    return pointerHoverIcon(if (hidden) icon else PointerIcon.Default, overrideDescendants = hidden)
}

internal actual val horizontalResizePointerIcon: PointerIcon =
    PointerIcon(AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW)

actual suspend fun Clipboard.setPlainText(text: String) {
    setClipEntry(ClipEntry(ClipData.newPlainText("", text)))
}

@Composable
internal actual fun rememberLinkSharer(
    onCopied: () -> Unit,
    onError: (String) -> Unit,
): (title: String?, url: String) -> Unit {
    val context = LocalContext.current
    val currentOnError by rememberUpdatedState(onError)
    return remember(context) {
        { title, url ->
            val shareTitle = title?.takeIf { it.isNotBlank() }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
                if (shareTitle != null) {
                    putExtra(Intent.EXTRA_TITLE, shareTitle)
                }
            }
            val chooser = Intent.createChooser(sendIntent, shareTitle ?: "Share")
            if (context.findActivity() == null) {
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(chooser) }
                .onFailure { currentOnError(it.message ?: "Unable to share link") }
        }
    }
}

actual fun ImageBitmap.toByteArray(quality: Int, maxSize: Int): ByteArray {
    require(quality in -1..100) { "Image quality must be -1 or between 0 and 100" }
    require(maxSize > 0) { "Image size must be positive" }
    val format = if (quality == -1) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
    val encodingQuality = if (quality == -1) 100 else quality
    val source = asAndroidBitmap()
    val bitmap = if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        source.config == Bitmap.Config.HARDWARE
    ) checkNotNull(source.copy(Bitmap.Config.ARGB_8888, false)) {
        "Could not copy hardware bitmap for software rendering"
    } else source
    var resized: Bitmap? = null
    try {
        val targetSize = computeScaledBitmapSize(bitmap.width, bitmap.height, maxSize)
        val thumbnail = if (targetSize == null) {
            bitmap
        } else {
            bitmap.scale(targetSize.first, targetSize.second).also { resized = it }
        }
        return ByteArrayOutputStream().use { output ->
            check(thumbnail.compress(format, encodingQuality, output)) { "Could not encode image" }
            output.toByteArray()
        }
    } finally {
        resized?.takeUnless { it === bitmap }?.recycle()
        if (bitmap !== source) bitmap.recycle()
    }
}

internal actual fun Density.wheelScrollDeltaYPx(scrollDeltaY: Float): Float =
    -scrollDeltaY * 64.dp.toPx()

internal actual val hiddenWebViewHostMode: HiddenWebViewHostMode =
    HiddenWebViewHostMode.OffscreenClipped

private const val FALLBACK_MINOR_TICK_MS = 16L
private const val FALLBACK_MAJOR_TICK_MS = 26L
private const val FALLBACK_TICK_COOLDOWN_MS = 28L
private const val FALLBACK_MINOR_AMPLITUDE = 110
private const val FALLBACK_MAJOR_AMPLITUDE = 180

private fun resolveAndroidVibrator(context: Context): Vibrator? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

private fun supportsRichTickHaptics(vibrator: Vibrator?): Boolean {
    if (vibrator == null || !vibrator.hasVibrator()) return false
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
    val supportsEffect = vibrator.areAllEffectsSupported(VibrationEffect.EFFECT_TICK) ==
        Vibrator.VIBRATION_EFFECT_SUPPORT_YES
    val supportsPrimitive = vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK) ||
        (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
            )
    return supportsEffect || supportsPrimitive
}

@SuppressLint("MissingPermission")
private fun triggerFallbackScrollTick(
    context: Context,
    vibrator: Vibrator,
    major: Boolean,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        @Suppress("DEPRECATION")
        val hapticsEnabled = Settings.System.getInt(
            context.contentResolver,
            Settings.System.HAPTIC_FEEDBACK_ENABLED,
            1,
        ) != 0
        if (!hapticsEnabled) return
    }
    val durationMs = if (major) FALLBACK_MAJOR_TICK_MS else FALLBACK_MINOR_TICK_MS
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val amplitude = if (vibrator.hasAmplitudeControl()) {
                if (major) FALLBACK_MAJOR_AMPLITUDE else FALLBACK_MINOR_AMPLITUDE
            } else {
                VibrationEffect.DEFAULT_AMPLITUDE
            }
            val effect = VibrationEffect.createOneShot(durationMs, amplitude)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_TOUCH)
                    .build()
                vibrator.vibrate(effect, attrs)
            } else {
                vibrator.vibrate(effect)
            }
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(durationMs)
        }
    } catch (_: SecurityException) {
    }
}

@Composable
internal actual fun rememberScrollTickHaptic(): (major: Boolean) -> Unit {
    val view = LocalView.current
    val context = LocalContext.current
    val vibrator = remember(context) { resolveAndroidVibrator(context) }
    val hasRichHaptics = remember(vibrator) { supportsRichTickHaptics(vibrator) }
    return remember(view, context, vibrator, hasRichHaptics) {
        var lastFallbackTickMs = 0L
        { major ->
            if (hasRichHaptics) {
                val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    if (major) {
                        HapticFeedbackConstantsCompat.SEGMENT_TICK
                    } else {
                        HapticFeedbackConstantsCompat.SEGMENT_FREQUENT_TICK
                    }
                } else {
                    if (major) {
                        HapticFeedbackConstantsCompat.CLOCK_TICK
                    } else {
                        HapticFeedbackConstantsCompat.TEXT_HANDLE_MOVE
                    }
                }
                ViewCompat.performHapticFeedback(view, constant)
            } else if (vibrator != null && vibrator.hasVibrator()) {
                val now = SystemClock.uptimeMillis()
                if (now - lastFallbackTickMs >= FALLBACK_TICK_COOLDOWN_MS) {
                    lastFallbackTickMs = now
                    triggerFallbackScrollTick(context, vibrator, major)
                }
            }
        }
    }
}

internal actual val platformIoDispatcher: CoroutineDispatcher = Dispatchers.IO

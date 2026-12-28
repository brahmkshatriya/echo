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
import android.util.Log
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
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.WeakHashMap

class AndroidPlatform : Platform {
    override val name: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    override val deviceName: String = buildAndroidDeviceName()
}

private fun buildAndroidDeviceName(): String {
    val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
    val model = Build.MODEL?.trim().orEmpty()
    return when {
        model.isEmpty() -> manufacturer.ifEmpty { "Android Device" }
        manufacturer.isEmpty() -> model
        model.startsWith(manufacturer, ignoreCase = true) -> model
        else -> "$manufacturer $model"
    }
}

actual fun getPlatform(): Platform = AndroidPlatform()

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

actual fun currentLocalHour(): Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

actual fun currentLocalMinute(): Int = Calendar.getInstance().get(Calendar.MINUTE)

internal actual fun Density.wheelScrollDeltaYPx(scrollDeltaY: Float): Float =
    -scrollDeltaY * 64.dp.toPx()

internal actual val hiddenWebViewHostMode: HiddenWebViewHostMode =
    HiddenWebViewHostMode.OffscreenClipped

internal actual fun echoPlatformLog(
    level: EchoLogLevel,
    tag: String,
    message: String,
    throwable: Throwable?,
) {
    when (level) {
        EchoLogLevel.Debug -> if (throwable != null) Log.d(tag, message, throwable) else Log.d(tag, message)
        EchoLogLevel.Info -> if (throwable != null) Log.i(tag, message, throwable) else Log.i(tag, message)
        EchoLogLevel.Warn -> if (throwable != null) Log.w(tag, message, throwable) else Log.w(tag, message)
        EchoLogLevel.Error -> if (throwable != null) Log.e(tag, message, throwable) else Log.e(tag, message)
    }
}

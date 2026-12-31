package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

actual fun ImageBitmap.toByteArray(quality: Int, maxSize: Int): ByteArray {
    require(quality in -1..100) { "Image quality must be -1 or between 0 and 100" }
    require(maxSize > 0) { "Image size must be positive" }
    val format = if (quality == -1) EncodedImageFormat.PNG else EncodedImageFormat.JPEG
    val encodingQuality = if (quality == -1) 100 else quality
    val targetSize = computeScaledBitmapSize(width, height, maxSize)
    val thumbnail = if (targetSize == null) this else {
        val size = IntSize(targetSize.first, targetSize.second)
        ImageBitmap(size.width, size.height).also {
            Canvas(it).drawImageRect(this, IntOffset.Zero, IntSize(width, height), IntOffset.Zero, size, Paint())
        }
    }
    try {
        val image = Image.makeFromBitmap(thumbnail.asSkiaBitmap())
        try {
            val encoded = checkNotNull(image.encodeToData(format, encodingQuality)) { "Could not encode image" }
            try {
                return encoded.bytes
            } finally {
                encoded.close()
            }
        } finally {
            image.close()
        }
    } finally {
        if (thumbnail !== this) thumbnail.asSkiaBitmap().close()
    }
}

@Composable
internal actual fun rememberLinkSharer(
    onCopied: () -> Unit,
    onError: (String) -> Unit,
): (title: String?, url: String) -> Unit = rememberClipboardLinkSharer(onCopied, onError)

@Composable
internal actual fun rememberScrollTickHaptic(): (major: Boolean) -> Unit {
    val haptic = LocalHapticFeedback.current
    return remember(haptic) {
        { major ->
            haptic.performHapticFeedback(
                if (major) HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick,
            )
        }
    }
}

internal expect fun isSkiaGpuContextCurrent(): Boolean

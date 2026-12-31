package dev.brahmkshatriya.echo.app.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import dev.brahmkshatriya.echo.app.extensions.EchoAndroidExtensions
import dev.brahmkshatriya.echo.models.ImageSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TRACKER_IMAGE_RESIZE_THRESHOLD_BYTES: Int = 256 * 1024
private const val TRACKER_IMAGE_MAX_EDGE_PX: Int = 512

private class RawLocalImage(
    val bytes: ByteArray,
    val contentMime: String?,
)

actual fun localFileUriExists(uri: String): Boolean {
    val localPath = fileUriToLocalPath(uri) ?: return false
    return try {
        File(localPath).isFile
    } catch (_: Throwable) {
        false
    }
}

actual suspend fun readLocalImageSourceBytes(
    uri: String,
    maxBytes: Int,
): ImageSource.Bytes? = withContext(Dispatchers.IO) {
    if (maxBytes <= 0) return@withContext null
    val raw = readRawAndroidUriBytes(uri, maxBytes)
        ?: return@withContext compressAndroidCoverFromUri(uri, maxBytes)
    val bytes = raw.bytes
    val contentMime = raw.contentMime
    if (bytes.isEmpty()) return@withContext null
    if (bytes.size > TRACKER_IMAGE_RESIZE_THRESHOLD_BYTES) {
        val shrunk = compressAndroidCoverForTracker(bytes, maxBytes)
        if (shrunk != null) return@withContext shrunk
    }
    if (bytes.size > maxBytes) return@withContext null
    val mime = contentMime?.takeIf { it.startsWith("image/", ignoreCase = true) }
        ?: detectLocalImageMimeType(bytes, uri)
    ImageSource.Bytes(data = bytes, mimeType = mime)
}

private fun readRawAndroidUriBytes(rawUri: String, maxBytes: Int): RawLocalImage? = try {
    when {
        rawUri.startsWith("file://", ignoreCase = true) -> {
            val localPath = fileUriToLocalPath(rawUri) ?: return null
            val bytes = readFileBounded(File(localPath), maxBytes) ?: return null
            RawLocalImage(bytes, guessLocalImageMimeType(localPath))
        }
        rawUri.startsWith("content://", ignoreCase = true) -> {
            val context = EchoAndroidExtensions.contextOrNull() ?: return null
            val parsed = Uri.parse(rawUri)
            val bytes = context.contentResolver.openInputStream(parsed)?.use {
                readStreamBounded(it, maxBytes)
            } ?: return null
            RawLocalImage(bytes, context.contentResolver.getType(parsed))
        }
        else -> null
    }
} catch (_: Throwable) {
    null
}

private fun openAndroidLocalImageStream(rawUri: String): InputStream? = when {
    rawUri.startsWith("file://", ignoreCase = true) -> {
        val localPath = fileUriToLocalPath(rawUri) ?: return null
        val file = File(localPath)
        if (file.isFile) FileInputStream(file) else null
    }
    rawUri.startsWith("content://", ignoreCase = true) -> {
        EchoAndroidExtensions.contextOrNull()?.contentResolver?.openInputStream(Uri.parse(rawUri))
    }
    else -> null
}

private fun compressAndroidCoverFromUri(rawUri: String, maxBytes: Int): ImageSource.Bytes? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openAndroidLocalImageStream(rawUri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (
        bounds.outWidth / (sampleSize * 2) >= TRACKER_IMAGE_MAX_EDGE_PX &&
        bounds.outHeight / (sampleSize * 2) >= TRACKER_IMAGE_MAX_EDGE_PX
    ) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = openAndroidLocalImageStream(rawUri)?.use {
        BitmapFactory.decodeStream(it, null, decodeOpts)
    } ?: return null
    compressDecodedBitmapForTracker(decoded, maxBytes)
} catch (_: Throwable) {
    null
}

private fun compressAndroidCoverForTracker(rawBytes: ByteArray, maxBytes: Int): ImageSource.Bytes? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (
        bounds.outWidth / (sampleSize * 2) >= TRACKER_IMAGE_MAX_EDGE_PX &&
        bounds.outHeight / (sampleSize * 2) >= TRACKER_IMAGE_MAX_EDGE_PX
    ) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null
    compressDecodedBitmapForTracker(decoded, maxBytes)
} catch (_: Throwable) {
    null
}

private fun compressDecodedBitmapForTracker(decoded: Bitmap, maxBytes: Int): ImageSource.Bytes? {
    val scaled = scaleBitmapToMaxEdge(decoded, TRACKER_IMAGE_MAX_EDGE_PX)
    if (scaled !== decoded) decoded.recycle()
    return try {
        val out = ByteArrayOutputStream()
        if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)) return null
        val jpegBytes = out.toByteArray()
        if (jpegBytes.isEmpty() || jpegBytes.size > maxBytes) return null
        ImageSource.Bytes(data = jpegBytes, mimeType = "image/jpeg")
    } finally {
        scaled.recycle()
    }
}

private fun scaleBitmapToMaxEdge(source: Bitmap, maxEdge: Int): Bitmap {
    val longest = maxOf(source.width, source.height)
    if (longest <= maxEdge || longest <= 0) return source
    val scale = maxEdge.toFloat() / longest.toFloat()
    val targetW = (source.width * scale).toInt().coerceAtLeast(1)
    val targetH = (source.height * scale).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(source, targetW, targetH, true)
}

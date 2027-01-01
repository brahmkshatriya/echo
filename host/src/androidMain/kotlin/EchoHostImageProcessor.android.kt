package dev.brahmkshatriya.echo.host

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.ImageFormat
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

public actual fun createPlatformImageProcessor(): EchoImageProcessor = AndroidEchoImageProcessor

private object AndroidEchoImageProcessor : EchoImageProcessor {
    override suspend fun reencode(
        bytes: ByteArray,
        options: ImageEncodeOptions,
    ): EncodedImage = withContext(Dispatchers.Default) {
        validateImageInput(bytes)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) {
            invalidImageError("Unsupported or corrupt image data")
        }
        val targetDims = computeTargetImageDimensions(srcW, srcH, options.maxWidth, options.maxHeight)
        val dstW = targetDims.width
        val dstH = targetDims.height

        var sampleSize = 1
        while (srcW / (sampleSize * 2) >= dstW && srcH / (sampleSize * 2) >= dstH) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            ?: invalidImageError("Failed to decode image data")
        try {
            val needsDraw = decoded.width != dstW ||
                decoded.height != dstH ||
                (options.format == ImageFormat.Jpeg && decoded.hasAlpha())
            val outputBitmap = if (!needsDraw) {
                decoded
            } else {
                val target = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(target)
                if (options.format == ImageFormat.Jpeg) {
                    canvas.drawColor(Color.BLACK)
                }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(decoded, null, Rect(0, 0, dstW, dstH), paint)
                target
            }
            try {
                val encodedBytes = compressAndroidBitmap(outputBitmap, options)
                EncodedImage(
                    bytes = encodedBytes,
                    mimeType = options.format.mimeType,
                    width = dstW,
                    height = dstH,
                )
            } finally {
                if (outputBitmap !== decoded) outputBitmap.recycle()
            }
        } finally {
            decoded.recycle()
        }
    }
}

private fun compressAndroidBitmap(bitmap: Bitmap, options: ImageEncodeOptions): ByteArray {
    val compressFormat = when (options.format) {
        ImageFormat.Jpeg -> Bitmap.CompressFormat.JPEG
        ImageFormat.Png -> Bitmap.CompressFormat.PNG
        ImageFormat.Webp -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
    }
    val quality = if (options.format == ImageFormat.Png) 100 else options.quality
    val out = ByteArrayOutputStream()
    if (!bitmap.compress(compressFormat, quality, out)) {
        invalidImageError("Failed to encode image as ${options.format.mimeType}")
    }
    return out.toByteArray()
}

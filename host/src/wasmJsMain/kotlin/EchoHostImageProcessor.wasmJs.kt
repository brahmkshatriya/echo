@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoImageProcessor
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EncodedImage
import dev.brahmkshatriya.echo.models.ImageEncodeOptions
import dev.brahmkshatriya.echo.models.asException
import kotlin.JsFun
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.io.encoding.Base64
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsString
import kotlin.js.Promise
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

public actual fun createPlatformImageProcessor(): EchoImageProcessor = WebEchoImageProcessor

private object WebEchoImageProcessor : EchoImageProcessor {
    override suspend fun reencode(
        bytes: ByteArray,
        options: ImageEncodeOptions,
    ): EncodedImage {
        validateImageInput(bytes)
        val inputBase64 = Base64.encode(bytes)
        val encoded = try {
            jsReencodeImage(
                base64Input = inputBase64,
                mimeType = options.format.mimeType,
                quality = options.quality / 100.0,
                maxWidth = options.maxWidth ?: 0,
                maxHeight = options.maxHeight ?: 0,
                maxDimension = MAX_IMAGE_DIMENSION,
                maxPixels = MAX_IMAGE_PIXELS.toDouble(),
            ).awaitWasmImagePromise()?.toString()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val msg = t.message.orEmpty()
            when {
                msg.contains("UNSUPPORTED_FORMAT") -> unsupportedFormatError(options.format, "Web")
                msg.contains("IMAGE_TOO_LARGE") -> throw EchoError.Custom(
                    code = "image-too-large",
                    message = "Image dimensions exceed host processing limits",
                ).asException()
                else -> invalidImageError(msg.ifBlank { "Browser image re-encoding failed" })
            }
        } ?: invalidImageError("Browser image re-encoding returned empty result")

        val parts = encoded.split('|', limit = 4)
        if (parts.size != 4) invalidImageError("Malformed browser image re-encode response")
        val width = parts[0].toIntOrNull() ?: invalidImageError("Invalid re-encoded image width")
        val height = parts[1].toIntOrNull() ?: invalidImageError("Invalid re-encoded image height")
        val outMime = parts[2]
        val outBytes = Base64.decode(parts[3])
        if (outBytes.isEmpty()) invalidImageError("Browser image encoder produced empty output")
        return EncodedImage(
            bytes = outBytes,
            mimeType = outMime,
            width = width,
            height = height,
        )
    }
}

private suspend fun <T : JsAny?> Promise<T>.awaitWasmImagePromise(): T =
    suspendCancellableCoroutine { cont ->
        val ignored = then(
            onFulfilled = { value ->
                if (cont.isActive) cont.resume(value)
                null
            },
            onRejected = { err ->
                if (cont.isActive) {
                    cont.resumeWithException(IllegalStateException(err.toString()))
                }
                null
            },
        )
        @Suppress("UNUSED_EXPRESSION")
        ignored
    }

@JsFun(
    """(base64Input, mimeType, quality, maxWidth, maxHeight, maxDimension, maxPixels) => (async () => {
        const bin = atob(base64Input);
        const inputBytes = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) inputBytes[i] = bin.charCodeAt(i);
        const inputBlob = new Blob([inputBytes]);
        let bitmap;
        if (typeof createImageBitmap === 'function') {
            bitmap = await createImageBitmap(inputBlob);
        } else {
            throw new Error('INVALID_IMAGE: createImageBitmap is unavailable');
        }
        try {
            const srcW = bitmap.width | 0;
            const srcH = bitmap.height | 0;
            if (srcW <= 0 || srcH <= 0) throw new Error('INVALID_IMAGE: invalid dimensions');
            if (srcW > maxDimension || srcH > maxDimension || (srcW * srcH) > maxPixels) {
                throw new Error('IMAGE_TOO_LARGE');
            }
            const scaleW = (maxWidth > 0 && srcW > maxWidth) ? (maxWidth / srcW) : 1.0;
            const scaleH = (maxHeight > 0 && srcH > maxHeight) ? (maxHeight / srcH) : 1.0;
            const scale = Math.min(scaleW, scaleH);
            let dstW = scale < 1.0 ? Math.max(1, Math.round(srcW * scale)) : srcW;
            let dstH = scale < 1.0 ? Math.max(1, Math.round(srcH * scale)) : srcH;
            if (maxWidth > 0) dstW = Math.min(dstW, maxWidth);
            if (maxHeight > 0) dstH = Math.min(dstH, maxHeight);

            let outBlob;
            if (typeof OffscreenCanvas === 'function') {
                const canvas = new OffscreenCanvas(dstW, dstH);
                const ctx = canvas.getContext('2d');
                if (!ctx) throw new Error('INVALID_IMAGE: 2D context unavailable');
                if (mimeType === 'image/jpeg') {
                    ctx.fillStyle = '#000000';
                    ctx.fillRect(0, 0, dstW, dstH);
                }
                ctx.imageSmoothingEnabled = true;
                ctx.imageSmoothingQuality = 'high';
                ctx.drawImage(bitmap, 0, 0, dstW, dstH);
                outBlob = await canvas.convertToBlob({ type: mimeType, quality: quality });
            } else if (typeof document !== 'undefined') {
                const canvas = document.createElement('canvas');
                canvas.width = dstW;
                canvas.height = dstH;
                const ctx = canvas.getContext('2d');
                if (!ctx) throw new Error('INVALID_IMAGE: 2D context unavailable');
                if (mimeType === 'image/jpeg') {
                    ctx.fillStyle = '#000000';
                    ctx.fillRect(0, 0, dstW, dstH);
                }
                ctx.imageSmoothingEnabled = true;
                ctx.imageSmoothingQuality = 'high';
                ctx.drawImage(bitmap, 0, 0, dstW, dstH);
                outBlob = await new Promise((resolve, reject) => {
                    canvas.toBlob(
                        (b) => (b ? resolve(b) : reject(new Error('INVALID_IMAGE: toBlob returned null'))),
                        mimeType,
                        quality,
                    );
                });
            } else {
                throw new Error('UNSUPPORTED_FORMAT');
            }
            if (!outBlob) throw new Error('INVALID_IMAGE: empty output blob');
            const outType = (outBlob.type || mimeType).toLowerCase();
            if (outType !== mimeType.toLowerCase()) {
                throw new Error('UNSUPPORTED_FORMAT');
            }
            const outBuf = new Uint8Array(await outBlob.arrayBuffer());
            let outBin = '';
            const chunk = 0x4000;
            for (let i = 0; i < outBuf.length; i += chunk) {
                const end = Math.min(i + chunk, outBuf.length);
                const parts = new Array(end - i);
                for (let j = i; j < end; j++) parts[j - i] = String.fromCharCode(outBuf[j]);
                outBin += parts.join('');
            }
            return dstW + '|' + dstH + '|' + outType + '|' + btoa(outBin);
        } finally {
            if (typeof bitmap.close === 'function') bitmap.close();
        }
    })()""",
)
private external fun jsReencodeImage(
    base64Input: String,
    mimeType: String,
    quality: Double,
    maxWidth: Int,
    maxHeight: Int,
    maxDimension: Int,
    maxPixels: Double,
): Promise<JsString?>

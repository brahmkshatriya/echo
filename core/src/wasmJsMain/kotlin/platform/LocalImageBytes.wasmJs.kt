@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.app.platform

import dev.brahmkshatriya.echo.models.ImageSource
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

actual fun localFileUriExists(uri: String): Boolean = false

suspend fun <T : JsAny?> Promise<T>.awaitWasm(
    errorFallback: String = "JavaScript promise rejected",
): T = suspendCancellableCoroutine { cont ->
    val ignored = then(
        onFulfilled = { value ->
            if (cont.isActive) cont.resume(value)
            null
        },
        onRejected = { err ->
            if (cont.isActive) {
                val message = err.toString().ifBlank { errorFallback }
                cont.resumeWithException(IllegalStateException(message))
            }
            null
        },
    )
    @Suppress("UNUSED_EXPRESSION")
    ignored
}

@JsFun(
    """(url, maxBytes) => fetch(url).then(async (resp) => {
        if (!resp.ok) throw new Error('HTTP ' + resp.status);
        const mime = resp.headers.get('content-type') || '';
        const contentLength = Number(resp.headers.get('content-length'));
        if (Number.isFinite(contentLength) && contentLength > maxBytes) {
            try { if (resp.body) await resp.body.cancel(); } catch (_) {}
            return null;
        }
        let buf;
        if (resp.body && typeof resp.body.getReader === 'function') {
            const reader = resp.body.getReader();
            const chunks = [];
            let total = 0;
            try {
                while (true) {
                    const step = await reader.read();
                    if (step.done) break;
                    const part = step.value;
                    total += part.byteLength;
                    if (total > maxBytes) {
                        try { await reader.cancel(); } catch (_) {}
                        return null;
                    }
                    chunks.push(part);
                }
            } finally {
                try { reader.releaseLock(); } catch (_) {}
            }
            buf = new Uint8Array(total);
            let offset = 0;
            for (const part of chunks) {
                buf.set(part, offset);
                offset += part.byteLength;
            }
        } else {
            const raw = new Uint8Array(await resp.arrayBuffer());
            if (raw.byteLength > maxBytes) return null;
            buf = raw;
        }
        let bin = '';
        const chunk = 0x4000;
        for (let i = 0; i < buf.length; i += chunk) {
            const end = Math.min(i + chunk, buf.length);
            const parts = new Array(end - i);
            for (let j = i; j < end; j++) {
                parts[j - i] = String.fromCharCode(buf[j]);
            }
            bin += parts.join('');
        }
        return mime + '|' + btoa(bin);
    })""",
)
external fun jsFetchBoundedLocalUriAsBase64(url: String, maxBytes: Int): Promise<JsString?>

actual suspend fun readLocalImageSourceBytes(
    uri: String,
    maxBytes: Int,
): ImageSource.Bytes? {
    if (maxBytes <= 0) return null
    val supported = uri.startsWith("blob:", ignoreCase = true) || uri.startsWith("data:", ignoreCase = true)
    if (!supported) return null
    return try {
        val encoded = jsFetchBoundedLocalUriAsBase64(uri, maxBytes)
            .awaitWasm("Blob fetch failed")
            ?.toString()
            ?: return null
        val sep = encoded.indexOf('|')
        if (sep < 0) return null
        val bytes = Base64.decode(encoded.substring(sep + 1))
        if (bytes.isEmpty() || bytes.size > maxBytes) return null
        val mime = encoded.substring(0, sep).takeIf { it.startsWith("image/", ignoreCase = true) }
            ?: detectLocalImageMimeType(bytes, uri)
        ImageSource.Bytes(data = bytes, mimeType = mime)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

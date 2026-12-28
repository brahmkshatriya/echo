@file:OptIn(ExperimentalComposeUiApi::class, ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.domDataTransferOrNull
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import dev.brahmkshatriya.echo.app.playback.isPlayableAudioFile
import kotlin.JsFun
import kotlin.io.encoding.Base64
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsString
import kotlin.js.Promise
import org.w3c.dom.DataTransfer

private const val MAX_WEB_DROP_BYTES: Int = 64 * 1024 * 1024

@Composable
internal actual fun rememberPlatformDropExtractor(
    onCancelHover: () -> Unit,
): PlatformDropExtractor {
    val currentOnCancelHover by rememberUpdatedState(onCancelHover)
    val blobUrlPool = remember { WebDropBlobUrlPool() }

    DisposableEffect(blobUrlPool) {
        val cleanupHover = jsRegisterWindowDragCancelListener { currentOnCancelHover() }
        onDispose {
            jsInvokeCleanup(cleanupHover)
            blobUrlPool.revokeAll()
        }
    }

    return remember(blobUrlPool) {
        PlatformDropExtractor { event, onResult ->
            val dt = event.transferData?.domDataTransferOrNull ?: return@PlatformDropExtractor false
            val items = extractWebDropItems(dt, blobUrlPool)
            onResult(items)
            true
        }
    }
}

private class WebDropBlobUrlPool {
    private val activeUrls = mutableListOf<String>()

    fun replaceWith(nextUrls: List<String>) {
        if (nextUrls.isEmpty()) return
        revokeAll()
        activeUrls += nextUrls
    }

    fun revokeAll() {
        for (url in activeUrls) {
            jsRevokeObjectUrl(url)
        }
        activeUrls.clear()
    }
}

private fun extractWebDropItems(
    dataTransfer: DataTransfer,
    blobUrlPool: WebDropBlobUrlPool,
): List<DroppedItem> {
    val fileCount = jsDataTransferFileCount(dataTransfer)
    if (fileCount > 0) {
        return extractWebFiles(dataTransfer, fileCount, blobUrlPool)
    }
    val uriList = jsGetDataTransferText(dataTransfer, "text/uri-list")
    if (uriList.isNotBlank()) {
        return parseDroppedTextItems(uriList)
    }
    val plainText = jsGetDataTransferText(dataTransfer, "text/plain")
    return parseDroppedTextItems(plainText)
}

private fun extractWebFiles(
    dataTransfer: DataTransfer,
    fileCount: Int,
    blobUrlPool: WebDropBlobUrlPool,
): List<DroppedItem> {
    val items = mutableListOf<DroppedItem>()
    val nextBlobUrls = mutableListOf<String>()
    for (index in 0 until fileCount) {
        val file = jsDataTransferFileAt(dataTransfer, index) ?: continue
        val fileName = jsFileName(file).ifBlank { "dropped_file" }
        if (jsDataTransferItemIsDirectory(dataTransfer, index)) {
            items += DroppedItem.Unsupported(fileName, "Folders cannot be dropped directly")
            continue
        }
        val mimeType = jsFileType(file).takeIf(String::isNotBlank) ?: guessAudioMimeType(fileName)
        val playableUri = if (isPlayableAudioFile(fileName, mimeType)) {
            jsCreateObjectUrl(file).also { nextBlobUrls += it }
        } else {
            null
        }
        items += DroppedItem.File(
            fileName = fileName,
            mimeType = mimeType,
            playableUri = playableUri,
            readBytes = { readWebFileBytes(file, fileName) },
        )
    }
    blobUrlPool.replaceWith(nextBlobUrls)
    return items
}

private suspend fun readWebFileBytes(file: JsAny, fileName: String): ByteArray {
    val base64 = jsReadFileAsBase64(file, MAX_WEB_DROP_BYTES)
        .awaitWasm("Could not read dropped file $fileName")
        .toString()
    return Base64.decode(base64)
}

@JsFun("(dt) => (dt && dt.files) ? dt.files.length : 0")
private external fun jsDataTransferFileCount(dt: DataTransfer): Int

@JsFun("(dt, index) => (dt && dt.files && index >= 0 && index < dt.files.length) ? dt.files[index] : null")
private external fun jsDataTransferFileAt(dt: DataTransfer, index: Int): JsAny?

@JsFun(
    """(dt, index) => {
        try {
            const item = dt && dt.items ? dt.items[index] : null;
            if (!item || typeof item.webkitGetAsEntry !== 'function') return false;
            const entry = item.webkitGetAsEntry();
            return !!(entry && entry.isDirectory);
        } catch (_) {
            return false;
        }
    }""",
)
private external fun jsDataTransferItemIsDirectory(dt: DataTransfer, index: Int): Boolean

@JsFun("(file) => (file && typeof file.name === 'string') ? file.name : ''")
private external fun jsFileName(file: JsAny): String

@JsFun("(file) => (file && typeof file.type === 'string') ? file.type : ''")
private external fun jsFileType(file: JsAny): String

@JsFun("(file) => URL.createObjectURL(file)")
private external fun jsCreateObjectUrl(file: JsAny): String

@JsFun("(url) => { try { URL.revokeObjectURL(url); } catch (_) {} }")
private external fun jsRevokeObjectUrl(url: String)

@JsFun(
    """(dt, type) => {
        try {
            return (dt && typeof dt.getData === 'function') ? (dt.getData(type) || '') : '';
        } catch (_) {
            return '';
        }
    }""",
)
private external fun jsGetDataTransferText(dt: DataTransfer, type: String): String

@JsFun(
    """(file, maxBytes) => file.arrayBuffer().then((buffer) => {
        if (buffer.byteLength > maxBytes) {
            throw new Error('File exceeds maximum supported size (' + Math.round(maxBytes / (1024 * 1024)) + ' MB)');
        }
        const bytes = new Uint8Array(buffer);
        let bin = '';
        const chunk = 0x4000;
        for (let i = 0; i < bytes.length; i += chunk) {
            const end = Math.min(i + chunk, bytes.length);
            const parts = new Array(end - i);
            for (let j = i; j < end; j++) {
                parts[j - i] = String.fromCharCode(bytes[j]);
            }
            bin += parts.join('');
        }
        return btoa(bin);
    })""",
)
private external fun jsReadFileAsBase64(file: JsAny, maxBytes: Int): Promise<JsString>

@JsFun(
    """(onCancel) => {
        if (typeof window === 'undefined') return () => {};
        const handleDragLeave = (e) => {
            if (!e.relatedTarget) onCancel();
        };
        const handleDragEnd = () => onCancel();
        window.addEventListener('dragleave', handleDragLeave);
        window.addEventListener('dragend', handleDragEnd);
        return () => {
            window.removeEventListener('dragleave', handleDragLeave);
            window.removeEventListener('dragend', handleDragEnd);
        };
    }""",
)
private external fun jsRegisterWindowDragCancelListener(onCancel: () -> Unit): JsAny

@JsFun("(cleanup) => { if (typeof cleanup === 'function') cleanup(); }")
private external fun jsInvokeCleanup(cleanup: JsAny)

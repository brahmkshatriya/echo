package dev.brahmkshatriya.echo.app.platform

import dev.brahmkshatriya.echo.host.percentDecodeUtf8
import dev.brahmkshatriya.echo.models.ImageSource

const val DEFAULT_MAX_TRACKER_IMAGE_BYTES: Int = 2 * 1024 * 1024

/**
 * Reads a local image URI (`file://`, Android `content://`, or Web `blob:`/`data:`) into
 * in-memory [ImageSource.Bytes] so sandboxed Wasm tracker extensions can upload local covers.
 */
expect suspend fun readLocalImageSourceBytes(
    uri: String,
    maxBytes: Int = DEFAULT_MAX_TRACKER_IMAGE_BYTES,
): ImageSource.Bytes?

/** Returns `true` when [uri] is a local `file://` URI pointing to an existing regular file. */
expect fun localFileUriExists(uri: String): Boolean

/** Returns `true` when [uri] is a local `file://` URI whose backing file is missing on disk. */
fun isLocalFileUriMissing(uri: String?): Boolean =
    uri != null && uri.startsWith("file://", ignoreCase = true) && !localFileUriExists(uri)

fun detectLocalImageMimeType(bytes: ByteArray, pathOrUri: String): String {
    if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
        return "image/jpeg"
    }
    if (bytes.size >= 4 &&
        bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte()
    ) {
        return "image/png"
    }
    if (bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() &&
        bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() &&
        bytes[11] == 'P'.code.toByte()
    ) {
        return "image/webp"
    }
    if (bytes.size >= 3 &&
        bytes[0] == 'G'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte()
    ) {
        return "image/gif"
    }
    return guessLocalImageMimeType(pathOrUri) ?: "image/png"
}

/**
 * Converts a `file://` URI string into an OS-native filesystem path, decoding UTF-8 percent
 * escapes and normalizing Windows drive-letter prefixes (`/C:/...` -> `C:/...`).
 */
fun fileUriToLocalPath(uri: String): String? {
    if (!uri.startsWith("file://", ignoreCase = true)) return null
    var raw = uri.substring("file://".length)
    if (raw.startsWith("localhost/", ignoreCase = true)) {
        raw = raw.substring("localhost".length)
    }
    val decoded = percentDecodeUtf8(raw)
    if (decoded.isEmpty()) return null
    return if (decoded.length >= 3 && decoded[0] == '/' && decoded[2] == ':') {
        decoded.substring(1)
    } else {
        decoded
    }
}

fun guessLocalImageMimeType(pathOrUri: String): String? {
    val clean = pathOrUri.substringBefore('?').substringBefore('#').lowercase()
    return when {
        clean.endsWith(".jpg") || clean.endsWith(".jpeg") -> "image/jpeg"
        clean.endsWith(".png") -> "image/png"
        clean.endsWith(".webp") -> "image/webp"
        clean.endsWith(".gif") -> "image/gif"
        clean.endsWith(".bmp") -> "image/bmp"
        clean.endsWith(".heic") || clean.endsWith(".heif") -> "image/heif"
        clean.endsWith(".svg") -> "image/svg+xml"
        else -> null
    }
}

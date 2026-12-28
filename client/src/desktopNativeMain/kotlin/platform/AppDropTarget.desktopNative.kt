package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

internal data class DesktopNativeDropPayload(
    val files: List<String>,
    val text: String?,
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun rememberPlatformDropExtractor(
    onCancelHover: () -> Unit,
): PlatformDropExtractor = remember {
    PlatformDropExtractor { event, onResult ->
        val data = event.transferData ?: return@PlatformDropExtractor false
        val items = buildDesktopDroppedItems(
            DesktopNativeDropPayload(files = data.files, text = data.text),
        )
        onResult(items)
        true
    }
}

internal fun buildDesktopDroppedItems(payload: DesktopNativeDropPayload): List<DroppedItem> {
    val results = mutableListOf<DroppedItem>()
    for (rawPath in payload.files) {
        val path = decodeDesktopDroppedPath(rawPath)
        if (path.isNotBlank()) {
            results += desktopPathToDroppedItem(path)
        }
    }
    val rawText = payload.text?.trim().orEmpty()
    if (rawText.isNotEmpty() && results.isEmpty()) {
        results += parseDesktopDroppedText(rawText)
    }
    return results
}

private fun parseDesktopDroppedText(rawText: String): List<DroppedItem> {
    val fileLines = mutableListOf<String>()
    val otherLines = mutableListOf<String>()
    for (line in rawText.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
        if (trimmed.startsWith("file://", ignoreCase = true)) {
            fileLines += decodeDesktopDroppedPath(trimmed)
        } else {
            otherLines += trimmed
        }
    }
    val items = mutableListOf<DroppedItem>()
    for (path in fileLines) {
        if (path.isNotBlank()) items += desktopPathToDroppedItem(path)
    }
    if (otherLines.isNotEmpty()) {
        items += parseDroppedTextItems(otherLines.joinToString("\n"))
    }
    return items
}

private fun desktopPathToDroppedItem(path: String): DroppedItem {
    val fileName = extractDesktopFileName(path)
    if (desktopIsExistingDirectory(path)) {
        return DroppedItem.Unsupported(
            label = fileName,
            reason = "Folders cannot be dropped directly",
        )
    }
    if (!desktopIsExistingRegularFile(path)) {
        return DroppedItem.Unsupported(
            label = fileName,
            reason = "Dropped file could not be found: $fileName",
        )
    }
    return DroppedItem.File(
        fileName = fileName,
        mimeType = guessAudioMimeType(fileName),
        playableUri = nativePathToFileUri(path),
        readBytes = { withContext(Dispatchers.IO) { desktopReadBytes(path) } },
    )
}

private fun extractDesktopFileName(path: String): String {
    val trimmed = path.trimEnd('/', '\\')
    val name = trimmed.substringAfterLast('/').substringAfterLast('\\')
    return name.ifBlank { trimmed.ifBlank { "file" } }
}

@OptIn(ExperimentalNativeApi::class)
internal fun decodeDesktopDroppedPath(raw: String): String {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("file://", ignoreCase = true)) return trimmed
    val stripped = trimmed.substring("file://".length)
    val withoutHost = if (stripped.startsWith("localhost/", ignoreCase = true)) {
        stripped.substring("localhost".length)
    } else {
        stripped
    }
    val decoded = percentDecodeUtf8(withoutHost)
    return if (
        NativePlatform.osFamily == OsFamily.WINDOWS &&
        decoded.length >= 4 &&
        decoded[0] == '/' &&
        decoded[1].isLetter() &&
        decoded[2] == ':'
    ) {
        decoded.substring(1).replace('/', '\\')
    } else {
        decoded
    }
}

internal fun nativePathToFileUri(path: String): String {
    val normalized = path.replace('\\', '/')
    val prefixed = if (normalized.startsWith('/')) normalized else "/$normalized"
    val encoded = buildString(prefixed.length + 16) {
        for (ch in prefixed) {
            when (ch) {
                '%' -> append("%25")
                ' ' -> append("%20")
                '#' -> append("%23")
                '?' -> append("%3F")
                '[' -> append("%5B")
                ']' -> append("%5D")
                else -> append(ch)
            }
        }
    }
    return "file://$encoded"
}

private fun percentDecodeUtf8(input: String): String {
    if ('%' !in input) return input
    val bytes = ByteArray(input.length)
    var byteLen = 0
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        if (ch == '%' && i + 2 < input.length) {
            val hi = input[i + 1].digitToIntOrNull(16)
            val lo = input[i + 2].digitToIntOrNull(16)
            if (hi != null && lo != null) {
                bytes[byteLen++] = ((hi shl 4) or lo).toByte()
                i += 3
                continue
            }
        }
        val utf8 = ch.toString().encodeToByteArray()
        if (byteLen + utf8.size <= bytes.size) {
            utf8.copyInto(bytes, byteLen)
            byteLen += utf8.size
        } else {
            return input
        }
        i++
    }
    return bytes.decodeToString(0, byteLen)
}

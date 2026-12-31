package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalWindowInfo
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DesktopNativeDropPayload(
    val files: List<String>,
    val text: String?,
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun rememberPlatformDropExtractor(
    onCancelHover: () -> Unit,
): PlatformDropExtractor {
    val scope = rememberCoroutineScope()
    val currentOnCancelHover by rememberUpdatedState(onCancelHover)
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused

    LaunchedEffect(isWindowFocused) {
        if (!isWindowFocused) currentOnCancelHover()
    }
    DisposableEffect(Unit) {
        onDispose { currentOnCancelHover() }
    }

    return remember(scope) {
        PlatformDropExtractor { event, onResult ->
            val data = event.transferData ?: return@PlatformDropExtractor false
            val payload = DesktopNativeDropPayload(
                files = data.files.toList(),
                text = data.text,
            )
            scope.launch {
                val items = withContext(Dispatchers.IO) {
                    buildDesktopDroppedItems(payload)
                }
                onResult(items)
            }
            true
        }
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
        localPath = path,
        readBytes = { withContext(Dispatchers.IO) { desktopReadBytes(path) } },
    )
}

private fun extractDesktopFileName(path: String): String {
    val trimmed = path.trimEnd('/', '\\')
    val name = trimmed.substringAfterLast('/').substringAfterLast('\\')
    return name.ifBlank { trimmed.ifBlank { "file" } }
}

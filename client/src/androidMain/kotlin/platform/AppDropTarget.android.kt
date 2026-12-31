package dev.brahmkshatriya.echo.app.platform

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.provider.OpenableColumns
import android.view.DragAndDropPermissions
import android.view.DragEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.platform.LocalContext
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class AndroidClipItemSnapshot(
    val uri: Uri?,
    val text: String?,
    val htmlText: String?,
)

@Composable
internal actual fun rememberPlatformDropExtractor(
    onCancelHover: () -> Unit,
): PlatformDropExtractor {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val permissionHolder = remember { AndroidDropPermissionHolder() }

    DisposableEffect(permissionHolder) {
        onDispose { permissionHolder.release() }
    }

    return remember(context, scope, permissionHolder) {
        PlatformDropExtractor { event, onResult ->
            extractAndroidDrop(context, scope, event, permissionHolder, onResult)
        }
    }
}

private class AndroidDropPermissionHolder {
    private var active: DragAndDropPermissions? = null

    fun replace(next: DragAndDropPermissions?) {
        active?.release()
        active = next
    }

    fun release() {
        active?.release()
        active = null
    }
}

private fun extractAndroidDrop(
    context: Context,
    scope: CoroutineScope,
    event: DragAndDropEvent,
    permissionHolder: AndroidDropPermissionHolder,
    onResult: (List<DroppedItem>) -> Unit,
): Boolean {
    val dragEvent = event.toAndroidDragEvent()
    val clipData = dragEvent.clipData ?: return false

    val snapshots = buildList(clipData.itemCount) {
        for (index in 0 until clipData.itemCount) {
            val item = clipData.getItemAt(index)
            add(
                AndroidClipItemSnapshot(
                    uri = item.uri,
                    text = item.text?.toString(),
                    htmlText = item.htmlText,
                ),
            )
        }
    }
    val hasContentUri = snapshots.any { it.uri?.scheme.equals("content", ignoreCase = true) }
    if (hasContentUri) {
        val permissions = requestDropPermissions(context, dragEvent)
        if (permissions != null) {
            permissionHolder.replace(permissions)
        }
    }

    val appContext = context.applicationContext
    scope.launch {
        val items = withContext(Dispatchers.IO) {
            buildList {
                for (snapshot in snapshots) {
                    addAll(extractClipSnapshot(appContext, snapshot))
                }
            }
        }
        onResult(items)
    }
    return true
}

private fun requestDropPermissions(
    context: Context,
    dragEvent: DragEvent,
): DragAndDropPermissions? {
    val activity = context.findHostingActivity() ?: return null
    return runCatching { activity.requestDragAndDropPermissions(dragEvent) }.getOrNull()
}

private fun Context.findHostingActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun extractClipSnapshot(context: Context, item: AndroidClipItemSnapshot): List<DroppedItem> {
    val uri = item.uri
    if (uri != null) {
        return listOf(extractUriItem(context, uri))
    }
    val text = item.text
    if (!text.isNullOrBlank()) {
        return parseDroppedTextItems(text)
    }
    val htmlText = item.htmlText
    if (!htmlText.isNullOrBlank()) {
        val urls = extractUrlsFromDroppedText(htmlText)
        if (urls.isNotEmpty()) return urls.map(DroppedItem::Link)
    }
    return emptyList()
}

private fun extractUriItem(context: Context, uri: Uri): DroppedItem {
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme != "content" && scheme != "file") {
        return DroppedItem.Link(uri.toString())
    }
    if (scheme == "file") {
        val path = uri.path
        if (path != null && File(path).isDirectory) {
            val label = File(path).name.ifBlank { path }
            return DroppedItem.Unsupported(label, "Folders cannot be dropped directly")
        }
    }

    val fileName = resolveAndroidDisplayName(context, uri)
    val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        ?: guessAudioMimeType(fileName)
    return DroppedItem.File(
        fileName = fileName,
        mimeType = mimeType,
        playableUri = uri.toString(),
        readBytes = { readAndroidUriBytes(context, uri) },
    )
}

private fun resolveAndroidDisplayName(context: Context, uri: Uri): String {
    if (uri.scheme.equals("content", ignoreCase = true)) {
        val queried = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        }.getOrNull()
        if (!queried.isNullOrBlank()) return queried
    }
    val segment = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
    return segment?.takeIf(String::isNotBlank) ?: "dropped_file"
}

private suspend fun readAndroidUriBytes(context: Context, uri: Uri): ByteArray =
    withContext(Dispatchers.IO) {
        val stream = context.contentResolver.openInputStream(uri)
        if (stream != null) {
            return@withContext stream.use { it.readBytes() }
        }
        val filePath = uri.path?.takeIf { uri.scheme.equals("file", ignoreCase = true) }
        if (filePath != null) {
            return@withContext File(filePath).readBytes()
        }
        throw IOException("Unable to open dropped URI: $uri")
    }

@file:OptIn(ExperimentalComposeUiApi::class, ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSItemProvider
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.UIKit.UIDragItem
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

private const val UTI_AUDIO = "public.audio"
private const val UTI_FILE_URL = "public.file-url"
private const val UTI_URL = "public.url"
private const val UTI_UTF8_TEXT = "public.utf8-plain-text"
private const val UTI_PLAIN_TEXT = "public.plain-text"
private const val UTI_DATA = "public.data"

@Composable
internal actual fun rememberPlatformDropExtractor(
    onCancelHover: () -> Unit,
): PlatformDropExtractor = remember {
    PlatformDropExtractor { event, onResult ->
        extractIosDrop(event, onResult)
    }
}

private fun extractIosDrop(
    event: DragAndDropEvent,
    onResult: (List<DroppedItem>) -> Unit,
): Boolean {
    val dragItems = event.items
    if (dragItems.isEmpty()) return false

    val slots = arrayOfNulls<List<DroppedItem>>(dragItems.size)
    var remaining = dragItems.size

    fun completeSlot(index: Int, items: List<DroppedItem>) {
        dispatch_async(dispatch_get_main_queue()) {
            slots[index] = items
            remaining--
            if (remaining == 0) {
                onResult(slots.filterNotNull().flatten())
            }
        }
    }

    dragItems.forEachIndexed { index, dragItem ->
        loadIosDragItem(dragItem) { items -> completeSlot(index, items) }
    }
    return true
}

private fun loadIosDragItem(
    dragItem: UIDragItem,
    onLoaded: (List<DroppedItem>) -> Unit,
) {
    val provider = dragItem.itemProvider
    val suggested = provider.suggestedName

    if (suggested != null && isExtensionPackageFile(suggested)) {
        val typeId = firstMatchingTypeId(provider, listOf(UTI_FILE_URL, UTI_DATA))
            ?: provider.registeredTypeIdentifiers.firstOrNull()?.toString()
        if (typeId != null) {
            loadIosFileRepresentation(provider, typeId, suggested, onLoaded)
            return
        }
    }

    when {
        provider.hasItemConformingToTypeIdentifier(UTI_AUDIO) ->
            loadIosFileRepresentation(provider, UTI_AUDIO, suggested, onLoaded)

        provider.hasItemConformingToTypeIdentifier(UTI_FILE_URL) ->
            loadIosFileRepresentation(provider, UTI_FILE_URL, suggested, onLoaded)

        provider.hasItemConformingToTypeIdentifier(UTI_URL) ->
            loadIosUrlRepresentation(provider, suggested, onLoaded)

        provider.hasItemConformingToTypeIdentifier(UTI_UTF8_TEXT) ->
            loadIosTextRepresentation(provider, UTI_UTF8_TEXT, onLoaded)

        provider.hasItemConformingToTypeIdentifier(UTI_PLAIN_TEXT) ->
            loadIosTextRepresentation(provider, UTI_PLAIN_TEXT, onLoaded)

        provider.hasItemConformingToTypeIdentifier(UTI_DATA) ->
            loadIosFileRepresentation(provider, UTI_DATA, suggested, onLoaded)

        else -> onLoaded(listOf(DroppedItem.Unsupported(suggested ?: "item")))
    }
}

private fun firstMatchingTypeId(provider: NSItemProvider, candidates: List<String>): String? =
    candidates.firstOrNull { provider.hasItemConformingToTypeIdentifier(it) }

private fun loadIosFileRepresentation(
    provider: NSItemProvider,
    typeId: String,
    suggestedName: String?,
    onLoaded: (List<DroppedItem>) -> Unit,
) {
    provider.loadFileRepresentationForTypeIdentifier(typeId) { url, error ->
        if (url == null || error != null) {
            val label = suggestedName ?: "dropped file"
            val reason = error?.localizedDescription ?: "Could not access dropped file"
            onLoaded(listOf(DroppedItem.Unsupported(label, reason)))
            return@loadFileRepresentationForTypeIdentifier
        }
        val copied = copyIosTempFile(url, suggestedName)
        if (copied == null) {
            val label = suggestedName ?: url.lastPathComponent ?: "dropped file"
            onLoaded(listOf(DroppedItem.Unsupported(label, "Could not copy dropped file")))
            return@loadFileRepresentationForTypeIdentifier
        }
        onLoaded(listOf(createIosDroppedFile(copied)))
    }
}

private data class CopiedIosDropFile(
    val displayName: String,
    val destPath: String,
    val destUri: String,
)

private fun createIosDroppedFile(copied: CopiedIosDropFile): DroppedItem.File =
    DroppedItem.File(
        fileName = copied.displayName,
        mimeType = guessAudioMimeType(copied.displayName),
        playableUri = copied.destUri,
        readBytes = { readIosDroppedFileBytes(copied.destPath) },
    )

private suspend fun readIosDroppedFileBytes(destPath: String): ByteArray =
    withContext(Dispatchers.IO) {
        FileSystem.SYSTEM.read(destPath.toPath()) { readByteArray() }
    }

private fun loadIosUrlRepresentation(
    provider: NSItemProvider,
    suggestedName: String?,
    onLoaded: (List<DroppedItem>) -> Unit,
) {
    provider.loadDataRepresentationForTypeIdentifier(UTI_URL) { data, error ->
        if (data == null || error != null) {
            if (provider.hasItemConformingToTypeIdentifier(UTI_UTF8_TEXT)) {
                loadIosTextRepresentation(provider, UTI_UTF8_TEXT, onLoaded)
            } else {
                onLoaded(listOf(DroppedItem.Unsupported(suggestedName ?: "link")))
            }
            return@loadDataRepresentationForTypeIdentifier
        }
        val text = decodeUtf8Data(data)?.trim().orEmpty()
        if (text.startsWith("file://", ignoreCase = true)) {
            loadIosFileRepresentation(provider, UTI_FILE_URL, suggestedName, onLoaded)
        } else {
            onLoaded(parseDroppedTextItems(text))
        }
    }
}

private fun loadIosTextRepresentation(
    provider: NSItemProvider,
    typeId: String,
    onLoaded: (List<DroppedItem>) -> Unit,
) {
    provider.loadDataRepresentationForTypeIdentifier(typeId) { data, _ ->
        val text = data?.let(::decodeUtf8Data)
        onLoaded(parseDroppedTextItems(text))
    }
}

private fun decodeUtf8Data(data: NSData): String? =
    NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()

private fun copyIosTempFile(sourceUrl: NSURL, suggestedName: String?): CopiedIosDropFile? {
    val fileManager = NSFileManager.defaultManager
    val baseDir = "${NSTemporaryDirectory().trimEnd('/')}/echo-drops"
    fileManager.createDirectoryAtPath(
        path = baseDir,
        withIntermediateDirectories = true,
        attributes = null,
        error = null,
    )
    val rawName = suggestedName?.takeIf(String::isNotBlank)
        ?: sourceUrl.lastPathComponent?.takeIf(String::isNotBlank)
        ?: "dropped_file"
    val safeName = rawName.replace('/', '_').replace('\\', '_')
    val uniquePrefix = NSUUID().UUIDString.take(8)
    val destPath = "$baseDir/$uniquePrefix-$safeName"
    val destUrl = NSURL.fileURLWithPath(destPath)
    val copied = fileManager.copyItemAtURL(sourceUrl, toURL = destUrl, error = null)
    if (!copied) return null
    val uri = destUrl.absoluteString ?: "file://$destPath"
    return CopiedIosDropFile(displayName = safeName, destPath = destPath, destUri = uri)
}

package dev.brahmkshatriya.echo.app.platform

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.playback.LocalAudioFile
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.QueueSeed
import dev.brahmkshatriya.echo.app.playback.deriveTitleFromFileName
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import dev.brahmkshatriya.echo.app.playback.isDirectAudioStreamUrl
import dev.brahmkshatriya.echo.app.playback.isPlayableAudioFile
import dev.brahmkshatriya.echo.app.playback.playLocalAudioFiles
import dev.brahmkshatriya.echo.app.playback.urlPathFileName
import dev.brahmkshatriya.echo.app.ui.errors.AppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.report
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_upload_file
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

internal sealed interface DroppedItem {
    data class File(
        val fileName: String,
        val mimeType: String? = null,
        val playableUri: String? = null,
        val readBytes: suspend () -> ByteArray,
    ) : DroppedItem

    data class Link(
        val url: String,
    ) : DroppedItem

    data class Unsupported(
        val label: String,
        val reason: String? = null,
    ) : DroppedItem
}

internal fun interface PlatformDropExtractor {
    /**
     * Extracts dropped items from [event] and invokes [onResult] once resolved.
     * Returns `true` if the drop event was accepted for processing.
     */
    fun extract(event: DragAndDropEvent, onResult: (List<DroppedItem>) -> Unit): Boolean
}

@Composable
internal expect fun rememberPlatformDropExtractor(
    onCancelHover: () -> Unit = {},
): PlatformDropExtractor

private val URL_EXTRACT_REGEX = Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://[^\s"'<>]+""")

internal fun isExtensionPackageFile(fileName: String): Boolean =
    EchoPackageFormat.fromFileName(fileName) != null

internal fun extractUrlsFromDroppedText(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    val results = linkedSetOf<String>()
    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
        for (match in URL_EXTRACT_REGEX.findAll(trimmed)) {
            val cleaned = match.value.trimEnd('.', ',', ';', ')', ']', '!', '"', '\'')
            if (cleaned.isNotBlank() && !cleaned.startsWith("file://", ignoreCase = true)) {
                results += cleaned
            }
        }
    }
    return results.toList()
}

internal fun isExtensionPackageUrl(url: String): Boolean {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
        return false
    }
    val fileName = urlPathFileName(url) ?: return false
    return isExtensionPackageFile(fileName)
}

internal fun parseDroppedTextItems(rawText: String?): List<DroppedItem> {
    val trimmed = rawText?.trim().orEmpty()
    if (trimmed.isEmpty()) return emptyList()
    val urls = extractUrlsFromDroppedText(trimmed)
    if (urls.isNotEmpty()) {
        return urls.map(DroppedItem::Link)
    }
    val preview = trimmed.lineSequence().firstOrNull()?.take(48).orEmpty()
    return listOf(
        DroppedItem.Unsupported(
            label = preview.ifBlank { "text" },
            reason = "Dropped text is not a valid link or file",
        ),
    )
}

@Composable
internal fun AppDropTargetContainer(
    extensionComponent: ExtensionComponent,
    session: PlayerSession,
    errorReporter: AppErrorReporter,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var isDragHovering by remember { mutableStateOf(false) }
    val extractor = rememberPlatformDropExtractor(
        onCancelHover = { isDragHovering = false },
    )
    val currentExtractor by rememberUpdatedState(extractor)
    val currentExtensions by rememberUpdatedState(extensionComponent)
    val currentSession by rememberUpdatedState(session)
    val currentErrorReporter by rememberUpdatedState(errorReporter)

    val target = remember(scope) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                isDragHovering = true
            }

            override fun onExited(event: DragAndDropEvent) {
                isDragHovering = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                isDragHovering = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                isDragHovering = false
                return currentExtractor.extract(event) { items ->
                    dispatchDroppedItems(
                        scope = scope,
                        items = items,
                        extensionComponent = currentExtensions,
                        session = currentSession,
                        errorReporter = currentErrorReporter,
                    )
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .dragAndDropTarget(
                shouldStartDragAndDrop = { true },
                target = target,
            ),
    ) {
        content()
        AppDropOverlay(visible = isDragHovering)
    }
}

@Composable
private fun AppDropOverlay(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.fillMaxSize(),
        enter = fadeIn(motionScheme.fastEffectsSpec()),
        exit = fadeOut(motionScheme.fastEffectsSpec()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_upload_file),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(48.dp),
                )
                Text(
                    text = "Drop to open in Echo",
                    style = typography.titleLarge,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Install extension, play file, or open link",
                    style = typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.75f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

internal fun dispatchDroppedItems(
    scope: CoroutineScope,
    items: List<DroppedItem>,
    extensionComponent: ExtensionComponent,
    session: PlayerSession,
    errorReporter: AppErrorReporter,
) {
    scope.launch {
        handleDroppedItems(
            items = items,
            extensionComponent = extensionComponent,
            session = session,
            errorReporter = errorReporter,
        )
    }
}

private suspend fun handleDroppedItems(
    items: List<DroppedItem>,
    extensionComponent: ExtensionComponent,
    session: PlayerSession,
    errorReporter: AppErrorReporter,
) {
    if (items.isEmpty()) {
        reportDropError(errorReporter, "Nothing could be opened from that drop")
        return
    }

    val extensionFiles = mutableListOf<DroppedItem.File>()
    val audioFiles = mutableListOf<DroppedItem.File>()
    val links = mutableListOf<DroppedItem.Link>()
    val unsupported = mutableListOf<DroppedItem.Unsupported>()

    for (item in items) {
        when (item) {
            is DroppedItem.File -> when {
                isExtensionPackageFile(item.fileName) -> extensionFiles += item
                isPlayableAudioFile(item.fileName, item.mimeType) -> audioFiles += item
                else -> unsupported += DroppedItem.Unsupported(item.fileName)
            }
            is DroppedItem.Link -> links += item
            is DroppedItem.Unsupported -> unsupported += item
        }
    }

    if (extensionFiles.isNotEmpty()) {
        installDroppedExtensions(extensionFiles, extensionComponent, errorReporter)
    }
    if (audioFiles.isNotEmpty()) {
        playDroppedAudioFiles(audioFiles, session, errorReporter)
    }
    for (link in links) {
        handleDroppedLink(link.url, extensionComponent, session, errorReporter)
    }
    if (unsupported.isNotEmpty()) {
        reportUnsupportedDrop(unsupported, errorReporter)
    }
}

private suspend fun installDroppedExtensions(
    files: List<DroppedItem.File>,
    extensionComponent: ExtensionComponent,
    errorReporter: AppErrorReporter,
) {
    val installedNames = mutableListOf<String>()
    for (file in files) {
        val bytes = try {
            file.readBytes()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Throwable) {
            errorReporter.report(
                error = err,
                fallbackMessage = "Could not read ${file.fileName}",
                header = "Extension install failed",
            )
            continue
        }
        extensionComponent.installFromBytes(file.fileName, bytes)
            .onSuccess { loaded -> installedNames += loaded.map { it.name } }
            .onFailure { err ->
                errorReporter.report(
                    error = err,
                    fallbackMessage = "Failed to install ${file.fileName}",
                    header = "Extension install failed",
                )
            }
    }
    if (installedNames.isNotEmpty()) {
        extensionComponent.postMessage("echo", "Installed ${installedNames.distinct().joinToString()}")
    }
}

private fun playDroppedAudioFiles(
    files: List<DroppedItem.File>,
    session: PlayerSession,
    errorReporter: AppErrorReporter,
) {
    val playable = mutableListOf<LocalAudioFile>()
    val unreadable = mutableListOf<String>()
    for (file in files) {
        val uri = file.playableUri?.takeIf(String::isNotBlank)
        if (uri == null) {
            unreadable += file.fileName
            continue
        }
        playable += LocalAudioFile(
            uri = uri,
            fileName = file.fileName,
            mimeType = file.mimeType,
        )
    }
    if (playable.isNotEmpty()) {
        session.playLocalAudioFiles(
            files = playable,
            queueId = "dropped-files",
            multiTitle = "Dropped Files",
        )
    }
    if (unreadable.isNotEmpty()) {
        val label = unreadable.joinToString(", ")
        reportDropError(errorReporter, "Could not access dropped audio file: $label")
    }
}

private suspend fun handleDroppedLink(
    url: String,
    extensionComponent: ExtensionComponent,
    session: PlayerSession,
    errorReporter: AppErrorReporter,
) {
    if (extensionComponent.hasInAppLinkCandidate(url)) {
        openLinkViaExtensions(url, extensionComponent, errorReporter)
        return
    }
    if (isExtensionPackageUrl(url)) {
        extensionComponent.installFromSource(url)
            .onSuccess { loaded ->
                extensionComponent.postMessage("echo", "Installed ${loaded.joinToString { it.name }}")
            }
            .onFailure { err ->
                errorReporter.report(
                    error = err,
                    fallbackMessage = "Failed to install extension from link",
                    header = "Extension install failed",
                )
            }
        return
    }
    if (isDirectAudioStreamUrl(url)) {
        val fileName = urlPathFileName(url) ?: "Audio"
        val media = PlayableMedia(
            id = "dropped-url:$url",
            uri = url,
            title = deriveTitleFromFileName(fileName),
            mimeType = guessAudioMimeType(fileName),
            isStreamResolved = true,
        )
        session.replaceQueue(
            seeds = listOf(QueueSeed(id = "dropped-url", title = media.title, items = listOf(media))),
            startPlaying = true,
        )
        return
    }
    openLinkViaExtensions(url, extensionComponent, errorReporter)
}

private suspend fun openLinkViaExtensions(
    url: String,
    extensionComponent: ExtensionComponent,
    errorReporter: AppErrorReporter,
) {
    extensionComponent.handleIncomingUrl(url, allowFallbackAll = true)
        .onFailure { err ->
            errorReporter.report(
                error = err,
                fallbackMessage = "Could not open link",
                header = "Unsupported link",
            )
        }
}

private fun reportUnsupportedDrop(
    unsupported: List<DroppedItem.Unsupported>,
    errorReporter: AppErrorReporter,
) {
    val first = unsupported.first()
    val message = when (unsupported.size) {
        1 -> first.reason?.takeIf { it.isNotBlank() } ?: "Unsupported file: ${first.label}"
        else -> {
            val names = unsupported.take(3).joinToString(", ") { it.label }
            val extra = if (unsupported.size > 3) " +${unsupported.size - 3} more" else ""
            "Unsupported files: $names$extra"
        }
    }
    reportDropError(errorReporter, message)
}

private fun reportDropError(errorReporter: AppErrorReporter, message: String) {
    errorReporter.report(
        error = IllegalArgumentException(message),
        fallbackMessage = message,
        header = "Cannot open dropped item",
    )
}

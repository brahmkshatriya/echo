@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo

import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.playback.LocalAudioFile
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import dev.brahmkshatriya.echo.app.playback.isPlayableAudioFile
import dev.brahmkshatriya.echo.app.playback.playLocalAudioFiles
import dev.brahmkshatriya.echo.app.ui.AppActivityStatusController
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import kotlin.io.encoding.Base64
import kotlin.js.ExperimentalWasmJsInterop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val MAX_WEB_LAUNCH_FILE_BYTES: Int = 64 * 1024 * 1024

internal fun registerWebLaunchQueueConsumer(
    scope: CoroutineScope,
    extensions: ExtensionComponent,
    playbackBridge: ExtensionPlaybackBridge,
    session: PlayerSession,
    activityStatus: AppActivityStatusController,
) {
    val activeAudioBlobUrls = mutableListOf<String>()
    val pendingAudio = mutableListOf<LocalAudioFile>()

    jsRegisterLaunchQueue(
        maxBytes = MAX_WEB_LAUNCH_FILE_BYTES,
        onExtensionFile = { fileName, base64 ->
            scope.launch {
                val token = activityStatus.beginExtensionInstall(
                    label = fileName,
                    stage = "Installing…",
                    isActive = true,
                )
                val result = try {
                    val bytes = runCatching { Base64.decode(base64) }.getOrNull() ?: return@launch
                    extensions.installFromBytes(fileName, bytes)
                } finally {
                    token.finish()
                }
                result.onFailure { err ->
                    extensions.postMessage("echo", "Install failed: ${err.message ?: fileName}")
                }
            }
        },
        onAudioFile = { fileName, mimeType, blobUrl ->
            pendingAudio += LocalAudioFile(
                uri = blobUrl,
                fileName = fileName,
                mimeType = mimeType.takeIf(String::isNotBlank) ?: guessAudioMimeType(fileName),
            )
        },
        onAudioBatchReady = {
            if (pendingAudio.isNotEmpty()) {
                val batch = pendingAudio.toList()
                pendingAudio.clear()
                for (oldUrl in activeAudioBlobUrls) {
                    jsRevokeLaunchBlobUrl(oldUrl)
                }
                activeAudioBlobUrls.clear()
                activeAudioBlobUrls += batch.map { it.uri }
                scope.launch {
                    playbackBridge.ensureReadyForPlayback()
                    session.playLocalAudioFiles(batch)
                }
            }
        },
        isExtensionName = { name -> EchoPackageFormat.fromFileName(name) != null },
        isAudioFile = { name, mime -> isPlayableAudioFile(name, mime.takeIf(String::isNotBlank)) },
    )
}

@JsFun(
    """(maxBytes, onExtensionFile, onAudioFile, onAudioBatchReady, isExtensionName, isAudioFile) => {
        if (typeof window === 'undefined' || !window.launchQueue || typeof window.launchQueue.setConsumer !== 'function') {
            return;
        }
        window.launchQueue.setConsumer(async (launchParams) => {
            if (!launchParams || !launchParams.files || !launchParams.files.length) return;
            let anyAudio = false;
            for (const handle of launchParams.files) {
                try {
                    const file = await handle.getFile();
                    const name = file.name || 'file';
                    const mime = file.type || '';
                    if (isExtensionName(name)) {
                        const buffer = await file.arrayBuffer();
                        if (buffer.byteLength > maxBytes) continue;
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
                        onExtensionFile(name, btoa(bin));
                    } else if (isAudioFile(name, mime)) {
                        const blobUrl = URL.createObjectURL(file);
                        onAudioFile(name, mime, blobUrl);
                        anyAudio = true;
                    }
                } catch (_) {}
            }
            if (anyAudio) onAudioBatchReady();
        });
    }""",
)
private external fun jsRegisterLaunchQueue(
    maxBytes: Int,
    onExtensionFile: (String, String) -> Unit,
    onAudioFile: (String, String, String) -> Unit,
    onAudioBatchReady: () -> Unit,
    isExtensionName: (String) -> Boolean,
    isAudioFile: (String, String) -> Boolean,
)

@JsFun("(url) => { try { URL.revokeObjectURL(url); } catch (_) {} }")
private external fun jsRevokeLaunchBlobUrl(url: String)

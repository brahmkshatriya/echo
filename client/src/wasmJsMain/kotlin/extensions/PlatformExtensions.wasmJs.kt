@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import dev.brahmkshatriya.echo.app.platform.awaitWasm
import dev.brahmkshatriya.echo.app.platform.jsPickBrowserFiles
import dev.brahmkshatriya.echo.app.platform.jsSaveBrowserBinaryFile
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.host.NativeExtensionLoader
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import kotlin.io.encoding.Base64
import kotlin.js.ExperimentalWasmJsInterop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val MAX_WEB_EXTENSION_FILE_BYTES: Int = 128 * 1024 * 1024
private const val MAX_WEB_JSON_FILE_BYTES: Int = 16 * 1024 * 1024
private const val MAX_WEB_IMAGE_FILE_BYTES: Int = 32 * 1024 * 1024

actual suspend fun discoverSystemExtensionPackages(): List<DiscoveredSystemPackage> = emptyList()

actual fun observeExtensionDirectoryChanges(
    installedPackagesDir: String?,
): Flow<ExtensionChangeScope> = emptyFlow()

actual suspend fun readLocalExtensionFile(path: String): PickedExtensionFile {
    throw UnsupportedOperationException(
        "Reading arbitrary file paths is unsupported in browsers; use Pick File or Install from URL.",
    )
}

actual fun currentHostNativeFormats(): List<EchoPackageFormat> = emptyList()

actual fun createPlatformNativeExtensionLoader(): NativeExtensionLoader? = null

actual fun createPlatformWasmExtensionLoader(): EchoWasmExtensionLoader? = null

@Serializable
private data class WebPickedFilePayload(
    val name: String,
    val b64: String,
)

private suspend fun pickWebFiles(
    accept: String,
    multiple: Boolean,
    maxBytes: Int,
): List<PickedExtensionFile>? {
    val rawJson = jsPickBrowserFiles(accept, multiple, maxBytes)
        .awaitWasm("File picker failed")
        ?.toString()
        ?: return null
    val entries = Json.decodeFromString<List<WebPickedFilePayload>>(rawJson)
    if (entries.isEmpty()) return null
    return entries.map { item ->
        val bytes = if (item.b64.isEmpty()) ByteArray(0) else Base64.decode(item.b64)
        PickedExtensionFile(fileName = item.name, bytes = bytes)
    }
}

@Composable
actual fun rememberExtensionFilePicker(onResult: (Result<List<PickedExtensionFile>>?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        scope.launch {
            val result = try {
                pickWebFiles(accept = "", multiple = true, maxBytes = MAX_WEB_EXTENSION_FILE_BYTES)
                    ?.let { Result.success(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            currentOnResult.value(result)
        }
    }
}

@Composable
actual fun rememberBinaryFileSaver(
    mimeType: String,
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, bytes: ByteArray) -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return { suggestedFileName, bytes ->
        val encoded = if (bytes.isEmpty()) "" else Base64.encode(bytes)
        val result = if (jsSaveBrowserBinaryFile(suggestedFileName, mimeType, encoded)) {
            Result.success(suggestedFileName)
        } else {
            Result.failure(IllegalStateException("Could not save file"))
        }
        currentOnResult.value(result)
    }
}

@Composable
actual fun rememberJsonFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit = rememberWebSingleFilePicker(
    accept = ".json,application/json",
    maxBytes = MAX_WEB_JSON_FILE_BYTES,
    onResult = onResult,
)

@Composable
actual fun rememberImageFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit = rememberWebSingleFilePicker(
    accept = "image/*",
    maxBytes = MAX_WEB_IMAGE_FILE_BYTES,
    onResult = onResult,
)

@Composable
private fun rememberWebSingleFilePicker(
    accept: String,
    maxBytes: Int,
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        scope.launch {
            val result = try {
                pickWebFiles(accept = accept, multiple = false, maxBytes = maxBytes)
                    ?.firstOrNull()
                    ?.let { Result.success(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            currentOnResult.value(result)
        }
    }
}

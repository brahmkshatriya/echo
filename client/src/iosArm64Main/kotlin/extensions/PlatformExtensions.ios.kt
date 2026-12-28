package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.host.NativeExtensionLoader
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.kmpstorage.observeDirectoryChanges
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapNotNull

actual suspend fun discoverSystemExtensionPackages(): List<DiscoveredSystemPackage> = emptyList()

actual fun observeExtensionDirectoryChanges(
    installedPackagesDir: String?,
): Flow<ExtensionChangeScope> {
    val dir = installedPackagesDir?.trim()?.takeIf(String::isNotEmpty) ?: return emptyFlow()
    return observeDirectoryChanges(dir).mapNotNull { change ->
        val entry = change.entryName
        if (entry != null && EchoPackageFormat.fromFileName(entry) == null) {
            null
        } else {
            ExtensionChangeScope.InstalledFiles
        }
    }
}

actual suspend fun readLocalExtensionFile(path: String): PickedExtensionFile {
    throw UnsupportedOperationException(
        "Direct path reads are unavailable on iOS; use document picker or URL installation.",
    )
}

actual fun currentHostNativeFormats(): List<EchoPackageFormat> = emptyList()

actual fun createPlatformNativeExtensionLoader(): NativeExtensionLoader? = null

actual fun createPlatformWasmExtensionLoader(): EchoWasmExtensionLoader? = null

@Composable
actual fun rememberExtensionFilePicker(onResult: (Result<List<PickedExtensionFile>>?) -> Unit): () -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        currentOnResult.value(
            Result.failure(
                UnsupportedOperationException("File picker is not implemented on iOS yet"),
            ),
        )
    }
}

@Composable
actual fun rememberBinaryFileSaver(
    mimeType: String,
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, bytes: ByteArray) -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return { _, _ ->
        currentOnResult.value(
            Result.failure(
                UnsupportedOperationException("File saver is not implemented on iOS yet"),
            ),
        )
    }
}

@Composable
actual fun rememberJsonFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        currentOnResult.value(
            Result.failure(
                UnsupportedOperationException("File picker is not implemented on iOS yet"),
            ),
        )
    }
}

@Composable
actual fun rememberImageFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        currentOnResult.value(
            Result.failure(
                UnsupportedOperationException("Image picker is not implemented on iOS yet"),
            ),
        )
    }
}

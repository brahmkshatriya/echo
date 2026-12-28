package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.host.NativeExtensionLoader
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import kotlinx.coroutines.flow.Flow

/**
 * Package archive discovered from the host OS (e.g., an installed Echo extension APK on Android
 * or a package file placed in an OS system extensions directory on Desktop).
 */
data class DiscoveredSystemPackage(
    val originId: String,
    val displayLocation: String,
    val format: EchoPackageFormat?,
    val archiveBytes: ByteArray?,
    val manifestOverride: EchoManifest? = null,
    val error: String? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is DiscoveredSystemPackage &&
                originId == other.originId &&
                displayLocation == other.displayLocation &&
                format == other.format &&
                archiveBytes.contentEquals(other.archiveBytes) &&
                manifestOverride == other.manifestOverride &&
                error == other.error
            )

    override fun hashCode(): Int {
        var result = originId.hashCode()
        result = 31 * result + displayLocation.hashCode()
        result = 31 * result + format.hashCode()
        result = 31 * result + (archiveBytes?.contentHashCode() ?: 0)
        result = 31 * result + manifestOverride.hashCode()
        result = 31 * result + error.hashCode()
        return result
    }
}

data class PickedExtensionFile(
    val fileName: String,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is PickedExtensionFile && fileName == other.fileName && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()
}

enum class ExtensionChangeScope {
    SystemPackages,
    InstalledFiles,
    All,
}

expect suspend fun discoverSystemExtensionPackages(): List<DiscoveredSystemPackage>

/**
 * Emits OS-driven change events whenever system extension directories/packages or
 * [installedPackagesDir] change on disk, without polling.
 */
expect fun observeExtensionDirectoryChanges(
    installedPackagesDir: String?,
): Flow<ExtensionChangeScope>

expect suspend fun readLocalExtensionFile(path: String): PickedExtensionFile

expect fun currentHostNativeFormats(): List<EchoPackageFormat>

expect fun createPlatformNativeExtensionLoader(): NativeExtensionLoader?

expect fun createPlatformWasmExtensionLoader(): EchoWasmExtensionLoader?

@Composable
expect fun rememberExtensionFilePicker(onResult: (Result<List<PickedExtensionFile>>?) -> Unit): () -> Unit

@Composable
expect fun rememberBinaryFileSaver(
    mimeType: String,
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, bytes: ByteArray) -> Unit

@Composable
fun rememberJsonFileSaver(
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, content: String) -> Unit {
    val binarySaver = rememberBinaryFileSaver(
        mimeType = "application/json",
        onResult = onResult,
    )
    return { suggestedFileName, content ->
        binarySaver(suggestedFileName, content.encodeToByteArray())
    }
}

@Composable
expect fun rememberJsonFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit

@Composable
expect fun rememberImageFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit

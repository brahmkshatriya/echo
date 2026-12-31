package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.LocalFileStat
import dev.brahmkshatriya.echo.host.EchoBundledRuntimeSource
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.Flow

/**
 * Package archive discovered from the host OS (e.g., an installed Echo extension package placed
 * in an OS system extensions directory on Desktop).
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
    val localPath: String? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is PickedExtensionFile &&
                fileName == other.fileName &&
                bytes.contentEquals(other.bytes) &&
                localPath == other.localPath
            )

    override fun hashCode(): Int = 31 * (31 * fileName.hashCode() + bytes.contentHashCode()) + localPath.hashCode()
}

internal data class SystemPackageFileRef(
    val originId: String,
    val filePath: String,
    val format: EchoPackageFormat,
    val stat: LocalFileStat?,
)

enum class ExtensionChangeScope {
    SystemPackages,
    InstalledFiles,
    All,
}

/**
 * Registry allowing `:client` (which bundles Compose resources on Android, iOS, and Web) to supply
 * the default bundled NanoWasm runtime loader without coupling `:core` to Compose resources.
 */
object EchoBundledWasmRuntimeRegistry {
    @Volatile
    var customLoader: (suspend () -> NanoWasmRuntime)? = null

    @Volatile
    var sourceProvider: (() -> EchoBundledRuntimeSource?)? = null
}

/**
 * Registry allowing `:client` (or desktop `echo-core`) to supply bundled built-in `.ewasm`
 * extension archives automatically without duplicating manifests or per-app loaders.
 */
object EchoBundledExtensionsRegistry {
    @Volatile
    var loader: (suspend () -> List<BuiltInExtensionArchive>)? = null
}

expect suspend fun discoverSystemExtensionPackages(): List<DiscoveredSystemPackage>

internal expect suspend fun listSystemExtensionFiles(): List<SystemPackageFileRef>?

/**
 * Emits OS-driven change events whenever system extension directories/packages or
 * [installedPackagesDir] change on disk, without polling.
 */
expect fun observeExtensionDirectoryChanges(
    installedPackagesDir: String?,
): Flow<ExtensionChangeScope>

expect suspend fun readLocalExtensionFile(path: String): PickedExtensionFile

expect fun createPlatformWasmExtensionLoader(): EchoWasmExtensionLoader?

expect fun createPlatformWasmExtensionLoaderForDir(runtimeDir: String?): EchoWasmExtensionLoader?

expect fun defaultBundledRuntimeSource(): EchoBundledRuntimeSource?

expect suspend fun loadDefaultBundledWasmRuntime(): NanoWasmRuntime

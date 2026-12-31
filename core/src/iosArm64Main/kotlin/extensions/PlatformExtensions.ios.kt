package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.host.EchoBundledRuntimeSource
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.kmpstorage.observeDirectoryChanges
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapNotNull

actual suspend fun discoverSystemExtensionPackages(): List<DiscoveredSystemPackage> = emptyList()

internal actual suspend fun listSystemExtensionFiles(): List<SystemPackageFileRef>? = null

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

actual fun createPlatformWasmExtensionLoader(): EchoWasmExtensionLoader? = null

actual fun createPlatformWasmExtensionLoaderForDir(runtimeDir: String?): EchoWasmExtensionLoader? = null

actual fun defaultBundledRuntimeSource(): EchoBundledRuntimeSource? =
    EchoBundledWasmRuntimeRegistry.sourceProvider?.invoke()

actual suspend fun loadDefaultBundledWasmRuntime(): NanoWasmRuntime {
    val loader = EchoBundledWasmRuntimeRegistry.customLoader
        ?: error("iOS bundled NanoWasm runtime loader was not registered")
    return loader()
}

package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.host.EchoBundledRuntimeSource
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

actual suspend fun discoverSystemExtensionPackages(): List<DiscoveredSystemPackage> = emptyList()

internal actual suspend fun listSystemExtensionFiles(): List<SystemPackageFileRef>? = null

actual fun observeExtensionDirectoryChanges(
    installedPackagesDir: String?,
): Flow<ExtensionChangeScope> = emptyFlow()

actual suspend fun readLocalExtensionFile(path: String): PickedExtensionFile {
    throw UnsupportedOperationException(
        "Reading arbitrary file paths is unsupported in browsers; use Pick File or Install from URL.",
    )
}

actual fun createPlatformWasmExtensionLoader(): EchoWasmExtensionLoader? = null

actual fun createPlatformWasmExtensionLoaderForDir(runtimeDir: String?): EchoWasmExtensionLoader? = null

actual fun defaultBundledRuntimeSource(): EchoBundledRuntimeSource? =
    EchoBundledWasmRuntimeRegistry.sourceProvider?.invoke()

actual suspend fun loadDefaultBundledWasmRuntime(): NanoWasmRuntime {
    val loader = EchoBundledWasmRuntimeRegistry.customLoader
        ?: error("Web bundled NanoWasm runtime loader was not registered")
    return loader()
}

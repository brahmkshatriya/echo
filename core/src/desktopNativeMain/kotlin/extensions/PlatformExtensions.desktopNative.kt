@file:OptIn(ExperimentalNativeApi::class)

package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.desktopEnv
import dev.brahmkshatriya.echo.app.platform.desktopExpandHome
import dev.brahmkshatriya.echo.app.platform.desktopIsExistingDirectory
import dev.brahmkshatriya.echo.app.platform.desktopListDirectoryEntries
import dev.brahmkshatriya.echo.app.platform.desktopPathListSeparator
import dev.brahmkshatriya.echo.app.platform.desktopReadBytes
import dev.brahmkshatriya.echo.app.platform.readLocalFileStat
import dev.brahmkshatriya.echo.host.EchoBundledRuntimeSource
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.kmpstorage.observeDirectoryChanges
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext

actual suspend fun discoverSystemExtensionPackages(): List<DiscoveredSystemPackage> =
    withContext(Dispatchers.IO) {
        val directories = systemExtensionDirectories()
        val seenPaths = linkedSetOf<String>()
        val results = mutableListOf<DiscoveredSystemPackage>()
        for (dir in directories) {
            for (fileName in desktopListDirectoryEntries(dir)) {
                val format = EchoPackageFormat.fromFileName(fileName) ?: continue
                val sep = if (dir.endsWith('/') || dir.endsWith('\\')) "" else "/"
                val fullPath = "$dir$sep$fileName"
                if (!seenPaths.add(fullPath)) continue
                if (desktopIsExistingDirectory(fullPath)) continue
                runCatching {
                    val bytes = desktopReadBytes(fullPath)
                    results += DiscoveredSystemPackage(
                        originId = "system:$fullPath",
                        displayLocation = fullPath,
                        format = format,
                        archiveBytes = bytes,
                    )
                }.onFailure { err ->
                    results += DiscoveredSystemPackage(
                        originId = "system:$fullPath",
                        displayLocation = fullPath,
                        format = format,
                        archiveBytes = null,
                        error = err.message ?: "Failed to read system package $fullPath",
                    )
                }
            }
        }
        results
    }

private fun systemExtensionDirectories(): List<String> = buildList {
    desktopEnv("ECHO_SYSTEM_EXTENSIONS_DIR")
        ?.split(desktopPathListSeparator())
        ?.filter { it.isNotBlank() }
        ?.forEach { add(desktopExpandHome(it.trim())) }

    when (NativePlatform.osFamily) {
        OsFamily.WINDOWS -> {
            desktopEnv("ProgramFiles")?.let { add("$it\\Echo\\extensions") }
            desktopEnv("LOCALAPPDATA")?.let { add("$it\\Echo\\system-extensions") }
        }
        OsFamily.MACOSX -> {
            add("/Library/Application Support/Echo/Extensions")
            desktopEnv("HOME")?.let { add("$it/Library/Application Support/Echo/SystemExtensions") }
        }
        else -> {
            add("/usr/lib/echo/extensions")
            add("/usr/local/lib/echo/extensions")
            val dataHome = desktopEnv("XDG_DATA_HOME")?.trimEnd('/')
                ?: desktopEnv("HOME")?.let { "${it.trimEnd('/')}/.local/share" }
            if (dataHome != null) add("$dataHome/echo/system-extensions")
        }
    }
}

private fun normalizeDirPath(path: String): String? {
    val trimmed = path.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed == "/") return "/"
    if (trimmed.length == 3 && trimmed[1] == ':' && (trimmed[2] == '\\' || trimmed[2] == '/')) {
        return trimmed
    }
    return trimmed.trimEnd('/', '\\').ifEmpty { "/" }
}

actual fun observeExtensionDirectoryChanges(
    installedPackagesDir: String?,
): Flow<ExtensionChangeScope> {
    val normalizedInstalled = installedPackagesDir?.let(::normalizeDirPath)
    val systemDirs = systemExtensionDirectories()
        .mapNotNull(::normalizeDirPath)
        .toSet()
    val allDirs = buildSet {
        if (normalizedInstalled != null) add(normalizedInstalled)
        addAll(systemDirs)
    }
    if (allDirs.isEmpty()) return emptyFlow()

    return observeDirectoryChanges(allDirs).mapNotNull { change ->
        val entry = change.entryName
        if (entry != null && EchoPackageFormat.fromFileName(entry) == null) {
            return@mapNotNull null
        }
        val isInstalled = normalizedInstalled != null && change.directory == normalizedInstalled
        val isSystem = change.directory in systemDirs
        when {
            isInstalled && isSystem -> ExtensionChangeScope.All
            isInstalled -> ExtensionChangeScope.InstalledFiles
            isSystem -> ExtensionChangeScope.SystemPackages
            else -> null
        }
    }
}

internal actual suspend fun listSystemExtensionFiles(): List<SystemPackageFileRef>? =
    withContext(Dispatchers.IO) {
        val directories = systemExtensionDirectories()
        val seenPaths = linkedSetOf<String>()
        val results = mutableListOf<SystemPackageFileRef>()
        for (dir in directories) {
            for (fileName in desktopListDirectoryEntries(dir)) {
                val format = EchoPackageFormat.fromFileName(fileName) ?: continue
                val sep = if (dir.endsWith('/') || dir.endsWith('\\')) "" else "/"
                val fullPath = "$dir$sep$fileName"
                if (!seenPaths.add(fullPath)) continue
                if (desktopIsExistingDirectory(fullPath)) continue
                results += SystemPackageFileRef(
                    originId = "system:$fullPath",
                    filePath = fullPath,
                    format = format,
                    stat = readLocalFileStat(fullPath),
                )
            }
        }
        results
    }

actual suspend fun readLocalExtensionFile(path: String): PickedExtensionFile =
    withContext(Dispatchers.IO) {
        val resolved = desktopExpandHome(path.trim())
        val bytes = desktopReadBytes(resolved)
        val name = resolved.substringAfterLast('/').substringAfterLast('\\')
        PickedExtensionFile(fileName = name, bytes = bytes, localPath = resolved)
    }

actual fun createPlatformWasmExtensionLoader(): EchoWasmExtensionLoader? {
    val dir = resolveDesktopWasmRuntimeDir() ?: return null
    return DesktopWasmWorkerLoader(dir)
}

actual fun createPlatformWasmExtensionLoaderForDir(runtimeDir: String?): EchoWasmExtensionLoader? {
    val dir = runtimeDir?.trim()?.takeIf { it.isNotEmpty() && desktopIsExistingDirectory(it) } ?: return null
    return DesktopWasmWorkerLoader(dir)
}

actual fun defaultBundledRuntimeSource(): EchoBundledRuntimeSource? =
    createDesktopBundledRuntimeSource()

actual suspend fun loadDefaultBundledWasmRuntime(): NanoWasmRuntime =
    loadDesktopWasmRuntimeFromDir()

@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import dev.brahmkshatriya.echo.app.platform.desktopEnv
import dev.brahmkshatriya.echo.app.platform.desktopExpandHome
import dev.brahmkshatriya.echo.app.platform.desktopHomeDir
import dev.brahmkshatriya.echo.app.platform.desktopIsExistingDirectory
import dev.brahmkshatriya.echo.app.platform.desktopListDirectoryEntries
import dev.brahmkshatriya.echo.app.platform.desktopPathListSeparator
import dev.brahmkshatriya.echo.app.platform.desktopReadBytes
import dev.brahmkshatriya.echo.app.platform.desktopWriteBytesAtomic
import dev.brahmkshatriya.echo.host.NativeExtensionLoader
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.kmpstorage.observeDirectoryChanges
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.get
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sdl3.SDL_ShowOpenFileDialog
import sdl3.SDL_ShowSaveFileDialog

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

actual suspend fun readLocalExtensionFile(path: String): PickedExtensionFile =
    withContext(Dispatchers.IO) {
        val resolved = desktopExpandHome(path.trim())
        val bytes = desktopReadBytes(resolved)
        val name = resolved.substringAfterLast('/').substringAfterLast('\\')
        PickedExtensionFile(fileName = name, bytes = bytes)
    }

actual fun currentHostNativeFormats(): List<EchoPackageFormat> = when (NativePlatform.osFamily) {
    OsFamily.LINUX -> listOf(EchoPackageFormat.Linux)
    OsFamily.WINDOWS -> listOf(EchoPackageFormat.Windows)
    OsFamily.MACOSX -> listOf(EchoPackageFormat.MacOS)
    else -> emptyList()
}

actual fun createPlatformNativeExtensionLoader(): NativeExtensionLoader? =
    DesktopNativeExtensionLoader()

private class DesktopDialogRequest(
    val deferred: CompletableDeferred<List<String>>,
)

private val fileDialogCallback = staticCFunction {
        userdata: COpaquePointer?,
        fileList: CPointer<CPointerVar<ByteVar>>?,
        _: Int,
    ->
    val ref = userdata?.asStableRef<DesktopDialogRequest>() ?: return@staticCFunction
    val req = ref.get()
    val paths = buildList {
        if (fileList != null) {
            var idx = 0
            while (true) {
                val ptr = fileList[idx] ?: break
                val path = ptr.toKString()
                if (path.isNotBlank()) add(path)
                idx++
            }
        }
    }
    ref.dispose()
    req.deferred.complete(paths)
}

private suspend fun awaitDesktopFileDialog(
    save: Boolean,
    allowMany: Boolean = false,
    defaultLocation: String? = desktopHomeDir(),
): List<String> {
    val deferred = CompletableDeferred<List<String>>()
    val reqRef = StableRef.create(DesktopDialogRequest(deferred))
    try {
        if (save) {
            SDL_ShowSaveFileDialog(
                fileDialogCallback,
                reqRef.asCPointer(),
                null,
                null,
                0,
                defaultLocation,
            )
        } else {
            SDL_ShowOpenFileDialog(
                fileDialogCallback,
                reqRef.asCPointer(),
                null,
                null,
                0,
                defaultLocation,
                allowMany,
            )
        }
    } catch (e: Throwable) {
        reqRef.dispose()
        throw e
    }
    return deferred.await()
}

@Composable
actual fun rememberExtensionFilePicker(onResult: (Result<List<PickedExtensionFile>>?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        scope.launch {
            val pickedPaths = awaitDesktopFileDialog(save = false, allowMany = true)
            if (pickedPaths.isEmpty()) {
                currentOnResult.value(null)
            } else {
                val result = try {
                    Result.success(pickedPaths.map { readLocalExtensionFile(it) })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }
                currentOnResult.value(result)
            }
        }
    }
}

private suspend fun writeDesktopBinaryFile(targetPath: String, bytes: ByteArray): String =
    withContext(Dispatchers.IO) {
        desktopWriteBytesAtomic(targetPath, bytes)
        targetPath.substringAfterLast('/').substringAfterLast('\\')
    }

@Composable
actual fun rememberBinaryFileSaver(
    mimeType: String,
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, bytes: ByteArray) -> Unit {
    val scope = rememberCoroutineScope()
    val currentOnResult = rememberUpdatedState(onResult)
    return { suggestedFileName, bytes ->
        val defaultLocation = desktopHomeDir()?.let { "${it.trimEnd('/', '\\')}/$suggestedFileName" }
            ?: suggestedFileName
        scope.launch {
            val targetPath = awaitDesktopFileDialog(save = true, defaultLocation = defaultLocation).firstOrNull()
            if (targetPath == null) {
                currentOnResult.value(null)
            } else {
                val result = try {
                    Result.success(writeDesktopBinaryFile(targetPath, bytes))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }
                currentOnResult.value(result)
            }
        }
    }
}

@Composable
actual fun rememberJsonFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit = rememberSingleDesktopFilePicker(onResult)

@Composable
actual fun rememberImageFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit = rememberSingleDesktopFilePicker(onResult)

@Composable
private fun rememberSingleDesktopFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        scope.launch {
            val pickedPath = awaitDesktopFileDialog(save = false, allowMany = false).firstOrNull()
            if (pickedPath == null) {
                currentOnResult.value(null)
            } else {
                val result = try {
                    Result.success(readLocalExtensionFile(pickedPath))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }
                currentOnResult.value(result)
            }
        }
    }
}

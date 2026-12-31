@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class, ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import dev.brahmkshatriya.echo.app.platform.desktopHomeDir
import dev.brahmkshatriya.echo.app.platform.desktopWriteBytesAtomic
import dev.brahmkshatriya.echo.app.platform.findActiveDesktopSdlWindow
import dev.brahmkshatriya.echo.app.ui.LocalDesktopUnmountGuard
import dev.brahmkshatriya.echo.app.ui.withUnmountBlockedOrRun
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlinx.cinterop.Arena
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sdl3.SDL_DialogFileFilter
import sdl3.SDL_ShowOpenFileDialog
import sdl3.SDL_ShowOpenFolderDialog
import sdl3.SDL_ShowSaveFileDialog

internal data class DesktopDialogFilter(
    val name: String,
    val pattern: String,
)

internal fun extensionFileDialogFilters(): List<DesktopDialogFilter> = listOf(
    DesktopDialogFilter("Echo Extensions", "${EchoPackageFormat.Wasm.fileExtension};zip"),
    DesktopDialogFilter("All files", "*"),
)

internal fun saveFileDialogFilters(
    suggestedFileName: String,
    mimeType: String,
): List<DesktopDialogFilter> {
    val ext = suggestedFileName.substringAfterLast('.', "").lowercase()
        .takeIf { it.isNotEmpty() && it != suggestedFileName.lowercase() && it.all { ch -> ch.isLetterOrDigit() } }
    val primary = when {
        ext == "json" || mimeType.equals("application/json", ignoreCase = true) ->
            DesktopDialogFilter("JSON files", "json")
        ext == "zip" || mimeType.equals("application/zip", ignoreCase = true) ->
            DesktopDialogFilter("ZIP archives", "zip")
        ext != null -> DesktopDialogFilter("${ext.uppercase()} files", ext)
        else -> null
    }
    return listOfNotNull(primary, DesktopDialogFilter("All files", "*"))
}

private val ZipFileDialogFilters = listOf(
    DesktopDialogFilter("Backup archives", "zip"),
    DesktopDialogFilter("All files", "*"),
)

private val ImageFileDialogFilters = listOf(
    DesktopDialogFilter("Images", "png;jpg;jpeg;webp;gif;bmp;avif"),
    DesktopDialogFilter("All files", "*"),
)

private fun defaultOpenDialogDirectory(): String? {
    val home = desktopHomeDir()?.takeIf(String::isNotBlank) ?: return null
    val sep = if (NativePlatform.osFamily == OsFamily.WINDOWS) '\\' else '/'
    return if (home.endsWith('/') || home.endsWith('\\')) home else "$home$sep"
}

private class DesktopDialogRequest(
    val deferred: CompletableDeferred<List<String>>,
    val arena: Arena,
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
    req.arena.clear()
    ref.dispose()
    req.deferred.complete(paths)
}

private val desktopDialogInFlight = AtomicBoolean(false)

/**
 * Opens the native OS folder chooser via SDL3 (`SDL_ShowOpenFolderDialog`, backed by the XDG
 * Desktop Portal on Linux, IFileDialog on Windows, and NSOpenPanel on macOS).
 */
suspend fun awaitDesktopFolderDialog(
    defaultLocation: String? = defaultOpenDialogDirectory(),
    allowMany: Boolean = false,
): List<String> {
    if (!desktopDialogInFlight.compareAndSet(expectedValue = false, newValue = true)) {
        return emptyList()
    }
    val deferred = CompletableDeferred<List<String>>()
    val arena = Arena()
    val reqRef = StableRef.create(DesktopDialogRequest(deferred, arena))
    try {
        try {
            SDL_ShowOpenFolderDialog(
                fileDialogCallback,
                reqRef.asCPointer(),
                findActiveDesktopSdlWindow(),
                defaultLocation?.takeIf(String::isNotBlank) ?: defaultOpenDialogDirectory(),
                allowMany,
            )
        } catch (e: Throwable) {
            arena.clear()
            reqRef.dispose()
            throw e
        }
        return deferred.await()
    } finally {
        desktopDialogInFlight.store(false)
    }
}

private suspend fun awaitDesktopFileDialog(
    save: Boolean,
    allowMany: Boolean = false,
    defaultLocation: String? = defaultOpenDialogDirectory(),
    filters: List<DesktopDialogFilter> = emptyList(),
): List<String> {
    if (!desktopDialogInFlight.compareAndSet(expectedValue = false, newValue = true)) {
        return emptyList()
    }
    val deferred = CompletableDeferred<List<String>>()
    val arena = Arena()
    val reqRef = StableRef.create(DesktopDialogRequest(deferred, arena))
    try {
        try {
            // SDL3 requires the filters array and its strings to remain valid until the callback runs.
            val nativeFilters = if (filters.isEmpty()) {
                null
            } else {
                arena.allocArray<SDL_DialogFileFilter>(filters.size).also { array ->
                    filters.forEachIndexed { index, filter ->
                        array[index].name = filter.name.cstr.getPointer(arena)
                        array[index].pattern = filter.pattern.cstr.getPointer(arena)
                    }
                }
            }
            val parentWindow = findActiveDesktopSdlWindow()
            if (save) {
                SDL_ShowSaveFileDialog(
                    fileDialogCallback,
                    reqRef.asCPointer(),
                    parentWindow,
                    nativeFilters,
                    filters.size,
                    defaultLocation,
                )
            } else {
                SDL_ShowOpenFileDialog(
                    fileDialogCallback,
                    reqRef.asCPointer(),
                    parentWindow,
                    nativeFilters,
                    filters.size,
                    defaultLocation,
                    allowMany,
                )
            }
        } catch (e: Throwable) {
            arena.clear()
            reqRef.dispose()
            throw e
        }
        return deferred.await()
    } finally {
        desktopDialogInFlight.store(false)
    }
}

@Composable
actual fun rememberExtensionFilePicker(onResult: (Result<List<PickedExtensionFile>>?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val unmountGuard = LocalDesktopUnmountGuard.current
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        if (!desktopDialogInFlight.load()) {
            scope.launch {
                val outcome = unmountGuard.withUnmountBlockedOrRun { runDesktopExtensionFilePick() }
                currentOnResult.value(outcome)
            }
        }
    }
}

private suspend fun runDesktopExtensionFilePick(): Result<List<PickedExtensionFile>>? {
    val pickedPaths = awaitDesktopFileDialog(
        save = false,
        allowMany = true,
        filters = extensionFileDialogFilters(),
    )
    if (pickedPaths.isEmpty()) return null
    return try {
        Result.success(pickedPaths.map { readLocalExtensionFile(it) })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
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
    val unmountGuard = LocalDesktopUnmountGuard.current
    val currentOnResult = rememberUpdatedState(onResult)
    return { suggestedFileName, bytes ->
        if (!desktopDialogInFlight.load()) {
            val sep = if (NativePlatform.osFamily == OsFamily.WINDOWS) '\\' else '/'
            val defaultLocation = desktopHomeDir()?.let { "${it.trimEnd('/', '\\')}$sep$suggestedFileName" }
                ?: suggestedFileName
            val filters = saveFileDialogFilters(suggestedFileName, mimeType)
            scope.launch {
                val outcome = unmountGuard.withUnmountBlockedOrRun {
                    runDesktopBinarySave(defaultLocation, filters, bytes)
                }
                currentOnResult.value(outcome)
            }
        }
    }
}

private suspend fun runDesktopBinarySave(
    defaultLocation: String,
    filters: List<DesktopDialogFilter>,
    bytes: ByteArray,
): Result<String>? {
    val targetPath = awaitDesktopFileDialog(
        save = true,
        defaultLocation = defaultLocation,
        filters = filters,
    ).firstOrNull() ?: return null
    return try {
        Result.success(writeDesktopBinaryFile(targetPath, bytes))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
}

@Composable
actual fun rememberZipFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit = rememberSingleDesktopFilePicker(
    filters = ZipFileDialogFilters,
    onResult = onResult,
)

@Composable
actual fun rememberImageFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit = rememberSingleDesktopFilePicker(
    filters = ImageFileDialogFilters,
    onResult = onResult,
)

@Composable
private fun rememberSingleDesktopFilePicker(
    filters: List<DesktopDialogFilter>,
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val unmountGuard = LocalDesktopUnmountGuard.current
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        if (!desktopDialogInFlight.load()) {
            scope.launch {
                val outcome = unmountGuard.withUnmountBlockedOrRun { runDesktopSingleFilePick(filters) }
                currentOnResult.value(outcome)
            }
        }
    }
}

private suspend fun runDesktopSingleFilePick(
    filters: List<DesktopDialogFilter>,
): Result<PickedExtensionFile>? {
    val pickedPath = awaitDesktopFileDialog(
        save = false,
        allowMany = false,
        filters = filters,
    ).firstOrNull() ?: return null
    return try {
        Result.success(readLocalExtensionFile(pickedPath))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
}

@file:OptIn(ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.offline.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.source.NativeLocalMusicSource
import dev.brahmkshatriya.echo.runCatchingNonCancellation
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.posix.getenv
import sdl3.SDL_ShowOpenFolderDialog

private val desktopFolderPickerScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

private class FolderDialogRequest(
    val deferred: CompletableDeferred<List<String>>,
)

private val folderDialogCallback = staticCFunction<
    COpaquePointer?,
    CPointer<CPointerVar<ByteVar>>?,
    Int,
    Unit,
    > { userdata, filelist, _ ->
    val reqRef = userdata?.asStableRef<FolderDialogRequest>() ?: return@staticCFunction
    val req = reqRef.get()
    reqRef.dispose()
    val picked = mutableListOf<String>()
    if (filelist != null) {
        var idx = 0
        while (true) {
            val pathPtr = filelist[idx] ?: break
            picked += pathPtr.toKString()
            idx++
        }
    }
    req.deferred.complete(picked)
}

@Composable
internal actual fun rememberMusicFolderPicker(
    onResult: (Result<MusicRoot>?) -> Unit,
): () -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    val isActive = remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        isActive.value = true
        onDispose { isActive.value = false }
    }
    return picker@{
        val deferred = CompletableDeferred<List<String>>()
        val reqRef = StableRef.create(FolderDialogRequest(deferred))
        val home = getenv("HOME")?.toKString() ?: getenv("USERPROFILE")?.toKString()
        val launched = runCatchingNonCancellation {
            SDL_ShowOpenFolderDialog(
                folderDialogCallback,
                reqRef.asCPointer(),
                null,
                home,
                allow_many = false,
            )
        }
        val launchErr = launched.exceptionOrNull()
        if (launchErr != null) {
            reqRef.dispose()
            if (isActive.value) currentOnResult.value(Result.failure(launchErr))
            return@picker
        }
        desktopFolderPickerScope.launch {
            val pickedPath = deferred.await().firstOrNull()
            if (!isActive.value) return@launch
            if (pickedPath == null) {
                currentOnResult.value(null)
            } else {
                val result = runCatchingNonCancellation {
                    NativeLocalMusicSource.rootForPath(pickedPath)
                }
                if (isActive.value) currentOnResult.value(result)
            }
        }
    }
}

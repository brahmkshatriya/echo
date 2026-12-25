package dev.brahmkshatriya.echo.offline.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.source.NativeLocalMusicSource
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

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
    return {
        if (isActive.value) {
            val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
                .firstOrNull() as? String
            if (!docs.isNullOrBlank()) {
                currentOnResult.value(
                    Result.success(NativeLocalMusicSource.rootForPath(docs, labelOverride = "Documents")),
                )
            } else {
                currentOnResult.value(
                    Result.failure(IllegalStateException("Could not locate Echo's Documents folder on iOS")),
                )
            }
        }
    }
}

package dev.brahmkshatriya.echo.offline.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.source.WebFsaaLocalMusicSource
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val webFolderPickerScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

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
        // UNDISPATCHED invokes window.showDirectoryPicker synchronously inside the click gesture.
        webFolderPickerScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val outcome = runCatchingNonCancellation {
                WebFsaaLocalMusicSource().pickFolder()
            }
            if (!isActive.value) return@launch
            val mapped = outcome.fold(
                onSuccess = { picked -> picked?.let { Result.success(it) } },
                onFailure = { err -> Result.failure(err) },
            )
            currentOnResult.value(mapped)
        }
    }
}

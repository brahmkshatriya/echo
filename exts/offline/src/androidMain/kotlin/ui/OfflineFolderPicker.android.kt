package dev.brahmkshatriya.echo.offline.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.source.OfflineAndroid
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val androidFolderPickerScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

@Composable
internal actual fun rememberMusicFolderPicker(
    onResult: (Result<MusicRoot>?) -> Unit,
): () -> Unit {
    val appContext = LocalContext.current.applicationContext
    val currentOnResult = rememberUpdatedState(onResult)
    val isActive = remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        isActive.value = true
        onDispose { isActive.value = false }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri == null) {
            if (isActive.value) currentOnResult.value(null)
            return@rememberLauncherForActivityResult
        }
        androidFolderPickerScope.launch {
            val result = runCatchingNonCancellation {
                withContext(Dispatchers.IO) {
                    OfflineAndroid.registerPickedTreeUri(appContext, treeUri)
                }
            }
            if (isActive.value) currentOnResult.value(result)
        }
    }
    return { launcher.launch(null) }
}

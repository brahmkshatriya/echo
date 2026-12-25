package dev.brahmkshatriya.echo.offline.ui

import androidx.compose.runtime.Composable
import dev.brahmkshatriya.echo.offline.MusicRoot

@Composable
internal expect fun rememberMusicFolderPicker(
    onResult: (Result<MusicRoot>?) -> Unit,
): () -> Unit

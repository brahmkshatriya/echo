package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable

@Composable
expect fun rememberExtensionFilePicker(onResult: (Result<List<PickedExtensionFile>>?) -> Unit): () -> Unit

@Composable
expect fun rememberBinaryFileSaver(
    mimeType: String,
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, bytes: ByteArray) -> Unit

@Composable
fun rememberZipFileSaver(
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, bytes: ByteArray) -> Unit =
    rememberBinaryFileSaver(
        mimeType = "application/zip",
        onResult = onResult,
    )

@Composable
expect fun rememberZipFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit

@Composable
expect fun rememberImageFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit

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
fun rememberJsonFileSaver(
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, content: String) -> Unit {
    val binarySaver = rememberBinaryFileSaver(
        mimeType = "application/json",
        onResult = onResult,
    )
    return { suggestedFileName, content ->
        binarySaver(suggestedFileName, content.encodeToByteArray())
    }
}

@Composable
expect fun rememberJsonFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit

@Composable
expect fun rememberImageFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit

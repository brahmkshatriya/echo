package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import dev.brahmkshatriya.echo.host.EchoBundledRuntimeSource
import dev.brahmkshatriya.nanowasm.loadNanoWasmRuntime
import echo.client.generated.resources.Res

internal fun registerIosBundledWasmRuntimeLoader() {
    registerComposeBundledExtensionsLoader()
    if (EchoBundledWasmRuntimeRegistry.sourceProvider == null) {
        val source = object : EchoBundledRuntimeSource {
            override suspend fun readManifestText(): String =
                Res.readBytes("files/wasm/runtime.tsv").decodeToString()

            override suspend fun readModuleBytes(fileName: String): ByteArray =
                Res.readBytes("files/wasm/$fileName")
        }
        EchoBundledWasmRuntimeRegistry.sourceProvider = { source }
        if (EchoBundledWasmRuntimeRegistry.customLoader == null) {
            EchoBundledWasmRuntimeRegistry.customLoader = {
                val manifestText = source.readManifestText()
                loadNanoWasmRuntime(manifestText) { fileName ->
                    source.readModuleBytes(fileName)
                }
            }
        }
    }
}

@Composable
actual fun rememberExtensionFilePicker(onResult: (Result<List<PickedExtensionFile>>?) -> Unit): () -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        currentOnResult.value(
            Result.failure(
                UnsupportedOperationException("File picker is not implemented on iOS yet"),
            ),
        )
    }
}

@Composable
actual fun rememberBinaryFileSaver(
    mimeType: String,
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, bytes: ByteArray) -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return { _, _ ->
        currentOnResult.value(
            Result.failure(
                UnsupportedOperationException("File saver is not implemented on iOS yet"),
            ),
        )
    }
}

@Composable
actual fun rememberJsonFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        currentOnResult.value(
            Result.failure(
                UnsupportedOperationException("File picker is not implemented on iOS yet"),
            ),
        )
    }
}

@Composable
actual fun rememberImageFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    return {
        currentOnResult.value(
            Result.failure(
                UnsupportedOperationException("Image picker is not implemented on iOS yet"),
            ),
        )
    }
}

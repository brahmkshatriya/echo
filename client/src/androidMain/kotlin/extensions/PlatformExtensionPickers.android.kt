package dev.brahmkshatriya.echo.app.extensions

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.brahmkshatriya.echo.app.platform.readFileBounded
import dev.brahmkshatriya.echo.app.platform.readStreamBounded
import dev.brahmkshatriya.echo.host.EchoBundledRuntimeSource
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import dev.brahmkshatriya.nanowasm.NanoWasmRuntimeModule
import dev.brahmkshatriya.nanowasm.parseNanoWasmRuntimeManifest
import echo.client.generated.resources.Res
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_ANDROID_PICKED_BACKUP_BYTES: Int = 128 * 1024 * 1024
private const val MAX_ANDROID_PICKED_IMAGE_BYTES: Int = 32 * 1024 * 1024

internal fun registerAndroidBundledWasmRuntimeLoader() {
    registerComposeBundledExtensionsLoader()
    if (EchoBundledWasmRuntimeRegistry.sourceProvider != null) return
    val source = object : EchoBundledRuntimeSource {
        override suspend fun readManifestText(): String = withContext(Dispatchers.IO) {
            Res.readBytes("files/wasm/runtime.tsv").decodeToString()
        }

        override suspend fun readModuleBytes(fileName: String): ByteArray = withContext(Dispatchers.IO) {
            Res.readBytes("files/wasm/$fileName")
        }

        override suspend fun loadRuntime(): NanoWasmRuntime = loadAndroidRuntimeParallel(readManifestText())
    }
    EchoBundledWasmRuntimeRegistry.sourceProvider = { source }
    if (EchoBundledWasmRuntimeRegistry.customLoader == null) {
        EchoBundledWasmRuntimeRegistry.customLoader = { source.loadRuntime() }
    }
}

private suspend fun loadAndroidRuntimeParallel(manifestText: String): NanoWasmRuntime {
    val entries = parseNanoWasmRuntimeManifest(manifestText)
    val modules = coroutineScope {
        entries.map { entry ->
            async(Dispatchers.IO) {
                NanoWasmRuntimeModule(entry.moduleName, Res.readBytes("files/wasm/${entry.fileName}"))
            }
        }.awaitAll()
    }
    return NanoWasmRuntime(modules)
}

private val pendingBinarySaves = ConcurrentHashMap<String, Pair<String, ByteArray>>()

fun readAndroidUriBytesBounded(
    context: Context,
    uri: Uri,
    maxBytes: Int = MAX_ANDROID_EXTENSION_FILE_BYTES,
    label: String = "file",
): ByteArray {
    if (uri.scheme == "file") {
        val path = requireNotNull(uri.path) { "Missing file path" }
        val file = File(path)
        require(file.isFile) { "File not found: $path" }
        return readFileBounded(file, maxBytes)
            ?: error("Selected $label exceeds ${maxBytes / (1024 * 1024)} MiB limit")
    }
    val stream = context.contentResolver.openInputStream(uri)
        ?: error("Could not open selected $label")
    return stream.use { readStreamBounded(it, maxBytes) }
        ?: error("Selected $label exceeds ${maxBytes / (1024 * 1024)} MiB limit")
}

private fun readPickedDocument(
    context: Context,
    uri: Uri,
    fallbackName: String,
    errorLabel: String,
    maxBytes: Int,
): PickedExtensionFile {
    val name = resolveAndroidDisplayName(context, uri, fallback = fallbackName) ?: fallbackName
    val bytes = readAndroidUriBytesBounded(
        context = context,
        uri = uri,
        maxBytes = maxBytes,
        label = "$errorLabel file ($name)",
    )
    return PickedExtensionFile(fileName = name, bytes = bytes)
}

@Composable
actual fun rememberExtensionFilePicker(onResult: (Result<List<PickedExtensionFile>>?) -> Unit): () -> Unit {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val currentOnResult = rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) {
            currentOnResult.value(null)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val result = try {
                val picked = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        readPickedDocument(
                            context = appContext,
                            uri = uri,
                            fallbackName = "extension.ewasm",
                            errorLabel = "extension",
                            maxBytes = MAX_ANDROID_EXTENSION_FILE_BYTES,
                        )
                    }
                }
                Result.success(picked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            currentOnResult.value(result)
        }
    }
    return { launcher.launch(arrayOf("*/*")) }
}

private tailrec fun Context.findHostingActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostingActivity()
    else -> null
}

@Composable
actual fun rememberBinaryFileSaver(
    mimeType: String,
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, bytes: ByteArray) -> Unit {
    val localContext = LocalContext.current
    val appContext = localContext.applicationContext
    val hostingActivity = localContext.findHostingActivity()
    val scope = rememberCoroutineScope()
    val currentOnResult = rememberUpdatedState(onResult)
    var pendingSaveToken by rememberSaveable { mutableStateOf<String?>(null) }
    val currentPendingSaveToken = rememberUpdatedState(pendingSaveToken)
    DisposableEffect(hostingActivity) {
        onDispose {
            if (hostingActivity?.isChangingConfigurations != true) {
                currentPendingSaveToken.value?.let(pendingBinarySaves::remove)
            }
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType)) { uri ->
        val token = pendingSaveToken
        pendingSaveToken = null
        val pending = token?.let { pendingBinarySaves.remove(it) }
        if (uri == null) {
            currentOnResult.value(null)
            return@rememberLauncherForActivityResult
        }
        if (pending == null) {
            currentOnResult.value(
                Result.failure(
                    IllegalStateException("Save payload was unavailable after returning from the file dialog. Please try again."),
                ),
            )
            return@rememberLauncherForActivityResult
        }
        val [suggestedName, bytes] = pending
        scope.launch {
            val result = try {
                val savedName = withContext(Dispatchers.IO) {
                    val stream = runCatching { appContext.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
                        ?: appContext.contentResolver.openOutputStream(uri)
                        ?: error("Could not open destination file for writing")
                    stream.use { out ->
                        out.write(bytes)
                        out.flush()
                    }
                    resolveAndroidDisplayName(appContext, uri, fallback = suggestedName) ?: suggestedName
                }
                Result.success(savedName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            currentOnResult.value(result)
        }
    }
    return { suggestedFileName, bytes ->
        pendingSaveToken?.let { pendingBinarySaves.remove(it) }
        val token = UUID.randomUUID().toString()
        pendingBinarySaves[token] = suggestedFileName to bytes
        pendingSaveToken = token
        launcher.launch(suggestedFileName)
    }
}

@Composable
actual fun rememberZipFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit = rememberSingleDocumentPicker(
    mimeTypes = arrayOf("application/zip", "application/octet-stream", "*/*"),
    fallbackName = "backup.zip",
    errorLabel = "backup ZIP",
    maxBytes = MAX_ANDROID_PICKED_BACKUP_BYTES,
    onResult = onResult,
)

@Composable
actual fun rememberImageFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit = rememberSingleDocumentPicker(
    mimeTypes = arrayOf("image/*"),
    fallbackName = "theme-image.png",
    errorLabel = "image",
    maxBytes = MAX_ANDROID_PICKED_IMAGE_BYTES,
    onResult = onResult,
)

@Composable
private fun rememberSingleDocumentPicker(
    mimeTypes: Array<String>,
    fallbackName: String,
    errorLabel: String,
    maxBytes: Int,
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val currentOnResult = rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            currentOnResult.value(null)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val result = try {
                val picked = withContext(Dispatchers.IO) {
                    readPickedDocument(
                        context = appContext,
                        uri = uri,
                        fallbackName = fallbackName,
                        errorLabel = errorLabel,
                        maxBytes = maxBytes,
                    )
                }
                Result.success(picked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            currentOnResult.value(result)
        }
    }
    return { launcher.launch(mimeTypes) }
}

fun resolveAndroidDisplayName(
    context: Context,
    uri: Uri,
    fallback: String? = "extension.ewasm",
): String? {
    if (uri.scheme == "file") {
        return uri.path?.let { File(it).name }?.takeIf(String::isNotBlank) ?: fallback
    }
    val resolved = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.takeIf(String::isNotBlank) else null
                } else {
                    null
                }
            }
    }.getOrNull()
    return resolved ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank) ?: fallback
}

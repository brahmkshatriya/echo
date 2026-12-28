package dev.brahmkshatriya.echo.app.extensions

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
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
import androidx.core.content.ContextCompat
import dev.brahmkshatriya.echo.app.platform.readFileBounded
import dev.brahmkshatriya.echo.app.platform.readStreamBounded
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.host.NativeExtensionLoader
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.kmpstorage.KmpStorageAndroid
import dev.brahmkshatriya.kmpstorage.observeDirectoryChanges
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ECHO_EXTENSION_FEATURE_PREFIX = "dev.brahmkshatriya.echo.extension"
const val MAX_ANDROID_EXTENSION_FILE_BYTES: Int = 128 * 1024 * 1024
private const val MAX_ANDROID_PICKED_JSON_BYTES: Int = 16 * 1024 * 1024
private const val MAX_ANDROID_PICKED_IMAGE_BYTES: Int = 32 * 1024 * 1024

@SuppressLint("StaticFieldLeak")
object EchoAndroidExtensions {
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        appContext = appCtx
        val currentTmp = System.getProperty("java.io.tmpdir")?.takeIf(String::isNotBlank)?.let(::File)
        if (currentTmp == null || !currentTmp.isDirectory || !currentTmp.canWrite()) {
            val tmpDir = File(appCtx.cacheDir, "tmp").apply { mkdirs() }
            System.setProperty("java.io.tmpdir", tmpDir.absolutePath)
        }
        if (System.getProperty("wasmtime.kmp.cacheDir").isNullOrBlank()) {
            val wasmCacheDir = File(appCtx.noBackupFilesDir, "wasmtime-kmp")
            System.setProperty("wasmtime.kmp.cacheDir", wasmCacheDir.absolutePath)
        }
        KmpStorageAndroid.init(appCtx)
    }

    fun contextOrNull(): Context? = appContext
}

@SuppressLint("QueryPermissionsNeeded")
actual suspend fun discoverSystemExtensionPackages(): List<DiscoveredSystemPackage> =
    withContext(Dispatchers.IO) {
        val context = EchoAndroidExtensions.contextOrNull() ?: return@withContext emptyList()
        val pm = context.packageManager
        val flags = (PackageManager.GET_META_DATA or PackageManager.GET_CONFIGURATIONS).toLong()
        val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(flags.toInt())
        }

        packages.mapNotNull { pkg ->
            val hasFeature = pkg.reqFeatures.orEmpty().any {
                it?.name?.startsWith(ECHO_EXTENSION_FEATURE_PREFIX) == true
            }
            val hasMeta = pkg.applicationInfo?.metaData?.containsKey(ECHO_EXTENSION_FEATURE_PREFIX) == true
            if (!hasFeature && !hasMeta) return@mapNotNull null

            val sourceDir = pkg.applicationInfo?.sourceDir ?: return@mapNotNull DiscoveredSystemPackage(
                originId = pkg.packageName,
                displayLocation = pkg.packageName,
                format = EchoPackageFormat.AndroidApk,
                archiveBytes = null,
                error = "Missing APK path for ${pkg.packageName}",
            )
            runCatching {
                val bytes = File(sourceDir).readBytes()
                DiscoveredSystemPackage(
                    originId = pkg.packageName,
                    displayLocation = sourceDir,
                    format = EchoPackageFormat.AndroidApk,
                    archiveBytes = bytes,
                )
            }.getOrElse { err ->
                DiscoveredSystemPackage(
                    originId = pkg.packageName,
                    displayLocation = sourceDir,
                    format = EchoPackageFormat.AndroidApk,
                    archiveBytes = null,
                    error = err.message ?: "Failed to read installed package ${pkg.packageName}",
                )
            }
        }
    }

actual fun observeExtensionDirectoryChanges(
    installedPackagesDir: String?,
): Flow<ExtensionChangeScope> {
    val context = EchoAndroidExtensions.contextOrNull()
    val packageEvents: Flow<ExtensionChangeScope> = if (context == null) {
        emptyFlow()
    } else {
        callbackFlow {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val pkgName = intent?.data?.schemeSpecificPart
                    PlatformLinkOpener.onPackageChanged(pkgName)
                    trySend(ExtensionChangeScope.SystemPackages)
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            awaitClose {
                try {
                    context.unregisterReceiver(receiver)
                } catch (_: Throwable) {
                }
            }
        }
    }

    val dir = installedPackagesDir?.trim()?.takeIf(String::isNotEmpty) ?: return packageEvents
    val dirEvents = observeDirectoryChanges(dir).mapNotNull { change ->
        val entry = change.entryName
        if (entry != null && EchoPackageFormat.fromFileName(entry) == null) {
            null
        } else {
            ExtensionChangeScope.InstalledFiles
        }
    }
    return merge(packageEvents, dirEvents)
}

actual suspend fun readLocalExtensionFile(path: String): PickedExtensionFile =
    withContext(Dispatchers.IO) {
        val file = File(path.trim())
        require(file.isFile) { "Extension file not found: $path" }
        val bytes = readFileBounded(file, MAX_ANDROID_EXTENSION_FILE_BYTES)
            ?: error("Extension file exceeds ${MAX_ANDROID_EXTENSION_FILE_BYTES / (1024 * 1024)} MiB limit: ${file.name}")
        PickedExtensionFile(fileName = file.name, bytes = bytes)
    }

actual fun currentHostNativeFormats(): List<EchoPackageFormat> =
    listOf(EchoPackageFormat.AndroidApk, EchoPackageFormat.AndroidDex)

actual fun createPlatformNativeExtensionLoader(): NativeExtensionLoader? =
    AndroidNativeExtensionLoader()

actual fun createPlatformWasmExtensionLoader(): EchoWasmExtensionLoader? = null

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

@Composable
actual fun rememberBinaryFileSaver(
    mimeType: String,
    onResult: (Result<String>?) -> Unit,
): (suggestedFileName: String, bytes: ByteArray) -> Unit {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val currentOnResult = rememberUpdatedState(onResult)
    var pendingSaveToken by rememberSaveable { mutableStateOf<String?>(null) }
    val currentPendingSaveToken = rememberUpdatedState(pendingSaveToken)
    DisposableEffect(Unit) {
        onDispose {
            currentPendingSaveToken.value?.let(pendingBinarySaves::remove)
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType)) { uri ->
        val token = pendingSaveToken
        pendingSaveToken = null
        val pending = token?.let { pendingBinarySaves.remove(it) }
        if (uri == null || pending == null) {
            currentOnResult.value(null)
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
actual fun rememberJsonFilePicker(
    onResult: (Result<PickedExtensionFile>?) -> Unit,
): () -> Unit = rememberSingleDocumentPicker(
    mimeTypes = arrayOf("*/*"),
    fallbackName = "settings.json",
    errorLabel = "JSON",
    maxBytes = MAX_ANDROID_PICKED_JSON_BYTES,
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

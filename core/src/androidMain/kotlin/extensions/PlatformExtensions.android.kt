package dev.brahmkshatriya.echo.app.extensions

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import dev.brahmkshatriya.echo.app.platform.readFileBounded
import dev.brahmkshatriya.echo.host.EchoAndroidDriverContext
import dev.brahmkshatriya.echo.host.EchoBundledRuntimeSource
import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.kmpstorage.KmpStorageAndroid
import dev.brahmkshatriya.kmpstorage.observeDirectoryChanges
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import java.io.File
import java.lang.ref.WeakReference
import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext

const val MAX_ANDROID_EXTENSION_FILE_BYTES: Int = 128 * 1024 * 1024

@SuppressLint("StaticFieldLeak")
object EchoAndroidExtensions {
    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var currentActivityRef: WeakReference<Activity>? = null

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        appContext = appCtx
        EchoAndroidDriverContext.appContext = appCtx
        val currentTmp = System.getProperty("java.io.tmpdir")?.takeIf(String::isNotBlank)?.let(::File)
        if (currentTmp == null || !currentTmp.isDirectory || !currentTmp.canWrite()) {
            val tmpDir = File(appCtx.cacheDir, "tmp").apply { mkdirs() }
            System.setProperty("java.io.tmpdir", tmpDir.absolutePath)
        }
        if (System.getProperty("nanowasm.kmp.cacheDir").isNullOrBlank()) {
            val wasmCacheDir = File(appCtx.noBackupFilesDir, "nanowasm-kmp")
            System.setProperty("nanowasm.kmp.cacheDir", wasmCacheDir.absolutePath)
        }
        KmpStorageAndroid.init(appCtx)
    }

    fun setCurrentActivity(activity: Activity) {
        currentActivityRef = WeakReference(activity)
    }

    fun clearCurrentActivity(activity: Activity) {
        if (currentActivityRef?.get() === activity) {
            currentActivityRef = null
        }
    }

    fun currentActivityOrNull(): Activity? =
        currentActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    fun contextOrNull(): Context? = appContext
}

actual suspend fun discoverSystemExtensionPackages(): List<DiscoveredSystemPackage> = emptyList()

internal actual suspend fun listSystemExtensionFiles(): List<SystemPackageFileRef>? = null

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
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            }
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

actual fun createPlatformWasmExtensionLoader(): EchoWasmExtensionLoader? = null

actual fun createPlatformWasmExtensionLoaderForDir(runtimeDir: String?): EchoWasmExtensionLoader? = null

actual fun defaultBundledRuntimeSource(): EchoBundledRuntimeSource? =
    EchoBundledWasmRuntimeRegistry.sourceProvider?.invoke()

actual suspend fun loadDefaultBundledWasmRuntime(): NanoWasmRuntime {
    val loader = EchoBundledWasmRuntimeRegistry.customLoader
        ?: error("Android bundled NanoWasm runtime loader was not registered")
    return loader()
}

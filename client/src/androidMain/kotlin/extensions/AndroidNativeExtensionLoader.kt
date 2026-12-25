package dev.brahmkshatriya.echo.app.extensions

import android.content.Context
import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.host.EchoPackageArchive
import dev.brahmkshatriya.echo.host.NativeExtensionLoader
import dev.brahmkshatriya.runtimeloader.AndroidRuntimeLoader
import dev.brahmkshatriya.runtimeloader.createEntry
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Loads Android native Echo extensions (`.eapk` containing a signed APK or `.edex` containing
 * DEX/JAR bytecode) via `runtime-loader`'s [AndroidRuntimeLoader].
 */
class AndroidNativeExtensionLoader(
    private val contextProvider: () -> Context? = { EchoAndroidExtensions.contextOrNull() },
) : NativeExtensionLoader {
    private val lock = Mutex()
    private val loadedBundles = mutableMapOf<String, EchoBundle>()

    override suspend fun loadBundle(archive: EchoPackageArchive): EchoBundle = withContext(Dispatchers.IO) {
        val [artifact, payloadBytes] = archive.platformArtifact(
            "android",
            "android_apk",
            "android-apk",
            "android_dex",
            "android-dex",
        ) ?: error(
            "Native package '${archive.manifest.packageId}' does not contain an Android artifact " +
                "(available platforms: ${archive.manifest.artifacts.platforms.keys.sorted().joinToString()})",
        )

        val cacheKey = NativeExtensionStaging.cacheKey(archive.manifest.packageId, artifact.sha256)
        lock.withLock {
            loadedBundles[cacheKey]?.let { return@withLock it }

            val context = contextProvider()
                ?: error("EchoAndroidExtensions.init(context) must be called before loading native extensions")
            val artifactFile = stageArtifactFile(
                codeCacheDir = context.codeCacheDir,
                packageId = archive.manifest.packageId,
                sha256 = artifact.sha256,
                archivePath = artifact.path,
                bytes = payloadBytes,
            )
            val optDir = File(artifactFile.parentFile, "opt").apply { mkdirs() }
            val parentLoader = AndroidNativeExtensionLoader::class.java.classLoader
                ?: context.classLoader
                ?: error("Unable to resolve host ClassLoader for native extension loading")
            val loaded = AndroidRuntimeLoader.load(
                path = artifactFile.absolutePath,
                optimizedDirectory = optDir.absolutePath,
                parent = parentLoader,
            )
            val bundle = loaded.createEntry<EchoBundle>()
            loadedBundles[cacheKey] = bundle
            bundle
        }
    }

    private fun stageArtifactFile(
        codeCacheDir: File,
        packageId: String,
        sha256: String,
        archivePath: String,
        bytes: ByteArray,
    ): File {
        val safePkg = NativeExtensionStaging.safePackageDirName(packageId)
        val shortSha = NativeExtensionStaging.shortHashDirName(sha256)
        val fileName = NativeExtensionStaging.artifactFileName(archivePath, "extension.apk")
        val dir = File(codeCacheDir, "echo-native-ext/$safePkg/$shortSha").apply { mkdirs() }
        val target = File(dir, fileName)
        if (!target.isFile || target.length() != bytes.size.toLong()) {
            if (target.exists()) {
                target.setWritable(true, true)
                target.delete()
            }
            val tmp = File(dir, "$fileName.tmp")
            tmp.writeBytes(bytes)
            // Android 14+ (API 34+) rejects dynamically loaded DEX/APK files that are writable.
            check(tmp.setWritable(false, false)) { "Failed to mark staged extension read-only: $tmp" }
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
        }
        if (target.canWrite()) {
            check(target.setWritable(false, false)) { "Failed to mark staged extension read-only: $target" }
        }
        return target
    }
}

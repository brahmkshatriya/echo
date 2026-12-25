@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.desktopCacheDir
import dev.brahmkshatriya.echo.app.platform.desktopEnsureDirectories
import dev.brahmkshatriya.echo.app.platform.desktopEnv
import dev.brahmkshatriya.echo.app.platform.desktopPathSeparator
import dev.brahmkshatriya.echo.app.platform.desktopWriteBytesAtomic
import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.host.EchoPackageArchive
import dev.brahmkshatriya.echo.host.NativeExtensionLoader
import dev.brahmkshatriya.runtimeloader.NativeRuntimeLoader
import dev.brahmkshatriya.runtimeloader.createEntry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CpuArchitecture
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import sdl3.SDL_GetBasePath

/**
 * Loads Kotlin/Native desktop Echo extensions (`.eso` on Linux, `.edll` on Windows, `.edylib` on
 * macOS) via `runtime-loader`'s [NativeRuntimeLoader].
 */
class DesktopNativeExtensionLoader : NativeExtensionLoader {
    private val lock = Mutex()
    private val loadedBundles = mutableMapOf<String, EchoBundle>()

    override suspend fun loadBundle(archive: EchoPackageArchive): EchoBundle = withContext(Dispatchers.IO) {
        val keys = currentDesktopPlatformKeys()
        val [artifact, libBytes] = archive.platformArtifact(*keys)
            ?: error(
                "Native package '${archive.manifest.packageId}' has no binary for this desktop target " +
                    "(expected one of ${keys.joinToString()}; available: " +
                    "${archive.manifest.artifacts.platforms.keys.sorted().joinToString()})",
            )
        val sidecarPath = "${artifact.path}${NativeRuntimeLoader.MODULE_MANIFEST_SUFFIX}"
        val sidecarBytes = archive.readEntry(sidecarPath)
            ?: error("Native package '${archive.manifest.packageId}' is missing runtime-loader metadata '$sidecarPath'")

        val cacheKey = NativeExtensionStaging.cacheKey(archive.manifest.packageId, artifact.sha256)
        lock.withLock {
            loadedBundles[cacheKey]?.let { return@withLock it }

            val libPath = stageLibraryFiles(
                packageId = archive.manifest.packageId,
                sha256 = artifact.sha256,
                archivePath = artifact.path,
                libBytes = libBytes,
                sidecarBytes = sidecarBytes,
            )
            val hostManifestPath = resolveHostManifestPath()
            val loaded = NativeRuntimeLoader.load(
                path = libPath,
                hostManifestPath = hostManifestPath,
            )
            val bundle = loaded.createEntry<EchoBundle>()
            loadedBundles[cacheKey] = bundle
            bundle
        }
    }

    private fun currentDesktopPlatformKeys(): Array<String> {
        val arch = NativePlatform.cpuArchitecture
        return when (NativePlatform.osFamily) {
            OsFamily.LINUX -> when (arch) {
                CpuArchitecture.ARM64 -> arrayOf("linux_arm64", "linux-arm64", "linuxArm64", "linux")
                else -> arrayOf("linux_x64", "linux-x64", "linuxX64", "linux")
            }
            OsFamily.WINDOWS -> arrayOf("windows_x64", "mingw_x64", "windows-x64", "mingwX64", "windows")
            OsFamily.MACOSX -> arrayOf("macos_arm64", "macos-arm64", "macosArm64", "macos")
            else -> emptyArray()
        }
    }

    private fun stageLibraryFiles(
        packageId: String,
        sha256: String,
        archivePath: String,
        libBytes: ByteArray,
        sidecarBytes: ByteArray,
    ): String {
        val sep = desktopPathSeparator()
        val safePkg = NativeExtensionStaging.safePackageDirName(packageId)
        val shortSha = NativeExtensionStaging.shortHashDirName(sha256)
        val fileName = NativeExtensionStaging.artifactFileName(archivePath, defaultLibName())
        val versionDir = "${desktopNativeCacheRoot()}$sep$safePkg$sep$shortSha"
        desktopEnsureDirectories(versionDir)

        val libPath = "$versionDir$sep$fileName"
        val sidecarPath = "$libPath${NativeRuntimeLoader.MODULE_MANIFEST_SUFFIX}"
        writeStagedFileIfChanged(libPath, libBytes)
        writeStagedFileIfChanged(sidecarPath, sidecarBytes)
        return libPath
    }

    private fun writeStagedFileIfChanged(path: String, bytes: ByteArray) {
        val meta = runCatching { FileSystem.SYSTEM.metadataOrNull(path.toPath()) }.getOrNull()
        if (meta?.isRegularFile == true && meta.size == bytes.size.toLong()) {
            return
        }
        desktopWriteBytesAtomic(path, bytes)
    }

    private fun resolveHostManifestPath(): String {
        desktopEnv("ECHO_RUNTIME_LOADER_HOST_MANIFEST")?.let { return it }
        val baseDir = SDL_GetBasePath()?.toKString()?.takeIf(String::isNotBlank)
            ?: error(
                "Could not determine Echo executable directory to locate " +
                    "${NativeRuntimeLoader.HOST_MANIFEST_NAME}",
            )
        val sep = desktopPathSeparator()
        return "${baseDir.trimEnd('/', '\\')}$sep${NativeRuntimeLoader.HOST_MANIFEST_NAME}"
    }

    private fun desktopNativeCacheRoot(): String {
        val nativeDir = "${desktopCacheDir()}${desktopPathSeparator()}native-extensions"
        desktopEnsureDirectories(nativeDir)
        return nativeDir
    }

    private fun defaultLibName(): String = when (NativePlatform.osFamily) {
        OsFamily.WINDOWS -> "extension.dll"
        OsFamily.MACOSX -> "libextension.dylib"
        else -> "libextension.so"
    }
}

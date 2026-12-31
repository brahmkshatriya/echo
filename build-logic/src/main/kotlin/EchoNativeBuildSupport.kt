package dev.brahmkshatriya.echo.buildlogic

import org.gradle.api.Project
import org.gradle.api.provider.Provider
import org.jetbrains.kotlin.gradle.plugin.mpp.Executable
import org.jetbrains.kotlin.gradle.plugin.mpp.Framework
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.konan.target.Family
import java.io.File

internal fun Project.konanDataDirProvider(): Provider<String> =
    providers.environmentVariable("KONAN_DATA_DIR")
        .orElse(File(System.getProperty("user.home"), ".konan").absolutePath)

internal fun findKonanDirectory(konanDeps: File, prefix: String): File? =
    konanDeps.listFiles()
        ?.filter { it.isDirectory && it.name.startsWith(prefix) }
        ?.maxByOrNull(File::getName)

internal fun findKonanGccTool(konanDeps: File, gccPrefix: String, toolName: String): String? =
    findKonanDirectory(konanDeps, gccPrefix)
        ?.resolve("bin/$toolName")
        ?.takeIf(File::isFile)
        ?.absolutePath

/**
 * Locates a modern aarch64 `libgcc.a` (GCC 10+) supplying `-moutline-atomics` helpers such as
 * `__aarch64_ldadd4_acq_rel` when linking prebuilt C/C++ archives against Kotlin/Native's older
 * bundled GCC 8.3 aarch64 sysroot.
 */
fun Project.findLinuxArm64Libgcc(): String? {
    val configured = providers.environmentVariable("LINUX_ARM64_LIBGCC")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    if (configured != null) {
        return File(configured).takeIf(File::isFile)?.absolutePath
    }
    val searchRoots = listOf(
        File("/usr/lib/gcc-cross/aarch64-linux-gnu"),
        File("/usr/lib/gcc/aarch64-linux-gnu"),
    )
    return searchRoots
        .asSequence()
        .filter(File::isDirectory)
        .flatMap { root -> root.listFiles()?.asSequence().orEmpty() }
        .filter(File::isDirectory)
        .sortedByDescending(File::getName)
        .map { File(it, "libgcc.a") }
        .firstOrNull(File::isFile)
        ?.absolutePath
}

private fun Project.resolveBackendThreads(): Int =
    providers.gradleProperty("echo.backendThreads")
        .map(String::toInt)
        .orElse(4)
        .get()
        .coerceAtLeast(1)

private fun Project.isReleaseBinaryCacheEnabled(): Boolean =
    providers.gradleProperty("kotlin.internal.native.enableReleaseBinaryCache")
        .map(String::toBoolean)
        .orElse(false)
        .get()

/**
 * Applies Echo's shared Kotlin/Native release compiler and linker flags (`echo.compactRelease`,
 * `echo.backendThreads`, `pagedAllocator=false`, optional `enableReleaseBinaryCache`, and Linux
 * dead-stripping) to [executable].
 */
fun Project.configureEchoDesktopReleaseBinary(executable: Executable) {
    if (executable.buildType != NativeBuildType.RELEASE) return
    val compactRelease = providers.gradleProperty("echo.compactRelease")
        .map(String::toBoolean)
        .orElse(providers.environmentVariable("CI").map { it.equals("true", ignoreCase = true) })
        .orElse(false)
        .get()
    val backendThreads = resolveBackendThreads()
    val enableReleaseBinaryCache = isReleaseBinaryCacheEnabled()

    executable.freeCompilerArgs += listOf(
        "-Xbinary=pagedAllocator=false",
        "-Xbackend-threads=$backendThreads",
    )
    if (enableReleaseBinaryCache) {
        executable.freeCompilerArgs += "-Xbinary=enableReleaseBinaryCache=true"
    }
    if (compactRelease) {
        executable.freeCompilerArgs += "-Xbinary=smallBinary=true"
    }
    if (executable.target.konanTarget.family == Family.LINUX) {
        executable.linkerOpts("--as-needed", "--gc-sections")
        if (compactRelease) {
            executable.linkerOpts("--icf=safe", "-O2")
        }
    }
}

/**
 * Applies Echo's Kotlin/Native release backend thread and optional release binary cache flags to
 * iOS [framework].
 */
fun Project.configureEchoIosReleaseFramework(framework: Framework) {
    if (framework.buildType != NativeBuildType.RELEASE) return
    val backendThreads = resolveBackendThreads()
    val enableReleaseBinaryCache = isReleaseBinaryCacheEnabled()

    framework.freeCompilerArgs += "-Xbackend-threads=$backendThreads"
    if (enableReleaseBinaryCache) {
        framework.freeCompilerArgs += "-Xbinary=enableReleaseBinaryCache=true"
    }
}

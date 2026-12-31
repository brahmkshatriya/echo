package dev.brahmkshatriya.echo.buildlogic

import org.gradle.api.Project
import org.gradle.api.provider.Provider
import org.jetbrains.kotlin.gradle.plugin.mpp.Executable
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
 * Applies Echo's shared Kotlin/Native release compiler and linker flags (`echo.compactRelease`,
 * `echo.backendThreads`, `pagedAllocator=false`, and Linux dead-stripping) to [executable].
 */
fun Project.configureEchoDesktopReleaseBinary(executable: Executable) {
    if (executable.buildType != NativeBuildType.RELEASE) return
    val compactRelease = providers.gradleProperty("echo.compactRelease")
        .map(String::toBoolean)
        .orElse(providers.environmentVariable("CI").map { it.equals("true", ignoreCase = true) })
        .orElse(false)
        .get()
    val backendThreads = providers.gradleProperty("echo.backendThreads")
        .map(String::toInt)
        .orElse(4)
        .get()
        .coerceAtLeast(1)

    executable.freeCompilerArgs += listOf(
        "-Xbinary=pagedAllocator=false",
        "-Xbackend-threads=$backendThreads",
    )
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

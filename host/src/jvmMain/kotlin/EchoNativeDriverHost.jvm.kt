package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoDriverKind
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

private val JVM_RANDOM = SecureRandom()
private const val HEX_DIGITS = "0123456789abcdef"

public actual fun currentDriverPlatformKeys(): List<String> {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    val arch = System.getProperty("os.arch").orEmpty().lowercase()
    val archKey = when (arch) {
        "aarch64", "arm64" -> "arm64"
        "amd64", "x86_64", "x64" -> "x64"
        else -> arch
    }
    return when {
        os.contains("win") -> listOf("windows-$archKey", "windows")
        os.contains("mac") || os.contains("darwin") -> listOf("macos-$archKey", "macos")
        else -> listOf("linux-$archKey", "linux")
    }
}

public actual fun createPlatformNativeDriverHost(
    archive: EchoPackageArchive,
    entry: EchoExtensionEntry,
    cacheBaseDir: String?,
): EchoNativeDriverHost? {
    val [platformKey, artifact] = archive.driverArtifact(currentDriverPlatformKeys()) ?: return null
    if (artifact.kind != EchoDriverKind.DesktopProcess) return null
    val files = archive.driverFiles(artifact) ?: return null
    return DesktopProcessDriverHost(
        packageId = archive.manifest.packageId,
        platformKey = platformKey,
        artifact = artifact,
        archiveFiles = files,
        cacheBaseDir = cacheBaseDir,
    )
}

internal actual fun driverDefaultCacheDir(): String {
    val base = System.getProperty("java.io.tmpdir").orEmpty().ifBlank { "." }
    return File(base, "echo-cache").absolutePath
}

internal actual fun driverCurrentPid(): Int =
    runCatching { ProcessHandle.current().pid().toInt() }.getOrDefault(0)

internal actual fun driverRandomTokenHex(byteCount: Int): String {
    val bytes = ByteArray(byteCount)
    JVM_RANDOM.nextBytes(bytes)
    val chars = CharArray(byteCount * 2)
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        chars[i * 2] = HEX_DIGITS[v ushr 4]
        chars[i * 2 + 1] = HEX_DIGITS[v and 0x0F]
    }
    return chars.concatToString()
}

internal actual fun driverStageFiles(
    targetDir: String,
    files: Map<String, ByteArray>,
    executableRelPath: String,
    expectedMarker: String,
): String {
    val root = File(targetDir).apply { mkdirs() }
    val readyMarker = File(root, ".ready")
    val exeFile = File(root, executableRelPath)
    val expectedHash = expectedMarker.ifEmpty {
        files[executableRelPath]?.let(::sha256Hex).orEmpty()
    }
    val allFilesPresent = exeFile.isFile && files.keys.all { relPath -> File(root, relPath).isFile }
    val alreadyStaged = readyMarker.isFile &&
        allFilesPresent &&
        runCatching { readyMarker.readText().trim() == expectedHash }.getOrDefault(false)
    if (!alreadyStaged) {
        for ([relPath, bytes] in files) {
            val dest = File(root, relPath)
            dest.parentFile?.mkdirs()
            val tmp = File(dest.parentFile, "${dest.name}.tmp.${driverCurrentPid()}")
            tmp.writeBytes(bytes)
            if (relPath == executableRelPath) {
                tmp.setExecutable(true, false)
            }
            if (!tmp.renameTo(dest)) {
                dest.writeBytes(bytes)
                tmp.delete()
            }
        }
        exeFile.setExecutable(true, false)
        readyMarker.writeText(expectedHash)
    } else {
        exeFile.setExecutable(true, false)
    }
    return exeFile.absolutePath
}

internal actual val driverSupportsEnvToken: Boolean = true

internal actual fun driverSpawnProcess(
    executablePath: String,
    args: List<String>,
    workDir: String,
    extraEnv: Map<String, String>,
): PlatformSpawnedProcess {
    val command = buildList(args.size + 1) {
        add(executablePath)
        addAll(args)
    }
    val pb = ProcessBuilder(command)
        .directory(File(workDir))
        .redirectInput(ProcessBuilder.Redirect.PIPE)
    pb.environment().putAll(extraEnv)
    if (System.getenv("ECHO_DRIVER_LOG") == "1") {
        pb.inheritIO()
    } else {
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD)
        pb.redirectError(ProcessBuilder.Redirect.DISCARD)
    }
    val process = pb.start()
    val pid = runCatching { process.pid().toInt() }.getOrDefault(0)
    return object : PlatformSpawnedProcess {
        override val pid: Int = pid
        override fun isAlive(): Boolean = process.isAlive
        override fun terminate() {
            process.destroy()
            if (!process.waitFor(250L, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
            }
        }

        override fun reap() {
            try {
                process.waitFor(500L, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
            }
        }
    }
}

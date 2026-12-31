@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoDriverKind
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.Foundation.NSProcessInfo
import platform.posix.ECHILD
import platform.posix.EINTR
import platform.posix.EPERM
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.SIGKILL
import platform.posix.SIGTERM
import platform.posix.WNOHANG
import platform.posix._SC_OPEN_MAX
import platform.posix._exit
import platform.posix.chdir
import platform.posix.chmod
import platform.posix.close
import platform.posix.closedir
import platform.posix.dup2
import platform.posix.errno
import platform.posix.execve
import platform.posix.fork
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.kill
import platform.posix.mkdir
import platform.posix.open
import platform.posix.opendir
import platform.posix.read
import platform.posix.readdir
import platform.posix.rename
import platform.posix.sysconf
import platform.posix.unlink
import platform.posix.usleep
import platform.posix.waitpid
import platform.posix.write
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CpuArchitecture
import kotlin.native.Platform

private const val MAC_HEX_DIGITS = "0123456789abcdef"

public actual fun currentDriverPlatformKeys(): List<String> = when (Platform.cpuArchitecture) {
    CpuArchitecture.ARM64 -> listOf("macos-arm64", "macos")
    else -> listOf("macos-x64", "macos")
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
    val home = getenv("HOME")?.toKString()?.trimEnd('/')?.takeIf { it.isNotBlank() }
    val dir = home?.let { "$it/Library/Caches/Echo" } ?: "/tmp/echo"
    macEnsureDirTree(dir)
    return dir
}

internal actual fun driverCurrentPid(): Int = getpid()

internal actual fun driverRandomTokenHex(byteCount: Int): String {
    val bytes = ByteArray(byteCount)
    val fd = open("/dev/urandom", O_RDONLY)
    if (fd >= 0) {
        try {
            var offset = 0
            bytes.usePinned { pinned ->
                while (offset < bytes.size) {
                    val n = read(fd, pinned.addressOf(offset), (bytes.size - offset).convert()).toInt()
                    if (n <= 0) break
                    offset += n
                }
            }
        } finally {
            close(fd)
        }
    }
    val chars = CharArray(byteCount * 2)
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        chars[i * 2] = MAC_HEX_DIGITS[v ushr 4]
        chars[i * 2 + 1] = MAC_HEX_DIGITS[v and 0x0F]
    }
    return chars.concatToString()
}

internal actual fun driverStageFiles(
    targetDir: String,
    files: Map<String, ByteArray>,
    executableRelPath: String,
    expectedMarker: String,
): String {
    macEnsureDirTree(targetDir)
    val readyPath = "$targetDir/.ready"
    val exePath = "$targetDir/$executableRelPath"
    val expectedHash = expectedMarker.ifEmpty {
        files[executableRelPath]?.let(::sha256Hex).orEmpty()
    }
    val existingMarker = macReadTextFile(readyPath)?.trim()
    val cacheHit = existingMarker == expectedHash &&
        macAllStagedFilesExist(targetDir, files.keys, executableRelPath)
    if (!cacheHit) {
        for ([relPath, bytes] in files) {
            val dest = "$targetDir/$relPath"
            val mode = if (relPath == executableRelPath) 0x1ED else 0x1A4
            check(macWriteFileAtomic(dest, bytes, mode)) { "Failed to stage driver file '$dest'" }
        }
        macWriteFileAtomic(readyPath, expectedHash.encodeToByteArray(), 0x1A4)
    }
    chmod(exePath, 0x1EDu)
    return exePath
}

private fun macAllStagedFilesExist(
    targetDir: String,
    relPaths: Set<String>,
    executableRelPath: String,
): Boolean {
    if (!macFileExists("$targetDir/$executableRelPath")) return false
    for (relPath in relPaths) {
        if (!macFileExists("$targetDir/$relPath")) return false
    }
    return true
}

private fun macFileExists(path: String): Boolean {
    val fd = open(path, O_RDONLY)
    if (fd < 0) return false
    close(fd)
    return true
}

internal actual val driverSupportsEnvToken: Boolean = true

internal actual fun driverSpawnProcess(
    executablePath: String,
    args: List<String>,
    workDir: String,
    extraEnv: Map<String, String>,
): PlatformSpawnedProcess {
    val keepStdio = getenv("ECHO_DRIVER_LOG")?.toKString() == "1"
    val envStrings = macBuildChildEnv(extraEnv)
    val devNull = open("/dev/null", O_RDWR)
    val maxFd = macComputeCloseFdUpperBound(devNull)
    return try {
        memScoped {
            val exePtr = executablePath.cstr.ptr
            val workDirPtr = workDir.cstr.ptr
            val argv = allocArray<CPointerVar<ByteVar>>(args.size + 2)
            argv[0] = exePtr
            for (i in args.indices) {
                argv[i + 1] = args[i].cstr.ptr
            }
            argv[args.size + 1] = null

            val envp = allocArray<CPointerVar<ByteVar>>(envStrings.size + 1)
            for (i in envStrings.indices) {
                envp[i] = envStrings[i].cstr.ptr
            }
            envp[envStrings.size] = null

            val childPid = fork()
            check(childPid >= 0) { "fork() failed spawning native driver '$executablePath' (errno=$errno)" }
            if (childPid == 0) {
                // Async-signal-safe zone: only raw non-variadic C syscalls, zero Kotlin allocations.
                chdir(workDirPtr)
                if (devNull >= 0) {
                    dup2(devNull, 0)
                    if (!keepStdio) {
                        dup2(devNull, 1)
                        dup2(devNull, 2)
                    }
                }
                var fd = 3
                while (fd < maxFd) {
                    close(fd)
                    fd++
                }
                execve(exePtr, argv, envp)
                _exit(127)
            }
            MacSpawnedProcess(childPid)
        }
    } finally {
        if (devNull >= 0) close(devNull)
    }
}

private fun macBuildChildEnv(extraEnv: Map<String, String>): List<String> {
    val merged = linkedMapOf<String, String>()
    for ([k, v] in NSProcessInfo.processInfo.environment) {
        val key = k as? String ?: continue
        val value = v as? String ?: continue
        merged[key] = value
    }
    for ([key, value] in extraEnv) {
        merged[key] = value
    }
    return merged.entries.map { [k, v] -> "$k=$v" }
}

private fun macComputeCloseFdUpperBound(devNullFd: Int): Int {
    var highest = maxOf(2, devNullFd)
    val dir = opendir("/dev/fd")
    if (dir != null) {
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val fdNum = entry.pointed.d_name.toKString().toIntOrNull() ?: continue
                if (fdNum > highest) highest = fdNum
            }
        } finally {
            closedir(dir)
        }
    }
    val rawLimit = sysconf(_SC_OPEN_MAX)
    val cap = if (rawLimit > 3L) rawLimit.coerceAtMost(1_048_576L).toInt() else 65_536
    return maxOf(highest + 256, 4_096).coerceAtMost(cap)
}

@OptIn(ExperimentalAtomicApi::class)
private class MacSpawnedProcess(
    override val pid: Int,
) : PlatformSpawnedProcess {
    private val reaped = AtomicBoolean(false)

    override fun isAlive(): Boolean {
        if (reaped.load() || pid <= 0) return false
        memScoped {
            val status = allocArray<IntVar>(1)
            val waited = waitpid(pid, status, WNOHANG)
            if (waited == pid || (waited == -1 && errno == ECHILD)) {
                reaped.store(true)
                return false
            }
        }
        return !reaped.load() && (kill(pid, 0) == 0 || errno == EPERM)
    }

    override fun terminate() {
        if (reaped.load() || pid <= 0) return
        kill(pid, SIGTERM)
        memScoped {
            val status = allocArray<IntVar>(1)
            repeat(5) {
                if (reaped.load()) return
                val waited = waitpid(pid, status, WNOHANG)
                if (waited == pid || (waited == -1 && errno == ECHILD)) {
                    reaped.store(true)
                    return
                }
                usleep(40_000u)
            }
            if (!reaped.load()) {
                kill(pid, SIGKILL)
            }
        }
    }

    override fun reap() {
        if (reaped.load() || pid <= 0) return
        memScoped {
            val status = allocArray<IntVar>(1)
            while (!reaped.load()) {
                val waited = waitpid(pid, status, 0)
                if (waited == pid || (waited == -1 && errno == ECHILD)) {
                    reaped.store(true)
                    return
                }
                if (waited == -1 && errno != EINTR) return
            }
        }
    }
}

private fun macEnsureDirTree(path: String) {
    if (path.isEmpty()) return
    val parts = path.split('/').filter { it.isNotEmpty() }
    var current = if (path.startsWith('/')) "" else "."
    for (part in parts) {
        current = "$current/$part"
        mkdir(current, 0x1EDu)
    }
}

private fun macReadTextFile(path: String): String? {
    val fd = open(path, O_RDONLY)
    if (fd < 0) return null
    try {
        val buf = ByteArray(4_096)
        val n = buf.usePinned { pinned ->
            read(fd, pinned.addressOf(0), buf.size.convert()).toInt()
        }
        return if (n > 0) buf.copyOf(n).decodeToString() else null
    } finally {
        close(fd)
    }
}

private fun macWriteFileAtomic(path: String, bytes: ByteArray, mode: Int): Boolean {
    val parent = path.substringBeforeLast('/', "")
    if (parent.isNotEmpty()) macEnsureDirTree(parent)
    val tmpPath = "$path.tmp.${getpid()}"
    val fd = open(tmpPath, O_WRONLY or O_CREAT or O_TRUNC, mode)
    if (fd < 0) return false
    var ok = true
    try {
        var written = 0
        bytes.usePinned { pinned ->
            while (written < bytes.size) {
                val n = write(fd, pinned.addressOf(written), (bytes.size - written).convert()).toInt()
                if (n <= 0) {
                    ok = false
                    break
                }
                written += n
            }
        }
    } finally {
        close(fd)
    }
    if (!ok) {
        unlink(tmpPath)
        return false
    }
    chmod(tmpPath, mode.convert())
    if (rename(tmpPath, path) != 0) {
        unlink(tmpPath)
        return false
    }
    return true
}

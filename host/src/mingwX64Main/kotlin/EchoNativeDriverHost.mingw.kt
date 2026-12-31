@file:OptIn(ExperimentalForeignApi::class, ExperimentalUnsignedTypes::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoDriverKind
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.getenv
import platform.posix.mkdir
import platform.windows.BCRYPT_USE_SYSTEM_PREFERRED_RNG
import platform.windows.BCryptGenRandom
import platform.windows.CREATE_NO_WINDOW
import platform.windows.CREATE_UNICODE_ENVIRONMENT
import platform.windows.CloseHandle
import platform.windows.CreateProcessW
import platform.windows.DWORDVar
import platform.windows.FALSE
import platform.windows.FreeEnvironmentStringsW
import platform.windows.GetCurrentProcessId
import platform.windows.GetEnvironmentStringsW
import platform.windows.GetExitCodeProcess
import platform.windows.HANDLE
import platform.windows.PROCESS_INFORMATION
import platform.windows.STARTUPINFOW
import platform.windows.STILL_ACTIVE
import platform.windows.TerminateProcess
import platform.windows.WaitForSingleObject
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

private const val WIN_HEX_DIGITS = "0123456789abcdef"

public actual fun currentDriverPlatformKeys(): List<String> = listOf("windows-x64", "windows")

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
    val localAppData = getenv("LOCALAPPDATA")?.toKString()?.trimEnd('\\', '/')?.takeIf { it.isNotBlank() }
    val temp = getenv("TEMP")?.toKString()?.trimEnd('\\', '/')?.takeIf { it.isNotBlank() }
    val base = localAppData ?: temp ?: "."
    val dir = "$base\\Echo\\cache"
    winEnsureDirTree(dir)
    return dir
}

internal actual fun driverCurrentPid(): Int = GetCurrentProcessId().toInt()

internal actual fun driverRandomTokenHex(byteCount: Int): String {
    if (byteCount <= 0) return ""
    val bytes = ByteArray(byteCount)
    val status = bytes.usePinned { pinned ->
        BCryptGenRandom(
            hAlgorithm = null,
            pbBuffer = pinned.addressOf(0).reinterpret(),
            cbBuffer = bytes.size.convert(),
            dwFlags = BCRYPT_USE_SYSTEM_PREFERRED_RNG.convert(),
        )
    }
    check(status >= 0) {
        "BCryptGenRandom failed generating driver auth token (NTSTATUS=0x${status.toUInt().toString(16)})"
    }
    val chars = CharArray(byteCount * 2)
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        chars[i * 2] = WIN_HEX_DIGITS[v ushr 4]
        chars[i * 2 + 1] = WIN_HEX_DIGITS[v and 0x0F]
    }
    return chars.concatToString()
}

internal actual fun driverStageFiles(
    targetDir: String,
    files: Map<String, ByteArray>,
    executableRelPath: String,
    expectedMarker: String,
): String {
    val winDir = targetDir.replace('/', '\\')
    winEnsureDirTree(winDir)
    val readyPath = "$winDir\\.ready"
    val exePath = "$winDir\\${executableRelPath.replace('/', '\\')}"
    val expectedHash = expectedMarker.ifEmpty {
        files[executableRelPath]?.let(::sha256Hex).orEmpty()
    }
    val existingMarker = winReadTextFile(readyPath)?.trim()
    val cacheHit = existingMarker == expectedHash &&
        winAllStagedFilesExist(winDir, files.keys, executableRelPath)
    if (!cacheHit) {
        for ([relPath, bytes] in files) {
            val dest = "$winDir\\${relPath.replace('/', '\\')}"
            check(winWriteFile(dest, bytes)) { "Failed to stage driver file '$dest'" }
        }
        winWriteFile(readyPath, expectedHash.encodeToByteArray())
    }
    return exePath
}

private fun winAllStagedFilesExist(
    winDir: String,
    relPaths: Set<String>,
    executableRelPath: String,
): Boolean {
    if (!winFileExists("$winDir\\${executableRelPath.replace('/', '\\')}")) return false
    for (relPath in relPaths) {
        if (!winFileExists("$winDir\\${relPath.replace('/', '\\')}")) return false
    }
    return true
}

private fun winFileExists(path: String): Boolean {
    val fp = fopen(path, "rb") ?: return false
    fclose(fp)
    return true
}

internal actual val driverSupportsEnvToken: Boolean = true

internal actual fun driverSpawnProcess(
    executablePath: String,
    args: List<String>,
    workDir: String,
    extraEnv: Map<String, String>,
): PlatformSpawnedProcess = memScoped {
    val cmdLine = buildString {
        append(quoteWinArg(executablePath))
        for (arg in args) {
            append(' ')
            append(quoteWinArg(arg))
        }
    }
    val si = alloc<STARTUPINFOW>()
    si.cb = sizeOf<STARTUPINFOW>().convert()
    val pi = alloc<PROCESS_INFORMATION>()
    val workDirWin = workDir.replace('/', '\\')
    val ok = if (extraEnv.isEmpty()) {
        CreateProcessW(
            lpApplicationName = null,
            lpCommandLine = cmdLine.wcstr.ptr,
            lpProcessAttributes = null,
            lpThreadAttributes = null,
            bInheritHandles = FALSE,
            dwCreationFlags = CREATE_NO_WINDOW.convert(),
            lpEnvironment = null,
            lpCurrentDirectory = workDirWin.wcstr.ptr,
            lpStartupInfo = si.ptr,
            lpProcessInformation = pi.ptr,
        )
    } else {
        val envBlock = winBuildUnicodeEnvBlock(extraEnv)
        envBlock.usePinned { envPinned ->
            CreateProcessW(
                lpApplicationName = null,
                lpCommandLine = cmdLine.wcstr.ptr,
                lpProcessAttributes = null,
                lpThreadAttributes = null,
                bInheritHandles = FALSE,
                dwCreationFlags = (CREATE_NO_WINDOW or CREATE_UNICODE_ENVIRONMENT).convert(),
                lpEnvironment = envPinned.addressOf(0),
                lpCurrentDirectory = workDirWin.wcstr.ptr,
                lpStartupInfo = si.ptr,
                lpProcessInformation = pi.ptr,
            )
        }
    }
    check(ok != 0) { "CreateProcessW failed spawning native driver '$executablePath'" }
    pi.hThread?.let { CloseHandle(it) }
    WinSpawnedProcess(
        pid = pi.dwProcessId.toInt(),
        processHandle = pi.hProcess,
    )
}

private fun winReadCurrentEnvironment(): MutableMap<String, Pair<String, String>> {
    val merged = linkedMapOf<String, Pair<String, String>>()
    val block = GetEnvironmentStringsW() ?: return merged
    try {
        var offset = 0
        while (true) {
            if (block[offset] == 0.toUShort()) break
            val start = offset
            while (block[offset] != 0.toUShort()) {
                offset++
            }
            val entry = CharArray(offset - start) { i -> block[start + i].toInt().toChar() }.concatToString()
            offset++ // skip NUL terminator
            val eqIdx = if (entry.startsWith('=')) entry.indexOf('=', 1) else entry.indexOf('=')
            if (eqIdx > 0) {
                val name = entry.substring(0, eqIdx)
                val value = entry.substring(eqIdx + 1)
                merged[name.uppercase()] = name to value
            }
        }
    } finally {
        FreeEnvironmentStringsW(block)
    }
    return merged
}

private fun winBuildUnicodeEnvBlock(extraEnv: Map<String, String>): UShortArray {
    val merged = winReadCurrentEnvironment()
    for ([key, value] in extraEnv) {
        merged[key.uppercase()] = key to value
    }
    val sorted = merged.values.sortedBy { it.first.uppercase() }
    var totalChars = 1 // trailing block terminator NUL
    for ([k, v] in sorted) {
        totalChars += k.length + 1 + v.length + 1
    }
    if (sorted.isEmpty()) totalChars = 2
    val out = UShortArray(totalChars)
    var pos = 0
    for ([k, v] in sorted) {
        for (ch in k) out[pos++] = ch.code.toUShort()
        out[pos++] = '='.code.toUShort()
        for (ch in v) out[pos++] = ch.code.toUShort()
        out[pos++] = 0u
    }
    out[pos] = 0u
    return out
}

@OptIn(ExperimentalAtomicApi::class)
private class WinSpawnedProcess(
    override val pid: Int,
    @Volatile
    private var processHandle: HANDLE?,
) : PlatformSpawnedProcess {
    private val reaped = AtomicBoolean(false)

    override fun isAlive(): Boolean {
        if (reaped.load()) return false
        val handle = processHandle ?: return false
        return memScoped {
            val code = alloc<DWORDVar>()
            GetExitCodeProcess(handle, code.ptr) != 0 && code.value == STILL_ACTIVE
        }
    }

    override fun terminate() {
        if (reaped.load()) return
        val handle = processHandle ?: return
        TerminateProcess(handle, 1u)
        WaitForSingleObject(handle, 500u)
    }

    override fun reap() {
        if (!reaped.compareAndSet(expectedValue = false, newValue = true)) return
        val handle = processHandle ?: return
        processHandle = null
        WaitForSingleObject(handle, 500u)
        CloseHandle(handle)
    }
}

private fun quoteWinArg(arg: String): String {
    if (arg.isNotEmpty() && arg.none { it == ' ' || it == '\t' || it == '"' }) return arg
    return buildString {
        append('"')
        var backslashes = 0
        for (ch in arg) {
            when (ch) {
                '\\' -> backslashes++
                '"' -> {
                    repeat(backslashes * 2 + 1) { append('\\') }
                    append('"')
                    backslashes = 0
                }
                else -> {
                    repeat(backslashes) { append('\\') }
                    backslashes = 0
                    append(ch)
                }
            }
        }
        repeat(backslashes * 2) { append('\\') }
        append('"')
    }
}

private fun winEnsureDirTree(path: String) {
    val clean = path.replace('/', '\\')
    val parts = clean.split('\\').filter { it.isNotEmpty() }
    var current = if (clean.startsWith("\\\\")) "\\" else ""
    for (part in parts) {
        current = if (current.isEmpty()) part else "$current\\$part"
        if (part.endsWith(':')) continue
        mkdir(current)
    }
}

private fun winReadTextFile(path: String): String? {
    val fp = fopen(path, "rb") ?: return null
    try {
        val buf = ByteArray(4_096)
        val readCount = buf.usePinned { pinned ->
            fread(pinned.addressOf(0), 1u, buf.size.convert(), fp).toInt()
        }
        return if (readCount > 0) buf.copyOf(readCount).decodeToString() else null
    } finally {
        fclose(fp)
    }
}

private fun winWriteFile(path: String, bytes: ByteArray): Boolean {
    val parent = path.substringBeforeLast('\\', "")
    if (parent.isNotEmpty()) winEnsureDirTree(parent)
    val fp = fopen(path, "wb") ?: return false
    try {
        if (bytes.isEmpty()) return true
        val written = bytes.usePinned { pinned ->
            fwrite(pinned.addressOf(0), 1u, bytes.size.convert(), fp).toInt()
        }
        return written == bytes.size
    } finally {
        fclose(fp)
    }
}

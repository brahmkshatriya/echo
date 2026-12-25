@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.app.platform

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import okio.Buffer
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import platform.posix.O_CREAT
import platform.posix.O_EXCL
import platform.posix.O_WRONLY
import platform.posix.S_IRUSR
import platform.posix.S_IWUSR
import platform.posix.close
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.open
import platform.posix.write

internal fun desktopEnv(name: String): String? =
    getenv(name)?.toKString()?.takeIf { it.isNotBlank() }

internal fun desktopPathSeparator(): String =
    if (NativePlatform.osFamily == OsFamily.WINDOWS) "\\" else "/"

internal fun desktopPathListSeparator(): Char =
    if (NativePlatform.osFamily == OsFamily.WINDOWS) ';' else ':'

internal fun desktopHomeDir(): String? =
    desktopEnv("HOME") ?: desktopEnv("USERPROFILE")

internal fun desktopExpandHome(path: String): String {
    val home = desktopHomeDir() ?: return path
    return if (path.startsWith("~/") || path.startsWith("~\\")) {
        home.trimEnd('/', '\\') + path.substring(1)
    } else {
        path
    }
}

internal fun desktopCacheDir(): String {
    val base = when (NativePlatform.osFamily) {
        OsFamily.WINDOWS -> desktopEnv("LOCALAPPDATA") ?: desktopEnv("TEMP") ?: "."
        OsFamily.MACOSX -> desktopEnv("HOME")?.let { "${it.trimEnd('/')}/Library/Caches" } ?: "/tmp"
        else -> desktopEnv("XDG_CACHE_HOME")?.trimEnd('/')
            ?: desktopEnv("HOME")?.let { "${it.trimEnd('/')}/.cache" }
            ?: "/tmp"
    }
    val sep = desktopPathSeparator()
    return "${base.trimEnd('/', '\\')}${sep}echo"
}

internal fun desktopCachePath(fileName: String): String =
    "${desktopCacheDir()}${desktopPathSeparator()}$fileName"

internal fun desktopDataDir(): String {
    val base = when (NativePlatform.osFamily) {
        OsFamily.WINDOWS -> desktopEnv("APPDATA") ?: desktopEnv("LOCALAPPDATA") ?: "."
        OsFamily.MACOSX -> desktopEnv("HOME")?.let { "${it.trimEnd('/')}/Library/Application Support" } ?: "/tmp"
        else -> desktopEnv("XDG_DATA_HOME")?.trimEnd('/')
            ?: desktopEnv("HOME")?.let { "${it.trimEnd('/')}/.local/share" }
            ?: "/tmp"
    }
    val sep = desktopPathSeparator()
    return "${base.trimEnd('/', '\\')}${sep}echo"
}

internal fun desktopEnsureDirectories(path: String) {
    FileSystem.SYSTEM.createDirectories(path.toPath())
}

internal fun desktopIsExistingDirectory(path: String): Boolean {
    if (path.isBlank()) return false
    return runCatching { FileSystem.SYSTEM.metadataOrNull(path.toPath())?.isDirectory == true }
        .getOrDefault(false)
}

internal fun desktopIsExistingRegularFile(path: String): Boolean {
    if (path.isBlank()) return false
    return runCatching { FileSystem.SYSTEM.metadataOrNull(path.toPath())?.isRegularFile == true }
        .getOrDefault(false)
}

internal fun desktopListDirectoryEntries(path: String): List<String> =
    runCatching {
        FileSystem.SYSTEM.listOrNull(path.toPath())
            ?.map { it.name }
            ?.sorted()
            .orEmpty()
    }.getOrDefault(emptyList())

internal fun desktopReadBytes(path: String, maxBytes: Long = Int.MAX_VALUE.toLong()): ByteArray {
    val okioPath = path.toPath()
    val meta = FileSystem.SYSTEM.metadataOrNull(okioPath)
        ?: error("File not found: $path")
    require(!meta.isDirectory) { "Path is a directory: $path" }
    val clampedMax = maxBytes.coerceIn(0L, Int.MAX_VALUE.toLong())
    val knownSize = meta.size
    require(knownSize == null || knownSize <= clampedMax) {
        "File exceeds maximum supported size ($clampedMax bytes): $path"
    }
    return FileSystem.SYSTEM.source(okioPath).buffer().use { source ->
        val out = Buffer()
        while (true) {
            val remaining = clampedMax - out.size
            val toRead = minOf(8192L, remaining + 1L)
            val read = source.read(out, toRead)
            if (read <= 0L) break
            if (out.size > clampedMax) {
                error("File exceeds maximum supported size ($clampedMax bytes): $path")
            }
        }
        out.readByteArray()
    }
}

internal fun desktopReadUtf8OrNull(path: String): String? = runCatching {
    val okioPath = path.toPath()
    val meta = FileSystem.SYSTEM.metadataOrNull(okioPath) ?: return null
    if (meta.isDirectory) return null
    FileSystem.SYSTEM.read(okioPath) { readUtf8() }
}.getOrNull()

internal fun desktopWriteBytesAtomic(
    path: String,
    bytes: ByteArray,
    privateOwnerOnly: Boolean = false,
) {
    val target = path.toPath()
    target.parent?.let { FileSystem.SYSTEM.createDirectories(it) }
    val uniqueSuffix = "${getpid()}-${generateDesktopCsprngHex(6)}.tmp"
    val tmpString = "$path.$uniqueSuffix"
    val tmpPath = tmpString.toPath()
    try {
        if (privateOwnerOnly && NativePlatform.osFamily != OsFamily.WINDOWS) {
            writePrivatePosixFile(tmpString, bytes)
        } else {
            FileSystem.SYSTEM.write(tmpPath) { write(bytes) }
        }
        FileSystem.SYSTEM.atomicMove(tmpPath, target)
    } catch (e: Throwable) {
        desktopDeleteQuietly(tmpPath)
        throw e
    }
}

internal fun desktopWriteUtf8Atomic(
    path: String,
    content: String,
    privateOwnerOnly: Boolean = false,
) {
    desktopWriteBytesAtomic(path, content.encodeToByteArray(), privateOwnerOnly = privateOwnerOnly)
}

internal fun desktopDeleteQuietly(path: String) {
    desktopDeleteQuietly(path.toPath())
}

internal fun desktopDeleteQuietly(path: Path) {
    try {
        FileSystem.SYSTEM.delete(path, mustExist = false)
    } catch (_: Throwable) {
    }
}

/**
 * Generates [byteCount] cryptographically strong random bytes encoded as lowercase hex, reading
 * from `/dev/urandom` on Unix and using Kotlin's OS-CSPRNG-backed `Uuid.random()` (`BCryptGenRandom`
 * on Windows) as primary on Windows and fallback elsewhere.
 */
@OptIn(ExperimentalUuidApi::class)
internal fun generateDesktopCsprngHex(byteCount: Int = 16): String {
    require(byteCount > 0) { "byteCount must be positive" }
    if (NativePlatform.osFamily != OsFamily.WINDOWS) {
        val unixBytes = runCatching {
            FileSystem.SYSTEM.source("/dev/urandom".toPath()).buffer().use { src ->
                src.readByteArray(byteCount.toLong())
            }
        }.getOrNull()
        if (unixBytes != null && unixBytes.size == byteCount) {
            return unixBytes.toLowerHexString()
        }
    }
    val hexCharsNeeded = byteCount * 2
    return buildString(hexCharsNeeded) {
        while (length < hexCharsNeeded) {
            append(Uuid.random().toHexString())
        }
    }.substring(0, hexCharsNeeded)
}

private fun ByteArray.toLowerHexString(): String {
    val digits = "0123456789abcdef"
    val out = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        out[i * 2] = digits[v ushr 4]
        out[i * 2 + 1] = digits[v and 0x0F]
    }
    return out.concatToString()
}

private fun writePrivatePosixFile(tmpPath: String, bytes: ByteArray) {
    val fd = open(tmpPath, O_CREAT or O_WRONLY or O_EXCL, S_IRUSR or S_IWUSR)
    if (fd < 0) error("Unable to create owner-only file: $tmpPath")
    try {
        var writtenTotal = 0
        if (bytes.isNotEmpty()) {
            bytes.usePinned { pinned ->
                while (writtenTotal < bytes.size) {
                    val remaining = bytes.size - writtenTotal
                    val written = write(fd, pinned.addressOf(writtenTotal), remaining.convert()).toInt()
                    if (written <= 0) {
                        error("Short write while creating $tmpPath ($writtenTotal/${bytes.size})")
                    }
                    writtenTotal += written
                }
            }
        }
    } finally {
        close(fd)
    }
}

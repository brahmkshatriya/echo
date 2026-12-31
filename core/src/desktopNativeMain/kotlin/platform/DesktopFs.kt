@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.app.platform

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlin.uuid.Uuid
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlinx.io.readString
import kotlinx.io.writeString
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

fun desktopEnv(name: String): String? =
    getenv(name)?.toKString()?.takeIf { it.isNotBlank() }

fun desktopPathSeparator(): String =
    if (NativePlatform.osFamily == OsFamily.WINDOWS) "\\" else "/"

fun desktopPathListSeparator(): Char =
    if (NativePlatform.osFamily == OsFamily.WINDOWS) ';' else ':'

fun desktopHomeDir(): String? =
    desktopEnv("HOME") ?: desktopEnv("USERPROFILE")

fun desktopExpandHome(path: String): String {
    val home = desktopHomeDir() ?: return path
    return if (path.startsWith("~/") || path.startsWith("~\\")) {
        home.trimEnd('/', '\\') + path.substring(1)
    } else {
        path
    }
}

fun desktopCurrentWorkingDirectory(): String? =
    runCatching { SystemFileSystem.resolve(Path(".")).toString() }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }

fun desktopCacheDir(): String {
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

fun desktopCachePath(fileName: String): String =
    "${desktopCacheDir()}${desktopPathSeparator()}$fileName"

fun desktopDataDir(): String {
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

fun desktopEnsureDirectories(path: String) {
    SystemFileSystem.createDirectories(Path(path))
}

fun desktopIsExistingDirectory(path: String): Boolean =
    path.isNotBlank() &&
        runCatching { SystemFileSystem.metadataOrNull(Path(path))?.isDirectory == true }
            .getOrDefault(false)

fun desktopIsExistingRegularFile(path: String): Boolean =
    path.isNotBlank() &&
        runCatching { SystemFileSystem.metadataOrNull(Path(path))?.isRegularFile == true }
            .getOrDefault(false)

fun desktopListDirectoryEntries(path: String): List<String> =
    runCatching {
        SystemFileSystem.list(Path(path))
            .map { it.name }
            .sorted()
    }.getOrDefault(emptyList())

fun desktopReadBytes(path: String, maxBytes: Long = Int.MAX_VALUE.toLong()): ByteArray {
    val ioPath = Path(path)
    val meta = SystemFileSystem.metadataOrNull(ioPath)
        ?: error("File not found: $path")
    require(!meta.isDirectory) { "Path is a directory: $path" }
    val clampedMax = maxBytes.coerceIn(0L, Int.MAX_VALUE.toLong())
    val knownSize = meta.size
    require(knownSize < 0L || knownSize <= clampedMax) {
        "File exceeds maximum supported size ($clampedMax bytes): $path"
    }
    return SystemFileSystem.source(ioPath).buffered().use { source ->
        val out = Buffer()
        while (true) {
            val remaining = clampedMax - out.size
            val toRead = minOf(8192L, remaining + 1L)
            val read = source.readAtMostTo(out, toRead)
            if (read <= 0L) break
            if (out.size > clampedMax) {
                error("File exceeds maximum supported size ($clampedMax bytes): $path")
            }
        }
        out.readByteArray()
    }
}

fun desktopReadUtf8OrNull(path: String): String? = runCatching {
    val ioPath = Path(path)
    val meta = SystemFileSystem.metadataOrNull(ioPath) ?: return null
    if (meta.isDirectory) return null
    SystemFileSystem.source(ioPath).buffered().use { it.readString() }
}.getOrNull()

fun desktopWriteBytesAtomic(
    path: String,
    bytes: ByteArray,
    privateOwnerOnly: Boolean = false,
) {
    val target = Path(path)
    target.parent?.let { SystemFileSystem.createDirectories(it) }
    val uniqueSuffix = "${getpid()}-${generateDesktopCsprngHex(6)}.tmp"
    val tmpString = "$path.$uniqueSuffix"
    val tmpPath = Path(tmpString)
    try {
        if (privateOwnerOnly && NativePlatform.osFamily != OsFamily.WINDOWS) {
            writePrivatePosixFile(tmpString, bytes)
        } else {
            SystemFileSystem.sink(tmpPath).buffered().use { it.write(bytes) }
        }
        SystemFileSystem.atomicMove(tmpPath, target)
    } catch (e: Throwable) {
        desktopDeleteQuietly(tmpPath)
        throw e
    }
}

fun desktopWriteUtf8Atomic(
    path: String,
    content: String,
    privateOwnerOnly: Boolean = false,
) {
    desktopWriteBytesAtomic(path, content.encodeToByteArray(), privateOwnerOnly = privateOwnerOnly)
}

fun desktopDeleteQuietly(path: String) {
    desktopDeleteQuietly(Path(path))
}

fun desktopDeleteQuietly(path: Path) {
    try {
        SystemFileSystem.delete(path, mustExist = false)
    } catch (_: Throwable) {
    }
}

fun decodeLocalFileUri(raw: String): String {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("file://", ignoreCase = true)) return trimmed
    val stripped = trimmed.substring("file://".length)
    val withoutHost = if (stripped.startsWith("localhost/", ignoreCase = true)) {
        stripped.substring("localhost".length)
    } else {
        stripped
    }
    val decoded = percentDecodeUtf8(withoutHost)
    return if (
        NativePlatform.osFamily == OsFamily.WINDOWS &&
        decoded.length >= 4 &&
        decoded[0] == '/' &&
        decoded[1].isLetter() &&
        decoded[2] == ':'
    ) {
        decoded.substring(1).replace('/', '\\')
    } else {
        decoded
    }
}

fun decodeDesktopDroppedPath(raw: String): String = decodeLocalFileUri(raw)

fun nativePathToFileUri(path: String): String {
    val normalized = path.replace('\\', '/')
    val prefixed = if (normalized.startsWith('/')) normalized else "/$normalized"
    val encoded = buildString(prefixed.length + 16) {
        for (ch in prefixed) {
            when (ch) {
                '%' -> append("%25")
                ' ' -> append("%20")
                '#' -> append("%23")
                '?' -> append("%3F")
                '[' -> append("%5B")
                ']' -> append("%5D")
                else -> append(ch)
            }
        }
    }
    return "file://$encoded"
}

private fun percentDecodeUtf8(input: String): String {
    if ('%' !in input) return input
    val buffer = Buffer()
    var runStart = 0
    var i = 0
    while (i < input.length) {
        if (input[i] == '%' && i + 2 < input.length) {
            val hi = input[i + 1].digitToIntOrNull(16)
            val lo = input[i + 2].digitToIntOrNull(16)
            if (hi != null && lo != null) {
                if (i > runStart) {
                    buffer.writeString(input, startIndex = runStart, endIndex = i)
                }
                buffer.writeByte(((hi shl 4) or lo).toByte())
                i += 3
                runStart = i
                continue
            }
        }
        i++
    }
    if (runStart < input.length) {
        buffer.writeString(input, startIndex = runStart, endIndex = input.length)
    }
    return buffer.readByteArray().decodeToString()
}

/**
 * Generates [byteCount] cryptographically strong random bytes encoded as lowercase hex, reading
 * from `/dev/urandom` on Unix and using Kotlin's OS-CSPRNG-backed `Uuid.random()` (`BCryptGenRandom`
 * on Windows) as primary on Windows and fallback elsewhere.
 */
fun generateDesktopCsprngHex(byteCount: Int = 16): String {
    require(byteCount > 0) { "byteCount must be positive" }
    if (NativePlatform.osFamily != OsFamily.WINDOWS) {
        val unixBytes = runCatching {
            SystemFileSystem.source(Path("/dev/urandom")).buffered().use { src ->
                src.readByteArray(byteCount)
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
                    val written = write(fd, pinned.addressOf(writtenTotal), remaining.convert()).convert<Int>()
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

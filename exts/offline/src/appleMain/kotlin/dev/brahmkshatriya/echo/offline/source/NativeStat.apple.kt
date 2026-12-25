@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.offline.source

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.posix.FILE
import platform.posix.SEEK_SET
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.closedir
import platform.posix.fopen
import platform.posix.fseek
import platform.posix.getenv
import platform.posix.opendir
import platform.posix.readdir
import platform.posix.stat
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform as NativePlatform

internal actual fun nativeStatFile(path: String): NativeFileStat? = memScoped {
    val st = alloc<stat>()
    if (stat(path, st.ptr) != 0) return null
    val mode = st.st_mode.toInt() and S_IFMT
    val mtimeMs = st.st_mtimespec.tv_sec.toLong() * 1000L + st.st_mtimespec.tv_nsec.toLong() / 1_000_000L
    NativeFileStat(
        isDirectory = mode == S_IFDIR,
        isRegularFile = mode == S_IFREG,
        sizeBytes = st.st_size.toLong(),
        mtimeMs = mtimeMs,
        nodeKey = "${st.st_dev}:${st.st_ino}",
    )
}

internal actual fun nativeOpenReadBinary(path: String): CPointer<FILE>? = fopen(path, "rb")

internal actual fun nativeSeekFile(file: CPointer<FILE>, offset: Long): Boolean =
    fseek(file, offset.convert(), SEEK_SET) == 0

internal actual fun nativeListDirectoryNames(dirPath: String): List<String>? {
    val dir = opendir(dirPath) ?: return null
    val names = mutableListOf<String>()
    try {
        while (true) {
            val ent = readdir(dir) ?: break
            names += ent.pointed.d_name.toKString()
        }
    } finally {
        closedir(dir)
    }
    return names
}

@OptIn(ExperimentalNativeApi::class)
internal actual fun nativeSuggestedMusicDirs(): List<Pair<String, String>> {
    if (NativePlatform.osFamily == OsFamily.IOS) {
        val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String
        return if (!docs.isNullOrBlank()) listOf("Documents" to docs) else emptyList()
    }
    val home = getenv("HOME")?.toKString()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return emptyList()
    return listOf("Music" to "$home/Music")
}

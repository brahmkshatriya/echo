@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.app.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.localtime_r
import platform.posix.stat
import platform.posix.time
import platform.posix.time_tVar
import platform.posix.tm

actual fun currentLocalHour(): Int = memScoped {
    val now = alloc<time_tVar>()
    time(now.ptr)
    val local = alloc<tm>()
    if (localtime_r(now.ptr, local.ptr) == null) return@memScoped 12
    local.tm_hour.coerceIn(0, 23)
}

actual fun currentLocalMinute(): Int = memScoped {
    val now = alloc<time_tVar>()
    time(now.ptr)
    val local = alloc<tm>()
    if (localtime_r(now.ptr, local.ptr) == null) return@memScoped 0
    local.tm_min.coerceIn(0, 59)
}

actual fun readLocalFileStat(path: String): LocalFileStat? = memScoped {
    val st = alloc<stat>()
    if (stat(path, st.ptr) != 0) return null
    if ((st.st_mode.toInt() and S_IFMT.toInt()) != S_IFREG.toInt()) return null
    val mtimeMs = st.st_mtimespec.tv_sec.toLong() * 1_000L + st.st_mtimespec.tv_nsec.toLong() / 1_000_000L
    LocalFileStat(sizeBytes = st.st_size.toLong(), modifiedAtEpochMs = mtimeMs)
}

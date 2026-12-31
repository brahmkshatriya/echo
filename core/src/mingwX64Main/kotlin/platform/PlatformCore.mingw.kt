@file:OptIn(ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.app.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.windows.FILE_ATTRIBUTE_DIRECTORY
import platform.windows.GET_FILEEX_INFO_LEVELS
import platform.windows.GetFileAttributesExW
import platform.windows.GetLocalTime
import platform.windows.SYSTEMTIME
import platform.windows.WIN32_FILE_ATTRIBUTE_DATA

private const val WINDOWS_EPOCH_OFFSET_100NS: Long = 116_444_736_000_000_000L

actual fun currentLocalHour(): Int = memScoped {
    val st = alloc<SYSTEMTIME>()
    GetLocalTime(st.ptr)
    st.wHour.toInt().coerceIn(0, 23)
}

actual fun currentLocalMinute(): Int = memScoped {
    val st = alloc<SYSTEMTIME>()
    GetLocalTime(st.ptr)
    st.wMinute.toInt().coerceIn(0, 59)
}

actual fun readLocalFileStat(path: String): LocalFileStat? = memScoped {
    val data = alloc<WIN32_FILE_ATTRIBUTE_DATA>()
    if (GetFileAttributesExW(path, GET_FILEEX_INFO_LEVELS.GetFileExInfoStandard, data.ptr) == 0) return null
    if ((data.dwFileAttributes.toInt() and FILE_ATTRIBUTE_DIRECTORY) != 0) return null
    val sizeBytes = (data.nFileSizeHigh.toLong() shl 32) or (data.nFileSizeLow.toLong() and 0xFFFF_FFFFL)
    val ft = (data.ftLastWriteTime.dwHighDateTime.toLong() shl 32) or
        (data.ftLastWriteTime.dwLowDateTime.toLong() and 0xFFFF_FFFFL)
    val mtimeMs = ((ft - WINDOWS_EPOCH_OFFSET_100NS) / 10_000L).coerceAtLeast(0L)
    LocalFileStat(sizeBytes = sizeBytes, modifiedAtEpochMs = mtimeMs)
}

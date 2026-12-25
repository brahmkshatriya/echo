@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.offline.source

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.wcstr
import platform.posix.FILE
import platform.posix.SEEK_SET
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix._fseeki64
import platform.posix._stat64
import platform.posix._wfopen
import platform.posix._wgetenv
import platform.posix._wstat64
import platform.windows.BY_HANDLE_FILE_INFORMATION
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.FILE_FLAG_BACKUP_SEMANTICS
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.FindClose
import platform.windows.FindFirstFileW
import platform.windows.FindNextFileW
import platform.windows.GetFileInformationByHandle
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.OPEN_EXISTING
import platform.windows.WIN32_FIND_DATAW

private fun toWindowsNativePath(path: String): String =
    normalizeFilesystemRootPath(path).replace('/', '\\')

internal actual fun nativeStatFile(path: String): NativeFileStat? = memScoped {
    val winPath = toWindowsNativePath(path)
    if (winPath.isEmpty()) return null
    val st = alloc<_stat64>()
    if (_wstat64(winPath.wcstr, st.ptr) != 0) return null
    val mode = st.st_mode.toInt() and S_IFMT
    val isDir = mode == S_IFDIR
    val mtimeMs = st.st_mtime * 1000L
    NativeFileStat(
        isDirectory = isDir,
        isRegularFile = mode == S_IFREG,
        sizeBytes = st.st_size,
        mtimeMs = mtimeMs,
        nodeKey = if (isDir) resolveWindowsNodeKey(winPath) else null,
    )
}

private fun resolveWindowsNodeKey(winPath: String): String? = memScoped {
    val shareMode = (FILE_SHARE_READ or FILE_SHARE_WRITE or FILE_SHARE_DELETE).toUInt()
    val handle = CreateFileW(
        lpFileName = winPath,
        dwDesiredAccess = 0u,
        dwShareMode = shareMode,
        lpSecurityAttributes = null,
        dwCreationDisposition = OPEN_EXISTING.toUInt(),
        dwFlagsAndAttributes = FILE_FLAG_BACKUP_SEMANTICS.toUInt(),
        hTemplateFile = null,
    )
    if (handle == null || handle == INVALID_HANDLE_VALUE) return null
    try {
        val info = alloc<BY_HANDLE_FILE_INFORMATION>()
        if (GetFileInformationByHandle(handle, info.ptr) == 0) return null
        "${info.dwVolumeSerialNumber}:${info.nFileIndexHigh}:${info.nFileIndexLow}"
    } finally {
        CloseHandle(handle)
    }
}

internal actual fun nativeOpenReadBinary(path: String): CPointer<FILE>? = memScoped {
    val winPath = path.replace('/', '\\')
    _wfopen(winPath.wcstr, "rb".wcstr)
}

internal actual fun nativeSeekFile(file: CPointer<FILE>, offset: Long): Boolean =
    _fseeki64(file, offset, SEEK_SET) == 0

internal actual fun nativeListDirectoryNames(dirPath: String): List<String>? = memScoped {
    val winDir = toWindowsNativePath(dirPath)
    if (winDir.isEmpty()) return null
    val pattern = if (winDir.endsWith('\\')) "$winDir*" else "$winDir\\*"
    val findData = alloc<WIN32_FIND_DATAW>()
    val handle = FindFirstFileW(pattern, findData.ptr)
    if (handle == null || handle == INVALID_HANDLE_VALUE) return null
    val names = mutableListOf<String>()
    try {
        do {
            names += findData.cFileName.toKString()
        } while (FindNextFileW(handle, findData.ptr) != 0)
    } finally {
        FindClose(handle)
    }
    names
}

internal actual fun nativeSuggestedMusicDirs(): List<Pair<String, String>> = memScoped {
    val home = _wgetenv("USERPROFILE".wcstr)?.toKString()?.trimEnd('\\', '/')?.takeIf { it.isNotEmpty() }
        ?: return emptyList()
    listOf("Music" to "$home\\Music")
}

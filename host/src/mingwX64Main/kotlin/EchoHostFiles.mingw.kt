@file:OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.EchoFileRoot
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.wcstr
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.posix.FILE
import platform.posix.SEEK_SET
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix._fseeki64
import platform.posix._stat64
import platform.posix._wfopen
import platform.posix._wgetenv
import platform.posix._wmkdir
import platform.posix._wremove
import platform.posix._wstat64
import platform.windows.BY_HANDLE_FILE_INFORMATION
import platform.windows.CloseHandle
import platform.windows.CreateEventW
import platform.windows.CreateFileW
import platform.windows.FILE_FLAG_BACKUP_SEMANTICS
import platform.windows.FILE_NOTIFY_CHANGE_CREATION
import platform.windows.FILE_NOTIFY_CHANGE_DIR_NAME
import platform.windows.FILE_NOTIFY_CHANGE_FILE_NAME
import platform.windows.FILE_NOTIFY_CHANGE_LAST_WRITE
import platform.windows.FILE_NOTIFY_CHANGE_SIZE
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.FindClose
import platform.windows.FindCloseChangeNotification
import platform.windows.FindFirstChangeNotificationW
import platform.windows.FindFirstFileW
import platform.windows.FindNextChangeNotification
import platform.windows.FindNextFileW
import platform.windows.GetCurrentProcessId
import platform.windows.GetFileInformationByHandle
import platform.windows.GetFinalPathNameByHandleW
import platform.windows.GetFullPathNameW
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.INFINITE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.MOVEFILE_REPLACE_EXISTING
import platform.windows.MOVEFILE_WRITE_THROUGH
import platform.windows.MoveFileExW
import platform.windows.OPEN_EXISTING
import platform.windows.SetEvent
import platform.windows.WAIT_FAILED
import platform.windows.WAIT_OBJECT_0
import platform.windows.WCHARVar
import platform.windows.WIN32_FIND_DATAW
import platform.windows.WaitForMultipleObjects

private const val WINDOWS_MAX_WAIT_OBJECTS: Int = 64
private const val WINDOWS_CANONICAL_BUF_CHARS: Int = 4096

private val WINDOWS_RECURSIVE_NOTIFY_FILTER: UInt = (
    FILE_NOTIFY_CHANGE_FILE_NAME or FILE_NOTIFY_CHANGE_DIR_NAME or
        FILE_NOTIFY_CHANGE_SIZE or FILE_NOTIFY_CHANGE_LAST_WRITE or FILE_NOTIFY_CHANGE_CREATION
    ).toUInt()

private fun toWindowsNativePath(path: String): String =
    normalizeFilesystemRootPath(path).replace('/', '\\')

internal actual fun nativeHostStatFile(path: String): NativeHostFileStat? = memScoped {
    val winPath = toWindowsNativePath(path)
    if (winPath.isEmpty()) return null
    val st = alloc<_stat64>()
    if (_wstat64(winPath.wcstr, st.ptr) != 0) return null
    val mode = st.st_mode.toInt() and S_IFMT
    val isDir = mode == S_IFDIR
    NativeHostFileStat(
        isDirectory = isDir,
        isRegularFile = mode == S_IFREG,
        sizeBytes = st.st_size,
        mtimeMs = st.st_mtime * 1000L,
        nodeKey = if (isDir) resolveWindowsNodeKey(winPath) else null,
    )
}

internal actual fun nativeHostCanReadDirectory(path: String): Boolean {
    val winPath = toWindowsNativePath(path)
    if (winPath.isEmpty() || nativeHostStatFile(path)?.isDirectory != true) return false
    val shareMode = (FILE_SHARE_READ or FILE_SHARE_WRITE or FILE_SHARE_DELETE).toUInt()
    val handle = CreateFileW(
        lpFileName = winPath,
        dwDesiredAccess = 1u, // FILE_LIST_DIRECTORY
        dwShareMode = shareMode,
        lpSecurityAttributes = null,
        dwCreationDisposition = OPEN_EXISTING.toUInt(),
        dwFlagsAndAttributes = FILE_FLAG_BACKUP_SEMANTICS.toUInt(),
        hTemplateFile = null,
    )
    if (handle == null || handle == INVALID_HANDLE_VALUE) return false
    CloseHandle(handle)
    return true
}

internal actual fun nativeHostCanonicalPath(path: String): String? = memScoped {
    val winPath = toWindowsNativePath(path)
    if (winPath.isEmpty()) return null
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
    val buf = allocArray<WCHARVar>(WINDOWS_CANONICAL_BUF_CHARS)
    val resolvedFromHandle = if (handle != null && handle != INVALID_HANDLE_VALUE) {
        try {
            val len = GetFinalPathNameByHandleW(handle, buf, WINDOWS_CANONICAL_BUF_CHARS.toUInt(), 0u).toInt()
            if (len in 1 until WINDOWS_CANONICAL_BUF_CHARS) buf.toKString() else null
        } finally {
            CloseHandle(handle)
        }
    } else {
        null
    }
    val rawResolved = resolvedFromHandle ?: run {
        val len = GetFullPathNameW(winPath, WINDOWS_CANONICAL_BUF_CHARS.toUInt(), buf, null).toInt()
        if (len in 1 until WINDOWS_CANONICAL_BUF_CHARS) buf.toKString() else return null
    }
    cleanWindowsExtendedPrefix(rawResolved).replace('\\', '/')
}

private fun cleanWindowsExtendedPrefix(raw: String): String = when {
    raw.startsWith("\\\\?\\UNC\\", ignoreCase = true) -> "\\\\" + raw.substring(8)
    raw.startsWith("\\\\?\\") -> raw.substring(4)
    else -> raw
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

internal actual fun nativeHostOpenReadBinary(path: String): CPointer<FILE>? = memScoped {
    _wfopen(path.replace('/', '\\').wcstr, "rb".wcstr)
}

internal actual fun nativeHostOpenWriteBinary(path: String): CPointer<FILE>? = memScoped {
    _wfopen(path.replace('/', '\\').wcstr, "wb".wcstr)
}

internal actual fun nativeHostSeekFile(file: CPointer<FILE>, offset: Long): Boolean =
    _fseeki64(file, offset, SEEK_SET) == 0

internal actual fun nativeHostListDirectoryNames(dirPath: String): List<String>? = memScoped {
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

internal actual fun nativeHostMkdirs(dirPath: String): Boolean = memScoped {
    val norm = dirPath.replace('/', '\\').trimEnd('\\')
    if (norm.isEmpty()) return false
    val isUnc = norm.startsWith("\\\\")
    val body = if (isUnc) norm.removePrefix("\\\\") else norm
    val parts = body.split('\\').filter(String::isNotEmpty)
    if (parts.isEmpty()) return false
    var current = if (isUnc) "\\\\" else ""
    var segmentCount = 0
    for (part in parts) {
        current = when {
            current.isEmpty() -> part
            current == "\\\\" -> "\\\\$part"
            else -> "$current\\$part"
        }
        segmentCount++
        if (isUnc && segmentCount <= 2) continue
        if (!isUnc && current.length == 2 && current[1] == ':') continue
        _wmkdir(current.wcstr)
    }
    nativeHostStatFile(norm)?.isDirectory == true
}

internal actual fun nativeHostDeleteFile(path: String): Boolean = memScoped {
    _wremove(path.replace('/', '\\').wcstr) == 0
}

internal actual fun nativeHostRenameFile(fromPath: String, toPath: String): Boolean =
    MoveFileExW(
        lpExistingFileName = fromPath.replace('/', '\\'),
        lpNewFileName = toPath.replace('/', '\\'),
        dwFlags = (MOVEFILE_REPLACE_EXISTING or MOVEFILE_WRITE_THROUGH).toUInt(),
    ) != 0

internal actual fun nativeHostCurrentPid(): Int = GetCurrentProcessId().toInt()

internal actual val nativeHostPathsCaseInsensitive: Boolean = true

internal actual val nativeHostSupportsDirectPaths: Boolean = true

internal actual fun nativeHostSuggestedMusicDirs(): List<Pair<String, String>> = memScoped {
    val home = _wgetenv("USERPROFILE".wcstr)?.toKString()?.trimEnd('\\', '/')?.takeIf(String::isNotEmpty)
        ?: return emptyList()
    listOf("Music" to "$home\\Music")
}

internal actual fun nativeHostCacheBaseDir(safePkg: String, safeExt: String): String = memScoped {
    val root = (
        _wgetenv("LOCALAPPDATA".wcstr)?.toKString()?.takeIf(String::isNotEmpty)
            ?: _wgetenv("TEMP".wcstr)?.toKString()?.takeIf(String::isNotEmpty)
            ?: "."
        ).replace('\\', '/').trimEnd('/')
    "$root/Echo/cache/ext-files/$safePkg/$safeExt"
}

internal actual fun createNativeRootAccessController(): NativeRootAccessController =
    NoOpNativeRootAccessController

private data class WindowsHostRootWatch(
    val rootId: String,
    val path: String,
    val handle: HANDLE,
)

private fun openWindowsHostRootWatches(roots: List<Pair<String, String>>): MutableList<WindowsHostRootWatch> {
    val active = mutableListOf<WindowsHostRootWatch>()
    for ([rootId, path] in roots) {
        if (active.size >= WINDOWS_MAX_WAIT_OBJECTS - 1) break
        val handle = FindFirstChangeNotificationW(path, 1, WINDOWS_RECURSIVE_NOTIFY_FILTER)
        if (handle != null && handle != INVALID_HANDLE_VALUE) {
            active += WindowsHostRootWatch(rootId, path, handle)
        }
    }
    return active
}

private fun waitWindowsHandles(cancelEvent: HANDLE, activeWatches: List<WindowsHostRootWatch>): UInt = memScoped {
    val count = 1 + activeWatches.size
    val handles = allocArray<HANDLEVar>(count)
    handles[0] = cancelEvent
    for (i in activeWatches.indices) {
        handles[i + 1] = activeWatches[i].handle
    }
    WaitForMultipleObjects(count.toUInt(), handles, 0, INFINITE)
}

@OptIn(DelicateCoroutinesApi::class)
internal actual fun observeNativeHostRoots(roots: List<EchoFileRoot>): Flow<String?> = channelFlow {
    val normalizedRoots = roots.mapNotNull { root ->
        val raw = resolveNativePathInput(root.uri) ?: return@mapNotNull null
        val winPath = toWindowsNativePath(raw)
        if (winPath.isEmpty()) null else (root.id to winPath)
    }
    if (normalizedRoots.isEmpty()) return@channelFlow
    val cancelEvent = CreateEventW(null, 1, 0, null) ?: return@channelFlow
    val stopped = AtomicInt(0)
    val watcherJob = launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
        val activeWatches = mutableListOf<WindowsHostRootWatch>()
        try {
            if (!isActive || stopped.load() != 0) return@launch
            activeWatches.addAll(openWindowsHostRootWatches(normalizedRoots))
            while (isActive && stopped.load() == 0 && activeWatches.isNotEmpty()) {
                val waitIndex = waitWindowsHandles(cancelEvent, activeWatches)
                if (waitIndex == WAIT_FAILED || stopped.load() != 0) break
                val signaledIndex = (waitIndex - WAIT_OBJECT_0).toInt()
                if (signaledIndex == 0) break
                val watchIdx = signaledIndex - 1
                if (watchIdx !in activeWatches.indices) continue
                val watch = activeWatches[watchIdx]
                trySend(watch.rootId)
                if (FindNextChangeNotification(watch.handle) == 0) {
                    activeWatches.forEach { FindCloseChangeNotification(it.handle) }
                    activeWatches.clear()
                    activeWatches.addAll(openWindowsHostRootWatches(normalizedRoots))
                }
            }
        } finally {
            stopped.store(1)
            activeWatches.forEach { FindCloseChangeNotification(it.handle) }
        }
    }
    try {
        watcherJob.join()
    } finally {
        withContext(NonCancellable) {
            if (stopped.exchange(1) == 0) SetEvent(cancelEvent)
            watcherJob.cancelAndJoin()
            CloseHandle(cancelEvent)
        }
    }
}

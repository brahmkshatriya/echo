@file:OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.EchoFileRoot
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.Flow
import platform.linux.IN_ATTRIB
import platform.linux.IN_CLOEXEC
import platform.linux.IN_CLOSE_WRITE
import platform.linux.IN_CREATE
import platform.linux.IN_DELETE
import platform.linux.IN_DELETE_SELF
import platform.linux.IN_IGNORED
import platform.linux.IN_ISDIR
import platform.linux.IN_MOVED_FROM
import platform.linux.IN_MOVED_TO
import platform.linux.IN_MOVE_SELF
import platform.linux.IN_NONBLOCK
import platform.linux.IN_Q_OVERFLOW
import platform.linux.inotify_add_watch
import platform.linux.inotify_event
import platform.linux.inotify_init1
import platform.linux.inotify_rm_watch
import platform.posix.EAGAIN
import platform.posix.EEXIST
import platform.posix.EINTR
import platform.posix.FILE
import platform.posix.POLLIN
import platform.posix.R_OK
import platform.posix.SEEK_SET
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.X_OK
import platform.posix.access
import platform.posix.close
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fopen
import platform.posix.free
import platform.posix.fseek
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.mkdir
import platform.posix.opendir
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.read
import platform.posix.readdir
import platform.posix.realpath
import platform.posix.rename
import platform.posix.stat
import platform.posix.unlink
import platform.posix.write

private const val MAX_LINUX_WATCH_DIRS: Int = 4096
private const val LINUX_MISSING_ROOT_RETRY_MS: Int = 2_000

private val LINUX_WATCH_MASK: UInt = (
    IN_CLOSE_WRITE or IN_MOVED_TO or IN_MOVED_FROM or IN_DELETE or
        IN_CREATE or IN_DELETE_SELF or IN_MOVE_SELF or IN_ATTRIB
    ).toUInt()
private val LINUX_DIR_ADD_MASK: UInt = (IN_CREATE or IN_MOVED_TO).toUInt()
private val LINUX_SELF_REMOVED_MASK: UInt = (IN_DELETE_SELF or IN_MOVE_SELF or IN_IGNORED).toUInt()
private val LINUX_CONTENT_CHANGE_MASK: UInt = (
    IN_CLOSE_WRITE or IN_MOVED_TO or IN_MOVED_FROM or IN_DELETE or
        IN_ATTRIB or IN_DELETE_SELF or IN_MOVE_SELF
    ).toUInt()

internal actual fun nativeHostStatFile(path: String): NativeHostFileStat? = memScoped {
    val st = alloc<stat>()
    if (stat(path, st.ptr) != 0) return null
    val mode = st.st_mode.toInt() and S_IFMT
    val mtimeMs = st.st_mtim.tv_sec * 1000L + st.st_mtim.tv_nsec / 1_000_000L
    NativeHostFileStat(
        isDirectory = mode == S_IFDIR,
        isRegularFile = mode == S_IFREG,
        sizeBytes = st.st_size,
        mtimeMs = mtimeMs,
        nodeKey = "${st.st_dev}:${st.st_ino}",
    )
}

internal actual fun nativeHostCanReadDirectory(path: String): Boolean =
    nativeHostStatFile(path)?.isDirectory == true && access(path, R_OK or X_OK) == 0

internal actual fun nativeHostCanonicalPath(path: String): String? {
    val resolved = realpath(path, null) ?: return null
    return try {
        resolved.toKString()
    } finally {
        free(resolved)
    }
}

internal actual fun nativeHostOpenReadBinary(path: String): CPointer<FILE>? = fopen(path, "rb")

internal actual fun nativeHostOpenWriteBinary(path: String): CPointer<FILE>? = fopen(path, "wb")

internal actual fun nativeHostSeekFile(file: CPointer<FILE>, offset: Long): Boolean =
    fseek(file, offset.convert(), SEEK_SET) == 0

internal actual fun nativeHostListDirectoryNames(dirPath: String): List<String>? {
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

internal actual fun nativeHostMkdirs(dirPath: String): Boolean {
    val clean = dirPath.trimEnd('/')
    if (clean.isEmpty()) return false
    var current = if (clean.startsWith('/')) "/" else ""
    for (part in clean.split('/').filter(String::isNotEmpty)) {
        current = if (current == "/" || current.isEmpty()) "$current$part" else "$current/$part"
        if (mkdir(current, 0x1EDu) != 0 && errno != EEXIST) {
            if (nativeHostStatFile(current)?.isDirectory != true) return false
        }
    }
    return true
}

internal actual fun nativeHostDeleteFile(path: String): Boolean = unlink(path) == 0

internal actual fun nativeHostRenameFile(fromPath: String, toPath: String): Boolean =
    rename(fromPath, toPath) == 0

internal actual fun nativeHostCurrentPid(): Int = getpid()

internal actual val nativeHostPathsCaseInsensitive: Boolean = false

internal actual val nativeHostSupportsDirectPaths: Boolean = true

internal actual fun nativeHostSuggestedMusicDirs(): List<Pair<String, String>> {
    val home = getenv("HOME")?.toKString()?.trimEnd('/')?.takeIf(String::isNotEmpty)
        ?: return emptyList()
    return listOf("Music" to "$home/Music")
}

internal actual fun nativeHostCacheBaseDir(safePkg: String, safeExt: String): String {
    val xdg = getenv("XDG_CACHE_HOME")?.toKString()?.takeIf(String::isNotEmpty)
    val home = getenv("HOME")?.toKString()?.takeIf(String::isNotEmpty) ?: "."
    val base = (xdg ?: "$home/.cache").trimEnd('/')
    return "$base/echo/ext-files/$safePkg/$safeExt"
}

internal actual fun createNativeRootAccessController(): NativeRootAccessController =
    NoOpNativeRootAccessController

private data class LinuxHostWatchedDir(val rootId: String, val path: String)

private class LinuxHostWakePipe(
    override val readFd: Int,
    writeFd: Int,
) : NativeHostWakePipe {
    private val wakeWriteFd = AtomicInt(writeFd)

    override fun signalAndCloseWriter() {
        val fd = wakeWriteFd.exchange(-1)
        if (fd < 0) return
        memScoped {
            val b = alloc<ByteVar>()
            b.value = 1
            write(fd, b.ptr, 1u.convert())
        }
        close(fd)
    }

    override fun closeReader() {
        close(readFd)
    }
}

private fun openLinuxHostWakePipe(): NativeHostWakePipe? = memScoped {
    val fds = allocArray<IntVar>(2)
    if (pipe(fds) == 0) LinuxHostWakePipe(readFd = fds[0], writeFd = fds[1]) else null
}

private class LinuxHostInotifyState(
    private val inotifyFd: Int,
    private val roots: List<Pair<String, String>>,
) {
    private val rootsById: Map<String, String> = roots.toMap()
    private val missingRoots = hashSetOf<String>()
    val wdToDir = mutableMapOf<Int, LinuxHostWatchedDir>()
    val pathToWd = mutableMapOf<String, Int>()

    fun rootPathFor(rootId: String): String? = rootsById[rootId]
    fun hasMissingRoots(): Boolean = missingRoots.isNotEmpty()

    fun registerAllRoots() {
        clearWatches()
        missingRoots.clear()
        for ([rootId, rootPath] in roots) {
            if (addTreeWatches(rootId, rootPath) == 0) missingRoots += rootId
        }
    }

    fun rebuildRootWatches(rootId: String) {
        val rootPath = rootsById[rootId] ?: return
        val toRemove = wdToDir.entries.filter { it.value.rootId == rootId }.map { it.key }
        for (wd in toRemove) removeWatch(wd, callKernelRm = true)
        if (addTreeWatches(rootId, rootPath) == 0) missingRoots += rootId else missingRoots.remove(rootId)
    }

    fun retryMissingRoots(changedRoots: MutableSet<String?>) {
        if (missingRoots.isEmpty()) return
        for (rootId in missingRoots.toList()) {
            val rootPath = rootsById[rootId] ?: continue
            if (addTreeWatches(rootId, rootPath) > 0) {
                missingRoots.remove(rootId)
                changedRoots += rootId
            }
        }
    }

    fun addTreeWatches(rootId: String, startPath: String): Int {
        val remaining = MAX_LINUX_WATCH_DIRS - wdToDir.size
        if (remaining <= 0) return 0
        var attached = 0
        for (dir in listNativeHostSubdirectories(startPath, remaining)) {
            val existingWd = pathToWd[dir]
            if (existingWd != null && wdToDir[existingWd]?.path == dir) {
                attached++
                continue
            }
            val wd = inotify_add_watch(inotifyFd, dir, LINUX_WATCH_MASK)
            if (wd < 0) continue
            val previous = wdToDir[wd]
            if (previous != null && previous.path != dir && pathToWd[previous.path] == wd) {
                pathToWd.remove(previous.path)
            }
            pathToWd[dir] = wd
            wdToDir[wd] = LinuxHostWatchedDir(rootId = rootId, path = dir)
            attached++
        }
        return attached
    }

    fun removeWatch(wd: Int, callKernelRm: Boolean) {
        val removed = wdToDir.remove(wd) ?: return
        if (pathToWd[removed.path] == wd) pathToWd.remove(removed.path)
        if (callKernelRm) inotify_rm_watch(inotifyFd, wd)
    }

    private fun clearWatches() {
        for (wd in wdToDir.keys.toList()) inotify_rm_watch(inotifyFd, wd)
        wdToDir.clear()
        pathToWd.clear()
    }
}

private fun processLinuxHostInotifyEvent(
    state: LinuxHostInotifyState,
    wd: Int,
    mask: UInt,
    name: String?,
    changedRoots: MutableSet<String?>,
    rootsToRebuild: MutableSet<String>,
) {
    if ((mask and IN_Q_OVERFLOW.toUInt()) != 0u) {
        state.registerAllRoots()
        changedRoots += null
        return
    }
    val watched = state.wdToDir[wd] ?: return
    if (name != null && name.startsWith(".") && !name.equals(".nomedia", ignoreCase = true)) return
    val isDir = (mask and IN_ISDIR.toUInt()) != 0u
    if (isDir && (mask and IN_MOVED_FROM.toUInt()) != 0u) {
        rootsToRebuild += watched.rootId
        changedRoots += watched.rootId
        return
    }
    if (isDir && (mask and LINUX_DIR_ADD_MASK) != 0u && !name.isNullOrEmpty()) {
        val childPath = joinChildPath(watched.path, name)
        if ((mask and IN_MOVED_TO.toUInt()) != 0u) {
            rootsToRebuild += watched.rootId
        } else {
            state.addTreeWatches(watched.rootId, childPath)
        }
        changedRoots += watched.rootId
        return
    }
    if ((mask and LINUX_SELF_REMOVED_MASK) != 0u) {
        val alreadyIgnored = (mask and IN_IGNORED.toUInt()) != 0u
        val isRootDir = watched.path == state.rootPathFor(watched.rootId)
        val wasMoved = (mask and IN_MOVE_SELF.toUInt()) != 0u
        state.removeWatch(wd, callKernelRm = !alreadyIgnored)
        if (isRootDir || wasMoved) rootsToRebuild += watched.rootId
        changedRoots += watched.rootId
        return
    }
    if ((mask and LINUX_CONTENT_CHANGE_MASK) != 0u) changedRoots += watched.rootId
}

private fun runLinuxHostInotifyLoop(
    inotifyFd: Int,
    wakeReadFd: Int,
    isStopped: () -> Boolean,
    normalizedRoots: List<Pair<String, String>>,
    onRootChanged: (String?) -> Unit,
) {
    val state = LinuxHostInotifyState(inotifyFd, normalizedRoots)
    state.registerAllRoots()
    val readBuffer = ByteArray(16 * 1024)
    val eventHeaderSize = sizeOf<inotify_event>().toInt()
    memScoped {
        val pollFds = allocArray<pollfd>(2)
        pollFds[0].fd = inotifyFd
        pollFds[0].events = POLLIN.toShort()
        pollFds[1].fd = wakeReadFd
        pollFds[1].events = POLLIN.toShort()
        while (!isStopped()) {
            pollFds[0].revents = 0
            pollFds[1].revents = 0
            val timeoutMs = if (state.hasMissingRoots()) LINUX_MISSING_ROOT_RETRY_MS else -1
            val ready = poll(pollFds, 2u.convert(), timeoutMs)
            if (ready < 0) {
                if (errno == EINTR) continue
                break
            }
            if (pollFds[1].revents.toInt() != 0) break
            val changedRoots = linkedSetOf<String?>()
            if (ready == 0) {
                state.retryMissingRoots(changedRoots)
            } else if ((pollFds[0].revents.toInt() and POLLIN) != 0) {
                drainLinuxHostInotify(inotifyFd, readBuffer, eventHeaderSize, state, changedRoots)
            }
            for (rootId in changedRoots) onRootChanged(rootId)
        }
    }
}

private fun drainLinuxHostInotify(
    inotifyFd: Int,
    readBuffer: ByteArray,
    eventHeaderSize: Int,
    state: LinuxHostInotifyState,
    changedRoots: MutableSet<String?>,
) {
    val rootsToRebuild = linkedSetOf<String>()
    while (true) {
        val bytesRead = readBuffer.usePinned { pinned ->
            read(inotifyFd, pinned.addressOf(0), readBuffer.size.convert()).toInt()
        }
        if (bytesRead <= 0) {
            if (bytesRead < 0 && (errno == EAGAIN || errno == EINTR)) break
            break
        }
        parseLinuxInotifyBatch(readBuffer, bytesRead, eventHeaderSize, state, changedRoots, rootsToRebuild)
    }
    for (rootId in rootsToRebuild) state.rebuildRootWatches(rootId)
}

private fun parseLinuxInotifyBatch(
    readBuffer: ByteArray,
    bytesRead: Int,
    eventHeaderSize: Int,
    state: LinuxHostInotifyState,
    changedRoots: MutableSet<String?>,
    rootsToRebuild: MutableSet<String>,
) {
    var offset = 0
    readBuffer.usePinned { pinned ->
        while (offset + eventHeaderSize <= bytesRead) {
            val event = pinned.addressOf(offset).reinterpret<inotify_event>().pointed
            val lenU = event.len
            val remaining = (bytesRead - offset - eventHeaderSize).toUInt()
            if (lenU > remaining) break
            val len = lenU.toInt()
            val name = extractInotifyEventName(readBuffer, offset + eventHeaderSize, len)
            processLinuxHostInotifyEvent(state, event.wd, event.mask, name, changedRoots, rootsToRebuild)
            offset += eventHeaderSize + len
        }
    }
}

private fun extractInotifyEventName(buf: ByteArray, start: Int, len: Int): String? {
    if (len <= 0) return null
    val end = start + len
    var nulPos = start
    while (nulPos < end && buf[nulPos] != 0.toByte()) nulPos++
    return if (nulPos > start) buf.decodeToString(start, nulPos) else null
}

internal actual fun observeNativeHostRoots(roots: List<EchoFileRoot>): Flow<String?> =
    observeNativeWithWakePipe(
        roots = roots,
        openWatcherFd = { inotify_init1(IN_NONBLOCK or IN_CLOEXEC) },
        closeWatcherFd = ::close,
        openWakePipe = ::openLinuxHostWakePipe,
        runLoop = ::runLinuxHostInotifyLoop,
    )

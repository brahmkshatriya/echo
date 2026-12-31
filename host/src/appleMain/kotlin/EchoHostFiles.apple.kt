@file:OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class, ExperimentalNativeApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.EchoFileRoot
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CArrayPointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.Flow
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.darwin.EVFILT_READ
import platform.darwin.EVFILT_VNODE
import platform.darwin.EV_ADD
import platform.darwin.EV_CLEAR
import platform.darwin.NOTE_ATTRIB
import platform.darwin.NOTE_DELETE
import platform.darwin.NOTE_EXTEND
import platform.darwin.NOTE_LINK
import platform.darwin.NOTE_RENAME
import platform.darwin.NOTE_REVOKE
import platform.darwin.NOTE_WRITE
import platform.darwin.kevent
import platform.darwin.kqueue
import platform.posix.EEXIST
import platform.posix.EINTR
import platform.posix.FILE
import platform.posix.O_EVTONLY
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
import platform.posix.open
import platform.posix.opendir
import platform.posix.pipe
import platform.posix.readdir
import platform.posix.realpath
import platform.posix.rename
import platform.posix.stat
import platform.posix.timespec
import platform.posix.unlink
import platform.posix.write

private const val MAX_APPLE_WATCH_DIRS: Int = 128
private const val APPLE_REBUILD_DEBOUNCE_MS: Long = 500L

private val APPLE_VNODE_FLAGS: UInt = (
    NOTE_WRITE or NOTE_DELETE or NOTE_EXTEND or NOTE_ATTRIB or NOTE_LINK or NOTE_RENAME or NOTE_REVOKE
    ).toUInt()

internal actual fun nativeHostStatFile(path: String): NativeHostFileStat? = memScoped {
    val st = alloc<stat>()
    if (stat(path, st.ptr) != 0) return null
    val mode = st.st_mode.toInt() and S_IFMT
    val mtimeMs = st.st_mtimespec.tv_sec.toLong() * 1000L + st.st_mtimespec.tv_nsec.toLong() / 1_000_000L
    NativeHostFileStat(
        isDirectory = mode == S_IFDIR,
        isRegularFile = mode == S_IFREG,
        sizeBytes = st.st_size.toLong(),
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

internal actual val nativeHostSupportsDirectPaths: Boolean
    get() = NativePlatform.osFamily != OsFamily.IOS

internal actual fun nativeHostSuggestedMusicDirs(): List<Pair<String, String>> {
    if (NativePlatform.osFamily == OsFamily.IOS) {
        val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String
        return if (!docs.isNullOrBlank()) listOf("Documents" to docs) else emptyList()
    }
    val home = getenv("HOME")?.toKString()?.trimEnd('/')?.takeIf(String::isNotEmpty)
        ?: return emptyList()
    return listOf("Music" to "$home/Music")
}

internal actual fun nativeHostCacheBaseDir(safePkg: String, safeExt: String): String {
    if (NativePlatform.osFamily == OsFamily.IOS) {
        val urls = NSFileManager.defaultManager.URLsForDirectory(NSCachesDirectory, NSUserDomainMask)
        val base = (urls.firstOrNull() as? NSURL)?.path?.trimEnd('/') ?: "."
        return "$base/Echo/ext-files/$safePkg/$safeExt"
    }
    val home = getenv("HOME")?.toKString()?.takeIf(String::isNotEmpty) ?: "."
    return "${home.trimEnd('/')}/Library/Caches/Echo/ext-files/$safePkg/$safeExt"
}

internal actual fun createNativeRootAccessController(): NativeRootAccessController =
    AppleSecurityScopedAccessController()

private class AppleSecurityScopedAccessController : NativeRootAccessController {
    private val activeUrls = AtomicReference<Map<String, NSURL>>(emptyMap())

    override fun acquire(rootId: String, uri: String, path: String) {
        if (rootId in activeUrls.load()) return
        val url = (if (isFileUri(uri)) NSURL.URLWithString(uri) else null)
            ?: NSURL.fileURLWithPath(path)
        if (!url.startAccessingSecurityScopedResource()) return
        while (true) {
            val current = activeUrls.load()
            if (rootId in current) {
                url.stopAccessingSecurityScopedResource()
                return
            }
            if (activeUrls.compareAndSet(current, current + (rootId to url))) return
        }
    }

    override fun release(rootId: String) {
        while (true) {
            val current = activeUrls.load()
            val removed = current[rootId] ?: return
            if (activeUrls.compareAndSet(current, current - rootId)) {
                removed.stopAccessingSecurityScopedResource()
                return
            }
        }
    }

    override fun releaseAll() {
        val previous = activeUrls.exchange(emptyMap())
        for (url in previous.values) {
            url.stopAccessingSecurityScopedResource()
        }
    }
}

private class AppleHostWakePipe(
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
            write(fd, b.ptr, 1u)
        }
        close(fd)
    }

    override fun closeReader() {
        close(readFd)
    }
}

private fun openAppleHostWakePipe(): NativeHostWakePipe? = memScoped {
    val fds = allocArray<IntVar>(2)
    if (pipe(fds) == 0) AppleHostWakePipe(readFd = fds[0], writeFd = fds[1]) else null
}

private fun registerAppleHostWakePipe(kq: Int, wakeReadFd: Int): Boolean = memScoped {
    val change = alloc<kevent>()
    change.ident = wakeReadFd.toULong()
    change.filter = EVFILT_READ.toShort()
    change.flags = (EV_ADD or EV_CLEAR).toUShort()
    change.fflags = 0u
    change.data = 0
    change.udata = null
    kevent(kq, change.ptr, 1, null, 0, null) >= 0
}

private fun closeAppleHostWatchedFds(watchedByFd: MutableMap<Int, String>) {
    for (fd in watchedByFd.keys) close(fd)
    watchedByFd.clear()
}

private fun rebuildAppleHostDirWatches(
    kq: Int,
    roots: List<Pair<String, String>>,
    watchedByFd: MutableMap<Int, String>,
) {
    closeAppleHostWatchedFds(watchedByFd)
    val opened = mutableListOf<Pair<Int, String>>()
    for ([rootId, rootPath] in roots) {
        val remaining = MAX_APPLE_WATCH_DIRS - opened.size
        if (remaining <= 0) break
        for (dirPath in listNativeHostSubdirectories(rootPath, remaining)) {
            val fd = open(dirPath, O_EVTONLY)
            if (fd >= 0) opened += fd to rootId
        }
    }
    if (opened.isEmpty()) return
    memScoped {
        val changes = allocArray<kevent>(opened.size)
        for (i in opened.indices) {
            val [fd, rootId] = opened[i]
            changes[i].ident = fd.toULong()
            changes[i].filter = EVFILT_VNODE.toShort()
            changes[i].flags = (EV_ADD or EV_CLEAR).toUShort()
            changes[i].fflags = APPLE_VNODE_FLAGS
            changes[i].data = 0
            changes[i].udata = null
            watchedByFd[fd] = rootId
        }
        kevent(kq, changes, opened.size, null, 0, null)
    }
}

private fun collectAppleHostEvents(
    events: CArrayPointer<kevent>,
    count: Int,
    wakeReadFd: Int,
    watchedByFd: Map<Int, String>,
    changedRoots: MutableSet<String>,
): Boolean {
    for (i in 0 until count) {
        val identFd = events[i].ident.toInt()
        if (identFd == wakeReadFd) return true
        watchedByFd[identFd]?.let { changedRoots += it }
    }
    return false
}

private fun runAppleHostKqueueLoop(
    kq: Int,
    wakeReadFd: Int,
    isStopped: () -> Boolean,
    roots: List<Pair<String, String>>,
    onRootChanged: (String?) -> Unit,
) {
    val watchedByFd = mutableMapOf<Int, String>()
    try {
        if (!registerAppleHostWakePipe(kq, wakeReadFd)) return
        rebuildAppleHostDirWatches(kq, roots, watchedByFd)
        var rebuildPending = false
        var rebuildDeadlineMs = 0L
        memScoped {
            val events = allocArray<kevent>(32)
            val timeout = alloc<timespec>()
            while (!isStopped()) {
                val timeoutPtr = computeAppleTimeout(
                    rebuildPending = rebuildPending,
                    rebuildDeadlineMs = rebuildDeadlineMs,
                    timeout = timeout,
                    onImmediateRebuild = {
                        rebuildAppleHostDirWatches(kq, roots, watchedByFd)
                        rebuildPending = false
                    },
                )
                val count = kevent(kq, null, 0, events, 32, timeoutPtr)
                if (count < 0) {
                    if (errno == EINTR) continue
                    break
                }
                if (count == 0) {
                    if (rebuildPending) {
                        rebuildAppleHostDirWatches(kq, roots, watchedByFd)
                        rebuildPending = false
                    }
                    continue
                }
                val changedRoots = linkedSetOf<String>()
                if (collectAppleHostEvents(events, count, wakeReadFd, watchedByFd, changedRoots)) return
                if (changedRoots.isEmpty()) continue
                rebuildPending = true
                rebuildDeadlineMs = hostFilesNowMs() + APPLE_REBUILD_DEBOUNCE_MS
                for (rootId in changedRoots) onRootChanged(rootId)
            }
        }
    } finally {
        closeAppleHostWatchedFds(watchedByFd)
    }
}

private fun computeAppleTimeout(
    rebuildPending: Boolean,
    rebuildDeadlineMs: Long,
    timeout: timespec,
    onImmediateRebuild: () -> Unit,
): CPointer<timespec>? {
    if (!rebuildPending) return null
    val remainingMs = (rebuildDeadlineMs - hostFilesNowMs()).coerceAtLeast(0L)
    if (remainingMs == 0L) {
        onImmediateRebuild()
        return null
    }
    timeout.tv_sec = (remainingMs / 1000L).convert()
    timeout.tv_nsec = ((remainingMs % 1000L) * 1_000_000L).convert()
    return timeout.ptr
}

internal actual fun observeNativeHostRoots(roots: List<EchoFileRoot>): Flow<String?> =
    observeNativeWithWakePipe(
        roots = roots,
        openWatcherFd = ::kqueue,
        closeWatcherFd = ::close,
        openWakePipe = ::openAppleHostWakePipe,
        runLoop = ::runAppleHostKqueueLoop,
    )

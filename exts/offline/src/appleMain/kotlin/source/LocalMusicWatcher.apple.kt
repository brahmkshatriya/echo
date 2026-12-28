@file:OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.offline.source

import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CArrayPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.Flow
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
import platform.posix.EINTR
import platform.posix.O_EVTONLY
import platform.posix.close
import platform.posix.errno
import platform.posix.open
import platform.posix.pipe
import platform.posix.timespec
import platform.posix.write

// Safely below macOS/iOS default RLIMIT_NOFILE (256) so opening watch FDs cannot exhaust process FDs.
private const val MAX_APPLE_WATCH_DIRS = 128
private const val APPLE_REBUILD_DEBOUNCE_MS = 500L

private val APPLE_VNODE_FLAGS: UInt = (
    NOTE_WRITE or
        NOTE_DELETE or
        NOTE_EXTEND or
        NOTE_ATTRIB or
        NOTE_LINK or
        NOTE_RENAME or
        NOTE_REVOKE
    ).toUInt()

private class AppleWakePipe(
    override val readFd: Int,
    writeFd: Int,
) : NativeWakePipe {
    private val wakeWriteFd = AtomicInt(writeFd)

    override fun signalAndCloseWriter() {
        val fd = wakeWriteFd.exchange(-1)
        if (fd >= 0) {
            memScoped {
                val b = alloc<ByteVar>()
                b.value = 1
                write(fd, b.ptr, 1u)
            }
            close(fd)
        }
    }

    override fun closeReader() {
        close(readFd)
    }
}

private fun openAppleWakePipe(): NativeWakePipe? = memScoped {
    val fds = allocArray<IntVar>(2)
    if (pipe(fds) == 0) AppleWakePipe(readFd = fds[0], writeFd = fds[1]) else null
}

private fun registerAppleWakePipe(kq: Int, wakeReadFd: Int): Boolean = memScoped {
    val change = alloc<kevent>()
    change.ident = wakeReadFd.toULong()
    change.filter = EVFILT_READ.toShort()
    change.flags = (EV_ADD or EV_CLEAR).toUShort()
    change.fflags = 0u
    change.data = 0
    change.udata = null
    kevent(kq, change.ptr, 1, null, 0, null) >= 0
}

private fun closeAppleWatchedFds(watchedByFd: MutableMap<Int, String>) {
    for (fd in watchedByFd.keys) {
        close(fd)
    }
    watchedByFd.clear()
}

private fun rebuildAppleDirWatches(
    kq: Int,
    roots: List<Pair<String, String>>,
    watchedByFd: MutableMap<Int, String>,
) {
    closeAppleWatchedFds(watchedByFd)
    val opened = mutableListOf<Pair<Int, String>>()
    for ([rootId, rootPath] in roots) {
        val remaining = MAX_APPLE_WATCH_DIRS - opened.size
        if (remaining <= 0) break
        for (dirPath in listNativeSubdirectories(rootPath, remaining)) {
            val fd = open(dirPath, O_EVTONLY)
            if (fd >= 0) {
                opened += fd to rootId
            }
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

private fun collectAppleEvents(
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

private fun runAppleKqueueLoop(
    kq: Int,
    wakeReadFd: Int,
    isStopped: () -> Boolean,
    roots: List<Pair<String, String>>,
    onRootChanged: (String?) -> Unit,
) {
    val watchedByFd = mutableMapOf<Int, String>()
    try {
        if (!registerAppleWakePipe(kq, wakeReadFd)) return
        rebuildAppleDirWatches(kq, roots, watchedByFd)

        var rebuildPending = false
        var rebuildDeadlineMs = 0L

        memScoped {
            val events = allocArray<kevent>(32)
            val timeout = alloc<timespec>()
            while (!isStopped()) {
                val timeoutPtr = if (rebuildPending) {
                    val remainingMs = (rebuildDeadlineMs - offlineNowMs()).coerceAtLeast(0L)
                    if (remainingMs == 0L) {
                        rebuildAppleDirWatches(kq, roots, watchedByFd)
                        rebuildPending = false
                        continue
                    }
                    timeout.tv_sec = (remainingMs / 1000L).convert()
                    timeout.tv_nsec = ((remainingMs % 1000L) * 1_000_000L).convert()
                    timeout.ptr
                } else {
                    null
                }

                val count = kevent(kq, null, 0, events, 32, timeoutPtr)
                if (count < 0) {
                    if (errno == EINTR) continue
                    break
                }
                if (count == 0) {
                    if (rebuildPending) {
                        rebuildAppleDirWatches(kq, roots, watchedByFd)
                        rebuildPending = false
                    }
                    continue
                }
                val changedRoots = linkedSetOf<String>()
                if (collectAppleEvents(events, count, wakeReadFd, watchedByFd, changedRoots)) return
                if (changedRoots.isEmpty()) continue
                rebuildPending = true
                rebuildDeadlineMs = offlineNowMs() + APPLE_REBUILD_DEBOUNCE_MS
                for (rootId in changedRoots) {
                    onRootChanged(rootId)
                }
            }
        }
    } finally {
        closeAppleWatchedFds(watchedByFd)
    }
}

internal actual fun observeNativeMusicRoots(roots: List<MusicRoot>): Flow<String?> =
    observeWithWakePipe(
        roots = roots,
        openWatcherFd = ::kqueue,
        closeWatcherFd = ::close,
        openWakePipe = ::openAppleWakePipe,
        runLoop = ::runAppleKqueueLoop,
    )

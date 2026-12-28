@file:OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.offline.source

import dev.brahmkshatriya.echo.offline.MusicRoot
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.set
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.windows.CloseHandle
import platform.windows.CreateEventW
import platform.windows.FILE_NOTIFY_CHANGE_CREATION
import platform.windows.FILE_NOTIFY_CHANGE_DIR_NAME
import platform.windows.FILE_NOTIFY_CHANGE_FILE_NAME
import platform.windows.FILE_NOTIFY_CHANGE_LAST_WRITE
import platform.windows.FILE_NOTIFY_CHANGE_SIZE
import platform.windows.FindCloseChangeNotification
import platform.windows.FindFirstChangeNotificationW
import platform.windows.FindNextChangeNotification
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.INFINITE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.SetEvent
import platform.windows.WAIT_FAILED
import platform.windows.WAIT_OBJECT_0
import platform.windows.WaitForMultipleObjects

private const val WINDOWS_MAX_WAIT_OBJECTS = 64

private val WINDOWS_RECURSIVE_NOTIFY_FILTER: UInt = (
    FILE_NOTIFY_CHANGE_FILE_NAME or
        FILE_NOTIFY_CHANGE_DIR_NAME or
        FILE_NOTIFY_CHANGE_SIZE or
        FILE_NOTIFY_CHANGE_LAST_WRITE or
        FILE_NOTIFY_CHANGE_CREATION
    ).toUInt()

private data class WindowsMusicWatch(
    val rootId: String,
    val path: String,
    val handle: HANDLE,
)

private fun openWindowsRootWatches(
    roots: List<Pair<String, String>>,
): MutableList<WindowsMusicWatch> {
    val active = mutableListOf<WindowsMusicWatch>()
    for ([rootId, path] in roots) {
        if (active.size >= WINDOWS_MAX_WAIT_OBJECTS - 1) break
        val handle = FindFirstChangeNotificationW(
            lpPathName = path,
            bWatchSubtree = 1,
            dwNotifyFilter = WINDOWS_RECURSIVE_NOTIFY_FILTER,
        )
        if (handle != null && handle != INVALID_HANDLE_VALUE) {
            active += WindowsMusicWatch(rootId = rootId, path = path, handle = handle)
        }
    }
    return active
}

private fun closeWindowsRootWatches(watches: MutableList<WindowsMusicWatch>) {
    for (watch in watches) {
        FindCloseChangeNotification(watch.handle)
    }
    watches.clear()
}

@OptIn(DelicateCoroutinesApi::class)
internal actual fun observeNativeMusicRoots(roots: List<MusicRoot>): Flow<String?> = callbackFlow {
    val normalizedRoots = roots.mapNotNull { root ->
        val raw = normalizeFilesystemRootPath(fileUriToPath(root.uri)).replace('/', '\\')
        if (raw.isEmpty()) null else (root.id to raw)
    }
    if (normalizedRoots.isEmpty()) {
        close()
        return@callbackFlow
    }

    val cancelEvent = CreateEventW(null, 1, 0, null)
    if (cancelEvent == null) {
        close()
        return@callbackFlow
    }

    val stopped = AtomicInt(0)
    val remainingCancelEventOwners = AtomicInt(2)
    fun releaseCancelEvent() {
        if (remainingCancelEventOwners.addAndFetch(-1) == 0) {
            CloseHandle(cancelEvent)
        }
    }

    val watcherJob = launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
        val activeWatches = mutableListOf<WindowsMusicWatch>()
        try {
            if (!isActive || stopped.load() != 0) return@launch
            activeWatches.addAll(openWindowsRootWatches(normalizedRoots))
            while (isActive && stopped.load() == 0 && activeWatches.isNotEmpty()) {
                val waitIndex = memScoped {
                    val count = 1 + activeWatches.size
                    val handles = allocArray<HANDLEVar>(count)
                    handles[0] = cancelEvent
                    for (i in activeWatches.indices) {
                        handles[i + 1] = activeWatches[i].handle
                    }
                    WaitForMultipleObjects(count.toUInt(), handles, 0, INFINITE)
                }
                if (waitIndex == WAIT_FAILED || stopped.load() != 0) break
                val signaledIndex = (waitIndex - WAIT_OBJECT_0).toInt()
                if (signaledIndex == 0) break
                val watchIdx = signaledIndex - 1
                if (watchIdx !in activeWatches.indices) continue

                val watch = activeWatches[watchIdx]
                trySend(watch.rootId)
                if (FindNextChangeNotification(watch.handle) == 0) {
                    closeWindowsRootWatches(activeWatches)
                    activeWatches.addAll(openWindowsRootWatches(normalizedRoots))
                }
            }
        } finally {
            stopped.store(1)
            closeWindowsRootWatches(activeWatches)
            releaseCancelEvent()
            this@callbackFlow.close()
        }
    }

    awaitClose {
        try {
            if (stopped.exchange(1) == 0) {
                SetEvent(cancelEvent)
            }
            watcherJob.cancel()
        } finally {
            releaseCancelEvent()
        }
    }
}

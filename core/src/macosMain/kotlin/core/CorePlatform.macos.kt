@file:OptIn(ExperimentalAtomicApi::class, ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.app.extensions.ECHO_APP_BINARY_NAME
import dev.brahmkshatriya.echo.app.extensions.ECHO_CORE_BINARY_NAME
import dev.brahmkshatriya.echo.app.platform.desktopCacheDir
import dev.brahmkshatriya.echo.app.platform.desktopDeleteQuietly
import dev.brahmkshatriya.echo.app.platform.desktopEnsureDirectories
import dev.brahmkshatriya.echo.app.platform.desktopReadBytes
import dev.brahmkshatriya.echo.app.platform.desktopWriteBytesAtomic
import dev.brahmkshatriya.echo.app.platform.generateDesktopCsprngHex
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.darwin._NSGetExecutablePath
import platform.posix.ECHILD
import platform.posix.EINTR
import platform.posix.EPERM
import platform.posix.FD_CLOEXEC
import platform.posix.F_SETFD
import platform.posix.LOCK_EX
import platform.posix.LOCK_NB
import platform.posix.LOCK_UN
import platform.posix.MAP_FAILED
import platform.posix.MAP_SHARED
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_TRUNC
import platform.posix.PROT_READ
import platform.posix.PROT_WRITE
import platform.posix.SIGPIPE
import platform.posix.SIG_IGN
import platform.posix.S_IRUSR
import platform.posix.S_IWUSR
import platform.posix.WNOHANG
import platform.posix.X_OK
import platform.posix._SC_OPEN_MAX
import platform.posix._exit
import platform.posix.access
import platform.posix.close
import platform.posix.closedir
import platform.posix.dup2
import platform.posix.errno
import platform.posix.execv
import platform.posix.fcntl
import platform.posix.flock
import platform.posix.fork
import platform.posix.ftruncate
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.kill
import platform.posix.memcpy
import platform.posix.memset
import platform.posix.mmap
import platform.posix.munmap
import platform.posix.open
import platform.posix.opendir
import platform.posix.readdir
import platform.posix.realpath
import platform.posix.setsid
import platform.posix.signal
import platform.posix.sysconf
import platform.posix.unlink
import platform.posix.waitpid
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

private const val SHM_HEADER_BYTES = 32
private const val DAEMON_LOCK_FILE = "echo-core.daemon.lock"
private const val SHM_VIDEO_PREFIX = "echo_video_"
private val trackedDetachedPids = AtomicReference<List<Int>>(emptyList())

actual val isCoreSplitSupported: Boolean = true
actual val coreExecutableFileName: String = ECHO_CORE_BINARY_NAME
actual val uiExecutableFileName: String = ECHO_APP_BINARY_NAME

actual fun coreCurrentPid(): Int = getpid()

actual fun coreCurrentExecutablePath(): String? = memScoped {
    val bufSize = alloc<UIntVar>()
    bufSize.value = 4096u
    val raw = allocArray<ByteVar>(4096)
    if (_NSGetExecutablePath(raw, bufSize.ptr) != 0) return null
    val resolved = allocArray<ByteVar>(4096)
    val canon = realpath(raw, resolved)
    (canon ?: raw).toKString()
}

actual fun coreResolveSiblingExecutablePath(binaryName: String): String? {
    val self = coreCurrentExecutablePath() ?: return null
    val dir = self.substringBeforeLast('/', "")
    if (dir.isEmpty()) return null
    val candidates = listOf(
        "$dir/$binaryName",
        "$dir/$binaryName.kexe",
    )
    return candidates.firstOrNull { path -> access(path, X_OK) == 0 }
}

actual fun coreSetProcessName(name: String) = Unit

actual fun coreTrimNativeHeap() = Unit

actual fun coreHasGraphicalDisplay(): Boolean {
    val sshConnection = getenv("SSH_CONNECTION")?.toKString()?.trim().orEmpty()
    val display = getenv("DISPLAY")?.toKString()?.trim().orEmpty()
    if (sshConnection.isNotEmpty() && display.isEmpty()) return false
    return true
}

actual fun coreSpawnDetached(executablePath: String, args: List<String>): Boolean {
    val keepLogs = getenv("ECHO_CORE_LOG")?.toKString() == "1"
    val maxFdToClose = computeMaxFdToCloseMac()
    return memScoped {
        val cExe = executablePath.cstr.ptr
        val cDevNull = "/dev/null".cstr.ptr
        val argv = allocArray<CPointerVar<ByteVar>>(args.size + 2)
        argv[0] = cExe
        for (i in args.indices) {
            argv[i + 1] = args[i].cstr.ptr
        }
        argv[args.size + 1] = null
        val status = allocArray<IntVar>(1)

        val firstFork = fork()
        if (firstFork < 0) return@memScoped false
        if (firstFork > 0) {
            reapFirstForkChildMac(firstFork, status)
            return@memScoped true
        }
        // Child process: strictly async-signal-safe POSIX calls until execv/_exit.
        setsid()
        val secondFork = fork()
        if (secondFork < 0) _exit(127)
        if (secondFork > 0) _exit(0)

        val devNull = open(cDevNull, O_RDWR)
        if (devNull >= 0) {
            dup2(devNull, 0)
            if (!keepLogs) {
                dup2(devNull, 1)
                dup2(devNull, 2)
            }
            if (devNull > 2) close(devNull)
        }
        for (fd in 3..maxFdToClose) {
            close(fd)
        }
        execv(cExe, argv)
        _exit(127)
        false
    }
}

private fun computeMaxFdToCloseMac(): Int {
    var highest = 2
    val dir = opendir("/dev/fd")
    if (dir != null) {
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val fdNum = entry.pointed.d_name.toKString().toIntOrNull() ?: continue
                if (fdNum > highest) highest = fdNum
            }
        } finally {
            closedir(dir)
        }
    }
    val rawLimit = sysconf(_SC_OPEN_MAX)
    val cap = if (rawLimit > 3L) rawLimit.coerceAtMost(65_536L).toInt() else 65_536
    return maxOf(highest + 64, 4_096).coerceAtMost(cap)
}

private fun reapFirstForkChildMac(pid: Int, status: CPointer<IntVar>) {
    while (true) {
        val waited = waitpid(pid, status, 0)
        if (waited == pid) return
        if (waited < 0) {
            val err = errno
            if (err == EINTR) continue
            if (err != ECHILD) trackDetachedPidMac(pid)
            return
        }
    }
}

private fun trackDetachedPidMac(pid: Int) {
    while (true) {
        val current = trackedDetachedPids.load()
        if (pid in current) return
        if (trackedDetachedPids.compareAndSet(current, current + pid)) return
    }
}

actual fun coreIsPidAlive(pid: Int): Boolean =
    pid > 0 && (kill(pid, 0) == 0 || errno == EPERM)

actual fun coreCacheDir(): String {
    val dir = desktopCacheDir()
    desktopEnsureDirectories(dir)
    return dir
}

actual fun coreReadBytesFile(path: String): ByteArray? =
    runCatching { desktopReadBytes(path) }.getOrNull()

actual fun coreWriteBytesFileAtomic(
    path: String,
    bytes: ByteArray,
    privateOwnerOnly: Boolean,
): Boolean = runCatching {
    desktopWriteBytesAtomic(path, bytes, privateOwnerOnly = privateOwnerOnly)
    true
}.getOrDefault(false)

actual fun coreDeleteFile(path: String) {
    desktopDeleteQuietly(path)
}

actual fun coreGenerateTokenHex(byteCount: Int): String =
    generateDesktopCsprngHex(byteCount)

actual fun coreIgnoreSigPipe() {
    signal(SIGPIPE, SIG_IGN)
}

actual fun coreConfigureProcessEnvironment(isCore: Boolean) = Unit

actual fun coreReapZombieChildren() {
    val snapshot = trackedDetachedPids.load()
    if (snapshot.isEmpty()) return
    val reaped = hashSetOf<Int>()
    memScoped {
        val status = allocArray<IntVar>(1)
        for (pid in snapshot) {
            val res = waitpid(pid, status, WNOHANG)
            if (res > 0 || (res < 0 && errno == ECHILD)) {
                reaped += pid
            }
        }
    }
    if (reaped.isEmpty()) return
    while (true) {
        val current = trackedDetachedPids.load()
        val next = current.filterNot { it in reaped }
        if (trackedDetachedPids.compareAndSet(current, next)) return
    }
}

actual fun coreAcquireDaemonLock(): AutoCloseable? {
    val lockPath = coreCacheFilePath(DAEMON_LOCK_FILE)
    val fd = open(lockPath, O_CREAT or O_RDWR, (S_IRUSR or S_IWUSR))
    if (fd < 0) return null
    fcntl(fd, F_SETFD, FD_CLOEXEC)
    if (flock(fd, LOCK_EX or LOCK_NB) != 0) {
        close(fd)
        return null
    }
    return AutoCloseable {
        flock(fd, LOCK_UN)
        close(fd)
    }
}

actual fun coreReapStaleShmFiles() {
    val cacheDir = coreCacheDir()
    val dir = opendir(cacheDir) ?: return
    val selfPid = getpid()
    try {
        while (true) {
            val entry = readdir(dir) ?: break
            val name = entry.pointed.d_name.toKString()
            if (!name.startsWith(SHM_VIDEO_PREFIX) || !name.endsWith(".shm")) continue
            val pid = name.removePrefix(SHM_VIDEO_PREFIX).substringBefore('_').toIntOrNull() ?: continue
            if (pid > 0 && pid != selfPid && !coreIsPidAlive(pid)) {
                unlink("$cacheDir/$name")
            }
        }
    } finally {
        closedir(dir)
    }
}

private fun macShmFilePath(name: String): String {
    val clean = name.trimStart('/').replace('/', '_')
    return "${coreCacheDir()}/$clean.shm"
}

private class MacShmVideoWriter(
    override val name: String,
    override val capacityBytes: Int,
    private val mapped: COpaquePointer,
) : CoreShmVideoWriter {
    @Volatile
    private var closed = false
    private var seq = 0L
    private val memoryFence = AtomicInt(0)

    override fun publishFrame(width: Int, height: Int, stride: Int, bgra: ByteArray): Long {
        if (closed) return seq
        val payloadBytes = bgra.size
        if (payloadBytes <= 0 || SHM_HEADER_BYTES + payloadBytes > capacityBytes) return seq
        val base: CPointer<ByteVar> = mapped.reinterpret()
        val seqPtr: CPointer<LongVar> = base.reinterpret()
        val intsPtr: CPointer<IntVar> = (base + 8)!!.reinterpret()
        val pixelPtr: CPointer<ByteVar> = (base + SHM_HEADER_BYTES)!!
        val oddSeq = seq + 1L
        seqPtr.pointed.value = oddSeq
        memoryFence.addAndFetch(1)
        intsPtr[0] = width
        intsPtr[1] = height
        intsPtr[2] = stride
        intsPtr[3] = payloadBytes
        bgra.usePinned { pinned ->
            memcpy(pixelPtr, pinned.addressOf(0), payloadBytes.convert())
        }
        memoryFence.addAndFetch(1)
        val evenSeq = oddSeq + 1L
        seqPtr.pointed.value = evenSeq
        memoryFence.addAndFetch(1)
        seq = evenSeq
        return evenSeq
    }

    override fun close() {
        if (closed) return
        closed = true
        munmap(mapped, capacityBytes.convert())
        unlink(macShmFilePath(name))
    }
}

private class MacShmVideoReader(
    private val capacityBytes: Int,
    private val mapped: COpaquePointer,
) : CoreShmVideoReader {
    @Volatile
    private var closed = false
    private val memoryFence = AtomicInt(0)
    private var frameBuffer = ByteArray(0)

    override fun readLatestFrame(lastSeq: Long): CoreVideoFrame? {
        if (closed) return null
        val base: CPointer<ByteVar> = mapped.reinterpret()
        val seqPtr: CPointer<LongVar> = base.reinterpret()
        val intsPtr: CPointer<IntVar> = (base + 8)!!.reinterpret()
        val pixelPtr: CPointer<ByteVar> = (base + SHM_HEADER_BYTES)!!
        repeat(3) {
            val seqBefore = seqPtr.pointed.value
            memoryFence.addAndFetch(1)
            if (seqBefore == 0L || (seqBefore and 1L) != 0L || seqBefore == lastSeq) return null
            val width = intsPtr[0]
            val height = intsPtr[1]
            val stride = intsPtr[2]
            val size = intsPtr[3]
            if (width <= 0 || height <= 0 || stride <= 0 || size <= 0 || SHM_HEADER_BYTES + size > capacityBytes) {
                return null
            }
            val buf = if (frameBuffer.size == size) {
                frameBuffer
            } else {
                ByteArray(size).also { frameBuffer = it }
            }
            buf.usePinned { pinned ->
                memcpy(pinned.addressOf(0), pixelPtr, size.convert())
            }
            memoryFence.addAndFetch(1)
            val seqAfter = seqPtr.pointed.value
            if (seqBefore == seqAfter) {
                return CoreVideoFrame(seqAfter, width, height, stride, buf)
            }
        }
        return null
    }

    override fun close() {
        if (closed) return
        closed = true
        munmap(mapped, capacityBytes.convert())
        frameBuffer = ByteArray(0)
    }
}

actual fun createCoreShmVideoWriter(name: String, maxBytes: Int): CoreShmVideoWriter? {
    val total = (SHM_HEADER_BYTES + maxBytes).coerceAtLeast(4096)
    val path = macShmFilePath(name)
    unlink(path)
    val fd = open(path, O_CREAT or O_RDWR or O_TRUNC, (S_IRUSR or S_IWUSR))
    if (fd < 0) return null
    if (ftruncate(fd, total.convert()) != 0) {
        close(fd)
        unlink(path)
        return null
    }
    val mapped = mmap(null, total.convert(), PROT_READ or PROT_WRITE, MAP_SHARED, fd, 0)
    close(fd)
    if (mapped == null || mapped == MAP_FAILED) {
        unlink(path)
        return null
    }
    memset(mapped, 0, SHM_HEADER_BYTES.convert())
    return MacShmVideoWriter(name, total, mapped)
}

actual fun openCoreShmVideoReader(name: String, sizeBytes: Int): CoreShmVideoReader? {
    if (sizeBytes < SHM_HEADER_BYTES) return null
    val fd = open(macShmFilePath(name), O_RDONLY)
    if (fd < 0) return null
    val mapped = mmap(null, sizeBytes.convert(), PROT_READ, MAP_SHARED, fd, 0)
    close(fd)
    if (mapped == null || mapped == MAP_FAILED) return null
    return MacShmVideoReader(sizeBytes, mapped)
}

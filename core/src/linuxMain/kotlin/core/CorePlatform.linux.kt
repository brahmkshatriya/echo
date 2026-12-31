@file:OptIn(ExperimentalAtomicApi::class, ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.app.extensions.ECHO_APP_BINARY_NAME
import dev.brahmkshatriya.echo.app.extensions.ECHO_CORE_BINARY_NAME
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.linux.PR_SET_NAME
import platform.linux.flock
import platform.linux.prctl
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
import platform.posix.O_WRONLY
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
import platform.posix.chmod
import platform.posix.close
import platform.posix.closedir
import platform.posix.dlsym
import platform.posix.dup2
import platform.posix.errno
import platform.posix.execv
import platform.posix.fcntl
import platform.posix.fork
import platform.posix.ftruncate
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.kill
import platform.posix.memcpy
import platform.posix.memset
import platform.posix.mkdir
import platform.posix.mmap
import platform.posix.munmap
import platform.posix.open
import platform.posix.opendir
import platform.posix.read
import platform.posix.readdir
import platform.posix.readlink
import platform.posix.rename
import platform.posix.setenv
import platform.posix.setsid
import platform.posix.signal
import platform.posix.size_t
import platform.posix.sysconf
import platform.posix.unlink
import platform.posix.waitpid
import platform.posix.write
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

private const val SHM_HEADER_BYTES = 32
private const val HEX_DIGITS = "0123456789abcdef"
private const val MESA_EGL_VENDOR_JSON = "/usr/share/glvnd/egl_vendor.d/50_mesa.json"
private const val DEFAULT_SKIKO_GPU_CACHE_LIMIT = "10M"
private const val DEFAULT_MALLOC_ARENA_MAX = "2"
private const val DEFAULT_MALLOC_THRESHOLD_BYTES = "65536"
private const val DAEMON_LOCK_FILE = "echo-core.daemon.lock"
private const val SHM_VIDEO_PREFIX = "echo_video_"

private val trackedDetachedPids = AtomicReference<List<Int>>(emptyList())

actual val isCoreSplitSupported: Boolean = true
actual val coreExecutableFileName: String = ECHO_CORE_BINARY_NAME
actual val uiExecutableFileName: String = ECHO_APP_BINARY_NAME

actual fun coreCurrentPid(): Int = getpid()

actual fun coreCurrentExecutablePath(): String? = memScoped {
    val buf = allocArray<ByteVar>(4096)
    val len = readlink("/proc/self/exe", buf, 4095.convert()).toInt()
    if (len <= 0) return null
    buf[len] = 0
    buf.toKString()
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

actual fun coreSetProcessName(name: String) {
    memScoped {
        val truncated = name.take(15)
        prctl(PR_SET_NAME, truncated.cstr.ptr, 0, 0, 0).let { }
    }
}

private val coreLinuxMallocTrimFn: CPointer<CFunction<(size_t) -> Int>>? by lazy {
    dlsym(null, "malloc_trim")?.reinterpret()
}

actual fun coreTrimNativeHeap() {
    coreLinuxMallocTrimFn?.invoke(0u.convert()).let { }
}

actual fun coreHasGraphicalDisplay(): Boolean {
    val display = getenv("DISPLAY")?.toKString()?.trim().orEmpty()
    val wayland = getenv("WAYLAND_DISPLAY")?.toKString()?.trim().orEmpty()
    return display.isNotEmpty() || wayland.isNotEmpty()
}

actual fun coreSpawnDetached(executablePath: String, args: List<String>): Boolean {
    setenv("MALLOC_ARENA_MAX", DEFAULT_MALLOC_ARENA_MAX, 0)
    setenv("MALLOC_TRIM_THRESHOLD_", DEFAULT_MALLOC_THRESHOLD_BYTES, 0)
    setenv("MALLOC_MMAP_THRESHOLD_", DEFAULT_MALLOC_THRESHOLD_BYTES, 0)
    val keepLogs = getenv("ECHO_CORE_LOG")?.toKString() == "1"
    val maxFdToClose = computeMaxFdToCloseLinux()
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
            reapFirstForkChild(firstFork, status)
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

private fun computeMaxFdToCloseLinux(): Int {
    var highest = 2
    val dir = opendir("/proc/self/fd")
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

private fun reapFirstForkChild(pid: Int, status: CPointer<IntVar>) {
    while (true) {
        val waited = waitpid(pid, status, 0)
        if (waited == pid) return
        if (waited < 0) {
            val err = errno
            if (err == EINTR) continue
            if (err != ECHILD) trackDetachedPid(pid)
            return
        }
    }
}

private fun trackDetachedPid(pid: Int) {
    while (true) {
        val current = trackedDetachedPids.load()
        if (pid in current) return
        if (trackedDetachedPids.compareAndSet(current, current + pid)) return
    }
}

actual fun coreIsPidAlive(pid: Int): Boolean =
    pid > 0 && (kill(pid, 0) == 0 || errno == EPERM)

actual fun coreCacheDir(): String {
    val xdg = getenv("XDG_CACHE_HOME")?.toKString()?.trimEnd('/')?.takeIf { it.isNotBlank() }
    val base = xdg ?: getenv("HOME")?.toKString()?.trimEnd('/')?.let { "$it/.cache" } ?: "/tmp"
    val dir = "$base/echo"
    ensureDirTree(dir)
    return dir
}

private fun ensureDirTree(path: String) {
    if (path.isEmpty()) return
    val parts = path.split('/').filter { it.isNotEmpty() }
    var current = if (path.startsWith('/')) "" else "."
    for (part in parts) {
        current = "$current/$part"
        mkdir(current, 0x1EDu) // 0755
    }
}

actual fun coreReadBytesFile(path: String): ByteArray? {
    val fd = open(path, O_RDONLY)
    if (fd < 0) return null
    try {
        val chunks = ArrayList<ByteArray>()
        var total = 0
        val buf = ByteArray(8192)
        while (true) {
            val n = buf.usePinned { pinned ->
                read(fd, pinned.addressOf(0), buf.size.convert()).toInt()
            }
            if (n < 0) return null
            if (n == 0) break
            chunks.add(buf.copyOf(n))
            total += n
        }
        val out = ByteArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(out, offset)
            offset += chunk.size
        }
        return out
    } finally {
        close(fd)
    }
}

actual fun coreWriteBytesFileAtomic(
    path: String,
    bytes: ByteArray,
    privateOwnerOnly: Boolean,
): Boolean {
    val parent = path.substringBeforeLast('/', "")
    if (parent.isNotEmpty()) ensureDirTree(parent)
    val tmpPath = "$path.tmp.${getpid()}"
    val mode = if (privateOwnerOnly) (S_IRUSR or S_IWUSR) else 0x1A4 // 0644
    val fd = open(tmpPath, O_WRONLY or O_CREAT or O_TRUNC, mode)
    if (fd < 0) return false
    var ok = true
    try {
        var written = 0
        bytes.usePinned { pinned ->
            while (written < bytes.size) {
                val n = write(fd, pinned.addressOf(written), (bytes.size - written).convert()).toInt()
                if (n <= 0) {
                    ok = false
                    break
                }
                written += n
            }
        }
    } finally {
        close(fd)
    }
    if (!ok) {
        unlink(tmpPath)
        return false
    }
    if (privateOwnerOnly) {
        chmod(tmpPath, (S_IRUSR or S_IWUSR).convert())
    }
    if (rename(tmpPath, path) != 0) {
        unlink(tmpPath)
        return false
    }
    return true
}

actual fun coreDeleteFile(path: String) {
    unlink(path)
}

actual fun coreGenerateTokenHex(byteCount: Int): String {
    val bytes = ByteArray(byteCount)
    val fd = open("/dev/urandom", O_RDONLY)
    if (fd >= 0) {
        try {
            var offset = 0
            bytes.usePinned { pinned ->
                while (offset < bytes.size) {
                    val n = read(fd, pinned.addressOf(offset), (bytes.size - offset).convert()).toInt()
                    if (n <= 0) break
                    offset += n
                }
            }
        } finally {
            close(fd)
        }
    }
    val chars = CharArray(byteCount * 2)
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        chars[i * 2] = HEX_DIGITS[v ushr 4]
        chars[i * 2 + 1] = HEX_DIGITS[v and 0x0F]
    }
    return chars.concatToString()
}

actual fun coreIgnoreSigPipe() {
    signal(SIGPIPE, SIG_IGN)
}

actual fun coreConfigureProcessEnvironment(isCore: Boolean) {
    setenv("MALLOC_ARENA_MAX", DEFAULT_MALLOC_ARENA_MAX, 0)
    setenv("MALLOC_TRIM_THRESHOLD_", DEFAULT_MALLOC_THRESHOLD_BYTES, 0)
    setenv("MALLOC_MMAP_THRESHOLD_", DEFAULT_MALLOC_THRESHOLD_BYTES, 0)
    if (isCore) return
    setenv("SKIKO_GPU_RESOURCE_CACHE_LIMIT", DEFAULT_SKIKO_GPU_CACHE_LIMIT, 0)
    preferMesaEglOnHybridLaptop()
}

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
    val dir = opendir("/dev/shm") ?: return
    val selfPid = getpid()
    try {
        while (true) {
            val entry = readdir(dir) ?: break
            val name = entry.pointed.d_name.toKString()
            if (!name.startsWith(SHM_VIDEO_PREFIX)) continue
            val pid = name.removePrefix(SHM_VIDEO_PREFIX).substringBefore('_').toIntOrNull() ?: continue
            if (pid > 0 && pid != selfPid && !coreIsPidAlive(pid)) {
                unlink("/dev/shm/$name")
            }
        }
    } finally {
        closedir(dir)
    }
}

private fun preferMesaEglOnHybridLaptop() {
    if (getenv("__EGL_VENDOR_LIBRARY_FILENAMES") != null) return
    if (getenv("__NV_PRIME_RENDER_OFFLOAD") != null) return
    if (getenv("__GLX_VENDOR_LIBRARY_NAME") != null) return
    val fd = open(MESA_EGL_VENDOR_JSON, O_RDONLY)
    if (fd < 0) return
    close(fd)

    var hasMesaBootGpu = false
    var hasSecondaryNvidia = false
    var hasNvidiaBootGpu = false
    for (card in 0..7) {
        val vendor = coreReadTextFile("/sys/class/drm/card$card/device/vendor")?.trim()?.lowercase()
            ?: continue
        val isBootVga = coreReadTextFile("/sys/class/drm/card$card/device/boot_vga")?.trim() == "1"
        when (vendor) {
            "0x8086", "0x1002" -> if (isBootVga) hasMesaBootGpu = true
            "0x10de" -> if (isBootVga) hasNvidiaBootGpu = true else hasSecondaryNvidia = true
        }
    }
    if (hasMesaBootGpu && hasSecondaryNvidia && !hasNvidiaBootGpu) {
        setenv("__EGL_VENDOR_LIBRARY_FILENAMES", MESA_EGL_VENDOR_JSON, 0)
    }
}

private fun shmFilePath(name: String): String {
    val clean = name.trimStart('/').replace('/', '_')
    return "/dev/shm/$clean"
}

private class LinuxShmVideoWriter(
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
        memoryFence.store(1)
        intsPtr[0] = width
        intsPtr[1] = height
        intsPtr[2] = stride
        intsPtr[3] = payloadBytes
        bgra.usePinned { pinned ->
            memcpy(pixelPtr, pinned.addressOf(0), payloadBytes.convert())
        }
        memoryFence.store(1)
        val evenSeq = oddSeq + 1L
        seqPtr.pointed.value = evenSeq
        memoryFence.store(1)
        seq = evenSeq
        return evenSeq
    }

    override fun close() {
        if (closed) return
        closed = true
        munmap(mapped, capacityBytes.convert())
        unlink(shmFilePath(name))
    }
}

private class LinuxShmVideoReader(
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
            memoryFence.store(1)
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
            memoryFence.store(1)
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
    val path = shmFilePath(name)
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
    return LinuxShmVideoWriter(name, total, mapped)
}

actual fun openCoreShmVideoReader(name: String, sizeBytes: Int): CoreShmVideoReader? {
    if (sizeBytes < SHM_HEADER_BYTES) return null
    val fd = open(shmFilePath(name), O_RDONLY)
    if (fd < 0) return null
    val mapped = mmap(null, sizeBytes.convert(), PROT_READ, MAP_SHARED, fd, 0)
    close(fd)
    if (mapped == null || mapped == MAP_FAILED) return null
    return LinuxShmVideoReader(sizeBytes, mapped)
}

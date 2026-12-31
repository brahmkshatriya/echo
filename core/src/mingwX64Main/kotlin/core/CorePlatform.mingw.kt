@file:OptIn(ExperimentalAtomicApi::class, ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.app.extensions.ECHO_APP_BINARY_NAME
import dev.brahmkshatriya.echo.app.extensions.ECHO_CORE_BINARY_NAME
import dev.brahmkshatriya.echo.app.platform.desktopCacheDir
import dev.brahmkshatriya.echo.app.platform.desktopDeleteQuietly
import dev.brahmkshatriya.echo.app.platform.desktopEnsureDirectories
import dev.brahmkshatriya.echo.app.platform.desktopIsExistingRegularFile
import dev.brahmkshatriya.echo.app.platform.desktopReadBytes
import dev.brahmkshatriya.echo.app.platform.desktopWriteBytesAtomic
import dev.brahmkshatriya.echo.app.platform.generateDesktopCsprngHex
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix.memcpy
import platform.posix.memset
import platform.windows.CREATE_NEW_PROCESS_GROUP
import platform.windows.CREATE_NO_WINDOW
import platform.windows.CloseHandle
import platform.windows.CreateFileMappingW
import platform.windows.CreateMutexW
import platform.windows.CreateProcessW
import platform.windows.DETACHED_PROCESS
import platform.windows.DWORDVar
import platform.windows.ERROR_ALREADY_EXISTS
import platform.windows.FILE_MAP_ALL_ACCESS
import platform.windows.FILE_MAP_READ
import platform.windows.GetCurrentProcessId
import platform.windows.GetExitCodeProcess
import platform.windows.GetLastError
import platform.windows.GetModuleFileNameW
import platform.windows.GetProcessWindowStation
import platform.windows.HANDLE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.MapViewOfFile
import platform.windows.OpenFileMappingW
import platform.windows.OpenProcess
import platform.windows.PAGE_READWRITE
import platform.windows.PROCESS_INFORMATION
import platform.windows.PROCESS_QUERY_LIMITED_INFORMATION
import platform.windows.ReleaseMutex
import platform.windows.STARTUPINFOW
import platform.windows.STILL_ACTIVE
import platform.windows.UnmapViewOfFile
import platform.windows.WCHARVar
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi

private const val SHM_HEADER_BYTES = 32
private const val DAEMON_LOCK_MUTEX_NAME = "Local\\dev.brahmkshatriya.echo.core.daemon.lock"

actual val isCoreSplitSupported: Boolean = true
actual val coreExecutableFileName: String = "$ECHO_CORE_BINARY_NAME.exe"
actual val uiExecutableFileName: String = "$ECHO_APP_BINARY_NAME.exe"

actual fun coreCurrentPid(): Int = GetCurrentProcessId().toInt()

actual fun coreCurrentExecutablePath(): String? = memScoped {
    val buf = allocArray<WCHARVar>(32768)
    val len = GetModuleFileNameW(null, buf, 32767u)
    if (len == 0u) return null
    buf.toKStringFromUtf16()
}

actual fun coreResolveSiblingExecutablePath(binaryName: String): String? {
    val self = coreCurrentExecutablePath() ?: return null
    val dir = self.substringBeforeLast('\\', self.substringBeforeLast('/', ""))
    if (dir.isEmpty()) return null
    val candidate = "$dir\\$binaryName"
    return candidate.takeIf(::desktopIsExistingRegularFile)
}

actual fun coreSetProcessName(name: String) = Unit

actual fun coreTrimNativeHeap() = Unit

actual fun coreHasGraphicalDisplay(): Boolean =
    GetProcessWindowStation() != null

actual fun coreSpawnDetached(executablePath: String, args: List<String>): Boolean = memScoped {
    val commandLine = buildString {
        append(quoteWindowsArg(executablePath))
        for (arg in args) {
            append(' ')
            append(quoteWindowsArg(arg))
        }
    }
    val cmdWide = commandLine.wcstr.getPointer(this)
    val startupInfo = alloc<STARTUPINFOW>()
    memset(startupInfo.ptr, 0, sizeOf<STARTUPINFOW>().convert())
    startupInfo.cb = sizeOf<STARTUPINFOW>().convert()
    val procInfo = alloc<PROCESS_INFORMATION>()
    memset(procInfo.ptr, 0, sizeOf<PROCESS_INFORMATION>().convert())
    val flags = (DETACHED_PROCESS or CREATE_NEW_PROCESS_GROUP or CREATE_NO_WINDOW).toUInt()
    val ok = CreateProcessW(
        null,
        cmdWide,
        null,
        null,
        0,
        flags,
        null,
        null,
        startupInfo.ptr,
        procInfo.ptr,
    ) != 0
    if (ok) {
        CloseHandle(procInfo.hProcess)
        CloseHandle(procInfo.hThread)
    }
    ok
}

private fun quoteWindowsArg(arg: String): String {
    if (arg.isNotEmpty() && arg.none { it == ' ' || it == '\t' || it == '"' }) return arg
    return buildString {
        append('"')
        var backslashes = 0
        for (ch in arg) {
            when (ch) {
                '\\' -> backslashes++
                '"' -> {
                    repeat(backslashes * 2 + 1) { append('\\') }
                    append('"')
                    backslashes = 0
                }
                else -> {
                    repeat(backslashes) { append('\\') }
                    backslashes = 0
                    append(ch)
                }
            }
        }
        repeat(backslashes * 2) { append('\\') }
        append('"')
    }
}

actual fun coreIsPidAlive(pid: Int): Boolean {
    if (pid <= 0) return false
    val handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION.toUInt(), 0, pid.toUInt()) ?: return false
    return try {
        memScoped {
            val exitCode = alloc<DWORDVar>()
            GetExitCodeProcess(handle, exitCode.ptr) != 0 && exitCode.value == STILL_ACTIVE
        }
    } finally {
        CloseHandle(handle)
    }
}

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

actual fun coreIgnoreSigPipe() = Unit

actual fun coreConfigureProcessEnvironment(isCore: Boolean) = Unit

actual fun coreReapZombieChildren() = Unit

actual fun coreAcquireDaemonLock(): AutoCloseable? {
    val handle = CreateMutexW(null, 1, DAEMON_LOCK_MUTEX_NAME) ?: return null
    if (GetLastError() == ERROR_ALREADY_EXISTS.toUInt()) {
        CloseHandle(handle)
        return null
    }
    return AutoCloseable {
        ReleaseMutex(handle)
        CloseHandle(handle)
    }
}

actual fun coreReapStaleShmFiles() = Unit

private fun winShmName(name: String): String =
    "Local\\${name.trimStart('/').replace('/', '_')}"

private class WindowsShmVideoWriter(
    override val name: String,
    override val capacityBytes: Int,
    private val handle: HANDLE,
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
        UnmapViewOfFile(mapped)
        CloseHandle(handle)
    }
}

private class WindowsShmVideoReader(
    private val capacityBytes: Int,
    private val handle: HANDLE,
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
        UnmapViewOfFile(mapped)
        CloseHandle(handle)
        frameBuffer = ByteArray(0)
    }
}

actual fun createCoreShmVideoWriter(name: String, maxBytes: Int): CoreShmVideoWriter? {
    val total = (SHM_HEADER_BYTES + maxBytes).coerceAtLeast(4096)
    val handle = CreateFileMappingW(
        INVALID_HANDLE_VALUE,
        null,
        PAGE_READWRITE.toUInt(),
        0u,
        total.toUInt(),
        winShmName(name),
    ) ?: return null
    val mapped = MapViewOfFile(handle, FILE_MAP_ALL_ACCESS.toUInt(), 0u, 0u, total.convert())
    if (mapped == null) {
        CloseHandle(handle)
        return null
    }
    memset(mapped, 0, SHM_HEADER_BYTES.convert())
    return WindowsShmVideoWriter(name, total, handle, mapped)
}

actual fun openCoreShmVideoReader(name: String, sizeBytes: Int): CoreShmVideoReader? {
    if (sizeBytes < SHM_HEADER_BYTES) return null
    val handle = OpenFileMappingW(FILE_MAP_READ.toUInt(), 0, winShmName(name)) ?: return null
    val mapped = MapViewOfFile(handle, FILE_MAP_READ.toUInt(), 0u, 0u, sizeBytes.convert())
    if (mapped == null) {
        CloseHandle(handle)
        return null
    }
    return WindowsShmVideoReader(sizeBytes, handle, mapped)
}

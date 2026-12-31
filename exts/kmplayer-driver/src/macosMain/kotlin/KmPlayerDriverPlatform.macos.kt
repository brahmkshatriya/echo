@file:OptIn(ExperimentalAtomicApi::class, ExperimentalForeignApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.extensions.kmplayer.driver

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import platform.posix.AF_INET
import platform.posix.EINTR
import platform.posix.EPERM
import platform.posix.IPPROTO_TCP
import platform.posix.SHUT_RDWR
import platform.posix.SIGPIPE
import platform.posix.SIG_IGN
import platform.posix.SOCK_STREAM
import platform.posix.TCP_NODELAY
import platform.posix.close
import platform.posix.connect
import platform.posix.errno
import platform.posix.getenv
import platform.posix.kill
import platform.posix.memset
import platform.posix.read
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.signal
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.write
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

internal actual val desktopDriverPlatformName: String = "macos"
internal actual val desktopDriverSupportsVideoShm: Boolean = false

internal actual fun desktopDriverIgnoreSigPipe() {
    signal(SIGPIPE, SIG_IGN)
}

internal actual fun desktopDriverEnv(name: String): String? =
    getenv(name)?.toKString()?.takeIf(String::isNotEmpty)

internal actual fun desktopDriverIsPidAlive(pid: Int): Boolean =
    pid > 0 && (kill(pid, 0) == 0 || errno == EPERM)

internal actual fun desktopDriverCacheDir(cacheName: String): String? {
    val home = getenv("HOME")?.toKString()?.takeIf(String::isNotEmpty) ?: "."
    return "${home.trimEnd('/')}/Library/Caches/KMPlayer/$cacheName"
}

internal actual fun desktopDriverTrimNativeHeap() = Unit

internal actual fun desktopDriverCleanupStaleShm() = Unit

internal actual fun connectDesktopDriverSocket(port: Int): DesktopDriverTcpSocket {
    val fd = socket(AF_INET, SOCK_STREAM, 0)
    check(fd >= 0) { "socket() failed (errno=$errno)" }
    memScoped {
        val one = alloc<IntVar>()
        one.value = 1
        setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, one.ptr, sizeOf<IntVar>().convert())

        val addr = alloc<sockaddr_in>()
        memset(addr.ptr, 0, sizeOf<sockaddr_in>().convert())
        addr.sin_len = sizeOf<sockaddr_in>().convert()
        addr.sin_family = AF_INET.convert()
        addr.sin_port = (((port and 0xFF) shl 8) or ((port ushr 8) and 0xFF)).toUShort()
        addr.sin_addr.s_addr = 0x0100007Fu
        val rc = connect(fd, addr.ptr.reinterpret<sockaddr>(), sizeOf<sockaddr_in>().convert())
        if (rc != 0) {
            val err = errno
            close(fd)
            error("connect(127.0.0.1:$port) failed (errno=$err)")
        }
    }
    return MacDriverTcpSocket(fd)
}

private class MacDriverTcpSocket(
    private val fd: Int,
) : FramedDesktopDriverTcpSocket() {
    private val closed = AtomicBoolean(false)

    override fun readSome(dest: ByteArray, offset: Int, length: Int): Int {
        while (!closed.load()) {
            val n = dest.usePinned { pinned ->
                read(fd, pinned.addressOf(offset), length.convert()).toInt()
            }
            if (n < 0 && errno == EINTR) continue
            return n
        }
        return 0
    }

    override fun writeSome(src: ByteArray, offset: Int, length: Int): Int {
        while (!closed.load()) {
            val n = src.usePinned { pinned ->
                write(fd, pinned.addressOf(offset), length.convert()).toInt()
            }
            if (n < 0 && errno == EINTR) continue
            check(n > 0) { "Driver socket write failed (errno=$errno)" }
            return n
        }
        return 0
    }

    override fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        shutdown(fd, SHUT_RDWR)
        close(fd)
    }
}

internal actual fun createDesktopShmVideoController(dispatcher: CoroutineDispatcher): DriverShmVideoController? = null

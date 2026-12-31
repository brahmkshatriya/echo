package dev.brahmkshatriya.echo.core

const val ECHO_UI_CHILD_ARG: String = "--ui-child"
const val ECHO_CORE_NO_TRAY_ARG: String = "--no-tray"
const val ECHO_CORE_LOCK_FILE: String = "echo-core.lock"
const val ECHO_CORE_TRAY_ICON_CACHE_FILE: String = "echo-core-tray-32.bgra"

internal inline fun closeQuietly(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
    }
}

class CoreVideoFrame(
    val seq: Long,
    val width: Int,
    val height: Int,
    val stride: Int,
    val bgra: ByteArray,
)

interface CoreShmVideoWriter : AutoCloseable {
    val name: String
    val capacityBytes: Int
    fun publishFrame(width: Int, height: Int, stride: Int, bgra: ByteArray): Long
}

interface CoreShmVideoReader : AutoCloseable {
    fun readLatestFrame(lastSeq: Long): CoreVideoFrame?
}

expect val isCoreSplitSupported: Boolean
expect val coreExecutableFileName: String
expect val uiExecutableFileName: String

expect fun coreCurrentPid(): Int
expect fun coreCurrentExecutablePath(): String?
expect fun coreResolveSiblingExecutablePath(binaryName: String): String?
expect fun coreSetProcessName(name: String)
expect fun coreTrimNativeHeap()
expect fun coreSpawnDetached(executablePath: String, args: List<String>): Boolean
expect fun coreIsPidAlive(pid: Int): Boolean
expect fun coreCacheDir(): String
expect fun coreReadBytesFile(path: String): ByteArray?
expect fun coreWriteBytesFileAtomic(
    path: String,
    bytes: ByteArray,
    privateOwnerOnly: Boolean = true,
): Boolean
expect fun coreDeleteFile(path: String)
expect fun coreGenerateTokenHex(byteCount: Int = 16): String
expect fun coreIgnoreSigPipe()
expect fun coreConfigureProcessEnvironment(isCore: Boolean)
expect fun coreReapZombieChildren()
expect fun coreHasGraphicalDisplay(): Boolean
expect fun coreAcquireDaemonLock(): AutoCloseable?
expect fun coreReapStaleShmFiles()

expect fun createCoreShmVideoWriter(name: String, maxBytes: Int): CoreShmVideoWriter?
expect fun openCoreShmVideoReader(name: String, sizeBytes: Int): CoreShmVideoReader?

fun coreCacheFilePath(fileName: String): String =
    "${coreCacheDir().trimEnd('/', '\\')}/$fileName"

fun coreReadTextFile(path: String): String? =
    coreReadBytesFile(path)?.decodeToString()

fun coreWriteTextFileAtomic(
    path: String,
    content: String,
    privateOwnerOnly: Boolean = true,
): Boolean = coreWriteBytesFileAtomic(path, content.encodeToByteArray(), privateOwnerOnly)

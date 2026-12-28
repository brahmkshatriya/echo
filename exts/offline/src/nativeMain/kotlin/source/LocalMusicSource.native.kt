@file:OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.offline.source

import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.audio.AudioMetadataParser
import dev.brahmkshatriya.echo.offline.audio.RandomAccessSource
import dev.brahmkshatriya.echo.offline.audio.fnv1a64Hex
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import dev.brahmkshatriya.kmpstorage.KmpStorage
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.posix.FILE
import platform.posix.fclose
import platform.posix.fread

internal data class NativeFileStat(
    val isDirectory: Boolean,
    val isRegularFile: Boolean,
    val sizeBytes: Long,
    val mtimeMs: Long,
    val nodeKey: String? = null,
)

internal expect fun nativeStatFile(path: String): NativeFileStat?

internal expect fun nativeOpenReadBinary(path: String): CPointer<FILE>?

internal expect fun nativeSeekFile(file: CPointer<FILE>, offset: Long): Boolean

internal expect fun nativeListDirectoryNames(dirPath: String): List<String>?

internal expect fun nativeSuggestedMusicDirs(): List<Pair<String, String>>

internal expect fun observeNativeMusicRoots(roots: List<MusicRoot>): Flow<String?>

internal interface NativeWakePipe {
    val readFd: Int
    fun signalAndCloseWriter()
    fun closeReader()
}

@OptIn(DelicateCoroutinesApi::class)
internal fun observeWithWakePipe(
    roots: List<MusicRoot>,
    openWatcherFd: () -> Int,
    closeWatcherFd: (Int) -> Unit,
    openWakePipe: () -> NativeWakePipe?,
    runLoop: (
        watcherFd: Int,
        wakeReadFd: Int,
        isStopped: () -> Boolean,
        normalizedRoots: List<Pair<String, String>>,
        onRootChanged: (String?) -> Unit,
    ) -> Unit,
): Flow<String?> = callbackFlow {
    val normalizedRoots = roots.mapNotNull { root ->
        val path = normalizeFilesystemRootPath(fileUriToPath(root.uri))
        if (path.isEmpty()) null else (root.id to path)
    }
    if (normalizedRoots.isEmpty()) {
        close()
        return@callbackFlow
    }

    val watcherFd = openWatcherFd()
    if (watcherFd < 0) {
        close()
        return@callbackFlow
    }

    val wakePipe = openWakePipe()
    if (wakePipe == null) {
        closeWatcherFd(watcherFd)
        close()
        return@callbackFlow
    }

    val stopped = AtomicBoolean(false)
    val watcherJob = launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
        try {
            if (!isActive || stopped.load()) return@launch
            runLoop(
                watcherFd,
                wakePipe.readFd,
                { !isActive || stopped.load() },
                normalizedRoots,
            ) { rootId ->
                trySend(rootId)
            }
        } finally {
            stopped.store(true)
            wakePipe.signalAndCloseWriter()
            wakePipe.closeReader()
            closeWatcherFd(watcherFd)
            this@callbackFlow.close()
        }
    }

    awaitClose {
        stopped.store(true)
        wakePipe.signalAndCloseWriter()
        watcherJob.cancel()
    }
}

internal fun listNativeSubdirectories(rootPath: String, maxDirs: Int): List<String> {
    if (maxDirs <= 0) return emptyList()
    val normalizedRoot = normalizeFilesystemRootPath(rootPath)
    if (normalizedRoot.isEmpty()) return emptyList()
    val rootStat = nativeStatFile(normalizedRoot) ?: return emptyList()
    if (!rootStat.isDirectory) return emptyList()

    val result = mutableListOf<String>()
    val seenNodes = hashSetOf<String>()
    val queue = ArrayDeque<Pair<String, Int>>()
    queue.addLast(normalizedRoot to 0)
    seenNodes += rootStat.nodeKey ?: normalizedRoot

    while (queue.isNotEmpty() && result.size < maxDirs) {
        val (dirPath, depth) = queue.removeFirst()
        result += dirPath
        if (result.size >= maxDirs || depth >= MAX_SCAN_DIRECTORY_DEPTH) continue
        val names = nativeListDirectoryNames(dirPath) ?: continue
        for (name in names) {
            if (result.size + queue.size >= maxDirs) break
            if (name == "." || name == ".." || name.startsWith(".")) continue
            val childPath = joinChildPath(dirPath, name)
            val stat = nativeStatFile(childPath) ?: continue
            if (!stat.isDirectory) continue
            val nodeId = stat.nodeKey ?: childPath
            if (!seenNodes.add(nodeId)) continue
            queue.addLast(childPath to (depth + 1))
        }
    }
    return result
}

private data class PendingNativeDir(
    val dirPath: String,
    val relDir: String,
    val depth: Int,
)

/**
 * Direct filesystem [LocalMusicSource] shared by Linux, macOS, Windows, and iOS native targets.
 */
class NativeLocalMusicSource : LocalMusicSource {
    override val supportsFolderPicker: Boolean = true

    override suspend fun suggestedDefaultRoots(): List<MusicRoot> = withContext(Dispatchers.IO) {
        nativeSuggestedMusicDirs().mapNotNull { [label, path] ->
            val stat = nativeStatFile(path) ?: return@mapNotNull null
            if (!stat.isDirectory) return@mapNotNull null
            rootForPath(path, labelOverride = label)
        }
    }

    override suspend fun pickFolder(): MusicRoot? = null

    override suspend fun hasReadAccess(root: MusicRoot): Boolean = withContext(Dispatchers.IO) {
        val path = normalizeFilesystemRootPath(fileUriToPath(root.uri))
        if (path.isEmpty()) return@withContext false
        val stat = nativeStatFile(path) ?: return@withContext false
        if (!stat.isDirectory) return@withContext false
        nativeListDirectoryNames(path) != null
    }

    override fun observeRoots(roots: List<MusicRoot>): Flow<String?> =
        observeNativeMusicRoots(roots)

    override suspend fun scanRoot(
        root: MusicRoot,
        ignoreNomedia: Boolean,
        onDiscovered: (Int) -> Unit,
    ): ScannedFolderListing = withContext(Dispatchers.IO) {
        val rootPath = normalizeFilesystemRootPath(fileUriToPath(root.uri))
        if (rootPath.isEmpty()) return@withContext ScannedFolderListing()
        val rootStat = nativeStatFile(rootPath)
        if (rootStat == null || !rootStat.isDirectory) return@withContext ScannedFolderListing()

        val listing = ScannedListingBuilder()
        val seenNodes = hashSetOf(rootStat.nodeKey ?: rootPath)
        val queue = ArrayDeque<PendingNativeDir>()
        queue.addLast(PendingNativeDir(rootPath, "", depth = 0))

        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (dirPath, relDir, depth) = queue.removeFirst()
            val names = nativeListDirectoryNames(dirPath) ?: continue
            if (ignoreNomedia && names.any { it.equals(".nomedia", ignoreCase = true) }) continue

            for (name in names) {
                if (name == "." || name == ".." || name.startsWith(".")) continue
                val childPath = joinChildPath(dirPath, name)
                val stat = nativeStatFile(childPath) ?: continue
                val childRel = if (relDir.isEmpty()) name else "$relDir/$name"
                if (stat.isDirectory) {
                    val nodeId = stat.nodeKey ?: childPath
                    if (depth < MAX_SCAN_DIRECTORY_DEPTH && seenNodes.add(nodeId)) {
                        queue.addLast(PendingNativeDir(childPath, childRel, depth + 1))
                    }
                    continue
                }
                if (!stat.isRegularFile) continue
                val ext = name.substringAfterLast('.', "").lowercase()
                val entry = ScannedFileEntry(
                    rootId = root.id,
                    relativePath = normalizeRelativePath(childRel),
                    fileName = name,
                    parentRelativeDir = normalizeRelativePath(relDir),
                    playUri = pathToFileUri(childPath),
                    sizeBytes = stat.sizeBytes,
                    mtimeMs = stat.mtimeMs,
                    mimeType = AudioMetadataParser.mimeTypeForExtension(ext),
                )
                if (listing.add(entry) && listing.audioCount % 25 == 0) {
                    onDiscovered(listing.audioCount)
                }
            }
        }
        onDiscovered(listing.audioCount)
        listing.build()
    }

    override suspend fun openRandomAccess(entry: ScannedFileEntry): RandomAccessSource? =
        openNativeRandomAccess(fileUriToPath(entry.playUri), entry.sizeBytes)

    override suspend fun openRandomAccessByPath(
        rootId: String,
        relativePath: String,
        storedPlayUri: String,
    ): RandomAccessSource? = openNativeRandomAccess(fileUriToPath(storedPlayUri), -1L)

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        storedUri: String,
        maxBytes: Int,
    ): String? = withContext(Dispatchers.IO) {
        val path = fileUriToPath(storedUri)
        val stat = nativeStatFile(path) ?: return@withContext null
        if (!stat.isRegularFile || stat.sizeBytes <= 0L) return@withContext null
        val len = stat.sizeBytes.coerceAtMost(maxBytes.toLong()).toInt()
        val file = nativeOpenReadBinary(path) ?: return@withContext null
        try {
            val buf = ByteArray(len)
            val read = buf.usePinned { pinned ->
                fread(pinned.addressOf(0), 1.convert(), len.convert(), file).toInt()
            }
            if (read <= 0) null else buf.copyOf(read).decodeToString()
        } finally {
            fclose(file)
        }
    }

    private suspend fun openNativeRandomAccess(path: String, sizeHint: Long): RandomAccessSource? =
        withContext(Dispatchers.IO) {
            val stat = nativeStatFile(path) ?: return@withContext null
            if (!stat.isRegularFile) return@withContext null
            val file = nativeOpenReadBinary(path) ?: return@withContext null
            val size = stat.sizeBytes.takeIf { it >= 0L } ?: sizeHint
            PosixRandomAccessSource(file, size)
        }

    companion object {
        fun rootForPath(path: String, labelOverride: String? = null): MusicRoot {
            val normalized = normalizeFilesystemRootPath(path).ifEmpty { "/" }
            val label = labelOverride?.takeIf { it.isNotBlank() }
                ?: normalized.trimEnd('/').substringAfterLast('/').ifBlank { normalized }
            return MusicRoot(
                id = "dir_${fnv1a64Hex(normalized)}",
                label = label,
                uri = pathToFileUri(normalized),
                addedAtMs = offlineNowMs(),
            )
        }
    }
}

private class PosixRandomAccessSource(
    private val file: CPointer<FILE>,
    override val size: Long,
) : RandomAccessSource {
    private val readLock = Mutex()
    private val closed = AtomicBoolean(false)
    private val handleUsers = AtomicInt(1)

    private fun tryAcquireHandle(): Boolean {
        while (true) {
            val current = handleUsers.load()
            if (current <= 0) return false
            if (handleUsers.compareAndSet(current, current + 1)) return true
        }
    }

    private fun releaseHandle() {
        if (handleUsers.addAndFetch(-1) == 0) {
            fclose(file)
        }
    }

    override suspend fun readAt(offset: Long, length: Int): ByteArray = readLock.withLock {
        if (closed.load() || offset < 0L || length <= 0 || (size >= 0L && offset >= size)) {
            return@withLock ByteArray(0)
        }
        withContext(Dispatchers.IO) {
            if (!tryAcquireHandle()) return@withContext ByteArray(0)
            try {
                if (closed.load()) return@withContext ByteArray(0)
                val clamped = if (size >= 0L) length.toLong().coerceAtMost(size - offset).toInt() else length
                if (!nativeSeekFile(file, offset)) return@withContext ByteArray(0)
                val buf = ByteArray(clamped)
                val read = buf.usePinned { pinned ->
                    fread(pinned.addressOf(0), 1.convert(), clamped.convert(), file).toInt()
                }
                when {
                    read <= 0 -> ByteArray(0)
                    read == clamped -> buf
                    else -> buf.copyOf(read)
                }
            } finally {
                releaseHandle()
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        releaseHandle()
    }
}

actual fun createPlatformLocalMusicSource(storage: KmpStorage): LocalMusicSource =
    NativeLocalMusicSource()

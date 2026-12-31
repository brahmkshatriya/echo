@file:OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class, UnsafeNumber::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoFileEntry
import dev.brahmkshatriya.echo.models.EchoFileRoot
import dev.brahmkshatriya.echo.models.EchoFileScanChunk
import dev.brahmkshatriya.echo.models.EchoFileSliceResult
import dev.brahmkshatriya.echo.models.EchoFilesCapabilities
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.asException
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.posix.FILE
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fread
import platform.posix.fwrite

internal data class NativeHostFileStat(
    val isDirectory: Boolean,
    val isRegularFile: Boolean,
    val sizeBytes: Long,
    val mtimeMs: Long,
    val nodeKey: String? = null,
)

internal interface NativeRootAccessController {
    fun acquire(rootId: String, uri: String, path: String)
    fun release(rootId: String)
    fun releaseAll()
}

internal object NoOpNativeRootAccessController : NativeRootAccessController {
    override fun acquire(rootId: String, uri: String, path: String) = Unit
    override fun release(rootId: String) = Unit
    override fun releaseAll() = Unit
}

internal interface NativeHostWakePipe {
    val readFd: Int
    fun signalAndCloseWriter()
    fun closeReader()
}

internal expect fun nativeHostStatFile(path: String): NativeHostFileStat?
internal expect fun nativeHostCanReadDirectory(path: String): Boolean
internal expect fun nativeHostCanonicalPath(path: String): String?
internal expect fun nativeHostOpenReadBinary(path: String): CPointer<FILE>?
internal expect fun nativeHostOpenWriteBinary(path: String): CPointer<FILE>?
internal expect fun nativeHostSeekFile(file: CPointer<FILE>, offset: Long): Boolean
internal expect fun nativeHostListDirectoryNames(dirPath: String): List<String>?
internal expect fun nativeHostMkdirs(dirPath: String): Boolean
internal expect fun nativeHostDeleteFile(path: String): Boolean
internal expect fun nativeHostRenameFile(fromPath: String, toPath: String): Boolean
internal expect fun nativeHostCurrentPid(): Int
internal expect val nativeHostPathsCaseInsensitive: Boolean
internal expect val nativeHostSupportsDirectPaths: Boolean
internal expect fun nativeHostSuggestedMusicDirs(): List<Pair<String, String>>
internal expect fun nativeHostCacheBaseDir(safePkg: String, safeExt: String): String
internal expect fun createNativeRootAccessController(): NativeRootAccessController
internal expect fun observeNativeHostRoots(roots: List<EchoFileRoot>): Flow<String?>

public actual fun createPlatformHostFiles(
    packageId: String,
    extensionId: String,
    storage: EchoStorage,
    folderPicker: EchoFolderPicker?,
    folderPickerProvider: (() -> EchoFolderPicker?)?,
): EchoFiles = NativeEchoHostFiles(
    safePkg = validateSafeExtensionIdentifier(packageId, "packageId"),
    safeExt = validateSafeExtensionIdentifier(extensionId, "extensionId"),
    extensionId = extensionId,
    storage = storage,
    folderPicker = folderPicker,
    folderPickerProvider = folderPickerProvider,
)

@OptIn(DelicateCoroutinesApi::class)
internal fun observeNativeWithWakePipe(
    roots: List<EchoFileRoot>,
    openWatcherFd: () -> Int,
    closeWatcherFd: (Int) -> Unit,
    openWakePipe: () -> NativeHostWakePipe?,
    runLoop: (
        watcherFd: Int,
        wakeReadFd: Int,
        isStopped: () -> Boolean,
        normalizedRoots: List<Pair<String, String>>,
        onRootChanged: (String?) -> Unit,
    ) -> Unit,
): Flow<String?> = channelFlow {
    val normalizedRoots = roots.mapNotNull { root ->
        val raw = resolveNativePathInput(root.uri) ?: return@mapNotNull null
        val path = normalizeFilesystemRootPath(raw)
        if (path.isEmpty()) null else (root.id to path)
    }
    if (normalizedRoots.isEmpty()) return@channelFlow
    val watcherFd = openWatcherFd()
    if (watcherFd < 0) return@channelFlow
    val wakePipe = openWakePipe()
    if (wakePipe == null) {
        closeWatcherFd(watcherFd)
        return@channelFlow
    }
    val stopped = AtomicBoolean(false)
    val watcherJob = launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
        if (!isActive || stopped.load()) return@launch
        runLoop(
            watcherFd,
            wakePipe.readFd,
            { !isActive || stopped.load() },
            normalizedRoots,
        ) { rootId ->
            trySend(rootId)
        }
    }
    try {
        watcherJob.join()
    } finally {
        withContext(NonCancellable) {
            stopped.store(true)
            wakePipe.signalAndCloseWriter()
            watcherJob.cancelAndJoin()
            wakePipe.closeReader()
            closeWatcherFd(watcherFd)
        }
    }
}

internal fun listNativeHostSubdirectories(rootPath: String, maxDirs: Int): List<String> {
    if (maxDirs <= 0) return emptyList()
    val normalizedRoot = normalizeFilesystemRootPath(rootPath)
    if (normalizedRoot.isEmpty()) return emptyList()
    val rootStat = nativeHostStatFile(normalizedRoot) ?: return emptyList()
    if (!rootStat.isDirectory) return emptyList()

    val result = mutableListOf<String>()
    val seenNodes = hashSetOf<String>()
    val queue = ArrayDeque<Pair<String, Int>>()
    queue.addLast(normalizedRoot to 0)
    seenNodes += rootStat.nodeKey ?: normalizedRoot

    while (queue.isNotEmpty() && result.size < maxDirs) {
        val [dirPath, depth] = queue.removeFirst()
        result += dirPath
        if (result.size >= maxDirs || depth >= MAX_SCAN_DIRECTORY_DEPTH) continue
        val names = nativeHostListDirectoryNames(dirPath) ?: continue
        enqueueChildDirectories(dirPath, depth, names, maxDirs, result.size, seenNodes, queue)
    }
    return result
}

private fun enqueueChildDirectories(
    dirPath: String,
    depth: Int,
    names: List<String>,
    maxDirs: Int,
    currentResultSize: Int,
    seenNodes: MutableSet<String>,
    queue: ArrayDeque<Pair<String, Int>>,
) {
    for (name in names) {
        if (currentResultSize + queue.size >= maxDirs) break
        if (name == "." || name == ".." || name.startsWith(".")) continue
        val childPath = joinChildPath(dirPath, name)
        val stat = nativeHostStatFile(childPath) ?: continue
        if (!stat.isDirectory) continue
        val nodeId = stat.nodeKey ?: childPath
        if (!seenNodes.add(nodeId)) continue
        queue.addLast(childPath to (depth + 1))
    }
}

internal fun resolveNativePathInput(uriOrPath: String): String? {
    val trimmed = uriOrPath.trim()
    if (trimmed.isEmpty() || '\u0000' in trimmed) return null
    return if (isFileUri(trimmed)) fileUriToPath(trimmed) else trimmed
}

private data class PendingNativeScanDir(
    val dirPath: String,
    val relDir: String,
    val depth: Int,
)

private class NativeScanSession(
    val sessionId: String,
    val rootId: String,
    val rootLabel: String,
    val filter: HostScanFilter,
    val ignoreNomedia: Boolean,
    var rootError: String? = null,
    var done: Boolean = false,
) {
    val lock = Mutex()
    val pendingDirs = ArrayDeque<PendingNativeScanDir>()
    val seenNodes = hashSetOf<String>()
    var currentDir: PendingNativeScanDir? = null
    var currentNames: List<String> = emptyList()
    var currentIndex: Int = 0
    var discoveredCount: Int = 0
}

private class NativeEchoHostFiles(
    safePkg: String,
    safeExt: String,
    private val extensionId: String,
    private val storage: EchoStorage,
    private val folderPicker: EchoFolderPicker?,
    private val folderPickerProvider: (() -> EchoFolderPicker?)?,
) : EchoFiles, AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val rootAccess = createNativeRootAccessController()

    private val rootsLock = Mutex()
    private val grantedRoots = linkedMapOf<String, String>()

    private val sessionsLock = Mutex()
    private val nextSessionId = AtomicLong(1L)
    private val sessions = linkedMapOf<String, NativeScanSession>()

    private val mirrorLock = Mutex()
    private val cacheBaseDir: String by lazy {
        nativeHostCacheBaseDir(safePkg, safeExt).trimEnd('/', '\\')
    }

    private val watchLock = Mutex()
    private var watcherJob: Job? = null
    private var watchedRootKeys: List<Pair<String, String>> = emptyList()
    private val pendingWatchChanged = AtomicBoolean(false)

    private fun activeFolderPicker(): EchoFolderPicker? = folderPickerProvider?.invoke() ?: folderPicker

    override suspend fun capabilities(): EchoFilesCapabilities = EchoFilesCapabilities(
        available = true,
        supportsDirectPaths = nativeHostSupportsDirectPaths,
        supportsFolderPicker = activeFolderPicker() != null,
        supportsWatching = true,
    )

    override suspend fun pickFolder(title: String?, initialPath: String?): EchoFileRoot? {
        val picked = activeFolderPicker()?.invoke(extensionId, title, initialPath)
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: return null
        return addFolderPath(picked)
    }

    override suspend fun suggestedMusicFolders(): List<EchoFileRoot> = withContext(Dispatchers.IO) {
        nativeHostSuggestedMusicDirs().mapNotNull { [label, path] ->
            val normalized = normalizeFilesystemRootPath(path)
            if (normalized.isEmpty()) return@mapNotNull null
            val stat = nativeHostStatFile(normalized) ?: return@mapNotNull null
            if (!stat.isDirectory) return@mapNotNull null
            buildRootForPath(normalized, labelOverride = label)
        }
    }

    override suspend fun addFolderPath(path: String): EchoFileRoot? {
        val raw = resolveNativePathInput(path) ?: return null
        val normalized = normalizeFilesystemRootPath(raw)
        if (normalized.isEmpty()) return null
        val root = buildRootForPath(normalized)
        val canonical = withContext(Dispatchers.IO) {
            rootAccess.acquire(root.id, root.uri, normalized)
            val stat = nativeHostStatFile(normalized)
            if (stat == null || !stat.isDirectory) {
                rootAccess.release(root.id)
                return@withContext null
            }
            normalizeFilesystemRootPath(nativeHostCanonicalPath(normalized) ?: normalized)
        } ?: return null
        rootsLock.withLock {
            grantedRoots[root.id] = canonical
        }
        return root
    }

    override suspend fun hasReadAccess(root: EchoFileRoot): Boolean {
        val raw = resolveNativePathInput(root.uri) ?: return false
        val normalized = normalizeFilesystemRootPath(raw)
        if (normalized.isEmpty()) return false
        val canonical = withContext(Dispatchers.IO) {
            rootAccess.acquire(root.id, root.uri, normalized)
            if (!nativeHostCanReadDirectory(normalized)) return@withContext null
            normalizeFilesystemRootPath(nativeHostCanonicalPath(normalized) ?: normalized)
        } ?: return false
        rootsLock.withLock {
            grantedRoots[root.id] = canonical
        }
        return true
    }

    override suspend fun releaseRoot(root: EchoFileRoot) {
        rootsLock.withLock {
            grantedRoots.remove(root.id)
        }
        rootAccess.release(root.id)
    }

    override suspend fun startScan(
        root: EchoFileRoot,
        audioExtensions: Set<String>,
        coverFileNames: Set<String>,
        lyricExtensions: Set<String>,
        ignoreNomedia: Boolean,
    ): String {
        val sessionId = "scan_${nextSessionId.addAndFetch(1L)}"
        val filter = HostScanFilter(audioExtensions, coverFileNames, lyricExtensions)
        val session = NativeScanSession(
            sessionId = sessionId,
            rootId = root.id,
            rootLabel = root.label,
            filter = filter,
            ignoreNomedia = ignoreNomedia,
        )
        initializeScanSession(session, root)
        sessionsLock.withLock {
            sessions[sessionId] = session
        }
        return sessionId
    }

    private suspend fun initializeScanSession(session: NativeScanSession, root: EchoFileRoot) {
        val raw = resolveNativePathInput(root.uri)
        val rootPath = raw?.let(::normalizeFilesystemRootPath).orEmpty()
        if (rootPath.isEmpty()) {
            session.rootError = "Invalid folder path for '${root.label}'"
            session.done = true
            return
        }
        val prepared = withContext(Dispatchers.IO) {
            rootAccess.acquire(root.id, root.uri, rootPath)
            val stat = nativeHostStatFile(rootPath)
            if (stat == null || !stat.isDirectory) return@withContext null
            val canonical = normalizeFilesystemRootPath(nativeHostCanonicalPath(rootPath) ?: rootPath)
            canonical to stat
        }
        if (prepared == null) {
            session.rootError = "Music folder '${root.label}' is unavailable"
            session.done = true
            return
        }
        val [canonical, rootStat] = prepared
        rootsLock.withLock {
            grantedRoots[root.id] = canonical
        }
        session.seenNodes += rootStat.nodeKey ?: canonical
        session.pendingDirs.addLast(PendingNativeScanDir(dirPath = rootPath, relDir = "", depth = 0))
    }

    override suspend fun pollScanChunk(sessionId: String, maxEntries: Int): EchoFileScanChunk {
        val session = sessionsLock.withLock { sessions[sessionId] }
            ?: return EchoFileScanChunk(sessionId = sessionId, done = true)
        val limit = maxEntries.coerceIn(1, MAX_SCAN_CHUNK_ENTRIES)
        return session.lock.withLock {
            if (session.done || session.rootError != null) {
                return@withLock EchoFileScanChunk(
                    sessionId = sessionId,
                    discoveredCount = session.discoveredCount,
                    done = true,
                    rootError = session.rootError,
                )
            }
            withContext(Dispatchers.IO) {
                pollSessionChunkIo(session, limit)
            }
        }
    }

    private suspend fun pollSessionChunkIo(
        session: NativeScanSession,
        limit: Int,
    ): EchoFileScanChunk {
        val files = mutableListOf<EchoFileEntry>()
        val coverFiles = mutableListOf<EchoFileEntry>()
        val lyricFiles = mutableListOf<EchoFileEntry>()
        var chunkCount = 0

        while (chunkCount < limit) {
            currentCoroutineContext().ensureActive()
            if (session.currentIndex >= session.currentNames.size) {
                if (!advanceScanDirectory(session)) break
            }
            val dir = session.currentDir ?: break
            val name = session.currentNames[session.currentIndex++]
            val added = processNativeScanEntry(session, dir, name, files, coverFiles, lyricFiles)
            if (added) {
                chunkCount++
                session.discoveredCount++
            }
        }

        if (session.rootError != null ||
            (session.pendingDirs.isEmpty() && session.currentIndex >= session.currentNames.size)
        ) {
            session.done = true
        }
        return EchoFileScanChunk(
            sessionId = session.sessionId,
            files = files,
            coverFiles = coverFiles,
            lyricFiles = lyricFiles,
            discoveredCount = session.discoveredCount,
            done = session.done,
            rootError = session.rootError,
        )
    }

    private fun advanceScanDirectory(session: NativeScanSession): Boolean {
        while (session.pendingDirs.isNotEmpty()) {
            val nextDir = session.pendingDirs.removeFirst()
            val names = nativeHostListDirectoryNames(nextDir.dirPath)
            if (names == null) {
                if (nextDir.depth == 0) {
                    session.rootError = "Cannot list folder '${session.rootLabel}'"
                    session.done = true
                    return false
                }
                continue
            }
            if (session.ignoreNomedia && hasNomediaFile(nextDir.dirPath, names)) continue
            session.currentDir = nextDir
            session.currentNames = names
            session.currentIndex = 0
            if (names.isNotEmpty()) return true
        }
        session.currentDir = null
        session.currentNames = emptyList()
        session.currentIndex = 0
        return false
    }

    private fun hasNomediaFile(dirPath: String, names: List<String>): Boolean {
        for (name in names) {
            if (!name.equals(".nomedia", ignoreCase = true)) continue
            val stat = nativeHostStatFile(joinChildPath(dirPath, name))
            if (stat != null && !stat.isDirectory) return true
        }
        return false
    }

    private fun processNativeScanEntry(
        session: NativeScanSession,
        dir: PendingNativeScanDir,
        name: String,
        files: MutableList<EchoFileEntry>,
        coverFiles: MutableList<EchoFileEntry>,
        lyricFiles: MutableList<EchoFileEntry>,
    ): Boolean {
        if (name == "." || name == ".." || name.startsWith(".")) return false
        val childPath = joinChildPath(dir.dirPath, name)
        val stat = nativeHostStatFile(childPath) ?: return false
        val childRel = if (dir.relDir.isEmpty()) name else "${dir.relDir}/$name"
        if (stat.isDirectory) {
            val nodeId = stat.nodeKey ?: childPath
            if (dir.depth < MAX_SCAN_DIRECTORY_DEPTH && session.seenNodes.add(nodeId)) {
                session.pendingDirs.addLast(PendingNativeScanDir(childPath, childRel, dir.depth + 1))
            }
            return false
        }
        if (!stat.isRegularFile) return false
        val kind = session.filter.classify(name) ?: return false
        val cleanRel = normalizeRelativePath(childRel) ?: return false
        val entry = EchoFileEntry(
            rootId = session.rootId,
            relativePath = cleanRel,
            name = name,
            playUri = pathToFileUri(childPath),
            sizeBytes = stat.sizeBytes,
            lastModifiedMs = stat.mtimeMs,
            mimeType = if (kind == HostMatchedFileKind.Audio) guessAudioMimeType(name) else null,
        )
        when (kind) {
            HostMatchedFileKind.Audio -> files += entry
            HostMatchedFileKind.Cover -> coverFiles += entry
            HostMatchedFileKind.Lyric -> lyricFiles += entry
        }
        return true
    }

    override suspend fun finishScan(sessionId: String) {
        sessionsLock.withLock {
            sessions.remove(sessionId)
        }
    }

    override suspend fun readHeaderAndTail(
        rootId: String,
        relativePath: String,
        playUri: String,
        headBytes: Int,
        tailBytes: Int,
        parseOggGranule: Boolean,
    ): EchoFileSliceResult {
        val path = resolveConfinedRegularFile(rootId, relativePath, playUri)
            ?: return EchoFileSliceResult()
        return withContext(Dispatchers.IO) {
            val stat = nativeHostStatFile(path) ?: return@withContext EchoFileSliceResult()
            if (!stat.isRegularFile || stat.sizeBytes <= 0L) {
                return@withContext EchoFileSliceResult(fileSize = stat.sizeBytes.coerceAtLeast(0L))
            }
            val file = nativeHostOpenReadBinary(path)
                ?: return@withContext EchoFileSliceResult(fileSize = stat.sizeBytes)
            try {
                buildHostFileSliceResult(
                    fileSize = stat.sizeBytes,
                    headBytes = headBytes,
                    tailBytes = tailBytes,
                    parseOggGranule = parseOggGranule,
                ) { offset, length ->
                    readNativeFileSlice(file, stat.sizeBytes, offset, length)
                }
            } finally {
                fclose(file)
            }
        }
    }

    override suspend fun readRange(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
    ): ByteArray {
        val path = resolveConfinedRegularFile(rootId, relativePath, playUri) ?: return ByteArray(0)
        val clampedReq = length.coerceAtMost(MAX_RANGE_READ_BYTES)
        if (offset < 0L || clampedReq <= 0) return ByteArray(0)
        return readNativeRangeFromPath(path, offset, clampedReq)
    }

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        maxBytes: Int,
    ): String? {
        val path = resolveConfinedRegularFile(rootId, relativePath, playUri) ?: return null
        val clamped = maxBytes.coerceAtMost(MAX_TEXT_READ_BYTES)
        if (clamped <= 0) return null
        val bytes = readNativeRangeFromPath(path, 0L, clamped)
        return if (bytes.isEmpty()) null else decodeTextWithCharsetFallback(bytes)
    }

    override suspend fun extractToCache(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
        cacheSubdir: String,
        mimeTypeHint: String?,
    ): String? {
        val path = resolveConfinedRegularFile(rootId, relativePath, playUri) ?: return null
        return extractImageSliceToCache(
            storage = storage,
            cacheSubdir = cacheSubdir,
            offset = offset,
            length = length,
            readSlice = { readNativeRangeFromPath(path, offset, length) },
            writeMirrorFile = { safeSubdir, safeKey, bytes ->
                writeMirrorFileAtomically(safeSubdir, safeKey, bytes)
            },
            mirrorFileUriIfPresent = ::existingNativeMirrorUri,
        )
    }

    override suspend fun resolveCachedImage(cacheSubdir: String, key: String): ImageSource? =
        resolveCachedImageWithMirror(
            storage = storage,
            cacheSubdir = cacheSubdir,
            key = key,
            mirrorFileUriIfPresent = ::existingNativeMirrorUri,
            deleteMirrorFile = { safeSubdir, safeKey ->
                mirrorLock.withLock {
                    withContext(Dispatchers.IO) {
                        nativeHostDeleteFile("$cacheBaseDir/$safeSubdir/$safeKey")
                    }
                }
            },
            writeMirrorFileAndGetUri = { safeSubdir, safeKey, bytes ->
                if (writeMirrorFileAtomically(safeSubdir, safeKey, bytes)) {
                    pathToFileUri("$cacheBaseDir/$safeSubdir/$safeKey")
                } else {
                    null
                }
            },
        )

    private suspend fun existingNativeMirrorUri(safeSubdir: String, safeKey: String): String? =
        withContext(Dispatchers.IO) {
            val fullPath = "$cacheBaseDir/$safeSubdir/$safeKey"
            if (nativeHostStatFile(fullPath)?.isRegularFile == true) {
                pathToFileUri(fullPath)
            } else {
                null
            }
        }

    override suspend fun resolveFolderCoverSource(rootId: String, playUri: String): ImageSource? {
        val canonicalRoot = requireGrantedRoot(rootId)
        val uriPath = resolveNativePathInput(playUri)
            ?: throw EchoError.Unauthorized.asException("Invalid folder cover URI")
        val normalizedInput = normalizeFilesystemRootPath(uriPath)
        val resolved = withContext(Dispatchers.IO) {
            nativeHostCanonicalPath(normalizedInput)?.let(::normalizeFilesystemRootPath)
        }
        if (resolved == null) {
            if (!isCanonicalPathUnderRoot(normalizedInput, canonicalRoot)) {
                throw EchoError.Unauthorized.asException("Folder cover path escapes granted root '$rootId'")
            }
            return null
        }
        if (!isCanonicalPathUnderRoot(resolved, canonicalRoot)) {
            throw EchoError.Unauthorized.asException("Folder cover path escapes granted root '$rootId'")
        }
        val isFile = withContext(Dispatchers.IO) {
            nativeHostStatFile(resolved)?.isRegularFile == true
        }
        return if (isFile) ImageSource.Uri(pathToFileUri(resolved)) else null
    }

    override suspend fun setWatchedRoots(roots: List<EchoFileRoot>) {
        if (closed.load()) return
        registerWatchedRoots(roots)
        val desiredKeys = roots.map { it.id to it.uri }
        val staleJob = watchLock.withLock {
            if (watcherJob?.isActive == true && watchedRootKeys == desiredKeys) return
            watchedRootKeys = desiredKeys
            watcherJob.also { watcherJob = null }
        }
        staleJob?.cancelAndJoin()
        if (roots.isEmpty() || closed.load()) return
        watchLock.withLock {
            if (closed.load() || watchedRootKeys != desiredKeys || watcherJob?.isActive == true) {
                return@withLock
            }
            watcherJob = scope.launch {
                try {
                    observeNativeHostRoots(roots).collect {
                        pendingWatchChanged.store(true)
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
            }
        }
    }

    override suspend fun pollWatchChanges(): Boolean = pendingWatchChanged.exchange(false)

    override fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        scope.cancel()
        rootAccess.releaseAll()
    }

    private suspend fun registerWatchedRoots(roots: List<EchoFileRoot>) {
        if (roots.isEmpty()) return
        val resolved = withContext(Dispatchers.IO) {
            roots.mapNotNull { root ->
                val raw = resolveNativePathInput(root.uri) ?: return@mapNotNull null
                val normalized = normalizeFilesystemRootPath(raw)
                if (normalized.isEmpty()) return@mapNotNull null
                rootAccess.acquire(root.id, root.uri, normalized)
                val canonical = normalizeFilesystemRootPath(nativeHostCanonicalPath(normalized) ?: normalized)
                root.id to canonical
            }
        }
        rootsLock.withLock {
            for ([id, canonical] in resolved) {
                grantedRoots[id] = canonical
            }
        }
    }

    private suspend fun requireGrantedRoot(rootId: String): String =
        rootsLock.withLock { grantedRoots[rootId] }
            ?: throw EchoError.Unauthorized.asException("Folder root '$rootId' is not authorized")

    private suspend fun resolveConfinedRegularFile(
        rootId: String,
        relativePath: String,
        playUri: String,
    ): String? {
        val canonicalRoot = requireGrantedRoot(rootId)
        val cleanRel = normalizeRelativePath(relativePath)
            ?: throw EchoError.Unauthorized.asException("Invalid relative path '$relativePath'")
        if (playUri.isNotBlank()) {
            verifyPlayUriConfined(rootId, playUri, canonicalRoot)
        }
        val candidatePath = joinChildPath(canonicalRoot, cleanRel)
        val canonicalTarget = withContext(Dispatchers.IO) {
            nativeHostCanonicalPath(candidatePath)?.let(::normalizeFilesystemRootPath)
        } ?: return null
        if (!isCanonicalPathUnderRoot(canonicalTarget, canonicalRoot)) {
            throw EchoError.Unauthorized.asException("File path escapes granted root '$rootId'")
        }
        return canonicalTarget
    }

    private suspend fun verifyPlayUriConfined(
        rootId: String,
        playUri: String,
        canonicalRoot: String,
    ) {
        val uriPath = resolveNativePathInput(playUri)
            ?: throw EchoError.Unauthorized.asException("Invalid file URI for root '$rootId'")
        val normalized = normalizeFilesystemRootPath(uriPath)
        val canonicalUri = withContext(Dispatchers.IO) {
            nativeHostCanonicalPath(normalized)?.let(::normalizeFilesystemRootPath)
        }
        val checkTarget = canonicalUri ?: normalized
        if (!isCanonicalPathUnderRoot(checkTarget, canonicalRoot)) {
            throw EchoError.Unauthorized.asException("File URI escapes granted root '$rootId'")
        }
    }

    private suspend fun readNativeRangeFromPath(
        path: String,
        offset: Long,
        length: Int,
    ): ByteArray = withContext(Dispatchers.IO) {
        val stat = nativeHostStatFile(path) ?: return@withContext ByteArray(0)
        if (!stat.isRegularFile || stat.sizeBytes <= 0L) return@withContext ByteArray(0)
        val file = nativeHostOpenReadBinary(path) ?: return@withContext ByteArray(0)
        try {
            readNativeFileSlice(file, stat.sizeBytes, offset, length)
        } finally {
            fclose(file)
        }
    }

    private fun readNativeFileSlice(
        file: CPointer<FILE>,
        fileSize: Long,
        offset: Long,
        length: Int,
    ): ByteArray {
        if (offset < 0L || length <= 0 || offset >= fileSize) return ByteArray(0)
        val clamped = minOf(length.toLong(), fileSize - offset).toInt()
        if (clamped <= 0 || !nativeHostSeekFile(file, offset)) return ByteArray(0)
        val buf = ByteArray(clamped)
        val read = buf.usePinned { pinned ->
            fread(pinned.addressOf(0), 1.convert(), clamped.convert(), file).toInt()
        }
        return when {
            read <= 0 -> ByteArray(0)
            read == clamped -> buf
            else -> buf.copyOf(read)
        }
    }

    private suspend fun writeMirrorFileAtomically(
        safeSubdir: String,
        safeKey: String,
        bytes: ByteArray,
    ): Boolean = mirrorLock.withLock {
        withContext(Dispatchers.IO) {
            val dir = "$cacheBaseDir/$safeSubdir"
            if (!nativeHostMkdirs(dir)) return@withContext false
            val fullPath = "$dir/$safeKey"
            if (nativeHostStatFile(fullPath)?.isRegularFile == true) return@withContext true
            val tmpPath = "$dir/.$safeKey.tmp.${nativeHostCurrentPid()}"
            writeBytesToNativeTempAndRename(tmpPath, fullPath, bytes)
        }
    }

    private fun writeBytesToNativeTempAndRename(
        tmpPath: String,
        fullPath: String,
        bytes: ByteArray,
    ): Boolean {
        val file = nativeHostOpenWriteBinary(tmpPath) ?: return false
        var writeOk = false
        try {
            val written = if (bytes.isNotEmpty()) {
                bytes.usePinned { pinned ->
                    fwrite(pinned.addressOf(0), 1.convert(), bytes.size.convert(), file).toInt()
                }
            } else {
                0
            }
            writeOk = written == bytes.size && fflush(file) == 0
        } finally {
            if (fclose(file) != 0) writeOk = false
        }
        if (!writeOk) {
            nativeHostDeleteFile(tmpPath)
            return false
        }
        if (!nativeHostRenameFile(tmpPath, fullPath)) {
            nativeHostDeleteFile(tmpPath)
            return nativeHostStatFile(fullPath)?.isRegularFile == true
        }
        return true
    }

    private fun buildRootForPath(normalizedPath: String, labelOverride: String? = null): EchoFileRoot {
        val clean = normalizedPath.ifEmpty { "/" }
        val label = labelOverride?.takeIf(String::isNotBlank)
            ?: clean.trimEnd('/').substringAfterLast('/').ifBlank { clean }
        return EchoFileRoot(
            id = "dir_${fnv1a64Hex(clean)}",
            label = label,
            uri = pathToFileUri(clean),
        )
    }

    private fun isCanonicalPathUnderRoot(canonicalFile: String, canonicalRoot: String): Boolean {
        if (canonicalRoot.isEmpty()) return false
        val file = if (nativeHostPathsCaseInsensitive) canonicalFile.lowercase() else canonicalFile
        val root = if (nativeHostPathsCaseInsensitive) canonicalRoot.lowercase() else canonicalRoot
        if (file == root) return true
        val prefix = if (root.endsWith('/')) root else "$root/"
        return file.startsWith(prefix)
    }
}

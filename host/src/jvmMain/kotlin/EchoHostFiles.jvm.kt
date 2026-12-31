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
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path as NioPath
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MAX_JVM_WATCH_DIRS: Int = 2048

public actual fun createPlatformHostFiles(
    packageId: String,
    extensionId: String,
    storage: EchoStorage,
    folderPicker: EchoFolderPicker?,
    folderPickerProvider: (() -> EchoFolderPicker?)?,
): EchoFiles = JvmEchoHostFiles(
    safePkg = validateSafeExtensionIdentifier(packageId, "packageId"),
    safeExt = validateSafeExtensionIdentifier(extensionId, "extensionId"),
    extensionId = extensionId,
    storage = storage,
    folderPicker = folderPicker,
    folderPickerProvider = folderPickerProvider,
)

private data class PendingJvmScanDir(
    val path: NioPath,
    val relDir: String,
    val depth: Int,
)

private class JvmScanSession(
    val sessionId: String,
    val rootId: String,
    val rootLabel: String,
    val filter: HostScanFilter,
    val ignoreNomedia: Boolean,
    var rootError: String? = null,
    var done: Boolean = false,
) {
    val lock = Mutex()
    val pendingDirs = ArrayDeque<PendingJvmScanDir>()
    val seenNodes = hashSetOf<Any>()
    var currentDir: PendingJvmScanDir? = null
    var currentEntries: List<NioPath> = emptyList()
    var currentIndex: Int = 0
    var discoveredCount: Int = 0
}

private class JvmEchoHostFiles(
    safePkg: String,
    safeExt: String,
    private val extensionId: String,
    private val storage: EchoStorage,
    private val folderPicker: EchoFolderPicker?,
    private val folderPickerProvider: (() -> EchoFolderPicker?)?,
) : EchoFiles, AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val rootsLock = Mutex()
    private val grantedRoots = linkedMapOf<String, NioPath>()

    private val sessionsLock = Mutex()
    private val nextSessionId = AtomicLong(1L)
    private val sessions = linkedMapOf<String, JvmScanSession>()

    private val mirrorLock = Mutex()
    private val cacheBaseDir: NioPath by lazy { resolveJvmExtCacheDir(safePkg, safeExt) }

    private val watchLock = Mutex()
    private var watcherJob: Job? = null
    private var watchedRootKeys: List<Pair<String, String>> = emptyList()
    private val activeWatchService = AtomicReference<WatchService?>(null)
    private val pendingWatchChanged = AtomicBoolean(false)

    private fun activeFolderPicker(): EchoFolderPicker? = folderPickerProvider?.invoke() ?: folderPicker

    override suspend fun capabilities(): EchoFilesCapabilities = EchoFilesCapabilities(
        available = true,
        supportsDirectPaths = true,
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
        val home = System.getProperty("user.home")?.trim()?.takeIf(String::isNotEmpty)
            ?: return@withContext emptyList()
        val musicPath = resolveUserMusicPathOrNull(home) ?: return@withContext emptyList()
        if (!Files.isDirectory(musicPath) || !Files.isReadable(musicPath)) {
            return@withContext emptyList()
        }
        listOf(buildRootForPath(musicPath, labelOverride = "Music"))
    }

    override suspend fun addFolderPath(path: String): EchoFileRoot? {
        val raw = resolveJvmPathInput(path) ?: return null
        val normalized = normalizeFilesystemRootPath(raw)
        if (normalized.isEmpty()) return null
        val nioPath = parseNioPathOrNull(normalized) ?: return null
        val canonical = withContext(Dispatchers.IO) {
            if (!Files.isDirectory(nioPath)) return@withContext null
            resolveRealPathOrAbsolute(nioPath)
        } ?: return null
        val root = buildRootForPath(nioPath)
        rootsLock.withLock {
            grantedRoots[root.id] = canonical
        }
        return root
    }

    override suspend fun hasReadAccess(root: EchoFileRoot): Boolean {
        val raw = resolveJvmPathInput(root.uri) ?: return false
        val nioPath = parseNioPathOrNull(normalizeFilesystemRootPath(raw)) ?: return false
        val canonical = withContext(Dispatchers.IO) {
            if (!Files.isDirectory(nioPath) || !Files.isReadable(nioPath)) return@withContext null
            resolveRealPathOrAbsolute(nioPath)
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
    }

    override suspend fun startScan(
        root: EchoFileRoot,
        audioExtensions: Set<String>,
        coverFileNames: Set<String>,
        lyricExtensions: Set<String>,
        ignoreNomedia: Boolean,
    ): String {
        val sessionId = "jvm_scan_${nextSessionId.getAndIncrement()}"
        val filter = HostScanFilter(audioExtensions, coverFileNames, lyricExtensions)
        val session = JvmScanSession(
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

    private suspend fun initializeScanSession(session: JvmScanSession, root: EchoFileRoot) {
        val raw = resolveJvmPathInput(root.uri)
        val nioPath = raw?.let(::normalizeFilesystemRootPath)?.takeIf(String::isNotEmpty)
            ?.let(::parseNioPathOrNull)
        if (nioPath == null) {
            session.rootError = "Invalid folder path for '${root.label}'"
            session.done = true
            return
        }
        val prepared = withContext(Dispatchers.IO) {
            if (!Files.isDirectory(nioPath) || !Files.isReadable(nioPath)) {
                return@withContext null
            }
            val real = resolveRealPathOrAbsolute(nioPath)
            val nodeKey = readNodeKeyOrNull(real) ?: real.toString()
            real to nodeKey
        }
        if (prepared == null) {
            session.rootError = "Music folder '${root.label}' is unavailable"
            session.done = true
            return
        }
        rootsLock.withLock {
            grantedRoots[root.id] = prepared.first
        }
        session.seenNodes += prepared.second
        session.pendingDirs.addLast(PendingJvmScanDir(path = nioPath, relDir = "", depth = 0))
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
                pollJvmScanChunkIo(session, limit)
            }
        }
    }

    private suspend fun pollJvmScanChunkIo(
        session: JvmScanSession,
        limit: Int,
    ): EchoFileScanChunk {
        val files = mutableListOf<EchoFileEntry>()
        val coverFiles = mutableListOf<EchoFileEntry>()
        val lyricFiles = mutableListOf<EchoFileEntry>()
        var chunkCount = 0

        while (chunkCount < limit) {
            currentCoroutineContext().ensureActive()
            if (session.currentIndex >= session.currentEntries.size) {
                if (!advanceJvmScanDirectory(session)) break
            }
            val dir = session.currentDir ?: break
            val child = session.currentEntries[session.currentIndex++]
            val added = processJvmScanEntry(session, dir, child, files, coverFiles, lyricFiles)
            if (added) {
                chunkCount++
                session.discoveredCount++
            }
        }

        if (session.rootError != null ||
            (session.pendingDirs.isEmpty() && session.currentIndex >= session.currentEntries.size)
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

    private fun advanceJvmScanDirectory(session: JvmScanSession): Boolean {
        while (session.pendingDirs.isNotEmpty()) {
            val nextDir = session.pendingDirs.removeFirst()
            val entries = listDirectoryEntriesOrNull(nextDir.path)
            if (entries == null) {
                if (nextDir.depth == 0) {
                    session.rootError = "Cannot list folder '${session.rootLabel}'"
                    session.done = true
                    return false
                }
                continue
            }
            if (session.ignoreNomedia && hasNomediaEntry(entries)) continue
            session.currentDir = nextDir
            session.currentEntries = entries
            session.currentIndex = 0
            if (entries.isNotEmpty()) return true
        }
        session.currentDir = null
        session.currentEntries = emptyList()
        session.currentIndex = 0
        return false
    }

    private fun hasNomediaEntry(entries: List<NioPath>): Boolean = entries.any { entry ->
        val name = entry.fileName?.toString() ?: return@any false
        name.equals(".nomedia", ignoreCase = true) && !Files.isDirectory(entry)
    }

    private fun processJvmScanEntry(
        session: JvmScanSession,
        dir: PendingJvmScanDir,
        child: NioPath,
        files: MutableList<EchoFileEntry>,
        coverFiles: MutableList<EchoFileEntry>,
        lyricFiles: MutableList<EchoFileEntry>,
    ): Boolean {
        val name = child.fileName?.toString() ?: return false
        if (name.isEmpty() || name.startsWith(".")) return false
        val attrs = readAttributesOrNull(child) ?: return false
        val childRel = if (dir.relDir.isEmpty()) name else "${dir.relDir}/$name"
        if (attrs.isDirectory) {
            val nodeKey: Any = attrs.fileKey() ?: resolveRealPathOrAbsolute(child).toString()
            if (dir.depth < MAX_SCAN_DIRECTORY_DEPTH && session.seenNodes.add(nodeKey)) {
                session.pendingDirs.addLast(PendingJvmScanDir(child, childRel, dir.depth + 1))
            }
            return false
        }
        if (!attrs.isRegularFile) return false
        val kind = session.filter.classify(name) ?: return false
        val cleanRel = normalizeRelativePath(childRel) ?: return false
        val entry = EchoFileEntry(
            rootId = session.rootId,
            relativePath = cleanRel,
            name = name,
            playUri = child.toAbsolutePath().normalize().toUri().toString(),
            sizeBytes = attrs.size(),
            lastModifiedMs = attrs.lastModifiedTime().toMillis(),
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
        val target = resolveConfinedRegularFile(rootId, relativePath, playUri)
            ?: return EchoFileSliceResult()
        return withContext(Dispatchers.IO) {
            openReadChannel(target)?.use { channel ->
                val size = channel.size()
                if (size <= 0L) return@use EchoFileSliceResult(fileSize = 0L)
                buildHostFileSliceResult(
                    fileSize = size,
                    headBytes = headBytes,
                    tailBytes = tailBytes,
                    parseOggGranule = parseOggGranule,
                ) { offset, length ->
                    readJvmChannelSlice(channel, size, offset, length)
                }
            } ?: EchoFileSliceResult()
        }
    }

    override suspend fun readRange(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
    ): ByteArray {
        val target = resolveConfinedRegularFile(rootId, relativePath, playUri)
            ?: return ByteArray(0)
        val clamped = length.coerceAtMost(MAX_RANGE_READ_BYTES)
        if (offset < 0L || clamped <= 0) return ByteArray(0)
        return readJvmRangeFromPath(target, offset, clamped)
    }

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        maxBytes: Int,
    ): String? {
        val target = resolveConfinedRegularFile(rootId, relativePath, playUri) ?: return null
        val clamped = maxBytes.coerceAtMost(MAX_TEXT_READ_BYTES)
        if (clamped <= 0) return null
        val bytes = readJvmRangeFromPath(target, 0L, clamped)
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
        val target = resolveConfinedRegularFile(rootId, relativePath, playUri) ?: return null
        return extractImageSliceToCache(
            storage = storage,
            cacheSubdir = cacheSubdir,
            offset = offset,
            length = length,
            readSlice = { readJvmRangeFromPath(target, offset, length) },
            writeMirrorFile = { safeSubdir, safeKey, bytes ->
                writeJvmMirrorFile(safeSubdir, safeKey, bytes)
            },
            mirrorFileUriIfPresent = ::existingJvmMirrorUri,
        )
    }

    override suspend fun resolveCachedImage(cacheSubdir: String, key: String): ImageSource? =
        resolveCachedImageWithMirror(
            storage = storage,
            cacheSubdir = cacheSubdir,
            key = key,
            mirrorFileUriIfPresent = ::existingJvmMirrorUri,
            deleteMirrorFile = ::deleteJvmMirrorFile,
            writeMirrorFileAndGetUri = { safeSubdir, safeKey, bytes ->
                writeJvmMirrorFile(safeSubdir, safeKey, bytes)?.toUri()?.toString()
            },
        )

    private suspend fun existingJvmMirrorUri(safeSubdir: String, safeKey: String): String? =
        withContext(Dispatchers.IO) {
            val file = cacheBaseDir.resolve(safeSubdir).resolve(safeKey)
            if (Files.isRegularFile(file)) file.toUri().toString() else null
        }

    private suspend fun deleteJvmMirrorFile(safeSubdir: String, safeKey: String) {
        mirrorLock.withLock {
            withContext(Dispatchers.IO) {
                deleteQuietly(cacheBaseDir.resolve(safeSubdir).resolve(safeKey))
            }
        }
    }

    override suspend fun resolveFolderCoverSource(rootId: String, playUri: String): ImageSource? {
        val canonicalRoot = requireGrantedRoot(rootId)
        val raw = resolveJvmPathInput(playUri)
            ?: throw EchoError.Unauthorized.asException("Invalid folder cover URI")
        val candidate = parseNioPathOrNull(normalizeFilesystemRootPath(raw))
            ?.toAbsolutePath()
            ?.normalize()
            ?: throw EchoError.Unauthorized.asException("Invalid folder cover path")
        return withContext(Dispatchers.IO) {
            if (!Files.exists(candidate)) {
                if (!candidate.startsWith(canonicalRoot)) {
                    throw EchoError.Unauthorized.asException("Folder cover escapes granted root '$rootId'")
                }
                return@withContext null
            }
            val real = resolveRealPathOrAbsolute(candidate)
            if (!real.startsWith(canonicalRoot)) {
                throw EchoError.Unauthorized.asException("Folder cover escapes granted root '$rootId'")
            }
            if (!Files.isRegularFile(real)) return@withContext null
            ImageSource.Uri(real.toUri().toString())
        }
    }

    override suspend fun setWatchedRoots(roots: List<EchoFileRoot>) {
        if (closed.get()) return
        val resolvedRoots = registerWatchedRoots(roots)
        val desiredKeys = roots.map { it.id to it.uri }
        val staleJob = watchLock.withLock {
            if (watcherJob?.isActive == true && watchedRootKeys == desiredKeys) return
            watchedRootKeys = desiredKeys
            watcherJob.also { watcherJob = null }
        }
        closeActiveWatchService()
        staleJob?.cancelAndJoin()
        if (resolvedRoots.isEmpty() || closed.get()) return
        watchLock.withLock {
            if (closed.get() || watchedRootKeys != desiredKeys || watcherJob?.isActive == true) {
                return@withLock
            }
            watcherJob = scope.launch(Dispatchers.IO) {
                runJvmWatchLoop(resolvedRoots)
            }
        }
    }

    override suspend fun pollWatchChanges(): Boolean = pendingWatchChanged.getAndSet(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        closeActiveWatchService()
        scope.cancel()
    }

    private fun closeActiveWatchService() {
        val service = activeWatchService.getAndSet(null) ?: return
        try {
            service.close()
        } catch (_: Throwable) {
        }
    }

    private suspend fun registerWatchedRoots(roots: List<EchoFileRoot>): List<NioPath> {
        if (roots.isEmpty()) return emptyList()
        val resolved = withContext(Dispatchers.IO) {
            roots.mapNotNull { root ->
                val raw = resolveJvmPathInput(root.uri) ?: return@mapNotNull null
                val path = parseNioPathOrNull(normalizeFilesystemRootPath(raw)) ?: return@mapNotNull null
                val canonical = resolveRealPathOrAbsolute(path)
                root.id to canonical
            }
        }
        rootsLock.withLock {
            for ([id, canonical] in resolved) {
                grantedRoots[id] = canonical
            }
        }
        return resolved.map { it.second }.distinct()
    }

    private fun runJvmWatchLoop(roots: List<NioPath>) {
        val watchService = try {
            FileSystems.getDefault().newWatchService()
        } catch (_: Throwable) {
            return
        }
        activeWatchService.set(watchService)
        val keyToDir = mutableMapOf<WatchKey, NioPath>()
        val dirToKey = mutableMapOf<NioPath, WatchKey>()
        try {
            registerAllJvmTreeWatches(watchService, roots, keyToDir, dirToKey)
            while (!closed.get() && activeWatchService.get() === watchService) {
                val key = try {
                    watchService.take()
                } catch (_: ClosedWatchServiceException) {
                    break
                } catch (_: InterruptedException) {
                    break
                }
                val watchedDir = keyToDir[key]
                var needsRefresh = processJvmKeyEvents(key, watchedDir)
                if (!key.reset()) {
                    keyToDir.remove(key)?.let { dirToKey.remove(it) }
                    pendingWatchChanged.set(true)
                    needsRefresh = true
                }
                if (needsRefresh) {
                    clearJvmWatchKeys(keyToDir, dirToKey)
                    registerAllJvmTreeWatches(watchService, roots, keyToDir, dirToKey)
                }
            }
        } finally {
            clearJvmWatchKeys(keyToDir, dirToKey)
            activeWatchService.compareAndSet(watchService, null)
            try {
                watchService.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun processJvmKeyEvents(key: WatchKey, watchedDir: NioPath?): Boolean {
        var needsRefresh = false
        for (event in key.pollEvents()) {
            val kind = event.kind()
            if (kind == StandardWatchEventKinds.OVERFLOW) {
                pendingWatchChanged.set(true)
                needsRefresh = true
                continue
            }
            val entryName = (event.context() as? NioPath)?.fileName?.toString()
            if (entryName != null && entryName.startsWith(".") && !entryName.equals(".nomedia", ignoreCase = true)) {
                continue
            }
            pendingWatchChanged.set(true)
            if (kind == StandardWatchEventKinds.ENTRY_CREATE && watchedDir != null && entryName != null) {
                val child = watchedDir.resolve(entryName)
                if (Files.isDirectory(child)) needsRefresh = true
            } else if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
                needsRefresh = true
            }
        }
        return needsRefresh
    }

    private fun registerAllJvmTreeWatches(
        watchService: WatchService,
        roots: List<NioPath>,
        keyToDir: MutableMap<WatchKey, NioPath>,
        dirToKey: MutableMap<NioPath, WatchKey>,
    ) {
        val seenNodes = hashSetOf<Any>()
        for (root in roots) {
            if (keyToDir.size >= MAX_JVM_WATCH_DIRS) break
            registerSingleRootTree(watchService, root, seenNodes, keyToDir, dirToKey)
        }
    }

    private fun registerSingleRootTree(
        watchService: WatchService,
        root: NioPath,
        seenNodes: MutableSet<Any>,
        keyToDir: MutableMap<WatchKey, NioPath>,
        dirToKey: MutableMap<NioPath, WatchKey>,
    ) {
        if (!Files.isDirectory(root)) return
        val queue = ArrayDeque<Pair<NioPath, Int>>()
        val rootNode: Any = readNodeKeyOrNull(root) ?: root.toString()
        if (!seenNodes.add(rootNode)) return
        queue.addLast(root to 0)
        while (queue.isNotEmpty() && keyToDir.size < MAX_JVM_WATCH_DIRS) {
            val [dir, depth] = queue.removeFirst()
            if (dir !in dirToKey) {
                val key = try {
                    dir.register(
                        watchService,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE,
                        StandardWatchEventKinds.OVERFLOW,
                    )
                } catch (_: Throwable) {
                    null
                }
                if (key != null) {
                    keyToDir[key] = dir
                    dirToKey[dir] = key
                }
            }
            if (depth >= MAX_SCAN_DIRECTORY_DEPTH) continue
            val children = listDirectoryEntriesOrNull(dir) ?: continue
            for (child in children) {
                if (keyToDir.size + queue.size >= MAX_JVM_WATCH_DIRS) break
                val name = child.fileName?.toString() ?: continue
                if (name.startsWith(".")) continue
                val attrs = readAttributesOrNull(child) ?: continue
                if (!attrs.isDirectory) continue
                val node: Any = attrs.fileKey() ?: resolveRealPathOrAbsolute(child).toString()
                if (seenNodes.add(node)) queue.addLast(child to (depth + 1))
            }
        }
    }

    private fun clearJvmWatchKeys(
        keyToDir: MutableMap<WatchKey, NioPath>,
        dirToKey: MutableMap<NioPath, WatchKey>,
    ) {
        for (key in keyToDir.keys) key.cancel()
        keyToDir.clear()
        dirToKey.clear()
    }

    private suspend fun requireGrantedRoot(rootId: String): NioPath =
        rootsLock.withLock { grantedRoots[rootId] }
            ?: throw EchoError.Unauthorized.asException("Folder root '$rootId' is not authorized")

    private suspend fun resolveConfinedRegularFile(
        rootId: String,
        relativePath: String,
        playUri: String,
    ): NioPath? {
        val canonicalRoot = requireGrantedRoot(rootId)
        val cleanRel = normalizeRelativePath(relativePath)
            ?: throw EchoError.Unauthorized.asException("Invalid relative path '$relativePath'")
        if (playUri.isNotBlank()) {
            verifyJvmPlayUriConfined(rootId, playUri, canonicalRoot)
        }
        val candidate = canonicalRoot.resolve(cleanRel).normalize()
        if (!candidate.startsWith(canonicalRoot)) {
            throw EchoError.Unauthorized.asException("Path escapes granted root '$rootId'")
        }
        return withContext(Dispatchers.IO) {
            if (!Files.exists(candidate)) return@withContext null
            val real = resolveRealPathOrAbsolute(candidate)
            if (!real.startsWith(canonicalRoot)) {
                throw EchoError.Unauthorized.asException("Symlink escapes granted root '$rootId'")
            }
            if (!Files.isRegularFile(real)) null else real
        }
    }

    private suspend fun verifyJvmPlayUriConfined(
        rootId: String,
        playUri: String,
        canonicalRoot: NioPath,
    ) {
        val raw = resolveJvmPathInput(playUri)
            ?: throw EchoError.Unauthorized.asException("Invalid file URI for root '$rootId'")
        val uriPath = parseNioPathOrNull(normalizeFilesystemRootPath(raw))
            ?.toAbsolutePath()
            ?.normalize()
            ?: throw EchoError.Unauthorized.asException("Invalid file URI path for root '$rootId'")
        val resolved = withContext(Dispatchers.IO) {
            if (Files.exists(uriPath)) resolveRealPathOrAbsolute(uriPath) else uriPath
        }
        if (!resolved.startsWith(canonicalRoot)) {
            throw EchoError.Unauthorized.asException("File URI escapes granted root '$rootId'")
        }
    }

    private suspend fun readJvmRangeFromPath(
        path: NioPath,
        offset: Long,
        length: Int,
    ): ByteArray = withContext(Dispatchers.IO) {
        openReadChannel(path)?.use { channel ->
            readJvmChannelSlice(channel, channel.size(), offset, length)
        } ?: ByteArray(0)
    }

    private suspend fun writeJvmMirrorFile(
        safeSubdir: String,
        safeKey: String,
        bytes: ByteArray,
    ): NioPath? = mirrorLock.withLock {
        withContext(Dispatchers.IO) {
            val dir = cacheBaseDir.resolve(safeSubdir)
            try {
                Files.createDirectories(dir)
            } catch (_: Throwable) {
                return@withContext null
            }
            val target = dir.resolve(safeKey)
            if (Files.isRegularFile(target)) return@withContext target
            val tmp = dir.resolve(".$safeKey.tmp.${System.nanoTime()}")
            writeTempAndMoveJvm(tmp, target, bytes)
        }
    }

    private fun writeTempAndMoveJvm(tmp: NioPath, target: NioPath, bytes: ByteArray): NioPath? = try {
        Files.write(tmp, bytes)
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }
        target
    } catch (c: CancellationException) {
        deleteQuietly(tmp)
        throw c
    } catch (_: Throwable) {
        deleteQuietly(tmp)
        if (Files.isRegularFile(target)) target else null
    }

    private fun buildRootForPath(path: NioPath, labelOverride: String? = null): EchoFileRoot {
        val normalized = normalizeFilesystemRootPath(path.toAbsolutePath().normalize().toString())
            .ifEmpty { "/" }
        val label = labelOverride?.takeIf(String::isNotBlank)
            ?: normalized.trimEnd('/').substringAfterLast('/').ifBlank { normalized }
        return EchoFileRoot(
            id = "dir_${fnv1a64Hex(normalized)}",
            label = label,
            uri = pathToFileUri(normalized),
        )
    }
}

private fun resolveJvmPathInput(uriOrPath: String): String? {
    val trimmed = uriOrPath.trim()
    if (trimmed.isEmpty() || '\u0000' in trimmed) return null
    return if (isFileUri(trimmed)) fileUriToPath(trimmed) else trimmed
}

private fun parseNioPathOrNull(path: String): NioPath? = try {
    if (path.isBlank()) null else Paths.get(path)
} catch (_: Throwable) {
    null
}

private fun resolveUserMusicPathOrNull(home: String): NioPath? = try {
    Paths.get(home, "Music")
} catch (_: Throwable) {
    null
}

private fun resolveRealPathOrAbsolute(path: NioPath): NioPath = try {
    path.toRealPath()
} catch (_: Throwable) {
    path.toAbsolutePath().normalize()
}

private fun readAttributesOrNull(path: NioPath): BasicFileAttributes? = try {
    Files.readAttributes(path, BasicFileAttributes::class.java)
} catch (_: Throwable) {
    null
}

private fun readNodeKeyOrNull(path: NioPath): Any? = readAttributesOrNull(path)?.fileKey()

private fun listDirectoryEntriesOrNull(dir: NioPath): List<NioPath>? = try {
    Files.newDirectoryStream(dir).use { stream ->
        stream.toList()
    }
} catch (_: Throwable) {
    null
}

private fun openReadChannel(path: NioPath): FileChannel? = try {
    FileChannel.open(path, StandardOpenOption.READ)
} catch (_: Throwable) {
    null
}

private fun readJvmChannelSlice(
    channel: FileChannel,
    fileSize: Long,
    offset: Long,
    length: Int,
): ByteArray {
    if (offset < 0L || length <= 0 || offset >= fileSize) return ByteArray(0)
    val clamped = minOf(length.toLong(), fileSize - offset).toInt()
    if (clamped <= 0) return ByteArray(0)
    val buffer = ByteBuffer.allocate(clamped)
    var pos = offset
    while (buffer.hasRemaining()) {
        val n = channel.read(buffer, pos)
        if (n <= 0) break
        pos += n
    }
    val readCount = buffer.position()
    val arr = buffer.array()
    return if (readCount == arr.size) arr else arr.copyOf(readCount)
}

private fun deleteQuietly(path: NioPath) {
    try {
        Files.deleteIfExists(path)
    } catch (_: Throwable) {
    }
}

private fun resolveJvmExtCacheDir(safePkg: String, safeExt: String): NioPath {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    val home = System.getProperty("user.home").orEmpty()
    val base = when {
        os.contains("win") -> {
            System.getenv("LOCALAPPDATA")?.takeIf(String::isNotBlank)
                ?: System.getenv("TEMP")?.takeIf(String::isNotBlank)
                ?: System.getProperty("java.io.tmpdir").orEmpty().ifBlank { "." }
        }
        os.contains("mac") || os.contains("darwin") -> {
            if (home.isNotBlank()) "$home/Library/Caches" else System.getProperty("java.io.tmpdir").orEmpty().ifBlank { "." }
        }
        else -> {
            System.getenv("XDG_CACHE_HOME")?.takeIf(String::isNotBlank)
                ?: if (home.isNotBlank()) "$home/.cache" else System.getProperty("java.io.tmpdir").orEmpty().ifBlank { "." }
        }
    }
    return Paths.get(base, "echo", "ext-files", safePkg, safeExt)
}

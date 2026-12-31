package dev.brahmkshatriya.echo.host

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val ANDROID_PICK_FOLDER_TIMEOUT = 5.minutes
private const val MAX_ANDROID_SAF_WATCH_CURSORS: Int = 48
private const val ANDROID_SAF_CURSOR_REFRESH_DEBOUNCE_MS: Long = 600L

private val ANDROID_CHILD_PROJECTION = arrayOf(
    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
    DocumentsContract.Document.COLUMN_MIME_TYPE,
    DocumentsContract.Document.COLUMN_SIZE,
    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
)

private val ANDROID_SAF_WATCH_PROJECTION = arrayOf(
    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
    DocumentsContract.Document.COLUMN_MIME_TYPE,
)

public actual fun createPlatformHostFiles(
    packageId: String,
    extensionId: String,
    storage: EchoStorage,
    folderPicker: EchoFolderPicker?,
    folderPickerProvider: (() -> EchoFolderPicker?)?,
): EchoFiles = AndroidEchoHostFiles(
    safePkg = validateSafeExtensionIdentifier(packageId, "packageId"),
    safeExt = validateSafeExtensionIdentifier(extensionId, "extensionId"),
    extensionId = extensionId,
    storage = storage,
    folderPicker = folderPicker,
    folderPickerProvider = folderPickerProvider,
)

private data class GrantedAndroidRoot(
    val treeUri: Uri,
    val authority: String,
    val treeDocId: String,
)

private data class PendingAndroidSafDir(
    val dirDocId: String,
    val relDir: String,
    val depth: Int,
)

private data class AndroidSafChild(
    val documentId: String,
    val name: String,
    val mimeType: String?,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
)

private class AndroidScanSession(
    val sessionId: String,
    val rootId: String,
    val rootLabel: String,
    val treeUri: Uri?,
    val filter: HostScanFilter,
    val ignoreNomedia: Boolean,
    var rootError: String? = null,
    var done: Boolean = false,
) {
    val lock = Mutex()
    val pendingDirs = ArrayDeque<PendingAndroidSafDir>()
    val seenDocIds = hashSetOf<String>()
    var currentDir: PendingAndroidSafDir? = null
    var currentChildren: List<AndroidSafChild> = emptyList()
    var currentIndex: Int = 0
    var discoveredCount: Int = 0
}

private class AndroidEchoHostFiles(
    private val safePkg: String,
    private val safeExt: String,
    private val extensionId: String,
    private val storage: EchoStorage,
    private val folderPicker: EchoFolderPicker?,
    private val folderPickerProvider: (() -> EchoFolderPicker?)?,
) : EchoFiles, AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val pickerLock = Any()
    private val activePickers = linkedSetOf<CompletableDeferred<Uri?>>()

    private val rootsLock = Mutex()
    private val grantedRoots = linkedMapOf<String, GrantedAndroidRoot>()

    private val sessionsLock = Mutex()
    private val nextSessionId = AtomicLong(1L)
    private val sessions = linkedMapOf<String, AndroidScanSession>()

    private val mirrorLock = Mutex()

    private val watchLock = Mutex()
    private var watcherJob: Job? = null
    private var watchedRootKeys: List<Pair<String, String>> = emptyList()
    private val pendingWatchChanged = AtomicBoolean(false)

    private fun appContext(): Context? = EchoAndroidDriverContext.appContext

    private fun extCacheDir(safeSubdir: String): File? {
        val ctx = appContext() ?: return null
        return File(ctx.cacheDir, "echo_ext_files/$safePkg/$safeExt/$safeSubdir")
    }

    private fun activeFolderPicker(): EchoFolderPicker? = folderPickerProvider?.invoke() ?: folderPicker

    override suspend fun capabilities(): EchoFilesCapabilities {
        val hasContext = appContext() != null
        val hasPicker = activeFolderPicker() != null || EchoAndroidDriverContext.documentTreePicker != null
        return EchoFilesCapabilities(
            available = hasContext,
            supportsDirectPaths = false,
            supportsFolderPicker = hasContext && hasPicker,
            supportsWatching = hasContext,
        )
    }

    override suspend fun pickFolder(title: String?, initialPath: String?): EchoFileRoot? {
        val context = appContext() ?: return null
        val treeUri = pickTreeUri(title, initialPath) ?: return null
        val root = withContext(Dispatchers.IO) {
            takePersistableReadPermissionSafely(context, treeUri)
            val label = resolveTreeDisplayName(context, treeUri)
            EchoFileRoot(
                id = "saf_${fnv1a64Hex(treeUri.toString())}",
                label = label,
                uri = treeUri.toString(),
            )
        }
        registerGrantedRoot(root.id, treeUri)
        return root
    }

    private suspend fun pickTreeUri(title: String?, initialPath: String?): Uri? {
        val customPicker = activeFolderPicker()
        if (customPicker != null) {
            val picked = customPicker.invoke(extensionId, title, initialPath)
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: return null
            return parseAndroidUriOrNull(picked)
        }
        val safPicker = EchoAndroidDriverContext.documentTreePicker ?: return null
        val deferred = CompletableDeferred<Uri?>()
        synchronized(pickerLock) { activePickers += deferred }
        return try {
            try {
                safPicker.pickDocumentTree(EchoAndroidUriCallback { uri -> deferred.complete(uri) })
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                deferred.complete(null)
            }
            withTimeoutOrNull(ANDROID_PICK_FOLDER_TIMEOUT) { deferred.await() }
        } finally {
            synchronized(pickerLock) { activePickers.remove(deferred) }
        }
    }

    override suspend fun suggestedMusicFolders(): List<EchoFileRoot> = emptyList()

    override suspend fun addFolderPath(path: String): EchoFileRoot? = null

    override suspend fun hasReadAccess(root: EchoFileRoot): Boolean {
        val context = appContext() ?: return false
        val treeUri = parseAndroidUriOrNull(root.uri) ?: return false
        val accessible = withContext(Dispatchers.IO) {
            checkSafTreeReadAccess(context, treeUri)
        }
        if (accessible) {
            registerGrantedRoot(root.id, treeUri)
        }
        return accessible
    }

    override suspend fun releaseRoot(root: EchoFileRoot) {
        rootsLock.withLock {
            grantedRoots.remove(root.id)
        }
        withContext(Dispatchers.IO) {
            val context = appContext() ?: return@withContext
            val treeUri = parseAndroidUriOrNull(root.uri) ?: return@withContext
            try {
                context.contentResolver.releasePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
        }
    }

    override suspend fun startScan(
        root: EchoFileRoot,
        audioExtensions: Set<String>,
        coverFileNames: Set<String>,
        lyricExtensions: Set<String>,
        ignoreNomedia: Boolean,
    ): String {
        val sessionId = "saf_scan_${nextSessionId.getAndIncrement()}"
        val filter = HostScanFilter(audioExtensions, coverFileNames, lyricExtensions)
        val context = appContext()
        val treeUri = parseAndroidUriOrNull(root.uri)
        val rootDocId = treeUri?.let(::resolveTreeDocumentIdOrNull)

        val session = AndroidScanSession(
            sessionId = sessionId,
            rootId = root.id,
            rootLabel = root.label,
            treeUri = treeUri,
            filter = filter,
            ignoreNomedia = ignoreNomedia,
        )
        when {
            context == null -> {
                session.rootError = "Android context unavailable while scanning '${root.label}'"
                session.done = true
            }
            treeUri == null || rootDocId == null -> {
                session.rootError = "Invalid SAF tree URI for '${root.label}'"
                session.done = true
            }
            else -> {
                registerGrantedRoot(root.id, treeUri)
                session.seenDocIds += rootDocId
                session.pendingDirs.addLast(PendingAndroidSafDir(rootDocId, "", depth = 0))
            }
        }
        sessionsLock.withLock {
            sessions[sessionId] = session
        }
        return sessionId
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
            val context = appContext()
            val treeUri = session.treeUri
            if (context == null || treeUri == null) {
                session.rootError = "Android context unavailable while scanning '${session.rootLabel}'"
                session.done = true
                return@withLock EchoFileScanChunk(
                    sessionId = sessionId,
                    discoveredCount = session.discoveredCount,
                    done = true,
                    rootError = session.rootError,
                )
            }
            withContext(Dispatchers.IO) {
                pollAndroidScanChunkIo(context, treeUri, session, limit)
            }
        }
    }

    private suspend fun pollAndroidScanChunkIo(
        context: Context,
        treeUri: Uri,
        session: AndroidScanSession,
        limit: Int,
    ): EchoFileScanChunk {
        val files = mutableListOf<EchoFileEntry>()
        val coverFiles = mutableListOf<EchoFileEntry>()
        val lyricFiles = mutableListOf<EchoFileEntry>()
        var chunkCount = 0

        while (chunkCount < limit) {
            currentCoroutineContext().ensureActive()
            if (session.currentIndex >= session.currentChildren.size) {
                if (!advanceSafDirectory(context, treeUri, session)) break
            }
            val dir = session.currentDir ?: break
            val child = session.currentChildren[session.currentIndex++]
            val added = processSafChild(session, treeUri, dir, child, files, coverFiles, lyricFiles)
            if (added) {
                chunkCount++
                session.discoveredCount++
            }
        }

        if (session.rootError != null ||
            (session.pendingDirs.isEmpty() && session.currentIndex >= session.currentChildren.size)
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

    private fun advanceSafDirectory(
        context: Context,
        treeUri: Uri,
        session: AndroidScanSession,
    ): Boolean {
        while (session.pendingDirs.isNotEmpty()) {
            val nextDir = session.pendingDirs.removeFirst()
            val children = try {
                querySafDirectoryChildren(context, treeUri, nextDir.dirDocId)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (nextDir.depth == 0) {
                    session.rootError = t.message ?: "Unable to read SAF folder '${session.rootLabel}'"
                    session.done = true
                    return false
                }
                continue
            }
            if (session.ignoreNomedia &&
                children.any { !it.isDirectory && it.name.equals(".nomedia", ignoreCase = true) }
            ) {
                continue
            }
            session.currentDir = nextDir
            session.currentChildren = children
            session.currentIndex = 0
            if (children.isNotEmpty()) return true
        }
        session.currentDir = null
        session.currentChildren = emptyList()
        session.currentIndex = 0
        return false
    }

    private fun processSafChild(
        session: AndroidScanSession,
        treeUri: Uri,
        dir: PendingAndroidSafDir,
        child: AndroidSafChild,
        files: MutableList<EchoFileEntry>,
        coverFiles: MutableList<EchoFileEntry>,
        lyricFiles: MutableList<EchoFileEntry>,
    ): Boolean {
        if (child.name.startsWith(".")) return false
        val childRel = if (dir.relDir.isEmpty()) child.name else "${dir.relDir}/${child.name}"
        if (child.isDirectory) {
            if (dir.depth < MAX_SCAN_DIRECTORY_DEPTH && session.seenDocIds.add(child.documentId)) {
                session.pendingDirs.addLast(PendingAndroidSafDir(child.documentId, childRel, dir.depth + 1))
            }
            return false
        }
        val kind = session.filter.classify(child.name) ?: return false
        val cleanRel = normalizeRelativePath(childRel) ?: return false
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId).toString()
        val mime = if (kind == HostMatchedFileKind.Audio) {
            child.mimeType?.takeIf { it.startsWith("audio/") } ?: guessAudioMimeType(child.name)
        } else {
            child.mimeType
        }
        val entry = EchoFileEntry(
            rootId = session.rootId,
            relativePath = cleanRel,
            name = child.name,
            playUri = docUri,
            sizeBytes = child.sizeBytes,
            lastModifiedMs = child.lastModifiedMs,
            mimeType = mime,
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
        val uri = requireConfinedDocumentUri(rootId, relativePath, playUri)
        val context = appContext() ?: return EchoFileSliceResult()
        return withContext(Dispatchers.IO) {
            val pfd = openReadFileDescriptorOrNull(context, uri)
                ?: return@withContext EchoFileSliceResult()
            pfd.use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { stream ->
                    val channel = stream.channel
                    val size = resolveChannelSize(channel, descriptor.statSize)
                    if (size <= 0L) return@withContext EchoFileSliceResult(fileSize = 0L)
                    buildHostFileSliceResult(
                        fileSize = size,
                        headBytes = headBytes,
                        tailBytes = tailBytes,
                        parseOggGranule = parseOggGranule,
                    ) { offset, length ->
                        readFileChannelSlice(channel, size, offset, length)
                    }
                }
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
        val uri = requireConfinedDocumentUri(rootId, relativePath, playUri)
        val clamped = length.coerceAtMost(MAX_RANGE_READ_BYTES)
        if (offset < 0L || clamped <= 0) return ByteArray(0)
        return readAndroidUriRange(uri, offset, clamped)
    }

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        maxBytes: Int,
    ): String? {
        val uri = requireConfinedDocumentUri(rootId, relativePath, playUri)
        val clamped = maxBytes.coerceAtMost(MAX_TEXT_READ_BYTES)
        if (clamped <= 0) return null
        val context = appContext() ?: return null
        return withContext(Dispatchers.IO) {
            readAndroidTextStream(context, uri, clamped)
        }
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
        val uri = requireConfinedDocumentUri(rootId, relativePath, playUri)
        return extractImageSliceToCache(
            storage = storage,
            cacheSubdir = cacheSubdir,
            offset = offset,
            length = length,
            readSlice = { readAndroidUriRange(uri, offset, length) },
            writeMirrorFile = { safeSubdir, safeKey, bytes ->
                writeAndroidMirrorFile(safeSubdir, safeKey, bytes)
            },
            mirrorFileUriIfPresent = ::existingAndroidMirrorUri,
        )
    }

    override suspend fun resolveCachedImage(cacheSubdir: String, key: String): ImageSource? =
        resolveCachedImageWithMirror(
            storage = storage,
            cacheSubdir = cacheSubdir,
            key = key,
            mirrorFileUriIfPresent = ::existingAndroidMirrorUri,
            deleteMirrorFile = ::deleteAndroidMirrorFile,
            writeMirrorFileAndGetUri = { safeSubdir, safeKey, bytes ->
                writeAndroidMirrorFile(safeSubdir, safeKey, bytes)?.let { Uri.fromFile(it).toString() }
            },
        )

    private suspend fun existingAndroidMirrorUri(safeSubdir: String, safeKey: String): String? =
        withContext(Dispatchers.IO) {
            val file = extCacheDir(safeSubdir)?.let { File(it, safeKey) }
            if (file != null && file.isFile) Uri.fromFile(file).toString() else null
        }

    private suspend fun deleteAndroidMirrorFile(safeSubdir: String, safeKey: String) {
        mirrorLock.withLock {
            withContext(Dispatchers.IO) {
                val file = extCacheDir(safeSubdir)?.let { File(it, safeKey) }
                if (file != null && file.exists()) {
                    file.delete()
                }
            }
        }
    }

    override suspend fun resolveFolderCoverSource(rootId: String, playUri: String): ImageSource? {
        val uri = requireConfinedTreeChildUri(rootId, playUri)
        return ImageSource.Uri(uri.toString())
    }

    override suspend fun setWatchedRoots(roots: List<EchoFileRoot>) {
        if (closed.get()) return
        for ([rootId, _, rootUri] in roots) {
            val treeUri = parseAndroidUriOrNull(rootUri) ?: continue
            registerGrantedRoot(rootId, treeUri)
        }
        val desiredKeys = roots.map { it.id to it.uri }
        val staleJob = watchLock.withLock {
            if (watcherJob?.isActive == true && watchedRootKeys == desiredKeys) return
            watchedRootKeys = desiredKeys
            watcherJob.also { watcherJob = null }
        }
        staleJob?.cancelAndJoin()
        val context = appContext()
        if (roots.isEmpty() || context == null || closed.get()) return
        watchLock.withLock {
            if (closed.get() || watchedRootKeys != desiredKeys || watcherJob?.isActive == true) {
                return@withLock
            }
            watcherJob = scope.launch {
                try {
                    observeAndroidSafRoots(context, roots).collect {
                        pendingWatchChanged.set(true)
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
            }
        }
    }

    override suspend fun pollWatchChanges(): Boolean = pendingWatchChanged.getAndSet(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        cancelPendingPickers()
        scope.cancel()
    }

    private fun cancelPendingPickers() {
        val pending = synchronized(pickerLock) {
            activePickers.toList().also { activePickers.clear() }
        }
        for (deferred in pending) {
            deferred.complete(null)
        }
    }

    private suspend fun registerGrantedRoot(rootId: String, treeUri: Uri) {
        val authority = treeUri.authority?.takeIf(String::isNotBlank) ?: return
        val docId = resolveTreeDocumentIdOrNull(treeUri) ?: return
        rootsLock.withLock {
            grantedRoots[rootId] = GrantedAndroidRoot(
                treeUri = treeUri,
                authority = authority,
                treeDocId = docId,
            )
        }
    }

    private suspend fun requireConfinedDocumentUri(
        rootId: String,
        relativePath: String,
        playUri: String,
    ): Uri {
        normalizeRelativePath(relativePath)
            ?: throw EchoError.Unauthorized.asException("Invalid relative path '$relativePath'")
        return requireConfinedTreeChildUri(rootId, playUri)
    }

    private suspend fun requireConfinedTreeChildUri(rootId: String, playUri: String): Uri {
        val granted = rootsLock.withLock { grantedRoots[rootId] }
            ?: throw EchoError.Unauthorized.asException("Folder root '$rootId' is not authorized")
        val uri = parseAndroidUriOrNull(playUri)
            ?: throw EchoError.Unauthorized.asException("Invalid SAF URI")
        val docTreeId = resolveTreeDocumentIdOrNull(uri)
        val confined = uri.scheme == "content" &&
            uri.authority == granted.authority &&
            DocumentsContract.isTreeUri(uri) &&
            docTreeId == granted.treeDocId
        if (!confined) {
            throw EchoError.Unauthorized.asException("SAF URI escapes granted root '$rootId'")
        }
        return uri
    }

    private suspend fun readAndroidUriRange(uri: Uri, offset: Long, length: Int): ByteArray {
        val context = appContext() ?: return ByteArray(0)
        return withContext(Dispatchers.IO) {
            val pfd = openReadFileDescriptorOrNull(context, uri) ?: return@withContext ByteArray(0)
            pfd.use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { stream ->
                    val channel = stream.channel
                    val size = resolveChannelSize(channel, descriptor.statSize)
                    readFileChannelSlice(channel, size, offset, length)
                }
            }
        }
    }

    private suspend fun writeAndroidMirrorFile(
        safeSubdir: String,
        safeKey: String,
        bytes: ByteArray,
    ): File? = mirrorLock.withLock {
        withContext(Dispatchers.IO) {
            val dir = extCacheDir(safeSubdir) ?: return@withContext null
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return@withContext null
            val target = File(dir, safeKey)
            if (target.isFile) return@withContext target
            val tmp = File(dir, ".$safeKey.tmp.${System.nanoTime()}")
            writeTempAndRenameAndroid(tmp, target, bytes)
        }
    }

    private fun writeTempAndRenameAndroid(tmp: File, target: File, bytes: ByteArray): File? = try {
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
        }
        if (tmp.renameTo(target)) {
            target
        } else {
            tmp.delete()
            if (target.isFile) target else null
        }
    } catch (c: CancellationException) {
        tmp.delete()
        throw c
    } catch (_: Throwable) {
        tmp.delete()
        null
    }
}

@Suppress("UseKtx", "AndroidLintUseKtx")
private fun parseAndroidUriOrNull(raw: String): Uri? = try {
    if (raw.isBlank()) null else Uri.parse(raw)
} catch (_: Throwable) {
    null
}

private fun resolveTreeDocumentIdOrNull(uri: Uri): String? = try {
    DocumentsContract.getTreeDocumentId(uri)
} catch (_: Throwable) {
    null
}

private fun takePersistableReadPermissionSafely(context: Context, treeUri: Uri) {
    try {
        context.contentResolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
    } catch (_: Throwable) {
    }
}

private fun checkSafTreeReadAccess(context: Context, treeUri: Uri): Boolean {
    val hasPersisted = context.contentResolver.persistedUriPermissions.any {
        it.uri == treeUri && it.isReadPermission
    }
    if (!hasPersisted) return false
    val docId = resolveTreeDocumentIdOrNull(treeUri) ?: return false
    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
    return try {
        context.contentResolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
            null,
            null,
            null,
        )?.use { it.moveToFirst() } == true
    } catch (_: Throwable) {
        false
    }
}

private fun resolveTreeDisplayName(context: Context, treeUri: Uri): String {
    val docId = resolveTreeDocumentIdOrNull(treeUri)
    if (docId != null) {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val queried = try {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf(String::isNotBlank) else null
            }
        } catch (_: Throwable) {
            null
        }
        if (queried != null) return queried
        val suffix = docId.substringAfter(':').substringAfterLast('/').trim()
        if (suffix.isNotEmpty()) return suffix
    }
    return treeUri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "Music Folder"
}

private fun querySafDirectoryChildren(
    context: Context,
    treeUri: Uri,
    parentDocId: String,
): List<AndroidSafChild> {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
    val cursor = context.contentResolver.query(childrenUri, ANDROID_CHILD_PROJECTION, null, null, null)
        ?: throw IllegalStateException("SAF query returned null cursor for '$parentDocId'")
    val result = mutableListOf<AndroidSafChild>()
    cursor.use { c ->
        val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
        val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        while (c.moveToNext()) {
            val docId = if (idIdx >= 0) c.getString(idIdx) else null
            val name = if (nameIdx >= 0) c.getString(nameIdx) else null
            if (docId.isNullOrBlank() || name.isNullOrBlank()) continue
            val mime = if (mimeIdx >= 0) c.getString(mimeIdx) else null
            val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
            val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L
            val modified = if (modIdx >= 0 && !c.isNull(modIdx)) c.getLong(modIdx) else 0L
            result += AndroidSafChild(docId, name, mime, isDir, size, modified)
        }
    }
    return result
}

private fun openReadFileDescriptorOrNull(context: Context, uri: Uri) = try {
    context.contentResolver.openFileDescriptor(uri, "r")
} catch (_: Throwable) {
    null
}

private fun resolveChannelSize(channel: FileChannel, statSize: Long): Long {
    val channelSize = try {
        channel.size()
    } catch (_: Throwable) {
        -1L
    }
    return if (channelSize > 0L) channelSize else statSize
}

private fun readFileChannelSlice(
    channel: FileChannel,
    fileSize: Long,
    offset: Long,
    length: Int,
): ByteArray {
    if (offset < 0L || length <= 0) return ByteArray(0)
    if (fileSize in 1L..offset) return ByteArray(0)
    val clamped = if (fileSize > 0L) minOf(length.toLong(), fileSize - offset).toInt() else length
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

private fun readAndroidTextStream(context: Context, uri: Uri, maxBytes: Int): String? = try {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val chunk = ByteArray(8 * 1024)
        val out = ByteArrayOutputStream(minOf(maxBytes, chunk.size))
        var remaining = maxBytes
        while (remaining > 0) {
            val n = input.read(chunk, 0, minOf(chunk.size, remaining))
            if (n <= 0) break
            out.write(chunk, 0, n)
            remaining -= n
        }
        val bytes = out.toByteArray()
        if (bytes.isEmpty()) null else decodeTextWithCharsetFallback(bytes)
    }
} catch (_: Throwable) {
    null
}

private data class WatchedAndroidSafCursor(val cursor: Cursor, val observer: ContentObserver)

private class AndroidSafWatchHandles(private val context: Context) {
    private val opLock = Any()
    private val lock = Any()
    private val cursors = mutableListOf<WatchedAndroidSafCursor>()
    private val resolverObservers = mutableListOf<ContentObserver>()
    private var closed = false

    fun isClosed(): Boolean = synchronized(lock) { closed }

    fun attachAll(roots: List<EchoFileRoot>, handler: Handler, onRootChanged: (String) -> Unit) {
        synchronized(opLock) {
            if (isClosed()) return
            val nextCursors = mutableListOf<WatchedAndroidSafCursor>()
            val nextObservers = mutableListOf<ContentObserver>()
            var remainingBudget = MAX_ANDROID_SAF_WATCH_CURSORS
            for ([rootId, _, rootUri] in roots) {
                if (isClosed()) break
                val treeUri = parseAndroidUriOrNull(rootUri) ?: continue
                val rootDocId = resolveTreeDocumentIdOrNull(treeUri) ?: continue
                attachResolverObservers(treeUri, rootDocId, handler, nextObservers) {
                    if (!isClosed()) onRootChanged(rootId)
                }
                if (remainingBudget > 0 && !isClosed()) {
                    val opened = openDirCursors(treeUri, rootDocId, remainingBudget, handler) {
                        if (!isClosed()) onRootChanged(rootId)
                    }
                    remainingBudget -= opened.size
                    nextCursors += opened
                }
            }
            swapHandles(nextCursors, nextObservers)
        }
    }

    private fun swapHandles(
        nextCursors: List<WatchedAndroidSafCursor>,
        nextObservers: List<ContentObserver>,
    ) {
        val staleCursors: List<WatchedAndroidSafCursor>
        val staleObservers: List<ContentObserver>
        synchronized(lock) {
            if (closed) {
                staleCursors = nextCursors
                staleObservers = nextObservers
            } else {
                staleCursors = cursors.toList()
                staleObservers = resolverObservers.toList()
                cursors.clear()
                cursors += nextCursors
                resolverObservers.clear()
                resolverObservers += nextObservers
            }
        }
        releaseHandles(staleCursors, staleObservers)
    }

    fun closeAll() {
        val toCloseCursors: List<WatchedAndroidSafCursor>
        val toUnregister: List<ContentObserver>
        synchronized(lock) {
            closed = true
            toCloseCursors = cursors.toList()
            toUnregister = resolverObservers.toList()
            cursors.clear()
            resolverObservers.clear()
        }
        releaseHandles(toCloseCursors, toUnregister)
    }

    private fun attachResolverObservers(
        treeUri: Uri,
        rootDocId: String,
        handler: Handler,
        out: MutableList<ContentObserver>,
        onChanged: () -> Unit,
    ) {
        val resolver = context.contentResolver
        val uris = listOf(
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId),
            DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId),
        )
        for (uri in uris) {
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) = onChanged()
                override fun onChange(selfChange: Boolean, uri: Uri?) = onChanged()
            }
            val registered = try {
                resolver.registerContentObserver(uri, true, observer)
                true
            } catch (_: Throwable) {
                false
            }
            if (registered) out += observer
        }
    }

    private fun openDirCursors(
        treeUri: Uri,
        rootDocId: String,
        maxCursors: Int,
        handler: Handler,
        onChanged: () -> Unit,
    ): List<WatchedAndroidSafCursor> {
        val resolver = context.contentResolver
        val opened = mutableListOf<WatchedAndroidSafCursor>()
        val queue = ArrayDeque<String>()
        val seen = hashSetOf(rootDocId)
        queue.addLast(rootDocId)
        while (queue.isNotEmpty() && opened.size < maxCursors) {
            val dirDocId = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId)
            val cursor = try {
                resolver.query(childrenUri, ANDROID_SAF_WATCH_PROJECTION, null, null, null)
            } catch (_: Throwable) {
                null
            } ?: continue
            val childDirs = extractChildDirs(cursor)
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) = onChanged()
                override fun onChange(selfChange: Boolean, uri: Uri?) = onChanged()
            }
            val registered = try {
                cursor.registerContentObserver(observer)
                true
            } catch (_: Throwable) {
                false
            }
            if (registered) {
                opened += WatchedAndroidSafCursor(cursor, observer)
            } else {
                closeCursorSafely(cursor)
            }
            for (childId in childDirs) {
                if (opened.size + queue.size >= maxCursors) break
                if (seen.add(childId)) queue.addLast(childId)
            }
        }
        return opened
    }

    private fun extractChildDirs(cursor: Cursor): List<String> {
        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        if (idIdx < 0 || mimeIdx < 0) return emptyList()
        val out = mutableListOf<String>()
        try {
            if (!cursor.moveToFirst()) return emptyList()
            do {
                if (cursor.getString(mimeIdx) != DocumentsContract.Document.MIME_TYPE_DIR) continue
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                if (name != null && name.startsWith(".")) continue
                cursor.getString(idIdx)?.takeIf(String::isNotBlank)?.let(out::add)
            } while (cursor.moveToNext())
        } catch (_: Throwable) {
        }
        return out
    }

    private fun releaseHandles(
        cursorsToClose: List<WatchedAndroidSafCursor>,
        observers: List<ContentObserver>,
    ) {
        val resolver = context.contentResolver
        for (obs in observers) {
            try {
                resolver.unregisterContentObserver(obs)
            } catch (_: Throwable) {
            }
        }
        for ([cursor, observer] in cursorsToClose) {
            try {
                cursor.unregisterContentObserver(observer)
            } catch (_: Throwable) {
            }
            closeCursorSafely(cursor)
        }
    }

    private fun closeCursorSafely(cursor: Cursor) {
        try {
            cursor.close()
        } catch (_: Throwable) {
        }
    }
}

private fun observeAndroidSafRoots(context: Context, roots: List<EchoFileRoot>): Flow<String?> {
    if (roots.isEmpty()) return emptyFlow()
    return channelFlow {
        val handles = AndroidSafWatchHandles(context)
        val handler = Handler(Looper.getMainLooper())
        val refreshSignals = Channel<Unit>(Channel.CONFLATED)
        val notifyRootChanged: (String) -> Unit = { rootId ->
            if (!handles.isClosed()) {
                trySend(rootId)
                refreshSignals.trySend(Unit)
            }
        }
        val job = launch(Dispatchers.IO) {
            try {
                handles.attachAll(roots, handler, notifyRootChanged)
                for (ignored in refreshSignals) {
                    if (handles.isClosed()) break
                    delay(ANDROID_SAF_CURSOR_REFRESH_DEBOUNCE_MS.milliseconds)
                    while (refreshSignals.tryReceive().isSuccess) {
                        // Coalesce burst updates.
                    }
                    if (handles.isClosed()) break
                    handles.attachAll(roots, handler, notifyRootChanged)
                }
            } finally {
                handles.closeAll()
            }
        }
        try {
            job.join()
        } finally {
            withContext(NonCancellable) {
                handles.closeAll()
                refreshSignals.close()
                job.cancelAndJoin()
                handles.closeAll()
            }
        }
    }
}

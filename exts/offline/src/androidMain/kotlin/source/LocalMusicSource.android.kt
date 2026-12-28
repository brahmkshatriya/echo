package dev.brahmkshatriya.echo.offline.source

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.core.net.toUri
import dev.brahmkshatriya.echo.app.extensions.EchoAndroidExtensions
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.audio.AudioMetadataParser
import dev.brahmkshatriya.echo.offline.audio.RandomAccessSource
import dev.brahmkshatriya.echo.offline.audio.fnv1a64Hex
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * Delegates Android application context access to [EchoAndroidExtensions] for
 * [AndroidSafLocalMusicSource] (pure SAF, zero `READ_MEDIA_AUDIO` / `MediaStore` usage).
 */
object OfflineAndroid {
    fun init(context: Context) {
        EchoAndroidExtensions.init(context)
    }

    internal fun contextOrNull(): Context? = EchoAndroidExtensions.contextOrNull()

    /**
     * Takes a persistable read permission on a SAF tree URI returned by
     * `ActivityResultContracts.OpenDocumentTree()` and creates a [MusicRoot].
     */
    fun registerPickedTreeUri(context: Context, treeUri: Uri): MusicRoot {
        init(context)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatchingNonCancellation {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        val label = resolveTreeDisplayName(context, treeUri)
        return MusicRoot(
            id = "saf_${fnv1a64Hex(treeUri.toString())}",
            label = label,
            uri = treeUri.toString(),
            addedAtMs = offlineNowMs(),
        )
    }

    private fun resolveTreeDisplayName(context: Context, treeUri: Uri): String {
        val docId = runCatchingNonCancellation { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (docId != null) {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val queried = runCatchingNonCancellation {
                context.contentResolver.query(
                    docUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
                }
            }.getOrNull()
            if (queried != null) return queried
            val suffix = docId.substringAfter(':').substringAfterLast('/').trim()
            if (suffix.isNotEmpty()) return suffix
        }
        return treeUri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "Music Folder"
    }
}

/**
 * Pure Storage Access Framework (SAF) music source for Android.
 *
 * Uses single-query-per-directory `DocumentsContract.buildChildDocumentsUriUsingTree` traversal
 * instead of `DocumentFile.listFiles()` to avoid N+1 binder IPC overhead, and opens seekable
 * `ParcelFileDescriptor` channels for header-only tag parsing.
 */
class AndroidSafLocalMusicSource : LocalMusicSource {
    override val supportsFolderPicker: Boolean = true

    override suspend fun pickFolder(): MusicRoot? = null

    override suspend fun hasReadAccess(root: MusicRoot): Boolean = withContext(Dispatchers.IO) {
        val context = OfflineAndroid.contextOrNull() ?: return@withContext false
        val treeUri = runCatchingNonCancellation { root.uri.toUri() }.getOrNull() ?: return@withContext false
        val hasPersisted = context.contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isReadPermission
        }
        if (!hasPersisted) return@withContext false
        val docId = runCatchingNonCancellation { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return@withContext false
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        runCatchingNonCancellation {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null,
            )?.use { it.moveToFirst() } == true
        }.getOrDefault(false)
    }

    override suspend fun releaseRoot(root: MusicRoot) = withContext(Dispatchers.IO) {
        val context = OfflineAndroid.contextOrNull() ?: return@withContext
        val treeUri = runCatchingNonCancellation { root.uri.toUri() }.getOrNull() ?: return@withContext
        runCatchingNonCancellation {
            context.contentResolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        Unit
    }

    override fun observeRoots(roots: List<MusicRoot>): Flow<String?> =
        observeAndroidSafMusicRoots(roots)

    override suspend fun scanRoot(
        root: MusicRoot,
        ignoreNomedia: Boolean,
        onDiscovered: (Int) -> Unit,
    ): ScannedFolderListing = withContext(Dispatchers.IO) {
        val context = OfflineAndroid.contextOrNull() ?: return@withContext ScannedFolderListing()
        val treeUri = runCatchingNonCancellation { root.uri.toUri() }.getOrNull()
            ?: return@withContext ScannedFolderListing()
        val rootDocId = runCatchingNonCancellation { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return@withContext ScannedFolderListing()

        val listing = ScannedListingBuilder()
        val seenDocIds = hashSetOf(rootDocId)
        val pendingDirs = ArrayDeque<PendingSafDir>()
        pendingDirs.addLast(PendingSafDir(rootDocId, "", depth = 0))

        while (pendingDirs.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (dirDocId, relDir, depth) = pendingDirs.removeFirst()
            val children = queryDirectoryChildren(context, treeUri, dirDocId)
            if (ignoreNomedia && children.any { !it.isDirectory && it.name.equals(".nomedia", ignoreCase = true) }) {
                continue
            }
            for (child in children) {
                if (child.name.startsWith(".")) continue
                val childRel = if (relDir.isEmpty()) child.name else "$relDir/${child.name}"
                if (child.isDirectory) {
                    if (depth < MAX_SCAN_DIRECTORY_DEPTH && seenDocIds.add(child.documentId)) {
                        pendingDirs.addLast(PendingSafDir(child.documentId, childRel, depth + 1))
                    }
                    continue
                }
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId).toString()
                val ext = child.name.substringAfterLast('.', "").lowercase()
                val entry = ScannedFileEntry(
                    rootId = root.id,
                    relativePath = normalizeRelativePath(childRel),
                    fileName = child.name,
                    parentRelativeDir = normalizeRelativePath(relDir),
                    playUri = docUri,
                    sizeBytes = child.sizeBytes,
                    mtimeMs = child.lastModifiedMs,
                    mimeType = child.mimeType?.takeIf { it.startsWith("audio/") }
                        ?: AudioMetadataParser.mimeTypeForExtension(ext),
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
        openSafRandomAccess(entry.playUri, entry.sizeBytes)

    override suspend fun openRandomAccessByPath(
        rootId: String,
        relativePath: String,
        storedPlayUri: String,
    ): RandomAccessSource? = openSafRandomAccess(storedPlayUri, -1L)

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        storedUri: String,
        maxBytes: Int,
    ): String? = withContext(Dispatchers.IO) {
        if (maxBytes <= 0) return@withContext null
        val context = OfflineAndroid.contextOrNull() ?: return@withContext null
        val uri = runCatchingNonCancellation { storedUri.toUri() }.getOrNull() ?: return@withContext null
        runCatchingNonCancellation {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val chunk = ByteArray(TEXT_READ_CHUNK_BYTES)
                val out = ByteArrayOutputStream(minOf(maxBytes, TEXT_READ_CHUNK_BYTES))
                var remaining = maxBytes
                while (remaining > 0) {
                    val toRead = minOf(chunk.size, remaining)
                    val n = input.read(chunk, 0, toRead)
                    if (n <= 0) break
                    out.write(chunk, 0, n)
                    remaining -= n
                }
                out.toByteArray().decodeToString()
            }
        }.getOrNull()
    }

    private suspend fun openSafRandomAccess(uriString: String, sizeHint: Long): RandomAccessSource? =
        withContext(Dispatchers.IO) {
            val context = OfflineAndroid.contextOrNull() ?: return@withContext null
            val uri = runCatchingNonCancellation { uriString.toUri() }.getOrNull() ?: return@withContext null
            val pfd = runCatchingNonCancellation {
                context.contentResolver.openFileDescriptor(uri, "r")
            }.getOrNull() ?: return@withContext null
            val statSize = pfd.statSize.takeIf { it > 0L } ?: sizeHint
            AndroidSafRandomAccessSource(pfd, statSize)
        }

    private data class PendingSafDir(
        val dirDocId: String,
        val relDir: String,
        val depth: Int,
    )

    private data class SafChild(
        val documentId: String,
        val name: String,
        val mimeType: String?,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
    )

    private fun queryDirectoryChildren(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
    ): List<SafChild> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val result = mutableListOf<SafChild>()
        runCatchingNonCancellation {
            context.contentResolver.query(childrenUri, CHILD_PROJECTION, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx) else null
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (docId.isNullOrBlank() || name.isNullOrBlank()) continue
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val modified = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                    result += SafChild(docId, name, mime, isDir, size, modified)
                }
            }
        }
        return result
    }

    private companion object {
        const val TEXT_READ_CHUNK_BYTES = 8 * 1024

        val CHILD_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
    }
}

private class AndroidSafRandomAccessSource(
    private val pfd: ParcelFileDescriptor,
    sizeHint: Long,
) : RandomAccessSource {
    private val stream = FileInputStream(pfd.fileDescriptor)
    private val channel = stream.channel
    override val size: Long = runCatchingNonCancellation { channel.size() }.getOrNull()?.takeIf { it > 0L } ?: sizeHint

    override suspend fun readAt(offset: Long, length: Int): ByteArray = withContext(Dispatchers.IO) {
        if (offset < 0L || length <= 0 || (size > 0L && offset >= size)) return@withContext ByteArray(0)
        val clamped = if (size > 0L) length.toLong().coerceAtMost(size - offset).toInt() else length
        val buffer = ByteBuffer.allocate(clamped)
        synchronized(channel) {
            var pos = offset
            while (buffer.hasRemaining()) {
                val n = channel.read(buffer, pos)
                if (n <= 0) break
                pos += n
            }
        }
        val readCount = buffer.position()
        val array = buffer.array()
        if (readCount == array.size) array else array.copyOf(readCount)
    }

    override fun close() {
        try {
            stream.close()
        } catch (_: Throwable) {
        }
        try {
            pfd.close()
        } catch (_: Throwable) {
        }
    }
}

actual fun createPlatformLocalMusicSource(storage: KmpStorage): LocalMusicSource =
    AndroidSafLocalMusicSource()

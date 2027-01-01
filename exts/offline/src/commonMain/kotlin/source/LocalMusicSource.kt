package dev.brahmkshatriya.echo.offline.source

import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.models.EchoFileEntry
import dev.brahmkshatriya.echo.models.EchoFileRoot
import dev.brahmkshatriya.echo.models.EchoFileScanChunk
import dev.brahmkshatriya.echo.models.EchoFileSliceResult
import dev.brahmkshatriya.echo.models.EchoFilesCapabilities
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.audio.RandomAccessSource
import dev.brahmkshatriya.echo.runCatchingNonCancellation

internal const val MAX_SCAN_DIRECTORY_DEPTH: Int = 32
private const val RANDOM_ACCESS_BLOCK_SIZE: Int = 32 * 1024
private const val MAX_CACHED_BLOCKS_PER_FILE: Int = 8
private const val DIRECT_TAIL_READ_MAX_BYTES: Int = 64 * 1024
private const val DEFAULT_HEAD_READ_BYTES: Int = 65_536
private const val DEFAULT_TAIL_READ_BYTES: Int = 16_384
private const val DEFAULT_TEXT_READ_BYTES: Int = 512 * 1024
private const val DEFAULT_SCAN_CHUNK_ENTRIES: Int = 200

private const val UNAVAILABLE_FILES_MESSAGE: String =
    "Local folder access is unavailable on this host or browser. Try Chrome, Edge, or the Echo desktop/mobile app."

internal val SUPPORTED_AUDIO_EXTENSIONS: Set<String> = setOf(
    "mp3", "flac", "ogg", "oga", "opus", "m4a", "m4b", "m4p", "mp4",
    "aac", "wav", "wave", "aif", "aiff", "aifc", "wma", "wv", "ape",
    "mka", "webm", "alac", "dsf", "dff", "spx", "mpc", "tta",
)

private val COVER_FILE_NAMES: Set<String> = setOf(
    "cover", "folder", "front", "albumart", "album", "artwork", "thumb",
    "albumartsmall", "cover_front", "front_cover",
)

private val LYRIC_EXTENSIONS: Set<String> = setOf("lrc")
internal val SUPPORTED_PLAYLIST_EXTENSIONS: Set<String> = setOf("m3u", "m3u8")
private val COVER_IMAGE_EXTENSIONS: Set<String> = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

data class ScannedFileEntry(
    val rootId: String,
    val relativePath: String,
    val fileName: String,
    val parentRelativeDir: String,
    val playUri: String,
    val sizeBytes: Long,
    val mtimeMs: Long,
    val mimeType: String? = null,
)

/**
 * Platform-abstracted local music source backed by Echo's permission-gated [EchoFiles] service.
 */
class LocalMusicSource(
    private val files: EchoFiles,
) {
    private var capsLoaded = false
    var capabilities: EchoFilesCapabilities = EchoFilesCapabilities()
        private set

    val isFilesAvailable: Boolean
        get() = capabilities.available

    val supportsFolderPicker: Boolean
        get() = capabilities.supportsFolderPicker

    val unavailableMessage: String?
        get() = if (capsLoaded &&
            !capabilities.available &&
            !capabilities.supportsFolderPicker &&
            !capabilities.supportsDirectPaths
        ) {
            UNAVAILABLE_FILES_MESSAGE
        } else {
            null
        }

    suspend fun ensureCapabilitiesLoaded() {
        if (capsLoaded && (capabilities.supportsFolderPicker || capabilities.available)) return
        val loaded = runCatchingNonCancellation { files.capabilities() }.getOrNull() ?: return
        capabilities = loaded
        capsLoaded = true
    }

    suspend fun pickFolder(
        title: String? = null,
        initialPath: String? = null,
    ): MusicRoot? = runCatchingNonCancellation {
        files.pickFolder(title = title, initialPath = initialPath)?.toMusicRoot()
    }.getOrNull()

    suspend fun suggestedMusicFolders(): List<MusicRoot> = runCatchingNonCancellation {
        files.suggestedMusicFolders().map { it.toMusicRoot() }
    }.getOrDefault(emptyList())

    suspend fun addRootPath(path: String): MusicRoot? = runCatchingNonCancellation {
        files.addFolderPath(path)?.toMusicRoot()
    }.getOrNull()

    suspend fun hasReadAccess(root: MusicRoot): Boolean = runCatchingNonCancellation {
        files.hasReadAccess(root.toEchoFileRoot())
    }.getOrDefault(false)

    suspend fun releaseRoot(root: MusicRoot) {
        runCatchingNonCancellation {
            files.releaseRoot(root.toEchoFileRoot())
        }
    }

    suspend fun startScan(
        root: MusicRoot,
        ignoreNomedia: Boolean,
        includePlaylists: Boolean = true,
    ): String = files.startScan(
        root = root.toEchoFileRoot(),
        audioExtensions = SUPPORTED_AUDIO_EXTENSIONS,
        coverFileNames = COVER_FILE_NAMES,
        lyricExtensions = if (includePlaylists) LYRIC_EXTENSIONS + SUPPORTED_PLAYLIST_EXTENSIONS else LYRIC_EXTENSIONS,
        ignoreNomedia = ignoreNomedia,
    )

    suspend fun pollScanChunk(
        sessionId: String,
        maxEntries: Int = DEFAULT_SCAN_CHUNK_ENTRIES,
    ): EchoFileScanChunk = files.pollScanChunk(
        sessionId = sessionId,
        maxEntries = maxEntries,
    )

    suspend fun finishScan(sessionId: String) {
        if (sessionId.isEmpty()) return
        runCatchingNonCancellation { files.finishScan(sessionId) }
    }

    suspend fun readHeaderAndTail(
        rootId: String,
        relativePath: String,
        playUri: String,
        headBytes: Int = DEFAULT_HEAD_READ_BYTES,
        tailBytes: Int = DEFAULT_TAIL_READ_BYTES,
        parseOggGranule: Boolean = false,
    ): EchoFileSliceResult = files.readHeaderAndTail(
        rootId = rootId,
        relativePath = relativePath,
        playUri = playUri,
        headBytes = headBytes,
        tailBytes = tailBytes,
        parseOggGranule = parseOggGranule,
    )

    suspend fun readRange(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
    ): ByteArray = files.readRange(
        rootId = rootId,
        relativePath = relativePath,
        playUri = playUri,
        offset = offset,
        length = length,
    )

    suspend fun openRandomAccess(
        entry: ScannedFileEntry,
        parseOggGranule: Boolean = isOggFileName(entry.fileName),
    ): RandomAccessSource {
        val slice = readHeaderAndTail(
            rootId = entry.rootId,
            relativePath = entry.relativePath,
            playUri = entry.playUri,
            parseOggGranule = parseOggGranule,
        )
        return FilesRandomAccessSource(
            source = this,
            rootId = entry.rootId,
            relativePath = entry.relativePath,
            playUri = entry.playUri,
            slice = slice,
            fallbackSize = entry.sizeBytes,
        )
    }

    suspend fun openRandomAccessByPath(
        rootId: String,
        relativePath: String,
        storedPlayUri: String,
        parseOggGranule: Boolean = isOggFileName(relativePath),
    ): RandomAccessSource? {
        val slice = runCatchingNonCancellation {
            readHeaderAndTail(
                rootId = rootId,
                relativePath = relativePath,
                playUri = storedPlayUri,
                parseOggGranule = parseOggGranule,
            )
        }.getOrNull() ?: return null
        if (slice.fileSize <= 0L && slice.head.isEmpty()) return null
        return FilesRandomAccessSource(
            source = this,
            rootId = rootId,
            relativePath = relativePath,
            playUri = storedPlayUri,
            slice = slice,
            fallbackSize = slice.fileSize,
        )
    }

    suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        storedUri: String,
        maxBytes: Int = DEFAULT_TEXT_READ_BYTES,
    ): String? = runCatchingNonCancellation {
        files.readTextFile(
            rootId = rootId,
            relativePath = relativePath,
            playUri = storedUri,
            maxBytes = maxBytes,
        )
    }.getOrNull()

    suspend fun resolveFolderCoverSource(
        rootId: String,
        folderCoverUri: String,
    ): ImageSource? = runCatchingNonCancellation {
        files.resolveFolderCoverSource(rootId = rootId, playUri = folderCoverUri)
    }.getOrNull()

    suspend fun setWatchedRoots(roots: List<MusicRoot>) {
        if (!capabilities.supportsWatching) return
        runCatchingNonCancellation {
            files.setWatchedRoots(roots.map { it.toEchoFileRoot() })
        }
    }

    suspend fun pollWatchChanges(): Boolean =
        capabilities.supportsWatching &&
            runCatchingNonCancellation { files.pollWatchChanges() }.getOrDefault(false)
}

private class FilesRandomAccessSource(
    private val source: LocalMusicSource,
    private val rootId: String,
    private val relativePath: String,
    private val playUri: String,
    slice: EchoFileSliceResult,
    fallbackSize: Long,
) : RandomAccessSource {
    override val size: Long = slice.fileSize.takeIf { it > 0L } ?: fallbackSize
    override val precomputedOggTailGranule: Long? = slice.oggTailGranule

    private val headBytes: ByteArray =
        slice.oggHeaderBytes?.takeIf { it.size > slice.head.size } ?: slice.head
    private val tailBytes: ByteArray = slice.tail
    private val tailOffset: Long = slice.tailOffset
    private val blockCache = LinkedHashMap<Long, ByteArray>()

    override suspend fun readAt(offset: Long, length: Int): ByteArray {
        if (offset < 0L || length <= 0 || (size >= 0L && offset >= size)) return ByteArray(0)
        val clamped = if (size >= 0L) length.toLong().coerceAtMost(size - offset).toInt() else length
        if (clamped <= 0) return ByteArray(0)

        val end = offset + clamped.toLong()
        if (end <= headBytes.size.toLong()) {
            val start = offset.toInt()
            return headBytes.copyOfRange(start, start + clamped)
        }
        if (tailBytes.isNotEmpty() && offset >= tailOffset && end <= tailOffset + tailBytes.size.toLong()) {
            val start = (offset - tailOffset).toInt()
            return tailBytes.copyOfRange(start, start + clamped)
        }

        val isSmallTailRead = offset >= RANDOM_ACCESS_BLOCK_SIZE.toLong() &&
            size > 0L &&
            end >= size &&
            clamped <= DIRECT_TAIL_READ_MAX_BYTES
        if (clamped > RANDOM_ACCESS_BLOCK_SIZE || isSmallTailRead) {
            return fetchRange(offset, clamped)
        }

        val startBlock = offset / RANDOM_ACCESS_BLOCK_SIZE
        val endBlock = (offset + clamped - 1L) / RANDOM_ACCESS_BLOCK_SIZE
        if (startBlock == endBlock) {
            val block = readBlock(startBlock)
            val localOffset = (offset - startBlock * RANDOM_ACCESS_BLOCK_SIZE).toInt()
            if (localOffset >= block.size) return ByteArray(0)
            val avail = (block.size - localOffset).coerceAtMost(clamped)
            return block.copyOfRange(localOffset, localOffset + avail)
        }
        return readAcrossBlocks(offset, clamped)
    }

    private suspend fun readAcrossBlocks(offset: Long, clamped: Int): ByteArray {
        val out = ByteArray(clamped)
        var written = 0
        var cursor = offset
        while (written < clamped) {
            val blkIdx = cursor / RANDOM_ACCESS_BLOCK_SIZE
            val block = readBlock(blkIdx)
            val localOffset = (cursor - blkIdx * RANDOM_ACCESS_BLOCK_SIZE).toInt()
            if (localOffset >= block.size) break
            val take = (block.size - localOffset).coerceAtMost(clamped - written)
            block.copyInto(out, written, localOffset, localOffset + take)
            written += take
            cursor += take
        }
        return if (written == clamped) out else out.copyOf(written)
    }

    private suspend fun readBlock(blockIndex: Long): ByteArray {
        blockCache[blockIndex]?.let { return it }
        val blockOffset = blockIndex * RANDOM_ACCESS_BLOCK_SIZE
        val fetched = fetchRange(blockOffset, RANDOM_ACCESS_BLOCK_SIZE)
        blockCache[blockIndex] = fetched
        while (blockCache.size > MAX_CACHED_BLOCKS_PER_FILE) {
            val oldest = blockCache.keys.firstOrNull() ?: break
            blockCache.remove(oldest)
        }
        return fetched
    }

    private suspend fun fetchRange(offset: Long, length: Int): ByteArray = source.readRange(
        rootId = rootId,
        relativePath = relativePath,
        playUri = playUri,
        offset = offset,
        length = length,
    )

    override fun close() {
        blockCache.clear()
    }
}

internal fun MusicRoot.toEchoFileRoot(): EchoFileRoot = EchoFileRoot(
    id = id,
    label = label,
    uri = uri,
    persistentToken = persistentToken,
)

internal fun EchoFileRoot.toMusicRoot(): MusicRoot = MusicRoot(
    id = id,
    label = label,
    uri = uri,
    persistentToken = persistentToken,
)

internal fun EchoFileEntry.toScannedFileEntry(): ScannedFileEntry {
    val cleanRel = normalizeRelativePath(relativePath)
    val parentDir = cleanRel.substringBeforeLast('/', missingDelimiterValue = "")
    return ScannedFileEntry(
        rootId = rootId,
        relativePath = cleanRel,
        fileName = name,
        parentRelativeDir = parentDir,
        playUri = playUri,
        sizeBytes = sizeBytes,
        mtimeMs = lastModifiedMs,
        mimeType = mimeType,
    )
}

internal fun scoreCoverFile(fileName: String): Int {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    if (ext !in COVER_IMAGE_EXTENSIONS) return 0
    val base = fileName.substringBeforeLast('.').lowercase()
    var score = when (ext) {
        "jpg" -> 3
        "png", "webp", "jpeg" -> 2
        else -> 1
    }
    score += when {
        base == "cover" || base == "folder" || base == "front" || base == "albumart" -> 24
        base.startsWith("cover") || base.startsWith("folder") || base.startsWith("albumart") -> 16
        base.contains("cover") || base.contains("front") || base.contains("albumart") -> 8
        else -> 0
    }
    return score
}

private fun isOggFileName(fileNameOrPath: String): Boolean {
    val ext = fileNameOrPath.substringAfterLast('.', "").lowercase()
    return ext == "ogg" || ext == "oga" || ext == "opus"
}

internal fun isPlaylistFileName(fileName: String): Boolean {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return ext in SUPPORTED_PLAYLIST_EXTENSIONS
}

internal fun normalizeRelativePath(raw: String): String =
    raw.replace('\\', '/').trim('/')

internal fun pathWithoutExtension(relativePath: String): String {
    val norm = normalizeRelativePath(relativePath)
    val dot = norm.lastIndexOf('.')
    val slash = norm.lastIndexOf('/')
    return if (dot > slash) norm.substring(0, dot) else norm
}

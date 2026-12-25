package dev.brahmkshatriya.echo.offline.source

import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.audio.AudioMetadataParser
import dev.brahmkshatriya.echo.offline.audio.RandomAccessSource
import dev.brahmkshatriya.kmpstorage.KmpStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

internal const val MAX_SCAN_DIRECTORY_DEPTH: Int = 32

data class ScannedFileEntry(
    val rootId: String,
    val relativePath: String,
    val fileName: String,
    val parentRelativeDir: String,
    val playUri: String,
    val sizeBytes: Long,
    val mtimeMs: Long,
    val mimeType: String?,
)

data class ScannedFolderListing(
    val audioFiles: List<ScannedFileEntry> = emptyList(),
    /** Keyed by `relativePathWithoutExtension.lowercase()`. */
    val sidecarLyrics: Map<String, ScannedFileEntry> = emptyMap(),
    /** Keyed by `parentRelativeDir.lowercase()`. */
    val folderCovers: Map<String, ScannedFileEntry> = emptyMap(),
)

/**
 * Platform-abstracted folder picker and local filesystem / SAF / Web FSAA source.
 */
interface LocalMusicSource {
    val supportsFolderPicker: Boolean
    val isWebFileSystemAccess: Boolean
        get() = false
    val unsupportedBrowserMessage: String?
        get() = null

    /** Optional suggested default root(s) such as `~/Music` on Desktop or app `Documents` on iOS. */
    suspend fun suggestedDefaultRoots(): List<MusicRoot> = emptyList()

    /** Opens the native OS folder picker (SAF tree on Android, OS dialog on Desktop/iOS, FSAA on Web). */
    suspend fun pickFolder(): MusicRoot?

    /** Returns `true` if this root can currently be read without prompting the user. */
    suspend fun hasReadAccess(root: MusicRoot): Boolean = true

    /** Requests permission interactively (e.g. Web FSAA `requestPermission` on user click). */
    suspend fun requestReadAccess(root: MusicRoot): Boolean = true

    /** Releases any persisted OS permission/bookmark/handle when the user removes a root folder. */
    suspend fun releaseRoot(root: MusicRoot) {}

    /** Recursively enumerates supported audio files, sidecar `.lrc` files, and folder cover images. */
    suspend fun scanRoot(
        root: MusicRoot,
        ignoreNomedia: Boolean,
        onDiscovered: (Int) -> Unit = {},
    ): ScannedFolderListing

    /** Opens a seekable header/tail reader for [entry] during metadata parsing. */
    suspend fun openRandomAccess(entry: ScannedFileEntry): RandomAccessSource?

    /** Opens a seekable reader from persisted track coordinates (used for lazy embedded lyrics/art). */
    suspend fun openRandomAccessByPath(
        rootId: String,
        relativePath: String,
        storedPlayUri: String,
    ): RandomAccessSource?

    /** Reads a sidecar text file (e.g. `.lrc`) bounded to [maxBytes]. */
    suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        storedUri: String,
        maxBytes: Int = 512 * 1024,
    ): String?

    /** Resolves a playback URI right before playback (e.g. creates a fresh `blob:` URL on Web). */
    suspend fun resolvePlaybackUri(
        rootId: String,
        relativePath: String,
        storedPlayUri: String,
    ): String = storedPlayUri

    /** Resolves a folder cover URI for display (returns `file://` / `content://` or a Web `blob:` URL). */
    suspend fun resolveFolderCoverSource(
        rootId: String,
        folderCoverUri: String,
    ): ImageSource? = ImageSource.Uri(folderCoverUri)

    /**
     * Observes real-time filesystem / SAF / FSAA changes recursively across accessible [roots].
     * Emits the affected root ID (or `null` if any root may have changed). Cancelling collection
     * immediately tears down all OS watches, handles, cursors, and observers.
     */
    fun observeRoots(roots: List<MusicRoot>): Flow<String?> = emptyFlow()
}

/** Creates the default platform [LocalMusicSource] backed by SAF / filesystem / iOS / Web FSAA. */
expect fun createPlatformLocalMusicSource(storage: KmpStorage): LocalMusicSource

internal class ScannedListingBuilder {
    private val audioFiles = mutableListOf<ScannedFileEntry>()
    private val sidecarLyrics = linkedMapOf<String, ScannedFileEntry>()
    private val folderCovers = linkedMapOf<String, Pair<Int, ScannedFileEntry>>()

    val audioCount: Int
        get() = audioFiles.size

    fun add(entry: ScannedFileEntry): Boolean {
        val ext = entry.fileName.substringAfterLast('.', "").lowercase()
        return when {
            AudioMetadataParser.isSupportedAudioFile(entry.fileName) -> {
                audioFiles += entry
                true
            }
            ext == "lrc" -> {
                sidecarLyrics[pathWithoutExtension(entry.relativePath).lowercase()] = entry
                false
            }
            else -> {
                recordFolderCover(entry)
                false
            }
        }
    }

    private fun recordFolderCover(entry: ScannedFileEntry) {
        val score = CoverFileScorer.scoreCoverFile(entry.fileName)
        if (score <= 0) return
        val dirKey = entry.parentRelativeDir.lowercase()
        val existing = folderCovers[dirKey]
        if (existing == null || score > existing.first) {
            folderCovers[dirKey] = score to entry
        }
    }

    fun build(): ScannedFolderListing = ScannedFolderListing(
        audioFiles = audioFiles,
        sidecarLyrics = sidecarLyrics,
        folderCovers = folderCovers.mapValues { it.value.second },
    )
}

internal object CoverFileScorer {
    internal val imageExtensions: Set<String> = setOf("jpg", "jpeg", "png", "webp", "bmp")

    fun scoreCoverFile(fileName: String): Int {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext !in imageExtensions) return 0
        val base = fileName.substringBeforeLast('.').lowercase()
        var score = when (ext) {
            "jpg" -> 3
            "png" -> 2
            "webp", "jpeg" -> 2
            else -> 1
        }
        score += when {
            base == "cover" || base == "folder" || base == "front" || base == "albumart" -> 24
            base.startsWith("cover") || base.startsWith("folder") || base.startsWith("albumart") -> 16
            base.contains("cover") || base.contains("front") || base.contains("albumart") -> 8
            else -> 0
        }
        return if (score >= 3) score else 0
    }
}

internal fun normalizeRelativePath(raw: String): String =
    raw.replace('\\', '/').trim('/')

internal fun pathWithoutExtension(relativePath: String): String {
    val norm = normalizeRelativePath(relativePath)
    val dot = norm.lastIndexOf('.')
    val slash = norm.lastIndexOf('/')
    return if (dot > slash) norm.substring(0, dot) else norm
}

/**
 * Normalizes a native root path while preserving Unix `"/"` and Windows drive roots `"D:/"`.
 */
internal fun normalizeFilesystemRootPath(rawPath: String): String {
    val slashPath = rawPath.replace('\\', '/')
    if (slashPath.isEmpty()) return ""
    if (slashPath.all { it == '/' }) return "/"
    val trimmed = slashPath.trimEnd('/')
    if (trimmed.length == 2 &&
        (trimmed[0] in 'A'..'Z' || trimmed[0] in 'a'..'z') &&
        trimmed[1] == ':'
    ) {
        return "$trimmed/"
    }
    return trimmed
}

internal fun joinChildPath(parent: String, childName: String): String =
    if (parent.endsWith('/')) "$parent$childName" else "$parent/$childName"

private const val FILE_URI_HEX = "0123456789ABCDEF"

internal fun pathToFileUri(rawPath: String): String {
    val slashPath = rawPath.replace('\\', '/')
    val isUnc = slashPath.startsWith("//")
    val isWindowsDrive = slashPath.length >= 2 &&
        (slashPath[0] in 'A'..'Z' || slashPath[0] in 'a'..'z') &&
        slashPath[1] == ':'
    val uriPath = when {
        isUnc -> slashPath.removePrefix("//")
        isWindowsDrive -> "/$slashPath"
        slashPath.startsWith('/') -> slashPath
        else -> "/$slashPath"
    }
    val bytes = uriPath.encodeToByteArray()
    val sb = StringBuilder("file://".length + bytes.size + 16)
    sb.append("file://")
    for (i in bytes.indices) {
        val b = bytes[i].toInt() and 0xFF
        val isDriveColon = isWindowsDrive && i == 2 && b == ':'.code
        if (isSafeFileUriByte(b) || isDriveColon) {
            sb.append(b.toChar())
        } else {
            sb.append('%')
            sb.append(FILE_URI_HEX[(b ushr 4) and 0x0F])
            sb.append(FILE_URI_HEX[b and 0x0F])
        }
    }
    return sb.toString()
}

internal fun fileUriToPath(uri: String): String {
    if (!uri.startsWith("file://", ignoreCase = true)) return uri
    val raw = uri.substring("file://".length)
    val decoded = percentDecode(raw)
    return if (
        decoded.length >= 3 &&
        decoded[0] == '/' &&
        (decoded[1] in 'A'..'Z' || decoded[1] in 'a'..'z') &&
        decoded[2] == ':'
    ) {
        decoded.substring(1)
    } else {
        decoded
    }
}

private fun isSafeFileUriByte(byte: Int): Boolean =
    (byte in 'A'.code..'Z'.code) ||
        (byte in 'a'.code..'z'.code) ||
        (byte in '0'.code..'9'.code) ||
        byte == '-'.code ||
        byte == '.'.code ||
        byte == '_'.code ||
        byte == '~'.code ||
        byte == '/'.code

private fun percentDecode(input: String): String {
    if ('%' !in input) return input
    val out = ArrayList<Byte>(input.length)
    var i = 0
    while (i < input.length) {
        if (input[i] == '%' && i + 2 < input.length) {
            val hi = hexVal(input[i + 1])
            val lo = hexVal(input[i + 2])
            if (hi >= 0 && lo >= 0) {
                out += ((hi shl 4) or lo).toByte()
                i += 3
                continue
            }
        }
        val runStart = i
        i++
        while (i < input.length && input[i] != '%') {
            i++
        }
        val utf8 = input.encodeToByteArray(startIndex = runStart, endIndex = i)
        for (b in utf8) {
            out += b
        }
    }
    return ByteArray(out.size) { out[it] }.decodeToString()
}

private fun hexVal(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

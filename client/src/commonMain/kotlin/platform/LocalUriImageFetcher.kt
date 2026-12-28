package dev.brahmkshatriya.echo.app.platform

import com.skydoves.landscapist.core.ImageRequest
import com.skydoves.landscapist.core.model.DataSource
import com.skydoves.landscapist.core.network.FetchResult
import com.skydoves.landscapist.core.network.ImageFetcher
import dev.brahmkshatriya.echo.host.percentDecodeUtf8
import dev.brahmkshatriya.echo.models.ImageSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileNotFoundException
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

internal const val DEFAULT_MAX_TRACKER_IMAGE_BYTES: Int = 2 * 1024 * 1024
internal const val DEFAULT_MAX_LOCAL_IMAGE_FETCH_BYTES: Int = 32 * 1024 * 1024
private const val LOCAL_IMAGE_READ_CHUNK_BYTES: Long = 16L * 1024L

/**
 * Reads a local image URI (`file://`, Android `content://`, or Web `blob:`/`data:`) into
 * in-memory [ImageSource.Bytes] so sandboxed Wasm tracker extensions can upload local covers.
 */
internal expect suspend fun readLocalImageSourceBytes(
    uri: String,
    maxBytes: Int = DEFAULT_MAX_TRACKER_IMAGE_BYTES,
): ImageSource.Bytes?

internal fun detectLocalImageMimeType(bytes: ByteArray, pathOrUri: String): String {
    if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
        return "image/jpeg"
    }
    if (bytes.size >= 4 &&
        bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte()
    ) {
        return "image/png"
    }
    if (bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() &&
        bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() &&
        bytes[11] == 'P'.code.toByte()
    ) {
        return "image/webp"
    }
    if (bytes.size >= 3 &&
        bytes[0] == 'G'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte()
    ) {
        return "image/gif"
    }
    return guessLocalImageMimeType(pathOrUri) ?: "image/png"
}

/**
 * Converts a `file://` URI string into an OS-native filesystem path, decoding UTF-8 percent
 * escapes and normalizing Windows drive-letter prefixes (`/C:/...` -> `C:/...`).
 */
internal fun fileUriToLocalPath(uri: String): String? {
    if (!uri.startsWith("file://", ignoreCase = true)) return null
    var raw = uri.substring("file://".length)
    if (raw.startsWith("localhost/", ignoreCase = true)) {
        raw = raw.substring("localhost".length)
    }
    val decoded = percentDecodeUtf8(raw)
    if (decoded.isEmpty()) return null
    return if (decoded.length >= 3 && decoded[0] == '/' && decoded[2] == ':') {
        decoded.substring(1)
    } else {
        decoded
    }
}

internal fun guessLocalImageMimeType(pathOrUri: String): String? {
    val clean = pathOrUri.substringBefore('?').substringBefore('#').lowercase()
    return when {
        clean.endsWith(".jpg") || clean.endsWith(".jpeg") -> "image/jpeg"
        clean.endsWith(".png") -> "image/png"
        clean.endsWith(".webp") -> "image/webp"
        clean.endsWith(".gif") -> "image/gif"
        clean.endsWith(".bmp") -> "image/bmp"
        clean.endsWith(".heic") || clean.endsWith(".heif") -> "image/heif"
        clean.endsWith(".svg") -> "image/svg+xml"
        else -> null
    }
}

/**
 * Reads a file from [fileSystem] up to [maxBytes], rejecting oversized files before buffering
 * the entire stream into memory. Returns `null` if the file exceeds [maxBytes].
 */
internal fun readBoundedOkioFileBytes(
    fileSystem: FileSystem,
    path: Path,
    maxBytes: Int,
): ByteArray? {
    if (maxBytes <= 0) return null
    val meta = fileSystem.metadataOrNull(path) ?: return null
    if (!meta.isRegularFile) return null
    val reportedSize = meta.size
    if (reportedSize != null && reportedSize > maxBytes.toLong()) return null
    val buffer = Buffer()
    val limit = maxBytes.toLong()
    var total = 0L
    fileSystem.source(path).buffer().use { source ->
        while (true) {
            val remaining = (limit - total) + 1L
            val toRead = minOf(LOCAL_IMAGE_READ_CHUNK_BYTES, remaining)
            val read = source.read(buffer, toRead)
            if (read < 0L) break
            total += read
            if (total > limit) return null
        }
    }
    return buffer.readByteArray()
}

/** Shared Okio-backed local `file://` URI image fetcher used on native desktop and iOS. */
internal class OkioFileUriImageFetcher(
    private val fileSystem: FileSystem,
    private val ioDispatcher: CoroutineDispatcher,
    private val maxBytes: Int = DEFAULT_MAX_LOCAL_IMAGE_FETCH_BYTES,
) : ImageFetcher {

    override fun canHandle(model: Any?): Boolean {
        val raw = model as? String ?: return false
        return raw.startsWith("file://", ignoreCase = true)
    }

    override suspend fun fetch(request: ImageRequest): FetchResult = withContext(ioDispatcher) {
        val raw = request.model as? String
            ?: return@withContext FetchResult.Error(IllegalArgumentException("Model is not a String URI"))
        val localPath = fileUriToLocalPath(raw)
            ?: return@withContext FetchResult.Error(IllegalArgumentException("Invalid file URI: $raw"))
        try {
            val okioPath = localPath.toPath()
            if (!fileSystem.exists(okioPath)) {
                return@withContext FetchResult.Error(FileNotFoundException("File not found: $localPath"))
            }
            val bytes = readBoundedOkioFileBytes(fileSystem, okioPath, maxBytes)
                ?: return@withContext FetchResult.Error(
                    IllegalStateException("Local image exceeds $maxBytes byte limit: $localPath"),
                )
            if (bytes.isEmpty()) {
                return@withContext FetchResult.Error(IllegalStateException("File is empty: $localPath"))
            }
            FetchResult.Success(
                data = bytes,
                mimeType = guessLocalImageMimeType(localPath),
                dataSource = DataSource.LOCAL,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FetchResult.Error(error)
        }
    }
}

internal suspend fun readBoundedOkioImageSourceBytes(
    fileSystem: FileSystem,
    ioDispatcher: CoroutineDispatcher,
    uri: String,
    maxBytes: Int,
): ImageSource.Bytes? = withContext(ioDispatcher) {
    val localPath = fileUriToLocalPath(uri) ?: return@withContext null
    try {
        val bytes = readBoundedOkioFileBytes(fileSystem, localPath.toPath(), maxBytes)
            ?: return@withContext null
        if (bytes.isEmpty()) return@withContext null
        ImageSource.Bytes(data = bytes, mimeType = detectLocalImageMimeType(bytes, localPath))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

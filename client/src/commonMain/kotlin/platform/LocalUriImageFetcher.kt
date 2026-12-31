package dev.brahmkshatriya.echo.app.platform

import com.skydoves.landscapist.core.ImageRequest
import com.skydoves.landscapist.core.model.DataSource
import com.skydoves.landscapist.core.network.FetchResult
import com.skydoves.landscapist.core.network.ImageFetcher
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

internal const val DEFAULT_MAX_LOCAL_IMAGE_FETCH_BYTES: Int = 32 * 1024 * 1024
private const val LOCAL_IMAGE_READ_CHUNK_BYTES: Long = 16L * 1024L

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

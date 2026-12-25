package dev.brahmkshatriya.echo.app.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import androidx.core.net.toUri
import com.skydoves.landscapist.core.ImageRequest
import com.skydoves.landscapist.core.Landscapist
import com.skydoves.landscapist.core.LandscapistConfig
import com.skydoves.landscapist.core.cache.DiskLruCache
import com.skydoves.landscapist.core.fetcher.AndroidContextProvider
import com.skydoves.landscapist.core.fetcher.AndroidFetchers
import com.skydoves.landscapist.core.fetcher.UriFetcher
import com.skydoves.landscapist.core.model.DataSource
import com.skydoves.landscapist.core.network.CompositeFetcher
import com.skydoves.landscapist.core.network.FetchResult
import com.skydoves.landscapist.core.network.ImageFetcher
import dev.brahmkshatriya.echo.app.extensions.EchoAndroidExtensions
import dev.brahmkshatriya.echo.models.ImageSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.InputStream

private const val MAX_ANDROID_IMAGE_MEMORY_CACHE_BYTES: Long = 256L * 1024L * 1024L
private const val TRACKER_IMAGE_RESIZE_THRESHOLD_BYTES: Int = 256 * 1024
private const val TRACKER_IMAGE_MAX_EDGE_PX: Int = 512

internal fun createAndroidImageLoader(applicationContext: Context): Landscapist {
    AndroidContextProvider.initialize(applicationContext)
    val baseConfig = LandscapistConfig()
    val heapRelativeMemory = (Runtime.getRuntime().maxMemory() / 4L)
        .coerceAtMost(MAX_ANDROID_IMAGE_MEMORY_CACHE_BYTES)
    val effectiveConfig = baseConfig.copy(memoryCacheSize = heapRelativeMemory)
    val diskCache = DiskLruCache.create(
        directory = File(applicationContext.cacheDir, "landscapist_cache").toOkioPath(),
        maxSize = effectiveConfig.diskCacheSize,
        fileSystem = FileSystem.SYSTEM,
    )
    val fetcher = CompositeFetcher(
        listOf(
            AndroidStringLocalUriFetcher(applicationContext),
            AndroidFetchers.createDefault(effectiveConfig.networkConfig),
        ),
    )
    return Landscapist.builder()
        .config(effectiveConfig)
        .diskCache(diskCache)
        .fetcher(fetcher)
        .build()
}

/**
 * Resolves `String` local URI models (`file://`, `content://`, `android.resource://`) so
 * [dev.brahmkshatriya.echo.models.ImageSource.Uri] works seamlessly across UI cards, player
 * artwork, palettes, and media notifications.
 */
private class AndroidStringLocalUriFetcher(
    private val context: Context,
    private val uriFetcher: UriFetcher = UriFetcher(),
) : ImageFetcher {

    override fun canHandle(model: Any?): Boolean {
        val raw = model as? String ?: return false
        return raw.startsWith("file://", ignoreCase = true) ||
            raw.startsWith("content://", ignoreCase = true) ||
            raw.startsWith("android.resource://", ignoreCase = true)
    }

    override suspend fun fetch(request: ImageRequest): FetchResult {
        val raw = request.model as? String
            ?: return FetchResult.Error(IllegalArgumentException("Model is not a String URI"))
        return when {
            raw.startsWith("file://", ignoreCase = true) -> fetchFileUri(raw)
            raw.startsWith("content://", ignoreCase = true) -> fetchContentUri(raw)
            raw.startsWith("android.resource://", ignoreCase = true) -> {
                val uriRequest = ImageRequest.builder().model(raw.toUri()).build()
                uriFetcher.fetch(uriRequest)
            }
            else -> FetchResult.Error(IllegalArgumentException("Unsupported local URI: $raw"))
        }
    }

    private suspend fun fetchFileUri(rawUri: String): FetchResult = withContext(Dispatchers.IO) {
        try {
            val localPath = fileUriToLocalPath(rawUri)
                ?: return@withContext FetchResult.Error(IllegalArgumentException("Invalid file URI: $rawUri"))
            val file = File(localPath)
            if (!file.isFile) {
                return@withContext FetchResult.Error(FileNotFoundException("File not found: $localPath"))
            }
            val bytes = readFileBounded(file, DEFAULT_MAX_LOCAL_IMAGE_FETCH_BYTES)
                ?: return@withContext FetchResult.Error(
                    IllegalStateException("File exceeds $DEFAULT_MAX_LOCAL_IMAGE_FETCH_BYTES byte limit: $localPath"),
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

    private suspend fun fetchContentUri(rawUri: String): FetchResult = withContext(Dispatchers.IO) {
        try {
            val uri = rawUri.toUri()
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext FetchResult.Error(IllegalStateException("Cannot open content URI: $rawUri"))
            val bytes = input.use { readStreamBounded(it, DEFAULT_MAX_LOCAL_IMAGE_FETCH_BYTES) }
                ?: return@withContext FetchResult.Error(
                    IllegalStateException("Content URI exceeds $DEFAULT_MAX_LOCAL_IMAGE_FETCH_BYTES byte limit: $rawUri"),
                )
            if (bytes.isEmpty()) {
                return@withContext FetchResult.Error(IllegalStateException("Content URI is empty: $rawUri"))
            }
            val mimeType = context.contentResolver.getType(uri) ?: guessLocalImageMimeType(rawUri)
            FetchResult.Success(
                data = bytes,
                mimeType = mimeType,
                dataSource = DataSource.LOCAL,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FetchResult.Error(error)
        }
    }
}

internal fun readStreamBounded(input: InputStream, maxBytes: Int): ByteArray? {
    if (maxBytes <= 0) return null
    val output = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
    val chunk = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val remaining = (maxBytes - total) + 1
        val read = input.read(chunk, 0, minOf(chunk.size, remaining))
        if (read < 0) break
        total += read
        if (total > maxBytes) return null
        output.write(chunk, 0, read)
    }
    return output.toByteArray()
}

internal fun readFileBounded(file: File, maxBytes: Int): ByteArray? {
    if (maxBytes <= 0 || !file.isFile) return null
    val length = file.length()
    if (length > maxBytes.toLong()) return null
    return FileInputStream(file).use { readStreamBounded(it, maxBytes) }
}

private class RawLocalImage(
    val bytes: ByteArray,
    val contentMime: String?,
)

internal actual suspend fun readLocalImageSourceBytes(
    uri: String,
    maxBytes: Int,
): ImageSource.Bytes? = withContext(Dispatchers.IO) {
    if (maxBytes <= 0) return@withContext null
    val raw = readRawAndroidUriBytes(uri, maxBytes)
    if (raw == null) {
        return@withContext compressAndroidCoverFromUri(uri, maxBytes)
    }
    val bytes = raw.bytes
    val contentMime = raw.contentMime
    if (bytes.isEmpty()) return@withContext null
    if (bytes.size > TRACKER_IMAGE_RESIZE_THRESHOLD_BYTES) {
        val shrunk = compressAndroidCoverForTracker(bytes, maxBytes)
        if (shrunk != null) return@withContext shrunk
    }
    if (bytes.size > maxBytes) return@withContext null
    val mime = contentMime?.takeIf { it.startsWith("image/", ignoreCase = true) }
        ?: detectLocalImageMimeType(bytes, uri)
    ImageSource.Bytes(data = bytes, mimeType = mime)
}

private fun readRawAndroidUriBytes(rawUri: String, maxBytes: Int): RawLocalImage? = try {
    when {
        rawUri.startsWith("file://", ignoreCase = true) -> {
            val localPath = fileUriToLocalPath(rawUri) ?: return null
            val bytes = readFileBounded(File(localPath), maxBytes) ?: return null
            RawLocalImage(bytes, guessLocalImageMimeType(localPath))
        }
        rawUri.startsWith("content://", ignoreCase = true) -> {
            val context = EchoAndroidExtensions.contextOrNull() ?: return null
            val parsed = rawUri.toUri()
            val bytes = context.contentResolver.openInputStream(parsed)?.use {
                readStreamBounded(it, maxBytes)
            } ?: return null
            RawLocalImage(bytes, context.contentResolver.getType(parsed))
        }
        else -> null
    }
} catch (_: Throwable) {
    null
}

private fun openAndroidLocalImageStream(rawUri: String): InputStream? = when {
    rawUri.startsWith("file://", ignoreCase = true) -> {
        val localPath = fileUriToLocalPath(rawUri) ?: return null
        val file = File(localPath)
        if (file.isFile) FileInputStream(file) else null
    }
    rawUri.startsWith("content://", ignoreCase = true) -> {
        EchoAndroidExtensions.contextOrNull()?.contentResolver?.openInputStream(rawUri.toUri())
    }
    else -> null
}

private fun compressAndroidCoverFromUri(rawUri: String, maxBytes: Int): ImageSource.Bytes? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openAndroidLocalImageStream(rawUri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (
        bounds.outWidth / (sampleSize * 2) >= TRACKER_IMAGE_MAX_EDGE_PX &&
        bounds.outHeight / (sampleSize * 2) >= TRACKER_IMAGE_MAX_EDGE_PX
    ) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = openAndroidLocalImageStream(rawUri)?.use {
        BitmapFactory.decodeStream(it, null, decodeOpts)
    } ?: return null
    compressDecodedBitmapForTracker(decoded, maxBytes)
} catch (_: Throwable) {
    null
}

private fun compressAndroidCoverForTracker(rawBytes: ByteArray, maxBytes: Int): ImageSource.Bytes? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (
        bounds.outWidth / (sampleSize * 2) >= TRACKER_IMAGE_MAX_EDGE_PX &&
        bounds.outHeight / (sampleSize * 2) >= TRACKER_IMAGE_MAX_EDGE_PX
    ) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null
    compressDecodedBitmapForTracker(decoded, maxBytes)
} catch (_: Throwable) {
    null
}

private fun compressDecodedBitmapForTracker(decoded: Bitmap, maxBytes: Int): ImageSource.Bytes? {
    val scaled = scaleBitmapToMaxEdge(decoded, TRACKER_IMAGE_MAX_EDGE_PX)
    if (scaled !== decoded) decoded.recycle()
    return try {
        val out = ByteArrayOutputStream()
        if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)) return null
        val jpegBytes = out.toByteArray()
        if (jpegBytes.isEmpty() || jpegBytes.size > maxBytes) return null
        ImageSource.Bytes(data = jpegBytes, mimeType = "image/jpeg")
    } finally {
        scaled.recycle()
    }
}

private fun scaleBitmapToMaxEdge(source: Bitmap, maxEdge: Int): Bitmap {
    val longest = maxOf(source.width, source.height)
    if (longest <= maxEdge || longest <= 0) return source
    val scale = maxEdge.toFloat() / longest.toFloat()
    val targetW = (source.width * scale).toInt().coerceAtLeast(1)
    val targetH = (source.height * scale).toInt().coerceAtLeast(1)
    return source.scale(targetW, targetH)
}

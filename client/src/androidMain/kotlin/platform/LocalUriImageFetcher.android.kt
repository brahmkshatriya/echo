package dev.brahmkshatriya.echo.app.platform

import android.content.Context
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
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath

private const val MAX_ANDROID_IMAGE_MEMORY_CACHE_BYTES: Long = 256L * 1024L * 1024L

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

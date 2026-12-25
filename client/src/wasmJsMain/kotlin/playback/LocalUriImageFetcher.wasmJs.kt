@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.app.playback

import com.skydoves.landscapist.core.ImageRequest
import com.skydoves.landscapist.core.model.DataSource
import com.skydoves.landscapist.core.network.FetchResult
import com.skydoves.landscapist.core.network.ImageFetcher
import dev.brahmkshatriya.echo.app.platform.awaitWasm
import dev.brahmkshatriya.echo.app.platform.jsFetchBoundedLocalUriAsBase64
import dev.brahmkshatriya.echo.models.ImageSource
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.js.ExperimentalWasmJsInterop
import kotlinx.coroutines.CancellationException

/** Fetches browser `blob:` and `data:` URI image models via the browser Fetch API. */
internal class WebLocalUriImageFetcher : ImageFetcher {

    override fun canHandle(model: Any?): Boolean {
        val raw = model as? String ?: return false
        return raw.startsWith("blob:", ignoreCase = true) ||
            raw.startsWith("data:", ignoreCase = true)
    }

    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun fetch(request: ImageRequest): FetchResult {
        val raw = request.model as? String
            ?: return FetchResult.Error(IllegalArgumentException("Model is not a String URI"))
        return try {
            val encoded = jsFetchBoundedLocalUriAsBase64(raw, DEFAULT_MAX_LOCAL_IMAGE_FETCH_BYTES)
                .awaitWasm("Blob fetch failed")
                ?.toString()
                ?: return FetchResult.Error(
                    IllegalStateException("Blob URI exceeds $DEFAULT_MAX_LOCAL_IMAGE_FETCH_BYTES byte limit"),
                )
            val sep = encoded.indexOf('|')
            if (sep < 0) {
                return FetchResult.Error(IllegalStateException("Malformed blob payload"))
            }
            val mimeType = encoded.substring(0, sep).takeIf { it.isNotBlank() }
                ?: guessLocalImageMimeType(raw)
            val bytes = Base64.decode(encoded.substring(sep + 1))
            if (bytes.isEmpty()) {
                return FetchResult.Error(IllegalStateException("Blob URI returned empty image"))
            }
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

@OptIn(ExperimentalEncodingApi::class)
internal actual suspend fun readLocalImageSourceBytes(
    uri: String,
    maxBytes: Int,
): ImageSource.Bytes? {
    if (maxBytes <= 0) return null
    val supported = uri.startsWith("blob:", ignoreCase = true) || uri.startsWith("data:", ignoreCase = true)
    if (!supported) return null
    return try {
        val encoded = jsFetchBoundedLocalUriAsBase64(uri, maxBytes)
            .awaitWasm("Blob fetch failed")
            ?.toString()
            ?: return null
        val sep = encoded.indexOf('|')
        if (sep < 0) return null
        val bytes = Base64.decode(encoded.substring(sep + 1))
        if (bytes.isEmpty() || bytes.size > maxBytes) return null
        val mime = encoded.substring(0, sep).takeIf { it.startsWith("image/", ignoreCase = true) }
            ?: detectLocalImageMimeType(bytes, uri)
        ImageSource.Bytes(data = bytes, mimeType = mime)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

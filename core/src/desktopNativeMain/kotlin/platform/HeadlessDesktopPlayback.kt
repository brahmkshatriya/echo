package dev.brahmkshatriya.echo.app.platform

import dev.brahmkshatriya.echo.app.playback.MediaNotificationAdapter
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.desktop
import dev.brahmkshatriya.kmedianotification.MediaArtwork
import dev.brahmkshatriya.kmedianotification.MediaPlatform
import dev.brahmkshatriya.kmedianotification.desktop
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

private const val HEADLESS_ARTWORK_MAX_BYTES: Int = 4 * 1024 * 1024

private val headlessArtworkClient by lazy {
    HttpClient {
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000L
            requestTimeoutMillis = 8_000L
        }
    }
}

/**
 * Creates a genuinely headless desktop [PlaybackComponent] for `echo-core` with zero
 * Landscapist, Okio DiskLruCache, ImageBitmap, or Skia references.
 */
fun createHeadlessDesktopPlaybackComponent(
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): PlaybackComponent = PlaybackComponent.createHeadless(
    dispatcher = dispatcher,
    createSystemMediaSession = { session ->
        MediaNotificationAdapter(
            player = session,
            platform = MediaPlatform.desktop {
                linuxBusName = "org.mpris.MediaPlayer2.echo"
                linuxDesktopEntry = "dev.brahmkshatriya.echo"
            },
            loadArtwork = ::loadHeadlessDesktopNotificationArtwork,
        )
    },
    playerCreationDispatcher = Dispatchers.IO.limitedParallelism(1),
    createAudioOutputs = { AudioOutputs.desktop(it) },
)

private suspend fun loadHeadlessDesktopNotificationArtwork(model: String): MediaArtwork =
    withContext(Dispatchers.IO) {
        val trimmed = model.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            val response = headlessArtworkClient.get(trimmed)
            check(response.status == HttpStatusCode.OK) { "HTTP ${response.status.value} loading artwork" }
            val bytes = response.bodyAsBytes()
            check(bytes.isNotEmpty() && bytes.size <= HEADLESS_ARTWORK_MAX_BYTES) {
                "Unsupported headless artwork payload size (${bytes.size})"
            }
            val mime = response.contentType()?.withoutParameters()?.toString()
                ?: detectImageMimeType(bytes)
            MediaArtwork(bytes, mime)
        } else {
            val path = decodeLocalFileUri(trimmed)
            val bytes = desktopReadBytes(path)
            check(bytes.isNotEmpty() && bytes.size <= HEADLESS_ARTWORK_MAX_BYTES) {
                "Unsupported local artwork size (${bytes.size})"
            }
            MediaArtwork(bytes, detectImageMimeType(bytes))
        }
    }

private fun detectImageMimeType(bytes: ByteArray): String = when {
    bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte() -> "image/png"
    bytes.size >= 12 &&
        bytes[0] == 0x52.toByte() &&
        bytes[1] == 0x49.toByte() &&
        bytes[2] == 0x46.toByte() &&
        bytes[3] == 0x46.toByte() &&
        bytes[8] == 0x57.toByte() &&
        bytes[9] == 0x45.toByte() &&
        bytes[10] == 0x42.toByte() &&
        bytes[11] == 0x50.toByte() -> "image/webp"
    else -> "image/jpeg"
}

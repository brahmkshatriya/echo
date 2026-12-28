package dev.brahmkshatriya.echo.app.platform

import com.skydoves.landscapist.core.Landscapist
import com.skydoves.landscapist.core.network.CompositeFetcher
import com.skydoves.landscapist.core.network.KtorImageFetcher
import dev.brahmkshatriya.echo.app.playback.MediaNotificationAdapter
import dev.brahmkshatriya.echo.app.playback.PlaybackImages
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.unsupported
import dev.brahmkshatriya.kmedianotification.MediaPlatform
import dev.brahmkshatriya.kmedianotification.browser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

fun createPlaybackComponent(
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
): PlaybackComponent {
    val imageLoader = Landscapist.builder()
        .fetcher(
            CompositeFetcher(
                listOf(
                    WebLocalUriImageFetcher(),
                    KtorImageFetcher.create(),
                ),
            ),
        )
        .build()
    val images = PlaybackImages(imageLoader)
    return PlaybackComponent(dispatcher, images, { session ->
        MediaNotificationAdapter(session, MediaPlatform.browser(), images)
    }, createAudioOutputs = { AudioOutputs.unsupported(it) })
}

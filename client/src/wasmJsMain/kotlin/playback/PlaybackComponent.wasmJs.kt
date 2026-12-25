package dev.brahmkshatriya.echo.app.playback

import dev.brahmkshatriya.kmedianotification.MediaPlatform
import dev.brahmkshatriya.kmedianotification.browser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import com.skydoves.landscapist.core.Landscapist
import com.skydoves.landscapist.core.network.CompositeFetcher
import com.skydoves.landscapist.core.network.KtorImageFetcher
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.unsupported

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

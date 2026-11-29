package dev.brahmkshatriya.echo.app.playback

import dev.brahmkshatriya.kmedianotification.MediaPlatform
import dev.brahmkshatriya.kmedianotification.browser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import com.skydoves.landscapist.core.Landscapist
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.unsupported
import dev.brahmkshatriya.kmplayer.KMPlayer

fun createPlaybackComponent(
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
): PlaybackComponent {
    val imageLoader = Landscapist.builder().build()
    val images = PlaybackImages(imageLoader)
    return PlaybackComponent(dispatcher, images, { session ->
        MediaNotificationAdapter(session, MediaPlatform.browser(), images)
    }, createAudioOutputs = { AudioOutputs.unsupported(it) })
}

actual fun bindAudioOutput(outputs: AudioOutputs, player: KMPlayer): AutoCloseable =
    AutoCloseable {}

internal actual val platformTimedBeatSource: TimedBeatSource? = null

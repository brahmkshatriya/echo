package dev.brahmkshatriya.echo.app.playback

import com.skydoves.landscapist.core.Landscapist
import com.skydoves.landscapist.core.LandscapistConfig
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.desktop
import dev.brahmkshatriya.kmedianotification.MediaPlatform
import dev.brahmkshatriya.kmedianotification.desktop
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/** The desktop application supplies its UI dispatcher and owns the returned component. */
fun createPlaybackComponent(dispatcher: CoroutineDispatcher): PlaybackComponent {
    // Use the strong LRU on native desktop to avoid the weak-variant lookup failure.
    val imageLoader = Landscapist.builder()
        .config(LandscapistConfig(weakReferencesEnabled = false))
        .build()
    val images = PlaybackImages(imageLoader)
    return PlaybackComponent(
        dispatcher,
        images,
        createSystemMediaSession = { session ->
            MediaNotificationAdapter(
                session,
                MediaPlatform.desktop {
                    linuxBusName = "org.mpris.MediaPlayer2.echo"
                    linuxDesktopEntry = "dev.brahmkshatriya.echo"
                },
                images
            )
        },
        playerCreationDispatcher = Dispatchers.IO.limitedParallelism(1),
        createAudioOutputs = { AudioOutputs.desktop(it) }
    )
}

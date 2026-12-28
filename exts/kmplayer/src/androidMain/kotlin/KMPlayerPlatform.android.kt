package dev.brahmkshatriya.echo.extensions.kmplayer

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.bindAndroidDevice
import dev.brahmkshatriya.kmplayer.KMPlayer
import dev.brahmkshatriya.kmplayer.exoPlayer

internal actual val kmPlayerSupportsAudioOffload: Boolean = true

@OptIn(UnstableApi::class)
internal actual fun bindKmPlayerAudioOutputs(outputs: AudioOutputs, player: KMPlayer): AutoCloseable {
    val exo = player.exoPlayer ?: return AutoCloseable {}
    return outputs.bindAndroidDevice { device ->
        runCatchingNonCancellation { exo.setPreferredAudioDevice(device) }
            .onFailure { err ->
                Log.w("KMPlayer", "Failed to set preferred audio output device", err)
            }
    }
}

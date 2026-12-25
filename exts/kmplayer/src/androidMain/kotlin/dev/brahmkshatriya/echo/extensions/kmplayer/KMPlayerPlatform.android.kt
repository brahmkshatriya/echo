package dev.brahmkshatriya.echo.extensions.kmplayer

import android.util.Log
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.bindAndroidDevice
import dev.brahmkshatriya.kmplayer.KMPlayer
import dev.brahmkshatriya.kmplayer.exoPlayer

internal actual val kmPlayerSupportsAudioOffload: Boolean = true

internal actual fun bindKmPlayerAudioOutputs(outputs: AudioOutputs, player: KMPlayer): AutoCloseable {
    val exo = player.exoPlayer ?: return AutoCloseable {}
    return outputs.bindAndroidDevice { device ->
        runCatchingNonCancellation { exo.setPreferredAudioDevice(device) }
            .onFailure { err ->
                Log.w("KMPlayer", "Failed to set preferred audio output device", err)
            }
    }
}

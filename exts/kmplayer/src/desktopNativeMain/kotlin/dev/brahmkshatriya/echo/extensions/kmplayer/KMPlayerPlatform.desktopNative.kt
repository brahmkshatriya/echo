package dev.brahmkshatriya.echo.extensions.kmplayer

import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kmplayer.KMBackendKind
import dev.brahmkshatriya.kmplayer.KMPlayer
import dev.brahmkshatriya.kmplayer.KMResult

internal actual val kmPlayerSupportsAudioOffload: Boolean = false

// Linux uses process-level PipeWire routing and Windows uses the system mixer.
// AVFoundation needs a binding for each player so the Mac selection is per-app.
internal actual fun bindKmPlayerAudioOutputs(outputs: AudioOutputs, player: KMPlayer): AutoCloseable =
    if (player.capabilities.backend != KMBackendKind.AvFoundation) AutoCloseable {}
    else outputs.bind { device ->
        when (val result = player.setAudioOutputDevice(device?.id)) {
            is KMResult.Success -> Unit
            is KMResult.Failure -> println(
                "[KMPlayer] Failed to set audio output device (${device?.id}): ${result.error.message}",
            )
        }
    }

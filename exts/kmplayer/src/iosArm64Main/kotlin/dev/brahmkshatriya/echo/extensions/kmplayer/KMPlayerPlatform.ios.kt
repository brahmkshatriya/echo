package dev.brahmkshatriya.echo.extensions.kmplayer

import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kmplayer.KMPlayer

internal actual val kmPlayerSupportsAudioOffload: Boolean = false

internal actual fun bindKmPlayerAudioOutputs(outputs: AudioOutputs, player: KMPlayer): AutoCloseable =
    AutoCloseable {}

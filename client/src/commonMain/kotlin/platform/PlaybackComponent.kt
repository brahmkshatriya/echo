package dev.brahmkshatriya.echo.app.platform

import dev.brahmkshatriya.echo.app.playback.PlaybackImages
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.SystemMediaSession
import dev.brahmkshatriya.echo.app.playback.closeAll
import dev.brahmkshatriya.echo.app.ui.player.artwork.PlayerArtworkStore
import dev.brahmkshatriya.echo.app.ui.player.artwork.loadPlayerArtwork
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** One instance per application. Views and platform services share its session. */
class PlaybackComponent(
    dispatcher: CoroutineDispatcher,
    val images: PlaybackImages,
    createSystemMediaSession: (PlayerSession) -> SystemMediaSession,
    playerCreationDispatcher: CoroutineDispatcher = dispatcher,
    createAudioOutputs: (CoroutineScope) -> AudioOutputs,
) : AutoCloseable {
    val artwork = PlayerArtworkStore(dispatcher) { model, size, priority ->
        images.await().loadPlayerArtwork(model, size, priority)
    }
    private var closed = false
    private val sessionDelegate = lazy {
        PlayerSession(
            dispatcher, createSystemMediaSession, createAudioOutputs, playerCreationDispatcher,
        )
    }

    val session: PlayerSession
        get() {
            check(!closed) { "Playback component is closed" }
            return sessionDelegate.value
        }

    val notification
        get() = session.systemMedia.notification

    override fun close() {
        if (closed) return
        closed = true
        closeAll(
            { if (sessionDelegate.isInitialized()) sessionDelegate.value.close() },
            artwork::close,
            images::close,
        )
    }
}

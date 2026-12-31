package dev.brahmkshatriya.echo.app.platform

import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.SystemMediaSession
import dev.brahmkshatriya.echo.app.playback.closeAll
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/**
 * Optional UI-side attachments (e.g., Landscapist image loader, artwork store, shader
 * caches) owned by `:client` and bound onto a [PlaybackComponent] without pulling Compose UI or
 * Skia into headless `:core`.
 */
interface PlaybackUiAttachments : AutoCloseable {
    suspend fun trimBackgroundMemory()
}

/** One instance per application. Views and platform services share its session. */
class PlaybackComponent(
    dispatcher: CoroutineDispatcher,
    createSystemMediaSession: (PlayerSession) -> SystemMediaSession,
    playerCreationDispatcher: CoroutineDispatcher = dispatcher,
    createAudioOutputs: (CoroutineScope) -> AudioOutputs,
    val uiAttachments: PlaybackUiAttachments? = null,
) : AutoCloseable {
    private var closed = false
    private val sessionDelegate = lazy {
        PlayerSession(
            dispatcher,
            createSystemMediaSession,
            createAudioOutputs,
            playerCreationDispatcher,
        )
    }

    val session: PlayerSession
        get() {
            check(!closed) { "Playback component is closed" }
            return sessionDelegate.value
        }

    val notification
        get() = session.systemMedia.notification

    suspend fun trimBackgroundMemory() {
        uiAttachments?.trimBackgroundMemory()
    }

    override fun close() {
        if (closed) return
        closed = true
        closeAll(
            { if (sessionDelegate.isInitialized()) sessionDelegate.value.close() },
            { uiAttachments?.close() },
        )
    }

    companion object {
        /**
         * Creates a genuinely headless [PlaybackComponent] with zero references to Landscapist,
         * Skia bitmaps, artwork stores, or Compose UI shaders.
         */
        fun createHeadless(
            dispatcher: CoroutineDispatcher,
            createSystemMediaSession: (PlayerSession) -> SystemMediaSession,
            playerCreationDispatcher: CoroutineDispatcher = dispatcher,
            createAudioOutputs: (CoroutineScope) -> AudioOutputs,
        ): PlaybackComponent = PlaybackComponent(
            dispatcher = dispatcher,
            createSystemMediaSession = createSystemMediaSession,
            playerCreationDispatcher = playerCreationDispatcher,
            createAudioOutputs = createAudioOutputs,
            uiAttachments = null,
        )
    }
}

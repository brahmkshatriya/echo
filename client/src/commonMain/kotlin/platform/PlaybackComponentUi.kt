package dev.brahmkshatriya.echo.app.platform

import dev.brahmkshatriya.echo.app.extensions.EchoWebViewProfileDeleter
import dev.brahmkshatriya.echo.app.playback.MediaNotificationAdapter
import dev.brahmkshatriya.echo.app.playback.PlaybackImages
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.SystemMediaSession
import dev.brahmkshatriya.echo.app.playback.closeAll
import dev.brahmkshatriya.echo.app.playback.loadNotificationArtwork
import dev.brahmkshatriya.echo.app.ui.components.FilmGrain
import dev.brahmkshatriya.echo.app.ui.feed.clearDecodedCoverBitmapCache
import dev.brahmkshatriya.echo.app.ui.player.artwork.PlayerArtworkStore
import dev.brahmkshatriya.echo.app.ui.player.artwork.loadPlayerArtwork
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kmedianotification.MediaPlatform
import dev.brahmkshatriya.webview.deleteWebViewProfile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

private class ClientPlaybackUiAttachments(
    val images: PlaybackImages,
    dispatcher: CoroutineDispatcher,
) : PlaybackUiAttachments {
    private val artworkDelegate = lazy {
        PlayerArtworkStore(dispatcher) { model, size, priority ->
            images.await().loadPlayerArtwork(model, size, priority)
        }
    }

    val artwork: PlayerArtworkStore
        get() = artworkDelegate.value

    override suspend fun trimBackgroundMemory() {
        images.ready.value?.clearMemoryCache()
        clearDecodedCoverBitmapCache()
        FilmGrain.clear()
        if (artworkDelegate.isInitialized()) {
            artworkDelegate.value.trimBackgroundMemory()
        }
    }

    override fun close() {
        closeAll(
            { if (artworkDelegate.isInitialized()) artworkDelegate.value.close() },
            { images.close() },
        )
    }
}

val PlaybackComponent.images: PlaybackImages
    get() = checkNotNull((uiAttachments as? ClientPlaybackUiAttachments)?.images) {
        "PlaybackImages unavailable in headless PlaybackComponent"
    }

val PlaybackComponent.artwork: PlayerArtworkStore
    get() = checkNotNull((uiAttachments as? ClientPlaybackUiAttachments)?.artwork) {
        "PlayerArtworkStore unavailable in headless PlaybackComponent"
    }

fun createUiPlaybackComponent(
    dispatcher: CoroutineDispatcher,
    images: PlaybackImages,
    createSystemMediaSession: (PlayerSession) -> SystemMediaSession,
    playerCreationDispatcher: CoroutineDispatcher = dispatcher,
    createAudioOutputs: (CoroutineScope) -> AudioOutputs,
): PlaybackComponent {
    if (EchoWebViewProfileDeleter.deleteProfile == null) {
        EchoWebViewProfileDeleter.deleteProfile = { profile -> deleteWebViewProfile(profile) }
    }
    return PlaybackComponent(
        dispatcher = dispatcher,
        createSystemMediaSession = createSystemMediaSession,
        playerCreationDispatcher = playerCreationDispatcher,
        createAudioOutputs = createAudioOutputs,
        uiAttachments = ClientPlaybackUiAttachments(images, dispatcher),
    )
}

fun MediaNotificationAdapter(
    player: PlayerSession,
    platform: MediaPlatform,
    images: PlaybackImages,
): MediaNotificationAdapter = MediaNotificationAdapter(
    player = player,
    platform = platform,
    loadArtwork = { images.await().loadNotificationArtwork(it) },
)

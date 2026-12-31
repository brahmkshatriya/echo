@file:OptIn(ExperimentalForeignApi::class)

package dev.brahmkshatriya.echo.app.playback

import dev.brahmkshatriya.echo.app.platform.MediaNotificationAdapter
import dev.brahmkshatriya.kmedianotification.MediaPlatform
import dev.brahmkshatriya.kmedianotification.apple
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.launch
import platform.AVFAudio.*
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue

private fun activateIosPlaybackAudio() {
    val audio = AVAudioSession.sharedInstance()
    check(
        audio.setCategory(
            AVAudioSessionCategoryPlayback,
            error = null,
        ),
    ) { "Could not set the playback audio category" }
    check(audio.setActive(true, error = null)) { "Could not activate the playback audio session" }
}

private fun observeIosPlaybackAudio(session: PlayerSession): AutoCloseable {
    val center = NSNotificationCenter.defaultCenter
    val audioSession = AVAudioSession.sharedInstance()
    var pausedForInterruption = false

    val interrupted = center.addObserverForName(
        AVAudioSessionInterruptionNotification,
        audioSession,
        NSOperationQueue.mainQueue,
    ) { notification ->
        val userInfo = notification?.userInfo
        val type = (userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedIntegerValue
        when (type) {
            AVAudioSessionInterruptionTypeBegan -> {
                session.scope.launch {
                    if (session.isPlaying) {
                        pausedForInterruption = true
                        session.pause()
                    } else {
                        pausedForInterruption = false
                    }
                }
            }
            AVAudioSessionInterruptionTypeEnded -> {
                val options =
                    (userInfo?.get(AVAudioSessionInterruptionOptionKey) as? NSNumber)?.unsignedIntegerValue ?: 0uL
                session.scope.launch {
                    val shouldResume = pausedForInterruption &&
                        !session.isPlaying &&
                        (options and AVAudioSessionInterruptionOptionShouldResume) != 0uL &&
                        session.hasQueue
                    pausedForInterruption = false
                    if (shouldResume) {
                        runCatching { activateIosPlaybackAudio() }
                        session.play()
                    }
                }
            }
        }
    }

    val route = center.addObserverForName(
        AVAudioSessionRouteChangeNotification,
        audioSession,
        NSOperationQueue.mainQueue,
    ) { notification ->
        val reason =
            (notification?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber)?.unsignedIntegerValue
        if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
            session.scope.launch {
                pausedForInterruption = false
                session.pause()
            }
        }
    }

    val mediaServicesReset = center.addObserverForName(
        AVAudioSessionMediaServicesWereResetNotification,
        audioSession,
        NSOperationQueue.mainQueue,
    ) { _ ->
        session.scope.launch {
            pausedForInterruption = false
            session.pause()
            runCatching { activateIosPlaybackAudio() }
        }
    }

    return AutoCloseable {
        center.removeObserver(interrupted)
        center.removeObserver(route)
        center.removeObserver(mediaServicesReset)
    }
}

fun createIosSystemMediaSession(
    session: PlayerSession,
    images: PlaybackImages,
): SystemMediaSession {
    val adapter = MediaNotificationAdapter(session, MediaPlatform.apple(), images)
    val audioEvents = observeIosPlaybackAudio(session)
    return object : SystemMediaSession {
        override val notification get() = adapter.notification
        override fun activate() {
            activateIosPlaybackAudio()
            adapter.activate()
        }

        override fun update(state: SystemMediaState) = adapter.update(state)
        override fun close() {
            audioEvents.close()
            adapter.close()
        }
    }
}

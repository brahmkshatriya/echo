package dev.brahmkshatriya.echo.app.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.core.app.ServiceCompat
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponentOwner
import dev.brahmkshatriya.echo.app.platform.PlaybackComponentOwner
import dev.brahmkshatriya.kmedianotification.MediaNotificationService
import dev.brahmkshatriya.kmedianotification.MediaSession
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

private const val PLAYBACK_WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1_000L

/**
 * Echo owns audio policy; KMediaNotification hosts the system session and foreground notification.
 */
class EchoPlaybackService : MediaNotificationService() {
    private val playback by lazy { (application as PlaybackComponentOwner).playbackComponent }
    internal val session
        get() = playback.session

    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(serviceJob + Dispatchers.Main.immediate)
    private var focusJob: Job? = null
    private lateinit var audio: AudioManager
    private lateinit var wakeLock: PowerManager.WakeLock
    private var focusHeld = false
    private var pausedForTransientFocus = false
    private var focusRequest: AudioFocusRequest? = null
    private val focusListener =
        AudioManager.OnAudioFocusChangeListener { change ->
            if (!ownsMediaSession) return@OnAudioFocusChangeListener
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pausedForTransientFocus = false
                    focusHeld = false
                    session.engine.setDucking(1f)
                    session.pause()
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    val wasPlaying = session.isPlaying
                    focusHeld = false
                    pausedForTransientFocus = wasPlaying
                    session.engine.setDucking(1f)
                    if (wasPlaying) session.pause()
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> session.engine.setDucking(0.2f)
                AudioManager.AUDIOFOCUS_GAIN -> {
                    focusHeld = true
                    session.engine.setDucking(1f)
                    if (pausedForTransientFocus) {
                        pausedForTransientFocus = false
                        if (session.hasQueue) session.play()
                    }
                }
            }
        }
    private val noisyReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (ownsMediaSession && intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                    session.pause()
                }
            }
        }

    override fun provideMediaSession(): MediaSession = playback.notification

    override fun onCreate() {
        audio = getSystemService(AudioManager::class.java)
        wakeLock =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:playback")
                .apply { setReferenceCounted(false) }
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(noisyReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(noisyReceiver, filter)
        super.onCreate()
        startPlaybackFocusCollection()
    }

    override fun onServiceStopping() {
        focusJob?.cancel()
        focusJob = null
        pausedForTransientFocus = false
        if (wakeLock.isHeld) wakeLock.release()
        if (focusHeld || focusRequest != null) abandonFocus()
    }

    override fun onServiceResumed() {
        startPlaybackFocusCollection()
    }

    private fun startPlaybackFocusCollection() {
        focusJob?.cancel()
        focusJob = scope.launch {
            provideMediaSession()
                .state
                .map { it.playback.playWhenReady }
                .distinctUntilChanged()
                .collectLatest(::handlePlaybackStateChange)
        }
    }

    private suspend fun handlePlaybackStateChange(playing: Boolean) {
        if (!playing) {
            if (!pausedForTransientFocus && (focusHeld || focusRequest != null)) {
                abandonFocus()
            }
            return
        }
        pausedForTransientFocus = false
        if (!focusHeld && !requestFocusForPlayback()) {
            session.pause()
            session.reportError(
                "Playback unavailable",
                IllegalStateException("Audio focus is currently unavailable"),
            )
            return
        }
        holdWakeLockWhileActive()
    }

    private suspend fun holdWakeLockWhileActive() {
        try {
            while (currentCoroutineContext().isActive) {
                // Renew before expiry so long playback has no gap in protection.
                wakeLock.acquire(PLAYBACK_WAKE_LOCK_TIMEOUT_MS)
                delay((PLAYBACK_WAKE_LOCK_TIMEOUT_MS / 2).milliseconds)
            }
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }

    @Suppress("DEPRECATION")
    private fun requestFocusForPlayback(): Boolean {
        val inCall = audio.mode.let {
            it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION
        }
        val result =
            if (Build.VERSION.SDK_INT >= 26) {
                val request =
                    AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build()
                        )
                        .setAcceptsDelayedFocusGain(inCall)
                        .setOnAudioFocusChangeListener(focusListener)
                        .build()
                focusRequest = request
                audio.requestAudioFocus(request)
            } else
                audio.requestAudioFocus(
                    focusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN,
                )
        focusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        // An explicit Play during a call may mix with it. Keep the delayed request
        // registered so Android grants normal focus when the call releases it.
        val canPlay = focusHeld ||
                (Build.VERSION.SDK_INT >= 26 && inCall && result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED)
        if (canPlay) session.engine.setDucking(1f)
        return canPlay
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= 26) focusRequest?.let(audio::abandonAudioFocusRequest)
        else audio.abandonAudioFocus(focusListener)
        focusRequest = null
        focusHeld = false
        session.engine.setDucking(1f)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!session.stopPlayerOnTaskRemoved && session.isPlaying) return
        pausedForTransientFocus = false
        if (session.isPlaying) session.pause()
        session.engine.savePositions()
        (application as? ExtensionComponentOwner)?.playbackBridge?.let { bridge ->
            runBlocking {
                withTimeoutOrNull(750.milliseconds) {
                    bridge.flushPlaybackPosition()
                }
            }
        }
        if (!session.keepPlayerQueue) {
            session.clearQueue()
        } else {
            session.markPlaybackIdle()
            session.engine.clear()
        }
        playback.notification.deactivate()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        focusJob?.cancel()
        focusJob = null
        pausedForTransientFocus = false
        serviceJob.cancel()
        if (ownsMediaSession && session.isPlaying) session.pause()
        if (wakeLock.isHeld) wakeLock.release()
        if (focusHeld || focusRequest != null) abandonFocus()
        unregisterReceiver(noisyReceiver)
        super.onDestroy()
    }
}

private const val RESUMPTION_PREFS_NAME = "echo_playback_resumption"
private const val KEY_HAS_RESUMABLE_QUEUE = "has_resumable_queue"

object PlaybackResumptionPrefs {
    fun hasResumableQueue(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(RESUMPTION_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HAS_RESUMABLE_QUEUE, false)

    fun setHasResumableQueue(context: Context, resumable: Boolean) {
        context.applicationContext
            .getSharedPreferences(RESUMPTION_PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_HAS_RESUMABLE_QUEUE, resumable) }
    }
}

@OptIn(UnstableApi::class)
class EchoMediaButtonReceiver : MediaButtonReceiver() {
    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean =
        PlaybackResumptionPrefs.hasResumableQueue(context)
}

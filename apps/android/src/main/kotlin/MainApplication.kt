package dev.brahmkshatriya.echo

import android.app.Application
import android.net.Uri
import dev.brahmkshatriya.echo.app.extensions.EchoAndroidExtensions
import dev.brahmkshatriya.echo.app.extensions.EchoAppRuntime
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponentOwner
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.platform.PlaybackComponent
import dev.brahmkshatriya.echo.app.platform.PlaybackComponentOwner
import dev.brahmkshatriya.echo.app.platform.createPlaybackComponent
import dev.brahmkshatriya.echo.app.platform.installAndroidCrashHandler
import dev.brahmkshatriya.echo.app.playback.PlaybackResumptionPrefs
import dev.brahmkshatriya.echo.app.ui.AppActivityStatusController
import dev.brahmkshatriya.kmedianotification.MediaIcon
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex

class MainApplication : Application(), PlaybackComponentOwner, ExtensionComponentOwner {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val activityStatus = AppActivityStatusController()
    val extensionInstallLock = Mutex()
    val folderPickerLock = Mutex()
    @Volatile
    var pendingFolderPick: CompletableDeferred<Uri?>? = null

    private lateinit var runtime: EchoAppRuntime

    private fun createRuntime(): EchoAppRuntime {
        EchoAndroidExtensions.init(this)
        return EchoAppRuntime.create(
            playback = createPlaybackComponent(
                this,
                R.drawable.ic_mono,
                configureMedia = {
                    buttonIcon = { request ->
                        resolveNotificationIcon(request.icon, request.enabled)
                    }
                },
            ),
            onResumableStateChanged = { resumable ->
                PlaybackResumptionPrefs.setHasResumableQueue(this, resumable)
            },
        )
    }

    private fun resolveNotificationIcon(icon: MediaIcon, enabled: Boolean): Int? = when (icon) {
        MediaIcon.Play -> R.drawable.ic_play_arrow
        MediaIcon.Pause -> R.drawable.ic_pause
        MediaIcon.Previous -> R.drawable.ic_skip_previous
        MediaIcon.Next -> if (enabled) R.drawable.ic_skip_next else R.drawable.ic_skip_next_disabled
        MediaIcon.Favorite -> R.drawable.ic_favorite
        MediaIcon.FavoriteFilled -> R.drawable.ic_favorite_filled
        MediaIcon.RepeatOff -> R.drawable.ic_repeat
        MediaIcon.RepeatAll -> R.drawable.ic_repeat_on
        MediaIcon.RepeatOne -> R.drawable.ic_repeat_one_on
        else -> null
    }

    override fun onCreate() {
        super.onCreate()
        installAndroidCrashHandler(this)
        // Trigger runtime bootstrap (attaches playback bridge & initializes extensions).
        runtime = createRuntime()
    }

    override val playbackComponent: PlaybackComponent
        get() = runtime.playback

    override val extensionComponent: ExtensionComponent
        get() = runtime.extensions

    override val playbackBridge: ExtensionPlaybackBridge
        get() = runtime.playbackBridge
}

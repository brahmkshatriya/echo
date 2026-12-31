package dev.brahmkshatriya.echo.app.platform

import com.skydoves.landscapist.core.Landscapist
import com.skydoves.landscapist.core.LandscapistConfig
import com.skydoves.landscapist.core.cache.DiskLruCache
import com.skydoves.landscapist.core.network.CompositeFetcher
import com.skydoves.landscapist.core.network.KtorImageFetcher
import dev.brahmkshatriya.echo.app.playback.PlaybackImages
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.SystemMediaSession
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.desktop
import dev.brahmkshatriya.kmedianotification.MediaPlatform
import dev.brahmkshatriya.kmedianotification.desktop
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import okio.FileSystem
import okio.Path.Companion.toPath

private const val DEFAULT_DESKTOP_IMAGE_MEMORY_CACHE_BYTES: Long = 12L * 1024L * 1024L

/** Creates the desktop playback component bound to the UI [dispatcher]. */
fun createPlaybackComponent(
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    createSystemMediaSession: ((PlayerSession, PlaybackImages) -> SystemMediaSession)? = null,
    memoryCacheSizeBytes: Long = DEFAULT_DESKTOP_IMAGE_MEMORY_CACHE_BYTES,
): PlaybackComponent {
    // Use the strong LRU on native desktop to avoid the weak-variant lookup failure,
    // with an explicit byte cap so UI and headless Core stay lean.
    val config = LandscapistConfig(
        memoryCacheSize = memoryCacheSizeBytes,
        weakReferencesEnabled = false,
    )
    val cacheDirPath = "${desktopCacheDir()}${desktopPathSeparator()}landscapist_cache"
    desktopEnsureDirectories(cacheDirPath)
    val diskCache = DiskLruCache.create(
        directory = cacheDirPath.toPath(),
        maxSize = config.diskCacheSize,
        fileSystem = FileSystem.SYSTEM,
    )
    val imageLoader = Landscapist.builder()
        .config(config)
        .diskCache(diskCache)
        .fetcher(
            CompositeFetcher(
                listOf(
                    createDesktopFileUriImageFetcher(),
                    KtorImageFetcher.create(config.networkConfig),
                ),
            ),
        )
        .build()
    val images = PlaybackImages(imageLoader)
    return createUiPlaybackComponent(
        dispatcher = dispatcher,
        images = images,
        createSystemMediaSession = { session ->
            createSystemMediaSession?.invoke(session, images) ?: MediaNotificationAdapter(
                session,
                MediaPlatform.desktop {
                    linuxBusName = "org.mpris.MediaPlayer2.echo"
                    linuxDesktopEntry = "dev.brahmkshatriya.echo"
                },
                images,
            )
        },
        playerCreationDispatcher = Dispatchers.IO.limitedParallelism(1),
        createAudioOutputs = { AudioOutputs.desktop(it) },
    )
}

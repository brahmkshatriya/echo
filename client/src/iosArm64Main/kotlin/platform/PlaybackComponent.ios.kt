package dev.brahmkshatriya.echo.app.platform

import com.skydoves.landscapist.core.Landscapist
import com.skydoves.landscapist.core.LandscapistConfig
import com.skydoves.landscapist.core.cache.DiskLruCache
import com.skydoves.landscapist.core.network.CompositeFetcher
import com.skydoves.landscapist.core.network.KtorImageFetcher
import dev.brahmkshatriya.echo.app.extensions.registerIosBundledWasmRuntimeLoader
import dev.brahmkshatriya.echo.app.playback.PlaybackImages
import dev.brahmkshatriya.echo.app.playback.createIosSystemMediaSession
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.ios
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

fun createPlaybackComponent(
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
): PlaybackComponent {
    registerIosBundledWasmRuntimeLoader()
    val config = LandscapistConfig()
    val cacheBase = (NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
        .firstOrNull() as? String)?.trimEnd('/')
    val diskCache = cacheBase?.let { base ->
        val cacheDir = "$base/landscapist_cache".toPath()
        FileSystem.SYSTEM.createDirectories(cacheDir)
        DiskLruCache.create(
            directory = cacheDir,
            maxSize = config.diskCacheSize,
            fileSystem = FileSystem.SYSTEM,
        )
    }
    val imageLoader = Landscapist.builder()
        .config(config)
        .apply { if (diskCache != null) diskCache(diskCache) }
        .fetcher(
            CompositeFetcher(
                listOf(
                    createIosFileUriImageFetcher(),
                    KtorImageFetcher.create(config.networkConfig),
                ),
            ),
        )
        .build()
    val images = PlaybackImages(imageLoader)
    return createUiPlaybackComponent(
        dispatcher = dispatcher,
        images = images,
        createSystemMediaSession = { session -> createIosSystemMediaSession(session, images) },
        createAudioOutputs = { AudioOutputs.ios(it) },
    )
}

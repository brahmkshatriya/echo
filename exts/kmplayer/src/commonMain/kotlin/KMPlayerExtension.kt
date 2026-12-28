package dev.brahmkshatriya.echo.extensions.kmplayer

import dev.brahmkshatriya.echo.app.extensions.BuiltInExtensionRegistration
import dev.brahmkshatriya.echo.app.extensions.nativeExtension
import dev.brahmkshatriya.echo.dsl.SettingProperty
import dev.brahmkshatriya.echo.host.ECHO_NATIVE_ABI_VERSION
import dev.brahmkshatriya.echo.manifest.EchoAuthor
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ChoiceOption
import echo.kmplayer.generated.resources.Res as KmPlayerRes

private val CACHE_SIZE_OPTIONS = listOf(
    ChoiceOption("100", "100 MB"),
    ChoiceOption("256", "256 MB (Default)"),
    ChoiceOption("512", "512 MB"),
    ChoiceOption("1024", "1 GB"),
    ChoiceOption("2048", "2 GB"),
    ChoiceOption("4096", "4 GB"),
    ChoiceOption("8192", "8 GB"),
    ChoiceOption("10240", "10 GB"),
    ChoiceOption("20480", "20 GB"),
    ChoiceOption("51200", "50 GB"),
)

private val MAX_TRACK_SIZE_OPTIONS = listOf(
    ChoiceOption("16", "16 MB"),
    ChoiceOption("32", "32 MB"),
    ChoiceOption("48", "48 MB (Default)"),
    ChoiceOption("64", "64 MB"),
    ChoiceOption("128", "128 MB"),
    ChoiceOption("256", "256 MB"),
)

/**
 * Registers the KMPlayer playback engine through Echo's standard [nativeExtension] contract.
 */
fun kmplayerBuiltInExtension(): BuiltInExtensionRegistration {
    val entry = EchoExtensionEntry(
        id = KMPlayerEngine.id,
        name = KMPlayerEngine.name,
        description = "Audio, video, and HLS playback engine backed by KMPlayer.",
        icon = "files/icon.png",
        tags = listOf("Player", "Audio", "Video", "HLS"),
    )
    val manifest = EchoManifest(
        packageId = "dev.brahmkshatriya.echo.builtin.kmplayer",
        version = "0.1.0",
        versionCode = 1,
        runtime = EchoRuntimeKind.Native,
        abiVersion = ECHO_NATIVE_ABI_VERSION,
        authors = listOf(EchoAuthor(name = "Echo Team")),
        repoUrl = "https://github.com/brahmkshatriya/kmplayer",
        license = "GPL-3.0",
        extensions = listOf(entry),
    )
    val definition = nativeExtension {
        val hostMessages = messages
        lateinit var enableCache: SettingProperty<Boolean>
        lateinit var cacheMaxSizeMb: SettingProperty<String>
        lateinit var cacheMaxTrackMb: SettingProperty<String>
        var audioOffload: SettingProperty<Boolean>? = null

        settings.category(
            key = "media_cache",
            title = "Media cache",
            summary = "Persistent cache for streamed HTTP audio files",
        ) {
            val cacheProp by switch(
                key = "enable_media_cache",
                title = "Disk media cache",
                default = true,
                summary = "Cache streamed audio locally for instant replay and lower data usage.",
            )
            val maxSizeProp by choice(
                key = "cache_max_size_mb",
                title = "Cache size limit",
                options = CACHE_SIZE_OPTIONS,
                default = "256",
                summary = "Maximum disk space reserved before older cached tracks are evicted.",
            )
            val maxTrackProp by choice(
                key = "cache_max_track_mb",
                title = "Max cached track size",
                options = MAX_TRACK_SIZE_OPTIONS,
                default = "48",
                summary = "Skip caching individual audio files larger than this limit.",
            )
            action(
                key = "clear_media_cache",
                title = "Clear media cache",
                summary = "Delete cached audio files from disk.",
            ) {
                val result = clearKmPlayerMediaCache(ECHO_KMPLAYER_CACHE_NAME)
                hostMessages.show(formatClearCacheNotice(result))
            }
            enableCache = cacheProp
            cacheMaxSizeMb = maxSizeProp
            cacheMaxTrackMb = maxTrackProp
        }

        if (kmPlayerSupportsAudioOffload) {
            settings.category(
                key = "kmplayer_audio",
                title = "Audio",
                summary = "Hardware playback options",
            ) {
                val offloadProp by switch(
                    key = "audio_offload",
                    title = "Prefer hardware audio offload",
                    default = false,
                    summary = "Disable audio-reactive visuals so Android hardware offload stays active. Offload is still managed automatically when visuals are off.",
                )
                audioOffload = offloadProp
            }
        }

        playerEngine(KMPlayerEngine.id, KMPlayerEngine.name) {
            capabilities = KMPlayerEngine.capabilities
            createDeck { config ->
                KMPlayerEngine.createDeck(
                    config = config,
                    options = KMPlayerDeckOptions(
                        enableCache = enableCache.value,
                        cacheMaxSizeMb = cacheMaxSizeMb.value.toIntOrNull() ?: 256,
                        cacheMaxTrackMb = cacheMaxTrackMb.value.toIntOrNull() ?: 48,
                        audioOffload = audioOffload?.value == true,
                    ),
                )
            }
            videoSurface { deck, scale, modifier ->
                KMPlayerEngine.VideoSurface(deck, scale, modifier)
            }
        }
    }
    return BuiltInExtensionRegistration(
        manifest = manifest,
        entry = entry,
        capabilities = setOf(Capability.PlayerEngine),
        canDisable = true,
        nativeDefinition = definition,
        iconLoader = { KmPlayerRes.readBytes("files/icon.png") },
    )
}

private fun formatClearCacheNotice(result: KmCacheClearResult): String = when {
    !result.supported -> "Media cache directory is unavailable on this platform"
    result.deletedFiles == 0 && result.freedBytes == 0L -> "Media cache is already empty"
    result.deletedFiles == 0 -> "Cleared temporary cache data (${formatCacheBytes(result.freedBytes)})"
    else -> {
        val fileWord = if (result.deletedFiles == 1) "file" else "files"
        val sizePart = if (result.freedBytes > 0L) " (${formatCacheBytes(result.freedBytes)})" else ""
        "Cleared ${result.deletedFiles} cached $fileWord$sizePart"
    }
}

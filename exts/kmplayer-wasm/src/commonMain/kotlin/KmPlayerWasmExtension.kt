package dev.brahmkshatriya.echo.extensions.kmplayer

import dev.brahmkshatriya.echo.Extension
import dev.brahmkshatriya.echo.dsl.EchoUiRenderScope
import dev.brahmkshatriya.echo.dsl.SettingProperty
import dev.brahmkshatriya.echo.dsl.callCbor
import dev.brahmkshatriya.echo.dsl.callCborUnit
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.models.ChoiceOption
import dev.brahmkshatriya.echo.models.EchoPlayerCapabilities
import dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.UiIcon
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.serialization.Serializable

private const val ECHO_KMPLAYER_CACHE_NAME = "echo-media"
private const val CLEAR_MEDIA_CACHE_SETTING_KEY = "clear_media_cache"

private val CACHE_SIZE_OPTIONS = listOf(
    ChoiceOption("100", "100 MB"),
    ChoiceOption("256", "256 MB"),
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
    ChoiceOption("48", "48 MB"),
    ChoiceOption("64", "64 MB"),
    ChoiceOption("128", "128 MB"),
    ChoiceOption("256", "256 MB"),
)

@Serializable
private class WasmCacheArg(
    val cacheName: String = ECHO_KMPLAYER_CACHE_NAME,
)

@Serializable
private class WasmCacheStats(
    val supported: Boolean = false,
    val fileCount: Int = 0,
    val totalBytes: Long = 0L,
)

@Serializable
private class WasmClearCacheReply(
    val supported: Boolean = false,
    val deletedFiles: Int = 0,
    val freedBytes: Long = 0L,
)

@Serializable
private class WasmCreateDeckArg(
    val requireHls: Boolean = false,
    val audioOnly: Boolean? = null,
    val enableCache: Boolean = true,
    val cacheName: String = ECHO_KMPLAYER_CACHE_NAME,
    val cacheMaxSizeMb: Int = 256,
    val cacheMaxTrackMb: Int = 48,
    val audioOffload: Boolean = false,
)

@Serializable
private class WasmCreateDeckReply(
    val deckId: String,
    val capabilities: EchoPlayerCapabilities = EchoPlayerCapabilities(),
)

@Serializable
private class WasmDeckIdArg(val deckId: String)

@Serializable
private class WasmDrmDto(
    val scheme: String,
    val licenseUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val keySystem: String? = null,
)

@Serializable
private class WasmSourceDto(
    val kind: String,
    val uri: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val method: String? = null,
    val mimeType: String? = null,
    val format: String? = null,
    val drm: WasmDrmDto? = null,
    val audio: WasmSourceDto? = null,
    val video: WasmSourceDto? = null,
    val cacheable: Boolean = true,
)

@Serializable
private class WasmLoadArg(
    val deckId: String,
    val source: WasmSourceDto,
    val playWhenReady: Boolean = false,
    val uriOverride: String? = null,
)

@Serializable
private class WasmSeekArg(val deckId: String, val positionMs: Long)

@Serializable
private class WasmVolumeArg(val deckId: String, val volume: Double)

@Serializable
private class WasmMutedArg(val deckId: String, val muted: Boolean)

@Serializable
private class WasmSpeedArg(val deckId: String, val speed: Double)

@Serializable
private class WasmAudioOutputArg(val deckId: String, val deviceId: String? = null)

@Extension("kmplayer")
public val kmplayerExtension = extension {
    val hostDriver = driver
    val hostInfo = info
    val supportsVideo = hostInfo.platform == PlatformKind.Linux || hostInfo.platform == PlatformKind.Android
    lateinit var enableCache: SettingProperty<Boolean>
    lateinit var cacheMaxSizeMb: SettingProperty<String>
    lateinit var cacheMaxTrackMb: SettingProperty<String>
    var audioOffload: SettingProperty<Boolean>? = null

    suspend fun clearCacheThroughDriver(): String {
        if (!hostDriver.isAvailable) {
            return "Driver unavailable here"
        }
        val reply = hostDriver.callCbor<WasmCacheArg, WasmClearCacheReply>("clearCache", WasmCacheArg())
        return formatClearCacheNotice(reply)
    }

    settings.category(
        key = "media_cache",
        title = "Media cache",
    ) {
        val cacheProp by switch(
            key = "enable_media_cache",
            title = "Disk cache",
            default = true,
            summary = "Save streams locally for faster replay",
        )
        val maxSizeProp by choice(
            key = "cache_max_size_mb",
            title = "Cache limit",
            options = CACHE_SIZE_OPTIONS,
            default = "256",
        )
        val maxTrackProp by choice(
            key = "cache_max_track_mb",
            title = "Max cache per track",
            options = MAX_TRACK_SIZE_OPTIONS,
            default = "48",
        )
        custom(
            key = CLEAR_MEDIA_CACHE_SETTING_KEY,
            title = "",
        ) {
            render {
                renderMediaCacheCard()
            }
            onAction { actionId, _, _ ->
                when (actionId) {
                    "clear_cache" -> EchoUiActionResponse(
                        message = clearCacheThroughDriver(),
                        refresh = true,
                    )
                    else -> EchoUiActionResponse(refresh = false)
                }
            }
        }
        enableCache = cacheProp
        cacheMaxSizeMb = maxSizeProp
        cacheMaxTrackMb = maxTrackProp
    }

    if (hostInfo.platform == PlatformKind.Android || hostInfo.platform == PlatformKind.IOS) {
        settings.category(
            key = "kmplayer_audio",
            title = "Audio",
        ) {
            val offloadProp by switch(
                key = "audio_offload",
                title = "Hardware audio offload",
                default = false,
                summary = "Saves battery, turns off beat visuals",
            )
            audioOffload = offloadProp
        }
    }

    player(id = "kmplayer", name = "KMPlayer") {
        capabilities = EchoPlayerCapabilities(
            audio = true,
            video = supportsVideo,
            hls = true,
            dash = false,
            rawByteStream = false,
            customHeaders = true,
            maxVolume = 1000.0,
        )

        createDeck { config ->
            val arg = WasmCreateDeckArg(
                requireHls = config.requireHls,
                audioOnly = config.audioOnly,
                enableCache = config.enableCache && enableCache.value,
                cacheName = ECHO_KMPLAYER_CACHE_NAME,
                cacheMaxSizeMb = cacheMaxSizeMb.value.toIntOrNull() ?: 256,
                cacheMaxTrackMb = cacheMaxTrackMb.value.toIntOrNull() ?: 48,
                audioOffload = audioOffload?.value == true,
            )
            val created = hostDriver.callCbor<WasmCreateDeckArg, WasmCreateDeckReply>("createDeck", arg)
            EchoPlayerDeckCreated(
                deckId = created.deckId,
                capabilities = created.capabilities,
                nativeDriverDeckId = created.deckId,
                directControl = true,
            )
        }

        load { deckId, source, playWhenReady, uriOverride ->
            val arg = WasmLoadArg(
                deckId = deckId,
                source = source.toDriverSource(),
                playWhenReady = playWhenReady,
                uriOverride = uriOverride,
            )
            hostDriver.callCborUnit("load", arg)
        }

        play { deckId ->
            hostDriver.callCborUnit("play", WasmDeckIdArg(deckId))
        }

        pause { deckId ->
            hostDriver.callCborUnit("pause", WasmDeckIdArg(deckId))
        }

        stop { deckId ->
            hostDriver.callCborUnit("stop", WasmDeckIdArg(deckId))
        }

        seekTo { deckId, positionMs ->
            hostDriver.callCborUnit("seekTo", WasmSeekArg(deckId, positionMs))
        }

        setVolume { deckId, volume ->
            hostDriver.callCborUnit("setVolume", WasmVolumeArg(deckId, volume))
        }

        setMuted { deckId, muted ->
            hostDriver.callCborUnit("setMuted", WasmMutedArg(deckId, muted))
        }

        setSpeed { deckId, speed ->
            hostDriver.callCborUnit("setSpeed", WasmSpeedArg(deckId, speed))
        }

        setAudioOutput { deckId, deviceId ->
            hostDriver.callCborUnit("setAudioOutput", WasmAudioOutputArg(deckId, deviceId))
        }

        pollState { deckId ->
            hostDriver.callCbor<WasmDeckIdArg, EchoPlayerDeckPollResult>(
                "__player.pollState",
                WasmDeckIdArg(deckId),
            )
        }

        closeDeck { deckId ->
            hostDriver.callCborUnit("closeDeck", WasmDeckIdArg(deckId))
        }
    }
}

private suspend fun EchoUiRenderScope.renderMediaCacheCard() {
    if (!driver.isAvailable) {
        card(
            title = "Driver missing",
            subtitle = "Not bundled for ${info.platform.name}",
            highlighted = true,
        ) {}
        return
    }
    val cacheStats = runCatchingNonCancellation {
        driver.callCbor<WasmCacheArg, WasmCacheStats>("cacheStats", WasmCacheArg())
    }.getOrNull()
    val subtitle = when {
        cacheStats == null || !cacheStats.supported -> "Unavailable"
        cacheStats.fileCount == 0 && cacheStats.totalBytes == 0L -> "Empty"
        else -> {
            val fileWord = if (cacheStats.fileCount == 1) "file" else "files"
            "${cacheStats.fileCount} $fileWord · ${formatCacheBytes(cacheStats.totalBytes)}"
        }
    }
    card {
        listItem(
            title = "Clear media cache",
            subtitle = subtitle,
            leadingIcon = UiIcon.Delete,
            actionId = "clear_cache",
        )
    }
}

private fun EchoPlayerSource.toDriverSource(): WasmSourceDto = when (this) {
    is EchoPlayerSource.Http -> WasmSourceDto(
        kind = "http",
        uri = uri,
        headers = headers,
        method = method.name.uppercase(),
        mimeType = mimeType,
        format = when (format) {
            StreamMedia.Http.Format.Hls -> "hls"
            StreamMedia.Http.Format.Dash -> "dash"
            StreamMedia.Http.Format.Progressive -> "progressive"
            StreamMedia.Http.Format.Auto -> "auto"
        },
        drm = drm?.let { cfg ->
            WasmDrmDto(
                scheme = cfg.scheme,
                licenseUrl = cfg.licenseUrl,
                headers = cfg.headers,
                keySystem = cfg.keySystem,
            )
        },
    )
    is EchoPlayerSource.LocalFile -> WasmSourceDto(
        kind = "local",
        uri = path,
        mimeType = mimeType,
    )
    is EchoPlayerSource.Merged -> WasmSourceDto(
        kind = "merged",
        audio = audio.toDriverSource(),
        video = video.toDriverSource(),
    )
    is EchoPlayerSource.Raw -> WasmSourceDto(
        kind = "http",
        uri = proxyUrl ?: error("Raw byte stream proxy URL unavailable"),
        mimeType = mimeType,
        format = "progressive",
        cacheable = false,
    )
}

private fun formatClearCacheNotice(result: WasmClearCacheReply): String = when {
    !result.supported -> "Cache unavailable here"
    result.deletedFiles == 0 && result.freedBytes == 0L -> "Already spotless"
    result.deletedFiles == 0 -> "Cleared ${formatCacheBytes(result.freedBytes)}"
    else -> {
        val fileWord = if (result.deletedFiles == 1) "file" else "files"
        val sizePart = if (result.freedBytes > 0L) " (${formatCacheBytes(result.freedBytes)})" else ""
        "Cleared ${result.deletedFiles} $fileWord$sizePart"
    }
}

private fun formatCacheBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val kb = 1024L
    val mb = kb * 1024L
    val gb = mb * 1024L
    return when {
        safe < kb -> "$safe B"
        safe < mb -> "${(safe / kb).coerceAtLeast(1L)} KB"
        safe < gb -> "${safe / mb}.${((safe % mb) * 10L) / mb} MB"
        else -> "${safe / gb}.${((safe % gb) * 10L) / gb} GB"
    }
}

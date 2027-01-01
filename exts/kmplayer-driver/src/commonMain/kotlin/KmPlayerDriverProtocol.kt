package dev.brahmkshatriya.echo.extensions.kmplayer.driver

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor

@OptIn(ExperimentalSerializationApi::class)
internal val DriverCbor: Cbor = Cbor {
    ignoreUnknownKeys = true
    encodeDefaults = false
    alwaysUseByteString = true
}

internal val CBOR_NULL: ByteArray = byteArrayOf(0xF6.toByte())

internal fun isEmptyOrNullCbor(bytes: ByteArray): Boolean =
    bytes.isEmpty() || (bytes.size == 1 && bytes[0] == 0xF6.toByte())

@Serializable
internal data class DriverAuthHello(
    val auth: String,
    val supportsDeckPush: Boolean = false,
)

@Serializable
internal data class DriverRpcRequest(
    val id: Long,
    val method: String,
    val payload: ByteArray = ByteArray(0),
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is DriverRpcRequest &&
                id == other.id &&
                method == other.method &&
                payload.contentEquals(other.payload)
            )

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + method.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

@Serializable
internal data class DriverRpcResponse(
    val id: Long,
    val ok: Boolean,
    val result: ByteArray = ByteArray(0),
    val error: String? = null,
    val code: String? = null,
    val event: String? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is DriverRpcResponse &&
                id == other.id &&
                ok == other.ok &&
                result.contentEquals(other.result) &&
                error == other.error &&
                code == other.code &&
                event == other.event
            )

    override fun hashCode(): Int {
        var hash = id.hashCode()
        hash = 31 * hash + ok.hashCode()
        hash = 31 * hash + result.contentHashCode()
        hash = 31 * hash + error.hashCode()
        hash = 31 * hash + code.hashCode()
        hash = 31 * hash + event.hashCode()
        return hash
    }
}

@Serializable
internal data class DriverInfoReply(
    val backend: String,
    val platform: String,
    val supportsAudioOffload: Boolean,
    val supportsVideoShm: Boolean,
    val cacheDir: String? = null,
    val activeDecks: Int = 0,
)

@Serializable
internal data class DriverCacheStatsArg(
    val cacheName: String = "echo-media",
)

@Serializable
internal data class DriverCacheStatsReply(
    val supported: Boolean,
    val fileCount: Int = 0,
    val totalBytes: Long = 0L,
)

@Serializable
internal data class DriverClearCacheReply(
    val supported: Boolean,
    val deletedFiles: Int = 0,
    val freedBytes: Long = 0L,
)

@Serializable
internal data class DriverCapabilitiesDto(
    val audio: Boolean = true,
    val video: Boolean = true,
    val hls: Boolean = true,
    val dash: Boolean = false,
    val rawByteStream: Boolean = false,
    val customHeaders: Boolean = true,
    val maxVolume: Double = 1000.0,
    val prefersLargeAnalyzerFft: Boolean = false,
)

@Serializable
internal data class DriverCreateDeckArg(
    val requireHls: Boolean = false,
    val audioOnly: Boolean? = null,
    val enableCache: Boolean = true,
    val cacheName: String = "echo-media",
    val cacheMaxSizeMb: Int = 256,
    val cacheMaxTrackMb: Int = 48,
    val audioOffload: Boolean = false,
)

@Serializable
internal data class DriverCreateDeckReply(
    val deckId: String,
    val capabilities: DriverCapabilitiesDto,
)

@Serializable
internal data class DriverDeckIdArg(
    val deckId: String,
)

@Serializable
internal data class DriverDrmDto(
    val scheme: String,
    val licenseUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val keySystem: String? = null,
)

@Serializable
internal data class DriverSourceDto(
    val kind: String, // "http", "local", "merged"
    val uri: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val method: String? = null, // "GET", "POST", "HEAD", etc.
    val mimeType: String? = null,
    val format: String? = null, // "auto", "progressive", "hls", "dash"
    val drm: DriverDrmDto? = null,
    val audio: DriverSourceDto? = null,
    val video: DriverSourceDto? = null,
    val cacheable: Boolean = true,
)

@Serializable
internal data class DriverLoadArg(
    val deckId: String,
    val source: DriverSourceDto,
    val playWhenReady: Boolean = false,
    val uriOverride: String? = null,
)

@Serializable
internal data class DriverSeekArg(
    val deckId: String,
    val positionMs: Long,
)

@Serializable
internal data class DriverVolumeArg(
    val deckId: String,
    val volume: Double,
)

@Serializable
internal data class DriverMutedArg(
    val deckId: String,
    val muted: Boolean,
)

@Serializable
internal data class DriverSpeedArg(
    val deckId: String,
    val speed: Double,
)

@Serializable
internal data class DriverAudioOutputArg(
    val deckId: String,
    val deviceId: String? = null,
)

@Serializable
internal data class DriverAttachShmArg(
    val deckId: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val scale: String = "fit",
)

@Serializable
internal data class DriverShmHandleReply(
    val shmName: String,
    val sizeBytes: Int,
)

@Serializable
internal data class DriverAnalyzerArg(
    val deckId: String,
    val active: Boolean,
    val fftSize: Int = 1024,
    val updateRateHz: Int = 20,
    val smoothing: Float = 0f,
)

@Serializable
internal data class DriverBoolReply(
    val ok: Boolean,
)

@Serializable
internal data class DriverAudioFrameReply(
    val sampleRateHz: Int,
    val fftSize: Int,
    val frequencyResolutionHz: Float,
    val magnitudesDb: FloatArray,
    val peak: Float? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is DriverAudioFrameReply &&
                sampleRateHz == other.sampleRateHz &&
                fftSize == other.fftSize &&
                frequencyResolutionHz == other.frequencyResolutionHz &&
                magnitudesDb.contentEquals(other.magnitudesDb) &&
                peak == other.peak
            )

    override fun hashCode(): Int {
        var result = sampleRateHz
        result = 31 * result + fftSize
        result = 31 * result + frequencyResolutionHz.hashCode()
        result = 31 * result + magnitudesDb.contentHashCode()
        result = 31 * result + peak.hashCode()
        return result
    }
}

@Serializable
internal data class DriverAudioStreamInfoDto(
    val bitrateBps: Int? = null,
    val bitrateEstimated: Boolean = false,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val channelCount: Int? = null,
    val codec: String? = null,
    val mimeType: String? = null,
)

@Serializable
internal data class DriverDeckStateDto(
    val status: String = "Idle",
    val playWhenReady: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long? = null,
    val durationMs: Long? = null,
    val volume: Double = 100.0,
    val muted: Boolean = false,
    val speed: Double = 1.0,
    val seekable: Boolean = false,
    val uri: String? = null,
    val isLive: Boolean = false,
    val errorMessage: String? = null,
    val seekBlockedByBuffering: Boolean = false,
    val audioInfo: DriverAudioStreamInfoDto? = null,
    val estimatedBandwidthBps: Long? = null,
)

@Serializable
internal sealed interface DriverDeckEventDto {
    @Serializable
    @SerialName("dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent.MediaLoaded")
    data object MediaLoaded : DriverDeckEventDto

    @Serializable
    @SerialName("dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent.MediaEnded")
    data object MediaEnded : DriverDeckEventDto

    @Serializable
    @SerialName("dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent.Error")
    data class Error(
        val code: String,
        val message: String,
    ) : DriverDeckEventDto
}

@Serializable
internal data class DriverPollResultDto(
    val state: DriverDeckStateDto,
    val events: List<DriverDeckEventDto> = emptyList(),
)

@Serializable
internal data class DriverDeckPushDto(
    val deckId: String,
    val state: DriverDeckStateDto,
    val events: List<DriverDeckEventDto> = emptyList(),
)

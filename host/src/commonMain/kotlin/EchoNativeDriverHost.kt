@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoDriverArtifact
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.protocol.EchoCbor
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToByteArray

internal fun isEmptyOrNullCbor(bytes: ByteArray): Boolean =
    bytes.isEmpty() ||
        (bytes.size == 1 && (bytes[0] == 0xF6.toByte() || bytes[0] == 0xA0.toByte())) ||
        (bytes.size == 2 && bytes[0] == 0xBF.toByte() && bytes[1] == 0xFF.toByte())

@Serializable
private data class DirectDriverDeckIdArg(val deckId: String)

@Serializable
internal data class DirectDriverDrmDto(
    val scheme: String,
    val licenseUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val keySystem: String? = null,
)

@Serializable
internal data class DirectDriverSourceDto(
    val kind: String,
    val uri: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val method: String? = null,
    val mimeType: String? = null,
    val format: String? = null,
    val drm: DirectDriverDrmDto? = null,
    val audio: DirectDriverSourceDto? = null,
    val video: DirectDriverSourceDto? = null,
    val proxyUrl: String? = null,
    val cacheable: Boolean = true,
)

@Serializable
internal data class DirectDriverLoadArg(
    val deckId: String,
    val source: DirectDriverSourceDto,
    val playWhenReady: Boolean = false,
    val uriOverride: String? = null,
)

@Serializable
private data class DirectDriverSeekArg(val deckId: String, val positionMs: Long)

@Serializable
private data class DirectDriverVolumeArg(val deckId: String, val volume: Double)

@Serializable
private data class DirectDriverMutedArg(val deckId: String, val muted: Boolean)

@Serializable
private data class DirectDriverSpeedArg(val deckId: String, val speed: Double)

@Serializable
private data class DirectDriverAudioOutputArg(val deckId: String, val deviceId: String? = null)

internal fun EchoPlayerSource.toDirectDriverSource(): DirectDriverSourceDto = when (this) {
    is EchoPlayerSource.Http -> DirectDriverSourceDto(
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
            DirectDriverDrmDto(
                scheme = cfg.scheme,
                licenseUrl = cfg.licenseUrl,
                headers = cfg.headers,
                keySystem = cfg.keySystem,
            )
        },
        proxyUrl = proxyUrl,
    )
    is EchoPlayerSource.LocalFile -> DirectDriverSourceDto(
        kind = "local",
        uri = path,
        mimeType = mimeType,
    )
    is EchoPlayerSource.Merged -> DirectDriverSourceDto(
        kind = "merged",
        audio = audio.toDirectDriverSource(),
        video = video.toDirectDriverSource(),
    )
    is EchoPlayerSource.Raw -> DirectDriverSourceDto(
        kind = "http",
        uri = proxyUrl ?: error("Raw byte stream proxy URL unavailable"),
        mimeType = mimeType,
        format = "progressive",
        cacheable = false,
    )
}

/** Shared-memory video handle returned by a desktop native driver's direct fast path. */
@Serializable
public data class EchoDriverShmVideoHandle(
    public val shmName: String,
    public val sizeBytes: Int,
)

/** Live audio FFT frame returned by a native driver's direct fast path. */
@Serializable
public data class EchoDriverAudioFrame(
    public val sampleRateHz: Int,
    public val fftSize: Int,
    public val frequencyResolutionHz: Float,
    public val magnitudesDb: FloatArray,
    public val peak: Float? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EchoDriverAudioFrame &&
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

/**
 * Host-side runner for an optional platform native driver co-located inside a universal `.ewasm`
 * archive (`manifest.artifacts.drivers`).
 *
 * - **Control plane**: [call] executes binary CBOR RPC methods invoked from the extension's Wasm brain.
 * - **Direct data plane**: player fast-path methods bypass Wasm for high-rate deck state polling,
 *   SHM/Surface video attachment, and audio FFT analysis.
 */
public interface EchoNativeDriverHost : AutoCloseable {
    public val platformKey: String
    public val artifact: EchoDriverArtifact

    public suspend fun call(method: String, payload: ByteArray = ByteArray(0)): ByteArray

    public suspend fun loadDeckDirect(
        driverDeckId: String,
        source: EchoPlayerSource,
        playWhenReady: Boolean,
        uriOverride: String? = null,
    ): Boolean {
        call(
            method = "__player.load",
            payload = EchoCbor.encodeToByteArray(
                DirectDriverLoadArg(
                    deckId = driverDeckId,
                    source = source.toDirectDriverSource(),
                    playWhenReady = playWhenReady,
                    uriOverride = uriOverride,
                ),
            ),
        )
        return true
    }

    public suspend fun playDeckDirect(driverDeckId: String): Boolean {
        call("__player.play", EchoCbor.encodeToByteArray(DirectDriverDeckIdArg(driverDeckId)))
        return true
    }

    public suspend fun pauseDeckDirect(driverDeckId: String): Boolean {
        call("__player.pause", EchoCbor.encodeToByteArray(DirectDriverDeckIdArg(driverDeckId)))
        return true
    }

    public suspend fun stopDeckDirect(driverDeckId: String): Boolean {
        call("__player.stop", EchoCbor.encodeToByteArray(DirectDriverDeckIdArg(driverDeckId)))
        return true
    }

    public suspend fun seekDeckDirect(driverDeckId: String, positionMs: Long): Boolean {
        call("__player.seekTo", EchoCbor.encodeToByteArray(DirectDriverSeekArg(driverDeckId, positionMs)))
        return true
    }

    public suspend fun setDeckVolumeDirect(driverDeckId: String, volume: Double): Boolean {
        call("__player.setVolume", EchoCbor.encodeToByteArray(DirectDriverVolumeArg(driverDeckId, volume)))
        return true
    }

    public suspend fun setDeckMutedDirect(driverDeckId: String, muted: Boolean): Boolean {
        call("__player.setMuted", EchoCbor.encodeToByteArray(DirectDriverMutedArg(driverDeckId, muted)))
        return true
    }

    public suspend fun setDeckSpeedDirect(driverDeckId: String, speed: Double): Boolean {
        call("__player.setSpeed", EchoCbor.encodeToByteArray(DirectDriverSpeedArg(driverDeckId, speed)))
        return true
    }

    public suspend fun setDeckAudioOutputDirect(driverDeckId: String, deviceId: String?): Boolean {
        call(
            "__player.setAudioOutput",
            EchoCbor.encodeToByteArray(DirectDriverAudioOutputArg(driverDeckId, deviceId)),
        )
        return true
    }

    public suspend fun closeDeckDirect(driverDeckId: String): Boolean {
        call("__player.closeDeck", EchoCbor.encodeToByteArray(DirectDriverDeckIdArg(driverDeckId)))
        return true
    }

    public suspend fun pollDeckStateDirect(driverDeckId: String): EchoPlayerDeckPollResult? = null

    /**
     * Event-driven stream of deck state and event updates pushed by the native driver, or `null`
     * when this driver only supports pull-based [pollDeckStateDirect].
     */
    public fun observeDeckUpdatesDirect(driverDeckId: String): Flow<EchoPlayerDeckPollResult>? = null

    public suspend fun attachVideoShmDirect(
        driverDeckId: String,
        maxWidth: Int,
        maxHeight: Int,
        scale: String,
    ): EchoDriverShmVideoHandle? = null

    public suspend fun detachVideoShmDirect(driverDeckId: String): Unit = Unit

    public suspend fun setAudioAnalyzerActiveDirect(
        driverDeckId: String,
        active: Boolean,
        fftSize: Int = 1024,
        updateRateHz: Int = 20,
        smoothing: Float = 0f,
    ): Boolean = false

    public suspend fun pollAudioAnalyzerFrameDirect(driverDeckId: String): EchoDriverAudioFrame? = null

    public fun attachNativeVideoSurface(
        driverDeckId: String,
        surface: Any?,
        scale: String = "fit",
    ): Boolean = false

    public suspend fun closeAsync() {
        close()
    }
}

/** Ordered list of driver platform keys supported on the current host OS/architecture. */
public expect fun currentDriverPlatformKeys(): List<String>

/**
 * Computes a compact stage cache marker from [artifact]'s declared SHA-256 digests (and its
 * `extraFiles`), avoiding re-hashing multi-MB driver binaries when digests are already known.
 */
internal fun buildDriverStageMarker(
    artifact: EchoDriverArtifact,
    files: Map<String, ByteArray>,
    cleanMain: String,
): String {
    val mainSha = artifact.sha256.trim().lowercase().ifEmpty {
        files[cleanMain]?.let(::sha256Hex).orEmpty()
    }
    if (artifact.extraFiles.isEmpty()) return mainSha
    val combined = buildString {
        append(mainSha)
        for ([rawPath, sha] in artifact.extraFiles.entries.sortedBy { it.key }) {
            val clean = normalizeArchiveEntryPath(rawPath) ?: rawPath
            val extraSha = sha.trim().lowercase().ifEmpty {
                files[clean]?.let(::sha256Hex).orEmpty()
            }
            append('\n')
            append(clean)
            append('=')
            append(extraSha)
        }
    }
    return sha256Hex(combined.encodeToByteArray())
}

/**
 * Instantiates a platform-appropriate [EchoNativeDriverHost] for [archive] and [entry], or returns
 * `null` if no compatible driver is bundled for the current platform.
 */
public expect fun createPlatformNativeDriverHost(
    archive: EchoPackageArchive,
    entry: EchoExtensionEntry,
    cacheBaseDir: String? = null,
): EchoNativeDriverHost?

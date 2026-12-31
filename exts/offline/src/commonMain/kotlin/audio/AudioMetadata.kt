package dev.brahmkshatriya.echo.offline.audio

import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.PartialDate
import dev.brahmkshatriya.echo.models.ReplayGain
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Versioned provenance metadata embedded inside downloaded audio files so Echo's Offline
 * extension can identify which extension a local track came from and jump back to it.
 *
 * Stored as compact JSON inside:
 * - ID3v2: `TXXX` with description [ECHO_ORIGIN_TAG_KEY] (`"ECHO_ORIGIN"`)
 * - FLAC / Ogg / Opus: Vorbis comment [ECHO_ORIGIN_TAG_KEY] (`"ECHO_ORIGIN"`)
 * - MP4 / M4A: freeform atom `----` with mean [ECHO_ORIGIN_MP4_MEAN] and name [ECHO_ORIGIN_MP4_NAME]
 */
@Serializable
data class EchoOriginMetadata(
    @SerialName("v")
    val version: Int = CURRENT_VERSION,
    @SerialName("ext")
    val extensionId: String,
    @SerialName("extName")
    val extensionName: String? = null,
    @SerialName("trackId")
    val trackId: String? = null,
    @SerialName("albumId")
    val albumId: String? = null,
    @SerialName("albumTitle")
    val albumTitle: String? = null,
    @SerialName("artists")
    val artists: List<OriginArtist> = emptyList(),
    @SerialName("url")
    val url: String? = null,
) {
    @Serializable
    data class OriginArtist(
        val id: String,
        val name: String,
    )

    fun encode(): String = OriginJson.encodeToString(serializer(), this)

    companion object {
        const val CURRENT_VERSION: Int = 1
        const val ECHO_ORIGIN_TAG_KEY: String = "ECHO_ORIGIN"
        const val ECHO_ORIGIN_MP4_MEAN: String = "dev.brahmkshatriya.echo"
        const val ECHO_ORIGIN_MP4_NAME: String = "origin"

        private val OriginJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

        fun decodeOrNull(raw: String?): EchoOriginMetadata? {
            val trimmed = raw?.trim()?.takeIf { it.startsWith("{") } ?: return null
            return runCatching { OriginJson.decodeFromString(serializer(), trimmed) }
                .getOrNull()
                ?.takeIf { it.extensionId.isNotBlank() }
        }
    }
}

/**
 * Lazy reference to embedded artwork inside an audio file so full image bytes are only loaded
 * when extracting cover art into Echo's deduplicated artwork cache.
 */
data class EmbeddedArtworkRef(
    val offset: Long = -1L,
    val length: Int = 0,
    val mimeType: String? = null,
    val inlineBytes: ByteArray? = null,
) {
    val isValid: Boolean
        get() = (inlineBytes != null && inlineBytes.isNotEmpty()) || (offset >= 0L && length > 0)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EmbeddedArtworkRef &&
                offset == other.offset &&
                length == other.length &&
                mimeType == other.mimeType &&
                (inlineBytes?.contentEquals(other.inlineBytes) ?: (other.inlineBytes == null))
            )

    override fun hashCode(): Int {
        var result = offset.hashCode()
        result = 31 * result + length
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + (inlineBytes?.contentHashCode() ?: 0)
        return result
    }
}

data class ExtractedArtwork(
    val bytes: ByteArray,
    val mimeType: String,
    val contentHash: String,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is ExtractedArtwork &&
                mimeType == other.mimeType &&
                contentHash == other.contentHash &&
                bytes.contentEquals(other.bytes)
            )

    override fun hashCode(): Int {
        var result = contentHash.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

data class AudioMetadata(
    val title: String? = null,
    val artists: List<String> = emptyList(),
    val album: String? = null,
    val albumArtists: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val releaseDate: PartialDate? = null,
    val durationMs: Long? = null,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val channels: Int? = null,
    val codec: String? = null,
    val mimeType: String? = null,
    val replayGain: ReplayGain? = null,
    val embeddedLyrics: Lyrics.Content? = null,
    val chapters: List<Chapter> = emptyList(),
    val artwork: EmbeddedArtworkRef? = null,
    val origin: EchoOriginMetadata? = null,
    val titleFromFilename: Boolean = false,
)

internal class MutableAudioMetadata {
    var title: String? = null
    val artists: MutableList<String> = mutableListOf()
    var album: String? = null
    val albumArtists: MutableList<String> = mutableListOf()
    val genres: MutableList<String> = mutableListOf()
    var trackNumber: Int? = null
    var discNumber: Int? = null
    var year: Int? = null
    var releaseDate: PartialDate? = null
    var durationMs: Long? = null
    var bitrateKbps: Int? = null
    var sampleRateHz: Int? = null
    var bitDepth: Int? = null
    var channels: Int? = null
    var codec: String? = null
    var mimeType: String? = null
    var trackGainDb: Double? = null
    var trackPeak: Double? = null
    var albumGainDb: Double? = null
    var albumPeak: Double? = null
    var embeddedLyrics: Lyrics.Content? = null
    val chapters: MutableList<Chapter> = mutableListOf()
    var artwork: EmbeddedArtworkRef? = null
    var artworkIsFrontCover: Boolean = false
    var origin: EchoOriginMetadata? = null
    var titleFromFilename: Boolean = false

    fun offerArtwork(ref: EmbeddedArtworkRef, pictureType: Int = -1) {
        val isFront = pictureType == PICTURE_TYPE_FRONT_COVER
        if (artwork == null || (isFront && !artworkIsFrontCover)) {
            artwork = ref
            if (isFront) artworkIsFrontCover = true
        }
    }

    companion object {
        const val PICTURE_TYPE_FRONT_COVER: Int = 3
    }

    fun setDateText(raw: String?) {
        val parsed = parsePartialDate(raw) ?: return
        if (releaseDate == null) releaseDate = parsed
        if (year == null) year = parsed.year
    }

    fun applyReplayGainTag(rawKey: String, rawValue: String) {
        val key = rawKey.trim().uppercase()
        when (key) {
            "REPLAYGAIN_TRACK_GAIN" -> parseGainDb(rawValue)?.let { trackGainDb = it }
            "REPLAYGAIN_TRACK_PEAK" -> parsePeak(rawValue)?.let { trackPeak = it }
            "REPLAYGAIN_ALBUM_GAIN" -> parseGainDb(rawValue)?.let { albumGainDb = it }
            "REPLAYGAIN_ALBUM_PEAK" -> parsePeak(rawValue)?.let { albumPeak = it }
            "R128_TRACK_GAIN" -> parseR128GainDb(rawValue)?.let { trackGainDb = it }
            "R128_ALBUM_GAIN" -> parseR128GainDb(rawValue)?.let { albumGainDb = it }
        }
    }

    fun build(): AudioMetadata {
        val rg = ReplayGain(
            trackGainDb = trackGainDb,
            trackPeak = trackPeak,
            albumGainDb = albumGainDb,
            albumPeak = albumPeak,
        ).takeUnless { it.isEmpty }
        return AudioMetadata(
            title = title?.trim()?.takeIf { it.isNotEmpty() },
            artists = artists.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            album = album?.trim()?.takeIf { it.isNotEmpty() },
            albumArtists = albumArtists.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            genres = genres.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            trackNumber = trackNumber?.takeIf { it > 0 },
            discNumber = discNumber?.takeIf { it > 0 },
            year = year ?: releaseDate?.year,
            releaseDate = releaseDate ?: year?.let { PartialDate(it) },
            durationMs = durationMs?.takeIf { it > 0L },
            bitrateKbps = bitrateKbps?.takeIf { it > 0 },
            sampleRateHz = sampleRateHz?.takeIf { it > 0 },
            bitDepth = bitDepth?.takeIf { it > 0 },
            channels = channels?.takeIf { it > 0 },
            codec = codec,
            mimeType = mimeType,
            replayGain = rg,
            embeddedLyrics = embeddedLyrics,
            chapters = chapters.sortedBy { it.startMs },
            artwork = artwork?.takeIf { it.isValid },
            origin = origin,
            titleFromFilename = titleFromFilename,
        )
    }
}

internal fun parseIndexFraction(raw: String?): Int? {
    val head = raw?.trim()?.substringBefore('/')?.trim() ?: return null
    return head.toIntOrNull()?.takeIf { it > 0 }
}

internal fun parsePartialDate(raw: String?): PartialDate? {
    val text = raw?.trim()?.takeIf { it.length >= 4 } ?: return null
    val year = text.substring(0, 4).toIntOrNull()?.takeIf { it in 1000..2999 } ?: return null
    if (text.length >= 7 && (text[4] == '-' || text[4] == '/')) {
        val month = text.substring(5, 7).toIntOrNull()?.takeIf { it in 1..12 }
        if (month != null) {
            val day = if (text.length >= 10 && (text[7] == '-' || text[7] == '/')) {
                text.substring(8, 10).toIntOrNull()?.takeIf { it in 1..31 }
            } else {
                null
            }
            return PartialDate(year = year, month = month, day = day)
        }
    }
    return PartialDate(year = year)
}

internal fun parseGainDb(raw: String): Double? {
    val cleaned = raw.trim()
        .removeSuffix("dB")
        .removeSuffix("DB")
        .removeSuffix("db")
        .trim()
        .replace(',', '.')
    return cleaned.toDoubleOrNull()?.takeIf { it.isFinite() && it in -60.0..60.0 }
}

internal fun parsePeak(raw: String): Double? {
    val cleaned = raw.trim().replace(',', '.')
    return cleaned.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 && it <= 16.0 }
}

/**
 * Opus `R128_*_GAIN` stores signed Q7.8 fixed-point dB relative to -23 LUFS.
 * Converting to ReplayGain 2.0 (-18 LUFS) adds +5.0 dB so the player has one uniform scale.
 */
internal fun parseR128GainDb(raw: String, opusHeaderOutputGainQ78: Int = 0): Double? {
    val q78 = raw.trim().toIntOrNull() ?: return null
    val db = (q78 + opusHeaderOutputGainQ78) / 256.0 + 5.0
    return db.takeIf { it.isFinite() && it in -60.0..60.0 }
}

internal fun detectImageMimeTypeOrNull(bytes: ByteArray): String? {
    if (bytes.size < 4) return null
    if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) {
        return "image/png"
    }
    if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
        return "image/jpeg"
    }
    if (bytes.size >= 12 && bytes.ascii(0, 4) == "RIFF" && bytes.ascii(8, 4) == "WEBP") {
        return "image/webp"
    }
    if (bytes.ascii(0, 3) == "GIF") {
        return "image/gif"
    }
    return null
}

internal fun detectImageMimeType(bytes: ByteArray, hint: String? = null): String {
    detectImageMimeTypeOrNull(bytes)?.let { return it }
    val cleanedHint = hint?.trim()?.lowercase()?.takeIf { it.startsWith("image/") }
    return cleanedHint ?: "image/jpeg"
}

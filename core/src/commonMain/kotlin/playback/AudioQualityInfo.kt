package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.models.StreamMedia
import kotlin.math.abs

private const val BITRATE_BPS_THRESHOLD = 32_000
private const val MAX_KBPS_BEFORE_OVERFLOW = Int.MAX_VALUE / 1_000
private const val LIVE_BITRATE_DIVERGENCE_RATIO = 0.15

/**
 * Normalizes a bitrate that may be expressed either in kbps (e.g. `128`, `320`, `1411`, `9216`,
 * `18432` for 24-bit/384kHz stereo PCM) or bps (e.g. `128000`, `320000`) into canonical
 * bits-per-second (`bps`).
 */
fun normalizeBitrateToBps(raw: Int?): Int? {
    val value = raw?.takeIf { it > 0 } ?: return null
    if (value >= BITRATE_BPS_THRESHOLD) return value
    return if (value <= MAX_KBPS_BEFORE_OVERFLOW) value * 1_000 else Int.MAX_VALUE
}

fun isLosslessAudioCodec(codec: String?, mimeType: String? = null): Boolean {
    val name = (codec?.takeIf { it.isNotBlank() } ?: resolveAudioCodecNameOrNull(mimeType, null, null))
        ?.uppercase()
        ?: return false
    return name == "FLAC" ||
        name == "ALAC" ||
        name == "WAV" ||
        name == "PCM" ||
        name == "AIFF" ||
        name == "APE" ||
        name == "WAVPACK" ||
        name == "TRUEHD" ||
        name == "MLP" ||
        name == "DSD"
}

fun resolveAudioCodecName(
    mimeType: String? = null,
    codec: String? = null,
    uri: String? = null,
): String = resolveAudioCodecNameOrNull(mimeType, codec, uri) ?: "Audio"

fun resolveAudioCodecNameOrNull(
    mimeType: String? = null,
    codec: String? = null,
    uri: String? = null,
): String? {
    val tag = codec?.trim()?.lowercase().orEmpty()
    if (tag.isNotEmpty() && tag != "audio") {
        codecFromToken(tag)?.let { return it }
    }
    val mime = mimeType?.trim()?.lowercase().orEmpty()
    if (mime.isNotEmpty()) {
        val codecsParam = mime.substringAfter("codecs=", "").substringBefore(';').trim('"', '\'', ' ')
        if (codecsParam.isNotEmpty()) {
            codecFromToken(codecsParam)?.let { return it }
        }
        val baseMime = mime.substringBefore(';').trim()
        if (!isManifestMime(baseMime)) {
            codecFromMime(baseMime)?.let { return it }
        }
    }
    if (!uri.isNullOrBlank()) {
        val ext = uri.substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('/')
            .substringAfterLast('.', "")
            .lowercase()
        codecFromAudioExtension(ext)?.let { return it }
    }
    return null
}

fun formatBitrateKbps(bitrateBps: Int, estimated: Boolean = false): String {
    val kbps = ((bitrateBps.toLong() + 500L) / 1_000L).coerceAtLeast(1L)
    return if (estimated) "~$kbps kbps" else "$kbps kbps"
}

fun formatSampleRateKHz(sampleRateHz: Int): String {
    val whole = sampleRateHz / 1_000
    val remainder = sampleRateHz % 1_000
    if (remainder == 0) return "$whole kHz"
    val tenths = (remainder + 50) / 100
    return if (tenths == 10) "${whole + 1} kHz" else "$whole.$tenths kHz"
}

@Immutable
data class ResolvedAudioQualityInfo(
    val codec: String,
    val bitrateBps: Int?,
    val bitrateEstimated: Boolean,
    val sampleRateHz: Int?,
    val bitDepth: Int?,
    val channelCount: Int?,
    val hasReplayGain: Boolean,
    val protocolTag: String?,
) {
    val bitrateLabel: String?
        get() = bitrateBps?.takeIf { it > 0 }?.let { formatBitrateKbps(it, bitrateEstimated) }

    val bitDepthLabel: String?
        get() = bitDepth?.takeIf { it > 0 }?.let { "$it-bit" }

    val sampleRateLabel: String?
        get() = sampleRateHz?.takeIf { it >= 1_000 }?.let(::formatSampleRateKHz)

    fun pillLabel(): String = when {
        bitDepthLabel != null && bitrateLabel != null -> "$bitDepthLabel · $bitrateLabel"
        bitrateLabel != null -> bitrateLabel!!
        bitDepthLabel != null -> bitDepthLabel!!
        else -> codec
    }

    fun headerBadges(isAutoManaged: Boolean): List<String> = buildList {
        if (codec.isNotBlank() && codec != "Audio") add(codec)
        bitDepthLabel?.let(::add)
        bitrateLabel?.let(::add)
        sampleRateLabel?.let(::add)
        if (isAutoManaged) add("Auto")
        if (hasReplayGain) add("ReplayGain")
    }

    fun optionSubtitle(): String = listOfNotNull(
        codec.takeIf { it.isNotBlank() && it != "Audio" },
        bitDepthLabel,
        bitrateLabel,
        sampleRateLabel,
        protocolTag,
    ).joinToString(" · ")
}

fun resolveAudioQualityInfo(
    quality: MediaQuality,
    liveInfo: PlayerAudioStreamInfo? = null,
    allowGuesstimate: Boolean = true,
): ResolvedAudioQualityInfo {
    val liveCodec = liveInfo?.let { resolveAudioCodecNameOrNull(it.mimeType, it.codec, null) }
    val metaCodec = resolveAudioCodecNameOrNull(quality.mimeType, codecFromLabelHint(quality.label), quality.uri)
    val codec = liveCodec ?: metaCodec ?: "Audio"
    val sampleRate = liveInfo?.sampleRateHz?.takeIf { it >= 1_000 }
        ?: quality.sampleRate?.takeIf { it >= 1_000 }
    val channels = liveInfo?.channelCount?.takeIf { it > 0 }
    val lossless = isLosslessAudioCodec(codec, liveInfo?.mimeType ?: quality.mimeType)
    val bitDepth = if (lossless) {
        liveInfo?.bitDepth?.takeIf { it > 0 } ?: quality.bitDepth?.takeIf { it > 0 }
    } else {
        null
    }

    val canGuesstimate = allowGuesstimate &&
        (quality.isResolved || liveInfo != null || quality.uri.isNotBlank() || quality.source != null)
    val [bitrateBps, bitrateEstimated] = resolveEffectiveBitrate(
        codec = codec,
        mimeType = liveInfo?.mimeType ?: quality.mimeType,
        metadataBitrateBps = normalizeBitrateToBps(quality.bitrate),
        metadataEstimated = quality.bitrateEstimated,
        liveInfo = liveInfo,
        sampleRateHz = sampleRate,
        bitDepth = bitDepth,
        channelCount = channels,
        allowGuesstimate = canGuesstimate,
    )

    val protocolTag = detectProtocolTag(quality)

    return ResolvedAudioQualityInfo(
        codec = codec,
        bitrateBps = bitrateBps,
        bitrateEstimated = bitrateEstimated,
        sampleRateHz = sampleRate,
        bitDepth = bitDepth,
        channelCount = channels,
        hasReplayGain = quality.replayGain != null || quality.source?.replayGain != null,
        protocolTag = protocolTag,
    )
}

fun estimateBitrateForCandidateBps(
    bitrate: Int?,
    mimeType: String?,
    label: String?,
    sampleRateHz: Int?,
    bitDepth: Int?,
    uri: String? = null,
): Int {
    normalizeBitrateToBps(bitrate)?.let { return it }
    val codec = resolveAudioCodecNameOrNull(mimeType, codecFromLabelHint(label), uri) ?: "Audio"
    return guesstimateBitrateBps(
        codec = codec,
        mimeType = mimeType,
        sampleRateHz = sampleRateHz,
        bitDepth = bitDepth,
        channelCount = null,
    )?.first ?: 128_000
}

private fun resolveEffectiveBitrate(
    codec: String,
    mimeType: String?,
    metadataBitrateBps: Int?,
    metadataEstimated: Boolean,
    liveInfo: PlayerAudioStreamInfo?,
    sampleRateHz: Int?,
    bitDepth: Int?,
    channelCount: Int?,
    allowGuesstimate: Boolean,
): Pair<Int?, Boolean> {
    val liveBps = liveInfo?.bitrateBps?.takeIf { it > 0 }
    val liveEstimated = liveInfo?.bitrateEstimated == true

    // 1. Exact live decoder/container bitrate always wins.
    if (liveBps != null && !liveEstimated) {
        return liveBps to false
    }

    // 2. Measured live bitrate (HLS segment bytes / duration, or file length / duration).
    if (liveBps != null) {
        if (metadataBitrateBps == null || metadataEstimated) {
            return liveBps to true
        }
        val diffRatio = abs(liveBps - metadataBitrateBps).toDouble() / metadataBitrateBps.toDouble()
        // Keep clean nominal extension bitrate when within +/-15% of measured bytes;
        // trust real measured bitrate when extension metadata diverges significantly.
        return if (diffRatio <= LIVE_BITRATE_DIVERGENCE_RATIO) {
            metadataBitrateBps to false
        } else {
            liveBps to true
        }
    }

    // 3. Extension / tag metadata bitrate.
    if (metadataBitrateBps != null) {
        return metadataBitrateBps to metadataEstimated
    }

    // 4. Guesstimate when metadata and live measurements are unavailable.
    if (!allowGuesstimate) return null to false
    val guessed = guesstimateBitrateBps(
        codec = codec,
        mimeType = mimeType,
        sampleRateHz = sampleRateHz,
        bitDepth = bitDepth,
        channelCount = channelCount,
    )
    return guessed?.let { it.first to it.second } ?: (null to false)
}

internal fun guesstimateBitrateBps(
    codec: String,
    mimeType: String?,
    sampleRateHz: Int?,
    bitDepth: Int?,
    channelCount: Int?,
): Pair<Int, Boolean>? {
    val upper = codec.uppercase()
    if (upper == "WAV" || upper == "PCM" || upper == "AIFF") {
        val exactKnown = sampleRateHz != null && bitDepth != null && channelCount != null
        val sr = sampleRateHz ?: 44_100
        val bd = bitDepth ?: 16
        val ch = channelCount ?: 2
        val bps = (sr.toLong() * bd.toLong() * ch.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return bps to !exactKnown
    }
    if (isLosslessAudioCodec(upper, mimeType)) {
        val sr = sampleRateHz ?: 44_100
        val bd = bitDepth ?: 16
        val ch = channelCount ?: 2
        val bps = (sr.toLong() * bd.toLong() * ch.toLong() * 60L / 100L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        return bps to true
    }
    val typical = when (upper) {
        "OPUS" -> 96_000
        "AAC" -> 128_000
        "MP3" -> 128_000
        "VORBIS", "OGG" -> 160_000
        "AC-3" -> 384_000
        "E-AC-3" -> 256_000
        "AC-4" -> 256_000
        "WMA" -> 128_000
        else -> 128_000
    }
    return typical to true
}

private fun detectProtocolTag(quality: MediaQuality): String? {
    val httpSource = when (val src = quality.source) {
        is PlayableSource.Http -> src
        is PlayableSource.Merged -> src.audio as? PlayableSource.Http
        else -> null
    }
    return when {
        httpSource?.format == StreamMedia.Http.Format.Hls -> "HLS"
        httpSource?.format == StreamMedia.Http.Format.Dash -> "DASH"
        quality.uri.contains(".m3u8", ignoreCase = true) -> "HLS"
        quality.uri.contains(".mpd", ignoreCase = true) -> "DASH"
        quality.label.contains("HLS", ignoreCase = true) -> "HLS"
        quality.label.contains("DASH", ignoreCase = true) -> "DASH"
        else -> null
    }
}

private fun codecFromLabelHint(label: String?): String? {
    if (label.isNullOrBlank()) return null
    val lower = label.lowercase()
    return when {
        containsCodecWord(lower, "flac") -> "FLAC"
        containsCodecWord(lower, "alac") -> "ALAC"
        containsCodecWord(lower, "opus") -> "Opus"
        containsCodecWord(lower, "vorbis") -> "Vorbis"
        containsCodecWord(lower, "mp3") -> "MP3"
        containsCodecWord(lower, "aac") -> "AAC"
        containsCodecWord(lower, "wav") || containsCodecWord(lower, "pcm") -> "WAV"
        containsCodecWord(lower, "aiff") -> "AIFF"
        containsCodecWord(lower, "ogg") -> "OGG"
        else -> null
    }
}

private fun containsCodecWord(text: String, word: String): Boolean {
    var start = text.indexOf(word)
    while (start >= 0) {
        val beforeOk = start == 0 || !text[start - 1].isLetterOrDigit()
        val end = start + word.length
        val afterOk = end == text.length || !text[end].isLetterOrDigit()
        if (beforeOk && afterOk) return true
        start = text.indexOf(word, start + 1)
    }
    return false
}

internal fun isManifestMime(mimeType: String): Boolean {
    val baseMime = mimeType.substringBefore(';').trim().lowercase()
    return baseMime == "application/x-mpegurl" ||
        baseMime == "application/vnd.apple.mpegurl" ||
        baseMime == "audio/mpegurl" ||
        baseMime == "audio/x-mpegurl" ||
        baseMime == "application/dash+xml"
}

private fun codecFromToken(token: String): String? = when {
    token.contains("flac") -> "FLAC"
    token.contains("alac") -> "ALAC"
    token.contains("opus") -> "Opus"
    token.contains("vorbis") -> "Vorbis"
    token.contains("mp4a.6b") || token.contains("mp4a.69") || token.contains("mp3") -> "MP3"
    token.contains("mp4a.40") || token.contains("aac") -> "AAC"
    token.contains("ac-4") || token.contains("ac4") -> "AC-4"
    token.contains("ec-3") || token.contains("eac3") || token.contains("e-ac-3") -> "E-AC-3"
    token.contains("ac-3") || token.contains("ac3") -> "AC-3"
    token.contains("truehd") || token.contains("mlpa") -> "TrueHD"
    token.contains("wavpack") -> "WavPack"
    token.contains("monkey") || token == "ape" -> "APE"
    token.contains("aiff") -> "AIFF"
    token.contains("pcm") || token.contains("wav") || token.contains("lpcm") -> "WAV"
    token.contains("wma") -> "WMA"
    token == "ogg" -> "OGG"
    else -> null
}

private fun codecFromMime(baseMime: String): String? = when (baseMime) {
    "audio/flac", "audio/x-flac" -> "FLAC"
    "audio/alac" -> "ALAC"
    "audio/opus" -> "Opus"
    "audio/vorbis" -> "Vorbis"
    "audio/mpeg", "audio/mp3", "audio/mpeg-l3" -> "MP3"
    "audio/mp4a-latm", "audio/aac", "audio/x-aac" -> "AAC"
    "audio/ogg" -> "OGG"
    "audio/raw", "audio/wav", "audio/x-wav", "audio/wave", "audio/l16", "audio/l24" -> "WAV"
    "audio/aiff", "audio/x-aiff" -> "AIFF"
    "audio/ac3" -> "AC-3"
    "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
    "audio/ac4" -> "AC-4"
    "audio/true-hd" -> "TrueHD"
    "audio/x-ape" -> "APE"
    "audio/x-wavpack" -> "WavPack"
    "audio/x-ms-wma" -> "WMA"
    "audio/webm" -> "Opus"
    else -> null
}

private fun codecFromAudioExtension(ext: String): String? = when (ext) {
    "flac" -> "FLAC"
    "alac" -> "ALAC"
    "opus" -> "Opus"
    "ogg", "oga" -> "Vorbis"
    "mp3" -> "MP3"
    "aac" -> "AAC"
    "wav" -> "WAV"
    "aif", "aiff" -> "AIFF"
    "ape" -> "APE"
    "wv" -> "WavPack"
    "wma" -> "WMA"
    else -> null
}

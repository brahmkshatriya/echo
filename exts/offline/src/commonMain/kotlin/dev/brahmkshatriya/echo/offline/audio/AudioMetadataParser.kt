package dev.brahmkshatriya.echo.offline.audio

/**
 * Unified pure-Kotlin entry point for parsing audio metadata, ReplayGain tags, chapters,
 * embedded lyrics, lazy artwork references, and embedded Echo provenance metadata.
 */
object AudioMetadataParser {
    private const val MAX_ARTWORK_EXTRACT_BYTES = 16 * 1024 * 1024
    private val leadingTrackNumberRegex = Regex("""^(\d{1,3})\s*[-._)]\s*(.+)$""")

    val SupportedAudioExtensions: Set<String> = setOf(
        "mp3", "flac", "ogg", "oga", "opus", "m4a", "m4b", "mp4", "aac", "alac", "wav",
        "aif", "aiff", "aifc", "webm", "mka",
    )

    fun isSupportedAudioFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in SupportedAudioExtensions
    }

    fun mimeTypeForExtension(ext: String): String? = when (ext.lowercase()) {
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "ogg", "oga" -> "audio/ogg"
        "opus" -> "audio/opus"
        "m4a", "m4b", "mp4", "alac" -> "audio/mp4"
        "aac" -> "audio/aac"
        "wav" -> "audio/wav"
        "aif", "aiff", "aifc" -> "audio/aiff"
        "webm" -> "audio/webm"
        "mka" -> "audio/x-matroska"
        else -> null
    }

    suspend fun parse(
        source: RandomAccessSource,
        fileName: String,
        mimeTypeHint: String? = null,
    ): AudioMetadata {
        val out = MutableAudioMetadata()
        val magic = source.readAt(0L, 12)
        val ext = fileName.substringAfterLast('.', "").lowercase()

        when {
            magic.size >= 4 && magic.ascii(0, 4) == "fLaC" -> {
                FlacAndOggParser.parseFlac(source, out)
            }
            magic.size >= 4 && magic.ascii(0, 4) == "OggS" -> {
                FlacAndOggParser.parseOgg(source, out)
            }
            magic.size >= 8 && magic.ascii(4, 4) == "ftyp" -> {
                Mp4AndWavParser.parseMp4(source, out)
            }
            magic.size >= 12 && magic.ascii(0, 4) == "RIFF" && magic.ascii(8, 4) == "WAVE" -> {
                Mp4AndWavParser.parseWav(source, out)
            }
            magic.size >= 12 && magic.ascii(0, 4) == "FORM" &&
                (magic.ascii(8, 4) == "AIFF" || magic.ascii(8, 4) == "AIFC") -> {
                AiffAndMatroskaParser.parseAiff(source, out)
            }
            magic.size >= 4 &&
                magic.u8(0) == 0x1A && magic.u8(1) == 0x45 && magic.u8(2) == 0xDF && magic.u8(3) == 0xA3 -> {
                AiffAndMatroskaParser.parseMatroska(source, fileName, out)
            }
            magic.size >= 3 && magic.ascii(0, 3) == "ID3" -> {
                parseId3PrefixedFile(source, magic, out)
            }
            ext == "mp3" || (magic.size >= 2 && magic.u8(0) == 0xFF && (magic.u8(1) and 0xE0) == 0xE0) -> {
                Id3Parser.parseMp3(source, out)
            }
            ext == "flac" -> FlacAndOggParser.parseFlac(source, out)
            ext == "ogg" || ext == "oga" || ext == "opus" -> FlacAndOggParser.parseOgg(source, out)
            ext == "m4a" || ext == "m4b" || ext == "mp4" || ext == "alac" -> Mp4AndWavParser.parseMp4(source, out)
            ext == "wav" -> Mp4AndWavParser.parseWav(source, out)
            ext == "aif" || ext == "aiff" || ext == "aifc" -> AiffAndMatroskaParser.parseAiff(source, out)
            ext == "webm" || ext == "mka" -> AiffAndMatroskaParser.parseMatroska(source, fileName, out)
        }

        if (out.mimeType == null) {
            out.mimeType = mimeTypeHint?.takeIf { it.startsWith("audio/") } ?: mimeTypeForExtension(ext)
        }
        applyFilenameFallback(fileName, out)
        return out.build()
    }

    /** Extracts embedded artwork bytes and computes a content hash for cache deduplication. */
    suspend fun extractArtwork(
        source: RandomAccessSource,
        ref: EmbeddedArtworkRef,
    ): ExtractedArtwork? {
        if (!ref.isValid) return null
        val bytes = ref.inlineBytes ?: run {
            if (ref.length <= 0 || ref.length > MAX_ARTWORK_EXTRACT_BYTES) return null
            source.readAt(ref.offset, ref.length)
        }
        if (bytes.size < 16) return null
        val mime = detectImageMimeType(bytes, ref.mimeType)
        val hash = "${fnv1a64Hex(bytes)}_${bytes.size}"
        return ExtractedArtwork(bytes = bytes, mimeType = mime, contentHash = hash)
    }

    private suspend fun parseId3PrefixedFile(
        source: RandomAccessSource,
        magic: ByteArray,
        out: MutableAudioMetadata,
    ) {
        val id3End = Id3Parser.id3v2TagTotalSize(magic)
        if (id3End > 0L) {
            val afterId3 = source.readAt(id3End, 4)
            if (afterId3.size >= 4 && afterId3.ascii(0, 4) == "fLaC") {
                FlacAndOggParser.parseFlac(source, out, flacOffset = id3End)
                val id3Fallback = MutableAudioMetadata()
                Id3Parser.parseId3v2Chunk(source, 0L, id3Fallback)
                mergeMissingMetadata(out, id3Fallback)
                return
            }
        }
        Id3Parser.parseMp3(source, out)
    }

    private fun mergeMissingMetadata(target: MutableAudioMetadata, fallback: MutableAudioMetadata) {
        if (target.title == null) target.title = fallback.title
        if (target.artists.isEmpty()) target.artists += fallback.artists
        if (target.album == null) target.album = fallback.album
        if (target.albumArtists.isEmpty()) target.albumArtists += fallback.albumArtists
        if (target.genres.isEmpty()) target.genres += fallback.genres
        if (target.trackNumber == null) target.trackNumber = fallback.trackNumber
        if (target.discNumber == null) target.discNumber = fallback.discNumber
        if (target.year == null) target.year = fallback.year
        if (target.releaseDate == null) target.releaseDate = fallback.releaseDate
        if (target.trackGainDb == null) target.trackGainDb = fallback.trackGainDb
        if (target.trackPeak == null) target.trackPeak = fallback.trackPeak
        if (target.albumGainDb == null) target.albumGainDb = fallback.albumGainDb
        if (target.albumPeak == null) target.albumPeak = fallback.albumPeak
        if (target.embeddedLyrics == null) target.embeddedLyrics = fallback.embeddedLyrics
        if (target.chapters.isEmpty()) target.chapters += fallback.chapters
        if (target.artwork == null) target.artwork = fallback.artwork
        if (target.origin == null) target.origin = fallback.origin
    }

    private fun applyFilenameFallback(fileName: String, out: MutableAudioMetadata) {
        val base = fileName.substringBeforeLast('.').trim()
        if (base.isEmpty()) return
        val match = leadingTrackNumberRegex.matchEntire(base)
        if (match != null) {
            if (out.trackNumber == null) out.trackNumber = match.groupValues[1].toIntOrNull()
            if (out.title == null) {
                out.title = match.groupValues[2].trim()
                out.titleFromFilename = true
            }
        } else if (out.title == null) {
            out.title = base
            out.titleFromFilename = true
        }
    }
}

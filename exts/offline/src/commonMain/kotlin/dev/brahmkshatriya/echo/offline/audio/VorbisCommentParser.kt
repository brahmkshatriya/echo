package dev.brahmkshatriya.echo.offline.audio

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Shared Vorbis Comment & FLAC Picture parser reused by FLAC, Ogg Vorbis, and Ogg Opus containers.
 */
internal object VorbisCommentParser {
    private const val MAX_COMMENTS = 4096
    private const val MAX_PICTURE_BYTES = 16 * 1024 * 1024

    fun parseComments(
        bytes: ByteArray,
        startOffset: Int,
        out: MutableAudioMetadata,
        opusHeaderOutputGainQ78: Int = 0,
    ) {
        var pos = startOffset
        if (pos < 0 || pos > bytes.size - 4) return
        val vendorLenLong = bytes.u32LE(pos)
        pos += 4
        if (vendorLenLong > (bytes.size - pos).toLong() - 4L) return
        pos += vendorLenLong.toInt()

        val count = bytes.u32LE(pos).coerceAtMost(MAX_COMMENTS.toLong()).toInt()
        pos += 4

        for (i in 0 until count) {
            if (pos > bytes.size - 4) break
            val lenLong = bytes.u32LE(pos)
            pos += 4
            if (lenLong > (bytes.size - pos).toLong()) break
            val len = lenLong.toInt()
            val entry = bytes.decodeUtf8(pos, len)
            pos += len
            val eq = entry.indexOf('=')
            if (eq <= 0) continue
            val key = entry.substring(0, eq).trim().uppercase()
            val value = entry.substring(eq + 1).trim()
            if (value.isEmpty()) continue
            applyCommentField(key, value, out, opusHeaderOutputGainQ78)
        }
    }

    private fun applyCommentField(
        key: String,
        value: String,
        out: MutableAudioMetadata,
        opusHeaderOutputGainQ78: Int,
    ) {
        when (key) {
            "TITLE" -> if (out.title == null) out.title = value
            "ARTIST" -> out.artists += value
            "ALBUM" -> if (out.album == null) out.album = value
            "ALBUMARTIST", "ALBUM ARTIST", "ALBUM_ARTIST" -> out.albumArtists += value
            "GENRE" -> out.genres += value
            "TRACKNUMBER", "TRACK" -> if (out.trackNumber == null) out.trackNumber = parseIndexFraction(value)
            "DISCNUMBER", "DISC" -> if (out.discNumber == null) out.discNumber = parseIndexFraction(value)
            "DATE", "YEAR", "ORIGINALDATE" -> out.setDateText(value)
            "LYRICS", "UNSYNCEDLYRICS", "LYRICS-ENG" -> {
                if (out.embeddedLyrics == null) out.embeddedLyrics = LrcParser.parse(value)
            }
            "R128_TRACK_GAIN" -> parseR128GainDb(value, opusHeaderOutputGainQ78)?.let { out.trackGainDb = it }
            "R128_ALBUM_GAIN" -> parseR128GainDb(value, opusHeaderOutputGainQ78)?.let { out.albumGainDb = it }
            EchoOriginMetadata.ECHO_ORIGIN_TAG_KEY -> {
                if (out.origin == null) out.origin = EchoOriginMetadata.decodeOrNull(value)
            }
            "METADATA_BLOCK_PICTURE" -> {
                if (out.artwork == null) parseBase64FlacPicture(value)?.let { out.artwork = it }
            }
            else -> if (key.startsWith("REPLAYGAIN_")) {
                out.applyReplayGainTag(key, value)
            }
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun parseBase64FlacPicture(encoded: String): EmbeddedArtworkRef? {
        val raw = runCatching { Base64.decode(encoded.filterNot { it.isWhitespace() }) }.getOrNull()
            ?: return null
        return parseFlacPictureBlock(raw, fileOffset = -1L)
    }

    /**
     * Parses a FLAC METADATA_BLOCK_PICTURE structure.
     * When [fileOffset] >= 0, records a lazy offset/length instead of retaining image bytes.
     */
    fun parseFlacPictureBlock(block: ByteArray, fileOffset: Long): EmbeddedArtworkRef? {
        var pos = 0
        if (block.size < 8) return null
        pos += 4 // picture type
        val mimeLenLong = block.u32BE(pos)
        pos += 4
        if (mimeLenLong > (block.size - pos).toLong() - 4L) return null
        val mimeLen = mimeLenLong.toInt()
        val mime = block.ascii(pos, mimeLen).takeIf { it.isNotBlank() }
        pos += mimeLen

        val descLenLong = block.u32BE(pos)
        pos += 4
        if (descLenLong > (block.size - pos).toLong() - 20L) return null
        val descLen = descLenLong.toInt()
        pos += descLen + 16 // width, height, depth, colors

        val dataLenLong = block.u32BE(pos)
        pos += 4
        if (dataLenLong <= 0L || dataLenLong > MAX_PICTURE_BYTES.toLong()) return null
        val dataLen = dataLenLong.toInt()

        return if (fileOffset >= 0L) {
            EmbeddedArtworkRef(
                offset = fileOffset + pos,
                length = dataLen,
                mimeType = mime,
            )
        } else {
            if (dataLen > block.size - pos) return null
            EmbeddedArtworkRef(
                inlineBytes = block.copyOfRange(pos, pos + dataLen),
                mimeType = mime,
            )
        }
    }
}

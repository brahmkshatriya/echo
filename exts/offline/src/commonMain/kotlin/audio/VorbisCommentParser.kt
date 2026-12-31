package dev.brahmkshatriya.echo.offline.audio

import kotlin.io.encoding.Base64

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
            val entryStart = pos
            val entryEnd = pos + len
            pos = entryEnd
            val eqByteIdx = findAsciiEquals(bytes, entryStart, entryEnd)
            if (eqByteIdx <= entryStart) continue
            val key = bytes.decodeUtf8(entryStart, eqByteIdx - entryStart).trim().uppercase()
            if (key == "METADATA_BLOCK_PICTURE") {
                if (!out.artworkIsFrontCover) {
                    parseBase64FlacPictureBytes(bytes, eqByteIdx + 1, entryEnd)?.let { parsed ->
                        out.offerArtwork(parsed.ref, parsed.pictureType)
                    }
                }
                continue
            }
            val value = bytes.decodeUtf8(eqByteIdx + 1, entryEnd - (eqByteIdx + 1)).trim()
            if (value.isEmpty()) continue
            applyCommentField(key, value, out, opusHeaderOutputGainQ78)
        }
    }

    private fun findAsciiEquals(bytes: ByteArray, start: Int, end: Int): Int {
        for (idx in start until end) {
            if (bytes[idx] == '='.code.toByte()) return idx
        }
        return -1
    }

    internal fun applyCommentField(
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
            else -> if (key.startsWith("REPLAYGAIN_")) {
                out.applyReplayGainTag(key, value)
            }
        }
    }

    internal data class ParsedFlacPicture(
        val ref: EmbeddedArtworkRef,
        val pictureType: Int,
    )

    private fun parseBase64FlacPictureBytes(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): ParsedFlacPicture? {
        var s = start
        var e = end
        while (s < e && (bytes[s].toInt() and 0xFF) <= 32) s++
        while (e > s && (bytes[e - 1].toInt() and 0xFF) <= 32) e--
        if (s >= e) return null

        var hasInnerWhitespace = false
        for (i in s until e) {
            if ((bytes[i].toInt() and 0xFF) <= 32) {
                hasInnerWhitespace = true
                break
            }
        }
        val raw = runCatching {
            if (!hasInnerWhitespace) {
                Base64.decode(bytes, startIndex = s, endIndex = e)
            } else {
                val compacted = ByteArray(e - s)
                var outLen = 0
                for (i in s until e) {
                    val b = bytes[i]
                    if ((b.toInt() and 0xFF) > 32) compacted[outLen++] = b
                }
                Base64.decode(compacted, startIndex = 0, endIndex = outLen)
            }
        }.getOrNull() ?: return null
        return parseFlacPictureWithType(raw, fileOffset = -1L)
    }

    /** Estimates total metadata header length before image bytes in a FLAC PICTURE block, if readable. */
    fun estimateFlacPictureHeaderBytes(prefix: ByteArray): Int? {
        if (prefix.size < 12) return null
        val mimeLen = prefix.u32BE(4)
        if (mimeLen > 1024L) return null
        val descLenPos = 8 + mimeLen.toInt()
        if (descLenPos + 4 > prefix.size) return null
        val descLen = prefix.u32BE(descLenPos)
        if (descLen > 64 * 1024L) return null
        return descLenPos + 4 + descLen.toInt() + 20
    }

    /**
     * Parses a FLAC METADATA_BLOCK_PICTURE structure.
     * When [fileOffset] >= 0, records a lazy offset/length instead of retaining image bytes.
     */
    fun parseFlacPictureWithType(block: ByteArray, fileOffset: Long): ParsedFlacPicture? {
        var pos = 0
        if (block.size < 8) return null
        val pictureType = block.u32BE(pos).toInt()
        pos += 4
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

        val ref = if (fileOffset >= 0L) {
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
        return ParsedFlacPicture(ref = ref, pictureType = pictureType)
    }
}

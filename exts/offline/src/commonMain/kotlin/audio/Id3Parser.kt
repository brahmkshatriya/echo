package dev.brahmkshatriya.echo.offline.audio

import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.Lyrics

/**
 * Pure-Kotlin ID3v2 (v2.2 / v2.3 / v2.4), ID3v1 tail fallback, and MPEG/Xing/VBRI audio header
 * parser. Keeps artwork lazy by storing its file offset/length whenever unsynchronization does
 * not alter the payload.
 */
internal object Id3Parser {
    private const val MAX_TAG_BYTES = 16 * 1024 * 1024
    private const val MAX_TAG_SKIP_BYTES = 256 * 1024 * 1024
    private const val MAX_UNSYNC_TAG_BYTES = 2 * 1024 * 1024
    private const val MAX_HEADER_PREFETCH = 256 * 1024
    private const val MAX_STREAMING_FRAMES = 4096
    private const val MPEG_SCAN_BYTES = 32 * 1024
    private val parenGenreRegex = Regex("""\((\d+)\)""")

    /** Returns total byte length of an ID3v2 header + body (+ optional v2.4 footer), or `-1L` if invalid. */
    fun id3v2TagTotalSize(head: ByteArray): Long {
        if (head.size < 10 || head.ascii(0, 3) != "ID3") return -1L
        val major = head.u8(3)
        if (major !in 2..4) return -1L
        val flags = head.u8(5)
        val tagSize = head.syncSafeInt(6)
        if (tagSize !in 1..MAX_TAG_SKIP_BYTES) return -1L
        val footerBytes = if (major == 4 && (flags and 0x10) != 0) 10L else 0L
        return 10L + tagSize.toLong() + footerBytes
    }

    suspend fun parseMp3(source: RandomAccessSource, out: MutableAudioMetadata) {
        out.codec = "MP3"
        out.mimeType = "audio/mpeg"
        var audioStart = 0L
        val head = source.readAt(0L, 10)
        if (head.size >= 10 && head.ascii(0, 3) == "ID3") {
            val tagEnd = parseId3v2At(source, 0L, head, out)
            if (tagEnd > 0L) audioStart = tagEnd
        }
        val id3v1Size = parseId3v1Tail(source, out)
        parseMpegAudioHeader(source, audioStart, id3v1Size, out)
    }

    /** Parses an embedded ID3v2 tag starting at [tagOffset] (used by MP3 and WAV `id3 ` chunks). */
    suspend fun parseId3v2Chunk(
        source: RandomAccessSource,
        tagOffset: Long,
        out: MutableAudioMetadata,
    ) {
        val head = source.readAt(tagOffset, 10)
        if (head.size >= 10 && head.ascii(0, 3) == "ID3") {
            parseId3v2At(source, tagOffset, head, out)
        }
    }

    private suspend fun parseId3v2At(
        source: RandomAccessSource,
        tagOffset: Long,
        head: ByteArray,
        out: MutableAudioMetadata,
    ): Long {
        val major = head.u8(3)
        if (major !in 2..4) return 0L
        val flags = head.u8(5)
        val tagSize = head.syncSafeInt(6)
        if (tagSize !in 1..MAX_TAG_SKIP_BYTES) return 0L

        val globalUnsync = (flags and 0x80) != 0
        val hasExtended = major >= 3 && (flags and 0x40) != 0
        val hasFooter = major == 4 && (flags and 0x10) != 0
        val bodyOffset = tagOffset + 10L
        val tagEnd = bodyOffset + tagSize.toLong() + if (hasFooter) 10L else 0L

        if (globalUnsync && major < 4 && tagSize > MAX_UNSYNC_TAG_BYTES) {
            return tagEnd
        }
        if ((!globalUnsync || major == 4) && tagSize > MAX_HEADER_PREFETCH) {
            parseLargeId3v2Streaming(
                source = source,
                bodyOffset = bodyOffset,
                tagSize = tagSize,
                major = major,
                hasExtended = hasExtended,
                globalUnsync = globalUnsync && major == 4,
                out = out,
            )
            return tagEnd
        }

        val rawBody = source.readAt(bodyOffset, tagSize)
        val body = if (globalUnsync && major < 4) removeUnsync(rawBody) else rawBody
        var pos = skipExtendedHeader(body, major, hasExtended)
        val headerSize = if (major == 2) 6 else 10

        while (pos <= body.size - headerSize) {
            if (body[pos] == 0.toByte()) break
            val frameId = body.ascii(pos, if (major == 2) 3 else 4)
            if (!isValidFrameId(frameId)) break
            val rawFrameSize = resolveBufferedFrameSize(body, pos, headerSize, major)
            if (rawFrameSize <= 0L) break
            val frameFlags = if (major >= 3) body.u16BE(pos + 8) else 0
            val payloadStart = pos + headerSize
            val remaining = (body.size - payloadStart).toLong()
            val clampedSize = rawFrameSize.coerceAtMost(remaining).toInt()
            val payloadEnd = payloadStart + clampedSize
            val filePayloadOffset = if (globalUnsync && major < 4) -1L else bodyOffset + payloadStart

            parseFrame(
                frameId = frameId,
                major = major,
                frameFlags = frameFlags,
                buffer = body,
                payloadStart = payloadStart,
                payloadEnd = payloadEnd,
                filePayloadOffset = filePayloadOffset,
                globalUnsync = globalUnsync && major == 4,
                out = out,
            )
            if (rawFrameSize > remaining) break
            pos = payloadStart + rawFrameSize.toInt()
        }
        return tagEnd
    }

    /**
     * Streams frame headers for large ID3v2 tags (e.g., multi-MB embedded PNG covers) so we never
     * pull the full cover bytes into RAM during a metadata scan.
     */
    private suspend fun parseLargeId3v2Streaming(
        source: RandomAccessSource,
        bodyOffset: Long,
        tagSize: Int,
        major: Int,
        hasExtended: Boolean,
        globalUnsync: Boolean,
        out: MutableAudioMetadata,
    ) {
        val tagSizeLong = tagSize.toLong()
        var rel = 0L
        if (hasExtended) {
            val extHead = source.readAt(bodyOffset, 10)
            rel = skipExtendedHeader(extHead, major, hasExtended = true, maxLen = tagSize).toLong()
        }
        val headerSize = if (major == 2) 6 else 10
        val headerSizeLong = headerSize.toLong()
        var framesRead = 0
        while (rel <= tagSizeLong - headerSizeLong && framesRead++ < MAX_STREAMING_FRAMES) {
            val fh = source.readAt(bodyOffset + rel, headerSize)
            if (fh.size < headerSize || fh[0] == 0.toByte()) break
            val frameId = fh.ascii(0, if (major == 2) 3 else 4)
            if (!isValidFrameId(frameId)) break
            val remainingPayload = tagSizeLong - rel - headerSizeLong
            val frameSize = resolveStreamingFrameSize(source, fh, bodyOffset + rel + headerSizeLong, remainingPayload, major)
            if (frameSize <= 0L || frameSize > remainingPayload) break
            val frameFlags = if (major >= 3) fh.u16BE(8) else 0
            val filePayloadOffset = bodyOffset + rel + headerSizeLong

            if (frameId == "APIC" || frameId == "PIC") {
                if (!out.artworkIsFrontCover && frameSize <= MAX_TAG_BYTES.toLong()) {
                    parseStreamingArtworkFrame(
                        source = source,
                        frameId = frameId,
                        major = major,
                        frameFlags = frameFlags,
                        filePayloadOffset = filePayloadOffset,
                        frameSize = frameSize.toInt(),
                        globalUnsync = globalUnsync,
                        out = out,
                    )
                }
            } else if (frameSize <= MAX_HEADER_PREFETCH.toLong()) {
                val payload = source.readAt(filePayloadOffset, frameSize.toInt())
                parseFrame(
                    frameId = frameId,
                    major = major,
                    frameFlags = frameFlags,
                    buffer = payload,
                    payloadStart = 0,
                    payloadEnd = payload.size,
                    filePayloadOffset = filePayloadOffset,
                    globalUnsync = globalUnsync,
                    out = out,
                )
            }
            rel += headerSizeLong + frameSize
        }
    }

    private suspend fun parseStreamingArtworkFrame(
        source: RandomAccessSource,
        frameId: String,
        major: Int,
        frameFlags: Int,
        filePayloadOffset: Long,
        frameSize: Int,
        globalUnsync: Boolean,
        out: MutableAudioMetadata,
    ) {
        val compressed = major == 3 && (frameFlags and 0x0080) != 0 ||
            major == 4 && (frameFlags and 0x0008) != 0
        val encrypted = major == 3 && (frameFlags and 0x0040) != 0 ||
            major == 4 && (frameFlags and 0x0004) != 0
        if (compressed || encrypted) return

        val skip = if (major == 4 && (frameFlags and 0x0001) != 0) 4 else 0
        val effectiveSize = frameSize - skip
        if (effectiveSize <= 4) return
        val effectiveOffset = filePayloadOffset + skip

        val frameUnsync = globalUnsync || (major == 4 && (frameFlags and 0x0002) != 0)
        if (frameUnsync) {
            if (effectiveSize > MAX_UNSYNC_TAG_BYTES) return
            val clean = removeUnsync(source.readAt(effectiveOffset, effectiveSize))
            parseArtworkFrame(frameId, clean, 0, clean.size, -1L, clean.size, out)
            return
        }
        val preview = source.readAt(effectiveOffset, effectiveSize.coerceAtMost(1024))
        parseArtworkFrame(frameId, preview, 0, preview.size, effectiveOffset, effectiveSize, out)
    }

    private fun skipExtendedHeader(
        body: ByteArray,
        major: Int,
        hasExtended: Boolean,
        maxLen: Int = body.size,
    ): Int {
        if (!hasExtended || body.size < 4) return 0
        val extSize = if (major == 4) {
            body.syncSafeInt(0).toLong()
        } else {
            body.u32BE(0) + 4L
        }
        return extSize.coerceIn(0L, maxLen.toLong()).toInt()
    }

    private fun hasHighBitInFrameSize(buf: ByteArray, pos: Int): Boolean =
        ((buf.u8(pos + 4) or buf.u8(pos + 5) or buf.u8(pos + 6) or buf.u8(pos + 7)) and 0x80) != 0

    private fun looksLikeFrameBoundary(buf: ByteArray, offset: Int): Boolean {
        if (offset == buf.size) return true
        if (offset > buf.size) return false
        return buf[offset] == 0.toByte() || (offset + 4 <= buf.size && isValidFrameId(buf.ascii(offset, 4)))
    }

    private fun resolveBufferedFrameSize(buf: ByteArray, pos: Int, headerSize: Int, major: Int): Long {
        if (major == 2) return buf.u24BE(pos + 3).toLong()
        if (major != 4) return buf.u32BE(pos + 4)
        val u32Size = buf.u32BE(pos + 4)
        if (hasHighBitInFrameSize(buf, pos)) return u32Size
        val syncSize = buf.syncSafeInt(pos + 4).toLong()
        if (syncSize == u32Size) return syncSize
        val payloadStart = pos + headerSize
        val remaining = (buf.size - payloadStart).toLong()
        val syncValid = syncSize in 1L..remaining && looksLikeFrameBoundary(buf, payloadStart + syncSize.toInt())
        if (syncValid) return syncSize
        val u32Valid = u32Size in 1L..remaining && looksLikeFrameBoundary(buf, payloadStart + u32Size.toInt())
        return if (u32Valid) u32Size else syncSize
    }

    private suspend fun resolveStreamingFrameSize(
        source: RandomAccessSource,
        fh: ByteArray,
        payloadOffset: Long,
        remainingPayload: Long,
        major: Int,
    ): Long {
        if (major == 2) return fh.u24BE(3).toLong()
        if (major != 4) return fh.u32BE(4)
        val u32Size = fh.u32BE(4)
        if (hasHighBitInFrameSize(fh, 0)) return u32Size
        val syncSize = fh.syncSafeInt(4).toLong()
        if (syncSize == u32Size) return syncSize
        if (syncSize in 1L..remainingPayload && looksLikeStreamingBoundary(source, payloadOffset + syncSize, remainingPayload - syncSize)) {
            return syncSize
        }
        if (u32Size in 1L..remainingPayload && looksLikeStreamingBoundary(source, payloadOffset + u32Size, remainingPayload - u32Size)) {
            return u32Size
        }
        return syncSize
    }

    private suspend fun looksLikeStreamingBoundary(
        source: RandomAccessSource,
        nextOffset: Long,
        bytesAfter: Long,
    ): Boolean {
        if (bytesAfter == 0L) return true
        if (bytesAfter < 0L) return false
        val probe = source.readAt(nextOffset, 4)
        if (probe.isEmpty()) return false
        return probe[0] == 0.toByte() || (probe.size == 4 && isValidFrameId(probe.ascii(0, 4)))
    }

    private fun isValidFrameId(id: String): Boolean =
        id.all { it in 'A'..'Z' || it in '0'..'9' }

    private fun parseFrame(
        frameId: String,
        major: Int,
        frameFlags: Int,
        buffer: ByteArray,
        payloadStart: Int,
        payloadEnd: Int,
        filePayloadOffset: Long,
        globalUnsync: Boolean,
        out: MutableAudioMetadata,
    ) {
        if (payloadStart >= payloadEnd) return
        val compressed = major == 3 && (frameFlags and 0x0080) != 0 ||
            major == 4 && (frameFlags and 0x0008) != 0
        val encrypted = major == 3 && (frameFlags and 0x0040) != 0 ||
            major == 4 && (frameFlags and 0x0004) != 0
        if (compressed || encrypted) return

        val frameUnsync = globalUnsync || (major == 4 && (frameFlags and 0x0002) != 0)
        val hasDataLen = major == 4 && (frameFlags and 0x0001) != 0
        var start = payloadStart + if (hasDataLen) 4 else 0
        if (start >= payloadEnd) return

        val data: ByteArray
        val baseOffset: Long
        if (frameUnsync) {
            data = removeUnsync(buffer.copyOfRange(start, payloadEnd))
            start = 0
            baseOffset = -1L
        } else {
            data = buffer
            baseOffset = if (filePayloadOffset >= 0L) filePayloadOffset + (start - payloadStart) else -1L
        }
        val end = if (frameUnsync) data.size else payloadEnd

        when (frameId) {
            "TIT2", "TT2" -> if (out.title == null) out.title = decodeTextValues(data, start, end).firstOrNull()
            "TPE1", "TP1" -> out.artists += decodeTextValues(data, start, end)
            "TALB", "TAL" -> if (out.album == null) out.album = decodeTextValues(data, start, end).firstOrNull()
            "TPE2", "TP2" -> out.albumArtists += decodeTextValues(data, start, end)
            "TCON", "TCO" -> {
                for (raw in decodeTextValues(data, start, end)) {
                    out.genres += decodeId3Genres(raw)
                }
            }
            "TRCK", "TRK" -> if (out.trackNumber == null) {
                out.trackNumber = parseIndexFraction(decodeTextValues(data, start, end).firstOrNull())
            }
            "TPOS", "TPA" -> if (out.discNumber == null) {
                out.discNumber = parseIndexFraction(decodeTextValues(data, start, end).firstOrNull())
            }
            "TDRC", "TYER", "TYE", "TDOR" -> out.setDateText(decodeTextValues(data, start, end).firstOrNull())
            "TXXX" -> parseTxxxFrame(data, start, end, out)
            "USLT", "ULT" -> if (out.embeddedLyrics == null) parseUsltFrame(data, start, end, out)
            "SYLT" -> parseSyltFrame(data, start, end, out)
            "APIC", "PIC" -> if (!out.artworkIsFrontCover) {
                parseArtworkFrame(frameId, data, start, end, baseOffset, end - start, out)
            }
            "CHAP" -> parseChapterFrame(data, start, end, out)
        }
    }

    private fun parseTxxxFrame(data: ByteArray, start: Int, end: Int, out: MutableAudioMetadata) {
        val encoding = data.u8(start)
        val split = findNullTerminator(data, start + 1, end, encoding)
        if (split < 0) return
        val desc = decodeEncodedText(data, start + 1, split, encoding).trim()
        val valStart = split + terminatorSize(encoding)
        if (valStart >= end) return
        val value = decodeEncodedText(data, valStart, end, encoding).trim()
        if (value.isEmpty()) return

        when (desc.uppercase()) {
            EchoOriginMetadata.ECHO_ORIGIN_TAG_KEY -> {
                if (out.origin == null) out.origin = EchoOriginMetadata.decodeOrNull(value)
            }
            "ALBUMARTIST", "ALBUM ARTIST", "ALBUM_ARTIST" -> out.albumArtists += value
            "LYRICS", "UNSYNCEDLYRICS" -> if (out.embeddedLyrics == null) {
                out.embeddedLyrics = LrcParser.parse(value)
            }
            else -> if (desc.startsWith("REPLAYGAIN_", ignoreCase = true) ||
                desc.startsWith("R128_", ignoreCase = true)
            ) {
                out.applyReplayGainTag(desc, value)
            }
        }
    }

    private fun parseUsltFrame(data: ByteArray, start: Int, end: Int, out: MutableAudioMetadata) {
        if (start + 4 >= end) return
        val encoding = data.u8(start)
        val descEnd = findNullTerminator(data, start + 4, end, encoding)
        if (descEnd < 0) return
        val textStart = descEnd + terminatorSize(encoding)
        if (textStart >= end) return
        val lyricsText = decodeEncodedText(data, textStart, end, encoding)
        LrcParser.parse(lyricsText)?.let { out.embeddedLyrics = it }
    }

    private fun parseSyltFrame(data: ByteArray, start: Int, end: Int, out: MutableAudioMetadata) {
        if (start + 6 >= end) return
        val encoding = data.u8(start)
        val timestampFormat = data.u8(start + 4)
        if (timestampFormat != 2) return // 2 = milliseconds
        val descEnd = findNullTerminator(data, start + 6, end, encoding)
        if (descEnd < 0) return
        var pos = descEnd + terminatorSize(encoding)
        val entries = mutableListOf<SyltEntry>()
        while (pos < end) {
            val textEnd = findNullTerminator(data, pos, end, encoding)
            if (textEnd < 0) break
            val line = decodeEncodedText(data, pos, textEnd, encoding).trim()
            val tsPos = textEnd + terminatorSize(encoding)
            if (tsPos + 4 > end) break
            val ms = data.u32BE(tsPos)
            entries += SyltEntry(ms, line)
            pos = tsPos + 4
        }
        if (entries.isEmpty()) return
        val sorted = entries.sortedBy { it.ms }
        out.embeddedLyrics = Lyrics.Line(
            sorted.mapIndexed { idx, entry ->
                val endMs = sorted.getOrNull(idx + 1)?.ms?.takeIf { it > entry.ms } ?: (entry.ms + 4_000L)
                Lyrics.LineLyric(
                    startMs = entry.ms,
                    endMs = endMs,
                    text = entry.text,
                )
            },
        )
    }

    private fun parseArtworkFrame(
        frameId: String,
        data: ByteArray,
        start: Int,
        end: Int,
        filePayloadOffset: Long,
        totalFrameBytes: Int,
        out: MutableAudioMetadata,
    ) {
        if (start + 4 >= end) return
        val encoding = data.u8(start)
        var pos = start + 1
        val mime: String?
        if (frameId == "PIC") {
            if (pos + 4 > end) return
            val fmt = data.ascii(pos, 3).uppercase()
            mime = when (fmt) {
                "PNG" -> "image/png"
                "JPG", "JPEG" -> "image/jpeg"
                else -> null
            }
            pos += 3
        } else {
            val mimeEnd = findZeroByte(data, pos, end)
            if (mimeEnd < 0) return
            mime = data.ascii(pos, mimeEnd - pos).takeIf { it.isNotBlank() }
            pos = mimeEnd + 1
        }
        if (pos >= end) return
        val pictureType = data.u8(pos)
        pos += 1
        val descEnd = findNullTerminator(data, pos, end, encoding)
        if (descEnd < 0) return
        val imageStartInBuf = descEnd + terminatorSize(encoding)
        val headerConsumed = imageStartInBuf - start
        val imageLength = totalFrameBytes - headerConsumed
        if (imageLength <= 0) return

        val ref = if (filePayloadOffset >= 0L) {
            EmbeddedArtworkRef(
                offset = filePayloadOffset + headerConsumed,
                length = imageLength,
                mimeType = mime,
            )
        } else {
            if (imageStartInBuf >= end) return
            EmbeddedArtworkRef(
                inlineBytes = data.copyOfRange(imageStartInBuf, end),
                mimeType = mime,
            )
        }
        out.offerArtwork(ref, pictureType)
    }

    private fun parseChapterFrame(data: ByteArray, start: Int, end: Int, out: MutableAudioMetadata) {
        val idEnd = findZeroByte(data, start, end)
        if (idEnd < 0 || idEnd + 17 > end) return
        val elemId = data.ascii(start, idEnd - start)
        val startMs = data.u32BE(idEnd + 1)
        val endMs = data.u32BE(idEnd + 5).takeIf { it > startMs }
        var title: String? = null
        var pos = idEnd + 17
        while (pos <= end - 10) {
            val subId = data.ascii(pos, 4)
            val subSizeLong = data.u32BE(pos + 4)
            val subStart = pos + 10
            if (subSizeLong <= 0L || subSizeLong > (end - subStart).toLong()) break
            val subSize = subSizeLong.toInt()
            if (subId == "TIT2") {
                title = decodeTextValues(data, subStart, subStart + subSize).firstOrNull()
                break
            }
            pos = subStart + subSize
        }
        out.chapters += Chapter(
            name = title?.takeIf { it.isNotBlank() } ?: elemId.ifBlank { "Chapter ${out.chapters.size + 1}" },
            startMs = startMs,
            endMs = endMs,
        )
    }

    private suspend fun parseId3v1Tail(source: RandomAccessSource, out: MutableAudioMetadata): Long {
        if (source.size < 128L) return 0L
        val tail = source.readAt(source.size - 128L, 128)
        if (tail.size < 128 || tail.ascii(0, 3) != "TAG") return 0L

        if (out.title == null) out.title = trimId3v1Field(tail, 3, 30)
        if (out.artists.isEmpty()) trimId3v1Field(tail, 33, 30)?.let { out.artists += it }
        if (out.album == null) out.album = trimId3v1Field(tail, 63, 30)
        if (out.year == null) trimId3v1Field(tail, 93, 4)?.let { out.setDateText(it) }
        if (out.trackNumber == null && tail[125] == 0.toByte() && tail[126] != 0.toByte()) {
            out.trackNumber = tail.u8(126)
        }
        if (out.genres.isEmpty()) {
            ID3V1_GENRES.getOrNull(tail.u8(127))?.let { out.genres += it }
        }
        return 128L
    }

    private fun trimId3v1Field(buf: ByteArray, offset: Int, len: Int): String? {
        var actual = len
        while (actual > 0 && (buf[offset + actual - 1] == 0.toByte() || buf[offset + actual - 1] == 0x20.toByte())) {
            actual--
        }
        return if (actual > 0) buf.decodeLatin1(offset, actual).trim().takeIf { it.isNotEmpty() } else null
    }

    private suspend fun parseMpegAudioHeader(
        source: RandomAccessSource,
        audioStart: Long,
        id3v1Size: Long,
        out: MutableAudioMetadata,
    ) {
        val probe = source.readAt(audioStart, MPEG_SCAN_BYTES)
        if (probe.size < 4) return
        val frameOffset = findMpegFrameOffset(probe)
        if (frameOffset < 0) return

        val header = parseMpegHeader(probe.u32BE(frameOffset)) ?: return
        out.sampleRateHz = header.sampleRateHz
        out.channels = header.channels
        out.bitrateKbps = header.bitrateKbps

        val vbrFrames = findVbrFrameCount(probe, frameOffset, header)
        if (vbrFrames != null && vbrFrames > 0L) {
            val totalSamples = vbrFrames * header.samplesPerFrame.toLong()
            out.durationMs = (totalSamples * 1000L) / header.sampleRateHz.toLong()
            if (source.size > audioStart + id3v1Size && out.durationMs != null && out.durationMs!! > 0L) {
                val audioBytes = source.size - audioStart - id3v1Size
                out.bitrateKbps = ((audioBytes * 8L) / out.durationMs!!).toInt().takeIf { it > 0 }
                    ?: header.bitrateKbps
            }
        } else if (source.size > audioStart + id3v1Size && header.bitrateKbps > 0) {
            val audioBytes = source.size - audioStart - id3v1Size
            out.durationMs = (audioBytes * 8L) / header.bitrateKbps.toLong()
        }
    }

    private class MpegFrameHeader(
        val mpegVersion: Int,
        val layer: Int,
        val bitrateKbps: Int,
        val sampleRateHz: Int,
        val channels: Int,
        val samplesPerFrame: Int,
        val frameSizeBytes: Int,
    )

    private fun findMpegFrameOffset(buf: ByteArray): Int {
        for (i in 0 until buf.size - 4) {
            if (buf.u8(i) != 0xFF || (buf.u8(i + 1) and 0xE0) != 0xE0) continue
            val first = parseMpegHeader(buf.u32BE(i)) ?: continue
            val nextPos = i + first.frameSizeBytes
            if (nextPos + 4 <= buf.size) {
                val second = parseMpegHeader(buf.u32BE(nextPos))
                if (second != null && second.sampleRateHz == first.sampleRateHz && second.layer == first.layer) {
                    return i
                }
            } else {
                return i
            }
        }
        return -1
    }

    private fun parseMpegHeader(word: Long): MpegFrameHeader? {
        if ((word and 0xFFE00000L) != 0xFFE00000L) return null
        val versionBits = ((word shr 19) and 0x3L).toInt()
        val layerBits = ((word shr 17) and 0x3L).toInt()
        val bitrateIdx = ((word shr 12) and 0xFL).toInt()
        val sampleIdx = ((word shr 10) and 0x3L).toInt()
        val padding = ((word shr 9) and 0x1L).toInt()
        val channelMode = ((word shr 6) and 0x3L).toInt()

        if (versionBits == 1 || layerBits == 0 || bitrateIdx == 0 || bitrateIdx == 15 || sampleIdx == 3) {
            return null
        }
        val mpegVersion = when (versionBits) {
            3 -> 1
            2 -> 2
            else -> 25
        }
        val layer = 4 - layerBits
        val bitrate = lookupMpegBitrate(mpegVersion, layer, bitrateIdx) ?: return null
        val sampleRate = lookupMpegSampleRate(mpegVersion, sampleIdx) ?: return null
        val samplesPerFrame = when {
            layer == 1 -> 384
            layer == 2 || mpegVersion == 1 -> 1152
            else -> 576
        }
        val frameSize = if (layer == 1) {
            (12 * bitrate * 1000 / sampleRate + padding) * 4
        } else {
            val slotFactor = if (layer == 3 && mpegVersion != 1) 72 else 144
            slotFactor * bitrate * 1000 / sampleRate + padding
        }
        if (frameSize < 4) return null
        return MpegFrameHeader(
            mpegVersion = mpegVersion,
            layer = layer,
            bitrateKbps = bitrate,
            sampleRateHz = sampleRate,
            channels = if (channelMode == 3) 1 else 2,
            samplesPerFrame = samplesPerFrame,
            frameSizeBytes = frameSize,
        )
    }

    private fun findVbrFrameCount(buf: ByteArray, frameOffset: Int, header: MpegFrameHeader): Long? {
        val sideInfoSize = when {
            header.mpegVersion == 1 && header.channels == 1 -> 17
            header.mpegVersion == 1 -> 32
            header.channels == 1 -> 9
            else -> 17
        }
        val xingPos = frameOffset + 4 + sideInfoSize
        if (xingPos + 12 <= buf.size) {
            val tag = buf.ascii(xingPos, 4)
            if (tag == "Xing" || tag == "Info") {
                val flags = buf.u32BE(xingPos + 4)
                if ((flags and 0x1L) != 0L) return buf.u32BE(xingPos + 8)
            }
        }
        val vbriPos = frameOffset + 36
        if (vbriPos + 18 <= buf.size && buf.ascii(vbriPos, 4) == "VBRI") {
            return buf.u32BE(vbriPos + 14)
        }
        return null
    }

    private fun lookupMpegBitrate(version: Int, layer: Int, index: Int): Int? {
        val table = when {
            version == 1 && layer == 1 -> intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448)
            version == 1 && layer == 2 -> intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
            version == 1 && layer == 3 -> intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
            layer == 1 -> intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256)
            else -> intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        }
        return table.getOrNull(index)?.takeIf { it > 0 }
    }

    private fun lookupMpegSampleRate(version: Int, index: Int): Int? {
        val table = when (version) {
            1 -> intArrayOf(44100, 48000, 32000)
            2 -> intArrayOf(22050, 24000, 16000)
            else -> intArrayOf(11025, 12000, 8000)
        }
        return table.getOrNull(index)
    }

    private fun decodeTextValues(data: ByteArray, start: Int, end: Int): List<String> {
        if (start >= end) return emptyList()
        val encoding = data.u8(start)
        if (encoding == 1 || encoding == 2) {
            return decodeUtf16NullSeparated(data, start + 1, end)
        }
        val raw = decodeEncodedText(data, start + 1, end, encoding)
        return raw.split('\u0000')
            .map { it.trimStart('\uFEFF').trim() }
            .filter { it.isNotEmpty() }
    }

    private fun decodeUtf16NullSeparated(
        data: ByteArray,
        start: Int,
        end: Int,
    ): List<String> {
        val values = mutableListOf<String>()
        var segStart = start
        var lastBigEndian = true
        while (segStart + 1 < end) {
            val nullPos = findNullTerminator(data, segStart, end, encoding = 1)
            val segEnd = if (nullPos >= 0) nullPos else end
            if (segEnd - segStart >= 2) {
                val b0 = data.u8(segStart)
                val b1 = data.u8(segStart + 1)
                if (b0 == 0xFE && b1 == 0xFF) lastBigEndian = true
                else if (b0 == 0xFF && b1 == 0xFE) lastBigEndian = false
                val decoded = data.decodeUtf16(segStart, segEnd - segStart, bigEndianDefault = lastBigEndian)
                    .trimStart('\uFEFF')
                    .trim()
                if (decoded.isNotEmpty()) values += decoded
            }
            if (nullPos < 0) break
            segStart = nullPos + 2
        }
        return values
    }

    private fun decodeEncodedText(data: ByteArray, start: Int, end: Int, encoding: Int): String {
        val len = end - start
        if (len <= 0) return ""
        return when (encoding) {
            0 -> data.decodeLatin1(start, len)
            1 -> data.decodeUtf16(start, len, bigEndianDefault = true)
            2 -> data.decodeUtf16(start, len, bigEndianDefault = true)
            else -> data.decodeUtf8(start, len)
        }
    }

    private fun terminatorSize(encoding: Int): Int = if (encoding == 1 || encoding == 2) 2 else 1

    private class SyltEntry(
        val ms: Long,
        val text: String,
    )

    private fun findZeroByte(data: ByteArray, start: Int, end: Int): Int {
        for (i in start until end) {
            if (data.u8(i) == 0) return i
        }
        return -1
    }

    private fun findNullTerminator(data: ByteArray, start: Int, end: Int, encoding: Int): Int {
        if (encoding == 1 || encoding == 2) {
            var i = start
            while (i + 1 < end) {
                if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) return i
                i += 2
            }
            return -1
        }
        return findZeroByte(data, start, end)
    }

    private fun removeUnsync(input: ByteArray): ByteArray {
        val out = ByteArray(input.size)
        var write = 0
        var i = 0
        while (i < input.size) {
            val b = input[i]
            out[write++] = b
            if (b == 0xFF.toByte() && i + 1 < input.size && input[i + 1] == 0.toByte()) {
                i += 2
            } else {
                i++
            }
        }
        return out.copyOf(write)
    }

    private fun decodeId3Genres(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        trimmed.toIntOrNull()?.let { idx ->
            return listOfNotNull(ID3V1_GENRES.getOrNull(idx))
        }
        val matched = parenGenreRegex.findAll(trimmed)
            .mapNotNull { it.groupValues[1].toIntOrNull()?.let(ID3V1_GENRES::getOrNull) }
            .toList()
        val remainder = parenGenreRegex.replace(trimmed, "").trim()
        return buildList {
            addAll(matched)
            if (remainder.isNotEmpty() && remainder !in matched) add(remainder)
        }
    }

    internal fun genreNameOrNull(index: Int): String? = ID3V1_GENRES.getOrNull(index)

    private val ID3V1_GENRES = arrayOf(
        "Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop",
        "Jazz", "Metal", "New Age", "Oldies", "Other", "Pop", "R&B", "Rap", "Reggae", "Rock",
        "Techno", "Industrial", "Alternative", "Ska", "Death Metal", "Pranks", "Soundtrack",
        "Euro-Techno", "Ambient", "Trip-Hop", "Vocal", "Jazz+Funk", "Fusion", "Trance",
        "Classical", "Instrumental", "Acid", "House", "Game", "Sound Clip", "Gospel", "Noise",
        "AlternRock", "Bass", "Soul", "Punk", "Space", "Meditative", "Instrumental Pop",
        "Instrumental Rock", "Ethnic", "Gothic", "Darkwave", "Techno-Industrial", "Electronic",
        "Pop-Folk", "Eurodance", "Dream", "Southern Rock", "Comedy", "Cult", "Gangsta",
        "Top 40", "Christian Rap", "Pop/Funk", "Jungle", "Native American", "Cabaret",
        "New Wave", "Psychedelic", "Rave", "Showtunes", "Trailer", "Lo-Fi", "Tribal",
        "Acid Punk", "Acid Jazz", "Polka", "Retro", "Musical", "Rock & Roll", "Hard Rock",
        "Folk", "Folk-Rock", "National Folk", "Swing", "Fast Fusion", "Bebop", "Latin",
        "Revival", "Celtic", "Bluegrass", "Avantgarde", "Gothic Rock", "Progressive Rock",
        "Psychedelic Rock", "Symphonic Rock", "Slow Rock", "Big Band", "Chorus",
        "Easy Listening", "Acoustic", "Humour", "Speech", "Chanson", "Opera", "Chamber Music",
        "Sonata", "Symphony", "Booty Bass", "Primus", "Porn Groove", "Satire", "Slow Jam",
        "Club", "Tango", "Samba", "Folklore", "Ballad", "Power Ballad", "Rhythmic Soul",
        "Freestyle", "Duet", "Punk Rock", "Drum Solo", "A Cappella", "Euro-House",
        "Dance Hall", "Goa", "Drum & Bass", "Club-House", "Hardcore", "Terror", "Indie",
        "BritPop", "Negerpunk", "Polsk Punk", "Beat", "Christian Gangsta", "Heavy Metal",
        "Black Metal", "Crossover", "Contemporary Christian", "Christian Rock", "Merengue",
        "Salsa", "Thrash Metal", "Anime", "JPop", "Synthpop",
    )
}

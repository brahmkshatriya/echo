package dev.brahmkshatriya.echo.offline.audio

import dev.brahmkshatriya.echo.models.Chapter

/**
 * Pure-Kotlin ISOBMFF (MP4 / M4A / AAC / ALAC / M4B) and WAV / RIFF metadata parsers.
 */
internal object Mp4AndWavParser {
    private const val MAX_ATOM_READ_BYTES = 1024 * 1024
    private const val MAX_BOX_DEPTH = 10
    private const val MAX_BOX_ITERATIONS = 4096

    private class BoxFrame(
        val start: Long,
        val end: Long,
        val depth: Int,
    )

    suspend fun parseMp4(source: RandomAccessSource, out: MutableAudioMetadata) {
        out.mimeType = "audio/mp4"
        out.codec = "AAC"
        val fileEnd = if (source.size > 0L) source.size else return
        val stack = ArrayDeque<BoxFrame>()
        stack.addLast(BoxFrame(0L, fileEnd, 0))

        var mdatBytes = 0L
        var boxIterations = 0
        while (stack.isNotEmpty() && boxIterations < MAX_BOX_ITERATIONS) {
            val frame = stack.removeLast()
            var pos = frame.start
            while (pos + 8L <= frame.end && boxIterations++ < MAX_BOX_ITERATIONS) {
                val head = source.readAt(pos, 16)
                if (head.size < 8) break
                val rawSize = head.u32BE(0)
                val type = head.ascii(4, 4)
                val headerLen: Long
                val boxSize: Long
                when (rawSize) {
                    0L -> {
                        headerLen = 8L
                        boxSize = frame.end - pos
                    }
                    1L -> {
                        if (head.size < 16) break
                        headerLen = 16L
                        boxSize = head.i64BE(8)
                    }
                    else -> {
                        headerLen = 8L
                        boxSize = rawSize
                    }
                }
                if (boxSize < headerLen || boxSize > frame.end - pos) break
                val contentStart = pos + headerLen
                val contentEnd = pos + boxSize

                if (type == "mdat") {
                    mdatBytes += contentEnd - contentStart
                } else {
                    handleMp4Box(source, type, contentStart, contentEnd, frame.depth, stack, out)
                }
                pos = contentEnd
            }
        }
        val audioBytes = mdatBytes.takeIf { it > 0L } ?: source.size
        if (out.bitrateKbps == null && out.durationMs != null && out.durationMs!! > 0L && audioBytes > 0L) {
            out.bitrateKbps = ((audioBytes * 8L) / out.durationMs!!).toInt().takeIf { it > 0 }
        }
    }

    private suspend fun handleMp4Box(
        source: RandomAccessSource,
        type: String,
        contentStart: Long,
        contentEnd: Long,
        depth: Int,
        stack: ArrayDeque<BoxFrame>,
        out: MutableAudioMetadata,
    ) {
        val contentLen = contentEnd - contentStart
        when (type) {
            "moov", "trak", "mdia", "minf", "stbl", "udta" -> {
                if (depth < MAX_BOX_DEPTH) {
                    stack.addLast(BoxFrame(contentStart, contentEnd, depth + 1))
                }
            }
            "meta" -> {
                if (depth < MAX_BOX_DEPTH && contentLen > 4L) {
                    val probe = source.readAt(contentStart, 8)
                    val skip = if (probe.size >= 8 && probe.ascii(4, 4) == "hdlr") 0L else 4L
                    stack.addLast(BoxFrame(contentStart + skip, contentEnd, depth + 1))
                }
            }
            "mvhd" -> parseMvhd(source, contentStart, contentLen, out)
            "stsd" -> parseStsd(source, contentStart, contentLen, out)
            "ilst" -> parseIlst(source, contentStart, contentEnd, out)
            "chpl" -> parseChpl(source, contentStart, contentLen, out)
        }
    }

    private suspend fun parseMvhd(
        source: RandomAccessSource,
        start: Long,
        len: Long,
        out: MutableAudioMetadata,
    ) {
        if (len < 24L) return
        val buf = source.readAt(start, len.coerceAtMost(36L).toInt())
        if (buf.size < 20) return
        val version = buf.u8(0)
        val timescale: Long
        val duration: Long
        if (version == 1 && buf.size >= 32) {
            timescale = buf.u32BE(20)
            duration = buf.i64BE(24)
        } else {
            timescale = buf.u32BE(12)
            duration = buf.u32BE(16)
        }
        if (timescale > 0L && duration > 0L) {
            out.durationMs = (duration * 1000L) / timescale
        }
    }

    private suspend fun parseStsd(
        source: RandomAccessSource,
        start: Long,
        len: Long,
        out: MutableAudioMetadata,
    ) {
        // stsd FullBox content layout:
        //   0..3   version(1) + flags(3)
        //   4..7   entry_count(4)
        //   8..11  entry size(4)
        //   12..15 entry fourCC (alac / mp4a / fLaC / Opus)
        //   16..23 reserved(6) + data_reference_index(2)
        //   24..31 reserved(8)
        //   32..33 channelcount(2)
        //   34..35 samplesize(2)
        //   36..39 pre_defined(2) + reserved(2)
        //   40..43 samplerate (16.16 fixed point; integer Hz in 40..41)
        //   44..   codec-specific child boxes (alac / esds / dfLa / dOps)
        if (len < 44L) return
        val buf = source.readAt(start, len.coerceAtMost(512L).toInt())
        if (buf.size < 44) return
        val entryType = buf.ascii(12, 4)
        when (entryType) {
            "alac" -> {
                out.codec = "ALAC"
                out.bitDepth = buf.u16BE(34).takeIf { it in 8..32 }
            }
            "mp4a" -> out.codec = "AAC"
            "fLaC" -> {
                out.codec = "FLAC"
                out.bitDepth = buf.u16BE(34).takeIf { it in 8..32 }
            }
            "Opus" -> {
                out.codec = "Opus"
                out.sampleRateHz = 48_000
            }
            else -> return
        }
        out.channels = buf.u16BE(32).takeIf { it in 1..16 }
        val entrySampleRate = buf.u16BE(40)
        if (entrySampleRate >= 1_000) out.sampleRateHz = entrySampleRate
        if (entryType == "alac") parseAlacMagicCookie(buf, out)
        if (entryType == "fLaC") parseMp4FlacConfig(buf, out)
    }

    private fun parseAlacMagicCookie(stsdBuf: ByteArray, out: MutableAudioMetadata) {
        var pos = 44
        while (pos <= stsdBuf.size - 8) {
            val childSizeLong = stsdBuf.u32BE(pos)
            val childType = stsdBuf.ascii(pos + 4, 4)
            if (childSizeLong < 8L || childSizeLong > (stsdBuf.size - pos).toLong()) break
            val childSize = childSizeLong.toInt()
            if (childType == "alac" && childSize >= 36) {
                // FullBox header: size(4) + "alac"(4) + version/flags(4) -> 24-byte ALACSpecificConfig at +12
                val cfg = pos + 12
                val bitDepth = stsdBuf.u8(cfg + 5)
                if (bitDepth == 8 || bitDepth == 16 || bitDepth == 20 || bitDepth == 24 || bitDepth == 32) {
                    out.bitDepth = bitDepth
                }
                val channels = stsdBuf.u8(cfg + 9)
                if (channels in 1..16) out.channels = channels
                val sampleRate = stsdBuf.u32BE(cfg + 20)
                if (sampleRate in 1_000L..Int.MAX_VALUE.toLong()) out.sampleRateHz = sampleRate.toInt()
                return
            }
            pos += childSize
        }
    }

    private fun parseMp4FlacConfig(stsdBuf: ByteArray, out: MutableAudioMetadata) {
        var pos = 44
        while (pos <= stsdBuf.size - 8) {
            val childSizeLong = stsdBuf.u32BE(pos)
            val childType = stsdBuf.ascii(pos + 4, 4)
            if (childSizeLong < 8L || childSizeLong > (stsdBuf.size - pos).toLong()) break
            val childSize = childSizeLong.toInt()
            if (childType == "dfLa" && childSize >= 50) {
                // size(4) + "dfLa"(4) + version/flags(4) + FLAC block header(4) + 34-byte STREAMINFO
                val si = pos + 16
                val b10 = stsdBuf.u8(si + 10)
                val b11 = stsdBuf.u8(si + 11)
                val b12 = stsdBuf.u8(si + 12)
                val b13 = stsdBuf.u8(si + 13)
                val sampleRate = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
                val channels = ((b12 ushr 1) and 0x07) + 1
                val bitDepth = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
                if (sampleRate >= 1_000) out.sampleRateHz = sampleRate
                if (channels in 1..16) out.channels = channels
                if (bitDepth in 4..32) out.bitDepth = bitDepth
                return
            }
            pos += childSize
        }
    }

    private suspend fun parseIlst(
        source: RandomAccessSource,
        start: Long,
        end: Long,
        out: MutableAudioMetadata,
    ) {
        var pos = start
        var iterations = 0
        while (pos + 8L <= end && iterations++ < MAX_BOX_ITERATIONS) {
            val head = source.readAt(pos, 8)
            if (head.size < 8) break
            val itemSize = head.u32BE(0)
            val atomType = head.ascii(4, 4)
            if (itemSize < 8L || itemSize > end - pos) break
            val itemStart = pos + 8L
            val itemEnd = pos + itemSize

            if (atomType == "covr") {
                parseCovrItem(source, itemStart, itemEnd, out)
            } else if (itemSize <= MAX_ATOM_READ_BYTES) {
                val payload = source.readAt(itemStart, (itemEnd - itemStart).toInt())
                if (atomType == "----") {
                    parseFreeformAtom(payload, out)
                } else {
                    parseStandardIlstItem(atomType, payload, out)
                }
            }
            pos = itemEnd
        }
    }

    private suspend fun parseCovrItem(
        source: RandomAccessSource,
        start: Long,
        end: Long,
        out: MutableAudioMetadata,
    ) {
        if (out.artwork != null || start + 16L > end) return
        val dataHead = source.readAt(start, 16)
        if (dataHead.size < 16 || dataHead.ascii(4, 4) != "data") return
        val dataSize = dataHead.u32BE(0)
        if (dataSize <= 16L || dataSize > end - start || dataSize - 16L > Int.MAX_VALUE.toLong()) return
        val typeFlag = dataHead.u32BE(8).toInt()
        val mime = when (typeFlag) {
            13 -> "image/jpeg"
            14 -> "image/png"
            else -> null
        }
        out.artwork = EmbeddedArtworkRef(
            offset = start + 16L,
            length = (dataSize - 16L).toInt(),
            mimeType = mime,
        )
    }

    private fun parseStandardIlstItem(type: String, payload: ByteArray, out: MutableAudioMetadata) {
        val dataPayloads = extractAllDataAtoms(payload)
        if (dataPayloads.isEmpty()) return
        when (type) {
            "\u00A9nam" -> if (out.title == null) out.title = dataPayloads.first().decodeUtf8()
            "\u00A9ART" -> dataPayloads.forEach { out.artists += it.decodeUtf8() }
            "\u00A9alb" -> if (out.album == null) out.album = dataPayloads.first().decodeUtf8()
            "aART" -> dataPayloads.forEach { out.albumArtists += it.decodeUtf8() }
            "\u00A9gen" -> dataPayloads.forEach { out.genres += it.decodeUtf8() }
            "gnre" -> {
                val bytes = dataPayloads.first()
                if (bytes.size >= 2) {
                    Id3Parser.genreNameOrNull(bytes.u16BE(0) - 1)?.let { out.genres += it }
                }
            }
            "\u00A9day" -> out.setDateText(dataPayloads.first().decodeUtf8())
            "\u00A9lyr" -> if (out.embeddedLyrics == null) {
                out.embeddedLyrics = LrcParser.parse(dataPayloads.first().decodeUtf8())
            }
            "trkn" -> {
                val bytes = dataPayloads.first()
                if (bytes.size >= 4 && out.trackNumber == null) {
                    out.trackNumber = bytes.u16BE(2).takeIf { it > 0 }
                }
            }
            "disk" -> {
                val bytes = dataPayloads.first()
                if (bytes.size >= 4 && out.discNumber == null) {
                    out.discNumber = bytes.u16BE(2).takeIf { it > 0 }
                }
            }
        }
    }

    private fun parseFreeformAtom(payload: ByteArray, out: MutableAudioMetadata) {
        var mean = ""
        var name = ""
        val values = mutableListOf<String>()
        var pos = 0
        while (pos <= payload.size - 8) {
            val sizeLong = payload.u32BE(pos)
            val subType = payload.ascii(pos + 4, 4)
            if (sizeLong < 8L || sizeLong > (payload.size - pos).toLong()) break
            val size = sizeLong.toInt()
            when (subType) {
                "mean" -> if (size > 12) mean = payload.decodeUtf8(pos + 12, size - 12).trim()
                "name" -> if (size > 12) name = payload.decodeUtf8(pos + 12, size - 12).trim()
                "data" -> if (size > 16) values += payload.decodeUtf8(pos + 16, size - 16).trim()
            }
            pos += size
        }
        if (values.isEmpty() || name.isEmpty()) return
        val firstValue = values.first()
        if (mean.equals(EchoOriginMetadata.ECHO_ORIGIN_MP4_MEAN, ignoreCase = true) &&
            name.equals(EchoOriginMetadata.ECHO_ORIGIN_MP4_NAME, ignoreCase = true)
        ) {
            if (out.origin == null) out.origin = EchoOriginMetadata.decodeOrNull(firstValue)
            return
        }
        val upperName = name.uppercase()
        when {
            upperName == EchoOriginMetadata.ECHO_ORIGIN_TAG_KEY -> {
                if (out.origin == null) out.origin = EchoOriginMetadata.decodeOrNull(firstValue)
            }
            upperName.startsWith("REPLAYGAIN_") || upperName.startsWith("R128_") -> {
                out.applyReplayGainTag(upperName, firstValue)
            }
            upperName == "LYRICS" && out.embeddedLyrics == null -> {
                out.embeddedLyrics = LrcParser.parse(firstValue)
            }
        }
    }

    private fun extractAllDataAtoms(payload: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        var pos = 0
        while (pos <= payload.size - 16) {
            val sizeLong = payload.u32BE(pos)
            val subType = payload.ascii(pos + 4, 4)
            if (sizeLong < 16L || sizeLong > (payload.size - pos).toLong()) break
            val size = sizeLong.toInt()
            if (subType == "data") {
                result += payload.copyOfRange(pos + 16, pos + size)
            }
            pos += size
        }
        return result
    }

    private suspend fun parseChpl(
        source: RandomAccessSource,
        start: Long,
        len: Long,
        out: MutableAudioMetadata,
    ) {
        if (len < 9L || len > 128 * 1024L) return
        val buf = source.readAt(start, len.toInt())
        if (buf.size < 9) return
        val version = buf.u8(0)
        var pos = if (version == 1) 8 else 4
        if (pos >= buf.size) return
        val count = buf.u8(pos)
        pos += 1
        val raw = mutableListOf<Pair<Long, String>>()
        for (i in 0 until count) {
            if (pos + 9 > buf.size) break
            val start100Ns = buf.i64BE(pos)
            pos += 8
            val nameLen = buf.u8(pos)
            pos += 1
            if (pos + nameLen > buf.size) break
            val name = buf.decodeUtf8(pos, nameLen).trim()
            pos += nameLen
            raw += (start100Ns / 10_000L) to name.ifEmpty { "Chapter ${i + 1}" }
        }
        for (i in raw.indices) {
            val (startMs, name) = raw[i]
            val endMs = raw.getOrNull(i + 1)?.first?.takeIf { it > startMs }
            out.chapters += Chapter(name = name, startMs = startMs, endMs = endMs)
        }
    }

    suspend fun parseWav(source: RandomAccessSource, out: MutableAudioMetadata) {
        out.codec = "WAV"
        out.mimeType = "audio/wav"
        val fileEnd = if (source.size > 0L) source.size else return
        var pos = 12L // skip RIFF + size + WAVE
        var byteRate = 0L
        var dataSize = 0L
        var chunksRead = 0

        while (pos + 8L <= fileEnd && chunksRead++ < MAX_BOX_ITERATIONS) {
            val head = source.readAt(pos, 8)
            if (head.size < 8) break
            val chunkId = head.ascii(0, 4)
            val chunkSize = head.u32LE(4)
            val chunkStart = pos + 8L
            if (chunkSize < 0L || chunkSize > fileEnd - chunkStart + 1L) break

            when (chunkId) {
                "fmt " -> if (chunkSize >= 16L) {
                    val fmt = source.readAt(chunkStart, 16)
                    if (fmt.size >= 16) {
                        out.channels = fmt.u16LE(2)
                        out.sampleRateHz = fmt.u32LE(4).toInt()
                        byteRate = fmt.u32LE(8)
                        out.bitDepth = fmt.u16LE(14).takeIf { it > 0 }
                        if (byteRate > 0L) out.bitrateKbps = ((byteRate * 8L) / 1000L).toInt()
                    }
                }
                "data" -> dataSize = chunkSize
                "LIST" -> if (chunkSize in 4L..256 * 1024L) {
                    val listBuf = source.readAt(chunkStart, chunkSize.toInt())
                    if (listBuf.size >= 4 && listBuf.ascii(0, 4) == "INFO") {
                        parseRiffInfo(listBuf, out)
                    }
                }
                "id3 ", "ID3 " -> Id3Parser.parseId3v2Chunk(source, chunkStart, out)
            }
            val padded = if ((chunkSize and 1L) == 1L) chunkSize + 1L else chunkSize
            val nextPos = chunkStart + padded
            if (nextPos <= pos) break
            pos = nextPos
        }
        if (byteRate > 0L && dataSize > 0L && out.durationMs == null) {
            out.durationMs = (dataSize * 1000L) / byteRate
        }
    }

    private fun parseRiffInfo(buf: ByteArray, out: MutableAudioMetadata) {
        var pos = 4
        var iterations = 0
        while (pos <= buf.size - 8 && iterations++ < MAX_BOX_ITERATIONS) {
            val id = buf.ascii(pos, 4)
            val sizeLong = buf.u32LE(pos + 4)
            val start = pos + 8
            if (sizeLong <= 0L || sizeLong > (buf.size - start).toLong()) break
            val size = sizeLong.toInt()
            val text = buf.decodeLatin1(start, size).trimEnd('\u0000').trim()
            if (text.isNotEmpty()) {
                when (id) {
                    "INAM" -> if (out.title == null) out.title = text
                    "IART" -> out.artists += text
                    "IPRD" -> if (out.album == null) out.album = text
                    "IGNR" -> out.genres += text
                    "ICRD" -> out.setDateText(text)
                    "ITRK" -> if (out.trackNumber == null) out.trackNumber = parseIndexFraction(text)
                }
            }
            val padded = sizeLong + (sizeLong and 1L)
            if (padded > (buf.size - start).toLong()) break
            pos = start + padded.toInt()
        }
    }
}

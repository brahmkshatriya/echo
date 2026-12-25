package dev.brahmkshatriya.echo.offline.audio

/**
 * Pure-Kotlin FLAC and Ogg (Vorbis / Opus) header & tag parsers.
 * Reads only header blocks + final Ogg page for exact duration without loading full streams.
 */
internal object FlacAndOggParser {
    private const val MAX_FLAC_BLOCKS = 128
    private const val MAX_VORBIS_COMMENT_BYTES = 2 * 1024 * 1024
    private const val OGG_HEADER_READ_BYTES = 128 * 1024
    private const val OGG_TAIL_READ_BYTES = 65_536

    suspend fun parseFlac(
        source: RandomAccessSource,
        out: MutableAudioMetadata,
        flacOffset: Long = 0L,
    ) {
        out.codec = "FLAC"
        out.mimeType = "audio/flac"
        var pos = flacOffset + 4L // skip "fLaC"
        for (i in 0 until MAX_FLAC_BLOCKS) {
            val blockHead = source.readAt(pos, 4)
            if (blockHead.size < 4) break
            val headerByte = blockHead.u8(0)
            val isLast = (headerByte and 0x80) != 0
            val blockType = headerByte and 0x7F
            val length = blockHead.u24BE(1)
            val payloadOffset = pos + 4L
            if (length < 0) break

            when (blockType) {
                0 -> if (length >= 34) {
                    parseFlacStreamInfo(source.readAt(payloadOffset, 34), source.size, out)
                }
                4 -> if (length in 8..MAX_VORBIS_COMMENT_BYTES) {
                    val comment = source.readAt(payloadOffset, length)
                    VorbisCommentParser.parseComments(comment, 0, out)
                }
                6 -> if (out.artwork == null && length >= 32) {
                    val picPreview = source.readAt(payloadOffset, length.coerceAtMost(2048))
                    VorbisCommentParser.parseFlacPictureBlock(picPreview, payloadOffset)?.let {
                        out.artwork = it
                    }
                }
            }
            pos = payloadOffset + length
            if (isLast) break
        }
    }

    private fun parseFlacStreamInfo(info: ByteArray, fileSize: Long, out: MutableAudioMetadata) {
        if (info.size < 18) return
        val packed = (info.u8(10).toLong() shl 56) or
            (info.u8(11).toLong() shl 48) or
            (info.u8(12).toLong() shl 40) or
            (info.u8(13).toLong() shl 32) or
            (info.u8(14).toLong() shl 24) or
            (info.u8(15).toLong() shl 16) or
            (info.u8(16).toLong() shl 8) or
            info.u8(17).toLong()
        val sampleRate = ((packed ushr 44) and 0xFFFFFL).toInt()
        val channels = (((packed ushr 41) and 0x7L) + 1L).toInt()
        val bitDepth = (((packed ushr 36) and 0x1FL) + 1L).toInt()
        val totalSamples = packed and 0xFFFFFFFFFL

        if (sampleRate > 0) out.sampleRateHz = sampleRate
        out.channels = channels
        out.bitDepth = bitDepth
        if (sampleRate > 0 && totalSamples > 0L) {
            val durMs = (totalSamples * 1000L) / sampleRate.toLong()
            out.durationMs = durMs
            if (fileSize > 0L && durMs > 0L) {
                out.bitrateKbps = ((fileSize * 8L) / durMs).toInt().takeIf { it > 0 }
            }
        }
    }

    suspend fun parseOgg(source: RandomAccessSource, out: MutableAudioMetadata) {
        val head = source.readAt(0L, OGG_HEADER_READ_BYTES)
        var packets = readInitialOggPackets(head)
        if (packets.size < 2 && head.size >= OGG_HEADER_READ_BYTES && source.size > head.size.toLong()) {
            val expandedLen = source.size.coerceAtMost(MAX_VORBIS_COMMENT_BYTES.toLong()).toInt()
            packets = readInitialOggPackets(source.readAt(0L, expandedLen))
        }
        if (packets.isEmpty()) return

        val first = packets[0]
        var granuleSampleRate = 0L
        var preSkip = 0L
        var opusOutputGainQ78 = 0

        when {
            first.size >= 19 && first.ascii(0, 8) == "OpusHead" -> {
                out.codec = "Opus"
                out.mimeType = "audio/opus"
                out.channels = first.u8(9)
                preSkip = first.u16LE(10).toLong()
                out.sampleRateHz = 48_000
                opusOutputGainQ78 = first.u16LE(16).toShort().toInt()
                granuleSampleRate = 48_000L
                val second = packets.getOrNull(1)
                if (second != null && second.size >= 16 && second.ascii(0, 8) == "OpusTags") {
                    VorbisCommentParser.parseComments(second, 8, out, opusOutputGainQ78)
                }
            }
            first.size >= 30 && first[0] == 1.toByte() && first.ascii(1, 6) == "vorbis" -> {
                out.codec = "Vorbis"
                out.mimeType = "audio/ogg"
                out.channels = first.u8(11)
                val sr = first.u32LE(12).toInt()
                out.sampleRateHz = sr
                val nominalBitrate = first.u32LE(20).toInt()
                if (nominalBitrate > 0) out.bitrateKbps = nominalBitrate / 1000
                granuleSampleRate = sr.toLong()
                val second = packets.getOrNull(1)
                if (second != null && second.size >= 15 && second[0] == 3.toByte() && second.ascii(1, 6) == "vorbis") {
                    VorbisCommentParser.parseComments(second, 7, out)
                }
            }
        }

        if (granuleSampleRate > 0L && source.size > 0L) {
            val lastGranule = findLastOggGranulePosition(source)
            if (lastGranule != null && lastGranule > preSkip) {
                val durMs = ((lastGranule - preSkip) * 1000L) / granuleSampleRate
                out.durationMs = durMs
                if (out.bitrateKbps == null && durMs > 0L) {
                    out.bitrateKbps = ((source.size * 8L) / durMs).toInt().takeIf { it > 0 }
                }
            }
        }
    }

    private fun readInitialOggPackets(buf: ByteArray): List<ByteArray> {
        val maxPackets = 2
        val packets = mutableListOf<ByteArray>()
        val sliceStarts = mutableListOf<Int>()
        val sliceLengths = mutableListOf<Int>()
        var packetLen = 0
        var pos = 0

        while (pos <= buf.size - 27 && packets.size < maxPackets) {
            if (buf.ascii(pos, 4) != "OggS") break
            val segCount = buf.u8(pos + 26)
            val segTableStart = pos + 27
            val bodyStart = segTableStart + segCount
            if (bodyStart > buf.size) break

            var dataPos = bodyStart
            for (s in 0 until segCount) {
                val segLen = buf.u8(segTableStart + s)
                if (segLen > buf.size - dataPos) return packets
                if (segLen > MAX_VORBIS_COMMENT_BYTES - packetLen) return packets
                if (segLen > 0) {
                    sliceStarts += dataPos
                    sliceLengths += segLen
                    packetLen += segLen
                }
                dataPos += segLen
                if (segLen < 255) {
                    packets += assemblePacket(buf, sliceStarts, sliceLengths, packetLen)
                    sliceStarts.clear()
                    sliceLengths.clear()
                    packetLen = 0
                    if (packets.size >= maxPackets) return packets
                }
            }
            pos = dataPos
        }
        return packets
    }

    private fun assemblePacket(
        buf: ByteArray,
        sliceStarts: List<Int>,
        sliceLengths: List<Int>,
        totalLen: Int,
    ): ByteArray {
        if (totalLen <= 0) return ByteArray(0)
        val out = ByteArray(totalLen)
        var dst = 0
        for (i in sliceStarts.indices) {
            val start = sliceStarts[i]
            val len = sliceLengths[i]
            buf.copyInto(out, destinationOffset = dst, startIndex = start, endIndex = start + len)
            dst += len
        }
        return out
    }

    private suspend fun findLastOggGranulePosition(source: RandomAccessSource): Long? {
        val readLen = source.size.coerceAtMost(OGG_TAIL_READ_BYTES.toLong()).toInt()
        val tail = source.readAt(source.size - readLen, readLen)
        for (i in tail.size - 27 downTo 0) {
            if (tail[i] == 'O'.code.toByte() &&
                tail[i + 1] == 'g'.code.toByte() &&
                tail[i + 2] == 'g'.code.toByte() &&
                tail[i + 3] == 'S'.code.toByte()
            ) {
                val granule = tail.i64LE(i + 6)
                if (granule >= 0L) return granule
            }
        }
        return null
    }
}

package dev.brahmkshatriya.echo.offline.audio

/**
 * Pure-Kotlin FLAC and Ogg (Vorbis / Opus) header & tag parsers.
 * Reads only header blocks + final Ogg page for exact duration without loading full streams.
 */
internal object FlacAndOggParser {
    private const val MAX_FLAC_BLOCKS = 128
    private const val MAX_VORBIS_COMMENT_BYTES = 8 * 1024 * 1024
    private const val MAX_OGG_HEADER_PAGES = 4096
    private const val FLAC_PICTURE_INITIAL_PREVIEW_BYTES = 4096
    private const val FLAC_PICTURE_MAX_HEADER_BYTES = 64 * 1024
    private const val OGG_TAIL_INITIAL_READ_BYTES = 16_384
    private const val OGG_TAIL_FALLBACK_READ_BYTES = 65_536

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
                6 -> if (!out.artworkIsFrontCover && length >= 32) {
                    parseFlacPictureMetadataBlock(source, payloadOffset, length, out)
                }
            }
            pos = payloadOffset + length
            if (isLast) break
        }
    }

    private suspend fun parseFlacPictureMetadataBlock(
        source: RandomAccessSource,
        payloadOffset: Long,
        length: Int,
        out: MutableAudioMetadata,
    ) {
        val initialLen = length.coerceAtMost(FLAC_PICTURE_INITIAL_PREVIEW_BYTES)
        var picPreview = source.readAt(payloadOffset, initialLen)
        val parsed = VorbisCommentParser.parseFlacPictureWithType(picPreview, payloadOffset)
        if (parsed != null) {
            out.offerArtwork(parsed.ref, parsed.pictureType)
            return
        }
        if (length > initialLen) {
            val neededHeader = VorbisCommentParser.estimateFlacPictureHeaderBytes(picPreview)
                ?.coerceAtMost(length)
                ?.coerceAtMost(FLAC_PICTURE_MAX_HEADER_BYTES)
                ?: length.coerceAtMost(FLAC_PICTURE_MAX_HEADER_BYTES)
            if (neededHeader > picPreview.size) {
                picPreview = source.readAt(payloadOffset, neededHeader)
                VorbisCommentParser.parseFlacPictureWithType(picPreview, payloadOffset)?.let {
                    out.offerArtwork(it.ref, it.pictureType)
                }
            }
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
        val packets = readInitialOggPackets(source)
        if (packets.isEmpty()) return

        val first = packets[0]
        var granuleSampleRate = 0L
        var preSkip = 0L

        when {
            first.size >= 19 && first.ascii(0, 8) == "OpusHead" -> {
                out.codec = "Opus"
                out.mimeType = "audio/opus"
                out.channels = first.u8(9)
                preSkip = first.u16LE(10).toLong()
                out.sampleRateHz = 48_000
                val opusOutputGainQ78 = first.u16LE(16).toShort().toInt()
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
            val lastGranule = source.precomputedOggTailGranule ?: findLastOggGranulePosition(source)
            if (lastGranule != null && lastGranule > preSkip) {
                val durMs = ((lastGranule - preSkip) * 1000L) / granuleSampleRate
                out.durationMs = durMs
                if (out.bitrateKbps == null && durMs > 0L) {
                    out.bitrateKbps = ((source.size * 8L) / durMs).toInt().takeIf { it > 0 }
                }
            }
        }
    }

    /**
     * Reads only the first two Ogg packets page-by-page through [source]'s block cache so files
     * with embedded cover art in Vorbis comments never trigger redundant multi-MB speculative reads.
     */
    private suspend fun readInitialOggPackets(source: RandomAccessSource): List<ByteArray> {
        val maxPackets = 2
        val packets = mutableListOf<ByteArray>()
        val chunks = mutableListOf<ByteArray>()
        var packetLen = 0
        var pos = 0L
        var pagesRead = 0
        val fileLimit = if (source.size > 0L) source.size else Long.MAX_VALUE

        while (pos + 27L <= fileLimit && packets.size < maxPackets && pagesRead < MAX_OGG_HEADER_PAGES) {
            val pageHead = source.readAt(pos, 27)
            if (pageHead.size < 27 || pageHead.ascii(0, 4) != "OggS") break
            val segCount = pageHead.u8(26)
            val segTable = if (segCount > 0) source.readAt(pos + 27L, segCount) else ByteArray(0)
            if (segTable.size < segCount) break

            var pageBodyLen = 0
            for (s in 0 until segCount) pageBodyLen += segTable.u8(s)
            val bodyStart = pos + 27L + segCount.toLong()
            if (pageBodyLen > MAX_VORBIS_COMMENT_BYTES || bodyStart + pageBodyLen.toLong() > fileLimit) break
            val pageBody = if (pageBodyLen > 0) source.readAt(bodyStart, pageBodyLen) else ByteArray(0)
            if (pageBody.size < pageBodyLen) break

            var dataPos = 0
            var sliceStart = 0
            for (s in 0 until segCount) {
                val segLen = segTable.u8(s)
                if (segLen > MAX_VORBIS_COMMENT_BYTES - packetLen) return packets
                dataPos += segLen
                packetLen += segLen
                if (segLen < 255) {
                    if (dataPos > sliceStart) chunks += pageBody.copyOfRange(sliceStart, dataPos)
                    packets += joinChunks(chunks, packetLen)
                    chunks.clear()
                    packetLen = 0
                    sliceStart = dataPos
                    if (packets.size >= maxPackets) return packets
                }
            }
            if (dataPos > sliceStart) chunks += pageBody.copyOfRange(sliceStart, dataPos)
            pos = bodyStart + pageBodyLen.toLong()
            pagesRead++
        }
        return packets
    }

    private fun joinChunks(chunks: List<ByteArray>, totalLen: Int): ByteArray {
        if (totalLen <= 0) return ByteArray(0)
        if (chunks.size == 1 && chunks[0].size == totalLen) return chunks[0]
        val out = ByteArray(totalLen)
        var dst = 0
        for (chunk in chunks) {
            chunk.copyInto(out, destinationOffset = dst)
            dst += chunk.size
        }
        return out
    }

    private suspend fun findLastOggGranulePosition(source: RandomAccessSource): Long? {
        val initialLen = source.size.coerceAtMost(OGG_TAIL_INITIAL_READ_BYTES.toLong()).toInt()
        findLastOggGranuleInTail(source.readAt(source.size - initialLen, initialLen))?.let { return it }
        if (source.size <= OGG_TAIL_INITIAL_READ_BYTES.toLong()) return null
        val fallbackLen = source.size.coerceAtMost(OGG_TAIL_FALLBACK_READ_BYTES.toLong()).toInt()
        return findLastOggGranuleInTail(source.readAt(source.size - fallbackLen, fallbackLen))
    }

    private fun findLastOggGranuleInTail(tail: ByteArray): Long? {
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

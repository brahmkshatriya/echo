package dev.brahmkshatriya.echo.host

internal class HostOggSliceInfo(
    val headerBytes: ByteArray?,
    val tailGranule: Long?,
)

/**
 * Pure-Kotlin Ogg (Vorbis / Opus / FLAC-in-Ogg) header page collector and tail granule reader.
 *
 * Reads only the Ogg pages covering the first two packets (identification + comment header,
 * capped at [MAX_OGG_HEADER_BYTES]) and scans the trailing bytes for the last valid Ogg granule
 * position so extensions can parse metadata and exact durations in a single host call.
 */
internal object HostOggHeaderReader {
    internal const val MAX_OGG_HEADER_BYTES: Int = 8 * 1024 * 1024

    private const val INITIAL_OGG_PROBE_BYTES: Int = 64 * 1024
    private const val STEP_ONE_READ_BYTES: Int = 512 * 1024
    private const val STEP_TWO_READ_BYTES: Int = 2 * 1024 * 1024
    private const val MAX_OGG_PAGES: Int = 4096
    private const val TAIL_FALLBACK_BYTES: Int = 64 * 1024
    private const val MIN_OGG_PAGE_HEADER_BYTES: Int = 27

    private data class OggHeaderScan(
        val completedTwoPackets: Boolean,
        val endOffset: Int,
        val validPages: Int,
        val needsMoreBytes: Boolean,
    )

    internal suspend fun readOggSliceInfo(
        initialHead: ByteArray,
        initialTail: ByteArray,
        fileSize: Long,
        readRange: suspend (offset: Long, length: Int) -> ByteArray,
    ): HostOggSliceInfo? {
        if (fileSize < MIN_OGG_PAGE_HEADER_BYTES.toLong()) return null

        val seedHead = ensureInitialHead(initialHead, fileSize, readRange)
        if (!hasOggCapturePattern(seedHead, 0)) return null

        val headerBytes = readOggHeaderPages(seedHead, fileSize, readRange)
        val tailGranule = findLastOggGranule(initialTail, fileSize, readRange)
        return HostOggSliceInfo(
            headerBytes = headerBytes,
            tailGranule = tailGranule,
        )
    }

    internal suspend fun readOggHeaderPages(
        initialHead: ByteArray,
        fileSize: Long,
        readRange: suspend (offset: Long, length: Int) -> ByteArray,
    ): ByteArray? {
        if (!hasOggCapturePattern(initialHead, 0)) return null

        var buffer = initialHead
        var scan = scanFirstTwoPacketPages(buffer)
        if (!scan.completedTwoPackets && scan.needsMoreBytes && fileSize > buffer.size.toLong()) {
            val limits = intArrayOf(STEP_ONE_READ_BYTES, STEP_TWO_READ_BYTES, MAX_OGG_HEADER_BYTES)
            for (limit in limits) {
                if (scan.completedTwoPackets || !scan.needsMoreBytes) break
                val targetLen = minOf(fileSize, limit.toLong()).toInt()
                if (targetLen <= buffer.size) continue
                val extra = readRange(buffer.size.toLong(), targetLen - buffer.size)
                if (extra.isEmpty()) break
                buffer = appendBytes(buffer, extra)
                scan = scanFirstTwoPacketPages(buffer)
            }
        }
        if (scan.validPages <= 0 || scan.endOffset <= 0) return null
        val clampedEnd = scan.endOffset.coerceAtMost(buffer.size)
        return if (clampedEnd == buffer.size) buffer else buffer.copyOf(clampedEnd)
    }

    internal suspend fun findLastOggGranule(
        initialTail: ByteArray,
        fileSize: Long,
        readRange: suspend (offset: Long, length: Int) -> ByteArray,
    ): Long? {
        findLastOggGranuleInTail(initialTail)?.let { return it }
        if (fileSize <= initialTail.size.toLong() || initialTail.size >= TAIL_FALLBACK_BYTES) {
            return null
        }
        val fallbackLen = minOf(fileSize, TAIL_FALLBACK_BYTES.toLong()).toInt()
        val fallbackTail = readRange((fileSize - fallbackLen.toLong()).coerceAtLeast(0L), fallbackLen)
        return findLastOggGranuleInTail(fallbackTail)
    }

    internal fun findLastOggGranuleInTail(tail: ByteArray): Long? {
        for (i in tail.size - MIN_OGG_PAGE_HEADER_BYTES downTo 0) {
            if (!hasOggCapturePattern(tail, i)) continue
            val granule = tail.i64LE(i + 6)
            if (granule >= 0L) return granule
        }
        return null
    }

    private suspend fun ensureInitialHead(
        initialHead: ByteArray,
        fileSize: Long,
        readRange: suspend (offset: Long, length: Int) -> ByteArray,
    ): ByteArray {
        if (initialHead.size >= MIN_OGG_PAGE_HEADER_BYTES) return initialHead
        if (initialHead.size >= 4 && !hasOggCapturePattern(initialHead, 0)) return initialHead
        val probeLen = minOf(fileSize, INITIAL_OGG_PROBE_BYTES.toLong()).toInt()
        if (probeLen <= initialHead.size) return initialHead
        return readRange(0L, probeLen)
    }

    private fun scanFirstTwoPacketPages(buf: ByteArray): OggHeaderScan {
        var pos = 0
        var pages = 0
        var packets = 0
        var packetLen = 0
        var hitNonOggMagic = false

        while (pos + MIN_OGG_PAGE_HEADER_BYTES <= buf.size && packets < 2 && pages < MAX_OGG_PAGES) {
            if (!hasOggCapturePattern(buf, pos)) {
                hitNonOggMagic = true
                break
            }
            val segCount = buf.u8(pos + 26)
            val segTableStart = pos + MIN_OGG_PAGE_HEADER_BYTES
            val bodyStart = segTableStart + segCount
            if (bodyStart > buf.size) {
                return OggHeaderScan(
                    completedTwoPackets = false,
                    endOffset = pos,
                    validPages = pages,
                    needsMoreBytes = true,
                )
            }

            var bodyLen = 0
            for (s in 0 until segCount) {
                bodyLen += buf.u8(segTableStart + s)
            }
            val pageEnd = bodyStart + bodyLen
            if (pageEnd > buf.size) {
                return OggHeaderScan(
                    completedTwoPackets = false,
                    endOffset = pos,
                    validPages = pages,
                    needsMoreBytes = true,
                )
            }

            for (s in 0 until segCount) {
                val segLen = buf.u8(segTableStart + s)
                if (segLen > MAX_OGG_HEADER_BYTES - packetLen) {
                    return OggHeaderScan(
                        completedTwoPackets = false,
                        endOffset = pos,
                        validPages = pages,
                        needsMoreBytes = false,
                    )
                }
                packetLen += segLen
                if (segLen < 255) {
                    packets++
                    packetLen = 0
                    if (packets >= 2) {
                        return OggHeaderScan(
                            completedTwoPackets = true,
                            endOffset = pageEnd,
                            validPages = pages + 1,
                            needsMoreBytes = false,
                        )
                    }
                }
            }
            pos = pageEnd
            pages++
        }

        val needsMore = !hitNonOggMagic &&
            packets < 2 &&
            pages < MAX_OGG_PAGES &&
            buf.size < MAX_OGG_HEADER_BYTES
        return OggHeaderScan(
            completedTwoPackets = packets >= 2,
            endOffset = pos,
            validPages = pages,
            needsMoreBytes = needsMore,
        )
    }

    private fun appendBytes(head: ByteArray, tail: ByteArray): ByteArray {
        val combined = ByteArray(head.size + tail.size)
        head.copyInto(combined, destinationOffset = 0)
        tail.copyInto(combined, destinationOffset = head.size)
        return combined
    }

    private fun hasOggCapturePattern(bytes: ByteArray, offset: Int): Boolean =
        offset >= 0 &&
            offset + 4 <= bytes.size &&
            bytes[offset] == 'O'.code.toByte() &&
            bytes[offset + 1] == 'g'.code.toByte() &&
            bytes[offset + 2] == 'g'.code.toByte() &&
            bytes[offset + 3] == 'S'.code.toByte()

    private fun ByteArray.u8(offset: Int): Int = this[offset].toInt() and 0xFF

    private fun ByteArray.u32LE(offset: Int): Long =
        u8(offset).toLong() or
            (u8(offset + 1).toLong() shl 8) or
            (u8(offset + 2).toLong() shl 16) or
            (u8(offset + 3).toLong() shl 24)

    private fun ByteArray.i64LE(offset: Int): Long =
        u32LE(offset) or (u32LE(offset + 4) shl 32)
}

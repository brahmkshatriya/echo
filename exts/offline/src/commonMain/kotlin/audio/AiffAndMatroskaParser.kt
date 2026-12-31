package dev.brahmkshatriya.echo.offline.audio

import dev.brahmkshatriya.echo.models.Chapter
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Pure-Kotlin metadata parsers for AIFF/AIFC (`FORM`) and WebM/Matroska (`EBML`) audio files.
 */
internal object AiffAndMatroskaParser {
    private const val MAX_TEXT_CHUNK_BYTES = 64 * 1024L
    private const val MAX_EBML_SECTION_BYTES = 256 * 1024L
    private const val MAX_EBML_CLUSTER_SKIP_STEPS = 1024
    private const val MAX_CHUNK_ITERATIONS = 4096
    private const val MAX_SEEK_TARGETS = 64

    // ---- AIFF / AIFC ----

    suspend fun parseAiff(source: RandomAccessSource, out: MutableAudioMetadata) {
        out.codec = "AIFF"
        out.mimeType = "audio/aiff"
        val fileEnd = if (source.size > 0L) source.size else return
        val formHead = source.readAt(0L, 12)
        if (formHead.size < 12 || formHead.ascii(0, 4) != "FORM") return
        val formType = formHead.ascii(8, 4)
        if (formType != "AIFF" && formType != "AIFC") return

        val declaredEnd = (8L + formHead.u32BE(4)).coerceAtMost(fileEnd)
        var pos = 12L
        var sampleFrames = 0L
        var ssndPayloadBytes = 0L
        var chunksRead = 0

        while (pos + 8L <= declaredEnd && chunksRead++ < MAX_CHUNK_ITERATIONS) {
            val head = source.readAt(pos, 8)
            if (head.size < 8) break
            val chunkId = head.ascii(0, 4)
            val chunkSize = head.u32BE(4)
            val chunkStart = pos + 8L
            if (chunkSize > fileEnd - chunkStart + 1L) break

            when (chunkId) {
                "COMM" -> {
                    val parsedFrames = parseAiffComm(source, chunkStart, chunkSize, out)
                    if (parsedFrames > 0L) sampleFrames = parsedFrames
                }
                "SSND" -> if (chunkSize > 8L) ssndPayloadBytes = chunkSize - 8L
                "NAME" -> if (out.title == null && chunkSize in 1L..MAX_TEXT_CHUNK_BYTES) {
                    val text = source.readAt(chunkStart, chunkSize.toInt()).decodeLatin1().trimEnd('\u0000').trim()
                    if (text.isNotEmpty()) out.title = text
                }
                "AUTH" -> if (chunkSize in 1L..MAX_TEXT_CHUNK_BYTES) {
                    val text = source.readAt(chunkStart, chunkSize.toInt()).decodeLatin1().trimEnd('\u0000').trim()
                    if (text.isNotEmpty()) out.artists += text
                }
                "ID3 ", "id3 " -> Id3Parser.parseId3v2Chunk(source, chunkStart, out)
            }
            val padded = chunkSize + (chunkSize and 1L)
            val nextPos = chunkStart + padded
            if (nextPos <= pos) break
            pos = nextPos
        }

        val sr = out.sampleRateHz ?: 0
        if (sr > 0 && sampleFrames > 0L && out.durationMs == null) {
            out.durationMs = (sampleFrames * 1000L) / sr.toLong()
        }
        val ch = out.channels ?: 0
        val bd = out.bitDepth ?: 0
        if (out.bitrateKbps == null) {
            out.bitrateKbps = when {
                sr > 0 && ch > 0 && bd > 0 -> ((sr.toLong() * ch.toLong() * bd.toLong()) / 1000L).toInt().takeIf { it > 0 }
                ssndPayloadBytes > 0L && (out.durationMs ?: 0L) > 0L -> ((ssndPayloadBytes * 8L) / out.durationMs!!).toInt().takeIf { it > 0 }
                else -> null
            }
        }
    }

    private suspend fun parseAiffComm(
        source: RandomAccessSource,
        chunkStart: Long,
        chunkSize: Long,
        out: MutableAudioMetadata,
    ): Long {
        if (chunkSize < 18L) return 0L
        val buf = source.readAt(chunkStart, chunkSize.coerceAtMost(26L).toInt())
        if (buf.size < 18) return 0L
        val channels = buf.u16BE(0)
        val sampleFrames = buf.u32BE(2)
        val bitDepth = buf.u16BE(6)
        val rawSampleRate = decodeAiffExtended80(buf)
        val sampleRate = if (rawSampleRate.isFinite() && rawSampleRate in 1_000.0..Int.MAX_VALUE.toDouble()) {
            rawSampleRate.roundToInt()
        } else {
            0
        }
        if (channels in 1..16) out.channels = channels
        if (bitDepth in 8..32) out.bitDepth = bitDepth
        if (sampleRate >= 1_000) out.sampleRateHz = sampleRate
        return sampleFrames
    }

    private fun decodeAiffExtended80(buf: ByteArray): Double {
        val expRaw = ((buf.u8(8) and 0x7F) shl 8) or buf.u8(9)
        val sign = if ((buf.u8(8) and 0x80) != 0) -1.0 else 1.0
        val hiMant = buf.u32BE(10)
        val loMant = buf.u32BE(14)
        if (expRaw == 0 && hiMant == 0L && loMant == 0L) return 0.0
        if (expRaw == 0x7FFF) return Double.NaN
        val exp = expRaw - 16383
        val mantissa = hiMant.toDouble() * 2.0.pow(-31) + loMant.toDouble() * 2.0.pow(-63)
        return sign * mantissa * 2.0.pow(exp)
    }

    // ---- WebM / Matroska (EBML) ----

    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_INFO = 0x1549A966L
    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_TAGS = 0x1254C367L
    private const val ID_ATTACHMENTS = 0x1941A469L
    private const val ID_CHAPTERS = 0x1043A770L
    private const val ID_CLUSTER = 0x1F43B675L

    private val INTERESTING_SEEK_IDS = setOf(
        ID_SEEK_HEAD,
        ID_INFO,
        ID_TRACKS,
        ID_TAGS,
        ID_ATTACHMENTS,
        ID_CHAPTERS,
    )

    private const val ID_TIMECODE_SCALE = 0x2AD7B1L
    private const val ID_DURATION = 0x4489L
    private const val ID_TITLE = 0x7BA9L

    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_TYPE = 0x83L
    private const val ID_CODEC_ID = 0x86L
    private const val ID_AUDIO = 0xE1L
    private const val ID_SAMPLING_FREQ = 0xB5L
    private const val ID_CHANNELS = 0x9FL
    private const val ID_BIT_DEPTH = 0x6264L

    private const val ID_TAG = 0x7373L
    private const val ID_SIMPLE_TAG = 0x67C8L
    private const val ID_TAG_NAME = 0x45A3L
    private const val ID_TAG_STRING = 0x4487L

    private const val ID_ATTACHED_FILE = 0x61A7L
    private const val ID_FILE_MIME_TYPE = 0x4660L
    private const val ID_FILE_DATA = 0x465CL

    private const val ID_EDITION_ENTRY = 0x45B9L
    private const val ID_CHAPTER_ATOM = 0xB6L
    private const val ID_CHAPTER_TIME_START = 0x91L
    private const val ID_CHAPTER_TIME_END = 0x92L
    private const val ID_CHAPTER_DISPLAY = 0x80L
    private const val ID_CHAP_STRING = 0x85L

    private class EbmlElement(
        val id: Long,
        val dataStart: Long,
        val dataSize: Long, // -1L when unknown/unbounded
        val endOffset: Long,
    )

    suspend fun parseMatroska(
        source: RandomAccessSource,
        fileName: String,
        out: MutableAudioMetadata,
    ) {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        out.mimeType = if (ext == "webm") "audio/webm" else "audio/x-matroska"
        val fileEnd = if (source.size > 0L) source.size else return

        val ebml = readEbmlHeader(source, 0L, fileEnd) ?: return
        if (ebml.id != ID_EBML) return
        val seg = readEbmlHeader(source, ebml.endOffset, fileEnd) ?: return
        if (seg.id != ID_SEGMENT) return

        val segEnd = if (seg.dataSize >= 0L) seg.endOffset.coerceAtMost(fileEnd) else fileEnd
        val visitedOffsets = hashSetOf<Long>()
        val pendingSeekTargets = ArrayDeque<Long>()
        var pos = seg.dataStart
        var steps = 0
        while (pos < segEnd && steps++ < MAX_EBML_CLUSTER_SKIP_STEPS) {
            val child = readEbmlHeader(source, pos, segEnd) ?: break
            if (child.id == ID_CLUSTER) {
                if (pendingSeekTargets.any { it > pos } || child.dataSize < 0L) break
            } else {
                dispatchMatroskaTopLevel(
                    source = source,
                    child = child,
                    segDataStart = seg.dataStart,
                    segEnd = segEnd,
                    visitedOffsets = visitedOffsets,
                    pendingSeekTargets = pendingSeekTargets,
                    out = out,
                )
            }
            if (child.dataSize < 0L || child.endOffset <= pos) break
            pos = child.endOffset
        }

        var seekSteps = 0
        while (pendingSeekTargets.isNotEmpty() && seekSteps++ < MAX_SEEK_TARGETS) {
            val targetOffset = pendingSeekTargets.removeFirst()
            if (targetOffset < seg.dataStart || targetOffset >= segEnd) continue
            val target = readEbmlHeader(source, targetOffset, segEnd) ?: continue
            dispatchMatroskaTopLevel(
                source = source,
                child = target,
                segDataStart = seg.dataStart,
                segEnd = segEnd,
                visitedOffsets = visitedOffsets,
                pendingSeekTargets = pendingSeekTargets,
                out = out,
            )
        }

        if (out.bitrateKbps == null && out.durationMs != null && out.durationMs!! > 0L && fileEnd > 0L) {
            out.bitrateKbps = ((fileEnd * 8L) / out.durationMs!!).toInt().takeIf { it > 0 }
        }
    }

    private suspend fun dispatchMatroskaTopLevel(
        source: RandomAccessSource,
        child: EbmlElement,
        segDataStart: Long,
        segEnd: Long,
        visitedOffsets: MutableSet<Long>,
        pendingSeekTargets: ArrayDeque<Long>,
        out: MutableAudioMetadata,
    ) {
        if (!visitedOffsets.add(child.dataStart)) return
        when (child.id) {
            ID_SEEK_HEAD -> parseSeekHeadElement(source, child, segDataStart, segEnd, pendingSeekTargets)
            ID_INFO -> parseInfoElement(source, child, out)
            ID_TRACKS -> parseTracksElement(source, child, out)
            ID_TAGS -> parseTagsElement(source, child, out)
            ID_ATTACHMENTS -> parseAttachmentsElement(source, child, out)
            ID_CHAPTERS -> parseChaptersElement(source, child, out)
        }
    }

    private suspend fun parseSeekHeadElement(
        source: RandomAccessSource,
        element: EbmlElement,
        segDataStart: Long,
        segEnd: Long,
        pendingSeekTargets: ArrayDeque<Long>,
    ) {
        val buf = readSectionBytes(source, element) ?: return
        iterateMemoryElements(buf, 0, buf.size) { id, s, len ->
            if (id == ID_SEEK && pendingSeekTargets.size < MAX_SEEK_TARGETS) {
                parseSeekEntry(buf, s, s + len, segDataStart, segEnd)?.let { offset ->
                    pendingSeekTargets.addLast(offset)
                }
            }
        }
    }

    private fun parseSeekEntry(
        buf: ByteArray,
        start: Int,
        end: Int,
        segDataStart: Long,
        segEnd: Long,
    ): Long? {
        var targetId = -1L
        var relPos = -1L
        iterateMemoryElements(buf, start, end) { id, s, len ->
            when (id) {
                ID_SEEK_ID -> if (len in 1..4) targetId = readEbmlUInt(buf, s, len)
                ID_SEEK_POSITION -> if (len in 1..8) relPos = readEbmlUInt(buf, s, len)
            }
        }
        if (relPos < 0L || targetId !in INTERESTING_SEEK_IDS) return null
        if (relPos > segEnd - segDataStart) return null
        return segDataStart + relPos
    }

    private suspend fun parseInfoElement(
        source: RandomAccessSource,
        element: EbmlElement,
        out: MutableAudioMetadata,
    ) {
        val buf = readSectionBytes(source, element) ?: return
        var timecodeScaleNs = 1_000_000L
        var durationTicks: Double? = null
        iterateMemoryElements(buf, 0, buf.size) { id, start, len ->
            when (id) {
                ID_TIMECODE_SCALE -> readEbmlUInt(buf, start, len).takeIf { it > 0L }?.let { timecodeScaleNs = it }
                ID_DURATION -> durationTicks = readEbmlFloat(buf, start, len)
                ID_TITLE -> if (out.title == null) {
                    val t = buf.decodeUtf8(start, len).trimEnd('\u0000').trim()
                    if (t.isNotEmpty()) out.title = t
                }
            }
        }
        val ticks = durationTicks
        if (ticks != null && ticks.isFinite() && ticks > 0.0 && out.durationMs == null) {
            val durMs = (ticks * timecodeScaleNs.toDouble()) / 1_000_000.0
            if (durMs.isFinite() && durMs > 0.0 && durMs <= Long.MAX_VALUE.toDouble()) {
                out.durationMs = durMs.roundToLong().takeIf { it > 0L }
            }
        }
    }

    private suspend fun parseTracksElement(
        source: RandomAccessSource,
        element: EbmlElement,
        out: MutableAudioMetadata,
    ) {
        val buf = readSectionBytes(source, element) ?: return
        var foundAudio = false
        iterateMemoryElements(buf, 0, buf.size) { id, start, len ->
            if (!foundAudio && id == ID_TRACK_ENTRY) {
                foundAudio = parseTrackEntry(buf, start, start + len, out)
            }
        }
    }

    private fun parseTrackEntry(
        buf: ByteArray,
        start: Int,
        end: Int,
        out: MutableAudioMetadata,
    ): Boolean {
        var trackType = 0L
        var codecId: String? = null
        var audioStart = -1
        var audioEnd = -1

        iterateMemoryElements(buf, start, end) { id, s, len ->
            when (id) {
                ID_TRACK_TYPE -> trackType = readEbmlUInt(buf, s, len)
                ID_CODEC_ID -> codecId = buf.decodeUtf8(s, len).trimEnd('\u0000').trim()
                ID_AUDIO -> {
                    audioStart = s
                    audioEnd = s + len
                }
            }
        }
        if (trackType != 2L) return false

        applyMatroskaCodec(codecId, out)
        if (audioStart >= 0) {
            parseAudioTrackSection(buf, audioStart, audioEnd, out)
        }
        if (out.codec == "Opus" && out.sampleRateHz == null) {
            out.sampleRateHz = 48_000
        }
        return true
    }

    private fun parseAudioTrackSection(
        buf: ByteArray,
        audioStart: Int,
        audioEnd: Int,
        out: MutableAudioMetadata,
    ) {
        iterateMemoryElements(buf, audioStart, audioEnd) { id, s, len ->
            when (id) {
                ID_SAMPLING_FREQ -> {
                    val sr = readEbmlFloat(buf, s, len)
                    if (sr != null && sr.isFinite() && sr in 1_000.0..Int.MAX_VALUE.toDouble()) {
                        out.sampleRateHz = sr.roundToInt()
                    }
                }
                ID_CHANNELS -> {
                    val ch = readEbmlUInt(buf, s, len).toInt()
                    if (ch in 1..16) out.channels = ch
                }
                ID_BIT_DEPTH -> {
                    val bd = readEbmlUInt(buf, s, len).toInt()
                    if (bd in 8..32) out.bitDepth = bd
                }
            }
        }
    }

    private fun applyMatroskaCodec(codecId: String?, out: MutableAudioMetadata) {
        val id = codecId?.uppercase() ?: return
        out.codec = when {
            id == "A_OPUS" -> "Opus"
            id == "A_VORBIS" -> "Vorbis"
            id.startsWith("A_AAC") -> "AAC"
            id == "A_FLAC" -> "FLAC"
            id == "A_ALAC" -> "ALAC"
            id == "A_MPEG/L3" -> "MP3"
            id.startsWith("A_PCM/") -> "WAV"
            id == "A_AC3" -> "AC-3"
            id == "A_EAC3" -> "E-AC-3"
            else -> return
        }
    }

    private suspend fun parseTagsElement(
        source: RandomAccessSource,
        element: EbmlElement,
        out: MutableAudioMetadata,
    ) {
        val buf = readSectionBytes(source, element) ?: return
        iterateMemoryElements(buf, 0, buf.size) { id, s, len ->
            if (id == ID_TAG) {
                iterateMemoryElements(buf, s, s + len) { tagId, ts, tlen ->
                    if (tagId == ID_SIMPLE_TAG) parseSimpleTag(buf, ts, ts + tlen, out)
                }
            }
        }
    }

    private fun parseSimpleTag(buf: ByteArray, start: Int, end: Int, out: MutableAudioMetadata) {
        var name: String? = null
        var value: String? = null
        iterateMemoryElements(buf, start, end) { id, s, len ->
            when (id) {
                ID_TAG_NAME -> name = buf.decodeUtf8(s, len).trimEnd('\u0000').trim()
                ID_TAG_STRING -> value = buf.decodeUtf8(s, len).trimEnd('\u0000').trim()
            }
        }
        val key = name?.uppercase()?.takeIf { it.isNotEmpty() } ?: return
        val v = value?.takeIf { it.isNotEmpty() } ?: return
        when (key) {
            "TITLE" -> if (out.title == null) out.title = v
            "ARTIST" -> out.artists += v
            "ALBUM" -> if (out.album == null) out.album = v
            "ALBUM_ARTIST", "ALBUMARTIST" -> out.albumArtists += v
            "GENRE" -> out.genres += v
            "DATE", "DATE_RELEASED", "YEAR" -> out.setDateText(v)
            "PART_NUMBER", "TRACK", "TRACKNUMBER" -> if (out.trackNumber == null) out.trackNumber = parseIndexFraction(v)
            "DISC", "DISCNUMBER" -> if (out.discNumber == null) out.discNumber = parseIndexFraction(v)
            "LYRICS", "UNSYNCEDLYRICS" -> if (out.embeddedLyrics == null) out.embeddedLyrics = LrcParser.parse(v)
            EchoOriginMetadata.ECHO_ORIGIN_TAG_KEY -> if (out.origin == null) out.origin = EchoOriginMetadata.decodeOrNull(v)
            else -> if (key.startsWith("REPLAYGAIN_") || key.startsWith("R128_")) {
                out.applyReplayGainTag(key, v)
            }
        }
    }

    private suspend fun parseAttachmentsElement(
        source: RandomAccessSource,
        element: EbmlElement,
        out: MutableAudioMetadata,
    ) {
        if (out.artwork != null || element.dataSize <= 0L) return
        var pos = element.dataStart
        val end = element.endOffset
        var iterations = 0
        while (pos < end && out.artwork == null && iterations++ < MAX_CHUNK_ITERATIONS) {
            val child = readEbmlHeader(source, pos, end) ?: break
            if (child.id == ID_ATTACHED_FILE && child.dataSize > 0L) {
                parseAttachedFile(source, child, out)
            }
            if (child.dataSize < 0L || child.endOffset <= pos) break
            pos = child.endOffset
        }
    }

    private suspend fun parseAttachedFile(
        source: RandomAccessSource,
        element: EbmlElement,
        out: MutableAudioMetadata,
    ) {
        var mime: String? = null
        var dataOffset = -1L
        var dataLength = 0
        var pos = element.dataStart
        val end = element.endOffset
        var iterations = 0
        while (pos < end && iterations++ < MAX_CHUNK_ITERATIONS) {
            val child = readEbmlHeader(source, pos, end) ?: break
            when (child.id) {
                ID_FILE_MIME_TYPE -> if (child.dataSize in 1L..256L) {
                    mime = source.readAt(child.dataStart, child.dataSize.toInt()).decodeUtf8().trimEnd('\u0000').trim()
                }
                ID_FILE_DATA -> if (child.dataSize in 16L..16L * 1024L * 1024L) {
                    dataOffset = child.dataStart
                    dataLength = child.dataSize.toInt()
                }
            }
            if (child.dataSize < 0L || child.endOffset <= pos) break
            pos = child.endOffset
        }
        val isImage = mime?.startsWith("image/", ignoreCase = true) == true
        if (isImage && dataOffset >= 0L && dataLength > 0) {
            out.artwork = EmbeddedArtworkRef(offset = dataOffset, length = dataLength, mimeType = mime)
        }
    }

    private suspend fun parseChaptersElement(
        source: RandomAccessSource,
        element: EbmlElement,
        out: MutableAudioMetadata,
    ) {
        val buf = readSectionBytes(source, element) ?: return
        iterateMemoryElements(buf, 0, buf.size) { id, s, len ->
            if (id == ID_EDITION_ENTRY) {
                iterateMemoryElements(buf, s, s + len) { atomId, aStart, aLen ->
                    if (atomId == ID_CHAPTER_ATOM) parseChapterAtom(buf, aStart, aStart + aLen, out)
                }
            }
        }
    }

    private fun parseChapterAtom(buf: ByteArray, start: Int, end: Int, out: MutableAudioMetadata) {
        var startNs: Long? = null
        var endNs: Long? = null
        var name: String? = null
        iterateMemoryElements(buf, start, end) { id, s, len ->
            when (id) {
                ID_CHAPTER_TIME_START -> startNs = readEbmlUInt(buf, s, len)
                ID_CHAPTER_TIME_END -> endNs = readEbmlUInt(buf, s, len)
                ID_CHAPTER_DISPLAY -> iterateMemoryElements(buf, s, s + len) { dId, dStart, dLen ->
                    if (dId == ID_CHAP_STRING && name == null) {
                        name = buf.decodeUtf8(dStart, dLen).trimEnd('\u0000').trim().takeIf { it.isNotEmpty() }
                    }
                }
            }
        }
        val startMs = startNs?.let { it / 1_000_000L } ?: return
        val endMs = endNs?.let { it / 1_000_000L }?.takeIf { it > startMs }
        out.chapters += Chapter(
            name = name ?: "Chapter ${out.chapters.size + 1}",
            startMs = startMs,
            endMs = endMs,
        )
    }

    private suspend fun readSectionBytes(source: RandomAccessSource, element: EbmlElement): ByteArray? {
        if (element.dataSize !in 1L..MAX_EBML_SECTION_BYTES) return null
        val bytes = source.readAt(element.dataStart, element.dataSize.toInt())
        return bytes.takeIf { it.isNotEmpty() }
    }

    private suspend fun readEbmlHeader(source: RandomAccessSource, offset: Long, limit: Long): EbmlElement? {
        if (offset + 2L > limit) return null
        val head = source.readAt(offset, minOf(16L, limit - offset).toInt())
        if (head.size < 2) return null
        val idLen = vintLength(head.u8(0), maxBytes = 4) ?: return null
        if (idLen >= head.size) return null
        var id = 0L
        for (i in 0 until idLen) {
            id = (id shl 8) or head.u8(i).toLong()
        }
        val sizeLen = vintLength(head.u8(idLen), maxBytes = 8) ?: return null
        if (idLen + sizeLen > head.size) return null
        val firstMask = (0xFF ushr sizeLen)
        var size = (head.u8(idLen) and firstMask).toLong()
        var allOnes = size == firstMask.toLong()
        for (i in 1 until sizeLen) {
            val b = head.u8(idLen + i)
            if (b != 0xFF) allOnes = false
            size = (size shl 8) or b.toLong()
        }
        val dataStart = offset + idLen + sizeLen
        val actualSize = if (allOnes) -1L else size
        val endOffset = if (actualSize >= 0L) (dataStart + actualSize).coerceAtMost(limit) else limit
        return EbmlElement(id = id, dataStart = dataStart, dataSize = actualSize, endOffset = endOffset)
    }

    private fun iterateMemoryElements(
        buf: ByteArray,
        start: Int,
        end: Int,
        onElement: (id: Long, dataStart: Int, dataLen: Int) -> Unit,
    ) {
        var pos = start
        var iterations = 0
        while (pos + 2 <= end && iterations++ < MAX_CHUNK_ITERATIONS) {
            val idLen = vintLength(buf.u8(pos), maxBytes = 4) ?: break
            if (pos + idLen >= end) break
            var id = 0L
            for (i in 0 until idLen) id = (id shl 8) or buf.u8(pos + i).toLong()
            val sizeLen = vintLength(buf.u8(pos + idLen), maxBytes = 8) ?: break
            if (pos + idLen + sizeLen > end) break
            val firstMask = 0xFF ushr sizeLen
            var size = (buf.u8(pos + idLen) and firstMask).toLong()
            var allOnes = size == firstMask.toLong()
            for (i in 1 until sizeLen) {
                val b = buf.u8(pos + idLen + i)
                if (b != 0xFF) allOnes = false
                size = (size shl 8) or b.toLong()
            }
            val dataStart = pos + idLen + sizeLen
            val dataLen = if (allOnes) end - dataStart else size.coerceAtMost((end - dataStart).toLong()).toInt()
            if (dataLen < 0) break
            onElement(id, dataStart, dataLen)
            pos = dataStart + dataLen
        }
    }

    private fun vintLength(firstByte: Int, maxBytes: Int): Int? {
        if (firstByte == 0) return null
        var mask = 0x80
        for (len in 1..maxBytes) {
            if ((firstByte and mask) != 0) return len
            mask = mask ushr 1
        }
        return null
    }

    private fun readEbmlUInt(buf: ByteArray, offset: Int, len: Int): Long {
        var value = 0L
        val count = len.coerceAtMost(8)
        for (i in 0 until count) {
            value = (value shl 8) or buf.u8(offset + i).toLong()
        }
        return value
    }

    private fun readEbmlFloat(buf: ByteArray, offset: Int, len: Int): Double? = when (len) {
        4 -> Float.fromBits(buf.u32BE(offset).toInt()).toDouble().takeIf { it.isFinite() }
        8 -> Double.fromBits(buf.i64BE(offset)).takeIf { it.isFinite() }
        else -> null
    }
}

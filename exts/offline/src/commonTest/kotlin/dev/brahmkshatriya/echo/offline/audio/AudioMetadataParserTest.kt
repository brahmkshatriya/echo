package dev.brahmkshatriya.echo.offline.audio

import dev.brahmkshatriya.echo.models.Lyrics
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AudioMetadataParserTest {

    @Test
    fun parsesId3v24WithMultiArtistsReplayGainOriginArtworkAndXingDuration() = runTest {
        val origin = EchoOriginMetadata(
            extensionId = "dev.brahmkshatriya.echo.soundcloud",
            extensionName = "SoundCloud",
            trackId = "sc-999",
            albumId = "sc-alb-1",
            artists = listOf(EchoOriginMetadata.OriginArtist("a1", "Skrillex")),
            url = "https://soundcloud.com/skrillex/test",
        )
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(32) { 0x42 }
        val frames = concat(
            id3v24TextFrame("TIT2", "Rumble"),
            id3v24TextFrame("TPE1", "Skrillex\u0000Fred again..\u0000Flowdan"),
            id3v24TextFrame("TALB", "Quest for Fire"),
            id3v24TextFrame("TPE2", "Skrillex"),
            id3v24TextFrame("TCON", "(52)"),
            id3v24TextFrame("TRCK", "3/14"),
            id3v24TextFrame("TPOS", "1/2"),
            id3v24TextFrame("TDRC", "2023-02-17"),
            id3v24TxxxFrame("REPLAYGAIN_TRACK_GAIN", "-7.25 dB"),
            id3v24TxxxFrame("REPLAYGAIN_TRACK_PEAK", "0.985"),
            id3v24TxxxFrame("REPLAYGAIN_ALBUM_GAIN", "-6.50 dB"),
            id3v24TxxxFrame("REPLAYGAIN_ALBUM_PEAK", "1.000"),
            id3v24TxxxFrame(EchoOriginMetadata.ECHO_ORIGIN_TAG_KEY, origin.encode()),
            id3v24UsltFrame("[00:01.50]Hear the rumble\n[00:04.00]In the jungle"),
            id3v24ApicFrame("image/jpeg", fakeJpeg),
        )
        val id3Header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
            4, 0, 0,
        ) + encodeSyncSafe(frames.size)

        // MPEG1 Layer3 128kbps 44100Hz Stereo frame (417 bytes) with Xing header reporting 1000 frames
        val mpegFrame = ByteArray(417)
        mpegFrame[0] = 0xFF.toByte()
        mpegFrame[1] = 0xFB.toByte()
        mpegFrame[2] = 0x90.toByte() // 128kbps, 44100Hz
        mpegFrame[3] = 0x00.toByte() // stereo
        // Xing at offset 4 + 32 = 36
        "Xing".encodeToByteArray().copyInto(mpegFrame, 36)
        writeU32BE(mpegFrame, 40, 1L) // frames flag
        writeU32BE(mpegFrame, 44, 1000L) // 1000 * 1152 / 44100 = 26122 ms

        val fileBytes = concat(id3Header, frames, mpegFrame, mpegFrame)
        val source = ByteArrayRandomAccessSource(fileBytes)
        val meta = AudioMetadataParser.parse(source, "03 - Rumble.mp3")

        assertEquals("Rumble", meta.title)
        assertEquals(listOf("Skrillex", "Fred again..", "Flowdan"), meta.artists)
        assertEquals("Quest for Fire", meta.album)
        assertEquals(listOf("Skrillex"), meta.albumArtists)
        assertEquals(listOf("Electronic"), meta.genres)
        assertEquals(3, meta.trackNumber)
        assertEquals(1, meta.discNumber)
        assertEquals(2023, meta.year)
        assertEquals(2, meta.releaseDate?.month)
        assertEquals(17, meta.releaseDate?.day)
        assertEquals(44100, meta.sampleRateHz)
        assertEquals(26122L, meta.durationMs)
        assertEquals("MP3", meta.codec)
        assertEquals(-7.25, meta.replayGain?.trackGainDb)
        assertEquals(0.985, meta.replayGain?.trackPeak)
        assertEquals(-6.50, meta.replayGain?.albumGainDb)
        assertEquals(origin, meta.origin)
        val syncedLyrics = assertIs<Lyrics.Line>(meta.embeddedLyrics)
        assertEquals(2, syncedLyrics.lines.size)

        val artRef = assertNotNull(meta.artwork)
        val extracted = assertNotNull(AudioMetadataParser.extractArtwork(source, artRef))
        assertEquals("image/jpeg", extracted.mimeType)
        assertTrue(fakeJpeg.contentEquals(extracted.bytes))
    }

    @Test
    fun parsesFlacStreamInfoVorbisCommentsPictureAndOrigin() = runTest {
        val origin = EchoOriginMetadata(
            extensionId = "ext.tidal",
            extensionName = "Tidal",
            trackId = "t-123",
        )
        val streamInfo = ByteArray(34)
        // sampleRate=48000 (20 bits), channels=2 (3 bits => 1), bitDepth=24 (5 bits => 23), totalSamples=480000 (10s)
        val packed = (48_000L shl 44) or (1L shl 41) or (23L shl 36) or 480_000L
        writeI64BE(streamInfo, 10, packed)

        val comments = buildVorbisCommentPayload(
            listOf(
                "TITLE=Midnight City",
                "ARTIST=M83",
                "ARTIST=Guest",
                "ALBUM=Hurry Up, We're Dreaming",
                "ALBUMARTIST=M83",
                "GENRE=Synthpop",
                "GENRE=Electronic",
                "TRACKNUMBER=2/22",
                "DISCNUMBER=1",
                "DATE=2011-10-18",
                "REPLAYGAIN_TRACK_GAIN=-5.4 dB",
                "REPLAYGAIN_TRACK_PEAK=0.99",
                "${EchoOriginMetadata.ECHO_ORIGIN_TAG_KEY}=${origin.encode()}",
            ),
        )
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47) + ByteArray(24) { 0x11 }
        val picBlock = buildFlacPicturePayload("image/png", fakePng)

        val flac = concat(
            "fLaC".encodeToByteArray(),
            flacBlock(type = 0, isLast = false, payload = streamInfo),
            flacBlock(type = 4, isLast = false, payload = comments),
            flacBlock(type = 6, isLast = true, payload = picBlock),
            ByteArray(1024),
        )

        val source = ByteArrayRandomAccessSource(flac)
        val meta = AudioMetadataParser.parse(source, "midnight.flac")

        assertEquals("Midnight City", meta.title)
        assertEquals(listOf("M83", "Guest"), meta.artists)
        assertEquals("Hurry Up, We're Dreaming", meta.album)
        assertEquals(listOf("M83"), meta.albumArtists)
        assertEquals(listOf("Synthpop", "Electronic"), meta.genres)
        assertEquals(2, meta.trackNumber)
        assertEquals(1, meta.discNumber)
        assertEquals(2011, meta.year)
        assertEquals(10_000L, meta.durationMs)
        assertEquals(48_000, meta.sampleRateHz)
        assertEquals(24, meta.bitDepth)
        assertEquals(2, meta.channels)
        assertEquals("FLAC", meta.codec)
        assertEquals(-5.4, meta.replayGain?.trackGainDb)
        assertEquals(origin, meta.origin)

        val extracted = assertNotNull(AudioMetadataParser.extractArtwork(source, assertNotNull(meta.artwork)))
        assertEquals("image/png", extracted.mimeType)
        assertTrue(fakePng.contentEquals(extracted.bytes))
    }

    @Test
    fun parsesOggOpusR128GainAndTailGranuleDuration() = runTest {
        val opusHead = ByteArray(19)
        "OpusHead".encodeToByteArray().copyInto(opusHead, 0)
        opusHead[8] = 1
        opusHead[9] = 2 // stereo
        writeU16LE(opusHead, 10, 312) // preSkip
        writeU16LE(opusHead, 16, (-256).toShort().toInt() and 0xFFFF) // -1.0 dB header gain

        val opusTags = concat(
            "OpusTags".encodeToByteArray(),
            buildVorbisCommentPayload(
                listOf(
                    "TITLE=Opus Track",
                    "ARTIST=Opus Artist",
                    "R128_TRACK_GAIN=-512", // -2.0 dB + (-1.0 header) + 5.0 LUFS offset = +2.0 dB
                ),
            ),
        )
        // Granule = 480_312 => (480_312 - 312) / 48_000 = 10_000 ms
        val ogg = concat(
            oggPage(granule = 0L, payload = opusHead),
            oggPage(granule = 0L, payload = opusTags),
            oggPage(granule = 480_312L, payload = ByteArray(32)),
        )

        val meta = AudioMetadataParser.parse(ByteArrayRandomAccessSource(ogg), "track.opus")
        assertEquals("Opus Track", meta.title)
        assertEquals(listOf("Opus Artist"), meta.artists)
        assertEquals("Opus", meta.codec)
        assertEquals("audio/opus", meta.mimeType)
        assertEquals(48_000, meta.sampleRateHz)
        assertEquals(10_000L, meta.durationMs)
        val gain = assertNotNull(meta.replayGain?.trackGainDb)
        assertTrue(abs(gain - 2.0) < 1e-6, "Expected +2.0 dB, got $gain")
    }

    @Test
    fun parsesMp4AtomsFreeformOriginReplayGainAndChapters() = runTest {
        val origin = EchoOriginMetadata(
            extensionId = "ext.ytm",
            extensionName = "YouTube Music",
            trackId = "yt-abc",
        )
        val mvhd = ByteArray(28)
        writeU32BE(mvhd, 12, 1000L) // timescale
        writeU32BE(mvhd, 16, 185_000L) // duration = 185s

        val trknData = ByteArray(8)
        writeU16BE(trknData, 2, 4)
        writeU16BE(trknData, 4, 12)

        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte()) + ByteArray(20) { 0x33 }
        val ilst = mp4Box(
            "ilst",
            concat(
                mp4IlstText("\u00A9nam", "Starlight"),
                mp4IlstText("\u00A9ART", "Muse"),
                mp4IlstText("\u00A9alb", "Black Holes"),
                mp4IlstText("aART", "Muse"),
                mp4IlstText("\u00A9day", "2006"),
                mp4Box("trkn", mp4DataAtom(0, trknData)),
                mp4Box("covr", mp4DataAtom(13, fakeJpeg)),
                mp4Freeform("com.apple.iTunes", "REPLAYGAIN_TRACK_GAIN", "-8.10 dB"),
                mp4Freeform(EchoOriginMetadata.ECHO_ORIGIN_MP4_MEAN, EchoOriginMetadata.ECHO_ORIGIN_MP4_NAME, origin.encode()),
            ),
        )
        val chpl = buildChplPayload(listOf(0L to "Intro", 30_000L to "Main"))
        val metaBox = mp4Box("meta", ByteArray(4) + ilst)
        val udta = mp4Box("udta", concat(metaBox, mp4Box("chpl", chpl)))
        val moov = mp4Box("moov", concat(mp4Box("mvhd", mvhd), udta))
        val ftyp = mp4Box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A ".encodeToByteArray())
        val mp4 = concat(ftyp, moov)

        val source = ByteArrayRandomAccessSource(mp4)
        val meta = AudioMetadataParser.parse(source, "starlight.m4a")

        assertEquals("Starlight", meta.title)
        assertEquals(listOf("Muse"), meta.artists)
        assertEquals("Black Holes", meta.album)
        assertEquals(4, meta.trackNumber)
        assertEquals(2006, meta.year)
        assertEquals(185_000L, meta.durationMs)
        assertEquals(-8.10, meta.replayGain?.trackGainDb)
        assertEquals(origin, meta.origin)
        assertEquals(2, meta.chapters.size)
        assertEquals("Intro", meta.chapters[0].name)
        assertEquals(30_000L, meta.chapters[0].endMs)
        assertEquals("Main", meta.chapters[1].name)

        val art = assertNotNull(AudioMetadataParser.extractArtwork(source, assertNotNull(meta.artwork)))
        assertEquals("image/jpeg", art.mimeType)
        assertTrue(fakeJpeg.contentEquals(art.bytes))
    }

    @Test
    fun parsesMp4AlacStsdSampleRateBitDepthAndMdatBitrate() = runTest {
        val mvhd = ByteArray(28)
        writeU32BE(mvhd, 12, 1_000L) // timescale
        writeU32BE(mvhd, 16, 10_000L) // duration = 10s

        // Build inner alac magic cookie box: size(4)+alac(4)+ver/flags(4)+ALACSpecificConfig(24) = 36 bytes
        val alacCookie = ByteArray(28) // version/flags(4) + 24-byte config
        writeU32BE(alacCookie, 4, 4096L) // frameLength
        alacCookie[9] = 24 // 24-bit depth
        alacCookie[13] = 2 // stereo
        writeU32BE(alacCookie, 24, 96_000L) // 96 kHz (> 65535!)
        val innerAlacBox = mp4Box("alac", alacCookie)

        // Build AudioSampleEntry ("alac") inside stsd FullBox
        val entryBody = ByteArray(28)
        writeU16BE(entryBody, 6, 1) // data_reference_index
        writeU16BE(entryBody, 16, 2) // channelcount
        writeU16BE(entryBody, 18, 16) // samplesize (container often writes 16 even for 24-bit!)
        writeU16BE(entryBody, 24, 30_464) // truncated 96000 & 0xFFFF in 16.16 field
        val sampleEntry = mp4Box("alac", concat(entryBody, innerAlacBox))
        val stsdBody = concat(ByteArray(4), u32BEBytes(1), sampleEntry)

        val stbl = mp4Box("stbl", mp4Box("stsd", stsdBody))
        val minf = mp4Box("minf", stbl)
        val mdia = mp4Box("mdia", minf)
        val trak = mp4Box("trak", mdia)
        val moov = mp4Box("moov", concat(mp4Box("mvhd", mvhd), trak))
        val ftyp = mp4Box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A ".encodeToByteArray())
        // 1_250_000 bytes of mdat over 10s => exact 1000 kbps (even if file has extra padding/cover)
        val mdat = mp4Box("mdat", ByteArray(1_250_000))
        val mp4 = concat(ftyp, moov, mdat)

        val meta = AudioMetadataParser.parse(ByteArrayRandomAccessSource(mp4), "hires.m4a")
        assertEquals("ALAC", meta.codec)
        assertEquals("audio/mp4", meta.mimeType)
        assertEquals(24, meta.bitDepth)
        assertEquals(2, meta.channels)
        assertEquals(96_000, meta.sampleRateHz)
        assertEquals(1_000, meta.bitrateKbps)
    }

    @Test
    fun parsesAiffCommAndEmbeddedId3Metadata() = runTest {
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(20) { 0x55 }
        val id3Frames = concat(
            id3v24TextFrame("TIT2", "Club Anthem"),
            id3v24TextFrame("TPE1", "DJ Echo"),
            id3v24TextFrame("TALB", "Lossless EP"),
            id3v24TxxxFrame("REPLAYGAIN_TRACK_GAIN", "-6.00 dB"),
            id3v24ApicFrame("image/jpeg", fakeJpeg),
        )
        val id3Blob = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0) +
            encodeSyncSafe(id3Frames.size) + id3Frames

        // COMM: 2 ch, 960_000 frames (10s @ 96 kHz), 24-bit, 80-bit extended 96000.0 Hz (0x400F BB80 0000 0000 0000)
        val comm = ByteArray(18)
        writeU16BE(comm, 0, 2)
        writeU32BE(comm, 2, 960_000L)
        writeU16BE(comm, 6, 24)
        byteArrayOf(0x40, 0x0F, 0xBB.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0).copyInto(comm, 8)

        val chunks = concat(
            "AIFF".encodeToByteArray(),
            iffChunk("COMM", comm),
            iffChunk("SSND", ByteArray(8 + 64)),
            iffChunk("ID3 ", id3Blob),
        )
        val aiff = concat("FORM".encodeToByteArray(), u32BEBytes(chunks.size), chunks)

        val source = ByteArrayRandomAccessSource(aiff)
        val meta = AudioMetadataParser.parse(source, "club.aiff")
        assertEquals("Club Anthem", meta.title)
        assertEquals(listOf("DJ Echo"), meta.artists)
        assertEquals("Lossless EP", meta.album)
        assertEquals("AIFF", meta.codec)
        assertEquals("audio/aiff", meta.mimeType)
        assertEquals(96_000, meta.sampleRateHz)
        assertEquals(24, meta.bitDepth)
        assertEquals(2, meta.channels)
        assertEquals(10_000L, meta.durationMs)
        assertEquals(4_608, meta.bitrateKbps)
        assertEquals(-6.0, meta.replayGain?.trackGainDb)
        val art = assertNotNull(AudioMetadataParser.extractArtwork(source, assertNotNull(meta.artwork)))
        assertEquals("image/jpeg", art.mimeType)
        assertTrue(fakeJpeg.contentEquals(art.bytes))
    }

    @Test
    fun parsesWebmMatroskaOpusTracksTagsAttachmentsAndChapters() = runTest {
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47) + ByteArray(24) { 0x22 }
        val ebmlHead = ebmlElem(0x1A45DFA3L, ebmlElem(0x4282L, "webm".encodeToByteArray()))

        val durationBits = ByteArray(8).also { writeI64BE(it, 0, 12_500.0.toRawBits()) }
        val info = ebmlElem(
            0x1549A966L,
            concat(
                ebmlElem(0x2AD7B1L, byteArrayOf(0x0F, 0x42, 0x40)), // 1_000_000 ns
                ebmlElem(0x4489L, durationBits), // 12.5 seconds
            ),
        )
        val srBits = ByteArray(4).also { writeU32BE(it, 0, 48_000f.toRawBits().toLong() and 0xFFFFFFFFL) }
        val audio = ebmlElem(
            0xE1L,
            concat(
                ebmlElem(0xB5L, srBits),
                ebmlElem(0x9FL, byteArrayOf(2)),
            ),
        )
        val trackEntry = ebmlElem(
            0xAEL,
            concat(
                ebmlElem(0x83L, byteArrayOf(2)), // audio
                ebmlElem(0x86L, "A_OPUS".encodeToByteArray()),
                audio,
            ),
        )
        val tracks = ebmlElem(0x1654AE6BL, trackEntry)

        fun simpleTag(k: String, v: String): ByteArray = ebmlElem(
            0x67C8L,
            concat(ebmlElem(0x45A3L, k.encodeToByteArray()), ebmlElem(0x4487L, v.encodeToByteArray())),
        )
        val tags = ebmlElem(
            0x1254C367L,
            ebmlElem(
                0x7373L,
                concat(
                    simpleTag("TITLE", "WebM Song"),
                    simpleTag("ARTIST", "Synth Artist"),
                    simpleTag("ALBUM", "Browser Beats"),
                    simpleTag("DATE_RELEASED", "2025-05-01"),
                    simpleTag("TRACKNUMBER", "5/10"),
                    simpleTag("REPLAYGAIN_TRACK_GAIN", "-4.5 dB"),
                ),
            ),
        )
        val attachments = ebmlElem(
            0x1941A469L,
            ebmlElem(
                0x61A7L,
                concat(
                    ebmlElem(0x4660L, "image/png".encodeToByteArray()),
                    ebmlElem(0x465CL, fakePng),
                ),
            ),
        )
        val chapterAtom = ebmlElem(
            0xB6L,
            concat(
                ebmlElem(0x91L, u32BEBytes(0)), // 0 ns
                ebmlElem(0x92L, ByteArray(8).also { writeI64BE(it, 0, 5_000_000_000L) }), // 5s
                ebmlElem(0x80L, ebmlElem(0x85L, "Opening".encodeToByteArray())),
            ),
        )
        val chapters = ebmlElem(0x1043A770L, ebmlElem(0x45B9L, chapterAtom))
        val cluster = ebmlElem(0x1F43B675L, ByteArray(2048)) // skipped cleanly without scanning

        val segment = ebmlElem(0x18538067L, concat(info, tracks, cluster, tags, attachments, chapters))
        val webm = concat(ebmlHead, segment)

        val source = ByteArrayRandomAccessSource(webm)
        val meta = AudioMetadataParser.parse(source, "song.webm")
        assertEquals("WebM Song", meta.title)
        assertEquals(listOf("Synth Artist"), meta.artists)
        assertEquals("Browser Beats", meta.album)
        assertEquals(2025, meta.year)
        assertEquals(5, meta.trackNumber)
        assertEquals("Opus", meta.codec)
        assertEquals("audio/webm", meta.mimeType)
        assertEquals(48_000, meta.sampleRateHz)
        assertEquals(2, meta.channels)
        assertEquals(12_500L, meta.durationMs)
        assertEquals(-4.5, meta.replayGain?.trackGainDb)
        assertEquals(1, meta.chapters.size)
        assertEquals("Opening", meta.chapters[0].name)
        assertEquals(5_000L, meta.chapters[0].endMs)
        val art = assertNotNull(AudioMetadataParser.extractArtwork(source, assertNotNull(meta.artwork)))
        assertEquals("image/png", art.mimeType)
        assertTrue(fakePng.contentEquals(art.bytes))
    }

    @Test
    fun parsesEnhancedWordSyncedAndStandardLrc() {
        val enhanced = """
            [offset:500]
            [00:01.00]<00:01.00>Hello <00:01.50>world
            [00:03.00]<00:03.00>Echo <00:03.40>offline
        """.trimIndent()
        val parsed = assertIs<Lyrics.Word>(LrcParser.parse(enhanced))
        assertEquals(2, parsed.lines.size)
        assertEquals(1500L, parsed.lines[0].startMs)
        assertEquals(2, parsed.lines[0].tokens.size)
        assertEquals("Hello", parsed.lines[0].tokens[0].text)
        assertEquals(" ", parsed.lines[0].tokens[0].trailingSpace)
        assertEquals("world", parsed.lines[0].tokens[1].text)

        val plainWithSection = """
            [ti:Test Song]
            [Chorus: Singer]
            Line two
        """.trimIndent()
        val plain = assertIs<Lyrics.Simple>(LrcParser.parse(plainWithSection))
        assertEquals("[Chorus: Singer]\nLine two", plain.text)
    }

    // ---- Test fixture builders ----

    private fun concat(vararg parts: ByteArray): ByteArray {
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (p in parts) {
            p.copyInto(out, pos)
            pos += p.size
        }
        return out
    }

    private fun encodeSyncSafe(value: Int): ByteArray = byteArrayOf(
        ((value shr 21) and 0x7F).toByte(),
        ((value shr 14) and 0x7F).toByte(),
        ((value shr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte(),
    )

    private fun id3v24Frame(id: String, payload: ByteArray): ByteArray =
        concat(id.encodeToByteArray(), encodeSyncSafe(payload.size), byteArrayOf(0, 0), payload)

    private fun id3v24TextFrame(id: String, text: String): ByteArray =
        id3v24Frame(id, byteArrayOf(3) + text.encodeToByteArray())

    private fun id3v24TxxxFrame(desc: String, value: String): ByteArray =
        id3v24Frame("TXXX", concat(byteArrayOf(3), desc.encodeToByteArray(), byteArrayOf(0), value.encodeToByteArray()))

    private fun id3v24UsltFrame(lyrics: String): ByteArray =
        id3v24Frame("USLT", concat(byteArrayOf(3), "eng".encodeToByteArray(), byteArrayOf(0), lyrics.encodeToByteArray()))

    private fun id3v24ApicFrame(mime: String, data: ByteArray): ByteArray =
        id3v24Frame("APIC", concat(byteArrayOf(3), mime.encodeToByteArray(), byteArrayOf(0, 3, 0), data))

    private fun flacBlock(type: Int, isLast: Boolean, payload: ByteArray): ByteArray {
        val header = ByteArray(4)
        header[0] = ((if (isLast) 0x80 else 0) or (type and 0x7F)).toByte()
        header[1] = ((payload.size shr 16) and 0xFF).toByte()
        header[2] = ((payload.size shr 8) and 0xFF).toByte()
        header[3] = (payload.size and 0xFF).toByte()
        return concat(header, payload)
    }

    private fun buildVorbisCommentPayload(entries: List<String>): ByteArray {
        val vendor = "echo-test".encodeToByteArray()
        val parts = mutableListOf<ByteArray>()
        parts += u32LEBytes(vendor.size)
        parts += vendor
        parts += u32LEBytes(entries.size)
        for (e in entries) {
            val bytes = e.encodeToByteArray()
            parts += u32LEBytes(bytes.size)
            parts += bytes
        }
        return concat(*parts.toTypedArray())
    }

    private fun buildFlacPicturePayload(mime: String, image: ByteArray): ByteArray {
        val mimeBytes = mime.encodeToByteArray()
        return concat(
            u32BEBytes(3),
            u32BEBytes(mimeBytes.size),
            mimeBytes,
            u32BEBytes(0),
            ByteArray(16),
            u32BEBytes(image.size),
            image,
        )
    }

    private fun oggPage(granule: Long, payload: ByteArray): ByteArray {
        val segs = mutableListOf<Byte>()
        var rem = payload.size
        while (rem >= 255) {
            segs += 255.toByte()
            rem -= 255
        }
        segs += rem.toByte()
        val header = ByteArray(27 + segs.size)
        "OggS".encodeToByteArray().copyInto(header, 0)
        writeI64LE(header, 6, granule)
        header[26] = segs.size.toByte()
        for (i in segs.indices) header[27 + i] = segs[i]
        return concat(header, payload)
    }

    private fun mp4Box(type: String, content: ByteArray): ByteArray {
        val header = ByteArray(8)
        writeU32BE(header, 0, (content.size + 8).toLong())
        for (i in 0 until 4) header[4 + i] = type[i].code.toByte()
        return concat(header, content)
    }

    private fun mp4DataAtom(typeFlag: Int, payload: ByteArray): ByteArray {
        val header = ByteArray(8)
        writeU32BE(header, 0, typeFlag.toLong())
        return mp4Box("data", concat(header, payload))
    }

    private fun mp4IlstText(type: String, text: String): ByteArray =
        mp4Box(type, mp4DataAtom(1, text.encodeToByteArray()))

    private fun mp4Freeform(mean: String, name: String, value: String): ByteArray = mp4Box(
        "----",
        concat(
            mp4Box("mean", ByteArray(4) + mean.encodeToByteArray()),
            mp4Box("name", ByteArray(4) + name.encodeToByteArray()),
            mp4DataAtom(1, value.encodeToByteArray()),
        ),
    )

    private fun buildChplPayload(chapters: List<Pair<Long, String>>): ByteArray {
        val parts = mutableListOf(ByteArray(8), byteArrayOf(chapters.size.toByte()))
        parts[0][0] = 1 // version 1
        for ((startMs, name) in chapters) {
            val ts = ByteArray(8)
            writeI64BE(ts, 0, startMs * 10_000L)
            val nameBytes = name.encodeToByteArray()
            parts += ts
            parts += byteArrayOf(nameBytes.size.toByte())
            parts += nameBytes
        }
        return concat(*parts.toTypedArray())
    }

    private fun u32BEBytes(v: Int): ByteArray = ByteArray(4).also { writeU32BE(it, 0, v.toLong()) }
    private fun u32LEBytes(v: Int): ByteArray = ByteArray(4).also { writeU32LE(it, 0, v.toLong()) }

    private fun iffChunk(id: String, payload: ByteArray): ByteArray {
        val pad = if ((payload.size and 1) == 1) byteArrayOf(0) else ByteArray(0)
        return concat(id.encodeToByteArray(), u32BEBytes(payload.size), payload, pad)
    }

    private fun ebmlElem(id: Long, payload: ByteArray): ByteArray {
        val idBytes = when {
            id <= 0xFFL -> byteArrayOf(id.toByte())
            id <= 0xFFFFL -> byteArrayOf((id shr 8).toByte(), id.toByte())
            id <= 0xFFFFFFL -> byteArrayOf((id shr 16).toByte(), (id shr 8).toByte(), id.toByte())
            else -> byteArrayOf((id shr 24).toByte(), (id shr 16).toByte(), (id shr 8).toByte(), id.toByte())
        }
        val size = payload.size
        val sizeBytes = when {
            size < 0x7F -> byteArrayOf((0x80 or size).toByte())
            size < 0x3FFF -> byteArrayOf((0x40 or (size shr 8)).toByte(), size.toByte())
            else -> byteArrayOf((0x20 or (size shr 16)).toByte(), (size shr 8).toByte(), size.toByte())
        }
        return concat(idBytes, sizeBytes, payload)
    }

    private fun writeU16BE(buf: ByteArray, offset: Int, v: Int) {
        buf[offset] = ((v shr 8) and 0xFF).toByte()
        buf[offset + 1] = (v and 0xFF).toByte()
    }

    private fun writeU16LE(buf: ByteArray, offset: Int, v: Int) {
        buf[offset] = (v and 0xFF).toByte()
        buf[offset + 1] = ((v shr 8) and 0xFF).toByte()
    }

    private fun writeU32BE(buf: ByteArray, offset: Int, v: Long) {
        buf[offset] = ((v shr 24) and 0xFF).toByte()
        buf[offset + 1] = ((v shr 16) and 0xFF).toByte()
        buf[offset + 2] = ((v shr 8) and 0xFF).toByte()
        buf[offset + 3] = (v and 0xFF).toByte()
    }

    private fun writeU32LE(buf: ByteArray, offset: Int, v: Long) {
        buf[offset] = (v and 0xFF).toByte()
        buf[offset + 1] = ((v shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((v shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((v shr 24) and 0xFF).toByte()
    }

    private fun writeI64BE(buf: ByteArray, offset: Int, v: Long) {
        writeU32BE(buf, offset, (v ushr 32) and 0xFFFFFFFFL)
        writeU32BE(buf, offset + 4, v and 0xFFFFFFFFL)
    }

    private fun writeI64LE(buf: ByteArray, offset: Int, v: Long) {
        writeU32LE(buf, offset, v and 0xFFFFFFFFL)
        writeU32LE(buf, offset + 4, (v ushr 32) and 0xFFFFFFFFL)
    }
}

package dev.brahmkshatriya.echo.host

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ZstdDecoderTest {
    private fun zstdAvailable(): Boolean = runCatching {
        ProcessBuilder("zstd", "--version").start().waitFor() == 0
    }.getOrDefault(false)

    private fun compressWithCli(data: ByteArray, extraArgs: List<String> = listOf("-19")): ByteArray {
        val proc = ProcessBuilder(listOf("zstd", "-c", "-q") + extraArgs).start()
        proc.outputStream.use { it.write(data) }
        val compressed = proc.inputStream.readBytes()
        val err = proc.errorStream.readBytes().decodeToString()
        val rc = proc.waitFor()
        require(rc == 0) { "zstd CLI failed ($rc): $err" }
        return compressed
    }

    @Test
    fun roundTripsEdgeCasesAndLevelsWithZstdCli() {
        if (!zstdAvailable()) return
        val rng = Random(42L)
        val cases = listOf(
            "empty" to ByteArray(0),
            "single-byte" to byteArrayOf(0x5A),
            "tiny-ascii" to "hello echo zstd!".encodeToByteArray(),
            "rle-block" to ByteArray(200_000) { 0x41 },
            "incompressible-random" to ByteArray(64_000).also { rng.nextBytes(it) },
            "repeating-pattern" to ByteArray(300_000) { i -> ((i * 7 + (i / 13)) and 0xFF).toByte() },
            "multi-block-structured" to buildString {
                repeat(4_000) { i ->
                    append("entry-$i: dev.brahmkshatriya.echo.models.Track(id=$i, title=\"Track ${i % 97}\")\n")
                }
            }.encodeToByteArray(),
        )
        val levels = listOf(
            listOf("-1", "--check"),
            listOf("-3", "--no-check"),
            listOf("-19", "--check"),
        )
        for ([name, raw] in cases) {
            for (flags in levels) {
                val compressed = compressWithCli(raw, flags)
                val decoded = decompressZstdPureKotlin(
                    src = compressed,
                    start = 0,
                    end = compressed.size,
                    expectedSize = raw.size.toLong(),
                    maxBytes = maxOf(raw.size.toLong(), 1024L),
                )
                assertContentEquals(raw, decoded, "Mismatch for case=$name flags=$flags")
            }
        }
    }

    @Test
    fun roundTripsConcatenatedFramesAndRealWasmBinaries() {
        if (!zstdAvailable()) return
        val partA = "First frame content repeated! ".repeat(500).encodeToByteArray()
        val partB = "Second frame content with different text! ".repeat(500).encodeToByteArray()
        val concat = compressWithCli(partA, listOf("-19", "--check")) +
            compressWithCli(partB, listOf("-3", "--check"))
        val decodedConcat = decompressZstdPureKotlin(
            src = concat,
            start = 0,
            end = concat.size,
            expectedSize = (partA.size + partB.size).toLong(),
            maxBytes = (partA.size + partB.size).toLong() + 1024L,
        )
        assertContentEquals(partA + partB, decodedConcat)

        val wasmCandidates = listOf(
            File("../exts/kmplayer-wasm/build/nanowasm/extension/extension.wasm"),
            File("../exts/offline/build/nanowasm/extension/extension.wasm"),
        ).filter(File::isFile)
        for (wasmFile in wasmCandidates) {
            val raw = wasmFile.readBytes()
            val compressed = compressWithCli(raw, listOf("-19", "--check"))
            val decoded = decompressZstdPureKotlin(
                src = compressed,
                start = 0,
                end = compressed.size,
                expectedSize = raw.size.toLong(),
                maxBytes = raw.size.toLong(),
            )
            assertContentEquals(raw, decoded, "Mismatch on real Wasm binary ${wasmFile.path}")
            assertTrue(compressed.size < raw.size)
        }
    }

    @Test
    fun detectsCorruptedContentChecksumAndReadsMethod93ZipArchive() {
        if (!zstdAvailable()) return
        val payload = "Integrity test payload for Echo Zstd ZIP method 93. ".repeat(400).encodeToByteArray()
        val compressed = compressWithCli(payload, listOf("-19", "--check"))
        val corrupted = compressed.copyOf()
        corrupted[corrupted.lastIndex] = (corrupted[corrupted.lastIndex].toInt() xor 0xFF).toByte()
        assertFailsWith<EchoPackageIntegrityException> {
            decompressZstdPureKotlin(corrupted, 0, corrupted.size, payload.size.toLong(), payload.size.toLong())
        }

        val zipBytes = buildSingleEntryZip("artifacts/extension.wasm", method = 93, raw = payload, compressed = compressed)
        val entries = readZipArchiveEntries(zipBytes)
        assertEquals(setOf("artifacts/extension.wasm"), entries.keys)
        assertContentEquals(payload, entries["artifacts/extension.wasm"])
    }

    private fun buildSingleEntryZip(
        name: String,
        method: Int,
        raw: ByteArray,
        compressed: ByteArray,
    ): ByteArray {
        val nameBytes = name.encodeToByteArray()
        val crc = CRC32().apply { update(raw) }.value
        val out = ByteArrayOutputStream()
        fun u16(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }
        fun u32(v: Long) {
            out.write((v and 0xFF).toInt())
            out.write(((v ushr 8) and 0xFF).toInt())
            out.write(((v ushr 16) and 0xFF).toInt())
            out.write(((v ushr 24) and 0xFF).toInt())
        }
        // Local File Header
        u32(0x04034b50L); u16(63); u16(0); u16(method); u16(0); u16(0)
        u32(crc); u32(compressed.size.toLong()); u32(raw.size.toLong()); u16(nameBytes.size); u16(0)
        out.write(nameBytes); out.write(compressed)
        val cdOffset = out.size().toLong()
        // Central Directory Header
        u32(0x02014b50L); u16(63); u16(63); u16(0); u16(method); u16(0); u16(0)
        u32(crc); u32(compressed.size.toLong()); u32(raw.size.toLong()); u16(nameBytes.size); u16(0); u16(0)
        u16(0); u16(0); u32(0); u32(0)
        out.write(nameBytes)
        val cdSize = out.size().toLong() - cdOffset
        // EOCD
        u32(0x06054b50L); u16(0); u16(0); u16(1); u16(1); u32(cdSize); u32(cdOffset); u16(0)
        return out.toByteArray()
    }
}

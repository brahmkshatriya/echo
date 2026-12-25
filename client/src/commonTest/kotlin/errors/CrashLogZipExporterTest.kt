package dev.brahmkshatriya.echo.app.errors

import dev.brahmkshatriya.echo.app.storage.CrashLogEntry
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.storage.CrashLogSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CrashLogZipExporterTest {

    @Test
    fun crc32MatchesStandardTestVector() {
        val bytes = "123456789".encodeToByteArray()
        assertEquals(0xCBF43926.toInt(), computeCrc32(bytes))
    }

    @Test
    fun utcDateTimeHandlesEpochAndLeapYears() {
        assertEquals(
            UtcDateTime(1970, 1, 1, 0, 0, 0),
            epochMillisToUtcDateTime(0L),
        )
        // 2024-02-29 23:59:58 UTC = 1709251198000L
        assertEquals(
            UtcDateTime(2024, 2, 29, 23, 59, 58),
            epochMillisToUtcDateTime(1_709_251_198_000L),
        )
        assertEquals(
            "2024-02-29 23:59:58 UTC",
            formatUtcIsoTimestamp(1_709_251_198_000L),
        )
    }

    @Test
    fun buildCrashLogsZipProducesValidReadableArchive() {
        val appCrash = CrashLogEntry(
            id = 1L,
            source = CrashLogSource.App,
            kind = CrashLogKind.FatalCrash,
            header = "App Crash",
            title = "IllegalStateException: boom",
            subtitle = "Thread: main",
            details = "IllegalStateException: boom\n    at dev.echo.Main(Main.kt:12)",
            platform = "Android 35",
            appVersion = "0.2.0",
            createdAtMs = 1_709_251_198_000L,
        )
        val extCrash = CrashLogEntry(
            id = 2L,
            source = CrashLogSource.Extension,
            kind = CrashLogKind.LoadError,
            extensionId = "dev.echo.soundcloud",
            extensionName = "SoundCloud",
            extensionVersion = "0.1.0",
            header = "Extension Load Error",
            title = "Wasm trap: unreachable",
            subtitle = "SoundCloud · v0.1.0",
            details = "Wasm trap: unreachable\n    at soundcloud.wasm",
            platform = "Kotlin/Native LINUX",
            appVersion = "0.2.0",
            createdAtMs = 1_709_251_258_000L,
        )

        val zipBytes = buildCrashLogsZip(
            entries = listOf(appCrash, extCrash),
            extensionNamesById = mapOf("dev.echo.soundcloud" to "SoundCloud"),
            filterLabel = "All",
            exportedAtMs = 1_709_251_300_000L,
            appVersion = "0.2.0",
            platformName = "Linux",
        )

        val extracted = parseStoredZipForTest(zipBytes)
        assertEquals(3, extracted.size)
        val readme = extracted["README.txt"]?.decodeToString()
        assertTrue(readme != null && "Total logs: 2 (App: 1, Extensions: 1)" in readme)
        val appPath = extracted.keys.first { it.startsWith("app/") && it.endsWith("_1.txt") }
        val extPath = extracted.keys.first { it.startsWith("extensions/dev.echo.soundcloud/") && it.endsWith("_2.txt") }
        assertTrue("IllegalStateException: boom" in extracted.getValue(appPath).decodeToString())
        assertTrue("Wasm trap: unreachable" in extracted.getValue(extPath).decodeToString())
    }

    private fun parseStoredZipForTest(bytes: ByteArray): Map<String, ByteArray> {
        fun u16(offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

        fun u32(offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 3].toInt() and 0xFF) shl 24)

        val eocdOffset = bytes.size - 22
        assertEquals(0x06054B50, u32(eocdOffset))
        val entryCount = u16(eocdOffset + 10)
        val centralDirOffset = u32(eocdOffset + 16)

        val result = linkedMapOf<String, ByteArray>()
        var cdPos = centralDirOffset
        repeat(entryCount) {
            assertEquals(0x02014B50, u32(cdPos))
            val expectedCrc = u32(cdPos + 16)
            val compSize = u32(cdPos + 20)
            val uncompSize = u32(cdPos + 24)
            val nameLen = u16(cdPos + 28)
            val extraLen = u16(cdPos + 30)
            val commentLen = u16(cdPos + 32)
            val localOffset = u32(cdPos + 42)
            val cdName = bytes.copyOfRange(cdPos + 46, cdPos + 46 + nameLen).decodeToString()
            cdPos += 46 + nameLen + extraLen + commentLen

            assertEquals(0x04034B50, u32(localOffset))
            assertEquals(0, u16(localOffset + 8))
            assertEquals(compSize, uncompSize)
            val localNameLen = u16(localOffset + 26)
            val localExtraLen = u16(localOffset + 28)
            val localName = bytes.copyOfRange(localOffset + 30, localOffset + 30 + localNameLen).decodeToString()
            assertEquals(cdName, localName)
            val dataStart = localOffset + 30 + localNameLen + localExtraLen
            val payload = bytes.copyOfRange(dataStart, dataStart + uncompSize)
            assertEquals(expectedCrc, computeCrc32(payload))
            result[cdName] = payload
        }
        assertEquals(eocdOffset, cdPos)
        return result
    }
}

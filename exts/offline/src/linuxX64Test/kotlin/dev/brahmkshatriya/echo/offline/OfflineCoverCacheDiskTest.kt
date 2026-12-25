package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.offline.audio.ExtractedArtwork
import dev.brahmkshatriya.echo.offline.source.fileUriToPath
import dev.brahmkshatriya.echo.offline.storage.OfflineCoverCache
import dev.brahmkshatriya.kmpstorage.createDirectoryKmpStorage
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import platform.posix.getpid
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OfflineCoverCacheDiskTest {

    @Test
    fun resolvedFileUriPointsToActualCachedCoverFile() = runTest {
        val rootDir = "/tmp/echo_offline_cover_test_${getpid()}"
        val storage = createDirectoryKmpStorage("dev.brahmkshatriya.echo.test", rootDir)
        val cache = OfflineCoverCache(storage)
        try {
            val jpegBytes = byteArrayOf(
                0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
                0x00, 0x10, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(),
                0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
                0xFF.toByte(), 0xD9.toByte(),
            )
            val key = cache.putIfAbsent(
                ExtractedArtwork(
                    bytes = jpegBytes,
                    mimeType = "image/jpeg",
                    contentHash = "testcover_1234",
                ),
            )
            assertTrue(cache.exists(key))

            val resolved = cache.resolveImageSource(key)
            val uri = assertIs<ImageSource.Uri>(resolved)
            assertTrue(uri.uri.startsWith("file://"), "Expected file:// URI, got ${uri.uri}")

            val diskPath = Path(fileUriToPath(uri.uri))
            assertTrue(SystemFileSystem.exists(diskPath), "Cached cover file missing at $diskPath")
            val readBack = SystemFileSystem.source(diskPath).buffered().use { it.readByteArray() }
            assertContentEquals(jpegBytes, readBack)
        } finally {
            cache.clear()
        }
    }
}

package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.offline.source.NativeLocalMusicSource
import dev.brahmkshatriya.kmpstorage.InMemoryKmpStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import platform.posix.getpid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalMusicWatcherLinuxTest {

    @Test
    fun inotifyWatchesRootAndNewSubdirectoriesInRealTimeAndShutsDownWhenInactive() = runTest {
        val baseDir = "/tmp/echo_offline_inotify_test_${getpid()}"
        val basePath = Path(baseDir)
        deleteTree(basePath)
        SystemFileSystem.createDirectories(basePath)

        val source = NativeLocalMusicSource()
        val controller = OfflineLibraryController(
            storage = InMemoryKmpStorage("test-linux-inotify"),
            source = source,
            watchDebounceMs = 80L,
        )
        try {
            controller.updateSettings(rescanAfter = false) { it.copy(minDurationSeconds = 0) }
            val root = NativeLocalMusicSource.rootForPath(baseDir, labelOverride = "TestMusic")
            controller.addRoot(root)
            controller.setActive(true)
            withContext(Dispatchers.Default) { delay(150L) }

            // 1. Create a track directly inside the watched root.
            val track1Path = Path("$baseDir/01.flac")
            writeFileBytes(track1Path, makeTestFlac("Root Song"))
            awaitTracks(controller) { it.map { t -> t.title } == listOf("Root Song") }

            // 2. Create a brand-new nested subfolder and drop a track inside it.
            val nestedDir = Path("$baseDir/NewAlbum/Disc1")
            SystemFileSystem.createDirectories(nestedDir)
            withContext(Dispatchers.Default) { delay(120L) }
            val track2Path = Path("$baseDir/NewAlbum/Disc1/02.flac")
            writeFileBytes(track2Path, makeTestFlac("Nested Song"))
            awaitTracks(controller) { tracks ->
                tracks.map { it.title }.toSet() == setOf("Root Song", "Nested Song")
            }

            // 3. Delete the first track and verify real-time removal.
            SystemFileSystem.delete(track1Path, mustExist = false)
            awaitTracks(controller) { it.map { t -> t.title } == listOf("Nested Song") }

            // 4. Shut down watchers when Offline is inactive; disk deletion should not run until reactivated.
            controller.setActive(false)
            SystemFileSystem.delete(track2Path, mustExist = false)
            withContext(Dispatchers.Default) { delay(250L) }
            assertEquals(listOf("Nested Song"), controller.database.loadAllTracks().map { it.title })

            // 5. Reactivating catches up automatically.
            controller.setActive(true)
            awaitTracks(controller) { it.isEmpty() }
        } finally {
            controller.close()
            deleteTree(basePath)
        }
    }

    private suspend fun awaitTracks(
        controller: OfflineLibraryController,
        predicate: (List<IndexedTrack>) -> Boolean,
    ) {
        withContext(Dispatchers.Default) {
            repeat(100) {
                if (predicate(controller.database.loadAllTracks())) return@withContext
                delay(40L)
            }
        }
        assertTrue(
            predicate(controller.database.loadAllTracks()),
            "Unexpected tracks: ${controller.database.loadAllTracks().map { it.title }}",
        )
    }

    private fun writeFileBytes(path: Path, bytes: ByteArray) {
        SystemFileSystem.sink(path).buffered().use { it.write(bytes) }
    }

    private fun deleteTree(path: Path) {
        if (!SystemFileSystem.exists(path)) return
        val meta = SystemFileSystem.metadataOrNull(path)
        if (meta?.isDirectory == true) {
            for (child in SystemFileSystem.list(path)) {
                deleteTree(child)
            }
        }
        SystemFileSystem.delete(path, mustExist = false)
    }

    private fun makeTestFlac(title: String): ByteArray {
        val streamInfo = ByteArray(34)
        val packed = (44_100L shl 44) or (1L shl 41) or (15L shl 36) or 441_000L
        for (i in 0..7) streamInfo[10 + i] = ((packed ushr (56 - i * 8)) and 0xFFL).toByte()
        val entries = listOf("TITLE=$title", "ARTIST=Watcher Artist")
        val vendor = "test".encodeToByteArray()
        val parts = mutableListOf(u32LE(vendor.size), vendor, u32LE(entries.size))
        for (e in entries) {
            val b = e.encodeToByteArray()
            parts += u32LE(b.size)
            parts += b
        }
        val comments = concat(*parts.toTypedArray())
        return concat(
            "fLaC".encodeToByteArray(),
            flacBlock(0, false, streamInfo),
            flacBlock(4, true, comments),
            ByteArray(128),
        )
    }

    private fun flacBlock(type: Int, isLast: Boolean, payload: ByteArray): ByteArray = concat(
        byteArrayOf(
            ((if (isLast) 0x80 else 0) or type).toByte(),
            ((payload.size shr 16) and 0xFF).toByte(),
            ((payload.size shr 8) and 0xFF).toByte(),
            (payload.size and 0xFF).toByte(),
        ),
        payload,
    )

    private fun u32LE(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(),
        ((v shr 24) and 0xFF).toByte(),
    )

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArray(parts.sumOf { it.size })
        var pos = 0
        for (p in parts) {
            p.copyInto(out, pos)
            pos += p.size
        }
        return out
    }
}

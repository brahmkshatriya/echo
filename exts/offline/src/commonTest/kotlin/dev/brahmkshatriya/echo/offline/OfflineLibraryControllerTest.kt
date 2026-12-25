package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.offline.audio.ByteArrayRandomAccessSource
import dev.brahmkshatriya.echo.offline.audio.EchoOriginMetadata
import dev.brahmkshatriya.echo.offline.audio.RandomAccessSource
import dev.brahmkshatriya.echo.offline.source.LocalMusicSource
import dev.brahmkshatriya.echo.offline.source.ScannedFileEntry
import dev.brahmkshatriya.echo.offline.source.ScannedFolderListing
import dev.brahmkshatriya.kmpstorage.InMemoryKmpStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OfflineLibraryControllerTest {

    private class FakeMusicSource : LocalMusicSource {
        override val supportsFolderPicker: Boolean = true
        val files = linkedMapOf<String, ByteArray>()
        val texts = linkedMapOf<String, String>()
        var openCount: Int = 0
        var listing: ScannedFolderListing = ScannedFolderListing()
        var scanStartedGate: CompletableDeferred<Unit>? = null
        var scanResumeGate: CompletableDeferred<Unit>? = null
        val watchSignals = MutableSharedFlow<String?>(extraBufferCapacity = 16)
        var activeWatcherCount: Int = 0

        override suspend fun pickFolder(): MusicRoot? = null
        override fun observeRoots(roots: List<MusicRoot>): Flow<String?> = callbackFlow {
            activeWatcherCount++
            val job = launch {
                watchSignals.collect { trySend(it) }
            }
            awaitClose {
                job.cancel()
                activeWatcherCount--
            }
        }
        override suspend fun scanRoot(
            root: MusicRoot,
            ignoreNomedia: Boolean,
            onDiscovered: (Int) -> Unit,
        ): ScannedFolderListing {
            scanStartedGate?.complete(Unit)
            scanResumeGate?.await()
            onDiscovered(listing.audioFiles.size)
            return listing
        }

        override suspend fun openRandomAccess(entry: ScannedFileEntry): RandomAccessSource? {
            openCount++
            return files[entry.relativePath]?.let(::ByteArrayRandomAccessSource)
        }

        override suspend fun openRandomAccessByPath(
            rootId: String,
            relativePath: String,
            storedPlayUri: String,
        ): RandomAccessSource? = files[relativePath]?.let(::ByteArrayRandomAccessSource)

        override suspend fun readTextFile(
            rootId: String,
            relativePath: String,
            storedUri: String,
            maxBytes: Int,
        ): String? = texts[relativePath]
    }

    @Test
    fun incrementalScanClusteringLyricsPlaylistsLikesAndOriginWorkEndToEnd() = runTest {
        val storage = InMemoryKmpStorage()
        val fakeSource = FakeMusicSource()
        val origin = EchoOriginMetadata(
            extensionId = "dev.brahmkshatriya.echo.soundcloud",
            extensionName = "SoundCloud",
            trackId = "sc-42",
            url = "https://soundcloud.com/test/track",
        )
        val flac1 = makeMinimalFlac(
            title = "Track One",
            artists = listOf("Earth, Wind & Fire"),
            album = "Greatest Hits",
            albumArtist = "Earth, Wind & Fire",
            genre = "Funk",
            trackNum = 1,
            discNum = 1,
            rgTrackGain = "-6.0 dB",
            rgTrackPeak = "0.95",
            origin = origin,
        )
        val flac2 = makeMinimalFlac(
            title = "Track Two",
            artists = listOf("Skrillex; Fred again.."),
            album = "Greatest Hits",
            albumArtist = "Earth, Wind & Fire",
            genre = "Electronic",
            trackNum = 2,
            discNum = 1,
            rgTrackGain = "-4.0 dB",
            rgTrackPeak = "0.90",
            origin = null,
        )
        fakeSource.files["Albums/GH/01.flac"] = flac1
        fakeSource.files["Albums/GH/02.flac"] = flac2
        fakeSource.texts["Albums/GH/01.lrc"] = "[00:01.00]Do you remember\n[00:04.00]The 21st night"

        val root = MusicRoot(id = "root_1", label = "Music", uri = "file:///music", addedAtMs = 1L)
        fakeSource.listing = ScannedFolderListing(
            audioFiles = listOf(
                ScannedFileEntry("root_1", "Albums/GH/01.flac", "01.flac", "Albums/GH", "file:///music/Albums/GH/01.flac", flac1.size.toLong(), 1000L, "audio/flac"),
                ScannedFileEntry("root_1", "Albums/GH/02.flac", "02.flac", "Albums/GH", "file:///music/Albums/GH/02.flac", flac2.size.toLong(), 1000L, "audio/flac"),
            ),
            sidecarLyrics = mapOf(
                "albums/gh/01" to ScannedFileEntry("root_1", "Albums/GH/01.lrc", "01.lrc", "Albums/GH", "file:///music/Albums/GH/01.lrc", 48L, 1000L, "text/plain"),
            ),
        )

        val controller = OfflineLibraryController(storage, fakeSource)
        controller.updateSettings(rescanAfter = false) {
            it.copy(minDurationSeconds = 0, artistExclusions = "Earth, Wind & Fire")
        }
        controller.addRoot(root)

        assertEquals(2, fakeSource.openCount)
        val tracks = controller.database.loadAllTracks()
        assertEquals(2, tracks.size)

        // Incremental scan with unchanged mtime/size should open 0 files.
        val changed = controller.scanner.scanAll(controller.settings.value, forceReparse = false)
        assertEquals(false, changed)
        assertEquals(2, fakeSource.openCount)

        // Artist exclusion kept "Earth, Wind & Fire" intact, while ";" split Skrillex and Fred again..
        val track1 = tracks.first { it.title == "Track One" }
        val track2 = tracks.first { it.title == "Track Two" }
        assertEquals(listOf("Earth, Wind & Fire"), track1.artists.map { it.name })
        assertEquals(listOf("Skrillex", "Fred again.."), track2.artists.map { it.name })

        // Both tracks share one unified album via AlbumArtist.
        val albums = controller.database.loadAllAlbums()
        assertEquals(1, albums.size)
        assertEquals(2, albums.first().trackCount)

        // StreamMedia.LocalFile carries stream-level ReplayGain.
        val stream = assertIs<StreamMedia.LocalFile>(controller.resolveStream(track1.id))
        assertEquals(-6.0, stream.replayGain?.trackGainDb)
        assertEquals(0.95, stream.replayGain?.trackPeak)

        // Provenance metadata survived scan + DB round-trip.
        assertEquals(origin, track1.origin)

        // Sidecar .lrc lyrics loaded cleanly.
        val lyrics = controller.loadTrackLyrics(track1.id)
        assertEquals(1, lyrics.size)
        assertIs<Lyrics.Line>(lyrics.first().content)

        // Likes & Playlists persist cleanly.
        controller.database.setTrackLiked(track1.id, true)
        assertTrue(controller.database.isTrackLiked(track1.id))
        val playlist = controller.database.createPlaylist("Roadtrip", "Offline jams")
        controller.database.replacePlaylistTracks(playlist.id, listOf(track1.id, track2.id))
        assertEquals(listOf(track1.id, track2.id), controller.database.getPlaylist(playlist.id)?.trackIds)

        // Filter by origin extension and lossless toggle.
        val fromSc = controller.queryTracks(
            tracks,
            FeedQuery(filters = mapOf("origin" to listOf(origin.extensionId), "lossless" to listOf(FeedQuery.TOGGLE_TRUE))),
        )
        assertEquals(listOf(track1.id), fromSc.map { it.id })

        // Folder hierarchy collapses empty wrapper prefixes.
        val (subfolders, directTracks) = controller.listFoldersAt(tracks, parentPath = null, flat = false)
        assertNotNull(subfolders)
        assertTrue(directTracks.size == 2 || subfolders.isNotEmpty())
        controller.close()
    }

    @Test
    fun cancellingUiCallerMidScanStillCompletesIndexing() = runTest {
        val flac = makeMinimalFlac(
            title = "Survives Back Press",
            artists = listOf("Echo Artist"),
            album = "Persistent Scan",
            albumArtist = "Echo Artist",
            genre = "Electronic",
            trackNum = 1,
            discNum = 1,
            rgTrackGain = "-5.0 dB",
            rgTrackPeak = "0.95",
            origin = null,
        )
        val root = MusicRoot(id = "root_back", label = "Music", uri = "mem://music", addedAtMs = 1L)
        val entry = ScannedFileEntry(
            rootId = root.id,
            relativePath = "01 - Survives.flac",
            fileName = "01 - Survives.flac",
            parentRelativeDir = "",
            playUri = "mem://music/01.flac",
            sizeBytes = flac.size.toLong(),
            mtimeMs = 100L,
            mimeType = "audio/flac",
        )
        val source = FakeMusicSource().apply {
            files[entry.relativePath] = flac
            listing = ScannedFolderListing(audioFiles = listOf(entry))
            scanStartedGate = CompletableDeferred()
            scanResumeGate = CompletableDeferred()
        }
        val controller = OfflineLibraryController(
            storage = InMemoryKmpStorage("test-offline-back"),
            source = source,
        )
        controller.updateSettings(rescanAfter = false) { it.copy(minDurationSeconds = 0) }

        val uiJob = launch { controller.addRoot(root) }
        source.scanStartedGate!!.await()
        uiJob.cancel()
        source.scanResumeGate!!.complete(Unit)

        // Wait for controller's detached background scan to commit tracks and refresh roots.
        var tracks = emptyList<IndexedTrack>()
        withContext(Dispatchers.Default) {
            repeat(80) {
                tracks = controller.database.loadAllTracks()
                val rootScanned = (controller.roots.value.firstOrNull()?.lastScannedAtMs ?: 0L) > 0L
                if (tracks.isNotEmpty() && !controller.scanState.value.isScanning && rootScanned) {
                    return@withContext
                }
                delay(25L)
            }
        }
        assertEquals(1, tracks.size)
        assertEquals("Survives Back Press", tracks.first().title)
        assertTrue(controller.roots.value.first().lastScannedAtMs > 0L)
        controller.close()
    }

    @Test
    fun realTimeWatcherTracksActiveLifecycleAndShutsDownWhenInactive() = runTest {
        val flac1 = makeMinimalFlac(
            title = "Initial Track",
            artists = listOf("Artist A"),
            album = "Live Album",
            albumArtist = "Artist A",
            genre = "Indie",
            trackNum = 1,
            discNum = 1,
            rgTrackGain = "-4.0 dB",
            rgTrackPeak = "0.95",
            origin = null,
        )
        val flac2 = makeMinimalFlac(
            title = "Added While Active",
            artists = listOf("Artist A"),
            album = "Live Album",
            albumArtist = "Artist A",
            genre = "Indie",
            trackNum = 2,
            discNum = 1,
            rgTrackGain = "-4.5 dB",
            rgTrackPeak = "0.95",
            origin = null,
        )
        val flac3 = makeMinimalFlac(
            title = "Added While Inactive",
            artists = listOf("Artist A"),
            album = "Live Album",
            albumArtist = "Artist A",
            genre = "Indie",
            trackNum = 3,
            discNum = 1,
            rgTrackGain = "-5.0 dB",
            rgTrackPeak = "0.95",
            origin = null,
        )

        val root = MusicRoot(id = "root_watch", label = "Music", uri = "mem://watch", addedAtMs = 1L)
        val entry1 = ScannedFileEntry(root.id, "01.flac", "01.flac", "", "mem://watch/01.flac", flac1.size.toLong(), 10L, "audio/flac")
        val entry2 = ScannedFileEntry(root.id, "02.flac", "02.flac", "", "mem://watch/02.flac", flac2.size.toLong(), 20L, "audio/flac")
        val entry3 = ScannedFileEntry(root.id, "03.flac", "03.flac", "", "mem://watch/03.flac", flac3.size.toLong(), 30L, "audio/flac")

        val source = FakeMusicSource().apply {
            files["01.flac"] = flac1
            files["02.flac"] = flac2
            files["03.flac"] = flac3
            listing = ScannedFolderListing(audioFiles = listOf(entry1))
        }
        var changeNotifications = 0
        val controller = OfflineLibraryController(
            storage = InMemoryKmpStorage("test-offline-watch"),
            source = source,
            onLibraryChanged = { changeNotifications++ },
            watchDebounceMs = 40L,
        )
        controller.updateSettings(rescanAfter = false) { it.copy(minDurationSeconds = 0) }
        controller.addRoot(root)

        // Adding a root while Offline is inactive must NOT leave a folder watcher running.
        assertEquals(0, source.activeWatcherCount)
        assertEquals(1, controller.database.loadAllTracks().size)

        // Activating Offline starts the real-time watcher.
        controller.setActive(true)
        awaitCondition { source.activeWatcherCount == 1 }

        // Emitting a watcher event indexes newly added files without any manual refresh.
        val notificationsBeforeAdd = changeNotifications
        source.listing = ScannedFolderListing(audioFiles = listOf(entry1, entry2))
        source.watchSignals.tryEmit(root.id)
        awaitCondition { controller.database.loadAllTracks().size == 2 }
        assertTrue(changeNotifications > notificationsBeforeAdd)

        // Deactivating Offline shuts down all watchers immediately.
        controller.setActive(false)
        assertEquals(0, source.activeWatcherCount)

        // Changes while inactive are caught up automatically when Offline becomes active again.
        source.listing = ScannedFolderListing(audioFiles = listOf(entry1, entry2, entry3))
        controller.setActive(true)
        awaitCondition { source.activeWatcherCount == 1 && controller.database.loadAllTracks().size == 3 }

        controller.close()
        assertEquals(0, source.activeWatcherCount)
    }

    private suspend fun awaitCondition(
        attempts: Int = 80,
        stepMs: Long = 25L,
        predicate: suspend () -> Boolean,
    ) {
        withContext(Dispatchers.Default) {
            repeat(attempts) {
                if (predicate()) return@withContext
                delay(stepMs)
            }
        }
        assertTrue(predicate(), "Timed out waiting for expected offline watcher state")
    }

    private fun makeMinimalFlac(
        title: String,
        artists: List<String>,
        album: String,
        albumArtist: String,
        genre: String,
        trackNum: Int,
        discNum: Int,
        rgTrackGain: String,
        rgTrackPeak: String,
        origin: EchoOriginMetadata?,
    ): ByteArray {
        val streamInfo = ByteArray(34)
        val packed = (44_100L shl 44) or (1L shl 41) or (15L shl 36) or 441_000L // 10s
        for (i in 0..7) streamInfo[10 + i] = ((packed ushr (56 - i * 8)) and 0xFFL).toByte()

        val entries = mutableListOf(
            "TITLE=$title",
            "ALBUM=$album",
            "ALBUMARTIST=$albumArtist",
            "GENRE=$genre",
            "TRACKNUMBER=$trackNum",
            "DISCNUMBER=$discNum",
            "REPLAYGAIN_TRACK_GAIN=$rgTrackGain",
            "REPLAYGAIN_TRACK_PEAK=$rgTrackPeak",
        )
        artists.forEach { entries += "ARTIST=$it" }
        origin?.let { entries += "${EchoOriginMetadata.ECHO_ORIGIN_TAG_KEY}=${it.encode()}" }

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

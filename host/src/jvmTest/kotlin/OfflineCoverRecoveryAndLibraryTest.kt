package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoFileEntry
import dev.brahmkshatriya.echo.models.EchoFileRoot
import dev.brahmkshatriya.echo.models.EchoFileScanChunk
import dev.brahmkshatriya.echo.models.EchoFileSliceResult
import dev.brahmkshatriya.echo.models.EchoFilesCapabilities
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.nanowasm.NanoWasmCooperativeCancelException
import dev.brahmkshatriya.nanowasm.NanoWasmHttpHandler
import dev.brahmkshatriya.nanowasm.NanoWasmHttpHeader
import dev.brahmkshatriya.nanowasm.NanoWasmHttpResponse
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

class OfflineCoverRecoveryAndLibraryTest {

    @Test
    fun offlineLibraryExposesAlbumsTabAndRecoversCoversAfterCacheWipe() = runBlocking {
        val archive = loadOfflineExtensionArchiveForTest() ?: return@runBlocking
        val runtime = JvmEchoRuntimeResources.loadEmbeddedNanoWasmRuntime()
        val storage = InMemoryEchoStorage()
        val events = mutableListOf<ExtensionEvent>()

        val coverA = buildSyntheticPng(tag = 0x11)
        val coverB = buildSyntheticPng(tag = 0x22)
        val filePayloads = linkedMapOf(
            "AlbumOne/track1.mp3" to buildId3Mp3("Track 1", "Artist A", "Album One", coverA),
            "AlbumOne/track2.mp3" to buildId3Mp3("Track 2", "Artist A", "Album One", coverA),
            "AlbumOne/track3.mp3" to buildId3Mp3("Track 3", "Artist A", "Album One", coverA),
            "AlbumTwo/track4.mp3" to buildId3Mp3("Track 4", "Artist B", "Album Two", coverB),
        )
        val fakeFiles = CacheBackedFakeEchoFiles(storage = storage, filePayloads = filePayloads)
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                runtime = runtime,
                storageProvider = { _, _ -> storage },
                sharedStorageProvider = { _ -> InMemoryEchoStorage() },
                filesProvider = { _, _, _ -> fakeFiles },
                eventSink = { _, event -> events += event },
            ),
        )
        try {
            val ext = manager.loadPackage(archive, startImmediately = true).single()
            val homeBefore = ext.homePage(null, null)
            val onboarding = homeBefore.items.filterIsInstance<FeedItem.Custom>().single()
            ext.invokeUiAction(onboarding.surfaceId!!, "pick_folder", null, emptyMap())
            pumpOfflineScanToCompletion(ext, events)

            // 1. Verify Library exposes the 'Albums' tab with indexed albums and covers.
            val libraryTabs = ext.libraryTabs()
            val albumsTab = libraryTabs.firstOrNull { it.id == "albums" }
            assertNotNull(albumsTab, "Expected 'albums' tab in Library tabs, got: $libraryTabs")
            assertEquals("Albums", albumsTab.title)

            val albumsPageBefore = ext.libraryPage(albumsTab, null)
            val albumsBefore = albumsPageBefore.items.filterIsInstance<FeedItem.Media>()
                .mapNotNull { it.item as? Album }
            assertEquals(2, albumsBefore.size, "Expected 2 albums in Library Albums tab")
            assertTrue(albumsBefore.all { it.cover != null }, "Expected all albums to have covers initially")
            assertEquals(2, storage.list(EchoStorage.StorageArea.Cache, "covers").size)

            // 2. Simulate SD Maid / Android Clear Cache wiping cover cache + mirror files.
            wipeCoverCache(storage, fakeFiles)
            assertTrue(storage.list(EchoStorage.StorageArea.Cache, "covers").isEmpty())

            // On-demand recovery when viewing albums/tracks right after cache wipe.
            val albumsPageAfterWipe = ext.libraryPage(Tab("albums", "Albums"), null)
            val albumsAfterWipe = albumsPageAfterWipe.items.filterIsInstance<FeedItem.Media>()
                .mapNotNull { it.item as? Album }
            assertEquals(2, albumsAfterWipe.size)
            assertTrue(
                albumsAfterWipe.all { it.cover is ImageSource.Uri },
                "Expected missing covers to recover on demand, got: ${albumsAfterWipe.map { it.cover }}",
            )
            assertEquals(2, storage.list(EchoStorage.StorageArea.Cache, "covers").size)

            // 3. Wipe cache again and verify onSelected() automatically triggers recovery scan
            //    while skipping sibling tracks that share an already-recovered cover.
            wipeCoverCache(storage, fakeFiles)
            events.clear()
            fakeFiles.readHeaderCount = 0

            ext.selected()
            assertTrue(
                events.any { it is ExtensionEvent.Progress && !it.finished },
                "Expected onSelected() to start automatic cover recovery scan after cache wipe",
            )
            pumpOfflineScanToCompletion(ext, events)

            assertTrue(
                events.any { it is ExtensionEvent.FeedInvalidated },
                "Expected recovery scan to emit FeedInvalidated",
            )
            assertEquals(
                2,
                fakeFiles.readHeaderCount,
                "Expected recovery scan to open only 1 track per unique missing cover (2 total, not 4)",
            )
            assertEquals(2, storage.list(EchoStorage.StorageArea.Cache, "covers").size)

            // Verify loadTrack also resolves the recovered cover cleanly.
            val albumOneTracks = ext.loadAlbumTracks(albumsBefore.first { it.title == "Album One" }, null).items
            val reloadedTrack: Track = ext.loadTrack(albumOneTracks.first())
            assertTrue(reloadedTrack.cover is ImageSource.Uri, "Expected reloaded track to have recovered cover")
        } finally {
            manager.close()
        }
    }

    @Test
    fun offlineLazyCustomArtistImagesDoNotBlockLoadTrack() = runBlocking {
        val archive = loadOfflineExtensionArchiveForTest() ?: return@runBlocking
        val runtime = JvmEchoRuntimeResources.loadEmbeddedNanoWasmRuntime()
        val storage = InMemoryEchoStorage()
        val events = mutableListOf<ExtensionEvent>()
        val requestedUrls = mutableListOf<String>()

        val albumCoverA = buildSyntheticPng(tag = 0x31)
        val albumCoverB = buildSyntheticPng(tag = 0x42)
        val portraitPng = buildSyntheticPng(tag = 0x77)
        val filePayloads = linkedMapOf(
            "AlbumOne/track1.mp3" to buildId3Mp3("Around the World", "Daft Punk", "Homework", albumCoverA),
            "AlbumTwo/track2.mp3" to buildId3Mp3("Obscure Cut", "Local Garage Band", "Demo Tape", albumCoverB),
        )
        val fakeFiles = CacheBackedFakeEchoFiles(storage = storage, filePayloads = filePayloads)
        val mockHttp = NanoWasmHttpHandler { req ->
            requestedUrls += req.url
            when {
                req.url.contains("api.deezer.com/search/artist") && req.url.contains("Daft") -> NanoWasmHttpResponse(
                    statusCode = 200,
                    headers = listOf(NanoWasmHttpHeader("content-type", "application/json")),
                    body = """{"data":[{"id":27,"name":"Daft Punk","picture_big":"https://cdn.dzcdn.net/images/artist/daft/500x500.jpg","nb_fan":4200000}]}""".encodeToByteArray(),
                )
                req.url.contains("api.deezer.com/search/artist") -> NanoWasmHttpResponse(
                    statusCode = 200,
                    headers = listOf(NanoWasmHttpHeader("content-type", "application/json")),
                    body = """{"data":[]}""".encodeToByteArray(),
                )
                req.url.contains("cdn.dzcdn.net") -> NanoWasmHttpResponse(
                    statusCode = 200,
                    headers = listOf(NanoWasmHttpHeader("content-type", "image/png")),
                    body = portraitPng,
                )
                else -> NanoWasmHttpResponse(statusCode = 404, headers = emptyList(), body = ByteArray(0))
            }
        }
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                runtime = runtime,
                customHttpHandler = { mockHttp },
                storageProvider = { _, _ -> storage },
                sharedStorageProvider = { _ -> InMemoryEchoStorage() },
                filesProvider = { _, _, _ -> fakeFiles },
                eventSink = { _, event -> events += event },
            ),
        )
        try {
            val ext = manager.loadPackage(archive, startImmediately = true).single()
            assertTrue(Capability.CustomImage in ext.capabilities, "echo-offline must advertise Capability.CustomImage")

            val onboarding = ext.homePage(null, null).items.filterIsInstance<FeedItem.Custom>().single()
            ext.invokeUiAction(onboarding.surfaceId!!, "pick_folder", null, emptyMap())
            pumpOfflineScanToCompletion(ext, events)

            val albums = ext.libraryPage(Tab("albums", "Albums"), null).items
                .filterIsInstance<FeedItem.Media>()
                .mapNotNull { it.item as? Album }
            val daftTrackPartial = ext.loadAlbumTracks(albums.first { it.title == "Homework" }, null).items.single()
            val localTrackPartial = ext.loadAlbumTracks(albums.first { it.title == "Demo Tape" }, null).items.single()

            // 1. loadTrack must NEVER hit the network; uncached artists emit ImageSource.Custom lazily.
            requestedUrls.clear()
            val loadedDaft = ext.loadTrack(daftTrackPartial)
            assertEquals(emptyList(), requestedUrls, "loadTrack must not perform network I/O")
            val daftCover = loadedDaft.artists.single().cover
            assertTrue(daftCover is ImageSource.Custom, "Expected lazy ImageSource.Custom, got: $daftCover")

            // 2. Resolving the custom image lazily fetches + caches the portrait.
            val t0 = TimeSource.Monotonic.markNow()
            val resolvedDaft = ext.loadImage(daftCover.id)
            val elapsedMs = t0.elapsedNow().inWholeMilliseconds
            assertTrue(resolvedDaft is ImageSource.Uri, "Expected cached portrait URI, got: $resolvedDaft (urls=$requestedUrls, elapsed=${elapsedMs}ms)")
            assertTrue(requestedUrls.any { it.contains("api.deezer.com/search/artist") }, "urls=$requestedUrls, elapsed=${elapsedMs}ms")
            assertTrue(requestedUrls.any { it.contains("cdn.dzcdn.net") }, "Expected CDN fetch, urls=$requestedUrls, resolved=$resolvedDaft, daftCover=$daftCover, elapsed=${elapsedMs}ms")

            // 3. Subsequent loadTrack immediately returns the cached URI without HTTP or Custom indirection.
            val beforeReloadCount = requestedUrls.size
            val reloadedDaft = ext.loadTrack(daftTrackPartial)
            assertEquals(beforeReloadCount, requestedUrls.size, "Cached artist portrait should not re-fetch")
            assertTrue(reloadedDaft.artists.single().cover is ImageSource.Uri)

            // 4. When Deezer has no match, loadImage gracefully falls back to the artist's local album cover.
            val loadedLocal = ext.loadTrack(localTrackPartial)
            val localCover = loadedLocal.artists.single().cover
            assertTrue(localCover is ImageSource.Custom, "Expected lazy ImageSource.Custom for uncached artist")
            val resolvedLocal = ext.loadImage(localCover.id)
            assertTrue(resolvedLocal is ImageSource.Uri, "Expected local album cover fallback, got: $resolvedLocal")
        } finally {
            manager.close()
        }
    }

    @Test
    fun offlineLazyCustomAlbumAndTrackCoversFallbackAndCache() = runBlocking {
        val archive = loadOfflineExtensionArchiveForTest() ?: return@runBlocking
        val runtime = JvmEchoRuntimeResources.loadEmbeddedNanoWasmRuntime()
        val storage = InMemoryEchoStorage()
        val events = mutableListOf<ExtensionEvent>()
        val requestedUrls = mutableListOf<String>()

        val embeddedPng = buildSyntheticPng(tag = 0x51)
        val onlineAlbumPng = buildSyntheticPng(tag = 0x61)
        val onlineTrackPng = buildSyntheticPng(tag = 0x71)
        val filePayloads = linkedMapOf(
            "Embedded/track0.mp3" to buildId3Mp3("Embedded Song", "Tagged Artist", "Tagged Album", embeddedPng),
            "RAM/track1.mp3" to buildId3Mp3("Give Life Back to Music", "Daft Punk", "Random Access Memories", null),
            "RAM/track2.mp3" to buildId3Mp3("Instant Crush", "Daft Punk", "Random Access Memories", null),
            "Downloads/track3.mp3" to buildId3Mp3("Get Lucky", "Daft Punk", "Downloads", null),
        )
        val fakeFiles = CacheBackedFakeEchoFiles(storage = storage, filePayloads = filePayloads)
        val mockHttp = buildItunesMockHttpHandler(requestedUrls, onlineAlbumPng, onlineTrackPng)
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                runtime = runtime,
                customHttpHandler = { mockHttp },
                storageProvider = { _, _ -> storage },
                sharedStorageProvider = { _ -> InMemoryEchoStorage() },
                filesProvider = { _, _, _ -> fakeFiles },
                eventSink = { _, event -> events += event },
            ),
        )
        try {
            val ext = manager.loadPackage(archive, startImmediately = true).single()
            val onboarding = ext.homePage(null, null).items.filterIsInstance<FeedItem.Custom>().single()
            ext.invokeUiAction(onboarding.surfaceId!!, "pick_folder", null, emptyMap())
            pumpOfflineScanToCompletion(ext, events)

            val albums = ext.libraryPage(Tab("albums", "Albums"), null).items
                .filterIsInstance<FeedItem.Media>()
                .mapNotNull { it.item as? Album }
            assertEquals(emptyList(), requestedUrls, "Album listing must not hit the network")

            // 1. Embedded art always wins immediately over online cover lookup.
            val taggedAlbum = albums.first { it.title == "Tagged Album" }
            assertTrue(taggedAlbum.cover is ImageSource.Uri, "Embedded album cover should stay local URI")

            // 2. Missing album cover emits shared ImageSource.Custom("album:...") for album + its tracks.
            val ramAlbum = albums.first { it.title == "Random Access Memories" }
            val ramAlbumCover = ramAlbum.cover as? ImageSource.Custom
            assertNotNull(ramAlbumCover, "Expected lazy ImageSource.Custom for missing album cover, got: ${ramAlbum.cover}")
            assertTrue(ramAlbumCover.id.startsWith("album:"), "Expected album: prefix, got: ${ramAlbumCover.id}")

            val ramTracks = ext.loadAlbumTracks(ramAlbum, null).items
            assertEquals(2, ramTracks.size)
            assertEquals(ramAlbumCover.id, (ramTracks[0].cover as? ImageSource.Custom)?.id)
            assertEquals(ramAlbumCover.id, (ramTracks[1].cover as? ImageSource.Custom)?.id)
            assertEquals(emptyList(), requestedUrls, "Album track listing must not hit the network")

            // 3. Resolving the album custom image fetches iTunes album art once at 600x600 and caches it.
            val resolvedAlbum = ext.loadImage(ramAlbumCover.id)
            assertTrue(resolvedAlbum is ImageSource.Uri, "Expected cached album cover URI, got: $resolvedAlbum (urls=$requestedUrls)")
            assertTrue(requestedUrls.any { it.contains("itunes.apple.com/search") && it.contains("entity=album") })
            assertTrue(requestedUrls.any { it.contains("is1-ssl.mzstatic.com") && it.contains("600x600bb.jpg") })

            val afterAlbumFetchCount = requestedUrls.size
            val reloadedRamTrack = ext.loadTrack(ramTracks[1])
            assertEquals(afterAlbumFetchCount, requestedUrls.size, "Cached online album cover should not re-fetch")
            assertTrue(reloadedRamTrack.cover is ImageSource.Uri, "Sibling track should inherit cached online album cover")

            // 4. Missing cover in placeholder album ("Downloads") falls back to lazy track: lookup.
            val downloadsAlbum = albums.first { it.title == "Downloads" }
            val downloadTrackPartial = ext.loadAlbumTracks(downloadsAlbum, null).items.single()
            val downloadTrackCover = downloadTrackPartial.cover as? ImageSource.Custom
            assertNotNull(downloadTrackCover, "Expected lazy ImageSource.Custom for track cover, got: ${downloadTrackPartial.cover}")
            assertTrue(downloadTrackCover.id.startsWith("track:"), "Expected track: prefix, got: ${downloadTrackCover.id}")

            val resolvedTrack = ext.loadImage(downloadTrackCover.id)
            assertTrue(resolvedTrack is ImageSource.Uri, "Expected cached track cover URI, got: $resolvedTrack (urls=$requestedUrls)")
            assertTrue(requestedUrls.any { it.contains("itunes.apple.com/search") && it.contains("entity=song") })

            val afterTrackFetchCount = requestedUrls.size
            val reloadedDownloadTrack = ext.loadTrack(downloadTrackPartial)
            assertEquals(afterTrackFetchCount, requestedUrls.size, "Cached online track cover should not re-fetch")
            assertTrue(reloadedDownloadTrack.cover is ImageSource.Uri)

            // 5. Verify cached online covers are stored under online_cover_* and survive rescan pruning.
            val coverFiles = storage.list(EchoStorage.StorageArea.Cache, "covers")
            assertTrue(coverFiles.count { it.startsWith("online_cover_") } == 2, "Expected 2 online covers, got: $coverFiles")
        } finally {
            manager.close()
        }
    }

    @Test
    fun offlineSlowLoadImagePreemptsCooperativelyForImmediateTrackPlayback() = runBlocking {
        val archive = loadOfflineExtensionArchiveForTest() ?: return@runBlocking
        val runtime = JvmEchoRuntimeResources.loadEmbeddedNanoWasmRuntime()
        val storage = InMemoryEchoStorage()
        val events = mutableListOf<ExtensionEvent>()
        val firstHttpStarted = CompletableDeferred<Unit>()
        var itunesAttempts = 0
        val onlineAlbumPng = buildSyntheticPng(tag = 0x81)

        val filePayloads = linkedMapOf(
            "RAM/track1.mp3" to buildId3Mp3("Give Life Back to Music", "Daft Punk", "Random Access Memories", null),
        )
        val fakeFiles = CacheBackedFakeEchoFiles(storage = storage, filePayloads = filePayloads)
        val mockHttp = NanoWasmHttpHandler { req ->
            when {
                req.url.contains("itunes.apple.com/search") -> {
                    val attempt = ++itunesAttempts
                    if (attempt == 1) {
                        firstHttpStarted.complete(Unit)
                        delay(2_500.milliseconds)
                    }
                    NanoWasmHttpResponse(
                        statusCode = 200,
                        headers = listOf(NanoWasmHttpHeader("content-type", "application/json")),
                        body = """{"resultCount":1,"results":[{"artistName":"Daft Punk","collectionName":"Random Access Memories","artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/ram/100x100bb.jpg"}]}""".encodeToByteArray(),
                    )
                }
                req.url.contains("is1-ssl.mzstatic.com/image/thumb/ram/600x600bb.jpg") -> NanoWasmHttpResponse(
                    statusCode = 200,
                    headers = listOf(NanoWasmHttpHeader("content-type", "image/png")),
                    body = onlineAlbumPng,
                )
                else -> NanoWasmHttpResponse(statusCode = 404, headers = emptyList(), body = ByteArray(0))
            }
        }
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                runtime = runtime,
                customHttpHandler = { mockHttp },
                storageProvider = { _, _ -> storage },
                sharedStorageProvider = { _ -> InMemoryEchoStorage() },
                filesProvider = { _, _, _ -> fakeFiles },
                eventSink = { _, event -> events += event },
            ),
        )
        try {
            val ext = manager.loadPackage(archive, startImmediately = true).single()
            val onboarding = ext.homePage(null, null).items.filterIsInstance<FeedItem.Custom>().single()
            ext.invokeUiAction(onboarding.surfaceId!!, "pick_folder", null, emptyMap())
            pumpOfflineScanToCompletion(ext, events)

            val ramAlbum = ext.libraryPage(Tab("albums", "Albums"), null).items
                .filterIsInstance<FeedItem.Media>()
                .mapNotNull { it.item as? Album }
                .single()
            val trackPartial = ext.loadAlbumTracks(ramAlbum, null).items.single()
            val customCover = trackPartial.cover as? ImageSource.Custom
            assertNotNull(customCover)

            // Start slow loadImage in background, wait until iTunes HTTP request is in flight.
            val imageJob = async { ext.loadImage(customCover.id) }
            firstHttpStarted.await()
            delay(20.milliseconds)

            // Cooperatively preempt loadImage and immediately resolve track + stream for playback.
            val t0 = TimeSource.Monotonic.markNow()
            imageJob.cancel(NanoWasmCooperativeCancelException("foreground playback"))
            val loadedTrack = ext.loadTrack(trackPartial)
            val stream = ext.resolveStream(loadedTrack, loadedTrack.streamables.first())
            val playbackResolveMs = t0.elapsedNow().inWholeMilliseconds

            assertFailsWith<NanoWasmCooperativeCancelException> { imageJob.await() }
            assertNotNull(stream)
            assertTrue(
                playbackResolveMs < 500L,
                "Expected loadTrack+resolveStream to preempt slow loadImage in <500ms, took ${playbackResolveMs}ms",
            )

            // Retrying loadImage after playback starts must succeed cleanly without negative-caching the preempted run.
            val retriedCover = ext.loadImage(customCover.id)
            assertTrue(retriedCover is ImageSource.Uri, "Expected retried cover URI, got: $retriedCover")
        } finally {
            manager.close()
        }
    }

    @Test
    fun offlineMultiplexedRpcRunsPlaybackAndMultipleImagesConcurrently() = runBlocking {
        val archive = loadOfflineExtensionArchiveForTest() ?: return@runBlocking
        val runtime = JvmEchoRuntimeResources.loadEmbeddedNanoWasmRuntime()
        val storage = InMemoryEchoStorage()
        val events = mutableListOf<ExtensionEvent>()
        val itunesStarted = CompletableDeferred<Unit>()
        val deezerStarted = CompletableDeferred<Unit>()
        val releaseHttp = CompletableDeferred<Unit>()
        val albumPng = buildSyntheticPng(tag = 0x91)
        val artistPng = buildSyntheticPng(tag = 0x92)

        val filePayloads = linkedMapOf(
            "RAM/track1.mp3" to buildId3Mp3("Give Life Back to Music", "Daft Punk", "Random Access Memories", null),
        )
        val fakeFiles = CacheBackedFakeEchoFiles(storage = storage, filePayloads = filePayloads)
        val mockHttp = NanoWasmHttpHandler { req ->
            when {
                req.url.contains("itunes.apple.com/search") -> {
                    itunesStarted.complete(Unit)
                    releaseHttp.await()
                    NanoWasmHttpResponse(
                        statusCode = 200,
                        headers = listOf(NanoWasmHttpHeader("content-type", "application/json")),
                        body = """{"resultCount":1,"results":[{"artistName":"Daft Punk","collectionName":"Random Access Memories","artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/ram/100x100bb.jpg"}]}""".encodeToByteArray(),
                    )
                }
                req.url.contains("is1-ssl.mzstatic.com/image/thumb/ram/600x600bb.jpg") -> NanoWasmHttpResponse(
                    statusCode = 200,
                    headers = listOf(NanoWasmHttpHeader("content-type", "image/png")),
                    body = albumPng,
                )
                req.url.contains("api.deezer.com/search/artist") -> {
                    deezerStarted.complete(Unit)
                    releaseHttp.await()
                    NanoWasmHttpResponse(
                        statusCode = 200,
                        headers = listOf(NanoWasmHttpHeader("content-type", "application/json")),
                        body = """{"data":[{"id":27,"name":"Daft Punk","picture_big":"https://cdn-images.dzcdn.net/images/artist/daft/500x500.jpg","nb_fan":4000000}]}""".encodeToByteArray(),
                    )
                }
                req.url.contains("cdn-images.dzcdn.net/images/artist/daft/500x500.jpg") -> NanoWasmHttpResponse(
                    statusCode = 200,
                    headers = listOf(NanoWasmHttpHeader("content-type", "image/png")),
                    body = artistPng,
                )
                else -> NanoWasmHttpResponse(statusCode = 404, headers = emptyList(), body = ByteArray(0))
            }
        }
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                runtime = runtime,
                customHttpHandler = { mockHttp },
                storageProvider = { _, _ -> storage },
                sharedStorageProvider = { _ -> InMemoryEchoStorage() },
                filesProvider = { _, _, _ -> fakeFiles },
                eventSink = { _, event -> events += event },
            ),
        )
        try {
            val ext = manager.loadPackage(archive, startImmediately = true).single()
            assertTrue(ext.supportsConcurrentInvocations, "Expected offline extension to support multiplexed RPCs")
            val onboarding = ext.homePage(null, null).items.filterIsInstance<FeedItem.Custom>().single()
            ext.invokeUiAction(onboarding.surfaceId!!, "pick_folder", null, emptyMap())
            pumpOfflineScanToCompletion(ext, events)

            val ramAlbum = ext.libraryPage(Tab("albums", "Albums"), null).items
                .filterIsInstance<FeedItem.Media>()
                .mapNotNull { it.item as? Album }
                .single()
            val trackPartial = ext.loadAlbumTracks(ramAlbum, null).items.single()
            val albumCoverKey = assertNotNull(trackPartial.cover as? ImageSource.Custom)
            val artistCoverKey = assertNotNull(trackPartial.artists.single().cover as? ImageSource.Custom)

            // Start BOTH custom image loads concurrently and verify BOTH reach HTTP simultaneously!
            val albumImageJob = async { ext.loadImage(albumCoverKey.id) }
            val artistImageJob = async { ext.loadImage(artistCoverKey.id) }
            itunesStarted.await()
            deezerStarted.await()

            // While BOTH loadImage calls remain suspended on HTTP, foreground playback & home calls must finish immediately!
            val t0 = TimeSource.Monotonic.markNow()
            val homeJob = async { ext.homePage(null, null) }
            val trackJob = async { ext.loadTrack(trackPartial) }
            val home = homeJob.await()
            val loadedTrack = trackJob.await()
            val stream = ext.resolveStream(loadedTrack, loadedTrack.streamables.first())
            val elapsedMs = t0.elapsedNow().inWholeMilliseconds

            assertTrue(home.items.isNotEmpty())
            assertNotNull(stream)
            assertTrue(
                elapsedMs < 500L,
                "Expected concurrent homePage+loadTrack+resolveStream while 2 loadImage calls are in flight to take <500ms, took ${elapsedMs}ms",
            )

            // Release HTTP and verify both in-flight image fetches finish cleanly without being cancelled or retried.
            releaseHttp.complete(Unit)
            val resolvedAlbum = albumImageJob.await()
            val resolvedArtist = artistImageJob.await()
            assertTrue(resolvedAlbum is ImageSource.Uri, "Expected album cover URI, got: $resolvedAlbum")
            assertTrue(resolvedArtist is ImageSource.Uri, "Expected artist portrait URI, got: $resolvedArtist")
        } finally {
            manager.close()
        }
    }

    @Test
    fun offlineEmptySearchSongsPaginationBatchesCoversAndSkipsRootChecks() = runBlocking {
        val archive = loadOfflineExtensionArchiveForTest() ?: return@runBlocking
        val runtime = JvmEchoRuntimeResources.loadEmbeddedNanoWasmRuntime()
        val storage = InMemoryEchoStorage()
        val events = mutableListOf<ExtensionEvent>()

        val albumCovers = List(5) { idx -> buildSyntheticPng(tag = 0x50 + idx) }
        val filePayloads = linkedMapOf<String, ByteArray>()
        for (i in 1..75) {
            val albumIdx = (i - 1) / 15
            val padded = i.toString().padStart(2, '0')
            filePayloads["Album${albumIdx + 1}/track_$padded.mp3"] = buildId3Mp3(
                title = "Track $padded",
                artist = "Artist ${albumIdx + 1}",
                album = "Album ${albumIdx + 1}",
                coverPng = albumCovers[albumIdx],
            )
        }
        val fakeFiles = CacheBackedFakeEchoFiles(storage = storage, filePayloads = filePayloads)
        val initialManager = WasmExtensionManager(
            EchoWasmHostConfig(
                runtime = runtime,
                storageProvider = { _, _ -> storage },
                sharedStorageProvider = { _ -> InMemoryEchoStorage() },
                filesProvider = { _, _, _ -> fakeFiles },
                eventSink = { _, event -> events += event },
            ),
        )
        try {
            val ext = initialManager.loadPackage(archive, startImmediately = true).single()
            val onboarding = ext.homePage(null, null).items.filterIsInstance<FeedItem.Custom>().single()
            ext.invokeUiAction(onboarding.surfaceId!!, "pick_folder", null, emptyMap())
            pumpOfflineScanToCompletion(ext, events)
        } finally {
            initialManager.close()
        }

        // Simulate a fresh/woken worker where Page 1 was served from Echo's feed cache
        // and the user scrolls straight to Page 2 (cursor = "60").
        val coldManager = WasmExtensionManager(
            EchoWasmHostConfig(
                runtime = runtime,
                storageProvider = { _, _ -> storage },
                sharedStorageProvider = { _ -> InMemoryEchoStorage() },
                filesProvider = { _, _, _ -> fakeFiles },
            ),
        )
        try {
            val ext = coldManager.loadPackage(archive, startImmediately = false).single()
            fakeFiles.resolveCachedImageCount = 0
            fakeFiles.hasReadAccessCount = 0

            val page2 = ext.searchResults(
                query = "",
                tab = Tab("songs", "Songs"),
                cursor = "60",
            )
            val tracks = page2.items.filterIsInstance<FeedItem.Media>().mapNotNull { it.item as? Track }
            assertEquals(15, tracks.size, "Expected 15 tracks on page 2 (60..74)")
            assertEquals(null, page2.nextCursor, "Expected no next cursor after final track")
            assertTrue(tracks.all { it.cover is ImageSource.Uri }, "Expected all tracks to have resolved URI covers")
            assertTrue(tracks.all { it.album?.cover is ImageSource.Uri }, "Expected all track albums to have URI covers")
            assertTrue(tracks.all { it.artists.isNotEmpty() }, "Expected all tracks to have resolved artists")
            assertEquals(0, fakeFiles.hasReadAccessCount, "Expected DB-only pagination to skip SAF hasReadAccess checks")
            assertTrue(
                fakeFiles.resolveCachedImageCount <= 5,
                "Expected unique cover batching (<= 5 resolveCachedImage calls), got ${fakeFiles.resolveCachedImageCount}",
            )

            // Re-fetching the same page should reuse cached URIs without additional resolveCachedImage calls.
            val beforeSecondCall = fakeFiles.resolveCachedImageCount
            val page2Again = ext.searchResults(
                query = "",
                tab = Tab("songs", "Songs"),
                cursor = "60",
            )
            assertEquals(15, page2Again.items.size)
            assertEquals(
                beforeSecondCall,
                fakeFiles.resolveCachedImageCount,
                "Expected repeated page fetch to reuse cached URIs without resolveCachedImage RPCs",
            )
        } finally {
            coldManager.close()
        }
    }

    private fun buildItunesMockHttpHandler(
        requestedUrls: MutableList<String>,
        albumPng: ByteArray,
        trackPng: ByteArray,
    ): NanoWasmHttpHandler = NanoWasmHttpHandler { req ->
        requestedUrls += req.url
        when {
            req.url.contains("itunes.apple.com/search") && req.url.contains("entity=album") -> NanoWasmHttpResponse(
                statusCode = 200,
                headers = listOf(NanoWasmHttpHeader("content-type", "application/json")),
                body = """{"resultCount":1,"results":[{"artistName":"Daft Punk","collectionName":"Random Access Memories (10th Anniversary Edition)","artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/ram/100x100bb.jpg"}]}""".encodeToByteArray(),
            )
            req.url.contains("itunes.apple.com/search") && req.url.contains("entity=song") -> NanoWasmHttpResponse(
                statusCode = 200,
                headers = listOf(NanoWasmHttpHeader("content-type", "application/json")),
                body = """{"resultCount":1,"results":[{"artistName":"Daft Punk, Pharrell Williams & Nile Rodgers","collectionName":"Random Access Memories","trackName":"Get Lucky","artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/lucky/100x100bb.jpg"}]}""".encodeToByteArray(),
            )
            req.url.contains("is1-ssl.mzstatic.com/image/thumb/ram/600x600bb.jpg") -> NanoWasmHttpResponse(
                statusCode = 200,
                headers = listOf(NanoWasmHttpHeader("content-type", "image/png")),
                body = albumPng,
            )
            req.url.contains("is1-ssl.mzstatic.com/image/thumb/lucky/600x600bb.jpg") -> NanoWasmHttpResponse(
                statusCode = 200,
                headers = listOf(NanoWasmHttpHeader("content-type", "image/png")),
                body = trackPng,
            )
            else -> NanoWasmHttpResponse(statusCode = 404, headers = emptyList(), body = ByteArray(0))
        }
    }

    private suspend fun wipeCoverCache(storage: InMemoryEchoStorage, fakeFiles: CacheBackedFakeEchoFiles) {
        for (name in storage.list(EchoStorage.StorageArea.Cache, "covers")) {
            storage.delete(EchoStorage.StorageArea.Cache, "covers/$name")
        }
        fakeFiles.clearMirrors()
    }

    private suspend fun pumpOfflineScanToCompletion(
        ext: LoadedWasmEchoExtension,
        events: List<ExtensionEvent>,
    ) {
        var steps = 0
        while (steps < 25) {
            steps++
            ext.invokeUiAction(
                surfaceId = EchoUiSurfaceId.setting("music_folders"),
                actionId = "__echo_step_progress",
                payload = null,
                values = emptyMap(),
            )
            if (events.any { it is ExtensionEvent.Progress && it.finished }) return
        }
        error("Offline scan did not complete within $steps steps")
    }
}

private class CacheBackedFakeEchoFiles(
    private val storage: EchoStorage,
    private val filePayloads: Map<String, ByteArray>,
) : EchoFiles {
    private val mirrors = linkedMapOf<String, String>()
    private var chunkSent = false
    var readHeaderCount: Int = 0
    var resolveCachedImageCount: Int = 0
    var hasReadAccessCount: Int = 0

    fun clearMirrors() {
        mirrors.clear()
    }

    override suspend fun capabilities() = EchoFilesCapabilities(
        available = true,
        supportsDirectPaths = false,
        supportsFolderPicker = true,
        supportsWatching = true,
    )

    override suspend fun pickFolder(title: String?, initialPath: String?) = EchoFileRoot(
        id = "saf_music",
        label = "Music",
        uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic",
    )

    override suspend fun suggestedMusicFolders(): List<EchoFileRoot> = emptyList()
    override suspend fun addFolderPath(path: String): EchoFileRoot? = null
    override suspend fun hasReadAccess(root: EchoFileRoot): Boolean {
        hasReadAccessCount++
        return true
    }
    override suspend fun releaseRoot(root: EchoFileRoot) = Unit

    override suspend fun startScan(
        root: EchoFileRoot,
        audioExtensions: Set<String>,
        coverFileNames: Set<String>,
        lyricExtensions: Set<String>,
        ignoreNomedia: Boolean,
    ): String {
        chunkSent = false
        return "scan_recovery"
    }

    override suspend fun pollScanChunk(sessionId: String, maxEntries: Int): EchoFileScanChunk {
        if (chunkSent) {
            return EchoFileScanChunk(sessionId = sessionId, files = emptyList(), discoveredCount = filePayloads.size, done = true)
        }
        chunkSent = true
        val entries = filePayloads.entries.mapIndexed { idx, [relPath, bytes] ->
            EchoFileEntry(
                rootId = "saf_music",
                relativePath = relPath,
                name = relPath.substringAfterLast('/'),
                playUri = "content://fake/$relPath",
                sizeBytes = bytes.size.toLong(),
                lastModifiedMs = 1_700_000_000_000L + idx,
                mimeType = "audio/mpeg",
            )
        }
        return EchoFileScanChunk(
            sessionId = sessionId,
            files = entries,
            discoveredCount = entries.size,
            done = true,
        )
    }

    override suspend fun finishScan(sessionId: String) = Unit

    override suspend fun readHeaderAndTail(
        rootId: String,
        relativePath: String,
        playUri: String,
        headBytes: Int,
        tailBytes: Int,
        parseOggGranule: Boolean,
    ): EchoFileSliceResult {
        readHeaderCount++
        val bytes = filePayloads[relativePath] ?: return EchoFileSliceResult()
        val headLen = minOf(headBytes, bytes.size)
        return EchoFileSliceResult(
            head = bytes.copyOfRange(0, headLen),
            tail = ByteArray(0),
            tailOffset = 0L,
            fileSize = bytes.size.toLong(),
        )
    }

    override suspend fun readRange(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
    ): ByteArray {
        val bytes = filePayloads[relativePath] ?: return ByteArray(0)
        val start = offset.toInt().coerceIn(0, bytes.size)
        val end = (start + length).coerceIn(start, bytes.size)
        return bytes.copyOfRange(start, end)
    }

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        maxBytes: Int,
    ): String? = null

    override suspend fun extractToCache(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
        cacheSubdir: String,
        mimeTypeHint: String?,
    ): String? = extractImageSliceToCache(
        storage = storage,
        cacheSubdir = cacheSubdir,
        offset = offset,
        length = length,
        readSlice = { readRange(rootId, relativePath, playUri, offset, length) },
        writeMirrorFile = { safeSubdir, safeKey, _ ->
            mirrors["$safeSubdir/$safeKey"] = "file:///fake-cache/$safeSubdir/$safeKey"
        },
        mirrorFileUriIfPresent = { safeSubdir, safeKey -> mirrors["$safeSubdir/$safeKey"] },
    )

    override suspend fun resolveCachedImage(cacheSubdir: String, key: String): ImageSource? {
        resolveCachedImageCount++
        return resolveCachedImageWithMirror(
            storage = storage,
            cacheSubdir = cacheSubdir,
            key = key,
            mirrorFileUriIfPresent = { safeSubdir, safeKey -> mirrors["$safeSubdir/$safeKey"] },
            deleteMirrorFile = { safeSubdir, safeKey -> mirrors.remove("$safeSubdir/$safeKey") },
            writeMirrorFileAndGetUri = { safeSubdir, safeKey, _ ->
                "file:///fake-cache/$safeSubdir/$safeKey".also { mirrors["$safeSubdir/$safeKey"] = it }
            },
        )
    }

    override suspend fun resolveFolderCoverSource(rootId: String, playUri: String): ImageSource? = null
    override suspend fun setWatchedRoots(roots: List<EchoFileRoot>) = Unit
    override suspend fun pollWatchChanges(): Boolean = false
}

private fun buildSyntheticPng(tag: Int): ByteArray = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
    0x08, 0x02, 0x00, 0x00, 0x00, tag.toByte(), tag.toByte(), tag.toByte(),
)

private fun buildId3Mp3(
    title: String,
    artist: String,
    album: String,
    coverPng: ByteArray?,
): ByteArray {
    val frames = ByteArrayOutputStream()
    writeId3TextFrame(frames, "TIT2", title)
    writeId3TextFrame(frames, "TPE1", artist)
    writeId3TextFrame(frames, "TALB", album)
    if (coverPng != null) {
        writeId3ApicFrame(frames, coverPng)
    }
    val body = frames.toByteArray()
    val size = body.size
    val out = ByteArrayOutputStream(10 + size + 32)
    out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0))
    out.write((size ushr 21) and 0x7F)
    out.write((size ushr 14) and 0x7F)
    out.write((size ushr 7) and 0x7F)
    out.write(size and 0x7F)
    out.write(body)
    out.write(ByteArray(32))
    return out.toByteArray()
}

private fun writeId3TextFrame(out: ByteArrayOutputStream, id: String, value: String) {
    val textBytes = value.encodeToByteArray()
    val payloadLen = 1 + textBytes.size
    out.write(id.encodeToByteArray())
    writeInt32BE(out, payloadLen)
    out.write(byteArrayOf(0, 0, 3))
    out.write(textBytes)
}

private fun writeId3ApicFrame(out: ByteArrayOutputStream, pngBytes: ByteArray) {
    val mime = "image/png".encodeToByteArray()
    val payloadLen = 1 + mime.size + 1 + 1 + 1 + pngBytes.size
    out.write("APIC".encodeToByteArray())
    writeInt32BE(out, payloadLen)
    out.write(byteArrayOf(0, 0, 0))
    out.write(mime)
    out.write(0)
    out.write(3)
    out.write(0)
    out.write(pngBytes)
}

private fun writeInt32BE(out: ByteArrayOutputStream, value: Int) {
    out.write((value ushr 24) and 0xFF)
    out.write((value ushr 16) and 0xFF)
    out.write((value ushr 8) and 0xFF)
    out.write(value and 0xFF)
}

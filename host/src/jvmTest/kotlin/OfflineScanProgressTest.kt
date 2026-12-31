package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.models.EchoFileEntry
import dev.brahmkshatriya.echo.models.EchoFileRoot
import dev.brahmkshatriya.echo.models.EchoFileScanChunk
import dev.brahmkshatriya.echo.models.EchoFileSliceResult
import dev.brahmkshatriya.echo.models.EchoFilesCapabilities
import dev.brahmkshatriya.echo.models.EchoUiNode
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.ImageSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

private val TestManifestJson = Json { ignoreUnknownKeys = true }

internal fun loadOfflineExtensionArchiveForTest(): EchoPackageArchive? {
    val repoRoot = File(System.getProperty("user.dir")).let { dir ->
        if (File(dir, "exts").isDirectory) dir else dir.parentFile
    }
    val manifestFile = File(repoRoot, "exts/offline/build/echo/platforms/android/manifest.json")
    val wasmFile = File(repoRoot, "exts/offline/build/nanowasm/extension/extension.wasm")
    if (!manifestFile.isFile || !wasmFile.isFile) return null
    val manifestBytes = manifestFile.readBytes()
    val wasmBytes = wasmFile.readBytes()
    val manifest = TestManifestJson.decodeFromString(EchoManifest.serializer(), manifestBytes.decodeToString())
    return EchoPackageArchive(
        manifest = manifest,
        wasmBytes = wasmBytes,
        entries = mapOf(
            "manifest.json" to manifestBytes,
            "artifacts/extension.wasm" to wasmBytes,
        ),
    )
}

class OfflineScanProgressTest {

    @Test
    fun offlineWasmScanUpdatesStatusBannerAndEmitsInvalidationBeforeFinished() = runBlocking {
        val archive = loadOfflineExtensionArchiveForTest() ?: return@runBlocking
        val runtime = JvmEchoRuntimeResources.loadEmbeddedNanoWasmRuntime()
        val events = mutableListOf<ExtensionEvent>()
        val observedChunkLimits = mutableListOf<Int>()

        val fakeFiles = createFakeFiles(observedChunkLimits)
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                runtime = runtime,
                storageProvider = { _, _ -> InMemoryEchoStorage() },
                sharedStorageProvider = { _ -> InMemoryEchoStorage() },
                filesProvider = { _, _, _ -> fakeFiles },
                eventSink = { _, event -> events += event },
            ),
        )
        try {
            val ext = manager.loadPackage(archive, startImmediately = true).single()
            val homeBefore = ext.homePage(null, null)
            val customBefore = homeBefore.items.filterIsInstance<FeedItem.Custom>().single()
            val surfaceId = assertNotNull(customBefore.surfaceId)

            val pickResp = ext.invokeUiAction(
                surfaceId = surfaceId,
                actionId = "pick_folder",
                payload = null,
                values = emptyMap(),
            )
            assertTrue(pickResp.refreshFeed, "Picking a folder should request a feed refresh")

            val homeDuring = ext.homePage(null, null)
            val customDuring = homeDuring.items.filterIsInstance<FeedItem.Custom>().single()
            assertEquals(EchoUiSurfaceId.block("status_banner"), customDuring.surfaceId)
            assertTrue(
                collectUiText(customDuring.root).contains("Discovering files in Music"),
                "Expected initial banner to show discovering status, got: ${collectUiText(customDuring.root)}",
            )

            val bannerTexts = mutableListOf<String>()
            var lastSurfaceRoot: EchoUiNode? = customDuring.root
            var steps = 0
            while (steps < 25) {
                steps++
                ext.invokeUiAction(
                    surfaceId = EchoUiSurfaceId.setting("music_folders"),
                    actionId = "__echo_step_progress",
                    payload = null,
                    values = emptyMap(),
                )
                lastSurfaceRoot = ext.loadUiSurface(EchoUiSurfaceId.block("status_banner"))?.root
                if (lastSurfaceRoot != null) {
                    bannerTexts += collectUiText(lastSurfaceRoot)
                }
                val finished = events.filterIsInstance<ExtensionEvent.Progress>().any { it.finished }
                if (finished) break
            }

            assertTrue(
                observedChunkLimits.isNotEmpty() && observedChunkLimits.all { it <= 64 },
                "Expected chunk discovery limit <= 64, observed: $observedChunkLimits",
            )
            assertTrue(
                bannerTexts.any { it.contains("Scanning Music") && it.contains("/ 20 files") },
                "Expected live banner to report scanning progress, observed: $bannerTexts",
            )
            assertNull(
                lastSurfaceRoot,
                "Expected status_banner surface to return null once tracks are indexed",
            )

            val finishedIndex = events.indexOfLast { it is ExtensionEvent.Progress && it.finished }
            val feedInvalidatedIndex = events.indexOfLast { it is ExtensionEvent.FeedInvalidated }
            val uiInvalidatedIndex = events.indexOfLast { it is ExtensionEvent.UiInvalidated }
            assertTrue(finishedIndex >= 0, "Expected terminal Progress(finished=true) event")
            assertTrue(feedInvalidatedIndex >= 0, "Expected FeedInvalidated event after scan")
            assertTrue(uiInvalidatedIndex >= 0, "Expected UiInvalidated event after scan")
            assertTrue(
                feedInvalidatedIndex < finishedIndex,
                "Expected FeedInvalidated ($feedInvalidatedIndex) before Progress(finished=true) ($finishedIndex)",
            )
            assertTrue(
                uiInvalidatedIndex < finishedIndex,
                "Expected UiInvalidated ($uiInvalidatedIndex) before Progress(finished=true) ($finishedIndex)",
            )

            val homeAfter = ext.homePage(null, null)
            assertTrue(
                homeAfter.items.none { it is FeedItem.Custom && it.surfaceId == EchoUiSurfaceId.block("status_banner") },
                "Expected status banner to disappear from Home feed after indexing",
            )
            assertTrue(
                homeAfter.items.any { it !is FeedItem.Custom },
                "Expected Home feed to contain indexed music shelves, got: ${homeAfter.items.map { it.id }}",
            )
        } finally {
            manager.close()
        }
    }

    private fun createFakeFiles(observedChunkLimits: MutableList<Int>): EchoFiles = object : EchoFiles {
        private var chunkIndex = 0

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
        override suspend fun hasReadAccess(root: EchoFileRoot): Boolean = true
        override suspend fun releaseRoot(root: EchoFileRoot) = Unit

        override suspend fun startScan(
            root: EchoFileRoot,
            audioExtensions: Set<String>,
            coverFileNames: Set<String>,
            lyricExtensions: Set<String>,
            ignoreNomedia: Boolean,
        ): String {
            chunkIndex = 0
            return "scan_1"
        }

        override suspend fun pollScanChunk(sessionId: String, maxEntries: Int): EchoFileScanChunk {
            observedChunkLimits += maxEntries
            chunkIndex++
            val start = (chunkIndex - 1) * 10
            val batch = (start until start + 10).map { i ->
                EchoFileEntry(
                    rootId = "saf_music",
                    relativePath = "Echo/song_$i.mp3",
                    name = "song_$i.mp3",
                    playUri = "content://fake/song_$i.mp3",
                    sizeBytes = 1024L,
                    lastModifiedMs = 1_700_000_000_000L + i,
                    mimeType = "audio/mpeg",
                )
            }
            return EchoFileScanChunk(
                sessionId = sessionId,
                files = batch,
                discoveredCount = chunkIndex * 10,
                done = chunkIndex >= 2,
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
        ) = EchoFileSliceResult(fileSize = 1024L, head = ByteArray(64))

        override suspend fun readRange(
            rootId: String,
            relativePath: String,
            playUri: String,
            offset: Long,
            length: Int,
        ) = ByteArray(0)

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
        ): String? = null

        override suspend fun resolveCachedImage(cacheSubdir: String, key: String): ImageSource? = null
        override suspend fun resolveFolderCoverSource(rootId: String, playUri: String): ImageSource? = null
        override suspend fun setWatchedRoots(roots: List<EchoFileRoot>) = Unit
        override suspend fun pollWatchChanges(): Boolean = false
    }

    private fun collectUiText(node: EchoUiNode?): String = when (node) {
        null -> ""
        is EchoUiNode.Card -> listOfNotNull(node.title, node.subtitle).plus(node.children.map(::collectUiText))
            .joinToString(" | ")
        is EchoUiNode.Column -> node.children.joinToString(" | ", transform = ::collectUiText)
        is EchoUiNode.Row -> node.children.joinToString(" | ", transform = ::collectUiText)
        is EchoUiNode.ProgressBar -> node.label.orEmpty()
        is EchoUiNode.Text -> node.text
        else -> ""
    }
}

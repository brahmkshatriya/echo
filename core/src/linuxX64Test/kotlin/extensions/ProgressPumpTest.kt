package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.storage.FeedCacheKey
import dev.brahmkshatriya.echo.app.storage.FeedCacheScope
import dev.brahmkshatriya.echo.dsl.EchoExtensionRuntime
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.host.InMemoryEchoStorage
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.EmittedExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.kmpstorage.createPlatformKmpStorage
import io.ktor.client.HttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

private const val TEST_EXT_ID = "ext-progress-test"
private const val TEST_SURFACE_ID = "setting:music_folders"

private class RecordingProgressHandle(
    delegate: EchoExtensionRuntime,
    private val onStepAction: suspend (surfaceId: String, actionId: String) -> EchoUiActionResponse,
) : EchoExtensionHandle, EchoExtensionRuntime by delegate {
    override val needsMaterializedLocalCovers: Boolean = false

    override suspend fun invokeUiAction(
        surfaceId: String,
        actionId: String,
        payload: String?,
        values: Map<String, String>,
    ): EchoUiActionResponse = onStepAction(surfaceId, actionId)

    override suspend fun shutdown() = Unit
}

private fun createStubRuntime(): EchoExtensionRuntime {
    val info = ExtensionInfo(
        id = TEST_EXT_ID,
        packageId = "dev.brahmkshatriya.echo.test.progress",
        name = "Progress Test",
        version = "0.1.0",
        echoVersion = "1.0.0",
        platform = PlatformKind.Linux,
        runtime = RuntimeTier.Wasm,
    )
    val services = EchoHostServices(
        info = info,
        http = HttpClient(),
        storage = InMemoryEchoStorage(),
        messages = object : EchoMessages {
            override suspend fun show(text: String) = Unit
            override suspend fun show(text: String, actionLabel: String, onAction: suspend () -> Unit) = Unit
        },
        webView = object : EchoWebView {
            override suspend fun run(task: WebViewTask): WebViewResult = error("Unused in test")
        },
        extensions = object : EchoExtensions {
            override suspend fun list(): List<RemoteExtensionInfo> = emptyList()
            override suspend fun listWith(capability: Capability): List<RemoteExtensionInfo> = emptyList()
            override suspend fun get(id: String): RemoteExtension? = null
        },
        log = object : EchoLogger {
            override suspend fun debug(message: String) = Unit
            override suspend fun info(message: String) = Unit
            override suspend fun warn(message: String) = Unit
            override suspend fun error(message: String, cause: String?) = Unit
        },
    )
    return extension {}.instantiate(services)
}

private fun createTestComponent(): ExtensionComponent {
    val singleThread = Dispatchers.Default.limitedParallelism(1)
    return ExtensionComponent(
        storage = createPlatformKmpStorage("dev.brahmkshatriya.echo.test.progress"),
        dispatcher = singleThread,
        uiDispatcher = singleThread,
        platformWasmLoaderFactory = null,
        watchDirectories = false,
        autoCheckUpdates = false,
    )
}

private fun registerFakeExtension(component: ExtensionComponent, handle: EchoExtensionHandle) {
    val entry = EchoExtensionEntry(id = TEST_EXT_ID, name = "Progress Test")
    val manifest = EchoManifest(
        packageId = "dev.brahmkshatriya.echo.test.progress",
        version = "0.1.0",
        versionCode = 1,
        extensions = listOf(entry),
    )
    component.extensionMap[TEST_EXT_ID] = ManagedExtension(
        id = TEST_EXT_ID,
        packageId = manifest.packageId,
        name = entry.name,
        description = "",
        version = manifest.version,
        versionCode = manifest.versionCode,
        runtime = EchoRuntimeKind.Wasm,
        source = ExtensionInstallSource.BuiltIn,
        format = EchoPackageFormat.Wasm,
        sourceLocation = null,
        iconBytes = null,
        iconPath = null,
        manifest = manifest,
        entry = entry,
        capabilities = setOf(Capability.HomeFeed),
        settingsSchema = listOf(SettingSchemaItem.Custom(key = "music_folders", title = "Music folders")),
        authMethods = emptyList(),
        customActions = emptyList(),
        state = ExtensionLoadState.Loaded,
        enabled = true,
        canDisable = false,
        canUninstall = false,
        accounts = emptyList(),
        activeAccountId = null,
        handle = handle,
    )
    component.refreshExtensionSnapshotLocked()
}

private suspend fun awaitCondition(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
    withTimeout(timeoutMs.milliseconds) {
        while (!predicate()) {
            delay(20.milliseconds)
        }
    }
}

private suspend fun emitIntermediateScanProgress(component: ExtensionComponent) {
    component.emitEventToFlows(
        TEST_EXT_ID,
        ExtensionEvent.Progress(
            operationId = "offline-scan",
            label = "Scanning Music • 10 / 20 files",
            completed = 10L,
            total = 20L,
            finished = false,
        ),
    )
}

private suspend fun emitFinalScanEvents(component: ExtensionComponent) {
    // Emitting finished=true synchronously inside the step must NOT cancel this coroutine.
    component.emitEventToFlows(
        TEST_EXT_ID,
        ExtensionEvent.Progress(
            operationId = "offline-scan",
            label = "Indexed 20 tracks",
            completed = 20L,
            total = 20L,
            finished = true,
        ),
    )
    delay(40.milliseconds)
    component.emitEventToFlows(
        TEST_EXT_ID,
        ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All),
    )
    component.emitEventToFlows(
        TEST_EXT_ID,
        ExtensionEvent.UiInvalidated(EchoUiSurfaceId.block("status_banner")),
    )
}

class ProgressPumpTest {

    @Test
    fun progressPumpDoesNotSelfCancelWhenFinalStepEmitsFinishedProgress() = runBlocking {
        val component = createTestComponent()
        val observedEvents = mutableListOf<EmittedExtensionEvent>()
        val observedFeedSignals = mutableListOf<ExtensionComponent.AccountFeedSignal>()
        val eventCollector = launch { component.events.collect { observedEvents += it } }
        val signalCollector = launch { component.feedSignals.collect { observedFeedSignals += it } }

        var stepCount = 0
        var cancelledDuringStep = false
        var finishedStepReturned = false
        val observedSurfaces = mutableListOf<String>()

        val handle = RecordingProgressHandle(createStubRuntime()) { surfaceId, actionId ->
            assertEquals("__echo_step_progress", actionId)
            observedSurfaces += surfaceId
            stepCount++
            try {
                if (stepCount == 1) {
                    emitIntermediateScanProgress(component)
                } else {
                    emitFinalScanEvents(component)
                    finishedStepReturned = true
                }
            } catch (ce: CancellationException) {
                cancelledDuringStep = true
                throw ce
            }
            EchoUiActionResponse(refresh = false)
        }

        try {
            registerFakeExtension(component, handle)
            component.emitEventToFlows(
                TEST_EXT_ID,
                ExtensionEvent.Progress(
                    operationId = "offline-scan",
                    label = "Discovering files in Music…",
                    completed = 0L,
                    total = null,
                    finished = false,
                ),
            )

            awaitCondition { finishedStepReturned && observedFeedSignals.isNotEmpty() }
            delay(250.milliseconds)

            assertFalse(cancelledDuringStep, "Progress pump must not self-cancel on finished=true")
            assertEquals(2, stepCount, "Pump should stop immediately after finished=true")
            assertTrue(observedSurfaces.all { it == TEST_SURFACE_ID })
            assertTrue(
                observedEvents.any { it.event is ExtensionEvent.UiInvalidated },
                "Post-completion UiInvalidated event should be delivered",
            )
            assertTrue(
                observedFeedSignals.any { it is ExtensionComponent.AccountFeedSignal.Invalidated },
                "Post-completion FeedInvalidated signal should be delivered",
            )
            assertTrue(
                component.localArtworkRevision > 0L,
                "Scope.All FeedInvalidated should increment localArtworkRevision so failed local covers retry",
            )
            assertTrue(
                component.activeExtensionProgress.isEmpty(),
                "Active progress map should be empty after completion",
            )
        } finally {
            eventCollector.cancel()
            signalCollector.cancel()
            component.close()
        }
    }

    @Test
    fun progressPumpRestartsCleanlyForSubsequentScan() = runBlocking {
        val component = createTestComponent()
        val observedFeedSignals = mutableListOf<ExtensionComponent.AccountFeedSignal>()
        val signalCollector = launch { component.feedSignals.collect { observedFeedSignals += it } }

        var completedScans = 0
        val handle = RecordingProgressHandle(createStubRuntime()) { _, _ ->
            completedScans++
            val scanId = "offline-scan-$completedScans"
            component.emitEventToFlows(
                TEST_EXT_ID,
                ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All),
            )
            component.emitEventToFlows(
                TEST_EXT_ID,
                ExtensionEvent.Progress(
                    operationId = scanId,
                    label = "Done $completedScans",
                    completed = 1L,
                    total = 1L,
                    finished = true,
                ),
            )
            EchoUiActionResponse(refresh = false)
        }

        try {
            registerFakeExtension(component, handle)
            for (scan in 1..2) {
                component.emitEventToFlows(
                    TEST_EXT_ID,
                    ExtensionEvent.Progress(
                        operationId = "offline-scan-$scan",
                        label = "Scan $scan",
                        completed = 0L,
                        total = 1L,
                        finished = false,
                    ),
                )
                awaitCondition { completedScans == scan && component.activeExtensionProgress.isEmpty() }
            }

            assertEquals(2, completedScans)
            assertEquals(2, observedFeedSignals.size)
        } finally {
            signalCollector.cancel()
            component.close()
        }
    }

    @Test
    fun mediaItemInvalidationClearsMatchingCachesAndLibraryPages(): Unit = runBlocking {
        val component = createTestComponent()
        try {
            val cache = component.database.feedCache
            val libraryKey = FeedCacheKey.of(TEST_EXT_ID, null, FeedCacheScope.Library, "library")
            val matchingHomeKey = FeedCacheKey.of(TEST_EXT_ID, null, FeedCacheScope.Home, "home")
            val unrelatedSearchKey = FeedCacheKey.of(TEST_EXT_ID, null, FeedCacheScope.Search, "other")
            val playlistKey = FeedCacheKey.of(TEST_EXT_ID, null, FeedCacheScope.MediaTracks, "Playlist:offline-liked")
            val playlistsTab = Tab("playlists", "Playlists")
            val likedPlaylist = Playlist(id = "offline-liked", title = "Liked Songs", trackCount = 1)
            val otherPlaylist = Playlist(id = "other-pl", title = "Other", trackCount = 2)

            cache.saveTabs(libraryKey, listOf(playlistsTab), selectedTabId = "playlists")
            cache.savePage(
                key = libraryKey,
                tabId = "playlists",
                items = listOf(FeedItem.Media(likedPlaylist)),
                tabs = listOf(playlistsTab),
                buttons = null,
                nextCursor = null,
            )
            cache.savePage(
                key = matchingHomeKey,
                tabId = null,
                items = listOf(FeedItem.Section(id = "home:jump", title = "Jump Back In", items = listOf(likedPlaylist))),
                tabs = null,
                buttons = null,
                nextCursor = null,
            )
            cache.savePage(
                key = unrelatedSearchKey,
                tabId = null,
                items = listOf(FeedItem.Media(otherPlaylist)),
                tabs = null,
                buttons = null,
                nextCursor = null,
            )
            cache.savePage(
                key = playlistKey,
                tabId = null,
                items = emptyList(),
                tabs = null,
                buttons = null,
                nextCursor = null,
            )
            cache.saveMediaDetails(TEST_EXT_ID, null, likedPlaylist)
            cache.saveMediaDetails(TEST_EXT_ID, null, otherPlaylist)

            cache.invalidate(
                extensionId = TEST_EXT_ID,
                accountId = null,
                scope = ExtensionEvent.FeedInvalidated.Scope.MediaItem,
                feedId = "offline-liked",
            )

            assertNull(cache.readPage(libraryKey, "playlists"), "Scope.MediaItem should evict cached Library pages")
            assertEquals("playlists", cache.readSelectedTabId(libraryKey), "Selected Library tab should be preserved")
            assertNull(cache.readPage(matchingHomeKey, null), "Scope.MediaItem should evict cached feeds showing the item")
            assertNotNull(cache.readPage(unrelatedSearchKey, null), "Scope.MediaItem should leave unrelated cached feeds intact")
            assertNull(cache.readPage(playlistKey, null), "Scope.MediaItem should evict target item tracks page")
            assertNull(
                cache.readMediaDetails(TEST_EXT_ID, null, "Playlist", "offline-liked"),
                "Scope.MediaItem should evict target item details",
            )
            assertNotNull(
                cache.readMediaDetails(TEST_EXT_ID, null, "Playlist", "other-pl"),
                "Scope.MediaItem should leave unrelated media details intact",
            )
        } finally {
            component.close()
        }
    }

    @Test
    fun passiveProgressWithoutStepHandlerStopsPumpingAfterBoundedRetries() = runBlocking {
        val component = createTestComponent()
        var stepCount = 0
        val handle = RecordingProgressHandle(createStubRuntime()) { _, _ ->
            stepCount++
            EchoUiActionResponse(refresh = false)
        }

        try {
            registerFakeExtension(component, handle)
            component.emitEventToFlows(
                TEST_EXT_ID,
                ExtensionEvent.Progress(
                    operationId = "passive-sync",
                    label = "Syncing...",
                    completed = 0L,
                    total = 10L,
                    finished = false,
                ),
            )

            awaitCondition { stepCount == 8 }
            delay(300.milliseconds)

            assertEquals(8, stepCount, "Pump must stop after bounded no-op ticks instead of spinning forever")
            assertTrue(
                component.activeExtensionProgress[TEST_EXT_ID]?.any { it.operationId == "passive-sync" } == true,
                "Passive progress state should stay visible until finished or stale timeout",
            )
        } finally {
            component.close()
        }
    }
}

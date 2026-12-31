package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.app.extensions.AvailableExtension
import dev.brahmkshatriya.echo.app.extensions.ExtensionInstallSource
import dev.brahmkshatriya.echo.app.extensions.RemoteExtensionLoadState
import dev.brahmkshatriya.echo.app.extensions.RemoteExtensionsSnapshot
import dev.brahmkshatriya.echo.app.extensions.RemoteManagedExtensionState
import dev.brahmkshatriya.echo.app.extensions.SavedExtensionStore
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Capability
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readLine
import io.ktor.utils.io.writeStringUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

private fun sampleRemoteExtension(
    id: String = "soundcloud",
    iconBase64: String? = null,
    state: RemoteExtensionLoadState = RemoteExtensionLoadState.Loaded,
): RemoteManagedExtensionState = RemoteManagedExtensionState(
    id = id,
    packageId = "dev.brahmkshatriya.echo.ext.$id",
    name = id,
    description = "Test extension",
    version = "1.0.0",
    versionCode = 1,
    runtime = EchoRuntimeKind.Wasm,
    source = ExtensionInstallSource.File,
    iconBase64 = iconBase64,
    manifest = EchoManifest(
        packageId = "dev.brahmkshatriya.echo.ext.$id",
        version = "1.0.0",
        versionCode = 1,
    ),
    entry = EchoExtensionEntry(id = id, name = id),
    capabilities = setOf(Capability.HomeFeed),
    settingsSchema = emptyList(),
    authMethods = emptyList(),
    customActions = emptyList(),
    state = state,
    enabled = true,
    canDisable = true,
    canUninstall = true,
    accounts = emptyList(),
)

private fun sampleStore(url: String = "https://example.com/store.json"): SavedExtensionStore =
    SavedExtensionStore(url = url, name = "Example Store")

private fun sampleAvailableExtension(id: String = "catalog-ext"): AvailableExtension =
    AvailableExtension(
        id = id,
        packageId = "dev.brahmkshatriya.echo.ext.$id",
        name = id,
        description = "Catalog entry",
        version = "1.0.0",
        versionCode = 1,
        runtime = EchoRuntimeKind.Wasm,
        capabilities = setOf(Capability.HomeFeed),
        repositoryName = "Example",
        sourceUrl = "https://example.com/$id.ewasm",
    )

class EchoCoreEventDeliveryTest {
    @Test
    fun mergeConflatedExtensionsSnapshotPreservesIconsAndCatalogAcrossDeltas() {
        val store = sampleStore()
        val available = sampleAvailableExtension()
        val previous = RemoteExtensionsSnapshot(
            extensions = listOf(
                sampleRemoteExtension(
                    id = "soundcloud",
                    iconBase64 = "AQID",
                    state = RemoteExtensionLoadState.Loading,
                ),
            ),
            selectedContentExtensionId = null,
            isDiscovering = true,
            savedStores = listOf(store),
            availableExtensions = listOf(available),
            iconsOmitted = false,
            catalogOmitted = false,
        )
        val incomingDelta = RemoteExtensionsSnapshot(
            extensions = listOf(
                sampleRemoteExtension(
                    id = "soundcloud",
                    iconBase64 = null,
                    state = RemoteExtensionLoadState.Loaded,
                ),
            ),
            selectedContentExtensionId = "soundcloud",
            isDiscovering = false,
            savedStores = emptyList(),
            availableExtensions = emptyList(),
            iconsOmitted = true,
            catalogOmitted = true,
        )

        val merged = mergeConflatedExtensionsSnapshot(previous, incomingDelta)

        assertFalse(merged.isDiscovering)
        assertEquals("soundcloud", merged.selectedContentExtensionId)
        assertEquals(RemoteExtensionLoadState.Loaded, merged.extensions.single().state)
        assertFalse(merged.iconsOmitted)
        assertEquals("AQID", merged.extensions.single().iconBase64)
        assertFalse(merged.catalogOmitted)
        assertEquals(listOf(store), merged.savedStores)
        assertEquals(listOf(available), merged.availableExtensions)
    }

    @Test
    fun mergeConflatedExtensionsSnapshotCombinesSplitIconAndCatalogUpdates() {
        val newStore = sampleStore("https://example.com/new-store.json")
        val previousWithIconsOnly = RemoteExtensionsSnapshot(
            extensions = listOf(sampleRemoteExtension(id = "offline", iconBase64 = "BAUG")),
            iconsOmitted = false,
            catalogOmitted = true,
        )
        val incomingWithCatalogOnly = RemoteExtensionsSnapshot(
            extensions = listOf(sampleRemoteExtension(id = "offline", iconBase64 = null)),
            savedStores = listOf(newStore),
            iconsOmitted = true,
            catalogOmitted = false,
        )

        val merged = mergeConflatedExtensionsSnapshot(previousWithIconsOnly, incomingWithCatalogOnly)

        assertFalse(merged.iconsOmitted)
        assertEquals("BAUG", merged.extensions.single().iconBase64)
        assertFalse(merged.catalogOmitted)
        assertEquals(listOf(newStore), merged.savedStores)
    }

    @Test
    fun mergeConflatedExtensionsSnapshotReplacesWithIncomingWhenFullAndPreservesDualOmission() {
        val fullPrevious = RemoteExtensionsSnapshot(
            extensions = listOf(sampleRemoteExtension(id = "offline", iconBase64 = "OLD")),
            savedStores = listOf(sampleStore("https://example.com/old.json")),
            iconsOmitted = false,
            catalogOmitted = false,
        )
        val fullIncoming = RemoteExtensionsSnapshot(
            extensions = listOf(sampleRemoteExtension(id = "offline", iconBase64 = "NEW")),
            savedStores = listOf(sampleStore("https://example.com/new.json")),
            iconsOmitted = false,
            catalogOmitted = false,
        )
        val replaced = mergeConflatedExtensionsSnapshot(fullPrevious, fullIncoming)
        assertEquals("NEW", replaced.extensions.single().iconBase64)
        assertEquals("https://example.com/new.json", replaced.savedStores.single().url)

        val deltaA = RemoteExtensionsSnapshot(iconsOmitted = true, catalogOmitted = true)
        val deltaB = RemoteExtensionsSnapshot(
            selectedContentExtensionId = "offline",
            iconsOmitted = true,
            catalogOmitted = true,
        )
        val dualOmitted = mergeConflatedExtensionsSnapshot(deltaA, deltaB)
        assertTrue(dualOmitted.iconsOmitted)
        assertTrue(dualOmitted.catalogOmitted)
        assertEquals("offline", dualOmitted.selectedContentExtensionId)
    }

    @Test
    fun clientBuffersEarlyEventsUntilFirstSubscriberAndMergesExtensionSnapshots() = runBlocking {
        val token = "test-core-token"
        val selector = SelectorManager(Dispatchers.Default)
        val server = aSocket(selector).tcp().bind(InetSocketAddress("127.0.0.1", 0))
        val port = (server.localAddress as InetSocketAddress).port
        val sentAllEvents = CompletableDeferred<Unit>()
        val store = sampleStore()

        val serverJob = launch(Dispatchers.Default) {
            server.accept().use { peer ->
                val input = peer.openReadChannel()
                val output = peer.openWriteChannel(autoFlush = true)
                val authLine = input.readLine()
                val authMsg = CoreProtocolJson.decodeFromString(CoreWireMessage.serializer(), authLine ?: "")
                assertIs<CoreWireMessage.Auth>(authMsg)
                assertEquals(token, authMsg.token)

                output.writeStringUtf8(
                    CoreProtocolJson.encodeToString(CoreWireMessage.serializer(), CoreWireMessage.AuthOk(pid = 1)) + "\n",
                )

                val fullDiscoverySnap = CoreEvent.ExtensionsSnapshot(
                    RemoteExtensionsSnapshot(
                        extensions = listOf(
                            sampleRemoteExtension(
                                id = "soundcloud",
                                iconBase64 = "AQID",
                                state = RemoteExtensionLoadState.Loading,
                            ),
                        ),
                        selectedContentExtensionId = null,
                        isDiscovering = true,
                        savedStores = listOf(store),
                        iconsOmitted = false,
                        catalogOmitted = false,
                    ),
                )
                val finalDeltaSnap = CoreEvent.ExtensionsSnapshot(
                    RemoteExtensionsSnapshot(
                        extensions = listOf(
                            sampleRemoteExtension(
                                id = "soundcloud",
                                iconBase64 = null,
                                state = RemoteExtensionLoadState.Loaded,
                            ),
                        ),
                        selectedContentExtensionId = "soundcloud",
                        isDiscovering = false,
                        savedStores = emptyList(),
                        iconsOmitted = true,
                        catalogOmitted = true,
                    ),
                )
                val settingsEvent = CoreEvent.AppSettingsUpdated(
                    AppSettingsSnapshot(systemTrayEnabled = false),
                )

                for (event in listOf(fullDiscoverySnap, finalDeltaSnap, settingsEvent)) {
                    val wire = CoreProtocolJson.encodeToString(
                        CoreWireMessage.serializer(),
                        CoreWireMessage.Event(event),
                    )
                    output.writeStringUtf8("$wire\n")
                }
                sentAllEvents.complete(Unit)
                delay(5.seconds)
            }
        }

        var client: EchoCoreClient? = null
        try {
            client = assertNotNull(
                EchoCoreClient.connectAndAuth(CoreLockInfo(port = port, token = token, pid = 1)),
            )
            withTimeout(2.seconds) { sentAllEvents.await() }
            // Give the client socket reader time to ingest all events while subscriptionCount == 0.
            delay(150.milliseconds)

            val received = mutableListOf<CoreEvent>()
            val collectorDone = CompletableDeferred<Unit>()
            val collectJob = launch(Dispatchers.Default) {
                client.events.collect { event ->
                    received += event
                    if (received.any { it is CoreEvent.ExtensionsSnapshot } &&
                        received.any { it is CoreEvent.AppSettingsUpdated }
                    ) {
                        collectorDone.complete(Unit)
                    }
                }
            }
            try {
                withTimeout(3.seconds) { collectorDone.await() }
            } finally {
                collectJob.cancel()
            }

            val settings = received.filterIsInstance<CoreEvent.AppSettingsUpdated>().single()
            assertFalse(settings.snapshot.systemTrayEnabled)

            val extSnap = received.filterIsInstance<CoreEvent.ExtensionsSnapshot>().last().snapshot
            assertFalse(extSnap.isDiscovering)
            assertEquals("soundcloud", extSnap.selectedContentExtensionId)
            assertEquals(RemoteExtensionLoadState.Loaded, extSnap.extensions.single().state)
            assertFalse(extSnap.iconsOmitted)
            assertEquals("AQID", extSnap.extensions.single().iconBase64)
            assertFalse(extSnap.catalogOmitted)
            assertEquals(listOf(store), extSnap.savedStores)
        } finally {
            client?.close()
            serverJob.cancel()
            server.close()
            selector.close()
        }
    }

    @Test
    fun clientClosesCleanlyWhileWaitingForFirstSubscriber() = runBlocking {
        val token = "test-close-token"
        val selector = SelectorManager(Dispatchers.Default)
        val server = aSocket(selector).tcp().bind(InetSocketAddress("127.0.0.1", 0))
        val port = (server.localAddress as InetSocketAddress).port
        val sentEvent = CompletableDeferred<Unit>()

        val serverJob = launch(Dispatchers.Default) {
            server.accept().use { peer ->
                val input = peer.openReadChannel()
                val output = peer.openWriteChannel(autoFlush = true)
                input.readLine()
                output.writeStringUtf8(
                    CoreProtocolJson.encodeToString(CoreWireMessage.serializer(), CoreWireMessage.AuthOk(pid = 1)) + "\n",
                )
                val wire = CoreProtocolJson.encodeToString(
                    CoreWireMessage.serializer(),
                    CoreWireMessage.Event(
                        CoreEvent.ExtensionsSnapshot(
                            RemoteExtensionsSnapshot(selectedContentExtensionId = "offline"),
                        ),
                    ),
                )
                output.writeStringUtf8("$wire\n")
                sentEvent.complete(Unit)
                delay(5.seconds)
            }
        }

        val client = assertNotNull(
            EchoCoreClient.connectAndAuth(CoreLockInfo(port = port, token = token, pid = 1)),
        )
        try {
            withTimeout(2.seconds) { sentEvent.await() }
            delay(100.milliseconds)
            client.close()
        } finally {
            serverJob.cancel()
            server.close()
            selector.close()
        }
    }
}

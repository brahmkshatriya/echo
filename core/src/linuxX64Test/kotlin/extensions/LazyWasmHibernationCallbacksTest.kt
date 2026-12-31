package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.host.EchoWasmExtensionLoader
import dev.brahmkshatriya.echo.host.EchoWasmHostConfig
import dev.brahmkshatriya.echo.host.EchoPackageArchive
import dev.brahmkshatriya.echo.host.WasmExtensionManager
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.WireEnvelope
import dev.brahmkshatriya.echo.protocol.WireHandshakeResponse
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionTransport
import dev.brahmkshatriya.nanowasm.generated.EchoWasmBridgeNanoWasmProxy
import dev.brahmkshatriya.nanowasm.loadNanoWasmExtensionWithTransport
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.ZERO

private const val HIB_HANDSHAKE_METHOD_ID: Int = -858069766
private const val HIB_INVOKE_METHOD_ID: Int = 592826281
private const val HIB_ON_LOAD_METHOD_ID: Int = Int.MIN_VALUE
private const val HIB_ON_UNLOAD_METHOD_ID: Int = Int.MIN_VALUE + 1

class LazyWasmHibernationCallbacksTest {

    @Test
    fun settingOnChangeWakesHibernatedExtensionAndOnSelectedReplaysAfterWake() = runBlocking<Unit> {
        var wakeCount = 0
        var selectedCount = 0
        val receivedSettings = mutableListOf<Pair<String, String?>>()

        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    val transport = object : NanoWasmExtensionTransport {
                        override suspend fun invoke(methodId: Int, arguments: ByteArray): ByteArray = when (methodId) {
                            HIB_ON_LOAD_METHOD_ID, HIB_ON_UNLOAD_METHOD_ID -> ByteArray(0)
                            HIB_HANDSHAKE_METHOD_ID -> encodeWire(
                                WireHandshakeResponse(
                                    protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                                    registeredIds = setOf(extensionId),
                                    activeExtensionId = extensionId,
                                    capabilities = setOf(Capability.TrackLoad),
                                    hasSettingChangeListeners = true,
                                ),
                            )
                            HIB_INVOKE_METHOD_ID -> when (val req = decodeWire<EchoWireRequest>(arguments)) {
                                is EchoWireRequest.OnSelected -> {
                                    selectedCount++
                                    encodeWire(WireEnvelope(ok = true, data = ByteArray(0)))
                                }
                                is EchoWireRequest.SettingChanged -> {
                                    receivedSettings += req.key to req.encodedValue
                                    encodeWire(WireEnvelope(ok = true, data = ByteArray(0)))
                                }
                                is EchoWireRequest.TrackLoad -> {
                                    encodeWire(WireEnvelope(ok = true, data = encodeWire(req.track)))
                                }
                                else -> encodeWire(WireEnvelope(ok = true, data = ByteArray(0)))
                            }
                            else -> error("Unexpected methodId $methodId")
                        }
                    }
                    loadNanoWasmExtensionWithTransport(
                        transport = transport,
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                },
            ),
        )
        val archive = EchoPackageArchive(
            manifest = EchoManifest(
                packageId = "dev.test.hib",
                version = "1.0.0",
                versionCode = 1,
                runtime = EchoRuntimeKind.Wasm,
                protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                extensions = listOf(EchoExtensionEntry(id = "hib_ext", name = "Hib Ext")),
            ),
            wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00),
            entries = emptyMap(),
        )
        val meta = CachedWasmHandshakeMetadata(
            packageFingerprint = "fp",
            info = ExtensionInfo(
                id = "hib_ext",
                packageId = "dev.test.hib",
                name = "Hib Ext",
                version = "1.0.0",
                echoVersion = "0.1.0",
                platform = PlatformKind.Linux,
                runtime = RuntimeTier.Wasm,
            ),
            capabilities = setOf(Capability.TrackLoad),
            settingsSchema = emptyList(),
            authMethods = emptyList(),
            customActions = emptyList(),
            hasSettingChangeListeners = true,
        )
        val lazy = LazyWasmEchoExtensionHandle(
            initialMetadata = meta,
            initialDelegate = null,
            wakeLoader = {
                wakeCount++
                WasmEchoExtensionHandle(manager.loadPackage(archive, startImmediately = false).single())
            },
            onHibernated = { manager.unload("hib_ext") },
        )
        try {
            // 1. Initial selected() wakes once and invokes onSelected once (no double call).
            lazy.selected()
            assertEquals(1, wakeCount)
            assertEquals(1, selectedCount)

            // 2. Hibernate the worker.
            assertTrue(lazy.hibernateIfIdle(ZERO))
            assertFalse(lazy.isAwake)

            // 3. Updating a setting when hasSettingChangeListeners == true wakes the extension,
            // replays onSelected because it is still selected, and delivers the setting change!
            lazy.updateSetting("region", "JP")
            assertTrue(lazy.isAwake)
            assertEquals(2, wakeCount)
            assertEquals(2, selectedCount)
            assertEquals<List<Pair<String, String?>>>(listOf("region" to "JP"), receivedSettings)

            // 4. Deselecting and hibernating means a subsequent loadTrack wakes WITHOUT replaying onSelected.
            lazy.markDeselected()
            assertTrue(lazy.hibernateIfIdle(ZERO))
            lazy.loadTrack(Track(id = "t1", title = "Track"))
            assertEquals(3, wakeCount)
            assertEquals(2, selectedCount)
        } finally {
            lazy.shutdown()
            manager.closeAsync()
        }
    }

    @Test
    fun settingUpdateDoesNotWakeHibernatedExtensionWithoutListeners() = runBlocking<Unit> {
        var wakeCount = 0
        val meta = CachedWasmHandshakeMetadata(
            packageFingerprint = "fp2",
            info = ExtensionInfo(
                id = "passive_ext",
                packageId = "dev.test.passive",
                name = "Passive Ext",
                version = "1.0.0",
                echoVersion = "0.1.0",
                platform = PlatformKind.Linux,
                runtime = RuntimeTier.Wasm,
            ),
            capabilities = setOf(Capability.TrackLoad),
            settingsSchema = emptyList(),
            authMethods = emptyList(),
            customActions = emptyList(),
            hasSettingChangeListeners = false,
        )
        val lazy = LazyWasmEchoExtensionHandle(
            initialMetadata = meta,
            initialDelegate = null,
            wakeLoader = {
                wakeCount++
                error("Should not wake extension without setting listeners")
            },
            onHibernated = {},
        )
        lazy.updateSetting("theme", "dark")
        assertFalse(lazy.isAwake)
        assertEquals(0, wakeCount)
    }
}

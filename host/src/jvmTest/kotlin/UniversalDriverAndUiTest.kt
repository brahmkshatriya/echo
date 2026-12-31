@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.dsl.EchoEventEmitter
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoNativeDriver
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.ExtensionDefinition
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.manifest.EchoArtifactEntry
import dev.brahmkshatriya.echo.manifest.EchoArtifacts
import dev.brahmkshatriya.echo.manifest.EchoDriverArtifact
import dev.brahmkshatriya.echo.manifest.EchoDriverKind
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.EchoPlayerCapabilities
import dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig
import dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
import dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerDeckState
import dev.brahmkshatriya.echo.models.EchoPlayerMediaStatus
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiNode
import dev.brahmkshatriya.echo.models.EchoUiSurface
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.UiButtonStyle
import dev.brahmkshatriya.echo.models.UiIcon
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.protocol.EchoBridgeDispatcher
import dev.brahmkshatriya.echo.protocol.EchoCbor
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeResponse
import dev.brahmkshatriya.echo.protocol.decodeEnvelope
import dev.brahmkshatriya.echo.protocol.decodeUnitEnvelope
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.echo.protocol.encodeWireRequest
import io.ktor.client.HttpClient
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.json.Json
import com.sun.net.httpserver.HttpServer
import dev.brahmkshatriya.echo.models.HttpMethod
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Serializable
private data class MockDriverPingArg(
    val n: Int,
)

@Serializable
private data class MockDriverInfoReply(
    val backend: String,
    val platform: String,
    val supportsVideoShm: Boolean = false,
    val activeDecks: Int = 0,
)

@Serializable
private data class MockCreateDeckReply(
    val deckId: String,
    val capabilities: EchoPlayerCapabilities = EchoPlayerCapabilities(),
)

@Serializable
private data class MockDriverPingReply(
    val echo: String,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is MockDriverPingReply && echo == other.echo && payload.contentEquals(other.payload))

    override fun hashCode(): Int = 31 * echo.hashCode() + payload.contentHashCode()
}

class UniversalDriverAndUiTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun universalArchiveVerifiesDriverAndExtraFileDigests() {
        val wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00)
        val driverBytes = "#!/bin/sh\necho ok\n".encodeToByteArray()
        val extraBytes = "helper-lib-data".encodeToByteArray()

        val manifest = EchoManifest(
            packageId = "dev.example.universal",
            version = "1.0.0",
            versionCode = 1,
            runtime = EchoRuntimeKind.Wasm,
            artifacts = EchoArtifacts(
                wasm = EchoArtifactEntry(
                    path = "artifacts/extension.wasm",
                    sha256 = sha256Hex(wasmBytes),
                ),
                drivers = mapOf(
                    "linux-x64" to EchoDriverArtifact(
                        kind = EchoDriverKind.DesktopProcess,
                        path = "artifacts/drivers/linux-x64/driver",
                        sha256 = sha256Hex(driverBytes),
                        extraFiles = mapOf(
                            "artifacts/drivers/linux-x64/libhelper.so" to sha256Hex(extraBytes),
                        ),
                    ),
                ),
            ),
            extensions = listOf(
                EchoExtensionEntry(
                    id = "universal_player",
                    name = "Universal Player",
                    permissions = EchoExtensionPermissions(nativeDriver = true),
                ),
            ),
        )

        val validZip = buildZip(
            mapOf(
                "manifest.json" to json.encodeToString(manifest).encodeToByteArray(),
                "artifacts/extension.wasm" to wasmBytes,
                "artifacts/drivers/linux-x64/driver" to driverBytes,
                "artifacts/drivers/linux-x64/libhelper.so" to extraBytes,
            ),
        )
        val archive = EchoPackageReader.read(validZip, verifyChecksums = true)
        val resolved = archive.driverArtifact(listOf("linux-x64", "linux"))
        assertNotNull(resolved)
        assertEquals("linux-x64", resolved.first)
        assertEquals(2, archive.driverFiles(resolved.second)?.size)

        val tamperedZip = buildZip(
            mapOf(
                "manifest.json" to json.encodeToString(manifest).encodeToByteArray(),
                "artifacts/extension.wasm" to wasmBytes,
                "artifacts/drivers/linux-x64/driver" to driverBytes,
                "artifacts/drivers/linux-x64/libhelper.so" to "tampered!".encodeToByteArray(),
            ),
        )
        assertFailsWith<EchoPackageIntegrityException> {
            EchoPackageReader.read(tamperedZip, verifyChecksums = true)
        }
    }

    @Test
    fun nativeDriverPermissionRespectsManifestAndUserPolicy() {
        val deniedDeclared = EchoExtensionPermissions(nativeDriver = false)
        val err1 = assertFailsWith<EchoException> {
            EchoPermissionEnforcer.checkNativeDriver("ext", deniedDeclared)
        }
        assertEquals(EchoError.Unauthorized, err1.error)

        val allowedDeclared = EchoExtensionPermissions(nativeDriver = true)
        val effectiveAllowed = EchoPermissionEnforcer.resolve(allowedDeclared)
        assertTrue(effectiveAllowed.permissions.nativeDriver)
        EchoPermissionEnforcer.checkNativeDriver("ext", effectiveAllowed.permissions)

        val effectiveRevoked = EchoPermissionEnforcer.resolve(
            declared = allowedDeclared,
            policy = EchoExtensionPermissionPolicy(nativeDriver = false),
        )
        assertFalse(effectiveRevoked.permissions.nativeDriver)
        assertFailsWith<EchoException> {
            EchoPermissionEnforcer.checkNativeDriver("ext", effectiveRevoked.permissions)
        }
    }

    @Test
    fun declarativeUiAndPlayerEngineDispatchRoundTripOverCborWire() = runBlocking {
        var cleared = false
        val emitted = mutableListOf<ExtensionEvent>()
        val driverCalls = mutableListOf<Pair<String, ByteArray>>()

        val def = extension {
            val hostDriver = driver
            val hostEvents = events
            settings.custom("driver_status", "Driver Status") {
                render {
                    card(title = "Driver Status", subtitle = hostDriver.platformKey ?: "none") {
                        text(if (cleared) "Cache empty" else "Cache populated")
                        button(
                            label = "Clear",
                            actionId = "clear",
                            style = UiButtonStyle.Tonal,
                            icon = UiIcon.Delete,
                        )
                    }
                }
                onAction { actionId, _, _ ->
                    if (actionId == "clear") {
                        cleared = true
                        hostDriver.call("clearCache")
                        hostEvents.emit(ExtensionEvent.UiInvalidated(EchoUiSurfaceId.setting("driver_status")))
                        EchoUiActionResponse(message = "Cleared", refresh = true)
                    } else {
                        EchoUiActionResponse(refresh = false)
                    }
                }
            }

            player("test_player", "Test Player") {
                capabilities = EchoPlayerCapabilities(audio = true, video = true, hls = true)
                createDeck { _ ->
                    hostDriver.call("createDeck")
                    EchoPlayerDeckCreated(
                        deckId = "deck-1",
                        capabilities = EchoPlayerCapabilities(audio = true, video = false),
                        nativeDriverDeckId = "drv-deck-1",
                    )
                }
                load { deckId, _, _, _ -> hostDriver.call("load", deckId.encodeToByteArray()) }
                play { deckId -> hostDriver.call("play", deckId.encodeToByteArray()) }
                pause { deckId -> hostDriver.call("pause", deckId.encodeToByteArray()) }
                stop { deckId -> hostDriver.call("stop", deckId.encodeToByteArray()) }
                seekTo { deckId, _ -> hostDriver.call("seekTo", deckId.encodeToByteArray()) }
                setVolume { deckId, _ -> hostDriver.call("setVolume", deckId.encodeToByteArray()) }
                setMuted { deckId, _ -> hostDriver.call("setMuted", deckId.encodeToByteArray()) }
                setSpeed { deckId, _ -> hostDriver.call("setSpeed", deckId.encodeToByteArray()) }
                setAudioOutput { deckId, _ -> hostDriver.call("setAudioOutput", deckId.encodeToByteArray()) }
                pollState { _ ->
                    EchoPlayerDeckPollResult(
                        state = EchoPlayerDeckState(
                            status = EchoPlayerMediaStatus.Ready,
                            playWhenReady = true,
                            positionMs = 4200L,
                            durationMs = 180_000L,
                        ),
                        events = listOf(EchoPlayerDeckEvent.MediaLoaded),
                    )
                }
                closeDeck { deckId -> hostDriver.call("closeDeck", deckId.encodeToByteArray()) }
            }
        }

        val bundle = object : EchoBundle {
            override fun registeredIds(): Set<String> = setOf("test_player")
            override fun create(id: String): ExtensionDefinition? = if (id == "test_player") def else null
        }

        val fakeDriver = object : EchoNativeDriver {
            override val isAvailable: Boolean = true
            override val platformKey: String = "linux-x64"
            override suspend fun call(method: String, payload: ByteArray): ByteArray {
                driverCalls += method to payload
                return ByteArray(0)
            }
        }

        val dispatcher = EchoBridgeDispatcher(
            bundle = bundle,
            servicesFactory = { req -> testServices(req.info, fakeDriver, emitted) },
        )

        val hsResp = decodeWire<WireHandshakeResponse>(
            dispatcher.handshake(
                encodeWire(
                    WireHandshakeRequest(
                        info = ExtensionInfo(
                            id = "test_player",
                            packageId = "dev.example.test",
                            name = "Test Player",
                            version = "1.0.0",
                            echoVersion = "0.1.0",
                            platform = PlatformKind.Linux,
                            runtime = RuntimeTier.Wasm,
                        ),
                        nativeDriverAvailable = true,
                        nativeDriverPlatform = "linux-x64",
                    ),
                ),
            ),
        )
        val settingSurfaceId = EchoUiSurfaceId.setting("driver_status")
        assertTrue(hsResp.settingsSchema.any { it is SettingSchemaItem.Custom && it.key == "driver_status" })
        assertTrue(Capability.PlayerEngine in hsResp.capabilities)
        assertEquals("test_player", hsResp.playerEngine?.id)

        val beforeSurface = dispatcher.invoke(
            encodeWireRequest(EchoWireRequest.LoadUiSurface(settingSurfaceId)),
        ).decodeEnvelope<EchoUiSurface?>()
        assertNotNull(beforeSurface)
        assertTrue(beforeSurface.root is EchoUiNode.Card)

        val actionResp = dispatcher.invoke(
            encodeWireRequest(EchoWireRequest.InvokeUiAction(settingSurfaceId, "clear")),
        ).decodeEnvelope<EchoUiActionResponse>()
        assertEquals("Cleared", actionResp.message)
        assertTrue(actionResp.refresh)
        assertEquals<List<ExtensionEvent>>(listOf(ExtensionEvent.UiInvalidated(settingSurfaceId)), emitted)

        val created = dispatcher.invoke(
            encodeWireRequest(EchoWireRequest.PlayerCreateDeck(EchoPlayerDeckConfig())),
        ).decodeEnvelope<EchoPlayerDeckCreated>()
        assertEquals("deck-1", created.deckId)
        assertEquals("drv-deck-1", created.nativeDriverDeckId)

        dispatcher.invoke(
            encodeWireRequest(
                EchoWireRequest.PlayerLoad(
                    deckId = "deck-1",
                    source = EchoPlayerSource.Http(uri = "https://example.com/song.mp3"),
                    playWhenReady = true,
                ),
            ),
        ).decodeUnitEnvelope()
        dispatcher.invoke(encodeWireRequest(EchoWireRequest.PlayerSeekTo("deck-1", 12_345L))).decodeUnitEnvelope()
        val polled = dispatcher.invoke(
            encodeWireRequest(EchoWireRequest.PlayerPollState("deck-1")),
        ).decodeEnvelope<EchoPlayerDeckPollResult>()
        assertEquals(EchoPlayerMediaStatus.Ready, polled.state.status)
        assertEquals(4200L, polled.state.positionMs)
        assertEquals(listOf(EchoPlayerDeckEvent.MediaLoaded), polled.events)
        dispatcher.invoke(encodeWireRequest(EchoWireRequest.PlayerCloseDeck("deck-1"))).decodeUnitEnvelope()
        assertTrue(driverCalls.any { it.first == "createDeck" })
        assertTrue(driverCalls.any { it.first == "load" })
        assertTrue(driverCalls.any { it.first == "seekTo" })
        assertTrue(driverCalls.any { it.first == "closeDeck" })
    }

    @Test
    fun desktopProcessDriverHostAuthenticatesAndRoundTripsCborRpc() = runBlocking {
        if (!System.getProperty("os.name").orEmpty().lowercase().contains("linux")) return@runBlocking
        val python3 = File("/usr/bin/python3")
        if (!python3.canExecute()) return@runBlocking

        val script = """
            #!/usr/bin/env python3
            import os, socket, struct, sys

            def cbor_head(major, n):
                p = major << 5
                if n < 24:
                    return bytes([p | n])
                if n < 0x100:
                    return bytes([p | 24, n])
                if n < 0x10000:
                    return bytes([p | 25]) + struct.pack('>H', n)
                if n < 0x100000000:
                    return bytes([p | 26]) + struct.pack('>I', n)
                return bytes([p | 27]) + struct.pack('>Q', n)

            def cbor_encode(v):
                if v is None:
                    return b'\xf6'
                if isinstance(v, bool):
                    return b'\xf5' if v else b'\xf4'
                if isinstance(v, int):
                    return cbor_head(0, v) if v >= 0 else cbor_head(1, -1 - v)
                if isinstance(v, float):
                    return b'\xfb' + struct.pack('>d', v)
                if isinstance(v, (bytes, bytearray)):
                    return cbor_head(2, len(v)) + bytes(v)
                if isinstance(v, str):
                    enc = v.encode('utf-8')
                    return cbor_head(3, len(enc)) + enc
                if isinstance(v, (list, tuple)):
                    return cbor_head(4, len(v)) + b''.join(cbor_encode(x) for x in v)
                if isinstance(v, dict):
                    parts = [cbor_head(5, len(v))]
                    for k, val in v.items():
                        parts.append(cbor_encode(k))
                        parts.append(cbor_encode(val))
                    return b''.join(parts)
                raise TypeError(type(v))

            def cbor_decode(data):
                pos = 0
                def read_uint(ai):
                    nonlocal pos
                    if ai < 24:
                        return ai
                    if ai == 24:
                        v = data[pos]; pos += 1; return v
                    if ai == 25:
                        v = struct.unpack_from('>H', data, pos)[0]; pos += 2; return v
                    if ai == 26:
                        v = struct.unpack_from('>I', data, pos)[0]; pos += 4; return v
                    if ai == 27:
                        v = struct.unpack_from('>Q', data, pos)[0]; pos += 8; return v
                    raise ValueError(ai)
                def read_item():
                    nonlocal pos
                    b = data[pos]; pos += 1
                    major, ai = b >> 5, b & 0x1f
                    if major == 0:
                        return read_uint(ai)
                    if major == 1:
                        return -1 - read_uint(ai)
                    if major == 2:
                        if ai == 31:
                            out = bytearray()
                            while data[pos] != 0xff:
                                out.extend(read_item())
                            pos += 1
                            return bytes(out)
                        n = read_uint(ai)
                        out = data[pos:pos + n]; pos += n; return out
                    if major == 3:
                        if ai == 31:
                            parts = []
                            while data[pos] != 0xff:
                                parts.append(read_item())
                            pos += 1
                            return ''.join(parts)
                        n = read_uint(ai)
                        out = data[pos:pos + n].decode('utf-8'); pos += n; return out
                    if major == 4:
                        arr = []
                        if ai == 31:
                            while data[pos] != 0xff:
                                arr.append(read_item())
                            pos += 1
                        else:
                            for _ in range(read_uint(ai)):
                                arr.append(read_item())
                        return arr
                    if major == 5:
                        obj = {}
                        if ai == 31:
                            while data[pos] != 0xff:
                                k = read_item()
                                obj[k] = read_item()
                            pos += 1
                        else:
                            for _ in range(read_uint(ai)):
                                k = read_item()
                                obj[k] = read_item()
                        return obj
                    if major == 6:
                        read_uint(ai)
                        return read_item()
                    if ai == 20:
                        return False
                    if ai == 21:
                        return True
                    if ai in (22, 23):
                        return None
                    if ai == 26:
                        v = struct.unpack_from('>f', data, pos)[0]; pos += 4; return v
                    if ai == 27:
                        v = struct.unpack_from('>d', data, pos)[0]; pos += 8; return v
                    raise ValueError(ai)
                return read_item()

            def read_exact(sock, n):
                buf = bytearray()
                while len(buf) < n:
                    chunk = sock.recv(n - len(buf))
                    if not chunk:
                        return None if not buf else (_ for _ in ()).throw(EOFError())
                    buf.extend(chunk)
                return bytes(buf)

            def read_frame(sock):
                hdr = read_exact(sock, 4)
                if hdr is None:
                    return None
                (length,) = struct.unpack('>I', hdr)
                return read_exact(sock, length) if length else b''

            def write_frame(sock, payload):
                sock.sendall(struct.pack('>I', len(payload)) + payload)

            port = int(sys.argv[sys.argv.index('--port') + 1])
            token = os.environ.get('ECHO_DRIVER_TOKEN') or sys.argv[sys.argv.index('--token') + 1]
            s = socket.create_connection(('127.0.0.1', port))
            write_frame(s, cbor_encode({'auth': token}))
            while True:
                frame = read_frame(s)
                if frame is None:
                    break
                req = cbor_decode(frame)
                if req['method'] == '__shutdown':
                    break
                if req['method'] == '__player.pollState':
                    res_bytes = cbor_encode({
                        'state': {'status': 'Ready', 'playWhenReady': True, 'positionMs': 9001},
                        'events': []
                    })
                else:
                    res_bytes = cbor_encode({'echo': req['method'], 'payload': req.get('payload', b'')})
                write_frame(s, cbor_encode({'id': req['id'], 'ok': True, 'result': res_bytes}))
            s.close()
        """.trimIndent().encodeToByteArray()

        val tempCache = Files.createTempDirectory("echo-driver-test").toFile()
        try {
            val artifact = EchoDriverArtifact(
                kind = EchoDriverKind.DesktopProcess,
                path = "artifacts/drivers/linux-x64/mock_driver.py",
                sha256 = sha256Hex(script),
            )
            val host = DesktopProcessDriverHost(
                packageId = "dev.example.mockdriver",
                platformKey = "linux-x64",
                artifact = artifact,
                archiveFiles = mapOf("artifacts/drivers/linux-x64/mock_driver.py" to script),
                cacheBaseDir = tempCache.absolutePath,
            )
            try {
                val pingPayload = EchoCbor.encodeToByteArray(MockDriverPingArg(7))
                val replyBytes = host.call("ping", pingPayload)
                val reply = EchoCbor.decodeFromByteArray<MockDriverPingReply>(replyBytes)
                assertEquals("ping", reply.echo)
                assertEquals(7, EchoCbor.decodeFromByteArray<MockDriverPingArg>(reply.payload).n)

                val polled = host.pollDeckStateDirect("deck-1")
                assertNotNull(polled)
                assertEquals(EchoPlayerMediaStatus.Ready, polled.state.status)
                assertEquals(9001L, polled.state.positionMs)
            } finally {
                host.closeAsync()
            }
        } finally {
            tempCache.deleteRecursively()
        }
    }

    @Test
    fun thinCDriverRoundTripsAllDirectPlayerApisOverEchoCbor() = runBlocking {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val arch = System.getProperty("os.arch").orEmpty().lowercase()
        if (!os.contains("linux") || arch !in setOf("amd64", "x86_64")) return@runBlocking

        val driverFile = File("../exts/kmplayer-driver/build/native-driver/linux-x64/kmplayer-driver")
        if (!driverFile.isFile) return@runBlocking

        val driverBytes = driverFile.readBytes()
        val tempDir = Files.createTempDirectory("echo-c-driver-e2e").toFile()
        val wavFile = File(tempDir, "tone.wav").also { writeTestSineWav(it) }
        val host = DesktopProcessDriverHost(
            packageId = "dev.brahmkshatriya.echo.kmplayer",
            platformKey = "linux-x64",
            artifact = EchoDriverArtifact(
                kind = EchoDriverKind.DesktopProcess,
                path = "artifacts/drivers/linux-x64/kmplayer-driver",
                sha256 = sha256Hex(driverBytes),
            ),
            archiveFiles = mapOf("artifacts/drivers/linux-x64/kmplayer-driver" to driverBytes),
            cacheBaseDir = tempDir.absolutePath,
        )
        try {
            verifyThinCDriverSession(host, wavFile)
        } finally {
            host.closeAsync()
            tempDir.deleteRecursively()
        }
    }

    private suspend fun verifyThinCDriverSession(host: DesktopProcessDriverHost, wavFile: File) {
        val info = EchoCbor.decodeFromByteArray<MockDriverInfoReply>(host.call("info"))
        assertEquals("GStreamer", info.backend)
        assertEquals("linux", info.platform)
        assertTrue(info.supportsVideoShm)
        assertEquals(0, info.activeDecks)

        val created = EchoCbor.decodeFromByteArray<MockCreateDeckReply>(host.call("createDeck"))
        val deckId = created.deckId
        assertTrue(created.capabilities.audio)
        assertTrue(created.capabilities.video)

        val pushed = mutableListOf<EchoPlayerDeckPollResult>()
        val updatesFlow = host.observeDeckUpdatesDirect(deckId)
        assertNotNull(updatesFlow)
        coroutineScope {
            val collectJob = launch {
                updatesFlow.collect { pushed += it }
            }
            try {
                assertTrue(host.setAudioAnalyzerActiveDirect(deckId, active = true, fftSize = 1024, updateRateHz = 20, smoothing = 0.1f))
                assertTrue(host.loadDeckDirect(deckId, EchoPlayerSource.LocalFile(wavFile.absolutePath, "audio/wav"), playWhenReady = true))

                val readyPoll = waitForDeckReady(host, deckId)
                assertNotNull(readyPoll)
                assertEquals("WAV", readyPoll.state.audioInfo?.codec)
                assertEquals(44100, readyPoll.state.audioInfo?.sampleRateHz)

                val audioFrame = waitForAudioFrame(host, deckId)
                assertNotNull(audioFrame)
                assertEquals(44100, audioFrame.sampleRateHz)
                assertEquals(512, audioFrame.magnitudesDb.size)

                assertTrue(host.setDeckVolumeDirect(deckId, 125.0))
                assertTrue(host.setDeckMutedDirect(deckId, muted = true))
                assertTrue(host.pauseDeckDirect(deckId))
                assertTrue(host.seekDeckDirect(deckId, 200L))
                assertTrue(host.playDeckDirect(deckId))

                val shm = host.attachVideoShmDirect(deckId, maxWidth = 320, maxHeight = 180, scale = "fit")
                assertNotNull(shm)
                assertTrue(shm.shmName.startsWith("echo_kmp_video_"))
                host.detachVideoShmDirect(deckId)

                assertTrue(pushed.any { update -> update.events.any { it is EchoPlayerDeckEvent.MediaLoaded } } ||
                    readyPoll.events.any { it is EchoPlayerDeckEvent.MediaLoaded })

                verifyHostManagedCacheAndPostProxy(host, deckId, wavFile.readBytes())
            } finally {
                collectJob.cancel()
                host.closeDeckDirect(deckId)
            }
        }
        val afterClose = EchoCbor.decodeFromByteArray<MockDriverInfoReply>(host.call("info"))
        assertEquals(0, afterClose.activeDecks)
        val cleared = EchoCbor.decodeFromByteArray<HostClearCacheReply>(
            host.call("clearCache", EchoCbor.encodeToByteArray(HostCacheStatsArg())),
        )
        assertTrue(cleared.supported)
        assertTrue(cleared.deletedFiles >= 1)
    }

    private suspend fun verifyHostManagedCacheAndPostProxy(
        host: DesktopProcessDriverHost,
        deckId: String,
        wavBytes: ByteArray,
    ) {
        val seenRequests = Collections.synchronizedList(mutableListOf<String>())
        val postHeaderSeen = AtomicReference<String?>(null)
        val getHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            seenRequests.add("${ex.requestMethod} ${ex.requestURI} hdr=${ex.requestHeaders.getFirst("X-Echo-Proxy-Test")}")
            when (ex.requestMethod.uppercase()) {
                "POST" -> postHeaderSeen.set(ex.requestHeaders.getFirst("X-Echo-Proxy-Test"))
                "GET" -> getHits.incrementAndGet()
            }
            ex.responseHeaders.add("Content-Type", "audio/wav")
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            val isHead = ex.requestMethod.equals("HEAD", ignoreCase = true)
            ex.sendResponseHeaders(200, if (isHead) -1 else wavBytes.size.toLong())
            if (!isHead) ex.responseBody.use { it.write(wavBytes) } else ex.responseBody.close()
        }
        server.start()
        try {
            val port = server.address.port
            val cachedUrl = "http://127.0.0.1:$port/cached_tone.wav"
            assertTrue(host.loadDeckDirect(deckId, EchoPlayerSource.Http(uri = cachedUrl, mimeType = "audio/wav"), playWhenReady = false))
            val stats = waitForCachedFile(host)
            assertNotNull(stats)
            assertTrue(stats.supported && stats.fileCount >= 1 && stats.totalBytes >= wavBytes.size.toLong())

            val hitsBeforeCacheReplay = getHits.get()
            assertTrue(host.loadDeckDirect(deckId, EchoPlayerSource.Http(uri = cachedUrl, mimeType = "audio/wav"), playWhenReady = false))
            val replayed = waitForDeckReady(host, deckId)
            assertNotNull(replayed)
            assertEquals(cachedUrl, replayed.state.uri)
            assertEquals(hitsBeforeCacheReplay, getHits.get())

            val postUrl = "http://127.0.0.1:$port/post_tone.wav"
            val postSource = EchoPlayerSource.Http(
                uri = postUrl,
                headers = mapOf("X-Echo-Proxy-Test" to "host-proxy-ok"),
                method = HttpMethod.Post,
                mimeType = "audio/wav",
            )
            assertTrue(host.loadDeckDirect(deckId, postSource, playWhenReady = false))
            val postReady = withTimeoutOrNull(10.seconds) {
                while (postHeaderSeen.get() == null) delay(30.milliseconds)
                postHeaderSeen.get()
            }
            val polled = waitForDeckReady(host, deckId)
            assertEquals("host-proxy-ok", postReady, "seenRequests=$seenRequests state=${polled?.state}")
            assertNotNull(polled, "POST proxied WAV failed to reach Ready; seenRequests=$seenRequests")
            assertEquals(postUrl, polled.state.uri)
        } finally {
            server.stop(0)
        }
    }

    private suspend fun waitForCachedFile(host: DesktopProcessDriverHost): HostCacheStatsReply? =
        withTimeoutOrNull(3.seconds) {
            val argBytes = EchoCbor.encodeToByteArray(HostCacheStatsArg())
            while (true) {
                val stats = EchoCbor.decodeFromByteArray<HostCacheStatsReply>(host.call("cacheStats", argBytes))
                if (stats.supported && stats.fileCount >= 1) return@withTimeoutOrNull stats
                delay(40.milliseconds)
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }

    private suspend fun waitForDeckReady(host: DesktopProcessDriverHost, deckId: String): EchoPlayerDeckPollResult? =
        withTimeoutOrNull(5.seconds) {
            while (true) {
                val polled = host.pollDeckStateDirect(deckId)
                if (polled != null && (polled.state.status == EchoPlayerMediaStatus.Ready || polled.state.status == EchoPlayerMediaStatus.Ended)) {
                    return@withTimeoutOrNull polled
                }
                delay(40.milliseconds)
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }

    private suspend fun waitForAudioFrame(host: DesktopProcessDriverHost, deckId: String): EchoDriverAudioFrame? =
        withTimeoutOrNull(3.seconds) {
            while (true) {
                val frame = host.pollAudioAnalyzerFrameDirect(deckId)
                if (frame != null) return@withTimeoutOrNull frame
                delay(40.milliseconds)
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }

    private fun writeTestSineWav(file: File) {
        val sampleRate = 44100
        val totalSamples = sampleRate * 2
        val dataBytes = totalSamples * 2
        val out = ByteArrayOutputStream(44 + dataBytes)
        fun writeLe32(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
        }
        fun writeLe16(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
        }
        out.write("RIFF".toByteArray()); writeLe32(36 + dataBytes)
        out.write("WAVEfmt ".toByteArray()); writeLe32(16); writeLe16(1); writeLe16(1)
        writeLe32(sampleRate); writeLe32(sampleRate * 2); writeLe16(2); writeLe16(16)
        out.write("data".toByteArray()); writeLe32(dataBytes)
        for (i in 0 until totalSamples) {
            val sample = (16000.0 * sin(2.0 * PI * 440.0 * i / sampleRate)).toInt()
            writeLe16(sample)
        }
        file.writeBytes(out.toByteArray())
    }

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ([name, bytes] in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun testServices(
        info: ExtensionInfo,
        driver: EchoNativeDriver,
        emitted: MutableList<ExtensionEvent>,
    ): EchoHostServices = EchoHostServices(
        info = info,
        http = HttpClient(),
        storage = object : EchoStorage {
            override suspend fun readBytes(area: EchoStorage.StorageArea, path: String): ByteArray? = null
            override suspend fun writeBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) = Unit
            override suspend fun delete(area: EchoStorage.StorageArea, path: String): Boolean = false
            override suspend fun list(area: EchoStorage.StorageArea, dir: String): List<String> = emptyList()
        },
        messages = object : EchoMessages {
            override suspend fun show(text: String) = Unit
            override suspend fun show(text: String, actionLabel: String, onAction: suspend () -> Unit) = Unit
        },
        webView = object : EchoWebView {
            override suspend fun run(task: WebViewTask): WebViewResult = error("unused")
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
        events = EchoEventEmitter { emitted += it },
        driver = driver,
    )
}

package dev.brahmkshatriya.echo.host

import com.sun.net.httpserver.HttpServer
import dev.brahmkshatriya.echo.manifest.EchoArtifacts
import dev.brahmkshatriya.echo.manifest.EchoCrossExtensionPermission
import dev.brahmkshatriya.echo.manifest.EchoDriverArtifact
import dev.brahmkshatriya.echo.manifest.EchoDriverKind
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.DbSchema
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION
import dev.brahmkshatriya.echo.protocol.EchoCbor
import dev.brahmkshatriya.echo.protocol.EchoHostCallbackRequest
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.WireEnvelope
import dev.brahmkshatriya.echo.protocol.WireHandshakeRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeResponse
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_FOLLOW_REDIRECTS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_REQUEST_TIMEOUT_MS
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_STREAM_HANDLE
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_STREAM_RESPONSE
import dev.brahmkshatriya.echo.sandbox.ECHO_HTTP_HEADER_UPLOAD_HANDLE
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionTransport
import dev.brahmkshatriya.nanowasm.NanoWasmHostServiceDispatcher
import dev.brahmkshatriya.nanowasm.NanoWasmHttpHeader
import dev.brahmkshatriya.nanowasm.NanoWasmHttpRequest
import dev.brahmkshatriya.nanowasm.NanoWasmRemoteResourceOperation
import dev.brahmkshatriya.nanowasm.generated.EchoWasmBridgeNanoWasmProxy
import dev.brahmkshatriya.nanowasm.loadNanoWasmExtensionWithTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val IMP_HANDSHAKE_METHOD_ID: Int = -858069766
private const val IMP_INVOKE_METHOD_ID: Int = 592826281
private const val IMP_ON_LOAD_METHOD_ID: Int = Int.MIN_VALUE
private const val IMP_ON_UNLOAD_METHOD_ID: Int = Int.MIN_VALUE + 1

@Serializable
private data class ThirdPartyDriverReply(
    val method: String,
    val value: String,
)

class WasmHostImprovementsTest {

    @Test
    fun `http redirect opt out, per request timeout, streaming download and streaming upload work`() = runBlocking {
        val largeDownload = ByteArray(1_400_000) { i -> ((i * 31) and 0xFF).toByte() }
        val receivedUpload = AtomicReference<ByteArray?>(null)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"

        server.createContext("/redirect") { ex ->
            ex.responseHeaders.add("Location", "$baseUrl/final")
            ex.sendResponseHeaders(302, -1)
            ex.responseBody.close()
        }
        server.createContext("/final") { ex ->
            val body = "final-page".encodeToByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/slow") { ex ->
            try {
                Thread.sleep(2_000)
                val body = "late".encodeToByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            } catch (_: Throwable) {
            }
        }
        server.createContext("/large-download") { ex ->
            ex.sendResponseHeaders(200, largeDownload.size.toLong())
            ex.responseBody.use { it.write(largeDownload) }
        }
        server.createContext("/large-upload") { ex ->
            val uploaded = ex.requestBody.use { it.readBytes() }
            receivedUpload.set(uploaded)
            val reply = "uploaded:${uploaded.size}".encodeToByteArray()
            ex.sendResponseHeaders(200, reply.size.toLong())
            ex.responseBody.use { it.write(reply) }
        }
        server.start()

        val transports = CopyOnWriteArrayList<HarnessTransport>()
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    val transport = HarnessTransport(extensionId, dispatcher)
                    transports += transport
                    loadNanoWasmExtensionWithTransport(
                        transport = transport,
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                },
            ),
        )
        try {
            val archive = makeArchive(
                id = "http_ext",
                permissions = EchoExtensionPermissions(http = listOf("127.0.0.1")),
            )
            manager.loadPackage(archive, startImmediately = false)
            val transport = transports.single()

            // 1. followRedirects = false returns raw 302 + Location header and pauses deadline during HTTP.
            val redirectResp = transport.dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "GET",
                    url = "$baseUrl/redirect",
                    headers = listOf(NanoWasmHttpHeader(ECHO_HTTP_HEADER_FOLLOW_REDIRECTS, "false")),
                ),
            )
            assertEquals(302, redirectResp.statusCode)
            assertEquals("$baseUrl/final", redirectResp.headers.firstOrNull { it.name.equals("Location", ignoreCase = true) }?.value)
            assertTrue(transport.totalPauses >= 1, "HTTP I/O must pause Wasm execution deadline")
            assertEquals(0, transport.pauseDepth)

            // 2. Per-request timeout aborts slow request cleanly.
            assertFailsWith<Throwable> {
                transport.dispatcher.execute(
                    NanoWasmHttpRequest(
                        method = "GET",
                        url = "$baseUrl/slow",
                        headers = listOf(NanoWasmHttpHeader(ECHO_HTTP_HEADER_REQUEST_TIMEOUT_MS, "200")),
                    ),
                )
            }

            // 3. Large (>1 MiB) response streams through ExtensionHostStream handle.
            val streamResp = transport.dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "GET",
                    url = "$baseUrl/large-download",
                    headers = listOf(NanoWasmHttpHeader(ECHO_HTTP_HEADER_STREAM_RESPONSE, "true")),
                ),
            )
            assertEquals(200, streamResp.statusCode)
            val streamHandle = streamResp.headers
                .firstOrNull { it.name.equals(ECHO_HTTP_HEADER_STREAM_HANDLE, ignoreCase = true) }
                ?.value
                ?.toLongOrNull()
            assertNotNull(streamHandle, "Expected streaming handle header for >1 MiB response")
            val reassembled = ByteArrayOutputStream()
            reassembled.write(streamResp.body)
            while (true) {
                val chunkResp = transport.dispatcher.execute(
                    NanoWasmHttpRequest(
                        method = "RESOURCE_INVOKE",
                        url = "nanowasm://host-resource",
                        headers = listOf(
                            NanoWasmHttpHeader("X-NanoWasm-Host-Resource-Handle", streamHandle.toString()),
                            NanoWasmHttpHeader(
                                "X-NanoWasm-Host-Resource-Operation",
                                NanoWasmRemoteResourceOperation.NEXT.toString(),
                            ),
                        ),
                    ),
                )
                assertEquals(200, chunkResp.statusCode)
                assertTrue(chunkResp.body.isNotEmpty())
                val tag = chunkResp.body[0].toInt()
                if (tag == 0) break
                assertEquals(1, tag)
                reassembled.write(chunkResp.body, 1, chunkResp.body.size - 1)
            }
            assertContentEquals(largeDownload, reassembled.toByteArray())

            // 4. Large (>1 MiB) upload streams through HttpUploadOpen / HttpUploadChunk / UploadHandle.
            val largeUpload = ByteArray(1_300_000) { i -> ((i * 17 + 5) and 0xFF).toByte() }
            val openEnv = transport.sendHostCallback(EchoHostCallbackRequest.HttpUploadOpen(largeUpload.size.toLong()))
            assertTrue(openEnv.ok)
            val uploadHandle = decodeWire<Long>(openEnv.data)
            var offset = 0
            while (offset < largeUpload.size) {
                val end = (offset + 256 * 1024).coerceAtMost(largeUpload.size)
                val chunkEnv = transport.sendHostCallback(
                    EchoHostCallbackRequest.HttpUploadChunk(
                        handle = uploadHandle,
                        chunk = largeUpload.copyOfRange(offset, end),
                    ),
                )
                assertTrue(chunkEnv.ok)
                offset = end
            }
            val uploadResp = transport.dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "POST",
                    url = "$baseUrl/large-upload",
                    headers = listOf(NanoWasmHttpHeader(ECHO_HTTP_HEADER_UPLOAD_HANDLE, uploadHandle.toString())),
                ),
            )
            assertEquals(200, uploadResp.statusCode)
            assertEquals("uploaded:${largeUpload.size}", uploadResp.body.decodeToString())
            assertContentEquals(largeUpload, receivedUpload.get())
        } finally {
            manager.closeAsync()
            server.stop(0)
        }
    }

    @Test
    fun `guest exception type and stack trace survive across bridge onto EchoException`() = runBlocking {
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    val transport = HarnessTransport(
                        extensionId = extensionId,
                        dispatcher = dispatcher,
                        onWireInvoke = { _, _ ->
                            encodeWire(
                                WireEnvelope(
                                    ok = false,
                                    error = EchoError.Custom("parse", "Bad JSON"),
                                    errorMessage = "Unexpected token at col 14",
                                    errorType = "kotlinx.serialization.SerializationException",
                                    errorStackTrace = "SerializationException: Unexpected token\n    at MyExt.parse(MyExt.kt:42)",
                                ),
                            )
                        },
                    )
                    loadNanoWasmExtensionWithTransport(
                        transport = transport,
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                },
            ),
        )
        try {
            val loaded = manager.loadPackage(makeArchive("err_ext"), startImmediately = false).single()
            val ex = assertFailsWith<EchoException> {
                loaded.loadTrack(Track(id = "t1", title = "Song"))
            }
            assertEquals("kotlinx.serialization.SerializationException", ex.guestExceptionType)
            assertTrue(ex.guestStackTrace?.contains("MyExt.kt:42") == true)
        } finally {
            manager.closeAsync()
        }
    }

    @Test
    fun `multi worker pool runs concurrent reads in parallel and broadcasts settings updates`() = runBlocking {
        val transports = CopyOnWriteArrayList<HarnessTransport>()
        val firstEntered = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        val inFlight = AtomicInteger(0)
        val peakConcurrency = AtomicInteger(0)
        val settingsSeenByWorker = CopyOnWriteArrayList<Pair<Int, String>>()

        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    val workerIndex = transports.size
                    val transport = HarnessTransport(
                        extensionId = extensionId,
                        dispatcher = dispatcher,
                        maxWorkers = 2,
                        onWireInvoke = { _, rawArgs ->
                            when (val req = decodeWire<EchoWireRequest>(rawArgs)) {
                                is EchoWireRequest.TrackLoad -> {
                                    val now = inFlight.incrementAndGet()
                                    peakConcurrency.accumulateAndGet(now, ::maxOf)
                                    try {
                                        if (req.track.id == "t1") {
                                            firstEntered.complete(Unit)
                                            withTimeout(3.seconds) { secondEntered.await() }
                                        } else {
                                            secondEntered.complete(Unit)
                                            withTimeout(3.seconds) { firstEntered.await() }
                                        }
                                        encodeWire(
                                            WireEnvelope(
                                                ok = true,
                                                data = encodeWire(req.track.copy(subtitle = "worker-$workerIndex")),
                                            ),
                                        )
                                    } finally {
                                        inFlight.decrementAndGet()
                                    }
                                }
                                is EchoWireRequest.SettingChanged -> {
                                    settingsSeenByWorker += workerIndex to "${req.key}=${req.encodedValue}"
                                    encodeWire(WireEnvelope(ok = true, data = ByteArray(0)))
                                }
                                else -> encodeWire(WireEnvelope(ok = true, data = ByteArray(0)))
                            }
                        },
                    )
                    transports += transport
                    loadNanoWasmExtensionWithTransport(
                        transport = transport,
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                },
            ),
        )
        try {
            val loaded = manager.loadPackage(makeArchive("parallel_ext"), startImmediately = false).single()
            assertEquals(2, loaded.maxWorkers)
            assertTrue(loaded.supportsConcurrentInvocations)

            val (r1, r2) = coroutineScope {
                val d1 = async { loaded.loadTrack(Track(id = "t1", title = "One")) }
                val d2 = async { loaded.loadTrack(Track(id = "t2", title = "Two")) }
                d1.await() to d2.await()
            }
            assertEquals(2, peakConcurrency.get(), "Two concurrent reads must execute in parallel across 2 VMs")
            assertEquals(2, transports.size)
            assertTrue(r1.subtitle != r2.subtitle)

            loaded.updateSetting("region", "JP")
            assertEquals(setOf(0 to "region=JP", 1 to "region=JP"), settingsSeenByWorker.toSet())
        } finally {
            manager.closeAsync()
        }
    }

    @Test
    fun `cross extension discovery uses cached catalog without waking sleeping targets`() = runBlocking {
        val wokenIds = CopyOnWriteArrayList<String>()
        val transports = CopyOnWriteArrayList<HarnessTransport>()
        val catalog = object : EchoRemoteExtensionCatalog {
            override fun listEnabledEntries(): List<EchoExtensionEntry> = listOf(
                EchoExtensionEntry(id = "sleeping_lyrics", name = "Sleeping Lyrics"),
            )

            override fun listCachedRemoteInfos(): List<RemoteExtensionInfo> = listOf(
                RemoteExtensionInfo(
                    id = "sleeping_lyrics",
                    packageId = "dev.test.lyrics",
                    name = "Sleeping Lyrics",
                    version = "1.0.0",
                    capabilities = setOf(Capability.LyricsForTrack),
                ),
            )

            override suspend fun ensureAwake(extensionId: String): LoadedWasmEchoExtension? {
                wokenIds += extensionId
                return null
            }
        }

        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                remoteExtensionCatalog = catalog,
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    val transport = HarnessTransport(extensionId, dispatcher)
                    transports += transport
                    loadNanoWasmExtensionWithTransport(
                        transport = transport,
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                },
            ),
        )
        try {
            val archive = makeArchive(
                id = "caller_ext",
                permissions = EchoExtensionPermissions(
                    extensions = EchoCrossExtensionPermission(enabled = true),
                ),
            )
            manager.loadPackage(archive, startImmediately = false)
            val caller = transports.single()

            val env = caller.sendHostCallback(EchoHostCallbackRequest.ExtList)
            assertTrue(env.ok)
            val listed = decodeWire<List<RemoteExtensionInfo>>(env.data)
            assertTrue(listed.any { it.id == "sleeping_lyrics" && Capability.LyricsForTrack in it.capabilities })
            assertTrue(wokenIds.isEmpty(), "ExtList must not wake sleeping extensions")
        } finally {
            manager.closeAsync()
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `third party ewasm extension invokes bundled DesktopProcess native driver with permission checks`() = runBlocking {
        if (!System.getProperty("os.name").orEmpty().lowercase().contains("linux")) return@runBlocking
        if (!File("/usr/bin/python3").canExecute()) return@runBlocking

        val script = """
            #!/usr/bin/env python3
            import os, socket, struct, sys

            def cbor_head(m, n):
                p = m << 5
                if n < 24: return bytes([p | n])
                if n < 256: return bytes([p | 24, n])
                if n < 65536: return bytes([p | 25]) + struct.pack('>H', n)
                return bytes([p | 26]) + struct.pack('>I', n)

            def enc(v):
                if v is None: return b'\xf6'
                if isinstance(v, bool): return b'\xf5' if v else b'\xf4'
                if isinstance(v, int): return cbor_head(0, v) if v >= 0 else cbor_head(1, -1 - v)
                if isinstance(v, (bytes, bytearray)): return cbor_head(2, len(v)) + bytes(v)
                if isinstance(v, str): b = v.encode(); return cbor_head(3, len(b)) + b
                if isinstance(v, dict):
                    return cbor_head(5, len(v)) + b''.join(enc(k) + enc(val) for k, val in v.items())
                raise TypeError(v)

            def dec(data):
                pos = 0
                def ru(ai):
                    nonlocal pos
                    if ai < 24: return ai
                    if ai == 24: v = data[pos]; pos += 1; return v
                    if ai == 25: v = struct.unpack_from('>H', data, pos)[0]; pos += 2; return v
                    if ai == 26: v = struct.unpack_from('>I', data, pos)[0]; pos += 4; return v
                    raise ValueError(ai)
                def ri():
                    nonlocal pos
                    b = data[pos]; pos += 1
                    m, ai = b >> 5, b & 0x1f
                    if m == 0: return ru(ai)
                    if m == 1: return -1 - ru(ai)
                    if m == 2: n = ru(ai); out = data[pos:pos+n]; pos += n; return out
                    if m == 3: n = ru(ai); out = data[pos:pos+n].decode(); pos += n; return out
                    if m == 5:
                        obj = {}
                        if ai == 31:
                            while data[pos] != 0xff: k = ri(); obj[k] = ri()
                            pos += 1
                        else:
                            for _ in range(ru(ai)): k = ri(); obj[k] = ri()
                        return obj
                    if ai == 20: return False
                    if ai == 21: return True
                    if ai in (22, 23): return None
                    raise ValueError((m, ai))
                return ri()

            def r_exact(s, n):
                buf = bytearray()
                while len(buf) < n:
                    c = s.recv(n - len(buf))
                    if not c: return None
                    buf.extend(c)
                return bytes(buf)

            def r_frame(s):
                h = r_exact(s, 4)
                if not h: return None
                (ln,) = struct.unpack('>I', h)
                return r_exact(s, ln) if ln else b''

            def w_frame(s, p): s.sendall(struct.pack('>I', len(p)) + p)

            port = int(sys.argv[sys.argv.index('--port') + 1])
            token = os.environ.get('ECHO_DRIVER_TOKEN') or sys.argv[sys.argv.index('--token') + 1]
            s = socket.create_connection(('127.0.0.1', port))
            w_frame(s, enc({'auth': token}))
            while True:
                fr = r_frame(s)
                if fr is None: break
                req = dec(fr)
                if req['method'] == '__shutdown': break
                res = enc({'method': req['method'], 'value': 'third-party-ok'})
                w_frame(s, enc({'id': req['id'], 'ok': True, 'result': res}))
            s.close()
        """.trimIndent().encodeToByteArray()

        val tempCache = Files.createTempDirectory("echo-third-party-driver").toFile()
        val transports = CopyOnWriteArrayList<HarnessTransport>()
        val driverPath = "artifacts/drivers/linux-x64/custom_driver.py"
        val archive = EchoPackageArchive(
            manifest = EchoManifest(
                packageId = "com.thirdparty.dsp",
                version = "1.0.0",
                versionCode = 1,
                runtime = EchoRuntimeKind.Wasm,
                protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                artifacts = EchoArtifacts(
                    drivers = mapOf(
                        "linux-x64" to EchoDriverArtifact(
                            kind = EchoDriverKind.DesktopProcess,
                            path = driverPath,
                            sha256 = sha256Hex(script),
                        ),
                    ),
                ),
                extensions = listOf(
                    EchoExtensionEntry(
                        id = "third_party_dsp",
                        name = "Third-Party DSP",
                        permissions = EchoExtensionPermissions(nativeDriver = true),
                    ),
                ),
            ),
            wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00),
            entries = mapOf(driverPath to script),
        )

        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                driverHostFactory = { pkgArchive, entry ->
                    createPlatformNativeDriverHost(pkgArchive, entry, cacheBaseDir = tempCache.absolutePath)
                },
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    val transport = HarnessTransport(extensionId, dispatcher)
                    transports += transport
                    loadNanoWasmExtensionWithTransport(
                        transport = transport,
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                },
            ),
        )
        try {
            // Allowed: third-party extension calls its bundled DesktopProcess driver.
            manager.loadPackage(archive, startImmediately = false)
            val transport = transports.last()
            val okEnv = transport.sendHostCallback(EchoHostCallbackRequest.DriverCall("customPing", ByteArray(0)))
            assertTrue(okEnv.ok, "Expected native driver call to succeed: ${okEnv.errorMessage}")
            val rawDriverReply = decodeWire<ByteArray>(okEnv.data)
            val reply = EchoCbor.decodeFromByteArray<ThirdPartyDriverReply>(rawDriverReply)
            assertEquals("customPing", reply.method)
            assertEquals("third-party-ok", reply.value)

            // Third-party driver method named "load" is not hijacked by player host cache/proxy handling.
            val loadEnv = transport.sendHostCallback(EchoHostCallbackRequest.DriverCall("load", ByteArray(0)))
            assertTrue(loadEnv.ok, "Expected third-party 'load' method to pass through: ${loadEnv.errorMessage}")
            val loadReply = EchoCbor.decodeFromByteArray<ThirdPartyDriverReply>(decodeWire<ByteArray>(loadEnv.data))
            assertEquals("load", loadReply.method)
            assertEquals("third-party-ok", loadReply.value)

            // Revoked by user policy: native driver call is rejected with Unauthorized.
            manager.unload("third_party_dsp")
            manager.loadPackage(
                archive = archive,
                startImmediately = false,
                permissionPolicies = mapOf(
                    "third_party_dsp" to EchoExtensionPermissionPolicy(nativeDriver = false),
                ),
            )
            val deniedTransport = transports.last()
            val deniedEnv = deniedTransport.sendHostCallback(EchoHostCallbackRequest.DriverCall("customPing", ByteArray(0)))
            assertFalse(deniedEnv.ok)
            assertEquals(EchoError.Unauthorized, deniedEnv.error)
        } finally {
            manager.closeAsync()
            tempCache.deleteRecursively()
        }
    }

    @Test
    fun `sse and small chunked responses stream incrementally without waiting for 1 MiB`(): Unit = runBlocking {
        val sseGate = CountDownLatch(1)
        val chunkedGate = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"

        server.createContext("/sse") { ex ->
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { out ->
                out.write("data: event-1\n\n".encodeToByteArray())
                out.flush()
                sseGate.await(5, TimeUnit.SECONDS)
                out.write("data: event-2\n\n".encodeToByteArray())
                out.flush()
            }
        }
        server.createContext("/chunked") { ex ->
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { out ->
                out.write("chunk-1".encodeToByteArray())
                out.flush()
                chunkedGate.await(5, TimeUnit.SECONDS)
                out.write("chunk-2".encodeToByteArray())
                out.flush()
            }
        }
        server.start()

        val transports = CopyOnWriteArrayList<HarnessTransport>()
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    val transport = HarnessTransport(extensionId, dispatcher)
                    transports += transport
                    loadNanoWasmExtensionWithTransport(
                        transport = transport,
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                },
            ),
        )
        try {
            manager.loadPackage(
                makeArchive("sse_ext", EchoExtensionPermissions(http = listOf("127.0.0.1"))),
                startImmediately = false,
            )
            val transport = transports.single()

            suspend fun readNextChunk(handle: Long): ByteArray? {
                val resp = transport.dispatcher.execute(
                    NanoWasmHttpRequest(
                        method = "RESOURCE_INVOKE",
                        url = "nanowasm://host-resource",
                        headers = listOf(
                            NanoWasmHttpHeader("X-NanoWasm-Host-Resource-Handle", handle.toString()),
                            NanoWasmHttpHeader(
                                "X-NanoWasm-Host-Resource-Operation",
                                NanoWasmRemoteResourceOperation.NEXT.toString(),
                            ),
                        ),
                    ),
                )
                assertEquals(200, resp.statusCode)
                if (resp.body[0].toInt() == 0) return null
                assertEquals(1, resp.body[0].toInt())
                return resp.body.copyOfRange(1, resp.body.size)
            }

            // 1. SSE returns immediately with a stream handle and accepts INFINITE_TIMEOUT_MS.
            val sseResp = withTimeout(3.seconds) {
                transport.dispatcher.execute(
                    NanoWasmHttpRequest(
                        method = "GET",
                        url = "$baseUrl/sse",
                        headers = listOf(
                            NanoWasmHttpHeader(ECHO_HTTP_HEADER_STREAM_RESPONSE, "true"),
                            NanoWasmHttpHeader(ECHO_HTTP_HEADER_REQUEST_TIMEOUT_MS, Long.MAX_VALUE.toString()),
                        ),
                    ),
                )
            }
            assertEquals(200, sseResp.statusCode)
            val sseHandle = sseResp.headers
                .firstOrNull { it.name.equals(ECHO_HTTP_HEADER_STREAM_HANDLE, ignoreCase = true) }
                ?.value
                ?.toLongOrNull()
            assertNotNull(sseHandle, "SSE must return a streaming handle immediately")
            val pausesBeforeRead = transport.totalPauses
            val firstSse = withTimeout(3.seconds) { readNextChunk(sseHandle) }
            assertEquals("data: event-1\n\n", firstSse?.decodeToString())
            assertTrue(transport.totalPauses > pausesBeforeRead, "Stream chunk read must pause execution deadline")
            sseGate.countDown()
            val sseRest = ByteArrayOutputStream()
            while (true) {
                val chunk = withTimeout(3.seconds) { readNextChunk(sseHandle) } ?: break
                sseRest.write(chunk)
            }
            assertEquals("data: event-2\n\n", sseRest.toByteArray().decodeToString())

            // 2. Small unknown-length chunked response streams without blocking for 1 MiB.
            val chunkedResp = withTimeout(3.seconds) {
                transport.dispatcher.execute(
                    NanoWasmHttpRequest(
                        method = "GET",
                        url = "$baseUrl/chunked",
                        headers = listOf(NanoWasmHttpHeader(ECHO_HTTP_HEADER_STREAM_RESPONSE, "true")),
                    ),
                )
            }
            assertEquals(200, chunkedResp.statusCode)
            val chunkedHandle = chunkedResp.headers
                .firstOrNull { it.name.equals(ECHO_HTTP_HEADER_STREAM_HANDLE, ignoreCase = true) }
                ?.value
                ?.toLongOrNull()
            assertNotNull(chunkedHandle, "Unknown-length chunked response must stream immediately")
            val collected = ByteArrayOutputStream()
            collected.write(chunkedResp.body)
            if (collected.size() == 0) {
                val c1 = withTimeout(3.seconds) { readNextChunk(chunkedHandle) }
                assertNotNull(c1)
                collected.write(c1)
            }
            assertEquals("chunk-1", collected.toByteArray().decodeToString())
            chunkedGate.countDown()
            while (true) {
                val chunk = withTimeout(3.seconds) { readNextChunk(chunkedHandle) } ?: break
                collected.write(chunk)
            }
            assertEquals("chunk-1chunk-2", collected.toByteArray().decodeToString())
        } finally {
            sseGate.countDown()
            chunkedGate.countDown()
            manager.closeAsync()
            server.stop(0)
        }
    }

    @Test
    fun `guest setting write broadcasts to sibling workers and fires host callback`(): Unit = runBlocking {
        val transports = CopyOnWriteArrayList<HarnessTransport>()
        val seenWorkerIndices = CopyOnWriteArrayList<Int>()
        val firstEntered = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        val settingsSeenByWorker = CopyOnWriteArrayList<Pair<Int, String>>()
        val hostSettingEvents = CopyOnWriteArrayList<Triple<String, String, String?>>()

        suspend fun handleWorkerWireInvoke(workerIndex: Int, rawArgs: ByteArray): ByteArray =
            when (val req = decodeWire<EchoWireRequest>(rawArgs)) {
                is EchoWireRequest.TrackLoad -> {
                    if (req.track.id == "t1") {
                        firstEntered.complete(Unit)
                        withTimeout(3.seconds) { secondEntered.await() }
                    } else {
                        secondEntered.complete(Unit)
                        withTimeout(3.seconds) { firstEntered.await() }
                    }
                    encodeWire(WireEnvelope(ok = true, data = encodeWire(req.track)))
                }
                is EchoWireRequest.SettingChanged -> {
                    settingsSeenByWorker += workerIndex to "${req.key}=${req.encodedValue}"
                    encodeWire(WireEnvelope(ok = true, data = ByteArray(0)))
                }
                else -> encodeWire(WireEnvelope(ok = true, data = ByteArray(0)))
            }

        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                onGuestSettingChanged = { extId, key, value ->
                    hostSettingEvents += Triple(extId, key, value)
                },
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    val workerIndex = transports.size
                    val transport = HarnessTransport(
                        extensionId = extensionId,
                        dispatcher = dispatcher,
                        maxWorkers = 2,
                        onHandshake = { req -> seenWorkerIndices += req.workerIndex },
                        onWireInvoke = { _, rawArgs -> handleWorkerWireInvoke(workerIndex, rawArgs) },
                    )
                    transports += transport
                    loadNanoWasmExtensionWithTransport(
                        transport = transport,
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                },
            ),
        )
        try {
            val loaded = manager.loadPackage(makeArchive("sync_ext"), startImmediately = false).single()
            coroutineScope {
                val d1 = async { loaded.loadTrack(Track(id = "t1", title = "One")) }
                val d2 = async { loaded.loadTrack(Track(id = "t2", title = "Two")) }
                d1.await()
                d2.await()
            }
            assertEquals(listOf(0, 1), seenWorkerIndices.toList())

            val writeEnv = transports[0].sendHostCallback(EchoHostCallbackRequest.SettingWrite("quality", "lossless"))
            assertTrue(writeEnv.ok, "SettingWrite should succeed: ${writeEnv.errorMessage}")
            assertEquals(listOf(1 to "quality=lossless"), settingsSeenByWorker.toList())
            assertEquals(listOf(Triple("sync_ext", "quality", "lossless")), hostSettingEvents.toList())
        } finally {
            manager.closeAsync()
        }
    }

    @Test
    fun `in memory storage openDatabase enforces same identifier validation as production`(): Unit = runBlocking {
        val storage = InMemoryEchoStorage()
        val schema = DbSchema(tables = emptyList())
        assertFailsWith<IllegalArgumentException> {
            storage.openDatabase("../escape", schema)
        }
        assertFailsWith<IllegalArgumentException> {
            storage.openDatabase("nested/db", schema)
        }
        val db = storage.openDatabase("valid_db-1.0", schema)
        assertNotNull(db)
    }

    private fun makeArchive(
        id: String,
        permissions: EchoExtensionPermissions = EchoExtensionPermissions(),
    ): EchoPackageArchive = EchoPackageArchive(
        manifest = EchoManifest(
            packageId = "dev.test.$id",
            version = "1.0.0",
            versionCode = 1,
            runtime = EchoRuntimeKind.Wasm,
            protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
            extensions = listOf(
                EchoExtensionEntry(
                    id = id,
                    name = id,
                    permissions = permissions,
                ),
            ),
        ),
        wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00),
        entries = emptyMap(),
    )

    private class HarnessTransport(
        private val extensionId: String,
        val dispatcher: NanoWasmHostServiceDispatcher,
        private val maxWorkers: Int = 1,
        private val onHandshake: ((WireHandshakeRequest) -> Unit)? = null,
        private val onWireInvoke: (suspend (HarnessTransport, ByteArray) -> ByteArray)? = null,
    ) : NanoWasmExtensionTransport {
        var hostCallbackHandle: Long = -1L
            private set
        var pauseDepth: Int = 0
            private set
        var totalPauses: Int = 0
            private set

        override suspend fun invoke(methodId: Int, arguments: ByteArray): ByteArray = when (methodId) {
            IMP_ON_LOAD_METHOD_ID, IMP_ON_UNLOAD_METHOD_ID -> ByteArray(0)
            IMP_HANDSHAKE_METHOD_ID -> {
                val req = decodeWire<WireHandshakeRequest>(arguments)
                onHandshake?.invoke(req)
                hostCallbackHandle = requireNotNull(req.hostCallbackHandle)
                encodeWire(
                    WireHandshakeResponse(
                        protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                        registeredIds = setOf(extensionId),
                        activeExtensionId = extensionId,
                        capabilities = setOf(Capability.TrackLoad),
                        maxWorkers = maxWorkers,
                    ),
                )
            }
            IMP_INVOKE_METHOD_ID -> onWireInvoke?.invoke(this, arguments)
                ?: encodeWire(WireEnvelope(ok = true, data = ByteArray(0)))
            else -> error("Unexpected methodId $methodId")
        }

        override fun pauseExecutionDeadline(): AutoCloseable {
            pauseDepth++
            totalPauses++
            var closed = false
            return AutoCloseable {
                if (closed) return@AutoCloseable
                closed = true
                pauseDepth--
            }
        }

        suspend fun sendHostCallback(request: EchoHostCallbackRequest): WireEnvelope {
            val response = dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "RESOURCE_INVOKE",
                    url = "nanowasm://host-resource",
                    headers = listOf(
                        NanoWasmHttpHeader("X-NanoWasm-Host-Resource-Handle", hostCallbackHandle.toString()),
                        NanoWasmHttpHeader(
                            "X-NanoWasm-Host-Resource-Operation",
                            NanoWasmRemoteResourceOperation.CALL.toString(),
                        ),
                    ),
                    body = encodeWire(request),
                ),
            )
            assertEquals(200, response.statusCode)
            return decodeWire(response.body)
        }
    }
}

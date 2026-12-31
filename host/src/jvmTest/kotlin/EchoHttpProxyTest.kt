package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.ByteChunkReader
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.models.SeekableByteStream
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.toStreamMedia
import dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION
import dev.brahmkshatriya.echo.protocol.WireHandshakeRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeResponse
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.nanowasm.KTOR_WASI_HEADER_PROXY
import dev.brahmkshatriya.nanowasm.NanoWasmExtensionTransport
import dev.brahmkshatriya.nanowasm.NanoWasmHostServiceDispatcher
import dev.brahmkshatriya.nanowasm.NanoWasmHostServices
import dev.brahmkshatriya.nanowasm.NanoWasmHttpHeader
import dev.brahmkshatriya.nanowasm.NanoWasmHttpRequest
import dev.brahmkshatriya.nanowasm.generated.EchoWasmBridgeNanoWasmProxy
import dev.brahmkshatriya.nanowasm.loadNanoWasmExtensionWithTransport
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val PROXY_TEST_HANDSHAKE_METHOD_ID: Int = -858069766
private const val PROXY_TEST_ON_LOAD_METHOD_ID: Int = Int.MIN_VALUE
private const val PROXY_TEST_ON_UNLOAD_METHOD_ID: Int = Int.MIN_VALUE + 1

class EchoHttpProxyTest {

    @Test
    fun parseEchoProxySpecHandlesSchemesAuthAndValidation() {
        val http = parseEchoProxySpec("http://user%201:p%40ss@Proxy.Example.COM:8080/")
        assertEquals(EchoProxyKind.Http, http.kind)
        assertEquals("proxy.example.com", http.host)
        assertEquals(8080, http.port)
        assertEquals("user 1", http.username)
        assertEquals("p@ss", http.password)
        assertEquals("http://user%201:p%40ss@proxy.example.com:8080", http.canonicalUrl)

        val https = parseEchoProxySpec("https://secure.proxy")
        assertEquals(EchoProxyKind.Https, https.kind)
        assertEquals(443, https.port)

        val socks = parseEchoProxySpec("socks5h://[::1]:1081")
        assertEquals(EchoProxyKind.Socks5, socks.kind)
        assertEquals("::1", socks.host)
        assertEquals(1081, socks.port)
        assertEquals("socks5://[::1]:1081", socks.canonicalUrl)

        val socksDefault = parseEchoProxySpec("socks://127.0.0.1")
        assertEquals(EchoProxyKind.Socks5, socksDefault.kind)
        assertEquals(1080, socksDefault.port)

        assertFailsWith<EchoException> { parseEchoProxySpec("") }
        assertFailsWith<EchoException> { parseEchoProxySpec("ftp://127.0.0.1:21") }
        assertFailsWith<EchoException> { parseEchoProxySpec("http://127.0.0.1:70000") }
        assertFailsWith<EchoException> { parseEchoProxySpec("http://127.0.0.1:8080/bad-path") }
        assertFailsWith<EchoException> { parseEchoProxySpec("http://bad host:8080") }
    }

    @Test
    fun wasmExtensionHttpRoutesThroughAuthenticatedProxyFollowsRedirectsAndEnforcesPermissions() = runBlocking {
        val proxyHits = CopyOnWriteArrayList<String>()
        val seenUpstreamHeaders = CopyOnWriteArrayList<String>()
        val expectedAuth = "Basic " + Base64.getEncoder().encodeToString("alice:s3cr3t!".encodeToByteArray())

        val proxyServer = LocalMockHttpProxy(
            requiredProxyAuth = expectedAuth,
            onRequest = { target, headers ->
                proxyHits += target
                seenUpstreamHeaders += headers.keys
                when {
                    target.endsWith("/redirect") -> MockHttpReply(
                        status = 302,
                        reason = "Found",
                        headers = mapOf("Location" to "http://allowed.test/final"),
                        body = ByteArray(0),
                    )
                    target.endsWith("/final") -> MockHttpReply(
                        status = 200,
                        reason = "OK",
                        headers = mapOf("Content-Type" to "text/plain"),
                        body = "proxied-final-ok".encodeToByteArray(),
                    )
                    else -> MockHttpReply(404, "Not Found", emptyMap(), ByteArray(0))
                }
            },
        )
        val dispatchers = mutableMapOf<String, NanoWasmHostServiceDispatcher>()
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                enforceHttpPermissions = true,
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    dispatchers[extensionId] = dispatcher
                    loadNanoWasmExtensionWithTransport(
                        transport = ProxyTestTransport(extensionId),
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeNanoWasmProxy,
                    )
                },
            ),
        )

        try {
            val archive = proxyTestArchive(
                id = "proxy_ext",
                permissions = EchoExtensionPermissions(
                    http = listOf("allowed.test"),
                ),
            )
            manager.loadPackage(archive, startImmediately = false)
            val dispatcher = dispatchers.getValue("proxy_ext")
            val proxyUrl = "http://alice:s3cr3t!@127.0.0.1:${proxyServer.port}"

            val okResponse = dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "GET",
                    url = "http://allowed.test/redirect",
                    headers = listOf(
                        NanoWasmHttpHeader(KTOR_WASI_HEADER_PROXY, proxyUrl),
                        NanoWasmHttpHeader("X-Test-Caller", "echo-ext"),
                    ),
                ),
            )
            assertEquals(200, okResponse.statusCode)
            assertEquals("proxied-final-ok", okResponse.body.decodeToString())
            assertEquals(
                listOf("http://allowed.test/redirect", "http://allowed.test/final"),
                proxyHits.toList(),
                "Both initial request and redirect hop must route through proxy",
            )
            assertFalse(
                seenUpstreamHeaders.any { it.equals(KTOR_WASI_HEADER_PROXY, ignoreCase = true) },
                "Internal X-Ktor-Wasi-Proxy header must never leak upstream",
            )

            val hitsBeforeDenied = proxyHits.size
            assertFailsWith<EchoException> {
                dispatcher.execute(
                    NanoWasmHttpRequest(
                        method = "GET",
                        url = "http://blocked.test/secret",
                        headers = listOf(NanoWasmHttpHeader(KTOR_WASI_HEADER_PROXY, proxyUrl)),
                    ),
                )
            }
            assertEquals(
                hitsBeforeDenied,
                proxyHits.size,
                "Disallowed target URL must be blocked before contacting the proxy",
            )
        } finally {
            manager.closeAsync()
            proxyServer.close()
        }
    }

    @Test
    fun webSocketConnectRoutesThroughConfiguredHttpProxyAndEnforcesPermissions() = runBlocking {
        val wsEchoServer = LocalWebSocketEchoServer()
        val tunnelTargets = CopyOnWriteArrayList<String>()
        val proxyServer = LocalConnectTunnelProxy(
            onConnect = { target -> tunnelTargets += target },
        )
        val network = EchoHostNetwork(
            enforceWebSocketPermissions = true,
            enforceSocketPermissions = true,
        )
        try {
            val entry = EchoExtensionEntry(
                id = "ws_proxy_ext",
                name = "WS Proxy Ext",
                permissions = EchoExtensionPermissions(
                    webSocket = listOf("127.0.0.1"),
                ),
            )
            val dispatcher = NanoWasmHostServices(
                webSocket = network.webSocketHandlerFor(entry),
            ).createServiceDispatcher(entry.id)

            val wsUrl = "ws://127.0.0.1:${wsEchoServer.port}/chat"
            val proxyUrl = "http://127.0.0.1:${proxyServer.port}"
            val connectResp = dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "WS_CONNECT",
                    url = "ktor-wasi://websocket",
                    headers = listOf(
                        NanoWasmHttpHeader("X-Ktor-Wasi-Url", wsUrl),
                        NanoWasmHttpHeader(KTOR_WASI_HEADER_PROXY, proxyUrl),
                        NanoWasmHttpHeader("X-Ws-Custom", "hello-ws"),
                    ),
                ),
            )
            assertEquals(101, connectResp.statusCode, "WS_CONNECT failed: ${connectResp.body.decodeToString()}")
            val handle = connectResp.headers.firstOrNull { it.name.equals("X-Ktor-Wasi-Handle", ignoreCase = true) }?.value
            assertNotNull(handle)
            assertTrue(
                tunnelTargets.any { it.contains("127.0.0.1:${wsEchoServer.port}") },
                "WebSocket must connect via proxy; seen=$tunnelTargets",
            )
            assertFalse(
                wsEchoServer.receivedHeaderNames.any { it.equals(KTOR_WASI_HEADER_PROXY, ignoreCase = true) },
                "X-Ktor-Wasi-Proxy must be stripped before WebSocket handshake",
            )

            val sendResp = dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "WS_SEND",
                    url = "ktor-wasi://websocket",
                    headers = listOf(
                        NanoWasmHttpHeader("X-Ktor-Wasi-Handle", handle),
                        NanoWasmHttpHeader("X-Ktor-Wasi-Frame-Type", "TEXT"),
                        NanoWasmHttpHeader("X-Ktor-Wasi-Fin", "true"),
                    ),
                    body = "ping-over-proxy".encodeToByteArray(),
                ),
            )
            assertEquals(204, sendResp.statusCode)

            val recvResp = dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "WS_RECEIVE",
                    url = "ktor-wasi://websocket",
                    headers = listOf(
                        NanoWasmHttpHeader("X-Ktor-Wasi-Handle", handle),
                        NanoWasmHttpHeader("X-Ktor-Wasi-Timeout-Ms", "3000"),
                    ),
                ),
            )
            assertEquals(200, recvResp.statusCode)
            assertEquals("echo:ping-over-proxy", recvResp.body.decodeToString())

            dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "WS_CLOSE",
                    url = "ktor-wasi://websocket",
                    headers = listOf(NanoWasmHttpHeader("X-Ktor-Wasi-Handle", handle)),
                ),
            )

            val deniedResp = dispatcher.execute(
                NanoWasmHttpRequest(
                    method = "WS_CONNECT",
                    url = "ktor-wasi://websocket",
                    headers = listOf(
                        NanoWasmHttpHeader("X-Ktor-Wasi-Url", "ws://forbidden.test/chat"),
                        NanoWasmHttpHeader(KTOR_WASI_HEADER_PROXY, proxyUrl),
                    ),
                ),
            )
            assertEquals(403, deniedResp.statusCode)
            dispatcher.closeAsync()
        } finally {
            network.close()
            proxyServer.close()
            wsEchoServer.close()
        }
    }

    @Test
    fun hostMediaProxyRoutesProgressiveRangeAndRewritesHlsThroughConfiguredProxy() = runBlocking {
        val seenTargets = CopyOnWriteArrayList<String>()
        val seenAuthHeaders = CopyOnWriteArrayList<String>()
        val expectedProxyAuth = "Basic " + Base64.getEncoder().encodeToString("media:pass".encodeToByteArray())
        val fullAudio = "0123456789ABCDEF".encodeToByteArray()

        val proxyServer = LocalMockHttpProxy(
            requiredProxyAuth = expectedProxyAuth,
            onRequest = { target, headers ->
                seenTargets += target
                headers["x-media-auth"]?.let { seenAuthHeaders += it }
                buildMediaProxyMockReply(target, headers, fullAudio)
            },
        )

        val mediaProxy = HostHttpMethodProxy()
        val testClient = HttpClient()
        try {
            val proxyUrl = "http://media:pass@127.0.0.1:${proxyServer.port}"
            val streamMedia = "http://audio.geo.test/track.mp3".toStreamMedia(
                headers = mapOf("X-Media-Auth" to "bearer-xyz"),
                proxyUrl = proxyUrl,
            )
            val playerSource = EchoPlayerSource.Http(
                uri = streamMedia.url,
                headers = streamMedia.headers,
                format = streamMedia.format,
                proxyUrl = streamMedia.proxyUrl,
            )
            val dto = playerSource.toDirectDriverSource()
            assertTrue(dto.hasProxyUrl())

            val rewrittenProgressive = rewriteSourceForHostProxy(
                deckId = "deck-1",
                source = dto,
                proxy = mediaProxy,
                rewriteNonGet = false,
            )
            assertEquals(null, rewrittenProgressive.proxyUrl)
            assertTrue(rewrittenProgressive.uri.orEmpty().startsWith("http://127.0.0.1:"))

            val rangeResp = testClient.get(requireNotNull(rewrittenProgressive.uri)) {
                header(HttpHeaders.Range, "bytes=4-9")
            }
            assertEquals(206, rangeResp.status.value)
            assertEquals("456789", rangeResp.bodyAsText())
            assertTrue(seenAuthHeaders.contains("bearer-xyz"))

            val hlsDto = EchoPlayerSource.Http(
                uri = "http://hls.geo.test/live/master.m3u8",
                headers = mapOf("X-Media-Auth" to "hls-token"),
                format = StreamMedia.Http.Format.Hls,
                proxyUrl = proxyUrl,
            ).toDirectDriverSource()
            val rewrittenHls = rewriteSourceForHostProxy(
                deckId = "deck-2",
                source = hlsDto,
                proxy = mediaProxy,
                rewriteNonGet = false,
            )
            val playlistText = testClient.get(requireNotNull(rewrittenHls.uri)).bodyAsText()
            assertFalse("http://cdn.geo.test" in playlistText, "Absolute segment URI must be rewritten")
            assertFalse("http://keys.cdn.test" in playlistText, "AES key URI must be rewritten")

            val keyUrl = Regex("""URI="([^"]+)"""").find(playlistText)?.groupValues?.get(1)
            assertNotNull(keyUrl)
            assertTrue(keyUrl.startsWith("http://127.0.0.1:"))
            assertEquals("KEY-16-BYTES-OK!", testClient.get(keyUrl).bodyAsText())

            val segmentUrls = playlistText.lines()
                .map(String::trim)
                .filter { it.startsWith("http://127.0.0.1:") }
            assertEquals(2, segmentUrls.size)
            assertEquals("SEG0-BYTES", testClient.get(segmentUrls[0]).bodyAsText())
            assertEquals("SEG1-BYTES", testClient.get(segmentUrls[1]).bodyAsText())
            assertTrue(seenTargets.contains("http://cdn.geo.test/segments/seg0.ts"))
            assertTrue(seenTargets.contains("http://hls.geo.test/live/rel_seg1.ts"))
        } finally {
            testClient.close()
            mediaProxy.close()
            proxyServer.close()
        }
    }

    @Test
    fun hostRawStreamProxyServesFullRangeHeadAndClearsDeck() = runBlocking {
        val payload = "0123456789ABCDEF".encodeToByteArray()
        val closeCount = AtomicInteger(0)
        val rawStream = InMemoryTestRawStream(payload, closeCount)
        val rawProxy = requireNotNull(createHostRawStreamProxy())
        val testClient = HttpClient()
        try {
            val url = rawProxy.register("deck-raw", rawStream, "audio/wav")
            assertTrue(url.startsWith("http://127.0.0.1:") && url.endsWith("/media.wav"))

            val headResp = testClient.head(url)
            assertEquals(200, headResp.status.value)
            assertEquals("audio/wav", headResp.headers[HttpHeaders.ContentType])
            assertEquals("bytes", headResp.headers[HttpHeaders.AcceptRanges])
            assertEquals(payload.size.toString(), headResp.headers[HttpHeaders.ContentLength])

            val fullResp = testClient.get(url)
            assertEquals(200, fullResp.status.value)
            assertEquals("0123456789ABCDEF", fullResp.bodyAsText())

            val rangeResp = testClient.get(url) {
                header(HttpHeaders.Range, "bytes=4-9")
            }
            assertEquals(206, rangeResp.status.value)
            assertEquals("bytes 4-9/16", rangeResp.headers[HttpHeaders.ContentRange])
            assertEquals("456789", rangeResp.bodyAsText())

            val suffixResp = testClient.get(url) {
                header(HttpHeaders.Range, "bytes=-4")
            }
            assertEquals(206, suffixResp.status.value)
            assertEquals("bytes 12-15/16", suffixResp.headers[HttpHeaders.ContentRange])
            assertEquals("CDEF", suffixResp.bodyAsText())

            val invalidResp = testClient.get(url) {
                header(HttpHeaders.Range, "bytes=100-200")
            }
            assertEquals(416, invalidResp.status.value)

            rawProxy.clearDeck("deck-raw")
            assertEquals(1, closeCount.get())
            assertEquals(404, testClient.get(url).status.value)
        } finally {
            testClient.close()
            rawProxy.closeAsync()
        }
    }
}

private class InMemoryTestRawStream(
    private val data: ByteArray,
    private val closeCount: AtomicInteger,
) : SeekableByteStream {
    override val contentLength: Long = data.size.toLong()
    override val seekable: Boolean = true

    override suspend fun open(offset: Long, length: Long?): ByteChunkReader {
        var pos = offset.toInt().coerceIn(0, data.size)
        val end = length?.let { (pos + it.toInt()).coerceAtMost(data.size) } ?: data.size
        return object : ByteChunkReader {
            override suspend fun read(maxBytes: Int): ByteArray? {
                if (pos >= end) return null
                val next = (pos + maxBytes.coerceAtLeast(1)).coerceAtMost(end)
                return data.copyOfRange(pos, next).also { pos = next }
            }

            override suspend fun close() {}
        }
    }

    override suspend fun close() {
        closeCount.incrementAndGet()
    }
}

private fun buildMediaProxyMockReply(
    target: String,
    headers: Map<String, String>,
    fullAudio: ByteArray,
): MockHttpReply = when {
    target.endsWith("/track.mp3") -> buildRangeAudioReply(headers["range"], fullAudio)
    target.endsWith("/master.m3u8") -> buildHlsMasterReply()
    target == "http://keys.cdn.test/k.key" -> MockHttpReply(
        200,
        "OK",
        mapOf("Content-Type" to "application/octet-stream"),
        "KEY-16-BYTES-OK!".encodeToByteArray(),
    )
    target == "http://cdn.geo.test/segments/seg0.ts" -> MockHttpReply(
        200,
        "OK",
        mapOf("Content-Type" to "video/mp2t"),
        "SEG0-BYTES".encodeToByteArray(),
    )
    target == "http://hls.geo.test/live/rel_seg1.ts" -> MockHttpReply(
        200,
        "OK",
        mapOf("Content-Type" to "video/mp2t"),
        "SEG1-BYTES".encodeToByteArray(),
    )
    else -> MockHttpReply(404, "Not Found", emptyMap(), ByteArray(0))
}

private fun buildRangeAudioReply(range: String?, fullAudio: ByteArray): MockHttpReply =
    if (range == "bytes=4-9") {
        MockHttpReply(
            status = 206,
            reason = "Partial Content",
            headers = mapOf(
                "Content-Type" to "audio/mpeg",
                "Content-Range" to "bytes 4-9/16",
                "Accept-Ranges" to "bytes",
            ),
            body = fullAudio.copyOfRange(4, 10),
        )
    } else {
        MockHttpReply(200, "OK", mapOf("Content-Type" to "audio/mpeg"), fullAudio)
    }

private fun buildHlsMasterReply(): MockHttpReply {
    val playlist = """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-KEY:METHOD=AES-128,URI="http://keys.cdn.test/k.key"
        #EXTINF:4.0,
        http://cdn.geo.test/segments/seg0.ts
        #EXTINF:4.0,
        rel_seg1.ts
    """.trimIndent()
    return MockHttpReply(
        status = 200,
        reason = "OK",
        headers = mapOf("Content-Type" to "application/vnd.apple.mpegurl"),
        body = playlist.encodeToByteArray(),
    )
}

private class MockHttpReply(
    val status: Int,
    val reason: String,
    val headers: Map<String, String>,
    val body: ByteArray,
)

private class LocalMockHttpProxy(
    private val requiredProxyAuth: String?,
    private val onRequest: (target: String, headers: Map<String, String>) -> MockHttpReply,
) : AutoCloseable {
    private val server = ServerSocket(0, 16, InetSocketAddress("127.0.0.1", 0).address)
    private val executor = Executors.newCachedThreadPool()
    private val closed = AtomicBoolean(false)
    val port: Int = server.localPort

    init {
        executor.execute {
            while (!closed.get()) {
                val socket = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                executor.execute { handleSocket(socket) }
            }
        }
    }

    private fun handleSocket(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 5_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream())
            val requestLine = readHttpLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val target = parts[1]
            val headers = readHttpHeaders(input)
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength > 0) {
                input.readNBytes(contentLength)
            }
            if (requiredProxyAuth != null && headers["proxy-authorization"] != requiredProxyAuth) {
                val challenge = "HTTP/1.1 407 Proxy Authentication Required\r\n" +
                    "Proxy-Authenticate: Basic realm=\"echo-test\"\r\n" +
                    "Content-Length: 0\r\nConnection: close\r\n\r\n"
                output.write(challenge.encodeToByteArray())
                output.flush()
                return
            }
            val reply = onRequest(target, headers)
            val head = buildString {
                append("HTTP/1.1 ").append(reply.status).append(' ').append(reply.reason).append("\r\n")
                for ([k, v] in reply.headers) {
                    append(k).append(": ").append(v).append("\r\n")
                }
                append("Content-Length: ").append(reply.body.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(head.encodeToByteArray())
            output.write(reply.body)
            output.flush()
        }
    }

    override fun close() {
        closed.set(true)
        try { server.close() } catch (_: Throwable) {}
        executor.shutdownNow()
    }
}

private class LocalConnectTunnelProxy(
    private val onConnect: (String) -> Unit,
) : AutoCloseable {
    private val server = ServerSocket(0, 16, InetSocketAddress("127.0.0.1", 0).address)
    private val executor = Executors.newCachedThreadPool()
    private val closed = AtomicBoolean(false)
    val port: Int = server.localPort

    init {
        executor.execute {
            while (!closed.get()) {
                val client = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                executor.execute { handleClient(client) }
            }
        }
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream())
            val requestLine = readHttpLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val headers = readHttpHeaders(input)
            if (method == "CONNECT") {
                onConnect(target)
                val host = target.substringBefore(':')
                val destPort = target.substringAfter(':').toInt()
                Socket(host, destPort).use { upstream ->
                    output.write("HTTP/1.1 200 Connection Established\r\n\r\n".encodeToByteArray())
                    output.flush()
                    pipeBidirectional(input, output, upstream)
                }
                return
            }
            onConnect(target)
            forwardPlainHttpUpgrade(method, target, headers, input, output)
        }
    }

    private fun forwardPlainHttpUpgrade(
        method: String,
        target: String,
        headers: Map<String, String>,
        input: InputStream,
        output: BufferedOutputStream,
    ) {
        val withoutScheme = target.removePrefix("http://")
        val authority = withoutScheme.substringBefore('/')
        val path = if ('/' in withoutScheme) "/" + withoutScheme.substringAfter('/') else "/"
        val host = authority.substringBefore(':')
        val destPort = authority.substringAfter(':', "80").toInt()
        Socket(host, destPort).use { upstream ->
            val upOut = BufferedOutputStream(upstream.getOutputStream())
            val reqHead = buildString {
                append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                for ([k, v] in headers) {
                    if (!k.startsWith("proxy-", ignoreCase = true)) {
                        append(k).append(": ").append(v).append("\r\n")
                    }
                }
                append("\r\n")
            }
            upOut.write(reqHead.encodeToByteArray())
            upOut.flush()
            pipeBidirectional(input, output, upstream)
        }
    }

    private fun pipeBidirectional(
        clientIn: InputStream,
        clientOut: BufferedOutputStream,
        upstream: Socket,
    ) {
        val upIn = upstream.getInputStream()
        val upOut = upstream.getOutputStream()
        val pump = executor.submit {
            try {
                val buf = ByteArray(4096)
                while (true) {
                    val n = clientIn.read(buf)
                    if (n < 0) break
                    upOut.write(buf, 0, n)
                    upOut.flush()
                }
            } catch (_: Throwable) {
            }
        }
        try {
            val buf = ByteArray(4096)
            while (true) {
                val n = upIn.read(buf)
                if (n < 0) break
                clientOut.write(buf, 0, n)
                clientOut.flush()
            }
        } catch (_: Throwable) {
        } finally {
            pump.cancel(true)
        }
    }

    override fun close() {
        closed.set(true)
        try { server.close() } catch (_: Throwable) {}
        executor.shutdownNow()
    }
}

private class LocalWebSocketEchoServer : AutoCloseable {
    private val server = ServerSocket(0, 16, InetSocketAddress("127.0.0.1", 0).address)
    private val executor = Executors.newCachedThreadPool()
    private val closed = AtomicBoolean(false)
    val port: Int = server.localPort
    val receivedHeaderNames: MutableList<String> = Collections.synchronizedList(mutableListOf())

    init {
        executor.execute {
            while (!closed.get()) {
                val client = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                executor.execute { handleWebSocket(client) }
            }
        }
    }

    private fun handleWebSocket(client: Socket) {
        client.use { sock ->
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream())
            readHttpLine(input) ?: return
            val headers = readHttpHeaders(input)
            receivedHeaderNames.addAll(headers.keys)
            val key = headers["sec-websocket-key"] ?: return
            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encodeToByteArray()),
            )
            val handshake = "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n"
            output.write(handshake.encodeToByteArray())
            output.flush()
            serveFrames(input, output)
        }
    }

    private fun serveFrames(input: InputStream, output: BufferedOutputStream) {
        while (!closed.get()) {
            val b0 = input.read()
            if (b0 < 0) break
            val b1 = input.read()
            if (b1 < 0) break
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            val len = b1 and 0x7F
            val mask = if (masked) input.readNBytes(4) else ByteArray(0)
            val payload = input.readNBytes(len)
            if (masked) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
            }
            if (opcode == 0x8) break
            if (opcode == 0x1) {
                val reply = ("echo:" + payload.decodeToString()).encodeToByteArray()
                output.write(0x81)
                output.write(reply.size)
                output.write(reply)
                output.flush()
            }
        }
    }

    override fun close() {
        closed.set(true)
        try { server.close() } catch (_: Throwable) {}
        executor.shutdownNow()
    }
}

private fun readHttpLine(input: InputStream): String? {
    val buf = ByteArrayOutputStream()
    var prev = -1
    while (true) {
        val b = input.read()
        if (b < 0) {
            return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8)
        }
        if (b == '\n'.code) {
            val raw = buf.toByteArray()
            val len = if (prev == '\r'.code && raw.isNotEmpty()) raw.size - 1 else raw.size
            return raw.decodeToString(0, len)
        }
        buf.write(b)
        prev = b
    }
}

private fun readHttpHeaders(input: InputStream): Map<String, String> {
    val map = linkedMapOf<String, String>()
    while (true) {
        val line = readHttpLine(input) ?: break
        if (line.isEmpty()) break
        val idx = line.indexOf(':')
        if (idx > 0) {
            map[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
    }
    return map
}

private class ProxyTestTransport(
    private val extensionId: String,
) : NanoWasmExtensionTransport {
    private val closed = AtomicInteger(0)

    override suspend fun invoke(methodId: Int, arguments: ByteArray): ByteArray = when (methodId) {
        PROXY_TEST_ON_LOAD_METHOD_ID, PROXY_TEST_ON_UNLOAD_METHOD_ID -> ByteArray(0)
        PROXY_TEST_HANDSHAKE_METHOD_ID -> {
            val req = decodeWire<WireHandshakeRequest>(arguments)
            encodeWire(
                WireHandshakeResponse(
                    protocolVersion = req.protocolVersion,
                    registeredIds = setOf(extensionId),
                    activeExtensionId = extensionId,
                ),
            )
        }
        else -> error("Unexpected methodId=$methodId")
    }

    override fun close() {
        closed.incrementAndGet()
    }
}

private fun proxyTestArchive(
    id: String,
    permissions: EchoExtensionPermissions,
): EchoPackageArchive = EchoPackageArchive(
    manifest = EchoManifest(
        packageId = "test.$id",
        version = "1.0.0",
        versionCode = 1,
        protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
        runtime = EchoRuntimeKind.Wasm,
        extensions = listOf(
            EchoExtensionEntry(
                id = id,
                name = id,
                permissions = permissions,
            ),
        ),
    ),
    wasmBytes = ByteArray(0),
    entries = emptyMap(),
)

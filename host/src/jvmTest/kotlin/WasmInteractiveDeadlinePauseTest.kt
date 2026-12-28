package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoCrossExtensionPermission
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION
import dev.brahmkshatriya.echo.protocol.EchoHostCallbackRequest
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.WireEnvelope
import dev.brahmkshatriya.echo.protocol.WireHandshakeRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeResponse
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.echo.protocol.encodeWireRequest
import dev.brahmkshatriya.wasmtime.WasmtimeExtensionTransport
import dev.brahmkshatriya.wasmtime.WasmtimeHostServiceDispatcher
import dev.brahmkshatriya.wasmtime.WasmtimeHttpHeader
import dev.brahmkshatriya.wasmtime.WasmtimeHttpRequest
import dev.brahmkshatriya.wasmtime.WasmtimeRemoteResourceOperation
import dev.brahmkshatriya.wasmtime.generated.EchoWasmBridgeWasmtimeProxy
import dev.brahmkshatriya.wasmtime.loadWasmtimeExtensionWithTransport
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val HANDSHAKE_METHOD_ID: Int = -858069766
private const val INVOKE_METHOD_ID: Int = 592826281
private const val ON_LOAD_METHOD_ID: Int = Int.MIN_VALUE
private const val ON_UNLOAD_METHOD_ID: Int = Int.MIN_VALUE + 1

class WasmInteractiveDeadlinePauseTest {
    @Test
    fun interactiveWebViewAndMessagePauseDeadlineWhileHiddenWebViewDoesNot() = runBlocking {
        val observed = mutableMapOf<String, FakeTransport>()
        var interactivePausedDuringRun = false
        var hiddenPausedDuringRun = true
        var messagePausedDuringShow = false

        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                enforceWebViewPermissions = false,
                extensionWebViewRunner = { extId, task ->
                    val paused = observed.getValue(extId).pauseDepth > 0
                    if (task.interactive) {
                        interactivePausedDuringRun = paused
                    } else {
                        hiddenPausedDuringRun = paused
                    }
                    WebViewResult(finalUrl = task.url)
                },
                messageSink = EchoMessageSink { extId, _, _ ->
                    messagePausedDuringShow = observed.getValue(extId).pauseDepth > 0
                    true
                },
                wasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
                    val dispatcher = services.createServiceDispatcher(extensionId)
                    val transport = FakeTransport(extensionId, dispatcher)
                    observed[extensionId] = transport
                    loadWasmtimeExtensionWithTransport(
                        transport = transport,
                        closeHostServices = { dispatcher.closeAsync() },
                        proxyFactory = ::EchoWasmBridgeWasmtimeProxy,
                    )
                },
            ),
        )
        try {
            val archive = testArchive(id = "ext_a", name = "Ext A")
            manager.loadPackage(archive, startImmediately = false)
            val transport = observed.getValue("ext_a")

            val interactiveResp = transport.sendHostCallback(
                EchoHostCallbackRequest.WebViewRun(
                    WebViewTask(url = "https://example.com/login", interactive = true),
                ),
            )
            assertTrue(interactiveResp.ok)
            assertTrue(interactivePausedDuringRun, "interactive WebView must pause Wasm execution deadline")
            assertEquals(0, transport.pauseDepth, "deadline must resume after interactive WebView completes")
            assertEquals(1, transport.totalPauses)

            val hiddenResp = transport.sendHostCallback(
                EchoHostCallbackRequest.WebViewRun(
                    WebViewTask(url = "https://example.com/hidden", interactive = false),
                ),
            )
            assertTrue(hiddenResp.ok)
            assertFalse(hiddenPausedDuringRun, "non-interactive WebView must keep Wasm execution deadline active")
            assertEquals(0, transport.pauseDepth)
            assertEquals(1, transport.totalPauses)

            val msgResp = transport.sendHostCallback(
                EchoHostCallbackRequest.MessageShow(text = "Check this", actionLabel = "Open"),
            )
            assertTrue(msgResp.ok)
            assertTrue(messagePausedDuringShow, "interactive message prompt must pause Wasm execution deadline")
            assertEquals(0, transport.pauseDepth)
            assertEquals(2, transport.totalPauses)
        } finally {
            manager.closeAsync()
        }
    }

    @Test
    fun crossExtensionInteractiveWebViewPausesBothCallerAndTargetDeadlines() = runBlocking {
        val observed = mutableMapOf<String, FakeTransport>()
        var callerPaused = false
        var targetPaused = false

        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                enforceWebViewPermissions = false,
                extensionWebViewRunner = { _, task ->
                    callerPaused = observed.getValue("ext_caller").pauseDepth > 0
                    targetPaused = observed.getValue("ext_target").pauseDepth > 0
                    WebViewResult(finalUrl = task.url)
                },
                wasmExtensionLoader = createFakeLoader(observed) { extensionId, fake ->
                    if (extensionId == "ext_target") {
                        val res = fake.sendHostCallback(
                            EchoHostCallbackRequest.WebViewRun(
                                WebViewTask(url = "https://example.com/challenge", interactive = true),
                            ),
                        )
                        assertTrue(res.ok)
                    }
                    encodeWire(WireEnvelope(ok = true, data = ByteArray(0)))
                },
            ),
        )
        try {
            manager.loadPackage(
                testArchive(
                    id = "ext_caller",
                    name = "Caller",
                    allowCrossExt = true,
                ),
                startImmediately = false,
            )
            manager.loadPackage(
                testArchive(id = "ext_target", name = "Target"),
                startImmediately = false,
            )

            val caller = observed.getValue("ext_caller")
            val target = observed.getValue("ext_target")
            val extInvokeResp = caller.sendHostCallback(
                EchoHostCallbackRequest.ExtInvoke(
                    extensionId = "ext_target",
                    request = encodeWireRequest(EchoWireRequest.OnStart),
                ),
            )
            assertTrue(extInvokeResp.ok)
            assertTrue(callerPaused, "upstream cross-extension caller deadline must also pause")
            assertTrue(targetPaused, "target extension deadline must pause")
            assertEquals(0, caller.pauseDepth)
            assertEquals(0, target.pauseDepth)
        } finally {
            manager.closeAsync()
        }
    }

    private fun createFakeLoader(
        observed: MutableMap<String, FakeTransport>,
        onWireInvoke: (suspend (String, FakeTransport) -> ByteArray)? = null,
    ): EchoWasmExtensionLoader = EchoWasmExtensionLoader { extensionId, _, _, services, _ ->
        val dispatcher = services.createServiceDispatcher(extensionId)
        val transport = FakeTransport(
            extensionId = extensionId,
            dispatcher = dispatcher,
            onWireInvoke = onWireInvoke?.let { handler -> { fake -> handler(extensionId, fake) } },
        )
        observed[extensionId] = transport
        loadWasmtimeExtensionWithTransport(
            transport = transport,
            closeHostServices = { dispatcher.closeAsync() },
            proxyFactory = ::EchoWasmBridgeWasmtimeProxy,
        )
    }

    private fun testArchive(
        id: String,
        name: String,
        allowCrossExt: Boolean = false,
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
                    name = name,
                    permissions = EchoExtensionPermissions(
                        webView = listOf("https://example.com/*"),
                        extensions = EchoCrossExtensionPermission(
                            enabled = allowCrossExt,
                        ),
                    ),
                ),
            ),
        ),
        wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00),
        entries = emptyMap(),
    )

    private class FakeTransport(
        private val extensionId: String,
        private val dispatcher: WasmtimeHostServiceDispatcher,
        private val onWireInvoke: (suspend (FakeTransport) -> ByteArray)? = null,
    ) : WasmtimeExtensionTransport {
        var hostCallbackHandle: Long = -1L
            private set
        var pauseDepth: Int = 0
            private set
        var totalPauses: Int = 0
            private set

        override suspend fun invoke(methodId: Int, arguments: ByteArray): ByteArray = when (methodId) {
            ON_LOAD_METHOD_ID, ON_UNLOAD_METHOD_ID -> ByteArray(0)
            HANDSHAKE_METHOD_ID -> {
                val req = decodeWire<WireHandshakeRequest>(arguments)
                hostCallbackHandle = requireNotNull(req.hostCallbackHandle)
                encodeWire(
                    WireHandshakeResponse(
                        protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                        registeredIds = setOf(extensionId),
                        activeExtensionId = extensionId,
                        capabilities = emptySet(),
                    ),
                )
            }
            INVOKE_METHOD_ID -> onWireInvoke?.invoke(this)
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
                WasmtimeHttpRequest(
                    method = "RESOURCE_INVOKE",
                    url = "wasmtime://host-resource",
                    headers = listOf(
                        WasmtimeHttpHeader("X-Wasmtime-Host-Resource-Handle", hostCallbackHandle.toString()),
                        WasmtimeHttpHeader(
                            "X-Wasmtime-Host-Resource-Operation",
                            WasmtimeRemoteResourceOperation.CALL.toString(),
                        ),
                    ),
                    body = encodeWire(request),
                ),
            )
            assertEquals(200, response.statusCode, "Host callback HTTP status must be 200")
            return decodeWire(response.body)
        }
    }
}

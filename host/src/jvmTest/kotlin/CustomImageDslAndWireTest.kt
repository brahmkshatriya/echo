@file:OptIn(ExperimentalSerializationApi::class)

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.dsl.EchoDslException
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.ExtensionDefinition
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.protocol.EchoBridgeDispatcher
import dev.brahmkshatriya.echo.protocol.EchoCbor
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeResponse
import dev.brahmkshatriya.echo.protocol.decodeEnvelope
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.echo.protocol.encodeWireRequest
import io.ktor.client.HttpClient
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray

class CustomImageDslAndWireTest {

    @Test
    fun customImageDslCborWireDispatchAndRecursionGuardWork() = runBlocking {
        val rawPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        var recursiveCalls = 0
        val def = buildCustomImageTestExtension(rawPng) { recursiveCalls++ }
        val instance = def.instantiate(stubHostServices())
        assertTrue(Capability.CustomImage in instance.capabilities)

        // Direct runtime call must drop recursive ImageSource.Custom results instead of looping.
        assertNull(instance.loadImage("artist:self-loop"))
        assertNull(instance.loadImage("artist:chained-loop"))
        assertEquals(2, recursiveCalls)

        val customRef: ImageSource = ImageSource.Custom(id = "artist:bytes", crop = true)
        val roundTripped = EchoCbor.decodeFromByteArray<ImageSource>(EchoCbor.encodeToByteArray(customRef))
        assertEquals(customRef, roundTripped)

        val bundle = object : EchoBundle {
            override fun registeredIds(): Set<String> = setOf("ext")
            override fun create(id: String): ExtensionDefinition? = if (id == "ext") def else null
        }
        val dispatcher = EchoBridgeDispatcher(
            bundle = bundle,
            servicesFactory = { req -> stubHostServices(req.info) },
        )
        val hsRaw = dispatcher.handshake(
            encodeWire(WireHandshakeRequest(info = defaultExtensionInfo())),
        )
        val hs = decodeWire<WireHandshakeResponse>(hsRaw)
        assertTrue(Capability.CustomImage in hs.capabilities)

        val decodedBytes = dispatcher.invoke(
            encodeWireRequest(EchoWireRequest.LoadImage("artist:bytes")),
        ).decodeEnvelope<ImageSource?>()
        assertTrue(decodedBytes is ImageSource.Bytes)
        assertContentEquals(rawPng, decodedBytes.data)
        assertEquals("image/png", decodedBytes.mimeType)
        assertTrue(decodedBytes.crop)

        val decodedUrl = dispatcher.invoke(
            encodeWireRequest(EchoWireRequest.LoadImage("artist:url")),
        ).decodeEnvelope<ImageSource?>()
        assertEquals(ImageSource.Url("https://cdn.example.com/artist.jpg", crop = true), decodedUrl)

        val decodedMissing = dispatcher.invoke(
            encodeWireRequest(EchoWireRequest.LoadImage("artist:missing")),
        ).decodeEnvelope<ImageSource?>()
        assertNull(decodedMissing)

        val decodedLoop = dispatcher.invoke(
            encodeWireRequest(EchoWireRequest.LoadImage("artist:self-loop")),
        ).decodeEnvelope<ImageSource?>()
        assertNull(decodedLoop)
    }

    @Test
    fun imagesBlockWithoutLoadFailsValidation() {
        val def = extension {
            images {
                // Intentionally missing load { ... }
            }
        }
        assertFailsWith<EchoDslException> {
            def.instantiate(stubHostServices())
        }
    }

    private fun buildCustomImageTestExtension(
        rawPng: ByteArray,
        onRecursiveHit: () -> Unit,
    ): ExtensionDefinition = extension {
        images {
            load { id -> resolveTestCustomImage(id, rawPng, onRecursiveHit) }
        }
    }

    private fun resolveTestCustomImage(
        id: String,
        rawPng: ByteArray,
        onRecursiveHit: () -> Unit,
    ): ImageSource? = when (id) {
        "artist:bytes" -> ImageSource.Bytes(data = rawPng, mimeType = "image/png", crop = true)
        "artist:url" -> ImageSource.Url("https://cdn.example.com/artist.jpg", crop = true)
        "artist:uri" -> ImageSource.Uri("file:///tmp/artist.jpg")
        "artist:self-loop" -> {
            onRecursiveHit()
            ImageSource.Custom("artist:self-loop")
        }
        "artist:chained-loop" -> {
            onRecursiveHit()
            ImageSource.Custom("artist:bytes")
        }
        else -> null
    }

    private fun defaultExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "ext",
        packageId = "com.example",
        name = "Ext",
        version = "1.0.0",
        echoVersion = "0.0.1",
        platform = PlatformKind.Linux,
        runtime = RuntimeTier.Wasm,
    )

    private fun stubHostServices(info: ExtensionInfo = defaultExtensionInfo()): EchoHostServices = EchoHostServices(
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
            override suspend fun run(task: WebViewTask): WebViewResult =
                WebViewResult(finalUrl = task.url)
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
}

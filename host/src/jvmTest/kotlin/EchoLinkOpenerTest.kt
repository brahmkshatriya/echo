package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoCredentials
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.canonicalizeLinkRules
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.protocol.EchoCbor
import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalSerializationApi::class)
@Suppress("UnnecessaryOptInAnnotation")
class EchoLinkOpenerTest {

    @Test
    fun linkRuleMatchingAndCanonicalizationWork() {
        val exactRule = EchoLinkRule("https", "open.spotify.com", "/track/")
        assertTrue(exactRule.matches("HTTPS://Open.Spotify.Com/track/abc123?si=foo"))
        assertTrue(exactRule.matches("https://open.spotify.com:443/track/abc123"))
        assertFalse(exactRule.matches("http://open.spotify.com/track/abc123"))
        assertFalse(exactRule.matches("https://open.spotify.com/album/abc123"))
        assertFalse(exactRule.matches("https://evilopen.spotify.com/track/abc123"))

        val wildcardRule = EchoLinkRule("https", "*.soundcloud.com")
        assertTrue(wildcardRule.matches("https://m.soundcloud.com/artist/song"))
        assertFalse(wildcardRule.matches("https://soundcloud.com/artist/song"))

        val customHostless = EchoLinkRule("soundcloud")
        assertTrue(customHostless.matches("soundcloud://tracks/12345"))
        assertTrue(customHostless.matches("soundcloud:tracks:12345"))
        assertFalse(customHostless.matches("https://soundcloud.com/tracks/12345"))

        val canonical = canonicalizeLinkRules(
            listOf(
                EchoLinkRule("ECHO", "open"), // reserved, stripped
                EchoLinkRule("https", "*"), // invalid http wildcard, stripped
                EchoLinkRule("HTTPS", "Example.COM", "album/"),
                EchoLinkRule("https", "example.com", "/album/"), // duplicate
                EchoLinkRule("custom", "host"),
            ),
        )
        assertEquals(
            listOf(
                EchoLinkRule("custom", "host", null),
                EchoLinkRule("https", "example.com", "/album/"),
            ),
            canonical,
        )
    }

    @Test
    fun manifestSerializationWithAndWithoutLinksIsBackwardsCompatible() {
        val json = Json { ignoreUnknownKeys = true }
        val legacyJson = """
            {
              "packageId": "com.example.ext",
              "version": "1.0.0",
              "versionCode": 1,
              "runtime": "wasm",
              "extensions": [
                { "id": "ext1", "name": "Ext 1" }
              ]
            }
        """.trimIndent()
        val legacyManifest = json.decodeFromString<EchoManifest>(legacyJson)
        assertEquals(emptyList(), legacyManifest.extensions.single().links)

        val rules = listOf(
            EchoLinkRule("https", "music.example.com", "/track/"),
            EchoLinkRule("examplemusic"),
        )
        val updated = legacyManifest.copy(
            extensions = listOf(EchoExtensionEntry(id = "ext1", name = "Ext 1", links = rules)),
        )
        val encoded = json.encodeToString(updated)
        val decoded = json.decodeFromString<EchoManifest>(encoded)
        assertEquals(rules, decoded.extensions.single().links)
    }

    @Test
    fun capabilityDeepLinkDslAndCborRoundTripWork() = runBlocking {
        val def = extension {
            links {
                resolve { url ->
                    when {
                        url.startsWith("https://example.com/track/") -> DeepLinkTarget.Media(
                            Track(id = url.substringAfterLast('/'), title = "Linked Track"),
                        )
                        url.startsWith("example://feed/") -> DeepLinkTarget.Feed(
                            FeedRef(id = url.substringAfterLast('/'), title = "Linked Feed"),
                        )
                        else -> null
                    }
                }
            }
        }
        val instance = def.instantiate(
            EchoHostServices(
                info = ExtensionInfo(
                    id = "ext",
                    packageId = "com.example",
                    name = "Ext",
                    version = "1.0.0",
                    echoVersion = "0.0.1",
                    platform = PlatformKind.Linux,
                    runtime = RuntimeTier.Wasm,
                ),
                http = HttpClient(),
                storage = object : EchoStorage {
                    override suspend fun readBytes(area: EchoStorage.StorageArea, path: String): ByteArray? = null
                    override suspend fun writeBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) = Unit
                    override suspend fun delete(area: EchoStorage.StorageArea, path: String): Boolean = false
                    override suspend fun list(area: EchoStorage.StorageArea, dir: String): List<String> = emptyList()
                },
                credentials = object : EchoCredentials {
                    override suspend fun get(key: String): String? = null
                    override suspend fun put(key: String, value: String) = Unit
                    override suspend fun remove(key: String) = Unit
                    override suspend fun bindHttpHeader(name: String, headerName: String, headerValue: String, allowedHosts: List<String>) = Unit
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
            ),
        )
        assertTrue(Capability.DeepLink in instance.capabilities)

        val resolvedMedia = instance.resolveLink("https://example.com/track/42")
        assertTrue(resolvedMedia is DeepLinkTarget.Media)
        assertEquals("42", resolvedMedia.item.id)
        assertNull(instance.resolveLink("https://other.com/track/42"))

        val targets: List<DeepLinkTarget> = listOf(
            resolvedMedia,
            DeepLinkTarget.Feed(FeedRef("f-1", "Charts")),
            DeepLinkTarget.Search("synthwave"),
        )
        for (target in targets) {
            val encoded = EchoCbor.encodeToByteArray(target)
            val decoded = EchoCbor.decodeFromByteArray<DeepLinkTarget>(encoded)
            assertEquals(target, decoded)
        }
    }
}

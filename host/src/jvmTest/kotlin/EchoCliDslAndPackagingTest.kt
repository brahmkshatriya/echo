package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.dsl.EchoCliSession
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
import dev.brahmkshatriya.echo.models.CliChoiceOption
import dev.brahmkshatriya.echo.models.CliCommandInput
import dev.brahmkshatriya.echo.models.CliCommandResult
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.protocol.EchoBridgeDispatcher
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeResponse
import dev.brahmkshatriya.echo.protocol.decodeEnvelope
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.echo.protocol.encodeWireRequest
import io.ktor.client.HttpClient
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EchoCliDslAndPackagingTest {
    @Test
    fun cliDslRegistersCapabilityAndExecutesInteractivePrompts() = runBlocking {
        val output = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val fakeCli = object : EchoCliSession {
            override suspend fun println(text: String) {
                output += text
            }

            override suspend fun error(text: String) {
                errors += text
            }

            override suspend fun prompt(label: String, default: String?, secret: Boolean): String =
                if (secret) "top-secret" else (default ?: "/music/library")

            override suspend fun confirm(message: String, default: Boolean): Boolean = true

            override suspend fun choose(title: String, options: List<CliChoiceOption>): String? =
                options.lastOrNull()?.id
        }

        val definition = extension {
            cli {
                command("add-folder", "Add a folder") {
                    alias("add")
                    arg("path", required = false)
                    option("mode", defaultValue = "fast")
                    flag("verbose", shortName = "v")
                    handle { args ->
                        val chosen = args.arg(0) ?: prompt("Path")
                        val picked = choose(
                            "Scope",
                            listOf(
                                CliChoiceOption("a", "First"),
                                CliChoiceOption("b", "Second"),
                            ),
                        )
                        val confirmed = confirm("Proceed?")
                        println("path=$chosen mode=${args.option("mode")} scope=$picked ok=$confirmed")
                        if (args.flag("verbose")) error("verbose-log")
                        CliCommandResult(exitCode = 0, message = "Done", dataJson = """{"path":"$chosen"}""")
                    }
                }
            }
        }

        val bundle = object : EchoBundle {
            override fun registeredIds(): Set<String> = setOf("test-cli")
            override fun create(id: String): ExtensionDefinition? = if (id == "test-cli") definition else null
        }

        val dispatcher = EchoBridgeDispatcher(
            bundle = bundle,
            servicesFactory = { req -> fakeHostServices(req.info, fakeCli) },
        )

        val hsRaw = dispatcher.handshake(
            encodeWire(
                WireHandshakeRequest(
                    info = ExtensionInfo(
                        id = "test-cli",
                        packageId = "dev.example.cli",
                        name = "Test CLI",
                        version = "1.0.0",
                        echoVersion = "0.1.0",
                        platform = PlatformKind.Linux,
                        runtime = RuntimeTier.Wasm,
                    ),
                ),
            ),
        )
        val hs = decodeWire<WireHandshakeResponse>(hsRaw)
        assertTrue(Capability.Cli in hs.capabilities)
        assertEquals(listOf("add-folder"), hs.cliCommands.map { it.name })
        assertEquals(listOf("add"), hs.cliCommands.single().aliases)

        val invokeRaw = dispatcher.invoke(
            encodeWireRequest(
                EchoWireRequest.CliInvoke(
                    CliCommandInput(
                        command = "add",
                        flags = setOf("verbose"),
                    ),
                ),
            ),
        )
        val result = invokeRaw.decodeEnvelope<CliCommandResult>()
        assertEquals(0, result.exitCode)
        assertEquals("Done", result.message)
        assertEquals("""{"path":"/music/library"}""", result.dataJson)
        assertEquals(listOf("path=/music/library mode=fast scope=b ok=true"), output)
        assertEquals(listOf("verbose-log"), errors)
    }

    @Test
    fun packagedOfflineAndKmplayerArchivesVerifyWhenPresent() {
        val repoRoot = File(System.getProperty("user.dir")).let { dir ->
            if (File(dir, "exts").isDirectory) dir else dir.parentFile
        }
        val offlineArchive = File(repoRoot, "exts/offline/build/echo/echo-offline-0.1.0.ewasm")
        if (offlineArchive.isFile) {
            val loaded = EchoPackageReader.read(offlineArchive.readBytes(), verifyChecksums = true)
            assertEquals("dev.brahmkshatriya.echo.builtin.offline", loaded.manifest.packageId)
            assertNotNull(loaded.manifest.artifacts.wasm)
            assertTrue(loaded.manifest.artifacts.drivers.isEmpty())
            val perms = loaded.manifest.extensions.single().permissions
            assertTrue(perms.files)
            assertTrue(!perms.nativeDriver)
        }

        val kmplayerArchive = File(repoRoot, "exts/kmplayer-wasm/build/echo/kmplayer-0.1.0.ewasm")
        if (kmplayerArchive.isFile) {
            val loaded = EchoPackageReader.read(kmplayerArchive.readBytes(), verifyChecksums = true)
            assertEquals("dev.brahmkshatriya.echo.kmplayer", loaded.manifest.packageId)
            assertNotNull(loaded.manifest.artifacts.wasm)
            assertTrue(loaded.manifest.artifacts.drivers.containsKey("linux-x64"))
        }
    }

    private fun fakeHostServices(
        info: ExtensionInfo,
        cliSession: EchoCliSession,
    ): EchoHostServices = EchoHostServices(
        info = info,
        http = HttpClient(),
        storage = object : EchoStorage {
            private val map = linkedMapOf<String, ByteArray>()
            override suspend fun readBytes(area: EchoStorage.StorageArea, path: String): ByteArray? = map["$area:$path"]
            override suspend fun writeBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) {
                map["$area:$path"] = bytes
            }
            override suspend fun delete(area: EchoStorage.StorageArea, path: String): Boolean =
                map.remove("$area:$path") != null
            override suspend fun list(area: EchoStorage.StorageArea, dir: String): List<String> = emptyList()
        },
        messages = object : EchoMessages {
            override suspend fun show(text: String) = Unit
            override suspend fun show(text: String, actionLabel: String, onAction: suspend () -> Unit) = Unit
        },
        webView = object : EchoWebView {
            override suspend fun run(task: WebViewTask): WebViewResult = WebViewResult(finalUrl = task.url)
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
        cliSession = cliSession,
    )
}

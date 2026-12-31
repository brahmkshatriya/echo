package dev.brahmkshatriya.echo.host

import com.sun.net.httpserver.HttpServer
import dev.brahmkshatriya.kmpstorage.InMemoryKmpStorage
import dev.brahmkshatriya.kmpstorage.createDirectoryKmpStorage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EchoRuntimePackTest {

    private fun fakeWasmBytes(seed: String): ByteArray =
        byteArrayOf(0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00) + seed.encodeToByteArray()

    private fun buildRuntimeZip(manifestText: String, modules: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("runtime.tsv"))
            zip.write(manifestText.encodeToByteArray())
            zip.closeEntry()
            for ([name, bytes] in modules) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun fakeBundledSource(
        manifestText: String,
        modules: Map<String, ByteArray>,
    ): EchoBundledRuntimeSource = object : EchoBundledRuntimeSource {
        override suspend fun readManifestText(): String = manifestText
        override suspend fun readModuleBytes(fileName: String): ByteArray = modules.getValue(fileName)
    }

    @Test
    fun `computeEchoRuntimeId is deterministic and sensitive to module bytes`() {
        val manifest = "mod-a\tmod-a.wasm\nmod-b\tmod-b.wasm\n"
        val modulesV1 = mapOf(
            "mod-a.wasm" to fakeWasmBytes("a-v1"),
            "mod-b.wasm" to fakeWasmBytes("b-v1"),
        )
        val modulesV2 = mapOf(
            "mod-a.wasm" to fakeWasmBytes("a-v1"),
            "mod-b.wasm" to fakeWasmBytes("b-v2"),
        )

        val id1 = computeEchoRuntimeIdSync(manifest) { modulesV1.getValue(it) }
        val id1Again = computeEchoRuntimeIdSync(manifest) { modulesV1.getValue(it) }
        val id2 = computeEchoRuntimeIdSync(manifest) { modulesV2.getValue(it) }

        assertEquals(id1, id1Again)
        assertTrue(isValidEchoRuntimeId(id1))
        assertNotEquals(id1, id2)
    }

    @Test
    fun `snapshotted bundled runtime survives app update offline`() = runBlocking {
        val tempRoot = Files.createTempDirectory("echo-runtime-pack-test").toFile()
        try {
            val storage = createDirectoryKmpStorage("echo-test", tempRoot.absolutePath)
            val manifestV1 = "echo-lib\techo-lib.wasm\n"
            val modulesV1 = mapOf("echo-lib.wasm" to fakeWasmBytes("lib-v1"))
            val idV1 = computeEchoRuntimeIdSync(manifestV1) { modulesV1.getValue(it) }

            val repoAppV1 = EchoRuntimeRepository(
                storage = storage,
                bundledSourceProvider = { fakeBundledSource(manifestV1, modulesV1) },
                indexUrl = "",
                releasesBaseUrl = "http://127.0.0.1:1/unreachable",
            )
            assertEquals(idV1, repoAppV1.snapshotBundledRuntimeToStorage())
            assertTrue(repoAppV1.hasLocalPack(idV1))

            // Simulate app update: bundled runtime is now v2, offline (unreachable cloud URL).
            val manifestV2 = "echo-lib\techo-lib.wasm\n"
            val modulesV2 = mapOf("echo-lib.wasm" to fakeWasmBytes("lib-v2"))
            val idV2 = computeEchoRuntimeIdSync(manifestV2) { modulesV2.getValue(it) }
            assertNotEquals(idV1, idV2)

            val repoAppV2 = EchoRuntimeRepository(
                storage = storage,
                bundledSourceProvider = { fakeBundledSource(manifestV2, modulesV2) },
                indexUrl = "",
                releasesBaseUrl = "http://127.0.0.1:1/unreachable",
            )

            // Old extension pinned to idV1 resolves offline from persistent storage!
            var downloadTriggered = false
            val resolvedOld = repoAppV2.resolveRuntimePack(idV1) { downloadTriggered = true }
            assertFalse(downloadTriggered)
            assertFalse(resolvedOld.isBundled)
            assertEquals(idV1, resolvedOld.runtimeId)
            val dir = assertNotNull(resolvedOld.onDiskDirectory)
            assertTrue(File(dir, "runtime.tsv").isFile)
            assertTrue(File(dir, "echo-lib.wasm").isFile)

            // New extension pinned to idV2 (or null) resolves to the bundled runtime.
            val resolvedNew = repoAppV2.resolveRuntimePack(idV2)
            assertTrue(resolvedNew.isBundled)
            assertEquals(idV2, resolvedNew.runtimeId)

            // Pruning with empty references removes idV1 while keeping bundled idV2 if snapshotted.
            assertEquals(1, repoAppV2.pruneUnusedRuntimes(emptySet()))
            assertFalse(repoAppV2.hasLocalPack(idV1))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `downloads missing runtime from index and verifies sha256 and recomputed runtimeId`() = runBlocking {
        val manifestOld = "echo-lib\techo-lib.wasm\n"
        val modulesOld = mapOf("echo-lib.wasm" to fakeWasmBytes("lib-cloud-old"))
        val idOld = computeEchoRuntimeIdSync(manifestOld) { modulesOld.getValue(it) }
        val validZip = buildRuntimeZip(manifestOld, modulesOld)
        val validZipSha = sha256Hex(validZip)

        val tamperedModules = mapOf("echo-lib.wasm" to fakeWasmBytes("lib-tampered"))
        val tamperedZip = buildRuntimeZip(manifestOld, tamperedModules)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"

        val validIndex = EchoRuntimeIndex(
            runtimes = mapOf(
                idOld to EchoRuntimeIndexEntry(
                    runtimeId = idOld,
                    downloadUrl = "$baseUrl/packs/echo-runtime-$idOld.zip",
                    sha256 = validZipSha,
                ),
            ),
        )
        server.createContext("/index.json") { ex ->
            val body = Json.encodeToString(validIndex).encodeToByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/packs/echo-runtime-$idOld.zip") { ex ->
            ex.sendResponseHeaders(200, validZip.size.toLong())
            ex.responseBody.use { it.write(validZip) }
        }
        // Fallback release endpoint serving tampered bytes with matching HTTP 200 (must fail content hash).
        server.createContext("/releases/$idOld/echo-runtime-$idOld.zip") { ex ->
            ex.sendResponseHeaders(200, tamperedZip.size.toLong())
            ex.responseBody.use { it.write(tamperedZip) }
        }
        server.start()

        try {
            val bundledManifest = "echo-lib\techo-lib.wasm\n"
            val bundledModules = mapOf("echo-lib.wasm" to fakeWasmBytes("lib-latest"))

            // 1. Happy path via index.json + SHA-256 verification.
            val storageOk = InMemoryKmpStorage("echo-cloud-ok")
            val repoOk = EchoRuntimeRepository(
                storage = storageOk,
                bundledSourceProvider = { fakeBundledSource(bundledManifest, bundledModules) },
                indexUrl = "$baseUrl/index.json",
                releasesBaseUrl = "$baseUrl/releases",
            )
            var downloadedId: String? = null
            val resolved = repoOk.resolveRuntimePack(idOld) { downloadedId = it }
            assertEquals(idOld, downloadedId)
            assertEquals(idOld, resolved.runtimeId)
            assertFalse(resolved.isBundled)
            assertTrue(repoOk.hasLocalPack(idOld))

            // Second lookup hits local cache without downloading again.
            var downloadedAgain = false
            repoOk.resolveRuntimePack(idOld) { downloadedAgain = true }
            assertFalse(downloadedAgain)

            // 2. Fallback to releases URL with tampered module content must throw EchoPackageIntegrityException.
            val storageBad = InMemoryKmpStorage("echo-cloud-bad")
            val repoBad = EchoRuntimeRepository(
                storage = storageBad,
                bundledSourceProvider = { fakeBundledSource(bundledManifest, bundledModules) },
                indexUrl = "$baseUrl/missing-index.json",
                releasesBaseUrl = "$baseUrl/releases",
            )
            assertFailsWith<EchoPackageIntegrityException> {
                repoBad.resolveRuntimePack(idOld)
            }
            assertFalse(repoBad.hasLocalPack(idOld))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `falls back across index and download mirrors when primary fails or is tampered`() = runBlocking {
        val manifestOld = "echo-lib\techo-lib.wasm\n"
        val modulesOld = mapOf("echo-lib.wasm" to fakeWasmBytes("lib-mirror-fallback"))
        val idOld = computeEchoRuntimeIdSync(manifestOld) { modulesOld.getValue(it) }
        val validZip = buildRuntimeZip(manifestOld, modulesOld)
        val validZipSha = sha256Hex(validZip)
        val tamperedZip = buildRuntimeZip(manifestOld, mapOf("echo-lib.wasm" to fakeWasmBytes("lib-corrupt")))

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"

        val indexWithMirrors = EchoRuntimeIndex(
            runtimes = mapOf(
                idOld to EchoRuntimeIndexEntry(
                    runtimeId = idOld,
                    downloadUrl = "$baseUrl/down-primary/echo-runtime-$idOld.zip",
                    mirrorUrls = listOf(
                        "$baseUrl/tampered-mirror/echo-runtime-$idOld.zip",
                        "$baseUrl/healthy-mirror/echo-runtime-$idOld.zip",
                    ),
                    sha256 = validZipSha,
                ),
            ),
        )
        server.createContext("/down-index.json") { ex ->
            ex.sendResponseHeaders(503, -1)
            ex.close()
        }
        server.createContext("/mirror-index.json") { ex ->
            val body = Json.encodeToString(indexWithMirrors).encodeToByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/down-primary/echo-runtime-$idOld.zip") { ex ->
            ex.sendResponseHeaders(503, -1)
            ex.close()
        }
        server.createContext("/tampered-mirror/echo-runtime-$idOld.zip") { ex ->
            ex.sendResponseHeaders(200, tamperedZip.size.toLong())
            ex.responseBody.use { it.write(tamperedZip) }
        }
        server.createContext("/healthy-mirror/echo-runtime-$idOld.zip") { ex ->
            ex.sendResponseHeaders(200, validZip.size.toLong())
            ex.responseBody.use { it.write(validZip) }
        }
        server.start()

        try {
            val bundledManifest = "echo-lib\techo-lib.wasm\n"
            val bundledModules = mapOf("echo-lib.wasm" to fakeWasmBytes("lib-latest"))
            val storage = InMemoryKmpStorage("echo-mirror-fallback")
            val repo = EchoRuntimeRepository(
                storage = storage,
                bundledSourceProvider = { fakeBundledSource(bundledManifest, bundledModules) },
                indexUrl = "$baseUrl/down-index.json",
                releasesBaseUrl = "$baseUrl/unused-releases",
                indexMirrorUrls = listOf("$baseUrl/mirror-index.json"),
                cdnBaseUrl = null,
            )

            val resolved = repo.resolveRuntimePack(idOld)
            assertEquals(idOld, resolved.runtimeId)
            assertFalse(resolved.isBundled)
            assertTrue(repo.hasLocalPack(idOld))
        } finally {
            server.stop(0)
        }
    }
}

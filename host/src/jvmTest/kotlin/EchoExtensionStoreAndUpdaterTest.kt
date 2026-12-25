package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.manifest.EchoArtifactEntry
import dev.brahmkshatriya.echo.manifest.EchoArtifacts
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EchoExtensionStoreAndUpdaterTest {

    private val json = Json { encodeDefaults = true }

    private fun buildTestWasmPackage(
        id: String,
        packageId: String,
        version: String,
        versionCode: Int,
        updateUrl: String? = null,
    ): ByteArray {
        val wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00)
        val sha = sha256Hex(wasmBytes)
        val manifest = EchoManifest(
            packageId = packageId,
            version = version,
            versionCode = versionCode,
            runtime = EchoRuntimeKind.Wasm,
            updateUrl = updateUrl,
            artifacts = EchoArtifacts(
                wasm = EchoArtifactEntry(
                    path = "artifacts/extension.wasm",
                    sha256 = sha,
                ),
            ),
            extensions = listOf(
                EchoExtensionEntry(
                    id = id,
                    name = id.replaceFirstChar(Char::uppercaseChar),
                    description = "Test extension $id",
                ),
            ),
        )
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(manifest).encodeToByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("artifacts/extension.wasm"))
            zos.write(wasmBytes)
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    @Test
    fun normalizeInstallSourceInputSupportsShortcodesAndUrls() {
        assertEquals("https://is.gd/abc123", normalizeInstallSourceInput("abc123"))
        assertEquals("https://is.gd/my_Store-1", normalizeInstallSourceInput("is.gd/my_Store-1"))
        assertEquals("https://github.com/owner/repo", normalizeInstallSourceInput("owner/repo"))
        assertEquals("https://github.com/owner/repo", normalizeInstallSourceInput("gh:owner/repo"))
        assertEquals("https://gitlab.com/group/project", normalizeInstallSourceInput("gl:group/project"))
        assertEquals("https://example.com/store.json", normalizeInstallSourceInput("https://example.com/store.json"))
    }

    @Test
    fun parseSimpleExtensionStoreJsonAndCheckStoreOnlyUpdate() {
        val storeJson = """
            {
              "name": "Community Store",
              "description": "Community extensions",
              "extensions": [
                {
                  "id": "soundcloud",
                  "packageId": "dev.example.soundcloud",
                  "name": "SoundCloud",
                  "description": "Stream tracks",
                  "version": "2.1.0",
                  "versionCode": 210,
                  "category": "content",
                  "tags": ["music"],
                  "downloadUrl": "https://example.com/soundcloud-2.1.0.ewasm",
                  "repoUrl": "https://github.com/example/soundcloud"
                }
              ]
            }
        """.trimIndent()

        val parsed = parseExtensionStoreJson(
            rawJson = storeJson,
            storeUrl = "https://example.com/store.json",
            preferredNativeFormats = listOf(EchoPackageFormat.Linux),
        )
        assertNotNull(parsed)
        assertEquals("Community Store", parsed.name)
        assertEquals(1, parsed.entries.size)
        val entry = parsed.entries.single()
        assertEquals("dev.example.soundcloud", entry.packageId)
        assertEquals("2.1.0", entry.version)
        assertEquals(210, entry.versionCode)
        assertEquals("content", entry.category)
        assertEquals("https://example.com/soundcloud-2.1.0.ewasm", entry.downloadUrl)

        val updater = EchoExtensionUpdater(preferredNativeFormats = listOf(EchoPackageFormat.Linux))
        val olderManifest = EchoManifest(
            packageId = "dev.example.soundcloud",
            version = "2.0.0",
            versionCode = 200,
            runtime = EchoRuntimeKind.Wasm,
            updateUrl = "https://invalid.example.invalid/should-not-be-called",
            extensions = listOf(EchoExtensionEntry(id = "soundcloud", name = "SoundCloud")),
        )
        val availableUpdate = updater.checkForStoreUpdate(olderManifest, parsed)
        assertNotNull(availableUpdate)
        assertEquals("2.1.0", availableUpdate.latestVersion)
        assertEquals(EchoUpdateProvider.Catalog, availableUpdate.provider)
        assertEquals("https://example.com/soundcloud-2.1.0.ewasm", availableUpdate.downloadUrl)

        val sameVersionManifest = olderManifest.copy(version = "2.1.0", versionCode = 210)
        assertNull(updater.checkForStoreUpdate(sameVersionManifest, parsed))
    }

    @Test
    fun rejectsBareArrayStoreFormat() {
        val arrayJson = """
            [
              {
                "id": "lrclib",
                "name": "LRCLIB",
                "version": "1.0.0",
                "downloadUrl": "https://example.com/lrclib-1.0.0.ewasm"
              }
            ]
        """.trimIndent()
        assertNull(parseExtensionStoreJson(arrayJson, "https://example.com/list.json"))
    }

    @Test
    fun inspectPackageOrZipExtractsSingleAndBundledPackages() {
        val pkgA = buildTestWasmPackage("alpha", "dev.example.alpha", "1.0.0", 100)
        val pkgB = buildTestWasmPackage("beta", "dev.example.beta", "1.2.0", 120)

        val single = EchoPackageReader.inspectPackageOrZip("alpha.bin", pkgA)
        assertEquals(1, single.size)
        assertEquals("dev.example.alpha", single.single().archive.manifest.packageId)

        val bundleBaos = ByteArrayOutputStream()
        ZipOutputStream(bundleBaos).use { zos ->
            zos.putNextEntry(ZipEntry("alpha-1.0.0.ewasm"))
            zos.write(pkgA)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("nested/beta-1.2.0.ewasm"))
            zos.write(pkgB)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("README.txt"))
            zos.write("ignored".encodeToByteArray())
            zos.closeEntry()
        }

        val bundle = EchoPackageReader.inspectPackageOrZip("extensions-bundle.zip", bundleBaos.toByteArray())
        assertEquals(2, bundle.size)
        assertTrue(bundle.any { it.archive.manifest.packageId == "dev.example.alpha" })
        assertTrue(bundle.any { it.archive.manifest.packageId == "dev.example.beta" })
    }

    @Test
    fun parseStoreAdultContentAndPreserveFromPackageManifest() {
        val storeJson = """
            {
              "name": "Content Rated Store",
              "extensions": [
                {
                  "id": "safe_ext",
                  "name": "Safe",
                  "version": "1.0.0",
                  "downloadUrl": "https://example.com/safe-1.0.0.ewasm"
                },
                {
                  "id": "explicit_no",
                  "name": "Explicit No",
                  "version": "1.0.0",
                  "adultContent": "no",
                  "downloadUrl": "https://example.com/no-1.0.0.ewasm"
                },
                {
                  "id": "mixed_ext",
                  "name": "Mixed",
                  "version": "1.0.0",
                  "adultContent": "maybe",
                  "downloadUrl": "https://example.com/mixed-1.0.0.ewasm"
                },
                {
                  "id": "nsfw_ext",
                  "name": "Adult Only",
                  "version": "1.0.0",
                  "adultContent": "yes",
                  "downloadUrl": "https://example.com/adult-1.0.0.ewasm"
                }
              ]
            }
        """.trimIndent()

        val parsed = parseExtensionStoreJson(
            rawJson = storeJson,
            storeUrl = "https://example.com/store.json",
        )
        assertNotNull(parsed)
        assertEquals(4, parsed.entries.size)
        val byId = parsed.entries.associateBy { it.id }
        assertEquals(EchoAdultContent.No, byId["safe_ext"]?.adultContent)
        assertEquals(EchoAdultContent.No, byId["explicit_no"]?.adultContent)
        assertEquals(EchoAdultContent.Maybe, byId["mixed_ext"]?.adultContent)
        assertEquals(EchoAdultContent.Yes, byId["nsfw_ext"]?.adultContent)

        val wasmBytes = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00)
        val sha = sha256Hex(wasmBytes)
        val manifest = EchoManifest(
            packageId = "dev.example.multi",
            version = "1.0.0",
            versionCode = 100,
            runtime = EchoRuntimeKind.Wasm,
            artifacts = EchoArtifacts(
                wasm = EchoArtifactEntry(
                    path = "artifacts/extension.wasm",
                    sha256 = sha,
                ),
            ),
            extensions = listOf(
                EchoExtensionEntry(
                    id = "first",
                    name = "First",
                    adultContent = EchoAdultContent.Maybe,
                ),
                EchoExtensionEntry(
                    id = "second",
                    name = "Second",
                    adultContent = EchoAdultContent.Yes,
                ),
            ),
        )
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(manifest).encodeToByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("artifacts/extension.wasm"))
            zos.write(wasmBytes)
            zos.closeEntry()
        }

        val extracted = EchoPackageReader.inspectPackageOrZip("multi-1.0.0.ewasm", baos.toByteArray())
        assertEquals(1, extracted.size)
        val candidate = extracted.single().toExtensionCandidate()
        assertEquals(EchoAdultContent.Yes, candidate.adultContent)
    }
}

package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoDriverArtifact
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.PlatformKind
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.request
import io.ktor.client.statement.bodyAsBytes
import kotlinx.serialization.json.Json

internal const val MAX_ZIP_ENTRIES: Int = 4_096
internal const val MAX_ZIP_ENTRY_BYTES: Long = 128L * 1024L * 1024L
internal const val MAX_ZIP_TOTAL_BYTES: Long = 256L * 1024L * 1024L
private const val INITIAL_INFLATE_BUFFER_BYTES: Long = 65_536L

/**
 * Thrown when an Echo package fails cryptographic checksum or archive CRC-32 integrity verification.
 * Integrity failures are never swallowed by bundle inspection fallbacks.
 */
public class EchoPackageIntegrityException(message: String) : IllegalStateException(message)

public data class ExtractedEchoPackage(
    public val fileName: String,
    public val bytes: ByteArray,
    public val archive: EchoPackageArchive,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is ExtractedEchoPackage &&
                fileName == other.fileName &&
                bytes.contentEquals(other.bytes) &&
                archive == other.archive
            )

    override fun hashCode(): Int {
        var result = fileName.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + archive.hashCode()
        return result
    }
}

public data class EchoPackageArchive(
    public val manifest: EchoManifest,
    public val wasmBytes: ByteArray?,
    public val entries: Map<String, ByteArray>,
) {
    public fun readAsset(path: String): ByteArray? {
        val clean = normalizeArchiveEntryPath(path) ?: return null
        return entries[clean] ?: entries["assets/$clean"]
    }

    public fun readEntry(path: String): ByteArray? {
        val clean = normalizeArchiveEntryPath(path) ?: return null
        return entries[clean]
    }

    public fun driverArtifact(platformKeys: Iterable<String>): Pair<String, EchoDriverArtifact>? {
        for (key in platformKeys) {
            val artifact = manifest.artifacts.drivers[key] ?: continue
            val clean = normalizeArchiveEntryPath(artifact.path) ?: continue
            if (clean in entries) {
                return key to artifact
            }
        }
        return null
    }

    public fun driverFiles(artifact: EchoDriverArtifact): Map<String, ByteArray>? {
        val mainClean = normalizeArchiveEntryPath(artifact.path) ?: return null
        val mainBytes = entries[mainClean] ?: return null
        val out = linkedMapOf<String, ByteArray>()
        out[mainClean] = mainBytes
        for (extraPath in artifact.extraFiles.keys) {
            val clean = normalizeArchiveEntryPath(extraPath) ?: return null
            val bytes = entries[clean] ?: return null
            out[clean] = bytes
        }
        return out
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EchoPackageArchive &&
                manifest == other.manifest &&
                wasmBytes.contentEquals(other.wasmBytes) &&
                entries.keys == other.entries.keys &&
                entries.all { [k, v] -> v.contentEquals(other.entries[k]) }
            )

    override fun hashCode(): Int {
        var result = manifest.hashCode()
        result = 31 * result + (wasmBytes?.contentHashCode() ?: 0)
        result = 31 * result + entries.keys.hashCode()
        return result
    }
}

/**
 * Returns the primary driver platform key for the current host OS/architecture, used by
 * [EchoPackageReader.read] to skip inflating and hashing drivers for unrelated platforms.
 */
public fun currentPlatformDriverKey(): String? =
    currentDriverPlatformKeys().firstOrNull()
        ?: if (currentHostPlatform() == PlatformKind.IOS) "ios" else null

public object EchoPackageReader {
    private val json = Json { ignoreUnknownKeys = true }

    public fun read(
        zipBytes: ByteArray,
        verifyChecksums: Boolean = true,
        extractDrivers: Boolean = true,
        platformDriverKey: String? = currentPlatformDriverKey(),
    ): EchoPackageArchive {
        val cdEntries = parseZipCentralDirectory(zipBytes)
        val cdByPath = linkedMapOf<String, ZipCentralEntry>()
        for (cdEntry in cdEntries) {
            cdByPath[cdEntry.normalizedPath] = cdEntry
        }
        val manifestCd = cdByPath["manifest.json"]
            ?: error("Invalid Echo package: missing manifest.json")
        val manifestBytes = extractZipCentralEntry(zipBytes, manifestCd, MAX_ZIP_TOTAL_BYTES)
        val manifest = decodeAndValidateManifest(manifestBytes)

        val wasmEntry = manifest.artifacts.wasm
            ?: error("Invalid Wasm Echo package: manifest.artifacts.wasm is missing")
        val wasmPath = normalizeArchiveEntryPath(wasmEntry.path)
            ?: error("Invalid Wasm artifact path '${wasmEntry.path}'")

        val selectedDrivers = selectDriversForRead(manifest.artifacts.drivers, extractDrivers, platformDriverKey)
        val selectedDriverPaths = collectDriverPaths(selectedDrivers)
        val skippedDriverPaths = collectDriverPaths(manifest.artifacts.drivers) - selectedDriverPaths
        val restrictDriverPrefix = !extractDrivers || platformDriverKey != null

        val entries = linkedMapOf<String, ByteArray>()
        entries["manifest.json"] = manifestBytes
        var totalUncompressedBytes = manifestBytes.size.toLong()
        for ([path, cdEntry] in cdByPath) {
            if (path == "manifest.json") continue
            if (shouldSkipEntry(path, wasmPath, skippedDriverPaths, selectedDriverPaths, restrictDriverPrefix)) {
                continue
            }
            val remainingBudget = MAX_ZIP_TOTAL_BYTES - totalUncompressedBytes
            val extracted = extractZipCentralEntry(zipBytes, cdEntry, remainingBudget)
            totalUncompressedBytes += extracted.size.toLong()
            entries[path] = extracted
        }

        val wasmBytes = entries[wasmPath]
            ?: error("Invalid Echo package: missing artifact '$wasmPath'")
        if (verifyChecksums) {
            val actual = sha256Hex(wasmBytes)
            if (!actual.equals(wasmEntry.sha256, ignoreCase = true)) {
                throw EchoPackageIntegrityException(
                    "SHA-256 checksum mismatch for '$wasmPath': expected ${wasmEntry.sha256}, got $actual",
                )
            }
            verifyDriverArtifacts(selectedDrivers, entries)
        }
        return EchoPackageArchive(manifest = manifest, wasmBytes = wasmBytes, entries = entries)
    }

    /**
     * Reads an Echo package archive without inflating or hashing any native driver binaries.
     */
    public fun readWasmOnly(
        zipBytes: ByteArray,
        verifyChecksums: Boolean = true,
    ): EchoPackageArchive = read(
        zipBytes = zipBytes,
        verifyChecksums = verifyChecksums,
        extractDrivers = false,
    )

    /**
     * Reads and inflates only a single archive entry at [entryPath] without inflating any other
     * files in [zipBytes]. Returns `null` if [entryPath] is invalid or absent.
     */
    public fun readEntryBytes(zipBytes: ByteArray, entryPath: String): ByteArray? {
        val cleanPath = normalizeArchiveEntryPath(entryPath) ?: return null
        val cdEntries = parseZipCentralDirectory(zipBytes)
        val match = cdEntries.lastOrNull { it.normalizedPath == cleanPath } ?: return null
        return extractZipCentralEntry(zipBytes, match, MAX_ZIP_TOTAL_BYTES)
    }

    /**
     * Reads and validates only `manifest.json` from [zipBytes] without inflating Wasm or driver
     * artifacts.
     */
    public fun readManifest(zipBytes: ByteArray): EchoManifest {
        val manifestBytes = readEntryBytes(zipBytes, "manifest.json")
            ?: error("Invalid Echo package: missing manifest.json")
        return decodeAndValidateManifest(manifestBytes)
    }

    private fun decodeAndValidateManifest(manifestBytes: ByteArray): EchoManifest {
        val manifest = json.decodeFromString<EchoManifest>(manifestBytes.decodeToString())
        validateSafeExtensionIdentifier(manifest.packageId, "packageId")
        manifest.extensions.forEach { ext ->
            validateSafeExtensionIdentifier(ext.id, "extensionId")
        }
        return manifest
    }

    private fun selectDriversForRead(
        drivers: Map<String, EchoDriverArtifact>,
        extractDrivers: Boolean,
        platformDriverKey: String?,
    ): Map<String, EchoDriverArtifact> {
        if (!extractDrivers || drivers.isEmpty()) return emptyMap()
        if (platformDriverKey == null) return drivers
        val candidateKeys = resolveCandidateDriverKeys(platformDriverKey)
        val matchedKey = candidateKeys.firstOrNull { it in drivers } ?: return emptyMap()
        return mapOf(matchedKey to drivers.getValue(matchedKey))
    }

    private fun resolveCandidateDriverKeys(platformDriverKey: String): List<String> {
        if (platformDriverKey == currentPlatformDriverKey()) {
            val hostKeys = currentDriverPlatformKeys()
            if (hostKeys.isNotEmpty()) return hostKeys
        }
        val base = platformDriverKey.substringBefore('-')
        return if (base != platformDriverKey && base.isNotEmpty()) {
            listOf(platformDriverKey, base)
        } else {
            listOf(platformDriverKey)
        }
    }

    private fun collectDriverPaths(drivers: Map<String, EchoDriverArtifact>): Set<String> {
        if (drivers.isEmpty()) return emptySet()
        val out = linkedSetOf<String>()
        for (driver in drivers.values) {
            normalizeArchiveEntryPath(driver.path)?.let { out += it }
            for (extraPath in driver.extraFiles.keys) {
                normalizeArchiveEntryPath(extraPath)?.let { out += it }
            }
        }
        return out
    }

    private fun shouldSkipEntry(
        path: String,
        wasmPath: String,
        skippedDriverPaths: Set<String>,
        selectedDriverPaths: Set<String>,
        restrictDriverPrefix: Boolean,
    ): Boolean {
        if (path == wasmPath || path in selectedDriverPaths) return false
        return path in skippedDriverPaths || (restrictDriverPrefix && path.startsWith("artifacts/drivers/"))
    }

    private fun verifyDriverArtifacts(
        drivers: Map<String, EchoDriverArtifact>,
        entries: Map<String, ByteArray>,
    ) {
        for ([platformKey, driver] in drivers) {
            verifyDriverEntry(platformKey, driver.path, driver.sha256, entries)
            for ([extraPath, extraSha] in driver.extraFiles) {
                verifyDriverEntry(platformKey, extraPath, extraSha, entries)
            }
        }
    }

    private fun verifyDriverEntry(
        platformKey: String,
        rawPath: String,
        expectedSha256: String,
        entries: Map<String, ByteArray>,
    ) {
        val cleanPath = normalizeArchiveEntryPath(rawPath)
            ?: error("Invalid driver artifact path '$rawPath' for platform '$platformKey'")
        val bytes = entries[cleanPath]
            ?: error("Invalid Echo package: missing driver artifact '$cleanPath' for platform '$platformKey'")
        val actual = sha256Hex(bytes)
        if (!actual.equals(expectedSha256, ignoreCase = true)) {
            throw EchoPackageIntegrityException(
                "SHA-256 checksum mismatch for driver '$cleanPath': expected $expectedSha256, got $actual",
            )
        }
    }

    /**
     * Reads [bytes] either directly as a single `.ewasm` package archive or as a `.zip` bundle
     * containing one or more `.ewasm` extension packages.
     */
    public fun inspectPackageOrZip(
        fileName: String,
        bytes: ByteArray,
        verifyChecksums: Boolean = true,
        extractDrivers: Boolean = true,
        platformDriverKey: String? = currentPlatformDriverKey(),
    ): List<ExtractedEchoPackage> {
        val direct = readOrNullPreservingIntegrity(bytes, verifyChecksums, extractDrivers, platformDriverKey)
        if (direct != null) {
            return listOf(ExtractedEchoPackage(fileName = fileName, bytes = bytes, archive = direct))
        }

        if (!isZipArchiveBytes(bytes)) {
            error("Not a valid Echo extension package or ZIP bundle: $fileName")
        }

        val bundleEntries = readZipArchiveEntries(bytes) { entryPath ->
            !entryPath.startsWith("__MACOSX/", ignoreCase = true) &&
                !entryPath.substringAfterLast('/').startsWith("._")
        }
        val extracted = mutableListOf<ExtractedEchoPackage>()
        for ([entryPath, entryBytes] in bundleEntries) {
            val candidate = inspectBundleEntry(
                entryPath = entryPath,
                entryBytes = entryBytes,
                fallbackFileName = fileName,
                verifyChecksums = verifyChecksums,
                extractDrivers = extractDrivers,
                platformDriverKey = platformDriverKey,
            )
            if (candidate != null) {
                extracted += candidate
            }
        }
        if (extracted.isEmpty()) {
            error("No compatible Echo extension packages found in '$fileName'")
        }
        return extracted.distinctBy { it.archive.manifest.packageId }
    }

    private fun readOrNullPreservingIntegrity(
        bytes: ByteArray,
        verifyChecksums: Boolean,
        extractDrivers: Boolean,
        platformDriverKey: String?,
    ): EchoPackageArchive? = try {
        read(bytes, verifyChecksums, extractDrivers, platformDriverKey)
    } catch (integrity: EchoPackageIntegrityException) {
        throw integrity
    } catch (_: Throwable) {
        null
    }

    private fun inspectBundleEntry(
        entryPath: String,
        entryBytes: ByteArray,
        fallbackFileName: String,
        verifyChecksums: Boolean,
        extractDrivers: Boolean,
        platformDriverKey: String?,
    ): ExtractedEchoPackage? {
        if (entryPath.startsWith("__MACOSX/", ignoreCase = true)) return null
        val entryName = entryPath.substringAfterLast('/')
        if (entryName.startsWith("._")) return null
        val hasEchoExt = EchoPackageFormat.fromFileName(entryName) != null
        if (!hasEchoExt && !isZipArchiveBytes(entryBytes)) return null

        val archive = readOrNullPreservingIntegrity(
            bytes = entryBytes,
            verifyChecksums = verifyChecksums,
            extractDrivers = extractDrivers,
            platformDriverKey = platformDriverKey,
        ) ?: return null
        return ExtractedEchoPackage(
            fileName = entryName.ifBlank { fallbackFileName },
            bytes = entryBytes,
            archive = archive,
        )
    }
}

public fun isZipArchiveBytes(bytes: ByteArray): Boolean {
    if (bytes.size < 4) return false
    val b0 = bytes[0].toInt() and 0xff
    val b1 = bytes[1].toInt() and 0xff
    val b2 = bytes[2].toInt() and 0xff
    val b3 = bytes[3].toInt() and 0xff
    return b0 == 0x50 && b1 == 0x4b && ((b2 == 0x03 && b3 == 0x04) || (b2 == 0x05 && b3 == 0x06))
}

/** Downloads raw Echo package archive bytes from [url] using a default Ktor client. */
public suspend fun downloadEchoPackageBytes(url: String): ByteArray =
    downloadEchoPackageBytes(url, null)

/** Downloads raw Echo package archive bytes from [url] using Ktor [httpClient] (or a temporary client). */
public suspend fun downloadEchoPackageBytes(
    url: String,
    httpClient: HttpClient? = null,
): ByteArray {
    val ownsClient = httpClient == null
    val client = httpClient ?: HttpClient {
        expectSuccess = false
        followRedirects = true
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000L
            socketTimeoutMillis = 30_000L
            requestTimeoutMillis = 60_000L
        }
    }
    return try {
        val response = client.request(url)
        require(response.status.value in 200..299) {
            "Failed to download Echo package from $url: HTTP ${response.status.value}"
        }
        response.bodyAsBytes()
    } finally {
        if (ownsClient) client.close()
    }
}

internal fun normalizeArchiveEntryPath(rawPath: String): String? {
    val clean = rawPath.replace('\\', '/').trimStart('/')
    if (clean.isEmpty()) return null
    val segments = clean.split('/').filter(String::isNotEmpty)
    if (segments.isEmpty() || segments.any { it == "." || it == ".." }) return null
    return segments.joinToString("/")
}

private val SHA256_K: IntArray = intArrayOf(
    0x428a2f98, 0x71374491, -0x4a3f0431, -0x164a245b, 0x3956c25b, 0x59f111f1, -0x6dc07d5c, -0x54e3a12b,
    -0x27f85568, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, -0x7f214e02, -0x6423f959, -0x3e640e8c,
    -0x1b64963f, -0x1041b87a, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    -0x67c1aeae, -0x57ce3993, -0x4ffcd838, -0x40a68039, -0x391ff40d, -0x2a586eb9, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, -0x7e3d36d2, -0x6d8dd37b,
    -0x5d40175f, -0x57e599b5, -0x3db47490, -0x3893ae5d, -0x2e6d17e7, -0x2966f9dc, -0xbf1ca7b, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, -0x7b3787ec, -0x7338fdf8, -0x6f410006, -0x5baf9315, -0x41065c09, -0x398e870e,
)

/**
 * Computes lowercase hex SHA-256 over [input] by hashing 64-byte blocks in-place with a
 * fixed <= 128-byte padding tail buffer (avoiding duplicating large artifacts in memory).
 */
public fun sha256Hex(input: ByteArray): String {
    val state = intArrayOf(
        0x6a09e667, -0x4498517b, 0x3c6ef372, -0x5ab00ac6,
        0x510e527f, -0x64fa9774, 0x1f83d9ab, 0x5be0cd19,
    )
    val w = IntArray(64)
    val fullBytes = (input.size / 64) * 64
    var offset = 0
    while (offset < fullBytes) {
        sha256CompressBlock(input, offset, state, w)
        offset += 64
    }

    val rem = input.size - fullBytes
    val tailLen = if (rem + 9 <= 64) 64 else 128
    val tail = ByteArray(tailLen)
    if (rem > 0) {
        input.copyInto(tail, destinationOffset = 0, startIndex = fullBytes, endIndex = input.size)
    }
    tail[rem] = 0x80.toByte()
    val bitLength = input.size.toLong() * 8L
    for (i in 0 until 8) {
        tail[tailLen - 1 - i] = ((bitLength ushr (i * 8)) and 0xffL).toByte()
    }
    var tailOffset = 0
    while (tailOffset < tailLen) {
        sha256CompressBlock(tail, tailOffset, state, w)
        tailOffset += 64
    }

    val hex = "0123456789abcdef"
    return buildString(64) {
        for (word in state) {
            for (shift in 28 downTo 0 step 4) {
                append(hex[(word ushr shift) and 0xf])
            }
        }
    }
}

private fun sha256CompressBlock(src: ByteArray, offset: Int, state: IntArray, w: IntArray) {
    for (i in 0 until 16) {
        val base = offset + i * 4
        w[i] = ((src[base].toInt() and 0xff) shl 24) or
            ((src[base + 1].toInt() and 0xff) shl 16) or
            ((src[base + 2].toInt() and 0xff) shl 8) or
            (src[base + 3].toInt() and 0xff)
    }
    for (i in 16 until 64) {
        val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
        val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
        w[i] = w[i - 16] + s0 + w[i - 7] + s1
    }
    var a = state[0]
    var b = state[1]
    var c = state[2]
    var d = state[3]
    var e = state[4]
    var f = state[5]
    var g = state[6]
    var h = state[7]
    for (i in 0 until 64) {
        val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
        val ch = (e and f) xor (e.inv() and g)
        val temp1 = h + s1 + ch + SHA256_K[i] + w[i]
        val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
        val maj = (a and b) xor (a and c) xor (b and c)
        val temp2 = s0 + maj
        h = g
        g = f
        f = e
        e = d + temp1
        d = c
        c = b
        b = a
        a = temp1 + temp2
    }
    state[0] += a
    state[1] += b
    state[2] += c
    state[3] += d
    state[4] += e
    state[5] += f
    state[6] += g
    state[7] += h
}

private val CRC32_TABLE: IntArray = IntArray(256) { i ->
    var crc = i
    repeat(8) {
        crc = if ((crc and 1) != 0) {
            (crc ushr 1) xor -0x12477ce0 // 0xedb88320
        } else {
            crc ushr 1
        }
    }
    crc
}

internal fun crc32PureKotlin(data: ByteArray): Long {
    var crc = -1 // 0xffffffff
    for (byte in data) {
        val index = (crc xor (byte.toInt() and 0xff)) and 0xff
        crc = (crc ushr 8) xor CRC32_TABLE[index]
    }
    return (crc xor -1).toLong() and 0xffffffffL
}

internal data class ZipCentralEntry(
    val rawName: String,
    val normalizedPath: String,
    val method: Int,
    val expectedCrc: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localOffset: Long,
)

private fun zipU16(zip: ByteArray, pos: Int): Int =
    (zip[pos].toInt() and 0xff) or ((zip[pos + 1].toInt() and 0xff) shl 8)

private fun zipU32(zip: ByteArray, pos: Int): Long = (zip[pos].toLong() and 0xffL) or
    ((zip[pos + 1].toLong() and 0xffL) shl 8) or
    ((zip[pos + 2].toLong() and 0xffL) shl 16) or
    ((zip[pos + 3].toLong() and 0xffL) shl 24)

internal fun parseZipCentralDirectory(zip: ByteArray): List<ZipCentralEntry> {
    val zipSize = zip.size.toLong()
    require(zipSize >= 22L) { "ZIP archive too small" }
    val minEocd = maxOf(0, zip.size - 65_557)
    var eocdOffset = -1
    var cursor = zip.size - 22
    while (cursor >= minEocd) {
        val isSig = zip[cursor] == 0x50.toByte() && zip[cursor + 1] == 0x4b.toByte() &&
            zip[cursor + 2] == 0x05.toByte() && zip[cursor + 3] == 0x06.toByte()
        if (isSig && zipU16(zip, cursor + 20) == zip.size - (cursor + 22)) {
            eocdOffset = cursor
            break
        }
        cursor--
    }
    require(eocdOffset >= 0) { "ZIP end-of-central-directory signature not found" }

    val entryCount = zipU16(zip, eocdOffset + 10)
    require(entryCount <= MAX_ZIP_ENTRIES) {
        "ZIP archive exceeds maximum entry count ($MAX_ZIP_ENTRIES)"
    }
    val cdOffsetLong = zipU32(zip, eocdOffset + 16)
    require(cdOffsetLong in 0L..zipSize) { "Corrupt ZIP central directory offset: $cdOffsetLong" }

    val out = ArrayList<ZipCentralEntry>(entryCount)
    var cdPosLong = cdOffsetLong
    repeat(entryCount) {
        require(cdPosLong + 46L <= zipSize) { "Corrupt ZIP central directory header" }
        val cdPos = cdPosLong.toInt()
        require(zipU32(zip, cdPos) == 0x02014b50L) { "Corrupt ZIP central directory signature" }

        val method = zipU16(zip, cdPos + 10)
        val expectedCrc = zipU32(zip, cdPos + 16)
        val compressedSizeLong = zipU32(zip, cdPos + 20)
        val uncompressedSizeLong = zipU32(zip, cdPos + 24)
        val nameLen = zipU16(zip, cdPos + 28)
        val extraLen = zipU16(zip, cdPos + 30)
        val commentLen = zipU16(zip, cdPos + 32)
        val localOffsetLong = zipU32(zip, cdPos + 42)

        val nextCdPosLong = cdPosLong + 46L + nameLen.toLong() + extraLen.toLong() + commentLen.toLong()
        require(nextCdPosLong <= zipSize) { "Corrupt ZIP central directory entry bounds" }
        val rawName = zip.decodeToString(cdPos + 46, cdPos + 46 + nameLen)
        cdPosLong = nextCdPosLong

        if (rawName.endsWith('/')) return@repeat
        val normalized = normalizeArchiveEntryPath(rawName) ?: return@repeat
        out += ZipCentralEntry(
            rawName = rawName,
            normalizedPath = normalized,
            method = method,
            expectedCrc = expectedCrc,
            compressedSize = compressedSizeLong,
            uncompressedSize = uncompressedSizeLong,
            localOffset = localOffsetLong,
        )
    }
    return out
}

internal fun extractZipCentralEntry(
    zip: ByteArray,
    entry: ZipCentralEntry,
    remainingBudget: Long,
): ByteArray {
    val zipSize = zip.size.toLong()
    require(entry.uncompressedSize <= MAX_ZIP_ENTRY_BYTES) {
        "ZIP entry '${entry.normalizedPath}' exceeds maximum uncompressed size ($MAX_ZIP_ENTRY_BYTES bytes)"
    }
    require(entry.uncompressedSize <= remainingBudget) {
        "ZIP archive exceeds maximum total uncompressed size ($MAX_ZIP_TOTAL_BYTES bytes)"
    }
    require(entry.localOffset in 0L..zipSize && entry.localOffset + 30L <= zipSize) {
        "Corrupt ZIP local header offset for ${entry.rawName}"
    }
    val localOffset = entry.localOffset.toInt()
    require(zipU32(zip, localOffset) == 0x04034b50L) { "Corrupt ZIP local header for ${entry.rawName}" }
    val localNameLen = zipU16(zip, localOffset + 26)
    val localExtraLen = zipU16(zip, localOffset + 28)
    val dataStartLong = entry.localOffset + 30L + localNameLen.toLong() + localExtraLen.toLong()
    val dataEndLong = dataStartLong + entry.compressedSize
    require(dataStartLong in 0L..zipSize && dataEndLong in dataStartLong..zipSize) {
        "ZIP entry ${entry.rawName} exceeds archive size"
    }
    val dataStart = dataStartLong.toInt()
    val dataEnd = dataEndLong.toInt()

    val maxAllowedForEntry = minOf(MAX_ZIP_ENTRY_BYTES, remainingBudget)
    val extracted = when (entry.method) {
        0 -> {
            require(entry.compressedSize == entry.uncompressedSize) {
                "Corrupt stored ZIP entry '${entry.normalizedPath}': compressed != uncompressed size"
            }
            zip.copyOfRange(dataStart, dataEnd)
        }
        8 -> inflateRawDeflatePlatform(zip, dataStart, dataEnd, entry.uncompressedSize, maxAllowedForEntry)
        93 -> decompressZstdPureKotlin(zip, dataStart, dataEnd, entry.uncompressedSize, maxAllowedForEntry)
        else -> error("Unsupported ZIP compression method ${entry.method} for ${entry.rawName}")
    }
    if (extracted.size.toLong() != entry.uncompressedSize) {
        throw EchoPackageIntegrityException(
            "ZIP entry '${entry.normalizedPath}' size mismatch: expected ${entry.uncompressedSize}, got ${extracted.size}",
        )
    }
    val actualCrc = crc32Platform(extracted)
    if (actualCrc != entry.expectedCrc) {
        throw EchoPackageIntegrityException(
            "ZIP entry '${entry.normalizedPath}' CRC-32 mismatch: expected ${entry.expectedCrc}, got $actualCrc",
        )
    }
    return extracted
}

internal fun readZipArchiveEntries(
    zip: ByteArray,
    entryFilter: ((String) -> Boolean)? = null,
): Map<String, ByteArray> {
    val cdEntries = parseZipCentralDirectory(zip)
    val cdByPath = linkedMapOf<String, ZipCentralEntry>()
    for (cdEntry in cdEntries) {
        cdByPath[cdEntry.normalizedPath] = cdEntry
    }
    val entries = linkedMapOf<String, ByteArray>()
    var totalUncompressedBytes = 0L
    for ([path, cdEntry] in cdByPath) {
        if (entryFilter != null && !entryFilter(path)) continue
        val remainingBudget = MAX_ZIP_TOTAL_BYTES - totalUncompressedBytes
        val extracted = extractZipCentralEntry(zip, cdEntry, remainingBudget)
        totalUncompressedBytes += extracted.size.toLong()
        entries[path] = extracted
    }
    return entries
}

private class BitReader(
    private val data: ByteArray,
    private var bytePos: Int,
    private val endPos: Int,
) {
    private var bitBuffer = 0
    private var bitCount = 0

    fun ensureBits(needed: Int) {
        while (bitCount < needed && bytePos < endPos) {
            bitBuffer = bitBuffer or ((data[bytePos++].toInt() and 0xff) shl bitCount)
            bitCount += 8
        }
    }

    fun readBits(count: Int): Int {
        if (count == 0) return 0
        ensureBits(count)
        require(bitCount >= count) { "Unexpected end of deflate stream" }
        val value = bitBuffer and ((1 shl count) - 1)
        bitBuffer = bitBuffer ushr count
        bitCount -= count
        return value
    }

    fun alignToByte() {
        val drop = bitCount and 7
        bitBuffer = bitBuffer ushr drop
        bitCount -= drop
        bytePos -= bitCount / 8
        bitBuffer = 0
        bitCount = 0
    }

    fun readAlignedBytes(length: Int): ByteArray {
        alignToByte()
        require(length >= 0 && bytePos.toLong() + length.toLong() <= endPos.toLong()) {
            "Truncated stored deflate block"
        }
        return data.copyOfRange(bytePos, bytePos + length).also { bytePos += length }
    }
}

private class HuffmanTree(lengths: IntArray) {
    private val maxBits = lengths.maxOrNull() ?: 0
    private val counts = IntArray(maxOf(16, maxBits + 1))
    private val offsets = IntArray(maxOf(16, maxBits + 1))
    private val symbols: IntArray = buildSymbols(lengths)

    private fun buildSymbols(lengths: IntArray): IntArray {
        require(maxBits in 0..15) { "Invalid Huffman code bit length: $maxBits" }
        for (len in lengths) {
            require(len in 0..15) { "Invalid Huffman code length: $len" }
            if (len > 0) counts[len]++
        }
        var total = 0
        for (bits in 1..maxBits) {
            offsets[bits] = total
            total += counts[bits]
        }
        val built = IntArray(total)
        val cursor = offsets.copyOf()
        for (symbol in lengths.indices) {
            val len = lengths[symbol]
            if (len > 0) built[cursor[len]++] = symbol
        }
        return built
    }

    fun decode(reader: BitReader): Int {
        var code = 0
        var first = 0
        var index = 0
        for (len in 1..maxBits) {
            code = code or reader.readBits(1)
            val count = counts[len]
            if (code - count < first) {
                val symIndex = index + (code - first)
                require(symIndex in symbols.indices) { "Corrupt Huffman symbol table" }
                return symbols[symIndex]
            }
            index += count
            first += count
            first = first shl 1
            code = code shl 1
        }
        error("Invalid Huffman symbol in deflate stream")
    }
}

private val DEFLATE_LENGTH_BASE = intArrayOf(
    3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
    35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258,
)
private val DEFLATE_LENGTH_EXTRA = intArrayOf(
    0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
    3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0,
)
private val DEFLATE_DIST_BASE = intArrayOf(
    1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
    257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
)
private val DEFLATE_DIST_EXTRA = intArrayOf(
    0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
    7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13,
)
private val DEFLATE_CODE_LENGTH_ORDER = intArrayOf(
    16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15,
)

private val FIXED_LIT_TREE: HuffmanTree by lazy {
    val lens = IntArray(288)
    for (i in 0..143) lens[i] = 8
    for (i in 144..255) lens[i] = 9
    for (i in 256..279) lens[i] = 7
    for (i in 280..287) lens[i] = 8
    HuffmanTree(lens)
}
private val FIXED_DIST_TREE: HuffmanTree by lazy { HuffmanTree(IntArray(32) { 5 }) }

private fun decodeDynamicHuffmanTrees(reader: BitReader): Pair<HuffmanTree, HuffmanTree> {
    val hlit = reader.readBits(5) + 257
    val hdist = reader.readBits(5) + 1
    val hclen = reader.readBits(4) + 4
    val codeLens = IntArray(19)
    for (i in 0 until hclen) {
        codeLens[DEFLATE_CODE_LENGTH_ORDER[i]] = reader.readBits(3)
    }
    val codeTree = HuffmanTree(codeLens)
    val combined = IntArray(hlit + hdist)
    var idx = 0
    while (idx < combined.size) {
        when (val sym = codeTree.decode(reader)) {
            in 0..15 -> combined[idx++] = sym
            16 -> {
                require(idx > 0) { "Invalid repeat in dynamic Huffman table" }
                val prev = combined[idx - 1]
                val rep = reader.readBits(2) + 3
                require(idx + rep <= combined.size) { "Dynamic Huffman code length repeat overflow" }
                repeat(rep) { combined[idx++] = prev }
            }
            17 -> {
                val rep = reader.readBits(3) + 3
                require(idx + rep <= combined.size) { "Dynamic Huffman zero-repeat overflow" }
                repeat(rep) { combined[idx++] = 0 }
            }
            18 -> {
                val rep = reader.readBits(7) + 11
                require(idx + rep <= combined.size) { "Dynamic Huffman long zero-repeat overflow" }
                repeat(rep) { combined[idx++] = 0 }
            }
            else -> error("Invalid dynamic Huffman code-length symbol: $sym")
        }
    }
    return HuffmanTree(combined.copyOfRange(0, hlit)) to HuffmanTree(combined.copyOfRange(hlit, combined.size))
}

internal fun inflateRawDeflatePureKotlin(
    src: ByteArray,
    start: Int,
    end: Int,
    expectedSize: Long,
    maxBytes: Long,
): ByteArray {
    val reader = BitReader(src, start, end)
    val initialCapacity = minOf(maxOf(expectedSize, 64L), INITIAL_INFLATE_BUFFER_BYTES, maxOf(maxBytes, 64L)).toInt()
    var out = ByteArray(initialCapacity)
    var outSize = 0
    fun appendByte(b: Byte) {
        require(outSize.toLong() < maxBytes) {
            "Deflate stream exceeds maximum uncompressed size ($maxBytes bytes)"
        }
        if (outSize == out.size) {
            val doubled = out.size.toLong() * 2L
            val nextCapacity = minOf(maxOf(doubled, outSize.toLong() + 1L), maxBytes).toInt()
            out = out.copyOf(nextCapacity)
        }
        out[outSize++] = b
    }

    var bfinal: Int
    do {
        bfinal = reader.readBits(1)
        when (val btype = reader.readBits(2)) {
            0 -> {
                val hdr = reader.readAlignedBytes(4)
                val len = (hdr[0].toInt() and 0xff) or ((hdr[1].toInt() and 0xff) shl 8)
                val nlen = (hdr[2].toInt() and 0xff) or ((hdr[3].toInt() and 0xff) shl 8)
                require((len xor 0xffff) == nlen) { "Invalid stored deflate block length" }
                require(outSize.toLong() + len.toLong() <= maxBytes) {
                    "Stored deflate block exceeds maximum uncompressed size ($maxBytes bytes)"
                }
                val raw = reader.readAlignedBytes(len)
                for (b in raw) appendByte(b)
            }
            1, 2 -> {
                val [litTree, distTree] = if (btype == 1) {
                    FIXED_LIT_TREE to FIXED_DIST_TREE
                } else {
                    decodeDynamicHuffmanTrees(reader)
                }
                while (true) {
                    val sym = litTree.decode(reader)
                    if (sym < 256) {
                        appendByte(sym.toByte())
                        continue
                    }
                    if (sym == 256) break
                    val lenIdx = sym - 257
                    require(lenIdx in DEFLATE_LENGTH_BASE.indices) { "Invalid deflate length code: $sym" }
                    val len = DEFLATE_LENGTH_BASE[lenIdx] + reader.readBits(DEFLATE_LENGTH_EXTRA[lenIdx])
                    val distSym = distTree.decode(reader)
                    require(distSym in DEFLATE_DIST_BASE.indices) { "Invalid deflate distance code: $distSym" }
                    val dist = DEFLATE_DIST_BASE[distSym] + reader.readBits(DEFLATE_DIST_EXTRA[distSym])
                    require(dist in 1..outSize) { "Invalid deflate back-reference distance $dist" }
                    repeat(len) { appendByte(out[outSize - dist]) }
                }
            }
            else -> error("Invalid deflate block type $btype")
        }
    } while (bfinal == 0)

    return out.copyOf(outSize)
}

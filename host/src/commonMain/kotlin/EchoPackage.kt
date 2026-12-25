package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoArtifactEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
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

    public fun platformArtifact(vararg platformKeys: String): Pair<EchoArtifactEntry, ByteArray>? {
        for (key in platformKeys) {
            val artifact = manifest.artifacts.platforms[key] ?: continue
            val clean = normalizeArchiveEntryPath(artifact.path) ?: continue
            val bytes = entries[clean] ?: continue
            return artifact to bytes
        }
        return null
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EchoPackageArchive &&
                manifest == other.manifest &&
                wasmBytes.contentEquals(other.wasmBytes) &&
                entries.keys == other.entries.keys &&
                entries.all { (k, v) -> v.contentEquals(other.entries[k]) }
            )

    override fun hashCode(): Int {
        var result = manifest.hashCode()
        result = 31 * result + (wasmBytes?.contentHashCode() ?: 0)
        result = 31 * result + entries.keys.hashCode()
        return result
    }
}

public object EchoPackageReader {
    private val json = Json { ignoreUnknownKeys = true }

    public fun read(zipBytes: ByteArray, verifyChecksums: Boolean = true): EchoPackageArchive {
        val entries = readZipArchiveEntries(zipBytes)
        val manifestBytes = entries["manifest.json"]
            ?: error("Invalid Echo package: missing manifest.json")
        val manifest = json.decodeFromString<EchoManifest>(manifestBytes.decodeToString())
        validateSafeExtensionIdentifier(manifest.packageId, "packageId")
        manifest.extensions.forEach { ext ->
            validateSafeExtensionIdentifier(ext.id, "extensionId")
        }
        val wasmBytes = if (manifest.runtime == EchoRuntimeKind.Wasm) {
            val wasmEntry = manifest.artifacts.wasm
                ?: error("Invalid Wasm Echo package: manifest.artifacts.wasm is missing")
            val wasmPath = normalizeArchiveEntryPath(wasmEntry.path)
                ?: error("Invalid Wasm artifact path '${wasmEntry.path}'")
            val bytes = entries[wasmPath]
                ?: error("Invalid Echo package: missing artifact '$wasmPath'")
            if (verifyChecksums) {
                val actual = sha256Hex(bytes)
                if (!actual.equals(wasmEntry.sha256, ignoreCase = true)) {
                    throw EchoPackageIntegrityException(
                        "SHA-256 checksum mismatch for '$wasmPath': expected ${wasmEntry.sha256}, got $actual",
                    )
                }
            }
            bytes
        } else {
            if (verifyChecksums) {
                verifyPlatformArtifacts(manifest.artifacts.platforms, entries)
            }
            null
        }
        return EchoPackageArchive(manifest = manifest, wasmBytes = wasmBytes, entries = entries)
    }

    private fun verifyPlatformArtifacts(
        platforms: Map<String, EchoArtifactEntry>,
        entries: Map<String, ByteArray>,
    ) {
        for ((platformKey, artifact) in platforms) {
            val cleanPath = normalizeArchiveEntryPath(artifact.path)
                ?: error("Invalid native artifact path '${artifact.path}' for platform '$platformKey'")
            val bytes = entries[cleanPath]
                ?: error("Invalid Echo package: missing native artifact '$cleanPath' for platform '$platformKey'")
            val actual = sha256Hex(bytes)
            if (!actual.equals(artifact.sha256, ignoreCase = true)) {
                throw EchoPackageIntegrityException(
                    "SHA-256 checksum mismatch for '$cleanPath': expected ${artifact.sha256}, got $actual",
                )
            }
        }
    }

    /**
     * Reads [bytes] either directly as a single Echo package archive or as a `.zip` bundle
     * containing one or more Echo extension packages, filtering/deduplicating compatible native
     * variants according to [preferredNativeFormats] and [hostAbiVersion].
     */
    public fun inspectPackageOrZip(
        fileName: String,
        bytes: ByteArray,
        verifyChecksums: Boolean = true,
        preferredNativeFormats: List<EchoPackageFormat> = emptyList(),
        hostAbiVersion: String = ECHO_NATIVE_ABI_VERSION,
    ): List<ExtractedEchoPackage> {
        val direct = readOrNullPreservingIntegrity(bytes, verifyChecksums)
        if (direct != null) {
            return listOf(ExtractedEchoPackage(fileName = fileName, bytes = bytes, archive = direct))
        }

        if (!isZipArchiveBytes(bytes)) {
            error("Not a valid Echo extension package or ZIP bundle: $fileName")
        }

        val bundleEntries = readZipArchiveEntries(bytes)
        val extracted = mutableListOf<ExtractedEchoPackage>()
        for ((entryPath, entryBytes) in bundleEntries) {
            val candidate = inspectBundleEntry(
                entryPath = entryPath,
                entryBytes = entryBytes,
                fallbackFileName = fileName,
                verifyChecksums = verifyChecksums,
                preferredNativeFormats = preferredNativeFormats,
                hostAbiVersion = hostAbiVersion,
            )
            if (candidate != null) {
                extracted += candidate
            }
        }
        if (extracted.isEmpty()) {
            error("No compatible Echo extension packages found in '$fileName'")
        }
        if (extracted.size == 1) return extracted

        val allowedOrder = (preferredNativeFormats + EchoPackageFormat.Wasm).distinct()
        return extracted
            .groupBy { it.archive.manifest.packageId }
            .values
            .mapNotNull { candidates ->
                candidates.minByOrNull { pkg ->
                    val fmt = EchoPackageFormat.fromFileName(pkg.fileName)
                        ?: if (pkg.archive.manifest.runtime == EchoRuntimeKind.Wasm) EchoPackageFormat.Wasm else null
                    val idx = fmt?.let { allowedOrder.indexOf(it) } ?: -1
                    if (idx >= 0) idx else Int.MAX_VALUE
                }
            }
    }

    private fun readOrNullPreservingIntegrity(bytes: ByteArray, verifyChecksums: Boolean): EchoPackageArchive? = try {
        read(bytes, verifyChecksums)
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
        preferredNativeFormats: List<EchoPackageFormat>,
        hostAbiVersion: String,
    ): ExtractedEchoPackage? {
        if (entryPath.startsWith("__MACOSX/", ignoreCase = true)) return null
        val entryName = entryPath.substringAfterLast('/')
        if (entryName.startsWith("._")) return null
        val hasEchoExt = EchoPackageFormat.fromFileName(entryName) != null
        val isNestedZip = entryName.endsWith(".zip", ignoreCase = true)
        if (!hasEchoExt && !isNestedZip && !isZipArchiveBytes(entryBytes)) return null
        if (!hasEchoExt && !isZipArchiveBytes(entryBytes)) return null

        val archive = readOrNullPreservingIntegrity(entryBytes, verifyChecksums) ?: return null
        if (archive.manifest.runtime == EchoRuntimeKind.Native) {
            val fmt = EchoPackageFormat.fromFileName(entryName)
            if (preferredNativeFormats.isNotEmpty() && fmt != null && fmt !in preferredNativeFormats) {
                return null
            }
            if (checkAbiCompatibility(archive.manifest, hostAbiVersion) is AbiCompatibilityResult.Incompatible) {
                return null
            }
        }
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

internal fun crc32(data: ByteArray): Long {
    var crc = -1 // 0xffffffff
    for (byte in data) {
        val index = (crc xor (byte.toInt() and 0xff)) and 0xff
        crc = (crc ushr 8) xor CRC32_TABLE[index]
    }
    return (crc xor -1).toLong() and 0xffffffffL
}

internal fun parseZipEntriesPureKotlin(zip: ByteArray): Map<String, ByteArray> {
    fun u16(pos: Int): Int = (zip[pos].toInt() and 0xff) or ((zip[pos + 1].toInt() and 0xff) shl 8)
    fun u32(pos: Int): Long = (zip[pos].toLong() and 0xffL) or
        ((zip[pos + 1].toLong() and 0xffL) shl 8) or
        ((zip[pos + 2].toLong() and 0xffL) shl 16) or
        ((zip[pos + 3].toLong() and 0xffL) shl 24)

    val zipSize = zip.size.toLong()
    require(zipSize >= 22L) { "ZIP archive too small" }
    val minEocd = maxOf(0, zip.size - 65_557)
    var eocdOffset = -1
    var cursor = zip.size - 22
    while (cursor >= minEocd) {
        val isSig = zip[cursor] == 0x50.toByte() && zip[cursor + 1] == 0x4b.toByte() &&
            zip[cursor + 2] == 0x05.toByte() && zip[cursor + 3] == 0x06.toByte()
        if (isSig && u16(cursor + 20) == zip.size - (cursor + 22)) {
            eocdOffset = cursor
            break
        }
        cursor--
    }
    require(eocdOffset >= 0) { "ZIP end-of-central-directory signature not found" }

    val entryCount = u16(eocdOffset + 10)
    require(entryCount <= MAX_ZIP_ENTRIES) {
        "ZIP archive exceeds maximum entry count ($MAX_ZIP_ENTRIES)"
    }
    val cdOffsetLong = u32(eocdOffset + 16)
    require(cdOffsetLong in 0L..zipSize) { "Corrupt ZIP central directory offset: $cdOffsetLong" }

    val entries = linkedMapOf<String, ByteArray>()
    var cdPosLong = cdOffsetLong
    var totalUncompressedBytes = 0L

    repeat(entryCount) {
        require(cdPosLong + 46L <= zipSize) { "Corrupt ZIP central directory header" }
        val cdPos = cdPosLong.toInt()
        require(u32(cdPos) == 0x02014b50L) { "Corrupt ZIP central directory signature" }

        val method = u16(cdPos + 10)
        val expectedCrc = u32(cdPos + 16)
        val compressedSizeLong = u32(cdPos + 20)
        val uncompressedSizeLong = u32(cdPos + 24)
        val nameLen = u16(cdPos + 28)
        val extraLen = u16(cdPos + 30)
        val commentLen = u16(cdPos + 32)
        val localOffsetLong = u32(cdPos + 42)

        val nextCdPosLong = cdPosLong + 46L + nameLen.toLong() + extraLen.toLong() + commentLen.toLong()
        require(nextCdPosLong <= zipSize) { "Corrupt ZIP central directory entry bounds" }
        val rawName = zip.decodeToString(cdPos + 46, cdPos + 46 + nameLen)
        cdPosLong = nextCdPosLong

        if (rawName.endsWith('/')) return@repeat
        val normalized = normalizeArchiveEntryPath(rawName) ?: return@repeat

        require(uncompressedSizeLong <= MAX_ZIP_ENTRY_BYTES) {
            "ZIP entry '$normalized' exceeds maximum uncompressed size ($MAX_ZIP_ENTRY_BYTES bytes)"
        }
        val remainingBudget = MAX_ZIP_TOTAL_BYTES - totalUncompressedBytes
        require(uncompressedSizeLong <= remainingBudget) {
            "ZIP archive exceeds maximum total uncompressed size ($MAX_ZIP_TOTAL_BYTES bytes)"
        }

        require(localOffsetLong in 0L..zipSize && localOffsetLong + 30L <= zipSize) {
            "Corrupt ZIP local header offset for $rawName"
        }
        val localOffset = localOffsetLong.toInt()
        require(u32(localOffset) == 0x04034b50L) { "Corrupt ZIP local header for $rawName" }
        val localNameLen = u16(localOffset + 26)
        val localExtraLen = u16(localOffset + 28)
        val dataStartLong = localOffsetLong + 30L + localNameLen.toLong() + localExtraLen.toLong()
        val dataEndLong = dataStartLong + compressedSizeLong
        require(dataStartLong in 0L..zipSize && dataEndLong in dataStartLong..zipSize) {
            "ZIP entry $rawName exceeds archive size"
        }
        val dataStart = dataStartLong.toInt()
        val dataEnd = dataEndLong.toInt()

        val maxAllowedForEntry = minOf(MAX_ZIP_ENTRY_BYTES, remainingBudget)
        val extracted = when (method) {
            0 -> {
                require(compressedSizeLong == uncompressedSizeLong) {
                    "Corrupt stored ZIP entry '$normalized': compressed != uncompressed size"
                }
                zip.copyOfRange(dataStart, dataEnd)
            }
            8 -> inflateRawDeflate(zip, dataStart, dataEnd, uncompressedSizeLong, maxAllowedForEntry)
            else -> error("Unsupported ZIP compression method $method for $rawName")
        }
        if (extracted.size.toLong() != uncompressedSizeLong) {
            throw EchoPackageIntegrityException(
                "ZIP entry '$normalized' size mismatch: expected $uncompressedSizeLong, got ${extracted.size}",
            )
        }
        val actualCrc = crc32(extracted)
        if (actualCrc != expectedCrc) {
            throw EchoPackageIntegrityException(
                "ZIP entry '$normalized' CRC-32 mismatch: expected $expectedCrc, got $actualCrc",
            )
        }
        totalUncompressedBytes += extracted.size.toLong()
        entries[normalized] = extracted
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
        val sym = codeTree.decode(reader)
        when {
            sym in 0..15 -> combined[idx++] = sym
            sym == 16 -> {
                require(idx > 0) { "Invalid repeat in dynamic Huffman table" }
                val prev = combined[idx - 1]
                val rep = reader.readBits(2) + 3
                require(idx + rep <= combined.size) { "Dynamic Huffman code length repeat overflow" }
                repeat(rep) { combined[idx++] = prev }
            }
            sym == 17 -> {
                val rep = reader.readBits(3) + 3
                require(idx + rep <= combined.size) { "Dynamic Huffman zero-repeat overflow" }
                repeat(rep) { combined[idx++] = 0 }
            }
            sym == 18 -> {
                val rep = reader.readBits(7) + 11
                require(idx + rep <= combined.size) { "Dynamic Huffman long zero-repeat overflow" }
                repeat(rep) { combined[idx++] = 0 }
            }
            else -> error("Invalid dynamic Huffman code-length symbol: $sym")
        }
    }
    return HuffmanTree(combined.copyOfRange(0, hlit)) to HuffmanTree(combined.copyOfRange(hlit, combined.size))
}

private fun inflateRawDeflate(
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
                val (litTree, distTree) = if (btype == 1) {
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

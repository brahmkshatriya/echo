package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import dev.brahmkshatriya.nanowasm.NanoWasmRuntimeModule
import dev.brahmkshatriya.nanowasm.parseNanoWasmRuntimeManifest
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.request
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

/** Default GitHub repository hosting versioned Echo Wasm runtime packs on orphan `rt-*` tags. */
public const val DEFAULT_ECHO_RUNTIME_REPO_BASE: String = "https://github.com/brahmkshatriya/echo"

/** Orphan branch holding the shared runtime `index.json` metadata. */
public const val DEFAULT_ECHO_RUNTIME_INDEX_BRANCH: String = "runtime-index"

/** Default jsDelivr CDN `index.json` URL mapping `runtimeId` -> download metadata. */
public const val DEFAULT_ECHO_RUNTIME_INDEX_URL: String =
    "https://cdn.jsdelivr.net/gh/brahmkshatriya/echo@$DEFAULT_ECHO_RUNTIME_INDEX_BRANCH/index.json"

/** Default GitHub Raw fallback `index.json` URL when jsDelivr is unreachable. */
public const val DEFAULT_ECHO_RUNTIME_INDEX_FALLBACK_URL: String =
    "https://raw.githubusercontent.com/brahmkshatriya/echo/$DEFAULT_ECHO_RUNTIME_INDEX_BRANCH/index.json"

/** Default jsDelivr CDN base URL (`<base>@<runtimeId>/echo-runtime-<runtimeId>.zip`). */
public const val DEFAULT_ECHO_RUNTIME_CDN_BASE: String =
    "https://cdn.jsdelivr.net/gh/brahmkshatriya/echo"

/** Default GitHub Raw fallback base URL (`<base>/<runtimeId>/echo-runtime-<runtimeId>.zip`). */
public const val DEFAULT_ECHO_RUNTIME_RELEASES_BASE: String =
    "https://raw.githubusercontent.com/brahmkshatriya/echo"

/** Persistent `KmpStorage` scope holding snapshotted and downloaded Echo runtime packs. */
public const val ECHO_RUNTIME_STORAGE_SCOPE: String = "echo-runtimes"

private const val RUNTIME_MANIFEST_FILE: String = "runtime.tsv"
private const val RUNTIME_COMMIT_MARKER_FILE: String = "runtime-id.txt"
private val VALID_RUNTIME_ID_REGEX = Regex("^rt-[0-9a-f]{16,64}$")

/** Validates that [runtimeId] matches the canonical content-addressed `rt-<hex>` format. */
public fun isValidEchoRuntimeId(runtimeId: String): Boolean =
    VALID_RUNTIME_ID_REGEX.matches(runtimeId)

/**
 * Computes the deterministic content-addressed `runtimeId` (`rt-<16-hex>`) from [manifestText]
 * (`runtime.tsv`) and each referenced runtime `.wasm` module's SHA-256 digest.
 */
public suspend fun computeEchoRuntimeId(
    manifestText: String,
    readModuleBytes: suspend (fileName: String) -> ByteArray,
): String {
    val entries = parseNanoWasmRuntimeManifest(manifestText)
    require(entries.isNotEmpty()) { "NanoWasm runtime.tsv manifest contains no modules" }
    val canonical = buildString {
        for (entry in entries) {
            val bytes = readModuleBytes(entry.fileName)
            append(entry.moduleName)
            append('\t')
            append(entry.fileName)
            append('\t')
            append(sha256Hex(bytes))
            append('\n')
        }
    }
    return "rt-${sha256Hex(canonical.encodeToByteArray()).take(16)}"
}

/** Synchronous variant of [computeEchoRuntimeId]. */
public fun computeEchoRuntimeIdSync(
    manifestText: String,
    readModuleBytes: (fileName: String) -> ByteArray,
): String {
    val entries = parseNanoWasmRuntimeManifest(manifestText)
    require(entries.isNotEmpty()) { "NanoWasm runtime.tsv manifest contains no modules" }
    val canonical = buildString {
        for (entry in entries) {
            val bytes = readModuleBytes(entry.fileName)
            append(entry.moduleName)
            append('\t')
            append(entry.fileName)
            append('\t')
            append(sha256Hex(bytes))
            append('\n')
        }
    }
    return "rt-${sha256Hex(canonical.encodeToByteArray()).take(16)}"
}

@Serializable
public data class EchoRuntimeIndex(
    public val schemaVersion: Int = 1,
    public val runtimes: Map<String, EchoRuntimeIndexEntry> = emptyMap(),
)

@Serializable
public data class EchoRuntimeIndexEntry(
    public val runtimeId: String,
    public val sdkVersion: String? = null,
    public val downloadUrl: String,
    public val mirrorUrls: List<String> = emptyList(),
    public val sha256: String,
    public val sizeBytes: Long? = null,
    public val moduleCount: Int? = null,
)

/**
 * Abstraction over the app-bundled latest NanoWasm runtime files (`runtime.tsv` + `*.wasm`)
 * enabling deterministic `runtimeId` computation and persistent local snapshotting across app updates.
 */
public interface EchoBundledRuntimeSource {
    public suspend fun readManifestText(): String
    public suspend fun readModuleBytes(fileName: String): ByteArray

    /** Optional filesystem directory containing the bundled runtime files (Desktop). */
    public val onDiskDirectory: String?
        get() = null

    /** Optional fast pre-loader override (for example parallel Compose Resource reads on Android). */
    public suspend fun loadRuntime(): NanoWasmRuntime {
        val manifestText = readManifestText()
        val entries = parseNanoWasmRuntimeManifest(manifestText)
        val modules = entries.map { entry ->
            NanoWasmRuntimeModule(entry.moduleName, readModuleBytes(entry.fileName))
        }
        return NanoWasmRuntime(modules)
    }
}

public data class ResolvedEchoRuntimePack(
    public val runtimeId: String?,
    public val isBundled: Boolean,
    public val onDiskDirectory: String?,
    public val loadRuntime: suspend () -> NanoWasmRuntime,
)

/**
 * Manages versioned Echo Wasm runtime packs across:
 * 1. The app-bundled latest runtime ([EchoBundledRuntimeSource]),
 * 2. Persistent local storage (`KmpStorage` `echo-runtimes/<runtimeId>/`) preserving previously
 *    used bundled runtimes across Echo app updates, and
 * 3. On-demand cloud downloads from jsDelivr CDN and GitHub (`brahmkshatriya/echo` orphan `rt-*`
 *    tags) with strict SHA-256 and recomputed `runtimeId` cryptographic verification.
 */
public class EchoRuntimeRepository(
    private val storage: KmpStorage,
    private val bundledSourceProvider: (() -> EchoBundledRuntimeSource?)? = null,
    private val indexUrl: String = DEFAULT_ECHO_RUNTIME_INDEX_URL,
    private val releasesBaseUrl: String = DEFAULT_ECHO_RUNTIME_RELEASES_BASE,
    private val httpClient: HttpClient? = null,
    private val indexMirrorUrls: List<String> =
        if (indexUrl == DEFAULT_ECHO_RUNTIME_INDEX_URL) listOf(DEFAULT_ECHO_RUNTIME_INDEX_FALLBACK_URL) else emptyList(),
    private val cdnBaseUrl: String? =
        if (releasesBaseUrl == DEFAULT_ECHO_RUNTIME_RELEASES_BASE) DEFAULT_ECHO_RUNTIME_CDN_BASE else null,
) {
    private val files = storage.scopedFiles(ECHO_RUNTIME_STORAGE_SCOPE)
    private val json = Json { ignoreUnknownKeys = true }
    private val repoLock = Mutex()

    @Volatile
    private var cachedBundledRuntimeId: String? = null

    @Volatile
    private var bundledSnapshotted: Boolean = false

    public suspend fun bundledRuntimeIdOrNull(): String? {
        cachedBundledRuntimeId?.let { return it }
        val source = bundledSourceProvider?.invoke() ?: return null
        return repoLock.withLock {
            cachedBundledRuntimeId?.let { return@withLock it }
            val manifestText = source.readManifestText()
            computeEchoRuntimeId(manifestText, source::readModuleBytes).also {
                cachedBundledRuntimeId = it
            }
        }
    }

    /**
     * Copies the app-bundled latest runtime pack into persistent storage (`echo-runtimes/<id>/`)
     * so future Echo app updates retain this runtime offline for already-installed extensions.
     */
    public suspend fun snapshotBundledRuntimeToStorage(): String? {
        if (bundledSnapshotted) return cachedBundledRuntimeId
        val source = bundledSourceProvider?.invoke() ?: return null
        return repoLock.withLock {
            if (bundledSnapshotted) return@withLock cachedBundledRuntimeId
            val manifestText = source.readManifestText()
            val entries = parseNanoWasmRuntimeManifest(manifestText)
            val moduleBytes = linkedMapOf<String, ByteArray>()
            for (entry in entries) {
                moduleBytes[entry.fileName] = source.readModuleBytes(entry.fileName)
            }
            val runtimeId = computeEchoRuntimeIdSync(manifestText) { moduleBytes.getValue(it) }
            cachedBundledRuntimeId = runtimeId
            if (!isLocalPackCommitted(runtimeId)) {
                writePackToStorageLocked(runtimeId, manifestText, moduleBytes)
            }
            bundledSnapshotted = true
            runtimeId
        }
    }

    public suspend fun hasLocalPack(runtimeId: String): Boolean =
        isValidEchoRuntimeId(runtimeId) && isLocalPackCommitted(runtimeId)

    public fun localPackDirectoryOrNull(runtimeId: String): String? {
        if (!isValidEchoRuntimeId(runtimeId)) return null
        val dataDir = storage.dirs.dataDir.trim()
        if (dataDir.isEmpty() || "://" in dataDir) return null
        val sep = if ('\\' in dataDir && '/' !in dataDir) '\\' else '/'
        return "${dataDir.trimEnd('/', '\\')}${sep}files$sep$ECHO_RUNTIME_STORAGE_SCOPE$sep$runtimeId"
    }

    /**
     * Resolves the runtime pack matching [requiredRuntimeId] (or the bundled latest runtime when
     * `null` or matching the bundled runtime), downloading and verifying it from jsDelivr / GitHub
     * if missing locally.
     */
    public suspend fun resolveRuntimePack(
        requiredRuntimeId: String?,
        onDownloading: suspend (runtimeId: String) -> Unit = {},
    ): ResolvedEchoRuntimePack {
        val cleanId = requiredRuntimeId?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
        val bundledSource = bundledSourceProvider?.invoke()
        val bundledId = if (cleanId != null && bundledSource != null) {
            bundledRuntimeIdOrNull()
        } else {
            cachedBundledRuntimeId
        }

        if (cleanId == null || (bundledId != null && cleanId == bundledId)) {
            if (bundledSource != null) {
                return ResolvedEchoRuntimePack(
                    runtimeId = bundledId ?: cleanId,
                    isBundled = true,
                    onDiskDirectory = bundledSource.onDiskDirectory,
                    loadRuntime = { bundledSource.loadRuntime() },
                )
            }
            return ResolvedEchoRuntimePack(
                runtimeId = cleanId,
                isBundled = true,
                onDiskDirectory = null,
                loadRuntime = { error("No bundled NanoWasm runtime source configured") },
            )
        }

        require(isValidEchoRuntimeId(cleanId)) {
            "Invalid Echo runtimeId '$requiredRuntimeId' in extension manifest"
        }

        if (!isLocalPackCommitted(cleanId)) {
            downloadAndInstallRuntimePack(cleanId, onDownloading)
        }

        return ResolvedEchoRuntimePack(
            runtimeId = cleanId,
            isBundled = false,
            onDiskDirectory = localPackDirectoryOrNull(cleanId),
            loadRuntime = { loadRuntimeFromStorage(cleanId) },
        )
    }

    /**
     * Removes cached runtime packs in persistent storage that are neither the current bundled
     * runtime nor referenced by any installed extension in [referencedRuntimeIds].
     */
    public suspend fun pruneUnusedRuntimes(referencedRuntimeIds: Set<String>): Int {
        val keep = buildSet {
            addAll(referencedRuntimeIds.map { it.trim().lowercase() })
            bundledRuntimeIdOrNull()?.let(::add)
        }
        return repoLock.withLock {
            val storedIds = files.list(KmpStorageArea.Persistent, "")
            var removed = 0
            for (dirName in storedIds) {
                val normalized = dirName.trim().lowercase()
                if (!isValidEchoRuntimeId(normalized) || normalized in keep) continue
                if (files.delete(KmpStorageArea.Persistent, dirName)) {
                    removed++
                }
            }
            removed
        }
    }

    private suspend fun isLocalPackCommitted(runtimeId: String): Boolean {
        val marker = files.readBytes(KmpStorageArea.Persistent, "$runtimeId/$RUNTIME_COMMIT_MARKER_FILE")
            ?.decodeToString()
            ?.trim()
            ?: return false
        return marker == runtimeId && files.exists(KmpStorageArea.Persistent, "$runtimeId/$RUNTIME_MANIFEST_FILE")
    }

    private suspend fun loadRuntimeFromStorage(runtimeId: String): NanoWasmRuntime {
        val manifestBytes = files.readBytes(KmpStorageArea.Persistent, "$runtimeId/$RUNTIME_MANIFEST_FILE")
            ?: error("Cached Echo runtime pack '$runtimeId' is missing $RUNTIME_MANIFEST_FILE")
        val manifestText = manifestBytes.decodeToString()
        val entries = parseNanoWasmRuntimeManifest(manifestText)
        val modules = entries.map { entry ->
            val bytes = files.readBytes(KmpStorageArea.Persistent, "$runtimeId/${entry.fileName}")
                ?: error("Cached Echo runtime pack '$runtimeId' is missing module '${entry.fileName}'")
            NanoWasmRuntimeModule(entry.moduleName, bytes)
        }
        return NanoWasmRuntime(modules)
    }

    private suspend fun downloadAndInstallRuntimePack(
        runtimeId: String,
        onDownloading: suspend (runtimeId: String) -> Unit,
    ) {
        repoLock.withLock {
            if (isLocalPackCommitted(runtimeId)) return@withLock
            onDownloading(runtimeId)
            val indexEntry = fetchIndexEntryOrNull(runtimeId)
            val candidateUrls = buildCandidateDownloadUrls(runtimeId, indexEntry)
            val expectedZipSha = indexEntry?.sha256?.trim()?.takeIf(String::isNotEmpty)

            var lastError: Throwable? = null
            var lastIntegrityError: EchoPackageIntegrityException? = null
            for (downloadUrl in candidateUrls) {
                try {
                    val extracted = downloadAndVerifyCandidate(runtimeId, downloadUrl, expectedZipSha)
                    writePackToStorageLocked(runtimeId, extracted.first, extracted.second)
                    return@withLock
                } catch (c: CancellationException) {
                    throw c
                } catch (integrity: EchoPackageIntegrityException) {
                    lastIntegrityError = integrity
                    lastError = integrity
                } catch (error: Throwable) {
                    lastError = error
                }
            }
            throw lastIntegrityError
                ?: lastError
                ?: IllegalStateException("No download URLs configured for Echo runtime pack '$runtimeId'")
        }
    }

    private suspend fun downloadAndVerifyCandidate(
        runtimeId: String,
        downloadUrl: String,
        expectedZipSha: String?,
    ): Pair<String, Map<String, ByteArray>> {
        val zipBytes = downloadEchoPackageBytes(downloadUrl, httpClient)
        if (expectedZipSha != null) {
            val actualZipSha = sha256Hex(zipBytes)
            if (!actualZipSha.equals(expectedZipSha, ignoreCase = true)) {
                throw EchoPackageIntegrityException(
                    "SHA-256 mismatch for Echo runtime pack '$runtimeId': expected $expectedZipSha, got $actualZipSha",
                )
            }
        }
        return extractAndVerifyRuntimeZip(runtimeId, zipBytes)
    }

    private fun buildCandidateDownloadUrls(
        runtimeId: String,
        indexEntry: EchoRuntimeIndexEntry?,
    ): List<String> {
        val urls = linkedSetOf<String>()
        indexEntry?.downloadUrl?.trim()?.takeIf(String::isNotEmpty)?.let(urls::add)
        indexEntry?.mirrorUrls.orEmpty()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .forEach(urls::add)
        cdnBaseUrl?.trim()?.trimEnd('/')?.takeIf(String::isNotEmpty)?.let { base ->
            urls.add("$base@$runtimeId/echo-runtime-$runtimeId.zip")
        }
        releasesBaseUrl.trim().trimEnd('/').takeIf(String::isNotEmpty)?.let { base ->
            urls.add("$base/$runtimeId/echo-runtime-$runtimeId.zip")
        }
        return urls.toList()
    }

    private suspend fun fetchIndexEntryOrNull(runtimeId: String): EchoRuntimeIndexEntry? {
        val candidateIndexUrls = buildList {
            indexUrl.trim().takeIf(String::isNotEmpty)?.let(::add)
            indexMirrorUrls.map(String::trim).filter(String::isNotEmpty).forEach(::add)
        }.distinct()
        if (candidateIndexUrls.isEmpty()) return null
        val ownsClient = httpClient == null
        val client = httpClient ?: HttpClient {
            expectSuccess = false
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000L
                socketTimeoutMillis = 20_000L
                requestTimeoutMillis = 30_000L
            }
        }
        try {
            for (url in candidateIndexUrls) {
                val entry = try {
                    val response = client.request(url)
                    if (response.status.value !in 200..299) {
                        null
                    } else {
                        val index = json.decodeFromString<EchoRuntimeIndex>(response.bodyAsText())
                        index.runtimes[runtimeId]
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    null
                }
                if (entry != null) return entry
            }
            return null
        } finally {
            if (ownsClient) client.close()
        }
    }

    private fun extractAndVerifyRuntimeZip(
        expectedRuntimeId: String,
        zipBytes: ByteArray,
    ): Pair<String, Map<String, ByteArray>> {
        val zipEntries = readZipArchiveEntries(zipBytes)
        val manifestBytes = zipEntries[RUNTIME_MANIFEST_FILE]
            ?: throw EchoPackageIntegrityException(
                "Echo runtime pack '$expectedRuntimeId' archive is missing $RUNTIME_MANIFEST_FILE",
            )
        val manifestText = manifestBytes.decodeToString()
        val manifestEntries = parseNanoWasmRuntimeManifest(manifestText)
        if (manifestEntries.isEmpty()) {
            throw EchoPackageIntegrityException(
                "Echo runtime pack '$expectedRuntimeId' has an empty $RUNTIME_MANIFEST_FILE",
            )
        }
        val moduleBytes = linkedMapOf<String, ByteArray>()
        for (entry in manifestEntries) {
            val cleanName = normalizeArchiveEntryPath(entry.fileName)
                ?: throw EchoPackageIntegrityException(
                    "Invalid runtime module path '${entry.fileName}' in pack '$expectedRuntimeId'",
                )
            val bytes = zipEntries[cleanName]
                ?: throw EchoPackageIntegrityException(
                    "Echo runtime pack '$expectedRuntimeId' is missing module '$cleanName'",
                )
            moduleBytes[entry.fileName] = bytes
        }
        val actualRuntimeId = computeEchoRuntimeIdSync(manifestText) { moduleBytes.getValue(it) }
        if (actualRuntimeId != expectedRuntimeId) {
            throw EchoPackageIntegrityException(
                "Echo runtime pack content mismatch: expected '$expectedRuntimeId', computed '$actualRuntimeId'",
            )
        }
        return manifestText to moduleBytes
    }

    private suspend fun writePackToStorageLocked(
        runtimeId: String,
        manifestText: String,
        moduleBytes: Map<String, ByteArray>,
    ) {
        files.delete(KmpStorageArea.Persistent, "$runtimeId/$RUNTIME_COMMIT_MARKER_FILE")
        for ([fileName, bytes] in moduleBytes) {
            files.writeBytes(KmpStorageArea.Persistent, "$runtimeId/$fileName", bytes)
        }
        files.writeBytes(
            KmpStorageArea.Persistent,
            "$runtimeId/$RUNTIME_MANIFEST_FILE",
            manifestText.encodeToByteArray(),
        )
        // Write commit marker last so an interrupted write is never treated as a valid cached pack.
        files.writeBytes(
            KmpStorageArea.Persistent,
            "$runtimeId/$RUNTIME_COMMIT_MARKER_FILE",
            runtimeId.encodeToByteArray(),
        )
    }
}

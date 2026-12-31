package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import dev.brahmkshatriya.nanowasm.NanoWasmRuntime
import dev.brahmkshatriya.nanowasm.NanoWasmRuntimeModule
import dev.brahmkshatriya.nanowasm.parseNanoWasmRuntimeManifest
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/** Default GitHub repository hosting versioned Echo Wasm runtime packs on the orphan `runtime` branch. */
public const val DEFAULT_ECHO_RUNTIME_REPO_BASE: String = "https://github.com/brahmkshatriya/echo"

/** Orphan branch holding content-addressed `<runtimeId>.zip` packs directly without tags or index files. */
public const val DEFAULT_ECHO_RUNTIME_BRANCH: String = "runtime"

/** Default jsDelivr CDN base URL (`<base>/<runtimeId>.zip`). */
public const val DEFAULT_ECHO_RUNTIME_CDN_BASE: String =
    "https://cdn.jsdelivr.net/gh/brahmkshatriya/echo@$DEFAULT_ECHO_RUNTIME_BRANCH"

/** Default GitHub Raw fallback base URL (`<base>/<runtimeId>.zip`) when jsDelivr is unreachable. */
public const val DEFAULT_ECHO_RUNTIME_FALLBACK_BASE: String =
    "https://raw.githubusercontent.com/brahmkshatriya/echo/$DEFAULT_ECHO_RUNTIME_BRANCH"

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
 * 3. Direct O(1) on-demand cloud downloads (`<base>/<runtimeId>.zip`) from jsDelivr CDN and GitHub
 *    (`brahmkshatriya/echo` orphan `runtime` branch) with strict recomputed `runtimeId` SHA-256
 *    cryptographic verification.
 */
public class EchoRuntimeRepository(
    private val storage: KmpStorage,
    private val bundledSourceProvider: (() -> EchoBundledRuntimeSource?)? = null,
    private val downloadBaseUrls: List<String> = listOf(
        DEFAULT_ECHO_RUNTIME_CDN_BASE,
        DEFAULT_ECHO_RUNTIME_FALLBACK_BASE,
    ),
    private val httpClient: HttpClient? = null,
) {
    private val files = storage.scopedFiles(ECHO_RUNTIME_STORAGE_SCOPE)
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
            val localFallbackId = cleanId ?: bundledId
            if (
                localFallbackId != null &&
                isValidEchoRuntimeId(localFallbackId) &&
                isLocalPackCommitted(localFallbackId)
            ) {
                return ResolvedEchoRuntimePack(
                    runtimeId = localFallbackId,
                    isBundled = false,
                    onDiskDirectory = localPackDirectoryOrNull(localFallbackId),
                    loadRuntime = { loadRuntimeFromStorage(localFallbackId) },
                )
            }
            if (cleanId == null) {
                return ResolvedEchoRuntimePack(
                    runtimeId = null,
                    isBundled = true,
                    onDiskDirectory = null,
                    loadRuntime = { error("No bundled NanoWasm runtime source configured") },
                )
            }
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
            val candidateUrls = buildCandidateDownloadUrls(runtimeId)

            var lastError: Throwable? = null
            var lastIntegrityError: EchoPackageIntegrityException? = null
            for (downloadUrl in candidateUrls) {
                try {
                    val zipBytes = downloadEchoPackageBytes(downloadUrl, httpClient)
                    val extracted = extractAndVerifyRuntimeZip(runtimeId, zipBytes)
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

    private fun buildCandidateDownloadUrls(runtimeId: String): List<String> =
        downloadBaseUrls
            .asSequence()
            .map { it.trim().trimEnd('/') }
            .filter(String::isNotEmpty)
            .map { base -> "$base/$runtimeId.zip" }
            .distinct()
            .toList()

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

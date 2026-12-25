package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.manifest.EchoCatalog
import dev.brahmkshatriya.echo.manifest.EchoCatalogPackage
import dev.brahmkshatriya.echo.manifest.EchoExtensionStore
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.manifest.EchoStoreExtension
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

internal data class ResolvedCatalogDownload(
    val url: String,
    val sha256: String?,
    val format: EchoPackageFormat,
    val fileName: String,
)

private data class ResolvedStoreDownload(
    val url: String,
    val format: EchoPackageFormat,
    val fileName: String,
)

internal fun resolvePackageFileName(
    downloadUrl: String,
    packageId: String,
    extensionIds: List<String>,
    version: String,
    format: EchoPackageFormat,
): String = urlFileName(downloadUrl)
    .takeIf { EchoPackageFormat.fromFileName(it) != null }
    ?: EchoPackageFormat.packageFileName(
        packageId = packageId,
        extensionIds = extensionIds,
        version = version,
        format = format,
    )

internal fun resolveCatalogPackageDownload(
    pkg: EchoCatalogPackage,
    preferredNativeFormats: List<EchoPackageFormat>,
): ResolvedCatalogDownload? {
    val selected = if (pkg.runtime == EchoRuntimeKind.Wasm) {
        pkg.downloadUrl?.takeIf(String::isNotBlank)?.let { Triple(it, pkg.sha256, EchoPackageFormat.Wasm) }
    } else {
        preferredNativeFormats.firstNotNullOfOrNull { format ->
            pkg.downloads.entries.firstOrNull { entry ->
                EchoPackageFormat.forNativeTarget(entry.key) == format ||
                    EchoPackageFormat.fromFileName(urlFileName(entry.value.url)) == format
            }?.let { Triple(it.value.url, it.value.sha256, format) }
        } ?: pkg.downloadUrl?.takeIf(String::isNotBlank)?.let { rawUrl ->
            val inferred = EchoPackageFormat.fromFileName(urlFileName(rawUrl)) ?: return null
            if (inferred == EchoPackageFormat.Wasm || inferred in preferredNativeFormats) {
                Triple(rawUrl, pkg.sha256, inferred)
            } else {
                null
            }
        }
    } ?: return null

    val dlUrl = selected.first
    val sha = selected.second
    val format = selected.third
    val fileName = resolvePackageFileName(
        downloadUrl = dlUrl,
        packageId = pkg.packageId,
        extensionIds = pkg.manifest.extensions.map { it.id },
        version = pkg.version,
        format = format,
    )
    return ResolvedCatalogDownload(
        url = dlUrl,
        sha256 = sha,
        format = format,
        fileName = fileName,
    )
}

/**
 * Parses an Extension Store JSON string ([EchoExtensionStore] or [EchoCatalog]) into an
 * [EchoResolvedStore].
 */
public fun parseExtensionStoreJson(
    rawJson: String,
    storeUrl: String,
    preferredNativeFormats: List<EchoPackageFormat> = emptyList(),
    hostAbiVersion: String = ECHO_NATIVE_ABI_VERSION,
): EchoResolvedStore? {
    val trimmed = rawJson.trim()
    if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
    val root = runCatching { UpdaterJson.parseToJsonElement(trimmed) }.getOrNull() as? JsonObject ?: return null

    return when {
        "extensions" in root -> parseStoreObject(root, storeUrl, preferredNativeFormats, hostAbiVersion)
        "packages" in root -> parseCatalogObject(root, storeUrl, preferredNativeFormats, hostAbiVersion)
        "packageId" in root && "manifest" in root ->
            parseSingleCatalogPackage(root, storeUrl, preferredNativeFormats, hostAbiVersion)
        "id" in root && "version" in root ->
            parseSingleStoreExtension(root, storeUrl, preferredNativeFormats, hostAbiVersion)
        else -> null
    }
}

public fun ExtractedEchoPackage.toExtensionCandidate(
    sourceUrl: String? = null,
): EchoResolvedExtensionCandidate {
    val manifest = archive.manifest
    val primaryEntry = manifest.extensions.firstOrNull()
    val displayName = when {
        manifest.extensions.size <= 1 -> primaryEntry?.name ?: manifest.packageId
        else -> "${primaryEntry?.name ?: manifest.packageId} (+${manifest.extensions.size - 1})"
    }
    return EchoResolvedExtensionCandidate(
        id = primaryEntry?.id ?: manifest.packageId,
        packageId = manifest.packageId,
        name = displayName,
        description = primaryEntry?.description.orEmpty(),
        version = manifest.version,
        versionCode = manifest.versionCode,
        runtime = manifest.runtime,
        iconBytes = primaryEntry?.icon?.let { archive.readAsset(it) },
        author = manifest.authors.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name },
        tags = primaryEntry?.tags.orEmpty(),
        adultContent = manifest.extensions.maxByOrNull { it.adultContent.ordinal }?.adultContent
            ?: EchoAdultContent.No,
        downloadUrl = sourceUrl,
        fileName = fileName,
        repoOrUpdateUrl = manifest.updateUrl ?: manifest.repoUrl,
        localBytes = bytes,
    )
}

private fun parseStoreObject(
    root: JsonObject,
    storeUrl: String,
    preferredNativeFormats: List<EchoPackageFormat>,
    hostAbiVersion: String,
): EchoResolvedStore? {
    val store = runCatching { UpdaterJson.decodeFromJsonElement<EchoExtensionStore>(root) }.getOrNull()
        ?: return null
    val storeName = store.name.trim().ifBlank { defaultStoreNameFromUrl(storeUrl) }
    return EchoResolvedStore(
        storeUrl = storeUrl,
        name = storeName,
        description = store.description?.trim()?.takeIf(String::isNotEmpty),
        iconUrl = store.icon?.trim()?.takeIf(String::isNotEmpty),
        entries = store.extensions.mapNotNull {
            resolveStoreExtensionEntry(it, storeUrl, storeName, preferredNativeFormats, hostAbiVersion)
        },
    )
}

private fun parseCatalogObject(
    root: JsonObject,
    storeUrl: String,
    preferredNativeFormats: List<EchoPackageFormat>,
    hostAbiVersion: String,
): EchoResolvedStore? {
    val catalog = runCatching { UpdaterJson.decodeFromJsonElement<EchoCatalog>(root) }.getOrNull()
        ?: return null
    val storeName = catalog.name.trim().ifBlank { defaultStoreNameFromUrl(storeUrl) }
    return EchoResolvedStore(
        storeUrl = storeUrl,
        name = storeName,
        entries = catalog.packages.mapNotNull {
            resolveCatalogPackageEntry(it, storeUrl, storeName, preferredNativeFormats, hostAbiVersion)
        },
    )
}

private fun parseSingleCatalogPackage(
    root: JsonObject,
    storeUrl: String,
    preferredNativeFormats: List<EchoPackageFormat>,
    hostAbiVersion: String,
): EchoResolvedStore? {
    val pkg = runCatching { UpdaterJson.decodeFromJsonElement<EchoCatalogPackage>(root) }.getOrNull()
        ?: return null
    val storeName = defaultStoreNameFromUrl(storeUrl)
    return EchoResolvedStore(
        storeUrl = storeUrl,
        name = storeName,
        entries = listOfNotNull(
            resolveCatalogPackageEntry(pkg, storeUrl, storeName, preferredNativeFormats, hostAbiVersion),
        ),
    )
}

private fun parseSingleStoreExtension(
    root: JsonObject,
    storeUrl: String,
    preferredNativeFormats: List<EchoPackageFormat>,
    hostAbiVersion: String,
): EchoResolvedStore? {
    val ext = runCatching { UpdaterJson.decodeFromJsonElement<EchoStoreExtension>(root) }.getOrNull()
        ?: return null
    val storeName = defaultStoreNameFromUrl(storeUrl)
    return EchoResolvedStore(
        storeUrl = storeUrl,
        name = storeName,
        entries = listOfNotNull(
            resolveStoreExtensionEntry(ext, storeUrl, storeName, preferredNativeFormats, hostAbiVersion),
        ),
    )
}

private fun resolveCatalogPackageEntry(
    pkg: EchoCatalogPackage,
    storeUrl: String,
    storeName: String,
    preferredNativeFormats: List<EchoPackageFormat>,
    hostAbiVersion: String,
): EchoResolvedExtensionCandidate? {
    if (pkg.runtime == EchoRuntimeKind.Native &&
        checkAbiCompatibility(pkg.manifest, hostAbiVersion) is AbiCompatibilityResult.Incompatible
    ) {
        return null
    }
    val download = resolveCatalogPackageDownload(pkg, preferredNativeFormats) ?: return null
    val primaryEntry = pkg.manifest.extensions.firstOrNull()
    return EchoResolvedExtensionCandidate(
        id = primaryEntry?.id ?: pkg.packageId,
        packageId = pkg.packageId,
        name = primaryEntry?.name ?: pkg.packageId,
        description = primaryEntry?.description.orEmpty(),
        version = pkg.version,
        versionCode = pkg.versionCode,
        runtime = download.format.runtime,
        iconUrl = primaryEntry?.icon?.takeIf(String::isHttpUrl),
        author = pkg.manifest.authors.firstOrNull()?.name,
        tags = primaryEntry?.tags.orEmpty(),
        adultContent = primaryEntry?.adultContent ?: EchoAdultContent.No,
        storeUrl = storeUrl,
        storeName = storeName,
        downloadUrl = download.url,
        fileName = download.fileName,
        expectedSha256 = download.sha256,
        repoOrUpdateUrl = pkg.manifest.updateUrl ?: pkg.manifest.repoUrl,
    )
}

private fun resolveStoreExtensionEntry(
    ext: EchoStoreExtension,
    storeUrl: String,
    storeName: String,
    preferredNativeFormats: List<EchoPackageFormat>,
    hostAbiVersion: String,
): EchoResolvedExtensionCandidate? {
    val nativeAbiIncompatible = ext.runtime == EchoRuntimeKind.Native &&
        ext.abiVersion != null &&
        ext.abiVersion != hostAbiVersion
    val resolvedDl = resolveStoreExtensionDownload(
        ext = ext,
        preferredNativeFormats = preferredNativeFormats,
        allowNative = !nativeAbiIncompatible,
    )
    if (nativeAbiIncompatible && resolvedDl == null) {
        return null
    }
    val fallbackRepoOrUpdate = ext.updateUrl?.trim()?.takeIf(String::isNotEmpty)
        ?: ext.repoUrl?.trim()?.takeIf(String::isNotEmpty)
    if (resolvedDl == null && fallbackRepoOrUpdate == null) return null

    val fmt = resolvedDl?.format ?: EchoPackageFormat.Wasm
    val fileName = resolvedDl?.fileName ?: EchoPackageFormat.packageFileName(
        packageId = ext.resolvedPackageId,
        extensionIds = listOf(ext.id),
        version = ext.version,
        format = fmt,
    )
    val effectiveRuntime = resolvedDl?.format?.runtime ?: ext.runtime
    return EchoResolvedExtensionCandidate(
        id = ext.id,
        packageId = ext.resolvedPackageId,
        name = ext.name,
        description = ext.description?.trim().orEmpty(),
        version = ext.version,
        versionCode = ext.versionCode,
        runtime = effectiveRuntime,
        iconUrl = ext.icon?.trim()?.takeIf(String::isNotEmpty),
        author = ext.author?.trim()?.takeIf(String::isNotEmpty),
        category = ext.category?.trim()?.lowercase()?.takeIf(String::isNotEmpty),
        tags = ext.tags,
        adultContent = ext.adultContent,
        storeUrl = storeUrl,
        storeName = storeName,
        downloadUrl = resolvedDl?.url,
        fileName = fileName,
        expectedSha256 = ext.sha256?.trim()?.takeIf(String::isNotEmpty),
        repoOrUpdateUrl = fallbackRepoOrUpdate,
    )
}

private fun resolveStoreExtensionDownload(
    ext: EchoStoreExtension,
    preferredNativeFormats: List<EchoPackageFormat>,
    allowNative: Boolean = true,
): ResolvedStoreDownload? {
    if (ext.runtime == EchoRuntimeKind.Native && allowNative) {
        for (format in preferredNativeFormats) {
            val matching = ext.downloads.entries.firstOrNull { entry ->
                EchoPackageFormat.forNativeTarget(entry.key) == format ||
                    EchoPackageFormat.fromFileName(urlFileName(entry.value)) == format
            }
            if (matching != null && matching.value.isNotBlank()) {
                val url = matching.value.trim()
                val fileName = resolvePackageFileName(url, ext.resolvedPackageId, listOf(ext.id), ext.version, format)
                return ResolvedStoreDownload(url, format, fileName)
            }
        }
    }
    val wasmFromMap = ext.downloads.entries.firstOrNull { entry ->
        entry.value.isNotBlank() && (
            entry.key.equals("wasm", ignoreCase = true) ||
                entry.key.equals("ewasm", ignoreCase = true) ||
                EchoPackageFormat.fromFileName(urlFileName(entry.value)) == EchoPackageFormat.Wasm
            )
    }?.value?.trim()
    val directUrl = ext.downloadUrl?.trim()?.takeIf(String::isNotEmpty)
    val directFormat = directUrl?.let { EchoPackageFormat.fromFileName(urlFileName(it)) }
    val selected = when {
        directUrl != null && allowNative -> {
            val inferredFormat = directFormat
                ?: if (ext.runtime == EchoRuntimeKind.Wasm) EchoPackageFormat.Wasm else null
            if (inferredFormat != null &&
                (ext.runtime != EchoRuntimeKind.Native ||
                    inferredFormat == EchoPackageFormat.Wasm ||
                    inferredFormat in preferredNativeFormats)
            ) {
                directUrl to inferredFormat
            } else {
                wasmFromMap?.let { it to EchoPackageFormat.Wasm }
            }
        }
        directUrl != null && directFormat == EchoPackageFormat.Wasm -> directUrl to EchoPackageFormat.Wasm
        wasmFromMap != null -> wasmFromMap to EchoPackageFormat.Wasm
        else -> null
    } ?: return null
    val (url, format) = selected
    val fileName = resolvePackageFileName(url, ext.resolvedPackageId, listOf(ext.id), ext.version, format)
    return ResolvedStoreDownload(url, format, fileName)
}

private fun defaultStoreNameFromUrl(storeUrl: String): String {
    val withoutQuery = storeUrl.substringBefore('#').substringBefore('?')
    val host = withoutQuery.substringAfter("://", "").substringBefore('/').substringBefore(':')
    val file = withoutQuery.substringAfterLast('/').substringBeforeLast('.')
    return when {
        file.isNotBlank() && file.lowercase() !in setOf("store", "catalog", "repo", "extensions", "index") -> file
        host.isNotBlank() -> host
        else -> "Extension Store"
    }
}

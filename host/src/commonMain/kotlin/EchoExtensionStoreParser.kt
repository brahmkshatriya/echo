package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.manifest.EchoExtensionStore
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.manifest.EchoStoreExtension
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

private data class ResolvedStoreDownload(
    val url: String,
    val fileName: String,
)

internal fun resolvePackageFileName(
    downloadUrl: String,
    packageId: String,
    extensionIds: List<String>,
    version: String,
    format: EchoPackageFormat = EchoPackageFormat.Wasm,
): String = urlFileName(downloadUrl)
    .takeIf { EchoPackageFormat.fromFileName(it) != null }
    ?: EchoPackageFormat.packageFileName(
        packageId = packageId,
        extensionIds = extensionIds,
        version = version,
        format = format,
    )

/**
 * Parses an Extension Store JSON string ([EchoExtensionStore]) into an [EchoResolvedStore].
 */
public fun parseExtensionStoreJson(
    rawJson: String,
    storeUrl: String,
): EchoResolvedStore? {
    val trimmed = rawJson.trim()
    if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
    val root = runCatching { UpdaterJson.parseToJsonElement(trimmed) }.getOrNull() as? JsonObject ?: return null

    return when {
        "extensions" in root -> parseStoreObject(root, storeUrl)
        "id" in root && "version" in root -> parseSingleStoreExtension(root, storeUrl)
        else -> null
    }
}

public fun ExtractedEchoPackage.toExtensionCandidate(
    sourceUrl: String? = null,
    stagedPackageId: String? = null,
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
        stagedPackageId = stagedPackageId,
        requiresNativeDriver = manifest.extensions.any { it.permissions.nativeDriver } ||
            manifest.artifacts.drivers.isNotEmpty(),
    )
}

private fun parseStoreObject(
    root: JsonObject,
    storeUrl: String,
): EchoResolvedStore? {
    val store = runCatching { UpdaterJson.decodeFromJsonElement<EchoExtensionStore>(root) }.getOrNull()
        ?: return null
    val storeName = store.name.trim().ifBlank { defaultStoreNameFromUrl(storeUrl) }
    return EchoResolvedStore(
        storeUrl = storeUrl,
        name = storeName,
        description = store.description?.trim()?.takeIf(String::isNotEmpty),
        iconUrl = store.icon?.trim()?.takeIf(String::isNotEmpty),
        entries = store.extensions.mapNotNull { resolveStoreExtensionEntry(it, storeUrl, storeName) },
    )
}

private fun parseSingleStoreExtension(
    root: JsonObject,
    storeUrl: String,
): EchoResolvedStore? {
    val ext = runCatching { UpdaterJson.decodeFromJsonElement<EchoStoreExtension>(root) }.getOrNull()
        ?: return null
    val storeName = defaultStoreNameFromUrl(storeUrl)
    return EchoResolvedStore(
        storeUrl = storeUrl,
        name = storeName,
        entries = listOfNotNull(resolveStoreExtensionEntry(ext, storeUrl, storeName)),
    )
}

private fun resolveStoreExtensionEntry(
    ext: EchoStoreExtension,
    storeUrl: String,
    storeName: String,
): EchoResolvedExtensionCandidate? {
    val directUrl = ext.downloadUrl?.trim()?.takeIf(String::isNotEmpty)
    val resolvedDl = directUrl?.let { url ->
        ResolvedStoreDownload(
            url = url,
            fileName = resolvePackageFileName(
                downloadUrl = url,
                packageId = ext.resolvedPackageId,
                extensionIds = listOf(ext.id),
                version = ext.version,
            ),
        )
    }
    val fallbackRepoOrUpdate = ext.updateUrl?.trim()?.takeIf(String::isNotEmpty)
        ?: ext.repoUrl?.trim()?.takeIf(String::isNotEmpty)
    if (resolvedDl == null && fallbackRepoOrUpdate == null) return null

    val fileName = resolvedDl?.fileName ?: EchoPackageFormat.packageFileName(
        packageId = ext.resolvedPackageId,
        extensionIds = listOf(ext.id),
        version = ext.version,
        format = EchoPackageFormat.Wasm,
    )
    return EchoResolvedExtensionCandidate(
        id = ext.id,
        packageId = ext.resolvedPackageId,
        name = ext.name,
        description = ext.description?.trim().orEmpty(),
        version = ext.version,
        versionCode = ext.versionCode,
        runtime = EchoRuntimeKind.Wasm,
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

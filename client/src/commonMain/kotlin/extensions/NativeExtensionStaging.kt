package dev.brahmkshatriya.echo.app.extensions

private val UNSAFE_STAGING_CHARS = Regex("[^A-Za-z0-9._-]")

/**
 * Shared path/key conventions for staging dynamically loaded native extension binaries across
 * Android and Desktop native loaders.
 */
internal object NativeExtensionStaging {
    fun cacheKey(packageId: String, sha256: String): String =
        "$packageId:${sha256.lowercase()}"

    fun safePackageDirName(packageId: String): String =
        packageId.replace(UNSAFE_STAGING_CHARS, "_").ifBlank { "extension" }

    fun shortHashDirName(sha256: String): String =
        sha256.lowercase().take(16).ifEmpty { "unhashed" }

    fun artifactFileName(archivePath: String, defaultName: String): String =
        archivePath.substringAfterLast('/').substringAfterLast('\\').ifBlank { defaultName }
}

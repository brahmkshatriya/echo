package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.kmpstorage.KmpStorage

internal expect suspend fun readBackupDatabaseFiles(
    storage: KmpStorage,
    prefixes: List<String>,
): Map<String, ByteArray>

internal expect suspend fun replaceBackupDatabaseFiles(
    storage: KmpStorage,
    prefixes: List<String>,
    files: Map<String, ByteArray>,
)

internal fun isAllowedBackupDbFileName(
    fileName: String,
    prefixes: List<String>,
): Boolean {
    if (fileName.isBlank() || '/' in fileName || '\\' in fileName || fileName == "." || fileName == "..") {
        return false
    }
    if (fileName.startsWith(".kmpstorage.tmp.")) return false
    if (prefixes.none { fileName.startsWith(it) }) return false
    val lower = fileName.lowercase()
    return lower.endsWith(".db") || lower.endsWith(".db-wal")
}

internal fun isDeletableBackupDbFileName(
    fileName: String,
    prefixes: List<String>,
): Boolean {
    if (fileName.isBlank() || '/' in fileName || '\\' in fileName) return false
    if (prefixes.none { fileName.startsWith(it) }) return false
    val lower = fileName.lowercase()
    return lower.endsWith(".db") ||
        lower.endsWith(".db-wal") ||
        lower.endsWith(".db-shm") ||
        lower.endsWith(".db-journal")
}

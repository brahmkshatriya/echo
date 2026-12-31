package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.kmpstorage.InMemoryKmpStorage
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.KmpStorageArea
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

private fun resolvePersistentDbDir(storage: KmpStorage): Path? {
    if (storage is InMemoryKmpStorage) return null
    val base = storage.dirs.dirFor(KmpStorageArea.Persistent).trimEnd('/', '\\')
    if (base.isEmpty() || base.startsWith("mem://")) return null
    return Path("$base/db")
}

internal actual suspend fun readBackupDatabaseFiles(
    storage: KmpStorage,
    prefixes: List<String>,
): Map<String, ByteArray> {
    if (prefixes.isEmpty()) return emptyMap()
    val dbDir = resolvePersistentDbDir(storage) ?: return emptyMap()
    if (!SystemFileSystem.exists(dbDir)) return emptyMap()
    val dirMeta = SystemFileSystem.metadataOrNull(dbDir) ?: return emptyMap()
    if (!dirMeta.isDirectory) return emptyMap()
    val out = linkedMapOf<String, ByteArray>()
    for (entry in SystemFileSystem.list(dbDir).sortedBy { it.name }) {
        val name = entry.name
        if (!isAllowedBackupDbFileName(name, prefixes)) continue
        val meta = SystemFileSystem.metadataOrNull(entry) ?: continue
        if (!meta.isRegularFile) continue
        val bytes = SystemFileSystem.source(entry).buffered().use { it.readByteArray() }
        if (name.lowercase().endsWith(".db-wal") && bytes.isEmpty()) continue
        out[name] = bytes
    }
    return out
}

internal actual suspend fun replaceBackupDatabaseFiles(
    storage: KmpStorage,
    prefixes: List<String>,
    files: Map<String, ByteArray>,
) {
    if (prefixes.isEmpty()) return
    val dbDir = resolvePersistentDbDir(storage) ?: return
    if (SystemFileSystem.exists(dbDir) && SystemFileSystem.metadataOrNull(dbDir)?.isDirectory == true) {
        for (entry in SystemFileSystem.list(dbDir)) {
            if (isDeletableBackupDbFileName(entry.name, prefixes)) {
                SystemFileSystem.delete(entry, mustExist = false)
            }
        }
    }
    if (files.isEmpty()) return
    SystemFileSystem.createDirectories(dbDir, mustCreate = false)
    for ([name, bytes] in files) {
        require(isAllowedBackupDbFileName(name, prefixes)) {
            "Invalid backup database filename: '$name'"
        }
        val target = Path(dbDir, name)
        val tmp = Path(dbDir, ".kmpstorage.tmp.$name")
        try {
            SystemFileSystem.sink(tmp, append = false).buffered().use { it.write(bytes) }
            SystemFileSystem.atomicMove(tmp, target)
        } catch (err: Throwable) {
            try {
                SystemFileSystem.delete(tmp, mustExist = false)
            } catch (_: Throwable) {
                // Best-effort cleanup of temp file before rethrowing the write/move error.
            }
            throw err
        }
    }
}

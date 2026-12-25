package dev.brahmkshatriya.echo.host

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

internal actual fun readZipArchiveEntries(zipBytes: ByteArray): Map<String, ByteArray> {
    val entries = linkedMapOf<String, ByteArray>()
    var entryCount = 0
    var totalBytes = 0L
    val buffer = ByteArray(8_192)
    ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
            entryCount++
            require(entryCount <= MAX_ZIP_ENTRIES) {
                "ZIP archive exceeds maximum entry count ($MAX_ZIP_ENTRIES)"
            }
            if (!entry.isDirectory) {
                val normalized = normalizeArchiveEntryPath(entry.name)
                if (normalized != null) {
                    val data = readBoundedZipEntry(zis, buffer, normalized, entry.size, totalBytes)
                    totalBytes += data.size.toLong()
                    entries[normalized] = data
                }
            }
            zis.closeEntry()
            entry = zis.nextEntry
        }
    }
    return entries
}

private fun readBoundedZipEntry(
    zis: ZipInputStream,
    buffer: ByteArray,
    entryName: String,
    declaredSize: Long,
    totalBeforeEntry: Long,
): ByteArray {
    if (declaredSize > MAX_ZIP_ENTRY_BYTES) {
        throw IllegalArgumentException(
            "ZIP entry '$entryName' exceeds maximum size ($MAX_ZIP_ENTRY_BYTES bytes)",
        )
    }
    val out = ByteArrayOutputStream()
    var entryBytes = 0L
    while (true) {
        val read = zis.read(buffer)
        if (read < 0) break
        entryBytes += read
        require(entryBytes <= MAX_ZIP_ENTRY_BYTES) {
            "ZIP entry '$entryName' exceeds maximum uncompressed size ($MAX_ZIP_ENTRY_BYTES bytes)"
        }
        require(totalBeforeEntry + entryBytes <= MAX_ZIP_TOTAL_BYTES) {
            "ZIP archive exceeds maximum total uncompressed size ($MAX_ZIP_TOTAL_BYTES bytes)"
        }
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

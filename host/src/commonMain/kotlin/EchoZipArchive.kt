package dev.brahmkshatriya.echo.host

private const val MAX_WRITE_ZIP_ENTRIES: Int = 65_535

/**
 * Reads all entries from a ZIP archive [zipBytes], validating path safety, uncompressed size
 * budgets, and CRC-32 checksums. Supports STORED, DEFLATE, and ZSTD entries.
 */
public fun readEchoZipArchive(zipBytes: ByteArray): Map<String, ByteArray> {
    require(isZipArchiveBytes(zipBytes)) { "Not a valid ZIP archive" }
    return readZipArchiveEntries(zipBytes)
}

/**
 * Writes [entries] into a standard PKZIP archive (STORED method, UTF-8 filenames, CRC-32).
 * Entry keys are normalized and validated against path traversal before writing.
 */
public fun writeEchoZipArchive(entries: Map<String, ByteArray>): ByteArray {
    require(entries.size <= MAX_WRITE_ZIP_ENTRIES) {
        "ZIP archive cannot contain more than $MAX_WRITE_ZIP_ENTRIES entries"
    }
    val prepared = entries.entries
        .map { [rawPath, data] ->
            val normalized = normalizeArchiveEntryPath(rawPath)
                ?: throw IllegalArgumentException("Invalid ZIP entry path: '$rawPath'")
            PreparedZipEntry(
                path = normalized,
                nameBytes = normalized.encodeToByteArray(),
                data = data,
                crc = crc32Platform(data),
            )
        }
        .sortedBy { it.path }

    var localTotal = 0L
    var centralTotal = 0L
    for (entry in prepared) {
        require(entry.nameBytes.size <= 0xffff) { "ZIP entry path too long: '${entry.path}'" }
        localTotal += 30L + entry.nameBytes.size + entry.data.size
        centralTotal += 46L + entry.nameBytes.size
    }
    val totalSizeLong = localTotal + centralTotal + 22L
    require(totalSizeLong <= Int.MAX_VALUE.toLong()) { "ZIP archive exceeds maximum supported size" }

    val writer = ZipByteWriter(totalSizeLong.toInt())
    val localOffsets = IntArray(prepared.size)

    for (index in prepared.indices) {
        val entry = prepared[index]
        localOffsets[index] = writer.position
        writeLocalFileHeader(writer, entry)
        writer.writeBytes(entry.data)
    }

    val cdStart = writer.position
    for (index in prepared.indices) {
        writeCentralDirectoryHeader(writer, prepared[index], localOffsets[index])
    }
    val cdSize = writer.position - cdStart

    writer.writeU32(0x06054b50L)
    writer.writeU16(0)
    writer.writeU16(0)
    writer.writeU16(prepared.size)
    writer.writeU16(prepared.size)
    writer.writeU32(cdSize.toLong())
    writer.writeU32(cdStart.toLong())
    writer.writeU16(0)

    return writer.toByteArray()
}

private class PreparedZipEntry(
    val path: String,
    val nameBytes: ByteArray,
    val data: ByteArray,
    val crc: Long,
)

private fun writeLocalFileHeader(writer: ZipByteWriter, entry: PreparedZipEntry) {
    val size = entry.data.size.toLong()
    writer.writeU32(0x04034b50L)
    writer.writeU16(20)
    writer.writeU16(0x0800)
    writer.writeU16(0)
    writer.writeU16(0)
    writer.writeU16(0)
    writer.writeU32(entry.crc)
    writer.writeU32(size)
    writer.writeU32(size)
    writer.writeU16(entry.nameBytes.size)
    writer.writeU16(0)
    writer.writeBytes(entry.nameBytes)
}

private fun writeCentralDirectoryHeader(
    writer: ZipByteWriter,
    entry: PreparedZipEntry,
    localOffset: Int,
) {
    val size = entry.data.size.toLong()
    writer.writeU32(0x02014b50L)
    writer.writeU16(20)
    writer.writeU16(20)
    writer.writeU16(0x0800)
    writer.writeU16(0)
    writer.writeU16(0)
    writer.writeU16(0)
    writer.writeU32(entry.crc)
    writer.writeU32(size)
    writer.writeU32(size)
    writer.writeU16(entry.nameBytes.size)
    writer.writeU16(0)
    writer.writeU16(0)
    writer.writeU16(0)
    writer.writeU16(0)
    writer.writeU32(0L)
    writer.writeU32(localOffset.toLong())
    writer.writeBytes(entry.nameBytes)
}

private class ZipByteWriter(capacity: Int) {
    private val buffer = ByteArray(capacity)
    var position: Int = 0
        private set

    fun writeU16(value: Int) {
        buffer[position++] = (value and 0xff).toByte()
        buffer[position++] = ((value ushr 8) and 0xff).toByte()
    }

    fun writeU32(value: Long) {
        buffer[position++] = (value and 0xffL).toByte()
        buffer[position++] = ((value ushr 8) and 0xffL).toByte()
        buffer[position++] = ((value ushr 16) and 0xffL).toByte()
        buffer[position++] = ((value ushr 24) and 0xffL).toByte()
    }

    fun writeBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        bytes.copyInto(buffer, destinationOffset = position)
        position += bytes.size
    }

    fun toByteArray(): ByteArray = if (position == buffer.size) buffer else buffer.copyOf(position)
}

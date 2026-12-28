package dev.brahmkshatriya.echo.app.errors

import dev.brahmkshatriya.echo.app.platform.ECHO_APP_NAME
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_VERSION
import dev.brahmkshatriya.echo.app.platform.ECHO_SDK_VERSION
import dev.brahmkshatriya.echo.app.platform.currentEpochMillis
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.echo.app.storage.CrashLogEntry
import dev.brahmkshatriya.echo.app.storage.CrashLogSource

internal class ZipArchiveEntry(
    val path: String,
    val bytes: ByteArray,
    val modifiedAtMs: Long,
)

private const val LOCAL_FILE_HEADER_SIG: Int = 0x04034B50
private const val CENTRAL_DIR_HEADER_SIG: Int = 0x02014B50
private const val EOCD_SIG: Int = 0x06054B50
private const val ZIP_VERSION_20: Int = 20
private const val ZIP_FLAG_UTF8: Int = 0x0800
private const val ZIP_METHOD_STORED: Int = 0

private val CRC32_TABLE: IntArray = IntArray(256) { index ->
    var c = index
    repeat(8) {
        c = if ((c and 1) != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1
    }
    c
}

internal fun buildCrashLogsZip(
    entries: List<CrashLogEntry>,
    extensionNamesById: Map<String, String> = emptyMap(),
    extensionSdkVersionsById: Map<String, String?> = emptyMap(),
    filterLabel: String = "All",
    exportedAtMs: Long = currentEpochMillis(),
    appVersion: String = ECHO_APP_VERSION,
    sdkVersion: String = ECHO_SDK_VERSION,
    platformName: String = getPlatform().name,
    deviceName: String = getPlatform().deviceName,
): ByteArray {
    val usedPaths = hashSetOf<String>()
    val fileRows = mutableListOf<Pair<String, CrashLogEntry>>()
    val zipEntries = mutableListOf<ZipArchiveEntry>()

    for (entry in entries) {
        val basePath = buildCrashZipEntryPath(entry)
        val uniquePath = deduplicateZipPath(basePath, usedPaths)
        fileRows += uniquePath to entry
        val resolvedExtName = entry.extensionId?.let(extensionNamesById::get)
        val resolvedExtSdk = entry.extensionId?.let(extensionSdkVersionsById::get)
        val textBytes = formatCrashLogDocument(entry, resolvedExtName, resolvedExtSdk).encodeToByteArray()
        zipEntries += ZipArchiveEntry(
            path = uniquePath,
            bytes = textBytes,
            modifiedAtMs = entry.createdAtMs,
        )
    }

    val readmeBytes = buildCrashExportSummary(
        fileRows = fileRows,
        extensionNamesById = extensionNamesById,
        filterLabel = filterLabel,
        exportedAtMs = exportedAtMs,
        appVersion = appVersion,
        sdkVersion = sdkVersion,
        platformName = platformName,
        deviceName = deviceName,
    ).encodeToByteArray()

    val orderedEntries = listOf(
        ZipArchiveEntry(
            path = "README.txt",
            bytes = readmeBytes,
            modifiedAtMs = exportedAtMs,
        ),
    ) + zipEntries

    return encodeStoredZipArchive(orderedEntries)
}

internal fun suggestedCrashLogsZipFileName(
    filterLabel: String?,
    nowMs: Long = currentEpochMillis(),
): String {
    val stamp = formatFileTimestamp(nowMs)
    val suffix = filterLabel
        ?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        ?.let { "-${sanitizeZipSegment(it, "filtered")}" }
        .orEmpty()
    return "echo-crash-logs$suffix-$stamp.zip"
}

internal fun encodeStoredZipArchive(entries: List<ZipArchiveEntry>): ByteArray {
    val out = ByteSink()
    val centralHeaders = mutableListOf<CentralRecord>()

    for (entry in entries) {
        val normalizedPath = entry.path.replace('\\', '/').trimStart('/')
        val nameBytes = normalizedPath.encodeToByteArray()
        val data = entry.bytes
        val crc = computeCrc32(data)
        val dosDateTime = encodeDosDateTime(entry.modifiedAtMs)
        val localOffset = out.size

        out.writeIntLe(LOCAL_FILE_HEADER_SIG)
        out.writeShortLe(ZIP_VERSION_20)
        out.writeShortLe(ZIP_FLAG_UTF8)
        out.writeShortLe(ZIP_METHOD_STORED)
        out.writeShortLe(dosDateTime.time)
        out.writeShortLe(dosDateTime.date)
        out.writeIntLe(crc)
        out.writeIntLe(data.size)
        out.writeIntLe(data.size)
        out.writeShortLe(nameBytes.size)
        out.writeShortLe(0)
        out.writeBytes(nameBytes)
        out.writeBytes(data)

        centralHeaders += CentralRecord(
            nameBytes = nameBytes,
            crc32 = crc,
            size = data.size,
            dosTime = dosDateTime.time,
            dosDate = dosDateTime.date,
            localHeaderOffset = localOffset,
        )
    }

    val centralDirOffset = out.size
    for (record in centralHeaders) {
        out.writeIntLe(CENTRAL_DIR_HEADER_SIG)
        out.writeShortLe(ZIP_VERSION_20)
        out.writeShortLe(ZIP_VERSION_20)
        out.writeShortLe(ZIP_FLAG_UTF8)
        out.writeShortLe(ZIP_METHOD_STORED)
        out.writeShortLe(record.dosTime)
        out.writeShortLe(record.dosDate)
        out.writeIntLe(record.crc32)
        out.writeIntLe(record.size)
        out.writeIntLe(record.size)
        out.writeShortLe(record.nameBytes.size)
        out.writeShortLe(0)
        out.writeShortLe(0)
        out.writeShortLe(0)
        out.writeShortLe(0)
        out.writeIntLe(0)
        out.writeIntLe(record.localHeaderOffset)
        out.writeBytes(record.nameBytes)
    }
    val centralDirSize = out.size - centralDirOffset

    out.writeIntLe(EOCD_SIG)
    out.writeShortLe(0)
    out.writeShortLe(0)
    out.writeShortLe(centralHeaders.size)
    out.writeShortLe(centralHeaders.size)
    out.writeIntLe(centralDirSize)
    out.writeIntLe(centralDirOffset)
    out.writeShortLe(0)

    return out.toByteArray()
}

internal fun computeCrc32(bytes: ByteArray): Int {
    var crc = -1
    for (b in bytes) {
        crc = (crc ushr 8) xor CRC32_TABLE[(crc xor (b.toInt() and 0xFF)) and 0xFF]
    }
    return crc.inv()
}

private fun buildCrashZipEntryPath(entry: CrashLogEntry): String {
    val stamp = formatFileTimestamp(entry.createdAtMs)
    val kindSlug = sanitizeZipSegment(entry.kind.name, "error")
    val fileName = "${stamp}_${kindSlug}_${entry.id}.txt"
    return when (entry.source) {
        CrashLogSource.App -> "app/$fileName"
        CrashLogSource.Extension -> {
            val extFolder = sanitizeZipSegment(
                entry.extensionId ?: entry.extensionName ?: "unknown",
                fallback = "extension",
            )
            "extensions/$extFolder/$fileName"
        }
    }
}

private fun deduplicateZipPath(path: String, used: MutableSet<String>): String {
    if (used.add(path)) return path
    val dot = path.lastIndexOf('.')
    val stem = if (dot > 0) path.substring(0, dot) else path
    val ext = if (dot > 0) path.substring(dot) else ""
    var counter = 2
    while (true) {
        val candidate = "${stem}_$counter$ext"
        if (used.add(candidate)) return candidate
        counter++
    }
}

private fun buildCrashExportSummary(
    fileRows: List<Pair<String, CrashLogEntry>>,
    extensionNamesById: Map<String, String>,
    filterLabel: String,
    exportedAtMs: Long,
    appVersion: String,
    sdkVersion: String,
    platformName: String,
    deviceName: String,
): String = buildString {
    val appCount = fileRows.count { it.second.source == CrashLogSource.App }
    val extCount = fileRows.size - appCount
    appendLine("Echo Crash Logs Export")
    appendLine("======================")
    appendLine("Exported: ${formatUtcIsoTimestamp(exportedAtMs)}")
    appendLine("App: $ECHO_APP_NAME $appVersion")
    appendLine("SDK: $sdkVersion")
    appendLine("Platform: $platformName")
    appendLine("Device: $deviceName")
    appendLine("Selection: $filterLabel")
    appendLine("Total logs: ${fileRows.size} (App: $appCount, Extensions: $extCount)")
    appendLine()
    appendLine("Included files:")
    for ([path, entry] in fileRows) {
        val sourceLabel = entry.sourceDisplayName(entry.extensionId?.let(extensionNamesById::get))
        appendLine("- $path | ${formatUtcIsoTimestamp(entry.createdAtMs)} | $sourceLabel | ${entry.kind.label} | ${entry.title}")
    }
}

private data class DosDateTime(val date: Int, val time: Int)

private fun encodeDosDateTime(epochMillis: Long): DosDateTime {
    val dt = epochMillisToUtcDateTime(epochMillis)
    val dosYear = (dt.year - 1980).coerceIn(0, 127)
    val dosDate = (dosYear shl 9) or (dt.month.coerceIn(1, 12) shl 5) or dt.day.coerceIn(1, 31)
    val dosTime = (dt.hour.coerceIn(0, 23) shl 11) or
        (dt.minute.coerceIn(0, 59) shl 5) or
        ((dt.second.coerceIn(0, 59)) / 2)
    return DosDateTime(date = dosDate, time = dosTime)
}

private class CentralRecord(
    val nameBytes: ByteArray,
    val crc32: Int,
    val size: Int,
    val dosTime: Int,
    val dosDate: Int,
    val localHeaderOffset: Int,
)

private class ByteSink(initialCapacity: Int = 4096) {
    private var buffer = ByteArray(initialCapacity)
    var size: Int = 0
        private set

    fun writeShortLe(value: Int) {
        ensureCapacity(2)
        buffer[size++] = (value and 0xFF).toByte()
        buffer[size++] = ((value ushr 8) and 0xFF).toByte()
    }

    fun writeIntLe(value: Int) {
        ensureCapacity(4)
        buffer[size++] = (value and 0xFF).toByte()
        buffer[size++] = ((value ushr 8) and 0xFF).toByte()
        buffer[size++] = ((value ushr 16) and 0xFF).toByte()
        buffer[size++] = ((value ushr 24) and 0xFF).toByte()
    }

    fun writeBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        ensureCapacity(bytes.size)
        bytes.copyInto(buffer, destinationOffset = size)
        size += bytes.size
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    private fun ensureCapacity(extra: Int) {
        val required = size + extra
        if (required <= buffer.size) return
        var newSize = buffer.size * 2
        while (newSize < required) newSize *= 2
        buffer = buffer.copyOf(newSize)
    }
}

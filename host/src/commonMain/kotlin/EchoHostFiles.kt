package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.models.EchoFileSliceResult
import dev.brahmkshatriya.echo.models.ImageSource
import kotlin.time.Clock

public typealias EchoFolderPicker = suspend (extensionId: String, title: String?, initialPath: String?) -> String?

public expect fun createPlatformHostFiles(
    packageId: String,
    extensionId: String,
    storage: EchoStorage,
    folderPicker: EchoFolderPicker? = null,
    folderPickerProvider: (() -> EchoFolderPicker?)? = null,
): EchoFiles

internal const val MAX_RANGE_READ_BYTES: Int = 8 * 1024 * 1024
internal const val MAX_COVER_EXTRACT_BYTES: Int = 16 * 1024 * 1024
internal const val MAX_TEXT_READ_BYTES: Int = 1024 * 1024
internal const val MAX_SCAN_DIRECTORY_DEPTH: Int = 32
internal const val MAX_SCAN_CHUNK_ENTRIES: Int = 1000

private const val FILE_URI_HEX: String = "0123456789ABCDEF"
private val IMAGE_FILE_EXTENSIONS: Set<String> = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

internal fun hostFilesNowMs(): Long = Clock.System.now().toEpochMilliseconds()

internal enum class HostMatchedFileKind {
    Audio,
    Cover,
    Lyric,
}

internal class HostScanFilter(
    audioExtensions: Set<String>,
    coverFileNames: Set<String>,
    lyricExtensions: Set<String>,
) {
    val audioExts: Set<String> = normalizeExtensions(audioExtensions)
    val lyricExts: Set<String> = normalizeExtensions(lyricExtensions)
    val coverNames: Set<String> = coverFileNames
        .mapNotNullTo(hashSetOf()) { it.trim().lowercase().takeIf(String::isNotEmpty) }

    fun classify(fileName: String): HostMatchedFileKind? {
        val ext = fileExtensionLower(fileName)
        if (ext.isNotEmpty() && ext in audioExts) return HostMatchedFileKind.Audio
        if (ext.isNotEmpty() && ext in lyricExts) return HostMatchedFileKind.Lyric
        if (coverNames.isNotEmpty() && matchesCoverName(fileName, ext)) return HostMatchedFileKind.Cover
        return null
    }

    private fun matchesCoverName(fileName: String, ext: String): Boolean {
        val lower = fileName.lowercase()
        if (lower in coverNames) return true
        if (ext !in IMAGE_FILE_EXTENSIONS) return false
        val base = lower.substringBeforeLast('.')
        return base in coverNames
    }

    private fun normalizeExtensions(raw: Set<String>): Set<String> = raw
        .mapNotNullTo(hashSetOf()) { it.trim().trimStart('.').lowercase().takeIf(String::isNotEmpty) }
}

internal fun fileExtensionLower(fileName: String): String {
    val dot = fileName.lastIndexOf('.')
    if (dot <= 0 || dot >= fileName.length - 1) return ""
    return fileName.substring(dot + 1).lowercase()
}

/**
 * Validates and normalizes a root-relative POSIX path, rejecting NUL bytes, leading `/` or `\`,
 * backslashes, Windows drive prefixes, and `..` traversal segments.
 */
internal fun normalizeRelativePath(raw: String): String? {
    if (raw.isEmpty() || '\u0000' in raw) return null
    if (raw.startsWith('/') || raw.startsWith('\\') || '\\' in raw) return null
    val parts = raw.split('/')
    val clean = ArrayList<String>(parts.size)
    for (part in parts) {
        if (part.isEmpty() || part == ".") continue
        if (part == "..") return null
        clean += part
    }
    if (clean.isEmpty()) return null
    val first = clean[0]
    if (first.length >= 2 && isAsciiLetter(first[0]) && first[1] == ':') return null
    return clean.joinToString("/")
}

internal fun validateSafeCacheSubdir(subdir: String): String =
    validateSafeSingleSegment(subdir, "cacheSubdir")

internal fun validateSafeCacheKey(key: String): String =
    validateSafeSingleSegment(key, "cacheKey")

private fun validateSafeSingleSegment(raw: String, label: String): String {
    val clean = raw.trim()
    require(clean.isNotEmpty() && clean == raw) {
        "$label must not be blank or have surrounding whitespace: '$raw'"
    }
    require('\u0000' !in clean) { "$label must not contain NUL bytes" }
    require('/' !in clean && '\\' !in clean && ".." !in clean && clean != ".") {
        "$label contains forbidden path characters: '$raw'"
    }
    return clean
}

internal fun fnv1a64Hex(text: String): String = fnv1a64Hex(text.encodeToByteArray())

internal fun fnv1a64Hex(bytes: ByteArray): String {
    var hash = -0x340d631b7bdddcdbL
    for (b in bytes) {
        hash = hash xor (b.toLong() and 0xFFL)
        hash *= 0x100000001b3L
    }
    return hash.toULong().toString(16).padStart(16, '0')
}

internal fun detectImageMimeType(bytes: ByteArray): String? = when {
    bytes.size >= 4 &&
        bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte() -> "image/png"
    bytes.size >= 3 &&
        bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xD8.toByte() &&
        bytes[2] == 0xFF.toByte() -> "image/jpeg"
    bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() -> "image/webp"
    bytes.size >= 6 &&
        bytes[0] == 'G'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == '8'.code.toByte() &&
        (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
        bytes[5] == 'a'.code.toByte() -> "image/gif"
    bytes.size >= 14 &&
        bytes[0] == 'B'.code.toByte() &&
        bytes[1] == 'M'.code.toByte() &&
        bytes[6] == 0.toByte() && bytes[7] == 0.toByte() &&
        bytes[8] == 0.toByte() && bytes[9] == 0.toByte() -> "image/bmp"
    else -> null
}

internal fun extensionForImageMime(mime: String): String = when (mime.lowercase()) {
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "image/bmp" -> "bmp"
    else -> "jpg"
}

internal fun mimeTypeForImageExtension(fileNameOrKey: String): String =
    when (fileExtensionLower(fileNameOrKey)) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }

internal fun guessAudioMimeType(fileName: String): String? = when (fileExtensionLower(fileName)) {
    "mp3" -> "audio/mpeg"
    "flac" -> "audio/flac"
    "ogg", "oga", "spx" -> "audio/ogg"
    "opus" -> "audio/opus"
    "m4a", "m4b", "m4p", "mp4", "alac" -> "audio/mp4"
    "aac" -> "audio/aac"
    "wav", "wave" -> "audio/wav"
    "aif", "aiff", "aifc" -> "audio/aiff"
    "mka" -> "audio/x-matroska"
    "webm" -> "audio/webm"
    "wma" -> "audio/x-ms-wma"
    "wv" -> "audio/x-wavpack"
    "ape" -> "audio/x-ape"
    "dsf" -> "audio/dsf"
    "dff" -> "audio/dff"
    "mpc" -> "audio/x-musepack"
    "tta" -> "audio/x-tta"
    else -> null
}

internal fun isFileUri(uri: String): Boolean = uri.startsWith("file://", ignoreCase = true)

internal fun normalizeFilesystemRootPath(rawPath: String): String {
    val slashPath = rawPath.replace('\\', '/')
    if (slashPath.isEmpty()) return ""
    if (slashPath.all { it == '/' }) return "/"
    val trimmed = slashPath.trimEnd('/')
    if (trimmed.length == 2 && isAsciiLetter(trimmed[0]) && trimmed[1] == ':') {
        return "$trimmed/"
    }
    return trimmed
}

internal fun joinChildPath(parent: String, childName: String): String =
    if (parent.endsWith('/')) "$parent$childName" else "$parent/$childName"

internal fun pathToFileUri(path: String): String {
    val slashPath = path.replace('\\', '/')
    val isUnc = slashPath.startsWith("//")
    val isWindowsDrive = slashPath.length >= 2 && isAsciiLetter(slashPath[0]) && slashPath[1] == ':'
    val uriPath = when {
        isUnc -> slashPath.removePrefix("//")
        isWindowsDrive -> "/$slashPath"
        slashPath.startsWith('/') -> slashPath
        else -> "/$slashPath"
    }
    val bytes = uriPath.encodeToByteArray()
    val sb = StringBuilder("file://".length + bytes.size + 16)
    sb.append("file://")
    for (i in bytes.indices) {
        val b = bytes[i].toInt() and 0xFF
        val isDriveColon = isWindowsDrive && i == 2 && b == ':'.code
        if (isSafeFileUriByte(b) || isDriveColon) {
            sb.append(b.toChar())
        } else {
            sb.append('%')
            sb.append(FILE_URI_HEX[(b ushr 4) and 0x0F])
            sb.append(FILE_URI_HEX[b and 0x0F])
        }
    }
    return sb.toString()
}

internal fun fileUriToPath(uri: String): String? {
    if (!isFileUri(uri)) return null
    val raw = uri.substring("file://".length)
    val decoded = percentDecode(raw)
    if (decoded.isEmpty() || '\u0000' in decoded) return null
    if (decoded.length >= 3 && decoded[0] == '/' && isAsciiLetter(decoded[1]) && decoded[2] == ':') {
        return decoded.substring(1)
    }
    if (decoded[0] == '/') return decoded
    if (decoded.startsWith("localhost/", ignoreCase = true)) {
        val afterHost = decoded.substring("localhost".length)
        return if (afterHost.length >= 3 && isAsciiLetter(afterHost[1]) && afterHost[2] == ':') {
            afterHost.substring(1)
        } else {
            afterHost
        }
    }
    return "//$decoded"
}

internal fun decodeTextWithCharsetFallback(bytes: ByteArray, length: Int = bytes.size): String {
    val len = length.coerceIn(0, bytes.size)
    if (len == 0) return ""
    if (len >= 3 &&
        bytes[0] == 0xEF.toByte() &&
        bytes[1] == 0xBB.toByte() &&
        bytes[2] == 0xBF.toByte()
    ) {
        return decodeStrictUtf8OrLatin1(bytes, 3, len)
    }
    if (len >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
        return decodeUtf16AfterBom(bytes, len, bigEndian = false)
    }
    if (len >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return decodeUtf16AfterBom(bytes, len, bigEndian = true)
    }
    return decodeStrictUtf8OrLatin1(bytes, 0, len)
}

internal suspend fun buildHostFileSliceResult(
    fileSize: Long,
    headBytes: Int,
    tailBytes: Int,
    parseOggGranule: Boolean,
    readSlice: suspend (offset: Long, length: Int) -> ByteArray,
): EchoFileSliceResult {
    if (fileSize <= 0L) return EchoFileSliceResult(fileSize = fileSize.coerceAtLeast(0L))
    val clampedHead = headBytes.coerceIn(0, MAX_RANGE_READ_BYTES)
    val clampedTail = tailBytes.coerceIn(0, MAX_RANGE_READ_BYTES)
    val headLen = minOf(clampedHead.toLong(), fileSize).toInt()
    val head = if (headLen > 0) readSlice(0L, headLen) else ByteArray(0)

    val tailLen = minOf(clampedTail.toLong(), fileSize).toInt()
    val tailOffset = if (tailLen > 0) (fileSize - tailLen.toLong()).coerceAtLeast(0L) else 0L
    val tail = when {
        tailLen <= 0 -> ByteArray(0)
        tailOffset + tailLen.toLong() <= head.size.toLong() ->
            head.copyOfRange(tailOffset.toInt(), tailOffset.toInt() + tailLen)
        else -> readSlice(tailOffset, tailLen)
    }

    val oggInfo = if (parseOggGranule) {
        HostOggHeaderReader.readOggSliceInfo(
            initialHead = head,
            initialTail = tail,
            fileSize = fileSize,
            readRange = readSlice,
        )
    } else {
        null
    }

    return EchoFileSliceResult(
        head = head,
        tail = tail,
        tailOffset = tailOffset,
        fileSize = fileSize,
        oggHeaderBytes = oggInfo?.headerBytes,
        oggTailGranule = oggInfo?.tailGranule,
    )
}

internal suspend fun echoStorageEntryExists(
    storage: EchoStorage,
    area: EchoStorage.StorageArea,
    safeSubdir: String,
    safeKey: String,
): Boolean = if (storage is KmpStorageEchoStorage) {
    storage.exists(area, "$safeSubdir/$safeKey")
} else {
    safeKey in storage.list(area, safeSubdir)
}

internal suspend fun extractImageSliceToCache(
    storage: EchoStorage,
    cacheSubdir: String,
    offset: Long,
    length: Int,
    readSlice: suspend () -> ByteArray,
    writeMirrorFile: suspend (safeSubdir: String, safeKey: String, bytes: ByteArray) -> Unit,
    mirrorFileUriIfPresent: (suspend (safeSubdir: String, safeKey: String) -> String?)? = null,
): String? {
    val safeSubdir = validateSafeCacheSubdir(cacheSubdir)
    if (offset < 0L || length !in 16..MAX_COVER_EXTRACT_BYTES) return null
    val bytes = readSlice()
    if (bytes.size < 16) return null
    val mime = detectImageMimeType(bytes) ?: return null
    val key = validateSafeCacheKey("${fnv1a64Hex(bytes)}.${extensionForImageMime(mime)}")
    if (!echoStorageEntryExists(storage, EchoStorage.StorageArea.Cache, safeSubdir, key)) {
        storage.writeBytes(EchoStorage.StorageArea.Cache, "$safeSubdir/$key", bytes)
    }
    if (mirrorFileUriIfPresent?.invoke(safeSubdir, key) == null) {
        writeMirrorFile(safeSubdir, key, bytes)
    }
    return key
}

internal suspend fun resolveCachedImageWithMirror(
    storage: EchoStorage,
    cacheSubdir: String,
    key: String,
    mirrorFileUriIfPresent: suspend (safeSubdir: String, safeKey: String) -> String?,
    deleteMirrorFile: suspend (safeSubdir: String, safeKey: String) -> Unit,
    writeMirrorFileAndGetUri: suspend (safeSubdir: String, safeKey: String, bytes: ByteArray) -> String?,
): ImageSource? {
    val safeSubdir = validateSafeCacheSubdir(cacheSubdir)
    val safeKey = validateSafeCacheKey(key)
    val existingUri = mirrorFileUriIfPresent(safeSubdir, safeKey)
    if (existingUri != null) {
        val stillInStorage = echoStorageEntryExists(storage, EchoStorage.StorageArea.Cache, safeSubdir, safeKey)
        if (stillInStorage) return ImageSource.Uri(existingUri)
        deleteMirrorFile(safeSubdir, safeKey)
        return null
    }
    val bytes = storage.readBytes(EchoStorage.StorageArea.Cache, "$safeSubdir/$safeKey") ?: return null
    if (bytes.isEmpty()) return null
    val materializedUri = writeMirrorFileAndGetUri(safeSubdir, safeKey, bytes)
    if (materializedUri != null) return ImageSource.Uri(materializedUri)
    return ImageSource.Bytes(
        data = bytes,
        mimeType = detectImageMimeType(bytes) ?: mimeTypeForImageExtension(safeKey),
    )
}

private fun isAsciiLetter(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z'

private fun isSafeFileUriByte(byte: Int): Boolean =
    (byte in 'A'.code..'Z'.code) ||
        (byte in 'a'.code..'z'.code) ||
        (byte in '0'.code..'9'.code) ||
        byte == '-'.code ||
        byte == '.'.code ||
        byte == '_'.code ||
        byte == '~'.code ||
        byte == '/'.code

private fun percentDecode(input: String): String {
    if ('%' !in input) return input
    val out = ArrayList<Byte>(input.length)
    var i = 0
    while (i < input.length) {
        if (input[i] == '%' && i + 2 < input.length) {
            val hi = hexVal(input[i + 1])
            val lo = hexVal(input[i + 2])
            if (hi >= 0 && lo >= 0) {
                out += ((hi shl 4) or lo).toByte()
                i += 3
                continue
            }
        }
        val runStart = i
        i++
        while (i < input.length && input[i] != '%') i++
        val utf8 = input.encodeToByteArray(startIndex = runStart, endIndex = i)
        for (b in utf8) out += b
    }
    return ByteArray(out.size) { out[it] }.decodeToString()
}

private fun hexVal(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

private fun decodeStrictUtf8OrLatin1(bytes: ByteArray, start: Int, end: Int): String {
    if (start >= end) return ""
    return try {
        bytes.decodeToString(startIndex = start, endIndex = end, throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        decodeWin1252(bytes, start, end)
    }
}

private fun decodeUtf16AfterBom(bytes: ByteArray, end: Int, bigEndian: Boolean): String {
    val start = 2
    val count = (end - start) / 2
    val chars = CharArray(count)
    var out = 0
    var i = start
    while (i + 1 < end) {
        val hi = bytes[i].toInt() and 0xFF
        val lo = bytes[i + 1].toInt() and 0xFF
        val code = if (bigEndian) (hi shl 8) or lo else (lo shl 8) or hi
        chars[out++] = code.toChar()
        i += 2
    }
    return chars.concatToString(0, out)
}

private fun decodeWin1252(bytes: ByteArray, start: Int, end: Int): String {
    val sb = StringBuilder(end - start)
    for (i in start until end) {
        sb.append(win1252Lookup(bytes[i].toInt() and 0xFF))
    }
    return sb.toString()
}

private fun win1252Lookup(b: Int): Char = when (b) {
    0x80 -> '\u20AC'
    0x82 -> '\u201A'
    0x83 -> '\u0192'
    0x84 -> '\u201E'
    0x85 -> '\u2026'
    0x86 -> '\u2020'
    0x87 -> '\u2021'
    0x88 -> '\u02C6'
    0x89 -> '\u2030'
    0x8A -> '\u0160'
    0x8B -> '\u2039'
    0x8C -> '\u0152'
    0x8E -> '\u017D'
    0x91 -> '\u2018'
    0x92 -> '\u2019'
    0x93 -> '\u201C'
    0x94 -> '\u201D'
    0x95 -> '\u2022'
    0x96 -> '\u2013'
    0x97 -> '\u2014'
    0x98 -> '\u02DC'
    0x99 -> '\u2122'
    0x9A -> '\u0161'
    0x9B -> '\u203A'
    0x9C -> '\u0153'
    0x9E -> '\u017E'
    0x9F -> '\u0178'
    else -> b.toChar()
}

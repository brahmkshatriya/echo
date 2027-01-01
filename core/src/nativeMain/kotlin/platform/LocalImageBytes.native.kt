package dev.brahmkshatriya.echo.app.platform

import dev.brahmkshatriya.echo.host.createPlatformImageProcessor
import dev.brahmkshatriya.echo.models.ImageFormat
import dev.brahmkshatriya.echo.models.ImageSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

private const val NATIVE_IMAGE_READ_CHUNK_BYTES: Long = 16L * 1024L
private const val NATIVE_IMAGE_RESIZE_THRESHOLD_BYTES: Int = 256 * 1024
private const val NATIVE_MAX_TRACKER_IMAGE_BYTES: Int = 512 * 1024
private const val NATIVE_MAX_SOURCE_IMAGE_BYTES: Int = 8 * 1024 * 1024
private const val NATIVE_TRACKER_IMAGE_MAX_EDGE_PX: Int = 512
private const val NATIVE_TRACKER_IMAGE_JPEG_QUALITY: Int = 88

actual fun localFileUriExists(uri: String): Boolean {
    val localPath = fileUriToLocalPath(uri) ?: return false
    return try {
        SystemFileSystem.metadataOrNull(Path(localPath))?.isRegularFile == true
    } catch (_: Throwable) {
        false
    }
}

actual suspend fun readLocalImageSourceBytes(
    uri: String,
    maxBytes: Int,
): ImageSource.Bytes? = withContext(Dispatchers.IO) {
    if (maxBytes <= 0) return@withContext null
    val effectiveCap = minOf(maxBytes, NATIVE_MAX_TRACKER_IMAGE_BYTES)
    val localPath = fileUriToLocalPath(uri) ?: return@withContext null
    try {
        val fsPath = Path(localPath)
        val meta = SystemFileSystem.metadataOrNull(fsPath) ?: return@withContext null
        if (!meta.isRegularFile || meta.size <= 0L) return@withContext null
        val readLimit = minOf(maxOf(maxBytes, effectiveCap), NATIVE_MAX_SOURCE_IMAGE_BYTES).toLong()
        if (meta.size > readLimit) return@withContext null
        val raw = readBoundedNativeBytes(fsPath, readLimit) ?: return@withContext null
        if (raw.isEmpty()) return@withContext null
        if (raw.size <= minOf(effectiveCap, NATIVE_IMAGE_RESIZE_THRESHOLD_BYTES)) {
            return@withContext ImageSource.Bytes(
                data = raw,
                mimeType = detectLocalImageMimeType(raw, localPath),
            )
        }
        val reencoded = try {
            createPlatformImageProcessor().reencode(
                bytes = raw,
                format = ImageFormat.Jpeg,
                quality = NATIVE_TRACKER_IMAGE_JPEG_QUALITY,
                maxWidth = NATIVE_TRACKER_IMAGE_MAX_EDGE_PX,
                maxHeight = NATIVE_TRACKER_IMAGE_MAX_EDGE_PX,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (reencoded != null && reencoded.bytes.isNotEmpty() && reencoded.bytes.size <= effectiveCap) {
            return@withContext ImageSource.Bytes(data = reencoded.bytes, mimeType = reencoded.mimeType)
        }
        val bytes = shrinkOversizedImageIfPossible(raw, effectiveCap) ?: return@withContext null
        ImageSource.Bytes(data = bytes, mimeType = detectLocalImageMimeType(bytes, localPath))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

private fun readBoundedNativeBytes(fsPath: Path, limit: Long): ByteArray? {
    val buffer = Buffer()
    var total = 0L
    SystemFileSystem.source(fsPath).buffered().use { source ->
        while (true) {
            val remaining = (limit - total) + 1L
            val toRead = minOf(NATIVE_IMAGE_READ_CHUNK_BYTES, remaining)
            val read = source.readAtMostTo(buffer, toRead)
            if (read < 0L) break
            total += read
            if (total > limit) return null
        }
    }
    return buffer.readByteArray()
}

private fun shrinkOversizedImageIfPossible(raw: ByteArray, effectiveCap: Int): ByteArray? {
    if (raw.size <= effectiveCap) return raw
    val stripped = stripJpegMetadataSegments(raw) ?: return null
    return stripped.takeIf { it.size <= effectiveCap }
}

/**
 * Losslessly strips EXIF/XMP/ICC/COM metadata segments (`APP1`..`APP15`, `COM`) from oversized
 * JPEGs so camera/embedded album covers fit within the Wasm tracker CBOR payload budget.
 */
private fun stripJpegMetadataSegments(bytes: ByteArray): ByteArray? {
    if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return null
    val out = Buffer()
    out.writeByte(0xFF.toByte())
    out.writeByte(0xD8.toByte())
    var pos = 2
    while (pos + 1 < bytes.size) {
        if (bytes[pos] != 0xFF.toByte()) return null
        while (pos < bytes.size && bytes[pos] == 0xFF.toByte()) pos++
        if (pos >= bytes.size) break
        val marker = bytes[pos].toInt() and 0xFF
        pos++
        if (marker == 0xD9) {
            out.writeByte(0xFF.toByte())
            out.writeByte(0xD9.toByte())
            return out.readByteArray()
        }
        if (marker == 0xDA) {
            // Start of Scan: copy marker and the remainder of the entropy-coded image verbatim.
            out.writeByte(0xFF.toByte())
            out.writeByte(0xDA.toByte())
            out.write(bytes, startIndex = pos, endIndex = bytes.size)
            return out.readByteArray()
        }
        if (marker in 0xD0..0xD7 || marker == 0x01) {
            out.writeByte(0xFF.toByte())
            out.writeByte(marker.toByte())
            continue
        }
        if (pos + 1 >= bytes.size) return null
        val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
        if (segLen < 2 || pos + segLen > bytes.size) return null
        val dropSegment = (marker in 0xE1..0xEF) || marker == 0xFE
        if (!dropSegment) {
            out.writeByte(0xFF.toByte())
            out.writeByte(marker.toByte())
            out.write(bytes, startIndex = pos, endIndex = pos + segLen)
        }
        pos += segLen
    }
    return null
}

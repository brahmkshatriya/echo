package dev.brahmkshatriya.echo.app.platform

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

fun readStreamBounded(input: InputStream, maxBytes: Int): ByteArray? {
    if (maxBytes <= 0) return null
    val output = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
    val chunk = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val remaining = (maxBytes - total) + 1
        val read = input.read(chunk, 0, minOf(chunk.size, remaining))
        if (read < 0) break
        total += read
        if (total > maxBytes) return null
        output.write(chunk, 0, read)
    }
    return output.toByteArray()
}

fun readFileBounded(file: File, maxBytes: Int): ByteArray? {
    if (maxBytes <= 0 || !file.isFile) return null
    val length = file.length()
    if (length > maxBytes.toLong()) return null
    return FileInputStream(file).use { readStreamBounded(it, maxBytes) }
}

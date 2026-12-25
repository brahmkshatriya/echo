package dev.brahmkshatriya.echo.host

/**
 * Percent-encodes [value] for use as a URL path segment using RFC 3986 unreserved characters.
 */
public fun percentEncodePath(value: String): String = buildString(value.length * 2) {
    for (byte in value.encodeToByteArray()) {
        val c = byte.toInt() and 0xff
        val isUnreserved = (c in 'a'.code..'z'.code) ||
            (c in 'A'.code..'Z'.code) ||
            (c in '0'.code..'9'.code) ||
            c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
        if (isUnreserved) {
            append(c.toChar())
        } else {
            append('%')
            append(HEX_DIGITS[c ushr 4])
            append(HEX_DIGITS[c and 0x0f])
        }
    }
}

/**
 * Decodes UTF-8 percent-encoded sequences (`%XX`) in [input], preserving raw Unicode characters
 * and invalid escape literals. When [plusAsSpace] is `true`, `'+'` is decoded as `' '` for
 * `application/x-www-form-urlencoded` query values.
 */
public fun percentDecodeUtf8(input: String, plusAsSpace: Boolean = false): String {
    if ('%' !in input && (!plusAsSpace || '+' !in input)) return input
    val out = StringBuilder(input.length)
    val bytes = ByteArray(input.length)
    var byteCount = 0
    fun flushBytes() {
        if (byteCount > 0) {
            out.append(bytes.decodeToString(0, byteCount))
            byteCount = 0
        }
    }
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        if (ch == '%' && i + 2 < input.length) {
            val hi = input[i + 1].digitToIntOrNull(16)
            val lo = input[i + 2].digitToIntOrNull(16)
            if (hi != null && lo != null) {
                bytes[byteCount++] = ((hi shl 4) or lo).toByte()
                i += 3
                continue
            }
        }
        flushBytes()
        out.append(if (plusAsSpace && ch == '+') ' ' else ch)
        i++
    }
    flushBytes()
    return out.toString()
}

private const val HEX_DIGITS: String = "0123456789ABCDEF"

package dev.brahmkshatriya.echo.dsl

import kotlinx.serialization.json.Json

/**
 * Wire-format string codecs shared between Echo's extension settings DSL and client settings UI.
 */
public object EchoSettingCodec {
    public fun encodeBoolean(value: Boolean): String = value.toString()
    public fun decodeBoolean(raw: String): Boolean? = raw.toBooleanStrictOrNull()

    public fun encodeInt(value: Int): String = value.toString()
    public fun decodeInt(raw: String): Int? = raw.toIntOrNull()

    public fun encodeString(value: String): String = value
    public fun decodeString(raw: String): String = raw

    public fun encodeStringSet(value: Set<String>): String = Json.encodeToString(value.toList())
    public fun decodeStringSet(raw: String): Set<String>? =
        runCatching { Json.decodeFromString<List<String>>(raw).toSet() }.getOrNull()
}

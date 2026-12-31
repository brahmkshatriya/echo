package dev.brahmkshatriya.echo.dsl

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * Wire-format string codecs shared between Echo's extension settings DSL and client settings UI.
 */
public object EchoSettingCodec {
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    public fun encodeBoolean(value: Boolean): String = value.toString()
    public fun decodeBoolean(raw: String): Boolean? = raw.toBooleanStrictOrNull()

    public fun encodeInt(value: Int): String = value.toString()
    public fun decodeInt(raw: String): Int? = raw.toIntOrNull()

    public fun encodeLong(value: Long): String = value.toString()
    public fun decodeLong(raw: String): Long? = raw.toLongOrNull()

    public fun encodeString(value: String): String = value
    public fun decodeString(raw: String): String = raw

    public fun encodeStringSet(value: Set<String>): String = json.encodeToString(value.toList())
    public fun decodeStringSet(raw: String): Set<String>? =
        runCatching { json.decodeFromString<List<String>>(raw).toSet() }.getOrNull()

    public fun <T> encodeJson(serializer: KSerializer<T>, value: T): String =
        json.encodeToString(serializer, value)

    public fun <T> decodeJson(serializer: KSerializer<T>, raw: String): T? =
        runCatching { json.decodeFromString(serializer, raw) }.getOrNull()
}

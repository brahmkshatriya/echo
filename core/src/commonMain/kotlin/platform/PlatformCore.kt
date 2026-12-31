package dev.brahmkshatriya.echo.app.platform

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Clock

const val ECHO_APP_NAME: String = "Echo"

interface Platform {
    val name: String
    val deviceName: String
}

expect fun getPlatform(): Platform

/** Current local wall-clock hour of day in `0..23`. */
expect fun currentLocalHour(): Int

/** Current local wall-clock minute of hour in `0..59`. */
expect fun currentLocalMinute(): Int

enum class EchoLogLevel { Debug, Info, Warn, Error }

expect fun echoPlatformLog(
    level: EchoLogLevel,
    tag: String,
    message: String,
    throwable: Throwable? = null,
)

fun currentEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** Lightweight file metadata used to avoid re-reading and re-hashing unchanged package archives. */
data class LocalFileStat(
    val sizeBytes: Long,
    val modifiedAtEpochMs: Long,
)

/** Reads regular-file size and mtime for [path], or `null` if unavailable on this platform. */
expect fun readLocalFileStat(path: String): LocalFileStat?

/** Synchronously reads a regular local file at [path] if it exists and fits in [maxBytes]. */
expect fun readLocalDiskBytesOrNull(path: String, maxBytes: Int = 2 * 1024 * 1024): ByteArray?

/**
 * Computes scaled bitmap dimensions fitting within [maxSize] along the longest edge without
 * upscaling, or returns `null` when no scaling is needed.
 */
fun computeScaledBitmapSize(width: Int, height: Int, maxSize: Int): Pair<Int, Int>? {
    if (width <= 0 || height <= 0 || maxSize <= 0) return null
    val longest = max(width, height)
    if (longest <= maxSize) return null
    val scale = maxSize.toDouble() / longest.toDouble()
    val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
    return targetWidth to targetHeight
}

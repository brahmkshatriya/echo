package dev.brahmkshatriya.echo.app.errors

import dev.brahmkshatriya.echo.app.platform.ECHO_APP_NAME
import dev.brahmkshatriya.echo.app.platform.ECHO_SDK_VERSION
import dev.brahmkshatriya.echo.app.platform.currentEpochMillis
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.echo.app.storage.CrashLogEntry
import dev.brahmkshatriya.echo.app.storage.CrashLogSource
import dev.brahmkshatriya.echo.app.ui.errors.ErrorDetailsRequest

internal data class UtcDateTime(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
)

private val MONTH_NAMES: Array<String> = arrayOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)

private const val MILLIS_PER_SECOND: Long = 1_000L
private const val SECONDS_PER_MINUTE: Long = 60L
private const val SECONDS_PER_HOUR: Long = 3_600L
private const val SECONDS_PER_DAY: Long = 86_400L

/**
 * Converts epoch milliseconds to UTC calendar fields using Howard Hinnant's `civil_from_days`
 * algorithm (exact across the proleptic Gregorian calendar with zero platform dependencies).
 */
internal fun epochMillisToUtcDateTime(epochMillis: Long): UtcDateTime {
    val totalSeconds = floorDivLong(epochMillis, MILLIS_PER_SECOND)
    val daysSinceEpoch = floorDivLong(totalSeconds, SECONDS_PER_DAY)
    val secondsOfDay = (totalSeconds - daysSinceEpoch * SECONDS_PER_DAY).toInt()
    val hour = secondsOfDay / SECONDS_PER_HOUR.toInt()
    val minute = (secondsOfDay % SECONDS_PER_HOUR.toInt()) / SECONDS_PER_MINUTE.toInt()
    val second = secondsOfDay % SECONDS_PER_MINUTE.toInt()

    val z = daysSinceEpoch + 719468L
    val era = (if (z >= 0L) z else z - 146096L) / 146097L
    val doe = (z - era * 146097L).toInt()
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val y = yoe.toLong() + era * 400L
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = mp + if (mp < 10) 3 else -9
    val year = (y + if (month <= 2) 1L else 0L).toInt()

    return UtcDateTime(
        year = year,
        month = month,
        day = day,
        hour = hour,
        minute = minute,
        second = second,
    )
}

internal fun formatUtcIsoTimestamp(epochMillis: Long): String {
    val dt = epochMillisToUtcDateTime(epochMillis)
    return "${pad4(dt.year)}-${pad2(dt.month)}-${pad2(dt.day)} " +
        "${pad2(dt.hour)}:${pad2(dt.minute)}:${pad2(dt.second)} UTC"
}

internal fun formatFileTimestamp(epochMillis: Long): String {
    val dt = epochMillisToUtcDateTime(epochMillis)
    return "${pad4(dt.year)}${pad2(dt.month)}${pad2(dt.day)}-" +
        "${pad2(dt.hour)}${pad2(dt.minute)}${pad2(dt.second)}"
}

internal fun formatCrashRelativeTimestamp(
    epochMillis: Long,
    nowMillis: Long = currentEpochMillis(),
): String {
    val deltaMs = nowMillis - epochMillis
    if (deltaMs in 0L until 60_000L) return "Just now"
    if (deltaMs in 60_000L until 3_600_000L) return "${deltaMs / 60_000L}m ago"
    if (deltaMs in 3_600_000L until 86_400_000L) return "${deltaMs / 3_600_000L}h ago"
    val days = deltaMs / 86_400_000L
    if (days == 1L) return "Yesterday"
    if (days in 2L..6L) return "${days}d ago"
    val dt = epochMillisToUtcDateTime(epochMillis)
    val nowDt = epochMillisToUtcDateTime(nowMillis)
    val monthName = MONTH_NAMES[(dt.month - 1).coerceIn(0, 11)]
    return if (dt.year == nowDt.year) {
        "$monthName ${dt.day}, ${pad2(dt.hour)}:${pad2(dt.minute)}"
    } else {
        "$monthName ${dt.day}, ${dt.year}"
    }
}

internal fun CrashLogEntry.sourceDisplayName(resolvedExtensionName: String? = null): String =
    when (source) {
        CrashLogSource.App -> ECHO_APP_NAME
        CrashLogSource.Extension -> resolvedExtensionName?.takeIf(String::isNotBlank)
            ?: extensionName?.takeIf(String::isNotBlank)
            ?: extensionId?.takeIf(String::isNotBlank)
            ?: "Extension"
    }

internal fun CrashLogEntry.toErrorDetailsRequest(
    resolvedExtensionName: String? = null,
    resolvedExtensionSdkVersion: String? = null,
): ErrorDetailsRequest {
    val timeLabel = formatUtcIsoTimestamp(createdAtMs)
    val baseSubtitle = subtitle?.takeIf(String::isNotBlank)
        ?: when (source) {
            CrashLogSource.App -> "$platform · ${kind.label}"
            CrashLogSource.Extension -> listOfNotNull(
                sourceDisplayName(resolvedExtensionName),
                extensionVersion?.takeIf(String::isNotBlank)?.let { "v$it" },
            ).joinToString(" · ")
        }
    val combinedSubtitle = listOfNotNull(
        baseSubtitle.takeIf(String::isNotBlank),
        timeLabel,
    ).joinToString(" · ")
    return ErrorDetailsRequest(
        header = header,
        title = title,
        details = formatCrashLogDocument(this, resolvedExtensionName, resolvedExtensionSdkVersion),
        subtitle = combinedSubtitle,
    )
}

internal fun formatCrashLogDocument(
    entry: CrashLogEntry,
    resolvedExtensionName: String? = null,
    resolvedExtensionSdkVersion: String? = null,
): String = buildString {
    appendLine("Crash Log #${entry.id}")
    appendLine("Timestamp: ${formatUtcIsoTimestamp(entry.createdAtMs)}")
    appendLine("Source: ${entry.source.label}")
    appendLine("Category: ${entry.kind.label}")
    appendLine("App: $ECHO_APP_NAME ${entry.appVersion}")
    appendLine("SDK: $ECHO_SDK_VERSION")
    appendLine("Platform: ${entry.platform}")
    appendLine("Device: ${getPlatform().deviceName}")
    if (entry.source == CrashLogSource.Extension || !entry.extensionId.isNullOrBlank()) {
        val name = entry.sourceDisplayName(resolvedExtensionName)
        val idPart = entry.extensionId?.let { " ($it)" }.orEmpty()
        val versionPart = entry.extensionVersion?.takeIf(String::isNotBlank)?.let { " v$it" }.orEmpty()
        appendLine("Extension: $name$idPart$versionPart")
        val extSdk = resolvedExtensionSdkVersion?.trim()?.takeIf(String::isNotEmpty)
        if (extSdk != null && !extSdk.equals(ECHO_SDK_VERSION, ignoreCase = true)) {
            appendLine("Extension SDK: $extSdk")
        }
    }
    appendLine("Header: ${entry.header}")
    appendLine("Title: ${entry.title}")
    entry.subtitle?.takeIf(String::isNotBlank)?.let { appendLine("Context: $it") }
    appendLine()
    append(entry.details.trimEnd())
    appendLine()
}

internal fun extractCrashPreviewLine(entry: CrashLogEntry): String? {
    val normalizedTitle = entry.title.trim()
    val lines = entry.details.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    for (line in lines) {
        if (line.equals(normalizedTitle, ignoreCase = true)) continue
        if (line.startsWith("App:", ignoreCase = true)) continue
        if (line.startsWith("SDK:", ignoreCase = true)) continue
        if (line.startsWith("Platform:", ignoreCase = true)) continue
        if (line.startsWith("Device:", ignoreCase = true)) continue
        if (line.startsWith("Extension:", ignoreCase = true)) continue
        if (line.startsWith("Extension SDK:", ignoreCase = true)) continue
        if (line.startsWith("Timestamp:", ignoreCase = true)) continue
        return line
    }
    return null
}

internal fun sanitizeZipSegment(raw: String, fallback: String): String {
    val cleaned = buildString(raw.length) {
        var lastWasDash = false
        for (ch in raw.lowercase()) {
            val allowed = ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-'
            if (allowed) {
                append(ch)
                lastWasDash = false
            } else if (!lastWasDash && isNotEmpty()) {
                append('-')
                lastWasDash = true
            }
        }
    }.trim('-', '.', '_')
    return cleaned.take(48).ifBlank { fallback }
}

private fun floorDivLong(a: Long, b: Long): Long {
    var q = a / b
    if ((a xor b) < 0L && q * b != a) q--
    return q
}

private fun pad2(value: Int): String = value.coerceIn(0, 99).toString().padStart(2, '0')
private fun pad4(value: Int): String = value.coerceIn(0, 9999).toString().padStart(4, '0')

package dev.brahmkshatriya.echo.app.platform

import dev.brahmkshatriya.echo.app.storage.CrashLogDraft
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.storage.CrashLogSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val PendingCrashJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
data class PendingCrashRecord(
    val createdAtMs: Long,
    val header: String = "App Crash",
    val title: String,
    val details: String,
    val platform: String,
    val appVersion: String = ECHO_APP_VERSION,
    val threadName: String? = null,
) {
    fun toDraft(): CrashLogDraft = CrashLogDraft(
        source = CrashLogSource.App,
        kind = CrashLogKind.FatalCrash,
        header = header,
        title = title,
        subtitle = listOfNotNull(
            threadName?.takeIf(String::isNotBlank)?.let { "Thread: $it" },
            platform.takeIf(String::isNotBlank),
        ).joinToString(" · ").takeIf(String::isNotBlank),
        details = details,
        platform = platform,
        appVersion = appVersion,
        createdAtMs = createdAtMs,
    )
}

internal fun buildPendingCrashRecord(
    throwable: Throwable,
    threadName: String? = null,
    header: String = "App Crash",
): PendingCrashRecord {
    val typeName = throwable::class.simpleName ?: "Throwable"
    val rawMessage = throwable.message
        ?.replace('\n', ' ')
        ?.replace('\r', ' ')
        ?.trim()
        ?.takeIf(String::isNotEmpty)
    val title = if (rawMessage != null) "$typeName: $rawMessage" else "Uncaught $typeName"
    val platformName = runCatching { getPlatform().name }.getOrDefault("Unknown")
    val details = buildString {
        if (!threadName.isNullOrBlank()) {
            appendLine("Thread: $threadName")
        }
        appendLine("Exception: $typeName")
        if (rawMessage != null) {
            appendLine("Message: $rawMessage")
        }
        appendLine()
        append(runCatching { throwable.stackTraceToString() }.getOrDefault(title))
    }.trimEnd()
    return PendingCrashRecord(
        createdAtMs = currentEpochMillis(),
        header = header,
        title = title,
        details = details,
        platform = platformName,
        threadName = threadName,
    )
}

/**
 * Installs a platform-specific uncaught exception / fatal crash hook that synchronously writes a
 * pending crash record to persistent storage before the process terminates. Safe to call repeatedly.
 */
expect fun installFatalCrashHandler()

/**
 * Drains any previously captured fatal crash records from persistent storage and deletes the
 * staged files so they are imported into the crash log database exactly once.
 */
expect suspend fun drainPendingCrashRecords(): List<PendingCrashRecord>

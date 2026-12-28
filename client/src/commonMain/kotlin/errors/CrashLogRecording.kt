package dev.brahmkshatriya.echo.app.errors

import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.platform.drainPendingCrashRecords
import dev.brahmkshatriya.echo.app.storage.CrashLogDraft
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.storage.CrashLogSource
import dev.brahmkshatriya.echo.app.ui.errors.buildDiagnosticDetails
import dev.brahmkshatriya.echo.app.ui.errors.cleanSingleLine
import dev.brahmkshatriya.echo.app.ui.errors.composeErrorSummary
import dev.brahmkshatriya.echo.app.ui.errors.findEchoException
import dev.brahmkshatriya.echo.app.ui.errors.formatExtensionSubtitle
import dev.brahmkshatriya.echo.app.ui.errors.isHostPermissionDenied
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val IGNORED_CUSTOM_ERROR_CODES: Set<String> = setOf("UNRELEASED", "UNAVAILABLE", "CANCELLED")

internal fun shouldRecordCrashError(
    error: Throwable?,
    echoError: EchoError? = null,
    skipPassiveNetworkAndAuth: Boolean = false,
): Boolean {
    if (error is CancellationException) return false
    val resolvedEchoError = echoError ?: findEchoException(error)?.error
    val rawText = cleanSingleLine(error?.message)
    return isHostPermissionDenied(error, resolvedEchoError, rawText) || when (resolvedEchoError) {
        EchoError.LoginRequired,
        EchoError.NotSupported,
        EchoError.RegionLocked,
        -> false
        EchoError.Unauthorized -> !skipPassiveNetworkAndAuth
        is EchoError.Network -> !skipPassiveNetworkAndAuth || resolvedEchoError.statusCode != null
        is EchoError.Custom -> resolvedEchoError.code.uppercase() !in IGNORED_CUSTOM_ERROR_CODES
        is EchoError.RateLimited,
        null,
        -> true
    }
}

internal fun ExtensionComponent.importPendingFatalCrashesAsync() {
    if (isClosed) return
    scope.launch {
        runCatchingNonCancellation {
            val pending = drainPendingCrashRecords()
            if (pending.isNotEmpty()) {
                database.crashLogs.recordBatch(pending.map { it.toDraft() })
            }
        }
    }
}

internal fun ExtensionComponent.recordCrashLogAsync(
    draft: CrashLogDraft,
    deduplicate: Boolean = true,
) {
    if (isClosed) return
    scope.launch {
        runCatchingNonCancellation {
            database.crashLogs.record(draft = draft, deduplicate = deduplicate)
        }
    }
}

internal fun ExtensionComponent.recordReportedError(
    error: Throwable?,
    fallbackTitle: String,
    header: String,
    kind: CrashLogKind,
    extensionId: String? = null,
    extensionOverride: ManagedExtension? = null,
    echoError: EchoError? = null,
    rawMessage: String? = null,
    subtitle: String? = null,
    details: String? = null,
    skipPassiveNetworkAndAuth: Boolean = false,
) {
    if (!shouldRecordCrashError(error, echoError, skipPassiveNetworkAndAuth)) return
    val ext = extensionOverride ?: extensionId?.let { getExtensionSnapshot(it) ?: get(it) }
    val resolvedExtId = extensionId ?: ext?.id
    val source = if (resolvedExtId != null) CrashLogSource.Extension else CrashLogSource.App
    val cleanRaw = cleanSingleLine(rawMessage ?: error?.message)
    val title = composeErrorSummary(fallbackTitle = fallbackTitle, rawText = cleanRaw)
    val resolvedDetails = details?.takeIf(String::isNotBlank) ?: buildDiagnosticDetails(
        summary = title,
        extensionId = resolvedExtId,
        extensionName = ext?.name,
        extensionVersion = ext?.version,
        extensionSdkVersion = ext?.sdkVersion,
        error = error,
        rawMessage = cleanRaw,
        includeEnvironmentHeader = false,
    )
    recordCrashLogAsync(
        CrashLogDraft(
            source = source,
            kind = kind,
            extensionId = resolvedExtId,
            extensionName = ext?.name,
            extensionVersion = ext?.version,
            header = header,
            title = title,
            subtitle = subtitle ?: formatExtensionSubtitle(ext),
            details = resolvedDetails,
        ),
    )
}

internal fun ExtensionComponent.recordExtensionLoadFailure(
    extensionId: String,
    extensionName: String,
    extensionVersion: String?,
    message: String,
    details: String? = null,
    error: Throwable? = null,
) {
    if (error is CancellationException) return
    val resolvedDetails = details?.takeIf(String::isNotBlank) ?: buildDiagnosticDetails(
        summary = message,
        extensionId = extensionId,
        extensionName = extensionName,
        extensionVersion = extensionVersion,
        error = error,
        rawMessage = message,
        includeEnvironmentHeader = false,
    )
    val subtitle = listOfNotNull(
        extensionName.takeIf(String::isNotBlank),
        extensionVersion?.takeIf { it.isNotBlank() && it != "0.0.0" }?.let { "v$it" },
    ).joinToString(" · ").takeIf(String::isNotBlank)
    recordCrashLogAsync(
        CrashLogDraft(
            source = CrashLogSource.Extension,
            kind = CrashLogKind.LoadError,
            extensionId = extensionId,
            extensionName = extensionName,
            extensionVersion = extensionVersion,
            header = "Extension Load Error",
            title = cleanSingleLine(message).ifBlank { "Failed to load $extensionName" },
            subtitle = subtitle,
            details = resolvedDetails,
        ),
    )
}

package dev.brahmkshatriya.echo.app.ui.errors

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_NAME
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_VERSION
import dev.brahmkshatriya.echo.app.platform.ECHO_SDK_VERSION
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException

private const val MAX_CAUSE_DEPTH = 16
private const val SELF_CONTAINED_MESSAGE_MIN_LENGTH = 36
private val WHITESPACE_REGEX = Regex("\\s+")

@Immutable
data class ErrorDetailsRequest(
    val header: String,
    val title: String,
    val details: String,
    val subtitle: String? = null,
)

fun findEchoException(error: Throwable?): EchoException? {
    var current = error
    val visited = mutableListOf<Throwable>()
    var depth = 0
    while (current != null && depth < MAX_CAUSE_DEPTH) {
        if (current is EchoException) return current
        if (visited.any { it === current }) return null
        visited += current
        current = current.cause
        depth++
    }
    return null
}

fun isHostPermissionDenied(
    error: Throwable?,
    echoError: EchoError?,
    message: String?,
): Boolean {
    if (hasPermissionDeniedThrowable(error)) return true
    if (echoError != EchoError.Unauthorized) return false
    val text = message.orEmpty()
    return text.isNotBlank() && (
        (text.contains("does not have ", ignoreCase = true) && text.contains("permission", ignoreCase = true)) ||
            (text.contains("attempted ", ignoreCase = true) && text.contains("access", ignoreCase = true)) ||
            text.contains("not opted into shared", ignoreCase = true) ||
            text.contains("Unknown credential binding", ignoreCase = true) ||
            text.contains("Invalid URL for credential", ignoreCase = true) ||
            text.contains("Credential permission denied", ignoreCase = true)
        )
}

private fun hasPermissionDeniedThrowable(error: Throwable?): Boolean {
    var current = error
    val visited = mutableListOf<Throwable>()
    var depth = 0
    while (current != null && depth < MAX_CAUSE_DEPTH) {
        val simpleName = current::class.simpleName.orEmpty()
        if (simpleName.contains("PermissionDenied", ignoreCase = true)) return true
        if (visited.any { it === current }) return false
        visited += current
        current = current.cause
        depth++
    }
    return false
}

fun composeErrorSummary(fallbackTitle: String, rawText: String): String {
    val cleanFallback = cleanSingleLine(fallbackTitle)
    val cleanRaw = cleanSingleLine(rawText)
    return when {
        cleanRaw.isBlank() -> cleanFallback.ifBlank { "Something went wrong" }
        cleanFallback.isBlank() -> cleanRaw
        cleanRaw.equals(cleanFallback, ignoreCase = true) -> cleanRaw
        cleanRaw.startsWith(cleanFallback, ignoreCase = true) -> cleanRaw
        cleanFallback.endsWith(": $cleanRaw", ignoreCase = true) -> cleanFallback
        cleanRaw.length >= SELF_CONTAINED_MESSAGE_MIN_LENGTH -> cleanRaw
        else -> "$cleanFallback: $cleanRaw"
    }
}

fun formatExtensionSubtitle(extension: ManagedExtension?): String? {
    if (extension == null) return null
    val ver = extension.version.takeIf { it.isNotBlank() }?.let { "v$it" }
    return listOfNotNull(extension.name.takeIf { it.isNotBlank() }, ver).joinToString(" · ")
        .takeIf { it.isNotBlank() }
}

fun formatErrorEnvironmentHeader(
    appVersion: String = ECHO_APP_VERSION,
    appSdkVersion: String = ECHO_SDK_VERSION,
    platformName: String = getPlatform().name,
    deviceName: String = getPlatform().deviceName,
    extensionId: String? = null,
    extensionName: String? = null,
    extensionVersion: String? = null,
    extensionSdkVersion: String? = null,
): String = buildString {
    val cleanSdk = appSdkVersion.trim()
    appendLine("App: $ECHO_APP_NAME ${appVersion.trim()}")
    appendLine("SDK: $cleanSdk")
    appendLine("Platform: ${platformName.trim()}")
    appendLine("Device: ${deviceName.trim()}")
    val cleanExtName = extensionName?.trim()?.takeIf(String::isNotEmpty)
    val cleanExtId = extensionId?.trim()?.takeIf(String::isNotEmpty)
    val cleanExtVer = extensionVersion?.trim()?.takeIf { it.isNotEmpty() && it != "0.0.0" }
    val cleanExtSdk = extensionSdkVersion?.trim()?.takeIf(String::isNotEmpty)
    if (cleanExtName != null || cleanExtId != null || cleanExtVer != null) {
        val label = when {
            cleanExtName != null && cleanExtId != null -> "$cleanExtName ($cleanExtId)"
            cleanExtName != null -> cleanExtName
            cleanExtId != null -> cleanExtId
            else -> "Extension"
        }
        val verPart = cleanExtVer?.let { " v$it" }.orEmpty()
        appendLine("Extension: $label$verPart")
    }
    if (cleanExtSdk != null && !cleanExtSdk.equals(cleanSdk, ignoreCase = true)) {
        appendLine("Extension SDK: $cleanExtSdk")
    }
}.trimEnd()

fun ensureSharedErrorMetadata(
    details: String,
    extension: ManagedExtension? = null,
): String = ensureSharedErrorMetadata(
    details = details,
    extensionId = extension?.id,
    extensionName = extension?.name,
    extensionVersion = extension?.version,
    extensionSdkVersion = extension?.sdkVersion,
)

fun ensureSharedErrorMetadata(
    details: String,
    extensionId: String? = null,
    extensionName: String? = null,
    extensionVersion: String? = null,
    extensionSdkVersion: String? = null,
): String {
    val trimmed = details.trimEnd()
    val headerLines = trimmed.lineSequence().take(16).toList()
    val hasEnvironment = headerLines.any { it.startsWith("App: ") } &&
        headerLines.any { it.startsWith("SDK: ") } &&
        headerLines.any { it.startsWith("Device: ") }
    if (hasEnvironment) return trimmed
    val envHeader = formatErrorEnvironmentHeader(
        extensionId = extensionId,
        extensionName = extensionName,
        extensionVersion = extensionVersion,
        extensionSdkVersion = extensionSdkVersion,
    )
    return if (trimmed.isEmpty()) envHeader else "$envHeader\n\n$trimmed"
}

fun buildDiagnosticDetails(
    summary: String,
    extensionId: String?,
    extensionName: String?,
    error: Throwable?,
    rawMessage: String? = null,
    extensionVersion: String? = null,
    extensionSdkVersion: String? = null,
    includeEnvironmentHeader: Boolean = true,
): String = buildString {
    if (includeEnvironmentHeader) {
        appendLine(
            formatErrorEnvironmentHeader(
                extensionId = extensionId,
                extensionName = extensionName,
                extensionVersion = extensionVersion,
                extensionSdkVersion = extensionSdkVersion,
            ),
        )
        appendLine()
    }
    if (summary.isNotBlank()) {
        appendLine(summary)
    }
    if (!includeEnvironmentHeader && (!extensionName.isNullOrBlank() || !extensionId.isNullOrBlank())) {
        val label = when {
            !extensionName.isNullOrBlank() && !extensionId.isNullOrBlank() -> "$extensionName ($extensionId)"
            !extensionName.isNullOrBlank() -> extensionName
            else -> extensionId.orEmpty()
        }
        val verPart = extensionVersion?.trim()?.takeIf { it.isNotEmpty() && it != "0.0.0" }?.let { " v$it" }.orEmpty()
        appendLine("Extension: $label$verPart")
    }
    val echoException = findEchoException(error)
    val guestTrace = echoException?.guestStackTrace?.takeIf { it.isNotBlank() }
    if (guestTrace != null) {
        if (isNotEmpty()) appendLine()
        echoException.guestExceptionType?.takeIf { it.isNotBlank() }?.let { type ->
            appendLine("Guest Exception: $type")
        }
        append(guestTrace)
    }
    val stack = error?.stackTraceToString()?.takeIf { it.isNotBlank() }
    if (stack != null) {
        if (isNotEmpty()) appendLine()
        if (guestTrace != null) appendLine("--- Host Stack ---")
        append(stack)
    } else if (guestTrace == null && !rawMessage.isNullOrBlank() && rawMessage != summary) {
        if (isNotEmpty()) appendLine()
        append(rawMessage)
    }
}.trimEnd()

fun cleanSingleLine(raw: String?): String =
    raw?.replace('\n', ' ')
        ?.replace('\r', ' ')
        ?.replace(WHITESPACE_REGEX, " ")
        ?.trim()
        .orEmpty()

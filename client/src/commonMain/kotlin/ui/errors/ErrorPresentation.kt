package dev.brahmkshatriya.echo.app.ui.errors

import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_NAME
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_VERSION
import dev.brahmkshatriya.echo.app.platform.ECHO_SDK_VERSION
import dev.brahmkshatriya.echo.app.platform.currentEpochMillis
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionAuthController
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import kotlin.concurrent.Volatile

private const val MAX_CAUSE_DEPTH = 16
private const val SELF_CONTAINED_MESSAGE_MIN_LENGTH = 36
private const val RECENT_RETRY_WINDOW_MS = 30_000L
private const val MAX_RECENT_RETRY_ENTRIES = 16
private val INFO_ONLY_CUSTOM_CODES = setOf("UNRELEASED", "UNAVAILABLE", "CANCELLED")
private val WHITESPACE_REGEX = Regex("\\s+")

@Volatile
private var recentRetryTimestamps: Map<String, Long> = emptyMap()

private fun buildErrorRetryKey(
    extensionId: String?,
    echoError: EchoError,
    fallbackTitle: String,
): String {
    val kind = when (echoError) {
        is EchoError.Network -> "network:${echoError.statusCode ?: -1}"
        is EchoError.RateLimited -> "rate_limited"
        else -> echoError::class.simpleName.orEmpty()
    }
    return "${extensionId.orEmpty()}|$kind|$fallbackTitle"
}

private fun recordRecentRetry(retryKey: String) {
    val now = currentEpochMillis()
    val pruned = recentRetryTimestamps.filterValues { now - it in 0L..RECENT_RETRY_WINDOW_MS }
    val updated = LinkedHashMap<String, Long>(pruned.size + 1).apply {
        putAll(pruned)
        remove(retryKey)
        put(retryKey, now)
        while (size > MAX_RECENT_RETRY_ENTRIES) {
            remove(keys.first())
        }
    }
    recentRetryTimestamps = updated
}

private fun consumeRecentRetry(retryKey: String): Boolean {
    val now = currentEpochMillis()
    val previous = recentRetryTimestamps[retryKey] ?: return false
    val valid = now - previous in 0L..RECENT_RETRY_WINDOW_MS
    recentRetryTimestamps = recentRetryTimestamps
        .filter { [key, timestamp] -> key != retryKey && now - timestamp in 0L..RECENT_RETRY_WINDOW_MS }
    return valid
}

@Immutable
data class ErrorDetailsRequest(
    val header: String,
    val title: String,
    val details: String,
    val subtitle: String? = null,
)

val LocalOpenErrorDetails: ProvidableCompositionLocal<(ErrorDetailsRequest) -> Unit> =
    staticCompositionLocalOf { { _ -> } }

internal data class AppErrorReport(
    val error: Throwable,
    val fallbackMessage: String,
    val header: String = "Error",
    val extensionId: String? = null,
    val subtitle: String? = null,
    val onRetry: (() -> Unit)? = null,
)

@Stable
internal fun interface AppErrorReporter {
    fun report(request: AppErrorReport)
}

internal fun AppErrorReporter.report(
    error: Throwable,
    fallbackMessage: String,
    header: String = "Extension Error",
    extensionId: String? = null,
    subtitle: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    report(
        AppErrorReport(
            error = error,
            fallbackMessage = fallbackMessage,
            header = header,
            extensionId = extensionId,
            subtitle = subtitle,
            onRetry = onRetry,
        ),
    )
}

internal val LocalAppErrorReporter: ProvidableCompositionLocal<AppErrorReporter?> =
    staticCompositionLocalOf { null }

internal sealed interface ErrorSnackbarAction {
    val label: String

    data class SignIn(
        val extensionId: String,
        val expiredAccountId: String?,
    ) : ErrorSnackbarAction {
        override val label: String = "Sign in"
    }

    data class OpenPermissions(
        val extensionId: String,
    ) : ErrorSnackbarAction {
        override val label: String = "Permissions"
    }

    data class Retry(
        val onRetry: () -> Unit,
        val retryKey: String? = null,
    ) : ErrorSnackbarAction {
        override val label: String = "Retry"
    }

    data class ViewDetails(
        val request: ErrorDetailsRequest,
    ) : ErrorSnackbarAction {
        override val label: String = "View"
    }
}

internal data class ResolvedErrorSnackbar(
    val message: String,
    val action: ErrorSnackbarAction?,
    val duration: SnackbarDuration,
    val withDismissAction: Boolean,
)

internal fun findEchoException(error: Throwable?): EchoException? {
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

internal fun isHostPermissionDenied(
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

internal fun formatRateLimitCooldown(retryAfterMs: Long?): String {
    if (retryAfterMs == null || retryAfterMs <= 0L) {
        return "Too many requests. Try again later."
    }
    val totalSeconds = ((retryAfterMs + 999L) / 1_000L).coerceAtLeast(1L)
    if (totalSeconds < 60L) {
        return "Too many requests. Try again in ${totalSeconds}s."
    }
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (seconds == 0L) {
        "Too many requests. Try again in ${minutes}m."
    } else {
        "Too many requests. Try again in ${minutes}m ${seconds}s."
    }
}

internal fun formatNetworkErrorMessage(
    network: EchoError.Network,
    rawMessage: String,
): String {
    val custom = rawMessage.takeIf {
        it.isNotBlank() &&
            !it.equals("Network error", ignoreCase = true) &&
            !it.startsWith("HTTP network error", ignoreCase = true)
    } ?: network.message?.let(::cleanSingleLine)?.takeIf {
        it.isNotBlank() &&
            !it.equals("Network error", ignoreCase = true) &&
            !it.startsWith("HTTP network error", ignoreCase = true)
    }
    if (custom != null) return custom
    return when (val code = network.statusCode) {
        null -> "Network error. Check your connection."
        404 -> "Content not found (HTTP 404)"
        408 -> "Request timed out (HTTP 408)"
        in 500..599 -> "Server error (HTTP $code)"
        else -> "Network error (HTTP $code)"
    }
}

internal fun resolveErrorSnackbar(
    error: Throwable? = null,
    echoError: EchoError? = null,
    rawMessage: String? = null,
    fallbackTitle: String,
    header: String = "Error",
    subtitle: String? = null,
    details: String? = null,
    extensionId: String? = null,
    extensionName: String? = null,
    extensionVersion: String? = null,
    extensionSdkVersion: String? = null,
    canSignIn: Boolean = false,
    canOpenPermissions: Boolean = true,
    activeAccountId: String? = null,
    onRetry: (() -> Unit)? = null,
    preferDetails: Boolean = false,
): ResolvedErrorSnackbar {
    val foundException = findEchoException(error)
    val effectiveEchoError = echoError ?: foundException?.error
    val rawText = cleanSingleLine(rawMessage ?: foundException?.message ?: error?.message)
    val effectiveSubtitle = subtitle?.takeIf { it.isNotBlank() } ?: extensionName?.takeIf { it.isNotBlank() }
    val fullDetails = details?.takeIf { it.isNotBlank() }?.let {
        ensureSharedErrorMetadata(
            details = it,
            extensionId = extensionId,
            extensionName = extensionName,
            extensionVersion = extensionVersion,
            extensionSdkVersion = extensionSdkVersion,
        )
    } ?: buildDiagnosticDetails(
        summary = fallbackTitle,
        extensionId = extensionId,
        extensionName = extensionName,
        extensionVersion = extensionVersion,
        extensionSdkVersion = extensionSdkVersion,
        error = error,
        rawMessage = rawText,
    )

    if (isHostPermissionDenied(error, effectiveEchoError, rawText)) {
        return resolvePermissionDeniedSnackbar(
            rawText = rawText,
            header = header,
            subtitle = effectiveSubtitle,
            fullDetails = fullDetails,
            extensionId = extensionId,
            extensionName = extensionName,
            canOpenPermissions = canOpenPermissions,
        )
    }

    return when (effectiveEchoError) {
        EchoError.LoginRequired, EchoError.Unauthorized -> resolveAuthSnackbar(
            echoError = effectiveEchoError,
            rawText = rawText,
            header = header,
            subtitle = effectiveSubtitle,
            fullDetails = fullDetails,
            extensionId = extensionId,
            extensionName = extensionName,
            canSignIn = canSignIn,
            activeAccountId = activeAccountId,
        )
        EchoError.NotSupported -> ResolvedErrorSnackbar(
            message = if (rawText.isNotBlank() && !rawText.equals("Not supported", ignoreCase = true)) {
                rawText
            } else {
                extensionName?.let { "Not supported by $it" } ?: "Not supported"
            },
            action = null,
            duration = SnackbarDuration.Short,
            withDismissAction = false,
        )
        EchoError.RegionLocked -> ResolvedErrorSnackbar(
            message = if (rawText.isNotBlank() && !rawText.equals("Region locked", ignoreCase = true)) {
                rawText
            } else {
                "Not available in your region"
            },
            action = null,
            duration = SnackbarDuration.Short,
            withDismissAction = false,
        )
        is EchoError.RateLimited -> resolveRateLimitedSnackbar(
            rateLimited = effectiveEchoError,
            rawText = rawText,
            header = header,
            subtitle = effectiveSubtitle,
            fullDetails = fullDetails,
            retryKey = buildErrorRetryKey(extensionId, effectiveEchoError, fallbackTitle),
            onRetry = onRetry,
            preferDetails = preferDetails,
        )
        is EchoError.Network -> resolveNetworkSnackbar(
            network = effectiveEchoError,
            rawText = rawText,
            header = header,
            subtitle = effectiveSubtitle,
            fullDetails = fullDetails,
            retryKey = buildErrorRetryKey(extensionId, effectiveEchoError, fallbackTitle),
            onRetry = onRetry,
            preferDetails = preferDetails,
        )
        is EchoError.Custom -> resolveCustomSnackbar(
            custom = effectiveEchoError,
            rawText = rawText,
            fallbackTitle = fallbackTitle,
            header = header,
            subtitle = effectiveSubtitle,
            fullDetails = fullDetails,
        )
        null -> resolveUnexpectedSnackbar(
            rawText = rawText,
            fallbackTitle = fallbackTitle,
            header = header,
            subtitle = effectiveSubtitle,
            fullDetails = fullDetails,
        )
    }
}

private fun resolvePermissionDeniedSnackbar(
    rawText: String,
    header: String,
    subtitle: String?,
    fullDetails: String,
    extensionId: String?,
    extensionName: String?,
    canOpenPermissions: Boolean,
): ResolvedErrorSnackbar {
    val message = rawText.ifBlank {
        extensionName?.let { "$it doesn't have permission for this action" } ?: "Permission denied"
    }
    val action = if (extensionId != null && canOpenPermissions) {
        ErrorSnackbarAction.OpenPermissions(extensionId)
    } else {
        ErrorSnackbarAction.ViewDetails(
            ErrorDetailsRequest(
                header = header,
                title = message,
                details = fullDetails,
                subtitle = subtitle,
            ),
        )
    }
    return ResolvedErrorSnackbar(
        message = message,
        action = action,
        duration = SnackbarDuration.Long,
        withDismissAction = true,
    )
}

private fun resolveAuthSnackbar(
    echoError: EchoError,
    rawText: String,
    header: String,
    subtitle: String?,
    fullDetails: String,
    extensionId: String?,
    extensionName: String?,
    canSignIn: Boolean,
    activeAccountId: String?,
): ResolvedErrorSnackbar {
    if (extensionId != null && canSignIn) {
        val message = when {
            rawText.isNotBlank() && !isGenericAuthMessage(rawText) -> rawText
            activeAccountId != null -> extensionName?.let { "$it session expired" } ?: "Session expired"
            else -> extensionName?.let { "Sign in to $it" } ?: "Sign in required"
        }
        return ResolvedErrorSnackbar(
            message = message,
            action = ErrorSnackbarAction.SignIn(
                extensionId = extensionId,
                expiredAccountId = activeAccountId,
            ),
            duration = SnackbarDuration.Long,
            withDismissAction = true,
        )
    }
    val message = rawText.ifBlank {
        if (echoError == EchoError.Unauthorized) "Access denied" else "Sign in required"
    }
    val action = if (echoError == EchoError.Unauthorized) {
        ErrorSnackbarAction.ViewDetails(
            ErrorDetailsRequest(
                header = header,
                title = message,
                details = fullDetails,
                subtitle = subtitle,
            ),
        )
    } else {
        null
    }
    return ResolvedErrorSnackbar(
        message = message,
        action = action,
        duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
        withDismissAction = action != null,
    )
}

private fun resolveRateLimitedSnackbar(
    rateLimited: EchoError.RateLimited,
    rawText: String,
    header: String,
    subtitle: String?,
    fullDetails: String,
    retryKey: String,
    onRetry: (() -> Unit)?,
    preferDetails: Boolean,
): ResolvedErrorSnackbar {
    val message = if (rawText.isNotBlank() && !isGenericRateLimitMessage(rawText)) {
        rawText
    } else {
        formatRateLimitCooldown(rateLimited.retryAfterMs)
    }
    val inCooldown = (rateLimited.retryAfterMs ?: 0L) > 0L
    val alreadyRetried = !inCooldown && (preferDetails || consumeRecentRetry(retryKey))
    val action = if (onRetry != null && !inCooldown && !alreadyRetried) {
        ErrorSnackbarAction.Retry(onRetry = onRetry, retryKey = retryKey)
    } else {
        ErrorSnackbarAction.ViewDetails(
            ErrorDetailsRequest(
                header = header,
                title = message,
                details = fullDetails,
                subtitle = subtitle,
            ),
        )
    }
    return ResolvedErrorSnackbar(
        message = message,
        action = action,
        duration = SnackbarDuration.Long,
        withDismissAction = true,
    )
}

private fun resolveNetworkSnackbar(
    network: EchoError.Network,
    rawText: String,
    header: String,
    subtitle: String?,
    fullDetails: String,
    retryKey: String,
    onRetry: (() -> Unit)?,
    preferDetails: Boolean,
): ResolvedErrorSnackbar {
    val message = formatNetworkErrorMessage(network, rawText)
    val alreadyRetried = preferDetails || consumeRecentRetry(retryKey)
    val action = if (onRetry != null && !alreadyRetried) {
        ErrorSnackbarAction.Retry(onRetry = onRetry, retryKey = retryKey)
    } else {
        ErrorSnackbarAction.ViewDetails(
            ErrorDetailsRequest(
                header = header,
                title = message,
                details = fullDetails,
                subtitle = subtitle,
            ),
        )
    }
    return ResolvedErrorSnackbar(
        message = message,
        action = action,
        duration = SnackbarDuration.Long,
        withDismissAction = true,
    )
}

private fun resolveCustomSnackbar(
    custom: EchoError.Custom,
    rawText: String,
    fallbackTitle: String,
    header: String,
    subtitle: String?,
    fullDetails: String,
): ResolvedErrorSnackbar {
    val message = rawText
        .ifBlank { cleanSingleLine(custom.message) }
        .ifBlank { fallbackTitle }
    val isInfoOnly = custom.code.uppercase() in INFO_ONLY_CUSTOM_CODES
    val action = if (isInfoOnly) {
        null
    } else {
        ErrorSnackbarAction.ViewDetails(
            ErrorDetailsRequest(
                header = header,
                title = message,
                details = fullDetails,
                subtitle = subtitle,
            ),
        )
    }
    return ResolvedErrorSnackbar(
        message = message,
        action = action,
        duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
        withDismissAction = action != null,
    )
}

private fun resolveUnexpectedSnackbar(
    rawText: String,
    fallbackTitle: String,
    header: String,
    subtitle: String?,
    fullDetails: String,
): ResolvedErrorSnackbar {
    val summary = composeErrorSummary(fallbackTitle = fallbackTitle, rawText = rawText)
    return ResolvedErrorSnackbar(
        message = summary,
        action = ErrorSnackbarAction.ViewDetails(
            ErrorDetailsRequest(
                header = header,
                title = summary,
                details = fullDetails,
                subtitle = subtitle,
            ),
        ),
        duration = SnackbarDuration.Long,
        withDismissAction = true,
    )
}

internal fun composeErrorSummary(fallbackTitle: String, rawText: String): String {
    val cleanFallback = cleanSingleLine(fallbackTitle)
    val cleanRaw = cleanSingleLine(rawText)
    return when {
        cleanRaw.isBlank() -> cleanFallback.ifBlank { "Something went wrong" }
        cleanFallback.isBlank() -> cleanRaw
        cleanRaw.equals(cleanFallback, ignoreCase = true) -> cleanRaw
        cleanRaw.startsWith(cleanFallback, ignoreCase = true) -> cleanRaw
        cleanRaw.length >= SELF_CONTAINED_MESSAGE_MIN_LENGTH -> cleanRaw
        else -> "$cleanFallback: $cleanRaw"
    }
}

internal fun formatExtensionSubtitle(extension: ManagedExtension?): String? {
    if (extension == null) return null
    val ver = extension.version.takeIf { it.isNotBlank() }?.let { "v$it" }
    return listOfNotNull(extension.name.takeIf { it.isNotBlank() }, ver).joinToString(" · ")
        .takeIf { it.isNotBlank() }
}

internal fun formatErrorEnvironmentHeader(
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

internal fun ensureSharedErrorMetadata(
    details: String,
    extension: ManagedExtension? = null,
): String = ensureSharedErrorMetadata(
    details = details,
    extensionId = extension?.id,
    extensionName = extension?.name,
    extensionVersion = extension?.version,
    extensionSdkVersion = extension?.sdkVersion,
)

internal fun ensureSharedErrorMetadata(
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

internal fun buildDiagnosticDetails(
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
    val stack = error?.stackTraceToString()?.takeIf { it.isNotBlank() }
    if (stack != null) {
        if (isNotEmpty()) appendLine()
        append(stack)
    } else if (!rawMessage.isNullOrBlank() && rawMessage != summary) {
        if (isNotEmpty()) appendLine()
        append(rawMessage)
    }
}.trimEnd()

internal fun dispatchErrorSnackbarAction(
    action: ErrorSnackbarAction,
    authController: ExtensionAuthController?,
    onOpenPermissions: (extensionId: String) -> Unit,
    onOpenErrorDetails: (ErrorDetailsRequest) -> Unit,
) {
    when (action) {
        is ErrorSnackbarAction.SignIn -> {
            val controller = authController ?: return
            if (action.expiredAccountId != null) {
                controller.signOutAndOpenLogin(action.extensionId, action.expiredAccountId)
            } else {
                controller.openLogin(action.extensionId)
            }
        }
        is ErrorSnackbarAction.OpenPermissions -> onOpenPermissions(action.extensionId)
        is ErrorSnackbarAction.Retry -> {
            action.retryKey?.let(::recordRecentRetry)
            action.onRetry()
        }
        is ErrorSnackbarAction.ViewDetails -> onOpenErrorDetails(action.request)
    }
}

internal fun cleanSingleLine(raw: String?): String =
    raw?.replace('\n', ' ')
        ?.replace('\r', ' ')
        ?.replace(WHITESPACE_REGEX, " ")
        ?.trim()
        .orEmpty()

private fun isGenericAuthMessage(text: String): Boolean =
    text.equals("Login required", ignoreCase = true) ||
        text.equals("Sign in required", ignoreCase = true) ||
        text.equals("Unauthorized", ignoreCase = true)

private fun isGenericRateLimitMessage(text: String): Boolean =
    text.equals("Rate limited", ignoreCase = true) ||
        text.startsWith("Rate limited;", ignoreCase = true)

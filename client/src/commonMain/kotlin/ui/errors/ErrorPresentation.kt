package dev.brahmkshatriya.echo.app.ui.errors

import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import dev.brahmkshatriya.echo.app.platform.currentEpochMillis
import dev.brahmkshatriya.echo.app.platform.getPlatform
import dev.brahmkshatriya.echo.app.ui.extensions.ExtensionAuthController
import dev.brahmkshatriya.echo.models.EchoError
import kotlin.concurrent.Volatile

private const val RECENT_RETRY_WINDOW_MS = 30_000L
private const val MAX_RECENT_RETRY_ENTRIES = 16
private val INFO_ONLY_CUSTOM_CODES = setOf("UNRELEASED", "UNAVAILABLE", "CANCELLED")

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

    data object OpenExtensions : ErrorSnackbarAction {
        override val label: String = "Extensions"
    }

    data class EnablePlayerExtension(
        val extensionId: String,
        val extensionName: String,
    ) : ErrorSnackbarAction {
        override val label: String = "Enable"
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
    canOpenExtensions: Boolean = false,
    disabledPlayerExtensionId: String? = null,
    disabledPlayerExtensionName: String? = null,
    activeAccountId: String? = null,
    onRetry: (() -> Unit)? = null,
    preferDetails: Boolean = false,
    platformName: String = getPlatform().name,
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

    if (isNoPlayerEngineError(error, rawText)) {
        return resolveNoPlayerEngineSnackbar(
            canOpenExtensions = canOpenExtensions,
            disabledPlayerExtensionId = disabledPlayerExtensionId,
            disabledPlayerExtensionName = disabledPlayerExtensionName,
        )
    }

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

    if (isStorageFullError(error, rawText, fullDetails)) {
        return resolveStorageFullSnackbar(
            fallbackTitle = fallbackTitle,
            header = header,
            subtitle = effectiveSubtitle,
            fullDetails = fullDetails,
            platformName = platformName,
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

internal fun isStorageFullError(
    error: Throwable?,
    rawText: String,
    details: String? = null,
): Boolean {
    if (matchesStorageFullText(rawText) || matchesStorageFullText(details.orEmpty())) return true
    var current = error
    var depth = 0
    while (current != null && depth < 6) {
        if (matchesStorageFullText(current.message.orEmpty())) return true
        current = current.cause
        depth++
    }
    return false
}

private fun matchesStorageFullText(text: String): Boolean =
    text.isNotBlank() && (
        text.contains("No space left on device", ignoreCase = true) ||
            text.contains("ENOSPC", ignoreCase = true) ||
            text.contains("not enough space on the disk", ignoreCase = true) ||
            text.contains("SQLITE_FULL", ignoreCase = true) ||
            text.contains("database or disk is full", ignoreCase = true)
        )

private fun resolveStorageFullSnackbar(
    fallbackTitle: String,
    header: String,
    subtitle: String?,
    fullDetails: String,
    platformName: String,
): ResolvedErrorSnackbar {
    val combined = "$header\n$fallbackTitle\n$fullDetails"
    val isLinux = platformName.contains("Linux", ignoreCase = true)
    val isNotificationArtwork = combined.contains("Prepare local artwork", ignoreCase = true) ||
        combined.contains("Remove local artwork", ignoreCase = true) ||
        combined.contains("kmedia-artwork", ignoreCase = true) ||
        combined.contains("System media controls", ignoreCase = true)
    val isTempLocation = isNotificationArtwork ||
        combined.contains("/tmp", ignoreCase = true) ||
        combined.contains("TMPDIR", ignoreCase = true)
    val message = when {
        isNotificationArtwork && isLinux ->
            "Temp storage (/tmp) is full, so notification artwork couldn't be saved. Free up space in /tmp."
        isNotificationArtwork ->
            "Storage is full, so notification artwork couldn't be saved. Free up space on your device."
        isTempLocation && isLinux ->
            "Temp storage (/tmp) is full. Free up space in /tmp and try again."
        else ->
            "Not enough storage space left on device. Free up space and try again."
    }
    return ResolvedErrorSnackbar(
        message = message,
        action = ErrorSnackbarAction.ViewDetails(
            ErrorDetailsRequest(
                header = header,
                title = message,
                details = fullDetails,
                subtitle = subtitle,
            ),
        ),
        duration = SnackbarDuration.Long,
        withDismissAction = true,
    )
}

internal fun isNoPlayerEngineError(error: Throwable?, rawText: String): Boolean {
    if (rawText.contains("No player engine extension enabled", ignoreCase = true)) return true
    var current = error
    var depth = 0
    while (current != null && depth < 6) {
        if (current::class.simpleName == "NoPlayerEngineException") return true
        if (current.message?.contains("No player engine extension enabled", ignoreCase = true) == true) {
            return true
        }
        current = current.cause
        depth++
    }
    return false
}

private fun resolveNoPlayerEngineSnackbar(
    canOpenExtensions: Boolean,
    disabledPlayerExtensionId: String?,
    disabledPlayerExtensionName: String?,
): ResolvedErrorSnackbar {
    val action = when {
        disabledPlayerExtensionId != null -> ErrorSnackbarAction.EnablePlayerExtension(
            extensionId = disabledPlayerExtensionId,
            extensionName = disabledPlayerExtensionName?.takeIf(String::isNotBlank) ?: disabledPlayerExtensionId,
        )
        canOpenExtensions -> ErrorSnackbarAction.OpenExtensions
        else -> null
    }
    val message = if (disabledPlayerExtensionId != null) {
        val label = disabledPlayerExtensionName?.takeIf(String::isNotBlank) ?: "a player extension"
        "No player engine enabled. Enable $label to play audio"
    } else {
        "No player engine enabled. Install or enable a player extension to play audio"
    }
    return ResolvedErrorSnackbar(
        message = message,
        action = action,
        duration = SnackbarDuration.Long,
        withDismissAction = true,
    )
}

internal fun dispatchErrorSnackbarAction(
    action: ErrorSnackbarAction,
    authController: ExtensionAuthController?,
    onOpenPermissions: (extensionId: String) -> Unit,
    onOpenErrorDetails: (ErrorDetailsRequest) -> Unit,
    onOpenExtensions: (() -> Unit)? = null,
    onEnableExtension: ((extensionId: String, extensionName: String) -> Unit)? = null,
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
        ErrorSnackbarAction.OpenExtensions -> onOpenExtensions?.invoke()
        is ErrorSnackbarAction.EnablePlayerExtension ->
            onEnableExtension?.invoke(action.extensionId, action.extensionName)
        is ErrorSnackbarAction.Retry -> {
            action.retryKey?.let(::recordRecentRetry)
            action.onRetry()
        }
        is ErrorSnackbarAction.ViewDetails -> onOpenErrorDetails(action.request)
    }
}

private fun isGenericAuthMessage(text: String): Boolean =
    text.equals("Login required", ignoreCase = true) ||
        text.equals("Sign in required", ignoreCase = true) ||
        text.equals("Unauthorized", ignoreCase = true)

private fun isGenericRateLimitMessage(text: String): Boolean =
    text.equals("Rate limited", ignoreCase = true) ||
        text.startsWith("Rate limited;", ignoreCase = true)

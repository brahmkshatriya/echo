package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

actual object PlatformLinkOpener {
    private val _status = MutableStateFlow(LinkOpenerStatus(supported = false))
    actual val status: StateFlow<LinkOpenerStatus> = _status.asStateFlow()
    private val _uninstallPrompt = MutableStateFlow<LinkOpenerUninstallPrompt?>(null)
    actual val uninstallPrompt: StateFlow<LinkOpenerUninstallPrompt?> = _uninstallPrompt.asStateFlow()
    private val _installError = MutableStateFlow<String?>(null)
    actual val installError: StateFlow<String?> = _installError.asStateFlow()

    actual suspend fun syncLinkRules(rules: List<EchoLinkRule>) = Unit

    actual suspend fun installOrUpdate(): Result<Unit> =
        Result.failure(UnsupportedOperationException("Link opener is not used on web"))

    actual suspend fun uninstallAndReinstall(): Result<Unit> =
        Result.failure(UnsupportedOperationException("Link opener is not used on web"))

    actual fun dismissUninstallPrompt() = Unit

    actual fun dismissInstallError() = Unit

    actual fun openDefaultLinkSettings(packageName: String?): Result<Unit> =
        Result.failure(UnsupportedOperationException("Link opener is not used on web"))

    actual suspend fun readClipboardUrlIfSupported(): String? = null

    actual fun refreshClipboardUrlHint() = Unit
}

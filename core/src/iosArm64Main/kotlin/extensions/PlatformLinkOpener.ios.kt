package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import dev.brahmkshatriya.echo.manifest.canonicalizeLinkRules
import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIPasteboard
import platform.UIKit.UIPasteboardDetectionPatternProbableWebURL

actual object PlatformLinkOpener {
    private val _status = MutableStateFlow(
        LinkOpenerStatus(
            supported = true,
            requiresUserInstall = false,
            installed = true,
            customSchemes = listOf("echo"),
        ),
    )
    actual val status: StateFlow<LinkOpenerStatus> = _status.asStateFlow()
    private val _uninstallPrompt = MutableStateFlow<LinkOpenerUninstallPrompt?>(null)
    actual val uninstallPrompt: StateFlow<LinkOpenerUninstallPrompt?> = _uninstallPrompt.asStateFlow()
    private val _installError = MutableStateFlow<String?>(null)
    actual val installError: StateFlow<String?> = _installError.asStateFlow()

    @Volatile
    private var currentRules: List<EchoLinkRule> = emptyList()

    actual suspend fun syncLinkRules(rules: List<EchoLinkRule>) {
        val canonical = canonicalizeLinkRules(rules)
        currentRules = canonical
        NSUserDefaults.standardUserDefaults.setObject(
            Json.encodeToString(canonical),
            forKey = "echo.link_rules.json",
        )
        updateStatus(clipboardDetected = _status.value.clipboardUrlDetected)
    }

    actual suspend fun installOrUpdate(): Result<Unit> = Result.success(Unit)

    actual suspend fun uninstallAndReinstall(): Result<Unit> = Result.success(Unit)

    actual fun dismissUninstallPrompt() = Unit

    actual fun dismissInstallError() = Unit

    actual fun openDefaultLinkSettings(packageName: String?): Result<Unit> = Result.success(Unit)

    actual suspend fun readClipboardUrlIfSupported(): String? = withContext(Dispatchers.Main) {
        val candidate = UIPasteboard.generalPasteboard.string?.trim()
        _status.value = _status.value.copy(clipboardUrlDetected = false)
        candidate?.takeIf { looksLikeUrl(it) }
    }

    actual fun refreshClipboardUrlHint() {
        NSOperationQueue.mainQueue.addOperationWithBlock {
            val pasteboard = UIPasteboard.generalPasteboard
            if (!pasteboard.hasStrings) {
                updateStatus(clipboardDetected = false)
                return@addOperationWithBlock
            }
            // Uses UIPasteboard.detectPatternsForPatterns to inspect whether the clipboard holds a URL
            // without reading its content or triggering the system paste banner on iOS 16+.
            pasteboard.detectPatternsForPatterns(setOf(UIPasteboardDetectionPatternProbableWebURL)) { patterns, _ ->
                val hasUrl = patterns?.contains(UIPasteboardDetectionPatternProbableWebURL) == true
                updateStatus(clipboardDetected = hasUrl)
            }
        }
    }

    private fun updateStatus(clipboardDetected: Boolean) {
        val rules = currentRules
        val httpHosts = rules
            .filter { it.isHttpOrHttps && !it.host.isNullOrBlank() }
            .mapNotNull { it.host }
            .distinct()
        val customSchemes = (listOf("echo") + rules.filter { !it.isHttpOrHttps }.map { it.scheme }).distinct()
        _status.value = LinkOpenerStatus(
            supported = true,
            requiresUserInstall = false,
            installed = true,
            needsUpdate = false,
            ruleCount = rules.size,
            httpHosts = httpHosts,
            customSchemes = customSchemes,
            clipboardUrlDetected = clipboardDetected,
        )
    }

    private fun looksLikeUrl(value: String): Boolean {
        val colonIdx = value.indexOf(':')
        return colonIdx > 0 && value.indexOf(' ') !in 0..colonIdx
    }
}

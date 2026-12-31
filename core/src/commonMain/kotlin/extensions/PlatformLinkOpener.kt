package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import kotlinx.coroutines.flow.StateFlow

/**
 * Another installed app currently claiming one or more web link hosts in system link handling.
 */
@Immutable
data class ConflictingLinkApp(
    val packageName: String,
    val label: String,
)

/**
 * Current host-OS integration status for extension deep links ("Echo Link Opener" on Android,
 * OS custom-scheme handlers on Desktop, clipboard/share helpers on iOS).
 */
@Immutable
data class LinkOpenerStatus(
    val supported: Boolean = false,
    val requiresUserInstall: Boolean = false,
    val installed: Boolean = false,
    val needsUpdate: Boolean = false,
    val ruleCount: Int = 0,
    val httpHosts: List<String> = emptyList(),
    val approvedHttpHosts: Set<String> = emptySet(),
    val claimedHttpHosts: Map<String, ConflictingLinkApp> = emptyMap(),
    val customSchemes: List<String> = emptyList(),
    val clipboardUrlDetected: Boolean = false,
)

/**
 * Prompt surfaced when Echo could not install or update the helper Link Opener over an already
 * installed version (for example due to a signing certificate conflict).
 */
@Immutable
data class LinkOpenerUninstallPrompt(
    val reason: String? = null,
)

expect object PlatformLinkOpener {
    val status: StateFlow<LinkOpenerStatus>
    val uninstallPrompt: StateFlow<LinkOpenerUninstallPrompt?>
    val installError: StateFlow<String?>
    suspend fun syncLinkRules(rules: List<EchoLinkRule>)
    suspend fun installOrUpdate(): Result<Unit>
    suspend fun uninstallAndReinstall(): Result<Unit>
    fun dismissUninstallPrompt()
    fun dismissInstallError()
    fun openDefaultLinkSettings(packageName: String? = null): Result<Unit>
    suspend fun readClipboardUrlIfSupported(): String?
    fun refreshClipboardUrlHint()
}

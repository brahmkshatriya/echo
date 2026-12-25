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

expect object PlatformLinkOpener {
    val status: StateFlow<LinkOpenerStatus>
    suspend fun syncLinkRules(rules: List<EchoLinkRule>)
    suspend fun installOrUpdate(): Result<Unit>
    fun openDefaultLinkSettings(packageName: String? = null): Result<Unit>
    suspend fun readClipboardUrlIfSupported(): String?
    fun refreshClipboardUrlHint()
}

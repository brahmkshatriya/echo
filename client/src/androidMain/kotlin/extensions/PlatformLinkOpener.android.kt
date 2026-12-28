package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import dev.brahmkshatriya.linkopener.AndroidLinkOpener
import dev.brahmkshatriya.linkopener.LinkOpenerConfig
import dev.brahmkshatriya.linkopener.LinkRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.Volatile
import dev.brahmkshatriya.linkopener.LinkOpenerStatus as AndroidOpenerStatus

private const val ECHO_LINK_OPENER_PACKAGE = "dev.brahmkshatriya.echo.linkopener"
private const val ECHO_LINK_OPENER_LABEL = "Echo Link Opener"
private const val ECHO_TARGET_URI_PREFIX = "echo://open?url="

actual object PlatformLinkOpener {
    private val _status = MutableStateFlow(
        LinkOpenerStatus(
            supported = true,
            requiresUserInstall = true,
        ),
    )
    actual val status: StateFlow<LinkOpenerStatus> = _status.asStateFlow()

    @Volatile
    private var delegate: AndroidLinkOpener? = null

    actual suspend fun syncLinkRules(rules: List<EchoLinkRule>) {
        val opener = delegateOrNull() ?: return
        opener.syncRules(rules.map { it.toLibraryRule() })
        publishStatus(opener.status.value)
    }

    fun refreshInstalledState() {
        val opener = delegateOrNull() ?: return
        opener.refreshInstalledState()
        publishStatus(opener.status.value)
    }

    internal fun onPackageChanged(packageName: String?) {
        val opener = delegateOrNull() ?: return
        opener.onPackageChanged(packageName)
        publishStatus(opener.status.value)
    }

    actual suspend fun installOrUpdate(): Result<Unit> {
        val opener = delegateOrNull()
            ?: return Result.failure(IllegalStateException("Android context is unavailable"))
        return opener.installOrUpdate()
    }

    actual fun openDefaultLinkSettings(packageName: String?): Result<Unit> {
        val opener = delegateOrNull()
            ?: return Result.failure(IllegalStateException("Android context is unavailable"))
        return if (packageName.isNullOrBlank()) {
            opener.openDefaultLinkSettings()
        } else {
            opener.openDefaultLinkSettings(packageName)
        }
    }

    actual suspend fun readClipboardUrlIfSupported(): String? = null

    actual fun refreshClipboardUrlHint() = Unit

    private fun delegateOrNull(): AndroidLinkOpener? {
        delegate?.let { return it }
        val context = EchoAndroidExtensions.contextOrNull() ?: return null
        return synchronized(this) {
            delegate ?: AndroidLinkOpener(
                context = context,
                config = LinkOpenerConfig(
                    helperPackage = ECHO_LINK_OPENER_PACKAGE,
                    helperLabel = ECHO_LINK_OPENER_LABEL,
                    targetPackage = context.packageName,
                    targetUriPrefix = ECHO_TARGET_URI_PREFIX,
                    reservedSchemes = setOf("echo"),
                ),
            ).also { delegate = it }
        }
    }

    private fun publishStatus(raw: AndroidOpenerStatus) {
        _status.value = LinkOpenerStatus(
            supported = true,
            requiresUserInstall = true,
            installed = raw.installed,
            needsUpdate = raw.needsUpdate,
            ruleCount = raw.ruleCount,
            httpHosts = raw.httpHosts,
            approvedHttpHosts = raw.approvedHttpHosts,
            claimedHttpHosts = raw.claimedHttpHosts.mapValues { [_, app] ->
                ConflictingLinkApp(packageName = app.packageName, label = app.label)
            },
            customSchemes = raw.customSchemes,
        )
    }

    private fun EchoLinkRule.toLibraryRule(): LinkRule =
        LinkRule(scheme = scheme, host = host, pathPrefix = pathPrefix)
}

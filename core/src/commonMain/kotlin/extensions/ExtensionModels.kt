package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.app.playback.PlayerEngine
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.manifest.canonicalizeLinkRules
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.EchoPlayerEngineDescriptor
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.Serializable

/**
 * Origin from which an Echo extension package was installed or discovered.
 */
@Serializable
enum class ExtensionInstallSource(val label: String) {
    /** Bundled directly inside the app binary via the standard extension registration contract. */
    BuiltIn("Built-in"),

    /** Discovered from host OS system extension directories. */
    SystemInstalled("System"),

    /** Imported explicitly by the user from a `.ewasm` package archive. */
    File("File"),
}

/**
 * Persisted metadata for a user-installed [ExtensionInstallSource.File] extension package.
 */
@Serializable
data class InstalledExtensionRecord(
    val packageId: String,
    val fileName: String,
    val formatName: String? = null,
    val installedAtEpochMs: Long = 0L,
    val manifest: EchoManifest,
    val storeUrl: String? = null,
    val storeName: String? = null,
)

/**
 * Persisted Extension Store subscription added by the user.
 */
@Serializable
data class SavedExtensionStore(
    val url: String,
    val name: String,
    val description: String? = null,
    val iconUrl: String? = null,
    val addedAtEpochMs: Long = 0L,
)

/**
 * Persisted account list and active account selection for a single extension.
 */
@Serializable
data class PersistedExtensionAccounts(
    val accounts: List<Account> = emptyList(),
    val activeAccountId: String? = null,
)

/**
 * Cached Wasm handshake metadata persisted per extension ID and package fingerprint so Echo can
 * expose installed `.ewasm` extensions immediately at startup without spawning idle worker
 * subprocesses until an extension is actually needed.
 */
@Serializable
data class CachedWasmHandshakeMetadata(
    val packageFingerprint: String,
    val info: ExtensionInfo,
    val capabilities: Set<Capability>,
    val settingsSchema: List<SettingSchemaItem>,
    val authMethods: List<AuthMethodSpec>,
    val customActions: List<CustomActionSpec>,
    val trackerScope: TrackerScope? = null,
    val trackerProgressIntervalMs: Long? = null,
    val backgroundScope: BackgroundScope? = null,
    val playerEngineDescriptor: EchoPlayerEngineDescriptor? = null,
    val cliCommands: List<CliCommandSpec> = emptyList(),
    val hasSettingChangeListeners: Boolean = false,
    val maxWorkers: Int = 1,
)

/**
 * Runtime lifecycle state of an entry in [ExtensionComponent].
 */
@Immutable
sealed interface ExtensionLoadState {
    data object Unloaded : ExtensionLoadState
    data object Loading : ExtensionLoadState
    data object Loaded : ExtensionLoadState
    data object Disabled : ExtensionLoadState
    data class Error(
        val message: String,
        val details: String = message,
    ) : ExtensionLoadState
}

@Serializable
@Immutable
data class ExtensionLinkPolicy(
    val enabled: Boolean = true,
    val disabledRules: Set<EchoLinkRule> = emptySet(),
) {
    val isDefault: Boolean
        get() = enabled && disabledRules.isEmpty()

    fun filterRules(declared: List<EchoLinkRule>): List<EchoLinkRule> {
        if (!enabled) return emptyList()
        return canonicalizeLinkRules(declared).filterNot { it in disabledRules }
    }

    companion object {
        val Default = ExtensionLinkPolicy()
    }
}

/**
 * Immutable UI snapshot representing a single registered Echo extension across any [ExtensionInstallSource].
 */
@Immutable
data class ManagedExtension(
    val id: String,
    val packageId: String,
    val name: String,
    val description: String,
    val version: String,
    val versionCode: Int,
    val runtime: EchoRuntimeKind,
    val source: ExtensionInstallSource,
    val format: EchoPackageFormat?,
    val sourceLocation: String?,
    val iconBytes: ByteArray?,
    val iconPath: String?,
    val manifest: EchoManifest,
    val entry: EchoExtensionEntry,
    val capabilities: Set<Capability>,
    val settingsSchema: List<SettingSchemaItem>,
    val authMethods: List<AuthMethodSpec>,
    val customActions: List<CustomActionSpec>,
    val cliCommands: List<CliCommandSpec> = emptyList(),
    val state: ExtensionLoadState,
    val enabled: Boolean,
    val canDisable: Boolean,
    val canUninstall: Boolean,
    val accounts: List<Account>,
    val activeAccountId: String?,
    val handle: EchoExtensionHandle? = null,
    val wasmPlayerEngine: PlayerEngine? = null,
    val settingsValues: Map<String, String> = emptyMap(),
    val permissionPolicy: EchoExtensionPermissionPolicy = EchoExtensionPermissionPolicy.Default,
    val linkPolicy: ExtensionLinkPolicy = ExtensionLinkPolicy.Default,
) {
    val playerEngine: PlayerEngine?
        get() = wasmPlayerEngine

    val activeAccount: Account?
        get() = activeAccountId?.let { id -> accounts.firstOrNull { it.id == id } }

    val sdkVersion: String?
        get() = manifest.sdkVersion?.trim()?.takeIf(String::isNotEmpty)

    val isLoaded: Boolean
        get() = state is ExtensionLoadState.Loaded && handle != null

    val hasContentCapabilities: Boolean
        get() = capabilities.hasContentCapabilities()

    val isOpenableContent: Boolean
        get() = hasContentCapabilities && isLoaded

    val supportsLogin: Boolean
        get() = Capability.Auth in capabilities || authMethods.isNotEmpty() || accounts.isNotEmpty()

    val adultContent: EchoAdultContent
        get() = entry.adultContent

    val links: List<EchoLinkRule>
        get() = entry.links

    val enabledLinks: List<EchoLinkRule>
        get() = linkPolicy.filterRules(entry.links)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is ManagedExtension &&
                id == other.id &&
                packageId == other.packageId &&
                name == other.name &&
                description == other.description &&
                version == other.version &&
                versionCode == other.versionCode &&
                runtime == other.runtime &&
                source == other.source &&
                format == other.format &&
                sourceLocation == other.sourceLocation &&
                iconBytes.contentEquals(other.iconBytes) &&
                iconPath == other.iconPath &&
                manifest == other.manifest &&
                entry == other.entry &&
                capabilities == other.capabilities &&
                settingsSchema == other.settingsSchema &&
                authMethods == other.authMethods &&
                customActions == other.customActions &&
                cliCommands == other.cliCommands &&
                state == other.state &&
                enabled == other.enabled &&
                canDisable == other.canDisable &&
                canUninstall == other.canUninstall &&
                accounts == other.accounts &&
                activeAccountId == other.activeAccountId &&
                handle === other.handle &&
                wasmPlayerEngine === other.wasmPlayerEngine &&
                settingsValues == other.settingsValues &&
                permissionPolicy == other.permissionPolicy &&
                linkPolicy == other.linkPolicy
            )

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + packageId.hashCode()
        result = 31 * result + versionCode
        result = 31 * result + source.hashCode()
        result = 31 * result + state.hashCode()
        result = 31 * result + enabled.hashCode()
        result = 31 * result + accounts.hashCode()
        result = 31 * result + activeAccountId.hashCode()
        result = 31 * result + settingsValues.hashCode()
        result = 31 * result + permissionPolicy.hashCode()
        result = 31 * result + linkPolicy.hashCode()
        return result
    }
}

fun Set<Capability>.hasContentCapabilities(): Boolean =
    Capability.HomeFeed in this ||
        Capability.LibraryFeed in this ||
        Capability.SearchFeed in this ||
        Capability.TrackLoad in this ||
        Capability.TrackStream in this

fun Set<Capability>.hasLyricsCapabilities(): Boolean =
    Capability.LyricsForTrack in this || Capability.LyricsSearch in this

fun Set<Capability>.hasTrackerCapabilities(): Boolean =
    Capability.Tracker in this || Capability.TrackerMark in this

fun Set<Capability>.hasPlayerCapabilities(): Boolean =
    Capability.PlayerEngine in this

fun ManagedExtension.roleLabel(): String = when {
    hasContentCapabilities -> "Music"
    Capability.PlayerEngine in capabilities -> "Player"
    capabilities.hasLyricsCapabilities() -> "Lyrics"
    capabilities.hasTrackerCapabilities() -> "Tracker"
    else -> "Extension"
}

/**
 * Metadata for an extension package available to install from a repository or catalog.
 */
@Serializable
@Immutable
data class AvailableExtension(
    val id: String,
    val packageId: String,
    val name: String,
    val description: String,
    val version: String,
    val versionCode: Int,
    val runtime: EchoRuntimeKind,
    val capabilities: Set<Capability>,
    val author: String? = null,
    val repositoryName: String,
    val sourceUrl: String,
    val iconPath: String? = null,
    val tags: List<String> = emptyList(),
    val storeUrl: String? = null,
    val downloadUrl: String? = null,
    val expectedSha256: String? = null,
    val fileName: String? = null,
    val adultContent: EchoAdultContent = EchoAdultContent.No,
)

/**
 * Returns whether an extension with this [EchoAdultContent] rating should be shown in the
 * Extensions list for [showAdultExtensions] (`true` shows `Yes` + `Maybe`; `false` shows `No` + `Maybe`).
 */
fun EchoAdultContent.matchesExtensionsMode(
    showAdultExtensions: Boolean,
): Boolean = if (showAdultExtensions) {
    this != EchoAdultContent.No
} else {
    this != EchoAdultContent.Yes
}

/**
 * Lifecycle state of a cold Wasm runtime or extension module compilation surfaced to the UI.
 */
enum class WasmRuntimeCompileStatus {
    Idle,
    DownloadingRuntime,
    CompilingRuntime,
    CompilingExtension,
    Completed,
    ;

    val isCompiling: Boolean
        get() = this == DownloadingRuntime || this == CompilingRuntime || this == CompilingExtension
}

/**
 * Pending host message raised by an extension via `EchoScope.messages.show`.
 */
data class ExtensionSnackbarMessage(
    val id: Long,
    val extensionId: String,
    val text: String,
    val actionLabel: String?,
    val deferred: CompletableDeferred<Boolean>,
)

/**
 * Pending foreground (`interactive = true`) or hidden background (`interactive = false`) WebView
 * request awaiting completion in the host UI layer.
 */
data class ActiveWebViewRequest(
    val id: Long,
    val extensionId: String,
    val task: WebViewTask,
    val deferred: CompletableDeferred<WebViewResult>,
    val isCookieUrlAllowed: (String) -> Boolean = { true },
)

/**
 * Live progress state reported by an extension via [dev.brahmkshatriya.echo.models.ExtensionEvent.Progress].
 */
@Immutable
@Serializable
data class ExtensionProgressEntry(
    val extensionId: String,
    val operationId: String,
    val label: String,
    val completed: Long = 0L,
    val total: Long? = null,
) {
    val fraction: Float?
        get() {
            val max = total ?: return null
            if (max <= 0L) return null
            return (completed.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        }
}

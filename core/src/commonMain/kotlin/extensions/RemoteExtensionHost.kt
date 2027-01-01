package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.settings.StreamQualityPreference
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoResolvedExtensionCandidate
import dev.brahmkshatriya.echo.host.EchoResolvedSource
import dev.brahmkshatriya.echo.host.EchoResolvedStore
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.EchoPlayerEngineDescriptor
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackerScope
import kotlinx.serialization.Serializable

@Serializable
sealed interface RemoteExtensionLoadState {
    @Serializable
    data object Unloaded : RemoteExtensionLoadState

    @Serializable
    data object Loading : RemoteExtensionLoadState

    @Serializable
    data object Loaded : RemoteExtensionLoadState

    @Serializable
    data object Disabled : RemoteExtensionLoadState

    @Serializable
    data class Error(
        val message: String,
        val details: String = message,
    ) : RemoteExtensionLoadState
}

fun ExtensionLoadState.toRemoteState(): RemoteExtensionLoadState = when (this) {
    ExtensionLoadState.Unloaded -> RemoteExtensionLoadState.Unloaded
    ExtensionLoadState.Loading -> RemoteExtensionLoadState.Loading
    ExtensionLoadState.Loaded -> RemoteExtensionLoadState.Loaded
    ExtensionLoadState.Disabled -> RemoteExtensionLoadState.Disabled
    is ExtensionLoadState.Error -> RemoteExtensionLoadState.Error(
        message = message,
        details = details,
    )
}

fun RemoteExtensionLoadState.toLocalState(): ExtensionLoadState = when (this) {
    RemoteExtensionLoadState.Unloaded -> ExtensionLoadState.Unloaded
    RemoteExtensionLoadState.Loading -> ExtensionLoadState.Loading
    RemoteExtensionLoadState.Loaded -> ExtensionLoadState.Loaded
    RemoteExtensionLoadState.Disabled -> ExtensionLoadState.Disabled
    is RemoteExtensionLoadState.Error -> ExtensionLoadState.Error(
        message = message,
        details = details,
    )
}

@Serializable
data class RemoteManagedExtensionState(
    val id: String,
    val packageId: String,
    val name: String,
    val description: String,
    val version: String,
    val versionCode: Int,
    val runtime: EchoRuntimeKind,
    val source: ExtensionInstallSource,
    val format: EchoPackageFormat? = null,
    val sourceLocation: String? = null,
    val iconBase64: String? = null,
    val iconPath: String? = null,
    val manifest: EchoManifest,
    val entry: EchoExtensionEntry,
    val capabilities: Set<Capability>,
    val settingsSchema: List<SettingSchemaItem>,
    val authMethods: List<AuthMethodSpec>,
    val customActions: List<CustomActionSpec>,
    val cliCommands: List<CliCommandSpec> = emptyList(),
    val state: RemoteExtensionLoadState,
    val enabled: Boolean,
    val canDisable: Boolean,
    val canUninstall: Boolean,
    val accounts: List<Account>,
    val activeAccountId: String? = null,
    val settingsValues: Map<String, String> = emptyMap(),
    val permissionPolicy: EchoExtensionPermissionPolicy = EchoExtensionPermissionPolicy.Default,
    val linkPolicy: ExtensionLinkPolicy = ExtensionLinkPolicy.Default,
    val hasLoadedHandle: Boolean = false,
    val needsMaterializedLocalCovers: Boolean = false,
    val trackerScope: TrackerScope? = null,
    val trackerProgressIntervalMs: Long? = null,
    val backgroundScope: BackgroundScope? = null,
    val playerEngineDescriptor: EchoPlayerEngineDescriptor? = null,
    val echoVersion: String = "0.0.1",
    val platformKind: PlatformKind = PlatformKind.Linux,
    val runtimeTier: RuntimeTier = RuntimeTier.Wasm,
) {
    fun toExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = id,
        packageId = packageId,
        name = name,
        version = version,
        echoVersion = echoVersion,
        platform = platformKind,
        runtime = runtimeTier,
    )
}

@Serializable
data class RemoteExtensionsSnapshot(
    val extensions: List<RemoteManagedExtensionState> = emptyList(),
    val selectedContentExtensionId: String? = null,
    val isDiscovering: Boolean = false,
    val lastError: String? = null,
    val savedStores: List<SavedExtensionStore> = emptyList(),
    val isCheckingUpdates: Boolean = false,
    val availableUpdates: Map<String, EchoAvailableUpdate> = emptyMap(),
    val updatingPackageIds: Set<String> = emptySet(),
    val availableExtensions: List<AvailableExtension> = emptyList(),
    val installingPackageIds: Set<String> = emptySet(),
    val wasmCompileStatus: String = WasmRuntimeCompileStatus.Idle.name,
    val wasmCompilingExtensionName: String? = null,
    val extensionSearchHistory: List<String> = emptyList(),
    val preferredWebViewBackendId: String? = null,
    val showAdultExtensions: Boolean = false,
    val activeProgress: Map<String, List<ExtensionProgressEntry>> = emptyMap(),
    val iconsOmitted: Boolean = false,
    val catalogOmitted: Boolean = false,
)

/**
 * Remote host delegate installed on a mirrored UI [ExtensionComponent] so all extension lifecycle,
 * auth, settings, store, install/update, and wire calls execute authoritatively inside `echo --core`.
 */
interface RemoteExtensionHostDelegate {
    suspend fun invokeExtensionWire(extensionId: String, requestBytes: ByteArray): ByteArray
    suspend fun initialize()
    suspend fun rescanSystemExtensions(): Result<Unit>
    suspend fun checkForUpdates(force: Boolean): Result<Map<String, EchoAvailableUpdate>>
    suspend fun refreshExtensionsAndUpdates(): Result<Unit>
    suspend fun updateExtensionPackage(packageId: String): Result<List<String>>
    suspend fun updateAllExtensions(): Result<Unit>
    fun reorderExtensions(orderedIds: List<String>)
    fun addExtensionSearchHistory(query: String)
    fun removeExtensionSearchHistory(query: String)
    fun clearExtensionSearchHistory()
    suspend fun installFromBytes(
        fileName: String,
        bytes: ByteArray,
        storeUrl: String?,
        storeName: String?,
    ): Result<List<String>>
    suspend fun installFromPath(path: String): Result<List<String>>
    suspend fun installLocalFilePath(path: String): Result<List<String>>
    suspend fun installFromUrl(url: String): Result<List<String>>
    suspend fun resolveInstallSource(input: String): Result<EchoResolvedSource>
    suspend fun resolveLocalFilePaths(paths: List<String>): Result<EchoResolvedSource> =
        Result.failure(UnsupportedOperationException("Local path resolution is unavailable"))
    suspend fun saveExtensionStore(store: EchoResolvedStore)
    suspend fun removeExtensionStore(storeUrl: String)
    suspend fun installResolvedCandidates(
        candidates: List<EchoResolvedExtensionCandidate>,
        saveStore: EchoResolvedStore?,
    ): Result<List<String>>
    suspend fun installFromSource(input: String): Result<List<String>>
    suspend fun installAvailableExtension(extension: AvailableExtension): Result<List<String>>
    fun setAppInForeground(inForeground: Boolean)
    suspend fun selectContentExtension(extensionId: String): Result<Unit>
    suspend fun setExtensionEnabled(extensionId: String, enabled: Boolean): Result<Unit>
    suspend fun reloadExtension(extensionId: String): Result<Unit>
    suspend fun uninstallByIdOrPackage(idOrPackageId: String): Result<String>
    suspend fun uninstallFilePackage(packageId: String): Result<Unit>
    suspend fun updatePermissionPolicy(
        extensionId: String,
        policy: EchoExtensionPermissionPolicy,
    ): Result<Boolean>
    suspend fun updateLinkPolicy(extensionId: String, policy: ExtensionLinkPolicy): Result<Unit>
    suspend fun exportSettingsJson(extensionId: String): String
    suspend fun importSettingsJson(extensionId: String, rawJson: String): Result<Int>
    suspend fun exportExtensionBackup(extensionId: String): ByteArray
    suspend fun importExtensionBackup(extensionId: String, zipBytes: ByteArray): Result<ExtensionBackupImportResult>
    suspend fun resetExtensionData(extensionId: String): Result<Unit>
    suspend fun exportUnifiedBackup(
        appSettingsJson: String? = null,
        themeSeedImageBytes: ByteArray? = null,
    ): ByteArray
    suspend fun importUnifiedBackup(zipBytes: ByteArray): Result<UnifiedBackupImportResult>
    suspend fun updateSetting(extensionId: String, key: String, encodedValue: String): Result<Unit>
    suspend fun invokeSettingAction(extensionId: String, key: String): Result<Boolean>
    suspend fun submitFormLogin(
        extensionId: String,
        methodId: String,
        values: Map<String, String>,
    ): Result<AuthResult>
    suspend fun completeWebLogin(
        extensionId: String,
        method: AuthMethodSpec.WebLogin,
    ): Result<AuthResult>
    suspend fun selectAccount(extensionId: String, accountId: String?): Result<Unit>
    suspend fun signOutAccount(extensionId: String, accountId: String): Result<Unit>
    suspend fun setPreferredWebViewBackend(backendId: String?)
    suspend fun handleIncomingUrl(
        rawUrl: String,
        allowFallbackAll: Boolean,
    ): Result<ExtensionComponent.ResolvedDeepLink?>
    fun updateShowAdultExtensions(enabled: Boolean)
    fun acknowledgeWasmRuntimeCompileCompleted()
    fun readCachedAssetSync(packageId: String, path: String): ByteArray? = null
}

/**
 * Remote playback bridge delegate installed on a mirrored UI [ExtensionPlaybackBridge] so every
 * queue, radio, feed-play, and bridge preference change executes authoritatively inside `echo --core`.
 */
interface RemotePlaybackBridgeDelegate {
    fun playTracks(
        extensionId: String,
        tracks: List<Track>,
        startIndex: Int,
        queueTitle: String,
        shuffle: Boolean,
        source: QueueSource?,
        nextCursor: String? = null,
    ): String?
    fun playTrack(
        extensionId: String,
        track: Track,
        queueTitle: String,
        source: QueueSource?,
    )
    fun playNext(extensionId: String, track: Track)
    fun addToQueue(extensionId: String, track: Track)
    suspend fun playMediaItem(extensionId: String, item: MediaItem, shuffle: Boolean): Result<Unit>
    suspend fun playFeedTracks(
        extensionId: String,
        feed: FeedRef,
        queueTitle: String,
        shuffle: Boolean,
        activeQuery: FeedQuery?,
        source: QueueSource?,
    ): Result<Unit>
    suspend fun enqueueMediaItem(extensionId: String, item: MediaItem, next: Boolean): Result<Int>
    suspend fun enqueueFeedTracks(
        extensionId: String,
        feed: FeedRef,
        queueTitle: String,
        next: Boolean,
        activeQuery: FeedQuery?,
        source: QueueSource?,
    ): Result<Int>
    suspend fun startRadio(
        extensionId: String,
        item: Actionable,
        context: Actionable?,
        shuffle: Boolean,
    ): Result<Unit>
    fun setKeepPlayerQueue(enabled: Boolean)
    fun setPreferredStreamQuality(quality: StreamQualityPreference)
    fun setPreferredPlayerExtensionId(extensionId: String?)
    fun setAutoStartRadio(enabled: Boolean)
}

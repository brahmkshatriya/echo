package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.app.extensions.AvailableExtension
import dev.brahmkshatriya.echo.app.extensions.ExtensionBackupImportResult
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionLinkPolicy
import dev.brahmkshatriya.echo.app.extensions.RemoteExtensionsSnapshot
import dev.brahmkshatriya.echo.app.extensions.UnifiedBackupImportResult
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_VERSION
import dev.brahmkshatriya.echo.app.platform.ECHO_SDK_VERSION
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.playback.MediaQuality
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerAudioStreamInfo
import dev.brahmkshatriya.echo.app.playback.PlayerQueue
import dev.brahmkshatriya.echo.app.playback.QueueEntry
import dev.brahmkshatriya.echo.app.playback.QueueSeed
import dev.brahmkshatriya.echo.app.playback.RemotePlaybackErrorInfo
import dev.brahmkshatriya.echo.app.playback.RemotePlaybackSnapshot
import dev.brahmkshatriya.echo.app.playback.RemoteTimelineSample
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.playback.SelectionReason
import dev.brahmkshatriya.echo.app.playback.SleepTimerState
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.StreamQualityPreference
import dev.brahmkshatriya.echo.app.storage.decodeQueueSourceJson
import dev.brahmkshatriya.echo.app.storage.encodeQueueSourceJson
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoResolvedExtensionCandidate
import dev.brahmkshatriya.echo.host.EchoResolvedSource
import dev.brahmkshatriya.echo.host.EchoResolvedStore
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.CliChoiceOption
import dev.brahmkshatriya.echo.models.CliCommandInput
import dev.brahmkshatriya.echo.models.CliCommandResult
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val CoreProtocolJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
    classDiscriminator = "#class"
}

fun currentCoreBuildId(): String = "$ECHO_APP_VERSION:$ECHO_SDK_VERSION"

data class CoreLockInfo(
    val port: Int,
    val token: String,
    val pid: Int,
    val buildId: String? = null,
)

fun readCoreLock(): CoreLockInfo? {
    val text = coreReadTextFile(coreCacheFilePath(ECHO_CORE_LOCK_FILE))?.trim() ?: return null
    val parts = text.split('|')
    if (parts.size < 3) return null
    val port = parts[0].toIntOrNull() ?: return null
    val token = parts[1].takeIf(String::isNotEmpty) ?: return null
    val pid = parts[2].toIntOrNull() ?: return null
    val buildId = parts.getOrNull(3)?.takeIf(String::isNotBlank)
    return CoreLockInfo(port, token, pid, buildId)
}

fun writeCoreLock(info: CoreLockInfo): Boolean {
    val content = buildString {
        append(info.port).append('|').append(info.token).append('|').append(info.pid)
        info.buildId?.takeIf(String::isNotBlank)?.let { append('|').append(it) }
    }
    return coreWriteTextFileAtomic(
        path = coreCacheFilePath(ECHO_CORE_LOCK_FILE),
        content = content,
        privateOwnerOnly = true,
    )
}

fun deleteCoreLockIfMatches(expected: CoreLockInfo) {
    val current = readCoreLock()
    if (current == expected) {
        coreDeleteFile(coreCacheFilePath(ECHO_CORE_LOCK_FILE))
    }
}

@Serializable
data class CoreUiWindowState(
    val uiSessionStateJson: String? = null,
    val persistedBackStackJson: String? = null,
    val persistedPlayerExpanded: Boolean = false,
    val windowWidthDp: Float? = null,
    val windowHeightDp: Float? = null,
    val windowPosXDp: Float? = null,
    val windowPosYDp: Float? = null,
    val windowPlacement: String? = null,
)

@Serializable
data class CoreMediaQualityDto(
    val id: String,
    val label: String,
    val uri: String,
    val mimeType: String? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val bitrateEstimated: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val streamableId: String? = null,
    val isResolved: Boolean = true,
    val replayGain: ReplayGain? = null,
)

@Serializable
data class CorePlayableMediaDto(
    val id: String,
    val uri: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val artworkUri: String? = null,
    val durationMs: Long? = null,
    val kind: String = MediaKind.Audio.name,
    val mimeType: String? = null,
    val qualities: List<CoreMediaQualityDto> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val extensionId: String? = null,
    val sourceTrack: Track? = null,
    val isStreamResolved: Boolean = true,
)

@Serializable
data class CoreQueueEntryDto(
    val id: Int,
    val media: CorePlayableMediaDto,
    val sourceOverrideJson: String? = null,
)

@Serializable
data class CorePlayerQueueDto(
    val id: String,
    val title: String,
    val entries: List<CoreQueueEntryDto>,
    val sourceJson: String? = null,
    val unshuffledOrder: List<Int> = emptyList(),
    val shuffleEnabled: Boolean = false,
    val repeatMode: String = RepeatMode.Off.name,
    val hasMorePages: Boolean = false,
)

@Serializable
data class CoreQueueSeedDto(
    val id: String,
    val title: String,
    val items: List<CorePlayableMediaDto>,
    val sourceJson: String? = null,
)

@Serializable
data class CoreAudioStreamInfoDto(
    val bitrateBps: Int? = null,
    val bitrateEstimated: Boolean = false,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val channelCount: Int? = null,
    val codec: String? = null,
    val mimeType: String? = null,
)

@Serializable
data class CoreSleepTimerDto(
    val kind: String = "Off",
    val totalMs: Long = 0L,
    val endEpochMs: Long = 0L,
    val entryId: Int = -1,
)

@Serializable
data class CorePlaybackErrorDto(
    val id: Long,
    val title: String,
    val details: String,
    val header: String = "Playback Error",
    val subtitle: String? = null,
    val extensionId: String? = null,
    val echoError: EchoError? = null,
    val rawMessage: String? = null,
)

@Serializable
data class CorePlaybackSnapshotDto(
    val queues: List<CorePlayerQueueDto> = emptyList(),
    val currentEntryId: Int = -1,
    val selectionReason: String = SelectionReason.Manual.name,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val hasActivatedPlayback: Boolean = false,
    val radioEnabled: Boolean = false,
    val volume: Float = 1f,
    val lastAudibleVolume: Float = 1f,
    val favourites: Set<String> = emptySet(),
    val selectedQualities: Map<String, String> = emptyMap(),
    val manualQualities: Map<String, String> = emptyMap(),
    val autoManagedMediaIds: Set<String> = emptySet(),
    val autoQualityModeEnabled: Boolean = false,
    val autoQualityStatusLabel: String? = null,
    val sleepTimer: CoreSleepTimerDto = CoreSleepTimerDto(),
    val sleepTimerRemainingMs: Long = 0L,
    val activeAudioInfo: CoreAudioStreamInfoDto? = null,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long? = null,
    val durationMs: Long = 0L,
    val speed: Double = 1.0,
    val backendPlaying: Boolean = false,
    val isLive: Boolean = false,
    val hasVideoDeck: Boolean = false,
    val pendingErrors: List<CorePlaybackErrorDto> = emptyList(),
    val discontinuityEpoch: Long = 0L,
)

@Serializable
data class CoreTimelineSampleDto(
    val entryId: Int,
    val positionMs: Long,
    val bufferedPositionMs: Long? = null,
    val durationMs: Long? = null,
    val speed: Double = 1.0,
    val backendPlaying: Boolean = false,
    val isLive: Boolean = false,
    val isLoading: Boolean = false,
    val activeAudioInfo: CoreAudioStreamInfoDto? = null,
    val discontinuityEpoch: Long = 0L,
    val sleepTimerRemainingMs: Long = 0L,
)

@Serializable
data class CoreResolvedDeepLinkDto(
    val extensionId: String,
    val extensionName: String,
    val url: String,
    val target: DeepLinkTarget,
    val preferDetailPage: Boolean = false,
)

@Serializable
data class CoreAudioOutputDto(
    val id: String,
    val name: String,
    val isDefault: Boolean = false,
)

@Serializable
sealed interface CoreWireMessage {
    @Serializable
    data class Auth(val token: String) : CoreWireMessage

    @Serializable
    data class AuthOk(val pid: Int) : CoreWireMessage

    @Serializable
    data class Request(val id: Long, val payload: CoreRequest) : CoreWireMessage

    @Serializable
    data class Notification(val payload: CoreRequest) : CoreWireMessage

    @Serializable
    data class Response(
        val id: Long,
        val ok: Boolean,
        val payload: CoreResponse? = null,
        val error: String? = null,
        val errorCode: String? = null,
    ) : CoreWireMessage

    @Serializable
    data class Event(val payload: CoreEvent) : CoreWireMessage
}

@Serializable
sealed interface CoreRequest {
    // Session / Lifecycle
    @Serializable data object Ping : CoreRequest
    @Serializable data class AttachUi(val enableTray: Boolean = true) : CoreRequest
    @Serializable data class AttachCli(val canRenderUi: Boolean = false) : CoreRequest
    @Serializable data class DetachUi(val uiState: CoreUiWindowState) : CoreRequest
    @Serializable data object Shutdown : CoreRequest
    @Serializable data class SetTrayEnabled(val enabled: Boolean) : CoreRequest
    @Serializable data object GetRuntimeStatus : CoreRequest
    @Serializable data object ListAudioOutputs : CoreRequest
    @Serializable data class WakeUi(
        val openUrl: String? = null,
        val playFiles: List<String> = emptyList(),
    ) : CoreRequest
    @Serializable data class UpdateTrayIcon(
        val bgraBase64: String,
        val width: Int,
        val height: Int,
    ) : CoreRequest

    // Playback commands
    @Serializable data object Play : CoreRequest
    @Serializable data object Pause : CoreRequest
    @Serializable data object TogglePlayPause : CoreRequest
    @Serializable data object Next : CoreRequest
    @Serializable data object Previous : CoreRequest
    @Serializable data class SelectEntry(val entryId: Int) : CoreRequest
    @Serializable data class SeekTo(val entryId: Int, val positionMs: Float) : CoreRequest
    @Serializable data class SetVolume(val volume: Float) : CoreRequest
    @Serializable data class SetShuffle(val enabled: Boolean, val currentEntryId: Int) : CoreRequest
    @Serializable data class SetRepeatMode(val mode: String) : CoreRequest
    @Serializable data class SetFavourite(val entryId: Int, val favourite: Boolean) : CoreRequest
    @Serializable data class EnqueueNext(val items: List<CorePlayableMediaDto>, val sourceJson: String) : CoreRequest
    @Serializable data class AddToQueue(val items: List<CorePlayableMediaDto>, val sourceJson: String) : CoreRequest
    @Serializable data class ReplaceQueue(
        val seeds: List<CoreQueueSeedDto>,
        val startPlaying: Boolean,
        val startIndex: Int,
        val shuffle: Boolean,
        val keepStartIndexOnShuffle: Boolean,
    ) : CoreRequest
    @Serializable data object ClearQueue : CoreRequest
    @Serializable data class RemoveQueueGroup(val queueId: String) : CoreRequest
    @Serializable data class MoveQueueEntry(val fromEntryId: Int, val toIndex: Int) : CoreRequest
    @Serializable data class SelectQuality(val entryId: Int, val qualityId: String) : CoreRequest
    @Serializable data class SelectAutoQuality(val entryId: Int) : CoreRequest
    @Serializable data class SelectAudioOutput(val id: String?) : CoreRequest
    @Serializable data class SetSleepTimerDuration(val durationMs: Long) : CoreRequest
    @Serializable data object SetSleepTimerEndOfTrack : CoreRequest
    @Serializable data object CancelSleepTimer : CoreRequest
    @Serializable data class DismissError(val id: Long) : CoreRequest
    @Serializable data class RequestQueueLoadMore(val queueId: String) : CoreRequest
    @Serializable data class SetAnalyzerActive(val active: Boolean) : CoreRequest
    @Serializable data class PlayLocalFiles(val paths: List<String>) : CoreRequest

    // Video SHM
    @Serializable data class AttachVideo(
        val maxWidth: Int = 1920,
        val maxHeight: Int = 1080,
        val scale: String = "Fit",
    ) : CoreRequest
    @Serializable data object DetachVideo : CoreRequest
    @Serializable data class AttachBackgroundVideo(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val maxWidth: Int = 1080,
        val maxHeight: Int = 1080,
        val scale: String = "Crop",
        val playing: Boolean = true,
    ) : CoreRequest
    @Serializable data class SetBackgroundVideoPlaying(val playing: Boolean) : CoreRequest
    @Serializable data object DetachBackgroundVideo : CoreRequest

    // Playback bridge
    @Serializable data class BridgePlayTracks(
        val extensionId: String,
        val tracks: List<Track>,
        val startIndex: Int = 0,
        val queueTitle: String = "",
        val shuffle: Boolean = false,
        val sourceJson: String? = null,
        val nextCursor: String? = null,
    ) : CoreRequest
    @Serializable data class BridgePlayTrack(
        val extensionId: String,
        val track: Track,
        val queueTitle: String = "",
        val sourceJson: String? = null,
    ) : CoreRequest
    @Serializable data class BridgePlayNext(val extensionId: String, val track: Track) : CoreRequest
    @Serializable data class BridgeAddToQueue(val extensionId: String, val track: Track) : CoreRequest
    @Serializable data class BridgePlayMediaItem(
        val extensionId: String,
        val item: MediaItem,
        val shuffle: Boolean = false,
    ) : CoreRequest
    @Serializable data class BridgePlayFeedTracks(
        val extensionId: String,
        val feed: FeedRef,
        val queueTitle: String,
        val shuffle: Boolean = false,
        val activeQuery: FeedQuery? = null,
        val sourceJson: String? = null,
    ) : CoreRequest
    @Serializable data class BridgeEnqueueMediaItem(
        val extensionId: String,
        val item: MediaItem,
        val next: Boolean,
    ) : CoreRequest
    @Serializable data class BridgeEnqueueFeedTracks(
        val extensionId: String,
        val feed: FeedRef,
        val queueTitle: String,
        val next: Boolean,
        val activeQuery: FeedQuery? = null,
        val sourceJson: String? = null,
    ) : CoreRequest
    @Serializable data class BridgeStartRadio(
        val extensionId: String,
        val item: Actionable,
        val context: Actionable? = null,
        val shuffle: Boolean = false,
    ) : CoreRequest
    @Serializable data class BridgeSetKeepPlayerQueue(val enabled: Boolean) : CoreRequest
    @Serializable data class BridgeSetPreferredStreamQuality(val quality: StreamQualityPreference) : CoreRequest
    @Serializable data class BridgeSetPreferredPlayerExtensionId(val extensionId: String?) : CoreRequest
    @Serializable data class BridgeSetAutoStartRadio(val enabled: Boolean) : CoreRequest

    // Extension wire + host operations
    @Serializable data class ExtWireCall(val extensionId: String, val requestBase64: String) : CoreRequest
    @Serializable data object ExtInitialize : CoreRequest
    @Serializable data object ExtRescanSystem : CoreRequest
    @Serializable data class ExtCheckForUpdates(val force: Boolean = true) : CoreRequest
    @Serializable data object ExtRefreshExtensionsAndUpdates : CoreRequest
    @Serializable data class ExtUpdatePackage(val packageId: String) : CoreRequest
    @Serializable data object ExtUpdateAll : CoreRequest
    @Serializable data class ExtReorder(val orderedIds: List<String>) : CoreRequest
    @Serializable data class ExtSearchHistoryAdd(val query: String) : CoreRequest
    @Serializable data class ExtSearchHistoryRemove(val query: String) : CoreRequest
    @Serializable data object ExtSearchHistoryClear : CoreRequest
    @Serializable data class ExtInstallFromBytes(
        val fileName: String,
        val bytesBase64: String,
        val storeUrl: String? = null,
        val storeName: String? = null,
    ) : CoreRequest
    @Serializable data class ExtInstallFromPath(val path: String) : CoreRequest
    @Serializable data class ExtInstallLocalFilePath(val path: String) : CoreRequest
    @Serializable data class ExtInstallFromUrl(val url: String) : CoreRequest
    @Serializable data class ExtResolveInstallSource(val input: String) : CoreRequest
    @Serializable data class ExtResolveLocalFilePaths(val paths: List<String>) : CoreRequest
    @Serializable data class ExtSaveStore(val store: EchoResolvedStore) : CoreRequest
    @Serializable data class ExtRemoveStore(val storeUrl: String) : CoreRequest
    @Serializable data class ExtInstallResolvedCandidates(
        val candidates: List<EchoResolvedExtensionCandidate>,
        val saveStore: EchoResolvedStore? = null,
    ) : CoreRequest
    @Serializable data class ExtInstallFromSource(val input: String) : CoreRequest
    @Serializable data class ExtInstallAvailable(val extension: AvailableExtension) : CoreRequest
    @Serializable data class ExtSetAppInForeground(val inForeground: Boolean) : CoreRequest
    @Serializable data class ExtSelectContent(val extensionId: String) : CoreRequest
    @Serializable data class ExtSetEnabled(val extensionId: String, val enabled: Boolean) : CoreRequest
    @Serializable data class ExtReload(val extensionId: String) : CoreRequest
    @Serializable data class ExtUninstallByIdOrPackage(val idOrPackageId: String) : CoreRequest
    @Serializable data class ExtUninstallFilePackage(val packageId: String) : CoreRequest
    @Serializable data class ExtUpdatePermissionPolicy(
        val extensionId: String,
        val policy: EchoExtensionPermissionPolicy,
    ) : CoreRequest
    @Serializable data class ExtUpdateLinkPolicy(
        val extensionId: String,
        val policy: ExtensionLinkPolicy,
    ) : CoreRequest
    @Serializable data class ExtExportSettingsJson(val extensionId: String) : CoreRequest
    @Serializable data class ExtImportSettingsJson(val extensionId: String, val rawJson: String) : CoreRequest
    @Serializable data class ExtExportBackup(val extensionId: String) : CoreRequest
    @Serializable data class ExtImportBackup(val extensionId: String, val zipBase64: String) : CoreRequest
    @Serializable data class ExtResetData(val extensionId: String) : CoreRequest
    @Serializable data class ExportUnifiedBackup(
        val appSettingsJson: String? = null,
        val themeSeedImageBase64: String? = null,
    ) : CoreRequest
    @Serializable data class ImportUnifiedBackup(val zipBase64: String) : CoreRequest
    @Serializable data class ExtUpdateSetting(
        val extensionId: String,
        val key: String,
        val encodedValue: String,
    ) : CoreRequest
    @Serializable data class ExtInvokeSettingAction(val extensionId: String, val key: String) : CoreRequest
    @Serializable data class ExtSubmitFormLogin(
        val extensionId: String,
        val methodId: String,
        val values: Map<String, String>,
    ) : CoreRequest
    @Serializable data class ExtCompleteWebLogin(
        val extensionId: String,
        val method: AuthMethodSpec.WebLogin,
    ) : CoreRequest
    @Serializable data class ExtSelectAccount(val extensionId: String, val accountId: String?) : CoreRequest
    @Serializable data class ExtSignOutAccount(val extensionId: String, val accountId: String) : CoreRequest
    @Serializable data class ExtSetPreferredWebViewBackend(val backendId: String?) : CoreRequest
    @Serializable data class ExtHandleIncomingUrl(
        val rawUrl: String,
        val allowFallbackAll: Boolean = false,
    ) : CoreRequest
    @Serializable data class ExtUpdateShowAdultExtensions(val enabled: Boolean) : CoreRequest
    @Serializable data object ExtAcknowledgeWasmCompileCompleted : CoreRequest
    @Serializable data class ExtReadCachedAsset(val packageId: String, val path: String) : CoreRequest

    // App settings & UI relays
    @Serializable data object GetAppSettings : CoreRequest
    @Serializable data class UpdateAppSettings(val snapshot: AppSettingsSnapshot) : CoreRequest
    @Serializable data class WebViewReply(
        val requestId: Long,
        val ok: Boolean,
        val result: WebViewResult? = null,
        val cancelled: Boolean = false,
        val errorMessage: String? = null,
    ) : CoreRequest
    @Serializable data class SnackbarReply(
        val messageId: Long,
        val actionClicked: Boolean,
    ) : CoreRequest
    @Serializable data class PickFolderReply(
        val requestId: Long,
        val path: String? = null,
        val cancelled: Boolean = false,
        val errorMessage: String? = null,
    ) : CoreRequest
    @Serializable data class ExtInvokeCliCommand(
        val extensionId: String,
        val input: CliCommandInput,
    ) : CoreRequest
    @Serializable data class CliSessionReply(
        val requestId: Long,
        val textValue: String? = null,
        val boolValue: Boolean = false,
        val cancelled: Boolean = false,
    ) : CoreRequest
}

@Serializable
sealed interface CoreResponse {
    @Serializable data object UnitOk : CoreResponse
    @Serializable data class Pong(val pid: Int) : CoreResponse
    @Serializable data class BoolResult(val value: Boolean) : CoreResponse
    @Serializable data class IntResult(val value: Int) : CoreResponse
    @Serializable data class StringResult(val value: String? = null) : CoreResponse
    @Serializable data class StringListResult(val values: List<String> = emptyList()) : CoreResponse
    @Serializable data class BytesResult(val base64: String? = null) : CoreResponse
    @Serializable data class ExtensionBackupImportResponse(
        val result: ExtensionBackupImportResult,
    ) : CoreResponse
    @Serializable data class UnifiedBackupImportResponse(
        val result: UnifiedBackupImportResult,
    ) : CoreResponse
    @Serializable data class UpdatesResult(val updates: Map<String, EchoAvailableUpdate> = emptyMap()) : CoreResponse
    @Serializable data class ResolvedSourceResult(val source: EchoResolvedSource) : CoreResponse
    @Serializable data class AuthResultResponse(val auth: AuthResult) : CoreResponse
    @Serializable data class DeepLinkResult(val resolved: CoreResolvedDeepLinkDto? = null) : CoreResponse
    @Serializable data class CliCommandResultResponse(val result: CliCommandResult) : CoreResponse
    @Serializable data class VideoAttached(val shmName: String, val sizeBytes: Int) : CoreResponse
    @Serializable data class AppSettingsResult(val snapshot: AppSettingsSnapshot) : CoreResponse
    @Serializable data class AudioOutputsResult(
        val outputs: List<CoreAudioOutputDto> = emptyList(),
        val selectedId: String? = null,
    ) : CoreResponse
    @Serializable data class RuntimeStatusResult(
        val pid: Int,
        val traySupported: Boolean,
        val trayActive: Boolean,
        val uiAttached: Boolean,
        val cliClients: Int,
        val playback: CorePlaybackSnapshotDto,
        val extensions: RemoteExtensionsSnapshot,
    ) : CoreResponse
    @Serializable data class AttachedState(
        val playback: CorePlaybackSnapshotDto,
        val extensions: RemoteExtensionsSnapshot,
        val settings: AppSettingsSnapshot,
        val traySupported: Boolean = false,
        val trayActive: Boolean = false,
        val uiState: CoreUiWindowState = CoreUiWindowState(),
        val pendingOpenUrl: String? = null,
        val pendingPlayFiles: List<String> = emptyList(),
    ) : CoreResponse
}

@Serializable
sealed interface CoreEvent {
    @Serializable data class PlaybackSnapshot(val snapshot: CorePlaybackSnapshotDto) : CoreEvent
    @Serializable data class TimelineSample(val sample: CoreTimelineSampleDto) : CoreEvent
    @Serializable data class BeatSample(val level: Float) : CoreEvent
    @Serializable data class ExtensionsSnapshot(val snapshot: RemoteExtensionsSnapshot) : CoreEvent
    @Serializable data class ExtensionEmittedEvent(
        val extensionId: String,
        val event: ExtensionEvent,
    ) : CoreEvent
    @Serializable data class AppSettingsUpdated(val snapshot: AppSettingsSnapshot) : CoreEvent
    @Serializable data class DeepLinkResolved(val resolved: CoreResolvedDeepLinkDto) : CoreEvent
    @Serializable data class WebViewRequested(
        val requestId: Long,
        val extensionId: String,
        val task: WebViewTask,
    ) : CoreEvent
    @Serializable data class SnackbarRequested(
        val messageId: Long,
        val extensionId: String,
        val text: String,
        val actionLabel: String? = null,
    ) : CoreEvent
    @Serializable data class PickFolderRequested(
        val requestId: Long,
        val extensionId: String,
        val title: String? = null,
        val initialPath: String? = null,
    ) : CoreEvent
    @Serializable data class CliSessionOutput(
        val extensionId: String,
        val text: String,
        val isError: Boolean = false,
    ) : CoreEvent
    @Serializable data class CliSessionPrompt(
        val requestId: Long,
        val extensionId: String,
        val label: String,
        val defaultValue: String? = null,
        val secret: Boolean = false,
    ) : CoreEvent
    @Serializable data class CliSessionConfirm(
        val requestId: Long,
        val extensionId: String,
        val message: String,
        val defaultValue: Boolean = false,
    ) : CoreEvent
    @Serializable data class CliSessionChoose(
        val requestId: Long,
        val extensionId: String,
        val title: String,
        val options: List<CliChoiceOption> = emptyList(),
    ) : CoreEvent
    @Serializable data class LoginRequested(val extensionId: String) : CoreEvent
    @Serializable data class ShowWindow(
        val openUrl: String? = null,
        val playFiles: List<String> = emptyList(),
    ) : CoreEvent
    @Serializable data object HideWindow : CoreEvent
    @Serializable data object QuitRequested : CoreEvent
    @Serializable data class DeleteWebViewProfile(val profileId: String) : CoreEvent
    @Serializable data class VideoReattached(val shmName: String, val sizeBytes: Int) : CoreEvent
}

internal fun MediaQuality.toDto(): CoreMediaQualityDto = CoreMediaQualityDto(
    id = id,
    label = label,
    uri = uri,
    mimeType = mimeType,
    bitrate = bitrate,
    sampleRate = sampleRate,
    bitDepth = bitDepth,
    bitrateEstimated = bitrateEstimated,
    headers = headers,
    streamableId = streamableId,
    isResolved = isResolved,
    replayGain = replayGain,
)

internal fun CoreMediaQualityDto.toModel(): MediaQuality {
    val safeUri = if (isResolved && uri.isBlank()) "echo://core/$id" else uri
    return MediaQuality(
        id = id,
        label = label,
        uri = safeUri,
        mimeType = mimeType,
        bitrate = bitrate?.takeIf { it > 0 },
        sampleRate = sampleRate?.takeIf { it > 0 },
        bitDepth = bitDepth?.takeIf { it > 0 },
        bitrateEstimated = bitrateEstimated,
        headers = headers,
        streamableId = streamableId,
        isResolved = isResolved,
        replayGain = replayGain,
    )
}

internal fun PlayableMedia.toDto(): CorePlayableMediaDto = CorePlayableMediaDto(
    id = id,
    uri = uri,
    title = title,
    artist = artist,
    album = album,
    artworkUri = artworkUri,
    durationMs = durationMs,
    kind = kind.name,
    mimeType = mimeType,
    qualities = qualities.map(MediaQuality::toDto),
    headers = headers,
    extensionId = extensionId,
    sourceTrack = sourceTrack,
    isStreamResolved = isStreamResolved,
)

internal fun CorePlayableMediaDto.toModel(): PlayableMedia = PlayableMedia(
    id = id,
    uri = uri,
    title = title,
    artist = artist,
    album = album,
    artworkUri = artworkUri,
    durationMs = durationMs,
    kind = MediaKind.entries.firstOrNull { it.name == kind } ?: MediaKind.Audio,
    mimeType = mimeType,
    qualities = qualities.map(CoreMediaQualityDto::toModel),
    headers = headers,
    extensionId = extensionId,
    sourceTrack = sourceTrack,
    isStreamResolved = isStreamResolved,
)

internal fun QueueSeed.toDto(): CoreQueueSeedDto = CoreQueueSeedDto(
    id = id,
    title = title,
    items = items.map(PlayableMedia::toDto),
    sourceJson = source?.let(::encodeQueueSourceJson),
)

internal fun CoreQueueSeedDto.toModel(): QueueSeed = QueueSeed(
    id = id,
    title = title,
    items = items.map(CorePlayableMediaDto::toModel),
    source = sourceJson?.let(::decodeQueueSourceJson),
)

internal fun PlayerAudioStreamInfo.toDto(): CoreAudioStreamInfoDto = CoreAudioStreamInfoDto(
    bitrateBps = bitrateBps,
    bitrateEstimated = bitrateEstimated,
    sampleRateHz = sampleRateHz,
    bitDepth = bitDepth,
    channelCount = channelCount,
    codec = codec,
    mimeType = mimeType,
)

internal fun CoreAudioStreamInfoDto.toModel(): PlayerAudioStreamInfo = PlayerAudioStreamInfo(
    bitrateBps = bitrateBps,
    bitrateEstimated = bitrateEstimated,
    sampleRateHz = sampleRateHz,
    bitDepth = bitDepth,
    channelCount = channelCount,
    codec = codec,
    mimeType = mimeType,
)

internal fun SleepTimerState.toDto(): CoreSleepTimerDto = when (this) {
    SleepTimerState.Off -> CoreSleepTimerDto(kind = "Off")
    is SleepTimerState.Countdown -> CoreSleepTimerDto(
        kind = "Countdown",
        totalMs = totalMs,
        endEpochMs = endEpochMs,
    )
    is SleepTimerState.EndOfTrack -> CoreSleepTimerDto(
        kind = "EndOfTrack",
        entryId = entryId,
    )
}

internal fun CoreSleepTimerDto.toModel(): SleepTimerState = when (kind) {
    "Countdown" -> SleepTimerState.Countdown(totalMs = totalMs, endEpochMs = endEpochMs)
    "EndOfTrack" -> SleepTimerState.EndOfTrack(entryId = entryId)
    else -> SleepTimerState.Off
}

internal fun RemotePlaybackSnapshot.toDto(): CorePlaybackSnapshotDto = CorePlaybackSnapshotDto(
    queues = queues.map { queue ->
        CorePlayerQueueDto(
            id = queue.id,
            title = queue.title,
            entries = queue.entries.map { entry ->
                CoreQueueEntryDto(
                    id = entry.id,
                    media = entry.media.toDto(),
                    sourceOverrideJson = entry.sourceOverride?.let(::encodeQueueSourceJson),
                )
            },
            sourceJson = queue.source?.let(::encodeQueueSourceJson),
            unshuffledOrder = queue.unshuffledOrder,
            shuffleEnabled = queue.shuffleEnabled,
            repeatMode = queue.repeatMode.name,
            hasMorePages = queue.hasMorePages,
        )
    },
    currentEntryId = currentEntryId,
    selectionReason = selectionReason.name,
    isPlaying = isPlaying,
    isLoading = isLoading,
    hasActivatedPlayback = hasActivatedPlayback,
    radioEnabled = radioEnabled,
    volume = volume,
    lastAudibleVolume = lastAudibleVolume,
    favourites = favourites,
    selectedQualities = selectedQualities,
    manualQualities = manualQualities,
    autoManagedMediaIds = autoManagedMediaIds,
    autoQualityModeEnabled = autoQualityModeEnabled,
    autoQualityStatusLabel = autoQualityStatusLabel,
    sleepTimer = sleepTimer.toDto(),
    sleepTimerRemainingMs = sleepTimerRemainingMs,
    activeAudioInfo = activeAudioInfo?.toDto(),
    positionMs = positionMs,
    bufferedPositionMs = bufferedPositionMs,
    durationMs = durationMs,
    speed = speed,
    backendPlaying = backendPlaying,
    isLive = isLive,
    hasVideoDeck = hasVideoDeck,
    pendingErrors = pendingErrors.map { err ->
        CorePlaybackErrorDto(
            id = err.id,
            title = err.title,
            details = err.details,
            header = err.header,
            subtitle = err.subtitle,
            extensionId = err.extensionId,
            echoError = err.echoError,
            rawMessage = err.rawMessage,
        )
    },
    discontinuityEpoch = discontinuityEpoch,
)

fun CorePlaybackSnapshotDto.toModel(): RemotePlaybackSnapshot = RemotePlaybackSnapshot(
    queues = queues.map { queue ->
        PlayerQueue(
            id = queue.id,
            title = queue.title,
            entries = queue.entries.map { entry ->
                QueueEntry(
                    id = entry.id,
                    media = entry.media.toModel(),
                    sourceOverride = entry.sourceOverrideJson?.let(::decodeQueueSourceJson),
                )
            },
            source = queue.sourceJson?.let(::decodeQueueSourceJson),
            unshuffledOrder = queue.unshuffledOrder,
            shuffleEnabled = queue.shuffleEnabled,
            repeatMode = RepeatMode.entries.firstOrNull { it.name == queue.repeatMode } ?: RepeatMode.Off,
            hasMorePages = queue.hasMorePages,
        )
    },
    currentEntryId = currentEntryId,
    selectionReason = SelectionReason.entries.firstOrNull { it.name == selectionReason } ?: SelectionReason.Manual,
    isPlaying = isPlaying,
    isLoading = isLoading,
    hasActivatedPlayback = hasActivatedPlayback,
    radioEnabled = radioEnabled,
    volume = volume,
    lastAudibleVolume = lastAudibleVolume,
    favourites = favourites,
    selectedQualities = selectedQualities,
    manualQualities = manualQualities,
    autoManagedMediaIds = autoManagedMediaIds,
    autoQualityModeEnabled = autoQualityModeEnabled,
    autoQualityStatusLabel = autoQualityStatusLabel,
    sleepTimer = sleepTimer.toModel(),
    sleepTimerRemainingMs = sleepTimerRemainingMs,
    activeAudioInfo = activeAudioInfo?.toModel(),
    positionMs = positionMs,
    bufferedPositionMs = bufferedPositionMs,
    durationMs = durationMs,
    speed = speed,
    backendPlaying = backendPlaying,
    isLive = isLive,
    hasVideoDeck = hasVideoDeck,
    pendingErrors = pendingErrors.map { err ->
        RemotePlaybackErrorInfo(
            id = err.id,
            title = err.title,
            details = err.details,
            header = err.header,
            subtitle = err.subtitle,
            extensionId = err.extensionId,
            echoError = err.echoError,
            rawMessage = err.rawMessage,
        )
    },
    discontinuityEpoch = discontinuityEpoch,
)

internal fun RemoteTimelineSample.toDto(): CoreTimelineSampleDto = CoreTimelineSampleDto(
    entryId = entryId,
    positionMs = positionMs,
    bufferedPositionMs = bufferedPositionMs,
    durationMs = durationMs,
    speed = speed,
    backendPlaying = backendPlaying,
    isLive = isLive,
    isLoading = isLoading,
    activeAudioInfo = activeAudioInfo?.toDto(),
    discontinuityEpoch = discontinuityEpoch,
    sleepTimerRemainingMs = sleepTimerRemainingMs,
)

fun CoreTimelineSampleDto.toModel(): RemoteTimelineSample = RemoteTimelineSample(
    entryId = entryId,
    positionMs = positionMs,
    bufferedPositionMs = bufferedPositionMs,
    durationMs = durationMs,
    speed = speed,
    backendPlaying = backendPlaying,
    isLive = isLive,
    isLoading = isLoading,
    activeAudioInfo = activeAudioInfo?.toModel(),
    discontinuityEpoch = discontinuityEpoch,
    sleepTimerRemainingMs = sleepTimerRemainingMs,
)

internal fun ExtensionComponent.ResolvedDeepLink.toDto(): CoreResolvedDeepLinkDto = CoreResolvedDeepLinkDto(
    extensionId = extensionId,
    extensionName = extensionName,
    url = url,
    target = target,
    preferDetailPage = preferDetailPage,
)

fun CoreResolvedDeepLinkDto.toModel(): ExtensionComponent.ResolvedDeepLink =
    ExtensionComponent.ResolvedDeepLink(
        extensionId = extensionId,
        extensionName = extensionName,
        url = url,
        target = target,
        preferDetailPage = preferDetailPage,
    )

/**
 * Merges an older undelivered [RemoteExtensionsSnapshot] into a newer [incoming] snapshot during
 * conflation so delta snapshots (`iconsOmitted = true` or `catalogOmitted = true`) never discard
 * icon or catalog payloads that the receiver has not yet observed.
 */
internal fun mergeConflatedExtensionsSnapshot(
    previous: RemoteExtensionsSnapshot,
    incoming: RemoteExtensionsSnapshot,
): RemoteExtensionsSnapshot {
    val preserveIcons = incoming.iconsOmitted && !previous.iconsOmitted
    val preserveCatalog = incoming.catalogOmitted && !previous.catalogOmitted
    if (!preserveIcons && !preserveCatalog) return incoming

    val mergedExtensions = if (preserveIcons) {
        val previousIconsById = previous.extensions.associate { it.id to it.iconBase64 }
        incoming.extensions.map { ext ->
            ext.copy(iconBase64 = previousIconsById[ext.id])
        }
    } else {
        incoming.extensions
    }
    return incoming.copy(
        extensions = mergedExtensions,
        savedStores = if (preserveCatalog) previous.savedStores else incoming.savedStores,
        availableExtensions = if (preserveCatalog) previous.availableExtensions else incoming.availableExtensions,
        iconsOmitted = previous.iconsOmitted && incoming.iconsOmitted,
        catalogOmitted = previous.catalogOmitted && incoming.catalogOmitted,
    )
}

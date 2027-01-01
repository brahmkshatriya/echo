package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.dispatchExtensionWireRequest
import dev.brahmkshatriya.echo.app.extensions.playDesktopLocalAudioFiles
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.RemoteTimelineSample
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.storage.decodeQueueSourceJson
import dev.brahmkshatriya.echo.host.EchoResolvedExtensionCandidate
import dev.brahmkshatriya.echo.host.EchoResolvedSource
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val STAGED_PACKAGE_TTL = 15.minutes
private const val MAX_STAGED_PACKAGES = 32

/**
 * Short-lived server-side disk staging for resolved `.ewasm` package bytes so `echo-core`
 * never transmits multi-MB extension archives over JSON IPC during source resolution/install.
 */
internal class CorePackageStagingStore {
    private data class StagedEntry(
        val id: String,
        val path: String,
        val createdMark: TimeMark,
    )

    private val lock = Mutex()
    private val entries = linkedMapOf<String, StagedEntry>()

    suspend fun stageSource(source: EchoResolvedSource): EchoResolvedSource = when (source) {
        is EchoResolvedSource.Packages -> EchoResolvedSource.Packages(
            candidates = source.candidates.map { stageCandidate(it) },
        )
        is EchoResolvedSource.Store -> EchoResolvedSource.Store(
            store = source.store.copy(
                entries = source.store.entries.map { stageCandidate(it) },
            ),
        )
    }

    private suspend fun stageCandidate(
        candidate: EchoResolvedExtensionCandidate,
    ): EchoResolvedExtensionCandidate {
        val bytes = candidate.localBytes ?: return candidate
        val id = coreGenerateTokenHex(12)
        val path = "${coreCacheDir().trimEnd('/', '\\')}/staged-packages/$id.bin"
        val wrote = withContext(Dispatchers.IO) {
            coreWriteBytesFileAtomic(path, bytes, privateOwnerOnly = true)
        }
        check(wrote) { "Failed to stage extension package '${candidate.fileName}'" }
        val toDelete = lock.withLock {
            val evicted = pruneLocked()
            entries[id] = StagedEntry(id = id, path = path, createdMark = TimeSource.Monotonic.markNow())
            evicted + trimOverflowLocked()
        }
        deleteFilesQuietly(toDelete)
        return candidate.copy(localBytes = null, stagedPackageId = id)
    }

    suspend fun hydrateCandidates(
        candidates: List<EchoResolvedExtensionCandidate>,
    ): Pair<List<EchoResolvedExtensionCandidate>, List<String>> {
        val usedIds = mutableListOf<String>()
        val hydrated = ArrayList<EchoResolvedExtensionCandidate>(candidates.size)
        for (candidate in candidates) {
            val stagedId = candidate.stagedPackageId
            if (candidate.localBytes != null || stagedId.isNullOrBlank()) {
                hydrated += candidate
                continue
            }
            val path = lock.withLock {
                val evicted = pruneLocked()
                if (evicted.isNotEmpty()) deleteFilesQuietly(evicted)
                entries[stagedId]?.path
            } ?: error(
                "Staged extension package '${candidate.fileName}' expired; please re-select or re-resolve it",
            )
            val bytes = withContext(Dispatchers.IO) { coreReadBytesFile(path) }
                ?: error("Staged extension package '${candidate.fileName}' is no longer available")
            usedIds += stagedId
            hydrated += candidate.copy(localBytes = bytes)
        }
        return hydrated to usedIds
    }

    suspend fun deleteStagedIds(ids: List<String>) {
        if (ids.isEmpty()) return
        val paths = lock.withLock {
            ids.mapNotNull { entries.remove(it)?.path }
        }
        deleteFilesQuietly(paths)
    }

    suspend fun close() {
        val paths = lock.withLock {
            entries.values.map { it.path }.also { entries.clear() }
        }
        deleteFilesQuietly(paths)
    }

    private fun pruneLocked(): List<String> {
        val expired = mutableListOf<String>()
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next().value
            if (entry.createdMark.elapsedNow() > STAGED_PACKAGE_TTL) {
                expired += entry.path
                iter.remove()
            }
        }
        return expired
    }

    private fun trimOverflowLocked(): List<String> {
        val evicted = mutableListOf<String>()
        val iter = entries.entries.iterator()
        while (entries.size > MAX_STAGED_PACKAGES && iter.hasNext()) {
            evicted += iter.next().value.path
            iter.remove()
        }
        return evicted
    }

    private fun deleteFilesQuietly(paths: List<String>) {
        for (path in paths) {
            closeQuietly { coreDeleteFile(path) }
        }
    }
}

/**
 * Fast per-client state mutations and lifecycle operations that must execute in strict FIFO
 * arrival order. Slow RPCs (Wasm wire calls, network installs, WebView/CLI replies) return `false`
 * so they execute concurrently without stalling interactive controls or deadlocking relays.
 */
internal fun isOrderedCoreRequest(req: CoreRequest): Boolean = when (req) {
    CoreRequest.Play,
    CoreRequest.Pause,
    CoreRequest.TogglePlayPause,
    CoreRequest.Next,
    CoreRequest.Previous,
    is CoreRequest.SelectEntry,
    is CoreRequest.SeekTo,
    is CoreRequest.SetVolume,
    is CoreRequest.SetShuffle,
    is CoreRequest.SetRepeatMode,
    is CoreRequest.SetFavourite,
    is CoreRequest.EnqueueNext,
    is CoreRequest.AddToQueue,
    is CoreRequest.ReplaceQueue,
    CoreRequest.ClearQueue,
    is CoreRequest.RemoveQueueGroup,
    is CoreRequest.MoveQueueEntry,
    is CoreRequest.SelectQuality,
    is CoreRequest.SelectAutoQuality,
    is CoreRequest.SelectAudioOutput,
    is CoreRequest.SetSleepTimerDuration,
    CoreRequest.SetSleepTimerEndOfTrack,
    CoreRequest.CancelSleepTimer,
    is CoreRequest.DismissError,
    is CoreRequest.RequestQueueLoadMore,
    is CoreRequest.SetAnalyzerActive,
    is CoreRequest.AttachVideo,
    CoreRequest.DetachVideo,
    is CoreRequest.AttachBackgroundVideo,
    is CoreRequest.SetBackgroundVideoPlaying,
    CoreRequest.DetachBackgroundVideo,
    is CoreRequest.AttachUi,
    is CoreRequest.AttachCli,
    is CoreRequest.DetachUi,
    CoreRequest.Shutdown,
    is CoreRequest.SetTrayEnabled,
    is CoreRequest.UpdateTrayIcon,
    is CoreRequest.UpdateAppSettings,
    is CoreRequest.BridgePlayTracks,
    is CoreRequest.BridgePlayTrack,
    is CoreRequest.BridgePlayNext,
    is CoreRequest.BridgeAddToQueue,
    is CoreRequest.BridgeSetKeepPlayerQueue,
    is CoreRequest.BridgeSetPreferredStreamQuality,
    is CoreRequest.BridgeSetPreferredPlayerExtensionId,
    is CoreRequest.BridgeSetAutoStartRadio,
    is CoreRequest.ExtReorder,
    is CoreRequest.ExtSearchHistoryAdd,
    is CoreRequest.ExtSearchHistoryRemove,
    CoreRequest.ExtSearchHistoryClear,
    is CoreRequest.ExtSetAppInForeground,
    is CoreRequest.ExtUpdateShowAdultExtensions,
    CoreRequest.ExtAcknowledgeWasmCompileCompleted -> true
    else -> false
}

internal suspend fun dispatchCorePlaybackRequest(
    session: PlayerSession,
    extensions: ExtensionComponent,
    coreMain: CoroutineDispatcher,
    onAnalyzerActiveChanged: (Boolean) -> Unit,
    onTimelineSampleRequested: (RemoteTimelineSample) -> Unit,
    req: CoreRequest,
): CoreResponse? = when (req) {
    CoreRequest.Play -> {
        withContext(coreMain) { session.play() }
        CoreResponse.UnitOk
    }
    CoreRequest.Pause -> {
        withContext(coreMain) { session.pause() }
        CoreResponse.UnitOk
    }
    CoreRequest.TogglePlayPause -> {
        withContext(coreMain) { session.togglePlayPause() }
        CoreResponse.UnitOk
    }
    CoreRequest.Next -> {
        withContext(coreMain) { session.next() }
        CoreResponse.UnitOk
    }
    CoreRequest.Previous -> {
        val sample = withContext(coreMain) {
            session.previous()
            session.exportTimelineSample()
        }
        if (sample != null) onTimelineSampleRequested(sample)
        CoreResponse.UnitOk
    }
    is CoreRequest.SelectEntry -> {
        withContext(coreMain) { session.selectEntry(req.entryId) }
        CoreResponse.UnitOk
    }
    is CoreRequest.SeekTo -> {
        val sample = withContext(coreMain) {
            session.seekTo(positionMs = req.positionMs, entryId = req.entryId)
            session.exportTimelineSample()
        }
        if (sample != null) onTimelineSampleRequested(sample)
        CoreResponse.UnitOk
    }
    is CoreRequest.SetVolume -> {
        withContext(coreMain) { session.setVolume(req.volume) }
        CoreResponse.UnitOk
    }
    is CoreRequest.SetShuffle -> {
        withContext(coreMain) { session.setShuffle(req.enabled, req.currentEntryId) }
        CoreResponse.UnitOk
    }
    is CoreRequest.SetRepeatMode -> {
        val mode = RepeatMode.entries.firstOrNull { it.name == req.mode } ?: RepeatMode.Off
        withContext(coreMain) { session.repeatMode = mode }
        CoreResponse.UnitOk
    }
    is CoreRequest.SetFavourite -> {
        withContext(coreMain) { session.setFavourite(req.entryId, req.favourite) }
        CoreResponse.UnitOk
    }
    is CoreRequest.EnqueueNext -> {
        val items = req.items.map(CorePlayableMediaDto::toModel)
        val source = decodeQueueSourceJson(req.sourceJson)
        if (source != null) {
            withContext(coreMain) { session.enqueueNext(items, source) }
        }
        CoreResponse.UnitOk
    }
    is CoreRequest.AddToQueue -> {
        val items = req.items.map(CorePlayableMediaDto::toModel)
        val source = decodeQueueSourceJson(req.sourceJson)
        if (source != null) {
            withContext(coreMain) { session.addToQueue(items, source) }
        }
        CoreResponse.UnitOk
    }
    is CoreRequest.ReplaceQueue -> {
        val seeds = req.seeds.map(CoreQueueSeedDto::toModel)
        withContext(coreMain) {
            session.replaceQueue(
                seeds = seeds,
                startPlaying = req.startPlaying,
                startIndex = req.startIndex,
                shuffle = req.shuffle,
                keepStartIndexOnShuffle = req.keepStartIndexOnShuffle,
            )
        }
        CoreResponse.UnitOk
    }
    CoreRequest.ClearQueue -> {
        withContext(coreMain) { session.clearQueue() }
        CoreResponse.UnitOk
    }
    is CoreRequest.RemoveQueueGroup -> {
        withContext(coreMain) { session.removeQueueGroup(req.queueId) }
        CoreResponse.UnitOk
    }
    is CoreRequest.MoveQueueEntry -> {
        withContext(coreMain) { session.moveQueueEntry(req.fromEntryId, req.toIndex) }
        CoreResponse.UnitOk
    }
    is CoreRequest.SelectQuality -> {
        withContext(coreMain) { session.selectQuality(req.entryId, req.qualityId) }
        CoreResponse.UnitOk
    }
    is CoreRequest.SelectAutoQuality -> {
        withContext(coreMain) { session.selectAutoQuality(req.entryId) }
        CoreResponse.UnitOk
    }
    is CoreRequest.SelectAudioOutput -> {
        withContext(coreMain) { session.selectAudioOutput(req.id) }
        CoreResponse.UnitOk
    }
    is CoreRequest.SetSleepTimerDuration -> {
        withContext(coreMain) { session.setSleepTimerDuration(req.durationMs) }
        CoreResponse.UnitOk
    }
    CoreRequest.SetSleepTimerEndOfTrack -> {
        withContext(coreMain) { session.setSleepTimerEndOfTrack() }
        CoreResponse.UnitOk
    }
    CoreRequest.CancelSleepTimer -> {
        withContext(coreMain) { session.cancelSleepTimer() }
        CoreResponse.UnitOk
    }
    is CoreRequest.DismissError -> {
        withContext(coreMain) { session.dismissError(req.id) }
        CoreResponse.UnitOk
    }
    is CoreRequest.RequestQueueLoadMore -> {
        withContext(coreMain) { session.requestQueueLoadMore(req.queueId) }
        CoreResponse.UnitOk
    }
    is CoreRequest.SetAnalyzerActive -> {
        withContext(coreMain) {
            onAnalyzerActiveChanged(req.active)
        }
        CoreResponse.UnitOk
    }
    is CoreRequest.PlayLocalFiles -> {
        val played = playDesktopLocalAudioFiles(session, extensions, req.paths)
        CoreResponse.BoolResult(played)
    }
    CoreRequest.ListAudioOutputs -> {
        val result = withContext(coreMain) {
            val outputState = session.audioOutputs.state.value
            val defaultId = outputState.defaultDeviceId
            CoreResponse.AudioOutputsResult(
                outputs = outputState.devices.map { dev ->
                    CoreAudioOutputDto(
                        id = dev.id,
                        name = dev.name,
                        isDefault = dev.id == defaultId,
                    )
                },
                selectedId = outputState.selectedDeviceId,
            )
        }
        result
    }
    else -> null
}

internal suspend fun dispatchCoreBridgeRequest(
    bridge: ExtensionPlaybackBridge,
    coreMain: CoroutineDispatcher,
    req: CoreRequest,
): CoreResponse? = when (req) {
    is CoreRequest.BridgePlayTracks -> {
        val source = req.sourceJson?.let(::decodeQueueSourceJson)
        val queueId = withContext(coreMain) {
            bridge.playTracks(
                extensionId = req.extensionId,
                tracks = req.tracks,
                startIndex = req.startIndex,
                queueTitle = req.queueTitle,
                shuffle = req.shuffle,
                source = source,
                hasMorePages = !req.nextCursor.isNullOrBlank(),
            )?.also { id ->
                bridge.registerCoreQueuePagerIfSupported(
                    queueId = id,
                    extensionId = req.extensionId,
                    source = source,
                    nextCursor = req.nextCursor,
                )
            }
        }
        CoreResponse.StringResult(queueId)
    }
    is CoreRequest.BridgePlayTrack -> {
        val source = req.sourceJson?.let(::decodeQueueSourceJson)
        withContext(coreMain) {
            bridge.playTrack(req.extensionId, req.track, req.queueTitle, source)
        }
        CoreResponse.UnitOk
    }
    is CoreRequest.BridgePlayNext -> {
        withContext(coreMain) { bridge.playNext(req.extensionId, req.track) }
        CoreResponse.UnitOk
    }
    is CoreRequest.BridgeAddToQueue -> {
        withContext(coreMain) { bridge.addToQueue(req.extensionId, req.track) }
        CoreResponse.UnitOk
    }
    is CoreRequest.BridgePlayMediaItem -> {
        bridge.playMediaItem(req.extensionId, req.item, req.shuffle).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.BridgePlayFeedTracks -> {
        val source = req.sourceJson?.let(::decodeQueueSourceJson)
        bridge.playFeedTracks(
            extensionId = req.extensionId,
            feed = req.feed,
            queueTitle = req.queueTitle,
            shuffle = req.shuffle,
            activeQuery = req.activeQuery,
            source = source,
        ).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.BridgeEnqueueMediaItem -> {
        val count = bridge.enqueueMediaItem(req.extensionId, req.item, req.next).getOrThrow()
        CoreResponse.IntResult(count)
    }
    is CoreRequest.BridgeEnqueueFeedTracks -> {
        val source = req.sourceJson?.let(::decodeQueueSourceJson)
        val count = bridge.enqueueFeedTracks(
            extensionId = req.extensionId,
            feed = req.feed,
            queueTitle = req.queueTitle,
            next = req.next,
            activeQuery = req.activeQuery,
            source = source,
        ).getOrThrow()
        CoreResponse.IntResult(count)
    }
    is CoreRequest.BridgeStartRadio -> {
        bridge.startRadio(req.extensionId, req.item, req.context, req.shuffle).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.BridgeSetKeepPlayerQueue -> {
        withContext(coreMain) { bridge.setKeepPlayerQueue(req.enabled) }
        CoreResponse.UnitOk
    }
    is CoreRequest.BridgeSetPreferredStreamQuality -> {
        withContext(coreMain) { bridge.preferredStreamQuality = req.quality }
        CoreResponse.UnitOk
    }
    is CoreRequest.BridgeSetPreferredPlayerExtensionId -> {
        withContext(coreMain) { bridge.preferredPlayerExtensionId = req.extensionId }
        CoreResponse.UnitOk
    }
    is CoreRequest.BridgeSetAutoStartRadio -> {
        withContext(coreMain) { bridge.autoStartRadio = req.enabled }
        CoreResponse.UnitOk
    }
    else -> null
}

internal suspend fun dispatchCoreExtensionRequest(
    extensions: ExtensionComponent,
    packageStaging: CorePackageStagingStore,
    coreMain: CoroutineDispatcher,
    onUiForegroundChanged: (Boolean) -> Unit,
    req: CoreRequest,
): CoreResponse? = when (req) {
    is CoreRequest.ExtWireCall -> {
        val handle = (extensions.getExtensionSnapshot(req.extensionId) ?: extensions.get(req.extensionId))?.handle
            ?: error("Extension '${req.extensionId}' is not loaded")
        val replyBytes = dispatchExtensionWireRequest(handle, Base64.decode(req.requestBase64))
        CoreResponse.BytesResult(Base64.encode(replyBytes))
    }
    CoreRequest.ExtInitialize -> {
        extensions.initialize()
        CoreResponse.UnitOk
    }
    CoreRequest.ExtRescanSystem -> {
        extensions.rescanSystemExtensions().getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtCheckForUpdates -> {
        val updates = extensions.checkForUpdates(req.force).getOrThrow()
        CoreResponse.UpdatesResult(updates)
    }
    CoreRequest.ExtRefreshExtensionsAndUpdates -> {
        extensions.refreshExtensionsAndUpdates().getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtUpdatePackage -> {
        val updated = extensions.updateExtensionPackage(req.packageId).getOrThrow()
        CoreResponse.StringListResult(updated.map { it.id })
    }
    CoreRequest.ExtUpdateAll -> {
        extensions.updateAllExtensions().getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtReorder -> {
        withContext(coreMain) { extensions.reorderExtensions(req.orderedIds) }
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtSearchHistoryAdd -> {
        withContext(coreMain) { extensions.addExtensionSearchHistory(req.query) }
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtSearchHistoryRemove -> {
        withContext(coreMain) { extensions.removeExtensionSearchHistory(req.query) }
        CoreResponse.UnitOk
    }
    CoreRequest.ExtSearchHistoryClear -> {
        withContext(coreMain) { extensions.clearExtensionSearchHistory() }
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtInstallFromBytes -> {
        val bytes = Base64.decode(req.bytesBase64)
        val installed = extensions.installFromBytes(req.fileName, bytes, req.storeUrl, req.storeName).getOrThrow()
        CoreResponse.StringListResult(installed.map { it.id })
    }
    is CoreRequest.ExtInstallFromPath -> {
        val installed = extensions.installFromPath(req.path).getOrThrow()
        CoreResponse.StringListResult(installed.map { it.id })
    }
    is CoreRequest.ExtInstallLocalFilePath -> {
        val installed = extensions.installLocalFilePath(req.path).getOrThrow()
        CoreResponse.StringListResult(installed.map { it.id })
    }
    is CoreRequest.ExtInstallFromUrl -> {
        val installed = extensions.installFromUrl(req.url).getOrThrow()
        CoreResponse.StringListResult(installed.map { it.id })
    }
    is CoreRequest.ExtResolveInstallSource -> {
        val resolved = extensions.resolveInstallSource(req.input).getOrThrow()
        CoreResponse.ResolvedSourceResult(packageStaging.stageSource(resolved))
    }
    is CoreRequest.ExtResolveLocalFilePaths -> {
        val resolved = extensions.resolveLocalFilePaths(req.paths).getOrThrow()
        CoreResponse.ResolvedSourceResult(packageStaging.stageSource(resolved))
    }
    is CoreRequest.ExtSaveStore -> {
        extensions.saveExtensionStore(req.store)
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtRemoveStore -> {
        extensions.removeExtensionStore(req.storeUrl)
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtInstallResolvedCandidates -> {
        val [hydrated, stagedIds] = packageStaging.hydrateCandidates(req.candidates)
        val installed = extensions.installResolvedCandidates(hydrated, req.saveStore).getOrThrow()
        packageStaging.deleteStagedIds(stagedIds)
        CoreResponse.StringListResult(installed.map { it.id })
    }
    is CoreRequest.ExtInstallFromSource -> {
        val installed = extensions.installFromSource(req.input).getOrThrow()
        CoreResponse.StringListResult(installed.map { it.id })
    }
    is CoreRequest.ExtInstallAvailable -> {
        val installed = extensions.installAvailableExtension(req.extension).getOrThrow()
        CoreResponse.StringListResult(installed.map { it.id })
    }
    is CoreRequest.ExtSetAppInForeground -> {
        onUiForegroundChanged(req.inForeground)
        extensions.setAppInForeground(req.inForeground)
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtSelectContent -> {
        extensions.selectContentExtension(req.extensionId).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtSetEnabled -> {
        extensions.setExtensionEnabled(req.extensionId, req.enabled).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtReload -> {
        extensions.reloadExtension(req.extensionId).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtUninstallByIdOrPackage -> {
        val removedPkg = extensions.uninstallByIdOrPackage(req.idOrPackageId).getOrThrow()
        CoreResponse.StringResult(removedPkg)
    }
    is CoreRequest.ExtUninstallFilePackage -> {
        extensions.uninstallFilePackage(req.packageId).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtUpdatePermissionPolicy -> {
        val changed = extensions.updatePermissionPolicy(req.extensionId, req.policy).getOrThrow()
        CoreResponse.BoolResult(changed)
    }
    is CoreRequest.ExtUpdateLinkPolicy -> {
        extensions.updateLinkPolicy(req.extensionId, req.policy).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtExportSettingsJson -> {
        val exported = extensions.exportSettingsJson(req.extensionId)
        CoreResponse.StringResult(exported)
    }
    is CoreRequest.ExtImportSettingsJson -> {
        val imported = extensions.importSettingsJson(req.extensionId, req.rawJson).getOrThrow()
        CoreResponse.IntResult(imported)
    }
    is CoreRequest.ExtExportBackup -> {
        val zipBytes = extensions.exportExtensionBackup(req.extensionId)
        CoreResponse.BytesResult(Base64.encode(zipBytes))
    }
    is CoreRequest.ExtImportBackup -> {
        val imported = extensions.importExtensionBackup(req.extensionId, Base64.decode(req.zipBase64)).getOrThrow()
        CoreResponse.ExtensionBackupImportResponse(imported)
    }
    is CoreRequest.ExtResetData -> {
        extensions.resetExtensionData(req.extensionId).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExportUnifiedBackup -> {
        val seedBytes = req.themeSeedImageBase64?.let { Base64.decode(it) }
        val zipBytes = extensions.exportUnifiedBackup(
            appSettingsJson = req.appSettingsJson,
            themeSeedImageBytes = seedBytes,
        )
        CoreResponse.BytesResult(Base64.encode(zipBytes))
    }
    is CoreRequest.ImportUnifiedBackup -> {
        val imported = extensions.importUnifiedBackup(Base64.decode(req.zipBase64)).getOrThrow()
        CoreResponse.UnifiedBackupImportResponse(imported)
    }
    is CoreRequest.ExtUpdateSetting -> {
        extensions.updateSetting(req.extensionId, req.key, req.encodedValue).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtInvokeSettingAction -> {
        val invoked = extensions.invokeSettingAction(req.extensionId, req.key).getOrThrow()
        CoreResponse.BoolResult(invoked)
    }
    is CoreRequest.ExtSubmitFormLogin -> {
        val auth = extensions.submitFormLogin(req.extensionId, req.methodId, req.values).getOrThrow()
        CoreResponse.AuthResultResponse(auth)
    }
    is CoreRequest.ExtCompleteWebLogin -> {
        val auth = extensions.completeWebLogin(req.extensionId, req.method).getOrThrow()
        CoreResponse.AuthResultResponse(auth)
    }
    is CoreRequest.ExtSelectAccount -> {
        extensions.selectAccount(req.extensionId, req.accountId).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtSignOutAccount -> {
        extensions.signOutAccount(req.extensionId, req.accountId).getOrThrow()
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtSetPreferredWebViewBackend -> {
        extensions.setPreferredWebViewBackend(req.backendId)
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtHandleIncomingUrl -> {
        val resolved = extensions.handleIncomingUrl(req.rawUrl, req.allowFallbackAll).getOrThrow()
        CoreResponse.DeepLinkResult(resolved?.toDto())
    }
    is CoreRequest.ExtUpdateShowAdultExtensions -> {
        withContext(coreMain) { extensions.updateShowAdultExtensions(req.enabled) }
        CoreResponse.UnitOk
    }
    CoreRequest.ExtAcknowledgeWasmCompileCompleted -> {
        withContext(coreMain) { extensions.acknowledgeWasmRuntimeCompileCompleted() }
        CoreResponse.UnitOk
    }
    is CoreRequest.ExtReadCachedAsset -> {
        val bytes = extensions.readCachedAsset(req.packageId, req.path)
        CoreResponse.BytesResult(bytes?.let(Base64::encode))
    }
    else -> null
}

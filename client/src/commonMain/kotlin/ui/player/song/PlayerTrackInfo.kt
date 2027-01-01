package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.errors.recordReportedError
import dev.brahmkshatriya.echo.app.extensions.EchoExtensionHandle
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.storage.CrashLogKind
import dev.brahmkshatriya.echo.app.storage.FeedCacheKey
import dev.brahmkshatriya.echo.app.storage.FeedCacheScope
import dev.brahmkshatriya.echo.app.storage.storageKind
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.platform.rememberLinkSharer
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.PlayerTimelineState
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.errors.LocalAppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.report
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.rememberCompactListHeaders
import dev.brahmkshatriya.echo.app.ui.components.rememberInAppLinkOpener
import dev.brahmkshatriya.echo.app.ui.feed.FeedActions
import dev.brahmkshatriya.echo.app.ui.feed.FeedAutoLoadMoreEffect
import dev.brahmkshatriya.echo.app.ui.feed.FeedCacheBinding
import dev.brahmkshatriya.echo.app.ui.feed.FeedCardCornerRadius
import dev.brahmkshatriya.echo.app.ui.feed.FeedCardHorizontalPadding
import dev.brahmkshatriya.echo.app.ui.feed.FeedController
import dev.brahmkshatriya.echo.app.ui.feed.FeedErrorCard
import dev.brahmkshatriya.echo.app.ui.feed.FeedErrorState
import dev.brahmkshatriya.echo.app.ui.feed.FeedFilterSortSheet
import dev.brahmkshatriya.echo.app.ui.feed.FeedListLayoutContext
import dev.brahmkshatriya.echo.app.ui.feed.ItemMoreBottomSheet
import dev.brahmkshatriya.echo.app.ui.feed.MoreSheetTarget
import dev.brahmkshatriya.echo.app.ui.feed.classifyFeedError
import dev.brahmkshatriya.echo.app.ui.feed.feedSectionItems
import dev.brahmkshatriya.echo.app.ui.feed.formatDurationMs
import dev.brahmkshatriya.echo.app.ui.feed.isItemCurrentlyPlaying
import dev.brahmkshatriya.echo.app.ui.feed.playFeedSectionTracks
import dev.brahmkshatriya.echo.app.ui.feed.rememberFeedActions
import dev.brahmkshatriya.echo.app.ui.feed.rememberFeedListLayoutContext
import dev.brahmkshatriya.echo.app.ui.feed.viewportFillerCard
import dev.brahmkshatriya.echo.app.ui.media.MediaInfoSection
import dev.brahmkshatriya.echo.app.ui.media.MediaRelatedDefaultButtons
import dev.brahmkshatriya.echo.app.ui.media.MediaUiState
import dev.brahmkshatriya.echo.app.ui.media.TrackContextStaticButtons
import dev.brahmkshatriya.echo.app.ui.media.TrackFeedDataSource
import dev.brahmkshatriya.echo.app.ui.media.applyCapabilityFlags
import dev.brahmkshatriya.echo.app.ui.media.buildTrackContextFeedItems
import dev.brahmkshatriya.echo.app.ui.media.hasMediaInfoContent
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarControlSize
import dev.brahmkshatriya.echo.app.ui.player.playerBottomBarHeight
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsSelectionItem
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LyricsTicker
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.NoLyricsTicker
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal class PlayerTrackInfoController(
    private val extensionComponent: ExtensionComponent,
    private val scope: CoroutineScope,
    val extensionId: String,
    initialTrack: Track,
) {
    private val recordTrackInfoError: (Throwable, FeedErrorState) -> Unit = { err, classified ->
        extensionComponent.recordReportedError(
            error = err,
            fallbackTitle = classified.title,
            header = "Track Info Error",
            kind = CrashLogKind.FeedError,
            extensionId = extensionId,
            details = classified.details,
            skipPassiveNetworkAndAuth = true,
        )
    }

    val infoFeedController = FeedController(
        scope = scope,
        initialButtons = TrackContextStaticButtons,
        onLoadError = recordTrackInfoError,
    )
    val trackFeedController = FeedController(
        scope = scope,
        initialButtons = MediaRelatedDefaultButtons,
        onLoadError = recordTrackInfoError,
    )

    var uiState by mutableStateOf(
        applyCapabilityFlags(
            state = MediaUiState(item = initialTrack),
            item = initialTrack,
            caps = extensionComponent.get(extensionId)?.handle?.capabilities.orEmpty(),
        ),
    )
        private set

    private var hasActivated = false
    private var loadJob: Job? = null
    private var signalJob: Job? = null
    private var generation = 0L

    init {
        val initialContext = buildTrackContextFeedItems(initialTrack)
        if (initialContext.isNotEmpty()) {
            infoFeedController.setStaticItems(initialContext, TrackContextStaticButtons)
        }
        observeAccountInvalidations()
    }

    private fun observeAccountInvalidations() {
        signalJob = scope.launch {
            extensionComponent.feedSignals.collect(::handleFeedSignal)
        }
    }

    private fun handleFeedSignal(signal: ExtensionComponent.AccountFeedSignal) {
        if (signal.extensionId != extensionId) return
        when (signal) {
            is ExtensionComponent.AccountFeedSignal.Switching -> {
                loadJob?.cancel()
                generation++
                if (!hasActivated) return
                uiState = uiState.copy(
                    isSaved = null,
                    isHidden = null,
                    detailsError = null,
                )
            }
            is ExtensionComponent.AccountFeedSignal.Invalidated -> {
                if (!hasActivated) return
                val isFullInvalidation = signal.scope == ExtensionEvent.FeedInvalidated.Scope.All
                val matchesTrack = signal.scope == ExtensionEvent.FeedInvalidated.Scope.MediaItem &&
                    (signal.feedId == null || signal.feedId == (uiState.item as? Track)?.id)
                if (isFullInvalidation || matchesTrack) {
                    load(resetActionStates = isFullInvalidation, forceRefresh = true)
                }
            }
        }
    }

    fun syncTrackMetadata(track: Track) {
        if (hasActivated) return
        val current = uiState.item as? Track
        if (current == track) return
        val caps = extensionComponent.get(extensionId)?.handle?.capabilities.orEmpty()
        uiState = applyCapabilityFlags(uiState, track, caps).copy(item = track)
        bindInfoFeed(track)
    }

    fun activateIfNeeded() {
        if (hasActivated) return
        hasActivated = true
        load(resetActionStates = false, forceRefresh = false)
    }

    fun refresh() {
        hasActivated = true
        load(resetActionStates = false, forceRefresh = true)
    }

    fun clear() {
        signalJob?.cancel()
        signalJob = null
        loadJob?.cancel()
        infoFeedController.clear()
        trackFeedController.clear()
    }

    private fun trackRelatedCacheBinding(accountId: String?, track: Track): FeedCacheBinding = FeedCacheBinding(
        repository = extensionComponent.database.feedCache,
        preferences = extensionComponent.database.feedPreferences,
        key = FeedCacheKey.of(
            extensionId = extensionId,
            accountId = accountId,
            scope = FeedCacheScope.MediaRelated,
            feedId = "${track.storageKind()}:${track.id}",
        ),
    )

    private fun load(resetActionStates: Boolean = false, forceRefresh: Boolean = false) {
        loadJob?.cancel()
        val gen = ++generation
        val handle = extensionComponent.get(extensionId)?.handle ?: return
        val currentTrack = uiState.item as? Track ?: return
        val accountId = extensionComponent.get(extensionId)?.activeAccountId
        val cacheRepo = extensionComponent.database.feedCache
        val initialFeedCache = trackRelatedCacheBinding(accountId, currentTrack)

        uiState = applyCapabilityFlags(uiState, currentTrack, handle.capabilities).copy(
            isLoadingDetails = forceRefresh && Capability.TrackLoad in handle.capabilities,
            detailsError = null,
            isSaved = if (resetActionStates) null else uiState.isSaved,
            isHidden = if (resetActionStates) null else uiState.isHidden,
        )
        if (!forceRefresh && Capability.TrackFeed in handle.capabilities) {
            trackFeedController.preloadFromCache(MediaRelatedDefaultButtons, initialFeedCache)
        }

        loadJob = scope.launch {
            val cached = if (!forceRefresh) {
                runCatchingNonCancellation {
                    cacheRepo.readMediaDetails(extensionId, accountId, currentTrack.storageKind(), currentTrack.id)
                }.getOrNull()
            } else {
                null
            }
            if (gen != generation) return@launch

            val cachedTrack = cached?.item as? Track
            val resolvedTrack = if (cachedTrack != null) {
                uiState = applyCapabilityFlags(uiState, cachedTrack, handle.capabilities).copy(
                    item = cachedTrack,
                    isLoadingDetails = false,
                )
                bindInfoFeed(cachedTrack)
                if (cached.isFresh()) {
                    cachedTrack
                } else {
                    hydrateTrack(handle, cachedTrack, gen, accountId, hadCached = true)
                }
            } else {
                if (Capability.TrackLoad in handle.capabilities) {
                    uiState = uiState.copy(isLoadingDetails = true)
                }
                hydrateTrack(handle, currentTrack, gen, accountId, hadCached = false)
            }
            if (gen != generation) return@launch
            uiState = applyCapabilityFlags(uiState, resolvedTrack, handle.capabilities).copy(
                item = resolvedTrack,
                isLoadingDetails = false,
            )
            bindInfoFeed(resolvedTrack)
            if (Capability.TrackFeed in handle.capabilities) {
                val feedCache = trackRelatedCacheBinding(accountId, resolvedTrack)
                if (forceRefresh) {
                    trackFeedController.refreshWithSource(TrackFeedDataSource(handle, resolvedTrack), feedCache)
                } else {
                    trackFeedController.bind(TrackFeedDataSource(handle, resolvedTrack), cache = feedCache)
                }
            } else {
                trackFeedController.clear()
            }
            launch { hydrateInfoFeedItems(handle, resolvedTrack, gen, accountId, forceRefresh) }
            launch { loadActionStates(handle, resolvedTrack, gen, resetActionStates) }
        }
    }

    private suspend fun hydrateTrack(
        handle: EchoExtensionHandle,
        track: Track,
        gen: Long,
        accountId: String?,
        hadCached: Boolean,
    ): Track {
        if (Capability.TrackLoad !in handle.capabilities) return track
        return try {
            val fresh = handle.loadTrack(track)
            scope.launch {
                runCatchingNonCancellation {
                    extensionComponent.database.feedCache.saveMediaDetails(extensionId, accountId, fresh)
                }
            }
            if (fresh.playedDurationMs == null && track.playedDurationMs != null) {
                fresh.copy(playedDurationMs = track.playedDurationMs)
            } else {
                fresh
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val classified = classifyFeedError(t)
            recordTrackInfoError(t, classified)
            if (gen == generation && !hadCached) {
                uiState = uiState.copy(detailsError = classified)
            }
            track
        }
    }

    private fun bindInfoFeed(track: Track) {
        val contextItems = buildTrackContextFeedItems(track)
        if (contextItems.isNotEmpty()) {
            infoFeedController.setStaticItems(contextItems, TrackContextStaticButtons)
        } else {
            infoFeedController.clear()
        }
    }

    private suspend fun loadCachedOrRemoteAlbum(
        handle: EchoExtensionHandle,
        album: Album,
        accountId: String?,
        forceRefresh: Boolean,
    ): Album {
        val cacheRepo = extensionComponent.database.feedCache
        if (!forceRefresh) {
            val cached = runCatchingNonCancellation {
                cacheRepo.readMediaDetails(extensionId, accountId, album.storageKind(), album.id)
            }.getOrNull()?.takeIf { it.isFresh() }?.item as? Album
            if (cached != null) return cached
        }
        val fetched = runCatchingNonCancellation { handle.loadAlbum(album) }.getOrNull() ?: return album
        scope.launch {
            runCatchingNonCancellation { cacheRepo.saveMediaDetails(extensionId, accountId, fetched) }
        }
        return fetched
    }

    private suspend fun loadCachedOrRemoteArtist(
        handle: EchoExtensionHandle,
        artist: Artist,
        accountId: String?,
        forceRefresh: Boolean,
    ): Artist {
        if (artist.cover != null && !artist.subtitle.isNullOrBlank()) return artist
        val cacheRepo = extensionComponent.database.feedCache
        if (!forceRefresh) {
            val cached = runCatchingNonCancellation {
                cacheRepo.readMediaDetails(extensionId, accountId, artist.storageKind(), artist.id)
            }.getOrNull()?.takeIf { it.isFresh() }?.item as? Artist
            if (cached != null) return cached
        }
        val fetched = runCatchingNonCancellation { handle.loadArtist(artist) }.getOrNull() ?: return artist
        scope.launch {
            runCatchingNonCancellation { cacheRepo.saveMediaDetails(extensionId, accountId, fetched) }
        }
        return fetched
    }

    private suspend fun hydrateInfoFeedItems(
        handle: EchoExtensionHandle,
        track: Track,
        gen: Long,
        accountId: String?,
        forceRefresh: Boolean,
    ) = coroutineScope {
        val caps = handle.capabilities
        val albumNeedsLoad = track.album != null &&
            track.album?.cover == null &&
            Capability.AlbumLoad in caps
        val artistsNeedLoad = Capability.ArtistLoad in caps &&
            track.artists.any { it.cover == null || it.subtitle.isNullOrBlank() }
        if (!albumNeedsLoad && !artistsNeedLoad) return@coroutineScope

        val loadedAlbumDeferred = async {
            val album = track.album
            if (!albumNeedsLoad || album == null) album
            else loadCachedOrRemoteAlbum(handle, album, accountId, forceRefresh)
        }
        val loadedArtistsDeferred = if (artistsNeedLoad) {
            track.artists.map { artist ->
                async { loadCachedOrRemoteArtist(handle, artist, accountId, forceRefresh) }
            }
        } else {
            null
        }

        val loadedAlbum = loadedAlbumDeferred.await()
        val loadedArtists = loadedArtistsDeferred?.awaitAll() ?: track.artists
        if (gen != generation) return@coroutineScope
        val enriched = track.copy(album = loadedAlbum, artists = loadedArtists)
        uiState = uiState.copy(item = enriched)
        bindInfoFeed(enriched)
        if (enriched != track) {
            scope.launch {
                runCatchingNonCancellation {
                    extensionComponent.database.feedCache.saveMediaDetails(extensionId, accountId, enriched)
                }
            }
        }
    }

    private suspend fun loadActionStates(
        handle: EchoExtensionHandle,
        track: Track,
        gen: Long,
        resetActionStates: Boolean = false,
    ) = coroutineScope {
        val snap = uiState
        val savedDeferred = async {
            if (!snap.supportsSave) null else runCatchingNonCancellation { handle.isSaved(track) }.getOrNull()
        }
        val hiddenDeferred = async {
            if (!snap.supportsHide) null else runCatchingNonCancellation { handle.isHidden(track) }.getOrNull()
        }
        val saved = savedDeferred.await()
        val hidden = hiddenDeferred.await()
        if (gen != generation) return@coroutineScope
        uiState = uiState.copy(
            isSaved = if (resetActionStates) saved else (saved ?: uiState.isSaved),
            isHidden = if (resetActionStates) hidden else (hidden ?: uiState.isHidden),
        )
    }

    private fun launchPendingAction(
        action: ItemAction,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
        errorMessage: (Track) -> String,
        onRetry: () -> Unit,
        block: suspend (Track) -> Unit,
    ) {
        val track = uiState.item as? Track ?: return
        if (action in uiState.pendingActions) return
        uiState = uiState.copy(pendingActions = uiState.pendingActions + action)
        extensionComponent.launchOnUiScope {
            try {
                block(track)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                onError(t, errorMessage(track), onRetry)
            } finally {
                uiState = uiState.copy(pendingActions = uiState.pendingActions - action)
            }
        }
    }

    fun toggleSave(onError: (Throwable, String, (() -> Unit)?) -> Unit) {
        val handle = extensionComponent.get(extensionId)?.handle ?: return
        val target = !(uiState.isSaved ?: false)
        launchPendingAction(
            action = ItemAction.Save,
            onError = onError,
            errorMessage = { track ->
                if (target) "Could not save '${track.title}'" else "Could not remove '${track.title}'"
            },
            onRetry = { toggleSave(onError) },
        ) { track ->
            extensionComponent.runDetached { handle.setSaved(track, target) }
            uiState = uiState.copy(isSaved = target)
        }
    }

    fun toggleHide(onError: (Throwable, String, (() -> Unit)?) -> Unit) {
        val handle = extensionComponent.get(extensionId)?.handle ?: return
        val target = !(uiState.isHidden ?: false)
        launchPendingAction(
            action = ItemAction.Hide,
            onError = onError,
            errorMessage = { track ->
                if (target) "Could not hide '${track.title}'" else "Could not unhide '${track.title}'"
            },
            onRetry = { toggleHide(onError) },
        ) { track ->
            extensionComponent.runDetached { handle.setHidden(track, target) }
            uiState = uiState.copy(isHidden = target)
        }
    }

    fun startRadio(
        playbackBridge: ExtensionPlaybackBridge,
        context: MediaItem? = null,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        launchPendingAction(
            action = ItemAction.Radio,
            onError = onError,
            errorMessage = { track -> "Could not start radio for '${track.title}'" },
            onRetry = { startRadio(playbackBridge, context, onError) },
        ) { track ->
            val err = playbackBridge.startRadio(extensionId, track, context = context).exceptionOrNull()
            if (err != null) throw err
        }
    }

    fun fetchShareUrl(
        onUrl: (String) -> Unit,
        onMessage: (String) -> Unit,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val handle = extensionComponent.get(extensionId)?.handle ?: return
        launchPendingAction(
            action = ItemAction.Share,
            onError = onError,
            errorMessage = { track -> "Could not share '${track.title}'" },
            onRetry = { fetchShareUrl(onUrl, onMessage, onError) },
        ) { track ->
            val url = handle.shareUrl(track)
            if (url.isNotBlank()) onUrl(url) else onMessage("No share link available")
        }
    }
}

@Composable
internal fun PlayerTrackInfoList(
    session: PlayerSession,
    entryId: Int,
    media: PlayableMedia?,
    listState: LazyListState,
    timelineState: PlayerTimelineState,
    selectedLyrics: LyricsSelectionItem?,
    lyricsOffsetMs: Long,
    lyricsTickerActive: Boolean,
    onOpenLyrics: () -> Unit,
    active: Boolean,
    userScrollEnabled: Boolean,
    landscape: Boolean,
    desktop: Boolean,
    startPadding: Dp,
    endPadding: Dp,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val extensionComponent = LocalExtensionComponent.current
    val playbackBridge = LocalExtensionPlaybackBridge.current
    val snackbarHostState = LocalSnackbarHostState.current
    val errorReporter = LocalAppErrorReporter.current
    val playerSheet = LocalPlayerSheet.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val windowInfo = LocalWindowInfo.current

    val extensionId = media?.extensionId
    val sourceTrack = media?.sourceTrack
    val extension = extensionId?.let(extensionComponent::get)

    val controller = remember(extensionId, sourceTrack?.id, media?.id) {
        if (extensionId != null && sourceTrack != null) {
            PlayerTrackInfoController(
                extensionComponent = extensionComponent,
                scope = scope,
                extensionId = extensionId,
                initialTrack = sourceTrack,
            )
        } else {
            null
        }
    }
    DisposableEffect(controller) {
        onDispose { controller?.clear() }
    }
    LaunchedEffect(controller, sourceTrack) {
        if (sourceTrack != null) controller?.syncTrackMetadata(sourceTrack)
    }
    LaunchedEffect(controller, active) {
        if (active) controller?.activateIfNeeded()
    }

    var moreTarget by remember(media?.id) { mutableStateOf<MoreSheetTarget?>(null) }
    var showSortSheet by remember(media?.id) { mutableStateOf(false) }

    val showMessage: (String) -> Unit = { msg ->
        extensionComponent.launchOnUiScope {
            snackbarHostState?.currentSnackbarData?.dismiss()
            snackbarHostState?.showSnackbar(msg)
        }
    }
    val reportError: (Throwable, String, (() -> Unit)?) -> Unit = { err, fallback, retry ->
        errorReporter?.report(
            error = err,
            fallbackMessage = fallback,
            header = "Extension Error",
            extensionId = extensionId,
            subtitle = media?.title,
            onRetry = retry,
        ) ?: showMessage(err.message ?: fallback)
    }

    val surfaceColor = colorScheme.surface
    val cardColors = CardDefaults.cardColors(
        containerColor = surfaceColor,
        contentColor = colorScheme.onSurface,
    )
    val headerPinning = rememberCompactListHeaders(listState, isCompactListWindow())
    val initialViewportWidthPx = remember(desktop, landscape) {
        Snapshot.withoutReadObservation {
            val containerWidth = windowInfo.containerSize.width
            if (desktop || landscape) containerWidth / 2 else containerWidth
        }
    }
    val layout = rememberFeedListLayoutContext(
        listState = listState,
        headerPinning = headerPinning,
        cardColors = cardColors,
        density = density,
        hasLeadingPullToRefreshItem = false,
        initialViewportWidthPx = initialViewportWidthPx,
    )

    val trackFeedState = controller?.trackFeedController?.state
    val canLoadMoreFeed = trackFeedState != null &&
        trackFeedState.nextCursor != null &&
        !trackFeedState.isAppending &&
        !trackFeedState.isInitialLoading &&
        trackFeedState.appendError == null
    FeedAutoLoadMoreEffect(
        listState = listState,
        canLoadMore = canLoadMoreFeed,
        onLoadMore = { controller?.trackFeedController?.loadMore() },
    )

    val actions = if (extensionId != null && controller != null) {
        val trackItem = controller.uiState.item
        val extName = extensionComponent.get(extensionId)?.name
        val baseTrackSource = remember(extensionId, trackItem, extName) {
            (trackItem as? Track)?.let {
                QueueSource.SingleTrack(extensionId = extensionId, track = it, extensionName = extName)
            }
        }
        rememberFeedActions(
            extensionId = extensionId,
            queueTitleFallback = extName ?: trackItem.title,
            baseSource = baseTrackSource,
            onOpenMoreSheet = { moreTarget = it },
            onBeforeNavigate = { playerSheet?.collapse() },
        )
    } else {
        null
    }

    val onLinkClick = rememberInAppLinkOpener(
        preferredExtensionId = extensionId,
        onBeforeNavigate = { playerSheet?.collapse() },
    )

    val shareLink = rememberLinkSharer(
        onCopied = { showMessage("Copied share link") },
        onError = showMessage,
    )
    val onShareClick: () -> Unit = {
        controller?.fetchShareUrl(
            onUrl = { url -> shareLink(controller.uiState.item.title, url) },
            onMessage = showMessage,
            onError = reportError,
        )
    }
    val onStartRadioClick: () -> Unit = {
        val radioContext = session.sourceFor(entryId)?.mediaContext
        controller?.startRadio(playbackBridge, context = radioContext, onError = reportError)
    }

    val showBottomLyricsTicker = !desktop
    val bottomBarInset = if (landscape) 0.dp else bottomPadding
    val listBottomPadding = when {
        showBottomLyricsTicker -> 0.dp
        landscape || desktop -> 8.dp
        else -> bottomPadding + 8.dp
    }
    val scrollbarBottomPadding = when {
        showBottomLyricsTicker -> 0.dp
        landscape || desktop -> 4.dp
        else -> 4.dp + bottomPadding
    }

    val listStartPadding = if (landscape || desktop) 0.dp else startPadding
    val listEndPadding = if (landscape || desktop) 0.dp else endPadding
    val listContentPadding = PaddingValues(
        start = listStartPadding,
        end = listEndPadding,
        top = 4.dp,
        bottom = listBottomPadding,
    )
    val scrollbarModifier = Modifier
        .fillMaxHeight()
        .padding(end = listEndPadding)
        .padding(top = 4.dp, bottom = scrollbarBottomPadding)
        .graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            alpha = playerSheet?.currentProgress() ?: 1f
        }
    val tickerModifier = Modifier
        .fillMaxWidth()
        .padding(
            start = if (landscape) 0.dp else startPadding,
            end = if (landscape) 0.dp else endPadding,
            bottom = bottomBarInset,
        )
        .height(playerBottomBarHeight)
        .padding(8.dp)

    CompositionLocalProvider(LocalSurfaceColor provides surfaceColor) {
        Column(Modifier.fillMaxSize().then(modifier)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(layout.viewportTrackerModifier)
                        .then(headerPinning?.scrollModifier ?: Modifier),
                    state = listState,
                    contentPadding = listContentPadding,
                    userScrollEnabled = userScrollEnabled,
                ) {
                    if (controller != null && extensionId != null && actions != null) {
                        emitExtensionPlayerInfoContent(
                            controller = controller,
                            layout = layout,
                            cardColors = cardColors,
                            extensionId = extensionId,
                            extensionName = extension?.name,
                            extensionPackageId = extension?.packageId,
                            session = session,
                            actions = actions,
                            onToggleSave = { controller.toggleSave(reportError) },
                            onToggleHide = { controller.toggleHide(reportError) },
                            onStartRadio = onStartRadioClick,
                            onShare = onShareClick,
                            onLinkClick = onLinkClick,
                            onOpenSort = { showSortSheet = true },
                        )
                    } else if (media != null) {
                        emitFallbackPlayerInfoCard(
                            media = media,
                            layout = layout,
                            cardColors = cardColors,
                        )
                    }
                }

                LazyListFastScrollbar(
                    listState = listState,
                    resetKey = media?.id,
                    modifier = Modifier.align(Alignment.TopEnd).then(scrollbarModifier),
                )
            }

            if (showBottomLyricsTicker) {
                TrackInfoLyricsTickerPill(
                    timelineState = timelineState,
                    isPlaying = session.isPlaying,
                    selectedLyrics = selectedLyrics,
                    lyricsOffsetMs = lyricsOffsetMs,
                    tickerActive = lyricsTickerActive,
                    onClick = onOpenLyrics,
                    modifier = tickerModifier,
                )
            }
        }
    }

    if (showSortSheet && trackFeedState != null) {
        FeedFilterSortSheet(
            state = trackFeedState,
            onApply = controller.trackFeedController::applyFilterSort,
            onDismiss = { showSortSheet = false },
        )
    }

    moreTarget?.let { target ->
        if (extensionId != null) {
            ItemMoreBottomSheet(
                extensionId = extensionId,
                target = target,
                onOpenMedia = actions?.onOpenMedia,
                onOpenFeed = actions?.onOpenFeed,
                onLinkClick = onLinkClick,
                onDismiss = { moreTarget = null },
            )
        }
    }
}

@Composable
private fun TrackInfoLyricsTickerPill(
    timelineState: PlayerTimelineState,
    isPlaying: Boolean,
    selectedLyrics: LyricsSelectionItem?,
    lyricsOffsetMs: Long,
    tickerActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(playerBottomBarControlSize / 2f)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                color = playerItemContentColor.copy(0.1f),
                shape = shape,
            )
            .clickable(
                onClickLabel = "Show lyrics",
                onClick = onClick,
            ),
    ) {
        if (selectedLyrics != null) {
            LyricsTicker(
                lyrics = selectedLyrics.lyrics,
                timingIndex = selectedLyrics.timingIndex,
                offsetMs = lyricsOffsetMs,
                timelineState = timelineState,
                isPlaying = isPlaying,
                active = tickerActive,
            )
        } else {
            NoLyricsTicker()
        }
    }
}

private fun LazyListScope.emitExtensionPlayerInfoContent(
    controller: PlayerTrackInfoController,
    layout: FeedListLayoutContext,
    cardColors: CardColors,
    extensionId: String,
    extensionName: String?,
    extensionPackageId: String?,
    session: PlayerSession,
    actions: FeedActions,
    onToggleSave: () -> Unit,
    onToggleHide: () -> Unit,
    onStartRadio: () -> Unit,
    onShare: () -> Unit,
    onLinkClick: (String) -> Unit,
    onOpenSort: () -> Unit,
) {
    val state = controller.uiState
    val infoFeedState = controller.infoFeedController.state
    val trackFeedState = controller.trackFeedController.state
    val itemId = state.item.id
    val showTrackInfoCard = hasMediaInfoContent(state, fromPlayer = true)
    val hasTopCard = showTrackInfoCard || state.detailsError != null || state.isLoadingDetails
    val hasInfoFeed = infoFeedState.displayItems.isNotEmpty()
    val hasVisibleTrackFeed = state.hasRelatedSection &&
        trackFeedState.hasVisibleSectionContent(showEmptyState = false)

    val topFillsViewport = hasTopCard && !hasInfoFeed && !hasVisibleTrackFeed
    val infoFillsViewport = hasInfoFeed && !hasVisibleTrackFeed

    if (hasTopCard) {
        materialGroup(
            lazyListState = layout.listState,
            roundedCornerRadius = FeedCardCornerRadius,
            stickyHeaderOffset = layout.headerOffset,
        ) {
            if (showTrackInfoCard) {
                card(
                    modifier = Modifier.padding(horizontal = FeedCardHorizontalPadding),
                    key = "player-track-info:$itemId",
                    contentType = "player-track-info",
                    colors = cardColors,
                ) {
                    MediaInfoSection(
                        state = state,
                        isPlaying = isItemCurrentlyPlaying(session, extensionId, state.item),
                        fromPlayer = true,
                        onPlayPrimary = {},
                        onToggleFollow = {},
                        onToggleSave = onToggleSave,
                        onToggleLike = {},
                        onToggleHide = onToggleHide,
                        onStartRadio = onStartRadio,
                        onShare = onShare,
                        onLinkClick = onLinkClick,
                    )
                }
            }
            state.detailsError?.let { err ->
                card(
                    modifier = Modifier.padding(horizontal = FeedCardHorizontalPadding),
                    key = "player-track-info-err:$itemId",
                    contentType = "player-track-info-err",
                    colors = cardColors,
                ) {
                    val ext = LocalExtensionComponent.current.get(extensionId)
                    FeedErrorCard(
                        error = err,
                        extensionName = extensionName,
                        activeAccount = ext?.activeAccount,
                        onRetry = controller::refresh,
                        onOpenLogin = if (ext != null && ext.authMethods.isNotEmpty()) actions.onOpenLogin else null,
                        onOpenPermissions = actions.onOpenPermissions,
                        onViewDetails = { actions.onViewError(err.title, err.details) },
                    )
                }
            }
            if (state.isLoadingDetails) {
                card(
                    modifier = Modifier.padding(horizontal = FeedCardHorizontalPadding),
                    key = "player-track-info-loading:$itemId",
                    contentType = "player-track-info-loading",
                    colors = cardColors,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        LoadingIndicator(modifier = Modifier.size(48.dp))
                    }
                }
            }
            if (topFillsViewport) {
                viewportFillerCard(
                    key = "player-track-info-filler:$itemId",
                    layout = layout,
                )
            }
        }
    }

    if (hasInfoFeed) {
        if (hasTopCard) {
            item(key = "player-info-feed-gap:$itemId", contentType = "player-section-gap") {
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
        feedSectionItems(
            keyPrefix = "player-info-feed:$itemId",
            state = infoFeedState,
            layout = layout,
            extensionId = extensionId,
            extensionName = extensionName,
            extensionPackageId = extensionPackageId,
            session = session,
            actions = actions,
            onSelectTab = controller.infoFeedController::selectTab,
            onRetry = controller.infoFeedController::retry,
            onLoadMore = controller.infoFeedController::loadMore,
            onToggleSearch = controller.infoFeedController::setSearchExpanded,
            onSearchQueryChange = controller.infoFeedController::setSearchQuery,
            onSubmitSearch = controller.infoFeedController::submitSearch,
            onOpenFilterSort = {},
            onClearSortOption = controller.infoFeedController::clearSortOption,
            onClearReversed = controller.infoFeedController::clearReversed,
            onRemoveFilterChip = controller.infoFeedController::removeFilterChip,
            onToggleInlineSingleFilter = controller.infoFeedController::toggleInlineSingleFilter,
            onToggleInlineMultiFilter = controller.infoFeedController::toggleInlineMultiFilter,
            onToggleInlineToggleFilter = controller.infoFeedController::toggleInlineToggleFilter,
            onResetFilterAndSort = controller.infoFeedController::resetFilterAndSort,
            onPlayAll = {
                playFeedSectionTracks(infoFeedState, state.item.title, shuffle = false, actions = actions, controller = controller.infoFeedController)
            },
            onShuffleAll = {
                playFeedSectionTracks(infoFeedState, state.item.title, shuffle = true, actions = actions, controller = controller.infoFeedController)
            },
            showEmptyState = false,
            fillViewport = infoFillsViewport,
            tabsAreFirstItem = false,
        )
    }

    if (hasVisibleTrackFeed) {
        if (hasTopCard || hasInfoFeed) {
            item(key = "player-track-feed-gap:$itemId", contentType = "player-section-gap") {
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
        feedSectionItems(
            keyPrefix = "player-track-feed:$itemId",
            state = trackFeedState,
            layout = layout,
            extensionId = extensionId,
            extensionName = extensionName,
            extensionPackageId = extensionPackageId,
            session = session,
            actions = actions,
            onSelectTab = controller.trackFeedController::selectTab,
            onRetry = controller.trackFeedController::retry,
            onLoadMore = controller.trackFeedController::loadMore,
            onToggleSearch = controller.trackFeedController::setSearchExpanded,
            onSearchQueryChange = controller.trackFeedController::setSearchQuery,
            onSubmitSearch = controller.trackFeedController::submitSearch,
            onOpenFilterSort = onOpenSort,
            onClearSortOption = controller.trackFeedController::clearSortOption,
            onClearReversed = controller.trackFeedController::clearReversed,
            onRemoveFilterChip = controller.trackFeedController::removeFilterChip,
            onToggleInlineSingleFilter = controller.trackFeedController::toggleInlineSingleFilter,
            onToggleInlineMultiFilter = controller.trackFeedController::toggleInlineMultiFilter,
            onToggleInlineToggleFilter = controller.trackFeedController::toggleInlineToggleFilter,
            onResetFilterAndSort = controller.trackFeedController::resetFilterAndSort,
            onPlayAll = {
                playFeedSectionTracks(trackFeedState, state.item.title, shuffle = false, actions = actions, controller = controller.trackFeedController)
            },
            onShuffleAll = {
                playFeedSectionTracks(trackFeedState, state.item.title, shuffle = true, actions = actions, controller = controller.trackFeedController)
            },
            showEmptyState = false,
            fillViewport = true,
            tabsAreFirstItem = false,
        )
    }
}

private fun LazyListScope.emitFallbackPlayerInfoCard(
    media: PlayableMedia,
    layout: FeedListLayoutContext,
    cardColors: CardColors,
) {
    materialGroup(
        lazyListState = layout.listState,
        roundedCornerRadius = FeedCardCornerRadius,
        stickyHeaderOffset = layout.headerOffset,
    ) {
        card(
            modifier = Modifier.padding(horizontal = FeedCardHorizontalPadding),
            key = "player-fallback-info:${media.id}",
            contentType = "player-track-info",
            colors = cardColors,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = media.title,
                    style = typography.titleMedium,
                    color = colorScheme.onSurface,
                )
                val subtitleParts = buildList {
                    media.artist.takeIf { it.isNotBlank() }?.let(::add)
                    media.album.takeIf { it.isNotBlank() }?.let(::add)
                    formatDurationMs(media.durationMs)?.let(::add)
                }
                if (subtitleParts.isNotEmpty()) {
                    Text(
                        text = subtitleParts.joinToString(" • "),
                        style = typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        viewportFillerCard(
            key = "player-fallback-info-filler:${media.id}",
            layout = layout,
        )
    }
}

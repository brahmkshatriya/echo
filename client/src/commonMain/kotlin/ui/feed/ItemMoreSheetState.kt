package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.extensions.EchoExtensionHandle
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.NativeItemAction
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.ActionTarget
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.StandardFeedItem
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Polymorphic target rendered by [ItemMoreBottomSheet]: a [MediaItem], a browseable
 * [StandardFeedItem.Category], or a dynamic [FeedRef].
 */
@Immutable
internal sealed interface MoreSheetTarget {
    data class Media(
        val item: MediaItem,
        val fromPlayer: Boolean = false,
        val isAlreadyOnItemPage: Boolean = false,
        val loaded: Boolean = false,
        val context: Actionable? = null,
    ) : MoreSheetTarget

    data class Category(
        val category: StandardFeedItem.Category,
    ) : MoreSheetTarget

    data class Feed(
        val ref: FeedRef,
        val title: String = ref.title.orEmpty(),
        val subtitle: String? = ref.subtitle,
        val accentImage: ImageSource? = ref.cover,
        val accentHexColor: String? = null,
        val accentSeedKey: String? = null,
        val isAlreadyOnFeedPage: Boolean = false,
    ) : MoreSheetTarget
}

internal enum class SheetQueueOp {
    Play,
    Shuffle,
    PlayNext,
    AddToQueue,
}

internal enum class MoreSheetMode {
    Options,
    Details,
}

@Immutable
internal data class ItemMoreCapabilities(
    val supportsPlay: Boolean = false,
    val supportsShuffle: Boolean = false,
    val supportsQueue: Boolean = false,
    val supportsRadio: Boolean = false,
    val supportsLike: Boolean = false,
    val supportsSave: Boolean = false,
    val supportsFollow: Boolean = false,
    val supportsHide: Boolean = false,
    val supportsShare: Boolean = false,
    val canOpen: Boolean = false,
)

@Stable
internal class ItemMoreSheetController(
    val extensionId: String,
    val initialTarget: MoreSheetTarget,
    private val extensionComponent: ExtensionComponent,
    private val playbackBridge: ExtensionPlaybackBridge,
    private val session: PlayerSession,
    private val loadScope: CoroutineScope,
    onMessage: (String) -> Unit,
    onError: (Throwable, String, (() -> Unit)?) -> Unit,
) {
    private var onMessageRef: (String) -> Unit = onMessage
    private var onErrorRef: (Throwable, String, (() -> Unit)?) -> Unit = onError

    private val actions = MediaActionsController(
        extensionComponent = extensionComponent,
        extensionId = extensionId,
        launchAction = extensionComponent::launchOnUiScope,
    )

    val extension: ManagedExtension? get() = extensionComponent.get(extensionId)
    private val handle: EchoExtensionHandle? get() = extension?.handle
    private var reloadJob: Job? = null

    var resolvedMediaItem by mutableStateOf((initialTarget as? MoreSheetTarget.Media)?.item)
        private set

    var isDetailsLoaded by mutableStateOf((initialTarget as? MoreSheetTarget.Media)?.loaded == true)
        private set

    var isHydratingDetails by mutableStateOf(canHydrateTarget(initialTarget, extensionComponent.get(extensionId)?.handle))
        private set

    val isLiked: Boolean? get() = actions.state.isLiked
    val isSaved: Boolean? get() = actions.state.isSaved
    val isFollowing: Boolean? get() = actions.state.isFollowing
    val followerCount: Long? get() = actions.state.followerCount
    val isHidden: Boolean? get() = actions.state.isHidden
    val pendingActions: Set<ItemAction> get() = actions.state.pendingActions

    var pendingQueueOp by mutableStateOf<SheetQueueOp?>(null)
        private set
    var pendingCustomActionId by mutableStateOf<String?>(null)
        private set

    val currentTarget: MoreSheetTarget
        get() = when (initialTarget) {
            is MoreSheetTarget.Media -> initialTarget.copy(item = resolvedMediaItem ?: initialTarget.item)
            else -> initialTarget
        }

    val capabilities: ItemMoreCapabilities by derivedStateOf {
        resolveCapabilities(currentTarget, handle?.capabilities.orEmpty())
    }

    val matchingCustomActions: List<CustomActionSpec> by derivedStateOf {
        val all = extension?.customActions.orEmpty()
        if (all.isEmpty()) {
            emptyList()
        } else {
            val validTargets = matchingActionTargets(currentTarget)
            all.filter { spec -> spec.targets.any { it in validTargets } }
        }
    }

    val matchingNativeItemActions: List<NativeItemAction> by derivedStateOf {
        val providers = extension?.nativeArtifacts?.itemActionProviders.orEmpty()
        if (providers.isEmpty()) {
            emptyList()
        } else {
            val context = buildTargetActionContext(currentTarget)
            providers.flatMap { provider -> provider(context) }
        }
    }

    fun updateCallbacks(
        onMessage: (String) -> Unit,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        onMessageRef = onMessage
        onErrorRef = onError
    }

    val isCurrentlyPlaying: Boolean
        get() = when (val t = currentTarget) {
            is MoreSheetTarget.Media -> isItemCurrentlyPlaying(session, extensionId, t.item)
            else -> false
        }

    val displayTitle: String
        get() = when (val t = currentTarget) {
            is MoreSheetTarget.Media -> t.item.title
            is MoreSheetTarget.Category -> t.category.title
            is MoreSheetTarget.Feed -> t.title.ifBlank { t.ref.title.orEmpty().ifBlank { "Feed" } }
        }

    val displaySubtitle: String?
        get() = when (val t = currentTarget) {
            is MoreSheetTarget.Media -> buildSheetMediaSubtitle(t.item, followerCount)
            is MoreSheetTarget.Category -> t.category.subtitle?.takeIf { it.isNotBlank() }
                ?: t.category.feed?.subtitle?.takeIf { it.isNotBlank() }
            is MoreSheetTarget.Feed -> t.subtitle?.takeIf { it.isNotBlank() }
                ?: t.ref.subtitle?.takeIf { it.isNotBlank() }
        }

    val accentImage: ImageSource?
        get() = when (val t = currentTarget) {
            is MoreSheetTarget.Media -> t.item.cover
            is MoreSheetTarget.Category -> t.category.image ?: t.category.feed?.cover
            is MoreSheetTarget.Feed -> t.accentImage ?: t.ref.cover
        }

    val accentHexColor: String?
        get() = when (val t = currentTarget) {
            is MoreSheetTarget.Category -> t.category.backgroundColor
            is MoreSheetTarget.Feed -> t.accentHexColor
            is MoreSheetTarget.Media -> null
        }

    val accentSeedKey: String
        get() = when (val t = currentTarget) {
            is MoreSheetTarget.Media -> "${t.item::class.simpleName}:${t.item.id}"
            is MoreSheetTarget.Category -> "${t.category.id}:${t.category.title}"
            is MoreSheetTarget.Feed -> t.accentSeedKey ?: "feed:$extensionId:${t.ref.id}:$displayTitle"
        }

    suspend fun observeAccountInvalidations() {
        extensionComponent.feedSignals.collect(::handleFeedSignal)
    }

    fun startInitialLoad() {
        reloadJob?.cancel()
        val gen = actions.nextGeneration()
        reloadJob = loadScope.launch {
            loadInitialData(forceReload = false, gen = gen)
        }
    }

    private fun handleFeedSignal(signal: ExtensionComponent.AccountFeedSignal) {
        if (signal.extensionId != extensionId) return
        when (signal) {
            is ExtensionComponent.AccountFeedSignal.Switching -> {
                reloadJob?.cancel()
                reloadJob = null
                isHydratingDetails = false
                actions.invalidateForAccountSwitch()
            }
            is ExtensionComponent.AccountFeedSignal.Invalidated -> {
                if (signal.scope != ExtensionEvent.FeedInvalidated.Scope.All) return
                reloadJob?.cancel()
                val gen = actions.nextGeneration()
                reloadJob = loadScope.launch { loadInitialData(forceReload = true, gen = gen) }
            }
        }
    }

    private suspend fun loadInitialData(forceReload: Boolean, gen: Long) {
        val activeHandle = handle
        if (activeHandle == null) {
            if (gen == actions.generation) isHydratingDetails = false
            return
        }
        if (forceReload) {
            isDetailsLoaded = false
            actions.clearStates()
        }
        val mediaTarget = currentTarget as? MoreSheetTarget.Media
        val mediaTrack = mediaTarget?.item as? Track
        if (!forceReload && mediaTrack != null && session.isFavouriteMedia("$extensionId:${mediaTrack.id}")) {
            actions.seedLikedIfKnown(true)
        }
        val previewItem = mediaTarget?.item
        val shouldHydrate = !isDetailsLoaded && canHydrateTarget(currentTarget, activeHandle)
        isHydratingDetails = shouldHydrate
        if (shouldHydrate && previewItem != null) {
            hydrateMediaItem(activeHandle, previewItem, gen)
        }
        if (gen != actions.generation) return
        val caps = capabilities
        val resolvedMedia = (currentTarget as? MoreSheetTarget.Media)?.item
        val resolvedTrack = resolvedMedia as? Track
        actions.loadActionStates(
            handle = activeHandle,
            supportsLike = caps.supportsLike,
            supportsSave = caps.supportsSave,
            supportsFollow = caps.supportsFollow,
            supportsHide = caps.supportsHide,
            actionableFor = ::actionableFor,
            followCountTarget = when {
                caps.supportsFollow -> actionableFor(ItemAction.Follow)
                resolvedMedia is Artist && Capability.Follow in activeHandle.capabilities -> resolvedMedia
                else -> null
            },
            gen = gen,
            overwriteWithNull = forceReload,
            session = session,
            syncTrackId = resolvedTrack?.id,
        )
    }

    private suspend fun hydrateMediaItem(
        activeHandle: EchoExtensionHandle,
        item: MediaItem,
        gen: Long,
    ) {
        try {
            val loaded = hydrateMediaItemFromHandle(activeHandle, item)
            if (gen == actions.generation) {
                resolvedMediaItem = loaded
                isDetailsLoaded = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Keep initial preview metadata on failure.
        } finally {
            if (gen == actions.generation) {
                isHydratingDetails = false
            }
        }
    }

    fun play(shuffle: Boolean, onDismiss: () -> Unit) {
        if (pendingQueueOp != null) return
        val op = if (shuffle) SheetQueueOp.Shuffle else SheetQueueOp.Play
        pendingQueueOp = op
        extensionComponent.launchOnUiScope {
            try {
                val result = when (val t = currentTarget) {
                    is MoreSheetTarget.Media -> playbackBridge.playMediaItem(extensionId, t.item, shuffle = shuffle)
                    is MoreSheetTarget.Category -> playFeedTarget(
                        ref = t.category.feed ?: return@launchOnUiScope,
                        title = t.category.title,
                        subtitle = t.category.subtitle,
                        shuffle = shuffle,
                    )
                    is MoreSheetTarget.Feed -> playFeedTarget(
                        ref = t.ref,
                        title = displayTitle,
                        subtitle = displaySubtitle,
                        shuffle = shuffle,
                    )
                }
                result
                    .onSuccess { onDismiss() }
                    .onFailure { err ->
                        onErrorRef(err, "Could not start playback") { play(shuffle, onDismiss = {}) }
                    }
            } finally {
                pendingQueueOp = null
            }
        }
    }

    fun enqueue(next: Boolean, onDismiss: () -> Unit) {
        if (pendingQueueOp != null) return
        val op = if (next) SheetQueueOp.PlayNext else SheetQueueOp.AddToQueue
        pendingQueueOp = op
        extensionComponent.launchOnUiScope {
            try {
                val result = when (val t = currentTarget) {
                    is MoreSheetTarget.Media -> playbackBridge.enqueueMediaItem(extensionId, t.item, next = next)
                    is MoreSheetTarget.Category -> enqueueFeedTarget(
                        ref = t.category.feed ?: return@launchOnUiScope,
                        title = t.category.title,
                        subtitle = t.category.subtitle,
                        next = next,
                    )
                    is MoreSheetTarget.Feed -> enqueueFeedTarget(
                        ref = t.ref,
                        title = displayTitle,
                        subtitle = displaySubtitle,
                        next = next,
                    )
                }
                result
                    .onSuccess { count ->
                        onDismiss()
                        onMessageRef(formatQueuedMessage(count = count, next = next))
                    }
                    .onFailure { err ->
                        onErrorRef(err, "Could not update queue") { enqueue(next, onDismiss = {}) }
                    }
            } finally {
                pendingQueueOp = null
            }
        }
    }

    fun startRadio(onDismiss: () -> Unit) {
        val targetActionable = actionableFor(ItemAction.Radio) ?: return
        val radioContext = (currentTarget as? MoreSheetTarget.Media)?.context
        actions.startRadio(
            playbackBridge = playbackBridge,
            target = targetActionable,
            errorMessage = "Could not start radio",
            context = radioContext,
            onSuccess = onDismiss,
            onError = { err, fallback, retry -> onErrorRef(err, fallback, retry) },
        )
    }

    fun toggleLike() {
        val targetActionable = actionableFor(ItemAction.Like) ?: return
        actions.toggleLike(
            target = targetActionable,
            displayTitle = displayTitle,
            session = session,
            onError = { err, fallback, retry -> onErrorRef(err, fallback, retry) },
        )
    }

    fun toggleSave() {
        val targetActionable = actionableFor(ItemAction.Save) ?: return
        actions.toggleSave(
            target = targetActionable,
            displayTitle = displayTitle,
            onError = { err, fallback, retry -> onErrorRef(err, fallback, retry) },
        )
    }

    fun toggleFollow() {
        val targetActionable = actionableFor(ItemAction.Follow) ?: return
        actions.toggleFollow(
            target = targetActionable,
            displayTitle = displayTitle,
            onError = { err, fallback, retry -> onErrorRef(err, fallback, retry) },
        )
    }

    fun toggleHide() {
        val targetActionable = actionableFor(ItemAction.Hide) ?: return
        actions.toggleHide(
            target = targetActionable,
            displayTitle = displayTitle,
            onError = { err, fallback, retry -> onErrorRef(err, fallback, retry) },
        )
    }

    fun share(onUrl: (title: String?, url: String) -> Unit, onDismiss: () -> Unit) {
        val targetActionable = actionableFor(ItemAction.Share) ?: return
        val title = displayTitle
        actions.fetchShareUrl(
            target = targetActionable,
            displayTitle = title,
            onBeforeUrl = onDismiss,
            onUrl = { url -> onUrl(title, url) },
            onMessage = { msg -> onMessageRef(msg) },
            onError = { err, fallback, retry -> onErrorRef(err, fallback, retry) },
        )
    }

    fun invokeCustomAction(spec: CustomActionSpec, onDismiss: () -> Unit) {
        val activeHandle = handle ?: return
        if (pendingCustomActionId != null) return
        pendingCustomActionId = spec.id
        val context = buildActionContext(currentTarget, spec)
        extensionComponent.launchOnUiScope {
            try {
                extensionComponent.runDetached { activeHandle.invokeCustomAction(spec.id, context) }
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                onErrorRef(t, "Action '${spec.label}' failed") {
                    invokeCustomAction(spec, onDismiss = {})
                }
            } finally {
                pendingCustomActionId = null
            }
        }
    }

    private suspend fun playFeedTarget(
        ref: FeedRef,
        title: String,
        subtitle: String?,
        shuffle: Boolean,
    ): Result<Unit> = playbackBridge.playFeedTracks(
        extensionId = extensionId,
        feed = ref,
        queueTitle = title,
        shuffle = shuffle,
        source = QueueSource.Feed(
            extensionId = extensionId,
            ref = ref,
            title = title,
            subtitle = subtitle,
            accentImage = accentImage,
            accentHexColor = accentHexColor,
            accentSeedKey = accentSeedKey,
        ),
    )

    private suspend fun enqueueFeedTarget(
        ref: FeedRef,
        title: String,
        subtitle: String?,
        next: Boolean,
    ): Result<Int> = playbackBridge.enqueueFeedTracks(
        extensionId = extensionId,
        feed = ref,
        queueTitle = title,
        next = next,
        source = QueueSource.Feed(
            extensionId = extensionId,
            ref = ref,
            title = title,
            subtitle = subtitle,
            accentImage = accentImage,
            accentHexColor = accentHexColor,
            accentSeedKey = accentSeedKey,
        ),
    )

    private fun actionableFor(action: ItemAction): Actionable? = when (val t = currentTarget) {
        is MoreSheetTarget.Media -> t.item.takeIf { action in it.actions }
        is MoreSheetTarget.Category -> {
            val feed = t.category.feed
            when {
                action in t.category.actions -> t.category
                feed != null && action in feed.actions -> feed
                else -> null
            }
        }
        is MoreSheetTarget.Feed -> t.ref.takeIf { action in it.actions }
    }
}

@Composable
internal fun rememberItemMoreSheetController(
    extensionId: String,
    target: MoreSheetTarget,
    extensionComponent: ExtensionComponent,
    playbackBridge: ExtensionPlaybackBridge,
    session: PlayerSession,
    onMessage: (String) -> Unit,
    onError: (Throwable, String, (() -> Unit)?) -> Unit,
): ItemMoreSheetController {
    val loadScope = rememberCoroutineScope()
    val handle = extensionComponent.get(extensionId)?.handle
    val controller = remember(extensionId, target, handle) {
        ItemMoreSheetController(
            extensionId = extensionId,
            initialTarget = target,
            extensionComponent = extensionComponent,
            playbackBridge = playbackBridge,
            session = session,
            loadScope = loadScope,
            onMessage = onMessage,
            onError = onError,
        )
    }
    SideEffect {
        controller.updateCallbacks(onMessage, onError)
    }
    LaunchedEffect(controller) {
        controller.startInitialLoad()
    }
    LaunchedEffect(controller) {
        controller.observeAccountInvalidations()
    }
    return controller
}

internal fun canHydrateTarget(
    target: MoreSheetTarget,
    handle: EchoExtensionHandle?,
): Boolean {
    val mediaTarget = target as? MoreSheetTarget.Media ?: return false
    if (mediaTarget.loaded) return false
    val caps = handle?.capabilities ?: return false
    return when (mediaTarget.item) {
        is Track -> Capability.TrackLoad in caps
        is Album -> Capability.AlbumLoad in caps
        is Artist -> Capability.ArtistLoad in caps
        is Playlist -> Capability.PlaylistLoad in caps
        is Radio -> false
    }
}

internal fun resolveCapabilities(
    target: MoreSheetTarget,
    caps: Set<Capability>,
): ItemMoreCapabilities = when (target) {
    is MoreSheetTarget.Media -> resolveMediaCapabilities(target, caps)
    is MoreSheetTarget.Category -> resolveCategoryCapabilities(target.category, caps)
    is MoreSheetTarget.Feed -> resolveFeedCapabilities(target, caps)
}

private fun resolveMediaCapabilities(
    target: MoreSheetTarget.Media,
    caps: Set<Capability>,
): ItemMoreCapabilities {
    val item = target.item
    val actions = item.actions
    val canPlayItem = when (item) {
        is Track -> item.playability == Playability.Playable
        is Album -> Capability.AlbumTracks in caps
        is Playlist -> Capability.PlaylistTracks in caps
        is Radio -> Capability.Radio in caps
        is Artist -> Capability.ArtistFeed in caps || (Capability.Radio in caps && ItemAction.Radio in actions)
    }
    val supportsPlay = canPlayItem && !target.fromPlayer
    val supportsQueue = when (item) {
        is Track -> item.playability == Playability.Playable && !target.fromPlayer
        else -> canPlayItem
    }
    return ItemMoreCapabilities(
        supportsPlay = supportsPlay,
        supportsShuffle = canPlayItem && item !is Track,
        supportsQueue = supportsQueue,
        supportsRadio = Capability.Radio in caps && ItemAction.Radio in actions && item !is Radio,
        supportsLike = Capability.Like in caps && ItemAction.Like in actions,
        supportsSave = Capability.Save in caps && ItemAction.Save in actions,
        supportsFollow = Capability.Follow in caps && ItemAction.Follow in actions,
        supportsHide = Capability.Hide in caps && ItemAction.Hide in actions,
        supportsShare = Capability.Share in caps && ItemAction.Share in actions,
        canOpen = !target.isAlreadyOnItemPage,
    )
}

private fun resolveCategoryCapabilities(
    category: StandardFeedItem.Category,
    caps: Set<Capability>,
): ItemMoreCapabilities {
    val feed = category.feed
    val actions = category.actions + feed?.actions.orEmpty()
    val hasDynamicFeed = feed != null && Capability.DynamicFeeds in caps
    val supportsPlay = hasDynamicFeed && ItemAction.Play in actions
    return ItemMoreCapabilities(
        supportsPlay = supportsPlay,
        supportsShuffle = supportsPlay,
        supportsQueue = supportsPlay,
        supportsRadio = Capability.Radio in caps && ItemAction.Radio in actions,
        supportsLike = Capability.Like in caps && ItemAction.Like in actions,
        supportsSave = Capability.Save in caps && ItemAction.Save in actions,
        supportsFollow = Capability.Follow in caps && ItemAction.Follow in actions,
        supportsHide = Capability.Hide in caps && ItemAction.Hide in actions,
        supportsShare = Capability.Share in caps && ItemAction.Share in actions,
        canOpen = feed != null,
    )
}

private fun resolveFeedCapabilities(
    target: MoreSheetTarget.Feed,
    caps: Set<Capability>,
): ItemMoreCapabilities {
    val actions = target.ref.actions
    val supportsPlay = Capability.DynamicFeeds in caps && ItemAction.Play in actions
    return ItemMoreCapabilities(
        supportsPlay = supportsPlay,
        supportsShuffle = supportsPlay,
        supportsQueue = supportsPlay,
        supportsRadio = Capability.Radio in caps && ItemAction.Radio in actions,
        supportsLike = Capability.Like in caps && ItemAction.Like in actions,
        supportsSave = Capability.Save in caps && ItemAction.Save in actions,
        supportsFollow = Capability.Follow in caps && ItemAction.Follow in actions,
        supportsHide = Capability.Hide in caps && ItemAction.Hide in actions,
        supportsShare = Capability.Share in caps && ItemAction.Share in actions,
        canOpen = !target.isAlreadyOnFeedPage,
    )
}

internal fun matchingActionTargets(target: MoreSheetTarget): Set<ActionTarget> = when (target) {
    is MoreSheetTarget.Category -> setOf(ActionTarget.Category)
    is MoreSheetTarget.Feed -> setOf(ActionTarget.Feed)
    is MoreSheetTarget.Media -> {
        val primary = when (target.item) {
            is Track -> ActionTarget.Track
            is Album -> ActionTarget.Album
            is Artist -> ActionTarget.Artist
            is Playlist -> ActionTarget.Playlist
            is Radio -> ActionTarget.Radio
        }
        if (target.fromPlayer) setOf(ActionTarget.Player, primary) else setOf(primary)
    }
}

internal fun buildTargetActionContext(target: MoreSheetTarget): ActionContext = when (target) {
    is MoreSheetTarget.Category -> ActionContext(
        target = ActionTarget.Category,
        category = target.category,
        feedRef = target.category.feed,
    )
    is MoreSheetTarget.Feed -> ActionContext(
        target = ActionTarget.Feed,
        feedRef = target.ref,
    )
    is MoreSheetTarget.Media -> {
        val resolvedTarget = when (target.item) {
            is Track -> ActionTarget.Track
            is Album -> ActionTarget.Album
            is Artist -> ActionTarget.Artist
            is Playlist -> ActionTarget.Playlist
            is Radio -> ActionTarget.Radio
        }
        ActionContext(target = resolvedTarget, item = target.item)
    }
}

internal fun buildActionContext(
    target: MoreSheetTarget,
    spec: CustomActionSpec,
): ActionContext = when (target) {
    is MoreSheetTarget.Category -> ActionContext(
        target = ActionTarget.Category,
        category = target.category,
        feedRef = target.category.feed,
    )
    is MoreSheetTarget.Feed -> ActionContext(
        target = ActionTarget.Feed,
        feedRef = target.ref,
    )
    is MoreSheetTarget.Media -> {
        val resolvedTarget = if (target.fromPlayer && ActionTarget.Player in spec.targets) {
            ActionTarget.Player
        } else {
            when (target.item) {
                is Track -> ActionTarget.Track
                is Album -> ActionTarget.Album
                is Artist -> ActionTarget.Artist
                is Playlist -> ActionTarget.Playlist
                is Radio -> ActionTarget.Radio
            }
        }
        ActionContext(target = resolvedTarget, item = target.item)
    }
}

internal fun buildSheetMediaSubtitle(item: MediaItem, followerCount: Long?): String? = when (item) {
    is Artist -> followerCount?.let(::formatFollowerCountLabel)
        ?: item.subtitle?.takeIf { it.isNotBlank() }
    is Track -> item.subtitle?.takeIf { it.isNotBlank() } ?: buildList {
        formatDurationMs(item.durationMs)?.let(::add)
        item.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }?.let(::add)
    }.takeIf { it.isNotEmpty() }?.joinToString(" • ")
    is MediaList -> item.subtitle?.takeIf { it.isNotBlank() } ?: buildList {
        item.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }?.let(::add)
        item.trackCount?.let { count -> add("$count ${trackCountUnitLabel(item, count)}") }
    }.takeIf { it.isNotEmpty() }?.joinToString(" • ")
}

internal fun formatQueuedMessage(count: Int, next: Boolean): String = when {
    next && count == 1 -> "Playing next"
    next -> "Playing $count tracks next"
    count == 1 -> "Added to queue"
    else -> "Added $count tracks to queue"
}

package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.NativeActionIcon
import dev.brahmkshatriya.echo.app.extensions.NativeItemAction
import dev.brahmkshatriya.echo.app.platform.rememberLinkSharer
import dev.brahmkshatriya.echo.app.ui.Feed
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.Media
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.errors.LocalAppErrorReporter
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.rememberEchoSheetDismiss
import dev.brahmkshatriya.echo.app.ui.components.rememberInAppLinkOpener
import dev.brahmkshatriya.echo.app.ui.components.reportErrorOrFallback
import dev.brahmkshatriya.echo.app.ui.components.transitionSpec
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.Track
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_album
import echo.client.generated.resources.ic_artist
import echo.client.generated.resources.ic_bookmark_filled
import echo.client.generated.resources.ic_bookmark_outline
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_favorite
import echo.client.generated.resources.ic_favorite_filled
import echo.client.generated.resources.ic_graphic_eq
import echo.client.generated.resources.ic_open_in_new
import echo.client.generated.resources.ic_play_arrow
import echo.client.generated.resources.ic_playlist_add
import echo.client.generated.resources.ic_playlist_play
import echo.client.generated.resources.ic_refresh
import echo.client.generated.resources.ic_sensors
import echo.client.generated.resources.ic_share
import echo.client.generated.resources.ic_shuffle
import echo.client.generated.resources.ic_visibility
import echo.client.generated.resources.ic_visibility_off

@Composable
internal fun ItemMoreBottomSheet(
    extensionId: String,
    target: MoreSheetTarget,
    onDismiss: () -> Unit,
    onOpenMedia: ((MediaItem) -> Unit)? = null,
    onOpenFeed: ((
        ref: FeedRef,
        title: String,
        subtitle: String?,
        accentImage: ImageSource?,
        accentHexColor: String?,
        accentSeedKey: String?,
    ) -> Unit)? = null,
    onLinkClick: ((String) -> Unit)? = null,
) {
    val extensionComponent = LocalExtensionComponent.current
    val playbackBridge = LocalExtensionPlaybackBridge.current
    val playback = LocalPlaybackComponent.current
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val snackbarHostState = LocalSnackbarHostState.current
    val errorReporter = LocalAppErrorReporter.current
    val playerSheet = LocalPlayerSheet.current

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismissAnimated = rememberEchoSheetDismiss(sheetState, onDismiss)

    val showMessage: (String) -> Unit = remember(extensionComponent, snackbarHostState) {
        { message ->
            extensionComponent.launchOnUiScope {
                snackbarHostState?.currentSnackbarData?.dismiss()
                snackbarHostState?.showSnackbar(message)
            }
        }
    }
    val reportError: (Throwable, String, (() -> Unit)?) -> Unit = remember(
        extensionId,
        errorReporter,
        showMessage,
        dismissAnimated,
    ) {
        { err, fallback, retry ->
            dismissAnimated()
            reportErrorOrFallback(
                errorReporter = errorReporter,
                onFallbackMessage = showMessage,
                error = err,
                fallbackMessage = fallback,
                header = "Extension Error",
                extensionId = extensionId,
                onRetry = retry,
            )
        }
    }
    val shareLink = rememberLinkSharer(
        onCopied = { showMessage("Copied share link") },
        onError = showMessage,
    )
    val inAppLinkOpener = rememberInAppLinkOpener(
        preferredExtensionId = extensionId,
        onBeforeNavigate = if ((target as? MoreSheetTarget.Media)?.fromPlayer == true) {
            { playerSheet?.collapse() }
        } else {
            null
        },
    )

    val controller = rememberItemMoreSheetController(
        extensionId = extensionId,
        target = target,
        extensionComponent = extensionComponent,
        playbackBridge = playbackBridge,
        session = playback.session,
        onMessage = showMessage,
        onError = reportError,
    )

    val navigateMedia: (MediaItem) -> Unit = { item ->
        dismissAnimated()
        if ((target as? MoreSheetTarget.Media)?.fromPlayer == true) {
            playerSheet?.collapse()
        }
        if (onOpenMedia != null) {
            onOpenMedia(item)
        } else {
            val targetMedia = (controller.currentTarget as? MoreSheetTarget.Media)?.item
            val isSameMedia = targetMedia != null &&
                targetMedia.id == item.id &&
                targetMedia::class == item::class
            backStack?.navigateFrom(
                sourceKey = currentNavKey ?: backStack.lastOrNull(),
                target = Media(
                    extensionId = extensionId,
                    item = item,
                    loaded = isSameMedia && controller.isDetailsLoaded,
                ),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }

    val navigateFeed: (
        ref: FeedRef,
        title: String,
        subtitle: String?,
        accentImage: ImageSource?,
        accentHexColor: String?,
        accentSeedKey: String?,
    ) -> Unit = { ref, title, subtitle, accentImage, accentHexColor, accentSeedKey ->
        dismissAnimated()
        if ((target as? MoreSheetTarget.Media)?.fromPlayer == true) {
            playerSheet?.collapse()
        }
        if (onOpenFeed != null) {
            onOpenFeed(ref, title, subtitle, accentImage, accentHexColor, accentSeedKey)
        } else {
            val resolvedTitle = ref.title?.takeIf { it.isNotBlank() } ?: title.ifBlank { "Feed" }
            val resolvedSubtitle = ref.subtitle?.takeIf { it.isNotBlank() }
                ?: subtitle?.takeIf { it.isNotBlank() }
            backStack?.navigateFrom(
                sourceKey = currentNavKey ?: backStack.lastOrNull(),
                target = Feed(
                    extensionId = extensionId,
                    ref = ref,
                    title = resolvedTitle,
                    subtitle = resolvedSubtitle,
                    accentImage = accentImage ?: ref.cover,
                    accentHexColor = accentHexColor,
                    accentSeedKey = accentSeedKey,
                ),
                isSameDestination = ::isSameAppDestination,
            )
        }
    }

    val handleLink: (String) -> Unit = { url ->
        dismissAnimated()
        if (onLinkClick != null) {
            onLinkClick(url)
        } else {
            inAppLinkOpener(url)
        }
    }

    val invokeNativeAction: (NativeItemAction) -> Unit = { action ->
        dismissAnimated()
        if ((target as? MoreSheetTarget.Media)?.fromPlayer == true) {
            playerSheet?.collapse()
        }
        action.onClick()
    }

    val extensionPackageId = controller.extension?.packageId
    var mode by remember(extensionId, target) { mutableStateOf(MoreSheetMode.Options) }

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        ItemMoreSheetContent(
            controller = controller,
            extensionPackageId = extensionPackageId,
            mode = mode,
            onModeChange = { mode = it },
            onNavigateMedia = navigateMedia,
            onNavigateFeed = navigateFeed,
            onInvokeNativeAction = invokeNativeAction,
            onShareLink = shareLink,
            onLinkClick = handleLink,
            onDismiss = dismissAnimated,
        )
    }
}

@Composable
private fun ItemMoreSheetContent(
    controller: ItemMoreSheetController,
    extensionPackageId: String?,
    mode: MoreSheetMode,
    onModeChange: (MoreSheetMode) -> Unit,
    onNavigateMedia: (MediaItem) -> Unit,
    onNavigateFeed: (
        ref: FeedRef,
        title: String,
        subtitle: String?,
        accentImage: ImageSource?,
        accentHexColor: String?,
        accentSeedKey: String?,
    ) -> Unit,
    onInvokeNativeAction: (NativeItemAction) -> Unit,
    onShareLink: (title: String?, url: String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val openCurrentTarget: (() -> Unit)? = if (controller.capabilities.canOpen) {
        { openPrimaryTarget(controller, onNavigateMedia, onNavigateFeed) }
    } else {
        null
    }
    val spatialSizeSpec = motionScheme.defaultSpatialSpec<IntSize>()
    val windowSize = LocalWindowInfo.current.containerDpSize

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val effectiveHeight = if (constraints.hasBoundedHeight) maxHeight else windowSize.height
        val effectiveWidth = if (constraints.hasBoundedWidth) maxWidth else windowSize.width
        val isCompactHeight = effectiveHeight < 480.dp
        val isLandscapeSheet = isCompactHeight && effectiveWidth >= 500.dp

        if (isLandscapeSheet) {
            ItemMoreLandscapeSheetBody(
                controller = controller,
                extensionPackageId = extensionPackageId,
                mode = mode,
                onModeChange = onModeChange,
                openCurrentTarget = openCurrentTarget,
                spatialSizeSpec = spatialSizeSpec,
                onNavigateMedia = onNavigateMedia,
                onInvokeNativeAction = onInvokeNativeAction,
                onShareLink = onShareLink,
                onLinkClick = onLinkClick,
                onDismiss = onDismiss,
            )
            return@BoxWithConstraints
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            if (isCompactHeight) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ItemMoreSheetHeader(
                        controller = controller,
                        extensionPackageId = extensionPackageId,
                        onOpenTarget = openCurrentTarget,
                        onClose = onDismiss,
                    )
                    ItemMoreAnimatedTabBody(
                        controller = controller,
                        extensionPackageId = extensionPackageId,
                        mode = mode,
                        spatialSizeSpec = spatialSizeSpec,
                        scrollable = false,
                        horizontalPadding = PaddingValues(horizontal = SheetHorizontalPadding),
                        onNavigateMedia = onNavigateMedia,
                        onInvokeNativeAction = onInvokeNativeAction,
                        onShareLink = onShareLink,
                        onLinkClick = onLinkClick,
                        onDismiss = onDismiss,
                    )
                }
            } else {
                ItemMoreSheetHeader(
                    controller = controller,
                    extensionPackageId = extensionPackageId,
                    onOpenTarget = openCurrentTarget,
                    onClose = onDismiss,
                )
                ItemMoreAnimatedTabBody(
                    controller = controller,
                    extensionPackageId = extensionPackageId,
                    mode = mode,
                    spatialSizeSpec = spatialSizeSpec,
                    scrollable = true,
                    horizontalPadding = PaddingValues(horizontal = SheetHorizontalPadding),
                    onNavigateMedia = onNavigateMedia,
                    onInvokeNativeAction = onInvokeNativeAction,
                    onShareLink = onShareLink,
                    onLinkClick = onLinkClick,
                    onDismiss = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                )
            }

            ItemMoreModeSwitcher(
                mode = mode,
                onSelect = onModeChange,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun ItemMoreLandscapeSheetBody(
    controller: ItemMoreSheetController,
    extensionPackageId: String?,
    mode: MoreSheetMode,
    onModeChange: (MoreSheetMode) -> Unit,
    openCurrentTarget: (() -> Unit)?,
    spatialSizeSpec: FiniteAnimationSpec<IntSize>,
    onNavigateMedia: (MediaItem) -> Unit,
    onInvokeNativeAction: (NativeItemAction) -> Unit,
    onShareLink: (title: String?, url: String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val rightHorizontalPadding = PaddingValues(end = SheetHorizontalPadding)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ItemMoreSheetLandscapeHeader(
            controller = controller,
            extensionPackageId = extensionPackageId,
            onOpenTarget = openCurrentTarget,
            modifier = Modifier
                .weight(0.35f)
                .verticalScroll(rememberScrollState()),
        )
        Column(
            modifier = Modifier
                .weight(0.65f)
                .padding(top = 16.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = SheetHorizontalPadding - 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ItemMoreModeSwitcher(
                    mode = mode,
                    onSelect = onModeChange,
                    horizontalPadding = 0.dp,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
                ItemMoreSheetCloseButton(
                    onClose = onDismiss,
                    size = 40.dp,
                    iconSize = 22.dp,
                )
            }
            ItemMoreAnimatedTabBody(
                controller = controller,
                extensionPackageId = extensionPackageId,
                mode = mode,
                spatialSizeSpec = spatialSizeSpec,
                scrollable = true,
                horizontalPadding = rightHorizontalPadding,
                onNavigateMedia = onNavigateMedia,
                onInvokeNativeAction = onInvokeNativeAction,
                onShareLink = onShareLink,
                onLinkClick = onLinkClick,
                onDismiss = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun ItemMoreAnimatedTabBody(
    controller: ItemMoreSheetController,
    extensionPackageId: String?,
    mode: MoreSheetMode,
    spatialSizeSpec: FiniteAnimationSpec<IntSize>,
    scrollable: Boolean,
    horizontalPadding: PaddingValues,
    onNavigateMedia: (MediaItem) -> Unit,
    onInvokeNativeAction: (NativeItemAction) -> Unit,
    onShareLink: (title: String?, url: String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
) {
    AnimatedContent(
        targetState = mode,
        modifier = modifier,
        transitionSpec = {
            transitionSpec using SizeTransform(clip = true) { _, _ -> spatialSizeSpec }
        },
        label = "ItemMoreSheetTab",
    ) { activeMode ->
        when (activeMode) {
            MoreSheetMode.Options -> ItemMoreOptionsTab(
                controller = controller,
                extensionPackageId = extensionPackageId,
                scrollable = scrollable,
                horizontalPadding = horizontalPadding,
                onNavigateMedia = onNavigateMedia,
                onInvokeNativeAction = onInvokeNativeAction,
                onShareLink = onShareLink,
                onDismiss = onDismiss,
            )
            MoreSheetMode.Details -> ItemMoreDetailsSection(
                controller = controller,
                extensionPackageId = extensionPackageId,
                onNavigateMedia = onNavigateMedia,
                onLinkClick = onLinkClick,
                scrollable = scrollable,
                horizontalPadding = horizontalPadding,
            )
        }
    }
}

@Composable
private fun ItemMoreOptionsTab(
    controller: ItemMoreSheetController,
    extensionPackageId: String?,
    scrollable: Boolean,
    horizontalPadding: PaddingValues,
    onNavigateMedia: (MediaItem) -> Unit,
    onInvokeNativeAction: (NativeItemAction) -> Unit,
    onShareLink: (title: String?, url: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val latestOnNavigateMedia by rememberUpdatedState(onNavigateMedia)
    val latestOnInvokeNativeAction by rememberUpdatedState(onInvokeNativeAction)
    val latestOnShareLink by rememberUpdatedState(onShareLink)
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    val currentTarget = controller.currentTarget
    val capabilities = controller.capabilities
    val pendingActions = controller.pendingActions
    val pendingQueueOp = controller.pendingQueueOp
    val pendingCustomActionId = controller.pendingCustomActionId
    val matchingNativeActions = controller.matchingNativeItemActions
    val matchingCustomActions = controller.matchingCustomActions
    val isCurrentlyPlaying = controller.isCurrentlyPlaying
    val isLiked = controller.isLiked
    val isSaved = controller.isSaved
    val isFollowing = controller.isFollowing
    val isHidden = controller.isHidden

    val mediaItem = (currentTarget as? MoreSheetTarget.Media)?.item
    val playabilityNote = if (mediaItem is Track && mediaItem.playability != Playability.Playable) {
        playabilityReason(mediaItem.playability)
    } else {
        null
    }
    val heroAction = resolveHeroAction(capabilities)
    val contextChips = remember(
        controller,
        currentTarget,
        capabilities.supportsHide,
        matchingNativeActions,
        matchingCustomActions,
        pendingCustomActionId,
        isHidden,
        pendingActions,
    ) {
        buildContextChips(
            controller = controller,
            onNavigateMedia = { latestOnNavigateMedia(it) },
            onInvokeNativeAction = { latestOnInvokeNativeAction(it) },
            onDismiss = { latestOnDismiss() },
        )
    }
    val secondaryButtons = remember(
        controller,
        capabilities,
        heroAction,
        pendingQueueOp,
        pendingActions,
    ) {
        buildSecondaryDeckButtons(
            controller = controller,
            heroAction = heroAction,
            onDismiss = { latestOnDismiss() },
        )
    }
    val primaryCount = countPrimaryDeckButtons(capabilities, heroAction)
    val primaryRowHeight = if (primaryCount >= 5) SheetCompactPrimaryRowHeight else SheetPrimaryRowHeight
    val primaryButtons = remember(
        controller,
        capabilities,
        heroAction,
        primaryRowHeight,
        pendingQueueOp,
        pendingActions,
        isCurrentlyPlaying,
        isLiked,
        isFollowing,
        isSaved,
    ) {
        buildPrimaryDeckButtons(
            controller = controller,
            heroAction = heroAction,
            rowHeight = primaryRowHeight,
            onShareLink = { title, url -> latestOnShareLink(title, url) },
            onDismiss = { latestOnDismiss() },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(top = 2.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (playabilityNote != null) {
            SheetPlayabilityBanner(
                reason = playabilityNote,
                modifier = Modifier.padding(horizontalPadding),
            )
        }
        if (contextChips.isNotEmpty()) {
            SheetContextChipsSection(
                chips = contextChips,
                extensionPackageId = extensionPackageId,
                horizontalPadding = horizontalPadding,
            )
        }
        SheetThumbActionDeck(
            secondaryButtons = secondaryButtons,
            primaryButtons = primaryButtons,
            primaryRowHeight = primaryRowHeight,
            horizontalPadding = horizontalPadding,
        )
    }
}

private enum class SheetHeroAction {
    Play,
    Radio,
    None,
}

private fun resolveHeroAction(caps: ItemMoreCapabilities): SheetHeroAction = when {
    caps.supportsPlay -> SheetHeroAction.Play
    caps.supportsRadio -> SheetHeroAction.Radio
    else -> SheetHeroAction.None
}

private fun buildContextChips(
    controller: ItemMoreSheetController,
    onNavigateMedia: (MediaItem) -> Unit,
    onInvokeNativeAction: (NativeItemAction) -> Unit,
    onDismiss: () -> Unit,
): List<SheetContextChipSpec> = buildList {
    val target = controller.currentTarget
    val mediaItem = (target as? MoreSheetTarget.Media)?.item
    if (mediaItem != null) {
        val artists = when (mediaItem) {
            is Track -> mediaItem.artists
            is MediaList -> mediaItem.artists
            else -> emptyList()
        }
        artists.forEachIndexed { idx, artist ->
            add(
                SheetContextChipSpec(
                    id = "artist:${artist.id}:$idx",
                    label = artist.name,
                    leadingImage = artist.cover,
                    leadingImageCircular = true,
                    leadingImageFallback = Res.drawable.ic_artist,
                    coverOnly = true,
                    onClick = { onNavigateMedia(artist) },
                ),
            )
        }
        if (mediaItem is Track) {
            mediaItem.album?.let { album ->
                add(
                    SheetContextChipSpec(
                        id = "album:${album.id}",
                        label = album.title,
                        leadingImage = album.cover,
                        leadingImageCircular = false,
                        leadingImageFallback = Res.drawable.ic_album,
                        coverOnly = true,
                        onClick = { onNavigateMedia(album) },
                    ),
                )
            }
        }
    }

    controller.matchingNativeItemActions.forEach { action ->
        val iconRes = when (action.icon) {
            NativeActionIcon.OpenExternal -> Res.drawable.ic_open_in_new
            NativeActionIcon.Refresh -> Res.drawable.ic_refresh
            NativeActionIcon.Extension -> Res.drawable.ic_extension
        }
        add(
            SheetContextChipSpec(
                id = "native:${action.id}",
                label = action.label,
                icon = iconRes,
                pillShape = action.pillShape,
                onClick = { onInvokeNativeAction(action) },
            ),
        )
    }

    controller.matchingCustomActions.forEach { spec ->
        add(
            SheetContextChipSpec(
                id = "custom:${spec.id}",
                label = spec.label,
                icon = Res.drawable.ic_extension,
                pillShape = false,
                loading = controller.pendingCustomActionId == spec.id,
                onClick = { controller.invokeCustomAction(spec, onDismiss = onDismiss) },
            ),
        )
    }

    if (controller.capabilities.supportsHide) {
        val hidden = controller.isHidden == true
        add(
            SheetContextChipSpec(
                id = "hide",
                label = if (hidden) "Unhide" else "Hide",
                icon = if (hidden) Res.drawable.ic_visibility else Res.drawable.ic_visibility_off,
                pillShape = true,
                destructive = hidden,
                active = hidden,
                loading = ItemAction.Hide in controller.pendingActions,
                onClick = controller::toggleHide,
            ),
        )
    }
}

private fun buildSecondaryDeckButtons(
    controller: ItemMoreSheetController,
    heroAction: SheetHeroAction,
    onDismiss: () -> Unit,
): List<ExpressiveDeckButtonSpec> {
    val caps = controller.capabilities
    val op = controller.pendingQueueOp
    val pending = controller.pendingActions
    val includeRadio = caps.supportsRadio && heroAction != SheetHeroAction.Radio
    val totalCount = (if (caps.supportsQueue) 2 else 0) + (if (includeRadio) 1 else 0)

    return buildList {
        if (caps.supportsQueue) {
            add(
                ExpressiveDeckButtonSpec(
                    id = "play_next",
                    icon = Res.drawable.ic_playlist_play,
                    contentDescription = "Play next",
                    label = "Next",
                    role = ExpressiveButtonRole.SecondaryTranslucent,
                    pressedRole = ExpressiveButtonRole.Secondary,
                    weight = 1f,
                    loading = op == SheetQueueOp.PlayNext,
                    onClick = { controller.enqueue(next = true, onDismiss = onDismiss) },
                ),
            )
            add(
                ExpressiveDeckButtonSpec(
                    id = "add_to_queue",
                    icon = Res.drawable.ic_playlist_add,
                    contentDescription = "Add to queue",
                    label = "Queue",
                    role = ExpressiveButtonRole.SecondaryTranslucent,
                    pressedRole = ExpressiveButtonRole.Secondary,
                    weight = 1f,
                    loading = op == SheetQueueOp.AddToQueue,
                    onClick = { controller.enqueue(next = false, onDismiss = onDismiss) },
                ),
            )
        }
        if (includeRadio) {
            val iconOnly = totalCount >= 2
            add(
                ExpressiveDeckButtonSpec(
                    id = "radio",
                    icon = Res.drawable.ic_sensors,
                    contentDescription = "Start radio",
                    label = if (iconOnly) null else "Radio",
                    role = if (iconOnly) ExpressiveButtonRole.RadioTonal else ExpressiveButtonRole.TertiaryContainer,
                    pressedRole = ExpressiveButtonRole.Tertiary,
                    restPolygon = if (iconOnly) MaterialShapes.SoftBurst else null,
                    pressedPolygon = if (iconOnly) MaterialShapes.Circle else null,
                    weight = if (iconOnly) null else 1f,
                    fixedWidth = if (iconOnly) SheetSecondaryRowHeight else null,
                    loading = ItemAction.Radio in pending,
                    onClick = { controller.startRadio(onDismiss = onDismiss) },
                ),
            )
        }
    }
}

private fun countPrimaryDeckButtons(
    caps: ItemMoreCapabilities,
    heroAction: SheetHeroAction,
): Int = (if (caps.supportsShuffle) 1 else 0) +
    (if (heroAction != SheetHeroAction.None) 1 else 0) +
    (if (caps.supportsLike) 1 else 0) +
    (if (caps.supportsFollow) 1 else 0) +
    (if (caps.supportsSave) 1 else 0) +
    (if (caps.supportsShare) 1 else 0)

private fun buildPrimaryDeckButtons(
    controller: ItemMoreSheetController,
    heroAction: SheetHeroAction,
    rowHeight: Dp,
    onShareLink: (title: String?, url: String) -> Unit,
    onDismiss: () -> Unit,
): List<ExpressiveDeckButtonSpec> {
    val caps = controller.capabilities
    val pending = controller.pendingActions
    val op = controller.pendingQueueOp
    val hasFollowPill = caps.supportsFollow &&
        !caps.supportsLike &&
        !caps.supportsSave &&
        !caps.supportsShuffle
    val heroWeight = if (hasFollowPill) 1.0f else 1.4f

    return buildList {
        if (caps.supportsShuffle) {
            val iconOnly = heroAction != SheetHeroAction.None ||
                caps.supportsLike ||
                caps.supportsFollow ||
                caps.supportsSave ||
                caps.supportsShare
            add(
                ExpressiveDeckButtonSpec(
                    id = "shuffle",
                    icon = Res.drawable.ic_shuffle,
                    contentDescription = "Shuffle",
                    label = if (iconOnly) null else "Shuffle",
                    role = ExpressiveButtonRole.SecondaryContainer,
                    restPolygon = if (iconOnly) MaterialShapes.Circle else null,
                    pressedPolygon = if (iconOnly) MaterialShapes.Square else null,
                    weight = if (iconOnly) null else 1f,
                    fixedWidth = if (iconOnly) rowHeight else null,
                    loading = op == SheetQueueOp.Shuffle,
                    onClick = { controller.play(shuffle = true, onDismiss = onDismiss) },
                ),
            )
        }

        when (heroAction) {
            SheetHeroAction.Play -> add(
                ExpressiveDeckButtonSpec(
                    id = "play",
                    icon = if (controller.isCurrentlyPlaying) Res.drawable.ic_graphic_eq else Res.drawable.ic_play_arrow,
                    contentDescription = if (controller.isCurrentlyPlaying) "Playing" else "Play",
                    label = if (controller.isCurrentlyPlaying) "Playing" else "Play",
                    role = ExpressiveButtonRole.Primary,
                    weight = heroWeight,
                    loading = op == SheetQueueOp.Play,
                    onClick = { controller.play(shuffle = false, onDismiss = onDismiss) },
                ),
            )
            SheetHeroAction.Radio -> add(
                ExpressiveDeckButtonSpec(
                    id = "radio_hero",
                    icon = Res.drawable.ic_sensors,
                    contentDescription = "Start radio",
                    label = "Radio",
                    role = ExpressiveButtonRole.TertiaryContainer,
                    pressedRole = ExpressiveButtonRole.Tertiary,
                    weight = heroWeight,
                    loading = ItemAction.Radio in pending,
                    onClick = { controller.startRadio(onDismiss = onDismiss) },
                ),
            )
            SheetHeroAction.None -> Unit
        }

        if (caps.supportsLike) {
            val liked = controller.isLiked == true
            add(
                ExpressiveDeckButtonSpec(
                    id = "like",
                    icon = if (liked) Res.drawable.ic_favorite_filled else Res.drawable.ic_favorite,
                    contentDescription = if (liked) "Unlike" else "Like",
                    role = if (liked) ExpressiveButtonRole.Favorite else ExpressiveButtonRole.Neutral,
                    pressedRole = ExpressiveButtonRole.Favorite,
                    restPolygon = MaterialShapes.Circle,
                    pressedPolygon = MaterialShapes.Square,
                    checkedPolygon = MaterialShapes.Clover4Leaf,
                    fixedWidth = rowHeight,
                    checked = liked,
                    loading = ItemAction.Like in pending,
                    onClick = controller::toggleLike,
                ),
            )
        }

        if (caps.supportsFollow) {
            val following = controller.isFollowing == true
            val compactFollow = !hasFollowPill
            add(
                ExpressiveDeckButtonSpec(
                    id = "follow",
                    icon = if (following) Res.drawable.ic_check else Res.drawable.ic_add,
                    contentDescription = if (following) "Unfollow" else "Follow",
                    label = if (compactFollow) null else if (following) "Following" else "Follow",
                    role = when {
                        following -> ExpressiveButtonRole.SecondaryContainer
                        !compactFollow && heroAction == SheetHeroAction.None -> ExpressiveButtonRole.Primary
                        else -> ExpressiveButtonRole.Neutral
                    },
                    pressedRole = if (compactFollow) ExpressiveButtonRole.Secondary else null,
                    restPolygon = if (compactFollow) MaterialShapes.Circle else null,
                    pressedPolygon = if (compactFollow) MaterialShapes.Square else null,
                    checkedPolygon = if (compactFollow) MaterialShapes.Cookie6Sided else null,
                    weight = if (compactFollow) null else 1.35f,
                    fixedWidth = if (compactFollow) rowHeight else null,
                    checked = following,
                    loading = ItemAction.Follow in pending,
                    onClick = controller::toggleFollow,
                ),
            )
        }

        if (caps.supportsSave) {
            val saved = controller.isSaved == true
            val stretchSave = !caps.supportsLike &&
                !caps.supportsFollow &&
                !caps.supportsShuffle &&
                heroAction == SheetHeroAction.None
            add(
                ExpressiveDeckButtonSpec(
                    id = "save",
                    icon = if (saved) Res.drawable.ic_bookmark_filled else Res.drawable.ic_bookmark_outline,
                    contentDescription = if (saved) "Remove from library" else "Save to library",
                    label = if (stretchSave) {
                        if (saved) "Saved" else "Save"
                    } else {
                        null
                    },
                    role = if (saved) ExpressiveButtonRole.PrimaryContainer else ExpressiveButtonRole.Neutral,
                    pressedRole = if (stretchSave) null else ExpressiveButtonRole.Primary,
                    restPolygon = if (stretchSave) null else MaterialShapes.Circle,
                    pressedPolygon = if (stretchSave) null else MaterialShapes.Square,
                    checkedPolygon = if (stretchSave) null else MaterialShapes.Cookie4Sided,
                    fixedWidth = if (stretchSave) null else rowHeight,
                    weight = if (stretchSave) 1f else null,
                    checked = saved,
                    loading = ItemAction.Save in pending,
                    onClick = controller::toggleSave,
                ),
            )
        }

        if (caps.supportsShare) {
            val stretchShare = heroAction == SheetHeroAction.None &&
                !caps.supportsShuffle &&
                !caps.supportsLike &&
                !caps.supportsFollow &&
                !caps.supportsSave
            add(
                ExpressiveDeckButtonSpec(
                    id = "share",
                    icon = Res.drawable.ic_share,
                    contentDescription = "Share",
                    label = if (stretchShare) "Share" else null,
                    role = ExpressiveButtonRole.Neutral,
                    pressedRole = ExpressiveButtonRole.Secondary,
                    restPolygon = if (stretchShare) null else MaterialShapes.Circle,
                    pressedPolygon = if (stretchShare) null else MaterialShapes.Square,
                    weight = if (stretchShare) 1f else null,
                    fixedWidth = if (stretchShare) null else rowHeight,
                    loading = ItemAction.Share in pending,
                    onClick = { controller.share(onUrl = onShareLink, onDismiss = onDismiss) },
                ),
            )
        }
    }
}

private fun openPrimaryTarget(
    controller: ItemMoreSheetController,
    onNavigateMedia: (MediaItem) -> Unit,
    onNavigateFeed: (
        ref: FeedRef,
        title: String,
        subtitle: String?,
        accentImage: ImageSource?,
        accentHexColor: String?,
        accentSeedKey: String?,
    ) -> Unit,
) {
    when (val t = controller.currentTarget) {
        is MoreSheetTarget.Media -> onNavigateMedia(t.item)
        is MoreSheetTarget.Category -> t.category.feed?.let { ref ->
            onNavigateFeed(
                ref,
                t.category.title,
                t.category.subtitle,
                t.category.image ?: ref.cover,
                t.category.backgroundColor,
                "${t.category.id}:${t.category.title}",
            )
        }
        is MoreSheetTarget.Feed -> onNavigateFeed(
            t.ref,
            controller.displayTitle,
            controller.displaySubtitle,
            t.accentImage ?: t.ref.cover,
            t.accentHexColor,
            t.accentSeedKey,
        )
    }
}

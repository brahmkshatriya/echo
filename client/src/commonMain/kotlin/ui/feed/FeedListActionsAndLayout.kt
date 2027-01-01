package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.extensions.SeededTrackPage
import dev.brahmkshatriya.echo.app.playback.QueueSource
import dev.brahmkshatriya.echo.app.ui.BlockDesktopUnmountEffect
import dev.brahmkshatriya.echo.app.ui.ExtensionDetail
import dev.brahmkshatriya.echo.app.ui.Feed
import dev.brahmkshatriya.echo.app.ui.LocalDesktopUnmountGuard
import dev.brahmkshatriya.echo.app.ui.Media
import dev.brahmkshatriya.echo.app.ui.withUnmountBlockedOrRun
import dev.brahmkshatriya.echo.app.ui.components.CompactListHeaders
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshBox
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshDefaults
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshState
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneTransitionTargetWidthPx
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.navigateFrom
import dev.brahmkshatriya.echo.app.ui.components.rememberCompactListHeaders
import dev.brahmkshatriya.echo.app.ui.components.reportErrorOrFallback
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.app.ui.errors.ErrorDetailsRequest
import dev.brahmkshatriya.echo.app.ui.errors.LocalAppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.LocalOpenErrorDetails
import dev.brahmkshatriya.echo.app.ui.errors.ensureSharedErrorMetadata
import dev.brahmkshatriya.echo.app.ui.errors.formatExtensionSubtitle
import dev.brahmkshatriya.echo.app.ui.extensions.LocalExtensionAuthController
import dev.brahmkshatriya.echo.app.ui.isSameAppDestination
import dev.brahmkshatriya.echo.models.CardColor
import dev.brahmkshatriya.echo.models.CategoryStyle
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaCardStyle
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal const val FEED_HEADER_CONTENT_TYPE = "feed-header"
internal val FeedCardHorizontalPadding: Dp = MaterialGroupDefaults.HorizontalPadding
internal val FeedCardCornerRadius: Dp = MaterialGroupDefaults.OuterRadius
internal val FeedGroupEndSpacerHeight: Dp = 4.dp
internal val WideMediaGridGap: Dp = 8.dp
internal val WideVideoGridGap: Dp = 12.dp
internal val SectionGridGap: Dp = 8.dp
internal val TileGridGap: Dp = 6.dp
private val WideDesktopBreakpoint: Dp = 600.dp
private val WideTrackTableBreakpoint: Dp = 720.dp
private val SquareGridMinCellWidth: Dp = 136.dp
private val TileGridMinCellWidth: Dp = 104.dp
private val PortraitGridMinCellWidth: Dp = 152.dp
private val WideGridMinCellWidth: Dp = 280.dp
private val RichGridMinCellWidth: Dp = 340.dp
private val RowGridMinCellWidth: Dp = 160.dp
private val CategoryGridMinCellWidth: Dp = 148.dp
private val CategoryWideTileMinCellWidth: Dp = 260.dp
private val CategoryChipGridMinCellWidth: Dp = 112.dp

/**
 * Applies `Scaffold` top inset and bottom safe-drawing + extra padding in the layout phase
 * so collapsing/expanding top bars or animating miniplayer insets never recompose the feed body.
 */
internal fun Modifier.feedScaffoldBodyPadding(
    innerPadding: PaddingValues,
    bottomInsets: WindowInsets,
    extraTop: () -> Dp = { 0.dp },
    extraBottom: Dp = 8.dp,
): Modifier = layout { measurable, constraints ->
    val topPx = (innerPadding.calculateTopPadding() + extraTop()).roundToPx().coerceAtLeast(0)
    val bottomPx = (bottomInsets.getBottom(this) + extraBottom.roundToPx()).coerceAtLeast(0)
    val verticalPad = topPx + bottomPx
    val childConstraints = constraints.offset(vertical = -verticalPad)
    val placeable = measurable.measure(childConstraints)
    val width = constraints.constrainWidth(placeable.width)
    val height = constraints.constrainHeight(placeable.height + verticalPad)
    layout(width, height) {
        placeable.placeRelative(0, topPx)
    }
}

internal enum class FeedPlaybackStartMode {
    Play,
    Shuffle,
    Media,
}

internal class FeedPlaybackStartState {
    var activeJob: Job? = null
    var generation: Long = 0L
    var activeMode by mutableStateOf<FeedPlaybackStartMode?>(null)

    val isBusy: Boolean get() = activeMode != null
    val isStartingPlay: Boolean get() = activeMode == FeedPlaybackStartMode.Play
    val isStartingShuffle: Boolean get() = activeMode == FeedPlaybackStartMode.Shuffle
}

@Immutable
internal data class FeedActions(
    val onItemClick: (
        item: MediaItem,
        queueTracks: List<Track>?,
        trackIndex: Int?,
        queueTitle: String?,
        shelfMore: FeedRef?,
        sourceOverride: QueueSource?,
    ) -> Unit,
    val onOpenMedia: (item: MediaItem) -> Unit,
    val onInlinePlay: (item: MediaItem) -> Unit,
    val onPlayTracks: (
        tracks: List<Track>,
        startIndex: Int,
        title: String,
        shuffle: Boolean,
        shelfMore: FeedRef?,
    ) -> Unit,
    val onPlayFeedTracks: (feed: FeedRef, title: String, shuffle: Boolean, activeQuery: FeedQuery?) -> Unit,
    val onPlaySeededTracks: (seed: SeededTrackPage, title: String, shuffle: Boolean) -> Unit = { _, _, _ -> },
    val onOpenMore: (target: MoreSheetTarget) -> Unit,
    val onOpenFeed: (
        ref: FeedRef,
        title: String,
        subtitle: String?,
        accentImage: ImageSource?,
        accentHexColor: String?,
        accentSeedKey: String?,
    ) -> Unit,
    val onOpenLogin: () -> Unit,
    val onOpenPermissions: () -> Unit,
    val onViewError: (title: String, details: String) -> Unit,
    val isStartingPlay: () -> Boolean = { false },
    val isStartingShuffle: () -> Boolean = { false },
) {
    fun onItemMore(item: MediaItem) = onOpenMore(MoreSheetTarget.Media(item))

    fun onCategoryMore(category: FeedItem.Category) = onOpenMore(MoreSheetTarget.Category(category))

    fun openCategory(category: FeedItem.Category) {
        val feedRef = category.feed ?: return
        val accentHex = (category.backgroundColor as? CardColor.Custom)?.hex
        val accentSeed = if (category.backgroundColor is CardColor.Auto) {
            "${category.id}:${category.title}"
        } else {
            null
        }
        onOpenFeed(
            feedRef,
            category.title,
            category.subtitle,
            category.image?.source,
            accentHex,
            accentSeed,
        )
    }

    fun openFeed(
        ref: FeedRef,
        title: String = ref.title.orEmpty(),
        subtitle: String? = ref.subtitle,
    ) = onOpenFeed(ref, title, subtitle, null, null, null)

    fun onFeedMore(
        ref: FeedRef,
        title: String = ref.title.orEmpty(),
        subtitle: String? = ref.subtitle,
        accentImage: ImageSource? = ref.cover,
        accentHexColor: String? = null,
        accentSeedKey: String? = null,
    ) = onOpenMore(
        MoreSheetTarget.Feed(
            ref = ref,
            title = title,
            subtitle = subtitle,
            accentImage = accentImage,
            accentHexColor = accentHexColor,
            accentSeedKey = accentSeedKey,
        ),
    )

    fun clickItem(
        item: MediaItem,
        queueTracks: List<Track>? = null,
        trackIndex: Int? = null,
        queueTitle: String? = null,
        shelfMore: FeedRef? = null,
        sourceOverride: QueueSource? = null,
    ) = onItemClick(item, queueTracks, trackIndex, queueTitle, shelfMore, sourceOverride)

    fun playTracks(
        tracks: List<Track>,
        startIndex: Int,
        title: String,
        shuffle: Boolean,
        shelfMore: FeedRef? = null,
    ) = onPlayTracks(tracks, startIndex, title, shuffle, shelfMore)
}

internal fun playFeedSectionTracks(
    state: FeedUiState,
    title: String,
    shuffle: Boolean,
    actions: FeedActions,
    controller: FeedController? = null,
) {
    val custom = state.buttons.customTracks
    if (custom != null) {
        actions.onPlayFeedTracks(custom, title, shuffle, state.activeCustomQuery)
        return
    }
    if (controller != null && state.nextCursor != null) {
        actions.onPlaySeededTracks(controller.createTrackPaginationSeed(), title, shuffle)
        return
    }
    val tracks = state.extractedTracks
    if (tracks.isNotEmpty()) {
        actions.playTracks(tracks, 0, title, shuffle)
    }
}

internal class FeedListLayoutContext(
    val listState: LazyListState,
    val headerPinning: CompactListHeaders?,
    cardColors: CardColors,
    density: Density,
    val pullToRefreshState: EchoPullToRefreshState? = null,
    val hasLeadingPullToRefreshItem: Boolean = true,
    initialViewportWidthPx: Int = 0,
) {
    var cardColors: CardColors by mutableStateOf(cardColors)
        internal set

    private val entranceTrackers = HashMap<Any, FeedItemEntranceTracker>()
    private val tabsTransitionStates = HashMap<Any, FeedTabsTransitionState>()

    fun entranceTracker(scopeKey: Any): FeedItemEntranceTracker =
        entranceTrackers.getOrPut(scopeKey) { FeedItemEntranceTracker() }

    fun tabsTransitionState(slotKey: Any): FeedTabsTransitionState =
        tabsTransitionStates.getOrPut(slotKey) { FeedTabsTransitionState() }

    val layoutConfigKey: Any
        get() = FeedLayoutConfigKey(
            isWideDesktopWidth = isWideDesktopWidth,
            useWideTrackTable = useWideTrackTable,
            squareGridColumns = squareGridColumns,
            tileGridColumns = tileGridColumns,
            portraitGridColumns = portraitGridColumns,
            wideGridColumns = wideGridColumns,
            richGridColumns = richGridColumns,
            rowGridColumns = rowGridColumns,
            categoryGridColumns = categoryGridColumns,
            categoryWideTileGridColumns = categoryWideTileGridColumns,
            categoryChipGridColumns = categoryChipGridColumns,
        )

    val pinHeaders: Boolean get() = headerPinning?.pinned ?: true
    val headerOffset: ((LazyListItemInfo) -> Int)?
        get() {
            val pinning = headerPinning ?: return null
            return pinning::offset
        }

    /** Latest `LazyColumn` viewport height captured synchronously before its items measure. */
    var viewportHeightPx: Int by mutableIntStateOf(0)
        internal set

    private val wideDesktopThresholdPx = with(density) { WideDesktopBreakpoint.roundToPx() }
    private val wideTrackTableThresholdPx = with(density) { WideTrackTableBreakpoint.roundToPx() }
    private val squareMinCellPx = with(density) { SquareGridMinCellWidth.roundToPx() }
    private val tileMinCellPx = with(density) { TileGridMinCellWidth.roundToPx() }
    private val portraitMinCellPx = with(density) { PortraitGridMinCellWidth.roundToPx() }
    private val wideMinCellPx = with(density) { WideGridMinCellWidth.roundToPx() }
    private val richMinCellPx = with(density) { RichGridMinCellWidth.roundToPx() }
    private val rowMinCellPx = with(density) { RowGridMinCellWidth.roundToPx() }
    private val categoryMinCellPx = with(density) { CategoryGridMinCellWidth.roundToPx() }
    private val categoryWideTileMinCellPx = with(density) { CategoryWideTileMinCellWidth.roundToPx() }
    private val categoryChipMinCellPx = with(density) { CategoryChipGridMinCellWidth.roundToPx() }
    private val mediaGridGapPx = with(density) { WideMediaGridGap.roundToPx() }
    private val videoGridGapPx = with(density) { WideVideoGridGap.roundToPx() }
    private val tileGridGapPx = with(density) { TileGridGap.roundToPx() }
    private val sectionGridGapPx = with(density) { SectionGridGap.roundToPx() }
    private val gridOuterPadPx = with(density) { (FeedCardHorizontalPadding * 2 + 24.dp).roundToPx() }
    private val sectionGridOuterPadPx = with(density) { (FeedCardHorizontalPadding * 2 + 16.dp).roundToPx() }
    private var lastViewportWidthPx: Int = initialViewportWidthPx
    private var transitionTargetWidthPx: Int = 0

    /** Responsive column counts updated only at discrete width breakpoints (zero snapshot writes per pixel). */
    var isWideDesktopWidth: Boolean by mutableStateOf(initialViewportWidthPx >= wideDesktopThresholdPx)
        private set

    var useWideTrackTable: Boolean by mutableStateOf(initialViewportWidthPx >= wideTrackTableThresholdPx)
        private set

    var squareGridColumns: Int by mutableIntStateOf(computeSquareColumns(initialViewportWidthPx))
        private set

    var tileGridColumns: Int by mutableIntStateOf(computeTileColumns(initialViewportWidthPx))
        private set

    var portraitGridColumns: Int by mutableIntStateOf(computePortraitColumns(initialViewportWidthPx))
        private set

    var wideGridColumns: Int by mutableIntStateOf(computeWideColumns(initialViewportWidthPx))
        private set

    var richGridColumns: Int by mutableIntStateOf(computeRichColumns(initialViewportWidthPx))
        private set

    var rowGridColumns: Int by mutableIntStateOf(computeRowColumns(initialViewportWidthPx))
        private set

    var categoryGridColumns: Int by mutableIntStateOf(computeCategoryColumns(initialViewportWidthPx))
        private set

    var categoryWideTileGridColumns: Int by mutableIntStateOf(computeCategoryWideTileColumns(initialViewportWidthPx))
        private set

    var categoryChipGridColumns: Int by mutableIntStateOf(computeCategoryChipColumns(initialViewportWidthPx))
        private set

    fun gridColumnsFor(style: MediaCardStyle): Int = when (style) {
        MediaCardStyle.Row -> rowGridColumns
        MediaCardStyle.Square, MediaCardStyle.Auto -> squareGridColumns
        MediaCardStyle.Tile -> tileGridColumns
        MediaCardStyle.Portrait -> portraitGridColumns
        MediaCardStyle.Wide -> wideGridColumns
        MediaCardStyle.Rich -> richGridColumns
    }

    fun categoryGridColumnsFor(
        style: CategoryStyle,
        wide: Boolean = false,
    ): Int = when {
        style == CategoryStyle.Chip -> categoryChipGridColumns
        wide -> categoryWideTileGridColumns
        else -> categoryGridColumns
    }

    /**
     * Locks grid column counts to [targetWidthPx] while a multi-pane transition is animating,
     * preventing multiple mid-spring `LazyColumn` grid teardowns; pass `0` once settled.
     */
    fun updateTransitionTargetWidth(targetWidthPx: Int) {
        if (transitionTargetWidthPx == targetWidthPx) return
        transitionTargetWidthPx = targetWidthPx
        val effectiveWidth = if (targetWidthPx > 0) targetWidthPx else lastViewportWidthPx
        if (effectiveWidth > 0) {
            applyColumnsForWidth(effectiveWidth)
        }
    }

    private fun computeSquareColumns(width: Int): Int = computeResponsiveColumns(
        viewportWidthPx = width,
        thresholdPx = 0,
        outerPadPx = gridOuterPadPx,
        minCellPx = squareMinCellPx,
        gapPx = mediaGridGapPx,
        maxColumns = 6,
        minColumnsWhenActive = 2,
    )

    private fun computeTileColumns(width: Int): Int = computeResponsiveColumns(
        viewportWidthPx = width,
        thresholdPx = 0,
        outerPadPx = gridOuterPadPx,
        minCellPx = tileMinCellPx,
        gapPx = tileGridGapPx,
        maxColumns = 6,
        minColumnsWhenActive = 3,
    )

    private fun computePortraitColumns(width: Int): Int = computeResponsiveColumns(
        viewportWidthPx = width,
        thresholdPx = 0,
        outerPadPx = gridOuterPadPx,
        minCellPx = portraitMinCellPx,
        gapPx = mediaGridGapPx,
        maxColumns = 5,
        minColumnsWhenActive = 2,
    )

    private fun computeWideColumns(width: Int): Int = computeResponsiveColumns(
        viewportWidthPx = width,
        thresholdPx = 0,
        outerPadPx = gridOuterPadPx,
        minCellPx = wideMinCellPx,
        gapPx = videoGridGapPx,
        maxColumns = 4,
        minColumnsWhenActive = 1,
    )

    private fun computeRichColumns(width: Int): Int = computeResponsiveColumns(
        viewportWidthPx = width,
        thresholdPx = 0,
        outerPadPx = gridOuterPadPx,
        minCellPx = richMinCellPx,
        gapPx = videoGridGapPx,
        maxColumns = 3,
        minColumnsWhenActive = 1,
    )

    private fun computeRowColumns(width: Int): Int = computeResponsiveColumns(
        viewportWidthPx = width,
        thresholdPx = 0,
        outerPadPx = sectionGridOuterPadPx,
        minCellPx = rowMinCellPx,
        gapPx = sectionGridGapPx,
        maxColumns = 4,
        minColumnsWhenActive = 2,
    )

    private fun computeCategoryColumns(width: Int): Int = computeResponsiveColumns(
        viewportWidthPx = width,
        thresholdPx = 0,
        outerPadPx = gridOuterPadPx,
        minCellPx = categoryMinCellPx,
        gapPx = mediaGridGapPx,
        maxColumns = 5,
        minColumnsWhenActive = 2,
    )

    private fun computeCategoryWideTileColumns(width: Int): Int = computeResponsiveColumns(
        viewportWidthPx = width,
        thresholdPx = 0,
        outerPadPx = gridOuterPadPx,
        minCellPx = categoryWideTileMinCellPx,
        gapPx = mediaGridGapPx,
        maxColumns = 4,
        minColumnsWhenActive = 1,
    )

    private fun computeCategoryChipColumns(width: Int): Int = computeResponsiveColumns(
        viewportWidthPx = width,
        thresholdPx = 0,
        outerPadPx = gridOuterPadPx,
        minCellPx = categoryChipMinCellPx,
        gapPx = mediaGridGapPx,
        maxColumns = 6,
        minColumnsWhenActive = 2,
    )

    private fun applyColumnsForWidth(width: Int) {
        val nextWideDesktop = width >= wideDesktopThresholdPx
        if (isWideDesktopWidth != nextWideDesktop) isWideDesktopWidth = nextWideDesktop
        val nextWideTrack = width >= wideTrackTableThresholdPx
        if (useWideTrackTable != nextWideTrack) useWideTrackTable = nextWideTrack
        val nextSquare = computeSquareColumns(width)
        if (squareGridColumns != nextSquare) squareGridColumns = nextSquare
        val nextTile = computeTileColumns(width)
        if (tileGridColumns != nextTile) tileGridColumns = nextTile
        val nextPortrait = computePortraitColumns(width)
        if (portraitGridColumns != nextPortrait) portraitGridColumns = nextPortrait
        val nextWide = computeWideColumns(width)
        if (wideGridColumns != nextWide) wideGridColumns = nextWide
        val nextRich = computeRichColumns(width)
        if (richGridColumns != nextRich) richGridColumns = nextRich
        val nextRow = computeRowColumns(width)
        if (rowGridColumns != nextRow) rowGridColumns = nextRow
        val nextCategory = computeCategoryColumns(width)
        if (categoryGridColumns != nextCategory) categoryGridColumns = nextCategory
        val nextWideCategory = computeCategoryWideTileColumns(width)
        if (categoryWideTileGridColumns != nextWideCategory) categoryWideTileGridColumns = nextWideCategory
        val nextChip = computeCategoryChipColumns(width)
        if (categoryChipGridColumns != nextChip) categoryChipGridColumns = nextChip
    }

    /** Modifier applied to the host `LazyColumn` to publish its viewport size outside measure. */
    val viewportTrackerModifier: Modifier = Modifier.onSizeChanged { size ->
        if (size.width > 0 && lastViewportWidthPx != size.width) {
            lastViewportWidthPx = size.width
            if (transitionTargetWidthPx <= 0) {
                applyColumnsForWidth(lastViewportWidthPx)
            }
        }
        if (size.height > 0 && viewportHeightPx != size.height) {
            viewportHeightPx = size.height
        }
    }
}

private data class FeedLayoutConfigKey(
    val isWideDesktopWidth: Boolean,
    val useWideTrackTable: Boolean,
    val squareGridColumns: Int,
    val tileGridColumns: Int,
    val portraitGridColumns: Int,
    val wideGridColumns: Int,
    val richGridColumns: Int,
    val rowGridColumns: Int,
    val categoryGridColumns: Int,
    val categoryWideTileGridColumns: Int,
    val categoryChipGridColumns: Int,
)

@Composable
internal fun rememberFeedListLayoutContext(
    listState: LazyListState,
    headerPinning: CompactListHeaders?,
    cardColors: CardColors,
    density: Density,
    pullToRefreshState: EchoPullToRefreshState? = null,
    hasLeadingPullToRefreshItem: Boolean = true,
    initialViewportWidthPx: Int = 0,
): FeedListLayoutContext {
    val layout = remember(listState, headerPinning, density, pullToRefreshState, hasLeadingPullToRefreshItem) {
        FeedListLayoutContext(
            listState = listState,
            headerPinning = headerPinning,
            cardColors = cardColors,
            density = density,
            pullToRefreshState = pullToRefreshState,
            hasLeadingPullToRefreshItem = hasLeadingPullToRefreshItem,
            initialViewportWidthPx = initialViewportWidthPx,
        )
    }
    SideEffect {
        if (layout.cardColors != cardColors) {
            layout.cardColors = cardColors
        }
    }
    return layout
}

internal fun computeResponsiveColumns(
    viewportWidthPx: Int,
    thresholdPx: Int,
    outerPadPx: Int,
    minCellPx: Int,
    gapPx: Int,
    maxColumns: Int,
    minColumnsWhenActive: Int = 2,
): Int {
    if (viewportWidthPx < thresholdPx) return 1
    val inner = (viewportWidthPx - outerPadPx).coerceAtLeast(1)
    return ((inner + gapPx) / (minCellPx + gapPx)).coerceIn(minColumnsWhenActive, maxColumns)
}

@Composable
internal fun rememberFeedActions(
    extensionId: String,
    queueTitleFallback: String,
    onOpenMoreSheet: (MoreSheetTarget) -> Unit,
    baseSource: QueueSource? = null,
    onBeforeNavigate: (() -> Unit)? = null,
): FeedActions {
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val extensionComponent = LocalExtensionComponent.current
    val authController = LocalExtensionAuthController.current
    val playbackBridge = LocalExtensionPlaybackBridge.current
    val snackbarHostState = LocalSnackbarHostState.current
    val errorReporter = LocalAppErrorReporter.current
    val openErrorDetails = LocalOpenErrorDetails.current
    val unmountGuard = LocalDesktopUnmountGuard.current
    val scope = rememberCoroutineScope()
    val playbackStartState = remember { FeedPlaybackStartState() }
    val latestOnOpenMoreSheet by rememberUpdatedState(onOpenMoreSheet)
    val latestOnBeforeNavigate by rememberUpdatedState(onBeforeNavigate)
    BlockDesktopUnmountEffect(blocked = playbackStartState.isBusy)

    return remember(
        extensionId,
        queueTitleFallback,
        baseSource,
        backStack,
        currentNavKey,
        extensionComponent,
        authController,
        playbackBridge,
        snackbarHostState,
        errorReporter,
        openErrorDetails,
        unmountGuard,
        playbackStartState,
    ) {
        fun openMedia(item: MediaItem) {
            latestOnBeforeNavigate?.invoke()
            val stack = backStack ?: return
            val target = Media(extensionId = extensionId, item = item, loaded = false)
            stack.navigateFrom(
                sourceKey = currentNavKey,
                target = target,
                isSameDestination = ::isSameAppDestination,
            )
        }

        fun openFeed(
            ref: FeedRef,
            title: String,
            subtitle: String?,
            accentImage: ImageSource?,
            accentHexColor: String?,
            accentSeedKey: String?,
        ) {
            latestOnBeforeNavigate?.invoke()
            val stack = backStack ?: return
            val resolvedTitle = ref.title?.takeIf { it.isNotBlank() } ?: title.ifBlank { "Feed" }
            val resolvedSubtitle = ref.subtitle?.takeIf { it.isNotBlank() }
                ?: subtitle?.takeIf { it.isNotBlank() }
            val target = Feed(
                extensionId = extensionId,
                ref = ref,
                title = resolvedTitle,
                subtitle = resolvedSubtitle,
                accentImage = accentImage,
                accentHexColor = accentHexColor,
                accentSeedKey = accentSeedKey,
            )
            stack.navigateFrom(
                sourceKey = currentNavKey,
                target = target,
                isSameDestination = ::isSameAppDestination,
            )
        }

        fun reportActionFailure(
            err: Throwable,
            fallback: String,
            subtitle: String?,
            retry: () -> Unit,
        ) {
            reportErrorOrFallback(
                errorReporter = errorReporter,
                onFallbackMessage = { msg ->
                    scope.launch {
                        snackbarHostState?.currentSnackbarData?.dismiss()
                        snackbarHostState?.showSnackbar(msg)
                    }
                },
                error = err,
                fallbackMessage = fallback,
                header = "Extension Error",
                extensionId = extensionId,
                subtitle = subtitle,
                onRetry = retry,
            )
        }

        fun launchPlaybackStart(
            mode: FeedPlaybackStartMode,
            fallback: String,
            subtitle: String?,
            retry: () -> Unit,
            action: suspend () -> Result<Unit>,
        ) {
            playbackStartState.activeJob?.cancel()
            val gen = ++playbackStartState.generation
            playbackStartState.activeMode = mode
            playbackStartState.activeJob = scope.launch {
                val err = try {
                    unmountGuard.withUnmountBlockedOrRun { action() }.exceptionOrNull()
                } finally {
                    if (playbackStartState.generation == gen) {
                        playbackStartState.activeJob = null
                        playbackStartState.activeMode = null
                    }
                }
                if (err != null) {
                    reportActionFailure(
                        err = err,
                        fallback = fallback,
                        subtitle = subtitle,
                        retry = retry,
                    )
                }
            }
        }

        fun playMedia(item: MediaItem) {
            launchPlaybackStart(
                mode = FeedPlaybackStartMode.Media,
                fallback = "Could not play '${item.title}'",
                subtitle = item.title,
                retry = { playMedia(item) },
            ) {
                playbackBridge.playMediaItem(extensionId, item)
            }
        }

        fun resolveSource(
            shelfTitle: String?,
            shelfMore: FeedRef?,
            trackFallback: Track? = null,
            sourceOverride: QueueSource? = null,
        ): QueueSource {
            if (sourceOverride != null) return sourceOverride
            val cleanShelfTitle = shelfTitle?.takeIf { it.isNotBlank() }
            if (shelfMore != null && baseSource !is QueueSource.Media) {
                return QueueSource.Feed(
                    extensionId = extensionId,
                    ref = shelfMore,
                    title = shelfMore.title?.takeIf { it.isNotBlank() }
                        ?: cleanShelfTitle
                        ?: queueTitleFallback.ifBlank { "Feed" },
                    subtitle = shelfMore.subtitle?.takeIf { it.isNotBlank() },
                )
            }
            return resolveFeedQueueSource(
                extensionId = extensionId,
                baseSource = baseSource,
                shelfTitle = cleanShelfTitle,
                queueTitleFallback = queueTitleFallback,
                trackFallback = trackFallback,
            )
        }

        fun handleTrackClick(
            track: Track,
            queueTracks: List<Track>?,
            trackIndex: Int?,
            queueTitle: String?,
            shelfMore: FeedRef?,
            sourceOverride: QueueSource?,
        ) {
            if (track.playability != Playability.Playable) {
                openMedia(track)
                return
            }
            val resolvedSource = resolveSource(
                shelfTitle = queueTitle,
                shelfMore = shelfMore,
                trackFallback = track,
                sourceOverride = sourceOverride,
            )
            if (!queueTracks.isNullOrEmpty() && trackIndex != null) {
                playbackBridge.playTracks(
                    extensionId = extensionId,
                    tracks = queueTracks,
                    startIndex = trackIndex,
                    queueTitle = resolvedSource.title,
                    source = resolvedSource,
                )
            } else {
                playbackBridge.playTrack(
                    extensionId = extensionId,
                    track = track,
                    queueTitle = resolvedSource.title,
                    source = resolvedSource,
                )
            }
        }

        fun handleItemClick(
            item: MediaItem,
            queueTracks: List<Track>?,
            trackIndex: Int?,
            queueTitle: String?,
            shelfMore: FeedRef?,
            sourceOverride: QueueSource?,
        ) {
            when (item) {
                is Track -> handleTrackClick(item, queueTracks, trackIndex, queueTitle, shelfMore, sourceOverride)
                is Radio -> playMedia(item)
                else -> openMedia(item)
            }
        }

        fun launchFeedTracks(
            feedRef: FeedRef,
            title: String,
            shuffle: Boolean,
            activeQuery: FeedQuery?,
        ) {
            val resolvedSource = resolveSource(shelfTitle = title, shelfMore = feedRef)
            val mode = if (shuffle) FeedPlaybackStartMode.Shuffle else FeedPlaybackStartMode.Play
            launchPlaybackStart(
                mode = mode,
                fallback = "Could not start playback",
                subtitle = title.takeIf { it.isNotBlank() },
                retry = { launchFeedTracks(feedRef, title, shuffle, activeQuery) },
            ) {
                playbackBridge.playFeedTracks(
                    extensionId = extensionId,
                    feed = feedRef,
                    queueTitle = title.ifBlank { queueTitleFallback },
                    shuffle = shuffle,
                    activeQuery = activeQuery,
                    source = resolvedSource,
                )
            }
        }

        fun launchSeededTracks(
            seed: SeededTrackPage,
            title: String,
            shuffle: Boolean,
        ) {
            val resolvedSource = resolveSource(shelfTitle = title, shelfMore = null)
            val mode = if (shuffle) FeedPlaybackStartMode.Shuffle else FeedPlaybackStartMode.Play
            launchPlaybackStart(
                mode = mode,
                fallback = "Could not start playback",
                subtitle = title.takeIf { it.isNotBlank() },
                retry = { launchSeededTracks(seed, title, shuffle) },
            ) {
                playbackBridge.playSeededTracks(
                    extensionId = extensionId,
                    seed = seed,
                    queueTitle = title.ifBlank { queueTitleFallback },
                    shuffle = shuffle,
                    source = resolvedSource,
                )
            }
        }

        FeedActions(
            onItemClick = ::handleItemClick,
            onOpenMedia = ::openMedia,
            onInlinePlay = ::playMedia,
            onPlayTracks = { tracks, startIndex, title, shuffle, shelfMore ->
                val resolvedSource = resolveSource(shelfTitle = title, shelfMore = shelfMore)
                playbackBridge.playTracks(
                    extensionId = extensionId,
                    tracks = tracks,
                    startIndex = startIndex,
                    queueTitle = resolvedSource.title,
                    shuffle = shuffle,
                    source = resolvedSource,
                )
            },
            onPlayFeedTracks = ::launchFeedTracks,
            onPlaySeededTracks = ::launchSeededTracks,
            onOpenMore = { target -> latestOnOpenMoreSheet(target) },
            onOpenFeed = ::openFeed,
            onOpenLogin = {
                val activeAccount = extensionComponent.get(extensionId)?.activeAccount
                if (activeAccount != null) {
                    authController?.signOutAndOpenLogin(extensionId, activeAccount.id)
                } else {
                    authController?.openLogin(extensionId)
                }
            },
            onOpenPermissions = {
                latestOnBeforeNavigate?.invoke()
                backStack?.navigateFrom(
                    sourceKey = currentNavKey ?: backStack.lastOrNull(),
                    target = ExtensionDetail(extensionId),
                    isSameDestination = ::isSameAppDestination,
                )
            },
            onViewError = { title, details ->
                val ext = extensionComponent.get(extensionId)
                openErrorDetails(
                    ErrorDetailsRequest(
                        header = "Extension Error",
                        title = title,
                        details = ensureSharedErrorMetadata(details, ext),
                        subtitle = formatExtensionSubtitle(ext),
                    ),
                )
            },
            isStartingPlay = { playbackStartState.isStartingPlay },
            isStartingShuffle = { playbackStartState.isStartingShuffle },
        )
    }
}

private fun resolveFeedQueueSource(
    extensionId: String,
    baseSource: QueueSource?,
    shelfTitle: String?,
    queueTitleFallback: String,
    trackFallback: Track?,
): QueueSource = when (baseSource) {
    is QueueSource.Media -> baseSource
    is QueueSource.Feed -> baseSource
    is QueueSource.Search -> if (shelfTitle != null && baseSource.query.isBlank()) {
        baseSource.copy(shelfTitle = shelfTitle)
    } else {
        baseSource
    }
    is QueueSource.MainTab -> if (shelfTitle != null) {
        baseSource.copy(shelfTitle = shelfTitle)
    } else {
        baseSource
    }
    is QueueSource.SingleTrack -> if (shelfTitle != null) {
        QueueSource.ManualQueue(title = shelfTitle)
    } else {
        baseSource
    }
    is QueueSource.ManualQueue -> shelfTitle?.let { QueueSource.ManualQueue(title = it) } ?: baseSource
    null -> if (trackFallback != null && shelfTitle == null) {
        QueueSource.SingleTrack(
            extensionId = extensionId,
            track = trackFallback,
            extensionName = queueTitleFallback.takeIf { it.isNotBlank() },
        )
    } else {
        QueueSource.ManualQueue(title = shelfTitle ?: queueTitleFallback.ifBlank { "Queue" })
    }
}

@Composable
internal fun FeedAutoLoadMoreEffect(
    listState: LazyListState,
    canLoadMore: Boolean,
    onLoadMore: () -> Unit,
    bufferItems: Int = 4,
) {
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(listState, canLoadMore) {
        if (!canLoadMore) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val effectiveBuffer = maxOf(bufferItems, minOf(MAX_AUTO_LOAD_PREFETCH_ITEMS, total / 3))
            total > 0 && lastVisible >= total - 1 - effectiveBuffer
        }
            .distinctUntilChanged()
            .collect { nearEnd ->
                if (nearEnd) currentOnLoadMore()
            }
    }
}

private const val MAX_AUTO_LOAD_PREFETCH_ITEMS = 15

/**
 * Measures the final card in the last `materialGroup` synchronously during layout so that when
 * total feed content is shorter than the viewport, the group fills down to the viewport bottom
 * without a 1-frame lag during top bar transitions or pull-to-refresh gestures.
 */
internal fun Modifier.fillFeedRemainingViewport(
    layout: FeedListLayoutContext,
    targetKey: Any,
    minHeight: Dp = 8.dp,
): Modifier = layout { measurable, constraints ->
    val minHeightPx = minHeight.roundToPx()
    val viewportHeightOverridePx = layout.viewportHeightPx
    val pullToRefreshState = layout.pullToRefreshState
    val inlineSlotActive =
        layout.hasLeadingPullToRefreshItem && pullToRefreshState?.isInlineSlotActive == true
    val pullToRefreshHeightPx = if (inlineSlotActive) {
        pullToRefreshState.currentInlineHeightPx.roundToInt().coerceAtLeast(1)
    } else {
        0
    }
    val fillHeightPx = computeFeedViewportFillHeightPx(
        info = layout.listState.layoutInfo,
        viewportHeightOverridePx = viewportHeightOverridePx,
        pullToRefreshHeightPx = pullToRefreshHeightPx,
        targetKey = targetKey,
        minHeightPx = minHeightPx,
        hasLeadingPullToRefreshItem = inlineSlotActive,
    )
    val targetMinHeight = if (constraints.hasBoundedHeight) {
        fillHeightPx.coerceAtMost(constraints.maxHeight)
    } else {
        fillHeightPx
    }
    val childConstraints = constraints.copy(minHeight = maxOf(constraints.minHeight, targetMinHeight))
    val placeable = measurable.measure(childConstraints)
    layout(placeable.width, placeable.height) {
        placeable.placeRelative(0, 0)
    }
}

private fun computeFeedViewportFillHeightPx(
    info: LazyListLayoutInfo,
    viewportHeightOverridePx: Int,
    pullToRefreshHeightPx: Int,
    targetKey: Any,
    minHeightPx: Int,
    hasLeadingPullToRefreshItem: Boolean,
): Int {
    val visible = info.visibleItemsInfo
    val totalCount = info.totalItemsCount
    if (visible.isEmpty() || totalCount <= 0) return minHeightPx

    val rawViewportHeight = if (viewportHeightOverridePx > 0) viewportHeightOverridePx else info.viewportSize.height
    val usableViewport =
        (rawViewportHeight - info.beforeContentPadding - info.afterContentPadding)
            .coerceAtLeast(0)
    if (usableViewport == 0) return minHeightPx

    val targetItem = visible.firstOrNull { it.key == targetKey }
    val targetIndex = targetItem?.index ?: (totalCount - 1)
    // Match the indices actually present in `info` rather than assuming the newly toggled
    // inline pull-to-refresh item has already committed to `LazyListLayoutInfo`.
    val infoHasInlineItem = visible.firstOrNull()?.key == EchoPullToRefreshDefaults.INLINE_ITEM_KEY
    val firstContentIndex = if (infoHasInlineItem) 1 else 0
    if (targetIndex != totalCount - 1 || targetIndex < firstContentIndex) return minHeightPx

    var expectedIndex = firstContentIndex
    val spacing = info.mainAxisItemSpacing
    var precedingHeight = if (hasLeadingPullToRefreshItem && targetIndex > 0) {
        pullToRefreshHeightPx + spacing
    } else {
        0
    }
    for (item in visible) {
        val index = item.index
        if (index >= targetIndex) break
        if (index < expectedIndex) continue
        if (index != expectedIndex) return minHeightPx
        if (item.key != EchoPullToRefreshDefaults.INLINE_ITEM_KEY) {
            precedingHeight += item.size + spacing
        }
        expectedIndex++
    }
    if (expectedIndex != targetIndex) return minHeightPx

    // Leave 1px spare space below maxOffset so LazyListMeasure keeps a 0px leading
    // pull-to-refresh spacer anchored at index 0 instead of advancing firstVisibleItemIndex.
    val remaining = usableViewport - precedingHeight - 1
    return remaining.coerceAtLeast(minHeightPx)
}

/**
 * Shared feed list host wrapping pull-to-refresh, responsive [FeedListLayoutContext] column
 * tracking, compact sticky-header pinning, the host `LazyColumn`, and [LazyListFastScrollbar].
 * Reused across Home, Library, Search, FeedPage, and MediaPage.
 */
@Composable
internal fun EchoFeedListHost(
    listState: LazyListState,
    pullToRefreshState: EchoPullToRefreshState,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    canPullToRefresh: () -> Boolean,
    scrollbarResetKey: Any?,
    modifier: Modifier = Modifier,
    content: LazyListScope.(layout: FeedListLayoutContext) -> Unit,
) {
    val density = LocalDensity.current
    val windowInfo = LocalWindowInfo.current
    val paneInfo = LocalPaneInfo.current
    val compactWindow = isCompactListWindow()
    val headerPinning = rememberCompactListHeaders(listState, compactWindow)
    val cardColors = CardDefaults.cardColors(containerColor = LocalSurfaceColor.current)
    val initialViewportWidthPx = remember {
        Snapshot.withoutReadObservation {
            windowInfo.containerSize.width / paneInfo.count.coerceAtLeast(1)
        }
    }
    val layout = rememberFeedListLayoutContext(
        listState = listState,
        headerPinning = headerPinning,
        cardColors = cardColors,
        density = density,
        pullToRefreshState = pullToRefreshState,
        initialViewportWidthPx = initialViewportWidthPx,
    )
    val transitionTargetWidthPx = LocalPaneTransitionTargetWidthPx.current
    SideEffect {
        layout.updateTransitionTargetWidth(transitionTargetWidthPx)
    }
    KeepFeedAnchoredAtTopEffect(
        listState = listState,
        pullToRefreshState = pullToRefreshState,
    )

    EchoPullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = pullToRefreshState,
        listState = listState,
        canPull = canPullToRefresh,
        modifier = modifier,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .then(layout.viewportTrackerModifier)
                    .then(headerPinning?.scrollModifier ?: Modifier),
            ) {
                pullToRefreshIndicatorItem()
                content(layout)
            }
            LazyListFastScrollbar(
                listState = listState,
                resetKey = scrollbarResetKey,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp),
            )
        }
    }
}

private data class FeedTopAnchorSnapshot(
    val firstVisibleIndex: Int,
    val firstVisibleOffset: Int,
    val firstVisibleKey: Any?,
    val isScrolling: Boolean,
    val inlineSlotActive: Boolean,
)

/**
 * Keeps a `LazyColumn` resting at `(0, 0)` anchored to index `0` when new leading items (such as
 * tabs, feed buttons, stale-cache banners, or revalidated top shelves) are prepended above the
 * previously anchored first item key.
 */
@Composable
private fun KeepFeedAnchoredAtTopEffect(
    listState: LazyListState,
    pullToRefreshState: EchoPullToRefreshState,
) {
    LaunchedEffect(listState, pullToRefreshState) {
        var wasAnchoredAtTop = false
        var previousTopItemKey: Any? = null
        snapshotFlow {
            val index = listState.firstVisibleItemIndex
            val offset = listState.firstVisibleItemScrollOffset
            val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key
            FeedTopAnchorSnapshot(
                firstVisibleIndex = index,
                firstVisibleOffset = offset,
                firstVisibleKey = key,
                isScrolling = listState.isScrollInProgress,
                inlineSlotActive = pullToRefreshState.isInlineSlotActive,
            )
        }
            .distinctUntilChanged()
            .collect { snap ->
                if (snap.inlineSlotActive) return@collect
                val prependedAboveTopAnchor = wasAnchoredAtTop &&
                    !snap.isScrolling &&
                    snap.firstVisibleIndex > 0 &&
                    snap.firstVisibleOffset == 0 &&
                    previousTopItemKey != null &&
                    snap.firstVisibleKey == previousTopItemKey
                if (prependedAboveTopAnchor) {
                    listState.requestScrollToItem(0, 0)
                    return@collect
                }
                if (snap.firstVisibleIndex == 0 && snap.firstVisibleOffset == 0) {
                    wasAnchoredAtTop = true
                    if (snap.firstVisibleKey != null) {
                        previousTopItemKey = snap.firstVisibleKey
                    }
                } else {
                    wasAnchoredAtTop = false
                    previousTopItemKey = null
                }
            }
    }
}

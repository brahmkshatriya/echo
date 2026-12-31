package dev.brahmkshatriya.echo.app.ui.player

import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import dev.brahmkshatriya.echo.app.ui.feed.rememberResolvedCustomImage
import dev.brahmkshatriya.echo.models.ImageSource
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonGroupScope
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.zIndex
import kotlin.time.Duration.Companion.milliseconds
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerQueue
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.ui.components.CompactListHeaders
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.player.artwork.PlayerArtwork
import dev.brahmkshatriya.echo.app.ui.player.artwork.rememberPlayerArtwork
import dev.brahmkshatriya.echo.app.ui.player.components.SleepTimerBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.FadedMarqueeBox
import dev.brahmkshatriya.echo.app.ui.components.FastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.PlayingBarsCoverOverlay
import dev.brahmkshatriya.echo.app.ui.components.ScrollbarState
import dev.brahmkshatriya.echo.app.ui.components.scrollbarStateValue
import dev.brahmkshatriya.echo.app.ui.components.PolygonIconRipple
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.listHeader
import dev.brahmkshatriya.echo.app.ui.components.rememberCompactListHeaders
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.components.clipToMaterialGroupViewport
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_drag_indicator
import echo.client.generated.resources.ic_delete
import echo.client.generated.resources.ic_edit
import echo.client.generated.resources.ic_playlist_remove
import echo.client.generated.resources.ic_repeat
import echo.client.generated.resources.ic_repeat_on
import echo.client.generated.resources.ic_repeat_one_on
import echo.client.generated.resources.ic_shuffle
import echo.client.generated.resources.ic_shuffle_on
import echo.client.generated.resources.ic_timer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt

private const val QUEUE_DRAG_SETTLE_WAIT_TIMEOUT_MS = 750L

private class QueueCoordinates {
    var value: LayoutCoordinates? = null
}

@Stable
private class QueueDragState(
    val entryId: Int,
    val from: Int,
    val order: List<Int>,
    initialScrollOffset: Int,
) {
    var to by mutableIntStateOf(from)
    var scrollOffset by mutableIntStateOf(initialScrollOffset)
    var settling by mutableStateOf(false)
    var committedOrder by mutableStateOf<List<Int>?>(null)
    // Read only inside placement/draw lambdas so dragging never recomposes QueuePage.
    var distancePx by mutableFloatStateOf(0f)
    // Read only inside the auto-scroll frame loop.
    var pointerY: Float? = null

    fun move(delta: Float, currentScrollOffset: Int, stridePx: Float, bounds: IntRange) {
        val nextDistance = distancePx + delta + (currentScrollOffset - scrollOffset)
        distancePx = nextDistance
        scrollOffset = currentScrollOffset
        if (stridePx > 0f && !bounds.isEmpty()) {
            val nextTo = (from + (nextDistance / stridePx).roundToInt()).coerceIn(bounds)
            if (nextTo != to) to = nextTo
        }
    }
}

private data class QueueGroupRenderData(
    val group: PlayerQueue,
    val groupIndex: Int,
    val groupStart: Int,
    val groupEnd: Int,
    val entries: List<Int>,
    val entryIdSet: Set<Int>,
    val entryKeySet: Set<String>,
    val firstEntryKey: String,
    val lastEntryKey: String,
)

internal fun PlayerSession.showQueueEditNotImplementedSnackbar(
    snackbarHostState: SnackbarHostState?,
) {
    if (snackbarHostState == null) return
    scope.launch {
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar("Not implemented yet")
    }
}

/** Tracks the song positioned in the shared queue viewport. */
@Stable
class QueueTrackPosition {
    private var initialized = false
    private var positionedEntryId: Int? = null

    fun reset() {
        initialized = false
        positionedEntryId = null
    }

    internal fun positionInitially(entryId: Int, position: () -> Unit) {
        if (initialized) return
        position()
        initialized = true
        positionedEntryId = entryId
    }

    internal suspend fun animateIfChanged(entryId: Int, position: suspend () -> Unit) {
        if (!initialized || positionedEntryId == entryId) return
        // A cancelled animation leaves a partial offset for the next page to continue from.
        positionedEntryId = null
        position()
        positionedEntryId = entryId
    }
}

internal val PlayerQueueRowHorizontalPadding = 12.dp

@Composable
fun QueuePage(
    controls: PlayerSession,
    modifier: Modifier = Modifier,
    currentEntryId: Int,
    onBack: () -> Unit,
    onEntrySelected: (Int) -> Unit,
    interactive: Boolean = true,
    embedded: Boolean = false,
    preparePosition: Boolean = false,
    trackPosition: QueueTrackPosition = remember { QueueTrackPosition() },
    listState: LazyListState = rememberLazyListState(),
    editable: Boolean = true,
) {
    val entriesInOrder = controls.playbackOrder
    val queueGroups = controls.queues
    val density = LocalDensity.current
    val rowTextStyle = LocalTextStyle.current.merge(typography.labelLarge)
    val rowHeight = with(density) { maxOf(48.dp, (rowTextStyle.lineHeight * 2).toDp()) } + 24.dp
    val rowHeightPx = with(density) { rowHeight.roundToPx() }
    val headerHeight = with(density) {
        maxOf(
            48.dp, typography.titleMedium.lineHeight.toDp() +
                    typography.labelMedium.lineHeight.toDp() + 4.dp
        )
    } + 16.dp
    val groupSizes = remember(queueGroups) { queueGroups.map { it.entryIds.size } }
    val geometry = remember(groupSizes, rowHeightPx, headerHeight, density) {
        QueueListGeometry(
            groupSizes,
            with(density) { rowHeightPx + 3.dp.roundToPx() },
            with(density) { headerHeight.roundToPx() },
            rowSpacingPx = with(density) { 3.dp.roundToPx() },
        )
    }
    val groupRenderData = remember(queueGroups, entriesInOrder, geometry) {
        queueGroups.mapIndexedNotNull { groupIndex, group ->
            val rawStart = geometry.headerIndices.getOrNull(groupIndex)?.minus(groupIndex)
                ?: return@mapIndexedNotNull null
            val groupStart = rawStart.coerceIn(0, entriesInOrder.size)
            val groupEnd = (groupStart + group.entryIds.size).coerceIn(groupStart, entriesInOrder.size)
            val entries = entriesInOrder.subList(groupStart, groupEnd).toList()
            QueueGroupRenderData(
                group = group,
                groupIndex = groupIndex,
                groupStart = groupStart,
                groupEnd = groupEnd,
                entries = entries,
                entryIdSet = entries.toHashSet(),
                entryKeySet = entries.mapTo(HashSet(entries.size)) { "queue-entry-$it" },
                firstEntryKey = entries.firstOrNull()?.let { "queue-entry-$it" } ?: "",
                lastEntryKey = entries.lastOrNull()?.let { "queue-entry-$it" } ?: "",
            )
        }
    }
    val trackItemIndex = remember(groupRenderData, entriesInOrder, currentEntryId) {
        val groupIndex = groupRenderData.indexOfFirst { currentEntryId in it.entryIdSet }
        val entryIndex = entriesInOrder.indexOf(currentEntryId)
        if (groupIndex >= 0 && entryIndex >= 0) 1 + groupIndex + entryIndex else null
    }
    fun trackOffset(viewportHeight: Int) = (rowHeightPx / 2f - viewportHeight * 0.25f).roundToInt()

    val scrollbarState = remember { ScrollbarState() }
    val currentGeometry by rememberUpdatedState(geometry)
    val onThumbMoved: (Float) -> Unit = remember(listState) {
        { position ->
            val model = currentGeometry
            val offset =
                model.scrollOffsetForThumb(position, listState.layoutInfo.viewportSize.height)
            val [index, itemOffset] = model.positionAt(offset)
            listState.requestScrollToItem(index, itemOffset)
        }
    }
    val compactWindow = isCompactListWindow()
    val headerPinning = rememberCompactListHeaders(listState, compactWindow)
    val headerOffset = if (headerPinning != null) headerPinning::offset else null
    val pinHeaders = headerPinning?.pinned ?: true
    var drag by remember { mutableStateOf<QueueDragState?>(null) }
    val currentDragActive by rememberUpdatedState(drag != null)
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        hideWhenCompact = compactWindow,
        canScrollExtra = { !currentDragActive },
        persistKey = "queue",
    )
    val listCoordinates = remember { QueueCoordinates() }
    val currentListCoordinates = remember { { listCoordinates.value } }
    val settleJob = remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current
    val hostOpenSleepTimer = LocalOpenSleepTimer.current
    var showLocalSleepTimer by remember { mutableStateOf(false) }
    val openSleepTimer: () -> Unit = {
        if (hostOpenSleepTimer != null) hostOpenSleepTimer() else showLocalSleepTimer = true
    }
    val commitSettlingQueueDrag: () -> Unit = {
        val pending = drag
        if (
            pending != null &&
            pending.settling &&
            pending.committedOrder == null &&
            pending.to != pending.from &&
            pending.order == controls.playbackOrder
        ) {
            controls.moveQueueEntry(pending.entryId, pending.to)
        }
        settleJob.value?.cancel()
        settleJob.value = null
        drag = null
    }
    DisposableEffect(Unit) {
        onDispose { commitSettlingQueueDrag() }
    }
    LaunchedEffect(editable) {
        if (!editable) commitSettlingQueueDrag()
    }
    val stridePx = geometry.rowHeightPx.toFloat()
    val edgeZonePx = with(density) { 80.dp.toPx() }
    val stickyHeaderPx = with(density) { headerHeight.toPx() }
    val maxAutoScrollPxPerSecond = with(density) { 680.dp.toPx() }
    val movementSpring = motionScheme.defaultSpatialSpec<Float>()
    val neighborPosition = remember(drag?.entryId, drag?.from) {
        Animatable((drag?.from ?: 0).toFloat())
    }
    val groupDragProgress = groupRenderData.associate { model ->
        model.group.id to key(model.group.id) {
            animateFloatAsState(
                targetValue = if (drag?.entryId in model.entryIdSet) 1f else 0f,
                animationSpec = motionScheme.defaultEffectsSpec(),
                label = "Queue group corners",
            )
        }
    }
    // Queue controls stay available during a drag. An external order change (for example
    // shuffle or removing a group) invalidates that drag rather than freezing stale rows.
    LaunchedEffect(entriesInOrder) {
        val active = drag ?: return@LaunchedEffect
        if (active.order != entriesInOrder && active.committedOrder != entriesInOrder) {
            settleJob.value?.cancel()
            settleJob.value = null
            drag = null
        }
    }
    val safeDrawing =
        if (embedded) PaddingValues.Zero else WindowInsets.safeDrawing.asPaddingValues()
    QueueListEffects(
        controls = controls,
        listState = listState,
        geometry = geometry,
        groupRenderData = groupRenderData,
        drag = drag,
        neighborPosition = neighborPosition,
        movementSpring = movementSpring,
        stridePx = stridePx,
        edgeZonePx = edgeZonePx,
        stickyHeaderPx = stickyHeaderPx,
        pinHeaders = pinHeaders,
        maxAutoScrollPxPerSecond = maxAutoScrollPxPerSecond,
        interactive = interactive,
        scrollbarState = scrollbarState,
    )
    Scaffold(
        modifier = if (embedded) {
            modifier
        } else {
            modifier
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .topBarWheelScroll(scrollBehavior, expandOnly = true)
        },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            if (!embedded) QueueTopBar(
                topPadding = safeDrawing.calculateTopPadding(),
                songsCount = entriesInOrder.size,
                hasMorePages = queueGroups.any { it.hasMorePages },
                queuesCount = queueGroups.size,
                clearEnabled = interactive && queueGroups.isNotEmpty(),
                compactWindow = compactWindow,
                scrollBehavior = scrollBehavior,
                isContentScrolling = { listState.isScrollInProgress },
                onClearAll = {
                    settleJob.value?.cancel()
                    settleJob.value = null
                    drag = null
                    onBack()
                    controls.clearQueue()
                },
            )
        },
        bottomBar = {
            if (!embedded) QueueActionBar(
                repeatMode = controls.repeatMode,
                shuffle = controls.shuffleEnabled,
                timerActive = controls.isSleepTimerActive,
                onShuffle = { controls.setShuffle(!controls.shuffleEnabled, currentEntryId) },
                onRepeat = { controls.repeatMode = controls.repeatMode.next() },
                onTimer = openSleepTimer,
                onEdit = { controls.showQueueEditNotImplementedSnackbar(snackbarHostState) },
                interactive = interactive,
                onBack = onBack,
                modifier = Modifier.padding(8.dp)
                    .padding(bottom = safeDrawing.calculateBottomPadding()),
            )
        },
    ) { padding ->
        QueueScaffoldBody(
            padding = padding,
            embedded = embedded,
            scrollBehavior = scrollBehavior,
            safeDrawing = safeDrawing,
            controls = controls,
            currentEntryId = currentEntryId,
            entriesInOrder = entriesInOrder,
            groupRenderData = groupRenderData,
            groupDragProgress = groupDragProgress,
            trackItemIndex = trackItemIndex,
            trackOffset = ::trackOffset,
            trackPosition = trackPosition,
            geometry = geometry,
            listState = listState,
            headerPinning = headerPinning,
            headerOffset = headerOffset,
            pinHeaders = pinHeaders,
            headerHeight = headerHeight,
            rowHeight = rowHeight,
            stridePx = stridePx,
            neighborPosition = neighborPosition,
            movementSpring = movementSpring,
            scope = scope,
            settleJob = settleJob,
            drag = drag,
            setDrag = { drag = it },
            listCoordinates = listCoordinates,
            currentListCoordinates = currentListCoordinates,
            scrollbarState = scrollbarState,
            onThumbMoved = onThumbMoved,
            interactive = interactive,
            preparePosition = preparePosition,
            editable = editable,
            onEntrySelected = onEntrySelected,
        )
    }
    if (showLocalSleepTimer) {
        SleepTimerBottomSheet(
            session = controls,
            onDismiss = { showLocalSleepTimer = false },
        )
    }
}

@Composable
private fun QueueTopBar(
    topPadding: Dp,
    songsCount: Int,
    hasMorePages: Boolean,
    queuesCount: Int,
    clearEnabled: Boolean,
    compactWindow: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    isContentScrolling: () -> Boolean,
    onClearAll: () -> Unit,
) {
    val queuesLabel = if (queuesCount == 1) "1 queue" else "$queuesCount queues"
    ScaledTopAppBar(
        modifier = Modifier.padding(top = topPadding),
        title = "Queue",
        subtitle = "${formatQueueSongCount(songsCount, hasMorePages)} · $queuesLabel",
        actions = {
            IconButton(enabled = clearEnabled, onClick = onClearAll) {
                Icon(
                    painter = painterResource(Res.drawable.ic_playlist_remove),
                    contentDescription = "Clear all queues",
                )
            }
        },
        windowInsets = WindowInsets(0.dp),
        hideOnScroll = compactWindow,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
        ),
        scrollBehavior = scrollBehavior,
        isContentScrolling = isContentScrolling,
    )
}

@Composable
private fun QueueScaffoldBody(
    padding: PaddingValues,
    embedded: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    safeDrawing: PaddingValues,
    controls: PlayerSession,
    currentEntryId: Int,
    entriesInOrder: List<Int>,
    groupRenderData: List<QueueGroupRenderData>,
    groupDragProgress: Map<String, State<Float>>,
    trackItemIndex: Int?,
    trackOffset: (Int) -> Int,
    trackPosition: QueueTrackPosition,
    geometry: QueueListGeometry,
    listState: LazyListState,
    headerPinning: CompactListHeaders?,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    pinHeaders: Boolean,
    headerHeight: Dp,
    rowHeight: Dp,
    stridePx: Float,
    neighborPosition: Animatable<Float, *>,
    movementSpring: FiniteAnimationSpec<Float>,
    scope: CoroutineScope,
    settleJob: MutableState<Job?>,
    drag: QueueDragState?,
    setDrag: (QueueDragState?) -> Unit,
    listCoordinates: QueueCoordinates,
    currentListCoordinates: () -> LayoutCoordinates?,
    scrollbarState: ScrollbarState,
    onThumbMoved: (Float) -> Unit,
    interactive: Boolean,
    preparePosition: Boolean,
    editable: Boolean,
    onEntrySelected: (Int) -> Unit,
) {
    val extraTopModifier = if (embedded) {
        Modifier
    } else {
        Modifier.layout { measurable, constraints ->
            val topPx = (8.dp * scrollBehavior.hiddenFraction).roundToPx().coerceAtLeast(0)
            val placeable = measurable.measure(constraints.offset(vertical = -topPx))
            layout(
                constraints.constrainWidth(placeable.width),
                constraints.constrainHeight(placeable.height + topPx),
            ) {
                placeable.placeRelative(0, topPx)
            }
        }
    }
    Box(Modifier.fillMaxSize().padding(padding).then(extraTopModifier).clipToBounds()) {
        var viewportHeight by remember { mutableIntStateOf(0) }
        QueueFollowTrackEffect(
            followTrack = interactive && drag == null,
            currentEntryId = currentEntryId,
            trackItemIndex = trackItemIndex,
            viewportHeight = viewportHeight,
            geometry = geometry,
            trackPosition = trackPosition,
            listState = listState,
            trackOffset = trackOffset,
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
                .queueInitialAnchorLayout(
                    shouldAnchor = (interactive || preparePosition) && drag == null,
                    trackItemIndex = trackItemIndex,
                    currentEntryId = currentEntryId,
                    trackPosition = trackPosition,
                    listState = listState,
                    trackOffset = trackOffset,
                )
                .onSizeChanged { viewportHeight = it.height }
                .onGloballyPositioned { listCoordinates.value = it }
                .then(headerPinning?.scrollModifier ?: Modifier),
            userScrollEnabled = interactive && drag == null,
        ) {
            val canRemoveGroup = groupRenderData.size > 1
            groupRenderData.forEach { model ->
                queueGroupSection(
                    model = model,
                    pinHeaders = pinHeaders,
                    currentEntryId = currentEntryId,
                    interactive = interactive,
                    editable = editable,
                    canRemoveGroup = canRemoveGroup,
                    headerHeight = headerHeight,
                    listState = listState,
                    headerPinning = headerPinning,
                    headerOffset = headerOffset,
                    entriesInOrder = entriesInOrder,
                    drag = drag,
                    setDrag = setDrag,
                    roundingState = groupDragProgress.getValue(model.group.id),
                    neighborPosition = neighborPosition,
                    geometry = geometry,
                    stridePx = stridePx,
                    rowHeight = rowHeight,
                    controls = controls,
                    currentListCoordinates = currentListCoordinates,
                    onEntrySelected = onEntrySelected,
                    movementSpring = movementSpring,
                    scope = scope,
                    settleJob = settleJob,
                )
            }
        }
        FastScrollbar(
            modifier = Modifier.align(Alignment.TopEnd)
                .fillMaxHeight()
                .padding(end = safeDrawing.calculateEndPadding(LocalLayoutDirection.current))
                .padding(vertical = 4.dp),
            state = scrollbarState,
            scrollInProgress = listState.isScrollInProgress,
            visible = interactive && (listState.canScrollBackward || listState.canScrollForward),
            transitionKey = entriesInOrder.size,
            onThumbMoved = onThumbMoved,
        )
    }
}

private fun LazyListScope.queueGroupSection(
    model: QueueGroupRenderData,
    pinHeaders: Boolean,
    currentEntryId: Int,
    interactive: Boolean,
    editable: Boolean,
    canRemoveGroup: Boolean,
    headerHeight: Dp,
    listState: LazyListState,
    headerPinning: CompactListHeaders?,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    entriesInOrder: List<Int>,
    drag: QueueDragState?,
    setDrag: (QueueDragState?) -> Unit,
    roundingState: State<Float>,
    neighborPosition: Animatable<Float, *>,
    geometry: QueueListGeometry,
    stridePx: Float,
    rowHeight: Dp,
    controls: PlayerSession,
    currentListCoordinates: () -> LayoutCoordinates?,
    onEntrySelected: (Int) -> Unit,
    movementSpring: FiniteAnimationSpec<Float>,
    scope: CoroutineScope,
    settleJob: MutableState<Job?>,
) {
    val group = model.group
    listHeader(
        key = "queue-group-${group.id}",
        contentType = "queue-group",
        pinned = pinHeaders,
    ) {
        QueueGroupStickyHeader(
            group = group,
            currentEntryId = currentEntryId,
            interactive = interactive,
            editable = editable,
            canRemoveGroup = canRemoveGroup,
            headerHeight = headerHeight,
            listState = listState,
            measureModifier = headerPinning?.measureModifier ?: Modifier,
            headerOffset = headerOffset,
            onRemoveGroup = {
                settleJob.value?.cancel()
                settleJob.value = null
                setDrag(null)
                controls.removeQueueGroup(group.id)
            },
        )
    }
    itemsIndexed(
        items = model.entries,
        key = { _, entryId -> "queue-entry-$entryId" },
        contentType = { _, _ -> "queue-entry" },
    ) { localIndex, entryId ->
        QueueEntryItemContainer(
            model = model,
            localIndex = localIndex,
            entryId = entryId,
            entriesInOrder = entriesInOrder,
            drag = drag,
            roundingState = roundingState,
            neighborPosition = neighborPosition,
            geometry = geometry,
            listState = listState,
            stridePx = stridePx,
            headerOffset = headerOffset,
            rowHeight = rowHeight,
            controls = controls,
            currentEntryId = currentEntryId,
            interactive = interactive,
            editable = editable,
            listCoordinates = currentListCoordinates,
            onEntrySelected = onEntrySelected,
            onDragStart = {
                startQueueDrag(entryId, controls, listState, geometry, settleJob, { drag }, setDrag)
            },
            onDrag = { delta, pointerY ->
                applyQueueDragDelta(
                    drag, entryId, delta, pointerY, model, controls, listState, geometry, stridePx,
                )
            },
            onDragEnd = {
                val active = drag ?: return@QueueEntryItemContainer
                if (active.entryId != entryId) return@QueueEntryItemContainer
                settleQueueDrag(
                    active = active,
                    groupBounds = model.groupStart until model.groupEnd,
                    stridePx = stridePx,
                    controls = controls,
                    listState = listState,
                    geometry = geometry,
                    neighborPosition = neighborPosition,
                    movementSpring = movementSpring,
                    scope = scope,
                    settleJob = settleJob,
                    getDrag = { drag },
                    clearDrag = { setDrag(null) },
                )
            },
        )
    }
}

private fun Modifier.queueInitialAnchorLayout(
    shouldAnchor: Boolean,
    trackItemIndex: Int?,
    currentEntryId: Int,
    trackPosition: QueueTrackPosition,
    listState: LazyListState,
    trackOffset: (Int) -> Int,
): Modifier = layout { measurable, constraints ->
    if (shouldAnchor && trackItemIndex != null && constraints.hasBoundedHeight && constraints.maxHeight > 0) {
        trackPosition.positionInitially(currentEntryId) {
            // Opening the queue composes its rows at the anchor on the first measure.
            Snapshot.withoutReadObservation {
                listState.requestScrollToItem(trackItemIndex, trackOffset(constraints.maxHeight))
            }
        }
    }
    val list = measurable.measure(constraints)
    layout(list.width, list.height) { list.placeRelative(0, 0) }
}

private fun applyQueueDragDelta(
    active: QueueDragState?,
    entryId: Int,
    delta: Float,
    pointerY: Float?,
    model: QueueGroupRenderData,
    controls: PlayerSession,
    listState: LazyListState,
    geometry: QueueListGeometry,
    stridePx: Float,
) {
    if (active == null || active.entryId != entryId || active.settling || active.order != controls.playbackOrder) {
        return
    }
    val scroll = geometry.scrollOffset(
        listState.firstVisibleItemIndex,
        listState.firstVisibleItemScrollOffset,
    )
    active.move(delta, scroll, stridePx, model.groupStart until model.groupEnd)
    active.pointerY = pointerY
}

@Composable
private fun QueueListEffects(
    controls: PlayerSession,
    listState: LazyListState,
    geometry: QueueListGeometry,
    groupRenderData: List<QueueGroupRenderData>,
    drag: QueueDragState?,
    neighborPosition: Animatable<Float, *>,
    movementSpring: FiniteAnimationSpec<Float>,
    stridePx: Float,
    edgeZonePx: Float,
    stickyHeaderPx: Float,
    pinHeaders: Boolean,
    maxAutoScrollPxPerSecond: Float,
    interactive: Boolean,
    scrollbarState: ScrollbarState,
) {
    val currentGroups by rememberUpdatedState(groupRenderData)
    val currentEdgeZonePx by rememberUpdatedState(edgeZonePx)
    val currentStickyHeaderPx by rememberUpdatedState(stickyHeaderPx)
    val currentPinHeaders by rememberUpdatedState(pinHeaders)
    val currentMaxAutoScrollPxPerSecond by rememberUpdatedState(maxAutoScrollPxPerSecond)

    LaunchedEffect(drag, movementSpring) {
        val active = drag ?: return@LaunchedEffect
        snapshotFlow { active.to }
            .distinctUntilChanged()
            .collectLatest { target -> neighborPosition.animateTo(target.toFloat(), movementSpring) }
    }
    LaunchedEffect(listState, geometry) {
        snapshotFlow {
            val viewport = listState.layoutInfo.viewportSize.height
            val scroll = geometry.scrollOffset(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
            )
            val thumbSize = geometry.thumbSize(viewport)
            val maxScroll = (geometry.contentHeightPx - viewport).coerceAtLeast(1)
            scrollbarStateValue(
                thumbSize,
                (scroll.toFloat() / maxScroll).coerceIn(0f, 1f) * (1f - thumbSize),
            )
        }.collect(scrollbarState::onScroll)
    }
    LaunchedEffect(listState, groupRenderData) {
        val lastQueueId = groupRenderData.lastOrNull()?.group?.id ?: return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            total > 0 && lastVisible >= total - 4
        }
            .distinctUntilChanged()
            .collect { nearEnd ->
                if (nearEnd) controls.requestQueueLoadMore(lastQueueId)
            }
    }
    LaunchedEffect(listState, geometry, drag) {
        val active = drag ?: return@LaunchedEffect
        snapshotFlow {
            geometry.scrollOffset(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
            )
        }.collect { scrollOffset ->
            if (active.settling || active.order != controls.playbackOrder) return@collect
            val model = currentGroups.firstOrNull { active.entryId in it.entryIdSet } ?: return@collect
            active.move(0f, scrollOffset, stridePx, model.groupStart until model.groupEnd)
        }
    }
    LaunchedEffect(listState, geometry, drag, interactive) {
        val active = drag ?: return@LaunchedEffect
        if (!interactive) return@LaunchedEffect
        runQueueAutoScrollLoop(
            active = active,
            listState = listState,
            geometry = geometry,
            groups = { currentGroups },
            edgeZonePx = { currentEdgeZonePx },
            stickyHeaderPx = { currentStickyHeaderPx },
            pinHeaders = { currentPinHeaders },
            maxAutoScrollPxPerSecond = { currentMaxAutoScrollPxPerSecond },
        )
    }
}

private suspend fun runQueueAutoScrollLoop(
    active: QueueDragState,
    listState: LazyListState,
    geometry: QueueListGeometry,
    groups: () -> List<QueueGroupRenderData>,
    edgeZonePx: () -> Float,
    stickyHeaderPx: () -> Float,
    pinHeaders: () -> Boolean,
    maxAutoScrollPxPerSecond: () -> Float,
) {
    var previousFrame = withFrameNanos { it }
    while (!active.settling) {
        val frame = withFrameNanos { it }
        val elapsedSeconds = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
        previousFrame = frame
        if (active.settling) break
        val pointerY = active.pointerY ?: continue
        val viewportHeight = listState.layoutInfo.viewportSize.height.toFloat()
        if (viewportHeight <= 0f) continue
        val zone = edgeZonePx()
        val upperEdge = (if (pinHeaders()) stickyHeaderPx() else 0f) + zone
        val lowerEdge = viewportHeight - zone
        val speedFraction = when {
            pointerY < upperEdge -> -((upperEdge - pointerY) / zone).coerceIn(0f, 1f)
            pointerY > lowerEdge -> ((pointerY - lowerEdge) / zone).coerceIn(0f, 1f)
            else -> 0f
        }
        if (speedFraction == 0f) continue
        val model = groups().firstOrNull { active.entryId in it.entryIdSet } ?: continue
        val headerIndex = geometry.headerIndices.getOrNull(model.groupIndex) ?: continue
        val requestedScroll = speedFraction * maxAutoScrollPxPerSecond() * elapsedSeconds
        val boundedScroll = boundQueueAutoScroll(listState, model, headerIndex, requestedScroll)
        if (boundedScroll != 0f) listState.scrollBy(boundedScroll)
    }
}

private fun boundQueueAutoScroll(
    listState: LazyListState,
    model: QueueGroupRenderData,
    headerIndex: Int,
    requestedScroll: Float,
): Float {
    if (requestedScroll < 0f) {
        return when {
            listState.firstVisibleItemIndex < headerIndex -> 0f
            listState.firstVisibleItemIndex == headerIndex ->
                requestedScroll.coerceAtLeast(-listState.firstVisibleItemScrollOffset.toFloat())
            else -> requestedScroll
        }
    }
    val layoutInfo = listState.layoutInfo
    val lastEntryId = model.entries.lastOrNull() ?: return 0f
    val lastEntryIndex = headerIndex + model.entries.size
    val lastItem = layoutInfo.visibleItemsInfo.firstOrNull { it.key == "queue-entry-$lastEntryId" }
    return when {
        lastItem != null ->
            requestedScroll.coerceAtMost(
                (lastItem.offset + lastItem.size - layoutInfo.viewportEndOffset)
                    .coerceAtLeast(0)
                    .toFloat(),
            )
        layoutInfo.visibleItemsInfo.any { it.index > lastEntryIndex } -> 0f
        else -> requestedScroll
    }
}

@Composable
private fun QueueFollowTrackEffect(
    followTrack: Boolean,
    currentEntryId: Int,
    trackItemIndex: Int?,
    viewportHeight: Int,
    geometry: QueueListGeometry,
    trackPosition: QueueTrackPosition,
    listState: LazyListState,
    trackOffset: (Int) -> Int,
) {
    LaunchedEffect(followTrack, currentEntryId, trackItemIndex, viewportHeight, geometry) {
        if (!followTrack || trackItemIndex == null || viewportHeight <= 0) return@LaunchedEffect
        trackPosition.animateIfChanged(currentEntryId) {
            val offset = trackOffset(viewportHeight)
            val destination = geometry.scrollOffset(trackItemIndex, offset)
                .coerceAtMost((geometry.contentHeightPx - viewportHeight).coerceAtLeast(0))
            val current = geometry.scrollOffset(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
            )
            val distance = destination - current
            if (abs(distance) > viewportHeight) {
                listState.animateScrollToItem(trackItemIndex, offset)
            } else if (distance != 0) {
                listState.animateScrollBy(
                    distance.toFloat(),
                    tween(220, easing = FastOutSlowInEasing),
                )
            }
        }
    }
}

@Composable
private fun QueueEntryItemContainer(
    model: QueueGroupRenderData,
    localIndex: Int,
    entryId: Int,
    entriesInOrder: List<Int>,
    drag: QueueDragState?,
    roundingState: State<Float>,
    neighborPosition: Animatable<Float, *>,
    geometry: QueueListGeometry,
    listState: LazyListState,
    stridePx: Float,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    rowHeight: Dp,
    controls: PlayerSession,
    currentEntryId: Int,
    interactive: Boolean,
    editable: Boolean,
    listCoordinates: () -> LayoutCoordinates?,
    onEntrySelected: (Int) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float, Float?) -> Unit,
    onDragEnd: () -> Unit,
) {
    val index = model.groupStart + localIndex
    val originalIndex = remember(drag?.order, entryId, index) {
        drag?.order?.indexOf(entryId) ?: index
    }
    var placedY by remember { mutableFloatStateOf(0f) }
    val isDragged = drag?.entryId == entryId
    val pinnableContainer = LocalPinnableContainer.current
    DisposableEffect(isDragged, pinnableContainer) {
        val pin = if (isDragged) pinnableContainer?.pin() else null
        onDispose { pin?.release() }
    }
    val topEdge = localIndex == 0
    val bottomEdge = localIndex == model.entries.lastIndex
    val rounding = roundingState.value
    val groupRadius = 20.dp - 14.dp * rounding
    // Lifting removes the group clip. Preserve the exposed edge's
    // visible radius in the item shape before animating it to 6dp.
    val edgeRadius = if (isDragged) groupRadius else 6.dp * rounding
    val topCorner = if (topEdge) edgeRadius else 6.dp
    val bottomCorner = if (bottomEdge) edgeRadius else 6.dp
    // Keep desired positions independent of LazyColumn's current placement,
    // including the handoff from translated rows to the committed order.
    val rowTranslationY: () -> Float = {
        computeQueueRowTranslationY(
            active = drag,
            entryId = entryId,
            originalIndex = originalIndex,
            entriesInOrder = entriesInOrder,
            model = model,
            neighborPosition = neighborPosition,
            geometry = geometry,
            listState = listState,
            stridePx = stridePx,
            placedY = placedY,
        )
    }
    val rowShape = remember(topCorner, bottomCorner) {
        queueEntryShape(topCorner, bottomCorner)
    }
    Box(
        modifier = Modifier
            .zIndex(if (isDragged) 1f else 0f)
            .onPlaced { placedY = it.positionInParent().y }
            .padding(horizontal = PlayerQueueRowHorizontalPadding),
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(0, rowTranslationY().roundToInt()) }
                .padding(bottom = if (bottomEdge) 0.dp else 3.dp)
                .clipToMaterialGroupViewport(
                    lazyListState = listState,
                    itemKey = "queue-entry-$entryId",
                    itemKeys = model.entryKeySet,
                    firstKey = model.firstEntryKey,
                    lastKey = model.lastEntryKey,
                    radius = groupRadius,
                    groupItemIndices =
                        (model.groupStart + model.groupIndex + 1)..(model.groupEnd + model.groupIndex),
                    itemOffsetY = { placedY + rowTranslationY().roundToInt() },
                    clipToGroupBounds = !isDragged,
                    stickyHeaderOffset = headerOffset,
                )
                .clip(rowShape)
                .background(colorScheme.surface),
        ) {
            QueueEntryRow(
                rowHeight = rowHeight,
                media = controls.mediaFor(entryId),
                index = entryId,
                listCoordinates = listCoordinates,
                playing = entryId == currentEntryId,
                playbackActive = controls.isPlaying && interactive,
                enabled = interactive,
                editable = editable,
                onClick = { if (entryId != currentEntryId) onEntrySelected(entryId) },
                onDragStart = onDragStart,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
            )
        }
    }
}

private fun computeQueueRowTranslationY(
    active: QueueDragState?,
    entryId: Int,
    originalIndex: Int,
    entriesInOrder: List<Int>,
    model: QueueGroupRenderData,
    neighborPosition: Animatable<Float, *>,
    geometry: QueueListGeometry,
    listState: LazyListState,
    stridePx: Float,
    placedY: Float,
): Float {
    if (
        active == null ||
        (active.order != entriesInOrder && active.committedOrder != entriesInOrder) ||
        active.from !in model.groupStart until model.groupEnd
    ) {
        return 0f
    }
    val scroll = geometry.scrollOffset(
        listState.firstVisibleItemIndex,
        listState.firstVisibleItemScrollOffset,
    )
    val displacement = when {
        active.entryId == entryId -> {
            val pendingScroll = if (active.settling) 0 else scroll - active.scrollOffset
            active.distancePx + pendingScroll
        }
        originalIndex > active.from ->
            -(neighborPosition.value - (originalIndex - 1)).coerceIn(0f, 1f) * stridePx
        originalIndex < active.from ->
            ((originalIndex + 1) - neighborPosition.value).coerceIn(0f, 1f) * stridePx
        else -> 0f
    }
    val logicalY = geometry.scrollOffset(originalIndex + model.groupIndex + 1, 0) - scroll
    return logicalY + displacement - placedY
}

private fun startQueueDrag(
    entryId: Int,
    controls: PlayerSession,
    listState: LazyListState,
    geometry: QueueListGeometry,
    settleJob: MutableState<Job?>,
    getDrag: () -> QueueDragState?,
    setDrag: (QueueDragState?) -> Unit,
) {
    val previous = getDrag()
    if (previous != null && !previous.settling) return
    val previousOrder = controls.playbackOrder
    val completingMove = previous?.settling == true &&
        previous.committedOrder == null &&
        previous.order == previousOrder &&
        previous.to != previous.from &&
        previous.from in previousOrder.indices &&
        previous.to in previousOrder.indices
    val nextOrder = if (completingMove) {
        previousOrder.toMutableList().apply { add(previous.to, removeAt(previous.from)) }
    } else {
        previousOrder
    }
    val nextIndex = nextOrder.indexOf(entryId)
    if (nextIndex < 0) return
    val visibleIndex = listState.firstVisibleItemIndex
    val visibleOffset = listState.firstVisibleItemScrollOffset
    settleJob.value?.cancel()
    settleJob.value = null
    Snapshot.withMutableSnapshot {
        if (completingMove) controls.moveQueueEntry(previous.entryId, previous.to)
        setDrag(
            QueueDragState(
                entryId = entryId,
                from = nextIndex,
                order = nextOrder,
                initialScrollOffset = geometry.scrollOffset(visibleIndex, visibleOffset),
            ),
        )
    }
    if (completingMove) listState.requestScrollToItem(visibleIndex, visibleOffset)
}

private fun settleQueueDrag(
    active: QueueDragState,
    groupBounds: IntRange,
    stridePx: Float,
    controls: PlayerSession,
    listState: LazyListState,
    geometry: QueueListGeometry,
    neighborPosition: Animatable<Float, *>,
    movementSpring: FiniteAnimationSpec<Float>,
    scope: CoroutineScope,
    settleJob: MutableState<Job?>,
    getDrag: () -> QueueDragState?,
    clearDrag: () -> Unit,
) {
    if (active.settling || active.order != controls.playbackOrder) return
    val scroll = geometry.scrollOffset(
        listState.firstVisibleItemIndex,
        listState.firstVisibleItemScrollOffset,
    )
    active.move(0f, scroll, stridePx, groupBounds)
    if (active.distancePx == 0f && active.to == active.from) {
        if (getDrag() === active) clearDrag()
        return
    }
    active.settling = true
    val targetIndex = active.to
    var job: Job? = null
    job = scope.launch(start = CoroutineStart.LAZY) {
        try {
            val destination = (targetIndex - active.from) * stridePx
            Animatable(active.distancePx).animateTo(destination, movementSpring) {
                if (getDrag() === active && active.settling) {
                    active.distancePx = value
                }
            }
            // A newly revealed neighbor can still be moving when the dragged row finishes landing.
            withTimeoutOrNull(QUEUE_DRAG_SETTLE_WAIT_TIMEOUT_MS.milliseconds) {
                snapshotFlow {
                    getDrag() !== active ||
                        (!neighborPosition.isRunning && neighborPosition.value == targetIndex.toFloat())
                }.first { it }
            }
            if (getDrag() !== active || !active.settling || active.order != controls.playbackOrder) {
                return@launch
            }
            if (targetIndex != active.from) {
                commitSettledQueueMove(
                    active = active,
                    targetIndex = targetIndex,
                    controls = controls,
                    listState = listState,
                    getDrag = getDrag,
                )
            }
        } finally {
            if (getDrag() === active) clearDrag()
            if (settleJob.value === job) settleJob.value = null
        }
    }
    settleJob.value?.cancel()
    settleJob.value = job
    job.start()
}

private suspend fun commitSettledQueueMove(
    active: QueueDragState,
    targetIndex: Int,
    controls: PlayerSession,
    listState: LazyListState,
    getDrag: () -> QueueDragState?,
) {
    if (active.from !in active.order.indices || targetIndex !in active.order.indices) return
    val visibleIndex = listState.firstVisibleItemIndex
    val scrollOffset = listState.firstVisibleItemScrollOffset
    val committedOrder = active.order.toMutableList().apply {
        add(targetIndex, removeAt(active.from))
    }
    Snapshot.withMutableSnapshot {
        // Preserve the viewport and the settled pixels while both lazy layouts apply the new order.
        listState.requestScrollToItem(visibleIndex, scrollOffset)
        active.committedOrder = committedOrder
        controls.moveQueueEntry(active.entryId, targetIndex)
    }
    val expectedKeys = controls.queues.flatMap { queue ->
        listOf("queue-group-${queue.id}") + queue.entryIds.map { "queue-entry-$it" }
    }
    withTimeoutOrNull(QUEUE_DRAG_SETTLE_WAIT_TIMEOUT_MS.milliseconds) {
        snapshotFlow {
            if (getDrag() !== active) return@snapshotFlow true
            val layout = listState.layoutInfo
            layout.totalItemsCount == expectedKeys.size &&
                layout.visibleItemsInfo.isNotEmpty() &&
                layout.visibleItemsInfo.all { expectedKeys.getOrNull(it.index) == it.key }
        }.first { it }
    }
}

@Composable
internal fun QueueActionBar(
    repeatMode: RepeatMode,
    shuffle: Boolean,
    timerActive: Boolean,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onTimer: () -> Unit,
    onEdit: () -> Unit,
    interactive: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val editInteractionSource = remember { MutableInteractionSource() }
    val backInteractionSource = remember { MutableInteractionSource() }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledIconToggleButton(
            checked = false,
            onCheckedChange = { onEdit() },
            enabled = interactive,
            colors =
                IconButtonDefaults.filledIconToggleButtonColors(
                    colorScheme.secondaryContainer,
                    colorScheme.onSecondaryContainer,
                    checkedContainerColor = colorScheme.secondary,
                    checkedContentColor = colorScheme.onSecondary,
                ),
            shape =
                animatedPolygonIconShape(
                    shape = MaterialShapes.Pill,
                    pressedShape = MaterialShapes.Square,
                    checkedShape = MaterialShapes.Pill,
                    checked = false,
                    interactionSource = editInteractionSource,
                ),
            interactionSource = editInteractionSource,
        ) {
            PolygonIconRipple(editInteractionSource) {
                Icon(painterResource(Res.drawable.ic_edit), "Edit")
            }
        }

        QueueActionButtons(
            repeatMode = repeatMode,
            shuffle = shuffle,
            timerActive = timerActive,
            onShuffle = onShuffle,
            onRepeat = onRepeat,
            onTimer = onTimer,
            interactive = interactive,
            modifier = Modifier.weight(1f),
        )

        FilledTonalIconButton(
            onClick = onBack,
            enabled = interactive,
            shape =
                animatedPolygonIconShape(
                    shape = MaterialShapes.Circle,
                    pressedShape = MaterialShapes.Square,
                    interactionSource = backInteractionSource,
                ),
            interactionSource = backInteractionSource,
            colors =
                IconButtonDefaults.iconButtonColors(colorScheme.secondary, colorScheme.onSecondary),
        ) {
            PolygonIconRipple(backInteractionSource) {
                Icon(painterResource(Res.drawable.ic_back), contentDescription = "Close queue")
            }
        }
    }
}

/** Center content shared by the player bar and the standalone queue. */
@Composable
internal fun QueueActionButtons(
    repeatMode: RepeatMode,
    shuffle: Boolean,
    timerActive: Boolean,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onTimer: () -> Unit,
    interactive: Boolean,
    modifier: Modifier = Modifier,
) {
    PlayerIconButtonGroup(
        buttons = listOf(
            PlayerIconButton(
                "Shuffle",
                if (shuffle) Res.drawable.ic_shuffle_on else Res.drawable.ic_shuffle,
                onShuffle,
            ),
            PlayerIconButton(
                "Repeat",
                when (repeatMode) {
                    RepeatMode.Off -> Res.drawable.ic_repeat
                    RepeatMode.All -> Res.drawable.ic_repeat_on
                    RepeatMode.One -> Res.drawable.ic_repeat_one_on
                },
                onRepeat,
            ),
            PlayerIconButton(
                label = "Timer",
                icon = Res.drawable.ic_timer,
                onClick = onTimer,
                selected = timerActive,
            ),
        ),
        interactive = interactive,
        modifier = modifier,
    )
}

internal data class PlayerIconButton(
    val label: String,
    val icon: DrawableResource,
    val onClick: () -> Unit,
    val selected: Boolean? = null,
)

internal val PlayerButtonGroupInnerCornerRadius = 8.dp

@Composable
internal fun PlayerIconButtonGroup(
    buttons: List<PlayerIconButton>,
    interactive: Boolean,
    modifier: Modifier = Modifier,
    middleItem: (ButtonGroupScope.() -> Unit)? = null,
) {
    ButtonGroup(
        overflowIndicator = {
            ButtonGroupDefaults.OverflowIndicator(
                it,
                enabled = interactive,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = playerItemContentColor.copy(alpha = 0.1f),
                    contentColor = playerItemContentColor,
                ),
            )
        },
        expandedRatio = 0.12f,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        buttons.forEachIndexed { index, button ->
            if (index == 1) middleItem?.invoke(this)
            customItem(
                {
                    PlayerGroupIconButton(
                        button = button,
                        index = index,
                        lastIndex = buttons.lastIndex,
                        interactive = interactive,
                        modifier = if (middleItem == null) Modifier.weight(1f) else Modifier.width(64.dp),
                    )
                },
                { state ->
                    DropdownMenuItem(
                        text = { Text(button.label) },
                        onClick = { button.onClick(); state.dismiss() },
                        enabled = interactive,
                    )
                },
            )
        }
    }
}

@Composable
private fun ButtonGroupScope.PlayerGroupIconButton(
    button: PlayerIconButton,
    index: Int,
    lastIndex: Int,
    interactive: Boolean,
    modifier: Modifier,
) {
    val source = remember { MutableInteractionSource() }
    val buttonShape = when (index) {
        0 -> RoundedCornerShape(
            topStart = 24.dp,
            bottomStart = 24.dp,
            topEnd = PlayerButtonGroupInnerCornerRadius,
            bottomEnd = PlayerButtonGroupInnerCornerRadius,
        )
        lastIndex -> RoundedCornerShape(
            topStart = PlayerButtonGroupInnerCornerRadius,
            bottomStart = PlayerButtonGroupInnerCornerRadius,
            topEnd = 24.dp,
            bottomEnd = 24.dp,
        )
        else -> RoundedCornerShape(PlayerButtonGroupInnerCornerRadius)
    }
    val semanticsModifier = if (button.selected == null) Modifier else Modifier.semantics {
        role = Role.RadioButton
        this.selected = button.selected
    }
    val contentPadding = when (index) {
        0 -> PaddingValues(start = 4.dp)
        lastIndex -> PaddingValues(end = 4.dp)
        else -> PaddingValues(0.dp)
    }
    Button(
        onClick = button.onClick,
        enabled = interactive,
        interactionSource = source,
        shape = buttonShape,
        modifier = modifier
            .height(playerBottomBarControlSize)
            .animateWidth(source)
            .then(semanticsModifier),
        contentPadding = contentPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (button.selected == true) colorScheme.secondary
            else playerItemContentColor.copy(alpha = 0.1f),
            contentColor = if (button.selected == true) colorScheme.onSecondary
            else playerItemContentColor,
        ),
    ) {
        SwitchingIcon(icon = button.icon, contentDescription = button.label)
    }
}

@Composable
private fun QueueEntryRow(
    rowHeight: Dp,
    media: PlayableMedia?,
    index: Int,
    listCoordinates: () -> LayoutCoordinates?,
    playing: Boolean,
    playbackActive: Boolean,
    enabled: Boolean,
    editable: Boolean,
    onClick: () -> Unit,
    onDragStart: () -> Unit = {},
    onDrag: (Float, Float?) -> Unit = { _, _ -> },
    onDragEnd: () -> Unit = {},
) {
    val customCover = if (media?.artworkUri == null) media?.sourceTrack?.cover as? ImageSource.Custom else null
    val resolvedCustomCover = customCover?.let { rememberResolvedCustomImage(it, media?.extensionId) }
    val coverUrl = media?.artworkUri
        ?: (resolvedCustomCover as? ImageSource.Url)?.url
        ?: (resolvedCustomCover as? ImageSource.Uri)?.uri
    val cover = rememberPlayerArtwork(coverUrl, 48.dp, generateTheme = false)?.bitmap
    val latestDragStart by rememberUpdatedState(onDragStart)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    val latestListCoordinates by rememberUpdatedState(listCoordinates)
    val handleCoordinates = remember { QueueCoordinates() }
    Row(
        modifier =
            Modifier.fillMaxWidth().height(rowHeight)
                .clickable(enabled = enabled && !playing, onClick = onClick)
                .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlayerArtwork(
            bitmap = cover,
            contentDescription = "${media?.album ?: "Album"} cover art",
            outlineRadius = 4.dp,
            placeholderContainerColor = colorScheme.surfaceVariant,
            placeholderIconTint = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            crossfade = false,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(4.dp)),
        ) {
            if (playing) PlayingBarsCoverOverlay(animating = playbackActive)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            val mergedStyle = LocalTextStyle.current.merge(typography.labelLarge)
            val artistText = media.displayArtistOrNull()
            Text(
                media?.title ?: "Unknown track",
                fontWeight = FontWeight.Bold,
                style = mergedStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (artistText != null) {
                Text(
                    artistText,
                    color = LocalContentColor.current.copy(0.66f),
                    fontWeight = FontWeight.Normal,
                    style = mergedStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (editable) {
            QueueDragHandle(
                index = index,
                trackTitle = media?.title ?: "track",
                enabled = enabled,
                handleCoordinates = handleCoordinates,
                listCoordinates = { latestListCoordinates() },
                onDragStart = { latestDragStart() },
                onDrag = { delta, pointerY -> latestDrag(delta, pointerY) },
                onDragEnd = { latestDragEnd() },
            )
        }
    }
}

@Composable
private fun QueueDragHandle(
    index: Int,
    trackTitle: String,
    enabled: Boolean,
    handleCoordinates: QueueCoordinates,
    listCoordinates: () -> LayoutCoordinates?,
    onDragStart: () -> Unit,
    onDrag: (Float, Float?) -> Unit,
    onDragEnd: () -> Unit,
) {
    val currentListCoordinates by rememberUpdatedState(listCoordinates)
    val currentDragStart by rememberUpdatedState(onDragStart)
    val currentDrag by rememberUpdatedState(onDrag)
    val currentDragEnd by rememberUpdatedState(onDragEnd)
    Box(
        modifier = Modifier
            .height(48.dp)
            .width(32.dp)
            .semantics { contentDescription = "Drag to reorder $trackTitle" }
            .onGloballyPositioned { handleCoordinates.value = it }
            .pointerInput(index, enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    orientationLock = null,
                    shouldAwaitTouchSlop = { false },
                    onDragStart = { _, _, _ -> currentDragStart() },
                    onDragEnd = { currentDragEnd() },
                    onDragCancel = { currentDragEnd() },
                    onDrag = { change, amount ->
                        change.consume()
                        val list = currentListCoordinates()
                        val handle = handleCoordinates.value
                        val attached = list?.isAttached == true && handle?.isAttached == true
                        val pointerY = if (attached) list.localPositionOf(handle, change.position).y else null
                        currentDrag(amount.y, pointerY)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_drag_indicator),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant.copy(0.5f),
        )
    }
}

@Composable
private fun QueueGroupStickyHeader(
    group: PlayerQueue,
    currentEntryId: Int,
    interactive: Boolean,
    editable: Boolean,
    canRemoveGroup: Boolean,
    headerHeight: Dp,
    listState: LazyListState,
    measureModifier: Modifier,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    onRemoveGroup: () -> Unit,
) {
    val backStack = LocalMainBackStack.current
    val extensionComponent = LocalExtensionComponent.current
    val playerSheet = LocalPlayerSheet.current
    val canOpenSource = canNavigateToQueueSource(group.source)
    val sourceIcon = queueSourceIconOrNull(group.source)
    val openSourceModifier = if (canOpenSource) {
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = interactive) {
                navigateToQueueSource(
                    source = group.source,
                    backStack = backStack,
                    extensionComponent = extensionComponent,
                    onBeforeNavigate = { playerSheet?.collapse() },
                )
            }
            .padding(horizontal = 4.dp, vertical = 2.dp)
    } else {
        Modifier
    }
    Row(
        modifier = measureModifier
            .fillMaxWidth()
            .height(headerHeight)
            .stickyHeaderEdgeMask(listState, "queue-group-${group.id}", headerOffset = headerOffset)
            .padding(start = if (canOpenSource) 16.dp else 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .then(openSourceModifier),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (sourceIcon != null) {
                    Icon(
                        painter = painterResource(sourceIcon),
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                FadedMarqueeBox(
                    active = interactive,
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    Text(
                        group.title,
                        style = typography.titleMedium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (canOpenSource) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Text(
                formatQueueGroupSubtitle(group, currentEntryId),
                style = typography.labelMedium,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (editable && canRemoveGroup) IconButton(
            enabled = interactive,
            onClick = onRemoveGroup,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_delete),
                contentDescription = "Clear ${group.title} queue",
            )
        }
    }
}

internal fun formatQueueSongCount(count: Int, hasMorePages: Boolean): String = when {
    hasMorePages -> "$count+ songs"
    count == 1 -> "1 song"
    else -> "$count songs"
}

private fun formatQueueGroupSubtitle(group: PlayerQueue, currentEntryId: Int): String =
    buildString {
        append(formatQueueSongCount(group.entryIds.size, group.hasMorePages))
        if (currentEntryId in group.entryIds) append(" · Playing")
        if (group.shuffleEnabled) append(" · Shuffled")
        if (group.repeatMode != RepeatMode.Off) append(" · Repeat ${group.repeatMode.name}")
    }

/** Clip radii are physical lengths, so spring overshoot must stop at zero. */
internal fun queueEntryShape(top: Dp, bottom: Dp): RoundedCornerShape = RoundedCornerShape(
    topStart = top.coerceAtLeast(0.dp),
    topEnd = top.coerceAtLeast(0.dp),
    bottomStart = bottom.coerceAtLeast(0.dp),
    bottomEnd = bottom.coerceAtLeast(0.dp),
)

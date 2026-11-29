package dev.brahmkshatriya.echo.app.ui.player

import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode as AnimationRepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.app.ui.player.artwork.rememberPlayerArtwork
import dev.brahmkshatriya.echo.app.ui.components.FastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.ScrollbarState
import dev.brahmkshatriya.echo.app.ui.components.scrollbarStateValue
import dev.brahmkshatriya.echo.app.ui.components.PolygonIconRipple
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.components.clipToMaterialGroupViewport
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.player.artwork.grayCoverOutline
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_drag_indicator
import echo.client.generated.resources.ic_delete
import echo.client.generated.resources.ic_edit
import echo.client.generated.resources.ic_playlist_play
import echo.client.generated.resources.ic_playlist_remove
import echo.client.generated.resources.ic_repeat
import echo.client.generated.resources.ic_repeat_on
import echo.client.generated.resources.ic_repeat_one_on
import echo.client.generated.resources.ic_shuffle
import echo.client.generated.resources.ic_shuffle_on
import echo.client.generated.resources.ic_timer
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt

private class QueueCoordinates {
    var value: LayoutCoordinates? = null
}

private data class QueueDrag(
    val entryId: Int,
    val from: Int,
    val to: Int,
    val order: List<Int>,
    val scrollOffset: Int,
    val distance: Float = 0f,
    val pointerY: Float? = null,
    val settling: Boolean = false,
    val committedOrder: List<Int>? = null,
) {
    fun moved(delta: Float, scrollOffset: Int, stridePx: Float, bounds: IntRange): QueueDrag {
        val distance = distance + delta + scrollOffset - this.scrollOffset
        return copy(
            distance = distance,
            scrollOffset = scrollOffset,
            to = (from + (distance / stridePx).roundToInt()).coerceIn(bounds),
        )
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
    val trackItemIndex = remember(queueGroups, entriesInOrder, currentEntryId) {
        val groupIndex = queueGroups.indexOfFirst { currentEntryId in it.entryIds }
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
            val (index, itemOffset) = model.positionAt(offset)
            listState.requestScrollToItem(index, itemOffset)
        }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var drag by remember { mutableStateOf<QueueDrag?>(null) }
    val listCoordinates = remember { QueueCoordinates() }
    val currentListCoordinates = remember { { listCoordinates.value } }
    val settleJob = remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(editable) {
        if (!editable) {
            settleJob.value?.cancel()
            drag = null
        }
    }
    val stridePx = geometry.rowHeightPx.toFloat()
    val edgeZonePx = with(LocalDensity.current) { 80.dp.toPx() }
    val stickyHeaderPx = with(density) { headerHeight.toPx() }
    val maxAutoScrollPxPerSecond = with(LocalDensity.current) { 680.dp.toPx() }
    val movementSpring = motionScheme.defaultSpatialSpec<Float>()
    val neighborPosition = remember(drag?.entryId, drag?.from) {
        Animatable((drag?.from ?: 0).toFloat())
    }
    LaunchedEffect(drag?.entryId, drag?.to) {
        drag?.let { neighborPosition.animateTo(it.to.toFloat(), movementSpring) }
    }
    val groupDragProgress = queueGroups.associate { group ->
        group.id to key(group.id) {
            animateFloatAsState(
                targetValue = if (drag?.entryId in group.entryIds) 1f else 0f,
                animationSpec = motionScheme.defaultEffectsSpec(),
                label = "Queue group corners",
            )
        }
    }
    // Queue controls stay available during a drag. An external order change (for example
    // shuffle or removing a group) invalidates that drag rather than freezing stale rows.
    LaunchedEffect(entriesInOrder) {
        if (drag?.let { it.order != entriesInOrder && it.committedOrder != entriesInOrder } == true) {
            settleJob.value?.cancel()
            drag = null
        }
    }
    val safeDrawing =
        if (embedded) PaddingValues.Zero else WindowInsets.safeDrawing.asPaddingValues()
    val currentQueueGroups by rememberUpdatedState(queueGroups)
    val currentEdgeZonePx by rememberUpdatedState(edgeZonePx)
    val currentStickyHeaderPx by rememberUpdatedState(stickyHeaderPx)
    val currentMaxAutoScrollPxPerSecond by rememberUpdatedState(maxAutoScrollPxPerSecond)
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
                (scroll.toFloat() / maxScroll).coerceIn(0f, 1f) * (1f - thumbSize)
            )
        }.collect(scrollbarState::onScroll)
    }
    LaunchedEffect(listState, geometry, drag?.entryId, drag?.settling) {
        if (drag?.settling != false) return@LaunchedEffect
        snapshotFlow {
            geometry.scrollOffset(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset
            )
        }.collect { scrollOffset ->
            val active = drag ?: return@collect
            if (active.settling || active.order != controls.playbackOrder) return@collect
            val groupIndex = currentQueueGroups.indexOfFirst { active.entryId in it.entryIds }
            if (groupIndex < 0) return@collect
            val groupStart = geometry.headerIndices[groupIndex] - groupIndex
            val groupEnd = groupStart + currentQueueGroups[groupIndex].entryIds.size
            drag = active.moved(0f, scrollOffset, stridePx, groupStart until groupEnd)
        }
    }
    LaunchedEffect(listState, drag?.entryId, drag?.settling, interactive) {
        if (!interactive || drag?.settling != false) return@LaunchedEffect
        var previousFrame = withFrameNanos { it }
        while (true) {
            val frame = withFrameNanos { it }
            val elapsedSeconds = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            previousFrame = frame
            val active = drag ?: break
            if (active.settling) break
            val pointerY = active.pointerY ?: continue
            val groups = currentQueueGroups
            val viewportHeight = listState.layoutInfo.viewportSize.height.toFloat()
            if (viewportHeight <= 0f) continue
            val upperEdge = currentStickyHeaderPx + currentEdgeZonePx
            val lowerEdge = viewportHeight - currentEdgeZonePx
            val speedFraction =
                when {
                    pointerY < upperEdge ->
                        -((upperEdge - pointerY) / currentEdgeZonePx).coerceIn(0f, 1f)

                    pointerY > lowerEdge ->
                        ((pointerY - lowerEdge) / currentEdgeZonePx).coerceIn(0f, 1f)

                    else -> 0f
                }
            if (speedFraction == 0f) continue
            val groupIndex = groups.indexOfFirst { active.entryId in it.entryIds }
            if (groupIndex < 0) continue
            val group = groups[groupIndex]
            val headerIndex = geometry.headerIndices[groupIndex]
            val lastEntryIndex = headerIndex + group.entryIds.size
            val layoutInfo = listState.layoutInfo
            val requestedScroll = speedFraction * currentMaxAutoScrollPxPerSecond * elapsedSeconds
            val boundedScroll =
                if (requestedScroll < 0f)
                    when {
                        listState.firstVisibleItemIndex < headerIndex -> 0f
                        listState.firstVisibleItemIndex == headerIndex ->
                            requestedScroll.coerceAtLeast(
                                -listState.firstVisibleItemScrollOffset.toFloat()
                            )

                        else -> requestedScroll
                    }
                else {
                    val lastItem =
                        layoutInfo.visibleItemsInfo.firstOrNull {
                            it.key == "queue-entry-${group.entryIds.last()}"
                        }
                    when {
                        lastItem != null ->
                            requestedScroll.coerceAtMost(
                                (lastItem.offset + lastItem.size - layoutInfo.viewportEndOffset)
                                    .coerceAtLeast(0)
                                    .toFloat()
                            )

                        layoutInfo.visibleItemsInfo.any { it.index > lastEntryIndex } -> 0f
                        else -> requestedScroll
                    }
                }
            if (boundedScroll == 0f) continue
            listState.scrollBy(boundedScroll)
        }
    }
    Scaffold(
        modifier = if (embedded) modifier else modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            if (!embedded) ScaledTopAppBar(
                modifier = Modifier.padding(top = safeDrawing.calculateTopPadding()),
                title = "Queue",
                subtitle = "${entriesInOrder.size} songs · ${queueGroups.size} queues",
                actions = {
                    IconButton(
                        enabled = interactive && queueGroups.isNotEmpty(),
                        onClick = {
                            settleJob.value?.cancel()
                            drag = null
                            onBack()
                            controls.clearQueue()
                        },
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_playlist_remove),
                            contentDescription = "Clear all queues",
                        )
                    }
                },
                windowInsets = WindowInsets(0.dp),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            if (!embedded) QueueActionBar(
                repeatMode = controls.repeatMode,
                shuffle = controls.shuffleEnabled,
                onShuffle = { controls.setShuffle(!controls.shuffleEnabled, currentEntryId) },
                onRepeat = { controls.repeatMode = controls.repeatMode.next() },
                onRadio = { controls.updateRadioEnabled(!controls.radioEnabled) },
                interactive = interactive,
                onBack = onBack,
                modifier = Modifier.padding(8.dp)
                    .padding(bottom = safeDrawing.calculateBottomPadding()),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).clipToBounds()) {
            var viewportHeight by remember { mutableIntStateOf(0) }
            val followTrack = interactive && drag == null
            LaunchedEffect(followTrack, currentEntryId, trackItemIndex, viewportHeight, geometry) {
                if (!followTrack || trackItemIndex == null || viewportHeight <= 0) return@LaunchedEffect
                trackPosition.animateIfChanged(currentEntryId) {
                    val offset = trackOffset(viewportHeight)
                    val destination = geometry.scrollOffset(trackItemIndex, offset)
                        .coerceAtMost((geometry.contentHeightPx - viewportHeight).coerceAtLeast(0))
                    val current = geometry.scrollOffset(
                        listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset,
                    )
                    val distance = destination - current
                    if (abs(distance) > viewportHeight) {
                        listState.animateScrollToItem(trackItemIndex, offset)
                    } else if (distance != 0) {
                        listState.animateScrollBy(distance.toFloat(), tween(220, easing = FastOutSlowInEasing))
                    }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().layout { measurable, constraints ->
                    if ((interactive || preparePosition) && drag == null &&
                        trackItemIndex != null && constraints.hasBoundedHeight && constraints.maxHeight > 0
                    ) {
                        trackPosition.positionInitially(currentEntryId) {
                            // Opening the queue composes its rows at the anchor on the first measure.
                            Snapshot.withoutReadObservation {
                                listState.requestScrollToItem(trackItemIndex, trackOffset(constraints.maxHeight))
                            }
                        }
                    }
                    val list = measurable.measure(constraints)
                    layout(list.width, list.height) { list.placeRelative(0, 0) }
                }.onSizeChanged { viewportHeight = it.height }
                    .onGloballyPositioned { listCoordinates.value = it },
                userScrollEnabled = interactive && drag == null,
            ) {
                queueGroups.forEachIndexed { groupIndex, group ->
                    val groupStart = geometry.headerIndices[groupIndex] - groupIndex
                    val groupEnd = groupStart + group.entryIds.size
                    val groupEntries = entriesInOrder.subList(groupStart, groupEnd)
                    val groupKeys = groupEntries.mapTo(mutableSetOf()) { "queue-entry-$it" }
                    val firstEntryKey = groupEntries.firstOrNull()?.let { "queue-entry-$it" } ?: ""
                    val lastEntryKey = groupEntries.lastOrNull()?.let { "queue-entry-$it" } ?: ""
                    stickyHeader(key = "queue-group-${group.id}", contentType = "queue-group") {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .height(headerHeight)
                                .stickyHeaderEdgeMask(listState, "queue-group-${group.id}")
                                .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    group.title, style = typography.titleMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    buildString {
                                        append("${group.entryIds.size} songs")
                                        if (currentEntryId in group.entryIds) append(" · Playing")
                                        if (group.shuffleEnabled) append(" · Shuffled")
                                        if (group.repeatMode != RepeatMode.Off)
                                            append(" · Repeat ${group.repeatMode.name}")
                                    },
                                    style = typography.labelMedium,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (editable) IconButton(
                                enabled = interactive,
                                onClick = {
                                    settleJob.value?.cancel()
                                    drag = null
                                    controls.removeQueueGroup(group.id)
                                },
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_delete),
                                    contentDescription = "Clear ${group.title} queue",
                                )
                            }
                        }
                    }
                    itemsIndexed(
                        items = groupEntries,
                        key = { _, entryId -> "queue-entry-$entryId" },
                        contentType = { _, _ -> "queue-entry" },
                    ) { localIndex, entryId ->
                        val index = groupStart + localIndex
                        val active = drag
                        val originalIndex = remember(active?.order, entryId, index) {
                            active?.order?.indexOf(entryId) ?: index
                        }
                        var placedY by remember { mutableFloatStateOf(0f) }
                        val pinnableContainer = LocalPinnableContainer.current
                        DisposableEffect(active?.entryId == entryId, pinnableContainer) {
                            val pin =
                                if (active?.entryId == entryId) pinnableContainer?.pin() else null
                            onDispose { pin?.release() }
                        }
                        val topEdge = localIndex == 0
                        val bottomEdge = localIndex == groupEntries.lastIndex
                        val rounding = groupDragProgress.getValue(group.id).value
                        val groupRadius = 20.dp - 14.dp * rounding
                        val isDragged = active?.entryId == entryId
                        // Lifting removes the group clip. Preserve the exposed edge's
                        // visible radius in the item shape before animating it to 6dp.
                        val edgeRadius = if (isDragged) groupRadius else 6.dp * rounding
                        val topCorner = if (topEdge) edgeRadius else 6.dp
                        val bottomCorner = if (bottomEdge) edgeRadius else 6.dp
                        // Keep desired positions independent of LazyColumn's current placement,
                        // including the handoff from translated rows to the committed order.
                        val rowTranslationY = {
                            if (
                                active == null ||
                                (active.order != entriesInOrder && active.committedOrder != entriesInOrder) ||
                                active.from !in groupStart until groupEnd
                            ) 0f else {
                                val displacement = when {
                                    active.entryId == entryId -> {
                                        val scroll = geometry.scrollOffset(
                                            listState.firstVisibleItemIndex,
                                            listState.firstVisibleItemScrollOffset,
                                        )
                                        val pendingScroll =
                                            if (active.settling) 0 else scroll - active.scrollOffset
                                        active.distance + pendingScroll
                                    }

                                    originalIndex > active.from ->
                                        -(neighborPosition.value - (originalIndex - 1)).coerceIn(
                                            0f,
                                            1f
                                        ) * stridePx

                                    originalIndex < active.from ->
                                        ((originalIndex + 1) - neighborPosition.value).coerceIn(
                                            0f,
                                            1f
                                        ) * stridePx

                                    else -> 0f
                                }
                                val scroll = geometry.scrollOffset(
                                    listState.firstVisibleItemIndex,
                                    listState.firstVisibleItemScrollOffset,
                                )
                                val logicalY =
                                    geometry.scrollOffset(
                                        originalIndex + groupIndex + 1,
                                        0
                                    ) - scroll
                                logicalY + displacement - placedY
                            }
                        }
                        val rowShape = remember(topCorner, bottomCorner) {
                            queueEntryShape(topCorner, bottomCorner)
                        }
                        Box(
                            modifier =
                                Modifier.zIndex(if (active?.entryId == entryId) 1f else 0f)
                                    .onPlaced { placedY = it.positionInParent().y }
                                    .padding(horizontal = PlayerQueueRowHorizontalPadding),
                        ) {
                            Box(
                                modifier =
                                    Modifier.offset { IntOffset(0, rowTranslationY().roundToInt()) }
                                        .padding(bottom = if (bottomEdge) 0.dp else 3.dp)
                                        .clipToMaterialGroupViewport(
                                            lazyListState = listState,
                                            itemKey = "queue-entry-$entryId",
                                            itemKeys = groupKeys,
                                            firstKey = firstEntryKey,
                                            lastKey = lastEntryKey,
                                            radius = groupRadius,
                                            groupItemIndices =
                                                (groupStart + groupIndex + 1)..(groupEnd + groupIndex),
                                            itemOffsetY = {
                                                placedY + rowTranslationY().roundToInt()
                                            },
                                            clipToGroupBounds = !isDragged,
                                        )
                                        .clip(rowShape)
                                        .background(colorScheme.surface),
                            ) {
                                QueueEntryRow(
                                    rowHeight = rowHeight,
                                    media = controls.mediaFor(entryId),
                                    index = entryId,
                                    listCoordinates = currentListCoordinates,
                                    playing = entryId == currentEntryId,
                                    playbackActive = controls.isPlaying && interactive,
                                    enabled = interactive,
                                    editable = editable,
                                    onClick = {
                                        if (entryId != currentEntryId) onEntrySelected(entryId)
                                    },
                                    onDragStart = {
                                        val previous = drag
                                        if (previous == null || previous.settling) {
                                            val previousOrder = controls.playbackOrder
                                            val completingMove =
                                                previous?.settling == true &&
                                                        previous.order == previousOrder &&
                                                        previous.to != previous.from
                                            val nextOrder =
                                                if (completingMove)
                                                    previousOrder.toMutableList().apply {
                                                        add(previous.to, removeAt(previous.from))
                                                    }
                                                else previousOrder
                                            val nextIndex = nextOrder.indexOf(entryId)
                                            if (nextIndex >= 0) {
                                                val visibleIndex = listState.firstVisibleItemIndex
                                                val visibleOffset =
                                                    listState.firstVisibleItemScrollOffset
                                                settleJob.value?.cancel()
                                                settleJob.value = null
                                                Snapshot.withMutableSnapshot {
                                                    if (completingMove)
                                                        controls.moveQueueEntry(
                                                            previous.entryId,
                                                            previous.to,
                                                        )
                                                    drag =
                                                        QueueDrag(
                                                            entryId = entryId,
                                                            from = nextIndex,
                                                            to = nextIndex,
                                                            order = nextOrder,
                                                            scrollOffset = geometry.scrollOffset(
                                                                visibleIndex, visibleOffset,
                                                            ),
                                                        )
                                                }
                                                if (completingMove)
                                                    listState.requestScrollToItem(
                                                        visibleIndex,
                                                        visibleOffset,
                                                    )
                                            }
                                        }
                                    },
                                    onDrag = { delta, pointerY ->
                                        val gesture = drag
                                        if (
                                            gesture?.entryId == entryId && !gesture.settling &&
                                            gesture.order == controls.playbackOrder
                                        ) {
                                            val scroll = geometry.scrollOffset(
                                                listState.firstVisibleItemIndex,
                                                listState.firstVisibleItemScrollOffset,
                                            )
                                            drag = gesture.moved(
                                                delta, scroll, stridePx, groupStart until groupEnd,
                                            ).copy(pointerY = pointerY)
                                        }
                                    },
                                    onDragEnd = {
                                        val active = drag
                                        if (
                                            active?.entryId == entryId && !active.settling &&
                                            active.order == controls.playbackOrder
                                        ) {
                                            val scroll = geometry.scrollOffset(
                                                listState.firstVisibleItemIndex,
                                                listState.firstVisibleItemScrollOffset,
                                            )
                                            val gesture = active.moved(
                                                0f, scroll, stridePx, groupStart until groupEnd,
                                            )
                                            if (gesture.distance == 0f && gesture.to == gesture.from) {
                                                drag = null
                                            } else {
                                                drag = gesture.copy(settling = true)
                                                settleJob.value =
                                                    scope.launch {
                                                        val destination =
                                                            (gesture.to - gesture.from) * stridePx
                                                        Animatable(gesture.distance).animateTo(
                                                            destination,
                                                            movementSpring,
                                                        ) {
                                                            if (
                                                                drag?.entryId == entryId &&
                                                                drag?.settling == true
                                                            )
                                                                drag = drag?.copy(distance = value)
                                                        }
                                                        // A newly revealed neighbor can still be moving
                                                        // when the dragged row finishes landing.
                                                        snapshotFlow {
                                                            !neighborPosition.isRunning &&
                                                                    neighborPosition.value == gesture.to.toFloat()
                                                        }.first { it }
                                                        if (
                                                            drag?.entryId == entryId &&
                                                            drag?.settling == true &&
                                                            gesture.order == controls.playbackOrder
                                                        ) {
                                                            val moved = gesture.to != gesture.from
                                                            val visibleIndex =
                                                                listState.firstVisibleItemIndex
                                                            val scrollOffset =
                                                                listState.firstVisibleItemScrollOffset
                                                            if (moved) {
                                                                val committedOrder =
                                                                    gesture.order.toMutableList()
                                                                        .apply {
                                                                            add(
                                                                                gesture.to,
                                                                                removeAt(gesture.from)
                                                                            )
                                                                        }
                                                                Snapshot.withMutableSnapshot {
                                                                    // Preserve the viewport and the settled pixels while
                                                                    // both lazy layouts apply the new playback order.
                                                                    listState.requestScrollToItem(
                                                                        visibleIndex,
                                                                        scrollOffset
                                                                    )
                                                                    drag =
                                                                        drag?.copy(committedOrder = committedOrder)
                                                                    controls.moveQueueEntry(
                                                                        entryId,
                                                                        gesture.to,
                                                                    )
                                                                }
                                                                val expectedKeys =
                                                                    controls.queues.flatMap { queue ->
                                                                        listOf("queue-group-${queue.id}") +
                                                                                queue.entryIds.map { "queue-entry-$it" }
                                                                    }
                                                                snapshotFlow {
                                                                    val layout =
                                                                        listState.layoutInfo
                                                                    layout.totalItemsCount == expectedKeys.size &&
                                                                            layout.visibleItemsInfo.isNotEmpty() &&
                                                                            layout.visibleItemsInfo.all {
                                                                                expectedKeys.getOrNull(
                                                                                    it.index
                                                                                ) == it.key
                                                                            }
                                                                }.first { it }
                                                            }
                                                            if (drag?.entryId == entryId) drag =
                                                                null
                                                        }
                                                    }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (interactive &&
                (listState.canScrollBackward || listState.canScrollForward)
            )
                FastScrollbar(
                    modifier = Modifier.align(Alignment.TopEnd)
                        .fillMaxHeight()
                        .padding(end = safeDrawing.calculateEndPadding(LocalLayoutDirection.current))
                        .padding(vertical = 4.dp),
                    state = scrollbarState,
                    scrollInProgress = listState.isScrollInProgress,
                    onThumbMoved = onThumbMoved,
                )
        }
    }
}

@Composable
internal fun QueueActionBar(
    repeatMode: RepeatMode,
    shuffle: Boolean,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onRadio: () -> Unit,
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
        val isEditMode = remember { mutableStateOf(false) }
        FilledIconToggleButton(
            checked = isEditMode.value,
            onCheckedChange = { isEditMode.value = it },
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
                    checked = isEditMode.value,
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
            onShuffle = onShuffle,
            onRepeat = onRepeat,
            onRadio = onRadio,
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
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onRadio: () -> Unit,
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
            PlayerIconButton("Timer", Res.drawable.ic_timer, onRadio),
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
        buttons.forEachIndexed { index, (label, icon, onActivate, selected) ->
            if (index == 1) middleItem?.invoke(this)
            customItem(
                {
                    val source = remember { MutableInteractionSource() }
                    val buttonShape =
                        when (index) {
                            0 ->
                                RoundedCornerShape(
                                    topStart = 24.dp,
                                    bottomStart = 24.dp,
                                    topEnd = PlayerButtonGroupInnerCornerRadius,
                                    bottomEnd = PlayerButtonGroupInnerCornerRadius,
                                )

                            buttons.lastIndex ->
                                RoundedCornerShape(
                                    topStart = PlayerButtonGroupInnerCornerRadius,
                                    bottomStart = PlayerButtonGroupInnerCornerRadius,
                                    topEnd = 24.dp,
                                    bottomEnd = 24.dp,
                                )

                            else -> RoundedCornerShape(PlayerButtonGroupInnerCornerRadius)
                        }
                    val width = if (middleItem == null) Modifier.weight(1f) else Modifier.width(64.dp)
                    Button(
                        onClick = onActivate,
                        enabled = interactive,
                        interactionSource = source,
                        shape = buttonShape,
                        modifier =
                            width
                                .height(playerBottomBarControlSize)
                                .animateWidth(source)
                                .then(
                                    if (selected == null) Modifier else Modifier.semantics {
                                        role = Role.RadioButton
                                        this.selected = selected
                                    }
                                ),
                        contentPadding =
                            when (index) {
                                0 -> PaddingValues(start = 4.dp)
                                buttons.lastIndex -> PaddingValues(end = 4.dp)
                                else -> PaddingValues(0.dp)
                            },
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor =
                                    if (selected == true) colorScheme.secondary
                                    else playerItemContentColor.copy(alpha = 0.1f),
                                contentColor =
                                    if (selected == true) colorScheme.onSecondary
                                    else playerItemContentColor,
                            ),
                    ) {
                        SwitchingIcon(icon = icon, contentDescription = label)
                    }
                },
                {
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            onActivate()
                            it.dismiss()
                        },
                        enabled = interactive,
                    )
                },
            )
        }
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
    val coverUrl = media?.artworkUri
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
        Box(
            modifier =
                Modifier.size(48.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(colorScheme.surfaceVariant)
                    .grayCoverOutline(outlineColor = Color.Gray, outlineRadius = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(Res.drawable.ic_playlist_play),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
            )
            if (cover != null) {
                Image(
                    bitmap = cover,
                    contentDescription = "${media?.album ?: "Album"} cover art",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (playing) QueuePlayingCoverOverlay(playbackActive)
        }
        Column(Modifier.weight(1f)) {
            val mergedStyle = LocalTextStyle.current.merge(typography.labelLarge)
            Text(
                media?.title ?: "Unknown track",
                fontWeight = FontWeight.Bold,
                style = mergedStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                media?.artist ?: "Unknown artist",
                color = LocalContentColor.current.copy(0.66f),
                fontWeight = FontWeight.Normal,
                style = mergedStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (editable) Box(
            modifier =
                Modifier.height(48.dp)
                    .width(32.dp)
                    .semantics { contentDescription = "Drag to reorder ${media?.title ?: "track"}" }
                    .onGloballyPositioned { handleCoordinates.value = it }
                    .pointerInput(index, enabled) {
                        if (enabled)
                            detectDragGestures(
                                orientationLock = null,
                                shouldAwaitTouchSlop = { false },
                                onDragStart = { _, _, _ -> latestDragStart() },
                                onDragEnd = { latestDragEnd() },
                                onDragCancel = { latestDragEnd() },
                                onDrag = { change, amount ->
                                    change.consume()
                                    val list = latestListCoordinates()
                                    val handle = handleCoordinates.value
                                    val pointerY =
                                        if (list?.isAttached == true && handle?.isAttached == true)
                                            list.localPositionOf(handle, change.position).y
                                        else null
                                    latestDrag(amount.y, pointerY)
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
}

@Composable
private fun QueuePlayingCoverOverlay(playbackActive: Boolean) {
    val transition =
        if (playbackActive) rememberInfiniteTransition(label = "Queue playing bars") else null
    Row(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.52f)),
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { index ->
            val height =
                if (transition != null) {
                    val progress by transition.animateFloat(
                        initialValue = 0f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(
                                durationMillis = 400 + index * 135,
                                easing = FastOutSlowInEasing,
                            ),
                            repeatMode = AnimationRepeatMode.Reverse,
                            initialStartOffset = StartOffset(index * 120),
                        ),
                        label = "Queue playing bar $index",
                    )
                    (12f + 8f * progress).dp
                } else {
                    if (index == 1) 20.dp else 12.dp
                }
            Box(
                Modifier.width(4.dp).height(height)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White)
            )
        }
    }
}

/** Clip radii are physical lengths, so spring overshoot must stop at zero. */
internal fun queueEntryShape(top: Dp, bottom: Dp): RoundedCornerShape = RoundedCornerShape(
    topStart = top.coerceAtLeast(0.dp),
    topEnd = top.coerceAtLeast(0.dp),
    bottomStart = bottom.coerceAtLeast(0.dp),
    bottomEnd = bottom.coerceAtLeast(0.dp),
)

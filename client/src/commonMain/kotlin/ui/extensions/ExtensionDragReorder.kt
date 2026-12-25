package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.clipToMaterialGroupViewport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

internal class ExtensionListCoordinates {
    var value: LayoutCoordinates? = null
}

internal data class ExtensionDrag(
    val extensionId: String,
    val from: Int,
    val to: Int,
    val order: List<String>,
    val scrollOffset: Int,
    val distance: Float = 0f,
    val pointerY: Float? = null,
    val settling: Boolean = false,
    val committedOrder: List<String>? = null,
) {
    fun moved(delta: Float, scrollOffset: Int, stridePx: Float, bounds: IntRange): ExtensionDrag {
        val nextDistance = distance + delta + scrollOffset - this.scrollOffset
        return copy(
            distance = nextDistance,
            scrollOffset = scrollOffset,
            to = (from + (nextDistance / stridePx).roundToInt()).coerceIn(bounds),
        )
    }
}

internal fun LazyListState.groupOriginInParent(
    groupStartIndex: Int,
    groupSize: Int,
    stridePx: Float,
): Float? {
    val layout = layoutInfo
    val anchor = layout.visibleItemsInfo.firstOrNull {
        it.index in groupStartIndex until (groupStartIndex + groupSize)
    } ?: return null
    return anchor.offset + layout.beforeContentPadding - (anchor.index - groupStartIndex) * stridePx
}

internal fun mergeReorderedSubset(
    allIds: List<String>,
    reorderedSubsetIds: List<String>,
): List<String> {
    if (reorderedSubsetIds.size == allIds.size) return reorderedSubsetIds
    val subsetSet = reorderedSubsetIds.toHashSet()
    val nextIterator = reorderedSubsetIds.iterator()
    return allIds.map { id ->
        if (id in subsetSet && nextIterator.hasNext()) nextIterator.next() else id
    }
}

private fun extensionItemShape(top: Dp, bottom: Dp): RoundedCornerShape = RoundedCornerShape(
    topStart = top.coerceAtLeast(0.dp),
    topEnd = top.coerceAtLeast(0.dp),
    bottomStart = bottom.coerceAtLeast(0.dp),
    bottomEnd = bottom.coerceAtLeast(0.dp),
)

@Stable
internal class ExtensionDragController(
    private val extensionComponent: ExtensionComponent,
    private val listState: LazyListState,
    private val scope: CoroutineScope,
) {
    var drag by mutableStateOf<ExtensionDrag?>(null)
        internal set

    val isDragging: Boolean
        get() = drag != null

    internal var stridePx by mutableFloatStateOf(1f)
    internal var edgeZonePx by mutableFloatStateOf(1f)
    internal var maxAutoScrollPxPerSecond by mutableFloatStateOf(1f)
    internal var extensionIds by mutableStateOf<List<String>>(emptyList())
    internal var groupStartIndex by mutableIntStateOf(0)
    internal var movementSpring: FiniteAnimationSpec<Float>? = null
    internal var neighborPosition: Animatable<Float, AnimationVector1D>? = null
    internal var dragCornerProgressState: State<Float>? = null

    val dragCornerProgress: Float
        get() = dragCornerProgressState?.value ?: 0f

    private var settleJob: Job? = null

    fun cancelDrag() {
        settleJob?.cancel()
        settleJob = null
        drag = null
    }

    fun commitSettlingDrag() {
        val pending = drag
        if (pending != null && pending.settling && pending.committedOrder == null && pending.to != pending.from) {
            val committedOrder = pending.order.toMutableList().apply {
                add(pending.to, removeAt(pending.from))
            }
            extensionComponent.reorderExtensions(
                mergeReorderedSubset(
                    allIds = extensionComponent.extensions.map { it.id },
                    reorderedSubsetIds = committedOrder,
                ),
            )
        }
        cancelDrag()
    }

    fun invalidateIfOrderChanged(currentIds: List<String>) {
        if (drag?.let { it.order != currentIds && it.committedOrder != currentIds } == true) {
            cancelDrag()
        }
    }

    fun onDragStart(extensionId: String) {
        val previous = drag
        if (previous != null && !previous.settling) return

        val previousOrder = extensionIds
        val completingMove = previous?.settling == true &&
            previous.order == previousOrder &&
            previous.to != previous.from
        val nextOrder = if (completingMove) {
            previousOrder.toMutableList().apply {
                add(previous.to, removeAt(previous.from))
            }
        } else {
            previousOrder
        }
        val nextIndex = nextOrder.indexOf(extensionId)
        if (nextIndex < 0) return

        val visibleIndex = listState.firstVisibleItemIndex
        val visibleOffset = listState.firstVisibleItemScrollOffset
        val scrollOffset = currentScrollOffset(previousOrder.size) ?: 0
        settleJob?.cancel()
        settleJob = null
        Snapshot.withMutableSnapshot {
            if (completingMove) {
                extensionComponent.reorderExtensions(
                    mergeReorderedSubset(
                        allIds = extensionComponent.extensions.map { it.id },
                        reorderedSubsetIds = nextOrder,
                    ),
                )
            }
            drag = ExtensionDrag(
                extensionId = extensionId,
                from = nextIndex,
                to = nextIndex,
                order = nextOrder,
                scrollOffset = scrollOffset,
            )
        }
        if (completingMove) {
            listState.requestScrollToItem(visibleIndex, visibleOffset)
        }
    }

    fun onDrag(extensionId: String, delta: Float, pointerY: Float?) {
        val gesture = drag ?: return
        if (gesture.extensionId != extensionId || gesture.settling || gesture.order != extensionIds) return

        val scroll = currentScrollOffset(extensionIds.size) ?: gesture.scrollOffset
        drag = gesture.moved(
            delta = delta,
            scrollOffset = scroll,
            stridePx = stridePx,
            bounds = gesture.order.indices,
        ).copy(pointerY = pointerY)
    }

    fun onDragEnd(extensionId: String) {
        val activeDrag = drag ?: return
        if (activeDrag.extensionId != extensionId || activeDrag.settling || activeDrag.order != extensionIds) {
            return
        }

        val scroll = currentScrollOffset(extensionIds.size) ?: activeDrag.scrollOffset
        val gesture = activeDrag.moved(
            delta = 0f,
            scrollOffset = scroll,
            stridePx = stridePx,
            bounds = activeDrag.order.indices,
        )
        if (gesture.distance == 0f && gesture.to == gesture.from) {
            drag = null
            return
        }
        drag = gesture.copy(settling = true)
        settleJob = scope.launch { settleDrag(extensionId, gesture) }
    }

    fun rowTranslationY(extensionId: String, originalIndex: Int, placedY: Float): Float {
        val active = drag ?: return 0f
        if (active.order != extensionIds && active.committedOrder != extensionIds) return 0f

        val originY = listState.groupOriginInParent(
            groupStartIndex = groupStartIndex,
            groupSize = extensionIds.size,
            stridePx = stridePx,
        )
        val displacement = computeRowDisplacement(active, extensionId, originalIndex, originY)
        return if (originY == null) {
            displacement
        } else {
            val logicalY = originY + originalIndex * stridePx
            logicalY + displacement - placedY
        }
    }

    internal suspend fun trackAutoScrollAlignment() {
        snapshotFlow { currentScrollOffset(extensionIds.size) }.collect { scrollOffset ->
            val offset = scrollOffset ?: return@collect
            val active = drag ?: return@collect
            if (active.settling || active.order != extensionIds || active.order.isEmpty()) return@collect
            drag = active.moved(0f, offset, stridePx, active.order.indices)
        }
    }

    internal suspend fun runEdgeAutoScroll() {
        var previousFrame = withFrameNanos { it }
        while (true) {
            val frame = withFrameNanos { it }
            val elapsedSeconds = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            previousFrame = frame
            val active = drag ?: break
            if (active.settling) break
            val speedFraction = computeEdgeAutoScrollSpeed(active.pointerY)
            if (speedFraction != 0f) {
                listState.scrollBy(speedFraction * maxAutoScrollPxPerSecond * elapsedSeconds)
            }
        }
    }

    private fun computeRowDisplacement(
        active: ExtensionDrag,
        extensionId: String,
        originalIndex: Int,
        originY: Float?,
    ): Float = when {
        active.extensionId == extensionId -> {
            val currentScroll = originY?.let { -it.roundToInt() } ?: active.scrollOffset
            val pendingScroll = if (active.settling) 0 else currentScroll - active.scrollOffset
            active.distance + pendingScroll
        }

        originalIndex > active.from -> {
            val neighborVal = neighborPosition?.value ?: active.from.toFloat()
            -(neighborVal - (originalIndex - 1)).coerceIn(0f, 1f) * stridePx
        }

        originalIndex < active.from -> {
            val neighborVal = neighborPosition?.value ?: active.from.toFloat()
            ((originalIndex + 1) - neighborVal).coerceIn(0f, 1f) * stridePx
        }

        else -> 0f
    }

    private fun computeEdgeAutoScrollSpeed(pointerY: Float?): Float {
        if (pointerY == null) return 0f
        val viewportHeight = listState.layoutInfo.viewportSize.height.toFloat()
        if (viewportHeight <= 0f) return 0f

        val stickyHeaderBottom = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.key == "all-extensions-header" && it.offset <= 0 }
            ?.let { (it.offset + it.size).coerceAtLeast(0).toFloat() }
            ?: 0f
        val upperEdge = stickyHeaderBottom + edgeZonePx
        return when {
            pointerY < upperEdge -> -((upperEdge - pointerY) / edgeZonePx).coerceIn(0f, 1f)
            pointerY > viewportHeight - edgeZonePx ->
                ((pointerY - (viewportHeight - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
            else -> 0f
        }
    }

    private suspend fun settleDrag(extensionId: String, gesture: ExtensionDrag) {
        try {
            val spring = movementSpring
            val destination = (gesture.to - gesture.from) * stridePx
            if (spring != null) {
                Animatable(gesture.distance).animateTo(destination, spring) {
                    if (drag?.extensionId == extensionId && drag?.settling == true) {
                        drag = drag?.copy(distance = value)
                    }
                }
            }
            val neighbor = neighborPosition
            if (neighbor != null) {
                withTimeoutOrNull(750.milliseconds) {
                    snapshotFlow {
                        !neighbor.isRunning && neighbor.value == gesture.to.toFloat()
                    }.first { it }
                }
            }
            if (drag?.extensionId != extensionId || drag?.settling != true || gesture.order != extensionIds) {
                return
            }
            if (gesture.to != gesture.from) {
                commitReorderedDrag(gesture)
            }
        } finally {
            if (drag?.extensionId == extensionId) {
                drag = null
            }
        }
    }

    private suspend fun commitReorderedDrag(gesture: ExtensionDrag) {
        val visibleIndex = listState.firstVisibleItemIndex
        val visibleOffset = listState.firstVisibleItemScrollOffset
        val committedOrder = gesture.order.toMutableList().apply {
            add(gesture.to, removeAt(gesture.from))
        }
        Snapshot.withMutableSnapshot {
            listState.requestScrollToItem(visibleIndex, visibleOffset)
            drag = drag?.copy(committedOrder = committedOrder)
            extensionComponent.reorderExtensions(
                mergeReorderedSubset(
                    allIds = extensionComponent.extensions.map { it.id },
                    reorderedSubsetIds = committedOrder,
                ),
            )
        }
        withTimeoutOrNull(500.milliseconds) {
            snapshotFlow {
                val currentGroupStart = groupStartIndex
                val visible = listState.layoutInfo.visibleItemsInfo
                visible.isNotEmpty() && visible.all { info ->
                    val idx = info.index - currentGroupStart
                    idx !in committedOrder.indices || info.key == "ext-all-${committedOrder[idx]}"
                }
            }.first { it }
        }
    }

    private fun currentScrollOffset(groupSize: Int): Int? = listState.groupOriginInParent(
        groupStartIndex = groupStartIndex,
        groupSize = groupSize,
        stridePx = stridePx,
    )?.let { -it.roundToInt() }
}

@Composable
internal fun rememberExtensionDragController(
    extensionComponent: ExtensionComponent,
    listState: LazyListState,
    extensionIds: List<String>,
    groupStartIndex: Int,
    stridePx: Float,
    edgeZonePx: Float,
    maxAutoScrollPxPerSecond: Float,
): ExtensionDragController {
    val scope = rememberCoroutineScope()
    val controller = remember(extensionComponent, listState, scope) {
        ExtensionDragController(extensionComponent, listState, scope)
    }
    val movementSpring = motionScheme.defaultSpatialSpec<Float>()
    val activeDrag = controller.drag
    val neighborPosition = remember(activeDrag?.extensionId, activeDrag?.from) {
        Animatable((activeDrag?.from ?: 0).toFloat())
    }
    val dragCornerProgressState = animateFloatAsState(
        targetValue = if (activeDrag != null) 1f else 0f,
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "Extensions group drag corners",
    )

    SideEffect {
        if (controller.stridePx != stridePx) controller.stridePx = stridePx
        if (controller.edgeZonePx != edgeZonePx) controller.edgeZonePx = edgeZonePx
        if (controller.maxAutoScrollPxPerSecond != maxAutoScrollPxPerSecond) {
            controller.maxAutoScrollPxPerSecond = maxAutoScrollPxPerSecond
        }
        if (controller.extensionIds != extensionIds) controller.extensionIds = extensionIds
        if (controller.groupStartIndex != groupStartIndex) controller.groupStartIndex = groupStartIndex
        controller.movementSpring = movementSpring
        controller.neighborPosition = neighborPosition
        controller.dragCornerProgressState = dragCornerProgressState
    }

    DisposableEffect(controller) {
        onDispose { controller.commitSettlingDrag() }
    }
    LaunchedEffect(activeDrag?.extensionId, activeDrag?.to) {
        activeDrag?.let { neighborPosition.animateTo(it.to.toFloat(), movementSpring) }
    }
    LaunchedEffect(extensionIds) {
        controller.invalidateIfOrderChanged(extensionIds)
    }
    LaunchedEffect(listState, stridePx, activeDrag?.extensionId, activeDrag?.settling) {
        if (activeDrag?.settling != false) return@LaunchedEffect
        controller.trackAutoScrollAlignment()
    }
    LaunchedEffect(listState, activeDrag?.extensionId, activeDrag?.settling) {
        if (activeDrag?.settling != false) return@LaunchedEffect
        controller.runEdgeAutoScroll()
    }
    return controller
}

@Composable
internal fun DraggableExtensionRowSlot(
    extension: ManagedExtension,
    localIndex: Int,
    totalCount: Int,
    listState: LazyListState,
    dragController: ExtensionDragController,
    allGroupKeys: Set<String>,
    firstAllKey: String,
    lastAllKey: String,
    groupIndices: IntRange,
    headerOffset: ((LazyListItemInfo) -> Int)?,
    listCoordinates: () -> LayoutCoordinates?,
    rowMinHeight: Dp,
    onHeightMeasured: (Int) -> Unit,
    showAdultBadge: Boolean,
    isDetailSelected: Boolean,
    cardColor: Color,
    detailSelectedCardColor: Color,
    onClick: () -> Unit,
    onOpen: (() -> Unit)?,
) {
    val active = dragController.drag
    val originalIndex = remember(active?.order, extension.id, localIndex) {
        active?.order?.indexOf(extension.id) ?: localIndex
    }
    var placedY by remember { mutableFloatStateOf(0f) }
    val isDragged = active?.extensionId == extension.id
    val pinnableContainer = LocalPinnableContainer.current
    DisposableEffect(isDragged, pinnableContainer) {
        val pin = if (isDragged) pinnableContainer?.pin() else null
        onDispose { pin?.release() }
    }

    val topEdge = localIndex == 0
    val bottomEdge = localIndex == totalCount - 1
    val dragCornerProgress = dragController.dragCornerProgress
    val groupRadius = MaterialGroupDefaults.OuterRadius - 16.dp * dragCornerProgress
    val edgeRadius = if (isDragged) groupRadius else 6.dp * dragCornerProgress
    val topCorner = if (topEdge) edgeRadius else 6.dp
    val bottomCorner = if (bottomEdge) edgeRadius else 6.dp
    val rowShape = remember(topCorner, bottomCorner) {
        extensionItemShape(topCorner, bottomCorner)
    }
    val rowTranslationY: () -> Float = {
        dragController.rowTranslationY(extension.id, originalIndex, placedY)
    }
    val backgroundColor = when {
        isDragged -> colorScheme.surfaceContainerHigh
        isDetailSelected -> detailSelectedCardColor
        else -> cardColor
    }

    Box(
        modifier = Modifier
            .zIndex(if (isDragged) 1f else 0f)
            .onPlaced { placedY = it.positionInParent().y }
            .padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(0, rowTranslationY().roundToInt()) }
                .padding(bottom = if (bottomEdge) 0.dp else MaterialGroupDefaults.CardGap)
                .clipToMaterialGroupViewport(
                    lazyListState = listState,
                    itemKey = "ext-all-${extension.id}",
                    itemKeys = allGroupKeys,
                    firstKey = firstAllKey,
                    lastKey = lastAllKey,
                    radius = groupRadius,
                    groupItemIndices = groupIndices,
                    itemOffsetY = { placedY + rowTranslationY().roundToInt() },
                    clipToGroupBounds = !isDragged,
                    stickyHeaderOffset = headerOffset,
                )
                .clip(rowShape)
                .background(backgroundColor),
        ) {
            ExtensionListRow(
                extension = extension,
                reorderEnabled = totalCount > 1,
                listCoordinates = listCoordinates,
                minHeight = rowMinHeight,
                onHeightMeasured = onHeightMeasured,
                showAdultBadge = showAdultBadge,
                onClick = onClick,
                onOpen = onOpen,
                onDragStart = { dragController.onDragStart(extension.id) },
                onDrag = { delta, pointerY -> dragController.onDrag(extension.id, delta, pointerY) },
                onDragEnd = { dragController.onDragEnd(extension.id) },
            )
        }
    }
}

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.DragScope
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.SheetValue.PartiallyExpanded
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import kotlin.math.roundToInt

/** Echo's full-height player: anchors are installed before its first child is measured. */
@Stable
class BetterBottomSheetState(initialValue: SheetValue) {
    internal val draggable = AnchoredDraggableState(initialValue)
    private var anchorHeight = -1
    private var anchorPeekHeight = -1
    internal var showMotionSpec: FiniteAnimationSpec<Float> =
        MotionScheme.expressive().defaultSpatialSpec()
    internal var hideMotionSpec: FiniteAnimationSpec<Float> =
        MotionScheme.expressive().defaultSpatialSpec()
    val currentValue: SheetValue get() = draggable.settledValue
    val targetValue: SheetValue get() = draggable.targetValue
    val isAnimationRunning: Boolean get() = draggable.isAnimationRunning
    val offset: Float get() = draggable.offset
    internal val upwardOvershoot = derivedStateOf {
        val offset = draggable.offset
        if (offset < 0f) -offset else 0f
    }
    internal val placementOffset = derivedStateOf { requireOffset().roundToInt() }

    fun requireOffset(): Float = draggable.requireOffset()
    suspend fun expand() = draggable.animateTo(Expanded, showMotionSpec)
    suspend fun show() = draggable.animateTo(PartiallyExpanded, hideMotionSpec)
    suspend fun partialExpand() = show()
    suspend fun hide() = draggable.animateTo(Hidden, hideMotionSpec)

    suspend fun settleTo(targetValue: SheetValue, velocity: Float) {
        draggable.anchoredDrag(targetValue = targetValue) { latestAnchors, latestTarget ->
            val targetOffset = latestAnchors.positionOf(latestTarget)
            val startOffset = if (offset.isNaN()) 0f else offset
            if (!targetOffset.isNaN() && (startOffset != targetOffset || velocity != 0f)) {
                animate(
                    initialValue = startOffset,
                    targetValue = targetOffset,
                    initialVelocity = velocity,
                    animationSpec = showMotionSpec,
                ) { value, currentVelocity ->
                    dragTo(value, currentVelocity)
                }
            }
        }
    }

    internal fun updateAnchors(height: Int, peekHeight: Int) {
        if (height == anchorHeight && peekHeight == anchorPeekHeight) return
        anchorHeight = height
        anchorPeekHeight = peekHeight
        // Anchor updates inspect the drag state. Only geometry changes should
        // trigger layout, so don't subscribe the scaffold to those reads.
        Snapshot.withoutReadObservation {
            draggable.updateAnchors(
                DraggableAnchors {
                    Expanded at 0f
                    PartiallyExpanded at (height - peekHeight).coerceIn(0, height).toFloat()
                    Hidden at height.toFloat()
                },
                newTarget = targetValue,
            )
        }
    }
}

// Stretch the backdrop during upward overshoot, and counter-stretch its content so controls
// retain their proportions. Otherwise, a spring opening would expose the screen underneath.
private fun Modifier.sheetOvershoot(state: BetterBottomSheetState, inverse: Boolean = false) =
    graphicsLayer {
        val stretch = 1f + state.upwardOvershoot.value / size.height.coerceAtLeast(1f)
        scaleY = if (inverse) 1f / stretch else stretch
        transformOrigin = TransformOrigin(0.5f, 0f)
    }

/** Only the sheet's own placement observes its offset; the body is measured independently. */
@Composable
internal fun BetterBottomSheet(
    sheetContent: @Composable () -> Unit,
    modifier: Modifier,
    betterSheet: BetterSheet,
    peekHeight: Dp,
    sheetMaxWidth: Dp,
    sheetShape: Shape,
    sheetContainerColor: Color,
    sheetContentColor: Color,
    sheetTonalElevation: Dp,
    sheetShadowElevation: Dp,
    sheetSwipeEnabled: Boolean,
    topBar: @Composable (() -> Unit)?,
    snackBarHost: @Composable (SnackbarHostState) -> Unit,
    containerColor: Color,
    contentColor: Color,
    content: @Composable (PaddingValues) -> Unit,
) {
    val state = betterSheet.sheetState
    val spatialMotion = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    SideEffect {
        state.showMotionSpec = spatialMotion
        state.hideMotionSpec = spatialMotion
    }
    val density = LocalDensity.current
    val input = remember(betterSheet, density) { SheetNestedScroll(betterSheet, density) }
    val dragState = remember(state, input) {
        object : DraggableState {
            private val ignoredDrag = object : DragScope {
                override fun dragBy(pixels: Float) = Unit
            }

            override suspend fun drag(
                dragPriority: MutatePriority,
                block: suspend DragScope.() -> Unit,
            ) {
                if (!input.touchInput) return block(ignoredDrag)
                state.draggable.anchoredDrag(dragPriority) { anchors ->
                    val anchoredScope = this
                    block(object : DragScope {
                        override fun dragBy(pixels: Float) {
                            anchoredScope.dragTo(
                                (state.requireOffset() + pixels).coerceIn(
                                    anchors.minPosition(), anchors.maxPosition(),
                                )
                            )
                        }
                    })
                }
            }

            override fun dispatchRawDelta(delta: Float) {
                if (input.touchInput) state.draggable.dispatchRawDelta(delta)
            }
        }
    }
    val inputModifier = if (sheetSwipeEnabled) {
        Modifier.pointerInput(input) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // Latch the gesture type through release and nested flings.
                    // Mouse wheels and mouse drags belong to the content, not the sheet.
                    if (event.type == PointerEventType.Scroll) input.touchInput = false
                    else event.changes.firstOrNull { it.pressed || it.previousPressed }?.let {
                        input.touchInput = it.type == PointerType.Touch
                    }
                }
            }
        }.nestedScroll(input).draggable(
            state = dragState,
            orientation = Orientation.Vertical,
            startDragImmediately = false,
            onDragStarted = { if (input.touchInput) betterSheet.cancelAnimation() },
            onDragStopped = { velocity -> if (input.touchInput) input.settle(velocity) },
        ).semantics {
            expand { betterSheet.expand(); true }
            collapse { betterSheet.collapse(); true }
            dismiss { betterSheet.hide(); true }
        }
    } else Modifier

    Surface(
        modifier = modifier.fillMaxSize().clipToBounds(),
        color = if (containerColor.isSpecified) containerColor else Color.Transparent,
        contentColor = contentColor,
    ) {
        Layout(
            contents = listOf(
                { Box { content(PaddingValues(bottom = peekHeight)) } },
                { topBar?.invoke() },
                {
                    Surface(
                        modifier = Modifier.offset {
                            IntOffset(0, state.placementOffset.value)
                        }.then(inputModifier).sheetOvershoot(state),
                        shape = sheetShape,
                        color = if (sheetContainerColor.isSpecified) sheetContainerColor else Color.Transparent,
                        contentColor = sheetContentColor,
                        tonalElevation = sheetTonalElevation,
                        shadowElevation = sheetShadowElevation,
                    ) {
                        Box(Modifier.fillMaxSize().sheetOvershoot(state, inverse = true)) {
                            sheetContent()
                        }
                    }
                },
                { snackBarHost(betterSheet.snackBarHostState) },
            ),
        ) { (body, bar, sheet, snackbar), constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val peek = peekHeight.roundToPx().coerceIn(0, height)
            betterSheet.layoutHeightState.intValue = height
            betterSheet.midPointState.intValue = height - peek
            // Inset/size changes snap the existing anchor to its new geometry. In particular,
            // initial system-inset delivery must never animate the mini player up the screen.
            state.updateAnchors(height, peek)
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val barPlaceables = bar.map { it.measure(loose) }
            val barHeight = barPlaceables.maxOfOrNull { it.height } ?: 0
            val bodyPlaceables =
                body.map { it.measure(Constraints.fixed(width, height - barHeight)) }
            val sheetWidth =
                if (sheetMaxWidth.isSpecified) minOf(width, sheetMaxWidth.roundToPx()) else width
            val sheetPlaceables = sheet.map { it.measure(Constraints.fixed(sheetWidth, height)) }
            val snackbarPlaceables = snackbar.map { it.measure(loose) }
            layout(width, height) {
                bodyPlaceables.forEach { it.placeRelative(0, barHeight) }
                barPlaceables.forEach { it.placeRelative(0, 0) }
                sheetPlaceables.forEach { it.placeRelative((width - sheetWidth) / 2, 0) }
                snackbarPlaceables.forEach {
                    it.placeRelative((width - it.width) / 2, height - peek - it.height)
                }
            }
        }
    }
}

private fun computeSheetTarget(
    currentOffset: Float,
    velocity: Float,
    partialAnchor: Float,
    hiddenAnchor: Float,
    thresholdVelocity: Float,
    positionalThreshold: Float,
): SheetValue = when {
    velocity < -thresholdVelocity -> Expanded
    velocity > thresholdVelocity -> {
        if (currentOffset >= partialAnchor) Hidden else PartiallyExpanded
    }

    currentOffset < partialAnchor - positionalThreshold -> Expanded
    currentOffset < hiddenAnchor - positionalThreshold -> PartiallyExpanded
    else -> Hidden
}

internal class SheetNestedScroll(
    private val sheet: BetterSheet,
    private val density: androidx.compose.ui.unit.Density,
) : NestedScrollConnection {
    private val state: BetterBottomSheetState get() = sheet.sheetState
    var touchInput = false
    private var settledInPreFling = false

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!touchInput || source != NestedScrollSource.UserInput) return Offset.Zero
        settledInPreFling = false
        val offset = state.offset
        if (offset.isNaN()) return Offset.Zero
        val isMovingOrNotExpanded = sheet.isAnimationRunning || offset > 0.5f
        if (isMovingOrNotExpanded) {
            sheet.cancelAnimation()
            val consumed = state.draggable.dispatchRawDelta(available.y)
            return Offset(0f, consumed)
        }
        return Offset.Zero
    }

    override fun onPostScroll(
        @Suppress("unused", "RedundantSuppression") consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        if (!touchInput || source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
        settledInPreFling = false
        val offset = state.offset
        if (available.y < 0f && (offset.isNaN() || offset <= 0.5f)) {
            return Offset.Zero
        }
        sheet.cancelAnimation()
        return Offset(0f, state.draggable.dispatchRawDelta(available.y))
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        settledInPreFling = false
        if (!touchInput) return Velocity.Zero
        val offset = state.offset
        if (offset.isNaN()) return Velocity.Zero
        if (offset <= 0.5f && available.y <= 0f) {
            return Velocity.Zero
        }
        val isMovingOrNotExpanded = sheet.isAnimationRunning || offset > 0.5f
        if (isMovingOrNotExpanded) {
            sheet.cancelAnimation()
            settle(available.y)
            settledInPreFling = true
            return available
        }
        return Velocity.Zero
    }

    override suspend fun onPostFling(
        @Suppress("unused", "RedundantSuppression") consumed: Velocity,
        available: Velocity,
    ): Velocity {
        // The child's remaining velocity can be zero after pre-fling chose a collapse.
        // Do not replace that decision with a second, position-only settlement.
        if (settledInPreFling) {
            settledInPreFling = false
            return Velocity.Zero
        }
        // A slow drag can finish with zero velocity while still between anchors.
        if (!touchInput) return Velocity.Zero
        val offset = state.offset
        if (offset <= 0.5f && available.y <= 0f) {
            return Velocity.Zero
        }
        sheet.cancelAnimation()
        settle(available.y)
        return Velocity(0f, available.y)
    }

    fun settle(velocity: Float) {
        val currentOffset = state.draggable.offset
        if (!touchInput || currentOffset.isNaN() || currentOffset <= 0.5f && velocity <= 0f) return
        val anchors = state.draggable.anchors
        val partialAnchor = anchors.positionOf(PartiallyExpanded)
        val hiddenAnchor = anchors.positionOf(Hidden)

        val thresholdVelocity = with(density) { 125.dp.toPx() }
        val positionalThreshold = with(density) { 56.dp.toPx() }

        val targetValue = computeSheetTarget(
            currentOffset = currentOffset,
            velocity = velocity,
            partialAnchor = partialAnchor,
            hiddenAnchor = hiddenAnchor,
            thresholdVelocity = thresholdVelocity,
            positionalThreshold = positionalThreshold,
        )

        sheet.settle(targetValue, velocity)
    }
}

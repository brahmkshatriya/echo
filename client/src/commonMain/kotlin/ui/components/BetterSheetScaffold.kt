@file:OptIn(ExperimentalMaterial3Api::class)

package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.SheetValue.PartiallyExpanded
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

object Content : NavigationEventInfo()

object BottomSheet : NavigationEventInfo()

@Composable
fun rememberBetterSheet(
    peekHeight: Dp = BottomSheetDefaults.SheetPeekHeight,
    initialSheetValue: SheetValue = PartiallyExpanded,
): BetterSheet {
    val sheetState = rememberSaveable(
        saver = Saver(
            save = { it: BetterBottomSheetState -> it.currentValue.name },
            restore = { BetterBottomSheetState(SheetValue.valueOf(it)) },
        )
    ) { BetterBottomSheetState(initialSheetValue) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    return remember(sheetState, peekHeight, scope, snackbar) {
        BetterSheet(sheetState, peekHeight, scope, snackBarHostState = snackbar)
    }
}

@Stable
class BetterSheet(
    val sheetState: BetterBottomSheetState,
    val peekHeight: Dp,
    private val scope: CoroutineScope,
    val backProgressState: MutableFloatState = mutableFloatStateOf(0f),
    val midPointState: MutableIntState = mutableIntStateOf(0),
    val snackBarHostState: SnackbarHostState = SnackbarHostState(),
) {
    val layoutHeightState = mutableIntStateOf(0)
    internal val backGestureActive = mutableStateOf(false)
    private var animationJob: Job? = null

    val isAnimationRunning: Boolean
        get() = animationJob?.isActive == true || sheetState.isAnimationRunning

    fun cancelAnimation() {
        animationJob?.cancel()
        animationJob = null
    }

    // Compact/expanded content may be replaced while the sheet is moving.
    // Its animations must outlive the child that initiated them.
    fun expand() {
        cancelAnimation()
        animationJob = scope.launch { sheetState.expand() }
    }

    fun collapse() {
        cancelAnimation()
        animationJob = scope.launch { sheetState.show() }
    }

    fun hide() {
        cancelAnimation()
        animationJob = scope.launch { sheetState.hide() }
    }

    fun settle(targetValue: SheetValue, velocity: Float) {
        cancelAnimation()
        animationJob = scope.launch { sheetState.settleTo(targetValue, velocity) }
    }

    // Direct snapshot-state readers for graphicsLayer blocks (avoids derivedStateOf
    // triggering Snapshot.notifyObjectsInitialized() inside updateLayerParameters).
    internal fun currentOffset(): Float =
        sheetState.offset.takeUnless { it.isNaN() } ?: when (sheetState.currentValue) {
            Expanded -> 0f
            PartiallyExpanded -> midPointState.intValue.toFloat()
            Hidden -> layoutHeightState.intValue.toFloat()
        }

    internal fun currentProgress(): Float {
        val height = layoutHeightState.intValue
        if (height <= 0) return when (sheetState.currentValue) {
            Expanded -> 1f
            PartiallyExpanded -> 0f
            Hidden -> -1f
        }
        val midPoint = midPointState.intValue
        val offset = currentOffset()
        return if (offset < midPoint) 1f - offset / midPoint.coerceAtLeast(1)
        else (midPoint - offset) / (height - midPoint).coerceAtLeast(1)
    }

    internal fun currentExpansionProgress(): Float = currentProgress().coerceIn(0f, 1f)

    internal fun currentDismissalAlpha(): Float = 1f + currentProgress().coerceIn(-1f, 0f)

    internal fun currentExpandedControlsAlpha(): Float =
        ((currentExpansionProgress() - 0.5f) * 2f).coerceAtLeast(0f)

    // Observe the sheet animation directly. Mirroring its offset in placement
    // invalidates the enclosing scaffold's placement on every animation frame,
    // including the navigation/content tree underneath the player.
    val offsetState = derivedStateOf { currentOffset() }
    val progressState = derivedStateOf { currentProgress() }
    internal val expansionProgress = derivedStateOf { currentExpansionProgress() }
    internal val expandedControlsAlpha = derivedStateOf { currentExpandedControlsAlpha() }
    val isExpandedState = mutableStateOf(sheetState.currentValue == Expanded)
}

@Composable
fun BetterSheetScaffold(
    sheetContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    betterSheet: BetterSheet,
    bottomPadding: Dp = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding(),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    sheetShape: Shape = BottomSheetDefaults.ExpandedShape,
    sheetContainerColor: Color = BottomSheetDefaults.ContainerColor,
    sheetContentColor: Color = contentColorFor(sheetContainerColor),
    sheetTonalElevation: Dp = 0.dp,
    sheetShadowElevation: Dp = BottomSheetDefaults.Elevation,
    sheetSwipeEnabled: Boolean = true,
    topBar: @Composable (() -> Unit)? = null,
    snackBarHost: @Composable ((SnackbarHostState) -> Unit) = { SwipeableSnackbarHost(it) },
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = contentColorFor(containerColor),
    content: @Composable (PaddingValues) -> Unit,
) {
    LaunchedEffect(betterSheet) {
        snapshotFlow { betterSheet.progressState.value > 0.1f }
            .collect { betterSheet.isExpandedState.value = it }
    }
    BetterBottomSheet(
        sheetContent = {
            BetterSheetBackHandler(betterSheet)
            sheetContent()
        },
        modifier = modifier,
        betterSheet = betterSheet,
        peekHeight = betterSheet.peekHeight + bottomPadding,
        sheetMaxWidth = sheetMaxWidth,
        sheetShape = sheetShape,
        sheetContainerColor = sheetContainerColor,
        sheetContentColor = sheetContentColor,
        sheetTonalElevation = sheetTonalElevation,
        sheetShadowElevation = sheetShadowElevation,
        sheetSwipeEnabled = sheetSwipeEnabled,
        topBar = topBar,
        snackBarHost = snackBarHost,
        containerColor = containerColor,
        contentColor = contentColor,
        content = content,
    )
}

@Composable
private fun BetterSheetBackHandler(betterSheet: BetterSheet) {
    if (LocalNavigationEventDispatcherOwner.current == null) return
    val isExpanded by betterSheet.isExpandedState
    val navigationEventState = rememberNavigationEventState(
        currentInfo = if (isExpanded) BottomSheet else Content,
        backInfo = if (isExpanded) listOf(Content) else emptyList(),
    )
    NavigationBackHandler(
        navigationEventState,
        isBackEnabled = isExpanded,
        onBackCompleted = betterSheet::collapse,
        onBackCancelled = betterSheet::expand,
    )

    LaunchedEffect(navigationEventState, betterSheet) {
        snapshotFlow {
            (navigationEventState.transitionState as? NavigationEventTransitionState.InProgress)
                ?.latestEvent?.progress
        }.collectLatest { progress ->
            betterSheet.backGestureActive.value = progress != null
            if (progress != null) {
                betterSheet.backProgressState.floatValue = progress
            } else {
                // Continue from what the gesture actually drew. A Back key has no
                // preview, so it can collapse directly with no extra scale jump.
                val preview = betterSheet.backProgressState.floatValue
                if (preview > 0f) {
                    animate(initialValue = preview, targetValue = 0f) { value, _ ->
                        betterSheet.backProgressState.floatValue = value.coerceAtLeast(0f)
                    }
                }
            }
        }
    }
}

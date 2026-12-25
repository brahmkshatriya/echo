package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val DefaultScrubInitialThreshold: Dp = 24.dp
private val DefaultScrubStepDistance: Dp = 56.dp
private val DefaultScrubMaxVisualOffset: Dp = 4.dp
private val DefaultScrubClickSuppressWindow: Duration = 150.milliseconds
private const val DEFAULT_FAB_MENU_BACK_GESTURE_FRACTION: Float = 0.66f

@Stable
class VerticalScrubState(
    private val clickSuppressWindow: Duration = DefaultScrubClickSuppressWindow,
) {
    var isScrubbing: Boolean by mutableStateOf(false)
        private set
    var scrubIndex: Int by mutableIntStateOf(0)
        private set
    var visualOffsetPx: Float by mutableFloatStateOf(0f)
        private set

    private var startIndex = 0
    private var accumulatedPx = 0f
    private var hasStepped = false
    private var lastEndMark: TimeMark? = null

    fun start(activeIndex: Int) {
        startIndex = activeIndex
        scrubIndex = activeIndex
        accumulatedPx = 0f
        hasStepped = false
        visualOffsetPx = 0f
        isScrubbing = true
    }

    fun drag(
        dragAmount: Float,
        itemCount: Int,
        initialThresholdPx: Float,
        stepPx: Float,
        maxVisualOffsetPx: Float,
    ): Boolean {
        if (!isScrubbing || itemCount <= 1) return false
        accumulatedPx += dragAmount
        var stepped = false
        while (true) {
            val threshold = if (hasStepped) stepPx else initialThresholdPx
            if (abs(accumulatedPx) < threshold) break
            val delta = if (accumulatedPx > 0f) 1 else -1
            scrubIndex = (scrubIndex + delta + itemCount) % itemCount
            accumulatedPx -= delta * threshold
            hasStepped = true
            stepped = true
        }
        visualOffsetPx = (accumulatedPx * 0.25f).coerceIn(-maxVisualOffsetPx, maxVisualOffsetPx)
        return stepped
    }

    fun finish(): Int? {
        if (!isScrubbing) return null
        val commitIndex = if (hasStepped && scrubIndex != startIndex) scrubIndex else null
        isScrubbing = false
        visualOffsetPx = 0f
        lastEndMark = TimeSource.Monotonic.markNow()
        return commitIndex
    }

    fun cancel() {
        if (!isScrubbing) return
        isScrubbing = false
        visualOffsetPx = 0f
        lastEndMark = TimeSource.Monotonic.markNow()
    }

    fun shouldSuppressClick(): Boolean {
        if (isScrubbing) return true
        val mark = lastEndMark ?: return false
        return mark.elapsedNow() < clickSuppressWindow
    }
}

@Composable
fun rememberVerticalScrubState(
    clickSuppressWindow: Duration = DefaultScrubClickSuppressWindow,
): VerticalScrubState = remember(clickSuppressWindow) {
    VerticalScrubState(clickSuppressWindow = clickSuppressWindow)
}

@Composable
fun Modifier.verticalScrubGesture(
    state: VerticalScrubState,
    enabled: Boolean,
    itemCount: Int,
    activeIndex: Int,
    initialThreshold: Dp = DefaultScrubInitialThreshold,
    stepDistance: Dp = DefaultScrubStepDistance,
    maxVisualOffset: Dp = DefaultScrubMaxVisualOffset,
    onStart: () -> Unit = {},
    onCommit: (Int) -> Unit,
): Modifier {
    val active = enabled && itemCount > 1
    LaunchedEffect(state, active) {
        if (!active) state.cancel()
    }
    DisposableEffect(state) {
        onDispose { state.cancel() }
    }
    if (!active) return this
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val currentActiveIndex by rememberUpdatedState(activeIndex)
    val currentItemCount by rememberUpdatedState(itemCount)
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnCommit by rememberUpdatedState(onCommit)
    val initialThresholdPx = with(density) { initialThreshold.toPx() }
    val stepPx = with(density) { stepDistance.toPx() }
    val maxOffsetPx = with(density) { maxVisualOffset.toPx() }

    return pointerInput(state, initialThresholdPx, stepPx, maxOffsetPx) {
        detectVerticalDragGestures(
            onDragStart = {
                currentOnStart()
                state.start(currentActiveIndex)
            },
            onDragEnd = {
                state.finish()?.let(currentOnCommit)
            },
            onDragCancel = {
                state.cancel()
            },
            onVerticalDrag = { change, dragAmount ->
                change.consume()
                val stepped = state.drag(
                    dragAmount = dragAmount,
                    itemCount = currentItemCount,
                    initialThresholdPx = initialThresholdPx,
                    stepPx = stepPx,
                    maxVisualOffsetPx = maxOffsetPx,
                )
                if (stepped) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            },
        )
    }
}

@Composable
fun ScrubPreviewPill(
    label: String,
    anchorPosition: TooltipAnchorPosition = TooltipAnchorPosition.Start,
    spacingBetweenTooltipAndAnchor: Dp = 8.dp,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    val positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
        positioning = anchorPosition,
        spacingBetweenTooltipAndAnchor = spacingBetweenTooltipAndAnchor,
    )
    Popup(
        popupPositionProvider = positionProvider,
        properties = PopupProperties(focusable = false),
    ) {
        Surface(
            shape = CircleShape,
            color = colorScheme.inverseSurface,
            contentColor = colorScheme.inverseOnSurface,
            shadowElevation = 4.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                leadingContent?.invoke()
                Text(
                    text = label,
                    style = typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun rememberFabMenuBackProgress(
    expanded: MutableState<Boolean>,
    gestureFraction: Float = DEFAULT_FAB_MENU_BACK_GESTURE_FRACTION,
): State<Float> {
    val progress = remember(expanded) { Animatable(0f) }
    if (LocalNavigationEventDispatcherOwner.current == null) return progress.asState()

    val navigation = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = navigation,
        isBackEnabled = expanded.value,
        onBackCompleted = { expanded.value = false },
    )
    val fadeSpec = motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(navigation, expanded, fadeSpec, gestureFraction) {
        snapshotFlow { expanded.value to navigation.transitionState }.collectLatest { pair ->
            val open = pair.first
            val transition = pair.second
            when {
                open && transition is NavigationEventTransitionState.InProgress ->
                    progress.snapTo(
                        transition.latestEvent.progress.coerceIn(0f, 1f) * gestureFraction,
                    )

                open -> progress.animateTo(0f, fadeSpec)
                progress.value > 0f -> progress.animateTo(1f, fadeSpec)
                else -> Unit
            }
        }
    }
    return progress.asState()
}

@Composable
fun FabMenuScrim(
    visible: Boolean,
    backProgress: State<Float>,
    contentDescription: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    maxAlpha: Float = 0.5f,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxSize(),
        enter = fadeIn(motionScheme.defaultEffectsSpec()),
        exit = fadeOut(motionScheme.defaultEffectsSpec()),
    ) {
        Spacer(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        color = Color.Black,
                        alpha = maxAlpha * (1f - backProgress.value.coerceIn(0f, 1f)),
                    )
                }
                .semantics { this.contentDescription = contentDescription }
                .clickable(interactionSource = null, indication = null, onClick = onDismiss),
        )
    }
}

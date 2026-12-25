package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavMetadataKey
import androidx.navigation3.runtime.get
import androidx.navigation3.runtime.metadata
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import dev.brahmkshatriya.echo.app.platform.horizontalResizePointerIcon

val TwoPaneMinWidth = 1280.dp
val ThreePaneMinWidth = 2160.dp
internal val MinPaneWidth = 300.dp
internal val PaneDividerHitWidth = 8.dp
private object MultiPaneSceneKey

/**
 * Returns the maximum number of side-by-side Navigation 3 panes allowed for a window of [width].
 */
fun maxPanesForWindowWidth(width: Dp): Int = when {
    width.isUnspecified || width < TwoPaneMinWidth -> 1
    width < ThreePaneMinWidth -> 2
    else -> 3
}

/**
 * Computes and remembers the maximum number of Navigation 3 panes for the current window width
 * without triggering per-pixel recomposition while resizing the window.
 */
@Composable
fun rememberMaxPaneCount(): Int {
    val windowInfo = LocalWindowInfo.current
    return remember(windowInfo) {
        derivedStateOf { maxPanesForWindowWidth(windowInfo.containerDpSize.width) }
    }.value
}

/**
 * Position metadata provided to each entry rendered inside [MultiPaneScene].
 */
@Immutable
data class PaneInfo(
    val index: Int,
    val count: Int,
) {
    val isMultiPane: Boolean get() = count > 1
    val isFirst: Boolean get() = index == 0
    val isLast: Boolean get() = index == count - 1
}

val LocalPaneInfo = compositionLocalOf { PaneInfo(index = 0, count = 1) }

/**
 * Target layout width (in pixels) for the current pane while a multi-pane transition is running,
 * or `0` when settled or being dragged by the user. Feeds use this to avoid thrashing grid column
 * counts mid-spring.
 */
val LocalPaneTransitionTargetWidthPx = compositionLocalOf { 0 }

/**
 * Pending horizontal width delta (in pixels) that the multi-pane host will gain (`> 0`) or lose
 * (`< 0`) once outer chrome animations (such as the navigation rail hiding or showing) settle.
 * Provided as a lambda so animating chrome padding does not recompose the navigation host.
 */
val LocalMultiPaneSettledWidthDeltaPx = compositionLocalOf { { 0 } }

/** Non-snapshot flag so ambient shaders can pause during multi-pane transitions without recomposing. */
internal class MultiPaneAnimationTracker {
    var isAnimating: Boolean = false
}

internal val LocalMultiPaneAnimationTracker = staticCompositionLocalOf<MultiPaneAnimationTracker?> { null }

/**
 * Filters a [WindowInsets] to only the edges exposed on the screen perimeter for [paneInfo].
 */
fun WindowInsets.paneOnly(
    paneInfo: PaneInfo,
    top: Boolean = false,
    bottom: Boolean = false,
    start: Boolean = false,
    end: Boolean = false,
): WindowInsets {
    val includeStart = start && paneInfo.isFirst
    val includeEnd = end && paneInfo.isLast
    var sides: WindowInsetsSides? = null
    fun addSide(side: WindowInsetsSides) {
        sides = sides?.let { it + side } ?: side
    }
    if (top) addSide(WindowInsetsSides.Top)
    if (bottom) addSide(WindowInsetsSides.Bottom)
    if (includeStart) addSide(WindowInsetsSides.Start)
    if (includeEnd) addSide(WindowInsetsSides.End)
    return sides?.let { only(it) } ?: WindowInsets(0.dp)
}

/**
 * Layout configuration attached to a Navigation 3 entry participating in a [MultiPaneScene].
 */
@Immutable
data class MultiPaneConfig(
    val weight: Float = 1f,
)

/**
 * Holds user-adjusted pane width fractions per active pane count for [MultiPaneScene].
 */
@Stable
class MultiPaneResizeState {
    private val customWeightsByCount = mutableStateMapOf<Int, List<Float>>()

    fun <T : Any> weightsFor(entries: List<NavEntry<T>>): List<Float> {
        val existing = customWeightsByCount[entries.size]
        if (existing != null && existing.size == entries.size) return existing
        val raw = entries.map { (it.metadata[MultiPaneScene.PaneConfigKey]?.weight ?: 1f).coerceAtLeast(0.1f) }
        val total = raw.sum().coerceAtLeast(0.1f)
        return raw.map { it / total }
    }

    fun <T : Any> resizeFromStart(
        entries: List<NavEntry<T>>,
        startWeights: List<Float>,
        dividerIndex: Int,
        totalDeltaPx: Float,
        totalContentWidthPx: Float,
        minPaneWidthPx: Float,
    ): List<Float> {
        if (entries.size < 2 || dividerIndex !in 0 until entries.lastIndex || totalContentWidthPx <= 0f) {
            return startWeights
        }
        val weights = startWeights.toMutableList()
        val pairSum = weights[dividerIndex] + weights[dividerIndex + 1]
        val minFraction = (minPaneWidthPx / totalContentWidthPx).coerceIn(0.05f, pairSum / 2f)
        val newLeft = (weights[dividerIndex] + totalDeltaPx / totalContentWidthPx)
            .coerceIn(minFraction, pairSum - minFraction)
        weights[dividerIndex] = newLeft
        weights[dividerIndex + 1] = pairSum - newLeft
        customWeightsByCount[entries.size] = weights
        return weights
    }

    fun reset(paneCount: Int) {
        customWeightsByCount.remove(paneCount)
    }
}

/**
 * Remembers a [MultiPaneResizeState] preserving user-dragged pane widths across recompositions.
 */
@Composable
fun rememberMultiPaneResizeState(): MultiPaneResizeState = remember { MultiPaneResizeState() }

/**
 * Navigation 3 [Scene] that renders up to N back-stack entries side-by-side with overlaying resizable dividers.
 */
@Immutable
class MultiPaneScene<T : Any>(
    override val key: Any,
    override val previousEntries: List<NavEntry<T>>,
    override val entries: List<NavEntry<T>>,
    resizeState: MultiPaneResizeState,
) : Scene<T> {
    override val content: @Composable () -> Unit = {
        MultiPaneAnimatedHost(
            entries = entries,
            resizeState = resizeState,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as MultiPaneScene<*>
        return key == other.key &&
            previousEntries == other.previousEntries &&
            entries == other.entries
    }

    override fun hashCode(): Int {
        var result = key.hashCode()
        result = 31 * result + previousEntries.hashCode()
        result = 31 * result + entries.hashCode()
        return result
    }

    companion object {
        val PaneConfigKey: NavMetadataKey<MultiPaneConfig> = object : NavMetadataKey<MultiPaneConfig> {
            override fun toString(): String = "MultiPaneScene.PaneConfigKey"
        }

        /**
         * Marks a Navigation 3 entry as eligible for multi-pane presentation with relative [weight].
         */
        fun multiPane(weight: Float = 1f): Map<String, Any> = metadata {
            put(PaneConfigKey, MultiPaneConfig(weight = weight))
        }
    }
}

@Composable
internal fun PaneResizeDivider(
    dividerIndex: Int,
    paneCount: Int,
    modifier: Modifier = Modifier,
    onDragStart: () -> Unit = {},
    onDragFromStart: (Float) -> Unit,
    onDragEnd: () -> Unit = {},
    onReset: () -> Unit,
) {
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragFromStart by rememberUpdatedState(onDragFromStart)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnReset by rememberUpdatedState(onReset)
    val currentLayoutDirection by rememberUpdatedState(LocalLayoutDirection.current)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var isDragging by remember { mutableStateOf(false) }
    val coordsHolder = remember { DividerCoordsHolder() }

    val lineWidth by animateDpAsState(
        targetValue = if (isDragging || isHovered) 2.dp else 1.dp,
        animationSpec = tween(120),
    )
    val lineColor by animateColorAsState(
        targetValue = when {
            isDragging -> colorScheme.primary.copy(alpha = 0.75f)
            isHovered -> colorScheme.outline.copy(alpha = 0.75f)
            else -> colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        animationSpec = tween(120),
    )

    Box(
        modifier = modifier
            .width(PaneDividerHitWidth)
            .fillMaxHeight()
            .onGloballyPositioned { coordsHolder.value = it }
            .hoverable(interactionSource)
            .pointerHoverIcon(horizontalResizePointerIcon, overrideDescendants = true)
            .pointerInput(dividerIndex, paneCount) {
                detectTapGestures(onDoubleTap = { currentOnReset() })
            }
            .pointerInput(dividerIndex, paneCount) {
                var dragStartRootX = 0f
                var fallbackTotalDelta = 0f
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        isDragging = true
                        fallbackTotalDelta = 0f
                        dragStartRootX = coordsHolder.value
                            ?.takeIf { it.isAttached }
                            ?.localToRoot(startOffset)?.x
                            ?: Float.NaN
                        currentOnDragStart()
                    },
                    onDragEnd = {
                        isDragging = false
                        currentOnDragEnd()
                    },
                    onDragCancel = {
                        isDragging = false
                        currentOnDragEnd()
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        fallbackTotalDelta += dragAmount
                        val coords = coordsHolder.value?.takeIf { it.isAttached }
                        val totalDelta = if (coords != null && !dragStartRootX.isNaN()) {
                            coords.localToRoot(change.position).x - dragStartRootX
                        } else {
                            fallbackTotalDelta
                        }
                        val directedDelta = if (currentLayoutDirection == LayoutDirection.Rtl) {
                            -totalDelta
                        } else {
                            totalDelta
                        }
                        currentOnDragFromStart(directedDelta)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(lineWidth)
                .fillMaxHeight()
                .background(lineColor),
        )
    }
}

private class DividerCoordsHolder {
    var value: LayoutCoordinates? = null
}

/**
 * Responsive Navigation 3 [SceneStrategy] displaying the top `min(maxPanes, entries.size)` entries
 * opted into [MultiPaneScene.multiPane] side-by-side when [maxPanes] > 1.
 */
data class MultiPaneSceneStrategy<T : Any>(
    private val maxPanes: Int,
    private val resizeState: MultiPaneResizeState,
) : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        if (maxPanes <= 1 || entries.isEmpty()) return null

        val collected = ArrayList<NavEntry<T>>(maxPanes)
        for (index in entries.lastIndex downTo 0) {
            val entry = entries[index]
            if (entry.metadata[MultiPaneScene.PaneConfigKey] == null) break
            collected.add(entry)
            if (collected.size >= maxPanes) break
        }
        if (collected.isEmpty()) return null

        val paneEntries = collected.asReversed()
        if (paneEntries.map { it.contentKey }.distinct().size != paneEntries.size) return null

        return MultiPaneScene(
            key = MultiPaneSceneKey,
            previousEntries = entries.dropLast(1),
            entries = paneEntries,
            resizeState = resizeState,
        )
    }
}

/**
 * Remembers a [MultiPaneSceneStrategy] configured for [maxPanes] panes and [resizeState].
 */
@Composable
fun <T : Any> rememberMultiPaneSceneStrategy(
    maxPanes: Int = rememberMaxPaneCount(),
    resizeState: MultiPaneResizeState = rememberMultiPaneResizeState(),
): MultiPaneSceneStrategy<T> = remember(maxPanes, resizeState) {
    MultiPaneSceneStrategy(maxPanes, resizeState)
}

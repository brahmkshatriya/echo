package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val BOUNDARY_EPSILON = 0.0002f
private const val VELOCITY_EPSILON = 0.005f
private const val VISIBLE_PANE_EPSILON = 0.001f
private const val ALPHA_VISIBILITY_THRESHOLD = 0.001f
private const val SCALE_VISIBILITY_THRESHOLD = 0.0001f

internal fun FiniteAnimationSpec<Float>.withVisibilityThreshold(
    threshold: Float,
): FiniteAnimationSpec<Float> = if (this is SpringSpec<Float>) {
    SpringSpec(
        dampingRatio = dampingRatio,
        stiffness = stiffness,
        visibilityThreshold = threshold,
    )
} else {
    this
}

internal fun boundarySpatialSpec(
    baseSpec: FiniteAnimationSpec<Float>,
    targetFraction: Float,
    containerWidthPx: Int,
): FiniteAnimationSpec<Float> {
    if (baseSpec !is SpringSpec<Float>) return baseSpec
    val widthPx = containerWidthPx.coerceAtLeast(1000).toFloat()
    val threshold = (0.5f / widthPx).coerceAtMost(0.0005f)
    val isEdgeCollapse = targetFraction <= BOUNDARY_EPSILON || targetFraction >= 1f - BOUNDARY_EPSILON
    val dampingRatio = if (isEdgeCollapse) max(baseSpec.dampingRatio, 1f) else baseSpec.dampingRatio
    return SpringSpec(
        dampingRatio = dampingRatio,
        stiffness = baseSpec.stiffness,
        visibilityThreshold = threshold,
    )
}

internal enum class PaneLayoutAnchor {
    Start,
    End,
}

internal enum class PaneMotionRole {
    Staying,
    Entering,
    Exiting,
}

@Stable
internal class PaneBoundarySlot(initialValue: Float) {
    var value by mutableFloatStateOf(initialValue)
    var velocity: Float = 0f

    fun snapImmediate(target: Float) {
        value = target
        velocity = 0f
    }

    suspend fun animateTo(target: Float, spec: FiniteAnimationSpec<Float>) {
        if (abs(value - target) <= BOUNDARY_EPSILON && abs(velocity) < VELOCITY_EPSILON) {
            value = target
            velocity = 0f
            return
        }
        val animState = AnimationState(initialValue = value, initialVelocity = velocity)
        try {
            animState.animateTo(targetValue = target, animationSpec = spec) {
                this@PaneBoundarySlot.value = value
                this@PaneBoundarySlot.velocity = velocity
            }
            value = target
            velocity = 0f
        } catch (cancelled: CancellationException) {
            value = animState.value
            velocity = animState.velocity
            throw cancelled
        }
    }
}

@Stable
internal class AnimatedPaneItem<T : Any>(
    val contentKey: Any,
    entry: NavEntry<T>,
    paneInfo: PaneInfo,
    role: PaneMotionRole,
    var layoutAnchor: PaneLayoutAnchor,
    var inPlaceTransition: Boolean = false,
    initialAlpha: Float = 1f,
    initialScale: Float = 1f,
) {
    var entry by mutableStateOf(entry)
    var paneInfo by mutableStateOf(paneInfo)
    var role by mutableStateOf(role)
    var lockedContentWidthPx by mutableIntStateOf(0)
    var lastMeasuredSlotWidthPx: Int = 0
    var transitionTargetWidthPx by mutableIntStateOf(0)
    val alpha = Animatable(initialAlpha, visibilityThreshold = ALPHA_VISIBILITY_THRESHOLD)
    val scale = Animatable(initialScale, visibilityThreshold = SCALE_VISIBILITY_THRESHOLD)
}

@Stable
internal class PaneColumn<T : Any>(
    primary: AnimatedPaneItem<T>,
    overlayExiting: List<AnimatedPaneItem<T>> = emptyList(),
) {
    var primary by mutableStateOf(primary)
    val overlayExiting = mutableStateListOf<AnimatedPaneItem<T>>().apply { addAll(overlayExiting) }
}

internal data class LiveColumnSnapshot<T : Any>(
    val primary: AnimatedPaneItem<T>,
    val overlayExiting: List<AnimatedPaneItem<T>>,
    val left: Float,
    val right: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
}

internal data class PlannedColumnSlot<T : Any>(
    val column: PaneColumn<T>,
    val startLeft: Float,
    val startRight: Float,
    val targetLeft: Float,
    val targetRight: Float,
)

internal data class MultiPaneTransitionPlan<T : Any>(
    val slots: List<PlannedColumnSlot<T>>,
    val startBoundaries: List<Float>,
    val targetBoundaries: List<Float>,
)

@Stable
internal class MultiPaneTransitionState<T : Any> {
    val columns = mutableStateListOf<PaneColumn<T>>()
    val boundaries = mutableStateListOf<PaneBoundarySlot>()
    var isAnimating by mutableStateOf(false)
        private set

    private var targetKeys: List<Any> = emptyList()
    private var activeJob: Job? = null

    fun initializeIfEmpty(entries: List<NavEntry<T>>, weights: List<Float>) {
        if (columns.isNotEmpty() || entries.isEmpty()) return
        val bounds = cumulativeBounds(weights, entries.size)
        entries.forEachIndexed { index, entry ->
            val item = AnimatedPaneItem(
                contentKey = entry.contentKey,
                entry = entry,
                paneInfo = PaneInfo(index = index, count = entries.size),
                role = PaneMotionRole.Staying,
                layoutAnchor = PaneLayoutAnchor.Start,
            )
            columns.add(PaneColumn(primary = item))
        }
        for (k in 0 until entries.lastIndex) {
            boundaries.add(PaneBoundarySlot(bounds[k + 1]))
        }
        targetKeys = entries.map { it.contentKey }
    }

    fun updateEntriesInPlace(entries: List<NavEntry<T>>) {
        val byKey = entries.associateBy { it.contentKey }
        columns.forEach { column ->
            byKey[column.primary.contentKey]?.let { column.primary.entry = it }
            column.overlayExiting.forEach { exiting ->
                byKey[exiting.contentKey]?.let { exiting.entry = it }
            }
        }
    }

    fun beginDrag() {
        for (i in columns.indices) {
            val pane = columns[i].primary
            pane.lockedContentWidthPx = 0
            if (pane.transitionTargetWidthPx != 0) {
                pane.transitionTargetWidthPx = 0
            }
        }
    }

    fun snapBoundariesImmediate(entries: List<NavEntry<T>>, weights: List<Float>) {
        if (isAnimating) return
        if (columns.size != entries.size || boundaries.size != entries.lastIndex.coerceAtLeast(0)) return
        val bounds = cumulativeBounds(weights, entries.size)
        for (k in boundaries.indices) {
            boundaries[k].snapImmediate(bounds[k + 1])
        }
    }

    fun animateToWeights(
        entries: List<NavEntry<T>>,
        weights: List<Float>,
        containerWidthPx: Int,
        scope: CoroutineScope,
        spatialSpec: FiniteAnimationSpec<Float>,
    ) {
        if (columns.size != entries.size || boundaries.size != entries.lastIndex.coerceAtLeast(0)) return
        val bounds = cumulativeBounds(weights, entries.size)
        activeJob?.cancel()
        isAnimating = true
        activeJob = scope.launch {
            try {
                val jobs = boundaries.mapIndexed { k, slot ->
                    val target = bounds[k + 1]
                    val spec = boundarySpatialSpec(spatialSpec, target, containerWidthPx)
                    launch { slot.animateTo(target, spec) }
                }
                jobs.joinAll()
            } finally {
                isAnimating = false
            }
        }
    }

    fun transitionTo(
        entries: List<NavEntry<T>>,
        weights: List<Float>,
        containerWidthPx: Int,
        scope: CoroutineScope,
        spatialSpec: FiniteAnimationSpec<Float>,
        effectsSpec: FiniteAnimationSpec<Float>,
    ) {
        if (entries.isEmpty()) return
        if (columns.isEmpty()) {
            initializeIfEmpty(entries, weights)
            return
        }
        val nextKeys = entries.map { it.contentKey }
        if (nextKeys == targetKeys) {
            updateEntriesInPlace(entries)
            return
        }

        val wasAnimating = isAnimating
        activeJob?.cancel()

        val liveSnapshots = captureLiveSnapshots()
        val existingBoundaryMap = captureBoundarySlots()
        val plan = buildMultiPaneTransitionPlan(
            liveSnapshots = liveSnapshots,
            newEntries = entries,
            targetWeights = weights,
            containerWidthPx = containerWidthPx,
        )

        val nextColumns = plan.slots.map { it.column }
        val hasEntering = nextColumns.any { it.primary.role == PaneMotionRole.Entering }
        val needsPrewarm = !wasAnimating || hasEntering
        val nextBoundaries = ArrayList<PaneBoundarySlot>(plan.startBoundaries.size)
        for (k in plan.startBoundaries.indices) {
            val pairKey = nextColumns[k].primary.contentKey to nextColumns[k + 1].primary.contentKey
            val reused = existingBoundaryMap[pairKey]
            val startPos = plan.startBoundaries[k]
            val slot = if (reused != null && abs(reused.value - startPos) < 0.02f) {
                reused
            } else {
                PaneBoundarySlot(startPos)
            }
            nextBoundaries.add(slot)
        }

        columns.clear()
        columns.addAll(nextColumns)
        boundaries.clear()
        boundaries.addAll(nextBoundaries)
        targetKeys = nextKeys
        isAnimating = true

        activeJob = scope.launch {
            try {
                if (needsPrewarm) {
                    // Frame 1 composes & measures the entering page (including LazyColumn items);
                    // Frame 2 drains post-layout effects and settles initial RenderNode recording
                    // before animateTo captures its start timestamp on Frame 3.
                    withFrameNanos { }
                    withFrameNanos { }
                }
                val jobs = ArrayList<Job>()
                val alphaEffectsSpec = effectsSpec.withVisibilityThreshold(ALPHA_VISIBILITY_THRESHOLD)
                val scaleSpatialSpec = spatialSpec.withVisibilityThreshold(SCALE_VISIBILITY_THRESHOLD)
                nextBoundaries.forEachIndexed { k, slot ->
                    val target = plan.targetBoundaries[k]
                    if (abs(target - slot.value) > BOUNDARY_EPSILON || abs(slot.velocity) >= VELOCITY_EPSILON) {
                        val spec = boundarySpatialSpec(spatialSpec, target, containerWidthPx)
                        jobs.add(launch { slot.animateTo(target = target, spec = spec) })
                    } else {
                        slot.snapImmediate(target)
                    }
                }
                nextColumns.forEach { column ->
                    launchPaneVisualAnimations(
                        pane = column.primary,
                        scaleSpatialSpec = scaleSpatialSpec,
                        alphaEffectsSpec = alphaEffectsSpec,
                        jobs = jobs,
                    )
                    column.overlayExiting.forEach { exiting ->
                        launchPaneVisualAnimations(
                            pane = exiting,
                            scaleSpatialSpec = scaleSpatialSpec,
                            alphaEffectsSpec = alphaEffectsSpec,
                            jobs = jobs,
                        )
                    }
                }
                jobs.joinAll()
                settleAfterTransition(entries, weights)
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    private fun CoroutineScope.launchPaneVisualAnimations(
        pane: AnimatedPaneItem<T>,
        scaleSpatialSpec: FiniteAnimationSpec<Float>,
        alphaEffectsSpec: FiniteAnimationSpec<Float>,
        jobs: MutableList<Job>,
    ) {
        when (pane.role) {
            PaneMotionRole.Staying -> {
                if (pane.alpha.value < 0.999f) {
                    jobs.add(launch { pane.alpha.animateTo(1f, alphaEffectsSpec) })
                }
                if (abs(pane.scale.value - 1f) > SCALE_VISIBILITY_THRESHOLD) {
                    jobs.add(launch { pane.scale.animateTo(1f, scaleSpatialSpec) })
                }
            }
            PaneMotionRole.Entering -> {
                val alphaSpec = if (pane.inPlaceTransition) tweenIn else alphaEffectsSpec
                val scaleSpec = if (pane.inPlaceTransition) navigationEnterScaleSpec else scaleSpatialSpec
                jobs.add(launch { pane.alpha.animateTo(1f, alphaSpec) })
                jobs.add(launch { pane.scale.animateTo(1f, scaleSpec) })
            }
            PaneMotionRole.Exiting -> {
                val alphaSpec = if (pane.inPlaceTransition) tweenOut else alphaEffectsSpec
                val scaleSpec = if (pane.inPlaceTransition) navigationExitScaleSpec else scaleSpatialSpec
                jobs.add(launch { pane.alpha.animateTo(0f, alphaSpec) })
                jobs.add(launch { pane.scale.animateTo(SCALE, scaleSpec) })
            }
        }
    }

    private fun settleAfterTransition(entries: List<NavEntry<T>>, weights: List<Float>) {
        val settledBounds = cumulativeBounds(weights, entries.size)
        val retainedByKey = HashMap<Any, AnimatedPaneItem<T>>(columns.size)
        columns.forEach { col ->
            retainedByKey[col.primary.contentKey] = col.primary
        }
        val settledColumns = entries.mapIndexed { index, entry ->
            val existing = retainedByKey[entry.contentKey]
            val item = if (existing != null) {
                existing.entry = entry
                existing.paneInfo = PaneInfo(index = index, count = entries.size)
                existing.role = PaneMotionRole.Staying
                existing.inPlaceTransition = false
                existing.lockedContentWidthPx = 0
                existing.transitionTargetWidthPx = 0
                existing.layoutAnchor = PaneLayoutAnchor.Start
                existing
            } else {
                AnimatedPaneItem(
                    contentKey = entry.contentKey,
                    entry = entry,
                    paneInfo = PaneInfo(index = index, count = entries.size),
                    role = PaneMotionRole.Staying,
                    layoutAnchor = PaneLayoutAnchor.Start,
                )
            }
            PaneColumn(primary = item)
        }
        val settledBoundaries = List(entries.lastIndex.coerceAtLeast(0)) { k ->
            PaneBoundarySlot(settledBounds[k + 1])
        }
        columns.clear()
        columns.addAll(settledColumns)
        boundaries.clear()
        boundaries.addAll(settledBoundaries)
        isAnimating = false
    }

    private fun captureLiveSnapshots(): List<LiveColumnSnapshot<T>> {
        if (columns.isEmpty()) return emptyList()
        val count = columns.size
        val result = ArrayList<LiveColumnSnapshot<T>>(count)
        var prevRight = 0f
        for (i in 0 until count) {
            val left = if (i == 0) 0f else prevRight
            val rawRight = if (i == count - 1) 1f else boundaries.getOrNull(i)?.value ?: 1f
            val right = rawRight.coerceIn(left, 1f)
            val col = columns[i]
            result.add(
                LiveColumnSnapshot(
                    primary = col.primary,
                    overlayExiting = col.overlayExiting.toList(),
                    left = left,
                    right = right,
                ),
            )
            prevRight = right
        }
        return result
    }

    private fun captureBoundarySlots(): Map<Pair<Any, Any>, PaneBoundarySlot> {
        if (columns.size < 2 || boundaries.size != columns.size - 1) return emptyMap()
        val map = LinkedHashMap<Pair<Any, Any>, PaneBoundarySlot>(boundaries.size)
        for (k in boundaries.indices) {
            map[columns[k].primary.contentKey to columns[k + 1].primary.contentKey] = boundaries[k]
        }
        return map
    }
}

internal fun cumulativeBounds(weights: List<Float>, count: Int): FloatArray {
    val result = FloatArray(count + 1)
    if (count <= 0) return result
    val safeWeights = FloatArray(count) { idx -> weights.getOrElse(idx) { 1f }.coerceAtLeast(0.05f) }
    val total = safeWeights.sum().coerceAtLeast(0.05f)
    var acc = 0f
    result[0] = 0f
    for (i in 0 until count) {
        acc += safeWeights[i] / total
        result[i + 1] = if (i == count - 1) 1f else acc.coerceIn(0f, 1f)
    }
    return result
}

internal fun <T : Any> buildMultiPaneTransitionPlan(
    liveSnapshots: List<LiveColumnSnapshot<T>>,
    newEntries: List<NavEntry<T>>,
    targetWeights: List<Float>,
    containerWidthPx: Int,
): MultiPaneTransitionPlan<T> {
    val newKeys = newEntries.map { it.contentKey }.toSet()
    val visibleOld = liveSnapshots.filter {
        it.width > VISIBLE_PANE_EPSILON || it.primary.contentKey in newKeys
    }
    val targetBounds = cumulativeBounds(targetWeights, newEntries.size)
    val newIndexByKey = newEntries.withIndex().associate { it.value.contentKey to it.index }

    val reusablePool = HashMap<Any, AnimatedPaneItem<T>>()
    visibleOld.forEach { snap ->
        reusablePool[snap.primary.contentKey] = snap.primary
        snap.overlayExiting.forEach { exiting ->
            if (exiting.contentKey !in reusablePool) {
                reusablePool[exiting.contentKey] = exiting
            }
        }
    }

    val sharedOldIndices = visibleOld.indices.filter { visibleOld[it].primary.contentKey in newKeys }
    val sharedPairsAreMonotonic = sharedOldIndices.zipWithNext().all { [a, b] ->
        newIndexByKey.getValue(visibleOld[a].primary.contentKey) <
            newIndexByKey.getValue(visibleOld[b].primary.contentKey)
    }
    if (sharedOldIndices.isEmpty() || !sharedPairsAreMonotonic) {
        return buildDisjointPlan(
            visibleOld = visibleOld,
            newEntries = newEntries,
            newKeys = newKeys,
            targetBounds = targetBounds,
            reusablePool = reusablePool,
            containerWidthPx = containerWidthPx,
        )
    }

    val firstSharedOldIdx = sharedOldIndices.first()
    val lastSharedOldIdx = sharedOldIndices.last()
    val firstSharedNewIdx = newIndexByKey.getValue(visibleOld[firstSharedOldIdx].primary.contentKey)
    val lastSharedNewIdx = newIndexByKey.getValue(visibleOld[lastSharedOldIdx].primary.contentKey)

    val leftOld = visibleOld.subList(0, firstSharedOldIdx)
    val rightOld = visibleOld.subList(lastSharedOldIdx + 1, visibleOld.size)
    val slots = ArrayList<PlannedColumnSlot<T>>(visibleOld.size + newEntries.size)

    appendPairedEdgeColumns(
        slots = slots,
        oldCols = leftOld,
        newEntries = newEntries,
        newKeys = newKeys,
        newStartIndex = 0,
        newEndExclusive = firstSharedNewIdx,
        targetBounds = targetBounds,
        edgeFraction = 0f,
        squeezeAnchor = PaneLayoutAnchor.End,
        reusablePool = reusablePool,
        containerWidthPx = containerWidthPx,
    )

    val oldByKey = visibleOld.associateBy { it.primary.contentKey }
    for (newIdx in firstSharedNewIdx..lastSharedNewIdx) {
        val entry = newEntries[newIdx]
        val dstLeft = targetBounds[newIdx]
        val dstRight = targetBounds[newIdx + 1]
        val existing = oldByKey[entry.contentKey]
        if (existing != null) {
            slots.add(
                stayingColumnSlot(
                    snap = existing,
                    entry = entry,
                    paneInfo = PaneInfo(index = newIdx, count = newEntries.size),
                    dstLeft = dstLeft,
                    dstRight = dstRight,
                    newKeys = newKeys,
                    containerWidthPx = containerWidthPx,
                ),
            )
        } else {
            slots.add(
                enteringSqueezeSlot(
                    entry = entry,
                    reusable = reusablePool.remove(entry.contentKey),
                    paneInfo = PaneInfo(index = newIdx, count = newEntries.size),
                    startEdge = dstLeft,
                    targetLeft = dstLeft,
                    targetRight = dstRight,
                    anchor = PaneLayoutAnchor.Start,
                    containerWidthPx = containerWidthPx,
                ),
            )
        }
    }

    appendPairedEdgeColumns(
        slots = slots,
        oldCols = rightOld,
        newEntries = newEntries,
        newKeys = newKeys,
        newStartIndex = lastSharedNewIdx + 1,
        newEndExclusive = newEntries.size,
        targetBounds = targetBounds,
        edgeFraction = 1f,
        squeezeAnchor = PaneLayoutAnchor.Start,
        reusablePool = reusablePool,
        containerWidthPx = containerWidthPx,
    )

    return finalizePlan(slots)
}

private fun <T : Any> buildDisjointPlan(
    visibleOld: List<LiveColumnSnapshot<T>>,
    newEntries: List<NavEntry<T>>,
    newKeys: Set<Any>,
    targetBounds: FloatArray,
    reusablePool: MutableMap<Any, AnimatedPaneItem<T>>,
    containerWidthPx: Int,
): MultiPaneTransitionPlan<T> {
    val slots = ArrayList<PlannedColumnSlot<T>>(max(visibleOld.size, newEntries.size))
    appendPairedEdgeColumns(
        slots = slots,
        oldCols = visibleOld,
        newEntries = newEntries,
        newKeys = newKeys,
        newStartIndex = 0,
        newEndExclusive = newEntries.size,
        targetBounds = targetBounds,
        edgeFraction = 1f,
        squeezeAnchor = PaneLayoutAnchor.Start,
        reusablePool = reusablePool,
        containerWidthPx = containerWidthPx,
    )
    return finalizePlan(slots)
}

private fun <T : Any> appendPairedEdgeColumns(
    slots: MutableList<PlannedColumnSlot<T>>,
    oldCols: List<LiveColumnSnapshot<T>>,
    newEntries: List<NavEntry<T>>,
    newKeys: Set<Any>,
    newStartIndex: Int,
    newEndExclusive: Int,
    targetBounds: FloatArray,
    edgeFraction: Float,
    squeezeAnchor: PaneLayoutAnchor,
    reusablePool: MutableMap<Any, AnimatedPaneItem<T>>,
    containerWidthPx: Int,
) {
    val newCount = (newEndExclusive - newStartIndex).coerceAtLeast(0)
    val pairCount = min(oldCols.size, newCount)
    for (i in 0 until pairCount) {
        val oldSnap = oldCols[i]
        val newIdx = newStartIndex + i
        slots.add(
            inPlaceReplacementSlot(
                oldSnap = oldSnap,
                newEntry = newEntries[newIdx],
                newKeys = newKeys,
                reusable = reusablePool.remove(newEntries[newIdx].contentKey),
                paneInfo = PaneInfo(index = newIdx, count = newEntries.size),
                dstLeft = targetBounds[newIdx],
                dstRight = targetBounds[newIdx + 1],
                containerWidthPx = containerWidthPx,
            ),
        )
    }
    for (i in pairCount until oldCols.size) {
        val oldSnap = oldCols[i]
        if (oldSnap.primary.contentKey in newKeys) continue
        slots.add(
            exitingSqueezeSlot(
                snap = oldSnap,
                newKeys = newKeys,
                targetEdge = edgeFraction,
                anchor = squeezeAnchor,
                containerWidthPx = containerWidthPx,
            ),
        )
    }
    for (i in pairCount until newCount) {
        val newIdx = newStartIndex + i
        slots.add(
            enteringSqueezeSlot(
                entry = newEntries[newIdx],
                reusable = reusablePool.remove(newEntries[newIdx].contentKey),
                paneInfo = PaneInfo(index = newIdx, count = newEntries.size),
                startEdge = edgeFraction,
                targetLeft = targetBounds[newIdx],
                targetRight = targetBounds[newIdx + 1],
                anchor = squeezeAnchor,
                containerWidthPx = containerWidthPx,
            ),
        )
    }
}

private fun <T : Any> stayingColumnSlot(
    snap: LiveColumnSnapshot<T>,
    entry: NavEntry<T>,
    paneInfo: PaneInfo,
    dstLeft: Float,
    dstRight: Float,
    newKeys: Set<Any>,
    containerWidthPx: Int,
): PlannedColumnSlot<T> {
    val item = snap.primary
    val curWidth = snap.width.coerceAtLeast(0.05f)
    val dstWidth = (dstRight - dstLeft).coerceAtLeast(0.05f)
    val targetPx = targetPxForFraction(containerWidthPx, dstWidth)
    item.entry = entry
    item.paneInfo = paneInfo
    item.role = PaneMotionRole.Staying
    item.inPlaceTransition = false
    // Lock width for panes that stay the same width, grow, or only shift slightly
    // (e.g. navigation rail hiding/showing or [A,B,C] -> [B,C,D] sliding) so they
    // never re-measure their LazyColumn/headers on every spring frame.
    item.lockedContentWidthPx = if (dstWidth >= curWidth - 0.05f) targetPx else 0
    item.transitionTargetWidthPx = targetPx
    item.layoutAnchor = PaneLayoutAnchor.Start
    val retainedOverlays = snap.overlayExiting.filter {
        it.contentKey != entry.contentKey && it.contentKey !in newKeys && it.alpha.value > 0.01f
    }
    return PlannedColumnSlot(
        column = PaneColumn(primary = item, overlayExiting = retainedOverlays),
        startLeft = snap.left,
        startRight = snap.right,
        targetLeft = dstLeft,
        targetRight = dstRight,
    )
}

private fun <T : Any> inPlaceReplacementSlot(
    oldSnap: LiveColumnSnapshot<T>,
    newEntry: NavEntry<T>,
    newKeys: Set<Any>,
    reusable: AnimatedPaneItem<T>?,
    paneInfo: PaneInfo,
    dstLeft: Float,
    dstRight: Float,
    containerWidthPx: Int,
): PlannedColumnSlot<T> {
    val curWidth = oldSnap.width.coerceAtLeast(0.05f)
    val dstWidth = (dstRight - dstLeft).coerceAtLeast(0.05f)
    val targetPx = targetPxForFraction(containerWidthPx, dstWidth)
    val oldMeasuredPx = oldSnap.primary.lastMeasuredSlotWidthPx
    // Also lock incoming width when the outer host is growing to its settled width
    // (e.g. navigation rail hiding on single-pane page open) so the entering page
    // measures once instead of re-measuring on every rail animation frame.
    val growingContainer = targetPx > 0 && oldMeasuredPx > 0 && targetPx > oldMeasuredPx + 1
    val lockedIncomingPx =
        if (abs(dstWidth - curWidth) > 0.01f || growingContainer) targetPx else 0

    val incoming = if (reusable != null) {
        reusable.entry = newEntry
        reusable.paneInfo = paneInfo
        reusable.role = PaneMotionRole.Entering
        reusable.inPlaceTransition = true
        reusable.lockedContentWidthPx = lockedIncomingPx
        reusable.transitionTargetWidthPx = targetPx
        reusable.layoutAnchor = PaneLayoutAnchor.Start
        reusable
    } else {
        AnimatedPaneItem(
            contentKey = newEntry.contentKey,
            entry = newEntry,
            paneInfo = paneInfo,
            role = PaneMotionRole.Entering,
            layoutAnchor = PaneLayoutAnchor.Start,
            inPlaceTransition = true,
            initialAlpha = 0f,
            initialScale = SCALE,
        ).apply {
            lockedContentWidthPx = lockedIncomingPx
            transitionTargetWidthPx = targetPx
        }
    }

    val outgoingPrimary = oldSnap.primary
    val exitingOverlays = ArrayList<AnimatedPaneItem<T>>(1 + oldSnap.overlayExiting.size)
    if (outgoingPrimary.contentKey !in newKeys) {
        val frozenPx = outgoingPrimary.lockedContentWidthPx.takeIf { it > 0 }
            ?: outgoingPrimary.lastMeasuredSlotWidthPx.takeIf { it > 0 }
            ?: targetPxForFraction(containerWidthPx, curWidth)
        outgoingPrimary.role = PaneMotionRole.Exiting
        outgoingPrimary.inPlaceTransition = true
        outgoingPrimary.lockedContentWidthPx = frozenPx
        outgoingPrimary.transitionTargetWidthPx = frozenPx
        outgoingPrimary.layoutAnchor = PaneLayoutAnchor.Start
        exitingOverlays.add(outgoingPrimary)
    }
    oldSnap.overlayExiting.forEach { prev ->
        if (prev.contentKey !in newKeys && prev.alpha.value > 0.01f) {
            prev.role = PaneMotionRole.Exiting
            prev.inPlaceTransition = true
            exitingOverlays.add(prev)
        }
    }

    return PlannedColumnSlot(
        column = PaneColumn(primary = incoming, overlayExiting = exitingOverlays),
        startLeft = oldSnap.left,
        startRight = oldSnap.right,
        targetLeft = dstLeft,
        targetRight = dstRight,
    )
}

private fun <T : Any> exitingSqueezeSlot(
    snap: LiveColumnSnapshot<T>,
    newKeys: Set<Any>,
    targetEdge: Float,
    anchor: PaneLayoutAnchor,
    containerWidthPx: Int,
): PlannedColumnSlot<T> {
    val item = snap.primary
    val frozenPx = item.lockedContentWidthPx.takeIf { it > 0 }
        ?: item.lastMeasuredSlotWidthPx.takeIf { it > 0 }
        ?: targetPxForFraction(containerWidthPx, snap.width.coerceAtLeast(0.05f))
    item.role = PaneMotionRole.Exiting
    item.inPlaceTransition = false
    item.lockedContentWidthPx = frozenPx
    item.transitionTargetWidthPx = frozenPx
    item.layoutAnchor = anchor
    val overlays = snap.overlayExiting.filter {
        it.contentKey !in newKeys && it.alpha.value > 0.01f
    }
    return PlannedColumnSlot(
        column = PaneColumn(primary = item, overlayExiting = overlays),
        startLeft = snap.left,
        startRight = snap.right,
        targetLeft = targetEdge,
        targetRight = targetEdge,
    )
}

private fun <T : Any> enteringSqueezeSlot(
    entry: NavEntry<T>,
    reusable: AnimatedPaneItem<T>?,
    paneInfo: PaneInfo,
    startEdge: Float,
    targetLeft: Float,
    targetRight: Float,
    anchor: PaneLayoutAnchor,
    containerWidthPx: Int,
): PlannedColumnSlot<T> {
    val targetWidth = (targetRight - targetLeft).coerceAtLeast(0.05f)
    val lockedPx = targetPxForFraction(containerWidthPx, targetWidth)
    val item = if (reusable != null) {
        reusable.entry = entry
        reusable.paneInfo = paneInfo
        reusable.role = PaneMotionRole.Entering
        reusable.inPlaceTransition = false
        reusable.lockedContentWidthPx = lockedPx
        reusable.transitionTargetWidthPx = lockedPx
        reusable.layoutAnchor = anchor
        reusable
    } else {
        AnimatedPaneItem(
            contentKey = entry.contentKey,
            entry = entry,
            paneInfo = paneInfo,
            role = PaneMotionRole.Entering,
            layoutAnchor = anchor,
            inPlaceTransition = false,
            initialAlpha = 0f,
            initialScale = SCALE,
        ).apply {
            lockedContentWidthPx = lockedPx
            transitionTargetWidthPx = lockedPx
        }
    }
    return PlannedColumnSlot(
        column = PaneColumn(primary = item),
        startLeft = startEdge,
        startRight = startEdge,
        targetLeft = targetLeft,
        targetRight = targetRight,
    )
}

private fun targetPxForFraction(containerWidthPx: Int, fraction: Float): Int =
    if (containerWidthPx > 0) (containerWidthPx * fraction).roundToInt().coerceAtLeast(1) else 0

private fun <T : Any> finalizePlan(
    slots: List<PlannedColumnSlot<T>>,
): MultiPaneTransitionPlan<T> {
    val seenKeys = HashSet<Any>(slots.size * 2)
    val deduplicatedSlots = ArrayList<PlannedColumnSlot<T>>(slots.size)
    slots.forEach { slot ->
        if (seenKeys.add(slot.column.primary.contentKey)) {
            deduplicatedSlots.add(slot)
        }
    }
    deduplicatedSlots.forEach { slot ->
        slot.column.overlayExiting.retainAll { overlay -> seenKeys.add(overlay.contentKey) }
    }
    val boundaryCount = (deduplicatedSlots.size - 1).coerceAtLeast(0)
    val startBoundaries = List(boundaryCount) { k ->
        deduplicatedSlots[k].startRight.coerceIn(0f, 1f)
    }
    val targetBoundaries = List(boundaryCount) { k ->
        deduplicatedSlots[k].targetRight.coerceIn(0f, 1f)
    }
    return MultiPaneTransitionPlan(
        slots = deduplicatedSlots,
        startBoundaries = startBoundaries,
        targetBoundaries = targetBoundaries,
    )
}

@Composable
internal fun <T : Any> MultiPaneAnimatedHost(
    entries: List<NavEntry<T>>,
    resizeState: MultiPaneResizeState,
    modifier: Modifier = Modifier,
) {
    val spatialSpec = motionScheme.defaultSpatialSpec<Float>()
    val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
    val scope = rememberCoroutineScope()
    val state = remember {
        MultiPaneTransitionState<T>().apply {
            val initialWeights = Snapshot.withoutReadObservation { resizeState.weightsFor(entries) }
            initializeIfEmpty(entries, initialWeights)
        }
    }
    val entryKeys = remember(entries) { entries.map { it.contentKey } }
    val targetEntryKeySet = remember(entryKeys) { entryKeys.toHashSet() }
    val isCurrentSceneMultiPane = LocalIsCurrentSceneMultiPane.current
    val externalSceneEntryKeys = LocalExternalSceneEntryKeys.current

    SideEffect {
        state.updateEntriesInPlace(entries)
    }

    val containerWidthPxState = remember { mutableIntStateOf(0) }
    val hasContainerWidth by remember { derivedStateOf { containerWidthPxState.intValue > 0 } }
    val settledWidthDeltaPx = LocalMultiPaneSettledWidthDeltaPx.current
    val animationTracker = LocalMultiPaneAnimationTracker.current
    SideEffect {
        animationTracker?.isAnimating = state.isAnimating
    }
    DisposableEffect(animationTracker) {
        onDispose { animationTracker?.isAnimating = false }
    }

    LaunchedEffect(entryKeys) {
        val targetWeights = Snapshot.withoutReadObservation { resizeState.weightsFor(entries) }
        val currentWidthPx = containerWidthPxState.intValue
        val settledContainerWidthPx = if (currentWidthPx > 0) {
            (currentWidthPx + settledWidthDeltaPx()).coerceAtLeast(1)
        } else {
            0
        }
        state.transitionTo(
            entries = entries,
            weights = targetWeights,
            containerWidthPx = settledContainerWidthPx,
            scope = scope,
            spatialSpec = spatialSpec,
            effectsSpec = effectsSpec,
        )
    }

    val density = LocalDensity.current
    val dividerHitWidthPx = with(density) { PaneDividerHitWidth.roundToPx() }
    val minPaneWidthPx = with(density) { MinPaneWidth.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged {
                if (containerWidthPxState.intValue != it.width) {
                    containerWidthPxState.intValue = it.width
                }
            },
    ) {
        MultiPaneSlotsLayout(
            state = state,
            targetEntryKeys = targetEntryKeySet,
            isCurrentSceneMultiPane = isCurrentSceneMultiPane,
            externalSceneEntryKeys = externalSceneEntryKeys,
            modifier = Modifier.fillMaxSize(),
        )

        if (hasContainerWidth) {
            MultiPaneDividersOverlay(
                state = state,
                entries = entries,
                resizeState = resizeState,
                containerWidthPx = { containerWidthPxState.intValue },
                dividerHitWidthPx = dividerHitWidthPx,
                minPaneWidthPx = minPaneWidthPx,
                scope = scope,
                spatialSpec = spatialSpec,
            )
        }
    }
}

private data class PanePlacement(
    val placeable: Placeable,
    val leftPx: Int,
)

private fun <T : Any> collectRenderablePanes(
    columns: List<PaneColumn<T>>,
    targetEntryKeys: Set<Any>,
    isCurrentSceneMultiPane: Boolean,
    externalSceneEntryKeys: Map<Any, Int>,
): List<AnimatedPaneItem<T>> {
    val result = ArrayList<AnimatedPaneItem<T>>(columns.size * 2)
    val seenKeys = HashSet<Any>(columns.size * 2)
    fun tryAdd(pane: AnimatedPaneItem<T>) {
        val key = pane.contentKey
        val isTarget = key in targetEntryKeys
        if (!isTarget && (!isCurrentSceneMultiPane || externalSceneEntryKeys.containsKey(key))) {
            return
        }
        if (seenKeys.add(key)) {
            result.add(pane)
        }
    }
    columns.forEach { column ->
        column.overlayExiting.forEach(::tryAdd)
        tryAdd(column.primary)
    }
    return result
}

@Composable
private fun <T : Any> MultiPaneSlotsLayout(
    state: MultiPaneTransitionState<T>,
    targetEntryKeys: Set<Any>,
    isCurrentSceneMultiPane: Boolean,
    externalSceneEntryKeys: Map<Any, Int>,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier,
        content = {
            val panes = collectRenderablePanes(
                columns = state.columns,
                targetEntryKeys = targetEntryKeys,
                isCurrentSceneMultiPane = isCurrentSceneMultiPane,
                externalSceneEntryKeys = externalSceneEntryKeys,
            )
            panes.forEach { pane ->
                key(pane.contentKey) {
                    AnimatedPaneSlot(
                        pane = pane,
                        modifier = Modifier.layoutId(pane.contentKey),
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val totalWidth = constraints.maxWidth.coerceAtLeast(1)
        val totalHeight = constraints.maxHeight.coerceAtLeast(0)
        val columnCount = state.columns.size
        val measurableByKey = HashMap<Any, Measurable>(measurables.size)
        for (i in measurables.indices) {
            val m = measurables[i]
            m.layoutId?.let { measurableByKey[it] = m }
        }

        val placements = ArrayList<PanePlacement>(measurables.size)
        var prevRightPx = 0
        for (index in 0 until columnCount) {
            val column = state.columns[index]
            val leftPx = if (index == 0) 0 else prevRightPx
            val rawFrac = if (index == columnCount - 1) {
                1f
            } else {
                state.boundaries.getOrNull(index)?.value ?: 1f
            }
            val rightPx = (totalWidth * rawFrac).roundToInt().coerceIn(leftPx, totalWidth)
            prevRightPx = rightPx
            val slotWidthPx = (rightPx - leftPx).coerceAtLeast(0)
            val slotConstraints = Constraints.fixed(slotWidthPx, totalHeight)

            column.overlayExiting.forEach { exiting ->
                val m = measurableByKey[exiting.contentKey] ?: return@forEach
                placements.add(
                    PanePlacement(
                        placeable = m.measure(slotConstraints),
                        leftPx = leftPx,
                    ),
                )
            }

            val primary = column.primary
            primary.lastMeasuredSlotWidthPx = slotWidthPx
            val primaryMeasurable = measurableByKey[primary.contentKey] ?: continue
            placements.add(
                PanePlacement(
                    placeable = primaryMeasurable.measure(slotConstraints),
                    leftPx = leftPx,
                ),
            )
        }

        layout(totalWidth, totalHeight) {
            placements.forEach { placement ->
                placement.placeable.placeRelative(x = placement.leftPx, y = 0)
            }
        }
    }
}

@Composable
private fun <T : Any> AnimatedPaneSlot(
    pane: AnimatedPaneItem<T>,
    modifier: Modifier = Modifier,
) {
    val interactionBlocker = if (pane.role == PaneMotionRole.Exiting) {
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
        }
    } else {
        Modifier
    }

    val visualModifier = Modifier.graphicsLayer {
        clip = true
        val a = pane.alpha.value
        alpha = a
        val s = pane.scale.value
        scaleX = s
        scaleY = s
        // Avoid allocating full-height Skia offscreen FBOs for every fading pane during transitions.
        compositingStrategy = if (a < 0.999f) {
            CompositingStrategy.ModulateAlpha
        } else {
            CompositingStrategy.Auto
        }
    }.drawWithContent {
        if (pane.alpha.value > 0.001f && size.width > 0f && size.height > 0f) {
            drawContent()
        }
    }

    CompositionLocalProvider(
        LocalPaneInfo provides pane.paneInfo,
        LocalPaneTransitionTargetWidthPx provides pane.transitionTargetWidthPx,
    ) {
        Layout(
            modifier = modifier
                .then(visualModifier)
                .then(interactionBlocker),
            content = {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    propagateMinConstraints = true,
                ) {
                    pane.entry.Content()
                }
            },
        ) { measurables, constraints ->
            val slotWidthPx = constraints.maxWidth
            val heightPx = constraints.maxHeight
            val lockedPx = pane.lockedContentWidthPx
            val maxLockedSlotRatio = if (pane.role == PaneMotionRole.Staying) 1.08f else 1.03f
            val useLockedWidth = lockedPx > 0 && (
                pane.role == PaneMotionRole.Exiting ||
                    slotWidthPx <= (lockedPx * maxLockedSlotRatio).roundToInt()
                )
            val contentWidthPx = if (useLockedWidth) lockedPx else slotWidthPx.coerceAtLeast(1)
            val placeable = measurables.firstOrNull()?.measure(
                Constraints.fixed(contentWidthPx, heightPx),
            )
            layout(slotWidthPx, heightPx) {
                val child = placeable ?: return@layout
                val offsetX = when (pane.layoutAnchor) {
                    PaneLayoutAnchor.Start -> 0
                    PaneLayoutAnchor.End -> slotWidthPx - contentWidthPx
                }
                val overshootScaleX = if (
                    pane.role != PaneMotionRole.Exiting &&
                    useLockedWidth &&
                    slotWidthPx > contentWidthPx
                ) {
                    slotWidthPx.toFloat() / contentWidthPx.toFloat()
                } else {
                    1f
                }
                val originX = if (pane.layoutAnchor == PaneLayoutAnchor.End) 1f else 0f
                // Isolate the pane's display list in its own layer sized at contentWidthPx so
                // resizing the outer clip slot never invalidates or re-records a locked pane.
                child.placeRelativeWithLayer(x = offsetX, y = 0) {
                    scaleX = overshootScaleX
                    transformOrigin = TransformOrigin(originX, 0.5f)
                }
            }
        }
    }
}

@Composable
private fun <T : Any> MultiPaneDividersOverlay(
    state: MultiPaneTransitionState<T>,
    entries: List<NavEntry<T>>,
    resizeState: MultiPaneResizeState,
    containerWidthPx: () -> Int,
    dividerHitWidthPx: Int,
    minPaneWidthPx: Float,
    scope: CoroutineScope,
    spatialSpec: FiniteAnimationSpec<Float>,
) {
    val boundaryCount = state.boundaries.size
    val canResize = !state.isAnimating && boundaryCount == entries.lastIndex && entries.size >= 2
    val dragSession = remember { DividerDragSession() }
    DisposableEffect(canResize, dragSession) {
        if (!canResize) {
            dragSession.flushJob?.cancel()
            dragSession.flushJob = null
            dragSession.hasPendingDelta = false
        }
        onDispose {
            dragSession.flushJob?.cancel()
            dragSession.flushJob = null
            dragSession.hasPendingDelta = false
        }
    }

    if (canResize) {
        for (dividerIndex in 0 until boundaryCount) {
            val slot = state.boundaries[dividerIndex]
            PaneResizeDivider(
                dividerIndex = dividerIndex,
                paneCount = entries.size,
                modifier = Modifier.offset {
                    val boundaryX = (containerWidthPx() * slot.value.coerceIn(0f, 1f)).roundToInt()
                    IntOffset(x = boundaryX - dividerHitWidthPx / 2, y = 0)
                },
                onDragStart = {
                    dragSession.flushJob?.cancel()
                    dragSession.flushJob = null
                    dragSession.startWeights = Snapshot.withoutReadObservation {
                        resizeState.weightsFor(entries)
                    }
                    dragSession.pendingDeltaPx = 0f
                    dragSession.hasPendingDelta = false
                    state.beginDrag()
                },
                onDragFromStart = { totalDeltaPx ->
                    scheduleDividerDragFlush(
                        dragSession = dragSession,
                        scope = scope,
                        entries = entries,
                        resizeState = resizeState,
                        state = state,
                        dividerIndex = dividerIndex,
                        totalDeltaPx = totalDeltaPx,
                        containerWidthPx = containerWidthPx,
                        minPaneWidthPx = minPaneWidthPx,
                    )
                },
                onDragEnd = {
                    dragSession.flushJob?.cancel()
                    dragSession.flushJob = null
                    if (dragSession.hasPendingDelta) {
                        dragSession.hasPendingDelta = false
                        applyDividerDragDelta(
                            entries = entries,
                            resizeState = resizeState,
                            state = state,
                            startWeights = dragSession.startWeights,
                            dividerIndex = dividerIndex,
                            totalDeltaPx = dragSession.pendingDeltaPx,
                            totalContentWidthPx = containerWidthPx().toFloat().coerceAtLeast(1f),
                            minPaneWidthPx = minPaneWidthPx,
                        )
                    }
                },
                onReset = {
                    resizeState.reset(entries.size)
                    val defaultWeights = Snapshot.withoutReadObservation {
                        resizeState.weightsFor(entries)
                    }
                    state.animateToWeights(
                        entries = entries,
                        weights = defaultWeights,
                        containerWidthPx = containerWidthPx(),
                        scope = scope,
                        spatialSpec = spatialSpec,
                    )
                },
            )
        }
        return
    }

    val dividerColor = colorScheme.outlineVariant.copy(alpha = 0.45f)
    val halfLinePx = with(LocalDensity.current) { 1.dp.roundToPx() / 2 }
    for (boundaryIndex in 0 until boundaryCount) {
        val slot = state.boundaries[boundaryIndex]
        Box(
            modifier = Modifier
                .offset {
                    val boundaryX = (containerWidthPx() * slot.value.coerceIn(0f, 1f)).roundToInt()
                    IntOffset(x = boundaryX - halfLinePx, y = 0)
                }
                .width(1.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    val f = slot.value
                    val edgeFade = (min(f, 1f - f) / 0.02f).coerceIn(0f, 1f)
                    alpha = edgeFade
                }
                .background(dividerColor),
        )
    }
}

private fun <T : Any> scheduleDividerDragFlush(
    dragSession: DividerDragSession,
    scope: CoroutineScope,
    entries: List<NavEntry<T>>,
    resizeState: MultiPaneResizeState,
    state: MultiPaneTransitionState<T>,
    dividerIndex: Int,
    totalDeltaPx: Float,
    containerWidthPx: () -> Int,
    minPaneWidthPx: Float,
) {
    dragSession.pendingDeltaPx = totalDeltaPx
    dragSession.hasPendingDelta = true
    if (dragSession.flushJob?.isActive == true) return
    dragSession.flushJob = scope.launch {
        while (dragSession.hasPendingDelta) {
            dragSession.hasPendingDelta = false
            applyDividerDragDelta(
                entries = entries,
                resizeState = resizeState,
                state = state,
                startWeights = dragSession.startWeights,
                dividerIndex = dividerIndex,
                totalDeltaPx = dragSession.pendingDeltaPx,
                totalContentWidthPx = containerWidthPx().toFloat().coerceAtLeast(1f),
                minPaneWidthPx = minPaneWidthPx,
            )
            withFrameNanos { }
        }
    }
}

private fun <T : Any> applyDividerDragDelta(
    entries: List<NavEntry<T>>,
    resizeState: MultiPaneResizeState,
    state: MultiPaneTransitionState<T>,
    startWeights: List<Float>,
    dividerIndex: Int,
    totalDeltaPx: Float,
    totalContentWidthPx: Float,
    minPaneWidthPx: Float,
) {
    if (startWeights.size != entries.size) return
    val updated = resizeState.resizeFromStart(
        entries = entries,
        startWeights = startWeights,
        dividerIndex = dividerIndex,
        totalDeltaPx = totalDeltaPx,
        totalContentWidthPx = totalContentWidthPx,
        minPaneWidthPx = minPaneWidthPx,
    )
    state.snapBoundariesImmediate(entries, updated)
}

private class DividerDragSession {
    var startWeights: List<Float> = emptyList()
    var pendingDeltaPx: Float = 0f
    var hasPendingDelta: Boolean = false
    var flushJob: Job? = null
}

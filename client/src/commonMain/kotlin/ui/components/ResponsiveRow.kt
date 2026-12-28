package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job

interface ResponsiveRowScope {
    fun item(
        priority: Int,
        key: Any? = null,
        weight: Float = 0f,
        whenItemHidden: Any? = null,
        whenItemVisible: Any? = null,
        preferredWidth: Dp,
        content: @Composable () -> Unit,
    )

    fun spacer(whenItemHidden: Any, key: Any? = null, weight: Float = 1f)
}

private data class ResponsiveRowItem(
    val priority: Int,
    val key: Any,
    val weight: Float,
    val preferredWidth: Dp,
    val whenItemHidden: Any? = null,
    val whenItemVisible: Any? = null,
    val content: @Composable () -> Unit,
)

private class ResponsiveRowScopeImpl : ResponsiveRowScope {
    val items = mutableListOf<ResponsiveRowItem>()

    override fun item(
        priority: Int,
        key: Any?,
        weight: Float,
        whenItemHidden: Any?,
        whenItemVisible: Any?,
        preferredWidth: Dp,
        content: @Composable () -> Unit,
    ) {
        require(weight >= 0f) { "weight must be >= 0" }
        require(whenItemHidden == null || whenItemVisible == null) {
            "ResponsiveRow item cannot depend on both hidden and visible state"
        }
        items +=
            ResponsiveRowItem(
                priority = priority,
                key = key ?: items.size,
                weight = weight,
                preferredWidth = preferredWidth,
                whenItemHidden = whenItemHidden,
                whenItemVisible = whenItemVisible,
                content = content,
            )
    }

    override fun spacer(whenItemHidden: Any, key: Any?, weight: Float) {
        require(weight >= 0f) { "weight must be >= 0" }
        items +=
            ResponsiveRowItem(
                priority = Int.MIN_VALUE,
                key = key ?: items.size,
                weight = weight,
                preferredWidth = 0.dp,
                whenItemHidden = whenItemHidden,
                content = {},
            )
    }
}

private data class ResponsiveRowDefinition(
    val priority: Int,
    val key: Any,
    val weight: Float,
    val preferredWidth: Dp,
    val hiddenDependency: Any?,
    val visibleDependency: Any?,
)

private class ResponsiveRowItemState(initialVisible: Boolean) {
    val visibility = Animatable(if (initialVisible) 1f else 0f)
    var placementOffset = Animatable(IntOffset.Zero, IntOffset.VectorConverter)
        private set
    var mounted by mutableStateOf(initialVisible)
        private set
    var targetVisible = initialVisible
        private set
    var width = 0
    private var targetPosition: IntOffset? = null
    private var visibilityJob: Job? = null
    private var positionJob: Job? = null

    val position: IntOffset
        get() = (targetPosition ?: IntOffset.Zero) + placementOffset.value

    fun show(visible: Boolean, scope: CoroutineScope, spec: FiniteAnimationSpec<Float>) {
        if (targetVisible == visible) return
        targetVisible = visible
        visibilityJob?.cancel()
        if (visible) mounted = true
        visibilityJob = scope.launch {
            visibility.animateTo(if (visible) 1f else 0f, spec)
            if (!targetVisible) mounted = false
        }
    }

    fun move(
        target: IntOffset,
        animate: Boolean,
        scope: CoroutineScope,
        spec: FiniteAnimationSpec<IntOffset>,
    ) {
        if (targetPosition == target) return
        val previousTarget = targetPosition
        targetPosition = target
        // Container resizing already supplies the current layout position. Only animate
        // the displacement caused by a reflow, so live resize does not acquire spring lag.
        if (previousTarget == null || !animate) return
        val initialOffset = previousTarget + placementOffset.value - target
        val velocity = placementOffset.velocity
        positionJob?.cancel()
        val offset = Animatable(initialOffset, IntOffset.VectorConverter)
        placementOffset = offset
        positionJob = scope.launch { offset.animateTo(IntOffset.Zero, spec, velocity) }
    }

    fun dispose() {
        visibilityJob?.cancel()
        positionJob?.cancel()
    }
}

private class ResponsiveRowFit(
    val visible: BooleanArray,
    val widths: IntArray,
    val contentWidth: Int
)

/** Precompute priorities/dependencies once, and cache the last fitting result across animation frames. */
private class ResponsiveRowPlan(val definitions: List<ResponsiveRowDefinition>) {
    val indexByKey = definitions.indices.associateBy { definitions[it].key }
    private val ranked = definitions.indices.sortedWith(
        @Suppress("RemoveExplicitTypeArguments")
        compareByDescending<Int> { definitions[it].priority }.thenBy { it }
    )
    private val hidden = IntArray(definitions.size) { index ->
        definitions[index].hiddenDependency?.let { key ->
            indexByKey[key] ?: error("ResponsiveRow item references unknown item key: $key")
        } ?: -1
    }
    private val visible = IntArray(definitions.size) { index ->
        definitions[index].visibleDependency?.let { key ->
            indexByKey[key] ?: error("ResponsiveRow item references unknown item key: $key")
        } ?: -1
    }
    private var lastWidth = -1
    private var lastSpacing = -1
    private var lastDensity = Float.NaN
    var lastFit: ResponsiveRowFit? = null
        private set

    init {
        require(indexByKey.size == definitions.size) { "ResponsiveRow item keys must be unique" }
    }

    fun fit(maxWidth: Int, spacing: Int, density: Float): ResponsiveRowFit {
        if (maxWidth == lastWidth && spacing == lastSpacing && density == lastDensity) return checkNotNull(
            lastFit
        )
        val bounded = maxWidth != Constraints.Infinity
        val available = if (bounded) maxWidth else Int.MAX_VALUE / 4
        if (available == 0) return ResponsiveRowFit(
            BooleanArray(definitions.size),
            IntArray(definitions.size),
            0
        ).also {
            lastWidth = maxWidth
            lastSpacing = spacing
            lastDensity = density
            lastFit = it
        }
        val widths = IntArray(definitions.size) {
            (definitions[it].preferredWidth.value * density).roundToInt().coerceIn(0, available)
        }
        val unconditional = BooleanArray(definitions.size) { hidden[it] < 0 && visible[it] < 0 }
        fun select(eligible: BooleanArray, required: BooleanArray): BooleanArray {
            val selected = BooleanArray(definitions.size)
            var used = 0
            var count = 0
            fun add(index: Int, force: Boolean) {
                if (selected[index]) return
                val occupiesWidth = widths[index] > 0 || definitions[index].weight > 0f
                val needed = widths[index] + if (occupiesWidth && count > 0) spacing else 0
                if (!force && bounded && used + needed > available) return
                selected[index] = true
                used += needed
                if (occupiesWidth) count++
            }
            required.indices.forEach { if (required[it]) add(it, force = true) }
            ranked.forEach { if (eligible[it]) add(it, force = false) }
            return selected
        }

        val base = select(unconditional, BooleanArray(definitions.size))
        val eligible = unconditional.copyOf()
        val required = BooleanArray(definitions.size)
        definitions.indices.forEach { index ->
            val hiddenIndex = hidden[index]
            val visibleIndex = visible[index]
            if (hiddenIndex >= 0 && !base[hiddenIndex]) eligible[index] = true
            if (visibleIndex >= 0 && base[visibleIndex]) {
                eligible[index] = true
                required[visibleIndex] = true
            }
        }
        definitions.indices.forEach {
            if (eligible[it] && hidden[it] >= 0) eligible[hidden[it]] = false
        }
        val selected = select(eligible, required)
        var totalWeight = 0f
        var baseWidth = 0
        var count = 0
        var lastWeighted = -1
        definitions.indices.forEach { index ->
            if (selected[index]) {
                val item = definitions[index]
                if (widths[index] > 0 || item.weight > 0f) {
                    if (count++ > 0) baseWidth += spacing
                }
                baseWidth += widths[index]
                totalWeight += item.weight
                if (item.weight > 0f) lastWeighted = index
            }
        }
        val extra = if (bounded) (available - baseWidth).coerceAtLeast(0) else 0
        var remaining = extra
        if (totalWeight > 0f) definitions.indices.forEach { index ->
            if (selected[index] && definitions[index].weight > 0f) {
                val share = if (index == lastWeighted) remaining
                else (extra * definitions[index].weight / totalWeight).roundToInt()
                    .coerceAtMost(remaining)
                widths[index] += share
                remaining -= share
            }
        }
        return ResponsiveRowFit(selected, widths, baseWidth + extra - remaining).also {
            lastWidth = maxWidth
            lastSpacing = spacing
            lastDensity = density
            lastFit = it
        }
    }
}

/** Follow current constraints; animate retained controls when the visible selection changes. */
@Composable
fun ResponsiveRow(
    modifier: Modifier = Modifier,
    spacing: Dp = 0.dp,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    animationSpec: FiniteAnimationSpec<Float> = motionScheme.defaultEffectsSpec(),
    placementAnimationSpec: FiniteAnimationSpec<IntOffset> = motionScheme.defaultEffectsSpec(),
    content: ResponsiveRowScope.() -> Unit,
) {
    val items = ResponsiveRowScopeImpl().apply(content).items
    val definitions = items.map {
        ResponsiveRowDefinition(
            it.priority,
            it.key,
            it.weight,
            it.preferredWidth,
            it.whenItemHidden,
            it.whenItemVisible
        )
    }
    val plan = remember(definitions) { ResponsiveRowPlan(definitions) }
    val states = remember { mutableMapOf<Any, ResponsiveRowItemState>() }
    val scope = rememberCoroutineScope()
    SideEffect {
        val removed = states.keys.filter { it !in plan.indexByKey }
        removed.forEach { states.remove(it)?.dispose() }
    }
    SubcomposeLayout(modifier) { constraints ->
        if (items.isEmpty()) return@SubcomposeLayout layout(
            constraints.minWidth,
            constraints.minHeight
        ) {}
        val spacingPx = spacing.roundToPx()
        val previousFit = plan.lastFit
        val fit = plan.fit(constraints.maxWidth, spacingPx, density)
        val reflow = previousFit == null || !previousFit.visible.contentEquals(fit.visible)
        val rowWidth = (if (constraints.hasBoundedWidth) constraints.maxWidth else fit.contentWidth)
            .coerceIn(constraints.minWidth, constraints.maxWidth)
        val itemStates = items.mapIndexed { index, item ->
            states.getOrPut(item.key) { ResponsiveRowItemState(fit.visible[index]) }.also { state ->
                state.show(fit.visible[index], scope, animationSpec)
                if (fit.visible[index]) state.width = fit.widths[index]
            }
        }
        val placeables = items.mapIndexed { index, item ->
            val state = itemStates[index]
            if (!state.mounted) null
            else subcompose(item.key) { Box { item.content() } }.single().measure(
                Constraints(
                    minWidth = state.width,
                    maxWidth = state.width,
                    maxHeight = constraints.maxHeight
                )
            )
        }
        val height = (placeables.maxOfOrNull { it?.height ?: 0 } ?: 0)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        var x = 0
        var occupied = false
        items.indices.forEach { index ->
            if (!fit.visible[index]) return@forEach
            val state = itemStates[index]
            if (state.width > 0 || items[index].weight > 0f) {
                if (occupied) x += spacingPx
                occupied = true
            }
            val child = placeables[index] ?: return@forEach
            val physicalX =
                if (layoutDirection == LayoutDirection.Ltr) x else rowWidth - x - child.width
            state.move(
                IntOffset(physicalX, verticalAlignment.align(child.height, height)),
                reflow,
                scope,
                placementAnimationSpec,
            )
            x += state.width
        }
        layout(rowWidth, height) {
            placeables.forEachIndexed { index, child ->
                val state = itemStates[index]
                if (child != null && state.visibility.value > 0.001f) {
                    val position = state.position
                    child.placeWithLayer(position.x, position.y) {
                        val opacity = state.visibility.value.coerceIn(0f, 1f)
                        alpha = opacity
                        scaleX = 0.94f + 0.06f * opacity
                        scaleY = scaleX
                        transformOrigin = TransformOrigin.Center
                    }
                }
            }
        }
    }
}

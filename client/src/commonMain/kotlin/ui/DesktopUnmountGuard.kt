@file:OptIn(ExperimentalAtomicApi::class)

package dev.brahmkshatriya.echo.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/**
 * Reference-counted guard that prevents the desktop shell from unmounting `App()` on window
 * minimize whenever sensitive transient UI or in-flight user work is active (e.g. open login
 * dialogs, modal sheets, active text input, dirty forms, file pickers, or in-flight installs).
 */
@Stable
class DesktopUnmountGuard {
    private val pinCount = MutableStateFlow(0)
    private val _isBlocked = MutableStateFlow(false)

    val isBlockedFlow: StateFlow<Boolean> = _isBlocked.asStateFlow()

    val isUnsafeToUnmount: Boolean
        get() = pinCount.value > 0

    class Pin internal constructor(
        private val onRelease: () -> Unit,
    ) {
        private val released = AtomicBoolean(false)

        fun release() {
            if (released.compareAndSet(expectedValue = false, newValue = true)) {
                onRelease()
            }
        }
    }

    fun pinUnsafeToUnmount(): Pin {
        val next = pinCount.updateAndGet { it + 1 }
        _isBlocked.value = next > 0
        return Pin {
            val remaining = pinCount.updateAndGet { (it - 1).coerceAtLeast(0) }
            _isBlocked.value = remaining > 0
        }
    }

    suspend inline fun <T> withUnmountBlocked(block: suspend () -> T): T {
        val pin = pinUnsafeToUnmount()
        return try {
            block()
        } finally {
            pin.release()
        }
    }
}

val LocalDesktopUnmountGuard = staticCompositionLocalOf<DesktopUnmountGuard?> { null }

/**
 * Convenience suspend helper that runs `block` with unmount blocked when this guard is non-null.
 */
suspend inline fun <T> DesktopUnmountGuard?.withUnmountBlockedOrRun(
    block: suspend () -> T,
): T = if (this != null) withUnmountBlocked(block) else block()

/**
 * Keeps [LocalDesktopUnmountGuard] pinned while [blocked] is `true` and this composable remains
 * in the composition.
 */
@Composable
fun BlockDesktopUnmountEffect(blocked: Boolean = true) {
    val guard = LocalDesktopUnmountGuard.current
    DisposableEffect(guard, blocked) {
        if (guard == null || !blocked) {
            return@DisposableEffect onDispose {}
        }
        val pin = guard.pinUnsafeToUnmount()
        onDispose { pin.release() }
    }
}

enum class AppActivityKind {
    General,
    ExtensionInstall,
    ExtensionUninstall,
    WasmCompile,
    LinkOpenerBuild,
    ;

    val opensExtensions: Boolean
        get() = this != General
}

/**
 * Tracks non-blocking foreground activity pills (such as opening links, installing dropped
 * packages, or building helpers) and coordinates them with [DesktopUnmountGuard] when attached.
 */
@Stable
class AppActivityStatusController(
    private val unmountGuard: DesktopUnmountGuard? = null,
) {
    data class ActiveEntry(
        val id: Long,
        val message: String,
        val opensExtensions: Boolean = false,
    )

    data class ExtensionInstallProgress(
        val id: Long,
        val label: String,
        val stage: String,
        val isActive: Boolean,
        val progressFraction: Float? = null,
    )

    private data class ActivityRecord(
        val id: Long,
        val kind: AppActivityKind,
        val message: String,
        val installLabel: String? = null,
        val installStage: String? = null,
        val installActive: Boolean = false,
        val progressFraction: Float? = null,
    )

    private data class State(
        val entries: List<ActivityRecord> = emptyList(),
        val dismissedIds: Set<Long> = emptySet(),
        val suppressionCount: Int = 0,
    ) {
        val activeExtensionInstalls: List<ExtensionInstallProgress>
            get() = entries.mapNotNull { record ->
                if (record.kind != AppActivityKind.ExtensionInstall) return@mapNotNull null
                ExtensionInstallProgress(
                    id = record.id,
                    label = record.installLabel ?: record.message,
                    stage = record.installStage ?: "Installing…",
                    isActive = record.installActive,
                    progressFraction = record.progressFraction,
                )
            }

        val visibleEntry: ActiveEntry?
            get() = resolveVisibleEntry()

        private fun resolveVisibleEntry(): ActiveEntry? {
            if (suppressionCount > 0) return null
            val undismissed = entries.filter { it.id !in dismissedIds }
            if (undismissed.isEmpty()) return null
            val allInstalls = entries.filter { it.kind == AppActivityKind.ExtensionInstall }
            if (allInstalls.size > 1 && allInstalls.any { it.id !in dismissedIds }) {
                val latestNonWasm = undismissed.lastOrNull { it.kind != AppActivityKind.WasmCompile }
                if (latestNonWasm == null || latestNonWasm.kind == AppActivityKind.ExtensionInstall) {
                    return ActiveEntry(
                        id = allInstalls.last().id,
                        message = "Installing ${allInstalls.size} extensions…",
                        opensExtensions = true,
                    )
                }
                return ActiveEntry(
                    id = latestNonWasm.id,
                    message = latestNonWasm.message,
                    opensExtensions = latestNonWasm.kind.opensExtensions,
                )
            }
            val latest = undismissed.last()
            return ActiveEntry(
                id = latest.id,
                message = latest.message,
                opensExtensions = latest.kind.opensExtensions,
            )
        }
    }

    private val nextId = AtomicLong(1L)
    private val consumedFocusNonce = AtomicLong(0L)
    private val state = MutableStateFlow(State())
    private val _currentEntry = MutableStateFlow<ActiveEntry?>(null)
    private val _currentMessage = MutableStateFlow<String?>(null)
    private val _hasActiveWork = MutableStateFlow(false)
    private val _activeExtensionInstalls = MutableStateFlow<List<ExtensionInstallProgress>>(emptyList())
    private val _extensionsFocusNonce = MutableStateFlow(0L)

    val currentEntry: StateFlow<ActiveEntry?> = _currentEntry.asStateFlow()
    val currentMessage: StateFlow<String?> = _currentMessage.asStateFlow()
    val hasActiveWork: StateFlow<Boolean> = _hasActiveWork.asStateFlow()
    val activeExtensionInstalls: StateFlow<List<ExtensionInstallProgress>> = _activeExtensionInstalls.asStateFlow()
    val extensionsFocusNonce: StateFlow<Long> = _extensionsFocusNonce.asStateFlow()

    class Token internal constructor(
        private val onUpdate: (String) -> Unit,
        private val onFinish: () -> Unit,
    ) {
        private val finished = AtomicBoolean(false)

        fun update(message: String) {
            if (!finished.load()) onUpdate(message)
        }

        fun finish() {
            if (finished.compareAndSet(expectedValue = false, newValue = true)) {
                onFinish()
            }
        }
    }

    class ExtensionInstallToken internal constructor(
        private val onUpdate: (label: String?, stage: String?, isActive: Boolean?, progressFraction: Float?) -> Unit,
        private val onFinish: () -> Unit,
    ) {
        private val finished = AtomicBoolean(false)

        fun update(
            label: String? = null,
            stage: String? = null,
            isActive: Boolean? = null,
            progressFraction: Float? = null,
        ) {
            if (!finished.load()) onUpdate(label, stage, isActive, progressFraction)
        }

        fun finish() {
            if (finished.compareAndSet(expectedValue = false, newValue = true)) {
                onFinish()
            }
        }
    }

    class SuppressionPin internal constructor(
        private val onRelease: () -> Unit,
    ) {
        private val released = AtomicBoolean(false)

        fun release() {
            if (released.compareAndSet(expectedValue = false, newValue = true)) {
                onRelease()
            }
        }
    }

    fun begin(
        message: String,
        kind: AppActivityKind = AppActivityKind.General,
    ): Token {
        val id = nextId.addAndFetch(1L)
        val pin = unmountGuard?.pinUnsafeToUnmount()
        updateState { current ->
            current.copy(entries = current.entries + ActivityRecord(id = id, kind = kind, message = message))
        }
        return Token(
            onUpdate = { nextMessage -> updateEntryMessage(id, nextMessage) },
            onFinish = {
                removeEntry(id)
                pin?.release()
            },
        )
    }

    fun beginExtensionInstall(
        label: String,
        stage: String = "Installing…",
        isActive: Boolean = true,
        progressFraction: Float? = null,
    ): ExtensionInstallToken {
        val id = nextId.addAndFetch(1L)
        val pin = unmountGuard?.pinUnsafeToUnmount()
        val record = ActivityRecord(
            id = id,
            kind = AppActivityKind.ExtensionInstall,
            message = "Installing $label…",
            installLabel = label,
            installStage = stage,
            installActive = isActive,
            progressFraction = progressFraction,
        )
        updateState { current -> current.copy(entries = current.entries + record) }
        return ExtensionInstallToken(
            onUpdate = { nextLabel, nextStage, nextActive, nextFraction ->
                updateInstallEntry(id, nextLabel, nextStage, nextActive, nextFraction)
            },
            onFinish = {
                removeEntry(id)
                pin?.release()
            },
        )
    }

    private fun updateEntryMessage(id: Long, nextMessage: String) {
        updateState { current ->
            current.copy(entries = current.entries.map { if (it.id == id) it.copy(message = nextMessage) else it })
        }
    }

    private fun updateInstallEntry(
        id: Long,
        nextLabel: String?,
        nextStage: String?,
        nextActive: Boolean?,
        nextFraction: Float?,
    ) {
        updateState { current ->
            val updated = current.entries.map { entry ->
                if (entry.id != id) {
                    entry
                } else {
                    val resolvedLabel = nextLabel ?: entry.installLabel
                    entry.copy(
                        message = if (resolvedLabel != null) "Installing $resolvedLabel…" else entry.message,
                        installLabel = resolvedLabel,
                        installStage = nextStage ?: entry.installStage,
                        installActive = nextActive ?: entry.installActive,
                        progressFraction = nextFraction ?: entry.progressFraction,
                    )
                }
            }
            current.copy(entries = updated)
        }
    }

    private fun removeEntry(id: Long) {
        updateState { current ->
            current.copy(
                entries = current.entries.filterNot { it.id == id },
                dismissedIds = current.dismissedIds - id,
            )
        }
    }

    fun dismissAllActive() {
        updateState { current ->
            if (current.entries.isEmpty()) {
                current
            } else {
                current.copy(dismissedIds = current.dismissedIds + current.entries.map { it.id })
            }
        }
    }

    fun pinSuppressed(): SuppressionPin {
        updateState { current -> current.copy(suppressionCount = current.suppressionCount + 1) }
        return SuppressionPin {
            updateState { current ->
                current.copy(suppressionCount = (current.suppressionCount - 1).coerceAtLeast(0))
            }
        }
    }

    fun requestFocusExtensions() {
        _extensionsFocusNonce.updateAndGet { it + 1L }
    }

    fun consumeExtensionsFocusRequest(nonce: Long): Boolean {
        if (nonce <= 0L) return false
        while (true) {
            val prev = consumedFocusNonce.load()
            if (nonce <= prev) return false
            if (consumedFocusNonce.compareAndSet(prev, nonce)) return true
        }
    }

    suspend fun <T> runActivity(
        initialMessage: String,
        kind: AppActivityKind = AppActivityKind.General,
        block: suspend (updateMessage: (String) -> Unit) -> T,
    ): T {
        val token = begin(initialMessage, kind = kind)
        return try {
            block(token::update)
        } finally {
            token.finish()
        }
    }

    private fun updateState(transform: (State) -> State) {
        val next = state.updateAndGet(transform)
        val visible = next.visibleEntry
        _currentEntry.value = visible
        _currentMessage.value = visible?.message
        _hasActiveWork.value = next.entries.isNotEmpty()
        _activeExtensionInstalls.value = next.activeExtensionInstalls
    }
}

val LocalAppActivityStatus = staticCompositionLocalOf<AppActivityStatusController?> { null }

/**
 * Suppresses [AppActivityStatusPill] while [suppressed] is `true` and this composable stays in
 * composition, without releasing any underlying [DesktopUnmountGuard] pins.
 */
@Composable
fun SuppressAppActivityStatusEffect(suppressed: Boolean = true) {
    val controller = LocalAppActivityStatus.current
    DisposableEffect(controller, suppressed) {
        if (controller == null || !suppressed) {
            return@DisposableEffect onDispose {}
        }
        val pin = controller.pinSuppressed()
        onDispose { pin.release() }
    }
}

internal enum class ActivityPillDragAxis {
    Horizontal,
    VerticalUp,
}

internal sealed interface ActivityPillDismissDecision {
    data class Horizontal(val targetOffsetX: Float) : ActivityPillDismissDecision

    data class Up(val targetOffsetY: Float) : ActivityPillDismissDecision

    data object SnapBack : ActivityPillDismissDecision
}

internal fun resolveActivityPillDragAxis(
    totalDx: Float,
    totalDy: Float,
): ActivityPillDragAxis? {
    if (abs(totalDx) < 1f && abs(totalDy) < 1f) return null
    return when {
        totalDy < 0f && abs(totalDy) > abs(totalDx) -> ActivityPillDragAxis.VerticalUp
        abs(totalDx) >= abs(totalDy) -> ActivityPillDragAxis.Horizontal
        else -> null
    }
}

internal fun resolveActivityPillDismissDecision(
    axis: ActivityPillDragAxis?,
    offsetX: Float,
    offsetY: Float,
    velocityX: Float,
    velocityY: Float,
    pillWidthPx: Float,
    pillHeightPx: Float,
    densityScale: Float,
): ActivityPillDismissDecision = when (axis) {
    ActivityPillDragAxis.Horizontal -> resolveHorizontalDismiss(
        offsetX = offsetX,
        velocityX = velocityX,
        pillWidthPx = pillWidthPx,
        densityScale = densityScale,
    )
    ActivityPillDragAxis.VerticalUp -> resolveUpwardDismiss(
        offsetY = offsetY,
        velocityY = velocityY,
        pillHeightPx = pillHeightPx,
        densityScale = densityScale,
    )
    null -> ActivityPillDismissDecision.SnapBack
}

private fun resolveHorizontalDismiss(
    offsetX: Float,
    velocityX: Float,
    pillWidthPx: Float,
    densityScale: Float,
): ActivityPillDismissDecision {
    val distanceThreshold = maxOf(pillWidthPx * 0.35f, 64f * densityScale)
    val flingThreshold = 360f * densityScale
    val opposingFling = abs(velocityX) >= flingThreshold && offsetX * velocityX < 0f
    if (opposingFling) return ActivityPillDismissDecision.SnapBack
    val pastDistance = abs(offsetX) >= distanceThreshold
    val pastFling = abs(velocityX) >= flingThreshold && (offsetX == 0f || offsetX * velocityX >= 0f)
    if (!pastDistance && !pastFling) return ActivityPillDismissDecision.SnapBack
    val direction = when {
        pastFling && velocityX != 0f -> if (velocityX > 0f) 1f else -1f
        offsetX >= 0f -> 1f
        else -> -1f
    }
    val targetOffset = direction * maxOf(pillWidthPx * 1.25f, 160f * densityScale)
    return ActivityPillDismissDecision.Horizontal(targetOffset)
}

private fun resolveUpwardDismiss(
    offsetY: Float,
    velocityY: Float,
    pillHeightPx: Float,
    densityScale: Float,
): ActivityPillDismissDecision {
    val distanceThreshold = maxOf(pillHeightPx * 0.45f, 28f * densityScale)
    val flingThreshold = 280f * densityScale
    if (velocityY >= flingThreshold) return ActivityPillDismissDecision.SnapBack
    val pastDistance = -offsetY >= distanceThreshold
    val pastFling = -velocityY >= flingThreshold && offsetY <= 0f
    if (!pastDistance && !pastFling) return ActivityPillDismissDecision.SnapBack
    val targetOffset = -maxOf(pillHeightPx * 1.6f, 84f * densityScale)
    return ActivityPillDismissDecision.Up(targetOffset)
}

@Composable
internal fun AppActivityStatusPill(
    controller: AppActivityStatusController,
    modifier: Modifier = Modifier,
    onOpenExtensions: (() -> Unit)? = null,
) {
    val currentEntry by controller.currentEntry.collectAsState()
    val hasActiveWork by controller.hasActiveWork.collectAsState()
    BlockDesktopUnmountEffect(blocked = hasActiveWork)
    var renderedEntry by remember { mutableStateOf<AppActivityStatusController.ActiveEntry?>(null) }
    if (currentEntry != null) {
        renderedEntry = currentEntry
    }

    AnimatedVisibility(
        visible = currentEntry != null,
        modifier = modifier,
        enter = fadeIn(motionScheme.fastEffectsSpec()) + slideInVertically { -it },
        exit = fadeOut(motionScheme.fastEffectsSpec()) + slideOutVertically { -it },
    ) {
        val entry = renderedEntry ?: return@AnimatedVisibility
        SwipeableActivityStatusPillContent(
            entry = entry,
            currentEntryId = currentEntry?.id,
            onDismiss = controller::dismissAllActive,
            onOpenExtensions = if (entry.opensExtensions) onOpenExtensions else null,
        )
    }
}

@Composable
private fun SwipeableActivityStatusPillContent(
    entry: AppActivityStatusController.ActiveEntry,
    currentEntryId: Long?,
    onDismiss: () -> Unit,
    onOpenExtensions: (() -> Unit)?,
) {
    val latestEntryId by rememberUpdatedState(currentEntryId)
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestOnOpenExtensions by rememberUpdatedState(onOpenExtensions)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val snapBackSpec = motionScheme.fastSpatialSpec<Float>()
    val dismissSpec = motionScheme.fastEffectsSpec<Float>()
    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }
    var pillSize by remember { mutableStateOf(IntSize.Zero) }
    var activeAnimation by remember { mutableStateOf<Job?>(null) }
    var dismissedEntryId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(currentEntryId) {
        if (currentEntryId != null && dismissedEntryId != null && currentEntryId != dismissedEntryId) {
            activeAnimation?.cancel()
            dismissedEntryId = null
            offsetX.snapTo(0f)
            offsetY.snapTo(0f)
        }
    }

    val launchRelease: (ActivityPillDismissDecision) -> Unit = { decision ->
        activeAnimation?.cancel()
        activeAnimation = scope.launch {
            runActivityPillRelease(
                decision = decision,
                offsetX = offsetX,
                offsetY = offsetY,
                snapBackSpec = snapBackSpec,
                dismissSpec = dismissSpec,
                onStartDismiss = { dismissedEntryId = latestEntryId ?: entry.id },
                onCompleteDismiss = { latestOnDismiss() },
            )
        }
    }

    val swipeModifier = Modifier
        .onSizeChanged { pillSize = it }
        .activityPillSwipeGesture(
            densityScale = density.density,
            pillSizeProvider = { pillSize },
            isDismissed = { dismissedEntryId != null },
            offsetX = offsetX,
            offsetY = offsetY,
            scope = scope,
            onCancelAnimation = { activeAnimation?.cancel() },
            onRelease = launchRelease,
        )

    val surfaceModifier = Modifier.graphicsLayer {
        val x = offsetX.value
        val y = offsetY.value
        translationX = x
        translationY = y
        val hRange = maxOf(size.width, 120.dp.toPx())
        val vRange = maxOf(size.height * 1.5f, 72.dp.toPx())
        val progress = maxOf(abs(x) / hRange, abs(y) / vRange).coerceIn(0f, 1f)
        alpha = 1f - progress
    }

    Box(modifier = swipeModifier) {
        if (onOpenExtensions != null) {
            Surface(
                onClick = {
                    if (dismissedEntryId == null) latestOnOpenExtensions?.invoke()
                },
                modifier = surfaceModifier,
                shape = RoundedCornerShape(100),
                color = colorScheme.surfaceContainerHigh,
                contentColor = colorScheme.onSurface,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
            ) {
                ActivityStatusPillRow(message = entry.message)
            }
        } else {
            Surface(
                modifier = surfaceModifier,
                shape = RoundedCornerShape(100),
                color = colorScheme.surfaceContainerHigh,
                contentColor = colorScheme.onSurface,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
            ) {
                ActivityStatusPillRow(message = entry.message)
            }
        }
    }
}

@Composable
private fun ActivityStatusPillRow(message: String) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LoadingIndicator(
            modifier = Modifier.size(18.dp),
            color = colorScheme.primary,
        )
        Text(
            text = message,
            style = typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private suspend fun runActivityPillRelease(
    decision: ActivityPillDismissDecision,
    offsetX: Animatable<Float, *>,
    offsetY: Animatable<Float, *>,
    snapBackSpec: FiniteAnimationSpec<Float>,
    dismissSpec: FiniteAnimationSpec<Float>,
    onStartDismiss: () -> Unit,
    onCompleteDismiss: () -> Unit,
) {
    when (decision) {
        is ActivityPillDismissDecision.Horizontal -> {
            onStartDismiss()
            offsetX.animateTo(decision.targetOffsetX, animationSpec = dismissSpec)
            onCompleteDismiss()
        }
        is ActivityPillDismissDecision.Up -> {
            onStartDismiss()
            offsetY.animateTo(decision.targetOffsetY, animationSpec = dismissSpec)
            onCompleteDismiss()
        }
        ActivityPillDismissDecision.SnapBack -> {
            coroutineScope {
                launch { offsetX.animateTo(0f, animationSpec = snapBackSpec) }
                launch { offsetY.animateTo(0f, animationSpec = snapBackSpec) }
            }
        }
    }
}

private fun Modifier.activityPillSwipeGesture(
    densityScale: Float,
    pillSizeProvider: () -> IntSize,
    isDismissed: () -> Boolean,
    offsetX: Animatable<Float, *>,
    offsetY: Animatable<Float, *>,
    scope: CoroutineScope,
    onCancelAnimation: () -> Unit,
    onRelease: (ActivityPillDismissDecision) -> Unit,
): Modifier = pointerInput(densityScale) {
    val velocityTracker = VelocityTracker()
    var lockedAxis: ActivityPillDragAxis? = null
    var totalDx = 0f
    var totalDy = 0f
    var startX = 0f
    var startY = 0f
    var currentX = 0f
    var currentY = 0f
    detectDragGestures(
        onDragStart = {
            if (isDismissed()) return@detectDragGestures
            onCancelAnimation()
            lockedAxis = null
            totalDx = 0f
            totalDy = 0f
            startX = offsetX.value
            startY = offsetY.value
            currentX = startX
            currentY = startY
            velocityTracker.resetTracking()
        },
        onDrag = { change, dragAmount ->
            if (isDismissed()) return@detectDragGestures
            change.consume()
            velocityTracker.addPosition(change.uptimeMillis, change.position)
            totalDx += dragAmount.x
            totalDy += dragAmount.y
            val wasLocked = lockedAxis != null
            val axis = lockedAxis ?: resolveActivityPillDragAxis(totalDx, totalDy)?.also { lockedAxis = it }
            when (axis) {
                ActivityPillDragAxis.Horizontal -> {
                    currentX = if (wasLocked) currentX + dragAmount.x else startX + totalDx
                    val targetX = currentX
                    scope.launch { offsetX.snapTo(targetX) }
                }
                ActivityPillDragAxis.VerticalUp -> {
                    val rawY = if (wasLocked) currentY + dragAmount.y else startY + totalDy
                    currentY = rawY.coerceAtMost(0f)
                    val targetY = currentY
                    scope.launch { offsetY.snapTo(targetY) }
                }
                null -> Unit
            }
        },
        onDragCancel = {
            if (!isDismissed()) onRelease(ActivityPillDismissDecision.SnapBack)
        },
        onDragEnd = {
            if (isDismissed()) return@detectDragGestures
            val velocity = velocityTracker.calculateVelocity()
            val size = pillSizeProvider()
            onRelease(
                resolveActivityPillDismissDecision(
                    axis = lockedAxis,
                    offsetX = currentX,
                    offsetY = currentY,
                    velocityX = velocity.x,
                    velocityY = velocity.y,
                    pillWidthPx = size.width.toFloat(),
                    pillHeightPx = size.height.toFloat(),
                    densityScale = densityScale,
                ),
            )
        },
    )
}

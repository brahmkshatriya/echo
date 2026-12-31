package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.feed.ItemMoreBottomSheet
import dev.brahmkshatriya.echo.app.ui.feed.MoreSheetTarget
import dev.brahmkshatriya.echo.app.ui.player.components.MoreButton
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Neutral item shell. Song items supply a theme and background color; video items can leave both
 * colors unset.
 */
@Composable
fun PlayerItemHost(
    backgroundColor: Color? = null,
    outlineColor: Color? = null,
    backgroundContent: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Box(Modifier.playerBackground(backgroundColor, outlineColor)) {
        backgroundContent?.invoke()
        content()
    }
}

const val COLLAPSED_HORIZONTAL_PADDING = 8
internal val MiniPlayerHeight = 64.dp
internal val MiniPlayerBottomGap = 8.dp
val playerBottomBarHeight = 64.dp
val playerBottomBarControlSize = 48.dp
const val PLAYER_SCROLLBAR_THUMB_SIZE_PERCENT = 0.16f

/**
 * Page-local buttons stay in place during skips: select the target instantly, then animate the new
 * page's visibility instead of sliding its click targets.
 */
@Stable
class PlayerSkipNavigator(
    private val pagerState: PagerState,
    private val controls: PlayerSession,
    private val scope: CoroutineScope,
) {
    private var pendingEntryId by mutableStateOf<Int?>(null)
    private var navigationJob: Job? = null
    private var requestId = 0
    private val entryAnimation = Animatable(1f)
    var enteringEntryId by mutableStateOf<Int?>(null)
        private set

    val entryProgress: Float
        get() = entryAnimation.value

    val isNavigating: Boolean
        get() = pendingEntryId != null

    private fun originEntryId(): Int = pendingEntryId ?: controls.currentEntryId

    val canGoNext: Boolean
        get() = controls.nextEntryId(originEntryId()) != null

    fun next() = navigate(controls.nextEntryId(originEntryId()))

    fun previous() {
        val target = controls.previousTarget(originEntryId(), allowRestart = !isNavigating)
        if ((target == null || target == controls.currentEntryId) && !isNavigating) controls.previous()
        else navigate(target)
    }

    private fun navigate(entryId: Int?) {
        val destination = entryId?.let(controls::indexOfEntry) ?: return
        if (destination !in 0 until pagerState.pageCount) return
        val id = ++requestId
        val willChangePage = pagerState.currentPage != destination
        pendingEntryId = entryId
        enteringEntryId = if (willChangePage) entryId else null
        navigationJob?.cancel()
        navigationJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (willChangePage) entryAnimation.snapTo(0f)
                controls.selectEntry(entryId)
                if (willChangePage) {
                    finishSkipEntrance(entryId)
                }
            } finally {
                if (requestId == id) {
                    pendingEntryId = null
                    enteringEntryId = null
                    navigationJob = null
                }
            }
        }
    }

    private suspend fun finishSkipEntrance(entryId: Int) {
        var observedTarget = controls.currentEntryId == entryId
        val reachedTarget = withTimeoutOrNull(1_500.milliseconds) {
            snapshotFlow {
                val targetPage = controls.indexOfEntry(entryId)
                if (targetPage < 0) return@snapshotFlow false
                val currentId = controls.currentEntryId
                if (currentId == entryId) {
                    observedTarget = true
                    if (pagerState.settledPage == targetPage) true else null
                } else if (observedTarget) {
                    false
                } else {
                    null
                }
            }.first { it != null }
        } == true
        if (reachedTarget) {
            entryAnimation.animateTo(
                1f,
                animationSpec = tween(220, easing = FastOutSlowInEasing),
            )
        } else {
            entryAnimation.snapTo(1f)
        }
    }

    /** Selecting from the queue takes priority over any skip in progress and starts playback. */
    fun selectEntry(entryId: Int) {
        val page = controls.indexOfEntry(entryId)
        if (page < 0) return
        requestId++
        pendingEntryId = null
        enteringEntryId = null
        navigationJob?.cancel()
        navigationJob = null
        controls.selectEntry(entryId)
        if (!controls.isPlaying) controls.play()
    }
}

/**
 * Only fades pixels on programmatic/button skips, never translates pointer targets or applies
 * blur. Blur is reserved exclusively for manual horizontal swiping/scrolling in the pager.
 */
fun Modifier.animatedSkipEntrance(
    navigator: PlayerSkipNavigator?,
    entryId: Int,
): Modifier = graphicsLayer {
    if (navigator?.enteringEntryId == entryId) {
        val remaining = (1f - navigator.entryProgress).coerceIn(0f, 1f)
        alpha = 1f - remaining * 0.28f
    } else {
        alpha = 1f
    }
    renderEffect = null
}

@Composable
internal fun PlayerTrackMoreButton(
    session: PlayerSession,
    entryId: Int,
    media: PlayableMedia,
    alignToEnd: Boolean = false,
) {
    val sourceTrack = media.sourceTrack
    val trackExtensionId = media.extensionId
    if (trackExtensionId == null || sourceTrack == null) return
    var showMoreSheet by remember(entryId, media.id) { mutableStateOf(false) }
    MoreButton(
        onClick = { showMoreSheet = true },
        alignToEnd = alignToEnd,
    )
    if (showMoreSheet) {
        ItemMoreBottomSheet(
            extensionId = trackExtensionId,
            target = MoreSheetTarget.Media(
                item = sourceTrack,
                fromPlayer = true,
                context = session.sourceFor(entryId)?.mediaContext,
            ),
            onDismiss = { showMoreSheet = false },
        )
    }
}

internal fun PlayableMedia?.displayArtistOrNull(): String? {
    if (this == null) return null
    val trimmed = artist.trim()
    if (trimmed.isNotEmpty()) return trimmed
    return sourceTrack?.artists
        ?.mapNotNull { it.name.trim().takeIf(String::isNotEmpty) }
        ?.takeIf { it.isNotEmpty() }
        ?.joinToString(", ")
}

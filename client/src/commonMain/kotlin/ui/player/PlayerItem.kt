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
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.feed.ItemMoreBottomSheet
import dev.brahmkshatriya.echo.app.ui.feed.MoreSheetTarget
import dev.brahmkshatriya.echo.app.ui.player.components.MoreButton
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
        if (target == controls.currentEntryId && !isNavigating) controls.previous()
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
        val reachedTarget = withTimeoutOrNull(1_500L) {
            snapshotFlow { skipSettlementState(entryId) }.first { it != null }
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

    private fun skipSettlementState(entryId: Int): Boolean? {
        val targetPage = controls.indexOfEntry(entryId)
        return when {
            controls.currentEntryId != entryId || targetPage < 0 -> false
            pagerState.settledPage == targetPage -> true
            else -> null
        }
    }

    /** Selecting from the queue takes priority over any skip in progress. */
    fun selectEntry(entryId: Int) {
        val page = controls.indexOfEntry(entryId)
        if (page < 0) return
        requestId++
        pendingEntryId = null
        enteringEntryId = null
        navigationJob?.cancel()
        navigationJob = null
        controls.selectEntry(entryId)
    }
}

/**
 * Only fades and blurs pixels, never translates the page's pointer targets. Manual horizontal
 * swipes still use the normal pager slide transition.
 */
fun Modifier.animatedSkipEntrance(
    navigator: PlayerSkipNavigator?,
    entryId: Int,
    effectProgress: () -> Float = { 1f },
): Modifier = graphicsLayer {
    if (navigator?.enteringEntryId == entryId) {
        // Fade on every skip, including when collapsed. Only blur is gated
        // by sheet expansion so the mini-player remains sharp.
        val remaining = (1f - navigator.entryProgress).coerceIn(0f, 1f)
        alpha = 1f - remaining * 0.28f
        val blur = 18.dp.toPx() * remaining * effectProgress().coerceIn(0f, 1f)
        renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
    } else {
        alpha = 1f
        renderEffect = null
    }
}

@Composable
internal fun PlayerTrackMoreButton(
    session: PlayerSession,
    entryId: Int,
    media: PlayableMedia,
    alignToEnd: Boolean = false,
) {
    var showMoreSheet by remember(entryId, media.id) { mutableStateOf(false) }
    val sourceTrack = media.sourceTrack
    val trackExtensionId = media.extensionId
    MoreButton(
        onClick = { if (trackExtensionId != null && sourceTrack != null) showMoreSheet = true },
        alignToEnd = alignToEnd,
    )
    if (showMoreSheet && trackExtensionId != null && sourceTrack != null) {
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

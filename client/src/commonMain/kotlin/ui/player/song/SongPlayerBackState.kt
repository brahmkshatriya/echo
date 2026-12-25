package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.*
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private data object SongPlayerListBackInfo : NavigationEventInfo()
private data object SongPlayerCoverBackInfo : NavigationEventInfo()

/** Back previews the same vertical scroll as dragging the list back to the hero. */
@Stable
internal class SongPlayerBackState(
    private val scope: CoroutineScope,
    private val scrollSpec: AnimationSpec<Float>,
) {
    var active by mutableStateOf(false)
        private set
    var committed by mutableStateOf(false)
        private set
    private var startOffset = 0f
    private var animation: Job? = null
    private var settleToken = 0L

    private fun begin(pager: SongPlayerPagerState) {
        if (active && !committed) return
        settleToken++
        animation?.cancel()
        animation = null
        startOffset = pager.visualOffset
        pager.previewBackScroll(startOffset)
        active = true
        committed = false
    }

    suspend fun preview(value: Float, pager: SongPlayerPagerState) {
        animation?.cancelAndJoin()
        begin(pager)
        pager.previewBackScroll(startOffset * (1f - value.coerceIn(0f, 1f)))
    }

    fun complete(pager: SongPlayerPagerState, list: LazyListState) {
        if (committed) return
        begin(pager)
        committed = true
        settle(pager, 0f, list)
    }

    fun cancel(pager: SongPlayerPagerState) {
        if (!active || committed) return
        settleToken++
        animation?.cancel()
        animation = null
        settle(pager, startOffset / pager.heroHeightPx.coerceAtLeast(1f))
    }

    private fun settle(pager: SongPlayerPagerState, target: Float, list: LazyListState? = null) {
        val visibleOffset = pager.visualOffset.coerceIn(0f, pager.heroHeightPx)
        val token = ++settleToken
        animation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                pager.scroll {
                    scrollBy(visibleOffset - pager.offset)
                    pager.clearBackScroll()
                    active = false
                    list?.stopScroll(MutatePriority.PreventUserInput)
                    pager.animateWithinScroll(this, target, scrollSpec)
                    list?.requestScrollToItem(0)
                }
            } finally {
                if (settleToken == token) {
                    pager.clearBackScroll()
                    active = false
                    committed = false
                    animation = null
                }
            }
        }
    }

}

@Composable
internal fun rememberSongPlayerBackState(entryId: Int): SongPlayerBackState {
    val scope = rememberCoroutineScope()
    val spec = motionScheme.defaultSpatialSpec<Float>()
    return remember(entryId, scope, spec) { SongPlayerBackState(scope, spec) }
}

@Composable
internal fun SongPlayerBackHandler(
    back: SongPlayerBackState,
    listState: LazyListState,
    pagerState: SongPlayerPagerState,
    isCurrentItem: Boolean,
    selectorMounted: Boolean,
    isBottomBarSticky: Boolean,
) {
    val enabled = isCurrentItem && !selectorMounted && isBottomBarSticky && !back.committed
    val navigationState = rememberNavigationEventState(
        currentInfo = SongPlayerListBackInfo,
        backInfo = if (enabled) listOf(SongPlayerCoverBackInfo) else emptyList(),
    )
    if (LocalNavigationEventDispatcherOwner.current != null)
        NavigationBackHandler(
            state = navigationState,
            isBackEnabled = enabled,
            onBackCompleted = { back.complete(pagerState, listState) },
            onBackCancelled = { back.cancel(pagerState) },
        )
    LaunchedEffect(navigationState, back, pagerState, enabled) {
        snapshotFlow {
            (navigationState.transitionState as? NavigationEventTransitionState.InProgress)
                ?.latestEvent?.progress
        }.collectLatest { value ->
            if (value != null && enabled) {
                if (!back.active) {
                    pagerState.scroll(MutatePriority.PreventUserInput) {}
                    listState.stopScroll(MutatePriority.PreventUserInput)
                }
                back.preview(value, pagerState)
            }
        }
    }
}

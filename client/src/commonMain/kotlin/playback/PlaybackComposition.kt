package dev.brahmkshatriya.echo.app.playback

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private data class PagerSelectionTarget(
    val selection: PlayerSelection,
    val page: Int,
)

private class PagerReorderTracker {
    var lastRevision: Long? = null
    var lastPage: Int = -1
}

/**
 * Attaches presentation to an existing service session; disposal only stops display interpolation.
 */
@Composable
fun ProvidePlaybackSession(
    session: PlayerSession,
    pagerState: PagerState,
    content: @Composable () -> Unit,
) {
    DisposableEffect(session) {
        session.attachUi()
        onDispose { session.detachUi() }
    }
    SyncPagerOnQueueReorder(session, pagerState)
    LaunchedEffect(session, pagerState) {
        var lastHandledRevision: Long? = null
        snapshotFlow {
            val selection = session.selection
            PagerSelectionTarget(selection, session.indexOfEntry(selection.entryId))
        }.collectLatest { target ->
            val selection = target.selection
            val page = target.page
            if (page < 0) return@collectLatest
            val isNewSelection =
                lastHandledRevision != null && lastHandledRevision != selection.revision
            val animate = isNewSelection && selection.reason == SelectionReason.Automatic
            lastHandledRevision = selection.revision
            if (animate || pagerState.settledPage != page || pagerState.currentPage != page) {
                scrollPagerToSelection(pagerState, page, animate)
            }

            // Touch drags, trackpads and horizontal wheels all settle the pager.
            val entryId = awaitManualPagerSelection(session, pagerState, selection, page)
            if (
                entryId != null &&
                session.selection.revision == selection.revision &&
                session.indexOfEntry(selection.entryId) == page
            ) {
                session.selectEntry(entryId)
            }
        }
    }
    LaunchedEffect(session, session.currentEntryId, session.isPlaying) {
        val timeline = session.activeTimeline?.second ?: return@LaunchedEffect
        if (!session.isPlaying) return@LaunchedEffect
        while (isActive) withFrameNanos { timeline.renderFrame(it) }
    }
    content()
}

@Composable
private fun SyncPagerOnQueueReorder(
    session: PlayerSession,
    pagerState: PagerState,
) {
    val tracker = remember(session, pagerState) { PagerReorderTracker() }
    val selection = session.selection
    val page = session.indexOfEntry(selection.entryId)
    SideEffect {
        val movedWithinSameSelection =
            tracker.lastRevision == selection.revision &&
                tracker.lastPage >= 0 &&
                page >= 0 &&
                page != tracker.lastPage
        tracker.lastRevision = selection.revision
        tracker.lastPage = page
        if (movedWithinSameSelection && pagerState.currentPage != page) {
            // Reordering a large queue (e.g. toggling shuffle) can move the active entry beyond
            // HorizontalPager's nearest-range key window. Reposition before layout so the pager
            // never measures a different track at the old index and mistakes it for a user swipe.
            pagerState.requestScrollToPage(page)
        }
    }
}

private suspend fun awaitManualPagerSelection(
    session: PlayerSession,
    pagerState: PagerState,
    selection: PlayerSelection,
    expectedPage: Int,
): Int? = snapshotFlow {
    if (pagerState.isScrollInProgress) return@snapshotFlow null
    if (session.selection.revision != selection.revision) return@snapshotFlow null
    if (session.indexOfEntry(selection.entryId) != expectedPage) return@snapshotFlow null
    val settledPage = pagerState.settledPage
    if (settledPage == expectedPage) return@snapshotFlow null
    val measuredEntryId = pagerState.layoutInfo.visiblePagesInfo
        .firstOrNull { it.index == settledPage }?.key as? Int
    measuredEntryId?.takeIf {
        it != selection.entryId && it == session.entryIdAt(settledPage)
    }
}.first { it != null }

private suspend fun scrollPagerToSelection(
    pagerState: PagerState,
    page: Int,
    animate: Boolean,
) {
    coroutineScope {
        // A gesture can cancel this motion while the selection observer stays active.
        launch {
            if (animate) {
                pagerState.animateScrollToPage(
                    page,
                    animationSpec = tween(450, easing = FastOutSlowInEasing),
                )
            } else {
                pagerState.scrollToPage(page)
            }
        }.join()
    }
}

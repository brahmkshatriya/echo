package dev.brahmkshatriya.echo.app.playback

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val EXPANDED_TIMELINE_FRAME_SLEEP_MS = 16L
private const val COLLAPSED_TIMELINE_FRAME_SLEEP_MS = 48L
private const val PAGER_OFFSET_SETTLED_EPSILON = 0.001f
private const val PAGER_STUCK_OFFSET_RECOVERY_MS = 150L

private data class PagerSelectionTarget(
    val selection: PlayerSelection,
    val page: Int,
)

private sealed interface PagerSettleOutcome {
    data class ManualSelection(val entryId: Int) : PagerSettleOutcome
    data object StuckOffset : PagerSettleOutcome
}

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
    highPrecisionTimeline: Boolean = true,
    content: @Composable () -> Unit,
) {
    DisposableEffect(session) {
        session.attachUi()
        onDispose { session.detachUi() }
    }
    SyncPagerOnQueueReorder(session, pagerState)
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visualsActive = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(session, pagerState, visualsActive) {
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
            val animate =
                visualsActive && isNewSelection && selection.reason == SelectionReason.Automatic
            lastHandledRevision = selection.revision
            if (!visualsActive) {
                // While stopped/backgrounded, Compose pauses its frame clock, so animating the pager
                // would suspend mid-transition. Queue a snap for the next active layout pass instead.
                if (page < pagerState.pageCount && pagerNeedsSync(pagerState, page)) {
                    pagerState.requestScrollToPage(page)
                }
                return@collectLatest
            }
            if (animate || pagerNeedsSync(pagerState, page)) {
                val completed = scrollPagerToSelection(pagerState, page, animate)
                if (
                    !completed &&
                    !pagerState.isScrollInProgress &&
                    page < pagerState.pageCount &&
                    pagerNeedsSync(pagerState, page)
                ) {
                    // A non-interactive cancellation (e.g. stopScroll) must snap cleanly to the
                    // active page instead of leaving a fractional offset or reverting selection.
                    scrollPagerToSelection(pagerState, page, animate = false)
                }
            }

            // Touch drags, trackpads and horizontal wheels all settle the pager.
            observeManualPagerSelection(session, pagerState, selection, page)
        }
    }
    LaunchedEffect(
        session,
        session.currentEntryId,
        session.isPlaying,
        visualsActive,
        highPrecisionTimeline,
    ) {
        if (!visualsActive) return@LaunchedEffect
        val timeline = session.activeTimeline?.second ?: return@LaunchedEffect
        if (!session.isPlaying) return@LaunchedEffect
        val sleepMs = if (highPrecisionTimeline) {
            EXPANDED_TIMELINE_FRAME_SLEEP_MS
        } else {
            COLLAPSED_TIMELINE_FRAME_SLEEP_MS
        }
        timeline.resetDisplayClock()
        while (isActive) {
            withFrameNanos { timeline.renderFrame(it) }
            delay(sleepMs.milliseconds)
        }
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

private fun pagerNeedsSync(pagerState: PagerState, page: Int): Boolean =
    pagerState.settledPage != page ||
        pagerState.currentPage != page ||
        abs(pagerState.currentPageOffsetFraction) > PAGER_OFFSET_SETTLED_EPSILON

private suspend fun observeManualPagerSelection(
    session: PlayerSession,
    pagerState: PagerState,
    selection: PlayerSelection,
    page: Int,
) {
    while (true) {
        when (
            val outcome = awaitManualPagerSelectionOrStuckOffset(
                session = session,
                pagerState = pagerState,
                selection = selection,
                expectedPage = page,
            )
        ) {
            is PagerSettleOutcome.ManualSelection -> {
                if (
                    session.selection.revision == selection.revision &&
                    session.indexOfEntry(selection.entryId) == page
                ) {
                    session.selectEntry(outcome.entryId)
                }
                return
            }
            PagerSettleOutcome.StuckOffset -> {
                // A normal drag-to-fling handoff can briefly report isScrollInProgress = false
                // for one frame before the fling begins. Wait briefly before recovering.
                withTimeoutOrNull(PAGER_STUCK_OFFSET_RECOVERY_MS.milliseconds) {
                    snapshotFlow {
                        pagerState.isScrollInProgress ||
                            abs(pagerState.currentPageOffsetFraction) <= PAGER_OFFSET_SETTLED_EPSILON
                    }.first { it }
                }
                if (
                    !pagerState.isScrollInProgress &&
                    session.selection.revision == selection.revision &&
                    session.indexOfEntry(selection.entryId) == page &&
                    page < pagerState.pageCount &&
                    abs(pagerState.currentPageOffsetFraction) > PAGER_OFFSET_SETTLED_EPSILON
                ) {
                    scrollPagerToSelection(pagerState, page, animate = false)
                }
            }
        }
    }
}

private suspend fun awaitManualPagerSelectionOrStuckOffset(
    session: PlayerSession,
    pagerState: PagerState,
    selection: PlayerSelection,
    expectedPage: Int,
): PagerSettleOutcome = snapshotFlow {
    if (pagerState.isScrollInProgress) return@snapshotFlow null
    if (session.selection.revision != selection.revision) return@snapshotFlow null
    if (session.indexOfEntry(selection.entryId) != expectedPage) return@snapshotFlow null
    if (abs(pagerState.currentPageOffsetFraction) > PAGER_OFFSET_SETTLED_EPSILON) {
        return@snapshotFlow PagerSettleOutcome.StuckOffset
    }
    val settledPage = pagerState.settledPage
    if (settledPage == expectedPage) return@snapshotFlow null
    val measuredEntryId = pagerState.layoutInfo.visiblePagesInfo
        .firstOrNull { it.index == settledPage }?.key as? Int
    measuredEntryId?.takeIf {
        it != selection.entryId && it == session.entryIdAt(settledPage)
    }?.let(PagerSettleOutcome::ManualSelection)
}.filterNotNull().first()

private suspend fun scrollPagerToSelection(
    pagerState: PagerState,
    page: Int,
    animate: Boolean,
): Boolean {
    var completed = false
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
            completed = true
        }.join()
    }
    return completed
}

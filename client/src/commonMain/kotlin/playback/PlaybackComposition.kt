package dev.brahmkshatriya.echo.app.playback

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
    LaunchedEffect(session, pagerState) {
        var initial = true
        snapshotFlow { session.selection }
            .collectLatest { selection ->
                val page = session.indexOfEntry(selection.entryId)
                if (page < 0) return@collectLatest
                val animate = !initial && selection.reason == SelectionReason.Automatic
                initial = false
                if (animate || pagerState.settledPage != page) {
                    coroutineScope {
                        // A gesture can cancel this motion while the selection observer stays active.
                        launch {
                            if (animate) pagerState.animateScrollToPage(
                                page,
                                animationSpec = tween(450, easing = FastOutSlowInEasing),
                            ) else pagerState.scrollToPage(page)
                        }.join()
                    }
                }

                // Touch drags, trackpads and horizontal wheels all settle the pager.
                val entryId = snapshotFlow {
                    if (pagerState.isScrollInProgress) return@snapshotFlow null
                    val settledPage = pagerState.settledPage
                    val measuredEntryId = pagerState.layoutInfo.visiblePagesInfo
                        .firstOrNull { it.index == settledPage }?.key as? Int
                    measuredEntryId?.takeIf {
                        it != selection.entryId && it == session.entryIdAt(settledPage)
                    }
                }.first { it != null }
                if (entryId != null && session.selection.revision == selection.revision) {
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

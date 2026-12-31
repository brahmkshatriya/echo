package dev.brahmkshatriya.echo.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EchoPullToRefreshTest {
    @Test
    fun idlePullReachesThresholdAtShortSwipeAndMatchesInlineHeight() {
        val state = EchoPullToRefreshState()
        val thresholdPx = EchoPullToRefreshDefaults.Threshold.value
        val inlineHeightPx = EchoPullToRefreshDefaults.InlineHeight.value
        val maxPullPx = EchoPullToRefreshDefaults.MaxPullDistance.value

        assertEquals(thresholdPx, inlineHeightPx)

        // 96dp raw drag reaches threshold (72dp / 0.75).
        state.rawDragPx = 96f
        updateDragMeasurements(state, thresholdPx, inlineHeightPx, maxPullPx)
        assertEquals(1f, state.pullFraction, absoluteTolerance = 0.001f)
        assertEquals(inlineHeightPx, state.activeDragHeightPx, absoluteTolerance = 0.001f)

        // Overshoot applies damping and stays bounded by maxPullPx.
        state.rawDragPx = 400f
        updateDragMeasurements(state, thresholdPx, inlineHeightPx, maxPullPx)
        assertTrue(state.pullFraction > 1f)
        assertTrue(state.activeDragHeightPx <= maxPullPx)
    }

    @Test
    fun inlineRetriggerPullReachesThresholdCleanly() {
        val state = EchoPullToRefreshState().apply {
            phase = EchoPullToRefreshPhase.Inline
            dragStartedPhase = EchoPullToRefreshPhase.Inline
            dragBaseHeightPx = EchoPullToRefreshDefaults.InlineHeight.value
            rawDragPx = 72f
        }
        val thresholdPx = EchoPullToRefreshDefaults.Threshold.value
        val inlineHeightPx = EchoPullToRefreshDefaults.InlineHeight.value
        val maxPullPx = EchoPullToRefreshDefaults.MaxPullDistance.value

        updateDragMeasurements(state, thresholdPx, inlineHeightPx, maxPullPx)

        assertEquals(1f, state.pullFraction, absoluteTolerance = 0.001f)
        assertTrue(state.activeDragHeightPx > inlineHeightPx)
    }
}

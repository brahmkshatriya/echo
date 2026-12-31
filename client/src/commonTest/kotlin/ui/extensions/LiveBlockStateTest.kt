package dev.brahmkshatriya.echo.app.ui.extensions

import dev.brahmkshatriya.echo.models.EchoUiNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveBlockStateTest {

    @Test
    fun resolveEffectiveFeedBlockRootTracksFeedRootAndLiveOverrides() {
        val onboardingRoot = EchoUiNode.Text("Add your music folders")
        val discoveringRoot = EchoUiNode.Text("Discovering files in Music…")
        val scanningRoot = EchoUiNode.Text("Scanning Music • 64 / 297 files")
        val nextScanRoot = EchoUiNode.Text("Discovering files in Downloads…")

        // Initial render uses feed root directly.
        val initial = LiveBlockState(baseFeedRoot = onboardingRoot)
        assertEquals(onboardingRoot, resolveEffectiveFeedBlockRoot(initial, onboardingRoot))

        // When feed reloads with a new root (e.g. pick_folder refreshFeed), stale overrides
        // anchored to the old root must yield to the newer feed root.
        val staleLoaded = LiveBlockState(
            baseFeedRoot = onboardingRoot,
            override = LiveBlockOverride.Loaded(EchoUiNode.Text("Stale")),
        )
        assertEquals(discoveringRoot, resolveEffectiveFeedBlockRoot(staleLoaded, discoveringRoot))

        // Live surface updates anchored to the current feed root take precedence.
        val liveScanning = LiveBlockState(
            baseFeedRoot = discoveringRoot,
            override = LiveBlockOverride.Loaded(scanningRoot),
        )
        assertEquals(scanningRoot, resolveEffectiveFeedBlockRoot(liveScanning, discoveringRoot))

        // Returning null from loadUiSurface hides the block cleanly while baseFeedRoot matches.
        val hiddenAfterScan = LiveBlockState(
            baseFeedRoot = discoveringRoot,
            override = LiveBlockOverride.Empty,
        )
        assertNull(resolveEffectiveFeedBlockRoot(hiddenAfterScan, discoveringRoot))

        // A later feed reload with a fresh root shows the new block again.
        assertEquals(nextScanRoot, resolveEffectiveFeedBlockRoot(hiddenAfterScan, nextScanRoot))
    }
}

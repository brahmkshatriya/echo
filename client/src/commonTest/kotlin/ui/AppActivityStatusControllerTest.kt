package dev.brahmkshatriya.echo.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppActivityStatusControllerTest {
    @Test
    fun beginUpdateFinishTracksMessageAndUnmountGuard() {
        val guard = DesktopUnmountGuard()
        val controller = AppActivityStatusController(unmountGuard = guard)

        val token = controller.begin("Installing foo…")
        assertEquals("Installing foo…", controller.currentMessage.value)
        assertTrue(controller.hasActiveWork.value)
        assertTrue(guard.isUnsafeToUnmount)

        token.update("Installing bar…")
        assertEquals("Installing bar…", controller.currentMessage.value)

        token.finish()
        assertNull(controller.currentMessage.value)
        assertNull(controller.currentEntry.value)
        assertFalse(controller.hasActiveWork.value)
        assertFalse(guard.isUnsafeToUnmount)
    }

    @Test
    fun dismissAllActiveHidesCurrentEntriesWhileKeepingUnmountPinned() {
        val guard = DesktopUnmountGuard()
        val controller = AppActivityStatusController(unmountGuard = guard)

        val installToken = controller.begin("Installing foo…")
        val compileToken = controller.begin("Cold-compiling foo (Wasm)…")
        assertEquals("Cold-compiling foo (Wasm)…", controller.currentMessage.value)

        controller.dismissAllActive()
        assertNull(controller.currentMessage.value)
        assertNull(controller.currentEntry.value)
        assertTrue(controller.hasActiveWork.value)
        assertTrue(guard.isUnsafeToUnmount)

        // Updating a dismissed token keeps it hidden instead of reappearing.
        compileToken.update("Still compiling…")
        assertNull(controller.currentMessage.value)

        // Finishing one dismissed token does not resurrect the other dismissed token.
        compileToken.finish()
        assertNull(controller.currentMessage.value)
        assertTrue(guard.isUnsafeToUnmount)

        // A brand-new activity still shows normally.
        val linkToken = controller.begin("Opening link…")
        assertEquals("Opening link…", controller.currentMessage.value)

        linkToken.finish()
        assertNull(controller.currentMessage.value)

        installToken.finish()
        assertFalse(controller.hasActiveWork.value)
        assertFalse(guard.isUnsafeToUnmount)
    }

    @Test
    fun suppressionHidesPillRefCountedWithoutReleasingUnmountGuard() {
        val guard = DesktopUnmountGuard()
        val controller = AppActivityStatusController(unmountGuard = guard)

        val token = controller.begin("Downloading Wasm runtime…")
        assertEquals("Downloading Wasm runtime…", controller.currentMessage.value)

        val pinA = controller.pinSuppressed()
        val pinB = controller.pinSuppressed()
        assertNull(controller.currentMessage.value)
        assertTrue(controller.hasActiveWork.value)
        assertTrue(guard.isUnsafeToUnmount)

        // Releasing one pin leaves the pill suppressed until all pins are released.
        pinA.release()
        pinA.release()
        assertNull(controller.currentMessage.value)

        // Releasing the final pin restores still-running work if not dismissed.
        pinB.release()
        assertEquals("Downloading Wasm runtime…", controller.currentMessage.value)

        // If work finishes while suppressed, releasing suppression keeps it hidden.
        val pinC = controller.pinSuppressed()
        assertNull(controller.currentMessage.value)
        token.finish()
        pinC.release()
        assertNull(controller.currentMessage.value)
        assertFalse(controller.hasActiveWork.value)
        assertFalse(guard.isUnsafeToUnmount)
    }

    @Test
    fun multipleExtensionInstallsAggregateAndUpdateDynamically() {
        val guard = DesktopUnmountGuard()
        val controller = AppActivityStatusController(unmountGuard = guard)

        val first = controller.beginExtensionInstall("discordrpc-1.0.1.ewasm", stage = "Installing…", isActive = true)
        assertEquals("Installing discordrpc-1.0.1.ewasm…", controller.currentMessage.value)
        assertEquals(true, controller.currentEntry.value?.opensExtensions)
        assertEquals(1, controller.activeExtensionInstalls.value.size)

        // Adding another install while one is already active upgrades to "Installing 2 extensions…".
        val second = controller.beginExtensionInstall("lrclib-1.0.0.ewasm", stage = "Queued", isActive = false)
        assertEquals("Installing 2 extensions…", controller.currentMessage.value)
        assertEquals(true, controller.currentEntry.value?.opensExtensions)
        assertEquals(listOf("Installing…", "Queued"), controller.activeExtensionInstalls.value.map { it.stage })

        // Wasm compilation during a multi-install keeps the aggregated pill steady instead of flickering.
        val wasm = controller.begin("Cold-compiling Discord RPC (Wasm)…", kind = AppActivityKind.WasmCompile)
        assertEquals("Installing 2 extensions…", controller.currentMessage.value)

        // Adding a 3rd updates the count immediately.
        val third = controller.beginExtensionInstall("soundcloud-1.0.1.ewasm", stage = "Queued", isActive = false)
        assertEquals("Installing 3 extensions…", controller.currentMessage.value)

        // Swiping away dismisses all currently active installs.
        controller.dismissAllActive()
        assertNull(controller.currentMessage.value)
        assertEquals(3, controller.activeExtensionInstalls.value.size)
        assertTrue(guard.isUnsafeToUnmount)

        // Finishing one dismissed install keeps pill hidden; adding a brand-new 4th brings it back with count 3.
        first.finish()
        assertNull(controller.currentMessage.value)
        val fourth = controller.beginExtensionInstall("opensubsonic-1.0.0.ewasm", stage = "Queued", isActive = false)
        assertEquals("Installing 3 extensions…", controller.currentMessage.value)

        wasm.finish()
        second.finish()
        assertEquals("Installing 2 extensions…", controller.currentMessage.value)

        third.finish()
        assertEquals("Installing opensubsonic-1.0.0.ewasm…", controller.currentMessage.value)

        fourth.finish()
        assertNull(controller.currentMessage.value)
        assertTrue(controller.activeExtensionInstalls.value.isEmpty())
        assertFalse(guard.isUnsafeToUnmount)
    }

    @Test
    fun extensionsFocusRequestConsumesEachNonceOnce() {
        val controller = AppActivityStatusController()
        assertFalse(controller.consumeExtensionsFocusRequest(0L))

        controller.requestFocusExtensions()
        val firstNonce = controller.extensionsFocusNonce.value
        assertTrue(controller.consumeExtensionsFocusRequest(firstNonce))
        assertFalse(controller.consumeExtensionsFocusRequest(firstNonce))

        controller.requestFocusExtensions()
        val secondNonce = controller.extensionsFocusNonce.value
        assertTrue(secondNonce > firstNonce)
        assertTrue(controller.consumeExtensionsFocusRequest(secondNonce))
    }

    @Test
    fun resolveActivityPillDragAxisSupportsLeftRightUpAndIgnoresDown() {
        assertEquals(ActivityPillDragAxis.Horizontal, resolveActivityPillDragAxis(totalDx = -12f, totalDy = 3f))
        assertEquals(ActivityPillDragAxis.Horizontal, resolveActivityPillDragAxis(totalDx = 12f, totalDy = -3f))
        assertEquals(ActivityPillDragAxis.VerticalUp, resolveActivityPillDragAxis(totalDx = 2f, totalDy = -12f))
        assertNull(resolveActivityPillDragAxis(totalDx = 2f, totalDy = 12f))
        assertNull(resolveActivityPillDragAxis(totalDx = 0.2f, totalDy = -0.2f))
    }

    @Test
    fun resolveActivityPillDismissDecisionHandlesLeftRightUpAndSnapBack() {
        val left = resolveActivityPillDismissDecision(
            axis = ActivityPillDragAxis.Horizontal,
            offsetX = -90f,
            offsetY = 0f,
            velocityX = -50f,
            velocityY = 0f,
            pillWidthPx = 200f,
            pillHeightPx = 44f,
            densityScale = 1f,
        )
        assertIs<ActivityPillDismissDecision.Horizontal>(left)
        assertTrue(left.targetOffsetX < -200f)

        val rightFling = resolveActivityPillDismissDecision(
            axis = ActivityPillDragAxis.Horizontal,
            offsetX = 16f,
            offsetY = 0f,
            velocityX = 500f,
            velocityY = 0f,
            pillWidthPx = 200f,
            pillHeightPx = 44f,
            densityScale = 1f,
        )
        assertIs<ActivityPillDismissDecision.Horizontal>(rightFling)
        assertTrue(rightFling.targetOffsetX > 200f)

        val opposingFlick = resolveActivityPillDismissDecision(
            axis = ActivityPillDragAxis.Horizontal,
            offsetX = 95f,
            offsetY = 0f,
            velocityX = -500f,
            velocityY = 0f,
            pillWidthPx = 200f,
            pillHeightPx = 44f,
            densityScale = 1f,
        )
        assertEquals(ActivityPillDismissDecision.SnapBack, opposingFlick)

        val upDistance = resolveActivityPillDismissDecision(
            axis = ActivityPillDragAxis.VerticalUp,
            offsetX = 0f,
            offsetY = -36f,
            velocityX = 0f,
            velocityY = -20f,
            pillWidthPx = 200f,
            pillHeightPx = 44f,
            densityScale = 1f,
        )
        assertIs<ActivityPillDismissDecision.Up>(upDistance)
        assertTrue(upDistance.targetOffsetY <= -84f)

        val upFling = resolveActivityPillDismissDecision(
            axis = ActivityPillDragAxis.VerticalUp,
            offsetX = 0f,
            offsetY = -8f,
            velocityX = 0f,
            velocityY = -350f,
            pillWidthPx = 200f,
            pillHeightPx = 44f,
            densityScale = 1f,
        )
        assertIs<ActivityPillDismissDecision.Up>(upFling)
        assertTrue(upFling.targetOffsetY <= -84f)

        val shortUp = resolveActivityPillDismissDecision(
            axis = ActivityPillDragAxis.VerticalUp,
            offsetX = 0f,
            offsetY = -10f,
            velocityX = 0f,
            velocityY = -40f,
            pillWidthPx = 200f,
            pillHeightPx = 44f,
            densityScale = 1f,
        )
        assertEquals(ActivityPillDismissDecision.SnapBack, shortUp)
    }
}

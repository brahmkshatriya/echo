package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MaterialGroupClipPointerTest {
    @Test
    fun consumesPressOutsideClipBoundsOnly() {
        val clippedTop = pressChange(id = 1L, y = -10f)
        val visible = pressChange(id = 2L, y = 40f)
        val clippedBottom = pressChange(id = 3L, y = 120f)
        val event = PointerEvent(listOf(clippedTop, visible, clippedBottom))

        consumeClippedMaterialGroupPresses(event, top = 0f, bottom = 100f)

        assertTrue(clippedTop.isConsumed)
        assertFalse(visible.isConsumed)
        assertTrue(clippedBottom.isConsumed)
    }

    @Test
    fun doesNotConsumeActiveMovePointerOutsideClipBounds() {
        val activeDragOutsideBottom = PointerInputChange(
            id = PointerId(1L),
            uptimeMillis = 16L,
            position = Offset(20f, 180f),
            pressed = true,
            previousUptimeMillis = 0L,
            previousPosition = Offset(20f, 95f),
            previousPressed = true,
            isInitiallyConsumed = false,
        )
        val secondaryClippedPress = pressChange(id = 2L, y = 160f)
        val event = PointerEvent(listOf(activeDragOutsideBottom, secondaryClippedPress))

        consumeClippedMaterialGroupPresses(event, top = 0f, bottom = 100f)

        assertFalse(activeDragOutsideBottom.isConsumed)
        assertTrue(secondaryClippedPress.isConsumed)
    }

    private fun pressChange(id: Long, y: Float): PointerInputChange = PointerInputChange(
        id = PointerId(id),
        uptimeMillis = 0L,
        position = Offset(10f, y),
        pressed = true,
        previousUptimeMillis = 0L,
        previousPosition = Offset(10f, y),
        previousPressed = false,
        isInitiallyConsumed = false,
    )
}

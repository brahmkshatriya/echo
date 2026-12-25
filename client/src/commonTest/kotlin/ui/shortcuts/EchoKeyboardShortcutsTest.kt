package dev.brahmkshatriya.echo.app.ui.shortcuts

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import dev.brahmkshatriya.echo.app.ui.main.MainRoute
import dev.brahmkshatriya.echo.app.ui.player.components.stepPlaybackVolume
import dev.brahmkshatriya.echo.app.ui.player.components.toggledMuteVolume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EchoKeyboardShortcutsTest {

    @Test
    fun platformModifierUsesMetaOnApplePlatforms() {
        assertTrue(usesMetaShortcutModifier("Kotlin/Native MACOSX"))
        assertTrue(usesMetaShortcutModifier("macOS 15.0"))
        assertTrue(usesMetaShortcutModifier("iOS 18.2"))
        assertTrue(usesMetaShortcutModifier("iPadOS 18.2"))
        assertFalse(usesMetaShortcutModifier("Kotlin/Native LINUX"))
        assertFalse(usesMetaShortcutModifier("Kotlin/Native WINDOWS"))
        assertFalse(usesMetaShortcutModifier("Android 15"))
        assertFalse(usesMetaShortcutModifier("Web with Kotlin/Wasm"))
    }

    @Test
    fun playbackAndSeekingFallbackShortcutsResolveCleanly() {
        assertEquals(
            EchoShortcutAction.TogglePlayPause,
            resolveFallbackShortcut(keyDown(Key.Spacebar), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.TogglePlayPause,
            resolveFallbackShortcut(keyDown(Key.K), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.NextTrack,
            resolveFallbackShortcut(keyDown(Key.N, shift = true), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.PreviousTrack,
            resolveFallbackShortcut(keyDown(Key.P, shift = true), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.SeekRelative(-SHORTCUT_SEEK_SHORT_MS),
            resolveFallbackShortcut(keyDown(Key.DirectionLeft), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.SeekRelative(SHORTCUT_SEEK_SHORT_MS),
            resolveFallbackShortcut(keyDown(Key.DirectionRight), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.SeekRelative(-SHORTCUT_SEEK_LONG_MS),
            resolveFallbackShortcut(keyDown(Key.J), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.SeekRelative(SHORTCUT_SEEK_LONG_MS),
            resolveFallbackShortcut(keyDown(Key.L), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.SeekToPercent(0),
            resolveFallbackShortcut(keyDown(Key.MoveHome), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.SeekToPercent(0),
            resolveFallbackShortcut(keyDown(Key.Zero), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.SeekToPercent(50),
            resolveFallbackShortcut(keyDown(Key.Five), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.SeekToPercent(90),
            resolveFallbackShortcut(keyDown(Key.NumPad9), isTextInputActive = false),
        )
    }

    @Test
    fun modesPanelsAndSearchFallbackShortcutsResolveCleanly() {
        assertEquals(
            EchoShortcutAction.ToggleMute,
            resolveFallbackShortcut(keyDown(Key.M), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.ToggleShuffle,
            resolveFallbackShortcut(keyDown(Key.S), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.CycleRepeat,
            resolveFallbackShortcut(keyDown(Key.R), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.ToggleQueuePanel,
            resolveFallbackShortcut(keyDown(Key.Q), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.ToggleLyricsPanel,
            resolveFallbackShortcut(keyDown(Key.Y), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.ToggleLyricsPanel,
            resolveFallbackShortcut(keyDown(Key.L, shift = true), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.ToggleInfoPanel,
            resolveFallbackShortcut(keyDown(Key.I), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.TogglePlayerExpanded,
            resolveFallbackShortcut(keyDown(Key.F), isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.OpenLocalOrGlobalSearch,
            resolveFallbackShortcut(keyDown(Key.Slash), isTextInputActive = false),
        )
    }

    @Test
    fun modifiedPlaybackAndNavigationPreviewShortcutsRespectPlatformModifier() {
        assertEquals(
            EchoShortcutAction.OpenGlobalSearch,
            resolvePreviewShortcut(keyDown(Key.K, ctrl = true), usesMeta = false, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.OpenGlobalSearch,
            resolvePreviewShortcut(keyDown(Key.K, meta = true), usesMeta = true, isTextInputActive = true),
        )
        assertNull(
            resolvePreviewShortcut(keyDown(Key.K, ctrl = true), usesMeta = true, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.OpenLocalOrGlobalSearch,
            resolvePreviewShortcut(keyDown(Key.F, ctrl = true), usesMeta = false, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.OpenSettings,
            resolvePreviewShortcut(keyDown(Key.Comma, ctrl = true), usesMeta = false, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.NavigateBack,
            resolvePreviewShortcut(keyDown(Key.DirectionLeft, alt = true), usesMeta = false, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.OpenMainTab(MainRoute.Home),
            resolvePreviewShortcut(keyDown(Key.One, alt = true), usesMeta = false, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.OpenMainTab(MainRoute.Search),
            resolvePreviewShortcut(keyDown(Key.Two, alt = true), usesMeta = false, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.OpenMainTab(MainRoute.Library),
            resolvePreviewShortcut(keyDown(Key.Three, alt = true), usesMeta = false, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.RefreshActivePage,
            resolvePreviewShortcut(keyDown(Key.F5), usesMeta = false, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.ToggleFullscreen,
            resolvePreviewShortcut(
                EchoKeyStroke(Key.F11, KeyEventType.KeyUp),
                usesMeta = false,
                isTextInputActive = false,
                allowFullscreenShortcut = true,
            ),
        )

        assertEquals(
            EchoShortcutAction.NextTrack,
            resolvePreviewShortcut(keyDown(Key.DirectionRight, ctrl = true), usesMeta = false, isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.PreviousTrack,
            resolvePreviewShortcut(keyDown(Key.DirectionLeft, meta = true), usesMeta = true, isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.VolumeStep(1),
            resolvePreviewShortcut(keyDown(Key.DirectionUp, ctrl = true), usesMeta = false, isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.VolumeStep(-1),
            resolvePreviewShortcut(keyDown(Key.DirectionDown, ctrl = true), usesMeta = false, isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.ToggleMute,
            resolvePreviewShortcut(
                keyDown(Key.DirectionDown, ctrl = true, shift = true),
                usesMeta = false,
                isTextInputActive = false,
            ),
        )
        assertEquals(
            EchoShortcutAction.ToggleShuffle,
            resolvePreviewShortcut(keyDown(Key.S, ctrl = true), usesMeta = false, isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.CycleRepeat,
            resolvePreviewShortcut(keyDown(Key.R, ctrl = true), usesMeta = false, isTextInputActive = false),
        )
        assertEquals(
            EchoShortcutAction.ToggleLike,
            resolvePreviewShortcut(keyDown(Key.L, ctrl = true), usesMeta = false, isTextInputActive = false),
        )
    }

    @Test
    fun textInputBlocksTypingAndCursorShortcutsWhileKeepingMediaAndGlobalNav() {
        assertNull(resolveFallbackShortcut(keyDown(Key.Spacebar), isTextInputActive = true))
        assertNull(resolveFallbackShortcut(keyDown(Key.J), isTextInputActive = true))
        assertNull(resolveFallbackShortcut(keyDown(Key.N, shift = true), isTextInputActive = true))
        assertNull(resolveFallbackShortcut(keyDown(Key.Slash), isTextInputActive = true))
        assertNull(
            resolvePreviewShortcut(keyDown(Key.DirectionRight, ctrl = true), usesMeta = false, isTextInputActive = true),
        )
        assertNull(
            resolvePreviewShortcut(keyDown(Key.DirectionLeft, ctrl = true), usesMeta = false, isTextInputActive = true),
        )
        assertNull(
            resolvePreviewShortcut(keyDown(Key.DirectionUp, meta = true), usesMeta = true, isTextInputActive = true),
        )
        assertNull(
            resolvePreviewShortcut(keyDown(Key.S, ctrl = true), usesMeta = false, isTextInputActive = true),
        )
        assertEquals(
            EchoShortcutAction.TogglePlayPause,
            resolvePreviewShortcut(
                keyDown(Key.MediaPlayPause),
                usesMeta = false,
                isTextInputActive = true,
                allowAppShortcuts = false,
            ),
        )
        assertEquals(
            EchoShortcutAction.NextTrack,
            resolvePreviewShortcut(
                keyDown(Key.MediaNext),
                usesMeta = false,
                isTextInputActive = true,
                allowAppShortcuts = false,
            ),
        )
    }

    @Test
    fun desktopWindowShortcutsResolveCleanly() {
        assertEquals(
            DesktopWindowShortcutAction.QuitApplication,
            resolveDesktopWindowPreviewShortcut(keyDown(Key.Q, ctrl = true), usesMeta = false),
        )
        assertEquals(
            DesktopWindowShortcutAction.CloseOrHideWindow,
            resolveDesktopWindowPreviewShortcut(keyDown(Key.W, meta = true), usesMeta = true),
        )
        assertEquals(
            DesktopWindowShortcutAction.ZoomIn,
            resolveDesktopWindowPreviewShortcut(keyDown(Key.Equals, ctrl = true, shift = true), usesMeta = false),
        )
        assertEquals(
            DesktopWindowShortcutAction.ZoomOut,
            resolveDesktopWindowPreviewShortcut(keyDown(Key.Minus, ctrl = true), usesMeta = false),
        )
        assertEquals(
            DesktopWindowShortcutAction.ResetZoom,
            resolveDesktopWindowPreviewShortcut(keyDown(Key.Zero, ctrl = true), usesMeta = false),
        )
        assertEquals(
            DesktopWindowShortcutAction.NavigateBack,
            resolveDesktopWindowFallbackShortcut(keyDown(Key.Escape)),
        )
        assertEquals(
            DesktopWindowShortcutAction.ToggleFullscreen,
            resolveDesktopWindowFallbackShortcut(EchoKeyStroke(Key.F11, KeyEventType.KeyUp)),
        )
    }

    @Test
    fun volumeSteppingAndMuteHelpersMatchExpectedBounds() {
        val steppedUp = stepPlaybackVolume(0f, 1)
        assertTrue(steppedUp > 0f && steppedUp < 1f)
        assertEquals(1f, stepPlaybackVolume(1f, 1))
        assertEquals(0f, stepPlaybackVolume(0f, -1))
        assertEquals(0f, toggledMuteVolume(currentVolume = 0.6f, lastAudibleVolume = 0.6f))
        assertEquals(0.6f, toggledMuteVolume(currentVolume = 0f, lastAudibleVolume = 0.6f))
    }

    @Test
    fun searchExpandSignalAndComposeConsumptionDeduplicationWork() {
        val signal = MainSearchExpandSignal()
        assertFalse(signal.consume())
        signal.request()
        assertTrue(signal.consume())
        assertFalse(signal.consume())

        val controller = EchoShortcutController(usesMeta = false, observeComposeConsumption = true)
        val stroke = keyDown(Key.Spacebar)
        controller.markComposeSaw(stroke)
        assertTrue(controller.consumeWasHandledByFocusedChild(stroke))
        assertFalse(controller.consumeWasHandledByFocusedChild(stroke))

        controller.markComposeSaw(stroke)
        controller.markComposeUnconsumed(stroke)
        assertFalse(controller.consumeWasHandledByFocusedChild(stroke))
    }

    private fun keyDown(
        key: Key,
        ctrl: Boolean = false,
        meta: Boolean = false,
        alt: Boolean = false,
        shift: Boolean = false,
    ): EchoKeyStroke = EchoKeyStroke(
        key = key,
        type = KeyEventType.KeyDown,
        isCtrlPressed = ctrl,
        isMetaPressed = meta,
        isAltPressed = alt,
        isShiftPressed = shift,
    )
}

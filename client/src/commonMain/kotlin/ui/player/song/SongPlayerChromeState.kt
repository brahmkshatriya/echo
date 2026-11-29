package dev.brahmkshatriya.echo.app.ui.player.song


import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationMode
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationState
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** Only the current page may update the shared chrome; outgoing pages retain their UI. */
class SongPlayerChromeState(
    private val presentation: PlayerPresentationState,
    private val isCurrentItem: () -> Boolean,
    private val isCollapseBlocked: () -> Boolean,
) {
    var interactionNonce by mutableIntStateOf(0)
        private set

    fun setCollapsed(collapsed: Boolean) {
        if (isCurrentItem() && (!collapsed || !isCollapseBlocked()))
            presentation.updateChromeCollapsed(collapsed)
    }

    fun toggleKineticChrome() {
        if (isCurrentItem() && presentation.mode == PlayerPresentationMode.Kinetic &&
            !presentation.pageBackGestureActive
        ) {
            presentation.updateChromeCollapsed(!presentation.chromeCollapsed)
        }
    }

    fun interact() {
        if (!isCurrentItem() ||
            (presentation.mode != PlayerPresentationMode.Lyrics &&
                    presentation.mode != PlayerPresentationMode.Kinetic)
        ) return
        setCollapsed(false)
        restartTimeout()
    }

    fun restartTimeout() {
        interactionNonce++
    }

    fun reset() {
        interactionNonce = 0
        setCollapsed(false)
    }
}

@Composable
fun rememberSongPlayerChromeState(
    entryId: Int,
    presentation: PlayerPresentationState,
    isCurrentItem: Boolean,
    isSeeking: Boolean,
    isBottomBarSticky: Boolean,
    isCollapseBlocked: () -> Boolean,
    isAutoCollapseBlocked: () -> Boolean = { false },
    enabled: Boolean = true,
): SongPlayerChromeState {
    val currentItem = rememberUpdatedState(isCurrentItem && enabled)
    val currentCollapseBlocked = rememberUpdatedState(isCollapseBlocked)
    val currentAutoCollapseBlocked = rememberUpdatedState(isAutoCollapseBlocked)
    val collapseBlocked by remember {
        derivedStateOf { currentCollapseBlocked.value() || currentAutoCollapseBlocked.value() }
    }
    val chrome = remember(entryId, presentation) {
        SongPlayerChromeState(
            presentation,
            { currentItem.value },
            { currentCollapseBlocked.value() })
    }
    val mode = presentation.mode
    val immersiveMode =
        mode == PlayerPresentationMode.Lyrics || mode == PlayerPresentationMode.Kinetic
    LaunchedEffect(chrome, immersiveMode) { if (!immersiveMode) chrome.reset() }
    LaunchedEffect(chrome, isSeeking, immersiveMode, isCurrentItem, enabled) {
        if (enabled && immersiveMode && isSeeking) chrome.interact()
    }
    LaunchedEffect(
        chrome,
        mode,
        collapseBlocked,
        chrome.interactionNonce,
        isSeeking,
        isCurrentItem,
        isBottomBarSticky,
        enabled,
    ) {
        if (!enabled || !isCurrentItem || mode != PlayerPresentationMode.Lyrics || isSeeking ||
            isBottomBarSticky || collapseBlocked
        )
            return@LaunchedEffect
        delay(3_000.milliseconds)
        if (presentation.mode == PlayerPresentationMode.Lyrics && !currentAutoCollapseBlocked.value())
            chrome.setCollapsed(true)
    }
    return chrome
}

package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
enum class PlayerPresentationMode : NavKey {
    Cover,
    Lyrics,
    Queue,
    Kinetic,
}

internal enum class DesktopPlayerTab { Info, Lyrics, Queue }

@Stable
class PlayerPresentationState {
    val backStack = NavBackStack(PlayerPresentationMode.Cover)
    val mode: PlayerPresentationMode get() = backStack.last()
    internal var desktopTab by mutableStateOf(DesktopPlayerTab.Queue)
    internal var desktopQueueEditing by mutableStateOf(false)

    var lyricsSelectorMounted by mutableStateOf(false)

    var overlayMounted by mutableStateOf(false)

    private val chromeByMode = mutableStateMapOf<PlayerPresentationMode, Boolean>()
    var pageBackGestureActive by mutableStateOf(false)
        internal set

    val chromeCollapsed: Boolean
        get() = isChromeCollapsed(mode)

    fun isChromeCollapsed(mode: PlayerPresentationMode): Boolean =
        mode == PlayerPresentationMode.Queue || chromeByMode[mode] == true

    val isInteractionLocked: Boolean
        get() = mode == PlayerPresentationMode.Queue || lyricsSelectorMounted || overlayMounted || pageBackGestureActive

    private var lyricsSources by mutableStateOf<Map<String, Int?>>(emptyMap())

    fun lyricsSource(mediaId: String?, defaultIndex: Int? = null): Int? =
        if (mediaId != null && mediaId in lyricsSources) lyricsSources[mediaId] else defaultIndex

    fun selectLyricsSource(mediaId: String, index: Int?) {
        val selections = lyricsSources.toMutableMap()
        selections.remove(mediaId)
        selections[mediaId] = index
        while (selections.size > MAX_LYRICS_SOURCES) selections.remove(selections.keys.first())
        lyricsSources = selections.toMap()
    }

    fun show(mode: PlayerPresentationMode) {
        if (mode == PlayerPresentationMode.Queue) {
            showQueue()
            return
        }
        backStack.clear()
        backStack.add(PlayerPresentationMode.Cover)
        if (mode != PlayerPresentationMode.Cover) backStack.add(mode)
        chromeByMode[mode] = false
    }

    fun showCover() = show(PlayerPresentationMode.Cover)

    fun showQueue() {
        if (mode == PlayerPresentationMode.Queue) return
        backStack.add(PlayerPresentationMode.Queue)
    }

    fun closeQueue() {
        if (mode != PlayerPresentationMode.Queue) return
        backStack.removeLastOrNull()
    }

    fun toggleQueue() {
        if (mode == PlayerPresentationMode.Queue) closeQueue() else showQueue()
    }

    fun showLyrics() = show(PlayerPresentationMode.Lyrics)

    fun updateChromeCollapsed(collapsed: Boolean) {
        if (mode != PlayerPresentationMode.Queue) chromeByMode[mode] = collapsed
    }

    fun handleBack(): Boolean {
        if (backStack.size <= 1) return false
        backStack.removeLastOrNull()
        return true
    }

    companion object {
        private const val MAX_LYRICS_SOURCES = 32
        val Saver =
            listSaver<PlayerPresentationState, Any>(
                save = { state ->
                    buildList {
                        add("presentation-v3")
                        add(state.backStack.size)
                        state.backStack.forEach { mode ->
                            add(mode.name)
                            add(state.chromeByMode[mode] == true)
                        }
                        state.lyricsSources.forEach { (id, index) ->
                            add(id)
                            add(index ?: -1)
                        }
                    }
                },
                restore = { values ->
                    PlayerPresentationState().apply {
                        val lyricsStart = if (values[0] == "presentation-v3") {
                            val count = values[1] as Int
                            backStack.clear()
                            repeat(count) { index ->
                                val mode =
                                    PlayerPresentationMode.valueOf(values[2 + index * 2] as String)
                                backStack.add(mode)
                                chromeByMode[mode] = values[3 + index * 2] as Boolean
                            }
                            if (backStack.isEmpty()) backStack.add(PlayerPresentationMode.Cover)
                            2 + count * 2
                        } else {
                            val restoredMode = PlayerPresentationMode.valueOf(values[0] as String)
                            val versioned = values.getOrNull(2) == "presentation-v2"
                            if (restoredMode == PlayerPresentationMode.Queue && versioned) {
                                show(PlayerPresentationMode.valueOf(values[3] as String))
                                updateChromeCollapsed(values[4] as Boolean)
                                showQueue()
                            } else {
                                show(restoredMode)
                                updateChromeCollapsed(values[1] as Boolean)
                            }
                            if (versioned) 5 else 2
                        }
                        for (index in lyricsStart until values.size step 2) selectLyricsSource(
                            values[index] as String,
                            (values[index + 1] as Int).takeIf { it >= 0 },
                        )
                    }
                },
            )
    }
}

val LocalPlayerPresentation = staticCompositionLocalOf<PlayerPresentationState> {
    error("PlayerBottomSheet must provide player presentation state")
}

@Composable
fun rememberPlayerPresentationState() =
    rememberSaveable(saver = PlayerPresentationState.Saver) { PlayerPresentationState() }

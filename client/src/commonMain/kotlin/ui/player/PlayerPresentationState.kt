package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.brahmkshatriya.echo.app.storage.PersistedTrackBackgroundChoice
import dev.brahmkshatriya.echo.app.ui.LocalUiSessionStore
import dev.brahmkshatriya.echo.app.ui.SavedPlayerPresentation
import dev.brahmkshatriya.echo.app.ui.player.song.TrackBackgroundController
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.Serializable

@Serializable
enum class PlayerPresentationMode : NavKey {
    Cover,
    Lyrics,
    Queue,
    Kinetic,
}

internal enum class DesktopPlayerTab { Info, Lyrics, Queue }

enum class PlayerAudioSettingsTab {
    Visuals,
    Quality,
    Output,
}

@Stable
class PlayerPresentationState {
    val backStack = NavBackStack(PlayerPresentationMode.Cover)
    val mode: PlayerPresentationMode get() = backStack.last()
    internal var desktopTab by mutableStateOf(DesktopPlayerTab.Queue)
    internal var desktopQueueEditing by mutableStateOf(false)
    internal var isDesktopLayout by mutableStateOf(false)

    var lyricsSelectorMounted by mutableStateOf(false)

    var overlayMounted by mutableStateOf(false)

    var sleepTimerOpen by mutableStateOf(false)

    var openAudioSettingsTab by mutableStateOf<PlayerAudioSettingsTab?>(null)

    internal var currentTrackBackgroundController by mutableStateOf<TrackBackgroundController?>(null)

    internal var currentSongHasSelectedLyrics by mutableStateOf(false)
    internal var currentSongHasCustomBackground by mutableStateOf(false)
    internal var currentSongHasCustomShader by mutableStateOf(false)
    internal var currentSongShowAbstractShapes by mutableStateOf(true)
    internal var currentSongShowKineticLyrics by mutableStateOf(true)

    /**
     * Most recent explicit custom shader backdrop chosen during this app session; persisted across
     * track changes when the next track has no saved per-track backdrop override.
     */
    internal var sessionBackdropShaderChoice by mutableStateOf<PersistedTrackBackgroundChoice.Extension?>(null)

    /**
     * Most recent explicit extension canvas (video/image) chosen during this app session; persisted
     * across track changes when the next track has no saved per-track canvas override.
     */
    internal var sessionCanvasChoice by mutableStateOf<PersistedTrackBackgroundChoice.Extension?>(null)

    /** Guards automatic transition into Kinetic mode so backing out to Cover stays on Cover for that track. */
    internal var lastAutoKineticTrackKey by mutableStateOf<String?>(null)

    private val chromeByMode = mutableStateMapOf<PlayerPresentationMode, Boolean>()
    var pageBackGestureActive by mutableStateOf(false)
        internal set

    val chromeCollapsed: Boolean
        get() = isChromeCollapsed(mode)

    fun isChromeCollapsed(mode: PlayerPresentationMode): Boolean =
        mode == PlayerPresentationMode.Queue || chromeByMode[mode] == true

    val isInteractionLocked: Boolean
        get() = mode == PlayerPresentationMode.Queue || lyricsSelectorMounted || overlayMounted || pageBackGestureActive

    internal var lyricsSources by mutableStateOf<Map<String, Int?>>(emptyMap())

    fun lyricsSource(mediaId: String?, defaultIndex: Int? = null): Int? =
        if (mediaId != null && mediaId in lyricsSources) lyricsSources[mediaId] else defaultIndex

    fun selectLyricsSource(mediaId: String, index: Int?) {
        val selections = lyricsSources.toMutableMap()
        selections.remove(mediaId)
        selections[mediaId] = index
        while (selections.size > MAX_LYRICS_SOURCES) selections.remove(selections.keys.first())
        lyricsSources = selections.toMap()
    }

    fun show(mode: PlayerPresentationMode, resetChrome: Boolean = true) {
        if (mode == PlayerPresentationMode.Queue) {
            showQueue()
            return
        }
        if (this.mode == mode && backStack.size <= 2) {
            if (resetChrome) chromeByMode[mode] = false
            return
        }
        backStack.clear()
        backStack.add(PlayerPresentationMode.Cover)
        if (mode != PlayerPresentationMode.Cover) backStack.add(mode)
        if (resetChrome) chromeByMode[mode] = false
    }

    fun showKinetic(preserveChrome: Boolean = true) =
        show(PlayerPresentationMode.Kinetic, resetChrome = !preserveChrome)

    fun showCover() = show(PlayerPresentationMode.Cover)

    fun closeKinetic() {
        backStack.removeAll { it == PlayerPresentationMode.Kinetic }
        if (backStack.isEmpty()) backStack.add(PlayerPresentationMode.Cover)
    }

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
        private const val VERSION_4 = "presentation-v4"
        private const val VERSION_3 = "presentation-v3"
        private const val VERSION_2 = "presentation-v2"

        private fun parseMode(raw: Any?): PlayerPresentationMode? =
            (raw as? String)?.let { name -> PlayerPresentationMode.entries.firstOrNull { it.name == name } }

        private fun parseDesktopTab(raw: Any?): DesktopPlayerTab? =
            (raw as? String)?.let { name -> DesktopPlayerTab.entries.firstOrNull { it.name == name } }

        val Saver = listSaver<PlayerPresentationState, Any>(
            save = { savePresentationState(it) },
            restore = ::restorePresentationState,
        )

        internal fun savePresentationState(state: PlayerPresentationState): List<Any> = buildList {
            add(VERSION_4)
            add(state.desktopTab.name)
            add(state.desktopQueueEditing)
            add(state.backStack.size)
            state.backStack.forEach { mode ->
                add(mode.name)
                add(state.chromeByMode[mode] == true)
            }
            state.lyricsSources.forEach { [id, index] ->
                add(id)
                add(index ?: -1)
            }
        }

        private fun restorePresentationState(values: List<Any>): PlayerPresentationState =
            PlayerPresentationState().apply {
                if (values.isEmpty()) return@apply
                val lyricsStart = when (values[0]) {
                    VERSION_4 -> restoreV4(values)
                    VERSION_3 -> restoreV3(values)
                    else -> restoreLegacy(values)
                }
                restoreLyricsSources(values, lyricsStart)
            }

        private fun PlayerPresentationState.restoreLyricsSources(
            values: List<Any>,
            startIndex: Int,
        ) {
            var index = startIndex
            while (index + 1 < values.size) {
                val id = values[index] as? String
                val sourceIndex = values[index + 1] as? Int
                if (id != null && sourceIndex != null) {
                    selectLyricsSource(id, sourceIndex.takeIf { it >= 0 })
                }
                index += 2
            }
        }

        private fun PlayerPresentationState.restoreV4(values: List<Any>): Int {
            desktopTab = parseDesktopTab(values.getOrNull(1)) ?: DesktopPlayerTab.Queue
            desktopQueueEditing = (values.getOrNull(2) as? Boolean) == true
            val count = (values.getOrNull(3) as? Int)?.coerceAtLeast(0) ?: 0
            return restoreStackEntries(values, startIndex = 4, count = count)
        }

        private fun PlayerPresentationState.restoreV3(values: List<Any>): Int {
            val count = (values.getOrNull(1) as? Int)?.coerceAtLeast(0) ?: 0
            return restoreStackEntries(values, startIndex = 2, count = count)
        }

        private fun PlayerPresentationState.restoreStackEntries(
            values: List<Any>,
            startIndex: Int,
            count: Int,
        ): Int {
            backStack.clear()
            var cursor = startIndex
            repeat(count) {
                if (cursor + 1 >= values.size) return@repeat
                val mode = parseMode(values[cursor])
                val collapsed = (values[cursor + 1] as? Boolean) == true
                if (mode != null) {
                    backStack.add(mode)
                    chromeByMode[mode] = collapsed
                }
                cursor += 2
            }
            if (backStack.isEmpty()) backStack.add(PlayerPresentationMode.Cover)
            return cursor
        }

        private fun PlayerPresentationState.restoreLegacy(values: List<Any>): Int {
            val restoredMode = parseMode(values.getOrNull(0)) ?: return values.size
            val versioned = values.getOrNull(2) == VERSION_2
            if (restoredMode == PlayerPresentationMode.Queue && versioned) {
                val baseMode = parseMode(values.getOrNull(3)) ?: PlayerPresentationMode.Cover
                show(baseMode)
                updateChromeCollapsed((values.getOrNull(4) as? Boolean) == true)
                showQueue()
                return 5.coerceAtMost(values.size)
            }
            show(restoredMode)
            updateChromeCollapsed((values.getOrNull(1) as? Boolean) == true)
            return (if (versioned) 5 else 2).coerceAtMost(values.size)
        }
        fun toSavedPresentation(state: PlayerPresentationState): SavedPlayerPresentation =
            SavedPlayerPresentation(
                desktopTab = state.desktopTab.name,
                desktopQueueEditing = state.desktopQueueEditing,
                backStackModes = state.backStack.map { it.name },
                chromeCollapsedModes = state.chromeByMode.filterValues { it }.keys.mapTo(LinkedHashSet()) { it.name },
                lyricsSources = state.lyricsSources,
            )

        fun fromSavedPresentation(saved: SavedPlayerPresentation): PlayerPresentationState =
            PlayerPresentationState().apply {
                desktopTab = parseDesktopTab(saved.desktopTab) ?: DesktopPlayerTab.Queue
                desktopQueueEditing = saved.desktopQueueEditing
                backStack.clear()
                saved.backStackModes.mapNotNull(::parseMode).forEach(backStack::add)
                if (backStack.isEmpty()) backStack.add(PlayerPresentationMode.Cover)
                saved.chromeCollapsedModes.mapNotNull(::parseMode).forEach { mode ->
                    chromeByMode[mode] = true
                }
                saved.lyricsSources.forEach { [id, idx] ->
                    selectLyricsSource(id, idx)
                }
            }
    }
}

val LocalPlayerPresentation = staticCompositionLocalOf<PlayerPresentationState> {
    error("PlayerBottomSheet must provide player presentation state")
}

@Composable
fun rememberPlayerPresentationState(): PlayerPresentationState {
    val store = LocalUiSessionStore.current
    val state = rememberSaveable(saver = PlayerPresentationState.Saver) {
        store?.playerPresentation?.let(PlayerPresentationState::fromSavedPresentation)
            ?: PlayerPresentationState()
    }
    LaunchedEffect(store, state) {
        if (store == null) return@LaunchedEffect
        snapshotFlow { PlayerPresentationState.toSavedPresentation(state) }
            .distinctUntilChanged()
            .collect(store::updatePlayerPresentation)
    }
    return state
}

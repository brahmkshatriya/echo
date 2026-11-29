package dev.brahmkshatriya.echo.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import dev.brahmkshatriya.echo.app.platform.KeepScreenAwake
import dev.brahmkshatriya.echo.app.platform.hidePlayerCursor
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.player.artwork.PreloadAdjacentArtwork
import dev.brahmkshatriya.echo.app.ui.player.song.LocalDesktopPlayerChrome
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.LocalLyricsBloomStrength
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.rememberLyricsBloomStrength
import dev.brahmkshatriya.echo.app.ui.player.song.rememberDesktopPlayerChrome

@Composable
internal fun ProvidePlayerPresentation(
    controls: PlayerSession,
    viewport: IntSize,
    content: @Composable (Modifier) -> Unit,
) {
    val pagerState = LocalPlayerPagerState.current
    val presentation = LocalPlayerPresentation.current
    val sheet = LocalPlayerSheet.current
    if (pagerState != null) PreloadAdjacentArtwork(pagerState, controls)
    val bloomStrength = rememberLyricsBloomStrength()
    KeepScreenAwake(
        enabled = (presentation.mode != PlayerPresentationMode.Cover ||
            controls.currentMedia?.kind == MediaKind.Video && controls.isPlaying) &&
            sheet?.isExpandedState?.value == true,
    )
    val desktop = controls.currentMedia?.kind == MediaKind.Audio &&
        LocalDensity.current.isDesktopPlayerLayout(viewport)
    val expandedEnough by remember(sheet) {
        derivedStateOf { (sheet?.progressState?.value ?: 1f) > 0.5f }
    }
    val desktopActive = desktop && expandedEnough
    val desktopChrome = if (desktop) {
        rememberDesktopPlayerChrome(
            hideWhenIdle = desktopActive &&
                (presentation.mode == PlayerPresentationMode.Kinetic ||
                    presentation.desktopTab == DesktopPlayerTab.Lyrics) &&
                !presentation.lyricsSelectorMounted &&
                controls.activeTimeline?.second?.isSeeking != true,
        )
    } else null
    val desktopInput = if (desktopActive && desktopChrome != null) {
        with(desktopChrome.state) { Modifier.observeInput() }.hidePlayerCursor(
            hidden = !desktopChrome.visible && desktopChrome.state.mouseInside &&
                LocalWindowInfo.current.isWindowFocused,
        )
    } else Modifier
    CompositionLocalProvider(
        LocalLyricsBloomStrength provides bloomStrength,
        LocalDesktopPlayerChrome provides desktopChrome,
    ) {
        content(desktopInput)
    }
}

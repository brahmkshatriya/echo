package dev.brahmkshatriya.echo.app.ui.player.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.brahmkshatriya.echo.app.extensions.BackgroundVideoPlayerEngine
import dev.brahmkshatriya.echo.app.extensions.PlatformWasmDriverBackgroundVideoSurface
import dev.brahmkshatriya.echo.app.extensions.RenderPlayerVideoSurface
import dev.brahmkshatriya.echo.app.extensions.WasmPlayerDeck
import dev.brahmkshatriya.echo.app.playback.PlayableSource
import dev.brahmkshatriya.echo.app.playback.PlayerDeck
import dev.brahmkshatriya.echo.app.playback.PlayerDeckConfig
import dev.brahmkshatriya.echo.app.playback.PlayerEngine
import dev.brahmkshatriya.echo.app.playback.PlayerMediaStatus
import dev.brahmkshatriya.echo.app.playback.VideoScale
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerVisualsActive
import kotlinx.coroutines.CancellationException

/**
 * Plays a looping muted canvas/background video using either a remote SHM
 * [BackgroundVideoPlayerEngine] (desktop `--ui`/`--core`) or an auxiliary muted [PlayerDeck] on
 * the active [PlayerEngine] (Android `TextureView` / local engines).
 */
@Composable
internal fun LoopingBackgroundVideoSurface(
    engine: PlayerEngine?,
    url: String,
    playing: Boolean,
    modifier: Modifier = Modifier,
    headers: Map<String, String> = emptyMap(),
) {
    val visualsActive = LocalPlayerVisualsActive.current
    val effectivePlaying = playing && visualsActive
    if (engine == null || url.isBlank()) {
        Box(modifier)
        return
    }
    if (engine is BackgroundVideoPlayerEngine) {
        engine.BackgroundVideoSurface(
            url = url,
            headers = headers,
            scale = VideoScale.Crop,
            playing = effectivePlaying,
            modifier = modifier,
        )
        return
    }

    var activeDeck by remember(engine, url, headers) { mutableStateOf<PlayerDeck?>(null) }
    DisposableEffect(engine, url, headers) {
        val created = runCatching {
            engine.createDeck(
                PlayerDeckConfig(
                    requireHls = url.contains(".m3u8", ignoreCase = true),
                    audioOnly = false,
                    enableCache = true,
                ),
            )
        }.getOrNull()
        activeDeck = created
        onDispose {
            activeDeck = null
            if (created != null) {
                try {
                    created.stop()
                } catch (_: Throwable) {
                }
                try {
                    created.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    val deck = activeDeck
    LaunchedEffect(deck, url, headers) {
        if (deck == null) return@LaunchedEffect
        deck.muted = true
        try {
            deck.setVolume(0.0)
        } catch (_: Throwable) {
        }
        try {
            deck.load(
                source = PlayableSource.Http(uri = url, headers = headers),
                playWhenReady = effectivePlaying,
                uriOverride = url,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    LaunchedEffect(deck, effectivePlaying) {
        if (deck == null) return@LaunchedEffect
        deck.muted = true
        if (effectivePlaying) {
            if (deck.state.value.status == PlayerMediaStatus.Ended) {
                try {
                    deck.seekTo(0L)
                } catch (_: Throwable) {
                }
            }
            try {
                deck.play()
            } catch (_: Throwable) {
            }
        } else {
            try {
                deck.pause()
            } catch (_: Throwable) {
            }
        }
    }

    LaunchedEffect(deck, effectivePlaying) {
        if (deck == null) return@LaunchedEffect
        deck.state.collect { state ->
            if (state.status == PlayerMediaStatus.Ended && effectivePlaying) {
                try {
                    deck.seekTo(0L)
                } catch (_: Throwable) {
                }
                try {
                    deck.play()
                } catch (_: Throwable) {
                }
            }
        }
    }

    if (deck is WasmPlayerDeck) {
        PlatformWasmDriverBackgroundVideoSurface(
            deck = deck,
            scale = VideoScale.Crop,
            modifier = modifier,
        )
    } else if (deck != null) {
        RenderPlayerVideoSurface(
            engine = engine,
            deck = deck,
            scale = VideoScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(modifier)
    }
}

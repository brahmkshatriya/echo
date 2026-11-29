package dev.brahmkshatriya.echo.app.ui.player.artwork

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.skydoves.landscapist.core.scheduler.DecodePriority
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import kotlinx.coroutines.CancellationException
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.app.ui.player.PlayerItemHost
import dev.brahmkshatriya.echo.app.ui.theme.LocalAppColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalAppTargetColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalSongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerSurfaceContainerProgress
import dev.brahmkshatriya.echo.app.ui.theme.playerItemBackgroundColor
import dev.brahmkshatriya.echo.app.ui.theme.playerItemContentColor
import dev.brahmkshatriya.echo.app.ui.theme.animateThemeChanges
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerColorSource
import dev.brahmkshatriya.echo.app.ui.theme.LocalAmoledEnabled
import dev.brahmkshatriya.echo.app.ui.theme.PlayerColorSource
import dev.brahmkshatriya.echo.app.ui.theme.withAmoledSurfaces
import dev.brahmkshatriya.echo.app.ui.theme.ShaderBG
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

const val MaxPlayerArtworkSize = 424

/** Adjacent pages and visible pages use the same deduplicated preparation job. */
@Composable
fun PreloadAdjacentArtwork(pagerState: PagerState, controls: PlayerSession) {
    val store = LocalPlaybackComponent.current.artwork
    val dark = isSystemInDarkTheme()
    val mode = LocalSongItemTheme.current.value
    val generateTheme = LocalPlayerColorSource.current.value == PlayerColorSource.CoverArt
    val surfaceScheme = LocalAppTargetColorScheme.current
        .takeIf { mode == SongItemTheme.Surface && generateTheme }
    val size = with(LocalDensity.current) { MaxPlayerArtworkSize.dp.roundToPx().coerceAtLeast(1) }
    LaunchedEffect(pagerState, controls, store, size, dark, surfaceScheme, generateTheme, mode) {
        snapshotFlow { pagerState.settledPage to controls.playbackOrder }
            .collectLatest { (page, order) ->
                coroutineScope {
                    listOf(page - 1, page + 1).mapNotNull(order::getOrNull).forEach { entry ->
                        launch {
                            val media = controls.mediaFor(entry) ?: return@launch
                            val model = media.artworkUri ?: return@launch
                            try {
                                store.prepare(
                                    model, size, dark, DecodePriority.LOW,
                                    surfaceScheme.takeIf { media.kind == MediaKind.Audio },
                                    generateTheme = generateTheme,
                                    prepareFluidBackground = mode == SongItemTheme.Shader && media.kind == MediaKind.Audio,
                                )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                println("PLAYER ARTWORK PREFETCH FAILED: $error")
                            }
                        }
                    }
                }
            }
    }
}

/** Subscribe to one prepared asset; expensive preparation belongs to the store, not composition. */
@Composable
fun rememberPlayerArtwork(
    model: String?,
    maxSize: Dp = MaxPlayerArtworkSize.dp,
    surfaceScheme: ColorScheme? = null,
    generateTheme: Boolean = true,
    prepareFluidBackground: Boolean = false,
): PreparedPlayerArtwork? {
    val store = LocalPlaybackComponent.current.artwork
    val dark = isSystemInDarkTheme()
    val preview = LocalInspectionMode.current
    val size = with(LocalDensity.current) { maxSize.roundToPx().coerceAtLeast(1) }
    DisposableEffect(store, model) {
        if (model != null) store.retain(model)
        onDispose { if (model != null) store.release(model) }
    }
    LaunchedEffect(
        store,
        model,
        size,
        dark,
        preview,
        surfaceScheme,
        generateTheme,
        prepareFluidBackground
    ) {
        if (model == null || preview) return@LaunchedEffect
        try {
            store.prepare(
                model, size, dark, surfaceScheme = surfaceScheme, generateTheme = generateTheme,
                prepareFluidBackground = prepareFluidBackground,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            println("PLAYER ARTWORK FAILED: $error")
        }
    }
    return model?.let { store[it] }
}

@Composable
fun PlayerArtworkHost(
    artworkModel: String?,
    artworkMaxSize: Dp,
    coloredBackground: Boolean = true,
    themeMode: SongItemTheme = SongItemTheme.Colorful,
    useSurfaceContainer: Boolean = false,
    listScrollProgress: () -> Float = { 0f },
    queueOriginProgress: Float = 0f,
    backgroundActive: Boolean = true,
    backgroundTransitionActive: () -> Boolean = { false },
    content: @Composable () -> Unit,
) {
    val appScheme = LocalAppColorScheme.current ?: colorScheme
    val appTargetScheme = LocalAppTargetColorScheme.current ?: appScheme
    val useArtworkColors = LocalPlayerColorSource.current.value == PlayerColorSource.CoverArt
    val amoled = LocalAmoledEnabled.current.value
    val dark = isSystemInDarkTheme()
    val surfaceScheme = appTargetScheme
        .takeIf { themeMode == SongItemTheme.Surface && useArtworkColors }
    val prepared = rememberPlayerArtwork(
        artworkModel, artworkMaxSize, surfaceScheme, useArtworkColors,
        prepareFluidBackground = themeMode == SongItemTheme.Shader,
    )
    val artwork = prepared?.bitmap
    val fluidArtwork = if (dark) prepared?.fluidBitmap else prepared?.lightFluidBitmap
    val theme = prepared?.takeIf { useArtworkColors && it.bitmap != null }?.themes
        ?.get(ArtworkThemeKey(dark, surfaceScheme))
    val normalizeAppContainer = !useArtworkColors || themeMode == SongItemTheme.Shader
    val scheme =
        remember(theme?.scheme, appTargetScheme, normalizeAppContainer, amoled, dark, themeMode) {
            val artworkScheme = theme?.scheme
            when {
                artworkScheme == null && normalizeAppContainer -> appTargetScheme.withPlayerPrimaryContainer(
                    dark
                )

                artworkScheme == null -> appTargetScheme
                amoled && themeMode != SongItemTheme.Surface -> artworkScheme.withAmoledSurfaces(
                    dark
                )

                else -> artworkScheme
            }
        }
    val favouriteAccent = theme?.favouriteAccent ?: appScheme.tertiary
    val sheet = LocalPlayerSheet.current
    // Choose motion when the palette changes, not when the sheet moves. Recreating the
    // displayed ColorScheme on every open/close invalidates all themed player controls.
    val animateArtworkColors = remember(scheme, sheet) {
        Snapshot.withoutReadObservation { sheet == null || sheet.progressState.value > 0f }
    }
    // A cold artwork load should not recompose all retained, hidden controls
    // for every intermediate palette color while the compact player is shown.
    // Keep the theme's animation state mounted across sheet transitions. Switching
    // between animated/raw schemes recreates every color animation as the sheet opens.
    val animatedScheme =
        animateThemeChanges(scheme, animate = theme != null && animateArtworkColors)
    // Follow the app theme directly while artwork is missing, including live theme changes.
    val baseDisplayedScheme = when {
        theme == null && normalizeAppContainer -> remember(appScheme, dark) {
            appScheme.withPlayerPrimaryContainer(dark)
        }

        theme == null -> appScheme
        themeMode == SongItemTheme.Surface -> appScheme.withArtworkAccents(animatedScheme)
        else -> animatedScheme
    }
    val displayedScheme = remember(baseDisplayedScheme, themeMode) {
        if (themeMode == SongItemTheme.Shader)
            baseDisplayedScheme.copy(surface = baseDisplayedScheme.surface.copy(alpha = 0.40f))
        else baseDisplayedScheme
    }
    val queueSurfaceProgress = if (themeMode == SongItemTheme.Surface) animateFloatAsState(
        if (useSurfaceContainer) 1f else 0f,
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "Player surface background",
    ) else null
    val currentListScroll by rememberUpdatedState(listScrollProgress)
    val surfaceContainerProgress =
        remember(queueSurfaceProgress, useSurfaceContainer, queueOriginProgress, sheet) {
            derivedStateOf {
                val queueProgress = queueSurfaceProgress?.value ?: 0f
                val queueAmount = if (useSurfaceContainer)
                    queueOriginProgress + (1f - queueOriginProgress) * queueProgress else queueProgress
                val pageAmount = maxOf(currentListScroll(), queueAmount).coerceIn(0f, 1f)
                val expansion = (sheet?.progressState?.value ?: 1f).coerceIn(0f, 1f)
                pageAmount * expansion
            }
        }
    CompositionLocalProvider(
        LocalPlayerItemTheme provides themeMode,
        LocalPlayerSurfaceContainerProgress provides surfaceContainerProgress,
        LocalPlayerArtwork provides artwork,
        LocalPlayerFavouriteAccent provides favouriteAccent,
    ) {
        MaterialExpressiveTheme(displayedScheme) {
            PlayerItemHost(
                backgroundColor = if (coloredBackground) playerItemBackgroundColor else null,
                outlineColor =
                    if (coloredBackground && themeMode != SongItemTheme.Surface)
                        colorScheme.primary.copy(alpha = 0.1f) else null,
                backgroundContent = if (coloredBackground && themeMode == SongItemTheme.Shader && backgroundActive) {
                    {
                        ShaderBG(
                            colorScheme,
                            favouriteAccent,
                            fluidArtwork,
                            useArtworkColors = useArtworkColors
                        ) {
                            val progress = sheet?.progressState?.value ?: 1f
                            sheet?.isAnimationRunning == true || (progress > 0f && progress < 1f) ||
                                    (progress < 0f && progress > -1f) ||
                                    (sheet?.backProgressState?.floatValue
                                        ?: 0f) > 0f || backgroundTransitionActive()
                        }
                    }
                } else null,
            ) {
                content()
            }
        }
    }
}

const val PlayerArtworkCrossfadeDurationMs = 250

val LocalPlayerArtwork = staticCompositionLocalOf<ImageBitmap?> { null }
val LocalPlayerFavouriteAccent = staticCompositionLocalOf { Color(0xFFE47796) }

/** Draw the inset outline as a single stroke; cache its geometry between redraws. */
fun Modifier.grayCoverOutline(
    outlineColor: Color,
    outlineWidth: Dp = 0.5.dp,
    outlineRadius: Dp = 8.dp,
    outlineScale: () -> Float = { 1f },
    outlineRadiusPx: (() -> Float)? = null,
): Modifier = drawWithCache {
    val baseStrokeWidth = outlineWidth.toPx().coerceAtLeast(0f)
    val baseRadius = outlineRadius.toPx()
    val color = outlineColor.copy(alpha = 0.5f)
    onDrawWithContent {
        drawContent()
        // Sheet scaling changes drawing, without recomposing the image subtree.
        val scale = outlineScale().coerceAtLeast(0.001f)
        val strokeWidth = baseStrokeWidth / scale
        if (strokeWidth > 0f && size.width > strokeWidth * 2 && size.height > strokeWidth * 2) {
            val inset = strokeWidth / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(inset, inset),
                size = Size(size.width - strokeWidth, size.height - strokeWidth),
                cornerRadius = CornerRadius(
                    ((outlineRadiusPx?.invoke() ?: baseRadius) / scale - inset).coerceAtLeast(0f)
                ),
                style = Stroke(width = strokeWidth),
            )
        }
    }
}

@Composable
fun PlayerArtwork(
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    outlineWidth: Dp = 0.5.dp,
    outlineRadius: Dp = 4.dp,
    outlineScale: () -> Float = { 1f },
    outlineRadiusPx: (() -> Float)? = null,
) {
    Box(
        modifier.grayCoverOutline(
            Color.Gray,
            outlineWidth,
            outlineRadius,
            outlineScale,
            outlineRadiusPx
        )
    ) {
        Crossfade(
            targetState = LocalPlayerArtwork.current,
            modifier = Modifier.matchParentSize(),
            animationSpec = tween(PlayerArtworkCrossfadeDurationMs),
        ) { bitmap ->
            if (bitmap != null)
                Image(
                    bitmap = bitmap,
                    contentDescription = contentDescription,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = contentScale,
                )
            else Box(Modifier.fillMaxSize().background(playerItemContentColor.copy(alpha = 0.25f)))
        }
    }
}

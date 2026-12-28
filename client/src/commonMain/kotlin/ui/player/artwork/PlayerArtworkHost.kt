package dev.brahmkshatriya.echo.app.ui.player.artwork

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.skydoves.landscapist.core.scheduler.DecodePriority
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.MediaKind
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.components.BetterSheet
import dev.brahmkshatriya.echo.app.ui.components.LocalMultiPaneAnimationTracker
import dev.brahmkshatriya.echo.app.ui.components.MultiPaneAnimationTracker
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
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerColorSource
import dev.brahmkshatriya.echo.app.ui.theme.LocalAmoledEnabled
import dev.brahmkshatriya.echo.app.ui.theme.PlayerColorSource
import dev.brahmkshatriya.echo.app.ui.theme.withAmoledSurfaces
import dev.brahmkshatriya.echo.app.ui.theme.ShaderBG
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_music
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

const val MAX_PLAYER_ARTWORK_SIZE = 424

/** Adjacent pages and visible pages use the same deduplicated preparation job. */
@Composable
fun PreloadAdjacentArtwork(pagerState: PagerState, controls: PlayerSession) {
    val store = LocalPlaybackComponent.current.artwork
    val dark = LocalIsDarkTheme.current
    val mode = LocalSongItemTheme.current.value
    val generateTheme = LocalPlayerColorSource.current.value == PlayerColorSource.CoverArt
    val surfaceScheme = LocalAppTargetColorScheme.current
        .takeIf { mode == SongItemTheme.Surface && generateTheme }
    val size = with(LocalDensity.current) { MAX_PLAYER_ARTWORK_SIZE.dp.roundToPx().coerceAtLeast(1) }
    LaunchedEffect(pagerState, controls, store, size, dark, surfaceScheme, generateTheme, mode) {
        snapshotFlow { pagerState.settledPage to controls.playbackOrder }
            .collectLatest { [page, order] ->
                preloadAdjacentEntries(
                    page = page,
                    order = order,
                    controls = controls,
                    store = store,
                    size = size,
                    dark = dark,
                    surfaceScheme = surfaceScheme,
                    generateTheme = generateTheme,
                    mode = mode,
                )
            }
    }
}

private suspend fun preloadAdjacentEntries(
    page: Int,
    order: List<Int>,
    controls: PlayerSession,
    store: PlayerArtworkStore,
    size: Int,
    dark: Boolean,
    surfaceScheme: ColorScheme?,
    generateTheme: Boolean,
    mode: SongItemTheme,
) = coroutineScope {
    listOf(page - 1, page + 1).mapNotNull(order::getOrNull).forEach { entry ->
        launch {
            preloadArtworkEntry(
                controls = controls,
                store = store,
                entry = entry,
                size = size,
                dark = dark,
                surfaceScheme = surfaceScheme,
                generateTheme = generateTheme,
                mode = mode,
            )
        }
    }
}

private suspend fun preloadArtworkEntry(
    controls: PlayerSession,
    store: PlayerArtworkStore,
    entry: Int,
    size: Int,
    dark: Boolean,
    surfaceScheme: ColorScheme?,
    generateTheme: Boolean,
    mode: SongItemTheme,
) {
    val media = controls.mediaFor(entry) ?: return
    val model = media.artworkUri ?: return
    try {
        store.prepare(
            model = model,
            size = size,
            dark = dark,
            priority = DecodePriority.LOW,
            surfaceScheme = surfaceScheme.takeIf { media.kind == MediaKind.Audio },
            generateTheme = generateTheme,
            prepareFluidBackground = mode == SongItemTheme.Shader && media.kind == MediaKind.Audio,
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        println("PLAYER ARTWORK PREFETCH FAILED: $error")
    }
}

/** Subscribe to one prepared asset; expensive preparation belongs to the store, not composition. */
@Composable
fun rememberPlayerArtwork(
    model: String?,
    maxSize: Dp = MAX_PLAYER_ARTWORK_SIZE.dp,
    surfaceScheme: ColorScheme? = null,
    generateTheme: Boolean = true,
    prepareFluidBackground: Boolean = false,
): PreparedPlayerArtwork? {
    val store = LocalPlaybackComponent.current.artwork
    val dark = LocalIsDarkTheme.current
    val preview = LocalInspectionMode.current
    val size = with(LocalDensity.current) { maxSize.roundToPx().coerceAtLeast(1) }
    var retainedModel by remember(store) { mutableStateOf<String?>(null) }
    var retainedPrepared by remember(store) { mutableStateOf<PreparedPlayerArtwork?>(null) }
    var failedModel by remember(store) { mutableStateOf<String?>(null) }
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
        prepareFluidBackground,
    ) {
        if (model == null || preview) {
            failedModel = null
            return@LaunchedEffect
        }
        if (failedModel == model) failedModel = null
        try {
            store.prepare(
                model, size, dark, surfaceScheme = surfaceScheme, generateTheme = generateTheme,
                prepareFluidBackground = prepareFluidBackground,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failedModel = model
            println("PLAYER ARTWORK FAILED: $error")
        }
    }
    val current = model?.let { store[it] }
    val loadFailed = model != null && failedModel == model
    val resolved = resolveRetainedPreparedArtwork(
        model = model,
        current = current,
        retainedModel = retainedModel,
        retained = retainedPrepared,
        loadFailed = loadFailed,
    )
    SideEffect {
        when {
            model == null || loadFailed -> {
                retainedModel = null
                retainedPrepared = null
            }
            current?.bitmap != null -> {
                retainedModel = model
                retainedPrepared = resolved
            }
        }
    }
    return resolved
}

private fun resolveRetainedPreparedArtwork(
    model: String?,
    current: PreparedPlayerArtwork?,
    retainedModel: String?,
    retained: PreparedPlayerArtwork?,
    loadFailed: Boolean,
): PreparedPlayerArtwork? {
    if (model == null) return null
    if (current?.bitmap == null) {
        return if (loadFailed) null else retained
    }
    if (retained == null || retainedModel != model) return current
    return current.copy(
        palette = current.palette ?: retained.palette,
        themes = if (current.themes.isEmpty()) retained.themes else retained.themes + current.themes,
        fluidBitmap = current.fluidBitmap ?: retained.fluidBitmap,
        lightFluidBitmap = current.lightFluidBitmap ?: retained.lightFluidBitmap,
    )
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
    val dark = LocalIsDarkTheme.current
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
    val multiPaneAnimationTracker = LocalMultiPaneAnimationTracker.current
    // Choose motion when the palette changes, not when the sheet moves. Recreating the
    // displayed ColorScheme on every open/close invalidates all themed player controls.
    val animateArtworkColors = remember(scheme, sheet) {
        Snapshot.withoutReadObservation { sheet == null || sheet.progressState.value > 0f }
    }
    // A cold artwork load should not recompose all retained, hidden controls
    // for every intermediate palette color while the compact player is shown.
    // Keep the theme's animation state mounted across sheet transitions. Switching
    // between animated/raw schemes recreates every color animation as the sheet opens.
    val animatedScheme = if (useArtworkColors) {
        animateThemeChanges(scheme, animate = theme != null && animateArtworkColors)
    } else {
        null
    }
    // Follow the app theme directly while artwork is missing, including live theme changes.
    val baseDisplayedScheme = when {
        theme == null && normalizeAppContainer -> remember(appScheme, dark) {
            appScheme.withPlayerPrimaryContainer(dark)
        }

        theme == null || animatedScheme == null -> appScheme
        themeMode == SongItemTheme.Surface -> remember(appScheme, animatedScheme) {
            appScheme.withArtworkAccents(animatedScheme)
        }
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
    val showShaderBackground = coloredBackground && themeMode == SongItemTheme.Shader && backgroundActive
    val shaderBackground: (@Composable () -> Unit)? = if (showShaderBackground) {
        {
            PlayerArtworkShaderBackground(
                fluidArtwork = fluidArtwork,
                useArtworkColors = useArtworkColors,
                sheet = sheet,
                multiPaneAnimationTracker = multiPaneAnimationTracker,
                backgroundTransitionActive = backgroundTransitionActive,
            )
        }
    } else null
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
                backgroundContent = shaderBackground,
            ) {
                content()
            }
        }
    }
}

@Composable
private fun PlayerArtworkShaderBackground(
    fluidArtwork: ImageBitmap?,
    useArtworkColors: Boolean,
    sheet: BetterSheet?,
    multiPaneAnimationTracker: MultiPaneAnimationTracker?,
    backgroundTransitionActive: () -> Boolean,
) {
    val collapsedOnly = remember(sheet) {
        derivedStateOf { (sheet?.progressState?.value ?: 1f) <= 0.01f }
    }
    val visibleHeight: ((Float, Density) -> Float)? = remember(sheet, collapsedOnly) {
        sheet?.let { playerSheet ->
            { totalHeightPx: Float, density: Density ->
                if (!collapsedOnly.value) {
                    totalHeightPx
                } else {
                    with(density) { playerSheet.peekHeight.toPx() }.coerceAtMost(totalHeightPx)
                }
            }
        }
    }
    ShaderBG(
        colorScheme = colorScheme,
        artwork = fluidArtwork,
        useArtworkColors = useArtworkColors,
        lowFrameRate = { (sheet?.progressState?.value ?: 1f) <= 0.01f },
        transitionActive = {
            val progress = sheet?.progressState?.value ?: 1f
            sheet?.isAnimationRunning == true ||
                (progress > 0f && progress < 1f) ||
                (progress < 0f && progress > -1f) ||
                (sheet?.backProgressState?.floatValue ?: 0f) > 0f ||
                multiPaneAnimationTracker?.isAnimating == true ||
                backgroundTransitionActive()
        },
        visibleHeight = visibleHeight,
    )
}

const val PLAYER_ARTWORK_CROSSFADE_DURATION_MS = 250

val LocalPlayerArtwork = staticCompositionLocalOf<ImageBitmap?> { null }
val LocalPlayerFavouriteAccent = staticCompositionLocalOf { Color(0xFFE47796) }

/** Draw the inset outline as a single stroke without cache rebuilds on size changes. */
fun Modifier.grayCoverOutline(
    outlineColor: Color,
    outlineWidth: Dp = 0.5.dp,
    outlineRadius: Dp = 8.dp,
    outlineScale: () -> Float = { 1f },
    outlineRadiusPx: (() -> Float)? = null,
): Modifier {
    val color = outlineColor.copy(alpha = 0.5f)
    return drawWithContent {
        drawContent()
        val scale = outlineScale().coerceAtLeast(0.001f)
        val strokeWidth = outlineWidth.toPx().coerceAtLeast(0f) / scale
        if (strokeWidth > 0f && size.width > strokeWidth * 2 && size.height > strokeWidth * 2) {
            val inset = strokeWidth / 2f
            val baseRadius = outlineRadiusPx?.invoke() ?: outlineRadius.toPx()
            drawRoundRect(
                color = color,
                topLeft = Offset(inset, inset),
                size = Size(size.width - strokeWidth, size.height - strokeWidth),
                cornerRadius = CornerRadius((baseRadius / scale - inset).coerceAtLeast(0f)),
                style = Stroke(width = strokeWidth),
            )
        }
    }
}

@Composable
fun PlayerArtwork(
    contentDescription: String?,
    modifier: Modifier = Modifier,
    bitmap: ImageBitmap? = LocalPlayerArtwork.current,
    contentScale: ContentScale = ContentScale.Crop,
    outlineWidth: Dp = 0.5.dp,
    outlineRadius: Dp = 4.dp,
    outlineScale: () -> Float = { 1f },
    outlineRadiusPx: (() -> Float)? = null,
    placeholderContainerColor: Color = playerItemContentColor.copy(alpha = 0.25f),
    placeholderIconTint: Color = playerItemContentColor.copy(alpha = 0.7f),
    crossfade: Boolean = true,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    Box(
        modifier.grayCoverOutline(
            Color.Gray,
            outlineWidth,
            outlineRadius,
            outlineScale,
            outlineRadiusPx,
        ),
    ) {
        if (crossfade) {
            Crossfade(
                targetState = bitmap,
                modifier = Modifier.matchParentSize(),
                animationSpec = tween(PLAYER_ARTWORK_CROSSFADE_DURATION_MS),
            ) { currentBitmap ->
                PlayerArtworkLayer(
                    bitmap = currentBitmap,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    placeholderContainerColor = placeholderContainerColor,
                    placeholderIconTint = placeholderIconTint,
                )
            }
        } else {
            PlayerArtworkLayer(
                bitmap = bitmap,
                contentDescription = contentDescription,
                contentScale = contentScale,
                placeholderContainerColor = placeholderContainerColor,
                placeholderIconTint = placeholderIconTint,
            )
        }
        overlay()
    }
}

@Composable
private fun PlayerArtworkLayer(
    bitmap: ImageBitmap?,
    contentDescription: String?,
    contentScale: ContentScale,
    placeholderContainerColor: Color,
    placeholderIconTint: Color,
) {
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            contentScale = contentScale,
            filterQuality = FilterQuality.Medium,
        )
        return
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(placeholderContainerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_music),
            contentDescription = contentDescription,
            tint = placeholderIconTint,
            modifier = Modifier.fillMaxSize(0.44f),
        )
    }
}

package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.playback.PlayerEngine
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private const val LANDSCAPE_COVER_WIDTH_FRACTION = 0.42f

@Composable
internal fun LandscapeSongPlayer(
    artwork: SongPlayerArtworkGeometry,
    showMetadata: Boolean,
    modifier: Modifier = Modifier,
    metadata: @Composable () -> Unit,
    page: @Composable () -> Unit,
) {
    val metadataAlpha = animateFloatAsState(
        if (showMetadata) 1f else 0f,
        motionScheme.defaultEffectsSpec(),
        label = "Landscape player metadata",
    )
    Layout(modifier = modifier, content = {
        Box { metadata() }
        Box { page() }
    }) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val coverWidth = (width * LANDSCAPE_COVER_WIDTH_FRACTION).roundToInt()
        val paneWidth = width - coverWidth
        val coverX = if (layoutDirection == LayoutDirection.Ltr) 0f else paneWidth.toFloat()
        val fullCover = songCoverBounds(coverWidth, height, height.toFloat())
            .translate(Offset(coverX, 0f))
        // A width-limited cover still shrinks when the metadata joins it.
        val sizeLimit = (fullCover.width * 0.94f).roundToInt()
        val metadataGap = 12.dp.roundToPx()
        val metadataHeight = (maxOf(48.dp.roundToPx(), 44.sp.roundToPx()) + 8.dp.roundToPx())
            .coerceAtMost(height)
        val coverWithMetadata = songCoverBounds(
            coverWidth,
            height,
            (height - metadataHeight - metadataGap).coerceAtLeast(0).toFloat(),
            sizeLimitPx = sizeLimit,
        ).translate(Offset(coverX, 0f))
        val metadataRow = measurables[0].measure(
            Constraints.fixed(coverWithMetadata.width.roundToInt(), metadataHeight),
        )
        val content = measurables[1].measure(Constraints.fixed(paneWidth, height))
        artwork.hero = SongArtworkHeroGeometry(fullCover, coverWithMetadata, coverWithMetadata)

        layout(width, height) {
            content.placeRelative(coverWidth, 0)
            val reveal = metadataAlpha.value.coerceIn(0f, 1f)
            if (reveal > 0f) {
                val metadataX = (coverWidth - metadataRow.width) / 2
                val metadataY = minOf(
                    coverWithMetadata.bottom.roundToInt() + metadataGap,
                    height - metadataRow.height,
                )
                metadataRow.placeRelativeWithLayer(metadataX, metadataY) {
                    alpha = reveal
                    translationY = 8.dp.toPx() * (1f - reveal)
                }
            }
        }
    }
}

@Composable
internal fun LandscapeKineticMedia(
    background: ActivePlayerBackground.Custom,
    playerEngine: PlayerEngine?,
    isCurrentItem: Boolean,
    isPlaying: Boolean,
    expandedForVideo: Boolean,
    opacity: () -> Float,
    windowPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    KineticMediaBackgroundLayer(
        background = background,
        playerEngine = playerEngine,
        isCurrentItem = isCurrentItem,
        isPlaying = isPlaying,
        expandedForVideo = expandedForVideo,
        modifier = modifier.landscapeKineticMask(
            windowPadding = windowPadding,
            blendMode = BlendMode.SrcOver,
            opacity = opacity,
        ),
    )
}

@Composable
internal fun LandscapeKineticShapes(
    artworkKey: String,
    active: Boolean,
    shaderMode: Boolean,
    opacity: () -> Float,
    windowPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val blendMode = if (shaderMode) kineticShaderBlendMode(LocalIsDarkTheme.current) else BlendMode.SrcOver
    KineticShapesBackground(
        artworkKey = artworkKey,
        active = active,
        modifier = modifier.landscapeKineticMask(
            windowPadding = windowPadding,
            blendMode = blendMode,
            opacity = opacity,
        ),
    )
}

private fun Modifier.landscapeKineticMask(
    windowPadding: PaddingValues,
    blendMode: BlendMode,
    opacity: () -> Float,
): Modifier = this
    .graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        this.blendMode = blendMode
        alpha = opacity()
    }
    .drawWithCache {
        val edgeInset = 12.dp.toPx()
        val maxInset = size.height / 4f
        val top = maxOf(windowPadding.calculateTopPadding().toPx(), edgeInset)
            .coerceAtMost(maxInset)
        val bottom = size.height -
            maxOf(windowPadding.calculateBottomPadding().toPx(), edgeInset)
                .coerceAtMost(maxInset)
        val verticalFade = (112.dp.toPx() / (bottom - top).coerceAtLeast(1f))
            .coerceAtMost(0.5f)
        val verticalMask = Brush.verticalGradient(
            0f to Color.Transparent,
            verticalFade to Color.Black,
            (1f - verticalFade) to Color.Black,
            1f to Color.Transparent,
            startY = top,
            endY = bottom,
        )
        val start = size.width * 0.085f
        val end = size.width * 0.55f
        val rtl = layoutDirection == LayoutDirection.Rtl
        val horizontalMask = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, Color.Black),
            startX = if (rtl) size.width - start else start,
            endX = if (rtl) size.width - end else end,
        )
        onDrawWithContent {
            drawContent()
            drawRect(verticalMask, blendMode = BlendMode.DstIn)
            drawRect(horizontalMask, blendMode = BlendMode.DstIn)
        }
    }

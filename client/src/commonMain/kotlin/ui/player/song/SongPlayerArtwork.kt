package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerSheet
import dev.brahmkshatriya.echo.app.ui.player.artwork.MAX_PLAYER_ARTWORK_SIZE
import dev.brahmkshatriya.echo.app.ui.player.artwork.PlayerArtwork
import kotlin.math.abs
import kotlin.math.roundToInt

/** The hero publishes these together during measurement, including on prefetched song pages. */
internal data class SongArtworkHeroGeometry(
    val cover: Rect,
    val chromeExpanded: Rect,
    val chromeCollapsed: Rect,
    val desktopFocusOffsetY: Float = 0f,
)

/** Geometry only: there is no anchor registry or remembered artwork destination. */
@Stable
internal class SongPlayerArtworkGeometry {
    var hero by mutableStateOf<SongArtworkHeroGeometry?>(null)
    var miniPlayer by mutableStateOf<Rect?>(null)
    var chromeCollapseProgress by mutableStateOf<State<Float>?>(null)
    var desktopChromeProgress by mutableStateOf<State<Float>?>(null)
    var expandedArtworkBounds by mutableStateOf<(() -> Rect?)?>(null)
    var coverAnimating by mutableStateOf<(() -> Boolean)?>(null)

    fun coverWidthWithin(maxWidth: Int): Int =
        (hero?.cover?.width?.roundToInt() ?: maxWidth).coerceIn(0, maxWidth)

    fun artworkInMotion(): Boolean {
        val chromeProgress = chromeCollapseProgress?.value ?: 0f
        val desktopProgress = desktopChromeProgress?.value ?: 0f
        return chromeProgress in 0.001f..0.999f || desktopProgress in 0.001f..0.999f ||
            coverAnimating?.invoke() == true
    }

    fun desktopCoverOffsetY(): Float =
        (hero?.desktopFocusOffsetY ?: 0f) * (desktopChromeProgress?.value ?: 0f).coerceIn(0f, 1f)

    fun coverGhostAlpha(): Float {
        val cover = hero?.cover?.translate(Offset(0f, desktopCoverOffsetY())) ?: return 1f
        val artwork = expandedArtworkBounds?.invoke() ?: return 1f
        if (cover.width <= 0f || cover.height <= 0f) return 0f
        val width =
            (minOf(cover.right, artwork.right) - maxOf(cover.left, artwork.left)).coerceAtLeast(0f)
        val height =
            (minOf(cover.bottom, artwork.bottom) - maxOf(cover.top, artwork.top)).coerceAtLeast(0f)
        return 1f - (width * height / (cover.width * cover.height)).coerceIn(0f, 1f)
    }
}

internal val LocalSongPlayerArtwork = staticCompositionLocalOf<SongPlayerArtworkGeometry?> { null }
internal val DesktopCoverBottomPadding = 12.dp

/** One layout calculation supplies both the main image and its predictive-back placeholder. */
internal fun Density.songCoverBounds(
    width: Int,
    maxHeight: Int,
    availableHeight: Float,
    sizeLimitPx: Int = Int.MAX_VALUE,
    desktop: Boolean = false,
): Rect {
    val horizontalPadding = SONG_COVER_HORIZONTAL_PADDING.dp.roundToPx()
    val topPadding = (if (desktop) 6.dp else SONG_COVER_VERTICAL_PADDING.dp).roundToPx()
    val bottomPadding = if (desktop) DesktopCoverBottomPadding.roundToPx() else topPadding
    val verticalPadding = topPadding + bottomPadding
    val maximum = minOf(
        (if (desktop) MAX_DESKTOP_SONG_COVER_SIZE else MAX_PLAYER_ARTWORK_SIZE).dp.roundToPx(),
        (width - horizontalPadding * 2).coerceAtLeast(0),
        (maxHeight - verticalPadding).coerceAtLeast(0),
        sizeLimitPx,
    ).toFloat()
    val size = (availableHeight - verticalPadding).coerceIn(0f, maximum)
    val remainingHeight = availableHeight - size
    return Rect(
        Offset(
            (width - size) / 2f,
            (remainingHeight / 2f).coerceAtMost(remainingHeight - bottomPadding)
                .coerceAtLeast(topPadding.toFloat()),
        ),
        Size(size, size),
    )
}

@Composable
internal fun SongPlayerArtwork(
    geometry: SongPlayerArtworkGeometry,
    compact: Boolean,
    coverAvailable: Boolean,
    shareMiniPlayer: Boolean,
    heroAtTop: () -> Boolean,
    heroOrigin: () -> Offset,
    chromeTranslation: () -> Float,
    description: String,
    expandedAlpha: () -> Float,
    onClick: () -> Unit,
    desktop: Boolean = false,
    passThroughCover: Boolean = false,
) {
    val sheet = LocalPlayerSheet.current
    val coverMaxSize = (if (desktop) MAX_DESKTOP_SONG_COVER_SIZE else MAX_PLAYER_ARTWORK_SIZE).dp
    val baseSizePx = with(LocalDensity.current) { coverMaxSize.toPx() }
    val maxRadiusPx = with(LocalDensity.current) { 8.dp.toPx() }
    val currentHeroAtTop by rememberUpdatedState(heroAtTop)
    val currentHeroOrigin by rememberUpdatedState(heroOrigin)
    val currentChromeTranslation by rememberUpdatedState(chromeTranslation)
    val animatePage by remember(sheet, coverAvailable) {
        derivedStateOf {
            coverAvailable && currentHeroAtTop() && (sheet?.progressState?.value ?: 1f) > 0.9f
        }
    }
    // The only page transition is Cover <-> Chrome. New songs start at their current page.
    // Layout/chrome movement updates the endpoints directly, without starting another animation.
    val positionProgress = animateFloatAsState(
        if (compact) 1f else 0f,
        if (animatePage) motionScheme.defaultSpatialSpec() else snap(),
        visibilityThreshold = 0.0005f,
        label = "Artwork cover/chrome position",
    )
    val sizeProgress = animateFloatAsState(
        if (compact) 1f else 0f,
        if (animatePage) motionScheme.defaultEffectsSpec() else snap(),
        visibilityThreshold = 0.0005f,
        label = "Artwork cover/chrome size",
    )
    val expandedFrame = remember(geometry, positionProgress, sizeProgress) {
        {
            geometry.hero?.let { hero ->
                val chrome = lerp(
                    hero.chromeExpanded, hero.chromeCollapsed,
                    (geometry.chromeCollapseProgress?.value ?: 0f).coerceIn(0f, 1f),
                ).translate(Offset(0f, currentChromeTranslation()))
                val coverCenter = hero.cover.center + Offset(0f, geometry.desktopCoverOffsetY())
                val center = lerp(coverCenter, chrome.center, positionProgress.value)
                val size = lerp(hero.cover.size, chrome.size, sizeProgress.value.coerceIn(0f, 1f))
                Rect(center - Offset(size.width / 2f, size.height / 2f), size)
            }
        }
    }
    val coverTarget = if (compact) 1f else 0f
    val coverAnimating = remember(positionProgress, sizeProgress, coverTarget) {
        {
            abs(positionProgress.value - coverTarget) > 0.001f ||
                    abs(sizeProgress.value - coverTarget) > 0.001f
        }
    }
    DisposableEffect(geometry, expandedFrame, coverAnimating) {
        geometry.expandedArtworkBounds = expandedFrame
        geometry.coverAnimating = coverAnimating
        onDispose {
            geometry.expandedArtworkBounds = null
            geometry.coverAnimating = null
        }
    }
    val frame = remember(geometry, sheet, expandedFrame, shareMiniPlayer) {
        {
            val expansion = sheet?.currentExpansionProgress() ?: 1f
            val expanded = expandedFrame()?.translate(currentHeroOrigin())
            // The only sheet transition is MiniPlayer <-> Cover on the main cover page.
            // Missing expanded geometry never substitutes the mini-player at full expansion.
            if (shareMiniPlayer && expansion < 1f) {
                val mini = geometry.miniPlayer
                if (mini != null && expanded != null) lerp(mini, expanded, expansion)
                else if (expansion == 0f) mini else null
            } else expanded
        }
    }
    val interactive by remember(
        sheet,
        expandedAlpha,
        compact,
        coverAvailable,
        shareMiniPlayer,
        passThroughCover,
    ) {
        derivedStateOf {
            val expansion = sheet?.progressState?.value ?: 1f
            (shareMiniPlayer && expansion <= 0.1f) ||
                (expansion > 0.9f && expandedAlpha() > 0.5f && currentHeroAtTop() &&
                    (compact || (coverAvailable && !passThroughCover)))
        }
    }
    val clickModifier = if (interactive) Modifier.clickable {
        if (sheet != null && sheet.progressState.value <= 0.9f) sheet.expand() else onClick()
    } else Modifier
    val radius = remember(frame, maxRadiusPx) {
        { minOf(maxRadiusPx, (frame()?.width ?: baseSizePx) / 12f).coerceAtLeast(0f) }
    }
    PlayerArtwork(
        contentDescription = description,
        outlineWidth = 0.5.dp,
        outlineRadius = 8.dp,
        outlineScale = { ((frame()?.width ?: 1f) / baseSizePx).coerceAtLeast(0.001f) },
        outlineRadiusPx = radius,
        modifier = Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
            .requiredSize(coverMaxSize).graphicsLayer {
                val rect = frame()
                if (rect == null || rect.width <= 0f || rect.height <= 0f) alpha = 0f
                else {
                    val expansion = sheet?.currentExpansionProgress() ?: 1f
                    val heroAlpha = expandedAlpha()
                    alpha = when {
                        !compact && !coverAvailable -> 0f
                        shareMiniPlayer -> 1f - (1f - heroAlpha) * expansion
                        else -> heroAlpha * expansion
                    }
                    translationX = rect.left
                    translationY = rect.top
                    scaleX = rect.width / size.width.coerceAtLeast(1f)
                    scaleY = rect.height / size.height.coerceAtLeast(1f)
                    transformOrigin = TransformOrigin(0f, 0f)
                    clip = true
                    shape = RoundedCornerShape((radius() / scaleX.coerceAtLeast(0.001f)).toDp())
                }
            }.then(clickModifier),
    )
}

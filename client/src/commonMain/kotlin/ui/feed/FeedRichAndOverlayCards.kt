package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.PlayingBarsBadge
import dev.brahmkshatriya.echo.app.ui.components.outlinedGroupItemShape
import dev.brahmkshatriya.echo.app.ui.player.artwork.CoverOverlayScrim
import dev.brahmkshatriya.echo.app.ui.player.artwork.CoverStackSeed
import dev.brahmkshatriya.echo.app.ui.player.artwork.RichCardPalette
import dev.brahmkshatriya.echo.app.ui.player.artwork.coverOverlayScrim
import dev.brahmkshatriya.echo.app.ui.player.artwork.grayCoverOutline
import dev.brahmkshatriya.echo.app.ui.player.artwork.richCardPalette
import dev.brahmkshatriya.echo.app.ui.player.artwork.toCoverStackSeed
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.CardColor
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_artist
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_favorite
import echo.client.generated.resources.ic_favorite_filled
import echo.client.generated.resources.ic_more_horiz
import echo.client.generated.resources.ic_play_arrow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt

private val CardCornerShape = RoundedCornerShape(12.dp)
private val RichCardOuterRadius: Dp = 24.dp
private val RichCardPadding: Dp = 12.dp
private val CardedListHorizontalPadding: Dp = 12.dp
private val CardedListPageGap: Dp = 8.dp
private val CardedListTrackGap: Dp = 2.dp
private val CardedListTrackRadius: Dp = 16.dp
private val RichCardShape: RoundedCornerShape = RoundedCornerShape(RichCardOuterRadius)
private val DurationBadgeShape = RoundedCornerShape(6.dp)
private val DefaultScrimColor = Color(0xFF16161C)
private const val CARDED_LIST_ROWS_PER_COLUMN = 4
private const val MAX_CARDED_LIST_CACHE_ENTRIES = 64

private data class CardedListTrackState(
    val tracks: List<Track> = emptyList(),
    val nextCursor: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val loadedInitial: Boolean = false,
)

private val CardedListTracksCache = LinkedHashMap<String, CardedListTrackState>()

private fun putCardedListCache(key: String, state: CardedListTrackState) {
    if (CardedListTracksCache.size >= MAX_CARDED_LIST_CACHE_ENTRIES && key !in CardedListTracksCache) {
        val oldest = CardedListTracksCache.keys.firstOrNull()
        if (oldest != null) CardedListTracksCache.remove(oldest)
    }
    CardedListTracksCache[key] = state
}

@Composable
internal fun rememberCoverOverlayScrim(
    source: ImageSource?,
    extensionPackageId: String?,
): Pair<Any?, CoverOverlayScrim> {
    val [extractKey, extractedSeed] = rememberExtractedCoverSeed(
        source = source,
        extensionPackageId = extensionPackageId,
        topFraction = null,
    )
    val target = remember(extractedSeed) {
        extractedSeed?.coverOverlayScrim() ?: CoverOverlayScrim(
            scrimColor = DefaultScrimColor,
            contentColor = Color.White,
            secondaryContentColor = Color.White.copy(alpha = 0.82f),
        )
    }
    val animate = remember(extractKey) { extractKey != null && extractedSeed == null }
    val scrimColor = if (animate) {
        animateColorAsState(
            targetValue = target.scrimColor,
            animationSpec = motionScheme.defaultEffectsSpec(),
            label = "CoverScrimColor",
        ).value
    } else {
        target.scrimColor
    }
    return extractKey to target.copy(scrimColor = scrimColor)
}

@Composable
private fun rememberRichCardPalette(
    source: ImageSource?,
    tint: CardColor,
    extensionPackageId: String?,
    topFraction: Float? = null,
): Pair<Any?, RichCardPalette?> {
    val surfaceColor = LocalSurfaceColor.current
    val isDark = surfaceColor.luminance() < 0.5f
    val [extractKey, extractedSeed] = if (source != null && tint is CardColor.Auto) {
        rememberExtractedCoverSeed(
            source = source,
            extensionPackageId = extensionPackageId,
            topFraction = topFraction,
        )
    } else {
        null to null
    }
    val resolvedSeed: CoverStackSeed? = remember(tint, extractedSeed) {
        when (tint) {
            CardColor.None -> null
            CardColor.Auto -> extractedSeed
            is CardColor.Custom -> parseHexColorOrNull(tint.hex)?.toCoverStackSeed()
        }
    }
    if (resolvedSeed == null) {
        return extractKey to null
    }
    val target = remember(resolvedSeed, isDark) {
        resolvedSeed.richCardPalette(dark = isDark, subtle = false)
    }
    val animate = remember(extractKey) { extractKey != null && extractedSeed == null }
    val containerColor = if (animate) {
        animateColorAsState(
            targetValue = target.containerColor,
            animationSpec = motionScheme.defaultEffectsSpec(),
            label = "RichCardContainer",
        ).value
    } else {
        target.containerColor
    }
    val innerSurfaceColor = if (animate) {
        animateColorAsState(
            targetValue = target.innerSurfaceColor,
            animationSpec = motionScheme.defaultEffectsSpec(),
            label = "RichCardInner",
        ).value
    } else {
        target.innerSurfaceColor
    }
    val contentColor = if (animate) {
        animateColorAsState(
            targetValue = target.contentColor,
            animationSpec = motionScheme.defaultEffectsSpec(),
            label = "RichCardContent",
        ).value
    } else {
        target.contentColor
    }
    return extractKey to target.copy(
        containerColor = containerColor,
        innerSurfaceColor = innerSurfaceColor,
        contentColor = contentColor,
        secondaryContentColor = contentColor.copy(alpha = 0.78f),
    )
}

internal fun coverBottomScrimBrush(scrimColor: Color): Brush = Brush.verticalGradient(
    0.0f to Color.Transparent,
    0.38f to scrimColor.copy(alpha = 0.56f),
    0.76f to scrimColor.copy(alpha = 0.88f),
    1.0f to scrimColor.copy(alpha = 0.96f),
)

/**
 * Full-bleed `1:1` cover tile with cover-derived bottom gradient scrim and overlaid title
 * (e.g. YouTube Music Speed dial). Clicking directly starts playback; long-press opens the more menu.
 */
@Composable
internal fun MediaTileCard(
    card: FeedItem.Media,
    extensionPackageId: String?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
) {
    val item = card.item
    val haptic = LocalHapticFeedback.current
    val [extractKey, scrim] = rememberCoverOverlayScrim(item.cover, extensionPackageId)
    val resolvedRank = card.rank ?: number

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(MediaCoverShape)
            .grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, MediaCoverCornerRadius)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMoreClick()
                },
            ),
    ) {
        EchoImageSource(
            source = item.cover,
            contentDescription = item.title,
            modifier = Modifier.fillMaxSize(),
            extensionPackageId = extensionPackageId,
            contentScale = ContentScale.Crop,
            fallbackIcon = mediaTypeIcon(item),
            extractColorKey = extractKey,
            extractTopFraction = null,
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.54f)
                .background(coverBottomScrimBrush(scrim.scrimColor)),
        )
        if (resolvedRank != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(DurationBadgeShape)
                    .background(scrim.scrimColor.copy(alpha = 0.72f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = resolvedRank.toString(),
                    style = typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = scrim.contentColor,
                    maxLines = 1,
                )
            }
        }
        if (isPlaying) {
            PlayingBarsBadge(
                animating = true,
                badgeSize = 28.dp,
                barWidth = 2.dp,
                barSpacing = 2.dp,
                minHeight = 8.dp,
                maxHeight = 14.dp,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Text(
            text = item.title,
            style = typography.labelMedium.copy(
                fontWeight = FontWeight.SemiBold,
                shadow = Shadow(
                    color = scrim.scrimColor.copy(alpha = 0.65f),
                    offset = Offset(0f, 1f),
                    blurRadius = 4f,
                ),
            ),
            color = scrim.contentColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

/**
 * Full-bleed `3:4` tall card with cover-derived gradient scrim.
 * Displays either a giant top-left rank with centered footer (Top Artists) or left-aligned
 * eyebrow kicker + bold title + subtitle (Top Picks / Movies / Vertical Videos).
 */
@Composable
internal fun MediaPortraitCard(
    card: FeedItem.Media,
    extensionPackageId: String?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
) {
    val item = card.item
    val artwork = item.background ?: item.cover
    val haptic = LocalHapticFeedback.current
    val [extractKey, scrim] = rememberCoverOverlayScrim(artwork, extensionPackageId)
    val resolvedRank = card.rank ?: number
    val isRanked = resolvedRank != null
    val subtitle = remember(item) { formatMediaSubtitle(item) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .clip(CardCornerShape)
            .grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, 12.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMoreClick()
                },
            ),
    ) {
        EchoImageSource(
            source = artwork,
            contentDescription = item.title,
            modifier = Modifier.fillMaxSize(),
            extensionPackageId = extensionPackageId,
            contentScale = ContentScale.Crop,
            fallbackIcon = mediaTypeIcon(item),
            extractColorKey = extractKey,
            extractTopFraction = null,
        )
        if (isRanked) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.32f)
                    .background(
                        Brush.verticalGradient(
                            0f to scrim.scrimColor.copy(alpha = 0.62f),
                            1f to Color.Transparent,
                        ),
                    ),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.58f)
                .background(coverBottomScrimBrush(scrim.scrimColor)),
        )
        if (isRanked) {
            Text(
                text = resolvedRank.toString(),
                style = typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 30.sp,
                    fontFeatureSettings = "tnum",
                    shadow = Shadow(
                        color = scrim.scrimColor.copy(alpha = 0.7f),
                        offset = Offset(0f, 2f),
                        blurRadius = 6f,
                    ),
                ),
                color = scrim.contentColor,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        if (isPlaying) {
            PlayingBarsBadge(
                animating = true,
                badgeSize = 28.dp,
                barWidth = 2.dp,
                barSpacing = 2.dp,
                minHeight = 8.dp,
                maxHeight = 16.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalAlignment = if (isRanked) Alignment.CenterHorizontally else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (!card.kicker.isNullOrBlank()) {
                Text(
                    text = card.kicker.orEmpty(),
                    style = typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = scrim.secondaryContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (isRanked) TextAlign.Center else TextAlign.Start,
                )
            }
            Text(
                text = item.title,
                style = typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    shadow = Shadow(
                        color = scrim.scrimColor.copy(alpha = 0.65f),
                        offset = Offset(0f, 1f),
                        blurRadius = 4f,
                    ),
                ),
                color = scrim.contentColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (isRanked) TextAlign.Center else TextAlign.Start,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = scrim.secondaryContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (isRanked) TextAlign.Center else TextAlign.Start,
                )
            }
        }
    }
}

internal data class WideCreatorAvatarScope(
    val suppressAll: Boolean = false,
    val suppressedIds: Set<String> = emptySet(),
    val suppressedNames: Set<String> = emptySet(),
) {
    fun shouldHideAvatar(item: MediaItem, leadArtist: Artist?): Boolean {
        if (suppressAll) return true
        if (leadArtist != null) {
            if (leadArtist.id.isNotBlank() && leadArtist.id in suppressedIds) return true
            val artistName = leadArtist.name.trim().lowercase()
            if (artistName.isNotBlank() && artistName in suppressedNames) return true
        }
        val album = (item as? Track)?.album
        if (album != null) {
            if (album.id.isNotBlank() && album.id in suppressedIds) return true
            val albumTitle = album.title.trim().lowercase()
            if (albumTitle.isNotBlank() && albumTitle in suppressedNames) return true
        }
        return false
    }
}

internal val LocalWideCreatorAvatarScope = staticCompositionLocalOf { WideCreatorAvatarScope() }

/**
 * Native `16:9` media card for videos, video podcasts, and episodes, rendered directly on the
 * enclosing `MaterialGroup` surface with Echo's cover outline, duration badge, resume bar,
 * creator avatar, and a single standard full-size overflow button.
 *
 * When [horizontalLayout] is `true` (desktop `SectionLayout.Vertical`), renders as a clean
 * side-by-side row (`240dp` `16:9` thumb + details) so cards never stretch into billboards.
 */
@Composable
internal fun WideMediaCard(
    card: FeedItem.Media,
    extensionPackageId: String?,
    isPlaying: Boolean,
    actions: FeedActions,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    compact: Boolean = false,
    horizontalLayout: Boolean = false,
    showCreatorAvatar: Boolean = true,
    subtitleContext: LocalTransformSubtitleContext? = null,
) {
    val item = card.item
    val track = item as? Track
    val haptic = LocalHapticFeedback.current
    val resolvedRank = card.rank ?: number
    val avatarScope = LocalWideCreatorAvatarScope.current
    val leadArtist = remember(item) {
        when (item) {
            is Track -> item.artists.firstOrNull()
            is MediaList -> item.artists.firstOrNull()
            is Artist -> item
        }
    }
    val avatarCover = if (showCreatorAvatar && !avatarScope.shouldHideAvatar(item, leadArtist)) {
        leadArtist?.cover
    } else {
        null
    }
    val openArtist = leadArtist?.takeIf { it != item }?.let { artist ->
        { actions.onOpenMedia(artist) }
    }
    val subtitle = remember(item, track, subtitleContext) {
        formatWideCardSubtitle(item = item, track = track, subtitleContext = subtitleContext)
    }

    if (horizontalLayout) {
        WideHorizontalRowBody(
            card = card,
            track = track,
            resolvedRank = resolvedRank,
            isPlaying = isPlaying,
            leadArtist = leadArtist,
            avatarCover = avatarCover,
            subtitle = subtitle,
            extensionPackageId = extensionPackageId,
            onClick = onClick,
            onOpenArtist = openArtist,
            onMoreClick = onMoreClick,
            haptic = haptic,
            modifier = modifier,
        )
    } else {
        WideStackedBody(
            card = card,
            track = track,
            resolvedRank = resolvedRank,
            isPlaying = isPlaying,
            compact = compact,
            leadArtist = leadArtist,
            avatarCover = avatarCover,
            subtitle = subtitle,
            extensionPackageId = extensionPackageId,
            onClick = onClick,
            onOpenArtist = openArtist,
            onMoreClick = onMoreClick,
            haptic = haptic,
            modifier = modifier,
        )
    }
}

@Composable
private fun WideHorizontalRowBody(
    card: FeedItem.Media,
    track: Track?,
    resolvedRank: Int?,
    isPlaying: Boolean,
    leadArtist: Artist?,
    avatarCover: ImageSource?,
    subtitle: String?,
    extensionPackageId: String?,
    onClick: () -> Unit,
    onOpenArtist: (() -> Unit)?,
    onMoreClick: () -> Unit,
    haptic: HapticFeedback,
    modifier: Modifier = Modifier,
) {
    val item = card.item
    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMoreClick()
                },
            )
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WideMediaThumbnail(
            item = item,
            track = track,
            rank = resolvedRank,
            isPlaying = isPlaying,
            extensionPackageId = extensionPackageId,
            modifier = Modifier
                .width(220.dp)
                .aspectRatio(16f / 9f)
                .clip(MediaCoverShape)
                .grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, MediaCoverCornerRadius),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!card.kicker.isNullOrBlank()) {
                Text(
                    text = card.kicker.orEmpty(),
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = item.title,
                style = typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = if (isPlaying) colorScheme.primary else colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (avatarCover != null || !subtitle.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (avatarCover != null) {
                        WideCreatorAvatar(
                            avatarCover = avatarCover,
                            contentDescription = leadArtist?.name,
                            size = 24.dp,
                            extensionPackageId = extensionPackageId,
                            onOpenArtist = onOpenArtist,
                        )
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (!item.description.isNullOrBlank()) {
                Text(
                    text = item.description.orEmpty(),
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = onMoreClick,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_more_horiz),
                contentDescription = "More options for ${item.title}",
                tint = colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WideStackedBody(
    card: FeedItem.Media,
    track: Track?,
    resolvedRank: Int?,
    isPlaying: Boolean,
    compact: Boolean,
    leadArtist: Artist?,
    avatarCover: ImageSource?,
    subtitle: String?,
    extensionPackageId: String?,
    onClick: () -> Unit,
    onOpenArtist: (() -> Unit)?,
    onMoreClick: () -> Unit,
    haptic: HapticFeedback,
    modifier: Modifier = Modifier,
) {
    val item = card.item
    val containerModifier = if (compact) {
        modifier
            .fillMaxWidth()
            .clip(CardCornerShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMoreClick()
                },
            )
            .padding(4.dp)
    } else {
        modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMoreClick()
                },
            )
            .padding(top = 12.dp, bottom = 8.dp)
    }
    Column(modifier = containerModifier) {
        WideMediaThumbnail(
            item = item,
            track = track,
            rank = resolvedRank,
            isPlaying = isPlaying,
            extensionPackageId = extensionPackageId,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (compact) Modifier else Modifier.padding(horizontal = 12.dp))
                .aspectRatio(16f / 9f)
                .clip(MediaCoverShape)
                .grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, MediaCoverCornerRadius),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (compact) 2.dp else 12.dp,
                    end = if (compact) 0.dp else 4.dp,
                    top = if (compact) 8.dp else 10.dp,
                ),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
        ) {
            if (avatarCover != null) {
                WideCreatorAvatar(
                    avatarCover = avatarCover,
                    contentDescription = leadArtist?.name,
                    size = if (compact) 36.dp else 40.dp,
                    extensionPackageId = extensionPackageId,
                    onOpenArtist = onOpenArtist,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!card.kicker.isNullOrBlank()) {
                    Text(
                        text = card.kicker.orEmpty(),
                        style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = item.title,
                    style = if (compact) {
                        typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                    } else {
                        typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
                    },
                    color = if (isPlaying) colorScheme.primary else colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = onMoreClick,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_more_horiz),
                    contentDescription = "More options for ${item.title}",
                    tint = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun WideCreatorAvatar(
    avatarCover: ImageSource?,
    contentDescription: String?,
    size: Dp,
    extensionPackageId: String?,
    onOpenArtist: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val avatarClick = if (onOpenArtist != null) {
        Modifier.combinedClickable(onClick = onOpenArtist)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .circleCoverOutline(Color.Gray, MediaCoverOutlineWidth)
            .then(avatarClick),
    ) {
        EchoImageSource(
            source = avatarCover,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            extensionPackageId = extensionPackageId,
            contentScale = ContentScale.Crop,
            fallbackIcon = Res.drawable.ic_artist,
        )
    }
}

@Composable
private fun WideMediaThumbnail(
    item: MediaItem,
    track: Track?,
    rank: Int?,
    isPlaying: Boolean,
    extensionPackageId: String?,
    modifier: Modifier = Modifier,
) {
    val durationLabel = remember(item, track) {
        val ms = track?.durationMs ?: (item as? MediaList)?.durationMs
        formatDurationMs(ms)
    }
    val playedFraction = remember(track?.playedDurationMs, track?.durationMs) {
        track?.let(::trackPlayedProgressFraction)
    }
    Box(modifier = modifier) {
        EchoImageSource(
            source = item.cover,
            contentDescription = item.title,
            modifier = Modifier.fillMaxSize(),
            extensionPackageId = extensionPackageId,
            contentScale = ContentScale.Fit,
            fallbackIcon = mediaTypeIcon(item),
        )
        if (rank != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(DurationBadgeShape)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "#$rank",
                    style = typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                )
            }
        }
        if (durationLabel != null && !isPlaying) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = if (playedFraction != null) 10.dp else 8.dp)
                    .clip(DurationBadgeShape)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = durationLabel,
                    style = typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                )
            }
        }
        if (isPlaying) {
            PlayingBarsBadge(
                animating = true,
                badgeSize = 32.dp,
                barWidth = 4.dp,
                barSpacing = 2.dp,
                minHeight = 8.dp,
                maxHeight = 16.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
            )
        }
        if (playedFraction != null) {
            TrackCoverProgressBar(
                progress = playedFraction,
                height = 4.dp,
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
}

private fun formatWideCardSubtitle(
    item: MediaItem,
    track: Track?,
    subtitleContext: LocalTransformSubtitleContext?,
): String? {
    val base = formatMediaSubtitle(item, omitDuration = true, subtitleContext = subtitleContext)
    val plays = track?.plays?.takeIf { it > 0L }
    if (plays != null && base != null && !base.contains("view", ignoreCase = true) && !base.contains("play", ignoreCase = true)) {
        return "$base · ${formatCompactCount(plays)}"
    }
    return base ?: plays?.let(::formatCompactCount)
}

/**
 * Spotlight card matching Echo's Material 3 Expressive surface style, supporting:
 * 1. Editorial blurb / Audiobook / Audio Podcast card (`description` + resume bar + Play/Preview).
 * 2. Carded [MediaList] (`Album` / `Playlist` / `Radio`) with ALL tracks accessible via horizontally
 *    paged 4-row columns (1 col/page on phone, 2 cols/page on desktop, lazy-loadable via `loadTracks = true`).
 */
@Composable
internal fun RichMediaCard(
    card: FeedItem.Media,
    extensionId: String,
    extensionPackageId: String?,
    session: PlayerSession,
    isPlaying: Boolean,
    actions: FeedActions,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    numberedTracks: Boolean = true,
    inCarousel: Boolean = false,
) {
    val item = card.item
    val mediaList = item as? MediaList
    val track = item as? Track
    val cardedMediaList = mediaList?.takeIf { card.isCardedList }
    val isCardedList = cardedMediaList != null
    val isBook = (item as? Album)?.let { it.type == Album.Type.Audiobook || it.type == Album.Type.Book } == true
    val showCoverStack = item is MediaList && !isBook
    val haptic = LocalHapticFeedback.current
    val [extractKey, tintedPalette] = rememberRichCardPalette(
        source = item.cover,
        tint = card.tint,
        extensionPackageId = extensionPackageId,
        topFraction = if (showCoverStack) LIST_COVER_TOP_EXTRACT_FRACTION else null,
    )
    val resolvedRank = card.rank ?: number
    val subtitle = remember(item) { formatMediaSubtitle(item) }
    val normalizedDescription = remember(item.description) {
        item.description
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.joinToString("\n")
            ?.takeIf { it.isNotBlank() }
    }
    val podcastProgress = remember(track) { track?.let(::richTrackProgress) }

    val contentColor = tintedPalette?.contentColor ?: colorScheme.onSurface
    val secondaryContentColor = tintedPalette?.secondaryContentColor ?: colorScheme.onSurfaceVariant
    val pageSurfaceColor = tintedPalette?.innerSurfaceColor ?: colorScheme.surfaceContainer

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RichCardShape),
        shape = RichCardShape,
        color = tintedPalette?.containerColor ?: colorScheme.surfaceContainerHigh,
        contentColor = contentColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onMoreClick()
                    },
                )
                .padding(top = RichCardPadding, bottom = 8.dp),
        ) {
            RichCardHeaderRow(
                card = card,
                subtitle = subtitle,
                resolvedRank = resolvedRank,
                showCoverStack = showCoverStack,
                isPlaying = isPlaying,
                extensionPackageId = extensionPackageId,
                extractKey = extractKey,
                contentColor = contentColor,
                secondaryContentColor = secondaryContentColor,
                onMoreClick = onMoreClick,
            )

            if (normalizedDescription != null && !isCardedList) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = normalizedDescription,
                    style = typography.bodySmall.copy(lineHeight = 18.sp),
                    color = contentColor.copy(alpha = 0.88f),
                    minLines = if (inCarousel) 3 else 1,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = RichCardPadding),
                )
            }

            if (podcastProgress != null) {
                Spacer(Modifier.height(12.dp))
                RichCardProgressRow(
                    progress = podcastProgress,
                    trackBgColor = contentColor.copy(alpha = 0.20f),
                    fillColor = tintedPalette?.contentColor ?: colorScheme.primary,
                    secondaryContentColor = secondaryContentColor,
                    modifier = Modifier.padding(horizontal = RichCardPadding),
                )
            }

            if (cardedMediaList != null) {
                CardedListPagedTracks(
                    mediaList = cardedMediaList,
                    preloadedTracks = card.tracks,
                    loadTracks = card.loadTracks,
                    numbered = numberedTracks,
                    extensionId = extensionId,
                    session = session,
                    tintedPalette = tintedPalette,
                    contentColor = contentColor,
                    secondaryContentColor = secondaryContentColor,
                    pageSurfaceColor = pageSurfaceColor,
                    actions = actions,
                    onPlayClick = { actions.onInlinePlay(item) },
                )
            } else {
                Spacer(Modifier.height(8.dp))
                RichCardFooterBar(
                    item = item,
                    hasResumeProgress = podcastProgress != null,
                    extensionId = extensionId,
                    session = session,
                    tintedPalette = tintedPalette,
                    contentColor = contentColor,
                    secondaryContentColor = secondaryContentColor,
                    onPrimaryClick = { if (item is Track) onClick() else actions.onInlinePlay(item) },
                )
            }
        }
    }
}

@Composable
private fun RichCardHeaderRow(
    card: FeedItem.Media,
    subtitle: String?,
    resolvedRank: Int?,
    showCoverStack: Boolean,
    isPlaying: Boolean,
    extensionPackageId: String?,
    extractKey: Any?,
    contentColor: Color,
    secondaryContentColor: Color,
    onMoreClick: () -> Unit,
) {
    val item = card.item
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = RichCardPadding, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MediaCover(
            item = item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            showListStack = showCoverStack,
            compact = true,
            extractColorKey = if (showCoverStack) null else extractKey,
            modifier = Modifier.width(64.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (!card.kicker.isNullOrBlank()) {
                Text(
                    text = card.kicker.orEmpty(),
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = secondaryContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            MediaItemTitleText(
                item = item,
                prefix = resolvedRank?.let { "$it. " },
                style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (isPlaying) colorScheme.primary else contentColor,
                maxLines = 2,
                iconAtStart = true,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = secondaryContentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = onMoreClick,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_more_horiz),
                contentDescription = "More options for ${item.title}",
                tint = secondaryContentColor,
            )
        }
    }
}

@Composable
private fun RichCardProgressRow(
    progress: Pair<Float, String>,
    trackBgColor: Color,
    fillColor: Color,
    secondaryContentColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(4.dp)
                .clip(CircleShape)
                .background(trackBgColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.first.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(fillColor),
            )
        }
        Text(
            text = progress.second,
            style = typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = secondaryContentColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun RichCardFooterBar(
    item: MediaItem,
    hasResumeProgress: Boolean,
    extensionId: String,
    session: PlayerSession,
    tintedPalette: RichCardPalette?,
    contentColor: Color,
    secondaryContentColor: Color,
    onPrimaryClick: () -> Unit,
) {
    val extensionComponent = LocalExtensionComponent.current
    val caps = extensionComponent.get(extensionId)?.handle?.capabilities
    val quickAction = remember(item.actions, caps) {
        if (caps == null) return@remember null
        when {
            ItemAction.Save in item.actions && Capability.Save in caps -> ItemAction.Save
            ItemAction.Like in item.actions && Capability.Like in caps -> ItemAction.Like
            else -> null
        }
    }
    val primaryLabel = when {
        hasResumeProgress -> "Resume"
        item is Album && (item.type == Album.Type.Audiobook || item.type == Album.Type.Book) -> "Preview"
        else -> "Play"
    }
    val playColors = if (tintedPalette != null) {
        ButtonDefaults.buttonColors(
            containerColor = tintedPalette.pillContainerColor,
            contentColor = tintedPalette.pillContentColor,
        )
    } else {
        ButtonDefaults.buttonColors()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = RichCardPadding,
                end = if (quickAction != null) 8.dp else RichCardPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Button(
            onClick = onPrimaryClick,
            shapes = ButtonDefaults.shapes(),
            colors = playColors,
            contentPadding = PaddingValues(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_play_arrow),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(text = primaryLabel, maxLines = 1)
        }
        if (quickAction != null) {
            RichCardQuickSaveOrLikeButton(
                item = item,
                action = quickAction,
                extensionId = extensionId,
                session = session,
                tintedPalette = tintedPalette,
                contentColor = contentColor,
                secondaryContentColor = secondaryContentColor,
            )
        }
    }
}

@Composable
private fun RichCardQuickSaveOrLikeButton(
    item: MediaItem,
    action: ItemAction,
    extensionId: String,
    session: PlayerSession,
    tintedPalette: RichCardPalette?,
    contentColor: Color,
    secondaryContentColor: Color,
) {
    val extensionComponent = LocalExtensionComponent.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val handle = extensionComponent.get(extensionId)?.handle ?: return

    val trackId = (item as? Track)?.id
    val likedFromSession = trackId != null && session.isFavouriteMedia("$extensionId:$trackId")
    var localLiked by remember(extensionId, item.id) { mutableStateOf<Boolean?>(null) }
    var localSaved by remember(extensionId, item.id) { mutableStateOf(false) }
    val pending = remember(extensionId, item.id) { mutableStateMapOf<ItemAction, Boolean>() }

    val isLiked = localLiked ?: likedFromSession
    val active = if (action == ItemAction.Save) localSaved else isLiked
    val icon = when (action) {
        ItemAction.Save -> if (active) Res.drawable.ic_check else Res.drawable.ic_add
        else -> if (active) Res.drawable.ic_favorite_filled else Res.drawable.ic_favorite
    }
    val description = when (action) {
        ItemAction.Save -> if (active) "Remove from library" else "Save"
        else -> if (active) "Unlike" else "Like"
    }
    val onActionClick: () -> Unit = {
        if (pending[action] != true) {
            pending[action] = true
            scope.launch {
                try {
                    if (action == ItemAction.Save) {
                        val next = !localSaved
                        extensionComponent.runDetached { handle.setSaved(item, next) }
                        localSaved = next
                    } else {
                        val next = !isLiked
                        extensionComponent.runDetached { handle.setLiked(item, next) }
                        localLiked = next
                        if (trackId != null) session.setFavouriteLocal("$extensionId:$trackId", next)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    snackbarHostState?.currentSnackbarData?.dismiss()
                    snackbarHostState?.showSnackbar(t.message ?: "Action failed")
                } finally {
                    pending[action] = false
                }
            }
        }
    }

    if (action == ItemAction.Save) {
        val tonalColors = if (tintedPalette != null) {
            IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = tintedPalette.pillContainerColor,
                contentColor = tintedPalette.pillContentColor,
            )
        } else {
            IconButtonDefaults.filledTonalIconButtonColors()
        }
        FilledTonalIconButton(
            onClick = onActionClick,
            shapes = IconButtonDefaults.shapes(),
            colors = tonalColors,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = description,
            )
        }
    } else {
        IconButton(
            onClick = onActionClick,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = description,
                tint = if (active) contentColor else secondaryContentColor,
            )
        }
    }
}

private fun richTrackProgress(track: Track): Pair<Float, String>? {
    val fraction = trackPlayedProgressFraction(track) ?: return null
    val label = formatTrackProgressSummary(track) ?: return null
    return fraction to label
}

@Composable
private fun CardedListPagedTracks(
    mediaList: MediaList,
    preloadedTracks: List<Track>,
    loadTracks: Boolean,
    numbered: Boolean,
    extensionId: String,
    session: PlayerSession,
    tintedPalette: RichCardPalette?,
    contentColor: Color,
    secondaryContentColor: Color,
    pageSurfaceColor: Color,
    actions: FeedActions,
    onPlayClick: () -> Unit,
) {
    val extensionComponent = LocalExtensionComponent.current
    val cacheKey = remember(extensionId, mediaList.id, mediaList::class) {
        "$extensionId:${mediaList::class.simpleName}:${mediaList.id}"
    }
    var trackState by remember(cacheKey, preloadedTracks) {
        val initial = when {
            preloadedTracks.isNotEmpty() -> CardedListTrackState(
                tracks = preloadedTracks,
                loadedInitial = true,
            )
            else -> CardedListTracksCache[cacheKey] ?: CardedListTrackState()
        }
        mutableStateOf(initial)
    }

    LaunchedEffect(cacheKey, loadTracks, preloadedTracks.isEmpty()) {
        if (!loadTracks || preloadedTracks.isNotEmpty() || trackState.loadedInitial) return@LaunchedEffect
        val handle = extensionComponent.get(extensionId)?.handle ?: return@LaunchedEffect
        trackState = trackState.copy(isLoading = true)
        val page = runCatchingNonCancellation {
            when (mediaList) {
                is Album -> handle.loadAlbumTracks(mediaList, cursor = null)
                is Playlist -> handle.loadPlaylistTracks(mediaList, cursor = null)
                is Radio -> handle.loadRadioTracks(mediaList, cursor = null)
            }
        }.getOrNull()
        val updated = CardedListTrackState(
            tracks = page?.items.orEmpty(),
            nextCursor = page?.nextCursor,
            isLoading = false,
            loadedInitial = true,
        )
        putCardedListCache(cacheKey, updated)
        trackState = updated
    }

    val tracks = trackState.tracks
    if (trackState.isLoading && tracks.isEmpty()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CardedListHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(CardedListTrackGap),
            ) {
                repeat(CARDED_LIST_ROWS_PER_COLUMN) { rowIdx ->
                    val rowShape = outlinedGroupItemShape(
                        index = rowIdx,
                        count = CARDED_LIST_ROWS_PER_COLUMN,
                        outerRadius = CardedListTrackRadius,
                        gap = CardedListTrackGap,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .clip(rowShape)
                            .background(pageSurfaceColor),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            RichCardFooterBar(
                item = mediaList,
                hasResumeProgress = false,
                extensionId = extensionId,
                session = session,
                tintedPalette = tintedPalette,
                contentColor = contentColor,
                secondaryContentColor = secondaryContentColor,
                onPrimaryClick = onPlayClick,
            )
        }
        return
    }
    if (tracks.isEmpty()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(8.dp))
            RichCardFooterBar(
                item = mediaList,
                hasResumeProgress = false,
                extensionId = extensionId,
                session = session,
                tintedPalette = tintedPalette,
                contentColor = contentColor,
                secondaryContentColor = secondaryContentColor,
                onPrimaryClick = onPlayClick,
            )
        }
        return
    }

    val columns = remember(tracks) { tracks.chunked(CARDED_LIST_ROWS_PER_COLUMN) }
    if (columns.size == 1) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(12.dp))
            CardedListColumnRows(
                mediaList = mediaList,
                allTracks = tracks,
                colIdx = 0,
                colTracks = columns.first(),
                numbered = numbered,
                extensionId = extensionId,
                session = session,
                contentColor = contentColor,
                secondaryContentColor = secondaryContentColor,
                pageSurfaceColor = pageSurfaceColor,
                actions = actions,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CardedListHorizontalPadding),
            )
            Spacer(Modifier.height(8.dp))
            RichCardFooterBar(
                item = mediaList,
                hasResumeProgress = false,
                extensionId = extensionId,
                session = session,
                tintedPalette = tintedPalette,
                contentColor = contentColor,
                secondaryContentColor = secondaryContentColor,
                onPrimaryClick = onPlayClick,
            )
        }
        return
    }

    val listState = rememberFeedNestedLazyListState()
    val flingBehavior = rememberSnapFlingBehavior(
        lazyListState = listState,
        snapPosition = SnapPosition.Start,
    )
    val density = LocalDensity.current
    var containerWidthPx by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(listState, trackState.nextCursor, trackState.isLoadingMore) {
        val cursor = trackState.nextCursor ?: return@LaunchedEffect
        if (trackState.isLoadingMore) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 2
        }.distinctUntilChanged().collect { nearEnd ->
            if (!nearEnd || trackState.isLoadingMore || trackState.nextCursor == null) return@collect
            val handle = extensionComponent.get(extensionId)?.handle ?: return@collect
            trackState = trackState.copy(isLoadingMore = true)
            scope.launch {
                val nextPage = runCatchingNonCancellation {
                    when (mediaList) {
                        is Album -> handle.loadAlbumTracks(mediaList, cursor = cursor)
                        is Playlist -> handle.loadPlaylistTracks(mediaList, cursor = cursor)
                        is Radio -> handle.loadRadioTracks(mediaList, cursor = cursor)
                    }
                }.getOrNull()
                val merged = CardedListTrackState(
                    tracks = trackState.tracks + nextPage?.items.orEmpty(),
                    nextCursor = nextPage?.nextCursor,
                    isLoading = false,
                    isLoadingMore = false,
                    loadedInitial = true,
                )
                putCardedListCache(cacheKey, merged)
                trackState = merged
            }
        }
    }

    val colWidthDp by remember(density, columns.size) {
        derivedStateOf {
            val wPx = containerWidthPx
            if (wPx <= 0) {
                280.dp
            } else {
                val innerDp = (with(density) { wPx.toDp() } - CardedListHorizontalPadding * 2).coerceAtLeast(220.dp)
                if (innerDp >= 560.dp && columns.size >= 2) {
                    ((innerDp - CardedListPageGap) / 2f).coerceAtLeast(240.dp)
                } else {
                    innerDp
                }
            }
        }
    }

    val onRowWidthChanged: (Int) -> Unit = { width ->
        if (width > 0 && containerWidthPx != width) containerWidthPx = width
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(12.dp))
        HorizontalCarouselScrollContainer(
            listState = listState,
            scrollStepPx = { with(density) { (colWidthDp + CardedListPageGap).toPx() } },
        ) {
            LazyRow(
                state = listState,
                flingBehavior = flingBehavior,
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { onRowWidthChanged(it.width) },
                contentPadding = PaddingValues(horizontal = CardedListHorizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(CardedListPageGap),
            ) {
                itemsIndexed(
                    items = columns,
                    key = { idx, _ -> "${mediaList.id}:pg:$idx" },
                ) { colIdx, colTracks ->
                    CardedListColumnRows(
                        mediaList = mediaList,
                        allTracks = tracks,
                        colIdx = colIdx,
                        colTracks = colTracks,
                        numbered = numbered,
                        extensionId = extensionId,
                        session = session,
                        contentColor = contentColor,
                        secondaryContentColor = secondaryContentColor,
                        pageSurfaceColor = pageSurfaceColor,
                        actions = actions,
                        modifier = Modifier.width(colWidthDp),
                    )
                }
            }
        }

        val continuousPage by remember(listState, columns.size) {
            derivedStateOf {
                val info = listState.layoutInfo
                val firstItem = info.visibleItemsInfo.firstOrNull()
                val stepPx = ((firstItem?.size ?: 0) + info.mainAxisItemSpacing).coerceAtLeast(1)
                val fraction = (listState.firstVisibleItemScrollOffset.toFloat() / stepPx.toFloat())
                    .coerceIn(0f, 1f)
                (listState.firstVisibleItemIndex + fraction)
                    .coerceIn(0f, (columns.size - 1).coerceAtLeast(0).toFloat())
            }
        }
        val snappedPage = continuousPage.roundToInt().coerceIn(0, (columns.size - 1).coerceAtLeast(0))
        ExpressivePageIndicator(
            continuousPage = continuousPage,
            snappedPage = snappedPage,
            pageCount = columns.size,
            activeColor = tintedPalette?.pillContentColor ?: colorScheme.primary,
            inactiveColor = contentColor.copy(alpha = 0.28f),
            onSelectPage = { targetIdx ->
                scope.launch { listState.animateScrollToItem(targetIdx) }
            },
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 6.dp, bottom = 2.dp),
        )
        RichCardFooterBar(
            item = mediaList,
            hasResumeProgress = false,
            extensionId = extensionId,
            session = session,
            tintedPalette = tintedPalette,
            contentColor = contentColor,
            secondaryContentColor = secondaryContentColor,
            onPrimaryClick = onPlayClick,
        )
    }
}

@Composable
private fun CardedListColumnRows(
    mediaList: MediaList,
    allTracks: List<Track>,
    colIdx: Int,
    colTracks: List<Track>,
    numbered: Boolean,
    extensionId: String,
    session: PlayerSession,
    contentColor: Color,
    secondaryContentColor: Color,
    pageSurfaceColor: Color,
    actions: FeedActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(CardedListTrackGap),
    ) {
        colTracks.forEachIndexed { rowIdx, tr ->
            val trackIdx = colIdx * CARDED_LIST_ROWS_PER_COLUMN + rowIdx
            val rowShape = outlinedGroupItemShape(
                index = rowIdx,
                count = colTracks.size,
                outerRadius = CardedListTrackRadius,
                gap = CardedListTrackGap,
            )
            Surface(
                shape = rowShape,
                color = pageSurfaceColor,
                contentColor = contentColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(rowShape),
            ) {
                CardedListTrackRow(
                    track = tr,
                    number = if (numbered) trackIdx + 1 else null,
                    isPlaying = isItemCurrentlyPlaying(session, extensionId, tr),
                    contentColor = contentColor,
                    secondaryContentColor = secondaryContentColor,
                    onClick = {
                        actions.clickItem(
                            item = tr,
                            queueTracks = allTracks,
                            trackIndex = trackIdx,
                            queueTitle = mediaList.title,
                        )
                    },
                    onMoreClick = { actions.onItemMore(tr) },
                )
            }
        }
    }
}

@Composable
private fun ExpressivePageIndicator(
    continuousPage: Float,
    snappedPage: Int,
    pageCount: Int,
    activeColor: Color,
    inactiveColor: Color,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val maxVisibleDots = 5
    val windowStart = when {
        pageCount <= maxVisibleDots -> 0
        snappedPage <= 2 -> 0
        snappedPage >= pageCount - 3 -> pageCount - maxVisibleDots
        else -> snappedPage - 2
    }
    val visibleCount = minOf(pageCount, maxVisibleDots)
    val dpSpatialSpec = motionScheme.fastSpatialSpec<Dp>()

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (slot in 0 until visibleCount) {
            val pageIdx = windowStart + slot
            val distance = abs(continuousPage - pageIdx.toFloat())
            val focus = (1f - distance).coerceIn(0f, 1f)
            val isEdgeClipped = pageCount > maxVisibleDots && (
                (slot == 0 && windowStart > 0) ||
                    (slot == visibleCount - 1 && windowStart + visibleCount < pageCount)
                )
            val baseDot = if (isEdgeClipped) 4.dp else 6.dp
            val targetWidth = baseDot + (14.dp * focus)
            val animWidth by animateDpAsState(
                targetValue = targetWidth,
                animationSpec = dpSpatialSpec,
                label = "PagerDotWidth",
            )
            val animHeight by animateDpAsState(
                targetValue = baseDot,
                animationSpec = dpSpatialSpec,
                label = "PagerDotHeight",
            )
            val dotColor = lerp(inactiveColor, activeColor, focus)
            Box(
                modifier = Modifier
                    .height(14.dp)
                    .clickable(interactionSource = null, indication = null) {
                        onSelectPage(pageIdx)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = animWidth, height = animHeight)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
    }
}

@Composable
private fun CardedListTrackRow(
    track: Track,
    number: Int?,
    isPlaying: Boolean,
    contentColor: Color,
    secondaryContentColor: Color,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val duration = remember(track.durationMs) { formatDurationMs(track.durationMs) }
    val artistNames = remember(track.artists) {
        track.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMoreClick()
                },
            )
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (number != null) {
            Text(
                text = number.toString(),
                style = typography.bodyMedium.copy(
                    fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
                color = if (isPlaying) colorScheme.primary else secondaryContentColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (isPlaying) colorScheme.primary else contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (artistNames != null) {
                Text(
                    text = artistNames,
                    style = typography.bodySmall,
                    color = secondaryContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (duration != null) {
            Text(
                text = duration,
                style = typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = secondaryContentColor,
                maxLines = 1,
            )
        }
        IconButton(
            onClick = onMoreClick,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_more_horiz),
                contentDescription = "More options for ${track.title}",
                tint = secondaryContentColor,
            )
        }
    }
}

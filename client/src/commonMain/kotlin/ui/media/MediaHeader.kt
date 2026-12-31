package dev.brahmkshatriya.echo.app.ui.media

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import dev.brahmkshatriya.echo.app.ui.components.ExpandableMarkdownText
import dev.brahmkshatriya.echo.app.ui.components.MorphingProgressIconButton
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.components.TransparentIconButton
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.components.playbackTrackClover6Sided
import dev.brahmkshatriya.echo.app.ui.feed.formatCompactCount
import dev.brahmkshatriya.echo.app.ui.feed.formatDurationMs
import dev.brahmkshatriya.echo.app.ui.feed.formatPartialDate
import dev.brahmkshatriya.echo.app.ui.feed.isFollowerCountSubtitle
import dev.brahmkshatriya.echo.app.ui.feed.playabilityReason
import dev.brahmkshatriya.echo.app.ui.feed.trackCountUnitLabel
import dev.brahmkshatriya.echo.app.ui.player.artwork.LocalPlayerFavouriteAccent
import dev.brahmkshatriya.echo.app.ui.player.artwork.favouriteButtonPalette
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseGapWidth
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseReferenceSize
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseStrokeWidth
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Track
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_bookmark_filled
import echo.client.generated.resources.ic_bookmark_outline
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_favorite
import echo.client.generated.resources.ic_favorite_filled
import echo.client.generated.resources.ic_graphic_eq
import echo.client.generated.resources.ic_play_arrow
import echo.client.generated.resources.ic_sensors
import echo.client.generated.resources.ic_share
import echo.client.generated.resources.ic_visibility
import echo.client.generated.resources.ic_visibility_off
import org.jetbrains.compose.resources.DrawableResource

private val MediaInfoHorizontalPadding = 12.dp
private val MediaPlayCloverSize = 46.dp
private val MediaPolygonButtonSize = 46.dp
private val MediaPillMinHeight = 46.dp

private enum class MediaPrimaryActionKind {
    PlayClover,
    FollowPill,
    SavePill,
    LikePill,
    RadioPill,
}

internal fun hasMediaInfoContent(state: MediaUiState, fromPlayer: Boolean = false): Boolean {
    val item = state.item
    val hasMetadata = buildInfoPrimaryLine(item, state.followerCount) != null ||
        buildInfoSecondaryLine(item) != null ||
        !item.description.isNullOrBlank() ||
        (item is Track && item.playability != Playability.Playable)
    return hasMetadata || hasAnyMediaAction(state, fromPlayer = fromPlayer)
}

@Composable
internal fun MediaInfoSection(
    state: MediaUiState,
    isPlaying: Boolean,
    onPlayPrimary: () -> Unit,
    onToggleFollow: () -> Unit,
    onToggleSave: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleHide: () -> Unit,
    onStartRadio: () -> Unit,
    onShare: () -> Unit,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    fromPlayer: Boolean = false,
) {
    val item = state.item

    val primaryLine = remember(item, state.followerCount) {
        buildInfoPrimaryLine(item, state.followerCount)
    }
    val secondaryLine = remember(item) { buildInfoSecondaryLine(item) }
    val description = item.description?.trim()?.takeIf { it.isNotEmpty() }
    val playabilityNote = if (item is Track && item.playability != Playability.Playable) {
        playabilityReason(item.playability)
    } else {
        null
    }

    val hasActions = hasAnyMediaAction(state, fromPlayer = fromPlayer)
    val hasAnyMetadata = primaryLine != null ||
        secondaryLine != null ||
        description != null ||
        playabilityNote != null

    if (!hasAnyMetadata && !hasActions) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = MediaInfoHorizontalPadding,
                end = MediaInfoHorizontalPadding,
                top = if (fromPlayer) 12.dp else 4.dp,
                bottom = 12.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (hasAnyMetadata) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (primaryLine != null) {
                    Text(
                        text = primaryLine,
                        style = typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                    )
                }
                if (secondaryLine != null) {
                    Text(
                        text = secondaryLine,
                        style = typography.bodySmall,
                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    )
                }
                if (playabilityNote != null) {
                    PlayabilityWarningPill(reason = playabilityNote)
                }
                if (description != null) {
                    ExpandableMarkdownText(
                        markdown = description,
                        onLinkClick = onLinkClick,
                        resetKey = "${item::class.simpleName}:${item.id}",
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        if (hasActions) {
            MediaPlayerInspiredActionRow(
                state = state,
                isPlaying = isPlaying,
                fromPlayer = fromPlayer,
                onPlayPrimary = onPlayPrimary,
                onToggleFollow = onToggleFollow,
                onToggleSave = onToggleSave,
                onToggleLike = onToggleLike,
                onToggleHide = onToggleHide,
                onStartRadio = onStartRadio,
                onShare = onShare,
            )
        }
    }
}

private fun hasAnyMediaAction(state: MediaUiState, fromPlayer: Boolean = false): Boolean {
    val canPlayInline = when (val item = state.item) {
        is Track -> !fromPlayer && item.playability == Playability.Playable
        is MediaList -> !state.hasTracksSection
        is Artist -> false
    }
    val showLike = state.supportsLike && !fromPlayer
    return canPlayInline ||
        state.supportsFollow ||
        state.supportsSave ||
        showLike ||
        (state.supportsRadio && state.item !is Radio) ||
        state.supportsHide ||
        state.supportsShare
}

private fun resolvePrimaryMediaAction(state: MediaUiState, fromPlayer: Boolean = false): MediaPrimaryActionKind? {
    return when (val item = state.item) {
        is Track -> when {
            !fromPlayer && item.playability == Playability.Playable -> MediaPrimaryActionKind.PlayClover
            !fromPlayer && state.supportsLike -> MediaPrimaryActionKind.LikePill
            state.supportsSave -> MediaPrimaryActionKind.SavePill
            state.supportsRadio -> MediaPrimaryActionKind.RadioPill
            else -> null
        }
        is Artist -> when {
            state.supportsFollow -> MediaPrimaryActionKind.FollowPill
            state.supportsRadio -> MediaPrimaryActionKind.RadioPill
            state.supportsSave -> MediaPrimaryActionKind.SavePill
            state.supportsLike -> MediaPrimaryActionKind.LikePill
            else -> null
        }
        is MediaList -> when {
            !state.hasTracksSection -> MediaPrimaryActionKind.PlayClover
            state.supportsSave -> MediaPrimaryActionKind.SavePill
            state.supportsFollow -> MediaPrimaryActionKind.FollowPill
            state.supportsLike -> MediaPrimaryActionKind.LikePill
            state.supportsRadio && item !is Radio -> MediaPrimaryActionKind.RadioPill
            else -> null
        }
    }
}

@Composable
private fun MediaPlayerInspiredActionRow(
    state: MediaUiState,
    isPlaying: Boolean,
    fromPlayer: Boolean,
    onPlayPrimary: () -> Unit,
    onToggleFollow: () -> Unit,
    onToggleSave: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleHide: () -> Unit,
    onStartRadio: () -> Unit,
    onShare: () -> Unit,
) {
    val primary = resolvePrimaryMediaAction(state, fromPlayer = fromPlayer)
    val pending = state.pendingActions
    val surfaceColor = LocalSurfaceColor.current
    val resolvedSurface = if (surfaceColor != Color.Unspecified) surfaceColor else colorScheme.surface
    val isDark = resolvedSurface.luminance() < 0.5f
    val [favAccent, onFavAccent] = resolvedSurface.favouriteButtonPalette(
        dark = isDark,
        artworkAccent = LocalPlayerFavouriteAccent.current,
    )
    val restContainer = colorScheme.onSurface.copy(alpha = 0.09f)

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        when (primary) {
            MediaPrimaryActionKind.PlayClover -> {
                MorphingProgressIconButton(
                    progress = null,
                    isPlaying = isPlaying,
                    indeterminate = state.isStartingPlayback,
                    strokeWidth = PlayPauseStrokeWidth,
                    gapWidth = PlayPauseGapWidth,
                    referenceSize = PlayPauseReferenceSize,
                    trackPolygon = playbackTrackClover6Sided(),
                    onClick = { if (!state.isStartingPlayback) onPlayPrimary() },
                    backgroundColor = colorScheme.primary.copy(alpha = 0.33f),
                    progressColor = colorScheme.primary,
                    buttonColor = colorScheme.primary,
                    modifier = Modifier.size(MediaPlayCloverSize),
                ) {
                    SwitchingIcon(
                        icon = if (isPlaying) Res.drawable.ic_graphic_eq else Res.drawable.ic_play_arrow,
                        contentDescription = if (isPlaying) "Playing" else "Play",
                        tint = colorScheme.onPrimary,
                        fill = true,
                    )
                }
            }
            MediaPrimaryActionKind.FollowPill -> {
                val following = state.isFollowing == true
                MediaTactilePillButton(
                    label = if (following) "Following" else "Follow",
                    icon = if (following) Res.drawable.ic_check else Res.drawable.ic_add,
                    active = following,
                    loading = ItemAction.Follow in pending,
                    containerColor = if (following) colorScheme.secondaryContainer else colorScheme.primary,
                    contentColor = if (following) colorScheme.onSecondaryContainer else colorScheme.onPrimary,
                    onClick = onToggleFollow,
                )
            }
            MediaPrimaryActionKind.SavePill -> {
                val saved = state.isSaved == true
                MediaTactilePillButton(
                    label = if (saved) "Saved" else "Save",
                    icon = if (saved) Res.drawable.ic_bookmark_filled else Res.drawable.ic_bookmark_outline,
                    active = saved,
                    loading = ItemAction.Save in pending,
                    containerColor = if (saved) colorScheme.primary else restContainer,
                    contentColor = if (saved) colorScheme.onPrimary else colorScheme.onSurface,
                    onClick = onToggleSave,
                )
            }
            MediaPrimaryActionKind.LikePill -> {
                val liked = state.isLiked == true
                MediaTactilePillButton(
                    label = if (liked) "Liked" else "Like",
                    icon = if (liked) Res.drawable.ic_favorite_filled else Res.drawable.ic_favorite,
                    active = liked,
                    loading = ItemAction.Like in pending,
                    containerColor = if (liked) favAccent else restContainer,
                    contentColor = if (liked) onFavAccent else colorScheme.onSurface,
                    onClick = onToggleLike,
                )
            }
            MediaPrimaryActionKind.RadioPill -> {
                MediaTactilePillButton(
                    label = "Radio",
                    icon = Res.drawable.ic_sensors,
                    active = null,
                    loading = ItemAction.Radio in pending,
                    containerColor = colorScheme.tertiaryContainer,
                    contentColor = colorScheme.onTertiaryContainer,
                    onClick = onStartRadio,
                )
            }
            null -> Unit
        }

        if (state.supportsLike && !fromPlayer && primary != MediaPrimaryActionKind.LikePill) {
            val liked = state.isLiked == true
            MediaPolygonActionButton(
                icon = if (liked) Res.drawable.ic_favorite_filled else Res.drawable.ic_favorite,
                contentDescription = if (liked) "Unlike" else "Like",
                checked = liked,
                loading = ItemAction.Like in pending,
                restShape = MaterialShapes.Circle,
                pressedShape = MaterialShapes.Square,
                checkedShape = MaterialShapes.Clover4Leaf,
                containerColor = if (liked) favAccent else restContainer,
                contentColor = if (liked) onFavAccent else colorScheme.onSurface,
                pressedContainerColor = favAccent,
                pressedContentColor = onFavAccent,
                onClick = onToggleLike,
            )
        }

        if (state.supportsSave && primary != MediaPrimaryActionKind.SavePill) {
            val saved = state.isSaved == true
            MediaPolygonActionButton(
                icon = if (saved) Res.drawable.ic_bookmark_filled else Res.drawable.ic_bookmark_outline,
                contentDescription = if (saved) "Remove from library" else "Save to library",
                checked = saved,
                loading = ItemAction.Save in pending,
                restShape = MaterialShapes.Circle,
                pressedShape = MaterialShapes.Square,
                checkedShape = MaterialShapes.Cookie4Sided,
                containerColor = if (saved) colorScheme.primaryContainer else restContainer,
                contentColor = if (saved) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                pressedContainerColor = colorScheme.primary,
                pressedContentColor = colorScheme.onPrimary,
                onClick = onToggleSave,
            )
        }

        if (state.supportsFollow && primary != MediaPrimaryActionKind.FollowPill) {
            val following = state.isFollowing == true
            MediaPolygonActionButton(
                icon = if (following) Res.drawable.ic_check else Res.drawable.ic_add,
                contentDescription = if (following) "Unfollow" else "Follow",
                checked = following,
                loading = ItemAction.Follow in pending,
                restShape = MaterialShapes.Circle,
                pressedShape = MaterialShapes.Square,
                checkedShape = MaterialShapes.Cookie6Sided,
                containerColor = if (following) colorScheme.secondaryContainer else restContainer,
                contentColor = if (following) colorScheme.onSecondaryContainer else colorScheme.onSurface,
                pressedContainerColor = colorScheme.secondary,
                pressedContentColor = colorScheme.onSecondary,
                onClick = onToggleFollow,
            )
        }

        if (state.supportsRadio && state.item !is Radio && primary != MediaPrimaryActionKind.RadioPill) {
            MediaPolygonActionButton(
                icon = Res.drawable.ic_sensors,
                contentDescription = "Start radio",
                checked = null,
                loading = ItemAction.Radio in pending,
                restShape = MaterialShapes.SoftBurst,
                pressedShape = MaterialShapes.Circle,
                checkedShape = null,
                containerColor = colorScheme.tertiaryContainer.copy(alpha = 0.72f),
                contentColor = colorScheme.onTertiaryContainer,
                pressedContainerColor = colorScheme.tertiary,
                pressedContentColor = colorScheme.onTertiary,
                onClick = onStartRadio,
            )
        }

        if (state.supportsHide) {
            val hidden = state.isHidden == true
            MediaPolygonActionButton(
                icon = if (hidden) Res.drawable.ic_visibility else Res.drawable.ic_visibility_off,
                contentDescription = if (hidden) "Unhide" else "Hide",
                checked = hidden,
                loading = ItemAction.Hide in pending,
                restShape = MaterialShapes.Circle,
                pressedShape = MaterialShapes.Square,
                checkedShape = MaterialShapes.Slanted,
                containerColor = if (hidden) colorScheme.errorContainer else restContainer,
                contentColor = if (hidden) colorScheme.onErrorContainer else colorScheme.onSurface,
                pressedContainerColor = colorScheme.error,
                pressedContentColor = colorScheme.onError,
                onClick = onToggleHide,
            )
        }

        if (state.supportsShare) {
            MediaPolygonActionButton(
                icon = Res.drawable.ic_share,
                contentDescription = "Share",
                checked = null,
                loading = ItemAction.Share in pending,
                restShape = MaterialShapes.Circle,
                pressedShape = MaterialShapes.Square,
                checkedShape = null,
                containerColor = restContainer,
                contentColor = colorScheme.onSurface,
                pressedContainerColor = colorScheme.secondary,
                pressedContentColor = colorScheme.onSecondary,
                onClick = onShare,
            )
        }
    }
}

@Composable
private fun MediaTactilePillButton(
    label: String,
    icon: DrawableResource,
    active: Boolean?,
    loading: Boolean,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val effectsSpec = motionScheme.fastEffectsSpec<Color>()
    val animatedContainer by animateColorAsState(containerColor, effectsSpec, label = "MediaPillBg")
    val animatedContent by animateColorAsState(contentColor, effectsSpec, label = "MediaPillFg")
    val cornerRadius by animateDpAsState(
        targetValue = if (pressed) 14.dp else 24.dp,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "MediaPillCorner",
    )
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "MediaPillScale",
    )
    val semanticsModifier = active?.let { checked ->
        Modifier.semantics {
            role = Role.Switch
            selected = checked
        }
    } ?: Modifier

    Row(
        modifier = Modifier
            .heightIn(min = MediaPillMinHeight)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(RoundedCornerShape(cornerRadius))
            .background(animatedContainer)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = !loading,
                onClick = onClick,
            )
            .then(semanticsModifier)
            .padding(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            LoadingIndicator(
                modifier = Modifier.size(22.dp),
                color = animatedContent,
            )
        } else {
            SwitchingIcon(
                icon = icon,
                contentDescription = null,
                tint = animatedContent,
                iconSize = 20.dp,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = animatedContent,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MediaPolygonActionButton(
    icon: DrawableResource,
    contentDescription: String,
    checked: Boolean?,
    loading: Boolean,
    restShape: RoundedPolygon,
    pressedShape: RoundedPolygon,
    checkedShape: RoundedPolygon?,
    containerColor: Color,
    contentColor: Color,
    pressedContainerColor: Color,
    pressedContentColor: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val effectsSpec = motionScheme.fastEffectsSpec<Color>()
    val animatedContainer by animateColorAsState(containerColor, effectsSpec, label = "MediaPolyBg")
    val animatedContent by animateColorAsState(contentColor, effectsSpec, label = "MediaPolyFg")
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "MediaPolyScale",
    )
    val polygonShape = animatedPolygonIconShape(
        shape = restShape,
        pressedShape = pressedShape,
        checkedShape = checkedShape,
        checked = checked == true,
        interactionSource = interactionSource,
    )

    Box(
        modifier = Modifier.size(MediaPolygonButtonSize),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(polygonShape)
                .background(animatedContainer),
        )
        TransparentIconButton(
            onClick = onClick,
            enabled = !loading,
            checked = checked,
            shape = polygonShape,
            interactionSource = interactionSource,
            contentColor = animatedContent,
            pressedContainerColor = pressedContainerColor,
            pressedContentColor = pressedContentColor,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (loading) {
                LoadingIndicator(
                    modifier = Modifier.size(22.dp),
                    color = animatedContent,
                )
            } else {
                SwitchingIcon(
                    icon = icon,
                    contentDescription = contentDescription,
                    tint = animatedContent,
                    iconSize = 22.dp,
                )
            }
        }
    }
}

@Composable
private fun PlayabilityWarningPill(reason: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = colorScheme.errorContainer,
        contentColor = colorScheme.onErrorContainer,
        modifier = Modifier.padding(top = 2.dp),
    ) {
        Text(
            text = reason,
            style = typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

private fun buildInfoPrimaryLine(item: MediaItem, followerCount: Long?): String? {
    val parts = buildList {
        when (item) {
            is MediaList -> {
                formatPartialDate(item.date)?.let(::add)
                val skipTrackCount = item.artists.isEmpty() && item.subtitle.isNullOrBlank()
                if (!skipTrackCount) {
                    item.trackCount?.let { count ->
                        add("$count ${trackCountUnitLabel(item, count)}")
                    }
                }
                formatDurationMs(item.durationMs)?.let(::add)
            }
            is Artist -> {
                if (followerCount != null) {
                    item.subtitle
                        ?.takeIf { it.isNotBlank() && !isFollowerCountSubtitle(it) }
                        ?.let(::add)
                }
            }
            is Track -> {
                formatPartialDate(item.releaseDate)?.let(::add)
                formatDurationMs(item.durationMs)?.let(::add)
                item.plays?.let { plays ->
                    add("${formatCompactCount(plays)} plays")
                }
            }
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
}

private fun buildInfoSecondaryLine(item: MediaItem): String? {
    val parts = buildList {
        when (item) {
            is MediaList -> {
                item.label?.takeIf { it.isNotBlank() }?.let(::add)
            }
            is Track -> {
                if (item.genres.isNotEmpty()) {
                    add(item.genres.joinToString(", "))
                }
                item.album?.label?.takeIf { it.isNotBlank() }?.let(::add)
                item.isrc?.takeIf { it.isNotBlank() }?.let { add("ISRC $it") }
                if (item.albumDiscNumber != null || item.albumOrderNumber != null) {
                    val disc = item.albumDiscNumber?.let { "Disc $it" }
                    val num = item.albumOrderNumber?.let { "Track $it" }
                    listOfNotNull(disc, num).joinToString(" • ").takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            is Artist -> Unit
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
}

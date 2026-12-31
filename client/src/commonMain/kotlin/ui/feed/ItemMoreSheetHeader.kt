package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.player.artwork.grayCoverOutline
import dev.brahmkshatriya.echo.app.ui.theme.googleSansFont
import dev.brahmkshatriya.echo.models.AiGenerated
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.MediaItem
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_category
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_dynamic_feed
import echo.client.generated.resources.ic_explicit
import echo.client.generated.resources.ic_open_in_new
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

internal val SheetHorizontalPadding: Dp = 16.dp
internal val SheetGroupOuterRadius: Dp = MaterialGroupDefaults.OuterRadius
private val SheetHeaderCoverSize: Dp = 112.dp
private val SheetHeaderCloseButtonSize: Dp = 36.dp
private val SheetHeaderCloseCutoutWidth: Dp = 40.dp
private val SheetHeaderCloseCutoutClearHeight: Dp = SheetHeaderCloseButtonSize
private const val SHEET_TITLE_INLINE_ICON_ID = "sheet-title-inline-icon"

@Composable
internal fun ItemMoreSheetHeader(
    controller: ItemMoreSheetController,
    extensionPackageId: String?,
    onOpenTarget: (() -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = controller.currentTarget
    val mediaItem = (target as? MoreSheetTarget.Media)?.item
    val titleStyle = rememberSheetHeaderTitleStyle(fontSize = 21.sp, lineHeight = 26.sp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = SheetHorizontalPadding - 4.dp,
                end = SheetHorizontalPadding - 4.dp,
                top = 12.dp,
                bottom = 10.dp,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .sheetHeaderClickable(onOpenTarget),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SheetHeaderArtworkBox(
                target = target,
                mediaItem = mediaItem,
                isPlaying = controller.isCurrentlyPlaying,
                isLoading = controller.isHydratingDetails,
                showOpenBadge = onOpenTarget != null && !controller.isHydratingDetails,
                extensionPackageId = extensionPackageId,
            )
            SheetHeaderTextColumn(
                title = controller.displayTitle,
                subtitle = controller.displaySubtitle,
                inlineIcon = resolveSheetTitleInlineIcon(target),
                titleStyle = titleStyle,
                mediaItem = mediaItem,
                verticalSpacing = 6.dp,
                topEndCutoutWidth = SheetHeaderCloseCutoutWidth,
                topEndCutoutClearHeight = SheetHeaderCloseCutoutClearHeight,
                modifier = Modifier.weight(1f),
            )
        }
        ItemMoreSheetCloseButton(
            onClose = onClose,
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

@Composable
internal fun ItemMoreSheetLandscapeHeader(
    controller: ItemMoreSheetController,
    extensionPackageId: String?,
    onOpenTarget: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val target = controller.currentTarget
    val mediaItem = (target as? MoreSheetTarget.Media)?.item
    val titleStyle = rememberSheetHeaderTitleStyle(fontSize = 19.sp, lineHeight = 24.sp)

    Column(
        modifier = modifier
            .padding(
                start = SheetHorizontalPadding - 4.dp,
                top = 12.dp,
                bottom = 12.dp,
            )
            .sheetHeaderClickable(onOpenTarget),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SheetHeaderArtworkBox(
            target = target,
            mediaItem = mediaItem,
            isPlaying = controller.isCurrentlyPlaying,
            isLoading = controller.isHydratingDetails,
            showOpenBadge = onOpenTarget != null && !controller.isHydratingDetails,
            extensionPackageId = extensionPackageId,
        )
        SheetHeaderTextColumn(
            title = controller.displayTitle,
            subtitle = controller.displaySubtitle,
            inlineIcon = resolveSheetTitleInlineIcon(target),
            titleStyle = titleStyle,
            mediaItem = mediaItem,
            verticalSpacing = 4.dp,
            topEndCutoutWidth = 0.dp,
            topEndCutoutClearHeight = 0.dp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun rememberSheetHeaderTitleStyle(
    fontSize: TextUnit,
    lineHeight: TextUnit,
): TextStyle {
    val titleFont = googleSansFont(
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(
            FontVariation.Setting("wght", 750f),
            FontVariation.Setting("ROND", 100f),
        ),
    )
    return typography.titleLarge.copy(
        fontFamily = remember(titleFont) { FontFamily(titleFont) },
        fontWeight = FontWeight.Bold,
        fontSize = fontSize,
        lineHeight = lineHeight,
    )
}

private fun Modifier.sheetHeaderClickable(onOpenTarget: (() -> Unit)?): Modifier =
    clip(RoundedCornerShape(MediaCoverCornerRadius + 4.dp))
        .then(if (onOpenTarget != null) Modifier.clickable(onClick = onOpenTarget) else Modifier)
        .padding(4.dp)

@Composable
private fun SheetHeaderArtworkBox(
    target: MoreSheetTarget,
    mediaItem: MediaItem?,
    isPlaying: Boolean,
    isLoading: Boolean,
    showOpenBadge: Boolean,
    extensionPackageId: String?,
) {
    Box {
        SheetHeaderArtwork(
            target = target,
            isPlaying = isPlaying,
            isLoading = isLoading,
            extensionPackageId = extensionPackageId,
        )
        if (showOpenBadge) {
            SheetHeaderOpenBadge(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(if (mediaItem is Artist) 4.dp else 6.dp),
            )
        }
    }
}

@Composable
private fun SheetHeaderTextColumn(
    title: String,
    subtitle: String?,
    inlineIcon: DrawableResource?,
    titleStyle: TextStyle,
    mediaItem: MediaItem?,
    verticalSpacing: Dp,
    topEndCutoutWidth: Dp,
    topEndCutoutClearHeight: Dp,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(verticalSpacing),
    ) {
        SheetHeaderTitleText(
            title = title,
            inlineIcon = inlineIcon,
            style = titleStyle,
            topEndCutoutWidth = topEndCutoutWidth,
            topEndCutoutClearHeight = topEndCutoutClearHeight,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
            )
        }
        if (mediaItem != null) {
            SheetHeaderInlineBadges(item = mediaItem)
        }
    }
}

@Composable
internal fun ItemMoreSheetCloseButton(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = SheetHeaderCloseButtonSize,
    iconSize: Dp = 22.dp,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        IconButton(
            onClick = onClose,
            shapes = IconButtonDefaults.shapes(),
            modifier = modifier.size(size),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_close),
                contentDescription = "Close",
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

private fun resolveSheetTitleInlineIcon(target: MoreSheetTarget): DrawableResource? = when (target) {
    is MoreSheetTarget.Media -> mediaTitleInlineIcon(target.item)
    is MoreSheetTarget.Category -> Res.drawable.ic_category
    is MoreSheetTarget.Feed -> Res.drawable.ic_dynamic_feed
}

@Composable
private fun SheetHeaderTitleText(
    title: String,
    inlineIcon: DrawableResource?,
    style: TextStyle,
    topEndCutoutWidth: Dp,
    topEndCutoutClearHeight: Dp,
) {
    val density = LocalDensity.current
    val fontSizeSp = if (style.fontSize.isSp) style.fontSize.value else 21f
    val iconSizeSp = (fontSizeSp * 0.96f).sp
    val placeholderWidthSp = (iconSizeSp.value + 6f).sp
    val iconSizeDp = with(density) { iconSizeSp.toDp() }
    val placeholder = remember(iconSizeSp, placeholderWidthSp) {
        Placeholder(
            width = placeholderWidthSp,
            height = iconSizeSp,
            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
        )
    }
    val annotated = remember(title, inlineIcon) {
        buildAnnotatedString {
            if (inlineIcon != null) {
                appendInlineContent(SHEET_TITLE_INLINE_ICON_ID, "\uFFFD")
                append('\u2060')
            }
            append(title)
        }
    }
    val tint = colorScheme.onSurfaceVariant
    val inlineContent = remember(inlineIcon, tint, placeholder, iconSizeDp) {
        if (inlineIcon == null) {
            emptyMap()
        } else {
            mapOf(
                SHEET_TITLE_INLINE_ICON_ID to InlineTextContent(placeholder) {
                    SheetTitleInlineIcon(icon = inlineIcon, tint = tint, iconSize = iconSizeDp)
                },
            )
        }
    }
    val measurePlaceholders = remember(inlineIcon, placeholder) {
        if (inlineIcon == null) emptyList() else listOf(AnnotatedString.Range(placeholder, 0, 1))
    }
    if (topEndCutoutWidth <= 0.dp) {
        Text(
            text = annotated,
            inlineContent = inlineContent,
            style = style,
            color = colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }
    val textMeasurer = rememberTextMeasurer()

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val narrowWidthPx = (constraints.maxWidth - with(density) { topEndCutoutWidth.roundToPx() })
            .coerceAtLeast(1)
        val clearHeightPx = with(density) { topEndCutoutClearHeight.toPx() }
        val splitIndex = remember(annotated, style, measurePlaceholders, narrowWidthPx, clearHeightPx) {
            computeTopEndCutoutSplitIndex(
                textMeasurer = textMeasurer,
                annotated = annotated,
                style = style,
                placeholders = measurePlaceholders,
                narrowWidthPx = narrowWidthPx,
                clearHeightPx = clearHeightPx,
                minSplitIndex = if (inlineIcon != null) 2 else 0,
            )
        }
        if (splitIndex == null) {
            Text(
                text = annotated,
                inlineContent = inlineContent,
                style = style,
                color = colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = topEndCutoutWidth),
            )
        } else {
            val topPart = remember(annotated, splitIndex) { annotated.subSequence(0, splitIndex) }
            val restPart = remember(annotated, splitIndex) {
                annotated.text.substring(splitIndex).trimStart()
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = topPart,
                    inlineContent = inlineContent,
                    style = style,
                    color = colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = topEndCutoutWidth),
                )
                if (restPart.isNotEmpty()) {
                    Text(
                        text = restPart,
                        style = style,
                        color = colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetTitleInlineIcon(
    icon: DrawableResource,
    tint: Color,
    iconSize: Dp,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.CenterStart,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

private fun computeTopEndCutoutSplitIndex(
    textMeasurer: TextMeasurer,
    annotated: AnnotatedString,
    style: TextStyle,
    placeholders: List<AnnotatedString.Range<Placeholder>>,
    narrowWidthPx: Int,
    clearHeightPx: Float,
    minSplitIndex: Int,
): Int? {
    val result = textMeasurer.measure(
        text = annotated,
        style = style,
        placeholders = placeholders,
        constraints = Constraints(maxWidth = narrowWidthPx),
    )
    if (result.lineCount <= 1) return null
    var lastNarrowLine = 0
    for (line in 1 until result.lineCount) {
        if (result.getLineTop(line) < clearHeightPx) {
            lastNarrowLine = line
        } else {
            break
        }
    }
    if (lastNarrowLine >= result.lineCount - 1) return null
    val endIndex = result.getLineEnd(lastNarrowLine, visibleEnd = true)
    return endIndex.takeIf { it > minSplitIndex && it < annotated.length }
}

@Composable
private fun SheetHeaderOpenBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_open_in_new),
            contentDescription = "Open",
            tint = Color.White,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun SheetHeaderArtwork(
    target: MoreSheetTarget,
    isPlaying: Boolean,
    isLoading: Boolean,
    extensionPackageId: String?,
) {
    when (target) {
        is MoreSheetTarget.Media -> MediaCover(
            item = target.item,
            extensionPackageId = extensionPackageId,
            isPlaying = isPlaying,
            isLoading = isLoading,
            showListStack = true,
            modifier = Modifier.width(SheetHeaderCoverSize),
        )
        is MoreSheetTarget.Category -> SheetThemedBadgeArtwork(
            image = target.category.image?.source ?: target.category.feed?.cover,
            fallbackIcon = Res.drawable.ic_category,
            containerColor = colorScheme.secondaryContainer,
            contentColor = colorScheme.onSecondaryContainer,
            shape = MediaCoverShape,
            extensionPackageId = extensionPackageId,
        )
        is MoreSheetTarget.Feed -> SheetThemedBadgeArtwork(
            image = target.accentImage ?: target.ref.cover,
            fallbackIcon = Res.drawable.ic_dynamic_feed,
            containerColor = colorScheme.primaryContainer,
            contentColor = colorScheme.onPrimaryContainer,
            shape = MaterialShapes.Cookie6Sided.toShape(),
            extensionPackageId = extensionPackageId,
        )
    }
}

@Composable
private fun SheetThemedBadgeArtwork(
    image: ImageSource?,
    fallbackIcon: DrawableResource,
    containerColor: Color,
    contentColor: Color,
    shape: Shape,
    extensionPackageId: String?,
) {
    if (image != null) {
        Box(
            modifier = Modifier
                .size(SheetHeaderCoverSize)
                .clip(MediaCoverShape)
                .grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, MediaCoverCornerRadius),
        ) {
            EchoImageSource(
                source = image,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                extensionPackageId = extensionPackageId,
                contentScale = ContentScale.Crop,
                fallbackIcon = fallbackIcon,
            )
        }
        return
    }
    Box(
        modifier = Modifier
            .size(SheetHeaderCoverSize)
            .clip(shape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(fallbackIcon),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(44.dp),
        )
    }
}

@Composable
private fun SheetHeaderInlineBadges(item: MediaItem) {
    val hasExplicit = item.isExplicit
    val aiLabel = when (item.aiGenerated) {
        AiGenerated.Yes -> "AI"
        AiGenerated.Partially -> "AI+"
        AiGenerated.No -> null
    }
    val hasPrivate = item.isPrivate
    if (!hasExplicit && aiLabel == null && !hasPrivate) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (hasExplicit) {
            Icon(
                painter = painterResource(Res.drawable.ic_explicit),
                contentDescription = "Explicit",
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        if (aiLabel != null) {
            SheetMicroChip(text = aiLabel)
        }
        if (hasPrivate) {
            SheetMicroChip(text = "Private")
        }
    }
}

@Composable
private fun SheetMicroChip(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = colorScheme.surfaceContainerHigh,
        contentColor = colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = text,
            style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

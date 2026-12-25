package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import dev.brahmkshatriya.echo.app.ui.components.SwitchingIcon
import dev.brahmkshatriya.echo.app.ui.components.animatedPolygonIconShape
import dev.brahmkshatriya.echo.app.ui.player.artwork.favouriteButtonPalette
import dev.brahmkshatriya.echo.app.ui.player.artwork.grayCoverOutline
import dev.brahmkshatriya.echo.models.ImageSource
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_info
import echo.client.generated.resources.ic_tune
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

internal val SheetPrimaryRowHeight: Dp = 56.dp
internal val SheetCompactPrimaryRowHeight: Dp = 50.dp
internal val SheetSecondaryRowHeight: Dp = 52.dp
private val SheetChipHeight: Dp = 40.dp
private val SheetCoverActionButtonSize: Dp = 48.dp
private val SheetExpandedContextPadding: Dp = 4.dp
private val SheetExpandedContextHeight: Dp = SheetCoverActionButtonSize + SheetExpandedContextPadding * 2
private val SheetModeSwitcherTabHeight: Dp = 56.dp
private val SheetLandscapeModeSwitcherTabHeight: Dp = 44.dp
private val SheetModeSwitcherTrackPadding: Dp = 4.dp
private val DefaultFavouriteAccent: Color = Color(0xFFE47796)

@Immutable
internal data class SheetContextChipSpec(
    val id: String,
    val label: String,
    val icon: DrawableResource? = null,
    val leadingImage: ImageSource? = null,
    val leadingImageCircular: Boolean = false,
    val leadingImageFallback: DrawableResource? = null,
    val coverOnly: Boolean = false,
    val pillShape: Boolean = true,
    val destructive: Boolean = false,
    val active: Boolean = false,
    val loading: Boolean = false,
    val onClick: () -> Unit,
)

internal enum class ExpressiveButtonRole {
    Primary,
    PrimaryContainer,
    Secondary,
    SecondaryContainer,
    SecondaryTranslucent,
    Tertiary,
    TertiaryContainer,
    RadioTonal,
    Favorite,
    Neutral,
}

@Immutable
internal data class ExpressiveDeckButtonSpec(
    val id: String,
    val icon: DrawableResource,
    val contentDescription: String,
    val label: String? = null,
    val role: ExpressiveButtonRole = ExpressiveButtonRole.Neutral,
    val pressedRole: ExpressiveButtonRole? = null,
    val weight: Float? = null,
    val fixedWidth: Dp? = null,
    val checked: Boolean = false,
    val restPolygon: RoundedPolygon? = null,
    val pressedPolygon: RoundedPolygon? = null,
    val checkedPolygon: RoundedPolygon? = null,
    val loading: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
internal fun SheetContextChipsSection(
    chips: List<SheetContextChipSpec>,
    extensionPackageId: String?,
    horizontalPadding: PaddingValues = PaddingValues(horizontal = SheetHorizontalPadding),
    modifier: Modifier = Modifier,
) {
    if (chips.isEmpty()) return
    if (chips.size <= 2) {
        SheetExpandedContextRow(
            chips = chips,
            extensionPackageId = extensionPackageId,
            horizontalPadding = horizontalPadding,
            modifier = modifier,
        )
        return
    }
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { chip ->
            if (chip.coverOnly) {
                SheetCoverActionButton(
                    spec = chip,
                    extensionPackageId = extensionPackageId,
                )
            } else {
                SheetContextChip(
                    spec = chip,
                    extensionPackageId = extensionPackageId,
                )
            }
        }
    }
}

@Composable
private fun SheetExpandedContextRow(
    chips: List<SheetContextChipSpec>,
    extensionPackageId: String?,
    horizontalPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val isSingle = chips.size == 1
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { chip ->
            if (chip.coverOnly) {
                SheetExpandedCoverButton(
                    spec = chip,
                    showChevron = isSingle,
                    extensionPackageId = extensionPackageId,
                    modifier = Modifier.weight(1f),
                )
            } else {
                SheetContextChip(
                    spec = chip,
                    extensionPackageId = extensionPackageId,
                    expanded = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SheetExpandedCoverButton(
    spec: SheetContextChipSpec,
    showChevron: Boolean,
    extensionPackageId: String?,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val cornerRadius by animateDpAsState(
        targetValue = when {
            pressed -> 14.dp
            spec.leadingImageCircular -> SheetExpandedContextHeight / 2
            else -> MediaCoverCornerRadius + SheetExpandedContextPadding
        },
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "ExpandedCoverCorner",
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "ExpandedCoverScale",
    )
    val shape = RoundedCornerShape(cornerRadius)
    val coverClip = if (spec.leadingImageCircular) CircleShape else MediaCoverShape
    val coverOutline = if (spec.leadingImageCircular) {
        Modifier.circleCoverOutline(Color.Gray, MediaCoverOutlineWidth)
    } else {
        Modifier.grayCoverOutline(Color.Gray, MediaCoverOutlineWidth, MediaCoverCornerRadius)
    }

    Surface(
        onClick = spec.onClick,
        enabled = !spec.loading,
        interactionSource = interactionSource,
        shape = shape,
        color = colorScheme.surfaceContainerHigh,
        contentColor = colorScheme.onSurface,
        modifier = modifier
            .height(SheetExpandedContextHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = SheetExpandedContextPadding,
                    top = SheetExpandedContextPadding,
                    bottom = SheetExpandedContextPadding,
                    end = if (showChevron) 14.dp else 16.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(SheetCoverActionButtonSize)
                    .clip(coverClip)
                    .then(coverOutline),
            ) {
                EchoImageSource(
                    source = spec.leadingImage,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    extensionPackageId = extensionPackageId,
                    contentScale = ContentScale.Crop,
                    fallbackIcon = spec.leadingImageFallback ?: spec.icon,
                )
            }
            Text(
                text = spec.label,
                style = typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (showChevron) {
                Icon(
                    painter = painterResource(Res.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun SheetCoverActionButton(
    spec: SheetContextChipSpec,
    extensionPackageId: String?,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shape: Shape = if (spec.leadingImageCircular) {
        animatedPolygonIconShape(
            shape = MaterialShapes.Circle,
            pressedShape = MaterialShapes.Square,
            checkedShape = null,
            checked = false,
            interactionSource = interactionSource,
        )
    } else {
        val corner by animateDpAsState(
            targetValue = if (pressed) 14.dp else MediaCoverCornerRadius,
            animationSpec = motionScheme.fastSpatialSpec(),
            label = "CoverBtnCorner",
        )
        RoundedCornerShape(corner)
    }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "CoverBtnScale",
    )

    Box(
        modifier = Modifier
            .size(SheetCoverActionButtonSize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                enabled = !spec.loading,
                onClick = spec.onClick,
            )
            .semantics {
                role = Role.Button
                contentDescription = spec.label
            },
        contentAlignment = Alignment.Center,
    ) {
        EchoImageSource(
            source = spec.leadingImage,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            extensionPackageId = extensionPackageId,
            contentScale = ContentScale.Crop,
            fallbackIcon = spec.leadingImageFallback ?: spec.icon,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(BorderStroke(1.dp, colorScheme.outlineVariant), shape),
        )
    }
}

@Composable
private fun SheetContextChip(
    spec: SheetContextChipSpec,
    extensionPackageId: String?,
    expanded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val height = if (expanded) SheetExpandedContextHeight else SheetChipHeight
    val cornerRadius by animateDpAsState(
        targetValue = when {
            pressed -> 10.dp
            spec.pillShape -> height / 2
            else -> 14.dp
        },
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "SheetChipCorner",
    )
    val containerColor = when {
        spec.destructive -> colorScheme.errorContainer
        spec.active -> colorScheme.secondaryContainer
        else -> colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        spec.destructive -> colorScheme.onErrorContainer
        spec.active -> colorScheme.onSecondaryContainer
        else -> colorScheme.onSurface
    }
    val hasAvatar = spec.leadingImage != null || spec.leadingImageFallback != null
    val startPad = if (hasAvatar) 6.dp else 14.dp

    Surface(
        onClick = spec.onClick,
        enabled = !spec.loading,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .then(if (expanded) Modifier.fillMaxWidth() else Modifier)
                .height(height)
                .padding(start = startPad, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(
                space = 8.dp,
                alignment = if (expanded) Alignment.CenterHorizontally else Alignment.Start,
            ),
        ) {
            SheetContextChipLeading(
                spec = spec,
                extensionPackageId = extensionPackageId,
                tint = contentColor,
            )
            Text(
                text = spec.label,
                style = typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (expanded) Modifier else Modifier.widthIn(max = 220.dp),
            )
        }
    }
}

@Composable
private fun SheetContextChipLeading(
    spec: SheetContextChipSpec,
    extensionPackageId: String?,
    tint: Color,
) {
    if (spec.loading) {
        LoadingIndicator(
            modifier = Modifier.size(20.dp),
            color = tint,
        )
        return
    }
    if (spec.leadingImage != null || spec.leadingImageFallback != null) {
        val clipShape = if (spec.leadingImageCircular) CircleShape else RoundedCornerShape(8.dp)
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(clipShape),
        ) {
            EchoImageSource(
                source = spec.leadingImage,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                extensionPackageId = extensionPackageId,
                contentScale = ContentScale.Crop,
                fallbackIcon = spec.leadingImageFallback ?: spec.icon,
            )
        }
        return
    }
    spec.icon?.let { res ->
        Icon(
            painter = painterResource(res),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun SheetThumbActionDeck(
    secondaryButtons: List<ExpressiveDeckButtonSpec>,
    primaryButtons: List<ExpressiveDeckButtonSpec>,
    primaryRowHeight: Dp = SheetPrimaryRowHeight,
    horizontalPadding: PaddingValues = PaddingValues(horizontal = SheetHorizontalPadding),
    modifier: Modifier = Modifier,
) {
    if (secondaryButtons.isEmpty() && primaryButtons.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontalPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (secondaryButtons.isNotEmpty()) {
            ExpressiveDeckRow(
                buttons = secondaryButtons,
                height = SheetSecondaryRowHeight,
            )
        }
        if (primaryButtons.isNotEmpty()) {
            ExpressiveDeckRow(
                buttons = primaryButtons,
                height = primaryRowHeight,
            )
        }
    }
}

@Composable
private fun ExpressiveDeckRow(
    buttons: List<ExpressiveDeckButtonSpec>,
    height: Dp,
) {
    val compactRow = buttons.size >= 4 || buttons.count { it.label != null } >= 2
    val spacing = if (buttons.size >= 4) 6.dp else 8.dp
    ButtonGroup(
        overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
        expandedRatio = 0.10f,
        horizontalArrangement = Arrangement.spacedBy(spacing),
        modifier = Modifier.fillMaxWidth(),
    ) {
        buttons.forEach { spec ->
            customItem(
                buttonGroupContent = {
                    val interactionSource = remember(spec.id) { MutableInteractionSource() }
                    val sizeModifier = when {
                        spec.weight != null -> Modifier.weight(spec.weight)
                        spec.fixedWidth != null -> Modifier.width(spec.fixedWidth)
                        else -> Modifier.widthIn(min = height)
                    }
                    ExpressiveDeckButton(
                        spec = spec,
                        height = height,
                        compact = compactRow,
                        interactionSource = interactionSource,
                        modifier = sizeModifier.height(height).animateWidth(interactionSource),
                    )
                },
                menuContent = { menuState ->
                    ExpressiveDeckOverflowMenuItem(
                        spec = spec,
                        onDismissMenu = menuState::dismiss,
                    )
                },
            )
        }
    }
}

@Composable
private fun ExpressiveDeckOverflowMenuItem(
    spec: ExpressiveDeckButtonSpec,
    onDismissMenu: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(spec.label ?: spec.contentDescription) },
        leadingIcon = {
            if (spec.loading) {
                LoadingIndicator(modifier = Modifier.size(18.dp))
            } else {
                Icon(
                    painter = painterResource(spec.icon),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        enabled = !spec.loading,
        onClick = {
            onDismissMenu()
            spec.onClick()
        },
    )
}

@Composable
private fun ExpressiveDeckButton(
    spec: ExpressiveDeckButtonSpec,
    height: Dp,
    compact: Boolean,
    interactionSource: MutableInteractionSource,
    modifier: Modifier = Modifier,
) {
    val pressed by interactionSource.collectIsPressedAsState()
    val effectiveRole = if (pressed && spec.pressedRole != null) spec.pressedRole else spec.role
    val [targetBg, targetFg] = resolveExpressiveColors(effectiveRole)
    val bg by animateColorAsState(targetBg, motionScheme.fastEffectsSpec(), label = "DeckBg")
    val fg by animateColorAsState(targetFg, motionScheme.fastEffectsSpec(), label = "DeckFg")

    val shape = rememberExpressiveButtonShape(
        height = height,
        pressed = pressed,
        checked = spec.checked,
        restPolygon = spec.restPolygon,
        pressedPolygon = spec.pressedPolygon,
        checkedPolygon = spec.checkedPolygon,
        interactionSource = interactionSource,
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "DeckScale",
    )

    val horizontalPadding = when {
        spec.label == null -> 0.dp
        compact -> 10.dp
        else -> 16.dp
    }
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg)
            .clickable(
                interactionSource = interactionSource,
                enabled = !spec.loading,
                onClick = spec.onClick,
            )
            .semantics {
                role = Role.Button
                contentDescription = spec.contentDescription
            }
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        ExpressiveDeckButtonContent(
            spec = spec,
            compact = compact,
            contentColor = fg,
        )
    }
}

@Composable
private fun ExpressiveDeckButtonContent(
    spec: ExpressiveDeckButtonSpec,
    compact: Boolean,
    contentColor: Color,
) {
    val iconSize = when {
        spec.label == null -> 24.dp
        compact -> 20.dp
        else -> 21.dp
    }
    if (spec.label == null) {
        DeckButtonGlyph(
            spec = spec,
            contentColor = contentColor,
            iconSize = iconSize,
            loadingSize = 24.dp,
        )
        return
    }
    val gap = if (compact) 6.dp else 8.dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
    ) {
        DeckButtonGlyph(
            spec = spec,
            contentColor = contentColor,
            iconSize = iconSize,
            loadingSize = 22.dp,
        )
        Text(
            text = spec.label,
            style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
        )
    }
}

@Composable
private fun DeckButtonGlyph(
    spec: ExpressiveDeckButtonSpec,
    contentColor: Color,
    iconSize: Dp,
    loadingSize: Dp,
) {
    if (spec.loading) {
        LoadingIndicator(
            modifier = Modifier.size(loadingSize),
            color = contentColor,
        )
    } else {
        SwitchingIcon(
            icon = spec.icon,
            contentDescription = null,
            tint = contentColor,
            iconSize = iconSize,
        )
    }
}

@Composable
private fun rememberExpressiveButtonShape(
    height: Dp,
    pressed: Boolean,
    checked: Boolean,
    restPolygon: RoundedPolygon?,
    pressedPolygon: RoundedPolygon?,
    checkedPolygon: RoundedPolygon?,
    interactionSource: MutableInteractionSource,
): Shape {
    if (restPolygon != null) {
        return animatedPolygonIconShape(
            shape = restPolygon,
            pressedShape = pressedPolygon ?: MaterialShapes.Square,
            checkedShape = checkedPolygon,
            checked = checked,
            interactionSource = interactionSource,
        )
    }
    val radius by animateDpAsState(
        targetValue = if (pressed) 12.dp else height / 2,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "DeckCorner",
    )
    return RoundedCornerShape(radius)
}

@Composable
private fun resolveExpressiveColors(role: ExpressiveButtonRole): Pair<Color, Color> {
    val sheetSurface = colorScheme.surface
    return when (role) {
        ExpressiveButtonRole.Primary -> colorScheme.primary to colorScheme.onPrimary
        ExpressiveButtonRole.PrimaryContainer -> colorScheme.primaryContainer to colorScheme.onPrimaryContainer
        ExpressiveButtonRole.Secondary -> colorScheme.secondary to colorScheme.onSecondary
        ExpressiveButtonRole.SecondaryContainer -> colorScheme.secondaryContainer to colorScheme.onSecondaryContainer
        ExpressiveButtonRole.SecondaryTranslucent ->
            colorScheme.secondary.copy(alpha = 0.25f) to colorScheme.onSurface
        ExpressiveButtonRole.Tertiary -> colorScheme.tertiary to colorScheme.onTertiary
        ExpressiveButtonRole.TertiaryContainer -> colorScheme.tertiaryContainer to colorScheme.onTertiaryContainer
        ExpressiveButtonRole.RadioTonal ->
            colorScheme.tertiaryContainer.copy(alpha = 0.72f) to colorScheme.onTertiaryContainer
        ExpressiveButtonRole.Favorite -> {
            val isDark = sheetSurface.luminance() < 0.5f
            remember(sheetSurface, isDark) {
                sheetSurface.favouriteButtonPalette(
                    dark = isDark,
                    artworkAccent = DefaultFavouriteAccent,
                )
            }
        }
        ExpressiveButtonRole.Neutral -> colorScheme.onSurface.copy(alpha = 0.09f) to colorScheme.onSurface
    }
}

@Composable
internal fun SheetPlayabilityBanner(
    reason: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.errorContainer,
        contentColor = colorScheme.onErrorContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = reason,
            style = typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

@Composable
internal fun ItemMoreModeSwitcher(
    mode: MoreSheetMode,
    onSelect: (MoreSheetMode) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = SheetHorizontalPadding,
    compact: Boolean = false,
) {
    val fraction by animateFloatAsState(
        targetValue = if (mode == MoreSheetMode.Options) 0f else 1f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "ModeIndicatorSlide",
    )
    val trackPadding = PaddingValues(SheetModeSwitcherTrackPadding)
    val tabHeight = if (compact) SheetLandscapeModeSwitcherTabHeight else SheetModeSwitcherTabHeight

    Surface(
        shape = RoundedCornerShape(100),
        color = colorScheme.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding),
    ) {
        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .padding(trackPadding)
                .height(tabHeight),
            content = {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(100))
                        .background(colorScheme.tertiary),
                )
                ModeSegmentTab(
                    label = "Options",
                    icon = Res.drawable.ic_tune,
                    selected = mode == MoreSheetMode.Options,
                    onClick = { onSelect(MoreSheetMode.Options) },
                )
                ModeSegmentTab(
                    label = "Info",
                    icon = Res.drawable.ic_info,
                    selected = mode == MoreSheetMode.Details,
                    onClick = { onSelect(MoreSheetMode.Details) },
                )
            },
        ) { measurables, constraints ->
            val totalWidth = constraints.maxWidth
            val totalHeight = constraints.maxHeight
            val halfWidth = (totalWidth / 2).coerceAtLeast(1)
            val tabConstraints = Constraints.fixed(halfWidth, totalHeight)
            val indicatorPlaceable = measurables[0].measure(tabConstraints)
            val optionsPlaceable = measurables[1].measure(tabConstraints)
            val infoPlaceable = measurables[2].measure(
                Constraints.fixed((totalWidth - halfWidth).coerceAtLeast(1), totalHeight),
            )
            val indicatorX = (fraction * halfWidth).roundToInt()
            layout(totalWidth, totalHeight) {
                indicatorPlaceable.placeRelative(indicatorX, 0)
                optionsPlaceable.placeRelative(0, 0)
                infoPlaceable.placeRelative(halfWidth, 0)
            }
        }
    }
}

@Composable
private fun ModeSegmentTab(
    label: String,
    icon: DrawableResource,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val fg by animateColorAsState(
        targetValue = if (selected) colorScheme.onTertiary else colorScheme.onSurfaceVariant,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "ModeTabFg",
    )
    Row(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(100))
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Tab
                this.selected = selected
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = typography.titleSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

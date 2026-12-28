package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalToggleButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kmpalette.generatePalette
import dev.brahmkshatriya.echo.app.platform.toByteArray
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.AppThemeSeedSource
import dev.brahmkshatriya.echo.app.settings.DefaultThemeSeedColors
import dev.brahmkshatriya.echo.app.settings.SerializablePaletteSwatch
import dev.brahmkshatriya.echo.app.ui.theme.PlatformSystemTheme
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_add_photo_alternate
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_colorize
import echo.client.generated.resources.ic_image
import echo.client.generated.resources.ic_palette
import echo.client.generated.resources.ic_wallpaper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.painterResource

private const val MAX_EXTRACTED_SWATCHES = 24
private const val MAX_SEED_IMAGE_INPUT_BYTES = 20 * 1024 * 1024
private const val SEED_IMAGE_THUMBNAIL_MAX_PX = 256
private const val SEED_IMAGE_THUMBNAIL_QUALITY = 82
private val SeedSourceContentHeight = 76.dp

private val CustomColorPickerHueBrush: Brush = Brush.sweepGradient(
    listOf(
        Color(0xFFFF3B30),
        Color(0xFFFFCC00),
        Color(0xFF34C759),
        Color(0xFF00C7BE),
        Color(0xFF007AFF),
        Color(0xFFAF52DE),
        Color(0xFFFF2D55),
        Color(0xFFFF3B30),
    ),
)

internal suspend fun extractSeedImagePalette(
    bytes: ByteArray,
): Pair<ByteArray, List<SerializablePaletteSwatch>> = withContext(Dispatchers.Default) {
    require(bytes.isNotEmpty()) { "Selected image is empty" }
    require(bytes.size <= MAX_SEED_IMAGE_INPUT_BYTES) {
        "Image is too large (max ${MAX_SEED_IMAGE_INPUT_BYTES / (1024 * 1024)} MB)"
    }
    val decoded = bytes.decodeToImageBitmap()
    val thumbBytes = decoded.toByteArray(
        quality = SEED_IMAGE_THUMBNAIL_QUALITY,
        maxSize = SEED_IMAGE_THUMBNAIL_MAX_PX,
    )
    val paletteSource = if (decoded.width > SEED_IMAGE_THUMBNAIL_MAX_PX || decoded.height > SEED_IMAGE_THUMBNAIL_MAX_PX) {
        thumbBytes.decodeToImageBitmap()
    } else {
        decoded
    }
    val palette = paletteSource.generatePalette {
        maximumColorCount(MAX_EXTRACTED_SWATCHES)
    }
    val swatches = palette.swatches
        .filter { it.population > 0 }
        .sortedByDescending { it.population }
        .take(MAX_EXTRACTED_SWATCHES)
        .map { SerializablePaletteSwatch(argb = it.rgb, population = it.population) }
    check(swatches.isNotEmpty()) { "Could not extract colors from image" }
    thumbBytes to swatches
}

@Composable
internal fun CustomColorSourceCard(
    settings: AppSettingsSnapshot,
    systemTheme: PlatformSystemTheme?,
    seedImageBitmap: ImageBitmap?,
    imageProcessing: Boolean,
    onSelectSeedSource: (AppThemeSeedSource) -> Unit,
    onSelectSeedColor: (Long) -> Unit,
    onOpenColorPicker: () -> Unit,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
) {
    val visibleSources = remember(systemTheme != null) {
        if (systemTheme != null) {
            listOf(AppThemeSeedSource.System, AppThemeSeedSource.Color, AppThemeSeedSource.Image)
        } else {
            listOf(AppThemeSeedSource.Color, AppThemeSeedSource.Image)
        }
    }
    val effectiveSource = if (settings.themeSeedSource == AppThemeSeedSource.System && systemTheme == null) {
        AppThemeSeedSource.Color
    } else {
        settings.themeSeedSource
    }
    val colorScrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SeedSourceSection(
            sources = visibleSources,
            selected = effectiveSource,
            onSelect = onSelectSeedSource,
        )

        AnimatedContent(
            targetState = effectiveSource,
            modifier = Modifier
                .fillMaxWidth()
                .height(SeedSourceContentHeight),
            transitionSpec = {
                val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                val slideSpec = tween<IntOffset>(durationMillis = 160, easing = FastOutSlowInEasing)
                val enter = fadeIn(tween(150, easing = FastOutSlowInEasing)) +
                    slideInHorizontally(slideSpec) { width -> direction * (width / 16) }
                val exit = fadeOut(tween(100, easing = FastOutSlowInEasing)) +
                    slideOutHorizontally(slideSpec) { width -> -direction * (width / 16) }
                (enter togetherWith exit) using null
            },
            label = "ColorSourceContent",
        ) { source ->
            SeedSourceContent(
                source = source,
                settings = settings,
                systemTheme = systemTheme,
                seedImageBitmap = seedImageBitmap,
                imageProcessing = imageProcessing,
                colorScrollState = colorScrollState,
                onSelectSeedColor = onSelectSeedColor,
                onOpenColorPicker = onOpenColorPicker,
                onPickImage = onPickImage,
                onClearImage = onClearImage,
            )
        }
    }
}

@Composable
private fun SeedSourceContent(
    source: AppThemeSeedSource,
    settings: AppSettingsSnapshot,
    systemTheme: PlatformSystemTheme?,
    seedImageBitmap: ImageBitmap?,
    imageProcessing: Boolean,
    colorScrollState: ScrollState,
    onSelectSeedColor: (Long) -> Unit,
    onOpenColorPicker: () -> Unit,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
) {
    when {
        source == AppThemeSeedSource.System && systemTheme != null -> {
            SystemSeedSummaryStrip(systemTheme = systemTheme)
        }
        source == AppThemeSeedSource.Image -> {
            ImageSeedStrip(
                imageName = settings.seedImageName,
                bitmap = seedImageBitmap,
                swatches = settings.seedImageSwatches,
                processing = imageProcessing,
                onPickImage = onPickImage,
                onClearImage = onClearImage,
            )
        }
        else -> {
            ColorSeedRow(
                selectedArgb = settings.customSeedArgb,
                scrollState = colorScrollState,
                onSelectPreset = onSelectSeedColor,
                onOpenPicker = onOpenColorPicker,
            )
        }
    }
}

@Composable
internal fun <T> LookSegmentedToggleRow(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    allowReselect: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    buttonModifier: RowScope.(T) -> Modifier = { Modifier },
    content: @Composable RowScope.(T) -> Unit,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            val isSelected = option == selected
            val shapes = when {
                options.size == 1 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                index == options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            ToggleButton(
                checked = isSelected,
                onCheckedChange = {
                    if (allowReselect || !isSelected) onSelect(option)
                },
                shapes = shapes,
                colors = FilledTonalToggleButtonDefaults.colors(
                    containerColor = colorScheme.surfaceContainerHigh,
                    contentColor = colorScheme.onSurfaceVariant,
                    checkedContainerColor = colorScheme.primaryContainer,
                    checkedContentColor = colorScheme.onPrimaryContainer,
                ),
                contentPadding = contentPadding,
                modifier = buttonModifier(option),
            ) {
                content(option)
            }
        }
    }
}

@Composable
private fun SeedSourceSection(
    sources: List<AppThemeSeedSource>,
    selected: AppThemeSeedSource,
    onSelect: (AppThemeSeedSource) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Color source",
            style = typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = colorScheme.onSurface,
        )
        LookSegmentedToggleRow(
            options = sources,
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth(),
            buttonModifier = {
                Modifier
                    .weight(1f)
                    .height(40.dp)
            },
        ) { source ->
            Icon(
                painter = painterResource(source.iconResource()),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = source.label,
                style = typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun AppThemeSeedSource.iconResource(): DrawableResource = when (this) {
    AppThemeSeedSource.System -> Res.drawable.ic_wallpaper
    AppThemeSeedSource.Color -> Res.drawable.ic_palette
    AppThemeSeedSource.Image -> Res.drawable.ic_image
}

@Composable
private fun SwatchDotsRow(
    colors: List<Color>,
    dotSize: Dp,
    spacing: Dp,
    borderColor: Color,
    borderWidth: Dp,
) {
    if (colors.isEmpty()) return
    val totalWidth = dotSize * colors.size + spacing * (colors.size - 1)
    Canvas(modifier = Modifier.size(width = totalWidth, height = dotSize)) {
        val diameter = dotSize.toPx()
        val radius = diameter / 2f
        val step = diameter + spacing.toPx()
        val stroke = borderWidth.toPx()
        val borderRadius = (radius - stroke / 2f).coerceAtLeast(0.5f)
        colors.forEachIndexed { index, color ->
            val center = Offset(x = radius + index * step, y = radius)
            drawCircle(color = color, radius = radius, center = center)
            drawCircle(
                color = borderColor,
                radius = borderRadius,
                center = center,
                style = Stroke(width = stroke),
            )
        }
    }
}

@Composable
private fun SystemSeedSummaryStrip(systemTheme: PlatformSystemTheme) {
    val swatches = remember(systemTheme) {
        listOfNotNull(systemTheme.primaryColor, systemTheme.secondaryColor, systemTheme.tertiaryColor)
    }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .background(colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SwatchDotsRow(
            colors = swatches,
            dotSize = 22.dp,
            spacing = 6.dp,
            borderColor = colorScheme.outlineVariant.copy(alpha = 0.4f),
            borderWidth = 1.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "System main colors",
                style = typography.labelLarge,
                color = colorScheme.onSurface,
            )
            Text(
                text = "Re-styled with the generator below",
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ColorSeedRow(
    selectedArgb: Long,
    scrollState: ScrollState,
    onSelectPreset: (Long) -> Unit,
    onOpenPicker: () -> Unit,
) {
    val isCustomColor = remember(selectedArgb) {
        DefaultThemeSeedColors.none { it.argb == selectedArgb }
    }
    val selectedRingColor = colorScheme.onSurface
    val unselectedRingColor = colorScheme.outlineVariant.copy(alpha = 0.45f)
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Seed color",
                style = typography.labelLarge,
                color = colorScheme.onSurfaceVariant,
            )
            Text(
                text = formatHexColor(selectedArgb),
                style = typography.labelMedium,
                color = colorScheme.primary,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CustomColorPickerChip(
                customColor = Color(selectedArgb),
                isCustomSelected = isCustomColor,
                onClick = onOpenPicker,
            )
            DefaultThemeSeedColors.forEach { preset ->
                val isSelected = preset.argb == selectedArgb
                SeedColorCircle(
                    label = preset.label,
                    color = Color(preset.argb),
                    isSelected = isSelected,
                    ringColor = if (isSelected) selectedRingColor else unselectedRingColor,
                    onClick = { onSelectPreset(preset.argb) },
                )
            }
        }
    }
}

@Composable
private fun CustomColorPickerChip(
    customColor: Color,
    isCustomSelected: Boolean,
    onClick: () -> Unit,
) {
    val fillColor = if (isCustomSelected) customColor else colorScheme.surfaceContainerHigh
    val iconTint = if (isCustomSelected) {
        if (customColor.luminance() > 0.45f) Color.Black else Color.White
    } else {
        colorScheme.onSurface
    }
    SeedSwatchCircle(
        fillColor = fillColor,
        ringStrokeWidth = if (isCustomSelected) 2.5.dp else 2.dp,
        ringBrush = CustomColorPickerHueBrush,
        ringColor = Color.Unspecified,
        icon = Res.drawable.ic_colorize,
        iconTint = iconTint,
        onClick = onClick,
        semanticsModifier = Modifier.semantics {
            role = Role.Button
            contentDescription = "Custom color picker"
        },
    )
}

@Composable
private fun SeedColorCircle(
    label: String,
    color: Color,
    isSelected: Boolean,
    ringColor: Color,
    onClick: () -> Unit,
) {
    val checkTint = if (color.luminance() > 0.45f) Color.Black else Color.White
    SeedSwatchCircle(
        fillColor = color,
        ringStrokeWidth = if (isSelected) 2.5.dp else 1.dp,
        ringBrush = null,
        ringColor = ringColor,
        icon = if (isSelected) Res.drawable.ic_check else null,
        iconTint = checkTint,
        onClick = onClick,
        semanticsModifier = Modifier.semantics {
            role = Role.RadioButton
            selected = isSelected
            contentDescription = label
        },
    )
}

@Composable
private fun SeedSwatchCircle(
    fillColor: Color,
    ringStrokeWidth: Dp,
    ringBrush: Brush?,
    ringColor: Color,
    icon: DrawableResource?,
    iconTint: Color,
    onClick: () -> Unit,
    semanticsModifier: Modifier,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .drawBehind {
                val stroke = ringStrokeWidth.toPx()
                val outerRadius = (size.minDimension - stroke) / 2f
                if (ringBrush != null) {
                    drawCircle(brush = ringBrush, radius = outerRadius, style = Stroke(width = stroke))
                } else {
                    drawCircle(color = ringColor, radius = outerRadius, style = Stroke(width = stroke))
                }
                val innerRadius = (size.minDimension / 2f - 4.dp.toPx()).coerceAtLeast(1f)
                drawCircle(color = fillColor, radius = innerRadius)
            }
            .then(semanticsModifier),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ImageSeedStrip(
    imageName: String?,
    bitmap: ImageBitmap?,
    swatches: List<SerializablePaletteSwatch>,
    processing: Boolean,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
) {
    val hasImage = swatches.isNotEmpty()
    val swatchColors = remember(swatches) { swatches.take(5).map { Color(it.argb) } }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colorScheme.surfaceContainerHigh)
            .clickable(enabled = !processing, onClick = onPickImage)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ImageSeedThumbnail(
            imageName = imageName,
            bitmap = bitmap,
            processing = processing,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (hasImage) imageName ?: "Selected image" else "Choose an image",
                style = typography.labelLarge,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hasImage) {
                SwatchDotsRow(
                    colors = swatchColors,
                    dotSize = 14.dp,
                    spacing = 6.dp,
                    borderColor = colorScheme.outlineVariant.copy(alpha = 0.5f),
                    borderWidth = 0.75.dp,
                )
            } else {
                Text(
                    text = "Extract theme colors from any picture",
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
        ImageSeedActionButton(
            icon = Res.drawable.ic_add_photo_alternate,
            contentDescription = "Pick image",
            containerColor = colorScheme.secondaryContainer,
            iconTint = colorScheme.onSecondaryContainer,
            size = 40.dp,
            iconSize = 20.dp,
            enabled = !processing,
            onClick = onPickImage,
        )
        if (hasImage && !processing) {
            ImageSeedActionButton(
                icon = Res.drawable.ic_close,
                contentDescription = "Remove image",
                containerColor = Color.Transparent,
                iconTint = colorScheme.onSurfaceVariant,
                size = 36.dp,
                iconSize = 18.dp,
                enabled = true,
                onClick = onClearImage,
            )
        }
    }
}

@Composable
private fun ImageSeedThumbnail(
    imageName: String?,
    bitmap: ImageBitmap?,
    processing: Boolean,
) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        when {
            processing -> LoadingIndicator(modifier = Modifier.size(28.dp))
            bitmap != null -> Image(
                bitmap = bitmap,
                contentDescription = imageName ?: "Seed image",
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
                modifier = Modifier.fillMaxSize(),
            )
            else -> Icon(
                painter = painterResource(Res.drawable.ic_add_photo_alternate),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun ImageSeedActionButton(
    icon: DrawableResource,
    contentDescription: String,
    containerColor: Color,
    iconTint: Color,
    size: Dp,
    iconSize: Dp,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

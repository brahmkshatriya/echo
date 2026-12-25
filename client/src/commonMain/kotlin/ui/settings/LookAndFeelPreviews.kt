package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.kmpalette.palette.graphics.Palette
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.AppThemeGenerator
import dev.brahmkshatriya.echo.app.settings.AppThemeSeedSource
import dev.brahmkshatriya.echo.app.settings.DynamicPageColorMode
import dev.brahmkshatriya.echo.app.ui.components.MorphingProgressIconButton
import dev.brahmkshatriya.echo.app.ui.components.SquigglySlider
import dev.brahmkshatriya.echo.app.ui.components.playbackTrackClover6Sided
import dev.brahmkshatriya.echo.app.ui.feed.HeaderBackdropLayout
import dev.brahmkshatriya.echo.app.ui.feed.HeaderShapesBackdrop
import dev.brahmkshatriya.echo.app.ui.player.artwork.artworkColorScheme
import dev.brahmkshatriya.echo.app.ui.player.artwork.surfaceArtworkTheme
import dev.brahmkshatriya.echo.app.ui.player.artwork.withPlayerPrimaryContainer
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseGapWidth
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseReferenceSize
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseStrokeWidth
import dev.brahmkshatriya.echo.app.ui.theme.PlatformSystemTheme
import dev.brahmkshatriya.echo.app.ui.theme.ShaderBG
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.ThemeColorSchemeCacheKey
import dev.brahmkshatriya.echo.app.ui.theme.cachedThemeColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.generatePaletteColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.generateSeedColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.themeColorSchemeCacheKey
import dev.brahmkshatriya.echo.app.ui.theme.withAmoledSurfaces
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_music
import echo.client.generated.resources.ic_play_arrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val ExamplePageCoverSeedColor = Color(0xFF1CA3DF)
private val ExamplePlayerCoverFallbackSeedColor = Color(0xFF10B981)

private data class SurfacePreviewKey(
    val useArtworkPalette: Boolean,
    val artworkPalette: Palette?,
    val artworkSeed: Int,
    val appTargetScheme: ColorScheme,
    val isDark: Boolean,
)

@Composable
private fun rememberAsyncCachedPreviewScheme(
    cacheKey: ThemeColorSchemeCacheKey,
    fallback: ColorScheme,
    isDark: Boolean,
    amoledEnabled: Boolean,
    compute: () -> ColorScheme,
): ColorScheme {
    val cached = cachedThemeColorScheme(cacheKey)
    val asyncPair by produceState<Pair<ThemeColorSchemeCacheKey, ColorScheme>?>(
        initialValue = cached?.let { cacheKey to it },
        key1 = cacheKey,
    ) {
        if (cached != null) {
            value = cacheKey to cached
            return@produceState
        }
        value = cacheKey to getOrComputeThemeColorScheme(cacheKey, compute)
    }
    val resolved = cached ?: asyncPair?.takeIf { it.first == cacheKey }?.second ?: return fallback
    return remember(resolved, isDark, amoledEnabled) {
        if (amoledEnabled) resolved.withAmoledSurfaces(isDark) else resolved
    }
}

@Composable
internal fun DynamicPageColorsAndPaletteCard(
    settings: AppSettingsSnapshot,
    systemTheme: PlatformSystemTheme?,
    customThemeActive: Boolean,
    showPaletteStyle: Boolean,
    appTargetScheme: ColorScheme,
    imagePalette: Palette?,
    imageSeedHash: Int,
    currentArtworkUri: String?,
    currentPlayerBitmap: ImageBitmap?,
    currentArtworkPalette: Palette?,
    isDark: Boolean,
    onSelectDynamicPageColorMode: (DynamicPageColorMode) -> Unit,
    onSelectGenerator: (AppThemeGenerator) -> Unit,
) {
    val enterTransition = fadeIn(motionScheme.defaultEffectsSpec()) +
        expandVertically(motionScheme.defaultSpatialSpec())
    val exitTransition = fadeOut(motionScheme.fastEffectsSpec()) +
        shrinkVertically(motionScheme.defaultSpatialSpec())
    val usePlayerArtworkForGenerator =
        settings.dynamicPageColorMode == DynamicPageColorMode.PlayerArtwork && currentArtworkPalette != null
    val previewSource = when {
        usePlayerArtworkForGenerator -> AppThemeSeedSource.Image
        customThemeActive && settings.themeSeedSource == AppThemeSeedSource.System && systemTheme == null ->
            AppThemeSeedSource.Color
        customThemeActive -> settings.themeSeedSource
        systemTheme != null -> AppThemeSeedSource.System
        else -> AppThemeSeedSource.Color
    }
    val generatorPreviewPalette = when {
        usePlayerArtworkForGenerator -> currentArtworkPalette
        customThemeActive -> imagePalette
        else -> null
    }
    val generatorPreviewSeedHash = if (usePlayerArtworkForGenerator) {
        currentArtworkUri.hashCode()
    } else {
        imageSeedHash
    }
    val pageArtworkCacheKey = remember(settings.themeGenerator, isDark) {
        themeColorSchemeCacheKey(
            generator = settings.themeGenerator,
            seedSource = AppThemeSeedSource.Color,
            customSeedColor = ExamplePageCoverSeedColor,
            imagePalette = null,
            imageSeedHash = 0,
            systemTheme = null,
            isDark = isDark,
        )
    }
    val pageArtworkPreviewScheme = rememberAsyncCachedPreviewScheme(
        cacheKey = pageArtworkCacheKey,
        fallback = appTargetScheme,
        isDark = isDark,
        amoledEnabled = settings.amoledEnabled,
    ) {
        generateSeedColorScheme(
            generator = settings.themeGenerator,
            seedColor = ExamplePageCoverSeedColor,
            isDark = isDark,
        )
    }
    val playerArtworkCacheKey = remember(
        currentArtworkPalette,
        currentArtworkUri,
        settings.themeGenerator,
        isDark,
    ) {
        themeColorSchemeCacheKey(
            generator = settings.themeGenerator,
            seedSource = if (currentArtworkPalette != null) AppThemeSeedSource.Image else AppThemeSeedSource.Color,
            customSeedColor = ExamplePlayerCoverFallbackSeedColor,
            imagePalette = currentArtworkPalette,
            imageSeedHash = currentArtworkUri.hashCode(),
            systemTheme = null,
            isDark = isDark,
        )
    }
    val playerArtworkPreviewScheme = rememberAsyncCachedPreviewScheme(
        cacheKey = playerArtworkCacheKey,
        fallback = appTargetScheme,
        isDark = isDark,
        amoledEnabled = settings.amoledEnabled,
    ) {
        if (currentArtworkPalette != null) {
            generatePaletteColorScheme(
                generator = settings.themeGenerator,
                palette = currentArtworkPalette,
                seedHash = currentArtworkUri.hashCode(),
                isDark = isDark,
            )
        } else {
            generateSeedColorScheme(
                generator = settings.themeGenerator,
                seedColor = ExamplePlayerCoverFallbackSeedColor,
                isDark = isDark,
            )
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Dynamic page colors",
                    style = typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = settings.dynamicPageColorMode.summary,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                DynamicPageColorMode.entries.forEach { mode ->
                    val previewScheme = when (mode) {
                        DynamicPageColorMode.ColorSource -> appTargetScheme
                        DynamicPageColorMode.PageArtwork -> pageArtworkPreviewScheme
                        DynamicPageColorMode.PlayerArtwork -> playerArtworkPreviewScheme
                    }
                    DynamicPageColorPreviewTile(
                        mode = mode,
                        scheme = previewScheme,
                        isSelected = settings.dynamicPageColorMode == mode,
                        playerBitmap = if (mode == DynamicPageColorMode.PlayerArtwork) currentPlayerBitmap else null,
                        onClick = { onSelectDynamicPageColorMode(mode) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = showPaletteStyle,
            enter = enterTransition,
            exit = exitTransition,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = colorScheme.outlineVariant.copy(alpha = 0.4f),
                )
                Box(modifier = Modifier.padding(vertical = 16.dp)) {
                    PaletteGeneratorSection(
                        selected = settings.themeGenerator,
                        seedSource = previewSource,
                        customSeedColor = settings.customSeedColor,
                        imagePalette = generatorPreviewPalette,
                        imageSeedHash = generatorPreviewSeedHash,
                        systemTheme = systemTheme,
                        isDark = isDark,
                        onSelect = onSelectGenerator,
                    )
                }
            }
        }
    }
}

@Composable
private fun LookPreviewRadioTile(
    label: String,
    isSelected: Boolean,
    labelMaxLines: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardContent: @Composable () -> Unit,
) {
    val labelColor = if (isSelected) colorScheme.primary else colorScheme.onSurfaceVariant
    Column(
        modifier = modifier.semantics {
            role = Role.RadioButton
            selected = isSelected
            contentDescription = label
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedCard(
            onClick = onClick,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(width = 1.dp, color = colorScheme.outlineVariant),
            colors = CardDefaults.outlinedCardColors(containerColor = Color.Transparent),
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp),
        ) {
            cardContent()
        }
        Text(
            text = label,
            style = typography.labelMedium,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = labelColor,
            textAlign = TextAlign.Center,
            maxLines = labelMaxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DynamicPageColorPreviewTile(
    mode: DynamicPageColorMode,
    scheme: ColorScheme,
    isSelected: Boolean,
    playerBitmap: ImageBitmap?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LookPreviewRadioTile(
        label = mode.label,
        isSelected = isSelected,
        labelMaxLines = 2,
        onClick = onClick,
        modifier = modifier,
    ) {
        DynamicPageColorPreviewCardBody(
            mode = mode,
            scheme = scheme,
            isSelected = isSelected,
            playerBitmap = playerBitmap,
        )
    }
}

@Composable
private fun DynamicPageColorPreviewCardBody(
    mode: DynamicPageColorMode,
    scheme: ColorScheme,
    isSelected: Boolean,
    playerBitmap: ImageBitmap?,
) {
    val shapeColors = remember(scheme.primary, scheme.tertiary, scheme.secondary, scheme.primaryFixedDim) {
        listOf(
            scheme.primary,
            scheme.tertiary,
            scheme.secondary,
            scheme.primaryFixedDim,
        )
    }
    val expandedHeightPx = with(LocalDensity.current) { 96.dp.toPx() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        HeaderShapesBackdrop(
            seed = ExamplePageCoverSeedColor.toArgb(),
            colors = shapeColors,
            expandedHeightPx = expandedHeightPx,
            collapseFraction = { 0f },
            layout = HeaderBackdropLayout.PreviewCard,
            fadeSurfaceColor = scheme.surface,
            respectKineticSetting = false,
            modifier = Modifier.fillMaxSize(),
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(contentAlignment = Alignment.BottomEnd) {
                ExamplePageCover(modifier = Modifier.size(48.dp))
                if (mode == DynamicPageColorMode.PlayerArtwork) {
                    PlayerArtworkMiniBadge(
                        bitmap = playerBitmap,
                        ringColor = scheme.surface,
                        containerColor = scheme.primary,
                        iconTint = scheme.onPrimary,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(width = 48.dp, height = 24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(scheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_play_arrow),
                    contentDescription = null,
                    tint = scheme.onPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        RadioButton(
            selected = isSelected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = scheme.primary,
                unselectedColor = scheme.onSurface.copy(alpha = 0.65f),
            ),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(7.dp),
        )
    }
}

@Composable
private fun ExamplePageCover(modifier: Modifier = Modifier) {
    Canvas(
        modifier = modifier.clip(RoundedCornerShape(4.dp)),
    ) {
        val w = size.width
        val h = size.height
        val center = Offset(w / 2f, h / 2f)
        val radius = size.maxDimension * 0.78f

        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFF8BE8FF),
                    ExamplePageCoverSeedColor,
                    Color(0xFF0A6FB5),
                ),
                center = center,
                radius = radius,
            ),
        )

        val rayCount = 24
        for (i in 0 until rayCount) {
            val angle = (i * (360.0 / rayCount) + if (i % 2 == 0) 2.5 else -3.5) * (PI / 180.0)
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            val innerR = w * (if (i % 3 == 0) 0.16f else 0.26f)
            val outerR = radius * (if (i % 2 == 0) 1.08f else 0.86f)
            val rayColor = if (i % 2 == 0) {
                Color(0xFFC8F4FF).copy(alpha = 0.50f)
            } else {
                Color(0xFF07599A).copy(alpha = 0.40f)
            }
            drawLine(
                color = rayColor,
                start = Offset(center.x + dx * innerR, center.y + dy * innerR),
                end = Offset(center.x + dx * outerR, center.y + dy * outerR),
                strokeWidth = w * (if (i % 3 == 0) 0.065f else 0.04f),
                cap = StrokeCap.Round,
            )
        }

        val ink = Color(0xFF0B1215)
        val dotRadius = w * 0.135f
        val barWidth = w * 0.72f
        val barHeight = h * 0.165f
        drawCircle(
            color = ink,
            radius = dotRadius,
            center = Offset(center.x, h * 0.24f),
        )
        drawRoundRect(
            color = ink,
            topLeft = Offset(center.x - barWidth / 2f, center.y - barHeight / 2f),
            size = Size(barWidth, barHeight),
            cornerRadius = CornerRadius(h * 0.04f, h * 0.04f),
        )
        drawCircle(
            color = ink,
            radius = dotRadius,
            center = Offset(center.x, h * 0.76f),
        )
    }
}

@Composable
private fun PlayerArtworkMiniBadge(
    bitmap: ImageBitmap?,
    ringColor: Color,
    containerColor: Color,
    iconTint: Color,
) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(ringColor)
            .padding(1.5.dp)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                painter = painterResource(Res.drawable.ic_music),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(10.dp),
            )
        }
    }
}

@Composable
internal fun TimelineStyleSelector(
    wavyEnabled: Boolean,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TimelineStyleOption(
            label = "Sperm Bar",
            wavy = true,
            isSelected = wavyEnabled,
            onClick = { onSelect(true) },
        )
        TimelineStyleOption(
            label = "Flat",
            wavy = false,
            isSelected = !wavyEnabled,
            onClick = { onSelect(false) },
        )
    }
}

@Composable
private fun TimelineStyleOption(
    label: String,
    wavy: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val labelColor = if (isSelected) colorScheme.primary else colorScheme.onSurface
    val sliderColor = colorScheme.onSurface
    var previewProgress by remember { mutableFloatStateOf(0.62f) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SquigglySlider(
            value = { previewProgress },
            bufferedValue = { 0.80f },
            onValueChange = { value ->
                previewProgress = value
                if (!isSelected) onClick()
            },
            enabled = true,
            squiggleAmplitude = if (wavy) 0.66f else 0f,
            squiggleWavelength = 40.dp,
            waveSpeed = if (wavy) 40.dp else 0.dp,
            trackHeight = 16.dp,
            trackStrokeWidth = 4.dp,
            draggedTrackStrokeWidth = 12.dp,
            trackCornerSize = Dp.Unspecified,
            trackInsideCornerSize = 2.dp,
            stopIndicatorSize = 3.dp,
            thumbSize = DpSize(4.dp, 24.dp),
            activeColor = colorScheme.primary,
            inactiveColor = sliderColor.copy(alpha = 0.14f),
            bufferedColor = sliderColor.copy(alpha = 0.30f),
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    role = Role.RadioButton
                    selected = isSelected
                    contentDescription = label
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = typography.titleSmall,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            RadioButton(
                selected = isSelected,
                onClick = null,
                colors = RadioButtonDefaults.colors(
                    selectedColor = colorScheme.primary,
                    unselectedColor = colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                ),
            )
        }
    }
}

@Composable
internal fun PlayerStylePreviewRow(
    selected: SongItemTheme,
    dynamicColors: Boolean,
    amoledEnabled: Boolean,
    isDark: Boolean,
    appTargetScheme: ColorScheme,
    artworkSeed: Int,
    fluidArtwork: ImageBitmap?,
    artworkPalette: Palette?,
    pauseShader: () -> Boolean,
    onSelect: (SongItemTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeArtworkPalette = if (dynamicColors) artworkPalette else null
    val useArtworkPalette = activeArtworkPalette != null
    val fallbackColorfulScheme = remember(appTargetScheme, isDark, amoledEnabled) {
        val raw = appTargetScheme.withPlayerPrimaryContainer(isDark)
        if (amoledEnabled) raw.withAmoledSurfaces(isDark) else raw
    }
    val baseColorfulScheme = if (activeArtworkPalette != null) {
        val artworkCacheKey = remember(activeArtworkPalette, artworkSeed, isDark) {
            themeColorSchemeCacheKey(
                generator = AppThemeGenerator.Echo,
                seedSource = AppThemeSeedSource.Image,
                customSeedColor = ExamplePlayerCoverFallbackSeedColor,
                imagePalette = activeArtworkPalette,
                imageSeedHash = artworkSeed,
                systemTheme = null,
                isDark = isDark,
            )
        }
        rememberAsyncCachedPreviewScheme(
            cacheKey = artworkCacheKey,
            fallback = fallbackColorfulScheme,
            isDark = isDark,
            amoledEnabled = amoledEnabled,
        ) {
            activeArtworkPalette.artworkColorScheme(isDark, artworkSeed)
        }
    } else {
        fallbackColorfulScheme
    }
    val surfaceStyleKey = remember(activeArtworkPalette, artworkSeed, appTargetScheme, isDark) {
        SurfacePreviewKey(useArtworkPalette, activeArtworkPalette, artworkSeed, appTargetScheme, isDark)
    }
    val surfaceStylePair by produceState<Pair<SurfacePreviewKey, ColorScheme>?>(
        initialValue = if (activeArtworkPalette == null) surfaceStyleKey to appTargetScheme else null,
        key1 = surfaceStyleKey,
    ) {
        if (activeArtworkPalette == null) {
            value = surfaceStyleKey to appTargetScheme
            return@produceState
        }
        val computed = withContext(Dispatchers.Default) {
            activeArtworkPalette.surfaceArtworkTheme(isDark, appTargetScheme, artworkSeed).scheme
        }
        value = surfaceStyleKey to computed
    }
    val surfaceStyleScheme = if (activeArtworkPalette == null) {
        appTargetScheme
    } else {
        surfaceStylePair?.takeIf { it.first == surfaceStyleKey }?.second ?: appTargetScheme
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        SongItemTheme.entries.forEach { style ->
            val previewScheme = when (style) {
                SongItemTheme.Colorful, SongItemTheme.Shader -> baseColorfulScheme
                SongItemTheme.Surface -> surfaceStyleScheme
            }
            PlayerStylePreviewTile(
                style = style,
                scheme = previewScheme,
                fluidArtwork = fluidArtwork,
                useArtworkColors = useArtworkPalette,
                pauseShader = pauseShader,
                isSelected = style == selected,
                onClick = { onSelect(style) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PlayerStylePreviewTile(
    style: SongItemTheme,
    scheme: ColorScheme,
    fluidArtwork: ImageBitmap?,
    useArtworkColors: Boolean,
    pauseShader: () -> Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor = if (style == SongItemTheme.Colorful) scheme.onPrimaryContainer else scheme.onSurface
    LookPreviewRadioTile(
        label = style.displayLabel(),
        isSelected = isSelected,
        labelMaxLines = 1,
        onClick = onClick,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            PlayerStylePreviewBackground(
                style = style,
                scheme = scheme,
                fluidArtwork = fluidArtwork,
                useArtworkColors = useArtworkColors,
                pauseShader = pauseShader,
                isSelected = isSelected,
            )
            MorphingProgressIconButton(
                isPlaying = false,
                onClick = null,
                strokeWidth = PlayPauseStrokeWidth,
                gapWidth = PlayPauseGapWidth,
                referenceSize = PlayPauseReferenceSize,
                trackPolygon = playbackTrackClover6Sided(),
                backgroundColor = scheme.primary.copy(alpha = 0.33f),
                progressColor = scheme.primary,
                buttonColor = scheme.primary,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_play_arrow),
                    contentDescription = null,
                    tint = scheme.onPrimary,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            RadioButton(
                selected = isSelected,
                onClick = null,
                colors = RadioButtonDefaults.colors(
                    selectedColor = scheme.primary,
                    unselectedColor = contentColor.copy(alpha = 0.65f),
                ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp),
            )
        }
    }
}

@Composable
private fun PlayerStylePreviewBackground(
    style: SongItemTheme,
    scheme: ColorScheme,
    fluidArtwork: ImageBitmap?,
    useArtworkColors: Boolean,
    pauseShader: () -> Boolean,
    isSelected: Boolean,
) {
    when (style) {
        SongItemTheme.Colorful -> Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scheme.primaryContainer),
        )
        SongItemTheme.Surface -> Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scheme.surface),
        )
        SongItemTheme.Shader -> Box(modifier = Modifier.fillMaxSize()) {
            if (isSelected) {
                ShaderBG(
                    colorScheme = scheme,
                    artwork = fluidArtwork,
                    useArtworkColors = useArtworkColors,
                    pauseWhile = pauseShader,
                )
            } else {
                ShaderPreviewStaticFallback(scheme = scheme)
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scheme.surface.copy(alpha = 0.40f)),
            )
        }
    }
}

@Composable
private fun ShaderPreviewStaticFallback(scheme: ColorScheme) {
    val staticBrush = remember(
        scheme.primaryContainer,
        scheme.secondaryContainer,
        scheme.tertiaryContainer,
    ) {
        Brush.linearGradient(
            colors = listOf(
                scheme.primaryContainer,
                scheme.secondaryContainer,
                scheme.tertiaryContainer,
            ),
        )
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(staticBrush),
    )
}

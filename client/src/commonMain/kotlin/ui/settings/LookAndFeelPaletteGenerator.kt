package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kmpalette.palette.graphics.Palette
import dev.brahmkshatriya.echo.app.settings.AppThemeGenerator
import dev.brahmkshatriya.echo.app.settings.AppThemeSeedSource
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.app.ui.theme.PlatformSystemTheme
import dev.brahmkshatriya.echo.app.ui.theme.ThemeColorSchemeCacheKey
import dev.brahmkshatriya.echo.app.ui.theme.cachedThemeColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.generateThemeColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.putCachedThemeColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.themeColorSchemeCacheKey
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_check
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource

private val inFlightSchemeMutex = Mutex()
private val inFlightSchemes = hashMapOf<ThemeColorSchemeCacheKey, Deferred<ColorScheme>>()

/**
 * Single-flight lookup/computation for [ThemeColorSchemeCacheKey] on [Dispatchers.Default],
 * preventing duplicate work between prewarming and preview composables on cache misses.
 */
internal suspend fun getOrComputeThemeColorScheme(
    key: ThemeColorSchemeCacheKey,
    compute: () -> ColorScheme,
): ColorScheme {
    while (true) {
        cachedThemeColorScheme(key)?.let { return it }
        val [deferred, isOwner] = inFlightSchemeMutex.withLock {
            cachedThemeColorScheme(key)?.let { return it }
            val existing = inFlightSchemes[key]
            if (existing != null) {
                existing to false
            } else {
                val created = CompletableDeferred<ColorScheme>()
                inFlightSchemes[key] = created
                created to true
            }
        }
        if (!isOwner) {
            try {
                return deferred.await()
            } catch (e: CancellationException) {
                if (!currentCoroutineContext().isActive) throw e
                continue
            }
        }
        val owned = deferred as CompletableDeferred<ColorScheme>
        return try {
            val result = withContext(Dispatchers.Default) { compute() }
            putCachedThemeColorScheme(key, result)
            owned.complete(result)
            result
        } catch (e: CancellationException) {
            owned.cancel(e)
            throw e
        } catch (t: Throwable) {
            owned.completeExceptionally(t)
            throw t
        } finally {
            withContext(NonCancellable) {
                inFlightSchemeMutex.withLock {
                    if (inFlightSchemes[key] === owned) inFlightSchemes.remove(key)
                }
            }
        }
    }
}

internal data class PalettePreviewSwatches(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
)

private fun ColorScheme.toPreviewSwatches(): PalettePreviewSwatches = PalettePreviewSwatches(
    primary = primary,
    secondary = secondary,
    tertiary = tertiary,
)

internal suspend fun prewarmPalettePreviewSources(
    customSeedColor: Color,
    imagePalette: Palette?,
    imageSeedHash: Int,
    systemTheme: PlatformSystemTheme?,
    isDark: Boolean,
) {
    val sources = buildList {
        if (systemTheme != null) add(AppThemeSeedSource.System)
        add(AppThemeSeedSource.Color)
        add(AppThemeSeedSource.Image)
    }
    for (source in sources) {
        for (generator in AppThemeGenerator.entries) {
            val key = themeColorSchemeCacheKey(
                generator = generator,
                seedSource = source,
                customSeedColor = customSeedColor,
                imagePalette = imagePalette,
                imageSeedHash = imageSeedHash,
                systemTheme = systemTheme,
                isDark = isDark,
            )
            if (cachedThemeColorScheme(key) != null) continue
            getOrComputeThemeColorScheme(key) {
                generateThemeColorScheme(
                    generator = generator,
                    seedSource = source,
                    customSeedColor = customSeedColor,
                    imagePalette = imagePalette,
                    imageSeedHash = imageSeedHash,
                    systemTheme = systemTheme,
                    isDark = isDark,
                )
            }
        }
    }
}

@Composable
internal fun rememberPalettePreviewSwatches(
    generator: AppThemeGenerator,
    seedSource: AppThemeSeedSource,
    customSeedColor: Color,
    imagePalette: Palette?,
    imageSeedHash: Int,
    systemTheme: PlatformSystemTheme?,
    isDark: Boolean,
    fallback: PalettePreviewSwatches,
): PalettePreviewSwatches {
    val key = remember(generator, seedSource, customSeedColor, imagePalette, imageSeedHash, systemTheme, isDark) {
        themeColorSchemeCacheKey(
            generator = generator,
            seedSource = seedSource,
            customSeedColor = customSeedColor,
            imagePalette = imagePalette,
            imageSeedHash = imageSeedHash,
            systemTheme = systemTheme,
            isDark = isDark,
        )
    }
    val cached = cachedThemeColorScheme(key)?.toPreviewSwatches()
    val asyncValue by produceState(initialValue = cached, key1 = key) {
        if (cached != null) {
            value = cached
            return@produceState
        }
        val computed = getOrComputeThemeColorScheme(key) {
            generateThemeColorScheme(
                generator = generator,
                seedSource = seedSource,
                customSeedColor = customSeedColor,
                imagePalette = imagePalette,
                imageSeedHash = imageSeedHash,
                systemTheme = systemTheme,
                isDark = isDark,
            )
        }
        value = computed.toPreviewSwatches()
    }
    val resolved = cached ?: asyncValue ?: fallback
    val animatedPrimary = rememberAnimatedPaletteSwatch(resolved.primary, "PalettePreviewPrimary")
    val animatedSecondary = rememberAnimatedPaletteSwatch(resolved.secondary, "PalettePreviewSecondary")
    val animatedTertiary = rememberAnimatedPaletteSwatch(resolved.tertiary, "PalettePreviewTertiary")
    return PalettePreviewSwatches(animatedPrimary, animatedSecondary, animatedTertiary)
}

@Composable
private fun rememberAnimatedPaletteSwatch(target: Color, label: String): Color {
    val color by animateColorAsState(
        targetValue = target,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = label,
    )
    return color
}

@Composable
internal fun PaletteGeneratorSection(
    selected: AppThemeGenerator,
    seedSource: AppThemeSeedSource,
    customSeedColor: Color,
    imagePalette: Palette?,
    imageSeedHash: Int,
    systemTheme: PlatformSystemTheme?,
    isDark: Boolean,
    onSelect: (AppThemeGenerator) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Palette style",
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            Text(
                text = selected.label,
                style = typography.bodySmall,
                color = colorScheme.primary,
            )
        }
        val fallbackSwatches = PalettePreviewSwatches(
            primary = colorScheme.primary,
            secondary = colorScheme.secondary,
            tertiary = colorScheme.tertiary,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            AppThemeGenerator.entries.forEach { generator ->
                val swatches = rememberPalettePreviewSwatches(
                    generator = generator,
                    seedSource = seedSource,
                    customSeedColor = customSeedColor,
                    imagePalette = imagePalette,
                    imageSeedHash = imageSeedHash,
                    systemTheme = systemTheme,
                    isDark = isDark,
                    fallback = fallbackSwatches,
                )
                PaletteGeneratorOption(
                    label = generator.label,
                    primary = swatches.primary,
                    secondary = swatches.secondary,
                    tertiary = swatches.tertiary,
                    isSelected = generator == selected,
                    onClick = { onSelect(generator) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PaletteGeneratorOption(
    label: String,
    primary: Color,
    secondary: Color,
    tertiary: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val labelColor = if (isSelected) colorScheme.primary else colorScheme.onSurfaceVariant
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .semantics {
                role = Role.RadioButton
                selected = isSelected
                contentDescription = label
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TriColorPaletteCircle(
            primary = primary,
            secondary = secondary,
            tertiary = tertiary,
            isSelected = isSelected,
            size = 54.dp,
        )
        Text(
            text = label,
            style = typography.labelSmall,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = labelColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun TriColorPaletteCircle(
    primary: Color,
    secondary: Color,
    tertiary: Color,
    isSelected: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val ringColor = if (isSelected) colorScheme.primary else colorScheme.outlineVariant.copy(alpha = 0.45f)
    val surfaceGapColor = LocalSurfaceColor.current
    val badgeBg = colorScheme.surface
    val badgeCheckTint = colorScheme.primary

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val ringStroke = if (isSelected) 2.5.dp.toPx() else 1.dp.toPx()
            drawCircle(
                color = ringColor,
                radius = (this.size.minDimension - ringStroke) / 2f,
                style = Stroke(width = ringStroke),
            )
            val inset = 4.5.dp.toPx()
            val arcDiameter = (this.size.minDimension - inset * 2f).coerceAtLeast(1f)
            val topLeft = Offset(inset, inset)
            val arcSize = Size(arcDiameter, arcDiameter)

            drawArc(
                color = primary,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = topLeft,
                size = arcSize,
            )
            drawArc(
                color = secondary,
                startAngle = 90f,
                sweepAngle = 90f,
                useCenter = true,
                topLeft = topLeft,
                size = arcSize,
            )
            drawArc(
                color = tertiary,
                startAngle = 0f,
                sweepAngle = 90f,
                useCenter = true,
                topLeft = topLeft,
                size = arcSize,
            )

            val dividerWidth = 1.5.dp.toPx()
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            drawLine(
                color = surfaceGapColor,
                start = Offset(inset, cy),
                end = Offset(this.size.width - inset, cy),
                strokeWidth = dividerWidth,
            )
            drawLine(
                color = surfaceGapColor,
                start = Offset(cx, cy),
                end = Offset(cx, this.size.height - inset),
                strokeWidth = dividerWidth,
            )
        }
        if (isSelected) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    tint = badgeCheckTint,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

package dev.brahmkshatriya.echo.app.ui.theme

import androidx.compose.animation.core.snap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.isUnspecified
import com.kmpalette.palette.graphics.Palette
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.material3.dynamicColorScheme
import com.materialkolor.material3.ktx.animateColorScheme
import dev.brahmkshatriya.echo.app.platform.deviceMotionAccess
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.AppSettingsStore
import dev.brahmkshatriya.echo.app.settings.AppThemeGenerator
import dev.brahmkshatriya.echo.app.settings.AppThemeMode
import dev.brahmkshatriya.echo.app.settings.AppThemeSeedSource
import dev.brahmkshatriya.echo.app.settings.DynamicPageColorMode
import dev.brahmkshatriya.echo.app.settings.LocalAppSettings
import dev.brahmkshatriya.echo.app.settings.SerializablePaletteSwatch
import dev.brahmkshatriya.echo.app.settings.rememberAppSettingsStore
import dev.brahmkshatriya.echo.app.ui.LocalPlaybackComponent
import dev.brahmkshatriya.echo.app.ui.components.FluidShaderBackground
import dev.brahmkshatriya.echo.app.ui.components.FLUID_SHADER_GRAIN_INTENSITY
import dev.brahmkshatriya.echo.app.ui.components.LIGHT_FLUID_SATURATION
import dev.brahmkshatriya.echo.app.ui.components.WavyGrainyShader
import dev.brahmkshatriya.echo.app.ui.components.fluidArtworkBounds
import dev.brahmkshatriya.echo.app.ui.components.fluidColorGrade
import dev.brahmkshatriya.echo.app.ui.components.fluidToneRange
import dev.brahmkshatriya.echo.app.ui.components.vibrantFluidColor
import dev.brahmkshatriya.echo.app.ui.feed.parseHexColorOrNull
import dev.brahmkshatriya.echo.app.ui.player.LocalKineticShapesEnabled
import dev.brahmkshatriya.echo.app.ui.player.LocalMotionEffects
import dev.brahmkshatriya.echo.app.ui.player.MotionEffectsSettings
import dev.brahmkshatriya.echo.app.ui.player.artwork.artworkColorScheme
import dev.brahmkshatriya.echo.app.ui.player.artwork.dominantSeedColor
import dev.brahmkshatriya.echo.app.ui.player.artwork.echoColorScheme
import dev.brahmkshatriya.echo.app.ui.player.artwork.echoSystemColorScheme
import dev.brahmkshatriya.echo.app.ui.player.artwork.fluidPrimaryColor
import dev.brahmkshatriya.echo.app.ui.player.artwork.lightFluidAccent
import dev.brahmkshatriya.echo.app.ui.player.artwork.rememberPlayerArtwork
import dev.brahmkshatriya.echo.app.ui.player.artwork.seededCategorySeed
import dev.brahmkshatriya.echo.models.ImageSource
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@Immutable
data class PlatformSystemTheme(
    val primaryColor: Color,
    val secondaryColor: Color? = null,
    val tertiaryColor: Color? = null,
    val colorScheme: (dark: Boolean) -> ColorScheme,
)

val LocalDensityMultiplier = compositionLocalOf { 1f }
val LocalFontScaleMultiplier = compositionLocalOf { 1f }
val LocalCustomTheme = compositionLocalOf<ColorScheme?> { null }
val LocalPlatformSystemTheme = compositionLocalOf<PlatformSystemTheme?> { null }
val LocalOnDarkThemeChanged = compositionLocalOf<((dark: Boolean) -> Unit)?> { null }
val LocalWindowBackgroundController = compositionLocalOf<WindowBackgroundController?> { null }
val LocalIsDarkTheme = compositionLocalOf { true }

internal const val WINDOW_BACKGROUND_PRIORITY_APP = 0
internal const val WINDOW_BACKGROUND_PRIORITY_PAGE = 1
internal const val WINDOW_BACKGROUND_PRIORITY_PLAYER = 2

@Stable
class WindowBackgroundController(
    private val onApplyColor: (argb: Int) -> Unit,
) {
    private data class Entry(val token: Any, val priority: Int, val argb: Int)

    private val entries = mutableListOf<Entry>()

    fun set(token: Any, priority: Int, argb: Int) {
        val index = entries.indexOfFirst { it.token === token }
        val entry = Entry(token = token, priority = priority, argb = argb)
        if (index >= 0) {
            entries[index] = entry
        } else {
            entries.add(entry)
        }
        applyTop()
    }

    fun clear(token: Any) {
        val index = entries.indexOfFirst { it.token === token }
        if (index >= 0) {
            entries.removeAt(index)
            applyTop()
        }
    }

    private fun applyTop() {
        var top: Entry? = null
        for (entry in entries) {
            if (top == null || entry.priority >= top.priority) {
                top = entry
            }
        }
        top?.argb?.let(onApplyColor)
    }
}

@Composable
internal fun SyncWindowBackgroundColor(
    color: Color?,
    priority: Int = WINDOW_BACKGROUND_PRIORITY_APP,
) {
    val controller = LocalWindowBackgroundController.current ?: return
    val token = remember { Any() }
    val argb = color?.takeIf { it != Color.Unspecified && it.alpha >= 1f }?.toArgb()
    DisposableEffect(controller, token) {
        onDispose { controller.clear(token) }
    }
    SideEffect {
        if (argb != null) controller.set(token, priority, argb)
        else controller.clear(token)
    }
}
val LocalAppColorScheme = compositionLocalOf<ColorScheme?> { null }
val LocalThemeGenerator = compositionLocalOf { AppThemeGenerator.Echo }
val LocalDynamicPageColorMode = compositionLocalOf { DynamicPageColorMode.PageArtwork }

// Palette generation uses the destination, rather than every animated theme frame.
val LocalAppTargetColorScheme = compositionLocalOf<ColorScheme?> { null }
val LocalColorSourceTargetColorScheme = compositionLocalOf<ColorScheme?> { null }
val LocalCustomTypography = compositionLocalOf<Typography?> { null }
val LocalSurfaceColor = compositionLocalOf { Color.Unspecified }

private const val MIN_SCALE_MULTIPLIER = 0.5f
private const val MAX_SCALE_MULTIPLIER = 3f
private const val MIN_DENSITY_VALUE = 0.1f

@Immutable
private data class ThemeSettingsSlice(
    val themeMode: AppThemeMode,
    val useCustomTheme: Boolean,
    val themeSeedSource: AppThemeSeedSource,
    val themeGenerator: AppThemeGenerator,
    val dynamicPageColorMode: DynamicPageColorMode,
    val customSeedArgb: Long,
    val seedImageSwatches: List<SerializablePaletteSwatch>,
    val amoledEnabled: Boolean,
    val bouncyAnimationsEnabled: Boolean,
) {
    val customSeedColor: Color
        get() = Color(customSeedArgb)
}

@Composable
fun EchoTheme(
    content: @Composable () -> Unit,
) {
    val settingsStore = LocalAppSettings.current ?: rememberAppSettingsStore()
    val rawDensityMultiplier = LocalDensityMultiplier.current * settingsStore.snapshot.uiZoomMultiplier
    val densityMultiplier = if (rawDensityMultiplier.isFinite()) {
        rawDensityMultiplier.coerceIn(MIN_SCALE_MULTIPLIER, MAX_SCALE_MULTIPLIER)
    } else {
        1f
    }
    val rawFontScaleMultiplier = LocalFontScaleMultiplier.current
    val fontScaleMultiplier = if (rawFontScaleMultiplier.isFinite()) {
        rawFontScaleMultiplier.coerceIn(MIN_SCALE_MULTIPLIER, MAX_SCALE_MULTIPLIER)
    } else {
        1f
    }
    val baseDensity = LocalDensity.current
    val parentWindowInfo = LocalWindowInfo.current
    val scaledDensity = remember(baseDensity, densityMultiplier, fontScaleMultiplier) {
        Density(
            density = (baseDensity.density * densityMultiplier).coerceAtLeast(MIN_DENSITY_VALUE),
            fontScale = (baseDensity.fontScale * fontScaleMultiplier).coerceAtLeast(MIN_DENSITY_VALUE),
        )
    }
    val scaledWindowInfo = remember(parentWindowInfo, densityMultiplier) {
        if (densityMultiplier == 1f) {
            parentWindowInfo
        } else {
            ScaledWindowInfo(parentWindowInfo, densityMultiplier)
        }
    }
    CompositionLocalProvider(
        LocalDensity provides scaledDensity,
        LocalWindowInfo provides scaledWindowInfo,
    ) {
        EchoThemeContent(settingsStore = settingsStore, content = content)
    }
}

private class ScaledWindowInfo(
    private val delegate: WindowInfo,
    private val densityMultiplier: Float,
) : WindowInfo by delegate {
    override val containerDpSize: DpSize
        get() {
            val size = delegate.containerDpSize
            if (size == DpSize.Unspecified) return size
            return DpSize(
                width = if (size.width.isUnspecified) size.width else size.width / densityMultiplier,
                height = if (size.height.isUnspecified) size.height else size.height / densityMultiplier,
            )
        }
}

@Composable
private fun EchoThemeContent(
    settingsStore: AppSettingsStore,
    content: @Composable () -> Unit,
) {
    val themeSettings by remember(settingsStore) {
        derivedStateOf {
            val s = settingsStore.snapshot
            ThemeSettingsSlice(
                themeMode = s.themeMode,
                useCustomTheme = s.useCustomTheme,
                themeSeedSource = s.themeSeedSource,
                themeGenerator = s.themeGenerator,
                dynamicPageColorMode = s.dynamicPageColorMode,
                customSeedArgb = s.customSeedArgb,
                seedImageSwatches = s.seedImageSwatches,
                amoledEnabled = s.amoledEnabled,
                bouncyAnimationsEnabled = s.bouncyAnimationsEnabled,
            )
        }
    }

    val songItemTheme = remember(settingsStore) {
        settingsStore.stateFor(
            getter = AppSettingsSnapshot::songItemTheme,
            setter = { s, v -> s.copy(songItemTheme = v) },
        )
    }
    val playerColorSource = remember(settingsStore) {
        settingsStore.stateFor(
            getter = AppSettingsSnapshot::playerColorSource,
            setter = { s, v -> s.copy(playerColorSource = v) },
        )
    }
    val amoledEnabled = remember(settingsStore) {
        settingsStore.stateFor(
            getter = AppSettingsSnapshot::amoledEnabled,
            setter = { s, v -> s.copy(amoledEnabled = v) },
        )
    }
    val kineticShapesEnabled = remember(settingsStore) {
        settingsStore.stateFor(
            getter = AppSettingsSnapshot::kineticShapesEnabled,
            setter = { s, v -> s.copy(kineticShapesEnabled = v) },
        )
    }
    val motionPreference = remember(settingsStore) {
        settingsStore.stateFor(
            getter = AppSettingsSnapshot::motionEffectsEnabled,
            setter = { s, v -> s.copy(motionEffectsEnabled = v) },
        )
    }
    val motionAccess = deviceMotionAccess()
    val motionEffects = remember(motionAccess, motionPreference) {
        MotionEffectsSettings(motionAccess, motionPreference)
    }
    val systemDarkTheme = isSystemInDarkTheme()
    val isDarkTheme = when (themeSettings.themeMode) {
        AppThemeMode.System -> systemDarkTheme
        AppThemeMode.Light -> false
        AppThemeMode.Dark -> true
    }
    val onDarkThemeChanged = LocalOnDarkThemeChanged.current
    LaunchedEffect(onDarkThemeChanged, isDarkTheme) {
        onDarkThemeChanged?.invoke(isDarkTheme)
    }
    val customTheme = LocalCustomTheme.current
    val systemTheme = LocalPlatformSystemTheme.current
    val imagePalette = remember(themeSettings.seedImageSwatches) {
        themeSettings.seedImageSwatches.toPaletteOrNull()
    }
    val imageSeedHash = remember(themeSettings.seedImageSwatches) {
        themeSettings.seedImageSwatches.hashCode()
    }
    val colorSourceBaseScheme = when {
        customTheme != null -> customTheme
        !themeSettings.useCustomTheme && systemTheme != null ->
            remember(systemTheme, isDarkTheme) { systemTheme.colorScheme(isDarkTheme) }
        else -> remember(
            themeSettings.themeGenerator,
            themeSettings.themeSeedSource,
            themeSettings.customSeedArgb,
            imagePalette,
            imageSeedHash,
            systemTheme,
            isDarkTheme,
        ) {
            val cacheKey = themeColorSchemeCacheKey(
                generator = themeSettings.themeGenerator,
                seedSource = themeSettings.themeSeedSource,
                customSeedColor = themeSettings.customSeedColor,
                imagePalette = imagePalette,
                imageSeedHash = imageSeedHash,
                systemTheme = systemTheme,
                isDark = isDarkTheme,
            )
            cachedThemeColorScheme(cacheKey) ?: generateThemeColorScheme(
                generator = themeSettings.themeGenerator,
                seedSource = themeSettings.themeSeedSource,
                customSeedColor = themeSettings.customSeedColor,
                imagePalette = imagePalette,
                imageSeedHash = imageSeedHash,
                systemTheme = systemTheme,
                isDark = isDarkTheme,
            ).also { putCachedThemeColorScheme(cacheKey, it) }
        }
    }
    val playerArtworkBaseScheme = if (
        customTheme == null &&
        themeSettings.dynamicPageColorMode == DynamicPageColorMode.PlayerArtwork
    ) {
        rememberPlayerArtworkPageScheme(
            generator = themeSettings.themeGenerator,
            isDark = isDarkTheme,
        )
    } else {
        null
    }
    val baseColorScheme = playerArtworkBaseScheme ?: colorSourceBaseScheme
    val amoledColorSourceScheme by remember(colorSourceBaseScheme, isDarkTheme) {
        lazy { colorSourceBaseScheme.withAmoledSurfaces(isDarkTheme) }
    }
    val colorSourceTargetScheme = if (themeSettings.amoledEnabled) {
        amoledColorSourceScheme
    } else {
        colorSourceBaseScheme
    }
    val amoledColorScheme by remember(baseColorScheme, isDarkTheme) {
        lazy { baseColorScheme.withAmoledSurfaces(isDarkTheme) }
    }
    val targetColorScheme = if (themeSettings.amoledEnabled) amoledColorScheme else baseColorScheme
    SyncWindowBackgroundColor(
        color = targetColorScheme.surfaceContainer,
        priority = WINDOW_BACKGROUND_PRIORITY_APP,
    )
    val colorScheme = animateThemeChanges(targetColorScheme)
    val typography = LocalCustomTypography.current ?: googleSansTypography()
    val appMotionScheme = remember(themeSettings.bouncyAnimationsEnabled) {
        if (themeSettings.bouncyAnimationsEnabled) MotionScheme.expressive() else MotionScheme.standard()
    }
    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = appMotionScheme,
        typography = typography
    ) {
        Surface(color = colorScheme.surfaceContainer) {
            val bg = colorScheme.surface
            CompositionLocalProvider(
                LocalAppSettings provides settingsStore,
                LocalIsDarkTheme provides isDarkTheme,
                LocalSurfaceColor provides bg,
                LocalAppColorScheme provides colorScheme,
                LocalAppTargetColorScheme provides targetColorScheme,
                LocalColorSourceTargetColorScheme provides colorSourceTargetScheme,
                LocalThemeGenerator provides themeSettings.themeGenerator,
                LocalDynamicPageColorMode provides themeSettings.dynamicPageColorMode,
                LocalSongItemTheme provides songItemTheme,
                LocalPlayerColorSource provides playerColorSource,
                LocalAmoledEnabled provides amoledEnabled,
                LocalKineticShapesEnabled provides kineticShapesEnabled,
                LocalMotionEffects provides motionEffects,
            ) { content() }
        }
    }
}

private fun <T> AppSettingsStore.stateFor(
    getter: (AppSettingsSnapshot) -> T,
    setter: (AppSettingsSnapshot, T) -> AppSettingsSnapshot,
): MutableState<T> {
    val derived = derivedStateOf { getter(snapshot) }
    return object : MutableState<T> {
        override var value: T
            get() = derived.value
            set(newValue) {
                update { setter(it, newValue) }
            }

        override fun component1(): T = value

        override fun component2(): (T) -> Unit = { value = it }
    }
}

internal fun List<SerializablePaletteSwatch>.toPaletteOrNull(): Palette? {
    if (isEmpty()) return null
    val swatches = mapNotNull { item ->
        if (item.population > 0) Palette.Swatch(item.argb, item.population) else null
    }
    return if (swatches.isEmpty()) null else Palette.from(swatches)
}

internal fun generatePaletteColorScheme(
    generator: AppThemeGenerator,
    palette: Palette,
    seedHash: Int,
    isDark: Boolean,
    fallbackSeed: Color = Primary,
): ColorScheme {
    if (generator == AppThemeGenerator.Echo) {
        return palette.artworkColorScheme(dark = isDark, artworkSeed = seedHash)
    }
    return generateSeedColorScheme(
        generator = generator,
        seedColor = palette.dominantSeedColor(fallback = fallbackSeed),
        isDark = isDark,
    )
}

internal fun generateSeedColorScheme(
    generator: AppThemeGenerator,
    seedColor: Color,
    isDark: Boolean,
): ColorScheme {
    if (generator == AppThemeGenerator.Echo) {
        return seedColor.echoColorScheme(dark = isDark)
    }
    val paletteStyle = when (generator) {
        AppThemeGenerator.TonalSpot -> PaletteStyle.TonalSpot
        AppThemeGenerator.Expressive -> PaletteStyle.Expressive
        AppThemeGenerator.Rainbow -> PaletteStyle.Rainbow
        AppThemeGenerator.Content -> PaletteStyle.Content
        AppThemeGenerator.Echo -> PaletteStyle.TonalSpot
    }
    return dynamicColorScheme(
        seedColor = seedColor,
        isDark = isDark,
        style = paletteStyle,
        specVersion = ColorSpec.SpecVersion.SPEC_2025,
    )
}

private const val MAX_THEME_COLOR_SCHEME_CACHE_ENTRIES = 64

internal data class ThemeColorSchemeCacheKey(
    val generator: AppThemeGenerator,
    val seedSource: AppThemeSeedSource,
    val customSeedArgb: Int,
    val imageSeedHash: Int,
    val systemPrimaryArgb: Int?,
    val systemSecondaryArgb: Int?,
    val systemTertiaryArgb: Int?,
    val isDark: Boolean,
)

@OptIn(ExperimentalAtomicApi::class)
private val ThemeColorSchemeCache = AtomicReference<Map<ThemeColorSchemeCacheKey, ColorScheme>>(emptyMap())

internal fun themeColorSchemeCacheKey(
    generator: AppThemeGenerator,
    seedSource: AppThemeSeedSource,
    customSeedColor: Color,
    imagePalette: Palette?,
    imageSeedHash: Int,
    systemTheme: PlatformSystemTheme?,
    isDark: Boolean,
): ThemeColorSchemeCacheKey = ThemeColorSchemeCacheKey(
    generator = generator,
    seedSource = seedSource,
    customSeedArgb = customSeedColor.toArgb(),
    imageSeedHash = if (imagePalette != null) imageSeedHash else 0,
    systemPrimaryArgb = systemTheme?.primaryColor?.toArgb(),
    systemSecondaryArgb = systemTheme?.secondaryColor?.toArgb(),
    systemTertiaryArgb = systemTheme?.tertiaryColor?.toArgb(),
    isDark = isDark,
)

@OptIn(ExperimentalAtomicApi::class)
internal fun cachedThemeColorScheme(key: ThemeColorSchemeCacheKey): ColorScheme? =
    ThemeColorSchemeCache.load()[key]

@OptIn(ExperimentalAtomicApi::class)
internal fun putCachedThemeColorScheme(key: ThemeColorSchemeCacheKey, scheme: ColorScheme) {
    while (true) {
        val current = ThemeColorSchemeCache.load()
        if (current[key] === scheme) return
        val next = LinkedHashMap<ThemeColorSchemeCacheKey, ColorScheme>(current.size + 1)
        next.putAll(current)
        if (next.size >= MAX_THEME_COLOR_SCHEME_CACHE_ENTRIES && key !in next) {
            next.remove(next.keys.first())
        }
        next[key] = scheme
        if (ThemeColorSchemeCache.compareAndSet(current, next)) return
    }
}

internal fun generateThemeColorScheme(
    generator: AppThemeGenerator,
    seedSource: AppThemeSeedSource,
    customSeedColor: Color,
    imagePalette: Palette?,
    imageSeedHash: Int,
    systemTheme: PlatformSystemTheme?,
    isDark: Boolean,
): ColorScheme {
    val effectiveSource = when (seedSource) {
        AppThemeSeedSource.System -> if (systemTheme != null) AppThemeSeedSource.System else AppThemeSeedSource.Color
        AppThemeSeedSource.Image -> if (imagePalette != null) AppThemeSeedSource.Image else AppThemeSeedSource.Color
        AppThemeSeedSource.Color -> AppThemeSeedSource.Color
    }
    if (effectiveSource == AppThemeSeedSource.Image && imagePalette != null) {
        return generatePaletteColorScheme(
            generator = generator,
            palette = imagePalette,
            seedHash = imageSeedHash,
            isDark = isDark,
            fallbackSeed = customSeedColor,
        )
    }
    if (effectiveSource == AppThemeSeedSource.System && systemTheme != null) {
        if (generator == AppThemeGenerator.Echo) {
            return echoSystemColorScheme(
                primary = systemTheme.primaryColor,
                secondary = systemTheme.secondaryColor,
                tertiary = systemTheme.tertiaryColor,
                dark = isDark,
            )
        }
        return generateSeedColorScheme(generator = generator, seedColor = systemTheme.primaryColor, isDark = isDark)
    }
    return generateSeedColorScheme(generator = generator, seedColor = customSeedColor, isDark = isDark)
}

/**
 * Dynamically themes an opened media or feed page from its artwork or the active player artwork
 * according to [LocalDynamicPageColorMode], using the shared [LocalThemeGenerator].
 */
@Composable
internal fun DynamicPageTheme(
    palette: Palette?,
    source: ImageSource? = null,
    hexColor: String? = null,
    seededFallbackKey: Int? = null,
    mediaSeed: Int,
    content: @Composable (containerColor: Color) -> Unit,
) {
    val mode = LocalDynamicPageColorMode.current
    if (mode != DynamicPageColorMode.PageArtwork) {
        content(Color.Transparent)
        return
    }
    val generator = LocalThemeGenerator.current
    val isDark = LocalIsDarkTheme.current
    val amoled = LocalAmoledEnabled.current.value
    val appScheme = LocalAppColorScheme.current ?: LocalAppTargetColorScheme.current
    val pageBaseScheme = remember(palette, source, hexColor, seededFallbackKey, mediaSeed, generator, isDark) {
        resolveDynamicPageScheme(
            palette = palette,
            source = source,
            hexColor = hexColor,
            seededFallbackKey = seededFallbackKey,
            mediaSeed = mediaSeed,
            generator = generator,
            isDark = isDark,
        )
    }
    val targetScheme = remember(pageBaseScheme, amoled, isDark) {
        if (pageBaseScheme == null) {
            null
        } else if (amoled) {
            pageBaseScheme.withAmoledSurfaces(isDark)
        } else {
            pageBaseScheme
        }
    }
    val fallbackScheme = appScheme ?: MaterialTheme.colorScheme
    val effectiveTarget = targetScheme ?: fallbackScheme
    val animatedScheme = animateThemeChanges(effectiveTarget, animate = appScheme != null)
    val effectiveSurface = if (targetScheme == null) LocalSurfaceColor.current else animatedScheme.surface
    val effectiveTargetLocal = targetScheme ?: LocalAppTargetColorScheme.current
    val containerColor = if (targetScheme == null) Color.Transparent else animatedScheme.surfaceContainer
    SyncWindowBackgroundColor(
        color = targetScheme?.surfaceContainer,
        priority = WINDOW_BACKGROUND_PRIORITY_PAGE,
    )
    MaterialExpressiveTheme(colorScheme = animatedScheme) {
        CompositionLocalProvider(
            LocalSurfaceColor provides effectiveSurface,
            LocalAppTargetColorScheme provides effectiveTargetLocal,
        ) {
            content(containerColor)
        }
    }
}

@Composable
private fun rememberPlayerArtworkPageScheme(
    generator: AppThemeGenerator,
    isDark: Boolean,
): ColorScheme? {
    val currentArtworkUri = LocalPlaybackComponent.current.session.currentMedia?.artworkUri
    val prepared = rememberPlayerArtwork(
        model = currentArtworkUri,
        generateTheme = true,
    )
    val playerPalette = prepared?.palette ?: return null
    val artworkSeed = currentArtworkUri.hashCode()
    return remember(playerPalette, artworkSeed, generator, isDark) {
        generatePaletteColorScheme(
            generator = generator,
            palette = playerPalette,
            seedHash = artworkSeed,
            isDark = isDark,
        )
    }
}

private fun resolveDynamicPageScheme(
    palette: Palette?,
    source: ImageSource?,
    hexColor: String?,
    seededFallbackKey: Int?,
    mediaSeed: Int,
    generator: AppThemeGenerator,
    isDark: Boolean,
): ColorScheme? {
    if (palette != null) {
        return generatePaletteColorScheme(
            generator = generator,
            palette = palette,
            seedHash = mediaSeed,
            isDark = isDark,
        )
    }
    val explicitColor = when {
        source is ImageSource.HexColor -> parseHexColorOrNull(source.hex)
        !hexColor.isNullOrBlank() -> parseHexColorOrNull(hexColor)
        seededFallbackKey != null -> seededCategorySeed(seededFallbackKey).color
        else -> null
    } ?: return null
    return generateSeedColorScheme(
        generator = generator,
        seedColor = explicitColor,
        isDark = isDark,
    )
}

/** Initial colors need no animation controllers; mount them only for an actual theme change. */
@Composable
internal fun animateThemeChanges(target: ColorScheme, animate: Boolean = true): ColorScheme {
    var previousTarget by remember { mutableStateOf(target) }
    var animationMounted by remember { mutableStateOf(false) }
    if (!animationMounted && (previousTarget === target || !animate)) {
        SideEffect { previousTarget = target }
        return target
    }
    val displayed = animateColorScheme(
        if (animationMounted) target else previousTarget,
        animationSpec = { if (animate) motionScheme.defaultEffectsSpec() else snap() },
    )
    if (!animationMounted) {
        SideEffect {
            animationMounted = true
            previousTarget = target
        }
    }
    return displayed
}

@Composable
fun ShaderBG(
    colorScheme: ColorScheme,
    artwork: ImageBitmap? = null,
    useArtworkColors: Boolean = true,
    visibleHeight: ((totalHeightPx: Float, density: Density) -> Float)? = null,
) {
    val dark = LocalIsDarkTheme.current
    val vividPaletteFlow = !dark && !useArtworkColors
    val artworkInfluence = when {
        useArtworkColors -> 1f
        dark -> 0.45f
        else -> 0.60f
    }
    val bounds = remember(artwork) { fluidArtworkBounds(artwork) }
    val primaryContainer = colorScheme.primaryContainer
    val mainColor = remember(primaryContainer, dark) {
        val color = primaryContainer.fluidPrimaryColor(dark)
        if (dark) color.vibrantFluidColor() else color.vibrantFluidColor(LIGHT_FLUID_SATURATION)
    }

    fun Color.fluidAccent() =
        if (dark) vibrantFluidColor() else vibrantFluidColor(
            LIGHT_FLUID_SATURATION,
            shadowLift = 0.18f
        )

    val secondaryColor =
        remember(colorScheme.secondaryContainer, colorScheme.secondary, dark, vividPaletteFlow) {
            if (vividPaletteFlow) colorScheme.secondary.lightFluidAccent(0.78)
            else colorScheme.secondaryContainer.fluidAccent()
        }
    val tertiaryColor =
        remember(colorScheme.tertiaryContainer, colorScheme.tertiary, dark, vividPaletteFlow) {
            if (vividPaletteFlow) colorScheme.tertiary.lightFluidAccent(0.84)
            else colorScheme.tertiaryContainer.fluidAccent()
        }
    val text = colorScheme.onSurfaceVariant
    val tones = remember(text, dark) { fluidToneRange(text, dark) }
    val grade = remember(
        bounds,
        primaryContainer,
        mainColor,
        secondaryColor,
        tertiaryColor,
        text,
        dark,
        artworkInfluence
    ) {
        fluidColorGrade(
            bounds, primaryContainer, mainColor, secondaryColor,
            tertiaryColor, text, dark, artworkInfluence,
        )
    }
    val base = grade.apply(mainColor)
    val secondary = grade.apply(secondaryColor)
    val tertiary = grade.apply(tertiaryColor)
    val perlinCloud = remember {
        WavyGrainyShader(
            base,
            secondary,
            tertiary,
            grainIntensity = FLUID_SHADER_GRAIN_INTENSITY,
            artworkGrade = grade,
            vividPaletteFlow = vividPaletteFlow,
            tones = tones,
        )
    }
    SideEffect {
        perlinCloud.changeColor(
            base,
            secondary,
            tertiary,
            artworkGrade = grade,
            vividPaletteFlow = vividPaletteFlow,
            tones = tones,
        )
    }
    val fallback = remember(base, secondary, tertiary) {
        Brush.verticalGradient(0f to base, 0.72f to secondary, 1f to tertiary)
    }
    FluidShaderBackground(
        modifier = Modifier.fillMaxSize(),
        shader = perlinCloud,
        fallback = fallback,
        artwork = artwork,
        artworkInfluence = artworkInfluence,
        visibleHeight = visibleHeight,
    )
}

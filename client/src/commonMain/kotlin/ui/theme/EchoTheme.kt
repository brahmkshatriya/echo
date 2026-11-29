package dev.brahmkshatriya.echo.app.ui.theme

import androidx.compose.animation.core.snap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.material3.ktx.animateColorScheme
import com.materialkolor.material3.rememberDynamicMaterialThemeState
import dev.brahmkshatriya.echo.app.platform.deviceMotionAccess
import dev.brahmkshatriya.echo.app.ui.components.FluidShaderBackground
import dev.brahmkshatriya.echo.app.ui.components.FluidShaderGrainIntensity
import dev.brahmkshatriya.echo.app.ui.components.LightFluidSaturation
import dev.brahmkshatriya.echo.app.ui.components.WavyGrainyShader
import dev.brahmkshatriya.echo.app.ui.components.fluidArtworkBounds
import dev.brahmkshatriya.echo.app.ui.components.fluidColorGrade
import dev.brahmkshatriya.echo.app.ui.components.fluidToneRange
import dev.brahmkshatriya.echo.app.ui.components.vibrantFluidColor
import dev.brahmkshatriya.echo.app.ui.player.LocalFftInterpolation
import dev.brahmkshatriya.echo.app.ui.player.LocalKineticShapesEnabled
import dev.brahmkshatriya.echo.app.ui.player.LocalMotionEffects
import dev.brahmkshatriya.echo.app.ui.player.MotionEffectsSettings
import dev.brahmkshatriya.echo.app.ui.player.artwork.fluidPrimaryColor
import dev.brahmkshatriya.echo.app.ui.player.artwork.lightFluidAccent

val LocalDensityMultiplier = compositionLocalOf { 1f }
val LocalFontScaleMultiplier = compositionLocalOf { 1f }
val LocalCustomTheme = compositionLocalOf<ColorScheme?> { null }
val LocalAppColorScheme = compositionLocalOf<ColorScheme?> { null }

// Palette generation uses the destination, rather than every animated theme frame.
val LocalAppTargetColorScheme = compositionLocalOf<ColorScheme?> { null }
val LocalCustomTypography = compositionLocalOf<Typography?> { null }
val LocalSurfaceColor = compositionLocalOf { Color.Unspecified }

@Composable
fun EchoTheme(
    content: @Composable () -> Unit,
) = CompositionLocalProvider(
    LocalDensity provides LocalDensity.current.run {
        Density(
            density = density * LocalDensityMultiplier.current,
            fontScale = fontScale * LocalFontScaleMultiplier.current
        )
    }
) {
    val songItemTheme = rememberSaveable(
        stateSaver = Saver(
            save = { it.name },
            restore = { SongItemTheme.valueOf(it) },
        ),
    ) { mutableStateOf(SongItemTheme.Colorful) }
    val playerColorSource = rememberSaveable(
        stateSaver = Saver(
            save = { it.name }, restore = { PlayerColorSource.valueOf(it) },
        ),
    ) { mutableStateOf(PlayerColorSource.CoverArt) }
    val amoledEnabled = rememberSaveable { mutableStateOf(false) }
    val fftInterpolation = rememberSaveable { mutableStateOf(true) }
    val kineticShapesEnabled = rememberSaveable { mutableStateOf(true) }
    val motionPreference = rememberSaveable { mutableStateOf(true) }
    val motionAccess = deviceMotionAccess()
    val motionEffects = remember(motionAccess, motionPreference) {
        MotionEffectsSettings(motionAccess, motionPreference)
    }
    val isDarkTheme = isSystemInDarkTheme()
    val customTheme = LocalCustomTheme.current
    val baseColorScheme = customTheme ?: rememberDynamicMaterialThemeState(
        seedColor = Primary,
        isDark = isDarkTheme,
        style = PaletteStyle.FruitSalad,
        specVersion = ColorSpec.SpecVersion.SPEC_2021,
        primary = Primary,
        secondary = Secondary,
        tertiary = Tertiary,
    ).colorScheme
    val amoledColorScheme by remember(baseColorScheme, isDarkTheme) {
        lazy { baseColorScheme.withAmoledSurfaces(isDarkTheme) }
    }
    val targetColorScheme = if (amoledEnabled.value) amoledColorScheme else baseColorScheme
    val colorScheme = animateThemeChanges(targetColorScheme)
    val typography = LocalCustomTypography.current ?: googleSansTypography()
    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = typography
    ) {
        Surface(color = colorScheme.surfaceContainer) {
//            val bg = Color.Black.copy(0.33f)
            val bg = colorScheme.surface
            CompositionLocalProvider(
                LocalSurfaceColor provides bg,
                LocalAppColorScheme provides colorScheme,
                LocalAppTargetColorScheme provides targetColorScheme,
                LocalSongItemTheme provides songItemTheme,
                LocalPlayerColorSource provides playerColorSource,
                LocalAmoledEnabled provides amoledEnabled,
                LocalFftInterpolation provides fftInterpolation,
                LocalKineticShapesEnabled provides kineticShapesEnabled,
                LocalMotionEffects provides motionEffects,
            ) { content() }
        }
    }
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
    val displayed = animateColorScheme(previousTarget, animationSpec = {
        if (animate) motionScheme.defaultEffectsSpec() else snap()
    })
    SideEffect {
        animationMounted = true
        previousTarget = target
    }
    return displayed
}

@Composable
fun ShaderBG(
    colorScheme: ColorScheme,
    favouriteColor: Color,
    artwork: ImageBitmap? = null,
    useArtworkColors: Boolean = true,
    transitionActive: () -> Boolean = { false },
) {
    val dark = isSystemInDarkTheme()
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
        if (dark) color.vibrantFluidColor() else color.vibrantFluidColor(LightFluidSaturation)
    }

    fun Color.fluidAccent() =
        if (dark) vibrantFluidColor() else vibrantFluidColor(
            LightFluidSaturation,
            shadowLift = 0.25f
        )

    val accentColor =
        remember(colorScheme.tertiaryContainer, colorScheme.secondary, dark, vividPaletteFlow) {
            if (vividPaletteFlow) colorScheme.secondary.lightFluidAccent(0.78)
            else colorScheme.tertiaryContainer.fluidAccent()
        }
    val warmColor = remember(favouriteColor, dark, vividPaletteFlow) {
        if (vividPaletteFlow) favouriteColor.lightFluidAccent(0.85) else favouriteColor.fluidAccent()
    }
    val text = colorScheme.onSurfaceVariant
    val tones = remember(text, dark) { fluidToneRange(text, dark) }
    val grade = remember(
        bounds,
        primaryContainer,
        mainColor,
        accentColor,
        warmColor,
        text,
        dark,
        artworkInfluence
    ) {
        fluidColorGrade(
            bounds, primaryContainer, mainColor, accentColor,
            warmColor, text, dark, artworkInfluence,
        )
    }
    val base = grade.apply(mainColor)
    val accent = grade.apply(accentColor)
    val warm = grade.apply(warmColor)
    val perlinCloud = remember {
        WavyGrainyShader(
            base,
            accent,
            warm,
            grainIntensity = FluidShaderGrainIntensity,
            artworkGrade = grade,
            vividPaletteFlow = vividPaletteFlow,
            tones = tones,
        )
    }
    SideEffect {
        perlinCloud.changeColor(
            base,
            accent,
            warm,
            artworkGrade = grade,
            vividPaletteFlow = vividPaletteFlow,
            tones = tones,
        )
    }
    val fallback = remember(base, accent, warm) {
        Brush.verticalGradient(0f to base, 0.8f to accent, 1f to warm)
    }
    FluidShaderBackground(
        modifier = Modifier.fillMaxSize(),
        shader = perlinCloud,
        fallback = fallback,
        artwork = artwork,
        artworkInfluence = artworkInfluence,
        transitionActive = transitionActive,
    )
}

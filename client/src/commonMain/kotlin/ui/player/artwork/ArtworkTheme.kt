package dev.brahmkshatriya.echo.app.ui.player.artwork

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

data class ArtworkThemeKey(val dark: Boolean, val surfaceScheme: ColorScheme? = null)

@Immutable
data class ArtworkTheme(val scheme: ColorScheme, val favouriteAccent: Color)

/** Keep live app surfaces (including their animation) while displaying artwork accents. */
internal fun ColorScheme.withArtworkAccents(artwork: ColorScheme): ColorScheme = copy(
    primary = artwork.primary,
    onPrimary = artwork.onPrimary,
    primaryContainer = artwork.primaryContainer,
    onPrimaryContainer = artwork.onPrimaryContainer,
    inversePrimary = artwork.inversePrimary,
    secondary = artwork.secondary,
    onSecondary = artwork.onSecondary,
    secondaryContainer = artwork.secondaryContainer,
    onSecondaryContainer = artwork.onSecondaryContainer,
    tertiary = artwork.tertiary,
    onTertiary = artwork.onTertiary,
    tertiaryContainer = artwork.tertiaryContainer,
    onTertiaryContainer = artwork.onTertiaryContainer,
    primaryFixed = artwork.primaryFixed,
    primaryFixedDim = artwork.primaryFixedDim,
    onPrimaryFixed = artwork.onPrimaryFixed,
    onPrimaryFixedVariant = artwork.onPrimaryFixedVariant,
    secondaryFixed = artwork.secondaryFixed,
    secondaryFixedDim = artwork.secondaryFixedDim,
    onSecondaryFixed = artwork.onSecondaryFixed,
    onSecondaryFixedVariant = artwork.onSecondaryFixedVariant,
    tertiaryFixed = artwork.tertiaryFixed,
    tertiaryFixedDim = artwork.tertiaryFixedDim,
    onTertiaryFixed = artwork.onTertiaryFixed,
    onTertiaryFixedVariant = artwork.onTertiaryFixedVariant,
)

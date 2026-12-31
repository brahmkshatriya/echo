package dev.brahmkshatriya.echo.app.ui.player.artwork

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerPaletteNormalizationTest {
    @Test
    fun darkModeNormalizesBlindingSystemYellowPalette() {
        val rawSystemDark = darkColorScheme(
            primary = Color(0xFFFFFDBC),
            onPrimary = Color(0xFFD8D600),
            primaryContainer = Color(0xFFF4F200),
            onPrimaryContainer = Color(0xFF333300),
            secondaryContainer = Color(0xFFE6E400),
            onSecondaryContainer = Color(0xFF2B2B00),
            tertiaryContainer = Color(0xFF00F0FF),
            onTertiaryContainer = Color(0xFF002B30),
        )

        val normalized = rawSystemDark.withPlayerPrimaryContainer(dark = true)

        assertTrue(
            normalized.primaryContainer.luminance() < 0.06f,
            "Dark player container must stay dark, got luminance=${normalized.primaryContainer.luminance()}",
        )
        assertTrue(
            normalized.onPrimaryContainer.luminance() > normalized.primaryContainer.luminance(),
            "Dark player foreground must be lighter than its container",
        )
        assertTrue(
            normalized.onPrimaryContainer.contrastWith(normalized.primaryContainer) >= 5.0,
            "Dark player foreground contrast must be >= 5.0",
        )
        assertTrue(
            normalized.primary.contrastWith(normalized.primaryContainer) >= 4.0,
            "Dark player primary contrast against container must be >= 4.0",
        )
        assertTrue(
            normalized.onPrimary.contrastWith(normalized.primary) >= 4.5,
            "Dark player onPrimary contrast against primary must be >= 4.5",
        )
        assertTrue(
            normalized.secondaryContainer.luminance() < 0.12f,
            "Dark secondaryContainer must be normalized down from blinding neon",
        )
        assertTrue(
            normalized.tertiaryContainer.luminance() < 0.12f,
            "Dark tertiaryContainer must be normalized down from blinding neon",
        )
    }

    @Test
    fun darkModePreservesWellBehavedMaterialPrimary() {
        val standardM3Dark = darkColorScheme(
            primary = Color(0xFFA8C7FA),
            onPrimary = Color(0xFF062E6F),
            primaryContainer = Color(0xFF0842A0),
            onPrimaryContainer = Color(0xFFD3E3FD),
        )

        val normalized = standardM3Dark.withPlayerPrimaryContainer(dark = true)

        assertEquals(standardM3Dark.primary, normalized.primary)
        assertEquals(standardM3Dark.onPrimary, normalized.onPrimary)
        assertTrue(normalized.onPrimaryContainer.contrastWith(normalized.primaryContainer) >= 5.0)
    }

    @Test
    fun lightModeKeepsLightContainerAndHighContrastControls() {
        val rawLight = lightColorScheme(
            primary = Color(0xFFF4F200),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFF2B2B00),
            onPrimaryContainer = Color(0xFFFFFFFF),
        )

        val normalized = rawLight.withPlayerPrimaryContainer(dark = false)

        assertTrue(
            normalized.primaryContainer.luminance() > 0.50f,
            "Light player container must remain light",
        )
        assertTrue(
            normalized.onPrimaryContainer.luminance() < normalized.primaryContainer.luminance(),
            "Light player foreground must be dark",
        )
        assertTrue(normalized.onPrimaryContainer.contrastWith(normalized.primaryContainer) >= 5.0)
        assertTrue(normalized.primary.contrastWith(normalized.primaryContainer) >= 4.5)
        assertTrue(normalized.onPrimary.contrastWith(normalized.primary) >= 4.5)
    }
}

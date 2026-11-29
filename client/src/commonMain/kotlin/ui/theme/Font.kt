package dev.brahmkshatriya.echo.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.font.Font as TypefaceFont
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import echo.client.generated.resources.GoogleSansFlex
import echo.client.generated.resources.Res
import org.jetbrains.compose.resources.Font

val LocalFontAdapter = staticCompositionLocalOf<(TypefaceFont) -> TypefaceFont> { { it } }

@Composable
fun googleSansFont(
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
    variationSettings: FontVariation.Settings = FontVariation.Settings(weight, style),
): TypefaceFont {
    val font = Font(Res.font.GoogleSansFlex, weight, style, variationSettings)
    val adapter = LocalFontAdapter.current
    return remember(font, adapter) { adapter(font) }
}

@Composable
fun googleSansFontFamily(): FontFamily {
    val font = googleSansFont()
    return remember(font) { FontFamily(font) }
}

@Composable
fun googleSansTypography(): Typography {
    val base = MaterialTheme.typography
    val fontFamily = googleSansFontFamily()
    return remember(base, fontFamily) {
        base.copy(
            displayLarge = base.displayLarge.copy(fontFamily = fontFamily),
            displayMedium = base.displayMedium.copy(fontFamily = fontFamily),
            displaySmall = base.displaySmall.copy(fontFamily = fontFamily),
            headlineLarge = base.headlineLarge.copy(fontFamily = fontFamily),
            headlineMedium = base.headlineMedium.copy(fontFamily = fontFamily),
            headlineSmall = base.headlineSmall.copy(fontFamily = fontFamily),
            titleLarge = base.titleLarge.copy(fontFamily = fontFamily),
            titleMedium = base.titleMedium.copy(fontFamily = fontFamily),
            titleSmall = base.titleSmall.copy(fontFamily = fontFamily),
            bodyLarge = base.bodyLarge.copy(fontFamily = fontFamily),
            bodyMedium = base.bodyMedium.copy(fontFamily = fontFamily),
            bodySmall = base.bodySmall.copy(fontFamily = fontFamily),
            labelLarge = base.labelLarge.copy(fontFamily = fontFamily),
            labelMedium = base.labelMedium.copy(fontFamily = fontFamily),
            labelSmall = base.labelSmall.copy(fontFamily = fontFamily),
        )
    }
}

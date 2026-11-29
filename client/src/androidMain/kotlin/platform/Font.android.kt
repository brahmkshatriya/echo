package dev.brahmkshatriya.echo.app.platform

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.Font

@Composable
fun rememberAndroidFontAdapter(): (Font) -> Font {
    val configuration = LocalConfiguration.current
    val adjustment = if (Build.VERSION.SDK_INT >= 31) {
        configuration.fontWeightAdjustment.takeUnless {
            it == Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED
        } ?: 0
    } else 0
    return remember(adjustment) {
        { font -> if (font is AndroidFont) ConfigurationFont(font, adjustment) else font }
    }
}

/** Asset typefaces bake in the system adjustment; their shared cache key must include it. */
private class ConfigurationFont(
    val source: AndroidFont,
    private val adjustment: Int,
) : AndroidFont(source.loadingStrategy, Loader, source.variationSettings) {
    override val weight = source.weight
    override val style = source.style

    override fun equals(other: Any?): Boolean =
        other is ConfigurationFont && source == other.source && adjustment == other.adjustment

    override fun hashCode(): Int = 31 * source.hashCode() + adjustment

    private object Loader : TypefaceLoader {
        override fun loadBlocking(context: Context, font: AndroidFont): Typeface? {
            val source = (font as ConfigurationFont).source
            return source.typefaceLoader.loadBlocking(context, source)
        }

        override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface? {
            val source = (font as ConfigurationFont).source
            return source.typefaceLoader.awaitLoad(context, source)
        }
    }
}

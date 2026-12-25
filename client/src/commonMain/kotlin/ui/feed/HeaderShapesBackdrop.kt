package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import com.kmpalette.palette.graphics.Palette
import dev.brahmkshatriya.echo.app.ui.components.playbackClover6Sided
import dev.brahmkshatriya.echo.app.ui.player.LocalKineticShapesEnabled
import dev.brahmkshatriya.echo.app.ui.player.artwork.seededCategorySeed
import dev.brahmkshatriya.echo.app.ui.player.artwork.surfaceArtworkTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalAppTargetColorScheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.ImageSource
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val HEADER_SHAPE_BASE_ALPHA = 0.25f
private const val HEADER_SHAPE_TEXT_OVERLAP_ALPHA = 0.15f

@Stable
internal class HeaderTextBounds {
    var rects: List<Rect> by mutableStateOf(emptyList())
        private set

    fun update(next: List<Rect>, topOffsetPx: Float = 0f) {
        val shifted = if (topOffsetPx == 0f) {
            next
        } else {
            next.map { it.translate(0f, topOffsetPx) }
        }
        if (rects != shifted) {
            rects = shifted
        }
    }
}

internal enum class HeaderBackdropLayout {
    TopBarBanner,
    MediaPortrait,
    MediaWide,
    PreviewCard,
}

@Immutable
internal data class HeaderShapePlacement(
    val shapeIndex: Int,
    val colorSlot: Int,
    val centerXFraction: Float,
    val centerYFraction: Float,
    val diameterFraction: Float,
    val rotationDegrees: Float,
    val alphaMultiplier: Float,
)

@Immutable
private data class ShapeSlotSpec(
    val xRange: ClosedFloatingPointRange<Float>,
    val yRange: ClosedFloatingPointRange<Float>,
    val diameterRange: ClosedFloatingPointRange<Float>,
    val alphaRange: ClosedFloatingPointRange<Float>,
)

private class ResolvedShapesBuffer(count: Int) {
    var cachedWidth: Float = -1f
    var cachedHeight: Float = -1f
    val xs = FloatArray(count)
    val ys = FloatArray(count)
    val radii = FloatArray(count)
    var cachedFadeCanvasHeight: Float = -1f
    var cachedFadeHeight: Float = -1f
    var cachedFadeColor: Color = Color.Unspecified
    var cachedFadeBrush: Brush? = null
}

private val HeaderShapeFamilies: List<List<RoundedPolygon>> by lazy {
    listOf(
        // Sunbursts & bursts
        listOf(
            MaterialShapes.Sunny,
            MaterialShapes.VerySunny,
            MaterialShapes.SoftBurst,
            MaterialShapes.SoftBoom,
        ),
        // Scalloped cookies
        listOf(
            MaterialShapes.Cookie4Sided,
            MaterialShapes.Cookie6Sided,
            MaterialShapes.Cookie7Sided,
            MaterialShapes.Cookie9Sided,
            MaterialShapes.Cookie12Sided,
        ),
        // Clovers & florals
        listOf(
            MaterialShapes.Clover4Leaf,
            playbackClover6Sided(),
            MaterialShapes.Clover8Leaf,
            MaterialShapes.Flower,
        ),
        // Soft organic silhouettes
        listOf(
            MaterialShapes.Puffy,
            MaterialShapes.PuffyDiamond,
            MaterialShapes.Ghostish,
            MaterialShapes.Bun,
        ),
        // Bold geometric accents
        listOf(
            MaterialShapes.Gem,
            MaterialShapes.Arch,
            MaterialShapes.Fan,
            MaterialShapes.ClamShell,
            MaterialShapes.Pentagon,
            MaterialShapes.Slanted,
        ),
    )
}

private val HeaderShapePool: List<RoundedPolygon> by lazy {
    HeaderShapeFamilies.flatten()
}

private val HeaderShapePoolPaths: List<Path> by lazy {
    HeaderShapePool.map { it.toStaticPath() }
}

private fun RoundedPolygon.toStaticPath(): Path {
    val path = Path()
    if (cubics.isEmpty()) return path
    val first = cubics.first()
    path.moveTo(first.anchor0X, first.anchor0Y)
    for (i in cubics.indices) {
        val c = cubics[i]
        path.cubicTo(
            c.control0X, c.control0Y,
            c.control1X, c.control1Y,
            c.anchor1X, c.anchor1Y,
        )
    }
    path.close()
    return path
}

private val HeaderShapeFamilyOffsets: List<IntRange> by lazy {
    var start = 0
    HeaderShapeFamilies.map { family ->
        val range = start until (start + family.size)
        start += family.size
        range
    }
}

@Composable
internal fun HeaderShapesBackdrop(
    seed: Int,
    colors: List<Color>,
    expandedHeightPx: Float,
    collapseFraction: () -> Float,
    modifier: Modifier = Modifier,
    layout: HeaderBackdropLayout = HeaderBackdropLayout.TopBarBanner,
    textBoundsPx: () -> List<Rect> = { emptyList() },
    fadeSurfaceColor: Color = colorScheme.surfaceContainer,
    respectKineticSetting: Boolean = true,
) {
    if ((respectKineticSetting && !LocalKineticShapesEnabled.current.value) || colors.isEmpty()) return
    val spec = motionScheme.defaultEffectsSpec<Color>()
    val slot0 = animateColorAsState(colors[0], spec, label = "HeaderShapeColor0")
    val slot1 = animateColorAsState(colors[1 % colors.size], spec, label = "HeaderShapeColor1")
    val slot2 = animateColorAsState(colors[2 % colors.size], spec, label = "HeaderShapeColor2")
    val slot3 = animateColorAsState(colors[3 % colors.size], spec, label = "HeaderShapeColor3")
    val placements = remember(seed, layout) {
        buildHeaderShapes(seed = seed, layout = layout)
    }
    val polygonPaths = remember(placements) {
        placements.map { HeaderShapePoolPaths[it.shapeIndex] }
    }
    val resolved = remember(placements) { ResolvedShapesBuffer(placements.size) }
    val matrix = remember { Matrix() }
    val transformed = remember { Path() }

    Canvas(
        modifier = modifier.fillMaxSize(),
    ) {
        val rawReveal = (1f - collapseFraction() * 1.45f).coerceIn(0f, 1f)
        if (rawReveal <= 0.001f || size.width <= 0f || size.height <= 0f) return@Canvas
        val reveal = rawReveal * rawReveal
        val scaleEase = 0.86f + 0.14f * reveal
        val driftY = -(1f - reveal) * 20.dp.toPx()
        val anchorHeight = expandedHeightPx.coerceAtLeast(size.height)
        val minRefPx = when (layout) {
            HeaderBackdropLayout.TopBarBanner -> 104.dp.toPx()
            HeaderBackdropLayout.MediaPortrait -> 220.dp.toPx()
            HeaderBackdropLayout.MediaWide -> 140.dp.toPx()
            HeaderBackdropLayout.PreviewCard -> 56.dp.toPx()
        }
        if (resolved.cachedWidth != size.width || resolved.cachedHeight != anchorHeight) {
            resolveShapePositions(
                placements = placements,
                width = size.width,
                anchorHeight = anchorHeight,
                layout = layout,
                minRefPx = minRefPx,
                out = resolved,
            )
            resolved.cachedWidth = size.width
            resolved.cachedHeight = anchorHeight
        }

        val textRects = textBoundsPx()
        val textPadPx = 4.dp.toPx()

        placements.forEachIndexed { idx, placementSpec ->
            val baseColor = when (placementSpec.colorSlot and 3) {
                0 -> slot0.value
                1 -> slot1.value
                2 -> slot2.value
                else -> slot3.value
            }
            val overlapsText = textRects.any { rect ->
                circleIntersectsRect(
                    cx = resolved.xs[idx],
                    cy = resolved.ys[idx],
                    radius = resolved.radii[idx],
                    rect = rect,
                    padPx = textPadPx,
                )
            }
            val effectiveBaseAlpha = if (overlapsText) {
                HEADER_SHAPE_TEXT_OVERLAP_ALPHA * placementSpec.alphaMultiplier.coerceAtMost(1f)
            } else {
                HEADER_SHAPE_BASE_ALPHA * placementSpec.alphaMultiplier
            }
            val shapeAlpha = (effectiveBaseAlpha * reveal).coerceIn(0f, 1f)
            if (shapeAlpha <= 0.002f) return@forEachIndexed

            val diameter = resolved.radii[idx] * 2f * scaleEase
            val cx = resolved.xs[idx]
            val cy = resolved.ys[idx] + driftY
            val angle = placementSpec.rotationDegrees + (1f - reveal) * 14f

            matrix.reset()
            matrix.translate(cx, cy)
            matrix.rotateZ(angle)
            matrix.scale(diameter, diameter)
            matrix.translate(-0.5f, -0.5f)

            transformed.rewind()
            transformed.addPath(polygonPaths[idx])
            transformed.transform(matrix)

            drawPath(
                path = transformed,
                color = baseColor.copy(alpha = shapeAlpha),
            )
        }

        // Soft bottom fade so shapes dissolve cleanly into the page background.
        val fadeFraction = when (layout) {
            HeaderBackdropLayout.MediaPortrait -> 0.08f
            HeaderBackdropLayout.TopBarBanner, HeaderBackdropLayout.MediaWide -> 0.16f
            HeaderBackdropLayout.PreviewCard -> 0f
        }
        val fadeHeight = if (fadeFraction > 0f) {
            (size.height * fadeFraction).coerceIn(14.dp.toPx(), 36.dp.toPx())
        } else {
            0f
        }
        if (fadeHeight > 0f && size.height > fadeHeight) {
            val fadeBrush = if (
                resolved.cachedFadeBrush != null &&
                resolved.cachedFadeCanvasHeight == size.height &&
                resolved.cachedFadeHeight == fadeHeight &&
                resolved.cachedFadeColor == fadeSurfaceColor
            ) {
                resolved.cachedFadeBrush!!
            } else {
                Brush.verticalGradient(
                    colors = listOf(fadeSurfaceColor.copy(alpha = 0f), fadeSurfaceColor),
                    startY = size.height - fadeHeight,
                    endY = size.height,
                ).also {
                    resolved.cachedFadeCanvasHeight = size.height
                    resolved.cachedFadeHeight = fadeHeight
                    resolved.cachedFadeColor = fadeSurfaceColor
                    resolved.cachedFadeBrush = it
                }
            }
            drawRect(
                brush = fadeBrush,
                topLeft = Offset(0f, size.height - fadeHeight),
                size = Size(size.width, fadeHeight),
            )
        }
    }
}

@Composable
internal fun rememberHeaderShapeColors(
    source: ImageSource? = null,
    palette: Palette? = null,
    hexColor: String? = null,
    seededFallbackKey: Int? = null,
    mediaSeed: Int,
): List<Color> {
    val appScheme = LocalAppTargetColorScheme.current ?: colorScheme
    val surfaceColor = LocalSurfaceColor.current
    val isDark = (if (surfaceColor != Color.Unspecified) surfaceColor else appScheme.surface).luminance() < 0.5f

    return remember(source, palette, hexColor, seededFallbackKey, isDark, appScheme, mediaSeed) {
        deriveHeaderShapeColors(
            source = source,
            palette = palette,
            hexColor = hexColor,
            seededFallbackKey = seededFallbackKey,
            isDark = isDark,
            appScheme = appScheme,
            mediaSeed = mediaSeed,
        )
    }
}

private fun deriveHeaderShapeColors(
    source: ImageSource?,
    palette: Palette?,
    hexColor: String?,
    seededFallbackKey: Int?,
    isDark: Boolean,
    appScheme: ColorScheme,
    mediaSeed: Int,
): List<Color> {
    if (palette != null) {
        val scheme = palette.surfaceArtworkTheme(isDark, appScheme, mediaSeed).scheme
        return listOf(
            scheme.primary,
            scheme.tertiary,
            scheme.secondary,
            scheme.primaryFixedDim,
        )
    }
    if (source is ImageSource.HexColor) {
        parseHexColorOrNull(source.hex)?.let { return deriveColorsFromSingleSeed(it, isDark) }
    }
    if (!hexColor.isNullOrBlank()) {
        parseHexColorOrNull(hexColor)?.let { return deriveColorsFromSingleSeed(it, isDark) }
    }
    if (seededFallbackKey != null) {
        return deriveColorsFromSingleSeed(seededCategorySeed(seededFallbackKey).color, isDark)
    }
    return listOf(
        appScheme.primary,
        appScheme.tertiary,
        appScheme.secondary,
        appScheme.primaryFixedDim,
    )
}

private fun deriveColorsFromSingleSeed(base: Color, isDark: Boolean): List<Color> {
    val lab = base.convert(ColorSpaces.Oklab)
    val a = lab.green.toDouble()
    val b = lab.blue.toDouble()
    val chroma = sqrt(a * a + b * b)
    val hue = atan2(b, a)
    val baseTone = if (isDark) 0.72 else 0.52
    if (chroma < 0.015) {
        val tones = if (isDark) listOf(0.55f, 0.65f, 0.48f, 0.72f) else listOf(0.55f, 0.45f, 0.62f, 0.40f)
        return tones.map { Color(it, 0f, 0f, 1f, ColorSpaces.Oklab).convert(ColorSpaces.Srgb) }
    }
    val targetChroma = chroma.coerceIn(0.11, 0.20)
    fun shifted(deg: Double, toneOffset: Double, chromaScale: Double): Color {
        val angle = hue + deg * PI / 180.0
        val c = targetChroma * chromaScale
        val raw = Color(
            (baseTone + toneOffset).coerceIn(0.2, 0.9).toFloat(),
            (cos(angle) * c).toFloat(),
            (sin(angle) * c).toFloat(),
            1f,
            ColorSpaces.Oklab,
        ).convert(ColorSpaces.ExtendedSrgb)
        return Color(
            raw.red.coerceIn(0f, 1f),
            raw.green.coerceIn(0f, 1f),
            raw.blue.coerceIn(0f, 1f),
            1f,
        )
    }
    return listOf(
        shifted(0.0, 0.0, 1.0),
        shifted(34.0, 0.05, 0.95),
        shifted(-28.0, -0.05, 0.80),
        shifted(65.0, 0.08, 0.90),
    )
}

private val TopBarBannerTemplates: List<List<ShapeSlotSpec>> = listOf(
    // Right edge hero + upper-center counterweight + lower-mid-right & top-left accents
    listOf(
        ShapeSlotSpec(0.88f..0.99f, 0.34f..0.58f, 0.90f..1.08f, 0.86f..0.96f),
        ShapeSlotSpec(0.36f..0.50f, 0.02f..0.22f, 0.54f..0.68f, 0.94f..1.06f),
        ShapeSlotSpec(0.60f..0.72f, 0.56f..0.78f, 0.34f..0.44f, 0.98f..1.10f),
        ShapeSlotSpec(0.04f..0.14f, 0.02f..0.18f, 0.28f..0.36f, 0.94f..1.06f),
    ),
    // Upper-right hero + lower-center-right counterweight + upper-left & lower-right accents
    listOf(
        ShapeSlotSpec(0.86f..0.98f, 0.08f..0.28f, 0.90f..1.08f, 0.86f..0.96f),
        ShapeSlotSpec(0.56f..0.70f, 0.56f..0.78f, 0.52f..0.66f, 0.94f..1.06f),
        ShapeSlotSpec(0.24f..0.38f, 0.06f..0.28f, 0.36f..0.46f, 0.98f..1.10f),
        ShapeSlotSpec(0.88f..0.97f, 0.72f..0.86f, 0.28f..0.36f, 0.94f..1.06f),
    ),
    // Lower-right hero + upper-left counterweight + upper-mid-right & mid-center accents
    listOf(
        ShapeSlotSpec(0.85f..0.97f, 0.52f..0.74f, 0.88f..1.06f, 0.86f..0.96f),
        ShapeSlotSpec(0.14f..0.28f, 0.02f..0.22f, 0.50f..0.64f, 0.94f..1.06f),
        ShapeSlotSpec(0.56f..0.70f, 0.10f..0.32f, 0.36f..0.46f, 0.98f..1.10f),
        ShapeSlotSpec(0.42f..0.54f, 0.58f..0.78f, 0.28f..0.36f, 0.94f..1.06f),
    ),
    // Upper-right-center hero + far-left peek counterweight + lower-mid & top-center accents
    listOf(
        ShapeSlotSpec(0.76f..0.90f, 0.18f..0.42f, 0.88f..1.06f, 0.86f..0.96f),
        ShapeSlotSpec(0.04f..0.16f, 0.04f..0.24f, 0.48f..0.62f, 0.94f..1.06f),
        ShapeSlotSpec(0.52f..0.64f, 0.58f..0.78f, 0.36f..0.46f, 0.98f..1.10f),
        ShapeSlotSpec(0.34f..0.46f, 0.04f..0.22f, 0.28f..0.38f, 0.94f..1.06f),
    ),
)

private val MediaPortraitTemplates: List<List<ShapeSlotSpec>> = listOf(
    // Diagonal top-right hero + bottom-left counterweight + opposite corner accents
    listOf(
        ShapeSlotSpec(0.80f..0.94f, 0.03f..0.10f, 0.34f..0.44f, 0.86f..0.96f),
        ShapeSlotSpec(0.08f..0.22f, 0.84f..0.92f, 0.28f..0.36f, 0.94f..1.06f),
        ShapeSlotSpec(0.16f..0.34f, 0.02f..0.09f, 0.20f..0.26f, 0.98f..1.10f),
        ShapeSlotSpec(0.78f..0.92f, 0.84f..0.93f, 0.22f..0.28f, 0.96f..1.08f),
    ),
    // Diagonal top-left hero + bottom-right counterweight + top-right & bottom-center accents
    listOf(
        ShapeSlotSpec(0.06f..0.20f, 0.03f..0.10f, 0.34f..0.44f, 0.86f..0.96f),
        ShapeSlotSpec(0.78f..0.92f, 0.84f..0.92f, 0.28f..0.36f, 0.94f..1.06f),
        ShapeSlotSpec(0.66f..0.84f, 0.02f..0.09f, 0.20f..0.26f, 0.98f..1.10f),
        ShapeSlotSpec(0.36f..0.52f, 0.86f..0.94f, 0.18f..0.24f, 0.96f..1.08f),
    ),
    // Bottom-right hero + top-left counterweight + top-center-right & bottom-left accents
    listOf(
        ShapeSlotSpec(0.78f..0.93f, 0.83f..0.91f, 0.34f..0.42f, 0.88f..0.98f),
        ShapeSlotSpec(0.10f..0.24f, 0.03f..0.10f, 0.26f..0.34f, 0.94f..1.06f),
        ShapeSlotSpec(0.56f..0.74f, 0.02f..0.09f, 0.18f..0.25f, 0.98f..1.10f),
        ShapeSlotSpec(0.08f..0.22f, 0.86f..0.94f, 0.18f..0.24f, 0.96f..1.08f),
    ),
    // Bottom-left hero + top-right counterweight + top-center-left & bottom-right accents
    listOf(
        ShapeSlotSpec(0.07f..0.22f, 0.83f..0.91f, 0.34f..0.42f, 0.88f..0.98f),
        ShapeSlotSpec(0.76f..0.90f, 0.03f..0.10f, 0.26f..0.34f, 0.94f..1.06f),
        ShapeSlotSpec(0.28f..0.46f, 0.02f..0.09f, 0.18f..0.25f, 0.98f..1.10f),
        ShapeSlotSpec(0.78f..0.92f, 0.86f..0.94f, 0.18f..0.24f, 0.96f..1.08f),
    ),
)

private val MediaWideTemplates: List<List<ShapeSlotSpec>> = listOf(
    listOf(
        ShapeSlotSpec(0.88f..0.99f, 0.24f..0.52f, 0.84f..1.02f, 0.86f..0.96f),
        ShapeSlotSpec(0.44f..0.58f, 0.04f..0.22f, 0.50f..0.64f, 0.94f..1.06f),
        ShapeSlotSpec(0.68f..0.80f, 0.64f..0.84f, 0.34f..0.44f, 0.98f..1.10f),
        ShapeSlotSpec(0.02f..0.12f, 0.04f..0.22f, 0.30f..0.38f, 0.94f..1.06f),
    ),
    listOf(
        ShapeSlotSpec(0.86f..0.98f, 0.08f..0.28f, 0.84f..1.02f, 0.86f..0.96f),
        ShapeSlotSpec(0.62f..0.76f, 0.60f..0.82f, 0.48f..0.62f, 0.94f..1.06f),
        ShapeSlotSpec(0.24f..0.38f, 0.04f..0.22f, 0.34f..0.44f, 0.98f..1.10f),
        ShapeSlotSpec(0.90f..0.98f, 0.72f..0.88f, 0.28f..0.36f, 0.94f..1.06f),
    ),
    listOf(
        ShapeSlotSpec(0.86f..0.98f, 0.56f..0.78f, 0.82f..1.00f, 0.86f..0.96f),
        ShapeSlotSpec(0.56f..0.70f, 0.08f..0.28f, 0.48f..0.62f, 0.94f..1.06f),
        ShapeSlotSpec(0.04f..0.14f, 0.04f..0.22f, 0.32f..0.42f, 0.98f..1.10f),
        ShapeSlotSpec(0.36f..0.48f, 0.72f..0.88f, 0.28f..0.36f, 0.94f..1.06f),
    ),
)

private val PreviewCardTemplates: List<List<ShapeSlotSpec>> = listOf(
    listOf(
        ShapeSlotSpec(0.84f..0.96f, 0.46f..0.72f, 0.78f..0.92f, 0.90f..1.02f),
        ShapeSlotSpec(0.04f..0.18f, 0.14f..0.34f, 0.58f..0.72f, 0.95f..1.08f),
        ShapeSlotSpec(0.14f..0.28f, 0.76f..0.92f, 0.34f..0.44f, 0.95f..1.08f),
        ShapeSlotSpec(0.70f..0.82f, 0.10f..0.24f, 0.30f..0.40f, 0.92f..1.04f),
    ),
)

private fun buildHeaderShapes(
    seed: Int,
    layout: HeaderBackdropLayout,
): List<HeaderShapePlacement> {
    val random = Random(seed)
    val templates = when (layout) {
        HeaderBackdropLayout.TopBarBanner -> TopBarBannerTemplates
        HeaderBackdropLayout.MediaPortrait -> MediaPortraitTemplates
        HeaderBackdropLayout.MediaWide -> MediaWideTemplates
        HeaderBackdropLayout.PreviewCard -> PreviewCardTemplates
    }
    val template = templates[random.nextInt(templates.size)]
    val count = if (layout == HeaderBackdropLayout.MediaPortrait || layout == HeaderBackdropLayout.PreviewCard) {
        template.size
    } else {
        3 + random.nextInt(2)
    }
    val chosenFamilies = HeaderShapeFamilyOffsets.shuffled(random).take(count)
    val colorSlots = (0..3).shuffled(random)

    return List(count) { idx ->
        val slot = template[idx]
        val familyRange = chosenFamilies[idx]
        val shapeIndex = familyRange.first + random.nextInt(familyRange.last - familyRange.first + 1)
        HeaderShapePlacement(
            shapeIndex = shapeIndex,
            colorSlot = colorSlots[idx],
            centerXFraction = random.nextFloatIn(slot.xRange),
            centerYFraction = random.nextFloatIn(slot.yRange),
            diameterFraction = random.nextFloatIn(slot.diameterRange),
            rotationDegrees = random.nextFloat() * 360f,
            alphaMultiplier = random.nextFloatIn(slot.alphaRange),
        )
    }
}

private fun resolveShapePositions(
    placements: List<HeaderShapePlacement>,
    width: Float,
    anchorHeight: Float,
    layout: HeaderBackdropLayout,
    minRefPx: Float,
    out: ResolvedShapesBuffer,
) {
    val count = placements.size
    val refDimension = when (layout) {
        HeaderBackdropLayout.TopBarBanner -> min(anchorHeight, width * 0.42f).coerceAtLeast(minRefPx)
        HeaderBackdropLayout.MediaPortrait -> width.coerceAtLeast(minRefPx)
        HeaderBackdropLayout.MediaWide -> min(anchorHeight, width * 0.36f).coerceAtLeast(minRefPx)
        HeaderBackdropLayout.PreviewCard -> min(anchorHeight * 0.78f, width * 0.48f).coerceAtLeast(minRefPx)
    }
    for (i in 0 until count) {
        val spec = placements[i]
        out.xs[i] = width * spec.centerXFraction
        out.ys[i] = anchorHeight * spec.centerYFraction
        out.radii[i] = refDimension * spec.diameterFraction * 0.5f
    }

    repeat(6) {
        separateShapePairs(out, count)
        clampShapePositions(placements, width, anchorHeight, layout, out)
    }
    shrinkRemainingOverlaps(out, count)
}

private fun separateShapePairs(out: ResolvedShapesBuffer, count: Int) {
    for (i in 0 until count) {
        for (j in (i + 1) until count) {
            val dx = out.xs[j] - out.xs[i]
            val dy = out.ys[j] - out.ys[i]
            val dist = hypot(dx, dy)
            val minDist = (out.radii[i] + out.radii[j]) * 1.10f
            if (dist >= minDist) continue
            val nx = if (dist > 0.001f) dx / dist else 1f
            val ny = if (dist > 0.001f) dy / dist else 0f
            val push = minDist - dist
            val weightI = if (i == 0) 0.15f else 0.45f
            val weightJ = 1f - weightI
            out.xs[i] -= nx * push * weightI
            out.ys[i] -= ny * push * weightI
            out.xs[j] += nx * push * weightJ
            out.ys[j] += ny * push * weightJ
        }
    }
}

private fun clampShapePositions(
    placements: List<HeaderShapePlacement>,
    width: Float,
    anchorHeight: Float,
    layout: HeaderBackdropLayout,
    out: ResolvedShapesBuffer,
) {
    for (i in placements.indices) {
        out.xs[i] = out.xs[i].coerceIn(0f, width)
        out.ys[i] = when (layout) {
            HeaderBackdropLayout.MediaPortrait -> {
                if (placements[i].centerYFraction < 0.5f) {
                    out.ys[i].coerceIn(0f, anchorHeight * 0.14f)
                } else {
                    out.ys[i].coerceIn(anchorHeight * 0.80f, anchorHeight * 0.96f)
                }
            }

            HeaderBackdropLayout.TopBarBanner,
            HeaderBackdropLayout.MediaWide,
            HeaderBackdropLayout.PreviewCard,
            -> {
                out.ys[i].coerceIn(0f, anchorHeight * 0.88f)
            }
        }
    }
}

private fun shrinkRemainingOverlaps(out: ResolvedShapesBuffer, count: Int) {
    for (i in 0 until count) {
        for (j in (i + 1) until count) {
            val dist = hypot(out.xs[j] - out.xs[i], out.ys[j] - out.ys[i])
            val minDist = (out.radii[i] + out.radii[j]) * 1.04f
            if (dist >= minDist) continue
            val maxAllowed = (dist / 1.04f - out.radii[i]).coerceAtLeast(out.radii[j] * 0.65f)
            if (maxAllowed < out.radii[j]) {
                out.radii[j] = maxAllowed
            }
        }
    }
}

private fun circleIntersectsRect(
    cx: Float,
    cy: Float,
    radius: Float,
    rect: Rect,
    padPx: Float,
): Boolean {
    val closestX = cx.coerceIn(rect.left - padPx, rect.right + padPx)
    val closestY = cy.coerceIn(rect.top - padPx, rect.bottom + padPx)
    val dx = cx - closestX
    val dy = cy - closestY
    val effectiveRadius = radius * 0.94f
    return dx * dx + dy * dy < effectiveRadius * effectiveRadius
}

private fun Random.nextFloatIn(range: ClosedFloatingPointRange<Float>): Float =
    range.start + nextFloat() * (range.endInclusive - range.start)

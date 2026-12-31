package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import dev.brahmkshatriya.echo.app.platform.DeviceMotionInterpolator
import dev.brahmkshatriya.echo.app.platform.platformOutsetProgressButtonPath
import dev.brahmkshatriya.echo.app.ui.components.playbackClover6Sided
import dev.brahmkshatriya.echo.app.ui.components.playbackTrackClover6Sided
import dev.brahmkshatriya.echo.app.ui.components.progressButtonFillPath
import dev.brahmkshatriya.echo.app.ui.components.progressButtonTrackPath
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerBeat
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerMotion
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerVisualsActive
import dev.brahmkshatriya.echo.app.ui.player.artwork.LocalPlayerFavouriteAccent
import dev.brahmkshatriya.echo.app.ui.player.artwork.ensureContrastOn
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseGapWidth
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseLargeIconSize
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseReferenceSize
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseStrokeWidth
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.MotionLyricsTiming
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.rememberLyricsStructure
import dev.brahmkshatriya.echo.app.ui.theme.LocalIsDarkTheme
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.playerItemBackgroundColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_play_arrow
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.jetbrains.compose.resources.vectorResource

private const val SHAPE_ZOOM = 2.5f

@Composable
internal fun rememberKineticShapesOpacity(timing: MotionLyricsTiming, positionMs: State<Long>): State<Float> {
    val lyricsVisible by rememberLyricsStructure(timing, positionMs) {
        timing.hasVisibleLyrics(positionMs.value)
    }
    return animateFloatAsState(
        targetValue = if (lyricsVisible) 0.75f else 1f,
        animationSpec = tween(durationMillis = 1_000),
        label = "Kinetic shapes opacity",
    )
}

// Decorative wallpaper can keep soft tonal relationships without text-level contrast.
private const val SHAPE_MINIMUM_CONTRAST = 1.9

internal fun kineticShaderBlendMode(dark: Boolean): BlendMode =
    if (dark) BlendMode.Plus else BlendMode.Multiply

internal fun Color.kineticShaderTint(dark: Boolean): Color {
    // Additive tint leaves a little room for dark fluid. A lighter multiplier keeps
    // bright fluid visible inside the colored silhouettes in light mode.
    fun channel(value: Float) = if (dark) value * 0.8f else 0.36f + value * 0.64f
    return copy(red = channel(red), green = channel(green), blue = channel(blue))
}

private object KineticShapeGeometry {
    val polygons by lazy { kineticShapePolygons() }
    val contours by lazy {
        polygons.map(::KineticShapeContour) + KineticShapeContour(playbackTrackClover6Sided())
    }
    val centeredPolygonPaths by lazy {
        polygons.map { polygon ->
            Path().apply {
                val first = polygon.cubics.firstOrNull()
                if (first != null) {
                    moveTo(first.anchor0X, first.anchor0Y)
                    for (c in polygon.cubics) {
                        cubicTo(
                            c.control0X, c.control0Y,
                            c.control1X, c.control1Y,
                            c.anchor1X, c.anchor1Y,
                        )
                    }
                    close()
                }
                translate(Offset(-0.5f, -0.5f))
            }
        }
    }
}

/** Keep the paused world when its Nav3 entry is covered by queue. */
internal class KineticShapesState {
    private var simulation: KineticShapesSimulation? = null
    private var worldDensity = Float.NaN
    private var worldSeed = 0

    fun world(width: Float, height: Float, density: Float, seed: Int): KineticShapesSimulation {
        if (simulation == null || worldDensity != density || worldSeed != seed) {
            val contours = KineticShapeGeometry.contours
            simulation = KineticShapesSimulation(
                width, height, density, seed, contours,
                zoom = SHAPE_ZOOM,
                rareShapeIndex = contours.lastIndex,
            )
            worldDensity = density
            worldSeed = seed
        }
        return checkNotNull(simulation)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun kineticPlayButtonPath(): Path {
    val fillShape = playbackClover6Sided().toShape()
    val trackShape = playbackTrackClover6Sided().toShape()
    val arrow = vectorResource(Res.drawable.ic_play_arrow)
    val glyph = arrow.root.firstOrNull() as? VectorPath ?: return remember { Path() }
    val direction = LocalLayoutDirection.current
    return remember(fillShape, trackShape, arrow, direction) {
        val diameter = PlayPauseReferenceSize.value
        val size = Size(diameter, diameter)
        val stroke = PlayPauseStrokeWidth.value
        val gap = PlayPauseGapWidth.value
        val density = Density(1f)
        val fill = progressButtonFillPath(fillShape, size, direction, density, stroke, gap)
        val track = progressButtonTrackPath(fill, trackShape, size, direction, density, stroke, gap)
        val iconSize = PlayPauseLargeIconSize.value
        val iconInset = (diameter - iconSize) / 2f
        val mirrored = arrow.autoMirror && direction == LayoutDirection.Rtl
        val arrowPath = glyph.pathData.toPath().apply {
            transform(Matrix().apply {
                translate(if (mirrored) iconInset + iconSize else iconInset, iconInset)
                scale(
                    (if (mirrored) -iconSize else iconSize) / arrow.viewportWidth,
                    iconSize / arrow.viewportHeight,
                )
            })
        }
        // Intersect the half-stroke outsets of the track's interior and exterior.
        // The resulting closed ring can also clip the overlap tint.
        val exterior = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size).inflate(stroke))
            addPath(track)
        }
        val ring = Path.combine(
            PathOperation.Intersect,
            platformOutsetProgressButtonPath(track, stroke / 2f),
            platformOutsetProgressButtonPath(exterior, stroke / 2f),
        )
        val cutout = Path.combine(PathOperation.Difference, fill, arrowPath)
        Path.combine(PathOperation.Union, ring, cutout).apply {
            transform(Matrix().apply { scale(1f / diameter, 1f / diameter) })
        }
    }
}

private const val RAD_TO_DEG = (180.0 / PI).toFloat()

private class VisibleKineticShape {
    lateinit var body: KineticShapeBody
    var drawX = 0f
    var drawY = 0f
    var angleDeg = 0f
    var diameter = 0f
    var left = 0f
    var top = 0f
    var right = 0f
    var bottom = 0f

    fun set(body: KineticShapeBody, shiftX: Float, shiftY: Float) {
        this.body = body
        drawX = body.x + shiftX
        drawY = body.y + shiftY
        angleDeg = body.angle * RAD_TO_DEG
        diameter = body.effectiveRadius * 2f
        left = body.minX + shiftX
        top = body.minY + shiftY
        right = body.maxX + shiftX
        bottom = body.maxY + shiftY
    }
}

private class KineticParallax {
    var offset = Offset.Zero
}

private fun DrawScope.drawKineticShape(
    shape: VisibleKineticShape,
    unitPath: Path,
    color: Color,
) {
    withTransform({
        translate(shape.drawX, shape.drawY)
        rotate(shape.angleDeg, Offset.Zero)
        scale(shape.diameter, shape.diameter, Offset.Zero)
    }) {
        drawPath(unitPath, color)
    }
}

private fun DrawScope.drawKineticOverlap(
    a: VisibleKineticShape,
    b: VisibleKineticShape,
    paths: List<Path>,
    color: Color,
) {
    val overlapLeft = max(a.left, b.left)
    val overlapTop = max(a.top, b.top)
    val overlapRight = min(a.right, b.right)
    val overlapBottom = min(a.bottom, b.bottom)
    if (overlapLeft >= overlapRight || overlapTop >= overlapBottom) return
    clipRect(overlapLeft, overlapTop, overlapRight, overlapBottom) {
        withTransform({
            translate(a.drawX, a.drawY)
            rotate(a.angleDeg, Offset.Zero)
            scale(a.diameter, a.diameter, Offset.Zero)
        }) {
            clipPath(paths[a.body.shapeIndex]) {
                val invA = 1f / a.diameter
                withTransform({
                    scale(invA, invA, Offset.Zero)
                    rotate(-a.angleDeg, Offset.Zero)
                    translate(b.drawX - a.drawX, b.drawY - a.drawY)
                    rotate(b.angleDeg, Offset.Zero)
                    scale(b.diameter, b.diameter, Offset.Zero)
                }) {
                    drawPath(paths[b.body.shapeIndex], color)
                }
            }
        }
    }
}

private fun Color.visibleOnBackground(background: Color): Color =
    ensureContrastOn(background, SHAPE_MINIMUM_CONTRAST)

private fun Color.favouriteTones(background: Color): List<Color> {
    val lab = convert(ColorSpaces.Oklab)
    return listOf(-0.18f, -0.09f, 0f, 0.09f, 0.18f).map { adjustment ->
        Color(
            (lab.red + adjustment).coerceIn(0f, 1f),
            lab.green,
            lab.blue,
            1f,
            colorSpace = ColorSpaces.Oklab,
        ).convert(ColorSpaces.Srgb).visibleOnBackground(background)
    }
}

private data class KineticShapePalette(
    val primarySecondary: List<Color>,
    val tertiary: List<Color>,
    val favourite: List<Color>,
)

@Composable
internal fun KineticShapesBackground(
    artworkKey: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    state: KineticShapesState = remember(artworkKey) { KineticShapesState() },
) {
    val scheme = colorScheme
    val backgroundColor = playerItemBackgroundColor
    val shaderMode = LocalPlayerItemTheme.current == SongItemTheme.Shader
    val dark = LocalIsDarkTheme.current
    val favouriteAccent = LocalPlayerFavouriteAccent.current
    val shapePalette = remember(scheme, backgroundColor, shaderMode, dark, favouriteAccent) {
        fun Color.withTextureHeadroom() = if (shaderMode) kineticShaderTint(dark) else this
        KineticShapePalette(
            primarySecondary = listOf(
                scheme.primary,
                scheme.primaryFixed,
                scheme.primaryFixedDim,
                scheme.primaryContainer,
                scheme.secondary,
                scheme.secondaryFixed,
                scheme.secondaryFixedDim,
                scheme.secondaryContainer,
            ).map { it.visibleOnBackground(backgroundColor).withTextureHeadroom() },
            tertiary = listOf(
                scheme.tertiary,
                scheme.tertiaryFixed,
                scheme.tertiaryFixedDim,
                scheme.tertiaryContainer,
            ).map { it.visibleOnBackground(backgroundColor).withTextureHeadroom() },
            favourite = favouriteAccent.favouriteTones(backgroundColor).map { it.withTextureHeadroom() },
        )
    }
    val primarySecondaryColors = shapePalette.primarySecondary
    val tertiaryColors = shapePalette.tertiary
    val favouriteColors = shapePalette.favourite
    val playButtonPath = kineticPlayButtonPath()
    // Keep unit paths centered at the origin and immutable so Skia caches their GPU geometry.
    val paths = remember(playButtonPath) {
        val centeredPlayButton = Path().apply {
            fillType = playButtonPath.fillType
            addPath(playButtonPath)
            translate(Offset(-0.5f, -0.5f))
        }
        KineticShapeGeometry.centeredPolygonPaths + centeredPlayButton
    }
    val density = LocalDensity.current.density
    val motion = LocalPlayerMotion.current
    val beat = LocalPlayerBeat.current
    val animate = active && LocalPlayerVisualsActive.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (constraints.maxWidth <= 0 || constraints.maxHeight <= 0) {
            return@BoxWithConstraints
        }
        // Construct the world during composition, not during measure/layout.
        // Native Compose may process a layout callback on a separate thread;
        // writing snapshot state there can dispatch work on the wrong thread.
        val world = remember(artworkKey, density, state) {
            state.world(
                constraints.maxWidth.toFloat().coerceAtLeast(1f),
                constraints.maxHeight.toFloat().coerceAtLeast(1f),
                density,
                artworkKey.hashCode(),
            )
        }
        SideEffect { world.resize(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()) }
        var frame by remember(world) { mutableIntStateOf(0) }
        val parallax = remember(world) { KineticParallax() }
        val shapePool = remember(world) { ArrayList<VisibleKineticShape>() }
        val baseShapes = remember(world) { ArrayList<VisibleKineticShape>() }
        val tertiaryShapes = remember(world) { ArrayList<VisibleKineticShape>() }

        LaunchedEffect(world, animate, beat, motion) {
            if (!animate) return@LaunchedEffect
            val interpolator = DeviceMotionInterpolator()
            var lastFrame = 0L
            while (coroutineContext.isActive) {
                val now = withFrameNanos { it }
                val elapsedNanos = if (lastFrame == 0L) Long.MAX_VALUE else now - lastFrame
                if (elapsedNanos < 15_000_000L) {
                    val waitMs = ((15_000_000L - elapsedNanos) / 1_000_000L).coerceAtLeast(1L)
                    delay(waitMs.milliseconds)
                    continue
                }
                val delta = if (lastFrame == 0L) 1f / 60f
                else (elapsedNanos / 1_000_000_000f).coerceIn(0f, 1f / 30f)
                lastFrame = now
                if (delta > 0f) {
                    parallax.offset = interpolator.update(motion.value, delta).tilt
                    world.step(delta, beat?.value?.level(now) ?: 0f)
                    frame++
                }
                delay(12.milliseconds)
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            frame
            val visibleHalfWidth = size.width / (2f * SHAPE_ZOOM)
            val visibleHalfHeight = size.height / (2f * SHAPE_ZOOM)
            val visibleLeft = size.width / 2f - visibleHalfWidth
            val visibleRight = size.width / 2f + visibleHalfWidth
            val tertiaryShift = world.tertiaryCameraOffset - world.cameraOffset
            // Divide by zoom so the depth range stays consistent in screen dp.
            val parallaxRange = 48f * density / SHAPE_ZOOM
            baseShapes.clear()
            tertiaryShapes.clear()
            var poolIndex = 0
            for (body in world.bodies) {
                val offset = world.cameraOffsetFor(body.layer)
                val visibleTop = size.height / 2f - visibleHalfHeight - offset
                val visibleBottom = size.height / 2f + visibleHalfHeight - offset
                if (
                    body.maxX < visibleLeft - parallaxRange ||
                    body.minX > visibleRight + parallaxRange ||
                    body.maxY < visibleTop - parallaxRange ||
                    body.minY > visibleBottom + parallaxRange
                ) continue
                val depth = (if (body.layer == KineticShapeLayer.Tertiary) 1f else 0.45f) *
                    (body.radius / (50f * density)).coerceIn(0.45f, 1f)
                val parallaxScale = -parallaxRange * depth
                val shiftX = parallax.offset.x * parallaxScale
                // Put both silhouettes in the primary layer's coordinate space so
                // their intersections use their actual on-screen positions.
                val shiftY = parallax.offset.y * parallaxScale +
                    if (body.layer == KineticShapeLayer.Tertiary) tertiaryShift else 0f
                if (poolIndex == shapePool.size) shapePool.add(VisibleKineticShape())
                val shape = shapePool[poolIndex++].also { it.set(body, shiftX, shiftY) }
                if (body.layer == KineticShapeLayer.PrimarySecondary) baseShapes.add(shape)
                else tertiaryShapes.add(shape)
            }
            scale(scaleX = SHAPE_ZOOM, scaleY = SHAPE_ZOOM, pivot = size.center) {
                translate(top = world.cameraOffset) {
                    // First: all sizes in the primary/secondary color families.
                    for (shape in baseShapes) {
                        drawKineticShape(
                            shape,
                            paths[shape.body.shapeIndex],
                            primarySecondaryColors[shape.body.colorIndex],
                        )
                    }
                    // Second: medium and large shapes in the tertiary color family.
                    for (shape in tertiaryShapes) {
                        drawKineticShape(
                            shape,
                            paths[shape.body.shapeIndex],
                            tertiaryColors[shape.body.colorIndex],
                        )
                    }
                    // Clip only overlapping bounds with cached unit paths.
                    for (a in baseShapes) for (b in tertiaryShapes) {
                        drawKineticOverlap(
                            a,
                            b,
                            paths,
                            favouriteColors[(a.body.colorIndex + b.body.colorIndex) % favouriteColors.size],
                        )
                    }
                }
            }
        }
    }
}

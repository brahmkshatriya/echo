package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.toPath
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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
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
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseGapWidth
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseLargeIconSize
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseReferenceSize
import dev.brahmkshatriya.echo.app.ui.player.components.PlayPauseStrokeWidth
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.MotionLyricsTiming
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.rememberLyricsStructure
import dev.brahmkshatriya.echo.app.ui.theme.LocalPlayerItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.playerItemBackgroundColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_play_arrow
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.isActive
import org.jetbrains.compose.resources.vectorResource

private const val ShapeZoom = 2.5f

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
private const val ShapeMinimumContrast = 1.9f

internal fun kineticShaderBlendMode(dark: Boolean): BlendMode =
    if (dark) BlendMode.Plus else BlendMode.Multiply

internal fun Color.kineticShaderTint(dark: Boolean): Color {
    // Additive tint leaves a little room for dark fluid. A lighter multiplier keeps
    // bright fluid visible inside the colored silhouettes in light mode.
    fun channel(value: Float) = if (dark) value * 0.8f else 0.36f + value * 0.64f
    return copy(red = channel(red), green = channel(green), blue = channel(blue))
}

/** Keep the paused world when its Nav3 entry is covered by queue. */
internal class KineticShapesState {
    val polygons by lazy { kineticShapePolygons() }
    private val contours by lazy {
        polygons.map(::KineticShapeContour) + KineticShapeContour(playbackTrackClover6Sided())
    }
    private var simulation: KineticShapesSimulation? = null
    private var worldDensity = Float.NaN
    private var worldSeed = 0

    fun world(width: Float, height: Float, density: Float, seed: Int): KineticShapesSimulation {
        if (simulation == null || worldDensity != density || worldSeed != seed) {
            simulation = KineticShapesSimulation(
                width, height, density, seed, contours,
                zoom = ShapeZoom,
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

private data class VisibleKineticShape(val body: KineticShapeBody, val path: Path, val bounds: Rect)
private class KineticParallax {
    var offset = Offset.Zero
}

/** A transformed silhouette in world coordinates, before camera movement and zoom. */
private fun KineticShapeBody.updateWorldPath(path: Path, normalizedPath: Path, matrix: Matrix) {
    matrix.reset()
    matrix.translate(x, y)
    matrix.rotateZ(angle * (180f / PI.toFloat()))
    val diameter = effectiveRadius * 2f
    matrix.scale(diameter, diameter)
    matrix.translate(-0.5f, -0.5f)
    path.apply {
        rewind()
        fillType = normalizedPath.fillType
        addPath(normalizedPath)
        transform(matrix)
    }
}

private fun Color.contrastOn(background: Color): Float {
    val foregroundLuminance = luminance()
    val backgroundLuminance = background.luminance()
    return (max(foregroundLuminance, backgroundLuminance) + 0.05f) /
            (min(foregroundLuminance, backgroundLuminance) + 0.05f)
}

private fun Color.visibleOnBackground(background: Color): Color {
    if (contrastOn(background) >= ShapeMinimumContrast) return this

    val original = convert(ColorSpaces.Oklab)
    val preferLight = Color.White.contrastOn(background) > Color.Black.contrastOn(background)
    val extremeTone = if (preferLight) 1f else 0f
    fun withTone(tone: Float) =
        Color(tone, original.green, original.blue, original.alpha, colorSpace = ColorSpaces.Oklab)
            .convert(ColorSpaces.Srgb)

    val extreme = withTone(extremeTone)
    if (extreme.contrastOn(background) < ShapeMinimumContrast)
        return if (preferLight) Color.White else Color.Black

    var tooClose = original.red
    var sufficient = extremeTone
    repeat(10) {
        val midpoint = (tooClose + sufficient) / 2f
        if (withTone(midpoint).contrastOn(background) >= ShapeMinimumContrast) sufficient = midpoint
        else tooClose = midpoint
    }
    return withTone(sufficient)
}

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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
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
    val dark = isSystemInDarkTheme()
    fun Color.withTextureHeadroom() = if (shaderMode) kineticShaderTint(dark) else this
    val primarySecondaryColors = listOf(
        scheme.primary,
        scheme.primaryFixed,
        scheme.primaryFixedDim,
        scheme.primaryContainer,
        scheme.secondary,
        scheme.secondaryFixed,
        scheme.secondaryFixedDim,
        scheme.secondaryContainer,
    ).map { it.visibleOnBackground(backgroundColor).withTextureHeadroom() }
    val tertiaryColors = listOf(
        scheme.tertiary,
        scheme.tertiaryFixed,
        scheme.tertiaryFixedDim,
        scheme.tertiaryContainer,
    ).map { it.visibleOnBackground(backgroundColor).withTextureHeadroom() }
    val favouriteColors = LocalPlayerFavouriteAccent.current.favouriteTones(backgroundColor)
        .map { it.withTextureHeadroom() }
    val polygons = state.polygons
    val paths = polygons.map { it.toPath() } + kineticPlayButtonPath()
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
        val transformedPaths = remember(world) { ArrayList<Path>() }
        val transform = remember(world) { Matrix() }
        val baseShapes = remember(world) { ArrayList<VisibleKineticShape>() }
        val tertiaryShapes = remember(world) { ArrayList<VisibleKineticShape>() }

        LaunchedEffect(world, animate, beat, motion) {
            if (!animate) return@LaunchedEffect
            val interpolator = DeviceMotionInterpolator()
            var lastFrame = 0L
            while (coroutineContext.isActive) {
                val now = withFrameNanos { it }
                val delta = if (lastFrame == 0L) 1f / 60f
                else ((now - lastFrame) / 1_000_000_000f).coerceIn(0f, 1f / 30f)
                lastFrame = now
                if (delta > 0f) {
                    parallax.offset = interpolator.update(motion.value, delta).tilt
                    world.step(delta, beat?.value?.level(now) ?: 0f)
                    frame++
                }
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            frame
            val visibleHalfWidth = size.width / (2f * ShapeZoom)
            val visibleHalfHeight = size.height / (2f * ShapeZoom)
            val visibleLeft = size.width / 2f - visibleHalfWidth
            val visibleRight = size.width / 2f + visibleHalfWidth
            val tertiaryShift = world.tertiaryCameraOffset - world.cameraOffset
            // Divide by zoom so the depth range stays consistent in screen dp.
            val parallaxRange = 48f * density / ShapeZoom
            baseShapes.clear()
            tertiaryShapes.clear()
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
                val index = baseShapes.size + tertiaryShapes.size
                if (index == transformedPaths.size) transformedPaths.add(Path())
                val path = transformedPaths[index]
                body.updateWorldPath(path, paths[body.shapeIndex], transform)
                val depth = (if (body.layer == KineticShapeLayer.Tertiary) 1f else 0.45f) *
                        (body.radius / (50f * density)).coerceIn(0.45f, 1f)
                path.translate(parallax.offset * (-parallaxRange * depth))
                // Put both silhouettes in the primary layer's coordinate space so
                // their intersections use their actual on-screen positions.
                if (body.layer == KineticShapeLayer.Tertiary)
                    path.translate(Offset(0f, tertiaryShift))
                val shape = VisibleKineticShape(body, path, path.getBounds())
                if (body.layer == KineticShapeLayer.PrimarySecondary) baseShapes.add(shape)
                else tertiaryShapes.add(shape)
            }
            scale(scaleX = ShapeZoom, scaleY = ShapeZoom, pivot = size.center) {
                translate(top = world.cameraOffset) {
                    // First: all sizes in the primary/secondary color families.
                    for ((body, path) in baseShapes) drawPath(
                        path,
                        primarySecondaryColors[body.colorIndex],
                    )
                    // Second: medium and large shapes in the tertiary color family.
                    for ((body, path) in tertiaryShapes) drawPath(
                        path,
                        tertiaryColors[body.colorIndex],
                    )
                    // Clip only the overlapping bounds. This avoids constructing new
                    // intersection paths on the UI thread for each pair on every frame.
                    for ((a, path, bounds) in baseShapes) for ((b, path1, bounds1) in tertiaryShapes) {
                        if (!bounds.overlaps(bounds1)) continue
                        val overlap = bounds.intersect(bounds1)
                        clipRect(overlap.left, overlap.top, overlap.right, overlap.bottom) {
                            clipPath(path) {
                                drawPath(
                                    path1,
                                    favouriteColors[(a.colorIndex + b.colorIndex) % favouriteColors.size]
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

package dev.brahmkshatriya.echo.app.platform

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val MAX_VARIABLE_TYPEFACE_CACHE_SIZE: Int = 256
internal const val BLOOM_RING_STEPS: Int = 8

internal val BLOOM_RING_COS: FloatArray = FloatArray(BLOOM_RING_STEPS) { step ->
    cos(step * (2f * PI.toFloat() / BLOOM_RING_STEPS))
}

internal val BLOOM_RING_SIN: FloatArray = FloatArray(BLOOM_RING_STEPS) { step ->
    sin(step * (2f * PI.toFloat() / BLOOM_RING_STEPS))
}

internal fun variableLyricsFontKey(weight: Int, roundness: Int): Int = (weight shl 8) or roundness

internal fun variableTextUniformFontKey(weight: Int, width: Int): Int = (weight shl 9) or width

internal fun quantizeUniformWeight(rawWeight: Float): Int =
    ((rawWeight / 8f).roundToInt() * 8).coerceIn(1, 1000)

internal fun clampUniformWidth(rawWidth: Float): Int =
    rawWidth.roundToInt().coerceIn(25, 200)

internal fun resolveUniformBaselineY(
    canvasHeight: Float,
    offsetY: Float,
    baseline: Float,
    scale: Float,
    scaleFromBottom: Boolean,
): Float = if (scaleFromBottom) {
    canvasHeight - (canvasHeight - offsetY - baseline) * scale
} else {
    offsetY + baseline * scale
}

internal data class HorizontalRevealGeometry(
    val currentIndex: Int,
    val currentBaseline: Float,
    val revealX: Float,
    val feather: Float,
)

internal fun computeHorizontalRevealGeometry(
    clampedReveal: Float,
    glyphCount: Int,
    glyphXPositions: FloatArray,
    glyphBaselines: FloatArray,
    glyphRightPositions: FloatArray?,
    offsetX: Float,
    fontSizePx: Float,
    horizontalRevealFeather: Float,
): HorizontalRevealGeometry {
    val currentIndex = clampedReveal.toInt().coerceIn(0, (glyphCount - 1).coerceAtLeast(0))
    val fraction = (clampedReveal - currentIndex).coerceIn(0f, 1f)
    val currentBaseline = glyphBaselines.getOrElse(currentIndex) { 0f }
    val left = offsetX + glyphXPositions.getOrElse(currentIndex) { 0f }
    val right = offsetX + (
        glyphRightPositions?.getOrNull(currentIndex)
            ?: glyphXPositions.getOrNull(currentIndex + 1)
            ?: (glyphXPositions.getOrElse(currentIndex) { 0f } + fontSizePx * 0.55f)
        )
    val revealX = left + (right - left).coerceAtLeast(0f) * fraction
    val feather = fontSizePx * horizontalRevealFeather.coerceAtLeast(0f)
    return HorizontalRevealGeometry(
        currentIndex = currentIndex,
        currentBaseline = currentBaseline,
        revealX = revealX,
        feather = feather,
    )
}

/**
 * Bounded insertion-ordered LRU cache lookup for platform typeface caches.
 * Maintains insertion/access recency and evicts the oldest entry when exceeding [maxSize].
 */
internal inline fun <K, V> LinkedHashMap<K, V>.getOrPutBounded(
    key: K,
    maxSize: Int = MAX_VARIABLE_TYPEFACE_CACHE_SIZE,
    create: () -> V,
): V {
    val existing = remove(key)
    if (existing != null) {
        put(key, existing)
        return existing
    }
    val created = create()
    put(key, created)
    while (size > maxSize) {
        val oldestKey = entries.firstOrNull()?.key ?: break
        remove(oldestKey)
    }
    return created
}

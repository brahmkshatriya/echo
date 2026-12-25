package dev.brahmkshatriya.echo.app.playback

const val BEAT_UPDATES_PER_SECOND = 60
private const val BEAT_INTERVAL_US = 1_000_000L / BEAT_UPDATES_PER_SECOND
private const val SAMPLE_TIMESTAMP_TOLERANCE_US = 7_500L
private const val STALE_LIVE_BEAT_US = 250_000L

class BassSamples(
    val startUs: Long,
    val intervalUs: Long,
    val levels: FloatArray,
) {
    val endUs: Long get() = startUs + intervalUs * levels.lastIndex

    fun levelAt(positionUs: Long, interpolate: Boolean): Float {
        val offset = (positionUs - startUs).coerceIn(0L, endUs - startUs)
        val index = (offset / intervalUs).toInt()
        val from = levels[index]
        if (!interpolate) return from
        val to = levels.getOrNull(index + 1) ?: return from
        return from + (to - from) * ((offset % intervalUs).toFloat() / intervalUs)
    }
}

internal fun List<BassSamples>.timedBeatAt(positionUs: Long, interpolate: Boolean = true): Float? {
    val result = binarySearchBy(positionUs) { it.startUs }
    if (result >= 0) return this[result].levels.first()
    val nextIndex = -result - 1
    val previous = getOrNull(nextIndex - 1)
    val next = getOrNull(nextIndex)
    val sincePrevious = previous?.let { positionUs - it.endUs } ?: Long.MAX_VALUE
    val untilNext = next?.let { it.startUs - positionUs } ?: Long.MAX_VALUE
    if (previous != null && sincePrevious <= 0L) return previous.levelAt(positionUs, interpolate)
    if (previous != null && next != null) {
        val separation = next.startUs - previous.endUs
        // Adjacent FFT samples often land in different decoder buffers.
        // A larger gap represents missing audio and should never be interpolated across.
        if (separation <= maxOf(
                previous.intervalUs,
                next.intervalUs
            ) + SAMPLE_TIMESTAMP_TOLERANCE_US
        ) {
            val from = previous.levels.last()
            if (!interpolate) return from
            return from + (next.levels.first() - from) * (sincePrevious.toFloat() / separation)
        }
    }
    return when {
        sincePrevious <= untilNext && sincePrevious <= SAMPLE_TIMESTAMP_TOLERANCE_US -> previous?.levels?.last()
        untilNext <= SAMPLE_TIMESTAMP_TOLERANCE_US -> next?.levels?.first()
        else -> null
    }
}

/** Live FFTs have no lookahead. Ramp toward each sample over one FFT period. */
internal class LiveBeatInterpolation {
    private var startsAtUs = 0L
    private var start = 0f
    private var target = 0f

    fun update(level: Float, nowUs: Long) {
        start = levelAt(nowUs)
        target = level
        startsAtUs = nowUs
    }

    fun levelAt(nowUs: Long, interpolate: Boolean = true): Float {
        val elapsedUs = nowUs - startsAtUs
        if (elapsedUs > STALE_LIVE_BEAT_US) return 0f
        if (!interpolate) return target
        val fraction = (elapsedUs.toFloat() / BEAT_INTERVAL_US).coerceIn(0f, 1f)
        return start + (target - start) * fraction
    }

    fun reset() {
        start = 0f
        target = 0f
    }
}

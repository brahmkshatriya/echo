package dev.brahmkshatriya.echo.app.playback

internal const val BeatUpdatesPerSecond = 30
private const val BeatIntervalUs = 1_000_000L / BeatUpdatesPerSecond
private const val SampleTimestampToleranceUs = 7_500L

internal class BassSamples(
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
            ) + SampleTimestampToleranceUs
        ) {
            val from = previous.levels.last()
            if (!interpolate) return from
            return from + (next.levels.first() - from) * (sincePrevious.toFloat() / separation)
        }
    }
    return when {
        sincePrevious <= untilNext && sincePrevious <= SampleTimestampToleranceUs -> previous?.levels?.last()
        untilNext <= SampleTimestampToleranceUs -> next?.levels?.first()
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
        if (!interpolate) return target
        val fraction = ((nowUs - startsAtUs).toFloat() / BeatIntervalUs).coerceIn(0f, 1f)
        return start + (target - start) * fraction
    }

    fun reset() {
        start = 0f
        target = 0f
    }
}

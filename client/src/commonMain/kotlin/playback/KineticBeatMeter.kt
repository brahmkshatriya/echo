package dev.brahmkshatriya.echo.app.playback

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

internal const val KINETIC_BEAT_WINDOW_MS = 89
private const val BEAT_SPECTRUM_HIGH_HZ = 1_627.5f
internal const val KINETIC_BEAT_HIGH_HZ = BEAT_SPECTRUM_HIGH_HZ * 0.5f

/** Measures beat intensity from the low-frequency spectrum. */
internal class KineticBeatMeter(sampleRate: Int, fftSize: Int, intervalSeconds: Float) {
    private val barCount = 200
    private val beatBarCount = 81
    private val heightFloor = 2.5f
    private val heightSpan = 17.5f
    private val lowerHz = 0.1f
    private val frequency = FloatArray(barCount) { index ->
        val firstHalfIndex = minOf(index, barCount - index)
        // Each half has 70 active bars, with 15 padding bars on each side.
        val position = firstHalfIndex - 15
        if (position !in 0 until 70) 0f
        else lowerHz + (BEAT_SPECTRUM_HIGH_HZ - lowerHz) * (position - 28).mod(70) / 70f
    }

    // The capture averages pairs of samples before spectrum analysis.
    // The bar frequencies use the original sample rate.
    private val binPosition = FloatArray(barCount) { frequency[it] * 0.5f * fftSize / sampleRate }
    private val frequencyWeight =
        FloatArray(barCount) { 0.925f + 0.0075f * aWeightDb(frequency[it]) }
    private val filterRadius = 52
    private val filter = FloatArray(filterRadius * 2 + 1) { index ->
        val distance = index - filterRadius
        exp(-distance * distance / (2f * 20f * 20f))
    }.apply {
        val total = sum()
        for (index in indices) this[index] *= -2f / total
        this[filterRadius] += 1f
    }
    private val filterScale = filter.sumOf { abs(it.toDouble()) }.toFloat()
    private val spectrum = FloatArray(barCount)
    private val smoothed = FloatArray(beatBarCount)
    private val barMix = 1f - (2f / 3f).pow(intervalSeconds * 60f)
    private val beatMix = 1f - 0.6f.pow(intervalSeconds * 60f)
    private val peakAttack = 1f - 0.1f.pow(intervalSeconds * 60f)
    private val peakRelease = 1f - 0.99f.pow(intervalSeconds * 60f)
    private var peakLevel = 1000f / 32_768f
    private var beat = 0f

    fun updatePeak(peak: Float) {
        val peakMix = if (peak > peakLevel) peakAttack else peakRelease
        peakLevel += (peak - peakLevel) * peakMix
    }

    fun update(magnitudes: FloatArray, peak: Float): Float {
        updatePeak(peak)
        // Convert full-scale sinusoid amplitudes to bar heights.
        val outputGain = 234.375f * 0.535f / peakLevel.coerceAtLeast(1f / 32_768f)
        for (index in spectrum.indices) {
            val bin = binPosition[index].toInt()
            spectrum[index] = if (frequency[index] < 1f || bin >= magnitudes.lastIndex) 0f
            else magnitudes[bin] + (magnitudes[bin + 1] - magnitudes[bin]) * (binPosition[index] - bin)
        }
        var sum = 0f
        var finalBar = 0f
        for (index in smoothed.indices) {
            var filtered = 0f
            val first = maxOf(0, index - filterRadius)
            val last = minOf(spectrum.lastIndex, index + filterRadius)
            for (neighbor in first..last) {
                filtered += spectrum[neighbor] * filter[neighbor - index + filterRadius]
            }
            val height =
                filtered.coerceAtLeast(0f) * frequencyWeight[index] * outputGain / filterScale
            smoothed[index] += (height - smoothed[index]) * barMix
            finalBar = ((smoothed[index] - heightFloor) / heightSpan).coerceIn(0f, 1f)
            sum += finalBar
        }
        // Compare the last bar with the accumulated preceding bars.
        val reading = (sum / beatBarCount + maxOf(finalBar, sum - finalBar)) * 0.5f
        beat += (reading - beat) * beatMix

        return beat
    }

    private fun aWeightDb(hz: Float): Float {
        if (hz < 1f) return 0f
        val squared = hz.toDouble() * hz
        val upper = 12_194.0 * 12_194.0
        val weighted = upper * squared * squared /
                ((squared + 424.4) * sqrt((squared + 11_599.3) * (squared + 544_496.4)) * (squared + upper))
        return (20.0 * log10(weighted) + 2.0).toFloat()
    }
}

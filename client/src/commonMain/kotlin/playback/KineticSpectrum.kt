package dev.brahmkshatriya.echo.app.playback

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A centered Hann-windowed spectrum, computed on the decoder worker. */
class KineticSpectrumSampler(sampleRate: Int) {
    private val windowSize = (sampleRate * KINETIC_BEAT_WINDOW_MS / 1_000).coerceAtLeast(2)
    private val size = 1 shl (Int.SIZE_BITS - (windowSize - 1).countLeadingZeroBits())
    val intervalSamples = (sampleRate / BEAT_UPDATES_PER_SECOND).coerceAtLeast(1)
    val intervalUs = intervalSamples * 1_000_000L / sampleRate
    val centerOffsetUs = (windowSize - 1) * 500_000L / sampleRate
    private val samples = FloatArray(windowSize)
    private val hann =
        FloatArray(windowSize) { (0.5 - 0.5 * cos(2.0 * PI * it / (windowSize - 1))).toFloat() }
    private val reversed = IntArray(size) { index ->
        reverseBits(index, size.countTrailingZeroBits())
    }
    private val cosine = FloatArray(size / 2) { cos(-2.0 * PI * it / size).toFloat() }
    private val sine = FloatArray(size / 2) { sin(-2.0 * PI * it / size).toFloat() }
    private val real = FloatArray(size)
    private val imaginary = FloatArray(size)
    private val bins =
        FloatArray(minOf(size / 2, (KINETIC_BEAT_HIGH_HZ * size / sampleRate).toInt() + 2))
    private val meter = KineticBeatMeter(sampleRate, size, intervalSamples.toFloat() / sampleRate)
    private var cursor = 0

    fun add(sample: Float) {
        samples[cursor] = sample
        if (++cursor == windowSize) cursor = 0
    }

    fun warmupGain() {
        var peak = 0f
        for (sample in samples) peak = maxOf(peak, abs(sample))
        meter.updatePeak(peak)
    }

    fun analyze(): Float {
        var peak = 0f
        var sampleIndex = cursor
        for (index in samples.indices) {
            val sample = samples[sampleIndex]
            peak = maxOf(peak, abs(sample))
            real[reversed[index]] = sample * hann[index]
            if (++sampleIndex == windowSize) sampleIndex = 0
        }
        for (index in windowSize until size) real[reversed[index]] = 0f
        imaginary.fill(0f)
        var span = 2
        while (span <= size) {
            val half = span / 2
            val stride = size / span
            for (start in 0 until size step span) {
                for (slot in 0 until half) {
                    val a = start + slot
                    val b = a + half
                    val phase = slot * stride
                    val rotatedReal = real[b] * cosine[phase] - imaginary[b] * sine[phase]
                    val rotatedImaginary = real[b] * sine[phase] + imaginary[b] * cosine[phase]
                    real[b] = real[a] - rotatedReal
                    imaginary[b] = imaginary[a] - rotatedImaginary
                    real[a] += rotatedReal
                    imaginary[a] += rotatedImaginary
                }
            }
            span *= 2
        }
        for (bin in bins.indices) {
            bins[bin] =
                sqrt(real[bin] * real[bin] + imaginary[bin] * imaginary[bin]) * (4f / windowSize)
        }
        return meter.update(bins, peak)
    }

    private fun reverseBits(index: Int, bitCount: Int): Int {
        var source = index
        var target = 0
        repeat(bitCount) {
            target = (target shl 1) or (source and 1)
            source = source ushr 1
        }
        return target
    }
}

package dev.brahmkshatriya.echo.app.playback

import kotlin.math.expm1
import kotlin.math.ln
import kotlin.math.ln1p

// A 40 dB logarithmic taper, shifted so the left endpoint is exactly mute.
private val VolumeSliderLogSpan: Float = 40f * ln(10f) / 20f
private val VolumeSliderGainSpan: Float = expm1(VolumeSliderLogSpan)

/**
 * Converts a linear playback gain (`0f..1f`, or `> 1f` for volume boost) into the perceptual
 * `0f..1f` slider / media-notification position.
 */
internal fun volumeToSliderPosition(volume: Float): Float {
    val clamped = volume.coerceAtLeast(0f)
    return if (clamped > 1f) clamped else ln1p(clamped * VolumeSliderGainSpan) / VolumeSliderLogSpan
}

/**
 * Converts a perceptual `0f..1f` slider / media-notification position (or `> 1f` for boost)
 * back into the linear playback gain applied to the audio engine.
 */
internal fun sliderPositionToVolume(position: Float): Float {
    val clamped = position.coerceAtLeast(0f)
    return if (clamped > 1f) clamped else expm1(clamped * VolumeSliderLogSpan) / VolumeSliderGainSpan
}

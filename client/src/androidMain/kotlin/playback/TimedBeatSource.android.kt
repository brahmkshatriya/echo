@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.brahmkshatriya.echo.app.playback

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.core.net.toUri
import androidx.media3.common.Player
import dev.brahmkshatriya.kmplayer.KMPlayer
import dev.brahmkshatriya.kmplayer.exoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal actual val platformTimedBeatSource: TimedBeatSource? = AndroidTimedBeatSource

private object AndroidTimedBeatSource : TimedBeatSource {
    override fun playhead(player: KMPlayer): BassPlayhead? {
        val exo = player.exoPlayer ?: return null
        val uri = exo.currentMediaItem?.localConfiguration?.uri ?: return null
        if (exo.isCurrentMediaItemLive || uri.path?.endsWith(
                ".m3u8",
                ignoreCase = true
            ) == true
        ) return null
        when (uri.scheme) {
            "file", "https", "http" -> Unit
            else -> return null
        }
        return BassPlayhead(
            uri.toString(), exo.currentPosition * 1_000L, exo.isPlaying,
            exo.playbackParameters.speed.toDouble(),
        )
    }

    override fun observeSeeks(player: KMPlayer, onSeek: (Long) -> Unit): AutoCloseable? {
        val exo = player.exoPlayer ?: return null
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                ) {
                    onSeek(newPosition.positionMs.coerceAtLeast(0L) * 1_000L)
                }
            }
        }
        exo.addListener(listener)
        return AutoCloseable { exo.removeListener(listener) }
    }

    override fun analyze(uri: String, positionUs: Long): Flow<BassSamples> = flow {
        val extractor = MediaExtractor()
        try {
            val parsed = uri.toUri()
            if (parsed.scheme == "file") {
                extractor.setDataSource(requireNotNull(parsed.path))
            } else {
                extractor.setDataSource(
                    uri,
                    mapOf("User-Agent" to System.getProperty("http.agent", "Echo"))
                )
            }
            val track = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: return@flow
            extractor.selectTrack(track)
            val prerollUs = positionUs - 1_250_000L
            if (prerollUs > 0L) {
                extractor.seekTo(prerollUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                // A fragmented file can seek to the start of a much older segment.
                // Skip compressed packets before the pre-roll instead of analyzing them.
                while (extractor.sampleTime in 0L until prerollUs) {
                    currentCoroutineContext().ensureActive()
                    if (!extractor.advance()) break
                }
            }
            val format = extractor.getTrackFormat(track)
            val codec =
                MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var pcm = BassCodecOutput(format, positionUs)
                var inputEnded = false
                var outputEnded = false
                while (!outputEnded) {
                    currentCoroutineContext().ensureActive()
                    while (!inputEnded) {
                        val input = codec.dequeueInputBuffer(0L)
                        if (input >= 0) {
                            val buffer = requireNotNull(codec.getInputBuffer(input))
                            val size = extractor.readSampleData(buffer, 0)
                            inputEnded = size < 0
                            codec.queueInputBuffer(
                                input, 0, size.coerceAtLeast(0),
                                extractor.sampleTime.coerceAtLeast(0L),
                                if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                            )
                            if (!inputEnded) extractor.advance()
                        } else break
                    }
                    val output = codec.dequeueOutputBuffer(info, 10_000L)
                    if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        pcm = BassCodecOutput(codec.outputFormat, positionUs)
                    }
                    if (output >= 0) {
                        val samples = try {
                            val buffer = codec.getOutputBuffer(output)
                            if (buffer == null || info.size == 0) null else pcm.read(buffer, info)
                        } finally {
                            codec.releaseOutputBuffer(output, false)
                        }
                        if (samples != null) emit(samples)
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    }
                }
            } finally {
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }.flowOn(Dispatchers.IO).buffer(0)
}

private class BassCodecOutput(format: MediaFormat, private val positionUs: Long) {
    private val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    private val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    private val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING))
        format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
    private val sampler = KineticSpectrumSampler(sampleRate)
    private var untilAnalysis = sampler.intervalSamples

    fun read(buffer: ByteBuffer, info: MediaCodec.BufferInfo): BassSamples? {
        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> return null
        }
        val frames = info.size / (channels * bytesPerSample)
        val levels = FloatArray((frames + sampler.intervalSamples - 1) / sampler.intervalSamples)
        var size = 0
        var startUs = 0L
        buffer.order(ByteOrder.nativeOrder()).limit(info.offset + info.size).position(info.offset)
        for (index in 0 until frames) {
            var mono = 0f
            repeat(channels) {
                mono += if (bytesPerSample == 2) buffer.short / 32_768f else buffer.float
            }
            sampler.add(mono / channels)
            if (--untilAnalysis > 0) continue
            untilAnalysis = sampler.intervalSamples
            val sampleUs =
                info.presentationTimeUs + index * 1_000_000L / sampleRate - sampler.centerOffsetUs
            if (sampleUs < positionUs - 250_000L) {
                sampler.warmupGain()
                continue
            }
            val beat = sampler.analyze()
            if (sampleUs < positionUs - 30_000L) continue
            if (size == 0) startUs = sampleUs
            levels[size++] = beat
        }
        if (size == 0) return null
        return BassSamples(
            startUs = startUs,
            intervalUs = sampler.intervalUs,
            levels = if (size == levels.size) levels else levels.copyOf(size),
        )
    }
}

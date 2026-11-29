package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.snapshotFlow
import dev.brahmkshatriya.kmplayer.KMPlayer
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal data class BassPlayhead(
    val uri: String,
    val positionUs: Long,
    val playing: Boolean,
    val speed: Double,
)

internal interface TimedBeatSource {
    fun playhead(player: KMPlayer): BassPlayhead?
    fun observeSeeks(player: KMPlayer, onSeek: (Long) -> Unit): AutoCloseable?
    fun analyze(uri: String, positionUs: Long): Flow<BassSamples>
}

internal expect val platformTimedBeatSource: TimedBeatSource?

/** Shares a playback-timed Beat sample between the visual effects on each display frame. */
internal class PlayerBeatPlayback(
    scope: CoroutineScope,
    private val session: PlayerSession,
    private val entryId: Int,
    private val interpolationEnabled: () -> Boolean,
) {
    private class Request(val uri: String, val positionUs: Long)
    private data class PendingSeek(val uri: String, val positionUs: Long, val requestedAt: TimeMark)

    private val source = platformTimedBeatSource
    private val request = MutableStateFlow<Request?>(null)
    private val positionUs = MutableStateFlow(0L)
    private val batches = ArrayDeque<BassSamples>()
    private var unavailable: Request? = null
    private var pendingSeek: PendingSeek? = null

    // Media3 can wait up to a second between work cycles while its audio buffer is full.
    private val clock = PlayerPositionClock(maxSampleAgeNanos = 1_100_000_000L)
    private var lastReportedUs = 0L
    private var lastReportFrameNanos = 0L
    private var wasPlaying = false
    private var sampledFrameNanos = Long.MIN_VALUE
    private var sampledBeat = 0f

    init {
        if (source != null) scope.launch {
            request.collectLatest { current ->
                if (current == null) return@collectLatest
                var decoded = false
                source.analyze(current.uri, current.positionUs)
                    .catch { unavailable = current }
                    .collect { batch ->
                        if (request.value !== current) return@collect
                        decoded = true
                        batches.addLast(batch)
                        positionUs.first { it + 2_000_000 >= batch.endUs }
                    }
                if (!decoded) unavailable = current
            }
        }
        if (source != null) scope.launch {
            snapshotFlow { session.nativePlayer }.collectLatest { player ->
                if (player == null) return@collectLatest
                val observer = source.observeSeeks(player) { targetUs ->
                    if (session.nativePlayer === player && session.currentEntryId == entryId) {
                        source.playhead(player)?.let { seek(it.uri, targetUs) }
                    }
                } ?: return@collectLatest
                try {
                    awaitCancellation()
                } finally {
                    observer.close()
                }
            }
        }
    }

    fun level(frameTimeNanos: Long): Float {
        if (session.currentEntryId != entryId) return 0f
        if (sampledFrameNanos != frameTimeNanos) {
            sampledBeat = readLevel(frameTimeNanos)
            sampledFrameNanos = frameTimeNanos
        }
        return sampledBeat
    }

    private fun readLevel(frameTimeNanos: Long): Float {
        val interpolate = interpolationEnabled()
        val playhead =
            readPlayhead(frameTimeNanos) ?: return session.engine.liveBeatLevel(interpolate)
        if (!playhead.playing) return 0f
        val now = playhead.positionUs
        while (batches.size > 1 && batches[1].endUs < now - 3_000_000) batches.removeFirst()
        return batches.timedBeatAt(now, interpolate)
            ?: if (unavailable === request.value) session.engine.liveBeatLevel(interpolate) else 0f
    }

    private fun seek(uri: String, targetUs: Long) {
        val current = request.value
        val preparingTarget =
            pendingSeek?.uri == uri && current?.uri == uri && unavailable !== current &&
                    targetUs in (current.positionUs - 25_000)..(current.positionUs + 25_000)
        pendingSeek = PendingSeek(uri, targetUs, TimeSource.Monotonic.markNow())
        clock.reset()
        if (uri != current?.uri || (!preparingTarget && batches.timedBeatAt(targetUs) == null)) {
            restartAnalysis(uri, targetUs)
        }
        positionUs.value = targetUs
    }

    private fun restartAnalysis(uri: String, startUs: Long) {
        batches.clear()
        unavailable = null
        request.value = Request(uri, startUs)
    }

    private fun readPlayhead(frameTimeNanos: Long): BassPlayhead? {
        if (session.engine.isCrossfading) return null
        val playhead = session.nativePlayer?.let { source?.playhead(it) } ?: return null
        val reportedUs = playhead.positionUs
        val seek = pendingSeek
        if (seek != null) {
            if (seek.uri == playhead.uri) {
                if (!playhead.playing) return playhead
                val elapsedUs = seek.requestedAt.elapsedNow().inWholeMicroseconds
                val deltaUs = reportedUs - seek.positionUs
                val nearTarget =
                    deltaUs >= -50_000 && deltaUs <= elapsedUs * playhead.speed + 75_000
                if (!nearTarget && elapsedUs < 1_100_000) return playhead.copy(playing = false)
                if (!nearTarget && batches.timedBeatAt(reportedUs) == null) restartAnalysis(
                    playhead.uri,
                    reportedUs
                )
                lastReportedUs = reportedUs
                lastReportFrameNanos = frameTimeNanos
            }
            pendingSeek = null
        }
        val elapsedUs = (frameTimeNanos - lastReportFrameNanos) / 1_000.0 * playhead.speed
        val reportDeltaUs = reportedUs - lastReportedUs
        val newPosition = request.value?.uri != playhead.uri ||
                reportDeltaUs < -50_000 || reportDeltaUs > elapsedUs + 400_000
        if (newPosition) restartAnalysis(playhead.uri, reportedUs)
        if (newPosition || wasPlaying != playhead.playing) clock.reset()
        if (newPosition || reportDeltaUs != 0L || !playhead.playing) {
            lastReportedUs = reportedUs
            lastReportFrameNanos = frameTimeNanos
        }
        wasPlaying = playhead.playing

        val now = (clock.positionAt(
            reportedUs / 1_000, frameTimeNanos, playhead.playing, playhead.speed,
        ) * 1_000).toLong()
        positionUs.value = now
        return playhead.copy(positionUs = now)
    }
}

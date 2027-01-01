package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.brahmkshatriya.echo.app.settings.ReplayGainMode
import dev.brahmkshatriya.echo.app.ui.errors.findEchoException
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive as isScopeActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal const val MAX_AUDIO_FADE_DURATION_MS = 10_000L
private const val PRELOAD_FADE_HEADROOM_MS = 5_000L
private val STUCK_PRELOAD_RELOAD_THRESHOLD = 5.seconds
private val CANCELLED_JOB_DRAIN_TIMEOUT = 50.milliseconds
internal const val MAX_CONSECUTIVE_AUTO_SKIPS = 2
private const val AUTO_SKIP_RESET_PLAYED_MS = 2_000L
private val AUTO_SKIP_RESET_ELAPSED = 3.seconds
private const val WEB_BEAT_FFT_SIZE = 4096

internal fun PlayableMedia.isAutoSkipEligibleSong(): Boolean =
    sourceTrack?.let { it.type == Track.Type.Song || it.type == Track.Type.VideoSong }
        ?: (kind == MediaKind.Audio)
const val MAX_PLAYBACK_VOLUME = 1.5f
internal const val MIN_REPLAY_GAIN_PREAMP_DB = -12
internal const val MAX_REPLAY_GAIN_PREAMP_DB = 12
private const val DEFAULT_MAX_ENGINE_VOLUME = 1000.0

class NoPlayerEngineException(
    message: String = "No player engine extension enabled",
) : IllegalStateException(message)

data class ReplayGainConfig(
    val mode: ReplayGainMode = ReplayGainMode.Auto,
    val preampDb: Int = 0,
    val fallbackPreampDb: Int = 0,
    val preventClipping: Boolean = true,
)

internal fun computeReplayGainMultiplier(
    replayGain: ReplayGain?,
    config: ReplayGainConfig,
    isAlbumSequential: Boolean,
    maxVolume: Double = DEFAULT_MAX_ENGINE_VOLUME,
): Double {
    if (config.mode == ReplayGainMode.Off) return 1.0
    val useAlbum = when (config.mode) {
        ReplayGainMode.Album -> true
        ReplayGainMode.Track -> false
        ReplayGainMode.Auto -> isAlbumSequential
        ReplayGainMode.Off -> return 1.0
    }
    val gainDb: Double?
    val peak: Double?
    if (useAlbum && replayGain?.albumGainDb != null) {
        gainDb = replayGain.albumGainDb
        peak = replayGain.albumPeak ?: replayGain.trackPeak
    } else if (replayGain?.trackGainDb != null) {
        gainDb = replayGain.trackGainDb
        peak = replayGain.trackPeak ?: replayGain.albumPeak
    } else if (replayGain?.albumGainDb != null) {
        gainDb = replayGain.albumGainDb
        peak = replayGain.albumPeak
    } else {
        gainDb = null
        peak = null
    }
    if (gainDb == null || !gainDb.isFinite()) {
        val fallbackDb = config.fallbackPreampDb.coerceIn(MIN_REPLAY_GAIN_PREAMP_DB, MAX_REPLAY_GAIN_PREAMP_DB)
        return if (fallbackDb == 0) 1.0 else 10.0.pow(fallbackDb / 20.0)
    }
    val preampDb = config.preampDb.coerceIn(MIN_REPLAY_GAIN_PREAMP_DB, MAX_REPLAY_GAIN_PREAMP_DB)
    var linear = 10.0.pow((gainDb + preampDb) / 20.0)
    if (config.preventClipping && peak != null && peak.isFinite() && peak > 0.0 && linear * peak > 1.0) {
        linear = 1.0 / peak
    }
    return linear.coerceIn(0.0, maxVolume / 100.0)
}

/** Pluggable engine decks and analyzer events drive playback. Only an active fade needs a frame timer. */
class PlaybackEngine(
    private val session: PlayerSession,
    private val scope: CoroutineScope,
    private val playerCreationDispatcher: CoroutineDispatcher,
) : AutoCloseable {
    private val beatClock = TimeSource.Monotonic.markNow()
    private var audioAnalyzerActive = false

    internal inner class Deck(val player: PlayerDeck) : AutoCloseable {
        private val audioOutputBinding = player.bindAudioOutputs(session.audioOutputs)
        private var analyzer: PlayerAudioAnalyzer? = null
        private var analyzerJob: Job? = null
        var entry: QueueEntry? = null
        var source: MediaQuality? = null
        var timeline: PlayerTimelineState? = null
        var published = false
        var gain = 0f
        var appliedVolume = -1.0
        var commandedPlaying = false
        var handledEnd = false
        var loadStartedMark: TimeMark? = null
        var playbackConfirmMark: TimeMark? = null
        var playbackConfirmPositionMs: Long = 0L
        val beat = LiveBeatInterpolation()
        private var lastSpectrumFrame: PlayerAudioFrame? = null
        private var beatMeter: KineticBeatMeter? = null
        private var spectrumBins = FloatArray(0)
        val stateJob =
            scope.launch {
                player.state.collect { state ->
                    try {
                        onNativeState(this@Deck, state)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        fail("Playback failed", error, entry?.id)
                    }
                }
            }
        val eventsJob =
            scope.launch {
                player.events.collect { event ->
                    try {
                        onNativeEvent(this@Deck, event)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        fail("Playback failed", error, entry?.id)
                    }
                }
            }

        init {
            if (audioAnalyzerActive) {
                syncAudioAnalyzer(true)
            }
        }

        fun syncAudioAnalyzer(active: Boolean) {
            if (active) {
                if (closed || analyzer != null) return
                val created = player.createAudioAnalyzer(
                    PlayerAudioAnalyzerConfig(
                        fftSize = if (player.capabilities.prefersLargeAnalyzerFft) WEB_BEAT_FFT_SIZE else 1024,
                        updateRateHz = BEAT_UPDATES_PER_SECOND,
                        smoothing = 0f,
                    ),
                ) ?: return
                analyzer = created
                analyzerJob = scope.launch { created.frames.collect(::analyzeAudio) }
                return
            }
            val job = analyzerJob
            analyzerJob = null
            job?.cancel()
            val current = analyzer
            analyzer = null
            if (current != null) {
                try {
                    current.close()
                } catch (_: Throwable) {
                }
            }
            resetSpectrum()
        }

        private fun analyzeAudio(frame: PlayerAudioFrame?) {
            if (frame == null) {
                resetSpectrum()
            } else {
                analyzeSpectrum(frame)
            }
        }

        private fun resetSpectrum() {
            lastSpectrumFrame = null
            beat.reset()
        }

        private fun analyzeSpectrum(frame: PlayerAudioFrame) {
            if (frame.sampleRateHz <= 0 ||
                !frame.frequencyResolutionHz.isFinite() ||
                frame.frequencyResolutionHz <= 0f ||
                frame.magnitudesDb.size < 2 ||
                frame.magnitudesDb.size != frame.fftSize / 2
            ) {
                resetSpectrum()
                return
            }
            if (frame.sampleRateHz != lastSpectrumFrame?.sampleRateHz ||
                frame.fftSize != lastSpectrumFrame?.fftSize
            ) {
                beatMeter =
                    KineticBeatMeter(frame.sampleRateHz, frame.fftSize, 1f / BEAT_UPDATES_PER_SECOND)
                val rawBins = (KINETIC_BEAT_HIGH_HZ / frame.frequencyResolutionHz).toInt() + 2
                val bins = minOf(frame.magnitudesDb.size, rawBins).coerceAtLeast(0)
                spectrumBins = FloatArray(bins)
            }
            if (spectrumBins.isEmpty()) {
                resetSpectrum()
                return
            }
            for (bin in spectrumBins.indices) {
                spectrumBins[bin] = 10f.pow(frame.magnitudesDb[bin] / 20f)
            }
            val peak = frame.peak ?: spectrumBins.max()
            beat.update(
                checkNotNull(beatMeter).update(spectrumBins, peak),
                beatClock.elapsedNow().inWholeMicroseconds
            )
            lastSpectrumFrame = frame
        }

        fun ready(): Boolean =
            player.state.value.let {
                val target = session.qualityFor(entry?.id ?: -1)
                it.uri == source?.uri &&
                    source?.uri == target?.uri &&
                    source?.headers == target?.headers &&
                    source?.source == target?.source &&
                    it.status == PlayerMediaStatus.Ready &&
                    !it.isBuffering
            }

        fun crossfadeDurationMs(state: PlayerDeckState): Long? {
            if (state.isLive) return null
            val duration = state.durationMs?.takeIf { it > 0L } ?: return null
            // A fragmented file can report only the duration it has indexed so far.
            return maxOf(duration, entry?.media?.durationMs ?: 0L)
        }

        fun setPlaying(playing: Boolean, force: Boolean = false) {
            if (!force && commandedPlaying == playing) return
            (if (playing) player.play() else player.pause()).getOrThrow()
            commandedPlaying = playing
            if (!playing) beat.reset()
        }

        fun seekTo(positionMs: Long) {
            player.seekTo(positionMs).getOrThrow()
            resetSpectrum()
        }

        suspend fun trySeekToConfirmed(positionMs: Long): Boolean {
            val ok = player.seekToConfirmed(positionMs).isSuccess
            if (ok) resetSpectrum()
            return ok
        }

        fun canSeek(state: PlayerDeckState): Boolean =
            state.uri == source?.uri && state.seekable &&
                (state.status == PlayerMediaStatus.Ready || state.status == PlayerMediaStatus.Ended) &&
                !state.seekBlockedByBuffering

        fun seekBlockedByBuffering(state: PlayerDeckState): Boolean =
            state.seekBlockedByBuffering

        fun stop() {
            setPlaying(false)
            player.stop().getOrThrow()
            entry = null
            source = null
            timeline = null
            published = false
            gain = 0f
            resetSpectrum()
            handledEnd = false
            loadStartedMark = null
            playbackConfirmMark = null
            playbackConfirmPositionMs = 0L
        }

        private var closed = false

        override fun close() {
            if (closed) return
            closed = true
            closeAll(
                { stateJob.cancel() },
                { eventsJob.cancel() },
                { syncAudioAnalyzer(false) },
                audioOutputBinding::close,
                player::close,
            )
        }
    }

    private class Fade(val durationMs: Long, var elapsedMs: Double = 0.0)

    private var decks = emptyList<Deck>()
    private var hasOpenDecksState by mutableStateOf(false)
    private var selected by mutableStateOf<Deck?>(null)
    private var activeEngineState by mutableStateOf<PlayerEngine?>(null)
    private var remoteMode: Boolean = false
    private var remoteVideoEngine: PlayerEngine? = null
    private var remoteVideoDeck by mutableStateOf<PlayerDeck?>(null)
    private var remoteHasVideoDeck by mutableStateOf(false)
    private val remoteBeat = LiveBeatInterpolation()
    internal var onRemoteAnalyzerActiveChanged: ((Boolean) -> Unit)? = null

    val activeEngine: PlayerEngine?
        get() = if (remoteMode) remoteVideoEngine else activeEngineState

    val activeDeck: PlayerDeck?
        get() = if (remoteMode) remoteVideoDeck.takeIf { remoteHasVideoDeck } else selected?.player

    fun enableRemoteMirror(
        videoEngine: PlayerEngine?,
        videoDeck: PlayerDeck?,
        onAnalyzerActiveChanged: (Boolean) -> Unit,
    ) {
        if (!remoteMode) {
            clear()
        }
        remoteMode = true
        remoteVideoEngine = videoEngine
        remoteVideoDeck = videoDeck
        onRemoteAnalyzerActiveChanged = onAnalyzerActiveChanged
    }

    internal fun applyRemoteEngineState(
        isLoading: Boolean,
        volumeValue: Float,
        lastAudible: Float,
        audioInfo: PlayerAudioStreamInfo?,
        hasVideoDeck: Boolean,
    ) {
        if (!remoteMode) return
        loading.value = isLoading
        volume.floatValue = volumeValue.coerceIn(0f, MAX_PLAYBACK_VOLUME)
        lastAudibleVolume.floatValue = lastAudible.coerceIn(0f, MAX_PLAYBACK_VOLUME)
        activeAudioInfo = audioInfo
        remoteHasVideoDeck = hasVideoDeck
    }

    internal fun applyRemoteTimelineInfo(
        isLoading: Boolean,
        audioInfo: PlayerAudioStreamInfo?,
    ) {
        if (!remoteMode) return
        loading.value = isLoading
        activeAudioInfo = audioInfo
    }

    fun applyRemoteBeatLevel(level: Float) {
        if (!remoteMode) return
        remoteBeat.update(level.coerceAtLeast(0f), beatClock.elapsedNow().inWholeMicroseconds)
    }

    fun setPlayerEngine(engine: PlayerEngine?) {
        if (remoteMode) return
        if (activeEngineState === engine) return
        val activeEntryId = session.currentEntryId
        val resumePendingPlay = engine != null && pendingPlayWaitingForEngine && activeEntryId >= 0
        val shouldReload = engine != null && activeEntryId >= 0 && (decks.isNotEmpty() || session.isPlaying)
        clear()
        activeEngineState = engine
        if (engine == null && session.isPlaying) {
            session.pause()
        } else if (resumePendingPlay) {
            dismissNoPlayerEngineErrors()
            session.play()
        } else if (shouldReload) {
            select(activeEntryId, forceReload = true)
        }
    }

    private fun dismissNoPlayerEngineErrors() {
        val staleIds = session.pendingErrors
            .filter { it.error is NoPlayerEngineException }
            .map { it.id }
        staleIds.forEach { session.dismissError(it) }
    }

    val hasOpenDecks: Boolean
        get() = hasOpenDecksState

    /**
     * Releases idle player decks so updated player-engine settings take effect on next playback
     * or dormant native driver processes can hibernate without interrupting active audio.
     */
    fun resetDecksIfIdle(preservePlaybackUiState: Boolean = false) {
        if (closed || decks.isEmpty() || session.isPlaying || isCrossfading) return
        val savedAudioInfo = if (preservePlaybackUiState) activeAudioInfo else null
        val savedCompleted = if (preservePlaybackUiState) completedEntries.toSet() else emptySet()
        savePositions()
        clear()
        if (preservePlaybackUiState) {
            activeAudioInfo = savedAudioInfo
            completedEntries.addAll(savedCompleted)
        }
    }

    val loading = mutableStateOf(false)
    val volume = mutableFloatStateOf(1f)
    val lastAudibleVolume = mutableFloatStateOf(1f)
    var failed by mutableStateOf(false)
        private set
    var activeAudioInfo by mutableStateOf<PlayerAudioStreamInfo?>(null)
        private set
    var onNetworkTelemetry: ((estimatedBandwidthBps: Long?, isRemoteBuffering: Boolean, isRemotePlaying: Boolean, isSeeking: Boolean) -> Unit)? = null

    private var incoming by mutableStateOf<Deck?>(null)
    val isCrossfading: Boolean
        get() = incoming != null

    private var fade: Fade? = null
    private var requestedEntry: Int? = null
    private var switchJob: Job? = null
    private var transitionJob: Job? = null
    private var preloadJob: Job? = null
    private var preloadEntry: Int? = null
    private var preloadStartJob: Job? = null
    private var autoStartJob: Job? = null
    private var fadeJob: Job? = null
    private var endedRecheckJob: Job? = null
    private var radioPreparedForEntryId: Int = -1
    private val completedEntries = mutableSetOf<Int>()
    private val failedPreloads = mutableSetOf<String>()
    private var generation = 0L
    private var preloadSequence = 0L
    private var transitionSequence = 0L
    private var closed = false
    private var pendingPlayWaitingForEngine = false
    private var reportingFailure = false
    private var preparingIncoming = false
    private var consecutiveAutoSkips = 0
    private val autoSkippedEntryIds = mutableSetOf<Int>()
    private val runtimeFailedQualityIds = mutableMapOf<Int, MutableSet<String>>()
    private var ducking = 1f
    private var dismissalGain = 1f
    var audioFadeDurationMs: Long = 0L
        private set
    var replayGainConfig: ReplayGainConfig = ReplayGainConfig()
        private set

    fun setReplayGainConfig(config: ReplayGainConfig) {
        val normalized = config.copy(
            preampDb = config.preampDb.coerceIn(MIN_REPLAY_GAIN_PREAMP_DB, MAX_REPLAY_GAIN_PREAMP_DB),
            fallbackPreampDb = config.fallbackPreampDb.coerceIn(MIN_REPLAY_GAIN_PREAMP_DB, MAX_REPLAY_GAIN_PREAMP_DB),
        )
        if (replayGainConfig == normalized) return
        replayGainConfig = normalized
        applyVolumes()
    }

    fun setAudioFadeDurationMs(durationMs: Long) {
        val clamped = durationMs.coerceIn(0L, MAX_AUDIO_FADE_DURATION_MS)
        if (audioFadeDurationMs == clamped) return
        audioFadeDurationMs = clamped
        if (fade == null) {
            scheduleNextPreload()
            scheduleAutomaticTransition()
        }
    }

    private fun effectiveFadeDurationMs(trackDurationMs: Long): Long {
        val configured = audioFadeDurationMs
        if (configured <= 0L || trackDurationMs <= 0L) return 0L
        return minOf(configured, trackDurationMs / 2L)
    }
    private val seekObservation =
        scope.launch {
            snapshotFlow { session.activeTimeline?.second?.isSeeking == true }
                .collect { seeking ->
                    if (seeking) cancelAutomaticTransition()
                    else {
                        scheduleNextPreload()
                        scheduleAutomaticTransition()
                    }
                }
        }
    private val replayGainShuffleObservation =
        scope.launch {
            snapshotFlow {
                val entryId = selected?.entry?.id ?: return@snapshotFlow null
                session.queueFor(entryId)?.shuffleEnabled
            }.distinctUntilChanged().collect {
                if (replayGainConfig.mode == ReplayGainMode.Auto) applyVolumes()
            }
        }

    fun setVolume(value: Float) {
        volume.floatValue = value.coerceIn(0f, MAX_PLAYBACK_VOLUME)
        if (volume.floatValue > 0f) lastAudibleVolume.floatValue = volume.floatValue
        applyVolumes()
    }

    fun setDucking(value: Float) {
        ducking = value.coerceIn(0f, 1f)
        applyVolumes()
    }

    fun setDismissalGain(value: Float) {
        val gain = value.coerceIn(0f, 1f)
        if (dismissalGain == gain) return
        dismissalGain = gain
        applyVolumes()
    }

    private fun replayGainMultiplierFor(deck: Deck): Double {
        val rg = deck.source?.replayGain ?: deck.source?.source?.replayGain
        val entry = deck.entry
        val isAlbumSequential = if (entry != null) {
            val queue = session.queueFor(entry.id)
            val source = entry.sourceOverride ?: queue?.source
            queue?.shuffleEnabled != true && (source as? QueueSource.Media)?.item is Album
        } else {
            false
        }
        return computeReplayGainMultiplier(
            replayGain = rg,
            config = replayGainConfig,
            isAlbumSequential = isAlbumSequential,
            maxVolume = deck.player.capabilities.maxVolume,
        )
    }

    private fun applyVolumes() {
        decks.forEach { deck ->
            if (deck.player.state.value.status == PlayerMediaStatus.Released) return@forEach
            val rgMultiplier = replayGainMultiplierFor(deck)
            val maxVol = deck.player.capabilities.maxVolume
            val value = (volume.floatValue * ducking * dismissalGain * deck.gain * rgMultiplier * 100.0)
                .coerceIn(0.0, maxVol)
            val muteChanged = (value == 0.0) != (deck.appliedVolume == 0.0)
            if (muteChanged || abs(value - deck.appliedVolume) >= 0.05) {
                val result = deck.player.setVolume(value)
                result.onSuccess {
                    deck.appliedVolume = value
                }.onFailure { err ->
                    session.reportError(
                        "Could not change the audio volume",
                        err,
                        deck.entry?.id,
                    )
                }
            }
        }
    }

    private fun savePosition(deck: Deck?) {
        val state = deck?.player?.state?.value ?: return
        val entry = deck.entry ?: return
        val timeline = deck.timeline ?: return
        if (state.uri != deck.source?.uri || timeline.isAwaitingSeek) return
        if (state.status == PlayerMediaStatus.Ended) {
            completedEntries += entry.id
        } else if (deck.published) {
            timeline.updateBackend(state)
            timeline.freezeAtLivePosition()
        }
    }

    internal fun isEntryCompleted(entryId: Int): Boolean = entryId in completedEntries

    fun savePositions() {
        savePosition(selected)
        savePosition(incoming)
    }

    fun qualityChanged(mediaId: String) {
        if (session.currentMedia?.id == mediaId) select(session.currentEntryId, forceReload = true)
        else {
            // A cached/preloading deck must not keep the old encoding of this item.
            if (incoming?.entry?.media?.id == mediaId) cancelAutomaticTransition()
            ++preloadSequence
            preloadJob?.cancel()
            preloadEntry = null
            scheduleNextPreload()
        }
    }

    internal fun clearRuntimeFailedQualities(entryId: Int) {
        runtimeFailedQualityIds.remove(entryId)
    }

    private fun resetAutoSkipStreak() {
        consecutiveAutoSkips = 0
        autoSkippedEntryIds.clear()
    }

    fun select(id: Int, forceReload: Boolean = false) {
        runtimeFailedQualityIds.remove(id)
        selectInternal(id = id, forceReload = forceReload, resetAutoSkipStreak = true)
    }

    private fun selectInternal(
        id: Int,
        forceReload: Boolean = false,
        resetAutoSkipStreak: Boolean = true,
        initialExcludedQualityIds: Set<String> = emptySet(),
    ) {
        if (closed) return
        if (resetAutoSkipStreak) {
            resetAutoSkipStreak()
        }
        val entry = session.entry(id) ?: return clear()
        if (
            !forceReload &&
            requestedEntry == id &&
            !failed &&
            (switchJob?.isActive == true || selected?.published == true)
        )
            return
        val outgoing = selected
        val standby = incoming
        val standbyTarget = session.qualityFor(id)
        if (
            !forceReload && fade != null && outgoing != null &&
            standby?.entry?.id == id &&
            standby.source?.uri == standbyTarget?.uri &&
            standby.source?.headers == standbyTarget?.headers
        ) {
            try {
                finishTransition(outgoing, standby)
            } catch (error: Exception) {
                fail("Could not transition to the next item", error, id)
            }
            return
        }
        if (decks.isEmpty() && !session.isPlaying && switchJob?.isActive != true) return
        savePosition(selected)
        savePosition(incoming)
        if (completedEntries.remove(entry.id) && !forceReload) {
            session.timelineFor(id).resetPosition(entry.media.startPositionMs)
        }
        val epoch = ++generation
        ++preloadSequence
        ++transitionSequence
        val oldSwitch = switchJob
        val oldPreload = preloadJob
        val oldTransition = transitionJob
        oldSwitch?.cancel()
        oldPreload?.cancel()
        cancelAutomaticTransition()
        endedRecheckJob?.cancel()
        endedRecheckJob = null
        preloadJob = null
        preloadEntry = null
        radioPreparedForEntryId = -1
        failedPreloads.clear()
        requestedEntry = id
        failed = false
        loading.value = true
        activeAudioInfo = null
        // Silence and pause the outgoing deck right away so previous audio cannot keep playing
        // while pending preload/transition jobs finish cancelling.
        selected?.let { current ->
            current.published = false
            current.gain = 0f
            try {
                current.setPlaying(false)
            } catch (_: Throwable) {
            }
        }
        applyVolumes()
        val isCurrentSwitch: () -> Boolean = { !closed && generation == epoch }
        switchJob =
            scope.launch {
                var failureTitle = "Could not create the media player"
                try {
                    drainCancelledJobs(oldSwitch, oldPreload, oldTransition)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentSwitch()) return@launch
                    pruneReleasedDecks()
                    if (decks.isEmpty()) initializeDecks(epoch)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentSwitch() || decks.isEmpty()) return@launch
                    failureTitle = "Could not play media"
                    val deck =
                        decks.firstOrNull { it.entry?.id == id && it.ready() }
                            ?: (if (!forceReload) decks.firstOrNull { it.entry?.id == id } else null)
                            ?: decks.firstOrNull { it !== selected }
                            ?: decks.first()
                    decks.filter { it !== deck }.forEach { it.stop() }
                    deck.setPlaying(false)
                    deck.published = false
                    selected = deck
                    deck.gain = 0f
                    applyVolumes()
                    if (!prepare(
                            deck = deck,
                            entry = entry,
                            forceRefreshInitial = forceReload,
                            forceReloadUnready = true,
                            isStillCurrent = isCurrentSwitch,
                            initialExcludedQualityIds = initialExcludedQualityIds,
                        )
                    ) {
                        if (isCurrentSwitch()) loading.value = false
                        return@launch
                    }
                    restorePosition(deck)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentSwitch()) return@launch
                    deck.timeline?.beginSelection()
                    deck.playbackConfirmMark = null
                    deck.playbackConfirmPositionMs = 0L
                    deck.published = true
                    deck.handledEnd = false
                    deck.gain = 1f
                    loading.value = false
                    deck.setPlaying(session.isPlaying)
                    applyVolumes()
                    onNativeState(deck, deck.player.state.value)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (isCurrentSwitch()) fail(failureTitle, error, id)
                }
            }
    }

    private suspend fun drainCancelledJobs(vararg jobs: Job?) {
        val active = jobs.filter { it != null && it.isActive }
        if (active.isEmpty()) return
        withTimeoutOrNull(CANCELLED_JOB_DRAIN_TIMEOUT) {
            for (job in active) {
                job?.join()
            }
        }
    }

    private suspend fun initializeDecks(expectedEpoch: Long) {
        val engine = activeEngineState ?: run {
            pendingPlayWaitingForEngine = true
            throw NoPlayerEngineException()
        }
        var unboundPlayer: PlayerDeck? = null
        var createdDeck: Deck? = null
        try {
            val config = PlayerDeckConfig(
                requireHls = false,
                audioOnly = null,
                enableCache = true,
            )
            unboundPlayer = withContext(playerCreationDispatcher) {
                ensureActive()
                engine.createDeck(config)
            }
            if (closed || generation != expectedEpoch || decks.isNotEmpty() || activeEngineState !== engine) {
                return
            }
            val primary = Deck(unboundPlayer)
            unboundPlayer = null
            createdDeck = primary
            decks = listOf(primary)
            hasOpenDecksState = true
            pendingPlayWaitingForEngine = false
        } finally {
            // A canceled dispatcher handoff can still leave a player that needs to be closed.
            unboundPlayer?.let { try { it.close() } catch (_: Throwable) {} }
            if (createdDeck != null && createdDeck !in decks) {
                try { createdDeck.close() } catch (_: Throwable) {}
            }
        }
    }

    private fun tryFallbackQualityOnError(
        deck: Deck,
        state: PlayerDeckState,
    ): Boolean {
        val failedEntry = deck.entry ?: return false
        val failedSource = deck.source ?: return false
        if (state.status != PlayerMediaStatus.Error || failedEntry.id != session.currentEntryId) {
            return false
        }
        val tried = runtimeFailedQualityIds.getOrPut(failedEntry.id) { mutableSetOf() }
        tried += failedSource.id
        val fallback = pickFallbackQuality(failedEntry.media, failedSource, tried) ?: return false
        savePosition(deck)
        session.selectFallbackQuality(failedEntry.media.id, fallback.id)
        selectInternal(
            id = failedEntry.id,
            forceReload = true,
            resetAutoSkipStreak = false,
            initialExcludedQualityIds = tried.toSet(),
        )
        return true
    }

    private fun pruneReleasedDecks() {
        val released = decks.filter { it.player.state.value.status == PlayerMediaStatus.Released }
        if (released.isEmpty()) return
        val releasedSet = released.toSet()
        decks = decks.filterNot { it in releasedSet }
        if (selected in releasedSet) selected = null
        if (incoming in releasedSet) incoming = null
        hasOpenDecksState = decks.isNotEmpty()
        closeDecks(released)
    }

    private suspend fun ensureStandbyDeck(current: Deck): Deck? {
        pruneReleasedDecks()
        decks.firstOrNull { it !== current }?.let { return it }
        val engine = activeEngineState ?: return null
        if (closed || decks.isEmpty() || decks.size >= 2) {
            return decks.firstOrNull { it !== current }
        }
        val expectedEpoch = generation
        var unboundPlayer: PlayerDeck? = null
        return try {
            val config = PlayerDeckConfig(
                requireHls = false,
                audioOnly = null,
                enableCache = true,
            )
            unboundPlayer = withContext(playerCreationDispatcher) {
                ensureActive()
                engine.createDeck(config)
            }
            if (closed || generation != expectedEpoch || activeEngineState !== engine || decks.size >= 2) {
                decks.firstOrNull { it !== current }
            } else {
                val standby = Deck(unboundPlayer)
                unboundPlayer = null
                decks += standby
                hasOpenDecksState = true
                standby
            }
        } finally {
            unboundPlayer?.let { try { it.close() } catch (_: Throwable) {} }
        }
    }

    fun setPlaying(playing: Boolean) {
        if (!playing && !reportingFailure) {
            pendingPlayWaitingForEngine = false
            resetAutoSkipStreak()
        }
        try {
            val current = selected?.takeIf { it.published }
            if (playing && current?.player?.state?.value?.status == PlayerMediaStatus.Ended) {
                val entry = current.entry
                val next = session.nextEntryId()
                if (entry != null && next == null && session.repeatMode != RepeatMode.One) {
                    completedEntries.remove(entry.id)
                    current.handledEnd = false
                    seekTo(entry.id, entry.media.startPositionMs)
                    current.setPlaying(true, force = true)
                } else {
                    current.handledEnd = false
                    onEnded(current)
                }
            } else current?.setPlaying(playing)
            incoming?.takeIf { fade != null }?.setPlaying(playing)
            if (!playing) {
                preloadStartJob?.cancel()
                preloadStartJob = null
                autoStartJob?.cancel()
                autoStartJob = null
            } else {
                scheduleNextPreload()
                scheduleAutomaticTransition()
            }
        } catch (error: Exception) {
            fail("Could not change playback", error, session.currentEntryId)
        }
    }

    fun seekTo(id: Int, positionMs: Float) {
        val timeline = session.entry(id)?.let { session.timelineFor(id) } ?: return
        cancelAutomaticTransition()
        endedRecheckJob?.cancel()
        endedRecheckJob = null
        val deck = selected?.takeIf { it.entry?.id == id && it.published }
        val state = deck?.player?.state?.value
        if (deck == null || state == null || !deck.canSeek(state)) {
            timeline.deferSeek(positionMs)
            return
        }
        try {
            timeline.beginSeek(positionMs)
            deck.handledEnd = false
            val targetMs = timeline.positionMs.toLong()
            deck.seekTo(targetMs)
            session.notifySeekApplied(id, targetMs)
            if (session.isPlaying && state.status == PlayerMediaStatus.Ended)
                deck.setPlaying(playing = true, force = true)
        } catch (error: Exception) {
            if (deck.seekBlockedByBuffering(deck.player.state.value)) timeline.deferSeek(positionMs)
            else {
                timeline.cancelPendingSeek()
                session.reportError("Could not seek", error, id)
            }
        }
    }

    private suspend fun prepare(
        deck: Deck,
        entry: QueueEntry,
        forceRefreshInitial: Boolean = false,
        forceReloadUnready: Boolean = false,
        isStillCurrent: () -> Boolean = { true },
        initialExcludedQualityIds: Set<String> = emptySet(),
    ): Boolean {
        val initialSource = session.qualityFor(entry.id) ?: run {
            if (isStillCurrent()) clearDeckBinding(deck)
            return false
        }
        var activeEntry = entry
        val triedQualityIds = initialExcludedQualityIds.toMutableSet()
        var candidate = if (initialSource.id in triedQualityIds) {
            pickFallbackQuality(activeEntry.media, initialSource, triedQualityIds) ?: initialSource
        } else {
            initialSource
        }
        val hadCachedInitial =
            entry.media.isStreamResolved && candidate.isResolved && session.mediaResolver != null
        val initialDeckState = deck.player.state.value
        val initialSameEntry = deck.entry?.id == entry.id
        val initialLoadAge = deck.loadStartedMark?.elapsedNow() ?: Duration.ZERO
        val initialWedgedPreload = forceReloadUnready &&
            initialSameEntry &&
            (initialDeckState.status == PlayerMediaStatus.Opening || initialDeckState.isBuffering) &&
            initialLoadAge >= STUCK_PRELOAD_RELOAD_THRESHOLD
        var forceRefresh =
            hadCachedInitial && (
                forceRefreshInitial ||
                    initialWedgedPreload ||
                    (initialSameEntry && initialDeckState.status == PlayerMediaStatus.Error)
                )
        var refreshedCurrent = forceRefresh
        var lastError: Throwable? = null

        while (true) {
            currentCoroutineContext().ensureActive()
            if (!isStillCurrent()) return false
            val excludedForResolve = triedQualityIds - candidate.id
            triedQualityIds += candidate.id
            val resolved = resolveQualityForPrepare(activeEntry, candidate, forceRefresh, excludedForResolve)
            currentCoroutineContext().ensureActive()
            if (!isStillCurrent()) return false
            val resolvedPair = resolved.getOrNull()
            if (resolvedPair == null) {
                val resolveErr = resolved.exceptionOrNull()
                if (resolveErr is CancellationException) throw resolveErr
                if (resolveErr != null && isNonFallbackStreamError(resolveErr)) throw resolveErr
                lastError = lastError ?: resolveErr
                val nextFallback = pickFallbackQuality(activeEntry.media, candidate, triedQualityIds)
                    ?: throw (lastError ?: IllegalStateException("Unable to resolve ${activeEntry.media.title}"))
                session.selectFallbackQuality(activeEntry.media.id, nextFallback.id)
                candidate = nextFallback
                forceRefresh = false
                refreshedCurrent = false
                continue
            }
            val (media, source) = resolvedPair
            triedQualityIds += source.id
            val effectiveEntry = if (media != activeEntry.media) activeEntry.copy(media = media) else activeEntry
            activeEntry = effectiveEntry

            val openResult = openDeckSource(
                deck = deck,
                entry = effectiveEntry,
                source = source,
                forceRefresh = forceRefresh,
                forceReloadUnready = forceReloadUnready,
                isStillCurrent = isStillCurrent,
            )
            currentCoroutineContext().ensureActive()
            if (!isStillCurrent()) return false
            val openedState = openResult.getOrNull()
            if (openedState == null) {
                val err = openResult.exceptionOrNull()
                if (err is CancellationException) throw err
                if (err == null) return false
                lastError = err
            } else if (openedState.status != PlayerMediaStatus.Error && openedState.status != PlayerMediaStatus.Released) {
                if (source.id != initialSource.id) {
                    session.selectFallbackQuality(media.id, source.id)
                }
                return true
            } else {
                lastError = IllegalStateException(
                    openedState.errorMessage ?: "Unable to open ${media.title}",
                    openedState.errorCause,
                )
            }

            val canRefreshStale = !refreshedCurrent &&
                source.id == initialSource.id &&
                hadCachedInitial &&
                session.mediaResolver != null
            if (canRefreshStale) {
                forceRefresh = true
                refreshedCurrent = true
                continue
            }

            val nextFallback = pickFallbackQuality(media, source, triedQualityIds) ?: throw lastError
            session.selectFallbackQuality(media.id, nextFallback.id)
            candidate = nextFallback
            forceRefresh = false
            refreshedCurrent = false
        }
    }

    private suspend fun resolveQualityForPrepare(
        entry: QueueEntry,
        candidate: MediaQuality,
        forceRefresh: Boolean,
        excludedQualityIds: Set<String> = emptySet(),
    ): Result<Pair<PlayableMedia, MediaQuality>> {
        if (!forceRefresh && excludedQualityIds.isEmpty() && entry.media.isStreamResolved && candidate.isResolved) {
            return Result.success(entry.media to candidate)
        }
        return try {
            Result.success(
                session.resolveEntryMedia(
                    entryId = entry.id,
                    requestedQuality = candidate,
                    forceRefresh = forceRefresh,
                    excludedQualityIds = excludedQualityIds,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun openDeckSource(
        deck: Deck,
        entry: QueueEntry,
        source: MediaQuality,
        forceRefresh: Boolean,
        forceReloadUnready: Boolean,
        isStillCurrent: () -> Boolean = { true },
    ): Result<PlayerDeckState?> {
        currentCoroutineContext().ensureActive()
        if (!isStillCurrent()) return Result.success(null)
        val state = deck.player.state.value
        val resolvedTimeline = session.timelineForOrNull(entry.id)
        if (resolvedTimeline == null) {
            clearDeckBinding(deck)
            return Result.success(null)
        }
        resolvedTimeline.setMetadataDuration(entry.media.durationMs)
        resolvedTimeline.applyInitialStartPosition(entry.media.startPositionMs)
        deck.timeline = resolvedTimeline

        val sameSource = deck.entry?.id == entry.id &&
            state.uri == source.uri &&
            deck.source?.headers == source.headers &&
            deck.source?.source == source.source
        val loadAge = deck.loadStartedMark?.elapsedNow() ?: Duration.ZERO
        val wedgedPreload = forceReloadUnready &&
            sameSource &&
            (state.status == PlayerMediaStatus.Opening || state.isBuffering) &&
            loadAge >= STUCK_PRELOAD_RELOAD_THRESHOLD
        val needsLoad = forceRefresh ||
            !sameSource ||
            wedgedPreload ||
            state.status in listOf(
                PlayerMediaStatus.Idle,
                PlayerMediaStatus.Error,
                PlayerMediaStatus.Released,
                PlayerMediaStatus.Ended,
            )

        if (needsLoad) {
            currentCoroutineContext().ensureActive()
            if (!isStillCurrent()) return Result.success(null)
            deck.setPlaying(false)
            deck.entry = entry
            deck.source = source
            deck.published = false
            deck.handledEnd = false
            deck.loadStartedMark = TimeSource.Monotonic.markNow()
            deck.playbackConfirmMark = null
            deck.playbackConfirmPositionMs = 0L
            val playableSource = buildPlayableSource(source)
            val loadResult = deck.player.load(playableSource, playWhenReady = false, uriOverride = source.uri)
            if (loadResult.isFailure) {
                return Result.failure(
                    loadResult.exceptionOrNull() ?: IllegalStateException("Unable to load ${entry.media.title}"),
                )
            }
        }
        val ready = withTimeoutOrNull(45_000L.milliseconds) {
            deck.player.state.first {
                it.status == PlayerMediaStatus.Released ||
                    (it.uri == source.uri &&
                        (it.status == PlayerMediaStatus.Error ||
                            (it.status == PlayerMediaStatus.Ready && !it.isBuffering)))
            }
        } ?: return Result.failure(IllegalStateException("Timed out opening ${entry.media.title}"))
        currentCoroutineContext().ensureActive()
        if (!isStillCurrent()) return Result.success(null)
        return Result.success(ready)
    }

    private fun buildPlayableSource(source: MediaQuality): PlayableSource =
        source.source ?: if (isLocalMediaUri(source.uri)) {
            PlayableSource.LocalFile(
                path = source.uri,
                mimeType = source.mimeType,
                replayGain = source.replayGain,
            )
        } else {
            PlayableSource.Http(
                uri = source.uri,
                headers = source.headers,
                mimeType = source.mimeType,
                replayGain = source.replayGain,
            )
        }

    private fun pickFallbackQuality(
        media: PlayableMedia,
        failed: MediaQuality,
        triedIds: Set<String>,
    ): MediaQuality? {
        val untried = media.availableQualities.filter { it.id !in triedIds }
        if (untried.isEmpty()) return null
        if (isHlsQuality(failed)) {
            untried.firstOrNull { !isHlsQuality(it) }?.let { return it }
        }
        return untried.first()
    }

    private fun isHlsQuality(quality: MediaQuality): Boolean =
        (quality.source as? PlayableSource.Http)?.format == StreamMedia.Http.Format.Hls ||
            quality.mimeType?.contains("mpegurl", ignoreCase = true) == true ||
            quality.uri.contains(".m3u8", ignoreCase = true) ||
            quality.id.contains("hls", ignoreCase = true) ||
            quality.label.contains("hls", ignoreCase = true)

    private fun clearDeckBinding(deck: Deck) {
        try {
            deck.stop()
        } catch (_: Throwable) {
        }
        deck.entry = null
        deck.source = null
        deck.timeline = null
        deck.published = false
    }

    private suspend fun restorePosition(deck: Deck) {
        val timeline = requireNotNull(deck.timeline)
        val entry = requireNotNull(deck.entry)
        do {
            snapshotFlow { timeline.isSeeking }.first { !it }
            val deferred = timeline.deferredSeekMs
            val desired =
                (deferred ?: timeline.livePositionMs())
                    .let { if (entry.id in completedEntries) entry.media.startPositionMs else it }
            val currentState = awaitSeekableForRestore(deck, desired)
            if (!currentState.seekable) {
                if (timeline.deferredSeekMs != null) timeline.cancelPendingSeek()
                break
            }
            val duration =
                currentState.durationMs?.toFloat()?.takeIf { it > 0f }
                    ?: timeline.durationMs.takeIf { it > 0f }
                    ?: Float.MAX_VALUE
            val target = desired.coerceIn(0f, duration).toLong()
            if (abs(currentState.positionMs - target) > 100L) {
                if (!deck.trySeekToConfirmed(target)) {
                    if (timeline.deferredSeekMs == deferred) timeline.cancelPendingSeek()
                    break
                }
                val result = awaitRestorePosition(deck, target)
                if (result?.status == PlayerMediaStatus.Error) {
                    throw IllegalStateException(
                        result.errorMessage ?: "Could not restore playback position",
                        result.errorCause,
                    )
                }
                if (result == null) {
                    val latest = deck.player.state.value
                    if (latest.status == PlayerMediaStatus.Error) {
                        throw IllegalStateException(
                            latest.errorMessage ?: "Could not restore playback position",
                            latest.errorCause,
                        )
                    }
                    if (latest.status in listOf(PlayerMediaStatus.Ready, PlayerMediaStatus.Ended) && !latest.isBuffering) {
                        timeline.resetPosition(latest.positionMs.toFloat())
                        break
                    }
                    throw IllegalStateException("Could not restore playback position")
                }
            }
            // A saved/queued seek can exceed the duration discovered by the
            // decoder. Acknowledge its clamped value instead of retrying forever.
            if (timeline.deferredSeekMs == deferred) timeline.cancelPendingSeek()
        } while (timeline.deferredSeekMs != null)
    }

    internal fun onNativeEvent(deck: Deck, event: PlayerDeckEvent) {
        if (closed) return
        if (event is PlayerDeckEvent.MediaEnded) {
            handleMediaEndedEvent(deck)
            return
        }
        val errorEvent = event as? PlayerDeckEvent.Error ?: return
        when (errorEvent.code) {
            "audio-output-failed" -> {
                if (deck === selected) {
                    session.reportError(
                        "Could not change audio output",
                        IllegalStateException(errorEvent.message),
                        deck.entry?.id,
                    )
                }
            }
            "deck-seek-failed" -> {
                if (deck === selected && deck.published) {
                    val state = deck.player.state.value
                    if (!deck.seekBlockedByBuffering(state)) {
                        deck.timeline?.cancelPendingSeek()
                        session.reportError(
                            "Could not seek",
                            deckErrorThrowable(errorEvent),
                            deck.entry?.id,
                        )
                    }
                }
            }
            else -> handleFatalDeckEvent(deck, errorEvent)
        }
    }

    private fun handleFatalDeckEvent(deck: Deck, errorEvent: PlayerDeckEvent.Error) {
        if (deck === selected && deck.published && deck.entry?.id == session.currentEntryId) {
            if (!failed) {
                fail("Playback failed", deckErrorThrowable(errorEvent), deck.entry?.id)
            }
            return
        }
        if (deck === incoming && !preparingIncoming) {
            handleIncomingTransitionFailure(
                outgoing = selected,
                failedEntryId = deck.entry?.id,
                error = deckErrorThrowable(errorEvent),
            )
        }
    }

    internal fun onNativeState(deck: Deck, state: PlayerDeckState) {
        if (closed || deck.entry == null) return
        if (deck === selected && deck.published && deck.entry?.id == session.currentEntryId) {
            loading.value = state.isBuffering || state.status == PlayerMediaStatus.Opening
            if (state.uri == deck.source?.uri) {
                activeAudioInfo = state.audioInfo
            }
            val isRemote = deck.source?.let { src ->
                src.uri.isNotBlank() && !isLocalMediaUri(src.uri) && src.source !is PlayableSource.LocalFile
            } == true
            val isSeekingNow = deck.timeline?.let { it.isSeeking || it.isAwaitingSeek } == true
            onNetworkTelemetry?.invoke(
                state.estimatedBandwidthBps,
                isRemote && session.isPlaying && state.isBuffering && state.status == PlayerMediaStatus.Ready,
                isRemote && session.isPlaying && state.isPlaying && !state.isBuffering,
                isSeekingNow,
            )
            if (state.status == PlayerMediaStatus.Error || state.status == PlayerMediaStatus.Released) {
                if (!failed) {
                    if (tryFallbackQualityOnError(deck, state)) return
                    fail(
                        "Playback failed",
                        IllegalStateException(
                            state.errorMessage ?: "The media player stopped unexpectedly",
                            state.errorCause,
                        ),
                        deck.entry?.id,
                    )
                }
                return
            }
            if (
                state.status == PlayerMediaStatus.Ready &&
                !state.isBuffering &&
                state.isPlaying &&
                session.isPlaying
            ) {
                val entryIdForConfirm = deck.entry?.id
                val needsConfirm = consecutiveAutoSkips > 0 ||
                    (entryIdForConfirm != null && entryIdForConfirm in runtimeFailedQualityIds)
                if (needsConfirm) {
                    val startMark = deck.playbackConfirmMark
                    if (startMark == null) {
                        deck.playbackConfirmMark = TimeSource.Monotonic.markNow()
                        deck.playbackConfirmPositionMs = state.positionMs
                    } else if (
                        abs(state.positionMs - deck.playbackConfirmPositionMs) >= AUTO_SKIP_RESET_PLAYED_MS ||
                        startMark.elapsedNow() >= AUTO_SKIP_RESET_ELAPSED
                    ) {
                        if (consecutiveAutoSkips > 0) resetAutoSkipStreak()
                        if (entryIdForConfirm != null) runtimeFailedQualityIds.remove(entryIdForConfirm)
                    }
                }
            }
            val timeline = deck.timeline ?: return
            if (state.isLive && state.status != PlayerMediaStatus.Ended && incoming != null)
                cancelAutomaticTransition()
            if (
                timeline.deferredSeekMs != null &&
                !timeline.isSeeking &&
                deck.canSeek(state)
            )
                seekTo(session.currentEntryId, timeline.deferredSeekMs!!)
            timeline.updateBackend(state)
            if (state.status == PlayerMediaStatus.Ended) {
                if (!timeline.isAwaitingSeek) {
                    endedRecheckJob?.cancel()
                    endedRecheckJob = null
                    onEnded(deck)
                } else {
                    scheduleEndedRecheck(deck)
                }
            } else {
                endedRecheckJob?.cancel()
                endedRecheckJob = null
                if (state.status == PlayerMediaStatus.Ready) deck.handledEnd = false
                scheduleNextPreload()
                scheduleAutomaticTransition()
            }
        } else if (deck === incoming && !preparingIncoming && state.status == PlayerMediaStatus.Error) {
            handleIncomingTransitionFailure(
                outgoing = selected,
                failedEntryId = deck.entry?.id,
                error = IllegalStateException(
                    state.errorMessage ?: "The next item failed",
                    state.errorCause,
                ),
            )
        }
    }

    private fun handleMediaEndedEvent(deck: Deck) {
        if (deck !== selected || !deck.published || deck.entry?.id != session.currentEntryId) return
        val timeline = deck.timeline
        if (timeline == null || !timeline.isAwaitingSeek) {
            endedRecheckJob?.cancel()
            endedRecheckJob = null
            onEnded(deck)
        } else {
            scheduleEndedRecheck(deck)
        }
    }

    private fun scheduleEndedRecheck(deck: Deck) {
        if (endedRecheckJob?.isActive == true) return
        val expectedEntryId = deck.entry?.id ?: return
        endedRecheckJob = scope.launch {
            val timeline = deck.timeline ?: return@launch
            snapshotFlow { timeline.isSeeking || timeline.deferredSeekMs != null }.first { !it }
            while (currentCoroutineContext().isScopeActive && timeline.isAwaitingSeek) {
                timeline.livePositionMs()
                if (!timeline.isAwaitingSeek) break
                delay(100L.milliseconds)
            }
            endedRecheckJob = null
            if (
                !closed &&
                selected === deck &&
                deck.published &&
                deck.entry?.id == expectedEntryId &&
                session.currentEntryId == expectedEntryId &&
                deck.player.state.value.status == PlayerMediaStatus.Ended &&
                !timeline.isAwaitingSeek
            ) {
                onEnded(deck)
            }
        }
    }

    private fun onEnded(deck: Deck) {
        if (deck.handledEnd && incoming == null) return
        val entry = deck.entry ?: return
        if (entry.id != session.currentEntryId) return
        completedEntries += entry.id
        resetAutoSkipStreak()
        if (session.consumeEndOfTrackSleepTimer(entry.id)) {
            deck.handledEnd = true
            cancelAutomaticTransition()
            return
        }
        val next = session.nextEntryId()
        if (session.repeatMode == RepeatMode.One || next == session.currentEntryId) {
            if (!session.isPlaying) return
            deck.handledEnd = true
            completedEntries.remove(deck.entry?.id)
            seekTo(session.currentEntryId, entry.media.startPositionMs)
            deck.setPlaying(playing = true, force = true)
            return
        }
        if (incoming != null && fade != null) {
            finishTransition(deck, incoming!!)
            return
        }
        if (transitionJob?.isActive == true || !session.isPlaying) return
        deck.handledEnd = true
        if (next == null) session.pause() else startAutomaticTransition(deck, next)
    }

    internal fun sleepTimerChanged() {
        if (session.sleepTimer is SleepTimerState.EndOfTrack) {
            cancelAutomaticTransition()
        } else {
            scheduleNextPreload()
            scheduleAutomaticTransition()
        }
    }

    fun queueChanged() {
        if (
            incoming != null &&
            (session.repeatMode == RepeatMode.One ||
                    incoming?.entry?.id != session.nextEntryId())
        )
            cancelAutomaticTransition()
        scheduleNextPreload()
        scheduleAutomaticTransition()
    }

    private fun scheduleNextPreload() {
        preloadStartJob?.cancel()
        preloadStartJob = null
        val current = selected ?: return
        if (!current.published || incoming != null) return
        if (session.radioEnabled && radioPreparedForEntryId != session.currentEntryId) {
            session.selectRadioNext(session.currentEntryId)
            radioPreparedForEntryId = session.currentEntryId
        }
        val id =
            session.nextEntryId()?.takeUnless {
                it == session.currentEntryId || session.repeatMode == RepeatMode.One
            }
        if (preloadEntry != null && preloadEntry != id) {
            ++preloadSequence
            preloadJob?.cancel()
            preloadJob = null
            preloadEntry = null
            decks
                .firstOrNull { it !== current }
                ?.let { standby ->
                    val staleId = standby.entry?.id
                    runCatching { standby.stop() }
                        .onFailure { session.reportError("Could not stop preloading", it, staleId) }
                }
        }
        if (id == null || preloadEntry == id) return
        val entry = session.entry(id) ?: return
        if (
            entry.media.id in failedPreloads ||
            activeEngineState == null ||
            !session.isPlaying ||
            current.timeline?.isAwaitingSeek == true
        )
            return
        val state = current.player.state.value
        if (!state.isPlaying || !current.ready()) return
        val durationMs = current.crossfadeDurationMs(state) ?: return
        val currentPositionMs = current.timeline?.livePositionMs()?.toLong() ?: state.positionMs
        val remainingMs = (durationMs - currentPositionMs).coerceAtLeast(0L)
        // Whichever arrives first: the last fifth, or enough time to prepare
        // the next item five seconds before the automatic fade begins.
        val thresholdMs = maxOf(durationMs / 5, audioFadeDurationMs + PRELOAD_FADE_HEADROOM_MS)
        val waitMs =
            ((remainingMs - thresholdMs).coerceAtLeast(0L) / state.speed.coerceAtLeast(0.01))
                .toLong()
        if (waitMs == 0L) preloadNext(current, entry)
        else
            preloadStartJob =
                scope.launch {
                    delay(waitMs.milliseconds)
                    preloadStartJob = null
                    val latest = current.player.state.value
                    if (
                        selected === current &&
                        current.published &&
                        incoming == null &&
                        session.isPlaying &&
                        session.repeatMode != RepeatMode.One &&
                        session.nextEntryId() == id &&
                        current.timeline?.isAwaitingSeek != true &&
                        current.ready() &&
                        latest.isPlaying &&
                        !latest.isLive
                    )
                        preloadNext(current, entry)
                }
    }

    private fun preloadNext(current: Deck, entry: QueueEntry) {
        val expectedEpoch = generation
        val preloadToken = ++preloadSequence
        val previousPreload = preloadJob
        previousPreload?.cancel()
        preloadEntry = entry.id
        val isCurrentPreload: () -> Boolean = {
            !closed && generation == expectedEpoch && preloadSequence == preloadToken
        }
        preloadJob =
            scope.launch {
                var standby: Deck? = null
                try {
                    drainCancelledJobs(previousPreload)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentPreload()) return@launch
                    standby = ensureStandbyDeck(current) ?: run {
                        if (isCurrentPreload()) preloadEntry = null
                        return@launch
                    }
                    if (!isCurrentPreload()) return@launch
                    standby.gain = 0f
                    applyVolumes()
                    if (!prepare(standby, entry, isStillCurrent = isCurrentPreload)) {
                        if (isCurrentPreload()) preloadEntry = null
                        return@launch
                    }
                    restorePosition(standby)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentPreload()) return@launch
                    scheduleAutomaticTransition()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (!isCurrentPreload() || !currentCoroutineContext().isScopeActive) return@launch
                    failedPreloads += entry.media.id
                    try {
                        standby?.stop()
                    } catch (_: Throwable) {
                    }
                    session.reportError("Could not prepare the next item", error, entry.id)
                }
            }
    }

    private fun scheduleAutomaticTransition() {
        autoStartJob?.cancel()
        autoStartJob = null
        val current = selected ?: return
        if (
            !current.published ||
            incoming != null ||
            !session.isPlaying ||
            session.repeatMode == RepeatMode.One ||
            session.sleepTimer is SleepTimerState.EndOfTrack ||
            current.timeline?.isAwaitingSeek == true
        )
            return
        val state = current.player.state.value
        if (!state.isPlaying || state.isBuffering || state.status != PlayerMediaStatus.Ready)
            return
        val next = session.nextEntryId() ?: return
        if (
            current.entry?.media?.kind != MediaKind.Audio ||
            session.mediaFor(next)?.kind != MediaKind.Audio
        )
            return
        if (current.entry?.media?.id == session.mediaFor(next)?.id) return
        val standby =
            decks.firstOrNull { it !== current && it.entry?.id == next && it.ready() } ?: return
        val durationMs = current.crossfadeDurationMs(state) ?: return
        val fadeMs = effectiveFadeDurationMs(durationMs)
        if (fadeMs <= 0L) return
        val currentPositionMs = current.timeline?.livePositionMs()?.toLong() ?: state.positionMs
        val remainingMs = durationMs - currentPositionMs
        autoStartJob =
            scope.launch {
                delay(
                    ((remainingMs - fadeMs).coerceAtLeast(0L) /
                        state.speed.coerceAtLeast(0.01))
                        .toLong()
                        .milliseconds
                )
                val latest = current.player.state.value
                val latestDurationMs = current.crossfadeDurationMs(latest) ?: return@launch
                val latestFadeMs = effectiveFadeDurationMs(latestDurationMs)
                val latestPositionMs = current.timeline?.livePositionMs()?.toLong() ?: latest.positionMs
                if (
                    latestFadeMs > 0L &&
                    selected === current &&
                    session.isPlaying &&
                    incoming == null &&
                    current.ready() &&
                    latest.isPlaying &&
                    latestDurationMs - latestPositionMs <= latestFadeMs &&
                    standby.ready() &&
                    session.nextEntryId() == next &&
                    current.timeline?.isAwaitingSeek != true
                )
                    startAutomaticTransition(current, next)
            }
    }

    private fun startAutomaticTransition(outgoing: Deck, initialId: Int) {
        val state = outgoing.player.state.value
        if (state.isLive && state.status != PlayerMediaStatus.Ended) return
        if (session.radioEnabled && radioPreparedForEntryId != session.currentEntryId) {
            session.selectRadioNext(session.currentEntryId)
            radioPreparedForEntryId = session.currentEntryId
        }
        val id = session.nextEntryId() ?: initialId
        val entry = session.entry(id) ?: return
        val standby = decks.firstOrNull { it !== outgoing }
        if (standby == null) {
            session.selectEntry(id, automatic = true)
            select(id)
            return
        }
        autoStartJob?.cancel()
        autoStartJob = null
        preloadStartJob?.cancel()
        preloadStartJob = null
        val expectedEpoch = generation
        val transitionToken = ++transitionSequence
        ++preloadSequence
        val previousPreload = preloadJob
        previousPreload?.cancel()
        preloadJob = null
        preloadEntry = null
        incoming = standby
        val outgoingAlreadyEnded = state.status == PlayerMediaStatus.Ended
        if (outgoingAlreadyEnded && !standby.ready()) {
            loading.value = true
        }
        val isCurrentTransition: () -> Boolean = {
            !closed &&
                generation == expectedEpoch &&
                transitionSequence == transitionToken &&
                incoming === standby
        }
        transitionJob =
            scope.launch {
                try {
                    drainCancelledJobs(previousPreload)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentTransition()) return@launch
                    standby.gain = 0f
                    applyVolumes()
                    preparingIncoming = true
                    val prepared = try {
                        prepare(
                            deck = standby,
                            entry = entry,
                            forceReloadUnready = outgoingAlreadyEnded,
                            isStillCurrent = isCurrentTransition,
                        )
                    } finally {
                        if (isCurrentTransition()) preparingIncoming = false
                    }
                    if (!isCurrentTransition()) return@launch
                    if (!prepared) {
                        if (outgoingAlreadyEnded && selected === outgoing) loading.value = false
                        cancelAutomaticTransition()
                        return@launch
                    }
                    restorePosition(standby)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentTransition()) return@launch
                    val latest = outgoing.player.state.value
                    val ended = latest.status == PlayerMediaStatus.Ended
                    if (latest.isLive && !ended) {
                        cancelAutomaticTransition()
                        return@launch
                    }
                    if (completedEntries.remove(entry.id)) {
                        val restartMs = standby.entry?.media?.startPositionMs ?: entry.media.startPositionMs
                        standby.timeline?.resetPosition(restartMs)
                    }
                    standby.handledEnd = false
                    standby.setPlaying(session.isPlaying)
                    val fadeMs = if (ended) {
                        0L
                    } else {
                        outgoing.crossfadeDurationMs(latest)?.let(::effectiveFadeDurationMs) ?: 0L
                    }
                    if (ended || fadeMs <= 0L)
                        finishTransition(outgoing, standby)
                    else {
                        fade = Fade(fadeMs)
                        runFade(outgoing, standby)
                    }
                } catch (cancelled: CancellationException) {
                    if (isCurrentTransition() && outgoingAlreadyEnded && selected === outgoing) {
                        loading.value = false
                    }
                    throw cancelled
                } catch (error: Exception) {
                    if (!isCurrentTransition() || !currentCoroutineContext().isScopeActive) return@launch
                    if (outgoingAlreadyEnded && selected === outgoing) loading.value = false
                    handleIncomingTransitionFailure(
                        outgoing = outgoing,
                        failedEntryId = id,
                        error = error,
                    )
                }
            }
    }

    private fun runFade(outgoing: Deck, standby: Deck) {
        fadeJob?.cancel()
        fadeJob = scope.launch {
            combine(
                snapshotFlow { session.isPlaying },
                outgoing.player.state,
                standby.player.state,
            ) { playing, old, next ->
                playing && old.isPlaying && !old.isLive && !old.isBuffering &&
                    next.isPlaying && !next.isBuffering
            }
                .distinctUntilChanged()
                .collectLatest { playing ->
                    if (playing) advanceFadeLoop(outgoing, standby)
                }
        }
    }

    private suspend fun advanceFadeLoop(outgoing: Deck, standby: Deck) {
        var previous = TimeSource.Monotonic.markNow()
        while (currentCoroutineContext().isScopeActive && incoming === standby && fade != null) {
            delay(16L.milliseconds)
            val transition = fade ?: return
            transition.elapsedMs += previous.elapsedNow().inWholeNanoseconds / 1_000_000.0
            previous = TimeSource.Monotonic.markNow()
            val progress = (transition.elapsedMs / transition.durationMs).coerceIn(0.0, 1.0)
            standby.gain = sin(progress * PI / 2).toFloat()
            outgoing.gain = cos(progress * PI / 2).toFloat()
            applyVolumes()
            if (progress >= 1.0) {
                finishTransition(outgoing, standby)
                return
            }
        }
    }

    private fun finishTransition(outgoing: Deck, standby: Deck) {
        val entry = standby.entry ?: return
        if (session.entry(entry.id) == null) {
            fadeJob?.cancel()
            fadeJob = null
            fade = null
            incoming = null
            try {
                standby.stop()
            } catch (_: Throwable) {
            }
            val activeId = session.currentEntryId
            when {
                activeId < 0 || session.entry(activeId) == null -> clear()
                outgoing.entry?.id != activeId -> select(activeId)
                else -> {
                    outgoing.gain = 1f
                    applyVolumes()
                    scheduleNextPreload()
                    scheduleAutomaticTransition()
                }
            }
            return
        }
        outgoing.timeline?.markComplete()
        outgoing.entry?.let { outgoingEntry ->
            completedEntries += outgoingEntry.id
        }
        savePosition(standby)
        fadeJob?.cancel()
        fadeJob = null
        endedRecheckJob?.cancel()
        endedRecheckJob = null
        fade = null
        incoming = null
        radioPreparedForEntryId = -1
        selected = standby
        requestedEntry = entry.id
        standby.playbackConfirmMark = null
        standby.playbackConfirmPositionMs = 0L
        standby.published = true
        standby.gain = 1f
        standby.timeline?.beginSelection()
        session.selectEntry(entry.id, automatic = true)
        val outgoingEntryId = outgoing.entry?.id
        runCatching { outgoing.stop() }.onFailure { error ->
            outgoing.published = false
            outgoing.gain = 0f
            try {
                outgoing.setPlaying(playing = false, force = true)
            } catch (_: Throwable) {
            }
            session.reportError("Could not stop the previous item", error, outgoingEntryId)
        }
        val state = standby.player.state.value
        loading.value = state.isBuffering || state.status == PlayerMediaStatus.Opening
        activeAudioInfo = if (state.uri == standby.source?.uri) state.audioInfo else null
        standby.timeline?.updateBackend(state)
        applyVolumes()
        scheduleNextPreload()
        scheduleAutomaticTransition()
    }

    private fun cancelAutomaticTransition() {
        ++transitionSequence
        preloadStartJob?.cancel()
        preloadStartJob = null
        autoStartJob?.cancel()
        autoStartJob = null
        transitionJob?.cancel()
        transitionJob = null
        fadeJob?.cancel()
        fadeJob = null
        endedRecheckJob?.cancel()
        endedRecheckJob = null
        incoming?.let {
            savePosition(it)
            runCatching { it.stop() }
                .onFailure { error ->
                    session.reportError("Could not stop the transition", error, it.entry?.id)
                }
        }
        incoming = null
        fade = null
        preparingIncoming = false
        selected?.gain = 1f
        applyVolumes()
    }

    val activePlayerDeck: PlayerDeck?
        get() = selected?.player

    fun setRemoteAudioAnalyzerActive(active: Boolean) = setAudioAnalyzerActive(active)

    fun setAudioAnalyzerActive(active: Boolean) {
        if (audioAnalyzerActive == active) return
        audioAnalyzerActive = active
        if (remoteMode) {
            onRemoteAnalyzerActiveChanged?.invoke(active)
            return
        }
        decks.forEach { it.syncAudioAnalyzer(active) }
    }

    fun sampleCurrentBeatLevel(interpolate: Boolean = false): Float = liveBeatLevel(interpolate)

    internal fun liveBeatLevel(interpolate: Boolean): Float {
        if (!session.isPlaying || loading.value) return 0f
        val nowUs = beatClock.elapsedNow().inWholeMicroseconds
        if (remoteMode) {
            return remoteBeat.levelAt(nowUs, interpolate).coerceAtLeast(0f)
        }
        var beat = 0f
        for (deck in decks) {
            if (!deck.player.state.value.isPlaying) continue
            beat += deck.beat.levelAt(nowUs, interpolate) * deck.gain
        }
        return beat.coerceAtLeast(0f)
    }

    private fun retryActionFor(id: Int?): (() -> Unit)? = id?.let { targetId ->
        {
            if (session.entry(targetId) != null) {
                session.selectEntry(targetId)
                session.play()
            }
        }
    }

    private fun handleIncomingTransitionFailure(
        outgoing: Deck?,
        failedEntryId: Int?,
        error: Throwable,
    ) {
        cancelAutomaticTransition()
        val outgoingEnded = outgoing != null &&
            outgoing.player.state.value.status == PlayerMediaStatus.Ended
        if (outgoingEnded && tryAutoSkipFailedEntry(failedEntryId, error, outgoingToComplete = outgoing)) {
            return
        }
        session.reportError(
            "Could not transition to the next item",
            error,
            failedEntryId,
            onRetry = retryActionFor(failedEntryId),
        )
        if (outgoingEnded) {
            outgoing.handledEnd = false
            reportingFailure = true
            try {
                session.pause()
            } finally {
                reportingFailure = false
            }
            if (error is NoPlayerEngineException) {
                pendingPlayWaitingForEngine = true
            }
        }
    }

    private fun isNonFallbackStreamError(error: Throwable): Boolean =
        when (findEchoException(error)?.error) {
            EchoError.LoginRequired, EchoError.Unauthorized, EchoError.RegionLocked -> true
            else -> false
        }

    private fun isAuthPlaybackError(error: Throwable): Boolean =
        when (findEchoException(error)?.error) {
            EchoError.LoginRequired, EchoError.Unauthorized -> true
            else -> false
        }

    private fun tryAutoSkipFailedEntry(
        failedEntryId: Int?,
        error: Throwable,
        outgoingToComplete: Deck? = null,
    ): Boolean {
        if (closed || !session.autoSkipUnplayableTracks || !session.isPlaying) return false
        if (error is NoPlayerEngineException || isAuthPlaybackError(error)) return false
        val targetId = failedEntryId ?: return false
        val media = session.mediaFor(targetId) ?: return false
        if (!media.isAutoSkipEligibleSong()) return false
        if (consecutiveAutoSkips >= MAX_CONSECUTIVE_AUTO_SKIPS) return false
        val nextId = session.nextEntryId(targetId) ?: return false
        if (nextId == targetId || nextId in autoSkippedEntryIds) return false
        if (session.entry(nextId) == null) return false

        outgoingToComplete?.let { outgoing ->
            outgoing.timeline?.markComplete()
            outgoing.entry?.let { completedEntries += it.id }
        }
        consecutiveAutoSkips++
        autoSkippedEntryIds += targetId
        loading.value = false
        cancelAutomaticTransition()
        session.reportError("Skipped unplayable song", error, targetId)
        session.selectEntry(nextId, automatic = true)
        selectInternal(nextId, forceReload = false, resetAutoSkipStreak = false)
        return true
    }

    internal fun fail(title: String, error: Throwable, id: Int?) {
        if (tryAutoSkipFailedEntry(id, error)) return
        val preserveEngineWait = error is NoPlayerEngineException
        failed = true
        requestedEntry = null
        loading.value = false
        cancelAutomaticTransition()
        decks.forEach {
            it.published = false
            it.gain = 0f
            try { it.setPlaying(false, force = true) } catch (_: Throwable) { it.commandedPlaying = false }
        }
        applyVolumes()
        reportingFailure = true
        try {
            session.pause()
        } finally {
            reportingFailure = false
        }
        if (preserveEngineWait) {
            pendingPlayWaitingForEngine = true
        }
        session.reportError(title, error, id, onRetry = retryActionFor(id))
    }

    fun resetForQueueReplacement() = clear(keepDecks = true)

    fun clear(keepDecks: Boolean = false) {
        ++generation
        pendingPlayWaitingForEngine = false
        closeAll(
            { savePosition(selected) },
            { savePosition(incoming) },
            {
                cancelAllJobsAndResetState()
                if (keepDecks && decks.isNotEmpty() && !closed) {
                    stopAndRetainHealthyDecks()
                } else {
                    val decksToClose = decks
                    decks = emptyList()
                    hasOpenDecksState = false
                    closeDecks(decksToClose)
                }
            },
        )
    }

    private fun cancelAllJobsAndResetState() {
        ++preloadSequence
        ++transitionSequence
        runtimeFailedQualityIds.clear()
        switchJob?.cancel()
        switchJob = null
        preloadJob?.cancel()
        preloadJob = null
        preloadStartJob?.cancel()
        preloadStartJob = null
        autoStartJob?.cancel()
        autoStartJob = null
        transitionJob?.cancel()
        transitionJob = null
        fadeJob?.cancel()
        fadeJob = null
        endedRecheckJob?.cancel()
        endedRecheckJob = null
        incoming = null
        fade = null
        preparingIncoming = false
        radioPreparedForEntryId = -1
        requestedEntry = null
        preloadEntry = null
        selected = null
        loading.value = false
        failed = false
        activeAudioInfo = null
        completedEntries.clear()
        failedPreloads.clear()
        resetAutoSkipStreak()
    }

    private fun stopAndRetainHealthyDecks() {
        val retained = mutableListOf<Deck>()
        val broken = mutableListOf<Deck>()
        for (deck in decks) {
            val stopped = runCatching { deck.stop() }.isSuccess
            if (stopped) {
                retained += deck
            } else {
                broken += deck
            }
        }
        decks = retained
        hasOpenDecksState = retained.isNotEmpty()
        if (broken.isNotEmpty()) {
            closeDecks(broken)
        }
    }

    private suspend fun awaitSeekableForRestore(deck: Deck, desiredMs: Float): PlayerDeckState {
        val initial = deck.player.state.value
        if (initial.seekable || initial.isLive || desiredMs <= 100f) return initial
        val expectedUri = deck.source?.uri
        val settled =
            withTimeoutOrNull(1_000L.milliseconds) {
                deck.player.state.first { state ->
                    state.uri == expectedUri &&
                        (state.status == PlayerMediaStatus.Error || state.seekable || state.isLive)
                }
            } ?: deck.player.state.value
        if (settled.status == PlayerMediaStatus.Error) {
            throw IllegalStateException(
                settled.errorMessage ?: "Could not restore playback position",
                settled.errorCause,
            )
        }
        return settled
    }

    private suspend fun awaitRestorePosition(deck: Deck, target: Long): PlayerDeckState? =
        withTimeoutOrNull(10_000L.milliseconds) {
            deck.player.state.first { state ->
                state.status == PlayerMediaStatus.Error || (
                    state.status in listOf(PlayerMediaStatus.Ready, PlayerMediaStatus.Ended) &&
                        !state.isBuffering &&
                        abs(state.positionMs - target) <= 250L
                    )
            }
        }

    private fun closeDecks(decksToClose: List<Deck>) {
        decksToClose.forEach { deck ->
            runCatching { deck.close() }.onFailure { error ->
                session.reportError("Could not release the media player", error, deck.entry?.id)
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            clear()
        } finally {
            seekObservation.cancel()
            replayGainShuffleObservation.cancel()
        }
    }
}

internal fun deckErrorThrowable(errorEvent: PlayerDeckEvent.Error): IllegalStateException {
    val message = errorEvent.message.trim().ifBlank { "Playback error" }
    val code = errorEvent.code.trim()
    val formatted = if (code.isNotEmpty() && !message.contains(code, ignoreCase = true)) {
        "$message [$code]"
    } else {
        message
    }
    return IllegalStateException(formatted)
}

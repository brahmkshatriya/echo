package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.brahmkshatriya.echo.app.settings.ReplayGainMode
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.ReplayGain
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
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal const val MAX_AUDIO_FADE_DURATION_MS = 10_000L
private const val PRELOAD_FADE_HEADROOM_MS = 5_000L
private const val WEB_BEAT_FFT_SIZE = 4096
internal const val MAX_PLAYBACK_VOLUME = 1.5f
internal const val MIN_REPLAY_GAIN_PREAMP_DB = -12
internal const val MAX_REPLAY_GAIN_PREAMP_DB = 12
private const val DEFAULT_MAX_ENGINE_VOLUME = 1000.0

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

        fun trySeekTo(positionMs: Long): Boolean {
            val ok = player.seekTo(positionMs).isSuccess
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
        }

        private var closed = false

        override fun close() {
            if (closed) return
            closed = true
            closeAll(
                { stateJob.cancel() },
                { syncAudioAnalyzer(false) },
                audioOutputBinding::close,
                player::close,
            )
        }
    }

    private class Fade(val durationMs: Long, var elapsedMs: Double = 0.0)

    private var decks = emptyList<Deck>()
    private var selected by mutableStateOf<Deck?>(null)
    private var activeEngineState by mutableStateOf<PlayerEngine?>(null)

    val activeEngine: PlayerEngine?
        get() = activeEngineState

    val activeDeck: PlayerDeck?
        get() = selected?.player

    fun setPlayerEngine(engine: PlayerEngine?) {
        if (activeEngineState === engine) return
        val activeEntryId = session.currentEntryId
        val shouldReload = engine != null && activeEntryId >= 0 && (decks.isNotEmpty() || session.isPlaying)
        clear()
        activeEngineState = engine
        if (engine == null && session.isPlaying) {
            session.pause()
        } else if (shouldReload) {
            select(activeEntryId, forceReload = true)
        }
    }

    /**
     * Releases idle player decks so updated player-engine settings take effect on next playback
     * without interrupting active audio.
     */
    fun resetDecksIfIdle() {
        if (closed || decks.isEmpty() || session.isPlaying || isCrossfading) return
        savePositions()
        clear()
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
    private var radioPreparedForEntryId: Int = -1
    private val completedEntries = mutableSetOf<Int>()
    private val failedPreloads = mutableSetOf<String>()
    private var generation = 0L
    private var closed = false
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

    internal fun setDismissalGain(value: Float) {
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
            preloadJob?.cancel()
            preloadEntry = null
            scheduleNextPreload()
        }
    }

    fun select(id: Int, forceReload: Boolean = false) {
        if (closed) return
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
        val oldSwitch = switchJob
        val oldPreload = preloadJob
        val oldTransition = transitionJob
        oldSwitch?.cancel()
        oldPreload?.cancel()
        cancelAutomaticTransition()
        preloadJob = null
        preloadEntry = null
        radioPreparedForEntryId = -1
        failedPreloads.clear()
        requestedEntry = id
        failed = false
        loading.value = true
        activeAudioInfo = null
        switchJob =
            scope.launch {
                var failureTitle = "Could not create the media player"
                try {
                    oldSwitch?.join()
                    oldPreload?.join()
                    oldTransition?.join()
                    if (decks.isEmpty()) initializeDecks()
                    failureTitle = "Could not play media"
                    val deck =
                        decks.firstOrNull { it.entry?.id == id }
                            ?: decks.firstOrNull { it !== selected }
                            ?: decks.first()
                    decks.filter { it !== deck }.forEach { it.stop() }
                    deck.setPlaying(false)
                    deck.published = false
                    selected = deck
                    deck.gain = 0f
                    applyVolumes()
                    if (!prepare(deck, entry)) {
                        if (generation == epoch) loading.value = false
                        return@launch
                    }
                    restorePosition(deck)
                    currentCoroutineContext().ensureActive()
                    if (generation != epoch) return@launch
                    deck.timeline?.beginSelection()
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
                    if (generation == epoch) fail(failureTitle, error, id)
                }
            }
    }

    private suspend fun initializeDecks() {
        val engine = activeEngineState
            ?: throw IllegalStateException("No player engine extension enabled")
        val unboundPlayers = ArrayDeque<PlayerDeck>(2)
        val initialized = mutableListOf<Deck>()
        try {
            withContext(playerCreationDispatcher) {
                val config = PlayerDeckConfig(
                    requireHls = false,
                    audioOnly = null,
                    enableCache = true,
                )
                var firstError: Throwable? = null
                repeat(2) {
                    ensureActive()
                    try {
                        unboundPlayers.addLast(engine.createDeck(config))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (err: Throwable) {
                        if (firstError == null) firstError = err
                    }
                }
                if (unboundPlayers.isEmpty()) {
                    throw firstError ?: IllegalStateException("No playback backend")
                }
            }
            while (unboundPlayers.isNotEmpty()) {
                initialized += Deck(unboundPlayers.first())
                unboundPlayers.removeFirst()
            }
            decks = initialized
        } finally {
            // A canceled dispatcher handoff can still leave players that need to be closed.
            unboundPlayers.forEach { try { it.close() } catch (_: Throwable) {} }
            if (decks !== initialized) initialized.forEach { try { it.close() } catch (_: Throwable) {} }
        }
    }

    fun setPlaying(playing: Boolean) {
        try {
            val current = selected?.takeIf { it.published }
            if (playing && current?.player?.state?.value?.status == PlayerMediaStatus.Ended) {
                val entry = current.entry
                val next = session.nextEntryId()
                if (entry != null && next == null && session.repeatMode == RepeatMode.Off) {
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

    private suspend fun prepare(deck: Deck, entry: QueueEntry): Boolean {
        val initialSource = session.qualityFor(entry.id) ?: run {
            clearDeckBinding(deck)
            return false
        }
        val hadCachedUrl =
            entry.media.isStreamResolved && initialSource.isResolved && session.mediaResolver != null
        var forceRefresh =
            hadCachedUrl &&
                deck.entry?.id == entry.id &&
                deck.player.state.value.status == PlayerMediaStatus.Error

        for (attempt in 0..1) {
            val [media, source] =
                if (forceRefresh || !entry.media.isStreamResolved || !initialSource.isResolved) {
                    session.resolveEntryMedia(entry.id, initialSource, forceRefresh = forceRefresh)
                } else {
                    entry.media to initialSource
                }
            val effectiveEntry = if (media != entry.media) entry.copy(media = media) else entry
            val state = deck.player.state.value
            val resolvedTimeline = session.timelineForOrNull(effectiveEntry.id)
            if (resolvedTimeline == null) {
                clearDeckBinding(deck)
                return false
            }
            resolvedTimeline.setMetadataDuration(media.durationMs)
            resolvedTimeline.applyInitialStartPosition(media.startPositionMs)
            deck.timeline = resolvedTimeline
            if (
                forceRefresh ||
                deck.entry?.id != effectiveEntry.id ||
                state.uri != source.uri ||
                deck.source?.headers != source.headers ||
                deck.source?.source != source.source ||
                state.status in
                listOf(
                    PlayerMediaStatus.Idle,
                    PlayerMediaStatus.Error,
                    PlayerMediaStatus.Released,
                    PlayerMediaStatus.Ended,
                )
            ) {
                deck.setPlaying(false)
                deck.entry = effectiveEntry
                deck.source = source
                deck.published = false
                deck.handledEnd = false
                val playableSource = source.source ?: if (isLocalMediaUri(source.uri)) {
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
                deck.player.load(playableSource, playWhenReady = false, uriOverride = source.uri).getOrThrow()
            }
            val ready =
                withTimeoutOrNull(45_000L.milliseconds) {
                    deck.player.state.first {
                        it.uri == source.uri &&
                            (it.status == PlayerMediaStatus.Error ||
                                it.status == PlayerMediaStatus.Ready && !it.isBuffering)
                    }
                } ?: error("Timed out opening ${media.title}")
            if (ready.status != PlayerMediaStatus.Error) return true
            if (attempt == 0 && hadCachedUrl && !forceRefresh && session.mediaResolver != null) {
                forceRefresh = true
                continue
            }
            throw IllegalStateException(
                ready.errorMessage ?: "Unable to open ${media.title}",
                ready.errorCause,
            )
        }
        return false
    }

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
                (deferred ?: timeline.positionMs)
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
                if (!deck.trySeekTo(target)) {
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
            if (state.status == PlayerMediaStatus.Error) {
                if (!failed)
                    fail(
                        "Playback failed",
                        IllegalStateException(
                            state.errorMessage ?: "The media player stopped unexpectedly",
                            state.errorCause,
                        ),
                        deck.entry?.id,
                    )
                return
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
            if (state.status == PlayerMediaStatus.Ended && !timeline.isAwaitingSeek) onEnded(deck)
            else {
                if (state.status == PlayerMediaStatus.Ready) deck.handledEnd = false
                scheduleNextPreload()
                scheduleAutomaticTransition()
            }
        } else if (deck === incoming && state.status == PlayerMediaStatus.Error) {
            val id = deck.entry?.id
            cancelAutomaticTransition()
            session.reportError(
                "Could not transition to the next item",
                IllegalStateException(
                    state.errorMessage ?: "The next item failed",
                    state.errorCause,
                ),
                id,
            )
            selected?.let {
                if (it.player.state.value.status == PlayerMediaStatus.Ended) {
                    it.handledEnd = false
                    session.pause()
                }
            }
        }
    }

    private fun onEnded(deck: Deck) {
        if (deck.handledEnd && incoming == null) return
        val entry = deck.entry ?: return
        completedEntries += entry.id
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
            decks.none { it !== current } ||
            !session.isPlaying ||
            current.timeline?.isAwaitingSeek == true
        )
            return
        val state = current.player.state.value
        if (!state.isPlaying || !current.ready()) return
        val durationMs = current.crossfadeDurationMs(state) ?: return
        val remainingMs = (durationMs - state.positionMs).coerceAtLeast(0L)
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
        val standby = decks.firstOrNull { it !== current } ?: return
        val previousPreload = preloadJob
        previousPreload?.cancel()
        preloadEntry = entry.id
        preloadJob =
            scope.launch {
                try {
                    previousPreload?.join()
                    standby.gain = 0f
                    applyVolumes()
                    if (!prepare(standby, entry)) {
                        preloadEntry = null
                        return@launch
                    }
                    restorePosition(standby)
                    scheduleAutomaticTransition()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failedPreloads += entry.media.id
                    standby.stop()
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
        val remainingMs = durationMs - state.positionMs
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
                if (
                    latestFadeMs > 0L &&
                    selected === current &&
                    session.isPlaying &&
                    incoming == null &&
                    current.ready() &&
                    latest.isPlaying &&
                    latestDurationMs - latest.positionMs <= latestFadeMs &&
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
        val previousPreload = preloadJob
        previousPreload?.cancel()
        preloadJob = null
        preloadEntry = null
        incoming = standby
        transitionJob =
            scope.launch {
                try {
                    previousPreload?.join()
                    standby.gain = 0f
                    applyVolumes()
                    if (!prepare(standby, entry)) {
                        cancelAutomaticTransition()
                        return@launch
                    }
                    restorePosition(standby)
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
                    throw cancelled
                } catch (error: Exception) {
                    cancelAutomaticTransition()
                    session.reportError("Could not transition to the next item", error, id)
                    if (outgoing.player.state.value.status == PlayerMediaStatus.Ended) {
                        outgoing.handledEnd = false
                        session.pause()
                    }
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
        fade = null
        incoming = null
        radioPreparedForEntryId = -1
        selected = standby
        requestedEntry = entry.id
        standby.published = true
        standby.gain = 1f
        standby.timeline?.beginSelection()
        outgoing.stop()
        session.selectEntry(entry.id, automatic = true)
        val state = standby.player.state.value
        loading.value = state.isBuffering || state.status == PlayerMediaStatus.Opening
        activeAudioInfo = if (state.uri == standby.source?.uri) state.audioInfo else null
        standby.timeline?.updateBackend(state)
        applyVolumes()
        scheduleNextPreload()
        scheduleAutomaticTransition()
    }

    private fun cancelAutomaticTransition() {
        preloadStartJob?.cancel()
        preloadStartJob = null
        autoStartJob?.cancel()
        autoStartJob = null
        transitionJob?.cancel()
        transitionJob = null
        fadeJob?.cancel()
        fadeJob = null
        incoming?.let {
            savePosition(it)
            runCatching { it.stop() }
                .onFailure { error ->
                    session.reportError("Could not stop the transition", error, it.entry?.id)
                }
        }
        incoming = null
        fade = null
        selected?.gain = 1f
        applyVolumes()
    }

    internal fun setAudioAnalyzerActive(active: Boolean) {
        if (audioAnalyzerActive == active) return
        audioAnalyzerActive = active
        decks.forEach { it.syncAudioAnalyzer(active) }
    }

    internal fun liveBeatLevel(interpolate: Boolean): Float {
        if (!session.isPlaying || loading.value) return 0f
        val nowUs = beatClock.elapsedNow().inWholeMicroseconds
        var beat = 0f
        for (deck in decks) {
            if (!deck.player.state.value.isPlaying) continue
            beat += deck.beat.levelAt(nowUs, interpolate) * deck.gain
        }
        return beat.coerceAtLeast(0f)
    }

    internal fun fail(title: String, error: Throwable, id: Int?) {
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
        session.pause()
        val retryAction = id?.let { targetId ->
            {
                if (session.entry(targetId) != null) {
                    session.selectEntry(targetId)
                    session.play()
                }
            }
        }
        session.reportError(title, error, id, onRetry = retryAction)
    }

    fun clear() {
        ++generation
        closeAll(
            { savePosition(selected) },
            { savePosition(incoming) },
            {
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
                incoming = null
                fade = null
                radioPreparedForEntryId = -1
                requestedEntry = null
                preloadEntry = null
                selected = null
                loading.value = false
                failed = false
                activeAudioInfo = null
                completedEntries.clear()
                failedPreloads.clear()
                val decksToClose = decks
                decks = emptyList()
                closeDecks(decksToClose)
            },
        )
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
